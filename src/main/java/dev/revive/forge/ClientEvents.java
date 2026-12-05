package dev.revive.forge;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.Input;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import dev.revive.core.RagdollMath;
import java.util.UUID;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** UNVERIFIED client code: written from memory of Forge 1.20.1 APIs, not compiled against Forge yet. */
public final class ClientEvents {
    static final ResourceLocation ICONS = new ResourceLocation("textures/gui/icons.png");
    static final KeyMapping CARRY_KEY = new KeyMapping("key.revive.carry", InputConstants.KEY_G, "key.categories.revive");
    static final KeyMapping DRAG_KEY = new KeyMapping("key.revive.drag", InputConstants.KEY_H, "key.categories.revive");
    static final KeyMapping PING_KEY = new KeyMapping("key.revive.ping", InputConstants.KEY_Z, "key.categories.revive");
    static boolean holdSent;
    static int hbTimer;
    // head camera (position is only overridden for the duration of the frame)
    static boolean camActive;
    static double sx, sy, sz, sxo, syo, szo, sxl, syl, szl;
    static float camYaw, camPitch, camRoll;

    @Mod.EventBusSubscriber(modid = ReviveMod.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModBus {
        @SubscribeEvent public static void clientSetup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent e) {
            // Fresh Animations / any EMF resource pack: pose the puller's arms after EMF has animated the model
            if (net.minecraftforge.fml.ModList.get().isLoaded("entity_model_features")) EmfCompat.register();
        }
        @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e) { e.register(CARRY_KEY); e.register(DRAG_KEY); e.register(PING_KEY); }
        @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e) { e.registerEntityRenderer(ReviveMod.DUMMY.get(), ReviveDummyRenderer::new); }
        @SubscribeEvent public static void overlays(RegisterGuiOverlaysEvent e) {
            e.registerAbove(VanillaGuiOverlay.HOTBAR.id(), "revive_hud", ClientEvents::renderHud);
        }
    }

    @Mod.EventBusSubscriber(modid = ReviveMod.ID, value = Dist.CLIENT)
    public static final class ForgeBus {
        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent e) {
            if (e.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            Player p = mc.player;
            if (p == null || mc.level == null) { ClientState.reset(); return; }
            ClientState.localId = p.getUUID();
            ClientState.knockTick();
            if (ClientState.knockedLocal() && !ClientState.downed) { p.setPose(Pose.SWIMMING); p.setSprinting(false); }   // knocked down: lying there
            if (ClientState.downed) {
                p.setPose(Pose.SWIMMING);
                p.setSprinting(false);
                if (ClientState.carried) {
                    // free look while carried: the head can turn left/right and up/down, but not past what a neck allows
                    UUID carrier = ClientState.carrierOf(p.getUUID());
                    Player cp = carrier == null ? null : mc.level.getPlayerByUUID(carrier);
                    if (cp != null) {
                        float rel = Mth.wrapDegrees(p.getYRot() - cp.yBodyRot);
                        if (Math.abs(rel) > 80f) { p.setYRot(cp.yBodyRot + Math.signum(rel) * 80f); p.yRotO = p.getYRot(); }
                    }
                    p.setXRot(Mth.clamp(p.getXRot(), -40f, 40f));
                }
                float hf = Mth.clamp(ClientState.left / (float) ClientState.total, 0f, 1f);
                if (--hbTimer <= 0) {
                    hbTimer = 12 + (int) (40 * hf);
                    mc.level.playLocalSound(p.getX(), p.getY(), p.getZ(), SoundEvents.WARDEN_HEARTBEAT, SoundSource.PLAYERS, 0.8f, 1.0f, false);
                }
                if (ClientState.carried && mc.options.keyJump.isDown() && p.tickCount % 5 == 0)
                    ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(4, 0));
                while (CARRY_KEY.consumeClick()) { }
                while (DRAG_KEY.consumeClick()) { }
                while (PING_KEY.consumeClick()) ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(6, 0));
                return;
            }
            if (ClientState.carrying) p.setSprinting(false);
            while (PING_KEY.consumeClick()) { }
            LivingEntity t = lookedAtDowned(mc);
            if (t != null && !ClientState.carrying && mc.options.keyUse.isDown()) {
                ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(0, t.getId()));
                holdSent = true;
            } else if (holdSent) {
                ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(1, 0));
                holdSent = false;
            }
            while (CARRY_KEY.consumeClick()) {
                if (ClientState.carrying) ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(3, 0));
                else if (t != null) ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(2, t.getId()));
            }
            while (DRAG_KEY.consumeClick()) {
                if (ClientState.carrying) ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(3, 0));
                else if (t != null) ReviveNet.CH.sendToServer(new ReviveNet.ActionMsg(5, t.getId()));
            }
        }

        @SubscribeEvent
        public static void move(MovementInputUpdateEvent e) {
            Input in = e.getInput();
            if (ClientState.downed || ClientState.knockedLocal()) {
                in.leftImpulse = 0; in.forwardImpulse = 0;
                in.up = in.down = in.left = in.right = false;
                in.jumping = false; in.shiftKeyDown = false;
            } else if (ClientState.carrying) {
                in.jumping = false;
            }
        }

        @SubscribeEvent
        public static void interact(InputEvent.InteractionKeyMappingTriggered e) {
            if (ClientState.downed || ClientState.knockedLocal()) { e.setCanceled(true); e.setSwingHand(false); }
        }

        @SubscribeEvent
        public static void renderPlayer(RenderPlayerEvent.Pre e) {
            if (ClientRagdolls.has(e.getEntity().getUUID())) { e.setCanceled(true); return; } // RagdollRenderer draws it
            if (ClientState.downedSet.contains(e.getEntity().getUUID())) e.getEntity().setPose(Pose.SWIMMING);
        }

        @SubscribeEvent
        public static void levelStage(RenderLevelStageEvent e) { RagdollRenderer.render(e); }

        /** Camera sits inside the ragdoll's head: swap the player's position for this frame only, restore right after. */
        @SubscribeEvent
        public static void renderTick(TickEvent.RenderTickEvent e) {
            Minecraft mc = Minecraft.getInstance();
            Player p = mc.player;
            if (e.phase == TickEvent.Phase.START) {
                camActive = false;
                CarryRender.apply(mc, e.renderTickTime);   // carried bodies are drawn as part of their carrier, every frame
                if (p == null || (!ClientState.downed && !ClientState.knockedLocal())) return;
                double[] c;
                if (ClientRagdolls.isPg(p.getUUID())) {
                    c = PgBridge.headCamera(mc.level.entitiesForRendering(), p.getUUID(), e.renderTickTime, p.position().add(0, 0.3, 0));
                    if (c == null) return;
                } else {
                    float[] pos = ClientRagdolls.current(p.getUUID());
                    if (pos == null) return;
                    c = RagdollMath.camera(pos);
                }
                sx = p.getX(); sy = p.getY(); sz = p.getZ();
                sxo = p.xo; syo = p.yo; szo = p.zo; sxl = p.xOld; syl = p.yOld; szl = p.zOld;
                double ey = c[1] - p.getEyeHeight();
                p.setPosRaw(c[0], ey, c[2]);
                p.xo = p.xOld = c[0]; p.yo = p.yOld = ey; p.zo = p.zOld = c[2];
                camYaw = (float) c[3]; camPitch = (float) c[4]; camRoll = (float) c[5];
                if (ClientState.carried && ClientRagdolls.isPg(p.getUUID())) {
                    // carried: the camera sits in the head but looks where the player looks (their own mouse look, not the ragdoll)
                    camYaw = Mth.rotLerp(e.renderTickTime, p.yRotO, p.getYRot());
                    camPitch = Mth.lerp(e.renderTickTime, p.xRotO, p.getXRot());
                    camRoll = 0f;
                }
                camActive = true;
            } else if (camActive && p != null) {
                p.setPosRaw(sx, sy, sz);
                p.xo = sxo; p.yo = syo; p.zo = szo; p.xOld = sxl; p.yOld = syl; p.zOld = szl;
                camActive = false;
            }
        }

        @SubscribeEvent
        public static void cameraAngles(ViewportEvent.ComputeCameraAngles e) {
            if (camActive) { e.setYaw(camYaw); e.setPitch(camPitch); e.setRoll(camRoll); }
        }

        @SubscribeEvent
        public static void hand(RenderHandEvent e) { if (ClientState.downed || ClientState.knockedLocal()) e.setCanceled(true); }

        @SubscribeEvent
        public static void logout(ClientPlayerNetworkEvent.LoggingOut e) { ClientState.reset(); }
    }

    /** The downed body the player is aiming at: forgiving, centred on where the ragdoll really is (see ClientTarget). */
    static LivingEntity lookedAtDowned(Minecraft mc) { return ClientTarget.pick(mc); }

    static void renderHud(ForgeGui gui, GuiGraphics g, float pt, int w, int h) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null) return;
        var font = mc.font;
        if (ClientState.knockedLocal() && !ClientState.downed) {                // knocked down: a thin "getting up" bar
            float f = ClientState.knockFraction();
            int bw = 120, bx = w / 2 - bw / 2, by = h - 70;
            g.drawCenteredString(font, "Getting up...", w / 2, by - 12, 0xFFFFFF);
            g.fill(bx - 1, by - 1, bx + bw + 1, by + 5, 0xA0000000);
            g.fill(bx, by, bx + (int) (bw * f), by + 4, 0xFFFFFFFF);
        }
        if (ClientState.downed) {
            float frac = Mth.clamp(ClientState.left / (float) ClientState.total, 0f, 1f);
            int a = (int) (50 + 110 * (1f - frac));
            g.fill(0, 0, w, h, (a << 24) | 0x500000);               // red vignette-ish tint, darker as time runs out
            drawHeart(g, w / 2, h - 135, 6, frac);
            int s = Math.max(0, ClientState.left / 20);
            g.drawCenteredString(font, String.format("%d:%02d", s / 60, s % 60), w / 2, h - 72, frac > 0.3f ? 0xFFFFFF : 0xFF5555);
            g.drawCenteredString(font, "YOU ARE DOWNED", w / 2, h / 2 - 60, 0xFF5555);
            if (ClientState.carried) g.drawCenteredString(font, "Being carried - press Jump to get off", w / 2, h / 2 - 46, 0xFFFFFF);
            else if (ClientState.progress > 0f) {
                g.drawCenteredString(font, "Being revived...", w / 2, h / 2 - 46, 0x55FF55);
                bar(g, w, h, ClientState.progress);
            } else g.drawCenteredString(font, "Wait for a teammate", w / 2, h / 2 - 46, 0xAAAAAA);
            return;
        }
        if (ClientState.reviving) { g.drawCenteredString(font, "Reviving - keep holding Right-Click", w / 2, h / 2 + 10, 0x55FF55); bar(g, w, h, ClientState.progress); }
        else if (ClientState.carrying) g.drawCenteredString(font, "Carrying - press G or H to put down", w / 2, h / 2 + 10, 0xFFFFFF);
        else if (lookedAtDowned(mc) != null) g.drawCenteredString(font, "Hold Right-Click: Revive   G: Shoulder carry   H: Drag", w / 2, h / 2 + 10, 0xFFFFFF);
    }

    static void bar(GuiGraphics g, int w, int h, float p) {
        g.fill(w / 2 - 50, h / 2 + 24, w / 2 + 50, h / 2 + 30, 0xAA000000);
        g.fill(w / 2 - 50, h / 2 + 24, w / 2 - 50 + (int) (100 * Mth.clamp(p, 0f, 1f)), h / 2 + 30, 0xFF55FF55);
    }

    /** Big heart: dark base, red fills from the bottom up as a fraction of remaining time. */
    static void drawHeart(GuiGraphics g, int cx, int top, int scale, float frac) {
        int size = 9 * scale, x = cx - size / 2;
        PoseStack ps = g.pose();
        ps.pushPose(); ps.translate(x, top, 0); ps.scale(scale, scale, 1f);
        g.blit(ICONS, 0, 0, 16, 0, 9, 9);
        RenderSystem.setShaderColor(0.08f, 0.08f, 0.08f, 1f);
        g.blit(ICONS, 0, 0, 52, 0, 9, 9);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        ps.popPose();
        int fill = Math.round(size * frac);
        g.enableScissor(x, top + size - fill, x + size, top + size);
        ps.pushPose(); ps.translate(x, top, 0); ps.scale(scale, scale, 1f);
        g.blit(ICONS, 0, 0, 52, 0, 9, 9);
        ps.popPose();
        g.disableScissor();
    }
}
