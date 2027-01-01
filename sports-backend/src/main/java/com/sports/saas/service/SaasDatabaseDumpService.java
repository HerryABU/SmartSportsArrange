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
 * 地区导出用数据库快照：SQLite 直接产出 .db 文件，其余组合产出目标方言 SQL 脚本。
 *
 * <p>只读源库，不改业务数据；SQLite 源先做 WAL checkpoint 保证快照包含最新已提交事务。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasDatabaseDumpService {

    private final DataSource dataSource;

    /** 导出为指定格式的文件，返回生成文件与包内建议文件名 */
    public DumpResult dump(String format, Path workDir) {
        try (Connection con = dataSource.getConnection()) {
            String srcType = detect(con.getMetaData().getURL());
            Files.createDirectories(workDir);
            String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            if ("SQLITE".equals(format) && "sqlite".equals(srcType)) {
                Path target = workDir.resolve("sports_meet_" + ts + ".db");
                try (Statement st = con.createStatement()) {
                    st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                }
                Path src = sqliteFile(con.getMetaData().getURL());
                Files.copy(src, target, StandardCopyOption.REPLACE_EXISTING);
                return new DumpResult(target, target.getFileName().toString(), "sqlite-db");
            }
            String dstType = "MYSQL".equals(format) ? "mysql" : "sqlite";
            Path target = workDir.resolve("sports_meet_" + ts + "_" + dstType + ".sql");
            exportSql(con, srcType, dstType, target);
            return new DumpResult(target, target.getFileName().toString(), "sql-script");
        } catch (Exception e) {
            log.warn("地区导出数据库快照失败: {}", e.toString());
            throw BusinessException.badRequest("数据库快照生成失败: " + e.getMessage());
        }
    }

    private void exportSql(Connection con, String srcType, String dstType, Path out) throws Exception {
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
            pw.println("-- SmartSportsArrange export " + LocalDateTime.now() + " target=" + dstType);
            if ("mysql".equals(dstType)) {
                pw.println("SET NAMES utf8mb4;");
                pw.println("SET FOREIGN_KEY_CHECKS=0;");
            }
            for (String table : tables) {
                List<String> lines = new ArrayList<>();
                try (ResultSet cols = md.getColumns(catalog, schema, table, "%")) {
                    while (cols.next()) {
                        String cname = cols.getString("COLUMN_NAME");
                        int jdbc = cols.getInt("DATA_TYPE");
                        int size = cols.getInt("COLUMN_SIZE");
                        lines.add("  " + quote(dstType, cname) + " " + mapType(dstType, jdbc, size));
                    }
                }
                if (lines.isEmpty()) continue;
                pw.println("DROP TABLE IF EXISTS " + quote(dstType, table) + ";");
                pw.println("CREATE TABLE " + quote(dstType, table) + " (" + String.join(", ", lines) + ");");
                try (Statement st = con.createStatement();
                     ResultSet rs = st.executeQuery("SELECT * FROM " + quote(srcType, table))) {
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
            if ("mysql".equals(dstType)) pw.println("SET FOREIGN_KEY_CHECKS=1;");
        }
    }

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

    private static Path sqliteFile(String url) throws IOException {
        String path = url.replaceFirst("(?i)^jdbc:sqlite:", "").split("\\?")[0];
        Path p = Paths.get(path).toAbsolutePath().normalize();
        if (!Files.isRegularFile(p)) throw new IOException("SQLite 数据库文件不存在: " + p);
        return p;
    }

    public record DumpResult(Path file, String fileName, String kind) {}
}
