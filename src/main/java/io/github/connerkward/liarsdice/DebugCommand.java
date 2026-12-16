package io.github.connerkward.liarsdice;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

import java.util.UUID;

/**
 * Operator-only test driver: {@code /liarsdice simulate <table pos> [turnSeconds] [ante]} seats two fake players at a
 * placed table, gives them the ante, and plays the opening through the same server entry points the network packets
 * use (join, set ante, start, bid, an illegal bid, a raise, a call). The rest of the game then plays itself out on the
 * turn timer, which this command shortens. Every announcement is written to the server log.
 * {@code /liarsdice move <1|2> <pos>} moves simulated player A or B (walk-away test).
 */
final class DebugCommand {
    private DebugCommand() {}

    static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("tradewind_liars_dice").requires(s -> s.hasPermission(2))
                .then(Commands.literal("simulate")
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(c -> simulate(c, 3, 0))
                                .then(Commands.argument("turnSeconds", IntegerArgumentType.integer(1, 120))
                                        .executes(c -> simulate(c, IntegerArgumentType.getInteger(c, "turnSeconds"), 0))
                                        .then(Commands.argument("ante", IntegerArgumentType.integer(0, 64))
                                                .executes(c -> simulate(c, IntegerArgumentType.getInteger(c, "turnSeconds"),
                                                        IntegerArgumentType.getInteger(c, "ante")))))))
                // Move a simulated player, e.g. away from the table to test the walk-away forfeit.
                .then(Commands.literal("move")
                        .then(Commands.argument("player", IntegerArgumentType.integer(1, 2))
                                .then(Commands.argument("to", BlockPosArgument.blockPos()).executes(c -> {
                                    int n = IntegerArgumentType.getInteger(c, "player");
                                    BlockPos to = BlockPosArgument.getBlockPos(c, "to");
                                    ServerPlayer p = FakePlayerFactory.get(c.getSource().getLevel(), profile(n));
                                    p.setPos(to.getX() + 0.5, to.getY(), to.getZ() + 0.5);
                                    c.getSource().sendSuccess(() -> Component.literal("[liarsdice] moved " + p.getGameProfile().getName() + " to " + to.toShortString()), true);
                                    return 1;
                                })))));
    }

    private static int simulate(CommandContext<CommandSourceStack> c, int turnSeconds, int ante) {
        ServerLevel level = c.getSource().getLevel();
        BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
        if (!LiarsDice.isGameBlock(level.getBlockState(pos))) {
            c.getSource().sendFailure(Component.literal("No dice table at " + pos.toShortString()));
            return 0;
        }
        ServerPlayer a = fake(level, pos, "DicerA", 1, ante);
        ServerPlayer b = fake(level, pos, "DicerB", 2, ante);
        TableManager.use(a, pos);
        TableManager.use(b, pos);
        TableManager.Table t = TableManager.table(level, pos);
        TableManager.setTurnSeconds(t, turnSeconds);
        TableManager.action(a, pos, Net.Action.ANTE, ante, 0);
        TableManager.action(b, pos, Net.Action.ANTE, 5, 0);          // rejected: not the host
        TableManager.action(b, pos, Net.Action.START, 0, 0);         // rejected: not the host
        TableManager.action(a, pos, Net.Action.START, 0, 0);
        TableManager.action(b, pos, Net.Action.BID, 1, 2);           // rejected: not B's turn
        TableManager.action(a, pos, Net.Action.BID, 2, 3);
        TableManager.action(b, pos, Net.Action.BID, 2, 2);           // rejected: not a raise
        TableManager.action(b, pos, Net.Action.BID, 3, 3);
        TableManager.action(a, pos, Net.Action.CALL, 0, 0);
        boolean recipe = level.getServer().getRecipeManager().byKey(LiarsDice.id("dice_table")).isPresent();
        c.getSource().sendSuccess(() -> Component.literal("[liarsdice] simulating at " + pos.toShortString()
                + ": turn " + turnSeconds + " s, ante " + ante + ", recipe loaded: " + recipe + "; see the server log"), true);
        return 1;
    }

    private static GameProfile profile(int n) { return new GameProfile(new UUID(0x11cea5d1ceL, n), n == 1 ? "DicerA" : "DicerB"); }

    private static ServerPlayer fake(ServerLevel level, BlockPos pos, String name, int n, int ante) {
        ServerPlayer p = FakePlayerFactory.get(level, profile(n));
        p.setPos(pos.getX() + 0.5 + (n == 1 ? 1.2 : -1.2), pos.getY(), pos.getZ() + 0.5);
        p.getInventory().clearContent();
        if (ante > 0) Money.pay(p, ante);
        return p;
    }
}
