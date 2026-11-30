package dev.revive.forge;

import com.mojang.brigadier.CommandDispatcher;
import dev.revive.core.*;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.server.ServerLifecycleHooks;

/** UNVERIFIED: written from memory of Forge 1.20.1 (official mappings), not compiled against Forge yet. */
@Mod.EventBusSubscriber(modid = ReviveMod.ID)
public final class ServerEvents {
    static final ReviveManager M = ReviveMod.MANAGER;
    static final UUID SPEED_ID = UUID.fromString("5a6f1c1e-3b8d-4a52-9f0e-7d0c2b6c1e01");
    static final Map<UUID, Integer> holdSeen = new HashMap<>();
    static final Map<UUID, Integer> lastPenalty = new HashMap<>();
    static final Set<UUID> syncing = new HashSet<>();
    static final Set<UUID> dragging = new HashSet<>();
    static Set<UUID> lastDowned = new HashSet<>();
    static final Random RNG = new Random();

    private static boolean downed(Entity e) { return e instanceof Player p && M.isDowned(p.getUUID()); }
    private static void bar(ServerPlayer p, String s) { p.displayClientMessage(Component.literal(s), true); }

    // ---------------- down / death ----------------
    private static boolean tracked(LivingEntity le) { return le instanceof ServerPlayer || le instanceof ReviveDummy; }

    static Entity find(MinecraftServer srv, UUID id) {
        ServerPlayer sp = srv.getPlayerList().getPlayer(id);
        if (sp != null) return sp;
        for (ServerLevel l : srv.getAllLevels()) { Entity e = l.getEntity(id); if (e != null) return e; }
        return null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent e) {
        LivingEntity le = e.getEntity();
        if (!tracked(le)) return;
        UUID id = le.getUUID();
        M.register(id);
        boolean bypass = e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY); // void, /kill
        if (!bypass && M.lifeState(id) == LifeState.NORMAL && M.down(id)) {
            e.setCanceled(true);
            le.setHealth(2.0F);
            le.setSprinting(false);
            le.stopUsingItem();
            le.stopRiding();
            if (le instanceof ServerPlayer p) bar(p, "You are DOWNED - wait for a teammate to revive you");
            return;
        }
        if (M.lifeState(id) == LifeState.DOWNED) M.kill(id);
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent e) {
        if (e.getEntity() instanceof ReviveDummy d && !e.getLevel().isClientSide) M.forget(d.getUUID());
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onAttack(LivingAttackEvent e) {
        LivingEntity le = e.getEntity();
        if (!tracked(le) || !M.isDowned(le.getUUID())) return;
        DamageSource s = e.getSource();
        if (s.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return; // let void/kill finish them
        if (s.getEntity() instanceof Mob) { // zombies etc. chew the timer down
            int now = le.tickCount;
            if (now - lastPenalty.getOrDefault(le.getUUID(), -100) >= 10) {
                lastPenalty.put(le.getUUID(), now);
                M.applyAttack(le.getUUID(), ReviveMod.CONFIG.zombieHitPenaltyTicks());
            }
        }
        e.setCanceled(true); // downed actors take no direct damage; only the timer matters
    }

    @SubscribeEvent
    public static void onHurt(LivingHurtEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        UUID id = p.getUUID();
        if (M.lifeState(id) != LifeState.NORMAL) return;
        M.notifyHit(id); // being hit interrupts a revive in progress
        applyHitLocation(p, e);
    }

    /** Projectiles use the real impact height/side; other damage uses weighted random zones. */
    private static void applyHitLocation(ServerPlayer p, LivingHurtEvent e) {
        InjuryState inj = M.injury(p.getUUID());
        float dmg = e.getAmount();
        DamageSource s = e.getSource();
        if (inj == null || dmg <= 0f) return;
        float h; float lateral;
        Entity direct = s.getDirectEntity();
        if (direct instanceof Projectile pr) {
            h = (float) ((pr.getY() - p.getY()) / Math.max(0.1, p.getBbHeight()));
            double yaw = Math.toRadians(p.getYRot());
            Vec3 off = pr.position().subtract(p.position());
            lateral = (float) Math.max(-1, Math.min(1, (off.x * -Math.cos(yaw) + off.z * -Math.sin(yaw)) / 0.3));
        } else if (s.is(DamageTypeTags.IS_FALL)) {
            h = 0.2f; lateral = RNG.nextBoolean() ? -0.5f : 0.5f;
        } else if (s.is(DamageTypeTags.IS_EXPLOSION)) {
            h = 0.6f; lateral = 0f;
        } else {
            float r = RNG.nextFloat();
            h = r < 0.12f ? 0.9f : r < 0.75f ? 0.6f : 0.2f;
            lateral = RNG.nextFloat() * 2f - 1f;
        }
        float part = Math.min(1f, dmg / 20f);
        if (h > 0.8f) {
            inj.damage(BodyPart.HEAD, part);
            inj.damageFace(lateral, part);
            e.setAmount(dmg * (float) ReviveMod.headshotMultiplier);
        } else if (h > 0.45f) {
            if (Math.abs(lateral) > 0.75f) inj.damage(lateral < 0 ? BodyPart.ARM_LEFT : BodyPart.ARM_RIGHT, part);
            else inj.damage(BodyPart.TORSO, part);
        } else {
            inj.damage(lateral < 0 ? BodyPart.LEG_LEFT : BodyPart.LEG_RIGHT, part);
        }
    }

    // ---------------- block downed actions ----------------
    @SubscribeEvent public static void noAttack(AttackEntityEvent e) { if (downed(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void noUse(PlayerInteractEvent.RightClickItem e) { if (downed(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void noBlock(PlayerInteractEvent.RightClickBlock e) { if (downed(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void noLeft(PlayerInteractEvent.LeftClickBlock e) { if (downed(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void noEntityUse(PlayerInteractEvent.EntityInteract e) { if (downed(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void noBreak(BlockEvent.BreakEvent e) { if (downed(e.getPlayer())) e.setCanceled(true); }
    @SubscribeEvent public static void noToss(ItemTossEvent e) { if (downed(e.getPlayer())) { e.setCanceled(true); } }
    @SubscribeEvent public static void noPickup(EntityItemPickupEvent e) { if (downed(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void noItemUse(LivingEntityUseItemEvent.Start e) { if (downed(e.getEntity())) e.setCanceled(true); }

    // ---------------- lifecycle ----------------
    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        M.register(p.getUUID());
        M.setOnline(p.getUUID(), true);
        if (M.lifeState(p.getUUID()) == LifeState.DEAD) M.respawn(p.getUUID());
        ReviveNet.CH.send(PacketDistributor.PLAYER.with(() -> p), new ReviveNet.DownedSetMsg(M.downedIds()));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        M.setOnline(e.getEntity().getUUID(), false);
        holdSeen.remove(e.getEntity().getUUID());
        syncing.remove(e.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        M.invalidate(e.getEntity().getUUID(), "dimension change");
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) {
        UUID id = e.getEntity().getUUID();
        M.respawn(id);
        holdSeen.remove(id);
    }

    @SubscribeEvent
    public static void onStopped(ServerStoppedEvent e) {
        M.reset(); holdSeen.clear(); lastPenalty.clear(); syncing.clear(); lastDowned = new HashSet<>();
    }

    // ---------------- per-player tick: keep the downed pose ----------------
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.side.isClient()) return;
        if (M.isDowned(e.player.getUUID())) {
            e.player.setPose(Pose.SWIMMING);
            e.player.setSprinting(false);
        }
    }

    // ---------------- main server tick ----------------
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        MinecraftServer srv = ServerLifecycleHooks.getCurrentServer();
        if (srv == null) return;
        int now = srv.getTickCount();
        M.tick();

        for (ServerPlayer p : srv.getPlayerList().getPlayers()) {
            UUID id = p.getUUID();
            // revive hold
            UUID tid = M.reviving(id);
            if (tid != null) {
                Entity te = find(srv, tid);
                boolean holding = now - holdSeen.getOrDefault(id, -100) <= 3;
                M.updateRevive(id, holding, te == null ? 99 : p.distanceTo(te));
            }
            // carried actor follows: shoulder = draped across carrier's shoulders, drag = lying behind on the ground
            UUID cid = M.carrying(id);
            if (cid != null) {
                Entity ce = find(srv, cid);
                if (ce != null) {
                    double yaw = Math.toRadians(p.getYRot());
                    Vec3 back = new Vec3(Math.sin(yaw), 0, -Math.cos(yaw));
                    Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
                    Vec3 pos = dragging.contains(id)
                            ? p.position().add(back.scale(1.4))
                            : p.position().add(back.scale(0.9)).add(right.scale(0.25)).add(0, 1.35, 0);
                    ce.fallDistance = 0;
                    if (ce instanceof ServerPlayer cp) {
                        if (cp.position().distanceToSqr(pos) > 0.01) cp.connection.teleport(pos.x, pos.y, pos.z, p.getYRot(), 0f);
                    } else {
                        ce.setNoGravity(true);
                        ce.moveTo(pos.x, pos.y, pos.z, p.getYRot(), 0f);
                        ce.setDeltaMovement(Vec3.ZERO);
                        if (ce instanceof LivingEntity l) { l.setYBodyRot(p.getYRot()); l.setYHeadRot(p.getYRot()); }
                    }
                }
            }
            // speed modifier from injuries / carrying / downed
            if (now % 5 == 0) updateSpeed(p);
        }

        for (ReviveEvent ev : M.drainEvents()) handle(srv, ev);

        // sync personal state
        for (ServerPlayer p : srv.getPlayerList().getPlayers()) {
            UUID id = p.getUUID();
            UUID target = M.reviving(id);
            boolean relevant = M.isDowned(id) || target != null || M.isCarrying(id) || M.isRecovering(id);
            if (relevant) {
                ReviveNet.StateMsg m = new ReviveNet.StateMsg();
                m.downed = M.isDowned(id); m.carried = M.isCarried(id); m.carrying = M.isCarrying(id);
                m.reviving = target != null; m.recovering = M.isRecovering(id);
                m.left = M.downedTicksLeft(id); m.total = ReviveMod.CONFIG.downedTicks();
                m.progress = target != null ? M.reviveProgress(target) : M.reviveProgress(id);
                ReviveNet.CH.send(PacketDistributor.PLAYER.with(() -> p), m);
                syncing.add(id);
            } else if (syncing.remove(id)) {
                ReviveNet.CH.send(PacketDistributor.PLAYER.with(() -> p), new ReviveNet.StateMsg());
            }
        }
        // broadcast who is downed
        Set<UUID> cur = M.downedIds();
        if (!cur.equals(lastDowned)) {
            lastDowned = new HashSet<>(cur);
            ReviveNet.CH.send(PacketDistributor.ALL.noArg(), new ReviveNet.DownedSetMsg(cur));
        }
    }

    private static void handle(MinecraftServer srv, ReviveEvent ev) {
        Entity ent = find(srv, ev.subject());
        ServerPlayer sp = ent instanceof ServerPlayer x ? x : null;
        switch (ev.type()) {
            case DIED -> { if (ent instanceof LivingEntity le && le.isAlive()) le.kill(); }
            case REVIVED -> {
                if (!(ent instanceof LivingEntity le)) return;
                le.setHealth((float) Math.max(1.0, le.getMaxHealth() * ReviveMod.CONFIG.reviveHealthFraction));
                if (sp != null) {
                    sp.setPose(Pose.STANDING);
                    sp.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, ReviveMod.CONFIG.recoveryTicks(), 1, false, false));
                    bar(sp, "You were revived");
                }
            }
            case REVIVE_CANCELLED -> { if (sp != null) bar(sp, "Revive cancelled: " + ev.detail()); }
            case CARRY_STARTED -> { if (sp != null) bar(sp, "Carrying - G / H to put down"); }
            case CARRY_ENDED -> {
                dragging.remove(ev.subject());
                Entity carried = ev.other() == null ? null : find(srv, ev.other());
                if (carried != null && !(carried instanceof ServerPlayer)) carried.setNoGravity(false);
                if (sp != null) bar(sp, "You put them down");
            }
            default -> { }
        }
    }

    private static void updateSpeed(ServerPlayer p) {
        AttributeInstance a = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (a == null) return;
        double mod = Math.max(-1.0, M.speedMultiplier(p.getUUID()) - 1.0);
        AttributeModifier old = a.getModifier(SPEED_ID);
        if (old != null && Math.abs(old.getAmount() - mod) < 1e-6) return;
        if (old != null) a.removeModifier(SPEED_ID);
        if (Math.abs(mod) > 1e-6) a.addTransientModifier(new AttributeModifier(SPEED_ID, "revive_speed", mod, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    // ---------------- test commands (no permission needed in this test build) ----------------
    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        CommandDispatcher<CommandSourceStack> dispatcher = e.getDispatcher();
        dispatcher.register(Commands.literal("revive")
            .then(Commands.literal("down").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.register(p.getUUID());
                if (M.down(p.getUUID())) { p.setHealth(2.0F); bar(p, "You are DOWNED (debug)"); }
                return 1; }))
            .then(Commands.literal("up").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.cure(p.getUUID()); return 1; }))
            .then(Commands.literal("injure").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.register(p.getUUID());
                InjuryState i = M.injury(p.getUUID());
                i.damage(BodyPart.LEG_LEFT, 0.7f); i.damage(BodyPart.LEG_RIGHT, 0.5f);
                c.getSource().sendSuccess(() -> Component.literal("Legs injured: you should be slower"), false);
                return 1; }))
            .then(Commands.literal("heal").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                InjuryState i = M.injury(p.getUUID()); if (i != null) i.clear(); return 1; }))
            .then(Commands.literal("dummy")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    ServerLevel lvl = p.serverLevel();
                    ReviveDummy d = ReviveMod.DUMMY.get().create(lvl);
                    if (d == null) return 0;
                    Vec3 pos = p.position().add(p.getLookAngle().multiply(2, 0, 2));
                    d.moveTo(pos.x, pos.y, pos.z, p.getYRot() + 180f, 0f);
                    d.setCustomName(Component.literal("Test Dummy"));
                    d.setCustomNameVisible(true);
                    lvl.addFreshEntity(d);
                    M.register(d.getUUID());
                    M.down(d.getUUID());
                    d.setHealth(2.0F);
                    c.getSource().sendSuccess(() -> Component.literal("Spawned a downed dummy. Hold Right-Click to revive, G = shoulder carry, H = drag"), false);
                    return 1; })
                .then(Commands.literal("clear").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    int n = 0;
                    for (ReviveDummy d : p.serverLevel().getEntities(ReviveMod.DUMMY.get(), x -> true)) { d.discard(); n++; }
                    int cnt = n;
                    c.getSource().sendSuccess(() -> Component.literal("Removed " + cnt + " dummies"), false);
                    return 1; })))
            .then(Commands.literal("status").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                String s = "state=" + M.lifeState(p.getUUID()) + " left=" + M.downedTicksLeft(p.getUUID()) / 20 + "s speed=" + M.speedMultiplier(p.getUUID());
                c.getSource().sendSuccess(() -> Component.literal(s), false);
                return 1; })));
    }
}
