package dev.revive.core;

public final class ReviveConfig {
    public int downedSeconds = 150;
    public int reviveSeconds = 20;
    public int recoverySeconds = 5;
    public int zombieHitPenaltySeconds = 10;
    public double carryPenalty = 0.40;
    public double interactionDistance = 3.0;
    public double reviveHealthFraction = 0.30;
    public float crawlThreshold = 0.25f;
    public boolean timerRunsOffline = false;

    // --- temporary ragdoll ("knockdown"): you survive, fall over for a few seconds, and get up by yourself ---
    public boolean knockdownEnabled = true;
    public double fallKnockdownBlocks = 10.0;     // fall further than this (and survive) -> ragdoll
    public int knockdownMinSeconds = 3, knockdownMaxSeconds = 5;
    public double gunBurstDamage = 8.0;           // damage from gun hits within ~3 ticks (a shotgun blast) that knocks you down
    public double gunSingleHitDamage = 10.0;      // or one heavy gun hit
    public double explosionKnockdownDamage = 6.0;
    public double vehicleMinSpeed = 0.30;         // blocks per tick (6 blocks/s) a moving vehicle needs to send you flying
    public int knockdownCooldownSeconds = 3;      // after getting up you cannot be knocked down again for this long

    public int downedTicks() { return downedSeconds * 20; }
    public int reviveTicks() { return reviveSeconds * 20; }
    public int recoveryTicks() { return recoverySeconds * 20; }
    public int zombieHitPenaltyTicks() { return zombieHitPenaltySeconds * 20; }
    public int knockdownCooldownTicks() { return knockdownCooldownSeconds * 20; }
}
