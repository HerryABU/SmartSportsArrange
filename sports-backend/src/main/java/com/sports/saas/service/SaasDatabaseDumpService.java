package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 脱托管数据库快照：严格按组织范围导出本组织（含下属单位）数据，绝不导出整库。
 *
 * <p>只产出目标方言 SQL 脚本（CREATE TABLE + 过滤后的 INSERT），不复制 SQLite 整库文件；
 * 全局系统表仅保留建表语句，不携带任何行数据，避免跨组织泄露。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasDatabaseDumpService {

    private final DataSource dataSource;

    /** 导出指定组织范围的数据库脚本，返回生成文件与包内建议文件名 */
    public DumpResult dump(String format, Path workDir, SaasScopeService.Scope scope) {
        if (scope == null || scope.serverAdmin() || scope.organizationCode() == null) {
            throw BusinessException.forbidden("缺少有效的组织范围，禁止导出数据库");
        }
        try (Connection con = dataSource.getConnection()) {
            String srcType = detect(con.getMetaData().getURL());
            Files.createDirectories(workDir);
            if ("sqlite".equals(srcType)) {
                try (Statement st = con.createStatement()) {
                    st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                }
            }
            String dstType = "MYSQL".equals(format) ? "mysql" : "sqlite";
            String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String fileName = "sports_meet_" + scope.organizationCode() + "_" + ts + "_" + dstType + ".sql";
            Path target = workDir.resolve(fileName);
            exportSql(con, srcType, dstType, target, scope);
            return new DumpResult(target, fileName, "scope-sql");
        } catch (Exception e) {
            log.warn("组织范围数据库快照失败 scope={}: {}", scope.organizationCode(), e.toString());
            throw BusinessException.badRequest("数据库快照生成失败: " + e.getMessage());
        }
    }

    private void exportSql(Connection con, String srcType, String dstType, Path out,
                           SaasScopeService.Scope scope) throws Exception {
        DatabaseMetaData md = con.getMetaData();
        String catalog = con.getCatalog();
        String schema = "postgres".equals(srcType) ? con.getSchema() : null;
        List<String> tables = new ArrayList<>();
        try (ResultSet rs = md.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                if (name != null && !name.startsWith("pg_") && !name.startsWith("sqlite_sequence")) {
                    tables.add(name);
                }
            }
        }
        Collections.sort(tables);
        try (PrintWriter pw = new PrintWriter(Files.newBufferedWriter(out, StandardCharsets.UTF_8))) {
            pw.println("-- SmartSportsArrange scoped export " + LocalDateTime.now());
            pw.println("-- target=" + dstType + " organization=" + scope.organizationCode()
                    + " region=" + scope.regionCode() + " scopedOnly=true");
            if ("mysql".equals(dstType)) {
                pw.println("SET NAMES utf8mb4;");
                pw.println("SET FOREIGN_KEY_CHECKS=0;");
            }
            for (String table : tables) {
                List<String> lines = new ArrayList<>();
                Set<String> columns = new LinkedHashSet<>();
                try (ResultSet cols = md.getColumns(catalog, schema, table, "%")) {
                    while (cols.next()) {
                        String cname = cols.getString("COLUMN_NAME");
                        int jdbc = cols.getInt("DATA_TYPE");
                        int size = cols.getInt("COLUMN_SIZE");
                        lines.add("  " + quote(dstType, cname) + " " + mapType(dstType, jdbc, size));
                        columns.add(cname.toLowerCase(Locale.ROOT));
                    }
                }
                if (lines.isEmpty()) continue;
                pw.println("DROP TABLE IF EXISTS " + quote(dstType, table) + ";");
                pw.println("CREATE TABLE " + quote(dstType, table) + " (" + String.join(", ", lines) + ");");

                ScopeWhere where = buildWhere(table, columns, scope);
                if (where == null) continue; // 无归属列的全局表：仅结构，不导出行
                String sql = "SELECT * FROM " + quote(srcType, table) + " WHERE " + where.clause();
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    for (int i = 0; i < where.params().size(); i++) {
                        ps.setObject(i + 1, where.params().get(i));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        int n = rs.getMetaData().getColumnCount();
                        while (rs.next()) {
                            StringBuilder sb = new StringBuilder("INSERT INTO ")
                                    .append(quote(dstType, table)).append(" VALUES (");
                            for (int i = 1; i <= n; i++) {
                                if (i > 1) sb.append(", ");
                                sb.append(literal(rs.getObject(i), dstType));
                            }
                            pw.println(sb.append(");"));
                        }
                    }
                }
            }
            if ("mysql".equals(dstType)) pw.println("SET FOREIGN_KEY_CHECKS=1;");
        }
    }

    /** 按表归属列构造范围条件；返回 null 表示该表无组织/届归属，不得导出行。 */
    private static ScopeWhere buildWhere(String table, Set<String> columns, SaasScopeService.Scope scope) {
        List<Object> params = new ArrayList<>();
        String t = table.toLowerCase(Locale.ROOT);
        if ("saas_organization".equals(t)) {
            String inCodes = in(scope.orgCodes(), params);
            String regionEq = regionEq(scope.regionCode(), params);
            String inParents = in(scope.orgCodes(), params);
            return new ScopeWhere("code IN (" + inCodes + ")"
                    + " OR " + regionEq + " OR parent_code IN (" + inParents + ")", params);
        }
        if ("sys_user".equals(t)) {
            String inCodes = in(scope.orgCodes(), params);
            String regionEq = regionEq(scope.regionCode(), params);
            return new ScopeWhere("org_code IN (" + inCodes + ")"
                    + " OR " + regionEq, params);
        }
        if ("sports_meet".equals(t)) {
            return new ScopeWhere("id IN (" + in(scope.meetIds(), params) + ")", params);
        }
        if (columns.contains("meet_id")) {
            return new ScopeWhere("meet_id IN (" + in(scope.meetIds(), params) + ")", params);
        }
        if ("saas_export_request".equals(t) || "saas_onboarding_request".equals(t)
                || "saas_async_task".equals(t)) {
            return new ScopeWhere("organization_code IN (" + in(scope.orgCodes(), params) + ")", params);
        }
        if ("login_log".equals(t)) {
            return new ScopeWhere("username IN (" + in(scope.usernames(), params) + ")", params);
        }
        if (columns.contains("org_code")) {
            return new ScopeWhere("org_code IN (" + in(scope.orgCodes(), params) + ")", params);
        }
        if (columns.contains("region_code")) {
            return new ScopeWhere(regionEq(scope.regionCode(), params), params);
        }
        if (columns.contains("unit_code")) {
            return new ScopeWhere("unit_code IN (" + in(scope.orgCodes(), params) + ")", params);
        }
        return null;
    }

    /** 按参数集合生成 IN 占位符；空集合用 NULL 保证不返回任何行且兼容 PostgreSQL 强类型。 */
    private static String in(Collection<?> values, List<Object> params) {
        if (values == null || values.isEmpty()) return "NULL";
        params.addAll(values);
        return String.join(",", Collections.nCopies(values.size(), "?"));
    }

    private static String regionEq(String regionCode, List<Object> params) {
        if (regionCode == null || regionCode.isBlank()) return "1=0";
        params.add(regionCode);
        return "region_code = ?";
    }

    private record ScopeWhere(String clause, List<Object> params) {}

    private static String mapType(String dst, int jdbc, int size) {
        if ("mysql".equals(dst)) {
            return switch (jdbc) {
                case Types.BOOLEAN, Types.BIT -> "TINYINT(1)";
                case Types.TINYINT, Types.SMALLINT -> "INT";
                case Types.INTEGER, Types.BIGINT -> "BIGINT";
                case Types.FLOAT, Types.DOUBLE, Types.REAL, Types.NUMERIC, Types.DECIMAL -> "DOUBLE";
                case Types.DATE, Types.TIME, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "DATETIME";
                case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "LONGBLOB";
                default -> "TEXT";
            };
        }
        return switch (jdbc) {
            case Types.BOOLEAN, Types.BIT, Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> "INTEGER";
            case Types.FLOAT, Types.DOUBLE, Types.REAL, Types.NUMERIC, Types.DECIMAL -> "REAL";
            case Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "BLOB";
            default -> "TEXT" + (size > 0 && size < 4000 ? "(" + size + ")" : "");
        };
    }

    private static String quote(String type, String name) {
        return "mysql".equals(type) ? "`" + name.replace("`", "``") + "`"
                : "\"" + name.replace("\"", "\"\"") + "\"";
    }

    private static String literal(Object v, String dst) {
        if (v == null) return "NULL";
        if (v instanceof Boolean b) return b ? "1" : "0";
        if (v instanceof Number n) return n.toString();
        if (v instanceof byte[] bytes) {
            StringBuilder hex = new StringBuilder();
            for (byte b : bytes) hex.append(String.format("%02X", b & 0xFF));
            return "mysql".equals(dst) ? "0x" + hex : "X'" + hex + "'";
        }
        String s = v instanceof Timestamp ts ? ts.toLocalDateTime().toString()
                : v instanceof LocalDateTime ldt ? ldt.toString() : String.valueOf(v);
        return "'" + s.replace("'", "''") + "'";
    }

    private static String detect(String url) {
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (u.contains("sqlite")) return "sqlite";
        if (u.contains("mysql") || u.contains("mariadb")) return "mysql";
        if (u.contains("postgresql")) return "postgres";
        return "other";
    }

    public record DumpResult(Path file, String fileName, String kind) {}
}
