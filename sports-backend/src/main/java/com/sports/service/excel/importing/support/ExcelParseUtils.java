package com.sports.service.excel.importing.support;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;

/**
 * Excel 导入/导出共享的解析与容错工具（无状态，全部静态）。
 * 调用方以 {@code import static} 方式使用，保持原有调用写法不变。
 */
public final class ExcelParseUtils {

    private static final ObjectMapper OB_MAPPER = new ObjectMapper();

    private ExcelParseUtils() {
    }

    /** 「已存在」类失败标记：多表导入据此归入「跳过」而非「失败」（重跑同一份工作簿是常态）。 */
    public static final List<String> ALREADY_EXISTS_MARKERS =
            List.of("已存在", "已报名", "已存在该", "重复");


    public static Boolean parseBooleanSafe(String s, Boolean def) {
        if (s == null) return def;
        String t = s.trim().toLowerCase();
        if (t.isEmpty()) return def;
        if ("1".equals(t) || "true".equals(t) || "y".equals(t) || "yes".equals(t)
                || "是".equals(t) || "启用".equals(t) || "开".equals(t)) return true;
        if ("0".equals(t) || "false".equals(t) || "n".equals(t) || "no".equals(t)
                || "否".equals(t) || "停用".equals(t) || "关".equals(t)) return false;
        return def;
    }

    public static boolean isAlreadyExists(String message) {
        if (message == null) return false;
        for (String m : ALREADY_EXISTS_MARKERS) {
            if (message.contains(m)) return true;
        }
        return false;
    }

    public static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    public static Map<String, Object> buildImportResult(int success, int skipped, List<Map<String, Object>> errors) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", success + skipped + errors.size());
        result.put("success", success);
        result.put("skipped", skipped);
        result.put("failed", errors.size());
        result.put("errors", errors);
        return result;
    }

    public static String n(String s) { return s != null ? s : ""; }

    public static String safe(Object o) { return o == null ? "" : String.valueOf(o); }

    public static List<Long> parseRefIds(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<Integer> list = OB_MAPPER.readValue(json, new TypeReference<List<Integer>>() {});
            return list.stream().map(Long::valueOf).collect(Collectors.toList());
        } catch (Exception e) {
            return List.of();
        }
    }

    public static String toStringSafe(Object v) {
        return v != null ? v.toString() : "";
    }

    public static int toIntSafe(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(v.toString().trim()); }
        catch (NumberFormatException e) { return 0; }
    }

    public static boolean toBoolSafe(Object v) {
        if (v == null) return true;
        if (v instanceof Boolean b) return b;
        String s = v.toString().trim().toLowerCase();
        return !("false".equals(s) || "0".equals(s) || "no".equals(s));
    }

    public static String mapGender(String v) {
        if (v == null) return null;
        return switch (v.trim()) {
            case "男","M","m","male","Male","男子","男生" -> "M";
            case "女","F","f","female","Female","女子","女生" -> "F";
            default -> v.trim();
        };
    }

    public static String mapGenderToCn(String v) {
        if (v == null) return "";
        return switch (v.trim()) {
            case "M","男","男子" -> "男";
            case "F","女","女子" -> "女";
            default -> v;
        };
    }

    public static Integer parseIntSafe(String s) { return parseIntSafe(s, null); }

    public static Double parseTimeToSeconds(String time) {
        if (time == null || time.isBlank()) return null;
        time = time.trim();
        try {
            if (time.contains(":")) {
                String[] parts = time.split(":");
                if (parts.length == 2)
                    return Integer.parseInt(parts[0]) * 60.0 + Double.parseDouble(parts[1]);
                if (parts.length == 3)
                    return Integer.parseInt(parts[0]) * 3600.0 + Integer.parseInt(parts[1]) * 60.0 + Double.parseDouble(parts[2]);
            }
            return Double.parseDouble(time);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Integer parseIntSafe(String s, Integer defaultVal) {
        if (s == null || s.isBlank()) return defaultVal;
        try { return Integer.parseInt(s.trim()); }
        catch (NumberFormatException e) { return defaultVal; }
    }
}
