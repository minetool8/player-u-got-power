package dev.revive.forge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

/** Steve-skinned humanoid that lies flat while downed. UNVERIFIED. */
public class ReviveDummyRenderer extends HumanoidMobRenderer<ReviveDummy, HumanoidModel<ReviveDummy>> {
    private static final ResourceLocation TEX = new ResourceLocation("textures/entity/player/wide/steve.png");

    public ReviveDummyRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5f);
    }

    @Override
    public void render(ReviveDummy e, float yaw, float pt, PoseStack ps, net.minecraft.client.renderer.MultiBufferSource buf, int light) {
        if (ClientRagdolls.has(e.getUUID())) return; // drawn by RagdollRenderer instead
        super.render(e, yaw, pt, ps, buf, light);
    }

    @Override public ResourceLocation getTextureLocation(ReviveDummy e) { return TEX; }

    @Override
    protected void setupRotations(ReviveDummy e, PoseStack ps, float bob, float yBodyRot, float pt) {
        super.setupRotations(e, ps, bob, yBodyRot, pt);
        if (ClientState.downedSet.contains(e.getUUID())) {
            ps.mulPose(Axis.XP.rotationDegrees(-90f));
            ps.translate(0f, -1.0f, 0.3f);
        }
    }
}
