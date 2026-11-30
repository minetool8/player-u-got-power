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

    public int downedTicks() { return downedSeconds * 20; }
    public int reviveTicks() { return reviveSeconds * 20; }
    public int recoveryTicks() { return recoverySeconds * 20; }
    public int zombieHitPenaltyTicks() { return zombieHitPenaltySeconds * 20; }
}
