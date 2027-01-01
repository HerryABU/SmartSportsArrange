# 🗄 数据库设计

> 25 张表的字段、关系、唯一约束与启动迁移说明。SQLite / MySQL / MariaDB / PostgreSQL / H2 共用同一套结构；运行时可通过「数据库迁移」在线切换。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md) · [图表集](DIAGRAMS.md)

---

## 1. 实体关系总览

```mermaid
erDiagram
    SPORTS_MEET ||--o{ CLASS_INFO : "meet_id"
    SPORTS_MEET ||--o{ ATHLETE : "meet_id"
    SPORTS_MEET ||--o{ REGISTRATION : "meet_id"
    SPORTS_MEET ||--o{ ARRANGEMENT : "meet_id"
    SPORTS_MEET ||--o{ RESULT : "meet_id"
    SPORTS_MEET ||--o{ EVENT_SCHEDULE : "meet_id"
    SPORTS_MEET ||--o{ EVENT_REFEREE : "meet_id"
    SPORTS_MEET ||--o{ PARADE_SCORE : "meet_id"
    SPORTS_MEET ||--o{ NOTIFICATION : "meet_id"
    SPORTS_MEET ||--o{ REFEREE : "meet_id"
    SPORTS_MEET ||--o{ ADMIN_TIME_PROTECTION : "meet_id"
    SPORTS_MEET ||--o{ ORDER_BOOK_SECTION : "meet_id"
    SPORTS_MEET ||--o{ ORDER_BOOK_ENTRY : "meet_id"
    SPORTS_MEET ||--o{ ARRANGEMENT_RESERVATION : "meet_id"
    SPORTS_MEET ||--o{ CUSTOM_PROJECT : "meet_id"

    SYS_USER ||--o{ CLASS_INFO : "teacher_user_id"
    SYS_USER ||--o{ REFEREE : "user_id"
    SYS_USER ||--o{ NOTIFICATION : "recipient_user_id"
    SYS_USER ||--o{ LOGIN_LOG : "user_id"
    SYS_USER ||--o{ OPERATION_LOG : "user_id"

    CLASS_INFO ||--o{ ATHLETE : "class_info_id"
    ATHLETE ||--o{ REGISTRATION : "athlete_id"
    EVENT ||--o{ REGISTRATION : "event_id"
    ATHLETE ||--o{ ARRANGEMENT : "athlete_id"
    EVENT ||--o{ ARRANGEMENT : "event_id"
    ATHLETE ||--o{ RESULT : "athlete_id"
    EVENT ||--o{ RESULT : "event_id"
    EVENT ||--o{ EVENT_SCHEDULE : "event_id"
    EVENT ||--o{ EVENT_REFEREE : "event_id"
    VENUE ||--o{ EVENT_SCHEDULE : "venue_id"
    ORDER_BOOK_SECTION ||--o{ ORDER_BOOK_ENTRY : "section_id"

    SPORTS_MEET {
        long id PK
        int edition "届次"
        string season "季节"
        int year "年份"
        string name
        boolean active "是否当前届"
        date start_date
        date end_date
    }
    CLASS_INFO {
        long id PK
        long meet_id FK
        string name "届内唯一"
        string code "届内唯一"
        string grade
        long teacher_user_id FK
    }
    ATHLETE {
        long id PK
        long meet_id FK
        string name
        string gender
        string number "届内唯一"
        string student_id "届内唯一"
        string id_card "届内唯一"
        long class_info_id FK
    }
    EVENT {
        long id PK
        string name
        string code "全局唯一"
        boolean track "径赛/田赛"
        int lane_count
        int max_per_heat
        int concurrency
    }
    REGISTRATION {
        long id PK
        long meet_id FK
        long athlete_id FK
        long event_id FK
        string status "pending/approved/rejected/withdrawn"
    }
    ARRANGEMENT {
        long id PK
        long meet_id FK
        long event_id FK
        long athlete_id FK
        int heat
        int lane
        string round
        boolean is_manual
    }
    RESULT {
        long id PK
        long meet_id FK
        long event_id FK
        long athlete_id FK
        string round
        double time_seconds
        int total_rank
        double score
        boolean is_record
    }
    EVENT_SCHEDULE {
        long id PK
        long meet_id FK
        long event_id FK
        int day
        string time_slot
        long venue_id FK
    }
```

> 更多业务流程图、时序图、甘特图、分支图、思维导图等见 [DIAGRAMS.md](DIAGRAMS.md)。

---

## 2. 表清单（29 张）

### 2.1 用户与权限

| 表 | 说明 | 主要字段 |
|----|------|----------|
| `sys_user` | 用户 / 账号 / 角色（BCrypt 加密） | `username`（全局唯一）、`password`、`role`（SUPER_ADMIN / REGION_ADMIN / UNIT_ADMIN / TEACHER / CLASS_TEACHER / STUDENT / REFEREE）、`org_id`、`org_code`、`region_code`（组织代码）、`unit_code`（单位代码）、`name`、`phone`、`avatar`、`last_login`、`status`、软删 `deleted_at` |
| `login_log` | 登录日志与令牌吊销记录 | `user_id`、`username`、`role`、`status`、`ip`、`user_agent`、`browser`、`os`、`device`、`device_fingerprint`、`risk_level`、`is_abnormal`、`anomaly_reason`、`jti`、`revoked`、`logged_out_at` |
| `operation_log` | 操作日志（`/api/system/logs`） | `user_id`、`username`、`operation`、`module`、`target`、`request_url`、`request_method`、`request_params`、`response_status`、`ip_address`、`duration`、`error_msg` |
| `audit_log` | 业务审计留痕 | `action`、`target_type`、`target_id`、`detail`、`operator` |

### 2.2 届 / 运动会

| 表 | 说明 | 主要字段 |
|----|------|----------|
| `sports_meet` | 届 / 运动会（数据库一等公民） | `edition`、`season`、`year`、`name`、`location`、`active`（当前届）、`startDate`、`endDate`、`region_code`（组织代码）、`unit_code`（单位代码）、`league_enabled`、`league_name`、`remark` |
| `system_config` | 系统配置（JSON 值） | `config_key`（全局唯一）、`config_value`、`config_type`、`description` |
| `notification` | 站内信通知 | `meet_id`、`recipient_user_id`、`recipient_role`、`title`、`content`、`type`、`isRead` |
| `admin_time_protection` | 行政时间保护（规避时间） | `meet_id`、`target_type`（GLOBAL / TEACHER / REFEREE）、`target_id`、`target_name`、`day`、`start_time`、`end_time`、`reason`、`enabled` |

### 2.3 基础数据

| 表 | 说明 | 主要字段 |
|----|------|----------|
| `class_info` | 班级 | `meet_id`、`name`、`code`、`grade`、`grade_order`、`class_order`、`teacher_name`、`teacher_user_id`（班主任 user_id）、`phone`、`student_count`、`is_participating`、`remark`、软删 `deleted_at` |
| `athlete` | 运动员 | `meet_id`、`name`、`gender`、`grade`、`class_info`、`class_name_input`、`number`、`student_id`、`id_card`、`enroll_year`、`graduate_year`、`graduated`、`birth_date`、`emergency_contact`、`emergency_phone`、`health_status`、`photo`、`status`、`remark`；`currentGrade` / `yearCode` / `checkNo` 为按当前届实时推算的瞬态展示字段（不落库） |
| `venue` | 场地（编排并行上限来源） | `code`（全局唯一）、`name`、`type`（track / field / pool / other）、`parallel_max`（1 = 串行，n = 并行）、`capacity`、`sort_order`、`enabled` |
| `event` | 比赛项目 | `name`、`code`（全局唯一）、`category`、`distance_type`、`track`、`lane_count`、`default_lanes`、`max_per_heat`、`group_size`、`concurrency`、`per_batch_minutes`、`max_duration_minutes`、`interval_minutes`、`bundle_group`、`referees_per_group`、`default_venue`、`default_venue_code`、`gender_limit`、`grade_group`、`team`、`team_members`、`need_heats`、`draw_lots`、`schedule_mode`、`advance_count`、`advance_percent`、`approved_count`、`reported_headcount`、`max_participants`、`max_per_class`、`rank_order`、`scoring_type`、`scoring_rules`（JSON）、`record`、`sort_order`、`is_enabled`、`registration_start` / `registration_end`、软删 `deleted_at` |
| `custom_project` | 自定义项目（入场式 / 队列等非竞赛项目） | `meet_id`、`code`、`name`、`type`、`sort_order`、`count_in_total`、软删 `deleted_at` |
| `event_template_preset` | 项目模板预设 | `name`、`note`、`templates_json`、`sort_order`、`builtin`、软删 `deleted_at` |
| `schedule_order_preset` | 赛程项目顺序预设 | `name`、`note`、`snapshot_json`、`sort_order`、软删 `deleted_at` |
| `referee` | 裁判花名册 | `meet_id`、`name`、`phone`、`specialties`（JSON 数组）、`status`、`user_id`（关联登录账号，空 = 未开通）、软删 `deleted_at` |

### 2.4 报名 / 编排 / 成绩

| 表 | 说明 | 主要字段 |
|----|------|----------|
| `registration` | 报名记录 | `meet`、`athlete`、`event`、`status`（pending / approved / rejected / withdrawn）、`team`、`team_no`、`team_name`、`team_tag`、`source`（online / offline）、`registered_by`、`registration_time`、`audit_time`、`auditor_id`、`audit_remark`、`remark` |
| `arrangement` | 分组分道编排结果 | `meet_id`、`event`、`athlete`、`grade`、`gender`、`heat`、`lane`、`position`、`round`、`qualified`、`prelim_rank`、`prelim_time`、`prelim_time_seconds`、`team_no`、`version`、`is_manual`、`remark` |
| `arrangement_reservation` | 预留模拟空位（组次级占位） | `meet_id`、`event`、`grade`、`gender`、`round`、`heat`、`lane`、`scheduled_time`、`kind`、`note` |
| `event_referee` | 组次裁判分配 | `meet_id`、`event`、`grade`、`gender`、`round`、`heat`、`referee_ids`、`referee_names` |
| `event_schedule` | 赛程（天 × 时段 × 场地） | `meet_id`、`event`、`day`、`schedule_date`、`grade`、`time_slot`、`start_time`、`end_time`、`venue`、`duration_minutes`、`round`、`sort_order`、`remark` |
| `result` | 成绩 | `meet`、`event`、`athlete`、`round`、`heat`、`lane`、`raw_time`、`time_seconds`、`heat_rank`、`total_rank`、`score`、`is_record`、`wind_speed`、`status`、`entered_by`、`entered_at`、`reviewed_by`、`reviewed_at`、`remark` |
| `parade_score` | 入场式评分（独立计分） | `meet`、`class_info`、`className`、`grade`、`project_code`、`project_name`、`type`、`score`、`rank`、`remark`、软删 `deleted_at` |
| `order_book_section` | 秩序册目录节点 | `meet`、`parent_id`、`title`、`kind`、`level`、`sort_order`、`enabled`、软删 `deleted_at` |
| `order_book_entry` | 秩序册章节细则 | `meet_id`、`section`、`title`、`kind`、`source_key`、`content_type`、`content`、`sort_order`、`enabled`、软删 `deleted_at` |

---

### 2.5 SaaS 三级租户（可选开启）

仅 `sports.saas.enabled=true` 时写入；单机构模式不落任何 SaaS 数据。

| 表 | 说明 | 主要字段 |
|----|------|----------|
| `saas_organization` | 服务器 / 地区 / 单位三级组织 | `code`（全局唯一）、`name`、`level`（SERVER/REGION/UNIT）、`parent_id`、`parent_code`、`region_code`（组织代码）、`unit_code`（单位代码）、`league_enabled`、`league_meet_id`、`status`（PENDING/ACTIVE/REJECTED）、`contact`、`remark`、软删 `deleted_at` |
| `saas_export_request` | 地区导出申请、审核与产物 | `organization_id`、`format`（SQLITE/MYSQL）、`status`（PENDING/APPROVED/REJECTED/GENERATING/READY/EXPIRED/FAILED）、`archive_path`、`archive_name`、`log_manifest`、`expires_at`、`reviewed_by` |
| `saas_onboarding_request` | 地区入驻上传压缩包扫描与审核 | `organization_code`、`original_name`、`staging_path`、`archive_path`、`status`（PENDING/APPROVED/REJECTED/ARCHIVED）、`scan_summary`、`reject_reason`、`reviewed_by` |
| `saas_async_task` | SaaS 异步任务状态跟踪 | `task_type`（EXPORT_GENERATE / ONBOARDING_SCAN）、`ref_id`、`organization_code`、`status`（PENDING/RUNNING/SUCCESS/FAILED）、`progress`、`message`、`result_path`、`created_by`、`started_at`、`finished_at` |

**组织代码 / 单位代码口径**（`region_code` / `unit_code` 显式落库于 `saas_organization`、`sys_user`、`sports_meet`）：

- `REGION` 行：`region_code = code`、`unit_code = NULL`；
- `UNIT` 行：`region_code = 所属上级地区 code`（无上级时为空）、`unit_code = code`；
- `SERVER` 行：两列均为空；
- 用户与届在组织申请 / 创建 / 联赛启办时按上述口径写入，启动期 `SaasColumnMigration` 幂等补列并回填历史数据。

---

## 3. 届内唯一约束

所有业务唯一约束都带 `meet_id`（届内唯一），使顺延复制到新届时同一批运动员 / 班级 / 报名 / 成绩 / 编排可在新届各存一份：

| 表 | 唯一约束（规范名） | 列 |
|----|------------------|----|
| `athlete` | `ux_athlete_meet_number` / `ux_athlete_meet_student_id` / `ux_athlete_meet_id_card` | (`meet_id`, `number` / `student_id` / `id_card`) |
| `class_info` | `ux_class_meet_name` / `ux_class_meet_code` | (`meet_id`, `name` / `code`) |
| `registration` | `ux_registration_athlete_event_meet` | (`meet_id`, `athlete_id`, `event_id`) |
| `result` | `ux_result_event_athlete_round_meet` | (`meet_id`, `event_id`, `athlete_id`, `round`) |
| `arrangement` | `ux_arrangement_event_athlete_round_meet` | (`meet_id`, `event_id`, `athlete_id`, `round`) |

`event.code`、`venue.code`、`sys_user.username`、`system_config.config_key` 属全校主数据，保持全局唯一，不随届变化。

**届隔离机制**

- 业务表均有 `meet_id`；写入时由 `MeetEntityListener`（`@PrePersist`）自动补当前届，查询层用 `MeetScopeService.currentMeetId()` 限定。
- 新建届时勾选「顺延复制」由 `MeetDataCloneService` 复制上届班级 / 运动员 / 报名 / 编排，并重映射 `class_info_id` 等外键。
- 切换当前届只改 `sports_meet.active`，不改任何业务行。

---

## 4. 启动期自动迁移（无需手工 SQL）

```mermaid
flowchart TB
    A["应用启动"] --> B["Hibernate ddl-auto: update<br/>按实体建表 / 补列"]
    B --> S["SaasColumnMigration @Order(10)<br/>补 region_code / unit_code / league_enabled 等列<br/>回填历史组织与用户代码"]
    S --> C{"数据库类型"}
    C -- SQLite --> D["MeetIsolationMigration<br/>补 meet_id 列并回填 / 重建表剥离列级 UNIQUE"]
    C -- 任意 --> E["SqliteConstraintInitializer<br/>SQLite 专属唯一索引落地"]
    D --> F["UniqueConstraintMigration<br/>幂等删除旧单列唯一与旧复合唯一<br/>补齐 ux_* 届内复合唯一"]
    E --> F
    F --> G["MeetBackfillInitializer<br/>历史行回填 meet_id"]
    G --> H["应用就绪"]
```

| 组件 | 作用域 | 职责 |
|------|--------|------|
| `SaasColumnMigration` | 全部 | 启动期按 catalog/schema 定位表，幂等补 `region_code` / `unit_code` / `league_enabled` / `league_meet_id` / `league_name` 列并回填历史组织、用户代码；SQLite 用 `DEFAULT 0` 规避 `FALSE` 字面量限制 |
| `SqliteForeignKeyMigrator` | SQLite | 初始化期补建外键（SQLite 加列 / 建表限制） |
| `SqliteConstraintInitializer` | SQLite | 以 `ux_*` 规范名创建唯一索引（SQLite 无法用 `@UniqueConstraint` 落地） |
| `MeetIsolationMigration` | SQLite | 历史库补 `meet_id` 列并回填、重建表剥离列级 UNIQUE、建复合唯一索引与届索引 |
| `UniqueConstraintMigration` | SQLite / MySQL / PostgreSQL / H2 | 读取各表唯一约束与唯一索引，幂等删除旧单列唯一 / 不含 `meet_id` 的旧复合唯一，补齐届内复合唯一；MySQL 删除被外键依赖的旧唯一前补普通索引；不动无关全局唯一 |
| `MeetBackfillInitializer` | 全部 | 为缺少 `meet_id` 的历史数据回填默认届 |

新建库由 Hibernate `ddl-auto: update` 按实体 `@UniqueConstraint` 建约束；SQLite 由 `SqliteConstraintInitializer` 用同名唯一索引落地。

---

## 5. 多数据库支持与在线迁移

| 数据库 | 启用方式 | 说明 |
|--------|----------|------|
| SQLite（默认） | 无需配置 | 文件位于 `data/`，零配置；WAL + `busy_timeout=15000` + 连接池 8 |
| MySQL（8.x） | `--spring.profiles.active=mysql` + `MYSQL_URL` / `MYSQL_USER` / `MYSQL_PASS` | 驱动 `mysql-connector-j`；URL 需 `characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci` |
| MariaDB（11.x） | `--spring.profiles.active=mariadb` + `MYSQL_URL` / `MYSQL_USER` / `MYSQL_PASS` | 官方 `mariadb-java-client` 驱动与 `MariaDBDialect`；保留字列名与顺延复制按反引号引用 |
| PostgreSQL（16） | `--spring.profiles.active=postgres` + `POSTGRES_URL` / `POSTGRES_USER` / `POSTGRES_PASS` | 需先 `CREATE DATABASE`；URL 需 `stringtype=unspecified`（JSON 列以字符串绑定） |
| H2（开发可选） | `--spring.profiles.active=h2` | 文件库 `./data/sports_meet` |

**「数据库迁移」向导**（设置 → 数据库迁移）：

- 目标类型支持 `mysql` / `mariadb` / `postgres` / `sqlite`；先 `POST /api/db-migration/test` 测试连接，再 `POST /api/db-migration/start` 异步迁移并轮询进度。
- 迁移流程：备份源库 → 按当前 catalog / schema 限定读取表、列、主键、索引 → 校验目标库无同名用户表 → 按目标方言建表（SQLite 声明类型还原、PostgreSQL `BIGSERIAL` / 序列校准）→ 分批写数据 → 重建索引（保留 `ux_` / `uk_` 规范名）→ 写连接配置提示重启切换。
- 迁移只读源库、只写目标库；失败时清理目标库残留并保留源库备份。

```mermaid
sequenceDiagram
    autonumber
    actor SA as 超级管理员
    participant SVC as DatabaseMigrationService
    participant SRC as 源库
    participant DST as 目标库
    SA->>SVC: POST /api/db-migration/test
    SVC->>DST: JDBC 测试连接
    SA->>SVC: POST /api/db-migration/start
    SVC->>SRC: 备份 + 读取元数据
    SVC->>DST: 检查同名表（存在则拒绝）
    SVC->>DST: 建表 / 写数据 / 建索引 / 校准序列
    SVC-->>SA: 进度与日志（/progress/{taskId}）
    SA->>SA: 重启应用切换连接
```

---

## 6. 软删除约定

部分表使用 `deleted_at` 软删除（`athlete`、`class_info`、`event`、`venue`、`custom_project`、`referee`、`parade_score`、`admin_time_protection`、`order_book_section`、`order_book_entry`、预设表等），查询由 `@SQLRestriction("deleted_at IS NULL")` 自动过滤：

- 恢复操作使用 `@Modifying nativeQuery` 将 `deleted_at` 置空；
- 需要连同已软删行展示时使用原生查询并在返回中附带 `deleted` 标记；
- 派生查询统计请写显式 JPQL（如 `s.meet.id` 或 `countByMeet_Id` 形态），避免启动期解析失败。
