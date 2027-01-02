package com.sports;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.context.annotation.Bean;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

@SpringBootApplication
@EnableCaching
@EnableAsync
@EnableScheduling
public class SportsApplication {

    public static void main(String[] args) {
        // === Java 适配目标终端编码，消除乱码（Win/Linux/Mac 通用）===
        autoDetectConsoleEncoding();
        // === -h / --help：仅打印帮助页并退出，不启动 Web 服务（主进程）===
        if (isHelpRequested(args)) {
            printHelp();
            System.exit(0);
        }
        // === 临时目录兜底：Termux/Android 等环境 /tmp 不存在或不可写 ===
        ensureWritableTempDir();
        // === 运行目录 .env 文件：提供数据库/运行配置（覆盖下方 db-config.json）===
        applyEnvFile();
        // === 数据库热迁移：若存在外部连接配置，启动时自动切换数据源（.env 已指定数据源时让位）===
        applyExternalDbConfig();
        // === 应用运行配置：自定义端口/绑定地址（--app.port / --app.host 等）===
        applyAppConfig(args);
        SpringApplication.run(SportsApplication.class, args);
    }

    /**
     * 确保 java.io.tmpdir 可用：Termux/Android 等环境默认临时目录不存在或不可写，
     * 而 Tomcat 创建 work 目录、sqlite-jdbc 释放本地库都依赖它。
     * 当前临时目录无法实际创建文件时，回退到运行目录下的 ./data/tmp（自动创建）。
     */
    private static void ensureWritableTempDir() {
        String tmp = System.getProperty("java.io.tmpdir");
        if (tmp != null && !tmp.isBlank() && isDirCreatable(new File(tmp))) return;
        try {
            File fallback = new File("./data/tmp").getCanonicalFile();
            if (!fallback.isDirectory() && !fallback.mkdirs()) return;
            if (!isDirCreatable(fallback)) return;
            System.setProperty("java.io.tmpdir", fallback.getAbsolutePath());
            // JDK 在 JVM 启动时就缓存了旧的 tmpdir，Files.createTempDirectory(prefix) 不受
            // 之后 setProperty 影响 → 另行标记，由 WebServerFactoryCustomizer 显式指定 Tomcat 目录。
            File docbase = new File(fallback, "docbase");
            if (!docbase.isDirectory()) docbase.mkdirs();
            System.setProperty("sports.tomcat.fallback-dir", fallback.getAbsolutePath());
            System.out.println("[init] 默认临时目录不可用，改用: " + fallback.getAbsolutePath());
        } catch (Exception ignored) {
        }
    }

    /** 目录可写性探针：实际创建并删除一个临时文件，避免只靠 canWrite() 的误判 */
    private static boolean isDirCreatable(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        try {
            File probe = File.createTempFile("sports", ".tmp", dir);
            return probe.delete();
        } catch (Exception e) {
            return false;
        }
    }

    /** 是否请求显示帮助页（-h / --help / /? / -? / /h） */
    private static boolean isHelpRequested(String[] args) {
        for (String a : args) {
            if (a == null) continue;
            String s = a.trim();
            if (s.equals("-h") || s.equalsIgnoreCase("--help")
                    || s.equals("/?") || s.equals("-?") || s.equalsIgnoreCase("/h")) {
                return true;
            }
        }
        return false;
    }

    /** 打印使用帮助页（端口 / 网口 / 数据库选型），不启动服务 */
    private static void printHelp() {
        for (String l : helpLines()) {
            System.out.println(l);
        }
    }

    /**
     * 帮助页内容（**包级可见以便测试**）。
     *
     * <p>抽成独立方法而不是直接在 {@code printHelp} 里打印，是为了能用测试钉住一条契约：
     * <b>帮助页里的版本号与 jar 名必须由 {@link #detectVersion()} 推导</b>，
     * 不得再手写一份 —— 曾经这里写死过 {@code sports-2.7.3.jar}，
     * 而横幅同时显示 {@code v2.8.5}，同一个程序在两处自报不同版本。</p>
     */
    static String[] helpLines() {
        String v = detectVersion();
        // ⚠️ jar 名**由版本推导**，不写死：帮助页里再抄一份版本号，就是又一个会忘记同步的副本。
        String jar = "sports-" + v + ".jar";
        String[] lines = {
            "==============================================================",
            " 运动会智能编排系统 (SmartSportsArrange)  v" + v,
            "==============================================================",
            "",
            "用法：",
            "  java -jar " + jar + " [选项]",
            "",
            "说明：传入 -h / --help 时，仅打印本帮助并立即退出，不会启动 Web 服务。",
            "",
            "--------------------------------------------------------------",
            "一、网络（端口 / 网口 / 绑定地址）",
            "--------------------------------------------------------------",
            "  端口（port）设置优先级（高 -> 低）：",
            "    1) 命令行  --app.port=8899          本次运行生效（推荐）",
            "    2) 环境变量 SERVER_PORT=8899        docker -e 等场景",
            "    3) 运行目录 .env 的 SERVER_PORT=8899 文件版环境变量，重启生效",
            "    4) 文件 data/app-config.json 的 port 字段  设置界面保存，重启生效",
            "    5) 默认 8080",
            "    （标准 Spring 参数 --server.port=8899 亦可用，优先级更高）",
            "",
            "  网口 / 绑定地址（host）设置：",
            "    --app.host=0.0.0.0        绑定全部网卡（默认，局域网可访问）",
            "    --app.host=127.0.0.1      仅本机回环，不接受外部连接",
            "    --app.host=::             绑定全部 IPv6 网卡",
            "    --app.host=192.168.1.10   仅绑定指定网卡 IP",
            "    也可用 data/app-config.json 的 host 字段，或标准 --server.address=...",
            "    不设置时绑定全部网卡。",
            "    运行目录 .env 文件同样支持 SERVER_PORT / SERVER_ADDRESS 键（重启生效）。",
            "",
            "  访问地址示例： http://<本机IP>:<port>/",
            "",
            "--------------------------------------------------------------",
            "二、数据库（三选一，默认 SQLite 零配置）",
            "--------------------------------------------------------------",
            "  ① SQLite（默认，零配置，文件 ./sports_meet.db）",
            "        java -jar " + jar,
            "        纯文件库，无需安装数据库服务，适合单机 / 演示。",
            "",
            "  ② H2（Java 原生嵌入式数据库，文件模式 ./data/sports_meet）",
            "        java -jar " + jar + " --spring.profiles.active=h2",
            "        随 JVM 启动、无需外部服务，兼容 MySQL 模式（MODE=MySQL）。",
            "",
            "  ③ MySQL（生产环境，需先建库）",
            "        java -jar " + jar + " --spring.profiles.active=mysql",
            "",
            "  ▶ 通过 .env 文件配置（推荐部署方式）：",
            "        在 jar 同目录放置 .env，启动自动读取，例如切换 MySQL：",
            "          SPRING_DATASOURCE_URL=jdbc:mysql://host:3306/sports_meet?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true",
            "          SPRING_DATASOURCE_USERNAME=root",
            "          SPRING_DATASOURCE_PASSWORD=root",
            "          SPRING_DATASOURCE_DRIVER_CLASS_NAME=com.mysql.cj.jdbc.Driver",
            "          SPRING_JPA_DATABASE_PLATFORM=org.hibernate.dialect.MySQLDialect",
            "        也可直接 export 这些变量后启动（Spring 原生支持 OS 环境变量）。",
            "",
            "  数据库热迁移（在线切换，无需改代码）：",
            "        系统设置 -> 数据库迁移 中操作，写入 data/db-config.json；",
            "        重启应用后自动按该文件切换数据源（SQLite / H2 / MySQL 互转），",
            "        但 .env 中启用数据源键时以 .env 为准（注释掉 .env 的",
            "        SPRING_DATASOURCE_* 键即可让界面迁移接管）。迁移过程不中断服务。",
            "",
            "--------------------------------------------------------------",
            "三、其它常用选项",
            "--------------------------------------------------------------",
            "  --spring.profiles.active=<profile>   激活配置 Profile（h2 / mysql）",
            "  --help / -h / /?                     显示本帮助并退出",
            "  完整配置见 application.yml 及各 application-<db>.yml。",
            "",
            "==============================================================",
        };
        return lines;
    }

    /**
     * 读取应用版本 —— **委派给 {@link ExportNaming#appVersion()}**，全应用只有那一处
     * 解析版本（清单 {@code Implementation-Version} → Maven 自动生成的
     * {@code pom.properties} → 最后兜底常量）。
     *
     * <p>⚠️ 这里原来自己抄了一份解析逻辑，还写死了 {@code "2.7.3"}：于是帮助页出现
     * 「横幅说 v2.8.5、用法行写 {@code sports-2.7.3.jar}」的自相矛盾 ——
     * 同一个程序在两处自报不同版本，用户照着敲的命令还找不到文件。
     * 多一个副本就多一个会忘记同步的地方，所以直接复用已有实现。</p>
     *
     * <p>{@code pom.properties} 在 boot 重打包后位于 **jar 根**（不在 BOOT-INF/classes
     * 这个运行期 classpath 上），因此**发行 jar 走的是清单那条路**；IDE 内直接运行
     * 取不到清单，落到兜底常量（见 {@code ExportNaming} 的说明）。</p>
     */
    private static String detectVersion() {
        return com.sports.common.util.ExportNaming.appVersion();
    }

    /**
     * 读取 data/app-config.json（设置界面保存）与命令行参数，覆盖服务端口/绑定地址。
     * 支持的用户接口（优先级从高到低）：
     *   1) 命令行 --app.port=8899 --app.host=::（本次运行生效，推荐）
     *   2) 环境变量 SERVER_PORT（docker -e 等）
     *   3) 运行目录 .env 的 SERVER_PORT / SERVER_ADDRESS（文件版环境变量，重启生效）
     *   4) data/app-config.json 的 port / host 字段（系统设置界面保存，重启生效）
     *   5) 默认端口 8080、绑定全部网卡
     * 标准 Spring 参数 --server.port / --server.address 仍可直接使用（优先级更高）。
     */
    private static void applyAppConfig(String[] args) {
        // 在 Spring 上下文刷新前显式锁定服务端口，避免在某些运行环境下
        // application.yml 中的 server.port 未被正确解析（表现为绑定随机端口 0）。
        final int defaultPort = 8080;

        // 读取 data/app-config.json（不存在则为 null）
        Map<String, Object> cfg = readAppConfigFile();

        // ---- 端口解析 ----
        int port = defaultPort;
        String portSource = "默认";
        String cliPort = argValue(args, "app.port");
        if (cliPort != null && cliPort.isBlank()) cliPort = null;
        if (cliPort != null) {
            Integer p = parsePort(cliPort);
            if (p != null) { port = p; portSource = "命令行 --app.port"; }
        }
        if (portSource.equals("默认")) {
            String envPort = System.getenv("SERVER_PORT");
            if (envPort != null && !envPort.isBlank()) {
                Integer p = parsePort(envPort.trim());
                if (p != null) { port = p; portSource = "环境变量 SERVER_PORT"; }
            }
        }
        if (portSource.equals("默认")) {
            String envFilePort = ENV_FILE.get("SERVER_PORT");
            if (envFilePort != null && !envFilePort.isBlank()) {
                Integer p = parsePort(envFilePort.trim());
                if (p != null) { port = p; portSource = ".env SERVER_PORT"; }
            }
        }
        if (portSource.equals("默认") && cfg != null) {
            Object cp = cfg.get("port");
            if (cp != null) {
                Integer p = cp instanceof Number n ? n.intValue() : parsePort(String.valueOf(cp));
                if (p != null) { port = p; portSource = "data/app-config.json"; }
            }
        }
        System.setProperty("server.port", String.valueOf(port));
        System.out.println("[app-config] 使用端口: " + port + "（来源: " + portSource + "）");

        // ---- 绑定地址解析（默认绑定全部网卡，不设置 server.address）----
        String host = null;
        String hostSource = null;
        String cliHost = argValue(args, "app.host");
        if (cliHost != null && cliHost.isBlank()) cliHost = null;
        if (cliHost != null) { host = cliHost; hostSource = "命令行 --app.host"; }
        else if (ENV_FILE.get("SERVER_ADDRESS") != null && !ENV_FILE.get("SERVER_ADDRESS").isBlank()) {
            host = ENV_FILE.get("SERVER_ADDRESS").trim(); hostSource = ".env SERVER_ADDRESS";
        }
        else if (cfg != null && cfg.get("host") != null && !String.valueOf(cfg.get("host")).isBlank()) {
            host = String.valueOf(cfg.get("host")); hostSource = "data/app-config.json(host)";
        }
        // 未显式指定 host 时，按 bindMode 推导（ipv4 / ipv6 / localhost / all / ip）
        if (host == null && cfg != null) {
            String mode = str(cfg.get("bindMode"), null);
            if (mode != null && !mode.isBlank()) {
                String derived = hostForBindMode(mode);
                if (derived != null) { host = derived; hostSource = "data/app-config.json(bindMode)"; }
            }
        }
        if (host != null) {
            System.setProperty("server.address", host);
            System.out.println("[app-config] 绑定地址: " + host + "（来源: " + hostSource + "）");
        }
    }

    /** 从命令行参数中取 --key=value 的值；未提供返回 null */
    private static String argValue(String[] args, String key) {
        String prefix = "--" + key + "=";
        for (String a : args) {
            if (a != null && a.startsWith(prefix)) {
                String v = a.substring(prefix.length()).trim();
                if (!v.isEmpty()) return v;
            }
        }
        return null;
    }

    /** 解析合法端口（1-65535），非法返回 null */
    private static Integer parsePort(String s) {
        try {
            int p = Integer.parseInt(s);
            return (p > 0 && p < 65536) ? p : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 将网络绑定模式转换为 server.address 实际值。
     *   ipv4      -> 0.0.0.0（仅 IPv4 全部网卡）
     *   ipv6      -> ::     （IPv6 双栈，可同时接受 IPv4-mapped）
     *   localhost -> 127.0.0.1（仅本机回环）
     *   all       -> null  （不显式设置 = 框架默认绑定全部网卡）
     *   ip        -> null  （自定义 IP 需配合 host 字段，本函数不推导）
     * 返回 null 表示「不显式设置绑定地址」。
     */
    private static String hostForBindMode(String mode) {
        return switch (mode.toLowerCase()) {
            case "ipv4" -> "0.0.0.0";
            case "ipv6" -> "::";
            case "localhost", "loopback" -> "127.0.0.1";
            default -> null; // all / ip / 未知：不显式设置
        };
    }

    /** 读取 data/app-config.json；不存在或解析失败返回 null */
    private static Map<String, Object> readAppConfigFile() {
        File cfg = new File("./data/app-config.json");
        if (!cfg.exists()) return null;
        try {
            return new tools.jackson.databind.ObjectMapper().readValue(cfg, Map.class);
        } catch (Exception e) {
            System.err.println("[app-config] 读取应用运行配置失败，回退默认配置: " + e.getMessage());
            return null;
        }
    }

    /**
     * 读取 data/db-config.json（数据库迁移后写入），覆盖数据源连接与方言。
     * 迁移完成后重启应用即自动切换至目标数据库，无需手动改配置。
     * 优先级低于 .env：.env 中启用了数据源键（URL/驱动/方言任一）时本文件让位，
     * 需要让界面迁移接管时，注释 .env 中的 SPRING_DATASOURCE_* / SPRING_JPA_DATABASE_PLATFORM 键即可。
     */
    private static void applyExternalDbConfig() {
        File cfg = new File("./data/db-config.json");
        if (!cfg.exists()) return;
        boolean envHasDb = ENV_FILE.containsKey("SPRING_DATASOURCE_URL")
                || ENV_FILE.containsKey("SPRING_DATASOURCE_DRIVER_CLASS_NAME")
                || ENV_FILE.containsKey("SPRING_JPA_DATABASE_PLATFORM");
        if (envHasDb) {
            System.out.println("[db-config] .env 已指定数据源（优先级更高），忽略 data/db-config.json；"
                    + "如需界面迁移生效，请注释 .env 中的 SPRING_DATASOURCE_* 键");
            return;
        }
        try {
            Map<String, Object> c = new tools.jackson.databind.ObjectMapper().readValue(cfg, Map.class);
            String type = String.valueOf(c.getOrDefault("type", "")).toLowerCase();
            String host = str(c.get("host"), "localhost");
            String port = str(c.get("port"), "3306");
            String database = str(c.get("database"), "sports");
            String username = str(c.get("username"), "root");
            String password = str(c.get("password"), "");

            if ("mysql".equals(type) || "mariadb".equals(type)) {
                String scheme = "mariadb".equals(type) ? "jdbc:mariadb://" : "jdbc:mysql://";
                System.setProperty("spring.datasource.url", scheme + host + ":" + port + "/" + database
                        + "?useUnicode=true&characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci"
                        + "&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true");
                System.setProperty("spring.datasource.driver-class-name", "mariadb".equals(type)
                        ? "org.mariadb.jdbc.Driver" : "com.mysql.cj.jdbc.Driver");
                System.setProperty("spring.datasource.username", username);
                System.setProperty("spring.datasource.password", password);
                String dialect = "mariadb".equals(type)
                        ? "org.hibernate.dialect.MariaDBDialect" : "org.hibernate.dialect.MySQLDialect";
                System.setProperty("spring.jpa.database-platform", dialect);
                System.setProperty("spring.jpa.properties.hibernate.dialect", dialect);
                System.out.println("[db-config] 使用外部 MySQL/MariaDB 数据源: " + host + ":" + port + "/" + database);
            } else if ("postgres".equals(type) || "postgresql".equals(type)) {
                System.setProperty("spring.datasource.url", "jdbc:postgresql://" + host + ":" + port + "/" + database
                        + "?stringtype=unspecified");
                System.setProperty("spring.datasource.driver-class-name", "org.postgresql.Driver");
                System.setProperty("spring.datasource.username", username);
                System.setProperty("spring.datasource.password", password);
                System.setProperty("spring.jpa.database-platform", "org.hibernate.dialect.PostgreSQLDialect");
                System.setProperty("spring.jpa.properties.hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect");
                System.out.println("[db-config] 使用外部 PostgreSQL 数据源: " + host + ":" + port + "/" + database);
            } else if ("sqlite".equals(type)) {
                String file = str(c.get("file"), "./sports_meet.db");
                String sqliteUrl = "jdbc:sqlite:" + file;
                // 开启外键强制（SQLite 默认关闭）；URL 可能已带 query 参数
                if (!sqliteUrl.contains("foreign_keys=")) {
                    sqliteUrl += (sqliteUrl.contains("?") ? "&" : "?") + "foreign_keys=ON";
                }
                System.setProperty("spring.datasource.url", sqliteUrl);
                System.setProperty("spring.datasource.driver-class-name", "org.sqlite.JDBC");
                System.setProperty("spring.datasource.username", "");
                System.setProperty("spring.datasource.password", "");
                System.setProperty("spring.jpa.database-platform", "org.hibernate.community.dialect.SQLiteDialect");
                System.setProperty("spring.jpa.properties.hibernate.dialect", "org.hibernate.community.dialect.SQLiteDialect");
                System.out.println("[db-config] 使用外部 SQLite 数据源: " + file);
            }
        } catch (Exception e) {
            System.err.println("[db-config] 读取数据库配置失败，回退默认配置: " + e.getMessage());
        }
    }

    /**
     * 读取运行目录下的 .env 文件（若存在），将其中的运行配置写入 System properties，
     * 供 Spring Boot 通过 relaxed binding 覆盖 application.yml 的默认数据源/端口。
     * 若 .env 不存在（首次运行），则先生成一个默认模板（键默认注释，SQLite 走 application.yml 默认），
     * 用户取消注释/编辑后重启生效。
     * 支持的键（标准 Spring 环境变量名）：
     *   SPRING_DATASOURCE_URL                JDBC 连接串
     *   SPRING_DATASOURCE_USERNAME           用户名
     *   SPRING_DATASOURCE_PASSWORD           密码
     *   SPRING_DATASOURCE_DRIVER_CLASS_NAME  JDBC 驱动类
     *   SPRING_JPA_DATABASE_PLATFORM         Hibernate 方言（切换 MySQL/H2 时必须设置；
     *                                        会同步写入 spring.jpa.properties.hibernate.dialect，
     *                                        避免 application.yml 钉死的 SQLiteDialect 覆盖方言）
     *   SERVER_PORT / SERVER_ADDRESS         服务端口 / 绑定地址
     * 其它以 SPRING_ 开头的键会按 relaxed binding 规则（下划线转点、转小写）原样透传。
     * 优先级（高 -> 低）：命令行 --spring.* > OS 环境变量 > 本文件(.env) > data/db-config.json（界面迁移）> application.yml。
     * 注：Spring Boot 原生亦支持 OS 环境变量，故 export 上述变量后启动同样生效；本函数仅为“放下 .env 即生效”提供便利。
     */
    private static void applyEnvFile() {
        File env = new File("./.env");
        if (!env.exists()) {
            writeDefaultEnv(env);
        }
        if (!env.exists()) return; // 模板生成失败则回退默认配置
        try {
            Map<String, String> kv = parseEnvLines(Files.readAllLines(env.toPath(), StandardCharsets.UTF_8));
            StringBuilder applied = new StringBuilder();
            for (Map.Entry<String, String> e : kv.entrySet()) {
                String key = e.getKey();
                String val = e.getValue();
                String prop = envKeyToProperty(key);
                if (prop == null) continue; // 不支持的键忽略
                System.setProperty(prop, val);
                ENV_FILE.put(key, val);
                if (applied.length() > 0) applied.append(", ");
                // 密码脱敏打印
                applied.append(key).append('=')
                        .append(key.contains("PASSWORD") ? "******" : val);
            }
            // 方言双写：application.yml 钉死了 spring.jpa.properties.hibernate.dialect，
            // 只设 database-platform 会被它覆盖 → 切 MySQL/H2 时方言不跟随。与 db-config 路径保持一致。
            String dialect = ENV_FILE.get("SPRING_JPA_DATABASE_PLATFORM");
            if (dialect != null && !dialect.isBlank()) {
                System.setProperty("spring.jpa.properties.hibernate.dialect", dialect);
            }
            if (!ENV_FILE.isEmpty()) {
                System.out.println("[env] 已读取运行目录 .env（" + ENV_FILE.size() + " 项生效）: " + applied);
            } else {
                System.out.println("[env] 已读取运行目录 .env（无生效项：键均被注释或未支持）");
            }
        } catch (Exception e) {
            System.err.println("[env] 读取 .env 失败，回退默认配置: " + e.getMessage());
        }
    }

    /** 本次启动从 .env 实际生效的键值（applyEnvFile 填充），供端口/数据源优先级仲裁 */
    static final Map<String, String> ENV_FILE = new java.util.LinkedHashMap<>();

    /**
     * 解析 .env 文本行为键值映射（纯函数，便于单测）：
     * 跳过注释/空行/无 = 行；支持 export 前缀、单双引号包裹值、键值两侧空白、首行 UTF-8 BOM。
     */
    static Map<String, String> parseEnvLines(List<String> rawLines) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < rawLines.size(); i++) {
            String line = rawLines.get(i).trim();
            if (i == 0 && line.startsWith("\uFEFF")) line = line.substring(1).trim(); // 去 UTF-8 BOM
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("export ")) line = line.substring(7).trim();
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String val = unquote(line.substring(eq + 1).trim());
            if (!key.isEmpty()) out.put(key, val);
        }
        return out;
    }

    /**
     * .env 键 → Spring 系统属性名；不支持的键返回 null（忽略）。
     * 注意：default 分支是机械转换（下划线一律转点），词内含下划线的键
     * （如 SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE）会得到错误的属性名
     * （应为 maximum-pool-size）——此类键必须像上方 case 一样显式映射。
     */
    static String envKeyToProperty(String key) {
        return switch (key) {
            case "SPRING_DATASOURCE_URL" -> "spring.datasource.url";
            case "SPRING_DATASOURCE_USERNAME" -> "spring.datasource.username";
            case "SPRING_DATASOURCE_PASSWORD" -> "spring.datasource.password";
            case "SPRING_DATASOURCE_DRIVER_CLASS_NAME" -> "spring.datasource.driver-class-name";
            case "SPRING_JPA_DATABASE_PLATFORM" -> "spring.jpa.database-platform";
            case "SERVER_PORT" -> "server.port";
            case "SERVER_ADDRESS" -> "server.address";
            default -> key.startsWith("SPRING_") ? key.toLowerCase().replace('_', '.') : null;
        };
    }

    /** 首次运行：在运行目录生成 .env 默认模板（SQLite 默认，MySQL/H2 以注释示例给出） */
    private static void writeDefaultEnv(File env) {
        try {
            Files.writeString(env.toPath(), DEFAULT_ENV_TEMPLATE, StandardCharsets.UTF_8);
            System.out.println("[env] 首次运行：已在运行目录生成 .env 模板（默认 SQLite），可编辑后重启生效");
        } catch (Exception e) {
            System.err.println("[env] 生成 .env 模板失败，回退默认配置: " + e.getMessage());
        }
    }

    /** .env 默认模板：SQLite 默认生效；MySQL/H2 以注释示例给出，切换时务必带 SPRING_JPA_DATABASE_PLATFORM */
    private static final String DEFAULT_ENV_TEMPLATE = """
# ============================================================================
# 运动会智能编排系统 (SmartSportsArrange) — 运行目录数据库 / 运行配置
# ============================================================================
# 用法：编辑本文件后重启 java -jar 即生效（无需 source / export）。
# 也可直接 export 这些变量后启动（Spring Boot 原生支持 OS 环境变量）。
# 优先级：命令行 --spring.*  >  本文件(.env)  >  data/db-config.json（界面热迁移）  >  application.yml
#
# 切换数据库时务必同时设置 SPRING_JPA_DATABASE_PLATFORM（Hibernate 方言），
# 否则会用默认的 SQLiteDialect 去连 MySQL/H2 而报错。
# 注：本文件已被 .gitignore 忽略，不会随仓库提交（避免泄露数据库密码）。
# ============================================================================

# ---------- ① SQLite（默认，零配置）----------
# 默认不启用（与 application.yml 默认值一致，走 yml 即可）；启用 .env 数据源后，
# 其优先级高于界面迁移(db-config.json)。取消注释即切换为由本文件接管数据源。
# SPRING_DATASOURCE_URL=jdbc:sqlite:./sports_meet.db?foreign_keys=ON
# SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.sqlite.JDBC
# SPRING_JPA_DATABASE_PLATFORM=org.hibernate.community.dialect.SQLiteDialect

# ---------- ② MySQL（生产环境，需先建库）----------
# SPRING_DATASOURCE_URL=jdbc:mysql://127.0.0.1:3306/sports_meet?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
# SPRING_DATASOURCE_USERNAME=root
# SPRING_DATASOURCE_PASSWORD=your_mysql_password
# SPRING_DATASOURCE_DRIVER_CLASS_NAME=com.mysql.cj.jdbc.Driver
# SPRING_JPA_DATABASE_PLATFORM=org.hibernate.dialect.MySQLDialect

# ---------- ③ H2（嵌入式，文件模式）----------
# SPRING_DATASOURCE_URL=jdbc:h2:./data/sports_meet;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE
# SPRING_DATASOURCE_USERNAME=sa
# SPRING_DATASOURCE_PASSWORD=
# SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.h2.Driver
# SPRING_JPA_DATABASE_PLATFORM=org.hibernate.dialect.H2Dialect

# ---------- ④ 服务端口与网络绑定（参考 NVS .env 风格）----------
# 也可用 data/app-config.json 的 port / host / bindMode 字段（系统设置界面保存，重启生效）。
#   SERVER_PORT    服务端口（默认 8080）
#   SERVER_ADDRESS 绑定地址：0.0.0.0=全部 IPv4 网卡；::=IPv6 双栈；127.0.0.1=仅本机；或指定网卡 IP
# 等价写法（优先级更高）：--app.port=8899  --app.host=::
# SERVER_PORT=8080
# SERVER_ADDRESS=0.0.0.0
""";

    /** 去除值两侧的引号（' 或 "），支持含空格/特殊字符的值 */
    private static String unquote(String s) {
        if (s.length() >= 2
                && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static String str(Object v, String def) {
        return v != null && !String.valueOf(v).isBlank() ? String.valueOf(v) : def;
    }

    /** 自动检测终端，Java 输出适配终端编码（Win/Linux/Mac 通用） */
    private static void autoDetectConsoleEncoding() {
        // 1. 获取终端实际编码（Windows=GBK, Linux/Mac=UTF-8）
        String consoleCharset = System.out.charset().name();

        // 2. JVM 属性对齐终端编码（后续 Logback/Spring 都会跟随）
        System.setProperty("file.encoding", consoleCharset);
        System.setProperty("sun.stdout.encoding", consoleCharset);
        System.setProperty("sun.stderr.encoding", consoleCharset);

        // 3. 重建 System.out/err，直连 OS 底层，编码对齐终端
        try {
            var cs = System.out.charset();
            System.setOut(new PrintStream(
                    new FileOutputStream(FileDescriptor.out), true, cs));
            System.setErr(new PrintStream(
                    new FileOutputStream(FileDescriptor.err), true, cs));
        } catch (Exception e) {
            try {
                var cs = System.out.charset();
                System.setOut(new PrintStream(System.out, true, cs));
                System.setErr(new PrintStream(System.err, true, cs));
            } catch (Exception ignored) {}
        }
    }

    /**
     * 临时目录回退时（Termux/Android 等默认 /tmp 不可用），给 Tomcat 显式指定 basedir 与 docBase，
     * 绕开 JDK 启动期已缓存的旧 java.io.tmpdir；正常环境不做任何改动。
     */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> tomcatTempDirCustomizer() {
        return factory -> {
            String dir = System.getProperty("sports.tomcat.fallback-dir");
            if (dir == null || dir.isBlank()) return;
            File base = new File(dir);
            if (!base.isDirectory()) return;
            factory.setBaseDirectory(base);
            File docBase = new File(base, "docbase");
            if (!docBase.isDirectory()) docBase.mkdirs();
            factory.setDocumentRoot(docBase);
        };
    }

    /** 启动时自动创建数据目录和数据库文件父目录 */
    @Bean
    ApplicationRunner ensureDataDirs() {
        return args -> {
            List<String> dirs = List.of(
                "./data", "./data/tmp", "./data/logs", "./data/uploads",
                "./data/exports", "./data/backup", "./data/avatars"
            );
            for (String dir : dirs) {
                File f = new File(dir);
                if (!f.exists()) {
                    boolean created = f.mkdirs();
                    System.out.println("[init] " + (created ? "创建目录" : "目录已存在") + ": " + f.getAbsolutePath());
                }
            }

            // SQLite: 确保数据库文件父目录存在
            File dbFile = new File("./sports_meet.db");
            File dbParent = dbFile.getAbsoluteFile().getParentFile();
            if (dbParent != null && !dbParent.exists()) {
                dbParent.mkdirs();
                System.out.println("[init] 创建数据库目录: " + dbParent.getAbsolutePath());
            }

            // H2: 确保 data 目录存在（H2 文件模式存储在此）
            File h2Dir = new File("./data");
            if (!h2Dir.exists()) {
                h2Dir.mkdirs();
            }

            System.out.println("[init] 数据目录初始化完成");
        };
    }
}
