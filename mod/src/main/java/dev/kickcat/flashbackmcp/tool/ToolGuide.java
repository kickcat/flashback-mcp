package dev.kickcat.flashbackmcp.tool;

/** Conventions sent to Claude in the MCP initialize response. */
public final class ToolGuide {

    private ToolGuide() {
    }

    public static final String INSTRUCTIONS = """
        flashback-mcp controls the Flashback replay editor inside Minecraft. You are the user's assistant editor: \
        you arrange the timeline (markers, camera keyframes, in/out, scenes, visuals); the user reviews it in \
        Flashback, fine-tunes and exports by hand. Never try to export videos.

        Conventions:
        - Time is in replay ticks: 20 ticks = 1 second. Timecodes are m:ss.cc.
        - Coordinates are Minecraft world coordinates. Yaw: 0 = south (+Z), 90 = west (-X), 180 = north, -90 = east. \
        Pitch: negative looks up, 90 looks straight down.
        - Every editing tool call becomes ONE undo step in Flashback named "Claude: ...", so the user can Ctrl+Z it.
        - Keep keyframes sparse and clean so the user can drag them: prefer make_shot (it simplifies paths) over \
        many hand-placed keyframes.
        - Put each shot in its own scene (create_scene) named like "01 orbit fight Alice" and set its in/out, \
        unless the user asks otherwise. Flashback scenes are like Premiere sequences: one continuous range each.
        - Markers you add carry a description; write why the moment matters.

        Typical workflow:
        1. get_status (is a replay open?) -> list_replays/open_replay if needed.
        2. scan_replay (a job; wait_job) to find highlights and record player paths.
        3. For each highlight: create_scene, make_shot (orbit/follow/side/flyby/static/crane/top_down/front), \
        check the returned preview frames, adjust, set_in_out.
        4. screenshot / sample_frames to look at any moment from any camera.
        Long operations (scan_replay, sample_frames with many frames) return a job id: call wait_job.
        """;
}
