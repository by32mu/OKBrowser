package com.bigfre.manager.browser;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 书签 / 历史 / 偏好存储：全部落在 lb_browser 偏好里，移植时跟随模块走。 */
public class BrowserStore {

    static final String PREFS = "lb_browser";
    private static final String KEY_BOOKMARKS = "lb_bookmarks";
    private static final String KEY_HISTORY = "lb_history";
    private static final String KEY_UA_MODE = "lb_ua_mode";
    private static final String KEY_UA_ALLOW = "lb_ua_allow_";
    private static final String KEY_UA_CUSTOM = "lb_ua_custom";
    private static final String KEY_AUTO_HIDE = "lb_auto_hide";
    private static final String KEY_AUTO_HIDE_VER = "lb_auto_hide_ver";
    private static final String KEY_SWIPE_SHOW_IDLE_HIDE = "lb_swipe_show_idle_hide";
    private static final String KEY_HIDE_TOP = "lb_hide_top";
    private static final String KEY_HIDE_BOTTOM = "lb_hide_bottom";
    private static final String KEY_BAR_ALPHA = "lb_bar_alpha_v2";
    private static final String KEY_FLOAT_BARS = "lb_float_bars";
    /** 胶囊位置模式：float_both 顶底都悬浮（默认）/ place_both 顶底都占位 / place_top 仅顶栏占位 */
    private static final String KEY_BAR_MODE = "lb_bar_mode_v2";
    private static final String KEY_BAR_MODE_VER = "lb_bar_mode_ver";
    public static final String BAR_FLOAT_BOTH = "float_both";
    public static final String BAR_PLACE_BOTH = "place_both";
    public static final String BAR_PLACE_TOP = "place_top";
    private static final String KEY_HOME_URL = "lb_home_url";
    private static final String KEY_SCRIPTS = "lb_scripts";
    private static final String KEY_DAV_URL = "lb_dav_url";
    private static final String KEY_DAV_USER = "lb_dav_user";
    private static final String KEY_DAV_PASS = "lb_dav_pass";
    private static final String KEY_DAV_AUTO = "lb_dav_auto";
    private static final String KEY_ADDRESS_MODE = "lb_address_mode";
    private static final String KEY_ADDRESS_MODE_VER = "lb_address_mode_ver";
    private static final String KEY_FONT_SIZE = "lb_font_size";
    private static final String KEY_CLIP_TIP = "lb_clip_tip";
    private static final String KEY_TIP_BAR_HIDDEN = "lb_home_tipbar_hidden";
    /** 地址栏显示内容：网址 / 网页名称。 */
    public static final String ADDRESS_URL = "url";
    public static final String ADDRESS_TITLE = "title";
    private static final String KEY_INCOGNITO = "lb_incognito";
    private static final String KEY_RESTORE_LAST = "lb_restore_last";
    private static final String KEY_LAST_PAGE = "lb_last_page";
    private static final String KEY_DOWNLOAD_MODE = "lb_download_mode";
    private static final String KEY_UPDATE_SKIP = "lb_update_skip_version";
    private static final String KEY_SEARCH_ENGINE = "lb_search_engine";
    private static final String KEY_SEARCH_CUSTOM_NAME = "lb_search_custom_name";
    private static final String KEY_SEARCH_CUSTOM_URL = "lb_search_custom_url";
    /** 新装默认搜索引擎：夸克。 */
    public static final String SEARCH_DEFAULT = "quark";

    /** 下载方式：系统下载管理器 / 内置下载（二选一，默认内置）。 */
    public static final String DOWNLOAD_SYSTEM = "system";
    public static final String DOWNLOAD_INTERNAL = "internal";
    private static final String KEY_THEME_MODE = "lb_theme_mode";
    private static final String KEY_DOCK_ACTIONS = "lb_dock_actions_v2";
    private static final String KEY_DOCK_COUNT = "lb_dock_count_v2";
    private static final String KEY_TOP_ACTIONS = "lb_top_actions_v3";
    private static final String KEY_TOP_PER_SIDE = "lb_top_per_side";
    private static final String[] DOCK_DEFAULTS = {
            "back", "incognito", "ua", "home", "fullscreen", "forward",
            "menu", "downloads"
    };
    /** 顶栏槽位：0~2 在网页框左侧，3~5 在右侧；左上角第一个默认新建标签页。 */
    private static final String[] TOP_DEFAULTS = {
            "newtab", "history", "bookmarks",
            "menu", "refresh", "downloads"
    };

    /** 深浅色模式：跟随系统 / 浅色 / 深色。 */
    public static final String THEME_SYSTEM = "system";
    public static final String THEME_LIGHT = "light";
    public static final String THEME_DARK = "dark";
    private static final int HISTORY_MAX = 200;

    public static class Item {
        public final String url;
        public String title;
        public final long time;
        /** 自定义图标（data:image/... 或空串表示用首字）。 */
        public String icon = "";
        /** 是否显示在主页书签网格。 */
        public boolean home = true;
        /** 所属文件夹（空串=未分组）。导入 Netscape HTML 时从 H3 标签读取。 */
        public String folder = "";

        Item(String url, String title, long time) {
            this.url = url;
            this.title = title;
            this.time = time;
            // 新建书签默认不入主页网格，手动"加入到主页"才进
            this.home = false;
        }
    }

    private final SharedPreferences prefs;
    private final Context app;

    public BrowserStore(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public SharedPreferences prefs() {
        return prefs;
    }

    private List<Item> read(String key) {
        List<Item> list = new ArrayList<>();
        String raw = prefs.getString(key, "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String url = o.optString("u", "");
                if (url.isEmpty()) {
                    continue;
                }
                Item it = new Item(url, o.optString("t", url), o.optLong("time", 0));
                it.icon = o.optString("i", "");
                it.home = o.optInt("h", 1) != 0;
                it.folder = o.optString("f", "");
                list.add(it);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private void write(String key, List<Item> list) {
        JSONArray arr = new JSONArray();
        for (Item it : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("u", it.url);
                o.put("t", it.title);
                o.put("time", it.time);
                if (it.icon != null && !it.icon.isEmpty()) {
                    o.put("i", it.icon);
                }
                o.put("h", it.home ? 1 : 0);
                if (it.folder != null && !it.folder.isEmpty()) {
                    o.put("f", it.folder);
                }
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(key, arr.toString()).apply();
    }

    public List<Item> bookmarks() {
        return read(KEY_BOOKMARKS);
    }

    public boolean isBookmarked(String url) {
        if (url == null) {
            return false;
        }
        for (Item it : bookmarks()) {
            if (it.url.equals(url)) {
                return true;
            }
        }
        return false;
    }

    public void addBookmark(String url, String title) {
        addBookmark(url, title, "");
    }

    public void addBookmark(String url, String title, String icon) {
        if (url == null || url.isEmpty() || url.startsWith("file:")) {
            return;
        }
        List<Item> list = bookmarks();
        String keepIcon = icon == null ? "" : icon;
        // 新增书签默认不进主页网格；仅当同地址已存在时沿用原来的 home 值
        boolean keepHome = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(url)) {
                if (keepIcon.isEmpty()) {
                    keepIcon = list.get(i).icon;
                }
                keepHome = list.get(i).home;
                list.remove(i);
                break;
            }
        }
        Item it = new Item(url, title == null || title.isEmpty() ? url : title,
                System.currentTimeMillis());
        it.icon = keepIcon;
        it.home = keepHome;
        list.add(0, it);
        write(KEY_BOOKMARKS, list);
    }

    /**
     * 批量导入书签：整个过程只读一次、写一次，避免逐条导入时 O(n²) 卡顿。
     * 已存在的同地址条目保留原图标与主页状态，只更新标题/分组；新增条目默认不进主页。
     * 返回真正新增的条数。
     */
    public int addBookmarksBatch(List<Item> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        List<Item> list = bookmarks();
        java.util.HashMap<String, Item> exist = new java.util.HashMap<>();
        for (Item it : list) {
            exist.put(it.url, it);
        }
        int added = 0;
        // 导入文件内部也可能有重复地址，用 LinkedHashSet 去重（保留首次出现）
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (Item in : incoming) {
            if (in.url == null || in.url.isEmpty() || in.url.startsWith("file:")) {
                continue;
            }
            if (!seen.add(in.url)) {
                continue;
            }
            Item old = exist.get(in.url);
            if (old != null) {
                // 已存在：仅补全标题和分组，不动图标与主页状态
                old.title = in.title == null || in.title.isEmpty() ? old.title : in.title;
                if (in.folder != null && !in.folder.isEmpty()) {
                    old.folder = in.folder;
                }
                continue;
            }
            Item it = new Item(in.url, in.title == null || in.title.isEmpty() ? in.url : in.title,
                    in.time > 0 ? in.time : System.currentTimeMillis());
            it.icon = in.icon == null ? "" : in.icon;
            it.home = false;
            it.folder = in.folder == null ? "" : in.folder;
            list.add(it);
            added++;
        }
        if (added > 0) {
            write(KEY_BOOKMARKS, list);
        }
        return added;
    }

    /** 编辑书签：可改名称、地址与图标，地址变化时按旧地址定位。 */
    public void updateBookmark(String oldUrl, String newUrl, String title, String icon) {
        if (newUrl == null || newUrl.isEmpty()) {
            return;
        }
        List<Item> list = bookmarks();
        boolean keepHome = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(oldUrl)) {
                keepHome = list.get(i).home;
                list.remove(i);
                break;
            }
        }
        Item it = new Item(newUrl, title == null || title.isEmpty() ? newUrl : title,
                System.currentTimeMillis());
        it.icon = icon == null ? "" : icon;
        it.home = keepHome;
        list.add(0, it);
        write(KEY_BOOKMARKS, list);
    }

    /** 设置书签是否显示在主页。 */
    public void setBookmarkHome(String url, boolean home) {
        List<Item> list = bookmarks();
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(url)) {
                list.get(i).home = home;
                changed = true;
                break;
            }
        }
        if (changed) {
            write(KEY_BOOKMARKS, list);
        }
    }

    public void removeBookmark(String url) {
        removeBookmarks(java.util.Collections.singleton(url));
    }

    /** 批量删除：只写一次，避免逐条删除时反复全量重写。 */
    public int removeBookmarks(java.util.Collection<String> urls) {
        if (urls == null || urls.isEmpty()) {
            return 0;
        }
        List<Item> list = bookmarks();
        int removed = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (urls.contains(list.get(i).url)) {
                list.remove(i);
                removed++;
            }
        }
        if (removed > 0) {
            write(KEY_BOOKMARKS, list);
        }
        return removed;
    }

    public List<Item> history() {
        return read(KEY_HISTORY);
    }

    public void addHistory(String url, String title) {
        if (url == null || url.isEmpty()
                || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            return;
        }
        List<Item> list = history();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).url.equals(url)) {
                list.remove(i);
                break;
            }
        }
        list.add(0, new Item(url, title == null || title.isEmpty() ? url : title,
                System.currentTimeMillis()));
        while (list.size() > HISTORY_MAX) {
            list.remove(list.size() - 1);
        }
        write(KEY_HISTORY, list);
    }

    public void clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply();
    }

    /** 网页模式：手机 / 电脑 / Win Chrome / 自定义。 */
    public static final String UA_MOBILE = "mobile";
    public static final String UA_DESKTOP = "desktop";
    public static final String UA_WIN_CHROME = "winchrome";
    public static final String UA_CUSTOM = "custom";

    public String uaMode() {
        String mode = prefs.getString(KEY_UA_MODE, UA_MOBILE);
        if (mode == null) {
            return UA_MOBILE;
        }
        return mode;
    }

    public void setUaMode(String mode) {
        prefs.edit().putString(KEY_UA_MODE, mode).apply();
    }

    public boolean uaAllowed(String mode) {
        return prefs.getBoolean(KEY_UA_ALLOW + mode, true);
    }

    public void setUaAllowed(String mode, boolean on) {
        prefs.edit().putBoolean(KEY_UA_ALLOW + mode, on).apply();
    }

    /** 自定义浏览器标识字符串，空串表示未设置（不参与循环）。 */
    public String customUa() {
        String v = prefs.getString(KEY_UA_CUSTOM, "");
        return v == null ? "" : v;
    }

    public void setCustomUa(String ua) {
        prefs.edit().putString(KEY_UA_CUSTOM, ua == null ? "" : ua).apply();
    }

    public int uaAllowedCount() {
        int n = 0;
        if (uaAllowed(UA_MOBILE)) {
            n++;
        }
        if (uaAllowed(UA_DESKTOP)) {
            n++;
        }
        if (uaAllowed(UA_WIN_CHROME)) {
            n++;
        }
        if (uaAllowed(UA_CUSTOM)) {
            n++;
        }
        return n;
    }

    /** 默认开启滑动自动隐藏；本次升级一次性切到开启（之后用户手动关闭不再被重置）。 */
    public boolean autoHide() {
        if (prefs.getInt(KEY_AUTO_HIDE_VER, 0) < 1) {
            android.content.SharedPreferences.Editor ed = prefs.edit().putInt(KEY_AUTO_HIDE_VER, 1);
            // 已开「滑动显示停手隐藏」的用户不动，两者互斥
            if (!prefs.getBoolean(KEY_SWIPE_SHOW_IDLE_HIDE, false)) {
                ed.putBoolean(KEY_AUTO_HIDE, true);
            }
            ed.apply();
        }
        return prefs.getBoolean(KEY_AUTO_HIDE, true);
    }

    public void setAutoHide(boolean on) {
        prefs.edit().putBoolean(KEY_AUTO_HIDE, on).putInt(KEY_AUTO_HIDE_VER, 1).apply();
    }

    /** 滑动显示停手隐藏：滑动时顶栏+底栏都显示，停手后都隐藏（与滑动自动隐藏互斥）。 */
    public boolean swipeShowIdleHide() {
        return prefs.getBoolean(KEY_SWIPE_SHOW_IDLE_HIDE, false);
    }

    public void setSwipeShowIdleHide(boolean on) {
        prefs.edit().putBoolean(KEY_SWIPE_SHOW_IDLE_HIDE, on).apply();
    }

    public boolean hideTop() {
        return prefs.getBoolean(KEY_HIDE_TOP, false);
    }

    public void setHideTop(boolean on) {
        prefs.edit().putBoolean(KEY_HIDE_TOP, on).apply();
    }

    public boolean hideBottom() {
        return prefs.getBoolean(KEY_HIDE_BOTTOM, false);
    }

    public void setHideBottom(boolean on) {
        prefs.edit().putBoolean(KEY_HIDE_BOTTOM, on).apply();
    }

    /** 胶囊不透明度 35~100，默认 90（即透明度 10%）。 */
    public int barAlpha() {
        return prefs.getInt(KEY_BAR_ALPHA, 90);
    }

    public void setBarAlpha(int value) {
        prefs.edit().putInt(KEY_BAR_ALPHA, Math.max(35, Math.min(100, value))).apply();
    }

    /** 胶囊位置模式。新 KEY 未设置时回退到旧 floatBars 布尔值做兼容。 */
    /** 默认胶囊位置：仅顶栏独立（顶栏占位、底栏压在网页上）。 */
    public static final String DEFAULT_BAR_MODE = BAR_PLACE_TOP;

    /**
     * 胶囊位置模式。
     * 未设置过时按旧 floatBars 布尔值兼容；本次版本把默认值改成「仅顶栏独立」，
     * 用 KEY_BAR_MODE_VER 做一次性迁移，保证老用户升级后也是新默认。
     */
    public String barMode() {
        String v = prefs.getString(KEY_BAR_MODE, "");
        boolean migratedDefault = prefs.getInt(KEY_BAR_MODE_VER, 0) >= 2;
        if (v == null || v.isEmpty()) {
            String migrated;
            if (prefs.contains(KEY_FLOAT_BARS)) {
                migrated = prefs.getBoolean(KEY_FLOAT_BARS, true) ? BAR_FLOAT_BOTH : BAR_PLACE_BOTH;
            } else {
                migrated = DEFAULT_BAR_MODE;
            }
            v = migrated;
            prefs.edit().putString(KEY_BAR_MODE, migrated).remove(KEY_FLOAT_BARS).apply();
        }
        if (!migratedDefault) {
            // 一次性把默认模式切到「仅顶栏独立」
            v = DEFAULT_BAR_MODE;
            prefs.edit().putString(KEY_BAR_MODE, v).putInt(KEY_BAR_MODE_VER, 2).apply();
        }
        return v;
    }

    public void setBarMode(String mode) {
        prefs.edit().putString(KEY_BAR_MODE, mode).putInt(KEY_BAR_MODE_VER, 2).apply();
    }

    /** 兼容调用：顶/底都悬浮。已废弃，用 barMode() 替代。 */
    @Deprecated
    public boolean floatBars() {
        return BAR_FLOAT_BOTH.equals(barMode());
    }

    @Deprecated
    public void setFloatBars(boolean on) {
        setBarMode(on ? BAR_FLOAT_BOTH : BAR_PLACE_BOTH);
    }

    /** 顶栏是否占位（不是悬浮）。 */
    public boolean topBarPlaced() {
        return BAR_PLACE_BOTH.equals(barMode()) || BAR_PLACE_TOP.equals(barMode());
    }

    /** 底栏是否占位。 */
    public boolean bottomBarPlaced() {
        return BAR_PLACE_BOTH.equals(barMode());
    }

    /** 自定义主页地址，空串表示使用内置主页。 */
    public String homeUrl() {
        return prefs.getString(KEY_HOME_URL, "");
    }

    public void setHomeUrl(String url) {
        prefs.edit().putString(KEY_HOME_URL, url == null ? "" : url).apply();
    }

    // ---------------- 油猴脚本 ----------------

    public List<UserScripts.Script> scripts() {
        List<UserScripts.Script> list = new ArrayList<>();
        String raw = prefs.getString(KEY_SCRIPTS, "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                UserScripts.Script s = new UserScripts.Script();
                s.id = o.optString("id", "");
                s.name = o.optString("name", "未命名脚本");
                s.code = o.optString("code", "");
                s.enabled = o.optBoolean("enabled", true);
                JSONArray m = o.optJSONArray("match");
                if (m != null) {
                    for (int j = 0; j < m.length(); j++) {
                        String v = m.optString(j, "");
                        if (!v.isEmpty()) {
                            s.matches.add(v);
                        }
                    }
                }
                JSONArray ex = o.optJSONArray("exclude");
                if (ex != null) {
                    for (int j = 0; j < ex.length(); j++) {
                        String v = ex.optString(j, "");
                        if (!v.isEmpty()) {
                            s.excludes.add(v);
                        }
                    }
                }
                if (s.matches.isEmpty()) {
                    s.matches.add("*://*/*");
                }
                if (!s.id.isEmpty()) {
                    list.add(s);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public void saveScripts(List<UserScripts.Script> list) {
        JSONArray arr = new JSONArray();
        for (UserScripts.Script s : list) {
            arr.put(UserScripts.toJson(s));
        }
        prefs.edit().putString(KEY_SCRIPTS, arr.toString()).apply();
    }

    public void addScript(UserScripts.Script s) {
        List<UserScripts.Script> list = scripts();
        list.add(0, s);
        saveScripts(list);
    }

    public void removeScript(String id) {
        List<UserScripts.Script> list = scripts();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                list.remove(i);
                break;
            }
        }
        saveScripts(list);
    }

    public void setScriptEnabled(String id, boolean on) {
        List<UserScripts.Script> list = scripts();
        for (UserScripts.Script s : list) {
            if (s.id.equals(id)) {
                s.enabled = on;
                break;
            }
        }
        saveScripts(list);
    }

    public int enabledScriptCount() {
        int n = 0;
        for (UserScripts.Script s : scripts()) {
            if (s.enabled) {
                n++;
            }
        }
        return n;
    }

    // ---------------- WebDAV ----------------

    /** 无痕模式：不记录历史，退出时清理缓存与 Cookie。 */
    public boolean incognito() {
        return prefs.getBoolean(KEY_INCOGNITO, false);
    }

    public void setIncognito(boolean on) {
        prefs.edit().putBoolean(KEY_INCOGNITO, on).apply();
    }

    /** 启动时恢复上次关闭的网页。 */
    public boolean restoreLast() {
        return prefs.getBoolean(KEY_RESTORE_LAST, false);
    }

    public void setRestoreLast(boolean on) {
        prefs.edit().putBoolean(KEY_RESTORE_LAST, on).apply();
    }

    public String lastPage() {
        String url = prefs.getString(KEY_LAST_PAGE, "");
        return url == null ? "" : url;
    }

    public void setLastPage(String url) {
        prefs.edit().putString(KEY_LAST_PAGE, url == null ? "" : url).apply();
    }

    public String downloadMode() {
        String mode = prefs.getString(KEY_DOWNLOAD_MODE, DOWNLOAD_INTERNAL);
        return DOWNLOAD_SYSTEM.equals(mode) ? DOWNLOAD_SYSTEM : DOWNLOAD_INTERNAL;
    }

    public void setDownloadMode(String mode) {
        prefs.edit().putString(KEY_DOWNLOAD_MODE,
                DOWNLOAD_SYSTEM.equals(mode) ? DOWNLOAD_SYSTEM : DOWNLOAD_INTERNAL).apply();
    }

    /** 搜索引擎：内置 key，或 custom 使用自定义名称与模板。 */
    public String searchEngine() {
        String v = prefs.getString(KEY_SEARCH_ENGINE, SEARCH_DEFAULT);
        return v == null || v.isEmpty() ? SEARCH_DEFAULT : v;
    }

    public void setSearchEngine(String key) {
        prefs.edit().putString(KEY_SEARCH_ENGINE, key == null ? SEARCH_DEFAULT : key).apply();
    }

    public String customSearchName() {
        String v = prefs.getString(KEY_SEARCH_CUSTOM_NAME, "");
        return v == null ? "" : v;
    }

    public void setCustomSearchName(String name) {
        prefs.edit().putString(KEY_SEARCH_CUSTOM_NAME, name == null ? "" : name).apply();
    }

    /** 自定义搜索地址模板，用 %s 表示关键词，也可直接作为前缀。 */
    public String customSearchUrl() {
        String v = prefs.getString(KEY_SEARCH_CUSTOM_URL, "");
        return v == null ? "" : v;
    }

    public void setCustomSearchUrl(String url) {
        prefs.edit().putString(KEY_SEARCH_CUSTOM_URL, url == null ? "" : url).apply();
    }

    public String themeMode() {
        String mode = prefs.getString(KEY_THEME_MODE, THEME_SYSTEM);
        if (THEME_LIGHT.equals(mode) || THEME_DARK.equals(mode)) {
            return mode;
        }
        return THEME_SYSTEM;
    }

    public void setThemeMode(String mode) {
        prefs.edit().putString(KEY_THEME_MODE, mode == null ? THEME_SYSTEM : mode).apply();
    }

    /** 底栏 5 个槽位的功能标识，默认主页/书签/网页切换/视频探测/菜单。 */
    public String dockAction(int slot) {
        if (slot < 0 || slot >= DOCK_DEFAULTS.length) {
            return "menu";
        }
        String raw = prefs.getString(KEY_DOCK_ACTIONS, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONObject o = new JSONObject(raw);
                String v = o.optString(String.valueOf(slot), "");
                if (!v.isEmpty()) {
                    return v;
                }
            } catch (Exception ignored) {
            }
        }
        return DOCK_DEFAULTS[slot];
    }

    public void setDockAction(int slot, String action) {
        if (slot < 0 || slot >= DOCK_DEFAULTS.length) {
            return;
        }
        putAction(KEY_DOCK_ACTIONS, slot, action == null ? DOCK_DEFAULTS[slot] : action);
    }

    /** 底栏按钮数量，默认 6 个，最多 8 个。 */
    public int dockCount() {
        return Math.max(3, Math.min(8, prefs.getInt(KEY_DOCK_COUNT, 6)));
    }

    public void setDockCount(int count) {
        prefs.edit().putInt(KEY_DOCK_COUNT, Math.max(3, Math.min(8, count))).apply();
    }

    /** 顶栏左侧两个可自定义按钮，默认收藏本页与历史记录。 */
    public String topAction(int slot) {
        if (slot < 0 || slot >= TOP_DEFAULTS.length) {
            return "menu";
        }
        String raw = prefs.getString(KEY_TOP_ACTIONS, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                String v = new JSONObject(raw).optString(String.valueOf(slot), "");
                if (!v.isEmpty()) {
                    return v;
                }
            } catch (Exception ignored) {
            }
        }
        return TOP_DEFAULTS[slot];
    }

    public void setTopAction(int slot, String action) {
        if (slot < 0 || slot >= TOP_DEFAULTS.length) {
            return;
        }
        putAction(KEY_TOP_ACTIONS, slot, action == null ? TOP_DEFAULTS[slot] : action);
    }

    /** 顶栏每侧胶囊数量，0~3，默认每侧 1 个（左新建标签、右菜单）。 */
    public int topPerSide() {
        return Math.max(0, Math.min(3, prefs.getInt(KEY_TOP_PER_SIDE, 1)));
    }

    public void setTopPerSide(int count) {
        prefs.edit().putInt(KEY_TOP_PER_SIDE, Math.max(0, Math.min(3, count))).apply();
    }

    private void putAction(String key, int slot, String action) {
        JSONObject o = new JSONObject();
        String raw = prefs.getString(key, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                o = new JSONObject(raw);
            } catch (Exception ignored) {
            }
        }
        try {
            o.put(String.valueOf(slot), action);
        } catch (Exception ignored) {
        }
        prefs.edit().putString(key, o.toString()).apply();
    }

    public String davUrl() {
        return prefs.getString(KEY_DAV_URL, "");
    }

    public void setDavUrl(String url) {
        prefs.edit().putString(KEY_DAV_URL, url == null ? "" : url).apply();
    }

    public String davUser() {
        return prefs.getString(KEY_DAV_USER, "");
    }

    public void setDavUser(String user) {
        prefs.edit().putString(KEY_DAV_USER, user == null ? "" : user).apply();
    }

    public String davPass() {
        return prefs.getString(KEY_DAV_PASS, "");
    }

    public void setDavPass(String pass) {
        prefs.edit().putString(KEY_DAV_PASS, pass == null ? "" : pass).apply();
    }

    /** 自动同步：启动时合并云端数据，书签/历史变化后自动上传。 */
    public boolean davAuto() {
        return prefs.getBoolean(KEY_DAV_AUTO, false);
    }

    public void setDavAuto(boolean on) {
        prefs.edit().putBoolean(KEY_DAV_AUTO, on).apply();
    }

    /** 复制链接提示：复制后底部提示打开链接或直接搜索。 */
    public boolean clipTip() {
        return prefs.getBoolean(KEY_CLIP_TIP, true);
    }

    public void setClipTip(boolean on) {
        prefs.edit().putBoolean(KEY_CLIP_TIP, on).apply();
    }

    /** 主页底部「长按底栏按钮」提示条是否已被「不再提醒」隐藏。 */
    public boolean homeTipBarHidden() {
        return prefs.getBoolean(KEY_TIP_BAR_HIDDEN, false);
    }

    public void setHomeTipBarHidden(boolean hidden) {
        prefs.edit().putBoolean(KEY_TIP_BAR_HIDDEN, hidden).apply();
    }

    /** 默认显示网页名称；本次升级一次性切到名称（之后用户手改不再被重置）。 */
    public String addressMode() {
        if (prefs.getInt(KEY_ADDRESS_MODE_VER, 0) < 1) {
            prefs.edit().putString(KEY_ADDRESS_MODE, ADDRESS_TITLE)
                    .putInt(KEY_ADDRESS_MODE_VER, 1).apply();
        }
        return ADDRESS_TITLE.equals(prefs.getString(KEY_ADDRESS_MODE, ADDRESS_TITLE))
                ? ADDRESS_TITLE : ADDRESS_URL;
    }

    public void setAddressMode(String mode) {
        prefs.edit().putString(KEY_ADDRESS_MODE,
                        ADDRESS_TITLE.equals(mode) ? ADDRESS_TITLE : ADDRESS_URL)
                .putInt(KEY_ADDRESS_MODE_VER, 1).apply();
    }

    /** 网页字体缩放百分比，50~200，默认 100。 */
    public int fontSize() {
        return Math.max(50, Math.min(200, prefs.getInt(KEY_FONT_SIZE, 100)));
    }

    public void setFontSize(int percent) {
        prefs.edit().putInt(KEY_FONT_SIZE, Math.max(50, Math.min(200, percent))).apply();
    }

    /** 自动检查更新时不再提醒的版本号（用户点了「本版本不提醒」）。 */
    public String updateSkipVersion() {
        return prefs.getString(KEY_UPDATE_SKIP, "");
    }

    public void setUpdateSkipVersion(String ver) {
        prefs.edit().putString(KEY_UPDATE_SKIP, ver == null ? "" : ver).apply();
    }

    /** 导出书签、历史、主页与脚本为 JSON，用于 WebDAV 备份。 */
    public String exportJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("version", 1);
            root.put("home", homeUrl());
            root.put("bookmarks", toArray(bookmarks()));
            root.put("history", toArray(history()));
            JSONArray arr = new JSONArray();
            for (UserScripts.Script s : scripts()) {
                arr.put(UserScripts.toJson(s));
            }
            root.put("scripts", arr);
            // 标记的广告规则一起走备份，换机/多端不用重新标一遍
            root.put("adRules", AdBlocker.exportRules(app));
        } catch (Exception ignored) {
        }
        return root.toString();
    }

    private JSONArray toArray(List<Item> list) {
        JSONArray arr = new JSONArray();
        for (Item it : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("u", it.url);
                o.put("t", it.title);
                o.put("time", it.time);
                if (it.icon != null && !it.icon.isEmpty()) {
                    o.put("i", it.icon);
                }
                o.put("h", it.home ? 1 : 0);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }

    /** 合并云端备份：书签/历史按地址去重，主页取云端，脚本按名称去重。 */
    public void importJson(String raw) {
        try {
            JSONObject root = new JSONObject(raw);
            List<Item> remoteBookmarks = parseItems(root.optJSONArray("bookmarks"));
            List<Item> remoteHistory = parseItems(root.optJSONArray("history"));
            mergeItems(KEY_BOOKMARKS, remoteBookmarks, false);
            mergeItems(KEY_HISTORY, remoteHistory, true);
            String home = root.optString("home", "");
            if (home != null && !home.isEmpty()) {
                setHomeUrl(home);
            }
            List<UserScripts.Script> local = scripts();
            JSONArray arr = root.optJSONArray("scripts");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    String name = o.optString("name", "");
                    boolean exists = false;
                    for (UserScripts.Script s : local) {
                        if (s.name.equals(name)) {
                            exists = true;
                            break;
                        }
                    }
                    if (exists) {
                        continue;
                    }
                    UserScripts.Script s = new UserScripts.Script();
                    s.id = o.optString("id", "");
                    s.name = name.isEmpty() ? "未命名脚本" : name;
                    s.code = o.optString("code", "");
                    s.enabled = o.optBoolean("enabled", true);
                    JSONArray m = o.optJSONArray("match");
                    if (m != null) {
                        for (int j = 0; j < m.length(); j++) {
                            String v = m.optString(j, "");
                            if (!v.isEmpty()) {
                                s.matches.add(v);
                            }
                        }
                    }
                    if (s.matches.isEmpty()) {
                        s.matches.add("*://*/*");
                    }
                    if (s.id.isEmpty()) {
                        s.id = "remote" + i + "_" + Math.abs(s.name.hashCode());
                    }
                    local.add(s);
                }
                saveScripts(local);
            }
            JSONObject remoteAdRules = root.optJSONObject("adRules");
            if (remoteAdRules != null) {
                AdBlocker.mergeRules(app, remoteAdRules);
            }
        } catch (Exception ignored) {
        }
    }

    private List<Item> parseItems(JSONArray arr) {
        List<Item> list = new ArrayList<>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String url = o.optString("u", "");
            if (url.isEmpty()) {
                continue;
            }
            Item it = new Item(url, o.optString("t", url), o.optLong("time", 0));
            it.icon = o.optString("i", "");
            it.home = o.optInt("h", 1) != 0;
            list.add(it);
        }
        return list;
    }

    private void mergeItems(String key, List<Item> remote, boolean limitHistory) {
        List<Item> local = read(key);
        for (Item it : remote) {
            boolean exists = false;
            for (Item l : local) {
                if (l.url.equals(it.url)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                local.add(it);
            }
        }
        local.sort((a, b) -> Long.compare(b.time, a.time));
        if (limitHistory) {
            while (local.size() > HISTORY_MAX) {
                local.remove(local.size() - 1);
            }
        }
        write(key, local);
    }
}
