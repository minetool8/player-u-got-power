package dev.revive.forge;

import com.mojang.logging.LogUtils;
import dev.revive.core.BodyPart;
import dev.revive.core.CarryPose;
import dev.revive.core.HeadCam;
import dev.revive.core.InjuryState;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;

/**
 * Reflection bridge to Pixel Gore's real corpse ragdoll (CorpseEntity / CorpseRagdoll) and voxel BodyState.
 * Everything is looked up by name at runtime, so Revive has no compile-time dependency on Pixel Gore; if anything is missing
 * {@link #available()} is false and Revive falls back to its own built-in ragdoll.
 *
 * Pixel Gore part ordinals (BodyPart.VALUES): HEAD 0, TORSO 1, RIGHT_ARM 2, LEFT_ARM 3, RIGHT_LEG 4, LEFT_LEG 5.
 * UNVERIFIED in game: written against the decompiled Pixel Gore 1.4.4 API.
 */
final class PgBridge {
    private static final Logger LOG = LogUtils.getLogger();
    private static boolean tried, ok;
    private static Class<?> cCorpse, cBodyState, cBodyForm, cBodyPart, cBodyCap;
    private static Method mCreate, mGet, mFormFor, mApply, mWake, mTransform, mTrTranslation, mTrRotation, mSource, mPartOff, mPartRot, mCarve, mFraction;
    private static Constructor<?> ctorState;
    private static Field fRag, fLife, fDirty, fCliOff, fCliPrevOff, fCliRot, fCliPrevRot, fScale;
    private static Object[] PARTS;
    private static Method mHooksPut;
    private static Constructor<?> ctorInfo;
    private static boolean knockOk;

    static final String TAG = "revive_downed";

    static synchronized boolean available() {
        if (!tried) {
            tried = true;
            try {
                cCorpse = Class.forName("com.pixelg.gore.entity.CorpseEntity");
                cBodyState = Class.forName("com.pixelg.gore.body.BodyState");
                cBodyForm = Class.forName("com.pixelg.gore.body.BodyForm");
                cBodyPart = Class.forName("com.pixelg.gore.body.BodyPart");
                cBodyCap = Class.forName("com.pixelg.gore.body.BodyCapability");
                Class<?> cRag = Class.forName("com.pixelg.gore.entity.CorpseRagdoll");
                Class<?> cTr = Class.forName("com.pixelg.gore.entity.CorpseRagdoll$Transform");
                PARTS = cBodyPart.getEnumConstants();
                mCreate = cCorpse.getMethod("create", Level.class, LivingEntity.class, cBodyState);
                mGet = cBodyCap.getMethod("get", Entity.class);
                mFormFor = cBodyCap.getMethod("formFor", Entity.class);
                ctorState = cBodyState.getConstructor(cBodyForm);
                mSource = cCorpse.getMethod("getSourceUuid");
                mPartOff = cCorpse.getMethod("getPartOffset", cBodyPart, float.class);
                mPartRot = cCorpse.getMethod("getPartRotation", cBodyPart, float.class);
                mCarve = cBodyState.getMethod("carveSphere", double.class, double.class, double.class, double.class);
                mFraction = cBodyState.getMethod("fraction", cBodyPart);
                fDirty = cBodyState.getField("dirty");
                fRag = cCorpse.getDeclaredField("articulatedRagdoll"); fRag.setAccessible(true);
                fLife = cCorpse.getDeclaredField("life"); fLife.setAccessible(true);
                fCliOff = cCorpse.getDeclaredField("clientPartOffsets"); fCliOff.setAccessible(true);
                fCliPrevOff = cCorpse.getDeclaredField("clientPreviousPartOffsets"); fCliPrevOff.setAccessible(true);
                fCliRot = cCorpse.getDeclaredField("clientPartRotations"); fCliRot.setAccessible(true);
                fCliPrevRot = cCorpse.getDeclaredField("clientPreviousPartRotations"); fCliPrevRot.setAccessible(true);
                fScale = cCorpse.getField("mobScale");
                mApply = cRag.getDeclaredMethod("applyPose", CompoundTag.class, Vec3.class); mApply.setAccessible(true);
                mWake = cRag.getDeclaredMethod("wake"); mWake.setAccessible(true);
                mTransform = cRag.getDeclaredMethod("transform", cBodyPart); mTransform.setAccessible(true);
                mTrTranslation = cTr.getDeclaredMethod("translation"); mTrTranslation.setAccessible(true);
                mTrRotation = cTr.getDeclaredMethod("rotation"); mTrRotation.setAccessible(true);
                ok = PARTS.length == CarryPose.COUNT;
                try {   // Pixel Gore's one-shot "throw this body" hook (used for its own shotgun / blast deaths); optional
                    Class<?> cHooks = Class.forName("com.pixelg.gore.entity.RagdollHooks");
                    Class<?> cInfo = Class.forName("com.pixelg.gore.entity.RagdollHooks$Info");
                    ctorInfo = cInfo.getConstructor(boolean.class, float.class, boolean.class, double.class, double.class, double.class, double.class, double.class, double.class, float.class);
                    mHooksPut = cHooks.getMethod("put", UUID.class, cInfo);
                    knockOk = true;
                } catch (Throwable t) {
                    knockOk = false;
                }
                LOG.info("[revive] Pixel Gore ragdoll bridge {}", ok ? "ready" : "disabled (unexpected body part count)");
            } catch (Throwable t) {
                ok = false;
                LOG.info("[revive] Pixel Gore not available, using the built-in ragdoll ({})", t.toString());
            }
        }
        return ok;
    }

    static boolean isCorpse(Entity e) { return ok && cCorpse.isInstance(e); }

    /**
     * Tells Pixel Gore to launch the NEXT ragdoll built for {@code id} with an impulse at the torso: direction = unit world vector, speed in blocks/tick
     * (Pixel Gore caps its own shotgun bursts at 0.3). Must be called right before the corpse is added to the world.
     */
    static void knockImpulse(UUID id, float bodyYaw, double dx, double dy, double dz, float speed) {
        if (!knockOk || speed <= 0f) return;
        try {
            Object info = ctorInfo.newInstance(false, bodyYaw, true, 0.0, 18.0, 0.0, dx, dy, dz, speed);
            mHooksPut.invoke(null, id, info);
        } catch (Throwable ignored) { }
    }

    static UUID sourceOf(Entity corpse) {
        try { return (UUID) mSource.invoke(corpse); } catch (Throwable t) { return null; }
    }

    /** Builds a Pixel Gore corpse of {@code from} carrying its CURRENT voxel body (so every injury and missing limb is on the ragdoll). */
    static Entity create(ServerLevel level, LivingEntity from) {
        if (!available()) return null;
        try {
            Object st = mGet.invoke(null, from);
            if (st == null) st = ctorState.newInstance(mFormFor.invoke(null, from));
            Entity c = (Entity) mCreate.invoke(null, level, from, st);
            c.setPos(from.getX(), from.getY() + 0.98, from.getZ()); // same offset Pixel Gore uses for a fresh corpse
            c.addTag(TAG);
            return c;
        } catch (Throwable t) {
            LOG.warn("[revive] could not create Pixel Gore corpse: {}", t.toString());
            return null;
        }
    }

    static void keepAlive(Entity corpse) {
        try { fLife.setInt(corpse, 0); } catch (Throwable ignored) { }
    }

    static Object ragdoll(Entity corpse) {
        try { return fRag.get(corpse); } catch (Throwable t) { return null; }
    }

    /** Pins the given parts (kinematic) for this tick; every part not in the mask stays fully physical (e.g. the head). */
    static boolean pose(Entity corpse, CarryPose.T[] poses, int mask) {
        Object rag = ragdoll(corpse);
        if (rag == null) return false;
        try {
            Vec3 o = corpse.position();
            int[] data = new int[PARTS.length * 7];
            for (int i = 0; i < PARTS.length; i++) {
                if ((mask & (1 << i)) == 0 || poses[i] == null) continue;
                CarryPose.T t = poses[i];
                int n = i * 7;
                data[n] = (int) Math.round((t.t[0] - o.x) * 4096.0);
                data[n + 1] = (int) Math.round((t.t[1] - o.y) * 4096.0);
                data[n + 2] = (int) Math.round((t.t[2] - o.z) * 4096.0);
                for (int k = 0; k < 4; k++) data[n + 3 + k] = Math.round((float) t.q[k] * 32767f);
            }
            CompoundTag tag = new CompoundTag();
            tag.putInt("Mask", mask);
            tag.putIntArray("Data", data);
            mApply.invoke(rag, tag, o);
            mWake.invoke(rag);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Current world position of a point given in a part's local frame, plus the part's front vector. null if unavailable. */
    static double[] worldOf(Entity corpse, int part, double lx, double ly, double lz) {
        Object rag = ragdoll(corpse);
        if (rag == null) return null;
        try {
            Object tr = mTransform.invoke(rag, PARTS[part]);
            if (tr == null) return null;
            Vec3 t = (Vec3) mTrTranslation.invoke(tr);
            Quaternionf q = (Quaternionf) mTrRotation.invoke(tr);
            Vector3f v = q.transform(new Vector3f((float) lx, (float) ly, (float) lz));
            return new double[]{t.x + v.x, t.y + v.y, t.z + v.z};
        } catch (Throwable t) {
            return null;
        }
    }

    /** Current transform of a ragdoll part (used to blend smoothly into / out of a pose). null if unavailable. */
    static CarryPose.T transformOf(Entity corpse, int part) {
        Object rag = ragdoll(corpse);
        if (rag == null) return null;
        try {
            Object tr = mTransform.invoke(rag, PARTS[part]);
            if (tr == null) return null;
            Vec3 t = (Vec3) mTrTranslation.invoke(tr);
            Quaternionf q = (Quaternionf) mTrRotation.invoke(tr);
            return CarryPose.T.fromQuat(t.x, t.y, t.z, q.x, q.y, q.z, q.w);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- client: render the body exactly where we want it
    /** World transform of a part as the renderer currently draws it (client). null if unavailable. */
    static CarryPose.T clientTransform(Entity corpse, int part, float pt) {
        try {
            Vec3 off = (Vec3) mPartOff.invoke(corpse, PARTS[part], pt);
            Quaternionf q = (Quaternionf) mPartRot.invoke(corpse, PARTS[part], pt);
            Vec3 base = corpse.getPosition(pt);
            float f = scaleOf(corpse);
            return CarryPose.T.fromQuat(base.x + off.x * f, base.y + off.y * f, base.z + off.z * f, q.x, q.y, q.z, q.w);
        } catch (Throwable t) {
            return null;
        }
    }

    private static float scaleOf(Entity corpse) {
        try { float f = fScale.getFloat(corpse); return f > 0.05f && f < 20f ? f : 1f; } catch (Throwable t) { return 1f; }
    }

    /**
     * Client only: overwrite the transforms the Pixel Gore renderer reads for every part, so the body is drawn exactly at {@code pose}
     * this frame (no waiting for the server's next sync). {@code o*} is the entity position the renderer will draw at.
     */
    static boolean setClientPose(Entity corpse, CarryPose.T[] pose, double ox, double oy, double oz) {
        try {
            Vec3[] off = (Vec3[]) fCliOff.get(corpse), prevOff = (Vec3[]) fCliPrevOff.get(corpse);
            Quaternionf[] rot = (Quaternionf[]) fCliRot.get(corpse), prevRot = (Quaternionf[]) fCliPrevRot.get(corpse);
            float f = scaleOf(corpse);     // Pixel Gore scales offsets by the body scale when drawing
            for (int i = 0; i < PARTS.length && i < pose.length; i++) {
                CarryPose.T t = pose[i];
                if (t == null) continue;
                Vec3 v = new Vec3((t.t[0] - ox) / f, (t.t[1] - oy) / f, (t.t[2] - oz) / f);
                off[i] = v; prevOff[i] = v;
                rot[i].set((float) t.q[0], (float) t.q[1], (float) t.q[2], (float) t.q[3]);
                prevRot[i].set((float) t.q[0], (float) t.q[1], (float) t.q[2], (float) t.q[3]);
            }
            return true;
        } catch (Throwable t) {
            lastError = "setClientPose: " + t;
            return false;
        }
    }

    // ---------------------------------------------------------------- injuries on the body
    /** pixel-space (Pixel Gore grid) centre of each Revive body part, and the Pixel Gore part ordinal that owns it. */
    private static final double[][] REGION = new double[BodyPart.values().length][];
    static {
        REGION[BodyPart.HEAD.ordinal()] = new double[]{0, 28, 0, 3.5, 0};
        REGION[BodyPart.FACE_LEFT.ordinal()] = new double[]{2.5, 27, -3, 2.5, 0};
        REGION[BodyPart.FACE_RIGHT.ordinal()] = new double[]{-2.5, 27, -3, 2.5, 0};
        REGION[BodyPart.NECK.ordinal()] = new double[]{0, 24, 0, 2.5, 0};
        REGION[BodyPart.TORSO.ordinal()] = new double[]{0, 18, -1, 4.5, 1};
        REGION[BodyPart.ARM_LEFT.ordinal()] = new double[]{6, 18, 0, 3.0, 3};
        REGION[BodyPart.ARM_RIGHT.ordinal()] = new double[]{-6, 18, 0, 3.0, 2};
        REGION[BodyPart.HAND_LEFT.ordinal()] = new double[]{6, 13, 0, 3.0, 3};
        REGION[BodyPart.HAND_RIGHT.ordinal()] = new double[]{-6, 13, 0, 3.0, 2};
        REGION[BodyPart.LEG_LEFT.ordinal()] = new double[]{2, 6, 0, 3.0, 5};
        REGION[BodyPart.LEG_RIGHT.ordinal()] = new double[]{-2, 6, 0, 3.0, 4};
        REGION[BodyPart.FOOT_LEFT.ordinal()] = new double[]{2, 1.5, 0, 2.5, 5};
        REGION[BodyPart.FOOT_RIGHT.ordinal()] = new double[]{-2, 1.5, 0, 2.5, 4};
        // head regions belong to part 0
    }

    /**
     * Makes Revive's gameplay injuries visible on the real Pixel Gore body (and therefore on the ragdoll that is built from it).
     * Idempotent: it only carves while the part still has MORE voxels than the injury level says it should.
     */
    static void syncInjuries(LivingEntity le, InjuryState inj) {
        if (inj == null || !available()) return;
        try {
            Object st = mGet.invoke(null, le);
            if (st == null) return;
            java.util.Random rnd = new java.util.Random(le.getUUID().getLeastSignificantBits());
            boolean carved = false;
            for (BodyPart bp : BodyPart.values()) {
                double dmg = inj.get(bp);
                double[] reg = REGION[bp.ordinal()];
                if (reg == null || dmg <= 0.05) continue;
                int owner = (int) reg[4];
                double target = 1.0 - Math.min(0.9, dmg * 0.75);
                if (inj.isMissing(bp)) target = 0.0;
                int guard = 0;
                while (guard++ < 14 && ((Float) mFraction.invoke(st, PARTS[owner])) > target + 0.02) {
                    double r = inj.isMissing(bp) ? reg[3] + 2.5 : reg[3] * (0.55 + 0.35 * dmg);
                    double jx = (rnd.nextDouble() - 0.5) * reg[3], jy = (rnd.nextDouble() - 0.5) * reg[3], jz = (rnd.nextDouble() - 0.5) * reg[3];
                    mCarve.invoke(st, reg[0] + jx, reg[1] + jy, reg[2] + jz, r);
                    carved = true;
                }
            }
            if (carved) fDirty.setBoolean(st, true);
        } catch (Throwable t) {
            LOG.debug("[revive] injury sync failed: {}", t.toString());
        }
    }

    // ---------------------------------------------------------------- client camera
    private static final Map<UUID, Entity> CAM_CACHE = new WeakHashMap<>();

    /** Camera inside the Pixel Gore ragdoll's head. {x,y,z,yaw,pitch,roll} or null. Client side. */
    /**
     * The Pixel Gore corpse built from {@code owner} that lies NEAREST to {@code near} (the downed entity follows its ragdoll, so this is the
     * live one even if the same player left older corpses elsewhere). Client side: entity tags are not synced to clients, so we go by the
     * source UUID that Pixel Gore sends in the corpse's spawn data.
     */
    static Entity findCorpse(Iterable<Entity> entities, UUID owner, Vec3 near) {
        if (!available()) return null;
        Entity c = CAM_CACHE.get(owner);
        if (c != null && !c.isRemoved() && (near == null || c.position().distanceToSqr(near) < 36.0)) return c;
        c = null;
        double best = Double.MAX_VALUE;
        for (Entity e : entities) {
            if (!cCorpse.isInstance(e) || !owner.equals(sourceOf(e))) continue;
            double d = near == null ? 0 : e.position().distanceToSqr(near);
            if (d < best) { best = d; c = e; }
        }
        if (c == null) { CAM_CACHE.remove(owner); return null; }
        CAM_CACHE.put(owner, c);
        return c;
    }

    /** last reflection problem seen on the client, for the log */
    static volatile String lastError;

    /** Interpolated centre of the Pixel Gore ragdoll that belongs to {@code owner}; null if none. Client side. */
    static Vec3 corpseCenter(Iterable<Entity> entities, UUID owner, float pt, Vec3 near) {
        if (!available()) return null;
        Entity c = findCorpse(entities, owner, near);
        return c == null ? null : c.getPosition(pt);
    }

    static double[] headCamera(Iterable<Entity> entities, UUID owner, float pt, Vec3 near) {
        if (!available()) return null;
        try {
            Entity c = findCorpse(entities, owner, near);
            if (c == null) return null;
            Object head = PARTS[CarryPose.HEAD];
            Vec3 off = (Vec3) mPartOff.invoke(c, head, pt);
            Quaternionf q = (Quaternionf) mPartRot.invoke(c, head, pt);
            Vec3 base = c.getPosition(pt).add(off);
            Vector3f eye = q.transform(new Vector3f(0f, 0.78f, -0.27f));   // just outside the front face of the head, at eye height
            Vector3f f = q.transform(new Vector3f(0f, 0f, -1f)), u = q.transform(new Vector3f(0f, 1f, 0f));
            return HeadCam.fromBasis(new double[]{base.x + eye.x, base.y + eye.y, base.z + eye.z}, new double[]{f.x, f.y, f.z}, new double[]{u.x, u.y, u.z});
        } catch (Throwable t) {
            return null;
        }
    }

    static void clearClientCache() { CAM_CACHE.clear(); }
}
