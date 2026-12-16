package io.github.connerkward.liarsdice;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;

/**
 * Money seam for liars-dice. With tradewind_currency installed everything delegates to its Currency; otherwise a
 * configurable fallback item is used ([money] in tradewind_liars_dice-common.toml, default minecraft:emerald, 1 unit = 1 item).
 */
public final class Money {
    private Money() {}

    private static Boolean present;

    public static boolean currencyMod() {
        if (present == null) {
            ModList ml = ModList.get();
            if (ml == null) return false;
            present = ml.isLoaded("tradewind_currency");
        }
        return present;
    }

    private static Item item() {
        ResourceLocation id = ResourceLocation.tryParse(LiarsDiceConfig.fallbackItem());
        Item it = id == null ? Items.AIR : BuiltInRegistries.ITEM.get(id);
        return it == Items.AIR ? Items.EMERALD : it;
    }

    private static int per() { return LiarsDiceConfig.itemsPerUnit(); }

    /** Stacks worth n units. */
    public static List<ItemStack> stacks(long n) {
        if (currencyMod()) return MoneyCurrency.stacks(n);
        List<ItemStack> out = new ArrayList<>();
        Item it = item();
        long left = MoneyMath.itemsFor(Math.max(0, n), per());
        while (left > 0) {
            int k = (int) Math.min(left, it.getDefaultMaxStackSize());
            out.add(new ItemStack(it, k));
            left -= k;
        }
        return out;
    }

    /** Units the player is carrying (main inventory + offhand). */
    public static long count(Player p) {
        if (currencyMod()) return MoneyCurrency.count(p);
        Item it = item();
        long items = 0;
        Inventory inv = p.getInventory();
        for (ItemStack s : inv.items) if (s.is(it)) items += s.getCount();
        for (ItemStack s : inv.offhand) if (s.is(it)) items += s.getCount();
        return MoneyMath.unitsOf(items, per());
    }

    /** Remove n units from the player; false (nothing removed) if they cannot cover it. */
    public static boolean take(Player p, long n) {
        if (currencyMod()) return MoneyCurrency.take(p, n);
        if (count(p) < n) return false;
        Item it = item();
        long left = MoneyMath.itemsFor(n, per());
        Inventory inv = p.getInventory();
        for (var list : List.of(inv.items, inv.offhand)) {
            for (ItemStack s : list) {
                if (left <= 0) break;
                if (!s.is(it)) continue;
                int t = (int) Math.min(left, s.getCount());
                s.shrink(t);
                left -= t;
            }
        }
        inv.setChanged();
        return true;
    }

    /** Give n units into the inventory (dropped at the feet when full). */
    public static void pay(Player p, long n) {
        if (currencyMod()) { MoneyCurrency.pay(p, n); return; }
        for (ItemStack s : stacks(n)) p.getInventory().placeItemBackInInventory(s);
        p.containerMenu.broadcastChanges();
    }

    public static String format(long n) {
        if (currencyMod()) return MoneyCurrency.format(n);
        return MoneyMath.format(n, item().getDescription().getString());
    }

    /** What the money is called, plural ("emeralds"). */
    public static String plural() {
        if (currencyMod()) return MoneyCurrency.plural();
        return item().getDescription().getString().toLowerCase(java.util.Locale.ROOT) + "s";
    }
}
