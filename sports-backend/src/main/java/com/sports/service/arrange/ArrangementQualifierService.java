package com.sports.service.arrange;

import com.sports.common.util.Grades;
import com.sports.common.util.QualifyPolicy;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.registration.Registration;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.schedule.support.ScheduleSupport;
import com.sports.service.arrange.alloc.ArrangementAllocator;
import com.sports.service.system.SystemService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.sports.service.arrange.ArrangementService.ROUND_FINAL;
import static com.sports.service.arrange.ArrangementService.ROUND_PRELIM;

/**
 * 编排域·预赛晋级与决赛重排服务。
 *
 * <p>负责：预赛成绩录入与组内名次、按筛选链口径（{@link QualifyPolicy}）计算晋级名额与名单、
 * 立即为晋级者重排决赛并按「场地/兼项避让」把决赛条目追加到赛程表、自动编排后补回决赛条目，
 * 以及两阶段编排的第二阶段批量重排全部决赛。</p>
 */
@Slf4j
@Service
@Transactional
public class ArrangementQualifierService {

    private final EventRepository eventRepository;
    private final ArrangementRepository arrangementRepository;
    private final EventScheduleRepository eventScheduleRepository;
    private final RegistrationRepository registrationRepository;
    private final SystemService systemService;
    private final ArrangementPoolService poolService;

    public ArrangementQualifierService(EventRepository eventRepository,
                                       ArrangementRepository arrangementRepository,
                                       EventScheduleRepository eventScheduleRepository,
                                       RegistrationRepository registrationRepository,
                                       SystemService systemService,
                                       ArrangementPoolService poolService) {
        this.eventRepository = eventRepository;
        this.arrangementRepository = arrangementRepository;
        this.eventScheduleRepository = eventScheduleRepository;
        this.registrationRepository = registrationRepository;
        this.systemService = systemService;
        this.poolService = poolService;
    }

    /**
     * 录入预赛成绩（写入编排行的 prelim 字段，不打成绩表）。
     * items: [{athleteId, time}]，time 形如 "12.34" / "1:02.5"。
     */
    public Map<String, Object> savePrelimResults(Long eventId, String grade, String gender,
                                                  List<Map<String, Object>> items) {
        List<Arrangement> prelims = arrangementRepository
                .findByEventRoundGradeGender(eventId, ROUND_PRELIM, grade, gender);
        if (prelims.isEmpty()) {
            throw new RuntimeException("该项目尚未生成预赛编排，请先执行「生成预赛」");
        }

        Map<Long, Arrangement> byAthlete = prelims.stream()
                .collect(Collectors.toMap(a -> a.getAthlete().getId(), a -> a, (x, y) -> x));

        List<String> errors = new ArrayList<>();
        for (Map<String, Object> item : items) {
            Long athleteId = item.get("athleteId") instanceof Number n
                    ? n.longValue() : Long.parseLong(String.valueOf(item.get("athleteId")));
            String time = String.valueOf(item.get("time")).trim();
            Arrangement arr = byAthlete.get(athleteId);
            if (arr == null) {
                errors.add("运动员ID=" + athleteId + " 不在预赛名单中");
                continue;
            }
            arr.setPrelimTime(time);
            arr.setPrelimTimeSeconds(parseTime(time));
            arr.setUpdatedAt(LocalDateTime.now());
            arrangementRepository.save(arr);
        }

        // 组内名次（heatRank 语义：同组按成绩排）——方向同样取自项目表的排名顺序（筛选链口径）。
        // 田赛成绩是距离/高度（越大越好），原先写死升序会把组内名次整体排反。
        boolean prelimDesc = QualifyPolicy.isDesc(eventRepository.findById(eventId)
                .map(Event::getRankOrder).orElse(null));
        Map<Integer, List<Arrangement>> byHeat = prelims.stream()
                .filter(a -> a.getPrelimTimeSeconds() != null)
                .collect(Collectors.groupingBy(Arrangement::getHeat, TreeMap::new, Collectors.toList()));
        for (Map.Entry<Integer, List<Arrangement>> e : byHeat.entrySet()) {
            List<Arrangement> sorted = e.getValue().stream()
                    .sorted(QualifyPolicy.byResult(prelimDesc, Arrangement::getPrelimTimeSeconds))
                    .collect(Collectors.toList());
            int r = 1;
            for (Arrangement a : sorted) {
                a.setPrelimRank(r++);
                arrangementRepository.save(a);
            }
        }

        log.info("保存预赛成绩: eventId={}, grade={}, gender={}, {}条, 失败{}条",
                eventId, grade, gender, items.size() - errors.size(), errors.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", items.size());
        result.put("saved", items.size() - errors.size());
        result.put("errors", errors);
        return result;
    }

    /**
     * 预赛淘汰「立刻计算」：按预赛成绩全场取前 advanceCount 名晋级，
     * 标记 qualified/prelimRank 后自动生成决赛编排（round=final）。
     */
    /** 兼容重载：不指定百分比折算基数（默认按「实际参与人数」）。 */
    public Map<String, Object> computeQualifiers(Long eventId, String grade, String gender, Integer advanceCount) {
        return computeQualifiers(eventId, grade, gender, advanceCount, null);
    }

    /** 从预赛赛程行 remark 读取规则编排写入的晋级名额（ruleAdvanceCount=N）。 */
    private Integer resolveRuleAdvanceCount(Long eventId, String grade) {
        List<com.sports.entity.event.EventSchedule> rows = eventScheduleRepository.findByEventId(eventId);
        for (com.sports.entity.event.EventSchedule s : rows) {
            if (grade != null && !grade.equals(s.getGrade())) continue;
            String rm = s.getRemark();
            if (rm == null) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("ruleAdvanceCount=(\\d+)").matcher(rm);
            if (m.find()) {
                try { return Integer.parseInt(m.group(1)); }
                catch (NumberFormatException ignored) { }
            }
        }
        return null;
    }

    public Map<String, Object> computeQualifiers(Long eventId, String grade, String gender, Integer advanceCount,
                                                 String base) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));

        List<Arrangement> prelims = arrangementRepository
                .findByEventRoundGradeGender(eventId, ROUND_PRELIM, grade, gender);
        if (prelims.isEmpty()) {
            throw new RuntimeException("该项目没有预赛编排，无需淘汰计算");
        }

        // 名额与排序方向都取自项目表配置（筛选链口径，见 QualifyPolicy）：
        // 径赛是时间（越小越好 → 升序）、田赛是距离/高度（越大越好 → 降序）。
        // 方向原先写死为升序，于是田赛会把成绩最差的先"晋级"。
        // 百分比折算基数由调用方指定（实际参与人数 / 最大报名人数）——两者不等时结果不同，必须显式选。
        QualifyPolicy.BaseMode baseMode = "max".equalsIgnoreCase(String.valueOf(base))
                ? QualifyPolicy.BaseMode.MAX : QualifyPolicy.BaseMode.ACTUAL;
        int baseCount = QualifyPolicy.resolveBase(baseMode, prelims.size(), event.getMaxParticipants());
        // 规则编排参数 ruleAdvanceCount 落在预赛赛程行 remark 上（不污染 Event 主数据）；
        // 优先级：本次接口显式传入 advanceCount > 规则模式参数 > 项目表自身配置。
        Integer ruleQuota = resolveRuleAdvanceCount(eventId, grade);
        QualifyPolicy.Quota quota = QualifyPolicy.resolveQuota(
                advanceCount != null ? advanceCount : ruleQuota,
                event.getAdvanceCount(), event.getAdvancePercent(),
                prelims.size(), event.getMaxParticipants(), baseMode);
        boolean desc = QualifyPolicy.isDesc(event.getRankOrder());
        // 方向与「成绩缺失排最后」都由策略统一提供：reversed() 会把 nullsLast 一起反转，
        // 那种写法会让没录成绩的人反而排进晋级区（见 QualifyPolicy.byResult）。
        Comparator<Arrangement> byResult = QualifyPolicy.byResult(desc, Arrangement::getPrelimTimeSeconds);
        List<Arrangement> timed = prelims.stream()
                .filter(a -> a.getPrelimTimeSeconds() != null)
                .sorted(byResult)
                .collect(Collectors.toList());

        List<Arrangement> untimed = prelims.stream()
                .filter(a -> a.getPrelimTimeSeconds() == null)
                .collect(Collectors.toList());

        List<Arrangement> qualifiers = new ArrayList<>();
        // 全场名次：有成绩的按成绩排序，未录成绩的排最后（成绩缺失默认淘汰，除非名额富余）
        int globalRank = 1;
        List<Arrangement> ordered = new ArrayList<>(timed);
        ordered.addAll(untimed);

        for (Arrangement a : ordered) {
            a.setQualified(false);
            if (globalRank <= quota.count()) {
                a.setQualified(true);
                qualifiers.add(a);
            }
            if (a.getPrelimRank() == null) {
                a.setPrelimRank(globalRank);
            }
            arrangementRepository.save(a);
            globalRank++;
        }

        // 立刻生成决赛编排（仅晋级者）
        List<Athlete> finalPool = qualifiers.stream()
                .map(Arrangement::getAthlete)
                .collect(Collectors.toList());

        // U12/B18 + P0：二次编排重建决赛时，必须保留人工锁定的决赛道次。
        // 旧实现用 deleteByEventRoundGradeGender 无差别删掉该轮全部行——人工锁定的决赛道次
        // 会被二次编排直接抹掉，锁定形同虚设。这里改为「只删非锁定行」，并把被锁定的运动员
        // 从自动池剔除（其道次已由人工固定）。
        //
        // 注意：锁定行必须用 SQL 层过滤的查询取（findManualByEventRoundGradeGender），
        // 不能先查整轮再在 Java 里 filter——否则待删行会以托管实体留在 session 里，
        // 而 SQLite 主键会复用被删掉的最大 id，新插入行撞上「已删除但仍托管」的同 id 实例，
        // 直接抛 Hibernate identifier 冲突（实测 /qualify 500）。
        List<Arrangement> lockedFinals = arrangementRepository
                .findManualByEventRoundGradeGender(eventId, ROUND_FINAL, grade, gender);
        arrangementRepository.deleteNonManualByEventRoundGradeGender(eventId, ROUND_FINAL, grade, gender);
        if (!lockedFinals.isEmpty()) {
            Set<Long> lockedIds = lockedFinals.stream()
                    .map(a -> a.getAthlete() != null ? a.getAthlete().getId() : null)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            finalPool = finalPool.stream()
                    .filter(a -> !lockedIds.contains(a.getId()))
                    .collect(Collectors.toList());
            log.info("二次编排保留人工锁定决赛道次 {} 条（不参与自动重排）: eventId={}, grade={}, gender={}",
                    lockedFinals.size(), eventId, grade, gender);
        }

        Map<String, Object> finalResult = poolService.arrangePool(event, finalPool, grade, gender,
                Math.max(1, ArrangementAllocator.resolveLanes(event)), null, ROUND_FINAL, qualifiers, lockedFinals, poolService.defaultAdversarialRounds());

        // 正式赛二次编排：把决赛作为独立赛程条目排入赛程表（预赛条目之后顺延），秩序册时间表随之体现
        EventSchedule finalRow = appendFinalScheduleRow(event, grade, gender, qualifiers.size(), qualifiers);

        log.info("预赛淘汰计算完成: eventId={}, grade={}, gender={}, 报名{}人, 晋级{}人 (取前{})",
                eventId, grade, gender, prelims.size(), qualifiers.size(), quota.count());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", eventId);
        result.put("eventName", event.getName());
        result.put("grade", grade);
        result.put("gender", gender);
        result.put("participants", prelims.size());
        // 名额口径回显：让「按人数还是按百分比生效」可见——否则「填了百分比却按人数走」
        // 这类配了不生效的静默失效，在页面上与「跑对了」无法区分。
        result.put("advanceCount", quota.count());
        result.put("quotaSource", quota.source().name());
        result.put("quotaSourceText", QualifyPolicy.describeQuotaSource(quota.source(), event.getAdvancePercent()));
        // 基数回显：百分比折算用的分母是「实际参与人数」还是「最大报名人数」——两者不等时结果不同，
        // 不写出来就无法核对"表里算的名额"与"这里真正用的名额"为什么不一样。
        result.put("baseMode", baseMode.name());
        result.put("baseCount", baseCount);
        result.put("participants", prelims.size());
        result.put("maxParticipants", event.getMaxParticipants());
        result.put("rankOrder", QualifyPolicy.normalizeRankOrder(event.getRankOrder()));
        result.put("rankOrderText", QualifyPolicy.describeRankOrder(event.getRankOrder()));
        result.put("qualifierCount", qualifiers.size());
        result.put("qualifiers", qualifierView(qualifiers));
        result.put("final", finalResult);
        if (finalRow != null) {
            Map<String, Object> fs = new LinkedHashMap<>();
            fs.put("day", finalRow.getDay());
            fs.put("timeSlot", finalRow.getTimeSlot());
            fs.put("startTime", finalRow.getStartTime());
            fs.put("endTime", finalRow.getEndTime());
            fs.put("venue", finalRow.getVenue());
            result.put("finalSchedule", fs);
        }
        return result;
    }

    /**
     * 正式赛二次编排：为 事件×年级×性别 追加一条独立的决赛赛程条目（round=final）。
     *
     * <p>排槽规则：day/timeSlot/venue 沿用该项目×年级的预赛条目，起点 = 预赛结束时刻
     * （或同事件同年级已有其他性别决赛条目的结束时刻）+ 默认间隔；时长按晋级人数折算
     * 组次（ceil(晋级人数/道次) × heatMinutes）并受 maxDurationMinutes 封顶。</p>
     *
     * <p>幂等：重算同一性别时先删该性别旧的决赛条目再重建；不同性别顺延不重叠。
     * 找不到预赛赛程条目（未跑第一次编排）时跳过并返回 null。</p>
     */
    /**
     * 把决赛起点顺延到「该场地该天」第一个放得下的空隙。
     *
     * <p>旧实现只保证「不与自己项目的预赛、另一性别决赛重叠」，完全没有看同场地其它项目的占用，
     * 于是决赛常被钉在「预赛结束 + 间隔」这个点上、撞进别人正在进行的时段
     * （实测一天内产生 4 处真实重叠）。</p>
     *
     * <p>算法是「迭代顺延」：反复把所有冲突行的结束时刻抬成新起点，直到不再冲突。
     * 单天单场地只有几十行，O(n²) 代价可忽略；比一次性扫描更不容易漏掉连锁冲突。</p>
     *
     * @return 调整后的起点（自 00:00 起的分钟）
     */
    /** 兼项赶场缓冲（分钟）：与 ConflictService、ScheduleConstraintProvider 保持同口径 */
    private static final int ATHLETE_BUFFER_MIN = 15;

    private int avoidVenueClash(int startMin, int duration, EventSchedule prelim, int interval,
                                Set<Long> qualifierIds) {
        if (prelim.getDay() == null) return startMin;
        List<EventSchedule> sameDayRows;
        try {
            sameDayRows = eventScheduleRepository.findByDayOrderBySortOrderAscStartTimeAsc(prelim.getDay());
        } catch (Exception ex) {
            log.warn("查询同日赛程失败，决赛可能与既有项目重叠: {}", ex.getMessage());
            return startMin;
        }
        // 预取「同一天每一行」的参赛者集合（按 项目|年级 缓存，避免反复查报名表）
        Map<String, Set<Long>> athletesOfRow = new HashMap<>();
        for (EventSchedule r : sameDayRows) {
            if (r.getEvent() == null || r.getEvent().getId() == null) continue;
            athletesOfRow.put(rowAthleteKey(r), athletesOfEvent(r.getEvent().getId(), r.getGrade()));
        }
        int cursor = startMin;
        boolean moved = true;
        while (moved) {
            moved = false;
            for (EventSchedule r : sameDayRows) {
                if (r == prelim) continue;
                int s = ScheduleSupport.parseHhMm(r.getStartTime());
                int e = ScheduleSupport.parseHhMm(r.getEndTime());
                if (s <= 0 || e <= s) continue;

                // ① 场地冲突：同场地且区间（含段前间隔）相交
                boolean venueClash = prelim.getVenue() != null
                        && Objects.equals(prelim.getVenue(), r.getVenue())
                        && cursor < e + interval && s < cursor + duration + interval;

                // ② 运动员冲突：晋级者在这一行的项目里也有人兼报，且两场之间赶不上。
                //    这是 U29/B26 补的第二刀——第一刀只避场地，实测仍留下 7 处兼项冲突
                //    （例如「高一女子组跳远 14:00-17:30」与「高一女子组100米决赛 16:23-16:33」）。
                boolean athleteClash = false;
                if (!qualifierIds.isEmpty()) {
                    Set<Long> other = athletesOfRow.get(rowAthleteKey(r));
                    if (other != null && sharesAny(qualifierIds, other)
                            && cursor < e + ATHLETE_BUFFER_MIN && s < cursor + duration + ATHLETE_BUFFER_MIN) {
                        athleteClash = true;
                    }
                }

                if (venueClash || athleteClash) {
                    cursor = Math.max(cursor, e + interval);
                    moved = true;
                }
            }
        }
        return cursor;
    }

    private static String rowAthleteKey(EventSchedule r) {
        Long eid = r.getEvent() == null ? null : r.getEvent().getId();
        return eid + "|" + (r.getGrade() == null ? "" : r.getGrade());
    }

    /** 两个运动员集合是否有交集（小集合驱动） */
    private static boolean sharesAny(Set<Long> a, Set<Long> b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        Set<Long> small = a.size() <= b.size() ? a : b;
        Set<Long> big = small == a ? b : a;
        for (Long id : small) {
            if (big.contains(id)) return true;
        }
        return false;
    }

    /** 某项目某年级已审核报名的运动员 id 集合（决赛顺延时的兼项避让依据） */
    private Set<Long> athletesOfEvent(Long eventId, String grade) {
        Set<Long> ids = new LinkedHashSet<>();
        try {
            for (Registration reg : registrationRepository.findApprovedByEventId(eventId)) {
                if (reg.getAthlete() == null || reg.getAthlete().getId() == null) continue;
                // 年级必须用 Grades.same 比较：库里存「高一」、赛程行里可能是「高一年级」，
                // 直接用 equals 会让过滤条件永远成立 → 一个人都查不到 → 避让逻辑静默失效
                // （实测表现：决赛仍撞进跳远时段，兼项冲突不降反增）。
                if (grade != null && !grade.isBlank() && reg.getAthlete().getGrade() != null
                        && !Grades.same(grade, reg.getAthlete().getGrade())) {
                    continue;
                }
                ids.add(reg.getAthlete().getId());
            }
        } catch (Exception ignored) {
            // 查不到报名就退化为「只避场地」——总比整个补回失败要好
        }
        return ids;
    }

    private EventSchedule appendFinalScheduleRow(Event event, String grade, String gender, int qualifierCount,
                                                 List<Arrangement> group) {
        try {
            List<EventSchedule> rows = eventScheduleRepository.findByEventIdAndGrade(event.getId(), grade);
            EventSchedule prelim = rows.stream()
                    .filter(r -> ROUND_PRELIM.equals(r.getRound()))
                    .findFirst().orElse(null);
            if (prelim == null) {
                log.warn("追加决赛赛程条目跳过（无预赛条目）: eventId={}, grade={}", event.getId(), grade);
                return null;
            }
            String genderLabel = "F".equals(gender) ? "女子" : "男子";
            String marker = "二次编排决赛·" + genderLabel;
            // 幂等：删掉本性别旧的决赛条目（其余性别的决赛条目保留，用于顺延起点）。
            // ★ 必须把「被删掉的这一批」记下来，并在下面算顺延基准时排除它们：
            //   rows 是删除前抓的快照，删除后这些实体仍可读（endTime 还在），
            //   若让它们参与 max()，本性别自己上一轮的决赛结束时刻会把新起点一再往后顶，
            //   于是「重复计算晋级 / 重跑自动编排补回决赛」不再是幂等的——
            //   每调用一次，决赛就比上一次更晚（08:55 → 10:35 → …），赛程表越滚越离谱。
            List<EventSchedule> stale = rows.stream()
                    .filter(r -> ROUND_FINAL.equals(r.getRound()))
                    .filter(r -> r.getRemark() != null && r.getRemark().contains(marker))
                    .collect(Collectors.toList());
            stale.forEach(eventScheduleRepository::delete);

            Map<String, Object> cfg = systemService.getMeetSchedule();
            // B07/U06：预赛→决赛最小间隔（finalMinGapMinutes，默认 45 分钟，落在建议的 45~60 区间）
            // ——给成绩确认、晋级公布、决赛检录留出时间；取 max(默认间隔, 最小间隔)
            int minGap = Math.max(1, intVal(cfg.get("finalMinGapMinutes"), 45));
            int interval = Math.max(intVal(cfg.get("defaultIntervalMinutes"), 5), minGap);
            int heatMinutes = intVal(cfg.get("heatMinutes"), 6);
            int lanes = Math.max(1, ArrangementAllocator.resolveLanes(event));
            int rounds = Math.max(1, (int) Math.ceil((double) qualifierCount / lanes));
            int duration = Math.max(10, rounds * heatMinutes);
            int cap = event.getMaxDurationMinutes() != null && event.getMaxDurationMinutes() > 0
                    ? event.getMaxDurationMinutes()
                    : intVal(cfg.get("defaultDurationMinutes"), 30);
            if (cap > 0) duration = Math.min(duration, cap);

            // 起点 = 预赛结束 与「本项目本年级其他性别的决赛」结束 二者的最大值 + 间隔
            int startMin = ScheduleSupport.parseHhMm(prelim.getEndTime()) + interval;
            for (EventSchedule r : rows) {
                if (r == prelim || !ROUND_FINAL.equals(r.getRound())) continue;
                if (stale.contains(r)) continue;   // 本性别旧条目已删，不得作为顺延基准
                startMin = Math.max(startMin, ScheduleSupport.parseHhMm(r.getEndTime()) + interval);
            }
            // U29/B26：还必须避开「同场地同一天」其它项目的占用。
            // 旧实现只保证「不与自己项目的预赛、另一性别决赛重叠」，完全没看同场地其它项目，
            // 于是决赛被钉死在「预赛结束 + 间隔」这个点上，直接撞进别人的比赛时段——
            // 实测一天内产生 4 处真实的场地时间重叠（由独立校验器 ScheduleVerifier 抓出）。
            // 晋级者的 id 集合：顺延时不仅不能撞场地，也不能让这些运动员撞上自己的其它项目
            Set<Long> qualifierIds = new LinkedHashSet<>();
            for (Arrangement a : group) {
                if (a.getAthlete() != null && a.getAthlete().getId() != null) {
                    qualifierIds.add(a.getAthlete().getId());
                }
            }
            startMin = avoidVenueClash(startMin, duration, prelim, interval, qualifierIds);

            EventSchedule fin = EventSchedule.builder()
                    .event(event)
                    .day(prelim.getDay())
                    .scheduleDate(prelim.getScheduleDate())
                    .grade(grade)
                    .timeSlot(prelim.getTimeSlot())
                    .startTime(ScheduleSupport.fmt(startMin))
                    .endTime(ScheduleSupport.fmt(startMin + duration))
                    .venue(prelim.getVenue())
                    .sortOrder((prelim.getSortOrder() != null ? prelim.getSortOrder() : 0) + 1000)
                    .durationMinutes(duration)
                    .round(ROUND_FINAL)
                    .remark(String.format("%s：晋级%d人，预赛结束后间隔%d分钟顺延", marker, qualifierCount, interval))
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build();
            EventSchedule saved = eventScheduleRepository.save(fin);
            log.info("决赛赛程条目已排入: event={}, grade={}, gender={}, {} {}-{} @{}",
                    event.getName(), grade, genderLabel, prelim.getScheduleDate(),
                    saved.getStartTime(), saved.getEndTime(), saved.getVenue());
            return saved;
        } catch (Exception ex) {
            log.warn("追加决赛赛程条目失败: eventId={}, grade={}, gender={} - {}",
                    event.getId(), grade, gender, ex.getMessage());
            return null;
        }
    }

    /**
     * B01 / U01 / B17：把「已二次编排」的决赛口径补回赛程表，保证多出口一致。
     *
     * <p>自动编排会 {@code deleteAllSchedules()} 重建整张赛程表，而且只为「无预赛的项目」
     * 直接落一条 round=final 的条目；「有预赛的项目」的决赛条目是二次编排
     * （{@link #computeQualifiers}）时才追加的。因此**在二次编排之后重跑自动编排**，
     * 径赛决赛条目会被整体抹掉——编排表/道次表/秩序册里仍有决赛，赛程表却没了，
     * 出口之间对不上，现场无法统一（重跑自动编排曾导致 36 条决赛条目掉到 12 条）。</p>
     *
     * <p>本方法在自动编排收尾时调用：对「编排表里已有 final 行、且赛程表里存在预赛条目」
     * 的项目×年级×性别，按同一排槽规则（预赛结束 + {@code finalMinGapMinutes}）补回决赛条目。
     * {@link #appendFinalScheduleRow} 自身按性别幂等，重复调用不会产生重复条目。</p>
     *
     * @return 补回的决赛赛程条目数
     */
    @Transactional
    public int restoreFinalScheduleRows() {
        Set<Long> prelimEventIds = eventScheduleRepository.findAll().stream()
                .filter(s -> ROUND_PRELIM.equals(s.getRound()))
                .map(s -> s.getEvent() != null ? s.getEvent().getId() : null)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (prelimEventIds.isEmpty()) return 0;

        // 项目×年级×性别 -> 决赛编排行
        Map<String, List<Arrangement>> groups = new LinkedHashMap<>();
        for (Arrangement a : arrangementRepository.findAll()) {
            if (!ROUND_FINAL.equals(a.getRound())) continue;
            if (a.getEvent() == null || a.getAthlete() == null) continue;
            // 仅处理「有预赛的项目」：无预赛项目（田赛）的决赛条目由自动编排自己落，无需补
            if (!prelimEventIds.contains(a.getEvent().getId())) continue;
            String key = a.getEvent().getId() + "|" + (a.getGrade() == null ? "" : a.getGrade())
                    + "|" + (a.getGender() == null ? "" : a.getGender());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(a);
        }

        int restored = 0;
        for (List<Arrangement> g : groups.values()) {
            Arrangement head = g.get(0);
            EventSchedule row = appendFinalScheduleRow(head.getEvent(), head.getGrade(),
                    head.getGender(), g.size(), g);
            if (row != null) restored++;
        }
        if (restored > 0) {
            log.info("自动编排后补回决赛赛程条目 {} 条（保持赛程表与编排/道次表/秩序册一致）", restored);
        }
        return restored;
    }

    private static int intVal(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        if (v != null) {
            try { return Integer.parseInt(String.valueOf(v).trim()); } catch (NumberFormatException ignored) {}
        }
        return def;
    }


    /** 查看晋级名单 */
    public List<Map<String, Object>> viewQualifiers(Long eventId, String grade, String gender) {
        List<Arrangement> prelims = arrangementRepository
                .findByEventRoundGradeGender(eventId, ROUND_PRELIM, grade, gender);
        return prelims.stream()
                .filter(a -> Boolean.TRUE.equals(a.getQualified()))
                .sorted(Comparator.comparingInt(a -> a.getPrelimRank() != null ? a.getPrelimRank() : Integer.MAX_VALUE))
                .map(this::arrangementBrief)
                .collect(Collectors.toList());
    }

    private List<Map<String, Object>> qualifierView(List<Arrangement> qualifiers) {
        return qualifiers.stream()
                .sorted(Comparator.comparingInt(a -> a.getPrelimRank() != null ? a.getPrelimRank() : Integer.MAX_VALUE))
                .map(this::arrangementBrief)
                .collect(Collectors.toList());
    }

    private Map<String, Object> arrangementBrief(Arrangement a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("athleteId", a.getAthlete().getId());
        m.put("athleteName", a.getAthlete().getName());
        m.put("number", a.getAthlete().getNumber());
        m.put("className", a.getAthlete().getClassInfo() != null
                ? a.getAthlete().getClassInfo().getName() : "未知");
        m.put("grade", a.getGrade());
        m.put("gender", a.getGender());
        m.put("heat", a.getHeat());
        m.put("prelimRank", a.getPrelimRank());
        m.put("prelimTime", a.getPrelimTime());
        m.put("qualified", Boolean.TRUE.equals(a.getQualified()));
        return m;
    }

    /**
     * 两阶段编排·第二阶段：全部预赛完成（已录入成绩）后，一次性重排全部决赛。
     * 遍历 needHeats 项目 → 找出已录预赛成绩的 年级×性别 切片 → 逐个重算晋级并生成决赛。
     */
    public Map<String, Object> rebuildAllFinals() {
        List<Event> events = eventRepository.findAll().stream()
                .filter(e -> Boolean.TRUE.equals(e.getNeedHeats()))
                .collect(Collectors.toList());
        List<Map<String, Object>> details = new ArrayList<>();
        int rebuilt = 0;
        for (Event e : events) {
            List<Arrangement> prelim = arrangementRepository.findByEventIdAndRound(e.getId(), ROUND_PRELIM);
            if (prelim.isEmpty()) continue;
            Set<String> slices = new LinkedHashSet<>();
            for (Arrangement a : prelim) {
                if (a.getPrelimTimeSeconds() != null) {
                    slices.add((a.getGrade() == null ? "" : a.getGrade()) + "|"
                            + (a.getGender() == null ? "" : a.getGender()));
                }
            }
            for (String s : slices) {
                String[] p = s.split("\\|", -1);
                try {
                    Object r = computeQualifiers(e.getId(), p[0], p[1], null);
                    rebuilt++;
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("eventId", e.getId());
                    d.put("eventName", e.getName());
                    d.put("grade", p[0]);
                    d.put("gender", p[1]);
                    d.put("ok", true);
                    int finalsCount = arrangementRepository.findByEventRoundGradeGender(
                            e.getId(), ROUND_FINAL, p[0], p[1]).size();
                    d.put("finalHeatRows", finalsCount);
                    details.add(d);
                } catch (Exception ex) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("eventId", e.getId());
                    d.put("eventName", e.getName());
                    d.put("grade", p[0]);
                    d.put("gender", p[1]);
                    d.put("ok", false);
                    d.put("error", String.valueOf(ex.getMessage()));
                    details.add(d);
                }
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("needHeatsEvents", events.size());
        res.put("rebuiltSlices", rebuilt);
        res.put("details", details);
        return res;
    }

    /** 解析时间字符串为秒；支持 "12.34"、"1:23.45"、"1:02:03.45" */
    private static Double parseTime(String rawTime) {
        if (rawTime == null || rawTime.isBlank()) return null;
        try {
            String t = rawTime.trim();
            if (t.contains(":")) {
                String[] p = t.split(":");
                if (p.length == 2) return Integer.parseInt(p[0]) * 60.0 + Double.parseDouble(p[1]);
                if (p.length == 3) return Integer.parseInt(p[0]) * 3600.0
                        + Integer.parseInt(p[1]) * 60.0 + Double.parseDouble(p[2]);
            }
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
