package com.sports.service.excel.importing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import com.sports.service.excel.sheet.SheetTypeResolver;

/**
 * 额外别名库（{@link ExcelAliasLibrary}）与运动项目表（eventsimple）的列名落位测试。
 *
 * <p>覆盖业务工作簿常见的另一套 11 列：项目代码 / 项目名称 / 项目地点代码 / 项目地点 /
 * 组人数 / 批次组数 / 批时间 / 场地容量 / 项目最大人数 / 项目实际人数 / 性别。</p>
 */
@DisplayName("额外别名库：运动项目表业务列名落位")
class ExcelAliasLibraryTest {

    /** 业务工作簿常见的 11 列（另一套别名）。 */
    private static final List<String> ALIAS_HEADERS = List.of(
            "项目代码", "项目名称", "项目地点代码", "项目地点", "组人数",
            "批次组数", "批时间", "场地容量", "项目最大人数", "项目实际人数", "性别");

    @Test
    @DisplayName("11 个别名表头逐一落到 eventsimple 处理器真正读取的字段")
    void allAliasHeadersMapped() {
        assertEquals("eventCode", ExcelColumnMapping.matchHeaderForType("eventsimple", "项目代码"));
        assertEquals("eventName", ExcelColumnMapping.matchHeaderForType("eventsimple", "项目名称"));
        // 「项目地点代码」不能被主表短别名「项目」抢成 eventCode
        assertEquals("defaultVenueCode", ExcelColumnMapping.matchHeaderForType("eventsimple", "项目地点代码"));
        assertEquals("defaultVenue", ExcelColumnMapping.matchHeaderForType("eventsimple", "项目地点"));
        assertEquals("maxPerHeat", ExcelColumnMapping.matchHeaderForType("eventsimple", "组人数"));
        assertEquals("concurrency", ExcelColumnMapping.matchHeaderForType("eventsimple", "批次组数"));
        assertEquals("perBatchMinutes", ExcelColumnMapping.matchHeaderForType("eventsimple", "批时间"));
        assertEquals("laneCount", ExcelColumnMapping.matchHeaderForType("eventsimple", "场地容量"));
        assertEquals("maxParticipants", ExcelColumnMapping.matchHeaderForType("eventsimple", "项目最大人数"));
        assertEquals("reportedHeadcount", ExcelColumnMapping.matchHeaderForType("eventsimple", "项目实际人数"));
        assertEquals("gender", ExcelColumnMapping.matchHeaderForType("eventsimple", "性别"));
    }

    @Test
    @DisplayName("自动列映射：11 列全部命中，无未识别列")
    void autoColumnMapCoversAllAliasColumns() {
        Map<String, String> mapped = SheetTypeResolver.autoColumnMap("eventsimple", ALIAS_HEADERS);
        assertEquals(ALIAS_HEADERS.size(), mapped.size(), "每一列都必须有落点: " + mapped);
        assertEquals("eventCode", mapped.get("0"));
        assertEquals("eventName", mapped.get("1"));
        assertEquals("defaultVenueCode", mapped.get("2"));
        assertEquals("defaultVenue", mapped.get("3"));
        assertEquals("maxPerHeat", mapped.get("4"));
        assertEquals("concurrency", mapped.get("5"));
        assertEquals("perBatchMinutes", mapped.get("6"));
        assertEquals("laneCount", mapped.get("7"));
        assertEquals("maxParticipants", mapped.get("8"));
        assertEquals("reportedHeadcount", mapped.get("9"));
        assertEquals("gender", mapped.get("10"));
    }

    @Test
    @DisplayName("表头指纹：这套 11 列判成 eventsimple（不被 event 表格2 抢走）")
    void headerFingerprintResolvesEventSimple() {
        assertEquals("eventsimple", SheetTypeResolver.inferByHeader(ALIAS_HEADERS));
    }

    @Test
    @DisplayName("原有模板别名不回归：每组人数/场地号/每批组数/每批所需时间/最大报名人数")
    void legacyTemplateAliasesUnchanged() {
        assertEquals("maxPerHeat", ExcelColumnMapping.matchHeaderForType("eventsimple", "每组人数"));
        assertEquals("defaultVenueCode", ExcelColumnMapping.matchHeaderForType("eventsimple", "场地号"));
        assertEquals("defaultVenueCode", ExcelColumnMapping.matchHeaderForType("eventsimple", "场地编码"));
        assertEquals("concurrency", ExcelColumnMapping.matchHeaderForType("eventsimple", "每批组数"));
        assertEquals("perBatchMinutes", ExcelColumnMapping.matchHeaderForType("eventsimple", "每批所需时间(分)"));
        assertEquals("maxParticipants", ExcelColumnMapping.matchHeaderForType("eventsimple", "最大报名人数"));
        assertEquals("teamMembers", ExcelColumnMapping.matchHeaderForType("eventsimple", "每队人数"));
    }

    @Test
    @DisplayName("字段标签集补齐：项目地点 / 场地容量 / 项目实际人数")
    void typeFieldsContainNewLabels() {
        Map<String, String> fields = ExcelColumnMapping.fieldsOf("eventsimple");
        assertTrue(fields.containsKey("defaultVenue"), "缺 defaultVenue 标签");
        assertTrue(fields.containsKey("laneCount"), "缺 laneCount 标签");
        assertTrue(fields.containsKey("reportedHeadcount"), "缺 reportedHeadcount 标签");
    }

    @Test
    @DisplayName("别名库独立可查：只登记 eventsimple，不影响其它类型")
    void aliasLibraryScopedToEventSimple() {
        Map<String, String> extra = ExcelAliasLibrary.aliasesOf("eventsimple");
        assertEquals("maxPerHeat", extra.get("组人数"));
        assertEquals("laneCount", extra.get("场地容量"));
        assertTrue(ExcelAliasLibrary.aliasesOf("event").isEmpty(), "event 类型暂不启用额外别名库");
        assertTrue(ExcelAliasLibrary.aliasesOf("roster").isEmpty());
    }
}
