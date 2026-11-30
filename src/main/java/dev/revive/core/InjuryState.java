package dev.revive.core;

import java.util.Arrays;

/** Per-part damage (0..1) and severed flags. Pure data + derived gameplay effects; no Minecraft types. */
public final class InjuryState {
    private static final BodyPart[] PARTS = BodyPart.values();
    private final float[] damage = new float[PARTS.length];
    private final boolean[] severed = new boolean[PARTS.length];

    public void damage(BodyPart part, float amount) {
        if (!(amount > 0f)) return;
        int i = part.ordinal();
        damage[i] = Math.min(1f, damage[i] + amount);
        if (part.canSever() && damage[i] >= 1f) severed[i] = true;
    }

    /** lateral: -1 = left edge of face, +1 = right edge, ~0 splits across both sides. */
    public void damageFace(float lateral, float amount) {
        float left = Math.max(0f, Math.min(1f, (0.15f - lateral) / 0.3f));
        damage(BodyPart.FACE_LEFT, amount * left);
        damage(BodyPart.FACE_RIGHT, amount * (1f - left));
    }

    public void sever(BodyPart part) {
        if (!part.canSever()) return;
        severed[part.ordinal()] = true;
        damage[part.ordinal()] = 1f;
    }

    public float get(BodyPart part) { return damage[part.ordinal()]; }

    public boolean isMissing(BodyPart part) {
        for (BodyPart p = part; p != null; p = p.parent()) if (severed[p.ordinal()]) return true;
        return false;
    }

    public boolean isInjured() {
        for (float d : damage) if (d > 0f) return true;
        return false;
    }

    public float leftVisionBlur() { return damage[BodyPart.FACE_LEFT.ordinal()]; }
    public float rightVisionBlur() { return damage[BodyPart.FACE_RIGHT.ordinal()]; }

    /** First-person visibility of a hand: gone once the hand or its arm is severed. */
    public boolean handVisible(boolean left) {
        return !isMissing(left ? BodyPart.HAND_LEFT : BodyPart.HAND_RIGHT);
    }

    public float legFunction(boolean left) {
        BodyPart leg = left ? BodyPart.LEG_LEFT : BodyPart.LEG_RIGHT;
        BodyPart foot = left ? BodyPart.FOOT_LEFT : BodyPart.FOOT_RIGHT;
        if (isMissing(leg)) return 0f;
        float f = 1f - 0.8f * get(leg);
        f *= isMissing(foot) ? 0.6f : 1f - 0.3f * get(foot);
        return f;
    }

    public float speedMultiplier() {
        return Math.max(0.15f, 0.5f * (legFunction(true) + legFunction(false)));
    }

    public boolean mustCrawl(float threshold) {
        return Math.min(legFunction(true), legFunction(false)) < threshold;
    }

    // --- sync / persistence helpers ---
    public float[] damageArray() { return damage.clone(); }

    public long severedMask() {
        long m = 0;
        for (int i = 0; i < severed.length; i++) if (severed[i]) m |= 1L << i;
        return m;
    }

    public void load(float[] dmg, long mask) {
        for (int i = 0; i < PARTS.length; i++) {
            damage[i] = i < dmg.length ? Math.max(0f, Math.min(1f, dmg[i])) : 0f;
            severed[i] = (mask & (1L << i)) != 0;
        }
    }

    public void clear() { Arrays.fill(damage, 0f); Arrays.fill(severed, false); }
}
