# 🚢 部署指南

> JAR 运行、端口与绑定地址、反向代理子路径部署、数据库热迁移与硬件建议。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

### JAR 运行

```bash
# 默认 SQLite（零配置）
java -jar sports-3.2.4.jar

# 生产数据库（MySQL / MariaDB / PostgreSQL，三选一）：账号密码走环境变量 MYSQL_* / POSTGRES_*
java -jar sports-3.2.4.jar --spring.profiles.active=mysql
java -jar sports-3.2.4.jar --spring.profiles.active=mariadb    # MariaDB 11.x 使用官方 mariadb-java-client 驱动
java -jar sports-3.2.4.jar --spring.profiles.active=postgres   # 需先 CREATE DATABASE sports_meet OWNER sports
java -jar sports-3.2.4.jar --spring.profiles.active=h2         # 嵌入式 H2 文件库（MODE=MySQL），数据在 ./data/sports_meet.mv.db

# 开启 SaaS 三级租户（四身份登录入口与三套独立管理台、地区导出审核、入驻上传扫描）
# 默认关闭，登录页显示原版四类角色入口，供单位或个人单机构部署使用
# 开启后默认账号：super/super123（服务器）、root/root123（地区）、admin/admin123（单位/原运动会）
java -jar sports-3.2.4.jar --sports.saas.enabled=true

# 自定义端口 + 绑定地址（推荐写法）
java -jar sports-3.2.4.jar --app.port=8899 --app.host=::

# 等价的 Spring 标准写法
java -jar sports-3.2.4.jar --server.port=9090

# 内置帮助页（端口 / 网口 / 数据库选型 / .env 说明）：只打印并退出，不启动 Web 服务
java -jar sports-3.2.4.jar -h        # 亦可 --help / -? / /?

# 后台运行
nohup java -jar sports-3.2.4.jar --app.port=8899 > app.log 2>&1 &
```

### ⬆️ GitHub Release 自动更新

推荐始终用根目录的 `start.ps1` / `start.bat` 启动（而不是直接 `java -jar`），即可获得启动前自动拉取最新版的能力：

```powershell
.\start.ps1                 # 启动前自动检查并拉取 GitHub Release 最新正式版
.\start.ps1 -NoUpdate       # 本次跳过更新检查
.\start.ps1 -Port 8899      # 指定端口并自动更新
```

- **只升不降**：远端版本严格高于本地 jar 时才下载替换，避免把本地新版回退到旧 Release；
- **先备份后替换**：旧 jar 备份到 `data/updates/backup/`，下载包与替换脚本在 `data/updates/`；
- **失败不阻断启动**：离线、GitHub 限流或代理异常只输出一行提示，继续用本地 jar 启动；
- **关闭开关**：在 `data/app-config.json` 设 `"autoUpdate": false`；
- **更新接口**：`/api/system/update/**` 仅服务器管理员可调用，前端所有角色不展示检查更新入口；
- **自定义源 / 代理**：后端可在 `application.yml` 配 `sports.update.{enabled,repo,api-url,proxy}`；启动脚本支持 `SPORTS_UPDATE_API_URL` 环境变量（内网镜像或离线验证）。

### 🔄 更换服务端口与绑定地址（优先级从高到低）

| 方式 | 操作 | 生效方式 |
|------|------|----------|
| ① 命令行参数 | `java -jar sports-3.2.4.jar --app.port=8899 --app.host=::`<br>`.\start.ps1 -Port 8899 -Host ::` / `start.bat --app.port=8899`<br>（也可用标准 `--server.port=9090`） | 立即（本次运行） |
| ② 环境变量 | `SERVER_PORT=9090 java -jar sports-3.2.4.jar`（Linux/macOS）<br>`$env:SERVER_PORT="9090"; java -jar ...`（PowerShell） | 立即（本次运行） |
| ③ 配置文件 | 编辑 `data/app-config.json`：`{"port": 9090, "host": "::"}` | 重启后生效 |
| ④ 界面操作 | 登录后 **系统设置 → 基本设置 → 服务端口** → 保存 → 重启应用 | 重启后生效 |

**说明：**
- 未做任何配置时默认端口为 **8080**、绑定全部网卡（0.0.0.0 / ::）。
- `--app.host` 支持 IPv4 / IPv6 与通配地址：`0.0.0.0`、`::`（IPv6 全网卡，兼容 IPv4）、`127.0.0.1` / `::1`。
- `data/app-config.json`、`sports_meet.db` 均相对**项目根目录**解析，请用根目录下的启动脚本或先 `cd` 到根目录。

### 🌐 反向代理子路径部署（如 `/sportmg/` 帽子）

系统原生支持挂在任意反向代理（cpolar / ngrok 子域隧道、nginx 子路径帽子等）下，**开箱即用、零额外配置**。关键设计：

- **前端路由采用 hash 模式**（`/#/login`、`/#/teacher/dashboard`）：浏览器地址中的路由部分在 `#` 之后，**永远不会发送到服务器**。因此无论反向代理是子域（`https://xxx.cpolar.cn`）还是子路径（`http://host/sportmg/`），后端只收到 `/` 或 `/sportmg/`，无需任何 `try_files` / `rewrite` 重写规则，从根上杜绝了"历史模式下深链刷新被误判为 SPA 路由导致白屏"的问题。
- 前端资源（js/css）采用相对路径构建；API 请求基于当前 URL 实时推断前缀（`/api` 或 `/sportmg/api`），后端内置「智能前缀剥离」过滤器，自动兼容两种转发形态。

> 💡 **cpolar / ngrok 用户**：直接把隧道指向本服务端口即可（如 `cpolar http 8899`），用分配的 `https://xxx.cpolar.cn` 访问，无需任何额外设置。若需挂到主站子路径（如 `/sportmg/`），也只需常规 `proxy_pass`，同样无需改写。

**形态 A：保留帽子转发**（推荐，后端收到 `/sportmg/...`，由后端智能剥离）

```nginx
location /sportmg/ {
    proxy_pass http://127.0.0.1:8080;          # 不带尾部斜杠 = 保留前缀
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
}
```

**形态 B：剥掉帽子转发**（后端收到 `/login`、`/api/...` 干净路径）

```nginx
location /sportmg/ {
    proxy_pass http://127.0.0.1:8080/;         # 带尾部斜杠 = 剥离前缀
    proxy_set_header Host $host;
    ...
}
```

两种形态下浏览器地址均保持 `http://host/sportmg/#/login` 形态（hash 模式），路由、资源、API 全部自适应；无反向代理时直接访问 `http://localhost:8080` 行为完全一致（地址为 `http://localhost:8080/#/login`）。访问 `http://host/sportmg/` 或 `http://localhost:8080/` 会自动进入登录/安装向导页。


**形态 C：HTTPS 反向代理（cpolar / nginx SSL）** —— 注意这一档和上面两档不是互斥关系，
它管的是「加密入口 + 转发头」，子路径帽子可以照常叠加使用。

```nginx
location / {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;   # 关键：把 https 告诉后端
    proxy_set_header X-Forwarded-Host $host;
    proxy_set_header X-Forwarded-Port $server_port;
}
```

后端已内置两处配套配置（`application.yml` + `SecurityConfig`），**升级后无需手动加**：

1. `server.forward-headers-strategy: FRAMEWORK` —— 识别 `X-Forwarded-*`，
   让 Spring 眼里的 scheme/端口跟着代理走（否则后端永远自认 `http://x:8080`）。
2. 显式 `CorsConfigurationSource`（允许源用 pattern `*`、暴露 `Authorization` 头）——
   原先是 `.cors(cors -> {})`（空配置）。

> ⚠️ **踩过的坑：挂到 https 代理后面白屏，直连 `http://localhost:8080` 却完全正常。**
> 根因很隐蔽：构建产物里 `<script type="module" crossorigin>` / `<link rel="stylesheet"
> crossorigin>` 会让浏览器**连同源的 JS/CSS 请求也带上 `Origin` 头**（普通 XHR 同源请求不带）。
> 本机直连时，Spring 眼里的请求地址与 `Origin` 天然同源，`DefaultCorsProcessor` 走
> `isSameOriginRequest` 直接放行；一挂到 `https://xxx.cpolar.cn` 后面，Origin 是 `https://...`、
> 而 Spring 眼里的还是 `http://...:8080`（第 1 条没开时），两者被判为跨源 → `CorsFilter`
> 直接 403 → **index.html 能回来、但 `assets/*.js` 与 `assets/*.css` 全 403 → 整页白屏**。
> 所以表现是"接口没问题、页面一片白"，且只在代理场景复现，直连测不出来。
> 两条配置一起上（forward-headers + 显式 CORS）后，`https` 入口首屏、`#/loading`、
> 点击进入系统 → 登录页 → 接口调用全链路均正常。
> 自检：`curl -k -H "Origin: https://域名" https://代理入口/assets/xxx.js` 应返回 `200`
> 并带 `Access-Control-Allow-Origin`（修复前是 `403`）。

**隧道/反向代理排障速查（先按症状对号入座，再动手）**

| 症状 | 根因 | 处置 |
|------|------|------|
| 入口 `502` / 隧道打不开 | **隧道指向的端口上没有服务在监听**。cpolar 日志里会出现 `Failed to open private leg http://localhost:XXXX: connectex: ... actively refused` | 确认服务已启动，且 `netstat -ano \| findstr :XXXX` 能看到 LISTENING；端口以 `data/app-config.json` 的 `port` 为准（`start.ps1 -Port` 可临时改） |
| 首屏能开、页面一片白，接口正常 | `assets/*.js` / `*.css` 被 CORS 拦成 403 | 本项目已内置修复；确认升级到含 `forward-headers-strategy` 的版本 |
| 接口 401 / 登录后反复掉线 | 代理吞了 `Authorization` 头 | nginx 加 `proxy_set_header Authorization $http_authorization;` |
| 局域网内其它机器访问不了本机端口 | Windows 防火墙未放行 JVM 入站（默认拦） | 管理员 PowerShell：`New-NetFirewallRule -DisplayName "sports-8080" -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow` |
| 隧道地址变了打不开 | cpolar 免费/基础套餐每次重启会换域名 | 从 cpolar 面板或日志 `NewTunnel ... "Url":"https://xxx"` 取当前域名 |

三条自检命令（把 `<入口>` 换成隧道/代理地址）：

```bash
curl -k -o /dev/null -w "%{http_code}\n" https://<入口>/                                  # 应 200（502=服务没起）
curl -k -o /dev/null -w "%{http_code}\n" -H "Origin: https://<入口>" https://<入口>/assets/index-xxx.js   # 应 200（403=CORS 没生效）
netstat -ano | findstr :8080                                                              # 应有 LISTENING
```

> 💡 cpolar 用户注意：隧道配置的 `addr` 端口必须与实际监听端口一致。本项目 jar 默认 **8080**，
> 若你把服务跑在别的端口（例如 `start.ps1 -Port 8899`），就要同步改 cpolar 隧道配置里的
> `addr`，否则隧道会一直 502。

**缓存策略**（防"升级后浏览器仍用旧壳"）：`index.html` 与 SPA 回退路径强制 `no-store`，`/assets/**` 带内容哈希的资源长缓存 1 年（升级后文件名自动变化）。

### 🔄 数据库迁移（SQLite ↔ MySQL）

管理员登录后进入 **系统设置 → 数据库迁移**：

1. 选择目标数据库类型（MySQL）并填写连接信息
2. 点击「测试连接」验证
3. 启动迁移（异步执行），实时查看进度
4. 迁移完成后自动切换，**全程无需重启服务**

### 硬件建议

| 规模 | 参赛人数 | CPU | 内存 |
|------|:---:|:---:|:---:|
| 小型 | <500 | 2核 | 2GB |
| 中型 | 500-1500 | 4核 | 4GB |
| 大型 | 1500+ | 4核+ | 8GB |
