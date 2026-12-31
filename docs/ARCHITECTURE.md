# 🛠 技术架构

> 技术栈版本矩阵、系统分层与数据流向。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [AI 编排](AI.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

| 层次 | 组件 | 版本 |
|------|------|:----:|
| 语言 | Java | 21 LTS |
| 框架 | Spring Boot | 3.4.5 |
| 安全 | Spring Security + JWT (jjwt) | 6.x / 0.12.6 |
| ORM | Spring Data JPA + Hibernate | 6.6 |
| 约束求解 | Timefold Solver（构造启发式 + 禁忌/迟接受/模拟退火） | 2.6.0 |
| AI 推理 | ONNX Runtime（JVM 内推理，`com.microsoft.onnxruntime`） | 1.26.0 |
| AI 训练（独立） | Python + PyTorch → ONNX（`sports-ai/`，不参与后端构建） | 3.12 / 2.14 |
| API 文档 | springdoc-openapi | 2.8.5 |
| Excel | EasyExcel | 4.0.3 |
| 前端 | Vue 3 + Vite | 3.5 / 6.2 |
| UI | Element Plus | 2.14 |
| 动画 | 原生 CSS / Web Animations API | — |
| 状态管理 | Pinia | 4.0 |
| HTTP | Axios（动态 baseURL，支持反代前缀） | — |

```
┌──────────────────────────────────────────────────────────┐
│                       前端层                              │
│   管理员/教师端    │    班主任端    │     学生端          │
│        Vue 3 + Pinia + Vue Router + Axios + Element Plus │
│   编排进度条（异步任务轮询） │ 可解性诊断告警             │
└──────────────────────────┬───────────────────────────────┘
                           │ HTTP / JWT（相对路径 + 智能前缀推断）
┌──────────────────────────▼───────────────────────────────┐
│                     后端服务层                            │
│              Spring Boot 3.4 / Java 21                   │
│   Spring MVC │ Spring Security │ Spring Data JPA │ AOP   │
│   编排算法（规则模式 + Timefold/GA/LNS/MNSA/ALNS/FixOpt）  │
│   AI 编排核心（ONNX Runtime：选择器/GNN/GAN/道次 AI）      │
│   球赛赛制生成 │ 可解性诊断 │ 赛程调度                     │
│   排名积分 │ EasyExcel │ 热迁移                          │
└──────────────────────────┬───────────────────────────────┘
                           │ 仅离线训练时（生产不依赖）
┌──────────────────────────▼───────────────────────────────┐
│   sports-ai/（Python 3.12 + PyTorch）──导出 .onnx──► jar  │
└──────────────────────────┬───────────────────────────────┘
                           │
┌──────────────────────────▼───────────────────────────────┐
│  SQLite (默认) │ MySQL 8.0 / PostgreSQL 16 (生产) │ H2 (开发) │
└──────────────────────────────────────────────────────────┘
```
