package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasExportRequest;
import com.sports.saas.entity.SaasOrganization;
import com.sports.saas.repository.SaasExportRequestRepository;
import com.sports.saas.repository.SaasOrganizationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 地区导出全链路：申请 → 服务器管理员审核 → 生成数据库+日志压缩包 → 有效期清理 → 下载。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasExportArchiveService {

    private final SaasProperties properties;
    private final SaasExportRequestRepository requestRepository;
    private final SaasOrganizationRepository orgRepository;
    private final SaasArchiveLogService archiveLogService;
    private final SaasDatabaseDumpService dumpService;
    private final ObjectMapper objectMapper;

    public Map<String, Object> requestExport(Long organizationId, String format, String requestedBy) {
        requireEnabled();
        SaasOrganization org = orgRepository.findById(organizationId)
                .orElseThrow(() -> BusinessException.notFound("组织不存在"));
        if (!SaasOrganization.LEVEL_REGION.equals(org.getLevel())) {
            throw BusinessException.forbidden("仅地区组织可申请导出全部内容");
        }
        if (!SaasOrganization.STATUS_ACTIVE.equals(org.getStatus())) {
            throw BusinessException.forbidden("组织尚未通过审核");
        }
        String fmt = normalizeFormat(format);
        SaasExportRequest req = requestRepository.save(SaasExportRequest.builder()
                .organizationId(org.getId())
                .organizationCode(org.getCode())
                .organizationName(org.getName())
                .format(fmt)
                .requestedBy(requestedBy)
                .status(SaasExportRequest.STATUS_PENDING)
                .build());
        archiveLogService.record("export", "申请导出 org=" + org.getCode() + " format=" + fmt + " id=" + req.getId());
        return toMap(req);
    }

    public Map<String, Object> review(Long id, boolean approve, String reviewer, String reason) {
        requireEnabled();
        SaasExportRequest req = find(id);
        if (!SaasExportRequest.STATUS_PENDING.equals(req.getStatus())) {
            throw BusinessException.badRequest("仅待审核申请可审核，当前状态：" + req.getStatus());
        }
        req.setReviewedBy(reviewer);
        req.setReviewedAt(LocalDateTime.now());
        if (approve) {
            req.setStatus(SaasExportRequest.STATUS_APPROVED);
        } else {
            req.setStatus(SaasExportRequest.STATUS_REJECTED);
            req.setRejectReason(reason == null ? "" : reason);
        }
        requestRepository.save(req);
        archiveLogService.record("export", "审核 " + (approve ? "通过" : "驳回") + " id=" + id
                + " reviewer=" + reviewer + " reason=" + (reason == null ? "" : reason));
        return toMap(req);
    }

    /** 同步导出入口（按申请组织范围）；异步入口见 generateAsync 与 SaasTaskController。 */
    public Map<String, Object> generate(Long id, SaasScopeService.Scope scope) {
        return doGenerate(id, scope);
    }

    /** 校验申请已审核通过并可提交异步生成任务，返回所属组织代码。 */
    public String assertApproved(Long id) {
        requireEnabled();
        SaasExportRequest req = find(id);
        if (!SaasExportRequest.STATUS_APPROVED.equals(req.getStatus())) {
            throw BusinessException.badRequest("仅审核通过后可生成导出包，当前状态：" + req.getStatus());
        }
        return req.getOrganizationCode();
    }

    /** 审核通过后执行导出：仅生成申请组织自身范围的数据库快照与日志，打包 zip，设置有效期。 */
    public Map<String, Object> doGenerate(Long id, SaasScopeService.Scope scope) {
        requireEnabled();
        SaasExportRequest req = find(id);
        if (scope == null || !scope.owns(req.getOrganizationCode())) {
            throw BusinessException.forbidden("只能生成自己组织范围的导出包");
        }
        if (!SaasExportRequest.STATUS_APPROVED.equals(req.getStatus())) {
            throw BusinessException.badRequest("仅审核通过后可生成导出包，当前状态：" + req.getStatus());
        }
        req.setStatus(SaasExportRequest.STATUS_GENERATING);
        requestRepository.save(req);
        try {
            Path base = Paths.get(properties.getExportDir()).normalize();
            Path workDir = base.resolve("work_" + id + "_" + System.currentTimeMillis());
            Files.createDirectories(workDir);

            SaasDatabaseDumpService.DumpResult dump = dumpService.dump(req.getFormat(), workDir, scope);
            String zipName = "saas_" + req.getOrganizationCode() + "_" + req.getFormat().toLowerCase()
                    + "_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".zip";
            Path zipPath = base.resolve(zipName);
            Files.createDirectories(base);

            List<String> scopedLogs = archiveLogService.scopedLogLines(req.getOrganizationCode());
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("organization", req.getOrganizationCode());
            manifest.put("organizationName", req.getOrganizationName());
            manifest.put("regionCode", scope.regionCode());
            manifest.put("format", req.getFormat());
            manifest.put("dumpKind", dump.kind());
            manifest.put("dumpFile", "database/" + dump.fileName());
            manifest.put("generatedAt", LocalDateTime.now().toString());
            manifest.put("expiresAt", LocalDateTime.now().plusDays(properties.getExportTtlDays()).toString());
            manifest.put("scopedOnly", true);
            manifest.put("scopeOrganizationCodes", scope.orgCodes());
            manifest.put("scopeMeetIds", scope.meetIds());
            manifest.put("scopedLogLines", scopedLogs.size());
            writeZip(zipPath, dump.file(), "database/" + dump.fileName(),
                    objectMapper.writeValueAsString(manifest), req.getOrganizationCode(), scopedLogs);

            req.setArchivePath(zipPath.toAbsolutePath().toString());
            req.setArchiveName(zipName);
            req.setArchiveSize(Files.size(zipPath));
            req.setLogManifest(objectMapper.writeValueAsString(manifest));
            req.setExpiresAt(LocalDateTime.now().plusDays(properties.getExportTtlDays()));
            req.setStatus(SaasExportRequest.STATUS_READY);
            requestRepository.save(req);
            archiveLogService.record("export", "导出包就绪 id=" + id + " zip=" + zipName
                    + " ttlDays=" + properties.getExportTtlDays());
        } catch (Exception e) {
            log.warn("地区导出包生成失败 id={}: {}", id, e.toString());
            req.setStatus(SaasExportRequest.STATUS_FAILED);
            req.setRejectReason(e.getMessage());
            requestRepository.save(req);
            archiveLogService.record("export", "导出失败 id=" + id + " err=" + e.getMessage());
            throw BusinessException.badRequest("导出包生成失败: " + e.getMessage());
        }
        return toMap(req);
    }

    public Path download(Long id, SaasScopeService.Scope scope) {
        requireEnabled();
        SaasExportRequest req = find(id);
        // 托管/脱托管：仅申请组织自身可下载；服务器管理员只审核与生成，不持有地区数据
        if (scope == null || !scope.owns(req.getOrganizationCode())) {
            throw BusinessException.forbidden("只能下载自己组织范围的导出包");
        }
        if (!SaasExportRequest.STATUS_READY.equals(req.getStatus())) {
            throw BusinessException.badRequest("导出包尚未就绪，请等待审核与生成完成");
        }
        if (req.getExpiresAt() == null || req.getExpiresAt().isBefore(LocalDateTime.now())) {
            expire(req);
            throw BusinessException.badRequest("导出包已超过有效期并已清理，请重新申请");
        }
        Path path = Paths.get(req.getArchivePath()).normalize();
        if (!Files.isRegularFile(path)) {
            expire(req);
            throw BusinessException.notFound("导出包文件已被清理，请重新申请");
        }
        req.setDownloadedAt(LocalDateTime.now());
        requestRepository.save(req);
        archiveLogService.record("export", "下载导出包 id=" + id + " org=" + req.getOrganizationCode());
        return path;
    }

    public List<Map<String, Object>> list(SaasScopeService.Scope scope) {
        requireEnabled();
        List<SaasExportRequest> rows = scope.serverAdmin()
                ? requestRepository.findAllByOrderByCreatedAtDesc()
                : requestRepository.findByOrganizationIdOrderByCreatedAtDesc(scope.organizationId());
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (SaasExportRequest r : rows) {
            if (SaasExportRequest.STATUS_READY.equals(r.getStatus())
                    && r.getExpiresAt() != null && r.getExpiresAt().isBefore(now)) {
                expire(r);
            }
            out.add(toMap(r));
        }
        return out;
    }

    /** 内部总览兼容重载：超管看全部，地区按组织 ID 过滤。 */
    public List<Map<String, Object>> list(Long organizationId, boolean serverAdmin) {
        return list(new SaasScopeService.Scope(serverAdmin, organizationId, null, null,
                Set.of(), organizationId == null ? Set.of() : Set.of(organizationId), Set.of(), Set.of()));
    }

    public Map<String, Object> logManifest(boolean serverAdmin) {
        return logManifest(new SaasScopeService.Scope(serverAdmin, null, null, null,
                Set.of(), Set.of(), Set.of(), Set.of()));
    }

    public Map<String, Object> logManifest(SaasScopeService.Scope scope) {
        requireEnabled();
        Map<String, Object> out = new LinkedHashMap<>();
        if (scope.serverAdmin()) {
            out.put("archives", archiveLogService.manifest());
            out.put("sources", archiveLogService.sourceTree());
        } else {
            out.put("archives", archiveLogService.scopedManifest(scope.organizationCode()));
            out.put("sources", List.of());
        }
        out.put("ttlDays", properties.getExportTtlDays());
        return out;
    }

    /** 到期自动清理导出包（默认每晨 3 点） */
    @Scheduled(cron = "0 0 3 * * ?")
    public void cleanupExpired() {
        if (!properties.isEnabled()) return;
        LocalDateTime now = LocalDateTime.now();
        for (SaasExportRequest req : requestRepository.findByStatusAndExpiresAtBefore(
                SaasExportRequest.STATUS_READY, now)) {
            expire(req);
        }
    }

    private void expire(SaasExportRequest req) {
        try {
            if (req.getArchivePath() != null) {
                Files.deleteIfExists(Paths.get(req.getArchivePath()).normalize());
            }
        } catch (Exception e) {
            log.warn("清理过期导出包失败: {}", e.toString());
        }
        req.setStatus(SaasExportRequest.STATUS_EXPIRED);
        req.setArchivePath(null);
        requestRepository.save(req);
        archiveLogService.record("export", "过期清理 id=" + req.getId());
    }

    private void writeZip(Path target, Path dumpFile, String dumpEntry, String manifestJson,
                          String orgCode, List<String> scopedLogs) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            addEntry(zos, dumpFile, dumpEntry);
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(manifestJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("logs/scope_" + orgCode + ".log"));
            zos.write(String.join(System.lineSeparator(), scopedLogs).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    private static void addEntry(ZipOutputStream zos, Path file, String entry) throws Exception {
        zos.putNextEntry(new ZipEntry(entry));
        try (InputStream in = Files.newInputStream(file)) {
            in.transferTo((OutputStream) zos);
        }
        zos.closeEntry();
    }

    private SaasExportRequest find(Long id) {
        return requestRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("导出申请不存在"));
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw BusinessException.forbidden("SaaS 模式未启用（sports.saas.enabled=false）");
        }
    }

    private static String normalizeFormat(String format) {
        String f = format == null || format.isBlank() ? SaasExportRequest.FORMAT_SQLITE : format.trim().toUpperCase();
        if (!SaasExportRequest.FORMAT_SQLITE.equals(f) && !SaasExportRequest.FORMAT_MYSQL.equals(f)) {
            throw BusinessException.badRequest("导出格式仅支持 SQLITE 或 MYSQL");
        }
        return f;
    }

    private static Map<String, Object> toMap(SaasExportRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("organizationId", r.getOrganizationId());
        m.put("organizationCode", r.getOrganizationCode());
        m.put("organizationName", r.getOrganizationName());
        m.put("format", r.getFormat());
        m.put("status", r.getStatus());
        m.put("requestedBy", r.getRequestedBy());
        m.put("reviewedBy", r.getReviewedBy());
        m.put("rejectReason", r.getRejectReason());
        m.put("archiveName", r.getArchiveName());
        m.put("archiveSize", r.getArchiveSize());
        m.put("logManifest", r.getLogManifest());
        m.put("expiresAt", r.getExpiresAt());
        m.put("reviewedAt", r.getReviewedAt());
        m.put("downloadedAt", r.getDownloadedAt());
        m.put("createdAt", r.getCreatedAt());
        return m;
    }
}
