package dev.revive.core;

/**
 * Poses for a Pixel Gore corpse ragdoll that is being carried or dragged. Pure math (no Minecraft types) so it can be unit tested.
 *
 * Pixel Gore body-local frame (standing pose): +Y up, local -Z = the body's front, local +X = the body's RIGHT.
 * Parts: joints are neck (0,0.5,0), shoulders (+-0.375,0.5,0), hips (+-0.125,-0.25,0); torso spans y -0.25..0.5, arms 0.5..-0.25, legs -0.25..-1.0.
 * A part transform maps local -> world as  world = t + R * local.
 * World yaw convention: yaw 0 faces +Z, forward = (-sin, 0, cos), the body's right = (-cos, 0, -sin).
 */
public final class CarryPose {
    public static final int HEAD = 0, TORSO = 1, ARM_R = 2, ARM_L = 3, LEG_R = 4, LEG_L = 5; // = Pixel Gore BodyPart ordinals
    public static final int COUNT = 6;
    public static final int MASK_CARRY = bit(TORSO) | bit(ARM_R) | bit(ARM_L) | bit(LEG_R) | bit(LEG_L); // head stays free (ragdolled, jointed to the torso)

    // carrier geometry (blocks, from the carrier's feet)
    static final double HIP_UP = 1.34, HIP_BACK = 0.27, LEAN_DEG = 12.0;
    static final double HAND_UP = 1.47, HAND_SIDE = 0.30;
    static final double LEG_SIDE = 0.30, LEG_FWD = 0.55, LEG_DOWN = 0.78;

    public static int bit(int part) { return 1 << part; }

    public static final class T {
        public final double[] t = new double[3];
        public final double[] q = new double[4];     // x y z w
        final double[][] m = new double[3][3];       // columns: m[0]=local X in world, m[1]=local Y, m[2]=local Z
        public double[] apply(double lx, double ly, double lz) {
            return new double[]{
                t[0] + m[0][0] * lx + m[1][0] * ly + m[2][0] * lz,
                t[1] + m[0][1] * lx + m[1][1] * ly + m[2][1] * lz,
                t[2] + m[0][2] * lx + m[1][2] * ly + m[2][2] * lz};
        }
        public double[] up() { return m[1].clone(); }
        public double[] front() { return new double[]{-m[2][0], -m[2][1], -m[2][2]}; }
    }

    // ---- small vector helpers ----
    public static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    public static double[] add(double[] a, double[] b) { return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    public static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    public static double[] mul(double[] a, double s) { return new double[]{a[0] * s, a[1] * s, a[2] * s}; }
    public static double[] cross(double[] a, double[] b) { return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
    public static double[] norm(double[] a) { double l = Math.sqrt(dot(a, a)); return l < 1e-9 ? new double[]{0, 1, 0} : mul(a, 1 / l); }

    public static double[] forward(double yawDeg) { double y = Math.toRadians(yawDeg); return new double[]{-Math.sin(y), 0, Math.cos(y)}; }
    public static double[] right(double yawDeg) { double y = Math.toRadians(yawDeg); return new double[]{-Math.cos(y), 0, -Math.sin(y)}; }

    /** Build a transform whose local +Y maps to {@code up}, local -Z maps to (the part of) {@code front} perpendicular to up, and which sends localAnchor to worldAnchor. */
    static T frame(double[] up, double[] front, double[] localAnchor, double[] worldAnchor) {
        double[] u = norm(up);
        double[] f = sub(front, mul(u, dot(front, u)));
        if (dot(f, f) < 1e-8) f = cross(u, new double[]{1, 0, 0});
        f = norm(f);
        double[] x = cross(f, u);          // local +X = front x up  (body's right)
        double[] z = mul(f, -1);           // local +Z = -front
        T r = new T();
        r.m[0] = x; r.m[1] = u; r.m[2] = z;
        // quaternion from the rotation matrix whose columns are x, u, z
        double m00 = x[0], m01 = u[0], m02 = z[0], m10 = x[1], m11 = u[1], m12 = z[1], m20 = x[2], m21 = u[2], m22 = z[2];
        double tr = m00 + m11 + m22, qx, qy, qz, qw;
        if (tr > 0) { double s = Math.sqrt(tr + 1) * 2; qw = 0.25 * s; qx = (m21 - m12) / s; qy = (m02 - m20) / s; qz = (m10 - m01) / s; }
        else if (m00 > m11 && m00 > m22) { double s = Math.sqrt(1 + m00 - m11 - m22) * 2; qw = (m21 - m12) / s; qx = 0.25 * s; qy = (m01 + m10) / s; qz = (m02 + m20) / s; }
        else if (m11 > m22) { double s = Math.sqrt(1 + m11 - m00 - m22) * 2; qw = (m02 - m20) / s; qx = (m01 + m10) / s; qy = 0.25 * s; qz = (m12 + m21) / s; }
        else { double s = Math.sqrt(1 + m22 - m00 - m11) * 2; qw = (m10 - m01) / s; qx = (m02 + m20) / s; qy = (m12 + m21) / s; qz = 0.25 * s; }
        double ql = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        r.q[0] = qx / ql; r.q[1] = qy / ql; r.q[2] = qz / ql; r.q[3] = qw / ql;
        double[] rotated = new double[]{m00 * localAnchor[0] + m01 * localAnchor[1] + m02 * localAnchor[2],
                                        m10 * localAnchor[0] + m11 * localAnchor[1] + m12 * localAnchor[2],
                                        m20 * localAnchor[0] + m21 * localAnchor[1] + m22 * localAnchor[2]};
        for (int i = 0; i < 3; i++) r.t[i] = worldAnchor[i] - rotated[i];
        return r;
    }

    /**
     * Shoulder-sit carry. The rider sits on the carrier's upper back, hips behind the carrier's shoulders, leaning back a little.
     * Hands rest on the carrier's shoulders, legs hang down over the carrier's chest on both sides. Head is NOT posed (index HEAD = null).
     */
    public static T[] carry(double cx, double cy, double cz, double yawDeg) {
        double[] f = forward(yawDeg), r = right(yawDeg), up = {0, 1, 0};
        double[] c = {cx, cy, cz};
        double lean = Math.toRadians(LEAN_DEG);
        double[] hip = add(c, add(mul(up, HIP_UP), mul(f, -HIP_BACK)));
        double[] torsoUp = norm(add(mul(up, Math.cos(lean)), mul(f, -Math.sin(lean))));
        T[] out = new T[COUNT];
        T torso = frame(torsoUp, f, new double[]{0, -0.25, 0}, hip);
        out[TORSO] = torso;
        for (int side = 0; side < 2; side++) {
            boolean rightSide = side == 0;
            double sx = rightSide ? 1 : -1;
            // arm: shoulder joint shared with the torso, hand end on top of the carrier's shoulder
            double[] shoulder = torso.apply(sx * 0.375, 0.5, 0);
            double[] hand = add(c, add(mul(up, HAND_UP), mul(r, sx * HAND_SIDE)));
            double[] armUp = norm(sub(shoulder, hand));
            out[rightSide ? ARM_R : ARM_L] = frame(armUp, f, new double[]{sx * 0.375, 0.5, 0}, shoulder);
            // leg: hip joint shared with the torso, hangs forward and down on the outside of the carrier's chest
            double[] hipJoint = torso.apply(sx * 0.125, -0.25, 0);
            double[] d = norm(add(add(mul(r, sx * LEG_SIDE), mul(f, LEG_FWD)), mul(up, -LEG_DOWN)));
            out[rightSide ? LEG_R : LEG_L] = frame(mul(d, -1), f, new double[]{sx * 0.125, -0.25, 0}, hipJoint);
        }
        return out;
    }

    /** Where the puller's hand grips when dragging (waist height, a bit behind, to the side). Shared by the server pin and the client arm animation. */
    public static double[] dragHand(double cx, double cy, double cz, double yawDeg, boolean pullerRightHand) {
        double[] f = forward(yawDeg), r = right(yawDeg);
        double s = pullerRightHand ? 1 : -1;
        return new double[]{cx - f[0] * 0.42 + r[0] * s * 0.27, cy + 0.82, cz - f[2] * 0.42 + r[2] * s * 0.27};
    }

    /**
     * Pose one arm of the dragged body so its HAND END sits exactly on {@code hand}; the arm points back toward the body's current shoulder,
     * so the joint constraint drags the rest of the ragdoll behind the puller.
     */
    public static T dragArm(boolean armIsRight, double[] hand, double[] currentShoulder, double[] bodyFront) {
        double sx = armIsRight ? 1 : -1;
        double[] up = norm(sub(currentShoulder, hand));
        return frame(up, bodyFront, new double[]{sx * 0.375, -0.25, 0}, hand);
    }
}
