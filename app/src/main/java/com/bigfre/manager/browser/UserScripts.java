package com.bigfre.manager.browser;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 油猴（UserScript）脚本解析、URL 匹配与注入脚本生成。
 * 只做 WebView 能实现的部分：GM_* 基础 API + 页面脚本注入，不支持 Chrome 扩展。
 */
final class UserScripts {

    static final class Script {
        String id = "";
        String name = "未命名脚本";
        List<String> matches = new ArrayList<>();
        List<String> excludes = new ArrayList<>();
        String code = "";
        boolean enabled = true;

        String matchSummary() {
            if (matches.isEmpty()) {
                return "未设置匹配地址";
            }
            if (matches.size() == 1) {
                return matches.get(0);
            }
            return matches.get(0) + " 等 " + matches.size() + " 条";
        }
    }

    private static final Pattern HEADER = Pattern.compile(
            "==UserScript==([\\s\\S]*?)==/UserScript==");

    static Script parse(String text, String fallbackName) {
        Script s = new Script();
        s.id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        s.name = fallbackName == null || fallbackName.isEmpty() ? "未命名脚本" : fallbackName;
        s.code = text == null ? "" : text;
        if (text == null || text.isEmpty()) {
            return s;
        }
        Matcher m = HEADER.matcher(text);
        if (m.find()) {
            String[] lines = m.group(1).split("\n");
            for (String line : lines) {
                String v = line.trim();
                if (!v.startsWith("@")) {
                    continue;
                }
                int sp = v.indexOf(' ');
                if (sp <= 0) {
                    continue;
                }
                String key = v.substring(1, sp).trim().toLowerCase();
                String value = v.substring(sp + 1).trim();
                if (value.isEmpty()) {
                    continue;
                }
                switch (key) {
                    case "name":
                        s.name = value;
                        break;
                    case "match":
                    case "include":
                        s.matches.add(value);
                        break;
                    case "exclude":
                        s.excludes.add(value);
                        break;
                    default:
                        break;
                }
            }
        }
        if (s.matches.isEmpty()) {
            s.matches.add("*://*/*");
        }
        return s;
    }

    static boolean appliesTo(Script s, String url) {
        if (s == null || !s.enabled || url == null || url.isEmpty()) {
            return false;
        }
        for (String rule : s.excludes) {
            if (ruleMatches(rule, url)) {
                return false;
            }
        }
        for (String rule : s.matches) {
            if (ruleMatches(rule, url)) {
                return true;
            }
        }
        return false;
    }

    private static boolean ruleMatches(String rule, String url) {
        if (rule == null) {
            return false;
        }
        String r = rule.trim();
        if (r.isEmpty()) {
            return false;
        }
        try {
            if (r.length() > 2 && r.startsWith("/") && r.endsWith("/")) {
                return Pattern.compile(r.substring(1, r.length() - 1)).matcher(url).find();
            }
            if (r.contains("*")) {
                return Pattern.compile(wildcardToRegex(r)).matcher(url).find();
            }
            return url.contains(r);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String wildcardToRegex(String p) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '*') {
                sb.append(".*");
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.toString();
    }

    private static final String PRELUDE = "(function(){"
            + "if(window.__lbGmInit){return;}window.__lbGmInit=true;"
            + "window.__lbGm=function(id){var p='lb_gm_'+id+'_';return {"
            + "addStyle:function(css){try{var d=document.createElement('style');"
            + "d.textContent=css;(document.head||document.documentElement).appendChild(d);}catch(e){}},"
            + "log:function(){try{console.log.apply(console,arguments);}catch(e){}},"
            + "setValue:function(k,v){try{localStorage.setItem(p+k,JSON.stringify(v));}catch(e){}},"
            + "getValue:function(k,d){try{var s=localStorage.getItem(p+k);"
            + "return s===null?d:JSON.parse(s);}catch(e){return d;}},"
            + "deleteValue:function(k){try{localStorage.removeItem(p+k);}catch(e){}},"
            + "listValues:function(){var r=[];try{for(var i=0;i<localStorage.length;i++){"
            + "var k=localStorage.key(i);if(k&&k.indexOf(p)===0){r.push(k.substring(p.length));}}}catch(e){}return r;},"
            + "openInTab:function(u){try{window.open(u,'_blank');}catch(e){}}"
            + "};};})();";

    /** 生成当前页面需要注入的脚本（含 GM_* 兼容层）。 */
    static String buildFor(List<Script> scripts, String url) {
        if (scripts == null || scripts.isEmpty() || url == null || url.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(PRELUDE);
        boolean any = false;
        for (Script s : scripts) {
            if (!appliesTo(s, url)) {
                continue;
            }
            any = true;
            String id = safeId(s.id);
            String code = s.code == null ? "" : s.code;
            sb.append("(function(){try{if(window.__lbUs_").append(id)
                    .append("){return;}window.__lbUs_").append(id)
                    .append("=true;var gm=window.__lbGm('").append(id).append("');")
                    .append("var GM_addStyle=gm.addStyle,GM_log=gm.log,GM_setValue=gm.setValue,")
                    .append("GM_getValue=gm.getValue,GM_deleteValue=gm.deleteValue,")
                    .append("GM_listValues=gm.listValues,GM_openInTab=gm.openInTab;")
                    .append("var GM={addStyle:GM_addStyle,log:GM_log,setValue:GM_setValue,")
                    .append("getValue:GM_getValue,deleteValue:GM_deleteValue,")
                    .append("listValues:GM_listValues,openInTab:GM_openInTab};")
                    .append("var GM_xmlhttpRequest=function(o){try{var opt={method:o.method||'GET',")
                    .append("headers:o.headers||{}};if(o.data!=null){opt.body=o.data;}")
                    .append("fetch(o.url,opt).then(function(r){return r.text().then(function(t){")
                    .append("if(o.onload){o.onload({status:r.status,responseText:t,finalUrl:r.url});}});})")
                    .append(".catch(function(e){if(o.onerror){o.onerror(e);}});}catch(e){}};")
                    .append("var unsafeWindow=window;")
                    .append("(function(){").append(code).append("\n})();")
                    .append("}catch(e){try{console.error('[OK浏览器脚本] ").append(escapeJs(s.name))
                    .append("',e);}catch(x){}}})();\n");
        }
        return any ? sb.toString() : "";
    }

    /** 把脚本信息整理成设置页展示用的 JSON。 */
    static JSONObject toJson(Script s) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", s.id);
            o.put("name", s.name);
            o.put("code", s.code);
            o.put("enabled", s.enabled);
            org.json.JSONArray arr = new org.json.JSONArray();
            for (String m : s.matches) {
                arr.put(m);
            }
            o.put("match", arr);
            org.json.JSONArray ex = new org.json.JSONArray();
            for (String m : s.excludes) {
                ex.put(m);
            }
            o.put("exclude", ex);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String safeId(String id) {
        if (id == null || id.isEmpty()) {
            return "0";
        }
        return id.replaceAll("[^A-Za-z0-9_]", "");
    }

    private static String escapeJs(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
    }
}
