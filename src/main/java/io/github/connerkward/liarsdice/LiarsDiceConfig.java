package io.github.connerkward.liarsdice;

import net.neoforged.neoforge.common.ModConfigSpec;

/** {@code config/tradewind_liars_dice-common.toml}. */
public final class LiarsDiceConfig {
    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.ConfigValue<String> MONEY_ITEM;
    private static final ModConfigSpec.IntValue MONEY_ITEMS_PER_UNIT;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("money");
        MONEY_ITEM = b.comment("Fallback money, used ONLY when the Tradewind Currency mod is not installed (with it, its currency.json decides).")
                .define("fallbackItem", "minecraft:emerald");
        MONEY_ITEMS_PER_UNIT = b.comment("Fallback money: items that make up 1 ante/pot unit. Default 1.")
                .defineInRange("fallbackItemsPerUnit", 1, 1, 64);
        b.pop();
        SPEC = b.build();
    }

    private LiarsDiceConfig() {}

    static String fallbackItem() {
        try { return SPEC.isLoaded() ? MONEY_ITEM.get() : "minecraft:emerald"; }
        catch (RuntimeException e) { return "minecraft:emerald"; }
    }

    static int itemsPerUnit() {
        try { return SPEC.isLoaded() ? MONEY_ITEMS_PER_UNIT.get() : 1; }
        catch (RuntimeException e) { return 1; }
    }
}
