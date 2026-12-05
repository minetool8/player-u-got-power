package dev.revive.core;

import java.util.*;

/**
 * Server-authoritative state machine for players and NPCs alike (anything with a UUID).
 * Normal -> Downed -> (Carried) -> Dead, Downed -> Revived(Normal). Pure Java, fully unit-testable.
 * Tick unit: 1 server tick = 1/20 s.
 */
public final class ReviveManager {
    public enum Result { OK, TOO_FAR, INVALID, BUSY }

    private static final class Actor {
        final UUID id;
        LifeState life = LifeState.NORMAL;
        int downedLeft, downedTotal;
        UUID carriedBy, carrying, reviving, revivedBy;
        int reviveTicks, recoveryTicks;
        boolean online = true;
        final InjuryState injury = new InjuryState();
        Actor(UUID id) { this.id = id; }
    }

    private final ReviveConfig cfg;
    private final Map<UUID, Actor> actors = new LinkedHashMap<>();
    private final List<ReviveEvent> events = new ArrayList<>();

    public ReviveManager(ReviveConfig cfg) { this.cfg = cfg; }

    // ---------- registration ----------
    public void register(UUID id) { actors.computeIfAbsent(id, Actor::new); }
    public boolean isRegistered(UUID id) { return actors.containsKey(id); }

    /** Remove an actor entirely (after permanent cleanup). Breaks all links first. */
    public void forget(UUID id) {
        Actor a = actors.get(id);
        if (a == null) return;
        invalidate(id, "forgotten");
        actors.remove(id);
    }

    public void setOnline(UUID id, boolean online) {
        Actor a = actors.get(id);
        if (a == null) return;
        if (!online) invalidate(id, "disconnected");
        a.online = online;
    }

    public List<ReviveEvent> drainEvents() {
        List<ReviveEvent> out = new ArrayList<>(events);
        events.clear();
        return out;
    }

    private void emit(ReviveEvent.Type t, UUID s, UUID o, String d) { events.add(new ReviveEvent(t, s, o, d)); }

    // ---------- queries ----------
    public LifeState lifeState(UUID id) { Actor a = actors.get(id); return a == null ? LifeState.NORMAL : a.life; }
    public boolean isDowned(UUID id) { return lifeState(id) == LifeState.DOWNED; }
    public boolean isCarried(UUID id) { Actor a = actors.get(id); return a != null && a.carriedBy != null; }
    public boolean isCarrying(UUID id) { Actor a = actors.get(id); return a != null && a.carrying != null; }
    public UUID carriedBy(UUID id) { Actor a = actors.get(id); return a == null ? null : a.carriedBy; }
    public UUID carrying(UUID id) { Actor a = actors.get(id); return a == null ? null : a.carrying; }
    public InjuryState injury(UUID id) { Actor a = actors.get(id); return a == null ? null : a.injury; }
    public int downedTicksLeft(UUID id) { Actor a = actors.get(id); return a == null ? 0 : a.downedLeft; }

    /** 1.0 = full red heart, 0.0 = fully black. Derived from the real server timer. */
    public float heartFraction(UUID id) {
        Actor a = actors.get(id);
        if (a == null) return 1f;
        if (a.life == LifeState.DEAD) return 0f;
        if (a.life != LifeState.DOWNED) return 1f;
        return Math.max(0f, Math.min(1f, a.downedLeft / (float) a.downedTotal));
    }

    public float reviveProgress(UUID target) {
        Actor t = actors.get(target);
        if (t == null || t.revivedBy == null) return 0f;
        Actor r = actors.get(t.revivedBy);
        return r == null ? 0f : Math.min(1f, r.reviveTicks / (float) cfg.reviveTicks());
    }

    public UUID reviving(UUID id) { Actor a = actors.get(id); return a == null ? null : a.reviving; }
    public UUID revivedBy(UUID id) { Actor a = actors.get(id); return a == null ? null : a.revivedBy; }
    public java.util.Set<UUID> downedIds() {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (Actor a : actors.values()) if (a.life == LifeState.DOWNED) out.add(a.id);
        return out;
    }

    /** Instantly recover a DOWNED actor (command / debug). Emits REVIVED. */
    public boolean cure(UUID id) {
        Actor a = actors.get(id);
        if (a == null || a.life != LifeState.DOWNED) return false;
        invalidate(id, "cured");
        a.life = LifeState.NORMAL;
        a.downedLeft = 0;
        a.recoveryTicks = cfg.recoveryTicks();
        emit(ReviveEvent.Type.REVIVED, id, null, String.valueOf(cfg.reviveHealthFraction));
        return true;
    }

    /** Forget everything (world unload). */
    public void reset() { actors.clear(); events.clear(); }

    public double speedMultiplier(UUID id) {
        Actor a = actors.get(id);
        if (a == null) return 1.0;
        if (a.life != LifeState.NORMAL) return 0.0;
        double m = a.injury.speedMultiplier();
        if (a.carrying != null) m *= (1.0 - cfg.carryPenalty);
        return m;
    }

    public boolean canSprint(UUID id) {
        Actor a = actors.get(id);
        return a == null || (a.life == LifeState.NORMAL && a.carrying == null && !a.injury.mustCrawl(cfg.crawlThreshold));
    }

    public boolean canJump(UUID id) { return canSprint(id); }
    public boolean canUseItems(UUID id) { Actor a = actors.get(id); return a == null || a.life == LifeState.NORMAL; }
    public boolean isValidZombieTarget(UUID id) { return lifeState(id) != LifeState.DEAD; }

    // ---------- core transitions ----------
    /** Call when lethal damage is about to kill a NORMAL actor. */
    public boolean down(UUID id) {
        Actor a = actors.get(id);
        if (a == null || a.life != LifeState.NORMAL) return false;
        invalidate(id, "downed");
        a.life = LifeState.DOWNED;
        a.downedTotal = Math.max(1, cfg.downedTicks());
        a.downedLeft = a.downedTotal;
        a.recoveryTicks = 0;
        emit(ReviveEvent.Type.DOWNED, id, null, "");
        return true;
    }

    public boolean kill(UUID id) {
        Actor a = actors.get(id);
        if (a == null || a.life == LifeState.DEAD) return false;
        invalidate(id, "died");
        a.life = LifeState.DEAD;
        a.downedLeft = 0;
        emit(ReviveEvent.Type.DIED, id, null, "");
        return true;
    }

    public boolean respawn(UUID id) {
        Actor a = actors.get(id);
        if (a == null || a.life != LifeState.DEAD) return false;
        a.life = LifeState.NORMAL;
        a.injury.clear();
        a.recoveryTicks = 0;
        return true;
    }

    /** Extra hit (e.g. zombie) on a downed actor shortens the timer. */
    public boolean applyAttack(UUID id, int penaltyTicks) {
        Actor a = actors.get(id);
        if (a == null || a.life != LifeState.DOWNED) return false;
        a.downedLeft -= Math.max(0, penaltyTicks);
        if (a.downedLeft <= 0) kill(id);
        return true;
    }

    /** Restore a persisted downed actor (after restart/relog). */
    public void restoreDowned(UUID id, int ticksLeft, int ticksTotal) {
        register(id);
        Actor a = actors.get(id);
        invalidate(id, "restore");
        a.life = LifeState.DOWNED;
        a.downedTotal = Math.max(1, ticksTotal);
        a.downedLeft = Math.max(1, Math.min(ticksLeft, a.downedTotal));
    }

    // ---------- revive ----------
    public Result startRevive(UUID rescuerId, UUID targetId, double distance) {
        Actor r = actors.get(rescuerId), t = actors.get(targetId);
        if (r == null || t == null || r == t || !r.online || !t.online) return Result.INVALID;
        if (r.life != LifeState.NORMAL || r.carrying != null || r.carriedBy != null || r.reviving != null) return Result.INVALID;
        if (t.life != LifeState.DOWNED || t.carriedBy != null) return Result.INVALID;
        if (t.revivedBy != null) return Result.BUSY;
        if (distance > cfg.interactionDistance) return Result.TOO_FAR;
        r.reviving = targetId;
        r.reviveTicks = 0;
        t.revivedBy = rescuerId;
        emit(ReviveEvent.Type.REVIVE_STARTED, rescuerId, targetId, "");
        return Result.OK;
    }

    /** Call once per tick per active rescuer with their current hold state and distance to the target. */
    public void updateRevive(UUID rescuerId, boolean holding, double distance) {
        Actor r = actors.get(rescuerId);
        if (r == null || r.reviving == null) return;
        if (!holding) { cancelRevive(r, "released"); return; }
        if (distance > cfg.interactionDistance) { cancelRevive(r, "moved away"); return; }
        r.reviveTicks++;
        if (r.reviveTicks >= cfg.reviveTicks()) completeRevive(r);
    }

    public void notifyHit(UUID id) {
        Actor a = actors.get(id);
        if (a != null) cancelRevive(a, "interrupted");
    }

    private void completeRevive(Actor r) {
        Actor t = actors.get(r.reviving);
        r.reviving = null;
        r.reviveTicks = 0;
        t.revivedBy = null;
        t.life = LifeState.NORMAL; // InjuryState untouched: injuries and missing limbs persist
        t.downedLeft = 0;
        t.recoveryTicks = cfg.recoveryTicks();
        emit(ReviveEvent.Type.REVIVED, t.id, r.id, String.valueOf(cfg.reviveHealthFraction));
    }

    // ---------- carry ----------
    public Result startCarry(UUID carrierId, UUID targetId, double distance) {
        Actor c = actors.get(carrierId), t = actors.get(targetId);
        if (c == null || t == null || c == t || !c.online || !t.online) return Result.INVALID;
        if (c.life != LifeState.NORMAL || c.carrying != null || c.carriedBy != null || c.reviving != null) return Result.INVALID;
        if (t.life != LifeState.DOWNED || t.carriedBy != null) return Result.INVALID;
        if (t.revivedBy != null) return Result.BUSY;
        if (distance > cfg.interactionDistance) return Result.TOO_FAR;
        c.carrying = targetId;
        t.carriedBy = carrierId;
        emit(ReviveEvent.Type.CARRY_STARTED, carrierId, targetId, "");
        return Result.OK;
    }

    public boolean stopCarry(UUID carrierId) {
        Actor c = actors.get(carrierId);
        if (c == null || c.carrying == null) return false;
        endCarry(c, "put down");
        return true;
    }

    public boolean dismount(UUID carriedId) {
        Actor t = actors.get(carriedId);
        if (t == null || t.carriedBy == null) return false;
        endCarry(actors.get(t.carriedBy), "dismounted");
        return true;
    }

    // ---------- safety ----------
    /** Break every link this actor is part of (disconnect, dimension change, teleport, death...). */
    public void invalidate(UUID id, String reason) {
        Actor a = actors.get(id);
        if (a == null) return;
        if (a.carrying != null) endCarry(a, reason);
        if (a.carriedBy != null) endCarry(actors.get(a.carriedBy), reason);
        if (a.reviving != null) cancelRevive(a, reason);
        if (a.revivedBy != null) cancelRevive(actors.get(a.revivedBy), reason);
    }

    private void endCarry(Actor carrier, String reason) {
        Actor carried = actors.get(carrier.carrying);
        carrier.carrying = null;
        if (carried != null) {
            carried.carriedBy = null; // carried stays DOWNED, timer untouched -> back to ragdoll
            emit(ReviveEvent.Type.CARRY_ENDED, carrier.id, carried.id, reason);
        }
    }

    private void cancelRevive(Actor rescuer, String reason) {
        if (rescuer.reviving == null) return;
        UUID tid = rescuer.reviving;
        Actor t = actors.get(tid);
        rescuer.reviving = null;
        rescuer.reviveTicks = 0;
        if (t != null) t.revivedBy = null;
        emit(ReviveEvent.Type.REVIVE_CANCELLED, rescuer.id, tid, reason);
    }

    // ---------- tick ----------
    public void tick() {
        for (Actor a : new ArrayList<>(actors.values())) {
            if (a.life == LifeState.DOWNED) {
                if (!a.online && !cfg.timerRunsOffline) continue;
                if (--a.downedLeft <= 0) kill(a.id);
            } else if (a.life == LifeState.NORMAL && a.recoveryTicks > 0) {
                a.recoveryTicks--;
            }
        }
    }

    public boolean isRecovering(UUID id) { Actor a = actors.get(id); return a != null && a.recoveryTicks > 0; }

    /** Returns null if all structural invariants hold, else a description of the first violation. */
    public String checkInvariants() {
        for (Actor a : actors.values()) {
            boolean links = a.carrying != null || a.carriedBy != null || a.reviving != null || a.revivedBy != null;
            if (a.life == LifeState.DEAD && links) return a.id + ": dead with links";
            if (!a.online && links) return a.id + ": offline with links";
            if (a.carrying != null && a.carriedBy != null) return a.id + ": carrying and carried";
            if (a.carrying != null) {
                Actor c = actors.get(a.carrying);
                if (c == null || !a.id.equals(c.carriedBy)) return a.id + ": asymmetric carry";
                if (a.life != LifeState.NORMAL || c.life != LifeState.DOWNED) return a.id + ": bad carry states";
            }
            if (a.carriedBy != null) {
                Actor c = actors.get(a.carriedBy);
                if (c == null || !a.id.equals(c.carrying)) return a.id + ": asymmetric carried";
                if (a.life != LifeState.DOWNED) return a.id + ": carried but not downed";
            }
            if (a.reviving != null) {
                Actor t = actors.get(a.reviving);
                if (t == null || !a.id.equals(t.revivedBy)) return a.id + ": asymmetric revive";
                if (a.life != LifeState.NORMAL || t.life != LifeState.DOWNED || t.carriedBy != null || a.carrying != null)
                    return a.id + ": bad revive states";
            }
            if (a.revivedBy != null) {
                Actor r = actors.get(a.revivedBy);
                if (r == null || !a.id.equals(r.reviving)) return a.id + ": asymmetric revivedBy";
            }
            if (a.life == LifeState.DOWNED && a.downedLeft <= 0) return a.id + ": downed with no time";
        }
        return null;
    }
}
