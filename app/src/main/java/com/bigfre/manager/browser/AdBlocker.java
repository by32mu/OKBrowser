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

    /** 常见广告、联盟、统计域名（后缀匹配）。 */
    private static final String[] BLOCK_HOSTS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "amazon-adsystem.com", "adnxs.com", "criteo.com",
            "taboola.com", "outbrain.com", "moatads.com", "scorecardresearch.com",
            "2mdn.net", "adcolony.com", "applovin.com", "vungle.com", "chartboost.com",
            "inmobi.com", "startapp.com", "mopub.com", "unityads.unity3d.com",
            "talkingdata.com", "umeng.com", "umeng.co", "cnzz.com", "mmstat.com",
            "tanx.com", "alimama.com", "pos.baidu.com", "cpro.baidustatic.com",
            "mobads.baidu.com", "afd.baidu.com", "eclick.baidu.com", "union.baidu.com",
            "hm.baidu.com", "gdt.qq.com", "e.qq.com", "adsmind.gdtimg.com",
            "pangolin-sdk-toutiao.com", "pglstatp-toutiao.com",
            "admaster.com.cn", "miaozhen.com", "ipinyou.com", "mediav.com",
            "irs01.com", "adview.cn", "umtrack.com"
    };

    /** 跨站通用的广告路径特征。 */
    private static final String[] BLOCK_PATHS = {
            "/adserver/", "/gampad/", "/adservice/", "/popunder", "advertisement",
            "/ad_banner", "/adsense/", "/ad_click", "banner_ad"
    };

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
        return false;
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
