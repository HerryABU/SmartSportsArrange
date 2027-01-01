package com.sports.service.clazz;

import com.alibaba.excel.EasyExcel;
import com.sports.entity.clazz.ClassInfo;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.sports.entity.user.User;
import com.sports.repository.user.UserRepository;
import com.sports.service.excel.importing.ExcelService;
import com.sports.service.meet.MeetScopeService;
import com.sports.common.util.Grades;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ClassService {

    private final ClassInfoRepository classInfoRepository;
    private final AthleteRepository athleteRepository;
    private final ExcelService excelService;
    private final com.sports.repository.user.UserRepository userRepository;
    private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    private final MeetScopeService meetScopeService;

    @Transactional(readOnly = true)
    public Page<ClassInfo> list(Pageable pageable, String grade) {
        Specification<ClassInfo> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Long meetId = meetScopeService.currentMeetId();
            if (meetId != null) predicates.add(cb.equal(root.get("meetId"), meetId));
            if (grade != null && !grade.isBlank())
                // 模糊年级：筛「高一」也命中库里存的「高一年级」「10年级」
                predicates.add(root.get("grade").in(Grades.equivalents(grade)));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return classInfoRepository.findAll(spec, pageable);
    }

    /**
     * 班级列表（管理页专用）：支持 年级 + 关键字(班名/编号/班主任) 检索；
     * studentCount 返回该班<b>真实运动员人数</b>（而非手填静态值），便于核对花名册是否齐全。
     */
    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listDetail(Pageable pageable, String grade, String keyword) {
        Specification<ClassInfo> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            Long meetId = meetScopeService.currentMeetId();
            if (meetId != null) predicates.add(cb.equal(root.get("meetId"), meetId));
            if (grade != null && !grade.isBlank())
                predicates.add(root.get("grade").in(Grades.equivalents(grade)));
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim() + "%";
                predicates.add(cb.or(
                        cb.like(root.get("name"), like),
                        cb.like(root.get("code"), like),
                        cb.like(root.get("teacherName"), like)));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<ClassInfo> page = classInfoRepository.findAll(spec, pageable);
        List<Map<String, Object>> rows = page.getContent().stream().map(ci -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ci.getId());
            m.put("name", ci.getName());
            m.put("grade", ci.getGrade());
            m.put("code", ci.getCode());
            m.put("teacherName", ci.getTeacherName());
            m.put("phone", ci.getPhone());
            m.put("isParticipating", ci.getIsParticipating());
            m.put("remark", ci.getRemark());
            m.put("studentCount", athleteRepository.countByClassId(ci.getId()));
            return m;
        }).collect(Collectors.toList());
        return new PageImpl<>(rows, pageable, page.getTotalElements());
    }

    @Transactional(readOnly = true)
    public ClassInfo getById(Long id) {
        return classInfoRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("班级不存在: " + id));
    }

    public ClassInfo create(ClassInfo classInfo) {
        String name = Grades.normClassName(classInfo.getName());
        if (name == null || name.isBlank()) name = classInfo.getName() == null ? null : classInfo.getName().trim();
        classInfo.setName(name);
        String grade = Grades.norm(classInfo.getGrade());
        classInfo.setGrade(grade);
        if (classInfo.getGradeOrder() == null || classInfo.getGradeOrder() == 0) {
            classInfo.setGradeOrder(Grades.order(grade));
        }
        Long meetId = meetScopeService.currentMeetId();
        // 3.0 复合唯一键含 meet_id：查重必须限定本届，否则顺延复制后跨届同名班级会误报重复。
        if (name != null && (existsByNameInMeet(meetId, name) || fuzzyClassExistsInMeet(meetId, name)))
            throw new IllegalArgumentException("班级名称已存在: " + name);
        if (classInfo.getCode() != null && existsByCodeInMeet(meetId, classInfo.getCode()))
            throw new IllegalArgumentException("班级编码已存在: " + classInfo.getCode());

        // 软删行仍占用 (meet_id, name/code) 唯一索引（@SQLRestriction 让 existsBy* 看不见它们），
        // 直接 insert 会撞唯一约束报 500（issue #1）。命中则恢复该行并覆写字段。
        ClassInfo revivable = findRevivableInMeet(meetId, name, classInfo.getCode());
        if (revivable != null) {
            int restored = classInfoRepository.restore(revivable.getId());
            if (restored > 0) {
                ClassInfo target = classInfoRepository.findById(revivable.getId())
                        .orElseThrow(() -> new IllegalStateException("班级恢复失败: " + revivable.getId()));
                copyCreateFields(classInfo, target);
                target.setUpdatedAt(LocalDateTime.now());
                log.info("[class] 复用软删班级 {}（id={}）重建，避免唯一索引冲突", target.getName(), target.getId());
                return classInfoRepository.save(target);
            }
        }
        classInfo.setCreatedAt(LocalDateTime.now());
        classInfo.setUpdatedAt(LocalDateTime.now());
        return classInfoRepository.save(classInfo);
    }

    /** 在<b>本届</b>软删行中找可复用的同名/同编码/同 classKey 班级。 */
    private ClassInfo findRevivableInMeet(Long meetId, String name, String code) {
        String key = name == null ? null : Grades.classKey(name);
        List<ClassInfo> rows = meetId == null
                ? classInfoRepository.findAllIncludingDeleted()
                : classInfoRepository.findAllIncludingDeletedByMeetId(meetId);
        for (ClassInfo c : rows) {
            if (c.getDeletedAt() == null) continue;
            if (name != null && name.equals(c.getName())) return c;
            if (code != null && code.equals(c.getCode())) return c;
            if (key != null && !key.startsWith("RAW:") && key.equals(Grades.classKey(c.getName()))) return c;
        }
        return null;
    }

    private boolean existsByNameInMeet(Long meetId, String name) {
        return meetId == null ? classInfoRepository.existsByName(name)
                : classInfoRepository.existsByMeetIdAndName(meetId, name);
    }

    private boolean existsByCodeInMeet(Long meetId, String code) {
        return meetId == null ? classInfoRepository.existsByCode(code)
                : classInfoRepository.existsByMeetIdAndCode(meetId, code);
    }

    /** 只覆写重建时显式给出的字段，保留原 createdAt 与未提供的编码/班主任。 */
    private void copyCreateFields(ClassInfo src, ClassInfo target) {
        target.setName(src.getName());
        target.setGrade(src.getGrade());
        if (src.getGradeOrder() != null) target.setGradeOrder(src.getGradeOrder());
        if (src.getClassOrder() != null) target.setClassOrder(src.getClassOrder());
        if (src.getCode() != null) target.setCode(src.getCode());
        if (src.getTeacherName() != null) target.setTeacherName(src.getTeacherName());
        if (src.getTeacherUser() != null) target.setTeacherUser(src.getTeacherUser());
        if (src.getPhone() != null) target.setPhone(src.getPhone());
        if (src.getStudentCount() != null) target.setStudentCount(src.getStudentCount());
        if (src.getIsParticipating() != null) target.setIsParticipating(src.getIsParticipating());
        if (src.getRemark() != null) target.setRemark(src.getRemark());
    }

    /** 模糊查重（本届）：「高三年级1班」与「高三1班」视为同一班级。 */
    private boolean fuzzyClassExistsInMeet(Long meetId, String name) {
        String key = Grades.classKey(name);
        if (key == null || key.startsWith("RAW:")) return false;
        List<ClassInfo> rows = meetId == null ? classInfoRepository.findAll() : classInfoRepository.findByMeetId(meetId);
        return rows.stream().anyMatch(c -> key.equals(Grades.classKey(c.getName())));
    }

    public ClassInfo update(Long id, ClassInfo updated) {
        ClassInfo existing = getById(id);
        if (updated.getName() != null && !updated.getName().equals(existing.getName())) {
            String name = Grades.normClassName(updated.getName());
            if (name == null || name.isBlank()) name = updated.getName().trim();
            Long meetId = meetScopeService.currentMeetId();
            if (existsByNameInMeet(meetId, name) || fuzzyClassExistsInMeet(meetId, name))
                throw new IllegalArgumentException("班级名称已存在: " + name);
            existing.setName(name);
        }
        if (updated.getCode() != null && !updated.getCode().equals(existing.getCode())) {
            if (existsByCodeInMeet(meetScopeService.currentMeetId(), updated.getCode()))
                throw new IllegalArgumentException("班级编码已存在: " + updated.getCode());
            existing.setCode(updated.getCode());
        }
        if (updated.getGrade() != null) {
            String g = Grades.norm(updated.getGrade());
            if (g != null) {
                existing.setGrade(g);
                if (updated.getGradeOrder() == null) existing.setGradeOrder(Grades.order(g));
            }
        }
        if (updated.getGradeOrder() != null) existing.setGradeOrder(updated.getGradeOrder());
        if (updated.getClassOrder() != null) existing.setClassOrder(updated.getClassOrder());
        if (updated.getTeacherName() != null) existing.setTeacherName(updated.getTeacherName());
        if (updated.getPhone() != null) existing.setPhone(updated.getPhone());
        if (updated.getStudentCount() != null) existing.setStudentCount(updated.getStudentCount());
        if (updated.getIsParticipating() != null) existing.setIsParticipating(updated.getIsParticipating());
        if (updated.getRemark() != null) existing.setRemark(updated.getRemark());
        existing.setUpdatedAt(LocalDateTime.now());
        return classInfoRepository.save(existing);
    }

    public void delete(Long id) {
        ClassInfo classInfo = getById(id);
        classInfo.setDeletedAt(LocalDateTime.now());
        classInfoRepository.save(classInfo);
        log.info("删除班级成功: {}", classInfo.getName());
    }

    /** 从Excel导入班级 */
    public Map<String, Object> importClasses(MultipartFile file) {
        log.info("从Excel导入班级: {}", file.getOriginalFilename());
        int success = 0;
        List<Map<String, Object>> errors = new ArrayList<>();

        try {
            List<Map<Integer, String>> rows = EasyExcel.read(file.getInputStream())
                    .sheet().doReadSync();
            int rowNum = 1;
            for (Map<Integer, String> row : rows) {
                rowNum++;
                try {
                    String name = row.getOrDefault(0, "");
                    String code = row.getOrDefault(1, "");
                    String grade = row.getOrDefault(2, "");
                    String teacherName = row.getOrDefault(3, "");

                    if (name.isBlank()) continue;

                    ClassInfo ci = new ClassInfo();
                    ci.setName(name.trim());
                    ci.setCode(code.isBlank() ? null : code.trim());
                    ci.setGrade(grade.isBlank() ? null : grade.trim());
                    ci.setTeacherName(teacherName.isBlank() ? null : teacherName.trim());
                    ci.setIsParticipating(true);
                    create(ci);
                    success++;
                } catch (Exception e) {
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("row", rowNum);
                    err.put("message", e.getMessage());
                    errors.add(err);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", success + errors.size());
        result.put("success", success);
        result.put("failed", errors.size());
        result.put("errors", errors);
        return result;
    }

    /** 导出班级到Excel */
    public void export(HttpServletResponse response) throws IOException {
        List<ClassInfo> classes = classInfoRepository.findAll();
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setCharacterEncoding("utf-8");
        String fileName = "班级信息_" + LocalDateTime.now().toString().replace(":", "-") + ".xlsx";
        response.setHeader("Content-Disposition",
                "attachment;filename=" + URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
                + ";filename*=UTF-8''" + URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20"));

        try (OutputStream out = response.getOutputStream()) {
            List<List<String>> data = new ArrayList<>();
            data.add(List.of("班级名称", "班级编码", "年级", "班主任", "学生人数", "是否参赛"));
            for (ClassInfo c : classes) {
                // 人数取花名册真实运动员数（countByClassId），与「班级管理」页一致，
                // 不用手填的静态 studentCount（常年为 0 或过期占位值）。
                long realCount = 0;
                try {
                    realCount = athleteRepository.countByClassId(c.getId());
                } catch (Exception ex) {
                    log.warn("导出班级人数失败: classId={}, {}", c.getId(), ex.toString());
                }
                data.add(List.of(
                    c.getName() != null ? c.getName() : "",
                    c.getCode() != null ? c.getCode() : "",
                    c.getGrade() != null ? c.getGrade() : "",
                    c.getTeacherName() != null ? c.getTeacherName() : "",
                    String.valueOf(realCount),
                    c.getIsParticipating() != null && c.getIsParticipating() ? "是" : "否"
                ));
            }
            List<List<String>> headCols = data.get(0).stream()
                    .map(List::of).collect(Collectors.toList());
            EasyExcel.write(out).head(headCols)
                    .sheet("班级信息").doWrite(data.subList(1, data.size()));
        }
        log.info("导出班级信息完成: 共{}条", classes.size());
    }

    /** 下载班级导入模板 */
    public void downloadTemplate(HttpServletResponse response) {
        excelService.getTemplate("class", response);
    }

    /** 批量创建班级，每个班级自动生成班主任账号并绑定 */
    public Map<String, Object> batchCreate(Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<String> grades = (List<String>) body.get("grades");
        int classFrom = ((Number) body.getOrDefault("classFrom", 1)).intValue();
        int classTo = ((Number) body.getOrDefault("classTo", 8)).intValue();
        String defaultPwd = (String) body.getOrDefault("defaultPwd", "123456");

        int createdClasses = 0, createdTeachers = 0;
        List<String> skipped = new ArrayList<>();

        for (String rawGrade : grades) {
            // 模糊年级：前端传「高一年级 / 10年级 / Grade 10」都能正确定序建班
            String grade = Grades.norm(rawGrade);
            if (grade == null) grade = rawGrade;
            int ord = Grades.order(grade);
            String gradeNum = ord > 0 ? String.valueOf(ord) : "00";
            for (int i = classFrom; i <= classTo; i++) {
                String name = grade + i + "班";
                String code = "G" + gradeNum + "-" + String.format("%02d", i);
                String teacherUsername = "ct_" + grade + i;

                if (existsByNameInMeet(meetScopeService.currentMeetId(), name) || fuzzyClassExistsInMeet(meetScopeService.currentMeetId(), name)) {
                    skipped.add(name);
                    continue;
                }

                // 1. 创建或复用班主任账号
                com.sports.entity.user.User teacher = userRepository.findByUsername(teacherUsername).orElse(null);
                if (teacher == null) {
                    teacher = com.sports.entity.user.User.builder()
                            .username(teacherUsername)
                            .password(passwordEncoder.encode(defaultPwd))
                            .name(name + "班主任")
                            .role("ROLE_CLASS_TEACHER")
                            .status("active")
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    teacher = userRepository.save(teacher);
                    createdTeachers++;
                }

                // 2. 创建班级并绑定班主任
                ClassInfo ci = ClassInfo.builder()
                        .name(name).grade(grade).gradeOrder(ord).code(code)
                        .teacherName(teacher.getName())
                        .teacherUser(teacher)
                        .isParticipating(true).build();
                ci.setCreatedAt(LocalDateTime.now());
                ci.setUpdatedAt(LocalDateTime.now());
                try {
                    create(ci);
                    createdClasses++;
                } catch (IllegalArgumentException dup) {
                    skipped.add(name);
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("createdClasses", createdClasses);
        result.put("createdTeachers", createdTeachers);
        result.put("skipped", skipped.size());
        result.put("skippedList", skipped);
        log.info("批量创建: 班级{}个, 班主任{}个, 跳过{}个", createdClasses, createdTeachers, skipped.size());
        return result;
    }

    /** 绑定班主任到班级 */
    public void bindTeacher(Long classId, String username) {
        ClassInfo ci = getById(classId);
        com.sports.entity.user.User teacher = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("用户不存在: " + username));
        ci.setTeacherUser(teacher);
        ci.setTeacherName(teacher.getName());
        ci.setUpdatedAt(LocalDateTime.now());
        classInfoRepository.save(ci);
        log.info("绑定班主任: class={}, teacher={}", ci.getName(), username);
    }
}
