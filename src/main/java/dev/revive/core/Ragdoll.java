package dev.revive.core;

/**
 * Verlet ragdoll for one humanoid: 11 particles, distance constraints, world collision via {@link World}.
 * Pure Java (no Minecraft types) so it can be unit tested. Units: blocks, 1 step() = 1 server tick.
 * Local frame at yaw 0: facing +Z, player's left = +X, up = +Y.
 */
public final class Ragdoll {
    public static final int N = 0, H = 1, SL = 2, SR = 3, HPL = 4, HPR = 5, P = 6, AL = 7, AR = 8, FL = 9, FR = 10, COUNT = 11;
    public static final double K = 0.9375; // vanilla player model scale

    /** Push the point (radius r) out of solid blocks, in place. Returns bit0 = touched anything, bit1 = pushed up (ground). */
    public interface World { int resolve(double[] p, double r); }

    private static final double[] RAD = {0.10, 0.23, 0.11, 0.11, 0.11, 0.11, 0.11, 0.10, 0.10, 0.10, 0.10};
    private static final int SUB = 3, ITER = 3;
    private static final double GRAV = 0.08 / (SUB * SUB), DAMP = 0.995;

    private final double[] x = new double[COUNT * 3], o = new double[COUNT * 3];
    private final double[] pin = new double[COUNT * 3], lastPin = new double[COUNT * 3];
    private final boolean[] pinned = new boolean[COUNT];
    private final int[] ca = new int[64], cb = new int[64];
    private final double[] cmin = new double[64], cmax = new double[64];
    private int nc;
    private final double[] tmp = new double[3];

    /** Standing skeleton with feet at (fx,fy,fz), facing yawDeg (Minecraft yaw), moving at (vx,vy,vz) blocks/tick. */
    public Ragdoll(double fx, double fy, double fz, double yawDeg, double vx, double vy, double vz) {
        double yaw = Math.toRadians(yawDeg), c = Math.cos(yaw), s = Math.sin(yaw);
        double leg = 0.75 * K, tor = 0.75 * K, arm = 0.625 * K, hipX = 1.9 / 16 * K, shX = 5.0 / 16 * K, shDrop = 2.0 / 16 * K, headR = 4.0 / 16 * K;
        double[][] loc = new double[COUNT][];
        loc[FL] = new double[]{hipX, 0, 0};            loc[FR] = new double[]{-hipX, 0, 0};
        loc[HPL] = new double[]{hipX, leg, 0};         loc[HPR] = new double[]{-hipX, leg, 0};
        loc[P] = new double[]{0, leg, 0};              loc[N] = new double[]{0, leg + tor, 0};
        loc[SL] = new double[]{shX, leg + tor - shDrop, 0}; loc[SR] = new double[]{-shX, leg + tor - shDrop, 0};
        loc[AL] = new double[]{shX, leg + tor - shDrop - arm, 0}; loc[AR] = new double[]{-shX, leg + tor - shDrop - arm, 0};
        loc[H] = new double[]{0, leg + tor + headR, 0};
        for (int i = 0; i < COUNT; i++) {
            x[i * 3] = fx + c * loc[i][0] - s * loc[i][2];
            x[i * 3 + 1] = fy + loc[i][1];
            x[i * 3 + 2] = fz + s * loc[i][0] + c * loc[i][2];
            o[i * 3] = x[i * 3] - vx / SUB; o[i * 3 + 1] = x[i * 3 + 1] - vy / SUB; o[i * 3 + 2] = x[i * 3 + 2] - vz / SUB;
        }
        int[] torso = {N, SL, SR, P, HPL, HPR};
        for (int i = 0; i < torso.length; i++) for (int j = i + 1; j < torso.length; j++) eq(torso[i], torso[j]);
        eq(N, H); eq(SL, AL); eq(SR, AR); eq(HPL, FL); eq(HPR, FR);
        double hd = dist(H, SL);
        range(H, SL, hd * 0.82, hd * 1.2); range(H, SR, hd * 0.82, hd * 1.2);
        range(FL, FR, 0.15, 99); range(AL, AR, 0.15, 99);
    }

    private double dist(int a, int b) {
        double dx = x[a * 3] - x[b * 3], dy = x[a * 3 + 1] - x[b * 3 + 1], dz = x[a * 3 + 2] - x[b * 3 + 2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
    private void eq(int a, int b) { double d = dist(a, b); range(a, b, d, d); }
    private void range(int a, int b, double mn, double mx) { ca[nc] = a; cb[nc] = b; cmin[nc] = mn; cmax[nc] = mx; nc++; }

    public void impulse(double vx, double vy, double vz) {
        for (int i = 0; i < COUNT; i++) { o[i * 3] -= vx / SUB; o[i * 3 + 1] -= vy / SUB; o[i * 3 + 2] -= vz / SUB; }
    }

    public void clearPins() { java.util.Arrays.fill(pinned, false); }

    /** Hold particle i at a world position this tick (call every tick while held). */
    public void setPin(int i, double px, double py, double pz) {
        int k = i * 3;
        if (!pinned[i]) { lastPin[k] = x[k]; lastPin[k + 1] = x[k + 1]; lastPin[k + 2] = x[k + 2]; }
        pin[k] = px; pin[k + 1] = py; pin[k + 2] = pz;
        pinned[i] = true;
    }

    public void step(World w) {
        for (int s = 0; s < SUB; s++) {
            double t = (s + 1.0) / SUB;
            for (int i = 0; i < COUNT; i++) {
                int k = i * 3;
                if (pinned[i]) {
                    for (int a = 0; a < 3; a++) { double np = lastPin[k + a] + (pin[k + a] - lastPin[k + a]) * t; x[k + a] = np; o[k + a] = np; }
                    continue;
                }
                for (int a = 0; a < 3; a++) { double v = (x[k + a] - o[k + a]) * DAMP; o[k + a] = x[k + a]; x[k + a] += v; }
                x[k + 1] -= GRAV;
            }
            for (int it = 0; it < ITER; it++) solve();
            collide(w);
        }
        for (int i = 0; i < COUNT; i++) if (pinned[i]) for (int a = 0; a < 3; a++) lastPin[i * 3 + a] = pin[i * 3 + a];
    }

    private void solve() {
        for (int c = 0; c < nc; c++) {
            int a = ca[c] * 3, b = cb[c] * 3;
            double dx = x[b] - x[a], dy = x[b + 1] - x[a + 1], dz = x[b + 2] - x[a + 2];
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d < 1e-9) continue;
            double target = d < cmin[c] ? cmin[c] : d > cmax[c] ? cmax[c] : d;
            if (target == d) continue;
            double diff = (d - target) / d;
            double wa = pinned[ca[c]] ? 0 : 1, wb = pinned[cb[c]] ? 0 : 1, sum = wa + wb;
            if (sum == 0) continue;
            x[a] += dx * diff * wa / sum; x[a + 1] += dy * diff * wa / sum; x[a + 2] += dz * diff * wa / sum;
            x[b] -= dx * diff * wb / sum; x[b + 1] -= dy * diff * wb / sum; x[b + 2] -= dz * diff * wb / sum;
        }
    }

    private void collide(World w) {
        for (int i = 0; i < COUNT; i++) {
            if (pinned[i]) continue;
            int k = i * 3;
            tmp[0] = x[k]; tmp[1] = x[k + 1]; tmp[2] = x[k + 2];
            int f = w.resolve(tmp, RAD[i]);
            if (f == 0) continue;
            for (int a = 0; a < 3; a++) { double d = tmp[a] - x[k + a]; x[k + a] = tmp[a]; o[k + a] += d; } // keep velocity
            double vx = x[k] - o[k], vy = x[k + 1] - o[k + 1], vz = x[k + 2] - o[k + 2];
            if ((f & 2) != 0) { o[k] = x[k] - vx * 0.6; o[k + 2] = x[k + 2] - vz * 0.6; o[k + 1] = x[k + 1] - Math.max(0, vy); }
            else { o[k] = x[k] - vx * 0.8; o[k + 1] = x[k + 1] - vy * 0.8; o[k + 2] = x[k + 2] - vz * 0.8; }
        }
    }

    public double get(int i, int axis) { return x[i * 3 + axis]; }
    public void toFloats(float[] out) { for (int i = 0; i < COUNT * 3; i++) out[i] = (float) x[i]; }
    public double lowestY() { double m = 1e9; for (int i = 0; i < COUNT; i++) m = Math.min(m, x[i * 3 + 1] - RAD[i]); return m; }
    public static double radius(int i) { return RAD[i]; }
}
