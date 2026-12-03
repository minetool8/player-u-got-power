package dev.revive.forge;

import dev.revive.core.CarryPose;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * The carried body is rendered like a piece of armor on the carrier: EVERY FRAME its whole pose is recomputed from the carrier's interpolated
 * position and body yaw (and the carried player's own head look) and written straight into the Pixel Gore corpse's render transforms.
 * Nothing about where it is drawn depends on network ticks, so turning, jumping, falling, stopping and running keep the two perfectly together.
 * The voxel body (with all its injuries) is still Pixel Gore's. A short blend carries the body from wherever it lay onto the carrier's back.
 * UNVERIFIED in game.
 */
final class CarryRender {
    private static final class S { final CarryPose.T[] start = new CarryPose.T[CarryPose.COUNT]; double t0; }
    private static final Map<UUID, S> STATE = new HashMap<>();
    private static final double BLEND_TICKS = 10.0;

    static void apply(Minecraft mc, float pt) {
        if (mc.level == null) { STATE.clear(); return; }
        Set<UUID> seen = new HashSet<>();
        for (Map.Entry<UUID, ClientState.Link> en : ClientState.links.entrySet()) {
            ClientState.Link l = en.getValue();
            if (l.mode() != 1 || !ClientRagdolls.isPg(l.target())) continue;            // piggyback only, and only for Pixel Gore bodies
            Player carrier = mc.level.getPlayerByUUID(en.getKey());
            if (carrier == null) continue;
            Entity corpse = PgBridge.findCorpse(mc.level.entitiesForRendering(), l.target());
            if (corpse == null) continue;
            seen.add(l.target());

            double yaw = Mth.rotLerp(pt, carrier.yBodyRotO, carrier.yBodyRot);
            double px = Mth.lerp(pt, carrier.xo, carrier.getX()), py = Mth.lerp(pt, carrier.yo, carrier.getY()), pz = Mth.lerp(pt, carrier.zo, carrier.getZ());
            double riderYaw = yaw, riderPitch = 0;
            Player rider = mc.level.getPlayerByUUID(l.target());
            if (rider != null) {
                riderYaw = rider == mc.player ? Mth.rotLerp(pt, rider.yRotO, rider.getYRot()) : Mth.rotLerp(pt, rider.yHeadRotO, rider.yHeadRot);
                riderPitch = Mth.lerp(pt, rider.xRotO, rider.getXRot());
            }
            CarryPose.T[] pose = CarryPose.carry(px, py, pz, yaw, riderYaw, riderPitch);

            double now = mc.level.getGameTime() + pt;
            S s = STATE.get(l.target());
            if (s == null) {                                                           // first frame: remember where every part is drawn right now
                s = new S();
                s.t0 = now;
                for (int i = 0; i < CarryPose.COUNT; i++) s.start[i] = PgBridge.clientTransform(corpse, i, pt);
                STATE.put(l.target(), s);
            }
            double w = Mth.clamp((now - s.t0) / BLEND_TICKS, 0.0, 1.0);
            if (w < 1.0) {
                double e = w * w * (3 - 2 * w);
                for (int i = 0; i < CarryPose.COUNT; i++) if (s.start[i] != null) pose[i] = CarryPose.blend(s.start[i], pose[i], e);
            }
            corpse.setPos(px, py, pz);                                                 // drawn at the carrier's own interpolated position
            corpse.xo = corpse.xOld = px; corpse.yo = corpse.yOld = py; corpse.zo = corpse.zOld = pz;
            PgBridge.setClientPose(corpse, pose, px, py, pz);
        }
        STATE.keySet().retainAll(seen);                                                // carry ended: forget, so the next carry blends in again
    }
}
