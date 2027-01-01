package com.sports.config.migration;

import org.junit.jupiter.api.Test;
import org.sqlite.SQLiteDataSource;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 {@link UniqueConstraintMigration}：旧单列唯一 / 旧复合唯一（不含 meet_id）
 * 被幂等迁移为含 meet_id 的届内复合唯一，迁移后跨届可重复、届内仍防重复。
 */
class UniqueConstraintMigrationTest {

    private static final String URL =
            "jdbc:sqlite:file:unqmig_" + UUID.randomUUID() + "?mode=memory&cache=shared";

    @Test
    void migratesLegacyUniquesToMeetScoped_andIsIdempotent() throws Exception {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl(URL);
        try (Connection con = ds.getConnection()) {
            exec(con, "CREATE TABLE athlete(id integer primary key, meet_id bigint, number varchar(20), "
                    + "student_id varchar(50), id_card varchar(18))");
            exec(con, "CREATE TABLE class_info(id integer primary key, meet_id bigint, name varchar(50), code varchar(20))");
            exec(con, "CREATE TABLE registration(id integer primary key, meet_id bigint, athlete_id bigint, event_id bigint)");
            exec(con, "CREATE TABLE result(id integer primary key, meet_id bigint, event_id bigint, athlete_id bigint, round varchar(20))");
            exec(con, "CREATE TABLE arrangement(id integer primary key, meet_id bigint, event_id bigint, athlete_id bigint, round varchar(20))");
            // 旧版索引：单列唯一（athlete/class_info）+ 不含 meet_id 的旧复合唯一
            exec(con, "CREATE UNIQUE INDEX ux_athlete_number_old ON athlete(number)");
            exec(con, "CREATE UNIQUE INDEX ux_class_code_old ON class_info(code)");
            exec(con, "CREATE UNIQUE INDEX ux_registration_athlete_event ON registration(athlete_id, event_id)");
            exec(con, "CREATE UNIQUE INDEX ux_result_event_athlete_round ON result(event_id, athlete_id, round)");
            exec(con, "CREATE UNIQUE INDEX ux_arrangement_event_athlete_round ON arrangement(event_id, athlete_id, round)");
            // 无关全局唯一（event.code 类）不应被删
            exec(con, "CREATE TABLE event(id integer primary key, code varchar(20))");
            exec(con, "CREATE UNIQUE INDEX ux_event_code ON event(code)");

            UniqueConstraintMigration migrator = new UniqueConstraintMigration(ds);
            migrator.run(); // 首次迁移

            // 旧唯一已删除
            for (String old : List.of("ux_athlete_number_old", "ux_class_code_old",
                    "ux_registration_athlete_event", "ux_result_event_athlete_round",
                    "ux_arrangement_event_athlete_round")) {
                assertFalse(indexExists(con, old), "旧唯一应被删除: " + old);
            }
            // 新复合唯一已建立
            assertTrue(indexExists(con, "ux_athlete_meet_number"));
            assertTrue(indexExists(con, "ux_athlete_meet_student_id"));
            assertTrue(indexExists(con, "ux_athlete_meet_id_card"));
            assertTrue(indexExists(con, "ux_class_meet_name"));
            assertTrue(indexExists(con, "ux_class_meet_code"));
            assertTrue(indexExists(con, "ux_registration_athlete_event_meet"));
            assertTrue(indexExists(con, "ux_result_event_athlete_round_meet"));
            assertTrue(indexExists(con, "ux_arrangement_event_athlete_round_meet"));
            // 无关唯一保留
            assertTrue(indexExists(con, "ux_event_code"), "event.code 全局唯一不应被误删");

            // 跨届可重复：同一号码/学号/身份证/班级名/编码在第 2 届各存一份应成功
            exec(con, "INSERT INTO athlete(id,meet_id,number,student_id,id_card) VALUES(1,1,'001','S001','110')");
            exec(con, "INSERT INTO athlete(id,meet_id,number,student_id,id_card) VALUES(2,2,'001','S001','110')");
            exec(con, "INSERT INTO class_info(id,meet_id,name,code) VALUES(1,1,'高一1班','G10#1')");
            exec(con, "INSERT INTO class_info(id,meet_id,name,code) VALUES(2,2,'高一1班','G10#1')");
            // 届内仍防重复：同一届重复号码被拒
            assertThrows(SQLException.class, () -> exec(con,
                    "INSERT INTO athlete(id,meet_id,number,student_id,id_card) VALUES(3,1,'001','S999','119')"),
                    "同一届内号码重复应被拒绝");

            // 幂等：重复执行不报错、不破坏索引
            migrator.run();
            assertEquals(2, count(con, "athlete"), "重复迁移后数据与索引保持正常");
            assertTrue(indexExists(con, "ux_athlete_meet_number"));
        }
    }

    private static boolean indexExists(Connection con, String name) throws SQLException {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT 1 FROM sqlite_master WHERE type='index' AND name='" + name + "'")) {
            return rs.next();
        }
    }

    private static int count(Connection con, String table) throws SQLException {
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void exec(Connection con, String sql) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }
}
