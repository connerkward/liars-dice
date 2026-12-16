package io.github.connerkward.liarsdice.client;

import io.github.connerkward.liarsdice.Money;
import io.github.connerkward.liarsdice.Net;
import io.github.connerkward.liarsdice.Net.Action;
import io.github.connerkward.liarsdice.Net.TableState;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * The one dice screen. Top: everyone at the table with their dice (hidden as blanks until a call, then the real faces,
 * the counted face highlighted). Middle: the current bid and whose turn it is. Bottom: your own dice and the controls:
 * quantity stepper, six face buttons, Bid, Liar!. Closing the screen does not leave the game; right-click the table
 * to reopen. Keys: Enter bid, L liar, Up/Down quantity, Left/Right or 1-6 face, Esc close.
 */
public final class DiceTableScreen extends Screen {
    private static final int PANEL_W = 300, PANEL_H = 236;
    private static final int GOLD = 0xFFE0B050, WHITE = 0xFFFFFFFF, GRAY = 0xFFA0A0A0, DARK = 0xFF707070, RED = 0xFFE05050,
            GREEN = 0xFF70D070, AQUA = 0xFF70D0E0;
    private static final String[] PLURAL = {"", "ones", "twos", "threes", "fours", "fives", "sixes"};

    private TableState s;
    private long receivedAt;
    private int qty = 1, face = 2;
    private int lastBidQ = -1, lastBidF = -1, lastPhase = -1;
    private int left, top;
    private Button bidButton, liarButton;

    DiceTableScreen(TableState s) {
        super(Component.literal("Liar's Dice"));
        update0(s);
    }

    BlockPos pos() { return s.pos(); }

    void update(TableState next) {
        update0(next);
        rebuildWidgets();
    }

    private void update0(TableState next) {
        s = next;
        receivedAt = Util.getMillis();
        // Reset the stepper to a sensible next bid whenever the bid on the table changes.
        if (s.bidQ() != lastBidQ || s.bidF() != lastBidF || s.phase() != lastPhase) {
            if (s.bidQ() == 0) { qty = 1; face = mostCommon(s.yours()); }
            else { qty = Math.min(s.bidQ() + 1, Math.max(1, s.totalDice())); face = s.bidF(); }
            lastBidQ = s.bidQ(); lastBidF = s.bidF(); lastPhase = s.phase();
        }
    }

    void closeQuietly() { super.onClose(); }

    @Override public void onClose() {
        send(Action.CLOSE, 0, 0);
        super.onClose();
    }

    @Override public boolean isPauseScreen() { return false; }

    private boolean seated() { return s.self() >= 0; }
    private boolean isHost() { return s.self() >= 0 && s.self() == s.host(); }
    private boolean myTurn() { return s.phase() == Net.PHASE_BIDDING && s.self() >= 0 && s.turn() == s.self(); }
    private boolean active() { return s.self() >= 0 && s.dice()[s.self()] > 0; }

    private boolean legalBid() {
        if (qty < 1 || qty > s.totalDice() || face < 1 || face > 6) return false;
        return s.bidQ() == 0 || qty > s.bidQ() || (qty == s.bidQ() && face > s.bidF());
    }

    private void send(Action a, int x, int y) { PacketDistributor.sendToServer(new Net.TableAction(s.pos(), a, x, y)); }

    // ---------------------------------------------------------------- layout

    @Override
    protected void init() {
        int w = Math.min(PANEL_W, width - 8);
        left = (width - w) / 2;
        top = Math.max(4, (height - PANEL_H) / 2);
        int cx = width / 2;
        bidButton = liarButton = null;

        // Leave / forfeit, top right of the panel.
        if (seated()) {
            boolean inPlay = s.phase() == Net.PHASE_BIDDING || s.phase() == Net.PHASE_REVEAL;
            Button leave = Button.builder(Component.literal(inPlay ? "Forfeit" : "Leave"), b -> send(Action.LEAVE, 0, 0))
                    .bounds(left + w - 52, top + 4, 48, 14).build();
            leave.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                    inPlay ? "Leave the game. You lose your dice and your ante." : "Give up your seat.")));
            addRenderableWidget(leave);
        }

        int y = top + 160;
        switch (s.phase()) {
            case Net.PHASE_LOBBY, Net.PHASE_FINISHED -> {
                if (!seated()) {
                    addRenderableWidget(Button.builder(Component.literal("Join the table"), b -> send(Action.JOIN, 0, 0))
                            .bounds(cx - 60, y + 8, 120, 20).build());
                } else if (isHost()) {
                    addRenderableWidget(Button.builder(Component.literal("-"), b -> send(Action.ANTE, Math.max(0, s.ante() - 1), 0))
                            .bounds(cx - 140, y, 20, 20).build());
                    addRenderableWidget(Button.builder(Component.literal("+"), b -> send(Action.ANTE, Math.min(64, s.ante() + 1), 0))
                            .bounds(cx - 54, y, 20, 20).build());
                    addRenderableWidget(Button.builder(Component.literal("Ones wild: " + (s.onesWild() ? "On" : "Off")),
                            b -> send(Action.WILD, s.onesWild() ? 0 : 1, 0)).bounds(cx - 26, y, 90, 20).build());
                    Button start = Button.builder(Component.literal(s.phase() == Net.PHASE_FINISHED ? "Play again" : "Start game"),
                            b -> send(Action.START, 0, 0)).bounds(cx + 70, y, 70, 20).build();
                    start.active = s.names().size() >= 2;
                    if (!start.active) start.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                            Component.literal("Needs at least 2 players at the table.")));
                    addRenderableWidget(start);
                }
            }
            case Net.PHASE_BIDDING -> {
                if (active()) {
                    addRenderableWidget(Button.builder(Component.literal("-"), b -> step(-1)).bounds(cx - 140, y, 16, 20).build());
                    addRenderableWidget(Button.builder(Component.literal("+"), b -> step(1)).bounds(cx - 100, y, 16, 20).build());
                    for (int f = 1; f <= 6; f++) addRenderableWidget(new FaceButton(cx - 76 + (f - 1) * 22, y, f));
                    bidButton = addRenderableWidget(Button.builder(Component.empty(), b -> bid()).bounds(cx + 58, y, 82, 20).build());
                    liarButton = addRenderableWidget(Button.builder(Component.literal("Liar!"), b -> call())
                            .bounds(cx - 140, y + 24, 280, 20).build());
                    refreshButtons();
                }
            }
            default -> {}
        }
    }

    private void refreshButtons() {
        if (bidButton != null) {
            bidButton.setMessage(Component.literal("Bid " + qty + " × " + PLURAL[face]));
            bidButton.active = myTurn() && legalBid();
        }
        if (liarButton != null) {
            liarButton.active = myTurn() && s.bidQ() > 0;
            liarButton.setMessage(Component.literal(s.bidQ() > 0 ? "Liar!  (call " + s.names().get(Math.max(0, s.bidder())) + "'s bid)" : "Liar!"));
        }
    }

    private void step(int d) { qty = Math.max(1, Math.min(Math.max(1, s.totalDice()), qty + d)); refreshButtons(); }
    private void pickFace(int f) { face = f; refreshButtons(); }
    private void bid() { if (myTurn() && legalBid()) send(Action.BID, qty, face); }
    private void call() { if (myTurn() && s.bidQ() > 0) send(Action.CALL, 0, 0); }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (s.phase() == Net.PHASE_BIDDING && active()) {
            switch (key) {
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> { bid(); return true; }
                case GLFW.GLFW_KEY_L -> { call(); return true; }
                case GLFW.GLFW_KEY_UP -> { step(1); return true; }
                case GLFW.GLFW_KEY_DOWN -> { step(-1); return true; }
                case GLFW.GLFW_KEY_RIGHT -> { pickFace(Math.min(6, face + 1)); return true; }
                case GLFW.GLFW_KEY_LEFT -> { pickFace(Math.max(1, face - 1)); return true; }
                default -> {
                    if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_6) { pickFace(key - GLFW.GLFW_KEY_0); return true; }
                }
            }
        }
        return super.keyPressed(key, scan, mods);
    }

    // ---------------------------------------------------------------- drawing

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        // No blur: keep the deck and the sea visible behind the table.
        int w = Math.min(PANEL_W, width - 8);
        g.fill(left - 2, top - 2, left + w + 2, top + PANEL_H + 2, 0xFF3A2614);
        g.fill(left, top, left + w, top + PANEL_H, 0xE0201810);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        int w = Math.min(PANEL_W, width - 8);
        int cx = width / 2;
        g.drawString(font, "Liar's Dice", left + 6, top + 7, GOLD);
        String stakes = s.pot() > 0 ? "Pot: " + Money.format(s.pot()) : s.ante() > 0 ? "Ante: " + Money.format(s.ante()) : "No stakes";
        g.drawString(font, stakes, left + 80, top + 7, s.pot() > 0 || s.ante() > 0 ? GREEN : GRAY);

        // Players with their dice.
        boolean reveal = !s.reveal().isEmpty();
        int y = top + 22;
        for (int i = 0; i < s.names().size(); i++) {
            int n = s.dice()[i];
            boolean turn = i == s.turn();
            int color = n < 0 ? DARK : (n == 0 && s.phase() != Net.PHASE_LOBBY ? DARK : (turn ? GOLD : WHITE));
            if (turn) g.drawString(font, "▶", left + 6, y + 2, GOLD);
            String name = s.names().get(i) + (i == s.self() ? " (you)" : "");
            g.drawString(font, font.plainSubstrByWidth(name, 96), left + 16, y + 1, color);
            int dx = left + 116;
            if (reveal && i < s.reveal().size() && s.reveal().get(i).length > 0) {
                for (int d : s.reveal().get(i)) {
                    boolean counts = d == s.revF() || (s.onesWild() && d == 1 && s.revF() != 1);
                    drawDie(g, dx, y, 11, d, counts ? 0xFFFFE070 : 0xFFE8E0D0, counts);
                    dx += 13;
                }
            } else if (n > 0 && s.phase() != Net.PHASE_LOBBY) {
                for (int k = 0; k < n; k++) { drawHidden(g, dx, y, 11); dx += 13; }
            }
            String tag = n < 0 ? "left" : (n == 0 && s.phase() != Net.PHASE_LOBBY && s.phase() != Net.PHASE_FINISHED) ? "out"
                    : i == s.winner() ? "winner" : i == s.revLoser() && reveal ? "-1 die" : i == s.host() && s.phase() == Net.PHASE_LOBBY ? "host" : "";
            g.drawString(font, tag, left + w - 6 - font.width(tag), y + 2, tag.equals("winner") ? GREEN : tag.equals("-1 die") ? RED : GRAY);
            y += 13;
        }
        if (s.names().isEmpty()) g.drawCenteredString(font, "Nobody at the table.", cx, y + 2, GRAY);

        // Middle: bid / result / lobby text.
        int my0 = top + 104;
        g.fill(left + 4, my0 - 4, left + w - 4, my0 - 3, 0x60FFFFFF);
        switch (s.phase()) {
            case Net.PHASE_LOBBY -> {
                String who = s.host() >= 0 ? s.names().get(s.host()) : "the first player";
                g.drawCenteredString(font, s.names().size() < 2 ? "Waiting for players. Right-click the table to sit down (2 to 6)."
                        : isHost() ? "Set the ante, then start." : "Waiting for " + who + " to start.", cx, my0 + 4, WHITE);
                if (isHost()) {
                    g.drawString(font, "Ante", cx - 140, top + 148, GRAY);
                    g.drawCenteredString(font, s.ante() + "", cx - 87, top + 166, GREEN);
                }
            }
            case Net.PHASE_BIDDING -> {
                if (s.bidQ() > 0) {
                    String by = s.names().get(s.bidder()) + " bids";
                    int bw = font.width(by) + 6 + 18 + font.width(" × " + s.bidQ()) ;
                    int bx = cx - bw / 2;
                    g.drawString(font, by, bx, my0 + 5, GRAY);
                    bx += font.width(by) + 6;
                    g.drawString(font, s.bidQ() + " ×", bx, my0 + 5, WHITE);
                    drawDie(g, bx + font.width(s.bidQ() + " ×") + 4, my0, 18, s.bidF(), 0xFFF0E8D8, false);
                } else {
                    g.drawCenteredString(font, "No bid yet.", cx, my0 + 5, GRAY);
                }
                int secs = Math.max(0, s.secondsLeft() - (int) ((Util.getMillis() - receivedAt) / 1000));
                String turn = myTurn() ? "Your turn" : s.turn() >= 0 ? s.names().get(s.turn()) + "'s turn" : "";
                g.drawCenteredString(font, turn + "  ·  " + secs + " s", cx, my0 + 21, myTurn() ? GOLD : GRAY);
            }
            case Net.PHASE_REVEAL, Net.PHASE_FINISHED -> {
                if (reveal) {
                    String res = s.names().get(Math.max(0, s.revCaller())) + " called " + s.revQ() + " × " + PLURAL[s.revF()]
                            + ": there " + (s.revActual() == 1 ? "was 1" : "were " + s.revActual()) + ".";
                    g.drawCenteredString(font, res, cx, my0 + 4, WHITE);
                    if (s.revLoser() >= 0)
                        g.drawCenteredString(font, s.names().get(s.revLoser()) + " loses a die.", cx, my0 + 16, RED);
                }
                if (s.phase() == Net.PHASE_FINISHED && s.winner() >= 0)
                    g.drawCenteredString(font, s.names().get(s.winner()) + " wins!", cx, my0 + 28, GREEN);
                else if (s.phase() == Net.PHASE_REVEAL)
                    g.drawCenteredString(font, "Next round in " + Math.max(0, s.secondsLeft() - (int) ((Util.getMillis() - receivedAt) / 1000)) + " s", cx, my0 + 28, GRAY);
            }
            default -> {}
        }

        // Your dice.
        if (seated() && s.yours().length > 0 && s.phase() == Net.PHASE_BIDDING) {
            int dy = top + 136;
            g.drawString(font, "Your dice", left + 6, dy + 6, GRAY);
            int dx = left + 70;
            for (int d : s.yours()) { drawDie(g, dx, dy, 18, d, 0xFFF0E8D8, false); dx += 22; }
        }
        if (s.phase() == Net.PHASE_BIDDING && active()) g.drawCenteredString(font, qty + "", cx - 111, top + 166, WHITE);
        if (s.phase() == Net.PHASE_BIDDING && !active() && seated())
            g.drawCenteredString(font, "You are out. Watch, or leave the table.", cx, top + 168, GRAY);
        if (!seated() && s.phase() != Net.PHASE_LOBBY && s.phase() != Net.PHASE_FINISHED)
            g.drawCenteredString(font, "Watching. You can join when this game ends.", cx, top + 168, GRAY);

        // Status and key hints.
        g.drawCenteredString(font, font.plainSubstrByWidth(s.status(), w - 8), cx, top + PANEL_H - 24, AQUA);
        g.drawCenteredString(font, "Enter bid · L liar · ↑↓ count · 1-6 face · Esc close (game goes on)",
                cx, top + PANEL_H - 11, DARK);
    }

    private static void drawHidden(GuiGraphics g, int x, int y, int size) {
        g.fill(x, y, x + size, y + size, 0xFF6A4A2A);
        g.fill(x + 1, y + 1, x + size - 1, y + size - 1, 0xFF8A6238);
    }

    static void drawDie(GuiGraphics g, int x, int y, int size, int face, int bg, boolean highlight) {
        g.fill(x, y, x + size, y + size, highlight ? 0xFFB08020 : 0xFF404040);
        g.fill(x + 1, y + 1, x + size - 1, y + size - 1, bg);
        int p = Math.max(2, size / 6);
        int a = x + size / 4 - p / 2, b = x + size / 2 - p / 2, c = x + size * 3 / 4 - p / 2;
        int r = y + size / 4 - p / 2, m = y + size / 2 - p / 2, t = y + size * 3 / 4 - p / 2;
        int col = 0xFF202020;
        boolean[] on = switch (face) {
            case 1 -> new boolean[]{false, false, false, false, true, false, false, false, false};
            case 2 -> new boolean[]{true, false, false, false, false, false, false, false, true};
            case 3 -> new boolean[]{true, false, false, false, true, false, false, false, true};
            case 4 -> new boolean[]{true, false, true, false, false, false, true, false, true};
            case 5 -> new boolean[]{true, false, true, false, true, false, true, false, true};
            default -> new boolean[]{true, false, true, true, false, true, true, false, true};
        };
        int[] xs = {a, b, c}, ys = {r, m, t};
        for (int i = 0; i < 9; i++) if (on[i]) g.fill(xs[i % 3], ys[i / 3], xs[i % 3] + p, ys[i / 3] + p, col);
    }

    private static int mostCommon(int[] dice) {
        int[] n = new int[7];
        int best = 2;
        for (int d : dice) n[d]++;
        for (int f = 1; f <= 6; f++) if (n[f] > n[best] || (n[f] == n[best] && f > best)) best = f;
        return best;
    }

    /** A face picker button drawn as a die; the selected face is outlined. */
    private final class FaceButton extends AbstractButton {
        private final int f;
        FaceButton(int x, int y, int f) { super(x, y, 20, 20, Component.literal(String.valueOf(f))); this.f = f; }
        @Override public void onPress() { pickFace(f); }
        @Override protected void renderWidget(GuiGraphics g, int mx, int my, float pt) {
            boolean sel = face == f;
            if (sel) g.fill(getX() - 1, getY() - 1, getX() + 21, getY() + 21, 0xFFFFE070);
            drawDie(g, getX() + 1, getY() + 1, 18, f, isHoveredOrFocused() ? 0xFFFFFFFF : 0xFFE0D8C8, false);
        }
        @Override protected void updateWidgetNarration(NarrationElementOutput out) {
            out.add(NarratedElementType.TITLE, Component.literal("Face " + f + (face == f ? ", selected" : "")));
        }
    }
}
