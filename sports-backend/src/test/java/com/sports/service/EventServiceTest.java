package com.sports.service;

import com.alibaba.excel.EasyExcel;
import com.sports.entity.event.Event;
import com.sports.repository.event.EventRepository;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.sports.service.event.EventService;
import com.sports.service.event.EventImportExportService;
import com.sports.service.event.EventPresetService;

/**
 * 项目服务测试。
 *
 * <p>重点覆盖「部分更新（PATCH）语义」：Event 多数字段带 Java 初始化默认值
 * （track=true、laneCount=8 …），若按“非空即覆盖”实现，只改一个字段的批量修改
 * 会把其它字段改回默认值（典型：批量改并发把田赛改成径赛）。</p>
 */
@ExtendWith(MockitoExtension.class)
class EventServiceTest {

    @Mock private EventRepository eventRepository;
    /** 列表回填「已审核报名人数」与双向折算的基数查询要用（缺 @Mock 会注入 null） */
    @Mock private com.sports.repository.registration.RegistrationRepository registrationRepository;

    private EventService eventService;

    @BeforeEach
    void wireEventServices() {
        eventService = new EventService(eventRepository, registrationRepository,
                new EventPresetService(eventRepository), new EventImportExportService(eventRepository));
    }

    private Event fieldEvent() {
        return Event.builder().id(96L).code("SWIM_M").name("50米蛙泳(男子)")
                .track(false).laneCount(0).defaultLanes(1).category("田赛")
                .gradeGroup("高一年级").genderLimit("男子组").isEnabled(true).build();
    }

    private void stubSave(Long id, Event existing) {
        when(eventRepository.findById(id)).thenReturn(Optional.of(existing));
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    /** 只提交 concurrency 时，田赛类型/道次/分类必须保持不变 */
    @Test
    void partialUpdateKeepsUntouchedFields() {
        Event existing = fieldEvent();
        stubSave(96L, existing);

        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("concurrency", 4);

        Event saved = eventService.update(96L, patch);

        assertEquals(4, saved.getConcurrency());
        assertEquals(Boolean.FALSE, saved.getTrack(), "只改并发不应把田赛改成径赛");
        assertEquals(0, saved.getLaneCount(), "田赛道次应保持 0");
        assertEquals("田赛", saved.getCategory());
    }

    /** 显式提交 isTrack=true 时仍应正常生效（不是“什么都不改”） */
    @Test
    void explicitTrackChangeStillApplies() {
        Event existing = fieldEvent();
        stubSave(96L, existing);

        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("isTrack", true);
        patch.put("laneCount", 6);

        Event saved = eventService.update(96L, patch);

        assertEquals(Boolean.TRUE, saved.getTrack());
        assertEquals(6, saved.getLaneCount());
    }

    /**
     * Excel 表格2 导入：I 列（场地编码，折中布局第 9 列）应落入 defaultVenueCode。
     * 直接覆盖「Excel 案例也要有」的核对项——游泳指定独立场馆编码 SWIM。
     */
    @Test
    void importTable2RowPopulatesDefaultVenueCode() {
        // 折中布局 16 列：A代码/B项目/C是否田径/D道次/E顺序号/F每组次几人/G捆绑字母/
        // H并行数/I场地编码/J性别/K年级组/L是否团体/M团体人数/N场地/O最大用时/P间隔
        List<String> header = List.of("代码", "项目", "是否田径", "道次", "顺序号", "每组次几人",
                "捆绑字母", "并行数", "场地编码", "性别", "年级组", "是否团体", "团体人数",
                "场地", "最大用时(分)", "间隔(分)");
        List<String> data = List.of("SWIM_M", "50米蛙泳(男子)", "否", "0",
                "1", "4", "", "4", "SWIM", "男子组", "高一年级", "否", "0", "游泳馆", "25", "10");
        String csv = String.join(",", header) + "\n" + String.join(",", data);

        MultipartFile file = new CsvMultipartFile("events.csv", csv);
        when(eventRepository.existsByCode("SWIM_M")).thenReturn(false);
        List<Event> captured = new ArrayList<>();
        when(eventRepository.save(any(Event.class))).thenAnswer(inv -> {
            Event e = inv.getArgument(0);
            captured.add(e);
            return e;
        });

        Map<String, Object> result = eventService.importEvents(file);

        assertEquals(1, result.get("success"), "应成功导入 1 行");
        assertEquals("table2", result.get("layout"));
        assertEquals(1, captured.size());
        assertEquals("SWIM", captured.get(0).getDefaultVenueCode(), "I 列场地编码应写入 defaultVenueCode");
    }

    /**
     * Excel 导出：项目的 defaultVenueCode 应出现在第 I 列（索引 8，折中布局场地编码列）。
     * 覆盖「Excel 案例也要有」的反向核对——导出文件含场地编码。
     */
    @Test
    void exportEventsWritesVenueCodeInColumnO() throws IOException {
        Event swim = Event.builder().id(97L).code("SWIM_M").name("50米蛙泳(男子)")
                .track(false).laneCount(0).defaultLanes(1).category("田赛")
                .gradeGroup("高一年级").genderLimit("男子组").isEnabled(true)
                .defaultVenueCode("SWIM").sortOrder(0).build();
        when(eventRepository.findByIsEnabledTrueOrderBySortOrderAsc()).thenReturn(List.of(swim));

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        HttpServletResponse resp = mock(HttpServletResponse.class);
        ServletOutputStream sos = new ServletOutputStream() {
            @Override public void write(int b) { bos.write(b); }
            @Override public boolean isReady() { return true; }
            @Override public void setWriteListener(jakarta.servlet.WriteListener wl) { }
        };
        when(resp.getOutputStream()).thenReturn(sos);

        eventService.exportEvents(resp);

        List<Map<Integer, String>> rows = EasyExcel.read(new java.io.ByteArrayInputStream(bos.toByteArray()))
                .sheet().headRowNumber(0).doReadSync();
        Map<Integer, String> dataRow = rows.stream()
                .filter(r -> "SWIM_M".equals(r.get(0))).findFirst().orElseThrow();
        assertEquals("SWIM", dataRow.get(8), "导出的第 I 列（场地编码）应为 SWIM");
    }

    /**
     * 年级筛选语义：项目年级组为空 / "all" / 空白 表示「全年级」，按任意具体年级筛选均可见；
     * 含该具体年级的项目也可见；其它年级的项目被剔除。无年级筛选时全部可见。
     */
    @Test
    void listGradeAllAndEmptyMatchAnyGradeFilter() {
        Event all = Event.builder().id(1L).code("A").name("A").gradeGroup("all").isEnabled(true).build();
        Event empty = Event.builder().id(2L).code("B").name("B").gradeGroup("").isEnabled(true).build();
        Event specific = Event.builder().id(3L).code("C").name("C").gradeGroup("高一年级").isEnabled(true).build();
        Event other = Event.builder().id(4L).code("D").name("D").gradeGroup("高二年级").isEnabled(true).build();
        when(eventRepository.findByIsEnabledTrueOrderBySortOrderAsc()).thenReturn(List.of(all, empty, specific, other));

        List<Event> r1 = eventService.list("高一年级", null, null);
        assertEquals(3, r1.size(), "all/空/高一年级 应命中，高二年级 应剔除");
        assertTrue(r1.stream().anyMatch(e -> "A".equals(e.getCode())), "all 项目应可见");
        assertTrue(r1.stream().anyMatch(e -> "B".equals(e.getCode())), "空年级项目应可见");
        assertTrue(r1.stream().anyMatch(e -> "C".equals(e.getCode())), "高一年级项目应可见");
        assertFalse(r1.stream().anyMatch(e -> "D".equals(e.getCode())), "高二年级项目应被剔除");

        List<Event> r2 = eventService.list(null, null, null);
        assertEquals(4, r2.size(), "不筛选年级时全部可见");
    }

    /** 最小 MultipartFile 桩，仅支撑 CSV 导入路径（getBytes / getOriginalFilename） */
    static class CsvMultipartFile implements MultipartFile {
        private final String name;
        private final byte[] bytes;
        CsvMultipartFile(String name, String content) {
            this.name = name;
            this.bytes = content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        public String getName() { return name; }
        public String getOriginalFilename() { return name; }
        public String getContentType() { return "text/csv"; }
        public boolean isEmpty() { return bytes.length == 0; }
        public long getSize() { return bytes.length; }
        public byte[] getBytes() { return bytes; }
        public InputStream getInputStream() { return new java.io.ByteArrayInputStream(bytes); }
        public void transferTo(java.io.File dest) throws IOException { java.nio.file.Files.write(dest.toPath(), bytes); }
    }
}
