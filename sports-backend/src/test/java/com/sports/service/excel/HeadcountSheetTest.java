package com.sports.service.excel;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 人数统计表识别与「每组需要人数」列落点单测 */
class HeadcountSheetTest {

    @Test
    void headcountSheetIsDetectedByHeaders() {
        String type = SheetTypeResolver.inferByHeader(
                List.of("项目编码", "每组需要人数", "上报人数"));
        assertEquals("headcount", type);
    }

    @Test
    void eventSimpleSheetIsNotStolenByHeadcount() {
        // 精简项目表也含「项目代码 / 每组人数」，但没有「上报人数」，不得被误判成人数统计
        String type = SheetTypeResolver.inferByHeader(
                List.of("项目代码", "项目名称", "每组人数", "每批组数", "项目类型", "场地号", "每批所需时间", "性别", "最大报名人数"));
        assertNotEquals("headcount", type, "没有「上报人数」列时不得误判为人数统计表");
    }

    @Test
    void headcountColumnsMapToAuthoritativeFields() {
        assertEquals("eventCode", ExcelColumnMapping.matchHeaderForType("headcount", "项目编码"));
        assertEquals("maxPerHeat", ExcelColumnMapping.matchHeaderForType("headcount", "每组需要人数"));
        assertEquals("reportedHeadcount", ExcelColumnMapping.matchHeaderForType("headcount", "上报人数"));
        assertNotNull(ExcelColumnMapping.fieldsOf("headcount"));
    }

    @Test
    void eventTemplateGroupColumnNowMeansNeededPerHeat() {
        assertEquals("maxPerHeat", ExcelColumnMapping.matchHeaderForType("eventsimple", "每组人数"));
        assertEquals("maxPerHeat", ExcelColumnMapping.matchHeaderForType("event", "每组次几人"));
    }
}
