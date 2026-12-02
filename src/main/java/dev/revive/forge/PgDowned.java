package dev.revive.forge;

import dev.revive.core.BodyPart;
import dev.revive.core.CarryPose;
import dev.revive.core.LifeState;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;

/**
 * Server side: while a player/NPC is downed, their body is a REAL Pixel Gore corpse (voxel body with all injuries, jointed physics ragdoll).
 * Carrying and dragging pin parts of that ragdoll to the carrier; everything else (head, loose limbs) stays physical.
 * The actual entity just follows the corpse so zombies, revive and the HUD keep working.
 * UNVERIFIED in game.
 */
final class PgDowned {
    /** downed entity -> corpse entity uuid */
    static final Map<UUID, UUID> CORPSE = new HashMap<>();

    /** entities Pixel Gore refused to build a body for (e.g. unsupported dummy): use the built-in ragdoll, don't retry every tick */
    private static final Set<UUID> FAILED = new HashSet<>();

    static boolean has(UUID id) { return CORPSE.containsKey(id); }

    private static Entity corpseOf(MinecraftServer srv, LivingEntity le) {
        UUID cu = CORPSE.get(le.getUUID());
        if (cu == null || !(le.level() instanceof ServerLevel sl)) return null;
        Entity c = sl.getEntity(cu);
        return c != null && c.isAlive() ? c : null;
    }

    /** @return true if a Pixel Gore ragdoll took over (the legacy ragdoll must not start). */
    static boolean start(LivingEntity le, DamageSource src) {
        if (!PgBridge.available() || !(le.level() instanceof ServerLevel sl)) return false;
        UUID id = le.getUUID();
        if (CORPSE.containsKey(id)) return true;
        if (FAILED.contains(id)) return false;
        discardOld(sl, id);
        PgBridge.syncInjuries(le, ServerEvents.M.injury(id));
        Entity c = PgBridge.create(sl, le);
        if (c == null) { FAILED.add(id); return false; }
        Vec3 push = le.getDeltaMovement().multiply(0.5, 0, 0.5);
        if (src != null) {
            Vec3 from = src.getSourcePosition();
            if (from == null && src.getEntity() != null) from = src.getEntity().position();
            if (from != null) {
                Vec3 away = le.position().subtract(from);
                away = new Vec3(away.x, 0, away.z);
                if (away.lengthSqr() > 1e-4) push = push.add(away.normalize().scale(0.12));
            }
        }
        c.setDeltaMovement(push.add(0, 0.05, 0));
        sl.addFreshEntity(c);
        CORPSE.put(id, c.getUUID());
        le.setNoGravity(true);
        marker(le, false);
        return true;
    }

    /** Old corpse of the same entity left from before a restart. */
    private static void discardOld(ServerLevel sl, UUID id) {
        List<Entity> kill = new ArrayList<>();
        for (Entity e : sl.getAllEntities()) if (PgBridge.isCorpse(e) && e.getTags().contains(PgBridge.TAG) && id.equals(PgBridge.sourceOf(e))) kill.add(e);
        for (Entity e : kill) e.discard();
    }

    /** Called right before a downed entity really dies: remove our ragdoll so Pixel Gore's own death corpse is the only one. */
    static void beforeDeath(MinecraftServer srv, UUID id) {
        Entity ent = ServerEvents.find(srv, id);
        UUID cu = CORPSE.remove(id);
        if (cu == null || ent == null || !(ent.level() instanceof ServerLevel sl)) return;
        Entity c = sl.getEntity(cu);
        if (c != null) {
            ent.setPos(c.getX(), c.getY() - 0.3, c.getZ());
            Vec3 v = c.getDeltaMovement();
            ent.setDeltaMovement(v);
            c.discard();
        }
        ent.setNoGravity(false);
        if (ent instanceof LivingEntity le) marker(le, true);
    }

    static void tick(MinecraftServer srv, int now) {
        FAILED.removeIf(id -> !ServerEvents.M.isDowned(id));
        // 1) every downed entity gets (or keeps) a Pixel Gore corpse
        for (UUID id : new ArrayList<>(ServerEvents.M.downedIds())) {
            if (ServerEvents.RAGDOLLS.containsKey(id)) continue; // legacy ragdoll is active for this one
            Entity ent = ServerEvents.find(srv, id);
            if (!(ent instanceof LivingEntity le) || !ent.isAlive()) continue;
            Entity c = corpseOf(srv, le);
            if (c == null) {
                CORPSE.remove(id);
                if (!start(le, null)) continue;
                c = corpseOf(srv, le);
                if (c == null) continue;
            }
            PgBridge.keepAlive(c);
            UUID cid = ServerEvents.M.carriedBy(id);
            if (cid != null) {
                Entity carrier = ServerEvents.find(srv, cid);
                if (carrier != null) pin(c, carrier, ent, ServerEvents.dragging.contains(cid));
            } else {
                BLEND.remove(id); PREV.remove(id); KAVG.remove(id); KSENT.remove(id);
            }
            boolean player = ent instanceof ServerPlayer;
            ent.setPos(c.getX(), c.getY() - (player ? 0.3 : 0.4), c.getZ());
            ent.setDeltaMovement(Vec3.ZERO);
            ent.fallDistance = 0;
            ent.setNoGravity(true);
            if (ent instanceof ServerPlayer sp && now % 10 == 0) {
                Vec3 last = ServerEvents.lastTp.get(id);
                if (last == null || last.distanceToSqr(ent.position()) > 0.36) {
                    sp.connection.teleport(ent.getX(), ent.getY(), ent.getZ(), sp.getYRot(), sp.getXRot());
                    ServerEvents.lastTp.put(id, ent.position());
                }
            }
            if (now % 40 == 0) marker(le, false); // late joiners / trackers learn the entity is ragdolled
        }
        // 2) entities that are no longer downed: remove the corpse and stand the body up where it lies
        for (Iterator<Map.Entry<UUID, UUID>> it = CORPSE.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, UUID> en = it.next();
            UUID id = en.getKey();
            if (ServerEvents.M.isDowned(id)) continue;
            Entity ent = ServerEvents.find(srv, id);
            if (ent != null && ent.level() instanceof ServerLevel sl) {
                Entity c = sl.getEntity(en.getValue());
                boolean alive = ServerEvents.M.lifeState(id) == LifeState.NORMAL;
                if (c != null) {
                    if (alive) { ent.setPos(c.getX(), c.getBoundingBox().minY + 0.05, c.getZ()); ent.setDeltaMovement(Vec3.ZERO); }
                    c.discard();
                }
                ent.setNoGravity(false);
                if (ent instanceof ServerPlayer sp && alive) sp.connection.teleport(ent.getX(), ent.getY(), ent.getZ(), sp.getYRot(), 0f);
                if (ent instanceof LivingEntity le) marker(le, true);
            }
            it.remove();
        }
    }

    /** blend-in progress (0..1) of the carry pose, per carried entity, so the body glides onto the carrier's back instead of snapping */
    private static final Map<UUID, Float> BLEND = new HashMap<>();
    /** where the carrier was (x,y,z,yaw) when last tick's pose was pinned; the corpse position we read now was produced from that pose */
    private static final Map<UUID, float[]> PREV = new HashMap<>();
    private static final Map<UUID, float[]> KAVG = new HashMap<>(), KSENT = new HashMap<>();

    /** Offset of the carried body's centre in the carrier's frame (right, up, forward) as last published to clients; zeros = unknown. */
    static float[] kSent(UUID carried) { return KSENT.getOrDefault(carried, new float[3]); }

    private static void measureOffset(Entity corpse, UUID carriedId) {
        float[] prev = PREV.get(carriedId);
        if (prev == null) return;
        double[] rel = {corpse.getX() - prev[0], corpse.getY() - prev[1], corpse.getZ() - prev[2]};
        double[] fw = CarryPose.forward(prev[3]), rt = CarryPose.right(prev[3]);
        float[] v = {(float) CarryPose.dot(rel, rt), (float) rel[1], (float) CarryPose.dot(rel, fw)};
        float[] k = KAVG.get(carriedId);
        if (k == null) { KAVG.put(carriedId, v.clone()); k = KAVG.get(carriedId); }
        else for (int i = 0; i < 3; i++) k[i] += (v[i] - k[i]) * 0.1f;           // smooth out the tiny physics noise
        float[] sent = KSENT.get(carriedId);
        if (sent == null || Math.abs(k[0] - sent[0]) > 0.02f || Math.abs(k[1] - sent[1]) > 0.02f || Math.abs(k[2] - sent[2]) > 0.02f) KSENT.put(carriedId, k.clone());
    }
    /** smoothed "which side of the puller is the body on" (-1 behind .. +1 in front), per puller */
    private static final Map<UUID, Float> DRAG_SIDE = new HashMap<>();

    private static void pin(Entity corpse, Entity carrier, Entity carried, boolean drag) {
        UUID carriedId = carried.getUUID(), carrierId = carrier.getUUID();
        double yaw = carrier instanceof LivingEntity l ? l.yBodyRot : carrier.getYRot();
        double cx = carrier.getX(), cy = carrier.getY(), cz = carrier.getZ();
        if (!drag) {
            DRAG_SIDE.remove(carrierId);
            float w = Math.min(1f, BLEND.getOrDefault(carriedId, 0f) + 1f / 12f);
            BLEND.put(carriedId, w);
            if (w >= 1f) measureOffset(corpse, carriedId);
            double riderYaw = carried instanceof ServerPlayer sp ? sp.getYRot() : yaw;     // the carried player looks around freely
            double riderPitch = carried instanceof ServerPlayer sp ? sp.getXRot() : 0;
            CarryPose.T[] pose = CarryPose.carry(cx, cy, cz, yaw, riderYaw, riderPitch);
            if (w < 1f) {
                double e = w * w * (3 - 2 * w);
                for (int i = 0; i < CarryPose.COUNT; i++) {
                    CarryPose.T cur = PgBridge.transformOf(corpse, i);
                    if (cur != null) pose[i] = CarryPose.blend(cur, pose[i], e);
                }
            }
            PgBridge.pose(corpse, pose, CarryPose.MASK_ALL);
            PREV.put(carriedId, new float[]{(float) cx, (float) cy, (float) cz, (float) yaw});
            return;
        }
        BLEND.remove(carriedId); PREV.remove(carriedId); KAVG.remove(carriedId); KSENT.remove(carriedId);
        // drag: only the two arms are pinned (wrists in the puller's hands); the torso is pulled along by the ragdoll joints
        double[] shR = PgBridge.worldOf(corpse, CarryPose.TORSO, 0.375, 0.5, 0), shL = PgBridge.worldOf(corpse, CarryPose.TORSO, -0.375, 0.5, 0);
        double[] fr = PgBridge.worldOf(corpse, CarryPose.TORSO, 0, 0, -1), o = PgBridge.worldOf(corpse, CarryPose.TORSO, 0, 0, 0);
        if (shR == null || shL == null || fr == null || o == null) return;
        double[] front = {fr[0] - o[0], fr[1] - o[1], fr[2] - o[2]};
        // body behind the puller -> hands reach back; body in front -> hands reach forward; smoothed in between
        float target = (float) CarryPose.sideOf(cx, cz, yaw, o[0], o[2]);
        float side = DRAG_SIDE.getOrDefault(carrierId, target);
        side += (target - side) * 0.2f;
        DRAG_SIDE.put(carrierId, side);
        double[] hl = CarryPose.dragHand(cx, cy, cz, yaw, false, side), hr = CarryPose.dragHand(cx, cy, cz, yaw, true, side);
        double straight = dist(shR, hr) + dist(shL, hl), crossed = dist(shR, hl) + dist(shL, hr);
        double[] handForR = straight <= crossed ? hr : hl, handForL = straight <= crossed ? hl : hr;
        CarryPose.T[] poses = new CarryPose.T[CarryPose.COUNT];
        poses[CarryPose.ARM_R] = CarryPose.dragArm(true, handForR, shR, front);
        poses[CarryPose.ARM_L] = CarryPose.dragArm(false, handForL, shL, front);
        PgBridge.pose(corpse, poses, CarryPose.bit(CarryPose.ARM_R) | CarryPose.bit(CarryPose.ARM_L));
    }

    private static double dist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** NaN in slot 0 tells clients "this entity is a Pixel Gore ragdoll: hide the normal body, camera from the corpse's head". */
    static void marker(Entity ent, boolean remove) {
        float[] f = new float[33];
        f[0] = Float.NaN;
        ReviveNet.RagdollMsg m = new ReviveNet.RagdollMsg(ent.getUUID(), remove, f);
        if (ent instanceof ServerPlayer) ReviveNet.CH.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> ent), m);
        else ReviveNet.CH.send(PacketDistributor.TRACKING_ENTITY.with(() -> ent), m);
    }
}
