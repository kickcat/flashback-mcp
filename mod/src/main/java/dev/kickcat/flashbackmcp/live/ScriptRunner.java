package dev.kickcat.flashbackmcp.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.record.ReplayMarker;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.live.PathFinder;
import dev.kickcat.flashbackmcp.common.live.ScriptSpec;
import dev.kickcat.flashbackmcp.common.live.ScriptSpec.Step;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.ui.ActivityLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Runs a live-world script, one step at a time, on the client tick.
 *
 * <p>Auto mode presses keys for the player (through {@link #overrideInput}) and turns the view
 * smoothly; the server sees ordinary movement. Guide mode presses nothing: the HUD shows the user
 * where to go and the script advances as they get there. In both modes markers and recording are
 * handled automatically.
 */
public final class ScriptRunner {

    public enum Mode {AUTO, GUIDE}

    public enum State {RUNNING, FINISHED, STOPPED, FAILED}

    private static volatile ScriptRunner current;

    // ------------------------------------------------------------------ script

    final String id = UUID.randomUUID().toString().substring(0, 8);
    final String name;
    final Mode mode;
    final List<Step> steps;
    final boolean autoMarkers;
    final int maxTicks;
    volatile State state = State.RUNNING;
    volatile String reason;
    int index;
    int ticks;
    final long startedAt = System.currentTimeMillis();
    long endedAt;
    private final Deque<String> events = new ArrayDeque<>();
    private boolean startedRecording;
    private Boolean savedPauseOnLostFocus;
    private ClientLevel level;
    private int waitingForWorld;
    private volatile boolean pausedForDialog;

    // ------------------------------------------------------------------ persistent player state

    private boolean sneaking;
    private boolean sprintDefault;

    // ------------------------------------------------------------------ current step

    private int stepTicks;
    private List<PathFinder.Waypoint> path;
    private int pathIndex;
    private int pointIndex;
    private Vec3 stepGoal;
    private int replans;
    private Vec3 progressAnchor;
    private int progressTicks;
    private int stuck;
    private float startYaw;
    private float startPitch;
    private int jumpsLeft;
    private int settleTicks;
    private Float walkYaw;
    String hudNote;
    int hudNoteUntil;

    // ------------------------------------------------------------------ keys for the next player tick

    private boolean keyForward;
    private boolean keyBack;
    private boolean keyLeft;
    private boolean keyRight;
    private boolean keyJump;
    private boolean keySprint;
    private Float turnYaw;
    private Float turnPitch;
    private float turnRate = 10;

    // ------------------------------------------------------------------ for the HUD

    volatile String stepText = "";
    volatile String progressText = "";
    volatile Vec3 guideTarget;

    private ScriptRunner(String name, Mode mode, List<Step> steps, boolean autoMarkers, int maxTicks) {
        this.name = name;
        this.mode = mode;
        this.steps = steps;
        this.autoMarkers = autoMarkers;
        this.maxTicks = maxTicks;
    }

    public static ScriptRunner current() {
        return current;
    }

    public static boolean running() {
        ScriptRunner r = current;
        return r != null && r.state == State.RUNNING;
    }

    /** Starts a script (client thread). Any running script is stopped first. */
    public static ScriptRunner start(String name, Mode mode, List<Step> steps, boolean autoMarkers, int maxSeconds) {
        ScriptRunner old = current;
        if (old != null && old.state == State.RUNNING) {
            old.end(State.STOPPED, "replaced by a new script");
        }
        int cap = FlashbackMcpMod.config().scriptMaxMinutes * 60 * 20;
        ScriptRunner runner = new ScriptRunner(name, mode, steps, autoMarkers, Math.min(cap, Math.max(20, maxSeconds * 20)));
        runner.level = Minecraft.getInstance().level;
        if (mode == Mode.AUTO) {
            // The user usually types to the AI in another window; don't let the pause menu stop the walk.
            var options = Minecraft.getInstance().options;
            runner.savedPauseOnLostFocus = options.pauseOnLostFocus;
            options.pauseOnLostFocus = false;
        }
        current = runner;
        runner.event("started (" + mode.name().toLowerCase(Locale.ROOT) + " mode, " + steps.size() + " steps)");
        chat(mode == Mode.AUTO
            ? "AI script started: " + name + ". Press W/A/S/D, Space or Esc to take back control."
            : "AI guide started: " + name + ". Follow the arrow at the top of the screen.");
        runner.beginStep();
        return runner;
    }

    /** Stops the current script (any thread; applied on the client thread). */
    public static boolean stop(String why) {
        ScriptRunner r = current;
        if (r == null || r.state != State.RUNNING) {
            return false;
        }
        Minecraft.getInstance().execute(() -> {
            if (r.state == State.RUNNING) {
                r.end(State.STOPPED, why);
            }
        });
        return true;
    }

    // ------------------------------------------------------------------ input hook

    /**
     * Called from KeyboardInput.tick with the keys the user is holding. Returns the keys to use
     * instead, or null to keep the user's.
     */
    public static Input overrideInput(Input user) {
        ScriptRunner r = current;
        if (r == null || r.state != State.RUNNING || r.mode != Mode.AUTO || r.waitingForWorld > 0) {
            return null;
        }
        if (r.pausedForDialog) {
            return Input.EMPTY;
        }
        if (user.forward() || user.backward() || user.left() || user.right() || user.jump()) {
            Minecraft.getInstance().execute(() -> r.end(State.STOPPED, "the user pressed a movement key and took control"));
            return null;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            r.applyTurn(player);
        }
        Input keys = new Input(r.keyForward, r.keyBack, r.keyLeft, r.keyRight, r.keyJump, r.sneaking, r.keySprint);
        r.keyJump = false;
        return keys;
    }

    private void applyTurn(LocalPlayer player) {
        if (this.turnYaw != null) {
            float diff = Mth.wrapDegrees(this.turnYaw - player.getYRot());
            float delta = Mth.clamp(diff * 0.35f, -this.turnRate, this.turnRate);
            if (Math.abs(diff) < 0.3f) {
                delta = diff;
            }
            player.setYRot(player.getYRot() + delta);
            player.setYHeadRot(player.getYRot());
        }
        if (this.turnPitch != null) {
            float diff = this.turnPitch - player.getXRot();
            float delta = Mth.clamp(diff * 0.3f, -this.turnRate * 0.7f, this.turnRate * 0.7f);
            if (Math.abs(diff) < 0.3f) {
                delta = diff;
            }
            player.setXRot(Mth.clamp(player.getXRot() + delta, -90, 90));
        }
    }

    // ------------------------------------------------------------------ tick

    public static void tickAll() {
        ScriptRunner r = current;
        if (r != null && r.state == State.RUNNING) {
            try {
                r.tick();
            } catch (Throwable t) {
                FlashbackMcpMod.LOGGER.error("AI script failed", t);
                r.end(State.FAILED, "internal error: " + t);
            }
        }
    }

    private void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        clearKeys();
        if (FB.inReplay()) {
            end(State.STOPPED, "a replay was opened");
            return;
        }
        if (mc.getConnection() == null) {
            end(State.STOPPED, "disconnected from the world");
            return;
        }
        if (player == null || mc.level == null) {
            if (++this.waitingForWorld > 600) {
                end(State.FAILED, "the world did not load again within 30 s");
            }
            return;
        }
        if (mc.level != this.level) {
            // Changed world (server switch, /lobby, dimension): wait until the area is loaded.
            this.level = mc.level;
            this.waitingForWorld = 1;
            this.path = null;
            event("world changed, waiting for it to load");
        }
        if (this.waitingForWorld > 0) {
            boolean loaded = mc.level.hasChunk(player.blockPosition().getX() >> 4, player.blockPosition().getZ() >> 4);
            if (loaded && ++this.waitingForWorld > 40) {
                this.waitingForWorld = 0;
                event("world loaded");
            } else if (this.waitingForWorld > 600) {
                end(State.FAILED, "the world did not load within 30 s");
                return;
            }
            if (this.waitingForWorld > 0) {
                return;
            }
        }
        if (this.mode == Mode.AUTO) {
            String refusal = LiveGuard.autoMoveRefusal();
            if (refusal != null) {
                end(State.STOPPED, "auto movement is not allowed here any more (" + LiveGuard.serverKey() + ")");
                return;
            }
            var screen = mc.gui.screen();
            if (screen != null && screen.getClass().getName().startsWith("com.moulberry.flashback")) {
                // Flashback's own dialogs (e.g. saving the replay): wait for the user, don't give up.
                this.pausedForDialog = true;
                this.progressText = "Waiting for the Flashback dialog";
                return;
            }
            this.pausedForDialog = false;
            if (screen != null) {
                end(State.STOPPED, "a menu opened (" + screen.getClass().getSimpleName() + "): the user pressed Esc or opened chat/inventory");
                return;
            }
        }
        if (player.isDeadOrDying()) {
            end(State.STOPPED, "the player died");
            return;
        }
        if (++this.ticks > this.maxTicks) {
            end(State.STOPPED, "time limit reached (" + this.maxTicks / 20 + " s)");
            return;
        }
        // Instant steps complete in the same tick; cap the loop so a script of notes can't hang.
        for (int guard = 0; guard < 50 && this.state == State.RUNNING; guard++) {
            if (this.index >= this.steps.size()) {
                end(State.FINISHED, null);
                return;
            }
            Step step = this.steps.get(this.index);
            this.stepTicks++;
            boolean done = runStep(step, player, mc);
            if (this.state != State.RUNNING) {
                return;
            }
            if (!done) {
                return;
            }
            this.index++;
            if (this.index < this.steps.size()) {
                beginStep();
            }
        }
    }

    private void clearKeys() {
        this.keyForward = false;
        this.keyBack = false;
        this.keyLeft = false;
        this.keyRight = false;
        this.keySprint = false;
        this.turnYaw = null;
        this.turnPitch = null;
        this.turnRate = 10;
        this.guideTarget = null;
    }

    private void beginStep() {
        this.stepTicks = 0;
        this.path = null;
        this.pathIndex = 0;
        this.pointIndex = 0;
        this.stepGoal = null;
        this.replans = 0;
        this.progressAnchor = null;
        this.progressTicks = 0;
        this.stuck = 0;
        this.settleTicks = 0;
        this.walkYaw = null;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            this.startYaw = player.getYRot();
            this.startPitch = player.getXRot();
        }
        if (this.index < this.steps.size()) {
            Step step = this.steps.get(this.index);
            this.jumpsLeft = step.count();
            this.stepText = (this.index + 1) + "/" + this.steps.size() + ": " + step.describe();
            this.progressText = "";
        }
    }

    // ------------------------------------------------------------------ steps

    /** Runs one tick of a step; true when the step is complete. */
    private boolean runStep(Step step, LocalPlayer player, Minecraft mc) {
        return switch (step.action()) {
            case WALK_TO, WALK_PATH -> walk(step, player);
            case WALK -> walkStraight(step, player);
            case LOOK_AT, LOOK -> look(step, player);
            case WAIT -> {
                if (this.mode == Mode.GUIDE) {
                    this.progressText = "Stay here " + Math.max(0, (step.ticks() - this.stepTicks) / 20 + 1) + " s";
                }
                yield this.stepTicks >= step.ticks();
            }
            case JUMP -> jump(player);
            case SNEAK -> {
                this.sneaking = step.flag();
                if (this.mode == Mode.GUIDE) {
                    note(step.flag() ? "Hold sneak (Shift)" : "Stop sneaking", 60);
                }
                yield true;
            }
            case SPRINT -> {
                this.sprintDefault = step.flag();
                yield true;
            }
            case HOTBAR -> {
                player.getInventory().setSelectedSlot(step.count() - 1);
                yield true;
            }
            case MARKER -> {
                marker(step.text(), step.color(), player);
                yield true;
            }
            case RECORD -> {
                record(step.text());
                yield true;
            }
            case COMMAND -> command(step, player);
            case NOTE -> {
                note(step.text(), step.ticks());
                event("note: " + step.text());
                yield true;
            }
        };
    }

    // --- walking along a found path

    private boolean walk(Step step, LocalPlayer player) {
        Vec3 feet = feet(player);
        if (this.stepGoal == null) {
            if (this.pointIndex >= step.points().size()) {
                arrived(step, player);
                return true;
            }
            this.stepGoal = step.points().get(this.pointIndex);
            this.path = null;
        }
        double remaining = feet.horizontalDistance(this.stepGoal);
        double tolerance = step.tolerance() + (this.mode == Mode.GUIDE ? 0.6 : 0);
        if (remaining <= tolerance && Math.abs(feet.y() - this.stepGoal.y()) < 2.5) {
            this.pointIndex++;
            this.stepGoal = null;
            this.path = null;
            if (this.pointIndex >= step.points().size()) {
                arrived(step, player);
                return true;
            }
            return false;
        }
        int timeout = step.timeoutTicks() > 0 ? step.timeoutTicks() : 20 * 120;
        if (this.mode == Mode.AUTO && this.stepTicks > timeout) {
            end(State.FAILED, "could not reach " + WorldScanner.fmt(this.stepGoal) + " within " + timeout / 20 + " s (now at " + WorldScanner.fmt(feet) + ")");
            return false;
        }
        if (this.path == null && !plan(feet)) {
            return false;
        }
        // Next waypoint: skip the ones already reached or passed.
        while (this.pathIndex < this.path.size()) {
            PathFinder.Waypoint wp = this.path.get(this.pathIndex);
            double d = feet.horizontalDistance(wp.pos());
            boolean last = this.pathIndex == this.path.size() - 1;
            if (d < (last ? 0.3 : 0.45) && Math.abs(wp.pos().y() - feet.y()) < 1.0) {
                this.pathIndex++;
                continue;
            }
            if (!last && passed(feet, wp)) {
                this.pathIndex++;
                continue;
            }
            break;
        }
        if (this.pathIndex >= this.path.size()) {
            // End of a partial path or drift: plan again from here.
            this.path = null;
            if (++this.replans > 6) {
                end(State.FAILED, "no walkable way to " + WorldScanner.fmt(this.stepGoal) + " (stuck near " + WorldScanner.fmt(feet) + ")");
            }
            return false;
        }
        PathFinder.Waypoint wp = this.path.get(this.pathIndex);
        this.guideTarget = wp.pos();
        this.progressText = String.format(Locale.ROOT, "%.0f m to go", remaining);

        if (this.mode == Mode.GUIDE) {
            // Re-plan when the user wanders off the route.
            if (feet.horizontalDistance(wp.pos()) > 12) {
                this.path = null;
            }
            return false;
        }

        double dx = wp.pos().x() - feet.x();
        double dz = wp.pos().z() - feet.z();
        float moveYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        Float faceYaw = faceYaw(step, player);
        boolean sprint = step.sprint() != null ? step.sprint() : this.sprintDefault;
        if (faceYaw == null) {
            this.turnYaw = moveYaw;
            this.turnPitch = 4f;
            float diff = Math.abs(Mth.wrapDegrees(moveYaw - player.getYRot()));
            this.keyForward = diff < 50;
            this.keySprint = sprint && diff < 15 && remaining > 3;
        } else {
            this.turnYaw = faceYaw;
            pressToward(moveYaw, player.getYRot());
            this.keySprint = sprint && this.keyForward && !this.keyLeft && !this.keyRight && remaining > 3;
        }
        // Jump up a block, or over whatever we bumped into.
        boolean needJump = wp.jump() && wp.pos().y() > feet.y() + 0.6 && feet.horizontalDistance(wp.pos()) < 1.6;
        if (player.onGround() && (needJump || (player.horizontalCollision && this.keyForward))) {
            this.keyJump = true;
        }
        trackProgress(feet);
        return false;
    }

    private boolean plan(Vec3 feet) {
        LocalPlayer player = Minecraft.getInstance().player;
        PathFinder finder = new PathFinder(new LevelGrid(player.level()));
        try {
            PathFinder.Result result = finder.find(feet, this.stepGoal, 60_000, 2);
            if (result.waypoints().isEmpty()) {
                if (result.partial()) {
                    if (++this.replans > 6) {
                        end(State.FAILED, "no walkable way to " + WorldScanner.fmt(this.stepGoal) + " from " + WorldScanner.fmt(feet));
                    }
                    return false;
                }
                // Already at the snapped goal.
                this.path = List.of(new PathFinder.Waypoint(this.stepGoal, false));
            } else {
                this.path = result.waypoints();
            }
            this.pathIndex = 0;
            if (result.partial()) {
                event("partial path towards " + WorldScanner.fmt(this.stepGoal) + " (will re-plan on the way)");
            }
            return true;
        } catch (IllegalArgumentException e) {
            // Standing somewhere odd (mid-air, in water): walk forward a little and try again.
            this.path = null;
            if (this.mode == Mode.AUTO && player.onGround()) {
                this.keyForward = true;
            }
            if (++this.replans > 40) {
                end(State.FAILED, "cannot find a path: " + e.getMessage() + " at " + WorldScanner.fmt(feet));
            }
            return false;
        }
    }

    /** True when the player is already beyond this waypoint (along the path) and close to it. */
    private boolean passed(Vec3 feet, PathFinder.Waypoint wp) {
        if (this.pathIndex + 1 >= this.path.size() || wp.jump()) {
            return false;
        }
        Vec3 next = this.path.get(this.pathIndex + 1).pos();
        double sx = next.x() - wp.pos().x();
        double sz = next.z() - wp.pos().z();
        double px = feet.x() - wp.pos().x();
        double pz = feet.z() - wp.pos().z();
        return sx * px + sz * pz > 0 && feet.horizontalDistance(wp.pos()) < 1.5 && Math.abs(wp.pos().y() - feet.y()) < 1.0;
    }

    private void trackProgress(Vec3 feet) {
        if (this.progressAnchor == null) {
            this.progressAnchor = feet;
            this.progressTicks = 0;
            return;
        }
        if (++this.progressTicks < 30) {
            return;
        }
        double moved = feet.horizontalDistance(this.progressAnchor);
        this.progressAnchor = feet;
        this.progressTicks = 0;
        if (moved < 0.4) {
            this.stuck++;
            this.keyJump = true;
            if (this.stuck >= 2) {
                event("stuck at " + WorldScanner.fmt(feet) + ", re-planning");
                this.path = null;
            }
            if (this.stuck > 8) {
                end(State.FAILED, "stuck at " + WorldScanner.fmt(feet) + " on the way to " + WorldScanner.fmt(this.stepGoal));
            }
        } else {
            this.stuck = 0;
        }
    }

    private void arrived(Step step, LocalPlayer player) {
        String label = step.label() != null ? step.label() : WorldScanner.fmt(feet(player));
        event("reached " + label);
        if (this.autoMarkers && step.label() != null) {
            marker(step.label(), 0x55FF55, player);
        }
    }

    /** Presses the key combination (8 directions) closest to moving towards {@code moveYaw}. */
    private void pressToward(float moveYaw, float facing) {
        float rel = Mth.wrapDegrees(moveYaw - facing);
        int sector = Math.floorMod(Math.round(rel / 45f), 8);
        // 0 forward, 2 = 90 deg = right (yaw grows clockwise), 4 back, 6 left.
        this.keyForward = sector == 7 || sector == 0 || sector == 1;
        this.keyRight = sector == 1 || sector == 2 || sector == 3;
        this.keyBack = sector == 3 || sector == 4 || sector == 5;
        this.keyLeft = sector == 5 || sector == 6 || sector == 7;
    }

    private Float faceYaw(Step step, LocalPlayer player) {
        Vec3 target = step.face();
        if (step.faceEntity() != null) {
            Entity e = findEntity(step.faceEntity());
            if (e != null) {
                target = new Vec3(e.getX(), e.getEyeY(), e.getZ());
            }
        }
        if (target == null) {
            return null;
        }
        Vec3 eye = feet(player).add(0, player.getEyeHeight(), 0);
        return (float) Math.toDegrees(Math.atan2(-(target.x() - eye.x()), target.z() - eye.z()));
    }

    // --- straight walk for a fixed time

    private boolean walkStraight(Step step, LocalPlayer player) {
        if (this.walkYaw == null) {
            this.walkYaw = step.yaw() != null ? step.yaw().floatValue() : player.getYRot();
        }
        this.turnYaw = this.walkYaw;
        if (this.mode == Mode.GUIDE) {
            Vec3 feet = feet(player);
            double rad = Math.toRadians(this.walkYaw);
            this.guideTarget = feet.add(-Math.sin(rad) * 5, 0, Math.cos(rad) * 5);
            this.progressText = "Walk straight " + Math.max(0, (step.ticks() - this.stepTicks) / 20 + 1) + " s";
            return this.stepTicks >= step.ticks();
        }
        float diff = Math.abs(Mth.wrapDegrees(this.walkYaw - player.getYRot()));
        this.keyForward = diff < 50;
        boolean sprint = step.sprint() != null ? step.sprint() : this.sprintDefault;
        this.keySprint = sprint && diff < 15;
        if (player.onGround() && player.horizontalCollision) {
            this.keyJump = true;
        }
        return this.stepTicks >= step.ticks();
    }

    // --- looking

    private boolean look(Step step, LocalPlayer player) {
        float targetYaw;
        float targetPitch;
        if (step.action() == ScriptSpec.Action.LOOK) {
            targetYaw = step.yaw() != null ? step.yaw().floatValue() : player.getYRot();
            targetPitch = step.pitch() != null ? step.pitch().floatValue() : player.getXRot();
        } else {
            Vec3 target;
            if (step.entity() != null) {
                Entity e = findEntity(step.entity());
                if (e == null) {
                    event("look_at_entity: '" + step.entity() + "' is not loaded nearby, skipped");
                    return true;
                }
                target = new Vec3(e.getX(), e.getEyeY(), e.getZ());
            } else {
                target = step.points().getFirst();
            }
            Vec3 eye = feet(player).add(0, player.getEyeHeight(), 0);
            Vec3 d = target.sub(eye);
            targetYaw = (float) Math.toDegrees(Math.atan2(-d.x(), d.z()));
            targetPitch = (float) -Math.toDegrees(Math.atan2(d.y(), Math.hypot(d.x(), d.z())));
        }
        int duration = Math.max(1, step.ticks());
        if (this.mode == Mode.GUIDE) {
            float yawDiff = Math.abs(Mth.wrapDegrees(targetYaw - player.getYRot()));
            float pitchDiff = Math.abs(targetPitch - player.getXRot());
            Vec3 eye = feet(player).add(0, player.getEyeHeight(), 0);
            double rad = Math.toRadians(targetYaw);
            this.guideTarget = eye.add(-Math.sin(rad) * 10, 0, Math.cos(rad) * 10);
            this.progressText = "Look " + (step.label() != null ? "at " + step.label() : "this way");
            if (yawDiff < 12 && pitchDiff < 20) {
                this.settleTicks++;
            } else {
                this.settleTicks = 0;
            }
            return this.settleTicks >= 8 || this.stepTicks > duration * 3 + 200;
        }
        // Ease from where we started to the target over the step's duration.
        float t = Math.min(1f, this.stepTicks / (float) duration);
        float eased = t * t * (3 - 2 * t);
        this.turnYaw = this.startYaw + Mth.wrapDegrees(targetYaw - this.startYaw) * eased;
        this.turnPitch = this.startPitch + (targetPitch - this.startPitch) * eased;
        this.turnRate = 30;
        boolean there = Math.abs(Mth.wrapDegrees(targetYaw - player.getYRot())) < 1.5 && Math.abs(targetPitch - player.getXRot()) < 1.5;
        return (t >= 1 && there) || this.stepTicks > duration + 40;
    }

    // --- other steps

    private boolean jump(LocalPlayer player) {
        if (this.mode == Mode.GUIDE) {
            this.progressText = "Jump";
            if (!player.onGround()) {
                this.settleTicks = 1;
            }
            return (this.settleTicks > 0 && player.onGround()) || this.stepTicks > 200;
        }
        if (player.onGround()) {
            if (this.settleTicks > 0) {
                // Landed after a jump.
                this.settleTicks = 0;
                if (--this.jumpsLeft <= 0) {
                    return true;
                }
            }
            this.keyJump = true;
        } else {
            this.settleTicks = 1;
        }
        return this.stepTicks > 40 * Math.max(1, this.steps.get(this.index).count()) + 40;
    }

    private boolean command(Step step, LocalPlayer player) {
        if (this.stepTicks == 1) {
            String refusal = LiveGuard.commandRefusal(step.text());
            if (refusal != null) {
                if (this.mode == Mode.GUIDE) {
                    note("Type /" + step.text(), 120);
                    event("asked the user to type /" + step.text() + " (" + refusal + ")");
                } else {
                    end(State.FAILED, "step " + (this.index + 1) + ": " + refusal);
                    return false;
                }
            } else {
                player.connection.sendCommand(step.text());
                event("sent /" + step.text());
            }
        }
        // Give the server a moment (a world change pauses the script by itself).
        return this.stepTicks >= 30;
    }

    private void marker(String text, int colour, LocalPlayer player) {
        if (Flashback.RECORDER == null) {
            event("marker '" + text + "' (not recording, so not saved)");
            return;
        }
        Vector3f pos = new Vector3f((float) player.getX(), (float) player.getY(), (float) player.getZ());
        String dimension = player.level().dimension().identifier().toString();
        Flashback.RECORDER.addMarker(new ReplayMarker(colour, new ReplayMarker.MarkerPosition(pos, dimension), "AI: " + text));
        event("marker '" + text + "' at " + WorldScanner.fmt(feet(player)));
    }

    private void record(String action) {
        boolean recording = Flashback.RECORDER != null;
        try {
            switch (action) {
                case "start" -> {
                    if (recording) {
                        event("recording was already running");
                    } else {
                        Flashback.startRecordingReplay();
                        this.startedRecording = true;
                        event("recording started");
                    }
                }
                case "pause", "resume" -> {
                    if (!recording) {
                        event("record " + action + ": not recording");
                    } else {
                        Flashback.pauseRecordingReplay(action.equals("pause"));
                        event("recording " + (action.equals("pause") ? "paused" : "resumed"));
                    }
                }
                case "finish" -> {
                    if (!recording) {
                        event("record finish: not recording");
                    } else {
                        Flashback.finishRecordingReplay();
                        this.startedRecording = false;
                        event("recording finished and saved to " + Flashback.getReplayFolder());
                    }
                }
                default -> event("unknown record action " + action);
            }
        } catch (Throwable t) {
            event("recording " + action + " failed: " + t);
        }
    }

    private void note(String text, int ticks) {
        this.hudNote = text;
        this.hudNoteUntil = this.ticks + Math.max(20, ticks);
    }

    // ------------------------------------------------------------------ end

    private void end(State state, String reason) {
        if (this.state != State.RUNNING) {
            return;
        }
        this.state = state;
        this.reason = reason;
        this.endedAt = System.currentTimeMillis();
        clearKeys();
        if (this.savedPauseOnLostFocus != null) {
            Minecraft.getInstance().options.pauseOnLostFocus = this.savedPauseOnLostFocus;
        }
        String what = switch (state) {
            case FINISHED -> "finished";
            case STOPPED -> "stopped: " + reason;
            case FAILED -> "failed: " + reason;
            case RUNNING -> "running";
        };
        event(what);
        if (this.startedRecording && Flashback.RECORDER != null && state != State.FINISHED) {
            event("recording is still running (finish it with the recording tool or Flashback's button)");
        }
        chat("AI script " + what);
        if (state == State.FAILED) {
            ActivityLog.error("Script " + this.name + " " + what);
        } else {
            ActivityLog.info("Script " + this.name + " " + what);
        }
    }

    // ------------------------------------------------------------------ helpers

    private void event(String text) {
        String line = String.format(Locale.ROOT, "%6.1fs %s", this.ticks / 20.0, text);
        synchronized (this.events) {
            this.events.addLast(line);
            while (this.events.size() > 60) {
                this.events.removeFirst();
            }
        }
    }

    private static Vec3 feet(LocalPlayer player) {
        return new Vec3(player.getX(), player.getY(), player.getZ());
    }

    private static Entity findEntity(String query) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        UUID uuid = null;
        try {
            uuid = UUID.fromString(query);
        } catch (IllegalArgumentException ignored) {
        }
        for (Entity e : level.entitiesForRendering()) {
            if (e == Minecraft.getInstance().player) {
                continue;
            }
            if (uuid != null && e.getUUID().equals(uuid)) {
                return e;
            }
        }
        if (uuid != null) {
            return null;
        }
        // Names: exact first, then ignoring colours/quotes, then the nearest whose name contains the text.
        String q = clean(query);
        Entity contains = null;
        double best = Double.MAX_VALUE;
        LocalPlayer self = Minecraft.getInstance().player;
        for (Entity e : level.entitiesForRendering()) {
            if (e == self) {
                continue;
            }
            String name = clean(e.getName().getString());
            if (name.equals(q)) {
                return e;
            }
            if (!q.isEmpty() && name.contains(q)) {
                double d = self == null ? 0 : e.distanceToSqr(self);
                if (d < best) {
                    best = d;
                    contains = e;
                }
            }
        }
        return contains;
    }

    static String clean(String s) {
        return s.replaceAll("\u00a7.", "").replace("\"", "").replace("'", "").trim().toLowerCase(Locale.ROOT);
    }

    private static void chat(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui != null && mc.gui.hud != null) {
            mc.gui.hud.getChat().addClientSystemMessage(Component.literal("[flashback-mcp] " + text));
        }
    }

    /** Status for script_status (client thread). */
    public JsonObject status() {
        JsonObject json = new JsonObject();
        json.addProperty("id", this.id);
        json.addProperty("name", this.name);
        json.addProperty("mode", this.mode.name().toLowerCase(Locale.ROOT));
        json.addProperty("state", this.state.name().toLowerCase(Locale.ROOT));
        if (this.reason != null) {
            json.addProperty("reason", this.reason);
        }
        json.addProperty("step", Math.min(this.index + 1, this.steps.size()));
        json.addProperty("steps", this.steps.size());
        if (this.state == State.RUNNING && this.index < this.steps.size()) {
            json.addProperty("current", this.steps.get(this.index).describe());
            if (!this.progressText.isEmpty()) {
                json.addProperty("progress", this.progressText);
            }
            if (this.waitingForWorld > 0) {
                json.addProperty("waiting", "for the world to load");
            }
        }
        json.addProperty("elapsedSeconds", Math.round(((this.endedAt > 0 ? this.endedAt : System.currentTimeMillis()) - this.startedAt) / 100.0) / 10.0);
        json.addProperty("recording", Flashback.RECORDER != null);
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            json.add("position", WorldScanner.vec(feet(player)));
            double speed = Math.hypot(player.getX() - player.xo, player.getZ() - player.zo) * 20;
            json.addProperty("speedBlocksPerSecond", Math.round(speed * 100) / 100.0);
        }
        JsonArray log = new JsonArray();
        synchronized (this.events) {
            for (String e : this.events) {
                log.add(e);
            }
        }
        json.add("events", log);
        return json;
    }

    public boolean isRunning() {
        return this.state == State.RUNNING;
    }
}
