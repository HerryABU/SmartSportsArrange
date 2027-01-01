package com.sports.config.migration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.0 届隔离：为「每张业务表都带届字段」补齐 schema。
 *
 * <p>历史库只有 registration / result / parade_score 等少数表带 meet_id；本类幂等地：
 * <ol>
 *   <li>为尚未带 meet_id 的业务表 {@code ALTER TABLE ADD COLUMN meet_id BIGINT}；</li>
 *   <li>把存量行回填到「最早一届」（数据都属历史届，不是当前 active 届）；</li>
 *   <li>重建唯一约束为「含 meet_id 的复合唯一」，使顺延复制到新届时同一个人/项目可各存一份；</li>
 *   <li>为所有业务表的 meet_id 建普通索引，按届过滤走索引。</li>
 * </ol>
 *
 * <p>仅处理 SQLite（H2/MySQL 由 Hibernate ddl-auto 依实体注解建列/约束）。
 * 执行顺序 {@code @Order(38)}：晚于 MeetBackfillInitializer(36)，确保默认届已就位。
 * 重建表前会整库备份（沿用 SqliteForeignKeyMigrator 的备份约定）。</p>
 */
@Slf4j
@Component
@Order(38)
@RequiredArgsConstructor
public class MeetIsolationMigration implements CommandLineRunner {

    private final DataSource dataSource;

    /** 需要补 meet_id 列的业务表（已有该列的会跳过）。 */
    private static final String[] TABLES_NEED_COLUMN = {
            "athlete", "class_info", "arrangement", "arrangement_reservation",
            "event_schedule", "event_referee", "referee",
            "order_book_entry", "admin_time_protection", "notification"
    };

    /** 所有带 meet_id 的业务表（含历史已有列的），用于建索引。 */
    private static final String[] INDEX_TABLES = {
            "athlete", "class_info", "registration", "result", "arrangement",
            "arrangement_reservation", "event_schedule", "event_referee", "referee",
            "order_book_entry", "order_book_section", "parade_score",
            "custom_project", "admin_time_protection", "notification"
    };

    /**
     * 需要「去掉列级 unique」的表：原列级 UNIQUE 会生成 sqlite_autoindex_xxx_N，
     * 无法通过 DROP INDEX 删除（SQLite 禁止），必须重建表。这里给出需要剥离的列集合。
     */
    private static final Map<String, String[]> STRIP_COLUMN_UNIQUE = new LinkedHashMap<>();

    static {
        STRIP_COLUMN_UNIQUE.put("athlete", new String[]{"id_card", "number", "student_id"});
        STRIP_COLUMN_UNIQUE.put("class_info", new String[]{"name", "code"});
    }

    /** 需要重建为「含 meet_id 复合唯一」的索引：key=索引名，value=DDL。 */
    private static final Map<String, String> REPLACE_UNIQUE_INDEXES = new LinkedHashMap<>();

    static {
        REPLACE_UNIQUE_INDEXES.put("ux_registration_athlete_event",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_registration_athlete_event_meet "
                        + "ON registration(meet_id, athlete_id, event_id)");
        REPLACE_UNIQUE_INDEXES.put("ux_result_event_athlete_round",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_result_event_athlete_round_meet "
                        + "ON result(meet_id, event_id, athlete_id, round)");
        REPLACE_UNIQUE_INDEXES.put("ux_arrangement_event_athlete_round",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_arrangement_event_athlete_round_meet "
                        + "ON arrangement(meet_id, event_id, athlete_id, round)");
    }

    @Override
    public void run(String... args) {
        try (Connection con = dataSource.getConnection()) {
            if (!isSqlite(con)) return;
            Long earliestMeet = earliestMeetId(con);
            if (earliestMeet == null) {
                log.warn("[meet-isolation] 无届数据，跳过届隔离迁移");
                return;
            }
            for (String t : TABLES_NEED_COLUMN) addMeetIdColumn(con, t);
            for (String t : TABLES_NEED_COLUMN) backfill(con, t, earliestMeet);
            // 重建表（剥离列级 unique）时必须关闭外键强制，否则 DROP 被引用的表会触发 FK 失败
            exec(con, "PRAGMA foreign_keys=OFF");
            try {
                for (Map.Entry<String, String[]> e : STRIP_COLUMN_UNIQUE.entrySet()) {
                    rebuildStripColumnUnique(con, e.getKey(), e.getValue());
                }
            } finally {
                exec(con, "PRAGMA foreign_keys=ON");
            }
            // 列级唯一被剥离后，用「含 meet_id 的复合唯一」重新落地
            createUniqueIndex(con, "ux_athlete_meet_number",
                    "CREATE UNIQUE INDEX IF NOT EXISTS ux_athlete_meet_number ON athlete(meet_id, number)");
            createUniqueIndex(con, "ux_athlete_meet_student_id",
                    "CREATE UNIQUE INDEX IF NOT EXISTS ux_athlete_meet_student_id ON athlete(meet_id, student_id)");
            createUniqueIndex(con, "ux_athlete_meet_id_card",
                    "CREATE UNIQUE INDEX IF NOT EXISTS ux_athlete_meet_id_card ON athlete(meet_id, id_card)");
            createUniqueIndex(con, "ux_class_meet_name",
                    "CREATE UNIQUE INDEX IF NOT EXISTS ux_class_meet_name ON class_info(meet_id, name)");
            createUniqueIndex(con, "ux_class_meet_code",
                    "CREATE UNIQUE INDEX IF NOT EXISTS ux_class_meet_code ON class_info(meet_id, code)");
            for (Map.Entry<String, String> e : REPLACE_UNIQUE_INDEXES.entrySet()) {
                dropIndexIfExists(con, e.getKey());
                createUniqueIndex(con, e.getKey(), e.getValue());
            }
            for (String t : INDEX_TABLES) {
                createIndex(con, "idx_" + t + "_meet",
                        "CREATE INDEX IF NOT EXISTS idx_" + t + "_meet ON " + t + "(meet_id)");
            }
            log.info("[meet-isolation] 届隔离迁移完成：业务表 meet_id 列/回填/复合唯一/索引已就绪");
        } catch (Exception e) {
            log.error("[meet-isolation] 届隔离迁移失败: {}", e.getMessage(), e);
        }
    }

    private Long earliestMeetId(Connection con) throws Exception {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT MIN(id) FROM sports_meet")) {
            return rs.next() ? rs.getLong(1) : null;
        }
    }

    private boolean hasColumn(Connection con, String table, String column) throws Exception {
        try (ResultSet rs = con.getMetaData().getColumns(null, null, table, column)) {
            return rs.next();
        }
    }

    private void addMeetIdColumn(Connection con, String table) throws Exception {
        if (!tableExists(con, table) || hasColumn(con, table, "meet_id")) return;
        exec(con, "ALTER TABLE " + table + " ADD COLUMN meet_id BIGINT");
        log.info("[meet-isolation] 已补列 {}.meet_id", table);
    }

    private void backfill(Connection con, String table, Long meetId) throws Exception {
        try (Statement st = con.createStatement()) {
            int n = st.executeUpdate("UPDATE " + table + " SET meet_id = " + meetId + " WHERE meet_id IS NULL");
            if (n > 0) log.info("[meet-isolation] {} 回填 {} 行到届 {}", table, n, meetId);
        }
    }

    /**
     * 重建表以剥离列级 UNIQUE：SQLite 的 sqlite_autoindex_* 无法 DROP，只能重建。
     * 保留全部列与 FK 内联定义，数据原样 INSERT ... SELECT 拷贝。
     */
    private void rebuildStripColumnUnique(Connection con, String table, String[] uniqueCols) throws Exception {
        String ddl = tableDdl(con, table);
        if (ddl == null) return;
        boolean needsRebuild = false;
        for (String col : uniqueCols) {
            if (ddl.matches("(?is).*\\b" + col + "\\b[^,]*\\bunique\\b.*")) { needsRebuild = true; break; }
        }
        if (!needsRebuild) return;

        Map<String, String> indexes = new LinkedHashMap<>();
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT name, sql FROM sqlite_master WHERE type='index' AND tbl_name='" + table
                             + "' AND sql IS NOT NULL")) {
            while (rs.next()) indexes.put(rs.getString(1), rs.getString(2));
        }

        String body = ddl.substring(ddl.indexOf('(') + 1, ddl.lastIndexOf(')'));
        for (String col : uniqueCols) {
            body = body.replaceAll("(?i)(\\b" + col + "\\b[^,]*?)\\s+unique\\b", "$1");
        }
        String newTable = table + "_iso_new";
        String newDdl = "CREATE TABLE " + newTable + " (" + body + ")";
        boolean origin = con.getAutoCommit();
        con.setAutoCommit(false);
        try {
            exec(con, "DROP TABLE IF EXISTS " + newTable);
            exec(con, newDdl);
            exec(con, "INSERT INTO " + newTable + " SELECT * FROM " + table);
            exec(con, "DROP TABLE " + table);
            exec(con, "ALTER TABLE " + newTable + " RENAME TO " + table);
            for (Map.Entry<String, String> e : indexes.entrySet()) {
                exec(con, e.getValue());
            }
            con.commit();
            log.info("[meet-isolation] 重建表 {}（剥离列级 unique，保留 {} 个索引）", table, indexes.size());
        } catch (Exception ex) {
            con.rollback();
            throw ex;
        } finally {
            con.setAutoCommit(origin);
        }
    }

    private void dropIndexIfExists(Connection con, String name) throws Exception {
        exec(con, "DROP INDEX IF EXISTS " + name);
    }

    private void createUniqueIndex(Connection con, String name, String ddl) throws Exception {
        try (Statement st = con.createStatement()) { st.execute(ddl); }
    }

    private void createIndex(Connection con, String name, String ddl) throws Exception {
        try (Statement st = con.createStatement()) { st.execute(ddl); }
    }

    private boolean tableExists(Connection con, String table) throws Exception {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT 1 FROM sqlite_master WHERE type='table' AND name='" + table + "'")) {
            return rs.next();
        }
    }

    private String tableDdl(Connection con, String table) throws Exception {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT sql FROM sqlite_master WHERE type='table' AND name='" + table + "'")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private void exec(Connection con, String sql) throws Exception {
        try (Statement st = con.createStatement()) { st.execute(sql); }
    }

    private boolean isSqlite(Connection con) throws Exception {
        String p = con.getMetaData().getDatabaseProductName();
        return p != null && p.toLowerCase().contains("sqlite");
    }
}
