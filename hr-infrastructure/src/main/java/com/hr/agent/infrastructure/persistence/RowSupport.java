package com.hr.agent.infrastructure.persistence;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

/** JDBC 行转换辅助：兼容 H2 / MySQL 列名大小写。 */
public final class RowSupport {
    private RowSupport() {}

    public static String str(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? null : String.valueOf(v);
    }

    public static int num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).intValue();
    }

    public static long longNum(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0L : ((Number) v).longValue();
    }

    public static BigDecimal decimal(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v == null) return BigDecimal.ZERO;
        return v instanceof BigDecimal bd ? bd : new BigDecimal(String.valueOf(v));
    }

    public static boolean bool(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        return "1".equals(String.valueOf(v)) || "TRUE".equalsIgnoreCase(String.valueOf(v));
    }

    public static LocalDateTime time(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v == null) return null;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof LocalDateTime ldt) return ldt;
        return LocalDateTime.parse(String.valueOf(v).replace(' ', 'T'));
    }
}
