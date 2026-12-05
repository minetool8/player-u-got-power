package dev.revive.forge;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** UNVERIFIED: written from memory of Forge 1.20.1 SimpleChannel API, not compiled against Forge. */
public final class ReviveNet {
    private static final String V = "1";
    public static final SimpleChannel CH = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("revive", "main"), () -> V, V::equals, V::equals);

    public static void init() {
        int id = 0;
        CH.registerMessage(id++, StateMsg.class, StateMsg::enc, StateMsg::dec, StateMsg::handle);
        CH.registerMessage(id++, DownedSetMsg.class, DownedSetMsg::enc, DownedSetMsg::dec, DownedSetMsg::handle);
        CH.registerMessage(id++, ActionMsg.class, ActionMsg::enc, ActionMsg::dec, ActionMsg::handle);
        CH.registerMessage(id++, RagdollMsg.class, RagdollMsg::enc, RagdollMsg::dec, RagdollMsg::handle);
        CH.registerMessage(id++, PullSetMsg.class, PullSetMsg::enc, PullSetMsg::dec, PullSetMsg::handle);
        CH.registerMessage(id++, KnockSetMsg.class, KnockSetMsg::enc, KnockSetMsg::dec, KnockSetMsg::handle);
    }

    /** Personal state, server -> the one player it concerns. */
    public static final class StateMsg {
        public boolean downed, carried, carrying, reviving, recovering;
        public int left, total;
        public float progress;
        public StateMsg() {}
        void enc(FriendlyByteBuf b) {
            int f = (downed ? 1 : 0) | (carried ? 2 : 0) | (carrying ? 4 : 0) | (reviving ? 8 : 0) | (recovering ? 16 : 0);
            b.writeByte(f); b.writeVarInt(left); b.writeVarInt(total); b.writeFloat(progress);
        }
        static StateMsg dec(FriendlyByteBuf b) {
            StateMsg m = new StateMsg(); int f = b.readByte();
            m.downed = (f & 1) != 0; m.carried = (f & 2) != 0; m.carrying = (f & 4) != 0;
            m.reviving = (f & 8) != 0; m.recovering = (f & 16) != 0;
            m.left = b.readVarInt(); m.total = b.readVarInt(); m.progress = b.readFloat();
            return m;
        }
        static void handle(StateMsg m, Supplier<NetworkEvent.Context> c) {
            c.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientState.onState(m)));
            c.get().setPacketHandled(true);
        }
    }

    /** Which players are currently downed, server -> everyone (for pose + interaction hints). */
    public static final class DownedSetMsg {
        public final List<UUID> ids;
        public DownedSetMsg(Collection<UUID> ids) { this.ids = new ArrayList<>(ids); }
        void enc(FriendlyByteBuf b) { b.writeVarInt(ids.size()); for (UUID u : ids) b.writeUUID(u); }
        static DownedSetMsg dec(FriendlyByteBuf b) {
            int n = b.readVarInt(); List<UUID> l = new ArrayList<>();
            for (int i = 0; i < n; i++) l.add(b.readUUID());
            return new DownedSetMsg(l);
        }
        static void handle(DownedSetMsg m, Supplier<NetworkEvent.Context> c) {
            c.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientState.onDownedSet(m.ids)));
            c.get().setPacketHandled(true);
        }
    }

    /** Who is knocked down right now (temporary ragdoll) and for how long: drives the camera, input lock and the "getting up" bar. */
    public static final class KnockSetMsg {
        public record Entry(UUID id, int left, int total) { }
        public final List<Entry> entries;
        public KnockSetMsg(Collection<Entry> entries) { this.entries = new ArrayList<>(entries); }
        void enc(FriendlyByteBuf b) { b.writeVarInt(entries.size()); for (Entry e : entries) { b.writeUUID(e.id()); b.writeVarInt(e.left()); b.writeVarInt(e.total()); } }
        static KnockSetMsg dec(FriendlyByteBuf b) {
            int n = b.readVarInt(); List<Entry> l = new ArrayList<>();
            for (int i = 0; i < n; i++) l.add(new Entry(b.readUUID(), b.readVarInt(), b.readVarInt()));
            return new KnockSetMsg(l);
        }
        static void handle(KnockSetMsg m, Supplier<NetworkEvent.Context> c) {
            c.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientState.onKnockSet(m.entries)));
            c.get().setPacketHandled(true);
        }
    }

    /** Who is currently pulling a downed player by the wrists (their arms are animated toward the wrists on every client). */
    public static final class PullSetMsg {
        /** puller (or carrier) -> the downed body they hold; mode 0 = drag by the wrists, 1 = piggyback carry */
        public record Entry(UUID puller, UUID target, int mode) { }
        public final List<Entry> entries;
        public PullSetMsg(Collection<Entry> entries) { this.entries = new ArrayList<>(entries); }
        void enc(FriendlyByteBuf b) { b.writeVarInt(entries.size()); for (Entry e : entries) { b.writeUUID(e.puller()); b.writeUUID(e.target()); b.writeByte(e.mode()); } }
        static PullSetMsg dec(FriendlyByteBuf b) {
            int n = b.readVarInt(); List<Entry> l = new ArrayList<>();
            for (int i = 0; i < n; i++) l.add(new Entry(b.readUUID(), b.readUUID(), b.readByte()));
            return new PullSetMsg(l);
        }
        static void handle(PullSetMsg m, Supplier<NetworkEvent.Context> c) {
            c.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientState.onPullSet(m.entries)));
            c.get().setPacketHandled(true);
        }
    }

    /** Ragdoll skeleton (11 particles x 3 floats), server -> trackers. A NaN in slot 0 marks a Pixel Gore ragdoll instead. */
    public static final class RagdollMsg {
        public final UUID id; public final boolean remove; public final float[] pos;
        public RagdollMsg(UUID id, boolean remove, float[] pos) { this.id = id; this.remove = remove; this.pos = pos; }
        void enc(FriendlyByteBuf b) { b.writeUUID(id); b.writeBoolean(remove); if (!remove) for (int i = 0; i < 33; i++) b.writeFloat(pos[i]); }
        static RagdollMsg dec(FriendlyByteBuf b) {
            UUID id = b.readUUID(); boolean rm = b.readBoolean(); float[] p = new float[33];
            if (!rm) for (int i = 0; i < 33; i++) p[i] = b.readFloat();
            return new RagdollMsg(id, rm, p);
        }
        static void handle(RagdollMsg m, Supplier<NetworkEvent.Context> c) {
            c.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientRagdolls.onMsg(m)));
            c.get().setPacketHandled(true);
        }
    }

    /** Player input, client -> server. 0 hold-revive, 1 release, 2 shoulder carry, 3 put down, 4 dismount, 5 drag, 6 distress ping. */
    public static final class ActionMsg {
        public final int action, target;
        public ActionMsg(int action, int target) { this.action = action; this.target = target; }
        void enc(FriendlyByteBuf b) { b.writeByte(action); b.writeVarInt(target); }
        static ActionMsg dec(FriendlyByteBuf b) { return new ActionMsg(b.readByte(), b.readVarInt()); }
        static void handle(ActionMsg m, Supplier<NetworkEvent.Context> c) {
            NetworkEvent.Context ctx = c.get();
            ServerPlayer p = ctx.getSender();
            ctx.enqueueWork(() -> {
                if (p == null) return;
                UUID id = p.getUUID();
                switch (m.action) {
                    case 0 -> {
                        ServerEvents.holdSeen.put(id, p.getServer().getTickCount());
                        if (ReviveMod.MANAGER.reviving(id) == null) {
                            Entity t = p.level().getEntity(m.target);
                            if (t != null) ReviveMod.MANAGER.startRevive(id, t.getUUID(), ServerEvents.reach(p, t));
                        }
                    }
                    case 1 -> ServerEvents.holdSeen.remove(id);
                    case 2, 5 -> {
                        Entity t = p.level().getEntity(m.target);
                        if (t != null && ReviveMod.MANAGER.startCarry(id, t.getUUID(), ServerEvents.reach(p, t)) == dev.revive.core.ReviveManager.Result.OK) {
                            if (m.action == 5) ServerEvents.dragging.add(id); else ServerEvents.dragging.remove(id);
                        }
                    }
                    case 3 -> ReviveMod.MANAGER.stopCarry(id);
                    case 4 -> ReviveMod.MANAGER.dismount(id);
                    case 6 -> ServerEvents.ping(p);
                    default -> { }
                }
            });
            ctx.setPacketHandled(true);
        }
    }
}
