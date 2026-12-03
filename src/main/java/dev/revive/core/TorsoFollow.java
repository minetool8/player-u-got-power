package dev.revive.core;

/**
 * Makes a carried pose follow the carrier's TORSO exactly, including the extra rotation / sway / bobbing that an animation resource pack
 * (Fresh Animations via EMF) puts on the model's "body" part. Pure math, unit tested.
 *
 * Player model space: +x = entity left, +y = down, +z = back; the body part pivots at the model origin, which sits 1.501 * 0.9375 blocks above the
 * feet. A ModelPart rotates by Rz * Ry * Rx (xRot applied first) and is offset by (x, y, z) model units (1 unit = 0.9375 / 16 blocks).
 */
public final class TorsoFollow {
    public static final double PIVOT_HEIGHT = 1.501 * 0.9375;
    public static final double UNIT = 0.9375 / 16.0;

    private static double[] col(double a, double b, double c) { return new double[]{a, b, c}; }

    /** Model axes in world space for a body yaw: columns left, down, back. */
    static double[][] axes(double yawDeg) {
        double y = Math.toRadians(yawDeg);
        return new double[][]{col(Math.cos(y), 0, Math.sin(y)), col(0, -1, 0), col(Math.sin(y), 0, -Math.cos(y))};
    }

    /** Rm = Rz * Ry * Rx as a row-major 3x3. */
    static double[][] modelRotation(double xr, double yr, double zr) {
        double cx = Math.cos(xr), sx = Math.sin(xr), cy = Math.cos(yr), sy = Math.sin(yr), cz = Math.cos(zr), sz = Math.sin(zr);
        double[][] rx = {{1, 0, 0}, {0, cx, -sx}, {0, sx, cx}};
        double[][] ry = {{cy, 0, sy}, {0, 1, 0}, {-sy, 0, cy}};
        double[][] rz = {{cz, -sz, 0}, {sz, cz, 0}, {0, 0, 1}};
        return mul(rz, mul(ry, rx));
    }

    static double[][] mul(double[][] a, double[][] b) {
        double[][] r = new double[3][3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) for (int k = 0; k < 3; k++) r[i][j] += a[i][k] * b[k][j];
        return r;
    }

    static double[] apply(double[][] m, double[] v) {
        return new double[]{m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2], m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2], m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2]};
    }

    /**
     * @param pose  carried-body transforms (world space, built for a carrier standing at feet (px,py,pz) with body yaw yawDeg); null entries are skipped
     * @param body  the carrier's animated "body" part: {x, y, z, xRot, yRot, zRot}
     * @return new transforms that have turned / moved with the torso
     */
    public static CarryPose.T[] adjust(CarryPose.T[] pose, double px, double py, double pz, double yawDeg, float[] body) {
        double[][] ax = axes(yawDeg);                                           // columns of M (model -> world)
        double[][] M = {{ax[0][0], ax[1][0], ax[2][0]}, {ax[0][1], ax[1][1], ax[2][1]}, {ax[0][2], ax[1][2], ax[2][2]}};
        double[][] Mt = {{ax[0][0], ax[0][1], ax[0][2]}, {ax[1][0], ax[1][1], ax[1][2]}, {ax[2][0], ax[2][1], ax[2][2]}};
        double[][] Rw = mul(M, mul(modelRotation(body[3], body[4], body[5]), Mt));    // the body part's rotation expressed in world axes
        double[] d = apply(M, col(body[0] * UNIT, body[1] * UNIT, body[2] * UNIT));   // the body part's own offset in world axes
        double[] pivot = {px, py + PIVOT_HEIGHT, pz};
        CarryPose.T[] out = new CarryPose.T[pose.length];
        for (int i = 0; i < pose.length; i++) {
            CarryPose.T t = pose[i];
            if (t == null) continue;
            double[] rel = {t.t[0] - pivot[0], t.t[1] - pivot[1], t.t[2] - pivot[2]};
            double[] r = apply(Rw, rel);
            double[] nt = {pivot[0] + r[0] + d[0], pivot[1] + r[1] + d[1], pivot[2] + r[2] + d[2]};
            double[][] cols = {rot(Rw, t.m[0]), rot(Rw, t.m[1]), rot(Rw, t.m[2])};
            out[i] = CarryPose.T.fromColumns(nt, cols[0], cols[1], cols[2]);
        }
        return out;
    }

    private static double[] rot(double[][] r, double[] v) { return apply(r, v); }
}
