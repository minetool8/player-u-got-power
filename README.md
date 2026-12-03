# Revive (Minecraft 1.20.1 / Forge 47.x)

## Status
| Piece | State |
|---|---|
| `dev.revive.core` (life states, downed timer, revive, carry, injuries, safety invalidation) | Compiled on JDK 17; 56 checks + 300k-op fuzz pass (`src/test/.../CoreSelfTest.java`) |
| `dev.revive.forge.*` Phase 2: ServerEvents, ClientEvents (HUD heart/timer, input), ReviveNet, ClientState | Written, NOT compiled against Forge, NOT run in game |
| Gradle/Forge build files | Written, NOT run |
| Ragdoll, voxel damage, HUD heart, revive/carry input + animation, zombie AI, death camera, corpses, rotting, hanging, NPC/commands, TACZ, persistence | Not started |

## Run core tests (no Minecraft needed)
    javac -d /tmp/out src/main/java/dev/revive/core/*.java src/test/java/dev/revive/core/*.java
    java -cp /tmp/out dev.revive.core.CoreSelfTest

## Build order
1. Core state machine (done) -> 2. Forge glue + sync packets + HUD heart -> 3. Body-part damage from hit location
-> 4. Ragdoll entity + camera -> 5. Revive/carry input & animations -> 6. Zombie AI -> 7. Death sequence
-> 8. Corpses/armor/rot/persistence -> 9. Hanging -> 10. NPC + commands -> 11. TACZ/perf polish.

## Phase 2 test list (in game)
- `/revive down`: lie flat, red tint, big heart + timer, can't move/attack/use. Heart drains; at 0:00 you die.
- `/revive up`: instant recover. `/revive status`, `/revive injure` (slower legs), `/revive heal`.
- Two players: hold Right-Click on a downed player 20 s to revive; G carries / puts down; Jump gets off.
- Zombie hits on a downed player cut 10 s off the timer.

## Phase 3: test dummy
- `/revive dummy` spawns a downed Steve NPC 2 blocks ahead; `/revive dummy clear` removes them. Punching a standing dummy to 0 HP also downs it.
- Right-click hold = revive (20 s). G = carry on shoulder, H = drag. G or H again puts down.
- Same ReviveManager rules apply (timer, zombie hits, carry slowdown).

## Phase 4: ragdoll
- Downing now starts a server-side Verlet ragdoll (11 particles, block collision, hit knock-back). Clients draw it with the player's own skin/model; remote players, the dummy and you all use the same system.
- Camera sits inside the ragdoll head while downed (position swapped per frame only; roll/yaw/pitch from the head).
- Shoulder carry (G) pins pelvis + neck on the carrier, limbs dangle. Drag (H) holds the wrists, body trails on the ground.
- New: heartbeat sound that speeds up as the heart drains, Z = call for help (chat ping with coordinates), `/revive set downed|revive|penalty <seconds>`.
- `/revive dummy` now spawns via the same path as /summon, glows, and reports in chat if another mod refuses the spawn.


## Phase 6 - UNVERIFIED in game, needs testing

### Dragging: hands follow where the body is
The server and every client use the same rule (`CarryPose.sideOf` / `dragHand`): body behind the puller -> hands reach back and down;
body in front -> hands reach forward and down; in between they blend smoothly (smoothed, so turning around does not snap).
The dragged body's wrists are pinned exactly in the puller's hands. The arm angles are applied through EMF's animation hook, so Fresh Animations
keeps animating everything else.

### Easier targeting (Revive / Carry / Drag)
`ClientTarget` aims at the ragdoll's MAIN BODY, wherever it really lies (Pixel Gore corpse centre, or the built-in ragdoll's pelvis), with a
body-sized tolerance (about 0.6-0.8 blocks off the crosshair) and a 4 block reach. Only one body is ever picked (nearest to the crosshair,
with a bias to keep the current one), bodies behind walls are ignored, and the old standing-position hitbox is no longer used.
The server checks the same distance (eye to body centre minus the body radius), so what you can aim at you can use.

### Back carry (matches the reference screenshot)
Read from the screenshot (side view, carrier facing left):
* the carried player sits UPRIGHT directly behind the carrier, chest flat against the carrier's back, pelvis at the carrier's waist so their shoulders
  are level with the carrier's;
* both legs stretch straight forward at waist height, one on each side of the carrier's waist (sitting pose), knees just below the pelvis;
* both arms stretch straight forward and rest on top of the carrier's shoulders (`CarryPose.ARM_STYLE = 2`; styles 1 and 0 are still available);
* the head looks straight ahead. The carried player can still look around within 80 deg left/right and 40 deg up/down (set `HEAD_YAW_LIMIT` /
  `HEAD_PITCH_LIMIT` to 0 for a completely fixed head);
* STIFF: every part is pinned to the pose every tick (zero velocity), so nothing flops; Pixel Gore's ragdoll is only held, and is physical again on release;
* the carrier's arms reach down so BOTH hands sit under the rider's thighs and follow the legs every frame (EMF hook);
* WORN LIKE ARMOR (`CarryRender`): while carried, the body is not tracked from network updates at all. Every frame its whole pose is recomputed
  from the carrier's interpolated position and body yaw (and the carried player's own head look) and written straight into the Pixel Gore corpse's
  render transforms. Turning, jumping, falling, stopping and running keep the two exactly together. The voxel body (with its injuries) is still
  Pixel Gore's. On pickup the body blends from where it lay onto the back over about half a second.

Limits: each limb is one straight piece (no knee/elbow); a screenshot cannot give exact angles - if anything is off, send the Blockbench `.bbmodel`
and the numbers in `core/CarryPose.java` (HIP_UP, HIP_BACK, LEG_*, THIGH_GRIP) can be matched exactly.
