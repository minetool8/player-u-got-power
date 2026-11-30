package dev.revive.core;

import java.util.*;
import dev.revive.core.ReviveManager.Result;

public final class CoreSelfTest {
    static int passed = 0;
    static void check(boolean ok, String name) {
        if (!ok) { System.out.println("FAIL: " + name); System.exit(1); }
        passed++;
    }
    static UUID id(int n) { return new UUID(0, n); }
    static ReviveManager mgr(int n) {
        ReviveManager m = new ReviveManager(new ReviveConfig());
        for (int i = 0; i < n; i++) m.register(id(i));
        return m;
    }
    static void ticks(ReviveManager m, int n) { for (int i = 0; i < n; i++) m.tick(); }

    public static void main(String[] a) {
        ReviveConfig c = new ReviveConfig();
        UUID A = id(0), B = id(1), C = id(2);

        // 1. downed timer + heart
        ReviveManager m = mgr(3);
        check(m.down(A), "down ok");
        check(!m.down(A), "cannot down twice");
        check(m.heartFraction(A) == 1f, "heart full at start");
        ticks(m, 1500);
        check(Math.abs(m.heartFraction(A) - 0.5f) < 1e-6, "heart half at 75s");
        ticks(m, 1499);
        check(m.isDowned(A), "still downed at 149.95s");
        ticks(m, 1);
        check(m.lifeState(A) == LifeState.DEAD && m.heartFraction(A) == 0f, "dies at 150s");

        // 2. zombie attacks shorten timer
        m = mgr(3); m.down(A);
        m.applyAttack(A, c.zombieHitPenaltyTicks());
        check(m.downedTicksLeft(A) == 3000 - 200, "attack reduces timer by 10s");
        for (int i = 0; i < 14; i++) m.applyAttack(A, c.zombieHitPenaltyTicks());
        check(m.lifeState(A) == LifeState.DEAD, "attacks can kill");
        check(!m.applyAttack(B, 100), "cannot attack-penalise normal actor");

        // 3. revive: 20s, injuries preserved
        m = mgr(3); m.injury(A).sever(BodyPart.HAND_LEFT); m.injury(A).damageFace(-1f, 0.7f);
        m.down(A);
        check(m.startRevive(B, A, 5.0) == Result.TOO_FAR, "revive too far");
        check(m.startRevive(B, A, 1.0) == Result.OK, "revive start");
        check(m.startRevive(C, A, 1.0) == Result.BUSY, "second rescuer busy");
        for (int i = 0; i < 399; i++) m.updateRevive(B, true, 1.0);
        check(m.isDowned(A), "not revived at 19.95s");
        check(Math.abs(m.reviveProgress(A) - 399f / 400f) < 1e-6, "progress bar value");
        m.updateRevive(B, true, 1.0);
        check(m.lifeState(A) == LifeState.NORMAL, "revived at 20s");
        check(!m.injury(A).handVisible(true) && m.injury(A).leftVisionBlur() > 0.6f, "injuries persist through revive");
        check(m.isRecovering(A), "recovery period applied");
        ticks(m, c.recoveryTicks());
        check(!m.isRecovering(A), "recovery ends");
        check(m.checkInvariants() == null, "invariants after revive");

        // 3b. revive cancels
        for (String how : new String[]{"release", "away", "hit", "rescuerDies", "rescuerDowned", "targetDisconnect"}) {
            m = mgr(3); m.down(A); m.startRevive(B, A, 1);
            for (int i = 0; i < 100; i++) m.updateRevive(B, true, 1);
            switch (how) {
                case "release": m.updateRevive(B, false, 1); break;
                case "away": m.updateRevive(B, true, 9); break;
                case "hit": m.notifyHit(B); break;
                case "rescuerDies": m.kill(B); break;
                case "rescuerDowned": m.down(B); break;
                default: m.setOnline(A, false);
            }
            check(m.reviveProgress(A) == 0f && m.startRevive(C, A, 1) == (how.equals("targetDisconnect") ? Result.INVALID : Result.OK),
                    "revive cancelled by " + how);
            check(m.checkInvariants() == null, "invariants after cancel " + how);
        }

        // 3c. cure + reset + accessors
        m = mgr(3); m.down(A); m.startRevive(B, A, 1);
        check(m.reviving(B).equals(A) && m.revivedBy(A).equals(B), "revive accessors");
        check(m.downedIds().contains(A) && m.downedIds().size() == 1, "downedIds");
        check(m.cure(A) && m.lifeState(A) == LifeState.NORMAL && m.reviving(B) == null, "cure clears links");
        check(!m.cure(A), "cure only works when downed");
        m.reset();
        check(m.lifeState(A) == LifeState.NORMAL && m.downedIds().isEmpty(), "reset");

        // 4. carry
        m = mgr(3); m.down(A);
        check(m.startCarry(B, A, 1.0) == Result.OK, "carry start");
        check(Math.abs(m.speedMultiplier(B) - 0.6) < 1e-9, "carry slows 40%");
        check(!m.canSprint(B) && !m.canJump(B), "no sprint/jump while carrying");
        check(m.startRevive(C, A, 1) == Result.INVALID, "cannot revive a carried player");
        m.down(C);
        check(m.startCarry(B, C, 1) == Result.INVALID, "cannot carry two");
        ticks(m, 100);
        check(m.downedTicksLeft(A) == 2900, "timer continues while carried");
        check(m.dismount(A) && m.isDowned(A) && !m.isCarried(A) && !m.isCarrying(B), "carried can dismount");
        m.startCarry(B, A, 1);
        check(m.stopCarry(B) && m.speedMultiplier(B) == 1.0, "carrier can put down");
        m.startCarry(B, A, 1); m.kill(B);
        check(m.isDowned(A) && !m.isCarried(A), "carrier death releases carried");
        m = mgr(3); m.down(A); m.startCarry(B, A, 1); m.down(B);
        check(m.isDowned(A) && !m.isCarried(A), "carrier downed releases carried");
        m = mgr(3); m.down(A); m.startCarry(B, A, 1); m.kill(A);
        check(!m.isCarrying(B) && m.speedMultiplier(B) == 1.0, "carried death frees carrier");
        m = mgr(3); m.down(A); m.startCarry(B, A, 1); m.setOnline(A, false);
        check(!m.isCarrying(B), "carried disconnect frees carrier");
        m = mgr(3); m.down(A); m.startCarry(B, A, 1); m.invalidate(B, "dimension change");
        check(m.isDowned(A) && !m.isCarried(A), "dimension change releases");
        check(m.checkInvariants() == null, "invariants after carry cases");

        // 5. offline downed timer pauses, restore works
        m = mgr(3); m.down(A); m.setOnline(A, false); ticks(m, 500);
        check(m.downedTicksLeft(A) == 3000, "timer paused offline");
        m.restoreDowned(B, 1234, 3000);
        check(m.downedTicksLeft(B) == 1234 && m.isDowned(B), "restore downed");

        // 6. injuries
        InjuryState i = new InjuryState();
        i.damageFace(-0.9f, 0.5f);
        check(i.leftVisionBlur() > 0.49f && i.rightVisionBlur() == 0f, "left face hit blurs left");
        i.damageFace(0.9f, 0.4f);
        check(i.rightVisionBlur() > 0.39f, "right face hit blurs right");
        i.damage(BodyPart.HAND_RIGHT, 1f);
        check(!i.handVisible(false) && i.handVisible(true), "destroyed hand hidden");
        i.sever(BodyPart.ARM_LEFT);
        check(!i.handVisible(true), "severed arm hides hand");
        check(i.speedMultiplier() == 1f && !i.mustCrawl(0.25f), "arms do not affect movement");
        i.damage(BodyPart.LEG_LEFT, 0.9f);
        check(i.speedMultiplier() < 0.7f, "leg injury slows");
        i.damage(BodyPart.LEG_RIGHT, 1f);
        check(i.mustCrawl(0.25f), "severed leg + wounded leg forces crawl");
        InjuryState j = new InjuryState(); j.load(i.damageArray(), i.severedMask());
        check(j.severedMask() == i.severedMask() && j.get(BodyPart.LEG_LEFT) == i.get(BodyPart.LEG_LEFT), "sync round-trip");

        // 7. fuzz: random operations must never violate invariants
        Random rnd = new Random(12345);
        m = mgr(6);
        for (int step = 0; step < 300000; step++) {
            UUID x = id(rnd.nextInt(6)), y = id(rnd.nextInt(6));
            switch (rnd.nextInt(16)) {
                case 0: m.down(x); break;
                case 1: m.kill(x); break;
                case 2: m.respawn(x); break;
                case 3: m.startCarry(x, y, rnd.nextInt(5)); break;
                case 4: m.stopCarry(x); break;
                case 5: m.dismount(x); break;
                case 6: m.startRevive(x, y, rnd.nextInt(5)); break;
                case 7: case 8: m.updateRevive(x, rnd.nextInt(10) != 0, rnd.nextInt(5)); break;
                case 9: m.notifyHit(x); break;
                case 10: m.applyAttack(x, rnd.nextInt(400)); break;
                case 11: m.invalidate(x, "fuzz"); break;
                case 12: m.setOnline(x, rnd.nextBoolean()); break;
                case 13: m.restoreDowned(x, 1 + rnd.nextInt(3000), 3000); break;
                default: ticks(m, rnd.nextInt(40));
            }
            String bad = m.checkInvariants();
            if (bad != null) { System.out.println("FAIL: fuzz step " + step + ": " + bad); System.exit(1); }
            m.drainEvents();
        }
        check(true, "fuzz 300k ops");
        System.out.println("ALL OK (" + passed + " checks)");
    }
}
