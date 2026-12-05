package dev.revive.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Decides when a hit that does NOT kill still throws the victim into a short ragdoll, and how hard. Pure math, unit tested. */
public final class KnockdownRules {
    public enum Cause { FALL, GUN, VEHICLE, EXPLOSION }

    /** direction is a unit vector in world space (all zero = none); speed is Pixel Gore's impulse speed in blocks/tick */
    public record Decision(Cause cause, int ticks, double dx, double dy, double dz, float speed) { }

    private KnockdownRules() { }

    public static int duration(ReviveConfig c, Random rng) {
        int lo = Math.max(1, c.knockdownMinSeconds) * 20, hi = Math.max(c.knockdownMinSeconds, c.knockdownMaxSeconds) * 20;
        return lo + (hi > lo ? rng.nextInt(hi - lo + 1) : 0);
    }

    /** Normalise (x,y,z), tilt it upward by {@code lift} (relative to the unit direction) and normalise again. */
    private static double[] unit(double x, double y, double z, double lift) {
        double l = Math.sqrt(x * x + y * y + z * z);
        if (l < 1e-6) return new double[]{0, 0, 0};
        x /= l; y = y / l + lift; z /= l;
        l = Math.sqrt(x * x + y * y + z * z);
        return new double[]{x / l, y / l, z / l};
    }

    /** Fell further than the limit and survived. */
    public static Decision fall(ReviveConfig c, double fallDistance, Random rng) {
        if (!c.knockdownEnabled || fallDistance < c.fallKnockdownBlocks - 1e-6) return null;
        return new Decision(Cause.FALL, duration(c, rng), 0, 0, 0, 0f);
    }

    /** A gun burst (shotgun: many pellets in a few ticks) or one heavy hit. (dx,dy,dz) = direction of the shot. */
    public static Decision gun(ReviveConfig c, double burstTotal, double singleHit, double dx, double dy, double dz, Random rng) {
        if (!c.knockdownEnabled || (burstTotal < c.gunBurstDamage && singleHit < c.gunSingleHitDamage)) return null;
        double over = Math.max(burstTotal, singleHit) - Math.min(c.gunBurstDamage, c.gunSingleHitDamage);
        float speed = (float) Math.min(0.30, 0.12 + 0.012 * Math.max(0, over));       // Pixel Gore's own cap for a burst
        double[] d = unit(dx, dy, dz, 0.15);
        return new Decision(Cause.GUN, duration(c, rng), d[0], d[1], d[2], speed);
    }

    /** A vehicle (anything big and fast that is not alive) ran into the victim. (vx,vy,vz) = its movement per tick. */
    public static Decision vehicle(ReviveConfig c, double vx, double vy, double vz, Random rng) {
        double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (!c.knockdownEnabled || speed < c.vehicleMinSpeed) return null;
        double[] d = unit(vx, 0, vz, 0.35);                                           // thrown along the car's direction, and up
        float push = (float) Math.min(0.80, 0.15 + 0.6 * speed);
        return new Decision(Cause.VEHICLE, duration(c, rng), d[0], d[1], d[2], push);
    }

    /** An explosion went off {@code distance} blocks away (dx,dy,dz = from the blast to the victim). Closer = thrown harder. */
    public static Decision explosionNear(ReviveConfig c, double distance, double dx, double dy, double dz, Random rng) {
        if (!c.knockdownEnabled || distance > c.explosionKnockdownRange) return null;
        double strength = Math.max(0.15, Math.min(1.0, 1.0 - distance / c.explosionKnockdownRange));
        double[] d = unit(dx, dy, dz, 0.3);
        return new Decision(Cause.EXPLOSION, duration(c, rng), d[0], d[1], d[2], (float) Math.min(0.45, 0.15 + 0.30 * strength));
    }

    public static Decision explosion(ReviveConfig c, double damage, double dx, double dy, double dz, Random rng) {
        if (!c.knockdownEnabled || damage < c.explosionKnockdownDamage) return null;
        double[] d = unit(dx, dy, dz, 0.3);
        return new Decision(Cause.EXPLOSION, duration(c, rng), d[0], d[1], d[2], (float) Math.min(0.45, 0.15 + 0.02 * damage));
    }

    /** Adds up damage that lands within a few ticks of each other (the pellets of one shotgun blast). */
    public static final class BurstTracker {
        private static final int WINDOW = 3;
        private static final class B { long tick; double total; double dx, dy, dz; }
        private final Map<UUID, B> map = new HashMap<>();

        /** @return the running total for this victim's current burst (including this hit) */
        public double add(UUID victim, long tick, double amount, double dx, double dy, double dz) {
            B b = map.get(victim);
            if (b == null || tick - b.tick > WINDOW) { b = new B(); map.put(victim, b); }
            b.tick = tick; b.total += amount; b.dx += dx * amount; b.dy += dy * amount; b.dz += dz * amount;
            return b.total;
        }

        /** damage-weighted average direction of the current burst (not normalised) */
        public double[] direction(UUID victim) {
            B b = map.get(victim);
            return b == null ? new double[]{0, 0, 0} : new double[]{b.dx, b.dy, b.dz};
        }

        public void clear(UUID victim) { map.remove(victim); }
        public void clearAll() { map.clear(); }
    }
}
