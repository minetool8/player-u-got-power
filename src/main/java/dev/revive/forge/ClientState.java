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

    /** players currently pulling someone by the wrists */
    public static final Set<UUID> pullers = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static void onPullSet(List<UUID> ids) { pullers.clear(); pullers.addAll(ids); }

    public static void reset() {
        downed = carried = carrying = reviving = recovering = false;
        left = 0; total = 1; progress = 0f; downedSet.clear(); pullers.clear(); ClientRagdolls.clear();
    }
}
