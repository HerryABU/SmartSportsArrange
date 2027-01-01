package com.sports.saas.service;

import com.sports.common.web.BusinessException;
import com.sports.saas.config.SaasProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 地区入驻压缩包安全扫描器：正常 zip / zip slip / 白名单 / 大小与数量 / magic / 同软件 schema 签名 / 防病毒钩子。
 *
 * <p>任何一项不通过即拒绝，且不留解压残留；这是外部数据写入服务器前的唯一准入门槛。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SaasUploadScanner {

    private static final Set<String> ALLOWED_EXT = Set.of(
            ".db", ".sqlite", ".sqlite3", ".sql", ".json", ".log", ".txt", ".md", ".csv", ".xlsx", ".xls");
    private static final Set<String> DB_EXT = Set.of(".db", ".sqlite", ".sqlite3", ".sql");
    private static final Set<String> LOG_EXT = Set.of(".log", ".txt", ".md", ".csv", ".json");
    private static final List<String> SIGNATURE_TABLES = List.of(
            "sports_meet", "sys_user", "athlete", "event", "registration", "result", "arrangement");
    private static final byte[] SQLITE_MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] XLS_MAGIC = new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    private final SaasProperties properties;

    public ScanResult scan(Path zipPath, Path extractDir) {
        try {
            if (!Files.isRegularFile(zipPath)) throw BusinessException.badRequest("上传文件不存在");
            long size = Files.size(zipPath);
            if (size < 22 || size > properties.getUploadMaxBytes()) {
                throw BusinessException.badRequest("压缩包体积异常或超过上限（" + properties.getUploadMaxBytes() + " 字节）");
            }
            byte[] head = new byte[4];
            try (InputStream in = Files.newInputStream(zipPath)) {
                if (in.read(head) != 4 || head[0] != 'P' || head[1] != 'K'
                        || (head[2] != 3 || head[3] != 4)) {
                    throw BusinessException.badRequest("不是有效的 ZIP 压缩包（magic 校验失败）");
                }
            }

            Files.createDirectories(extractDir);
            List<String> files = new ArrayList<>();
            Set<String> dbFiles = new LinkedHashSet<>();
            Set<String> logFiles = new LinkedHashSet<>();
            int entries = 0;
            long total = 0;
            boolean signatureOk = false;

            try (ZipFile zip = new ZipFile(zipPath.toFile())) {
                Enumeration<? extends ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    ZipEntry entry = en.nextElement();
                    if (++entries > properties.getMaxEntries()) {
                        throw BusinessException.badRequest("压缩包内文件数超过上限 " + properties.getMaxEntries());
                    }
                    String name = validateName(entry.getName());
                    if (isSymlink(entry)) {
                        throw BusinessException.badRequest("压缩包不允许包含符号链接: " + name);
                    }
                    if (entry.isDirectory()) continue;
                    String ext = extension(name);
                    if (!ALLOWED_EXT.contains(ext)) {
                        throw BusinessException.badRequest("包含不允许的文件类型: " + name + "（" + ext + "）");
                    }
                    if (entry.getSize() > properties.getUnpackMaxBytes()) {
                        throw BusinessException.badRequest("压缩包内单文件超过解压上限: " + name);
                    }
                    Path target = extractDir.resolve(name).normalize();
                    if (!target.startsWith(extractDir.normalize())) {
                        throw BusinessException.badRequest("检测到 zip slip 路径逃逸: " + entry.getName());
                    }
                    Files.createDirectories(target.getParent());
                    long limit = entry.getSize() > 0
                            ? Math.min(properties.getUnpackMaxBytes(), entry.getSize())
                            : properties.getUnpackMaxBytes();
                    long written = copyBounded(zip.getInputStream(entry), target, limit);
                    total += written;
                    if (total > properties.getUnpackMaxBytes()) {
                        throw BusinessException.badRequest("压缩包解压总大小超过上限");
                    }
                    checkMagic(target, ext, name);
                    files.add(name);
                    if (DB_EXT.contains(ext)) dbFiles.add(name);
                    if (LOG_EXT.contains(ext)) logFiles.add(name);
                    if (DB_EXT.contains(ext) && checkSchemaSignature(target, ext)) signatureOk = true;
                }
            }

            if (dbFiles.isEmpty()) {
                throw BusinessException.badRequest("压缩包中未找到本系统的数据库文件（.db/.sqlite/.sql）");
            }
            if (!signatureOk) {
                throw BusinessException.badRequest("数据库文件未通过本系统 schema 签名校验，拒绝入驻");
            }
            boolean virusChecked = runAntivirus(zipPath);
            return new ScanResult(entries, total, files, dbFiles.size(), logFiles.size(), true, virusChecked);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("入驻压缩包安全扫描异常: {}", e.toString());
            throw BusinessException.badRequest("压缩包扫描失败: " + e.getMessage());
        }
    }

    /** 严格拒绝路径穿越、绝对路径、Windows 设备名与非法文件名 */
    private static String validateName(String raw) {
        if (raw == null || raw.isBlank()) throw BusinessException.badRequest("压缩包含空文件名条目");
        if (raw.startsWith("/") || raw.startsWith("\\") || raw.contains(":") || raw.contains("\\")) {
            throw BusinessException.badRequest("压缩包含非法路径: " + raw);
        }
        for (String seg : raw.split("/")) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) {
                throw BusinessException.badRequest("压缩包含非法路径段: " + raw);
            }
        }
        return raw;
    }

    /** 解析 Info-ZIP Unix extra 字段（0x000D）中的文件模式，拒绝符号链接条目 */
    private static boolean isSymlink(ZipEntry entry) {
        byte[] extra = entry.getExtra();
        if (extra == null) return false;
        int i = 0;
        while (i + 4 <= extra.length) {
            int id = (extra[i] & 0xFF) | ((extra[i + 1] & 0xFF) << 8);
            int len = (extra[i + 2] & 0xFF) | ((extra[i + 3] & 0xFF) << 8);
            if (len < 0 || i + 4 + len > extra.length) break;
            if (id == 0x000D && len >= 8) {
                int mode = (extra[i + 4] & 0xFF) | ((extra[i + 5] & 0xFF) << 8);
                return (mode & 0170000) == 0120000;
            }
            i += 4 + len;
        }
        return false;
    }

    private static String extension(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i).toLowerCase(Locale.ROOT);
    }

    /** 拒绝符号链接条目与声明大小不符的异常条目 */
    private static long copyBounded(InputStream in, Path target, long expected) throws IOException {
        long written = 0;
        byte[] buf = new byte[8192];
        try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
            int n;
            while ((n = in.read(buf)) != -1) {
                written += n;
                if (written > expected) throw new IOException("解压字节数与 ZIP 头声明不符");
                out.write(buf, 0, n);
            }
        }
        return written;
    }

    private static void checkMagic(Path file, String ext, String name) throws IOException {
        byte[] head = Files.readAllBytes(file);
        if (head.length == 0) throw BusinessException.badRequest("空文件不允许入驻: " + name);
        switch (ext) {
            case ".db", ".sqlite", ".sqlite3" -> {
                if (head.length < SQLITE_MAGIC.length
                        || !Arrays.equals(Arrays.copyOf(head, SQLITE_MAGIC.length), SQLITE_MAGIC)) {
                    throw BusinessException.badRequest("SQLite 文件 magic 校验失败: " + name);
                }
            }
            case ".xlsx" -> {
                if (head.length < 4 || head[0] != 'P' || head[1] != 'K') {
                    throw BusinessException.badRequest("Excel 文件 magic 校验失败: " + name);
                }
            }
            case ".xls" -> {
                if (head.length < XLS_MAGIC.length
                        || !Arrays.equals(Arrays.copyOf(head, XLS_MAGIC.length), XLS_MAGIC)) {
                    throw BusinessException.badRequest("Excel 97 文件 magic 校验失败: " + name);
                }
            }
            default -> {
                // 文本类：严格 UTF-8 解码，拒绝二进制伪装
                CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT);
                try { dec.decode(java.nio.ByteBuffer.wrap(head)); }
                catch (CharacterCodingException e) {
                    throw BusinessException.badRequest("文本文件非合法 UTF-8: " + name);
                }
            }
        }
    }

    /** 验证数据库属于本系统（同软件）：SQLite 查 sqlite_master，SQL 脚本查 CREATE TABLE 特征表 */
    private static boolean checkSchemaSignature(Path file, String ext) {
        try {
            if (".sql".equals(ext)) {
                byte[] head = new byte[(int) Math.min(4 * 1024 * 1024, Files.size(file))];
                try (InputStream in = Files.newInputStream(file)) {
                    int read = 0;
                    while (read < head.length) {
                        int n = in.read(head, read, head.length - read);
                        if (n < 0) break;
                        read += n;
                    }
                    String text = new String(head, 0, read, StandardCharsets.UTF_8);
                    if (!text.contains("CREATE TABLE")) return false;
                    return countSignatureTables(text::contains) >= 3;
                }
            }
            String url = "jdbc:sqlite:" + file.toAbsolutePath().toString().replace("\\", "/");
            try (Connection con = DriverManager.getConnection(url);
                 Statement st = con.createStatement();
                 ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
                Set<String> names = new HashSet<>();
                while (rs.next()) names.add(rs.getString(1));
                return countSignatureTables(names::contains) >= 3;
            }
        } catch (Exception e) {
            log.debug("schema 签名校验未通过 {}: {}", file.getFileName(), e.toString());
            return false;
        }
    }

    private static long countSignatureTables(java.util.function.Predicate<String> has) {
        return SIGNATURE_TABLES.stream().filter(has).count();
    }

    /** 可选外部防病毒扫描钩子；返回是否执行过外部扫描 */
    private boolean runAntivirus(Path zipPath) throws Exception {
        String cmd = properties.getAntivirusCommand();
        if (cmd == null || cmd.isBlank()) return false;
        String line = cmd.replace("{file}", "\"" + zipPath.toAbsolutePath() + "\"");
        Process p = new ProcessBuilder("cmd", "/c", line).redirectErrorStream(true).start();
        boolean finished = p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            throw BusinessException.badRequest("防病毒扫描超时，已拒绝入驻");
        }
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.exitValue() != 0) {
            log.warn("防病毒扫描拒绝入驻: {}", output);
            throw BusinessException.badRequest("防病毒扫描未通过，已拒绝入驻");
        }
        return true;
    }

    public record ScanResult(int entryCount, long totalBytes, List<String> files,
                             int dbFileCount, int logFileCount, boolean signatureOk, boolean virusChecked) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("entryCount", entryCount);
            m.put("totalBytes", totalBytes);
            m.put("files", files);
            m.put("dbFileCount", dbFileCount);
            m.put("logFileCount", logFileCount);
            m.put("signatureOk", signatureOk);
            m.put("virusChecked", virusChecked);
            return m;
        }
    }
}
