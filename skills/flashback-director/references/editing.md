# Editing craft: shots, composition, pacing, genre templates

You place shots. The user cuts them together in a video editor. Good shot choice and clean in/out points make their cut easy.

## Shot sizes (in Minecraft terms)

A player is 1.8 blocks tall. Frame height is `H = 2·d·tan(FOV/2)`.

| Size | What's in frame | Use |
|---|---|---|
| Extreme wide (EWS) | the subject is tiny against a landscape or base | scale, isolation, opening or ending |
| Wide (WS) | whole player plus a lot of surroundings | geography: who is where in a fight |
| Full (FS) | head to toe, filling the height | movement, combat choreography |
| Medium (MS) | waist up | interaction, holding items |
| Medium close (MCU) | chest up | reaction, tension |
| Close-up (CU) | head or held item fills the frame | emotion, the decisive item (totem pop, a crit weapon) |
| Insert / detail | a block, sign, chest, item | story detail, a transition source |

Minecraft faces are simple, so close-ups carry less emotion than in film. Lean on full and medium shots for action, and use CUs for items and moments, not faces. The exception is skins with expressive faces.

## Angles

| Angle | How (camera vs eye height) | Effect |
|---|---|---|
| Eye level | height about 0 | neutral, relatable |
| Shoulder level | slightly lower than the eyes | standard "cinematic" |
| Low angle | 1–2 below the eyes, pitch up | power, a heroic subject, a menacing enemy |
| Ground / worm's eye | camera at feet level or in the floor | dramatic scale, feet and impact |
| High angle | 2–6 above, pitch down | vulnerability, a losing player |
| Overhead (bird's eye) | pitch 90 | tactics, choreography, omniscience |
| Aerial | 20+ above | establishing, scale |
| Dutch | roll 5–15° | unease, chaos (sparingly) |

Pair angles across opponents for a power contrast: the winner from low, the loser from high.

## Composition

- **Rule of thirds:** put eyes and heads on the upper third line and the subject on a vertical third. Center framing is fine for symmetry or a direct confrontation, but don't default to it.
- **Lead room:** leave space in the direction the subject faces or moves. Running right means the subject sits on the left third. Without lead room the frame feels cramped and blocked.
- **Headroom:** a little space above the head. Don't cut the head off in medium shots.
- **Depth:** foreground, subject and background layers. Frame through leaves, fences, doorways or pillars. Camera movement then creates parallax, which is what makes a shot feel three-dimensional instead of flat.
- **Leading lines:** paths, rails, rivers and walls that point at the subject.
- **Clean background:**
  - Hide clutter with `set_filters`: `minecraft:item`, `minecraft:experience_orb`, `minecraft:arrow` after a fight.
  - Hide bystanders with `set_player_options hide_during_export`.
  - Set nametags off in visuals for cinematic shots, and on for PvP clips where names matter.
- **Contrast:** subject against the sky, a bright subject on a dark background. Use `set_player_options glowing:"force_glow"` to pick out one player in a crowded fight. The user may or may not want this, so offer it.

## Continuity rules

- **180° rule:** draw a line between two fighters, or along a subject's direction of travel, and keep every camera on one side. Screen direction stays consistent (A always on the left facing right). Cross it deliberately: with a move that visibly crosses, on a neutral head-on shot, or for intentional disorientation.
- **Direction of travel:** in a chase, keep both players moving the same screen direction across consecutive shots.
- **30° rule:** consecutive shots of the same subject must differ by ≥30° in angle, or clearly in size. Otherwise the cut looks like a jump cut.
- **Cut on action:** set the out point of shot A mid-swing or mid-jump, and the in point of shot B continuing the same action from another angle. The motion hides the cut. Overlap ranges a little (5–10 ticks), so the user can choose the exact frame.
- **Match cut:** end one scene on a shape or motion that the next scene begins with, e.g. a sword swing → a swing, or a round portal → the sun.

## Pacing

- **Average shot lengths** in film (Cinemetrics and others): modern action about 2–4 s, adventure about 5 s, horror about 15 s. Music videos are about 1–3 s.
- **For Minecraft:**
  - PvP montage: 1.5–3 s, faster on the drop.
  - Build showcase: 5–10 s per shot, slow moves.
  - SMP story: 3–6 s.
  - Trailer: it builds, from long and slow to short and fast to the title.
- **Vary the rhythm.** Fast cutting after a long held shot hits harder. A slow-mo beat in a fast montage is the punctuation.
- **Music:** if the user names a track or BPM, place markers on the beat (1 beat = 1200/BPM ticks; at 128 BPM that's 9.375 ticks) and make the decisive action land on a downbeat. The user does the actual sync in their editor, so markers are your contribution.
- **Shot structure:** setup → build-up → payoff → reaction/aftermath. Don't cut the instant the kill happens. Give it 0.5–1.5 s of aftermath (a totem pop, loot, a taunt, the loser's spectator view).

## Genre templates

### PvP / combat montage (per highlight, 5–12 s total)
1. **Context** (1.5–3 s): wide, high, or a `top_down` of the arena, or a follow as the player approaches.
2. **Engage** (2–4 s): side truck or OTS, keeping the 180° line.
3. **Decisive hit** (1–3 s): orbit 60–120° around the attacker, low angle, optional 0.25–0.5× ramp on the hit and an impact shake.
4. **Reaction** (1–2 s): front shot of the winner or high angle on the loser, or a pull-back.

Each part goes in its own scene, named so the scenes sort in order: `05a`, `05b`, `05c`.

Use `find_highlights` with weights tuned to the game mode, e.g. `{"player_death":15,"kill_message":10,"totem":10,"player_damage":4,"crit":2}`. All the event names are in references/flashback-reference.md.

### Build showcase
- Golden hour (`time_of_day` 12000 or 23500), clear weather, shaders on if available, fog pushed back.
- Shots:
  - Establishing aerial crane.
  - A slow `camera_orbit` of the whole build (30–60 s per full circle, LINEAR).
  - A fly-through of the interior.
  - Detail push-ins on the best parts.
  - A pull-back ending.
- Timelapse of the construction if the replay contains it.
- Hide all players, or only the builder for a "walking through their creation" shot.

### SMP story / vlog
- Eye-level medium shots and OTS for interactions. Establishing shots for each new location. A follow for travel. Inserts for important items.
- Markers on the story beats, with descriptions the user can use for subtitles or narration.

### Trailer / teaser
- An open on mystery (dark, a slow push-in, fog), then build with progressively shorter shots, then a peak (the big reveal or explosion with slow-mo), then a hard cut to black for the title, then one last "button" shot.
- Plan 8–15 scenes of 1–4 s and leave the title cards to the user.

### Short vertical clip (TikTok, Shorts, Reels)
- Flashback exports 16:9. Tell the user to export 9:16, e.g. 1080×1920, if they want vertical video. Then frame for the **centre third** (keep the subject centred horizontally), use tighter shots, and get to the action within the first second. Shots of 1–2 s.
- `set_visuals` has `changeAspectRatio` and `ruleOfThirdsGuide`/`centerGuide` for framing guides in the editor.

## Look and atmosphere

- **Time:**
  - Golden hour (about 12000 or 23500) gives warm light and long shadows.
  - Noon (6000) is flat but clear.
  - Night (18000) needs night vision (`overrideNightVision`) or shaders with good night lighting.
- **Weather:** `overrideWeatherMode` CLEAR is the default for cinematics. OVERCAST, RAINING or THUNDERING adds mood for drama and boss fights.
- **Fog:** `overrideFog` with start/end pushed far (e.g. 200/512) for clean vistas, or pulled close for horror. `fogColour` tints the mood.
- **Shaders (Iris):** `shaders status`, then `select` a pack. Complementary or BSL are popular for cinematics. Shaders change exposure and colour, so re-review your frames after enabling them. Heavy packs slow the user's export.
- **Game options:** `set_game_options` with `renderDistance` 16–32 for vistas (memory permitting), `entityShadows` true, `particles` ALL (or MINIMAL to declutter), `cloudStatus` FANCY or OFF, `bobView` false (no view bob in POV). Remember these are the user's global settings: tell them what you changed, so they can change them back.

## Self-review checklist (run with sample_frames before handing off)

- Is the subject in frame in every frame, on a third, with lead room?
- Is the subject blocked by blocks, leaves or a player? Move the camera, or use `set_filters`.
- Is the horizon level, unless the roll is intentional?
- Does the move have a reason? Does the speed feel right? Watch for pans that are too fast.
- Are consecutive scenes varied in size and angle, and do they keep the 180° line?
- Do in/out points have handles of about 0.5–1 s?
- Are nametags, HUD, item drops and bystanders handled?
- Are scene names ordered and descriptive, with markers at the key beats?

## Sources

- StudioBinder on shot sizes, angles and camera movement: https://www.studiobinder.com/blog/types-of-camera-shots-sizes-in-film/ , https://www.studiobinder.com/blog/types-of-camera-shot-angles-in-film/
- Motion Array, composition and framing rules (thirds, headroom, lead room): https://motionarray.com/learn/filmmaking/shot-composition-framing-rules/
- Adobe, the 180-degree rule: https://www.adobe.com/creativecloud/video/discover/what-is-the-180-degree-rule
- Lynda/LinkedIn Learning, continuity editing (cutting on action, the 30° rule): https://origin-www.lynda.com/Premiere-Pro-tutorials/Exploring-rules-continuity-editing/193836/369154-4.html
- Stephen Follows, shot counts and average shot length by genre: https://stephenfollows.com/many-shots-average-movie/
- Cinemetrics (average shot length caveats): https://cinemetrics.uchicago.edu/
- Reveal shots: https://beverlyboy.com/filmmaking/what-is-a-reveal-shot/
- Flashback guides: https://flashback-mod.com/hide-nametags-fog-weather/ , https://flashback-mod.com/export-video/
