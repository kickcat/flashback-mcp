package dev.kickcat.flashbackmcp.tool;

/** Conventions sent to Claude in the MCP initialize response. */
public final class ToolGuide {

    private ToolGuide() {
    }

    public static final String INSTRUCTIONS = """
        flashback-mcp controls the Flashback replay editor inside Minecraft. You are the user's assistant editor and \
        camera operator: you arrange the timeline (markers, camera keyframes, in/out, scenes, visuals); the user reviews \
        it in Flashback, fine-tunes and exports by hand. Never try to export videos.

        FIRST: call get_guide (topic "guide") once per session before editing; topic "camera" has recipes for camera \
        moves (orbit, push-in, crane, reveal, dolly zoom, slow-mo, timelapse...) and "editing" has pacing and composition.

        Conventions:
        - Time is in replay ticks: 20 ticks = 1 second. Timecodes are m:ss.cc.
        - Coordinates are Minecraft world coordinates. Yaw: 0 = south (+Z), 90 = west (-X), 180 = north, -90 = east. \
        Pitch: negative looks up, 90 looks straight down. add_keyframes/set_camera positions are FEET positions \
        (eye - 1.62); screenshot/sample_frames camera_position is the EYE position.
        - Every editing tool call becomes ONE undo step in Flashback named "AI: ...", so the user can Ctrl+Z it.
        - Keep keyframes sparse so the user can drag them; prefer make_shot (it simplifies paths).
        - Put each shot in its own scene (create_scene, e.g. "01 orbit fight Alice") and set its in/out.
        - Every captured frame comes with a text report (camera pose, where players are on screen, hidden or not): \
        use it even if you cannot see images.
        - "game offline" means Minecraft is not running: tell the user once and stop.
        - Live worlds (not a replay): get_player_state, scan_area, find_path, plan_tour and run_script record NEW footage \
        (read get_guide topic "live"). Auto mode moves the player only where the user allowed it (/fmcp allow); otherwise \
        use guide mode. Show the plan and get the user's OK before moving their player.

        Typical workflow: get_status -> open_replay if needed -> scan_replay + wait_job -> find_highlights -> \
        for each moment: create_scene, make_shot (orbit/follow/side/flyby/static/crane/top_down/front), check the \
        preview frames, adjust, set_in_out -> sample_frames to review -> tell the user what to check and how to export.
        """;
}
