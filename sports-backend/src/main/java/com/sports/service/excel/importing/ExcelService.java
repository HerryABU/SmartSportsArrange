package com.sports.service.excel.importing;

import com.alibaba.excel.EasyExcel;
import com.sports.common.util.Grades;
import com.sports.service.excel.importing.rows.AthleteRowsProcessor;
import com.sports.service.excel.importing.rows.EventRowsProcessor;
import com.sports.service.excel.exporting.ExcelExportService;
import com.sports.service.excel.importing.rows.ScoreRowsProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.sports.service.excel.importing.support.ExcelParseUtils.*;

/**
 * Excel 导入门面：带列映射导入（importWithMapping）、多表批量导入（importRows，
 * 供 MultiTableImportService 调用）与行处理分发（processRow，唯一收敛点）。
 *
 * <p>行处理按域拆分在 {@code rows/}（运动员/基础数据/成绩报名三组处理器），
 * 旧版整表导入在 {@link ExcelLegacyImportService}，模板与导出在
 * {@code ExcelTemplateService / ExcelExportService}，预览在 {@code ExcelPreviewService}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelService {

    private final AthleteRowsProcessor athleteRows;
    private final EventRowsProcessor eventRows;
    private final ScoreRowsProcessor scoreRows;
    private final ExcelLegacyImportService legacyImportService;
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
            case "athlete" -> athleteRows.processAthleteRow(values);
            case "score" -> scoreRows.processScoreRow(values);
            case "registration" -> scoreRows.processRegistrationRow(values);
            case "class" -> athleteRows.processClassRow(values);
            case "event" -> eventRows.processEventRow(values);
            case "eventsimple" -> eventRows.processEventSimpleRow(values);
            case "headcount" -> eventRows.processHeadcountRow(values);
            case "roster" -> athleteRows.processRosterRow(values);
            case "signup" -> athleteRows.processSignupRow(values);
            case "athlete_signup" -> athleteRows.processCombinedRow(values);
            case "grade" -> eventRows.processGradeRow(values);
            case "venue" -> eventRows.processVenueRow(values);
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

    // ==================== 批量逐行导入（多表导入复用） ====================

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

    // ==================== 委托：旧版整表导入 ====================

    /** 旧版运动员表直接导入（委托 {@link ExcelLegacyImportService}） */
    @Transactional
    public Map<String, Object> importAthletes(MultipartFile file) {
        return legacyImportService.importAthletes(file);
    }

    /** 旧版成绩表直接导入（委托 {@link ExcelLegacyImportService}） */
    @Transactional
    public Map<String, Object> importScores(MultipartFile file) {
        return legacyImportService.importScores(file);
    }

    /** 旧版报名表直接导入（委托 {@link ExcelLegacyImportService}） */
    @Transactional
    public Map<String, Object> importRegistrations(MultipartFile file) {
        return legacyImportService.importRegistrations(file);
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
    @Transactional(readOnly = true)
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
}
