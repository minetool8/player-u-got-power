package dev.revive.forge;

import com.mojang.brigadier.CommandDispatcher;
import dev.revive.core.*;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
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
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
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
    static List<ReviveNet.PullSetMsg.Entry> lastPull = new ArrayList<>();
    static final Random RNG = new Random();
    static final Map<UUID, Ragdoll> RAGDOLLS = new HashMap<>();
    static final Map<UUID, Vec3> lastTp = new HashMap<>();
    static final Map<UUID, Integer> lastPing = new HashMap<>();
    static final org.slf4j.Logger LOG = LogUtils.getLogger();

    private static boolean downed(Entity e) { return e instanceof Player p && M.isDowned(p.getUUID()); }
    private static void bar(ServerPlayer p, String s) { p.displayClientMessage(Component.literal(s), true); }

    // ---------------- down / death ----------------
    private static boolean tracked(LivingEntity le) { return le instanceof ServerPlayer || le instanceof ReviveDummy || le.getTags().contains("revive_dummy"); }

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
            startRagdoll(le, e.getSource());
            return;
        }
        if (M.lifeState(id) == LifeState.DOWNED) M.kill(id);
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent e) {
        if (!e.getLevel().isClientSide && (e.getEntity() instanceof ReviveDummy || e.getEntity().getTags().contains("revive_dummy"))) M.forget(e.getEntity().getUUID());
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
        PgBridge.syncInjuries(p, inj); // show the wound on the real voxel body (and so on the ragdoll)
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
        ReviveNet.CH.send(PacketDistributor.PLAYER.with(() -> p), new ReviveNet.PullSetMsg(lastPull));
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
        M.reset(); RAGDOLLS.clear(); PgDowned.CORPSE.clear(); lastTp.clear(); lastPing.clear(); holdSeen.clear(); lastPenalty.clear(); syncing.clear(); lastDowned = new HashSet<>(); lastPull = new ArrayList<>();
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
                M.updateRevive(id, holding, te == null ? 99 : reach(p, te));
            }
            // speed modifier from injuries / carrying / downed
            if (now % 5 == 0) updateSpeed(p);
        }

        for (ReviveEvent ev : M.drainEvents()) handle(srv, ev);
        tickRagdolls(srv, now);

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
        // broadcast who is pulling someone by the wrists (clients animate their arms)
        List<ReviveNet.PullSetMsg.Entry> pull = new ArrayList<>();
        for (UUID did : M.downedIds()) {
            UUID cid = M.carriedBy(did);
            if (cid != null) pull.add(new ReviveNet.PullSetMsg.Entry(cid, did, dragging.contains(cid) ? 0 : 1));
        }
        if (!pull.equals(lastPull)) {
            lastPull = new ArrayList<>(pull);
            ReviveNet.CH.send(PacketDistributor.ALL.noArg(), new ReviveNet.PullSetMsg(pull));
        }
    }

    private static void handle(MinecraftServer srv, ReviveEvent ev) {
        Entity ent = find(srv, ev.subject());
        ServerPlayer sp = ent instanceof ServerPlayer x ? x : null;
        switch (ev.type()) {
            case DIED -> {
                PgDowned.beforeDeath(srv, ev.subject()); // drop our downed ragdoll so Pixel Gore's own death corpse is the only one
                if (ent instanceof LivingEntity le && le.isAlive()) le.kill();
            }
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

    private static void msg(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Component.literal(text), false);
    }

    // ---------------- ragdoll (server-authoritative; clients only draw it) ----------------
    /** Distance used for revive / carry / drag range checks: from the player's eyes to the middle of the body, minus the body's radius.
     *  (The real entity follows the ragdoll, so this is always measured to where the body actually lies.) */
    static double reach(ServerPlayer p, Entity body) {
        return Math.max(0.0, p.getEyePosition().distanceTo(body.position().add(0, 0.3, 0)) - 1.0);
    }

    static void startRagdoll(LivingEntity le, DamageSource src) {
        UUID id = le.getUUID();
        if (PgDowned.start(le, src)) return; // real Pixel Gore ragdoll (with the body's injuries); falls back to the built-in one below
        Vec3 v = le.getDeltaMovement();
        Ragdoll r = new Ragdoll(le.getX(), le.getY(), le.getZ(), le.getYRot(), v.x, v.y, v.z);
        double ix = (RNG.nextDouble() - 0.5) * 0.06, iy = 0.04, iz = (RNG.nextDouble() - 0.5) * 0.06;
        if (src != null) {
            Vec3 from = src.getSourcePosition();
            if (from == null && src.getEntity() != null) from = src.getEntity().position();
            if (from != null) {
                Vec3 d = le.position().subtract(from);
                d = new Vec3(d.x, 0, d.z);
                if (d.lengthSqr() > 1e-4) { d = d.normalize().scale(0.35); ix += d.x; iz += d.z; iy += 0.22; }
            }
        }
        r.impulse(ix, iy, iz);
        RAGDOLLS.put(id, r);
        le.setNoGravity(true);
        sendRagdoll(le, r, false);
    }

    private static void sendRagdoll(Entity ent, Ragdoll r, boolean remove) {
        float[] f = new float[Ragdoll.COUNT * 3];
        r.toFloats(f);
        ReviveNet.RagdollMsg m = new ReviveNet.RagdollMsg(ent.getUUID(), remove, f);
        if (ent instanceof ServerPlayer) ReviveNet.CH.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> ent), m);
        else ReviveNet.CH.send(PacketDistributor.TRACKING_ENTITY.with(() -> ent), m);
    }

    /** Shoulder carry: pelvis behind / neck in front of the carrier's shoulders (limbs dangle). Drag: wrists held behind the carrier. */
    private static void pinTo(Ragdoll r, Entity c, boolean drag) {
        double yaw = Math.toRadians(c.getYRot());
        double fx = -Math.sin(yaw), fz = Math.cos(yaw), lx = Math.cos(yaw), lz = Math.sin(yaw);
        double bx = c.getX(), by = c.getY(), bz = c.getZ();
        if (!drag) {
            r.setPin(Ragdoll.P, bx - fx * 0.2, by + 1.45, bz - fz * 0.2);
            r.setPin(Ragdoll.N, bx + fx * 0.5, by + 1.38, bz + fz * 0.5);
        } else {
            double hx = bx - fx * 0.4, hz = bz - fz * 0.4;
            r.setPin(Ragdoll.AL, hx + lx * 0.25, by + 0.9, hz + lz * 0.25);
            r.setPin(Ragdoll.AR, hx - lx * 0.25, by + 0.9, hz - lz * 0.25);
        }
    }

    private static void tickRagdolls(MinecraftServer srv, int now) {
        PgDowned.tick(srv, now);
        for (Iterator<Map.Entry<UUID, Ragdoll>> it = RAGDOLLS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Ragdoll> en = it.next();
            UUID id = en.getKey();
            Ragdoll r = en.getValue();
            Entity ent = find(srv, id);
            boolean downed = M.isDowned(id);
            if (!downed || (ent != null && !ent.isAlive())) {
                finishRagdoll(ent, r, id, M.lifeState(id) == LifeState.NORMAL);
                it.remove();
                continue;
            }
            if (ent == null) continue; // offline player: keep the pose, resume on login
            r.clearPins();
            UUID cid = M.carriedBy(id);
            if (cid != null) { Entity c = find(srv, cid); if (c != null) pinTo(r, c, dragging.contains(cid)); }
            r.step(new LevelWorld(ent.level()));
            boolean player = ent instanceof ServerPlayer;
            double px = r.get(Ragdoll.P, 0), py = r.get(Ragdoll.P, 1), pz = r.get(Ragdoll.P, 2);
            ent.setPos(px, py - (player ? 0.3 : 0.5), pz);
            ent.setDeltaMovement(Vec3.ZERO);
            ent.fallDistance = 0;
            ent.setNoGravity(true);
            if (ent instanceof ServerPlayer sp && now % 10 == 0) { // keep the client's own entity roughly in sync
                Vec3 last = lastTp.get(id);
                if (last == null || last.distanceToSqr(px, py, pz) > 0.36) {
                    sp.connection.teleport(ent.getX(), ent.getY(), ent.getZ(), sp.getYRot(), sp.getXRot());
                    lastTp.put(id, new Vec3(px, py, pz));
                }
            }
            if (now % 2 == 0) sendRagdoll(ent, r, false);
        }
    }

    private static void finishRagdoll(Entity ent, Ragdoll r, UUID id, boolean stand) {
        lastTp.remove(id);
        if (ent == null) return;
        ent.setNoGravity(false);
        if (stand && ent.isAlive()) {
            if (ent instanceof ArmorStand a) a.setInvisible(false);
            ent.setPos(r.get(Ragdoll.P, 0), r.lowestY() + 0.02, r.get(Ragdoll.P, 2));
            ent.setDeltaMovement(Vec3.ZERO);
            if (ent instanceof ServerPlayer sp) sp.connection.teleport(ent.getX(), ent.getY(), ent.getZ(), sp.getYRot(), sp.getXRot());
        }
        sendRagdoll(ent, r, true);
    }

    static void ping(ServerPlayer p) {
        UUID id = p.getUUID();
        if (!M.isDowned(id)) return;
        int now = p.getServer().getTickCount();
        if (now - lastPing.getOrDefault(id, -1000) < 100) return;
        lastPing.put(id, now);
        Component m = Component.literal("[Revive] " + p.getName().getString() + " is DOWN at " + (int) p.getX() + ", " + (int) p.getY() + ", " + (int) p.getZ());
        for (ServerPlayer o : p.getServer().getPlayerList().getPlayers()) o.sendSystemMessage(m);
    }

    /** Spawn a test dummy; returns null if something cancelled it joining the world. */
    private static LivingEntity trySpawn(ServerLevel lvl, Vec3 pos, float yaw, boolean custom) {
        LivingEntity e;
        if (custom) {
            ReviveDummy d = ReviveMod.DUMMY.get().create(lvl);
            if (d == null) return null;
            d.moveTo(pos.x, pos.y, pos.z, yaw + 180f, 0f);
            d.finalizeSpawn(lvl, lvl.getCurrentDifficultyAt(d.blockPosition()), MobSpawnType.COMMAND, null, null);
            d.setGlowingTag(true);
            e = d;
        } else {
            ArmorStand a = EntityType.ARMOR_STAND.create(lvl);
            if (a == null) return null;
            a.moveTo(pos.x, pos.y, pos.z, yaw + 180f, 0f);
            // ArmorStand#setSmall is private in 1.20.1, so set the "Small" flag through its NBT instead
            CompoundTag small = new CompoundTag();
            a.saveWithoutId(small);
            small.putBoolean("Small", true);
            a.load(small);
            a.setInvisible(true); // the ragdoll draws the body
            e = a;
        }
        e.setCustomName(Component.literal("Test Dummy"));
        e.setCustomNameVisible(true);
        e.addTag("revive_dummy");
        lvl.addFreshEntityWithPassengers(e);
        boolean present = lvl.getEntity(e.getUUID()) != null;
        LOG.info("[revive] dummy spawn custom={} present={} type={}", custom, present, e.getType());
        if (!present) { e.discard(); return null; }
        return e;
    }

    // ---------------- test commands (no permission needed in this test build) ----------------
    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        CommandDispatcher<CommandSourceStack> d = e.getDispatcher();
        d.register(Commands.literal("revive")
            .then(Commands.literal("down").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.register(p.getUUID());
                if (M.down(p.getUUID())) { p.setHealth(2.0F); bar(p, "You are DOWNED (debug)"); startRagdoll(p, null); }
                return 1; }))
            .then(Commands.literal("up").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.cure(p.getUUID()); return 1; }))
            .then(Commands.literal("injure").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.register(p.getUUID());
                InjuryState i = M.injury(p.getUUID());
                i.damage(BodyPart.LEG_LEFT, 0.7f); i.damage(BodyPart.LEG_RIGHT, 0.5f);
                i.damageFace(-1f, 0.6f); i.sever(BodyPart.HAND_RIGHT);
                PgBridge.syncInjuries(p, i);
                c.getSource().sendSuccess(() -> Component.literal("Legs injured: you should be slower"), false);
                return 1; }))
            .then(Commands.literal("heal").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                InjuryState i = M.injury(p.getUUID()); if (i != null) i.clear(); return 1; }))
            .then(Commands.literal("dummy")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    ServerLevel lvl = p.serverLevel();
                    Vec3 look = p.getLookAngle();
                    Vec3 pos = p.position().add(look.x * 2.5, 0, look.z * 2.5);
                    String kind = "custom dummy";
                    LivingEntity dm = trySpawn(lvl, pos, p.getYRot(), true);
                    if (dm == null) { dm = trySpawn(lvl, pos, p.getYRot(), false); kind = "armor-stand fallback (custom entity was blocked by another mod)"; }
                    if (dm == null) { msg(c, "Dummy spawn REFUSED for both the custom entity and an armor stand. Another mod blocks entities joining the world - tell me which mods spawn/cull mobs."); return 0; }
                    M.register(dm.getUUID());
                    M.down(dm.getUUID());
                    dm.setHealth(2.0F);
                    startRagdoll(dm, null);
                    msg(c, String.format("Spawned %s #%d at %.1f %.1f %.1f. Right-Click hold = revive, G = shoulder, H = drag", kind, dm.getId(), dm.getX(), dm.getY(), dm.getZ()));
                    return 1; })
                .then(Commands.literal("clear").executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    List<Entity> kill = new ArrayList<>();
                    for (Entity en : p.serverLevel().getAllEntities()) if (en instanceof ReviveDummy || en.getTags().contains("revive_dummy")) kill.add(en);
                    for (Entity en : kill) en.discard();
                    msg(c, "Removed " + kill.size() + " dummies");
                    return 1; })))
            .then(Commands.literal("set")
                .then(Commands.literal("downed").then(Commands.argument("seconds", IntegerArgumentType.integer(5, 3600)).executes(c -> {
                    ReviveMod.CONFIG.downedSeconds = IntegerArgumentType.getInteger(c, "seconds");
                    msg(c, "Downed timer = " + ReviveMod.CONFIG.downedSeconds + "s (applies to the next time someone goes down)"); return 1; })))
                .then(Commands.literal("revive").then(Commands.argument("seconds", IntegerArgumentType.integer(1, 120)).executes(c -> {
                    ReviveMod.CONFIG.reviveSeconds = IntegerArgumentType.getInteger(c, "seconds");
                    msg(c, "Revive hold time = " + ReviveMod.CONFIG.reviveSeconds + "s"); return 1; })))
                .then(Commands.literal("penalty").then(Commands.argument("seconds", IntegerArgumentType.integer(0, 120)).executes(c -> {
                    ReviveMod.CONFIG.zombieHitPenaltySeconds = IntegerArgumentType.getInteger(c, "seconds");
                    msg(c, "Mob hit penalty = " + ReviveMod.CONFIG.zombieHitPenaltySeconds + "s"); return 1; }))))
            .then(Commands.literal("knock").executes(c -> {                      // test the temporary ragdoll without a shotgun or a car
                ServerPlayer p = c.getSource().getPlayerOrException();
                M.register(p.getUUID());
                msg(c, KnockSystem.forceStart(p, 4) ? "Knocked down for 4s (you get up by yourself)" : "Could not knock you down (already down / cooldown / disabled / downed)");
                return 1; })
                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 30)).executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    M.register(p.getUUID());
                    int sec = IntegerArgumentType.getInteger(c, "seconds");
                    msg(c, KnockSystem.forceStart(p, sec) ? "Knocked down for " + sec + "s" : "Could not knock you down (already down / cooldown / disabled / downed)");
                    return 1; })))
            .then(Commands.literal("knockstatus").executes(c -> { msg(c, KnockEvents.status()); return 1; }))
            .then(Commands.literal("knockdebug")
                .then(Commands.literal("on").executes(c -> { ReviveMod.CONFIG.debugKnock = true; msg(c, "Knockdown debug messages ON"); return 1; }))
                .then(Commands.literal("off").executes(c -> { ReviveMod.CONFIG.debugKnock = false; msg(c, "Knockdown debug messages OFF"); return 1; })))
            .then(Commands.literal("status").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                String s = "state=" + M.lifeState(p.getUUID()) + " left=" + M.downedTicksLeft(p.getUUID()) / 20 + "s speed=" + M.speedMultiplier(p.getUUID());
                c.getSource().sendSuccess(() -> Component.literal(s), false);
                return 1; })));
    }
}
