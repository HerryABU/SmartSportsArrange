# 🧠 AI 编排核心

> 训练侧 `sports-ai/`（Python + PyTorch）→ 导出 ONNX → Java 侧 onnxruntime 全本地推理，生产环境不依赖 Python。
>
> 返回 [README](../README.md) · [功能详解](FEATURES.md) · [API](API.md) · [数据库](DATABASE.md) · [部署](DEPLOYMENT.md) · [AI 编排](AI.md) · [架构](ARCHITECTURE.md) · [开发](DEVELOPMENT.md) · [FAQ](FAQ.md)

---

**训练侧与部署侧彻底解耦**：训练用 Python（根目录独立目录 `sports-ai/`，**不在 `sports-backend` 内**，不参与任何后端构建），交付用 ONNX，推理在 JVM 内由 onnxruntime 完成——**生产环境不依赖 Python 解释器**。

> 📘 **训练方法、推理链路（一次编排请求怎么走到模型）、以及模型文件的完整流转，
> 见 [`sports-ai/README.md`](../sports-ai/README.md) 的三节**：
> ① 训练方法（合成场景 + 贪心标签、主 MoE 如何从 19 专家长成 34 专家、续训与预算守卫）；
> ② 推理链路（三档梯度 → 5 个模型介入点 → 「模型只改顺序、不直接改解」的约束 → 失败即回退）；
> ③ 模型文件流转（训练 → 导出 → 刷清单 → 部署 → 打进 jar → 运行时加载，以及外置模型目录的用法）。
> 逐模型的契约与升级边界见 [`docs/MODELS.md`](MODELS.md)。

```
sports-ai/（Python 3.12 + venv）            sports-backend/（Java 21 + Spring Boot）
  data/  合成数据与特征契约                    com.sports.schedule.ai
  models/ 超级 MoE + 选择器 + 各类 GNN           ├─ ModelSource         模型加载（classpath / file）
  generative/ GAN + 精修器 + diffusion           ├─ OnnxInferenceService   选择器 + 冲突簇 GNN
  forecast/ 多步预测                             ├─ SchemeGeneratorService GAN 生成器
  curriculum/ 自步学习                           ├─ AdversarialSchemeService 推理时自对抗
  plan/ 规划层（启发式+神经搜索+预测+回退）        ├─ LaneAdvisorService     道次 AI
  solve/ 拆批 + 分批装箱 + 可解性                 ├─ SuperMoeService       统一超级模型
  tournament/ 球赛赛制 + 适配层                   ├─ AiController  /api/ai/status
  models/*.onnx ──导出──► src/main/resources/models/ ──打包──► jar（默认单包交付；也可用
                                                              --sports.schedule.ai.model-dir 指向 jar 外目录）
                                                com.sports.schedule.plan
                                                 ├─ PredictivePlanner     规划层（搜索 + 3R 恢复）
                                                 ├─ PlanCost              加权代价口径
                                                 └─ PlanAdvice            结构性断裂 → 加容量建议
```

### 一、模型清单（随 jar 交付，共 16 个 / ≈647 MB，其中主 MoE 475 MB）

| 模型 | 文件 | 类型 | 作用 |
|:--|:--|:--|:--|
| **统一超级模型（MoE）** | `super_moe.onnx` | **34 专家 = 19 主干 + 15 个专项 MoE 能力专家**（9 种专家架构轮转 + 两级门控 + 稠密融合 + 主干 8 层） | **19 类编排能力统一决策**，并把其他 15 个专项模型当「能力专家」接进专家池（扩容成本仅 +11%）。当前 val 1.35064 / 122.19M 参数 / 路由熵 0.990（无专家塌缩） |
| 算法选择器 | `algorithm_selector.onnx` | 残差 MLP | 16 维实例特征 → **硬解** vs **取消报名**路径（标签 = 真实可解性，含团下界）|
| 冲突簇 GNN | `conflict_gnn.onnx` | 4 层 GNN | 冲突图 → 各单元**着色优先级**，中心冲突簇先着色（构造启发式初始顺序）|
| 约束满足 GNN | `constraint_gnn.onnx` | 图神经网络 | 约束满足度评估与节点打分（编码器就绪）|
| GAN 生成器 | `scheme_generator.onnx` | GNN + Gumbel-Softmax | 冲突图 + 噪声 → 时间槽着色方案（**直接学习着色**）|
| GAN 判别器 | `scheme_discriminator.onnx` | 神经网络 | 方案 → 真/假（**推理时自对抗**用它给候选打分）|
| 对抗精修器 | `scheme_refiner.onnx` | 残差 GNN | 初始方案 → 精修方案（把推理时迭代自对抗**蒸馏成一次前向**）|
| 扩散去噪生成 | `scheme_diffusion.onnx` | Diffusion | 扩散去噪生成候选方案（与 GAN 并存，线上可切换）|
| 多步预测 | `forecast_mimo.onnx` / `forecast_direct.onnx` | 序列模型 | 预测未来 H 步时间槽，让**回溯提前发生**（Direct / MIMO 策略；另有训练侧的 Recursive）|
| 道次 AI | `lane_advisor.onnx` | Learning-to-Rank | 运动员特征 → **派遣优先级**（输出排序而非分组，与现有管线零阻抗）|
| 球赛赛制 GNN | `tournament_gnn.onnx` | 图神经网络 | 球类**赛制选择 + 种子排序 + 公平性** |
| 裁判派遣 GNN | `referee_gnn.onnx` | 图神经网络 | 裁判派遣优先级（专长匹配 + 负载均衡）|

> ⚠️ 模型文件 **不进 git**（每次重训都变、总量约 69 MB），随 jar 交付；
> 分发方式见 `docs/MODELS.md`（清单 + sha256 校验 + 同步脚本）。缺失时各模型按登记的降级行为运行，**不会崩**。

### 二、关键设计

- **动态节点数**：GNN 是归纳式的，权重与节点数无关，因此 ONNX 用 `dynamic_axes` —— 推理时 shape 随实例变化，**不补齐、无规模硬上限**（GNN 支持任何单元数，实测 n=7 与 n=133 均正常）。训练时补齐到 256 只为 batch 拼接。
- **16 维节点特征 + 带权邻接**：节点特征含 决赛轮次 / 年级 / 时长占比 / 冲突暴露量 / 超大单元标记 等；邻接权重 = **共享运动员数归一化**，表达冲突强度（二值邻接丢掉了这个信息）。
- **货真价实的 GAN**：生成器 G 与**可学习的神经网络判别器 D**（不是规则校验器）做 minimax 对抗，真样本由贪心图着色 oracle 提供；G 侧 loss = 骗过 D + **GenCO 式组合约束**（兼项冲突期望 + 行政时间保护禁止列表 + 槽容量）；用 straight-through Gumbel-Softmax 保证真假样本同为 one-hot 形态，D 只能靠「约束是否真满足」区分。
- **推理时自对抗（不只训练时）**：Java 端 `AdversarialSchemeService` 每轮「G 采样 → 精修器精修 → **D 评判** → 计算真实残余冲突 → 择优」，并把单次生成基线纳入候选，保证 **自对抗绝不劣于单次生成**。
- **失败即降级**：模型缺失 / 加载失败 / 推理异常一律返回空、回退既有规则编排，**接口始终能出方案**；`GET /api/ai/status` 可观测当前跑在 AI 路径还是规则路径、每个模型来自 jar 还是外部目录。

### 三、可解性诊断（不可解冲突输出给程序）

经典求解层 `sports_ai/solve/`（与神经生成互补）：

- `heats.py` **拆批**：单元 `rawDuration = 组数 × 每批时长` 可达数百分钟，远超单时段容量——不拆批在数据结构上就放不进任何位置（这才是「大规模不可解」的真根因）；拆批后同单元不同批次之间**无兼项冲突**，摊开反而降冲突。
- `feasibility.py` **下界分析**：按池容量缺口 / 最少天数 / 冲突图最大团 / 超大单元。
- `scheduler.py` **分批装箱 + 局部搜索**：四约束（容量 / 池匹配 / 兼项 / 预赛→决赛偏序），正排 + 倒排双起点取优，代价为**字典序元组**（未排组次 → 未排人次 → 兼项重叠）。
- `report.py` **结构化报告**（schema `sports-ai/infeasibility-report@1`）：

```json
{"schema":"sports-ai/infeasibility-report@1","feasible":false,
 "summary":{"placed":137,"unplaced":5,"unplacedUnits":["100m@高2@预赛"]},
 "conflicts":[{"type":"capacity_shortfall","pool":"径赛","shortfallMinutes":55,"minDaysRequired":3},
              {"type":"clique_exceeds_periods","cliqueSize":5,"availablePeriods":4},
              {"type":"oversized_unit","minSplits":9},
              {"type":"athlete_clash","athlete":510,"units":["100m@高3@预赛","PU@高3@决赛"]}],
 "actions":[{"action":"extend_days","needDays":3},{"action":"add_lanes","scope":"径赛"},
            {"action":"cancel_entry","athlete":510}]}
```

Java 侧 `com.sports.schedule.analysis.ScheduleFeasibilityService` 产出**同构**报告，随编排响应（`portfolioInfo.feasibility`）返回；前端在不可解时展示「可排 X/Y 组次」+ 冲突类型 + 建议动作。**「排不下」不再是终点，而是给班主任/教务处的可处理数据。**

### 四、球赛赛制生成

`POST /api/tournament/generate`（`round_robin` / `elimination` / `hybrid` / `volleyball`）：

| 赛制 | 关键约束 |
|:--|:--|
| 循环赛 | 圆桌轮转法；**连续主/客场 ≤ 2**（逐场贪心主客分配，旧实现用 `(轮次+序号)%2` 保证不了连续性）；支持单/双/分组循环 |
| 淘汰赛 | 轮空 + 种子半区（1/2 号种子决赛才相遇）+ **同单位回避**（局部交换爬山，只换种子位不改轮空结构）；**真实双淘汰**（败者组 2k−2 轮，每场标 `feedsFrom`）|
| 混合赛制 | 蛇形分组 → 组内循环 → **交叉淘汰**（名次反向配对，同组出线队首轮必不相遇）|
| 排球 | 分组循环 + 交叉赛（`volleyball`）|

`tournament/adapt.py` 把赛制结构适配为**可排任务**（偏序 + **队员名单**）——队员名单让球赛与田径**共用同一张冲突图**，跨大类兼项冲突自动成立。

### 五、道次编排 AI

款型 `ai`（`ArrangeStyle.AI`，"AI 派遣"）：AI 模型给出**派遣优先级**，后端 `argsort` 后走既有蛇形分组/分道实现——**只换「谁先派」，不换「怎么分」**，对现有管线零阻抗；模型不可用自动回退成绩种子。实测前半段排序重合度 **0.786**（随机基线 0.5）。`GET /api/arrange/styles` 自动列出该款型。

### 六、编排进度可见

编排耗时分档：规则模式毫秒级、大规模优化模式（求解 → GA/LNS/MNSA/ALNS/Fix-and-Optimize 精修链 → 对抗自检）秒级到十秒级、**AI 模式分钟级**（多轮自对抗 + 逐轮 ONNX 前向推理）。因此 AI 模式推荐走异步入口：`POST /api/schedule/auto/async` 返回 `taskId`，前端轮询 `GET /api/schedule/progress/{taskId}` 展示**阶段文案 + 百分比进度条**（准备 5% → 求解 35% → 精修 65% → 自检 88% → 收尾 97%），同步接口 `POST /api/schedule/auto` 行为完全不变（会阻塞至完成，仅适合小规模或高性能服务器）。

### 七、训练与配置

```powershell
# 训练侧（独立 venv，见 sports-ai/README.md）
cd sports-ai
.\scripts\setup_venv.ps1     # 创建 Python 3.12 venv 并装依赖
.\scripts\train.ps1          # 合成数据 → 训练全部模型 → 导出 ONNX → onnxruntime 自检
```

```yaml
sports:
  schedule:
    ai:
      enabled: true                 # false = 完全禁用 AI（回退纯规则）
      model-dir: classpath:/models  # jar 内（单包交付）；也可指向 file:/opt/ai-models 热替换
      execution-provider: cpu      # cpu | directml | cuda | auto（详见下节）
      intra-op-threads: 0           # 0 = 交给 ONNX Runtime 按核数自适应
      inter-op-threads: 0
```

> 改外部模型目录即可**不重新打包**热替换模型；模型缺失时编排静默回退规则路径——因此 `GET /api/ai/status` 会逐个模型报告「来自 jar 还是外部、是否加载」，避免「AI 其实没跑」被误认为正常。

### 八、规划层（启发式 + 神经搜索 + 预测 + 可回退）🧭

面向「**先预测后面的、发现不行就回退**」的搜索层。Python 侧 `sports_ai/plan/`（`hybrid_search.py`），
Java 侧与之**逐条对齐**的 `com.sports.schedule.plan.PredictivePlanner`（语义同源，不是两套只有名字相同的实现）：

```
启发式序（紧度/MSBF，确定性）
  → 候选按 神经策略 prior × 启发式分 排序        ← 「搜索网络」只负责排序
    → 预测器判断「当前状态能否完成」             ← 「预测网络」只负责提示
      → 校验器裁决可行性（容量/兼项）            ← 唯一有裁决权的是它
        → 不通过则回溯（撤销上一步，试其余候选）
```

**三条设计原则**（每一条都对应一个踩过的坑）：

1. **状态局部化**：预测器只吃**当前状态**的紧凑特征（8 维：填充率/余量/兼项暴露/块断裂/工期占比/
   剩余比例/负载离散度/仍可能可行），**绝不喂「走了哪条路」的历史轨迹** —— 两个到达同一状态的不同路径
   必然给出同一预测。
2. **可行性判定必须确定性且尽早；模型与预测只影响顺序**。早期把兼项检查只放在「候选排序」里打负无穷、
   没在落子时剪枝，结果搜索反复生成「同槽同人」的完整方案：校验失败 → 修复也修不动 → 回溯后
   确定性顺序**又走同一条路**，空转两万次一个单元都没排下。
3. **可采纳性保护**：预测值经**保守化**（低估 + 偏移）后**只用于排序**；可行性**只由确定性校验器裁决**。
   缺一条，高估就会以「剪掉了可行解」的形式出现，且极难定位。

**3R 恢复**：Repair（换槽修复）/ Restart（换序重来）/ Rollback（撤销）。重启带**多样化算子**
（顺序旋转 / 失败驱动 / 紧度驱动 / 自适应，默认「旋转 + 奇次打散」），实测「不加算子时重启纯粹浪费预算」、
加上算子合计代价可降一成余。**块连续性修复**（同组跨天的搬回同一天，含容量守恒的交换移动）
是纯改进算子；剩余无法消除的断裂属**结构性**（容量布局）问题，走 §9.6 的「给某天多配容量」。

**加权代价口径**（`sports_ai/metrics.py` ↔ Java `PlanCost`，**双端权值逐位一致**）：见 §9.6 的权重表。
它同时是四档编排模式的**比较/验收口径** —— 换口径才看得出魔鬼档的差距（并**证否了**「四档持平 =
指标太粗」这个假说：其余四档的并列是结构性的，因为 L4 的最终解取「搜索最优 ∪ 全部种子」，
而 GA 就是它的种子之一，只可能 ≤）。

> 训练侧单测：`cd sports-ai && python -m pytest tests/`（⚠️ 用**带 pytest 的**解释器，
> `sports-ai/venv` 只有 torch 没有 pytest）；诊断入口 `python -m sports_ai.diagnose_moe`。

### 🚀 GPU 加速与 Windows ARM64

> ⚠️ **先看平台现状**：`com.microsoft:onnxruntime` 的 **CPU 版只内置四个平台**
> native 库——`win-x64` / `linux-x64` / `linux-aarch64` / `osx-aarch64`，
> **不含 `win-arm64`**。也就是说默认打出来的 jar 在**原生 Windows on ARM
> （骁龙等）上根本起不来**，会直接抛 `UnsatisfiedLinkError`。

**为什么 Windows ARM64 只能用 DirectML**（依据 ONNX Runtime 官方 EP 兼容表）：

| EP | NVIDIA | AMD | Intel | 高通 / Win on ARM | Win x64 | **Win ARM64** | 额外依赖 |
|---|:---:|:---:|:---:|:---:|:---:|:---:|---|
| **DirectML** | ✅ | ✅ | ✅ | ✅ **首选** | ✅ | ✅ **Full** | 无（DirectX 12 系统自带） |
| CUDA | ✅ | ❌ | ❌ | ❌ | ✅ | ❌ | CUDA 12 + cuDNN 9 |
| CPU | — | — | — | — | ✅ | ❌（本项目依赖缺 native 库） | 无 |

**怎么打包**（依赖用 profile 切换，**不要同时引**——三个变体的 Java 类完全同名，
同时打进一个 jar 会 duplicate class）：

```bash
# 默认：CPU，跨平台最通用
mvn -o clean package -DskipTests

# Windows GPU 加速（NVIDIA / AMD / Intel / 高通都覆盖，含 ARM64）
mvn -o clean package -DskipTests -Ponnx-gpu-directml

# Linux 服务器 + NVIDIA 独显（性能最好，jar 体积 +200MB）
mvn -o clean package -DskipTests -Ponnx-gpu-cuda
```

**怎么启用**（或改 `application.yml` / 命令行 `--sports.schedule.ai.execution-provider=directml`）：

| 取值 | 行为 |
|------|------|
| `cpu` | 纯 CPU，默认。零外部依赖 |
| `directml` | DirectX 12 GPU。**Windows ARM64 唯一可用选项** |
| `cuda` | 仅 NVIDIA 独显 |
| `auto` | 按 `directml → cuda → cpu` 依次探测，全失败回落 CPU |

> **降级不阻塞**：GPU EP 缺依赖 / 缺驱动 / 初始化失败时会**静默回落 CPU** 并记录原因，
> 编排照常出方案（同一份 ONNX 图在 CPU 与 GPU 上只差浮点末位）。
> 但**只换配置不换依赖包**是常见错配——此时会走降级路径。
> `GET /api/ai/status` 的 `execution` 字段会如实报出 `requested` / `effective` /
> `gpu` / `degradeReason` / `probe` / OS 架构，一眼看清「到底跑在哪儿」：

```json
"execution": {
  "requested": "directml", "effective": "cpu", "gpu": false,
  "degradeReason": "directml 不可用，已回落 CPU",
  "probe": ["directml: 不可用（NoClassDefFoundError: ai/onnxruntime/providers/DmlExecutionProvider)"],
  "platform": "Windows 11/amd64"
}
```

### 🧠 训练侧 GPU

训练脚本此前**完全没有 device 判断**（`model = Xxx(...)` 之后直接 `loss.backward()`），
现在统一走 `sports-ai/sports_ai/device.py`，所有训练入口都支持 `--device`：

```bash
cd sports-ai
./venv/Scripts/python.exe -m sports_ai.train_selector --samples 4000 --epochs 30            # auto（默认）
./venv/Scripts/python.exe -m sports_ai.train_selector --samples 4000 --device cuda          # 强制 GPU
./venv/Scripts/python.exe -m sports_ai.train_gnn --device cuda
./venv/Scripts/python.exe -m sports_ai.lane_advisor --iters 1500 --device cuda
./venv/Scripts/python.exe -m sports_ai.curriculum.train_self_paced --device cuda
./venv/Scripts/python.exe -m sports_ai.forecast.train_forecast --device cuda
./venv/Scripts/python.exe -m sports_ai.generative.train_refiner --device cuda
```

| 取值 | 行为 |
|------|------|
| `auto`（默认） | CUDA → MPS（Apple Silicon）→ CPU |
| `cuda` / `mps` | 强制。**不可用时直接报错**，不静默回落（避免"以为在 GPU 上"白等几小时） |
| `cpu` | 显式指定，与改造前行为完全一致 |

训练开始会打印 `[device] 训练设备: cuda:0 (NVIDIA ...)`，日志里一眼可辨。
另有 `--no-amp` 关闭混合精度（仅 CUDA 生效）。

> 🛡️ **模型覆盖保护**：训练脚本一律把结果写回 `models/*.pt`，一次小样本冒烟
> （`--samples 200`）就会把正式权重当场冲掉，而 `.pt` **不在 git 跟踪范围内**。
> 现在所有训练脚本保存前会自动备份（`[guard] 已备份既有模型 → xxx.pt.bak.smoke-200`），
> `train_selector` 在样本量 < 1000 时还会额外打印警告。
> 被备份污染的 `*_stats.json` / `*_metrics.json` 记得 `git checkout` 还原——
> 它们是导出 ONNX 时固化归一化的依据，与权重必须成对。

### 🏐 球类赛制 AI（TournamentGnn）

球类/拔河原先**完全由规则执行**（`sports_ai/tournament/` 725 行，零 torch）：
赛制靠人指定、种子只按名次、轮转公平性无人评估。现在由模型决策三件事：

| 输出 | 维度 | 含义 |
|---|---|---|
| `format_logits` | 3 | 赛制推荐：round_robin / elimination / hybrid |
| `seed_scores` | N | 种子排序分（越高越靠前，直接决定签位） |
| `fairness_cost` | N | 轮转公平性成本（对手实力方差，越低越公平） |

**4 类约束边**（顺序即 ONNX 通道号，双端契约）：

| 通道 | 约束 | 边权 |
|---|---|---|
| 0 STRENGTH | 实力相近 | `1 − |实力差|`（越接近边越强） |
| 1 SAME_CLASS | 同班同队（**应错开**） | 该单位队伍数占比 |
| 2 ROUND | 同轮次 | 1.0 |
| 3 VENUE | 同偏好场地 | 该场地偏好队数占比 |

**训练是自监督的**：把三个赛制在同一份参赛队上**都实跑一遍**
（`round_robin` / `single_elimination` / `hybrid_schedule`），按真实代价
（场次×耗时 + 轮数×等待 + 同班早遇惩罚 − 参赛覆盖率收益）取最优。
**规则引擎成了标签生成器**，模型学的是「从约束结构推断该用哪个赛制」。

> ⚠️ 标签用 `softmax(-cost/T)` 软目标而非 one-hot：若只留 argmax，
> 分布会退化成「按规模选赛制」的硬映射（实测只有 2 类出现，第三类彻底学不到）。

```bash
# 训练 + 导出
python -m sports_ai.train_tournament_gnn --samples 900 --epochs 70 --layers 4 --device cpu
python -m sports_ai.export_tournament_onnx
```

**调用**：`POST /api/tournament/generate` 的 `format` 传 `"auto"`（或不传）即由 AI 决定；
响应里会带 `aiAdvice`：

```json
{
  "format": "elimination",
  "aiAdvice": {
    "recommendedFormat": "elimination",
    "formatProbabilities": {"round_robin": 0.04, "elimination": 0.63, "hybrid": 0.33},
    "seedOrder": ["高三3班", "高一1班", "..."],
    "avgFairnessCost": 0.081,
    "teamCount": 12
  }
}
```

显式传 `round_robin` / `elimination` / `hybrid` 仍走原来的规则路径（可对照）。
模型缺失或队伍数超单层上限时**如实回退**并在 `aiAdvice.degraded/reason` 里说明。

实测训练结果（900 份场景 / 70 epoch）：
`val_fmt_acc=1.000`、`val_seed_spearman=0.997`、`val_fair_mse=0.00076`。
ONNX 动态轴 N=4/12/24/64 全部通过，与 PyTorch 最大差 4.8e-7。

---

### 🌊 方案生成器：新增 Diffusion 版（**与 GAN 并存，线上可切换**）

新增 `generative/diffusion.py`（条件扩散），**没有替换 GAN**。两者并存，
由 `sports.schedule.ai.scheme-generator: gan|diffusion` 选择（默认 `gan`）。

**为什么做 Diffusion**（DISCO / DIFUSCO 一系思路）：
GAN 的 minmax 训练不稳（易模式崩塌）、多一个判别器开销、推理步数不可控；
扩散的训练就是去噪 MSE，逐步去噪天然向可行域靠，推理步数由调用方按预算取舍。

**⚠️ 实测结论：Diffusion 目前不如 GAN，如实记录**

24 个未见场景的残余冲突（越低越好）：

| 方案 | 残余冲突 | 参数量 |
|---|---:|---:|
| Oracle 贪心上界 | 0.0000 | — |
| **GAN 生成器（旧）** | **0.0269** | 40,528 |
| Diffusion（新） | 0.0608 | 311,248 |

所以默认仍走 GAN。Diffusion 的价值在**架构方向**（训练稳定、步数可控、
可做 classifier-free guidance），不在当前指标。要真正超过 GAN，
下一步应该加大训练步数（现 8 步偏少）、对 `forbid` 做无分类器引导，
以及把 `Adjacency` 编码从单通道升级到 `ConstraintGnn` 的 6 通道。

**训练中抓到的一个真 bug（很隐蔽）**：
约束惩罚最初写在 `torch.no_grad()` 里 —— `x0_hat` 无梯度，
`combination_loss` 虽然加进了 `loss`，但对参数**零贡献**，等于只加了个常数。
模型于是只学「去噪」，完全没学「要可行」。移到 `no_grad` 之外后梯度才真正回传。
回归钉子见 `tests/test_diffusion.py::test_constraint_term_reaches_gradients`。

```bash
python -m sports_ai.generative.train_diffusion --iters 3000 --steps 8 --w-constraint 1.0 --device cpu
python -m sports_ai.export_diffusion_onnx --steps 8      # 导出（去噪步数烧进图）
python tests/test_diffusion.py                            # 11 项回归
```

**另外两个导出坑**（都写进注释了）：
- `torch.onnx.export` 必须显式 `dynamo=False`（PyTorch ≥2.6 的 dynamo 与 `dynamic_axes` 冲突）；
- 网络里**不要写 `if float(tensor.max()) == 0.0: continue`**——Python float 转换
  会被导出器当常量固化，某约束类型恰好缺席就永久写死。改用张量门控。

---

### 🧠 算法选择器 v2：语义 token Transformer

`models/selector_v2.py` —— 16 维特征按 **5 组语义**（规模 / 需求 / 人员 / 结构 / 索引）
先组内池化（均值+极值）成 5 个可学习 token，再做自注意力与 FFN。

**⚠️ 实测 v2 目前明显不如 v1，如实记录**（1200 个未见场景，各自用自己训练时的归一化）：

| 模型 | acc | macro_f1 | 参数量 |
|---|---:|---:|---:|
| **v1 残差 MLP** | **0.8583** | **0.8035** | 118,418 |
| v2 语义 token Transformer | 0.5175 | 0.5166 | 75,010 |

**根因**：我的「组内池化」把 4 维压成 (mean, max) 两列，**丢掉了维与维之间的差异**——
而判据恰恰依赖具体某维的数值（例：「团下界 × 可用时段数」的交叉），
一旦压成均值，模型就无法区分「哪一维高」。注意力解决不了这个问题，
因为信息在**进注意力之前**就已经丢了。

所以 **v1 仍为默认**，v2 保留作为架构探索。若要继续这条线，正确做法是
**不池化**、直接把 16 维投影成 16 个 token（`Linear(1, d)` 逐维），
或按语义组做 `Linear(group_width, d)` 而不经过 mean/max。

v2 里**可保留的两点**（已验证有效，与池化无关）：
1. **POMO 式共享基线**——CE 基线取批内全样本平均 log-prob，期望不变、方差下降；
2. **macro-F1 选优 + 类权重**——accuracy 0.90 掩盖了 macro_f1 只有 0.888 的小类弱项。

训练 `train_selector_v2.py` 与 v1 的三点差别：
- **POMO 式共享基线**：CE 的基线取**批内全样本平均 log-prob** 而非本样本值。
  同一场景有多种等价表述时，单样本基线会因「采到哪个等价解」而抖动；
  减掉批均值期望不变、方差显著下降（POMO 用「N 条轨迹平均回报当基线」的同一思路）。
- **类权重对齐** + 以 **macro-F1** 选最优（不是 accuracy——大类会掩盖小类崩掉）。
- 标准化仍固化在模型内（`Normalize` 作为第一层），Java 端只喂原始 16 维。

```bash
python -m sports_ai.train_selector_v2 --samples 6000 --epochs 40 --d-model 64 --device cpu
```

⚠️ v1 权重与 ONNX 原样保留，v2 通过配置切换，**不破坏既有链路**。

---

### 📊 怎么确认「AI 真的按这些点位与输入推理了」

模型加载成功 ≠ 在推理。要坐实「输入 → 输出」的因果链，用下面三步（都不需要读代码）：

**① 确认模型已加载**（任一为 false 就说明这次跑的是规则路径）

```bash
curl -s -H "Authorization: Bearer <token>" http://localhost:8080/api/ai/status
# 期望：advisory / schemeGenerator / adversarial / laneAdvisor 四项的 loaded 均为 true
```

**② 确认编排过程真的调用了模型**——跑一次编排后 grep 日志，出现以下四类即坐实：

| 日志关键字 | 出自 | 含义 |
|-----------|------|------|
| `AI 编排模型就绪` | `OnnxInferenceService` | 选择器 + 冲突图 GNN 已加载 |
| `推理时自对抗: N 轮，基线冲突=X → 最终冲突=Y, D=Z, 精修=true` | `AdversarialSchemeService` | GAN 真的跑了多轮，D 是判别器实时打分 |
| `道次 AI 派遣: event=…, N 名运动员按 AI 优先级排序（款型 AI）` | `LaneAdvisorService` | 道次优先级来自模型而非默认顺序 |
| `兼项统计: … 名运动员（其中 M 名兼项…）` | `EventCooccurrenceService` | 兼项共现矩阵（冲突图的边） |

反过来，出现 `模型缺失` / `模型加载失败` / `推理失败…回退规则编排` 任一条，即表示**这次编排没走 AI**。

**③ 注意「冲突恒为 0」不等于 AI 没跑。** 若兼项统计为 **0 名兼项**（即每名运动员只报一项），
则冲突目标函数恒等于 0，此时自对抗会显示 `基线冲突=0.000 → 最终冲突=0.000`——
这是**数据决定的**（没有冲突可躲），不是模型没工作；`D=` 分值仍在随输入变化，说明 G/D 网络在推理。
想看到 AI 真正「择优」，必须造出有兼项的数据（同一运动员报 2 项以上）。

**实测对照**（同一模型、同一套代码，只改输入的兼项关系）：

| 输入 | 兼项人数 | 判别器 D 分 | 说明 |
|------|:---:|:---:|------|
| 单项全员 | 0 / 720 | `-2.231` | 冲突恒 0，无可躲 |
| 加报兼项 | 18 / 36 | `-1.455` | 冲突目标非 0，D 分随之改变 |

编排返回体里的 `aiReport` / `algorithmPortfolio.aiReport` 也会如实给出
`laneStyle`（AI 派遣款型）、`rounds`（自对抗轮数）、`dScore`（判别器打分）、
`conflictBefore` / `conflict`（择优前后冲突）、`improved`（是否真改进了）、
`residualConflicts`（落库后残余冲突），以及 `adversarial: enabled | unavailable`
（模型不可用时**如实报 unavailable，绝不静默**）。

> ⚠️ `improved: false` + `conflictBefore = conflict = 0` 是**正常且正确**的：
> 求解器主方案已把冲突降到 0，AI 候选方案自然无从改进——基线本就 0 冲突。
> 这时判断 AI 是否在工作，要看 `dScore` 是否随输入变化，而不是看 `improved`。

> 单测 `OnnxInferenceServiceTest#adviceActuallyDependsOnInput` 把上述因果链固化成了回归钉子：
> 单元时长 ×30 → 取消概率必须变；兼项关系从「无边」变成「a-b 相连」→ GNN 优先级必须变。
> 若哪天模型改成「无论输入都返回同一份常量」，该用例会立刻变红。
