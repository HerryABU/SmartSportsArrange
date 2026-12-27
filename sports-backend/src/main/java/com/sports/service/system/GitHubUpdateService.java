package com.sports.service.system;

import com.sports.common.util.ExportNaming;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * GitHub Release 自动更新服务。
 *
 * <p>三个能力：
 * <ol>
 *   <li>{@link #check(boolean)}：查询 GitHub Releases API 最新正式版，与当前运行版本比较；</li>
 *   <li>{@link #download()}：把最新版 Release 的 {@code sports-<version>.jar} 下载到
 *       {@code ./data/updates/}，按 asset.size 校验完整性；</li>
 *   <li>{@link #apply()}：生成平台对应的更新脚本（等待当前 JVM 退出 → 备份旧 jar → 替换新 jar →
 *       重新启动），后台拉起脚本后主动关闭当前进程。</li>
 * </ol>
 *
 * <p>设计约束：
 * <ul>
 *   <li>仅「升级」不「降级」：远端版本必须严格大于当前版本才提示更新（本地 3.1.0 开发版
 *       面对已发布的 v3.0.4 不会被回退）；</li>
 *   <li>网络异常 / GitHub 限流一律吞掉并写入 {@code error} 字段，绝不让更新检查把页面弄崩；</li>
 *   <li>磁盘上的 jar 不能在运行中被覆盖（Windows 文件锁），因此替换动作交给独立脚本执行；</li>
 *   <li>仓库地址与 API 地址可通过 {@code sports.update.*} 配置覆盖，便于离线/内网用 mock 验证。</li>
 * </ul>
 */
@Slf4j
@Service
public class GitHubUpdateService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String USER_AGENT = "SmartSportsArrange-Updater/" + ExportNaming.appVersion();

    private final ObjectMapper objectMapper;

    @Value("${sports.update.enabled:true}")
    private boolean enabled;

    @Value("${sports.update.repo:HerryABU/SmartSportsArrange}")
    private String repo;

    @Value("${sports.update.api-url:https://api.github.com/repos/HerryABU/SmartSportsArrange/releases/latest}")
    private String apiUrl;

    @Value("${sports.update.connect-timeout-seconds:5}")
    private int connectTimeoutSeconds;

    @Value("${sports.update.read-timeout-seconds:20}")
    private int readTimeoutSeconds;

    @Value("${sports.update.proxy:}")
    private String proxy;

    /** 缓存 60 秒，避免前端频繁轮询触发 GitHub 未认证 60 次/小时限流 */
    private static final long CACHE_MILLIS = 60_000L;
    private final AtomicReference<CheckCache> cache = new AtomicReference<>();

    private record CheckCache(long at, Map<String, Object> info) {}

    public GitHubUpdateService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 检查是否有新版本；force=true 跳过本地缓存 */
    public Map<String, Object> check(boolean force) {
        if (!enabled) {
            Map<String, Object> off = baseResult(ExportNaming.appVersion(), "", false);
            off.put("message", "自动更新已在配置中关闭");
            return off;
        }
        CheckCache cached = cache.get();
        if (!force && cached != null && System.currentTimeMillis() - cached.at() < CACHE_MILLIS) {
            return cached.info();
        }
        Map<String, Object> info;
        try {
            info = doCheck();
        } catch (Exception e) {
            log.warn("[update] 检查 GitHub Release 失败: {}", e.getMessage());
            info = errorResult(ExportNaming.appVersion(), "无法连接 GitHub Release：" + e.getMessage());
        }
        cache.set(new CheckCache(System.currentTimeMillis(), info));
        return info;
    }

    private Map<String, Object> doCheck() throws Exception {
        String current = ExportNaming.appVersion();
        JsonNode release = fetchLatestRelease();
        String tag = text(release, "tag_name");
        String latest = normalizeVersion(tag);
        boolean available = compareVersions(latest, current) > 0;
        JsonNode asset = pickJarAsset(release, latest);

        Map<String, Object> result = baseResult(current, latest, available);
        result.put("tagName", tag);
        result.put("releaseName", text(release, "name"));
        result.put("releaseNotes", clip(text(release, "body"), 4000));
        result.put("releaseUrl", text(release, "html_url"));
        result.put("publishedAt", text(release, "published_at"));
        result.put("prerelease", release.path("prerelease").asBoolean(false));
        if (asset != null) {
            result.put("assetName", text(asset, "name"));
            result.put("assetSize", asset.path("size").asLong(0));
            result.put("downloadUrl", text(asset, "browser_download_url"));
        }
        Path staged = stagedJarPath(asset != null ? text(asset, "name") : null);
        result.put("staged", staged != null && Files.isRegularFile(staged));
        return result;
    }

    /** 下载最新 Release 的 jar 到 ./data/updates/，复用已校验的暂存文件 */
    public Map<String, Object> download() {
        String current = ExportNaming.appVersion();
        try {
            JsonNode release = fetchLatestRelease();
            String tag = text(release, "tag_name");
            String latest = normalizeVersion(tag);
            JsonNode asset = pickJarAsset(release, latest);
            if (asset == null) {
                throw new IllegalStateException("Release " + tag + " 未包含 .jar 附件");
            }
            if (compareVersions(latest, current) <= 0 && !isStagedValid(asset)) {
                return Map.of(
                        "updateAvailable", false,
                        "currentVersion", current,
                        "latestVersion", latest,
                        "ready", false,
                        "message", "当前已是最新版本 v" + current);
            }
            Path target = stagedJarPath(text(asset, "name"));
            long expected = asset.path("size").asLong(0);
            if (isStagedValid(asset)) {
                log.info("[update] 复用已下载的更新包: {}", target);
            } else {
                downloadAsset(text(asset, "browser_download_url"), target, expected);
            }
            Map<String, Object> result = baseResult(current, latest, true);
            result.put("assetName", text(asset, "name"));
            result.put("assetSize", expected);
            result.put("downloadUrl", text(asset, "browser_download_url"));
            result.put("stagedPath", target.toAbsolutePath().toString());
            result.put("staged", true);
            result.put("ready", true);
            result.put("message", "已下载 v" + latest + "，可点击「立即安装并重启」");
            return result;
        } catch (Exception e) {
            log.warn("[update] 下载更新包失败: {}", e.getMessage());
            return Map.of(
                    "updateAvailable", false,
                    "currentVersion", current,
                    "ready", false,
                    "error", "下载失败：" + e.getMessage());
        }
    }

    /** 生成更新脚本并拉起，然后关闭当前 JVM；真正的 jar 替换由脚本在当前进程退出后完成 */
    public Map<String, Object> apply() throws Exception {
        JsonNode release = fetchLatestRelease();
        String tag = text(release, "tag_name");
        String latest = normalizeVersion(tag);
        JsonNode asset = pickJarAsset(release, latest);
        if (asset == null) throw new IllegalStateException("Release " + tag + " 未包含 .jar 附件");
        Path staged = stagedJarPath(text(asset, "name"));
        if (!Files.isRegularFile(staged)) {
            throw new IllegalStateException("尚未下载更新包，请先点击「下载更新」");
        }
        long expected = asset.path("size").asLong(0);
        if (expected > 0 && Files.size(staged) != expected) {
            throw new IllegalStateException("更新包大小校验失败，请重新下载");
        }

        File currentJar = findCurrentJar();
        Path updateDir = updatesDir();
        Path backupDir = updateDir.resolve("backup");
        Files.createDirectories(backupDir);

        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        Path script = updateDir.resolve(windows ? "apply-update.ps1" : "apply-update.sh");
        Path logFile = updateDir.resolve("apply-update.log");
        String targetName = "sports-" + latest + ".jar";
        File targetJar = new File(currentJar.getParentFile(), targetName);

        String scriptBody = windows
                ? windowsScript(staged, currentJar, targetJar, backupDir, logFile, latest)
                : unixScript(staged, currentJar, targetJar, backupDir, logFile, latest);
        Files.writeString(script, scriptBody, java.nio.charset.StandardCharsets.UTF_8);
        if (!windows) {
            script.toFile().setExecutable(true);
        }

        ProcessBuilder pb = windows
                ? new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
                        "-File", script.toAbsolutePath().toString())
                : new ProcessBuilder("/bin/sh", script.toAbsolutePath().toString());
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        pb.directory(currentJar.getParentFile());
        pb.start();

        log.info("[update] 已启动更新脚本 {}，目标版本 v{}，即将退出当前进程", script, latest);
        Thread exitThread = new Thread(() -> {
            try {
                Thread.sleep(1200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            System.exit(0);
        }, "sports-update-exit");
        exitThread.setDaemon(true);
        exitThread.start();

        Map<String, Object> result = baseResult(ExportNaming.appVersion(), latest, true);
        result.put("applied", true);
        result.put("targetVersion", latest);
        result.put("targetJar", targetJar.getName());
        result.put("message", "正在安装 v" + latest + " 并自动重启，请稍候刷新页面");
        return result;
    }

    /** 当前是否允许检查更新 */
    public boolean isEnabled() {
        return enabled;
    }

    // ==================== 内部实现 ====================

    private HttpClient httpClient() {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(connectTimeoutSeconds));
        if (proxy != null && !proxy.isBlank()) {
            String[] parts = proxy.trim().split(":");
            if (parts.length == 2) {
                builder.proxy(ProxySelector.of(new InetSocketAddress(parts[0], Integer.parseInt(parts[1]))));
            }
        }
        return builder.build();
    }

    private JsonNode fetchLatestRelease() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl))
                .timeout(Duration.ofSeconds(readTimeoutSeconds))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<String> response = httpClient().send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("GitHub API 返回 HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        if (root == null || root.path("tag_name").isMissingNode()) {
            throw new IllegalStateException("GitHub API 响应缺少 tag_name");
        }
        return root;
    }

    private void downloadAsset(String url, Path target, long expected) throws Exception {
        Path dir = target.getParent();
        Files.createDirectories(dir);
        Path part = target.resolveSibling(target.getFileName() + ".part");
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(10))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<InputStream> response = httpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("下载附件返回 HTTP " + response.statusCode());
        }
        long written = 0;
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                written += n;
            }
        }
        if (expected > 0 && written != expected) {
            Files.deleteIfExists(part);
            throw new IllegalStateException("下载不完整：期望 " + expected + " 字节，实际 " + written + " 字节");
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        log.info("[update] 更新包下载完成: {} ({} bytes)", target, written);
    }

    private boolean isStagedValid(JsonNode asset) {
        String name = text(asset, "name");
        Path staged = stagedJarPath(name);
        if (staged == null || !Files.isRegularFile(staged)) return false;
        long expected = asset.path("size").asLong(0);
        try {
            return expected <= 0 || Files.size(staged) == expected;
        } catch (Exception e) {
            return false;
        }
    }

    private Path stagedJarPath(String assetName) {
        if (assetName == null || assetName.isBlank()) return null;
        String safe = new File(assetName).getName();
        return updatesDir().resolve(safe);
    }

    private Path updatesDir() {
        return Path.of(System.getProperty("user.dir"), "data", "updates");
    }

    /** 定位当前运行的 jar；优先匹配当前版本，其次匹配根目录下任意 sports-*.jar */
    private File findCurrentJar() {
        File cwd = new File(System.getProperty("user.dir")).getAbsoluteFile();
        List<File> candidates = new ArrayList<>();
        File[] jars = cwd.listFiles((dir, name) -> name.startsWith("sports-") && name.endsWith(".jar"));
        if (jars != null) candidates.addAll(List.of(jars));
        File parent = cwd.getParentFile();
        if (parent != null) {
            File[] parentJars = parent.listFiles((dir, name) -> name.startsWith("sports-") && name.endsWith(".jar"));
            if (parentJars != null) candidates.addAll(List.of(parentJars));
        }
        if (candidates.isEmpty()) {
            throw new IllegalStateException("未找到当前运行的 sports-*.jar（请通过 start.ps1 / java -jar 启动）");
        }
        String version = ExportNaming.appVersion();
        return candidates.stream()
                .min(Comparator.comparingInt((File f) -> f.getName().contains(version) ? 0 : 1)
                        .thenComparingInt(f -> f.getParentFile().equals(cwd) ? 0 : 1))
                .orElseThrow();
    }

    private JsonNode pickJarAsset(JsonNode release, String latest) {
        JsonNode assets = release.path("assets");
        if (!assets.isArray()) return null;
        JsonNode fallback = null;
        for (JsonNode asset : assets) {
            String name = text(asset, "name");
            if (!name.endsWith(".jar")) continue;
            if (name.equals("sports-" + latest + ".jar")) return asset;
            if (fallback == null && !name.contains("sources") && !name.contains("javadoc")) fallback = asset;
        }
        return fallback;
    }

    private Map<String, Object> baseResult(String current, String latest, boolean available) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled);
        result.put("repo", repo);
        result.put("currentVersion", current);
        result.put("latestVersion", latest);
        result.put("updateAvailable", available);
        result.put("checkedAt", LocalDateTime.now().format(TIME_FMT));
        result.put("error", null);
        return result;
    }

    private Map<String, Object> errorResult(String current, String error) {
        Map<String, Object> result = baseResult(current, "", false);
        result.put("error", clip(error, 300));
        return result;
    }

    private String windowsScript(Path staged, File currentJar, File targetJar,
                                 Path backupDir, Path logFile, String latest) {
        String root = currentJar.getParentFile().getAbsolutePath().replace("'", "''");
        String oldName = currentJar.getName();
        String oldPath = currentJar.getAbsolutePath().replace("'", "''");
        String newPath = staged.toAbsolutePath().toString().replace("'", "''");
        String targetPath = targetJar.getAbsolutePath().replace("'", "''");
        String backup = backupDir.toAbsolutePath().toString().replace("'", "''");
        String log = logFile.toAbsolutePath().toString().replace("'", "''");
        String startScript = Path.of(root, "start.ps1").toAbsolutePath().toString().replace("'", "''");
        return """
                $ErrorActionPreference = 'Stop'
                function Log($m) { Add-Content -LiteralPath '%s' -Value ("[" + (Get-Date -Format 'HH:mm:ss') + "] " + $m) -Encoding UTF8 }
                Log '=== Apply GitHub Release update start ==='
                # 等待当前运行中的 Java 进程退出（最多 60 秒）
                for ($i = 0; $i -lt 120; $i++) {
                  $procs = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
                    Where-Object { $_.CommandLine -like '*%s*' })
                  if ($procs.Count -eq 0) { break }
                  Start-Sleep -Milliseconds 500
                }
                try {
                  New-Item -ItemType Directory -Force -Path '%s' | Out-Null
                  Copy-Item -LiteralPath '%s' -Destination (Join-Path '%s' '%s') -Force
                  Move-Item -LiteralPath '%s' -Destination '%s' -Force
                  if ('%s' -ne '%s' -and (Test-Path -LiteralPath '%s')) {
                    Remove-Item -LiteralPath '%s' -Force
                  }
                  Log 'Jar replaced with v%s'
                  $start = '%s'
                  if (Test-Path -LiteralPath $start) {
                    Start-Process -FilePath 'powershell.exe' -ArgumentList @(
                      '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $start, '-NoUpdate'
                    ) -WorkingDirectory '%s'
                    Log 'Restarted via start.ps1 -NoUpdate'
                  } else {
                    Start-Process -FilePath 'java.exe' -ArgumentList @('-jar', '%s') -WorkingDirectory '%s'
                    Log 'Restarted via java -jar'
                  }
                } catch {
                  Log ("UPDATE FAILED: " + $_.Exception.Message)
                }
                """.formatted(log, oldName, backup, oldPath, backup, oldName,
                newPath, targetPath, targetPath, oldPath, oldPath, oldPath,
                latest, startScript, root, targetPath, root);
    }

    private String unixScript(Path staged, File currentJar, File targetJar,
                              Path backupDir, Path logFile, String latest) {
        String log = logFile.toAbsolutePath().toString().replace("'", "'\\''");
        String oldPath = currentJar.getAbsolutePath().replace("'", "'\\''");
        String newPath = staged.toAbsolutePath().toString().replace("'", "'\\''");
        String targetPath = targetJar.getAbsolutePath().replace("'", "'\\''");
        String backup = backupDir.toAbsolutePath().toString().replace("'", "'\\''");
        String root = currentJar.getParentFile().getAbsolutePath().replace("'", "'\\''");
        return """
                #!/bin/sh
                log() { echo "[$(date +%%H:%%M:%%S)] $1" >> '%s'; }
                log '=== Apply GitHub Release update start ==='
                i=0
                while [ $i -lt 60 ]; do
                  ps -ef | grep -F '%s' | grep -v grep > /dev/null || break
                  sleep 1
                  i=$((i+1))
                done
                mkdir -p '%s'
                cp -f '%s' '%s/' || { log 'UPDATE FAILED: backup'; exit 1; }
                mv -f '%s' '%s' || { log 'UPDATE FAILED: replace'; exit 1; }
                if [ '%s' != '%s' ] && [ -f '%s' ]; then rm -f '%s'; fi
                log 'Jar replaced with v%s'
                cd '%s' || exit 1
                nohup java -jar '%s' >/dev/null 2>&1 &
                log 'Restarted via java -jar'
                """.formatted(log, oldPath, backup, oldPath, backup, newPath, targetPath,
                targetPath, oldPath, oldPath, oldPath, latest, root, targetPath);
    }

    /** 解析版本号：v3.1.0 → 3.1.0；3.1.0-beta → 3.1.0 */
    static String normalizeVersion(String tag) {
        if (tag == null) return "";
        String v = tag.trim().replaceFirst("^[vV]", "");
        int dash = v.indexOf('-');
        if (dash >= 0) v = v.substring(0, dash);
        return v;
    }

    /** 比较 x.y.z 形式的版本号，a > b 返回正数 */
    static int compareVersions(String a, String b) {
        String[] pa = normalizeVersion(a).split("\\.");
        String[] pb = normalizeVersion(b).split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int x = toInt(i < pa.length ? pa[i] : "0");
            int y = toInt(i < pb.length ? pb[i] : "0");
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int toInt(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? "" : v.asText();
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n…（已截断）";
    }
}
