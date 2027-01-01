> 从首次部署到成绩出榜，全流程操作指引（管理员 / 体育老师版）。
> 本文档为 Markdown 源文件，由前端 Cherry Markdown 渲染；修改本文件即可更新程序内说明书。

## 1. 快速开始（首次部署）

首次启动未安装时，所有页面会自动跳转到**安装向导**（`/setup`），三步即可完成：

1. **数据库配置**：本地/小规模推荐 **SQLite**（零配置单文件）；生产环境可选 **MySQL**（需填写连接并「测试连接」）。PostgreSQL 可在安装完成后通过「系统设置 → 数据库迁移」在线迁入，或以 `--spring.profiles.active=postgres` 启动。
2. **站点信息**：填写运动会名称（如「第 X 届田径运动会」）与描述。
3. **管理员账号**：设定用户名与密码（≥6 位）。安装完成后向导永久锁定，任何人无法再次进入。

安装结束点击「前往登录」即可进入系统。**首次登录后本引导会自动弹出**，手把手带你完成后续初始化；之后可在左侧菜单「说明书」页点「重新查看新手引导」随时重看。

> 💡 三库同构：SQLite / MySQL / PostgreSQL 共用同一套表结构与业务唯一约束，安装后也可随时在线迁移，数据不丢。

## 2. 角色与权限

- **超级管理员（SA）**：体育老师全部功能 + 用户管理 + 号码簿规则 + 积分规则 + 数据库迁移/备份 + 应用运行配置 + 登录安全审计。
- **体育老师**：班级/运动员/项目/报名/编排/成绩/报表等全部业务功能。
- **班主任**：本班名单导入、运动会报名、本班赛程与成绩查看。
- **裁判**：登录后查看本人执裁项目与组次安排（`/api/referee/me`）。
- **学生**：个人赛程、成绩、赛事浏览、个人中心。

本说明书面向管理员 / 体育老师端的编排主流程。

## 3. 业务流程总览

一场运动会从建站到出榜的完整链路如下图：左侧是人的操作链，右侧是数据与运维支撑；所有业务数据都带 `meet_id`（当前届），届次隔离贯穿全流程。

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

- 左侧是人的操作链（建站 → 建档 → 报名 → 分组编排 → 赛程编排 → 成绩），右侧是数据与运维支撑。
- 所有业务数据都带 `meet_id`，切换届次只改当前届，不改数据。
- 分组编排与赛程编排是两段独立链路：前者解决「这个项目谁和谁一组、第几道」，后者解决「哪个组次放到哪一天哪个时段哪个场地」。

系统功能地图（角色视角）：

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
      审计日志
```

主业务时序（各角色与接口的调用先后）：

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

## 4. 届次管理与数据顺延

「届次管理」维护每一届运动会（名称、届次、年份、季节、举办日期），任何时刻有且仅有一届为**当前届**（`meet_id`）。

- **切换当前届**：只改变「当前操作的是哪一届」，旧届数据原样保留，随时可切回查看。
- **新建届并顺延数据**：新建届时打开「顺延数据」，系统会把当前届的**班级 / 运动员 / 报名 / 成绩 / 编排**等全部业务数据复制到新届；关闭则新届为空。
- **届内唯一约束**：班级名、班级编号、运动员号码布/学号/身份证号、报名（运动员×项目）等唯一性都限定在**同一届内**，所以顺延复制不会与旧届冲突，旧届数据也完整保留。
- **旧库自动升级**：启动时若检测到旧的「单列唯一约束」或不含 `meet_id` 的旧复合唯一约束，会自动删除并补建规范命名的届内复合唯一约束（SQLite / MySQL / PostgreSQL / H2 均适用，幂等可重复执行），无需手工改表。

> ⚠️ 删除届次会删除该届全部业务数据，请先备份；当前届不可直接删除，需先切换到其他届。

## 5. 基础配置（系统设置）

进入 **系统设置**，完成运动会级别的参数：

- **运动会名称 / 举办日期**：用于秩序册封面与赛程标题。
- **日程（天 × 时段）**：设置第 1/2…天，每天含「上午 / 下午」时段与起止时间，可每天不同。
- **年级出场顺序**：决定编排时年级的先后与分组依据。
- **场地（名称 + 编码）**：第 1 个为径赛主场地，其余供田赛并行使用。**并发位数上限取决于场地数量**，请先录全，如：`田径场 / TRACK`、`田赛A区 / FIELD_A`、`田赛B区 / FIELD_B`。

> 💡 编码（code）用于标识与展示，可自定义；名称用于在赛程表中显示。

## 6. 班级与运动员

**班级管理**：添加/导入班级，维护年级、编号、人数，并**绑定班主任**（班主任端数据可见的前提）。支持 Excel 导入导出、批量创建、自动生成班主任账号。

**运动员管理**：多维筛选（年级/班级/关键词），号码簿自动生成（规则在系统设置自定义），批量导入/导出。点击班级可展开查看学生明细。

**班主任端「班级名单」**：导入全班花名册（学号/姓名/性别）→ 自动创建学生账号 + 运动员记录。

## 7. 比赛项目（表格 2 模板）

在 **比赛项目（表格 2）** 页面，点「下载表格 2 模板」获取 CSV，按列填写后导入。关键列说明：

| 列 | 含义 | 说明 |
| --- | --- | --- |
| 代码 / 项目 | 项目标识 / 名称 | 如 `100M` / `100米` |
| 是否田径 | 径赛 / 田赛 | 是=田赛，否=径赛 |
| 道次 | 跑道数 | 径赛填实际道次；田赛填 0（分组由「项目内并发/工位数」决定，填 0 不影响） |
| 项目内并发 | 同时参与人数 | 田赛＝工位数（X 人同时试跳/试掷）；径赛留空按道次数 |
| 顺序号 | 编排默认顺序 | Excel 批量导入项目顺序，未列入者按此稳定追加 |
| 并行捆绑组 | 同批并行字母 | 填相同字母（A/B/C…）的田赛自动安排在同一时段并行；留空则自动编排 |
| 场地 / 最大用时 / 间隔 | 场地名 / 单轮分钟 / 项目间隔 | 用于估算时长与排布 |

也支持预设模板（跑步/跳跃/投掷/接力）一键生成，以及单个项目的启用/禁用、道数、预赛、计分配置。

## 8. 报名导入与审核

**班主任端报名**：导入名单 → 学号定位 → 点击项目卡片报名。约束：性别匹配、每人最多 3 项、不可重复。

**教师端「报名管理」**：查看报名列表、单个/批量审核（通过/拒绝/全部通过）、报名统计（含满额率与人数预算）、导出。

> 💡 满额率为 0 时显示「不限」；报名进度按真实花名册人数统计，重复报名自动去重。

报名记录的状态流转：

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

## 9. 赛程编排（核心）

在 **赛程编排** 页面把项目自动调度到「天 × 时段 × 场地」，采用 **1~n 并发位** 模型：

| 概念 | 配置 | 说明 |
| --- | --- | --- |
| 并数 | `trackSlots` / `fieldSlots` | 同一时刻可同时进行几个项目：**1 = 串行**，n = 并行。**上限取决于场地数量**（前端实时限制 + 保存时后端校验）。 |
| 项目内并发 | `event.concurrency` | 单项目内同时人数，决定时长 = `ceil(人数/并发) × 单轮用时`，受最大用时封顶。 |
| 自定义项目顺序 | `eventOrder` / `sortOrder` | 田赛+径赛混排；Excel「顺序号」列可批量导入，UI 支持置顶/上移/下移/置底。 |
| 田赛分组 | `fieldGroups` | 同组田赛安排在同一时段并行；组内数量受 fieldSlots 约束，超出自动分波并提示。 |
| 并行捆绑组 | `event.bundleGroup` | 项目级字母分组：相同字母自动同批并行，**优先级高于田赛分组配置**；留空由算法自动安排。 |

编排结果中若出现「未能在同一时段并行」告警，通常是时段容量或并发位数不足——提高田赛并发位数或增加场地即可。支持手动微调单项、导出赛程 Excel。

> 💡 径赛用第 1 个场地；田赛的 n 个并发位依次占用其余场地，场地不足时复用并给出 warning。

**🛡️ 兼项冲突规避 × 分批间隙大间隔**：编排内置跨项目冲突规避——同一运动员兼报的多个项目尽量错开时间。在「赛程编排」可设 **兼项冲突规避轮数**：填 `0` = 无限轮，逐趟换排序策略直到收敛到兼项冲突最低（连续 16 趟无改进即收敛，150 趟硬上限）；非零则在 1–64 趟间。当两批之间当天有空档时，算法**优先拉开批次间隔**（冲突数、时段相同才拉开），让运动员休息更足，且不凭空膨胀赛程。

> 💡 **田赛同样一键自动编排道次/组次**：点「一键编排赛程 / 按规则编排」时，**径赛与田赛都会自动生成道次（组次）编排**——田赛按「项目内并发/工位数」自动分组成次（X 人一组，缺配置默认 8 人一组），并**纳入轮数计算**（时长 = `ceil(人数/工位数) × 每人次用时`）。

赛程从预演到落库、导出的状态流转：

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

## 10. 道次编排

**道次编排** 对已审核报名自动分组分道（贪心 + 对抗式自检）：

1. 获取已审核报名 → 按班级分组；
2. 组数 = `ceil(总人数 / 项目内并发人数)`；
3. 大班优先，贪心分配最早空位，再做多轮局部优化与对抗式自检（生成 → 独立校验硬约束 → 违反则换随机种子重排）；
4. 支持预览（不落库）、批量编排、手动调整、版本回滚、导出道次表。

硬约束：同年级不混编、性别分离；软约束：同班不同道/不同组（可在「编排规则」开关）。可「生成预赛」并可开启「自动生成 Word 秩序册」。

> 💡 **田赛同样自动编排**：跳高/跳远/铅球等田赛按「项目内并发」（同时试跳/掷的**工位数**，即 X 人一组）自动分组成 heat；网格中「道次」列对田赛改显示**出场顺序**。即便导入时「道次」列填 0，批量一键编排也会按工位数/项目内并发正确分组，**不会退化为每人独占一组**。

**🕒 时间与兼项冲突**：道次编排聚焦单个项目内的分组；跨项目的**时间与兼项冲突规避**（同一运动员兼项的多项时间不撞车）由第 9 节「赛程编排」统一处理。

> 💡 **两轮编排全流程（预赛 → 正式赛）**：
> ① **第一次编排**：在「赛程编排」一键生成——needHeats 径赛项目自动排为**预赛**条目并生成预赛道次，其余项目直接决赛；
> ② **秩序册**：编排成功后从「报表与秩序册」导出 Word/Excel 版（时间表含预赛/决赛轮次列）；
> ③ **录入预赛成绩**：在「道次编排」预赛淘汰区录入各组预赛成绩；
> ④ **正式赛二次编排**：点击「③ 立即计算晋级并排决赛」——按预赛成绩取前 N 名晋级、自动生成决赛道次，并把**决赛作为独立赛程条目排入赛程表**（预赛结束后同场地顺延），秩序册时间表同步体现决赛场次。

> 💡 **筛选链的三个口径配在「比赛项目（表格 2）」里**（只影响预赛淘汰晋级与组内名次，**不影响编排与赛程**）：
> · **排名顺序**：`从小到大` = 成绩越小越靠前（径赛**时间**）；`从大到小` = 成绩越大越靠前（田赛**距离/高度**）。**田赛必须选「从大到小」**，否则会把成绩最差的先晋级；
> · **筛选后人数 ↔ 筛选后百分比（双向折算）**：改任意一个，另一个立即算出（人数向上取整、至少 1 人；百分比保留 1 位小数）。两者都填时**百分比优先**——「人数」带默认值 8，否则你新填的百分比会被它悄悄顶掉；
> · **折算基数（分母）**：工具栏可切「最大报名人数 / 实际报名人数」。两者相等时结果一样；实际少于上限时两种基数算出的名额不同，由你选。表格在百分比列下方显示本次所用基数。
>
> 💡 **批量改**：在项目表勾选多个项目 → 顶部「批量修改」可一次性改**排名顺序 / 筛选后人数 / 筛选后百分比**（以及类型、性别组、道次等）。改人数/百分比时**只填一个即可**，另一个由后端按**每行自己的基数**逐行算出。

## 11. 编排三档：规则 / 优化 / AI

「赛程编排」页顶部是**三档求解梯度**，同一个按钮换着跑、结果可随时回退：

| 档位 | 做什么 | 何时用 |
| --- | --- | --- |
| **规则模式** | 确定性 first-fit：按项目顺序 → 时间栅格 → 场地槽位落位 | 毫秒级、可复现、要拿来讲给学生和同事看时 |
| **优化模式**（默认） | Timefold 约束求解 + GA/LNS/MNSA/ALNS/Fix-and-Optimize 精修链 | 要权衡兼项冲突与场地利用率时 |

**结果条上的「算法详情」**：编排完成后，规则提示条右侧会回显本次编排的算法组合观测——**精修链五环**（遗传算法 / 大邻域搜索 / 多邻域退火 / 自适应大邻域 / 冲突切片精修）各自的回执与分数变化、真实冲突精修后按**交付口径**统计的残余冲突、以及本次实例的**特征值**（算法组合据此挑候选）。点「算法详情」可看全部明细。

> 💡 **精修链标签写着「未启用」是什么情况？** 那表示本次编排只有「约束求解 + 多趟放置」在干活，五环一个都没跑——通常是后端的轮数/步数配置为 0，或配置没真正生效。这与「跑了但没改进」是两件事：后者会在各环回执里写明「N 轮未改进（当前解已局部稳定）」。后端启动日志里也会打印一行实际生效的参数，便于核对。

核心编排算法的抽象分层（输入 → 建模 → 档位 → 统一代价 → 公共下游 → 诊断闭环）：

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

| 层 | 职责 | 不做什么 |
| --- | --- | --- |
| 输入 | 一次性只读加载当前届数据与规则配置 | 不写库、不修改实体 |
| 问题建模 | 检查可解性、拆分大单元、生成统一求解实例 | 不关心用哪种算法 |
| 求解档位 | L1~L3 任选一档产出候选排布 | 不负责道次微调与落库 |
| 代价口径 | 所有档位用同一组权重比较优劣 | 不允许各档自定义权重 |
| 公共下游 | 分道、微调、裁判、自检、落库、导出 | 与档位无关，保证结果一致 |
| 诊断反馈 | 预演 / 异步进度 / 排不下建议 | 只读不落库 |

档位定位（耗时 vs 解质量）：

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
```

## 12. 兼项运动员自动统计

「赛程编排」页的 **📊 兼项自动统计** 卡片**进入页面即自动汇总**，不用点任何按钮；编排完成、报名被取消后也会自动刷新。

| 看到的内容 | 含义 | 怎么用 |
| --- | --- | --- |
| 已审核报名 / 参赛运动员 / 兼项运动员 / 最高兼项数 | 四个概览数字 | 先判断这一场「兼项压力大不大」 |
| 兼项项数分布（2 项 / 3 项 / 4 项 / 5 项及以上） | 各档各多少人 | 分布集中在 2~3 项属正常；≥4 项的人多就要提前排表 |
| 兼项运动员名单 | 按兼项数降序的姓名 / 号码布 / 班级 / 兼项数 / 报名项目 | 可搜索姓名号码班级项目，可导出 Excel |
| 高频共现项目对 | 哪些项目常被同一批人同时报、共多少人 | 据此调整「项目出场顺序」让高共现项目错峰 |

口径：只统计**已审核（approved）**的报名；同一运动员报了 A、B 两项则 (A,B) 共现 +1，无向去重。

> 💡 兼项是「高风险人群」：编排里的兼项冲突规避会自动错开他们的项目时间，但**兼项数很多的人仍可能排不下**——冲突清单与「一键消解」就是为这批人准备的。

## 13. 编排前自检清单

按这个顺序走一遍，能避开 90% 的现场翻车：

1. **基础数据**：班级/年级顺序、运动员花名册（含号码与性别）、项目表（道次 / 项目内并发 / 顺序号 / 并行捆绑组）、场地与编码齐全。
2. **报名审核**：全部审核通过后再编排，未审核的报名不会计入兼项统计。
3. **先看兼项统计**：兼项运动员多少、分布在哪一档、哪些项目高频共现——据此调整**项目出场顺序**。
4. **再设日程**：天数 × 时段 × 起始时间，径赛/田赛并数（并数上限 = 场地数量）。
5. **跑编排**：规则模式先跑一遍看基线（毫秒级），再切优化模式拿更好方案。
6. **看可解性诊断**：结果条若给出「排不下 / 最少需要 N 天」等结论，按提示加场地、加天数或取消部分报名。
7. **检测兼项冲突**：有则按「调整建议」处理，或一键消解；仍解不开说明结构性冲突，走「取消冲突项目」。
8. **导出与秩序册**：赛程总表、道次表、秩序册（Word/Excel）一键下载。

> 💡 编排可以随时重跑覆盖，**没有「不可逆」操作**；但手工调整过的位置会被覆盖，重要微调建议先导出一份再改。

## 14. 成绩录入与排名

**成绩管理**：录入/修改/删除，支持 Excel 导入，自动排名计算。成绩格式：`12.34`(秒)、`2:35.67`(分:秒)、`6.78`(米)；状态 valid / dq / dns / dnf。

**合分排行**：单项目排名、个人积分、团体总分、破纪录榜；默认积分表 9-7-6-5-4-3-2-1（可自定义），支持并列、破纪录加分、接力加倍、团体总分。

## 15. 报表与秩序册

**报表中心** 提供：

- **秩序册**：Excel(.xlsx) 与 **Word(.docx)** 双形态。Word 版为真实排版（封面/目录/五章表格），支持一键下载，或开启「生成预赛后自动落盘」。
- **成绩册 / 报名统计 / 道次表 / 成绩汇总 / 团体总分榜**：均可导出。

## 16. 数据大屏

左侧菜单「数据大屏」「排行榜大屏」进入全屏投屏视图，适合现场实时展示赛况与排名。教师端编排或成绩更新后，大屏可刷新查看。

## 17. 系统设置（管理员）

- **数据库热迁移**：SQLite ↔ MySQL ↔ PostgreSQL 在线切换，连接测试 → 异步迁移（进度与日志实时轮询）→ 完成后重启切换，**迁移前自动备份源库、目标库非空拒绝写入、失败可回滚**。
- **数据库备份**：手动/自动备份（每天凌晨 3 点，保留最近 30 天）、列表、下载、删除。
- **号码簿规则**：模板变量（如 `{grade}{class}{seq:02d}`）+ 实时预览；支持「按名单顺序补全生成」与「重排覆盖」两种操作，撞号自动顺延。
- **积分规则 / 编排规则**：名次积分表、并列处理、破纪录加分、软约束开关、算法参数。
- **应用运行配置**：服务端口、绑定地址（重启生效）。
- **登录安全**：登录日志、异常登录检测（新浏览器/系统/设备自动提醒并站内通知）、在线用户强制下线。

数据库热迁移的执行过程：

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

> 💡 迁移小贴士：
> · SQLite 源库的时间列会按声明类型还原后再写入目标库，不会变成文本；
> · MySQL 目标库自增主键自动使用 `AUTO_INCREMENT`，PostgreSQL 使用 `BIGSERIAL` 并在迁移后校准序列；
> · 目标库已有同名业务表时向导会直接拒绝，避免覆盖现有数据；
> · 迁移完成后重启应用，连接配置才会切换到新库。

## 18. 数据库结构（核心表与 ER 图）

所有业务表都带 `meet_id` 外键指向运动会届次；软删除使用 `deleted_at`，查询默认自动过滤。核心关系如下（完整 25 张表字段说明见仓库 `docs/DATABASE.md`）：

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

## 19. 常见问题 FAQ

**Q：并数怎么设？与田赛分组什么关系？**
并数＝同一时刻能同时进行几个项目：径赛设 1（串行），田赛按可用场地设 2~3（并行）。「田赛分组」指定哪些田赛必须同一时段并行；「并行捆绑组」用相同字母更精细地控制同批并行（优先级更高）。

**Q：编排后同组项目没在同一时间？**
时段容量或并数不足导致自动分波。提高田赛并数或增加场地即可。

**Q：Excel 导入列名不匹配？**
先下载对应模板（表格 2 含 顺序号 / 项目内并发 / 并行捆绑组 等列），按表头填写；常见别名表头也会自动识别。

**Q：满额率/报名进度显示异常？**
确保班级名单与报名均已正确导入并审核；进度按真实花名册人数计算。

**Q：兼项统计人数和我看到的报名数对不上？**
兼项统计只算**已审核（approved）**的报名，且以「运动员 × 项目」去重计；pending / rejected 的报名不计入。审核通过后点「刷新」即可。

**Q：编排后仍有部分运动员撞车？**
先看兼项统计里这个人兼了几项——兼项过多时物理上排不开。用「一键消解」再试；仍不行通常是**时段容量/场地数不足**，提高并数或增加天数，或走「取消冲突项目」调整报名。

**Q：新建届时「顺延数据」会不会与旧届冲突？**
不会。班级名、编号、运动员号码布/学号/身份证号、报名等唯一约束都在同一届内生效（含 `meet_id`），新旧两届各存一份互不影响。旧库升级到新版本时启动期自动迁移会完成约束替换，无需手工操作。

**Q：数据库迁移到一半失败怎么办？**
迁移前会自动备份源库；失败时向导给出错误原因且不会切换连接配置。修复目标库连接/权限后重试即可，源库数据保持不变。迁移完成后需重启应用生效。

## 20. 附：筹备排期与班主任报名参考

校运会筹备与执行甘特图（示例排期）：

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

班主任报名用户旅程：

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

一届运动会的数据生命周期：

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

> 更多参考文档：仓库 `docs/` 目录下的 `FEATURES.md`（功能详解）、`DATABASE.md`（数据库设计）、`API.md`（接口清单）、`DIAGRAMS.md`（完整图表集）、`DEPLOYMENT.md`（部署运维）。

## 21. 默认账号

| 角色 | 账号 | 密码 | 权限范围 |
| --- | --- | --- | --- |
| 超级管理员 | `admin` | `admin123` | 全部权限 + 用户/数据库管理 |
| 体育老师 | `teacher` | `teacher123` | 编排 / 成绩 / 报表 / 基础数据 |
| 班主任 | `class_teacher` | `class123` | 本班名单 / 报名 / 赛程成绩查看 |
| 学生 | `student` | `student123` | 个人赛程 / 成绩 / 赛事浏览 |

> ⚠️ 生产环境请尽快修改默认密码（安装向导中即可设定管理员密码）。

## 22. 大模型助手与 Markdown 转 Word

在「系统设置 → AI 助手」填写 OpenAI 兼容接口地址与模型名并开启后，赛程编排页「AI 辅助编排」与秩序册设计器「AI 改写秩序册」可用。系统提示词可在同一页面按场景维护，空内容恢复内置模板。

```mermaid
flowchart LR
  UI[助手抽屉] -->|SSE + Excel| API["/api/llm/assist"]
  API --> PROMPT[系统提示词 + 当前届上下文]
  PROMPT --> LLM[OpenAI 兼容模型]
  LLM -->|增量 Markdown| CHERRY[Cherry Markdown 实时渲染]
  CHERRY --> DOCX["/api/llm/markdown-to-word"]
  CHERRY -->|秩序册章节| OB[写入当前章节]
```

## 23. SaaS 三级租户与地区导入导出

单机构部署保持 `sports.saas.enabled=false` 即可，登录页与原版完全一致。服务器级部署开启后，登录页与内页按身份完全区分：

| 身份 | 默认账号 | 登录页 / 内页 | 专属能力 |
|---|---|---|---|
| 服务器管理员 | `super` / `super123` | 服务器管理平台 `/server` | 服务运行、数据库状态、组织与代码、导出审核、入驻扫描、异步任务、日志 |
| 地区管理员 | `root` / `root123` | 地区管理平台 `/region`（需填上级组织 ID） | 下属单位与代码、地区联赛开关、地区导出申请、入驻上传、日志 |
| 单位管理员 | `admin` / `admin123` 体系 | 单位管理台 `/unit` | 本单位报名、编排、成绩与秩序册 |
| 单位成员 | 区组织代码（可空）+ 单位代码 + 账号密码 | 运动会编排 `/teacher` | 原版编排业务 |

组织表、用户表与届表均显式保存「组织代码 `region_code`」和「单位代码 `unit_code`」两列；地区组织 `region_code=code`，单位组织 `region_code=上级地区代码`、`unit_code=code`。服务器总览页仅服务器管理员可见，地区工作台仅聚合本地区单位、联赛、导出与入驻态，不暴露服务器运行与数据库信息。

系统设置按角色裁切：服务器管理平台仅显示数据库迁移、数据库备份、健康检查、操作审计与 AI 助手；业务端仅显示基本设置、积分规则、号码簿规则、编排规则、年级设置及单机构超管的用户管理/批量创建；数据库迁移、数据库备份、健康检查与检查更新对其他角色不可用，检查更新全角色无入口。

区域管理员可查看并审核本地区下属单位，决定是否举办联赛；开启联赛后系统创建并激活带组织代码的联赛届，在 `/region/leagues` 统筹联赛配置。

数据库导入导出实质是**托管与脱托管**，严格限定「只能是自己的部分」：地区仅能上传自身组织代码的数据库压缩包（托管），仅能申请与下载本组织范围的数据包（脱托管）；服务器管理员仅负责审核与按申请组织范围生成，不代申请、不下载任何地区数据。导出包只含本组织及下属单位的组织、用户、届与业务行，全局系统表仅保留建表语句，日志仅含本组织相关行。

```mermaid
flowchart TD
  A[地区申请导出自身范围] --> B[服务器管理员审核]
  B -->|通过| C[异步任务按组织范围生成 SQL + 本组织日志]
  C --> D[打包 zip，14 天有效期]
  D --> E[申请组织下载；超管与其他组织拒绝]
  F[地区托管自身组织数据库 zip] --> G[安全扫描 zip slip/白名单/magic/schema/杀毒]
  G -->|通过| H[超管审核后按白名单重打包归档]
  G -->|拒绝| I[驳回并清理暂存]
  J[区域管理员开启联赛] --> K[创建并激活联赛届]
  K --> L[进入地区联赛编排配置]
```
