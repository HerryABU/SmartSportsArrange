package com.sports.config.migration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 启动期 SaaS 列补齐与历史数据回填（SQLite / MySQL / MariaDB / PostgreSQL / H2 通用）。
 *
 * <p>三级租户升级后，组织表 / 用户表 / 届表均显式保留「组织代码 region_code」与
 * 「单位代码 unit_code」两列，以及地区联赛开关 league_enabled / league_meet_id。
 * Hibernate ddl-auto=update 只会补列不会回填历史数据，本迁移幂等补列并按业务规则回填。</p>
 *
 * <p>顺序 {@code @Order(10)}：早于所有业务启动迁移，避免旧库缺列导致启动期查询失败。</p>
 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class SaasColumnMigration implements CommandLineRunner {

    private final DataSource dataSource;

    private record ColumnSpec(String column, String mysqlType, String standardType) { }

    private static final ColumnSpec REGION_CODE = new ColumnSpec("region_code", "VARCHAR(64)", "VARCHAR(64)");
    private static final ColumnSpec UNIT_CODE = new ColumnSpec("unit_code", "VARCHAR(64)", "VARCHAR(64)");
    private static final ColumnSpec LEAGUE_ENABLED = new ColumnSpec("league_enabled", "TINYINT(1) NOT NULL DEFAULT 0",
            "BOOLEAN NOT NULL DEFAULT FALSE");
    private static final ColumnSpec LEAGUE_MEET_ID = new ColumnSpec("league_meet_id", "BIGINT", "BIGINT");
    private static final ColumnSpec LEAGUE_NAME = new ColumnSpec("league_name", "VARCHAR(120)", "VARCHAR(120)");

    private static final Map<String, ColumnSpec[]> TABLE_COLUMNS = new LinkedHashMap<>();

    static {
        TABLE_COLUMNS.put("saas_organization", new ColumnSpec[]{
                REGION_CODE, UNIT_CODE, LEAGUE_ENABLED, LEAGUE_MEET_ID});
        TABLE_COLUMNS.put("sys_user", new ColumnSpec[]{REGION_CODE, UNIT_CODE});
        TABLE_COLUMNS.put("sports_meet", new ColumnSpec[]{
                REGION_CODE, UNIT_CODE, LEAGUE_ENABLED, LEAGUE_NAME});
    }

    @Override
    public void run(String... args) {
        try (Connection con = dataSource.getConnection(); Statement st = con.createStatement()) {
            String dialect = dialectOf(con);
            boolean postgres = "postgres".equals(dialect);
            boolean mysql = "mysql".equals(dialect);
            int added = 0;

            for (Map.Entry<String, ColumnSpec[]> entry : TABLE_COLUMNS.entrySet()) {
                String table = entry.getKey();
                if (!tableExists(con, table)) continue;
                for (ColumnSpec spec : entry.getValue()) {
                    if (hasColumn(con, table, spec.column())) continue;
                    // SQLite 的 ADD COLUMN 不接受 FALSE 作为布尔字面默认值，统一用 DEFAULT 0；PostgreSQL 用 FALSE
                    String type = postgres ? spec.standardType() : spec.mysqlType();
                    String sql = "ALTER TABLE " + q(table, mysql) + " ADD COLUMN "
                            + q(spec.column(), mysql) + " " + type;
                    st.execute(sql);
                    added++;
                    log.info("[saas-migration] {} 补列 {}", table, spec.column());
                }
            }

            // 回填组织表的上级代码、组织代码 / 单位代码
            // MySQL 禁止 UPDATE 目标表同时出现在 FROM 子查询中，改由 Java 侧读取后按 id 逐行幂等回填
            if (tableExists(con, "saas_organization")) {
                Map<Long, String> codeById = new LinkedHashMap<>();
                List<Object[]> rows = new ArrayList<>();
                try (ResultSet rs = st.executeQuery("SELECT id, code, level, parent_id, parent_code, region_code, unit_code FROM saas_organization")) {
                    while (rs.next()) {
                        long id = rs.getLong(1);
                        String code = rs.getString(2);
                        codeById.put(id, code);
                        rows.add(new Object[]{
                                id, code, rs.getString(3), rs.getObject(4),
                                rs.getString(5), rs.getString(6), rs.getString(7)
                        });
                    }
                }
                for (Object[] row : rows) {
                    long id = ((Number) row[0]).longValue();
                    String code = (String) row[1];
                    String level = (String) row[2];
                    Long parentId = row[3] == null ? null : ((Number) row[3]).longValue();
                    String parentCode = (String) row[4];
                    String resolvedParent = parentCode == null || parentCode.isBlank()
                            ? (parentId == null ? null : codeById.get(parentId)) : parentCode;
                    String regionCode = (String) row[5];
                    String unitCode = (String) row[6];
                    if ((parentCode == null || parentCode.isBlank()) && resolvedParent != null) {
                        st.executeUpdate("UPDATE saas_organization SET parent_code='" + esc(resolvedParent) + "' WHERE id=" + id);
                    }
                    if ((regionCode == null || regionCode.isBlank())) {
                        String expected = "REGION".equals(level) ? code : ("UNIT".equals(level) ? resolvedParent : null);
                        if (expected != null) st.executeUpdate("UPDATE saas_organization SET region_code='" + esc(expected) + "' WHERE id=" + id);
                    }
                    if ((unitCode == null || unitCode.isBlank()) && "UNIT".equals(level)) {
                        st.executeUpdate("UPDATE saas_organization SET unit_code='" + esc(code) + "' WHERE id=" + id);
                    }
                }
            }
            // 回填用户表的组织代码 / 单位代码
            if (tableExists(con, "sys_user") && tableExists(con, "saas_organization")) {
                st.executeUpdate("UPDATE sys_user SET region_code = ("
                        + "SELECT o.region_code FROM saas_organization o WHERE o.code = sys_user.org_code"
                        + ") WHERE region_code IS NULL AND org_code IS NOT NULL");
                st.executeUpdate("UPDATE sys_user SET unit_code = ("
                        + "SELECT o.unit_code FROM saas_organization o WHERE o.code = sys_user.org_code"
                        + ") WHERE unit_code IS NULL AND org_code IS NOT NULL");
            }
            log.info("[saas-migration] SaaS 列补齐与回填完成：新增 {} 列（方言 {}）", added, dialect);
        } catch (Exception e) {
            log.error("[saas-migration] SaaS 列补齐失败: {}", e.getMessage(), e);
        }
    }

    private static String esc(String v) { return v == null ? "" : v.replace("'", "''"); }

    private static String dialectOf(Connection con) {
        try {
            String p = con.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
            if (p.contains("mysql") || p.contains("mariadb")) return "mysql";
            if (p.contains("postgres")) return "postgres";
            if (p.contains("sqlite")) return "sqlite";
            if (p.contains("h2")) return "h2";
        } catch (Exception ignored) { }
        return "unknown";
    }

    private record TableRef(String catalog, String schema, String name) { }

    private static boolean tableExists(Connection con, String table) throws Exception {
        return findTable(con, table) != null;
    }

    /** 按 catalog/schema 精确定位表：MySQL 同实例多库下不能只用表名查列，否则会串列 */
    private static TableRef findTable(Connection con, String table) throws Exception {
        DatabaseMetaData md = con.getMetaData();
        try (ResultSet rs = md.getTables(null, null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                if (!table.equalsIgnoreCase(rs.getString("TABLE_NAME"))) continue;
                String schema = rs.getString("TABLE_SCHEM");
                if (schema != null && (schema.startsWith("pg_") || "information_schema".equals(schema))) continue;
                return new TableRef(rs.getString("TABLE_CAT"), schema, rs.getString("TABLE_NAME"));
            }
        }
        return null;
    }

    private static boolean hasColumn(Connection con, String table, String column) throws Exception {
        TableRef ref = findTable(con, table);
        if (ref == null) return false;
        DatabaseMetaData md = con.getMetaData();
        try (ResultSet rs = md.getColumns(ref.catalog(), ref.schema(), ref.name(), null)) {
            while (rs.next()) {
                if (column.equalsIgnoreCase(rs.getString("COLUMN_NAME"))) return true;
            }
        }
        return false;
    }

    private static String q(String identifier, boolean mysql) {
        return (mysql ? "`" : "\"") + identifier + (mysql ? "`" : "\"");
    }
}
