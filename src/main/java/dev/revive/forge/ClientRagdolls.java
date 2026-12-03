package dev.revive.forge;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Latest ragdoll skeletons received from the server, interpolated between packets (server sends every 2 ticks). */
public final class ClientRagdolls {
    private static final class R { float[] from = new float[33], to = new float[33]; long t0; }
    private static final Map<UUID, R> MAP = new ConcurrentHashMap<>();

    /** entities whose body is a Pixel Gore ragdoll (we only hide the normal model and take the camera from the corpse head) */
    private static final Set<UUID> PG = ConcurrentHashMap.newKeySet();
    public static boolean isPg(UUID id) { return PG.contains(id); }

    static void onMsg(ReviveNet.RagdollMsg m) {
        if (m.remove) { MAP.remove(m.id); PG.remove(m.id); return; }
        if (Float.isNaN(m.pos[0])) { PG.add(m.id); return; }
        R r = MAP.get(m.id);
        if (r == null) { r = new R(); r.from = m.pos.clone(); MAP.put(m.id, r); }
        else r.from = current(m.id);
        r.to = m.pos.clone();
        r.t0 = System.nanoTime();
    }

    /** Client-side override of a ragdoll skeleton (used to glue a carried body to its carrier every frame). */
    static void setPose(UUID id, float[] pos) {
        R r = MAP.get(id);
        if (r == null) return;
        r.from = pos; r.to = pos; r.t0 = System.nanoTime();
    }

    public static boolean has(UUID id) { return MAP.containsKey(id) || PG.contains(id); }
    public static boolean isEmpty() { return MAP.isEmpty(); }
    public static Set<UUID> ids() { return new HashSet<>(MAP.keySet()); }
    public static void clear() { MAP.clear(); PG.clear(); }

    public static float[] current(UUID id) {
        R r = MAP.get(id);
        if (r == null) return null;
        float t = Math.min(1f, (System.nanoTime() - r.t0) / 1.0e8f);
        float[] o = new float[33];
        for (int i = 0; i < 33; i++) o[i] = r.from[i] + (r.to[i] - r.from[i]) * t;
        return o;
    }
}
