package com.sports.mobile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 手机版首次启动（全新数据库）自动完成建站：与安装向导等价，创建默认管理员 admin / admin123。
 * 已安装（installed.flag 存在或库里已有用户）时不做任何事；失败也不阻断启动，前端会显示安装向导。
 */
final class SetupBootstrap {

    static final String DEFAULT_ADMIN = "admin";
    static final String DEFAULT_PASSWORD = "admin123";

    private SetupBootstrap() {
    }

    static void ensureInstalled() {
        try {
            String status = request("GET", AppConfig.BASE_URL + "api/setup/status", null);
            if (status == null || status.contains("\"installed\":true")) {
                return;
            }
            String body = "{\"siteName\":\"运动会编排\",\"adminUsername\":\"" + DEFAULT_ADMIN
                    + "\",\"adminPassword\":\"" + DEFAULT_PASSWORD
                    + "\",\"dbType\":\"sqlite\"}";
            request("POST", AppConfig.BASE_URL + "api/setup/install", body);
        } catch (Exception ignored) {
            // 安装失败不阻断启动
        }
    }

    private static String request(String method, String url, String body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String resp = in == null ? "" : readAll(in);
        if (in != null) {
            in.close();
        }
        conn.disconnect();
        return resp;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
