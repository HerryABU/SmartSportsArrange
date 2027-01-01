package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.saas.config.SaasProperties;
import com.sports.saas.entity.SaasOnboardingRequest;
import com.sports.saas.repository.SaasOnboardingRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 地区组织入驻上传：仅 MySQL / PostgreSQL / 分布式服务器可用，SQLite 明确保留但禁用。
 *
 * <p>安全写入策略：外部压缩包先严格扫描，再经服务器管理员审核；审核通过后由服务端
 * 按白名单重新打包并归档到受控目录，绝不执行上传包内的任意 SQL、也绝不覆盖主库。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasOnboardingService {

    private final SaasProperties properties;
    private final SaasOnboardingRequestRepository repository;
    private final SaasUploadScanner scanner;
    private final SaasArchiveLogService archiveLogService;
    private final DataSource dataSource;
    private final ObjectMapper objectMapper;

    public Map<String, Object> capabilities() {
        String dbType = currentDbType();
        Set<String> allowed = allowedTypes();
        boolean ok = allowed.contains(dbType);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("saasEnabled", properties.isEnabled());
        out.put("currentDbType", dbType);
        out.put("allowedDbTypes", allowed);
        out.put("uploadEnabled", properties.isEnabled() && ok);
        out.put("reason", ok ? "允许地区入驻上传" :
                "地区入驻上传仅支持 MySQL / PostgreSQL（分布式服务器）；SQLite 保留但禁用此功能");
        return out;
    }

    public Map<String, Object> submit(MultipartFile file, String orgCode, String orgName, String contact) {
        requireEnabled();
        if (!allowedTypes().contains(currentDbType())) {
            throw BusinessException.forbidden("当前数据库为 " + currentDbType()
                    + "，地区入驻上传仅支持 MySQL / PostgreSQL");
        }
        if (file == null || file.isEmpty()) throw BusinessException.badRequest("请选择要上传的压缩包");
        String code = orgCode == null ? "" : orgCode.trim();
        if (code.isEmpty()) throw BusinessException.badRequest("请填写地区组织代码");

        Path root = Paths.get(properties.getUploadDir()).normalize();
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                + "_" + UUID.randomUUID().toString().substring(0, 8);
        Path staging = root.resolve("staging").resolve(stamp);
        Path zipPath = staging.resolve("upload.zip");
        Path extractDir = staging.resolve("extract");
        try {
            Files.createDirectories(extractDir);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, zipPath);
            }
            SaasUploadScanner.ScanResult result = scanner.scan(zipPath, extractDir);
            SaasOnboardingRequest req = repository.save(SaasOnboardingRequest.builder()
                    .organizationCode(code)
                    .organizationName(orgName)
                    .contact(contact)
                    .originalName(file.getOriginalFilename())
                    .stagingPath(zipPath.toAbsolutePath().toString())
                    .scanSummary(objectMapper.writeValueAsString(result.toMap()))
                    .status(SaasOnboardingRequest.STATUS_PENDING)
                    .build());
            archiveLogService.record("onboarding", "入驻上传通过扫描 id=" + req.getId() + " org=" + code
                    + " entries=" + result.entryCount() + " bytes=" + result.totalBytes());
            return toMap(req);
        } catch (Exception e) {
            deleteQuietly(staging);
            if (e instanceof BusinessException be) throw be;
            throw BusinessException.badRequest("入驻包处理失败: " + e.getMessage());
        }
    }

    public Map<String, Object> review(Long id, boolean approve, String reviewer, String reason) {
        requireEnabled();
        SaasOnboardingRequest req = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("入驻申请不存在"));
        if (!SaasOnboardingRequest.STATUS_PENDING.equals(req.getStatus())) {
            throw BusinessException.badRequest("仅待审核入驻申请可处理");
        }
        req.setReviewedBy(reviewer);
        req.setReviewedAt(LocalDateTime.now());
        if (!approve) {
            req.setStatus(SaasOnboardingRequest.STATUS_REJECTED);
            req.setRejectReason(reason == null ? "" : reason);
            repository.save(req);
            if (req.getStagingPath() != null) {
                deleteQuietly(Paths.get(req.getStagingPath()).getParent());
            }
            req.setStagingPath(null);
            repository.save(req);
            archiveLogService.record("onboarding", "入驻审核驳回 id=" + id + " reviewer=" + reviewer);
            return toMap(req);
        }
        // 审核通过：按白名单重新打包并移入受控归档目录，彻底剔除原始 zip 中的一切非白名单条目
        try {
            Path staging = Paths.get(req.getStagingPath()).getParent();
            Path extractDir = staging.resolve("extract");
            Path archiveDir = Paths.get(properties.getUploadDir()).resolve("archived")
                    .resolve(safeSegment(req.getOrganizationCode()));
            Files.createDirectories(archiveDir);
            Path archiveZip = archiveDir.resolve("onboarding_" + id + ".zip");
            List<String> packed = repack(extractDir, archiveZip);
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("id", id);
            manifest.put("organizationCode", req.getOrganizationCode());
            manifest.put("organizationName", req.getOrganizationName());
            manifest.put("reviewedBy", reviewer);
            manifest.put("reviewedAt", LocalDateTime.now().toString());
            manifest.put("scanSummary", req.getScanSummary());
            manifest.put("packedFiles", packed);
            manifest.put("note", "服务端按白名单重打包归档；未执行外部 SQL，未覆盖主库");
            Files.writeString(archiveDir.resolve("onboarding_" + id + ".manifest.json"),
                    objectMapper.writeValueAsString(manifest), StandardCharsets.UTF_8);
            req.setArchivePath(archiveZip.toAbsolutePath().toString());
            req.setStatus(SaasOnboardingRequest.STATUS_ARCHIVED);
            repository.save(req);
            deleteQuietly(staging);
            req.setStagingPath(null);
            repository.save(req);
            archiveLogService.record("onboarding", "入驻审核通过并安全归档 id=" + id + " org="
                    + req.getOrganizationCode() + " reviewer=" + reviewer);
        } catch (Exception e) {
            log.warn("入驻归档失败 id={}: {}", id, e.toString());
            throw BusinessException.badRequest("入驻归档失败: " + e.getMessage());
        }
        return toMap(req);
    }

    public List<Map<String, Object>> list(String orgCode, boolean serverAdmin) {
        requireEnabled();
        var rows = serverAdmin ? repository.findAllByOrderByCreatedAtDesc()
                : repository.findByOrganizationCodeOrderByCreatedAtDesc(orgCode == null ? "" : orgCode);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SaasOnboardingRequest r : rows) out.add(toMap(r));
        return out;
    }

    private static List<String> repack(Path extractDir, Path target) throws Exception {
        List<String> packed = new ArrayList<>();
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target));
             var walk = Files.walk(extractDir)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                String rel = extractDir.relativize(p).toString().replace('\\', '/');
                zos.putNextEntry(new ZipEntry(rel));
                try (InputStream in = Files.newInputStream(p)) {
                    in.transferTo((OutputStream) zos);
                }
                zos.closeEntry();
                packed.add(rel);
            }
        }
        return packed;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) return;
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignored) { /* 清理失败不阻断主流程 */ }
            });
        } catch (Exception ignored) { /* 目录不存在 */ }
    }

    private static String safeSegment(String code) {
        String s = code == null ? "unknown" : code.replaceAll("[^A-Za-z0-9_-]", "_");
        return s.isEmpty() ? "unknown" : s;
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw BusinessException.forbidden("SaaS 模式未启用（sports.saas.enabled=false）");
        }
    }

    private Set<String> allowedTypes() {
        Set<String> out = new HashSet<>();
        for (String s : properties.getOnboardingDbTypes().split(",")) {
            String t = s.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty()) out.add(t);
        }
        out.remove("sqlite"); // SQLite 一律禁用入驻写入，即使配置误填
        return out;
    }

    private String currentDbType() {
        try (Connection con = dataSource.getConnection()) {
            String url = con.getMetaData().getURL().toLowerCase(Locale.ROOT);
            if (url.contains("sqlite")) return "sqlite";
            if (url.contains("postgresql")) return "postgres";
            if (url.contains("mysql") || url.contains("mariadb")) return "mysql";
            return "other";
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static Map<String, Object> toMap(SaasOnboardingRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("organizationCode", r.getOrganizationCode());
        m.put("organizationName", r.getOrganizationName());
        m.put("contact", r.getContact());
        m.put("originalName", r.getOriginalName());
        m.put("status", r.getStatus());
        m.put("scanSummary", r.getScanSummary());
        m.put("rejectReason", r.getRejectReason());
        m.put("reviewedBy", r.getReviewedBy());
        m.put("reviewedAt", r.getReviewedAt());
        m.put("createdAt", r.getCreatedAt());
        return m;
    }
}
