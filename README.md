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


## Phase 5 (this build) - UNVERIFIED in game, needs testing

### 1. Pulling by the wrists (H) animates the puller's arms - works with Fresh Animations
* The server tells every client who is pulling. On a client with Entity Model Features installed (Fresh Animations uses it) Revive registers an
  EMF animation hook (`EmfCompat`). EMF calls it AFTER the resource pack's animation, so Fresh Animations keeps driving legs/body/head and only
  the two arms are overridden (blended in/out with a smoothstep). The sleeves follow the arms.
* The grip points are the same on server and client (`CarryPose.dragHand`): the dragged body's wrists are pinned exactly there, and the puller's
  arm IK (`ArmIk`) points the arms at them. Both are unit tested.
* Without EMF the vanilla model is not touched (no hook point without a mixin).

### 2. Pixel Gore's own ragdoll + visible injuries
* When someone is downed, Revive spawns a real Pixel Gore `CorpseEntity` built from the entity's CURRENT voxel body, so every hole and missing
  limb is on the ragdoll. Revive's gameplay injuries (face/arm/hand/leg/foot/torso damage, severed limbs) are carved into that voxel body first
  (`PgBridge.syncInjuries`, idempotent), and also whenever a hit lands, so wounds show on the standing body too.
* Everything is reached by reflection (`PgBridge`): no compile dependency on Pixel Gore. If Pixel Gore is missing or its classes differ, Revive
  logs it and uses its built-in ragdoll instead.
* The camera sits in the Pixel Gore ragdoll's head. When the timer runs out Revive removes its ragdoll right before the player dies, so Pixel Gore's
  own death corpse is the only body (there may be a small pop as it re-spawns).
* `/revive injure` now also gives a face wound and a severed hand so you can see it.

### 3. Carry = shoulder-sit on the carrier's back (G)
Torso, arms and legs of the Pixel Gore ragdoll are pinned each tick (`CarryPose.carry`):
* hips sit on the carrier's upper back, leaning back slightly, facing the same way as the carrier;
* hands rest on the carrier's shoulders;
* legs hang down over the carrier's chest on both sides;
* the HEAD is not pinned: it stays a physical ragdoll part, jointed to the torso (it flops but cannot detach).

Tuning constants are at the top of `core/CarryPose.java` (HIP_UP, HIP_BACK, LEAN_DEG, HAND_*, LEG_*).

### Build note
`libs/` holds the EMF 3.3.12 and ETF 7.2.7 jars used ONLY at compile time (`compileOnly`). Commit them to your repo.
