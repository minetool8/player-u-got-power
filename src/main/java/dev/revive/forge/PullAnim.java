package dev.revive.forge;

import dev.revive.core.ArmIk;
import dev.revive.core.CarryPose;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * Client: while a player pulls someone by the wrists, both of their arms reach back and down to the wrists.
 * The pose is applied AFTER the model has been animated (by vanilla or by EMF / Fresh Animations), so resource-pack animations
 * keep driving everything else (legs, body, head) and only the two arms are overridden, blended in and out smoothly.
 * UNVERIFIED in game.
 */
final class PullAnim {
    private static final class B { float v; long t = System.nanoTime(); }
    private static final Map<UUID, B> BLEND = new ConcurrentHashMap<>();

    static void apply(Object entity, Map<String, ? extends ModelPart> parts) {
        if (!(entity instanceof Player p)) return;
        UUID id = p.getUUID();
        boolean on = ClientState.pullers.contains(id);
        B b = BLEND.get(id);
        if (b == null) { if (!on) return; b = new B(); BLEND.put(id, b); }
        long now = System.nanoTime();
        float dt = Math.min(0.1f, (now - b.t) / 1.0e9f);
        if (now != b.t) { b.v = Mth.clamp(b.v + (on ? 1f : -1f) * dt * 5f, 0f, 1f); b.t = now; }
        if (b.v <= 0f) { if (!on) BLEND.remove(id); return; }
        float w = b.v * b.v * (3f - 2f * b.v); // smoothstep
        float pt = Minecraft.getInstance().getFrameTime();
        double cx = Mth.lerp(pt, p.xo, p.getX()), cy = Mth.lerp(pt, p.yo, p.getY()), cz = Mth.lerp(pt, p.zo, p.getZ());
        double yaw = Mth.rotLerp(pt, p.yBodyRotO, p.yBodyRot);
        for (int i = 0; i < 2; i++) {
            boolean left = i == 0;
            ModelPart arm = parts.get(left ? "left_arm" : "right_arm");
            if (arm == null) continue;
            double[] shoulder = ArmIk.shoulder(cx, cy, cz, yaw, left);
            double[] wrist = CarryPose.dragHand(cx, cy, cz, yaw, !left);  // left hand holds the left-side grip point
            float[] a = ArmIk.solve(shoulder, wrist, yaw, left);
            arm.xRot = Mth.lerp(w, arm.xRot, a[0]);
            arm.yRot = Mth.lerp(w, arm.yRot, a[1]);
            arm.zRot = Mth.lerp(w, arm.zRot, a[2]);
            ModelPart sleeve = parts.get(left ? "left_sleeve" : "right_sleeve");
            if (sleeve != null) { // outer layer follows the arm exactly
                sleeve.xRot = arm.xRot; sleeve.yRot = arm.yRot; sleeve.zRot = arm.zRot;
                sleeve.x = arm.x; sleeve.y = arm.y; sleeve.z = arm.z;
            }
        }
    }
}
