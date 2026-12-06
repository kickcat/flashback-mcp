package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.flashback.Flashback;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.live.PathFinder;
import dev.kickcat.flashbackmcp.common.live.ScriptSpec;
import dev.kickcat.flashbackmcp.common.live.TourPlanner;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.config.ModConfig;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.live.LevelGrid;
import dev.kickcat.flashbackmcp.live.LiveGuard;
import dev.kickcat.flashbackmcp.live.ScriptRunner;
import dev.kickcat.flashbackmcp.live.WorldScanner;
import dev.kickcat.flashbackmcp.tool.Args;
import dev.kickcat.flashbackmcp.tool.ToolException;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Live-world tools: read the area and the player, plan walks and tours, and run scripts that walk
 * the player (auto mode) or guide the user (guide mode) while Flashback records.
 */
public final class LiveTools {

    private LiveTools() {
    }

    public static void register(ToolRegistry r) {
        r.registerQuiet("get_player_state",
            "The user's own player in a live world: position, velocity and speed, size, game mode, flying, health, food, "
                + "effects, attributes, held items, the server and ping, whether the AI may move the player here (auto mode), "
                + "which commands scripts may send, and whether Flashback is recording.",
            Schema.object().build(), a -> playerState());

        r.register("scan_area",
            "Reads the loaded world around a point (live world or replay): a top-down character map of where a player can walk "
                + "(with height levels), and points of interest such as server NPCs, holograms, signs, portals, beacons and banners, "
                + "numbered on the map. Read-only. Use it before planning a route or camera shots.",
            Schema.object()
                .numberArray("center", "[x, y, z] centre (default: the player in a live world, the camera in a replay)")
                .integer("radius", "Blocks around the centre (default 48, max 128)")
                .integer("cell_size", "Blocks per map character (default: chosen so the map is at most 129 wide)")
                .integer("reference_y", "Floor height the map is relative to (default: the centre's Y)")
                .bool("include_map", "Include the character map (default true)")
                .build(),
            LiveTools::scanArea);

        r.register("find_path",
            "Finds a walking route between two feet positions over the loaded blocks (walk, jump up 1 block, drop up to 3; avoids "
                + "lava, fire, cactus and portals). Returns a few waypoints, length, jumps and walking time. Works in a live world or a replay.",
            Schema.object()
                .numberArray("from", "[x, y, z] start (default: the player)")
                .numberArray("to", "[x, y, z] goal")
                .integer("max_nodes", "Search limit (default 60000, max 200000)")
                .required("to").build(),
            LiveTools::findPath);

        r.register("plan_tour",
            "Plans a walking tour for recording: picks spread-out points of interest from scan_area (or the points you give), orders "
                + "them into a short route, finds a spot to stand and look at each, checks each leg is walkable, and returns a ready "
                + "script for run_script (with markers at every stop). Does not move anything.",
            Schema.object()
                .numberArray("center", "[x, y, z] centre of the area to tour (default: the player)")
                .integer("radius", "Area radius in blocks (default 48, max 128)")
                .objectArray("points", "Your own stops instead of scanned ones: [{\"pos\": [x,y,z], \"label\": \"fountain\"}]")
                .stringArray("types", "Only these point types, e.g. [\"npc\", \"hologram\", \"portal\"]")
                .integer("max_stops", "Most stops (default 8)")
                .number("min_spacing", "Least distance between stops in blocks (default 8)")
                .number("view_distance", "How far from each point to stand, blocks (default 4)")
                .integer("dwell_ticks", "Time to stay at each stop, ticks (default 40)")
                .bool("sprint", "Sprint between stops (default false)")
                .bool("record", "Wrap the script in Flashback record start/finish (default true)")
                .bool("return_to_start", "Walk back to the start at the end (default false)")
                .build(),
            LiveTools::planTour);

        r.register("run_script",
            "Runs a live-world script (a JSON list of steps). mode \"auto\": the AI moves the player by pressing keys (like a player) "
                + "and turning smoothly; allowed in singleplayer and on servers the user allowed with /fmcp allow. mode \"guide\": the "
                + "user walks while the screen shows an arrow and what to do; always allowed. Steps: walk_to [x,y,z] (path-finds), "
                + "walk_path [[x,y,z],...], walk {ticks} (straight), look_at [x,y,z], look_at_entity \"name\", look {yaw,pitch}, wait "
                + "ticks, jump n, sneak true/false, sprint true/false, hotbar 1-9, marker \"text\", record start|pause|resume|finish, "
                + "command \"/lobby\" (only allowed commands), note \"text\", repeat {times, steps}. Options: label, sprint, tolerance, "
                + "face / face_entity (walk while facing something), ticks, timeout_ticks. Returns at once; follow with script_status. "
                + "Read get_guide topic \"live\" for examples.",
            Schema.object()
                .objectArray("steps", "The script: [{\"walk_to\": [x,y,z], \"label\": \"gate\"}, {\"wait\": 40}, ...]")
                .enumString("mode", "auto (AI walks) or guide (user walks). Default auto where allowed, else guide", "auto", "guide")
                .string("name", "Short name shown on screen")
                .bool("record", "Start Flashback recording first and finish it at the end (default false)")
                .bool("auto_markers", "Add a replay marker when a labelled walk_to/walk_path is reached (default true)")
                .integer("max_seconds", "Stop after this long (default 600; the user's limit applies)")
                .required("steps").build(),
            LiveTools::runScript);

        r.registerAsync("script_status",
            "State of the current or last script: step, progress, position, speed, events (stops reached, markers, recording, "
                + "problems) and why it ended. Give wait_seconds to wait until it ends (up to 90 s per call).",
            Schema.object().integer("wait_seconds", "Wait up to this many seconds for the script to end (0-90, default 0)").build(),
            LiveTools::scriptStatus);

        r.register("stop_script", "Stops the running script; the user gets control back. Recording is left as it is.",
            Schema.object().build(), a -> {
                boolean stopped = ScriptRunner.stop("stopped by the AI");
                return ToolResults.text(stopped ? "Stopping the script." : "No script is running.");
            });
    }

    // ------------------------------------------------------------------ player state

    private static JsonObject playerState() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            throw new ToolException("Not in a world");
        }
        JsonObject json = Json.entityDetail(player, null);
        json.remove("distance");
        json.addProperty("inReplay", FB.inReplay());
        if (FB.inReplay()) {
            json.addProperty("note", "In a replay this is Flashback's camera player, not a recorded player.");
        }
        json.addProperty("gameMode", mc.gameMode == null ? "unknown" : mc.gameMode.getPlayerMode().getName());
        json.addProperty("flying", player.getAbilities().flying);
        json.addProperty("mayFly", player.getAbilities().mayfly);
        json.addProperty("food", player.getFoodData().getFoodLevel());
        json.addProperty("selectedHotbarSlot", player.getInventory().getSelectedSlot() + 1);
        json.addProperty("server", LiveGuard.serverKey());
        json.addProperty("serverName", LiveGuard.serverName());
        PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(player.getUUID());
        if (info != null) {
            json.addProperty("pingMs", info.getLatency());
        }
        json.addProperty("aiMayMovePlayer", LiveGuard.autoMoveAllowed());
        if (!LiveGuard.autoMoveAllowed() && !FB.inReplay()) {
            json.addProperty("howToAllow", "Only the user can allow auto mode here: /fmcp allow in Minecraft chat. Guide mode always works.");
        }
        ModConfig config = FlashbackMcpMod.config();
        json.addProperty("scriptCommands", config.scriptCommands ? String.join(", ", config.scriptAllowedCommands) : "off");
        json.addProperty("recording", Flashback.RECORDER != null);
        json.addProperty("windowFocused", mc.isWindowActive());
        ScriptRunner script = ScriptRunner.current();
        if (script != null && script.isRunning()) {
            json.addProperty("script", "running");
        }
        return ToolResults.json(json);
    }

    // ------------------------------------------------------------------ scan

    private static Level level() {
        Level level = Minecraft.getInstance().level;
        if (level == null) {
            throw new ToolException("Not in a world or replay");
        }
        return level;
    }

    private static Vec3 here() {
        Entity camera = Minecraft.getInstance().getCameraEntity();
        if (camera == null) {
            camera = Minecraft.getInstance().player;
        }
        if (camera == null) {
            throw new ToolException("Not in a world or replay");
        }
        return new Vec3(camera.getX(), camera.getY(), camera.getZ());
    }

    private static Vec3 vec(Args a, String name) {
        double[] v = a.vec3(name);
        return new Vec3(v[0], v[1], v[2]);
    }

    private static JsonObject scanArea(Args a) {
        Level level = level();
        Vec3 center = a.has("center") ? vec(a, "center") : here();
        WorldScanner.Scan scan = WorldScanner.scan(level, center, a.intValue("radius", 48), a.optInt("cell_size"),
            a.optInt("reference_y"), a.bool("include_map", true), Minecraft.getInstance().player);
        if (FB.inReplay()) {
            scan.json().addProperty("note", "Replay: the map shows blocks at the current tick.");
        }
        return ToolResults.json(scan.json());
    }

    // ------------------------------------------------------------------ path

    private static JsonObject findPath(Args a) {
        Level level = level();
        Vec3 from = a.has("from") ? vec(a, "from") : feet();
        Vec3 to = vec(a, "to");
        int maxNodes = Math.max(1000, Math.min(200_000, a.intValue("max_nodes", 60_000)));
        PathFinder.Result result;
        try {
            result = new PathFinder(new LevelGrid(level)).find(from, to, maxNodes, 2);
        } catch (IllegalArgumentException e) {
            throw new ToolException(e.getMessage() + " (from " + fmt(from) + "; give a feet position on top of a block)");
        }
        JsonObject json = new JsonObject();
        json.addProperty("found", !result.partial());
        if (!result.goalStandable()) {
            json.addProperty("note", "Nobody can stand at or near the goal " + fmt(to) + " (inside blocks, in the air, or unloaded). "
                + "Give a feet position on top of a block (scan_area shows walkable cells and floorLevels). The route ends at the closest reachable point.");
        } else if (result.partial()) {
            json.addProperty("note", "The goal is not reachable on foot (or is outside the loaded area). The route ends at the closest reachable point.");
        }
        json.add("from", vecJson(from));
        json.add("end", vecJson(result.goal()));
        json.addProperty("lengthBlocks", Math.round(result.length() * 10) / 10.0);
        json.addProperty("jumps", result.jumps());
        json.addProperty("walkSeconds", Math.round(result.length() / 4.317 * 10) / 10.0);
        json.addProperty("sprintSeconds", Math.round(result.length() / 5.612 * 10) / 10.0);
        JsonArray waypoints = new JsonArray();
        for (PathFinder.Waypoint wp : result.waypoints()) {
            JsonObject o = new JsonObject();
            o.add("pos", vecJson(wp.pos()));
            if (wp.jump()) {
                o.addProperty("jump", true);
            }
            waypoints.add(o);
        }
        json.add("waypoints", waypoints);
        json.addProperty("explored", result.explored());
        return ToolResults.json(json);
    }

    private static Vec3 feet() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            throw new ToolException("Not in a world");
        }
        if (FB.inReplay()) {
            return here();
        }
        return new Vec3(player.getX(), player.getY(), player.getZ());
    }

    // ------------------------------------------------------------------ tour

    private static JsonObject planTour(Args a) {
        Level level = level();
        Vec3 start = feet();
        Vec3 center = a.has("center") ? vec(a, "center") : start;
        int radius = Math.max(8, Math.min(WorldScanner.MAX_RADIUS, a.intValue("radius", 48)));
        List<TourPlanner.Poi> pois = new ArrayList<>();
        if (a.has("points")) {
            int i = 1;
            for (JsonElement e : a.array("points")) {
                JsonObject o = e.getAsJsonObject();
                Vec3 pos;
                try {
                    pos = ScriptSpec.vec(o.get("pos"), "points[" + i + "].pos");
                } catch (ScriptSpec.SpecException ex) {
                    throw new ToolException(ex.getMessage());
                }
                String label = o.has("label") ? o.get("label").getAsString() : "stop " + i;
                pois.add(new TourPlanner.Poi(label, "point", pos, 100 - i));
                i++;
            }
        } else {
            List<String> types = a.stringList("types");
            for (WorldScanner.Found f : WorldScanner.pointsOfInterest(level, center, radius, (int) Math.floor(center.y() + 0.01))) {
                if (types.isEmpty() || types.contains(f.type())) {
                    if (f.type().equals("player")) {
                        continue;
                    }
                    pois.add(new TourPlanner.Poi(f.label(), f.type(), f.pos(), f.priority()));
                }
            }
            if (pois.isEmpty()) {
                throw new ToolException("No points of interest found within " + radius + " blocks"
                    + (types.isEmpty() ? "" : " of types " + types) + ". Give your own points, or a larger radius.");
            }
        }
        TourPlanner.Options options = new TourPlanner.Options(
            Math.max(1, Math.min(30, a.intValue("max_stops", 8))),
            a.doubleValue("min_spacing", 8),
            Math.max(1.5, Math.min(16, a.doubleValue("view_distance", 4))),
            Math.max(0, Math.min(400, a.intValue("dwell_ticks", 40))),
            a.bool("sprint", false),
            a.bool("return_to_start", false),
            60_000);
        TourPlanner.Plan plan = TourPlanner.plan(new LevelGrid(level), start, pois, options);
        JsonObject json = new JsonObject();
        JsonArray stops = new JsonArray();
        int n = 1;
        for (TourPlanner.Stop stop : plan.stops()) {
            JsonObject o = new JsonObject();
            o.addProperty("n", n++);
            o.addProperty("label", stop.poi().label());
            o.addProperty("type", stop.poi().type());
            o.add("lookAt", vecJson(stop.poi().pos()));
            o.add("standAt", vecJson(stop.standAt()));
            o.addProperty("walkBlocks", Math.round(stop.walkLength() * 10) / 10.0);
            stops.add(o);
        }
        json.add("stops", stops);
        if (!plan.skipped().isEmpty()) {
            JsonArray skipped = new JsonArray();
            plan.skipped().forEach(skipped::add);
            json.add("skipped", skipped);
        }
        json.addProperty("walkBlocks", Math.round(plan.walkLength() * 10) / 10.0);
        json.addProperty("estimatedSeconds", plan.estimatedTicks() / 20);
        boolean record = a.bool("record", true);
        json.add("script", TourPlanner.toScript(plan, options, record, start));
        json.addProperty("next", plan.stops().isEmpty()
            ? "No reachable stops. Try other points or a larger view_distance."
            : "Show the plan to the user, then call run_script with this script (mode auto if allowed here, else guide).");
        return ToolResults.json(json);
    }

    // ------------------------------------------------------------------ scripts

    private static JsonObject runScript(Args a) {
        if (FB.inReplay()) {
            throw new ToolException("Scripts run in a live world, not inside a replay. Close the replay and join the world first.");
        }
        if (Minecraft.getInstance().player == null) {
            throw new ToolException("Not in a world. The user must join a world or server first.");
        }
        if (Minecraft.getInstance().player.isDeadOrDying()) {
            throw new ToolException("The player is dead. The user must press Respawn first.");
        }
        List<ScriptSpec.Step> steps;
        try {
            steps = ScriptSpec.parse(a.array("steps"));
        } catch (ScriptSpec.SpecException e) {
            throw new ToolException("Script error: " + e.getMessage());
        }
        String modeArg = a.string("mode", null);
        ScriptRunner.Mode mode;
        String note = null;
        if (modeArg == null) {
            mode = LiveGuard.autoMoveAllowed() ? ScriptRunner.Mode.AUTO : ScriptRunner.Mode.GUIDE;
            if (mode == ScriptRunner.Mode.GUIDE) {
                note = "Auto mode is not allowed on this server, so this runs in guide mode (the user walks). " + LiveGuard.autoMoveRefusal();
            }
        } else {
            mode = modeArg.equalsIgnoreCase("guide") ? ScriptRunner.Mode.GUIDE : ScriptRunner.Mode.AUTO;
        }
        if (mode == ScriptRunner.Mode.AUTO) {
            String refusal = LiveGuard.autoMoveRefusal();
            if (refusal != null) {
                throw new ToolException(refusal);
            }
        }
        boolean hasCommand = steps.stream().anyMatch(s -> s.action() == ScriptSpec.Action.COMMAND);
        if (hasCommand && mode == ScriptRunner.Mode.AUTO) {
            for (ScriptSpec.Step s : steps) {
                if (s.action() == ScriptSpec.Action.COMMAND) {
                    String refusal = LiveGuard.commandRefusal(s.text());
                    if (refusal != null) {
                        throw new ToolException("Script error: " + refusal);
                    }
                }
            }
        }
        if (a.bool("record", false)) {
            List<ScriptSpec.Step> wrapped = new ArrayList<>();
            wrapped.add(recordStep("start"));
            wrapped.addAll(steps);
            wrapped.add(recordStep("finish"));
            steps = wrapped;
        }
        String name = a.string("name", "script");
        ScriptRunner runner = ScriptRunner.start(name, mode, steps, a.bool("auto_markers", true), a.intValue("max_seconds", 600));
        JsonObject json = new JsonObject();
        json.addProperty("started", true);
        json.addProperty("mode", mode.name().toLowerCase(Locale.ROOT));
        json.addProperty("steps", steps.size());
        if (note != null) {
            json.addProperty("note", note);
        }
        json.addProperty("next", "Call script_status (with wait_seconds) to follow it. The user can take control at any time.");
        json.add("status", runner.status());
        return ToolResults.json(json);
    }

    private static ScriptSpec.Step recordStep(String action) {
        JsonArray one = new JsonArray();
        JsonObject o = new JsonObject();
        o.addProperty("record", action);
        one.add(o);
        return ScriptSpec.parse(one).getFirst();
    }

    private static CompletableFuture<JsonObject> scriptStatus(Args a) {
        int wait = Math.max(0, Math.min(90, a.intValue("wait_seconds", 0)));
        return CompletableFuture.supplyAsync(() -> {
            long until = System.currentTimeMillis() + wait * 1000L;
            while (System.currentTimeMillis() < until) {
                ScriptRunner r = ScriptRunner.current();
                if (r == null || !r.isRunning()) {
                    break;
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            CompletableFuture<JsonObject> result = new CompletableFuture<>();
            Minecraft.getInstance().execute(() -> {
                ScriptRunner r = ScriptRunner.current();
                result.complete(r == null ? ToolResults.text("No script has run yet.") : ToolResults.json(r.status()));
            });
            return result.join();
        });
    }

    // ------------------------------------------------------------------ helpers

    private static JsonArray vecJson(Vec3 v) {
        JsonArray a = new JsonArray();
        a.add(Math.round(v.x() * 100) / 100.0);
        a.add(Math.round(v.y() * 100) / 100.0);
        a.add(Math.round(v.z() * 100) / 100.0);
        return a;
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", v.x(), v.y(), v.z());
    }
}
