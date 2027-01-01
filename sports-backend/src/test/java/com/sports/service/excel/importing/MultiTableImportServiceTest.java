package com.sports.service.excel.importing;

import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventRefereeRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.venue.VenueRepository;
import com.sports.repository.referee.RefereeRepository;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.service.excel.importing.ExcelService;
import com.sports.service.clazz.GradeService;
import com.sports.service.venue.VenueService;
import com.sports.support.ExcelTestDataFactory;
import com.sports.support.ExcelTestDataFactory.SheetSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.sports.service.excel.exporting.ExcelExportService;
import com.sports.service.excel.importing.ExcelLegacyImportService;
import com.sports.service.excel.importing.ExcelPreviewService;
import com.sports.service.excel.importing.ExcelTemplateService;
import com.sports.service.excel.importing.rows.AthleteRowsProcessor;
import com.sports.service.excel.importing.rows.EventRowsProcessor;
import com.sports.service.excel.importing.rows.ScoreRowsProcessor;
import com.sports.service.excel.sheet.ExcelSheetReader;

/**
 * 多表导入（管理员）：<b>一个工作簿多个 Sheet</b> / <b>多个文件</b> 一次导入。
 *
 * <p>用例全部用 {@link ExcelTestDataFactory} 现场生成工作簿（不硬编码样例文件），
 * 并走真实的 {@link ExcelService} 行处理器（仅 Repository 为 mock）——这样「表头自动映射」
 * 与「逐行落库」都是真跑的，只有数据库被替换。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("多表导入（多 Sheet / 多文件）")
class MultiTableImportServiceTest {

    @Mock private AthleteRepository athleteRepository;
    @Mock private RegistrationRepository registrationRepository;
    @Mock private ResultRepository resultRepository;
    @Mock private EventRepository eventRepository;
    @Mock private ClassInfoRepository classInfoRepository;
    @Mock private ArrangementRepository arrangementRepository;
    @Mock private EventScheduleRepository scheduleRepository;
    @Mock private EventRefereeRepository eventRefereeRepository;
    @Mock private RefereeRepository refereeRepository;
    @Mock private VenueRepository venueRepository;
    /** ExcelService 新增依赖（场地表导入）——漏了会注入 null，场地行处理直接 NPE。 */
    @Mock private VenueService venueService;
    @Mock private GradeService gradeService;

    /** 用 Spy 包住真实 ExcelService：既能执行真实行处理，又能验证「按依赖顺序调用」。
     *  行处理器已拆分到 rows/ 包，这里手动装配（与生产 @RequiredArgsConstructor 字段一致）。 */
    private ExcelService excelService;
    private MultiTableImportService service;

    @BeforeEach
    void setUp() {
        // 行处理器已拆分到 rows/ 包，这里手动装配（与生产 @RequiredArgsConstructor 字段一致）；
        // 必须在 @Mock 注入之后构造，故不能再用字段初始化器。
        excelService = spy(new ExcelService(
                new AthleteRowsProcessor(athleteRepository, classInfoRepository, eventRepository, registrationRepository),
                new EventRowsProcessor(eventRepository, venueRepository, venueService, gradeService),
                new ScoreRowsProcessor(resultRepository, registrationRepository, eventRepository, athleteRepository, arrangementRepository),
                mock(ExcelLegacyImportService.class), mock(ExcelTemplateService.class),
                mock(ExcelPreviewService.class), mock(ExcelExportService.class)));
        service = new MultiTableImportService(excelService);
        // 基础数据桩：班级不存在（走自动创建）、运动员不存在（走新建）、年级列表为空（无重复）
        when(classInfoRepository.findByGradeAndName(any(), any())).thenReturn(Optional.empty());
        when(classInfoRepository.findByName(any())).thenReturn(Optional.empty());
        when(classInfoRepository.existsByCode(any())).thenReturn(false);
        when(classInfoRepository.existsByName(any())).thenReturn(false);
        when(classInfoRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(athleteRepository.findByStudentId(any())).thenReturn(Optional.empty());
        when(registrationRepository.existsByAthleteIdAndEventId(any(), any())).thenReturn(false);
        when(gradeService.getGrades()).thenReturn(new ArrayList<>());
    }

    private static MockMultipartFile file(byte[] bytes, String name) {
        return new MockMultipartFile("files", name,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
    }

    private static SheetSpec gradeSheet(String sheetName, String[][] rows) {
        return SheetSpec.of(sheetName, List.of("年级", "序号"), rows);
    }

    private static SheetSpec classSheet(String sheetName, String[][] rows) {
        return SheetSpec.of(sheetName, List.of("班级名称", "年级", "班主任"), rows);
    }

    private static SheetSpec rosterSheet(String sheetName, String[][] rows) {
        return SheetSpec.of(sheetName, List.of("年级", "班级", "姓名", "学号", "性别"), rows);
    }

    private static SheetSpec signupSheet(String sheetName, String[][] rows) {
        return SheetSpec.of(sheetName, List.of("年级", "班级", "姓名", "学号", "性别", "项目", "组号"), rows);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> sheetsOf(Map<String, Object> result, int fileIdx) {
        List<Map<String, Object>> files = (List<Map<String, Object>>) result.get("files");
        return (List<Map<String, Object>>) files.get(fileIdx).get("sheets");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> sheetByName(Map<String, Object> result, String name) {
        for (Map<String, Object> s : sheetsOf(result, 0)) {
            if (name.equals(s.get("sheetName"))) {
                return s;
            }
        }
        throw new AssertionError("报告里没有 Sheet: " + name);
    }

    private static Map<String, Object> summaryOf(Map<String, Object> result) {
        return (Map<String, Object>) result.get("summary");
    }

    // ==================== 一个工作簿多 Sheet ====================

    @Test
    @DisplayName("一个工作簿多个 Sheet：按表头/表名各自识别并全部导入")
    void multiSheetWorkbook() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                gradeSheet("年级表", new String[][]{{"高一年级", "1"}, {"高二年级", "2"}}),
                classSheet("班级表", new String[][]{{"高一1班", "高一年级", "王老师"}}),
                rosterSheet("全名单", new String[][]{{"高一年级", "高一1班", "张三", "2024001", "男"}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "多表工作簿.xlsx")), Map.of());

        assertEquals("grade", sheetByName(result, "年级表").get("type"));
        assertEquals("class", sheetByName(result, "班级表").get("type"));
        assertEquals("roster", sheetByName(result, "全名单").get("type"));
        assertEquals(0, summaryOf(result).get("failed"));
        assertEquals(4, summaryOf(result).get("imported"));
        assertEquals(0, summaryOf(result).get("skippedSheets"));
    }

    @Test
    @DisplayName("物理顺序被打乱也按依赖顺序执行：「报名表」排在最前仍先导名单与项目")
    void dependencyOrderOverridesSheetOrder() {
        Event relay = Event.builder().id(9L).code("4X100M").name("4×100米接力")
                .team(true).teamMembers(4).isEnabled(true).track(true).build();
        when(eventRepository.findByCode("4X100M")).thenReturn(Optional.of(relay));
        ClassInfo cls = ClassInfo.builder().id(3L).name("高一1班").grade("高一年级").build();
        when(athleteRepository.findByName("张三")).thenReturn(List.of(
                com.sports.entity.athlete.Athlete.builder().id(7L).name("张三").classInfo(cls).build()));

        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                // 故意把报名表放在第 0 个 Sheet：若按物理顺序处理，运动员/项目都还不存在，整表必失败
                signupSheet("报名表", new String[][]{
                        {"高一年级", "高一1班", "张三", "2024001", "男", "4X100M", "A"}}),
                rosterSheet("全名单", new String[][]{{"高一年级", "高一1班", "张三", "2024001", "男"}}),
                gradeSheet("年级表", new String[][]{{"高一年级", "1"}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "乱序工作簿.xlsx")), Map.of());

        assertEquals(0, summaryOf(result).get("failed"), "按依赖顺序处理后不应有失败行");
        InOrder order = inOrder(excelService);
        order.verify(excelService).importRows(eq("grade"), anyList());
        order.verify(excelService).importRows(eq("roster"), anyList());
        order.verify(excelService).importRows(eq("signup"), anyList());
    }

    // ==================== 认不出就跳过，绝不硬猜 ====================

    @Test
    @DisplayName("认不出类型的 Sheet 跳过并给出原因，不影响其它 Sheet")
    void unknownSheetIsSkippedWithReason() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                SheetSpec.of("会议纪要", List.of("日期", "议题", "结论"), new String[][]{{"9月1日", "开幕式", "通过"}}),
                rosterSheet("全名单", new String[][]{{"高一年级", "高一1班", "张三", "2024001", "男"}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "混合.xlsx")), Map.of());

        Map<String, Object> skipped = sheetByName(result, "会议纪要");
        assertEquals(Boolean.TRUE, skipped.get("skipped"));
        assertNull(skipped.get("type"));
        assertNotNull(skipped.get("reason"));
        assertEquals(1, summaryOf(result).get("skippedSheets"));
        assertEquals(1, summaryOf(result).get("imported"));
        assertEquals(0, summaryOf(result).get("failed"));
    }

    @Test
    @DisplayName("人工指定类型 + 列映射：表头不可识别的 Sheet 也能导入")
    void overrideTypeAndColumnMap() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                SheetSpec.of("Sheet1", List.of("甲", "乙", "丙"),
                        new String[][]{{"高一年级", "张三", "2024001"}})));

        Map<String, Object> plan = new LinkedHashMap<>();
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("file", "手工指定.xlsx");
        entry.put("sheet", "Sheet1");
        entry.put("type", "roster");
        entry.put("columnMap", Map.of("0", "grade", "1", "name", "2", "studentId"));
        plan.put("sheets", List.of(entry));

        Map<String, Object> result = service.importAll(List.of(file(book, "手工指定.xlsx")), plan);

        Map<String, Object> sheet = sheetByName(result, "Sheet1");
        assertEquals("roster", sheet.get("type"));
        assertEquals("override", sheet.get("resolvedBy"));
        assertEquals(1, summaryOf(result).get("imported"));
        verify(athleteRepository).save(any());
    }

    // ==================== 多文件 ====================

    @Test
    @DisplayName("多文件一次导入：两个文件各自的 Sheet 都被处理")
    void multipleFilesInOneCall() {
        byte[] a = ExcelTestDataFactory.xlsxMulti(List.of(
                rosterSheet("全名单", new String[][]{{"高一年级", "高一1班", "张三", "2024001", "男"}})));
        byte[] b = ExcelTestDataFactory.xlsxMulti(List.of(
                rosterSheet("全名单", new String[][]{{"高二年级", "高二3班", "李四", "2024002", "女"}})));

        Map<String, Object> result = service.importAll(List.of(file(a, "高一.xlsx"), file(b, "高二.xlsx")), Map.of());

        assertEquals(2, summaryOf(result).get("files"));
        assertEquals(2, summaryOf(result).get("sheets"));
        assertEquals(2, summaryOf(result).get("imported"));
        assertEquals(0, summaryOf(result).get("failed"));
    }

    // ==================== 重跑：已存在归「跳过」而非「失败」 ====================

    @Test
    @DisplayName("重跑同一份工作簿：已存在的班级归入「跳过」，不报失败")
    void duplicateRowsCountAsSkipped() {
        when(classInfoRepository.existsByName("高一1班")).thenReturn(true);

        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                classSheet("班级表", new String[][]{{"高一1班", "高一年级", "王老师"}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "重跑.xlsx")), Map.of());

        Map<String, Object> sheet = sheetByName(result, "班级表");
        assertEquals(1, sheet.get("rowSkipped"));
        assertEquals(0, sheet.get("failed"));
        assertEquals(0, summaryOf(result).get("failed"));
        assertEquals(1, summaryOf(result).get("rowSkipped"));
    }

    @Test
    @DisplayName("汇总口径：summary.rowSkipped 必须含批内重复，且「已存在 = 跳过 - 重复 - 冲突」恒非负")
    void summarySkippedIncludesInBatchDuplicates() {
        // 真实日志踩到的坑：逐表展示用 rowSkipped + dup + conflict，汇总却只加 rowSkipped，
        // 于是完成日志里「已存在 = totalSkipped - totalDup - totalConflict」算成负数（实测 3-9=-6），
        // 前端「跳过(已存在/重复) N 行」也跟着少报。这里把两条口径钉死。
        when(classInfoRepository.existsByName("高一1班")).thenReturn(true);

        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                classSheet("班级表", new String[][]{
                        {"高一1班", "高一年级", "王老师"},   // 已存在 → 跳过
                        {"高一2班", "高一年级", "李老师"},   // 正常导入
                        {"高一2班", "高一年级", "李老师"}}))); // 批内重复 → 跳过

        Map<String, Object> result = service.importAll(List.of(file(book, "混合.xlsx")), Map.of());

        Map<String, Object> summary = summaryOf(result);
        int sheetSkipped = (int) sheetByName(result, "班级表").get("rowSkipped");
        int dup = (int) summary.get("duplicateRows");
        int conflict = (int) summary.get("conflictRows");
        int totalSkipped = (int) summary.get("rowSkipped");

        assertEquals(1, summary.get("imported"), "只有 高一2班 一行真正落库");
        assertEquals(1, dup, "批内重复 1 行");
        assertEquals(sheetSkipped, totalSkipped,
                "汇总与逐表口径必须一致（含重复），否则前端展示与完成日志都会偏小");
        assertTrue(totalSkipped - dup - conflict >= 0,
                "「已存在」不能是负数：totalSkipped=" + totalSkipped
                        + " dup=" + dup + " conflict=" + conflict);
        assertEquals(1, totalSkipped - dup - conflict, "已存在 1 行（高一1班）");
    }

    // ==================== 探测（不落库） ====================
    @Test
    @DisplayName("探测：返回真实 Sheet 名、判定类型、自动列映射与可否导入")
    void previewReportsSheetInventory() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                gradeSheet("年级表", new String[][]{{"高一年级", "1"}}),
                SheetSpec.of("会议纪要", List.of("日期", "议题"), new String[][]{{"9月1日", "开幕式"}})));

        Map<String, Object> preview = service.preview(List.of(file(book, "探测.xlsx")), Map.of());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sheets = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) preview.get("files")).get(0).get("sheets");
        assertEquals(2, sheets.size());
        assertEquals("年级表", sheets.get(0).get("sheetName"));
        assertEquals("grade", sheets.get(0).get("type"));
        assertEquals(Boolean.TRUE, sheets.get(0).get("importable"));
        assertEquals(Map.of("0", "name", "1", "sortOrder"), sheets.get(0).get("columnMap"));

        assertEquals("会议纪要", sheets.get(1).get("sheetName"));
        assertEquals(Boolean.FALSE, sheets.get(1).get("importable"));
        assertNotNull(sheets.get(1).get("reason"));
        verify(athleteRepository, never()).save(any());
    }

    @Test
    @DisplayName("「高一年级」这类按年级拆分的名单 Sheet 由表头判定为名单表，不会误当年级主数据")
    void perGradeRosterSheetIsNotMistakenForGradeMaster() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                rosterSheet("高一年级", new String[][]{{"高一年级", "高一1班", "张三", "2024001", "男"}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "分年级名单.xlsx")), Map.of());

        assertEquals("roster", sheetByName(result, "高一年级").get("type"));
        assertEquals("header", sheetByName(result, "高一年级").get("resolvedBy"));
        assertEquals(1, summaryOf(result).get("imported"));
    }

    @Test
    @DisplayName("空行不产生失败行；空 Sheet 不报错（跳过并说明原因）")
    void blankRowsIgnored() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                new SheetSpec("全名单", List.of("年级", "班级", "姓名", "学号", "性别"),
                        List.of(List.of("高一年级", "高一1班", "张三", "2024001", "男"),
                                List.of(" ", "", "", "", ""),
                                List.of("高一年级", "高一1班", "李四", "2024002", "女"))),
                new SheetSpec("班级表", List.of("班级名称", "年级", "班主任"), List.of())));

        Map<String, Object> result = service.importAll(List.of(file(book, "含空行.xlsx")), Map.of());

        // 关键断言：空行绝不能被算成「失败」——重复导入/手抖空行是最常见的情形
        assertEquals(2, sheetByName(result, "全名单").get("success"));
        assertEquals(0, sheetByName(result, "全名单").get("failed"));
        assertEquals(0, summaryOf(result).get("failed"));

        // 空 Sheet（只有表头、没有数据）：跳过且给出原因，不影响其它表
        Map<String, Object> emptySheet = sheetByName(result, "班级表");
        assertEquals(0, emptySheet.get("totalRows"));
        assertEquals(Boolean.FALSE, emptySheet.get("skipped"), "有表头可识别列，应可导入（只是 0 行）");
    }

    @Test
    @DisplayName("空白行判定：空 Map / 全空串 / 全空白符 都算空行")
    void blankRowDetection() {
        assertTrue(ExcelSheetReader.isBlankRow(Map.of()));
        assertTrue(ExcelSheetReader.isBlankRow(Map.of(0, "", 1, "   ")));
        assertFalse(ExcelSheetReader.isBlankRow(Map.of(0, "", 1, "张三")));
    }

    @Test
    @DisplayName("未选择文件：明确报错，不静默成功")
    void noFilesThrows() {
        assertThrows(RuntimeException.class, () -> service.importAll(List.of(), Map.of()));
    }

    @Test
    @DisplayName("ClassInfo 自动创建：名单表里出现的班级会被建出来")
    void rosterAutoCreatesClass() {
        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                rosterSheet("全名单", new String[][]{{"高一年级", "高一9班", "赵六", "2024009", "男"}})));

        service.importAll(List.of(file(book, "自动建班.xlsx")), Map.of());

        verify(classInfoRepository).save(any(ClassInfo.class));
        verify(athleteRepository).save(any());
    }

    // ==================== 名单+报名合并表（合一）：单 sheet ====================

    @Test
    @DisplayName("合一表：表头识别为 athlete_signup，建运动员+报名，项目为空只落运动员")
    void combinedRosterSignupSheet() {
        // 事件需先存在（合一表优先级在 eventsimple 之后，真实批次里事件已导入）
        when(eventRepository.findByCode("50M")).thenReturn(Optional.of(
                Event.builder().id(1L).code("50M").name("50米").isEnabled(true).build()));
        // 记录落库的运动员，供 processSignupRow 按姓名回查（mock 数据库不共享状态）
        Map<String, Athlete> savedByName = new java.util.HashMap<>();
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> {
            Athlete a = inv.getArgument(0);
            if (a.getName() != null) savedByName.put(a.getName(), a);
            return a;
        });
        when(athleteRepository.findByName(anyString())).thenAnswer(inv -> {
            Athlete a = savedByName.get(inv.getArgument(0));
            return a == null ? List.of() : List.of(a);
        });
        when(registrationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                SheetSpec.of("名单报名（合一）",
                        List.of("年级", "班级", "姓名", "学号", "性别", "号码布编号", "项目", "组号"),
                        new String[][]{
                                // 张三：未报名（项目留空）→ 只落运动员主数据
                                {"高一年级", "高一1班", "张三", "2024001", "男", "101", "", ""},
                                // 李四：报名 50米 → 同时写报名
                                {"高一年级", "高一1班", "李四", "2024002", "男", "102", "50M", ""}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "合一表.xlsx")), Map.of());

        Map<String, Object> sheet = sheetByName(result, "名单报名（合一）");
        assertEquals("athlete_signup", sheet.get("type"), "表头应识别为合一表");
        assertEquals("header", sheet.get("resolvedBy"));
        assertEquals(2, summaryOf(result).get("imported"), "两行都应成功（建人 + 建报名）");
        assertEquals(0, summaryOf(result).get("failed"));
        verify(athleteRepository, times(2)).save(any(Athlete.class));
        verify(registrationRepository, times(1)).save(any());
    }

    @Test
    @DisplayName("合一表重跑：运动员 upsert（不重复），报名已存在归「跳过」")
    void combinedRosterSignupRerunCountsAsSkipped() {
        when(eventRepository.findByCode("50M")).thenReturn(Optional.of(
                Event.builder().id(1L).code("50M").name("50米").isEnabled(true).build()));
        Athlete existing = Athlete.builder().id(7L).name("张三")
                .classInfo(ClassInfo.builder().id(3L).name("高一1班").build()).build();
        when(athleteRepository.findByStudentId("2024001")).thenReturn(Optional.of(existing));
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));
        when(registrationRepository.existsByAthleteIdAndEventId(7L, 1L)).thenReturn(true);

        byte[] book = ExcelTestDataFactory.xlsxMulti(List.of(
                SheetSpec.of("名单报名（合一）",
                        List.of("年级", "班级", "姓名", "学号", "性别", "号码布编号", "项目", "组号"),
                        new String[][]{{"高一年级", "高一1班", "张三", "2024001", "男", "101", "50M", ""}})));

        Map<String, Object> result = service.importAll(List.of(file(book, "合一重跑.xlsx")), Map.of());

        Map<String, Object> sheet = sheetByName(result, "名单报名（合一）");
        assertEquals(0, sheet.get("failed"));
        assertEquals(1, sheet.get("rowSkipped"), "报名已存在应归为跳过，而非失败");
    }
}
