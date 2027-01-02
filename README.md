<p align="center">
  <img src="https://img.shields.io/badge/Java-21+-E76F00?style=flat&logo=openjdk" alt="Java">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?style=flat&logo=springboot" alt="Spring Boot">
  <img src="https://img.shields.io/badge/Vue-3.5-4FC08D?style=flat&logo=vuedotjs" alt="Vue">
  <img src="https://img.shields.io/badge/Element%20Plus-2.14-409EFF?style=flat" alt="Element Plus">
  <img src="https://img.shields.io/badge/DB-SQLite%20%7C%20MySQL%20%7C%20MariaDB%20%7C%20PostgreSQL%20%7C%20H2-003B57?style=flat&logo=sqlite" alt="DB">
  <img src="https://img.shields.io/badge/version-3.2.4-4F46E5?style=flat" alt="Version">
  <img src="https://img.shields.io/badge/license-AGPL%20v3-blue" alt="License">
</p>

<h1 align="center">🏃 运动会智能编排系统</h1>

<p align="center">
  <strong>SmartSportsArrange · Spring Boot 4.2 + Vue 3 + Element Plus</strong><br>
  多角色协作 · 零配置建站 · 数据库热迁移 · 多级求解编排 · 全流程 Excel / Word 化
</p>

## 项目简介

全栈运动会管理系统，支持**超级管理员 / 体育老师 / 班主任 / 裁判 / 学生**五角色协作，覆盖建站向导、基础数据、报名审核、分组分道、赛程调度、成绩排名、报表导出全流程，业务数据按 `meet_id` 届隔离。

- **零配置建站**：首次启动进入可视化安装向导，配置站点、数据库与管理员账号
- **多库同构 + 在线热迁移**：SQLite / MySQL / MariaDB / PostgreSQL / H2 共用表结构，届内复合唯一约束，支持向导切换与启动期自动迁移
- **多级求解编排**：规则引擎 / Timefold 约束求解 + 元启发优化链，附规划预演与可解性诊断
- **大模型辅助**：OpenAI 兼容接口流式输出、系统提示词可视化维护、Excel 上下文、Markdown 转 Word、秩序册 AI 改写
- **可选 SaaS 租户**：`sports.saas.enabled` 开启服务器 / 地区 / 单位三级组织、四身份登录入口与三套独立管理台（服务器管理平台、地区管理平台、单位管理台）；数据库托管 / 脱托管严格限定本组织范围，地区导出需服务器管理员审核后按组织范围生成，入驻包经安全扫描；关闭即原版单机构入口
- **安全与运维**：HttpOnly Cookie JWT 认证、异常登录检测、GitHub Release 一键更新、数据库备份
- **全流程导入导出**：多表可视化列映射、名单/报名/成绩 Excel 模板、真实 Word 秩序册与在线设计器

---

## 快速开始

环境要求：**JDK 21+**；开发构建另需 **Node.js 20+**、**Maven 3.9+**。

```powershell
.\build.ps1     # 构建：前端 Vite → 后端 Maven → JAR
.\start.ps1     # 启动（默认 8080，可用 -Port 9090 自定义）
```

已有 JAR 可直接运行 `java -jar sports-3.2.4.jar`（默认 SQLite，数据文件在 `data/`），浏览器访问 `http://localhost:8080`。首次启动进入安装向导 `/setup`，之后进入登录页 `/login`。MySQL / MariaDB / PostgreSQL / H2 的 profile 与连接变量见 [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)。

> Windows CMD 用户可双击 `start.bat`；PowerShell 用户运行 `.\start.ps1`。

### 默认账号

| 角色 | 账号 | 密码 |
|------|------|------|
| 服务器管理员（SaaS） | `super` | `super123` |
| 地区管理员（SaaS） | `root` | `root123` |
| 单位管理员 / 原单机构超管 | `admin` | `admin123` |
| 体育老师 | `teacher` | `teacher123` |
| 班主任 | `class_teacher` | `class123` |
| 学生 | `student` | `student123` |
| 裁判 | 管理员在「裁判管理」开通 | 初始 `123456` |

> 生产环境请立即修改默认密码。

---

## 文档导航

| 内容 | 文档 |
|---|---|
| 按角色功能总览 | [docs/ROLES.md](docs/ROLES.md) |
| 功能细节与参数（§1–§25） | [docs/FEATURES.md](docs/FEATURES.md) |
| 主业务全景图、核心编排算法抽象图等 17 张 Mermaid 图 | [docs/DIAGRAMS.md](docs/DIAGRAMS.md) |
| API 列表（40 Controller / 317 端点） | [docs/API.md](docs/API.md) |
| 数据库结构（25 表）与届内唯一迁移 | [docs/DATABASE.md](docs/DATABASE.md) |
| JAR 运行、反向代理、端口、数据库配置 | [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) |
| 技术栈矩阵与系统分层 | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| 构建脚本、发布包、开发指南 | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |
| 常见问题与质量报告 | [docs/FAQ.md](docs/FAQ.md) · [docs/QA_REPORT.md](docs/QA_REPORT.md) |

---

## 项目结构

```
sports/
├── README.md              # 项目入口与文档导航（本文件）
├── build.ps1              # 一键构建：前端 Vite → 后端 Maven → JAR
├── start.ps1 / start.bat  # 启动脚本
├── sports-backend/        # Spring Boot 4.2 后端（Controller / Service / 编排 / LLM / SaaS）
├── sports-frontend/       # Vue 3 + Vite + Element Plus 前端
├── docs/                  # 功能、API、数据库、图表与部署文档
├── release/               # 便携发布包
└── scripts/               # 校验与辅助脚本
```

## 开源协议

基于 **GNU Affero General Public License v3.0 (AGPL-3.0)** 开源，详见 [LICENSE](./LICENSE)。
