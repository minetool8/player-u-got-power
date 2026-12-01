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
