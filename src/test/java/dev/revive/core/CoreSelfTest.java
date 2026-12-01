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

        // 8. ragdoll
        Ragdoll.World flat = (pp, r) -> { if (pp[1] - r < 0) { pp[1] = r; return 3; } return 0; };
        Ragdoll rg = new Ragdoll(0, 0, 0, 30, 0.2, 0, 0.05);
        for (int t = 0; t < 400; t++) rg.step(flat);
        double[] prev = new double[33]; for (int q = 0; q < 33; q++) prev[q] = rg.get(q / 3, q % 3);
        rg.step(flat);
        double moved = 0, finite = 0;
        for (int q = 0; q < 33; q++) { double cur = rg.get(q / 3, q % 3); moved = Math.max(moved, Math.abs(cur - prev[q])); if (Double.isNaN(cur) || Double.isInfinite(cur)) finite++; }
        check(finite == 0, "ragdoll finite");
        check(moved < 0.01, "ragdoll comes to rest (moved " + moved + ")");
        for (int q = 0; q < Ragdoll.COUNT; q++) check(rg.get(q, 1) >= Ragdoll.radius(q) - 1e-6, "ragdoll particle above ground " + q);
        double nl = Math.sqrt(Math.pow(rg.get(Ragdoll.N,0)-rg.get(Ragdoll.P,0),2)+Math.pow(rg.get(Ragdoll.N,1)-rg.get(Ragdoll.P,1),2)+Math.pow(rg.get(Ragdoll.N,2)-rg.get(Ragdoll.P,2),2));
        check(Math.abs(nl - 0.75 * Ragdoll.K) < 0.02, "torso length kept (" + nl + ")");
        double al = Math.sqrt(Math.pow(rg.get(Ragdoll.SL,0)-rg.get(Ragdoll.AL,0),2)+Math.pow(rg.get(Ragdoll.SL,1)-rg.get(Ragdoll.AL,1),2)+Math.pow(rg.get(Ragdoll.SL,2)-rg.get(Ragdoll.AL,2),2));
        check(Math.abs(al - 0.625 * Ragdoll.K) < 0.02, "arm length kept (" + al + ")");
        check(Math.hypot(rg.get(Ragdoll.P, 0), rg.get(Ragdoll.P, 2)) < 6, "ragdoll slide is bounded");

        Ragdoll pg = new Ragdoll(0, 5, 0, 0, 0, 0, 0);
        double nlen = 0.75 * Ragdoll.K;
        for (int t = 0; t < 200; t++) {
            pg.clearPins();
            pg.setPin(Ragdoll.P, 0, 5 + 0.75 * Ragdoll.K, 0); pg.setPin(Ragdoll.N, 0, 5 + 1.5 * Ragdoll.K, 0);
            pg.step(flat);
        }
        check(Math.abs(pg.get(Ragdoll.N, 1) - (5 + 1.5 * Ragdoll.K)) < 1e-6, "pin holds particle");
        check(pg.get(Ragdoll.FL, 1) < pg.get(Ragdoll.P, 1), "pinned body dangles");

        Ragdoll dg = new Ragdoll(0, 0, 0, 0, 0, 0, 0);
        for (int t = 0; t < 200; t++) {
            dg.clearPins();
            dg.setPin(Ragdoll.AL, 0.05 * t + 0.25, 0.9, 0); dg.setPin(Ragdoll.AR, 0.05 * t - 0.25, 0.9, 0);
            dg.step(flat);
        }
        check(dg.get(Ragdoll.P, 0) < 0.05 * 200 && dg.get(Ragdoll.P, 0) > 3, "dragged body follows behind the hands");
        check(!Double.isNaN(dg.get(Ragdoll.H, 1)), "drag finite");

        Ragdoll st = new Ragdoll(0, 0, 0, 90, 0, 0, 0);
        float[] fl = new float[33]; st.toFloats(fl);
        double[] cam = RagdollMath.camera(fl);
        check(Math.abs(cam[3] - 90) < 1 && Math.abs(cam[4]) < 1 && Math.abs(cam[5]) < 1, "standing camera yaw/pitch/roll");
        check(cam[1] > 1.4, "camera is at head height");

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
        
        // 8. carry / drag poses for the Pixel Gore ragdoll + arm IK
        for (double yaw : new double[]{0, 37, 90, 180, -120}) {
            double[] f = CarryPose.forward(yaw), r = CarryPose.right(yaw);
            double cx = 10.5, cy = 64, cz = -3.25;
            CarryPose.T[] p = CarryPose.carry(cx, cy, cz, yaw);
            double[][] hipC = {p[CarryPose.TORSO].apply(0, -0.25, 0)};
            double[] rel = {hipC[0][0] - cx, hipC[0][1] - cy, hipC[0][2] - cz};
            check(Math.abs(rel[1] - 1.34) < 1e-9 && Math.abs(CarryPose.dot(rel, f) + 0.27) < 1e-9 && Math.abs(CarryPose.dot(rel, r)) < 1e-9, "carry: hips sit on the upper back (yaw " + yaw + ")");
            double[] up = p[CarryPose.TORSO].up();
            check(up[1] > 0.97 && CarryPose.dot(up, f) < 0, "carry: torso upright, leaning slightly back");
            check(CarryPose.dot(p[CarryPose.TORSO].front(), f) > 0.97, "carry: rider faces the carrier's facing");
            for (int side = 0; side < 2; side++) {
                double sx = side == 0 ? 1 : -1;
                int arm = side == 0 ? CarryPose.ARM_R : CarryPose.ARM_L, leg = side == 0 ? CarryPose.LEG_R : CarryPose.LEG_L;
                double[] sj = p[CarryPose.TORSO].apply(sx * 0.375, 0.5, 0), sa = p[arm].apply(sx * 0.375, 0.5, 0);
                double[] hj = p[CarryPose.TORSO].apply(sx * 0.125, -0.25, 0), hl = p[leg].apply(sx * 0.125, -0.25, 0);
                check(CarryPose.dot(CarryPose.sub(sj, sa), CarryPose.sub(sj, sa)) < 1e-18, "carry: shoulder joint shared");
                check(CarryPose.dot(CarryPose.sub(hj, hl), CarryPose.sub(hj, hl)) < 1e-18, "carry: hip joint shared");
                double[] hand = p[arm].apply(sx * 0.375, -0.25, 0);
                double[] hr = {hand[0] - cx, hand[1] - cy, hand[2] - cz};
                check(hr[1] > 1.30 && hr[1] < 1.60 && Math.abs(CarryPose.dot(hr, r) - sx * 0.30) < 0.12 && Math.abs(CarryPose.dot(hr, f)) < 0.2, "carry: hand rests on the carrier's shoulder");
                double[] foot = p[leg].apply(sx * 0.125, -1.0, 0);
                double[] fr = {foot[0] - cx, foot[1] - cy, foot[2] - cz};
                check(fr[1] > 0.55 && fr[1] < 1.0 && CarryPose.dot(fr, f) > 0.05 && Math.abs(CarryPose.dot(fr, r)) > 0.25, "carry: legs hang over the chest, outside the arms");
                check(Math.abs(Math.sqrt(CarryPose.dot(p[leg].up(), p[leg].up())) - 1) < 1e-9, "carry: leg basis normalised");
            }
            double qn = 0; for (int k = 0; k < 4; k++) qn += p[CarryPose.TORSO].q[k] * p[CarryPose.TORSO].q[k];
            check(Math.abs(qn - 1) < 1e-9 && p[CarryPose.HEAD] == null, "carry: unit quaternion, head left free");
            // drag
            double[] hl = CarryPose.dragHand(cx, cy, cz, yaw, false), hr2 = CarryPose.dragHand(cx, cy, cz, yaw, true);
            double[] d = {hr2[0] - hl[0], hr2[1] - hl[1], hr2[2] - hl[2]};
            check(Math.abs(CarryPose.dot(d, r) - 0.54) < 1e-9 && Math.abs(CarryPose.dot(CarryPose.sub(hl, new double[]{cx, cy, cz}), f) + 0.42) < 1e-9, "drag: hands behind the puller, shoulder width apart");
            double[] shoulderBody = {hl[0] - f[0] * 0.5, hl[1] - 0.1, hl[2] - f[2] * 0.5};
            CarryPose.T da = CarryPose.dragArm(true, hr2, shoulderBody, f);
            double[] tip = da.apply(0.375, -0.25, 0);
            check(Math.abs(tip[0] - hr2[0]) < 1e-9 && Math.abs(tip[1] - hr2[1]) < 1e-9 && Math.abs(tip[2] - hr2[2]) < 1e-9, "drag: wrist is exactly in the puller's hand");
            // arm IK: puller reaches back-and-down to the hand points
            for (boolean left : new boolean[]{true, false}) {
                double[] sh = ArmIk.shoulder(cx, cy, cz, yaw, left), tg = CarryPose.dragHand(cx, cy, cz, yaw, !left);
                float[] ang = ArmIk.solve(sh, tg, yaw, left);
                double[] dir = ArmIk.tipDirection(ang[0], ang[1], ang[2]);
                double y = Math.toRadians(yaw);
                double[] lv = {Math.cos(y), 0, Math.sin(y)}, fv = {-Math.sin(y), 0, Math.cos(y)};
                double dx = tg[0] - sh[0], dy = tg[1] - sh[1], dz = tg[2] - sh[2], l = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double[] want = {(dx * lv[0] + dz * lv[2]) / l, -dy / l, -(dx * fv[0] + dz * fv[2]) / l};
                check(Math.abs(dir[0] - want[0]) < 1e-5 && Math.abs(dir[1] - want[1]) < 1e-5 && Math.abs(dir[2] - want[2]) < 1e-5, "ik: arm points at the wrist (yaw " + yaw + ")");
                check(l > 0.45 && l < 0.80, "ik: wrist is within arm reach (" + l + ")");
            }
        }
        float[] straight = ArmIk.solve(new double[]{0, 1.375, 0}, new double[]{0, 0.375, 0}, 0, true);
        check(Math.abs(straight[0]) < 1e-6 && Math.abs(straight[2]) < 1e-6, "ik: target straight down = rest pose");
        float[] fwd = ArmIk.solve(new double[]{0, 1.375, 0}, new double[]{0, 1.375, 0.75}, 0, false);
        check(Math.abs(fwd[0] + Math.PI / 2) < 1e-5, "ik: target straight ahead = arm raised forward (xRot -90)");
System.out.println("ALL OK (" + passed + " checks)");
    }
}
