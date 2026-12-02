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

    /** who holds whom: key = the puller / carrier, value = the downed body and how (0 drag, 1 piggyback) */
    public record Link(UUID target, int mode, float kx, float ky, float kz) { }
    public static final Map<UUID, Link> links = new java.util.concurrent.ConcurrentHashMap<>();
    static void onPullSet(List<ReviveNet.PullSetMsg.Entry> es) {
        links.clear();
        for (ReviveNet.PullSetMsg.Entry e : es) links.put(e.puller(), new Link(e.target(), e.mode(), e.kx(), e.ky(), e.kz()));
    }
    /** the player carrying / dragging {@code carried}, or null */
    public static UUID carrierOf(UUID carried) {
        for (Map.Entry<UUID, Link> e : links.entrySet()) if (e.getValue().target().equals(carried)) return e.getKey();
        return null;
    }

    public static void reset() {
        downed = carried = carrying = reviving = recovering = false;
        left = 0; total = 1; progress = 0f; downedSet.clear(); links.clear(); ClientRagdolls.clear();
    }
}
