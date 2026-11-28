package com.bigfre.manager.browser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 当前页面的视频/音频地址收集器：请求拦截 + 页面脚本上报共用一份去重表。 */
public class MediaSniffer {

    public static class Item {
        public final String url;
        public final String kind;
        public final String pageUrl;
        /** 网页本地解密好的播放列表内容，非空时优先按它下载。 */
        public final String playlist;

        Item(String url, String kind, String pageUrl) {
            this(url, kind, pageUrl, null);
        }

        Item(String url, String kind, String pageUrl, String playlist) {
            this.url = url;
            this.kind = kind;
            this.pageUrl = pageUrl;
            this.playlist = playlist;
        }

        public boolean downloadable() {
            return playlist != null || url.startsWith("http://") || url.startsWith("https://");
        }

        public String name() {
            if (playlist != null) {
                return "当前播放视频（HLS）";
            }
            String u = url;
            int q = u.indexOf('?');
            if (q > 0) {
                u = u.substring(0, q);
            }
            int slash = u.lastIndexOf('/');
            String name = slash >= 0 ? u.substring(slash + 1) : u;
            if (name.isEmpty()) {
                name = kind + " 视频";
            }
            if (name.length() > 48) {
                name = name.substring(0, 45) + "...";
            }
            return name;
        }
    }

    public interface Listener {
        void onMediaChanged();
    }

    private static final String[] MEDIA_EXT = {
            ".m3u8", ".mp4", ".webm", ".flv", ".m4v", ".mov", ".mkv",
            ".mpd", ".m4s", ".mp3", ".aac"
    };

    private final List<Item> items = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Listener listener;
    private volatile String pageUrl = "";

    public MediaSniffer(Listener listener) {
        this.listener = listener;
    }

    public synchronized void beginPage(String url) {
        items.clear();
        seen.clear();
        pageUrl = url == null ? "" : url;
        notifyChanged();
    }

    /** shouldInterceptRequest 在后台线程调用：命中媒体扩展名就收进列表。 */
    public void onRequest(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return;
        }
        String clean = lower;
        int q = clean.indexOf('?');
        if (q > 0) {
            clean = clean.substring(0, q);
        }
        for (String ext : MEDIA_EXT) {
            if (clean.endsWith(ext)) {
                add(url, kindOf(clean));
                return;
            }
        }
    }

    public synchronized boolean add(String url, String kind) {
        if (url == null || url.isEmpty() || url.startsWith("data:")) {
            return false;
        }
        String key = url;
        if (!seen.add(key)) {
            return false;
        }
        items.add(0, new Item(url, kind == null || kind.isEmpty() ? kindOf(url) : kind, pageUrl));
        while (items.size() > 40) {
            items.remove(items.size() - 1);
        }
        notifyChanged();
        return true;
    }

    /** 网页用 blob 播放时，把已解密的播放列表正文交给下载器。 */
    public synchronized boolean addPlaylist(String url, String playlist) {
        if (playlist == null || playlist.trim().isEmpty()) {
            return false;
        }
        String key = "pl:" + (url == null ? "" : url) + ":"
                + Integer.toHexString(playlist.hashCode());
        if (!seen.add(key)) {
            return false;
        }
        items.add(0, new Item(url == null ? "" : url, "hls", pageUrl, playlist));
        while (items.size() > 40) {
            items.remove(items.size() - 1);
        }
        notifyChanged();
        return true;
    }

    private void notifyChanged() {
        if (listener != null) {
            listener.onMediaChanged();
        }
    }

    public synchronized List<Item> items() {
        return new ArrayList<>(items);
    }

    public synchronized int count() {
        return items.size();
    }

    public static String kindLabel(String kind) {
        if ("hls".equals(kind)) {
            return "HLS 流";
        }
        if ("dash".equals(kind)) {
            return "DASH 流";
        }
        if ("mp4".equals(kind)) {
            return "MP4";
        }
        if ("webm".equals(kind)) {
            return "WEBM";
        }
        if ("flv".equals(kind)) {
            return "FLV";
        }
        if ("mkv".equals(kind)) {
            return "MKV";
        }
        if ("segment".equals(kind)) {
            return "视频分片";
        }
        if ("audio".equals(kind)) {
            return "音频";
        }
        if ("blob".equals(kind)) {
            return "流式媒体";
        }
        return "媒体";
    }

    public static String kindOf(String url) {
        String lower = url == null ? "" : url.toLowerCase();
        if (lower.startsWith("blob:")) {
            return "blob";
        }
        int q = lower.indexOf('?');
        if (q > 0) {
            lower = lower.substring(0, q);
        }
        if (lower.endsWith(".m3u8")) {
            return "hls";
        }
        if (lower.endsWith(".mpd")) {
            return "dash";
        }
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".mov")) {
            return "mp4";
        }
        if (lower.endsWith(".webm")) {
            return "webm";
        }
        if (lower.endsWith(".flv")) {
            return "flv";
        }
        if (lower.endsWith(".mkv")) {
            return "mkv";
        }
        if (lower.endsWith(".m4s")) {
            return "segment";
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".aac")) {
            return "audio";
        }
        return "media";
    }
}
