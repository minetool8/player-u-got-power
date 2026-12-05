package dev.revive.forge;

import dev.revive.core.KnockdownRules;
import dev.revive.core.LifeState;
import dev.revive.core.ReviveConfig;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.server.ServerLifecycleHooks;

/** Decides WHEN a hit that does not kill throws the victim into a temporary ragdoll (see {@link KnockSystem}). UNVERIFIED in game. */
@Mod.EventBusSubscriber(modid = ReviveMod.MODID)
public final class KnockEvents {
    private static final KnockdownRules.BurstTracker BURSTS = new KnockdownRules.BurstTracker();

    /** Tells the victim in chat what the knockdown check saw (so we can tune it): turn off with /revive knockdebug off */
    private static void dbg(LivingEntity v, String msg) {
        if (ReviveMod.CONFIG.debugKnock && v instanceof ServerPlayer sp) sp.sendSystemMessage(Component.literal("[knock] " + msg));
    }

    private static boolean candidate(LivingEntity v) {
        UUID id = v.getUUID();
        return !v.level().isClientSide && ReviveMod.CONFIG.knockdownEnabled && ServerEvents.M.isRegistered(id)
                && ServerEvents.M.lifeState(id) == LifeState.NORMAL && !KnockSystem.isKnocked(id);
    }

    private static String typeId(DamageSource s) {
        return s.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse("?");
    }

    /** LOWEST: runs after everything else has had its say about the damage, so the final amount is known. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent e) {
        LivingEntity v = e.getEntity();
        if (!(v instanceof ServerPlayer) || !candidate(v)) return;
        float amount = e.getAmount();
        DamageSource s = e.getSource();
        Entity direct = s.getDirectEntity();
        String what = typeId(s) + (direct != null ? " via " + direct.getClass().getSimpleName() : "");
        if (v.getHealth() + v.getAbsorptionAmount() - amount <= 1.0f) { dbg(v, "hit " + what + " amount=" + amount + " -> would kill you, so you go DOWNED instead"); return; }
        KnockdownRules.Decision d = classify(v, s, amount);
        dbg(v, "hit " + what + " amount=" + String.format("%.1f", amount) + (s.is(DamageTypeTags.IS_FALL) ? " fall=" + String.format("%.1f", v.fallDistance) : "")
                + " -> " + (d == null ? "no knockdown" : "KNOCKDOWN " + d.cause()));
        if (d != null) KnockSystem.start(v, d);
    }

    /** Falls: checked on landing, independent of whatever another mod does with the damage. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onFall(LivingFallEvent e) {
        LivingEntity v = e.getEntity();
        if (!(v instanceof ServerPlayer) || !candidate(v)) return;
        double dist = e.getDistance();
        KnockdownRules.Decision d = KnockdownRules.fall(ReviveMod.CONFIG, dist, KnockSystem.RNG);
        if (d == null) { if (dist >= 4) dbg(v, "fall " + String.format("%.1f", dist) + " blocks -> needs " + ReviveMod.CONFIG.fallKnockdownBlocks + " for a ragdoll"); return; }
        double estimate = Math.max(0, Math.ceil((dist - 3.0) * e.getDamageMultiplier()));
        if (v.getHealth() + v.getAbsorptionAmount() - estimate <= 1.0) { dbg(v, "fall " + String.format("%.1f", dist) + " blocks would kill you -> DOWNED instead"); return; }
        dbg(v, "fall " + String.format("%.1f", dist) + " blocks -> KNOCKDOWN FALL");
        KnockSystem.start(v, d);
    }

    /** Anything that goes off nearby (TNT, creepers, explosive mods that use vanilla explosions): thrown away from the blast. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onExplosion(ExplosionEvent.Detonate e) {
        if (e.getLevel().isClientSide) return;
        Vec3 c = e.getExplosion().getPosition();
        for (Entity en : e.getAffectedEntities()) {
            if (!(en instanceof ServerPlayer v) || !candidate(v)) continue;
            Vec3 away = v.position().add(0, 0.9, 0).subtract(c);
            KnockdownRules.Decision d = KnockdownRules.explosionNear(ReviveMod.CONFIG, away.length(), away.x, away.y, away.z, KnockSystem.RNG);
            dbg(v, "explosion " + String.format("%.1f", away.length()) + " blocks away -> " + (d == null ? "too far" : "KNOCKDOWN EXPLOSION"));
            if (d != null) KnockSystem.start(v, d);
        }
    }

    private static KnockdownRules.Decision classify(LivingEntity v, DamageSource s, float amount) {
        ReviveConfig c = ReviveMod.CONFIG;
        if (s.is(DamageTypeTags.IS_FALL)) return KnockdownRules.fall(c, v.fallDistance, KnockSystem.RNG);

        // a big non-living thing moving fast (car, truck, motorbike ...) - measured from how far it moved this tick, so it works for any vehicle mod
        Entity direct = s.getDirectEntity(), src = s.getEntity();
        Entity mover = direct != null ? direct : (src != null ? src.getVehicle() : null);
        if (mover != null && !(mover instanceof LivingEntity) && !(mover instanceof Projectile) && !isGunEntity(mover)) {
            KnockdownRules.Decision d = KnockdownRules.vehicle(c, mover.getX() - mover.xo, mover.getY() - mover.yo, mover.getZ() - mover.zo, KnockSystem.RNG);
            if (d != null) return d;
        }
        if (isGun(s)) {
            Vec3 dir = shotDirection(v, s);
            long tick = v.level().getGameTime();
            double total = BURSTS.add(v.getUUID(), tick, amount, dir.x, dir.y, dir.z);      // shotgun pellets add up
            double[] avg = BURSTS.direction(v.getUUID());
            KnockdownRules.Decision d = KnockdownRules.gun(c, total, amount, avg[0], avg[1], avg[2], KnockSystem.RNG);
            if (d != null) BURSTS.clear(v.getUUID());
            return d;
        }
        if (s.is(DamageTypeTags.IS_EXPLOSION)) {
            Vec3 from = s.getSourcePosition();
            Vec3 away = from == null ? Vec3.ZERO : v.position().subtract(from);
            return KnockdownRules.explosion(c, amount, away.x, away.y, away.z, KnockSystem.RNG);
        }
        return null;
    }

    /** A bullet: any projectile that is not one of vanilla's (arrow, trident, fireball ...), or one with a gun-ish name. */
    private static boolean isGunEntity(Entity e) {
        String n = e.getClass().getName().toLowerCase(Locale.ROOT);
        ResourceLocation rl = ForgeRegistries.ENTITY_TYPES.getKey(e.getType());
        String r = rl == null ? "" : rl.toString();
        if (n.contains("tacz") || n.contains("bullet") || n.contains("superbwarfare") || r.startsWith("tacz:") || r.contains("bullet")) return true;
        return e instanceof Projectile && !n.startsWith("net.minecraft.");
    }

    private static boolean isGun(DamageSource s) {
        Entity d = s.getDirectEntity();
        if (d != null && isGunEntity(d)) return true;
        String id = typeId(s);
        return id.startsWith("tacz:") || id.startsWith("superbwarfare:") || id.contains("bullet") || id.contains("gun") || id.contains("shotgun");
    }

    private static Vec3 shotDirection(LivingEntity v, DamageSource s) {
        Entity d = s.getDirectEntity(), src = s.getEntity();
        if (d != null && d.getDeltaMovement().lengthSqr() > 1e-4) return d.getDeltaMovement().normalize();
        Entity from = src != null ? src : d;
        if (from != null) { Vec3 a = v.position().subtract(from.position()); if (a.lengthSqr() > 1e-4) return a.normalize(); }
        return Vec3.ZERO;
    }

    // ---- while knocked down you cannot act ----
    private static boolean down(Entity e) { return e instanceof ServerPlayer p && KnockSystem.isKnocked(p.getUUID()); }

    @SubscribeEvent public static void onRightClickItem(PlayerInteractEvent.RightClickItem e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void onEntityInteract(PlayerInteractEvent.EntityInteract e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void onAttack(AttackEntityEvent e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void onUse(LivingEntityUseItemEvent.Start e) { if (down(e.getEntity())) e.setCanceled(true); }

    @SubscribeEvent
    public static void onJump(LivingEvent.LivingJumpEvent e) {
        if (down(e.getEntity())) { Vec3 m = e.getEntity().getDeltaMovement(); e.getEntity().setDeltaMovement(m.x, Math.min(m.y, 0), m.z); }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp) dbg(sp, "knockdown active: falls of " + ReviveMod.CONFIG.fallKnockdownBlocks + "+ blocks, heavy gun hits, fast vehicles, nearby explosions (/revive knockdebug off to hide these messages)");
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer sp) KnockSystem.onLogout(sp);
    }

    @SubscribeEvent
    public static void onStop(ServerStoppingEvent e) { KnockSystem.reset(); BURSTS.clearAll(); }

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        var srv = ServerLifecycleHooks.getCurrentServer();
        if (srv != null) KnockSystem.tick(srv, srv.getTickCount());
    }
}
