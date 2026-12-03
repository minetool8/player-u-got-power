package dev.revive.core;

/**
 * Poses for a Pixel Gore corpse ragdoll that is being carried (piggyback) or dragged by the wrists. Pure math, unit tested.
 *
 * Pixel Gore body-local frame (standing pose): +Y up, local -Z = the body's front, local +X = the body's RIGHT.
 * Joints: neck (0,0.5,0), shoulders (+-0.375,0.5,0), hips (+-0.125,-0.25,0). Torso spans y -0.25..0.5, arms 0.5..-0.25, legs -0.25..-1.0,
 * head 0.5..1.0. A part transform maps local -> world as  world = t + R * local.
 * World yaw convention: yaw 0 faces +Z, forward = (-sin, 0, cos), the body's right = (-cos, 0, -sin).
 */
public final class CarryPose {
    public static final int HEAD = 0, TORSO = 1, ARM_R = 2, ARM_L = 3, LEG_R = 4, LEG_L = 5; // = Pixel Gore BodyPart ordinals
    public static final int COUNT = 6;
    public static final int MASK_ALL = (1 << COUNT) - 1;

    /** Rider's arms. 2 = straight forward, horizontal, lying on top of the carrier's shoulders (default, matches the reference screenshot);
     *  1 = down the outside of the shoulders to the carrier's hips; 0 = draped over the shoulders, hands hanging in front of the chest. */
    public static int ARM_STYLE = 2;

    // ---- piggyback geometry (blocks, from the carrier's feet; f = carrier forward, r = carrier right) ----
    public static final double HIP_UP = 0.88;        // rider's pelvis sits at the carrier's waist; their shoulders end up level with the carrier's shoulders
    public static final double HIP_BACK = 0.25;      // torso centre this far behind the carrier's centre: the rider's chest is flat against the carrier's back
    public static final double LEAN_FWD_DEG = 0.0;   // rider sits upright against the carrier's back
    public static final double LEG_ANCHOR = 0.32;    // each leg starts this far to the side of the pelvis centre (legs straddle the carrier's waist)
    static final double LEG_SIDE = 0.12, LEG_FWD = 0.96, LEG_DOWN = 0.20;   // legs point forward, almost horizontal (sitting pose)
    public static final double HEAD_BASE_PITCH = 0.0;                        // head looks straight ahead
    public static final double HEAD_YAW_LIMIT = 80.0, HEAD_PITCH_LIMIT = 40.0; // the carried player can still look around a little (camera uses the same limits)
    public static final double THIGH_GRIP = 0.45;                            // carrier grips this far along the rider's thigh, underneath

    public static int bit(int part) { return 1 << part; }

    public static final class T {
        public final double[] t = new double[3];
        public final double[] q = new double[4];     // x y z w
        public final double[][] m = new double[3][3];       // columns: m[0]=local X in world, m[1]=local Y, m[2]=local Z
        public double[] apply(double lx, double ly, double lz) {
            return new double[]{
                t[0] + m[0][0] * lx + m[1][0] * ly + m[2][0] * lz,
                t[1] + m[0][1] * lx + m[1][1] * ly + m[2][1] * lz,
                t[2] + m[0][2] * lx + m[1][2] * ly + m[2][2] * lz};
        }
        public double[] up() { return m[1].clone(); }
        public double[] front() { return new double[]{-m[2][0], -m[2][1], -m[2][2]}; }

        /** Transform from a translation and the three (orthonormal) basis columns of a rotation matrix. */
        public static T fromColumns(double[] t, double[] cx, double[] cy, double[] cz) {
            double m00 = cx[0], m01 = cy[0], m02 = cz[0], m10 = cx[1], m11 = cy[1], m12 = cz[1], m20 = cx[2], m21 = cy[2], m22 = cz[2];
            double tr = m00 + m11 + m22, qx, qy, qz, qw;
            if (tr > 0) { double q = Math.sqrt(tr + 1) * 2; qw = 0.25 * q; qx = (m21 - m12) / q; qy = (m02 - m20) / q; qz = (m10 - m01) / q; }
            else if (m00 > m11 && m00 > m22) { double q = Math.sqrt(1 + m00 - m11 - m22) * 2; qw = (m21 - m12) / q; qx = 0.25 * q; qy = (m01 + m10) / q; qz = (m02 + m20) / q; }
            else if (m11 > m22) { double q = Math.sqrt(1 + m11 - m00 - m22) * 2; qw = (m02 - m20) / q; qx = (m01 + m10) / q; qy = 0.25 * q; qz = (m12 + m21) / q; }
            else { double q = Math.sqrt(1 + m22 - m00 - m11) * 2; qw = (m10 - m01) / q; qx = (m02 + m20) / q; qy = (m12 + m21) / q; qz = 0.25 * q; }
            return fromQuat(t[0], t[1], t[2], qx, qy, qz, qw);
        }

        /** Transform from a translation and a (unit) quaternion x,y,z,w. */
        public static T fromQuat(double tx, double ty, double tz, double qx, double qy, double qz, double qw) {
            double l = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
            qx /= l; qy /= l; qz /= l; qw /= l;
            T r = new T();
            r.t[0] = tx; r.t[1] = ty; r.t[2] = tz;
            r.q[0] = qx; r.q[1] = qy; r.q[2] = qz; r.q[3] = qw;
            r.m[0] = new double[]{1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy + qz * qw), 2 * (qx * qz - qy * qw)};
            r.m[1] = new double[]{2 * (qx * qy - qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz + qx * qw)};
            r.m[2] = new double[]{2 * (qx * qz + qy * qw), 2 * (qy * qz - qx * qw), 1 - 2 * (qx * qx + qy * qy)};
            return r;
        }
    }

    // ---- small vector helpers ----
    public static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    public static double[] add(double[] a, double[] b) { return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    public static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    public static double[] mul(double[] a, double s) { return new double[]{a[0] * s, a[1] * s, a[2] * s}; }
    public static double[] cross(double[] a, double[] b) { return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
    public static double[] norm(double[] a) { double l = Math.sqrt(dot(a, a)); return l < 1e-9 ? new double[]{0, 1, 0} : mul(a, 1 / l); }
    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    public static double wrapDeg(double d) { d %= 360.0; if (d >= 180) d -= 360; if (d < -180) d += 360; return d; }

    public static double[] forward(double yawDeg) { double y = Math.toRadians(yawDeg); return new double[]{-Math.sin(y), 0, Math.cos(y)}; }
    public static double[] right(double yawDeg) { double y = Math.toRadians(yawDeg); return new double[]{-Math.cos(y), 0, -Math.sin(y)}; }

    /** Transform whose local +Y maps to {@code up}, local -Z to (the part of) {@code front} perpendicular to up, sending localAnchor to worldAnchor. */
    static T frame(double[] up, double[] front, double[] localAnchor, double[] worldAnchor) {
        double[] u = norm(up);
        double[] f = sub(front, mul(u, dot(front, u)));
        if (dot(f, f) < 1e-8) f = cross(u, new double[]{1, 0, 0});
        f = norm(f);
        double[] x = cross(f, u);          // local +X = front x up  (body's right)
        double[] z = mul(f, -1);           // local +Z = -front
        double m00 = x[0], m01 = u[0], m02 = z[0], m10 = x[1], m11 = u[1], m12 = z[1], m20 = x[2], m21 = u[2], m22 = z[2];
        double tr = m00 + m11 + m22, qx, qy, qz, qw;
        if (tr > 0) { double s = Math.sqrt(tr + 1) * 2; qw = 0.25 * s; qx = (m21 - m12) / s; qy = (m02 - m20) / s; qz = (m10 - m01) / s; }
        else if (m00 > m11 && m00 > m22) { double s = Math.sqrt(1 + m00 - m11 - m22) * 2; qw = (m21 - m12) / s; qx = 0.25 * s; qy = (m01 + m10) / s; qz = (m02 + m20) / s; }
        else if (m11 > m22) { double s = Math.sqrt(1 + m11 - m00 - m22) * 2; qw = (m02 - m20) / s; qx = (m01 + m10) / s; qy = 0.25 * s; qz = (m12 + m21) / s; }
        else { double s = Math.sqrt(1 + m22 - m00 - m11) * 2; qw = (m10 - m01) / s; qx = (m02 + m20) / s; qy = (m12 + m21) / s; qz = 0.25 * s; }
        double[] rot = {m00 * localAnchor[0] + m01 * localAnchor[1] + m02 * localAnchor[2],
                        m10 * localAnchor[0] + m11 * localAnchor[1] + m12 * localAnchor[2],
                        m20 * localAnchor[0] + m21 * localAnchor[1] + m22 * localAnchor[2]};
        return T.fromQuat(worldAnchor[0] - rot[0], worldAnchor[1] - rot[1], worldAnchor[2] - rot[2], qx, qy, qz, qw);
    }

    /** Smooth blend between two transforms (lerp translation, slerp rotation). w=0 -> a, w=1 -> b. */
    public static T blend(T a, T b, double w) {
        double[] qa = a.q.clone(), qb = b.q.clone();
        double d = qa[0] * qb[0] + qa[1] * qb[1] + qa[2] * qb[2] + qa[3] * qb[3];
        if (d < 0) { for (int i = 0; i < 4; i++) qb[i] = -qb[i]; d = -d; }
        double[] q = new double[4];
        if (d > 0.9995) { for (int i = 0; i < 4; i++) q[i] = qa[i] + (qb[i] - qa[i]) * w; }
        else {
            double th = Math.acos(d), s = Math.sin(th), wa = Math.sin((1 - w) * th) / s, wb = Math.sin(w * th) / s;
            for (int i = 0; i < 4; i++) q[i] = qa[i] * wa + qb[i] * wb;
        }
        return T.fromQuat(a.t[0] + (b.t[0] - a.t[0]) * w, a.t[1] + (b.t[1] - a.t[1]) * w, a.t[2] + (b.t[2] - a.t[2]) * w, q[0], q[1], q[2], q[3]);
    }

    /** Direction (unit) of a rider's thigh in world space, side = +1 right leg / -1 left leg. */
    static double[] thighDir(double[] f, double[] r, double side) {
        return norm(add(add(mul(r, side * LEG_SIDE), mul(f, LEG_FWD)), mul(new double[]{0, 1, 0}, -LEG_DOWN)));
    }

    /**
     * Piggyback carry. The rider's chest is against the carrier's back (facing the same way), hips on the carrier's lower back, thighs wrapped
     * out and forward around the carrier's sides. Arms: see {@link #ARM_STYLE}. The head is posed from the rider's own look direction
     * (free look left/right, clamped), not simulated.
     *
     * @return transforms for every part (index = Pixel Gore part ordinal)
     */
    public static T[] carry(double cx, double cy, double cz, double carrierYawDeg, double riderYawDeg, double riderPitchDeg) {
        double[] f = forward(carrierYawDeg), r = right(carrierYawDeg), up = {0, 1, 0};
        double[] c = {cx, cy, cz};
        double lean = Math.toRadians(LEAN_FWD_DEG);
        double[] hip = add(c, add(mul(up, HIP_UP), mul(f, -HIP_BACK)));
        double[] torsoUp = norm(add(mul(up, Math.cos(lean)), mul(f, Math.sin(lean))));   // tilted FORWARD
        T[] out = new T[COUNT];
        T torso = frame(torsoUp, f, new double[]{0, -0.25, 0}, hip);
        out[TORSO] = torso;
        for (int side = 0; side < 2; side++) {
            boolean rightSide = side == 0;
            double sx = rightSide ? 1 : -1;
            double[] shoulder = torso.apply(sx * 0.375, 0.5, 0);
            double[] hand;
            if (ARM_STYLE == 2) hand = add(shoulder, add(mul(f, 0.75), new double[]{0, -0.04, 0}));          // straight forward over the carrier's shoulder
            else if (ARM_STYLE == 0) hand = add(c, add(add(mul(up, 1.20), mul(f, 0.40)), mul(r, sx * 0.34))); // draped, hanging in front of the chest
            else hand = add(c, add(add(mul(up, 0.92), mul(f, -0.04)), mul(r, sx * 0.60)));                  // down the outside to the carrier's hip
            out[rightSide ? ARM_R : ARM_L] = frame(norm(sub(shoulder, hand)), ARM_STYLE == 2 ? up : f, new double[]{sx * 0.375, 0.5, 0}, shoulder);
            double[] hipJoint = add(hip, mul(r, sx * LEG_ANCHOR));
            out[rightSide ? LEG_R : LEG_L] = frame(mul(thighDir(f, r, sx), -1), f, new double[]{sx * 0.125, -0.25, 0}, hipJoint);
        }
        // head: independent look, limited so the neck stays believable
        double rel = clamp(wrapDeg(riderYawDeg - carrierYawDeg), -HEAD_YAW_LIMIT, HEAD_YAW_LIMIT);
        double[] fh = forward(carrierYawDeg + rel), tu = torso.up();
        double p = Math.toRadians(HEAD_BASE_PITCH + clamp(riderPitchDeg, -HEAD_PITCH_LIMIT, HEAD_PITCH_LIMIT));
        double[] headUp = add(mul(tu, Math.cos(p)), mul(fh, Math.sin(p)));
        double[] headFront = add(mul(fh, Math.cos(p)), mul(tu, -Math.sin(p)));
        out[HEAD] = frame(headUp, headFront, new double[]{0, 0.5, 0}, torso.apply(0, 0.5, 0));
        return out;
    }

    /** Where the CARRIER's hands go: UNDER the rider's thighs, towards the knee (used by the client arm animation and matches {@link #carry}). */
    public static double[] carrierHand(double cx, double cy, double cz, double yawDeg, boolean carrierRightHand) {
        double[] f = forward(yawDeg), r = right(yawDeg);
        double sx = carrierRightHand ? 1 : -1;
        double[] hipJoint = {cx - f[0] * HIP_BACK + r[0] * sx * LEG_ANCHOR, cy + HIP_UP, cz - f[2] * HIP_BACK + r[2] * sx * LEG_ANCHOR};
        double[] d = thighDir(f, r, sx);
        return add(add(hipJoint, mul(d, THIGH_GRIP)), new double[]{0, -0.15, 0});   // underneath the thigh
    }

    // ------------------------------------------------------------------ dragging by the wrists
    /**
     * Grip point of one of the puller's hands. side = -1: the body is behind the puller (hands reach back and down);
     * side = +1: the body is in front (hands reach forward and down); values in between blend smoothly.
     */
    public static double[] dragHand(double cx, double cy, double cz, double yawDeg, boolean pullerRightHand, double side) {
        double[] f = forward(yawDeg), r = right(yawDeg);
        double s = pullerRightHand ? 1 : -1;
        double w = (clamp(side, -1, 1) + 1) * 0.5;                 // 0 = behind, 1 = in front
        double fwd = -0.42 + (0.46 + 0.42) * w;                     // -0.42 .. +0.46
        double lat = 0.27 + (0.20 - 0.27) * w;                      // 0.27 .. 0.20
        double up = 0.82 + (0.80 - 0.82) * w;
        return new double[]{cx + f[0] * fwd + r[0] * s * lat, cy + up, cz + f[2] * fwd + r[2] * s * lat};
    }

    /** Which side of the puller the dragged body is on: -1 behind ... +1 in front (horizontal projection on the puller's forward axis). */
    public static double sideOf(double px, double pz, double yawDeg, double bx, double bz) {
        double[] f = forward(yawDeg);
        double d = (bx - px) * f[0] + (bz - pz) * f[2];
        return clamp(d / 0.55, -1, 1);
    }

    /**
     * Pose one arm of the dragged body so its HAND END sits exactly on {@code hand}; the arm points back toward the body's current shoulder,
     * so the joint constraint drags the rest of the ragdoll along behind (or toward) the puller.
     */
    public static T dragArm(boolean armIsRight, double[] hand, double[] currentShoulder, double[] bodyFront) {
        double sx = armIsRight ? 1 : -1;
        double[] up = norm(sub(currentShoulder, hand));
        return frame(up, bodyFront, new double[]{sx * 0.375, -0.25, 0}, hand);
    }
}
