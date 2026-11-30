package dev.revive.core;

public enum BodyPart {
    HEAD, FACE_LEFT, FACE_RIGHT, NECK, TORSO,
    ARM_LEFT, ARM_RIGHT, HAND_LEFT, HAND_RIGHT,
    LEG_LEFT, LEG_RIGHT, FOOT_LEFT, FOOT_RIGHT;

    public boolean canSever() {
        switch (this) {
            case ARM_LEFT: case ARM_RIGHT: case HAND_LEFT: case HAND_RIGHT:
            case LEG_LEFT: case LEG_RIGHT: case FOOT_LEFT: case FOOT_RIGHT: return true;
            default: return false;
        }
    }

    /** Part that carries this one (a severed arm takes the hand with it). */
    public BodyPart parent() {
        switch (this) {
            case HAND_LEFT: return ARM_LEFT;
            case HAND_RIGHT: return ARM_RIGHT;
            case FOOT_LEFT: return LEG_LEFT;
            case FOOT_RIGHT: return LEG_RIGHT;
            default: return null;
        }
    }
}
