package io.github.connerkward.liarsdice;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

@Mod(LiarsDice.MODID)
public final class LiarsDice {
    public static final String MODID = "tradewind_liars_dice";
    public static final Logger LOG = LogUtils.getLogger();

    static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);

    public static final DeferredBlock<DiceTableBlock> DICE_TABLE = BLOCKS.registerBlock("dice_table", DiceTableBlock::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_PLANKS).noOcclusion());
    public static final DeferredItem<BlockItem> DICE_TABLE_ITEM = ITEMS.registerSimpleBlockItem(DICE_TABLE);
    public static final DeferredBlock<DiceMatBlock> DICE_MAT = BLOCKS.registerBlock("dice_mat", DiceMatBlock::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.GREEN_CARPET).noOcclusion());
    public static final DeferredItem<BlockItem> DICE_MAT_ITEM = ITEMS.registerSimpleBlockItem(DICE_MAT);

    public LiarsDice(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, LiarsDiceConfig.SPEC);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(Net::register);
        modBus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) { e.accept(DICE_TABLE_ITEM); e.accept(DICE_MAT_ITEM); }
        });
        TableManager.registerEvents(NeoForge.EVENT_BUS);
    }

    /** True for any block that hosts a game: the table or the deck mat. */
    public static boolean isGameBlock(BlockState state) { return state.is(DICE_TABLE.get()) || state.is(DICE_MAT.get()); }

    public static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(MODID, path); }
}
