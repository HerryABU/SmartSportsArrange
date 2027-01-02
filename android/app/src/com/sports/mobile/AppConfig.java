package com.sports.mobile;

import java.io.File;

/** 运行时路径与端口等常量集中定义。 */
final class AppConfig {

    static final int PORT = 8899;
    static final String BASE_URL = "http://127.0.0.1:" + PORT + "/";
    static final String SERVER_URL = BASE_URL;
    static final String HEALTH_URL = "http://127.0.0.1:" + PORT + "/api/system/health";

    static final String DATABASE_PROFILE = "h2";
    static final String ASSET_JAR = "app.jar";
    static final String ASSET_RUNTIME = "runtime.zip";
    static final String ASSET_RUNTIME_TAG = "runtime.tag";

    static final int SERVER_START_TIMEOUT_MS = 300_000;

    private AppConfig() {
    }

    static File filesDir(android.content.Context ctx) {
        return ctx.getFilesDir();
    }

    static File runtimeDir(android.content.Context ctx) {
        return new File(filesDir(ctx), "runtime");
    }

    static File jdkDir(android.content.Context ctx) {
        return new File(runtimeDir(ctx), "jdk");
    }

    static File runtimeLibDir(android.content.Context ctx) {
        return new File(runtimeDir(ctx), "lib");
    }

    static File jarFile(android.content.Context ctx) {
        return new File(filesDir(ctx), "app.jar");
    }

    static File tmpDir(android.content.Context ctx) {
        return new File(filesDir(ctx), "tmp");
    }

    static File logFile(android.content.Context ctx) {
        return new File(new File(filesDir(ctx), "logs"), "server.log");
    }
}
