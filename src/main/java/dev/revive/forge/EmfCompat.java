package dev.revive.forge;

import com.mojang.logging.LogUtils;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import traben.entity_model_features.EMFAnimationApi;
import traben.entity_model_features.models.parts.EMFModelPartVanilla;

/**
 * Entity Model Features (Fresh Animations) compatibility. ONLY loaded when EMF is installed (see ClientEvents.ModBus.clientSetup).
 * EMF's own animation hook runs after every EMF animation pass, which is the supported moment to adjust parts without the
 * resource pack's animation overwriting us.
 */
final class EmfCompat {
    private EmfCompat() { }

    static void register() {
        try {
            EMFAnimationApi.registerAnimationHook(new EMFAnimationApi.EMFAnimationHook() {
                @Override
                public void onAnimationEnd(EMFAnimationApi.EMFAnimationHook.AnimationContext ctx, boolean paused) {
                    if (ClientState.links.isEmpty() && !PullAnim.active()) return;
                    Object entity = ctx.activeState().emfEntity();
                    Map<String, EMFModelPartVanilla> parts = ctx.animatingModelRoot().getAllVanillaPartsByNameEMF();
                    PullAnim.apply(entity, parts);
                    CarryRender.onCarrierAnimated(entity, parts);
                }
            });
            LogUtils.getLogger().info("[revive] EMF animation hook registered (pulling arms work with Fresh Animations)");
        } catch (Throwable t) {
            LogUtils.getLogger().warn("[revive] could not register the EMF animation hook: {}", t.toString());
        }
    }
}
