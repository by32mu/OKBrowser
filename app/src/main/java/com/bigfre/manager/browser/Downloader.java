package com.bigfre.manager.browser;

import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 媒体下载：直链交给系统 DownloadManager；HLS 拉取分片（支持 AES-128 解密）合并为 .ts。 */
public final class Downloader {

    private static final String UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String SUB_DIR = "LiquidBrowser";

    private Downloader() {
    }

    public static boolean isDirectKind(String kind) {
        return !"hls".equals(kind) && !"dash".equals(kind) && !"segment".equals(kind)
                && !"blob".equals(kind);
    }

    /** 直链下载：带上 UA / Cookie / Referer，成功率与网页播放条件一致。 */
    public static void enqueueDirect(Context c, String url, String pageUrl, String title) {
        try {
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);
            req.addRequestHeader("User-Agent", UA);
            if (pageUrl != null && !pageUrl.isEmpty()) {
                req.addRequestHeader("Referer", pageUrl);
            }
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null && !cookie.isEmpty()) {
                req.addRequestHeader("Cookie", cookie);
            }
            String name = fileName(url, title, extOf(url));
            req.setTitle(name);
            req.setDescription("OK浏览器下载");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                    SUB_DIR + "/" + name);
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                toast(c, "系统下载服务不可用");
                return;
            }
            dm.enqueue(req);
            toast(c, "已加入下载：" + name);
        } catch (Exception e) {
            toast(c, "下载失败：" + e.getClass().getSimpleName());
        }
    }

    /** 直接按 m3u8 地址下载。 */
    public static void saveHls(Context c, String url, String pageUrl, String title) {
        final Context app = c.getApplicationContext();
        toast(c, "开始下载 HLS 视频，完成后会提示");
        POOL.execute(() -> {
            try {
                String playlist = ensureMediaPlaylist(fetchText(url, pageUrl), url, pageUrl);
                downloadPlaylist(app, playlist, url, pageUrl, title);
            } catch (Exception e) {
                toastOnMain(app, "HLS 下载失败：" + messageOf(e));
            }
        });
    }

    /** 下载网页已经解密好的播放列表（部分站点会在本地生成 blob m3u8）。 */
    public static void saveHlsText(Context c, String playlist, String pageUrl, String title) {
        final Context app = c.getApplicationContext();
        toast(c, "开始下载 HLS 视频，完成后会提示");
        POOL.execute(() -> {
            try {
                String media = ensureMediaPlaylist(playlist, pageUrl, pageUrl);
                downloadPlaylist(app, media, pageUrl, pageUrl, title);
            } catch (Exception e) {
                toastOnMain(app, "HLS 下载失败：" + messageOf(e));
            }
        });
    }

    // ---------------- HLS 实现 ----------------

    private static final class Seg {
        final String url;
        final byte[] key;
        final byte[] iv;

        Seg(String url, byte[] key, byte[] iv) {
            this.url = url;
            this.key = key;
            this.iv = iv;
        }
    }

    private static String ensureMediaPlaylist(String playlist, String base, String pageUrl)
            throws IOException {
        String text = playlist;
        String current = base;
        for (int depth = 0; depth < 3; depth++) {
            if (!text.contains("#EXT-X-STREAM-INF")) {
                return text;
            }
            String variant = firstVariant(text, current);
            if (variant == null) {
                throw new IOException("未找到清晰度列表");
            }
            current = variant;
            text = fetchText(variant, pageUrl);
        }
        return text;
    }

    private static void downloadPlaylist(Context app, String playlist, String baseUrl,
                                         String pageUrl, String title) throws Exception {
        Map<String, byte[]> keyCache = new HashMap<>();
        List<Seg> segments = parseSegments(playlist, baseUrl, pageUrl, keyCache);
        if (segments.isEmpty()) {
            throw new IOException("播放列表没有分片");
        }

        String name = fileName(baseUrl, title, "ts");
        OutputStream out;
        Uri pendingUri = null;
        File legacyFile = null;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put("_display_name", name);
            cv.put("mime_type", "video/mp2t");
            cv.put("relative_path", Environment.DIRECTORY_DOWNLOADS + "/" + SUB_DIR);
            cv.put("is_pending", 1);
            pendingUri = app.getContentResolver().insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (pendingUri == null) {
                throw new IOException("无法创建下载文件");
            }
            out = app.getContentResolver().openOutputStream(pendingUri);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), SUB_DIR);
            if (!dir.exists() && !dir.mkdirs()) {
                dir = new File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), SUB_DIR);
                dir.mkdirs();
            }
            legacyFile = new File(dir, name);
            out = new FileOutputStream(legacyFile);
        }
        if (out == null) {
            throw new IOException("无法写入下载目录");
        }

        int done = 0;
        try {
            byte[] buf = new byte[16384];
            for (Seg seg : segments) {
                InputStream in = open(seg.url, pageUrl);
                try {
                    if (seg.key != null && seg.iv != null) {
                        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                        cipher.init(Cipher.DECRYPT_MODE,
                                new SecretKeySpec(seg.key, "AES"),
                                new IvParameterSpec(seg.iv));
                        CipherInputStream cis = new CipherInputStream(in, cipher);
                        int n;
                        while ((n = cis.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                        cis.close();
                    } else {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                    }
                } finally {
                    in.close();
                }
                done++;
            }
            out.flush();
        } finally {
            out.close();
        }

        if (pendingUri != null) {
            ContentValues doneCv = new ContentValues();
            doneCv.put("is_pending", 0);
            app.getContentResolver().update(pendingUri, doneCv, null, null);
        } else if (legacyFile != null) {
            MediaScannerConnection.scanFile(app,
                    new String[]{legacyFile.getAbsolutePath()}, null, null);
        }
        toastOnMain(app, "HLS 视频已保存：Download/" + SUB_DIR + "/" + name
                + "（" + done + " 个分片）");
    }

    private static List<Seg> parseSegments(String playlist, String baseUrl, String pageUrl,
                                           Map<String, byte[]> keyCache) throws Exception {
        List<Seg> list = new ArrayList<>();
        byte[] key = null;
        byte[] keyIv = null;
        String keyUri = null;
        int mediaSeq = 0;

        for (String raw : playlist.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                try {
                    mediaSeq = Integer.parseInt(line.substring(22).trim());
                } catch (Exception ignored) {
                }
                continue;
            }
            if (line.startsWith("#EXT-X-KEY:")) {
                String attrs = line.substring(11);
                String method = attr(attrs, "METHOD");
                if (method == null || "NONE".equalsIgnoreCase(method)) {
                    key = null;
                    keyIv = null;
                    keyUri = null;
                    continue;
                }
                if (!"AES-128".equalsIgnoreCase(method)) {
                    throw new IOException("不支持的加密方式：" + method);
                }
                String uri = attr(attrs, "URI");
                String ivHex = attr(attrs, "IV");
                if (uri == null) {
                    throw new IOException("加密信息缺少密钥地址");
                }
                String abs = resolve(baseUrl, uri);
                if (!abs.equals(keyUri)) {
                    key = keyCache.get(abs);
                    if (key == null) {
                        key = fetchBytes(abs, pageUrl);
                        keyCache.put(abs, key);
                    }
                    keyUri = abs;
                }
                keyIv = ivHex != null ? hexToBytes(ivHex) : null;
                continue;
            }
            if (line.startsWith("#")) {
                continue;
            }
            String url = resolve(baseUrl, line);
            byte[] iv = keyIv;
            if (key != null && iv == null) {
                iv = seqIv(mediaSeq);
            }
            list.add(new Seg(url, key, iv));
            mediaSeq++;
            if (list.size() >= 5000) {
                break;
            }
        }
        return list;
    }

    private static String attr(String attrs, String name) {
        String key = name + "=";
        int i = attrs.indexOf(key);
        if (i < 0) {
            return null;
        }
        int start = i + key.length();
        if (start >= attrs.length()) {
            return null;
        }
        if (attrs.charAt(start) == '"') {
            int end = attrs.indexOf('"', start + 1);
            return end > start ? attrs.substring(start + 1, end) : null;
        }
        int end = attrs.indexOf(',', start);
        return (end < 0 ? attrs.substring(start) : attrs.substring(start, end)).trim();
    }

    private static byte[] seqIv(long seq) {
        byte[] iv = new byte[16];
        for (int i = 15; i >= 8; i--) {
            iv[i] = (byte) (seq & 0xff);
            seq >>= 8;
        }
        return iv;
    }

    private static byte[] hexToBytes(String hex) {
        String h = hex.startsWith("0x") || hex.startsWith("0X") ? hex.substring(2) : hex;
        int len = h.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            out[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static byte[] fetchBytes(String url, String pageUrl) throws IOException {
        InputStream in = open(url, pageUrl);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
        }
        in.close();
        return bo.toByteArray();
    }

    private static String fetchText(String url, String pageUrl) throws IOException {
        InputStream in = open(url, pageUrl);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
        }
        in.close();
        return bo.toString("UTF-8");
    }

    private static InputStream open(String url, String pageUrl) throws IOException {
        URLConnection conn = new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(25000);
        conn.setRequestProperty("User-Agent", UA);
        if (pageUrl != null && !pageUrl.isEmpty()) {
            conn.setRequestProperty("Referer", pageUrl);
        }
        String cookie = CookieManager.getInstance().getCookie(url);
        if (cookie != null && !cookie.isEmpty()) {
            conn.setRequestProperty("Cookie", cookie);
        }
        if (conn instanceof HttpURLConnection) {
            HttpURLConnection http = (HttpURLConnection) conn;
            http.setInstanceFollowRedirects(true);
            int code = http.getResponseCode();
            if (code >= 400) {
                throw new IOException("HTTP " + code);
            }
        }
        return conn.getInputStream();
    }

    private static String firstVariant(String playlist, String base) {
        String[] lines = playlist.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().startsWith("#EXT-X-STREAM-INF")) {
                for (int j = i + 1; j < lines.length; j++) {
                    String s = lines[j].trim();
                    if (!s.isEmpty() && !s.startsWith("#")) {
                        return resolve(base, s);
                    }
                }
            }
        }
        return null;
    }

    private static String resolve(String base, String rel) {
        try {
            return new URL(new URL(base), rel).toString();
        } catch (Exception e) {
            return rel;
        }
    }

    private static String extOf(String url) {
        String u = url;
        int q = u.indexOf('?');
        if (q > 0) {
            u = u.substring(0, q);
        }
        int dot = u.lastIndexOf('.');
        int slash = u.lastIndexOf('/');
        if (dot > slash && dot > 0 && u.length() - dot <= 6) {
            return u.substring(dot + 1).toLowerCase(Locale.US);
        }
        return "mp4";
    }

    private static String fileName(String url, String title, String ext) {
        String base = title == null ? "" : title.trim();
        if (base.isEmpty()) {
            String u = url;
            int q = u.indexOf('?');
            if (q > 0) {
                u = u.substring(0, q);
            }
            int slash = u.lastIndexOf('/');
            base = slash >= 0 ? u.substring(slash + 1) : u;
            int dot = base.lastIndexOf('.');
            if (dot > 0) {
                base = base.substring(0, dot);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length() && sb.length() < 40; i++) {
            char ch = base.charAt(i);
            if ("\\/:*?\"<>|".indexOf(ch) >= 0 || ch == '\n' || ch == '\r') {
                continue;
            }
            sb.append(ch);
        }
        String name = sb.toString().trim();
        if (name.isEmpty()) {
            name = "lb_" + System.currentTimeMillis();
        }
        String lower = name.toLowerCase(Locale.US);
        String[] exts = {".m3u8", ".mp4", ".webm", ".flv", ".m4v", ".mov",
                ".mkv", ".mpd", ".m4s", ".mp3", ".aac"};
        for (String e : exts) {
            if (lower.endsWith(e)) {
                name = name.substring(0, name.length() - e.length());
                break;
            }
        }
        return name + "." + ext;
    }

    private static String messageOf(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return msg.length() > 40 ? msg.substring(0, 40) : msg;
    }

    private static void toast(Context c, String msg) {
        MAIN.post(() -> Toast.makeText(c, msg, Toast.LENGTH_SHORT).show());
    }

    private static void toastOnMain(Context c, String msg) {
        MAIN.post(() -> Toast.makeText(c, msg, Toast.LENGTH_LONG).show());
    }
}
