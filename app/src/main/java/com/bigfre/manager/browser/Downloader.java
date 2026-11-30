package com.bigfre.manager.browser;

import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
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
    private static final String SUB_DIR = "OKBrowser";

    private Downloader() {
    }

    // ---------------- 内置下载任务记录 ----------------

    public static final class Item {
        public final String name;
        public final String url;
        public final long time;
        public String status = "进行中";
        public int progress = -1;
        public long size;
        public Uri uri;
        public File file;
        /** 下载中暂停；false 表示继续。 */
        public volatile boolean paused;
        /** 删除任务时置位，下载线程据此停止。 */
        public volatile boolean cancelled;

        Item(String name, String url, long time) {
            this.name = name;
            this.url = url;
            this.time = time;
        }
    }

    private static final List<Item> ITEMS =
            java.util.Collections.synchronizedList(new ArrayList<>());
    private static final int ITEM_LIMIT = 50;

    public static List<Item> items() {
        synchronized (ITEMS) {
            return new ArrayList<>(ITEMS);
        }
    }

    /** 暂停 / 继续内置下载。 */
    public static void setPaused(Item it, boolean paused) {
        if (it == null || it.cancelled) {
            return;
        }
        it.paused = paused;
        it.status = paused ? "已暂停" : "进行中";
    }

    /** 删除任务：从列表移除并通知下载线程停止。 */
    public static void removeItem(Item it) {
        if (it == null) {
            return;
        }
        it.cancelled = true;
        synchronized (ITEMS) {
            ITEMS.remove(it);
        }
    }

    /** 内置下载的保存子目录名。 */
    public static String downloadDirName() {
        return SUB_DIR;
    }

    private static void remember(Item it) {
        synchronized (ITEMS) {
            ITEMS.add(0, it);
            while (ITEMS.size() > ITEM_LIMIT) {
                ITEMS.remove(ITEMS.size() - 1);
            }
        }
    }

    /** 扫描 Download/OKBrowser 里已经存在的内置下载文件。 */
    public static List<Item> scanFiles(Context c) {
        List<Item> out = new ArrayList<>();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                String[] proj = {
                        android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                        android.provider.MediaStore.MediaColumns.SIZE,
                        android.provider.MediaStore.MediaColumns.DATE_ADDED,
                        android.provider.MediaStore.MediaColumns._ID
                };
                String sel = android.provider.MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
                android.database.Cursor cur = c.getContentResolver().query(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, sel,
                        new String[]{"%" + SUB_DIR + "%"},
                        android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC");
                if (cur != null) {
                    while (cur.moveToNext()) {
                        Item it = new Item(cur.getString(0), "", cur.getLong(2) * 1000L);
                        it.size = cur.getLong(1);
                        it.status = "已完成";
                        it.uri = android.content.ContentUris.withAppendedId(
                                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                cur.getLong(3));
                        out.add(it);
                    }
                    cur.close();
                }
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), SUB_DIR);
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (!f.isFile()) {
                            continue;
                        }
                        Item it = new Item(f.getName(), "", f.lastModified());
                        it.size = f.length();
                        it.status = "已完成";
                        it.file = f;
                        out.add(it);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static boolean isDirectKind(String kind) {
        return !"hls".equals(kind) && !"dash".equals(kind) && !"segment".equals(kind)
                && !"blob".equals(kind);
    }

    /** 按 URL / 网页标题 / MIME 推断下载文件名，供下载确认弹窗展示。 */
    public static String suggestedName(String url, String title, String mime) {
        String ext = extOf(url);
        if (mime != null) {
            String m = mime.split(";")[0].trim().toLowerCase(Locale.US);
            if (m.contains("vnd.android.package-archive")) {
                ext = "apk";
            } else if (m.startsWith("image/")) {
                ext = m.substring(6).replace("jpeg", "jpg");
            } else if (m.startsWith("audio/") || m.startsWith("video/")) {
                ext = m.substring(6);
            } else if (m.contains("pdf")) {
                ext = "pdf";
            } else if (m.contains("zip")) {
                ext = "zip";
            }
        }
        return fileName(url, title, ext);
    }

    /** 直链下载：带上 UA / Cookie / Referer，成功率与网页播放条件一致。 */
    public static void enqueueDirect(Context c, String url, String pageUrl, String title) {
        enqueueDirectNamed(c, url, pageUrl, fileName(url, title, extOf(url)));
    }

    /** 直链下载（文件名已确定）。 */
    public static void enqueueDirectNamed(Context c, String url, String pageUrl, String name) {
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

    /** 内置下载：应用内自己拉取文件，保存到 Download/OKBrowser，并显示进度通知。 */
    public static void downloadDirect(Context c, String url, String pageUrl, String title) {
        downloadDirectNamed(c, url, pageUrl, fileName(url, title, extOf(url)));
    }

    /** 内置下载回调，全部回到主线程。 */
    public interface Listener {
        void onProgress(int pct, long done, long total);

        void onDone(Item item);

        void onFail(String msg);
    }

    private static void postProgress(final Listener l, final int pct,
                                     final long done, final long total) {
        if (l != null) {
            MAIN.post(() -> l.onProgress(pct, done, total));
        }
    }

    private static void postDone(final Listener l, final Item item) {
        if (l != null) {
            MAIN.post(() -> l.onDone(item));
        }
    }

    private static void postFail(final Listener l, final String msg) {
        if (l != null) {
            MAIN.post(() -> l.onFail(msg));
        }
    }

    /** 内置下载（文件名已确定）。 */
    public static void downloadDirectNamed(Context c, String url, String pageUrl, final String name) {
        downloadDirectNamed(c, url, pageUrl, name, null);
    }

    /** 内置下载（文件名已确定），可带进度回调用于界面展示。 */
    public static void downloadDirectNamed(Context c, String url, String pageUrl,
                                           final String name, final Listener listener) {
        final Context app = c.getApplicationContext();
        final Item item = new Item(name, url, System.currentTimeMillis());
        remember(item);
        if (listener == null) {
            toast(c, "开始内置下载：" + name);
        }
        POOL.execute(() -> {
            OutputStream out = null;
            Uri pendingUri = null;
            File legacyFile = null;
            long done = 0;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", UA);
                if (pageUrl != null && !pageUrl.isEmpty()) {
                    conn.setRequestProperty("Referer", pageUrl);
                }
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null && !cookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookie);
                }
                conn.setInstanceFollowRedirects(true);
                int code = conn.getResponseCode();
                if (code >= 400) {
                    throw new IOException("HTTP " + code);
                }
                String mime = conn.getContentType();
                long total = conn.getContentLengthLong();
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put("_display_name", name);
                    if (mime != null && mime.contains("/")) {
                        cv.put("mime_type", mime.split(";")[0].trim());
                    }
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
                notifyProgress(app, name, -1);
                postProgress(listener, -1, 0, -1);
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[16384];
                int lastPct = -1;
                while (!item.cancelled) {
                    // 暂停时不读取网络，避免继续消耗流量
                    while (item.paused && !item.cancelled) {
                        try {
                            Thread.sleep(120);
                        } catch (InterruptedException ignored) {
                        }
                    }
                    if (item.cancelled) {
                        break;
                    }
                    int n = in.read(buf);
                    if (n <= 0) {
                        break;
                    }
                    out.write(buf, 0, n);
                    done += n;
                    item.size = done;
                    if (total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct - lastPct >= 5) {
                            lastPct = pct;
                            item.progress = pct;
                            notifyProgress(app, name, pct);
                            postProgress(listener, pct, done, total);
                        }
                    }
                }
                in.close();
                if (item.cancelled) {
                    // 用户删除任务：清理未完成的文件，不再提示
                    try {
                        out.close();
                    } catch (IOException ignored) {
                    }
                    if (pendingUri != null) {
                        try {
                            app.getContentResolver().delete(pendingUri, null, null);
                        } catch (Exception ignored) {
                        }
                    }
                    if (legacyFile != null) {
                        //noinspection ResultOfMethodCallIgnored
                        legacyFile.delete();
                    }
                    item.status = "已删除";
                    return;
                }
                out.flush();
                out.close();
                out = null;
                if (pendingUri != null) {
                    ContentValues doneCv = new ContentValues();
                    doneCv.put("is_pending", 0);
                    app.getContentResolver().update(pendingUri, doneCv, null, null);
                } else if (legacyFile != null) {
                    MediaScannerConnection.scanFile(app,
                            new String[]{legacyFile.getAbsolutePath()}, null, null);
                }
                item.progress = 100;
                item.size = done;
                item.status = "已完成";
                item.uri = pendingUri;
                item.file = legacyFile;
                notifyDone(app, name);
                if (listener == null) {
                    toastOnMain(app, "已下载：Download/" + SUB_DIR + "/" + name);
                }
                postDone(listener, item);
            } catch (Exception e) {
                item.status = "失败";
                if (out != null) {
                    try {
                        out.close();
                    } catch (IOException ignored) {
                    }
                }
                if (pendingUri != null) {
                    try {
                        app.getContentResolver().delete(pendingUri, null, null);
                    } catch (Exception ignored) {
                    }
                }
                notifyFail(app, name);
                final String msg = messageOf(e);
                if (listener == null) {
                    toastOnMain(app, "下载失败：" + msg);
                }
                postFail(listener, msg);
            }
        });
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

    /**
     * 保存网页：把 WebView 当前页面存档为单个 MHTML 文件。
     * 一份留在应用私有目录（供「保存网页记录」直接打开），一份复制到 Download/OKBrowser。
     */
    public static void savePageArchive(Context c, final android.webkit.WebView web,
                                       String pageUrl, String title) {
        final Context app = c.getApplicationContext();
        final String name = pageFileName(title, pageUrl);
        final String display = name.endsWith(".mht")
                ? name.substring(0, name.length() - 4) : name;
        final String id = String.valueOf(System.currentTimeMillis());
        // saveWebArchive 只支持文件路径，先写缓存，成功后搬进私有快照库
        final File tmp = new File(app.getCacheDir(), "save_" + id + ".mht");
        MAIN.post(() -> web.saveWebArchive(tmp.getAbsolutePath(), false, path -> {
            if (path == null || path.isEmpty()) {
                toastOnMain(app, "保存失败：网页无法存档");
                return;
            }
            POOL.execute(() -> {
                File keep = SavedPages.fileOf(app, id);
                if (!tmp.renameTo(keep)) {
                    try {
                        copyFile(tmp, keep);
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    } catch (Exception e) {
                        toastOnMain(app, "保存失败：" + messageOf(e));
                        return;
                    }
                }
                if (!keep.exists() || keep.length() == 0) {
                    toastOnMain(app, "保存失败：网页无法存档");
                    return;
                }
                SavedPages.add(app, id, display, pageUrl);
                copyArchiveToDownloads(app, keep, name, false);
            });
        }));
    }

    /** 把已保存的快照另存一份到 Download/OKBrowser（保留私有副本）。 */
    public static void exportSavedPage(final Context c, final File src, final String name) {
        final Context app = c.getApplicationContext();
        POOL.execute(() -> copyArchiveToDownloads(app, src, name, false));
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new java.io.FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    /** 把存档文件搬到系统可见的 Download/OKBrowser，并刷新媒体库。 */
    private static void copyArchiveToDownloads(Context app, File src, String name, boolean deleteSrc) {
        try {
            if (!src.exists() || src.length() == 0) {
                toastOnMain(app, "保存失败：网页无法存档");
                return;
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put("_display_name", name);
                cv.put("mime_type", "multipart/related");
                cv.put("relative_path", Environment.DIRECTORY_DOWNLOADS + "/" + SUB_DIR);
                cv.put("is_pending", 1);
                Uri uri = app.getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) {
                    throw new IOException("无法创建保存文件");
                }
                try (InputStream in = new java.io.FileInputStream(src);
                     OutputStream out = app.getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        throw new IOException("无法写入保存文件");
                    }
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
                ContentValues done = new ContentValues();
                done.put("is_pending", 0);
                app.getContentResolver().update(uri, done, null, null);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), SUB_DIR);
                if (!dir.exists() && !dir.mkdirs()) {
                    dir = new File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), SUB_DIR);
                    dir.mkdirs();
                }
                File dst = new File(dir, name);
                try (InputStream in = new java.io.FileInputStream(src);
                     OutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
                MediaScannerConnection.scanFile(app,
                        new String[]{dst.getAbsolutePath()}, null, null);
            }
            if (deleteSrc) {
                //noinspection ResultOfMethodCallIgnored
                src.delete();
            }
            toastOnMain(app, "网页已保存：Download/" + SUB_DIR + "/" + name);
        } catch (Exception e) {
            toastOnMain(app, "保存失败：" + messageOf(e));
        }
    }

    /** 网页存档文件名：优先标题，去掉非法字符，补 .mht 后缀。 */
    private static String pageFileName(String title, String pageUrl) {
        String base = title == null ? "" : title.trim();
        // 页面没有 title 时 WebView 会拿 URL 当标题，这种不算有效标题
        if (base.contains("://")) {
            base = "";
        }
        if (base.isEmpty()) {
            String u = pageUrl == null ? "" : pageUrl.trim();
            String host = "";
            int schemeEnd = u.indexOf("://");
            if (schemeEnd > 0) {
                String rest = u.substring(schemeEnd + 3);
                int slash = rest.indexOf('/');
                host = slash >= 0 ? rest.substring(0, slash) : rest;
                u = slash >= 0 ? rest.substring(slash + 1) : "";
            }
            // 去掉端口，避免文件名里剩一串数字
            int colon = host.indexOf(':');
            if (colon > 0) {
                host = host.substring(0, colon);
            }
            int cut = u.indexOf('?');
            if (cut < 0) {
                cut = u.indexOf('#');
            }
            if (cut >= 0) {
                u = u.substring(0, cut);
            }
            // 路径分隔符换短横线，保留层级可读性
            u = u.replace('/', '-').replace('\\', '-');
            base = host.isEmpty() ? u : (u.isEmpty() ? host : host + "-" + u);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length() && sb.length() < 60; i++) {
            char ch = base.charAt(i);
            if ("\\/:*?\"<>|".indexOf(ch) >= 0 || ch == '\n' || ch == '\r') {
                continue;
            }
            sb.append(ch);
        }
        String name = sb.toString().trim();
        // 去掉会和 .mht 重复的网页后缀
        String lower = name.toLowerCase();
        for (String ext : new String[]{".shtml", ".html", ".htm", ".php", ".aspx", ".asp", ".jsp"}) {
            if (lower.endsWith(ext)) {
                name = name.substring(0, name.length() - ext.length()).trim();
                break;
            }
        }
        if (name.isEmpty()) {
            name = "网页_" + System.currentTimeMillis();
        }
        return name + ".mht";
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

    // ---------------- 下载通知 ----------------

    private static final String CHANNEL_ID = "lb_download";

    private static NotificationManager notificationManager(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "下载", NotificationManager.IMPORTANCE_LOW));
        }
        return nm;
    }

    private static void notifyProgress(Context c, String name, int pct) {
        try {
            NotificationManager nm = notificationManager(c);
            if (nm == null) {
                return;
            }
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("正在下载")
                    .setContentText(name)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true);
            if (pct >= 0) {
                b.setProgress(100, pct, false);
            } else {
                b.setProgress(0, 0, true);
            }
            nm.notify(name.hashCode(), b.build());
        } catch (Exception ignored) {
        }
    }

    private static void notifyDone(Context c, String name) {
        try {
            NotificationManager nm = notificationManager(c);
            if (nm == null) {
                return;
            }
            Intent i = new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, name.hashCode(), i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("下载完成")
                    .setContentText(name)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(name.hashCode(), b.build());
        } catch (Exception ignored) {
        }
    }

    private static void notifyFail(Context c, String name) {
        try {
            NotificationManager nm = notificationManager(c);
            if (nm == null) {
                return;
            }
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("下载失败")
                    .setContentText(name)
                    .setAutoCancel(true);
            nm.notify(name.hashCode(), b.build());
        } catch (Exception ignored) {
        }
    }

    private static void toast(Context c, String msg) {
        MAIN.post(() -> Toast.makeText(c, msg, Toast.LENGTH_SHORT).show());
    }

    private static void toastOnMain(Context c, String msg) {
        MAIN.post(() -> Toast.makeText(c, msg, Toast.LENGTH_LONG).show());
    }
}
