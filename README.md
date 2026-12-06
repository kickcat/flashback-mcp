# flashback-mcp

An addon for [Flashback](https://modrinth.com/mod/flashback) (Minecraft 26.2, Fabric) that lets an AI assistant work as your **assistant editor and camera operator**. The AI can place markers and camera keyframes (orbits, follows, cranes, reveals, slow-mo), set in/out points, build scenes, change visuals and shaders, and look through the camera to check its work. You review the result in Flashback and **export it yourself**: the AI never exports.

New in 0.3: the AI can also **record new footage** in a live world. It reads the area (walkable map, server NPCs, holograms, signs, portals), plans a walking tour, and either walks your player along it (auto mode) or shows you the way with an on-screen arrow (guide mode) while Flashback records.

It works with **any MCP client**: Claude Code, Claude Desktop, OpenAI Codex, Gemini CLI, Cursor, VS Code (Copilot), Windsurf, Zed, opencode, LM Studio, Cline and others.

> Not affiliated with Flashback, Mojang or Microsoft. Flashback is required and is installed separately.

[ภาษาไทยด้านล่าง](#ภาษาไทย)

## Install (3 steps)

1. Put these in your `mods` folder: [Fabric API](https://modrinth.com/mod/fabric-api), [Flashback](https://modrinth.com/mod/flashback) 0.43.x, and `flashback-mcp-<version>.jar` from [Releases](https://github.com/kickcat/flashback-mcp/releases). You need Minecraft 26.2 and Fabric Loader 0.19.3+.
2. Start Minecraft and open a replay. Open **AI Log** in the menu bar (next to Keybinds), then the **Connect AI** tab.
3. Pick your AI app and press **Copy**, or **Run for me** for Claude Code and Codex. Paste the config where the window tells you, then restart the app.

Then ask the AI something like *"make a 30-second montage of the fights in this replay"*.

**Or let your AI agent set it up.** Press **Copy setup prompt** and paste it into Claude Code, Codex or any agent with file access. The mod writes `~/.flashback-mcp/AGENT_SETUP.md` with exact, ready-to-use configs for this computer, and the agent follows it.

### How it connects

```
AI app ──stdio──► java -jar ~/.flashback-mcp/flashback-mcp-bridge.jar ──► Minecraft (127.0.0.1:8765, token)
```

- Everything stays on your computer. The game listens on localhost only, needs a token, and rejects requests from web pages.
- The token lives in `~/.flashback-mcp/connection.json`. The bridge reads it from there, so your AI configs contain no secrets.
- The bridge runs on the Java that Minecraft already uses, so there is nothing else to install. If the game is closed, the AI is told "game offline" instead of seeing errors.
- **Too many tools for your client?** In AI Log → Settings, set *Tools offered* to **Core** (about 20 tools). Cursor and small local models work better with this.
- **AI can't see images?** Every captured frame also comes with a text report: camera pose, where each player is on screen, how big they are, and whether blocks hide them.

### AI on another machine (advanced)

If your AI runs on a server (e.g. Claude Code on a VPS), run the relay there:

```bash
java -jar flashback-mcp-relay-<version>.jar                       # first start writes a config with a random token
java -jar flashback-mcp-relay-<version>.jar --print-connect-string # prints fmcp://<ip>:8766#<token>
claude mcp add --scope user --transport http flashback http://127.0.0.1:8765/mcp \
  --header "Authorization: Bearer <token>"
```

Open TCP 8766 on the server. In the game, go to AI Log → Connect AI → **On another machine**, paste the `fmcp://` link and press **Connect**. The game connects out to the server, so you don't need port forwarding at home. For HTTPS, put the relay behind a tunnel or reverse proxy and use `fmcps://`.

## The flashback-director skill

`skills/flashback-director/` is a guide for the AI: workflow, camera techniques with exact numbers, editing craft and setup help. It is bundled in the mod, so every client can read it:
- through the `get_guide` tool
- as MCP resources (`flashback://docs/...`)
- as MCP prompts (`make_montage`, `showcase_build`, `review_scene`, `connect_help`)

For Claude Code it is also an installable Skill. The mod copies it to `~/.flashback-mcp/skill/`, and **Install skill** in Connect AI puts it in `~/.claude/skills/`.

## Tools

| Group | Tools |
|---|---|
| Help | `get_guide` (the director guide, camera recipes, editing, reference, setup) |
| State / replay | `get_status`, `list_replays`, `open_replay`, `recording`, `seek`, `play`, `pause`, `set_speed` |
| Camera / players | `get_camera`, `set_camera`, `spectate`, `list_entities`, `get_entity` |
| Timeline | `get_timeline`, `set_in_out`, `add_marker`, `remove_marker`, `list_markers`, `add_keyframes`, `remove_keyframes`, `set_track`, `remove_track` |
| Scene / history | `create_scene`, `switch_scene`, `rename_scene`, `delete_scene`, `undo`, `redo` |
| Look | `get_visuals`, `set_visuals`, `set_player_options`, `set_filters`, `get_game_options`, `set_game_options`, `shaders` |
| See | `screenshot`, `sample_frames`, `top_down_map` |
| Analysis | `scan_replay`, `get_scan_summary`, `find_highlights`, `query_events`, `get_trajectory`, `make_shot` |
| Jobs | `job_status`, `wait_job`, `cancel_job`, `list_jobs` |
| Live world | `get_player_state`, `scan_area`, `find_path`, `plan_tour`, `run_script`, `script_status`, `stop_script` |

Every edit is a single undo step in Flashback named `AI: ...`, so Ctrl+Z works as usual.

## Recording with scripts (live world)

Ask the AI something like "record the lobby". It scans the area, shows you a tour plan (stops, time, mode), and after you agree runs a script while Flashback records. Every stop leaves a marker, so the AI can build shots from the new replay right away.

- **Guide mode** works everywhere. You walk; the top of the screen shows an arrow, the distance and what to do.
- **Auto mode** presses the movement keys for you, so the server sees ordinary movement. It is allowed only in singleplayer and on servers you allow yourself with `/fmcp allow` (then `/fmcp allow confirm`). The AI cannot grant this. **Many servers forbid automated movement: check their rules first.**
- W, A, S, D, Space, Esc or `/fmcp stop` stops a script at once.
- Scripts are JSON steps (walk, look, wait, jump, marker, record...), not code. They never send chat messages. Server commands such as `/lobby` need `/fmcp commands on` and must be on your list (`/fmcp commands add <name>`).
- `/fmcp` shows the status. AI Log → Settings lists the allowed servers.

## Notes

- While capturing (`screenshot`, `sample_frames`, the `make_shot` preview), the editor hides for a moment, like Flashback's own Export Screenshot. Captures don't work in fullscreen.
- Markers added by the AI are stored in `config/flashback-mcp/markers/` and restored each time the replay opens, because Flashback saves markers only while recording.
- For stereo sound, tick **Stereo Audio** in Flashback's export window (Flashback defaults to mono).

## Build

JDK 25 is required.

```bash
./gradlew build              # everything + tests
./gradlew :mod:build         # mod/build/libs/flashback-mcp-<version>.jar (also the stdio bridge: java -jar ... --stdio)
./gradlew :relay:fatJar      # relay/build/libs/flashback-mcp-relay-<version>.jar
./gradlew :mod:runClient     # dev game with Flashback (-PquickPlay=<world> to join a world directly)
```

| Folder | What it is |
|---|---|
| `mod/` | the Fabric mod, including the in-game GUI and the stdio bridge entry point |
| `relay/` | optional relay for an AI on another machine |
| `common/` | shared code: MCP protocol, stdio bridge, agent configs, shot planner, highlight finder |
| `skills/flashback-director/` | the AI guide (Skill), bundled into the jars |

Design notes: [PLAN.md](PLAN.md).

## License

[Apache License 2.0](LICENSE). You may use, modify and share this project, including in your own mods or tools, **as long as you give credit**: keep the [NOTICE](NOTICE) file (or credit "flashback-mcp by Kickcat.dev" with a link to this repository) and say what you changed.

สัญญาอนุญาต Apache 2.0: นำไปใช้ แก้ไข หรือแจกต่อได้ รวมถึงเอาไปใส่ในโปรเจกต์ของตัวเอง **แต่ต้องใส่เครดิต** โดยเก็บไฟล์ NOTICE ไว้ หรือเขียนเครดิต "flashback-mcp by Kickcat.dev" พร้อมลิงก์มาที่รีโปนี้ และบอกด้วยว่าแก้อะไรไปบ้าง

---

## ภาษาไทย

ม็อดเสริมของ Flashback (Minecraft 26.2, Fabric) ให้ AI เป็นผู้ช่วยตัดต่อและตากล้อง: วาง marker, keyframe กล้อง (orbit, follow, crane, slow-mo ฯลฯ), in/out, scene, ปรับ visuals/shader และดูภาพจากกล้องเพื่อตรวจงานเอง คุณตรวจใน Flashback แล้ว **กด Export เอง** (AI ไม่ export ให้)

ใช้ได้กับ AI ที่รองรับ MCP ทุกตัว: Claude Code, Claude Desktop, Codex, Gemini CLI, Cursor, VS Code, Windsurf, Zed, opencode, LM Studio และอื่นๆ

### ติดตั้ง 3 ขั้น

1. ใส่ในโฟลเดอร์ `mods` ให้ครบ: Fabric API, Flashback 0.43.x และ `flashback-mcp-<version>.jar` จากหน้า Releases
2. เปิดเกม → เปิด replay → เมนู **AI Log** (ข้าง Keybinds) → แท็บ **Connect AI**
3. เลือกแอป AI ที่ใช้ แล้วกด **Copy** (Claude Code / Codex กด **Run for me** ได้เลย) วาง config ตามที่หน้าต่างบอก แล้วรีสตาร์ทแอป AI

หรือกด **Copy setup prompt** แล้ววางให้ Claude Code หรือ agent ตัวไหนก็ได้ มันจะอ่าน `~/.flashback-mcp/AGENT_SETUP.md` (ม็อดเขียน config ที่ตรงกับเครื่องคุณไว้ให้แล้ว) แล้วตั้งค่าให้เอง

- ทุกอย่างอยู่ในเครื่อง: เกมเปิดพอร์ตแค่ localhost ใช้ token และกันเว็บไซต์สั่งเกม
- token อยู่ใน `~/.flashback-mcp/connection.json` ไม่ต้องใส่ใน config ของ AI
- ถ้า tool เยอะเกินสำหรับแอป (เช่น Cursor หรือโมเดล local ตัวเล็ก) ไปที่ AI Log → Settings → Tools offered → **Core**
- AI ที่ดูภาพไม่ได้ก็ใช้ได้: ทุกภาพมีคำอธิบายเป็นข้อความด้วย (กล้องอยู่ไหน ผู้เล่นอยู่ตรงไหนของจอ ใหญ่แค่ไหน โดนบล็อกบังไหม)

**AI อยู่อีกเครื่อง (เช่น VPS):** รัน `flashback-mcp-relay.jar` บนเซิร์ฟเวอร์ แล้วใช้ `--print-connect-string` เพื่อเอาลิงก์ `fmcp://...` จากนั้นในเกมเลือก **On another machine** → Paste → Connect (ดูหัวข้อ "AI on another machine" ด้านบน)

ทุกคำสั่งที่แก้ไขไทม์ไลน์เป็น undo 1 ขั้นชื่อ `AI: ...` กด Ctrl+Z ได้ตามปกติ

### อัดฉากด้วยสคริปต์ (0.3)

สั่ง AI เช่น "อัดฉากใน lobby ให้หน่อย" AI จะ:
1. สแกนพื้นที่ (แผนที่ทางเดิน, NPC, hologram, ป้าย, portal)
2. เสนอเส้นทางทัวร์ให้คุณดูก่อน
3. พอคุณตกลง ก็รันสคริปต์พร้อมอัด Flashback และปัก marker ทุกจุดที่ผ่าน เพื่อให้ไปวางกล้องต่อใน replay ได้ทันที

- **โหมด guide:** คุณเดินเอง จอบอกทางด้วยลูกศร ระยะทาง และสิ่งที่ต้องทำ ใช้ได้ทุกเซิร์ฟเวอร์
- **โหมด auto:** ระบบกดปุ่มเดินให้เหมือนคนกด
  - ใช้ได้เฉพาะ singleplayer หรือเซิร์ฟเวอร์ที่คุณพิมพ์ `/fmcp allow` แล้วตามด้วย `/fmcp allow confirm` เอง
  - AI อนุญาตตัวเองไม่ได้
  - **หลายเซิร์ฟเวอร์ห้ามใช้ระบบเดินอัตโนมัติ ควรเช็กกฎก่อน**
- **หยุดสคริปต์:** กด W A S D, Space, Esc หรือพิมพ์ `/fmcp stop` แล้วหยุดทันที
- **สคริปต์เป็นข้อมูล JSON ไม่ใช่โค้ด:** ไม่พิมพ์แชทเอง ส่วนคำสั่งอย่าง `/lobby` ต้องเปิดด้วย `/fmcp commands on` และคำสั่งนั้นต้องอยู่ในรายการที่อนุญาต (`/fmcp commands add <ชื่อ>`)
