package com.sports.mobile;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 首次启动时把 APK 资产里的内嵌运行时（Termux OpenJDK 21 + 依赖 .so）和 Spring Boot jar
 * 释放到应用私有目录，并给可执行文件补上执行权限。
 */
final class RuntimeInstaller {

    interface Progress {
        void onProgress(int percent, String message);
    }

    private static final int BUF_SIZE = 256 * 1024;

    private RuntimeInstaller() {
    }

    static void ensureInstalled(Context ctx, Progress progress) throws IOException {
        File files = AppConfig.filesDir(ctx);
        File runtime = AppConfig.runtimeDir(ctx);
        File jdkJava = new File(AppConfig.jdkDir(ctx), "bin/java");
        File jar = AppConfig.jarFile(ctx);
        File marker = new File(runtime, ".runtime_tag");
        String wantTag = readAssetText(ctx, AppConfig.ASSET_RUNTIME_TAG);

        if (marker.isFile() && jdkJava.isFile() && jar.isFile() && jar.length() > 0
                && wantTag.equals(readText(marker).trim())) {
            progress.onProgress(100, "运行环境已就绪");
            return;
        }

        progress.onProgress(-1, "首次启动：解压运行环境（约 1-2 分钟，仅首次）");
        deleteRecursive(runtime);
        if (!runtime.mkdirs() && !runtime.isDirectory()) {
            throw new IOException("无法创建运行时目录: " + runtime);
        }
        unzipFromAssets(ctx, AppConfig.ASSET_RUNTIME, runtime, progress);
        applyExecList(new File(runtime, "exec.txt"));

        progress.onProgress(-1, "复制应用主程序 app.jar");
        File tmpJar = new File(files, "app.jar.part");
        copyAsset(ctx, AppConfig.ASSET_JAR, tmpJar);
        if (jar.exists()) {
            //noinspection ResultOfMethodCallIgnored
            jar.delete();
        }
        if (!tmpJar.renameTo(jar)) {
            throw new IOException("无法写入 " + jar);
        }

        AppConfig.tmpDir(ctx).mkdirs();
        new File(files, "logs").mkdirs();
        writeText(marker, wantTag);
        progress.onProgress(100, "运行环境就绪");
    }

    private static void unzipFromAssets(Context ctx, String assetName, File destDir, Progress progress)
            throws IOException {
        long done = 0;
        long lastReport = 0;
        try (InputStream in = ctx.getAssets().open(assetName);
             ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            byte[] buf = new byte[BUF_SIZE];
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.isEmpty() || name.contains("..") || name.startsWith("/")) {
                    throw new IOException("非法压缩条目: " + name);
                }
                File out = new File(destDir, name);
                if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) {
                        throw new IOException("无法创建目录: " + out);
                    }
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("无法创建目录: " + parent);
                }
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        if (progress != null && done - lastReport >= 8L * 1024 * 1024) {
                            lastReport = done;
                            progress.onProgress(-1, "解压运行环境 " + (done / (1024 * 1024)) + " MB");
                        }
                    }
                }
            }
        }
    }

    private static void applyExecList(File execList) throws IOException {
        if (!execList.isFile()) {
            return;
        }
        File base = execList.getParentFile();
        List<String> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(execList), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
        }
        for (String rel : lines) {
            File f = new File(base, rel);
            if (f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.setExecutable(true, false);
            }
        }
    }

    private static void copyAsset(Context ctx, String assetName, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (InputStream in = ctx.getAssets().open(assetName);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[BUF_SIZE];
            int n;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.getFD().sync();
        }
    }

    private static String readAssetText(Context ctx, String assetName) throws IOException {
        try (InputStream in = ctx.getAssets().open(assetName)) {
            byte[] buf = new byte[1024];
            int n = in.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, StandardCharsets.UTF_8);
        }
    }

    private static String readText(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(4096, Math.max(1, f.length()))];
            int n = in.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, StandardCharsets.UTF_8);
        }
    }

    private static void writeText(File f, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteRecursive(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
