package dev.revive.forge;

import dev.revive.core.LifeState;
import dev.revive.core.ReviveConfig;
import dev.revive.core.ReviveEvent;
import dev.revive.core.ReviveManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * PHASE 1 GLUE - UNVERIFIED: written against Forge 1.20.1 (47.x) API from memory, NOT yet compiled
 * against Forge (Forge maven was unreachable in the authoring sandbox). Expect small signature fixes.
 *
 * Intercepts lethal damage on players, enters the DOWNED state instead, and drives the server tick.
 * Ragdoll, HUD heart, input handling and networking come in later phases.
 */
@Mod("revive")
public final class ReviveMod {
    public static final ReviveConfig CONFIG = new ReviveConfig();
    public static final ReviveManager MANAGER = new ReviveManager(CONFIG);

    public ReviveMod() {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        MANAGER.register(e.getEntity().getUUID());
        MANAGER.setOnline(e.getEntity().getUUID(), true);
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        MANAGER.setOnline(e.getEntity().getUUID(), false);
    }

    @SubscribeEvent
    public void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        MANAGER.invalidate(e.getEntity().getUUID(), "dimension change");
    }

    @SubscribeEvent
    public void onDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        if (MANAGER.lifeState(p.getUUID()) == LifeState.NORMAL && MANAGER.down(p.getUUID())) {
            e.setCanceled(true);
            p.setHealth(1.0F);
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        MANAGER.tick();
        for (ReviveEvent ev : MANAGER.drainEvents()) {
            // Phase 2+: sync to clients, play animations, kill the real player on DIED, etc.
        }
    }
}
