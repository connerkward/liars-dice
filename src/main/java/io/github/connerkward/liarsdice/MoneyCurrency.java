package io.github.connerkward.liarsdice;

import io.github.connerkward.currency.Currency;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Tradewind Currency delegate. Only ever classloaded by {@link Money} when tradewind_currency is present. */
final class MoneyCurrency {
    private MoneyCurrency() {}

    static List<ItemStack> stacks(long n) { return Currency.stacks(n); }
    static long count(Player p) { return Currency.count(p); }
    static boolean take(Player p, long n) { return Currency.take(p, n); }
    static void pay(Player p, long n) { Currency.pay(p, n); }
    static String format(long n) { return Currency.format(n); }
    static String plural() { return Currency.def().plural(); }
}
