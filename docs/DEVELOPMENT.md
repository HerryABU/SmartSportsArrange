# 🔧 项目脚本与开发指南

> 构建 / 启动脚本、发布包（嵌入式版 / 外置模型版）、手动编译、前端开发模式与反向代理兼容说明。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [AI 编排](AI.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

## 📜 项目脚本

| 脚本 | 平台 | 功能 |
|------|------|------|
| `build.ps1` | PowerShell | 一键编译：前端 Vite → 后端 Maven → jar 输出到根目录 |
| `start.ps1` | PowerShell | 自动检测终端编码 + 启动 `java -jar` |
| `start.bat` | CMD | 自动 `chcp 65001` + 启动 `java -jar` |

```powershell
.\build.ps1                 # 全量编译：前端 vite build → 后端 clean package → jar 输出到项目根目录
.\build.ps1 -SkipFrontend   # 仅后端（复用现有前端产物）
.\build.ps1 -SkipBackend    # 仅前端（不重新打包）
.\start.ps1                 # 启动（-Port 9090 自定义）
```

> 打包时 `build.ps1` 会自动把训练侧 `sports-ai/models/*.onnx` 同步进 `sports-backend/src/main/resources/models` 并打进 jar，**最终产物只有一个 `sports-3.1.3.jar`**（内含前端静态资源 + **16 个 ONNX 模型**：19 类任务的统一编排超级模型 + 15 个专项 MoE；其中 `super_moe.onnx` 约 475 MB，故整包约 500 MB），部署无需额外目录。
>
> ⚠️ 模型与代码的**配套关系**由 `sports-ai/models/MANIFEST.json` 固定（逐模型记录 `bytes` + `sha256` + 用途）。
> 换模型务必重跑 `scripts/finalize_models.py`（导出 → 部署 → 刷清单）并用 `--check` 复核；
> 该脚本必须用 `sports-ai/venv/Scripts/python.exe` 运行（默认解释器没有 torch/onnx，会静默失败）。

### 发布包（`release/`）：两个版本 + 便携 JDK

`release/` 是**解压即用**的交付目录，目标机器**无需安装 Java**：

```
release/
├─ jdk-21.0.12.1+1/          便携 JDK 21
├─ sports-3.1.3.jar          嵌入式版：前端 + 16 个 ONNX 都在 jar 内（≈736 MB）
├─ start.bat / start.ps1     启动程序（优先用随包 JDK）
├─ 使用说明.txt
└─ external-models/          外置模型版：自成一包，模型在 jar 外，换模型无需重新打包
    ├─ jdk-21.0.12.1+1/      自带一份便携 JDK（两个版本可各自单独分发）
    ├─ sports-3.1.3.jar      （≈147 MB，不含模型）
    ├─ models/               16 个 ONNX
    ├─ start.bat / start.ps1 启动时传 --sports.schedule.ai.model-dir=<models 目录>
    └─ 使用说明.txt
```

两个版本**代码完全相同**，只差模型来源：嵌入式版用默认 `classpath:/models`（读 jar 内），
外置模型版由启动程序指定 `sports.schedule.ai.model-dir`（**10 个 AI 服务共用这一个键**）。
JDK 查找顺序：本目录 → 上级目录 → JAVA_HOME → 系统 PATH。

```powershell
.\start.ps1                        # 默认端口（跟随 data/app-config.json，兜底 8080）
.\start.ps1 -Port 8899             # 指定端口
.\start.ps1 -Port 8899 -Host ::    # 指定绑定地址（-Host 是 -BindHost 的别名）
```

> ⚠️ `start.ps1` 的参数名不能叫 `$Host` —— 它是 PowerShell 的只读内置变量，
> `param([string]$Host = "")` 连默认值绑定都会抛错，导致**整段脚本体从不执行**
> （表现为「运行毫无反应、也不报错」）。故用 `$BindHost` + `[Alias("Host")]` 保住旧写法。
>
> ⚠️ 外置模型版启动前会检查 `models/` 与其中的 onnx 数量：目录缺失或一个都没有就**直接报错退出**，
> 少于 16 个则告警。原因：**缺模型不会让程序启动失败**，而是让对应 AI 能力**静默**退化为规则模式。


---

## 🔧 开发指南

### 手动编译

```bash
# 前端
cd sports-frontend && npm install && npx vite build

# 后端
cd sports-backend && .\mvnw.cmd clean package -Dmaven.test.skip=true

# 输出
copy sports-backend\target\sports-3.1.3.jar .
```

> ⚠️ 构建需 `-Dmaven.test.skip=true` 跳过测试编译（`src/test` 缺 `junit-platform-launcher`，既有问题）。

### 前端开发模式

```bash
cd sports-frontend
npm run dev
# → http://localhost:3000（代理到 localhost:8080）
```

### 反向代理兼容说明

- 前端 `vite.config.js` 构建时 `base: './'`（相对路径），`src/utils/base.js` 运行时按 URL 首段智能推断帽子前缀
- `vue-router` 使用 `createWebHashHistory(appBase() ? appBase() + '/' : '/')`（hash 模式，与部署章节一致），axios `baseURL` 使用 `apiBase()`，**所有 API 路径均动态拼接、严禁硬编码**
- 后端 `ProxyPrefixFilter`（过滤链最前）智能剥离帽子前缀，兼容保留/剥离两种转发形态
