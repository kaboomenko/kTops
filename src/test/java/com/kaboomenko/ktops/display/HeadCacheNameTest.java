package com.kaboomenko.ktops.display;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HeadCacheNameTest {

    @Test
    void acceptsValidNames() {
        assertEquals("Steve", HeadCache.safeName("Steve"));
        assertEquals("x_Y-9", HeadCache.safeName("x_Y-9"));
        assertEquals("abcdefghijklmnop", HeadCache.safeName("abcdefghijklmnop"));
    }

    @Test
    void rejectsNamesTheServerWouldRefuse() {
        assertNull(HeadCache.safeName(null));
        assertNull(HeadCache.safeName(""));
        assertNull(HeadCache.safeName("Bedrock Player"));   // пробел
        assertNull(HeadCache.safeName("Игрок"));            // кириллица
        assertNull(HeadCache.safeName("abcdefghijklmnopq")); // 17 символов
        assertNull(HeadCache.safeName("tab\tname"));
    }
}
