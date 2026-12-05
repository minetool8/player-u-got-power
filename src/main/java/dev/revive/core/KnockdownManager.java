package dev.revive.core;

import java.util.*;

/** Who is currently knocked down (temporary ragdoll) and how long until they get up. 1 tick = 1/20 s. Pure Java, unit tested. */
public final class KnockdownManager {
    private final ReviveConfig cfg;
    private final Map<UUID, int[]> active = new LinkedHashMap<>();     // id -> {left, total}
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();
    private long now;

    public KnockdownManager(ReviveConfig cfg) { this.cfg = cfg; }

    public boolean isKnocked(UUID id) { return active.containsKey(id); }
    public int ticksLeft(UUID id) { int[] a = active.get(id); return a == null ? 0 : a[0]; }
    public int ticksTotal(UUID id) { int[] a = active.get(id); return a == null ? 0 : a[1]; }
    public Set<UUID> ids() { return new LinkedHashSet<>(active.keySet()); }
    public boolean inCooldown(UUID id) { Long c = cooldownUntil.get(id); return c != null && c > now; }

    /** @return false if they are already knocked down, still in the post-getting-up cooldown, or the feature is off */
    public boolean start(UUID id, int ticks) {
        if (!cfg.knockdownEnabled || active.containsKey(id) || inCooldown(id) || ticks <= 0) return false;
        active.put(id, new int[]{ticks, ticks});
        return true;
    }

    /** Ends a knockdown without the cooldown (downed instead, disconnect, ...). */
    public boolean cancel(UUID id) { return active.remove(id) != null; }

    /** Advance one tick. @return the ids that finished and got back up this tick. */
    public List<UUID> tick() {
        now++;
        List<UUID> up = new ArrayList<>();
        for (Iterator<Map.Entry<UUID, int[]>> it = active.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, int[]> e = it.next();
            if (--e.getValue()[0] <= 0) {
                up.add(e.getKey());
                cooldownUntil.put(e.getKey(), now + cfg.knockdownCooldownTicks());
                it.remove();
            }
        }
        cooldownUntil.values().removeIf(t -> t <= now - 1000);
        return up;
    }

    public void reset() { active.clear(); cooldownUntil.clear(); }
}
