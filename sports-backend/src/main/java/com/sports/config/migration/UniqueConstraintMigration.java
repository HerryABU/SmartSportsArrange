package com.sports.config.migration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 启动期 schema 迁移（SQLite / MySQL / PostgreSQL / H2 通用）：把旧版「单列唯一 / 不含 meet_id 的复合唯一」
 * 幂等升级为「含 meet_id 的届内复合唯一」。
 *
 * <p><b>背景：</b>3.1.2 之前 {@code athlete.number / student_id / id_card} 与
 * {@code class_info.name / code} 是列级 {@code unique=true}（全校唯一），
 * {@code registration / result / arrangement} 的复合唯一也没带 {@code meet_id}。
 * 顺延复制到新届时同一批人/班级在目标届会撞旧唯一约束（MySQL / PostgreSQL 新库直接报
 * duplicate key），历史库即使改了实体注解，Hibernate {@code ddl-auto=update} 也<b>不会</b>
 * 删除旧约束，必须显式迁移。</p>
 *
 * <p><b>做什么：</b>按库方言读取各表的唯一约束/唯一索引 → 删除「旧列集合」上的唯一（单列或
 * 不含 meet_id 的旧复合）→ 补齐「含 meet_id 的新列集合」唯一。重复执行是幂等的；
 * 不触碰无关唯一约束（{@code event.code}、{@code sys_user.username} 等全校主数据仍保持全局唯一）。</p>
 *
 * <p>执行顺序 {@code @Order(39)}：晚于 {@link MeetIsolationMigration}(38)，此时 meet_id 列/回填/
 * SQLite 表重建都已完成。SQLite 的列级 unique 无法 DROP INDEX，仍由 {@link MeetIsolationMigration}
 * 重建表剥离，本类只负责其余方言且兜底清理 SQLite 旧命名的旧复合索引。</p>
 */
@Slf4j
@Component
@Order(39)
@RequiredArgsConstructor
public class UniqueConstraintMigration implements CommandLineRunner {

    private final DataSource dataSource;

    /** 目标唯一约束：表、规范名、列（首列必须为 meet_id）。 */
    private record Spec(String table, String name, List<String> columns) { }

    /** 库中已存在的唯一约束/唯一索引。kind: C=约束, I=独立唯一索引 */
    private record UniqueDef(String name, String kind, List<String> columns) { }

    private static final List<Spec> SPECS = List.of(
            new Spec("athlete", "ux_athlete_meet_number", List.of("meet_id", "number")),
            new Spec("athlete", "ux_athlete_meet_student_id", List.of("meet_id", "student_id")),
            new Spec("athlete", "ux_athlete_meet_id_card", List.of("meet_id", "id_card")),
            new Spec("class_info", "ux_class_meet_name", List.of("meet_id", "name")),
            new Spec("class_info", "ux_class_meet_code", List.of("meet_id", "code")),
            new Spec("registration", "ux_registration_athlete_event_meet",
                    List.of("meet_id", "athlete_id", "event_id")),
            new Spec("result", "ux_result_event_athlete_round_meet",
                    List.of("meet_id", "event_id", "athlete_id", "round")),
            new Spec("arrangement", "ux_arrangement_event_athlete_round_meet",
                    List.of("meet_id", "event_id", "athlete_id", "round"))
    );

    /** 需要被移除的旧唯一列集合（列顺序无关，按集合比较）。 */
    private static final Map<String, List<List<String>>> OBSOLETE = new LinkedHashMap<>();

    static {
        OBSOLETE.put("athlete", List.of(
                List.of("number"), List.of("student_id"), List.of("id_card")));
        OBSOLETE.put("class_info", List.of(
                List.of("name"), List.of("code")));
        OBSOLETE.put("registration", List.of(
                List.of("athlete_id", "event_id")));
        OBSOLETE.put("result", List.of(
                List.of("event_id", "athlete_id", "round")));
        OBSOLETE.put("arrangement", List.of(
                List.of("event_id", "athlete_id", "round")));
    }

    private static final List<String> TABLES = List.of(
            "athlete", "class_info", "registration", "result", "arrangement");

    @Override
    public void run(String... args) {
        try (Connection con = dataSource.getConnection()) {
            String dialect = dialectOf(con);
            int dropped = 0, created = 0;
            for (String table : TABLES) {
                if (!tableExists(con, table) || !hasColumn(con, table, "meet_id")) continue;
                List<Spec> specs = SPECS.stream().filter(s -> s.table().equals(table)).toList();
                List<List<String>> obsolete = OBSOLETE.getOrDefault(table, List.of());

                List<UniqueDef> existing = readUniqueDefs(con, dialect, table);
                List<UniqueDef> toDrop = new ArrayList<>();
                List<UniqueDef> kept = new ArrayList<>();
                for (UniqueDef d : existing) {
                    if (matchesAny(d.columns(), obsolete)) toDrop.add(d);
                    else kept.add(d);
                }
                // 先删旧唯一：MySQL 需先保证被删索引上的 FK 列仍有索引覆盖，否则 DROP 被 FK 拒绝
                if (!toDrop.isEmpty()) {
                    Set<String> dropping = new LinkedHashSet<>();
                    for (UniqueDef d : toDrop) dropping.add(d.name());
                    if ("mysql".equals(dialect)) ensureFkCoverage(con, table, toDrop, kept, dropping);
                    for (UniqueDef d : toDrop) {
                        dropUnique(con, dialect, table, d);
                        dropped++;
                        log.info("[schema-migration] {} 删除旧唯一 {}（{}）", table, d.name(), d.columns());
                    }
                }

                // 再补含 meet_id 的新唯一（已有同列集合的唯一则视为已达标，不重复建）
                List<UniqueDef> present = new ArrayList<>(kept);
                present.removeIf(d -> toDrop.contains(d));
                for (Spec s : specs) {
                    if (present.stream().anyMatch(d -> sameColumns(d.columns(), s.columns()))) continue;
                    try {
                        createUnique(con, dialect, table, s);
                        created++;
                        present.add(new UniqueDef(s.name(), "C", s.columns()));
                        log.info("[schema-migration] {} 新建复合唯一 {}（{}）", table, s.name(), s.columns());
                    } catch (Exception ex) {
                        log.error("[schema-migration] {} 创建复合唯一 {} 失败（可能已存在跨届重复数据，"
                                + "请清理后重启）: {}", table, s.name(), ex.getMessage());
                    }
                }
            }
            log.info("[schema-migration] 届内复合唯一迁移完成：删除旧唯一 {} 项，新建 {} 项（方言 {}）",
                    dropped, created, dialect);
        } catch (Exception e) {
            log.error("[schema-migration] 届内复合唯一迁移失败: {}", e.getMessage(), e);
        }
    }

    // ==================== 方言识别 ====================

    private String dialectOf(Connection con) throws Exception {
        String p = con.getMetaData().getDatabaseProductName();
        String l = p == null ? "" : p.toLowerCase(Locale.ROOT);
        if (l.contains("sqlite")) return "sqlite";
        if (l.contains("mysql") || l.contains("mariadb")) return "mysql";
        if (l.contains("postgres")) return "postgres";
        if (l.contains("h2")) return "h2";
        return "generic";
    }

    // ==================== 读取唯一约束/唯一索引 ====================

    private List<UniqueDef> readUniqueDefs(Connection con, String dialect, String table) throws Exception {
        Map<String, List<String>> cons = new LinkedHashMap<>();
        Map<String, List<String>> idxs = new LinkedHashMap<>();
        switch (dialect) {
            case "mysql" -> {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT INDEX_NAME, COLUMN_NAME FROM information_schema.STATISTICS "
                                + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND NON_UNIQUE = 0 "
                                + "ORDER BY INDEX_NAME, SEQ_IN_INDEX")) {
                    ps.setString(1, table);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String n = rs.getString(1);
                            if ("PRIMARY".equalsIgnoreCase(n)) continue;
                            cons.computeIfAbsent(n, k -> new ArrayList<>())
                                    .add(rs.getString(2).toLowerCase(Locale.ROOT));
                        }
                    }
                }
            }
            case "postgres" -> {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT c.conname, a.attname FROM pg_constraint c "
                                + "JOIN pg_class t ON t.oid = c.conrelid "
                                + "JOIN pg_namespace n ON n.oid = t.relnamespace "
                                + "JOIN LATERAL unnest(c.conkey) WITH ORDINALITY AS u(attnum, ord) ON true "
                                + "JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = u.attnum "
                                + "WHERE c.contype = 'u' AND n.nspname = current_schema() AND t.relname = ? "
                                + "ORDER BY c.conname, u.ord")) {
                    ps.setString(1, table);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) cons.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                                .add(rs.getString(2).toLowerCase(Locale.ROOT));
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT i.relname, a.attname FROM pg_index ix "
                                + "JOIN pg_class i ON i.oid = ix.indexrelid "
                                + "JOIN pg_class t ON t.oid = ix.indrelid "
                                + "JOIN pg_namespace n ON n.oid = t.relnamespace "
                                + "JOIN LATERAL unnest(ix.indkey::smallint[]) WITH ORDINALITY AS u(attnum, ord) ON true "
                                + "JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = u.attnum "
                                + "WHERE ix.indisunique AND NOT ix.indisprimary AND n.nspname = current_schema() "
                                + "AND t.relname = ? "
                                + "AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = ix.indexrelid) "
                                + "ORDER BY i.relname, u.ord")) {
                    ps.setString(1, table);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) idxs.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                                .add(rs.getString(2).toLowerCase(Locale.ROOT));
                    }
                }
            }
            case "h2" -> {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT tc.CONSTRAINT_NAME, kcu.COLUMN_NAME "
                                + "FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc "
                                + "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu "
                                + "  ON tc.CONSTRAINT_CATALOG = kcu.CONSTRAINT_CATALOG "
                                + " AND tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA "
                                + " AND tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME "
                                + "WHERE tc.CONSTRAINT_TYPE = 'UNIQUE' AND LOWER(tc.TABLE_NAME) = ? "
                                + "ORDER BY tc.CONSTRAINT_NAME, kcu.ORDINAL_POSITION")) {
                    ps.setString(1, table);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) cons.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                                .add(rs.getString(2).toLowerCase(Locale.ROOT));
                    }
                }
            }
            case "sqlite" -> {
                try (Statement st = con.createStatement();
                     ResultSet rs = st.executeQuery("PRAGMA index_list(\"" + table + "\")")) {
                    while (rs.next()) {
                        if (rs.getInt("unique") != 1) continue;
                        String origin = rs.getString("origin");
                        String name = rs.getString("name");
                        // origin=u 是建表时的列级 UNIQUE（sqlite_autoindex，无法 DROP，由 MeetIsolationMigration 重建表剥离）
                        if ("pk".equals(origin) || "u".equals(origin)) continue;
                        List<String> cols = new ArrayList<>();
                        try (Statement st2 = con.createStatement();
                             ResultSet rs2 = st2.executeQuery("PRAGMA index_info(\"" + name + "\")")) {
                            while (rs2.next()) cols.add(rs2.getString("name").toLowerCase(Locale.ROOT));
                        }
                        idxs.put(name, cols);
                    }
                }
            }
            default -> {
                // 通用 JDBC 元数据兜底（只读唯一索引）
                DatabaseMetaData md = con.getMetaData();
                try (ResultSet rs = md.getIndexInfo(null, null, table, true, false)) {
                    while (rs.next()) {
                        String n = rs.getString("INDEX_NAME");
                        String c = rs.getString("COLUMN_NAME");
                        if (n == null || c == null) continue;
                        idxs.computeIfAbsent(n, k -> new ArrayList<>()).add(c.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        List<UniqueDef> out = new ArrayList<>();
        cons.forEach((n, c) -> out.add(new UniqueDef(n, "C", c)));
        idxs.forEach((n, c) -> out.add(new UniqueDef(n, "I", c)));
        return out;
    }

    // ==================== 删除旧唯一 ====================

    private void dropUnique(Connection con, String dialect, String table, UniqueDef d) {
        try {
            switch (dialect) {
                case "sqlite" -> exec(con, "DROP INDEX IF EXISTS \"" + d.name() + "\"");
                case "mysql" -> exec(con, "ALTER TABLE `" + table + "` DROP INDEX `" + d.name() + "`");
                case "postgres" -> {
                    if ("C".equals(d.kind())) {
                        exec(con, "ALTER TABLE \"" + table + "\" DROP CONSTRAINT IF EXISTS \"" + d.name() + "\"");
                    } else {
                        exec(con, "DROP INDEX IF EXISTS \"" + d.name() + "\"");
                    }
                }
                case "h2" -> {
                    // H2 未加引号建表 → 标识符全大写，SQL 里必须用大写表名/列名
                    if ("C".equals(d.kind())) {
                        exec(con, "ALTER TABLE \"" + table.toUpperCase(Locale.ROOT)
                                + "\" DROP CONSTRAINT IF EXISTS \"" + d.name() + "\"");
                    } else {
                        exec(con, "DROP INDEX IF EXISTS \"" + d.name() + "\"");
                    }
                }
                default -> exec(con, "DROP INDEX IF EXISTS " + d.name());
            }
        } catch (Exception ex) {
            log.warn("[schema-migration] {} 删除旧唯一 {} 失败（将跳过并继续）: {}",
                    table, d.name(), ex.getMessage());
        }
    }

    /**
     * MySQL：被删除的唯一索引若覆盖着外键列（如 registration.athlete_id），且表上没有其他以该列
     * 开头的索引，InnoDB 会拒绝 DROP（errno 1553）。先补一个普通索引再删。
     */
    private void ensureFkCoverage(Connection con, String table, List<UniqueDef> toDrop,
                                  List<UniqueDef> kept, Set<String> dropping) throws Exception {
        Map<String, List<String>> allIdx = new LinkedHashMap<>();
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT INDEX_NAME, COLUMN_NAME FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? ORDER BY INDEX_NAME, SEQ_IN_INDEX")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    allIdx.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                            .add(rs.getString(2).toLowerCase(Locale.ROOT));
                }
            }
        }
        // 只处理真正的外键列：从 information_schema 读该表的外键列，避免给 student_id 等非 FK 列乱建索引
        Set<String> fkCols = new LinkedHashSet<>();
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND REFERENCED_TABLE_NAME IS NOT NULL")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) fkCols.add(rs.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        for (UniqueDef d : toDrop) {
            for (String col : d.columns()) {
                if (!fkCols.contains(col)) continue;
                boolean covered = false;
                for (Map.Entry<String, List<String>> e : allIdx.entrySet()) {
                    if (dropping.contains(e.getKey())) continue;
                    if (!e.getValue().isEmpty() && col.equals(e.getValue().get(0))) { covered = true; break; }
                }
                if (!covered) {
                    String idxName = "idx_" + table + "_" + col;
                    try {
                        exec(con, "CREATE INDEX `" + idxName + "` ON `" + table + "` (`" + col + "`)");
                        allIdx.put(idxName, List.of(col));
                        log.info("[schema-migration] {} 为保留 FK 支撑补建普通索引 {}（{}）", table, idxName, col);
                    } catch (Exception ex) {
                        log.warn("[schema-migration] {} 补建普通索引 {} 失败: {}", table, idxName, ex.getMessage());
                    }
                }
            }
        }
    }

    // ==================== 创建新唯一 ====================

    private void createUnique(Connection con, String dialect, String table, Spec s) throws Exception {
        String cols = String.join(", ", s.columns());
        switch (dialect) {
            case "sqlite" -> exec(con, "CREATE UNIQUE INDEX IF NOT EXISTS \"" + s.name() + "\" ON \""
                    + table + "\" (" + cols + ")");
            case "mysql" -> exec(con, "ALTER TABLE `" + table + "` ADD CONSTRAINT `" + s.name()
                    + "` UNIQUE (`" + String.join("`, `", s.columns()) + "`)");
            case "postgres" -> exec(con, "ALTER TABLE \"" + table + "\" ADD CONSTRAINT \""
                    + s.name() + "\" UNIQUE (\"" + String.join("\", \"", s.columns()) + "\")");
            case "h2" -> exec(con, "ALTER TABLE \"" + table.toUpperCase(Locale.ROOT) + "\" ADD CONSTRAINT \""
                    + s.name().toUpperCase(Locale.ROOT) + "\" UNIQUE (\""
                    + String.join("\", \"", s.columns().stream()
                            .map(c -> c.toUpperCase(Locale.ROOT)).toList()) + "\")");
            default -> {
                try {
                    exec(con, "CREATE UNIQUE INDEX " + s.name() + " ON " + table + " (" + cols + ")");
                } catch (Exception ex) {
                    if (!hasMatchingUnique(con, dialect, table, s.columns())) throw ex;
                }
            }
        }
    }

    private boolean hasMatchingUnique(Connection con, String dialect, String table, List<String> cols)
            throws Exception {
        for (UniqueDef d : readUniqueDefs(con, dialect, table)) {
            if (sameColumns(d.columns(), cols)) return true;
        }
        return false;
    }

    // ==================== 工具 ====================

    private boolean matchesAny(List<String> cols, List<List<String>> sets) {
        for (List<String> s : sets) if (sameColumns(cols, s)) return true;
        return false;
    }

    /** 列集合相等（忽略顺序与大小写） */
    private boolean sameColumns(List<String> a, List<String> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        Set<String> x = new LinkedHashSet<>();
        for (String s : a) x.add(s.toLowerCase(Locale.ROOT));
        Set<String> y = new LinkedHashSet<>();
        for (String s : b) y.add(s.toLowerCase(Locale.ROOT));
        return x.equals(y);
    }

    private boolean tableExists(Connection con, String table) throws Exception {
        DatabaseMetaData md = con.getMetaData();
        for (String candidate : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            try (ResultSet rs = md.getTables(null, null, candidate, new String[]{"TABLE"})) {
                if (rs.next()) return true;
            }
        }
        return false;
    }

    private boolean hasColumn(Connection con, String table, String column) throws Exception {
        DatabaseMetaData md = con.getMetaData();
        for (String t : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            for (String c : new String[]{column, column.toUpperCase(Locale.ROOT)}) {
                try (ResultSet rs = md.getColumns(null, null, t, c)) {
                    if (rs.next()) return true;
                }
            }
        }
        return false;
    }

    private void exec(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }
}
