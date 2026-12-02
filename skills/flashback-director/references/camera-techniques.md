# Camera techniques: what each one does, and how to build it in Flashback

**Conventions.** Ticks: 20 per second. Yaw: 0 = south (+Z), 90 = west (−X), 180 = north, −90 = east. Pitch: + looks down. `add_keyframes` camera `position` is the **feet** position (eye − 1.62). In the JSON below, `E` is an eye position and `F = E − [0, 1.62, 0]`.

Look-at from eye `E` to target `T`, with `d = T − E`:
`yaw = deg(atan2(−dx, dz))`, `pitch = deg(−atan2(dy, hypot(dx, dz)))`.

A hand-built shot always follows the same loop. Compute the poses (do the math in a quick `python3 -c` when there are more than two), add them with `add_keyframes`, then review with `sample_frames` (use_keyframes=true).

---

## 1. Building blocks (Flashback keyframe types)

| Type | Fields | Notes |
|---|---|---|
| `camera` | `position` (feet), `yaw`, `pitch`, `roll` | The workhorse. Needs ≥2 keyframes for a path; the camera is only driven between the first and last. |
| `camera_orbit` | `center` (point looked at), `distance`, `yaw`, `pitch` | The camera sits at `center − look·distance` and always faces `center`. `yaw` is the camera's view yaw, so the camera is on the opposite side, and it is not wrapped: 0→360 is one full circle. `pitch` > 0 puts the camera above, looking down. Use `linear` for a constant-speed circle. Only for a **fixed** point. |
| `track_entity` | `entity`, `body_part` HEAD/BODY/ROOT, `yaw_offset`, `pitch_offset`, `position_offset` [world xyz], `view_offset` [right, up, back], `roll` | The camera follows a moving entity. Details in §4. Needs 2 keyframes for a span. |
| `fov` | `fov` (vertical°, 1–110 in the UI) | Zoom, dolly zoom, lens feel. |
| `tickrate` | `tickrate` (20 = normal) | Slow-mo and speed ramps. |
| `freeze` | `frozen` true/false, `delay` (ticks to ease into the stop; 0 = hard stop) | Freezes the world while the camera keeps moving. |
| `time_of_day` | `time` 0–24000 | 0 sunrise, 6000 noon, 12000 sunset, 13000 stars, 18000 midnight, 23000 first light. |
| `camera_shake` | `frequency_x/y` (0.1–10), `amplitude_x/y` (0–10) | Handheld feel or an impact. Default 1/1 is already noticeable. |
| `timelapse` | `ticks` = output tick at which this replay tick is reached | ≥2 keyframes. Flashback derives the speed from the ratio. |

Every keyframe also accepts `interpolation`. Set it on **every** key of a track so the curve is unambiguous:
- `smooth`: eases at each key (the default).
- `hermite`: a spline through all keys with no stopping. Best for many-point flowing paths.
- `linear`: constant speed, sharp corners at keys.
- `ease_in` / `ease_out` / `ease_in_out`: per-side easing.
- `hold`: a step, no interpolation.

**Timing model.** Interpolation of camera, FOV, roll and tracking runs over **output time**. Slowing the world with `tickrate` stretches output time, so a camera move across a slowed section plays at its normal speed in the video. Keep camera motion small inside slow-mo, or the world looks slow while the camera races.

**Spacing tip** (from Replay Mod and Flashback users): space keyframes in time **in proportion to the distance** between them. Smooth and Hermite curves overshoot and wobble when close-together keys sit next to far-apart ones.

---

## 2. Basic moves

### Locked-off / static (tripod)
- **Effect:** calm and neutral. It lets the action carry the shot, and is good for dialogue and for watching a build happen.
- **Build:** `make_shot type=static` with `camera_position` (it pans to keep the player framed), or two identical `camera` keyframes at in and out.
- **Tip:** place it 8–15 blocks away, at 2–4 blocks above the eyes, with FOV 50–60 for a natural look.

### Pan (yaw only) and tilt (pitch only)
- **Effect:** a pan follows a subject or reveals the space beside it. A tilt shows height, scale and awe; tilting up a tall build is classic.
- **Build:** two `camera` keyframes with the same position and a different yaw (pan) or pitch (tilt), `ease_in_out`.
- **Speed:** let the background take **≥7 s to cross the frame** at 24/30 fps, or it judders (RED's panning rule). At 16:9 the horizontal FOV is about 102° at FOV 70 (so ≤ about 14°/s) and about 66° at FOV 40 (≤ about 9°/s). Minecraft has no motion blur, so export at 60 fps.
- **Recipe, pan reveal** of a base from a hill, over 6 s:
  `[{tick:t, position:F, yaw:120, pitch:5, interpolation:"ease_in_out"}, {tick:t+120, position:F, yaw:180, pitch:8, interpolation:"ease_in_out"}]`

### Whip pan (swish)
- **Effect:** energy. It works as a transition that replaces a cut, or connects two subjects.
- **Build:** a yaw change of 90–180° over **4–6 ticks**, `ease_in_out`. As a scene transition, end scene A with a whip in one direction and start scene B with a whip in the **same** direction. The user joins the two in their video editor, and the blur of the whip hides the cut.

### Push-in (dolly in)
- **Effect:** focus, tension, intimacy, a character "realising" something. It is the most useful emotional move.
- **Build:** two `camera` keyframes on the line from the camera to the subject, moving **0.5–2 blocks/s** over 3–6 s, `smooth` or `ease_out`. Optionally add an `fov` key from 70 to 60 over the same span for extra push.
- **Variant, crash zoom:** FOV 70 → 30 in 4–6 ticks for comedic or dramatic emphasis. Use it once at most.

### Pull-out / pull-back reveal
- **Effect:** isolation, scale, context. "Look where they really are."
- **Build:** start close (a medium or close-up framing), end wide and higher, `ease_in` (slow start that keeps building) or `smooth`. Pull back 3–4× the starting distance over 4–8 s.
- **Tip:** begin on a detail (a sword, a face, a sign) so the reveal has a payoff.

### Truck (lateral tracking)
- **Effect:** follows along with the action and shows parallax against the background. Feels like observing the action from alongside it.
- **Build:**
  - Moving player: `make_shot type=side` (6 blocks to the right by default; use `angle` 270 for the left side).
  - Fixed subject: two `camera` keyframes moved sideways, facing the same yaw, `linear` or `smooth`.
- **Parallax tip:** put an object in the foreground (fence, trees, pillars). The closer it is, the faster it slides past, which is what sells depth.

### Pedestal / boom (vertical move)
- **Effect:**
  - Boom up over a wall or ridge: a grand reveal.
  - Boom down: arriving, settling into the scene.
- **Build:** the same x/z with y changing by 3–15 blocks. Re-aim the pitch at the subject on both keys (use the look-at formula). `smooth`, 3–6 s.
- **Pedestal reveal recipe:** start with the camera eye 0.5 block **below** the crest of a wall or hill, so the wall fills the frame. End 4–6 blocks higher, looking down at the scene. Behind the crest the camera can sit inside blocks: Flashback's camera passes through them.

### Crane / jib
- **Effect:** production value. A rise that also moves away or across: the classic opening or ending shot.
- **Build:** `make_shot type=crane` (starts at 4 blocks and rises about 6 while doubling the distance). Hand-built, use 3 keys: low and close → mid → high and far, with the camera tilting down to keep the subject. Use `hermite` with 3+ keys so the motion doesn't stop at the middle key.
- **Ending shot:** crane up and back while the subject walks away, holding the final wide shot for 2–3 s.

### Arc / orbit
- **Effect:** hero moment, tension, "something big is happening". It shows the subject from many sides.
- **Moving player:** `make_shot type=orbit`.
  - `orbit_degrees` 90–180 for a 3–6 s shot. A full 360 only for long hero shots.
  - `distance` 4–8.
  - `height` 1–3 above the eyes.
  - A negative `orbit_degrees` circles the other way.
- **Fixed point (build, structure, frozen moment):** `camera_orbit` keyframes, `linear`. Eased orbits visibly slow at each key.
  ```json
  {"type":"camera_orbit","keyframes":[
    {"tick":1000,"center":[120,72,-40],"distance":30,"yaw":0,"pitch":25,"interpolation":"linear"},
    {"tick":1400,"center":[120,72,-40],"distance":30,"yaw":180,"pitch":25,"interpolation":"linear"}]}
  ```
  That is a half circle in 20 s (9°/s), which is calm. Above about 14°/s the background judders at 30 fps. For a big build, 30–60 s per full circle.
- **Spiral:** change `distance` and/or `pitch` between keys, e.g. distance 30→18 and pitch 35→15, for a descending inward spiral.

### Follow / chase (behind)
- **Effect:** puts the viewer in the subject's shoes: momentum and pursuit.
- **Build:** `make_shot type=follow` (4 blocks behind, 1.2 up, 15° over the right shoulder). For a chase, use `distance` 2.5–3.5 and `height` 0.5. Or use a `track_entity` span (§4) for a perfectly locked follow.

### Lead (camera ahead, looking back)
- **Effect:** shows the subject's face and determination, and what they are running *from* behind them.
- **Build:** `make_shot type=front` (5 blocks ahead, 0.5 up, facing the player). Lower `height` to −0.5 for a heroic low angle.

### POV (first person)
- **Effect:** immersion, "this is what they saw". Good for clutch moments.
- **Build:** `spectate` the player for a preview. For a scene, use a `track_entity` span with `body_part:"HEAD"`, zero offsets, and a slight `position_offset` [0, 0.1, 0] so the camera isn't inside the head. HEAD follows every glance and looks twitchy, so keep POV shots short (1–3 s).

### Over-the-shoulder (OTS)
- **Effect:** relationship and confrontation. It frames the target with the subject in the foreground.
- **Build:** `make_shot follow` with `angle` 20–30 and `distance` 2.5. Or `track_entity` BODY with `view_offset` [0.7, 0.3, 2.5]. Aim so the opponent sits on the opposite third.

### Flyby
- **Effect:** speed and excitement. It also works as a transition when the subject whips past the lens.
- **Build:** `make_shot type=flyby`, or 2–3 `camera` keys passing **close** to the subject (1.5–3 blocks) at 8–15 blocks/s, `linear` or `hermite`, with yaw sweeping to follow the subject. Keep it 1–2 s long.

### Fly-through / FPV drone
- **Effect:** a cinematic tour, threading through gaps (windows, arches, tree canopies).
- **Build:** 4–10 `camera` keys along the route, all `hermite`, spaced in time in proportion to distance. Speed 8–20 blocks/s. **Bank into turns** with `roll` 5–15° (roll toward the inside of the turn), and level out on straights. Check the route with `top_down_map` first and keep 1+ block of clearance from walls.

### Establishing / aerial
- **Effect:** where are we, and what's the mood.
- **Build:**
  - High (20–60 blocks up), wide (FOV 60–70), slow (1–3 blocks/s forward or a slow pan), 5–10 s.
  - **Golden hour** looks best: `time_of_day` about 12000 (sunset) or 23500 (dawn) with low, long shadows. That needs shaders for the full effect.
  - Use `top_down_map` to pick the angle.

### Top-down / bird's-eye
- **Effect:** a tactical map, omniscience, choreography (a PvP arena or a maze).
- **Build:** `make_shot type=top_down` (20 above). Variant: a slowly rotating overhead, with the `camera` pitch at 90 and yaw rotating 0→90 over 6 s, `linear`.

---

## 3. Lens and special effects

### Telephoto vs wide (FOV choice)
- **FOV 30–50:** telephoto look. It compresses depth so backgrounds loom large behind the subject, and gives a cinematic, flattering, less distorted image. The camera must be further back: see the distance table in SKILL.md.
- **FOV 60–70:** natural.
- **FOV 80–100:** wide and dynamic. Speed feels faster, edges stretch, close-ups distort. Good for FPV or chaos, bad for faces.
- Change FOV slowly unless you want an obvious zoom.

### Dolly zoom (Vertigo / Hitchcock zoom)
- **Effect:** the subject stays the same size while the background swells or shrinks. Use it for realisation, dread, vertigo, a big "oh no" beat. Once per video at most.
- **Math:** keep `d · tan(FOV/2)` constant. Example: start d = 4, FOV 70 (k = 4·tan35° = 2.80); end d = 12, so FOV = 2·atan(2.80/12) ≈ 26°.
  - **Dolly out + zoom in:** the background grows. This is the classic version.
  - **Dolly in + zoom out:** the background stretches away.
- **Build:** 2 `camera` keys on the straight line to the subject, plus 2 `fov` keys at the **same ticks**, all `linear` (or all the same easing), over 2–4 s. With more than 2 keys, compute the FOV for each camera key. The subject must be nearly still: freeze the world, or pick a moment when they stand still.

### Rack focus / depth of field
Flashback has no focus control. Iris shader packs with depth of field (e.g. Complementary, BSL with DOF on) focus automatically on the screen centre. To get a "focus pull", centre the subject in the frame. Mention it to the user as a shader option rather than promising it.

### Dutch angle / roll
- **Effect:**
  - Static roll of 5–15°: unease, a villain, chaos.
  - 1–2° while shaking on an impact: sells the hit.
  - Bank in turns: FPV feel.
  - More than about 5° on a calm static shot looks like a mistake.
- **Build:** the `roll` field on `camera` keys (or on `track_entity`). Start level and roll during the moment; don't keep it rolled everywhere.

### Handheld feel
- **Effect:** documentary, urgent, "being there".
- **Build:** a `camera_shake` track with low settings across the scene: frequency about 0.5–1, amplitude about 0.2–0.5 (default 1/1 is already strong). A tiny amount also takes the "too perfect" CG edge off static shots. Check it in Flashback, because the review frames can't show shake.

### Impact shake
- **Build:** `camera_shake` keys at amplitude 0 → 3–5 (on the hit tick) → 0, over 4–8 ticks, `linear`. Optionally add a roll of 1–2° on the same ticks. Use it on explosions, mace smashes, landings and the killing blow.

### Slow motion and speed ramp
- **Effect:** emphasises a decisive moment, such as a crit, a clutch block or an explosion. A ramp goes fast → slow → fast in one continuous shot. Pure slow-mo is more emotional.
- **Build** (tickrate track):
  ```json
  {"type":"tickrate","keyframes":[
    {"tick":2980,"tickrate":20,"interpolation":"smooth"},
    {"tick":2995,"tickrate":5,"interpolation":"smooth"},
    {"tick":3015,"tickrate":5,"interpolation":"smooth"},
    {"tick":3030,"tickrate":20,"interpolation":"smooth"}]}
  ```
  The ramp in and out takes about 15 replay ticks. The slow part (0.25×) covers the 20 ticks around the hit, so 1 s of game becomes 4 s of video.
- **Notes:**
  - Ask yourself what the ramp is *for*. It loses its power if every shot has one.
  - Camera keys run on output time, so a moving camera stays at full speed. Make the camera move small or slow during the slow part, which suits a slow push-in or a slow orbit.
  - Entity animation is interpolated by Minecraft, but 0.1× and below can look steppy. 0.2–0.5× is safe.
  - Fast-forward: tickrate 40–100 for travel montages.

### Freeze frame and bullet time
- **Effect:** "the moment stops". The camera circles a frozen hit.
- **Build:**
  - `freeze` with `{tick:T, frozen:true, delay:0}` to stop the world, then `{tick:T+N, frozen:false}` to resume.
  - A **`camera_orbit`** (or `camera` keys) runs during T…T+N, `linear`.
  - Enter and leave the freeze sharply (delay 0–5); a slow ramp into the stop reads as lag.
  - Aim the camera before the freeze starts: frozen subjects can't turn into frame.
  - N is replay ticks, but the world is frozen, so the camera keys you place define the output duration. Keep the freeze 2–4 s long.

### Timelapse
- **Effect:** compresses a long build, a sunset, or a day passing.
- **Build:** `timelapse` keys, where `tick` is the replay tick and `ticks` is the output tick at which it is reached. Six hours of building into 20 s: `[{tick:0, ticks:0}, {tick:432000, ticks:400}]`. Set the camera track to `linear` (Smooth stalls at each key). Use a slow orbit or a static wide shot. Preview at the final framerate.

### Time-of-day transition
- **Build:** 2 `time_of_day` keys, e.g. 11500 → 14000 (sunset to dusk), over 6–10 s. Hold each end for about 1 s. Keep sweeps gradual, because thousands of ticks in a few seconds makes shadows visibly swing (very obvious with shaders).

---

## 4. track_entity in detail (locked follow cameras)

How Flashback computes it:
- **Anchor:**
  - HEAD = eye position, plus head yaw and pitch. Reactive and twitchy.
  - BODY = mid-body, plus body yaw, pitch 0. Steadier: best for movement and parkour.
  - ROOT = feet, with world yaw 0 (south) and no rotation. Calmest: a world-aligned follow.
- **Camera direction** = anchor yaw + `yaw_offset`, and anchor pitch (scaled by cos(yaw_offset)) + `pitch_offset`. The camera looks **parallel to** that direction. It doesn't aim at the subject, so place it with offsets.
- **Camera position** = anchor + `position_offset` (world axes) + `view_offset` rotated into the camera direction: **x = right, y = up, z = back**.

Recipes (all on 2+ keyframes spanning the shot):

| Shot | body_part | yaw_offset | view_offset | Notes |
|---|---|---|---|---|
| Chase from behind | BODY | 0 | [0, 0.6, 3.5] | add pitch_offset 5–10 to look slightly down |
| Over the right shoulder | BODY | 0 | [0.7, 0.3, 2.5] | |
| Front (lead) | BODY | 180 | [0, 0.2, 3.5] | camera faces the player |
| Side tracking | BODY | 90 or −90 | [0, 0.3, 4] | |
| World-aligned follow (no swinging) | ROOT | any fixed angle | [0, 2.5, 6] plus position_offset [0, 1.2, 0] | very stable for crazy movement |
| POV | HEAD | 0 | [0, 0, 0] plus position_offset [0, 0.1, 0] | short shots only |

- **Animate offsets between keys** (yaw_offset 0 → 120) for an orbit that follows a moving player. Increase `view_offset` z (2 → 6) for a pull-back while following.
- **Changing `entity` on the second key switches target at the midpoint** of the span. The camera jumps, so prefer separate scenes or plain camera keys for a handoff.
- **If the target dies or unloads,** the camera stops updating. End the span before the death tick, then continue with `camera` keys.
- **Projectiles** (arrows, tridents) can be tracked for a "ride the arrow" shot. Keep it under 2 s.

---

## 5. Reveals (withhold, then show)

- **Pull-back reveal:** detail → context (see pull-out).
- **Pan or tilt reveal:** start on something mundane, then pan to the spectacle.
- **Pedestal or crane reveal:** rise over an obstacle.
- **Foreground wipe:** truck past a pillar, tree or wall so it fills the frame for 3–6 ticks. It also gives the user a natural cut point (the wipe transition).
- **Entrance reveal:** a static frame, then the subject walks in. Use a static camera with in/out set before the entrance.
- **Fly-through reveal:** through a door or a cave mouth into a big space.
- **Restraint:** one big reveal per sequence. Not every shot needs to be an event.

---

## 6. Combining moves

- **Track + pan:** follow the subject, then let them pass while the camera pans to watch them go.
- **Push-in + slight tilt-up** on a low angle: the subject becomes heroic.
- **Orbit + slow-mo + impact shake:** the hero kill. Shake on the hit, slow 0.25× for 1 s, orbit 60–90°.
- **Crane up + time-of-day sunset:** the ending shot.
- **Dolly zoom + roll:** maximum disorientation. Rare.
- **Whip pan out → whip pan in:** joins two scenes.
- Moves should be motivated: by subject movement, a reveal, or a change of emotion. If you can't say why the camera moves, lock it off.

---

## Sources

- Flashback guides: https://flashback-mod.com/camera-keyframes/, /track-entity-keyframe/, /timelapse-speed-freeze-keyframes/, /export-video/, /hide-nametags-fog-weather/
- Flashback source code (keyframe math verified locally in `Flashback/`, Flashback 0.43.x)
- StudioBinder on camera movements, shot sizes and angles: https://www.studiobinder.com/blog/different-types-of-camera-movements-in-film/ , /types-of-camera-shots-sizes-in-film/ , /types-of-camera-shot-angles-in-film/
- Videomaker, "Camera movement: 11 techniques": https://www.videomaker.com/article/c10/14221-camera-movement-techniques
- RED, panning speed (the 7-second rule): https://www.red.com/red-101/camera-panning-speed
- Speed ramp guides: https://www.premiumbeat.com/blog/alter-the-flow-of-time-with-speed-ramping/
- Replay Mod forum on keyframe spacing: https://www.replaymod.com/forum/thread/2266
- Minecraft FOV and photography tips: https://www.sportskeeda.com/minecraft/how-take-beautiful-screenshots-minecraft , https://www.planetminecraft.com/blog/tips-on-virtual-photography/
