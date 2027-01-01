package com.sports.service.system;

import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import com.sports.common.web.BusinessException;

/**
 * 数据库热迁移服务 — 支持 SQLite / MySQL / PostgreSQL 之间的相互迁移。
 *
 * 迁移流程：备份源库 → 读取源库表结构 → 连接目标库 → 建表（类型映射）→ 迁数据 → 重建索引 → 写连接配置。
 * 迁移过程只读源库、写目标库，源库天然安全；失败时自动清理目标库残留并保留备份。
 * 唯一约束随索引一起重建（含 meet_id 的届内复合唯一在迁移后保持同名，供自动迁移脚本识别）。
 */
@Slf4j
@Service
public class DatabaseMigrationService {

    private final DataSource dataSource;
    private final ObjectMapper objectMapper;
    private final Map<String, MigrationTask> tasks = new ConcurrentHashMap<>();
    /** 同时只允许一个迁移任务：防止并发迁移写坏同一目标库 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    private static final String CONFIG_FILE = "./data/db-config.json";

    public DatabaseMigrationService(DataSource dataSource, ObjectMapper objectMapper) {
        this.dataSource = dataSource;
        this.objectMapper = objectMapper;
    }

    // ==================== 查询 / 测试 ====================

    /** 当前数据库信息 */
    public Map<String, Object> getCurrentDbInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData md = conn.getMetaData();
            String url = md.getURL();
            String type = detectType(url);
            info.put("type", type);
            info.put("url", url);
            info.put("product", md.getDatabaseProductName() + " " + md.getDatabaseProductVersion());
            info.put("username", md.getUserName());

            List<String> tables = listTables(conn);
            info.put("tableCount", tables.size());
            info.put("tables", tables);
        } catch (Exception e) {
            info.put("error", e.getMessage());
        }
        // 是否已配置外部迁移目标
        File cfg = new File(CONFIG_FILE);
        info.put("hasExternalConfig", cfg.exists());
        return info;
    }

    /** 支持的目标数据库类型 */
    public List<Map<String, Object>> getSupportedTargets() {
        List<Map<String, Object>> list = new ArrayList<>();
        Map<String, Object> mysql = new LinkedHashMap<>();
        mysql.put("type", "mysql");
        mysql.put("label", "MySQL");
        mysql.put("desc", "生产环境推荐，需提供 MySQL 服务器连接");
        list.add(mysql);
        Map<String, Object> postgres = new LinkedHashMap<>();
        postgres.put("type", "postgres");
        postgres.put("label", "PostgreSQL");
        postgres.put("desc", "生产环境推荐，需提供 PostgreSQL 服务器连接（默认端口 5432）");
        list.add(postgres);
        Map<String, Object> sqlite = new LinkedHashMap<>();
        sqlite.put("type", "sqlite");
        sqlite.put("label", "SQLite");
        sqlite.put("desc", "零配置单文件数据库，适合本地/小型部署");
        list.add(sqlite);
        return list;
    }

    /** 测试目标库连接 */
    public Map<String, Object> testConnection(Map<String, Object> target) {
        try (Connection conn = openTarget(target)) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ok", true);
            r.put("message", "连接成功: " + conn.getMetaData().getDatabaseProductName()
                    + " " + conn.getMetaData().getDatabaseProductVersion());
            return r;
        } catch (Exception e) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ok", false);
            r.put("message", "连接失败: " + e.getMessage());
            return r;
        }
    }

    // ==================== 迁移任务 ====================

    /** 启动迁移（异步），返回 taskId；并发重复调用直接拒绝，避免双写目标库 */
    public Map<String, Object> startMigration(Map<String, Object> target) {
        if (!running.compareAndSet(false, true)) {
            throw BusinessException.conflict("已有数据库迁移任务正在执行，请等待完成后再试");
        }
        try {
            pruneFinishedTasks();
            String taskId = UUID.randomUUID().toString().substring(0, 8);
            MigrationTask task = new MigrationTask(taskId);
            tasks.put(taskId, task);
            executeMigrationAsync(taskId, target);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("taskId", taskId);
            r.put("status", "running");
            return r;
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
    }

    /** 只保留最近一批任务记录，避免长时间运行后内存无界增长 */
    private void pruneFinishedTasks() {
        if (tasks.size() < 50) return;
        List<String> old = tasks.values().stream()
                .filter(t -> !"running".equals(t.status))
                .sorted(Comparator.comparingLong(t -> t.startAt))
                .limit(tasks.size() - 40)
                .map(t -> t.id)
                .toList();
        old.forEach(tasks::remove);
    }

    /** 查询迁移进度 */
    public Map<String, Object> getProgress(String taskId) {
        MigrationTask task = tasks.get(taskId);
        if (task == null) {
            return Map.of("status", "not_found");
        }
        return task.toMap();
    }

    @Async
    public void executeMigrationAsync(String taskId, Map<String, Object> target) {
        MigrationTask task = tasks.get(taskId);
        String targetType = String.valueOf(target.getOrDefault("type", "")).toLowerCase();
        List<String> createdTables = new ArrayList<>();
        try {
            // 1. 备份源库
            task.step("备份源数据库", 5);
            String backupPath = backupSource();
            task.log("源库已备份: " + backupPath);

            // 2. 读取源库表结构
            task.step("读取源库表结构", 10);
            List<TableDef> tables;
            try (Connection src = dataSource.getConnection()) {
                tables = readTables(src);
            }
            task.totalTables = tables.size();
            task.log("共读取 " + tables.size() + " 张表");

            // 3. 连接目标库
            task.step("连接目标数据库", 15);
            try (Connection dst = openTarget(target)) {
                // 3.5 幂等前置校验：目标库若已存在同名表，拒绝迁移（避免 CREATE TABLE 中途失败或数据重复）
                // 注意只检查「目标库当前 schema」：MySQL 的 getTables(null,…) 会返回同实例其它库的表，
                // PostgreSQL 会返回全部 schema 的表，不过滤会把别的库误判成目标库已有表。
                Set<String> existing = new HashSet<>();
                String dstType = detectType(dst.getMetaData().getURL());
                String dstCat = null, dstSchema = null;
                try { dstCat = dst.getCatalog(); } catch (Exception ignored) { }
                try { dstSchema = dst.getSchema(); } catch (Exception ignored) { }
                try (ResultSet rs = dst.getMetaData().getTables(null, null, "%", new String[]{"TABLE"})) {
                    while (rs.next()) {
                        String schem = rs.getString("TABLE_SCHEM");
                        String cat = rs.getString("TABLE_CAT");
                        if ("mysql".equals(dstType) && dstCat != null && cat != null && !dstCat.equals(cat)) continue;
                        if ("postgres".equals(dstType) && schem != null) {
                            if (schem.equalsIgnoreCase("pg_catalog") || schem.equalsIgnoreCase("information_schema")) continue;
                            if (dstSchema != null && !schem.equalsIgnoreCase(dstSchema)) continue;
                        }
                        existing.add(rs.getString("TABLE_NAME").toLowerCase(Locale.ROOT));
                    }
                }
                for (TableDef t : tables) {
                    if (existing.contains(t.name.toLowerCase(Locale.ROOT))) {
                        throw BusinessException.conflict("目标库已存在表 " + t.name + "，请先清空目标库再迁移");
                    }
                }

                // 4. 建表（类型映射）
                task.step("创建表结构", 20);
                for (TableDef t : tables) {
                    String ddl = buildCreateTable(t, targetType);
                    try (Statement st = dst.createStatement()) {
                        st.execute(ddl);
                    }
                    createdTables.add(t.name);
                    task.log("建表 " + t.name + "（" + t.columns.size() + " 列）");
                }

                // 4.5 统计待迁移总行数（供行级进度；纯只读 COUNT，不动数据）
                task.step("统计待迁移行数", 20);
                long rowsTotal = 0;
                try (Connection src = dataSource.getConnection()) {
                    String srcType = detectType(src.getMetaData().getURL());
                    for (TableDef t : tables) {
                        try (Statement st = src.createStatement();
                             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + q(srcType, t.name))) {
                            if (rs.next()) rowsTotal += rs.getLong(1);
                        }
                    }
                }
                task.setRowsTotal(rowsTotal);

                // 5. 迁数据
                try (Connection src = dataSource.getConnection()) {
                    int done = 0;
                    for (TableDef t : tables) {
                        int pct = 20 + (int) (60.0 * done / Math.max(1, tables.size()));
                        task.step("迁移数据 " + (done + 1) + "/" + tables.size() + "：" + t.name, pct);
                        long rows = copyTableData(src, dst, t, targetType);
                        task.log("迁移表 " + t.name + "：共 " + rows + " 行");
                        task.addRows(rows);
                        done++;
                    }
                }

                // 6. 重建索引
                task.step("重建索引", 85);
                for (TableDef t : tables) {
                    for (IndexDef idx : t.indexes) {
                        try (Statement st = dst.createStatement()) {
                            st.execute(buildCreateIndex(t, idx, targetType));
                        } catch (Exception ex) {
                            task.log("索引 " + idx.name + " 重建跳过: " + ex.getMessage());
                        }
                    }
                }

                // 6.5 PostgreSQL：迁移时显式写入了旧 id，自增序列要追平到 MAX(id)，否则后续 INSERT 会主键冲突
                if ("postgres".equals(targetType)) {
                    int n = resetPostgresSequences(dst, tables);
                    task.log("已校准 " + n + " 张表的自增序列");
                }

                // 7. 写入连接配置
                task.step("写入连接配置", 95);
                writeDbConfig(target);
                task.log("已写入连接配置 " + CONFIG_FILE);

                task.complete("迁移完成，共迁移 " + tables.size() + " 张表。重启应用后自动切换至 " + targetType + "。");
            }
        } catch (Exception e) {
            log.error("数据库迁移失败", e);
            // H3 修复：迁移失败真正回滚——DROP 目标库已创建但半迁移的表，避免下次迁移冲突
            rollbackTarget(createdTables, target);
            task.step("迁移失败，已回滚残留表", 99);
            String msg = e.getMessage();
            task.log("迁移失败: " + msg);
            task.fail(msg);
        } finally {
            running.set(false);
        }
    }

    /** 迁移失败回滚（H3 修复）：DROP 目标库中已创建但半迁移的表（尽力而为，不抛异常） */
    private void rollbackTarget(List<String> createdTables, Map<String, Object> target) {
        if (createdTables == null || createdTables.isEmpty()) return;
        String targetType = String.valueOf(target.getOrDefault("type", "")).toLowerCase();
        try (Connection dst = openTarget(target)) {
            for (String t : createdTables) {
                try (Statement st = dst.createStatement()) {
                    st.execute("DROP TABLE IF EXISTS " + q(targetType, t));
                    log.warn("迁移回滚：已删除目标库残留表 {}", t);
                } catch (Exception ex) {
                    log.error("迁移回滚删除表 {} 失败: {}", t, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.error("迁移回滚：无法连接目标库清理残留表: {}", ex.getMessage());
        }
    }

    // ==================== 核心：表结构读取 / DDL 生成 / 数据搬迁 ====================

    private List<TableDef> readTables(Connection con) throws SQLException {
        DatabaseMetaData md = con.getMetaData();
        String urlDialect = detectType(md.getURL());
        List<TableDef> tables = new ArrayList<>();
        String curSchema = null;
        try { curSchema = md.getConnection().getSchema(); } catch (Exception ignored) { }
        String curCatalog = null;
        try { curCatalog = md.getConnection().getCatalog(); } catch (Exception ignored) { }
        try (ResultSet rs = md.getTables(null, null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                String schem = rs.getString("TABLE_SCHEM");
                String cat = rs.getString("TABLE_CAT");
                // 只读当前库/当前 schema：避免把系统表或同实例其它库的同名表一起搬走
                if ("postgres".equals(urlDialect) && schem != null) {
                    if (schem.equalsIgnoreCase("pg_catalog") || schem.equalsIgnoreCase("information_schema")) continue;
                    if (curSchema != null && !schem.equalsIgnoreCase(curSchema)) continue;
                }
                if ("mysql".equals(urlDialect) && curCatalog != null && cat != null && !curCatalog.equals(cat)) continue;
                tables.add(new TableDef(name));
            }
        }
        for (TableDef t : tables) {
            // 列
            try (ResultSet rs = md.getColumns(null, null, t.name, "%")) {
                while (rs.next()) {
                    ColumnDef c = new ColumnDef();
                    c.name = rs.getString("COLUMN_NAME");
                    c.jdbcType = rs.getInt("DATA_TYPE");
                    c.typeName = rs.getString("TYPE_NAME");
                    c.size = rs.getInt("COLUMN_SIZE");
                    c.scale = rs.getInt("DECIMAL_DIGITS");
                    c.nullable = rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                    c.autoIncrement = "YES".equalsIgnoreCase(rs.getString("IS_AUTOINCREMENT"));
                    t.columns.add(c);
                }
            }
            // SQLite：JDBC 元数据把 timestamp/date/boolean 等都报成文本/数值类型，
            // 改用 PRAGMA table_info 的声明类型还原，否则迁到 MySQL/PG 会建成 TEXT 列且时间丢语义。
            if ("sqlite".equals(urlDialect)) refineSqliteColumnTypes(con, t);
            // 主键
            Set<String> pks = new LinkedHashSet<>();
            try (ResultSet rs = md.getPrimaryKeys(null, null, t.name)) {
                while (rs.next()) {
                    pks.add(rs.getString("COLUMN_NAME"));
                }
            }
            t.primaryKeys.addAll(pks);
            // 索引
            try (ResultSet rs = md.getIndexInfo(null, null, t.name, false, false)) {
                Map<String, IndexDef> idxMap = new LinkedHashMap<>();
                while (rs.next()) {
                    String idxName = rs.getString("INDEX_NAME");
                    if (idxName == null) continue;
                    String col = rs.getString("COLUMN_NAME");
                    boolean nonUnique = rs.getBoolean("NON_UNIQUE");
                    IndexDef idx = idxMap.computeIfAbsent(idxName, k -> new IndexDef());
                    idx.name = idxName;
                    idx.unique = !nonUnique;
                    if (col != null) idx.columns.add(col);
                }
                for (IndexDef idx : idxMap.values()) {
                    // 排除主键索引（主键已在建表时创建）
                    if (isSameColumns(idx.columns, t.primaryKeys)) continue;
                    t.indexes.add(idx);
                }
            }
        }
        return tables;
    }

    /** SQLite 的声明类型（timestamp/date/boolean/varchar(n)/decimal(p,s)…）还原到 JDBC 类型码；
     *  同时识别 {@code INTEGER PRIMARY KEY}（rowid 自增）为 autoIncrement，目标库才能建成自增主键。 */
    private void refineSqliteColumnTypes(Connection con, TableDef t) throws SQLException {
        Map<String, String> declared = new LinkedHashMap<>();
        Map<String, Integer> pkMap = new LinkedHashMap<>();
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(\"" + t.name + "\")")) {
            while (rs.next()) {
                String n = rs.getString("name");
                String ty = rs.getString("type");
                if (n != null) {
                    String key = n.toLowerCase(Locale.ROOT);
                    declared.put(key, ty == null ? "" : ty.trim().toLowerCase(Locale.ROOT));
                    pkMap.put(key, rs.getInt("pk"));
                }
            }
        }
        for (ColumnDef c : t.columns) {
            String key = c.name.toLowerCase(Locale.ROOT);
            String d = declared.get(key);
            if (d == null || d.isEmpty()) continue;
            Integer pk = pkMap.get(key);
            if (pk != null && pk == 1 && d.startsWith("int")) c.autoIncrement = true;
            if (d.startsWith("timestamp") || d.startsWith("datetime")) {
                c.jdbcType = Types.TIMESTAMP; c.typeName = "TIMESTAMP"; c.size = 0;
            } else if (d.startsWith("date")) {
                c.jdbcType = Types.DATE; c.typeName = "DATE"; c.size = 0;
            } else if (d.startsWith("time")) {
                c.jdbcType = Types.TIME; c.typeName = "TIME"; c.size = 0;
            } else if (d.startsWith("bool")) {
                c.jdbcType = Types.BOOLEAN; c.typeName = "BOOLEAN";
            } else if (d.startsWith("bigint")) {
                c.jdbcType = Types.BIGINT;
            } else if (d.startsWith("int")) {
                c.jdbcType = Types.INTEGER;
            } else if (d.startsWith("decimal") || d.startsWith("numeric")) {
                c.jdbcType = Types.DECIMAL;
                int[] p = parseParenNumbers(d);
                if (p.length > 0) c.size = p[0];
                if (p.length > 1) c.scale = p[1];
            } else if (d.startsWith("double") || d.startsWith("float") || d.startsWith("real")) {
                c.jdbcType = Types.DOUBLE;
            } else if (d.startsWith("blob")) {
                c.jdbcType = Types.BLOB;
            } else if (d.startsWith("varchar") || d.startsWith("char")) {
                c.jdbcType = Types.VARCHAR;
                int[] p = parseParenNumbers(d);
                c.size = p.length > 0 && p[0] > 0 ? p[0] : 255;
            } else if (d.startsWith("text") || d.startsWith("clob")) {
                c.jdbcType = Types.LONGVARCHAR;
            }
        }
    }

    /** 解析 "varchar(50)" / "decimal(10,2)" 括号里的数字 */
    private int[] parseParenNumbers(String s) {
        int l = s.indexOf('('), r = s.indexOf(')');
        if (l < 0 || r <= l) return new int[0];
        String[] parts = s.substring(l + 1, r).split(",");
        List<Integer> nums = new ArrayList<>();
        for (String p : parts) {
            try { nums.add(Integer.parseInt(p.trim())); } catch (Exception ignored) { }
        }
        int[] out = new int[nums.size()];
        for (int i = 0; i < out.length; i++) out[i] = nums.get(i);
        return out;
    }

    private String buildCreateTable(TableDef t, String targetType) {
        StringBuilder sb = new StringBuilder("CREATE TABLE ");
        sb.append(q(targetType, t.name)).append(" (");

        List<String> parts = new ArrayList<>();
        // 单列自增主键的特殊处理
        boolean singleAutoPk = t.primaryKeys.size() == 1 && isAutoIncrement(t, t.primaryKeys.get(0));

        for (ColumnDef c : t.columns) {
            StringBuilder col = new StringBuilder();
            col.append(q(targetType, c.name)).append(" ");
            String type = mapType(targetType, c.jdbcType, c.size, c.scale);
            col.append(type);

            boolean isPk = t.primaryKeys.contains(c.name);
            if (singleAutoPk && c.autoIncrement) {
                if ("mysql".equals(targetType)) {
                    col.append(" AUTO_INCREMENT");
                } else if ("postgres".equals(targetType)) {
                    // PostgreSQL：GENERATED BY DEFAULT AS IDENTITY 由序列自增，可显式写入旧 id
                    col.append(" GENERATED BY DEFAULT AS IDENTITY");
                } else {
                    // SQLite：INTEGER PRIMARY KEY AUTOINCREMENT（在列内声明）
                    col = new StringBuilder(q(targetType, c.name) + " INTEGER PRIMARY KEY AUTOINCREMENT");
                    parts.add(col.toString());
                    continue;
                }
            } else {
                if (!c.nullable) col.append(" NOT NULL");
            }
            parts.add(col.toString());
        }

        // 主键约束（多列主键或非自增单列主键）
        if (!singleAutoPk && !t.primaryKeys.isEmpty()) {
            StringBuilder pk = new StringBuilder("PRIMARY KEY (");
            pk.append(String.join(", ", t.primaryKeys.stream().map(c -> q(targetType, c)).toList()));
            pk.append(")");
            parts.add(pk.toString());
        } else if (singleAutoPk && ("mysql".equals(targetType) || "postgres".equals(targetType))) {
            // MySQL 自增列 / PostgreSQL IDENTITY 列需要声明主键
            StringBuilder pk = new StringBuilder("PRIMARY KEY (");
            pk.append(q(targetType, t.primaryKeys.get(0)));
            pk.append(")");
            parts.add(pk.toString());
        }

        sb.append(String.join(", ", parts));
        sb.append(")");
        // MySQL 默认引擎 + utf8mb4
        if ("mysql".equals(targetType)) {
            sb.append(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        }
        return sb.toString();
    }

    private String buildCreateIndex(TableDef t, IndexDef idx, String targetType) {
        // 规范命名的唯一索引（ux_ / uk_ 开头，如 ux_athlete_meet_number）原样保留，
        // 保证迁移到目标库后自动 schema 迁移能按列集合识别为「已是届内复合唯一」。
        String raw = idx.name.replaceAll("[^A-Za-z0-9_]", "_");
        boolean canonicalUnique = idx.unique && (raw.startsWith("ux_") || raw.startsWith("uk_"));
        String idxName = canonicalUnique ? raw.toLowerCase(Locale.ROOT) : "idx_" + t.name + "_" + raw;
        // PostgreSQL：唯一约束会自带同名唯一索引；若只建独立唯一索引，下次启动 Hibernate 添加同名
        // 约束会撞名（relation already exists），故规范名唯一在 PG 上按 UNIQUE 约束落地。
        if (canonicalUnique && "postgres".equals(targetType)) {
            return "ALTER TABLE " + q(targetType, t.name) + " ADD CONSTRAINT " + q(targetType, idxName)
                    + " UNIQUE (" + String.join(", ", idx.columns.stream().map(c -> q(targetType, c)).toList()) + ")";
        }
        String unique = idx.unique ? "UNIQUE " : "";
        return "CREATE " + unique + "INDEX " + q(targetType, idxName)
                + " ON " + q(targetType, t.name)
                + " (" + String.join(", ", idx.columns.stream().map(c -> q(targetType, c)).toList()) + ")";
    }

    private long copyTableData(Connection src, Connection dst, TableDef t, String targetType) throws SQLException {
        String srcType = detectType(src.getMetaData().getURL());
        String selectSql = "SELECT * FROM " + q(srcType, t.name);
        List<String> colNames = new ArrayList<>();
        List<Integer> colTypes = new ArrayList<>();
        for (ColumnDef c : t.columns) { colNames.add(c.name); colTypes.add(c.jdbcType); }

        StringBuilder insert = new StringBuilder("INSERT INTO ").append(q(targetType, t.name)).append(" (");
        insert.append(String.join(", ", colNames.stream().map(c -> q(targetType, c)).toList()));
        insert.append(") VALUES (");
        insert.append(String.join(", ", Collections.nCopies(colNames.size(), "?")));
        insert.append(")");

        long count = 0;
        boolean sqliteSrc = "sqlite".equals(srcType);
        try (Statement st = src.createStatement();
             ResultSet rs = st.executeQuery(selectSql);
             PreparedStatement ps = dst.prepareStatement(insert.toString())) {
            int batch = 0;
            while (rs.next()) {
                for (int i = 0; i < colNames.size(); i++) {
                    int jdbcType = colTypes.get(i);
                    if (isTemporal(jdbcType)) {
                        // SQLite 把 timestamp/date 存成 epoch 毫秒整数，必须还原成真正的日期时间再写目标库
                        Object raw = sqliteSrc ? rs.getObject(i + 1) : rs.getTimestamp(i + 1);
                        Timestamp ts = toTimestamp(raw);
                        if (ts == null) {
                            ps.setNull(i + 1, jdbcType);
                        } else if (jdbcType == Types.DATE) {
                            ps.setDate(i + 1, new java.sql.Date(ts.getTime()));
                        } else {
                            ps.setTimestamp(i + 1, ts);
                        }
                        continue;
                    }
                    Object val = rs.getObject(i + 1);
                    if (val == null) {
                        ps.setNull(i + 1, jdbcType);
                    } else if (jdbcType == Types.BOOLEAN || jdbcType == Types.BIT) {
                        ps.setBoolean(i + 1, toBoolean(val));
                    } else {
                        ps.setObject(i + 1, val);
                    }
                }
                ps.addBatch();
                if (++batch >= 500) {
                    ps.executeBatch();
                    batch = 0;
                }
                count++;
            }
            if (batch > 0) ps.executeBatch();
        }
        return count;
    }

    /** 把 SQLite 的 epoch 毫秒数字 / ISO 字符串 / 原生 Timestamp 统一转成 Timestamp */
    private Timestamp toTimestamp(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Timestamp ts) return ts;
        if (raw instanceof java.util.Date d) return new Timestamp(d.getTime());
        if (raw instanceof Number n) return new Timestamp(n.longValue());
        String s = String.valueOf(raw).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        try {
            if (s.matches("-?\\d+")) return new Timestamp(Long.parseLong(s));
        } catch (Exception ignored) { }
        try {
            return Timestamp.valueOf(s.replace('T', ' '));
        } catch (Exception ignored) { }
        try {
            return Timestamp.valueOf(java.time.LocalDateTime.parse(s));
        } catch (Exception ignored) { }
        try {
            return Timestamp.valueOf(java.time.LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s).atStartOfDay());
        } catch (Exception ignored) { }
        return null;
    }

    private boolean toBoolean(Object v) {
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        String s = String.valueOf(v).trim().toLowerCase(Locale.ROOT);
        return "1".equals(s) || "true".equals(s) || "yes".equals(s) || "t".equals(s);
    }

    /** 把 PostgreSQL 各表自增序列校准到 MAX(id)，使迁移后新插入不会撞旧 id。 */
    private int resetPostgresSequences(Connection dst, List<TableDef> tables) {
        int ok = 0;
        for (TableDef t : tables) {
            if (t.primaryKeys.size() != 1) continue;
            String pk = t.primaryKeys.get(0);
            if (!isAutoIncrement(t, pk)) continue;
            String tbl = t.name.replace("'", "''");
            String pkCol = pk.replace("'", "''");
            String sql = "SELECT setval(pg_get_serial_sequence('" + tbl + "', '" + pkCol + "'), "
                    + "COALESCE((SELECT MAX(" + q("postgres", pk) + ") FROM " + q("postgres", t.name) + "), 1), "
                    + "(SELECT MAX(" + q("postgres", pk) + ") FROM " + q("postgres", t.name) + ") IS NOT NULL)";
            try (Statement st = dst.createStatement()) {
                st.execute(sql);
                ok++;
            } catch (Exception ex) {
                log.warn("[db-migration] 校准序列 {} 失败（跳过）: {}", t.name, ex.getMessage());
            }
        }
        return ok;
    }

    // ==================== 备份 / 回滚 / 配置 ====================

    private String backupSource() throws Exception {
        File backupDir = new File("./data/backup");
        if (!backupDir.exists()) backupDir.mkdirs();
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        try (Connection conn = dataSource.getConnection()) {
            String type = detectType(conn.getMetaData().getURL());
            if ("sqlite".equals(type)) {
                // SQLite：直接复制文件
                File dbFile = new File("./sports_meet.db");
                if (dbFile.exists()) {
                    File backup = new File(backupDir, "sqlite_backup_" + ts + ".db");
                    Files.copy(dbFile.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    return backup.getAbsolutePath();
                }
            }
            // 通用：导出 SQL 脚本
            File sqlFile = new File(backupDir, "backup_" + type + "_" + ts + ".sql");
            exportSqlBackup(conn, sqlFile);
            return sqlFile.getAbsolutePath();
        }
    }

    /** 导出源库全部数据为 SQL 脚本（通用备份） */
    private void exportSqlBackup(Connection conn, File sqlFile) throws SQLException {
        List<TableDef> tables = readTables(conn);
        String srcType = detectType(conn.getMetaData().getURL());
        try (java.io.PrintWriter pw = new java.io.PrintWriter(sqlFile, "UTF-8")) {
            for (TableDef t : tables) {
                pw.println(buildCreateTable(t, "sqlite") + ";");
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT * FROM " + q(srcType, t.name))) {
                    List<String> cols = new ArrayList<>();
                    for (ColumnDef c : t.columns) cols.add(c.name);
                    while (rs.next()) {
                        StringBuilder sb = new StringBuilder("INSERT INTO \"");
                        sb.append(t.name).append("\" VALUES (");
                        List<String> vals = new ArrayList<>();
                        for (String col : cols) {
                            Object v = rs.getObject(col);
                            vals.add(sqlLiteral(v));
                        }
                        sb.append(String.join(", ", vals)).append(");");
                        pw.println(sb);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("SQL 备份写入失败: {}", e.getMessage());
        }
    }

    private void writeDbConfig(Map<String, Object> target) throws Exception {
        File cfg = new File(CONFIG_FILE);
        File parent = cfg.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        objectMapper.writeValue(cfg, target);
    }

    // ==================== 连接构建 ====================

    private Connection openTarget(Map<String, Object> target) throws Exception {
        String type = String.valueOf(target.getOrDefault("type", "")).toLowerCase();
        String url;
        String user = "";
        String pass = "";
        if ("mysql".equals(type)) {
            String host = str(target.get("host"), "localhost");
            String port = str(target.get("port"), "3306");
            String database = str(target.get("database"), "sports");
            user = str(target.get("username"), "root");
            pass = str(target.get("password"), "");
            // 与 application-mysql.yml 口径一致：mysql-connector-j 26.x 只接受合法 Java 字符集名（UTF-8），
            // 服务端字符集用 connectionCollation 指定 utf8mb4。
            url = "jdbc:mysql://" + host + ":" + port + "/" + database
                    + "?useUnicode=true&characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci"
                    + "&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
            Class.forName("com.mysql.cj.jdbc.Driver");
        } else if ("postgres".equals(type)) {
            String host = str(target.get("host"), "localhost");
            String port = str(target.get("port"), "5432");
            String database = str(target.get("database"), "sports_meet");
            user = str(target.get("username"), "postgres");
            pass = str(target.get("password"), "");
            // stringtype=unspecified：json 列（event.scoring_rules）以 String 绑定时不会被 PG 类型拒绝
            url = "jdbc:postgresql://" + host + ":" + port + "/" + database + "?stringtype=unspecified";
            Class.forName("org.postgresql.Driver");
        } else if ("sqlite".equals(type)) {
            String file = str(target.get("file"), "./sports_meet.db");
            url = "jdbc:sqlite:" + file;
            Class.forName("org.sqlite.JDBC");
        } else {
            throw new IllegalArgumentException("不支持的目标数据库类型: " + type);
        }
        return DriverManager.getConnection(url, user, pass);
    }

    // ==================== 类型映射 ====================

    private String mapType(String target, int jdbcType, int size, int scale) {
        if ("postgres".equals(target)) {
            return switch (jdbcType) {
                case Types.TINYINT, Types.SMALLINT -> "SMALLINT";
                case Types.INTEGER -> "INTEGER";
                case Types.BIGINT -> "BIGINT";
                case Types.BOOLEAN, Types.BIT -> "BOOLEAN";
                case Types.FLOAT, Types.REAL -> "REAL";
                case Types.DOUBLE -> "DOUBLE PRECISION";
                case Types.DECIMAL, Types.NUMERIC -> {
                    int precision = size > 0 ? Math.min(size, 65) : 38;
                    int scaleVal = scale >= 0 ? Math.min(scale, precision) : 4;
                    yield "NUMERIC(" + precision + "," + scaleVal + ")";
                }
                case Types.VARCHAR, Types.NVARCHAR ->
                        size > 0 && size <= 10485760 ? "VARCHAR(" + Math.max(1, size) + ")" : "TEXT";
                case Types.CHAR, Types.NCHAR -> "CHAR(" + Math.max(1, size) + ")";
                case Types.LONGVARCHAR, Types.CLOB, Types.NCLOB -> "TEXT";
                case Types.DATE -> "DATE";
                case Types.TIME -> "TIME";
                case Types.TIMESTAMP -> "TIMESTAMP";
                case Types.BLOB, Types.LONGVARBINARY, Types.VARBINARY, Types.BINARY -> "BYTEA";
                default -> "TEXT";
            };
        }
        if ("mysql".equals(target)) {
            return switch (jdbcType) {
                case Types.TINYINT, Types.SMALLINT -> "SMALLINT";
                case Types.INTEGER -> "INT";
                case Types.BIGINT -> "BIGINT";
                case Types.BOOLEAN, Types.BIT -> "TINYINT(1)";
                case Types.FLOAT, Types.REAL -> "FLOAT";
                case Types.DOUBLE -> "DOUBLE";
                // M4 修复：保留精度与标度（原固定 DECIMAL(20,4) 会丢失精度/标度）
                case Types.DECIMAL, Types.NUMERIC -> {
                    int precision = size > 0 ? Math.min(size, 65) : 38;
                    int scaleVal = scale >= 0 ? Math.min(scale, precision) : 4;
                    yield "DECIMAL(" + precision + "," + scaleVal + ")";
                }
                // M4 修复：超长 VARCHAR 改用 LONGTEXT，避免 VARCHAR(255) 截断数据
                case Types.VARCHAR, Types.NVARCHAR ->
                        size > 0 && size <= 16000 ? "VARCHAR(" + size + ")" : "LONGTEXT";
                case Types.CHAR, Types.NCHAR -> "CHAR(" + Math.max(1, size) + ")";
                case Types.LONGVARCHAR, Types.CLOB, Types.NCLOB -> "LONGTEXT";
                case Types.DATE -> "DATE";
                case Types.TIME -> "TIME";
                // 注：TIMESTAMP 映射为 DATETIME 会丢失时区语义；此处保留 DATETIME 以保证日期范围（避开 MySQL TIMESTAMP 2038 上限）
                case Types.TIMESTAMP -> "DATETIME";
                case Types.BLOB, Types.LONGVARBINARY, Types.VARBINARY, Types.BINARY -> "LONGBLOB";
                default -> "LONGTEXT";
            };
        }
        // sqlite
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
                    Types.BOOLEAN, Types.BIT -> "INTEGER";
            case Types.FLOAT, Types.REAL, Types.DOUBLE, Types.DECIMAL, Types.NUMERIC -> "REAL";
            case Types.BLOB, Types.LONGVARBINARY, Types.VARBINARY, Types.BINARY -> "BLOB";
            default -> "TEXT";
        };
    }

    private boolean isTemporal(int jdbcType) {
        return jdbcType == Types.DATE || jdbcType == Types.TIME || jdbcType == Types.TIMESTAMP;
    }

    private boolean isAutoIncrement(TableDef t, String colName) {
        for (ColumnDef c : t.columns) {
            if (c.name.equalsIgnoreCase(colName)) return c.autoIncrement;
        }
        return false;
    }

    private boolean isSameColumns(List<String> a, List<String> b) {
        if (a.size() != b.size()) return false;
        Set<String> as = new LinkedHashSet<>(a);
        for (String s : as) if (!b.contains(s)) return false;
        return true;
    }

    private String q(String target, String name) {
        if ("mysql".equals(target)) return "`" + name + "`";
        return "\"" + name + "\"";
    }

    private String detectType(String url) {
        if (url == null) return "unknown";
        String l = url.toLowerCase();
        if (l.contains("sqlite")) return "sqlite";
        if (l.contains("postgres")) return "postgres";
        if (l.contains("mysql") || l.contains("mariadb")) return "mysql";
        if (l.contains("h2")) return "h2";
        return "unknown";
    }

    private List<String> listTables(Connection con) throws SQLException {
        List<String> tables = new ArrayList<>();
        DatabaseMetaData md = con.getMetaData();
        String dialect = detectType(md.getURL());
        String cat = null, schema = null;
        try { cat = con.getCatalog(); } catch (Exception ignored) { }
        try { schema = con.getSchema(); } catch (Exception ignored) { }
        try (ResultSet rs = md.getTables(null, null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                if ("mysql".equals(dialect) && cat != null && rs.getString("TABLE_CAT") != null
                        && !cat.equals(rs.getString("TABLE_CAT"))) continue;
                String schem = rs.getString("TABLE_SCHEM");
                if ("postgres".equals(dialect) && schem != null) {
                    if (schema != null && !schem.equalsIgnoreCase(schema)) continue;
                    if (schem.equalsIgnoreCase("pg_catalog") || schem.equalsIgnoreCase("information_schema")) continue;
                }
                tables.add(rs.getString("TABLE_NAME"));
            }
        }
        return tables;
    }

    private String sqlLiteral(Object v) {
        if (v == null) return "NULL";
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        return "'" + String.valueOf(v).replace("'", "''") + "'";
    }

    private String str(Object v, String def) {
        return v != null && !String.valueOf(v).isBlank() ? String.valueOf(v) : def;
    }

    // ==================== 内部数据结构 ====================

    private static class TableDef {
        String name;
        List<ColumnDef> columns = new ArrayList<>();
        List<String> primaryKeys = new ArrayList<>();
        List<IndexDef> indexes = new ArrayList<>();
        TableDef(String name) { this.name = name; }
    }

    private static class ColumnDef {
        String name;
        int jdbcType;
        String typeName;
        int size;
        int scale;
        boolean nullable;
        boolean autoIncrement;
    }

    private static class IndexDef {
        String name;
        boolean unique;
        List<String> columns = new ArrayList<>();
    }

    private static class MigrationTask {
        String id;
        String status = "running"; // running / completed / failed
        String step = "准备中";
        String message = "";
        int progress = 0;
        int totalTables = 0;
        long rowsDone = 0;
        long rowsTotal = 0;
        List<String> logs = Collections.synchronizedList(new ArrayList<>());
        final long startAt = System.currentTimeMillis();

        MigrationTask(String id) { this.id = id; }

        synchronized void step(String s, int p) {
            this.step = s;
            this.progress = Math.max(this.progress, p);
        }
        /** 行级进度：迁移前统计总行数，迁移中逐表累加，细化 20-85 区间的进度反馈 */
        synchronized void setRowsTotal(long t) { this.rowsTotal = t; }
        synchronized void addRows(long c) {
            this.rowsDone += c;
            if (this.rowsTotal > 0) {
                this.progress = 20 + (int) (65.0 * this.rowsDone / this.rowsTotal);
            }
        }
        synchronized void log(String msg) {
            logs.add("[" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "] " + msg);
            log.info("[migration:{}] {}", id, msg);
        }
        synchronized void complete(String msg) {
            this.status = "completed";
            this.progress = 100;
            this.step = "完成";
            this.message = msg;
        }
        synchronized void fail(String msg) {
            this.status = "failed";
            this.step = "失败";
            this.message = msg;
        }

        synchronized Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("taskId", id);
            m.put("status", status);
            m.put("step", step);
            m.put("progress", progress);
            m.put("totalTables", totalTables);
            m.put("rowsDone", rowsDone);
            m.put("rowsTotal", rowsTotal);
            m.put("message", message);
            m.put("elapsedMs", System.currentTimeMillis() - startAt);
            m.put("logs", new ArrayList<>(logs));
            return m;
        }
    }
}
