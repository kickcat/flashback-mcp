package dev.kickcat.flashbackmcp.common.live;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.common.plan.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The step language for live-world scripts. A script is a JSON array of steps; each step is an
 * object whose action key names what to do, e.g. {"walk_to": [10, 64, -3], "sprint": true}.
 * Scripts are data, not code: only these actions exist, so a script can never run arbitrary
 * programs on the user's computer.
 */
public final class ScriptSpec {

    public enum Action {
        WALK_TO, WALK_PATH, WALK, LOOK_AT, LOOK, WAIT, JUMP, SNEAK, SPRINT, HOTBAR, MARKER, RECORD, COMMAND, NOTE
    }

    /** Options every step may have. */
    private static final Set<String> COMMON = Set.of("label");

    private static final Map<String, Action> ACTION_KEYS = new LinkedHashMap<>();
    private static final Map<Action, Set<String>> OPTIONS = new LinkedHashMap<>();

    static {
        ACTION_KEYS.put("walk_to", Action.WALK_TO);
        ACTION_KEYS.put("walk_path", Action.WALK_PATH);
        ACTION_KEYS.put("walk", Action.WALK);
        ACTION_KEYS.put("look_at", Action.LOOK_AT);
        ACTION_KEYS.put("look_at_entity", Action.LOOK_AT);
        ACTION_KEYS.put("look", Action.LOOK);
        ACTION_KEYS.put("wait", Action.WAIT);
        ACTION_KEYS.put("jump", Action.JUMP);
        ACTION_KEYS.put("sneak", Action.SNEAK);
        ACTION_KEYS.put("sprint", Action.SPRINT);
        ACTION_KEYS.put("hotbar", Action.HOTBAR);
        ACTION_KEYS.put("marker", Action.MARKER);
        ACTION_KEYS.put("record", Action.RECORD);
        ACTION_KEYS.put("command", Action.COMMAND);
        ACTION_KEYS.put("note", Action.NOTE);

        OPTIONS.put(Action.WALK_TO, Set.of("sprint", "tolerance", "face", "face_entity", "timeout_ticks"));
        OPTIONS.put(Action.WALK_PATH, Set.of("sprint", "tolerance", "face", "face_entity", "timeout_ticks"));
        OPTIONS.put(Action.WALK, Set.of("ticks", "seconds", "yaw", "sprint"));
        OPTIONS.put(Action.LOOK_AT, Set.of("ticks"));
        OPTIONS.put(Action.LOOK, Set.of("yaw", "pitch", "ticks"));
        OPTIONS.put(Action.WAIT, Set.of());
        OPTIONS.put(Action.JUMP, Set.of());
        OPTIONS.put(Action.SNEAK, Set.of());
        OPTIONS.put(Action.SPRINT, Set.of());
        OPTIONS.put(Action.HOTBAR, Set.of());
        OPTIONS.put(Action.MARKER, Set.of("color"));
        OPTIONS.put(Action.RECORD, Set.of());
        OPTIONS.put(Action.COMMAND, Set.of());
        OPTIONS.put(Action.NOTE, Set.of("ticks"));
    }

    public static final int MAX_STEPS = 2000;
    public static final int MAX_WAIT_TICKS = 20 * 60 * 5;

    /**
     * One parsed step. Positions are feet positions. {@code entity} is a player name or UUID for
     * look_at_entity / face_entity.
     */
    public record Step(Action action, String label, List<Vec3> points, Vec3 face, String faceEntity, String entity,
                       int ticks, Double yaw, Double pitch, Boolean sprint, double tolerance, int timeoutTicks,
                       boolean flag, int count, String text, int color) {

        /** Short human description for status and the on-screen panel. */
        public String describe() {
            String name = this.label != null ? " '" + this.label + "'" : "";
            return switch (this.action) {
                case WALK_TO -> "walk to" + name + " " + fmt(this.points.getFirst());
                case WALK_PATH -> "walk a path of " + this.points.size() + " points" + name;
                case WALK -> "walk straight for " + seconds(this.ticks) + (this.yaw != null ? " facing yaw " + Math.round(this.yaw) : "");
                case LOOK_AT -> "look at " + (this.entity != null ? this.entity : fmt(this.points.getFirst())) + name;
                case LOOK -> "turn to" + (this.yaw != null ? " yaw " + Math.round(this.yaw) : "") + (this.pitch != null ? " pitch " + Math.round(this.pitch) : "");
                case WAIT -> "wait " + seconds(this.ticks) + name;
                case JUMP -> "jump" + (this.count > 1 ? " x" + this.count : "");
                case SNEAK -> this.flag ? "start sneaking" : "stop sneaking";
                case SPRINT -> this.flag ? "sprint from now on" : "walk (no sprint) from now on";
                case HOTBAR -> "select hotbar slot " + this.count;
                case MARKER -> "marker '" + this.text + "'";
                case RECORD -> "recording: " + this.text;
                case COMMAND -> "command " + this.text;
                case NOTE -> "note: " + this.text;
            };
        }
    }

    public static final class SpecException extends RuntimeException {
        public SpecException(String message) {
            super(message);
        }
    }

    private ScriptSpec() {
    }

    /** Parses and validates a script; repeat blocks are expanded. Throws SpecException with the step number. */
    public static List<Step> parse(JsonArray steps) {
        List<Step> out = new ArrayList<>();
        parseInto(steps, out, "", 0);
        if (out.isEmpty()) {
            throw new SpecException("The script has no steps");
        }
        return out;
    }

    private static void parseInto(JsonArray steps, List<Step> out, String prefix, int depth) {
        for (int i = 0; i < steps.size(); i++) {
            String where = "step " + prefix + (i + 1);
            JsonElement element = steps.get(i);
            if (!element.isJsonObject()) {
                throw new SpecException(where + ": each step must be an object like {\"walk_to\": [x, y, z]}");
            }
            JsonObject o = element.getAsJsonObject();
            if (o.has("repeat")) {
                if (depth >= 3) {
                    throw new SpecException(where + ": repeat blocks can be nested at most 3 deep");
                }
                JsonObject rep = o.get("repeat").isJsonObject() ? o.getAsJsonObject("repeat") : null;
                if (rep == null || !rep.has("steps") || !rep.get("steps").isJsonArray()) {
                    throw new SpecException(where + ": use {\"repeat\": {\"times\": 3, \"steps\": [...]}}");
                }
                int times = rep.has("times") ? rep.get("times").getAsInt() : 2;
                if (times < 1 || times > 100) {
                    throw new SpecException(where + ": repeat times must be 1..100");
                }
                for (int t = 0; t < times; t++) {
                    parseInto(rep.getAsJsonArray("steps"), out, prefix + (i + 1) + ".", depth + 1);
                }
                continue;
            }
            out.add(parseStep(o, where));
            if (out.size() > MAX_STEPS) {
                throw new SpecException("The script is too long (more than " + MAX_STEPS + " steps after expanding repeat)");
            }
        }
    }

    private static Step parseStep(JsonObject o, String where) {
        String actionKey = null;
        // "sprint" is an action on its own ({"sprint": true}) and an option of the walk actions.
        boolean sprintIsOption = o.has("sprint") && o.keySet().stream().anyMatch(k -> !k.equals("sprint") && ACTION_KEYS.containsKey(k));
        for (String key : o.keySet()) {
            if (sprintIsOption && key.equals("sprint")) {
                continue;
            }
            if (ACTION_KEYS.containsKey(key)) {
                if (actionKey != null) {
                    throw new SpecException(where + ": has two actions ('" + actionKey + "' and '" + key + "'); use one per step");
                }
                actionKey = key;
            }
        }
        if (actionKey == null) {
            throw new SpecException(where + ": no action. Use one of " + String.join(", ", ACTION_KEYS.keySet()) + " (or repeat)");
        }
        Action action = ACTION_KEYS.get(actionKey);
        for (String key : o.keySet()) {
            if (!key.equals(actionKey) && !COMMON.contains(key) && !OPTIONS.get(action).contains(key)) {
                throw new SpecException(where + " (" + actionKey + "): unknown option '" + key + "'. Allowed: "
                    + String.join(", ", OPTIONS.get(action)) + (OPTIONS.get(action).isEmpty() ? "label" : ", label"));
            }
        }
        JsonElement value = o.get(actionKey);
        String label = o.has("label") ? o.get("label").getAsString() : null;
        List<Vec3> points = new ArrayList<>();
        Vec3 face = o.has("face") ? vec(o.get("face"), where + " face") : null;
        String faceEntity = o.has("face_entity") ? o.get("face_entity").getAsString() : null;
        String entity = null;
        int ticks = 0;
        Double yaw = o.has("yaw") ? o.get("yaw").getAsDouble() : null;
        Double pitch = o.has("pitch") ? o.get("pitch").getAsDouble() : null;
        Boolean sprint = o.has("sprint") ? o.get("sprint").getAsBoolean() : null;
        double tolerance = o.has("tolerance") ? o.get("tolerance").getAsDouble() : 0.6;
        int timeout = o.has("timeout_ticks") ? o.get("timeout_ticks").getAsInt() : 0;
        boolean flag = false;
        int count = 1;
        String text = null;
        int color = 0x55AAFF;

        try {
            switch (action) {
                case WALK_TO -> points.add(vec(value, where));
                case WALK_PATH -> {
                    if (!value.isJsonArray() || value.getAsJsonArray().isEmpty()) {
                        throw new SpecException(where + ": walk_path needs [[x,y,z], ...]");
                    }
                    for (JsonElement p : value.getAsJsonArray()) {
                        points.add(vec(p, where));
                    }
                    if (points.size() > 200) {
                        throw new SpecException(where + ": walk_path has more than 200 points");
                    }
                }
                case WALK -> {
                    ticks = durationTicks(value, o, where);
                }
                case LOOK_AT -> {
                    if (actionKey.equals("look_at_entity")) {
                        entity = value.getAsString();
                    } else {
                        points.add(vec(value, where));
                    }
                    ticks = o.has("ticks") ? o.get("ticks").getAsInt() : 20;
                }
                case LOOK -> {
                    if (value.isJsonObject()) {
                        JsonObject v = value.getAsJsonObject();
                        yaw = v.has("yaw") ? v.get("yaw").getAsDouble() : yaw;
                        pitch = v.has("pitch") ? v.get("pitch").getAsDouble() : pitch;
                    }
                    if (yaw == null && pitch == null) {
                        throw new SpecException(where + ": look needs {\"yaw\": .., \"pitch\": ..}");
                    }
                    ticks = o.has("ticks") ? o.get("ticks").getAsInt() : 20;
                }
                case WAIT -> ticks = durationTicks(value, o, where);
                case JUMP -> count = value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsInt() : 1;
                case SNEAK, SPRINT -> flag = value.getAsBoolean();
                case HOTBAR -> {
                    count = value.getAsInt();
                    if (count < 1 || count > 9) {
                        throw new SpecException(where + ": hotbar slot must be 1..9");
                    }
                }
                case MARKER -> {
                    text = value.getAsString();
                    if (o.has("color")) {
                        color = parseColor(o.get("color").getAsString(), where);
                    }
                }
                case RECORD -> {
                    text = value.getAsString().toLowerCase(Locale.ROOT);
                    if (!Set.of("start", "pause", "resume", "finish", "stop").contains(text)) {
                        throw new SpecException(where + ": record must be start, pause, resume or finish");
                    }
                    if (text.equals("stop")) {
                        text = "finish";
                    }
                }
                case COMMAND -> {
                    text = value.getAsString().trim();
                    if (text.startsWith("/")) {
                        text = text.substring(1);
                    }
                    if (text.isEmpty()) {
                        throw new SpecException(where + ": empty command");
                    }
                }
                case NOTE -> {
                    text = value.getAsString();
                    ticks = o.has("ticks") ? o.get("ticks").getAsInt() : 60;
                }
            }
        } catch (SpecException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SpecException(where + " (" + actionKey + "): bad value (" + e.getMessage() + ")");
        }
        if (ticks < 0 || ticks > MAX_WAIT_TICKS) {
            throw new SpecException(where + ": duration must be 0.." + MAX_WAIT_TICKS + " ticks");
        }
        if (count < 1 || count > 50) {
            throw new SpecException(where + ": count must be 1..50");
        }
        if (tolerance < 0.2 || tolerance > 8) {
            throw new SpecException(where + ": tolerance must be 0.2..8 blocks");
        }
        return new Step(action, label, List.copyOf(points), face, faceEntity, entity, ticks, yaw, pitch, sprint,
            tolerance, timeout, flag, count, text, color);
    }

    private static int durationTicks(JsonElement value, JsonObject o, String where) {
        if (o.has("seconds")) {
            return (int) Math.round(o.get("seconds").getAsDouble() * 20);
        }
        if (o.has("ticks")) {
            return o.get("ticks").getAsInt();
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            return value.getAsInt();
        }
        if (value.isJsonObject()) {
            JsonObject v = value.getAsJsonObject();
            if (v.has("seconds")) {
                return (int) Math.round(v.get("seconds").getAsDouble() * 20);
            }
            if (v.has("ticks")) {
                return v.get("ticks").getAsInt();
            }
        }
        throw new SpecException(where + ": give a duration in ticks (20 = 1 s), e.g. {\"wait\": 40}");
    }

    public static Vec3 vec(JsonElement e, String where) {
        if (e != null && e.isJsonArray() && e.getAsJsonArray().size() == 3) {
            JsonArray a = e.getAsJsonArray();
            return new Vec3(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
        }
        if (e != null && e.isJsonObject() && e.getAsJsonObject().has("x")) {
            JsonObject o = e.getAsJsonObject();
            return new Vec3(o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble());
        }
        throw new SpecException(where + ": expected [x, y, z]");
    }

    private static int parseColor(String s, String where) {
        String hex = s.startsWith("#") ? s.substring(1) : s;
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            throw new SpecException(where + ": color must be like \"#ff8800\"");
        }
    }

    static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", v.x(), v.y(), v.z());
    }

    static String seconds(int ticks) {
        return String.format(Locale.ROOT, "%.1f s", ticks / 20.0);
    }

    /** Names of every action, for docs and errors. */
    public static Set<String> actionNames() {
        return ACTION_KEYS.keySet();
    }
}
