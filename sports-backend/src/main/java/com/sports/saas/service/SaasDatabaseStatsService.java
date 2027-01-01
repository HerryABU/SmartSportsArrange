package com.sports.saas.service;

import com.sports.common.util.ExportNaming;
import com.sports.service.system.SystemService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 服务器运行与数据库状态采集（总览页只读，不泄露凭据）。 */
@Service
@RequiredArgsConstructor
public class SaasDatabaseStatsService {

    private static final List<String> CORE_TABLES = List.of(
            "saas_organization", "sys_user", "sports_meet", "class_info", "athlete",
            "registration", "result", "arrangement", "saas_export_request",
            "saas_onboarding_request", "saas_async_task");

    private final DataSource dataSource;
    private final SystemService systemService;

    public Map<String, Object> serviceStatus() {
        Map<String, Object> detail = systemService.getHealthDetail();
        var runtime = ManagementFactory.getRuntimeMXBean();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", detail.get("status"));
        out.put("version", ExportNaming.appVersion());
        out.put("time", detail.get("time"));
        out.put("startedAt", LocalDateTime.ofInstant(Instant.ofEpochMilli(runtime.getStartTime()), ZoneId.systemDefault()));
        out.put("uptimeSeconds", runtime.getUptime() / 1000);
        out.put("javaVersion", detail.get("javaVersion"));
        out.put("os", detail.get("os"));
        out.put("memory", detail.get("memory"));
        out.put("disk", detail.get("disk"));
        return out;
    }

    public Map<String, Object> databaseStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection con = dataSource.getConnection(); Statement st = con.createStatement()) {
            DatabaseMetaData md = con.getMetaData();
            String url = md.getURL();
            String product = md.getDatabaseProductName() + " " + md.getDatabaseProductVersion();
            String dialect = dialectOf(product);
            boolean mysql = "mysql".equals(dialect);

            out.put("status", "UP");
            out.put("type", dialect);
            out.put("product", product);
            out.put("url", maskPassword(url));
            int tableCount = 0;
            try (ResultSet rs = md.getTables(null, null, "%", new String[]{"TABLE"})) {
                while (rs.next()) tableCount++;
            }
            out.put("tableCount", tableCount);

            Map<String, Object> rowCounts = new LinkedHashMap<>();
            for (String table : CORE_TABLES) {
                if (!tableExists(con, table)) continue;
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + q(table, mysql))) {
                    rowCounts.put(table, rs.next() ? rs.getLong(1) : 0L);
                } catch (Exception ignored) { /* 单表统计失败不影响总览 */ }
            }
            out.put("coreTableRows", rowCounts);
            out.put("dataFiles", dataFiles());
        } catch (Exception e) {
            out.put("status", "DOWN");
            out.put("error", e.getMessage());
        }
        return out;
    }

    private List<Map<String, Object>> dataFiles() {
        java.io.File dir = new java.io.File("./data");
        if (!dir.isDirectory()) return List.of();
        java.io.File[] files = dir.listFiles();
        if (files == null) return List.of();
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (java.io.File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (!n.endsWith(".db") && !n.endsWith(".sqlite") && !n.endsWith(".db-wal")) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", f.getName());
            item.put("size", f.length());
            out.add(item);
        }
        return out;
    }

    private static String maskPassword(String url) {
        if (url == null) return "";
        return url.replaceAll("(?i)(password=)[^&\\s]+", "$1***");
    }

    private static String dialectOf(String product) {
        String p = product == null ? "" : product.toLowerCase(Locale.ROOT);
        if (p.contains("mysql") || p.contains("mariadb")) return "mysql";
        if (p.contains("postgres")) return "postgres";
        if (p.contains("sqlite")) return "sqlite";
        if (p.contains("h2")) return "h2";
        return "unknown";
    }

    private static boolean tableExists(Connection con, String table) throws Exception {
        DatabaseMetaData md = con.getMetaData();
        try (ResultSet rs = md.getTables(null, null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                if (table.equalsIgnoreCase(rs.getString("TABLE_NAME"))) return true;
            }
        }
        return false;
    }

    private static String q(String identifier, boolean mysql) {
        return (mysql ? "`" : "\"") + identifier + (mysql ? "`" : "\"");
    }
}
