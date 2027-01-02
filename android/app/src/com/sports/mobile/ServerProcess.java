package com.sports.mobile;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 启动并守护内嵌的 Spring Boot 进程（java -jar app.jar --spring.profiles.active=h2）。
 */
final class ServerProcess {

    private static final int TAIL_MAX = 24000;
    private static volatile Process process;
    private static final StringBuilder TAIL = new StringBuilder();
    private static volatile boolean starting;

    private ServerProcess() {
    }

    static boolean isPortOpen() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", AppConfig.PORT), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static boolean isHealthUp() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(AppConfig.HEALTH_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(1000);
            conn.setReadTimeout(2000);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            return code == 200;
        } catch (IOException e) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static boolean isServerAlive() {
        Process p = process;
        return p != null && p.isAlive();
    }

    static synchronized void ensureStarted(Context ctx) throws IOException {
        if (isHealthUp()) {
            return;
        }
        if (process != null && process.isAlive()) {
            return;
        }
        start(ctx);
    }

    private static void start(Context ctx) throws IOException {
        File files = AppConfig.filesDir(ctx);
        File jdk = AppConfig.jdkDir(ctx);
        File runtimeLib = AppConfig.runtimeLibDir(ctx);
        File javaBin = new File(jdk, "bin/java");
        File jar = AppConfig.jarFile(ctx);
        File tmp = AppConfig.tmpDir(ctx);
        if (!javaBin.isFile()) {
            throw new IOException("缺少内嵌 Java 运行时: " + javaBin);
        }
        if (!jar.isFile()) {
            throw new IOException("缺少应用主程序: " + jar);
        }
        tmp.mkdirs();
        File logFile = AppConfig.logFile(ctx);
        File logDir = logFile.getParentFile();
        if (logDir != null) {
            logDir.mkdirs();
        }

        ProcessBuilder pb = new ProcessBuilder(
                javaBin.getAbsolutePath(),
                "-Djava.home=" + jdk.getAbsolutePath(),
                "-Djava.io.tmpdir=" + tmp.getAbsolutePath(),
                "-Duser.home=" + files.getAbsolutePath(),
                "-Dfile.encoding=UTF-8",
                "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8",
                "-Xmx512m",
                "-XX:+UseSerialGC",
                "-jar", jar.getAbsolutePath(),
                "--spring.profiles.active=" + AppConfig.DATABASE_PROFILE,
                // 钉死 H2 数据源：Android 上 SQLite 驱动（glibc 原生库）不可用，
                // 命令行参数优先级最高，避免安装向导/ db-config.json 把数据源切走
                "--spring.datasource.url=jdbc:h2:file:./data/sports_meet;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;AUTO_RECONNECT=TRUE",
                "--spring.datasource.driver-class-name=org.h2.Driver",
                "--spring.datasource.username=sa",
                "--spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
                "--spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
                "--app.port=" + AppConfig.PORT,
                "--app.host=127.0.0.1");
        pb.directory(files);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        String libPath = jdk.getAbsolutePath() + "/lib"
                + ":" + jdk.getAbsolutePath() + "/lib/server"
                + ":" + runtimeLib.getAbsolutePath();
        env.put("LD_LIBRARY_PATH", libPath);
        env.put("JAVA_HOME", jdk.getAbsolutePath());
        env.put("TMPDIR", tmp.getAbsolutePath());
        env.put("HOME", files.getAbsolutePath());
        env.put("PATH", jdk.getAbsolutePath() + "/bin:/system/bin:/system/xbin");
        env.put("LANG", "C.UTF-8");

        synchronized (TAIL) {
            TAIL.setLength(0);
        }
        Process p = pb.start();
        process = p;
        drainOutput(p, logFile);
    }

    private static void drainOutput(Process p, File logFile) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    p.getInputStream(), StandardCharsets.UTF_8));
                 Writer log = new OutputStreamWriter(new FileOutputStream(logFile, false),
                         StandardCharsets.UTF_8)) {
                String line;
                while ((line = r.readLine()) != null) {
                    log.write(line);
                    log.write('\n');
                    log.flush();
                    synchronized (TAIL) {
                        TAIL.append(line).append('\n');
                        if (TAIL.length() > TAIL_MAX) {
                            TAIL.delete(0, TAIL.length() - TAIL_MAX);
                        }
                    }
                }
            } catch (IOException ignored) {
                // 进程结束或日志文件无法写入，不影响主流程
            }
        }, "server-log");
        t.setDaemon(true);
        t.start();
    }

    /** 等待服务健康检查通过；返回 true 表示已就绪。 */
    static boolean waitUntilReady(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (isHealthUp()) {
                return true;
            }
            Process p = process;
            if (p != null && !p.isAlive()) {
                return false;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    static String tailLog(int maxChars) {
        synchronized (TAIL) {
            int len = TAIL.length();
            if (len <= maxChars) {
                return TAIL.toString();
            }
            return TAIL.substring(len - maxChars);
        }
    }

    static void stop() {
        Process p = process;
        process = null;
        if (p != null) {
            p.destroy();
            try {
                if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
