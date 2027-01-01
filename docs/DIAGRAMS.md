# 📊 图表集（Mermaid）

> 用 Mermaid 描述系统的主业务流程、核心编排算法抽象、数据库结构、接口时序与工程协作模型。所有图均为标准 `mermaid` 代码块，GitHub / GitLab / VS Code / Typora 直接渲染。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [AI 编排](AI.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

## 图表索引

| # | 图型 | 图名 | 回答什么问题 |
|---|------|------|--------------|
| 1 | `flowchart` | 主业务全景流程图 | 一场运动会从建站到报表要经过哪些环节、谁来做、数据落到哪 |
| 2 | `flowchart` | 核心编排算法抽象图 | 编排引擎分几档、输入输出是什么、诊断反馈怎么闭环 |
| 3 | `flowchart` | 赛程求解内部组件图 | 调度核心类如何串起来（对应源码包结构） |
| 4 | `sequenceDiagram` | 运动会主业务时序图 | 各角色与后端接口的调用先后关系 |
| 5 | `erDiagram` | 数据库 ER 图 | 表之间怎么关联、届次如何隔离 |
| 6 | `sequenceDiagram` | 数据库热迁移时序图 | 在线切换 SQLite / MySQL / PostgreSQL 做了什么 |
| 7 | `stateDiagram-v2` | 报名状态机 | 一条报名记录有哪些状态与合法迁移 |
| 8 | `stateDiagram-v2` | 赛程编排状态机 | 一次赛程从草稿到锁定、回滚的迁移路径 |
| 9 | `classDiagram` | 编排与调度核心类图 | 关键类职责与依赖方向 |
| 10 | `gantt` | 校运会筹备与执行甘特图 | 各阶段工作的时间排布 |
| 11 | `gitGraph` | 分支与发布模型 | 分支策略、合并与 tag 节点 |
| 12 | `journey` | 班主任报名用户旅程图 | 班主任在报名环节的步骤与体验 |
| 13 | `quadrantChart` | 编排档位象限图 | 四档编排的耗时与解质量定位 |
| 14 | `timeline` | 数据生命周期时间线 | 一届运动会各阶段系统里发生什么 |
| 15 | `mindmap` | 系统功能地图 | 功能模块的层级全景 |
| 16 | `pie` | 接口域分布饼图 | 298 个端点在各业务域的占比 |
| 17 | `requirementDiagram` | 核心需求满足关系图 | 非功能需求与对应机制 |

---

## 1. 主业务全景流程图

```mermaid
flowchart TB
    classDef role fill:#eef2ff,stroke:#4f46e5,color:#1e1b4b
    classDef step fill:#ffffff,stroke:#64748b,color:#0f172a
    classDef data fill:#ecfdf5,stroke:#059669,color:#064e3b
    classDef guard fill:#fff7ed,stroke:#ea580c,color:#7c2d12

    subgraph S0["① 建站（SA）"]
        A1["启动脚本 / start.ps1"] --> A2["安装向导 /setup<br/>站点 + 数据库 + 管理员"]
    end

    subgraph S1["② 基础数据（SA / T / 班主任）"]
        B1["班级：批量创建 / Excel 导入"] --> B3["运动员：名单导入 / 花名册自动建号"]
        B2["项目：模板 / Excel（含别名表头）"] --> B4["场地 / 年级 / 号码簿规则 / 积分规则"]
    end

    subgraph S2["③ 报名（班主任 / 学生）"]
        C1["选择运动员与项目"] --> C2{"资格校验<br/>性别 / 限项 / 重复"}
        C2 -- 通过 --> C3["提交报名"]
        C2 -- 拒绝 --> C1
        C3 --> C4["审核：通过 / 拒绝 / 批量 / 全部通过"]
    end

    subgraph S3["④ 分组编排（T / SA）"]
        D1["选款型：class / snake / snakeSeed / ai / plan"] --> D2["自动分组 + 分道 + 裁判分配 + 预留空位"]
        D2 --> D3["自检 / 兼项冲突检测 / 手工微调 / 锁定"]
        D3 --> D4{"是否需重排？"}
        D4 -- 是 --> D2
        D4 -- 否 --> D5["回滚快照可恢复"]
    end

    subgraph S4["⑤ 赛程编排（T / SA）"]
        E1["配置：天 × 时段 × 场地 / 并发位 / 规避时间"] --> E2["预演 /api/schedule/plan（只读）"]
        E2 --> E3["自动调度 /api/schedule/auto"]
        E3 --> E4["校验 /api/schedule/verify → 保存 /api/schedule/save"]
        E4 --> E5["导出：道次表 / 秩序册 Excel / Word"]
    end

    subgraph S5["⑥ 赛中与赛后（T / 裁判 / 班主任 / 学生）"]
        F1["成绩录入 / 批量导入 / 预赛成绩"] --> F2["晋级计算（名额 / 百分比 / 人数）"]
        F2 --> F3["排名计算 / 破纪录判定 / 团体总分"]
        F3 --> F4["成绩册 / 统计报表 / 跨届进步榜"]
    end

    subgraph ISO["届次隔离（贯穿全流程）"]
        M1["当前届 meet_id"] --> M2["新建届时可顺延复制<br/>班级 / 运动员 / 报名 / 编排"]
    end

    subgraph STORE["数据与运维（SA）"]
        DB1["SQLite / MySQL / PostgreSQL"] --> DB2["备份 / 恢复"]
        DB3["在线热迁移向导"] --> DB1
        DB4["GitHub Release 自动更新"] --> DB5["检查 / 下载 / 安装重启"]
    end

    A2 --> B1
    A2 --> B2
    B3 --> C1
    B4 --> C1
    C4 --> D1
    D2 --> E1
    E4 --> F1
    F4 --> DB1
    M1 -. 所有业务表带 meet_id .-> S1
    M1 -.-> S2
    M1 -.-> S3
    M1 -.-> S4
    M1 -.-> S5

    class A1,A2,B1,B2,B3,B4,C1,C3,C4,D1,D2,D3,D5,E1,E2,E3,E4,E5,F1,F2,F3,F4,M1,M2,DB1,DB2,DB3,DB4,DB5 step
    class C2,D4 guard
    class M1 data
```

**读图要点**

- 左侧是**人的操作链**（建站 → 建档 → 报名 → 编排 → 赛程 → 成绩），右侧是**数据与运维支撑**。
- 所有业务数据都带 `meet_id`（当前届由 `MeetScopeService.currentMeetId()` 确定），切换届次只改当前届，不改数据。
- 分组编排与赛程编排是**两段独立链路**：前者解决「这个项目谁和谁一组、第几道」，后者解决「哪个组次放到哪一天哪个时段哪个场地」。

---

## 2. 核心编排算法抽象图

```mermaid
flowchart TB
    classDef input fill:#eff6ff,stroke:#2563eb,color:#1e3a8a
    classDef tier fill:#faf5ff,stroke:#7c3aed,color:#3b0764
    classDef common fill:#ecfdf5,stroke:#059669,color:#064e3b
    classDef diag fill:#fff7ed,stroke:#ea580c,color:#7c2d12
    classDef store fill:#f8fafc,stroke:#475569,color:#0f172a

    subgraph IN["输入（只读加载）"]
        I1["运动员 / 班级 / 报名"]
        I2["项目属性：径赛/田赛、道数、组人数、批次"]
        I3["场地与并发位 trackSlots"]
        I4["约束配置：天×时段、规避时间、兼项、裁判数量"]
    end

    subgraph PREP["问题建模"]
        P1["可解性检查<br/>容量 / 最少天数 / 冲突图团 / 超大单元"]
        P2["单元拆分：大项目拆批 + 兼项标记<br/>字典序目标：未排组次 → 未排人次 → 兼项重叠"]
        P3["生成求解实例 SchedulePlan / ScheduleUnit"]
    end

    subgraph TIER["求解档位（可切换，向下兼容）"]
        T1["L1 规则<br/>确定性规则引擎，毫秒级"]
        T2["L2 贪心<br/>多起点构造放置 + 字典序择优"]
        T3["L3 优化链<br/>Timefold 约束求解<br/>+ GA / LNS / MNSA / ALNS / Fix-and-Optimize<br/>+ 算法组合选择"]
        T4["L4 AI<br/>L3 + ONNX 本地推理<br/>算法选择器 / 冲突簇 GNN / 推理时自对抗 / 道次顾问"]
        T1 --> T2 --> T3 --> T4
    end

    subgraph COST["统一代价口径 PlanCost"]
        W1["未排 1000 / 项"]
        W2["兼项撞 500 / 次"]
        W3["超占 500 × 分钟"]
        W4["道次撞 50 / 次"]
        W5["碎块 10 / 块"]
        W6["工期超限 20 / 天"]
    end

    subgraph DOWN["公共下游（各档位复用同一实现）"]
        O1["分道 assignLanes + 道次微调<br/>SlotSplit / HeatStagger"]
        O2["裁判分配（按组次裁判数量）"]
        O3["自检 ScheduleVerifier<br/>硬约束违例清单"]
        O4["落库 event_schedule / event_referee"]
        O5["导出：赛程表 / 道次表 / 秩序册"]
    end

    subgraph FEED["诊断与反馈闭环"]
        D1["/api/schedule/plan 预演<br/>加权代价分解 + 排不下清单"]
        D2["可行性建议：加天数 / 加并发 / 取消报名"]
        D3["/api/schedule/auto/async 进度轮询"]
    end

    I1 --> PREP
    I2 --> PREP
    I3 --> PREP
    I4 --> PREP
    P1 --> P2 --> P3 --> TIER
    TIER --> COST
    COST --> DOWN
    DOWN --> D1
    D1 --> D2
    D2 -. 调整配置后重跑 .-> PREP
    D1 --> D3
    O4 --> STORE["数据库"]
```

**抽象层次说明**

| 层 | 职责 | 不做什么 |
|----|------|----------|
| 输入 | 一次性只读加载当前届数据与规则配置 | 不写库、不修改实体 |
| 问题建模 | 检查可解性、拆分大单元、生成统一求解实例 | 不关心用哪种算法 |
| 求解档位 | L1~L4 任选一档产出候选排布 | 不负责道次微调与落库 |
| 代价口径 | 所有档位用同一组权重比较优劣 | 不允许各档自定义权重 |
| 公共下游 | 分道、微调、裁判、自检、落库、导出 | 与档位无关，保证结果一致 |
| 诊断反馈 | 预演 / 异步进度 / 排不下建议 | 只读不落库 |

> 代价权重唯一来源：后端 `PlanCost` 与训练侧 `sports_ai/metrics.py::WEIGHTS` 保持一致。

---

## 3. 赛程求解内部组件图

```mermaid
flowchart LR
    classDef svc fill:#eef2ff,stroke:#4f46e5,color:#1e1b4b
    classDef comp fill:#f0fdf4,stroke:#16a34a,color:#14532d

    A["ScheduleService<br/>入口 / 事务边界"] --> B["AutoSchedulePreparer<br/>deriveTrackSlots 推导径赛场地数"]
    B --> C["AutoScheduleContext<br/>数据快照 + 并发池"]
    C --> D["ScheduleSolveComponent<br/>档位调度 + 组合选择"]
    D --> E1["RuleBasedScheduler<br/>L1 规则"]
    D --> E2["MultiStartPlacementRunner<br/>L2 多起点放置"]
    D --> E3["ScheduleOptimizer<br/>L3 Timefold + 精修链"]
    D --> E4["SuperMoeService / PrimaryMoeBridge<br/>L4 ONNX 推理"]
    E1 --> F["Placement 结果"]
    E2 --> F
    E3 --> F
    E4 --> F
    F --> G["ScheduleSelfCheckComponent<br/>自检"]
    G --> H["ScheduleBuildComponent<br/>组装实体"]
    H --> I["ScheduleQueryExportComponent<br/>查询 / 导出"]
    G --> J["ScheduleProgressTracker<br/>异步进度"]
    K["PredictivePlannerService<br/>/api/schedule/plan 只读预演"] --> D
    K --> L["ScheduleFeasibilityService<br/>可行性诊断"]
```

---

## 4. 运动会主业务时序图

```mermaid
sequenceDiagram
    autonumber
    actor SA as 超级管理员
    actor T as 体育老师
    actor CT as 班主任
    actor R as 裁判
    participant FE as 前端 Vue 3
    participant API as 后端 API
    participant DB as 数据库

    SA->>FE: 首次启动进入 /setup
    FE->>API: POST /api/setup/install
    API->>DB: 初始化表 / 写管理员
    SA->>FE: 批量建班 / 导入运动员
    FE->>API: POST /api/classes/batch、/api/excel/import-multi
    API->>DB: class_info / athlete（带 meet_id）
    T->>FE: 配置项目 / 场地 / 规则
    FE->>API: POST /api/events/batch、/api/system/meet-schedule
    API->>DB: event / venue / system_config
    CT->>FE: 为运动员报名
    FE->>API: POST /api/class-teacher/register
    API->>DB: registration（状态待审核）
    T->>FE: 审核报名
    FE->>API: PUT /api/registrations/batch-approve
    API->>DB: registration.status = APPROVED
    T->>FE: 自动分组编排
    FE->>API: POST /api/arrange/events/{eventId}
    API->>DB: arrangement / event_referee / arrangement_reservation
    API-->>FE: 组次、道次、裁判、自检结果
    T->>FE: 预演赛程
    FE->>API: POST /api/schedule/plan
    API-->>FE: 加权代价分解 + 排不下清单（不落库）
    T->>FE: 自动排赛程
    FE->>API: POST /api/schedule/auto/async
    API->>DB: event_schedule
    FE->>API: GET /api/schedule/progress/{taskId}
    API-->>FE: 阶段 + 百分比
    FE->>API: POST /api/schedule/save
    T->>FE: 生成秩序册
    FE->>API: GET /api/order-book/preview/docx
    API-->>FE: Word 文档
    R->>FE: 裁判登录查看执裁安排
    FE->>API: GET /api/referee/me
    API-->>R: 我的组次安排
    T->>FE: 录入 / 导入成绩
    FE->>API: POST /api/results 或 /api/excel/import/scores
    API->>DB: result / 排名计算
    FE->>API: GET /api/ranking/team-score
    API-->>FE: 团体总分 / 破纪录榜
```

---

## 5. 数据库 ER 图

```mermaid
erDiagram
    SPORTS_MEET ||--o{ CLASS_INFO : "meet_id"
    SPORTS_MEET ||--o{ ATHLETE : "meet_id"
    SPORTS_MEET ||--o{ REGISTRATION : "meet_id"
    SPORTS_MEET ||--o{ ARRANGEMENT : "meet_id"
    SPORTS_MEET ||--o{ RESULT : "meet_id"
    SPORTS_MEET ||--o{ EVENT_SCHEDULE : "meet_id"
    SPORTS_MEET ||--o{ PARADE_SCORE : "meet_id"

    SYS_USER ||--o{ CLASS_INFO : "teacher_user_id 班主任"
    SYS_USER ||--o{ REFEREE : "user_id 裁判账号"
    SYS_USER ||--o{ NOTIFICATION : "recipient_user_id"
    SYS_USER ||--o{ LOGIN_LOG : "user_id"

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
    ARRANGEMENT ||--o{ ARRANGEMENT_RESERVATION : "同组次预留空位"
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

> 完整 25 张表的字段说明见 [DATABASE.md](DATABASE.md)。

---

## 6. 数据库热迁移时序图

```mermaid
sequenceDiagram
    autonumber
    actor SA as 超级管理员
    participant UI as 设置页 · 数据库迁移
    participant SVC as DatabaseMigrationService
    participant SRC as 源库（如 SQLite）
    participant DST as 目标库（如 PostgreSQL）

    SA->>UI: 选择目标类型并填写连接
    UI->>SVC: POST /api/db-migration/test
    SVC->>DST: JDBC 连接测试
    SVC-->>UI: 连接结果
    SA->>UI: 开始迁移
    UI->>SVC: POST /api/db-migration/start
    SVC->>SRC: 备份源库（SQLite 复制 db / 其它记快照）
    SVC->>SRC: 读取表 / 列 / 主键 / 索引（按当前 catalog 或 schema 限定）
    SVC->>DST: 目标库同名表存在性校验
    alt 目标库已有同名表
        SVC-->>UI: 拒绝迁移，不写入任何数据
    else 目标库为空
        SVC->>DST: 按目标方言建表（类型映射 / 自增主键）
        SVC->>DST: 分批写数据（含时间列与布尔转换）
        SVC->>DST: 重建索引（保留 ux_ / uk_ 规范名）
        SVC->>DST: 校准自增序列与标识列
        SVC-->>UI: 进度与日志（轮询 /progress/{taskId}）
    end
    SA->>SA: 重启服务或应用连接配置
    Note over DST: 启动期自动迁移补届内复合唯一约束
```

---

## 7. 报名状态机

```mermaid
stateDiagram-v2
    state "pending 待审核" as PENDING
    state "approved 已通过" as APPROVED
    state "rejected 已拒绝" as REJECTED
    state "withdrawn 已撤回" as WITHDRAWN
    [*] --> PENDING: 班主任 / 学生报名（线上）
    [*] --> APPROVED: 线下导入（source = offline）
    PENDING --> APPROVED: 审核通过（单个 / 批量 / 全部通过）
    PENDING --> REJECTED: 审核拒绝
    APPROVED --> WITHDRAWN: 取消报名 / 冲突消解退报名
    PENDING --> WITHDRAWN: 撤回报名
    WITHDRAWN --> [*]: 重新报名时新建记录
    APPROVED --> [*]: 编排 / 生成名单
    REJECTED --> [*]: 归档
```

---

## 8. 赛程编排状态机

```mermaid
stateDiagram-v2
    [*] --> EMPTY: 未排赛程
    EMPTY --> PLANNED: /api/schedule/plan 只读预演
    PLANNED --> EMPTY: 仅诊断，不落库
    EMPTY --> AUTOSCHEDULED: /api/schedule/auto（异步）
    AUTOSCHEDULED --> VERIFIED: /api/schedule/verify 通过
    AUTOSCHEDULED --> AUTOSCHEDULED: 调整配置后重排
    VERIFIED --> SAVED: /api/schedule/save 落库
    SAVED --> MANUAL: 手工调整 / 冲突消解
    MANUAL --> VERIFIED: 再次校验
    SAVED --> EMPTY: DELETE /api/schedule 清空
    SAVED --> EXPORTED: 导出赛程 / 道次表 / 秩序册
    EXPORTED --> SAVED: 继续修改
```

---

## 9. 编排与调度核心类图

```mermaid
classDiagram
    direction LR

    class ArrangementService {
      +arrangeEvent(eventId, config)
      +preview(config)
      +rollback(eventId)
    }
    class ArrangementAllocator {
      +allocate(units, strategy)
    }
    class RuleInjectionScorer {
      +score(candidate)
    }
    class HeatStaggerService {
      +stagger(heats)
    }
    class ConflictService {
      +detectMultiEventConflicts()
    }

    class ScheduleService {
      +auto(request)
      +plan(request)
      +save()
      +verify()
    }
    class AutoSchedulePreparer {
      -deriveTrackSlots()
    }
    class AutoScheduleContext
    class ScheduleSolveComponent {
      +fillSolvedFromRules()
      +fillSolvedFromSolver()
    }
    class RuleBasedScheduler
    class MultiStartPlacementRunner {
      +search(env)
      +runPass(env, order)
    }
    class ScheduleOptimizer {
      +solveWithPortfolio(plan, features)
    }
    class AlgorithmPortfolio {
      +planFor(features)
    }
    class SuperMoeService {
      +infer(features)
    }
    class ScheduleVerifier {
      +verify()
    }
    class ScheduleBuildComponent
    class PredictivePlannerService

    ArrangementService --> ArrangementAllocator
    ArrangementService --> RuleInjectionScorer
    ArrangementService --> HeatStaggerService
    ArrangementService --> ConflictService

    ScheduleService --> AutoSchedulePreparer
    ScheduleService --> AutoScheduleContext
    ScheduleService --> ScheduleSolveComponent
    ScheduleService --> ScheduleVerifier
    ScheduleService --> ScheduleBuildComponent
    ScheduleSolveComponent --> RuleBasedScheduler
    ScheduleSolveComponent --> MultiStartPlacementRunner
    ScheduleSolveComponent --> ScheduleOptimizer
    ScheduleSolveComponent --> SuperMoeService
    ScheduleOptimizer --> AlgorithmPortfolio
    PredictivePlannerService --> ScheduleSolveComponent
```

---

## 10. 校运会筹备与执行甘特图

```mermaid
gantt
    title 校运会筹备与执行甘特图（示例排期）
    dateFormat YYYY-MM-DD
    axisFormat %m-%d

    section 建站与建档
    安装向导与账号          :done, a1, 2027-09-01, 2d
    班级批量创建            :active, a2, after a1, 3d
    运动员名单导入          :a3, after a2, 4d
    项目与场地配置          :a4, after a1, 5d

    section 报名与审核
    班主任报名              :b1, 2027-09-10, 5d
    报名审核                :b2, after b1, 3d

    section 编排
    分组分道编排            :crit, c1, after b2, 3d
    兼项冲突消解            :c2, after c1, 2d
    预演与赛程调度          :crit, c3, after c2, 3d
    秩序册生成              :c4, after c3, 2d

    section 赛中
    开幕式与入场式评分      :d1, 2027-09-25, 1d
    成绩录入与排名          :d2, 2027-09-25, 2d

    section 赛后
    成绩册与统计报表        :e1, 2027-09-27, 2d
    跨届进步榜与归档        :e2, after e1, 2d
```

---

## 11. 分支与发布模型（gitGraph）

```mermaid
gitGraph
    commit id: "3.1.2 发布"
    branch V3
    checkout V3
    commit id: "PG profile + 驱动"
    commit id: "MySQL URL 修复"
    commit id: "顺延复制元数据修复"
    branch feature-unique-meet
    checkout feature-unique-meet
    commit id: "届内复合唯一"
    commit id: "自动迁移 UniqueConstraintMigration"
    checkout V3
    merge feature-unique-meet
    commit id: "迁移向导支持 PostgreSQL"
    commit id: "3.1.3 版本与文档"
    commit id: "README 同步"
    commit id: "图表集与文档更新" tag: "v3.1.3"
    checkout main
    merge V3
```

**分支约定**

- `main`：稳定发布线；`V3`：当前开发线（日常提交在此）。
- 功能分支以 `feature/xxx` 命名，验证通过后合回 `V3`。
- 发版时同步版本号（pom / package.json / README / build.ps1 / 文档 / 冒烟脚本），并在提交上打 annotated tag `vX.Y.Z` 触发 Release 构建。

---

## 12. 班主任报名用户旅程图

```mermaid
journey
    title 班主任使用报名功能的旅程
    section 收到任务
      登录后进入首页: 4: 班主任
      看到分步工作流与待办: 4: 班主任
    section 报名
      按学号定位本班运动员: 5: 班主任
      按项目卡片勾选报名: 4: 班主任
      查看未报名名单提醒补报: 3: 班主任
    section 确认结果
      查看本班报名表并导出: 4: 班主任
      查看本班赛程: 4: 班主任
    section 赛后
      查看本班成绩与获奖: 5: 班主任
      收到冲突消解站内信: 3: 班主任
```

---

## 13. 编排档位象限图

```mermaid
quadrantChart
    title 编排档位：耗时 vs 解质量
    x-axis 低耗时 --> 高耗时
    y-axis 解质量低 --> 解质量高
    quadrant-1 深度优化
    quadrant-2 高质量快解
    quadrant-3 快速兜底
    quadrant-4 耗时备选
    L1 规则模式: [0.12, 0.45]
    L2 贪心多起点: [0.35, 0.62]
    L3 优化链: [0.78, 0.88]
    L4 AI 档: [0.93, 0.93]
```

---

## 14. 数据生命周期时间线

```mermaid
timeline
    title 一届运动会的数据生命周期
    section T-6 周
        建站 : 安装向导写 system_config
        建档 : class_info / athlete 带 meet_id
        配置 : event / venue / 规则
    section T-3 周
        报名 : registration 待审核
        审核 : APPROVED / REJECTED
    section T-1 周
        分组编排 : arrangement / event_referee
        赛程调度 : event_schedule
        秩序册 : order_book_section / entry
    section 赛期
        成绩 : result + 排名 + 积分
        入场式 : parade_score
    section 赛后
        报表 : 成绩册 / 统计 / 进步榜
        归档 : 切换当前届 / 新建下届顺延复制
```

---

## 15. 系统功能地图（mindmap）

```mermaid
mindmap
  root((SmartSportsArrange))
    角色
      超级管理员
      体育老师
      班主任
      裁判
      学生
    基础数据
      班级
      运动员与号码簿
      项目
      场地
    报名
      班主任报名
      学生报名
      审核
      兼项统计
    分组编排
      多种款型
      裁判分配
      预留空位
      自检与回滚
    赛程调度
      预演
      自动调度
      进度轮询
      校验与导出
    成绩与排名
      成绩录入
      晋级预赛
      个人积分
      团体总分
      破纪录榜
    报表
      秩序册设计器
      Excel / Word
      统计报表
      跨届进步榜
    系统
      数据库迁移
      备份
      自动更新
      GitHub 发布
      审计日志
```

---

## 16. 接口域分布饼图

```mermaid
pie showData
    title 298 个端点按业务域分布
    "基础数据（班级/运动员/项目/报名）" : 53
    "编排与赛程（含球赛制）" : 54
    "成绩/排名/统计/入场式" : 33
    "Excel 导入导出" : 18
    "届/场地/协作/秩序册/通知/审计" : 46
    "用户/权限/系统/运维/端门户" : 94
```

---

## 17. 核心需求满足关系图（requirementDiagram）

```mermaid
requirementDiagram

    requirement multi_db {
        id: R1
        text: "同一份 jar 支持 SQLite / MySQL / PostgreSQL / H2"
        risk: medium
        verifymethod: test
    }
    requirement meet_isolation {
        id: R2
        text: "多届数据相互隔离，可顺延复制"
        risk: high
        verifymethod: test
    }
    requirement hot_migration {
        id: R3
        text: "运行期在线迁移数据库且可回滚"
        risk: high
        verifymethod: demonstration
    }
    requirement auth_security {
        id: R4
        text: "JWT 仅经 HttpOnly Cookie 传递并可即时吊销"
        risk: high
        verifymethod: inspection
    }
    requirement scheduler {
        id: R5
        text: "编排档位可切换且结果一致可校验"
        risk: high
        verifymethod: test
    }
    requirement self_update {
        id: R6
        text: "启动脚本与界面均可拉取 GitHub Release"
        risk: medium
        verifymethod: demonstration
    }

    element profile_config {
        type: task
        docref: "application-*.yml"
    }
    element meet_scope {
        type: task
        docref: "MeetScopeService"
    }
    element migration_wizard {
        type: task
        docref: "DatabaseMigrationService"
    }
    element cookie_auth {
        type: task
        docref: "SecurityConfig"
    }
    element solver_chain {
        type: task
        docref: "ScheduleSolveComponent"
    }
    element updater {
        type: task
        docref: "start.ps1 / UpdateController"
    }

    profile_config - satisfies -> multi_db
    meet_scope - satisfies -> meet_isolation
    migration_wizard - satisfies -> hot_migration
    cookie_auth - satisfies -> auth_security
    solver_chain - satisfies -> scheduler
    updater - satisfies -> self_update
```

---

> 图表随代码同步维护：涉及约束、端点、表结构或编排档位变化时，请一并更新本文件对应图。
