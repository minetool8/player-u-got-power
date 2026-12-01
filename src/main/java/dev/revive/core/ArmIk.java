package dev.revive.core;

/** Rotates a vanilla-model arm so its tip points at a world position. Pure math. Model axes: +x = entity left, +y = down, +z = back. */
public final class ArmIk {
    public static final double SHOULDER_UP = 1.375, SHOULDER_SIDE = 0.3125;

    /** World position of the shoulder pivot for an upright body at feet (cx,cy,cz) with body yaw {@code bodyYawDeg}. */
    public static double[] shoulder(double cx, double cy, double cz, double bodyYawDeg, boolean left) {
        double y = Math.toRadians(bodyYawDeg);
        double lx = Math.cos(y), lz = Math.sin(y);
        double s = left ? 1 : -1;
        return new double[]{cx + lx * s * SHOULDER_SIDE, cy + SHOULDER_UP, cz + lz * s * SHOULDER_SIDE};
    }

    /** Returns {xRot, yRot, zRot} in radians (ModelPart order Z*Y*X applied to the downward rest direction). */
    public static float[] solve(double[] shoulder, double[] target, double bodyYawDeg, boolean left) {
        double y = Math.toRadians(bodyYawDeg);
        double[] lv = {Math.cos(y), 0, Math.sin(y)}, fv = {-Math.sin(y), 0, Math.cos(y)};
        double dx = target[0] - shoulder[0], dy = target[1] - shoulder[1], dz = target[2] - shoulder[2];
        double mx = dx * lv[0] + dz * lv[2], my = -dy, mz = -(dx * fv[0] + dz * fv[2]);
        double l = Math.sqrt(mx * mx + my * my + mz * mz);
        if (l < 1e-6) return new float[]{0, 0, 0};
        mx /= l; my /= l; mz /= l;
        double xr = Math.asin(Math.max(-1, Math.min(1, mz)));
        double zr = Math.atan2(-mx, my);
        return new float[]{(float) xr, 0f, (float) zr};
    }

    /** Direction the arm tip points (model space) for given rotations. Used by tests to verify {@link #solve}. */
    public static double[] tipDirection(float xr, float yr, float zr) {
        double cx = Math.cos(xr), sx = Math.sin(xr), cy = Math.cos(yr), sy = Math.sin(yr), cz = Math.cos(zr), sz = Math.sin(zr);
        double[] v = {0, 1, 0};
        double[] a = {v[0], v[1] * cx - v[2] * sx, v[1] * sx + v[2] * cx};            // Rx
        double[] b = {a[0] * cy + a[2] * sy, a[1], -a[0] * sy + a[2] * cy};           // Ry
        return new double[]{b[0] * cz - b[1] * sz, b[0] * sz + b[1] * cz, b[2]};      // Rz
    }
}
