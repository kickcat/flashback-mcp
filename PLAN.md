# Flashback Claude MCP — แผนงาน

ม็อดเสริม (addon) สำหรับ Minecraft ที่ลงคู่กับ Flashback ตัวจริง เพื่อให้ Claude Code เชื่อมต่อผ่าน MCP แล้วช่วยตัดต่อ replay ได้เหมือนมีมือตัดต่อส่วนตัว โดยไม่แก้ไขหน้าตาหรือการทำงานเดิมของ Flashback

## ขอบเขต (สำคัญที่สุด)

Claude เป็น **ผู้ช่วยจัดไทม์ไลน์** เหมือนผู้ช่วยที่วางคลิปลง timeline ใน Premiere Pro ให้ ไม่ใช่ตัวทำคลิปสำเร็จ

- **Claude ทำ:** วาง marker, วาง/ปรับ keyframe กล้อง, ตั้ง in/out, จัด scene, ตั้งค่า visuals/ผู้เล่น/shader, ตรวจภาพจากกล้อง
- **ผู้ใช้ทำ:** เปิด Flashback ตรวจงาน ปรับละเอียด แล้วกด Export เอง
- **Claude ไม่ export**

**หลักการออกแบบ: ผลงานของ Claude ต้องแก้ต่อได้ง่าย**
- ทุกอย่างที่ Claude สร้างเป็น keyframe / marker / in-out ธรรมดาของ Flashback ไม่มีอะไรซ่อน เปิดดูและลากแก้ใน timeline ได้ตามปกติ
- ใช้ keyframe ให้น้อยและสะอาด จะได้ลากปรับทีละจุดได้ ไม่ใช่ keyframe ทุก tick
- ตั้งชื่อ scene และเขียนคำอธิบายใน marker ให้รู้ว่าแต่ละช็อตคืออะไร ทำไมวางตรงนั้น
- Undo ได้ทุกคำสั่ง

- ชื่อ / mod id: `flashback-mcp`
- เป้าหมาย: Flashback `0.43.6`, Minecraft `26.2`, Fabric Loader `0.19.3`, Fabric API `0.160.0+26.2`
- ซอร์ส Flashback อ้างอิง: `Flashback/` (branch `26.2` จาก GitHub Moulberry/Flashback) ใช้อ่านเพื่อดู API เท่านั้น ไม่แก้ไข และไม่ commit ขึ้น git
- ตอน build ใช้ jar ของ Flashback 0.43.6 สำหรับ 26.2 จาก Modrinth เป็น compile-only dependency ให้ตรงกับตัวที่ผู้ใช้ลงในเกม

---

## 1. การตัดสินใจหลัก

### 1.1 ทำเป็นม็อดเสริม ไม่แก้ซอร์ส Flashback

| | แก้ซอร์ส Flashback | ม็อดเสริม (เลือกแบบนี้) |
|---|---|---|
| License | `LICENSE.md` ระบุ "Do not redistribute. All rights reserved." แจกต่อไม่ได้ | โค้ดเป็นของเราเอง |
| Flashback อัปเดต | ต้อง merge เองทุกครั้ง | ส่วนใหญ่ใช้ต่อได้ แก้เฉพาะจุดที่ class ภายในเปลี่ยน |
| หน้าตา | เสี่ยงพังถ้าแก้ผิด | เหมือนเดิม 100% |
| ถอดออก | ต้องลงตัวเดิมใหม่ | ลบ jar ไฟล์เดียว |

- เรียก class ของ Flashback ตรงๆ (field ส่วนใหญ่เป็น `public`) ส่วนที่ไม่ public ใช้ Mixin/accessor
- Flashback เป็น dependency แบบ compile-only ใน Fabric Loom (ใช้ jar ใน `Flashback/deps/` หรือ build จากซอร์ส)

### 1.2 สถาปัตยกรรม

```
Claude Code ──MCP (Streamable HTTP)──► ม็อดเสริมใน Minecraft ──► EditorState / ReplayServer / Iris / Options
```

- ม็อดเปิด MCP server ในเกม ค่าเริ่มต้นฟังที่ `127.0.0.1:8765`
- ทุกคำสั่งโยนไปทำบน render thread (`Minecraft.execute`)
- แก้ `EditorState` ต้องถือ `acquireWrite()` stamp, `release(stamp)` แล้ว `markDirty()`
- ทุกการแก้ไขบันทึกลง undo history (`EditorSceneHistoryEntry`) เพื่อให้กด Ctrl+Z ย้อนได้

### 1.3 Claude "ดู" replay ผ่าน 3 ช่องทาง

Replay ของ Flashback ไม่ใช่วิดีโอ แต่เป็น packet ของเกมที่อัดไว้ ณ tick ใดก็ได้ จึงรู้สถานะโลกทั้งหมด

1. **ข้อมูล:** อ่าน packet ทีละ tick เพื่อดึงเหตุการณ์ ใช้กับ `scan_replay` ไม่ต้อง render
2. **ภาพ:** render จริงจากกล้องตำแหน่งใดก็ได้ ส่งเป็นภาพนิ่งให้ Claude ใช้กับ `preview_shot`
3. **เรขาคณิต:** project พิกัดลงจอ, raycast เช็กสิ่งกีดขวาง, ระยะ, ขนาดในเฟรม ใช้กับ `make_shot` ก่อน render

ข้อจำกัด: Claude ตัดสินจากภาพนิ่งกับตัวเลข ความลื่นของการเคลื่อนไหวจริงและ timing ทางอารมณ์ ผู้ใช้ต้องตรวจเองใน editor

---

## 2. ข้อมูลที่อ่านได้จาก replay

ไฟล์ replay แบ่งเป็นก้อน (`FlashbackMeta.chunks`) แต่ละก้อนมี snapshot ตอนต้นก้อน ตามด้วย packet ทีละ tick (20 tick = 1 วินาที) สแกนหลายก้อนพร้อมกันได้

| ข้อมูล | Packet | ใช้ทำอะไร |
|---|---|---|
| ตำแหน่ง ทิศหัน ความเร็ว | `MoveEntity`, `TeleportEntity`, `SetEntityMotion`, `FlashbackAccurateEntityPosition` | เส้นทาง, ความเร็วพุ่ง (elytra, ตก) |
| เลือด สถานะ | `SetEntityData` | เลือดลด ติดไฟ ย่อตัว วิ่ง บิน |
| โดนตี | `DamageEvent`, `HurtAnimation` | ฉากต่อสู้ ใครตีใคร |
| ตาย | `EntityEvent` (status 3), `RemoveEntities` | ฉาก kill |
| แกว่งแขน | `SwingAnimation` | จังหวะโจมตี |
| อุปกรณ์ | `SetEquipment` | เปลี่ยนอาวุธ |
| บล็อก | `BlockUpdate`, `SectionBlocksUpdate`, `BlockDestruction` | ขุด สร้าง ระเบิด |
| เสียง | `Sound`, `SoundEntity` | สัญญาณเหตุการณ์ (ระเบิด ยิงธนู ตีโดน) |
| Particle / level event | `LevelParticles`, `LevelEvent` | ระเบิด totem |
| แชท / title | `SystemChat`, `SetTitleText` | ข้อความ kill, advancement |
| รายชื่อผู้เล่น | `PlayerInfoUpdate` | map ชื่อ, UUID, entity |
| เวลา / อากาศ | `SetTime`, `GameEvent` | กลางคืน ฝนตก |
| POV คนอัด | `FlashbackClientPovChanges`, `FlashbackSetPovScreen` | inventory แชท หน้าตาย ของคนอัดเท่านั้น |
| Marker | `FlashbackMeta.replayMarkers` (`ReplayMarker`: tick, colour, position, description) | อ่าน/เขียน marker |

**ข้อจำกัด: replay มีเฉพาะสิ่งที่ client ของคนอัดได้รับ**
- นอก render distance ไม่มีบล็อก
- entity ไกลเกิน tracking range (ประมาณ 48–128 บล็อก แล้วแต่ server) ไม่มีใน replay
- inventory, หิว, XP มีแค่ของคนอัด
- server ที่ซ่อนเลือดผู้เล่นอื่นจะทำให้ค่าเลือดไม่ถูกต้อง

---

## 3. การวางกล้อง

| Keyframe | ค่า | ใช้กับ |
|---|---|---|
| `CameraKeyframe` | `position`, `yaw`, `pitch`, `roll` | dolly, flyby, ช็อตนิ่ง |
| `CameraOrbitKeyframe` | จุดศูนย์กลาง, ระยะ, yaw, pitch | หมุนรอบเป้าหมาย |
| `TrackEntityKeyframe` | `target`, `trackingBodyPart`, `yawOffset`, `pitchOffset`, `positionOffset`, `viewOffset`, `roll` | ตามผู้เล่น, over-shoulder |
| `FOVKeyframe` | fov | zoom, dolly zoom |
| `CameraShakeKeyframe` | ความถี่, แรง | ระเบิด, ตีโดน |
| `TickrateKeyframe` | ความเร็วเวลา | slow-mo, speed ramp |
| `FreezeKeyframe` | หยุดเวลา | bullet-time |
| `TimeOfDayKeyframe`, `TimelapseKeyframe`, `BlockOverrideKeyframe`, `AudioKeyframe` | — | ฉากเฉพาะ |

Interpolation: Catmull-Rom / Hermite และมี easing

**ขั้นตอนของ `make_shot`** (Claude ส่งแค่ intent เช่น `orbit target=A tick 4200–4500 distance 6`)
1. ดึงเส้นทางของเป้าหมายจากข้อมูล packet
2. สร้างเส้นทางกล้องตามแบบช็อต
3. ตรวจทุก N tick:
   - raycast กล้องไปหาเป้าหมาย ถ้าถูกบังให้ขยับกล้อง
   - กล้องต้องไม่ฝังในบล็อก
   - project ตำแหน่งเป้าหมายลงจอ ถ้าตกเฟรมหรือไม่อยู่บนเส้น rule of thirds ให้ปรับ
   - กล้องต้องอยู่ในพื้นที่ที่มีบล็อกที่อัดไว้จริง
4. ลดจำนวน keyframe ให้น้อยที่สุด
5. เขียนลง track และบันทึก undo

**ข้อควรระวัง**
- Yaw: 0 = ใต้ (+Z), 90 = ตะวันตก (-X) ส่วน pitch ติดลบคือมองขึ้น
- ถ้ามี `TickrateKeyframe` tick จะไม่เท่ากับเวลาจริงในคลิป ต้องแปลงผ่าน `RealTimeMapping`
- `TrackEntity` กับ `Camera` ห้ามทับช่วงเวลาเดียวกัน

---

## 4. รายการ MCP Tools

### พื้นฐาน
| Tool | ใช้ |
|---|---|
| `get_status` | สถานะเกม/replay, เวอร์ชัน, scene ปัจจุบัน |
| `get_timeline` | tick ปัจจุบัน, ทั้งหมด, tracks, keyframes, in/out, markers |
| `seek` / `play` / `pause` / `set_speed` | `ReplayServer.goToReplayTick`, `setDesiredTickRate` |
| `screenshot` | ภาพจากกล้องปัจจุบัน หรือตำแหน่ง/มุมที่กำหนด |
| `get_camera` / `set_camera` | ตำแหน่งและมุมกล้อง |
| `list_entities` / `get_entity` | พิกัด สถานะ ณ tick |
| `set_in_out` | `EditorState.setExportTicks` |
| `add_marker` / `remove_marker` / `list_markers` | `FlashbackMeta.replayMarkers` |
| `add_keyframe` / `edit_keyframe` / `remove_keyframe` | ทุกชนิด keyframe ในตารางข้อ 3 |
| `list_scenes` / `create_scene` / `switch_scene` | `EditorState` scenes |
| `undo` / `redo` | `EditorScene.undo/redo` |

### Visuals และการตั้งค่า
| Tool | ใช้ |
|---|---|
| `get_visuals` / `set_visuals` | `ReplayVisuals` (chat, hotbar, particles, sky, fog, fov, roll, weather, time, night vision, aspect ratio, guides) |
| `set_player_options` | `hideNametags`, `skinOverride`, `nameOverride`, `glowingOverride`, `hiddenEquipment`, `hiddenModelParts`, `hideCape`, `hideDuringExport`, `muteVoice` |
| `set_filters` | `filteredEntities`, `filteredParticles` |
| `set_shader` | Iris API: เปิด/ปิด, เลือก pack |
| `set_game_option` | `Minecraft.options` (particles, render distance, graphics ฯลฯ) |
| `set_audio_source` | `audioSourceEntity` |

### ตรวจภาพ
| Tool | ใช้ |
|---|---|
| `sample_frames` | render เฟรมตามช่วง tick เป็นภาพนิ่ง เพื่อให้ Claude ตรวจ (ไม่ใช่การ export) |

### ระดับสูง
| Tool | ใช้ |
|---|---|
| `scan_replay` | อ่าน packet แบบ offline หาช่วงที่น่าสนใจ (ต่อสู้, ตาย, ระเบิด, advancement, รวมกลุ่ม, ความเร็วพุ่ง) ให้คะแนนแล้ววาง marker |
| `make_shot` | preset: orbit, dolly, flyby, over-shoulder, tracking, reveal, slow-mo, dolly zoom แล้วคำนวณเส้นทางกล้องตามข้อ 3 |
| `preview_shot` | render N เฟรมจากช็อต ส่งให้ Claude ตรวจองค์ประกอบ |
| `top_down_map` | ภาพมุมบนของพื้นที่ พร้อมตำแหน่งผู้เล่น |
| `detect_beats` *(ทีหลัง)* | วิเคราะห์ beat จากไฟล์เพลง แล้ว map เป็น tick |

**Workflow ตัวอย่าง:** `scan_replay` เจอฉากต่อสู้ → `make_shot(orbit)` → `preview_shot` → Claude ปรับ keyframe → `preview_shot` ซ้ำ → `set_in_out` → ผู้ใช้เปิด Flashback ตรวจ ปรับ แล้ว Export เอง

---

## 5. การเชื่อมต่อระยะไกล (Claude Code บน VPS, เกมที่บ้าน)

> **อัปเดต:** หลังรู้ว่าเครื่องที่บ้านเป็น dual boot จึงเลือกใช้ relay เป็นวิธีหลัก ดูข้อ 9 ตารางด้านล่างเก็บไว้เป็นข้อมูลอ้างอิง

| วิธี | สถานะ |
|---|---|
| รัน Claude Code บนเครื่องที่บ้าน แล้วสั่งผ่าน Remote Control | **แนะนำ** ไม่ต้องทำ tunnel และอ่านไฟล์ export ได้ตรง |
| Tailscale | **แนะนำ** ถ้าต้องใช้ VPS ม็อด bind IP `100.x.x.x` |
| SSH reverse tunnel `ssh -N -R 8765:127.0.0.1:8765 user@vps` (ใช้ `autossh` กันหลุด) | ง่าย ไม่ต้องลงอะไรเพิ่ม |
| Cloudflare Tunnel + Access | ได้ แต่เปิดออกอินเทอร์เน็ต |
| ม็อดต่อออกไปหา relay บน VPS (WebSocket) | ทีหลัง ถ้าจะแจกให้คนอื่นใช้ |

ตัวอย่างการเพิ่มบน Claude Code:
```bash
claude mcp add --transport http flashback http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"
```

**ข้อกำหนดในม็อด**
- ห้ามส่ง path ไฟล์ให้ Claude ภาพ/เฟรมส่งผ่าน MCP เป็น base64
- ย่อภาพเหลือ 768–1024px และใช้ JPEG
- ตั้ง bind address ได้ใน config (ค่าเริ่มต้น `127.0.0.1`)
- ต้องมี token เสมอ สร้างอัตโนมัติตอนรันครั้งแรก
- เกมปิดหรือไม่ได้อยู่ใน replay ให้ตอบ error ชัดเจน

---

## 6. ข้อควรคำนึง

**เทคนิค**
1. **ล็อกเวอร์ชัน:** เช็กเวอร์ชัน Flashback ตอนโหลด ถ้าไม่ตรงหรือ class หาย ให้ปิด tool นั้น แทนการ crash
2. **Thread และ lock:** render thread + `acquireWrite`/`release` + `markDirty`
3. **Seek ช้า:** ถอยหลังต้องโหลด snapshot ใหม่ ดังนั้น `scan_replay` อ่านไฟล์ offline ผ่าน `ReplayReader`
4. **งานยาว:** scan/export/preview เป็น job (start → status → result) กัน timeout ของ MCP
5. **Screenshot:** render offscreen ที่ความละเอียดเดียวกับ export (หน้าต่างถูกย่อก็ทำงานได้), รอ chunk โหลดครบก่อนถ่าย, ย่อภาพก่อนส่ง
6. **Shader:** รอ Iris reload เสร็จก่อนถ่าย และทดสอบว่า Iris + Flashback export ทำงานด้วยกันได้
7. **Preview = Export:** ใช้ render path เดียวกัน

**ความปลอดภัย**
8. bind `127.0.0.1` เป็นค่าเริ่มต้น, ใช้ token, ไม่เปิดออกอินเทอร์เน็ตโดยตรง

**Workflow**
9. Undo ได้ทุกคำสั่ง และรวมคำสั่งต่อเนื่องเป็น entry เดียว เช่น "Claude: orbit shot"
10. Claude ทำงานใน scene แยกต่างหาก เพื่อไม่ทับงานของผู้ใช้
11. จังหวะเพลงต้องใช้ tool วิเคราะห์ beat แยก

---

## 7. Phases

สถานะ ณ 2026-12-02: Phase 1–4 เสร็จและทดสอบในเกมจริงแล้ว (ดูข้อ 14) เหลือ Phase 5

### Phase 1 — MVP ✅
- [x] Git repo + `.gitignore` (ไม่รวม `Flashback/`, build output, ไฟล์ replay)
- [x] โปรเจกต์ Fabric Loom 1.19.7 (MC 26.2, Gradle 9.9.3), Flashback 0.43.6 จาก Modrinth เป็น compile-only
- [x] Version check (เตือนใน log ถ้า Flashback ไม่ใช่ 0.43.x) + tool ที่ไม่เข้ากันตอบ error แทนการ crash
- [x] Relay บน VPS + ม็อดต่อออกไปหา relay, โหมดต่อตรง (`mode: "direct"`) สำหรับ dev
- [x] Token, error `game offline` ตอบทันที
- [x] ระบบ job สำหรับงานยาว (`job_status`, `wait_job`, `cancel_job`, `list_jobs`)
- [x] Dispatcher ไป client thread + lock helper + undo (ทุกคำสั่งแก้ไข = 1 undo step ชื่อ "Claude: ...")
- [x] หน้าต่าง Claude Log ใน editor (ข้อ 11)
- [x] Tools: status, seek/play/pause/speed, camera, entities, in/out, markers, keyframes ทุกชนิด, scenes, undo/redo, `list_replays`/`open_replay`, `recording`
- [ ] ผู้ใช้ทดสอบบนเครื่องจริง Windows และ Linux

### Phase 2 — Visuals และผู้เล่น ✅
- [x] `get/set_visuals`, `set_player_options` (รวม audio source), `set_filters`
- [x] Keyframe ครบ: camera, orbit, track entity, FOV, tickrate, freeze, time of day, shake, timelapse และ JSON ดิบ
- [x] `shaders` (Iris ผ่าน reflection), `get/set_game_options`

### Phase 3 — ตรวจภาพ ✅
- [x] `screenshot`, `sample_frames`, `top_down_map` ใช้ exporter ของ Flashback เอง (PNG sequence ชั่วคราว) ภาพตรงกับตอน export จริง

### Phase 4 — ระดับสูง ✅
- [x] `scan_replay`: เร่ง replay ไปข้างหน้าทีละ 400 tick (Flashback เล่นทุก packet เมื่อกระโดดไม่เกิน 60 วิ) แล้วดัก packet + เก็บตำแหน่งผู้เล่นด้วย mixin แทนการอ่านไฟล์เอง
- [x] ผล scan เก็บใน `config/flashback-mcp/scans/` และส่งขึ้น cache บน relay
- [x] เรขาคณิต: projection, raycast, collision, เช็กพื้นที่ว่าง
- [x] `make_shot` 8 แบบ พร้อมภาพ preview (แทน `preview_shot`)
- [x] `find_highlights`, `query_events`, `get_trajectory`

### Phase 5 — เสริม (ทีหลัง)
- [ ] `detect_beats` (ffmpeg/aubio)
- [ ] HTTPS ให้ relay (ผ่าน Cloudflare/nginx) แทน HTTP + token
- [ ] เตรียมแจกให้เพื่อน: หน้าตั้งค่า, relay รองรับหลายผู้ใช้
- [ ] Skill สำหรับ Claude Code (ผู้ใช้เขียนเอง): แนวคลิป, ระดับอิสระ, workflow

---

## 8. สิ่งที่ตัดสินใจแล้ว (2026-12-02)

| เรื่อง | ตัดสินใจ |
|---|---|
| ชื่อ / mod id | `flashback-mcp` |
| Minecraft | 26.2 (ซอร์สอ้างอิงเปลี่ยนเป็น branch `26.2` แล้ว) |
| Shader | Iris |
| OS เกม | Windows เป็นหลัก, Linux เป็นบางครั้ง (dual boot) ม็อดต้องทำงานได้ทั้งสองแบบ |
| Claude Code | รันบน VPS (เปิดตลอด) สั่งงานจากโทรศัพท์ผ่าน Remote Control |
| คอมพิวเตอร์ที่บ้าน | ไม่ได้เปิดตลอดเวลา |
| ส่ง jar ไปทดสอบ | ผู้ใช้ลาก `.jar` ใส่โฟลเดอร์ `mods` เอง |
| Git | สร้าง repo ส่วนตัวบน GitHub และ push, commit ในนามผู้ใช้ |
| แนวคลิป / output | ผู้ใช้กำหนดเองแต่ละครั้งผ่าน Claude Code |
| ขอบเขต | Claude จัดไทม์ไลน์เท่านั้น ผู้ใช้ตรวจ ปรับ และกด Export เอง |
| ความยาว replay | 5 นาที ถึง 1.5 ชั่วโมง |
| ระดับอิสระของ Claude | Full access ทำได้เลยไม่ต้องถาม รายละเอียดผู้ใช้จะเขียนใน Skill |
| สถานะในเกม | หน้าต่าง Log เปิด/ปิดได้ แบบเดียวกับ Player List ของ Flashback (ข้อ 11) |
| การแจก | ใช้ส่วนตัวก่อน อนาคตอาจแบ่งให้เพื่อน |

## 9. Deployment: VPS + คอมพิวเตอร์ที่เปิดเป็นบางเวลา (dual boot)

**ใช้ relay เป็นวิธีหลัก (ย้ายจาก Phase 5 มา Phase 1)** เพราะ:
- Dual boot ทำให้ถ้าใช้ Tailscale จะได้ 2 เครื่องที่ IP/ชื่อต่างกัน ต้องสลับ config ไปมา
- เครื่องที่บ้านไม่ต้องเปิดพอร์ตหรือลงโปรแกรมเพิ่มทั้งสอง OS
- Claude เห็น MCP server ตลอด แม้เกมปิด
- พร้อมแบ่งให้เพื่อนใช้ในอนาคต

```
Claude Code (VPS) ──MCP──► Relay (VPS, เปิดตลอด) ◄──HTTP long-poll ขาออก── flashback-mcp (เกมที่บ้าน)
```

| ส่วน | อยู่ที่ |
|---|---|
| Claude Code, relay, cache ผล scan | VPS |
| Minecraft + Flashback + `flashback-mcp`, ไฟล์ replay, export, ffmpeg | คอมพิวเตอร์ที่บ้าน (Windows หรือ Linux) |
| การสั่งงาน | โทรศัพท์ผ่าน Remote Control |

- ม็อดต่อออกไปหา relay ด้วย HTTP long-poll + bearer token ที่ `http://<vps-ip>:8766` (เปิดพอร์ตใน ufw แล้ว) ใช้ HTTP ธรรมดาเพื่อไม่ต้องมี library เพิ่ม; HTTPS เป็นงาน Phase 5
- Relay ฟัง MCP ที่ `127.0.0.1` บน VPS เท่านั้น
- เกมไม่ได้ต่ออยู่: tool ตอบ `game offline` ทันที ส่วน `get_status` บอกเวลาที่เห็นครั้งล่าสุด
- Tool ที่อ่าน cache (ผล scan, marker, รายชื่อผู้เล่น) ใช้ได้แม้เกมปิด เพื่อวางแผนล่วงหน้า
- มีโหมดต่อตรง (ม็อดเปิด MCP server เอง) สำหรับ dev บนเครื่องเดียวกัน

**Dual boot**
- Config ของม็อดอยู่ใน `.minecraft/config/flashback-mcp.json` ของแต่ละ OS (ใช้ token เดียวกันได้)
- ถ้าอยากให้ replay ชุดเดียวกันเห็นได้ทั้งสอง OS ให้ตั้งโฟลเดอร์ replay ของ Flashback ไว้บน partition ที่ใช้ร่วมกัน
- Path ใช้ `java.nio.file.Path` เสมอ ห้าม hardcode ตัวคั่น path
- ffmpeg: ใช้ตัวที่ Flashback bundle มา (JavaCV) ไม่ใช้ของ OS

**ทางเลือก:** Wake-on-LAN ผ่านอุปกรณ์ในบ้านที่เปิดตลอด (ทีหลัง)

## 10. ไฟล์และ Git
- Repo ที่ root `Flashback_Claude_MCP/` โดย `.gitignore` ตัด `Flashback/` ออก (license ห้ามแจกต่อ)
- Repo: `github.com/kickcat/flashback-mcp` (private)
- Commit ในนามผู้ใช้ (`Kickcat.dev`, อีเมล noreply ของ GitHub) ต่อท้ายด้วย Co-Authored-By ของ Claude

## 11. หน้าต่าง Claude Log ในเกม
- เป็นหน้าต่าง ImGui ใน Flashback editor เปิด/ปิดได้จากเมนู Windows แบบเดียวกับ `PlayerListWindow`
- แสดง: สถานะการเชื่อมต่อ (relay, online/offline), รายการคำสั่งที่ Claude ทำ พร้อมเวลา, job ที่กำลังทำและ progress
- กดที่รายการแล้ว seek ไป tick นั้นได้, มีปุ่ม undo
- ไม่ติดไปในคลิปที่ export (ImGui ไม่ถูก render ตอน export อยู่แล้ว)
- เป็นส่วนเดียวที่เพิ่มเข้าไปใน UI ของ Flashback

## 12. Export (ผู้ใช้ทำเอง)
Claude ไม่ export หมายเหตุสำหรับผู้ใช้: ถ้าอยากได้เสียงแยกซ้าย/ขวา ต้องติ๊ก **Stereo Audio** ในหน้าต่าง Export เพราะค่าเริ่มต้นของ Flashback คือ mono (`stereoAudio = false`) ใช้ได้กับ AAC

## 13. คำถามที่ยังเปิดอยู่
- (ปิดแล้ว) JDK: ลง openjdk 25 บน VPS แล้ว build บน VPS ได้

## 14. Deployment และผลทดสอบ (2026-12-02)

**Relay บน VPS**
- jar: `~/.local/share/flashback-mcp-relay/flashback-mcp-relay.jar`, config + token: `~/.config/flashback-mcp-relay/config.json` (chmod 600)
- systemd: `flashback-mcp-relay.service` (เปิดเองตอนบูต, `-Xmx96m`)
- Claude Code: `claude mcp add --scope user --transport http flashback http://127.0.0.1:8765/mcp --header "Authorization: Bearer <token>"`
- ดู token: `python3 -c 'import json;print(json.load(open("~/.config/flashback-mcp-relay/config.json"))["token"])'`

**ทดสอบแล้ว**
- Unit/integration 23 tests: shot planner, highlight finder, MCP JSON-RPC, relay end-to-end, RelayClient ตัวจริงกับ relay ตัวจริง (รวม reconnect และ token ผิด)
- ในเกมจริงแบบ headless (Xvfb, MC 26.2 + Fabric API + Flashback 0.43.6): ม็อดโหลด, mixin ทำงาน, ต่อ relay ได้, อัด replay, เปิด replay, ทุก tool ทำงานผ่าน MCP, screenshot/sample_frames/top_down ได้ภาพจริง, make_shot orbit ได้ภาพ preview ถูกต้อง, เมนู Claude Log และหน้าต่าง log แสดงผลถูก
- ยังไม่ได้ทดสอบ: Iris (ไม่ได้ลงตอนทดสอบ), replay ยาวที่มีการต่อสู้จริง, Windows

## 15. v0.2.0: Local-first และรองรับ AI หลายตัว (2026-12-02)

เป้าหมาย: คนที่โหลดไปใช้ส่วนใหญ่ใช้เครื่องเดียว (เกมและ AI อยู่เครื่องเดียวกัน) ต้องตั้งค่าได้ในเกมโดยไม่ต้องแก้ JSON และใช้ได้กับ MCP client ทุกตัว

- **โหมดเริ่มต้น `local`:**
  - เกมเปิด MCP ที่ `127.0.0.1:8765/mcp` (มี token และเช็ก Origin/Host กัน DNS rebinding)
  - เขียน `~/.flashback-mcp/` ได้แก่ `connection.json` (สิทธิ์ 600), `flashback-mcp-bridge.jar`, `tools-*.json`, `AGENT_SETUP.md` และ `skill/`
  - config เก่าที่เป็นโหมด `relay` ยังใช้ได้เหมือนเดิม ส่วน `direct` ย้ายไปเป็น `local`
- **stdio bridge:** `java -jar flashback-mcp.jar --stdio [--profile core]`
  - ใช้ JDK ล้วน และใช้ Java ตัวเดียวกับที่ Minecraft ใช้
  - อ่าน token จาก connection.json จึงไม่มี secret อยู่ใน config ของ AI
  - ตอนเกมปิด จะตอบ initialize/tools/list จาก cache และ tools/call ตอบ "game offline"
- **Tool profiles:** `full` (49) / `core` (22) ตั้งได้ใน Settings, ใช้ bridge `--profile` หรือใช้ HTTP `?profile=`
- **Docs ในตัว:** skill ถูกรวมเข้า jar
  - tool `get_guide`
  - MCP resources `flashback://docs/*`
  - MCP prompts `make_montage`, `showcase_build`, `review_scene`, `connect_help`
- **GUI:** หน้าต่าง "AI Log" มี 3 แท็บ
  - **Log**
  - **Connect AI:** เลือกแอป → Copy / Run for me (ต้องยืนยันก่อน) / Install skill / Copy setup prompt พร้อมช่องวางลิงก์ `fmcp://host:port#token` สำหรับ relay
  - **Settings:** profile, ขนาดภาพ, port, token
  - แอปที่รองรับ: Claude Code, Codex, Claude Desktop, Gemini CLI, Cursor, VS Code, Windsurf, opencode, Zed, LM Studio, generic และ HTTP
- **Frame report:** ทุกภาพมีข้อความบอกตำแหน่งกล้อง ตำแหน่งผู้เล่นบนจอ ขนาด shot และโดนบล็อกบังไหม (สำหรับ AI ที่ดูภาพไม่ได้)
- **Relay:**
  - `--print-connect-string [--host]`
  - log `game connected` / `disconnected` / `rejected` ลง journald
- **ชื่อกลาง:** undo และชื่อ track เปลี่ยนจาก `Claude: ...` เป็น `AI: ...`
- **License:** Apache-2.0 พร้อมไฟล์ NOTICE ที่บังคับให้ใส่เครดิต (ไม่รวม Flashback)
- **แก้บั๊กที่เจอตอนทดสอบ:**
  - capture ที่ต่อกันติดๆ ค้าง 2 นาที เพราะตอน seek กลับ Flashback ยังแสดง loading screen อยู่ จึงไม่ปล่อย UI → ตอนนี้รอให้ seek เสร็จก่อน
  - `sample_frames` เมื่อ frames=1 ไปใช้เส้นทางของ screenshot
