package io.github.connerkward.liarsdice;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A 1x1 table. Right-click joins the table's game (or watches one in progress) and opens the dice screen.
 * The game itself lives in {@link TableManager}, keyed by this block's position; no block entity is needed.
 */
public final class DiceTableBlock extends Block {
    public static final MapCodec<DiceTableBlock> CODEC = simpleCodec(DiceTableBlock::new);
    private static final VoxelShape SHAPE = Shapes.or(
            box(0, 13, 0, 16, 16, 16),
            box(5, 2, 5, 11, 13, 11),
            box(3, 0, 3, 13, 2, 13));

    public DiceTableBlock(Properties props) { super(props); }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) { return SHAPE; }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer sp) TableManager.use(sp, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (level instanceof ServerLevel sl && !state.is(newState.getBlock())) TableManager.tableGone(sl, pos);
        super.onRemove(state, level, pos, newState, moved);
    }
}
