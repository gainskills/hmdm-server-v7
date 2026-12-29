package com.hmdm.util;

/** CSV field escaping shared by streamed exports. */
public final class CsvUtil {
    private CsvUtil() {
    }

    public static String escapeCell(String value) {
        if (value == null) {
            return "";
        }
        String sanitized = sanitizeFormula(value);
        if (sanitized.indexOf(',') >= 0 || sanitized.indexOf('"') >= 0
                || sanitized.indexOf('\n') >= 0 || sanitized.indexOf('\r') >= 0) {
            return "\"" + sanitized.replace("\"", "\"\"") + "\"";
        }
        return sanitized;
    }

    /** Prefixes spreadsheet formula triggers while leaving CSV quoting to the writer. */
    public static String sanitizeFormula(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            return "'" + value;
        }
        return value;
    }
}
