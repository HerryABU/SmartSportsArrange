package com.sports.llm.context;

import com.alibaba.excel.EasyExcel;
import com.sports.common.web.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把用户上传的 Excel 解析成有界的 Markdown 表格，作为大模型上下文。
 *
 * <p>只取前 N 行、前 16 列、最多 3 个 Sheet，避免大表把上下文撑爆；
 * 超限时明确标注「已截断」，让模型知道看到的不是全量数据。</p>
 */
@Slf4j
@Component
public class ExcelContextParser {

    private static final int MAX_SHEETS = 3;
    private static final int MAX_COLS = 16;
    private static final long MAX_BYTES = 10L * 1024 * 1024;

    public String parse(MultipartFile file, int maxRows) {
        if (file == null || file.isEmpty()) return "";
        String name = file.getOriginalFilename() == null ? "upload.xlsx" : file.getOriginalFilename();
        if (!name.toLowerCase().matches(".*\\.(xlsx|xls|csv)$")) {
            throw BusinessException.badRequest("仅支持 .xlsx / .xls / .csv 文件");
        }
        if (file.getSize() > MAX_BYTES) {
            throw BusinessException.badRequest("Excel 文件不能超过 10 MB");
        }
        int limit = Math.max(5, Math.min(300, maxRows));
        try {
            List<Map<Integer, String>> rows = EasyExcel.read(file.getInputStream())
                    .sheet(0).headRowNumber(0).doReadSync();
            return formatSheet(name, rows, limit);
        } catch (IOException e) {
            throw new RuntimeException("读取 Excel 失败: " + e.getMessage(), e);
        }
    }

    /** 供单测直接注入表格数据 */
    public String formatSheet(String name, List<Map<Integer, String>> rows, int maxRows) {
        if (rows == null || rows.isEmpty()) return "（Excel 为空：" + name + "）";
        int limit = Math.max(1, Math.min(300, maxRows));
        StringBuilder sb = new StringBuilder();
        sb.append("### Excel 数据：").append(safe(name))
                .append("（共 ").append(rows.size()).append(" 行，展示前 ").append(Math.min(limit, rows.size())).append(" 行）\n\n");
        int colCount = 0;
        for (Map<Integer, String> r : rows.subList(0, Math.min(limit, rows.size()))) {
            if (r != null) {
                for (Integer k : r.keySet()) if (k != null && k + 1 > colCount) colCount = k + 1;
            }
        }
        colCount = Math.min(colCount, MAX_COLS);
        if (colCount == 0) return sb.append("（无可识别列）\n").toString();
        List<String> headers = new ArrayList<>();
        for (int c = 0; c < colCount; c++) {
            String h = cell(rows.get(0), c);
            headers.add(h.isBlank() ? "列" + (c + 1) : h);
        }
        sb.append("| ").append(String.join(" | ", headers)).append(" |\n");
        sb.append("|").append("---|".repeat(colCount)).append("\n");
        int start = rows.size() > 0 && rows.get(0) != null && !rows.get(0).isEmpty() ? 1 : 0;
        for (int i = start; i < Math.min(limit, rows.size()); i++) {
            List<String> cells = new ArrayList<>();
            for (int c = 0; c < colCount; c++) cells.add(escape(cell(rows.get(i), c)));
            sb.append("| ").append(String.join(" | ", cells)).append(" |\n");
        }
        if (rows.size() > limit) sb.append("\n> 注：仅展示前 ").append(limit).append(" 行，其余数据未纳入上下文。\n");
        return sb.toString();
    }

    private static String cell(Map<Integer, String> row, int col) {
        if (row == null) return "";
        String v = row.get(col);
        return v == null ? "" : v.trim().replaceAll("\\s+", " ");
    }

    private static String escape(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }

    private static String safe(String s) {
        return s.replace("|", "\\|").replace("\r", "").replace("\n", " ");
    }
}
