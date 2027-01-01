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
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * SQLite 复合唯一约束「落地器」。
 *
 * <p><b>背景：</b>Hibernate 用 {@code ALTER TABLE ... ADD CONSTRAINT} 建复合唯一约束与 FK，
 * 而 SQLite 不支持该语法 → 这些约束会被<b>静默丢弃</b>。实测（Hibernate 6.6 / SQLite 3.49）
 * 全新库上：FK 一个没有；{@code @UniqueConstraint} 复合唯一也没有；连 {@code @Index(unique=true)}
 * 也不落地；只有单列 {@code unique=true} 与普通索引能建成。后果是
 * 「同一人同一项目重复报名 / 重复成绩 / 重复编排」在 SQLite 上毫无约束。</p>
 *
 * <p>本类在 Hibernate 建表之后，用 {@code CREATE UNIQUE INDEX IF NOT EXISTS} 在 SQLite 上
 * 显式补齐这些复合唯一约束（唯一索引同样具备唯一性强制）。名称与实体 {@code @UniqueConstraint}
 * 完全一致，保证 SQLite / MySQL / PostgreSQL 三库约束同名、迁移脚本可互相识别。
 * H2 / MySQL / PostgreSQL 由 Hibernate 依 {@code @UniqueConstraint} 自动建约束，
 * 本类直接跳过（旧库约束升级由 {@link UniqueConstraintMigration} 统一处理）。</p>
 */
@Slf4j
@Component
@Order(10) // 先于 SqliteForeignKeyMigrator(@Order(20))：让唯一索引先建好，重建表时才能被捕获并恢复
@RequiredArgsConstructor
public class SqliteConstraintInitializer implements CommandLineRunner {

    private final DataSource dataSource;

    /** 需在 SQLite 上显式落地的复合唯一索引（键=索引名，值=DDL）。全部包含 meet_id：届内唯一。 */
    private static final Map<String, String> UNIQUE_INDEXES = new LinkedHashMap<>();

    static {
        // 同一届内：运动员号码 / 学号 / 身份证唯一（跨届可重复，顺延复制才能成功）
        UNIQUE_INDEXES.put("ux_athlete_meet_number",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_athlete_meet_number ON athlete(meet_id, number)");
        UNIQUE_INDEXES.put("ux_athlete_meet_student_id",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_athlete_meet_student_id ON athlete(meet_id, student_id)");
        UNIQUE_INDEXES.put("ux_athlete_meet_id_card",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_athlete_meet_id_card ON athlete(meet_id, id_card)");
        // 同一届内：班级名称 / 编码唯一
        UNIQUE_INDEXES.put("ux_class_meet_name",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_class_meet_name ON class_info(meet_id, name)");
        UNIQUE_INDEXES.put("ux_class_meet_code",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_class_meet_code ON class_info(meet_id, code)");
        // 同一届内：同一人同一项目只能报名一次
        UNIQUE_INDEXES.put("ux_registration_athlete_event_meet",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_registration_athlete_event_meet "
                        + "ON registration(meet_id, athlete_id, event_id)");
        // 同一届内：同一人同一项目同一赛次只能有一条成绩
        UNIQUE_INDEXES.put("ux_result_event_athlete_round_meet",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_result_event_athlete_round_meet "
                        + "ON result(meet_id, event_id, athlete_id, round)");
        // 同一届内：同一人同一项目同一赛次只能有一条编排
        UNIQUE_INDEXES.put("ux_arrangement_event_athlete_round_meet",
                "CREATE UNIQUE INDEX IF NOT EXISTS ux_arrangement_event_athlete_round_meet "
                        + "ON arrangement(meet_id, event_id, athlete_id, round)");
    }

    @Override
    public void run(String... args) {
        try (Connection con = dataSource.getConnection()) {
            String product = con.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase().contains("sqlite")) {
                // H2 / MySQL / PostgreSQL：Hibernate 已依据 @UniqueConstraint 建好约束，无需额外处理
                return;
            }
            int ok = 0, skipped = 0;
            for (Map.Entry<String, String> e : UNIQUE_INDEXES.entrySet()) {
                String table = tableOf(e.getValue());
                if (!hasColumn(con, table, "meet_id")) {
                    // 3.0 之前的老库：meet_id 列由 MeetIsolationMigration(@Order 38) 补列/回填后再建复合唯一
                    skipped++;
                    continue;
                }
                try (Statement st = con.createStatement()) {
                    st.execute(e.getValue());
                    ok++;
                } catch (Exception ex) {
                    log.error("[db-constraint] 创建 SQLite 唯一索引 {} 失败（可能已存在重复数据，"
                            + "请先清理重复行后重启）: {}", e.getKey(), ex.getMessage());
                }
            }
            log.info("[db-constraint] SQLite 复合唯一约束已确保 {}/{} 项（跳过 {} 项待届隔离迁移补列后重建）",
                    ok, UNIQUE_INDEXES.size(), skipped);
        } catch (Exception ex) {
            log.warn("[db-constraint] 初始化 SQLite 唯一约束时出错: {}", ex.getMessage());
        }
    }

    /** 从 "CREATE UNIQUE INDEX ... ON <table>(...)" 中取表名 */
    private String tableOf(String ddl) {
        int on = ddl.toUpperCase(Locale.ROOT).indexOf(" ON ");
        if (on < 0) return "";
        String rest = ddl.substring(on + 4).trim();
        int paren = rest.indexOf('(');
        return (paren > 0 ? rest.substring(0, paren) : rest).trim();
    }

    private boolean hasColumn(Connection con, String table, String column) throws Exception {
        DatabaseMetaData md = con.getMetaData();
        try (ResultSet rs = md.getColumns(null, null, table, column)) {
            if (rs.next()) return true;
        }
        try (ResultSet rs = md.getColumns(null, null, table.toUpperCase(Locale.ROOT), column.toUpperCase(Locale.ROOT))) {
            return rs.next();
        }
    }
}
