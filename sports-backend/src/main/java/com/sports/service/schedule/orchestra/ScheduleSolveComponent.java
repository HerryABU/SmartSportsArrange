package com.sports.service.schedule.orchestra;

import com.sports.schedule.core.primitive.Pool;
import com.sports.schedule.core.primitive.Unit;
import com.sports.schedule.core.primitive.Window;
import com.sports.schedule.opt.solver.Placement;
import com.sports.schedule.opt.solver.ScheduleOptimizer;
import com.sports.schedule.opt.solver.SchedulePlan;
import com.sports.schedule.opt.solver.ScheduleUnit;
import com.sports.schedule.opt.alns.AlnsImprover;
import com.sports.schedule.opt.ga.GeneticAlgorithm;
import com.sports.schedule.opt.fixopt.FixAndOptimizer;
import com.sports.schedule.opt.lns.LnsImprover;
import com.sports.schedule.opt.mnsa.MultiNeighborhoodAnnealer;
import com.sports.schedule.opt.portfolio.AlgorithmPortfolio;
import com.sports.schedule.rule.RuleBasedScheduler;
import com.sports.schedule.rule.RuleScheduleConfig;
import com.sports.schedule.rule.RuleUnit;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sports.schedule.support.ScheduleSupport.*;

import com.sports.entity.event.Event;
import com.sports.schedule.analysis.ScheduleFeasibilityService;
import com.sports.schedule.core.math.SchedulePlacementMath;
import com.sports.service.arrange.ArrangementService;
import com.sports.service.schedule.result.ScheduleBuildComponent;

/**
 * 赛程求解组件（从 {@code ScheduleService} 抽出）：负责把「每个项目的落位 + 时长」
 * 整体求出来——规则模式（确定性 first-fit）或优化模式（Timefold 组合求解 + GA + LNS）。
 *
 * <p>求解结果只写回传入的 {@code solvedPlacement}（并把求解器选定的时长写回 {@code unit.duration}），
 * 真正的落库仍由主循环统一完成——「求解」与「持久化」解耦，求解失败时零副作用回退贪心。</p>
 *
 * <p>持有两个算法服务与规则编排器，并复用 {@link ScheduleBuildComponent} 的场地池解析，
 * 全部为 Spring 无关的纯装配逻辑（仅持有注入的依赖）。</p>
 */
@Slf4j
public class ScheduleSolveComponent {

    private final ScheduleOptimizer scheduleOptimizer;
    private final RuleBasedScheduler ruleBasedScheduler;
    private final GeneticAlgorithm geneticAlgorithm;
    private final LnsImprover lnsImprover;
    private final MultiNeighborhoodAnnealer mnsaAnnealer;
    private final AlnsImprover alnsImprover;
    private final FixAndOptimizer fixAndOptimizer;
    private final ScheduleBuildComponent buildComponent;

    /**
     * 可解性诊断器（无状态纯分析，字段直持有即可，无需进 Spring 装配）。
     *
     * <p>刻意<b>不改构造器签名</b>：本组件是手工装配的（{@code ScheduleService} 里 new），
     * 加构造参数会连带改 4 个 {@code @InjectMocks} 测试类；而诊断器本身无外部依赖，
     * 直接持有最省事且不增加测试负担。</p>
     */
    private final ScheduleFeasibilityService feasibilityService = new ScheduleFeasibilityService();

    /**
     * 精修链调参的<b>延迟读取</b>入口——见 {@link ScheduleTuning} 的类注释。
     *
     * <p>⚠️ 绝不能在构造期把值快照成字段：facade 的 {@code @Value} 字段此时尚未注入，全是 0，
     * 而「&gt;0 才启用」的判据会让整条精修链静默关闭。这里持有一个 supplier，每次求解现取。</p>
     */
    private final java.util.function.Supplier<ScheduleTuning> tuningSupplier;

    public ScheduleSolveComponent(ScheduleOptimizer scheduleOptimizer,
                                  RuleBasedScheduler ruleBasedScheduler,
                                  GeneticAlgorithm geneticAlgorithm,
                                  LnsImprover lnsImprover,
                                  MultiNeighborhoodAnnealer mnsaAnnealer,
                                  AlnsImprover alnsImprover,
                                  FixAndOptimizer fixAndOptimizer,
                                  ScheduleBuildComponent buildComponent,
                                  java.util.function.Supplier<ScheduleTuning> tuningSupplier) {
        this.scheduleOptimizer = scheduleOptimizer;
        this.ruleBasedScheduler = ruleBasedScheduler;
        this.geneticAlgorithm = geneticAlgorithm;
        this.lnsImprover = lnsImprover;
        this.mnsaAnnealer = mnsaAnnealer;
        this.alnsImprover = alnsImprover;
        this.fixAndOptimizer = fixAndOptimizer;
        this.buildComponent = buildComponent;
        this.tuningSupplier = tuningSupplier;
    }

    /** 当前生效的精修链调参（每次读取都取最新值；求解链与启动期日志共用同一口径）。 */
    public ScheduleTuning tuning() {
        return tuningSupplier.get();
    }

    /** 精修链是否至少有一环被启用——装配自检用，见 {@link ScheduleTuning#refineChainEnabled()}。 */
    public boolean refineChainEnabled() {
        return tuning().refineChainEnabled();
    }
    // ==================== 以下方法由 scripts/refactor_extract_solve_component.py 从 ScheduleService 迁入 ====================

    /**
     * 规则模式编排（U39/B36）：把单元适配成 {@link RuleUnit}，交给确定性规则编排器出方案。
     *
     * <p>与 {@link #fillSolvedFromSolver} 完全对称：同样只写回 {@code solvedPlacement}
     * （及 {@code unit.duration}），真正的落库仍由主循环统一完成——「规则」与「持久化」解耦，
     * 规则排不下的单元由主循环贪心兜底，接口在任何情况下都能给出方案。</p>
     *
     * <p>组次/道次级规则（蛇形分组、固定分道）在 {@code saveSchedule → autoArrangeFor} 的既有管线
     * 中生效，本方法只负责「时间线」级别（哪个项目、哪天、哪个时段、哪刻开始、多长时间）。</p>
     */
    public void fillSolvedFromRules(List<Unit> units, Pool trackPool, Pool fieldPool,
                                     Map<String, Pool> dedicatedPools, String mainVenueCode,
                                     Set<String> fieldVenueCodes, Map<String, String> codeToName,
                                     Map<String, Integer> codeToParallelMax,
                                     int trackSlots, int fieldSlots, List<Window> windows,
                                     Map<Long, String> event2Group, int unitInterval,
                                     RuleScheduleConfig ruleConfig,
                                     Map<Unit, Placement> solvedPlacement,
                                     Map<String, Object> portfolioInfo) {
        // ① 与求解器完全相同的池解析/候选栅格口径（保证规则解与求解解可互替）
        Map<Unit, Pool> unitPool = new IdentityHashMap<>();
        for (Unit u : units) {
            if (u.participants <= 0) continue;
            unitPool.put(u, buildComponent.resolvePool(u, trackPool, fieldPool, mainVenueCode, fieldVenueCodes,
                    codeToName, codeToParallelMax, dedicatedPools, trackSlots, fieldSlots));
        }
        if (unitPool.isEmpty()) return;

        Map<String, List<Placement>> rangeByPool = new LinkedHashMap<>();
        for (Pool p : unitPool.values()) {
            rangeByPool.computeIfAbsent(p.label, k -> SchedulePlacementMath.placementsOf(p, windows, unitInterval));
        }

        // ② 适配为规则层公共 DTO（不让 ScheduleService 的私有内部类泄漏出服务层）
        List<RuleUnit> ruleUnits = new ArrayList<>();
        Map<String, Unit> unitByKey = new LinkedHashMap<>();
        for (int i = 0; i < units.size(); i++) {
            Unit u = units.get(i);
            Pool pool = unitPool.get(u);
            if (pool == null) continue;
            List<Placement> range = rangeByPool.get(pool.label);
            List<Placement> cands = new ArrayList<>();
            int floor = SchedulePlacementMath.minDurationOf(u);
            for (Placement p : range) {
                if (p.getMaxDuration() >= floor) cands.add(p);
            }
            if (cands.isEmpty()) continue;   // 该池整块放不下 → 交给贪心如实报「排不下」
            String key = "u" + i;
            unitByKey.put(key, u);
            ruleUnits.add(new RuleUnit(key, u.event.getId(), u.event.getName(), u.grade, u.track,
                    isSprint(u.event.getDistanceType(), u.event.getCode()),
                    pool.label, u.track ? null : event2Group.get(u.event.getId()),
                    Math.max(SchedulePlacementMath.intervalOf(u, unitInterval), 1), u.rawDuration, floor,
                    SchedulePlacementMath.sortedAthletes(u), cands));
        }
        if (ruleUnits.isEmpty()) return;

        // ③ 规则编排（确定性、毫秒级）
        RuleBasedScheduler.RulePlan plan = ruleBasedScheduler.plan(ruleUnits, ruleConfig);
        for (Map.Entry<String, RuleBasedScheduler.Assignment> e : plan.assignments().entrySet()) {
            Unit u = unitByKey.get(e.getKey());
            if (u == null) continue;
            solvedPlacement.put(u, e.getValue().placement());
            u.duration = e.getValue().duration();
        }
        if (portfolioInfo != null) {
            Map<String, Object> ruleInfo = new LinkedHashMap<>();
            ruleInfo.put("placed", plan.placedCount());
            ruleInfo.put("unplaced", plan.unplacedCount());
            ruleInfo.put("residualConflicts", plan.residualConflicts());
            ruleInfo.put("elapsedMillis", plan.elapsedMillis());
            ruleInfo.put("lanePolicy", ruleConfig.lanePolicy().name());
            ruleInfo.put("advanceCount", ruleConfig.advanceCount());
            ruleInfo.put("conflictBufferMinutes", ruleConfig.conflictBufferMinutes());
            ruleInfo.put("conflictCheckEnabled", ruleConfig.conflictCheckEnabled());
            ruleInfo.put("spreadSharedAcrossDays", ruleConfig.spreadSharedAcrossDays());
            ruleInfo.put("dayMode", ruleConfig.dayMode());
            // 每个单元的落位理由（可解释性），上限 200 条避免大校响应膨胀
            List<Map<String, Object>> decisions = new ArrayList<>();
            for (RuleBasedScheduler.Decision d : plan.decisions()) {
                if (decisions.size() >= 200) break;
                Map<String, Object> dm = new LinkedHashMap<>();
                dm.put("unitKey", d.unitKey());
                dm.put("eventName", d.eventName());
                dm.put("grade", d.grade());
                dm.put("pool", d.pool());
                dm.put("dayTime", d.dayTime());
                dm.put("venue", d.venue());
                dm.put("slotIdx", d.slotIdx());
                dm.put("duration", d.duration());
                dm.put("residualConflicts", d.residualConflicts());
                dm.put("rule", d.rule());
                dm.put("candidatesTried", d.candidatesTried());
                decisions.add(dm);
            }
            ruleInfo.put("decisions", decisions);
            portfolioInfo.put("rule", ruleInfo);
            portfolioInfo.put("basis", "规则模式：确定性 first-fit（固定分道 + 时间栅格），"
                    + "毫秒级可复现；ruleLanePolicy / ruleAdvanceCount / 兼项缓冲均真实生效，附逐单元决策明细");
        }
        log.info("规则编排: 排入 {}/{} 个单元, 残余兼项冲突 {} 处, 耗时 {}ms",
                plan.placedCount(), ruleUnits.size(), plan.residualConflicts(), plan.elapsedMillis());
    }

    /**
     * 短跑判定：distanceType="短跑" 或项目编码为 100/200 米（男女通用）。
     * 短跑后赶田赛需要更大缓冲，仅用于排布偏好，不改变冲突分级口径。
     */
    private static boolean isSprint(String distanceType, String code) {
        if (distanceType != null && distanceType.contains("短")) return true;
        if (code == null) return false;
        String c = code.trim().toUpperCase();
        return c.equals("100M") || c.equals("100F") || c.equals("200M") || c.equals("200F");
    }


    /**
     * 用约束求解器求出全局编排方案（每个项目的落位 + 时长）。
     *
     * <p>求解结果只写回 {@code solvedPlacement}（并把求解器选定的时长写回 {@code unit.duration}），
     * 真正的落库仍由主循环统一完成——「求解」与「持久化」解耦，求解失败时零副作用回退贪心。</p>
     *
     * @param solverStat 出参：[0] = 采用解的项目数，[1] = 求解后的残余兼项冲突数
     */
    public void fillSolvedFromSolver(List<Unit> units, Pool trackPool, Pool fieldPool,
                                      Map<String, Pool> dedicatedPools, String mainVenueCode,
                                      Set<String> fieldVenueCodes, Map<String, String> codeToName,
                                      Map<String, Integer> codeToParallelMax,
                                      int trackSlots, int fieldSlots, List<Window> windows,
                                      Map<Long, String> event2Group, int unitInterval,
                                      RuleScheduleConfig ruleConfig,
                                      Map<Unit, Placement> solvedPlacement, int[] solverStat,
                                      Map<String, Object> portfolioInfo) {
        if (scheduleOptimizer == null) return;

        // ① 预解析每个单元所属的并发池。与主循环调用同一个方法、同一顺序，
        //    因此主循环再次解析必然得到同一个池，不会出现「解落在别的池」。
        Map<Unit, Pool> unitPool = new IdentityHashMap<>();
        for (Unit u : units) {
            if (u.participants <= 0) continue;
            unitPool.put(u, buildComponent.resolvePool(u, trackPool, fieldPool, mainVenueCode, fieldVenueCodes,
                    codeToName, codeToParallelMax, dedicatedPools, trackSlots, fieldSlots));
        }
        if (unitPool.isEmpty()) return;

        // ② 位置值域按池生成一次并复用（同池单元共享同一批候选位置）
        Map<String, List<Placement>> rangeByPool = new LinkedHashMap<>();
        for (Pool p : unitPool.values()) {
            rangeByPool.computeIfAbsent(p.label, k -> SchedulePlacementMath.placementsOf(p, windows, unitInterval));
        }

        // ③ 组装计划实体：每个单元只暴露「自己池里、且放得下其时长下限」的位置
        List<ScheduleUnit> optUnits = new ArrayList<>();
        for (int i = 0; i < units.size(); i++) {
            Unit u = units.get(i);
            Pool pool = unitPool.get(u);
            if (pool == null) continue;
            int floor = SchedulePlacementMath.minDurationOf(u);
            List<Placement> cands = new ArrayList<>();
            for (Placement p : rangeByPool.get(pool.label)) {
                if (p.getMaxDuration() >= floor) cands.add(p);
            }
            if (cands.isEmpty()) continue;   // 该池整块放不下 → 交给贪心如实报「排不下」
            optUnits.add(new ScheduleUnit("u" + i, u.event.getId(), u.event.getName(), u.grade, u.track,
                    pool.label, u.track ? null : event2Group.get(u.event.getId()),
                    unitInterval, u.rawDuration, floor, SchedulePlacementMath.sortedAthletes(u), SchedulePlacementMath.durationChoicesOf(u), cands,
                    ruleEventAttrs(u.event)));
        }
        if (optUnits.isEmpty()) return;

        List<Placement> allPlacements = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (List<Placement> list : rangeByPool.values()) {
            for (Placement p : list) {
                if (seen.add(p.getId())) allPlacements.add(p);
            }
        }

        // ④ 求解：先提取实例特征，再由算法组合层选出候选算法，波次跑完取最优。
        //    容量紧张 → 模拟退火/迟接受（允许暂时变差才跳得出「用压缩换时间」的深坑）；
        //    容量宽裕 → 禁忌搜索（记住走过的路，避免循环）；兼项密集 → 多样化迟接受（多邻域）。
        SchedulePlan problem = new SchedulePlan(allPlacements, optUnits);

        // ④-0 **可解性诊断**：把「排得下吗 / 排不下的是什么 / 怎么办」结构化输出进编排响应。
        //     编排接口过去只回「编排完成 + 统计」，操作者看不到「哪些其实放不下、为什么」；
        //     诊断与下游求解读**同一份** (optUnits, allPlacements)，因此结论可复现、可追溯。
        //     三类不可解分开报告：容量缺口（加天/加场地）、超大单元（必须拆批）、
        //     团下界（结构性不可解，加场地无效）；外加未排清单与建议动作。
        if (portfolioInfo != null) {
            try {
                Map<String, Object> feasibility = feasibilityService.diagnose(optUnits, allPlacements);
                portfolioInfo.put("feasibility", feasibility);
                Map<?, ?> summary = (Map<?, ?>) feasibility.get("summary");
                log.info("可解性诊断: 可排 {}/{} 组次（{}），未排 {}；可行={}；最少 {} 天",
                        summary.get("placed"), summary.get("tasks"),
                        ScheduleFeasibilityService.percent(
                                ((Number) summary.get("placed")).intValue(),
                                ((Number) summary.get("tasks")).intValue()),
                        summary.get("unplaced"), feasibility.get("feasible"),
                        ((Map<?, ?>) feasibility.get("bounds")).get("minDaysByCapacity"));
            } catch (Exception ex) {
                log.warn("可解性诊断失败（不影响编排）: {}", ex.toString());
            }
        }

        AlgorithmPortfolio.Features features = AlgorithmPortfolio.extract(optUnits, allPlacements);
        if (portfolioInfo != null) {
            portfolioInfo.put("features", features.toMap());
            portfolioInfo.put("basis", "按实例特征（紧张度 / 兼项密度）动态选择；"
                    + "多算法并行探索后取评分最优者");
            // 候选名/胜出者/预算由 solveWithPortfolio 用真实执行回填——旧实现在这里另跑
            // 一次 planFor(features, 1) 猜候选，既没 AI advisory、预算也被钳到 800ms，观测失真。
        }
        SchedulePlan solvedPlan = scheduleOptimizer
                .solveWithPortfolio(problem, features, portfolioInfo).orElse(null);
        if (solvedPlan == null) {
            return;
        }

        // 取出波次解供 GA 复用，并从对外信息中移除（_waves 是 SchedulePlan 对象，不能进 JSON）。
        @SuppressWarnings("unchecked")
        List<SchedulePlan> waveSeeds = portfolioInfo != null && portfolioInfo.get("_waves") instanceof List<?>
                ? (List<SchedulePlan>) portfolioInfo.remove("_waves") : List.of();

        // 精修链调参：**在这里取一次**（而不是构造期快照）。facade 的 @Value 字段到这一步早已注入，
        // 因此拿到的就是配置文件里的真实值；构造期取值只会拿到 0 并把整条链关掉。
        final ScheduleTuning tuning = tuning();

        // ④b **遗传算法（GA）**：种群 + 交叉 + 变异，全局并行探索。
        //     与多起点波次的区别：波次是「各跑各的、跑完比大小」，GA 让好解之间繁殖——
        //     好的落位模式被交叉重组、坏的被变异扰动，能组合出任何单个起点都到不了的结构。
        try {
            if (tuning.gaEnabled()) {
                SchedulePlan before = solvedPlan;
                Optional<SchedulePlan> evolved = geneticAlgorithm.evolve(
                        before, tuning.gaPopulation(), tuning.gaGenerations(),
                        java.time.Duration.ofMillis(Math.max(200, tuning.gaIndividualMillis())),
                        tuning.gaMutationRate(), ScheduleOptimizer.RANDOM_SEED, waveSeeds);
                if (evolved.isPresent()) {
                    solvedPlan = evolved.get();
                    if (portfolioInfo != null) {
                        portfolioInfo.put("ga", "已启用：种群 " + tuning.gaPopulation()
                                + "、" + tuning.gaGenerations() + " 代");
                        portfolioInfo.put("gaScore", String.format("%s → %s",
                                before.getScore(), solvedPlan.getScore()));
                    }
                } else if (portfolioInfo != null) {
                    portfolioInfo.put("ga", "种群进化后无改进（初始解已足够好）");
                }
            }
        } catch (Exception ex) {
            log.warn("遗传算法失败（保留算法组合层的结果）: {}", ex.toString());
        }

        // ④c **大邻域搜索精修（LNS）**：破坏一块 → 只重建这一块 → 只接受更好的。
        //     与上游的区别在粒度：局部搜索一次动一个项目，LNS 一次拔出「一个年级 / 一个时段窗口 /
        //     某个最忙运动员的全部项目」，在子空间里重新优化，其余部分用 @PlanningPin 锁定不动。
        //     因此每轮代价很小，能在同样预算里做很多次真正触到"根"的调整。
        try {
            if (tuning.lnsEnabled()) {
                int rounds = Math.min(tuning.lnsRounds(), 20);
                long perRound = Math.max(200, tuning.lnsRoundMillis());
                SchedulePlan before = solvedPlan;
                Optional<SchedulePlan> improved =
                        lnsImprover.improve(before, rounds, java.time.Duration.ofMillis(perRound));
                if (improved.isPresent()) {
                    solvedPlan = improved.get();
                    if (portfolioInfo != null) {
                        portfolioInfo.put("lns", "已启用：破坏-重建 " + rounds + " 轮，每轮 " + perRound + "ms");
                        portfolioInfo.put("lnsScore", String.format("%s → %s",
                                before.getScore(), solvedPlan.getScore()));
                    }
                } else if (portfolioInfo != null) {
                    portfolioInfo.put("lns", rounds + " 轮未改进（当前解已局部稳定）");
                }
            }
        } catch (Exception ex) {
            log.warn("LNS 精修失败（保留算法组合层的结果）: {}", ex.toString());
        }

        // ④d **多邻域模拟退火精修（MNSA）**：六种邻域移动（换位/迁移/时长/压缩/拔除冲突/补排空缺）
        //     + UCB1 自适应切换 + SA 接受准则。与 LNS 的区别在粒度与代价：LNS 每轮要跑一次求解器、
        //     改得深但步数少；MNSA 一步只是「改一两个单元的落位/时长 + 快速评分」，能在同样预算里
        //     做几十上百步。中途允许暂时变差（退火爬坡），但只把严格更优的解交给下游。
        try {
            if (tuning.mnsaEnabled()) {
                int iters = Math.min(tuning.mnsaIterations(), 200);
                SchedulePlan before = solvedPlan;
                Map<String, Object> mnsaInfo = new LinkedHashMap<>();
                Optional<SchedulePlan> annealed =
                        mnsaAnnealer.anneal(before, iters, ScheduleOptimizer.RANDOM_SEED, mnsaInfo);
                if (annealed.isPresent()) {
                    solvedPlan = annealed.get();
                    if (portfolioInfo != null) {
                        portfolioInfo.put("mnsa", "已启用：" + iters + " 步多邻域退火（六邻域 UCB1 自适应）");
                        portfolioInfo.put("mnsaScore", String.valueOf(mnsaInfo.get("score")));
                        portfolioInfo.put("mnsaStats", mnsaInfo.get("moveStats"));
                    }
                } else if (portfolioInfo != null) {
                    portfolioInfo.put("mnsa", iters + " 步退火后无改进（当前解已局部稳定）");
                }
            }
        } catch (Exception ex) {
            log.warn("MNSA 精修失败（保留上游算法的结果）: {}", ex.toString());
        }

        // ⑤ **自适应大邻域搜索精修（ALNS）**：破坏-修复循环 + UCB1 双老虎机。
        //     与 ④c 固定轮换邻域的 LNS 相比：破坏端四种算子（随机/冲突簇/最忙运动员/窗口）
        //     由老虎机按实际收益选择——冲突簇破坏直接利用兼项冲突的图结构；修复端
        //     贪心/随机插入代替完整求解，单轮成本降低一个数量级，同样预算能做更多轮。
        try {
            if (tuning.alnsEnabled()) {
                int rounds = Math.min(tuning.alnsRounds(), 30);
                SchedulePlan before = solvedPlan;
                Map<String, Object> alnsInfo = new LinkedHashMap<>();
                Optional<SchedulePlan> improved =
                        alnsImprover.improve(before, rounds, ScheduleOptimizer.RANDOM_SEED, alnsInfo);
                if (improved.isPresent()) {
                    solvedPlan = improved.get();
                    if (portfolioInfo != null) {
                        portfolioInfo.put("alns", "已启用：" + rounds + " 轮破坏-修复（UCB1 自适应算子选择）");
                        portfolioInfo.put("alnsScore", String.valueOf(alnsInfo.get("score")));
                        portfolioInfo.put("alnsStats", Map.of(
                                "destroy", alnsInfo.get("destroyStats"),
                                "repair", alnsInfo.get("repairStats")));
                    }
                } else if (portfolioInfo != null) {
                    portfolioInfo.put("alns", rounds + " 轮未改进（当前解已局部稳定）");
                }
            }
        } catch (Exception ex) {
            log.warn("ALNS 精修失败（保留上游算法的结果）: {}", ex.toString());
        }

        // ⑥ **Fix-and-Optimize 局部精确修复**：把残余兼项冲突切成连通分量切片，
        //     逐片「冻结其余（@PlanningPin）+ 小预算精确重排」。轻手法（MNSA/ALNS）之后
        //     仍有顽固冲突链时，只有放开整条链才有自由度真正错开——解多个小规模子问题
        //     优于解一个大问题，与 Benders「告诉求解器病在哪」的思想同源。
        //     2026-09-27 升级为多轮重排：每轮治至多 10 个切片、预算逐轮翻倍（封顶 ×4），
        //     切片全部消除或整轮无接受即停——旧实现只治一轮、剩余切片原样残留。
        try {
            if (tuning.fixoptEnabled()) {
                int passes = Math.min(tuning.fixoptRounds(), 5);
                long sliceMillis = Math.max(200, tuning.fixoptSliceMillis());
                SchedulePlan before = solvedPlan;
                Map<String, Object> fixoptInfo = new LinkedHashMap<>();
                Optional<SchedulePlan> repaired = fixAndOptimizer.optimizeMultiPass(
                        before, passes, 10, java.time.Duration.ofMillis(sliceMillis),
                        ScheduleOptimizer.RANDOM_SEED, fixoptInfo);
                if (repaired.isPresent()) {
                    solvedPlan = repaired.get();
                    if (portfolioInfo != null) {
                        portfolioInfo.put("fixopt", "已启用：" + passes + " 轮升级重排（预算逐轮翻倍），治疗 "
                                + fixoptInfo.get("slicesTreated") + "/" + fixoptInfo.get("slicesTotal")
                                + " 个冲突切片，接受 " + fixoptInfo.get("accepted") + " 个");
                        portfolioInfo.put("fixoptScore", String.valueOf(fixoptInfo.get("score")));
                    }
                } else if (portfolioInfo != null) {
                    portfolioInfo.put("fixopt", "无冲突切片或重排后无改进（当前解已局部稳定）");
                }
            }
        } catch (Exception ex) {
            log.warn("Fix-and-Optimize 精修失败（保留上游算法的结果）: {}", ex.toString());
        }

        // ⑤ 回填：位置与时长一起生效。时长写回 u.duration 之后，compressionReport 反映的就是
        //    真正落地的时长，而不是「预计要压多少」。
        int applied = 0;
        for (ScheduleUnit su : solvedPlan.getUnits()) {
            if (!su.isPlaced()) continue;
            int idx = Integer.parseInt(su.getKey().substring(1));
            Unit u = units.get(idx);
            solvedPlacement.put(u, su.getPlacement());
            u.duration = su.getDuration();
            applied++;
        }
        solverStat[0] = applied;
        solverStat[1] = SchedulePlacementMath.countResidualClashes(solvedPlacement);
    }

    /**
     * 规则注入上下文里的 {@code event.*} 字段——键与
     * {@code ArrangementService#ruleContextOf} <b>逐一对齐</b>。
     *
     * <p>两条路径（编排阶段逐落位注入、求解阶段动态约束）若字段名不一致，同一份规则片段
     * 就会出现「编排时命中、求解时静默不命中」的诡异现象。这里显式对齐，杜绝该缺陷。</p>
     */
    private static Map<String, Object> ruleEventAttrs(com.sports.entity.event.Event e) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (e == null) {
            return m;
        }
        m.put("id", e.getId());
        m.put("name", e.getName());
        m.put("category", e.getCategory());
        m.put("track", e.getTrack());
        m.put("team", e.getTeam());
        m.put("teamMembers", e.getTeamMembers());
        m.put("concurrency", e.getConcurrency());
        m.put("venueCode", e.getDefaultVenueCode());
        m.put("gradeGroup", e.getGradeGroup());
        return m;
    }

}
