package com.bigfre.manager.browser;

import android.content.Context;

/**
 * 主题皮肤：液态背景的多套配色（4 颗色团 + 背景渐变），深/浅色各一套。
 * 移植自搞机助手的流光皮肤，只换颜色不动动效参数，保证观感一致。
 */
public final class LiquidThemes {

    /** 主题名称，顺序与下面的颜色数组一致。 */
    public static final String[] NAMES = {"经典", "幻彩", "极光", "晚霞", "深海", "霓虹"};
    public static final int COUNT = NAMES.length;
    /** 默认皮肤：幻彩。 */
    private static final int DEFAULT = 1;

    private static final String KEY_THEME = "lb_skin_theme";
    private static final String KEY_VER = "lb_skin_theme_ver";

    /**
     * 色团颜色 [theme][0=night / 1=day][4 blobs]。
     * 顺序：紫 / 蓝 / 粉 / 青（与 LiquidBackgroundView 色团位置一一对应）。
     */
    private static final int[][][] BLOB_COLORS = {
            // 0 经典（黑白灰阶）
            {{0xFF2E2E38, 0xFF1B1B23, 0xFF3F3F4B, 0xFF24242C},
                    {0xFFD6D6DE, 0xFFC2C2CE, 0xFFE6E6EE, 0xFFCFCFD9}},
            // 1 幻彩
            {{0xFF7C3AED, 0xFF1D4ED8, 0xFFBE185D, 0xFF0F766E},
                    {0xFFA78BFA, 0xFF7CC3FF, 0xFFF5A8E8, 0xFF7BE7D4}},
            // 2 极光
            {{0xFF059669, 0xFF0891B2, 0xFF2563EB, 0xFF7C3AED},
                    {0xFF34D399, 0xFF22D3EE, 0xFF60A5FA, 0xFFA78BFA}},
            // 3 晚霞
            {{0xFFEA580C, 0xFFDC2626, 0xFFDB2777, 0xFF9333EA},
                    {0xFFFB923C, 0xFFF87171, 0xFFF472B6, 0xFFC084FC}},
            // 4 深海
            {{0xFF1E3A5F, 0xFF1D4ED8, 0xFF0D9488, 0xFF06B6D4},
                    {0xFF60A5FA, 0xFF93C5FD, 0xFF5EEAD4, 0xFF67E8F9}},
            // 5 霓虹
            {{0xFFD946EF, 0xFF06B6D4, 0xFFFACC15, 0xFFA855F7},
                    {0xFFE879F9, 0xFF22D3EE, 0xFFFDE047, 0xFFC084FC}},
    };

    /** 背景渐变 [theme][0=night / 1=day][top, bottom]。 */
    private static final int[][][] BG_COLORS = {
            {{0xFF0B0B0F, 0xFF17171D}, {0xFFF7F7FA, 0xFFE9E9F0}},
            {{0xFF0A0A12, 0xFF111426}, {0xFFF8F6FF, 0xFFE9F3FE}},
            {{0xFF040D12, 0xFF0A1628}, {0xFFF0FDF4, 0xFFE0F2FE}},
            {{0xFF120808, 0xFF1A0F1A}, {0xFFFFF7ED, 0xFFFDF2F8}},
            {{0xFF050A14, 0xFF0A1628}, {0xFFF0F9FF, 0xFFE0F2FE}},
            {{0xFF0D0514, 0xFF140A1E}, {0xFFFAF5FF, 0xFFE0F2FE}},
    };

    private LiquidThemes() {
    }

    private static int idx(int theme) {
        return Math.max(0, Math.min(COUNT - 1, theme));
    }

    /** 取指定主题某颗色团的颜色。night=false 走浅色。 */
    public static int blobColor(int theme, boolean night, int blobIndex) {
        int[] set = BLOB_COLORS[idx(theme)][night ? 0 : 1];
        return set[Math.max(0, Math.min(3, blobIndex))];
    }

    /** 取指定主题的背景渐变顶色。 */
    public static int bgTop(int theme, boolean night) {
        return BG_COLORS[idx(theme)][night ? 0 : 1][0];
    }

    /** 取指定主题的背景渐变底色。 */
    public static int bgBottom(int theme, boolean night) {
        return BG_COLORS[idx(theme)][night ? 0 : 1][1];
    }

    public static int get(Context c) {
        android.content.SharedPreferences p =
                c.getSharedPreferences(BrowserStore.PREFS, Context.MODE_PRIVATE);
        if (p.getInt(KEY_VER, 0) < 1) {
            // 旧版 5 套配色没有「经典」，索引整体后移一位，保留用户原选择
            int old = p.getInt(KEY_THEME, 0);
            android.content.SharedPreferences.Editor ed = p.edit().putInt(KEY_VER, 1);
            if (p.contains(KEY_THEME)) {
                ed.putInt(KEY_THEME, idx(old + 1));
            }
            ed.apply();
        }
        return idx(p.getInt(KEY_THEME, DEFAULT));
    }

    public static void set(Context c, int theme) {
        c.getSharedPreferences(BrowserStore.PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_THEME, idx(theme)).putInt(KEY_VER, 1).apply();
    }
}
