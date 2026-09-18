package com.kaboomenko.ktops.top;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ValueFormatterTest {

    @Test
    void compactNumbers() {
        assertEquals("999", ValueFormatter.compact(999, 1));
        assertEquals("1K", ValueFormatter.compact(1000, 1));
        assertEquals("1.5K", ValueFormatter.compact(1500, 1));
        assertEquals("1.2M", ValueFormatter.compact(1_234_567, 1));
        assertEquals("-2.5B", ValueFormatter.compact(-2_500_000_000D, 2));
        assertEquals("12.35K", ValueFormatter.compact(12_345, 2));
    }
}
