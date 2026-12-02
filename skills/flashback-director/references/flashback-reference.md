# Flashback and flashback-mcp reference

## add_keyframes: exact fields

```json
{"type":"camera","keyframes":[{"tick":100,"position":[x,y_feet,z],"yaw":0,"pitch":10,"roll":0,"interpolation":"smooth"}],
 "track_index":null, "new_track":false, "track_name":"...", "description":"undo text"}
```

| type | keyframe fields (plus `tick`, optional `interpolation`) |
|---|---|
| camera | `position` [feet], `yaw`, `pitch`, `roll` (0) |
| camera_orbit | `center`, `distance`, `yaw`, `pitch` (0) |
| track_entity | `entity` (name or UUID), `body_part` HEAD/BODY/ROOT (HEAD), `yaw_offset`, `pitch_offset`, `position_offset` [xyz], `view_offset` [right, up, back], `roll` |
| fov | `fov` |
| tickrate | `tickrate` (20 normal) |
| freeze | `frozen` (true), `delay` (0) |
| time_of_day | `time` (0–24000) |
| camera_shake | `frequency_x`, `amplitude_x`, optional `frequency_y`, `amplitude_y` (setting y splits the axes) |
| timelapse | `ticks` (output tick); interpolation is ignored |

- Raw form: `{"tick":N, "json":{...}}`, using Flashback's own keyframe JSON as `get_timeline` returns it. Use it to copy or paste keyframes between scenes.
- A keyframe at an existing tick on the same track replaces the old one.
- Without `track_index`, keyframes go to the first enabled track of that type, which is created if missing. Use `new_track:true` (with `track_name`) to keep alternative takes side by side, then `set_track enabled:false` on the losing take instead of deleting it.
- Interpolation names: smooth, linear, ease_in, ease_out, ease_in_out, hold, hermite.
- **Scope:** keyframes and in/out belong to the **current scene**. `switch_scene` first.

## make_shot

- Required: `type`, `start_tick`, `end_tick`, and either `player` or `target_position`.
- Optional:
  - `distance`, `height` (above the eyes), `angle` (0 behind, 90 right, 180 front, 270 left).
  - `orbit_degrees` (orbit; default 180, negative = reverse).
  - `camera_position` (static, eye coordinates).
  - `fov` (adds an FOV keyframe).
  - `key_interval` (default 20 ticks before simplification).
  - `new_scene`.
  - `set_in_out` (default true).
  - `preview_frames` (default 4, max 8).
- It auto-scans the range ±40 ticks if it isn't scanned yet. It smooths the target path, pushes the camera out of walls, writes SMOOTH camera keys (feet), and returns a framing report: in-frame %, centred %, occluded %, plus notes.
- Defaults (distance / height): orbit 6/1.5 · follow 4/1.2 @15° · front 5/0.5 · side 6/0.5 · flyby 6/1.0 · static 10/3 @45° · crane 4→8 / rises about 6 · top_down 0/20.
- **Fixing a bad report:**
  - If in-frame is below 80%, increase distance or use a wider FOV.
  - If occlusion is above 20%, change `angle` or raise `height`.
  - If the path is jittery, increase `key_interval` to 30–40.

## Capture tools

- `screenshot`: `tick`, `camera_position` (eye) + `yaw`/`pitch` or `look_at`, `use_keyframes`, `width` (160–1920, default 960).
- `sample_frames`: `start_tick`, `end_tick`, `frames` (≤12). Uses keyframes by default. Pass `camera_position` for a fixed camera.
- `top_down_map`: `center`, `height` (60), `tick`. Image top = north (−Z), right = east (+X). It reports the approximate visible blocks.
- Each capture runs a tiny export: the editor hides briefly. It fails when the game is fullscreen or Flashback is already exporting. Don't call captures in tight loops: batch the frames with `sample_frames`.

## Scan data

- `scan_replay` (`start_tick`, `end_tick`, `sample_every` = 5) is a job, so use `wait_job`. A 1.5 h replay takes minutes. Results persist per replay, and later scans merge.
- Event types: `player_death`, `death`, `kill_message`, `damage`, `player_damage`, `explosion`, `totem`, `advancement`, `challenge`, `crit`, `block_break`, `chat`, `title`, `lightning`, `boss`, plus the derived `fast_travel`, `big_fall` and `gathering`.
- Default weights: player_death 12, totem 10, challenge 9, kill_message 8, advancement 6, explosion 5, lightning 4, big_fall 4, player_damage 3, fast_travel 3, death 3, title 2, gathering 2, damage 1.5, crit 1, chat 0.3, block_break 0.15.
- `find_highlights` takes `window_seconds` (20), `max`, and `weights` (an override map).
- `query_events` takes `types`, `player`, a range and `limit`. `get_trajectory` takes `player`, a range and `every` (20).

## set_visuals field names (ReplayVisuals)

Call `get_visuals` first; it shows the current values. Pass `changes` as `{field: value}`.

| Group | Fields |
|---|---|
| HUD | `showChat`, `showBossBar`, `showTitleText`, `showScoreboard`, `showActionBar`, `showHotbar` |
| World | `renderBlocks`, `renderEntities`, `renderPlayers`, `renderParticles`, `renderSky`, `skyColour` [r,g,b 0–1], `renderNametags`, `renderBeaconBeams` |
| Fog | `overrideFog`, `overrideFogStart`, `overrideFogEnd` (0–512), `overrideFogColour`, `fogColour` [r,g,b] |
| Camera | `overrideFov`, `overrideFovAmount`, `overrideRoll`, `overrideRollAmount`, `overrideCameraShake`, `cameraShakeSplitParams`, `cameraShakeXFrequency`, `cameraShakeXAmplitude`, `cameraShakeYFrequency`, `cameraShakeYAmplitude` |
| Environment | `overrideWeatherMode` (NONE, CLEAR, OVERCAST, RAINING, SNOWING, THUNDERING), `overrideTimeOfDay` (−1 = off, else 0–24000), `overrideNightVision` |
| Editor guides | `ruleOfThirdsGuide`, `centerGuide`, `cameraPath`, `sizing`, `changeAspectRatio` |
| Packs | `disableServerResourcePack` |

Visuals overrides are global for the replay. Keyframes (fov, time_of_day, camera_shake) are per scene and animatable. Prefer keyframes when the value should change during a shot.

## Player options and filters

- `set_player_options`: `player`, `hide_during_export`, `hide_nametag`, `glowing` (default/force_glow/force_no_glow), `name_override` ("" clears), `mute_voice`, `hide_cape`, `audio_source` (export audio heard from this player: good for tracking a distant subject).
- `set_filters`: `entities` [ids], `particles` [ids], `mode` add/remove/set, `hide_all_spectators`. Common entity ids to hide: `minecraft:item`, `minecraft:experience_orb`, `minecraft:arrow`, `minecraft:armor_stand`.

## Game options

- `get_game_options` lists the names. Common ones: `renderDistance`, `simulationDistance`, `particles` (ALL, DECREASED, MINIMAL), `cloudStatus` (OFF, FAST, FANCY), `entityShadows`, `bobView`, `gamma`, `fov`, `graphicsMode`.
- These are the user's global settings. Fullscreen can't be set. Tell the user what you changed.

## Shaders (Iris)

`shaders` with `action:"status"` shows the current pack, whether it's enabled, and the available packs. `select` + `pack` (file or folder name) also enables it. `enable` and `disable` toggle it. Switching packs reloads them, which takes a few seconds. Review frames afterwards.

## Flashback behaviour worth knowing

- Scenes = independent keyframe sets and in/out ranges. Export names can include `%scene%`.
- If no in/out is set, the export spans the first to last active keyframe.
- **Markers:** markers recorded during recording are read-only. Claude's markers live in `config/flashback-mcp/markers/` and are re-applied whenever the replay opens. `add_marker` with `position` makes clicking the marker aim the camera.
- **The editor's yellow path line** shows the camera route. The user sees it while reviewing, so a messy path with many keys looks bad. Keep paths clean.
- Block Overrides, the audio track and per-player skin overrides exist in Flashback, but they have no tools here. Suggest them to the user when useful (e.g. "remove that wall with Block Overrides").
- **Export pitfalls to warn about:**
  - Exports must run windowed.
  - Heavy shaders and SSAA 4× are slow.
  - Exporting with no audio is the default. Tick Audio, and Stereo, if wanted.
- **Seeking is asynchronous.** After `seek`, the tick in `get_status` may lag by a tick.
- `recording` (start/pause/resume/finish) works only in a normal world, not inside a replay.

## Connection

- **Local (default):** the game serves MCP on `127.0.0.1:8765/mcp` (token). AI clients launch the stdio bridge `java -jar ~/.flashback-mcp/flashback-mcp-bridge.jar --stdio`, which reads the token from `~/.flashback-mcp/connection.json`. With the game closed, the bridge lists cached tools and calls return "game offline".
- **Remote relay:** the game connects out to a relay (`flashback-mcp-relay.jar`). The AI talks to the relay's MCP endpoint. `relay_status`, `list_cached` and `get_cached` work while the game is off.
- **Tool profiles:**
  - `full`: about 50 tools.
  - `core`: about 20 tools, for clients with tool limits or small models.
  - Set it in AI Log → Settings, with bridge `--profile core`, or with HTTP `?profile=core`.
- `get_guide` (topic guide, camera, editing, reference, setup) returns these docs to any client. MCP resources (`flashback://docs/...`) and prompts (`make_montage`, `showcase_build`, `review_scene`, `connect_help`) carry the same content.
- In the game, the **AI Log** window (menu bar, next to Keybinds) has three tabs:
  - **Log:** every call, errors in red, and Undo.
  - **Connect AI:** per-client setup with Copy and "Run for me".
  - **Settings:** tool profile, image size, port and token.
