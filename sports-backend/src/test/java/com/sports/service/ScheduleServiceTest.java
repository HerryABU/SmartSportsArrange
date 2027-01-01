package com.sports.service;

import com.sports.collab.ScheduleCollaborationService;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.registration.Registration;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.venue.VenueRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.schedule.opt.solver.ScheduleOptimizer;
import com.sports.schedule.opt.ga.GeneticAlgorithm;
import com.sports.schedule.opt.lns.LnsImprover;
import com.sports.schedule.verify.ScheduleVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.sports.entity.result.Result;
import com.sports.service.arrange.ArrangementService;
import com.sports.service.arrange.ConflictService;
import com.sports.service.schedule.orchestra.ScheduleService;
import com.sports.service.system.SystemService;
import com.sports.service.protection.AdminTimeProtectionService;

/**
 * 赛程编排测试（并发位模型）。
 *
 * <p>覆盖：田赛项目内并发折算轮次、并发位数并行/串行、自定义项目顺序、田赛分组同批并行。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ScheduleServiceTest {

    @Mock private EventScheduleRepository scheduleRepository;
    @Mock private EventRepository eventRepository;
    @Mock private RegistrationRepository registrationRepository;
    @Mock private ArrangementRepository arrangementRepository;
    @Mock private ArrangementService arrangementService;
    @Mock private SystemService systemService;
    @Mock private VenueRepository venueRepository;
    @Mock private ConflictService conflictService;
    /** 一键清空的连带清理对象：道次编排要连裁判分配与预留空位一起清，缺 @Mock 会注入 null */
    @Mock private com.sports.repository.event.EventRefereeRepository eventRefereeRepository;
    @Mock private com.sports.repository.arrange.ArrangementReservationRepository arrangementReservationRepository;
    /**
     * 约束求解器 mock：本测试类验证的是**贪心兜底路径**（求解器返回空 → 完整走原有贪心），
     * 因此这里保持默认 stub（Optional 返回空）即可，不引入真实求解耗时。
     */
    @Mock private ScheduleOptimizer scheduleOptimizer;

    /**
     * 校验器 mock：本类验证的是<b>编排主流程</b>，校验逻辑本身由 ScheduleVerifierTest 独立覆盖
     * （那边有对抗性扫描用例）。这里给一个「无违规」的桩即可。
     */
    @Mock private ScheduleVerifier scheduleVerifier;

    /** LNS 精修的桩：本测试类验证编排主流程与降级路径，精修逻辑由 LnsImprover 自己的测试覆盖 */
    @Mock private LnsImprover lnsImprover;

    /** 遗传算法的桩：GA 逻辑由 GeneticAlgorithmTest 独立覆盖，这里只保证注入不空 */
    @Mock private GeneticAlgorithm geneticAlgorithm;

    /** 协作中心的桩：本测试验证编排主流程，实时协作逻辑由 ScheduleCollaborationServiceTest 覆盖 */
    @Mock private ScheduleCollaborationService collaborationService;
    @Mock private AdminTimeProtectionService protectionService;
    /** 组次错开消解：新依赖，缺 @Mock 会注入 null */
    @Mock private com.sports.service.arrange.HeatStaggerService heatStaggerService;

    /** 届隔离与批量报名查询：查询/编排链路都要用（缺 @Mock 会注入 null；批量查询未 stub 会拿到空报名） */
    @Mock private com.sports.service.meet.MeetScopeService meetScopeService;

    @InjectMocks private ScheduleService scheduleService;

    /** 捕获落库的赛程行，供断言与 buildResult 查询 */
    private final List<EventSchedule> saved = new ArrayList<>();

    @BeforeEach
    void setUp() {
        saved.clear();
        when(scheduleRepository.save(any(EventSchedule.class))).thenAnswer(inv -> {
            EventSchedule s = inv.getArgument(0);
            saved.add(s);
            return s;
        });
        // 建模真实仓库语义：deleteAllSchedules 清空已落库行（多策略重试每趟都会先清再排）
        doAnswer(inv -> {
            saved.clear();
            return null;
        }).when(scheduleRepository).deleteAllSchedules();
        when(scheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc())
                .thenAnswer(inv -> new ArrayList<>(saved));
        // 无届上下文：buildResultMap 按 currentMeetId 是否为 null 分流查询分支
        when(meetScopeService.currentMeetId()).thenReturn(null);
        // estimateDurations 用批量查询预取报名，并按 r.getEvent().getId() 分组——
        // 因此夹具的 Registration 必须携带 event，批量桩聚合转发到逐项目 stub（regs/regsShared 共用）。
        when(registrationRepository.findApprovedByEventIds(any()))
                .thenAnswer(inv -> {
                    Collection<Long> ids = inv.getArgument(0);
                    List<Registration> out = new ArrayList<>();
                    for (Long id : ids) {
                        out.addAll(registrationRepository.findApprovedByEventId(id));
                    }
                    return out;
                });
        when(scheduleVerifier.verify(any(), any(), anyInt()))
                .thenReturn(new ScheduleVerifier.Result(true, 0, 0, List.of(), List.of(), null, null));
        // 兼项冲突事后计数（autoSchedule 的 Phase-2 精修会调用）：本类验证贪心兜底主流程，
        // 冲突消解的真实口径由 ConflictMathTest 独立覆盖，这里给「零冲突」桩让精修直接跳过。
        when(conflictService.countConflicts()).thenReturn(new int[]{0, 0});
    }

    // ==================== 夹具 ====================

    /** 一天、一个长时段（08:00-18:00），便于观察并行/串行差异 */
    private Map<String, Object> cfg(int trackSlots, int fieldSlots) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("startDate", "2026-09-20");
        c.put("days", 1);
        c.put("gradeOrder", List.of("高一年级"));
        c.put("venues", List.of("田径场", "田赛A区", "田赛B区"));
        c.put("trackSlots", trackSlots);
        c.put("fieldSlots", fieldSlots);
        c.put("defaultDurationMinutes", 600);   // 不封顶，便于断言真实估算值
        c.put("defaultIntervalMinutes", 0);
        c.put("heatMinutes", 6);
        c.put("fieldPerAthleteMinutes", 3);
        c.put("eventOrder", new ArrayList<Long>());
        c.put("fieldGroups", new ArrayList<Map<String, Object>>());
        c.put("dayConfigs", List.of(Map.of("day", 1, "date", "2026-09-20", "slots",
                List.of(Map.of("key", "AM", "name", "上午", "start", "08:00", "end", "18:00")))));
        return c;
    }

    private Event track(Long id, String name) {
        return Event.builder().id(id).name(name).code("T" + id)
                .track(true).laneCount(8).category("径赛").genderLimit("男子组")
                .gradeGroup("高一年级").isEnabled(true).sortOrder(id.intValue()).build();
    }

    private Event field(Long id, String name, int concurrency) {
        // 现行口径：每组人数由 maxPerHeat 主导（concurrencyOf 优先读它）。
        // 田赛夹具把「每组人数」对齐为 concurrency，保持「N 人 / 并发 c = ceil(N/c) 轮」的旧断言语义。
        return Event.builder().id(id).name(name).code("F" + id)
                .track(false).laneCount(0).concurrency(concurrency).maxPerHeat(concurrency).category("田赛")
                .genderLimit("男子组").gradeGroup("高一年级").isEnabled(true)
                .sortOrder(id.intValue()).build();
    }

    private void events(Event... list) {
        when(eventRepository.findByIsEnabledTrueOrderBySortOrderAsc()).thenReturn(List.of(list));
    }

    private void regs(Long eventId, int n) {
        List<Registration> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Athlete a = Athlete.builder().id(eventId * 1000 + i)
                    .grade("高一年级").gender("M").build();
            // 批量预取按 r.getEvent().getId() 分组：夹具必须带 event 引用
            list.add(Registration.builder().athlete(a).event(Event.builder().id(eventId).build())
                    .status("approved").build());
        }
        when(registrationRepository.findApprovedByEventId(eventId)).thenReturn(list);
    }

    // ==================== 用例 ====================

    /** 田赛项目内并发：20 人 / 并发 4 = 5 轮 × 3 分钟 = 15 分钟 */
    @Test
    void fieldDurationDividedByProjectConcurrency() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        Event f = field(11L, "跳远", 4);
        events(f);
        regs(11L, 20);

        scheduleService.autoSchedule(null);

        assertEquals(1, saved.size());
        assertEquals(15, saved.get(0).getDurationMinutes());
        assertEquals("08:00", saved.get(0).getStartTime());
    }

    /**
     * 回归：赛程自动编排时，田赛也应自动生成组次（道次编排），且按「项目内并发/工位数」分组——
     * 缺配置时并发数取默认工位数 8（而非旧实现只编排径赛而把田赛跳过、或退化成每人一组）。
     */
    @Test
    void fieldEventAutoArrangedDuringSchedule_withDefaultConcurrency() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        // 田赛且不设 concurrency（模拟导入时「道次列填 0」→ defaultLanes=0）→ 走默认工位数 8
        Event f = Event.builder().id(11L).name("立定跳远").code("F11")
                .track(false).laneCount(0).concurrency(null).category("田赛")
                .genderLimit("男子组").gradeGroup("高一年级").isEnabled(true)
                .sortOrder(11).build();
        events(f);
        regs(11L, 24); // 24 人 → 默认 8 人一组 = 3 组

        scheduleService.autoSchedule(null);

        // 田赛必须触发自动道次编排（旧实现 if(u.track) 会跳过）；lanes=8（默认工位数）证明按轮数分组
        verify(arrangementService, atLeastOnce()).arrange(
                eq(11L), eq("高一年级"), anyString(), eq(8), isNull(), eq("final"));
    }

    /**
     * A6：游泳属特殊径赛（track=true），指定独立场地编码(SWIM)后建立独立并发池，
     * 与主径赛池（田径场）并行 —— 即「同排」，而非独占主径赛场地。
     */
    @Test
    void swimOnNewVenueRunsInParallelWithTrackPool() {
        Map<String, Object> c = cfg(2, 2);
        c.put("venues", List.of(
                Map.of("name", "田径场", "code", "TRACK"),
                Map.of("name", "田赛A区", "code", "FIELD_A"),
                Map.of("name", "田赛B区", "code", "FIELD_B")));
        when(systemService.getMeetSchedule()).thenReturn(c);

        Event t = track(1L, "100米");
        Event swim = Event.builder().id(2L).name("50米蛙泳").code("SWIM_M").track(true).laneCount(8)
                .category("径赛").genderLimit("男子组").gradeGroup("高一年级").isEnabled(true)
                .sortOrder(2).defaultVenueCode("SWIM").build();
        events(t, swim);
        regs(1L, 8);
        regs(2L, 8);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size());
        Set<String> venues = saved.stream().map(EventSchedule::getVenue).collect(Collectors.toSet());
        assertTrue(venues.contains("田径场"), "普通径赛应在主场地 田径场");
        assertTrue(venues.contains("SWIM"), "游泳应在独立场地（编码即名称）与主池并行");
        // 不同池互不影响，均从 08:00 起 → 同排
        assertEquals(saved.get(0).getStartTime(), saved.get(1).getStartTime());
    }

    /** 田赛并发位数 2：两个田赛项目同时段开赛（并行） */
    @Test
    void fieldSlotsAllowParallelProjects() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        events(field(11L, "跳远", 1), field(12L, "铅球", 1));
        regs(11L, 2);
        regs(12L, 2);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size());
        assertEquals("08:00", saved.get(0).getStartTime());
        assertEquals("08:00", saved.get(1).getStartTime(), "并发位=2 时两个田赛应同时开赛");
    }

    /** 径赛并发位数 1（串行）：第二个项目排在第一个之后 */
    @Test
    void trackSlotsOneKeepsSerial() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        events(track(21L, "100米"), track(22L, "200米"));
        regs(21L, 8);
        regs(22L, 8);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size());
        assertEquals("08:00", saved.get(0).getStartTime());
        // 8 人 / 8 道 = 1 组 × 6 分钟 → 不足最短 10 分钟，取 10 分钟
        assertEquals(10, saved.get(0).getDurationMinutes());
        // B05/U07 起项目间隔取 max(defaultInterval, minInterval)：
        // 本夹具 defaultIntervalMinutes=0，而 minIntervalMinutes 缺省为 5（下限，防项目紧贴），
        // 故实际间隔 5 分钟 → 08:00 + 10 + 5 = 08:15。
        // 旧断言写 08:10（隐式假设间隔 0），是 U07 引入最小间隔下限之前的契约，早已不成立。
        assertEquals("08:15", saved.get(1).getStartTime(),
                "串行位=1 时第二个径赛应在「前项用时 + 最小间隔」之后顺延");
    }

    /** 自定义项目顺序：eventOrder=[2,1] 时先排 2 号项目 */
    @Test
    void customEventOrderWins() {
        Map<String, Object> c = cfg(1, 1);
        c.put("eventOrder", List.of(2L, 1L));
        when(systemService.getMeetSchedule()).thenReturn(c);
        events(field(1L, "跳远", 1), field(2L, "铅球", 1));
        regs(1L, 1);
        regs(2L, 1);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size());
        assertEquals(2L, saved.get(0).getEvent().getId(), "应按 eventOrder 先排 2 号项目");
        assertEquals(1L, saved.get(1).getEvent().getId());
    }

    /** 田赛分组：同组项目安排在同一时段并行 */
    @Test
    void fieldGroupScheduledInSameSlot() {
        Map<String, Object> c = cfg(1, 2);
        c.put("fieldGroups", List.of(Map.of("name", "田赛A组", "eventIds", List.of(11L, 12L))));
        when(systemService.getMeetSchedule()).thenReturn(c);
        events(field(11L, "跳远", 1), field(12L, "铅球", 1));
        regs(11L, 3);
        regs(12L, 3);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size());
        assertEquals("08:00", saved.get(0).getStartTime());
        assertEquals("08:00", saved.get(1).getStartTime(), "同组田赛应在同一时段并行");
        assertEquals(saved.get(0).getTimeSlot(), saved.get(1).getTimeSlot());
    }

    /** 项目自带的「并行捆绑组」字母：同字母的田赛安排在同一时段并行 */
    @Test
    void bundleGroupSchedulesInSameSlot() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        Event a = field(11L, "跳远", 1);
        a.setBundleGroup("A");
        Event b = field(12L, "铅球", 1);
        b.setBundleGroup("A");
        Event c = field(13L, "实心球", 1);   // 未填捆绑 → 由算法自动安排
        events(a, b, c);
        regs(11L, 2);
        regs(12L, 2);
        regs(13L, 2);

        scheduleService.autoSchedule(null);

        assertEquals(3, saved.size());
        EventSchedule sa = find(11L);
        EventSchedule sb = find(12L);
        assertEquals(sa.getStartTime(), sb.getStartTime(), "同字母捆绑组应在同一时间开赛");
        assertEquals(sa.getTimeSlot(), sb.getTimeSlot(), "同字母捆绑组应在同一时段");
    }

    /**
     * U33/B30：多策略自适应重试——最终落库行数仍等于参与项目数（多趟不得重复累加），
     * 且结果暴露冲突规避趟数（conflictAvoidancePasses）供前端核对。
     */
    @Test
    void multiPassRetryDoesNotDuplicateAndExposesPasses() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        events(field(11L, "跳远", 1), field(12L, "铅球", 1), field(13L, "实心球", 1));
        regs(11L, 2);
        regs(12L, 2);
        regs(13L, 2);

        Map<String, Object> result = scheduleService.autoSchedule(null);

        assertEquals(3, saved.size(), "多趟重试不得重复落库同一项目");
        @SuppressWarnings("unchecked")
        Map<String, Object> portfolio = (Map<String, Object>) result.get("algorithmPortfolio");
        assertNotNull(portfolio, "应暴露算法组合调度信息");
        assertTrue((int) portfolio.get("conflictAvoidancePasses") >= 1, "应报告冲突规避趟数");
    }

    /**
     * U33/B30 配套：系统设置里保存的「最大尝试次数」(max_attempts) 必须真正生效——
     * 设为 0 时应进入无限轮模式（unlimitedMode=true），而不是被当成 0 趟直接跳过。
     */
    @Test
    void maxAttemptsZeroEntersUnlimitedMode() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("algorithm_params", Map.of("max_attempts", 0));
        when(systemService.getArrangeRule()).thenReturn(rule);
        events(field(11L, "跳远", 1), field(12L, "铅球", 1), track(21L, "100米"));
        regs(11L, 20);
        regs(12L, 20);
        regs(21L, 8);

        Map<String, Object> result = scheduleService.autoSchedule(null);

        @SuppressWarnings("unchecked")
        Map<String, Object> portfolio = (Map<String, Object>) result.get("algorithmPortfolio");
        assertTrue((Boolean) portfolio.get("unlimitedMode"),
                "max_attempts=0 必须进入无限轮模式（持续用不同随机顺序收敛到最优）");
    }

    /**
     * U33/B30 配套：max_attempts 为有限值时，实际跑的趟数必须被封顶到该值
     * （且不进入无限轮模式），与「无限轮」按钮的语义严格区分。
     */
    @Test
    void maxAttemptsFiniteCapsPassCount() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("algorithm_params", Map.of("max_attempts", 2));
        when(systemService.getArrangeRule()).thenReturn(rule);
        events(field(11L, "跳远", 1), field(12L, "铅球", 1), track(21L, "100米"));
        regs(11L, 20);
        regs(12L, 20);
        regs(21L, 8);

        Map<String, Object> result = scheduleService.autoSchedule(null);

        @SuppressWarnings("unchecked")
        Map<String, Object> portfolio = (Map<String, Object>) result.get("algorithmPortfolio");
        assertFalse((Boolean) portfolio.get("unlimitedMode"),
                "max_attempts=2 不应进入无限轮模式");
        int passes = (int) portfolio.get("conflictAvoidancePasses");
        assertTrue(passes <= 2, "有限 max_attempts 必须把趟数封顶到该值，实际跑了 " + passes + " 趟");
    }

    /** 场地支持 [{name, code}] 对象数组（新格式），编排应使用其中的场地名称 */
    @Test
    void venueObjectArraySupported() {
        Map<String, Object> c = cfg(1, 2);
        c.put("venues", List.of(
                Map.of("name", "主田径场", "code", "TRACK"),
                Map.of("name", "田赛1区", "code", "F1"),
                Map.of("name", "田赛2区", "code", "F2")));
        when(systemService.getMeetSchedule()).thenReturn(c);
        events(field(11L, "跳远", 1), field(12L, "铅球", 1));
        regs(11L, 2);
        regs(12L, 2);

        scheduleService.autoSchedule(null);

        List<String> used = saved.stream().map(EventSchedule::getVenue).toList();
        assertTrue(used.contains("田赛1区"), "应使用对象数组里的场地名称，实际: " + used);
        assertTrue(used.contains("田赛2区"), "应使用对象数组里的场地名称，实际: " + used);
    }

    // ==================== B09/U09：手动保存不丢轮次 ====================

    /** 入参未带 round（旧前端）时，按「项目×年级×开始时刻×场地」沿用既有行的轮次 */
    @Test
    void manualSaveKeepsExistingRoundWhenPayloadOmitsIt() {
        Event e = track(31L, "100米");
        when(eventRepository.findById(31L)).thenReturn(Optional.of(e));
        // 保存前的既有赛程行：预赛
        EventSchedule old = EventSchedule.builder()
                .id(1L).event(e).day(1).grade("高一年级")
                .startTime("08:00").endTime("08:10").venue("田径场")
                .round(ArrangementService.ROUND_PRELIM).build();
        when(scheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc()).thenReturn(List.of(old));

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("eventId", 31L);
        item.put("day", 1);
        item.put("grade", "高一年级");
        item.put("startTime", "08:00");
        item.put("venue", "田径场");
        item.put("durationMinutes", 12);   // 人工把时长由 10 改为 12

        scheduleService.save(List.of(item));

        assertEquals(1, saved.size());
        assertEquals(ArrangementService.ROUND_PRELIM, saved.get(0).getRound(),
                "手动保存不得把既有「预赛」轮次清空");
        assertEquals(12, saved.get(0).getDurationMinutes(), "人工调整的时长应生效");
    }

    /** 入参显式带 round（新前端回传）时以入参为准 */
    @Test
    void manualSaveUsesPayloadRoundWhenProvided() {
        Event e = track(32L, "100米");
        when(eventRepository.findById(32L)).thenReturn(Optional.of(e));
        when(scheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc()).thenReturn(List.of());

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("eventId", 32L);
        item.put("day", 1);
        item.put("grade", "高一年级");
        item.put("startTime", "09:00");
        item.put("venue", "田径场");
        item.put("round", ArrangementService.ROUND_FINAL);

        scheduleService.save(List.of(item));

        assertEquals(1, saved.size());
        assertEquals(ArrangementService.ROUND_FINAL, saved.get(0).getRound());
    }

    /** 既无入参也无既有行时，按 event.needHeats 推断轮次（需预赛→preliminary） */
    @Test
    void manualSaveInfersRoundFromNeedHeats() {
        Event e = Event.builder().id(33L).name("100米").code("T33").track(true)
                .laneCount(8).needHeats(true).category("径赛").genderLimit("男子组")
                .isEnabled(true).sortOrder(33).build();
        when(eventRepository.findById(33L)).thenReturn(Optional.of(e));
        when(scheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc()).thenReturn(List.of());

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("eventId", 33L);
        item.put("day", 1);
        item.put("grade", "高一年级");
        item.put("startTime", "10:00");
        item.put("venue", "田径场");

        scheduleService.save(List.of(item));

        assertEquals(1, saved.size());
        assertEquals(ArrangementService.ROUND_PRELIM, saved.get(0).getRound(),
                "needHeats 项目在无任何线索时应推断为预赛");
    }

    private EventSchedule find(Long eventId) {
        return saved.stream()
                .filter(s -> s.getEvent() != null && eventId.equals(s.getEvent().getId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到 eventId=" + eventId + " 的赛程行"));
    }

    // ==================== U27/B24：算法正确性与可靠性 ====================

    /**
     * 容量充足时必须给足真实估算用时。
     *
     * <p>旧实现把 defaultDurationMinutes 当上限一刀切：本例 66 人 × 3 分钟 = 198 分钟会被砍成 30 分钟，
     * 排出来的表看着整齐、现场根本跑不完。这里故意把 defaultDurationMinutes 设成 30 来守住这条。</p>
     */
    @Test
    void capacityIsEnoughKeepsRealEstimate() {
        Map<String, Object> c = cfg(1, 2);
        c.put("defaultDurationMinutes", 30);
        when(systemService.getMeetSchedule()).thenReturn(c);
        events(field(11L, "跳远", 1));
        regs(11L, 66);

        scheduleService.autoSchedule(null);

        assertEquals(1, saved.size());
        assertEquals(198, saved.get(0).getDurationMinutes(),
                "容量充足（08:00-18:00 共 600 分钟）时必须给足真实估算用时");
        assertEquals("08:00", saved.get(0).getStartTime());
        assertEquals("11:18", saved.get(0).getEndTime());
    }

    /**
     * 项目时间是编排的原子单位：容量紧张时**整块**落地（行内 duration 与起止时刻自洽）、
     * 同口径单元等比缩放一致、不丢项目、同场地同时段不重叠。
     */
    @Test
    void wholeBlockPlacementUnderTightCapacity() {
        Map<String, Object> c = cfg(1, 1);   // 并发位 1，且把时段压到 240 分钟 → 120+120+间隔 > 240
        c.put("dayConfigs", List.of(Map.of("day", 1, "date", "2026-09-20", "slots",
                List.of(Map.of("key", "AM", "name", "上午", "start", "08:00", "end", "12:00")))));
        when(systemService.getMeetSchedule()).thenReturn(c);
        events(field(11L, "跳远", 1), field(12L, "铅球", 1));
        regs(11L, 40);
        regs(12L, 40);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size(), "整块装箱后两个项目都必须排下，不得丢项目");
        EventSchedule a = find(11L);
        EventSchedule b = find(12L);
        assertEquals(a.getDurationMinutes(), b.getDurationMinutes(),
                "同口径（各 120 分钟）的单元应得到一致的缩放时长");
        assertTrue(a.getDurationMinutes() > 0 && a.getDurationMinutes() <= 120,
                "压缩后时长应在 (0, 原始估算] 区间内，实际 " + a.getDurationMinutes());
        for (EventSchedule s : saved) {
            assertEquals(s.getDurationMinutes(), toMin(s.getEndTime()) - toMin(s.getStartTime()),
                    "项目必须整块落地：行内时长与起止时刻必须自洽");
        }
        assertNoSameVenueSlotOverlap();
    }

    /** 兼项冲突规避：同一批运动员兼报两项时，应排到间隔 ≥ 冲突缓冲的位置（而不是照旧叠在一起） */
    @Test
    void avoidsAthleteConflictWhenPossible() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        events(field(11L, "跳远", 1), field(12L, "铅球", 1));
        regsShared(2, 11L, 12L);

        scheduleService.autoSchedule(null);

        assertEquals(2, saved.size());
        EventSchedule a = find(11L);
        EventSchedule b = find(12L);
        assertEquals(a.getDay(), b.getDay(), "本用例只有一个时段，两天内比较无意义");
        int gap = Math.max(toMin(b.getStartTime()) - toMin(a.getEndTime()),
                toMin(a.getStartTime()) - toMin(b.getEndTime()));
        assertTrue(gap >= ConflictService.CONFLICT_BUFFER_MIN,
                "兼报两项的运动员必须被排到间隔 ≥ " + ConflictService.CONFLICT_BUFFER_MIN
                        + " 分钟的位置，实际间隔 " + gap + " 分钟");
    }

    /** 同输入两次编排必须完全一致：算法必须可复现，不依赖随机数或当前时间 */
    @Test
    void deterministicForSameInput() {
        when(systemService.getMeetSchedule()).thenReturn(cfg(1, 2));
        events(field(11L, "跳远", 1), field(12L, "铅球", 1), track(21L, "100米"));
        regs(11L, 20);
        regs(12L, 20);
        regs(21L, 8);

        scheduleService.autoSchedule(null);
        List<String> first = signature();
        saved.clear();
        scheduleService.autoSchedule(null);

        assertEquals(first, signature(), "同一输入两次编排结果必须完全一致");
        assertFalse(first.isEmpty(), "签名不应为空（确保确实排出了赛程）");
    }

    /** 落库赛程的规范化签名，用于确定性断言 */
    private List<String> signature() {
        return saved.stream()
                .map(s -> s.getEvent().getId() + "|" + s.getDay() + "|" + s.getStartTime()
                        + "|" + s.getEndTime() + "|" + s.getVenue() + "|" + s.getDurationMinutes())
                .sorted()
                .collect(Collectors.toList());
    }

    /** 同一批运动员同时报名多个项目（用于兼项冲突用例） */
    private void regsShared(int n, Long... eventIds) {
        for (Long id : eventIds) {
            List<Registration> shared = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                shared.add(Registration.builder()
                        .athlete(Athlete.builder().id(9000L + i).grade("高一年级").gender("M").build())
                        .event(Event.builder().id(id).build()).status("approved").build());
            }
            when(registrationRepository.findApprovedByEventId(id)).thenReturn(new ArrayList<>(shared));
        }
    }

    /** 同一场地、同一天、同一时段内，任意两行不得时间重叠（容量约束的硬不变量） */
    private void assertNoSameVenueSlotOverlap() {
        for (int i = 0; i < saved.size(); i++) {
            for (int j = i + 1; j < saved.size(); j++) {
                EventSchedule a = saved.get(i);
                EventSchedule b = saved.get(j);
                if (!Objects.equals(a.getDay(), b.getDay())) continue;
                if (!Objects.equals(a.getVenue(), b.getVenue())) continue;
                if (!Objects.equals(a.getTimeSlot(), b.getTimeSlot())) continue;
                int as = toMin(a.getStartTime());
                int ae = toMin(a.getEndTime());
                int bs = toMin(b.getStartTime());
                int be = toMin(b.getEndTime());
                assertTrue(ae <= bs || be <= as, "同一场地同一时段内不得重叠："
                        + a.getEvent().getName() + " 与 " + b.getEvent().getName());
            }
        }
    }

    private static int toMin(String hhmm) {
        String[] p = hhmm.split(":");
        return Integer.parseInt(p[0].trim()) * 60 + Integer.parseInt(p[1].trim());
    }

    @Test
    @DisplayName("一键清空赛程时同步清空道次编排（含裁判分配/预留空位）——推倒重来必须连根拔")
    void clearAlsoPurgesArrangements() {
        scheduleService.clear();

        verify(scheduleRepository).deleteAllSchedules();
        verify(arrangementRepository).deleteAllInBatch();
        verify(eventRefereeRepository).deleteAllInBatch();
        verify(arrangementReservationRepository).deleteAllInBatch();
    }
}
