# 🗄 数据库设计

> SQLite / MySQL / PostgreSQL / H2 兼容的表结构与实体关系；运行时可通过「数据库迁移」在线切换。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [AI 编排](AI.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

```
sys_user ──┐
           ├── class_info (teacher_user_id)
           │       │
           │       ├── athlete (class_info_id)
           │       │       │
           │       │       ├── registration (athlete_id + event_id, meet_id)
           │       │       ├── arrangement  (athlete_id + event_id)
           │       │       └── result       (athlete_id + event_id, meet_id)
           │       │
           │       └── event
           │
           ├── sports_meet  ──▶ result / registration / parade_score（经 meet_id 绑定届次）
           │
           └── system_config
```

| 表 | 说明 |
|----|------|
| `sys_user` | 用户/账号/角色，BCrypt 加密 |
| `class_info` | 班级，关联班主任 userId |
| `athlete` | 运动员，含学号、号码簿、班级关联、`enrollYear`/`graduateYear`（入/毕年份，拼接为 `20252028` 形式）、`graduated`（毕业标记）；`currentGrade`/`yearCode`/`checkNo` 为按当前届实时推算的瞬态展示字段（不落库） |
| `event` | 比赛项目，含预设模板 |
| `registration` | 报名记录，联合唯一约束；含 `meet_id`（绑定届次） |
| `arrangement` | 编排结果，支持版本回滚 |
| `result` | 成绩记录，多状态管理；含 `meet_id`（绑定届次） |
| `sports_meet` | **届 / 运动会**（数据库一等公民）：`edition`/`season`/`year`/`name`/`location`/`active`/`startDate`/`endDate`/`remark`；成绩 / 报名 / 入场式评分均经 `meet_id` 关联 |
| `parade_score` | 入场式评分，独立计分；含 `meet_id`（绑定届次） |
| `system_config` | 系统配置，JSON 存储 |
| `admin_time_protection` | 行政时间保护（规避时间）：`targetType`(GLOBAL/TEACHER/REFEREE) / `targetId` / `day` / `startTime` / `endTime` / `reason` / `enabled` |
| `notification` | 站内信通知：`recipientUserId` / `role` / `title` / `content` / `type` / `read`（已读标记），按接收人隔离 |
| `venue` | 场地（运动场馆 / 区域）：`code`（唯一编码）/ `name` / `type`(track/field/pool/other) / `parallelMax`（并发位数，1=串行）/ `capacity` / `sortOrder` / `enabled`；**编排并行上限的数据来源**，项目经 `defaultVenueCode` 绑定 |
| `custom_project` | 自定义项目区（入场式 / 队列等非竞赛展示项目，不进成绩排名）：`code` / `name` / `type` / `sortOrder` / `countInTotal` |
| `audit_log` | 操作审计日志：`action` / `actor` / `detail` / `createdAt`；编排自动 / 保存 / 清空、报名审核、成绩录入、裁判调整等关键写操作留痕 |
| `event_referee` | 裁判分配：`event×grade×gender×round×heat` 为键，记录每组次分配的裁判（姓名 / id）；道次表与秩序册的「裁判」列数据来源 |
| `arrangement_reservation` | 预留模拟空位：组次级占位（不含真实运动员），含预留时间 / 备注，并入对应组次展示 |

支持的数据库：**SQLite（默认，零配置）**、MySQL 8.0（生产）、PostgreSQL 16（生产，`--spring.profiles.active=postgres`）、H2（开发可选）。运行时可通过「数据库迁移」在 SQLite ↔ MySQL ↔ PostgreSQL 间在线切换。

## 届内唯一约束与自动迁移

所有业务唯一约束都带 `meet_id`（届内唯一），使顺延复制到新届时同一批运动员 / 班级 / 报名 / 成绩 / 编排可在新届各存一份：

| 表 | 唯一约束（规范名） | 列 |
|----|------------------|----|
| `athlete` | `ux_athlete_meet_number` / `ux_athlete_meet_student_id` / `ux_athlete_meet_id_card` | (`meet_id`, `number` / `student_id` / `id_card`) |
| `class_info` | `ux_class_meet_name` / `ux_class_meet_code` | (`meet_id`, `name` / `code`) |
| `registration` | `ux_registration_athlete_event_meet` | (`meet_id`, `athlete_id`, `event_id`) |
| `result` | `ux_result_event_athlete_round_meet` | (`meet_id`, `event_id`, `athlete_id`, `round`) |
| `arrangement` | `ux_arrangement_event_athlete_round_meet` | (`meet_id`, `event_id`, `athlete_id`, `round`) |

`event.code`、`venue.code`、`sys_user.username`、`system_config.config_key` 属全校主数据，保持全局唯一，不随届变化。

**启动期自动迁移（无需手工 SQL）**：

- `MeetIsolationMigration`（`@Order(38)`，SQLite）：历史库补 `meet_id` 列并回填、重建表剥离列级 UNIQUE、建复合唯一索引与届索引。
- `UniqueConstraintMigration`（`@Order(39)`，SQLite / MySQL / PostgreSQL / H2 通用）：读取各表唯一约束/唯一索引，幂等删除旧「单列唯一 / 不含 meet_id 的旧复合唯一」，补齐上表的届内复合唯一；MySQL 删除被外键依赖的旧唯一前先补普通索引；不改动无关全局唯一。
- 新建库由 Hibernate `ddl-auto: update` 按实体 `@UniqueConstraint` 建约束；SQLite 由 `SqliteConstraintInitializer` 用同名唯一索引落地。
- 「数据库迁移」向导（设置 → 数据库迁移）在 SQLite / MySQL / PostgreSQL 之间复制表结构、数据与索引（唯一索引保留 `ux_` 规范名），迁移完成后重启切换连接即可。
