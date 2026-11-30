# Revive (Minecraft 1.20.1 / Forge 47.x)

## Status
| Piece | State |
|---|---|
| `dev.revive.core` (life states, downed timer, revive, carry, injuries, safety invalidation) | Compiled on JDK 17; 56 checks + 300k-op fuzz pass (`src/test/.../CoreSelfTest.java`) |
| `dev.revive.forge.ReviveMod` (down-instead-of-die hook, tick, login/logout/dimension) | Written, NOT compiled against Forge, NOT run in game |
| Gradle/Forge build files | Written, NOT run |
| Ragdoll, voxel damage, HUD heart, revive/carry input + animation, zombie AI, death camera, corpses, rotting, hanging, NPC/commands, TACZ, persistence | Not started |

## Run core tests (no Minecraft needed)
    javac -d /tmp/out src/main/java/dev/revive/core/*.java src/test/java/dev/revive/core/*.java
    java -cp /tmp/out dev.revive.core.CoreSelfTest

## Build order
1. Core state machine (done) -> 2. Forge glue + sync packets + HUD heart -> 3. Body-part damage from hit location
-> 4. Ragdoll entity + camera -> 5. Revive/carry input & animations -> 6. Zombie AI -> 7. Death sequence
-> 8. Corpses/armor/rot/persistence -> 9. Hanging -> 10. NPC + commands -> 11. TACZ/perf polish.
