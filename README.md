# flashback-mcp

ม็อดเสริมสำหรับ [Flashback](https://modrinth.com/mod/flashback) (Minecraft 26.2, Fabric) ที่ให้ Claude Code ช่วยจัดไทม์ไลน์ replay ผ่าน MCP: วาง marker, keyframe กล้อง, in/out, scene, ตั้ง visuals/shader และดูภาพจากกล้อง ผู้ใช้ตรวจงานใน Flashback แล้วกด Export เอง

หน้าตาและการทำงานของ Flashback เหมือนเดิม สิ่งเดียวที่เพิ่มใน UI คือเมนู **Claude Log** (ข้างๆ Keybinds)

แผนงานและรายละเอียดการออกแบบ: [PLAN.md](PLAN.md)

## โครงสร้าง

| โฟลเดอร์ | คืออะไร |
|---|---|
| `mod/` | ม็อด Fabric (`flashback-mcp-<version>.jar`) ลงในเกม |
| `relay/` | ตัวกลางบน VPS: Claude Code ต่อ MCP ที่นี่ เกมต่อออกมาหาที่นี่ |
| `common/` | โค้ดที่ใช้ร่วมกัน: MCP protocol, shot planner, highlight finder, relay client |
| `skills/flashback-director/` | Skill ของ Claude Code: ขั้นตอนทำงาน เทคนิคกล้อง การตัดต่อ และ reference ของ tool |
| `Flashback/` | ซอร์ส Flashback สำหรับอ่านอ้างอิงเท่านั้น (ไม่อยู่ใน git เพราะ license) |

```
Claude Code (VPS) ──MCP──► relay (VPS :8765 local, :8766 public) ◄── ม็อดในเกมที่บ้าน (ต่อออกเอง)
```

## ติดตั้งในเกม (Windows หรือ Linux)

1. ใช้ Fabric Loader 0.19.3+ กับ Minecraft 26.2, ลง Fabric API และ Flashback 0.43.x (Iris ไม่บังคับ)
2. ลาก `flashback-mcp-0.1.0.jar` ใส่โฟลเดอร์ `mods`
3. เปิดเกมหนึ่งครั้ง แล้วแก้ไฟล์ `.minecraft/config/flashback-mcp.json` (หรือโฟลเดอร์ instance ของ launcher):

   ```json
   {
     "mode": "relay",
     "relayUrl": "http://YOUR-SERVER-IP:8766",
     "token": "<token ของ relay>",
     "captureWidth": 960,
     "jpegQuality": 0.82,
     "logWindowOpen": true
   }
   ```

   ดู token บน VPS ได้ด้วย
   `python3 -c 'import json;print(json.load(open("/home/kickcat/.config/flashback-mcp-relay/config.json"))["token"])'`
4. เปิดเกมใหม่ เปิด replay แล้วดูเมนู **Claude Log**: ถ้าต่อได้จะขึ้น `Connected to relay ...` เป็นสีเขียว

ถ้าใช้ dual boot ให้ใส่ config เดียวกันทั้งสอง OS ได้เลย

## Build

ต้องใช้ JDK 25

```bash
./gradlew build              # ทุกอย่าง + tests
./gradlew :mod:build         # mod/build/libs/flashback-mcp-0.1.0.jar
./gradlew :relay:fatJar      # relay/build/libs/flashback-mcp-relay-0.1.0.jar
./gradlew :mod:runClient     # เปิดเกม dev พร้อม Flashback (-PquickPlay=<world> เพื่อเข้าโลกทันที)
```

## Relay บน VPS

```bash
java -jar flashback-mcp-relay-0.1.0.jar --config ~/.config/flashback-mcp-relay/config.json
java -jar flashback-mcp-relay-0.1.0.jar --print-token
```

- ครั้งแรกจะสร้าง config พร้อม token สุ่มให้เอง
- MCP ฟังที่ `127.0.0.1:8765/mcp` (เฉพาะในเครื่อง), เกมต่อเข้าที่ `0.0.0.0:8766/game/` ต้องมี token ทั้งสองฝั่ง
- เมื่อเกมปิดอยู่ tool ของเกมจะตอบ `game offline` ทันที ส่วนรายชื่อ tool และผล scan ล่าสุดยังดูได้จาก cache (`list_cached`, `get_cached`)
- บน VPS นี้ติดตั้งเป็น systemd service `flashback-mcp-relay` แล้ว

ต่อเข้า Claude Code:

```bash
claude mcp add --scope user --transport http flashback http://127.0.0.1:8765/mcp \
  --header "Authorization: Bearer <token>"
```

## Skill สำหรับ Claude Code

`skills/flashback-director/` สอน Claude ให้ทำงานแบบผู้ช่วยตัดต่อ:
- ขั้นตอนทำงาน: วางแผน shot list → สร้าง scene → วางกล้อง → ดูภาพตรวจ → สรุปให้ผู้ใช้ export เอง
- เทคนิคกล้องกว่า 30 แบบ พร้อม JSON ของ keyframe: orbit, push-in, crane, reveal, dolly zoom, whip pan, slow-mo/speed ramp, freeze, timelapse, FPV ฯลฯ
- หลักการเลือกขนาดภาพ มุมกล้อง composition กฎ 180°/30° จังหวะการตัด และแม่แบบตามประเภทงาน (PvP, โชว์บิลด์, SMP, trailer, คลิปแนวตั้ง)

ติดตั้ง (ใช้ได้ทุกโปรเจกต์บนเครื่องนั้น):

```bash
ln -sfn "$PWD/skills/flashback-director" ~/.claude/skills/flashback-director
```

Claude จะโหลด skill นี้เองเมื่อพูดถึง replay/Flashback/มุมกล้อง หรือเรียกตรงๆ ด้วย `/flashback-director <งานที่ต้องการ>`

## Tools หลัก

| กลุ่ม | Tools |
|---|---|
| สถานะ / replay | `get_status`, `list_replays`, `open_replay`, `recording`, `seek`, `play`, `pause`, `set_speed` |
| กล้อง / ผู้เล่น | `get_camera`, `set_camera`, `spectate`, `list_entities`, `get_entity` |
| ไทม์ไลน์ | `get_timeline`, `set_in_out`, `add_marker`, `remove_marker`, `list_markers`, `add_keyframes`, `remove_keyframes`, `set_track`, `remove_track` |
| Scene / history | `create_scene`, `switch_scene`, `rename_scene`, `delete_scene`, `undo`, `redo` |
| ภาพ / เกม | `get_visuals`, `set_visuals`, `set_player_options`, `set_filters`, `get_game_options`, `set_game_options`, `shaders` |
| ดูภาพ | `screenshot`, `sample_frames`, `top_down_map` |
| วิเคราะห์ | `scan_replay`, `get_scan_summary`, `find_highlights`, `query_events`, `get_trajectory`, `make_shot` |
| Jobs | `job_status`, `wait_job`, `cancel_job`, `list_jobs` |

ทุกคำสั่งที่แก้ไขไทม์ไลน์เป็น undo 1 ขั้นใน Flashback ชื่อ `Claude: ...` กด Ctrl+Z ได้ตามปกติ

## หมายเหตุ

- ตอนจับภาพ (`screenshot`, `sample_frames`, `make_shot` preview) หน้าจอ editor จะซ่อนแวบหนึ่งเหมือนตอน Export Screenshot ของ Flashback และใช้ไม่ได้ตอนเกมเต็มจอ
- Marker ที่ Claude วางเก็บแยกไว้ที่ `config/flashback-mcp/markers/` แล้วใส่กลับให้ทุกครั้งที่เปิด replay (Flashback เองบันทึก marker ได้เฉพาะตอนอัด)
- ถ้าอยากได้เสียงสเตอริโอ ต้องติ๊ก **Stereo Audio** ในหน้าต่าง Export เอง (ค่าเริ่มต้นของ Flashback เป็น mono)
