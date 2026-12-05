package dev.revive.forge;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Client-side mirror of what the server told us. Only touched from the client. */
public final class ClientState {
    public static volatile boolean downed, carried, carrying, reviving, recovering;
    public static volatile int left, total = 1;
    public static volatile float progress;
    public static final Set<UUID> downedSet = ConcurrentHashMap.newKeySet();

    static void onState(ReviveNet.StateMsg m) {
        downed = m.downed; carried = m.carried; carrying = m.carrying; reviving = m.reviving;
        recovering = m.recovering; left = m.left; total = Math.max(1, m.total); progress = m.progress;
    }

    static void onDownedSet(List<UUID> ids) { downedSet.clear(); downedSet.addAll(ids); }

    /** knocked down (temporary ragdoll): id -> {ticks left, total ticks} */
    public static final Map<UUID, int[]> knockedMap = new java.util.concurrent.ConcurrentHashMap<>();
    public static volatile UUID localId;
    static void onKnockSet(List<ReviveNet.KnockSetMsg.Entry> es) {
        knockedMap.clear();
        for (ReviveNet.KnockSetMsg.Entry e : es) knockedMap.put(e.id(), new int[]{e.left(), e.total()});
    }
    public static boolean knockedLocal() { UUID id = localId; return id != null && knockedMap.containsKey(id); }
    public static float knockFraction() { UUID id = localId; int[] k = id == null ? null : knockedMap.get(id); return k == null || k[1] <= 0 ? 0f : Math.max(0f, Math.min(1f, 1f - k[0] / (float) k[1])); }
    static void knockTick() { for (int[] k : knockedMap.values()) if (k[0] > 0) k[0]--; }

    /** who holds whom: key = the puller / carrier, value = the downed body and how (0 drag, 1 piggyback) */
    public record Link(UUID target, int mode) { }
    public static final Map<UUID, Link> links = new java.util.concurrent.ConcurrentHashMap<>();
    static void onPullSet(List<ReviveNet.PullSetMsg.Entry> es) {
        links.clear();
        for (ReviveNet.PullSetMsg.Entry e : es) links.put(e.puller(), new Link(e.target(), e.mode()));
    }
    /** the player carrying / dragging {@code carried}, or null */
    public static UUID carrierOf(UUID carried) {
        for (Map.Entry<UUID, Link> e : links.entrySet()) if (e.getValue().target().equals(carried)) return e.getKey();
        return null;
    }

    public static void reset() {
        downed = carried = carrying = reviving = recovering = false;
        left = 0; total = 1; progress = 0f; downedSet.clear(); links.clear(); knockedMap.clear(); ClientRagdolls.clear();
    }
}
