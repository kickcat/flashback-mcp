package dev.kickcat.flashbackmcp.common.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import java.util.Locale;
import java.util.Set;

/**
 * Tool sets offered to clients. Some AI clients cap the number of tools or get worse with many,
 * and small local models do better with fewer choices: "core" keeps the essentials.
 */
public final class ToolProfiles {

    public static final String FULL = "full";
    public static final String CORE = "core";

    /** Enough to find moments, build shots in scenes, look at them and undo. */
    public static final Set<String> CORE_TOOLS = Set.of(
        Docs.GUIDE_TOOL, "relay_status",
        "get_status", "list_replays", "open_replay", "seek", "get_camera", "list_entities",
        "get_timeline", "set_in_out", "add_marker", "add_keyframes", "remove_keyframes",
        "create_scene", "switch_scene", "undo",
        "screenshot", "sample_frames",
        "scan_replay", "wait_job", "find_highlights", "make_shot", "set_visuals",
        "get_player_state", "scan_area", "plan_tour", "run_script", "script_status", "stop_script", "recording");

    private ToolProfiles() {
    }

    public static String normalize(String profile) {
        if (profile == null) {
            return FULL;
        }
        String p = profile.trim().toLowerCase(Locale.ROOT);
        return p.equals(CORE) ? CORE : FULL;
    }

    public static JsonArray filter(JsonArray tools, String profile) {
        if (!CORE.equals(normalize(profile))) {
            return tools;
        }
        JsonArray filtered = new JsonArray();
        for (JsonElement tool : tools) {
            if (tool.isJsonObject() && tool.getAsJsonObject().has("name")
                && CORE_TOOLS.contains(tool.getAsJsonObject().get("name").getAsString())) {
                filtered.add(tool);
            }
        }
        return filtered;
    }
}
