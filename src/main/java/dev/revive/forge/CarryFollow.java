package dev.revive.forge;

import dev.revive.core.CarryPose;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * While a body is carried it is treated as part of the carrier: every frame the Pixel Gore ragdoll is moved to the carrier's INTERPOLATED
 * position and body yaw (plus the fixed offset the server measured), instead of lagging a tick behind via network updates. That removes the
 * wobble/rubber-banding between the two characters when walking, running and turning. UNVERIFIED in game.
 */
final class CarryFollow {
    static void apply(Minecraft mc, float pt) {
        if (mc.level == null || ClientState.links.isEmpty()) return;
        for (Map.Entry<java.util.UUID, ClientState.Link> en : ClientState.links.entrySet()) {
            ClientState.Link l = en.getValue();
            if (l.mode() != 1 || (l.kx() == 0f && l.ky() == 0f && l.kz() == 0f)) continue;     // piggyback only, and only once the offset is known
            if (!ClientRagdolls.isPg(l.target())) continue;
            Player carrier = mc.level.getPlayerByUUID(en.getKey());
            if (carrier == null) continue;
            Entity corpse = PgBridge.findCorpse(mc.level.entitiesForRendering(), l.target());
            if (corpse == null) continue;
            double yaw = Mth.rotLerp(pt, carrier.yBodyRotO, carrier.yBodyRot);
            double[] f = CarryPose.forward(yaw), r = CarryPose.right(yaw);
            double x = Mth.lerp(pt, carrier.xo, carrier.getX()) + r[0] * l.kx() + f[0] * l.kz();
            double y = Mth.lerp(pt, carrier.yo, carrier.getY()) + l.ky();
            double z = Mth.lerp(pt, carrier.zo, carrier.getZ()) + r[2] * l.kx() + f[2] * l.kz();
            corpse.setPos(x, y, z);
            corpse.xo = corpse.xOld = x; corpse.yo = corpse.yOld = y; corpse.zo = corpse.zOld = z;
        }
    }
}
