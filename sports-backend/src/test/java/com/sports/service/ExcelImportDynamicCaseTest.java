package com.sports.service;

import com.sports.entity.athlete.Athlete;
import com.sports.entity.clazz.ClassInfo;
import com.sports.entity.event.Event;
import com.sports.entity.result.Result;
import com.sports.entity.venue.Venue;
import com.sports.entity.registration.Registration;
import com.sports.repository.arrange.ArrangementRepository;
import com.sports.repository.athlete.AthleteRepository;
import com.sports.repository.clazz.ClassInfoRepository;
import com.sports.repository.event.EventRepository;
import com.sports.repository.event.EventRefereeRepository;
import com.sports.repository.event.EventScheduleRepository;
import com.sports.repository.venue.VenueRepository;
import com.sports.repository.referee.RefereeRepository;
import com.sports.service.venue.VenueService;
import com.sports.repository.registration.RegistrationRepository;
import com.sports.repository.result.ResultRepository;
import com.sports.support.ExcelTestDataFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Spy;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.sports.service.clazz.GradeService;
import com.sports.service.excel.exporting.ExcelExportService;
import com.sports.service.excel.importing.ExcelLegacyImportService;
import com.sports.service.excel.importing.ExcelPreviewService;
import com.sports.service.excel.importing.ExcelTemplateService;
import com.sports.service.excel.importing.ExcelService;
import com.sports.service.excel.importing.rows.AthleteRowsProcessor;
import com.sports.service.excel.importing.rows.EventRowsProcessor;
import com.sports.service.excel.importing.rows.ScoreRowsProcessor;
import com.sports.service.excel.sheet.SheetTypeResolver;

/**
 * Excel 导入「动态用例」测试——用例不再硬编码二进制样例，而是用 {@link ExcelTestDataFactory}
 * 现场生成 .xlsx（与生产模板同结构），再走真实的 {@code ExcelService.importWithMapping} 链路。
 *
 * <p>覆盖本轮新增三张表：全名单表(roster)、报名表(signup)、运动项目表(eventsimple)，
 * 并顺带验证「趣味运动会落在跑道场地 → occupiesTrack」「个人项目严禁填组号」等业务规则。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Excel 导入动态用例")
class ExcelImportDynamicCaseTest {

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
    /** ExcelService 新增依赖（年级表导入）——漏了会注入 null，年级行处理直接 NPE。 */
    @Mock private GradeService gradeService;

    /**
     * 行处理器已拆分到 rows/ 包：ExcelService 的 7 个构造依赖这里手动装配
     * （@Mock 仓库传给处理器，兼容门面只 mock —— 本测试只走真实行处理管线）。
     */
    private ExcelService excelService;

    @BeforeEach
    void wireExcelService() {
        // 行处理器已拆分到 rows/ 包：必须在 @Mock 注入之后构造（字段初始化器拿到的还是 null mock）
        excelService = spy(new ExcelService(
                new AthleteRowsProcessor(athleteRepository, classInfoRepository, eventRepository, registrationRepository),
                new EventRowsProcessor(eventRepository, venueRepository, venueService, gradeService),
                new ScoreRowsProcessor(resultRepository, registrationRepository, eventRepository, athleteRepository, arrangementRepository),
                mock(ExcelLegacyImportService.class), mock(ExcelTemplateService.class),
                mock(ExcelPreviewService.class), mock(ExcelExportService.class)));
    }

    // 与各模板列序严格一致的固定列映射（前端也是按此下发）
    private static final Map<String, String> ROSTER_MAP = Map.of(
            "0", "grade", "1", "className", "2", "name", "3", "studentId", "4", "gender");
    private static final Map<String, String> SIGNUP_MAP = Map.of(
            "0", "grade", "1", "className", "2", "name", "3", "studentId",
            "4", "gender", "5", "eventCode", "6", "teamTag");
    // 与 SheetTypeResolver.autoColumnMap("eventsimple", ...) 的真实口径一致：
    // 「每组人数」落到 maxPerHeat（每组需要人数），处理器再回退出团体标记。
    private static final Map<String, String> EVENTSIMPLE_MAP = Map.of(
            "0", "eventCode", "1", "eventName", "2", "maxPerHeat", "3", "concurrency",
            "4", "category", "5", "defaultVenueCode", "6", "perBatchMinutes");
    private static final Map<String, String> SCORE_MAP = Map.of(
            "0", "eventCode", "1", "athleteNumber", "2", "athleteName", "3", "rawTime",
            "4", "heat", "5", "lane", "6", "windSpeed", "7", "remark");

    private static MockMultipartFile file(byte[] bytes, String name) {
        return new MockMultipartFile("file", name,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
    }

    private static Map<String, Object> mapping(String type, Map<String, String> columnMap) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", type);
        m.put("hasHeader", true);
        m.put("columnMap", columnMap);
        return m;
    }

    // ==================== 运动员表（athlete，如「名单」Sheet） ====================

    @Test
    @DisplayName("运动员表：班级缺失按(年级,班级)自动创建，不再整表「班级不存在」失败")
    void athleteAutoCreateClass() {
        when(classInfoRepository.findByGradeAndName(anyString(), anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.findByName(anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.existsByCode(anyString())).thenReturn(false);
        when(classInfoRepository.save(any(ClassInfo.class))).thenAnswer(inv -> {
            ClassInfo c = inv.getArgument(0);
            c.setId(7L);
            return c;
        });
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.xlsx(
                List.of("姓名", "性别", "年级", "班级", "学号", "号码布编号"),
                new String[][]{{"李四", "女", "高三年级", "高三1班", "202610101", "30101"}});
        Map<String, String> map = Map.of(
                "0", "name", "1", "gender", "2", "grade", "3", "className", "4", "studentId", "5", "number");

        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "名单.xlsx"), mapping("athlete", map));

        assertEquals(1, result.get("success"), "班级缺失应自动建班，而非整行失败: " + result);
        assertEquals(0, result.get("failed"));

        ArgumentCaptor<Athlete> cap = ArgumentCaptor.forClass(Athlete.class);
        verify(athleteRepository).save(cap.capture());
        assertNotNull(cap.getValue().getClassInfo(), "应自动创建并关联班级");
        assertEquals("高三1班", cap.getValue().getClassInfo().getName());
        verify(classInfoRepository).save(any(ClassInfo.class));
    }

    // ==================== 模糊年级 / 模糊班级名 ====================

    @Test
    @DisplayName("模糊年级：高一 / 高一年级 / 10年级 / Grade 10 导入后统一存「高一」")
    void fuzzyGradeNormalizedOnImport() {
        when(classInfoRepository.findByGradeAndName(anyString(), anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.findByName(anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.existsByCode(anyString())).thenReturn(false);
        when(classInfoRepository.save(any(ClassInfo.class))).thenAnswer(inv -> {
            ClassInfo c = inv.getArgument(0);
            c.setId(1L);
            return c;
        });
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.xlsx(
                List.of("姓名", "性别", "年级", "班级", "学号", "号码布编号"),
                new String[][]{
                        {"张三", "男", "高一", "高一1班", "202610101", "30101"},
                        {"李四", "女", "高一年级", "高一年级1班", "202610102", "30102"},
                        {"王五", "男", "Grade 10", "10年级1班", "202610103", "30103"}});
        Map<String, String> map = Map.of(
                "0", "name", "1", "gender", "2", "grade", "3", "className", "4", "studentId", "5", "number");

        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "名单.xlsx"), mapping("athlete", map));

        assertEquals(3, result.get("success"), "三种年级写法都应导入成功: " + result);

        ArgumentCaptor<Athlete> athletes = ArgumentCaptor.forClass(Athlete.class);
        verify(athleteRepository, times(3)).save(athletes.capture());
        for (Athlete a : athletes.getAllValues()) {
            assertEquals("高一", a.getGrade(), "年级应归一化为「高一」: " + a.getName());
        }
        ArgumentCaptor<ClassInfo> classes = ArgumentCaptor.forClass(ClassInfo.class);
        verify(classInfoRepository, times(3)).save(classes.capture());
        for (ClassInfo c : classes.getAllValues()) {
            assertEquals("高一1班", c.getName(), "班级名应归一化为「高一1班」");
            assertEquals("高一", c.getGrade());
            assertEquals(10, c.getGradeOrder(), "gradeOrder 应算作 10");
        }
    }

    @Test
    @DisplayName("模糊班级：存量「高一年级1班」与本次「高一1班」视为同一班，复用不重复建班")
    void fuzzyClassKeyReusesExistingClass() {
        ClassInfo existing = ClassInfo.builder().name("高一年级1班").grade("高一年级").build();
        existing.setId(1L);

        when(classInfoRepository.findAll()).thenReturn(List.of(existing));
        when(classInfoRepository.findByGradeAndName(anyString(), anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.findByName(anyString())).thenReturn(Optional.empty());
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.xlsx(
                List.of("姓名", "性别", "年级", "班级", "学号", "号码布编号"),
                new String[][]{{"赵六", "男", "10年级", "高一1班", "202610201", "30201"}});
        Map<String, String> map = Map.of(
                "0", "name", "1", "gender", "2", "grade", "3", "className", "4", "studentId", "5", "number");

        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "名单.xlsx"), mapping("athlete", map));

        assertEquals(1, result.get("success"), "应复用既有班级: " + result);
        ArgumentCaptor<Athlete> cap = ArgumentCaptor.forClass(Athlete.class);
        verify(athleteRepository).save(cap.capture());
        assertNotNull(cap.getValue().getClassInfo(), "应关联到既有班级");
        assertEquals(1L, cap.getValue().getClassInfo().getId(), "应复用存量「高一年级1班」而非新建");
        verify(classInfoRepository, never()).save(any(ClassInfo.class));
    }

    // ==================== 全名单表（roster） ====================

    @Test
    @DisplayName("全名单表：班级缺失自动创建 + 运动员新建/性别归一")
    void rosterAutoCreateClass() {
        when(classInfoRepository.findByGradeAndName(anyString(), anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.findByName(anyString())).thenReturn(Optional.empty());
        when(classInfoRepository.existsByCode(anyString())).thenReturn(false);
        when(classInfoRepository.save(any(ClassInfo.class))).thenAnswer(inv -> {
            ClassInfo c = inv.getArgument(0);
            c.setId(1L);
            return c;
        });
        when(athleteRepository.findByStudentId(anyString())).thenReturn(Optional.empty());
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.roster(new String[][]{
                {"高一年级", "高一1班", "张三", "2024001", "男"}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "全名单表.xlsx"), mapping("roster", ROSTER_MAP));

        assertEquals(1, result.get("success"));
        assertEquals(0, result.get("failed"));

        ArgumentCaptor<Athlete> cap = ArgumentCaptor.forClass(Athlete.class);
        verify(athleteRepository).save(cap.capture());
        Athlete saved = cap.getValue();
        assertEquals("张三", saved.getName());
        assertEquals("M", saved.getGender(), "男 → M");
        assertEquals("2024001", saved.getStudentId());
        assertNotNull(saved.getClassInfo(), "班级缺失时应自动创建并关联");
        assertEquals("高一1班", saved.getClassInfo().getName());
        verify(classInfoRepository).save(any(ClassInfo.class));
    }

    @Test
    @DisplayName("全名单表：按学号 upsert（已存在则更新，不重复建档）")
    void rosterUpsertExisting() {
        ClassInfo ci = ClassInfo.builder().id(5L).name("高一1班").grade("高一年级").build();
        Athlete existing = Athlete.builder().id(9L).name("旧名").studentId("2024001").build();
        when(classInfoRepository.findByGradeAndName("高一", "高一1班")).thenReturn(Optional.of(ci));
        when(athleteRepository.findByStudentId("2024001")).thenReturn(Optional.of(existing));
        when(athleteRepository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.roster(new String[][]{
                {"高一年级", "高一1班", "张三", "2024001", "男"}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "全名单表.xlsx"), mapping("roster", ROSTER_MAP));

        assertEquals(1, result.get("success"));
        verify(athleteRepository).save(existing);       // 同一实例被更新
        assertEquals("张三", existing.getName(), "应更新为新姓名");
        assertSame(ci, existing.getClassInfo());
        verify(classInfoRepository, never()).save(any(ClassInfo.class));  // 班级已存在，不新建
    }

    // ==================== 报名表（signup） ====================

    @Test
    @DisplayName("报名表：团体/接力 组号 → teamTag，置 approved/offline")
    void signupTeamTag() {
        Event relay = Event.builder().id(10L).code("4X100M").name("4×100米接力")
                .team(true).teamMembers(4).build();
        Athlete a = Athlete.builder().id(7L).name("张三").studentId("2024001").build();
        when(eventRepository.findByCode(anyString())).thenReturn(Optional.empty());
        when(eventRepository.findByNameAndIsEnabledTrue(eq("4×100米接力"))).thenReturn(Optional.of(relay));
        when(athleteRepository.findByStudentId("2024001")).thenReturn(Optional.of(a));
        when(registrationRepository.existsByAthleteIdAndEventId(7L, 10L)).thenReturn(false);
        when(registrationRepository.save(any(Registration.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.signup(new String[][]{
                {"高一年级", "高一1班", "张三", "2024001", "男", "4×100米接力", "A"}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "报名表.xlsx"), mapping("signup", SIGNUP_MAP));

        assertEquals(1, result.get("success"));
        ArgumentCaptor<Registration> cap = ArgumentCaptor.forClass(Registration.class);
        verify(registrationRepository).save(cap.capture());
        Registration reg = cap.getValue();
        assertEquals("A", reg.getTeamTag(), "组号应写入 teamTag");
        assertTrue(reg.getTeam(), "接力项目应标记团体");
        assertEquals("approved", reg.getStatus());
        assertEquals("offline", reg.getSource());
        assertSame(relay, reg.getEvent());
        assertSame(a, reg.getAthlete());
    }

    @Test
    @DisplayName("报名表：个人项目填组号 → 报错且不落库")
    void signupIndividualRejectsTeamTag() {
        Event individual = Event.builder().id(11L).code("100M").name("100米")
                .team(false).teamMembers(1).build();
        Athlete a = Athlete.builder().id(7L).name("张三").studentId("2024001").build();
        when(eventRepository.findByCode(anyString())).thenReturn(Optional.empty());
        when(eventRepository.findByNameAndIsEnabledTrue(eq("100米"))).thenReturn(Optional.of(individual));
        when(athleteRepository.findByStudentId("2024001")).thenReturn(Optional.of(a));

        byte[] xlsx = ExcelTestDataFactory.signup(new String[][]{
                {"高一年级", "高一1班", "张三", "2024001", "男", "100米", "A"}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "报名表.xlsx"), mapping("signup", SIGNUP_MAP));

        assertEquals(0, result.get("success"));
        assertEquals(1, result.get("failed"), "个人项目填组号应失败");
        verify(registrationRepository, never()).save(any(Registration.class));
    }

    // ==================== 运动项目表（eventsimple） ====================

    @Test
    @DisplayName("运动项目表：趣味运动会落在跑道场地 → funSports + occupiesTrack（与径赛错开）")
    void eventsimpleFunOnTrackVenue() {
        Venue track = Venue.builder().code("TRACK").name("主跑道").type("track").build();
        when(eventRepository.existsByCode("TUG")).thenReturn(false);
        when(venueRepository.findByCode("TRACK")).thenReturn(Optional.of(track));
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.eventsimple(new String[][]{
                {"TUG", "拔河", "15", "1", "趣味运动会", "TRACK", "300"}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "运动项目表.xlsx"), mapping("eventsimple", EVENTSIMPLE_MAP));

        assertEquals(1, result.get("success"));
        ArgumentCaptor<Event> cap = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository).save(cap.capture());
        Event ev = cap.getValue();
        assertTrue(ev.getFunSports(), "趣味运动会应标记 funSports");
        assertTrue(ev.getOccupiesTrack(), "落在跑道场地应置 occupiesTrack 以便与径赛错开");
        assertTrue(ev.getTeam(), "每组人数 15 > 1 应标记团体");
        assertEquals(15, ev.getTeamMembers().intValue());
        assertEquals("TRACK", ev.getDefaultVenueCode());
    }

    @Test
    @DisplayName("运动项目表：径赛按每批组数置道次，且非跑道场地不置 occupiesTrack")
    void eventsimpleTrackLaneCount() {
        when(eventRepository.existsByCode("100M")).thenReturn(false);
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.eventsimple(new String[][]{
                {"100M", "100米", "1", "6", "径赛", "TRACK", "20"}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "运动项目表.xlsx"), mapping("eventsimple", EVENTSIMPLE_MAP));

        assertEquals(1, result.get("success"));
        ArgumentCaptor<Event> cap = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository).save(cap.capture());
        Event ev = cap.getValue();
        assertTrue(ev.getTrack());
        assertEquals(6, ev.getLaneCount().intValue(), "径赛道次 = 每批组数");
        assertFalse(ev.getFunSports());
        assertFalse(ev.getOccupiesTrack(), "径赛本身不置 occupiesTrack");
    }

    @Test
    @DisplayName("运动项目表（额外别名库 11 列）：项目地点/组人数/批次组数/批时间/场地容量/最大人数/实际人数 全字段落库")
    void eventsimpleAliasHeadersImportFullFields() {
        when(eventRepository.existsByCode("EXA1")).thenReturn(false);
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));

        List<String> headers = List.of("项目代码", "项目名称", "项目地点代码", "项目地点", "组人数",
                "批次组数", "批时间", "场地容量", "项目最大人数", "项目实际人数", "性别");
        byte[] xlsx = ExcelTestDataFactory.xlsx(headers, new String[][]{
                {"EXA1", "冒烟别名项目", "TRACK", "田径场", "4", "5", "25", "6", "40", "12", "男子组"}});
        Map<String, String> autoMap =
                com.sports.service.excel.sheet.SheetTypeResolver.autoColumnMap("eventsimple", headers);
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "运动项目表.xlsx"), mapping("eventsimple", autoMap));

        assertEquals(1, result.get("success"), "别名列应全部识别并导入: " + result);
        ArgumentCaptor<Event> cap = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository).save(cap.capture());
        Event ev = cap.getValue();
        assertEquals("EXA1", ev.getCode());
        assertEquals("冒烟别名项目", ev.getName());
        assertEquals("TRACK", ev.getDefaultVenueCode());
        assertEquals("田径场", ev.getDefaultVenue());
        assertEquals(4, ev.getMaxPerHeat().intValue());
        assertEquals(4, ev.getTeamMembers().intValue());
        assertTrue(ev.getTeam(), "组人数 4 > 1 应标记团体");
        assertEquals(5, ev.getConcurrency().intValue());
        assertEquals(25, ev.getPerBatchMinutes().intValue());
        assertEquals(6, ev.getLaneCount().intValue(), "显式场地容量应优先于每批组数推导");
        assertEquals(40, ev.getMaxParticipants().intValue());
        assertEquals(12, ev.getReportedHeadcount().intValue());
        assertEquals("男子组", ev.getGenderLimit());
    }

    // ==================== 场地表（venue）导入 ====================

    @Test
    @DisplayName("场地表：编码/名称/类型/容量/并行数/排序/启用 全字段落库，且「是」解析为启用")
    void venueImportFullFields() {
        when(venueRepository.existsByCode(anyString())).thenReturn(false);
        when(venueService.create(any(Venue.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.xlsx(
                List.of("场地编码", "场地名称", "类型", "可容纳项目数", "最大并行数", "排序", "启用"),
                new String[][]{
                        {"TRACK", "主跑道", "径赛", "1", "8", "1", "是"},
                        {"FIELD_A", "田赛A区", "田赛", "6", "3", "2", "是"}});
        Map<String, String> map = Map.of(
                "0", "code", "1", "name", "2", "type", "3", "capacity",
                "4", "parallelMax", "5", "sortOrder", "6", "enabled");

        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "场地表.xlsx"), mapping("venue", map));

        assertEquals(2, result.get("success"), "两行场地都应导入成功: " + result);
        assertEquals(0, result.get("failed"));

        ArgumentCaptor<Venue> cap = ArgumentCaptor.forClass(Venue.class);
        verify(venueService, times(2)).create(cap.capture());
        Venue track = cap.getAllValues().get(0);
        assertEquals("TRACK", track.getCode());
        assertEquals("主跑道", track.getName());
        assertEquals("径赛", track.getType());
        assertEquals(1, track.getCapacity());
        assertEquals(8, track.getParallelMax());
        assertEquals(1, track.getSortOrder());
        assertTrue(Boolean.TRUE.equals(track.getEnabled()), "「是」应解析为启用");
        Venue field = cap.getAllValues().get(1);
        assertEquals("FIELD_A", field.getCode());
        assertEquals(3, field.getParallelMax());
        assertEquals(2, field.getSortOrder());
    }

    @Test
    @DisplayName("场地表：编码缺失或重复应整行失败（不污染已落库场地）")
    void venueImportRejectsBadCode() {
        // 第一行 TRACK 不存在 → 成功；第二行重复 TRACK → 失败
        when(venueRepository.existsByCode("TRACK")).thenReturn(false).thenReturn(true);
        when(venueService.create(any(Venue.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.xlsx(
                List.of("场地编码", "场地名称", "类型", "启用"),
                new String[][]{
                        {"TRACK", "主跑道", "径赛", "是"},
                        {"TRACK", "重复跑道", "径赛", "是"}});
        Map<String, String> map = Map.of("0", "code", "1", "name", "2", "type", "3", "enabled");

        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "场地表.xlsx"), mapping("venue", map));

        assertEquals(1, result.get("success"), "仅首行应成功: " + result);
        assertEquals(1, result.get("failed"), "重复编码应失败: " + result);
        verify(venueService, times(1)).create(any(Venue.class));
    }

    // ==================== 成绩表（score，upsert） ====================

    @Test
    @DisplayName("成绩表：新建成绩——(项目,运动员) 无记录时落库，时间解析为秒、状态 valid")
    void scoreCreate() {
        Event event = Event.builder().id(20L).code("100M").name("100米").build();
        Athlete a = Athlete.builder().id(21L).name("张三").number("010101").build();
        when(eventRepository.findByCode("100M")).thenReturn(Optional.of(event));
        when(athleteRepository.findByNumber("010101")).thenReturn(Optional.of(a));
        when(arrangementRepository.findByEventIdAndAthleteId(20L, 21L)).thenReturn(Optional.empty());
        when(resultRepository.findByEventIdAndAthleteId(20L, 21L)).thenReturn(Optional.empty());
        when(resultRepository.save(any(Result.class))).thenAnswer(inv -> inv.getArgument(0));

        byte[] xlsx = ExcelTestDataFactory.score(new String[][]{
                {"100M", "010101", "张三", "12.34", "1", "3", "", ""}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "成绩表.xlsx"), mapping("score", SCORE_MAP));

        assertEquals(1, result.get("success"), "成绩应导入成功: " + result);
        assertEquals(0, result.get("failed"));
        ArgumentCaptor<Result> cap = ArgumentCaptor.forClass(Result.class);
        verify(resultRepository).save(cap.capture());
        Result r = cap.getValue();
        assertEquals("12.34", r.getRawTime());
        assertEquals(12.34, r.getTimeSeconds(), 1e-9);
        assertEquals("valid", r.getStatus());
        assertEquals("final", r.getRound());
        assertSame(event, r.getEvent());
        assertSame(a, r.getAthlete());
    }

    @Test
    @DisplayName("成绩表：重复导入同一(项目,运动员)——成绩一致则幂等跳过，不一致则就地更新")
    void scoreUpsertUpdate() {
        Event event = Event.builder().id(20L).code("100M").name("100米").build();
        Athlete a = Athlete.builder().id(21L).name("张三").number("010101").build();
        Result existing = Result.builder().id(99L).event(event).athlete(a)
                .rawTime("11.00").timeSeconds(11.0).status("valid").round("final").build();
        when(eventRepository.findByCode("100M")).thenReturn(Optional.of(event));
        when(athleteRepository.findByNumber("010101")).thenReturn(Optional.of(a));
        when(arrangementRepository.findByEventIdAndAthleteId(20L, 21L)).thenReturn(Optional.empty());
        when(resultRepository.findByEventIdAndAthleteId(20L, 21L)).thenReturn(Optional.of(existing));
        when(resultRepository.save(any(Result.class))).thenAnswer(inv -> inv.getArgument(0));

        // 不一致的成绩 → 应更新已有记录（而非整行失败）
        byte[] xlsx = ExcelTestDataFactory.score(new String[][]{
                {"100M", "010101", "张三", "12.34", "1", "3", "", ""}});
        Map<String, Object> result = excelService.importWithMapping(
                file(xlsx, "成绩表.xlsx"), mapping("score", SCORE_MAP));

        assertEquals(1, result.get("success"), "更新也应计为成功: " + result);
        assertEquals(0, result.get("failed"));
        verify(resultRepository).save(existing);            // 同一实例被更新
        assertEquals("12.34", existing.getRawTime(), "成绩应被新值覆盖");
        assertEquals(12.34, existing.getTimeSeconds(), 1e-9);
        assertSame(event, existing.getEvent());
        assertSame(a, existing.getAthlete());

        // 一致的成绩 → 幂等跳过（不调用 save）
        Result existing2 = Result.builder().id(99L).event(event).athlete(a)
                .rawTime("12.34").timeSeconds(12.34).status("valid").round("final").build();
        when(resultRepository.findByEventIdAndAthleteId(20L, 21L)).thenReturn(Optional.of(existing2));
        byte[] xlsx2 = ExcelTestDataFactory.score(new String[][]{
                {"100M", "010101", "张三", "12.34", "1", "3", "", ""}});
        Map<String, Object> r2 = excelService.importWithMapping(
                file(xlsx2, "成绩表.xlsx"), mapping("score", SCORE_MAP));
        assertEquals(1, r2.get("success"));
        verify(resultRepository, times(1)).save(any(Result.class)); // 跳过分支不落库
    }
}
