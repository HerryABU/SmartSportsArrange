package com.sports.service.student;

import com.sports.common.web.ApiResponse;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.meet.SportsMeet;
import com.sports.entity.registration.Registration;
import com.sports.entity.result.Result;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.security.jwt.JwtUserDetails;
import com.sports.service.meet.MeetScopeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 学生端业务逻辑（只读聚合查询：首页 / 项目浏览 / 我的赛程 / 我的成绩）。
 *
 * <p>所有列表严格按「当前届」（{@link MeetScopeService#currentMeetId()}）过滤，
 * 赛程时间 / 场地直接联查 {@link EventSchedule}，不再把 time/location 写死为 null。
 * 返回字段与前端 src/views/student/* 的契约一一对应（同时保留旧别名兼容历史调用）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentService {

    private final RegistrationRepository registrationRepository;
    private final ArrangementRepository arrangementRepository;
    private final ResultRepository resultRepository;
    private final EventRepository eventRepository;
    private final AthleteRepository athleteRepository;
    private final EventScheduleRepository eventScheduleRepository;
    private final MeetScopeService meetScopeService;

    // ===== 首页 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> home() {
        Long athleteId = getCurrentAthleteId();
        Long meetId = meetScopeService.currentMeetId();
        List<Registration> regs = myRegistrations(athleteId, meetId);
        long approvedCount = regs.stream().filter(r -> "approved".equals(r.getStatus())).count();
        List<Result> results = myResults(athleteId, meetId);
        long awardCount = results.stream().filter(r -> r.getTotalRank() != null && r.getTotalRank() <= 3).count();

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("registrationCount", (long) regs.size());
        stats.put("approvedCount", approvedCount);
        stats.put("awardCount", awardCount);
        stats.put("meetName", currentMeetName());

        List<Map<String, Object>> myRegs = regs.stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            Event e = r.getEvent();
            m.put("id", r.getId());
            m.put("eventId", e != null ? e.getId() : null);
            m.put("eventName", e != null ? e.getName() : "");
            m.put("eventType", e != null ? e.getCategory() : "");
            m.put("category", e != null ? e.getCategory() : "");
            m.put("gender", e != null ? e.getGenderLimit() : "");
            m.put("genderLimit", e != null ? e.getGenderLimit() : "");
            m.put("status", r.getStatus());
            m.put("teamTag", r.getTeamTag());
            return m;
        }).collect(Collectors.toList());

        List<Map<String, Object>> schedules = buildSchedules(athleteId, meetId, regs);
        stats.put("scheduleCount", (long) schedules.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stats", stats);
        result.put("registrations", myRegs);
        result.put("schedules", schedules);
        return ApiResponse.success(result);
    }

    // ===== 项目浏览 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> events() {
        Long athleteId = getCurrentAthleteId();
        Long meetId = meetScopeService.currentMeetId();
        List<Registration> myRegs = myRegistrations(athleteId, meetId);
        Map<Long, Registration> myRegByEvent = new LinkedHashMap<>();
        for (Registration r : myRegs) {
            if (r.getEvent() != null) myRegByEvent.putIfAbsent(r.getEvent().getId(), r);
        }

        List<Event> events = eventRepository.findByIsEnabledTrueOrderBySortOrderAsc();
        Map<Long, Long> regCountByEvent = registrationCountByEvent(meetId);

        List<Map<String, Object>> list = events.stream().map(e -> {
            Registration mine = myRegByEvent.get(e.getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.getId());
            m.put("name", e.getName());
            m.put("code", e.getCode());
            // 同时输出实体别名与新契约字段，避免前端字段名漂移
            m.put("category", e.getCategory());
            m.put("eventType", e.getCategory());
            m.put("genderLimit", e.getGenderLimit());
            m.put("gender", e.getGenderLimit());
            m.put("gradeGroup", e.getGradeGroup());
            m.put("maxParticipants", e.getMaxParticipants());
            m.put("registrationCount", regCountByEvent.getOrDefault(e.getId(), 0L));
            m.put("description", e.getRemark());
            m.put("record", e.getRecord());
            m.put("isTeam", Boolean.TRUE.equals(e.getTeam()));
            m.put("isRegistered", mine != null);
            Map<String, Object> mr = null;
            if (mine != null) {
                mr = new LinkedHashMap<>();
                mr.put("id", mine.getId());
                mr.put("status", mine.getStatus());
                mr.put("teamTag", mine.getTeamTag());
            }
            m.put("myRegistration", mr);
            return m;
        }).collect(Collectors.toList());

        return ApiResponse.success(list);
    }

    // ===== 我的赛程 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> schedule() {
        Long athleteId = getCurrentAthleteId();
        Long meetId = meetScopeService.currentMeetId();
        return ApiResponse.success(buildSchedules(athleteId, meetId, myRegistrations(athleteId, meetId)));
    }

    // ===== 我的成绩 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> results() {
        Long athleteId = getCurrentAthleteId();
        Long meetId = meetScopeService.currentMeetId();
        List<Result> results = myResults(athleteId, meetId);

        List<Map<String, Object>> list = results.stream().map(r -> {
            Event e = r.getEvent();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("eventId", e != null ? e.getId() : null);
            m.put("eventName", e != null ? e.getName() : "");
            m.put("category", e != null ? e.getCategory() : "");
            m.put("eventType", e != null ? e.getCategory() : "");
            m.put("score", r.getRawTime());       // 成绩展示字段（如 12.34 / 1:02.5）
            m.put("rawTime", r.getRawTime());
            m.put("rank", r.getTotalRank());
            m.put("points", r.getScore());        // 积分
            m.put("isRecord", Boolean.TRUE.equals(r.getIsRecord()));
            m.put("heatRank", r.getHeatRank());
            m.put("heat", r.getHeat());
            m.put("lane", r.getLane());
            m.put("round", r.getRound());
            m.put("status", r.getStatus());
            m.put("remark", r.getRemark());
            m.put("meetName", r.getMeet() != null ? r.getMeet().getName() : currentMeetName());
            return m;
        }).collect(Collectors.toList());

        return ApiResponse.success(list);
    }

    // ==================== 内部 ====================

    private String currentMeetName() {
        return meetScopeService.currentMeetName().orElse("");
    }

    private List<Registration> myRegistrations(Long athleteId, Long meetId) {
        List<Registration> all = meetId == null
                ? registrationRepository.findByAthleteId(athleteId)
                : registrationRepository.findByMeetId(meetId);
        return all.stream()
                .filter(r -> r.getAthlete() != null && athleteId.equals(r.getAthlete().getId()))
                .filter(r -> meetId == null || (r.getMeet() != null && meetId.equals(r.getMeet().getId())))
                .toList();
    }

    private List<Result> myResults(Long athleteId, Long meetId) {
        List<Result> all = meetId == null
                ? resultRepository.findByAthleteId(athleteId)
                : resultRepository.findByMeetId(meetId);
        return all.stream()
                .filter(r -> r.getAthlete() != null && athleteId.equals(r.getAthlete().getId()))
                .filter(r -> meetId == null || (r.getMeet() != null && meetId.equals(r.getMeet().getId())))
                .sorted(Comparator.comparing(Result::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    private Map<Long, Long> registrationCountByEvent(Long meetId) {
        List<Registration> regs = meetId == null
                ? registrationRepository.findAll()
                : registrationRepository.findByMeetId(meetId);
        return regs.stream()
                .filter(r -> r.getEvent() != null && !"withdrawn".equals(r.getStatus()))
                .collect(Collectors.groupingBy(r -> r.getEvent().getId(), Collectors.counting()));
    }

    /** 用已审核报名的项目与赛程表联查，产出带真实天次 / 时段 / 场地 / 轮次的赛程条目。 */
    private List<Map<String, Object>> buildSchedules(Long athleteId, Long meetId, List<Registration> regs) {
        List<Registration> approved = regs.stream()
                .filter(r -> "approved".equals(r.getStatus()) && r.getEvent() != null)
                .toList();
        if (approved.isEmpty()) return List.of();

        List<Long> eventIds = approved.stream().map(r -> r.getEvent().getId()).distinct().toList();
        Map<Long, Registration> regByEvent = new LinkedHashMap<>();
        for (Registration r : approved) regByEvent.putIfAbsent(r.getEvent().getId(), r);

        List<Arrangement> arrs = arrangementRepository.findByEventIdsAndAthleteId(eventIds, athleteId).stream()
                .filter(a -> meetId == null || (a.getMeetId() != null && meetId.equals(a.getMeetId())))
                .sorted(Comparator
                        .comparingLong((Arrangement a) -> a.getEvent() == null ? 0L : a.getEvent().getId())
                        .thenComparing(Arrangement::getHeat, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Arrangement::getLane, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        List<EventSchedule> schedules = meetId == null
                ? eventScheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc()
                : eventScheduleRepository.findByMeetIdOrderByDayAscSortOrderAscStartTimeAsc(meetId);
        Map<Long, List<EventSchedule>> schedByEvent = schedules.stream()
                .filter(s -> s.getEvent() != null)
                .collect(Collectors.groupingBy(s -> s.getEvent().getId()));

        List<Map<String, Object>> out = new ArrayList<>();
        for (Arrangement arr : arrs) {
            Event ev = arr.getEvent();
            if (ev == null) continue;
            Registration reg = regByEvent.get(ev.getId());
            EventSchedule es = pickSchedule(schedByEvent.getOrDefault(ev.getId(), List.of()), arr);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", arr.getId());
            m.put("eventId", ev.getId());
            m.put("eventName", ev.getName());
            m.put("eventType", reg != null ? ev.getCategory() : "");
            m.put("gender", reg != null ? ev.getGenderLimit() : "");
            m.put("heat", arr.getHeat());
            m.put("laneNumber", arr.getLane());
            m.put("position", arr.getPosition());
            m.put("round", arr.getRound() == null ? "final" : arr.getRound());
            m.put("day", es != null ? es.getDay() : null);
            m.put("date", es != null ? es.getScheduleDate() : null);
            m.put("timeSlot", es != null ? es.getTimeSlot() : null);
            m.put("startTime", es != null ? es.getStartTime() : null);
            m.put("endTime", es != null ? es.getEndTime() : null);
            m.put("time", formatTime(es));
            m.put("venue", es != null ? es.getVenue() : null);
            m.put("location", es != null ? es.getVenue() : null);
            out.add(m);
        }
        return out;
    }

    /** 优先匹配同赛次同年级，其次同赛次，最后该项目首条赛程。 */
    private static EventSchedule pickSchedule(List<EventSchedule> list, Arrangement arr) {
        if (list == null || list.isEmpty()) return null;
        String round = arr.getRound() == null ? "final" : arr.getRound();
        String grade = arr.getGrade();
        for (EventSchedule s : list) {
            String sr = s.getRound() == null ? "final" : s.getRound();
            if (round.equals(sr) && Objects.equals(grade, s.getGrade())) return s;
        }
        for (EventSchedule s : list) {
            String sr = s.getRound() == null ? "final" : s.getRound();
            if (round.equals(sr)) return s;
        }
        return list.get(0);
    }

    private static String formatTime(EventSchedule s) {
        if (s == null) return null;
        StringBuilder sb = new StringBuilder();
        if (s.getDay() != null) sb.append("第 ").append(s.getDay()).append(" 天");
        if (s.getScheduleDate() != null && !s.getScheduleDate().isBlank()) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(s.getScheduleDate());
        }
        if (s.getTimeSlot() != null && !s.getTimeSlot().isBlank()) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(s.getTimeSlot());
        }
        if (s.getStartTime() != null && !s.getStartTime().isBlank()) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(s.getStartTime());
            if (s.getEndTime() != null && !s.getEndTime().isBlank()) sb.append('-').append(s.getEndTime());
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private Long getCurrentAthleteId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof JwtUserDetails userDetails) {
            String username = userDetails.getUsername();
            Athlete a = athleteRepository.findByStudentId(username).orElse(null);
            if (a != null) return a.getId();
            throw new IllegalArgumentException("当前用户未关联运动员(学号=" + username + ")");
        }
        throw new IllegalArgumentException("未登录");
    }
}
