package io.github.connerkward.liarsdice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MoneyMathTest {
    @Test void formatPluralises() {
        assertEquals("3 Emeralds", MoneyMath.format(3, "Emerald"));
        assertEquals("1 Emerald", MoneyMath.format(1, "Emerald"));
        assertEquals("0 Emeralds", MoneyMath.format(0, "Emerald"));
    }

    @Test void countAndCostRoundTrip() {
        assertEquals(7, MoneyMath.unitsOf(7, 1));
        assertEquals(3, MoneyMath.unitsOf(7, 2), "partial unit does not count");
        assertEquals(10, MoneyMath.itemsFor(5, 2));
        assertEquals(5, MoneyMath.itemsFor(5, 0), "non-positive ratio is treated as 1");
    }
}
