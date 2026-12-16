# Liar's Dice (NeoForge 1.21.1)

A Dice Table block for playing liar's dice with other players. No bots, no dependencies.

## How to play

1. Craft a **Dice Table** (bone over three planks over one plank), place it, and right-click it to sit down. 2 to 6 players.
   Or craft a **Dice Mat** (green carpet, bone, green carpet) and lay it on any deck or floor: same game, one pixel high. Right-click the mat to join or reopen the screen. Distance checks use the vanilla
   reach test, so a mat on a moving ship deck (Sable hull, Create contraption) stays in reach of players riding it;
   there is no dependency on either mod.
2. The first player to sit is the host: set an optional emerald ante (0 = no stakes), then press **Start game**.

Tradewind Currency is optional (0.1.3): with it the ante is paid in its currency; without it the ante is a configurable item (`[money]` in `tradewind_liars_dice-common.toml`, default `minecraft:emerald`).
3. Everyone gets 5 hidden dice. On your turn, **bid** (for example "4 × fives": at least four 5s across all dice on the
   table) by raising the count, or keeping the count and raising the face; or press **Liar!** to call the last bid.
4. All dice are revealed. If the bid holds, the caller loses a die; if not, the bidder does. The loser opens the next round.
5. A player with no dice is out. The last player with dice wins the pot.

Keys in the screen: Enter bid, L liar, Up/Down count, Left/Right or 1-6 face, Esc closes the screen (the game goes on;
right-click the table to reopen). Walking away (more than about 12 blocks for 10 s), disconnecting or pressing Forfeit
loses your dice and your ante. If nobody acts within 45 s, the game calls "Liar!" for you (or opens with one of your
most common face). Breaking the table mid-game refunds every ante.

Build: `./gw build` (JDK 21). Rules: `src/main/java/.../core/LiarsDiceGame.java`, tests beside it in `src/test`.
Operator test driver: `/liarsdice simulate <x y z> [turnSeconds] [ante]` seats two fake players at a placed table.
