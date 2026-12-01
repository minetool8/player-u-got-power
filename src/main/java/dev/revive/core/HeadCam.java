package dev.revive.core;

/** Converts a camera basis (front + up vectors) into Minecraft yaw / pitch / roll degrees. Pure math. */
public final class HeadCam {
    /** @return {x, y, z, yaw, pitch, roll} */
    public static double[] fromBasis(double[] pos, double[] f, double[] u) {
        double yaw = Math.toDegrees(Math.atan2(-f[0], f[2]));
        double pitch = Math.toDegrees(-Math.asin(Math.max(-1, Math.min(1, f[1]))));
        double[] l0 = CarryPose.cross(new double[]{0, 1, 0}, f);
        if (CarryPose.dot(l0, l0) < 1e-6) l0 = CarryPose.cross(u, f);
        l0 = CarryPose.norm(l0);
        double[] u0 = CarryPose.cross(f, l0);
        double roll = Math.toDegrees(Math.atan2(-CarryPose.dot(u, l0), CarryPose.dot(u, u0)));
        return new double[]{pos[0], pos[1], pos[2], yaw, pitch, roll};
    }
}
