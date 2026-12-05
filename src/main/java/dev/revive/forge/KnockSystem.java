package dev.revive.forge;

import dev.revive.core.KnockdownManager;
import dev.revive.core.KnockdownRules;
import dev.revive.core.LifeState;
import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.server.ServerLifecycleHooks;

/**
 * Temporary ragdoll ("knockdown"): a heavy gun blast, a fast vehicle, an explosion or a fall of more than 10 blocks throws the victim into a real
 * Pixel Gore ragdoll for 3-5 seconds. It is NOT the downed state: no heart timer, nobody has to revive you, you simply get back up by yourself.
 * While down you cannot move, jump, attack or use items. If the same body is then killed it is handed straight over to the downed system.
 * UNVERIFIED in game.
 */
final class KnockSystem {
    static final KnockdownManager K = new KnockdownManager(ReviveMod.CONFIG);
    static final Random RNG = new Random();
    private static final Map<UUID, UUID> CORPSE = new HashMap<>();
    private static final UUID SPEED_ID = UUID.fromString("c6a1e5f0-2d3b-4e7a-9c11-5b0a7d4e2f91");
    private static List<ReviveNet.KnockSetMsg.Entry> last = new ArrayList<>();

    static boolean isKnocked(UUID id) { return K.isKnocked(id); }

    /** @return true if the victim was knocked down */
    static boolean start(LivingEntity le, KnockdownRules.Decision d) {
        UUID id = le.getUUID();
        if (d == null || !(le.level() instanceof ServerLevel sl) || ServerEvents.M.lifeState(id) != LifeState.NORMAL) return false;
        if (!K.start(id, d.ticks())) return false;
        ServerEvents.M.invalidate(id, "knocked down");        // carrying / reviving / being carried ends
        le.stopUsingItem();
        le.setSprinting(false);
        if (le.isPassenger()) le.stopRiding();
        if (PgBridge.available()) {
            PgDowned.discardOld(sl, id);
            PgBridge.syncInjuries(le, ServerEvents.M.injury(id));
            PgBridge.knockImpulse(id, le.yBodyRot, d.dx(), d.dy(), d.dz(), d.speed());
            Entity c = PgBridge.create(sl, le);
            if (c != null) {
                Vec3 v = le.getDeltaMovement();
                c.setDeltaMovement(v.add(d.dx() * d.speed(), d.dy() * d.speed(), d.dz() * d.speed()));
                sl.addFreshEntity(c);
                CORPSE.put(id, c.getUUID());
                le.setNoGravity(true);
                PgDowned.marker(le, false);
            }
        }
        if (!CORPSE.containsKey(id)) {                          // no Pixel Gore ragdoll available: at least stumble
            le.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, d.ticks(), 4, false, false));
            le.addEffect(new MobEffectInstance(MobEffects.CONFUSION, Math.min(d.ticks(), 80), 0, false, false));
        }
        if (le instanceof ServerPlayer sp) sp.displayClientMessage(Component.literal(switch (d.cause()) {
            case FALL -> "You hit the ground hard!";
            case VEHICLE -> "You were run over!";
            case EXPLOSION -> "Blown off your feet!";
            default -> "Knocked down!";
        }), true);
        return true;
    }

    static void tick(MinecraftServer srv, int now) {
        for (UUID id : K.ids()) {
            Entity ent = ServerEvents.find(srv, id);
            if (ent == null || !ent.isAlive()) { cleanup(srv, id, null); K.cancel(id); continue; }       // offline / died: no more knockdown
            UUID cu = CORPSE.get(id);
            if (cu != null && ent.level() instanceof ServerLevel sl) {
                Entity c = sl.getEntity(cu);
                if (c == null || !c.isAlive()) { K.cancel(id); standUp(srv, id, null); continue; }       // the ragdoll vanished: just get up
                PgBridge.keepAlive(c);
                ent.setPos(c.getX(), c.getY() - 0.3, c.getZ());
                ent.setDeltaMovement(Vec3.ZERO);
                ent.fallDistance = 0;
                ent.setNoGravity(true);
                ent.setPose(Pose.SWIMMING);   // 1.20.1 has no setForcedPose; re-applied every tick (players: also on PlayerTickEvent END)
                lock(ent);
                if (ent instanceof ServerPlayer sp && now % 10 == 0) {
                    Vec3 lastTp = ServerEvents.lastTp.get(id);
                    if (lastTp == null || lastTp.distanceToSqr(ent.position()) > 0.36) {
                        sp.connection.teleport(ent.getX(), ent.getY(), ent.getZ(), sp.getYRot(), sp.getXRot());
                        ServerEvents.lastTp.put(id, ent.position());
                    }
                }
            }
        }
        for (UUID id : K.tick()) standUp(srv, id, null);
        // tell clients who is knocked down (only when it changes; they count the time down themselves)
        List<ReviveNet.KnockSetMsg.Entry> cur = new ArrayList<>();
        for (UUID id : K.ids()) cur.add(new ReviveNet.KnockSetMsg.Entry(id, K.ticksLeft(id), K.ticksTotal(id)));
        Set<UUID> a = new HashSet<>(), b = new HashSet<>();
        for (ReviveNet.KnockSetMsg.Entry e : cur) a.add(e.id());
        for (ReviveNet.KnockSetMsg.Entry e : last) b.add(e.id());
        if (!a.equals(b)) { last = cur; ReviveNet.CH.send(PacketDistributor.ALL.noArg(), new ReviveNet.KnockSetMsg(cur)); }
    }

    /** the downed system takes over this body: give back the ragdoll's uuid, stop being "knocked" */
    static UUID handOver(UUID id) {
        if (!K.isKnocked(id)) return null;
        K.cancel(id);
        MinecraftServer srv = ServerLifecycleHooks.getCurrentServer();
        Entity ent = srv == null ? null : ServerEvents.find(srv, id);
        if (ent != null) unlock(ent);
        return CORPSE.remove(id);
    }

    static void onLogout(ServerPlayer sp) {
        UUID id = sp.getUUID();
        if (!K.isKnocked(id) && !CORPSE.containsKey(id)) return;
        K.cancel(id);
        standUp(sp.server, id, sp);
    }

    static void reset() {
        K.reset();
        CORPSE.clear();
        last = new ArrayList<>();
    }

    /** Admin/test (/revive knock). */
    static boolean forceStart(LivingEntity le, int seconds) {
        KnockdownRules.Decision d = new KnockdownRules.Decision(KnockdownRules.Cause.GUN, Math.max(20, seconds * 20), 0.0, 0.3, 0.0, 0.2f);
        return start(le, d);
    }

    // ------------------------------------------------------------------------------------------------------------
    private static void cleanup(MinecraftServer srv, UUID id, Entity ent) {
        UUID cu = CORPSE.remove(id);
        if (cu == null) return;
        for (ServerLevel l : srv.getAllLevels()) { Entity c = l.getEntity(cu); if (c != null) { c.discard(); break; } }
        if (ent != null) unlock(ent);
    }

    /** back on your feet: remove the ragdoll, stand where it lay (never inside a wall) and recover for a moment */
    private static void standUp(MinecraftServer srv, UUID id, Entity known) {
        Entity ent = known != null ? known : ServerEvents.find(srv, id);
        UUID cu = CORPSE.remove(id);
        Entity c = null;
        if (cu != null) for (ServerLevel l : srv.getAllLevels()) { c = l.getEntity(cu); if (c != null) break; }
        if (ent != null) {
            unlock(ent);
            if (c != null && ent.level() instanceof ServerLevel sl) {
                double x = c.getX(), y = c.getBoundingBox().minY + 0.05, z = c.getZ();
                for (double up : new double[]{0, 0.5, 1.0, 1.5}) {
                    if (sl.noCollision(ent, ent.getDimensions(Pose.STANDING).makeBoundingBox(x, y + up, z))) { y += up; break; }
                }
                ent.setPos(x, y, z);
            }
            ent.setDeltaMovement(Vec3.ZERO);
            ent.fallDistance = 0;
            if (ent instanceof ServerPlayer sp) {
                sp.connection.teleport(ent.getX(), ent.getY(), ent.getZ(), sp.getYRot(), 0f);
                sp.displayClientMessage(Component.literal("Back on your feet"), true);
            }
            if (ent instanceof LivingEntity le) {
                le.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 0, false, false));
                PgDowned.marker(le, true);
            }
        }
        if (c != null) c.discard();
    }

    private static void lock(Entity ent) {
        if (!(ent instanceof LivingEntity le)) return;
        AttributeInstance a = le.getAttribute(Attributes.MOVEMENT_SPEED);
        if (a != null && a.getModifier(SPEED_ID) == null) a.addTransientModifier(new AttributeModifier(SPEED_ID, "revive_knockdown", -1.0, AttributeModifier.Operation.MULTIPLY_TOTAL));
        le.setSprinting(false);
    }

    private static void unlock(Entity ent) {
        if (ent.getPose() == Pose.SWIMMING) ent.setPose(Pose.STANDING);
        ent.setNoGravity(false);
        if (ent instanceof LivingEntity le) {
            AttributeInstance a = le.getAttribute(Attributes.MOVEMENT_SPEED);
            if (a != null) a.removeModifier(SPEED_ID);
        }
    }
}
