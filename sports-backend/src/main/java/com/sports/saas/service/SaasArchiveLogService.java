package com.sports.saas.service;

import com.sports.saas.config.SaasProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 分层日志归档（参考 nvs 的 log/&lt;type&gt;/&lt;date&gt;/ 分层与幂等思想）。
 *
 * <p>源目录：{@code <logArchiveDir>/log/<type>/<date>/}，类型如 audit / export / onboarding。
 * ① 日归档：同一天所有类型打成一个 {@code archive/daily/<date>.zip}；
 * ② 周归档：每周的日包聚合成 {@code archive/weekly/<weekKey>.zip}；
 * 幂等：产物存在且比全部源新则跳过。纯 JDK ZipOutputStream，无外部 7z 依赖。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasArchiveLogService {

    private static final Pattern DATE_DIR = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern TYPE_DIR = Pattern.compile("[A-Za-z0-9_-]+");
    private static final DateTimeFormatter DF = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final SaasProperties properties;

    /** 追加写一条分类业务日志 */
    public void record(String type, String message) {
        String safeType = TYPE_DIR.matcher(type == null ? "audit" : type).matches() ? type : "audit";
        Path p = sourceRoot().resolve(safeType).resolve(LocalDate.now().format(DF))
                .resolve(safeType + ".log");
        try {
            Files.createDirectories(p.getParent());
            String line = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    + " [" + safeType + "] " + message + System.lineSeparator();
            Files.writeString(p, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.warn("写入 SaaS 分类日志失败: {}", e.toString());
        }
    }

    /** 执行日/周分层归档，返回本次产物相对路径列表 */
    public List<String> archive() {
        Path srcRoot = sourceRoot();
        Path dailyDir = archiveRoot().resolve("daily");
        Path weeklyDir = archiveRoot().resolve("weekly");
        List<String> produced = new ArrayList<>();
        if (!Files.isDirectory(srcRoot)) return produced;

        Map<LocalDate, List<Path>> byDate = new TreeMap<>();
        try (DirectoryStream<Path> types = Files.newDirectoryStream(srcRoot)) {
            for (Path typeDir : types) {
                if (!Files.isDirectory(typeDir) || !TYPE_DIR.matcher(typeDir.getFileName().toString()).matches()) continue;
                try (DirectoryStream<Path> dates = Files.newDirectoryStream(typeDir)) {
                    for (Path dateDir : dates) {
                        String name = dateDir.getFileName().toString();
                        if (!Files.isDirectory(dateDir) || !DATE_DIR.matcher(name).matches()) continue;
                        byDate.computeIfAbsent(LocalDate.parse(name, DF), k -> new ArrayList<>()).add(dateDir);
                    }
                }
            }
        } catch (IOException e) {
            log.warn("扫描 SaaS 日志目录失败: {}", e.toString());
            return produced;
        }

        Map<String, Path> dailyOut = new LinkedHashMap<>();
        for (Map.Entry<LocalDate, List<Path>> e : byDate.entrySet()) {
            String date = e.getKey().format(DF);
            try {
                Files.createDirectories(dailyDir);
                Path target = dailyDir.resolve(date + ".zip");
                if (needsRebuild(e.getValue(), target)) {
                    packDirs(target, e.getValue(), srcRoot);
                    produced.add("archive/daily/" + target.getFileName());
                }
                dailyOut.put(date, target);
            } catch (IOException ex) {
                log.warn("日归档失败 {}: {}", date, ex.toString());
            }
        }

        // 周聚合：以 ISO 周起始日作为 weekKey
        Map<String, List<Path>> byWeek = new TreeMap<>();
        dailyOut.forEach((date, path) -> {
            LocalDate d = LocalDate.parse(date, DF);
            String key = d.with(java.time.DayOfWeek.MONDAY).format(DF);
            byWeek.computeIfAbsent(key, k -> new ArrayList<>()).add(path);
        });
        for (Map.Entry<String, List<Path>> e : byWeek.entrySet()) {
            try {
                Files.createDirectories(weeklyDir);
                Path target = weeklyDir.resolve("week-" + e.getKey() + ".zip");
                if (needsRebuild(e.getValue(), target)) {
                    packFiles(target, e.getValue(), "daily");
                    produced.add("archive/weekly/" + target.getFileName());
                }
            } catch (IOException ex) {
                log.warn("周归档失败 {}: {}", e.getKey(), ex.toString());
            }
        }
        return produced;
    }

    /** 归档目录清单（供管理模式独立页面展示） */
    public List<Map<String, Object>> manifest() {
        List<Map<String, Object>> out = new ArrayList<>();
        Path root = archiveRoot();
        if (!Files.isDirectory(root)) return out;
        for (String sub : new String[]{"daily", "weekly"}) {
            Path dir = root.resolve(sub);
            if (!Files.isDirectory(dir)) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    if (!Files.isRegularFile(p)) continue;
                    out.add(Map.of(
                            "level", sub,
                            "name", p.getFileName().toString(),
                            "size", safeSize(p),
                            "modifiedAt", Files.getLastModifiedTime(p).toString()));
                }
            } catch (IOException ignored) { /* 跳过不可读目录 */ }
        }
        out.sort(Comparator.comparing(m -> (String) m.get("name")));
        return out;
    }

    /** 源日志目录树（相对路径 + 大小），随导出压缩包一起带走 */
    public List<Map<String, Object>> sourceTree() {
        List<Map<String, Object>> out = new ArrayList<>();
        Path root = sourceRoot();
        if (!Files.isDirectory(root)) return out;
        try (var walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                String rel = root.relativize(p).toString().replace('\\', '/');
                out.add(Map.of("path", rel, "size", safeSize(p)));
            });
        } catch (IOException ignored) { /* 跳过不可读目录 */ }
        return out;
    }

    /** 仅提取与指定组织代码相关的日志行（托管/脱托管边界：绝不打包其他组织日志） */
    public List<String> scopedLogLines(String orgCode) {
        List<String> out = new ArrayList<>();
        if (orgCode == null || orgCode.isBlank()) return out;
        Path root = sourceRoot();
        if (!Files.isDirectory(root)) return out;
        try (var walk = Files.walk(root)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                if (!p.getFileName().toString().endsWith(".log")) continue;
                for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                    if (line.contains(orgCode) || line.contains("org=" + orgCode)) out.add(line);
                }
            }
        } catch (IOException ignored) { /* 跳过不可读文件 */ }
        return out;
    }

    /** 地区管理员可见的日志清单：仅本组织相关行，不含服务器全量归档路径 */
    public List<Map<String, Object>> scopedManifest(String orgCode) {
        List<String> lines = scopedLogLines(orgCode);
        if (lines.isEmpty()) return List.of();
        return List.of(Map.of(
                "level", "scope",
                "name", "organization_" + orgCode + ".log",
                "lines", lines.size(),
                "note", "仅包含本组织相关日志行"));
    }

    private Path sourceRoot() { return Paths.get(properties.getLogArchiveDir()).resolve("log").normalize(); }
    private Path archiveRoot() { return Paths.get(properties.getLogArchiveDir()).resolve("archive").normalize(); }

    private static long safeSize(Path p) {
        try { return Files.size(p); } catch (IOException e) { return 0L; }
    }

    private static boolean needsRebuild(List<Path> sources, Path target) throws IOException {
        if (!Files.isRegularFile(target)) return true;
        long outTime = Files.getLastModifiedTime(target).toMillis();
        for (Path s : sources) {
            if (Files.isDirectory(s)) {
                try (var walk = Files.walk(s)) {
                    if (walk.filter(Files::isRegularFile).anyMatch(p -> {
                        try { return Files.getLastModifiedTime(p).toMillis() > outTime; }
                        catch (IOException e) { return true; }
                    })) return true;
                }
            } else if (Files.getLastModifiedTime(s).toMillis() > outTime) {
                return true;
            }
        }
        return false;
    }

    private static void packDirs(Path target, List<Path> dirs, Path root) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Path dir : dirs) {
                String prefix = root.relativize(dir).toString().replace('\\', '/');
                try (var walk = Files.walk(dir)) {
                    for (Path p : walk.filter(Files::isRegularFile).toList()) {
                        String rel = prefix + "/" + dir.relativize(p).toString().replace('\\', '/');
                        addZip(zos, rel, p);
                    }
                }
            }
        }
    }

    private static void packFiles(Path target, List<Path> files, String prefix) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Path p : files) {
                addZip(zos, prefix + "/" + p.getFileName().toString(), p);
            }
        }
    }

    private static void addZip(ZipOutputStream zos, String entryName, Path file) throws IOException {
        zos.putNextEntry(new ZipEntry(entryName));
        try (InputStream in = Files.newInputStream(file)) {
            in.transferTo((OutputStream) zos);
        }
        zos.closeEntry();
    }
}
