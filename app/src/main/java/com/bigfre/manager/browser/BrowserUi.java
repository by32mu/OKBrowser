package com.bigfre.manager.browser;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

/** 复刻搞机助手 / 液态记事本的最小 UI 工厂，资源统一 lb_ 前缀，便于整块移植。 */
public final class BrowserUi {

    private BrowserUi() {
    }

    /** 弹窗面板底色透明度：跟随胶囊透明度滑块。 */
    private static int panelAlpha = 255;

    /** 解析昼夜背景图用的 Context（不重建界面切换深浅色时由 Activity 更新）。 */
    private static Context themeCtx;

    public static void setPanelAlpha(int alpha) {
        panelAlpha = Math.max(0, Math.min(255, alpha));
    }

    /** 切换深浅色时替换，保证之后创建的弹窗拿到对应配色的背景图。 */
    public static void setThemeContext(Context c) {
        if (c != null) {
            themeCtx = c;
        }
    }

    private static Context surface(Context c) {
        return themeCtx == null ? c : themeCtx;
    }

    /** 输入框 / 胶囊底色（按当前深浅色解析，避免复用旧缓存）。 */
    public static Drawable fieldBackground(Context c) {
        return surface(c).getDrawable(R.drawable.lb_bg_field);
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static int color(Context c, int id) {
        return ContextCompat.getColor(c, id);
    }

    public static int primary(Context c) {
        return color(c, R.color.lb_text_primary);
    }

    public static int secondary(Context c) {
        return color(c, R.color.lb_text_secondary);
    }

    public static int blue(Context c) {
        return color(c, R.color.lb_blue);
    }

    public static int danger(Context c) {
        return color(c, R.color.lb_danger);
    }

    public static int icon(Context c) {
        return color(c, R.color.lb_header_icon);
    }

    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    /** 设置页风格行：左侧圆形图标 + 标题/副标题 + 右侧状态文字与箭头。 */
    public static LinearLayout rowIcon(Context c, int iconRes, String title, String subtitle,
            String value, Integer valueColor, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (click != null) {
            row.setClickable(true);
            row.setOnClickListener(click);
        }
        int py = dp(c, 12);
        row.setPadding(0, py, 0, py);

        // 左侧圆形图标底
        android.widget.FrameLayout badge = new android.widget.FrameLayout(c);
        badge.setBackground(surface(c).getDrawable(R.drawable.lb_bg_circle));
        int bs = dp(c, 32);
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageResource(iconRes);
        iv.setColorFilter(icon(c));
        iv.setTag("lb_row_icon");
        badge.addView(iv, new android.widget.FrameLayout.LayoutParams(
                dp(c, 18), dp(c, 18), Gravity.CENTER));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(bs, bs);
        blp.rightMargin = dp(c, 12);
        row.addView(badge, blp);

        // 标题 + 副标题
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = text(c, title, 15, primary(c), true);
        titleView.setTag("lb_row_title");
        left.addView(titleView);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(c, subtitle, 11.5f, secondary(c), false);
            sub.setTag("lb_row_subtitle");
            sub.setPadding(0, dp(c, 2), 0, 0);
            left.addView(sub, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        row.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右侧状态文字 + 箭头
        if (value != null && !value.isEmpty()) {
            TextView v = text(c, value, 12, valueColor == null ? secondary(c) : valueColor, false);
            v.setTag("lb_row_value");
            v.setPadding(0, 0, dp(c, 6), 0);
            row.addView(v, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        row.addView(text(c, "›", 16, secondary(c), false));
        return row;
    }

    /** 递归查找带指定 tag 的子 View，供菜单开关原地刷新状态用。 */
    public static View findByTag(View v, String tag) {
        if (v == null) return null;
        if (tag.equals(v.getTag())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findByTag(g.getChildAt(i), tag);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** 弹窗标题。 */
    public static TextView panelTitle(Context c, String s) {
        TextView t = text(c, s, 17, primary(c), true);
        t.setPadding(0, 0, 0, dp(c, 8));
        return t;
    }

    public static TextView sectionLabel(Context c, String s) {
        TextView t = text(c, s, 12, secondary(c), false);
        t.setPadding(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 2));
        return t;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(Color.argb(24, 128, 128, 128));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.6f)));
        lp.leftMargin = dp(c, 6);
        lp.rightMargin = dp(c, 6);
        v.setLayoutParams(lp);
        return v;
    }

    private static void clickable(Context c, View v, View.OnClickListener click) {
        if (click == null) {
            return;
        }
        TypedValue attr = new TypedValue();
        c.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, attr, true);
        v.setBackgroundResource(attr.resourceId);
        v.setClickable(true);
        v.setOnClickListener(click);
    }

    /** 弹窗内单行条目：标题 + 说明，整行可点。 */
    public static LinearLayout row(Context c, String title, String subtitle, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(c, 12);
        row.setPadding(pad, dp(c, 10), pad, dp(c, 10));
        row.addView(text(c, title, 15, primary(c), false));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(c, subtitle, 11.5f, secondary(c), false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(c, 3);
            row.addView(sub, lp);
        }
        clickable(c, row, click);
        return row;
    }

    /** 弹窗内条目：左侧标题/说明，右侧文字动作。 */
    public static LinearLayout rowAction(Context c, String title, String subtitle,
                                         String action, int actionColor, View.OnClickListener onAction) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(c, 12);
        row.setPadding(pad, dp(c, 10), pad, dp(c, 10));

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(c, title, 15, primary(c), false);
        t.setMaxLines(2);
        left.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(c, subtitle, 11.5f, secondary(c), false);
            sub.setMaxLines(2);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(c, 3);
            left.addView(sub, lp);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView a = text(c, action, 13, actionColor, true);
        a.setPadding(dp(c, 12), dp(c, 6), dp(c, 2), dp(c, 6));
        a.setGravity(Gravity.CENTER);
        clickable(c, a, onAction);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.leftMargin = dp(c, 8);
        row.addView(a, alp);
        // 整行都可点，避免只有右侧小字能触发
        row.setClickable(true);
        row.setOnClickListener(onAction);
        return row;
    }

    /** 弹窗底部胶囊按钮。 */
    public static TextView pill(Context c, String s, int textColor, View.OnClickListener click) {
        TextView b = text(c, s, 13, textColor, true);
        b.setBackground(fieldBackground(c));
        int px = dp(c, 16);
        int py = dp(c, 8);
        b.setPadding(px, py, px, py);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setOnClickListener(click);
        return b;
    }

    /** 返回键/返回手势统一钩子：返回 true 表示已处理（如回到上一层面板）。 */
    public static java.util.function.Supplier<Boolean> backHook;

    /** 当前显示中的面板（同一时刻只显示一个）。 */
    private static Panel activePanel;

    /** 取当前显示中的面板；未显示返回 null。 */
    public static Panel activePanel() {
        return activePanel != null && activePanel.dialog.isShowing() ? activePanel : null;
    }

    /** 液态玻璃弹窗：圆角面板 + 标题 + 内容区 + 底部按钮区。 */
    public static final class Panel {
        public final Dialog dialog;
        public final LinearLayout root;
        public final LinearLayout body;
        public final LinearLayout actions;
        private final boolean fixedHeight;
        private ScrollView scroll;
        /** 底部按钮按宽度自动换行：actionRow 是当前行，actionRowUsed 是本行已用宽度。 */
        private LinearLayout actionRow;
        private int actionRowUsed;
        private int actionRowMaxWidth;
        /** 最近一次 addAction 创建的按钮，供调用方改文字（如全选/取消全选）。 */
        public TextView lastAction;

        Panel(Context c, String title, boolean fixedHeight) {
            this.fixedHeight = fixedHeight;
            dialog = new Dialog(c, R.style.LbDialogGlass);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            // 返回手势统一走 backHook，由调用方决定回上一层或默认关闭
            dialog.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                        && event.getAction() == android.view.KeyEvent.ACTION_UP
                        && backHook != null) {
                    return Boolean.TRUE.equals(backHook.get());
                }
                return false;
            });

            root = new LinearLayout(c);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(surface(c).getDrawable(R.drawable.lb_bg_dialog));
            applyPanelAlpha();
            int p = dp(c, 18);
            root.setPadding(p, p, p, dp(c, 12));

            root.addView(panelTitle(c, title));

            body = new LinearLayout(c);
            body.setOrientation(LinearLayout.VERTICAL);
            if (fixedHeight) {
                scroll = new ScrollView(c);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                scroll.addView(body, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                root.addView(scroll, lp);
            } else {
                root.addView(body, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            actions = new LinearLayout(c);
            // 竖向容器，内部按可用宽度自动分成多行，避免按钮被压成窄条
            actions.setOrientation(LinearLayout.VERTICAL);
            actions.setPadding(0, dp(c, 12), 0, 0);
            root.addView(actions, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            int screenW = c.getResources().getDisplayMetrics().widthPixels;
            actionRowMaxWidth = Math.min((int) (screenW * 0.88f), dp(c, 400)) - dp(c, 36);
        }

        private void newActionRow() {
            Context c = actions.getContext();
            actionRow = new LinearLayout(c);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            actionRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (actions.getChildCount() > 0) {
                lp.topMargin = dp(c, 8);
            }
            actions.addView(actionRow, lp);
            actionRowUsed = 0;
        }

        /** 把胶囊按钮按当前行剩余宽度放入 actions，放不下就换行。 */
        private void placePill(TextView b) {
            Context c = actions.getContext();
            int gap = dp(c, 8);
            b.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int w = b.getMeasuredWidth() + gap;
            if (actionRow == null
                    || (actionRow.getChildCount() > 0 && actionRowUsed + w > actionRowMaxWidth)) {
                newActionRow();
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = gap;
            actionRow.addView(b, lp);
            actionRowUsed += w;
        }

        private void applyPanelAlpha() {
            Drawable bg = root.getBackground();
            if (bg != null) {
                bg.mutate().setAlpha(panelAlpha);
            }
        }

        /** 滑块拖动时立即同步当前弹窗底色。 */
        public void setBackgroundAlpha(int alpha) {
            setPanelAlpha(alpha);
            applyPanelAlpha();
        }

        public Panel addAction(String text, int textColor, View.OnClickListener click) {
            TextView b = pill(actions.getContext(), text, textColor, click);
            placePill(b);
            lastAction = b;
            return this;
        }

        /** 底部"返回"按钮：优先回上一层面板（backHook），无层级时直接关闭。 */
        public Panel addBackAction(Context c) {
            TextView b = pill(c, "返回", secondary(c), v -> {
                if (backHook != null && Boolean.TRUE.equals(backHook.get())) {
                    return;
                }
                dismiss();
            });
            placePill(b);
            return this;
        }

        public Panel show() {
            activePanel = this;
            dialog.setContentView(root);
            dialog.show();
            Window w = dialog.getWindow();
            if (w == null) {
                return this;
            }
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            Context c = root.getContext();
            int screenW = c.getResources().getDisplayMetrics().widthPixels;
            int screenH = c.getResources().getDisplayMetrics().heightPixels;
            lp.width = Math.min((int) (screenW * 0.88f), dp(c, 400));
            if (fixedHeight) {
                // 条目少时窗口收紧，条目多时最多占屏 68% 并在内部滚动
                int maxH = (int) (screenH * 0.68f);
                int innerW = Math.max(1, lp.width - dp(c, 36));
                body.measure(View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                // 底部按钮可能换成多行，按实测高度算，避免挤掉内容区
                actions.measure(View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int desired = body.getMeasuredHeight() + actions.getMeasuredHeight() + dp(c, 96);
                lp.height = Math.max(dp(c, 220), Math.min(maxH, desired));
            } else {
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            }
            w.setAttributes(lp);
            return this;
        }

        public void dismiss() {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        }

        /** 当前滚动位置，供原地刷新后恢复，避免重开菜单跳回顶部。 */
        public int scrollY() {
            return scroll != null ? scroll.getScrollY() : 0;
        }

        /** 在下一帧恢复滚动位置（内容重新测量后再设才生效）。 */
        public void restoreScrollY(final int y) {
            if (scroll != null) {
                scroll.post(() -> scroll.setScrollY(y));
            }
        }
    }

    public static Panel panel(Context c, String title) {
        return new Panel(c, title, false);
    }

    public static Panel listPanel(Context c, String title) {
        return new Panel(c, title, true);
    }
}
