package com.sports.service.student;

import com.alibaba.excel.EasyExcel;
import com.sports.common.web.ApiResponse;
import com.sports.common.util.FileEncoding;
import com.sports.common.util.GenderUtil;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.registration.Registration;
import com.sports.entity.result.Result;
import com.sports.entity.user.User;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.repository.system.SystemConfigRepository;
import com.sports.repository.user.UserRepository;
import com.sports.security.jwt.JwtUserDetails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.sports.controller.student.ClassTeacherController;
import com.sports.service.athlete.NumberRuleService;
import com.sports.service.meet.MeetScopeService;

/**
 * 班主任端业务逻辑（M1 修复：从 ClassTeacherController 抽取，避免 Controller 越层 + @Transactional 标在 Controller 上）。
 *
 * <p>班主任只能操作自己绑定的班级。本 Service 承载名单导入 / 运动员管理 / 报名 / 赛程 / 成绩等业务，
 * 事务边界统一收敛在 Service 层。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassTeacherService {

    private final AthleteRepository athleteRepository;
    private final RegistrationRepository registrationRepository;
    private final ArrangementRepository arrangementRepository;
    private final ResultRepository resultRepository;
    private final EventRepository eventRepository;
    private final ClassInfoRepository classInfoRepository;
    private final UserRepository userRepository;
    private final SystemConfigRepository systemConfigRepository;
    private final PasswordEncoder passwordEncoder;
    private final NumberRuleService numberRuleService;
    private final EventScheduleRepository eventScheduleRepository;
    private final MeetScopeService meetScopeService;

    /** 当前届 id（3.0 届隔离口径） */
    private Long currentMeetId() {
        return meetScopeService.currentMeetId();
    }

    /** 只保留当前届的记录；历史无届数据（meet 为 null）在未指定届时保留。 */
    private <T> List<T> filterByMeet(List<T> list, java.util.function.Function<T, com.sports.entity.meet.SportsMeet> meetGetter) {
        Long meetId = currentMeetId();
        if (meetId == null) return list;
        return list.stream()
                .filter(x -> {
                    com.sports.entity.meet.SportsMeet m = meetGetter.apply(x);
                    return m != null && meetId.equals(m.getId());
                })
                .toList();
    }

    // ===== 获取当前班主任绑定的班级列表（按届隔离） =====
    private List<ClassInfo> getMyClasses() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof JwtUserDetails userDetails) {
            List<ClassInfo> all = classInfoRepository.findByTeacherUserId(userDetails.getUserId());
            Long meetId = currentMeetId();
            if (meetId == null) return all;
            List<ClassInfo> scoped = all.stream()
                    .filter(c -> meetId.equals(c.getMeetId()))
                    .toList();
            return scoped.isEmpty() ? all : scoped;
        }
        return List.of();
    }

    private Long getMyClassId() {
        List<ClassInfo> classes = getMyClasses();
        if (classes.isEmpty()) throw new IllegalArgumentException("当前用户未关联班级，请联系管理员绑定");
        return classes.get(0).getId();
    }

    // ===== 导入全班名单 Excel（学号/姓名/性别）→ 自动创建学生账号 + 运动员 =====
    @Transactional
    public ApiResponse<?> importRoster(MultipartFile file, Long classId) {
        Long myClassId = classId != null ? classId : getMyClassId();
        ClassInfo classInfo = classInfoRepository.findById(myClassId)
                .orElseThrow(() -> new RuntimeException("班级不存在"));

        int createdUsers = 0, createdAthletes = 0, skipped = 0;
        List<String> errors = new ArrayList<>();

        List<Map<Integer, String>> rows;
        boolean isCsv = file.getOriginalFilename() != null
                && file.getOriginalFilename().toLowerCase().endsWith(".csv");
        try {
            if (isCsv) {
                // CSV：自动识别 UTF-8/GB18030 等编码，跳过「学号,姓名,性别」表头
                rows = new ArrayList<>();
                String text = FileEncoding.decode(file.getBytes());
                String[] lines = text.split("\r?\n", -1);
                boolean isFirst = true;
                for (String line : lines) {
                    if (line.trim().isEmpty()) continue;
                    if (isFirst) { isFirst = false; continue; }
                    String[] cols = line.split("[,，]", -1);
                    Map<Integer, String> row = new HashMap<>();
                    for (int i = 0; i < cols.length; i++) row.put(i, cols[i].trim());
                    rows.add(row);
                }
            } else {
                rows = EasyExcel.read(file.getInputStream())
                        .sheet().headRowNumber(1).doReadSync();
            }

            for (int i = 0; i < rows.size(); i++) {
                Map<Integer, String> row = rows.get(i);
                try {
                    String studentId = row.getOrDefault(0, "").trim();  // 学号
                    String name = row.getOrDefault(1, "").trim();         // 姓名
                    String gender = row.getOrDefault(2, "").trim();        // 性别

                    if (studentId.isEmpty() || name.isEmpty()) {
                        skipped++;
                        continue;
                    }

                    // 1. 创建或更新学生用户账号（学号=用户名）
                    User studentUser = userRepository.findByUsername(studentId).orElse(null);
                    if (studentUser == null) {
                        studentUser = User.builder()
                                .username(studentId)
                                .password(passwordEncoder.encode(studentId))
                                .name(name)
                                .role("ROLE_STUDENT")
                                .status("active")
                                .createdAt(LocalDateTime.now())
                                .updatedAt(LocalDateTime.now())
                                .build();
                        userRepository.save(studentUser);
                        createdUsers++;
                    }

                    // 2. 创建运动员记录（如果不存在）
                    if (athleteRepository.findByStudentId(studentId).isEmpty()) {
                        // 按自定义号码簿规则生成号码（保证全局唯一）
                        int seq = 1;
                        String number;
                        do {
                            number = numberRuleService.generateNumber(
                                    Athlete.builder().name(name).gender(mapGender(gender))
                                            .grade(classInfo.getGrade()).classInfo(classInfo).build(),
                                    classInfo, seq++);
                        } while (athleteRepository.findByNumber(number).isPresent());

                        Athlete athlete = Athlete.builder()
                                .name(name)
                                .gender(mapGender(gender))
                                .grade(classInfo.getGrade())
                                .classInfo(classInfo)
                                .studentId(studentId)
                                .number(number)
                                .status("normal")
                                .createdAt(LocalDateTime.now())
                                .updatedAt(LocalDateTime.now())
                                .build();
                        athleteRepository.save(athlete);
                        createdAthletes++;
                    }
                } catch (Exception e) {
                    errors.add("行" + (i + 2) + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("读取Excel失败: " + e.getMessage());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("createdUsers", createdUsers);
        result.put("createdAthletes", createdAthletes);
        result.put("skipped", skipped);
        result.put("errors", errors);
        log.info("导入名单: classId={}, 用户{}个, 运动员{}个", myClassId, createdUsers, createdAthletes);
        return ApiResponse.success("导入完成", result);
    }

    // ===== 手动添加单个运动员（学号/姓名/性别）→ 自动创建学生账号 + 运动员 =====
    @Transactional
    public ApiResponse<?> addAthlete(Map<String, Object> body) {
        String studentId = String.valueOf(body.getOrDefault("studentId", "")).trim();
        String name = String.valueOf(body.getOrDefault("name", "")).trim();
        String gender = mapGender(String.valueOf(body.getOrDefault("gender", "")).trim());
        if (studentId.isEmpty() || name.isEmpty()) {
            throw new RuntimeException("学号与姓名不能为空");
        }
        Long classId = getMyClassId();
        ClassInfo classInfo = classInfoRepository.findById(classId)
                .orElseThrow(() -> new RuntimeException("班级不存在，请先绑定班级"));

        if (athleteRepository.findByStudentId(studentId).isPresent()) {
            throw new RuntimeException("该学号已存在（" + studentId + "），请勿重复添加");
        }
        if (userRepository.findByUsername(studentId).isEmpty()) {
            userRepository.save(User.builder()
                    .username(studentId)
                    .password(passwordEncoder.encode(studentId))
                    .name(name)
                    .role("ROLE_STUDENT")
                    .status("active")
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build());
        }
        int seq = 1;
        String number;
        do {
            number = numberRuleService.generateNumber(
                    Athlete.builder().name(name).gender(gender)
                            .grade(classInfo.getGrade()).classInfo(classInfo).build(),
                    classInfo, seq++);
        } while (athleteRepository.findByNumber(number).isPresent());

        Athlete athlete = athleteRepository.save(Athlete.builder()
                .name(name)
                .gender(gender)
                .grade(classInfo.getGrade())
                .classInfo(classInfo)
                .studentId(studentId)
                .number(number)
                .status("normal")
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        log.info("班主任手动添加运动员: classId={}, studentId={}, name={}", classId, studentId, name);
        return ApiResponse.success("添加成功", athlete);
    }

    // ===== 获取本班运动员列表 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> athletes(int page, int size) {
        Long classId = getMyClassId();
        List<Athlete> all = athleteRepository.findByClassInfoId(classId);
        int from = (page - 1) * size;
        int to = Math.min(from + size, all.size());
        List<Athlete> pageList = all.subList(Math.min(from, all.size()), to);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", pageList);
        result.put("total", all.size());
        return ApiResponse.success(result);
    }

    // ===== 仪表盘 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> dashboard() {
        Long classId = getMyClassId();
        ClassInfo ci = classInfoRepository.findById(classId).orElse(null);
        List<Athlete> athletes = athleteRepository.findByClassInfoId(classId);

        long athleteCount = athletes.size();
        List<Long> athleteIds = athletes.stream().map(Athlete::getId).toList();
        List<Registration> classRegs = athleteIds.isEmpty() ? List.of()
                : filterByMeet(registrationRepository.findByAthleteIdIn(athleteIds), Registration::getMeet);
        long approvedCount = classRegs.stream().filter(r -> "approved".equals(r.getStatus())).count();
        long awardCount = athleteIds.isEmpty() ? 0
                : filterByMeet(resultRepository.findByAthleteIdIn(athleteIds), Result::getMeet).stream()
                .filter(r -> r.getTotalRank() != null && r.getTotalRank() <= 3).count();

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("athleteCount", athleteCount);
        stats.put("className", ci != null ? ci.getName() : "");
        stats.put("registrationCount", (long) classRegs.size());
        stats.put("approvedCount", approvedCount);
        stats.put("awardCount", awardCount);

        List<Map<String, Object>> regList = classRegs.stream()
                .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt())).limit(10)
                .map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", r.getId());
                    m.put("athleteName", r.getAthlete().getName());
                    m.put("eventName", r.getEvent().getName());
                    m.put("status", r.getStatus());
                    m.put("createdAt", r.getCreatedAt());
                    return m;
                }).collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("stats", stats);
        result.put("registrations", regList);
        result.put("schedules", getSchedules(classId));
        return ApiResponse.success(result);
    }

    private List<Map<String, Object>> getSchedules(Long classId) {
        List<Map<String, Object>> list = new ArrayList<>();
        List<Athlete> athletes = athleteRepository.findByClassInfoId(classId);
        if (athletes.isEmpty()) return list;

        List<Long> athleteIds = athletes.stream().map(Athlete::getId).toList();
        Map<Long, String> athleteNames = athletes.stream()
                .collect(Collectors.toMap(Athlete::getId, Athlete::getName, (a, b) -> a));

        List<Registration> approvedRegs = filterByMeet(
                registrationRepository.findActiveByAthleteIdIn(athleteIds), Registration::getMeet).stream()
                .filter(r -> "approved".equals(r.getStatus()) && r.getEvent() != null)
                .toList();

        Map<Long, List<Registration>> regsByAthlete = approvedRegs.stream()
                .collect(Collectors.groupingBy(r -> r.getAthlete().getId()));

        Long meetId = currentMeetId();
        List<Arrangement> allArrs = arrangementRepository.findByClassId(classId).stream()
                .filter(a -> meetId == null || (a.getMeetId() != null && meetId.equals(a.getMeetId())))
                .toList();
        List<EventSchedule> schedules = meetId == null
                ? eventScheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc()
                : eventScheduleRepository.findByMeetIdOrderByDayAscSortOrderAscStartTimeAsc(meetId);
        Map<Long, List<EventSchedule>> schedByEvent = schedules.stream()
                .filter(s -> s.getEvent() != null)
                .collect(Collectors.groupingBy(s -> s.getEvent().getId()));

        for (Athlete a : athletes) {
            List<Registration> aRegs = regsByAthlete.getOrDefault(a.getId(), List.of());
            for (Registration r : aRegs) {
                for (Arrangement arr : allArrs) {
                    if (arr.getEvent() != null
                            && arr.getEvent().getId().equals(r.getEvent().getId())
                            && arr.getAthlete() != null && arr.getAthlete().getId().equals(a.getId())) {
                        Event ev = arr.getEvent();
                        EventSchedule es = pickSchedule(schedByEvent.getOrDefault(ev.getId(), List.of()), arr);
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("eventName", ev.getName());
                        m.put("athleteName", athleteNames.get(a.getId()));
                        m.put("heat", arr.getHeat());
                        m.put("laneNumber", arr.getLane());
                        m.put("position", arr.getPosition());
                        m.put("eventType", ev.getCategory() != null ? ev.getCategory() : "");
                        m.put("gender", ev.getGenderLimit() != null ? ev.getGenderLimit() : "");
                        m.put("round", arr.getRound() == null ? "final" : arr.getRound());
                        m.put("day", es != null ? es.getDay() : null);
                        m.put("date", es != null ? es.getScheduleDate() : null);
                        m.put("timeSlot", es != null ? es.getTimeSlot() : null);
                        m.put("startTime", es != null ? es.getStartTime() : null);
                        m.put("endTime", es != null ? es.getEndTime() : null);
                        m.put("time", formatTime(es));
                        m.put("location", es != null ? es.getVenue() : null);
                        list.add(m);
                    }
                }
            }
        }
        return list;
    }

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

    // ===== 为运动员报名项目 =====
    @Transactional
    public ApiResponse<?> registerAthlete(Map<String, Object> body) {
        Object athleteIdObj = body.get("athleteId");
        Object eventIdObj = body.get("eventId");
        if (athleteIdObj == null || eventIdObj == null) {
            throw new RuntimeException("缺少运动员ID或项目ID");
        }
        Long athleteId = athleteIdObj instanceof Number n ? n.longValue() : Long.parseLong(athleteIdObj.toString());
        Long eventId = eventIdObj instanceof Number n ? n.longValue() : Long.parseLong(eventIdObj.toString());

        Athlete athlete = athleteRepository.findById(athleteId)
                .orElseThrow(() -> new RuntimeException("运动员不存在"));
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new RuntimeException("项目不存在"));

        // 性别检查（归一化：兼容 男子组/M、女子组/F 双轨写法）
        if (!GenderUtil.matches(event.getGenderLimit(), athlete.getGender())) {
            throw new RuntimeException("性别不符合项目要求");
        }

        // 本届报名口径：跨届旧报名不占用本届名额、也不构成重复报名
        Long meetId = currentMeetId();
        List<Registration> currentRegs = filterByMeet(
                registrationRepository.findByAthleteId(athleteId), Registration::getMeet);

        // 每人最多N项（体育老师可配置，默认3）
        int maxPerAthlete = getConfigInt("maxEventsPerAthlete", 3);
        long athleteRegCount = currentRegs.stream()
                .filter(r -> !"withdrawn".equals(r.getStatus())).count();
        if (athleteRegCount >= maxPerAthlete)
            throw new RuntimeException("该运动员已报满" + maxPerAthlete + "项");

        // 每班每项最多N人：项目自带「每班人数限制」优先，否则回退体育老师可配置项（默认3）
        int globalCap = getConfigInt("maxAthletesPerEvent", 3);
        int classCap = (event.getMaxPerClass() != null && event.getMaxPerClass() > 0)
                ? event.getMaxPerClass() : globalCap;
        long classEventCount = registrationRepository.findByMeetId(meetId == null ? -1L : meetId).stream()
                .filter(r -> r.getAthlete() != null && r.getAthlete().getClassInfo() != null
                        && athlete.getClassInfo().getId().equals(r.getAthlete().getClassInfo().getId())
                        && r.getEvent() != null && eventId.equals(r.getEvent().getId())
                        && !"withdrawn".equals(r.getStatus()))
                .count();
        if (classEventCount >= classCap)
            throw new RuntimeException("该班级本项目报名已达上限(" + classCap + "人)");

        // 重复报名（团队项目按「运动员×项目×团队标识号」区分不同队伍）
        String teamTag = body.get("teamTag") != null ? String.valueOf(body.get("teamTag")).trim() : "";
        if (teamTag.isEmpty()) teamTag = null;
        boolean isTeamEvent = Boolean.TRUE.equals(event.getTeam());
        final String normalizedTeamTag = teamTag;
        boolean exists = currentRegs.stream().anyMatch(r -> r.getEvent() != null
                && eventId.equals(r.getEvent().getId())
                && !"withdrawn".equals(r.getStatus())
                && (!isTeamEvent || Objects.equals(normalizedTeamTag, r.getTeamTag())));
        if (exists) {
            throw new RuntimeException(isTeamEvent
                    ? "该运动员已报名此项目的该队伍(" + (teamTag == null ? "默认" : teamTag) + ")"
                    : "该运动员已报名此项目");
        }

        Registration reg = Registration.builder()
                .athlete(athlete).event(event).status("pending").source("onsite")
                .team(Boolean.TRUE.equals(event.getTeam()))
                .teamTag(teamTag)
                .registrationTime(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
        registrationRepository.save(reg);

        log.info("班主任现场报名(待审核): athlete={}, event={}", athlete.getName(), event.getName());
        return ApiResponse.success("报名已提交，等待体育老师审核", reg);
    }

    // ===== 取消报名 =====
    @Transactional
    public ApiResponse<?> cancelRegistration(Long id) {
        Registration reg = registrationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("报名记录不存在"));
        reg.setStatus("withdrawn");
        reg.setUpdatedAt(LocalDateTime.now());
        registrationRepository.save(reg);
        return ApiResponse.success("已取消", null);
    }

    // ===== 报名列表 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> registrations() {
        Long classId = getMyClassId();
        List<Athlete> athletes = athleteRepository.findByClassInfoId(classId);
        if (athletes.isEmpty()) {
            return ApiResponse.success(Map.of("records", List.of(), "total", 0));
        }

        List<Long> athleteIds = athletes.stream().map(Athlete::getId).toList();
        Map<Long, Athlete> athleteMap = athletes.stream()
                .collect(Collectors.toMap(Athlete::getId, a -> a, (a, b) -> a));
        List<Registration> allRegs = filterByMeet(
                registrationRepository.findByAthleteIdIn(athleteIds), Registration::getMeet);

        List<Map<String, Object>> allRegMaps = allRegs.stream().map(r -> {
            Athlete a = athleteMap.get(r.getAthlete().getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("athleteName", a != null ? a.getName() : "");
            m.put("className", a != null && a.getClassInfo() != null ? a.getClassInfo().getName() : "");
            m.put("grade", a != null ? a.getGrade() : "");
            m.put("eventName", r.getEvent().getName());
            m.put("eventType", r.getEvent().getCategory());
            m.put("status", r.getStatus());
            m.put("teamTag", r.getTeamTag());
            m.put("createdAt", r.getCreatedAt());
            return m;
        }).collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", allRegMaps);
        result.put("total", allRegMaps.size());
        return ApiResponse.success(result);
    }

    // ===== 导出报名表 =====
    @Transactional(readOnly = true)
    public void exportRegistrations(HttpServletResponse response) throws IOException {
        Long classId = getMyClassId();
        ClassInfo ci = classInfoRepository.findById(classId).orElse(null);
        String className = ci != null ? ci.getName() : "班级";
        List<Athlete> athletes = athleteRepository.findByClassInfoId(classId);

        List<List<String>> data = new ArrayList<>();
        data.add(List.of("学号", "姓名", "性别", "报名项目", "项目类型", "队伍", "状态"));

        List<Long> athleteIds = athletes.stream().map(Athlete::getId).toList();
        List<Registration> allRegs = athleteIds.isEmpty() ? List.of()
                : filterByMeet(registrationRepository.findByAthleteIdIn(athleteIds), Registration::getMeet);
        Map<Long, List<Registration>> regsByAthlete = allRegs.stream()
                .collect(Collectors.groupingBy(r -> r.getAthlete().getId()));

        for (Athlete a : athletes) {
            List<Registration> regs = regsByAthlete.getOrDefault(a.getId(), List.of());
            if (regs.isEmpty()) {
                data.add(List.of(
                        a.getStudentId() != null ? a.getStudentId() : "",
                        a.getName(),
                        "M".equals(a.getGender()) ? "男" : "F".equals(a.getGender()) ? "女" : "",
                        "未报名", "", "", ""
                ));
            } else {
                for (Registration r : regs) {
                    data.add(List.of(
                            a.getStudentId() != null ? a.getStudentId() : "",
                            a.getName(),
                            "M".equals(a.getGender()) ? "男" : "F".equals(a.getGender()) ? "女" : "",
                            r.getEvent().getName(),
                            r.getEvent().getCategory(),
                            r.getTeamTag() != null ? r.getTeamTag() : "",
                            "withdrawn".equals(r.getStatus()) ? "已取消" : "approved".equals(r.getStatus()) ? "已通过" : "待审核"
                    ));
                }
            }
        }

        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("UTF-8");
        String filename = URLEncoder.encode(className + "报名表.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + filename);

        EasyExcel.write(response.getOutputStream())
                .sheet(className + "报名表")
                .doWrite(data);
    }

    // ===== 赛程查看 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> schedule() {
        return ApiResponse.success(getSchedules(getMyClassId()));
    }

    // ===== 成绩查看 =====
    @Transactional(readOnly = true)
    public ApiResponse<?> results() {
        Long classId = getMyClassId();
        List<Athlete> athletes = athleteRepository.findByClassInfoId(classId);
        if (athletes.isEmpty()) {
            return ApiResponse.success(Map.of("records", List.of(), "summary", Map.of("totalPoints", 0, "medalCount", 0, "goldCount", 0, "silverCount", 0, "bronzeCount", 0)));
        }

        List<Long> athleteIds = athletes.stream().map(Athlete::getId).toList();
        Map<Long, Athlete> athleteMap = athletes.stream()
                .collect(Collectors.toMap(Athlete::getId, a -> a, (a, b) -> a));
        List<Result> allResults = filterByMeet(resultRepository.findByAthleteIdIn(athleteIds), Result::getMeet);

        List<Map<String, Object>> list = new ArrayList<>();
        double totalPoints = 0;
        int gold = 0, silver = 0, bronze = 0;

        for (Result r : allResults) {
            Athlete a = athleteMap.get(r.getAthlete().getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("athleteName", a != null ? a.getName() : "");
            m.put("eventName", r.getEvent().getName());
            m.put("score", r.getRawTime());
            m.put("rank", r.getTotalRank());
            m.put("points", r.getScore());
            m.put("isRecord", Boolean.TRUE.equals(r.getIsRecord()));
            list.add(m);

            if (r.getScore() != null) totalPoints += r.getScore();
            if (r.getTotalRank() != null && r.getTotalRank() == 1) gold++;
            else if (r.getTotalRank() != null && r.getTotalRank() == 2) silver++;
            else if (r.getTotalRank() != null && r.getTotalRank() == 3) bronze++;
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalPoints", totalPoints);
        summary.put("medalCount", gold + silver + bronze);
        summary.put("goldCount", gold);
        summary.put("silverCount", silver);
        summary.put("bronzeCount", bronze);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", list);
        result.put("summary", summary);
        return ApiResponse.success(result);
    }

    // ===== 可用项目列表（供班主任报名使用） =====
    @Transactional(readOnly = true)
    public ApiResponse<?> events() {
        return ApiResponse.success(eventRepository.findByIsEnabledTrueOrderBySortOrderAsc());
    }

    private static String mapGender(String v) {
        if (v == null) return null;
        return switch (v.trim()) {
            case "男","M","m" -> "M";
            case "女","F","f" -> "F";
            default -> v.trim();
        };
    }

    /** 从系统配置读取整数值，不存在则返回默认值 */
    private int getConfigInt(String key, int defaultValue) {
        return systemConfigRepository.findByConfigKey(key)
                .map(c -> {
                    try { return Integer.parseInt(c.getConfigValue()); }
                    catch (NumberFormatException e) { return defaultValue; }
                })
                .orElse(defaultValue);
    }
}
