package io.github.connerkward.liarsdice;

import io.github.connerkward.liarsdice.core.LiarsDiceGame;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Bid;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Event;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.IllegalMoveException;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Reveal;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Server side of every dice table: one {@link LiarsDiceGame} per table position, currency antes, announcements,
 * and per-player state sync. Games are in memory only; a server stop refunds the antes of a game in progress.
 *
 * <p><b>Reach on moving ships.</b> All distance checks use {@link ServerPlayer#canInteractWithBlock(BlockPos, double)}.
 * Sable patches that method to measure from the player's eye transformed into the hull's frame, so a table on a
 * moving Sable hull stays in reach of the players standing on that hull. Nothing here compares against a static
 * world position, and the screen is a plain screen (no container menu), so it is never closed by a distance check.
 */
public final class TableManager {
    private TableManager() {}

    /** Extra reach (blocks, beyond the player's normal reach) to join from the screen. */
    static final double JOIN_EXTRA = 3.0;
    /** Extra reach before a player counts as away from the table. Generous so ship motion and lag never trip it. */
    static final double STAY_EXTRA = 8.0;
    /** A seated player away this long forfeits (lobby: just leaves). */
    static final int AWAY_TICKS = 10 * 20;
    /** Bystanders within this extra reach see each bid in their action bar and the reveal in chat. */
    static final double HEAR_EXTRA = 8.0;

    record Key(ResourceKey<Level> dim, BlockPos pos) {}

    static final class Table {
        final Key key;
        final LiarsDiceGame game;
        final Map<UUID, String> names = new LinkedHashMap<>();
        final Map<UUID, Integer> away = new HashMap<>();
        final Set<UUID> watchers = new LinkedHashSet<>();
        final Map<UUID, ServerPlayer> fakes = new HashMap<>();
        String status = "";
        Table(Key key, RandomGenerator rng) { this.key = key; this.game = new LiarsDiceGame(rng); }
    }

    private static final Map<Key, Table> TABLES = new LinkedHashMap<>();
    private static MinecraftServer server;

    static void registerEvents(IEventBus bus) {
        bus.addListener((ServerTickEvent.Post e) -> { server = e.getServer(); tick(); });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            for (Table t : new ArrayList<>(TABLES.values())) leave(t, e.getEntity().getUUID(), "disconnected");
        });
        bus.addListener((ServerStoppingEvent e) -> {
            server = e.getServer();
            for (Table t : new ArrayList<>(TABLES.values())) cancel(t, "The server is stopping");
            TABLES.clear();
        });
        bus.addListener((RegisterCommandsEvent e) -> DebugCommand.register(e.getDispatcher()));
    }

    // ------------------------------------------------------------------ entry points

    /** Right-click on a table: join if a seat is open, otherwise watch. Opens the screen either way. */
    static void use(ServerPlayer p, BlockPos pos) {
        server = p.server;
        Table t = TABLES.computeIfAbsent(new Key(p.level().dimension(), pos.immutable()),
                k -> new Table(k, ThreadLocalRandom.current()));
        UUID id = p.getUUID();
        if (!t.game.isSeated(id)) {
            try {
                t.names.put(id, p.getGameProfile().getName());
                announce(t, t.game.join(id));
            } catch (IllegalMoveException ex) {
                t.names.remove(id);
                t.watchers.add(id);
                p.displayClientMessage(Component.literal(ex.getMessage() + " Watching.").withStyle(ChatFormatting.GRAY), true);
            }
        }
        t.away.remove(id);
        if (p instanceof FakePlayer) t.fakes.put(id, p);
        send(t, p, true);
        broadcast(t);
    }

    static void action(ServerPlayer p, BlockPos pos, Net.Action action, int a, int b) {
        server = p.server;
        Table t = TABLES.get(new Key(p.level().dimension(), pos));
        if (t == null) {
            PacketDistributor.sendToPlayer(p, Net.TableState.closed(pos));
            return;
        }
        UUID id = p.getUUID();
        try {
            switch (action) {
                case JOIN -> {
                    if (!p.canInteractWithBlock(pos, JOIN_EXTRA)) throw new IllegalMoveException("Get closer to the table.");
                    t.watchers.remove(id);
                    use(p, pos);
                    return;
                }
                case CLOSE -> { t.watchers.remove(id); return; }
                case LEAVE -> {
                    leave(t, id, "left the table");
                    PacketDistributor.sendToPlayer(p, Net.TableState.closed(pos));
                    return;
                }
                case ANTE -> t.game.setAnte(id, a);
                case WILD -> t.game.setOnesWild(id, a != 0);
                case START -> start(t, p);
                case BID -> announce(t, t.game.bid(id, a, b));
                case CALL -> announce(t, t.game.call(id));
            }
        } catch (IllegalMoveException ex) {
            p.displayClientMessage(Component.literal(ex.getMessage()).withStyle(ChatFormatting.RED), true);
            LiarsDice.LOG.info("[liarsdice] {} rejected {}: {}", p.getGameProfile().getName(), action, ex.getMessage());
        }
        broadcast(t);
    }

    /** The table block was removed (broken, exploded, replaced, or moved into a ship assembly). Refund and close. */
    static void tableGone(ServerLevel level, BlockPos pos) {
        server = level.getServer();
        Table t = TABLES.get(new Key(level.dimension(), pos));
        if (t != null) cancel(t, "The dice table is gone");
    }

    // ------------------------------------------------------------------ game flow

    private static void start(Table t, ServerPlayer host) {
        LiarsDiceGame g = t.game;
        g.checkCanStart(host.getUUID());
        int ante = g.ante();
        if (ante > 0) {
            List<String> short_ = new ArrayList<>();
            for (UUID id : g.players()) {
                ServerPlayer p = resolve(t, id);
                if (p == null || Money.count(p) < ante) short_.add(t.names.get(id));
            }
            if (!short_.isEmpty())
                throw new IllegalMoveException("Not enough " + Money.plural() + " for the ante (" + ante + "): " + String.join(", ", short_));
            for (UUID id : g.players()) {
                ServerPlayer p = resolve(t, id);
                Money.take(p, ante);
            }
        }
        announce(t, g.start(host.getUUID()));
    }

    /** Remove a player from a table: frees the seat between games, forfeits during one. */
    private static void leave(Table t, UUID id, String why) {
        t.watchers.remove(id);
        t.away.remove(id);
        if (!t.game.isSeated(id) || t.game.isForfeited(id)) { dropIfIdle(t); return; }
        boolean inPlay = t.game.inPlay();
        List<Event> ev = t.game.leave(id);
        String name = t.names.get(id);
        if (!inPlay) {
            tell(t, Component.literal(name + " " + why + ".").withStyle(ChatFormatting.GRAY), false);
            t.names.remove(id);
        } else {
            t.status = name + " " + why + " and forfeits.";
        }
        announce(t, ev);
        broadcast(t);
        dropIfIdle(t);
    }

    /** End a table's game without a winner and give every ante back. */
    private static void cancel(Table t, String why) {
        LiarsDiceGame g = t.game;
        if (g.inPlay() && g.ante() > 0) {
            for (UUID id : g.paidAnte()) {
                ServerPlayer p = resolve(t, id);
                if (p != null) giveMoney(p, g.ante());
                else dropAtTable(t, g.ante());
                LiarsDice.LOG.info("[liarsdice] refunded {} units of money to {}", g.ante(), t.names.get(id));
            }
        }
        boolean refunded = g.inPlay() && g.ante() > 0;
        tell(t, Component.literal(why + (refunded ? "; antes refunded." : ".")).withStyle(ChatFormatting.YELLOW), false);
        for (UUID id : viewers(t)) {
            ServerPlayer p = resolve(t, id);
            if (p != null && !(p instanceof FakePlayer)) PacketDistributor.sendToPlayer(p, Net.TableState.closed(t.key.pos));
        }
        TABLES.remove(t.key);
    }

    private static void tick() {
        if (server == null) return;
        boolean second = server.getTickCount() % 20 == 0;
        for (Table t : new ArrayList<>(TABLES.values())) {
            List<Event> ev = t.game.tick();
            if (!ev.isEmpty()) { announce(t, ev); broadcast(t); }
            if (second && TABLES.containsKey(t.key)) checkPresence(t);
        }
    }

    /** Once a second: forfeit players who walked away or changed dimension; drop watchers out of range. */
    private static void checkPresence(Table t) {
        ServerLevel level = server.getLevel(t.key.dim);
        if (level == null) { cancel(t, "The dice table is gone"); return; }
        if (level.isLoaded(t.key.pos) && !LiarsDice.isGameBlock(level.getBlockState(t.key.pos))) {
            cancel(t, "The dice table is gone");
            return;
        }
        for (UUID id : new ArrayList<>(t.watchers)) {
            ServerPlayer p = resolve(t, id);
            if (p == null || p.level() != level || !p.canInteractWithBlock(t.key.pos, STAY_EXTRA)) t.watchers.remove(id);
        }
        for (UUID id : t.game.players()) {
            if (t.game.isForfeited(id)) continue;
            ServerPlayer p = resolve(t, id);
            if (p == null) { leave(t, id, "disconnected"); continue; }
            if (p.level() == level && p.canInteractWithBlock(t.key.pos, STAY_EXTRA)) { t.away.remove(id); continue; }
            int away = t.away.merge(id, 20, Integer::sum);
            if (away >= AWAY_TICKS) leave(t, id, "walked away");
            else if (away == 20) p.displayClientMessage(Component.literal(
                    "You left the dice table. Come back within " + AWAY_TICKS / 20 + " s or you forfeit.").withStyle(ChatFormatting.YELLOW), true);
        }
    }

    private static void dropIfIdle(Table t) {
        if (t.game.isEmpty() && t.watchers.isEmpty()) TABLES.remove(t.key);
    }

    // ------------------------------------------------------------------ announcements

    private static void announce(Table t, List<Event> events) {
        LiarsDiceGame g = t.game;
        for (Event e : events) {
            switch (e) {
                case LiarsDiceGame.Joined j -> {
                    t.status = name(t, j.player()) + " sat down.";
                    tell(t, Component.literal(t.status).withStyle(ChatFormatting.GRAY), false);
                }
                case LiarsDiceGame.Left l -> {}
                case LiarsDiceGame.Started s -> {
                    List<String> ns = s.order().stream().map(id -> name(t, id)).toList();
                    String stakes = g.ante() > 0 ? " Ante " + Money.format(g.ante()) + " each, pot " + s.pot() + "." : "";
                    tell(t, Component.literal("Liar's dice: " + String.join(", ", ns) + "." + stakes
                            + (g.onesWild() ? " Ones are wild." : "")).withStyle(ChatFormatting.GOLD), false);
                }
                case LiarsDiceGame.RoundStarted r -> {
                    t.status = "New round. " + name(t, r.starter()) + " opens.";
                    tell(t, Component.literal(t.status).withStyle(ChatFormatting.GRAY), true);
                }
                case LiarsDiceGame.BidMade b -> {
                    t.status = name(t, b.player()) + " bids " + bidText(b.bid()) + ".";
                    tell(t, Component.literal(t.status).withStyle(ChatFormatting.AQUA), true);
                }
                case LiarsDiceGame.TimedOut o -> {
                    tell(t, Component.literal(name(t, o.player()) + " ran out of time.").withStyle(ChatFormatting.GRAY), false);
                }
                case LiarsDiceGame.Called c -> {
                    Reveal r = c.reveal();
                    t.status = name(t, r.caller()) + " calls Liar! on " + bidText(r.bid()) + ". There "
                            + (r.actual() == 1 ? "was 1" : "were " + r.actual()) + ". " + name(t, r.loser()) + " loses a die.";
                    tell(t, Component.literal(t.status).withStyle(ChatFormatting.GOLD), false);
                    for (var en : r.dice().entrySet())
                        tell(t, Component.literal("  " + name(t, en.getKey()) + ": " + diceText(en.getValue())).withStyle(ChatFormatting.WHITE), false);
                }
                case LiarsDiceGame.Eliminated x -> tell(t, Component.literal(name(t, x.player()) + " is out of dice.").withStyle(ChatFormatting.RED), false);
                case LiarsDiceGame.Forfeited f -> tell(t, Component.literal(name(t, f.player()) + " forfeits.").withStyle(ChatFormatting.RED), false);
                case LiarsDiceGame.Won w -> {
                    ServerPlayer p = resolve(t, w.player());
                    if (w.pot() > 0) {
                        if (p != null) giveMoney(p, w.pot()); else dropAtTable(t, w.pot());
                    }
                    t.status = name(t, w.player()) + " wins" + (w.pot() > 0 ? " the pot of " + Money.format(w.pot()) : "") + "!";
                    tell(t, Component.literal(t.status).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), false);
                    if (p != null) LiarsDice.LOG.info("[liarsdice] {} now holds {}", name(t, w.player()), Money.format(Money.count(p)));
                    // Forget names of players who forfeited (the core already dropped their seats).
                    t.names.keySet().removeIf(id -> !g.isSeated(id));
                }
            }
        }
    }

    /** Message the table's players, watchers and bystanders in earshot; action bar or chat. Also logged. */
    private static void tell(Table t, Component msg, boolean actionBar) {
        LiarsDice.LOG.info("[liarsdice {}] {}", t.key.pos.toShortString(), msg.getString());
        ServerLevel level = server.getLevel(t.key.dim);
        Set<ServerPlayer> to = new LinkedHashSet<>();
        for (UUID id : viewers(t)) { ServerPlayer p = resolve(t, id); if (p != null) to.add(p); }
        if (level != null) for (ServerPlayer p : level.players())
            if (p.canInteractWithBlock(t.key.pos, HEAR_EXTRA)) to.add(p);
        for (ServerPlayer p : to) if (!(p instanceof FakePlayer)) p.displayClientMessage(msg, actionBar);
    }

    private static String name(Table t, UUID id) { return id == null ? "?" : t.names.getOrDefault(id, "?"); }

    static final String[] FACE_PLURAL = {"", "ones", "twos", "threes", "fours", "fives", "sixes"};

    static String bidText(Bid b) { return b.quantity() + " × " + FACE_PLURAL[b.face()]; }

    static String diceText(int[] dice) {
        StringBuilder sb = new StringBuilder();
        for (int d : dice) sb.append(d).append(' ');
        return sb.toString().trim();
    }

    // ------------------------------------------------------------------ sync

    private static Set<UUID> viewers(Table t) {
        Set<UUID> s = new LinkedHashSet<>(t.game.players());
        s.addAll(t.watchers);
        return s;
    }

    private static void broadcast(Table t) {
        if (!TABLES.containsKey(t.key)) return;
        for (UUID id : viewers(t)) {
            ServerPlayer p = resolve(t, id);
            if (p != null) send(t, p, false);
        }
    }

    private static void send(Table t, ServerPlayer to, boolean open) {
        if (to instanceof FakePlayer) return;
        PacketDistributor.sendToPlayer(to, state(t, to.getUUID(), open));
    }

    static Net.TableState state(Table t, UUID viewer, boolean open) {
        LiarsDiceGame g = t.game;
        List<UUID> ps = g.players();
        List<String> names = new ArrayList<>();
        int[] dice = new int[ps.size()];
        for (int i = 0; i < ps.size(); i++) {
            names.add(name(t, ps.get(i)));
            dice[i] = g.isForfeited(ps.get(i)) ? -1 : g.diceCount(ps.get(i));
        }
        int phase = switch (g.phase()) {
            case LOBBY -> Net.PHASE_LOBBY; case BIDDING -> Net.PHASE_BIDDING;
            case REVEAL -> Net.PHASE_REVEAL; case FINISHED -> Net.PHASE_FINISHED;
        };
        Bid bid = g.currentBid();
        Reveal r = g.lastReveal();
        boolean showReveal = r != null && (g.phase() == LiarsDiceGame.Phase.REVEAL || g.phase() == LiarsDiceGame.Phase.FINISHED);
        List<int[]> reveal = new ArrayList<>();
        if (showReveal) for (UUID id : ps) reveal.add(r.dice().getOrDefault(id, new int[0]));
        return new Net.TableState(t.key.pos, open, phase, names, dice, ps.indexOf(viewer), ps.indexOf(g.host()),
                g.currentTurn() == null ? -1 : ps.indexOf(g.currentTurn()),
                bid == null ? 0 : bid.quantity(), bid == null ? 0 : bid.face(),
                g.currentBidder() == null ? -1 : ps.indexOf(g.currentBidder()),
                g.diceOf(viewer), reveal,
                showReveal ? r.bid().quantity() : 0, showReveal ? r.bid().face() : 0, showReveal ? r.actual() : 0,
                showReveal ? ps.indexOf(r.bidder()) : -1, showReveal ? ps.indexOf(r.caller()) : -1,
                showReveal ? ps.indexOf(r.loser()) : -1,
                g.ante(), g.pot(), g.onesWild(), (g.ticksLeft() + 19) / 20,
                g.winner() == null ? -1 : ps.indexOf(g.winner()), g.totalDice(), t.status);
    }

    // ------------------------------------------------------------------ helpers

    static ServerPlayer resolve(Table t, UUID id) {
        ServerPlayer p = server == null ? null : server.getPlayerList().getPlayer(id);
        return p != null ? p : t.fakes.get(id);
    }

    private static void giveMoney(ServerPlayer p, int n) {
        Money.pay(p, n);
    }

    private static void dropAtTable(Table t, int n) {
        ServerLevel level = server.getLevel(t.key.dim);
        if (level == null) return;
        BlockPos pos = t.key.pos;
        for (ItemStack st : Money.stacks(n))
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, st);
    }

    // Debug command access
    static Table table(ServerLevel level, BlockPos pos) { return TABLES.get(new Key(level.dimension(), pos)); }
    static void setTurnSeconds(Table t, int seconds) { t.game.setTurnTicks(seconds * 20); }
}
