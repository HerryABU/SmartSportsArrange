package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务器管理员总览：组织、服务运行、数据库、导出下载请求、异步任务、入驻上传处理与安全扫描。
 *
 * <p>只做只读聚合，不执行审核或生成动作；具体业务操作仍由各域 Controller 负责。</p>
 */
@Service
@RequiredArgsConstructor
public class SaasOverviewService {

    private final SaasProperties properties;
    private final SaasOrganizationRepository orgRepository;
    private final SaasDatabaseStatsService statsService;
    private final SaasExportArchiveService exportService;
    private final SaasOnboardingService onboardingService;
    private final SaasAsyncTaskService taskService;
    private final ObjectMapper objectMapper;

    public Map<String, Object> overview() {
        if (!properties.isEnabled()) {
            throw BusinessException.forbidden("SaaS 模式未启用（sports.saas.enabled=false）");
        }
        List<Map<String, Object>> organizations = orgRepository.findAll().stream()
                .map(this::toOrgMap).toList();
        List<Map<String, Object>> exports = exportService.list(null, true);
        List<Map<String, Object>> onboardings = onboardingService.list(null, true);
        List<Map<String, Object>> tasks = taskService.list(null, true);
        Map<String, Object> logs = exportService.logManifest(true);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("service", statsService.serviceStatus());
        out.put("database", statsService.databaseStatus());
        out.put("organizations", organizationSummary(organizations));
        out.put("exports", exportSummary(exports));
        out.put("onboarding", onboardingSummary(onboardings));
        out.put("tasks", taskSummary(tasks));
        out.put("logs", logSummary(logs));
        out.put("exportTtlDays", properties.getExportTtlDays());
        return out;
    }

    private Map<String, Object> organizationSummary(List<Map<String, Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", rows.size());
        m.put("regions", count(rows, "level", SaasOrganization.LEVEL_REGION));
        m.put("units", count(rows, "level", SaasOrganization.LEVEL_UNIT));
        m.put("active", count(rows, "status", SaasOrganization.STATUS_ACTIVE));
        m.put("pending", count(rows, "status", SaasOrganization.STATUS_PENDING));
        m.put("rejected", count(rows, "status", SaasOrganization.STATUS_REJECTED));
        m.put("leagues", countTrue(rows, "leagueEnabled"));
        m.put("rows", rows);
        return m;
    }

    private Map<String, Object> exportSummary(List<Map<String, Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", rows.size());
        m.put("pending", count(rows, "status", "PENDING"));
        m.put("approved", count(rows, "status", "APPROVED"));
        m.put("generating", count(rows, "status", "GENERATING"));
        m.put("ready", count(rows, "status", "READY"));
        m.put("downloaded", rows.stream().filter(r -> r.get("downloadedAt") != null).count());
        m.put("expired", count(rows, "status", "EXPIRED"));
        m.put("failed", count(rows, "status", "FAILED"));
        m.put("archiveBytes", rows.stream().mapToLong(r -> r.get("archiveSize") == null
                ? 0L : ((Number) r.get("archiveSize")).longValue()).sum());
        m.put("rows", rows.size() > 20 ? rows.subList(0, 20) : rows);
        return m;
    }

    private Map<String, Object> onboardingSummary(List<Map<String, Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", rows.size());
        m.put("pending", count(rows, "status", "PENDING"));
        m.put("approved", count(rows, "status", "APPROVED"));
        m.put("archived", count(rows, "status", "ARCHIVED"));
        m.put("rejected", count(rows, "status", "REJECTED"));
        long entries = 0, dbFiles = 0, logFiles = 0, bytes = 0;
        for (Map<String, Object> r : rows) {
            JsonNode scan = parseScan(r.get("scanSummary"));
            if (scan == null) continue;
            entries += num(scan, "entryCount");
            dbFiles += num(scan, "dbFileCount");
            logFiles += num(scan, "logFileCount");
            bytes += num(scan, "totalBytes");
        }
        m.put("scannedEntries", entries);
        m.put("scannedDbFiles", dbFiles);
        m.put("scannedLogFiles", logFiles);
        m.put("scannedBytes", bytes);
        m.put("rows", rows.size() > 20 ? rows.subList(0, 20) : rows);
        return m;
    }

    private Map<String, Object> taskSummary(List<Map<String, Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", rows.size());
        m.put("pending", count(rows, "status", "PENDING"));
        m.put("running", count(rows, "status", "RUNNING"));
        m.put("success", count(rows, "status", "SUCCESS"));
        m.put("failed", count(rows, "status", "FAILED"));
        m.put("rows", rows.size() > 20 ? rows.subList(0, 20) : rows);
        return m;
    }

    private Map<String, Object> logSummary(Map<String, Object> logs) {
        Map<String, Object> m = new LinkedHashMap<>();
        Object archives = logs.get("archives");
        Object sources = logs.get("sources");
        m.put("archiveCount", archives instanceof List<?> l ? l.size() : 0);
        m.put("sourceCount", sources instanceof List<?> l ? l.size() : 0);
        m.put("ttlDays", logs.get("ttlDays"));
        return m;
    }

    private Map<String, Object> toOrgMap(SaasOrganization o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("code", o.getCode());
        m.put("name", o.getName());
        m.put("level", o.getLevel());
        m.put("parentId", o.getParentId());
        m.put("parentCode", o.getParentCode());
        m.put("regionCode", o.getRegionCode());
        m.put("unitCode", o.getUnitCode());
        m.put("leagueEnabled", Boolean.TRUE.equals(o.getLeagueEnabled()));
        m.put("leagueMeetId", o.getLeagueMeetId());
        m.put("status", o.getStatus());
        m.put("contact", o.getContact());
        m.put("createdAt", o.getCreatedAt());
        return m;
    }

    private JsonNode parseScan(Object raw) {
        if (raw == null) return null;
        try { return objectMapper.readTree(String.valueOf(raw)); }
        catch (Exception e) { return null; }
    }

    private long num(JsonNode node, String key) {
        JsonNode v = node.get(key);
        return v != null && v.isNumber() ? v.longValue() : 0L;
    }

    private long count(List<Map<String, Object>> rows, String key, String value) {
        return rows.stream().filter(r -> value.equals(String.valueOf(r.get(key)))).count();
    }

    private long countTrue(List<Map<String, Object>> rows, String key) {
        return rows.stream().filter(r -> Boolean.TRUE.equals(r.get(key))).count();
    }
}
