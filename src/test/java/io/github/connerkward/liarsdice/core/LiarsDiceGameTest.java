package io.github.connerkward.liarsdice.core;

import io.github.connerkward.liarsdice.core.LiarsDiceGame.Bid;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Called;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Event;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.IllegalMoveException;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Phase;
import io.github.connerkward.liarsdice.core.LiarsDiceGame.Won;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;

class LiarsDiceGameTest {
    static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3);

    /** Rolls come from a script (faces 1..6), so each test knows every die. Falls back to 6s when it runs dry. */
    static final class Scripted implements RandomGenerator {
        final Deque<Integer> faces = new ArrayDeque<>();
        Scripted add(int... f) { for (int x : f) faces.add(x); return this; }
        @Override public int nextInt(int bound) { return (faces.isEmpty() ? 6 : faces.poll()) - 1; }
        @Override public long nextLong() { throw new UnsupportedOperationException(); }
    }

    static LiarsDiceGame game(Scripted rng, UUID... players) {
        LiarsDiceGame g = new LiarsDiceGame(rng);
        for (UUID p : players) g.join(p);
        return g;
    }

    static <T> T only(List<Event> events, Class<T> type) {
        return events.stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------ bid ordering

    @Test void raiseRules() {
        Bid b = new Bid(3, 4);
        assertTrue(new Bid(4, 1).raises(b), "more dice, any face");
        assertTrue(new Bid(3, 5).raises(b), "same dice, higher face");
        assertFalse(new Bid(3, 4).raises(b), "same bid");
        assertFalse(new Bid(3, 3).raises(b), "same dice, lower face");
        assertFalse(new Bid(2, 6).raises(b), "fewer dice");
        assertTrue(new Bid(1, 1).raises(null), "anything opens");
    }

    @Test void illegalBidsAreRejectedAndChangeNothing() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        g.start(A);
        g.bid(A, 3, 4);
        assertThrows(IllegalMoveException.class, () -> g.bid(B, 3, 4));
        assertThrows(IllegalMoveException.class, () -> g.bid(B, 2, 6));
        assertThrows(IllegalMoveException.class, () -> g.bid(B, 4, 7));
        assertThrows(IllegalMoveException.class, () -> g.bid(B, 4, 0));
        assertThrows(IllegalMoveException.class, () -> g.bid(B, 11, 2), "more than the 10 dice on the table");
        assertThrows(IllegalMoveException.class, () -> g.bid(A, 5, 5), "not A's turn");
        assertEquals(new Bid(3, 4), g.currentBid());
        assertEquals(B, g.currentTurn());
        g.bid(B, 10, 1);
        assertEquals(new Bid(10, 1), g.currentBid());
    }

    @Test void cannotCallBeforeAnyBid() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        g.start(A);
        assertThrows(IllegalMoveException.class, () -> g.call(A));
    }

    // ------------------------------------------------------------ call resolution

    @Test void callOnFalseBidCostsTheBidder() {
        // A: 2 2 2 5 6   B: 1 2 3 4 5  -> three 2s without wilds
        LiarsDiceGame g = game(new Scripted().add(2, 2, 2, 5, 6, 1, 2, 3, 4, 5), A, B);
        g.start(A);
        assertArrayEquals(new int[]{2, 2, 2, 5, 6}, g.diceOf(A));
        g.bid(A, 4, 2);
        g.bid(B, 4, 3);
        g.bid(A, 4, 2 + 2); // 4 fours: false
        // B calls on 4 fours: actual 1 -> bidder A loses
        Called c = only(g.call(B), Called.class);
        assertEquals(1, c.reveal().actual());
        assertEquals(A, c.reveal().loser());
        assertEquals(4, g.diceCount(A));
        assertEquals(5, g.diceCount(B));
        assertEquals(Phase.REVEAL, g.phase());
        assertArrayEquals(new int[]{1, 2, 3, 4, 5}, c.reveal().dice().get(B));
    }

    @Test void exactCountHoldsTheBid() {
        LiarsDiceGame g = game(new Scripted().add(2, 2, 2, 5, 6, 1, 2, 3, 4, 5), A, B);
        g.start(A);
        g.bid(A, 4, 2); // exactly four 2s
        Called c = only(g.call(B), Called.class);
        assertEquals(4, c.reveal().actual());
        assertEquals(B, c.reveal().loser(), "bid held, so the caller loses");
    }

    @Test void onesWildOnlyWhenEnabled() {
        Scripted rng = new Scripted().add(1, 1, 3, 3, 6, 1, 3, 4, 5, 6);
        LiarsDiceGame g = game(rng, A, B);
        g.start(A);
        assertEquals(3, g.count(3));
        assertEquals(3, g.count(1));

        LiarsDiceGame w = game(new Scripted().add(1, 1, 3, 3, 6, 1, 3, 4, 5, 6), A, B);
        w.setOnesWild(A, true);
        w.start(A);
        assertEquals(6, w.count(3), "three 3s + three ones");
        assertEquals(3, w.count(1), "ones are not double-counted when bidding ones");
    }

    // ------------------------------------------------------------ turn order

    @Test void turnsGoRoundTheTableAndLoserStartsNextRound() {
        LiarsDiceGame g = game(new Scripted(), A, B, C); // everyone rolls all 6s
        g.start(A);
        assertEquals(A, g.currentTurn());
        g.bid(A, 1, 6);
        assertEquals(B, g.currentTurn());
        g.bid(B, 2, 6);
        assertEquals(C, g.currentTurn());
        assertThrows(IllegalMoveException.class, () -> g.bid(C, 16, 6), "only 15 dice on the table");
        g.bid(C, 3, 6);
        assertEquals(A, g.currentTurn(), "wraps round to the first seat");
    }

    @Test void loserOpensTheNextRound() {
        LiarsDiceGame g = game(new Scripted(), A, B, C); // all 6s
        g.start(A);
        g.bid(A, 15, 6); // true: 15 sixes
        g.call(B);       // B loses
        assertEquals(4, g.diceCount(B));
        for (int i = 0; i < LiarsDiceGame.REVEAL_TICKS; i++) g.tick();
        assertEquals(Phase.BIDDING, g.phase());
        assertEquals(B, g.currentTurn());
        assertNull(g.currentBid());
        assertEquals(4, g.diceOf(B).length, "rerolled with one fewer die");
    }

    // ------------------------------------------------------------ elimination and winning

    /** With every die a 6: makes {@code loser} lose the next call (a false bid of fives, or calling a true bid of sixes). */
    static List<Event> makeLose(LiarsDiceGame g, UUID loser) {
        if (g.phase() == Phase.REVEAL) for (int k = 0; k < LiarsDiceGame.REVEAL_TICKS; k++) g.tick();
        if (g.currentTurn().equals(loser)) {
            g.bid(loser, 1, 5);
            return g.call(g.currentTurn());
        }
        int q = 1;
        while (!g.currentTurn().equals(loser)) g.bid(g.currentTurn(), q++, 6);
        return g.call(loser);
    }

    @Test void eliminationAndWinPaysPot() {
        LiarsDiceGame g = game(new Scripted(), A, B); // all 6s forever
        g.setAnte(A, 3);
        g.start(A);
        assertEquals(6, g.pot());
        assertEquals(java.util.Set.of(A, B), g.paidAnte());
        List<Event> last = List.of();
        for (int i = 0; i < 5; i++) last = makeLose(g, B);
        assertEquals(Phase.FINISHED, g.phase());
        Won w = only(last, Won.class);
        assertEquals(A, w.player());
        assertEquals(6, w.pot());
        assertEquals(A, g.winner());
        assertEquals(0, g.diceCount(B));
        assertEquals(5, g.diceCount(A));
        assertTrue(last.stream().anyMatch(e -> e instanceof LiarsDiceGame.Eliminated el && el.player().equals(B)));
        assertTrue(g.paidAnte().isEmpty());
        assertThrows(IllegalMoveException.class, () -> g.bid(A, 1, 1), "no play after the game ends");
    }

    @Test void eliminatedPlayerIsSkipped() {
        LiarsDiceGame g = game(new Scripted(), A, B, C); // all 6s
        g.start(A);
        for (int i = 0; i < 5; i++) makeLose(g, B);
        assertEquals(0, g.diceCount(B));
        assertEquals(Phase.REVEAL, g.phase());
        for (int k = 0; k < LiarsDiceGame.REVEAL_TICKS; k++) g.tick();
        assertEquals(C, g.currentTurn(), "B lost but is out, so the next seat opens");
        g.bid(C, 1, 6);
        assertEquals(A, g.currentTurn());
        g.bid(A, 2, 6);
        assertEquals(C, g.currentTurn(), "B is skipped");
        assertEquals(0, g.diceOf(B).length);
        assertEquals(10, g.totalDice());
    }

    // ------------------------------------------------------------ leaving, forfeit, timer

    @Test void forfeitMidRoundRestartsRoundWithoutLeaver() {
        LiarsDiceGame g = game(new Scripted(), A, B, C);
        g.start(A);
        g.bid(A, 2, 3);
        List<Event> ev = g.leave(B); // B's turn
        assertTrue(ev.stream().anyMatch(e -> e instanceof LiarsDiceGame.Forfeited));
        assertEquals(Phase.BIDDING, g.phase());
        assertNull(g.currentBid(), "round restarted");
        assertEquals(C, g.currentTurn(), "player after the leaver opens");
        assertEquals(10, g.totalDice());
        assertTrue(g.isForfeited(B));
        g.bid(C, 1, 2);
        assertEquals(A, g.currentTurn(), "B is skipped");
    }

    @Test void forfeitDownToOnePlayerEndsGame() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        g.setAnte(A, 2);
        g.start(A);
        Won w = only(g.leave(A), Won.class);
        assertEquals(B, w.player());
        assertEquals(4, w.pot(), "the leaver's ante stays in the pot");
        assertEquals(List.of(B), g.players(), "forfeited seats are cleared at the end");
    }

    @Test void leaveDuringRevealWhenLoserLeaves() {
        LiarsDiceGame g = game(new Scripted(), A, B, C);
        g.start(A);
        g.bid(A, 1, 6);
        g.call(B); // B loses, reveal
        g.leave(B);
        for (int k = 0; k < LiarsDiceGame.REVEAL_TICKS; k++) g.tick();
        assertEquals(C, g.currentTurn(), "next active after the departed loser starts");
    }

    @Test void lobbyLeaveFreesSeatAndHostPasses() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        g.leave(A);
        assertEquals(B, g.host());
        assertThrows(IllegalMoveException.class, () -> g.start(B), "one player cannot start");
        g.join(C);
        g.start(B);
        assertEquals(B, g.currentTurn());
    }

    @Test void timerCallsWhenABidStandsAndBidsWhenOpening() {
        LiarsDiceGame g = game(new Scripted().add(3, 3, 3, 5, 6), A, B);
        g.setTurnTicks(40);
        g.start(A);
        List<Event> ev = List.of();
        for (int i = 0; i < 40; i++) ev = g.tick();
        assertTrue(ev.get(0) instanceof LiarsDiceGame.TimedOut t && t.player().equals(A));
        assertEquals(new Bid(1, 3), g.currentBid(), "opening auto-bid: one of A's most common face");
        for (int i = 0; i < 39; i++) assertTrue(g.tick().isEmpty());
        ev = g.tick();
        assertTrue(ev.stream().anyMatch(e -> e instanceof Called));
        assertEquals(Phase.REVEAL, g.phase());
    }

    @Test void bidResetsTheTimer() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        g.setTurnTicks(40);
        g.start(A);
        for (int i = 0; i < 30; i++) g.tick();
        g.bid(A, 1, 2);
        assertEquals(40, g.ticksLeft());
    }

    // ------------------------------------------------------------ setup rules

    @Test void onlyHostSetsUpAndNotDuringPlay() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        assertThrows(IllegalMoveException.class, () -> g.setAnte(B, 1));
        assertThrows(IllegalMoveException.class, () -> g.setAnte(A, 65));
        assertThrows(IllegalMoveException.class, () -> g.start(B));
        g.setAnte(A, 1);
        g.start(A);
        assertThrows(IllegalMoveException.class, () -> g.setAnte(A, 2));
        assertThrows(IllegalMoveException.class, () -> g.join(C), "no joining mid-game");
        assertThrows(IllegalMoveException.class, () -> g.join(A), "already seated");
    }

    @Test void tableHoldsSixAtMost() {
        LiarsDiceGame g = new LiarsDiceGame(new Scripted());
        for (int i = 0; i < 6; i++) g.join(new UUID(1, i));
        assertThrows(IllegalMoveException.class, () -> g.join(new UUID(1, 99)));
    }

    @Test void privacyOnlyOwnDiceUntilReveal() {
        LiarsDiceGame g = game(new Scripted().add(1, 2, 3, 4, 5, 6, 6, 6, 6, 6), A, B);
        g.start(A);
        assertArrayEquals(new int[]{1, 2, 3, 4, 5}, g.diceOf(A));
        assertNull(g.lastReveal(), "nothing public before a call");
        int[] copy = g.diceOf(A);
        copy[0] = 6;
        assertEquals(1, g.diceOf(A)[0], "callers get a copy, not the live array");
    }

    @Test void playAgainAfterFinish() {
        LiarsDiceGame g = game(new Scripted(), A, B);
        g.start(A);
        g.leave(B);
        assertEquals(Phase.FINISHED, g.phase());
        g.join(C);
        assertEquals(Phase.LOBBY, g.phase());
        g.start(A);
        assertEquals(5, g.diceCount(C));
        assertEquals(5, g.diceCount(A));
    }

    @Test void mostCommonFacePrefersHigherOnTies() {
        assertEquals(5, LiarsDiceGame.mostCommonFace(new int[]{2, 2, 5, 5, 1}));
        assertEquals(1, LiarsDiceGame.mostCommonFace(new int[]{1, 1, 1, 4}));
        assertEquals(6, LiarsDiceGame.mostCommonFace(new int[]{6}));
    }

    /** Random games with random legal actions must always end with exactly one winner and consistent dice counts. */
    @Test void randomGamesAlwaysTerminateWithOneWinner() {
        Random r = new Random(1234);
        for (int game = 0; game < 300; game++) {
            int n = 2 + r.nextInt(5);
            UUID[] ps = new UUID[n];
            for (int i = 0; i < n; i++) ps[i] = new UUID(7, i);
            LiarsDiceGame g = new LiarsDiceGame(new Random(game));
            for (UUID p : ps) g.join(p);
            g.setTurnTicks(20);
            g.start(ps[0]);
            int guard = 0;
            while (g.phase() != Phase.FINISHED && guard++ < 100_000) {
                int roll = r.nextInt(100);
                if (roll < 2) { g.leave(ps[r.nextInt(n)]); continue; }
                if (roll < 10 || g.phase() != Phase.BIDDING) { g.tick(); continue; }
                UUID t = g.currentTurn();
                Bid cur = g.currentBid();
                if (cur != null && (roll < 40 || cur.quantity() >= g.totalDice())) { g.call(t); continue; }
                int q = cur == null ? 1 : cur.quantity() + (r.nextBoolean() ? 1 : 0);
                int f = cur == null || q > cur.quantity() ? 1 + r.nextInt(6) : cur.face() + 1;
                if (f > 6) { q++; f = 1; }
                if (q > g.totalDice()) { g.call(t); continue; }
                g.bid(t, q, f);
                int sum = 0;
                for (UUID p : ps) sum += g.diceCount(p);
                assertEquals(sum, g.totalDice());
            }
            assertEquals(Phase.FINISHED, g.phase(), "game " + game + " did not finish");
            assertNotNull(g.winner());
            long alive = Arrays.stream(ps).filter(p -> g.diceCount(p) > 0).count();
            assertEquals(1, alive);
        }
    }
}
