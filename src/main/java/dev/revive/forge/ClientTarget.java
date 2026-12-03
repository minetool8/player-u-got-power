package dev.revive.forge;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Picks the downed body the player means: looks at the MAIN BODY of the ragdoll (its real centre, wherever it lies), not at the thin real hitbox.
 * The body centre is taken from the Pixel Gore ragdoll / Revive ragdoll, so the target follows the body when it is lying down, rotated or being moved.
 * Only ONE body is ever chosen: the one closest to the line of sight, with a bias toward the one already targeted so it doesn't flicker.
 * UNVERIFIED in game.
 */
final class ClientTarget {
    static final double REACH = 4.0;          // eye -> body centre, matches the server check (reach() + interactionDistance)
    private static UUID last;

    static LivingEntity pick(Minecraft mc) {
        Player p = mc.player;
        if (p == null || mc.level == null || ClientState.downedSet.isEmpty()) { last = null; return null; }
        float pt = mc.getFrameTime();
        Vec3 eye = p.getEyePosition(pt), dir = p.getViewVector(pt);
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == p || !(e instanceof LivingEntity le) || !ClientState.downedSet.contains(e.getUUID())) continue;
            if (ClientState.carrierOf(e.getUUID()) != null) continue;                  // already on someone's back / being dragged
            Vec3 c = bodyCenter(mc, le, pt);
            Vec3 rel = c.subtract(eye);
            double dist = rel.length();
            if (dist > REACH) continue;
            double along = rel.dot(dir);
            if (along < 0.15) continue;
            double off = rel.subtract(dir.scale(along)).length();                   // how far the body centre is from where I'm looking
            double allow = 0.62 + 0.06 * Math.min(along, 3.0);                      // ~body sized: 0.62 .. 0.80 blocks
            if (off > allow) continue;
            BlockHitResult hit = mc.level.clip(new ClipContext(eye, c, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getLocation().distanceTo(eye) < dist - 0.7) continue;   // behind a wall
            double score = off / allow + along * 0.02;
            if (e.getUUID().equals(last)) score *= 0.75;
            if (score < bestScore) { bestScore = score; best = le; }
        }
        last = best == null ? null : best.getUUID();
        return best;
    }

    /** Middle of the body as it actually lies (not the standing position of the real entity). */
    static Vec3 bodyCenter(Minecraft mc, LivingEntity le, float pt) {
        UUID id = le.getUUID();
        if (ClientRagdolls.isPg(id)) {
            Vec3 c = PgBridge.corpseCenter(mc.level.entitiesForRendering(), id, pt, le.position().add(0, 0.3, 0));
            if (c != null) return c;
        }
        float[] pos = ClientRagdolls.current(id);
        if (pos != null && pos.length >= 21) return new Vec3(pos[18], pos[19], pos[20]);   // built-in ragdoll: pelvis particle (index 6)
        return le.getPosition(pt).add(0, 0.3, 0);                                        // the real entity follows the ragdoll centre
    }
}
