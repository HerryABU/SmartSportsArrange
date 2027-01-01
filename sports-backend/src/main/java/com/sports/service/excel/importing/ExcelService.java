package com.sports.service.excel.importing;

import com.alibaba.excel.EasyExcel;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.sports.dto.excel.*;
import com.sports.entity.arrange.Arrangement;
import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.entity.event.EventReferee;
import com.sports.entity.event.EventSchedule;
import com.sports.entity.referee.Referee;
import com.sports.entity.registration.Registration;
import com.sports.entity.result.Result;
import com.sports.entity.venue.Venue;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventRefereeRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.venue.VenueRepository;
import com.sports.repository.referee.RefereeRepository;
import com.sports.service.venue.VenueService;
import com.sports.service.result.ResultService;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.sports.common.util.ExportNaming;
import com.sports.common.util.Grades;
import com.sports.common.util.RoundLabelUtil;
import com.sports.service.clazz.GradeService;
import com.sports.service.event.EventService;
import com.sports.service.excel.sheet.SheetTypeResolver;
import com.sports.service.excel.exporting.ExcelExportService;

/**
 * Excel 导入导出服务 — 重构版 V3.0
 * 支持：模板下载、导入预览（智能列映射+多Sheet）、带映射导入、批量导入、导出
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelService {

    private static final ObjectMapper OB_MAPPER = new ObjectMapper();

    private final AthleteRepository athleteRepository;
    private final RegistrationRepository registrationRepository;
    private final ResultRepository resultRepository;
    private final EventRepository eventRepository;
    private final ClassInfoRepository classInfoRepository;
    private final ArrangementRepository arrangementRepository;
    private final VenueRepository venueRepository;
    private final VenueService venueService;
    /** 年级表导入需要写系统年级配置（与「班级表」同属基础数据） */
    private final GradeService gradeService;
    private final ExcelTemplateService templateService;
    private final ExcelPreviewService previewService;
    private final ExcelExportService exportService;


    @Transactional
    public Map<String, Object> importWithMapping(MultipartFile file, Map<String, Object> mapping) {
        String type = toStringSafe(mapping.getOrDefault("type", "athlete"));
        int sheetIndex = toIntSafe(mapping.getOrDefault("sheetIndex", 0));
        boolean hasHeader = toBoolSafe(mapping.getOrDefault("hasHeader", true));

        @SuppressWarnings("unchecked")
        Map<String, String> columnMap;
        Object cmObj = mapping.get("columnMap");
        if (cmObj instanceof Map) {
            columnMap = (Map<String, String>) cmObj;
        } else if (cmObj instanceof String) {
            // JSON string from multipart form
            try {
                columnMap = new tools.jackson.databind.ObjectMapper()
                        .readValue((String) cmObj, new tools.jackson.core.type.TypeReference<Map<String, String>>() {});
            } catch (Exception e) {
                throw new RuntimeException("columnMap 解析失败: " + e.getMessage());
            }
        } else {
            columnMap = Map.of();
        }

        int startRow = hasHeader ? 1 : 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        int success = 0;
        List<Map<Integer, String>> rows = List.of();

        try (InputStream in = file.getInputStream()) {
            rows = EasyExcel.read(in).sheet(sheetIndex).headRowNumber(0).doReadSync();

            for (int r = startRow; r < rows.size(); r++) {
                Map<Integer, String> row = rows.get(r);
                try {
                    Map<String, String> values = new LinkedHashMap<>();
                    for (Map.Entry<String, String> e : columnMap.entrySet()) {
                        int col = Integer.parseInt(e.getKey());
                        String field = e.getValue();
                        String val = row.getOrDefault(col, "");
                        if (val != null && !val.isBlank()) values.put(field, val.trim());
                    }
                    processRow(type, values);
                    success++;
                } catch (Exception ex) {
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("row", r + 1);
                    err.put("message", ex.getMessage());
                    errors.add(err);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", rows.size() - startRow);
        result.put("success", success);
        result.put("failed", errors.size());
        result.put("errors", errors);
        log.info("映射导入完成: type={}, 成功{}条, 失败{}条", type, success, errors.size());
        return result;
    }

    @Transactional
    protected void processRow(String type, Map<String, String> values) {
        normalizeGradeFields(values);
        switch (type) {
            case "athlete" -> processAthleteRow(values);
            case "score" -> processScoreRow(values);
            case "registration" -> processRegistrationRow(values);
            case "class" -> processClassRow(values);
            case "event" -> processEventRow(values);
            case "eventsimple" -> processEventSimpleRow(values);
            case "headcount" -> processHeadcountRow(values);
            case "roster" -> processRosterRow(values);
            case "signup" -> processSignupRow(values);
            case "athlete_signup" -> processCombinedRow(values);
            case "grade" -> processGradeRow(values);
            case "venue" -> processVenueRow(values);
            case "notice" -> throw new RuntimeException("填写说明页无业务数据，不参与导入");
            default -> throw new RuntimeException("不支持的导入类型: " + type);
        }
    }

    /**
     * 模糊年级/班级归一化（所有导入类型共用的唯一收敛点）。
     *
     * <p>把「高一年级 / 高中一年级 / 10年级 / Grade 10」统一成「高一」，把
     * 「高三年级（1）班 / 10年级1班」统一成「高三1班」，与库内既有短称口径一致。
     * 认不出的写法原样保留（例如「实验班」）。</p>
     */
    private void normalizeGradeFields(Map<String, String> v) {
        if (v == null) return;
        String grade = trimToNull(v.get("grade"));
        if (grade != null) {
            String n = Grades.norm(grade);
            if (n != null) v.put("grade", n);
        }
        String className = trimToNull(v.get("className"));
        if (className != null) {
            String n = Grades.normClassName(className);
            if (n != null) v.put("className", n);
        }
    }

    /**
     * 年级表行处理：写入系统年级配置（{@code system_config.grades}）。
     *
     * <p>用于「把年级/班级拆成独立表」的多表工作簿——年级先落库，后续班级表与全名单表才有年级可挂。</p>
     */
    private void processGradeRow(Map<String, String> v) {
        String name = trimToNull(v.get("name"));
        if (name == null) throw new RuntimeException("年级名称为空");
        List<Map<String, Object>> grades = gradeService.getGrades();
        for (Map<String, Object> g : grades) {
            if (name.equals(String.valueOf(g.get("name")))) {
                throw new RuntimeException("年级已存在: " + name);
            }
        }
        Integer sortOrder = parseIntSafe(v.get("sortOrder"), null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("sortOrder", sortOrder != null ? sortOrder : grades.size() + 1);
        gradeService.addGrade(body);
    }

    // ==================== 场地表 ====================

    /**
     * 场地表行处理：创建场地（{@code Venue}）。
     *
     * <p>场地是编排引擎「并行上限」的数据来源：{@code parallelMax} 即该场地同一时刻可并行进行的项目数
     * （1=串行，n=并行）；项目通过 {@code Event.defaultVenueCode} 绑定场地后受该上限约束。
     * 编码唯一；重跑同一份工作簿时「已存在」计入跳过而不算失败。</p>
     */
    private void processVenueRow(Map<String, String> v) {
        String code = trimToNull(v.get("code"));
        if (code == null) throw new RuntimeException("场地编码不能为空");
        if (venueRepository.existsByCode(code)) throw new RuntimeException("场地编码已存在: " + code);
        String name = trimToNull(v.get("name"));
        if (name == null) name = code;
        String type = trimToNull(v.get("type"));
        if (type == null) type = "other";
        Integer capacity = parseIntSafe(v.get("capacity"), null);
        Integer parallelMax = parseIntSafe(v.get("parallelMax"), null);
        Integer sortOrder = parseIntSafe(v.get("sortOrder"), null);
        Boolean enabled = parseBooleanSafe(v.get("enabled"), true);
        venueService.create(Venue.builder()
                .code(code).name(name).type(type)
                .capacity(capacity != null ? capacity : 1)
                .parallelMax(parallelMax != null ? parallelMax : 1)
                .sortOrder(sortOrder != null ? sortOrder : 0)
                .enabled(enabled != null ? enabled : true)
                .build());
    }

    /** 布尔解析（场地「启用」列）：是/1/true/y/yes/启用 → true，否/0/false/n/no/停用 → false，其余取默认。 */
    private Boolean parseBooleanSafe(String s, Boolean def) {
        if (s == null) return def;
        String t = s.trim().toLowerCase();
        if (t.isEmpty()) return def;
        if ("1".equals(t) || "true".equals(t) || "y".equals(t) || "yes".equals(t)
                || "是".equals(t) || "启用".equals(t) || "开".equals(t)) return true;
        if ("0".equals(t) || "false".equals(t) || "n".equals(t) || "no".equals(t)
                || "否".equals(t) || "停用".equals(t) || "关".equals(t)) return false;
        return def;
    }

    // ==================== 批量逐行导入（多表导入复用） ====================

    /** 「已存在」类失败标记：多表导入据此归入「跳过」而非「失败」（重跑同一份工作簿是常态）。 */
    private static final List<String> ALREADY_EXISTS_MARKERS =
            List.of("已存在", "已报名", "已存在该", "重复");

    /**
     * 逐行导入（每行一个 {@code field → 值}）。供「多表导入」把每个 Sheet 的行批量交给既有处理器。
     *
     * <p>逐行捕获异常并如实分类：<b>成功 / 跳过（已存在，重跑常见）/ 失败（附行号与原因）</b>。
     * 绝不静默吞掉失败——{@code failed} 与逐行原因都会回传，供前端逐表展示。</p>
     */
    @Transactional
    public Map<String, Object> importRows(String type, List<Map<String, String>> rows) {
        int success = 0, skipped = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        List<String> skipNotes = new ArrayList<>();
        int total = rows == null ? 0 : rows.size();
        for (int i = 0; i < total; i++) {
            try {
                processRow(type, rows.get(i));
                success++;
            } catch (Exception e) {
                String msg = String.valueOf(e.getMessage());
                if (isAlreadyExists(msg)) {
                    skipped++;
                    if (skipNotes.size() < 20) skipNotes.add("第" + (i + 1) + "行：" + msg);
                } else {
                    errors.add(new LinkedHashMap<>(Map.of("row", i + 1, "message", msg)));
                }
            }
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("type", type);
        r.put("totalRows", total);
        r.put("success", success);
        r.put("skipped", skipped);
        r.put("failed", errors.size());
        r.put("errors", errors);
        r.put("skipNotes", skipNotes);
        return r;
    }

    private static boolean isAlreadyExists(String message) {
        if (message == null) return false;
        for (String m : ALREADY_EXISTS_MARKERS) {
            if (message.contains(m)) return true;
        }
        return false;
    }

    private void processAthleteRow(Map<String, String> v) {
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

    private void processScoreRow(Map<String, String> v) {
        String eventCode = v.get("eventCode");
        Event event = eventCode != null ? eventRepository.findByCode(eventCode)
                .orElseThrow(() -> new RuntimeException("项目编码不存在: " + eventCode)) : null;

        String athleteNumber = v.get("athleteNumber");
        Athlete athlete = null;
        if (athleteNumber != null) {
            // 与独立成绩导入（ScoreDataListener）对齐：号码布 或 学号 都能匹配，
            // 否则号码簿未生成时「按学号导出再回导」会整体失败（模板说明允许填学号）。
            athlete = athleteRepository.findByNumber(athleteNumber)
                    .or(() -> athleteRepository.findByStudentId(athleteNumber))
                    .orElseThrow(() -> new RuntimeException(
                            "号码布/学号 '" + athleteNumber + "' 不存在（该列可填号码布编号或学号）"));
        }

        if (event == null || athlete == null) throw new RuntimeException("缺少项目或运动员信息");

        // 与独立成绩导入（ScoreDataListener）保持一致的归一/严密性：识别 DNF/DNS/DSQ 非完赛标记，
        // 其余走时间解析（空白留空待补录，畸形时间静默为 null 与既有行为一致）。
        String nonFinishStatus = ResultService.normalizeNonFinishStatus(v.get("rawTime"));
        Double timeSeconds = nonFinishStatus != null ? null : parseTimeToSeconds(v.get("rawTime"));

        Integer heat = parseIntSafe(v.get("heat"));
        Integer lane = parseIntSafe(v.get("lane"));
        if (heat == null || lane == null) {
            Optional<Arrangement> arr = arrangementRepository.findByEventIdAndAthleteId(event.getId(), athlete.getId());
            if (arr.isPresent()) { heat = arr.get().getHeat(); lane = arr.get().getLane(); }
        }

        // U17：成绩导入幂等 upsert——已存在 (项目,运动员,赛次=final) 成绩则就地更新，
        // 不再整行抛「已有成绩记录」失败（支持重复导入 / 修正录入）。成绩一致时幂等跳过。
        String round = "final";
        Optional<Result> existing = resultRepository.findByEventIdAndAthleteId(event.getId(), athlete.getId());
        Result result;
        if (existing.isPresent()) {
            Result ex = existing.get();
            String exRaw = ex.getRawTime() != null ? ex.getRawTime().trim() : "";
            String inRaw = v.get("rawTime") != null ? v.get("rawTime").trim() : "";
            if (exRaw.equals(inRaw) && !inRaw.isEmpty()) {
                return; // 成绩一致，幂等跳过
            }
            ex.setHeat(heat);
            ex.setLane(lane);
            ex.setRawTime(v.get("rawTime"));
            ex.setTimeSeconds(timeSeconds);
            ex.setStatus(nonFinishStatus != null ? nonFinishStatus : "valid");
            ex.setRemark(v.get("remark"));
            ex.setIsRecord(isRecordRemark(v.get("remark")));
            if (v.get("windSpeed") != null) {
                try { ex.setWindSpeed(Double.parseDouble(v.get("windSpeed"))); }
                catch (NumberFormatException ignored) {}
            }
            ex.setUpdatedAt(LocalDateTime.now());
            result = ex;
        } else {
            result = Result.builder()
                    .event(event).athlete(athlete).round(round).heat(heat).lane(lane)
                    .rawTime(v.get("rawTime"))
                    .timeSeconds(timeSeconds)
                    .status(nonFinishStatus != null ? nonFinishStatus : "valid")
                    .remark(v.get("remark"))
                    .isRecord(isRecordRemark(v.get("remark")))
                    .enteredAt(LocalDateTime.now())
                    .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
            if (v.get("windSpeed") != null) {
                try { result.setWindSpeed(Double.parseDouble(v.get("windSpeed"))); }
                catch (NumberFormatException ignored) {}
            }
        }

        resultRepository.save(result);
    }

    /** 备注是否含破纪录标记（与 ScoreDataListener 同口径） */
    private static boolean isRecordRemark(String remark) {
        if (remark == null || remark.isBlank()) return false;
        String r = remark.trim().toLowerCase();
        return r.contains("破纪录") || r.contains("破记录")
                || r.contains("新纪录") || r.contains("新记录")
                || r.contains("纪录") || r.contains("记录")
                || r.contains("record");
    }

    private void processRegistrationRow(Map<String, String> v) {
        String eventCode = v.get("eventCode");
        Event event = eventCode != null ? eventRepository.findByCode(eventCode)
                .orElseThrow(() -> new RuntimeException("项目编码不存在: " + eventCode)) : null;

        String athleteNumber = v.get("athleteNumber");
        Athlete athlete = null;
        if (athleteNumber != null) {
            // 与独立成绩导入（ScoreDataListener）对齐：号码布 或 学号 都能匹配，
            // 否则号码簿未生成时「按学号导出再回导」会整体失败（模板说明允许填学号）。
            athlete = athleteRepository.findByNumber(athleteNumber)
                    .or(() -> athleteRepository.findByStudentId(athleteNumber))
                    .orElseThrow(() -> new RuntimeException(
                            "号码布/学号 '" + athleteNumber + "' 不存在（该列可填号码布编号或学号）"));
        }

        if (event == null || athlete == null) throw new RuntimeException("缺少项目或运动员信息");

        if (registrationRepository.existsByAthleteIdAndEventId(athlete.getId(), event.getId()))
            throw new RuntimeException("该运动员已报名此项目");

        Registration reg = Registration.builder()
                .athlete(athlete).event(event).status("approved")
                .registrationTime(LocalDateTime.now())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
        registrationRepository.save(reg);
    }

    private void processClassRow(Map<String, String> v) {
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

    /**
     * 项目表（表格2 完整版）行处理：把模板 19 列全部落库。
     *
     * <p><b>为什么必须逐列落库</b>：表格2 是项目参数的<b>全量来源</b>（是否田径 / 道次 / 并行数 /
     * 捆绑字母 / 最大用时 / 间隔 / 组次裁判数 / 抽签 / 最大报名人数 …），旧实现只挑了
     * name/code/category/genderLimit/laneCount/scoringType/record/refereesPerGroup 八个键，
     * 剩下十来列在预览里显示「已识别」、在导入时被<b>静默丢弃</b>。
     * 「看得出表头却导不进数据」比「整表识别失败」更难排查，所以这里与
     * {@link ExcelColumnMapping} 的 event 类型别名表一一对应补齐全。</p>
     */
    private void processEventRow(Map<String, String> v) {
        String name = v.get("name");
        String code = v.get("code");
        if (name == null || code == null) throw new RuntimeException("项目名称和编码不能为空");
        if (eventRepository.existsByCode(code)) throw new RuntimeException("项目编码已存在: " + code);

        String category = trimToNull(v.get("category"));
        Boolean track = parseBooleanSafe(v.get("track"), null);
        Integer laneCount = parseIntSafe(v.get("laneCount"), null);
        // 田赛（是否田径=否）道次固定 0；径赛留空按 8 道
        if (Boolean.FALSE.equals(track) && laneCount == null) {
            laneCount = 0;
        }
        if (laneCount == null) {
            laneCount = track == null ? 8 : (track ? 8 : 0);
        }
        Integer teamMembers = parseIntSafe(v.get("teamMembers"), 0);
        Boolean team = parseBooleanSafe(v.get("team"), teamMembers != null && teamMembers > 1);
        Integer sortOrder = parseIntSafe(v.get("sortOrder"), 0);
        Integer need = parseIntSafe(v.get("maxPerHeat"), null);
        if (need == null || need <= 0) need = Boolean.FALSE.equals(track) ? 1 : 8;

        Event event = Event.builder()
                .name(name).code(code)
                .category(category)
                .track(track == null ? Boolean.TRUE : track)
                .laneCount(laneCount)
                .sortOrder(sortOrder == null ? 0 : sortOrder)
                .groupSize(parseIntSafe(v.get("groupSize"), null))
                .bundleGroup(trimToNull(v.get("bundleGroup")))
                .concurrency(parseIntSafe(v.get("concurrency"), null))
                .defaultVenueCode(trimToNull(v.get("defaultVenueCode")))
                .genderLimit(trimToNull(v.get("genderLimit")))
                .gradeGroup(trimToNull(v.get("gradeGroup")))
                .team(team == null ? Boolean.FALSE : team)
                .teamMembers(teamMembers == null ? 0 : teamMembers)
                .defaultVenue(trimToNull(v.get("defaultVenue")))
                .maxDurationMinutes(parseIntSafe(v.get("maxDurationMinutes"), null))
                .intervalMinutes(parseIntSafe(v.get("intervalMinutes"), null))
                .refereesPerGroup(parseIntSafe(v.get("refereesPerGroup"), 0))
                .drawLots(parseBooleanSafe(v.get("drawLots"), Boolean.FALSE))
                .maxParticipants(parseIntSafe(v.get("maxParticipants"), null))
                .maxPerHeat(need)
                .reportedHeadcount(parseIntSafe(v.get("reportedHeadcount"), null))
                .defaultLanes(laneCount)
                .scoringType(v.get("scoringType") != null ? v.get("scoringType") : "global")
                .record(trimToNull(v.get("record")))
                .isEnabled(true).build();
        if (reviveIfDeleted(code, event) == null) eventRepository.save(event);
    }

    /**
     * 软删项目仍占 code 唯一索引（@SQLRestriction 让 existsByCode 看不见），导入命中时复用原 id 复活，
     * 避免「删掉项目再导入」报 UNIQUE constraint failed: event.code。
     */
    private Event reviveIfDeleted(String code, Event fresh) {
        if (code == null || code.isBlank()) return null;
        List<Event> deleted = eventRepository.findDeletedByCode(code);
        if (deleted.isEmpty()) return null;
        Event old = deleted.get(0);
        if (eventRepository.restore(old.getId()) <= 0) return null;
        Event target = eventRepository.findById(old.getId())
                .orElseThrow(() -> new IllegalStateException("项目恢复失败: " + old.getId()));
        BeanUtils.copyProperties(fresh, target, "id", "createdAt", "deletedAt");
        target.setUpdatedAt(LocalDateTime.now());
        return eventRepository.save(target);
    }

    /**
     * 运动项目表（7列精简模板）导入：复用 Event 现有字段，不新增列。
     * <p>A项目代码→code / B项目名称→name / C每组人数→teamMembers(>1 自动标记团体赛) /
     * D每批组数→concurrency(径赛同步 laneCount) / E项目类型→category(推断 track/funSports) /
     * F场地号→defaultVenueCode / G每批所需时间→perBatchMinutes。</p>
     */
    private void processEventSimpleRow(Map<String, String> v) {
        String name = v.get("eventName");
        String code = v.get("eventCode");
        if (name == null || code == null) throw new RuntimeException("项目名称和编码不能为空");
        if (eventRepository.existsByCode(code)) throw new RuntimeException("项目编码已存在: " + code);

        String category = trimToNull(v.get("category"));
        Integer need = parseIntSafe(v.get("maxPerHeat"), null);
        // 「每组人数」列已映射到 maxPerHeat（每组需要人数，决定组数/道数）；团体判定仍需「每组几人」口径。
        // 未显式给出 teamMembers（如手动指定「团体人数」列）时回退到 need，
        // 避免照模板填 4×100 接力(4)/拔河(15) 时被误判为个人项目。
        Integer teamMembers = parseIntSafe(v.get("teamMembers"), need != null ? need : 0);
        Integer concurrency = parseIntSafe(v.get("concurrency"), null);
        Integer perBatch = parseIntSafe(v.get("perBatchMinutes"), null);
        String venueCode = trimToNull(v.get("defaultVenueCode"));
        // 项目地点（显示名）：额外别名库「项目地点」→ defaultVenue
        String defaultVenue = trimToNull(v.get("defaultVenue"));
        // 场地容量（径赛=跑道数）：额外别名库「场地容量」→ laneCount；显式给出时优先于「每批组数」推导
        Integer capacity = parseIntSafe(v.get("laneCount"), null);
        // 「性别」列在精简模板里叫「性别」（不是「性别限制」）：两个键都认，避免整列性别丢失
        String gender = trimToNull(v.get("gender"));
        if (gender == null) {
            gender = trimToNull(v.get("genderLimit"));
        }
        Integer maxParticipants = parseIntSafe(v.get("maxParticipants"), null);

        // 7列精简模板不含「是否田径」列，由项目类型推断径赛/田赛/趣味/球类，复用现有字段；
        // 项目类型留空时沿用实体默认 track=true（径赛口径），避免「场地容量/道次」被静默置 0
        boolean isTrack = category == null || "径赛".equals(category);
        // 趣味运动会、球类 复用田赛逻辑（不占道次、并行分组）
        boolean isFun = "趣味运动会".equals(category) || "球类".equals(category);
        // 场地容量优先；未给时径赛回退「每批组数」或 8 道，田赛/趣味固定 0
        Integer laneCount = isTrack
                ? (capacity != null && capacity > 0 ? capacity : (concurrency != null ? concurrency : 8))
                : 0;

        Event.EventBuilder b = Event.builder()
                .name(name).code(code)
                .category(category)
                .team(teamMembers != null && teamMembers > 1)
                .teamMembers(teamMembers)
                .concurrency(concurrency)
                .perBatchMinutes(perBatch)
                .defaultVenueCode(venueCode)
                .defaultVenue(defaultVenue)
                .genderLimit(gender)
                .maxParticipants(maxParticipants)
                .maxPerHeat(need != null && need > 0 ? need : (isTrack ? (concurrency != null && concurrency > 0 ? concurrency : 8) : 1))
                .reportedHeadcount(parseIntSafe(v.get("reportedHeadcount"), null))
                .laneCount(laneCount)
                .defaultLanes(laneCount)
                .isEnabled(true).sortOrder(0);
        // 项目类型留空时不覆盖 track/funSports 的实体默认值，避免产生无法编排的事件
        if (category != null) {
            b.track(isTrack).funSports(isFun);
            // 趣味运动会/球类 若被安排在跑道场地(type=track)，则须与真正径赛错开(occupiesTrack)，
            // 避免跑道被径赛与趣味项目同时占用（用户「趣味运动会占用跑道则错开」规则）
            if (isFun && venueCode != null) {
                boolean occ = venueRepository.findByCode(venueCode)
                        .map(ven -> "track".equalsIgnoreCase(ven.getType()))
                        .orElse(false);
                b.occupiesTrack(occ);
            }
        }
        Event event = b.build();
        if (reviveIfDeleted(code, event) == null) eventRepository.save(event);
    }

    /**
     * 人数统计表（插更）：按项目编码 upsert，绝不因为「项目已存在」而整行跳过。
     *
     * <p>班主任从下到上报名的累计人数是默认口径；组委会统一统计时，把「上报人数」填进本表，
     * 覆盖相同项目的统计值。每行只更新明确填写的列，未填列保留原值，
     * 与「每组需要人数」一起决定几组几道。</p>
     */
    private void processHeadcountRow(Map<String, String> v) {
        String code = trimToNull(v.get("eventCode"));
        if (code == null) throw new RuntimeException("人数统计行缺少项目编码");
        Event e = eventRepository.findByCode(code)
                .orElseThrow(() -> new RuntimeException("项目编码不存在: " + code));
        Integer need = parseIntSafe(v.get("maxPerHeat"), null);
        Integer reported = parseIntSafe(v.get("reportedHeadcount"), null);
        if (need != null && need > 0) e.setMaxPerHeat(need);
        if (reported != null && reported >= 0) e.setReportedHeadcount(reported);
        eventRepository.save(e);
    }

    // ==================== 全名单表（5列）：年级/班级/姓名/学号/性别 ====================

    /**
     * 全名单表：运动员主数据导入。按学号(studentId) upsert；
     * 班级不存在时按(年级,班级)自动创建，便于「全名单 → 报名表」顺次导入。
     */
    private void processRosterRow(Map<String, String> v) {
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

    // ==================== 报名表（7列）：年级/班级/姓名/学号/性别/项目/组号 ====================

    /**
     * 报名表：按(学号/姓名+班级)定位运动员，按(项目编码/名称)定位项目，写入报名。
     * 组号→Registration.teamTag：团体/接力项目可按班级内编 A/B 区分不同队伍；
     * 个人项目(event.team=false)严禁填写组号，否则报错。
     */
    private void processSignupRow(Map<String, String> v) {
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

    // ==================== 名单+报名合并表（合一）：单 sheet ====================

    /**
     * 名单+报名合一：每行既是一条「全名单」（建/更新运动员，含号码布编号），
     * 若带了「项目」则同时写一条报名；项目为空的行只落运动员主数据（即全名单里未报名的学生）。
     *
     * <p>运动员按学号 upsert、班级缺失自动创建（同 roster 口径），这样「一个 Excel 一张表」
     * 即可完成「建人 + 报名」，适合班主任端一次性提交。报名部分直接复用 {@link #processSignupRow}，
     * 因此它同样遵守「个人项目严禁填组号」「已报名该项目则跳过」等规则。</p>
     */
    private void processCombinedRow(Map<String, String> v) {
        upsertAthleteFromCombined(v);
        if (trimToNull(v.get("eventCode")) != null) {
            processSignupRow(v);
        }
    }

    /** 合一表：按学号(优先)/号码布编号 upsert 运动员；班级缺失自动创建。 */
    private Athlete upsertAthleteFromCombined(Map<String, String> v) {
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

    /**
     * 班级解析：按(年级,班级)或班级名查找，缺失则新建（code 取班级名，唯一去重）。
     *
     * <p>年级/班级做模糊匹配：库里可能存「高三年级1班」，而本次导入写的是「高三1班」，
     * 两者 {@link Grades#classKey} 相同即视为同一班级，直接复用而不重复建班。</p>
     */
    private ClassInfo resolveOrCreateClass(String grade, String className) {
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

    // ==================== 直接导入（兼容旧接口） ====================

    @Transactional
    public Map<String, Object> importAthletes(MultipartFile file) {
        log.info("Excel导入运动员: {}", file.getOriginalFilename());
        List<Athlete> athletes = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        try (InputStream in = file.getInputStream()) {
            AthleteDataListener listener = new AthleteDataListener(classInfoRepository, athletes, errors);
            EasyExcel.read(in, AthleteExcelModel.class, listener).sheet().doRead();
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }
        for (Athlete a : athletes) {
            try {
                if (a.getNumber() != null && athleteRepository.findByNumber(a.getNumber()).isPresent()) {
                    errors.add(Map.of("message", "号码簿已存在: " + a.getNumber()));
                    continue;
                }
                athleteRepository.save(a);
            } catch (Exception e) {
                errors.add(Map.of("message", e.getMessage()));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", athletes.size() + errors.size());
        result.put("success", athletes.size());
        result.put("failed", errors.size());
        result.put("errors", errors);
        return result;
    }

    @Transactional
    public Map<String, Object> importScores(MultipartFile file) {
        log.info("Excel导入成绩: {}", file.getOriginalFilename());
        try (InputStream in = file.getInputStream()) {
            ScoreDataListener listener = new ScoreDataListener(
                    resultRepository, eventRepository, athleteRepository, arrangementRepository);
            // U13：读取全部 Sheet——支持「每个项目一个 Sheet」的成绩表，同时兼容单 Sheet。
            // 表头驱动（2026-09-27）：无模型类 + headRowNumber(0)，单元格全按 String 读，
            // 由 ScoreDataListener 按列别名（ExcelColumnMapping）定位——任意列序、多余列（年级/班级）、
            // 「高一」等文本值都不会再触发 Integer 转换异常炸掉整次导入；无表头时退回旧固定列序。
            EasyExcel.read(in).headRowNumber(0).registerReadListener(listener).doReadAll();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("total", listener.getSuccessCount() + listener.getErrorCount());
            result.put("success", listener.getSuccessCount());
            result.put("failed", listener.getErrorCount());
            result.put("errors", listener.getErrors());
            // B02/U13：说明/汇总行单独计数，不再混入 failed
            // （模板自带的「填写说明」Sheet 曾被当成数据，产生一整片假错误）
            result.put("skipped", listener.getSkipped());
            result.put("skippedCount", listener.getSkipped().size());
            return result;
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }
    }

    @Transactional
    public Map<String, Object> importRegistrations(MultipartFile file) {
        log.info("Excel导入报名: {}", file.getOriginalFilename());
        int success = 0;
        int skipped = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        try (InputStream in = file.getInputStream()) {
            // 表头 + 数据一起读（headRowNumber(0)），按表头定位「团队标识号」列；
            // 项目编码 / 运动员号码仍按位置 0/1 兼容旧模板（无团队标识号列时 teamTag 取 null）。
            List<Map<Integer, String>> all = EasyExcel.read(in).sheet().headRowNumber(0).doReadSync();
            if (all.isEmpty()) return buildImportResult(success, skipped, errors);
            Map<Integer, String> header = all.get(0);
            int teamTagCol = -1;
            for (Map.Entry<Integer, String> e : header.entrySet()) {
                if (e.getValue() == null) continue;
                final String hv = e.getValue().trim();
                if (ExcelColumnMapping.COLUMN_ALIASES.getOrDefault("teamTag", List.of()).stream()
                        .anyMatch(a -> a.equalsIgnoreCase(hv))) {
                    teamTagCol = e.getKey();
                    break;
                }
            }
            for (int i = 1; i < all.size(); i++) {
                Map<Integer, String> row = all.get(i);
                try {
                    String eventCode = row.getOrDefault(0, "");
                    String athleteNumber = row.getOrDefault(1, "");
                    Event event = eventRepository.findByCode(eventCode.trim())
                            .orElseThrow(() -> new RuntimeException("项目编码不存在: " + eventCode));
                    Athlete athlete = athleteRepository.findByNumber(athleteNumber.trim())
                            .orElseThrow(() -> new RuntimeException("号码簿不存在: " + athleteNumber));
                    String teamTag = teamTagCol >= 0 ? trimToNull(row.get(teamTagCol)) : null;
                    boolean dup = Boolean.TRUE.equals(event.getTeam())
                            ? registrationRepository.existsByAthleteIdAndEventIdAndTeamTag(athlete.getId(), event.getId(), teamTag)
                            : registrationRepository.existsByAthleteIdAndEventId(athlete.getId(), event.getId());
                    // 每班人数限制：项目自带 maxPerClass 优先（未设定则不限制）
                    if (event.getMaxPerClass() != null && event.getMaxPerClass() > 0
                            && athlete.getClassInfo() != null) {
                        long classCnt = registrationRepository.countByClassAndEvent(
                                athlete.getClassInfo().getId(), event.getId());
                        if (classCnt >= event.getMaxPerClass()) {
                            Map<String, Object> e2 = new LinkedHashMap<>();
                            e2.put("row", i + 1);
                            e2.put("message", "项目「" + event.getName() + "」本班已达每班人数限制("
                                    + event.getMaxPerClass() + "人)");
                            errors.add(e2);
                            continue;
                        }
                    }
                    if (!dup) {
                        Registration reg = Registration.builder()
                                .athlete(athlete).event(event).status("approved")
                                .team(Boolean.TRUE.equals(event.getTeam())).teamTag(teamTag)
                                .registrationTime(LocalDateTime.now())
                                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
                        registrationRepository.save(reg);
                        success++;
                    } else {
                        skipped++;
                    }
                } catch (Exception e) {
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("row", i + 1);
                    err.put("message", e.getMessage());
                    errors.add(err);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException("读取Excel文件失败: " + e.getMessage());
        }
        return buildImportResult(success, skipped, errors);
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private Map<String, Object> buildImportResult(int success, int skipped, List<Map<String, Object>> errors) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", success + skipped + errors.size());
        result.put("success", success);
        result.put("skipped", skipped);
        result.put("failed", errors.size());
        result.put("errors", errors);
        return result;
    }


    // ==================== 委托：模板 / 预览 / 导出 ====================

    /** 下载导入模板（委托 {@link ExcelTemplateService}） */
    public void getTemplate(String type, HttpServletResponse response) {
        templateService.getTemplate(type, response);
    }

    /** 下载多表导入模板（委托 {@link ExcelTemplateService}） */
    public void getMultiWorkbookTemplate(HttpServletResponse response) {
        templateService.getMultiWorkbookTemplate(response);
    }

    /** 导入预览（委托 {@link ExcelPreviewService}） */
    public Map<String, Object> previewImport(MultipartFile file) {
        return previewService.previewImport(file);
    }

    /** 导出运动员（委托 {@link ExcelExportService}） */
    public void exportAthletes(HttpServletResponse response) {
        exportService.exportAthletes(response);
    }

    /** 导出道次表（委托 {@link ExcelExportService}） */
    public void exportArrangement(Long eventId, HttpServletResponse response) {
        exportService.exportArrangement(eventId, response);
    }

    /** 导出秩序册 Excel（委托 {@link ExcelExportService}） */
    @Transactional(readOnly = true)
    public void exportOrderBook(HttpServletResponse response) {
        exportService.exportOrderBook(response);
    }

    /** 导出成绩册 Excel（委托 {@link ExcelExportService}） */
    @Transactional
    public void exportResultBook(HttpServletResponse response) {
        exportService.exportResultBook(response);
    }

    // ==================== 工具方法 ====================

    private static String n(String s) { return s != null ? s : ""; }

    private static String safe(Object o) { return o == null ? "" : String.valueOf(o); }

    /** 解析 event_referee.referee_ids（JSON 数组字符串）为裁判 ID 列表 */
    private static List<Long> parseRefIds(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<Integer> list = OB_MAPPER.readValue(json, new TypeReference<List<Integer>>() {});
            return list.stream().map(Long::valueOf).collect(Collectors.toList());
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String toStringSafe(Object v) {
        return v != null ? v.toString() : "";
    }

    private static int toIntSafe(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(v.toString().trim()); }
        catch (NumberFormatException e) { return 0; }
    }

    private static boolean toBoolSafe(Object v) {
        if (v == null) return true;
        if (v instanceof Boolean b) return b;
        String s = v.toString().trim().toLowerCase();
        return !("false".equals(s) || "0".equals(s) || "no".equals(s));
    }

    private static String mapGender(String v) {
        if (v == null) return null;
        return switch (v.trim()) {
            case "男","M","m","male","Male","男子","男生" -> "M";
            case "女","F","f","female","Female","女子","女生" -> "F";
            default -> v.trim();
        };
    }

    private static String mapGenderToCn(String v) {
        if (v == null) return "";
        return switch (v.trim()) {
            case "M","男","男子" -> "男";
            case "F","女","女子" -> "女";
            default -> v;
        };
    }

    private static Integer parseIntSafe(String s) { return parseIntSafe(s, null); }
    private static Integer parseIntSafe(String s, Integer defaultVal) {
        if (s == null || s.isBlank()) return defaultVal;
        try { return Integer.parseInt(s.trim()); }
        catch (NumberFormatException e) { return defaultVal; }
    }

    private static Double parseTimeToSeconds(String time) {
        if (time == null || time.isBlank()) return null;
        time = time.trim();
        try {
            if (time.contains(":")) {
                String[] parts = time.split(":");
                if (parts.length == 2)
                    return Integer.parseInt(parts[0]) * 60.0 + Double.parseDouble(parts[1]);
                if (parts.length == 3)
                    return Integer.parseInt(parts[0]) * 3600.0 + Integer.parseInt(parts[1]) * 60.0 + Double.parseDouble(parts[2]);
            }
            return Double.parseDouble(time);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
