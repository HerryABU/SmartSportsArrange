# 📡 API 接口完整参考

> SmartSportsArrange 全部后端接口（44 个 Controller / 325 个端点），统一前缀 `/api`；公共约定见「通用约定」。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

后端共 **44 个 Controller、325 个路由端点**（下表列出全部端点，覆盖「届 / 运动会」「行政时间保护」「通知」「审计日志」「场地管理」「自定义项目」「实时协作」「自动更新」「球赛赛制」「预设方案」等控制器），统一前缀 `/api`。接口时序与业务流程见图表集 [DIAGRAMS.md](DIAGRAMS.md)。反向代理子路径部署时（如 `/sportmg/`），前端请求 `/sportmg/api/...` 由后端智能剥离前缀后路由到下列端点。

### 通用约定

#### 认证方式（HttpOnly Cookie）

登录成功后，服务端通过 `Set-Cookie` 下发两个 **HttpOnly** Cookie（JS 无法读取，响应体中的 `accessToken` / `refreshToken` 恒为 `null`）：

| Cookie | Path | 有效期 | 说明 |
|---|---|---|---|
| `sports_access_token` | `/` | 24 小时 | 访问令牌，后续请求自动携带 |
| `sports_refresh_token` | `/api/auth` | 7 天 | 刷新令牌，仅认证接口携带 |

- **https 自动加 `Secure`**；统一 `SameSite=Lax`；
- **CSRF 校验**：Cookie 认证下的写请求（非 GET/HEAD/OPTIONS）必须带 `X-Requested-With: XMLHttpRequest`，缺失返回 403；
- **服务端吊销**：`login_log.jti` 逐请求校验 `revoked`，登出 / 刷新轮换 / 改密 / 禁用 / 删用户即时生效；
- **脚本兼容**：仍支持 `Authorization: Bearer <accessToken>`（Cookie 优先读取）；
- **未认证统一 401**；前端拦截器用刷新 Cookie 静默续期，失败才回登录页。

```mermaid
sequenceDiagram
    autonumber
    participant C as 浏览器
    participant A as /api/auth
    participant S as 业务接口
    C->>A: POST /login（用户名 + 密码）
    A-->>C: Set-Cookie access + refresh（响应体 token 为 null）
    C->>S: GET /api/...（自动带 access Cookie）
    S-->>C: 200 ApiResponse
    C->>S: POST /api/...（带 access Cookie + X-Requested-With）
    alt access 过期
        S-->>C: 401
        C->>A: POST /refresh（带 refresh Cookie）
        A-->>C: 轮换下发新 Cookie（旧 jti 吊销）
        C->>S: 重放原请求
    else 写请求缺 X-Requested-With
        S-->>C: 403
    end
```

#### 角色缩写

| 缩写 | 角色 | 说明 |
|:----:|------|------|
| SA | SUPER_ADMIN | 超级管理员 |
| T | TEACHER | 体育老师 |
| CT | CLASS_TEACHER | 班主任 |
| S | STUDENT | 学生 |
| R | REFEREE | 裁判（可登录，仅看本人执裁安排） |

> 权限由 `SecurityConfig` URL 规则控制（按顺序匹配，第一条命中生效），代码中无方法级注解。

#### 统一响应结构 ApiResponse

```json
{
  "code": 200,            // 200成功 / 400参数错误 / 401认证失败 / 403权限不足 / 500系统异常
  "message": "success",   // 提示信息
  "data": { ... },        // 业务数据（为 null 时不输出）
  "timestamp": 1719000000000
}
```

#### 分页约定

- 参数：`page`（**从 1 开始**）、`size`
- 默认：`page=1`；`size` 因端点而异（运动员/班级/报名 = 20，班主任运动员 = 50，个人积分 = 10）
- 分页响应结构 `PageData`：`content`、`page`、`size`、`totalElements`、`totalPages`，并附兼容别名 `records`、`total`、`list`

#### 公开接口（无需登录）

`/api/auth/login`、`/api/auth/refresh`、`/api/system/health`、`/api/setup/**`、`/swagger-ui/**`、`/api-docs/**`、导入模板（`/api/athletes/template`、`/api/system/users/template`、`/api/excel/template/**`），以及全部前端静态资源与 SPA 路由路径。

#### 文件上传

multipart 表单，参数名统一为 `file`，单文件/单请求上限 **50MB**。

#### 文件下载

导出多为 `.xlsx`（EasyExcel），秩序册 **Word 版为 `.docx`**（手写 OOXML）。统一通过 `Content-Disposition: attachment` 下载，文件名 UTF-8 编码（`filename*=UTF-8''...`），中文文件名在各类浏览器均正常。

---

### 1. 认证 Auth

前缀 `/api/auth`，6 个认证端点 + 2 个登录安全日志端点。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| POST | `/api/auth/login` | Body `{username, password}` 均必填 | 公开 | 登录：下发两个 HttpOnly Cookie；`data` 返回 `user` + `anomaly`（`abnormal/firstLogin/riskLevel/reason/browser/os/device/ip`），明文 token 字段为 `null` |
| POST | `/api/auth/logout` | Cookie（或 Bearer） | 已认证 | 登出：撤销当前 `jti` 并清除两个 Cookie |
| POST | `/api/auth/refresh` | 刷新 Cookie（可选 Query `refreshToken` 兜底） | 公开 | 刷新令牌：轮换 `jti`、撤销旧会话并重新下发 Cookie |
| POST | `/api/auth/change-password` | Body `{oldPassword, newPassword}` | 已认证 | 修改当前用户密码（撤销该用户全部会话） |
| GET | `/api/auth/profile` | — | 已认证 | 获取当前用户信息 |
| PUT | `/api/auth/profile` | Body profile 对象 | 已认证 | 更新当前用户信息 |

#### 1.1 登录安全日志 LoginLogs

前缀 `/api/auth/login-logs`，2 个端点，已认证即可访问（普通用户看本人，超管可看全部）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/auth/login-logs` | Query `limit=50`、`abnormalOnly=false`、`all=false` | 已认证 | 登录日志列表（`all=true` 仅超管可用，否则 403） |
| GET | `/api/auth/login-logs/summary` | — | 已认证 | 汇总统计：`total` / `abnormalCount` / `records` |

---

### 2. 班级 Classes

前缀 `/api/classes`，10 个端点。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/classes` | Query page=1, size=20, grade? | CT/T/SA | 分页查询班级 |
| GET | `/api/classes/{id}` | Path id | CT/T/SA | 班级详情 |
| POST | `/api/classes` | Body ClassInfo | T/SA | 创建班级 |
| PUT | `/api/classes/{id}` | Path id, Body ClassInfo | T/SA | 更新班级 |
| DELETE | `/api/classes/{id}` | Path id | T/SA | 删除班级 |
| POST | `/api/classes/import` | multipart `file` | T/SA | Excel 导入班级 |
| GET | `/api/classes/export` | — | CT/T/SA | 导出班级数据 |
| GET | `/api/classes/template` | — | CT/T/SA | 下载班级导入模板 |
| POST | `/api/classes/batch` | Body 批量参数 | T/SA | 批量创建班级 |
| PUT | `/api/classes/{id}/bind-teacher` | Path id, Body `{username}` | T/SA | 绑定班主任到班级 |

---

### 3. 运动员 Athletes

前缀 `/api/athletes`，**12 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/athletes` | Query page=1, size=20, grade?, classId?, keyword?, **registeredOnly?** | CT/T/SA | 分页查询运动员（**`registeredOnly=true` 仅返回已审核报名者**） |
| GET | `/api/athletes/ids` | Query grade?, classId?, **registeredOnly?** | CT/T/SA | 批量取运动员 id（支持 `registeredOnly` 过滤，供前端批量操作） |
| GET | `/api/athletes/{id}` | Path id | CT/T/SA | 运动员详情 |
| POST | `/api/athletes` | Body Athlete | T/SA | 创建运动员 |
| PUT | `/api/athletes/{id}` | Path id, Body Athlete | T/SA | 更新运动员 |
| DELETE | `/api/athletes/{id}` | Path id | T/SA | 删除运动员 |
| POST | `/api/athletes/batch-delete` | Body `{ids:[]}` | T/SA | 批量删除运动员（软删除） |
| POST | `/api/athletes/delete-all` | — | T/SA | 删除当前届全部运动员（软删除 + 引用保护，危险操作） |
| POST | `/api/athletes/import` | multipart `file` | T/SA | Excel 导入运动员 |
| GET | `/api/athletes/export` | — | CT/T/SA | 导出运动员数据 |
| POST | `/api/athletes/batch-generate-numbers` | Query grade?, classId? | T/SA | 批量生成号码簿 |
| GET | `/api/athletes/template` | — | 公开 | 下载导入模板 |

---

### 4. 项目 Events

前缀 `/api/events`，**16 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/events` | Query grade?, gender?, eventType? | S/CT/T/SA | 项目列表（不分页） |
| GET | `/api/events/{id}` | Path id | S/CT/T/SA | 项目详情 |
| POST | `/api/events` | Body Event | T/SA | 创建项目 |
| POST | `/api/events/batch` | Body `Event[]` | T/SA | 批量新增项目 |
| POST | `/api/events/batch-delete` | Body `{ids:[]}` | T/SA | 批量删除项目（软删除） |
| PUT | `/api/events/{id}` | Path id, Body 待更新字段 | T/SA | **部分更新（PATCH）**：只覆盖请求中出现的字段 |
| PUT | `/api/events/batch` | Body `{ids:[], patch:{...}}` | T/SA | 批量部分更新（patch 中出现的字段生效） |
| POST | `/api/events/batch-status` | Body `{ids:[], enabled}` | T/SA | 批量启用/禁用 |
| PUT | `/api/events/{id}/status` | Path id, Body `{enabled}` | T/SA | 启用/禁用项目 |
| DELETE | `/api/events/{id}` | Path id | T/SA | 删除项目 |
| POST | `/api/events/presets` | Body categoryFilter | T/SA | 获取预设项目模板 |
| POST | `/api/events/import` | multipart `file` | T/SA | Excel 导入项目 |
| GET | `/api/events/export` | — | S/CT/T/SA | 导出项目数据（Excel/CSV 布局） |
| **GET** | **`/api/events/export/json`** | — | S/CT/T/SA | **导出项目 JSON（`{type,version,exportedAt,count,defaults,events[]}` 全字段 + 默认值）** |
| **GET** | **`/api/events/template/json`** | — | S/CT/T/SA | **下载 JSON 导入模板（默认值 + 示例）** |
| **POST** | **`/api/events/import/json`** | multipart `file`(.json) | T/SA | **导入项目 JSON（全字段往返；按 `code` 覆盖/新增，返回 `{total,created,updated,success,failed,errors[]}`）** |

> ⚠️ `PUT /api/events/{id}` 与 `/api/events/batch` 为**部分更新（PATCH）**：仅请求体中显式出现的字段会被写入，
> 其余字段（含 `isTrack`、`laneCount`、`category`、`concurrency`）保持原值——因此「批量修改项目内并发」不会误伤田赛标记。

**项目关键字段**：`concurrency`（项目内并发人数：径赛留空=按道次数、田赛默认 1）、`isTrack`（是否径赛）、`laneCount`（道次）、`isTeam`/`teamSize`（团体）、`gradeGroup`（年级组）、`gender`（性别组）、`maxDurationMinutes`/`intervalMinutes`（时长与间隔）、`sortOrder`（排序号，可经 Excel「顺序号」列批量导入）、`bundleGroup`（并行捆绑组字母，可经 Excel「并行捆绑组」列批量导入）、`refereesPerGroup`（组次裁判数量：每个组次所需裁判人数，智能编排时按此数自动分配裁判；留空/0=不安排裁判）、`drawLots`（抽签：组内道次随机分配）、`defaultVenue`/`defaultVenueCode`（默认场地/场地编码）、`scoringType`/`scoringRules`（计分）。

**项目字典 JSON 往返**：`export/json` 输出**全部字段 + `defaults` 默认值块**（`eventType/isTrack/laneCount/concurrency/groupSize/refereesPerGroup/drawLots/maxDurationMinutes/intervalMinutes/needHeats/maxPerHeat/advanceCount/rankOrder/advancePercent/scoringType/sortOrder/enabled` 等），既可用于**备份/跨机迁移**，也可**导出→编辑→导入**做批量维护。`import/json` 接受完整导出结构或裸数组，按 `code` 判定：**已存在→仅覆盖 JSON 中出现的字段（安全 PATCH 语义）；不存在→新建（缺省字段用默认值）**，逐条独立、单条失败不影响其余。Excel 布局列同步扩展了「组次裁判数量 / 抽签」两列，保持 Excel 与 JSON 口径一致。

---

### 5. 报名 Registrations

前缀 `/api/registrations`，**15 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/registrations` | Query page=1, size=20, eventId?, classId?, status? | CT/T/SA | 分页查询报名 |
| GET | `/api/registrations/headcount-plan` | — | CT/T/SA | 人数累计口径：各项目实际人数、几组几道与空出边道（与编排算法同源） |
| GET | `/api/registrations/{id}` | Path id | CT/T/SA | 报名详情 |
| POST | `/api/registrations` | Body `{athleteId, eventId}` | CT/T/SA | 创建报名 |
| DELETE | `/api/registrations/{id}` | Path id | CT/T/SA | 取消报名 |
| POST | `/api/registrations/batch` | Body `{items:[{athleteId,eventId}]}` | CT/T/SA | 批量报名 |
| PUT | `/api/registrations/{id}/approve` | Path id, Body remark? | CT/T/SA | 审核通过 |
| PUT | `/api/registrations/{id}/reject` | Path id | CT/T/SA | 拒绝报名 |
| PUT | `/api/registrations/batch-approve` | Body `{ids:[...]}` | CT/T/SA | 批量通过 |
| PUT | `/api/registrations/batch-reject` | Body `{ids:[...]}` | CT/T/SA | 批量拒绝 |
| PUT | `/api/registrations/approve-all` | Body `{eventId?, classId?}`（可空） | CT/T/SA | 一键全部通过（仅处理 pending，可按项目 / 班级筛选） |
| GET | `/api/registrations/statistics` | — | CT/T/SA | 报名统计 |
| GET | `/api/registrations/export` | — | CT/T/SA | 导出报名数据 |
| POST | `/api/registrations/import-sheet` | multipart `file`, Query `source=offline` | CT/T/SA | 报名表（表格 1）导入 |
| GET | `/api/registrations/template` | — | CT/T/SA | 下载报名表导入模板 |

---

### 6. 班主任端 ClassTeacher

前缀 `/api/class-teacher`，**11 个端点**（按映射方法数计），均要求 **CT/T/SA**，业务层再按当前用户绑定班级做数据隔离。

| 方法 | 端点 | 参数 | 说明 |
|------|------|------|------|
| POST | `/api/class-teacher/import-roster` | multipart `file`, Query classId? | 导入全班名单（自动建学生账号+运动员） |
| POST | `/api/class-teacher/athlete` | Body 运动员信息 | 手动添加本班运动员 |
| GET | `/api/class-teacher/athletes` | Query page=1, size=50 | 本班运动员列表 |
| GET | `/api/class-teacher/dashboard` | — | 班主任仪表盘（统计+最近报名+赛程） |
| POST | `/api/class-teacher/register` | Body `{athleteId, eventId}` | 为运动员报名（校验性别/限项/重复） |
| DELETE | `/api/class-teacher/register/{id}` | Path id | 取消报名 |
| GET | `/api/class-teacher/registrations` | — | 本班报名列表 |
| GET | `/api/class-teacher/registrations/export` | — | 导出本班报名表 |
| GET | `/api/class-teacher/schedule` | — | 本班赛程 |
| GET | `/api/class-teacher/results` | — | 本班成绩（含总分/金银铜汇总） |
| GET | `/api/class-teacher/events` | — | 可报名项目列表（启用中） |

---

### 7. 智能编排 Arrange

前缀 `/api/arrange`，**39 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| POST | `/api/arrange/events/{eventId}` | Path eventId, Body config | T/SA | 对指定项目执行自动编排（返回含 `selfCheck` 自检报告） |
| POST | `/api/arrange/preview` | Body config | T/SA | 预览编排（不落库） |
| **GET** | **`/api/arrange/styles`** | — | S/CT/T/SA | **分组款型目录**（`class` / `snake` / `snakeSeed` / `ai` / **`plan` 规划层**，含 `label` / `description`）。前端下拉**动态渲染**，新增款型无需改前端；详见 §8.2 |
| GET | `/api/arrange/rule-scripts` | — | T/SA | 读取「自定义规则脚本」列表（形态一：规则注入 / DSL） |
| PUT | `/api/arrange/rule-scripts` | Body scripts | T/SA | 保存规则脚本列表 |
| POST | `/api/arrange/rule-scripts/test` | Body script | T/SA | 试运行一条规则脚本（返回命中的增量与错误） |
| GET | `/api/arrange/events/{eventId}` | Path eventId | S/CT/T/SA | 查看项目编排结果（含各组次裁判、预留空位） |
| PUT | `/api/arrange/events/{eventId}` | Path eventId, Body adjustments[] | T/SA | 手动调整编排 |
| PUT | `/api/arrange/{arrangementId}/lock` | Path id, Query locked | T/SA | 锁定/解锁单条编排（锁定后自动重排不覆盖） |
| DELETE | `/api/arrange/events/{eventId}` | Path eventId | T/SA | 清除该项目编排（含裁判分配、预留空位） |
| POST | `/api/arrange/batch` | Body `[eventIds]` | T/SA | 批量编排多个项目 |
| POST | `/api/arrange/events/{eventId}/rollback` | Path eventId | T/SA | 回滚编排 |
| POST | `/api/arrange/events/{eventId}/preliminary` | Path eventId, Body `{grade, gender}` | T/SA | 生成预赛编排 |
| POST | `/api/arrange/events/{eventId}/prelim-results` | Body `{grade, gender, items[]}` | T/SA | 录入预赛成绩 |
| POST | `/api/arrange/events/{eventId}/qualify` | Body `{grade, gender, advanceCount}` | T/SA | 预赛淘汰「立即计算」并生成决赛；响应回显 `quotaSource/quotaSourceText/rankOrder/rankOrderText`（名额到底按人数还是百分比生效） |
| GET | `/api/arrange/events/{eventId}/qualifiers` | Path eventId, Query grade/gender | S/CT/T/SA | 查看晋级名单 |
| **POST** | **`/api/arrange/events/{eventId}/rearrange`** | Body `{grade, gender, round}`（auto→null） | T/SA | **再次排道**：按报名实际性别逐组调 arrange 重新编排（成绩录入后调整道次/分组） |
| **GET** | **`/api/arrange/events/{eventId}/verify`** | Path eventId | S/CT/T/SA | **编排自检（对抗式校验）：`{valid, violations[], violationCount, checkedHeats}`** |
| **GET** | **`/api/arrange/events/{eventId}/reservations`** | Path eventId | S/CT/T/SA | **查看预留模拟空位** |
| **POST** | **`/api/arrange/events/{eventId}/reservations`** | Body `{grade, gender, round, heat, lane, scheduledTime, note}` | T/SA | **新增单个预留空位** |
| **POST** | **`/api/arrange/events/{eventId}/reservations/reserve`** | Body `{grade, gender, round, heat, count, scheduledTime, note}` | T/SA | **按组次自动预留 N 个空道** |
| **DELETE** | **`/api/arrange/reservations/{id}`** | Path id | T/SA | **删除预留空位** |
| **POST** | **`/api/arrange/finals/rebuild-all`** | — | T/SA | **全部预赛完成后一次性重排全部决赛** |
| **POST** | **`/api/arrange/heat-stagger`** | Query `bufferMinutes?`（默认兼项缓冲分钟数） | T/SA | **组次错开消解**：按缓冲时间自动错开兼项密集的组次 |
| **GET** | **`/api/arrange/referee-arrange-enabled`** | — | S/CT/T/SA | **查询是否启用「裁判编排」** |
| **PUT** | **`/api/arrange/referee-arrange-enabled`** | Body `{enabled}` | T/SA | **设置是否启用「裁判编排」（关闭后编排不分配裁判）** |
| GET | `/api/arrange/events/{eventId}/referees` | Path eventId | S/CT/T/SA | 查看该项目全部组次裁判分配（含姓名） |
| PUT | `/api/arrange/events/{eventId}/referees/heat` | Path eventId, Body `{grade, gender, round, heat, refereeIds[]}` | T/SA | 手工调整某组次裁判（重新自动编排会覆盖） |
| GET | `/api/arrange/events/{eventId}/export` | Path eventId | S/CT/T/SA | 导出道次表（Excel，含裁判列） |
| GET | `/api/arrange/export-all` | — | T/SA | 全量编排导出（JSON，含决赛，供 `arrange_result.json`） |
| **GET** | **`/api/arrange/referee-board`** | — | S/CT/T/SA | **裁判看板**：按裁判汇总其全部执裁安排（项目 / 时间 / 组次） |
| **GET** | **`/api/arrange/multi-event`** | Query `limit`（默认 200） | S/CT/T/SA | **一人多项**（兼项运动员）清单，供现场调度与班主任核对 |
| **GET** | **`/api/arrange/multi-event/export`** | Query `limit` | S/CT/T/SA | 一人多项清单导出（Excel） |
| GET | `/api/arrange/conflicts` | — | T/SA | 兼项冲突检测（清单 + 建议） |
| GET | `/api/arrange/conflicts/export` | — | T/SA | 兼项冲突清单导出（Excel） |
| **GET** | **`/api/arrange/co-occurrence`** | — | T/SA | **兼项统计（自动）**：`total` 运动员数 / `multiEventCount` 兼项人数 / `distribution`（1项…N项分布）/ `pairs`（项目对共现排行）/ `athletes[]`（**兼项运动员明细**：姓名、号码布、性别、班级、年级、兼项数量、项目对、报名项目）/ 可解性相关信息。教师端页面**打开即自动加载**，无按钮点击 |
| **GET** | **`/api/arrange/conflicts/statistics`** | — | T/SA | **冲突统计**：汇总「哪些项目互相撞车」（事件对 + 涉及运动员数），供取消决策 |
| **POST** | **`/api/arrange/conflicts/cancel`** | Body `{items:[{athleteId,eventId}], notifyTeacher:bool}` | T/SA | **取消某人某项目**：退报名 + 同步移出编排 + 重算冲突；`notifyTeacher=true` 触发站内信通知班主任 |
| **GET** | **`/api/arrange/conflicts/class-export`** | — | T/SA | **外通知**：按班级汇总的冲突/取消统计表 Excel，转交班主任 |

#### 7.1 裁判自动分配（smart referee assignment）

执行编排（`POST /events/{eventId}`）时，若项目 `refereesPerGroup > 0`，引擎为**每个组次**分别安排裁判，规则：

1. **数量**：每组次安排 `refereesPerGroup` 名（如立定跳远一组次 x 人 → 填 x；拔河一组 3 人 → 填 3；N 组并行仍按单组各安排，系统自动算好互不抢占）。
2. **专长优先**：裁判「专长项目」含本项目（编码或名称命中）者优先入选。
3. **负载均衡**：非专长裁判按历史被分配次数升序入选，避免个别人被连排。
4. **并行互不抢占**：同一 (项目×年级×性别×赛次) 切片内，各组次尽量不重复占用同一裁判；裁判池不足时复用并写入 `warnings[]`（如「裁判不足：…第N组次仅分配到 M 名（需 K 名）」）。
5. **落库**：结果写入 `event_referee` 表（key = event×grade×gender×round×heat），编排视图与道次表均挂载 `referees[]`（{id,name}）。
6. **手工调整**：`PUT /referees/heat` 可临时换人；重新执行自动编排会按 `refereesPerGroup` 重新分配并覆盖。

---

### 8. 赛程编排 Schedule

前缀 `/api/schedule`，**11 个端点**（按映射方法数计）。

> 权限：`GET /api/schedule/**` 允许 **S/CT/T/SA**；写操作（`auto` / `auto/async` / `plan` / `resolve-conflicts` / `save` / 清空）仅 **T/SA**。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/schedule` | — | 已认证 | 查看当前赛程 |
| POST | `/api/schedule/auto` | Body config?（可覆盖 trackSlots/fieldSlots/eventOrder/fieldGroups 等，不落库）；**`mode`**：`"rule"` 规则模式 / `"optimize"` 优化模式 / 缺省 `"optimize"` 优化模式；规则模式可选 `ruleLanePolicy` / `ruleAdvanceCount` / `ruleConflictBufferMinutes` / `ruleConflictCheckEnabled` | 已认证 | 按「并发位」模型自动编排赛程（三模式详见 [9. 项目编排（赛程编排）](FEATURES.md#9-项目编排赛程编排)）；响应含 `mode`（实际使用的模式）与 `algorithmPortfolio.rule`（观测信息） |
| **POST** | **`/api/schedule/plan`** | Body config?（与 `/auto` 同构）+ `maxBacktracks`（默认 20000）/ `maxRestarts`（默认 3） | 已认证 | **规划层预演（只读、不落库）**：秒级返回 `feasible` / `unplaced` / `unplacedKeys` / `violations`（恒为空）/ `weightedCost` + `costBreakdown` / `diagnostics` / `groupBreaks` / `extraMinutesByDay` / `assignment`。详见 [9.6 规划层预演](FEATURES.md#96-规划层预演秒级回答排不排得下卡在哪) |
| POST | `/api/schedule/auto/async` | Body config?（同 `/auto`） | 已认证 | **异步编排**：立即返回 `{taskId, progressUrl}`，前端轮询进度（规避网关/代理 30s 超时） |
| GET | `/api/schedule/progress/{taskId}` | Path taskId | 已认证 | 查询异步任务进度与阶段文案（`stage` / `percent` / `message` / `done` / `failed` / `result`） |
| GET | `/api/schedule/progress` | — | 已认证 | 最近编排任务列表（新的在前），便于排障 |
| POST | `/api/schedule/resolve-conflicts` | Body config? | 已认证 | **自动消解兼项冲突**：强制无限轮重排，目标为真实兼项冲突归零 |
| POST | `/api/schedule/save` | Body items[] | 已认证 | 手动保存赛程（整体替换） |
| **GET** | **`/api/schedule/verify`** | — | 已认证 | **赛程自检**（内置裁判）：按真实场地查重叠、按运动员查赶场、查时间自洽与时长被压过头；附「最忙的运动员 / 最紧张的场地」 |
| DELETE | `/api/schedule` | — | 已认证 | 清空赛程 |
| GET | `/api/schedule/export` | — | 已认证 | 导出赛程（Excel，含「项目内并发」列） |

> 💡 自动编排返回 `warnings[]`（如「田赛分组部分项目未能安排在同一时段」）与 `autoArrange`（径赛自动生成决赛道次的结果统计），前端会提示。

---

### 9. 成绩 Results

前缀 `/api/results`，**10 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/results` | Query eventId?, heat? | S/CT/T/SA | 成绩列表（不分页） |
| POST | `/api/results` | Body 成绩对象 | T/SA | 录入成绩 |
| PUT | `/api/results/{id}` | Path id, Body 成绩对象 | T/SA | 修改成绩 |
| DELETE | `/api/results/{id}` | Path id | T/SA | 删除成绩 |
| POST | `/api/results/import` | multipart `file` | T/SA | Excel 导入成绩 |
| POST | `/api/results/events/{eventId}/calculate-ranking` | Path eventId | T/SA | 计算项目排名 |
| GET | `/api/results/events/{eventId}/ranking` | Path eventId | S/CT/T/SA | 查看项目排名 |
| GET | `/api/results/events/{eventId}/export` | Path eventId | S/CT/T/SA | 导出项目成绩（Excel） |
| GET | `/api/results/export-all` | — | T/SA | 全量导出成绩（可再导入，覆盖全部项目） |
| GET | `/api/results/export-all-by-project` | — | T/SA | 按项目分 Sheet 导出成绩 |

---

### 10. 排名积分 Ranking

前缀 `/api/ranking`，**9 个端点**（按映射方法数计），均为 GET，要求 **S/CT/T/SA**。

| 方法 | 端点 | 参数 | 说明 |
|------|------|------|------|
| GET | `/api/ranking/team-score` | Query grade? | 团体总分 |
| GET | `/api/ranking/scoreboard` | Query grade?, includeParade=false, topN=0, byGrade=false, gender? | 合分排行（可含入场式评分、按年级 / 性别汇总） |
| GET | `/api/ranking/team-score/breakdown` | Query className(必填), grade? | 团体分项明细 |
| GET | `/api/ranking/individual-score` | Query grade?, eventId?, page=1, size=10 | 个人积分 |
| GET | `/api/ranking/records` | Query grade?, eventId? | 破纪录情况 |
| GET | `/api/ranking/events/{eventId}` | Path eventId | 单项目排名 |
| GET | `/api/ranking/individual-score/export` | — | 导出个人积分排名 |
| GET | `/api/ranking/team-score/export` | — | 导出团体总分 |
| GET | `/api/ranking/records/export` | — | 导出破纪录榜 |

---

### 11. 统计报表 Statistics

前缀 `/api/statistics`，**9 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/statistics/todo` | — | CT/T/SA | 待办统计 |
| GET | `/api/statistics/registration-progress` | — | CT/T/SA | 报名进度 |
| GET | `/api/statistics/today-schedule` | — | CT/T/SA | 今日赛程 |
| GET | `/api/statistics/registration` | — | CT/T/SA | 报名统计 |
| GET | `/api/statistics/score` | — | CT/T/SA | 成绩统计 |
| GET | `/api/statistics/progress` | Query eventId?, limit? | CT/T/SA | 跨届进步榜（最近两届同名次进步对比） |
| POST | `/api/statistics/order-book` | — | T/SA | 生成秩序册 |
| POST | `/api/statistics/result-book` | — | T/SA | 生成成绩册 |
| GET | `/api/statistics/export` | — | CT/T/SA | 导出统计数据 |

> 💡 此处 `POST /api/statistics/order-book` / `result-book` 生成 **Excel 工作簿**；秩序册 **Word(.docx)** 版与「预赛后自动生成」开关的接口在 [15. Excel 导入导出 Excel](#15-excel-导入导出-excel)。报名进度 / 满额率的数据口径见 [15. 报名进度 / 满额率统计口径](FEATURES.md#15-报名进度--满额率统计口径)。

---

### 12. 学生端 Student

前缀 `/api/student`，4 个端点，均为 GET，要求 **S/CT/T/SA**，数据按当前登录学号自动隔离。

| 方法 | 端点 | 说明 |
|------|------|------|
| GET | `/api/student/home` | 学生首页（统计+我的报名+我的赛程） |
| GET | `/api/student/events` | 项目浏览（含 isRegistered 标记） |
| GET | `/api/student/schedule` | 我的赛程 |
| GET | `/api/student/results` | 我的成绩（含名次/积分/是否破纪录） |

---

### 13. 系统设置 System

前缀 `/api/system`，**29 个端点**（按映射方法数计）。`/api/system/config/**`、`grades/**`、`meet-schedule/**`、`grade-order/**`、`arrange-rule/**` 为 T/SA（体育老师可调运动会配置）；`number-rule/**` 及用户管理 / 裁判管理 / 数据库 / 备份 / 更新下载安装相关为 SA（号码规则全局唯一，仅超级管理员可改）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/system/config` | — | T/SA | 获取全部系统配置 |
| GET | `/api/system/config/{key}` | Path key | T/SA | 获取单个配置 |
| PUT | `/api/system/config/{key}` | Path key, Body | T/SA | 更新单个配置 |
| PUT | `/api/system/config/basic` | Body 基本设置 | T/SA | 保存基本设置 |
| PUT | `/api/system/config/scoring` | Body 积分规则 | T/SA | 保存积分规则（旧接口） |
| GET | `/api/system/meet-schedule` | — | T/SA | 读取运动会日程配置（含并发位数/项目顺序/田赛分组；旧 trackMode/fieldMode 自动换算为 1~n） |
| PUT | `/api/system/meet-schedule` | Body 日程配置 | T/SA | 保存运动会日程配置 |
| GET | `/api/system/grade-order` | — | T/SA | 年级出场顺序（按 sortOrder 升序） |
| GET | `/api/system/number-rule` | — | SA | 获取号码簿规则 |
| PUT | `/api/system/number-rule` | Body 规则 | SA | 保存号码簿规则 |
| POST | `/api/system/number-rule/preview` | Body `{template, grade, className, seq, auto_pad_zero}` | SA | 预览号码生成效果 |
| POST | `/api/system/number-rule/reassign` | Body `grade?` | SA | 号码簿按名单顺序重排（覆盖：年级序→班级序→名单序，班级内从 1 重编） |
| POST | `/api/system/number-rule/generate` | Body `grade?` | SA | 号码簿按名单顺序生成（补全空缺，不覆盖已有；撞号自动顺延） |
| GET | `/api/system/arrange-rule` | — | SA | 获取编排规则 |
| PUT | `/api/system/arrange-rule` | Body 规则 | SA | 保存编排规则 |
| GET | `/api/system/scoring-rule` | — | SA | 获取积分规则 |
| PUT | `/api/system/scoring-rule` | Body 规则 | SA | 保存积分规则 |
| GET | `/api/system/app-config` | — | SA | 获取应用运行配置（端口等） |
| PUT | `/api/system/app-config` | Body 配置 | SA | 保存应用运行配置（重启生效） |
| GET | `/api/system/grades` | — | T/SA | 年级列表 |
| POST | `/api/system/grades` | Body `{name}` | T/SA | 新增年级 |
| PUT | `/api/system/grades/{id}` | Path id, Body | T/SA | 编辑年级 |
| DELETE | `/api/system/grades/{id}` | Path id | T/SA | 删除年级 |
| GET | `/api/system/health` | — | 公开 | 健康检查（`{status:"UP",...}`） |
| GET | `/api/system/health-detail` | — | SA | 健康检查详情 |
| GET | `/api/system/logs` | — | SA | 获取近期操作日志 |
| GET | `/api/system/update/check` | Query `force=false` | 公开 | 检查 GitHub Release 最新版本（60 秒缓存，`force=true` 强制刷新；离线时返回 `error` 字段而非报错） |
| POST | `/api/system/update/download` | — | SA | 下载最新 Release 的 `sports-<version>.jar` 到 `data/updates/`，按 `asset.size` 校验 |
| POST | `/api/system/update/apply` | — | SA | 安装更新：生成替换脚本并拉起，随后关闭当前 JVM，由脚本备份旧 jar、替换并自动重启 |

**自动更新说明**：`check` 返回 `currentVersion` / `latestVersion` / `updateAvailable` / `tagName` / `releaseName` / `releaseNotes` / `releaseUrl` / `publishedAt` / `assetName` / `assetSize` / `downloadUrl` / `staged` / `error`；仅当远端版本严格大于当前版本时 `updateAvailable=true`（只升不降）。`apply` 前须先 `download`（或由 `apply` 自动检查暂存包），安装期间前端轮询 `/api/system/health` 直至版本一致。

---

### 13.1 预设方案 Presets

前缀 `/api/system`，**11 个端点**，要求 **T/SA**。两类命名预设：`order-presets`（赛程项目顺序快照，可保存 / 应用 / 软删 / 恢复）与 `template-presets`（项目模板 JSON，可保存 / 应用 / 软删 / 恢复）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/system/order-presets` | — | T/SA | 顺序预设列表 |
| POST | `/api/system/order-presets` | Body `{name, note, snapshot}` | T/SA | 保存顺序预设 |
| PUT | `/api/system/order-presets/{id}` | Body 同 POST | T/SA | 更新顺序预设 |
| POST | `/api/system/order-presets/{id}/apply` | — | T/SA | 应用该顺序预设到当前届 |
| DELETE | `/api/system/order-presets/{id}` | Path id | T/SA | 删除（软删） |
| POST | `/api/system/order-presets/{id}/restore` | Path id | T/SA | 恢复已删除预设 |
| GET | `/api/system/template-presets` | — | T/SA | 模板预设列表 |
| POST | `/api/system/template-presets` | Body 模板预设 | T/SA | 保存模板预设 |
| PUT | `/api/system/template-presets/{id}` | Body 同 POST | T/SA | 更新模板预设 |
| DELETE | `/api/system/template-presets/{id}` | Path id | T/SA | 删除（软删） |
| POST | `/api/system/template-presets/{id}/restore` | Path id | T/SA | 恢复已删除预设 |

---

### 14. 用户管理 Users

前缀 `/api/system/users`，9 个端点，除模板下载外**全部仅 SA**。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/system/users` | — | SA | 用户列表 |
| GET | `/api/system/users/{id}` | Path id | SA | 用户详情 |
| POST | `/api/system/users` | Body 用户信息 | SA | 创建用户 |
| PUT | `/api/system/users/{id}` | Path id, Body | SA | 更新用户 |
| DELETE | `/api/system/users/{id}` | Path id | SA | 删除用户 |
| PUT | `/api/system/users/{id}/reset-password` | Path id | SA | 重置为默认密码 |
| POST | `/api/system/users/import` | multipart `file` | SA | Excel 导入用户 |
| GET | `/api/system/users/template` | — | 公开 | 下载用户导入模板 |
| POST | `/api/system/users/batch` | Body 批量参数 | SA | 批量创建用户 |

---

### 14.1 裁判管理 Referees

前缀 `/api/system/referees`，9 个端点，**全部仅 SA**。裁判既是「被编排的人力资源」（通过智能编排引擎按「组次裁判数量」`event.refereesPerGroup` 分配到各个组次），**也可拥有登录账号**（角色 `ROLE_REFEREE`，经 `referee.user_id` 关联），登录后进入裁判工作台查看本人执裁安排（`GET /api/referee/me`）。

**前端入口**：教师端（仅 SA 可见）「裁判管理」页（`/teacher/referees`）——列表查看、新增/编辑（姓名必填、电话、专长项目多行文本，前端按 `[,，]` 切分）、删除、Excel 导入（带 Bearer Token）、下载导入模板。

**裁判工作安排（裁判视图）**：教师端「裁判工作安排」页（`/teacher/referee-board`，T/SA 可见）——按裁判聚合其在各「项目 / 年级 / 性别 / 赛次 / 组次」的编排分配（可展开查看明细、按姓名/专长搜索、统计分配组次数与未分配裁判）。数据来自 `GET /api/arrange/referee-board`（聚合 `event_referee`）。裁判本人登录后看到的是**自己的**安排（`GET /api/referee/me`），此页为管理端汇总视图。

**批量导入中心（管理员）**：Settings →「批量创建」标签页顶部提供四类名单导入入口——**学生名单**（→ 运动员管理页，列映射预览导入 `/excel/import-with-mapping`）、**班主任名单 / 体育老师**（→「用户管理」标签页，`/api/system/users/import` + 模板）、**裁判**（→「裁判管理」页，`/api/system/referees/import` + 模板）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/system/referees` | — | SA | 裁判列表 |
| GET | `/api/system/referees/{id}` | Path id | SA | 裁判详情 |
| POST | `/api/system/referees` | Body `{name, phone?, specialties?}` | SA | 创建裁判 |
| PUT | `/api/system/referees/{id}` | Path id, Body | SA | 更新裁判 |
| DELETE | `/api/system/referees/{id}` | Path id | SA | 删除裁判（软删除） |
| POST | `/api/system/referees/import` | multipart `file` | SA | Excel 批量导入（按姓名 upsert） |
| GET | `/api/system/referees/template` | — | SA | 下载裁判导入模板 |
| **POST** | **`/api/system/referees/{id}/account`** | Path id, Body `{username?, password?}` | SA | **为某裁判开通登录账号（角色 REFEREE，默认用户名取手机号、密码 123456）** |
| **POST** | **`/api/system/referees/accounts/open-all`** | — | SA | **批量为未开通账号的裁判开通账号** |

**裁判端接口**：当前登录裁判本人的执裁安排（未绑定档案时返回 `linked=false`）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/referee/me` | — | R/T/SA | 当前登录裁判本人的执裁安排 |

**裁判实体字段**：`name`（姓名，唯一）、`phone`（电话）、`specialties`（专长项目，JSON 数组，如 `["立定跳远","拔河"]`）、`status`（active）、`userId`（关联登录账号，空=未开通）。
**专长项目 Excel 语法**：单元格可写 `[立定跳远,拔河，跳绳]`（中英文逗号混合），系统归一化为标准 JSON 落库；留空表示不限项目。
**与编排的关系**：裁判经「组次裁判数量」在智能编排中按组次自动分配，详见功能详解「8. 智能编排 ⭐ 核心」一节。

---

### 15. Excel 导入导出 Excel

前缀 `/api/excel`，**18 个端点**（按映射方法数计）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/excel/template/{type}` | Path type | 公开 | 下载指定类型模板（`multiworkbook` = 多表模板） |
| POST | `/api/excel/preview` | multipart `file` | T/SA | 导入预览（多 Sheet） |
| POST | `/api/excel/import-with-mapping` | multipart `file`, Query mapping | T/SA | 带列映射导入（单表） |
| POST | `/api/excel/multi/preview` | multipart `files`(多选), `hasHeader` | T/SA | **多表探测**：逐文件逐 Sheet 报表名/表头/判定类型/列映射/可否导入 |
| POST | `/api/excel/import-multi` | multipart `files`(多选), `hasHeader`, `sheets`(JSON 覆盖) | T/SA | **多表导入**：一个工作簿多 Sheet 或一次多个文件 |
| POST | `/api/excel/multi/reparse` | Body `sheets`(JSON 指定) | T/SA | **按指定重新解析**：按前端给定的表类型 / 列映射 / 导入开关重跑解析与预览 |
| POST | `/api/excel/multi/sheet-data` | Query `fileIndex`,`sheetIndex`,`page`,`pageSize` | T/SA | **可视化网格数据**：取某文件某 Sheet 的原始单元格（分页），供前端逐格核对 |
| POST | `/api/excel/import/athletes` | multipart `file` | T/SA | 导入运动员（兼容旧接口） |
| POST | `/api/excel/import/scores` | multipart `file` | T/SA | 导入成绩 |
| POST | `/api/excel/import/registrations` | multipart `file` | T/SA | 导入报名 |
| GET | `/api/excel/export/arrangement` | Query eventId(必填) | T/SA | 导出编排表 |
| GET | `/api/excel/export/order-book` | — | T/SA | 导出秩序册（Excel） |
| GET | `/api/excel/export/result-book` | — | T/SA | 导出成绩册 |
| GET | `/api/excel/export/order-book-docx` | — | T/SA | 导出秩序册（真实 Word .docx，含多张表格） |
| POST | `/api/excel/order-book/generate` | — | T/SA | 生成秩序册(Word)并落盘到 `data/order_book/` |
| POST | `/api/excel/order-book/generate-final` | — | T/SA | 一键生成最终秩序册（Word）并落盘 |
| GET | `/api/excel/order-book/auto` | — | T/SA | 读取「生成预赛/编排后自动生成秩序册」开关 |
| POST | `/api/excel/order-book/auto` | Body `enabled`(bool) | T/SA | 设置自动生成秩序册开关 |

> 💡 `export/order-book`（Excel 工作簿）与 `export/order-book-docx`（真实 Word 排版）为**两个独立生成引擎**，前者走 EasyExcel、后者由手写 OOXML 实现（零 POI 依赖）。Word 版结构、自动生成开关与落盘路径详见 [13. 秩序册（Word 版）生成](FEATURES.md#13-秩序册word-版生成)。

#### 15.1 项目导入模板（表格2）列说明

模板 `项目表导入模板_表格2.xlsx` 列（A→Q）：代码 / 项目 / 是否田径 / 道次 / 顺序号 / 每组次几人 / 捆绑字母 / 并行数 / 场地编码 / 性别 / 年级组 / 是否团体 / 团体人数 / 场地 / 最大用时(分) / 间隔(分) / **组次裁判数量**。

- **组次裁判数量**（`refereesPerGroup`）：每个组次（heat/组/轮）需安排的裁判人数。田赛如立定跳远一组次 5 人需 x 名裁判 → 填 x；拔河一组 3 人 → 填 3；若 N 组并行仍按单组填写，智能编排为**每组**分别安排。留空 / 0 = 该项目不安排裁判。
- **并行数**：项目内并发人数（径赛=道次、田赛=工位数、游泳=泳道数），受场地 `parallelMax` 上限约束。

#### 15.2 裁判导入模板与「专长项目」列表语法

模板 `裁判导入模板.xlsx` 列：姓名 / 电话 / 专长项目（可选）。

- **专长项目**单元格支持列表语法 `[a,b，c]`（**中英文逗号混用均兼容**，如 `[立定跳远，拔河,50米蛙泳]`），导入后统一落库为标准 JSON 数组字符串（`["立定跳远","拔河","50米蛙泳"]`），用于智能编排时按专长优先分配裁判。

#### 15.3 多表导入（一个 Excel 多张表 / 一次多个文件）

**前端入口**：教师端「① 导入报名 → 多表导入」（`/teacher/bulk-import`），三步式：选择文件 → 解析表结构 → 开始导入。

一条命令导入多张表：既可以是一个工作簿里的多个 Sheet（如把**年级 / 班级 / 全名单 / 报名表**拆成独立表），
也可以一次选中多个 .xlsx 文件。系统按「**Sheet 名 + 表头指纹**」自动识别每张表的类型，并按**依赖顺序**处理。

**三条规矩**（都有单测钉住）：

1. **按依赖顺序处理，而不是按 Sheet 物理顺序**：年级 → 班级 → 全名单 → 项目 → 报名 → 成绩。
   制表人把「报名表」排在「名单表」前面是常事，按物理顺序会让整张报名表全行失败。
2. **认不出类型的 Sheet 一律跳过并给出原因**，绝不默认按「运动员表」硬导 —— 那会把班级表写成运动员且全程不报错。
   识别优先级：**人工指定 → 表头指纹 → Sheet 名关键词 → 跳过**。
3. **逐表逐行如实计数**：成功 / 跳过(已存在) / 失败(带行号原因)。同一份工作簿可放心重跑：

| 表 | 重跑行为 | 二次导入计入 |
|----|---------|-------------|
| 年级表 / 班级表 / 运动项目表 / 报名表 | 唯一键冲突（已存在 / 已报名） | **跳过** |
| 全名单表（按学号 upsert） | 存在则**覆盖更新**、不存在则新建 | **成功**（数据被写入） |

   即「重跑不产生重复数据」是硬保证（有端到端用例验证：连导两次运动员总数不变），
   但「成功/跳过」的归类按各表的写入语义如实反映。

**多表导入调用时序**：

```mermaid
sequenceDiagram
    autonumber
    participant FE as 前端（多表导入页）
    participant API as /api/excel
    participant DB as 数据库
    FE->>API: POST /multi/preview（files, hasHeader）
    API-->>FE: 逐文件逐 Sheet：表名 / 表头 / 识别类型 / 列映射 / 可否导入
    opt 用户逐格核对
        FE->>API: POST /multi/sheet-data（fileIndex, sheetIndex, page）
        API-->>FE: 原始网格（分页）
    end
    FE->>API: POST /multi/reparse（sheets[]: 类型 + 列映射 + 是否导入）
    API-->>FE: 按指定口径重新解析的预览（不落库）
    FE->>API: POST /import-multi（files + 逐表指定）
    API->>DB: 按依赖顺序写入：年级 → 班级 → 全名单 → 项目 → 报名 → 成绩
    API-->>FE: 逐表逐行计数（成功 / 跳过 / 失败原因）
```

**表类型识别与依赖顺序**：

```mermaid
flowchart LR
    A["人工指定类型"] --> T["SheetTypeResolver 判定"]
    B["表头指纹"] --> T
    C["Sheet 名关键词"] --> T
    T -->|"命中"| M["按列别名归一<br/>主表列名 → 额外别名库 → 全局别名"]
    T -->|"无法识别"| X["跳过并给出原因"]
    M --> D["依赖排序：年级 → 班级 → 全名单 → 项目 → 报名 → 成绩"]
    D --> E["写入处理器 ExcelService.process*Row"]
```

**运动员解析双口径**：成绩 / 报名行按「号码 → 学号」顺序解析运动员，**学号非空时即使号码缺失也能正确落库**（此前只按号码，学号为空的导入会整行失败）；其余类型仍按原口径。

**支持的导入类型**（`Sheet 名` 关键词 / 表头自动识别）：

| 类型 | 建议 Sheet 名 | 表头（列序） |
|------|--------------|-------------|
| `grade` | 年级表 | 年级 / 序号 |
| `class` | 班级表 | 班级名称 / 班级编码 / 年级 / 班主任 |
| `roster` | 全名单表 | 年级 / 班级 / 姓名 / 学号 / 性别 |
| `eventsimple` | 运动项目表 | 项目代码 / 项目名称 / 每组人数 / 每批组数 / 项目类型 / 场地号 / 每批所需时间(分) / 性别 / 最大报名人数；另支持额外别名库（见下） |
| `signup` | 报名表 | 年级 / 班级 / 姓名 / 学号 / 性别 / 项目 / 组号 |
| `event` | 项目表（表格2） | 见 [15.1](#151-项目导入模板表格2列说明) |
| `score` | 成绩表 | 项目编码 / 运动员号码 / 运动员姓名 / 成绩 / 组别 / 道次 / 风速 / 备注 |
| `athlete` / `registration` / `user` | 运动员表 / 报名表(旧) / 用户表 | 见各自单表模板 |

> 模板：`GET /api/excel/template/multiworkbook` 下载**多表模板**（一个工作簿含上述前 5 张常用表 + 填写说明），
> Sheet 名与表头都按识别口径命名，照此填写即可一次导入；用不到的表整表删除即可。
> 模板不含「成绩表」（成绩在编排之后录入，样本行会引用不存在的号码而必然失败），需要时自行加一张 Sheet 即可，同样支持识别。

**逐表覆盖**（表头实在对不上时）：`import-multi` 可带 `sheets` 覆盖项（JSON 数组），
如 `[{"file":"a.xlsx","sheet":"Sheet1","type":"roster","columnMap":{"0":"grade","1":"name","2":"studentId"}}]`，
按「文件名 + Sheet 名」或「文件序号 + Sheet 序号」匹配。

**列映射口径**：自动映射为「**精确 → 最长别名**」，并按类型优先落在该类型处理器真正读取的字段上
（例如表格2 的「项目名称」落 `name`、运动项目表的「项目类型」落 `category`，不会被 `eventCode` 的短别名「项目」抢走）。

**运动项目表额外别名库**（`ExcelAliasLibrary`，独立于主别名表，新增别名只改这一处）：

| 业务列名 | 落库字段 | 说明 |
|---|---|---|
| 项目地点代码 / 项目地点编码 | `defaultVenueCode` | 同「场地号 / 场地编码」 |
| 项目地点 | `defaultVenue` | 场地显示名 |
| 组人数 | `maxPerHeat` | 决定组数/道数；>1 自动标记团体 |
| 批次组数 | `concurrency` | 同「每批组数」 |
| 批时间 | `perBatchMinutes` | 同「每批所需时间(分)」 |
| 场地容量 | `laneCount` | 径赛跑道数；显式给定时优先于「每批组数」推导 |
| 项目最大人数 | `maxParticipants` | 同「最大报名人数」 |
| 项目实际人数 | `reportedHeadcount` | 同「上报人数」 |

配合主别名表已认的「项目代码 / 项目名称 / 性别」，整套 11 列业务表头可直接自动识别并落库。
匹配顺序：主别名表精确 → 额外别名库精确 → 两表合并包含（最长优先，平局取主表）→ 全局别名。
表头指纹判定时 `headcount` 优先于 `eventsimple`，避免 3 列「人数统计表」被扩充后的运动项目表平局抢走。

手写 `sheets` 覆盖项虽然快，但「哪一列进哪个字段」要靠脑记。**多表导入设计器**把这件事摊到界面上：逐表选类型、逐列下拉点选字段、逐表勾选是否导入，改完即按这份指定重新解析，还能展开原始网格逐格核对。

#### 15.4 导出物中的裁判列

- **道次表**（`GET /api/arrange/events/{id}/export`）：分组道次名单末尾追加「裁判」列，按 (年级|性别|赛次|组次) 挂载该组次分配的裁判姓名。
- **秩序册 Excel**（`export/order-book`）：Sheet「分组道次名单」追加「裁判」列。
- **秩序册 Word**（`export/order-book-docx`）：分组与道次编排表末尾追加「裁判」列。
- 三者数据同源：均来自 `event_referee` 表，重新执行自动编排后会随之刷新。

---

### 16. 数据库备份 Backup

前缀 `/api/backup`，4 个端点，**全部仅 SA**。

| 方法 | 端点 | 参数 | 说明 |
|------|------|------|------|
| GET | `/api/backup/list` | — | 备份文件列表 |
| POST | `/api/backup/now` | — | 立即手动备份 |
| DELETE | `/api/backup/{fileName}` | Path fileName | 删除备份文件 |
| GET | `/api/backup/download/{fileName}` | Path fileName | 下载备份文件 |

---

### 17. 数据库迁移 DbMigration

前缀 `/api/db-migration`，5 个端点，**全部仅 SA**。支持 SQLite ↔ MySQL ↔ PostgreSQL 在线热迁移，无需重启；目标库类型 `mysql` / `postgres` / `sqlite`。

| 方法 | 端点 | 参数 | 说明 |
|------|------|------|------|
| GET | `/api/db-migration/current` | — | 当前数据库信息 |
| GET | `/api/db-migration/targets` | — | 支持的目标数据库类型 |
| POST | `/api/db-migration/test` | Body target | 测试目标库连接 |
| POST | `/api/db-migration/start` | Body target | 启动迁移（异步） |
| GET | `/api/db-migration/progress/{taskId}` | Path taskId | 查询迁移进度 |

---

### 18. 建站向导 Setup

前缀 `/api/setup`，3 个端点，**全部公开**，但安装完成后 `install` / `check-db` 由业务层锁定（返回 403）。

| 方法 | 端点 | 参数 | 说明 |
|------|------|------|------|
| GET | `/api/setup/status` | — | 查询安装状态（前端据此决定是否进向导） |
| POST | `/api/setup/check-db` | Body 数据库连接参数 | 测试数据库连接（已安装则 403） |
| POST | `/api/setup/install` | Body `{siteName, dbType, ...}` | 执行安装（一次性，已安装则 403） |

---

### 19. 入场式评分 ParadeScore

前缀 `/api/parade-score`，5 个端点，均要求 **T/SA**。用于入场式 / 队列评分维护（独立计分，不并入项目成绩排名）。

| 方法 | 端点 | 参数 | 说明 |
|------|------|------|------|
| GET | `/api/parade-score` | Query grade? | 评分列表（可按年级筛选） |
| POST | `/api/parade-score` | Body `items[]` | 批量保存评分 |
| POST | `/api/parade-score/import` | multipart `file` | Excel 导入评分 |
| DELETE | `/api/parade-score/{id}` | Path id | 删除单条评分 |
| DELETE | `/api/parade-score` | Query grade? | 清空评分（可按年级） |

---

### 20. 届 / 运动会 Meets

前缀 `/api/meets`，8 个端点，要求 **T/SA**。运动会作为数据库一等公民：可创建多届、一键切换当前届，成绩 / 报名 / 入场式评分均绑定届次（历史数据自动归并默认届）；运动员的「当前年级 / 年份码 / 校验号 / 毕业标记」按当前届实时推算。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/meets` | — | T/SA | 届次列表（按年份降序、届次降序） |
| GET | `/api/meets/active` | — | T/SA | 当前启用届次 |
| GET | `/api/meets/current` | — | T/SA | 当前届次（与 active 同义，供前端 appStore 拉取） |
| POST | `/api/meets` | Body SportsMeet | T/SA | 创建届次（系统自动拼接名称「第X届Y季节运动会」） |
| PUT | `/api/meets/{id}` | Path id, Body 待更新字段 | T/SA | 编辑届次（部分更新） |
| POST | `/api/meets/{id}/activate` | Path id | T/SA | 设为当前届（同时取消其它届的 active） |
| DELETE | `/api/meets/{id}` | Path id | T/SA | 删除届次 |
| POST | `/api/meets/recompute-graduation` | — | T/SA | 立即按各运动员「毕业年份 vs 当前届年份」重算毕业标记 |

**SportsMeet 关键字段**：`edition`（届次，如 3）、`season`（季节，**自由文本**，如 秋季 / 春季 / 运动会 / 田径运动会）、`year`（年份）、`name`（自动拼接：`第{edition}届{season}运动会`）、`location`（地点）、`active`（是否当前届）、`startDate` / `endDate` / `remark`。

> 💡 前端入口：体育老师端「届 / 运动会」页（`/teacher/meets`）——列表 / 新建 / 编辑 / 设为当前届 / 删除；启动会经 `MeetDataInitializer` 自动保证至少存在一个默认届（第 1 届 / 秋季 / 本年 / 启用）。

---

### 21. 行政时间保护 Protections

前缀 `/api/protections`，4 个端点，要求 **T/SA**（体育老师 / 超级管理员）。「规避时间」三类：`GLOBAL`（全校统一避让时段，硬约束切分时间窗）、`TEACHER`（班主任个人不可用时段，其班级项目避让）、`REFEREE`（裁判个人不可用时段，执裁时跳过）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/protections` | — | T/SA | 列出全部规避时间 |
| POST | `/api/protections` | Body `{targetType, targetId?, day, startTime, endTime, reason, enabled?}` | T/SA | 新增规避时间 |
| PUT | `/api/protections/{id}` | Path id, Body 同上（部分更新） | T/SA | 更新规避时间 |
| DELETE | `/api/protections/{id}` | Path id | T/SA | 删除规避时间 |

**字段**：`targetType`∈{GLOBAL,TEACHER,REFEREE}；`targetId`：TEACHER/REFEREE 时填对应用户/裁判 id，GLOBAL 留空；`day`：受保护日序（1=第 1 天，GLOBAL 切分所有天可填 -1 或逐天建多条）；`startTime`/`endTime`：当日 `HH:mm`（如 `09:00`/`10:30`）；`reason`：备注（闭幕式/大会/临时 unavailable 等）。

> 编排接入：GLOBAL→切分时间窗（整段不可排）；TEACHER→按项目黑名单（其班级项目避让）；REFEREE→`assignReferees` 前排除受保护裁判。详见 [9.3 行政时间保护](FEATURES.md#93-行政时间保护规避时间)。

---

### 22. 通知 Notifications

前缀 `/api/notifications`，4 个端点，要求 **已认证**（站内信，按当前登录用户隔离）。班主任 / 教师 / 裁判三端布局顶部铃铛实时拉取未读角标。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/notifications` | — | 已认证 | 当前用户站内信列表（含已读/未读标记、类型、标题、内容） |
| GET | `/api/notifications/unread-count` | — | 已认证 | 未读数量 `{count}`（铃铛角标用） |
| PUT | `/api/notifications/{id}/read` | Path id | 已认证 | 标记单条已读 |
| PUT | `/api/notifications/read-all` | — | 已认证 | 全部标记已读 |

**触发场景**：取消某人某项目（`notifyTeacher=true` 时定向班主任）、冲突消解、裁判因保护时段被跳出执裁等事件由后端 `NotificationService.notifyUser/notifyRole` 写入，前端 `NotificationBell` 轮询 `/unread-count` 显示角标。

---

### 23. 审计日志 Audit

前缀 `/api/audit`，1 个端点，**仅 SA/T**。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/audit/logs` | Query `action?`, `limit=100` | SA/T | 查询审计日志（按操作类型筛选，返回最近 `limit` 条） |

> 记录点：编排自动 / 保存 / 清空（`SCHEDULE_AUTO` / `SAVE` / `CLEAR`）、报名审核、成绩录入、裁判调整（`ARRANGE_REFEREE_ADJUST`）等；详见 [17. 审计日志](FEATURES.md#17-审计日志audit)。

---

### 24. 场地管理 Venues

前缀 `/api/venues`，5 个端点，要求 **T/SA**（体育老师 / 超级管理员）。场地即编排「并行上限」的数据来源（详见 [16. 场地管理](FEATURES.md#16-场地管理venue)）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/venues` | — | T/SA | 全部场地列表 |
| GET | `/api/venues/enabled` | — | T/SA | 仅启用场地列表 |
| POST | `/api/venues` | Body `Venue{code,name,type,parallelMax?,capacity?,sortOrder?,enabled?}` | T/SA | 新增场地（`code` 唯一） |
| PUT | `/api/venues/{id}` | Path id, Body 部分字段 | T/SA | 更新场地（部分更新） |
| DELETE | `/api/venues/{id}` | Path id | T/SA | 删除场地（软删除） |

**字段**：`code`（编码，唯一，如 `TRACK-01` / `FIELD-A`）、`name`（名称）、`type`（track/field/pool/other）、`parallelMax`（该场地并发位数，1=串行，n=并行）、`capacity`、`sortOrder`、`enabled`。

> 项目通过 `defaultVenueCode` 绑定场地，从而受 `parallelMax` 约束；赛程「并数」上限由「径赛主场地 + 田赛场地数」决定。

---

### 25. 自定义项目 CustomProject

前缀 `/api/custom-project`，3 个端点，要求 **T/SA**。入场式 / 队列等非竞赛展示项目区（不进入成绩排名）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/custom-project` | — | T/SA | 自定义项目列表 |
| POST | `/api/custom-project` | Body `{id?, code?, name, type?, sortOrder?, countInTotal?}` | T/SA | 保存（创建 / 更新） |
| DELETE | `/api/custom-project/{id}` | Path id | T/SA | 删除 |

---

### 26. 实时协作 Collaboration

前缀 `/api/collaboration`，2 个端点，**已认证**即可访问（轻量轮询，非 WebSocket / SSE，部署零额外配置）。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/collaboration/version` | — | 已认证 | 当前全局赛程版本号（前端初次握手） |
| GET | `/api/collaboration/events` | Query `since=0` | 已认证 | 拉取版本号 > `since` 的增量事件（事件环仅保留最近 200 条） |

> 设计：打开编排页记录当前版本号，每隔几秒 `events?since=版本号`，一旦拿到他人改动即提示「赛程已被 XXX 更新」并刷新视图，**冲突在保存前暴露**。详见 [18. 实时协作](FEATURES.md#18-实时协作collaboration)。

### 27. 秩序册 OrderBook

前缀 `/api/order-book`，17 个端点。写操作（目录 / 细则 / 导出）限 **T/SA**，
只读预览（`/layout`、`/preview`）已认证即可。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/order-book/sections` | Query `meetId` | T/SA | 目录树（含未启用的，供设计器编辑） |
| POST | `/api/order-book/sections/ensure-default` | — | T/SA | 铺默认五个系统级目录（幂等） |
| POST | `/api/order-book/sections` | Body `meetId`,`parentId`,`title`,`level` | T/SA | 新增目录 |
| PUT | `/api/order-book/sections/{id}` | Body `title`,`enabled`,`sortOrder` | T/SA | 改标题 / 启停 |
| POST | `/api/order-book/sections/{id}/move` | Body `{dir, meetId}`（`dir` 为 ±1） | T/SA | 同父内排序调整 |
| DELETE | `/api/order-book/sections/{id}` | — | T/SA | 软删目录（连带收口其下细则，可恢复） |
| POST | `/api/order-book/sections/{id}/restore` | — | T/SA | 恢复被软删的目录 |
| GET | `/api/order-book/entries` | Query `sectionId` | T/SA | 某目录的细则列表 |
| POST | `/api/order-book/entries` | Body `sectionId`,`title`,`kind`,`sourceKey`,`contentType`,`content` | T/SA | 新增细则 |
| PUT | `/api/order-book/entries/{id}` | Body 同上 | T/SA | 修改细则 |
| POST | `/api/order-book/entries/{id}/move` | Body `{dir}`（±1） | T/SA | 同目录内排序调整 |
| DELETE | `/api/order-book/entries/{id}` | — | T/SA | 软删细则（可恢复） |
| POST | `/api/order-book/entries/{id}/restore` | — | T/SA | 恢复被软删的细则 |
| GET | `/api/order-book/layout` | Query `meetId` | 已认证 | 整本秩序册的结构树（含未启用） |
| GET | `/api/order-book/layout/enabled` | Query `meetId` | 已认证 | 只含启用节点的树 |
| GET | `/api/order-book/preview` | Query `grade`（可选） | 已认证 | **Word 在线预览**（`text/html`，iframe `srcdoc` 渲染） |
| GET | `/api/order-book/preview/docx` | Query `grade`（可选） | T/SA | 下载 `.docx`（与预览同源渲染） |

> 预览接口返回的是**渲染后的完整 HTML 文档**（A4 版式 + 打印样式），不是 JSON；
> 前端用 `srcdoc` 内联，因为 iframe 的子请求不会带上登录态。详见 [22. 秩序册设计器](FEATURES.md#22-秩序册设计器自定义目录--细则--word-在线预览)。

---

### 28. 多表导入重新解析（Excel multi reparse）

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| POST | `/api/excel/multi/reparse` | Body `sheets[]` = `{fileIndex,sheetIndex,type,columnMap,include}` | T/SA | 按前端指定重新解析（不落库，只出预览） |
| POST | `/api/excel/multi/sheet-data` | Query `fileIndex`,`sheetIndex`,`page`,`pageSize` | T/SA | 取某文件某 Sheet 的原始网格（分页） |

> 与 [15. 15. Excel 导入导出](#15-excel-导入导出-excel) 的 `import-multi` 关系：
> **`multi/reparse` 只解析不落库**，`import-multi` 才真正写入；两者的「表 → 类型 → 列映射」使用完全同一套口径，
> 所以「预览怎么显示，导入就怎么写」。详见 [21. 多表导入](FEATURES.md#21-多表导入按表指定后重新解析可视化列映射--网格预览)。

---

---

### 29. 大语言模型助手 LLM

前缀 `/api/llm`，6 个端点；`T/SA` 表示体育老师与超管（SaaS 租户管理员继承教师权限），`SA` 仅超管。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/llm/status` | — | T/SA | 查询配置状态（密钥脱敏） |
| PUT | `/api/llm/config` | Body `{enabled, baseUrl, apiKey?, model, temperature, maxTokens, timeoutSeconds, excelMaxRows}` | SA | 保存 OpenAI 兼容连接配置 |
| GET | `/api/llm/prompts` | — | T/SA | 查询全部场景系统提示词与自定义覆盖 |
| PUT | `/api/llm/prompts/{scene}` | Body `{prompt}`（空串恢复内置） | SA | 保存指定场景系统提示词 |
| POST | `/api/llm/assist` | multipart `{scene, question, extraContext?, excel?}` | T/SA | SSE 流式辅助（`data: {"delta":"..."}`），支持 Excel 上下文 |
| POST | `/api/llm/markdown-to-word` | Body `{markdown, title}` | T/SA | Markdown 转 Word `.docx` |

场景：`schedule-assist`（辅助编排）/ `brochure-edit`（秩序册改写）/ `general`（通用问答）。


---

### 30. 数据一致性校验 Validate

前缀 `/api/validate`，1 个端点，要求 **T/SA**。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/validate/report` | — | T/SA | 数据一致性校验报告（孤儿引用 / 缺失 `meet_id` / 重复数据等） |

---

### 31. 球赛赛制 Tournament / Ball

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| POST | `/api/tournament/generate` | Body `{teams[], format?, groups?, ...}`（`format` 可为 `round_robin` / `elimination` / `hybrid` / `volleyball` / `auto`） | 已认证 | 生成赛制结构；`format` 缺省或 `auto` 时按规则选制（`hybrid`） |
| POST | `/api/ball/arrange` | Body `{teams[], format?, groups?, ...}`（`format=auto` 由规则决定赛制（`hybrid`）） | 已认证 | 球类赛程编排：循环赛 / 淘汰赛 / 混合赛制 / 排球赛，可落为时间槽 |
| POST | `/api/ball/resecond` | Body `{matches[], format?, groups?, advancePerGroup?, doubleLeg?}` | 已认证 | 保持对阵关系不变，重新分配天次 / 时段 / 起止时间 / 场地 |
| POST | `/api/ball/formats` | — | 已认证 | 支持的赛制列表（`group` 小组赛 / `round_robin` 循环赛 / `knockout` 淘汰赛 / `hybrid` 混合赛制） |

---

### 32. 其他接口约定

- **自动更新**：`GET /api/system/update/check` 公开，`POST /download` / `POST /apply` 仅 SA（见 §13）。
- **数据库迁移**：目标类型 `mysql` / `postgres` / `sqlite`（见 §17 与 [DATABASE.md](DATABASE.md)）。
- **图表**：主业务流程、核心编排算法抽象、迁移时序、状态机、甘特图、分支图等见 [DIAGRAMS.md](DIAGRAMS.md)。

---

### 33. SaaS 组织管理 Organizations

前缀 `/api/saas/organizations`，4 个端点；仅 `sports.saas.enabled=true` 时可用。组织表显式保留 `region_code`（组织代码）与 `unit_code`（单位代码）两列。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/organizations` | — | SA/RA/UA | 组织列表（超管全部、地区看本地区及全部下级、单位看自己），含 `regionCode` / `unitCode` / `leagueEnabled` |
| POST | `/api/saas/organizations/apply` | Body `{code, name, level, parentId?, parentCode?, contact?, remark?}` | 已认证 | 申请地区/单位组织，自动落库组织代码与单位代码，默认 `PENDING` |
| POST | `/api/saas/organizations/{id}/review` | Body `{approve, reason?}` | SA/RA | 超管审核全部；区域管理员审核本地区下属单位 |
| POST | `/api/saas/organizations/{id}/league` | Body `{leagueEnabled, leagueMeetId?}` | SA/RA | 地区组织联赛开关（超管或本地区管理员） |

---

### 34. SaaS 地区导出 Exports

前缀 `/api/saas/exports`，7 个端点；脱托管链路：地区申请 → 服务器管理员审核 → 按申请组织范围生成 → 申请组织下载。导出包仅含本组织及下属单位的数据库脚本与本组织日志 + `manifest.json`，默认有效期 14 天并自动清理；服务器管理员不代申请、不下载地区数据。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/exports` | — | SA/RA/UA | 申请列表（超管全部、地区仅本组织） |
| POST | `/api/saas/exports` | Body `{format: SQLITE | MYSQL}` | RA | 地区申请导出自身组织范围（忽略伪造的 organizationId） |
| POST | `/api/saas/exports/{id}/review` | Body `{approve, reason?}` | SA | 审核通过 / 驳回 |
| POST | `/api/saas/exports/{id}/generate` | — | SA | 按申请组织范围同步生成数据库脚本+本组织日志压缩包 |
| POST | `/api/saas/exports/{id}/generate-async` | — | SA | 提交异步生成任务，返回 `taskId` 供 `/api/saas/tasks/{id}` 轮询 |
| GET | `/api/saas/exports/{id}/download` | — | RA | 申请组织下载未过期压缩包（其他组织与超管均拒绝） |
| GET | `/api/saas/exports/logs` | — | SA/RA/UA | 日志清单（超管全量分层归档，地区仅本组织相关日志行） |

---

### 35. SaaS 地区入驻 Onboarding

前缀 `/api/saas/onboarding`，4 个端点；仅当前数据库为 MySQL / PostgreSQL 时允许上传，SQLite 保留但禁用。上传包须通过 zip slip、白名单、magic、本系统 schema 签名与可选防病毒扫描。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/onboarding/capabilities` | — | SA/RA/UA | 查询当前数据库是否允许入驻上传 |
| GET | `/api/saas/onboarding` | — | SA/RA/UA | 入驻申请与扫描摘要列表 |
| POST | `/api/saas/onboarding` | multipart `{file, organizationCode, organizationName?, contact?}` | RA | 地区托管自身组织代码的数据库压缩包并执行安全扫描（其他组织代码拒绝） |
| POST | `/api/saas/onboarding/{id}/review` | Body `{approve, reason?}` | SA | 审核通过后按白名单重打包归档 |

---

### 36. SaaS 异步任务 Tasks

前缀 `/api/saas/tasks`，2 个端点；跟踪导出包生成、入驻扫描等异步任务状态与进度。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/tasks` | — | SA/RA/UA | 任务列表（超管全部、地区本组织），含 `status` / `progress` / `message` |
| GET | `/api/saas/tasks/{id}` | — | SA/RA/UA | 查询单个任务进度（`PENDING` / `RUNNING` / `SUCCESS` / `FAILED`） |

---

### 37. SaaS 服务器总览 Overview

前缀 `/api/saas/overview`，1 个端点，仅 SA。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/overview` | — | SA | 聚合服务运行（版本/运行时长/JVM/磁盘）、数据库（类型/表数/核心表行数/连接地址脱敏）、组织统计与代码、导出下载请求、异步任务、入驻上传扫描与日志归档 |

---

### 38. SaaS 地区工作台 Region Overview

前缀 `/api/saas/region-overview`，1 个端点，仅 RA/SA；只返回本地区单位、联赛、导出与入驻态，不暴露服务器运行与数据库信息。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/region-overview` | — | RA/SA | 聚合本地区组织代码、下属单位清单、联赛届、导出申请、入驻上传与异步任务 |

---

### 39. SaaS 地区联赛 Leagues

前缀 `/api/saas/leagues`，2 个端点；地区管理员决定是否举办跨单位联赛，开启后建立并激活联赛届，直接进入编排逻辑。

| 方法 | 端点 | 参数 | 权限 | 说明 |
|------|------|------|------|------|
| GET | `/api/saas/leagues` | — | SA/RA | 可见地区组织的联赛配置与下属单位数 |
| POST | `/api/saas/leagues/start` | Body `{regionOrgId?, leagueName?, season?, location?}` | SA/RA | 创建或复用联赛届并激活为当前届，返回 `meetId` / `arrangeUrl` / 参与单位清单 |

> 权限缩写：`SA`=`ROLE_SUPER_ADMIN`，`RA`=`ROLE_REGION_ADMIN`，`UA`=`ROLE_UNIT_ADMIN`，`T`=`ROLE_TEACHER`。
