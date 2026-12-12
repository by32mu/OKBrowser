package com.bigfre.manager.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 广告拦截：内置常见广告/统计域名与路径规则；
 * 用户点选标记的隐藏规则按站点存进偏好，下次打开同域名自动注入隐藏样式。
 */
public final class AdBlocker {

    private static final String KEY_ENABLED = "lb_ad_enabled";
    private static final String KEY_RULES = "lb_ad_rules";
    /** 用户自定义拦截规则：每行一条，域名或网址片段。 */
    private static final String KEY_CUSTOM = "lb_ad_custom";
    /** 订阅源地址：每行一个。 */
    private static final String KEY_SUBS = "lb_ad_subs";
    /** 订阅源拉取结果：{url:{"t":更新时间,"r":"规则\n规则"}}。 */
    private static final String KEY_SUB_DATA = "lb_ad_sub_data";
    /** 所有订阅规则拼成的匹配串，供 shouldBlock 快速判断。 */
    private static final String KEY_SUB_RULES = "lb_ad_sub_rules";
    /** 自定义规则总量上限，避免订阅太大拖慢匹配。 */
    private static final int MAX_CUSTOM = 3000;

    /** 常见广告、联盟、统计域名（后缀匹配）。 */
    private static final String[] BLOCK_HOSTS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "amazon-adsystem.com", "adnxs.com", "criteo.com",
            "taboola.com", "outbrain.com", "moatads.com", "scorecardresearch.com",
            "2mdn.net", "adcolony.com", "applovin.com", "vungle.com", "chartboost.com",
            "inmobi.com", "startapp.com", "mopub.com", "unityads.unity3d.com",
            "talkingdata.com", "umeng.com", "umeng.co", "umengcloud.com",
            "cnzz.com", "cnzz.net", "mmstat.com", "51.la", "jiathis.com",
            "tanx.com", "alimama.com", "pos.baidu.com", "cpro.baidustatic.com",
            "mobads.baidu.com", "afd.baidu.com", "eclick.baidu.com", "union.baidu.com",
            "hm.baidu.com", "ubmcmm.baidustatic.com", "gdt.qq.com", "e.qq.com",
            "adsmind.gdtimg.com", "iad.g.163.com", "g.163.com",
            "pangolin-sdk-toutiao.com", "pglstatp-toutiao.com",
            "admaster.com.cn", "miaozhen.com", "ipinyou.com", "mediav.com",
            "irs01.com", "adview.cn", "umtrack.com",
            "adsrvr.org", "rubiconproject.com", "pubmatic.com", "openx.net",
            "smartadserver.com", "serving-sys.com", "adsafeprotected.com",
            "adform.net", "teads.tv", "adroll.com", "quantserve.com",
            "media.net", "revcontent.com", "mgid.com", "zergnet.com",
            "popads.net", "popcash.net", "propellerads.com", "onclickads.net",
            "adsterra.com", "hilltopads.net", "exoclick.com", "juicyads.com",
            "adnium.com", "trafficjunky.net", "advertising.com", "adtech.de",
            "hotjar.com", "clarity.ms", "growingio.com", "ads.yahoo.com"
    };

    /** 跨站通用的广告路径特征。 */
    private static final String[] BLOCK_PATHS = {
            "/adserver/", "/gampad/", "/adservice/", "/popunder", "advertisement",
            "/ad_banner", "/adsense/", "/ad_click", "banner_ad",
            "/adsbygoogle.js", "/pagead/", "/adframe", "/ad_iframe", "/ads/",
            "/adx/", "/advert/", "/advertisement/", "/banner_ad/", "/popup_ad",
            "/popads", "/ad_float", "/float_ad", "/sponsor_ad", "/ad_bottom",
            "/ad_top", "/ad_nav"
    };

    /**
     * 内置通用隐藏样式：只匹配明确的广告容器与广告位，
     * 不用 [class*="ad"] 这类宽泛选择器，避免误伤正常内容。
     */
    public static final String GENERIC_CSS =
            "ins.adsbygoogle,.adsbygoogle{display:none !important;}\n"
            + "iframe[src*=\"googlesyndication.com\"],iframe[src*=\"doubleclick.net\"],"
            + "iframe[src*=\"cpro.baidustatic.com\"],iframe[src*=\"pos.baidu.com\"],"
            + "iframe[src*=\"tanx.com\"],iframe[id^=\"iframeu\"]{display:none !important;}\n"
            + "[id^=\"BAIDU_SSP\"],[id^=\"div-gpt-ad\"],[id^=\"ad_\"],[id^=\"ad-\"],[id^=\"ads_\"]"
            + "{display:none !important;}\n"
            + ".ad-container,.ad-wrapper,.ad-holder,.ad-slot,.ad-unit,.ad-banner,"
            + ".ad-placeholder,.ad-box,.ad-float,.float-ad,.popup-ad,.ad-frame,"
            + ".ec_ad,.gg-insert-ad,.advert-box,.ads-container,.advertisement-box"
            + "{display:none !important;}";


    private AdBlocker() {
    }

    public static boolean enabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_ENABLED, on).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(BrowserStore.PREFS, Context.MODE_PRIVATE);
    }

    /** 供 shouldInterceptRequest（后台线程）调用：只做只读判断，不触碰 JSON 规则表。 */
    public static boolean shouldBlock(Context c, String url) {
        if (url == null || !enabled(c)) {
            return false;
        }
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        String host = Uri.parse(url).getHost();
        if (host != null) {
            host = host.toLowerCase();
            for (String b : BLOCK_HOSTS) {
                if (host.equals(b) || host.endsWith("." + b)) {
                    return true;
                }
            }
        }
        for (String p : BLOCK_PATHS) {
            if (lower.contains(p)) {
                return true;
            }
        }
        // 用户自定义 + 订阅规则：填域名或网址片段，命中即拦
        if (matchAny(prefs(c).getString(KEY_CUSTOM, ""), lower)) {
            return true;
        }
        return matchAny(prefs(c).getString(KEY_SUB_RULES, ""), lower);
    }

    /** 逐行匹配规则片段，命中任意一条即返回 true。 */
    private static boolean matchAny(String raw, String lower) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        for (String s : raw.split("\n")) {
            s = s.trim().toLowerCase();
            if (s.length() > 1 && lower.contains(s)) {
                return true;
            }
        }
        return false;
    }

    // ---------------- 用户自定义拦截规则 ----------------

    public static List<String> customRules(Context c) {
        List<String> list = new ArrayList<>();
        String raw = prefs(c).getString(KEY_CUSTOM, "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String s : raw.split("\n")) {
            String r = s.trim();
            if (!r.isEmpty() && !list.contains(r)) {
                list.add(r);
            }
        }
        return list;
    }

    public static void addCustomRule(Context c, String rule) {
        if (rule == null) {
            return;
        }
        String r = rule.trim();
        if (r.isEmpty()) {
            return;
        }
        List<String> list = customRules(c);
        if (list.contains(r)) {
            return;
        }
        list.add(r);
        saveCustom(c, list);
    }

    public static void removeCustomRule(Context c, String rule) {
        List<String> list = customRules(c);
        if (list.remove(rule)) {
            saveCustom(c, list);
        }
    }

    private static void saveCustom(Context c, List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        prefs(c).edit().putString(KEY_CUSTOM, sb.toString()).apply();
    }

    /** 批量合并规则（导入源码 / 订阅），返回新增条数。 */
    public static int mergeCustom(Context c, List<String> rules) {
        if (rules == null || rules.isEmpty()) {
            return 0;
        }
        List<String> cur = customRules(c);
        int added = 0;
        for (String r : rules) {
            String v = r == null ? "" : r.trim();
            if (v.isEmpty() || cur.contains(v)) {
                continue;
            }
            cur.add(v);
            added++;
            if (cur.size() >= MAX_CUSTOM) {
                break;
            }
        }
        if (added > 0) {
            saveCustom(c, cur);
        }
        return added;
    }

    /**
     * 把规则源码解析成可匹配的片段：兼容纯域名列表、hosts、
     * AdBlock（||domain^ / @@ / ## 元素隐藏）、JSON 字符串数组。
     */
    public static List<String> parseSource(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String body = text.trim();
        if (body.startsWith("[") || body.startsWith("{")) {
            try {
                JSONArray arr = body.startsWith("[") ? new JSONArray(body) : null;
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        addFragment(out, arr.optString(i, ""));
                    }
                    if (!out.isEmpty()) {
                        return out;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        for (String raw : body.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("#")
                    || line.startsWith("[") || line.startsWith("@@") || line.contains("##")) {
                continue;
            }
            // hosts 格式：0.0.0.0 ads.example.com
            String[] parts = line.split("\\s+");
            if (parts.length >= 2 && (parts[0].equals("0.0.0.0")
                    || parts[0].equals("127.0.0.1") || parts[0].equals("::1"))) {
                addFragment(out, parts[1]);
                continue;
            }
            String v = line;
            if (v.startsWith("|")) {
                v = v.replaceFirst("^\\|+", "");
            }
            // 去掉 $third-party 这类选项
            int dollar = v.indexOf('$');
            if (dollar > 0) {
                v = v.substring(0, dollar);
            }
            v = v.replace("^", "").replace("*", "");
            if (v.length() > 2 && v.startsWith("/") && v.endsWith("/")) {
                continue; // 正则规则不支持
            }
            addFragment(out, v);
        }
        return out;
    }

    private static void addFragment(List<String> out, String raw) {
        String v = raw == null ? "" : raw.trim().toLowerCase();
        if (v.length() < 4 || v.contains(" ") || v.endsWith("=")) {
            return;
        }
        if (!out.contains(v)) {
            out.add(v);
        }
    }

    // ---------------- 订阅源 ----------------

    public static List<String> subs(Context c) {
        List<String> list = new ArrayList<>();
        String raw = prefs(c).getString(KEY_SUBS, "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String s : raw.split("\n")) {
            String v = s.trim();
            if (!v.isEmpty() && !list.contains(v)) {
                list.add(v);
            }
        }
        return list;
    }

    public static void addSub(Context c, String url) {
        if (url == null || url.trim().isEmpty()) {
            return;
        }
        String v = url.trim();
        List<String> list = subs(c);
        if (!list.contains(v)) {
            list.add(v);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        prefs(c).edit().putString(KEY_SUBS, sb.toString()).apply();
    }

    public static void removeSub(Context c, String url) {
        List<String> list = subs(c);
        list.remove(url);
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        JSONObject data = readSubData(c);
        data.remove(url);
        prefs(c).edit().putString(KEY_SUBS, sb.toString())
                .putString(KEY_SUB_DATA, data.toString()).apply();
        rebuildSubRules(c);
    }

    private static JSONObject readSubData(Context c) {
        try {
            return new JSONObject(prefs(c).getString(KEY_SUB_DATA, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** 保存某个订阅拉取到的规则，同时刷新合并缓存。 */
    public static void saveSubRules(Context c, String url, List<String> rules) {
        StringBuilder sb = new StringBuilder();
        for (String r : rules) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(r);
        }
        JSONObject data = readSubData(c);
        try {
            JSONObject item = new JSONObject();
            item.put("t", System.currentTimeMillis());
            item.put("r", sb.toString());
            data.put(url, item);
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString(KEY_SUB_DATA, data.toString()).apply();
        rebuildSubRules(c);
    }

    public static int subRuleCount(Context c, String url) {
        JSONObject item = readSubData(c).optJSONObject(url);
        String body = item == null ? "" : item.optString("r", "");
        if (body.isEmpty()) {
            return 0;
        }
        int n = 0;
        for (String s : body.split("\n")) {
            if (!s.trim().isEmpty()) {
                n++;
            }
        }
        return n;
    }

    public static long subUpdated(Context c, String url) {
        JSONObject item = readSubData(c).optJSONObject(url);
        return item == null ? 0L : item.optLong("t", 0L);
    }

    /** 所有订阅的规则条数合计。 */
    public static int totalSubRules(Context c) {
        int n = 0;
        for (String url : subs(c)) {
            n += subRuleCount(c, url);
        }
        return n;
    }

    private static void rebuildSubRules(Context c) {
        JSONObject data = readSubData(c);
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = data.keys();
        while (it.hasNext()) {
            String key = it.next();
            JSONObject item = data.optJSONObject(key);
            String body = item == null ? "" : item.optString("r", "");
            if (body.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(body);
        }
        prefs(c).edit().putString(KEY_SUB_RULES, sb.toString()).apply();
    }


    public static String hostListJson() {
        JSONArray arr = new JSONArray();
        for (String h : BLOCK_HOSTS) {
            arr.put(h);
        }
        return arr.toString();
    }

    // ---------------- 用户标记规则 ----------------

    private static JSONObject readRules(Context c) {
        try {
            return new JSONObject(prefs(c).getString(KEY_RULES, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void saveRules(Context c, JSONObject obj) {
        prefs(c).edit().putString(KEY_RULES, obj.toString()).apply();
    }

    public static List<String> rulesFor(Context c, String host) {
        List<String> list = new ArrayList<>();
        if (host == null) {
            return list;
        }
        JSONArray arr = readRules(c).optJSONArray(host);
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "");
            if (!s.isEmpty()) {
                list.add(s);
            }
        }
        return list;
    }

    public static void addRule(Context c, String host, String selector) {
        if (host == null || selector == null || selector.trim().isEmpty()) {
            return;
        }
        JSONObject all = readRules(c);
        JSONArray arr = all.optJSONArray(host);
        if (arr == null) {
            arr = new JSONArray();
        }
        for (int i = 0; i < arr.length(); i++) {
            if (selector.equals(arr.optString(i))) {
                return;
            }
        }
        arr.put(selector);
        try {
            all.put(host, arr);
        } catch (Exception ignored) {
        }
        saveRules(c, all);
    }

    public static void removeRule(Context c, String host, String selector) {
        JSONObject all = readRules(c);
        JSONArray arr = all.optJSONArray(host);
        if (arr == null) {
            return;
        }
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "");
            if (!s.isEmpty() && !s.equals(selector)) {
                next.put(s);
            }
        }
        try {
            if (next.length() == 0) {
                all.remove(host);
            } else {
                all.put(host, next);
            }
        } catch (Exception ignored) {
        }
        saveRules(c, all);
    }

    public static void clearHost(Context c, String host) {
        JSONObject all = readRules(c);
        all.remove(host);
        saveRules(c, all);
    }

    /** 清空所有站点的标记规则。 */
    public static void clearAll(Context c) {
        saveRules(c, new JSONObject());
    }

    public static int totalRuleCount(Context c) {
        JSONObject all = readRules(c);
        int n = 0;
        Iterator<String> it = all.keys();
        while (it.hasNext()) {
            JSONArray arr = all.optJSONArray(it.next());
            if (arr != null) {
                n += arr.length();
            }
        }
        return n;
    }

    /** 生成注入页面用的 CSS：多条规则合成一份样式表。 */
    public static String cssFor(Context c, String host) {
        List<String> rules = rulesFor(c, host);
        if (rules.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : rules) {
            sb.append(s).append("{display:none !important;}\n");
        }
        return sb.toString();
    }

    /** 导出全部标记规则（{域名:[选择器]}），供 WebDAV 备份。 */
    public static JSONObject exportRules(Context c) {
        return readRules(c);
    }

    /**
     * 合并云端规则：同一域名下的选择器取并集，本地已有规则保留。
     * @return 新加入的选择器数量
     */
    public static int mergeRules(Context c, JSONObject remote) {
        if (remote == null) {
            return 0;
        }
        JSONObject all = readRules(c);
        int added = 0;
        Iterator<String> hosts = remote.keys();
        while (hosts.hasNext()) {
            String host = hosts.next();
            JSONArray incoming = remote.optJSONArray(host);
            if (incoming == null) {
                continue;
            }
            JSONArray cur = all.optJSONArray(host);
            if (cur == null) {
                cur = new JSONArray();
            }
            boolean changed = false;
            for (int i = 0; i < incoming.length(); i++) {
                String selector = incoming.optString(i, "");
                if (selector.isEmpty()) {
                    continue;
                }
                boolean exists = false;
                for (int j = 0; j < cur.length(); j++) {
                    if (selector.equals(cur.optString(j))) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    cur.put(selector);
                    changed = true;
                    added++;
                }
            }
            if (changed) {
                try {
                    all.put(host, cur);
                } catch (Exception ignored) {
                }
            }
        }
        if (added > 0) {
            saveRules(c, all);
        }
        return added;
    }
}
