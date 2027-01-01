package com.sports.service.excel.exporting;

import com.alibaba.excel.EasyExcel;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventReferee;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.referee.Referee;
import com.sports.entity.result.Result;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRefereeRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.referee.RefereeRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Excel 导出服务：运动员名单、道次表、秩序册、成绩册。
 *
 * <p>从 {@code ExcelService} 拆出，导出只读查询与写响应流，不再与导入流程共处一个上帝类。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelExportService {

    private static final ObjectMapper OB_MAPPER = new ObjectMapper();

    private final AthleteRepository athleteRepository;
    private final RegistrationRepository registrationRepository;
    private final ResultRepository resultRepository;
    private final EventRepository eventRepository;
    private final ClassInfoRepository classInfoRepository;
    private final ArrangementRepository arrangementRepository;
    private final EventScheduleRepository scheduleRepository;
    private final EventRefereeRepository eventRefereeRepository;
    private final RefereeRepository refereeRepository;

    // ==================== 导出 ====================

    /** 导出运动员 */
    public void exportAthletes(HttpServletResponse response) {
        List<Athlete> list = athleteRepository.findAll();
        setExcelResponse(response, "运动员信息_" + dateStr() + ".xlsx");
        try (OutputStream out = response.getOutputStream()) {
            List<List<String>> data = new ArrayList<>();
            data.add(List.of("姓名","性别","年级","班级","学号","号码布编号","身份证号",
                    "出生日期","紧急联系人","紧急联系电话","健康状况","备注"));
            for (Athlete a : list) {
                data.add(List.of(
                    n(a.getName()), mapGenderToCn(a.getGender()), n(a.getGrade()),
                    a.getClassInfo() != null ? n(a.getClassInfo().getName()) : "",
                    n(a.getStudentId()), n(a.getNumber()), n(a.getIdCard()),
                    a.getBirthDate() != null ? a.getBirthDate().toString() : "",
                    n(a.getEmergencyContact()), n(a.getEmergencyPhone()),
                    n(a.getHealthStatus()), n(a.getRemark())));
            }
            List<List<String>> head = data.get(0).stream().map(List::of).collect(Collectors.toList());
            EasyExcel.write(out).head(head).sheet("运动员信息").doWrite(data.subList(1, data.size()));
        } catch (IOException e) {
            throw new RuntimeException("导出失败: " + e.getMessage());
        }
        log.info("导出运动员信息: 共{}条", list.size());
    }

    /** 导出道次表 */
    public void exportArrangement(Long eventId, HttpServletResponse response) {
        List<Arrangement> arrangements = arrangementRepository.findByEventIdOrderByHeatAscLaneAsc(eventId);
        String eventName = arrangements.isEmpty() ? "未知" : arrangements.get(0).getEvent().getName();
        setExcelResponse(response, eventName + "_道次表_" + dateStr() + ".xlsx");
        List<List<String>> data = new ArrayList<>();
        data.add(List.of("组号","道次","运动员姓名","号码簿","班级","年级","性别"));
        for (Arrangement a : arrangements) {
            Athlete ath = a.getAthlete();
            data.add(List.of(String.valueOf(a.getHeat()), String.valueOf(a.getLane()),
                    n(ath.getName()), n(ath.getNumber()),
                    ath.getClassInfo() != null ? n(ath.getClassInfo().getName()) : "",
                    n(ath.getGrade()), mapGenderToCn(ath.getGender())));
        }
        try (OutputStream out = response.getOutputStream()) {
            List<List<String>> head = data.get(0).stream().map(List::of).collect(Collectors.toList());
            EasyExcel.write(out).head(head).sheet("道次表").doWrite(data.subList(1, data.size()));
        } catch (IOException e) {
            throw new RuntimeException("导出失败: " + e.getMessage());
        }
    }

    /** 导出秩序册Excel：竞赛日程 / 分组道次名单 / 项目列表 / 参赛班级 */
    @Transactional(readOnly = true)
    public void exportOrderBook(HttpServletResponse response) {
        List<Event> events = eventRepository.findByIsEnabledTrueOrderBySortOrderAsc();
        List<ClassInfo> classes = classInfoRepository.findByIsParticipatingTrue();
        // B03/U03 + B04/U04：参赛运动员集合（已审核报名），用于「参赛班级人数」「号码对照表仅含参赛」
        Set<Long> participantIds = registrationRepository.findByStatus("approved").stream()
                .map(r -> r.getAthlete() != null ? r.getAthlete().getId() : null)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, Long> participantCountByClass = new LinkedHashMap<>();
        for (Athlete p : athleteRepository.findAllById(participantIds)) {
            if (p.getDeletedAt() != null || p.getClassInfo() == null) continue;
            participantCountByClass.merge(p.getClassInfo().getId(), 1L, Long::sum);
        }
        // 裁判分配查找表：key=eventId|grade|gender|round|heat → 裁判姓名串（分组道次名单挂载用）
        Map<Long, Referee> refMapAll = refereeRepository.findAll().stream()
                .collect(Collectors.toMap(Referee::getId, r -> r, (a, b) -> a));
        Map<String, String> refByHeat = new HashMap<>();
        for (EventReferee er : eventRefereeRepository.findAll()) {
            if (er.getEvent() == null) continue;
            List<Long> ids = parseRefIds(er.getRefereeIds());
            String names = ids.stream()
                    .map(id -> refMapAll.get(id) != null ? refMapAll.get(id).getName() : "未知")
                    .collect(Collectors.joining("、"));
            String key = er.getEvent().getId() + "|" + (er.getGrade() == null ? "" : er.getGrade()) + "|"
                    + (er.getGender() == null ? "" : er.getGender()) + "|"
                    + (er.getRound() == null ? "" : er.getRound()) + "|" + er.getHeat();
            refByHeat.put(key, names);
        }
        setExcelResponse(response, "秩序册_" + dateStr() + ".xlsx");

        try (OutputStream out = response.getOutputStream()) {
            // Sheet1: 竞赛日程
            List<EventSchedule> scheds = scheduleRepository.findByOrderByDayAscSortOrderAscStartTimeAsc();
            List<List<String>> schedData = new ArrayList<>();
            schedData.add(List.of("天次", "日期", "时段", "时间", "项目", "轮次", "性别", "年级", "场地"));
            // U09/B09/B10：预计算含预赛轮的项目，用于区分「决赛」与「直接决赛」
            Set<Long> prelimEventIds = arrangementRepository.findAll().stream()
                    .filter(a -> "preliminary".equals(a.getRound()))
                    .map(a -> a.getEvent() != null ? a.getEvent().getId() : null)
                    .filter(java.util.Objects::nonNull)
                    .collect(Collectors.toSet());
            for (EventSchedule s : scheds) {
                Event se = s.getEvent();
                long seId = se != null && se.getId() != null ? se.getId() : -1L;
                String roundLabel = com.sports.common.util.RoundLabelUtil.label(s.getRound(), prelimEventIds.contains(seId));
                schedData.add(List.of(safe(s.getDay()), safe(s.getScheduleDate()), safe(s.getTimeSlot()),
                        safe(s.getStartTime()) + "~" + safe(s.getEndTime()),
                        se != null ? safe(se.getName()) : "-",
                        roundLabel,
                        se != null ? safe(se.getGenderLimit()) : "-",
                        safe(s.getGrade()), safe(s.getVenue())));
            }

            // Sheet2: 分组道次名单（决赛优先，无决赛用预赛）——U09/B10：新增「轮次」列
            List<List<String>> laneData = new ArrayList<>();
            laneData.add(List.of("项目", "轮次", "性别", "年级", "组次", "道次", "号码", "姓名", "班级", "裁判"));
            for (Event e : events) {
                List<Arrangement> all = arrangementRepository.findByEventId(e.getId());
                if (all.isEmpty()) continue;
                boolean hasPrelim = all.stream().anyMatch(a -> "preliminary".equals(a.getRound()));
                boolean hasFinal = all.stream().anyMatch(a -> "final".equals(a.getRound()));
                List<Arrangement> pool = hasFinal
                        ? all.stream().filter(a -> "final".equals(a.getRound())).collect(Collectors.toList())
                        : all;
                pool.sort(Comparator
                        .comparingInt((Arrangement a) -> a.getHeat() == null ? 0 : a.getHeat())
                        .thenComparingInt(a -> a.getLane() == null ? 0 : a.getLane()));
                for (Arrangement a : pool) {
                    Athlete at = a.getAthlete();
                    if (at == null) continue;
                    String rl = com.sports.common.util.RoundLabelUtil.label(a.getRound(), hasPrelim);
                    String refKey = e.getId() + "|" + (a.getGrade() == null ? "" : a.getGrade()) + "|"
                            + (a.getGender() == null ? "" : a.getGender()) + "|"
                            + (a.getRound() == null ? "" : a.getRound()) + "|" + a.getHeat();
                    laneData.add(List.of(safe(e.getName()), rl, safe(e.getGenderLimit()), safe(a.getGrade()),
                            safe(a.getHeat()), safe(a.getLane()),
                            safe(at.getNumber()), safe(at.getName()),
                            at.getClassInfo() != null ? safe(at.getClassInfo().getName()) : "-",
                            refByHeat.getOrDefault(refKey, "")));
                }
            }

            // Sheet3: 项目列表
            List<List<String>> eventData = new ArrayList<>();
            eventData.add(List.of("序号", "项目编码", "项目名称", "类别", "性别限制", "跑道数", "校纪录"));
            int idx = 1;
            for (Event e : events) {
                eventData.add(List.of(String.valueOf(idx++), n(e.getCode()), n(e.getName()),
                        n(e.getCategory()), n(e.getGenderLimit()),
                        String.valueOf(e.getDefaultLanes() != null ? e.getDefaultLanes() : 8),
                        n(e.getRecord())));
            }

            // Sheet4: 参赛班级
            List<List<String>> classData = new ArrayList<>();
            classData.add(List.of("序号", "班级名称", "年级", "班主任", "学生人数"));
            idx = 1;
            for (ClassInfo c : classes) {
                // B03/U03：人数取「本班参赛运动员数」（按报名审核统计），班主任优先班级登记名、缺失回退绑定账号
                String teacher = c.getTeacherName() != null && !c.getTeacherName().isBlank() ? c.getTeacherName().trim()
                        : (c.getTeacherUser() != null
                            ? (c.getTeacherUser().getName() != null && !c.getTeacherUser().getName().isBlank()
                                ? c.getTeacherUser().getName().trim()
                                : n(c.getTeacherUser().getUsername()))
                            : "-");
                classData.add(List.of(String.valueOf(idx++), n(c.getName()), n(c.getGrade()),
                        teacher, String.valueOf(participantCountByClass.getOrDefault(c.getId(), 0L))));
            }

            com.alibaba.excel.ExcelWriter writer = EasyExcel.write(out).build();
            writer.write(schedData.subList(1, schedData.size()),
                    EasyExcel.writerSheet(0, "竞赛日程").head(schedData.get(0).stream().map(List::of).collect(Collectors.toList())).build());
            writer.write(laneData.subList(1, laneData.size()),
                    EasyExcel.writerSheet(1, "分组道次名单").head(laneData.get(0).stream().map(List::of).collect(Collectors.toList())).build());
            writer.write(eventData.subList(1, eventData.size()),
                    EasyExcel.writerSheet(2, "项目列表").head(eventData.get(0).stream().map(List::of).collect(Collectors.toList())).build());
            writer.write(classData.subList(1, classData.size()),
                    EasyExcel.writerSheet(3, "参赛班级").head(classData.get(0).stream().map(List::of).collect(Collectors.toList())).build());
            writer.finish();
            log.info("导出秩序册: {}个项目, {}个班级, 日程{}条, 道次{}行",
                    events.size(), classes.size(), scheds.size(), laneData.size() - 1);
        } catch (IOException e) {
            throw new RuntimeException("导出秩序册失败: " + e.getMessage());
        }
    }

    /** 导出成绩册Excel */
    @Transactional
    public void exportResultBook(HttpServletResponse response) {
        List<Event> events = eventRepository.findByIsEnabledTrueOrderBySortOrderAsc();
        setExcelResponse(response, "成绩册_" + dateStr() + ".xlsx");

        try (OutputStream out = response.getOutputStream()) {
            com.alibaba.excel.ExcelWriter writer = EasyExcel.write(out).build();

            // 每个项目一个Sheet
            List<List<String>> summaryData = new ArrayList<>();
            summaryData.add(List.of("项目名称","项目编码","参赛人数","第一名","第二名","第三名"));

            for (int i = 0; i < events.size(); i++) {
                Event e = events.get(i);
                List<Result> results = resultRepository.findByEventIdOrderByTotalRankAsc(e.getId());
                if (results.isEmpty()) continue;

                List<List<String>> sheet = new ArrayList<>();
                sheet.add(List.of("排名","运动员","号码簿","班级","年级","成绩","积分","备注"));
                for (Result r : results) {
                    Athlete a = r.getAthlete();
                    sheet.add(List.of(
                        r.getTotalRank() != null ? String.valueOf(r.getTotalRank()) : "-",
                        n(a.getName()), n(a.getNumber()),
                        a.getClassInfo() != null ? n(a.getClassInfo().getName()) : "",
                        n(a.getGrade()),
                        n(r.getRawTime()),
                        r.getScore() != null ? String.format("%.1f", r.getScore()) : "-",
                        Boolean.TRUE.equals(r.getIsRecord()) ? "破纪录" : ""));
                }

                // 汇总
                String gold = "", silver = "", bronze = "";
                for (Result r : results) {
                    if (r.getTotalRank() == null) continue;
                    String athleteStr = n(r.getAthlete().getName()) + "(" + n(r.getRawTime()) + ")";
                    if (r.getTotalRank() == 1) gold = athleteStr;
                    else if (r.getTotalRank() == 2) silver = athleteStr;
                    else if (r.getTotalRank() == 3) bronze = athleteStr;
                }
                summaryData.add(List.of(n(e.getName()), n(e.getCode()),
                        String.valueOf(results.size()), gold, silver, bronze));

                com.alibaba.excel.write.metadata.WriteSheet ws = EasyExcel.writerSheet(i, shortSheetName(e.getName()))
                        .head(sheet.get(0).stream().map(List::of).collect(Collectors.toList())).build();
                writer.write(sheet.subList(1, sheet.size()), ws);
            }

            // 汇总Sheet
            com.alibaba.excel.write.metadata.WriteSheet summarySheet = EasyExcel.writerSheet(events.size(), "成绩汇总")
                    .head(summaryData.get(0).stream().map(List::of).collect(Collectors.toList())).build();
            writer.write(summaryData.subList(1, summaryData.size()), summarySheet);
            writer.finish();
        } catch (IOException e) {
            throw new RuntimeException("导出成绩册失败: " + e.getMessage());
        }
        log.info("导出成绩册: 共{}个项目", events.size());
    }

    /** Sheet名限制31字符 */
    private String shortSheetName(String name) {
        if (name == null) return "Sheet";
        return name.length() > 28 ? name.substring(0, 28) : name;
    }

    // ==================== 工具方法 ====================

    private void setExcelResponse(HttpServletResponse response, String fileName) {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        // U11/B13：导出文件名统一带版本号，便于区分多版本产物
        fileName = com.sports.common.util.ExportNaming.withVersion(fileName);
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        response.setHeader("Content-Disposition",
                "attachment;filename=" + encoded + ";filename*=UTF-8''" + encoded);
    }

    private String dateStr() {
        return LocalDateTime.now().toString().replace(":", "-").substring(0, 19);
    }


    private static String n(String s) { return s != null ? s : ""; }

    private static String safe(Object o) { return o == null ? "" : String.valueOf(o); }

    private static List<Long> parseRefIds(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<Integer> list = OB_MAPPER.readValue(json, new TypeReference<List<Integer>>() {});
            return list.stream().map(Long::valueOf).collect(Collectors.toList());
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String mapGenderToCn(String v) {
        if (v == null) return "";
        return switch (v.trim()) {
            case "M","男","男子" -> "男";
            case "F","女","女子" -> "女";
            default -> v;
        };
    }
}
