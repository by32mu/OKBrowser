package com.bigfre.manager.browser;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 保存网页（MHTML 快照）的本地索引。
 *
 * <p>快照文件放在应用私有目录 {@code files/pages/<id>.mht}，索引写在同目录的
 * {@code index.json}。私有目录的好处是：WebView 可以直接用 file:// 打开，
 * 不需要任何存储权限；对外分享时通过 FileProvider 授权临时读取。</p>
 */
public final class SavedPages {

    /** 一条快照记录。 */
    public static final class Entry {
        public String id;
        public String title;
        public String url;
        public long time;
        public File file;
    }

    private SavedPages() {
    }

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "pages");
        if (!d.exists()) {
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        }
        return d;
    }

    public static File fileOf(Context c, String id) {
        return new File(dir(c), id + ".mht");
    }

    private static File indexFile(Context c) {
        return new File(dir(c), "index.json");
    }

    /** 列出所有仍然存在的快照，最新的在前。 */
    public static synchronized List<Entry> list(Context c) {
        List<Entry> out = new ArrayList<>();
        JSONArray arr = readArray(c);
        for (int i = arr.length() - 1; i >= 0; i--) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = o.optString("id", "");
            if (id.isEmpty()) {
                continue;
            }
            File f = fileOf(c, id);
            // 文件被用户清掉后就不再展示，避免点进去打不开
            if (!f.exists() || f.length() == 0) {
                continue;
            }
            Entry e = new Entry();
            e.id = id;
            e.title = o.optString("title", "");
            if (e.title.isEmpty()) {
                e.title = "未命名网页";
            }
            e.url = o.optString("url", "");
            e.time = o.optLong("time", 0L);
            e.file = f;
            out.add(e);
        }
        return out;
    }

    public static synchronized void add(Context c, String id, String title, String url) {
        JSONArray arr = readArray(c);
        try {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("title", title == null ? "" : title);
            o.put("url", url == null ? "" : url);
            o.put("time", System.currentTimeMillis());
            arr.put(o);
        } catch (Exception ignored) {
            return;
        }
        writeArray(c, arr);
    }

    public static synchronized void rename(Context c, String id, String title) {
        JSONArray arr = readArray(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !id.equals(o.optString("id", ""))) {
                continue;
            }
            try {
                o.put("title", title == null ? "" : title);
            } catch (Exception ignored) {
                return;
            }
            writeArray(c, arr);
            return;
        }
    }

    /** 删除记录并清掉快照文件。 */
    public static synchronized void remove(Context c, String id) {
        JSONArray arr = readArray(c);
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            if (id.equals(o.optString("id", ""))) {
                continue;
            }
            next.put(o);
        }
        writeArray(c, next);
        //noinspection ResultOfMethodCallIgnored
        fileOf(c, id).delete();
    }

    private static JSONArray readArray(Context c) {
        File f = indexFile(c);
        if (!f.exists()) {
            return new JSONArray();
        }
        try {
            byte[] buf = new byte[(int) Math.max(1, f.length())];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n <= 0) {
                        break;
                    }
                    off += n;
                }
                return new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void writeArray(Context c, JSONArray arr) {
        File f = indexFile(c);
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp);
             OutputStreamWriter w = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
            w.write(arr.toString());
            w.flush();
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(f);
        } catch (Exception ignored) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
