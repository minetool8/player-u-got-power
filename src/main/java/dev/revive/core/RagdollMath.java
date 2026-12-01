package dev.revive.core;

/** Bone frames and head-camera math from a flat float[33] particle array. Pure Java. */
public final class RagdollMath {
    public static final int HEAD = 0, TORSO = 1, ARM_L = 2, ARM_R = 3, LEG_L = 4, LEG_R = 5;

    private static double[] v(float[] p, int i) { return new double[]{p[i * 3], p[i * 3 + 1], p[i * 3 + 2]}; }
    private static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    private static double[] mul(double[] a, double s) { return new double[]{a[0] * s, a[1] * s, a[2] * s}; }
    private static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }
    private static double[] norm(double[] a) {
        double l = Math.sqrt(dot(a, a));
        return l < 1e-9 ? new double[]{0, 1, 0} : new double[]{a[0] / l, a[1] / l, a[2] / l};
    }

    /** Returns {pivot(3), left(3), up(3), front(3)}. A model part is drawn with columns (left, -up, -front). */
    public static double[] basis(float[] p, int seg) {
        double[] n = v(p, Ragdoll.N), pelvis = v(p, Ragdoll.P);
        double[] lt = norm(sub(v(p, Ragdoll.SL), v(p, Ragdoll.SR)));
        double[] pivot, u;
        switch (seg) {
            case HEAD: pivot = n; u = norm(sub(v(p, Ragdoll.H), n)); break;
            case TORSO: pivot = n; u = norm(sub(n, pelvis)); break;
            case ARM_L: pivot = v(p, Ragdoll.SL); u = norm(sub(pivot, v(p, Ragdoll.AL))); break;
            case ARM_R: pivot = v(p, Ragdoll.SR); u = norm(sub(pivot, v(p, Ragdoll.AR))); break;
            case LEG_L: pivot = v(p, Ragdoll.HPL); u = norm(sub(pivot, v(p, Ragdoll.FL))); break;
            default: pivot = v(p, Ragdoll.HPR); u = norm(sub(pivot, v(p, Ragdoll.FR))); break;
        }
        double[] l = sub(lt, mul(u, dot(lt, u)));
        if (dot(l, l) < 1e-6) l = cross(u, new double[]{0, 0, 1});
        l = norm(l);
        double[] f = cross(l, u);
        return new double[]{pivot[0], pivot[1], pivot[2], l[0], l[1], l[2], u[0], u[1], u[2], f[0], f[1], f[2]};
    }

    /** Returns {x, y, z, yawDeg, pitchDeg, rollDeg} for a camera sitting in the head, looking out of the face. */
    public static double[] camera(float[] p) {
        double[] b = basis(p, HEAD);
        double[] h = v(p, Ragdoll.H);
        double[] u = {b[6], b[7], b[8]}, f = {b[9], b[10], b[11]}, l = {b[3], b[4], b[5]};
        double yaw = Math.toDegrees(Math.atan2(-f[0], f[1] * 0 + f[2]));
        double pitch = Math.toDegrees(-Math.asin(Math.max(-1, Math.min(1, f[1]))));
        double[] l0 = cross(new double[]{0, 1, 0}, f);
        l0 = dot(l0, l0) < 1e-6 ? l : norm(l0);
        double[] u0 = cross(f, l0);
        double roll = Math.toDegrees(Math.atan2(-dot(u, l0), dot(u, u0)));
        return new double[]{h[0] + f[0] * 0.24, h[1] + f[1] * 0.24, h[2] + f[2] * 0.24, yaw, pitch, roll};
    }
}
