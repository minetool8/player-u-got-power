package dev.revive.forge;

import com.mojang.logging.LogUtils;
import dev.revive.core.CarryPose;
import dev.revive.core.Ragdoll;
import dev.revive.core.TorsoFollow;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * The carried body is part of the carrier: EVERY FRAME its whole pose is recomputed from the carrier's interpolated position and body yaw
 * (and the carried player's own head look) and written straight into whatever draws the body (Pixel Gore's corpse, or Revive's own ragdoll).
 * Where it is drawn never depends on network ticks, so turning, jumping, falling, stopping and running keep the two exactly together.
 * UNVERIFIED in game. Problems are written to the log once per carry as "[revive] CarryRender ...".
 */
final class CarryRender {
    private static final Logger LOG = LogUtils.getLogger();
    private static final class S { final CarryPose.T[] start = new CarryPose.T[CarryPose.COUNT]; double t0; boolean logged; }
    private static final Map<UUID, S> STATE = new HashMap<>();
    private static final double BLEND_TICKS = 10.0;
    /** carried players we flagged invisible on THIS client (see below), so we can undo it when the carry ends */
    private static final Set<UUID> INVIS = new HashSet<>();

    /** The carrier's animated "body" part {x,y,z,xRot,yRot,zRot}, captured from the EMF hook each frame (animation packs twist/sway the torso). */
    private static final Map<UUID, float[]> TORSO = new ConcurrentHashMap<>();

    static void apply(Minecraft mc, float pt) {
        if (mc.level == null) { STATE.clear(); TORSO.clear(); INVIS.clear(); return; }
        Set<UUID> seen = new HashSet<>();
        for (Map.Entry<UUID, ClientState.Link> en : ClientState.links.entrySet()) {
            if (en.getValue().mode() != 1) continue;                                   // piggyback only
            seen.add(en.getValue().target());
            applyLink(mc, en.getKey(), en.getValue(), pt);
        }
        STATE.keySet().retainAll(seen);                                                // carry ended: forget, so the next carry blends in again
        for (Iterator<UUID> it = INVIS.iterator(); it.hasNext(); ) {                   // carry ended: give the carried player their normal visibility back
            UUID id = it.next();
            if (seen.contains(id)) continue;
            Player r = mc.level.getPlayerByUUID(id);
            if (r != null) r.setInvisible(r.hasEffect(MobEffects.INVISIBILITY));
            it.remove();
        }
        TORSO.keySet().removeIf(id -> { ClientState.Link l = ClientState.links.get(id); return l == null || l.mode() != 1; });
    }

    /**
     * Called by the EMF animation hook right after the carrier's model was animated for THIS frame. We read the torso's real rotation/offset
     * (including whatever Fresh Animations does to it) and immediately re-place the carried body, so the two stay locked together even when
     * the carried body had not been drawn yet this frame.
     */
    static void onCarrierAnimated(Object entity, Map<String, ? extends ModelPart> parts) {
        if (!(entity instanceof Player p)) return;
        ClientState.Link l = ClientState.links.get(p.getUUID());
        if (l == null || l.mode() != 1) return;
        ModelPart body = parts.get("body");
        if (body == null) return;
        TORSO.put(p.getUUID(), new float[]{body.x, body.y, body.z, body.xRot, body.yRot, body.zRot});
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) applyLink(mc, p.getUUID(), l, mc.getFrameTime());
    }

    private static void applyLink(Minecraft mc, UUID carrierId, ClientState.Link l, float pt) {
        Player carrier = mc.level.getPlayerByUUID(carrierId);
        if (carrier == null) return;
        UUID id = l.target();
        S s = STATE.get(id);
        boolean first = s == null;
        if (first) { s = new S(); STATE.put(id, s); }

        double yaw = Mth.rotLerp(pt, carrier.yBodyRotO, carrier.yBodyRot);
        double px = Mth.lerp(pt, carrier.xo, carrier.getX()), py = Mth.lerp(pt, carrier.yo, carrier.getY()), pz = Mth.lerp(pt, carrier.zo, carrier.getZ());
        double riderYaw = yaw, riderPitch = 0;
        Player rider = mc.level.getPlayerByUUID(id);
        if (rider != null) {
            // Look-at / head-tracking mods (Touch'n Motion) skip invisible players. The carried player's own model is not drawn anyway (the
            // ragdoll is), so flag them invisible on THIS client only: the carrier's head no longer turns to stare at the person on their back.
            rider.setInvisible(true);
            INVIS.add(id);
            riderYaw = rider == mc.player ? Mth.rotLerp(pt, rider.yRotO, rider.getYRot()) : Mth.rotLerp(pt, rider.yHeadRotO, rider.yHeadRot);
            riderPitch = Mth.lerp(pt, rider.xRotO, rider.getXRot());
        }
        CarryPose.T[] pose = CarryPose.carry(px, py, pz, yaw, riderYaw, riderPitch);
        float[] torso = TORSO.get(carrierId);
        if (torso != null) pose = TorsoFollow.adjust(pose, px, py, pz, yaw, torso);   // follow the torso's own animated rotation / sway
        double now = mc.level.getGameTime() + pt;

        if (ClientRagdolls.isPg(id)) {
            Vec3 near = rider != null ? rider.position().add(0, 0.3, 0) : new Vec3(px, py + 0.8, pz);
            Entity corpse = PgBridge.findCorpse(mc.level.entitiesForRendering(), id, near);
            if (corpse == null) { if (!s.logged) { s.logged = true; LOG.warn("[revive] CarryRender: no Pixel Gore corpse found on the client for {} - the carried body will lag", id); } return; }
            if (first) { s.t0 = now; for (int i = 0; i < CarryPose.COUNT; i++) s.start[i] = PgBridge.clientTransform(corpse, i, pt); }
            double w = Mth.clamp((now - s.t0) / BLEND_TICKS, 0.0, 1.0);
            if (w < 1.0) { double e = w * w * (3 - 2 * w); for (int i = 0; i < CarryPose.COUNT; i++) if (s.start[i] != null) pose[i] = CarryPose.blend(s.start[i], pose[i], e); }
            corpse.setPos(px, py, pz);                                                 // drawn at the carrier's own interpolated position
            corpse.xo = corpse.xOld = px; corpse.yo = corpse.yOld = py; corpse.zo = corpse.zOld = pz;
            if (!PgBridge.setClientPose(corpse, pose, px, py, pz) && !s.logged) { s.logged = true; LOG.warn("[revive] CarryRender: could not drive the Pixel Gore corpse: {}", PgBridge.lastError); }
        } else if (ClientRagdolls.has(id)) {
            ClientRagdolls.setPose(id, skeleton(pose));                                // built-in ragdoll: same idea on its skeleton
        } else if (!s.logged) {
            s.logged = true;
            LOG.warn("[revive] CarryRender: {} is carried but the client has no ragdoll for it yet", id);
        }
    }

    /** Revive's built-in ragdoll skeleton (11 points) from the carry pose. "Left" = the body's left = local -X. */
    private static float[] skeleton(CarryPose.T[] p) {
        float[] o = new float[33];
        put(o, Ragdoll.N, p[CarryPose.TORSO].apply(0, 0.5, 0));
        put(o, Ragdoll.H, p[CarryPose.HEAD].apply(0, 0.75, 0));
        put(o, Ragdoll.SL, p[CarryPose.TORSO].apply(-0.375, 0.5, 0));
        put(o, Ragdoll.SR, p[CarryPose.TORSO].apply(0.375, 0.5, 0));
        put(o, Ragdoll.HPL, p[CarryPose.TORSO].apply(-0.125, -0.25, 0));
        put(o, Ragdoll.HPR, p[CarryPose.TORSO].apply(0.125, -0.25, 0));
        put(o, Ragdoll.P, p[CarryPose.TORSO].apply(0, -0.25, 0));
        put(o, Ragdoll.AL, p[CarryPose.ARM_L].apply(-0.375, -0.25, 0));
        put(o, Ragdoll.AR, p[CarryPose.ARM_R].apply(0.375, -0.25, 0));
        put(o, Ragdoll.FL, p[CarryPose.LEG_L].apply(-0.125, -1.0, 0));
        put(o, Ragdoll.FR, p[CarryPose.LEG_R].apply(0.125, -1.0, 0));
        return o;
    }

    private static void put(float[] o, int idx, double[] v) { o[idx * 3] = (float) v[0]; o[idx * 3 + 1] = (float) v[1]; o[idx * 3 + 2] = (float) v[2]; }
}
