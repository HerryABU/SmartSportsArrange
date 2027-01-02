package com.sports.mobile;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.Html;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

/**
 * 手机端外壳：内置 JDK + Spring Boot jar 启动本地服务，用 WebView 加载 http://127.0.0.1:8899。
 */
public class MainActivity extends Activity {

    private static final int REQ_FILE = 1001;

    private WebView webView;
    private volatile boolean booting;
    private ValueCallback<Uri[]> fileCallback;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        WebView.setWebContentsDebuggingEnabled(true);

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new Chrome());
        webView.setDownloadListener(new Download());
        webView.addJavascriptInterface(new Bridge(), "AndroidHost");

        setContentView(webView);
        showStatus("正在准备运行环境…");
        startBoot();
    }

    private void startBoot() {
        if (booting) {
            return;
        }
        booting = true;
        final android.content.Context appCtx = getApplicationContext();
        new Thread(() -> {
            try {
                if (!ServerProcess.isHealthUp()) {
                    RuntimeInstaller.ensureInstalled(appCtx,
                            (percent, message) -> runOnUiThread(() -> showStatus(message)));
                    runOnUiThread(() -> showStatus("正在启动服务（首次启动约 30-90 秒）…"));
                    ServerProcess.ensureStarted(appCtx);
                    boolean ok = ServerProcess.waitUntilReady(AppConfig.SERVER_START_TIMEOUT_MS);
                    if (!ok) {
                        String tail = ServerProcess.tailLog(4000);
                        runOnUiThread(() -> showError("本地服务启动失败", tail));
                        return;
                    }
                    // 全新数据库：自动完成建站（默认管理员 admin / admin123），免去小屏上走向导
                    SetupBootstrap.ensureInstalled();
                }
                runOnUiThread(() -> webView.loadUrl(AppConfig.SERVER_URL));
            } catch (Throwable e) {
                String tail = ServerProcess.tailLog(4000);
                runOnUiThread(() -> showError("启动异常：" + e.getMessage(), tail));
            } finally {
                booting = false;
            }
        }, "boot").start();
    }

    private void showStatus(String message) {
        String html = "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{margin:0;font-family:sans-serif;background:#f5f7fb;color:#1f2937;"
                + "display:flex;align-items:center;justify-content:center;height:100vh;text-align:center}"
                + ".box{padding:24px;max-width:320px}.spin{width:36px;height:36px;margin:0 auto 18px;"
                + "border:4px solid #e5e7eb;border-top-color:#4f46e5;border-radius:50%;"
                + "animation:r 1s linear infinite}@keyframes r{to{transform:rotate(360deg)}}"
                + "p{font-size:15px;line-height:1.6;margin:0}</style></head><body><div class='box'>"
                + "<div class='spin'></div><p>" + Html.escapeHtml(message) + "</p></div></body></html>";
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    private void showError(String title, String logTail) {
        String body = "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{margin:0;padding:18px;font-family:sans-serif;background:#fff7f7;color:#7f1d1d}"
                + "h3{margin:0 0 10px;font-size:16px}pre{white-space:pre-wrap;word-break:break-all;"
                + "background:#0f172a;color:#e2e8f0;padding:10px;border-radius:8px;font-size:11px;"
                + "max-height:60vh;overflow:auto}button{margin-top:14px;padding:10px 18px;border:0;"
                + "border-radius:8px;background:#4f46e5;color:#fff;font-size:14px}</style></head><body>"
                + "<h3>" + Html.escapeHtml(title) + "</h3>"
                + "<pre>" + Html.escapeHtml(logTail == null || logTail.isEmpty() ? "(无日志输出)" : logTail)
                + "</pre><button onclick=\"AndroidHost.retry()\">重试</button></body></html>";
        webView.loadDataWithBaseURL(null, body, "text/html", "utf-8", null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private class Bridge {
        @JavascriptInterface
        public void retry() {
            runOnUiThread(() -> {
                if (!ServerProcess.isHealthUp()) {
                    ServerProcess.stop();
                }
                showStatus("正在重新启动…");
                startBoot();
            });
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                         FileChooserParams params) {
            fileCallback = callback;
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            try {
                startActivityForResult(Intent.createChooser(intent, "选择文件"), REQ_FILE);
                return true;
            } catch (Exception e) {
                fileCallback = null;
                return false;
            }
        }
    }

    private class Download implements DownloadListener {
        @Override
        public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                    String mimetype, long contentLength) {
            try {
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    Toast.makeText(MainActivity.this, "暂不支持该下载方式", Toast.LENGTH_SHORT).show();
                    return;
                }
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) {
                    req.addRequestHeader("Cookie", cookie);
                }
                String name = URLUtil.guessFileName(url, contentDisposition, mimetype);
                req.setDestinationInExternalFilesDir(MainActivity.this,
                        Environment.DIRECTORY_DOWNLOADS, name);
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(req);
                    Toast.makeText(MainActivity.this, "开始下载: " + name, Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, "下载失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
            if (fileCallback != null) {
                fileCallback.onReceiveValue(result);
                fileCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }
}
