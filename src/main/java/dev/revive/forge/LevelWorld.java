package dev.revive.forge;

import dev.revive.core.Ragdoll;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Block collision for the ragdoll. UNVERIFIED (not compiled against Forge). */
final class LevelWorld implements Ragdoll.World {
    private final Level level;
    LevelWorld(Level level) { this.level = level; }

    @Override
    public int resolve(double[] p, double r) {
        int flags = 0;
        for (int pass = 0; pass < 2; pass++) {
            AABB box = new AABB(p[0] - r, p[1] - r, p[2] - r, p[0] + r, p[1] + r, p[2] + r);
            boolean moved = false;
            for (VoxelShape shape : level.getBlockCollisions(null, box)) {
                for (AABB bb : shape.toAabbs()) {
                    box = new AABB(p[0] - r, p[1] - r, p[2] - r, p[0] + r, p[1] + r, p[2] + r);
                    if (!bb.intersects(box)) continue;
                    double px = bb.maxX - box.minX, nx = box.maxX - bb.minX;
                    double py = bb.maxY - box.minY, ny = box.maxY - bb.minY;
                    double pz = bb.maxZ - box.minZ, nz = box.maxZ - bb.minZ;
                    double dx = px < nx ? px : -nx, dy = py < ny ? py : -ny, dz = pz < nz ? pz : -nz;
                    double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
                    if (ay <= ax && ay <= az) { p[1] += dy; flags |= 1 | (dy > 0 ? 2 : 0); }
                    else if (ax <= az) { p[0] += dx; flags |= 1; }
                    else { p[2] += dz; flags |= 1; }
                    moved = true;
                }
            }
            if (!moved) break;
        }
        return flags;
    }
}
