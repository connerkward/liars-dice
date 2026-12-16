package io.github.connerkward.liarsdice;

/** Pure fallback-money arithmetic and text (no Minecraft classes, unit-tested). */
public final class MoneyMath {
    private MoneyMath() {}

    /** Items needed for the given units. */
    public static long itemsFor(long units, int itemsPerUnit) {
        return units * Math.max(1, itemsPerUnit);
    }

    /** Whole units a stock of items is worth. */
    public static long unitsOf(long items, int itemsPerUnit) {
        return items / Math.max(1, itemsPerUnit);
    }

    /** "1 Emerald", "3 Emeralds". */
    public static String format(long units, String itemName) {
        return units + " " + itemName + (units == 1 ? "" : "s");
    }
}
