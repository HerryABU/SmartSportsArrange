package com.sports.service.meet;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/**
 * 3.0 顺延复制：新建届时把「当前届」的全部业务数据复制到新届。
 *
 * <p>核心是 id 映射：班级/运动员的 id 变了，报名/成绩/编排等表里的 athlete_id / class_info_id
 * 必须换成新 id，否则会指向旧届的行。项目表（event）是全校主数据、不复制也不改 id。
 * 复制在单个事务内完成，任一步失败整体回滚。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MeetDataCloneService {

    private final DataSource dataSource;

    /**
     * 把 fromMeetId 的业务数据复制到 toMeetId。
     *
     * @return 各表复制行数摘要
     */
    @Transactional
    public Map<String, Integer> clone(Long fromMeetId, Long toMeetId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        // 必须复用 Spring 当前事务绑定的连接：MeetService.create 已 @Transactional，
        // 若另取连接会因未提交的写锁冲突报 SQLITE_BUSY。事务的提交/回滚交给外层统一管理。
        Connection con = DataSourceUtils.getConnection(dataSource);
        try {
                // 1) 班级：id 映射（含软删行，恢复口径一致）
                Map<Long, Long> classMap = cloneSimple(con, "class_info", fromMeetId, toMeetId, counts);
                // 2) 运动员：class_info_id 需重映射
                Map<Long, Long> athleteMap = cloneAthletes(con, fromMeetId, toMeetId, classMap, counts);

                // 3) 报名 / 成绩 / 编排：athlete_id 重映射，event_id 不变
                cloneWithAthlete(con, "registration", fromMeetId, toMeetId, athleteMap, counts);
                cloneWithAthlete(con, "result", fromMeetId, toMeetId, athleteMap, counts);
                cloneWithAthlete(con, "arrangement", fromMeetId, toMeetId, athleteMap, counts);

                // 4) 只按届 + event_id 的表（event 不变）
                cloneSimple(con, "event_schedule", fromMeetId, toMeetId, counts);
                cloneSimple(con, "event_referee", fromMeetId, toMeetId, counts);
                cloneSimple(con, "arrangement_reservation", fromMeetId, toMeetId, counts);
                cloneSimple(con, "order_book_section", fromMeetId, toMeetId, counts);
                cloneSimple(con, "order_book_entry", fromMeetId, toMeetId, counts);
                cloneSimple(con, "parade_score", fromMeetId, toMeetId, counts);
                cloneSimple(con, "custom_project", fromMeetId, toMeetId, counts);
                cloneSimple(con, "admin_time_protection", fromMeetId, toMeetId, counts);
                cloneSimple(con, "notification", fromMeetId, toMeetId, counts);

                log.info("[meet-clone] 顺延复制完成: {} -> {}, {}", fromMeetId, toMeetId, counts);
        } catch (SQLException e) {
            throw new IllegalStateException("顺延复制失败: " + e.getMessage(), e);
        } finally {
            DataSourceUtils.releaseConnection(con, dataSource);
        }
        return counts;
    }

    /** 源届是否已有业务数据（用于前端提示「将复制 N 条」）。 */
    public boolean hasData(Long meetId) {
        if (meetId == null) return false;
        Connection con = DataSourceUtils.getConnection(dataSource);
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT 1 FROM registration WHERE meet_id = ? LIMIT 1")) {
            ps.setLong(1, meetId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            log.warn("[meet-clone] 检查源届数据失败: {}", e.getMessage());
            return false;
        }
    }

    // ==================== 内部 ====================

    /** 复制「只按届」的简单表：把 meet_id 从 from 改为 to，其余列原样，id 自增。返回旧id→新id 映射。 */
    private Map<Long, Long> cloneSimple(Connection con, String table, Long from, Long to,
                                        Map<String, Integer> counts) throws SQLException {
        Map<Long, Long> idMap = new LinkedHashMap<>();
        if (!tableExists(con, table) || !hasColumn(con, table, "meet_id")) return idMap;
        List<String> colList = columnsOf(con, table);
        if (colList.isEmpty()) return idMap;
        String cols = quoteAll(con, colList);

        String select = "SELECT id, " + cols + " FROM " + table + " WHERE meet_id = " + from;
        String insert = "INSERT INTO " + table + " (" + cols + ", meet_id) VALUES ("
                + String.join(",", Collections.nCopies(colList.size() + 1, "?")) + ")";
        int n = 0;
        try (Statement st = con.createStatement(); ResultSet rs = st.executeQuery(select);
             PreparedStatement ps = con.prepareStatement(insert, Statement.RETURN_GENERATED_KEYS)) {
            while (rs.next()) {
                long oldId = rs.getLong(1);
                for (int i = 0; i < colList.size(); i++) ps.setObject(i + 1, rs.getObject(i + 2));
                ps.setLong(colList.size() + 1, to);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) idMap.put(oldId, keys.getLong(1));
                }
                n++;
            }
        }
        counts.put(table, n);
        return idMap;
    }

    /** 复制运动员：class_info_id 用班级映射替换，唯一列保持原值（复合唯一已含 meet_id）。 */
    private Map<Long, Long> cloneAthletes(Connection con, Long from, Long to,
                                          Map<Long, Long> classMap, Map<String, Integer> counts) throws SQLException {
        String table = "athlete";
        Map<Long, Long> idMap = new LinkedHashMap<>();
        List<String> colList = columnsOf(con, table);
        if (colList.isEmpty()) return idMap;
        String cols = quoteAll(con, colList);
        String insert = "INSERT INTO athlete (" + cols + ", meet_id) VALUES ("
                + String.join(",", Collections.nCopies(colList.size() + 1, "?")) + ")";
        int n = 0;
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, " + cols + " FROM athlete WHERE meet_id = " + from);
             PreparedStatement ps = con.prepareStatement(insert, Statement.RETURN_GENERATED_KEYS)) {
            while (rs.next()) {
                long oldId = rs.getLong(1);
                for (int i = 0; i < colList.size(); i++) {
                    String c = colList.get(i);
                    Object v = rs.getObject(i + 2);
                    // 同 cloneWithAthlete：元数据列名大小写因库而异（H2 大写），比较必须不区分大小写
                    if ("class_info_id".equalsIgnoreCase(c) && v != null) {
                        Long mapped = classMap.get(((Number) v).longValue());
                        v = mapped != null ? mapped : null;  // 旧届班级不在映射里则置空，避免指向旧届
                    }
                    ps.setObject(i + 1, v);
                }
                ps.setLong(colList.size() + 1, to);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) idMap.put(oldId, keys.getLong(1));
                }
                n++;
            }
        }
        counts.put(table, n);
        return idMap;
    }

    /** 复制带 athlete_id 的外键表。 */
    private void cloneWithAthlete(Connection con, String table, Long from, Long to,
                                  Map<Long, Long> athleteMap, Map<String, Integer> counts) throws SQLException {
        if (!tableExists(con, table)) return;
        List<String> colList = columnsOf(con, table);
        if (colList.isEmpty()) return;
        String cols = quoteAll(con, colList);
        String insert = "INSERT INTO " + table + " (" + cols + ", meet_id) VALUES ("
                + String.join(",", Collections.nCopies(colList.size() + 1, "?")) + ")";
        int n = 0;
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT " + cols + " FROM " + table + " WHERE meet_id = " + from);
             PreparedStatement ps = con.prepareStatement(insert)) {
            while (rs.next()) {
                boolean skip = false;
                for (int i = 0; i < colList.size(); i++) {
                    String c = colList.get(i);
                    Object v = rs.getObject(i + 1);
                    // 列名来自元数据的真实大小写（H2 返回大写），比较必须不区分大小写，
                    // 否则重映射静默失效，克隆届的 athlete_id 全部指向旧届
                    if ("athlete_id".equalsIgnoreCase(c) && v != null) {
                        Long mapped = athleteMap.get(((Number) v).longValue());
                        if (mapped == null) { skip = true; break; }
                        v = mapped;
                    }
                    ps.setObject(i + 1, v);
                }
                if (skip) continue;
                ps.setLong(colList.size() + 1, to);
                ps.executeUpdate();
                n++;
            }
        }
        counts.put(table, n);
    }

    /**
     * 按方言引用列名：
     * <ul>
     *   <li>MySQL 族 → 反引号小写（MySQL 标识符折叠为小写，rank 等 8.0 保留字必须引用）；</li>
     *   <li>H2 → 双引号 + 元数据真实大小写（H2 把未引用标识符折叠为大写存储，但方言引用建的列
     *       保持小写——同表可能混两种大小写，必须按 getColumns 返回的原样引用；且 day/year 是
     *       语法保留字，裸名直接语法报错）；</li>
     *   <li>PG / SQLite → 裸名（标识符折叠为小写，总与建表折叠结果一致，不误伤保留字）。</li>
     * </ul>
     */
    private String quoteAll(Connection con, List<String> cols) throws SQLException {
        String product = con.getMetaData().getDatabaseProductName();
        String p = product == null ? "" : product.toLowerCase(Locale.ROOT);
        boolean mysqlFamily = p.contains("mysql") || p.contains("mariadb");
        boolean h2 = p.equals("h2") || p.startsWith("h2 ");
        return cols.stream()
                .map(c -> mysqlFamily ? "`" + c + "`"
                        : h2 ? "\"" + c + "\""
                        : c)
                .collect(java.util.stream.Collectors.joining(","));
    }

    /**
     * 取表的所有列（**保留元数据返回的真实大小写**、去重、跳过 id / meet_id）。
     * Windows 上 MySQL 单实例常有多个库同表名：getColumns(null,null,table,null) 会把其它库的列一起返回，
     * 导致 INSERT 列重复（Column 'xxx' specified twice），必须按当前 catalog/schema 限定。
     * H2 中同一张表可能混两种大小写（未引用列折叠为大写、方言引用列保持小写），
     * 一律小写化会让 "DAY"→day 精确匹配失败，所以必须原样保留。
     */
    private List<String> columnsOf(Connection con, String table) throws SQLException {
        List<String> colList = new ArrayList<>();
        java.sql.DatabaseMetaData md = con.getMetaData();
        String cat = null, schema = null;
        try { cat = con.getCatalog(); } catch (Exception ignored) { }
        try { schema = con.getSchema(); } catch (Exception ignored) { }
        for (String t : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            colList.clear();
            try (ResultSet rs = md.getColumns(cat, schema, t, null)) {
                while (rs.next()) {
                    String c = rs.getString("COLUMN_NAME");
                    if ("id".equalsIgnoreCase(c) || "meet_id".equalsIgnoreCase(c)) continue;
                    boolean dup = false;
                    for (String x : colList) {
                        if (x.equalsIgnoreCase(c)) { dup = true; break; }
                    }
                    if (!dup) colList.add(c);
                }
            }
            if (!colList.isEmpty()) break;
        }
        return colList;
    }

    private boolean tableExists(Connection con, String table) throws SQLException {
        // sqlite_master 只有 SQLite 有；MySQL / PostgreSQL / H2 走 JDBC 元数据（H2 未加引号的表名存为大写）
        String product = con.getMetaData().getDatabaseProductName();
        if (product != null && product.toLowerCase(Locale.ROOT).contains("sqlite")) {
            try (Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT 1 FROM sqlite_master WHERE type='table' AND name='" + table + "'")) {
                return rs.next();
            }
        }
        java.sql.DatabaseMetaData md = con.getMetaData();
        String cat = null, schema = null;
        try { cat = con.getCatalog(); } catch (Exception ignored) { }
        try { schema = con.getSchema(); } catch (Exception ignored) { }
        for (String candidate : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            try (ResultSet rs = md.getTables(cat, schema, candidate, new String[]{"TABLE"})) {
                if (rs.next()) return true;
            }
        }
        return false;
    }

    private boolean hasColumn(Connection con, String table, String column) throws SQLException {
        java.sql.DatabaseMetaData md = con.getMetaData();
        String cat = null, schema = null;
        try { cat = con.getCatalog(); } catch (Exception ignored) { }
        try { schema = con.getSchema(); } catch (Exception ignored) { }
        for (String t : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
            for (String c : new String[]{column, column.toUpperCase(Locale.ROOT)}) {
                try (ResultSet rs = md.getColumns(cat, schema, t, c)) {
                    if (rs.next()) return true;
                }
            }
        }
        return false;
    }
}
