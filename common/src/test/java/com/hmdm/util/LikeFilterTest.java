package com.hmdm.util;

import org.junit.jupiter.api.Test;

import static com.hmdm.util.StringUtil.normalizeLikeFilter;
import static org.junit.jupiter.api.Assertions.*;

class LikeFilterTest {
    @Test
    void repeatedPreparationPreservesInteriorWildcards() {
        assertNull(normalizeLikeFilter(null));
        assertNull(normalizeLikeFilter(" % % "));
        String filter = normalizeLikeFilter(" % % hello%world % % ");
        assertEquals("%hello%world%", filter);
        assertEquals(filter, normalizeLikeFilter(filter));
    }
}
