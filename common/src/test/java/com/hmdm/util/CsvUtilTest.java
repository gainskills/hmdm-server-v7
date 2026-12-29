package com.hmdm.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CsvUtilTest {
    @Test
    void escapesCsvFieldsAndFormulaPrefixes() {
        assertEquals("", CsvUtil.escapeCell(null));
        assertEquals("plain", CsvUtil.escapeCell("plain"));
        assertEquals("\"a,b\"", CsvUtil.escapeCell("a,b"));
        assertEquals("\"a\"\"b\"", CsvUtil.escapeCell("a\"b"));
        assertEquals("'=CMD('calc')", CsvUtil.escapeCell("=CMD('calc')"));
        assertEquals("\"'=1+1,2\"", CsvUtil.escapeCell("=1+1,2"));
        assertEquals("\"line1\nline2\"", CsvUtil.escapeCell("line1\nline2"));
    }

    @Test
    void sanitizesFormulaPrefixesWithoutCsvQuoting() {
        assertEquals("'=1+1", CsvUtil.sanitizeFormula("=1+1"));
        assertEquals("plain", CsvUtil.sanitizeFormula("plain"));
        assertEquals(null, CsvUtil.sanitizeFormula(null));
    }
}
