# 🛠 技术架构

> 技术栈版本矩阵、系统分层、数据流向与横切机制。更多流程图 / 时序图 / 状态图 / 甘特图 / 分支图见 [DIAGRAMS.md](DIAGRAMS.md)。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [AI 编排](AI.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

## 1. 技术栈版本矩阵

| 层次 | 组件 | 版本 |
|------|------|:----:|
| 语言 | Java | 21 LTS |
| 框架 | Spring Boot | 4.2.0 |
| 安全 | Spring Security + jjwt | 7.2.x / 0.13.0 |
| ORM | Spring Data JPA + Hibernate ORM | 7.4.x（`hibernate-community-dialects` 7.4.15.Final） |
| 约束求解 | Timefold Solver（构造启发式 + 禁忌 / 迟接受 / 模拟退火） | 2.8.0 |
| AI 推理 | ONNX Runtime（JVM 内推理，`com.microsoft.onnxruntime`） | 1.32.0 |
| AI 训练（独立） | Python + PyTorch → ONNX（`sports-ai/`，不参与后端构建） | 3.12 / 2.x |
| API 文档 | springdoc-openapi | 3.2.1 |
| Excel | EasyExcel | 4.0.3 |
| 数据库驱动 | SQLite / MySQL（mysql-connector-j）/ PostgreSQL（42.7.14）/ H2 | 见 `pom.xml` |
| 前端 | Vue 3 + Vite | 3.5.46 / 8.4.0 |
| UI | Element Plus | 2.14.9 |
| 路由 / 状态管理 | Vue Router / Pinia | 5.5.x / 4.1.x |
| HTTP | Axios（动态 baseURL，支持反代前缀） | 1.21.x |
| 动画 | 原生 CSS / Web Animations API | — |
| 文档渲染 | Cherry Markdown（腾讯开源，懒加载）+ mermaid 插件 | 0.11.17 / 12.4.1 |

---

## 2. 系统分层

```mermaid
flowchart TB
    classDef fe fill:#eef2ff,stroke:#4f46e5,color:#1e1b4b
    classDef be fill:#ecfdf5,stroke:#059669,color:#064e3b
    classDef db fill:#fff7ed,stroke:#ea580c,color:#7c2d12
    classDef ai fill:#faf5ff,stroke:#7c3aed,color:#3b0764

    subgraph FE["前端层（Vue 3 + Vite + Element Plus）"]
        F1["管理员 / 体育老师端"]
        F2["班主任端"]
        F3["裁判工作台"]
        F4["学生端"]
        F5["Pinia 状态 · Axios 拦截器 · Hash 路由"]
        F6["composables（schedule / settings）<br/>按域拆分的视图子面板"]
    end

    subgraph SEC["安全层（Spring Security）"]
        S1["HttpOnly Cookie JWT<br/>access + refresh"]
        S2["CSRF 校验头 X-Requested-With"]
        S3["令牌吊销校验 login_log.jti"]
        S4["异常登录检测"]
    end

    subgraph BE["后端服务层（Spring Boot 4.2 / Java 21）"]
        B1["Controller（37 个 / 298 端点）"]
        B2["Service：业务事务"]
        B3["编排：分组分道 + 赛程调度"]
        B4["求解：规则 / 贪心 / Timefold 优化链 / ONNX AI"]
        B5["导入导出：EasyExcel + 原生 OOXML Word"]
        B6["数据访问：Spring Data JPA"]
        B7["AOP：操作日志 / 审计"]
        B8["DTO 视图对象<br/>arrange / schedule / result"]
    end

    subgraph AIL["AI 离线训练层（不参与后端构建）"]
        A1["sports-ai/（Python + PyTorch）"]
        A2["导出 .onnx → resources/models"]
    end

    subgraph DB["存储层"]
        D1["SQLite（默认）"]
        D2["MySQL"]
        D3["PostgreSQL"]
        D4["H2（开发）"]
        D5["启动迁移：届内唯一约束 / 外键 / 回填"]
    end

    FE -->|"HTTP / Cookie 相对路径"| SEC --> BE
    BE --> DB
    A1 -->|"离线导出"| A2 -->|"随 jar 交付"| B4
```

---

## 3. 请求链路

```mermaid
sequenceDiagram
    autonumber
    participant B as 浏览器（Vue 3）
    participant F as SecurityFilterChain
    participant C as Controller
    participant S as Service
    participant R as Repository
    participant D as 数据库

    B->>F: HTTP 请求（Cookie: sports_access_token）
    F->>F: 识别反代头 / 剥离子路径前缀 / 解析 JWT
    F->>F: 校验令牌是否已吊销（login_log.jti）
    alt 未认证
        F-->>B: 401
    else 写请求缺少 X-Requested-With
        F-->>B: 403
    else 通过
        F->>C: 路由到 Controller
        C->>S: 业务调用
        S->>R: 查询 / 保存
        R->>D: SQL（JPA / SQLite 兼容层）
        D-->>R: 结果
        R-->>S: 实体
        S-->>C: DTO / Map
        C-->>B: ApiResponse（code / message / data / timestamp）
    end
```

---

## 4. 横切机制

| 机制 | 实现位置 | 要点 |
|------|----------|------|
| 认证 | `security/` | JWT 只走 HttpOnly Cookie（`sports_access_token` Path=/，`sports_refresh_token` Path=/api/auth），登录响应 token 为 null；写请求必须带 `X-Requested-With`；未认证统一 401 |
| 吊销与异常登录 | `service/security/` | `login_log.jti` 逐请求校验 `revoked`；首次登录建基线，新浏览器 / 系统 / 设备指纹判异常并站内通知本人与超管 |
| 届隔离 | `MeetEntityListener`、`MeetScopeService`、`MeetDataCloneService` | 业务表写 `meet_id`；查询按当前届限定；新建届可顺延复制 |
| 数据库启动迁移 | `config/` | `SqliteForeignKeyMigrator` → `SqliteConstraintInitializer` → `MeetIsolationMigration` → `UniqueConstraintMigration` |
| 多库方言 | `application-*.yml` | SQLite 默认 / `mysql` / `postgres` / `h2`；`database-platform` 与批处理参数按库区分 |
| 热迁移 | `service/system/DatabaseMigrationService` | 在线复制表结构、数据、索引并校准自增序列，目标库类型 `mysql` / `postgres` / `sqlite` |
| 自动更新 | `service/system/GitHubUpdateService`、`start.ps1`、`UpdatePanel.vue` | 查询 GitHub Release 最新版（只升不降），下载校验后生成重启脚本替换 jar |
| 异步长任务 | `ScheduleProgressTracker`、`Excel` 解析 | 提交后轮询进度接口，前端展示阶段文案与百分比 |
| 操作 / 审计日志 | `AuditLog`、`OperationLog` AOP | 编排自动 / 保存 / 清空、报名审核、成绩录入、裁判调整等关键操作留痕 |
| 移动端适配 | `styles/` + 布局组件 | 40 个 `el-dialog` 全局宽度收敛，四套 Layout `100dvh`，抽屉 Teleport 到 body |

---

## 5. 目录与模块划分

```
sports/
├── README.md                 # 总览与文档导航
├── build.ps1                 # 前端 Vite → 后端 Maven → jar
├── start.ps1 / start.bat     # 启动（自动更新检查、终端编码自适应）
├── sports-backend/           # Spring Boot 4.2 后端（Java 21）
│   └── src/main/java/com/sports/
│       ├── controller/       # 37 个 REST 控制器（按业务域分包）
│       ├── service/          # 业务服务（按域分包；arrange / schedule / excel / event 再分职责子包）
│       ├── dto/              # 强类型查询视图对象（arrange / schedule / result）
│       ├── schedule/         # 调度算法域：opt（Timefold/GA/LNS/MNSA/ALNS/FixOpt/bandit）
│       │                     #   / rule / core / ai（encoder/inference/moe/advisor）/ analysis / plan / verify / tournament
│       ├── entity/           # JPA 实体（按域分包，共 25 张表）
│       ├── repository/       # Spring Data 仓库接口
│       ├── security/         # Spring Security、JWT、Cookie
│       ├── config/           # migration / init / web 子包
│       ├── collab/           # 实时协作轮询
│       └── common/           # 统一响应、异常处理、工具
├── sports-frontend/          # Vue 3 + Vite 前端（按角色分 Layout 与视图）
│   └── src/
│       ├── views/teacher/    # schedule / result / setup / system 四域，域内 components/ 放子面板
│       ├── components/       # common / guide / security / update / markdown / excel / orderbook
│       ├── composables/      # schedule / settings / events（core、dialogs）领域逻辑
│       ├── types/            # 前后端共享视图类型（event.ts）
│       └── help/             # 程序内说明书 Markdown 源文件（Cherry Markdown 渲染）
├── sports-ai/                # 训练侧 Python + PyTorch（不进 jar 构建）
├── docs/                     # 文档（含 DIAGRAMS.md 图表集）
├── release/                  # 便携发布包模板
└── scripts/                  # 校验与冒烟脚本
```

---

## 6. 编排与调度域结构

```mermaid
flowchart LR
    classDef in fill:#eff6ff,stroke:#2563eb,color:#1e3a8a
    classDef out fill:#ecfdf5,stroke:#059669,color:#064e3b

    A["分组编排<br/>ArrangementService"] --> B["ArrangementAllocator<br/>class / snake / snakeSeed / ai / plan"]
    B --> C["RuleInjectionScorer<br/>HeatStaggerService"]
    C --> D["ConflictService<br/>EventCooccurrenceService"]
    D --> E["arrangement / event_referee / reservation"]

    F["赛程调度<br/>ScheduleService"] --> G["AutoSchedulePreparer → AutoScheduleContext"]
    G --> H["ScheduleSolveComponent<br/>L1/L2/L3/L4"]
    H --> I["公共下游：分道 / 自检 / 落库"]
    I --> J["event_schedule"]
    E --> G

    K["PredictivePlannerService<br/>只读预演"] --> H
    L["ScheduleVerifier<br/>硬约束校验"] --> I
```

**编排域职责边界**：`ArrangementService` 是对外门面，内部按职责委派 `ArrangementPoolService`（池化落位）、`ArrangementQualifierService`（预赛晋级与决赛重排）、`ArrangementRefereeService`（裁判分配与裁判视图）、`ArrangementReservationService`（预留模拟空位），入组/分道算法收敛在 `alloc/`。`ScheduleService` 按 `orchestra`（编排入口与进度）、`placement`（前置准备与多趟落位）、`result`（构建、自检、查询导出）分包，编排与求解组件解耦。

> 核心编排算法抽象图（输入 → 建模 → 四档求解 → 统一代价 → 公共下游 → 诊断闭环）见 [DIAGRAMS.md §2](DIAGRAMS.md#2-核心编排算法抽象图)。
