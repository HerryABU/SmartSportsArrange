package com.sports.service.excel.importing.rows;
import com.sports.common.util.Grades;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.entity.registration.Registration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.registration.RegistrationRepository;

import java.util.List;
import java.util.Map;

import static com.sports.service.excel.importing.support.ExcelParseUtils.*;

/**
 * 运动员/班级/名单/报名合并等行处理器（athlete、class、roster、signup、athlete_signup）。
 *
 * <p>从 {@code ExcelService} 拆出的行处理器组；分发入口仍在 {@code ExcelService.processRow}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AthleteRowsProcessor {

    private final AthleteRepository athleteRepository;
    private final ClassInfoRepository classInfoRepository;
    private final EventRepository eventRepository;
    private final RegistrationRepository registrationRepository;

    public void processAthleteRow(Map<String, String> v) {
        String name = v.get("name");
        if (name == null) throw new RuntimeException("姓名为空");

        // 班级缺失时按 (年级, 班级) 自动创建（与全名单表 / 合一表同口径）——
        // 否则「只导名单、没先导班级表」会让整张名单因「班级不存在」全行失败。
        ClassInfo classInfo = resolveOrCreateClass(trimToNull(v.get("grade")), trimToNull(v.get("className")));

        String gender = mapGender(v.get("gender"));

        Athlete athlete = Athlete.builder()
                .name(name).gender(gender)
                .grade(v.get("grade"))
                .classInfo(classInfo)
                .number(v.get("number"))
                .studentId(v.get("studentId"))
                .idCard(v.get("idCard"))
                .emergencyContact(v.get("emergencyContact"))
                .emergencyPhone(v.get("emergencyPhone") != null ? v.get("emergencyPhone") : v.get("phone"))
                .healthStatus(v.get("healthStatus"))
                .remark(v.get("remark"))
                .status("normal").build();

        if (v.get("birthDate") != null) {
            try { athlete.setBirthDate(java.time.LocalDate.parse(v.get("birthDate"))); }
            catch (Exception e) { log.warn("日期格式错误: {}", v.get("birthDate")); }
        }

        athleteRepository.save(athlete);
    }

    public void processClassRow(Map<String, String> v) {
        // 兼容两种写法：「班级名称」（模板表头）与「班级」（口语表头）。自动映射到 className 时也能落库，
        // 否则会出现「表头认得出、处理器认不出」的静默丢字段。
        String raw = v.get("name") != null ? v.get("name") : v.get("className");
        if (raw == null) throw new RuntimeException("班级名称为空");
        String name = Grades.normClassName(raw);
        if (name == null || name.isBlank()) name = raw.trim();
        String key = Grades.classKey(name);

        // 模糊查重：「高三年级1班」与「高三1班」视为同一班级，避免重复建班
        boolean dup = classInfoRepository.existsByName(name)
                || (key != null && !key.startsWith("RAW:") && classInfoRepository.findAll().stream()
                        .anyMatch(c -> key.equals(Grades.classKey(c.getName()))));
        if (dup) throw new RuntimeException("班级已存在: " + name);

        String normGrade = Grades.norm(v.get("grade"));
        ClassInfo ci = ClassInfo.builder()
                .name(name).code(v.get("code")).grade(normGrade)
                .gradeOrder(Grades.order(normGrade))
                .teacherName(v.get("teacherName"))
                .isParticipating(true).build();
        classInfoRepository.save(ci);
    }

    public void processRosterRow(Map<String, String> v) {
        String studentId = trimToNull(v.get("studentId"));
        String name = trimToNull(v.get("name"));
        if (studentId == null) throw new RuntimeException("学号不能为空");
        if (name == null) throw new RuntimeException("姓名不能为空");

        String grade = trimToNull(v.get("grade"));
        String className = trimToNull(v.get("className"));
        ClassInfo classInfo = resolveOrCreateClass(grade, className);

        String gender = mapGender(v.get("gender"));
        Athlete athlete = athleteRepository.findByStudentId(studentId).orElse(null);
        if (athlete == null) {
            athlete = Athlete.builder()
                    .name(name).gender(gender).grade(grade).classInfo(classInfo)
                    .studentId(studentId).status("normal").build();
        } else {
            athlete.setName(name);
            athlete.setGender(gender);
            athlete.setGrade(grade);
            athlete.setClassInfo(classInfo);
            athlete.setStudentId(studentId);
            athlete.setStatus("normal");
        }
        athleteRepository.save(athlete);
    }

    public void processSignupRow(Map<String, String> v) {
        String eventRef = trimToNull(v.get("eventCode"));
        if (eventRef == null) throw new RuntimeException("项目不能为空（填项目编码或名称）");
        Event event = eventRepository.findByCode(eventRef.trim())
                .orElseGet(() -> eventRepository.findByNameAndIsEnabledTrue(eventRef.trim()).orElse(null));
        if (event == null) throw new RuntimeException("项目不存在: " + eventRef);

        // 定位运动员：优先学号，其次 姓名+班级
        Athlete athlete = null;
        String studentId = trimToNull(v.get("studentId"));
        if (studentId != null) athlete = athleteRepository.findByStudentId(studentId).orElse(null);
        if (athlete == null) {
            String name = trimToNull(v.get("name"));
            String className = trimToNull(v.get("className"));
            if (name == null) throw new RuntimeException("姓名或学号至少一项用于定位运动员");
            List<Athlete> cands = athleteRepository.findByName(name);
            if (className != null) {
                cands = cands.stream()
                        .filter(a -> a.getClassInfo() != null && className.equals(a.getClassInfo().getName()))
                        .collect(java.util.stream.Collectors.toList());
            }
            if (cands.isEmpty()) throw new RuntimeException("运动员不存在: " + name + (className != null ? "(" + className + ")" : ""));
            if (cands.size() > 1) throw new RuntimeException("运动员重名需补充学号以唯一定位: " + name);
            athlete = cands.get(0);
        }

        String teamTag = trimToNull(v.get("teamTag"));
        boolean isTeam = Boolean.TRUE.equals(event.getTeam()) || (event.getTeamMembers() != null && event.getTeamMembers() > 1);
        if (!isTeam && teamTag != null) {
            throw new RuntimeException("个人项目严禁填写组号: " + event.getName() + "（" + athlete.getName() + "）");
        }

        if (registrationRepository.existsByAthleteIdAndEventId(athlete.getId(), event.getId()))
            throw new RuntimeException("该运动员已报名此项目: " + athlete.getName() + " / " + event.getName());

        Registration reg = Registration.builder()
                .athlete(athlete).event(event)
                .team(isTeam)
                .teamTag(teamTag)
                .status("approved")
                .source("offline")
                .registrationTime(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
        registrationRepository.save(reg);
    }

    public void processCombinedRow(Map<String, String> v) {
        upsertAthleteFromCombined(v);
        if (trimToNull(v.get("eventCode")) != null) {
            processSignupRow(v);
        }
    }

    public Athlete upsertAthleteFromCombined(Map<String, String> v) {
        String studentId = trimToNull(v.get("studentId"));
        String number = trimToNull(v.get("number"));
        Athlete athlete = null;
        if (studentId != null) athlete = athleteRepository.findByStudentId(studentId).orElse(null);
        if (athlete == null && number != null) athlete = athleteRepository.findByNumber(number).orElse(null);

        String name = trimToNull(v.get("name"));
        if (name == null) throw new RuntimeException("姓名为空");

        if (athlete == null) {
            ClassInfo classInfo = resolveOrCreateClass(v.get("grade"), v.get("className"));
            athlete = Athlete.builder()
                    .name(name).gender(mapGender(v.get("gender")))
                    .grade(trimToNull(v.get("grade"))).classInfo(classInfo)
                    .studentId(studentId).number(number)
                    .status("normal").build();
            return athleteRepository.save(athlete);
        }

        athlete.setName(name);
        String g = trimToNull(v.get("gender"));
        if (g != null) athlete.setGender(mapGender(g));
        String grade = trimToNull(v.get("grade"));
        if (grade != null) athlete.setGrade(grade);
        ClassInfo ci = resolveOrCreateClass(grade, v.get("className"));
        if (ci != null) athlete.setClassInfo(ci);
        if (studentId != null) athlete.setStudentId(studentId);
        if (number != null) athlete.setNumber(number);
        athlete.setStatus("normal");
        return athleteRepository.save(athlete);
    }

    public ClassInfo resolveOrCreateClass(String grade, String className) {
        if (trimToNull(className) == null) return null;
        String name = Grades.normClassName(className);
        if (name == null || name.isBlank()) name = className.trim();
        String normGrade = Grades.norm(grade);

        ClassInfo ci = null;
        if (normGrade != null) ci = classInfoRepository.findByGradeAndName(normGrade, name).orElse(null);
        if (ci == null) ci = classInfoRepository.findByName(name).orElse(null);
        if (ci == null) {
            // 兜底：按归一化班级键匹配（容忍存量库里「高三年级1班」vs 本次「高三1班」）
            String key = Grades.classKey(name);
            if (key != null && !key.startsWith("RAW:")) {
                ci = classInfoRepository.findAll().stream()
                        .filter(c -> key.equals(Grades.classKey(c.getName())))
                        .findFirst()
                        .orElse(null);
            }
        }
        if (ci == null) {
            String code = name;
            int dup = 1;
            while (classInfoRepository.existsByCode(code)) code = name + "_" + (dup++);
            ci = classInfoRepository.save(ClassInfo.builder()
                    .name(name).code(code).grade(normGrade)
                    .gradeOrder(Grades.order(normGrade))
                    .isParticipating(true).build());
        }
        return ci;
    }
}
