package dev.revive.forge;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Latest ragdoll skeletons received from the server, interpolated between packets (server sends every 2 ticks). */
public final class ClientRagdolls {
    private static final class R { float[] from = new float[33], to = new float[33]; long t0; }
    private static final Map<UUID, R> MAP = new ConcurrentHashMap<>();

    static void onMsg(ReviveNet.RagdollMsg m) {
        if (m.remove) { MAP.remove(m.id); return; }
        R r = MAP.get(m.id);
        if (r == null) { r = new R(); r.from = m.pos.clone(); MAP.put(m.id, r); }
        else r.from = current(m.id);
        r.to = m.pos.clone();
        r.t0 = System.nanoTime();
    }

    public static boolean has(UUID id) { return MAP.containsKey(id); }
    public static boolean isEmpty() { return MAP.isEmpty(); }
    public static Set<UUID> ids() { return new HashSet<>(MAP.keySet()); }
    public static void clear() { MAP.clear(); }

    public static float[] current(UUID id) {
        R r = MAP.get(id);
        if (r == null) return null;
        float t = Math.min(1f, (System.nanoTime() - r.t0) / 1.0e8f);
        float[] o = new float[33];
        for (int i = 0; i < 33; i++) o[i] = r.from[i] + (r.to[i] - r.from[i]) * t;
        return o;
    }
}
