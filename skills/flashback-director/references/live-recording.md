# Live recording: read the world, plan a route, walk it while Flashback records

Use this when the user wants new footage recorded, for example "record the lobby", "walk me around spawn", or "film this area". You read the area, plan a route, and run a script. The script either walks the player (auto mode) or shows the user where to walk (guide mode). Flashback records while it runs, and you edit the replay afterwards with the normal tools.

## The key idea

In Flashback **the camera is free**. While recording, the player's job is only:
1. **To be near what should be filmed.** Flashback records what the server sends, which is the area around the player. Walk past everything you want to film.
2. **To act, when the player is in the shot.** For example, walking through the lobby as the hero of the clip.

You place the real camera moves later, in the replay, with `make_shot` or `add_keyframes`. So a recording walk should be complete and calm, not cinematic. When the player *is* the subject, walk at a steady pace and turn smoothly. The script engine already does this.

## Tools

| Tool | What it does | Where it works |
|---|---|---|
| `get_player_state` | Position, velocity and speed, size, game mode, flying, health, food, effects, attributes, items, server, ping, whether you may move the player (`aiMayMovePlayer`), allowed commands, recording | live (and the replay camera) |
| `scan_area` | Top-down walkability map, floor levels, and numbered points of interest (NPCs, holograms, signs, portals, beacons, banners, heads...) | live and replay |
| `find_path` | Walking route between two feet positions (waypoints, length, jumps, seconds) | live and replay |
| `plan_tour` | Picks and orders stops, finds where to stand at each, checks every leg, and returns a ready script | live and replay |
| `run_script` | Runs a script in `auto` or `guide` mode | live only |
| `script_status` | Step, progress, position, speed, events and the end reason. `wait_seconds` (up to 90) waits for the end | live |
| `stop_script` | Stops the script | live |
| `list_entities`, `get_entity` | Every entity, with speed, size, state, attributes, equipment, hologram text, and NPC detection (a player not in the tab list) | live and replay |
| `recording` | Start, pause, resume or finish a Flashback recording | live |

Reading tools never send anything to the server.

## Permissions (only the user can grant them)

- **Guide mode** works everywhere. The user walks, and the top of the screen shows an arrow, the distance and what to do. The script moves on as they arrive.
- **Auto mode** presses movement keys for the player, exactly like a person holding W, so the server sees normal movement. It is allowed:
  - in singleplayer
  - on servers the user allowed by typing **`/fmcp allow`** (and then `/fmcp allow confirm`)
- **You cannot grant permission yourself.** If `aiMayMovePlayer` is false, tell the user in one line that they can type `/fmcp allow` (warn that many servers forbid automated movement), or use guide mode. Don't press the issue.
- **`command` steps** need `/fmcp commands on`, and the command must be on the user's list. The list defaults to lobby, hub and spawn; the user adds more with `/fmcp commands add <name>`. Scripts never send chat messages.
- **The user can take over at any time.** W, A, S, D, Space or Esc stops an auto script, and so do opening a menu, `/fmcp stop`, death or a disconnect. A server switch (for example `/lobby` on a network) pauses the script until the new world loads, then it continues.

## Workflow

1. Run `get_status` and then `get_player_state`. Check that the user is in a live world, which server it is, and whether `aiMayMovePlayer` is true.
2. Run `scan_area` (radius 32–64). Read the map and the points of interest. Tell the user in two or three lines what is there, for example "spawn platform with 4 NPC portals north, a fountain at the centre, parkour start east".
3. Plan the route:
   - **Recommended:** run `plan_tour` (optionally with `types: ["npc","hologram","portal"]` and `max_stops: 6`).
   - Or write the steps yourself, using `find_path` to check tricky legs.
4. Show the user the stops and the estimated time, and say which mode it will run in. **Start the walk only after the user agrees.** Moving their player is a visible action on a real server.
5. Run `run_script` with the script. Use `record: true` (or the record steps that `plan_tour` already adds) so Flashback records exactly this walk.
6. Follow it with `script_status` and `wait_seconds: 60`, repeating until `state` is not `running`. Report the stops reached and any problems.
7. Afterwards:
   - Run `recording` with action finish if it is still running (the script finishes it when it was wrapped).
   - Then `list_replays` and `open_replay`.
   - Every labelled stop left a marker named `AI: <label>` with its position. `list_markers` shows them, and you use those ticks and positions to place shots.

## Script reference

A script is a JSON array of steps. Each step has one action and optional options.

| Step | Example | Notes |
|---|---|---|
| `walk_to` | `{"walk_to": [12, 64, -30], "label": "fountain"}` | Path-finds around walls, jumps up 1 block and drops up to 3. Avoids lava, fire, cactus and portals. Options: `sprint`, `tolerance` (default 0.6 blocks), `face` [x,y,z] or `face_entity` "name" (walk while looking at something, e.g. strafing past an NPC), `timeout_ticks` (default 2400) |
| `walk_path` | `{"walk_path": [[0,64,0],[10,64,5]]}` | Visits each point in order, with the same options |
| `walk` | `{"walk": 60, "yaw": 90}` | Walks straight forward for N ticks (yaw optional). Good for a steady hero walk |
| `look_at` | `{"look_at": [5, 70, 5], "ticks": 30}` | Smooth turn over `ticks` (eased) |
| `look_at_entity` | `{"look_at_entity": "Notch"}` | Player name or UUID |
| `look` | `{"look": {"yaw": 180, "pitch": -10}}` | Absolute angles. Yaw 0 south, 90 west, 180 north, -90 east |
| `wait` | `{"wait": 40}` | Ticks (20 = 1 s), or `{"wait": {"seconds": 2}}` |
| `jump` | `{"jump": 2}` | Number of jumps |
| `sneak` | `{"sneak": true}` | Stays on until `{"sneak": false}` |
| `sprint` | `{"sprint": true}` | Default for the walks that follow |
| `hotbar` | `{"hotbar": 1}` | Selects a slot (1–9) |
| `marker` | `{"marker": "gate opens", "color": "#ff8800"}` | Saved into the recording (only while recording) |
| `record` | `{"record": "start"}` | Also `pause`, `resume`, `finish` |
| `command` | `{"command": "/lobby"}` | Only allowed commands. In guide mode a disallowed command becomes a prompt for the user |
| `note` | `{"note": "Wait for the boss bar"}` | Text on the user's screen |
| `repeat` | `{"repeat": {"times": 3, "steps": [...]}}` | At most 100 times, nested up to 3 deep |

Any step can have a `label`. Labelled walks leave a marker (`auto_markers`, on by default).

Run options:
- `mode`: `auto` or `guide`. The default is auto where allowed, otherwise guide.
- `record`: wraps the script in record start and finish.
- `name`: shown on screen.
- `max_seconds`: default 600. The user's own limit (20 minutes) also applies.

### Example: lobby tour, recorded

```json
{"name": "lobby tour", "record": true, "steps": [
  {"look": {"yaw": 180, "pitch": 0}, "ticks": 30},
  {"wait": 40},
  {"walk_to": [0.5, 65, -18.5], "label": "01 portals"},
  {"look_at": [0.5, 67, -26], "ticks": 30},
  {"wait": 60},
  {"walk_to": [14.5, 64, -4.5], "label": "02 fountain", "face": [8, 65, -6]},
  {"wait": 40},
  {"walk": 80, "yaw": -90, "label": "03 hero walk"},
  {"wait": 20}
]}
```

### Example: hero walk past an NPC row

Use `face_entity` to keep the head turned towards the NPC while walking past it:

```json
[{"walk_to": [20.5, 64, 3.5], "face_entity": "Shop", "label": "shop row"}]
```

## Recording tips

- **Before recording**, ask the user to hide what shouldn't be filmed:
  - F1 doesn't matter, because Flashback doesn't record the HUD.
  - Chat and tab-list entries are not visible in the replay camera either.
- **Leave 2–3 s of `wait`** at the start and end of a recording. These are handles for the edit.
- **Movement speeds:**
  - Walking is 4.3 blocks/s and sprinting 5.6.
  - For footage where the player is the subject, walk and don't sprint. Turns read better slowly (`ticks` 30–40 for a 90° turn).
- **Large areas:** the server only sends chunks within its view distance. Walk within about 3–4 chunks of everything you want in the replay.
- **NPCs and holograms** in lobbies are often fake players (`npc`, "not in the tab list") and text displays. `scan_area` lists their text so you can label stops by name.
- **Problems are in the events list.** If the script fails with "stuck" or "no walkable way", read the events, run `scan_area` around that spot, and pick another stand point. Doors, fences, glass panes and moving platforms are the usual causes.
