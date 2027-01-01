package com.sports.service.excel.importing;

import com.alibaba.excel.EasyExcel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel 导入预览服务：多 Sheet 读取、表头到字段的智能列映射建议与预览行。
 *
 * <p>从 {@code ExcelService} 拆出，预览与真正落库导入解耦；
 * {@link #detectTypeOrNull(String)} 是多表导入与表头推断共用的名称类型识别入口。</p>
 */
@Slf4j
@Service
public class ExcelPreviewService {

    public Map<String, Object> previewImport(MultipartFile file) {
        String filename = file.getOriginalFilename();
        log.info("预览导入: {}", filename);
        String type = detectType(filename);

        List<Map<String, Object>> sheets = new ArrayList<>();
        // 多 Sheet 预览：依次读取前若干个 sheet
        for (int si = 0; si < 10; si++) {
            List<Map<Integer, String>> rows;
            try (InputStream in = file.getInputStream()) {
                rows = EasyExcel.read(in).sheet(si).headRowNumber(0).doReadSync();
            } catch (IOException e) {
                throw new RuntimeException("预览失败: " + e.getMessage());
            } catch (Exception e) {
                // 无更多 sheet
                if (si == 0) throw new RuntimeException("读取Excel失败: " + e.getMessage());
                break;
            }

            if (rows.isEmpty()) {
                if (si == 0) break;
                break;
            }

            Map<Integer, String> headerRow = rows.get(0);
            List<String> headers = new ArrayList<>();
            int maxCol = headerRow.keySet().stream().max(Integer::compareTo).orElse(-1);
            for (int c = 0; c <= maxCol; c++) headers.add(headerRow.getOrDefault(c, ""));

            // 智能列映射
            Map<String, String> suggestedMappings = new LinkedHashMap<>();
            Map<String, String> mappingLabels = new LinkedHashMap<>();
            Map<String, List<String>> fieldOptions = new LinkedHashMap<>();
            for (int c = 0; c < headers.size(); c++) {
                String field = ExcelColumnMapping.matchColumnName(headers.get(c));
                if (field != null) {
                    suggestedMappings.put(String.valueOf(c), field);
                    mappingLabels.put(field, ExcelColumnMapping.getFieldLabel(type, field));
                    fieldOptions.computeIfAbsent(field, k -> new ArrayList<>()).add(headers.get(c));
                }
            }

            Map<String, String> availableFields = ExcelColumnMapping.TYPE_FIELDS.getOrDefault(type, ExcelColumnMapping.TYPE_FIELDS.get("athlete"));

            // 预览数据行（最多100行）
            List<List<String>> previewRows = new ArrayList<>();
            int rowsToShow = Math.min(rows.size(), 100);
            for (int r = 0; r < rowsToShow; r++) {
                Map<Integer, String> row = rows.get(r);
                List<String> rowData = new ArrayList<>();
                for (int c = 0; c <= maxCol; c++) rowData.add(row.getOrDefault(c, ""));
                previewRows.add(rowData);
            }

            Map<String, Object> sheetInfo = new LinkedHashMap<>();
            sheetInfo.put("index", si); sheetInfo.put("name", "Sheet" + (si + 1));
            sheetInfo.put("headers", headers);
            sheetInfo.put("previewRows", previewRows);
            sheetInfo.put("totalRows", rows.size());
            sheetInfo.put("previewCount", rowsToShow);
            sheetInfo.put("suggestedMappings", suggestedMappings);
            sheetInfo.put("mappingLabels", mappingLabels);
            sheetInfo.put("fieldOptions", fieldOptions);
            sheetInfo.put("availableFields", availableFields);
            sheets.add(sheetInfo);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fileName", filename);
        result.put("fileSize", file.getSize());
        result.put("type", type);
        result.put("sheets", sheets);
        return result;
    }

    private String detectType(String filename) {
        String t = detectTypeOrNull(filename);
        return t != null ? t : "athlete";
    }

    /**
     * 按名称（文件名 / Sheet 名）推断导入类型；<b>无法确定时返回 null</b>（不再默认 athlete）。
     *
     * <p>多表导入依赖它：默认值会让「班级表」被当成运动员表硬导，从而「导入成功但数据全错」。
     * 返回 null 由调用方决定是跳过还是报错，绝不猜。</p>
     */
    public static String detectTypeOrNull(String name) {
        if (name == null) return null;
        String l = name.toLowerCase();
        if (l.contains("人数统计") || l.contains("headcount")) return "headcount";
        else if (l.contains("score") || l.contains("成绩")) return "score";
        else if (l.contains("名单报名") || l.contains("名单+报名") || l.contains("报名名单")) return "athlete_signup";
        else if (l.contains("报名表")) return "signup";
        else if (l.contains("全名单") || l.contains("名单")) return "roster";
        else if (l.contains("registration") || l.contains("报名")) return "registration";
        else if (l.contains("class") || l.contains("班级")) return "class";
        else if (l.contains("user") || l.contains("用户")) return "user";
        // 年级表：只在明确表达「年级表/年级列表/就是年级」时判定，避免把「高一年级」这类
        // 按年级拆分的名单 Sheet 误判为年级主数据（那种 Sheet 由表头推断为 roster）。
        else if (l.contains("年级表") || l.contains("年级列表") || "年级".equals(l.trim())) return "grade";
        else if (l.contains("运动项目表")) return "eventsimple";
        else if (l.contains("场地表") || l.contains("场馆") || l.contains("venue")) return "venue";
        else if (l.contains("event") || l.contains("项目")) return "event";
        // 填写说明页（「填写说明 / 使用说明 / 操作说明 / instruction…」）：无业务数据，整表跳过
        else if (l.contains("填写说明") || l.contains("使用说明") || l.contains("说明页")
                || l.contains("填写指南") || l.contains("填写要求") || l.contains("备注说明")
                || l.contains("操作说明") || l.contains("instruction") || l.contains("guide")) return "notice";
        return null;
    }

}
