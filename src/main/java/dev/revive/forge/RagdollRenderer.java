package dev.revive.forge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.revive.core.Ragdoll;
import dev.revive.core.RagdollMath;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Draws every ragdoll with the vanilla player model, one model part per bone. UNVERIFIED (not compiled against Forge). */
public final class RagdollRenderer {
    private static final int[] SEG = {RagdollMath.HEAD, RagdollMath.TORSO, RagdollMath.ARM_L, RagdollMath.ARM_R, RagdollMath.LEG_L, RagdollMath.LEG_R};

    public static void render(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || ClientRagdolls.isEmpty()) return;
        PoseStack ps = e.getPoseStack();
        Vec3 cam = e.getCamera().getPosition();
        MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        for (UUID id : ClientRagdolls.ids()) {
            float[] pos = ClientRagdolls.current(id);
            if (pos == null) continue;
            int pi = Ragdoll.P * 3;
            double dx = pos[pi] - cam.x, dy = pos[pi + 1] - cam.y, dz = pos[pi + 2] - cam.z;
            if (dx * dx + dy * dy + dz * dz > 96 * 96) continue;
            ResourceLocation tex; boolean slim = false;
            Player pl = mc.level.getPlayerByUUID(id);
            if (pl instanceof AbstractClientPlayer ap) { tex = ap.getSkinTextureLocation(); slim = "slim".equals(ap.getModelName()); }
            else tex = DefaultPlayerSkin.getDefaultSkin(id);
            PlayerRenderer pr = (PlayerRenderer) mc.getEntityRenderDispatcher().getSkinMap().get(slim ? "slim" : "default");
            if (pr == null) continue;
            PlayerModel<AbstractClientPlayer> m = pr.getModel();
            int light = LevelRenderer.getLightColor(mc.level, BlockPos.containing(pos[pi], pos[pi + 1], pos[pi + 2]));
            boolean self = mc.player != null && id.equals(mc.player.getUUID());
            RenderType rt = RenderType.entityCutoutNoCull(tex);
            VertexConsumer vc = buf.getBuffer(rt);
            for (int s : SEG) {
                if (s == RagdollMath.HEAD && self && firstPerson) continue; // camera is inside the head
                double[] b = RagdollMath.basis(pos, s);
                ps.pushPose();
                ps.translate(b[0] - cam.x, b[1] - cam.y, b[2] - cam.z);
                // model axes: +x = left, +y = down, +z = back  ->  columns (left, -up, -front)
                Matrix3f n = new Matrix3f((float) b[3], (float) b[4], (float) b[5],
                                          (float) -b[6], (float) -b[7], (float) -b[8],
                                          (float) -b[9], (float) -b[10], (float) -b[11]);
                ps.last().pose().mul(new Matrix4f(n));
                ps.last().normal().mul(n);
                ps.scale((float) Ragdoll.K, (float) Ragdoll.K, (float) Ragdoll.K);
                switch (s) {
                    case RagdollMath.HEAD -> draw(ps, vc, light, m.head, m.hat);
                    case RagdollMath.TORSO -> draw(ps, vc, light, m.body, m.jacket);
                    case RagdollMath.ARM_L -> draw(ps, vc, light, m.leftArm, m.leftSleeve);
                    case RagdollMath.ARM_R -> draw(ps, vc, light, m.rightArm, m.rightSleeve);
                    case RagdollMath.LEG_L -> draw(ps, vc, light, m.leftLeg, m.leftPants);
                    default -> draw(ps, vc, light, m.rightLeg, m.rightPants);
                }
                ps.popPose();
            }
            buf.endBatch(rt);
        }
    }

    private static void draw(PoseStack ps, VertexConsumer vc, int light, ModelPart... parts) {
        for (ModelPart p : parts) {
            p.setPos(0f, 0f, 0f);
            p.setRotation(0f, 0f, 0f);
            p.visible = true;
            p.render(ps, vc, light, OverlayTexture.NO_OVERLAY);
            p.resetPose();
        }
    }
}
