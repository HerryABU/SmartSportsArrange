package com.sports.service.arrange;

import com.sports.collab.ScheduleCollaborationService;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.referee.Referee;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.schedule.rule.inject.RuleInjectionService;
import com.sports.schedule.rule.inject.RuleOutcome;
import com.sports.schedule.rule.style.ArrangeStyle;
import com.sports.service.arrange.alloc.AllocationResult;
import com.sports.service.arrange.alloc.ArrangementAllocator;
import com.sports.service.arrange.alloc.RuleInjectionScorer;
import com.sports.service.arrange.alloc.SeedRankCalculator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 编排核心池化服务：把运动员池排入赛次各组的组次/道次并落库。
 *
 * <p>从 {@code ArrangementService} 拆出，供「直接编排」与「预赛晋级后重排决赛」两条链路共用，
 * 避免预赛晋级服务与编排门面互相依赖。入组/分道算法委托 {@link ArrangementAllocator}，
 * 裁判分配与视图挂载委托 {@link ArrangementRefereeService}。</p>
 */
@Slf4j
@Service
@Transactional
public class ArrangementPoolService {

    private final ArrangementRepository arrangementRepository;
    private final ArrangementRefereeService refereeService;
    private final RuleInjectionService ruleInjectionService;
    private final ScheduleCollaborationService collaborationService;

    private final ArrangementAllocator allocator;
    private final SeedRankCalculator seedRankCalculator;
    private final RuleInjectionScorer ruleScorer;

    /** 对抗式自检最大重排轮数（可由编排请求 config.adversarialRounds 逐次覆盖）。 */
    @Value("${sports.schedule.adversarial-max-rounds:5}")
    private int adversarialMaxRounds = 5;

    public ArrangementPoolService(ArrangementRepository arrangementRepository,
                                  RegistrationRepository registrationRepository,
                                  ResultRepository resultRepository,
                                  RuleInjectionService ruleInjectionService,
                                  ScheduleCollaborationService collaborationService,
                                  ArrangementRefereeService refereeService,
                                  com.sports.schedule.ai.advisor.LaneAdvisorService laneAdvisorService) {
        this.arrangementRepository = arrangementRepository;
        this.refereeService = refereeService;
        this.ruleInjectionService = ruleInjectionService;
        this.collaborationService = collaborationService;
        this.ruleScorer = new RuleInjectionScorer(ruleInjectionService);
        this.seedRankCalculator = new SeedRankCalculator(resultRepository, registrationRepository, laneAdvisorService);
        this.allocator = new ArrangementAllocator(ruleScorer);
    }

    /** 默认对抗重排轮数（来自配置 sports.schedule.adversarial-max-rounds）。 */
    public int defaultAdversarialRounds() {
        return adversarialMaxRounds;
    }

    /** 预览用分配（不落库、不分配裁判）。 */
    public AllocationResult allocatePreview(Event event, List<Athlete> athletes, int lanes) {
        return allocator.allocate(event, athletes, lanes, null, null, false, ArrangeStyle.CLASS.id, null);
    }

    /**
     * 把运动员池排入 (round) 的组与道次，保存并返回视图结果。
     * 硬约束：同一组不能同班；组数 = max(按道次所需组数, 最大单班人数)。
     *
     * @param locked 人工锁定项（isManual=true）。它们作为「已占位」参与分配：
     *               自动编排必须避开它们所在的组与道次，且组号不会回退重排（U12/B18）。
     */
    public Map<String, Object> arrangePool(Event event, List<Athlete> pool,
                                           String grade, String gender, int lanes,
                                           Map<String, Object> ruleConfig, String round,
                                           List<Arrangement> qualifierRefs, List<Arrangement> locked,
                                           int adversarialRounds) {
        List<Arrangement> lockedRows = locked == null ? List.of() : locked;
        log.info("编排: eventId={}, grade={}, gender={}, lanes={}, round={}, pool={}, locked={}",
                event.getId(), grade, gender, lanes, round, pool.size(), lockedRows.size());

        int athleteCount = pool.size() + lockedRows.size();
        if (athleteCount == 0) {
            return Map.of("eventId", event.getId(), "eventName", event.getName(),
                    "grade", grade, "gender", gender, "round", round,
                    "heats", List.of(), "statistics", Map.of("totalAthletes", 0, "totalHeats", 0));
        }

        boolean lottery = Boolean.TRUE.equals(event.getDrawLots());
        // 「自定义规则」款型：名义上  = 自定义规则，用户可选择是哪一款。
        // 默认 class（班级均衡）；snake（蛇形排布）；snakeSeed（种子蛇形）。取 ruleConfig.styleRule，兼容旧布尔 snakeGrouping。
        String styleRule = ArrangementAllocator.resolveArrangeStyle(ruleConfig);
        boolean snakeMode = ArrangementAllocator.isSnakeRule(styleRule);
        // 种子名次（驱动蛇形分散的排序口径）：
        //   SNAKE_SEEDED → 按成绩/预赛名次；AI → 按模型输出的派遣优先级（失败自动回退成绩种子）。
        Map<Long, Integer> seedRank;
        if (ArrangeStyle.AI.id.equals(styleRule)) {
            seedRank = seedRankCalculator.buildAiSeedRank(event, pool, lanes);
        } else if (ArrangeStyle.SNAKE_SEEDED.id.equals(styleRule)) {
            seedRank = seedRankCalculator.buildSeedRank(event, qualifierRefs);
        } else {
            seedRank = null;
        }
        AllocationResult placement;
        List<String> hardViolations;
        int rearrange = 0;
        long baseSeed = System.nanoTime();
        // 对抗式自检：生成 → 独立校验硬约束 → 若违反则以不同随机种子重排，最多 adversarialRounds 轮
        // 蛇形款型为确定性算法（无随机），单趟生成即可。
        do {
            placement = allocator.allocate(event, pool, lanes, lockedRows,
                    (snakeMode || rearrange == 0) ? null : (baseSeed + rearrange), lottery, styleRule, seedRank);
            hardViolations = allocator.validatePlacement(placement, lanes, snakeMode);
            rearrange++;
        } while (!hardViolations.isEmpty() && rearrange < adversarialRounds);
        int heats = placement.heats();

        // 版本号：取该赛次当前最大版本 + 1
        Integer maxVersion = arrangementRepository.findMaxVersionByEventId(event.getId());
        int version = maxVersion != null ? maxVersion + 1 : 1;

        Map<Long, Arrangement> qualifierByAthlete = new HashMap<>();
        if (qualifierRefs != null) {
            for (Arrangement q : qualifierRefs) {
                qualifierByAthlete.put(q.getAthlete().getId(), q);
            }
        }

        // 田赛（track=false）：resolveLanes 返回工位数（X 人一组），heat 号即出场顺序，
        // 故 position 落库为 h+1；径赛 position 恒为 null（以 lane 表达道次）。
        boolean isField = Boolean.FALSE.equals(event.getTrack());
        List<Arrangement> arrangements = new ArrayList<>();
        List<Arrangement> toSave = new ArrayList<>();
        for (int h = 0; h < heats; h++) {
            for (Arrangement arr : placement.heatsMatrix().get(h)) {
                // 人工锁定项已在库中（有 id）：直接纳入结果视图，不重复插入，也不覆盖其组次/道次
                if (arr.getId() != null) {
                    arrangements.add(arr);
                    continue;
                }
                Athlete athlete = arr.getAthlete();
                Arrangement qualifier = qualifierByAthlete.get(athlete.getId());
                Arrangement row = Arrangement.builder()
                        .event(event)
                        .athlete(athlete)
                        .grade(grade)
                        .gender(gender)
                        .heat(h + 1)
                        .lane(arr.getLane())
                        .position(isField ? (h + 1) : null)
                        .round(round)
                        .qualified(qualifier != null && Boolean.TRUE.equals(qualifier.getQualified()))
                        .prelimRank(qualifier != null ? qualifier.getPrelimRank() : null)
                        .prelimTime(qualifier != null ? qualifier.getPrelimTime() : null)
                        .prelimTimeSeconds(qualifier != null ? qualifier.getPrelimTimeSeconds() : null)
                        .version(version)
                        .isManual(false)
                        .createdAt(LocalDateTime.now())
                        .updatedAt(LocalDateTime.now())
                        .build();
                toSave.add(row);
                arrangements.add(row);
            }
        }

        arrangementRepository.saveAll(toSave);
        log.info("编排保存完成: eventId={}, round={}, 共{}组{}名（含人工锁定{}名）, version={}",
                event.getId(), round, heats, arrangements.size(), lockedRows.size(), version);
        // 实时协作：道次编排落库即广播，让开着同一项目页面的他人尽早看到分组/道次变化
        collaborationService.notify("arrangement", "arranged", "Arrangement", event.getId());

        // 裁判自动分配：按「组次裁判数量」为每组分别安排（专长优先 + 负载均衡 + 并行组次互不抢占）
        List<String> refereeWarnings = refereeService.assignReferees(event, grade, gender, round, heats);

        // 构建 (年级|赛次|组次) → 裁判ID 列表 与 裁判ID → 实体 的查找表，供视图挂载
        Map<String, List<Long>> heatRefIds = refereeService.heatRefereeIds(event.getId(), grade, gender, round);
        Map<Long, Referee> refMap = refereeService.refereeMap();

        // 保存后统一生成视图（带数据库回填的 id）
        List<Map<String, Object>> heatDetails = new ArrayList<>();
        Map<Integer, List<Arrangement>> byHeat = arrangements.stream()
                .collect(Collectors.groupingBy(Arrangement::getHeat, TreeMap::new, Collectors.toList()));
        for (Map.Entry<Integer, List<Arrangement>> e : byHeat.entrySet()) {
            List<Map<String, Object>> lanesInHeat = new ArrayList<>();
            List<Arrangement> sortedInHeat = e.getValue().stream()
                    .sorted(Comparator.comparing(Arrangement::getLane, Comparator.nullsLast(Integer::compareTo)))
                    .collect(Collectors.toList());
            for (Arrangement saved : sortedInHeat) {
                lanesInHeat.add(ArrangementViews.laneInfo(saved));
            }
            Map<String, Object> heatInfo = ArrangementViews.laneBrief(e.getKey(), grade, lanesInHeat);
            refereeService.attachReferees(heatInfo, heatRefIds.getOrDefault(refereeService.refKey(grade, round, e.getKey()), List.of()), refMap);
            heatDetails.add(heatInfo);
        }

        log.info("编排结果视图生成完成: eventId={}, round={}, {}组{}名", event.getId(), round, heats, arrangements.size());

        Map<String, Object> statistics = new LinkedHashMap<>();
        statistics.put("totalAthletes", athleteCount);
        statistics.put("totalHeats", heats);
        statistics.put("lanes", lanes);
        statistics.put("version", version);
        statistics.put("avgPerHeat", heats > 0 ? Math.round(athleteCount * 10.0 / heats) / 10.0 : 0);
        statistics.put("maxPerHeat", heats > 0 ? placement.heatsMatrix().stream()
                .mapToInt(List::size).max().orElse(0) : 0);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", event.getId());
        result.put("eventName", event.getName());
        result.put("grade", grade);
        result.put("gender", gender);
        result.put("round", round);
        result.put("styleRule", styleRule);
        result.put("groupingMode", styleRule);
        result.put("heats", heatDetails);
        result.put("statistics", statistics);
        List<String> allWarnings = new ArrayList<>(placement.warnings());
        allWarnings.addAll(refereeWarnings);

        // 规则注入（形态一）：对每条落位评估用户规则片段，聚合后如实上报（不粉饰）
        RuleOutcome injected = RuleOutcome.empty();
        for (Arrangement arr : arrangements) {
            if (arr.getAthlete() == null) {
                continue;
            }
            injected.merge(ruleInjectionService.assess(
                    ruleScorer.ruleContextOf(event, arr.getAthlete(), arr.getHeat(), arr.getLane(), heats)));
        }
        Map<String, Object> ruleInjection = new LinkedHashMap<>();
        ruleInjection.put("hard", injected.hard());
        ruleInjection.put("medium", injected.medium());
        ruleInjection.put("soft", injected.soft());
        ruleInjection.put("veto", injected.veto());
        ruleInjection.put("hitCount", injected.fired().size());
        ruleInjection.put("fired", injected.fired().size() > 50
                ? new ArrayList<>(injected.fired().subList(0, 50)) : injected.fired());
        if (injected.hasError()) {
            ruleInjection.put("error", injected.error());
            allWarnings.add("规则注入异常（已忽略）：" + injected.error());
        }
        if (injected.veto() || injected.hard() > 0) {
            allWarnings.add("规则注入：命中 " + injected.fired().size() + " 条规则（hard=" + injected.hard()
                    + "，veto=" + injected.veto() + "），请据规则处理");
        }
        result.put("ruleInjection", ruleInjection);

        result.put("warnings", allWarnings);
        // 对抗式自检报告：本次编排是否满足全部硬约束、重排次数
        Map<String, Object> selfCheck = new LinkedHashMap<>();
        selfCheck.put("valid", hardViolations.isEmpty());
        selfCheck.put("violations", hardViolations);
        selfCheck.put("rearrangeCount", Math.max(0, rearrange - 1));
        selfCheck.put("maxRounds", adversarialRounds);
        selfCheck.put("algorithm", "adversarial");
        result.put("selfCheck", selfCheck);
        result.put("version", version);
        return result;
    }
}
