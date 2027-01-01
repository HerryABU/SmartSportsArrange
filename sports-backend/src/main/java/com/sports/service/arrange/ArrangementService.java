package com.sports.service.arrange;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.sports.common.util.Grades;
import com.sports.common.util.QualifyPolicy;
import com.sports.collab.ScheduleCollaborationService;
import com.sports.dto.arrange.ArrangementViewVo;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.arrange.ArrangementReservation;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventReferee;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.referee.Referee;
import com.sports.entity.registration.Registration;
import com.sports.entity.result.Result;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.schedule.core.math.ScheduleAnalysisMath;
import com.sports.repository.arrange.ArrangementReservationRepository;
import com.sports.repository.event.EventRefereeRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.referee.RefereeRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.schedule.exact.HungarianAssignment;
import com.sports.schedule.rule.grouping.SnakeGrouping;
import com.sports.schedule.rule.inject.RuleContext;
import com.sports.schedule.rule.inject.RuleInjectionService;
import com.sports.schedule.rule.inject.RuleOutcome;
import com.sports.schedule.rule.style.ArrangeStyle;
import com.sports.service.arrange.alloc.AllocationResult;
import com.sports.service.arrange.alloc.ArrangementAllocator;
import com.sports.service.arrange.alloc.AthleteKeys;
import com.sports.service.arrange.alloc.RuleInjectionScorer;
import com.sports.service.arrange.alloc.SeedRankCalculator;
import com.sports.schedule.support.ScheduleSupport;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.sports.common.util.ExportNaming;
import com.sports.schedule.opt.solver.ScheduleConstraintProvider;
import com.sports.service.export.WordOrderBookService;
import com.sports.service.system.SystemService;
import com.sports.service.protection.AdminTimeProtectionService;
import com.sports.entity.protection.AdminTimeProtection;
import com.sports.schedule.support.protection.ProtectionMath;
import com.sports.schedule.ai.advisor.LaneAdvisorService;

/**
 * 编排服务
 *
 * <p>核心能力：</p>
 * <ul>
 *   <li><b>径赛硬约束「同一组不能同班」</b>：预赛/决赛排组时按班级分散，
 *       组数 = max(按道次的组数, 最大单班人数)，保证同一组（排）绝不出现同班；</li>
 *   <li><b>每组同一个年级</b>：编排以 (项目 × 年级 × 性别) 为最小单位分别执行；</li>
 *   <li><b>预赛淘汰「立刻计算」</b>：needHeats 的田径项目先排预赛（round=preliminary），
 *       录入预赛成绩后调用 computeQualifiers 立即按成绩取前 N 名晋级并自动排出决赛。</li>
 * </ul>
 */
@Slf4j
@Service
@Transactional
public class ArrangementService {


    private final ArrangementRepository arrangementRepository;
    private final RegistrationRepository registrationRepository;
    private final EventRepository eventRepository;
    private final SystemService systemService;
    private final WordOrderBookService wordOrderBookService;
    private final ArrangementPoolService poolService;
    private final ArrangementRefereeService refereeService;
    private final ArrangementReservationService reservationService;
    private final ArrangementQualifierService qualifierService;

    public ArrangementService(ArrangementRepository arrangementRepository,
                              RegistrationRepository registrationRepository,
                              EventRepository eventRepository,
                              SystemService systemService,
                              WordOrderBookService wordOrderBookService,
                              ArrangementPoolService poolService,
                              ArrangementRefereeService refereeService,
                              ArrangementReservationService reservationService,
                              ArrangementQualifierService qualifierService) {
        this.arrangementRepository = arrangementRepository;
        this.registrationRepository = registrationRepository;
        this.eventRepository = eventRepository;
        this.systemService = systemService;
        this.wordOrderBookService = wordOrderBookService;
        this.poolService = poolService;
        this.refereeService = refereeService;
        this.reservationService = reservationService;
        this.qualifierService = qualifierService;
    }

    public static final String ROUND_PRELIM = "preliminary";
    public static final String ROUND_FINAL = "final";

    // ==================== Controller 适配方法 ====================

    /**
     * 执行编排。config: grade / gender / lanes / round(auto|preliminary|final) / ruleConfig
     * round 缺省 auto：已有预赛编排 → 只排晋级者进决赛；否则 → 直接决赛。
     */
    public Map<String, Object> executeArrangement(Long eventId, Map<String, Object> config) {
        String grade = (String) config.get("grade");
        String gender = (String) config.get("gender");
        int lanes = config.containsKey("lanes") ? ((Number) config.get("lanes")).intValue() : 8;

        @SuppressWarnings("unchecked")
        Map<String, Object> ruleConfig = (Map<String, Object>) config.get("ruleConfig");
        String round = config.containsKey("round") && config.get("round") != null
                ? String.valueOf(config.get("round")) : null;

        // 对抗重排轮数：前端编排表单可逐次覆盖；缺省用配置值，钳制到 [1, 50] 防止误配。
        int adversarialRounds = poolService.defaultAdversarialRounds();
        if (config.containsKey("adversarialRounds") && config.get("adversarialRounds") != null) {
            try {
                int r = ((Number) config.get("adversarialRounds")).intValue();
                adversarialRounds = Math.max(1, Math.min(50, r));
            } catch (Exception ignored) { }
        }

        long startTime = System.currentTimeMillis();
        Map<String, Object> result = arrange(eventId, grade, gender, lanes, ruleConfig, round, adversarialRounds);
        long elapsed = System.currentTimeMillis() - startTime;
        result.put("executionTimeMs", elapsed);
        return result;
    }

    /**
     * 按项目×年级×轮次重排道次（赛程编排页「再次排道」入口）。
     *
     * <p>与自动编排（autoArrangeFor）同口径：从已审核报名推导该年级实际出现的性别，逐性别组
     * 重排；道次数取项目自身并发口径（{@link #resolveLanes}）；人工锁定项（isManual）由
     * {@link #arrange} 内部保留并排除出自动编排池。round 传赛程行的轮次：
     * preliminary → 重排预赛（全体报名者）；final → 重排决赛（已有预赛则仅晋级者）；
     * null/auto → 已有预赛编排则只排晋级者进决赛，否则直接决赛。</p>
     *
     * @return genders 参与重排的性别组、arranged 成功组数、failed/fails 失败明细；
     *         全部失败时抛异常（部分失败视为成功并带明细返回，与批量编排语义一致）
     */
    public Map<String, Object> rearrangeByGrade(Long eventId, String grade, String round) {
        return rearrangeByGrade(eventId, grade, round, null);
    }

    /**
     * 同上，但显式指定分组款型。
     *
     * <p>{@code styleRule} 传 "ai" = 用模型输出的派遣优先级排道（AI 模式下一致，避免
     * 「一键 AI 编排」与「再次排道」两处口径不同：同一份报名重排两次，道次却不一样）。
     * 传 null/空/非法值 → 走既有口径（班级均衡）。</p>
     */
    public Map<String, Object> rearrangeByGrade(Long eventId, String grade, String round, String styleRule) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        String g = (grade == null || grade.isBlank()) ? null : grade.trim();
        Set<String> genders = new LinkedHashSet<>();
        for (Registration r : registrationRepository.findApprovedByEventId(eventId)) {
            Athlete a = r.getAthlete();
            if (a == null || a.getGender() == null || a.getGender().isBlank()) continue;
            if (g != null && !Grades.same(a.getGrade(), g)) continue;   // 年级匹配必须过 Grades 等价归一化
            genders.add(a.getGender());
        }
        String targetRound = (round == null || round.isBlank() || "auto".equals(round)) ? null : round.trim();
        int ok = 0;
        List<String> fails = new ArrayList<>();
        for (String gender : genders) {
            try {
                // AI 模式要的是「AI 派遣」款型；非法/空值由 resolveArrangeStyle 兜底为班级均衡
                Map<String, Object> rc = (styleRule == null || styleRule.isBlank())
                        ? null : Map.of("styleRule", styleRule.trim());
                arrange(eventId, g, gender, Math.max(1, ArrangementAllocator.resolveLanes(event)), rc, targetRound);
                ok++;
            } catch (Exception ex) {
                fails.add(gender + "：" + (ex.getMessage() == null ? ex.toString() : ex.getMessage()));
                log.warn("再次排道失败: eventId={}, grade={}, gender={}, round={}", eventId, g, gender, targetRound, ex);
            }
        }
        if (ok == 0 && !fails.isEmpty()) {
            throw new RuntimeException("重排道次全部失败: " + String.join("；", fails));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("eventId", eventId);
        out.put("grade", g);
        out.put("round", targetRound);
        out.put("genders", new ArrayList<>(genders));
        out.put("arranged", ok);
        out.put("failed", fails.size());
        out.put("fails", fails);
        log.info("再次排道完成: eventId={}, grade={}, round={}, genders={}, 成功 {} 组, 失败 {} 组",
                eventId, g, targetRound, genders, ok, fails.size());
        return out;
    }

    /** 预览编排（不保存） */
    public Map<String, Object> previewArrangement(Map<String, Object> config) {
        Long eventId = config.containsKey("eventId") ? ((Number) config.get("eventId")).longValue() : null;
        String grade = (String) config.get("grade");
        String gender = (String) config.get("gender");
        int lanes = config.containsKey("lanes") ? ((Number) config.get("lanes")).intValue() : 8;
        if (eventId == null) {
            throw new RuntimeException("预览需要指定 eventId");
        }
        return preview(eventId, grade, gender, lanes);
    }

    /** 查看编排结果 */
    public ArrangementViewVo viewArrangement(Long eventId) {
        return ArrangementViewVo.from(getArrangement(eventId));
    }

    /** 手动调整编排 */
    public Map<String, Object> manualAdjust(Long eventId, List<Map<String, Object>> adjustments) {
        List<Arrangement> arrangementList = new ArrayList<>();
        for (Map<String, Object> adj : adjustments) {
            Arrangement arr = new Arrangement();
            if (adj.containsKey("id") && adj.get("id") != null) {
                arr.setId(((Number) adj.get("id")).longValue());
            }
            if (adj.containsKey("athleteId") && adj.get("athleteId") != null) {
                Athlete athlete = new Athlete();
                athlete.setId(((Number) adj.get("athleteId")).longValue());
                arr.setAthlete(athlete);
            }
            if (adj.containsKey("heat") && adj.get("heat") != null) {
                arr.setHeat(((Number) adj.get("heat")).intValue());
            }
            if (adj.containsKey("lane") && adj.get("lane") != null) {
                arr.setLane(((Number) adj.get("lane")).intValue());
            }
            if (adj.containsKey("grade")) {
                arr.setGrade((String) adj.get("grade"));
            }
            if (adj.containsKey("gender")) {
                arr.setGender((String) adj.get("gender"));
            }
            if (adj.containsKey("round")) {
                arr.setRound((String) adj.get("round"));
            }
            arrangementList.add(arr);
        }
        return updateArrangement(eventId, arrangementList);
    }

    /**
     * U12/B18：锁定/解锁单条编排（锁定=人工项，自动重排跳过不覆盖）。
     */
    public Map<String, Object> setLock(Long arrangementId, boolean locked) {
        Arrangement arr = arrangementRepository.findById(arrangementId)
                .orElseThrow(() -> new RuntimeException("编排记录不存在: " + arrangementId));
        arr.setIsManual(locked);
        arr.setUpdatedAt(LocalDateTime.now());
        arrangementRepository.save(arr);
        return Map.of("id", arrangementId, "locked", locked);
    }

    /** 批量编排 */
    public Map<String, Object> batchArrange(List<Long> eventIds) {
        List<Map<String, Object>> results = new ArrayList<>();
        int success = 0, failed = 0;

        for (Long eventId : eventIds) {
            try {
                Event event = eventRepository.findById(eventId)
                        .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

                List<Registration> regs = registrationRepository.findApprovedByEventId(eventId);
                Set<String> gradeGenderPairs = new HashSet<>();
                for (Registration r : regs) {
                    Athlete a = r.getAthlete();
                    if (a.getGrade() != null && a.getGender() != null) {
                        gradeGenderPairs.add(a.getGrade() + "|" + a.getGender());
                    }
                }

                for (String pair : gradeGenderPairs) {
                    String[] parts = pair.split("\\|");
                    String grade = parts[0];
                    String gender = parts[1];
                    int lanes = Math.max(1, ArrangementAllocator.resolveLanes(event));
                    try {
                        arrange(eventId, grade, gender, lanes, null, null);
                        success++;
                    } catch (Exception e) {
                        log.warn("批量编排失败: eventId={}, grade={}, gender={}: {}",
                                eventId, grade, gender, e.getMessage());
                        failed++;
                    }
                }
            } catch (Exception e) {
                log.error("批量编排项目 {} 失败: {}", eventId, e.getMessage());
                failed++;
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", eventIds.size());
        result.put("success", success);
        result.put("failed", failed);
        return result;
    }

    /** 导出道次表 */
    public void exportLaneSheet(Long eventId, HttpServletResponse response) {
        exportArrangement(eventId, response);
    }

    // ==================== 预赛淘汰 ====================

    /**
     * 生成预赛编排（round=preliminary）：全体已报名者按「同组不同班 + 同年级同性别」分组。
     * 适用于 needHeats=true 且需要预赛淘汰的田径项目。
     */
    public Map<String, Object> generatePreliminary(Long eventId, String grade, String gender) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        int lanes = ArrangementAllocator.resolveLanes(event);
        Map<String, Object> result = arrange(eventId, grade, gender, lanes, null, ROUND_PRELIM);
        // 若开启「自动生成秩序册」：预赛编排完成后自动生成 Word 秩序册并落盘
        try {
            if (systemService.isOrderBookAutoGenerate()) {
                wordOrderBookService.generateToDisk();
                log.info("预赛编排后已自动生成秩序册(Word): eventId={}, grade={}", eventId, grade);
            }
        } catch (Exception ex) {
            // 自动生成失败不影响预赛编排主流程
            log.warn("预赛后自动生成秩序册失败（已忽略）: {}", ex.getMessage());
        }
        return result;
    }


    // ==================== 委托：预赛晋级（ArrangementQualifierService） ====================

    /** 录入预赛成绩（委托预赛晋级服务） */
    public Map<String, Object> savePrelimResults(Long eventId, String grade, String gender,
                                                 List<Map<String, Object>> items) {
        return qualifierService.savePrelimResults(eventId, grade, gender, items);
    }

    /** 兼容重载：不指定百分比折算基数（默认按「实际参与人数」）。 */
    public Map<String, Object> computeQualifiers(Long eventId, String grade, String gender, Integer advanceCount) {
        return qualifierService.computeQualifiers(eventId, grade, gender, advanceCount);
    }

    public Map<String, Object> computeQualifiers(Long eventId, String grade, String gender, Integer advanceCount,
                                                 String base) {
        return qualifierService.computeQualifiers(eventId, grade, gender, advanceCount, base);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> viewQualifiers(Long eventId, String grade, String gender) {
        return qualifierService.viewQualifiers(eventId, grade, gender);
    }

    @Transactional
    public int restoreFinalScheduleRows() {
        return qualifierService.restoreFinalScheduleRows();
    }

    public Map<String, Object> rebuildAllFinals() {
        return qualifierService.rebuildAllFinals();
    }

    // ==================== 核心编排算法 ====================

    /** 历史兼容入口：自动判断赛次 */
    public Map<String, Object> arrange(Long eventId, String grade, String gender,
                                        int lanes, Map<String, Object> ruleConfig) {
        return arrange(eventId, grade, gender, lanes, ruleConfig, null);
    }

    /**
     * 编排入口。
     *
     * @param round null/auto → 该项目已有预赛编排则只排晋级者进决赛，否则直接决赛；
     *              preliminary → 排预赛（全体报名者）；final → 排决赛（仅晋级者或全体）。
     */
    /**
     * 执行编排（默认对抗轮数，来自配置 application.yml sports.schedule.adversarial-max-rounds）。
     */
    public Map<String, Object> arrange(Long eventId, String grade, String gender,
                                        int lanes, Map<String, Object> ruleConfig, String round) {
        return arrange(eventId, grade, gender, lanes, ruleConfig, round, poolService.defaultAdversarialRounds());
    }

    /**
     * 执行编排（指定对抗重排轮数）。
     * round 缺省 auto：已有预赛编排 → 只排晋级者进决赛；否则 → 直接决赛。
     */
    public Map<String, Object> arrange(Long eventId, String grade, String gender,
                                        int lanes, Map<String, Object> ruleConfig, String round,
                                        int adversarialRounds) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

        // 防御：lanes<=0（如批量编排传入田赛导入的 defaultLanes=0）时，回退到项目自身并发口径，
        // 避免落入「每人独占一组」（形同未编排）或除零；田赛据此按工位数分组，径赛按道次数。
        if (lanes <= 0) lanes = Math.max(1, ArrangementAllocator.resolveLanes(event));

        List<Registration> registrations = registrationRepository
                .findApprovedByEventGradeGender(eventId, grade, Grades.shortName(grade), gender);
        if (registrations.isEmpty()) {
            // 该项目该性别组暂无已审核报名：这是正常的业务条件（不代表系统错误），
            // 返回友好的「跳过」结果而非抛异常——避免单接口 500，也避免被上层 @Transactional
            // 标记为 rollback-only 后提交时抛 UnexpectedRollbackException 把整张赛程回滚。
            log.info("编排跳过：eventId={}, grade={}, gender={} 暂无已审核报名", eventId, grade, gender);
            Map<String, Object> skipped = new LinkedHashMap<>();
            skipped.put("eventId", eventId);
            skipped.put("grade", grade);
            skipped.put("gender", gender);
            skipped.put("arranged", 0);
            skipped.put("skipped", true);
            skipped.put("message", "该项目「" + grade + "·" + gender + "」暂无已审核报名，已跳过");
            return skipped;
        }
        List<Athlete> athletes = registrations.stream()
                .map(Registration::getAthlete)
                .collect(Collectors.toList());

        boolean hasPrelim = arrangementRepository.countPreliminaryByEventId(eventId) > 0;

        String targetRound;
        List<Athlete> pool = athletes;
        List<Arrangement> qualifierRefs = null;
        if (ROUND_PRELIM.equals(round)) {
            targetRound = ROUND_PRELIM;
        } else if (ROUND_FINAL.equals(round)) {
            targetRound = ROUND_FINAL;
            // 明确指定决赛：若已有预赛则只用晋级者
            if (hasPrelim) {
                List<Arrangement> qualified = arrangementRepository
                        .findByEventRoundGradeGender(eventId, ROUND_PRELIM, grade, gender).stream()
                        .filter(a -> Boolean.TRUE.equals(a.getQualified()))
                        .collect(Collectors.toList());
                if (!qualified.isEmpty()) {
                    pool = qualified.stream().map(Arrangement::getAthlete).collect(Collectors.toList());
                    qualifierRefs = qualified;
                }
            }
        } else {
            // auto：已有预赛 → 直接进入决赛编排（仅晋级者）；否则当作直接决赛
            targetRound = ROUND_FINAL;
            if (hasPrelim) {
                List<Arrangement> qualified = arrangementRepository
                        .findByEventRoundGradeGender(eventId, ROUND_PRELIM, grade, gender).stream()
                        .filter(a -> Boolean.TRUE.equals(a.getQualified()))
                        .collect(Collectors.toList());
                if (!qualified.isEmpty()) {
                    pool = qualified.stream().map(Arrangement::getAthlete).collect(Collectors.toList());
                    qualifierRefs = qualified;
                }
            }
        }

        // U12/B18：保留人工锁定项（isManual=true）。自动重排不覆盖锁定项，并把其运动员排除出自动编排池。
        List<Arrangement> locked = arrangementRepository
                .findManualByEventRoundGradeGender(eventId, targetRound, grade, gender);
        if (!locked.isEmpty()) {
            Set<Long> lockedAthleteIds = locked.stream()
                    .map(a -> a.getAthlete() != null ? a.getAthlete().getId() : null)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            pool = pool.stream().filter(a -> !lockedAthleteIds.contains(a.getId())).collect(Collectors.toList());
            log.info("自动编排跳过人工锁定项: eventId={}, round={}, 锁定{}条", eventId, targetRound, locked.size());
        }

        // 重新编排该切片前，仅清除「非锁定」的旧编排，避免版本堆积造成重复（保留人工项）
        arrangementRepository.deleteNonManualByEventRoundGradeGender(eventId, targetRound, grade, gender);

        // U12/B18：把人工锁定项作为「已占位」传入，自动编排必须在锁定项之外找位置
        return poolService.arrangePool(event, pool, grade, gender, lanes, ruleConfig, targetRound, qualifierRefs, locked, adversarialRounds);
    }

    /**
     * 预览编排（不保存）
     */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(Long eventId, String grade, String gender, int lanes) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

        // 防御：lanes<=0 时回退到项目并发口径（田赛按工位数分组），与正式编排保持一致。
        if (lanes <= 0) lanes = Math.max(1, ArrangementAllocator.resolveLanes(event));

        List<Registration> registrations = registrationRepository
                .findApprovedByEventGradeGender(eventId, grade, Grades.shortName(grade), gender);
        if (registrations.isEmpty()) {
            // 该项目该性别组暂无已审核报名：这是正常的业务条件（不代表系统错误），
            // 返回友好的「跳过」结果而非抛异常——避免单接口 500，也避免被上层 @Transactional
            // 标记为 rollback-only 后提交时抛 UnexpectedRollbackException 把整张赛程回滚。
            log.info("编排跳过：eventId={}, grade={}, gender={} 暂无已审核报名", eventId, grade, gender);
            Map<String, Object> skipped = new LinkedHashMap<>();
            skipped.put("eventId", eventId);
            skipped.put("grade", grade);
            skipped.put("gender", gender);
            skipped.put("arranged", 0);
            skipped.put("skipped", true);
            skipped.put("message", "该项目「" + grade + "·" + gender + "」暂无已审核报名，已跳过");
            return skipped;
        }

        List<Athlete> athletes = registrations.stream()
                .map(Registration::getAthlete)
                .collect(Collectors.toList());

        AllocationResult placement = poolService.allocatePreview(event, athletes, lanes);

        List<Map<String, Object>> heatDetails = new ArrayList<>();
        for (int h = 0; h < placement.heats(); h++) {
            List<Map<String, Object>> lanesInHeat = new ArrayList<>();
            List<Arrangement> sortedInHeat = placement.heatsMatrix().get(h).stream()
                    .sorted(Comparator.comparing(Arrangement::getLane, Comparator.nullsLast(Integer::compareTo)))
                    .collect(Collectors.toList());
            for (Arrangement a : sortedInHeat) {
                Athlete ath = a.getAthlete();
                Map<String, Object> laneInfo = new LinkedHashMap<>();
                laneInfo.put("lane", a.getLane());
                laneInfo.put("athleteId", ath.getId());
                laneInfo.put("athleteName", ath.getName());
                laneInfo.put("number", ath.getNumber());
                laneInfo.put("className", ath.getClassInfo() != null
                        ? ath.getClassInfo().getName() : "未知");
                lanesInHeat.add(laneInfo);
            }
            heatDetails.add(laneBrief(h + 1, grade, lanesInHeat));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", eventId);
        result.put("eventName", event.getName());
        result.put("grade", grade);
        result.put("gender", gender);
        result.put("heats", heatDetails);
        result.put("warnings", placement.warnings());
        result.put("statistics", Map.of(
                "totalAthletes", athletes.size(),
                "totalHeats", placement.heats(),
                "lanes", lanes));
        return result;
    }

    /**
     * 获取已编排结果（按赛次聚合；返回 rounds 供前端按预赛/决赛查看）
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getArrangement(Long eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

        List<Arrangement> arrangements = arrangementRepository.findByEventId(eventId);
        if (arrangements.isEmpty()) {
            return Map.of("eventId", eventId, "eventName", event.getName(),
                    "heats", List.of(), "statistics", Map.of("totalAthletes", 0, "totalHeats", 0),
                    "rounds", List.of());
        }

        // 裁判分配查找表（按 年级|赛次|组次 聚合，跨性别取并集）—— 供分组视图挂载
        Map<String, List<Long>> heatRefIds = refereeService.allHeatRefereeIds(eventId);
        Map<Long, Referee> refMap = refereeService.refereeMap();

        // 按赛次分组（历史 NULL 行视为 final）
        Map<String, List<Arrangement>> byRound = arrangements.stream()
                .collect(Collectors.groupingBy(a ->
                        a.getRound() == null || a.getRound().isBlank() ? ROUND_FINAL : a.getRound(),
                        LinkedHashMap::new, Collectors.toList()));

        List<Map<String, Object>> rounds = new ArrayList<>();

        for (Map.Entry<String, List<Arrangement>> entry : byRound.entrySet()) {
            // Bug2/3 修复：分组键 = 赛次 → 年级 → 组次。编排数据本身按 年级×性别 独立生成，
            // 各年级的组号各自从 1 开始，若只按 heat 合并会导致跨年级同组同道混排。
            Map<String, List<Arrangement>> byGrade = entry.getValue().stream()
                    .sorted(Comparator.comparing(Arrangement::getHeat).thenComparing(Arrangement::getLane))
                    .collect(Collectors.groupingBy(
                            a -> a.getGrade() == null || a.getGrade().isBlank() ? "不分年级" : a.getGrade(),
                            LinkedHashMap::new, Collectors.toList()));

            List<Map<String, Object>> heatDetails = new ArrayList<>();
            int total = 0;
            for (Map.Entry<String, List<Arrangement>> gentry : byGrade.entrySet()) {
                Map<Integer, List<Arrangement>> byHeat = gentry.getValue().stream()
                        .collect(Collectors.groupingBy(Arrangement::getHeat, TreeMap::new, Collectors.toList()));
                for (Map.Entry<Integer, List<Arrangement>> he : byHeat.entrySet()) {
                    List<Map<String, Object>> lanesInHeat = new ArrayList<>();
                    for (Arrangement arr : he.getValue()) {
                        lanesInHeat.add(laneInfo(arr));
                        total++;
                    }
                    Map<String, Object> heatInfo = laneBrief(he.getKey(), gentry.getKey(), lanesInHeat);
                    refereeService.attachReferees(heatInfo,
                            heatRefIds.getOrDefault(refereeService.refKey(gentry.getKey(), entry.getKey(), he.getKey()), List.of()),
                            refMap);
                    heatDetails.add(heatInfo);
                }
            }
            // 合并「预留模拟空位」（项目级编排）：把预留道次与时间挂到组次视图上
            reservationService.attachReservationsToHeats(heatDetails, eventId, entry.getKey());

            Integer version = entry.getValue().stream()
                    .map(Arrangement::getVersion)
                    .filter(Objects::nonNull)
                    .max(Integer::compareTo)
                    .orElse(1);

            Map<String, Object> roundResult = new LinkedHashMap<>();
            roundResult.put("round", entry.getKey());
            roundResult.put("heats", heatDetails);
            roundResult.put("version", version);
            roundResult.put("statistics", Map.of("totalAthletes", total, "totalHeats", heatDetails.size()));
            rounds.add(roundResult);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", eventId);
        result.put("eventName", event.getName());
        result.put("rounds", rounds);
        // 顶层 heats 用于「成绩录入」等按组次落成绩的场景：
        //   单赛次 → 平铺该赛次；多赛次（预赛+决赛）→ 平铺决赛赛次（成绩表只录决赛成绩），
        //   尚无决赛而只有预赛时退化为最后一个赛次（由编排页走预赛成绩流）。
        Map<String, Object> topRound = null;
        if (rounds.size() == 1) {
            topRound = rounds.get(0);
        } else {
            topRound = rounds.stream()
                    .filter(r -> ROUND_FINAL.equals(r.get("round")))
                    .findFirst()
                    .orElse(rounds.get(rounds.size() - 1));
        }
        if (topRound != null) {
            result.put("heats", topRound.get("heats"));
            result.put("version", topRound.get("version"));
            result.put("statistics", topRound.get("statistics"));
            result.put("activeRound", topRound.get("round"));
        } else {
            result.put("heats", List.of());
            result.put("statistics", Map.of("totalAthletes", 0, "totalHeats", 0));
            result.put("activeRound", null);
        }
        return result;
    }

    /**
     * 手动调整编排（替换指定赛次全部）
     */
    public Map<String, Object> updateArrangement(Long eventId, List<Arrangement> arrangements) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

        String round = arrangements.stream()
                .map(Arrangement::getRound)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(ROUND_FINAL);

        // 先清掉该赛次旧编排（手动保存 = 全量替换）
        arrangementRepository.deleteByEventIdAndRound(eventId, round);

        List<Arrangement> saved = new ArrayList<>();
        for (Arrangement arr : arrangements) {
            arr.setEvent(event);
            arr.setRound(round);
            arr.setIsManual(true);
            arr.setCreatedAt(LocalDateTime.now());
            arr.setUpdatedAt(LocalDateTime.now());
            saved.add(arrangementRepository.save(arr));
        }

        log.info("手动调整编排完成: eventId={}, round={}, 共{}条", eventId, round, saved.size());

        return Map.of("eventId", eventId, "count", saved.size(), "round", round);
    }

    /**
     * 清空编排（全部赛次）
     */
    public void clearArrangement(Long eventId) {
        arrangementRepository.deleteByEventId(eventId);
        refereeService.clearEventReferees(eventId);
        reservationService.deleteByEventId(eventId);
        log.info("清空编排(含裁判分配/预留空位): eventId={}", eventId);
    }

    /**
     * 回滚到上一版本（删除当前赛次全部编排 = 重置该赛次）
     */
    public Map<String, Object> rollback(Long eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

        List<Arrangement> all = arrangementRepository.findByEventId(eventId);
        if (all.isEmpty()) {
            throw new RuntimeException("没有可回滚的编排");
        }

        // 删除最新版本，保留更早版本（兼容旧行为）
        Integer maxVersion = arrangementRepository.findMaxVersionByEventId(eventId);
        if (maxVersion == null) {
            throw new RuntimeException("没有可回滚的版本");
        }
        arrangementRepository.deleteByEventIdAndVersion(eventId, maxVersion);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", eventId);
        result.put("rolledBackFrom", maxVersion);
        List<Arrangement> remaining = arrangementRepository.findByEventId(eventId);
        result.put("remaining", remaining.stream()
                .map(Arrangement::getVersion).distinct().count());
        return result;
    }

    /**
     * 导出编排到Excel（按赛次导出，默认 final）
     */
    /**
     * 全量编排导出（含预赛与决赛），作为程序化消费（arrange_result.json）与
     * 秩序册/赛程表/道次表的统一数据源。
     *
     * <p>二次编排（computeQualifiers）后调用本方法即可得到<b>含决赛</b>的完整编排 JSON，
     * 解决 B01/U01/B17：以往快照只捕获第一次编排（预赛），导致决赛缺失、各出口不一致。</p>
     */
    @Transactional(readOnly = true)
    public Map<String, Object> exportAllArrangement() {
        List<Event> events = eventRepository.findAll();
        events.sort(Comparator.comparing(Event::getId));
        List<Map<String, Object>> items = new ArrayList<>();
        int finalRoundCount = 0;
        for (Event e : events) {
            Map<String, Object> one = getArrangement(e.getId());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("eventId", e.getId());
            entry.put("eventName", e.getName());
            entry.put("track", e.getTrack());
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rounds = (List<Map<String, Object>>) one.get("rounds");
            entry.put("rounds", rounds != null ? rounds : List.of());
            entry.put("statistics", one.get("statistics"));
            items.add(entry);
            if (rounds != null) {
                for (Map<String, Object> r : rounds) {
                    if (ROUND_FINAL.equals(r.get("round"))) finalRoundCount++;
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", LocalDateTime.now().toString());
        result.put("eventCount", items.size());
        result.put("finalRoundCount", finalRoundCount);
        result.put("events", items);
        return result;
    }

    public void exportArrangement(Long eventId, HttpServletResponse response) {
        List<Arrangement> arrangements = arrangementRepository.findByEventId(eventId);
        Event event = eventRepository.findById(eventId).orElse(null);
        String eventName = event != null ? event.getName() : "未知项目";

        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        // U11/B13：编排表文件名带「阶段 + 版本 + 生成时间」（含决赛=二次编排后）
        boolean afterSecond = arrangements.stream().anyMatch(a -> ROUND_FINAL.equals(a.getRound()));
        String fileName = eventName + "_编排表_" + com.sports.common.util.ExportNaming.stage(afterSecond)
                + "_v" + com.sports.common.util.ExportNaming.appVersion()
                + "_" + com.sports.common.util.ExportNaming.stamp() + ".xlsx";
        response.setHeader("Content-Disposition",
                "attachment;filename=" + java.net.URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
                + ";filename*=UTF-8''" + java.net.URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20"));

        try (OutputStream out = response.getOutputStream()) {
            java.util.List<java.util.List<String>> rows = new java.util.ArrayList<>();
            boolean isField = event != null && Boolean.FALSE.equals(event.getTrack());
            // Bug2/3 修复：加「年级」列并按 赛次→年级→组次→道次 排序（各年级组号独立，杜绝混排）
            // Bug4 修复：田赛输出「出场顺序」连续序号，不再出现 组号+道次

            // 裁判分配查找表：key=年级|性别|赛次|组次 → 裁判姓名串（道次表挂载用）
            Map<String, String> refNamesByHeat = refereeService.refereeNamesByHeat(eventId);

            rows.add(isField
                    ? java.util.List.of("赛次", "年级", "出场顺序", "运动员", "号码簿", "班级", "预赛成绩", "晋级", "裁判")
                    : java.util.List.of("赛次", "年级", "组号", "道次", "运动员", "号码簿", "班级", "预赛成绩", "晋级", "裁判"));
            List<Arrangement> sorted = arrangements.stream()
                    .sorted(Comparator
                            .comparingInt((Arrangement a) ->
                                    ROUND_PRELIM.equals(a.getRound() == null || a.getRound().isBlank() ? ROUND_FINAL : a.getRound()) ? 0 : 1)
                            .thenComparing(a -> a.getGrade() == null ? "" : a.getGrade())
                            .thenComparing(a -> a.getHeat() == null ? 0 : a.getHeat())
                            .thenComparing(a -> a.getLane() == null ? 0 : a.getLane()))
                    .collect(Collectors.toList());
            // 历史数据（position 为 null）的田赛回退连续序号；新数据一律用落库 position
            int fieldSeq = 0;
            for (Arrangement a : sorted) {
                Athlete ath = a.getAthlete();
                String round = roundLabel(a.getRound());
                String grade = a.getGrade() == null ? "" : a.getGrade();
                String gender = a.getGender() == null ? "" : a.getGender();
                String refKey = grade + "|" + gender + "|" + a.getRound() + "|" + a.getHeat();
                String refNames = refNamesByHeat.getOrDefault(refKey, "");
                if (isField) {
                    // 优先用落库 position（编排时已写入 h+1）；历史数据 position 为 null 时回退到连续序号
                    rows.add(java.util.List.of(
                            round,
                            grade,
                            String.valueOf(a.getPosition() != null ? a.getPosition() : (++fieldSeq)),
                            ath.getName(),
                            ath.getNumber() != null ? ath.getNumber() : "",
                            ath.getClassInfo() != null ? ath.getClassInfo().getName() : "",
                            a.getPrelimTime() != null ? a.getPrelimTime() : "",
                            Boolean.TRUE.equals(a.getQualified()) ? "✓" : "",
                            refNames));
                } else {
                    rows.add(java.util.List.of(
                            round,
                            grade,
                            String.valueOf(a.getHeat()),
                            String.valueOf(a.getLane()),
                            ath.getName(),
                            ath.getNumber() != null ? ath.getNumber() : "",
                            ath.getClassInfo() != null ? ath.getClassInfo().getName() : "",
                            a.getPrelimTime() != null ? a.getPrelimTime() : "",
                            Boolean.TRUE.equals(a.getQualified()) ? "✓" : "",
                            refNames));
                }
            }
            java.util.List<java.util.List<String>> headCols = rows.get(0).stream()
                    .map(java.util.List::of).collect(java.util.stream.Collectors.toList());
            com.alibaba.excel.EasyExcel.write(out).head(headCols)
                .sheet(eventName).doWrite(rows.subList(1, rows.size()));
        } catch (IOException e) {
            log.error("导出道次表失败: eventId={}", eventId, e);
            throw new RuntimeException("导出失败: " + e.getMessage());
        }
    }

    private Map<String, Object> laneInfo(Arrangement arr) {
        return ArrangementViews.laneInfo(arr);
    }

    private Map<String, Object> laneBrief(int heat, String grade, List<Map<String, Object>> lanesInHeat) {
        return ArrangementViews.laneBrief(heat, grade, lanesInHeat);
    }

    // ==================== 委托：裁判分配与工作安排（ArrangementRefereeService） ====================

    @Transactional(readOnly = true)
    public Map<String, Object> getRefereeAssignments(Long eventId) {
        return refereeService.getRefereeAssignments(eventId);
    }

    public Map<String, Object> updateHeatReferees(Long eventId, String grade, String gender,
                                                  String round, int heat, List<Long> refereeIds) {
        return refereeService.updateHeatReferees(eventId, grade, gender, round, heat, refereeIds);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRefereeBoard() {
        return refereeService.getRefereeBoard();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRefereeBoardForUser(Long userId) {
        return refereeService.getRefereeBoardForUser(userId);
    }

    // ==================== 委托：预留模拟空位（ArrangementReservationService） ====================

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listReservations(Long eventId) {
        return reservationService.listReservations(eventId);
    }

    public Map<String, Object> addReservation(Long eventId, Map<String, Object> body) {
        return reservationService.addReservation(eventId, body);
    }

    public void deleteReservation(Long id) {
        reservationService.deleteReservation(id);
    }

    public Map<String, Object> reserveSlots(Long eventId, Map<String, Object> body) {
        return reservationService.reserveSlots(eventId, body);
    }

    /**
     * 独立自检（落库态）：重新读取已保存的编排，逐一核对硬约束，返回结构化报告。
     * 与 allocate 内的 validatePlacement 互为「生成方 vs 校验方」的对抗关系——
     * 编排引擎只负责生成，本方法作为不信任生成结果的独立校验者，发现错误即意味着需要重排。
     *
     * <p>校验项：① 同一组不能同班（锁定项豁免）；② 道次唯一且不越界；
     * ③ 同一赛次（round+年级+性别）下同一运动员不得跨组重复出现。</p>
     */
    @Transactional(readOnly = true)
    public Map<String, Object> verifyArrangement(Long eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        List<Arrangement> all = arrangementRepository.findByEventId(eventId);
        if (all.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("eventId", eventId);
            empty.put("eventName", event.getName());
            empty.put("valid", true);
            empty.put("violations", List.of());
            empty.put("violationCount", 0);
            empty.put("checkedHeats", 0);
            empty.put("generatedAt", LocalDateTime.now().toString());
            return empty;
        }

        List<Map<String, Object>> violations = new ArrayList<>();

        // ① + ② 按 round|年级|性别|组次 分组校验
        Map<String, List<Arrangement>> byHeat = all.stream()
                .collect(Collectors.groupingBy(a ->
                                (a.getRound() == null || a.getRound().isBlank() ? ROUND_FINAL : a.getRound())
                                        + "|" + (a.getGrade() == null ? "" : a.getGrade())
                                        + "|" + (a.getGender() == null ? "" : a.getGender())
                                        + "|" + a.getHeat(),
                        LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<String, List<Arrangement>> e : byHeat.entrySet()) {
            String[] parts = e.getKey().split("\\|");
            String round = parts[0], grade = parts[1], gender = parts[2];
            int heat = e.getValue().isEmpty() ? 0 : e.getValue().get(0).getHeat();
            Set<Long> classes = new HashSet<>();
            Set<Integer> usedLanes = new HashSet<>();
            for (Arrangement a : e.getValue()) {
                Integer lane = a.getLane();
                if (lane != null && !usedLanes.add(lane)) {
                    violations.add(Map.of("type", "LANE_DUPLICATE",
                            "message", String.format("%s %s %s 第%d组道次%d重复占用",
                                    roundLabel(round), grade, genderLabel(gender), heat, lane)));
                }
                if (a.getId() != null && Boolean.TRUE.equals(a.getIsManual())) continue; // 锁定项豁免同班
                Long cid = AthleteKeys.classIdOf(a.getAthlete());
                if (!classes.add(cid)) {
                    violations.add(Map.of("type", "SAME_CLASS_IN_HEAT",
                            "message", String.format("%s %s %s 第%d组出现同班重复（班级ID=%d），违反「同一组不能同班」",
                                    roundLabel(round), grade, genderLabel(gender), heat, cid)));
                }
            }
        }

        // ③ 同一赛次下运动员跨组重复
        Map<String, Set<Long>> seen = new HashMap<>();
        for (Arrangement a : all) {
            if (a.getAthlete() == null) continue;
            String key = (a.getRound() == null || a.getRound().isBlank() ? ROUND_FINAL : a.getRound())
                    + "|" + (a.getGrade() == null ? "" : a.getGrade())
                    + "|" + (a.getGender() == null ? "" : a.getGender());
            Set<Long> ids = seen.computeIfAbsent(key, k -> new HashSet<>());
            if (!ids.add(a.getAthlete().getId())) {
                violations.add(Map.of("type", "ATHLETE_DUPLICATE_ACROSS_HEATS",
                        "message", String.format("%s %s %s 下运动员「%s」在同一赛次跨组重复出现",
                                roundLabel(a.getRound()), a.getGrade(), genderLabel(a.getGender()),
                                a.getAthlete().getName())));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", eventId);
        result.put("eventName", event.getName());
        result.put("valid", violations.isEmpty());
        result.put("violations", violations);
        result.put("violationCount", violations.size());
        result.put("checkedHeats", byHeat.size());
        result.put("generatedAt", LocalDateTime.now().toString());
        return result;
    }

    // ==================== 显示标签 ====================

    public static String roundLabel(String round) {
        return ROUND_PRELIM.equals(round) ? "预赛" : "决赛";
    }

    public static String genderLabel(String gender) {
        if ("F".equals(gender)) return "女子";
        if ("M".equals(gender)) return "男子";
        return gender == null || gender.isBlank() ? "" : gender;
    }

}
