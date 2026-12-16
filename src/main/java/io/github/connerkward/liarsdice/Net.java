package io.github.connerkward.liarsdice;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;

/**
 * Two payloads. Server to client: {@link TableState}, built per player so it carries only that player's own dice
 * (everyone's dice only after a call). Client to server: {@link TableAction}, validated by {@link TableManager}.
 */
public final class Net {
    private Net() {}

    public static final int PHASE_LOBBY = 0, PHASE_BIDDING = 1, PHASE_REVEAL = 2, PHASE_FINISHED = 3, PHASE_CLOSED = 4;

    /**
     * One player's view of a table. Player lists are in seat order; {@code dice[i] == -1} means that player left.
     * Indices ({@code host}, {@code turn}, {@code bidder}, ...) point into {@code names}, -1 for none.
     * {@code reveal} is empty unless the last call is being shown.
     */
    public record TableState(BlockPos pos, boolean open, int phase, List<String> names, int[] dice, int self,
                             int host, int turn, int bidQ, int bidF, int bidder, int[] yours,
                             List<int[]> reveal, int revQ, int revF, int revActual, int revBidder, int revCaller,
                             int revLoser, int ante, int pot, boolean onesWild, int secondsLeft, int winner,
                             int totalDice, String status) implements CustomPacketPayload {
        public static final Type<TableState> TYPE = new Type<>(LiarsDice.id("table_state"));
        static final StreamCodec<FriendlyByteBuf, TableState> CODEC = StreamCodec.of(TableState::write, TableState::read);

        private static void write(FriendlyByteBuf b, TableState s) {
            b.writeBlockPos(s.pos); b.writeBoolean(s.open); b.writeVarInt(s.phase);
            b.writeVarInt(s.names.size());
            for (String n : s.names) b.writeUtf(n, 64);
            b.writeVarIntArray(s.dice);
            b.writeVarInt(s.self + 1); b.writeVarInt(s.host + 1); b.writeVarInt(s.turn + 1);
            b.writeVarInt(s.bidQ); b.writeVarInt(s.bidF); b.writeVarInt(s.bidder + 1);
            b.writeVarIntArray(s.yours);
            b.writeVarInt(s.reveal.size());
            for (int[] r : s.reveal) b.writeVarIntArray(r);
            b.writeVarInt(s.revQ); b.writeVarInt(s.revF); b.writeVarInt(s.revActual);
            b.writeVarInt(s.revBidder + 1); b.writeVarInt(s.revCaller + 1); b.writeVarInt(s.revLoser + 1);
            b.writeVarInt(s.ante); b.writeVarInt(s.pot); b.writeBoolean(s.onesWild); b.writeVarInt(s.secondsLeft);
            b.writeVarInt(s.winner + 1); b.writeVarInt(s.totalDice); b.writeUtf(s.status, 256);
        }

        private static TableState read(FriendlyByteBuf b) {
            BlockPos pos = b.readBlockPos(); boolean open = b.readBoolean(); int phase = b.readVarInt();
            int n = b.readVarInt();
            List<String> names = new ArrayList<>(n);
            for (int i = 0; i < n; i++) names.add(b.readUtf(64));
            int[] dice = b.readVarIntArray();
            int self = b.readVarInt() - 1, host = b.readVarInt() - 1, turn = b.readVarInt() - 1;
            int bidQ = b.readVarInt(), bidF = b.readVarInt(), bidder = b.readVarInt() - 1;
            int[] yours = b.readVarIntArray();
            int rn = b.readVarInt();
            List<int[]> reveal = new ArrayList<>(rn);
            for (int i = 0; i < rn; i++) reveal.add(b.readVarIntArray());
            int revQ = b.readVarInt(), revF = b.readVarInt(), revActual = b.readVarInt();
            int revBidder = b.readVarInt() - 1, revCaller = b.readVarInt() - 1, revLoser = b.readVarInt() - 1;
            int ante = b.readVarInt(), pot = b.readVarInt(); boolean wild = b.readBoolean(); int secs = b.readVarInt();
            int winner = b.readVarInt() - 1, total = b.readVarInt(); String status = b.readUtf(256);
            return new TableState(pos, open, phase, names, dice, self, host, turn, bidQ, bidF, bidder, yours, reveal,
                    revQ, revF, revActual, revBidder, revCaller, revLoser, ante, pot, wild, secs, winner, total, status);
        }

        public static TableState closed(BlockPos pos) {
            return new TableState(pos, false, PHASE_CLOSED, List.of(), new int[0], -1, -1, -1, 0, 0, -1, new int[0],
                    List.of(), 0, 0, 0, -1, -1, -1, 0, 0, false, 0, -1, 0, "");
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public enum Action { JOIN, LEAVE, START, BID, CALL, ANTE, WILD, CLOSE }

    public record TableAction(BlockPos pos, Action action, int a, int b) implements CustomPacketPayload {
        public static final Type<TableAction> TYPE = new Type<>(LiarsDice.id("table_action"));
        private static final Action[] ACTIONS = Action.values();
        static final StreamCodec<FriendlyByteBuf, TableAction> CODEC = StreamCodec.of(
                (buf, p) -> { buf.writeBlockPos(p.pos); buf.writeVarInt(p.action.ordinal()); buf.writeVarInt(p.a); buf.writeVarInt(p.b); },
                buf -> {
                    BlockPos pos = buf.readBlockPos();
                    int ord = buf.readVarInt();
                    if (ord < 0 || ord >= ACTIONS.length) throw new IllegalArgumentException("bad liarsdice action " + ord);
                    return new TableAction(pos, ACTIONS[ord], buf.readVarInt(), buf.readVarInt());
                });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToServer(TableAction.TYPE, TableAction.CODEC, (p, ctx) -> {
            if (ctx.player() instanceof ServerPlayer sp) TableManager.action(sp, p.pos(), p.action(), p.a(), p.b());
        });
        // The lambda body only runs on a client, so the client class is never loaded on a dedicated server.
        r.playToClient(TableState.TYPE, TableState.CODEC, Net::onState);
    }

    private static void onState(TableState s, IPayloadContext ctx) {
        io.github.connerkward.liarsdice.client.ClientHooks.onState(s);
    }
}
