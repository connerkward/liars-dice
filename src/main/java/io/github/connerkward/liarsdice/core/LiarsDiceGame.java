package io.github.connerkward.liarsdice.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * The rules of one Liar's Dice table, with no Minecraft types, so it can be unit-tested.
 *
 * <p>Classic liar's dice (Perudo without wilds by default): every player has five hidden dice. On your turn you either
 * raise the bid ("at least N dice on the table show face F") or call "Liar!". A raise is a higher quantity (any face),
 * or the same quantity with a higher face. On a call every die is revealed: if the bid holds the caller loses a die,
 * otherwise the bidder does. The loser starts the next round. A player with no dice is out; the last player wins.
 *
 * <p>Time is counted in ticks via {@link #tick()}. When the turn timer runs out the game plays for the absent player:
 * with a bid on the table it calls "Liar!", on an opening turn it bids one of the player's most common face.
 *
 * <p>Every mutating method returns the events it caused, in order, for the host to announce. An illegal action throws
 * {@link IllegalMoveException} with a message meant for the player and changes nothing.
 */
public final class LiarsDiceGame {
    public static final int MIN_PLAYERS = 2;
    public static final int MAX_PLAYERS = 6;
    public static final int START_DICE = 5;
    public static final int FACES = 6;
    public static final int MAX_ANTE = 64;
    public static final int DEFAULT_TURN_TICKS = 45 * 20;
    public static final int REVEAL_TICKS = 6 * 20;

    public enum Phase { LOBBY, BIDDING, REVEAL, FINISHED }

    public record Bid(int quantity, int face) {
        /** True if this bid is a legal raise over {@code previous} (null = opening bid, anything valid goes). */
        public boolean raises(Bid previous) {
            if (previous == null) return true;
            return quantity > previous.quantity || (quantity == previous.quantity && face > previous.face);
        }
    }

    /** What every player sees after a call: the bid, who made and challenged it, the true count, and all the dice. */
    public record Reveal(Bid bid, UUID bidder, UUID caller, int actual, UUID loser, Map<UUID, int[]> dice) {}

    public sealed interface Event {}
    public record Joined(UUID player) implements Event {}
    public record Left(UUID player) implements Event {}
    public record Started(List<UUID> order, int pot) implements Event {}
    public record RoundStarted(UUID starter) implements Event {}
    public record BidMade(UUID player, Bid bid) implements Event {}
    public record Called(Reveal reveal) implements Event {}
    public record Eliminated(UUID player) implements Event {}
    public record Forfeited(UUID player) implements Event {}
    public record TimedOut(UUID player) implements Event {}
    public record Won(UUID player, int pot) implements Event {}

    private static final class Seat {
        final UUID id;
        int diceCount;
        int[] dice = new int[0];
        boolean forfeited;
        Seat(UUID id) { this.id = id; }
        boolean active() { return diceCount > 0 && !forfeited; }
    }

    private final RandomGenerator rng;
    private final List<Seat> seats = new ArrayList<>();
    private Phase phase = Phase.LOBBY;
    private int ante;
    private boolean onesWild;
    private int turnTicks = DEFAULT_TURN_TICKS;
    private int turn = -1;
    private Bid bid;
    private UUID bidder;
    private int ticksLeft;
    private Reveal lastReveal;
    private UUID winner;
    private int pot;
    private final Set<UUID> paid = new LinkedHashSet<>();

    public LiarsDiceGame(RandomGenerator rng) { this.rng = rng; }

    // ---------------------------------------------------------------- lobby

    public List<Event> join(UUID player) {
        if (seatOf(player) != null) throw new IllegalMoveException("You are already at this table.");
        if (inPlay()) throw new IllegalMoveException("A game is in progress. Wait for it to finish.");
        if (seats.size() >= MAX_PLAYERS) throw new IllegalMoveException("The table is full (" + MAX_PLAYERS + " players).");
        if (phase == Phase.FINISHED) resetToLobby();
        seats.add(new Seat(player));
        return List.of(new Joined(player));
    }

    /** Leaving before or after a game frees the seat; leaving during a game forfeits (dice and ante are lost). */
    public List<Event> leave(UUID player) {
        Seat s = seatOf(player);
        if (s == null) return List.of();
        if (!inPlay()) {
            seats.remove(s);
            return List.of(new Left(player));
        }
        if (s.forfeited) return List.of();
        List<Event> out = new ArrayList<>();
        boolean wasActive = s.active();
        int idx = seats.indexOf(s);
        s.forfeited = true;
        s.dice = new int[0];
        out.add(new Forfeited(player));
        if (!wasActive) return out;
        if (activeCount() == 1) {
            finish(out);
            return out;
        }
        if (phase == Phase.BIDDING) {
            // Restart the round without the leaver: their dice are gone, so the current bid no longer means
            // what it did. Everyone rerolls, and the player after the leaver opens.
            startRound(nextActiveAfter(idx), out);
        }
        // In REVEAL the next round starts when the reveal ends; nextStarter() skips the leaver.
        return out;
    }

    public void setAnte(UUID by, int amount) {
        requireHostInLobby(by);
        if (amount < 0 || amount > MAX_ANTE) throw new IllegalMoveException("Ante must be 0 to " + MAX_ANTE + ".");
        ante = amount;
    }

    public void setOnesWild(UUID by, boolean wild) {
        requireHostInLobby(by);
        onesWild = wild;
    }

    /** Turn length in ticks (minimum 1 second). Not a player-facing option; for tests and the debug command. */
    public void setTurnTicks(int ticks) { turnTicks = Math.max(20, ticks); }

    /** Throws if {@code by} cannot start a game now. The host calls this before collecting antes. */
    public void checkCanStart(UUID by) {
        requireHostInLobby(by);
        if (seats.size() < MIN_PLAYERS) throw new IllegalMoveException("Need at least " + MIN_PLAYERS + " players.");
    }

    /** Starts a game. The host has already taken the ante from every seated player. */
    public List<Event> start(UUID by) {
        checkCanStart(by);
        resetToLobby();
        for (Seat s : seats) s.diceCount = START_DICE;
        pot = ante * seats.size();
        if (ante > 0) for (Seat s : seats) paid.add(s.id);
        List<Event> out = new ArrayList<>();
        out.add(new Started(players(), pot));
        startRound(0, out);
        return out;
    }

    // ---------------------------------------------------------------- play

    public List<Event> bid(UUID player, int quantity, int face) {
        Seat s = requireTurn(player);
        if (face < 1 || face > FACES) throw new IllegalMoveException("Pick a face from 1 to 6.");
        if (quantity < 1) throw new IllegalMoveException("Bid at least one die.");
        int total = totalDice();
        if (quantity > total) throw new IllegalMoveException("There are only " + total + " dice on the table.");
        Bid b = new Bid(quantity, face);
        if (!b.raises(bid)) throw new IllegalMoveException("Raise the quantity, or keep it and raise the face.");
        bid = b;
        bidder = s.id;
        turn = nextActiveAfter(seats.indexOf(s));
        ticksLeft = turnTicks;
        return List.of(new BidMade(player, b));
    }

    public List<Event> call(UUID player) {
        Seat caller = requireTurn(player);
        if (bid == null) throw new IllegalMoveException("There is no bid to call yet. Open with a bid.");
        int actual = count(bid.face);
        Seat bidderSeat = seatOf(bidder);
        Seat loser = actual >= bid.quantity ? caller : bidderSeat;
        Map<UUID, int[]> shown = new LinkedHashMap<>();
        for (Seat s : seats) if (s.active()) shown.put(s.id, s.dice.clone());
        loser.diceCount--;
        lastReveal = new Reveal(bid, bidder, caller.id, actual, loser.id, Collections.unmodifiableMap(shown));
        List<Event> out = new ArrayList<>();
        out.add(new Called(lastReveal));
        if (loser.diceCount == 0) {
            loser.dice = new int[0];
            out.add(new Eliminated(loser.id));
        }
        if (activeCount() == 1) {
            finish(out);
        } else {
            phase = Phase.REVEAL;
            ticksLeft = REVEAL_TICKS;
        }
        return out;
    }

    /** Advance one game tick. Runs the turn timer and ends the reveal pause. */
    public List<Event> tick() {
        if (phase != Phase.BIDDING && phase != Phase.REVEAL) return List.of();
        if (--ticksLeft > 0) return List.of();
        List<Event> out = new ArrayList<>();
        if (phase == Phase.REVEAL) {
            startRound(nextStarter(), out);
            return out;
        }
        Seat s = seats.get(turn);
        out.add(new TimedOut(s.id));
        if (bid == null) out.addAll(bid(s.id, 1, mostCommonFace(s.dice)));
        else out.addAll(call(s.id));
        return out;
    }

    // ---------------------------------------------------------------- queries

    public Phase phase() { return phase; }
    public boolean inPlay() { return phase == Phase.BIDDING || phase == Phase.REVEAL; }
    public int ante() { return ante; }
    public boolean onesWild() { return onesWild; }
    public int pot() { return pot; }
    public Bid currentBid() { return bid; }
    public UUID currentBidder() { return bidder; }
    public int ticksLeft() { return ticksLeft; }
    public Reveal lastReveal() { return lastReveal; }
    public UUID winner() { return winner; }
    public boolean isEmpty() { return seats.isEmpty(); }
    public boolean isSeated(UUID p) { return seatOf(p) != null; }
    public UUID host() { return seats.isEmpty() ? null : seats.get(0).id; }

    /** Seated players in turn order, including players who are out or forfeited until the game ends. */
    public List<UUID> players() {
        List<UUID> out = new ArrayList<>();
        for (Seat s : seats) out.add(s.id);
        return out;
    }

    /** Players who paid an ante into the current pot (refund list if the table is destroyed mid-game). */
    public Set<UUID> paidAnte() { return Collections.unmodifiableSet(paid); }

    public UUID currentTurn() { return phase == Phase.BIDDING && turn >= 0 ? seats.get(turn).id : null; }
    public int diceCount(UUID p) { Seat s = seatOf(p); return s == null || s.forfeited ? 0 : s.diceCount; }
    public boolean isForfeited(UUID p) { Seat s = seatOf(p); return s != null && s.forfeited; }
    /** A player's own dice (copy). Only this player may be shown these until a reveal. */
    public int[] diceOf(UUID p) { Seat s = seatOf(p); return s == null ? new int[0] : s.dice.clone(); }

    public int totalDice() {
        int n = 0;
        for (Seat s : seats) if (s.active()) n += s.diceCount;
        return n;
    }

    /** How many dice on the table count toward {@code face} (ones count for every other face when wild). */
    public int count(int face) {
        int n = 0;
        for (Seat s : seats) {
            if (!s.active()) continue;
            for (int d : s.dice) if (d == face || (onesWild && d == 1 && face != 1)) n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- internals

    private void startRound(int starter, List<Event> out) {
        for (Seat s : seats) {
            if (!s.active()) { s.dice = new int[0]; continue; }
            s.dice = new int[s.diceCount];
            for (int i = 0; i < s.diceCount; i++) s.dice[i] = 1 + rng.nextInt(FACES);
            Arrays.sort(s.dice);
        }
        phase = Phase.BIDDING;
        turn = starter;
        bid = null;
        bidder = null;
        ticksLeft = turnTicks;
        out.add(new RoundStarted(seats.get(starter).id));
    }

    /** The loser of the last call starts; if they are out, the next active player after them. */
    private int nextStarter() {
        int li = seats.indexOf(seatOf(lastReveal.loser()));
        if (seats.get(li).active()) return li;
        return nextActiveAfter(li);
    }

    private int nextActiveAfter(int idx) {
        for (int k = 1; k <= seats.size(); k++) {
            int i = (idx + k) % seats.size();
            if (seats.get(i).active()) return i;
        }
        throw new IllegalStateException("no active player");
    }

    private void finish(List<Event> out) {
        Seat w = null;
        for (Seat s : seats) if (s.active()) w = s;
        winner = w.id;
        phase = Phase.FINISHED;
        turn = -1;
        out.add(new Won(w.id, pot));
        pot = 0;
        paid.clear();
        seats.removeIf(s -> s.forfeited);
    }

    private void resetToLobby() {
        for (Seat s : seats) { s.diceCount = 0; s.dice = new int[0]; s.forfeited = false; }
        phase = Phase.LOBBY;
        turn = -1;
        bid = null;
        bidder = null;
        lastReveal = null;
        winner = null;
        pot = 0;
        paid.clear();
    }

    private int activeCount() {
        int n = 0;
        for (Seat s : seats) if (s.active()) n++;
        return n;
    }

    private Seat seatOf(UUID p) {
        for (Seat s : seats) if (s.id.equals(p)) return s;
        return null;
    }

    private Seat requireTurn(UUID p) {
        if (phase != Phase.BIDDING) throw new IllegalMoveException("No round is in progress.");
        Seat s = seatOf(p);
        if (s == null || !s.active()) throw new IllegalMoveException("You are not playing this round.");
        if (seats.get(turn) != s) throw new IllegalMoveException("It is not your turn.");
        return s;
    }

    private void requireHostInLobby(UUID by) {
        if (inPlay()) throw new IllegalMoveException("A game is in progress.");
        if (!by.equals(host())) throw new IllegalMoveException("Only the first player at the table sets up the game.");
    }

    static int mostCommonFace(int[] dice) {
        int[] n = new int[FACES + 1];
        int best = 1;
        for (int d : dice) n[d]++;
        for (int f = 1; f <= FACES; f++) if (n[f] > n[best] || (n[f] == n[best] && f > best && n[f] > 0)) best = f;
        return best;
    }

    public static final class IllegalMoveException extends RuntimeException {
        public IllegalMoveException(String message) { super(message); }
    }
}
