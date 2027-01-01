package com.sports.service.arrange;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventReferee;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.protection.AdminTimeProtection;
import com.sports.entity.referee.Referee;
import com.sports.repository.event.EventRefereeRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.referee.RefereeRepository;
import com.sports.schedule.support.protection.ProtectionMath;
import com.sports.service.protection.AdminTimeProtectionService;
import com.sports.service.system.SystemService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 编排域·裁判分配与裁判视图服务。
 *
 * <p>负责：按「专长优先 → 负载均衡 → 并行组次互不抢占 → 行政时间保护」为每组分配裁判、
 * 手工调整某组裁判、裁判安排面板与裁判端个人执裁安排。裁判数据以 {@code event_referee}
 * 落库，JSON 编解码与查找表构建都收敛在本服务，编排门面不再直接依赖裁判仓储。</p>
 */
@Slf4j
@Service
@Transactional
public class ArrangementRefereeService {

    private final EventRepository eventRepository;
    private final RefereeRepository refereeRepository;
    private final EventRefereeRepository eventRefereeRepository;
    private final EventScheduleRepository eventScheduleRepository;
    private final SystemService systemService;
    private final AdminTimeProtectionService protectionService;

    private static final ObjectMapper REF_MAPPER = new ObjectMapper();

    public ArrangementRefereeService(EventRepository eventRepository,
                                     RefereeRepository refereeRepository,
                                     EventRefereeRepository eventRefereeRepository,
                                     EventScheduleRepository eventScheduleRepository,
                                     SystemService systemService,
                                     AdminTimeProtectionService protectionService) {
        this.eventRepository = eventRepository;
        this.refereeRepository = refereeRepository;
        this.eventRefereeRepository = eventRefereeRepository;
        this.eventScheduleRepository = eventScheduleRepository;
        this.systemService = systemService;
        this.protectionService = protectionService;
    }

    // ==================== 裁判自动分配（智能编排） ====================

    /** 组次标识键：年级|赛次|组次（忽略性别，因 getArrangement 按此聚合） */
    public static String refKey(String grade, String round, int heat) {
        return grade + "|" + round + "|" + heat;
    }

    /**
     * 为某 (项目×年级×性别×赛次) 切片的每组次分配裁判。
     * <p>策略：每组需 event.refereesPerGroup 名裁判；专长匹配该项目者优先，
     * 其次按历史使用次数做负载均衡；同一切片内各组次尽量不重复分配同一裁判
     * （满足「N 组并行时各组次互不抢占裁判」的隐含要求）；裁判池不足时复用并告警。</p>
     */
    public List<String> assignReferees(Event event, String grade, String gender, String round, int heats) {
        int k = event.getRefereesPerGroup() == null ? 0 : event.getRefereesPerGroup();
        List<String> warnings = new ArrayList<>();
        // 全局开关：关闭「裁判编排」时跳过裁判分配（并清理旧分配），不影响其它编排流程
        if (!systemService.isRefereeArrangeEnabled()) {
            if (k > 0 && heats > 0) {
                eventRefereeRepository.deleteByEventIdAndGradeAndGenderAndRound(event.getId(), grade, gender, round);
                warnings.add("裁判编排已关闭（设置 → 编排规则），本项目未分配裁判");
            }
            return warnings;
        }
        if (k <= 0 || heats <= 0) return warnings;

        // 重排该切片前，先清除旧分配
        eventRefereeRepository.deleteByEventIdAndGradeAndGenderAndRound(event.getId(), grade, gender, round);

        // 行政时间保护：受保护裁判在该项目赛程时间窗内不可执裁，先排除（裁判既是约束对象也是需求者）
        Set<Long> blockedRefereeIds = blockedReferees(event, grade, round);
        List<Referee> pool = refereeRepository.findByStatus("active").stream()
                .filter(r -> !blockedRefereeIds.contains(r.getId()))
                .collect(Collectors.toList());
        if (!blockedRefereeIds.isEmpty()) {
            warnings.add("行政时间保护：「" + event.getName() + "」该时段有 " + blockedRefereeIds.size()
                    + " 名裁判受保护，已跳过不分配");
        }
        if (pool.isEmpty()) {
            warnings.add("未配置任何可用裁判，无法为「" + event.getName() + "」分配裁判（裁判池为空或被行政时间保护全部排除）");
            return warnings;
        }

        // 该项目用于专长匹配的键（编码 / 名称，忽略大小写与空白）
        Set<String> eventKeys = new HashSet<>();
        if (event.getCode() != null) eventKeys.add(event.getCode().trim().toLowerCase());
        if (event.getName() != null) eventKeys.add(event.getName().trim().toLowerCase());

        Map<Long, Boolean> specialtyMatch = new HashMap<>();
        for (Referee r : pool) {
            boolean match = parseRefereeSpecialties(r.getSpecialties()).stream()
                    .map(s -> s.trim().toLowerCase())
                    .anyMatch(eventKeys::contains);
            specialtyMatch.put(r.getId(), match);
        }

        Map<Long, Integer> usage = new HashMap<>();
        Set<Long> assignedThisSlice = new HashSet<>(); // 本切片已分配的裁判（并行组次互不抢占）

        for (int h = 1; h <= heats; h++) {
            List<Referee> candidates = new ArrayList<>(pool);
            candidates.sort((a, b) -> {
                int au = assignedThisSlice.contains(a.getId()) ? 1 : 0;
                int bu = assignedThisSlice.contains(b.getId()) ? 1 : 0;
                if (au != bu) return Integer.compare(au, bu);            // 未分配优先
                int am = specialtyMatch.getOrDefault(a.getId(), false) ? 1 : 0;
                int bm = specialtyMatch.getOrDefault(b.getId(), false) ? 1 : 0;
                if (am != bm) return Integer.compare(bm, am);            // 专长优先
                return Integer.compare(usage.getOrDefault(a.getId(), 0), usage.getOrDefault(b.getId(), 0)); // 负载均衡
            });

            List<Long> chosen = new ArrayList<>();
            for (Referee r : candidates) {
                if (chosen.size() >= k) break;
                if (!assignedThisSlice.contains(r.getId())) chosen.add(r.getId());
            }
            // 裁判池不足以覆盖全部并行组次：放宽复用（仍按专有/负载排序），并告警
            if (chosen.size() < k) {
                for (Referee r : candidates) {
                    if (chosen.size() >= k) break;
                    if (!chosen.contains(r.getId())) chosen.add(r.getId());
                }
            }
            if (chosen.size() < k) {
                warnings.add("裁判不足：项目「" + event.getName() + "」" + grade + " " + ArrangementService.roundLabel(round)
                        + " 第" + h + "组次仅分配到 " + chosen.size() + " 名（需 " + k + " 名）");
            }
            for (Long id : chosen) {
                usage.put(id, usage.getOrDefault(id, 0) + 1);
                assignedThisSlice.add(id);
            }

            EventReferee er = new EventReferee();
            er.setEvent(event);
            er.setGrade(grade);
            er.setGender(gender);
            er.setRound(round);
            er.setHeat(h);
            er.setRefereeIds(writeRefereeIds(chosen));
            er.setCreatedAt(LocalDateTime.now());
            er.setUpdatedAt(LocalDateTime.now());
            eventRefereeRepository.save(er);
        }
        log.info("裁判分配完成: eventId={}, grade={}, gender={}, round={}, 每组{}名×{}组",
                event.getId(), grade, gender, round, k, heats);
        return warnings;
    }

    /**
     * 行政时间保护 → 本项目 (event×grade×round) 赛程时间窗内「不可执裁」的裁判 id 集合。
     * 取该事件对应赛程条目的 day + startTime~endTime，逐裁判比对受保护区间。
     */
    private Set<Long> blockedReferees(Event event, String grade, String round) {
        Set<Long> blocked = new HashSet<>();
        Map<Long, List<AdminTimeProtection>> refereeBlocks = protectionService.refereeBlocks();
        if (refereeBlocks.isEmpty()) return blocked;
        List<EventSchedule> scheds = (grade == null || grade.isBlank())
                ? eventScheduleRepository.findByEventId(event.getId())
                : eventScheduleRepository.findByEventIdAndGrade(event.getId(), grade);
        for (EventSchedule s : scheds) {
            if (round != null && !round.isBlank() && s.getRound() != null && !round.equals(s.getRound())) continue;
            int day = s.getDay() == null ? 1 : s.getDay();
            int start = ProtectionMath.toMin(s.getStartTime());
            int end = ProtectionMath.toMin(s.getEndTime());
            if (start < 0 || end < 0 || end <= start) continue;
            for (Map.Entry<Long, List<AdminTimeProtection>> e : refereeBlocks.entrySet()) {
                for (AdminTimeProtection p : e.getValue()) {
                    if (ProtectionMath.overlaps(day, start, end, p)) {
                        blocked.add(e.getKey());
                        break;
                    }
                }
            }
        }
        return blocked;
    }

    /** 把裁判 ID 列表挂载到组次视图（{id,name}） */
    public void attachReferees(Map<String, Object> heatInfo, List<Long> ids, Map<Long, Referee> refMap) {
        List<Map<String, Object>> refs = new ArrayList<>();
        for (Long id : ids) {
            Referee r = refMap.get(id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", r != null ? r.getName() : "未知");
            refs.add(m);
        }
        heatInfo.put("referees", refs);
        heatInfo.put("refereeCount", refs.size());
    }

    /** 查询某项目全部裁判分配（含裁判姓名），供前端「裁判安排」面板使用 */
    @Transactional(readOnly = true)
    public Map<String, Object> getRefereeAssignments(Long eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        Map<Long, Referee> refMap = refereeRepository.findAll().stream()
                .collect(Collectors.toMap(Referee::getId, r -> r, (a, b) -> a));
        List<Map<String, Object>> items = new ArrayList<>();
        for (EventReferee er : eventRefereeRepository.findByEventId(eventId)) {
            List<Map<String, Object>> refs = new ArrayList<>();
            for (Long id : parseRefIds(er.getRefereeIds())) {
                Referee r = refMap.get(id);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", id);
                m.put("name", r != null ? r.getName() : "未知");
                refs.add(m);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("grade", er.getGrade());
            item.put("gender", er.getGender());
            item.put("round", er.getRound());
            item.put("heat", er.getHeat());
            item.put("referees", refs);
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("eventId", eventId);
        result.put("eventName", event.getName());
        result.put("refereesPerGroup", event.getRefereesPerGroup() == null ? 0 : event.getRefereesPerGroup());
        result.put("items", items);
        return result;
    }

    /**
     * 手工调整某组次裁判（如临时换人）。refereeIds 必须为已存在的裁判 ID 列表。
     */
    public Map<String, Object> updateHeatReferees(Long eventId, String grade, String gender,
                                                  String round, int heat, List<Long> refereeIds) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在: " + eventId));
        Map<Long, Referee> refMap = refereeRepository.findAll().stream()
                .collect(Collectors.toMap(Referee::getId, r -> r, (a, b) -> a));
        for (Long id : refereeIds) {
            if (id == null || !refMap.containsKey(id)) throw new RuntimeException("裁判不存在: " + id);
        }
        List<EventReferee> existing = eventRefereeRepository
                .findByEventIdAndGradeAndGenderAndRoundAndHeat(eventId, grade, gender, round, heat);
        EventReferee er;
        if (existing.isEmpty()) {
            er = new EventReferee();
            er.setEvent(event);
            er.setGrade(grade);
            er.setGender(gender);
            er.setRound(round);
            er.setHeat(heat);
        } else {
            er = existing.get(0);
        }
        er.setRefereeIds(writeRefereeIds(refereeIds));
        er.setUpdatedAt(LocalDateTime.now());
        if (er.getCreatedAt() == null) er.setCreatedAt(LocalDateTime.now());
        eventRefereeRepository.save(er);
        log.info("手工调整裁判: eventId={}, grade={}, gender={}, round={}, heat={}, ids={}",
                eventId, grade, gender, round, heat, refereeIds);
        return getRefereeAssignments(eventId);
    }

    // ==================== 裁判工作安排（裁判视图） ====================

    /**
     * 裁判工作安排表：按裁判聚合其在各项目/年级/性别/赛次/组次的分配，
     * 供「裁判」角色查看各自的工作安排（含未分配的裁判）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getRefereeBoard() {
        List<EventReferee> all = eventRefereeRepository.findAll();
        Map<Long, Referee> refMap = refereeRepository.findAll().stream()
                .collect(Collectors.toMap(Referee::getId, r -> r, (a, b) -> a));
        Map<Long, List<Map<String, Object>>> byRef = new LinkedHashMap<>();
        int totalAssign = 0;
        for (EventReferee er : all) {
            List<Long> ids = parseRefIds(er.getRefereeIds());
            if (ids.isEmpty()) continue;
            Event ev = er.getEvent();
            for (Long id : ids) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("eventId", ev != null ? ev.getId() : null);
                a.put("eventName", ev != null ? ev.getName() : null);
                a.put("category", ev != null ? ev.getCategory() : null);
                a.put("grade", er.getGrade());
                a.put("gender", er.getGender());
                a.put("round", er.getRound());
                a.put("heat", er.getHeat());
                byRef.computeIfAbsent(id, k -> new ArrayList<>()).add(a);
                totalAssign++;
            }
        }
        List<Map<String, Object>> referees = new ArrayList<>();
        for (Map.Entry<Long, List<Map<String, Object>>> e : byRef.entrySet()) {
            referees.add(refereeBoardItem(e.getKey(), refMap.get(e.getKey()), e.getValue()));
        }
        referees.sort((a, b) -> Integer.compare((int) b.get("count"), (int) a.get("count")));

        List<Map<String, Object>> idle = new ArrayList<>();
        for (Referee r : refMap.values()) {
            if (!byRef.containsKey(r.getId())) {
                idle.add(refereeBoardItem(r.getId(), r, List.of()));
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("referees", referees);
        res.put("idle", idle);
        res.put("refereeCount", refMap.size());
        res.put("totalAssignments", totalAssign);
        return res;
    }

    /**
     * 裁判端：当前登录裁判自己的执裁安排（裁判花名册按 {@code user_id} 关联登录账号）。
     * <p>未关联裁判记录时返回 {@code linked=false}，前端提示联系管理员开通/绑定。</p>
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getRefereeBoardForUser(Long userId) {
        Map<String, Object> res = new LinkedHashMap<>();
        Optional<Referee> refOpt = refereeRepository.findFirstByUserId(userId);
        if (refOpt.isEmpty()) {
            res.put("linked", false);
            res.put("count", 0);
            res.put("assignments", List.of());
            return res;
        }
        Referee r = refOpt.get();
        List<Map<String, Object>> assignments = new ArrayList<>();
        for (EventReferee er : eventRefereeRepository.findAll()) {
            if (!parseRefIds(er.getRefereeIds()).contains(r.getId())) continue;
            Event ev = er.getEvent();
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("eventId", ev != null ? ev.getId() : null);
            a.put("eventName", ev != null ? ev.getName() : null);
            a.put("category", ev != null ? ev.getCategory() : null);
            a.put("grade", er.getGrade());
            a.put("gender", er.getGender());
            a.put("round", er.getRound());
            a.put("heat", er.getHeat());
            assignments.add(a);
        }
        res.put("linked", true);
        res.put("refereeId", r.getId());
        res.put("refereeName", r.getName());
        res.put("phone", r.getPhone());
        res.put("specialties", parseRefereeSpecialties(r.getSpecialties()));
        res.put("count", assignments.size());
        res.put("assignments", assignments);
        return res;
    }

    private Map<String, Object> refereeBoardItem(Long id, Referee r, List<Map<String, Object>> assignments) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("refereeId", id);
        item.put("refereeName", r != null ? r.getName() : "");
        item.put("phone", r != null ? r.getPhone() : null);
        item.put("specialties", r != null ? parseRefereeSpecialties(r.getSpecialties()) : List.of());
        item.put("count", assignments.size());
        item.put("assignments", assignments);
        return item;
    }
    // ==================== 裁判 ID / 专长 JSON 解析 ====================

    public List<Long> parseRefIds(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            List<Integer> list = REF_MAPPER.readValue(json, new TypeReference<List<Integer>>() {});
            return list.stream().map(Long::valueOf).collect(Collectors.toList());
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private String writeRefereeIds(List<Long> ids) {
        try {
            return REF_MAPPER.writeValueAsString(ids);
        } catch (Exception e) {
            throw new RuntimeException("序列化裁判分配失败: " + e.getMessage());
        }
    }

    private List<String> parseRefereeSpecialties(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return REF_MAPPER.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** 某切片 (event×grade×gender×round) 的「年级|赛次|组次 → 裁判ID」查找表（编排视图挂载用） */
    public Map<String, List<Long>> heatRefereeIds(Long eventId, String grade, String gender, String round) {
        Map<String, List<Long>> heatRefIds = new HashMap<>();
        for (EventReferee er : eventRefereeRepository
                .findByEventIdAndGradeAndGenderAndRound(eventId, grade, gender, round)) {
            heatRefIds.put(refKey(grade, round, er.getHeat()), parseRefIds(er.getRefereeIds()));
        }
        return heatRefIds;
    }

    /** 全项目裁判分配查找表（跨性别取并集，key=年级|赛次|组次） */
    public Map<String, List<Long>> allHeatRefereeIds(Long eventId) {
        Map<String, List<Long>> heatRefIds = new HashMap<>();
        for (EventReferee er : eventRefereeRepository.findByEventId(eventId)) {
            String key = er.getGrade() + "|" + er.getRound() + "|" + er.getHeat();
            List<Long> ids = heatRefIds.computeIfAbsent(key, k -> new ArrayList<>());
            for (Long id : parseRefIds(er.getRefereeIds())) {
                if (!ids.contains(id)) ids.add(id);
            }
        }
        return heatRefIds;
    }

    /** 裁判 id → 实体 查找表 */
    public Map<Long, Referee> refereeMap() {
        return refereeRepository.findAll().stream()
                .collect(Collectors.toMap(Referee::getId, r -> r, (a, b) -> a));
    }

    /** 清空某项目的裁判分配（清空编排时与编排、预留空位一并清理） */
    public void clearEventReferees(Long eventId) {
        eventRefereeRepository.deleteByEventId(eventId);
    }

    /** 导出道次表用：key=年级|性别|赛次|组次 → 裁判姓名串 */
    public Map<String, String> refereeNamesByHeat(Long eventId) {
        Map<Long, Referee> refMapAll = refereeMap();
        Map<String, String> names = new HashMap<>();
        for (EventReferee er : eventRefereeRepository.findByEventId(eventId)) {
            String joined = parseRefIds(er.getRefereeIds()).stream()
                    .map(id -> refMapAll.get(id) != null ? refMapAll.get(id).getName() : "未知")
                    .collect(Collectors.joining("、"));
            String key = er.getGrade() + "|" + (er.getGender() == null ? "" : er.getGender())
                    + "|" + er.getRound() + "|" + er.getHeat();
            names.put(key, joined);
        }
        return names;
    }

}
