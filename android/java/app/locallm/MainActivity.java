package app.locallm;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import android.util.Base64;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 本地模型 App：WebView 跑 DeepSeek 复刻界面，原生侧内置 llama.cpp（llama-server）。
 * 页面通过 window.NativeLM 调用本类管理模型与服务；推理走 http://127.0.0.1:PORT/v1/chat/completions。
 */
public class MainActivity extends Activity {

    static final String TAG = "LocalLM";
    static final String HOST = "appassets.androidplatform.net";
    volatile int port = 18765;
    static final int REQ_PICK = 1001;
    static final int REQ_FILE = 1003;
    ValueCallback<Uri[]> filePathCallback;
    static final int REQ_IMG = 1006; // 曾与 REQ_FILE 同为 1003，导致相册选图被 onShowFileChooser 分支吞掉
    static final int REQ_CAM = 1004;
    static final int REQ_ALL = 1005;
    static final int REQ_MIC = 1002;
    boolean pendingListen = false;
    SpeechRecognizer sr;

    WebView web;
    Handler ui = new Handler(Looper.getMainLooper());
    File modelDir;
    File binDir;
    Process server;
    volatile boolean ready = false;
    volatile String serverModel = "";
    volatile int serverCtx = 0;
    volatile String lastError = "";
    final StringBuilder logBuf = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        File files = getFilesDir();
        binDir = new File(files, "bin");
        if (!binDir.exists()) binDir.mkdirs();
        modelDir = pickModelDir(files);
        if (!modelDir.exists()) modelDir.mkdirs();
        migrateModels(new File(files, "models"));
        killStaleServers();
        consolidateModels();

        web = new WebView(this);
        setContentView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        // 页面全部经 shouldInterceptRequest 从 assets 读取（https://appassets.androidplatform.net），
        // 不需要也不应该开放任意本地文件 / content:// 访问。
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setTextZoom(100);   // 不跟随系统字号放大，界面按设计稿固定
        s.setMediaPlaybackRequiresUserGesture(false);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            // 深色由网页自身的 prefers-color-scheme 处理，关掉 WebView 的强制反色，避免二次变暗
            try { s.setForceDark(WebSettings.FORCE_DARK_OFF); } catch (Throwable ignored) {}
        }

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) { filePathCallback.onReceiveValue(null); filePathCallback = null; }
                filePathCallback = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_FILE);
                    return true;
                } catch (Throwable t) {
                    filePathCallback = null;
                    toast("打不开文件选择器：" + t.getMessage());
                    return false;
                }
            }
        });
        web.setWebViewClient(new WebViewClient() {
            // 3.27：外链（回答里的来源链接、Markdown 链接）交给系统浏览器打开，别把整个 WebView 导航走
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return openExternal(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                return openExternal(req.getUrl() == null ? "" : req.getUrl().toString());
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u != null && HOST.equals(u.getHost())) {
                    String path = u.getPath();
                    if (path == null || path.equals("/")) path = "/index.html";
                    return assetResponse("www" + path);
                }
                return null;
            }
        });

        web.addJavascriptInterface(new Bridge(), "NativeLM");
        web.loadUrl("https://" + HOST + "/index.html");
    }

    /** 站内（虚拟 https 域名）交给 WebView 自己处理；http/https 外链走系统浏览器；其余 scheme 一律拦下 */
    boolean openExternal(String url) {
        try {
            if (url == null) return true;
            Uri u = Uri.parse(url);
            if (u != null && HOST.equals(u.getHost())) return false;
            String scheme = u == null ? "" : String.valueOf(u.getScheme());
            if ("http".equals(scheme) || "https".equals(scheme)) {
                Intent i = new Intent(Intent.ACTION_VIEW, u);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return true;
            }
            if ("about".equals(scheme) || "data".equals(scheme) || "blob".equals(scheme)) return false;
        } catch (Throwable t) {
            toast("无法打开链接：" + t.getMessage());
        }
        return true;
    }

    private WebResourceResponse assetResponse(String path) {
        try {
            InputStream is = getAssets().open(path);
            return new WebResourceResponse(mimeOf(path), "utf-8", is);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8",
                    new ByteArrayInputStream(("404 " + path).getBytes()));
        }
    }

    static String mimeOf(String p) {
        String l = p.toLowerCase();
        if (l.endsWith(".html") || l.endsWith(".htm")) return "text/html";
        if (l.endsWith(".js")) return "application/javascript";
        if (l.endsWith(".css")) return "text/css";
        if (l.endsWith(".svg")) return "image/svg+xml";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        if (l.endsWith(".json")) return "application/json";
        if (l.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }

    /* ---------------- 与页面通信 ---------------- */

    void emit(String json) {
        final String js = "window.__nativeEvent && window.__nativeEvent(" + json + ");";
        ui.post(new Runnable() {
            public void run() {
                try { web.evaluateJavascript(js, null); } catch (Throwable ignored) {}
            }
        });
    }

    void toast(final String t) {
        ui.post(new Runnable() {
            public void run() { Toast.makeText(MainActivity.this, t, Toast.LENGTH_SHORT).show(); }
        });
    }


    /* ---------------- 模型存储：优先放在公共下载目录，卸载/更新都不丢 ---------------- */

    /**
     * 关键：这个目录必须是「与授权状态无关」的固定值。
     * 之前先试公共 Download 目录，探针写失败就落到别的目录 —— 于是「下载时在一个目录、
     * 重启后读到另一个目录」，文件还在、列表却空了，只能重新下载。
     * 现在固定用应用专属外部目录（读不需要任何权限，卸载才删），并把历史目录里的文件收拢过来。
     */
    File pickModelDir(File files) {
        try {
            File ext = getExternalFilesDir("models");
            if (ext != null) { ext.mkdirs(); return ext; }
        } catch (Throwable ignored) {}
        return new File(files, "models");
    }

    /** 所有可能存过模型的位置，列表与查找都扫这些地方 */
    java.util.List<File> modelDirs() {
        java.util.List<File> ds = new java.util.ArrayList<File>();
        ds.add(modelDir);
        try {
            File ext = getExternalFilesDir("models");
            if (ext != null && !ext.equals(modelDir)) ds.add(ext);
        } catch (Throwable ignored) {}
        try {
            File pub = new File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS), "DeepSeekLocal/models");
            if (pub.exists() && pub.canRead() && !ds.contains(pub)) ds.add(pub);
        } catch (Throwable ignored) {}
        File inner = new File(getFilesDir(), "models");
        if (!inner.equals(modelDir) && !ds.contains(inner)) ds.add(inner);
        return ds;
    }

    /** 在老目录里找到同名模型就搬到当前目录，找不到返回 null */
    File findModel(String name) {
        File f = new File(modelDir, name);
        if (f.exists()) return f;
        for (File d : modelDirs()) {
            File g = new File(d, name);
            if (g.exists() && g.isFile()) {
                try {
                    File dst = new File(modelDir, name);
                    java.io.FileInputStream in = new java.io.FileInputStream(g);
                    java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                    byte[] b = new byte[1 << 16];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    out.close(); in.close();
                    if (dst.length() == g.length()) { g.delete(); return dst; }
                    return dst;
                } catch (Throwable t) { return g; }
            }
        }
        return null;
    }

    /** 启动时把散落在各目录的 .gguf/.part 收拢到主目录 */
    void consolidateModels() {
        for (File d : modelDirs()) {
            if (d.equals(modelDir)) continue;
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                String nm = f.getName().toLowerCase();
                if (!nm.endsWith(".gguf") && !nm.endsWith(".part")) continue;
                File dst = new File(modelDir, f.getName());
                if (dst.exists() && dst.length() == f.length()) { f.delete(); continue; }
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                    byte[] b = new byte[1 << 16];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    out.close(); in.close();
                    if (dst.length() == f.length()) f.delete();
                } catch (Throwable ignored) {}
            }
        }
    }

    void migrateModels(File oldDir) {
        try {
            File[] fs = oldDir.listFiles();
            if (fs == null || oldDir.equals(modelDir)) return;
            for (File f : fs) {
                if (!f.getName().toLowerCase().endsWith(".gguf")) continue;
                File dst = new File(modelDir, f.getName());
                if (dst.exists() && dst.length() == f.length()) { f.delete(); continue; }
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                byte[] b = new byte[1 << 16];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                out.close(); in.close();
                if (dst.length() == f.length()) f.delete();
            }
        } catch (Throwable ignored) {}
    }

    File[] listModels() {
        File[] a = modelDir.listFiles();
        return a == null ? new File[0] : a;
    }

    String modelsJson() {
        JSONArray arr = new JSONArray();
        java.util.List<File> all = new java.util.ArrayList<File>();
        for (File d : modelDirs()) {
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                if (!f.getName().toLowerCase().endsWith(".gguf")) continue;
                boolean dup = false;
                for (File x : all) if (x.getName().equals(f.getName())) { dup = true; break; }
                if (!dup) all.add(f);
            }
        }
        File[] fs = all.toArray(new File[0]);
        if (fs != null) {
            Arrays.sort(fs);
            for (File f : fs) {
                if (!f.getName().toLowerCase().endsWith(".gguf")) continue;
                JSONObject o = new JSONObject();
                try {
                    o.put("file", f.getName());
                    o.put("size", f.length());
                    o.put("mtime", f.lastModified());
                    o.put("valid", ggufOk(f));
                    o.put("path", f.getAbsolutePath());
                } catch (Exception ignored) {}
                arr.put(o);
            }
        }
        return arr.toString();
    }

    /** 校验 GGUF 头：魔数 GGUF + 文件头 24 字节可读（截断文件会在这里暴露） */
    static boolean ggufOk(File f) {
        if (f == null || !f.isFile() || f.length() < 64) return false;
        try {
            java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r");
            byte[] b = new byte[4];
            r.readFully(b);
            r.close();
            return b[0] == 'G' && b[1] == 'G' && b[2] == 'U' && b[3] == 'F';
        } catch (Throwable t) { return false; }
    }

    /** App 被杀后 llama-server 子进程会变成孤儿继续占内存，重启必须先清掉 */
    void killStaleServers() {
        try {
            File[] ps = new File("/proc").listFiles();
            if (ps == null) return;
            for (File p : ps) {
                if (!p.isDirectory() || p.getName().charAt(0) < '0' || p.getName().charAt(0) > '9') continue;
                int pid;
                try { pid = Integer.parseInt(p.getName()); } catch (Throwable t) { continue; }
                if (pid == android.os.Process.myPid()) continue;
                String cmd = readProc(new File(p, "cmdline"));
                if (cmd == null) continue;
                if (cmd.contains(binDir.getAbsolutePath()) || cmd.contains("llama-server")
                        || cmd.contains(binDir + "/llama-server")) {
                    try { android.os.Process.killProcess(pid); } catch (Throwable ignored) {}
                    Log.i(TAG, "killed stale " + pid + " " + cmd);
                }
            }
        } catch (Throwable ignored) {}
    }

    static String readProc(File f) {
        try {
            if (!f.exists()) return null;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[512];
            int n = in.read(b);
            in.close();
            if (n <= 0) return null;
            return new String(b, 0, n).trim();
        } catch (Throwable t) { return null; }
    }

    String statusJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("port", port);
            o.put("running", server != null && server.isAlive());
            o.put("ready", ready);
            o.put("model", serverModel);
            o.put("ctx", serverCtx);
            o.put("error", lastError);
            o.put("models", new JSONArray(modelsJson()));
            o.put("cpu", Runtime.getRuntime().availableProcessors());
            Runtime rt = Runtime.getRuntime();
            o.put("heapMb", rt.maxMemory() / (1024 * 1024));
        } catch (Exception ignored) {}
        return o.toString();
    }

    /* 朗读用的 TTS，懒加载 */
    private TextToSpeech tts;

    /* ---------------- 语音输入（系统 RecognitionService） ---------------- */
    String firstResult(Bundle b) {
        if (b == null) return "";
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return (list != null && !list.isEmpty() && list.get(0) != null) ? list.get(0) : "";
    }

    String asrErrorText(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_AUDIO: return "录音出错";
            case SpeechRecognizer.ERROR_CLIENT: return "识别被中断";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "没有麦克风权限";
            case SpeechRecognizer.ERROR_NETWORK: return "网络不可用";
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "网络超时";
            case SpeechRecognizer.ERROR_NO_MATCH: return "没听清，再说一次";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "识别服务忙";
            case SpeechRecognizer.ERROR_SERVER: return "识别服务出错";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "没检测到说话";
            default: return "识别失败(" + code + ")";
        }
    }

    void ensureRecognizer() {
        if (sr != null) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            emit("{\"type\":\"asr\",\"state\":\"error\",\"error\":\"本机没有可用的语音识别服务\"}");
            return;
        }
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) {
                emit("{\"type\":\"asr\",\"state\":\"start\"}");
            }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {
                emit("{\"type\":\"asr\",\"state\":\"end\"}");
            }
            public void onError(int code) {
                emit("{\"type\":\"asr\",\"state\":\"error\",\"error\":" + JSONObject.quote(asrErrorText(code)) + "}");
            }
            public void onResults(Bundle r) {
                emit("{\"type\":\"asr\",\"state\":\"final\",\"text\":" + JSONObject.quote(firstResult(r)) + "}");
            }
            public void onPartialResults(Bundle r) {
                String t = firstResult(r);
                if (t.length() > 0) emit("{\"type\":\"asr\",\"state\":\"partial\",\"text\":" + JSONObject.quote(t) + "}");
            }
            public void onEvent(int t, Bundle p) {}
        });
    }

    void startListen() {
        ensureRecognizer();
        if (sr == null) return;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try { sr.startListening(i); }
        catch (Throwable t) { emit("{\"type\":\"asr\",\"state\":\"error\",\"error\":\"启动识别失败\"}"); }
    }

    public class Bridge {
        @JavascriptInterface
        public String status() { return statusJson(); }

        @JavascriptInterface
        public String models() { return modelsJson(); }

        @JavascriptInterface
        public String appVer() {
            try {
                android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                return pi.versionName + " (" + pi.versionCode + ")";
            } catch (Throwable t) { return ""; }
        }

        // 通用 GET（联网搜索用，绕开 WebView 跨域）
        @JavascriptInterface
        public void httpGet(final String id, final String url, final String headersJson) {
            new Thread(new Runnable() {
                public void run() {
                    int status = 0;
                    String resp = "";
                    HttpURLConnection conn = null;
                    try {
                        java.net.URL u = new java.net.URL(url);
                        conn = (HttpURLConnection) u.openConnection();
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(25000);
                        conn.setRequestMethod("GET");
                        conn.setInstanceFollowRedirects(true);
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36");
                        if (headersJson != null && headersJson.length() > 2) {
                            org.json.JSONObject h = new org.json.JSONObject(headersJson);
                            java.util.Iterator<String> it = h.keys();
                            while (it.hasNext()) { String k = it.next(); conn.setRequestProperty(k, h.optString(k)); }
                        }
                        status = conn.getResponseCode();
                        java.io.InputStream is = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
                        resp = readAll(is);
                    } catch (Throwable t) {
                        status = -1;
                        resp = String.valueOf(t.getMessage());
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                    final int st = status;
                    final String rs = resp;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            try {
                                String js = "window.__dsHttp && window.__dsHttp(" + org.json.JSONObject.quote(id) + "," + st + "," + org.json.JSONObject.quote(rs) + ")";
                                web.evaluateJavascript(js, null);
                            } catch (Throwable t) {}
                        }
                    });
                }
            }).start();
        }

        // 3.29：字节级取网页 + 按 Content-Type / <meta charset> 嗅探字符集解码（GBK / GB18030 / Big5 中文页不再乱码）
        // 回调与 httpGet 相同：window.__dsHttp(id, status, text)
        @JavascriptInterface
        public void httpGetEx(final String id, final String url, final String headersJson) {
            new Thread(new Runnable() {
                public void run() {
                    int status = 0;
                    String resp = "";
                    HttpURLConnection conn = null;
                    try {
                        java.net.URL u = new java.net.URL(url);
                        conn = (HttpURLConnection) u.openConnection();
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(25000);
                        conn.setRequestMethod("GET");
                        conn.setInstanceFollowRedirects(true);
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36");
                        conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain;q=0.8,*/*;q=0.6");
                        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
                        if (headersJson != null && headersJson.length() > 2) {
                            org.json.JSONObject h = new org.json.JSONObject(headersJson);
                            java.util.Iterator<String> it = h.keys();
                            while (it.hasNext()) { String k = it.next(); conn.setRequestProperty(k, h.optString(k)); }
                        }
                        status = conn.getResponseCode();
                        java.io.InputStream is = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
                        byte[] raw = readBytes(is);
                        String ct = "";
                        try { ct = conn.getContentType(); } catch (Throwable ignored) {}
                        resp = decodeSmart(raw, ct);
                    } catch (Throwable t) {
                        status = -1;
                        resp = String.valueOf(t.getMessage());
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                    final int st = status;
                    final String rs = resp;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            try {
                                String js = "window.__dsHttp && window.__dsHttp(" + org.json.JSONObject.quote(id) + "," + st + "," + org.json.JSONObject.quote(rs) + ")";
                                web.evaluateJavascript(js, null);
                            } catch (Throwable t) {}
                        }
                    });
                }
            }).start();
        }

        // 3.29：语音通话期间保持屏幕常亮
        @JavascriptInterface
        public void keepScreenOn(final boolean on) {
            ui.post(new Runnable() {
                public void run() {
                    try {
                        if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } catch (Throwable ignored) {}
                }
            });
        }

        private byte[] readBytes(java.io.InputStream is) throws java.io.IOException {
            if (is == null) return new byte[0];
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            return bos.toByteArray();
        }

        // 字符集判定：BOM > HTTP Content-Type 的 charset > 前 4KB 的 <meta charset> / content="...charset=..." > 严格 UTF-8 校验
        private String decodeSmart(byte[] raw, String contentType) {
            if (raw == null || raw.length == 0) return "";
            if (raw.length >= 3 && (raw[0] & 0xff) == 0xEF && (raw[1] & 0xff) == 0xBB && (raw[2] & 0xff) == 0xBF) {
                try { return new String(raw, 3, raw.length - 3, "UTF-8"); } catch (Throwable ignored) {}
            }
            String cs = null;
            if (contentType != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("charset\\s*=\\s*[\"']?([\\w\\-]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(contentType);
                if (m.find()) cs = m.group(1);
            }
            if (cs == null) {
                int lim = Math.min(raw.length, 4096);
                StringBuilder sb = new StringBuilder(lim);
                for (int i = 0; i < lim; i++) {
                    int b = raw[i] & 0xff;
                    sb.append((b >= 32 && b < 127) || b == 10 || b == 13 || b == 9 ? (char) b : ' ');
                }
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("charset\\s*=\\s*[\"']?([\\w\\-]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(sb);
                if (m.find()) cs = m.group(1);
            }
            if (cs != null) {
                cs = cs.toLowerCase(java.util.Locale.US);
                if (cs.equals("gb2312") || cs.equals("gbk") || cs.equals("x-gbk") || cs.equals("gb_2312-80") || cs.equals("gb_2312")) cs = "GB18030";
                else if (cs.equals("big5") || cs.equals("big5-hkscs")) cs = "Big5";
                try { return new String(raw, java.nio.charset.Charset.forName(cs)); } catch (Throwable ignored) {}
            }
            try {   // 没声明：能严格按 UTF-8 解开就用 UTF-8（含非法字节会抛异常）
                return java.nio.charset.Charset.forName("UTF-8").newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(raw)).toString();
            } catch (Throwable ignored) {
                try { return new String(raw, java.nio.charset.Charset.forName("GB18030")); }
                catch (Throwable ignored2) { return new String(raw, java.nio.charset.Charset.forName("UTF-8")); }
            }
        }

        @JavascriptInterface
        public String log() {
            synchronized (logBuf) { return logBuf.toString(); }
        }

        @JavascriptInterface
        public void start(String file, int ctx, int threads) {
            startServer(file, ctx, threads, "");
        }

        @JavascriptInterface
        public void startEx(String file, int ctx, int threads, String mmproj) {
            startServer(file, ctx, threads, mmproj == null ? "" : mmproj);
        }

        /* 一次性申请全部运行时权限（麦克风 / 相机 / 存储） */
        @JavascriptInterface
        public void askPermissions() {
            ui.post(new Runnable() {
                public void run() {
                    java.util.List<String> want = new java.util.ArrayList<>();
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                        want.add(Manifest.permission.RECORD_AUDIO);
                    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                        want.add(Manifest.permission.CAMERA);
                    if (Build.VERSION.SDK_INT < 33
                            && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                        want.add(Manifest.permission.READ_EXTERNAL_STORAGE);
                    if (want.isEmpty()) return;
                    requestPermissions(want.toArray(new String[0]), REQ_ALL);
                }
            });
        }

        @JavascriptInterface
        public boolean hasPermission(String name) {
            return checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED;
        }

        /* 拍照：写入 cacheDir/images，再交给页面按同一套流程压缩 */
        @JavascriptInterface
        public void capturePhoto() {
            ui.post(new Runnable() {
                public void run() {
                    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        pendingCapture = true;
                        requestPermissions(new String[]{ Manifest.permission.CAMERA }, REQ_ALL);
                        return;
                    }
                    openCamera();
                }
            });
        }

        /* 相册选图：读入 → 缩到长边 1024 → JPEG 82% → base64 交给页面 */
        @JavascriptInterface
        public void pickImage() {
            ui.post(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/*");
                    try { startActivityForResult(i, REQ_IMG); }
                    catch (Throwable t) { toast("无法打开相册：" + t.getMessage()); }
                }
            });
        }

        @JavascriptInterface
        public void stop() { stopServer(); }

        @JavascriptInterface
        public void download(String repo, String file) {
            downloadModel(repo, file);
        }

        /* 3.30：本机总内存（MB）。页面用它判断模型所需内存是否装得下（例如 MiniCPM-o 5.5 要 24 GB） */
        @JavascriptInterface
        public long ramMb() {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(android.content.Context.ACTIVITY_SERVICE);
                if (am != null) {
                    android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    if (mi.totalMem > 0) return mi.totalMem / 1048576L;
                }
            } catch (Throwable ignored) {}
            try {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"));
                String l = r.readLine();
                r.close();
                if (l != null) {
                    String num = l.replaceAll("[^0-9]", "");
                    if (num.length() > 0) return Long.parseLong(num) / 1024L;
                }
            } catch (Throwable ignored) {}
            return 0;
        }

        @JavascriptInterface
        public void pick() {
            ui.post(new Runnable() {
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    try {
                        startActivityForResult(i, REQ_PICK);
                    } catch (Throwable t) {
                        toast("无法打开文件选择器：" + t.getMessage());
                    }
                }
            });
        }

        @JavascriptInterface
        public void copy(final String text) {
            ui.post(new Runnable() {
                public void run() {
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("DeepSeek", text));
                        toast("已复制");
                    } catch (Throwable t) { toast("复制失败"); }
                }
            });
        }

        @JavascriptInterface
        public void share(final String text) {
            ui.post(new Runnable() {
                public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType("text/plain");
                        i.putExtra(Intent.EXTRA_TEXT, text);
                        startActivity(Intent.createChooser(i, "分享回答"));
                    } catch (Throwable t) { toast("无法分享：" + t.getMessage()); }
                }
            });
        }

        @JavascriptInterface
        public void speak(final String text) { speakWith(text); }

        // ===== 通用 HTTP（API / 嵌入请求，绕开 WebView 的跨域限制） =====
        @JavascriptInterface
        public void postJson(final String id, final String url, final String headersJson, final String body) {
            new Thread(new Runnable() {
                public void run() {
                    int status = 0;
                    String resp = "";
                    HttpURLConnection conn = null;
                    try {
                        java.net.URL u = new java.net.URL(url);
                        conn = (HttpURLConnection) u.openConnection();
                        conn.setConnectTimeout(20000);
                        conn.setReadTimeout(120000);
                        conn.setRequestMethod("POST");
                        conn.setRequestProperty("Content-Type", "application/json");
                        if (headersJson != null && headersJson.length() > 2) {
                            org.json.JSONObject h = new org.json.JSONObject(headersJson);
                            java.util.Iterator<String> it = h.keys();
                            while (it.hasNext()) { String k = it.next(); conn.setRequestProperty(k, h.optString(k)); }
                        }
                        conn.setDoOutput(true);
                        byte[] out = body == null ? new byte[0] : body.getBytes("UTF-8");
                        conn.getOutputStream().write(out);
                        status = conn.getResponseCode();
                        java.io.InputStream is = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
                        resp = readAll(is);
                    } catch (Throwable t) {
                        status = -1;
                        resp = String.valueOf(t.getMessage());
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                    final int st = status;
                    final String rs = resp;
                    runOnUiThread(new Runnable() {
                        public void run() {
                            try {
                                String js = "window.__dsHttp && window.__dsHttp(" + org.json.JSONObject.quote(id) + "," + st + "," + org.json.JSONObject.quote(rs) + ")";
                                web.evaluateJavascript(js, null);
                            } catch (Throwable t) {}
                        }
                    });
                }
            }).start();
        }

        private String readAll(java.io.InputStream is) throws java.io.IOException {
            if (is == null) return "";
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
            return new String(bos.toByteArray(), "UTF-8");
        }

        @JavascriptInterface
        public void stopSpeak() {
            if (tts != null) tts.stop();
        }

        // ===== 朗读：系统音色枚举与音色/语速/音调 =====
        private String ttsVoice = null;
        private float ttsPitch = 1f, ttsRate = 1f;
        private volatile String ttsVoicesJson = null;

        private void ensureTts(final Runnable after) {
            if (tts != null) {
                if (after != null) { applyTtsPrefs(); after.run(); }
                return;
            }
            try {
                tts = new TextToSpeech(MainActivity.this, new TextToSpeech.OnInitListener() {
                    public void onInit(int status) {
                        if (status == TextToSpeech.SUCCESS && tts != null) {
                            try { tts.setLanguage(Locale.CHINA); } catch (Throwable t) {}
                            try {
                                tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                                    public void onStart(String id) { emit("{\"type\":\"ttsplay\",\"state\":\"start\",\"src\":\"sys\"}"); }
                                    public void onDone(String id) { emit("{\"type\":\"ttsplay\",\"state\":\"done\",\"src\":\"sys\"}"); }
                                    public void onStop(String id, boolean interrupted) {}
                                    public void onError(String id) { emit("{\"type\":\"ttsplay\",\"state\":\"error\",\"src\":\"sys\"}"); }
                                });
                            } catch (Throwable ignored) {}
                            refreshVoices();
                            applyTtsPrefs();
                            if (after != null) after.run();
                        } else {
                            tts = null;
                            toast("设备没有可用的朗读引擎");
                        }
                    }
                });
            } catch (Throwable t) { toast("朗读不可用：" + t.getMessage()); }
        }

        private void refreshVoices() {
            if (tts == null) { ttsVoicesJson = "[]"; return; }
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            try {
                for (Voice v : tts.getVoices()) {
                    Locale l = v.getLocale();
                    if (l == null) continue;
                    String lang = l.getLanguage();
                    if (!"zh".equals(lang) && !"en".equals(lang)) continue;
                    String disp = l.getDisplayName() == null ? lang : l.getDisplayName();
                    if (!first) sb.append(',');
                    first = false;
                    sb.append("{\"name\":\"").append(esc(v.getName()))
                      .append("\",\"label\":\"").append(esc(disp))
                      .append("\",\"lang\":\"").append(esc(lang))
                      .append("\",\"quality\":").append(v.getQuality()).append('}');
                }
            } catch (Throwable t) {}
            sb.append(']');
            ttsVoicesJson = sb.toString();
        }

        private String esc(String s) {
            if (s == null) return "";
            return s.replace("\\", "\\\\").replace("\"", "\\\"");
        }

        private void applyTtsPrefs() {
            if (tts == null) return;
            try { tts.setPitch(ttsPitch); tts.setSpeechRate(ttsRate); } catch (Throwable t) {}
            if (ttsVoice != null) {
                try {
                    for (Voice v : tts.getVoices()) {
                        if (v.getName().equals(ttsVoice)) { tts.setVoice(v); break; }
                    }
                } catch (Throwable t) {}
            }
        }

        @JavascriptInterface
        public String ttsVoices() {
            if (ttsVoicesJson == null) {
                ui.post(new Runnable() { public void run() { ensureTts(null); } });
                return "";
            }
            return ttsVoicesJson;
        }

        @JavascriptInterface
        public void setTtsPrefs(final String voice, final float pitch, final float rate) {
            ttsVoice = (voice == null || voice.length() == 0 || "default".equals(voice)) ? null : voice;
            ttsPitch = pitch <= 0f ? 1f : pitch;
            ttsRate = rate <= 0f ? 1f : rate;
            ui.post(new Runnable() { public void run() {
                if (tts == null) ensureTts(null); else applyTtsPrefs();
            }});
        }

        @JavascriptInterface
        public void speakWith(final String text) {
            ui.post(new Runnable() {
                public void run() {
                    try {
                        ensureTts(new Runnable() { public void run() {
                            try {
                                tts.setLanguage(Locale.CHINA);
                                applyTtsPrefs();
                                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ds");
                            } catch (Throwable t) { toast("朗读不可用：" + t.getMessage()); }
                        }});
                    } catch (Throwable t) { toast("朗读不可用：" + t.getMessage()); }
                }
            });
        }

        @JavascriptInterface
        public void listen() {
            ui.post(new Runnable() {
                public void run() {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        pendingListen = true;
                        requestPermissions(new String[]{ Manifest.permission.RECORD_AUDIO }, REQ_MIC);
                        return;
                    }
                    startListen();
                }
            });
        }

        @JavascriptInterface
        public void stopListen() {
            ui.post(new Runnable() {
                public void run() {
                    if (sr != null) { try { sr.stopListening(); } catch (Throwable ignored) {} }
                }
            });
        }

        @JavascriptInterface
        public boolean remove(String file) {
            File f = findModel(file);
            if (ServerModelIs(file)) stopServer();
            try { File part = new File(modelDir, file + ".part"); if (part.exists()) part.delete(); } catch (Throwable ignored) {}
            return f.exists() && f.delete();
        }
        boolean ServerModelIs(String f) { return serverModel.equals(f); }
        // ---- 桥接补全：TTS / 嵌入 / 导出（原先误写在 MainActivity 里，未暴露给 JS）----
        // ttsInit 异步化：首次要解包 30MB 模型并加载 onnx，若在 JS 桥线程里同步等待会卡住界面。
        // 现在立即返回 loading，后台线程加载完成后用事件 {"type":"tts","diag":"..."} 通知页面。
        private volatile boolean ttsIniting = false;
        private final Object ttsLock = new Object();

        @JavascriptInterface
        public String ttsInit() {
            if (TtsEngine.isReady()) return TtsEngine.diag();
            synchronized (ttsLock) {
                if (!ttsIniting) {
                    ttsIniting = true;
                    new Thread(new Runnable() {
                        public void run() {
                            String r;
                            try { r = TtsEngine.init(MainActivity.this); }
                            catch (Throwable t) {
                                r = "{\"state\":\"error\",\"step\":\"init\",\"msg\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}";
                            }
                            ttsIniting = false;
                            emit("{\"type\":\"tts\",\"diag\":" + JSONObject.quote(r) + "}");
                        }
                    }, "tts-init").start();
                }
            }
            return "{\"state\":\"loading\",\"step\":\"start\",\"msg\":\"模型在后台加载…\",\"speakers\":174}";
        }

        /** 导出文本到「下载/DeepSeekLocal/」，成功后发 {"type":"save",...} 事件 */
        @JavascriptInterface
        public void saveText(final String name, final String text) {
            new Thread(new Runnable() {
                public void run() {
                    saveTextFile(name, text);
                }
            }, "save-text").start();
        }

        @JavascriptInterface
        public String ttsSpeak(String text, int sid, float speed) { return TtsEngine.speak(MainActivity.this, text, sid, speed); }

        private volatile int ttsGen = 0;

        /** 异步合成并播放（后台线程），自然播完后 emit {"type":"ttsplay","state":"done","src":"local"}；被 ttsStop 打断则不 emit done */
        @JavascriptInterface
        public String ttsSpeakAsync(final String text, final int sid, final float speed) {
            final int gen = ++ttsGen;
            new Thread(new Runnable() {
                public void run() {
                    String d = TtsEngine.speak(MainActivity.this, text, sid, speed);
                    int dur = 0;
                    try {
                        int k = d.indexOf(" / ");
                        if (k > 0) {
                            int e = d.indexOf("ms 音频", k);
                            if (e > k) dur = Integer.parseInt(d.substring(k + 3, e).trim());
                        }
                    } catch (Throwable ignored) {}
                    long end = System.currentTimeMillis() + (dur > 0 ? dur + 300L : 120000L);
                    while (gen == ttsGen && System.currentTimeMillis() < end && TtsEngine.isPlaying()) {
                        try { Thread.sleep(50); } catch (Throwable ignored) {}
                    }
                    if (gen == ttsGen) {
                        emit("{\"type\":\"ttsplay\",\"state\":\"done\",\"src\":\"local\",\"gen\":" + gen + ",\"diag\":" + JSONObject.quote(d) + "}");
                    }
                }
            }, "tts-speak").start();
            return TtsEngine.diag();
        }

        @JavascriptInterface
        public String ttsDiag() { return TtsEngine.diag(); }

        @JavascriptInterface
        public void ttsStop() { ttsGen++; TtsEngine.stopPlay(); }

        @JavascriptInterface
        public String ttsCloneInit() { return TtsEngine.initClone(MainActivity.this); }

        @JavascriptInterface
        public String ttsCloneSpeak(String text, String ref, String refText, int steps) { return TtsEngine.cloneSpeak(MainActivity.this, text, ref, refText, steps); }

        @JavascriptInterface
        public String ttsCloneDiag() { return TtsEngine.zDiag(); }

        @JavascriptInterface
        public String ttsSaveRef(String base64) {
            try { return TtsEngine.saveRef(MainActivity.this, android.util.Base64.decode(base64, android.util.Base64.DEFAULT)); }
            catch (Throwable t) { return ""; }
        }

        @JavascriptInterface
        public void startEmbed(String file, int ctx) { MainActivity.this.startEmbed(file, ctx); }

        @JavascriptInterface
        public void stopEmbed() { MainActivity.this.stopEmbed(); }

        @JavascriptInterface
        public int embedPort() { return MainActivity.this.embedPort(); }

    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_MIC) {
            boolean ok = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
            if (ok && pendingListen) startListen();
            else if (!ok) emit("{\"type\":\"asr\",\"state\":\"error\",\"error\":\"没有麦克风权限\"}");
            pendingListen = false;
        }
        if (req == REQ_ALL) {
            if (pendingCapture && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera();
            else if (pendingCapture) emit("{\"type\":\"image\",\"ok\":false,\"error\":\"没有相机权限\"}");
            pendingCapture = false;
            if (pendingListen && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startListen();
            pendingListen = false;
        }
    }

    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE) {
            if (filePathCallback != null) {
                Uri u = (res == RESULT_OK && data != null) ? data.getData() : null;
                filePathCallback.onReceiveValue(u == null ? null : new Uri[]{ u });
                filePathCallback = null;
            }
            return;
        }
        if (req == REQ_CAM) {
            if (currentShot == null || !currentShot.exists() || currentShot.length() == 0) {
                if (res != RESULT_OK) return;
                emit("{\"type\":\"image\",\"ok\":false,\"error\":\"没有拿到照片\"}");
                return;
            }
            final Uri shotUri = FileProviderLite.uriFor(currentShot.getName());
            new Thread(new Runnable() {
                public void run() {
                    try { importImage(shotUri); }
                    catch (Throwable t) {
                        emit("{\"type\":\"image\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}");
                    }
                }
            }).start();
            return;
        }
        if (req == REQ_IMG) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            final Uri imgUri = data.getData();
            new Thread(new Runnable() {
                public void run() {
                    try { importImage(imgUri); }
                    catch (Throwable t) {
                        emit("{\"type\":\"image\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}");
                    }
                }
            }).start();
            return;
        }
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final String mime = String.valueOf(getContentResolver().getType(uri));
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (mime.startsWith("image/")) { importImage(uri); return; }
                    String display = null;
                    try {
                        android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
                        if (c != null) {
                            int di = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                            if (di >= 0 && c.moveToFirst()) display = c.getString(di);
                            c.close();
                        }
                    } catch (Throwable ignored) {}
                    String low = display == null ? "" : display.toLowerCase();
                    boolean isText = mime.startsWith("text/")
                            || low.endsWith(".txt") || low.endsWith(".md") || low.endsWith(".markdown")
                            || low.endsWith(".csv") || low.endsWith(".json") || low.endsWith(".log");
                    if (isText) { importText(uri, display); return; }
                    if (mime.startsWith("audio/") || mime.startsWith("video/")) {
                        emit("{\"type\":\"filetext\",\"ok\":false,\"error\":" + JSONObject.quote("只能选图片、文本文件或 .gguf 模型文件") + "}");
                        return;
                    }
                    importUri(uri);
                } catch (Exception e) {
                    emit("{\"type\":\"import\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
                }
            }
        }).start();
    }

    boolean pendingCapture = false;

    private void openCamera() {
        try {
            File dir = new File(getCacheDir(), "images");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "shot_" + System.currentTimeMillis() + ".jpg");
            currentShot = out;
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, FileProviderLite.uriFor(out.getName()));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(i, REQ_CAM);
        } catch (Throwable t) {
            emit("{\"type\":\"image\",\"ok\":false,\"error\":" + JSONObject.quote("打不开相机：" + t.getMessage()) + "}");
        }
    }

    File currentShot = null;

    void importImage(Uri uri) throws IOException {
        InputStream in = getContentResolver().openInputStream(uri);
        BitmapFactory.Options probe = new BitmapFactory.Options();
        probe.inJustDecodeBounds = true;
        BitmapFactory.decodeStream(in, null, probe);
        if (in != null) try { in.close(); } catch (Exception ignored) {}
        int w = probe.outWidth, h = probe.outHeight;
        if (w <= 0 || h <= 0) { emit("{\"type\":\"image\",\"ok\":false,\"error\":\"读不到这张图\"}"); return; }
        int sample = 1;
        while (Math.max(w, h) / sample > 1024) sample *= 2;

        InputStream in2 = getContentResolver().openInputStream(uri);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bmp = BitmapFactory.decodeStream(in2, null, opts);
        if (in2 != null) try { in2.close(); } catch (Exception ignored) {}
        if (bmp == null) { emit("{\"type\":\"image\",\"ok\":false,\"error\":\"解码失败\"}"); return; }

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, bos);
        String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
        String data = "data:image/jpeg;base64," + b64;
        emit("{\"type\":\"image\",\"ok\":true,\"w\":" + bmp.getWidth() + ",\"h\":" + bmp.getHeight()
             + ",\"bytes\":" + bos.size() + ",\"data\":" + JSONObject.quote(data) + "}");
    }

    void importText(Uri uri, String display) {
        try {
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null) { emit("{\"type\":\"filetext\",\"ok\":false,\"error\":\"无法读取所选文件\"}"); return; }
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            final int LIMIT = 256 * 1024;
            while ((n = is.read(buf)) > 0) {
                int keep = Math.min(n, LIMIT - total);
                if (keep > 0) { bos.write(buf, 0, keep); total += keep; }
                if (total >= LIMIT) break;
            }
            is.close();
            String text = new String(bos.toByteArray(), "UTF-8");
            String name = display == null ? "附件.txt" : display;
            emit("{\"type\":\"filetext\",\"ok\":true,\"name\":" + JSONObject.quote(name)
                    + ",\"text\":" + JSONObject.quote(text) + ",\"truncated\":" + (total >= LIMIT) + "}");
        } catch (Throwable t) {
            emit("{\"type\":\"filetext\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}");
        }
    }

    void importUri(Uri uri) throws IOException {
        String name = "imported-" + System.currentTimeMillis() + ".gguf";
        String display = null;
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.moveToFirst()) display = c.getString(idx);
                c.close();
            }
        } catch (Throwable ignored) {}
        if (display != null && display.toLowerCase().endsWith(".gguf")) {
            name = display.replaceAll("[/\\\\]", "_");
        }
        File out = new File(modelDir, name);
        InputStream is = getContentResolver().openInputStream(uri);
        if (is == null) throw new IOException("无法读取所选文件");
        // 空间预检：知道所选文件大小时，先确认剩余空间够放「文件 + 48MB 余量」
        long want = -1;
        try {
            android.database.Cursor c = getContentResolver().query(uri, new String[]{ android.provider.OpenableColumns.SIZE }, null, null, null);
            if (c != null) { if (c.moveToFirst()) want = c.getLong(0); c.close(); }
        } catch (Throwable ignored) {}
        long avail0 = freeBytes(modelDir);
        if (want > 0 && avail0 >= 0 && avail0 < want + 48L * 1024 * 1024) {
            throw new IOException("存储空间不足：需要 " + fmtMb(want + 48L * 1024 * 1024) + "，剩余 " + fmtMb(avail0));
        }
        File tmp = new File(modelDir, name + ".part");
        OutputStream os = new FileOutputStream(tmp);
        byte[] buf = new byte[256 * 1024];
        long total = want;
        int n;
        long done = 0;
        long last = 0;
        while ((n = is.read(buf)) > 0) {
            os.write(buf, 0, n);
            done += n;
            if (done - last > 8L * 1024 * 1024) {
                last = done;
                emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(name) + ",\"bytes\":" + done + ",\"total\":" + total + ",\"pct\":" + (total > 0 ? (int)(done * 100 / total) : -1) + "}");
            }
        }
        os.flush();
        os.close();
        is.close();
        if (out.exists()) out.delete();
        if (!tmp.renameTo(out)) throw new IOException("无法保存文件");
        if (out.length() != done) throw new IOException("保存不完整：" + out.length() + "/" + done);
        if (!ggufOk(out)) { out.delete(); throw new IOException("不是有效的 GGUF 文件"); }
        emit("{\"type\":\"models\"}");
        emit("{\"type\":\"import\",\"ok\":true,\"file\":" + JSONObject.quote(name) + "}");
    }

    /* ---------------- 模型下载：断点续传 + 空间预检 ---------------- */

    static long freeBytes(File dir) {
        try { return new android.os.StatFs(dir.getAbsolutePath()).getAvailableBytes(); } catch (Throwable t) { return -1; }
    }

    static String fmtMb(long b) {
        if (b >= 1073741824L) return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
        return Math.max(1, Math.round(b / 1048576.0)) + " MB";
    }

    /** 解析 Content-Range: bytes 100-999/1000 里的总长度，解析失败返回 -1 */
    static long parseCrTotal(String cr) {
        if (cr == null) return -1;
        int i = cr.lastIndexOf('/');
        if (i < 0) return -1;
        try { return Long.parseLong(cr.substring(i + 1).trim()); } catch (Throwable t) { return -1; }
    }

    /**
     * 下载模型：
     *  - .part 不再一出错就删：有进度时带 Range 续传（206 追加；服务器忽略 Range 返回 200 时从头写）
     *  - 每个来源最多 3 次尝试，期间保留进度；切换来源也继续用同一个 .part
     *  - 拿到总大小后先检查剩余空间，不够直接报错，不白下
     *  - 完成后校验长度 + GGUF 魔数
     */
    void downloadModel(final String repo, final String remotePath) {
        final String file = new File(remotePath).getName();   // 3.30：远程可带子目录（如 vision/MiniCPM-o-5_5-vision-F16.gguf），本机一律平铺存文件名
        new Thread(new Runnable() {
            public void run() {
                String[] hosts = {"https://hf-mirror.com", "https://huggingface.co"};
                File tmp = new File(modelDir, file + ".part");
                File out = new File(modelDir, file);
                String remote = remotePath;
                String lastErr = "";
                long total = -1;
                long avail0 = freeBytes(modelDir);
                if (avail0 >= 0 && avail0 < 32L * 1024 * 1024) {
                    emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                            + ",\"error\":" + JSONObject.quote("存储空间不足：剩余 " + fmtMb(avail0) + "，至少要留 32 MB 余量") + "}");
                    return;
                }
                for (String host : hosts) {
                    for (int attempt = 0; attempt < 3; attempt++) {
                        HttpURLConnection c = null;
                        try {
                            long have = tmp.exists() ? tmp.length() : 0;
                            if (total > 0 && have > total) { tmp.delete(); have = 0; }
                            URL url = new URL(host + "/" + repo + "/resolve/main/" + remote);
                            c = (HttpURLConnection) url.openConnection();
                            c.setConnectTimeout(20000);
                            c.setReadTimeout(30000);
                            c.setInstanceFollowRedirects(true);
                            c.setRequestProperty("User-Agent", "LocalLM/1.0");
                            c.setRequestProperty("Accept-Encoding", "identity");
                            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
                            int code = c.getResponseCode();
                            boolean append = false;
                            long start = 0;
                            if (code == 206) {
                                long t = parseCrTotal(c.getHeaderField("Content-Range"));
                                if (t > 0) total = t;
                                append = true; start = have;
                            } else if (code == 200) {
                                long cl = c.getContentLength();
                                if (cl > 0) total = cl;
                                append = false; start = 0; have = 0;
                                if (tmp.exists()) tmp.delete();
                            } else if (code == 416) {
                                // 续传位置不合法（通常是 .part 与远端不一致）：删掉 .part 重来一次
                                tmp.delete();
                                throw new IOException("HTTP 416，已重置续传临时文件");
                            } else {
                                throw new IOException("HTTP " + code);
                            }
                            long need = total > 0 ? (total - start) : 0;
                            long av = freeBytes(modelDir);
                            if (need > 0 && av >= 0 && av < need + 48L * 1024 * 1024) {
                                emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                                        + ",\"error\":" + JSONObject.quote("存储空间不足：需要 " + fmtMb(need + 48L * 1024 * 1024) + "，剩余 " + fmtMb(av)) + "}");
                                return;
                            }
                            InputStream is = c.getInputStream();
                            OutputStream os = new FileOutputStream(tmp, append);
                            if (append && start > 0) {
                                emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                                        + ",\"resume\":true,\"bytes\":" + start + ",\"total\":" + total
                                        + ",\"pct\":" + (total > 0 ? (int) (start * 100 / total) : -1) + "}");
                            }
                            byte[] buf = new byte[256 * 1024];
                            long done = start, last = start;
                            int n;
                            while ((n = is.read(buf)) > 0) {
                                os.write(buf, 0, n);
                                done += n;
                                if (done - last > 2L * 1024 * 1024) {
                                    last = done;
                                    int pct = total > 0 ? (int) (done * 100 / total) : -1;
                                    emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                                            + ",\"bytes\":" + done + ",\"total\":" + total + ",\"pct\":" + pct + "}");
                                }
                            }
                            os.flush();
                            os.close();
                            is.close();
                            if (total > 0 && done < total) throw new IOException("连接中断（" + fmtMb(done) + " / " + fmtMb(total) + "），已保留进度，下次点击下载继续");
                            if (out.exists()) out.delete();
                            if (!tmp.renameTo(out)) throw new IOException("无法保存文件");
                            if (out.length() != done || !ggufOk(out)) { out.delete(); throw new IOException("文件校验失败（不是有效 GGUF 或已截断）"); }
                            emit("{\"type\":\"models\"}");
                            emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                                    + ",\"done\":true,\"bytes\":" + done + ",\"total\":" + done + ",\"pct\":100}");
                            return;
                        } catch (Exception e) {
                            lastErr = String.valueOf(e.getMessage());
                            if (lastErr != null && lastErr.contains("存储空间不足")) {
                                emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                                        + ",\"error\":" + JSONObject.quote(lastErr) + "}");
                                return;
                            }
                            boolean keep = tmp.exists() && tmp.length() > 0;
                            if (!keep) {
                                try { if (tmp.exists()) tmp.delete(); } catch (Throwable ignored) {}
                                break; // 一点进度都没有：换下一个来源
                            }
                            // 有进度：保留 .part，稍等后同源续传
                            try { Thread.sleep(600); } catch (InterruptedException ignored) {}
                        } finally {
                            if (c != null) c.disconnect();
                        }
                    }
                }
                long kept = tmp.exists() ? tmp.length() : 0;
                emit("{\"type\":\"download\",\"file\":" + JSONObject.quote(file)
                        + ",\"error\":" + JSONObject.quote(lastErr) + ",\"bytes\":" + kept + ",\"total\":" + total
                        + ",\"pct\":" + (total > 0 ? (int) (kept * 100 / total) : -1) + ",\"kept\":" + (kept > 0));
            }
        }, "dl-" + file).start();
    }

    /* ---------------- 引擎进程 ---------------- */

    File ensureBinary() throws IOException {
        File bin = new File(binDir, "llama-server");
        if (bin.exists() && bin.length() > 1024 * 1024) {
            bin.setExecutable(true, false);
            return bin;
        }
        InputStream is = getAssets().open("bin/llama-server");
        File tmp = new File(binDir, "llama-server.tmp");
        OutputStream os = new FileOutputStream(tmp);
        byte[] buf = new byte[256 * 1024];
        int n;
        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
        os.close();
        is.close();
        if (bin.exists()) bin.delete();
        if (!tmp.renameTo(bin)) throw new IOException("引擎解压失败");
        bin.setExecutable(true, false);
        return bin;
    }

    int freePort() {
        try {
            java.net.ServerSocket ss = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
            int p = ss.getLocalPort();
            ss.close();
            if (p > 1024) return p;
        } catch (Throwable ignored) {}
        return 18765;
    }

    synchronized void startServer(final String file, final int ctx, final int threads, final String mmproj) {
        new Thread(new Runnable() {
            public void run() {
                stopServer();
                killStaleServers();
        consolidateModels();
                lastError = "";
                ready = false;
                synchronized (logBuf) { logBuf.setLength(0); }
                File model = findModel(file);
                if (model == null || !model.exists()) {
                    lastError = "模型文件不存在：" + file;
                    emit("{\"type\":\"server\",\"state\":\"error\",\"error\":" + JSONObject.quote(lastError) + "}");
                    return;
                }
                if (!ggufOk(model)) {
                    lastError = "模型文件已损坏或被截断（" + (model.length() / 1048576) + "MB，GGUF 头校验失败），请删除后重新下载";
                    emit("{\"type\":\"server\",\"state\":\"error\",\"error\":" + JSONObject.quote(lastError) + "}");
                    return;
                }
                try {
                    port = freePort();
                    File bin = ensureBinary();
                    List<String> cmd = new ArrayList<String>();
                    cmd.add(bin.getAbsolutePath());
                    cmd.add("-m"); cmd.add(model.getAbsolutePath());
                    cmd.add("-c"); cmd.add(String.valueOf(ctx));
                    cmd.add("-t"); cmd.add(String.valueOf(threads));
                    cmd.add("--host"); cmd.add("127.0.0.1");
                    cmd.add("--port"); cmd.add(String.valueOf(port));
                    cmd.add("--jinja");
                    cmd.add("--no-webui");
                    if (mmproj != null && mmproj.length() > 0) {
                        File mm = findModel(mmproj);
                        if (mm.exists()) { cmd.add("--mmproj"); cmd.add(mm.getAbsolutePath()); }
                        else { lastError = "视觉塔文件缺失：" + mmproj; }
                    }
                    ProcessBuilder pb = new ProcessBuilder(cmd);
                    pb.directory(binDir);
                    pb.redirectErrorStream(true);
                    pb.environment().put("LD_LIBRARY_PATH", binDir.getAbsolutePath());
                    serverModel = file;
                    serverCtx = ctx;
                    emit("{\"type\":\"server\",\"state\":\"starting\",\"model\":" + JSONObject.quote(file) + "}");
                    server = pb.start();
                    final Process p = server;
                    new Thread(new Runnable() {
                        public void run() { pump(p); }
                    }).start();
                } catch (Exception e) {
                    lastError = String.valueOf(e.getMessage());
                    emit("{\"type\":\"server\",\"state\":\"error\",\"error\":" + JSONObject.quote(lastError) + "}");
                }
            }
        }).start();
    }

    void pump(Process p) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                Log.i(TAG, line);
                synchronized (logBuf) {
                    logBuf.append(line).append('\n');
                    if (logBuf.length() > 24000) logBuf.delete(0, logBuf.length() - 20000);
                }
                if (line.contains("listening on") && !ready) {
                    ready = true;
                    emit("{\"type\":\"server\",\"state\":\"ready\",\"port\":" + port
                            + ",\"model\":" + JSONObject.quote(serverModel) + "}");
                }
                if (line.contains("llama_model_loader: loaded meta data")) {
                    emit("{\"type\":\"server\",\"state\":\"loading\"}");
                }
            }
        } catch (Throwable ignored) {}
        int code = -1;
        try { code = p.waitFor(); } catch (Throwable ignored) {}
        if (!ready) {
            lastError = code == 0 ? "引擎已退出" : ("引擎启动失败（exit " + code + "），详见日志");
            emit("{\"type\":\"server\",\"state\":\"error\",\"error\":" + JSONObject.quote(lastError) + "}");
        } else {
            ready = false;
            emit("{\"type\":\"server\",\"state\":\"stopped\"}");
        }
    }

    // ===== 嵌入服务（第二个 llama-server，--embeddings） =====
    Process embedServer = null;
    volatile int embedPort = 0;
    volatile boolean embedReady = false;
    String embedModel = "";

    // 注：这里原先还重复放了一份 @JavascriptInterface 的 tts* 方法（与 Bridge 同名同实现，但 Activity 并未注册给 WebView，
    // 属于无效代码且干扰阅读），3.27 已清理；真正暴露给页面的是内部类 Bridge 里的那一份。

    /** 导出文本：API 29+ 写 MediaStore「下载/DeepSeekLocal/」，API 28 写公共下载目录（无权限则落应用专属下载目录） */
    void saveTextFile(String name, String text) {
        String safe = (name == null || name.length() == 0) ? "deepseek-local-export.json"
                : name.replaceAll("[/\\\\:*?\"<>|\\s]", "_");
        try {
            byte[] data = (text == null ? "" : text).getBytes("UTF-8");
            String where;
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
                v.put(MediaStore.MediaColumns.MIME_TYPE, safe.endsWith(".json") ? "application/json" : "text/plain");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DeepSeekLocal");
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IOException("无法在下载目录创建文件");
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new IOException("无法写入下载目录");
                os.write(data);
                os.flush();
                os.close();
                where = "下载/DeepSeekLocal/" + safe;
            } else {
                File dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
                if (!(dir.exists() && dir.canWrite())) {
                    dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) dir = new File(getFilesDir(), "export");
                }
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, safe);
                FileOutputStream os = new FileOutputStream(f);
                os.write(data);
                os.flush();
                os.close();
                where = f.getAbsolutePath();
            }
            emit("{\"type\":\"save\",\"ok\":true,\"name\":" + JSONObject.quote(safe)
                    + ",\"where\":" + JSONObject.quote(where) + ",\"bytes\":" + data.length + "}");
        } catch (Throwable t) {
            emit("{\"type\":\"save\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}");
        }
    }

    // ===== aishell3 本地神经 TTS =====
        @JavascriptInterface
        public String storageInfo() {
            JSONObject o = new JSONObject();
            try {
                o.put("dir", modelDir.getAbsolutePath());
                File[] fs = listModels();
                long bytes = 0; int cnt = 0;
                for (File f : fs) if (f.getName().toLowerCase().endsWith(".gguf")) { cnt++; bytes += f.length(); }
                o.put("count", cnt);
                o.put("bytes", bytes);
                o.put("canWrite", modelDir.canWrite());
            } catch (Exception ignored) {}
            return o.toString();
        }

    @JavascriptInterface
    public void startEmbed(final String file, final int ctx) {
        new Thread(new Runnable() {
            public void run() {
                stopEmbed();
                File model = findModel(file);
                if (model == null || !model.exists()) {
                    emit("{\"type\":\"embed\",\"state\":\"error\",\"error\":\"模型文件不存在\"}");
                    return;
                }
                try {
                    embedPort = freePort();
                    File bin = ensureBinary();
                    List<String> cmd = new ArrayList<String>();
                    cmd.add(bin.getAbsolutePath());
                    cmd.add("-m"); cmd.add(model.getAbsolutePath());
                    cmd.add("-c"); cmd.add(String.valueOf(ctx <= 0 ? 512 : ctx));
                    cmd.add("-t"); cmd.add("2");
                    cmd.add("--host"); cmd.add("127.0.0.1");
                    cmd.add("--port"); cmd.add(String.valueOf(embedPort));
                    cmd.add("--embeddings");
                    cmd.add("--no-webui");
                    ProcessBuilder pb = new ProcessBuilder(cmd);
                    pb.directory(binDir);
                    pb.redirectErrorStream(true);
                    pb.environment().put("LD_LIBRARY_PATH", binDir.getAbsolutePath());
                    embedModel = file;
                    emit("{\"type\":\"embed\",\"state\":\"starting\",\"model\":" + JSONObject.quote(file) + "}");
                    embedServer = pb.start();
                    final Process p = embedServer;
                    new Thread(new Runnable() {
                        public void run() {
                            try {
                                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                                String line;
                                while ((line = r.readLine()) != null) {
                                    if (line.contains("listening on") && !embedReady) {
                                        embedReady = true;
                                        emit("{\"type\":\"embed\",\"state\":\"ready\",\"port\":" + embedPort
                                             + ",\"model\":" + JSONObject.quote(embedModel) + "}");
                                    }
                                }
                            } catch (Throwable ignored) {}
                            embedReady = false;
                            emit("{\"type\":\"embed\",\"state\":\"stopped\"}");
                        }
                    }).start();
                } catch (Exception e) {
                    emit("{\"type\":\"embed\",\"state\":\"error\",\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
                }
            }
        }).start();
    }

    @JavascriptInterface
    public void stopEmbed() {
        embedReady = false;
        Process p = embedServer;
        embedServer = null;
        if (p != null) { try { p.destroy(); } catch (Throwable ignored) {} }
    }

    @JavascriptInterface
    public int embedPort() { return embedReady ? embedPort : 0; }

    synchronized void stopServer() {
        ready = false;
        Process p = server;
        server = null;
        if (p != null) {
            try { p.destroy(); } catch (Throwable ignored) {}
            try {
                final Process q = p;
                new Thread(new Runnable() {
                    public void run() {
                        try { Thread.sleep(600); } catch (InterruptedException ignored) {}
                        try { q.destroyForcibly(); } catch (Throwable ignored) {}
                    }
                }).start();
            } catch (Throwable ignored) {}
        }
        serverModel = "";
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        stopServer();
        try { stopEmbed(); } catch (Throwable ignored) {}
        try { TtsEngine.stopPlay(); } catch (Throwable ignored) {}
        if (web != null) {
            try { web.removeJavascriptInterface("NativeLM"); } catch (Throwable ignored) {}
            web.destroy();
        }
        super.onDestroy();
    }
}
