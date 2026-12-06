package dev.kickcat.flashbackmcp.common.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The editing guide (the same text as the Claude Code skill), bundled in the jar and offered to
 * every MCP client three ways: the get_guide tool (works everywhere), MCP resources and MCP
 * prompts (for clients that support them).
 */
public final class Docs {

    public record Doc(String topic, String uri, String title, String description, String path) {
    }

    public record PromptArg(String name, String description, boolean required) {
    }

    public record Prompt(String name, String title, String description, List<PromptArg> arguments) {
    }

    public static final List<Doc> DOCS = List.of(
        new Doc("guide", "flashback://docs/guide", "Director guide",
            "Start here: role, hard rules (never export), conventions (ticks, yaw, feet vs eye), workflow, shot picker, key numbers, handoff.",
            "flashback-director/SKILL.md"),
        new Doc("camera", "flashback://docs/camera-techniques", "Camera techniques",
            "30+ camera moves (orbit, push-in, crane, reveal, dolly zoom, whip pan, slow-mo, freeze, timelapse, FPV, track_entity) with keyframe JSON.",
            "flashback-director/references/camera-techniques.md"),
        new Doc("editing", "flashback://docs/editing", "Editing craft",
            "Shot sizes, angles, composition, 180/30 degree rules, pacing, genre templates (PvP, build showcase, SMP, trailer, vertical), review checklist.",
            "flashback-director/references/editing.md"),
        new Doc("reference", "flashback://docs/reference", "Tool and Flashback reference",
            "Exact keyframe fields, make_shot defaults, capture tools, scan event names, set_visuals fields, player options, shaders, Flashback behaviour.",
            "flashback-director/references/flashback-reference.md"),
        new Doc("setup", "flashback://docs/setup", "Setup and connection help",
            "How the mod connects to AI clients (local or remote relay) and how to diagnose 'game offline' or missing tools.",
            "flashback-director/references/setup.md"),
        new Doc("live", "flashback://docs/live-recording", "Live recording",
            "Recording new footage in a live world: scan_area, plan_tour, run_script (auto or guide mode), permissions, script steps, examples.",
            "flashback-director/references/live-recording.md"));

    public static final List<Prompt> PROMPTS = List.of(
        new Prompt("make_montage", "Make a montage",
            "Find the best moments in the open replay and build one scene per shot, ready for the user to review and export.",
            List.of(new PromptArg("subject", "Player to focus on (optional)", false),
                new PromptArg("length_seconds", "Target total length in seconds (optional, default 30)", false),
                new PromptArg("style", "Style or genre, e.g. pvp, cinematic, funny (optional)", false))),
        new Prompt("showcase_build", "Showcase a build",
            "Plan establishing, orbit, fly-through and detail shots of a build or place.",
            List.of(new PromptArg("location", "Centre of the build as 'x y z' or a description (optional: uses the camera position)", false),
                new PromptArg("mood", "e.g. sunset, night, epic (optional)", false))),
        new Prompt("review_scene", "Review the current scene",
            "Render frames of the current scene, check framing and motion, and fix problems.",
            List.of()),
        new Prompt("record_area", "Record an area",
            "Scan the live world around the player, plan a walking tour past the interesting places, and record it with Flashback.",
            List.of(new PromptArg("what", "What to record, e.g. 'the lobby' (optional)", false))),
        new Prompt("connect_help", "Connection help",
            "Diagnose why the game is not connected or tools are missing.",
            List.of()));

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private Docs() {
    }

    public static Doc byTopicOrUri(String key) {
        if (key == null) {
            return null;
        }
        String k = key.trim().toLowerCase(Locale.ROOT);
        for (Doc doc : DOCS) {
            if (doc.topic.equals(k) || doc.uri.equals(key.trim())) {
                return doc;
            }
        }
        return null;
    }

    /** Text of a bundled doc (YAML front matter removed), or null when it is not in the jar. */
    public static String text(Doc doc) {
        return CACHE.computeIfAbsent(doc.path, path -> {
            try (InputStream in = Docs.class.getResourceAsStream("/flashback-mcp/docs/" + path)) {
                if (in == null) {
                    return "";
                }
                return stripFrontMatter(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                return "";
            }
        });
    }

    static String stripFrontMatter(String text) {
        if (!text.startsWith("---")) {
            return text;
        }
        int end = text.indexOf("\n---", 3);
        if (end < 0) {
            return text;
        }
        int next = text.indexOf('\n', end + 4);
        return next < 0 ? "" : text.substring(next + 1).stripLeading();
    }

    // ------------------------------------------------------------------ get_guide tool

    public static final String GUIDE_TOOL = "get_guide";

    public static JsonObject guideToolDefinition() {
        JsonObject tool = new JsonObject();
        tool.addProperty("name", GUIDE_TOOL);
        StringBuilder topics = new StringBuilder();
        for (Doc doc : DOCS) {
            topics.append(doc.topic).append(" (").append(doc.description).append(") ");
        }
        tool.addProperty("description",
            "Returns the Flashback editing guide. READ topic 'guide' BEFORE your first edit in a session, and 'camera' before hand-building camera moves. Topics: "
                + topics.toString().trim());
        String[] names = DOCS.stream().map(Doc::topic).toArray(String[]::new);
        tool.add("inputSchema", Schema.object().enumString("topic", "Which part (default guide)", names).build());
        return tool;
    }

    public static JsonObject callGuideTool(JsonObject arguments) {
        String topic = arguments != null && arguments.has("topic") ? arguments.get("topic").getAsString() : "guide";
        Doc doc = byTopicOrUri(topic);
        if (doc == null) {
            return ToolResults.error("Unknown topic '" + topic + "'. Topics: "
                + String.join(", ", DOCS.stream().map(Doc::topic).toList()));
        }
        String text = text(doc);
        if (text.isEmpty()) {
            return ToolResults.error("The guide is not bundled in this build");
        }
        return ToolResults.text(text);
    }

    // ------------------------------------------------------------------ MCP resources

    public static JsonArray resourceList() {
        JsonArray array = new JsonArray();
        for (Doc doc : DOCS) {
            JsonObject r = new JsonObject();
            r.addProperty("uri", doc.uri);
            r.addProperty("name", doc.topic);
            r.addProperty("title", doc.title);
            r.addProperty("description", doc.description);
            r.addProperty("mimeType", "text/markdown");
            array.add(r);
        }
        return array;
    }

    /** resources/read result, or null for an unknown URI. */
    public static JsonObject readResource(String uri) {
        Doc doc = byTopicOrUri(uri);
        if (doc == null || !doc.uri.equals(uri)) {
            return null;
        }
        JsonObject content = new JsonObject();
        content.addProperty("uri", doc.uri);
        content.addProperty("mimeType", "text/markdown");
        content.addProperty("text", text(doc));
        JsonArray contents = new JsonArray();
        contents.add(content);
        JsonObject result = new JsonObject();
        result.add("contents", contents);
        return result;
    }

    // ------------------------------------------------------------------ MCP prompts

    public static JsonArray promptList() {
        JsonArray array = new JsonArray();
        for (Prompt prompt : PROMPTS) {
            JsonObject p = new JsonObject();
            p.addProperty("name", prompt.name);
            p.addProperty("title", prompt.title);
            p.addProperty("description", prompt.description);
            JsonArray args = new JsonArray();
            for (PromptArg arg : prompt.arguments) {
                JsonObject a = new JsonObject();
                a.addProperty("name", arg.name);
                a.addProperty("description", arg.description);
                a.addProperty("required", arg.required);
                args.add(a);
            }
            p.add("arguments", args);
            array.add(p);
        }
        return array;
    }

    /** prompts/get result, or null for an unknown prompt. */
    public static JsonObject getPrompt(String name, JsonObject arguments) {
        String text = switch (name) {
            case "make_montage" -> "Make a montage from the replay that is open in Flashback"
                + arg(arguments, "subject", " focusing on ", "")
                + ", about " + arg(arguments, "length_seconds", "", "30") + " seconds long"
                + arg(arguments, "style", ", style: ", "") + ".\n"
                + "Scan the replay, pick the strongest moments, write a short shot list, then build one scene per shot "
                + "(varied shot sizes and angles), review each with sample_frames, and finish with a handoff note. Never export.";
            case "showcase_build" -> "Make a cinematic showcase of "
                + (arg(arguments, "location", "x", "").isEmpty() ? "the build around the current camera position"
                    : "the build at " + arg(arguments, "location", "", ""))
                + (arg(arguments, "mood", "x", "").isEmpty() ? "" : " with a " + arg(arguments, "mood", "", "") + " mood") + ".\n"
                + "Use top_down_map to understand the layout, then plan an establishing crane, a slow constant-speed orbit, "
                + "a fly-through and detail push-ins, each in its own scene. Review with sample_frames. Never export.";
            case "review_scene" -> "Review the current Flashback scene: call get_timeline, render it with sample_frames "
                + "(use_keyframes true, 8 frames), check framing, occlusion, horizon and motion speed against the guide's "
                + "checklist, fix what is wrong, and report what you changed.";
            case "record_area" -> "Record " + (arg(arguments, "what", "x", "").isEmpty() ? "the area around my player"
                    : arg(arguments, "what", "", "")) + " in my live world with Flashback.\n"
                + "Read get_guide topic 'live' first. Check get_player_state, scan_area, then plan_tour; show me the stops, the time "
                + "and the mode (auto only if allowed here, else guide) and wait for my OK before run_script. Follow it with "
                + "script_status, then open the new replay and use the AI markers to build shots.";
            case "connect_help" -> "Help me connect: read get_guide topic 'setup', check the connection (get_status or relay_status) "
                + "and walk me through fixing it.";
            default -> null;
        };
        if (text == null) {
            return null;
        }
        Doc guide = name.equals("record_area") ? byTopicOrUri("live") : DOCS.get(0);
        String full = text + "\n\nFollow this guide:\n\n" + text(guide);

        JsonObject content = new JsonObject();
        content.addProperty("type", "text");
        content.addProperty("text", full);
        JsonObject message = new JsonObject();
        message.addProperty("role", "user");
        message.add("content", content);
        JsonArray messages = new JsonArray();
        messages.add(message);
        JsonObject result = new JsonObject();
        for (Prompt p : PROMPTS) {
            if (p.name.equals(name)) {
                result.addProperty("description", p.description);
            }
        }
        result.add("messages", messages);
        return result;
    }

    private static String arg(JsonObject arguments, String key, String prefix, String fallback) {
        if (arguments != null && arguments.has(key) && !arguments.get(key).isJsonNull()) {
            String value = arguments.get(key).getAsString().trim();
            if (!value.isEmpty()) {
                return prefix + value;
            }
        }
        return fallback.isEmpty() ? "" : prefix + fallback;
    }
}
