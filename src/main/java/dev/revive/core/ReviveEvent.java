package dev.revive.core;

import java.util.UUID;

/** Emitted by ReviveManager; the Forge layer drains these each tick and performs effects/sync. */
public record ReviveEvent(Type type, UUID subject, UUID other, String detail) {
    public enum Type { DOWNED, DIED, REVIVE_STARTED, REVIVE_CANCELLED, REVIVED, CARRY_STARTED, CARRY_ENDED }
}
