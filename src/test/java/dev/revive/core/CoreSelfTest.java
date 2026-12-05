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
        
        // 8. back carry (reference screenshot), wrist drag, head look, blends, arm IK
        for (int style = 0; style < 3; style++) {
        CarryPose.ARM_STYLE = style;
        for (double yaw : new double[]{0, 37, 90, 180, -120}) {
            double[] f = CarryPose.forward(yaw), r = CarryPose.right(yaw);
            double cx = 10.5, cy = 64, cz = -3.25;
            double[] CC = {cx, cy, cz};
            CarryPose.T[] p = CarryPose.carry(cx, cy, cz, yaw, yaw, 0);
            CarryPose.T torso = p[CarryPose.TORSO];
            double[] hip = torso.apply(0, -0.25, 0), sh = torso.apply(0, 0.5, 0);
            double[] hr = CarryPose.sub(hip, CC), sr = CarryPose.sub(sh, CC);
            check(Math.abs(hr[1] - 0.88) < 1e-9 && Math.abs(CarryPose.dot(hr, f) + 0.25) < 1e-9 && Math.abs(CarryPose.dot(hr, r)) < 1e-9, "carry: pelvis at the carrier's waist, directly behind (yaw " + yaw + ")");
            double[] chest = CarryPose.add(sr, CarryPose.mul(torso.front(), 0.125));
            check(CarryPose.dot(chest, f) > -0.14 && CarryPose.dot(chest, f) < -0.11, "carry: chest flat against the carrier's back");
            check(sr[1] > 1.5 && sr[1] < 1.75, "carry: rider's shoulders level with the carrier's shoulders");
            check(torso.up()[1] > 0.99 && CarryPose.dot(torso.front(), f) > 0.99, "carry: rider upright, facing the carrier's back");
            for (int side = 0; side < 2; side++) {
                double sx = side == 0 ? 1 : -1;
                int arm = side == 0 ? CarryPose.ARM_R : CarryPose.ARM_L, leg = side == 0 ? CarryPose.LEG_R : CarryPose.LEG_L;
                double[] sj = torso.apply(sx * 0.375, 0.5, 0), sa = p[arm].apply(sx * 0.375, 0.5, 0);
                check(CarryPose.dot(CarryPose.sub(sj, sa), CarryPose.sub(sj, sa)) < 1e-18, "carry: shoulder joint shared");
                double[] hand = p[arm].apply(sx * 0.375, -0.25, 0);
                double[] hh = CarryPose.sub(hand, CC);
                if (style == 2) check(hh[1] > 1.45 && hh[1] < 1.75 && CarryPose.dot(hh, f) > 0.3 && Math.abs(CarryPose.dot(hh, r) * sx - 0.375) < 0.1, "carry: arms straight forward, resting on top of the carrier's shoulders");
                else if (style == 1) check(hh[1] > 0.85 && hh[1] < 1.15 && CarryPose.dot(hh, r) * sx > 0.45 && Math.abs(CarryPose.dot(hh, f)) < 0.2, "carry: hands hold the carrier's hips from behind");
                else check(hh[1] > 1.0 && hh[1] < 1.4 && CarryPose.dot(hh, f) > 0.2, "carry: arms drape over the shoulders, hands in front");
                double[] foot = p[leg].apply(sx * 0.125, -1.0, 0), top = p[leg].apply(sx * 0.125, -0.25, 0);
                double[] fr = CarryPose.sub(foot, CC), tr = CarryPose.sub(top, CC);
                check(Math.abs(CarryPose.dot(tr, r) * sx - 0.32) < 1e-9 && Math.abs(tr[1] - 0.88) < 1e-9, "carry: legs start at the sides of the pelvis, straddling the carrier");
                check(CarryPose.dot(fr, f) > 0.35 && CarryPose.dot(fr, r) * sx > 0.3 && Math.abs(fr[1] - 0.88) < 0.2, "carry: legs stretch straight forward at waist height (sitting pose)");
                check(tr[1] - fr[1] > 0.05 && tr[1] - fr[1] < 0.3, "carry: knees just below the pelvis");
                for (double s2 = 0; s2 <= 0.75; s2 += 0.05) {
                    double[] pt = CarryPose.sub(p[leg].apply(sx * 0.125, -0.25 - s2, 0), CC);
                    if (Math.abs(CarryPose.dot(pt, f)) < 0.12 && pt[1] > 0.6 && pt[1] < 1.4) check(Math.abs(CarryPose.dot(pt, r)) > 0.19, "carry: thigh does not pass through the carrier's torso");
                }
            }
            CarryPose.T hd = CarryPose.carry(cx, cy, cz, yaw, yaw + 60, 20)[CarryPose.HEAD];
            CarryPose.T hdef = CarryPose.carry(cx, cy, cz, yaw, yaw, 0)[CarryPose.HEAD];
            check(CarryPose.dot(hdef.front(), f) > 0.99 && Math.abs(hdef.front()[1]) < 0.05, "head: default looks straight ahead, upright");
            check(CarryPose.dot(CarryPose.sub(hd.apply(0, 0.5, 0), sh), CarryPose.sub(hd.apply(0, 0.5, 0), sh)) < 1e-18, "head: stays attached at the neck");
            check(CarryPose.dot(hd.front(), CarryPose.forward(yaw + 60)) > 0.7 && hd.front()[1] < -0.25, "head: follows the rider's look (60 deg left, down)");
            CarryPose.T hc = CarryPose.carry(cx, cy, cz, yaw, yaw + 170, 0)[CarryPose.HEAD];
            check(CarryPose.dot(hc.front(), CarryPose.forward(yaw + 80)) > 0.97, "head: yaw clamped at +-80 deg");
            CarryPose.T hn = CarryPose.carry(cx, cy, cz, yaw, yaw - 80, 0)[CarryPose.HEAD];
            check(CarryPose.dot(hn.front(), CarryPose.forward(yaw - 80)) > 0.97, "head: can look the other way too");
            double qn = 0; for (int k = 0; k < 4; k++) qn += torso.q[k] * torso.q[k];
            check(Math.abs(qn - 1) < 1e-9, "carry: unit quaternion");
            // blend
            CarryPose.T ta = CarryPose.carry(cx, cy, cz, yaw, yaw, 0)[CarryPose.TORSO], tb = CarryPose.carry(cx + 1, cy, cz, yaw + 50, yaw, 0)[CarryPose.TORSO];
            CarryPose.T m0 = CarryPose.blend(ta, tb, 0), m1 = CarryPose.blend(ta, tb, 1), mh = CarryPose.blend(ta, tb, 0.5);
            check(Math.abs(m0.t[0] - ta.t[0]) < 1e-9 && Math.abs(m1.t[0] - tb.t[0]) < 1e-9 && Math.abs(mh.t[0] - (ta.t[0] + tb.t[0]) / 2) < 1e-9, "blend: endpoints and midpoint");
            check(CarryPose.dot(m1.up(), tb.up()) > 0.999999 && CarryPose.dot(m1.front(), tb.front()) > 0.999999 && CarryPose.dot(mh.front(), ta.front()) > 0.9, "blend: rotation reaches the target smoothly");
            CarryPose.T rt = CarryPose.T.fromQuat(ta.t[0], ta.t[1], ta.t[2], ta.q[0], ta.q[1], ta.q[2], ta.q[3]);
            double[] pa = ta.apply(0.3, 0.2, -0.1), pb = rt.apply(0.3, 0.2, -0.1);
            check(Math.abs(pa[0] - pb[0]) + Math.abs(pa[1] - pb[1]) + Math.abs(pa[2] - pb[2]) < 1e-9, "quaternion round trip");
            // carrier's hands hold the rider's thighs, within arm reach
            for (boolean right : new boolean[]{true, false}) {
                double[] shd = ArmIk.shoulder(cx, cy, cz, yaw, !right), th = CarryPose.carrierHand(cx, cy, cz, yaw, right);
                double l = Math.sqrt(CarryPose.dot(CarryPose.sub(th, shd), CarryPose.sub(th, shd)));
                check(l > 0.45 && l < 0.85, "carrier hands reach under the rider's thighs (" + l + ")");
                double[] sd = CarryPose.carry(cx, cy, cz, yaw, yaw, 0)[right ? CarryPose.LEG_R : CarryPose.LEG_L].apply((right ? 1 : -1) * 0.125, -0.25 - 0.45, 0);
                check(Math.abs(CarryPose.dot(CarryPose.sub(th, sd), CarryPose.sub(th, sd))) < 0.12 * 0.12 + 0.0001 || CarryPose.dot(CarryPose.sub(th, sd), CarryPose.sub(th, sd)) < 0.2 * 0.2, "carrier hands stay on the rider's thighs, near the knee");
            }
            // dragging: front / back / blended grips, always within arm reach; wrist exactly in the hand
            for (double side : new double[]{-1, -0.5, 0, 0.5, 1}) {
                for (boolean left : new boolean[]{true, false}) {
                    double[] shd = ArmIk.shoulder(cx, cy, cz, yaw, left), tg = CarryPose.dragHand(cx, cy, cz, yaw, !left, side);
                    double l = Math.sqrt(CarryPose.dot(CarryPose.sub(tg, shd), CarryPose.sub(tg, shd)));
                    check(l > 0.50 && l < 0.80, "drag: grip within arm reach (side " + side + ", " + l + ")");
                    float[] ang = ArmIk.solve(shd, tg, yaw, left);
                    double[] dir = ArmIk.tipDirection(ang[0], ang[1], ang[2]);
                    double y = Math.toRadians(yaw);
                    double[] lv = {Math.cos(y), 0, Math.sin(y)}, fv = {-Math.sin(y), 0, Math.cos(y)};
                    double dx = tg[0] - shd[0], dy = tg[1] - shd[1], dz = tg[2] - shd[2], ll = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    double[] want = {(dx * lv[0] + dz * lv[2]) / ll, -dy / ll, -(dx * fv[0] + dz * fv[2]) / ll};
                    check(Math.abs(dir[0] - want[0]) < 1e-5 && Math.abs(dir[1] - want[1]) < 1e-5 && Math.abs(dir[2] - want[2]) < 1e-5, "ik: arm points at the grip (side " + side + ")");
                }
            }
            double[] gb = CarryPose.dragHand(cx, cy, cz, yaw, true, -1), gf = CarryPose.dragHand(cx, cy, cz, yaw, true, 1);
            check(CarryPose.dot(CarryPose.sub(gb, CC), f) < -0.3 && CarryPose.dot(CarryPose.sub(gf, CC), f) > 0.3, "drag: hands reach BACK when pulled from behind, FORWARD when pulled from the front");
            check(CarryPose.sideOf(cx, cz, yaw, cx - f[0] * 1.5, cz - f[2] * 1.5) == -1 && CarryPose.sideOf(cx, cz, yaw, cx + f[0] * 1.5, cz + f[2] * 1.5) == 1
                    && Math.abs(CarryPose.sideOf(cx, cz, yaw, cx + r[0] * 2, cz + r[2] * 2)) < 1e-9, "drag: side detection (behind -1, front +1, beside 0)");
            double[] hl2 = CarryPose.dragHand(cx, cy, cz, yaw, false, 0.3), hr2 = CarryPose.dragHand(cx, cy, cz, yaw, true, 0.3);
            double[] shoulderBody = {hl2[0] - f[0] * 0.5, hl2[1] - 0.1, hl2[2] - f[2] * 0.5};
            CarryPose.T da = CarryPose.dragArm(true, hr2, shoulderBody, f);
            double[] tip = da.apply(0.375, -0.25, 0);
            check(Math.abs(tip[0] - hr2[0]) < 1e-9 && Math.abs(tip[1] - hr2[1]) < 1e-9 && Math.abs(tip[2] - hr2[2]) < 1e-9, "drag: wrist is exactly in the puller's hand");
        }
        }
        CarryPose.ARM_STYLE = 1;
        float[] straight = ArmIk.solve(new double[]{0, 1.375, 0}, new double[]{0, 0.375, 0}, 0, true);
        check(Math.abs(straight[0]) < 1e-6 && Math.abs(straight[2]) < 1e-6, "ik: target straight down = rest pose");
        float[] fwd = ArmIk.solve(new double[]{0, 1.375, 0}, new double[]{0, 1.375, 0.75}, 0, false);
        check(Math.abs(fwd[0] + Math.PI / 2) < 1e-5, "ik: target straight ahead = arm raised forward (xRot -90)");
        // 9. torso follow (animation-pack body rotation / sway carries the carried body with it)
        for (double yaw : new double[]{0, 53, -140, 90}) {
            double cx = 3, cy = 70, cz = -8;
            CarryPose.T[] pose = CarryPose.carry(cx, cy, cz, yaw, yaw, 0);
            CarryPose.T[] same = TorsoFollow.adjust(pose, cx, cy, cz, yaw, new float[]{0, 0, 0, 0, 0, 0});
            for (int pi = 0; pi < CarryPose.COUNT; pi++) {
                double[] pa0 = pose[pi].apply(0.1, -0.3, 0.05), pb0 = same[pi].apply(0.1, -0.3, 0.05);
                check(Math.abs(pa0[0] - pb0[0]) + Math.abs(pa0[1] - pb0[1]) + Math.abs(pa0[2] - pb0[2]) < 1e-9, "torso follow: no body motion = unchanged pose");
            }
            // body turns by +90 deg about the model's vertical axis: a point straight in front of the pivot ends up on the carrier's right
            float[] turn = {0, 0, 0, 0, (float) (Math.PI / 2), 0};
            CarryPose.T[] t2 = TorsoFollow.adjust(pose, cx, cy, cz, yaw, turn);
            double[] f = CarryPose.forward(yaw), r = CarryPose.right(yaw);
            double[] pivot = {cx, cy + TorsoFollow.PIVOT_HEIGHT, cz};
            CarryPose.T[] probe = new CarryPose.T[1];
            probe[0] = CarryPose.T.fromQuat(pivot[0] + f[0], pivot[1], pivot[2] + f[2], 0, 0, 0, 1);
            CarryPose.T mv = TorsoFollow.adjust(probe, cx, cy, cz, yaw, turn)[0];
            double[] mr = CarryPose.sub(mv.t, pivot);
            check(Math.abs(CarryPose.dot(mr, r) - 1) < 1e-6 && Math.abs(CarryPose.dot(mr, f)) < 1e-6, "torso follow: body turn swings the carried body round the torso pivot");
            for (int pi = 0; pi < CarryPose.COUNT; pi++) {
                double d0 = Math.sqrt(CarryPose.dot(CarryPose.sub(pose[pi].t, pivot), CarryPose.sub(pose[pi].t, pivot)));
                double d1 = Math.sqrt(CarryPose.dot(CarryPose.sub(t2[pi].t, pivot), CarryPose.sub(t2[pi].t, pivot)));
                check(Math.abs(d0 - d1) < 1e-6, "torso follow: rigid (distance to pivot kept)");
                double qn = 0; for (int k = 0; k < 4; k++) qn += t2[pi].q[k] * t2[pi].q[k];
                check(Math.abs(qn - 1) < 1e-9, "torso follow: unit quaternion");
                check(Math.abs(CarryPose.dot(t2[pi].up(), t2[pi].up()) - 1) < 1e-9, "torso follow: orthonormal basis");
            }
            // body part moves by (0, 2, 0) model units (down): everything drops by 2 * 0.9375/16
            CarryPose.T[] t3 = TorsoFollow.adjust(pose, cx, cy, cz, yaw, new float[]{0, 2, 0, 0, 0, 0});
            check(Math.abs((pose[CarryPose.TORSO].t[1] - t3[CarryPose.TORSO].t[1]) - 2 * TorsoFollow.UNIT) < 1e-9, "torso follow: body offset moves the carried body too");
        }
        // 10. knockdown (temporary ragdoll): rules + timers
        {
            ReviveConfig kc = new ReviveConfig();
            Random kr = new Random(7);
            check(KnockdownRules.fall(kc, 9.9, kr) == null && KnockdownRules.fall(kc, 10.0, kr) != null, "fall: 10 blocks (exactly) knocks you down, 9.9 does not");
            KnockdownRules.Decision kf = KnockdownRules.fall(kc, 10.5, kr);
            check(kf != null && kf.cause() == KnockdownRules.Cause.FALL && kf.ticks() >= 60 && kf.ticks() <= 100, "fall: more than 10 blocks -> 3-5 s ragdoll");
            for (int n = 0; n < 500; n++) { int d = KnockdownRules.duration(kc, kr); if (d < 60 || d > 100) check(false, "duration always 3-5 s"); }
            check(KnockdownRules.gun(kc, 3, 3, 1, 0, 0, kr) == null, "gun: a light hit does nothing");
            KnockdownRules.Decision g1 = KnockdownRules.gun(kc, 9, 3, 1, 0, 0, kr), g2 = KnockdownRules.gun(kc, 3, 11, 0, 0, 1, kr), g3 = KnockdownRules.gun(kc, 40, 5, 1, 0, 0, kr);
            check(g1 != null && g2 != null && g3 != null, "gun: a shotgun burst or one heavy hit knocks you down");
            check(g1.dx() > 0.9 && g1.dy() > 0 && g1.speed() > 0.1f && g3.speed() <= 0.30f + 1e-6f && g3.speed() > g1.speed(), "gun: pushed away from the shooter, harder for bigger blasts, capped");
            check(KnockdownRules.vehicle(kc, 0.1, 0, 0.1, kr) == null, "vehicle: slow car does nothing");
            KnockdownRules.Decision v1 = KnockdownRules.vehicle(kc, 0.6, 0, 0, kr), v2 = KnockdownRules.vehicle(kc, 3.0, 0, 0, kr);
            check(v1 != null && v1.dx() > 0.9 && v1.dy() > 0.2 && v1.speed() > 0.3f && v2.speed() == 0.80f, "vehicle: fast car throws you along its direction and up, capped");
            check(KnockdownRules.explosion(kc, 2, 1, 0, 0, kr) == null && KnockdownRules.explosion(kc, 8, 0, 0, 1, kr) != null, "explosion damage threshold");
            KnockdownRules.Decision en = KnockdownRules.explosionNear(kc, 2.0, 1, 0, 0, kr), ef = KnockdownRules.explosionNear(kc, 6.5, 1, 0, 0, kr);
            check(en != null && ef != null && en.speed() > ef.speed() && en.dx() > 0.9 && en.dy() > 0.2 && KnockdownRules.explosionNear(kc, 7.5, 1, 0, 0, kr) == null, "explosion nearby: knocked down, harder when closer, not when far");
            ReviveConfig off = new ReviveConfig(); off.knockdownEnabled = false;
            check(KnockdownRules.fall(off, 50, kr) == null && KnockdownRules.vehicle(off, 2, 0, 0, kr) == null, "disabled in config = never");
            KnockdownRules.BurstTracker bt = new KnockdownRules.BurstTracker();
            UUID u = new UUID(1, 2);
            double t1 = bt.add(u, 100, 2.0, 1, 0, 0), t2 = bt.add(u, 100, 3.0, 1, 0, 0), t3 = bt.add(u, 102, 4.0, 1, 0, 0);
            check(t1 == 2.0 && t2 == 5.0 && t3 == 9.0, "burst: pellets in the same few ticks add up");
            check(bt.add(u, 110, 1.0, 0, 0, 1) == 1.0, "burst: a later hit starts a new burst");
            // manager
            KnockdownManager km = new KnockdownManager(kc);
            UUID ka = new UUID(5, 5);
            check(km.start(ka, 60) && km.isKnocked(ka) && !km.start(ka, 80), "knockdown: starts once");
            for (int n = 0; n < 59; n++) check(km.tick().isEmpty(), "knockdown: still down");
            check(km.ticksLeft(ka) == 1 && km.ticksTotal(ka) == 60, "knockdown: timer");
            List<UUID> up = km.tick();
            check(up.size() == 1 && up.get(0).equals(ka) && !km.isKnocked(ka), "knockdown: gets up by itself after the time");
            check(!km.start(ka, 60) && km.inCooldown(ka), "knockdown: cooldown after getting up");
            for (int n = 0; n < 61; n++) km.tick();
            check(km.start(ka, 60), "knockdown: possible again after the cooldown");
            check(km.cancel(ka) && !km.isKnocked(ka) && km.ids().isEmpty(), "knockdown: cancel (e.g. became downed)");
        }
System.out.println("ALL OK (" + passed + " checks)");
    }
}
