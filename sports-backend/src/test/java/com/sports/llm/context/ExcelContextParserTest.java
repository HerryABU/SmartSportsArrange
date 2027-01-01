package com.sports.llm.context;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 Excel 表格上下文解析的行数上限与 Markdown 表格转义。 */
class ExcelContextParserTest {

    @Test
    void formatsRowsAndTruncates() {
        ExcelContextParser parser = new ExcelContextParser();
        LinkedHashMap<Integer, String> head = new LinkedHashMap<>();
        head.put(0, "项目");
        head.put(1, "报名人数");
        LinkedHashMap<Integer, String> row = new LinkedHashMap<>();
        row.put(0, "100|米");
        row.put(1, "24");
        String md = parser.formatSheet("报名表.xlsx", List.of(head, row, row, row), 2);
        assertTrue(md.contains("共 4 行，展示前 2 行"));
        assertTrue(md.contains("\\|"));
        assertTrue(md.contains("其余数据未纳入上下文"));
    }
}
