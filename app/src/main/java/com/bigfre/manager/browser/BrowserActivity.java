package com.bigfre.manager.browser;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.app.DownloadManager;
import android.app.PictureInPictureParams;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Base64;
import android.text.TextWatcher;
import android.util.Rational;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * OK浏览器主页面：单窗口 WebView + 玻璃悬浮顶栏/底栏。
 * 兼容后续整块移植进搞机助手「玩机综合区」：类都在 browser 子包，资源统一 lb_ 前缀。
 */
public class BrowserActivity extends BaseActivity {

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36 Edg/120.0.0.0";
    private static final String WIN_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    /** 读取网页 theme-color，没有则取 body/html 背景色。 */
    private static final String STATUS_JS = "(function(){try{"
            + "var m=document.querySelector('meta[name=\"theme-color\"]');var c='';"
            + "if(m&&m.content){var d=document.createElement('div');d.style.color=m.content;"
            + "document.body.appendChild(d);c=getComputedStyle(d).color;document.body.removeChild(d);}"
            + "if(!c&&document.body){c=getComputedStyle(document.body).backgroundColor;}"
            + "if((!c||c==='rgba(0, 0, 0, 0)'||c==='transparent')&&document.documentElement){"
            + "c=getComputedStyle(document.documentElement).backgroundColor;}"
            + "return c||'';}catch(e){return '';}})()";
    private static final String SEARCH_BING = "https://www.bing.com/search?q=";
    private static final String STATE_URL = "lb_state_url";
    private static final String STATE_MARK = "lb_state_mark";
    private static final String STATE_TAB_URLS = "lb_tab_urls";
    private static final String STATE_TAB_TITLES = "lb_tab_titles";
    private static final String STATE_TAB_INDEX = "lb_tab_index";

    private static final class Tab {
        String url = "";
        String title = "";
    }

    private final ArrayList<Tab> tabs = new ArrayList<>();
    private int tabIndex;

    private WebView web;
    private EditText address;
    private ImageView backSnapshot;
    private TextView videoBadge;
    private ProgressBar progress;
    private FrameLayout fullscreen;
    private View topBar;
    private View webWrap;
    private View liquidBg;
    private View dock;
    private View dockHost;
    private View handle;

    private BrowserStore store;
    private MediaSniffer sniffer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger blockedCount = new AtomicInteger();
    private final Runnable autoUploadTask = () -> davUpload(true);
    private final Runnable snapshotHideTask = this::hideSnapshot;
    private final Runnable clipCheckTask = this::checkClipboardLink;
    private final Runnable clipTipTimeout = this::removeClipTip;

    private View clipTip;
    private String lastClipText = "";

    /** 液态玻璃胶囊 toast（自绘，替代系统 Toast）。 */
    private View liquidToast;
    private final Runnable liquidToastTimeout = this::removeLiquidToast;

    private String currentUrl = "";
    private String currentTitle = "";
    private boolean markMode;
    /** 标记广告管理页里勾选的站点，重建面板时保留。 */
    private final LinkedHashSet<String> adCheckedHosts = new LinkedHashSet<>();
    /** 规则列表里勾选的规则（当前站点内），重建面板时保留。 */
    private final LinkedHashSet<String> adCheckedRules = new LinkedHashSet<>();
    private boolean incognito;
    private boolean autoHidden;
    /** 滑动显示停手隐藏：滑动时顶栏+底栏显示，停手后都隐藏（与 autoHidden 互斥）。 */
    private boolean swipeIdleHidden;
    /** 网页内嵌视频播放时自动隐藏顶/底胶囊，暂停或结束恢复。 */
    /** 返回/前进时若胶囊是滑动隐藏的，新页面加载后继续保持隐藏。 */
    private boolean keepBarsHiddenOnNextPage;
    private boolean immersive;
    private boolean lastNightMode;
    private String lastClosedUrl = "";
    private String lastClosedTitle = "";
    private float lastPageScroll;
    /** 各网页最后滚动位置，返回时恢复。 */
    private final HashMap<String, Integer> scrollPositions = new HashMap<>();
    private boolean restoreScrollOnBack;
    private boolean restoringScroll;
    /** 保留已离开的页面实例（最多 3 个），返回时直接切回，不重新加载。 */
    private final ArrayList<WebView> cachedBack = new ArrayList<>();
    private final ArrayList<WebView> cachedForward = new ArrayList<>();
    private static final int PAGE_CACHE_LIMIT = 3;
    private long lastBarToggle;
    private int webRadiusPx;

    // ---------------- 下拉刷新 ----------------
    /** 下拉指示器（下拉刷新 / 松开刷新 / 松开取消 / 正在刷新）。 */
    private LinearLayout pullIndicator;
    private TextView pullIcon;
    private TextView pullHint;
    private ProgressBar pullSpinner;
    /** 手指已接管为下拉手势。 */
    private boolean pullTracking;
    /** 下拉距离已过阈值，松手即刷新。 */
    private boolean pullArmed;
    private boolean refreshing;
    private final Runnable pullTimeout = this::finishPullRefresh;
    private static final int PULL_TRIGGER_DP = 64;
    private int statusBarInset;
    private int lastScrimColor;
    private View statusScrim;
    private int topBarHeight;
    private int dockHeight;
    private boolean fullscreenShowing;
    /** 本次 Activity 是否由外部 ACTION_VIEW（其它应用的"在浏览器中打开"）拉起；
     *  为 true 时，网页退到起点后再按返回直接结束本任务、回到来源应用，而不是回 OK 主页。 */
    private boolean launchedFromExternal;
    /** 进入视频全屏前是否已经处于 App 全屏，退出视频全屏时据此恢复。 */
    private boolean immersiveBeforeVideo;
    /** 进入视频全屏前的 Activity 方向；横竖屏切换只作用于全屏视频，退出时恢复浏览器原方向。 */
    private int orientationBeforeVideo = Integer.MIN_VALUE;
    /** 网页进入全屏后强制黑色衬底，避免页面自身的浅色背景在画面外露白。 */
    private static final String FULLSCREEN_BLACK_CSS =
            "(function(){var id='lb_fs_black';if(document.getElementById(id))return;"
                    + "var s=document.createElement('style');s.id=id;"
                    + "s.textContent='::backdrop{background:#000!important}"
                    + ":fullscreen{background-color:#000!important}"
                    + ":-webkit-full-screen{background-color:#000!important}"
                    + "video:fullscreen,video:-webkit-full-screen{background-color:#000!important}';"
                    + "(document.head||document.documentElement).appendChild(s);})()";
    /** 累计滚动位移，达到阈值才收放胶囊（站点往往每次只滚几像素）。 */
    private float pendingScrollDy;
    private long lastJsScrollAt;
    /** 最后一次手指按下/移动时间：只有用户真的在滑才收放胶囊，页面程序化滚动不算。 */
    private long lastTouchAt;
    /** 非全屏时定时采样网页顶部颜色，H5 单页应用切换页面/换肤也能跟上。 */
    private final Runnable scrimSampler = new Runnable() {
        @Override
        public void run() {
            if (web == null || isHome() || immersive || fullscreenShowing || isFinishing()) {
                return;
            }
            // web.draw() 会强制整棵视图树重绘，滑动/惯性滚动期间采样会让页面发涩。
            // 只看 JS 滚动上报不够：transform 滚动或脚本没派发 scroll 时 lastJsScrollAt
            // 不会更新，采样正好落在用户滑动中间。手指活动也一起作为静默判据。
            long now = SystemClock.uptimeMillis();
            if (now - lastJsScrollAt < 1200 || now - lastTouchAt < 1200) {
                main.postDelayed(this, 600);
                return;
            }
            sampleWebTopPixel(web);
            main.postDelayed(this, 1500);
        }
    };
    private WebChromeClient.CustomViewCallback customViewCallback;
    private ValueCallback<Uri[]> fileCallback;
    private ActivityResultLauncher<String[]> filePicker;
    private ActivityResultLauncher<String[]> scriptPicker;
    private ActivityResultLauncher<String> wallpaperPicker;
    private ActivityResultLauncher<String> logoPicker;
    private ActivityResultLauncher<String> bookmarkIconPicker;
    private ActivityResultLauncher<String[]> bookmarkImportPicker;
    /** 选择广告规则源码文件（txt / json / hosts / AdBlock 列表）。 */
    private ActivityResultLauncher<String[]> adRulePicker;

    /** 正在编辑的书签：null 表示新增；图标暂存在 editingIcon。 */
    private String editingBookmarkOldUrl;
    private String editingIcon = "";
    /** 选择图标前暂存输入框内容，选完回来不丢。 */
    private String editingTitleDraft;
    private String editingUrlDraft;
    private static final String WALLPAPER_FILE = "lb_home_wallpaper.jpg";
    private static final String LOGO_FILE = "lb_home_logo.png";

    /** 内置搜索引擎：key、名称、地址前缀。 */
    private static final String[][] SEARCH_ENGINES = {
            {"bing", "必应", "https://www.bing.com/search?q="},
            {"baidu", "百度", "https://www.baidu.com/s?wd="},
            {"google", "谷歌", "https://www.google.com/search?q="},
            {"sogou", "搜狗", "https://www.sogou.com/web?query="},
            {"so360", "360 搜索", "https://www.so.com/s?q="},
            {"shenma", "神马", "https://m.sm.cn/s?q="},
            {"quark", "夸克", "https://quark.sm.cn/s?q="},
            {"duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q="},
            {"yandex", "Yandex", "https://yandex.com/search/?text="}
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        applyThemeMode();
        super.onCreate(savedInstanceState);
        setContentView(R.layout.lb_activity_browser);

        store = new BrowserStore(this);
        seedHomeBookmarksOnce();
        incognito = store.incognito();
        lastNightMode = nightMode();
        BrowserUi.setThemeContext(this);
        sniffer = new MediaSniffer(() -> main.post(this::updateVideoBadge));

        setupEdgeToEdge();
        bindViews();
        setupWeb();

        filePicker = registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(),
                uris -> {
                    if (fileCallback == null) {
                        return;
                    }
                    fileCallback.onReceiveValue(uris == null || uris.isEmpty()
                            ? null : uris.toArray(new Uri[0]));
                    fileCallback = null;
                });

        scriptPicker = registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri != null) {
                        importScriptFile(uri);
                    }
                });

        adRulePicker = registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri != null) {
                        importAdRulesFromUri(uri);
                    }
                });

        wallpaperPicker = registerForActivityResult(new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        setHomeWallpaper(uri);
                    }
                });
        logoPicker = registerForActivityResult(new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        setHomeLogo(uri);
                    }
                });
        bookmarkIconPicker = registerForActivityResult(new ActivityResultContracts.GetContent(),
                uri -> {
                    if (uri != null) {
                        setBookmarkIcon(uri);
                    }
                });

        bookmarkImportPicker = registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(),
                uris -> {
                    if (uris == null || uris.isEmpty()) {
                        return;
                    }
                    // 先关掉书签面板，toast 才不会被挡住
                    if (BrowserUi.activePanel() != null) {
                        BrowserUi.activePanel().dismiss();
                    }
                    int total = 0;
                    for (Uri u : uris) {
                        total += importBookmarksFromUri(u);
                    }
                    if (total > 0) {
                        toast("已导入 " + total + " 个书签");
                    } else {
                        toast("未识别到有效书签（支持 HTML / JSON / URL 列表）");
                    }
                    scheduleAutoUpload();
                    refreshHomeBookmarks();
                    showBookmarks(); // 刷新书签面板，能立即看到导入结果
                });

        restoreTabs(savedInstanceState);
        String externalStart = intentUrl(getIntent());
        launchedFromExternal = externalStart != null;
        if (savedInstanceState != null) {
            currentUrl = savedInstanceState.getString(STATE_URL, "");
            markMode = savedInstanceState.getBoolean(STATE_MARK, false);
            web.restoreState(savedInstanceState);
            updateAddress(currentUrl);
        } else {
            if (externalStart != null) {
                loadUrl(externalStart);
            } else if (store.restoreLast() && !store.lastPage().isEmpty()) {
                // 开启「启动时打开上次关闭的网页」后直接回到上次页面
                loadUrl(store.lastPage());
            } else {
                loadHome();
            }
        }
        applyBarSettings();
        // 开启自动同步时，启动后静默合并一次云端数据
        if (store.davAuto() && !store.davUrl().isEmpty()) {
            main.postDelayed(() -> davDownload(true), 1500);
        }
        // 每次启动静默检查一次更新：不提示，发现新版本才弹窗
        main.postDelayed(() -> checkForUpdate(true), 1200);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String url = intentUrl(intent);
        if (url != null) {
            launchedFromExternal = true;
            loadUrl(url);
        } else if (intent != null && !Intent.ACTION_VIEW.equals(intent.getAction())) {
            // 从桌面图标等非 VIEW 方式再次进入，恢复常规返回逻辑
            launchedFromExternal = false;
        }
    }

    private String intentUrl(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return null;
        }
        Uri data = intent.getData();
        return data == null ? null : data.toString();
    }

    private void setupEdgeToEdge() {
        View outer = findViewById(android.R.id.content);
        final View inner = findViewById(R.id.lbContent);
        final View scrim = findViewById(R.id.lbStatusScrim);
        final View bar = findViewById(R.id.lbTopBar);
        ViewCompat.setOnApplyWindowInsetsListener(outer, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, 0, bars.right, Math.max(bars.bottom, ime.bottom));
            if (inner != null) {
                // 真正沉浸式：内容连状态栏区域一起铺，不再用顶部 padding 让出一条色块
                inner.setPadding(0, 0, 0, 0);
            }
            statusBarInset = bars.top;
            if (bar != null) {
                ViewGroup.LayoutParams bp = bar.getLayoutParams();
                if (bp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) bp;
                    int top = bars.top + BrowserUi.dp(this, 6);
                    if (mlp.topMargin != top) {
                        mlp.topMargin = top;
                        bar.setLayoutParams(mlp);
                    }
                }
            }
            if (scrim != null) {
                // 高度交给 updateStatusScrim 按网页顶端算，这里只保证不残留旧高度
                v.post(this::updateStatusScrim);
            }
            v.post(this::applyBarSettings);
            return insets;
        });
    }

    private void bindViews() {
        topBar = findViewById(R.id.lbTopBar);
        statusScrim = findViewById(R.id.lbStatusScrim);
        webWrap = findViewById(R.id.lbWebWrap);
        dock = findViewById(R.id.lbDock);
        dockHost = findViewById(R.id.lbDockHost);
        liquidBg = findViewById(R.id.lbLiquid);
        handle = findViewById(R.id.lbHandle);
        fullscreen = findViewById(R.id.lbFullscreen);
        progress = findViewById(R.id.lbProgress);
        videoBadge = findViewById(R.id.lbVideoBadge);
        backSnapshot = findViewById(R.id.lbSnapshot);
        address = findViewById(R.id.lbAddress);
        webRadiusPx = 0;
        View addrRefresh = findViewById(R.id.lbAddrRefresh);
        if (addrRefresh != null) {
            addrRefresh.setOnClickListener(v -> {
                address.clearFocus();
                hideKeyboard();
                runDockAction("refresh");
            });
        }
        View addrSearch = findViewById(R.id.lbAddrSearch);
        if (addrSearch != null) {
            addrSearch.setOnClickListener(v -> {
                hideKeyboard();
                showSearchEnginePanel();
            });
        }
        handle.setOnClickListener(v -> {
            store.setHideTop(false);
            store.setHideBottom(false);
            autoHidden = false;
            applyBarSettings();
            if (immersive) {
                setFullscreenMode(false);
            }
        });

        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE) {
                String input = address.getText().toString();
                address.clearFocus();
                hideKeyboard();
                navigate(input);
                return true;
            }
            return false;
        });
        address.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                // 失焦不主动改文本：页面加载完成后会按当前显示模式刷新，
                // 避免点「前往」时失焦先把地址还原成标题导致跳错
                return;
            }
            if (autoHidden) {
                autoHidden = false;
                applyBarSettings();
            }
            // 不论当前显示「网址」还是「网页名称」，聚焦编辑时都还原成完整地址
            if (!isHome()) {
                String full = currentUrl == null ? "" : currentUrl;
                if (!full.isEmpty() && !full.equals(address.getText().toString())) {
                    address.setText(full);
                    address.post(() -> address.setSelection(0, address.getText().length()));
                }
            }
        });
        videoBadge.setOnClickListener(v -> showMedia());
        // 地址栏宽度确定后按真实宽度重新截断网址（编辑中不打断用户输入）
        address.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l) != (or - ol) && !address.hasFocus()) {
                updateAddress(currentUrl);
            }
        });
        setupDockButtons();
        // 底栏宽度变化时，顶栏按「底栏宽 + 顶栏胶囊数」重新对齐
        dock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateTopBarWidth());
    }

    /** 顶栏宽度：每侧 1 个按钮时与底栏同宽，按钮更多时再按数量加宽。 */
    private void updateTopBarWidth() {
        if (!(topBar instanceof ViewGroup) || dock == null) {
            return;
        }
        int dockW = dock.getWidth();
        if (dockW <= 0) {
            return;
        }
        int avail = getResources().getDisplayMetrics().widthPixels - BrowserUi.dp(this, 20);
        int extra = Math.max(0, store.topPerSide() - 1) * BrowserUi.dp(this, 42) * 2;
        int w = Math.min(dockW + extra, avail);
        ViewGroup bar = (ViewGroup) topBar;
        if (bar.getChildCount() == 0) {
            return;
        }
        View row = bar.getChildAt(0);
        ViewGroup.LayoutParams lp = row.getLayoutParams();
        if (lp.width != w) {
            lp.width = w;
            row.setLayoutParams(lp);
        }
    }

    // ---------------- 底栏自定义 ----------------

    private static final int[] DOCK_IDS = {
            R.id.lbDockHome, R.id.lbDockBookmark, R.id.lbDockUa,
            R.id.lbDockVideo, R.id.lbDockMark,
            R.id.lbDockExtra1, R.id.lbDockExtra2, R.id.lbDockExtra3
    };

    private static final String[] DOCK_ACTIONS = {
            "newtab", "tabs", "bookmark", "home", "bookmarks", "ua", "video",
            "menu", "mark", "history", "downloads", "share", "back", "forward",
            "refresh", "incognito", "reopen", "fullscreen",
            "savepage", "savedpages", "adblock", "scripts", "dav", "pip"
    };

    private static final int[] TOP_IDS = {
            R.id.lbTopNewTab, R.id.lbTopBookmark, R.id.lbTopHistory,
            R.id.lbRefresh, R.id.lbMenu, R.id.lbTopRight3
    };
    private static final int TOP_PER_SIDE = 3;

    private String dockActionLabel(String action) {
        switch (action) {
            case "newtab":
                return "新建标签页";
            case "tabs":
                return "标签页";
            case "bookmark":
                return "收藏本页";
            case "home":
                return "主页";
            case "bookmarks":
                return "书签";
            case "ua":
                return "网页切换";
            case "video":
                return "视频探测";
            case "menu":
                return "菜单";
            case "mark":
                return "标记广告";
            case "history":
                return "历史记录";
            case "downloads":
                return "下载管理";
            case "share":
                return "分享本页";
            case "back":
                return "后退";
            case "forward":
                return "前进";
            case "refresh":
                return "刷新";
            case "incognito":
                return "无痕模式";
            case "reopen":
                return "上次关闭的网页";
            case "fullscreen":
                return "全屏模式";
            case "savepage":
                return "保存网页";
            case "savedpages":
                return "保存网页记录";
            case "adblock":
                return "广告拦截";
            case "scripts":
                return "油猴脚本";
            case "dav":
                return "WebDAV 同步";
            case "pip":
                return "小窗播放";
            default:
                return "菜单";
        }
    }

    private int dockIcon(String action) {
        switch (action) {
            case "newtab":
            case "tabs":
                return R.drawable.lb_ic_newtab;
            case "bookmark":
                return R.drawable.lb_ic_bookmark_add;
            case "home":
                return R.drawable.lb_ic_home;
            case "bookmarks":
                return R.drawable.lb_ic_bookmark;
            case "ua":
                return uaIcon(store.uaMode());
            case "video":
                return R.drawable.lb_ic_video;
            case "mark":
                return R.drawable.lb_ic_shield;
            case "history":
                return R.drawable.lb_ic_history;
            case "downloads":
                return R.drawable.lb_ic_download;
            case "share":
                return R.drawable.lb_ic_share;
            case "back":
                return R.drawable.lb_ic_back;
            case "forward":
                return R.drawable.lb_ic_forward;
            case "refresh":
                return R.drawable.lb_ic_refresh;
            case "incognito":
                return R.drawable.lb_ic_incognito;
            case "reopen":
                return R.drawable.lb_ic_restore_page;
            case "fullscreen":
                return R.drawable.lb_ic_fullscreen;
            case "savepage":
                return R.drawable.lb_ic_savepage;
            case "savedpages":
                return R.drawable.lb_ic_savedpages;
            case "adblock":
                return R.drawable.lb_ic_shield;
            case "scripts":
                return R.drawable.lb_ic_scripts;
            case "dav":
                return R.drawable.lb_ic_cloud_up;
            case "pip":
                return R.drawable.lb_ic_pip;
            case "menu":
            default:
                return R.drawable.lb_ic_menu;
        }
    }

    private void setupDockButtons() {
        for (int i = 0; i < DOCK_IDS.length; i++) {
            final int slot = i;
            ImageButton b = findViewById(DOCK_IDS[i]);
            b.setOnClickListener(v -> runDockAction(store.dockAction(slot)));
            b.setOnLongClickListener(v -> {
                showDockSlotPanel(slot);
                return true;
            });
        }
        for (int i = 0; i < TOP_IDS.length; i++) {
            final int slot = i;
            ImageButton b = findViewById(TOP_IDS[i]);
            b.setOnClickListener(v -> runDockAction(store.topAction(slot)));
            b.setOnLongClickListener(v -> {
                showTopSlotPanel(slot);
                return true;
            });
        }
        applyDockIcons();
        // 面板返回手势钩子：返回键/返回手势/“返回”按钮统一逐层回退
        BrowserUi.backHook = this::handlePanelBack;
    }

    private void applyDockIcons() {
        for (int i = 0; i < DOCK_IDS.length; i++) {
            ImageButton b = findViewById(DOCK_IDS[i]);
            if (b != null) {
                applySlotIcon(b, store.dockAction(i));
            }
        }
        for (int i = 0; i < TOP_IDS.length; i++) {
            ImageButton b = findViewById(TOP_IDS[i]);
            if (b != null) {
                applySlotIcon(b, store.topAction(i));
            }
        }
        // 视频角标只跟随第三个槽位（原来固定的视频位置）
        if (videoBadge != null && !"video".equals(store.dockAction(3))) {
            videoBadge.setVisibility(View.GONE);
        } else if (videoBadge != null) {
            updateVideoBadge();
        }
        updateDockLayout();
        updateTopLayout();
    }

    /** 顶栏胶囊数量 0~4，隐藏多余的按钮并重算顶栏宽度。 */
    private void updateTopLayout() {
        int perSide = store.topPerSide();
        for (int i = 0; i < TOP_IDS.length; i++) {
            View b = findViewById(TOP_IDS[i]);
            if (b != null) {
                boolean visible = i < TOP_PER_SIDE ? i < perSide : (i - TOP_PER_SIDE) < perSide;
                b.setVisibility(visible ? View.VISIBLE : View.GONE);
            }
        }
        updateTopBarWidth();
    }

    /** 按数量显示/隐藏底栏按钮，并在数量较多时压缩按钮尺寸。 */
    private void updateDockLayout() {
        int count = store.dockCount();
        int avail = getResources().getDisplayMetrics().widthPixels - BrowserUi.dp(this, 30);
        int size = Math.min(BrowserUi.dp(this, 50), Math.max(BrowserUi.dp(this, 36), avail / count));
        int pad = Math.round(size * 0.26f);
        for (int i = 0; i < DOCK_IDS.length; i++) {
            ImageButton b = findViewById(DOCK_IDS[i]);
            if (b == null) {
                continue;
            }
            b.setVisibility(i < count ? View.VISIBLE : View.GONE);
            ViewGroup.LayoutParams lp = b.getLayoutParams();
            if (lp.width != size || lp.height != size) {
                lp.width = size;
                lp.height = size;
                b.setLayoutParams(lp);
            }
            b.setPadding(pad, pad, pad, pad);
            View parent = b.getParent() == null ? null : (View) b.getParent();
            if (parent instanceof FrameLayout && parent != dock) {
                ViewGroup.LayoutParams plp = parent.getLayoutParams();
                if (plp.width != size || plp.height != size) {
                    plp.width = size;
                    plp.height = size;
                    parent.setLayoutParams(plp);
                }
            }
        }
        // 底栏按钮数量/尺寸变了，主页搜索框与书签宽度跟着重新对齐
        if (isHome()) {
            applyHomeWidth();
        }
    }

    private void applySlotIcon(ImageButton b, String action) {
        b.setImageResource(dockIcon(action));
        // 无痕模式 / 标记模式 / 广告拦截开启时，对应按钮高亮显示当前状态
        boolean activeIncognito = incognito && "incognito".equals(action);
        boolean activeMark = markMode && "mark".equals(action);
        boolean activeAdblock = AdBlocker.enabled(this) && "adblock".equals(action);
        b.setImageTintList(ColorStateList.valueOf(activeIncognito || activeMark || activeAdblock
                ? BrowserUi.blue(this) : BrowserUi.icon(this)));
    }

    private void runDockAction(String action) {
        if (action == null) {
            return;
        }
        switch (action) {
            case "newtab":
                newTab();
                break;
            case "tabs":
                showTabsPanel();
                break;
            case "bookmark":
                toggleBookmarkPage();
                break;
            case "home":
                loadHome();
                break;
            case "bookmarks":
                showBookmarks();
                break;
            case "ua":
                cycleUa();
                break;
            case "video":
                showMedia();
                break;
            case "menu":
                showMenu();
                break;
            case "mark":
                toggleMarkMode();
                break;
            case "history":
                showHistory();
                break;
            case "downloads":
                openDownloadManager();
                break;
            case "share":
                sharePage();
                break;
            case "back":
                if (canGoBackAny()) {
                    navigateBack();
                }
                break;
            case "forward":
                if (canGoForwardAny()) {
                    navigateForward();
                }
                break;
            case "refresh":
                if (isHome()) {
                    loadHome();
                } else {
                    web.reload();
                }
                break;
            case "incognito":
                setIncognito(!incognito);
                break;
            case "reopen":
                reopenLastClosed();
                break;
            case "fullscreen":
                setFullscreenMode(!immersive);
                break;
            case "savepage":
                saveWebArchive();
                break;
            case "savedpages":
                showSavedPagesPanel();
                break;
            case "adblock": {
                boolean to = !AdBlocker.enabled(this);
                AdBlocker.setEnabled(this, to);
                applyAdEnabled();
                toast(to ? "广告拦截已开启" : "广告拦截已关闭");
                applyDockIcons();
                break;
            }
            case "scripts":
                showScriptsPanel();
                break;
            case "dav":
                showWebDavPanel();
                break;
            case "pip":
                if (fullscreenShowing) {
                    enterPipMode();
                } else {
                    toast("请先让视频全屏播放");
                }
                break;
            default:
                showMenu();
                break;
        }
    }

    /** 面板返回栈：每层存"重新打开该面板"的动作，供返回按钮/返回手势逐层回退。 */
    private final java.util.ArrayDeque<Runnable> panelStack = new java.util.ArrayDeque<>();
    /** 进入更深面板时的静默 dismiss 抑制标志。 */
    private boolean panelJumping;

    /** 打开下一层面板：静默关闭当前面板，并压栈返回层级。 */
    private void openChild(Runnable reopenParent, Runnable openChildPanel) {
        BrowserUi.Panel cur = BrowserUi.activePanel();
        if (cur != null) {
            panelJumping = true;
            cur.dialog.dismiss();
            panelJumping = false;
        }
        if (reopenParent != null) {
            panelStack.push(reopenParent);
        }
        openChildPanel.run();
    }

    /** 返回上一层（返回按钮/返回手势）：回退到栈顶面板；无层级时交给默认关闭。 */
    private boolean handlePanelBack() {
        if (!panelStack.isEmpty()) {
            Runnable reopen = panelStack.pop();
            BrowserUi.Panel cur = BrowserUi.activePanel();
            if (cur != null) {
                panelJumping = true;
                cur.dialog.dismiss();
                panelJumping = false;
            }
            reopen.run();
            return true;
        }
        panelStack.clear();
        return false;
    }

    /** 原地更新菜单开关行的状态文字与颜色（不重建菜单，无闪烁）。 */
    private void updateMenuRowStatus(View row, String value, Integer color) {
        if (row == null) return;
        View v = BrowserUi.findByTag(row, "lb_row_value");
        if (v instanceof android.widget.TextView) {
            android.widget.TextView tv = (android.widget.TextView) v;
            tv.setText(value);
            tv.setTextColor(color == null ? BrowserUi.secondary(this) : color);
        }
    }

    /** 原地更新菜单行的图标与标题（收藏本页/取消收藏切换时用）。 */
    private void updateMenuRowIconTitle(View row, int iconRes, String title, String subtitle) {
        if (row == null) return;
        View iv = BrowserUi.findByTag(row, "lb_row_icon");
        if (iv instanceof android.widget.ImageView) {
            ((android.widget.ImageView) iv).setImageResource(iconRes);
        }
        View tv = BrowserUi.findByTag(row, "lb_row_title");
        if (tv instanceof android.widget.TextView) {
            ((android.widget.TextView) tv).setText(title);
        }
        View sv = BrowserUi.findByTag(row, "lb_row_subtitle");
        if (sv instanceof android.widget.TextView && subtitle != null) {
            ((android.widget.TextView) sv).setText(subtitle);
        }
    }

    private void showDockSlotPanel(final int slot) {
        final String current = store.dockAction(slot);
        // 使用中的选项置顶，其余保持原顺序
        java.util.List<String> ordered = new java.util.ArrayList<>();
        ordered.add(current);
        for (final String action : DOCK_ACTIONS) {
            if (!action.equals(current)) {
                ordered.add(action);
            }
        }
        BrowserUi.Panel p = BrowserUi.listPanel(this, "自定义底栏按钮");
        for (final String action : ordered) {
            p.body.addView(BrowserUi.rowAction(this, dockActionLabel(action),
                    "长按底栏任意按钮可再次修改", action.equals(current) ? "使用中" : "设为",
                    action.equals(current) ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setDockAction(slot, action);
                        applyDockIcons();
                        p.dismiss();
                        toast("底栏按钮已改为" + dockActionLabel(action));
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    private void showTopSlotPanel(final int slot) {        final String current = store.topAction(slot);
        BrowserUi.Panel p = BrowserUi.listPanel(this, "自定义顶栏按钮");
        for (final String action : DOCK_ACTIONS) {
            p.body.addView(BrowserUi.rowAction(this, dockActionLabel(action),
                    "长按顶栏按钮可再次修改", action.equals(current) ? "使用中" : "设为",
                    action.equals(current) ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setTopAction(slot, action);
                        applyDockIcons();
                        p.dismiss();
                        toast("顶栏按钮已改为" + dockActionLabel(action));
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    // ---------------- 标签页 ----------------

    private void restoreTabs(Bundle state) {
        tabs.clear();
        if (state != null) {
            String[] urls = state.getStringArray(STATE_TAB_URLS);
            String[] titles = state.getStringArray(STATE_TAB_TITLES);
            if (urls != null) {
                for (int i = 0; i < urls.length; i++) {
                    Tab t = new Tab();
                    t.url = urls[i] == null ? "" : urls[i];
                    t.title = titles != null && i < titles.length && titles[i] != null
                            ? titles[i] : "";
                    tabs.add(t);
                }
            }
            tabIndex = Math.max(0, Math.min(state.getInt(STATE_TAB_INDEX, 0),
                    Math.max(0, tabs.size() - 1)));
        }
        if (tabs.isEmpty()) {
            tabs.add(new Tab());
            tabIndex = 0;
        }
    }

    private void saveCurrentTab() {
        if (tabIndex < 0 || tabIndex >= tabs.size()) {
            return;
        }
        Tab t = tabs.get(tabIndex);
        t.url = currentUrl == null ? "" : currentUrl;
        t.title = currentTitle == null ? "" : currentTitle;
    }

    private void newTab() {
        saveCurrentTab();
        clearPageCache();
        tabs.add(new Tab());
        tabIndex = tabs.size() - 1;
        loadHome();
    }

    private void switchTab(int index) {
        if (index < 0 || index >= tabs.size() || index == tabIndex) {
            return;
        }
        saveCurrentTab();
        clearPageCache();
        tabIndex = index;
        openTab(tabs.get(index));
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) {
            return;
        }
        Tab closing = tabs.get(index);
        String closingUrl = index == tabIndex ? currentUrl : (closing.url == null ? "" : closing.url);
        String closingTitle = index == tabIndex ? currentTitle
                : (closing.title == null ? "" : closing.title);
        if (closingUrl != null && !closingUrl.isEmpty()
                && !closingUrl.startsWith("file:///android_asset/")) {
            lastClosedUrl = closingUrl;
            lastClosedTitle = closingTitle == null ? "" : closingTitle;
        }
        if (index == tabIndex) {
            clearPageCache();
        }
        tabs.remove(index);
        if (tabs.isEmpty()) {
            tabs.add(new Tab());
            tabIndex = 0;
            loadHome();
            return;
        }
        if (index < tabIndex) {
            tabIndex--;
        } else if (index == tabIndex) {
            tabIndex = Math.min(tabIndex, tabs.size() - 1);
            openTab(tabs.get(tabIndex));
        }
    }

    private void openTab(Tab t) {
        if (t.url == null || t.url.isEmpty()
                || WebJs.HOME_URL.equals(t.url)
                || t.url.startsWith("file:///android_asset/")
                || "about:blank".equals(t.url)) {
            loadHome();
        } else {
            loadUrl(t.url);
        }
    }

    /** 重新打开最近关闭的网页（本次运行内记录）。 */
    private void reopenLastClosed() {
        if (lastClosedUrl == null || lastClosedUrl.isEmpty()) {
            toast("还没有关闭过的网页");
            return;
        }
        String url = lastClosedUrl;
        String title = lastClosedTitle;
        lastClosedUrl = "";
        lastClosedTitle = "";
        saveCurrentTab();
        Tab t = new Tab();
        t.url = url;
        t.title = title == null ? "" : title;
        tabs.add(t);
        tabIndex = tabs.size() - 1;
        openTab(t);
    }

    private void showTabsPanel() {
        final BrowserUi.Panel p = BrowserUi.listPanel(this, "标签页");
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            final Tab t = tabs.get(i);
            LinearLayout row = BrowserUi.rowAction(this,
                    t.title == null || t.title.isEmpty() ? "新标签页" : t.title,
                    t.url == null || t.url.isEmpty() ? "主页" : t.url,
                    index == tabIndex ? "当前" : "切换",
                    index == tabIndex ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        p.dismiss();
                        switchTab(index);
                    });
            row.setOnLongClickListener(v -> {
                p.dismiss();
                closeTab(index);
                toast("标签页已关闭");
                return true;
            });
            p.body.addView(row);
            p.body.addView(BrowserUi.divider(this));
        }
        p.body.addView(BrowserUi.row(this, "新建标签页", "打开一个新的主页标签", v -> {
            p.dismiss();
            newTab();
        }));
        p.addBackAction(this);
        p.show();
    }

    // ---------------- WebView ----------------

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWeb() {
        web = findViewById(R.id.lbWeb);
        configureWebView(web);
        CookieManager.getInstance().setAcceptCookie(true);
    }

    /** 新页面实例与初始 WebView 共用同一套设置与回调。 */
    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView(WebView v) {
        WebSettings s = v.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setDefaultTextEncodingName("UTF-8");
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setCacheMode(incognito ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
        s.setTextZoom(store.fontSize());
        applyUaTo(v);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            s.setForceDark(nightMode() ? WebSettings.FORCE_DARK_ON : WebSettings.FORCE_DARK_OFF);
        }
        v.setBackgroundColor(Color.TRANSPARENT);
        v.addJavascriptInterface(new Bridge(), "LB");
        v.setWebViewClient(new Client());
        v.setWebChromeClient(new Chrome());
        v.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) ->
                handleDownload(url, mimetype, contentLength, null));
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, true);
        attachEdgeGesture(v);
        // 指示器依赖 webWrap + web，必须等 web 初始化之后再创建
        setupPullToRefresh();
    }

    /** 顶栏前进后退按钮关闭时，用屏幕左右边缘横滑手势切换。 */
    private void attachEdgeGesture(final WebView target) {
        // 起点在屏幕边缘 60dp 内即可，避开系统手势导航的极窄边缘条
        final int edge = BrowserUi.dp(this, 60);
        final int trigger = BrowserUi.dp(this, 56);
        target.setOnTouchListener(new View.OnTouchListener() {
            float downX;
            float downY;
            float lastX;
            float lastY;
            float verticalAccum;
            boolean tracking;
            boolean fromLeft;
            boolean fromRight;
            boolean fired;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                // 多指捏合交给 WebView 原生处理（放大/缩小网页），边缘手势完全不介入
                if (e.getPointerCount() > 1) {
                    tracking = false;
                    fired = false;
                    verticalAccum = 0;
                    return false;
                }
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getX();
                        downY = e.getY();
                        lastX = downX;
                        lastY = downY;
                        verticalAccum = 0;
                        lastTouchAt = SystemClock.uptimeMillis();
                        fired = false;
                        tracking = true;
                        pullTracking = false;
                        pullArmed = false;
                        fromLeft = downX <= edge;
                        fromRight = downX >= v.getWidth() - edge;
                        // 「滑动显示停手隐藏」：手指按下即显示胶囊，取消待执行的隐藏
                        if (swipeIdleModeActive()) {
                            revealBarsOnSwipe();
                        }
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        if (!tracking) {
                            return false;
                        }
                        // 顶部下拉刷新：网页已在顶部时，纵向向下拖优先接管
                        if (pullTracking) {
                            handlePullMove(e.getY() - downY);
                            return true;
                        }
                        if (!fired && v == web && !refreshing && !isHome() && !immersive
                                && !fullscreenShowing && lastPageScroll <= 8) {
                            float pullDy = e.getY() - downY;
                            float pullDx = Math.abs(e.getX() - downX);
                            if (pullDy > BrowserUi.dp(BrowserActivity.this, 8) && pullDy > pullDx) {
                                pullTracking = true;
                                handlePullMove(pullDy);
                                return true;
                            }
                        }
                        float stepX = e.getX() - lastX;
                        float stepY = e.getY() - lastY;
                        lastX = e.getX();
                        lastY = e.getY();
                        lastTouchAt = SystemClock.uptimeMillis();
                        // 「滑动显示停手隐藏」：滑动中保持胶囊显示，并不断顺延停手隐藏定时
                        if (swipeIdleModeActive()) {
                            revealBarsOnSwipe();
                        }
                        // 纵向手势兜底：页面脚本没上报滚动时，也能按手指位移收放胶囊
                        if (!fired && Math.abs(stepY) > Math.abs(stepX) * 1.2f
                                && Math.abs(stepY) >= 0.5f) {
                            verticalAccum += stepY;
                            if (Math.abs(verticalAccum) >= 80) {
                                autoHideByFinger(verticalAccum);
                                verticalAccum = 0;
                            }
                        } else if (!fired && Math.abs(stepX) > Math.abs(stepY)) {
                            verticalAccum = 0;
                        }
                        if (fired) {
                            return false;
                        }
                        float dx = e.getX() - downX;
                        float dy = e.getY() - downY;
                        if (Math.abs(dx) < trigger || Math.abs(dx) < Math.abs(dy) * 1.6f) {
                            return false;
                        }
                        fired = true;
                        if (fromLeft && dx > 0) {
                            // 全屏时本次边缘手势先唤醒顶栏底栏；滑动自动隐藏则直接后退
                            if (immersive) {
                                restoreBarsFromGesture();
                                return false;
                            }
                            if (canGoBackAny()) {
                                navigateBack();
                            }
                        } else if (fromRight && dx < 0) {
                            if (immersive) {
                                restoreBarsFromGesture();
                                return false;
                            }
                            if (canGoForwardAny()) {
                                navigateForward();
                            }
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        tracking = false;
                        // 离手后仍有惯性滚动，这段时间也不做像素采样
                        lastTouchAt = SystemClock.uptimeMillis();
                        if (pullTracking) {
                            pullTracking = false;
                            boolean doRefresh = pullArmed;
                            pullArmed = false;
                            if (doRefresh) {
                                startPullRefresh();
                            } else {
                                resetPullIndicator();
                            }
                            return true;
                        }
                        // 「滑动显示停手隐藏」：停手后定时收起顶栏+底栏
                        if (swipeIdleModeActive()) {
                            scheduleSwipeIdleHide();
                        }
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    /** 下拉刷新指示器：跟随 webWrap 平移，显示下拉/松开/取消/刷新中状态。 */
    private void setupPullToRefresh() {
        if (!(webWrap instanceof FrameLayout) || web == null) {
            return;
        }
        FrameLayout host = (FrameLayout) webWrap;
        // 重建 WebView 时先移除旧指示器，避免重复叠加
        if (pullIndicator != null && pullIndicator.getParent() instanceof ViewGroup) {
            ((ViewGroup) pullIndicator.getParent()).removeView(pullIndicator);
            pullIndicator = null;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(BrowserUi.fieldBackground(this));
        box.setPadding(BrowserUi.dp(this, 10), BrowserUi.dp(this, 6),
                BrowserUi.dp(this, 10), BrowserUi.dp(this, 6));

        pullIcon = new TextView(this);
        pullIcon.setTextSize(13);
        pullIcon.setText("↓");
        pullIcon.setTextColor(BrowserUi.blue(this));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.rightMargin = BrowserUi.dp(this, 4);
        box.addView(pullIcon, ilp);

        pullSpinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        int sz = BrowserUi.dp(this, 16);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(sz, sz);
        slp.rightMargin = BrowserUi.dp(this, 6);
        pullSpinner.setVisibility(View.GONE);
        box.addView(pullSpinner, slp);

        pullHint = new TextView(this);
        pullHint.setTextSize(12);
        pullHint.setTextColor(BrowserUi.primary(this));
        pullHint.setText("下拉刷新");
        box.addView(pullHint);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = BrowserUi.dp(this, 14);
        box.setVisibility(View.GONE);
        host.addView(box, lp);
        pullIndicator = box;
    }

    /** 拖动中：按位移平移网页并刷新提示；往回拖（上拉）显示「松开取消」。 */
    private void handlePullMove(float dy) {
        if (pullIndicator == null) {
            return;
        }
        webWrap.setTranslationY(Math.max(0, dy * 0.55f));
        pullIndicator.setVisibility(View.VISIBLE);
        if (dy <= 0) {
            pullArmed = false;
            pullHint.setText("松开取消");
            pullIcon.setText("↑");
            pullIcon.setTextColor(BrowserUi.secondary(this));
        } else if (dy * 0.55f >= BrowserUi.dp(this, PULL_TRIGGER_DP)) {
            pullArmed = true;
            pullHint.setText("松开刷新");
            pullIcon.setText("↓");
            pullIcon.setTextColor(BrowserUi.blue(this));
        } else {
            pullArmed = false;
            pullHint.setText("下拉刷新");
            pullIcon.setText("↓");
            pullIcon.setTextColor(BrowserUi.blue(this));
        }
    }

    /** 松手且已过阈值：真正刷新。加载完成或 10 秒超时后收起。 */
    private void startPullRefresh() {
        refreshing = true;
        if (pullIndicator != null) {
            pullIndicator.setVisibility(View.VISIBLE);
            pullIcon.setVisibility(View.GONE);
            pullSpinner.setVisibility(View.VISIBLE);
            pullHint.setText("正在刷新…");
        }
        webWrap.animate().translationY(BrowserUi.dp(this, 52)).setDuration(160).start();
        main.removeCallbacks(pullTimeout);
        main.postDelayed(pullTimeout, 10000);
        if (web != null) {
            web.reload();
        }
    }

    private void finishPullRefresh() {
        if (!refreshing) {
            return;
        }
        refreshing = false;
        main.removeCallbacks(pullTimeout);
        webWrap.animate().translationY(0).setDuration(180).start();
        if (pullIndicator == null) {
            return;
        }
        pullIndicator.animate().alpha(0f).setDuration(140).withEndAction(() -> {
            pullIndicator.setVisibility(View.GONE);
            pullIndicator.setAlpha(1f);
            pullSpinner.setVisibility(View.GONE);
            pullIcon.setVisibility(View.VISIBLE);
            pullHint.setText("下拉刷新");
        }).start();
    }

    /** 未过阈值松手：回弹，不刷新。 */
    private void resetPullIndicator() {
        webWrap.animate().translationY(0).setDuration(180).start();
        if (pullIndicator == null) {
            return;
        }
        pullIndicator.animate().alpha(0f).setDuration(140).withEndAction(() -> {
            pullIndicator.setVisibility(View.GONE);
            pullIndicator.setAlpha(1f);
        }).start();
    }

    /** 边缘手势唤醒胶囊：全屏先退出全屏，手动隐藏则恢复显示；滑动自动隐藏不拦截。 */
    private void restoreBarsFromGesture() {
        if (immersive) {
            setFullscreenMode(false);
            return;
        }
        autoHidden = false;
        applyBarSettings();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode()) {
            return;
        }
        // 回到前台时检查剪贴板里是否有可打开的链接
        main.removeCallbacks(clipCheckTask);
        main.postDelayed(clipCheckTask, 600);
    }

    /** 读取剪贴板文本：单行、长度合理才返回。 */
    private String clipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                return null;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return null;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            if (cs == null) {
                return null;
            }
            String s = cs.toString().trim();
            if (s.isEmpty() || s.length() > 1200
                    || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
                return null;
            }
            return s;
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 文本若是可访问的网页链接则返回补全后的地址，否则返回 null。 */
    private String asWebLink(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        if (v.length() < 4 || v.indexOf(' ') >= 0) {
            return null;
        }
        String lower = v.toLowerCase(Locale.US);
        String url;
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            url = v;
        } else if (lower.startsWith("www.")) {
            url = "https://" + v;
        } else if (looksLikeUrl(v) && v.indexOf('/') < 0) {
            url = "https://" + v;
        } else {
            return null;
        }
        try {
            String host = Uri.parse(url).getHost();
            if (host == null || host.isEmpty()) {
                return null;
            }
            if (!host.contains(".") && !"localhost".equals(host)) {
                return null;
            }
            return url;
        } catch (Exception e) {
            return null;
        }
    }

    private void checkClipboardLink() {
        if (store == null || isFinishing()) {
            return;
        }
        if (!store.clipTip()) {
            removeClipTip();
            return;
        }
        String text = clipboardText();
        if (text == null || text.equals(lastClipText)) {
            return;
        }
        String url = asWebLink(text);
        lastClipText = text;
        if (url != null && url.equals(currentUrl)) {
            return;
        }
        showClipTip(text, url);
    }

    /** 顶部浮出提示条（地址栏下方）：链接可直接打开，纯文字可直接搜索。 */
    private void showClipTip(final String text, final String url) {
        removeClipTip();
        ViewGroup content = findViewById(R.id.lbContent);
        if (content == null) {
            return;
        }
        final boolean isLink = url != null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(BrowserUi.fieldBackground(this));
        int ph = BrowserUi.dp(this, 14);
        int pv = BrowserUi.dp(this, 6);
        box.setPadding(ph, pv, BrowserUi.dp(this, 8), pv);

        String show = isLink ? url.replaceFirst("^https?://", "") : text;
        if (show.length() > 22) {
            show = show.substring(0, 20) + "…";
        }
        TextView label = BrowserUi.text(this,
                (isLink ? "打开剪贴板链接：" : "搜索剪贴板内容：") + show, 12.5f,
                BrowserUi.primary(this), false);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        box.addView(label, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView open = BrowserUi.text(this, isLink ? "打开" : "搜索", 13f,
                BrowserUi.blue(this), true);
        open.setPadding(BrowserUi.dp(this, 10), BrowserUi.dp(this, 4),
                BrowserUi.dp(this, 10), BrowserUi.dp(this, 4));
        open.setOnClickListener(v -> {
            removeClipTip();
            if (isLink) {
                loadUrl(url);
            } else {
                openUrlInNewPage(searchUrl(text));
            }
        });
        box.addView(open);

        TextView close = BrowserUi.text(this, "✕", 14f, BrowserUi.secondary(this), false);
        close.setPadding(BrowserUi.dp(this, 8), BrowserUi.dp(this, 4),
                BrowserUi.dp(this, 8), BrowserUi.dp(this, 4));
        close.setOnClickListener(v -> removeClipTip());
        box.addView(close);

        // 放在地址栏下方，宽度随内容收缩并居中（不再通栏）
        int topBarBottom = statusBarInset + BrowserUi.dp(this, 6) + measuredTopBarHeight();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.leftMargin = BrowserUi.dp(this, 10);
        lp.rightMargin = BrowserUi.dp(this, 10);
        lp.topMargin = topBarBottom + BrowserUi.dp(this, 8);
        content.addView(box, lp);
        clipTip = box;
        box.setAlpha(0f);
        box.animate().alpha(1f).setDuration(180).start();
        main.postDelayed(clipTipTimeout, 8000);
    }

    private void removeClipTip() {
        main.removeCallbacks(clipTipTimeout);
        if (clipTip == null) {
            return;
        }
        final View v = clipTip;
        clipTip = null;
        v.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            ViewParent parent = v.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(v);
            }
        }).start();
    }

    private boolean nightMode() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    // ---------------- 返回快照 ----------------

    /** 返回前截一张当前页面快照盖住 WebView，目标页可见后再淡出，避免返回时白屏重刷。 */
    private void goBackWithSnapshot() {
        if (web == null || !web.canGoBack()) {
            return;
        }
        keepBarsHiddenOnNextPage = autoHidden;
        restoreScrollOnBack = true;
        // 同文档返回时 onPageFinished 不会触发，超时后清掉标记
        main.postDelayed(() -> restoreScrollOnBack = false, 4000);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || backSnapshot == null
                || web.getWidth() <= 0 || web.getHeight() <= 0) {
            web.goBack();
            return;
        }
        try {
            final Bitmap bmp = Bitmap.createBitmap(web.getWidth(), web.getHeight(),
                    Bitmap.Config.ARGB_8888);
            int[] loc = new int[2];
            web.getLocationInWindow(loc);
            Rect src = new Rect(loc[0], loc[1],
                    loc[0] + web.getWidth(), loc[1] + web.getHeight());
            PixelCopy.request(getWindow(), src, bmp, result -> {
                if (result == PixelCopy.SUCCESS) {
                    backSnapshot.animate().cancel();
                    backSnapshot.setAlpha(1f);
                    backSnapshot.setImageBitmap(bmp);
                    backSnapshot.setVisibility(View.VISIBLE);
                    main.removeCallbacks(snapshotHideTask);
                    main.postDelayed(snapshotHideTask, 1500);
                }
                if (web != null) {
                    web.goBack();
                }
            }, main);
        } catch (Exception e) {
            web.goBack();
        }
    }

    /** 新页面首帧可见后淡出快照。 */
    private void hideSnapshot() {
        main.removeCallbacks(snapshotHideTask);
        if (backSnapshot == null || backSnapshot.getVisibility() != View.VISIBLE) {
            return;
        }
        backSnapshot.animate().cancel();
        backSnapshot.animate().alpha(0f).setDuration(150).withEndAction(() -> {
            if (backSnapshot == null) {
                return;
            }
            backSnapshot.setVisibility(View.GONE);
            backSnapshot.setImageDrawable(null);
            backSnapshot.setAlpha(1f);
        }).start();
    }

    /** 返回时按 URL 恢复目标页之前的滚动位置。 */
    private void restoreScrollIfNeeded(WebView view, String url) {
        if (!restoreScrollOnBack) {
            return;
        }
        restoreScrollOnBack = false;
        if (view == null) {
            return;
        }
        Integer y = scrollPositions.get(url == null ? "" : url);
        if (y == null || y <= 0) {
            return;
        }
        final int pos = y;
        restoringScroll = true;
        applyScrollTo(view, pos);
        view.postDelayed(() -> applyScrollTo(view, pos), 450);
        view.postDelayed(() -> restoringScroll = false, 1000);
    }

    private void applyScrollTo(WebView view, int y) {
        if (view == null) {
            return;
        }
        view.evaluateJavascript("(function(){try{window.scrollTo(0," + y
                + ");}catch(e){}})();", null);
    }

    // ---------------- 页面实例缓存（返回不重新加载） ----------------

    private boolean canGoBackAny() {
        return !cachedBack.isEmpty() || (web != null && web.canGoBack());
    }

    private boolean canGoForwardAny() {
        return !cachedForward.isEmpty() || (web != null && web.canGoForward());
    }

    /** 后退：优先切回缓存的页面实例（原样、不加载），没有缓存再走 WebView 内部历史。 */
    private void navigateBack() {
        if (!cachedBack.isEmpty()) {
            hideSnapshot();
            WebView prev = cachedBack.remove(cachedBack.size() - 1);
            WebView old = web;
            if (old != null) {
                old.onPause();
                old.setVisibility(View.INVISIBLE);
                if (cachedForward.size() >= PAGE_CACHE_LIMIT) {
                    destroyWebView(cachedForward.remove(0));
                }
                cachedForward.add(old);
            }
            activateWeb(prev);
            return;
        }
        if (web != null && web.canGoBack()) {
            goBackWithSnapshot();
        }
    }

    /** 前进：同样优先切回缓存页。 */
    private void navigateForward() {
        if (!cachedForward.isEmpty()) {
            hideSnapshot();
            WebView next = cachedForward.remove(cachedForward.size() - 1);
            WebView old = web;
            if (old != null) {
                old.onPause();
                old.setVisibility(View.INVISIBLE);
                if (cachedBack.size() >= PAGE_CACHE_LIMIT) {
                    destroyWebView(cachedBack.remove(0));
                }
                cachedBack.add(old);
            }
            activateWeb(next);
            return;
        }
        if (web != null && web.canGoForward()) {
            keepBarsHiddenOnNextPage = autoHidden;
            web.goForward();
        }
    }

    /** 打开链接 / 新网址：当前页留在缓存里，新建 WebView 加载目标页。 */
    private void openUrlInNewPage(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        String lower = url.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            loadUrl(url);
            return;
        }
        if (web != null && !currentUrl.isEmpty()
                && (currentUrl.startsWith("http://") || currentUrl.startsWith("https://"))) {
            WebView old = web;
            old.onPause();
            old.setVisibility(View.INVISIBLE);
            cachedBack.add(old);
            while (cachedBack.size() > PAGE_CACHE_LIMIT) {
                destroyWebView(cachedBack.remove(0));
            }
            clearForwardCache();
            WebView nv = createWebView();
            web = nv;
            nv.setVisibility(View.VISIBLE);
            nv.onResume();
            hideSnapshot();
        }
        loadUrl(url);
    }

    private WebView createWebView() {
        WebView v = new WebView(this);
        v.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        configureWebView(v);
        ViewGroup wrap = findViewById(R.id.lbWebWrap);
        if (wrap != null) {
            wrap.addView(v, 0);
        }
        return v;
    }

    private void destroyWebView(WebView v) {
        if (v == null) {
            return;
        }
        try {
            ViewParent parent = v.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(v);
            }
            v.removeJavascriptInterface("LB");
            v.stopLoading();
            v.destroy();
        } catch (Exception ignored) {
        }
    }

    private void clearPageCache() {
        for (WebView v : cachedBack) {
            destroyWebView(v);
        }
        cachedBack.clear();
        clearForwardCache();
    }

    private void clearForwardCache() {
        for (WebView v : cachedForward) {
            destroyWebView(v);
        }
        cachedForward.clear();
    }

    /** 切回缓存页：恢复地址、标题与胶囊状态，页面本身不重新加载。 */
    private void activateWeb(WebView v) {
        if (v == null) {
            return;
        }
        web = v;
        v.setVisibility(View.VISIBLE);
        v.onResume();
        v.requestFocus();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            v.getSettings().setForceDark(nightMode()
                    ? WebSettings.FORCE_DARK_ON : WebSettings.FORCE_DARK_OFF);
        }
        String u = v.getUrl();
        currentUrl = u == null ? "" : u;
        String t = v.getTitle();
        currentTitle = t == null ? "" : t;
        markMode = false;
        autoHidden = false;
        lastPageScroll = 0;
        updateAddress(currentUrl);
        saveCurrentTab();
        applyBarSettings();
        updateVideoBadge();
        // 切回缓存的主页时同步最新书签与壁纸
        if (isHome()) {
            applyHomeConfig();
        }
    }

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri u = request.getUrl();
            if (handleScheme(u)) {
                return true;
            }
            if (view != web || !request.isForMainFrame() || request.isRedirect()) {
                return false;
            }
            String url = u.toString();
            String base = url.split("#")[0];
            String curBase = currentUrl == null ? "" : currentUrl.split("#")[0];
            if (url.equals(currentUrl) || base.equals(curBase)) {
                return false;
            }
            // 用户点链接 / 页面脚本跳转：新建页面实例加载，当前页留在缓存里，返回时原样恢复
            openUrlInNewPage(url);
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            if (request.isForMainFrame()) {
                return null;
            }
            String url = request.getUrl().toString();
            sniffer.onRequest(url);
            if (AdBlocker.shouldBlock(BrowserActivity.this, url)) {
                blockedCount.incrementAndGet();
                return new WebResourceResponse("text/plain", "utf-8",
                        new ByteArrayInputStream(new byte[0]));
            }
            return null;
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            if (view != web) {
                return;
            }
            currentUrl = url == null ? "" : url;
            currentTitle = "";
            markMode = false;
            if (keepBarsHiddenOnNextPage) {
                // 返回/前进前胶囊是滑动隐藏的，新页面继续隐藏，滚动上滑再出现
                keepBarsHiddenOnNextPage = false;
            } else {
                autoHidden = false;
            }
            lastPageScroll = 0;
            pendingScrollDy = 0;
            stopScrimSampler();
            applyBarSettings();
            // 加载一开始就铺好状态栏底色，避免先露出液态背景再跳色
            if (isHome()) {
                resetStatusBar();
                if (statusScrim != null) {
                    statusScrim.setBackgroundColor(Color.TRANSPARENT);
                }
            } else {
                prepareStatusScrimFallback();
            }
            // 尽早挂上媒体探测钩子，避免页面脚本先创建 blob 播放列表
            view.evaluateJavascript(WebJs.BASE, null);
            // dvh 兼容垫片：老 WebView 上让 100dvh 布局的页面恢复滚动
            view.evaluateJavascript(WebJs.FIX_VIEWPORT, null);
            // 油猴脚本尽早注入一次，页面加载完成后再补一次（脚本自带去重）
            String us = UserScripts.buildFor(store.scripts(), currentUrl);
            if (!us.isEmpty()) {
                view.evaluateJavascript(us, null);
            }
            sniffer.beginPage(currentUrl);
            updateAddress(currentUrl);
            if (progress != null) {
                progress.setVisibility(View.VISIBLE);
                progress.setProgress(0);
            }
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            if (view != web) {
                return;
            }
            // 首帧可见时主题色已解析，尽量提前取到网页底色
            syncStatusBarTone(view);
            view.evaluateJavascript(WebJs.FIX_VIEWPORT, null);
            hideSnapshot();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view != web) {
                return;
            }
            // 下拉刷新触发的重载在这里收起指示器
            finishPullRefresh();
            currentUrl = url == null ? "" : url;
            injectScripts();
            syncStatusBarTone(view);
            view.evaluateJavascript(WebJs.FIX_VIEWPORT, null);
            // 页面稳定后再取顶部真实像素校准一次，渐变背景也能无缝
            view.postDelayed(() -> sampleWebTopPixel(view), 260);
            startScrimSampler();
            if (!isHome() && !incognito) {
                store.addHistory(currentUrl, currentTitle);
                scheduleAutoUpload();
            }
            updateAddress(currentUrl);
            saveCurrentTab();
            // 主页加载完成后应用壁纸、Logo、书签与搜索引擎
            if (isHome()) {
                applyHomeConfig();
            }
            restoreScrollIfNeeded(view, url);
            hideSnapshot();
            if (progress != null) {
                progress.setVisibility(View.GONE);
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request,
                                    android.webkit.WebResourceError error) {
            if (view != web) {
                return;
            }
            if (request.isForMainFrame()) {
                if (progress != null) {
                    progress.setVisibility(View.GONE);
                }
                hideSnapshot();
                toast("页面加载失败，请检查网络或网址");
            }
        }

        @Override
        public void onReceivedSslError(WebView view,
                                       android.webkit.SslErrorHandler handler,
                                       android.net.http.SslError error) {
            if (view != web) {
                handler.cancel();
                return;
            }
            handler.cancel();
            toast("该网站证书不受信任，已停止加载");
        }

    }

    private class Chrome extends WebChromeClient {
        @Override
        public void onReceivedTitle(WebView view, String title) {
            if (view != web) {
                return;
            }
            currentTitle = title == null ? "" : title;
            if (BrowserStore.ADDRESS_TITLE.equals(store.addressMode())) {
                updateAddress(currentUrl);
            }
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            if (view != web || progress == null) {
                return;
            }
            if (newProgress >= 100) {
                progress.setVisibility(View.GONE);
            } else {
                progress.setVisibility(View.VISIBLE);
                progress.setProgress(newProgress);
            }
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (fullscreenShowing) {
                callback.onCustomViewHidden();
                return;
            }
            // 全屏播放只走网页自己的播放器：容器里只放 WebView 交来的全屏画面，
            // 不再叠加 App 自建的工具条与手势层，也不强制横竖屏。
            fullscreenShowing = true;
            customViewCallback = callback;
            immersiveBeforeVideo = immersive;
            orientationBeforeVideo = Integer.MIN_VALUE;
            // 视频全屏必须真正铺满整屏：隐藏系统栏，并让内容区不再为刘海/系统栏留边，
            // 否则横屏时全屏容器被内缩，会露出窗口底色的白边。
            setFullscreenMode(true);
            fullscreen.removeAllViews();
            view.setBackgroundColor(Color.BLACK);
            fullscreen.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            // 右边缘播放入口：横竖屏/下载/小窗三个按钮常显，不做收纳
            fullscreen.addView(buildVideoActions(), buildVideoActionsParams());
            fullscreen.setBackgroundColor(Color.BLACK);
            fullscreen.setVisibility(View.VISIBLE);
            fillScreenInsets();
            if (web != null) {
                web.evaluateJavascript(FULLSCREEN_BLACK_CSS, null);
            }
            updateBarVisibility(true);
        }

        @Override
        public void onHideCustomView() {
            fullscreenShowing = false;
            customViewCallback = null;
            fullscreen.removeAllViews();
            fullscreen.setVisibility(View.GONE);
            if (!immersiveBeforeVideo) {
                setFullscreenMode(false);
            }
            restoreScreenInsets();
            // 退出视频全屏，恢复顶/底胶囊
            updateBarVisibility(true);
            if (orientationBeforeVideo != Integer.MIN_VALUE) {
                setRequestedOrientation(orientationBeforeVideo);
                orientationBeforeVideo = Integer.MIN_VALUE;
            }
        }

        @Override
        public boolean onShowFileChooser(WebView webView,
                                         ValueCallback<Uri[]> callback,
                                         FileChooserParams params) {
            if (fileCallback != null) {
                fileCallback.onReceiveValue(null);
            }
            fileCallback = callback;
            try {
                filePicker.launch(new String[]{"*/*"});
            } catch (Exception e) {
                fileCallback = null;
                return false;
            }
            return true;
        }
    }

    /** 非 http/https 由系统处理；返回 true 表示 WebView 不再接管。 */
    private boolean handleScheme(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);
        if (scheme.equals("http") || scheme.equals("https") || scheme.equals("file")
                || scheme.equals("about") || scheme.equals("javascript")
                || scheme.equals("data")) {
            return false;
        }
        if (scheme.equals("blob")) {
            toast("流式媒体暂不支持直接下载");
            return true;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toast("没有可打开该链接的应用");
        }
        return true;
    }

    // ---------------- 导航 ----------------

    private void navigate(String input) {
        String v = input == null ? "" : input.trim();
        if (v.isEmpty()) {
            return;
        }
        String lower = v.toLowerCase(Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("file:") || lower.startsWith("about:")
                || lower.startsWith("javascript:") || lower.startsWith("data:")) {
            openUrlInNewPage(v);
            return;
        }
        if (looksLikeUrl(v)) {
            openUrlInNewPage("https://" + v);
            return;
        }
        openUrlInNewPage(searchUrl(v));
    }

    private boolean looksLikeUrl(String v) {
        if (v.indexOf(' ') >= 0 || v.indexOf('\n') >= 0) {
            return false;
        }
        if (v.startsWith("localhost")) {
            return true;
        }
        int dot = v.indexOf('.');
        return dot > 0 && dot < v.length() - 1;
    }

    private void loadUrl(String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        currentUrl = url;
        address.clearFocus();
        hideKeyboard();
        hideSnapshot();
        restoreScrollOnBack = false;
        web.loadUrl(url);
    }

    private void loadHome() {
        clearPageCache();
        markMode = false;
        autoHidden = false;
        lastPageScroll = 0;
        applyBarSettings();
        String custom = store.homeUrl();
        if (custom != null && !custom.isEmpty()) {
            loadUrl(custom);
            return;
        }
        currentUrl = WebJs.HOME_URL;
        currentTitle = "主页";
        address.setText("");
        address.clearFocus();
        hideKeyboard();
        sniffer.beginPage(WebJs.HOME_URL);
        web.loadUrl(WebJs.HOME_URL);
    }

    private boolean isHome() {
        return currentUrl == null || currentUrl.isEmpty()
                || currentUrl.equals(WebJs.HOME_URL)
                || currentUrl.startsWith("file:///android_asset/")
                || currentUrl.equals("about:blank");
    }

    private void updateAddress(String url) {
        if (address == null || address.hasFocus()) {
            return;
        }
        if (isHome()) {
            address.setText("");
            return;
        }
        String text = url == null ? "" : url;
        // 地址栏可切换显示网址或网页名称
        if (BrowserStore.ADDRESS_TITLE.equals(store.addressMode())
                && currentTitle != null && !currentTitle.isEmpty()) {
            text = currentTitle;
        } else {
            // 网址模式只显示开头（域名），超长时截断尾部
            text = headOfUrl(text);
        }
        address.setText(text);
        // 停在开头，避免单行输入框自动滚动到尾部
        address.setSelection(0);
        address.scrollTo(0, 0);
    }

    /** 从网址开头显示（保留 http 等协议头），按输入框实际宽度截断尾部并加省略号。 */
    private String headOfUrl(String url) {
        String show = url == null ? "" : url;
        if (show.isEmpty()) {
            return show;
        }
        TextPaint tp = address.getPaint();
        int avail = address.getWidth() - address.getPaddingLeft() - address.getPaddingRight();
        if (avail <= 0) {
            avail = getResources().getDisplayMetrics().widthPixels - BrowserUi.dp(this, 210);
        }
        if (avail <= 0 || tp.measureText(show) <= avail) {
            return show;
        }
        float limit = avail - tp.measureText("…");
        if (limit <= 0) {
            return "…";
        }
        int n = tp.breakText(show, true, limit, null);
        if (n <= 0) {
            return "…";
        }
        return show.substring(0, n) + "…";
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        }
    }

    private void injectScripts() {
        if (web == null) {
            return;
        }
        web.evaluateJavascript(WebJs.BASE, null);
        applyAdCss();
        if (AdBlocker.enabled(this)) {
            // 拦截非用户手势触发的自动弹窗，并清理残留的广告 iframe
            web.evaluateJavascript(WebJs.POPUP_GUARD, null);
            web.evaluateJavascript(WebJs.adClean(AdBlocker.hostListJson()), null);
        }
        web.evaluateJavascript(markMode ? WebJs.MARK_ON : WebJs.MARK_OFF, null);
        String us = UserScripts.buildFor(store.scripts(), currentUrl);
        if (!us.isEmpty()) {
            web.evaluateJavascript(us, null);
        }
    }

    private String hostOf(String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.toLowerCase(Locale.US);
        } catch (Exception e) {
            return "";
        }
    }

    private void updateVideoBadge() {
        int n = sniffer == null ? 0 : sniffer.count();
        if (videoBadge == null) {
            return;
        }
        // 视频角标只在第三个槽位被设为「视频探测」时显示
        if (n <= 0 || !"video".equals(store.dockAction(3))) {
            videoBadge.setVisibility(View.GONE);
        } else {
            videoBadge.setText(n > 99 ? "99+" : String.valueOf(n));
            videoBadge.setVisibility(View.VISIBLE);
        }
    }

    // ---------------- 胶囊显隐与透明度 ----------------

    /** 「滑动显示停手隐藏」当前是否生效：开关开启 + 普通网页 + 非全屏/沉浸（三种胶囊位置都支持）。 */
    private boolean swipeIdleModeActive() {
        return store != null && store.swipeShowIdleHide()
                && !isHome() && !immersive && !fullscreenShowing;
    }

    /** 滑动时显示顶栏+底栏：清掉隐藏态并取消待执行的隐藏定时。 */
    private void revealBarsOnSwipe() {
        main.removeCallbacks(swipeIdleHideTask);
        if (swipeIdleHidden || autoHidden) {
            swipeIdleHidden = false;
            autoHidden = false;
            updateBarVisibility(true);
        }
    }

    /** 停手后定时收起顶栏+底栏（覆盖惯性滚动，手指离屏后才真正收）。 */
    private final Runnable swipeIdleHideTask = new Runnable() {
        @Override
        public void run() {
            if (!swipeIdleModeActive() || isFinishing()) {
                return;
            }
            if (SystemClock.uptimeMillis() - lastTouchAt < 650) {
                main.postDelayed(this, 400);
                return;
            }
            if (!swipeIdleHidden) {
                swipeIdleHidden = true;
                updateBarVisibility(true);
            }
        }
    };

    private void scheduleSwipeIdleHide() {
        if (!swipeIdleModeActive()) {
            return;
        }
        main.removeCallbacks(swipeIdleHideTask);
        main.postDelayed(swipeIdleHideTask, 1000);
    }

    private boolean topHiddenNow() {
        // 「仅顶栏独立」时顶栏常显，滑动/停手只隐藏底栏
        boolean topFixed = BrowserStore.BAR_PLACE_TOP.equals(store.barMode());
        boolean idle = !topFixed && swipeIdleHidden && swipeIdleModeActive();
        boolean auto = !topFixed && autoHidden;
        return idle || auto || fullscreenShowing || immersive;
    }

    private boolean bottomHiddenNow() {
        boolean idle = swipeIdleHidden && swipeIdleModeActive();
        return idle || autoHidden || fullscreenShowing || immersive;
    }

    /** 手动开关、悬浮模式、透明度、导航按钮统一刷新（无动画）。 */
    private void applyBarSettings() {
        if (topBar == null || dockHost == null || webWrap == null || handle == null) {
            return;
        }
        // 手动切换模式/开关时，清掉「停手隐藏」的临时状态与定时
        main.removeCallbacks(swipeIdleHideTask);
        // 新模式开启且是普通网页时，初始就收起胶囊（滑动才唤出）；否则显示
        swipeIdleHidden = swipeIdleModeActive();
        updateBarAlpha();
        updateWebGeometry();
        updateBarVisibility(false);
        // 恢复小横条：仅全屏/沉浸外的手动隐藏场景已移除，这里不再显示
        handle.setVisibility(View.GONE);
        // 切换胶囊位置模式时，liquidBg 立即按当前网页色染色，避免闪烁
        if (liquidBg != null
                && !BrowserStore.BAR_FLOAT_BOTH.equals(store.barMode())
                && !immersive && !isHome() && lastScrimColor != 0) {
            liquidBg.setBackgroundColor(lastScrimColor);
        }
    }

    /** 全屏模式：隐藏顶/底栏与系统栏，返回键或点底部小横条退出。 */
    private void setFullscreenMode(boolean on) {
        immersive = on;
        applyBarSettings();
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (on) {
            stopScrimSampler();
            controller.hide(WindowInsetsCompat.Type.systemBars());
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
            // 回到非全屏：状态栏色块与图标明暗按当前页面重新校准
            if (isHome()) {
                resetStatusBar();
                if (statusScrim != null) {
                    statusScrim.setBackgroundColor(Color.TRANSPARENT);
                }
            } else if (lastScrimColor != 0) {
                applyScrimColor(lastScrimColor);
            }
            if (webWrap != null) {
                webWrap.post(this::updateStatusScrim);
            }
            startScrimSampler();
        }
    }

    /** 视频全屏：清掉内容区为系统栏/刘海让出的内边距，让全屏画面铺到屏幕四边。 */
    private void fillScreenInsets() {
        View content = findViewById(android.R.id.content);
        if (content != null) {
            content.setPadding(0, 0, 0, 0);
            content.requestApplyInsets();
        }
        if (fullscreen != null) {
            fullscreen.requestLayout();
        }
    }

    /** 退出视频全屏：重新下发 insets，把系统栏/刘海留边还原。 */
    private void restoreScreenInsets() {
        View content = findViewById(android.R.id.content);
        if (content != null) {
            content.requestApplyInsets();
        }
        if (webWrap != null) {
            webWrap.requestLayout();
        }
    }

    private void updateBarAlpha() {
        int bgAlpha = Math.round(255 * store.barAlpha() / 100f);
        applyBgAlpha(address, bgAlpha);
        for (int id : TOP_IDS) {
            applyBgAlpha(findViewById(id), bgAlpha);
        }
        Drawable dockBg = dock == null ? null : dock.getBackground();
        if (dockBg != null) {
            dockBg.mutate().setAlpha(bgAlpha);
        }
        // 设置页（弹窗）也跟随同一透明度
        BrowserUi.setPanelAlpha(bgAlpha);
    }

    private void applyBgAlpha(View v, int alpha) {
        if (v == null) {
            return;
        }
        Drawable bg = v.getBackground();
        if (bg != null) {
            bg.mutate().setAlpha(alpha);
        }
    }

    /** 网页左右铺满；按 barMode 分别决定顶栏/底栏是占位还是悬浮。 */
    private void updateWebGeometry() {
        if (webWrap == null) {
            return;
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) webWrap.getLayoutParams();
        boolean topPlaced = store.topBarPlaced();
        boolean bottomPlaced = store.bottomBarPlaced();
        // 全屏/沉浸/双栏都收起时才铺满；只收一栏时，占位那一栏继续留白（背景已染网页色）
        boolean fullBleed = immersive || fullscreenShowing
                || (topHiddenNow() && bottomHiddenNow());
        int top = 0;
        int bottom = 0;
        if (!fullBleed) {
            if (topPlaced && !topHiddenNow()) {
                top += statusBarInset + BrowserUi.dp(this, 6) + measuredTopBarHeight();
            }
            if (bottomPlaced && !bottomHiddenNow()) {
                bottom += measuredDockHeight() + BrowserUi.dp(this, 8);
            }
        }
        // 非全屏时状态栏区域只留给背景（液态渐变 / 页面底色），网页不从状态栏下面穿过去
        if (!immersive && top < statusBarInset) {
            top = statusBarInset;
        }
        if (lp.leftMargin != 0 || lp.rightMargin != 0
                || lp.topMargin != top || lp.bottomMargin != bottom) {
            lp.setMargins(0, top, 0, bottom);
            webWrap.setLayoutParams(lp);
        }
        if (webRadiusPx != 0) {
            webRadiusPx = 0;
            webWrap.setClipToOutline(false);
            webWrap.invalidateOutline();
        }
        webWrap.post(this::updateStatusScrim);
    }

    /** 状态栏色块一直铺到网页顶端；全屏时系统栏隐藏，色块高度归零让页面真正铺满。 */
    private void updateStatusScrim() {
        if (statusScrim == null || webWrap == null) {
            return;
        }
        int height = immersive ? 0 : Math.max(webWrap.getTop(), statusBarInset);
        ViewGroup.LayoutParams lp = statusScrim.getLayoutParams();
        if (lp.height != height) {
            lp.height = height;
            statusScrim.setLayoutParams(lp);
        }
    }

    private int measuredTopBarHeight() {
        if (topBarHeight <= 0) {
            topBarHeight = topBar == null ? 0 : topBar.getHeight();
            if (topBarHeight <= 0) {
                topBarHeight = BrowserUi.dp(this, 42);
            }
        }
        return topBarHeight;
    }

    private int measuredDockHeight() {
        if (dockHeight <= 0) {
            dockHeight = dock == null ? 0 : dock.getHeight();
            if (dockHeight <= 0) {
                dockHeight = BrowserUi.dp(this, 58);
            }
        }
        return dockHeight;
    }

    /** 显隐只做透明度与位移，不重排布局，滑动时不会闪动。 */
    private void updateBarVisibility(boolean animate) {
        animateBar(topBar, topHiddenNow(), -1, animate);
        animateBar(dockHost, bottomHiddenNow(), 1, animate);
    }

    private void animateBar(final View v, final boolean hide, final int direction,
                            boolean animate) {
        if (v == null) {
            return;
        }
        v.animate().cancel();
        boolean shown = v.getVisibility() == View.VISIBLE && v.getAlpha() > 0.01f;
        if (!animate) {
            v.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
            v.setAlpha(hide ? 0f : 1f);
            v.setTranslationY(0f);
            v.setClickable(!hide);
            return;
        }
        if (hide == !shown) {
            return;
        }
        float offset = direction < 0 ? -v.getHeight() * 0.9f : v.getHeight() * 0.9f;
        if (hide) {
            v.animate().alpha(0f).translationY(offset).setDuration(190)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(() -> {
                        v.setVisibility(View.INVISIBLE);
                        v.setTranslationY(0f);
                        v.setClickable(false);
                    }).start();
        } else {
            v.setVisibility(View.VISIBLE);
            v.setClickable(true);
            v.setAlpha(0f);
            v.setTranslationY(offset);
            v.animate().alpha(1f).translationY(0f).setDuration(220)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    /** 网页滚动回调：记录滚动位置，悬浮模式下自动收放胶囊。 */
    private void onPageScroll(float y, float reportedDelta) {
        // 「滑动显示停手隐藏」模式：显隐完全由 touch 事件驱动，不走这里的 autoHidden 方向逻辑
        if (swipeIdleModeActive()) {
            lastPageScroll = y;
            return;
        }
        if (!currentUrl.isEmpty() && !isHome() && y > 0) {
            if (scrollPositions.size() > 300) {
                scrollPositions.clear();
            }
            scrollPositions.put(currentUrl, (int) y);
        }
        if (store == null || !store.autoHide()
                || isHome() || restoringScroll) {
            lastPageScroll = y;
            return;
        }
        float dy = reportedDelta != 0 ? reportedDelta : y - lastPageScroll;
        lastPageScroll = y;
        long now = SystemClock.uptimeMillis();
        boolean byFinger = now - lastTouchAt < 500;
        if (Math.abs(dy) >= 0.5f) {
            lastJsScrollAt = now;
            if (!byFinger) {
                // 页面加载、锚点跳转、自动播放这类程序化滚动不参与收放
                pendingScrollDy = 0;
            } else {
                // 方向反转时从当前步进重新累计，避免上一段位移抵消这次滑动
                if (pendingScrollDy * dy < 0) {
                    pendingScrollDy = 0;
                }
                pendingScrollDy += dy;
            }
        }
        if (!byFinger || now - lastBarToggle < 320) {
            return;
        }
        // H5 常把正文放在内部容器里滚，此时 window 位置恒为 0，不能再用 y 作为门槛
        if (pendingScrollDy >= 48 && !autoHidden) {
            autoHidden = true;
            lastBarToggle = now;
            pendingScrollDy = 0;
            updateBarVisibility(true);
        } else if (pendingScrollDy <= -48 && autoHidden) {
            autoHidden = false;
            lastBarToggle = now;
            pendingScrollDy = 0;
            updateBarVisibility(true);
        }
    }

    /** 手势兜底：JS 没上报滚动（如 transform 滚动或脚本失效）时，按手指位移收放胶囊。 */
    private void autoHideByFinger(float fingerDelta) {
        if (swipeIdleModeActive()) {
            return;
        }
        if (store == null || !store.autoHide()
                || isHome() || restoringScroll) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastJsScrollAt < 250 || now - lastBarToggle < 320) {
            return;
        }
        // 手指向上滑内容向下走，对应正向滚动位移
        float dy = -fingerDelta;
        if (dy >= 48 && !autoHidden) {
            autoHidden = true;
            lastBarToggle = now;
            updateBarVisibility(true);
        } else if (dy <= -48 && autoHidden) {
            autoHidden = false;
            lastBarToggle = now;
            updateBarVisibility(true);
        }
    }

    // ---------------- 状态栏跟随网页 ----------------

    /** 页面刚开始加载时先用上一页底色（没有则用主题底色）兜底，避免露出液态背景。 */
    private void prepareStatusScrimFallback() {
        int color = lastScrimColor;
        if (color == 0) {
            color = isNightTheme() ? 0xFF121317 : Color.WHITE;
        }
        applyScrimColor(color);
    }

    private void syncStatusBarTone(WebView view) {
        if (isHome()) {
            resetStatusBar();
            if (statusScrim != null) {
                statusScrim.setBackgroundColor(Color.TRANSPARENT);
            }
            return;
        }
        view.evaluateJavascript(STATUS_JS, value -> {
            int color = parseCssColor(value);
            if (color == 0) {
                color = isNightTheme() ? 0xFF121317 : Color.WHITE;
            }
            applyScrimColor(color);
        });
    }

    /** 统一铺设状态栏色块并按底色明暗反色图标；全屏时只反色，不铺块。 */
    private void applyScrimColor(int color) {
        if (color == 0) {
            return;
        }
        lastScrimColor = color;
        if (!immersive && statusScrim != null) {
            statusScrim.setBackgroundColor(color);
        }
        // 胶囊占位模式下（顶栏/底栏任一占位），网页空白处用网页背景色铺满
        if (liquidBg != null
                && (store.topBarPlaced() || store.bottomBarPlaced())
                && !immersive && !isHome()) {
            liquidBg.setBackgroundColor(color);
        }
        updateStatusScrim();
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);
        applyStatusBarColor(Color.TRANSPARENT, (r * 299 + g * 587 + b * 114) / 1000 > 150);
    }

    /** 内置页面（下载页等）状态栏与页面顶部同色，保持沉浸效果。 */
    private void applyInternalPageStatus() {
        if (statusScrim != null) {
            statusScrim.setBackgroundColor(BrowserUi.color(this, R.color.lb_bg_top));
        }
        applyStatusBarColor(Color.TRANSPARENT, !isNightTheme());
    }

    /** 关闭内置页面后恢复主页 / 网页的状态栏配色。 */
    private void restorePageStatus() {
        if (isHome()) {
            resetStatusBar();
            if (statusScrim != null) {
                statusScrim.setBackgroundColor(Color.TRANSPARENT);
            }
        } else if (web != null) {
            syncStatusBarTone(web);
        }
    }

    /** 取网页顶部实际渲染像素，渐变/图片背景的页面也能与状态栏无缝。 */
    private void sampleWebTopPixel(WebView view) {
        if (view == null || isHome()) {
            return;
        }
        int w = view.getWidth();
        if (w <= 0 || view.getHeight() <= 0) {
            return;
        }
        try {
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(1, 1,
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
            canvas.translate(-w / 2f, -2f);
            // 只让 WebView 画顶部这一像素，避免为了取一个颜色重绘整页
            canvas.clipRect(0, 0, 1, 1);
            view.draw(canvas);
            int color = bmp.getPixel(0, 0);
            bmp.recycle();
            if (Color.alpha(color) >= 200) {
                int solid = color | 0xFF000000;
                // 颜色几乎没变就不重复刷，避免状态栏图标来回跳
                if (lastScrimColor != 0) {
                    int diff = Math.abs(Color.red(solid) - Color.red(lastScrimColor))
                            + Math.abs(Color.green(solid) - Color.green(lastScrimColor))
                            + Math.abs(Color.blue(solid) - Color.blue(lastScrimColor));
                    if (diff < 18) {
                        return;
                    }
                }
                applyScrimColor(solid);
            }
        } catch (Throwable ignored) {
            // 取不到就沿用 JS 采样的颜色
        }
    }

    private void startScrimSampler() {
        main.removeCallbacks(scrimSampler);
        if (web == null || isHome() || immersive) {
            return;
        }
        main.postDelayed(scrimSampler, 600);
    }

    private void stopScrimSampler() {
        main.removeCallbacks(scrimSampler);
    }

    /** 解析 JS 返回的 rgb()/#hex 颜色，失败返回 0 表示沿用默认。 */
    private static int parseCssColor(String raw) {
        if (raw == null) {
            return 0;
        }
        String v = raw.trim();
        if (v.isEmpty() || "null".equals(v)) {
            return 0;
        }
        if (v.startsWith("\"")) {
            v = v.replace("\"", "");
        }
        v = v.trim().toLowerCase();
        try {
            if (v.startsWith("#")) {
                if (v.length() == 7) {
                    return Color.parseColor(v);
                }
                if (v.length() == 4) {
                    int r = Integer.parseInt(v.substring(1, 2), 16) * 17;
                    int g = Integer.parseInt(v.substring(2, 3), 16) * 17;
                    int b = Integer.parseInt(v.substring(3, 4), 16) * 17;
                    return Color.rgb(r, g, b);
                }
                if (v.length() == 9) {
                    int r = Integer.parseInt(v.substring(1, 3), 16);
                    int g = Integer.parseInt(v.substring(3, 5), 16);
                    int b = Integer.parseInt(v.substring(5, 7), 16);
                    int a = Integer.parseInt(v.substring(7, 9), 16);
                    if (a < 51) {
                        return 0;
                    }
                    return Color.rgb(r, g, b);
                }
                return 0;
            }
            if (v.startsWith("rgb")) {
                int open = v.indexOf('(');
                int close = v.indexOf(')');
                if (open < 0 || close <= open) {
                    return 0;
                }
                String[] parts = v.substring(open + 1, close).split(",");
                if (parts.length < 3) {
                    return 0;
                }
                float alpha = parts.length >= 4 ? Float.parseFloat(parts[3].trim()) : 1f;
                if (alpha < 0.2f) {
                    return 0;
                }
                int r = Math.round(Float.parseFloat(parts[0].trim()));
                int g = Math.round(Float.parseFloat(parts[1].trim()));
                int b = Math.round(Float.parseFloat(parts[2].trim()));
                return Color.rgb(clamp255(r), clamp255(g), clamp255(b));
            }
        } catch (Exception ignored) {
            return 0;
        }
        return 0;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    // ---------------- 网页模式（手机 / 电脑 / Win Chrome） ----------------

    private static final String[] UA_MODES = {
            BrowserStore.UA_MOBILE, BrowserStore.UA_DESKTOP, BrowserStore.UA_WIN_CHROME,
            BrowserStore.UA_CUSTOM
    };

    private String uaLabel(String mode) {
        if (BrowserStore.UA_DESKTOP.equals(mode)) {
            return "电脑";
        }
        if (BrowserStore.UA_WIN_CHROME.equals(mode)) {
            return "Win Chrome";
        }
        if (BrowserStore.UA_CUSTOM.equals(mode)) {
            return "自定义";
        }
        return "手机";
    }

    private String uaDesc(String mode) {
        if (BrowserStore.UA_DESKTOP.equals(mode)) {
            return "Windows 桌面 Edge 标识";
        }
        if (BrowserStore.UA_WIN_CHROME.equals(mode)) {
            return "Windows 桌面 Chrome 标识";
        }
        if (BrowserStore.UA_CUSTOM.equals(mode)) {
            String ua = store.customUa();
            if (ua.isEmpty()) {
                return "点击填写自定义浏览器标识";
            }
            return ua.length() > 40 ? ua.substring(0, 40) + "…" : ua;
        }
        return "安卓手机标识";
    }

    private void applyUa() {
        applyUaTo(web);
        if (dock != null) {
            applyDockIcons();
        }
    }

    private void applyUaTo(WebView v) {
        if (v == null) {
            return;
        }
        WebSettings s = v.getSettings();
        String mode = store.uaMode();
        if (BrowserStore.UA_DESKTOP.equals(mode)) {
            s.setUserAgentString(DESKTOP_UA);
        } else if (BrowserStore.UA_WIN_CHROME.equals(mode)) {
            s.setUserAgentString(WIN_CHROME_UA);
        } else if (BrowserStore.UA_CUSTOM.equals(mode)) {
            String ua = store.customUa();
            s.setUserAgentString(ua.isEmpty() ? null : ua);
        } else {
            s.setUserAgentString(null);
        }
    }

    private int uaIcon(String mode) {
        if (BrowserStore.UA_DESKTOP.equals(mode)) {
            return R.drawable.lb_ic_pc;
        }
        if (BrowserStore.UA_WIN_CHROME.equals(mode)) {
            return R.drawable.lb_ic_chrome;
        }
        if (BrowserStore.UA_CUSTOM.equals(mode)) {
            return R.drawable.lb_ic_phone;
        }
        return R.drawable.lb_ic_phone;
    }

    private void setUaModeNow(String mode) {
        store.setUaMode(mode);
        applyUa();
        if (!isHome()) {
            web.reload();
        }
        toast("已切换到" + uaLabel(mode) + "模式");
    }

    /** 该模式是否可用：自定义模式需要已填写标识才进入循环。 */
    private boolean uaUsable(String mode) {
        if (!store.uaAllowed(mode)) {
            return false;
        }
        if (BrowserStore.UA_CUSTOM.equals(mode)) {
            return !store.customUa().isEmpty();
        }
        return true;
    }

    /** 按勾选的模式循环切换；未勾选或不可用的模式跳过。 */
    private void cycleUa() {
        List<String> allowed = new ArrayList<>();
        for (String mode : UA_MODES) {
            if (uaUsable(mode)) {
                allowed.add(mode);
            }
        }
        if (allowed.size() < 2) {
            toast("请至少勾选两种模式");
            return;
        }
        int index = allowed.indexOf(store.uaMode());
        String next = allowed.get((index + 1) % allowed.size());
        setUaModeNow(next);
    }

    /** 当前模式被取消勾选时，自动落到第一个仍勾选的模式。 */
    private void ensureUaModeValid() {
        if (uaUsable(store.uaMode())) {
            return;
        }
        for (String mode : UA_MODES) {
            if (uaUsable(mode)) {
                store.setUaMode(mode);
                applyUa();
                return;
            }
        }
    }

    private void showUaPanel() {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "网页切换");
        p.body.addView(BrowserUi.sectionLabel(this, "点底栏按钮按勾选的模式循环切换"));
        for (final String mode : UA_MODES) {
            boolean current = mode.equals(store.uaMode());
            boolean isCustom = BrowserStore.UA_CUSTOM.equals(mode);
            p.body.addView(BrowserUi.row(this,
                    uaLabel(mode) + (current ? "（当前）" : ""), uaDesc(mode), v -> {
                        p.dismiss();
                        if (isCustom) {
                            showCustomUaPanel();
                            return;
                        }
                        setUaModeNow(mode);
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.body.addView(BrowserUi.sectionLabel(this, "参与切换（至少勾选两种）"));
        for (final String mode : UA_MODES) {
            final boolean on = store.uaAllowed(mode);
            p.body.addView(BrowserUi.rowAction(this, uaLabel(mode),
                    on ? "会出现在循环里" : "已排除，不参与切换",
                    on ? "已勾选" : "未勾选",
                    on ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                        if (on && store.uaAllowedCount() <= 2) {
                            toast("至少保留两种模式");
                            return;
                        }
                        store.setUaAllowed(mode, !on);
                        ensureUaModeValid();
                        p.dismiss();
                        showUaPanel();
                    }));
        }
        p.addBackAction(this);
        p.show();
    }

    /** 编辑自定义浏览器标识。 */
    private void showCustomUaPanel() {
        BrowserUi.Panel p = BrowserUi.panel(this, "自定义浏览器标识");
        p.body.addView(BrowserUi.sectionLabel(this,
                "填入完整 UA 字符串，保存后作为「自定义」模式"));
        final EditText ua = davField("User-Agent", store.customUa(), false);
        ua.setSingleLine(false);
        ua.setMinLines(4);
        ua.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ua.setGravity(Gravity.TOP | Gravity.START);
        ua.setHint("例如：Mozilla/5.0 (Windows NT 10.0; Win64; x64) …");
        p.body.addView(ua);
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("保存", BrowserUi.blue(this), v -> {
            String value = ua.getText().toString().trim();
            store.setCustomUa(value);
            p.dismiss();
            if (value.isEmpty()) {
                // 清空后如果正停留在自定义模式，回落到手机模式
                if (BrowserStore.UA_CUSTOM.equals(store.uaMode())) {
                    setUaModeNow(BrowserStore.UA_MOBILE);
                } else {
                    toast("已清空自定义标识");
                }
            } else {
                // 保存即切换到自定义模式并立即生效
                setUaModeNow(BrowserStore.UA_CUSTOM);
            }
            showUaPanel();
        });
        p.show();
    }

    // ---------------- 广告标记 ----------------

    private void toggleMarkMode() {
        if (isHome()) {
            toast("请先打开网页再标记元素");
            return;
        }
        markMode = !markMode;
        web.evaluateJavascript(WebJs.BASE, null);
        web.evaluateJavascript(markMode ? WebJs.MARK_ON : WebJs.MARK_OFF, null);
        applyBarSettings();
        toast(markMode ? "标记模式已开启：点选要隐藏的元素" : "已退出标记模式");
    }

    /** JS 带上元素位置：记下缩略图区域再弹确认框。 */
    private void onMarkBox(final String selector, final String tag, final String text,
                           final float left, final float top,
                           final float width, final float height) {
        final String host = hostOf(currentUrl);
        if (web != null) {
            // 先去掉红色高亮，缩略图里不要带标记框
            web.evaluateJavascript("(function(){try{var e=document.querySelector('.__lbHl');"
                    + "if(e&&e.classList){e.classList.remove('__lbHl');}}catch(e){}})();", null);
        }
        final float[] rect = {left, top, width, height};
        main.postDelayed(() -> {
            captureAdThumb(host, selector, rect);
            confirmHide(selector, tag, text);
        }, 140);
    }

    private void confirmHide(String selector, String tag, String text) {
        String host = hostOf(currentUrl);
        if (host.isEmpty() || selector == null || selector.trim().isEmpty()) {
            return;
        }
        BrowserUi.Panel p = BrowserUi.panel(this, "隐藏这个元素？");
        TextView msg = BrowserUi.text(this, "标签：" + (tag == null ? "" : tag)
                        + "\n内容：" + (text == null || text.trim().isEmpty() ? "（无文字）" : text.trim())
                        + "\n规则：" + selector,
                12.5f, BrowserUi.secondary(this), false);
        msg.setLineSpacing(BrowserUi.dp(this, 3), 1f);
        p.body.addView(msg);
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("隐藏", BrowserUi.danger(this), v -> {
            AdBlocker.addRule(this, host, selector);
            applyAdCss();
            // 标记模式保持开启，可以连续点选多个元素；再点一次盾牌才退出
            markMode = true;
            web.evaluateJavascript(WebJs.MARK_ON, null);
            applyBarSettings();
            p.dismiss();
            toast("已隐藏，可继续点选；再点盾牌退出标记");
        });
        p.show();
    }

    private void applyAdCss() {
        if (web == null) {
            return;
        }
        // 关闭拦截时注入空样式，把之前注入的隐藏规则清掉
        web.evaluateJavascript(WebJs.applyCss(JSONObject.quote(adCss())), null);
    }

    /** 广告拦截样式：内置通用隐藏 + 当前站点自定义标记；关闭时返回空串。 */
    private String adCss() {
        if (!AdBlocker.enabled(this)) {
            return "";
        }
        String user = AdBlocker.cssFor(this, hostOf(currentUrl));
        return user.isEmpty() ? AdBlocker.GENERIC_CSS
                : AdBlocker.GENERIC_CSS + "\n" + user;
    }

    /** 广告拦截开关切换后，对当前页面立即生效或还原。 */
    private void applyAdEnabled() {
        if (web == null || isHome()) {
            return;
        }
        applyAdCss();
        if (AdBlocker.enabled(this)) {
            web.evaluateJavascript(WebJs.POPUP_GUARD, null);
            web.evaluateJavascript(WebJs.adClean(AdBlocker.hostListJson()), null);
        }
    }

    private void showAdPanel() {
        final String host = hostOf(currentUrl);
        final boolean on = AdBlocker.enabled(this);
        final int rules = host.isEmpty() ? 0 : AdBlocker.rulesFor(this, host).size();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "广告拦截");
        p.body.addView(BrowserUi.rowAction(this, "广告拦截",
                "拦截常见广告域名与统计脚本", on ? "已开启" : "已关闭",
                on ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                    AdBlocker.setEnabled(this, !on);
                    applyAdEnabled();
                    p.dismiss();
                    showAdPanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "自定义去广告",
                "自定义规则 / 导入规则源码 / 订阅源",
                (AdBlocker.customRules(this).size() + AdBlocker.totalSubRules(this)) + " 条",
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showAdCustomRules();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "标记广告元素",
                "开启后点击页面上的广告块即可隐藏", v -> {
                    p.dismiss();
                    if (!markMode) {
                        toggleMarkMode();
                    } else {
                        toast("标记模式已开启，点击要隐藏的元素");
                    }
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "标记的广告",
                "查看 / 删除所有站点已标记的广告元素",
                AdBlocker.totalRuleCount(this) + " 条", BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showAdRulesManager();
                }));
        if (!host.isEmpty()) {
            p.body.addView(BrowserUi.divider(this));
            p.body.addView(BrowserUi.rowAction(this, "本站隐藏规则",
                    host, rules + " 条", BrowserUi.blue(this), v -> {
                        p.dismiss();
                        showRulesPanel(host);
                    }));
            if (rules > 0) {
                p.body.addView(BrowserUi.rowAction(this, "清除本站规则",
                        "恢复被隐藏的元素", "清除", BrowserUi.danger(this), v -> {
                            AdBlocker.clearHost(this, host);
                            applyAdCss();
                            p.dismiss();
                            toast("已清除本站隐藏规则");
                        }));
            }
        }
        p.body.addView(BrowserUi.sectionLabel(this,
                "本次已拦截 " + blockedCount.get() + " 个广告请求"));
        p.addBackAction(this);
        p.show();
    }

    private void showRulesPanel(String host) {
        showRulesPanel(host, false);
    }

    /** fromManager=true 时「返回」回到全部标记列表。 */
    private void showRulesPanel(final String host, final boolean fromManager) {
        final List<String> rules = AdBlocker.rulesFor(this, host);
        // 规则可能已被删掉，勾选状态跟着收敛
        adCheckedRules.retainAll(rules);
        BrowserUi.Panel p = BrowserUi.listPanel(this, fromManager ? "标记的广告" : "本站隐藏规则");
        if (rules.isEmpty()) {
            adCheckedRules.clear();
            p.body.addView(BrowserUi.row(this, "暂无规则", "点按盾牌后可标记页面元素", null));
        } else {
            p.body.addView(BrowserUi.sectionLabel(this,
                    "共 " + rules.size() + " 条 · 已选 " + adCheckedRules.size() + " 条"));
            final boolean allChecked = adCheckedRules.size() == rules.size();
            p.body.addView(BrowserUi.rowAction(this, allChecked ? "取消全选" : "全选规则",
                    "勾选后可以一次删掉多条", allChecked ? "已全选" : "全选",
                    BrowserUi.blue(this), v -> {
                        if (allChecked) {
                            adCheckedRules.clear();
                        } else {
                            adCheckedRules.addAll(rules);
                        }
                        p.dismiss();
                        showRulesPanel(host, fromManager);
                    }));
            p.body.addView(BrowserUi.divider(this));
            for (final String rule : rules) {
                p.body.addView(adRuleRow(host, rule, fromManager, p));
                p.body.addView(BrowserUi.divider(this));
            }
            if (!adCheckedRules.isEmpty()) {
                p.body.addView(BrowserUi.rowAction(this, "删除已选规则",
                        "只删掉勾选的这几条", "删除 " + adCheckedRules.size() + " 条",
                        BrowserUi.danger(this), v -> {
                            int removed = 0;
                            for (String rule : new ArrayList<>(adCheckedRules)) {
                                adThumbFile(host, rule).delete();
                                AdBlocker.removeRule(this, host, rule);
                                removed++;
                            }
                            adCheckedRules.clear();
                            applyAdCss();
                            p.dismiss();
                            showRulesPanel(host, fromManager);
                            toast("已删除 " + removed + " 条规则");
                        }));
            }
            p.body.addView(BrowserUi.sectionLabel(this,
                    "删除后重新打开网页，被隐藏的元素就会恢复"));
        }
        if (fromManager) {
            p.addAction("返回列表", BrowserUi.secondary(this), v -> {
                p.dismiss();
                adCheckedRules.clear();
                showAdRulesManager();
            });
        }
        p.addAction("关闭", BrowserUi.secondary(this), v -> {
            p.dismiss();
            adCheckedRules.clear();
        });
        p.show();
    }

    /** 设置页入口：查看 / 删除所有站点已标记的广告元素。 */
    /** 自定义去广告：手动规则 + 导入规则源码 + 订阅源。 */
    private void showAdCustomRules() {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "自定义去广告");
        p.body.addView(BrowserUi.row(this, "导入规则源码",
                "支持 txt / json / hosts / AdBlock 列表文件", v -> {
                    p.dismiss();
                    try {
                        adRulePicker.launch(new String[]{"*/*"});
                    } catch (Exception e) {
                        toast("无法打开文件选择器");
                    }
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "订阅规则源",
                "填规则地址，自动拉取更新",
                AdBlocker.subs(this).size() + " 个 · " + AdBlocker.totalSubRules(this) + " 条",
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showAdSubsPanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.text(this,
                "也可手动填域名（如 ads.example.com）或网址片段（如 /banner/），命中即拦截。",
                12.5f, BrowserUi.secondary(this), false));

        LinearLayout inputBox = new LinearLayout(this);
        inputBox.setOrientation(LinearLayout.HORIZONTAL);
        inputBox.setGravity(Gravity.CENTER_VERTICAL);
        inputBox.setBackground(BrowserUi.fieldBackground(this));
        int ph = BrowserUi.dp(this, 12);
        int pv = BrowserUi.dp(this, 6);
        inputBox.setPadding(ph, pv, BrowserUi.dp(this, 6), pv);
        final EditText input = new EditText(this);
        input.setHint("ads.example.com");
        input.setSingleLine(true);
        input.setTextSize(14f);
        input.setTextColor(BrowserUi.primary(this));
        input.setHintTextColor(BrowserUi.secondary(this));
        input.setBackground(null);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        inputBox.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView add = BrowserUi.text(this, "添加", 13f, BrowserUi.blue(this), true);
        add.setPadding(BrowserUi.dp(this, 12), BrowserUi.dp(this, 6),
                BrowserUi.dp(this, 12), BrowserUi.dp(this, 6));
        add.setOnClickListener(v -> {
            String r = input.getText().toString().trim();
            if (r.isEmpty()) {
                toast("请输入域名或网址片段");
                return;
            }
            AdBlocker.addCustomRule(this, r);
            applyAdEnabled();
            p.dismiss();
            showAdCustomRules();
            toast("已添加：" + r);
        });
        inputBox.addView(add);
        p.body.addView(inputBox);
        p.body.addView(BrowserUi.divider(this));

        List<String> rules = AdBlocker.customRules(this);
        if (rules.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "还没有自定义规则",
                    "添加后立即生效", null));
        }
        for (final String r : rules) {
            p.body.addView(BrowserUi.rowAction(this, r, "点击删除这条规则",
                    "删除", BrowserUi.danger(this), v -> {
                        AdBlocker.removeCustomRule(this, r);
                        p.dismiss();
                        showAdCustomRules();
                        toast("已删除：" + r);
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    /** 订阅规则源列表：添加 / 更新 / 删除。 */
    private void showAdSubsPanel() {
        final List<String> subs = AdBlocker.subs(this);
        BrowserUi.Panel p = BrowserUi.listPanel(this, "订阅规则源");

        LinearLayout inputBox = new LinearLayout(this);
        inputBox.setOrientation(LinearLayout.HORIZONTAL);
        inputBox.setGravity(Gravity.CENTER_VERTICAL);
        inputBox.setBackground(BrowserUi.fieldBackground(this));
        int ph = BrowserUi.dp(this, 12);
        int pv = BrowserUi.dp(this, 6);
        inputBox.setPadding(ph, pv, BrowserUi.dp(this, 6), pv);
        final EditText input = new EditText(this);
        input.setHint("https://example.com/adrules.txt");
        input.setSingleLine(true);
        input.setTextSize(13f);
        input.setTextColor(BrowserUi.primary(this));
        input.setHintTextColor(BrowserUi.secondary(this));
        input.setBackground(null);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        inputBox.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = BrowserUi.text(this, "订阅", 13f, BrowserUi.blue(this), true);
        add.setPadding(BrowserUi.dp(this, 12), BrowserUi.dp(this, 6),
                BrowserUi.dp(this, 12), BrowserUi.dp(this, 6));
        add.setOnClickListener(v -> {
            String url = input.getText().toString().trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                toast("请填 http(s) 开头的规则地址");
                return;
            }
            AdBlocker.addSub(this, url);
            refreshAdSub(url, true);
        });
        inputBox.addView(add);
        p.body.addView(inputBox);
        p.body.addView(BrowserUi.divider(this));

        if (subs.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "还没有订阅",
                    "添加后自动拉取规则，之后可随时更新", null));
        }
        for (final String url : subs) {
            p.body.addView(BrowserUi.rowAction(this, url,
                    subUpdatedText(AdBlocker.subUpdated(this, url)),
                    AdBlocker.subRuleCount(this, url) + " 条", BrowserUi.blue(this), v -> {
                        p.dismiss();
                        showAdSubOptions(url);
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.body.addView(BrowserUi.sectionLabel(this,
                "订阅只解析域名 / 网址片段规则，元素隐藏（## 选择器）会自动跳过"));
        p.addBackAction(this);
        p.show();
    }

    /** 单个订阅：立即更新 / 删除。 */
    private void showAdSubOptions(final String url) {
        BrowserUi.Panel p = BrowserUi.panel(this, "订阅源");
        p.body.addView(BrowserUi.text(this, url, 12.5f, BrowserUi.secondary(this), false));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "立即更新",
                subUpdatedText(AdBlocker.subUpdated(this, url)),
                "更新", BrowserUi.blue(this), v -> {
                    p.dismiss();
                    refreshAdSub(url, false);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "删除订阅",
                "删掉订阅地址与已拉取的规则", "删除", BrowserUi.danger(this), v -> {
                    AdBlocker.removeSub(this, url);
                    applyAdEnabled();
                    p.dismiss();
                    toast("已删除订阅");
                    showAdSubsPanel();
                }));
        p.addBackAction(this);
        p.show();
    }

    private String subUpdatedText(long ts) {
        if (ts <= 0L) {
            return "尚未更新";
        }
        return "更新于 " + new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(new Date(ts));
    }

    /** 读取用户选的规则源码文件并合并到自定义规则。 */
    private void importAdRulesFromUri(Uri uri) {
        String content;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                toast("读取文件失败");
                return;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            content = new String(baos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            toast("读取文件失败：" + e.getMessage());
            return;
        }
        List<String> rules = AdBlocker.parseSource(content);
        if (rules.isEmpty()) {
            toast("没解析到规则，确认文件是规则列表");
            return;
        }
        int added = AdBlocker.mergeCustom(this, rules);
        applyAdEnabled();
        toast(added > 0 ? "已导入 " + added + " 条规则" : "规则都已存在，未重复导入");
        showAdCustomRules();
    }

    /** 后台拉取订阅源文本，解析后存成订阅规则。 */
    private void refreshAdSub(final String url, final boolean backToList) {
        toast("正在更新订阅…");
        new Thread(() -> {
            String body = null;
            String error = null;
            try {
                body = httpGetText(url);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final String text = body;
            final String err = error;
            runOnUiThread(() -> {
                if (text == null) {
                    toast("订阅更新失败：" + err);
                    return;
                }
                List<String> rules = AdBlocker.parseSource(text);
                if (rules.isEmpty()) {
                    toast("订阅里没解析到规则，检查地址内容");
                    return;
                }
                AdBlocker.saveSubRules(this, url, rules);
                applyAdEnabled();
                toast("订阅已更新：" + rules.size() + " 条规则");
                if (backToList) {
                    showAdSubsPanel();
                }
            });
        }).start();
    }

    /** 简单 GET 文本（订阅拉取用，后台线程调用）。 */
    private static String httpGetText(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120 Mobile Safari/537.36");
        int code = conn.getResponseCode();
        if (code >= 400) {
            conn.disconnect();
            throw new Exception("HTTP " + code);
        }
        InputStream in = conn.getInputStream();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = in.read(buf)) > 0) {
            baos.write(buf, 0, n);
            total += n;
            if (total > 1024 * 1024) {
                break; // 单个订阅最大 1MB，防止超大列表卡住
            }
        }
        in.close();
        conn.disconnect();
        return new String(baos.toByteArray(), "UTF-8");
    }

    private void showAdRulesManager() {
        adCheckedRules.clear();
        final JSONObject all = AdBlocker.exportRules(this);
        final int total = AdBlocker.totalRuleCount(this);
        BrowserUi.Panel p = BrowserUi.listPanel(this, "标记的广告");
        if (total == 0) {
            adCheckedHosts.clear();
            p.body.addView(BrowserUi.row(this, "还没有标记",
                    "打开网页后点底栏盾牌，再点要隐藏的广告块", null));
        } else {
            List<String> hosts = new ArrayList<>();
            Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String host = it.next();
                JSONArray arr = all.optJSONArray(host);
                if (arr != null && arr.length() > 0) {
                    hosts.add(host);
                }
            }
            Collections.sort(hosts);
            // 站点可能已被删掉，勾选状态跟着收敛
            adCheckedHosts.retainAll(hosts);

            p.body.addView(BrowserUi.sectionLabel(this,
                    "共 " + total + " 条 · 已选 " + adCheckedHosts.size() + " 个站点"));
            final boolean allChecked = !hosts.isEmpty() && adCheckedHosts.size() == hosts.size();
            p.body.addView(BrowserUi.rowAction(this, allChecked ? "取消全选" : "全选站点",
                    "勾选后可以一次删掉多个站点的规则",
                    allChecked ? "已全选" : "全选",
                    BrowserUi.blue(this), v -> {
                        if (allChecked) {
                            adCheckedHosts.clear();
                        } else {
                            adCheckedHosts.addAll(hosts);
                        }
                        p.dismiss();
                        showAdRulesManager();
                    }));
            p.body.addView(BrowserUi.divider(this));

            for (final String host : hosts) {
                JSONArray arr = all.optJSONArray(host);
                int n = arr == null ? 0 : arr.length();
                p.body.addView(adHostRow(host, n, p));
                p.body.addView(BrowserUi.divider(this));
            }
            if (!adCheckedHosts.isEmpty()) {
                p.body.addView(BrowserUi.rowAction(this, "删除已选站点",
                        "连同站点下的全部隐藏规则一起删除",
                        "删除 " + adCheckedHosts.size() + " 个", BrowserUi.danger(this), v -> {
                            int removed = 0;
                            for (String host : new ArrayList<>(adCheckedHosts)) {
                                removed += AdBlocker.rulesFor(this, host).size();
                                deleteAdThumbs(host);
                                AdBlocker.clearHost(this, host);
                            }
                            adCheckedHosts.clear();
                            applyAdCss();
                            p.dismiss();
                            toast("已删除 " + removed + " 条规则");
                        }));
            }
            p.body.addView(BrowserUi.rowAction(this, "清空全部标记",
                    "删除所有站点的隐藏规则", "清空", BrowserUi.danger(this), v -> {
                        AdBlocker.clearAll(this);
                        clearAdThumbs();
                        adCheckedHosts.clear();
                        applyAdCss();
                        p.dismiss();
                        toast("已清空全部标记");
                    }));
        }
        p.body.addView(BrowserUi.sectionLabel(this,
                "共 " + total + " 条，会随 WebDAV 备份一起同步"));
        p.addBackAction(this);
        p.show();
    }

    /** 管理页的站点行：左边勾选框，点整行多选；右侧「查看」进规则列表。 */
    private View adHostRow(final String host, int count, final BrowserUi.Panel p) {
        final boolean checked = adCheckedHosts.contains(host);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = BrowserUi.dp(this, 12);
        row.setPadding(pad, BrowserUi.dp(this, 10), pad, BrowserUi.dp(this, 10));

        int size = BrowserUi.dp(this, 22);
        TextView box = new TextView(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(size, size);
        blp.rightMargin = BrowserUi.dp(this, 10);
        box.setLayoutParams(blp);
        box.setGravity(Gravity.CENTER);
        box.setTextSize(13);
        box.setTextColor(Color.WHITE);
        box.setText(checked ? "✓" : "");
        GradientDrawable bd = new GradientDrawable();
        bd.setShape(GradientDrawable.OVAL);
        bd.setColor(checked ? BrowserUi.blue(this) : 0x00000000);
        bd.setStroke(BrowserUi.dp(this, 1.5f),
                checked ? BrowserUi.blue(this) : 0x66000000);
        box.setBackground(bd);
        row.addView(box);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(BrowserUi.text(this, host, 14.5f, BrowserUi.primary(this), false));
        TextView sub = BrowserUi.text(this, count + " 条隐藏规则", 11, BrowserUi.secondary(this), false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = BrowserUi.dp(this, 3);
        texts.addView(sub, slp);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(texts, tlp);

        TextView view = BrowserUi.text(this, "查看", 13, BrowserUi.blue(this), true);
        view.setPadding(BrowserUi.dp(this, 12), BrowserUi.dp(this, 6),
                BrowserUi.dp(this, 2), BrowserUi.dp(this, 6));
        view.setOnClickListener(v -> {
            p.dismiss();
            showRulesPanel(host, true);
        });
        row.addView(view);

        row.setOnClickListener(v -> {
            if (checked) {
                adCheckedHosts.remove(host);
            } else {
                adCheckedHosts.add(host);
            }
            p.dismiss();
            showAdRulesManager();
        });
        return row;
    }

    /** 规则行：左边勾选框，中间缩略图（点开放大）与规则文本，右边删除。 */
    private View adRuleRow(final String host, final String rule, final boolean fromManager,
                           final BrowserUi.Panel p) {
        final boolean checked = adCheckedRules.contains(rule);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = BrowserUi.dp(this, 12);
        row.setPadding(pad, BrowserUi.dp(this, 8), pad, BrowserUi.dp(this, 8));

        int boxSize = BrowserUi.dp(this, 22);
        TextView box = new TextView(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(boxSize, boxSize);
        blp.rightMargin = BrowserUi.dp(this, 10);
        box.setLayoutParams(blp);
        box.setGravity(Gravity.CENTER);
        box.setTextSize(13);
        box.setTextColor(Color.WHITE);
        box.setText(checked ? "✓" : "");
        GradientDrawable bd = new GradientDrawable();
        bd.setShape(GradientDrawable.OVAL);
        bd.setColor(checked ? BrowserUi.blue(this) : 0x00000000);
        bd.setStroke(BrowserUi.dp(this, 1.5f),
                checked ? BrowserUi.blue(this) : 0x66000000);
        box.setBackground(bd);
        row.addView(box);

        final File file = adThumbFile(host, rule);
        ImageView thumb = new ImageView(this);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                BrowserUi.dp(this, 74), BrowserUi.dp(this, 50));
        tlp.rightMargin = BrowserUi.dp(this, 11);
        thumb.setLayoutParams(tlp);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x14000000);
        bg.setCornerRadius(BrowserUi.dp(this, 9));
        thumb.setBackground(bg);
        thumb.setClipToOutline(true);
        if (file.exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp != null) {
                thumb.setImageBitmap(bmp);
            }
        }
        thumb.setOnClickListener(v -> showAdThumbPreview(file));
        row.addView(thumb);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = BrowserUi.text(this, rule, 12.5f, BrowserUi.primary(this), false);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        TextView sub = BrowserUi.text(this,
                host + (file.exists() ? " · 点左侧缩略图可放大" : " · 无缩略图"),
                10.5f, BrowserUi.secondary(this), false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = BrowserUi.dp(this, 3);
        texts.addView(sub, slp);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(texts, llp);

        TextView del = BrowserUi.text(this, "删除", 13, BrowserUi.danger(this), true);
        del.setPadding(BrowserUi.dp(this, 10), BrowserUi.dp(this, 6),
                BrowserUi.dp(this, 2), BrowserUi.dp(this, 6));
        del.setOnClickListener(v -> {
            adCheckedRules.remove(rule);
            AdBlocker.removeRule(this, host, rule);
            file.delete();
            applyAdCss();
            p.dismiss();
            showRulesPanel(host, fromManager);
        });
        row.addView(del);

        row.setOnClickListener(v -> {
            if (checked) {
                adCheckedRules.remove(rule);
            } else {
                adCheckedRules.add(rule);
            }
            p.dismiss();
            showRulesPanel(host, fromManager);
        });
        return row;
    }

    /** 截网页里这块元素的画面，存成缩略图，供设置页预览。 */
    private void captureAdThumb(String host, String selector, float[] rect) {
        if (web == null || host == null || host.isEmpty()
                || selector == null || selector.isEmpty() || rect == null) {
            return;
        }
        float scale = web.getScale();
        if (scale <= 0) {
            scale = getResources().getDisplayMetrics().density;
        }
        int x = Math.round(rect[0] * scale);
        int y = Math.round(rect[1] * scale);
        int w = Math.round(rect[2] * scale);
        int h = Math.round(rect[3] * scale);
        int vw = web.getWidth();
        int vh = web.getHeight();
        int left = Math.max(0, x);
        int top = Math.max(0, y);
        int right = Math.min(vw, x + w);
        int bottom = Math.min(vh, y + h);
        if (right - left < 8 || bottom - top < 8) {
            return;
        }
        try {
            int bw = right - left;
            int bh = bottom - top;
            // 直接按缩略图尺寸绘制，元素很大时也不会占几十 MB 内存
            float factor = Math.min(1f, 720f / bw);
            if (bh * factor > 1100f) {
                factor = 1100f / bh;
            }
            int outW = Math.max(1, Math.round(bw * factor));
            int outH = Math.max(1, Math.round(bh * factor));
            Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            canvas.scale(factor, factor);
            canvas.translate(-left, -top);
            web.draw(canvas);
            File dir = adThumbDir();
            if (dir.exists() || dir.mkdirs()) {
                FileOutputStream fos = new FileOutputStream(adThumbFile(host, selector));
                out.compress(Bitmap.CompressFormat.PNG, 92, fos);
                fos.close();
            }
            out.recycle();
        } catch (Throwable ignored) {
            // 截不到图不影响隐藏规则本身
        }
    }

    private File adThumbDir() {
        return new File(getFilesDir(), "ad_thumbs");
    }

    private File adThumbFile(String host, String selector) {
        return new File(adThumbDir(), adThumbKey(host, selector) + ".png");
    }

    private static String adThumbKey(String host, String selector) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest((host + "\n" + selector).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((host + "\n" + selector).hashCode());
        }
    }

    private void clearAdThumbs() {
        File[] files = adThumbDir().listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            f.delete();
        }
    }

    private void deleteAdThumbs(String host) {
        for (String rule : AdBlocker.rulesFor(this, host)) {
            adThumbFile(host, rule).delete();
        }
    }

    /** 点缩略图：全屏黑底放大，点任意处关闭。 */
    private void showAdThumbPreview(File file) {
        if (file == null || !file.exists()) {
            toast("这条规则没有缩略图");
            return;
        }
        final Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bmp == null) {
            toast("缩略图读取失败");
            return;
        }
        final Dialog d = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xE6000000);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageBitmap(bmp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        int edge = BrowserUi.dp(this, 14);
        lp.setMargins(edge, BrowserUi.dp(this, 72), edge, BrowserUi.dp(this, 72));
        root.addView(iv, lp);
        TextView tip = BrowserUi.text(this, "点按任意处关闭", 13, 0xFFB9BDC4, false);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tlp.bottomMargin = BrowserUi.dp(this, 34);
        root.addView(tip, tlp);
        root.setOnClickListener(v -> d.dismiss());
        d.setContentView(root);
        Window win = d.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        d.setOnDismissListener(x -> bmp.recycle());
        d.show();
    }

    // ---------------- 书签 / 历史 / 菜单 ----------------

    /** 顶栏收藏按钮：当前页已收藏则取消，否则加入书签。 */
    private void toggleBookmarkPage() {
        if (isHome()) {
            toast("请先打开网页");
            return;
        }
        if (store.isBookmarked(currentUrl)) {
            store.removeBookmark(currentUrl);
            toast("已取消收藏");
        } else {
            store.addBookmark(currentUrl, currentTitle);
            toast("已加入书签");
        }
        scheduleAutoUpload();
    }

    private void showBookmarks() { showBookmarks(false, new java.util.HashSet<>()); }

    private void showBookmarks(final boolean multiMode, java.util.Set<String> preselected) {
        final List<BrowserStore.Item> all = store.bookmarks();
        final LinkedHashMap<String, List<BrowserStore.Item>> groups = new LinkedHashMap<>();
        final String UNGROUPED = "未分组";
        for (BrowserStore.Item it : all) {
            String g = (it.folder == null || it.folder.isEmpty()) ? UNGROUPED : it.folder;
            groups.computeIfAbsent(g, k -> new ArrayList<>()).add(it);
        }
        BrowserUi.Panel p = BrowserUi.listPanel(this, "书签");
        final java.util.Set<String> selected = new java.util.HashSet<>(preselected);
        // 多选模式下原地刷新这些控件，不再重建整个面板（避免闪烁和滚动跳顶）
        final java.util.HashMap<String, TextView> rowBoxes = new java.util.HashMap<>();
        final java.util.HashMap<String, TextView> groupLabels = new java.util.HashMap<>();
        final TextView[] countLabel = new TextView[1];
        final TextView[] selectAllBtn = new TextView[1];

        if (all.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "还没有书签",
                    "点下方「添加书签」，或在主页点 + 添加", null));
        } else {
            if (multiMode) {
                TextView c = BrowserUi.text(this, "", 12.5f, BrowserUi.secondary(this), false);
                c.setPadding(BrowserUi.dp(this, 12), 0, BrowserUi.dp(this, 12), BrowserUi.dp(this, 8));
                p.body.addView(c);
                countLabel[0] = c;
            }
            List<String> order = new ArrayList<>();
            if (groups.containsKey(UNGROUPED)) order.add(UNGROUPED);
            List<String> folderOnly = new ArrayList<>();
            for (String g : groups.keySet()) if (!g.equals(UNGROUPED)) folderOnly.add(g);
            Collections.sort(folderOnly);
            order.addAll(folderOnly);
            boolean firstGroup = true;
            for (String gname : order) {
                if (!firstGroup) p.body.addView(BrowserUi.divider(this));
                firstGroup = false;
                int count = 0;
                for (BrowserStore.Item it : groups.get(gname)) if (selected.contains(it.url)) count++;
                TextView gl = BrowserUi.sectionLabel(this, multiMode
                        ? gname + "（" + groups.get(gname).size() + " / 已选 " + count + "）"
                        : gname + "（" + groups.get(gname).size() + "）");
                groupLabels.put(gname, gl);
                p.body.addView(gl);
                for (final BrowserStore.Item it : groups.get(gname)) {
                    if (multiMode) {
                        final String url = it.url;
                        LinearLayout row = buildCheckRow(it.title,
                                it.url + (it.home ? " · 已在主页" : ""),
                                selected.contains(url), v -> {
                                    if (selected.contains(url)) selected.remove(url);
                                    else selected.add(url);
                                    refreshBookmarkCheckState(selected, all, groups,
                                            rowBoxes, groupLabels, countLabel[0], selectAllBtn[0]);
                                });
                        rowBoxes.put(url, (TextView) row.getChildAt(0));
                        p.body.addView(row);
                    } else {
                        LinearLayout row = BrowserUi.row(this, it.title,
                                it.url + (it.home ? " · 已在主页" : ""), v -> {
                                    p.dismiss();
                                    loadUrl(it.url);
                                });
                        row.setOnLongClickListener(v -> {
                            p.dismiss();
                            editingIcon = it.icon;
                            editingTitleDraft = null;
                            editingUrlDraft = null;
                            showBookmarkEditDialog(it.url);
                            return true;
                        });
                        p.body.addView(row);
                    }
                }
            }
        }

        if (multiMode) {
            p.addAction(selected.size() >= all.size() && !all.isEmpty() ? "取消全选" : "全选",
                    BrowserUi.secondary(this), v -> {
                        boolean cancel = selected.size() >= all.size();
                        selected.clear();
                        if (!cancel) for (BrowserStore.Item it : all) selected.add(it.url);
                        refreshBookmarkCheckState(selected, all, groups,
                                rowBoxes, groupLabels, countLabel[0], selectAllBtn[0]);
                        if (selectAllBtn[0] != null) {
                            selectAllBtn[0].setText(cancel ? "全选" : "取消全选");
                        }
                    });
            // addAction 已把按钮加到 actions，取回该按钮用于改文字
            selectAllBtn[0] = p.lastAction;
            p.addAction("移动分组", BrowserUi.blue(this), v -> {
                p.dismiss();
                showBookmarkMoveGroup(selected);
            });
            p.addAction("导出所选", BrowserUi.secondary(this), v -> {
                if (selected.isEmpty()) { toast("还没有选择书签"); return; }
                p.dismiss();
                exportBookmarks(filterBookmarks(all, selected));
            });
            p.addAction("删除所选", BrowserUi.blue(this), v -> {
                if (selected.isEmpty()) { toast("还没有选择书签"); return; }
                p.dismiss();
                confirmAndDelete(selected);
            });
            p.addAction("完成", BrowserUi.secondary(this), v -> {
                p.dismiss();
                showBookmarks();
            });
            refreshBookmarkCheckState(selected, all, groups,
                    rowBoxes, groupLabels, countLabel[0], selectAllBtn[0]);
        } else {
            if (!all.isEmpty()) {
                p.addAction("多选", BrowserUi.secondary(this), v -> {
                    p.dismiss();
                    showBookmarks(true, new java.util.HashSet<>());
                });
            }
            p.addAction("导入书签", BrowserUi.blue(this), v -> {
                bookmarkImportPicker.launch(new String[]{"text/html", "application/json", "text/plain", "*/*"});
            });
            p.addAction("导出书签", BrowserUi.secondary(this), v -> exportBookmarks());
            p.addAction("添加书签", BrowserUi.blue(this), v -> {
                p.dismiss();
                editingBookmarkOldUrl = null;
                editingIcon = "";
                editingTitleDraft = null;
                editingUrlDraft = null;
                showBookmarkEditDialog(null);
            });
        }
        p.addBackAction(this);
        p.show();
    }

    /** 多选行：左侧勾选符号 + 右侧标题与地址，勾选状态可原地刷新。 */
    private LinearLayout buildCheckRow(String title, String subtitle, boolean checked,
                                       View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = BrowserUi.dp(this, 12);
        row.setPadding(pad, BrowserUi.dp(this, 10), pad, BrowserUi.dp(this, 10));

        TextView box = new TextView(this);
        box.setTextSize(18);
        box.setGravity(Gravity.CENTER);
        box.setText(checked ? "☑" : "☐");
        box.setTextColor(checked ? BrowserUi.blue(this) : BrowserUi.secondary(this));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                BrowserUi.dp(this, 24), ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.rightMargin = BrowserUi.dp(this, 8);
        row.addView(box, blp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(BrowserUi.text(this, title, 15, BrowserUi.primary(this), false));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = BrowserUi.text(this, subtitle, 11.5f, BrowserUi.secondary(this), false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = BrowserUi.dp(this, 3);
            texts.addView(sub, slp);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setClickable(true);
        row.setOnClickListener(click);
        return row;
    }

    /** 只刷新已存在的控件：勾选符号、分组计数、顶部已选数量、全选按钮文字。 */
    private void refreshBookmarkCheckState(java.util.Set<String> selected,
                                           List<BrowserStore.Item> all,
                                           java.util.Map<String, List<BrowserStore.Item>> groups,
                                           java.util.Map<String, TextView> rowBoxes,
                                           java.util.Map<String, TextView> groupLabels,
                                           TextView countLabel, TextView selectAllBtn) {
        for (java.util.Map.Entry<String, TextView> e : rowBoxes.entrySet()) {
            boolean on = selected.contains(e.getKey());
            TextView box = e.getValue();
            box.setText(on ? "☑" : "☐");
            box.setTextColor(on ? BrowserUi.blue(this) : BrowserUi.secondary(this));
        }
        for (java.util.Map.Entry<String, TextView> e : groupLabels.entrySet()) {
            List<BrowserStore.Item> list = groups.get(e.getKey());
            if (list == null) continue;
            int n = 0;
            for (BrowserStore.Item it : list) if (selected.contains(it.url)) n++;
            e.getValue().setText(e.getKey() + "（" + list.size() + " / 已选 " + n + "）");
        }
        if (countLabel != null) {
            countLabel.setText("已选 " + selected.size() + " 项 / 共 " + all.size() + " 项");
        }
        if (selectAllBtn != null) {
            selectAllBtn.setText(selected.size() >= all.size() && !all.isEmpty() ? "取消全选" : "全选");
        }
    }

    private List<BrowserStore.Item> filterBookmarks(List<BrowserStore.Item> all, java.util.Set<String> urls) {
        List<BrowserStore.Item> r = new ArrayList<>();
        for (BrowserStore.Item it : all) if (urls.contains(it.url)) r.add(it);
        return r;
    }

    private void confirmAndDelete(java.util.Set<String> urls) {
        BrowserUi.Panel p = BrowserUi.panel(this, "删除书签");
        p.body.addView(BrowserUi.text(this, "确认删除选中的 " + urls.size() + " 个书签？删除后无法恢复。",
                14, BrowserUi.secondary(this), false));
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("删除", BrowserUi.blue(this), v -> {
            int n = store.removeBookmarks(urls);
            scheduleAutoUpload();
            refreshHomeBookmarks();
            p.dismiss();
            toast("已删除 " + n + " 个书签");
            showBookmarks();
        });
        p.addBackAction(this);
        p.show();
    }

    private void showBookmarkMoveGroup(java.util.Set<String> urls) {
        if (urls.isEmpty()) { toast("还没有选择书签"); return; }
        List<BrowserStore.Item> all = store.bookmarks();
        java.util.Set<String> folders = new java.util.TreeSet<>();
        for (BrowserStore.Item it : all) if (it.folder != null && !it.folder.isEmpty()) folders.add(it.folder);

        BrowserUi.Panel p = BrowserUi.panel(this, "移动分组（" + urls.size() + " 项）");
        p.body.addView(BrowserUi.sectionLabel(this, "已有分组"));
        p.body.addView(BrowserUi.row(this, "不分组（移到「未分组」）", "空文件夹", v -> {
            applyGroup(urls, "");
            p.dismiss();
        }));
        for (String f : folders) {
            p.body.addView(BrowserUi.row(this, f, null, v -> {
                applyGroup(urls, f);
                p.dismiss();
            }));
        }
        // 新建分组
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.sectionLabel(this, "新建分组"));
        final EditText input = new EditText(this);
        input.setHint("输入新分组名称");
        input.setSingleLine();
        p.body.addView(input);
        p.addAction("新建并移动", BrowserUi.blue(this), v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) { toast("请输入分组名"); return; }
            applyGroup(urls, name);
            p.dismiss();
        });
        p.addBackAction(this);
        p.show();
    }

    private void applyGroup(java.util.Set<String> urls, String folder) {
        List<BrowserStore.Item> list = store.bookmarks();
        for (BrowserStore.Item it : list) {
            if (urls.contains(it.url)) it.folder = folder;
        }
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (BrowserStore.Item it : list) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("u", it.url); o.put("t", it.title); o.put("time", it.time);
                if (it.icon != null && !it.icon.isEmpty()) o.put("i", it.icon);
                o.put("h", it.home ? 1 : 0);
                if (it.folder != null && !it.folder.isEmpty()) o.put("f", it.folder);
                arr.put(o);
            }
            store.prefs().edit().putString("lb_bookmarks", arr.toString()).apply();
        } catch (Exception ignored) {}
        toast("已移动 " + urls.size() + " 个书签" + (folder.isEmpty() ? "到未分组" : "到「" + folder + "」"));
        showBookmarks();
    }

    /** 从 Uri 读取内容并判定格式：HTML / JSON / URL 列表。返回新增数量。 */
    private int importBookmarksFromUri(Uri uri) {
        String content;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                return 0;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            content = new String(baos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            toast("读取文件失败：" + e.getMessage());
            return 0;
        }
        if (content.trim().isEmpty()) {
            return 0;
        }
        String lower = content.substring(0, Math.min(content.length(), 200)).toLowerCase();
        if (lower.contains("<!doctype netscape") || lower.contains("<dl><p")
                || lower.contains("<a ") && lower.contains("href=")) {
            return importBookmarksFromHtml(content);
        }
        if (content.trim().startsWith("[") || content.trim().startsWith("{")) {
            int n = importBookmarksFromJson(content);
            if (n > 0) {
                return n;
            }
        }
        // 兜底：每行一个 URL
        return importBookmarksFromUrlList(content);
    }

    /** 解析 Netscape HTML 书签格式（Chrome / Edge / Firefox 导出的标准），自动识别 H3 文件夹。 */
    private int importBookmarksFromHtml(String html) {
        // 先把所有文件夹 H3 的位置记下来，再用位置反推每条 <A> 属于哪个文件夹
        java.util.ArrayList<String> folderNames = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> folderPositions = new java.util.ArrayList<>();
        java.util.regex.Matcher hm = java.util.regex.Pattern.compile(
                "<H3[^>]*>([^<]*)</H3>",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
        while (hm.find()) {
            folderPositions.add(hm.start());
            folderNames.add(hm.group(1).trim());
        }
        java.util.regex.Pattern hrefPattern = java.util.regex.Pattern.compile(
                "HREF=\"([^\"]+)\"", java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher am = java.util.regex.Pattern.compile(
                "<A\\s+([^>]*)>([^<]*)</A>",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
        java.util.ArrayList<BrowserStore.Item> items = new java.util.ArrayList<>();
        long now = System.currentTimeMillis();
        while (am.find()) {
            java.util.regex.Matcher href = hrefPattern.matcher(am.group(1));
            if (!href.find()) {
                continue;
            }
            String url = href.group(1).trim();
            if (url.isEmpty() || !url.contains("://")) {
                continue;
            }
            String title = am.group(2).trim();
            String folder = "";
            for (int i = 0; i < folderPositions.size(); i++) {
                if (folderPositions.get(i) < am.start()) {
                    folder = folderNames.get(i);
                } else {
                    break;
                }
            }
            BrowserStore.Item it = new BrowserStore.Item(url,
                    title.isEmpty() ? url : title, now);
            it.folder = folder;
            items.add(it);
        }
        // 一次性写入，避免逐条全量重写导致大文件卡死
        return store.addBookmarksBatch(items);
    }

    /** 解析 JSON：数组 [{u,t,time}] 或对象 {bookmarks:[...]} 或 OK 自有格式。 */
    private int importBookmarksFromJson(String json) {
        try {
            org.json.JSONArray arr;
            String trimmed = json.trim();
            if (trimmed.startsWith("[")) {
                // 顶层直接是数组
                arr = new org.json.JSONArray(trimmed);
            } else {
                org.json.JSONObject obj = new org.json.JSONObject(trimmed);
                if (obj.has("bookmarks") && obj.get("bookmarks") instanceof org.json.JSONArray) {
                    arr = obj.getJSONArray("bookmarks");
                } else {
                    return 0;
                }
            }
            java.util.ArrayList<BrowserStore.Item> items = new java.util.ArrayList<>();
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                String u = o.optString("u", o.optString("url", ""));
                String t = o.optString("t", o.optString("title", u));
                if (u.isEmpty()) continue;
                BrowserStore.Item it = new BrowserStore.Item(u, t.isEmpty() ? u : t, now);
                it.folder = o.optString("f", o.optString("folder", ""));
                it.icon = o.optString("i", o.optString("icon", ""));
                items.add(it);
            }
            return store.addBookmarksBatch(items);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 每行一个 URL（可选加空格标题）。 */
    private int importBookmarksFromUrlList(String text) {
        java.util.ArrayList<BrowserStore.Item> items = new java.util.ArrayList<>();
        long now = System.currentTimeMillis();
        String[] lines = text.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue;
            // URL + 空格 + 标题
            String url, title;
            int sp = line.indexOf(' ');
            if (sp > 0 && line.contains("://")) {
                url = line.substring(0, sp);
                title = line.substring(sp + 1).trim();
            } else {
                url = line;
                title = url;
            }
            if (!url.contains("://")) continue;
            items.add(new BrowserStore.Item(url, title.isEmpty() ? url : title, now));
        }
        return store.addBookmarksBatch(items);
    }

    /** 导出书签为 Netscape HTML（Chrome/Edge/Firefox 通用），然后用 FileProvider 分享。 */
    private void exportBookmarks() { exportBookmarks(store.bookmarks()); }

    private void exportBookmarks(List<BrowserStore.Item> list) {
        if (list == null || list.isEmpty()) {
            toast("还没有书签可以导出");
            return;
        }
        StringBuilder sb = new StringBuilder(1024 + list.size() * 80);
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n");
        sb.append("<!-- This is an automatically generated file. -->\n");
        sb.append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n");
        sb.append("<TITLE>OK浏览器书签</TITLE>\n");
        sb.append("<H1>OK浏览器书签</H1>\n");
        sb.append("<DL><p>\n");
        for (BrowserStore.Item it : list) {
            long addDateSec = it.time > 0 ? it.time / 1000L : System.currentTimeMillis() / 1000L;
            sb.append("  <DT><A HREF=\"")
                    .append(escapeAttr(it.url))
                    .append("\" ADD_DATE=\"").append(addDateSec).append("\">")
                    .append(escapeHtml(it.title.isEmpty() ? it.url : it.title))
                    .append("</A>\n");
        }
        sb.append("</DL><p>\n");
        try {
            File dir = new File(getFilesDir(), "bookmarks");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "okbrowser_bookmarks_" + System.currentTimeMillis() + ".html");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(sb.toString().getBytes("UTF-8"));
            }
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/html");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT, "OK浏览器书签");
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "导出书签到"));
        } catch (Exception e) {
            toast("导出失败：" + e.getMessage());
        }
    }

    private static String escapeAttr(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "&quot;");
    }
    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // ---------------- 主页定制（书签 / 壁纸 / Logo） ----------------

    /** 首次升级时把原来主页的四个快捷入口放入书签，可直接编辑或删除。 */
    /** 新装不再预置默认书签，主页书签网格初始为空（只保留「添加书签」入口）。 */
    private void seedHomeBookmarksOnce() {
        if (store.prefs().getBoolean("lb_home_seeded", false)) {
            return;
        }
        store.prefs().edit().putBoolean("lb_home_seeded", true).apply();
    }

    /** 主页网页发出的书签长按菜单。 */
    private void showBookmarkMenu(final String url) {
        BrowserStore.Item target = null;
        for (BrowserStore.Item it : store.bookmarks()) {
            if (it.url.equals(url)) {
                target = it;
                break;
            }
        }
        if (target == null) {
            return;
        }
        final BrowserStore.Item it = target;
        BrowserUi.Panel p = BrowserUi.panel(this, it.title);
        p.body.addView(BrowserUi.row(this, "打开", it.url, v -> {
            p.dismiss();
            loadUrl(it.url);
        }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "编辑名称和链接", null, v -> {
            p.dismiss();
            editingIcon = it.icon;
            editingTitleDraft = null;
            editingUrlDraft = null;
            showBookmarkEditDialog(it.url);
        }));
        p.body.addView(BrowserUi.row(this, "更换图标", null, v -> {
            p.dismiss();
            editingBookmarkOldUrl = it.url;
            editingIcon = it.icon;
            editingTitleDraft = null;
            editingUrlDraft = null;
            bookmarkIconPicker.launch("image/*");
        }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "从主页移除", "仍保留在书签列表", v -> {
            p.dismiss();
            store.setBookmarkHome(it.url, false);
            refreshHomeBookmarks();
            toast("已从主页移除");
        }));
        p.body.addView(BrowserUi.row(this, "删除书签", null, v -> {
            p.dismiss();
            store.removeBookmark(it.url);
            scheduleAutoUpload();
            refreshHomeBookmarks();
            toast("书签已删除");
        }));
        p.addBackAction(this);
        p.show();
    }

    /** 主页「+」：新建书签，或从已有书签里挑选添加到主页。 */
    private void showHomeAddBookmarkPanel() {
        BrowserUi.Panel p = BrowserUi.panel(this, "添加书签");
        p.body.addView(BrowserUi.row(this, "新建书签", "输入名称、网址并选择图标", v -> {
            p.dismiss();
            editingBookmarkOldUrl = null;
            editingIcon = "";
            editingTitleDraft = null;
            editingUrlDraft = null;
            showBookmarkEditDialog(null);
        }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "从已添加的书签选择",
                "把书签列表里的书签放到主页", v -> {
                    p.dismiss();
                    showHomeBookmarkPicker();
                }));
        p.addBackAction(this);
        p.show();
    }

    /** 从已有书签里挑选放到主页，再次点击即从主页移除。 */
    private void showHomeBookmarkPicker() {
        List<BrowserStore.Item> list = store.bookmarks();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "选择书签");
        if (list.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "还没有书签",
                    "打开网页后收藏，再回来挑选放到主页", null));
        }
        for (final BrowserStore.Item it : list) {
            final boolean onHome = it.home;
            p.body.addView(BrowserUi.rowAction(this, it.title, it.url,
                    onHome ? "移除" : "添加",
                    onHome ? BrowserUi.danger(this) : BrowserUi.blue(this), v -> {
                        store.setBookmarkHome(it.url, !onHome);
                        refreshHomeBookmarks();
                        p.dismiss();
                        toast(onHome ? "已从主页移除" : "已添加到主页");
                        showHomeBookmarkPicker();
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addAction("完成", BrowserUi.blue(this), v -> p.dismiss());
        p.show();
    }

    private boolean isBookmarkOnHome(String url) {
        if (url == null) {
            return false;
        }
        for (BrowserStore.Item it : store.bookmarks()) {
            if (it.url.equals(url)) {
                return it.home;
            }
        }
        return false;
    }

    /** 添加 / 编辑书签弹窗：名称、网址、自定义图标。 */
    private void showBookmarkEditDialog(@Nullable final String oldUrl) {        final boolean isNew = oldUrl == null;
        editingBookmarkOldUrl = oldUrl;
        String title = "";
        String url = "";
        if (!isNew) {
            for (BrowserStore.Item it : store.bookmarks()) {
                if (it.url.equals(oldUrl)) {
                    title = it.title;
                    url = it.url;
                    if (editingIcon == null || editingIcon.isEmpty()) {
                        editingIcon = it.icon;
                    }
                    break;
                }
            }
        }
        // 选图前填了一半的内容优先
        if (editingTitleDraft != null) {
            title = editingTitleDraft;
            editingTitleDraft = null;
        }
        if (editingUrlDraft != null) {
            url = editingUrlDraft;
            editingUrlDraft = null;
        }
        BrowserUi.Panel p = BrowserUi.panel(this, isNew ? "添加书签" : "编辑书签");
        final EditText titleField = davField("名称", title, false);
        final EditText urlField = davField("网址，如 https://www.baidu.com", url, false);
        p.body.addView(titleField);
        p.body.addView(urlField);
        p.body.addView(BrowserUi.rowAction(this, "书签图标",
                editingIcon == null || editingIcon.isEmpty()
                        ? "默认显示名称首字" : "已选择自定义图片",
                "选择图片", BrowserUi.blue(this), v -> {
                    editingTitleDraft = titleField.getText().toString();
                    editingUrlDraft = urlField.getText().toString();
                    p.dismiss();
                    bookmarkIconPicker.launch("image/*");
                }));
        if (!isNew) {
            final boolean onHome = isBookmarkOnHome(oldUrl);
            p.body.addView(BrowserUi.divider(this));
            p.body.addView(BrowserUi.rowAction(this, "显示在主页",
                    onHome ? "当前已显示在主页书签" : "把这本书签放到主页",
                    onHome ? "移除" : "添加",
                    BrowserUi.blue(this), v -> {
                        store.setBookmarkHome(oldUrl, !onHome);
                        p.dismiss();
                        refreshHomeBookmarks();
                        toast(onHome ? "已从主页移除" : "已添加到主页");
                    }));
        }
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        if (!isNew) {
            p.addAction("删除", BrowserUi.danger(this), v -> {
                store.removeBookmark(oldUrl);
                scheduleAutoUpload();
                p.dismiss();
                refreshHomeBookmarks();
                toast("书签已删除");
            });
        }
        p.addAction("保存", BrowserUi.blue(this), v -> {
            String u = normalizeLink(urlField.getText().toString().trim());
            String t = titleField.getText().toString().trim();
            if (u.isEmpty()) {
                toast("请填写网址");
                return;
            }
            String icon = editingIcon == null ? "" : editingIcon;
            if (isNew) {
                store.addBookmark(u, t, icon);
            } else {
                store.updateBookmark(oldUrl, u, t, icon);
            }
            scheduleAutoUpload();
            p.dismiss();
            refreshHomeBookmarks();
            toast(isNew ? "书签已添加" : "书签已修改");
        });
        p.show();
    }

    /** 选择书签图标后回到编辑弹窗。 */
    private void setBookmarkIcon(Uri uri) {
        byte[] data = compressImage(uri, 128, 88, false);
        if (data == null) {
            toast("无法读取图片");
            return;
        }
        editingIcon = "data:image/jpeg;base64," + Base64.encodeToString(data, Base64.NO_WRAP);
        showBookmarkEditDialog(editingBookmarkOldUrl);
    }

    /** 主页（书签网格）刷新；不在主页时忽略。 */
    private void refreshHomeBookmarks() {
        applyHomeConfig();
    }

    private String normalizeLink(String v) {
        if (v == null) {
            return "";
        }
        v = v.trim();
        if (v.isEmpty()) {
            return "";
        }
        String lower = v.toLowerCase(Locale.US);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return v;
        }
        if (lower.startsWith("javascript:") || lower.startsWith("data:")) {
            return "";
        }
        if (lower.startsWith("www.") || looksLikeUrl(v)) {
            return "https://" + v;
        }
        return v;
    }

    private File wallpaperFile() {
        return new File(getFilesDir(), WALLPAPER_FILE);
    }

    private File logoFile() {
        return new File(getFilesDir(), LOGO_FILE);
    }

    private void setHomeWallpaper(Uri uri) {
        byte[] data = compressImage(uri, 1280, 78, false);
        if (data == null) {
            toast("无法读取图片");
            return;
        }
        try {
            writeFile(wallpaperFile(), data);
            toast("壁纸已更换");
            applyHomeConfig();
        } catch (Exception e) {
            toast("设置壁纸失败");
        }
    }

    private void setHomeLogo(Uri uri) {
        byte[] data = compressImage(uri, 256, 100, true);
        if (data == null) {
            toast("无法读取图片");
            return;
        }
        try {
            writeFile(logoFile(), data);
            toast("Logo 已更换");
            applyHomeConfig();
        } catch (Exception e) {
            toast("设置 Logo 失败");
        }
    }

    private void writeFile(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        out.write(data);
        out.close();
    }

    /** 读取图片并按最长边压缩，png=true 保留透明。 */
    private byte[] compressImage(Uri uri, int maxSide, int quality, boolean png) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) {
                return null;
            }
            BitmapFactory.decodeStream(in, null, bounds);
            in.close();
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > maxSide * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            in = getContentResolver().openInputStream(uri);
            Bitmap bmp = BitmapFactory.decodeStream(in, null, opts);
            if (in != null) {
                in.close();
            }
            if (bmp == null) {
                return null;
            }
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            float scale = Math.min(1f, maxSide / (float) Math.max(w, h));
            if (scale < 1f) {
                Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(w * scale)),
                        Math.max(1, Math.round(h * scale)), true);
                if (scaled != bmp) {
                    bmp.recycle();
                }
                bmp = scaled;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (png) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
            } else {
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos);
            }
            bmp.recycle();
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private String fileDataUri(File f, String mime) {
        if (f == null || !f.exists() || f.length() <= 0) {
            return "";
        }
        try {
            byte[] data = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0;
            int n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) {
                off += n;
            }
            in.close();
            return "data:" + mime + ";base64,"
                    + Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    /** 把壁纸、Logo、书签与搜索引擎应用到主页网页。 */
    private void applyHomeConfig() {
        if (web == null || !isHome()) {
            return;
        }
        try {
            JSONObject cfg = new JSONObject();
            String wallpaper = fileDataUri(wallpaperFile(), "image/jpeg");
            String logo = fileDataUri(logoFile(), "image/png");
            cfg.put("wallpaper", wallpaper);
            cfg.put("logo", logo);
            // 自定义壁纸时隐藏顶部说明与底部提示文字
            cfg.put("hideSub", !wallpaper.isEmpty());
            cfg.put("hideTip", !wallpaper.isEmpty());
            cfg.put("hideTipBar", store.homeTipBarHidden());
            cfg.put("searchName", searchEngineName());
            JSONArray arr = new JSONArray();
            for (BrowserStore.Item it : store.bookmarks()) {
                if (!it.home) {
                    continue;
                }
                JSONObject o = new JSONObject();
                o.put("title", it.title);
                o.put("url", it.url);
                o.put("icon", it.icon == null ? "" : it.icon);
                arr.put(o);
            }
            cfg.put("bookmarks", arr);
            web.evaluateJavascript("window.LB_APPLY&&LB_APPLY("
                    + JSONObject.quote(cfg.toString()) + ")", null);
            // 返回主页时清掉搜索框残留焦点与光标，避免没输入时光标一直闪
            web.evaluateJavascript("(function(){try{var q=document.getElementById('q');"
                    + "if(q){q.blur();q.value='';}"
                    + "if(document.activeElement&&document.activeElement.blur){document.activeElement.blur();}"
                    + "}catch(e){}})()", null);
            hideKeyboard();
            // 有壁纸时状态栏取壁纸顶部颜色，和网页画面无缝衔接
            updateHomeStatus(wallpaper.isEmpty());
            // 搜索框与书签网格宽度对齐底部胶囊
            applyHomeWidth();
        } catch (Exception ignored) {
        }
    }

    /** 主页搜索框与主页书签宽度对齐底部胶囊（与 updateDockLayout 的算法一致）。 */
    private void applyHomeWidth() {
        if (web == null || store == null || !isHome()) {
            return;
        }
        int count = store.dockCount();
        if (count <= 0) {
            return;
        }
        int avail = getResources().getDisplayMetrics().widthPixels - BrowserUi.dp(this, 30);
        int size = Math.min(BrowserUi.dp(this, 50),
                Math.max(BrowserUi.dp(this, 36), avail / count));
        // 改按钮数量的当下 dockHost 还没重新布局，getWidth() 仍是旧值，
        // 所以先按同一算法估算并立即生效，等布局真正变化后再用实测宽度校准
        pushHomeWidth(size * count + BrowserUi.dp(this, 10));
        final View host = dockHost;
        if (host != null) {
            host.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b,
                                           int ol, int ot, int or, int ob) {
                    v.removeOnLayoutChangeListener(this);
                    if (web != null && store != null && isHome() && v.getWidth() > 0) {
                        pushHomeWidth(v.getWidth());
                    }
                }
            });
        }
    }

    private void pushHomeWidth(int widthPx) {
        if (web == null || widthPx <= 0) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0) {
            density = 1f;
        }
        int css = Math.round(widthPx / density);
        web.evaluateJavascript("window.__lbSetHomeWidth && window.__lbSetHomeWidth("
                + css + ");", null);
    }

    private void updateHomeStatus(boolean noWallpaper) {
        if (statusScrim == null) {
            return;
        }
        if (noWallpaper) {
            resetStatusBar();
            statusScrim.setBackgroundColor(Color.TRANSPARENT);
            return;
        }
        int color = wallpaperTopColor();
        if (color == 0) {
            return;
        }
        statusScrim.setBackgroundColor(color);
        int lum = (Color.red(color) * 299 + Color.green(color) * 587
                + Color.blue(color) * 114) / 1000;
        applyStatusBarColor(Color.TRANSPARENT, lum > 150);
    }

    /** 取壁纸顶部像素，叠加与网页一致的 30% 暗色蒙层。 */
    private int wallpaperTopColor() {
        File f = wallpaperFile();
        if (!f.exists()) {
            return 0;
        }
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 8;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (bmp == null) {
                return 0;
            }
            int x = bmp.getWidth() / 2;
            int y = Math.min(2, bmp.getHeight() - 1);
            int c = bmp.getPixel(x, y);
            bmp.recycle();
            int r = (int) (Color.red(c) * 0.7f + 10 * 0.3f);
            int g = (int) (Color.green(c) * 0.7f + 14 * 0.3f);
            int b = (int) (Color.blue(c) * 0.7f + 24 * 0.3f);
            return Color.rgb(r, g, b);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 主页外观设置：壁纸、Logo、恢复默认。 */
    private void showHomeAppearancePanel() {
        final boolean hasWall = wallpaperFile().exists();
        final boolean hasLogo = logoFile().exists();
        BrowserUi.Panel p = BrowserUi.panel(this, "主页外观");
        p.body.addView(BrowserUi.rowAction(this, "主页壁纸",
                hasWall ? "已设置自定义壁纸" : "默认液态渐变背景",
                hasWall ? "更换" : "选择", BrowserUi.blue(this), v -> {
                    p.dismiss();
                    wallpaperPicker.launch("image/*");
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "主页 Logo",
                hasLogo ? "已设置自定义 Logo" : "默认 ok 图标",
                hasLogo ? "更换" : "选择", BrowserUi.blue(this), v -> {
                    p.dismiss();
                    logoPicker.launch("image/*");
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "恢复默认外观",
                "清除自定义壁纸与 Logo", "恢复", BrowserUi.secondary(this), v -> {
                    wallpaperFile().delete();
                    logoFile().delete();
                    p.dismiss();
                    toast("已恢复默认外观");
                    applyHomeConfig();
                }));
        p.body.addView(BrowserUi.sectionLabel(this,
                "设置壁纸后会隐藏主页顶部的说明文字和底部提示，保持画面干净"));
        p.addBackAction(this);
        p.show();
    }

    // ---------------- 搜索引擎 ----------------

    private String searchEngineName() {
        String key = store.searchEngine();
        if ("custom".equals(key)) {
            String n = store.customSearchName();
            return n.isEmpty() ? "自定义" : n;
        }
        for (String[] e : SEARCH_ENGINES) {
            if (e[0].equals(key)) {
                return e[1];
            }
        }
        return "必应";
    }

    private String searchUrl(String q) {
        String encoded = Uri.encode(q);
        String key = store.searchEngine();
        if ("custom".equals(key)) {
            String tpl = store.customSearchUrl();
            if (!tpl.isEmpty()) {
                return tpl.contains("%s") ? tpl.replace("%s", encoded) : tpl + encoded;
            }
            return SEARCH_BING + encoded;
        }
        for (String[] e : SEARCH_ENGINES) {
            if (e[0].equals(key)) {
                return e[2] + encoded;
            }
        }
        return SEARCH_BING + encoded;
    }

    private void showSearchEnginePanel() {
        final String current = store.searchEngine();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "搜索引擎");
        for (final String[] e : SEARCH_ENGINES) {
            p.body.addView(BrowserUi.rowAction(this, e[1], e[2],
                    e[0].equals(current) ? "使用中" : "设为",
                    e[0].equals(current) ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setSearchEngine(e[0]);
                        p.dismiss();
                        toast("搜索引擎：" + e[1]);
                        applyHomeConfig();
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.body.addView(BrowserUi.rowAction(this, "自定义",
                store.customSearchUrl().isEmpty()
                        ? "设置名称与搜索地址模板" : store.customSearchUrl(),
                "custom".equals(current) ? "使用中" : "设置",
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showCustomSearchPanel();
                }));
        p.addBackAction(this);
        p.show();
    }

    private void showCustomSearchPanel() {
        BrowserUi.Panel p = BrowserUi.panel(this, "自定义搜索引擎");
        final EditText name = davField("名称，如 夸克", store.customSearchName(), false);
        final EditText tpl = davField("搜索地址，用 %s 代替关键词", store.customSearchUrl(), false);
        p.body.addView(name);
        p.body.addView(tpl);
        p.body.addView(BrowserUi.sectionLabel(this,
                "示例：https://www.baidu.com/s?wd=%s，也可以直接填写地址前缀"));
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("保存并使用", BrowserUi.blue(this), v -> {
            String n = name.getText().toString().trim();
            String t = tpl.getText().toString().trim();
            if (t.isEmpty()) {
                toast("请填写搜索地址");
                return;
            }
            store.setCustomSearchName(n);
            store.setCustomSearchUrl(t);
            store.setSearchEngine("custom");
            p.dismiss();
            toast("已使用自定义搜索引擎");
            applyHomeConfig();
        });
        p.show();
    }

    private void showHistory() {
        List<BrowserStore.Item> list = store.history();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "历史记录");
        if (list.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "暂无历史记录", "浏览过的网页会出现在这里", null));
        }
        int shown = 0;
        for (final BrowserStore.Item it : list) {
            if (shown++ >= 100) {
                break;
            }
            p.body.addView(BrowserUi.row(this, it.title, it.url, v -> {
                p.dismiss();
                loadUrl(it.url);
            }));
            p.body.addView(BrowserUi.divider(this));
        }
        if (!list.isEmpty()) {
            p.addAction("清空", BrowserUi.danger(this), v -> {
                store.clearHistory();
                p.dismiss();
                toast("历史记录已清空");
            });
        }
        p.addBackAction(this);
        p.show();
    }

    /** 菜单分组小标题（纯分组标签，不折叠）。 */
    private void menuSection(BrowserUi.Panel p, String title) {
        TextView t = BrowserUi.text(this, title, 13f, BrowserUi.secondary(this), true);
        int l = BrowserUi.dp(this, 12);
        t.setPadding(l, BrowserUi.dp(this, 13), l, BrowserUi.dp(this, 1));
        p.body.addView(t);
    }


    private void showMenu() {
        panelStack.clear(); // 菜单是面板导航的根
        BrowserUi.Panel p = BrowserUi.listPanel(this, "菜单");

        // ---- 主页与外观 ----
        menuSection(p, "主页与外观");
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_palette, "主页外观",
                "更换主页壁纸与 Logo",
                wallpaperFile().exists() || logoFile().exists() ? "已自定义" : "默认",
                wallpaperFile().exists() || logoFile().exists()
                        ? BrowserUi.blue(this) : null,
                v -> {
                    openChild(this::showMenu, this::showHomeAppearancePanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_sliders, "外观与胶囊",
                "悬浮胶囊 / 滑动隐藏 / 前进后退 / 透明度", null, null, v -> {
                    openChild(this::showMenu, this::showAppearancePanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_home, "主页",
                isHome() ? "内置主页" : currentUrl, null, null,
                v -> openChild(this::showMenu, this::showHomePagePanel)));

        // ---- 下载 ----
        menuSection(p, "下载");
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_download, "下载管理",
                "查看与管理下载的文件", downloadManagerHint(), null, v -> {
                    p.dismiss();
                    openDownloadManager();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_download, "下载方式",
                "点按切换下载模式", downloadModeLabel(), null, v -> {
                    openChild(this::showMenu, this::showDownloadModePanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_savepage, "保存网页",
                "把当前网页离线保存为单个文件", null, null, v -> {
                    p.dismiss();
                    saveWebArchive();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_savedpages, "保存网页记录",
                "打开 / 分享 / 管理已保存的快照", savedPagesHint(), null, v -> {
                    openChild(this::showMenu, this::showSavedPagesPanel);
                }));

        // ---- 书签与历史 ----
        menuSection(p, "书签与历史");
        final boolean bookmarked = store.isBookmarked(currentUrl);
        p.body.addView(BrowserUi.rowIcon(this,
                bookmarked ? R.drawable.lb_ic_bookmark : R.drawable.lb_ic_bookmark_add,
                bookmarked ? "取消收藏" : "收藏本页",
                isHome() ? "首页不可收藏" : currentUrl, null, null, v -> {
                    if (isHome()) {
                        toast("请先打开网页");
                        return;
                    }
                    boolean isBm = store.isBookmarked(currentUrl);
                    if (isBm) {
                        store.removeBookmark(currentUrl);
                        toast("已取消收藏");
                        updateMenuRowIconTitle(v, R.drawable.lb_ic_bookmark_add,
                                "收藏本页", isHome() ? "首页不可收藏" : currentUrl);
                    } else {
                        store.addBookmark(currentUrl, currentTitle);
                        toast("已加入书签");
                        updateMenuRowIconTitle(v, R.drawable.lb_ic_bookmark,
                                "取消收藏", isHome() ? "首页不可收藏" : currentUrl);
                    }
                    scheduleAutoUpload();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_bookmark, "书签",
                "收藏的网页", store.bookmarks().size() + " 条", null, v -> {
                    openChild(this::showMenu, this::showBookmarks);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_history, "历史记录",
                "浏览过的网页", store.history().size() + " 条", null, v -> {
                    openChild(this::showMenu, this::showHistory);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_newtab, "标签页",
                "打开的页面", tabs.size() + " 个", null, v -> {
                    openChild(this::showMenu, this::showTabsPanel);
                }));

        // ---- 浏览 ----
        menuSection(p, "浏览");
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_globe, "地址栏显示",
                "网址显示链接开头，网页名称显示标题（如“百度”）",
                BrowserStore.ADDRESS_TITLE.equals(store.addressMode()) ? "网页名称" : "网址",
                BrowserUi.blue(this), v -> {
                    boolean toTitle = !BrowserStore.ADDRESS_TITLE.equals(store.addressMode());
                    store.setAddressMode(toTitle
                            ? BrowserStore.ADDRESS_TITLE : BrowserStore.ADDRESS_URL);
                    address.clearFocus();
                    updateAddress(currentUrl);
                    toast(toTitle ? "地址栏显示网页名称" : "地址栏显示网址");
                    updateMenuRowStatus(v, toTitle ? "网页名称" : "网址", BrowserUi.blue(this));
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_search, "搜索引擎",
                "搜索、主页搜索框与复制文字搜索都会使用",
                searchEngineName(), BrowserUi.blue(this), v -> {
                    openChild(this::showMenu, this::showSearchEnginePanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, uaIcon(store.uaMode()), "网页切换",
                "手机 / 电脑 / Win Chrome / 自定义", uaLabel(store.uaMode()),
                BrowserUi.blue(this), v -> {
                    openChild(this::showMenu, this::showUaPanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_incognito, "无痕模式",
                "不记录历史，退出时清理缓存与 Cookie", incognito ? "已开启" : "已关闭",
                incognito ? BrowserUi.blue(this) : null, v -> {
                    setIncognito(!incognito);
                    updateMenuRowStatus(v, incognito ? "已开启" : "已关闭",
                            incognito ? BrowserUi.blue(this) : null);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_restore_page,
                "默认打开上次关闭的网页",
                "关闭后再打开浏览器，自动回到上次浏览的页面",
                store.restoreLast() ? "已开启" : "已关闭",
                store.restoreLast() ? BrowserUi.blue(this) : null, v -> {
                    store.setRestoreLast(!store.restoreLast());
                    toast(store.restoreLast() ? "已开启，下次启动回到上次网页" : "已关闭");
                    updateMenuRowStatus(v, store.restoreLast() ? "已开启" : "已关闭",
                            store.restoreLast() ? BrowserUi.blue(this) : null);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_clipboard, "复制链接提示",
                "复制链接后提示打开，复制文字后提示搜索",
                store.clipTip() ? "已开启" : "已关闭",
                store.clipTip() ? BrowserUi.blue(this) : null, v -> {
                    store.setClipTip(!store.clipTip());
                    if (!store.clipTip()) {
                        removeClipTip();
                    }
                    toast(store.clipTip() ? "已开启复制提示" : "已关闭复制提示");
                    updateMenuRowStatus(v, store.clipTip() ? "已开启" : "已关闭",
                            store.clipTip() ? BrowserUi.blue(this) : null);
                }));

        // ---- 广告拦截 ----
        menuSection(p, "广告拦截");
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_shield, "广告拦截",
                "内置域名规则 + 自定义隐藏", AdBlocker.enabled(this) ? "已开启" : "已关闭",
                AdBlocker.enabled(this) ? BrowserUi.blue(this) : null, v -> {
                    AdBlocker.setEnabled(this, !AdBlocker.enabled(this));
                    applyAdEnabled();
                    updateMenuRowStatus(v, AdBlocker.enabled(this) ? "已开启" : "已关闭",
                            AdBlocker.enabled(this) ? BrowserUi.blue(this) : null);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_target, "标记广告元素",
                "点选页面元素后隐藏", null, null, v -> {
                    p.dismiss();
                    if (!markMode) {
                        toggleMarkMode();
                    } else {
                        toast("标记模式已开启，点击要隐藏的元素");
                    }
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_shield, "自定义去广告",
                "自定义规则 / 导入规则源码 / 订阅源",
                (AdBlocker.customRules(this).size() + AdBlocker.totalSubRules(this)) + " 条",
                BrowserUi.blue(this), v -> {
                    openChild(this::showMenu, this::showAdCustomRules);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_menu, "标记的广告",
                "查看 / 删除所有站点已标记的广告元素",
                AdBlocker.totalRuleCount(this) + " 条", BrowserUi.blue(this), v -> {
                    openChild(this::showMenu, this::showAdRulesManager);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_shield, "广告拦截与标记",
                "拦截广告域名，标记页面上的广告块",
                AdBlocker.enabled(this) ? "已开启" : "已关闭",
                BrowserUi.blue(this), v -> {
                    openChild(this::showMenu, this::showAdPanel);
                }));

        // ---- 工具 ----
        menuSection(p, "工具");
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_scripts, "扩展与油猴脚本",
                "增强网页功能", store.enabledScriptCount() + " 个脚本启用中",
                null, v -> {
                    openChild(this::showMenu, this::showScriptsPanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_cloud_up, "WebDAV 同步",
                "书签与设置云备份",
                store.davUrl().isEmpty() ? "未配置" : store.davUrl(),
                store.davUrl().isEmpty() ? null : BrowserUi.blue(this), v -> {
                    openChild(this::showMenu, this::showWebDavPanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_share, "分享本页",
                null, null, null, v -> {
                    p.dismiss();
                    sharePage();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_clipboard, "更新日志",
                "查看各版本更新内容", null, null, v -> {
                    openChild(this::showMenu, this::showChangelogPanel);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_refresh, "检查更新",
                "当前版本 " + appVersion(), null, null, v -> {
                    panelStack.clear();
                    p.dismiss();
                    checkForUpdate(false);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_info, "关于 OK 浏览器",
                "版本、包名与应用简介", null, null, v -> {
                    openChild(this::showMenu, this::showAboutPanel);
                }));

        // 菜单是根面板，右下角是"关闭"而不是"返回"
        p.addAction("关闭", BrowserUi.secondary(this), v -> {
            panelStack.clear();
            p.dismiss();
        });

        // 菜单页标题加大，层级高于选项文字
        p.root.removeViewAt(0);
        TextView menuTitle = BrowserUi.text(this, "菜单", 20, BrowserUi.primary(this), true);
        menuTitle.setPadding(0, 0, 0, BrowserUi.dp(this, 8));
        p.root.addView(menuTitle, 0);

        p.show();
    }

    /** 更新日志：按版本与日期列出各版本实际改动。 */
    private void showChangelogPanel() {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "更新日志");
        final String[][] logs = new String[][]{
                {"1.0.14 · 2026-12-14",
                        "新增「检查更新」：菜单 → 工具 → 检查更新，可手动查询 GitHub 最新版本",
                        "每次启动静默检查一次更新：没有新版本不打扰，发现新版本才弹窗",
                        "更新弹窗展示更新内容、文件大小，可一键下载新版或打开发布页；选「本版本不提醒」后该版本不再自动弹窗",
                        "主题皮肤默认改为「幻彩」"},
                {"1.0.13 · 2026-12-12",
                        "书签支持 HTML 导入（Chrome / Edge / Firefox 导出文件），新增分组与多选（批量删除 / 移动分组 / 导出），新增书签不再自动塞进首页",
                        "网页下拉刷新：下拉显示标识、松手才刷新、上拉取消",
                        "地址栏默认显示网页名称，点按后进入可编辑的完整网址",
                        "悬浮胶囊位置三选一：压在网页上 / 全部胶囊独立 / 仅顶栏独立，默认仅顶栏独立；滑动自动隐藏默认开启",
                        "广告拦截增强：扩充广告域名与路径规则，新增弹窗守卫与残留广告 iframe 清理",
                        "广告拦截新增「自定义去广告」独立入口：手动规则、导入规则源码（txt / json / hosts / AdBlock 列表）、订阅规则源自动更新",
                        "外观与胶囊新增「主题皮肤」：经典黑白 + 5 套彩色光效",
                        "扩展与油猴脚本新增脚本站直达：脚本猫 / GreasyFork / 油猴中文网 / OpenUserJS / Userscript.Zone",
                        "设置页去掉「小窗播放」选项（全屏工具条的小窗按钮保留）"},
                {"1.0.12 · 2026-12-03",
                        "修复其它应用「在浏览器中打开」时页面被塞进对方界面的问题：改用独立任务栈，不再与来源应用混在一起",
                        "外部链接打开后按返回直接回到来源应用，并保留已打开的标签页"},
                {"1.0.11 · 2026-12-03",
                        "菜单「分享本页」下方新增「更新日志」与「关于 OK 浏览器」",
                        "清理废弃代码，安装包更精简"},
                {"1.0.10 · 2026-11-30",
                        "菜单选项点击后停留在菜单页，开关状态即时刷新、不再闪烁",
                        "新增「滑动显示停手隐藏」：滑动时显示顶栏与底栏，停手后自动收起",
                        "视频全屏体验升级：网页自带播放器、右边缘三按钮（横竖屏 / 下载 / 小窗），不再强制横屏，修复横屏白边"},
                {"1.0.9 · 2026-11-30",
                        "版本维护与稳定性提升"},
                {"1.0.8 · 2026-11-30",
                        "视频播放不再自动横屏，仅在手动全屏时才横屏",
                        "全部提示改为液态胶囊样式"},
                {"1.0.7 · 2026-11-29",
                        "H5 网页滑动隐藏胶囊，修复滑动卡顿",
                        "顶栏、底栏与主页宽度对齐",
                        "菜单重新分组：主页与外观 / 下载 / 浏览 / 书签与历史 / 广告拦截 / 工具",
                        "新增保存网页记录：离线保存、打开、分享、编辑、另存",
                        "视频全屏增强：手势调节亮度与音量、横竖屏切换、下载、小窗",
                        "主页去除标题小字，下载页适配状态栏"},
        };
        for (int i = 0; i < logs.length; i++) {
            String[] block = logs[i];
            TextView title = BrowserUi.text(this, "v" + block[0], 14, BrowserUi.blue(this), true);
            title.setPadding(0, BrowserUi.dp(this, i == 0 ? 2 : 12), 0, BrowserUi.dp(this, 4));
            p.body.addView(title);
            for (int j = 1; j < block.length; j++) {
                TextView item = BrowserUi.text(this, "• " + block[j], 12.5f,
                        BrowserUi.primary(this), false);
                item.setPadding(BrowserUi.dp(this, 8), BrowserUi.dp(this, 2), 0, BrowserUi.dp(this, 2));
                p.body.addView(item);
            }
            if (i < logs.length - 1) {
                p.body.addView(BrowserUi.divider(this));
            }
        }
        p.addBackAction(this);
        p.show();
    }

    /** 关于 OK 浏览器：版本、包名与应用简介。 */
    private void showAboutPanel() {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "关于 OK 浏览器");

        TextView app = BrowserUi.text(this, "OK 浏览器", 20, BrowserUi.primary(this), true);
        app.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        app.setPadding(0, BrowserUi.dp(this, 6), 0, BrowserUi.dp(this, 4));
        p.body.addView(app);

        TextView slogan = BrowserUi.text(this, "轻量 · 液态玻璃 · 广告可标记隐藏 · 视频可探测下载",
                11.5f, BrowserUi.secondary(this), false);
        slogan.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        slogan.setPadding(0, 0, 0, BrowserUi.dp(this, 10));
        p.body.addView(slogan);

        p.body.addView(BrowserUi.divider(this));
        addAboutRow(p, "版本", appVersion());
        p.body.addView(BrowserUi.divider(this));
        addAboutRow(p, "包名", getPackageName());
        p.body.addView(BrowserUi.divider(this));
        addAboutRow(p, "内核", "系统 WebView");
        p.body.addView(BrowserUi.divider(this));
        addAboutRow(p, "简介", "基于系统 WebView 的轻量浏览器，支持无痕浏览、广告拦截、油猴脚本、WebDAV 同步与视频探测下载。");

        p.addBackAction(this);
        p.show();
    }

    private void addAboutRow(BrowserUi.Panel p, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, BrowserUi.dp(this, 9), 0, BrowserUi.dp(this, 9));
        TextView l = BrowserUi.text(this, label, 13, BrowserUi.secondary(this), false);
        row.addView(l, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView v = BrowserUi.text(this, value, 13, BrowserUi.primary(this), false);
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        vl.leftMargin = BrowserUi.dp(this, 12);
        row.addView(v, vl);
        p.body.addView(row);
    }

    private String appVersion() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception e) {
            return "未知版本";
        }
    }

    private static final String UPDATE_API =
            "https://api.github.com/repos/by32mu/OKBrowser/releases/latest";

    /** 检查更新：后台查询 GitHub 最新 Release，与当前版本比较后提示或展示更新内容。 */
    private void checkForUpdate(final boolean silent) {
        if (!silent) {
            toast("正在检查更新…");
        }
        new Thread(() -> {
            String body = null;
            String error = null;
            try {
                body = httpGetText(UPDATE_API);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final String text = body;
            final String err = error;
            runOnUiThread(() -> {
                if (text == null) {
                    if (!silent) {
                        toast("检查更新失败：" + (err == null ? "网络异常" : err));
                    }
                    return;
                }
                try {
                    JSONObject json = new JSONObject(text);
                    String tag = json.optString("tag_name", "").trim();
                    String remote = (tag.startsWith("v") || tag.startsWith("V"))
                            ? tag.substring(1) : tag;
                    String current = currentVersionName();
                    if (remote.isEmpty()) {
                        if (!silent) {
                            toast("检查更新失败：未获取到版本号");
                        }
                        return;
                    }
                    if (compareVersion(remote, current) <= 0) {
                        if (!silent) {
                            toast("已是最新版本 " + current);
                        }
                        return;
                    }
                    if (silent && remote.equals(store.updateSkipVersion())) {
                        return; // 用户选了「本版本不提醒」
                    }
                    String notes = json.optString("body", "");
                    String pageUrl = json.optString("html_url", "");
                    String apkUrl = "";
                    String apkName = "OKBrowser-" + remote + ".apk";
                    long apkSize = 0;
                    JSONArray assets = json.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.optJSONObject(i);
                            if (a == null) {
                                continue;
                            }
                            String n = a.optString("name", "");
                            if (n.toLowerCase(Locale.US).endsWith(".apk")) {
                                apkUrl = a.optString("browser_download_url", "");
                                apkName = n;
                                apkSize = a.optLong("size", 0);
                                break;
                            }
                        }
                    }
                    if (apkUrl.isEmpty()) {
                        apkUrl = "https://github.com/by32mu/OKBrowser/releases/download/"
                                + tag + "/" + apkName;
                    }
                    showUpdatePanel(tag, remote, notes, pageUrl, apkUrl, apkName, apkSize);
                } catch (Exception e) {
                    if (!silent) {
                        toast("检查更新失败：返回内容无法解析");
                    }
                }
            });
        }).start();
    }

    private String currentVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** 比较版本号：a 大于 b 返回 1，小于返回 -1，相等返回 0。 */
    private static int compareVersion(String a, String b) {
        String[] pa = a == null ? new String[0] : a.trim().split("[^0-9]+");
        String[] pb = b == null ? new String[0] : b.trim().split("[^0-9]+");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            long va = i < pa.length ? parseVersionPart(pa[i]) : 0;
            long vb = i < pb.length ? parseVersionPart(pb[i]) : 0;
            if (va != vb) {
                return va > vb ? 1 : -1;
            }
        }
        return 0;
    }

    private static long parseVersionPart(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 去掉 Release 说明里的 Markdown 标记，直接作为纯文本展示。 */
    private static String cleanReleaseNotes(String notes) {
        if (notes == null) {
            return "";
        }
        String s = notes.replace("\r", "");
        s = s.replaceAll("(?m)^#{1,6}\\s*", "");
        s = s.replace("**", "").replace("`", "");
        return s.trim();
    }

    /** 发现新版本：展示更新说明，可打开下载或发布页。 */
    private void showUpdatePanel(String tag, String ver, String notes, String pageUrl,
                                 final String apkUrl, final String apkName, long apkSize) {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "发现新版本 " + ver);
        p.body.addView(BrowserUi.row(this, "当前版本 " + currentVersionName(),
                "最新版本 " + tag + (apkSize > 0 ? " · " + sizeText(apkSize) : ""), null));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.sectionLabel(this, "更新内容"));
        String notesText = cleanReleaseNotes(notes);
        if (notesText.isEmpty()) {
            notesText = "暂无更新说明";
        }
        TextView bodyView = BrowserUi.text(this, notesText, 12.5f, BrowserUi.primary(this), false);
        bodyView.setLineSpacing(BrowserUi.dp(this, 2), 1f);
        bodyView.setPadding(BrowserUi.dp(this, 4), BrowserUi.dp(this, 2),
                BrowserUi.dp(this, 4), BrowserUi.dp(this, 6));
        p.body.addView(bodyView);
        if (!pageUrl.isEmpty()) {
            p.addAction("发布页", BrowserUi.secondary(this), v -> {
                p.dismiss();
                loadUrl(pageUrl);
            });
        }
        p.addAction("本版本不提醒", BrowserUi.secondary(this), v -> {
            store.setUpdateSkipVersion(ver);
            p.dismiss();
        });
        if (!apkUrl.isEmpty()) {
            p.addAction("下载新版", BrowserUi.blue(this), v -> {
                p.dismiss();
                startDownload(apkUrl, apkName);
            });
        }
        p.show();
    }

    /** 主页子页：设为主页 / 自定义主页 / 恢复内置。 */
    private void showHomePagePanel() {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "主页");
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_home, "设为主页",
                isHome() ? "当前在内置主页，先打开网页再设" : currentUrl, null, null, v -> {
                    if (isHome()) {
                        toast("请先打开网页");
                        return;
                    }
                    store.setHomeUrl(currentUrl);
                    toast("已设为默认主页");
                    p.dismiss();
                    showMenu();
                }));
        p.body.addView(BrowserUi.divider(this));
        String home = store.homeUrl();
        p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_globe, "自定义主页",
                "启动与点主页按钮时打开此网址",
                home.isEmpty() ? "未设置" : home,
                home.isEmpty() ? null : BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showCustomHomePanel();
                }));
        if (!home.isEmpty()) {
            p.body.addView(BrowserUi.divider(this));
            p.body.addView(BrowserUi.rowIcon(this, R.drawable.lb_ic_restore_page,
                    "恢复内置主页", "清除自定义主页地址", "恢复",
                    BrowserUi.secondary(this), v -> {
                        store.setHomeUrl("");
                        toast("已恢复内置主页");
                        p.dismiss();
                        showMenu();
                    }));
        }
        p.addBackAction(this);
        p.show();
    }

    private void showDockPositionPanel() {
        String mode = store.barMode();
        BrowserUi.Panel p = BrowserUi.panel(this, "悬浮胶囊位置");
        p.body.addView(BrowserUi.text(this, "三种布局：顶栏/底栏都压在网页上（网页满屏），或独立占位（网页让出胶囊高度，空白处显示网页背景色）。", 13, BrowserUi.secondary(this), false));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "1. 压在网页上" + (mode.equals(BrowserStore.BAR_FLOAT_BOTH) ? "（当前）" : ""),
                "网页满屏显示，顶栏和底栏都覆盖在网页内容上（默认）",
                v -> { applyBarMode(BrowserStore.BAR_FLOAT_BOTH, p); }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "2. 全部胶囊独立" + (mode.equals(BrowserStore.BAR_PLACE_BOTH) ? "（当前）" : ""),
                "顶栏和底栏各自占位，网页中间显示",
                v -> { applyBarMode(BrowserStore.BAR_PLACE_BOTH, p); }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "3. 仅顶栏独立" + (mode.equals(BrowserStore.BAR_PLACE_TOP) ? "（当前）" : ""),
                "顶栏占位，底栏仍压在网页上（视频沉浸式推荐）",
                v -> { applyBarMode(BrowserStore.BAR_PLACE_TOP, p); }));
        p.addBackAction(this);
        p.show();
    }

    private void applyBarMode(String mode, BrowserUi.Panel p) {
        store.setBarMode(mode);
        applyBarSettings();
        p.dismiss();
        showAppearancePanel();
    }

    /** 自定义主页输入面板。 */
    private void showCustomHomePanel() {
        BrowserUi.Panel p = BrowserUi.panel(this, "自定义主页");
        final EditText url = davField("输入网址，留空恢复内置主页", store.homeUrl(), false);
        p.body.addView(url);
        p.body.addView(BrowserUi.sectionLabel(this,
                "保存后启动浏览器和点主页按钮都会打开这个地址；清空则恢复内置主页"));
        p.addAction("保存", BrowserUi.blue(this), v -> {
            store.setHomeUrl(url.getText().toString().trim());
            toast(store.homeUrl().isEmpty() ? "已恢复内置主页" : "自定义主页已保存");
            p.dismiss();
            showMenu();
        });
        p.addBackAction(this);
        p.show();
    }

    /** 主题皮肤：液态背景 5 套配色，选中立即生效。 */
    private void showSkinPanel() {
        final int cur = LiquidThemes.get(this);
        BrowserUi.Panel p = BrowserUi.listPanel(this, "主题皮肤");
        p.body.addView(BrowserUi.text(this,
                "液态背景配色，深浅色自动切换对应色团", 12.5f,
                BrowserUi.secondary(this), false));
        p.body.addView(BrowserUi.divider(this));
        for (int i = 0; i < LiquidThemes.COUNT; i++) {
            final int idx = i;
            p.body.addView(BrowserUi.rowAction(this, LiquidThemes.NAMES[i],
                    "第 " + (i + 1) + " 套液态配色",
                    cur == i ? "使用中" : "使用",
                    cur == i ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                        LiquidThemes.set(this, idx);
                        applySkinTheme();
                        p.dismiss();
                        showSkinPanel();
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    /** 切换皮肤后立即刷新液态背景（不重建页面）。 */
    private void applySkinTheme() {
        View liquid = findViewById(R.id.lbLiquid);
        if (liquid instanceof LiquidBackgroundView) {
            ((LiquidBackgroundView) liquid).reloadColors(this);
        }
    }

    private void showAppearancePanel() {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "外观与胶囊");
        String mode = store.barMode();
        String modeDesc;
        String modeLabel;
        int modeColor;
        if (mode.equals(BrowserStore.BAR_PLACE_BOTH)) {
            modeDesc = "顶栏和底栏都独立占位"; modeLabel = "全部独立"; modeColor = BrowserUi.blue(this);
        } else if (mode.equals(BrowserStore.BAR_PLACE_TOP)) {
            modeDesc = "仅顶栏独立占位，底栏压在网页上"; modeLabel = "仅顶栏独立"; modeColor = BrowserUi.blue(this);
        } else {
            modeDesc = "顶栏和底栏都压在网页上（默认）"; modeLabel = "压在网页上"; modeColor = BrowserUi.blue(this);
        }
        p.body.addView(BrowserUi.rowAction(this, "主题皮肤",
                "液态背景配色：" + LiquidThemes.NAMES[LiquidThemes.get(this)],
                "选择", BrowserUi.blue(this), v ->
                        openChild(this::showAppearancePanel, this::showSkinPanel)));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "悬浮胶囊位置", modeDesc, modeLabel, modeColor, v -> {
            p.dismiss();
            showDockPositionPanel();
        }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "滑动自动隐藏",
                "下滑网页收起胶囊，上滑恢复（悬浮模式）", store.autoHide() ? "已开启" : "已关闭",
                store.autoHide() ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                    boolean on = !store.autoHide();
                    store.setAutoHide(on);
                    if (on) {
                        store.setSwipeShowIdleHide(false); // 与「滑动显示停手隐藏」互斥
                    }
                    autoHidden = false;
                    swipeIdleHidden = false;
                    applyBarSettings();
                    p.dismiss();
                    showAppearancePanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "滑动显示停手隐藏",
                "滑动时显示顶栏和底栏，停手后自动隐藏（悬浮模式）",
                store.swipeShowIdleHide() ? "已开启" : "已关闭",
                store.swipeShowIdleHide() ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                    boolean on = !store.swipeShowIdleHide();
                    store.setSwipeShowIdleHide(on);
                    if (on) {
                        store.setAutoHide(false); // 与「滑动自动隐藏」互斥
                    }
                    autoHidden = false;
                    applyBarSettings(); // 内部按新模式重置 swipeIdleHidden（开→初始隐藏）
                    p.dismiss();
                    showAppearancePanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "深浅色模式",
                "跟随系统 / 浅色 / 深色",
                themeLabel(store.themeMode()),
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showThemePanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "网页字体大小",
                "调整网页内文字缩放，界面大小不变",
                store.fontSize() + "%",
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showFontPanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "顶栏按钮数量",
                "0/2/4/6 个，左右两侧各一半",
                (store.topPerSide() * 2) + " 个",
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showTopCountPanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "底栏按钮数量",
                "最多 8 个，按钮会自动缩小以放下",
                store.dockCount() + " 个",
                BrowserUi.blue(this), v -> {
                    p.dismiss();
                    showDockCountPanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "地址栏显示",
                "在网址和网页名称之间切换",
                BrowserStore.ADDRESS_TITLE.equals(store.addressMode()) ? "网页名称" : "网址",
                BrowserUi.blue(this), v -> {
                    boolean toTitle = !BrowserStore.ADDRESS_TITLE.equals(store.addressMode());
                    store.setAddressMode(toTitle
                            ? BrowserStore.ADDRESS_TITLE : BrowserStore.ADDRESS_URL);
                    address.clearFocus();
                    updateAddress(currentUrl);
                    p.dismiss();
                    showAppearancePanel();
                }));
        p.body.addView(BrowserUi.divider(this));

        LinearLayout sliderBox = new LinearLayout(this);
        sliderBox.setOrientation(LinearLayout.VERTICAL);
        int pad = BrowserUi.dp(this, 12);
        sliderBox.setPadding(pad, BrowserUi.dp(this, 8), pad, 0);
        // 透明度 0% 即完全不透明，数值越大越透明
        final TextView label = BrowserUi.text(this, "胶囊透明度  " + (100 - store.barAlpha()) + "%",
                14, BrowserUi.primary(this), false);
        sliderBox.addView(label);
        SeekBar seek = new SeekBar(this);
        seek.setMax(65);
        seek.setProgress(100 - store.barAlpha());
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                label.setText("胶囊透明度  " + progress + "%");
                store.setBarAlpha(100 - progress);
                applyBarSettings();
                p.setBackgroundAlpha(Math.round(255 * (100 - progress) / 100f));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        sliderBox.addView(seek);
        p.body.addView(sliderBox);

        p.body.addView(BrowserUi.sectionLabel(this,
                "顶栏只保留网页地址栏，前进/后退/刷新可长按底栏按钮添加；"
                        + "也可从屏幕左缘右滑返回、右缘左滑前进。"
                        + "顶栏和底栏都隐藏后，点屏幕底部小横条或按返回键恢复"));
        p.addBackAction(this);
        p.show();
    }

    // ---------------- 油猴脚本 ----------------

    private void importScriptFile(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                toast("无法读取文件");
                return;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            String name = uri.getLastPathSegment();
            if (name == null || name.isEmpty()) {
                name = "未命名脚本";
            }
            String lower = name.toLowerCase(Locale.US);
            if (lower.endsWith(".user.js")) {
                name = name.substring(0, name.length() - 8);
            } else if (lower.endsWith(".js")) {
                name = name.substring(0, name.length() - 3);
            }
            UserScripts.Script s = UserScripts.parse(bos.toString("UTF-8"), name);
            store.addScript(s);
            toast("已导入：" + s.name);
            showScriptsPanel();
        } catch (Exception e) {
            toast("导入失败，请选择 .user.js / .js 文件");
        }
    }

    private void showScriptsPanel() {
        List<UserScripts.Script> list = store.scripts();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "扩展与油猴脚本");
        p.body.addView(BrowserUi.row(this, "导入脚本文件",
                "支持油猴 .user.js 或普通 .js", v -> {
                    p.dismiss();
                    try {
                        scriptPicker.launch(new String[]{"*/*"});
                    } catch (Exception e) {
                        toast("无法打开文件选择器");
                    }
                }));
        p.body.addView(BrowserUi.divider(this));
        if (list.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "还没有脚本",
                    "导入后按 @match 规则在对应网页自动运行", null));
        }
        for (final UserScripts.Script s : list) {
            p.body.addView(BrowserUi.rowAction(this, s.name, s.matchSummary(),
                    s.enabled ? "已启用" : "已停用",
                    s.enabled ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                        p.dismiss();
                        showScriptOptions(s.id);
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.body.addView(BrowserUi.sectionLabel(this,
                "Android WebView 不支持 Chrome 扩展，这里运行的是油猴脚本"
                        + "（GM_addStyle / GM_setValue / GM_xmlhttpRequest 等常用接口）"));
        p.addAction("油猴下载", BrowserUi.blue(this), v -> {
            p.dismiss();
            // 直达 Tampermonkey 官方脚本页
            loadUrl("https://www.tampermonkey.net/scripts.php");
        });
        p.addAction("脚本猫", BrowserUi.blue(this), v -> {
            p.dismiss();
            // 国内访问较快的脚本站（脚本猫）
            loadUrl("https://scriptcat.org/zh-CN/scripts");
        });
        p.addAction("GreasyFork", BrowserUi.blue(this), v -> {
            p.dismiss();
            loadUrl("https://greasyfork.org/zh-CN");
        });
        p.addAction("油猴中文网", BrowserUi.blue(this), v -> {
            p.dismiss();
            // 国内油猴中文社区
            loadUrl("https://bbs.tampermonkey.net.cn/");
        });
        p.addAction("OpenUserJS", BrowserUi.blue(this), v -> {
            p.dismiss();
            loadUrl("https://openuserjs.org/");
        });
        p.addAction("Userscript.Zone", BrowserUi.blue(this), v -> {
            p.dismiss();
            loadUrl("https://www.userscript.zone/");
        });
        p.addBackAction(this);
        p.show();
    }

    private void showScriptOptions(String id) {
        UserScripts.Script target = null;
        for (UserScripts.Script s : store.scripts()) {
            if (s.id.equals(id)) {
                target = s;
                break;
            }
        }
        if (target == null) {
            return;
        }
        final UserScripts.Script s = target;
        BrowserUi.Panel p = BrowserUi.panel(this, s.name);
        p.body.addView(BrowserUi.text(this, s.matchSummary(), 12.5f,
                BrowserUi.secondary(this), false));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.rowAction(this, "启用脚本",
                "关闭后不再向网页注入此脚本", s.enabled ? "启用中" : "已停用",
                s.enabled ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                    boolean now = !s.enabled;
                    store.setScriptEnabled(s.id, now);
                    p.dismiss();
                    if (!isHome()) {
                        web.reload();
                    }
                    toast(now ? "已启用，刷新后生效" : "已停用，刷新后生效");
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "删除脚本", "从本地移除该脚本", v -> {
            store.removeScript(s.id);
            p.dismiss();
            toast("脚本已删除");
            showScriptsPanel();
        }));
        p.addBackAction(this);
        p.show();
    }

    // ---------------- WebDAV 同步 ----------------

    private void showWebDavPanel() {
        BrowserUi.Panel p = BrowserUi.panel(this, "WebDAV 同步");
        final EditText url = davField("服务器目录，如 https://dav.example.com/xbrowser",
                store.davUrl(), false);
        final EditText user = davField("用户名（可留空）", store.davUser(), false);
        final EditText pass = davField("密码（可留空）", store.davPass(), true);
        p.body.addView(BrowserUi.rowAction(this, "自动同步",
                "启动时合并云端，书签/历史变化后自动上传",
                store.davAuto() ? "已开启" : "已关闭",
                store.davAuto() ? BrowserUi.blue(this) : BrowserUi.secondary(this), v -> {
                    saveDavConfig(url, user, pass);
                    store.setDavAuto(!store.davAuto());
                    p.dismiss();
                    showWebDavPanel();
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(url);
        p.body.addView(user);
        p.body.addView(pass);
        p.body.addView(BrowserUi.sectionLabel(this,
                "备份包含书签、历史、主页与油猴脚本，文件放在地址下的 OKBrowser 子目录；"
                        + "坚果云直接填 https://dav.jianguoyun.com/dav/ 即可"));
        p.addAction("上传", BrowserUi.blue(this), v -> {
            saveDavConfig(url, user, pass);
            p.dismiss();
            davUpload();
        });
        p.addAction("恢复", BrowserUi.secondary(this), v -> {
            saveDavConfig(url, user, pass);
            p.dismiss();
            davDownload();
        });
        p.addBackAction(this);
        p.show();
    }

    private EditText davField(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSingleLine(true);
        e.setTextSize(13.5f);
        e.setTextColor(BrowserUi.primary(this));
        e.setHintTextColor(BrowserUi.secondary(this));
        e.setBackground(BrowserUi.fieldBackground(this));
        int px = BrowserUi.dp(this, 14);
        e.setPadding(px, BrowserUi.dp(this, 8), px, BrowserUi.dp(this, 8));
        e.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BrowserUi.dp(this, 8);
        e.setLayoutParams(lp);
        return e;
    }

    private void saveDavConfig(EditText url, EditText user, EditText pass) {
        store.setDavUrl(url.getText().toString().trim());
        store.setDavUser(user.getText().toString().trim());
        store.setDavPass(pass.getText().toString());
    }

    private void davUpload() {
        davUpload(false);
    }

    /** silent 用于自动同步：成功不提示，失败仍提示。 */
    private void davUpload(final boolean silent) {
        final String base = store.davUrl();
        if (base.isEmpty()) {
            if (!silent) {
                toast("请先填写 WebDAV 地址");
            }
            return;
        }
        final String user = store.davUser();
        final String pass = store.davPass();
        final String json = store.exportJson();
        if (!silent) {
            toast("正在上传到 WebDAV…");
        }
        new Thread(() -> {
            String err = null;
            try {
                WebDavSync.upload(base, user, pass, json);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String msg = err;
            main.post(() -> {
                if (msg != null) {
                    toast("上传失败：" + msg);
                } else if (!silent) {
                    toast("已上传到 WebDAV");
                }
            });
        }).start();
    }

    private void davDownload() {
        davDownload(false);
    }

    /** silent 用于启动自动同步：过程与失败都不打扰。 */
    private void davDownload(final boolean silent) {
        final String base = store.davUrl();
        if (base.isEmpty()) {
            if (!silent) {
                toast("请先填写 WebDAV 地址");
            }
            return;
        }
        final String user = store.davUser();
        final String pass = store.davPass();
        if (!silent) {
            toast("正在从 WebDAV 恢复…");
        }
        new Thread(() -> {
            String err = null;
            String content = null;
            try {
                content = WebDavSync.download(base, user, pass);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final boolean isEmpty = content == null;
            if (err == null && content != null && content.trim().startsWith("{")) {
                store.importJson(content);
            }
            final String msg = err;
            main.post(() -> {
                if (msg != null) {
                    if (!silent) {
                        toast("恢复失败：" + msg);
                    }
                } else if (isEmpty) {
                    if (!silent) {
                        toast("云端还没有备份");
                    }
                } else if (!silent) {
                    toast("已恢复并合并云端数据");
                }
            });
        }).start();
    }

    /** 书签/历史变化后延迟自动上传，避免频繁请求。 */
    private void scheduleAutoUpload() {
        if (!store.davAuto() || store.davUrl().isEmpty()) {
            return;
        }
        main.removeCallbacks(autoUploadTask);
        main.postDelayed(autoUploadTask, 4000);
    }

    // ---------------- 画中画 / 小窗 ----------------

    /** 全屏时贴在右边缘的播放入口：横竖屏、下载、小窗三个按钮直接展示，不做收纳。 */
    private View buildVideoActions() {
        LinearLayout tray = new LinearLayout(this);
        tray.setOrientation(LinearLayout.VERTICAL);
        tray.setGravity(Gravity.CENTER);
        tray.addView(videoActionButton(R.drawable.lb_ic_rotate, "横竖屏切换",
                v -> toggleVideoOrientation()));
        tray.addView(videoActionButton(R.drawable.lb_ic_download, "下载当前视频",
                v -> downloadCurrentVideo()));
        tray.addView(videoActionButton(R.drawable.lb_ic_pip, "小窗播放",
                v -> enterPipMode()));
        return tray;
    }

    private ImageButton videoActionButton(int icon, String desc, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setBackgroundResource(R.drawable.lb_bg_video_tool);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = BrowserUi.dp(this, 9);
        b.setPadding(pad, pad, pad, pad);
        b.setAlpha(0.72f);
        b.setContentDescription(desc);
        b.setOnClickListener(click);
        int size = BrowserUi.dp(this, 40);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.topMargin = BrowserUi.dp(this, 6);
        b.setLayoutParams(lp);
        return b;
    }

    private FrameLayout.LayoutParams buildVideoActionsParams() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        lp.rightMargin = BrowserUi.dp(this, 8);
        return lp;
    }

    /** 下载当前播放的视频：优先用已解密的 HLS，其次按探测到的媒体类型下载。 */
    private void downloadCurrentVideo() {
        List<MediaSniffer.Item> items = sniffer == null ? null : sniffer.items();
        if (items == null || items.isEmpty()) {
            toast("暂未探测到视频，请先播放一会儿再试");
            return;
        }
        MediaSniffer.Item picked = null;
        for (MediaSniffer.Item it : items) {
            if (!it.downloadable()) {
                continue;
            }
            if (picked == null || "hls".equals(it.kind)) {
                picked = it;
            }
            if ("hls".equals(it.kind)) {
                break;
            }
        }
        if (picked == null) {
            toast("当前视频是分片流，暂不支持直接下载");
            return;
        }
        if (picked.playlist != null) {
            confirmHlsText(picked);
        } else if ("hls".equals(picked.kind)) {
            confirmHls(picked);
        } else {
            handleDownload(picked.url, null, -1, picked.name());
        }
    }

    /** 横竖屏切换：只调整视频全屏期间的方向，退出全屏时恢复浏览器原方向。 */
    private void toggleVideoOrientation() {
        if (orientationBeforeVideo == Integer.MIN_VALUE) {
            orientationBeforeVideo = getRequestedOrientation();
        }
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
    }

    private void enterPipMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            toast("系统版本过低，不支持画中画");
            return;
        }
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            toast("当前设备不支持画中画");
            return;
        }
        if (web == null) {
            enterPipWithRatio(0, 0);
            return;
        }
        // 先取视频真实分辨率，按视频比例进入小窗（竖屏视频也能铺满）
        web.evaluateJavascript(WebJs.VIDEO_RATIO, value -> {
            int w = 0;
            int h = 0;
            if (value != null) {
                String s = value.replace("\"", "").replace("'", "").trim();
                int x = s.indexOf('x');
                if (x > 0) {
                    try {
                        w = Integer.parseInt(s.substring(0, x));
                        h = Integer.parseInt(s.substring(x + 1));
                    } catch (Exception ignored) {
                    }
                }
            }
            enterPipWithRatio(w, h);
        });
    }

    private void enterPipWithRatio(int w, int h) {
        try {
            PictureInPictureParams.Builder b = new PictureInPictureParams.Builder();
            Rational ratio = pipRatio(w, h);
            if (ratio != null) {
                b.setAspectRatio(ratio);
            }
            enterPictureInPictureMode(b.build());
        } catch (Exception e) {
            toast("进入画中画失败");
        }
    }

    /** 按视频宽高算画中画比例，限制在系统允许的 1:2.39 ~ 2.39:1 之间。 */
    private static Rational pipRatio(int w, int h) {
        if (w <= 0 || h <= 0) {
            return null;
        }
        double r = (double) w / h;
        if (r > 2.39) {
            return new Rational(239, 100);
        }
        if (r < 1 / 2.39) {
            return new Rational(100, 239);
        }
        int a = w;
        int b = h;
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return new Rational(w / a, h / a);
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration config) {
        super.onPictureInPictureModeChanged(inPip, config);
        if (inPip) {
            if (topBar != null) {
                topBar.setVisibility(View.GONE);
            }
            if (dockHost != null) {
                dockHost.setVisibility(View.GONE);
            }
            if (handle != null) {
                handle.setVisibility(View.GONE);
            }
        } else {
            applyBarSettings();
        }
    }

    // ---------------- 无痕模式 ----------------

    private void setIncognito(boolean on) {
        incognito = on;
        store.setIncognito(on);
        applyDockIcons();
        if (web != null) {
            WebSettings s = web.getSettings();
            s.setCacheMode(on ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
            if (on) {
                clearPageCache();
                clearPrivateData();
                web.clearHistory();
                web.clearFormData();
            }
        }
    }

    /** 清理 Cookie、缓存与站点存储。 */
    private void clearPrivateData() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Exception ignored) {
        }
        try {
            android.webkit.WebStorage.getInstance().deleteAllData();
        } catch (Exception ignored) {
        }
        if (web != null) {
            web.clearCache(true);
        }
    }

    // ---------------- 深浅色模式 ----------------

    private void applyThemeMode() {
        String mode = new BrowserStore(getApplicationContext()).themeMode();
        int night;
        if (BrowserStore.THEME_LIGHT.equals(mode)) {
            night = AppCompatDelegate.MODE_NIGHT_NO;
        } else if (BrowserStore.THEME_DARK.equals(mode)) {
            night = AppCompatDelegate.MODE_NIGHT_YES;
        } else {
            night = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        AppCompatDelegate.setDefaultNightMode(night);
    }

    private String themeLabel(String mode) {
        if (BrowserStore.THEME_LIGHT.equals(mode)) {
            return "浅色";
        }
        if (BrowserStore.THEME_DARK.equals(mode)) {
            return "深色";
        }
        return "跟随系统";
    }

    /** 系统切换深浅色时立即跟随：只刷新界面配色，不重建页面，避免网页刷新。 */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (fullscreenShowing) {
            // 旋转后系统栏可能重新出现，保持隐藏并让全屏画面继续铺满整屏
            WindowInsetsControllerCompat controller =
                    WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            controller.hide(WindowInsetsCompat.Type.systemBars());
            fillScreenInsets();
        }
        boolean night = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (night == lastNightMode) {
            return;
        }
        lastNightMode = night;
        if (store != null && BrowserStore.THEME_SYSTEM.equals(store.themeMode())) {
            applyNightTheme(night);
        }
    }

    /** 不重建 Activity，直接按当前深浅色资源刷新自绘界面。 */
    private void applyNightTheme(boolean night) {
        // 用指定深浅色的 Context 取 drawable，避免拿到切换前的缓存配色
        Configuration cfg = new Configuration(getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        Context themed = createConfigurationContext(cfg);
        BrowserUi.setThemeContext(themed);
        View liquid = findViewById(R.id.lbLiquid);
        if (liquid instanceof LiquidBackgroundView) {
            ((LiquidBackgroundView) liquid).reloadColors(themed);
        }
        if (address != null) {
            address.setTextColor(BrowserUi.primary(themed));
            address.setHintTextColor(BrowserUi.secondary(themed));
            address.setBackground(themed.getDrawable(R.drawable.lb_bg_field));
        }
        for (int id : TOP_IDS) {
            View v = findViewById(id);
            if (v != null) {
                v.setBackground(themed.getDrawable(R.drawable.lb_bg_circle_ripple));
            }
        }
        if (progress != null) {
            progress.setProgressTintList(ColorStateList.valueOf(
                    themed.getResources().getColor(R.color.lb_blue)));
        }
        if (dock != null) {
            dock.setBackground(themed.getDrawable(R.drawable.lb_bg_dock));
        }
        applyDockIcons();
        applyBarSettings();
        if (handle instanceof ViewGroup && ((ViewGroup) handle).getChildCount() > 0) {
            ((ViewGroup) handle).getChildAt(0)
                    .setBackground(themed.getDrawable(R.drawable.lb_bg_handle));
        }
        if (web != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                web.getSettings().setForceDark(nightMode()
                        ? WebSettings.FORCE_DARK_ON : WebSettings.FORCE_DARK_OFF);
            }
            syncStatusBarTone(web);
        } else {
            resetStatusBar();
        }
    }

    private void showFontPanel() {
        BrowserUi.Panel p = BrowserUi.panel(this, "网页字体大小");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = BrowserUi.dp(this, 12);
        box.setPadding(pad, BrowserUi.dp(this, 8), pad, 0);
        final TextView label = BrowserUi.text(this, "字体缩放  " + store.fontSize() + "%",
                14, BrowserUi.primary(this), false);
        box.addView(label);
        SeekBar seek = new SeekBar(this);
        seek.setMax(150);
        seek.setProgress(store.fontSize() - 50);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int percent = progress + 50;
                label.setText("字体缩放  " + percent + "%");
                store.setFontSize(percent);
                applyFontScale();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        box.addView(seek);
        p.body.addView(box);
        p.body.addView(BrowserUi.sectionLabel(this,
                "只影响网页里的文字大小，界面胶囊大小不变"));
        p.addAction("恢复默认", BrowserUi.secondary(this), v -> {
            store.setFontSize(100);
            applyFontScale();
            p.dismiss();
            toast("字体大小已恢复 100%");
        });
        p.addBackAction(this);
        p.show();
    }

    private void applyFontScale() {
        if (web != null) {
            web.getSettings().setTextZoom(store.fontSize());
        }
    }

    private void showTopCountPanel() {
        final int current = store.topPerSide();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "顶栏按钮数量");
        for (int n = 0; n <= 3; n++) {
            final int perSide = n;
            int total = n * 2;
            p.body.addView(BrowserUi.rowAction(this,
                    n == 0 ? "不显示" : total + " 个（每边 " + n + " 个）",
                    n == 0 ? "顶栏只保留网页框" : "长按顶栏按钮可更换功能",
                    n == current ? "使用中" : "设为",
                    n == current ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setTopPerSide(perSide);
                        applyDockIcons();
                        p.dismiss();
                        toast(perSide == 0 ? "已隐藏顶栏按钮"
                                : "顶栏已改为每边 " + perSide + " 个按钮");
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    private void showDockCountPanel() {
        final int current = store.dockCount();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "底栏按钮数量");
        for (int n = 3; n <= 8; n++) {
            final int count = n;
            p.body.addView(BrowserUi.rowAction(this, n + " 个按钮",
                    n > 5 ? "按钮会自动缩小以放进屏幕" : "标准尺寸",
                    n == current ? "使用中" : "设为",
                    n == current ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setDockCount(count);
                        applyDockIcons();
                        p.dismiss();
                        toast("底栏已改为 " + count + " 个按钮");
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    private void showThemePanel() {
        final String current = store.themeMode();
        BrowserUi.Panel p = BrowserUi.panel(this, "深浅色模式");
        String[] modes = {BrowserStore.THEME_SYSTEM, BrowserStore.THEME_LIGHT,
                BrowserStore.THEME_DARK};
        for (final String mode : modes) {
            p.body.addView(BrowserUi.rowAction(this, themeLabel(mode),
                    BrowserStore.THEME_SYSTEM.equals(mode) ? "随系统深色开关自动切换" : "始终使用该配色",
                    mode.equals(current) ? "使用中" : "切换",
                    mode.equals(current) ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setThemeMode(mode);
                        p.dismiss();
                        toast("已切换为" + themeLabel(mode));
                        applyThemeMode();
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    private void sharePage() {
        if (isHome()) {
            toast("请先打开网页");
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, currentTitle);
        send.putExtra(Intent.EXTRA_TEXT, (currentTitle == null || currentTitle.isEmpty()
                ? "" : currentTitle + "\n") + currentUrl);
        try {
            startActivity(Intent.createChooser(send, "分享网页"));
        } catch (Exception e) {
            toast("没有可分享的应用");
        }
    }

    /** 保存网页：用 WebView 存档把当前页面离线保存为单个 MHTML 文件。 */
    private void saveWebArchive() {
        if (web == null || isHome()) {
            toast("请先打开网页");
            return;
        }
        Downloader.savePageArchive(this, web, currentUrl, currentTitle);
    }

    // ---------------- 保存网页记录 ----------------

    private String savedPagesHint() {
        int n = SavedPages.list(this).size();
        return n == 0 ? "暂无快照" : n + " 个离线快照";
    }

    private String savedAgo(long time) {
        if (time <= 0) {
            return "时间未知";
        }
        long diff = System.currentTimeMillis() - time;
        if (diff < 60_000L) {
            return "刚刚";
        }
        if (diff < 3_600_000L) {
            return (diff / 60_000L) + " 分钟前";
        }
        if (diff < 86_400_000L) {
            return (diff / 3_600_000L) + " 小时前";
        }
        return new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date(time));
    }

    private String archiveSizeText(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.CHINA, "%.0f KB", bytes / 1024f);
        }
        return String.format(Locale.CHINA, "%.1f MB", bytes / 1048576f);
    }

    /** 保存网页记录：列出所有离线快照。 */
    private void showSavedPagesPanel() {
        List<SavedPages.Entry> list = SavedPages.list(this);
        BrowserUi.Panel p = BrowserUi.listPanel(this, "保存网页记录");
        if (list.isEmpty()) {
            p.body.addView(BrowserUi.sectionLabel(this,
                    "还没有快照。打开网页后，菜单 → 下载 → 保存网页 即可离线存一份。"));
        } else {
            p.body.addView(BrowserUi.sectionLabel(this,
                    "共 " + list.size() + " 个快照，点开可打开 / 复制 / 分享 / 编辑 / 另存"));
            for (final SavedPages.Entry e : list) {
                p.body.addView(BrowserUi.row(this, e.title,
                        savedAgo(e.time) + " · " + archiveSizeText(e.file.length()), v -> {
                            p.dismiss();
                            showSavedPageActions(e);
                        }));
                p.body.addView(BrowserUi.divider(this));
            }
        }
        p.addBackAction(this);
        p.show();
    }

    /** 单个快照的操作面板。 */
    private void showSavedPageActions(final SavedPages.Entry e) {
        BrowserUi.Panel p = BrowserUi.listPanel(this, "网页快照");
        p.body.addView(BrowserUi.sectionLabel(this, e.title));
        p.body.addView(BrowserUi.row(this, "打开快照",
                e.url.isEmpty() ? "离线存档" : e.url, v -> {
                    p.dismiss();
                    openSavedPage(e);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "复制链接",
                "把原网页网址复制到剪贴板", v -> {
                    p.dismiss();
                    if (e.url.isEmpty()) {
                        toast("这条快照没有记录网址");
                        return;
                    }
                    copyLink(e.url);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "分享", "把 .mht 文件发给其它应用", v -> {
            p.dismiss();
            shareSavedPage(e);
        }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "编辑标题", "只改记录里的显示名称", v -> {
            p.dismiss();
            renameSavedPage(e);
        }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "另存到下载",
                "复制一份到 Download/" + Downloader.downloadDirName(), v -> {
                    p.dismiss();
                    Downloader.exportSavedPage(this, e.file, safeArchiveName(e.title));
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "删除", "同时删除快照文件", v -> {
            p.dismiss();
            SavedPages.remove(this, e.id);
            toast("已删除该快照");
            showSavedPagesPanel();
        }));
        p.addAction("返回", BrowserUi.secondary(this), v -> {
            p.dismiss();
            showSavedPagesPanel();
        });
        p.show();
    }

    private String safeArchiveName(String title) {
        String base = title == null ? "" : title.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length() && sb.length() < 60; i++) {
            char ch = base.charAt(i);
            if ("\\/:*?\"<>|".indexOf(ch) >= 0 || ch == '\n' || ch == '\r') {
                continue;
            }
            sb.append(ch);
        }
        String name = sb.toString().trim();
        if (name.isEmpty()) {
            name = "网页_" + System.currentTimeMillis();
        }
        String lower = name.toLowerCase();
        for (String ext : new String[]{".shtml", ".html", ".htm", ".php", ".aspx", ".asp", ".jsp", ".mht"}) {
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

    private void openSavedPage(SavedPages.Entry e) {
        if (web == null) {
            return;
        }
        try {
            web.loadUrl("file://" + e.file.getAbsolutePath());
            toast("已打开快照：" + e.title);
        } catch (Exception ex) {
            toast("打开失败：" + ex.getMessage());
        }
    }

    private void shareSavedPage(SavedPages.Entry e) {
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", e.file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("multipart/related");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT, e.title);
            if (!e.url.isEmpty()) {
                send.putExtra(Intent.EXTRA_TEXT, e.url);
            }
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "分享快照"));
        } catch (Exception ex) {
            toast("分享失败：" + ex.getMessage());
        }
    }

    private void renameSavedPage(final SavedPages.Entry e) {
        BrowserUi.Panel p = BrowserUi.panel(this, "编辑标题");
        p.body.addView(BrowserUi.sectionLabel(this, "只改记录里的显示名称，快照内容不变"));
        final EditText input = davField("快照标题", e.title, false);
        p.body.addView(input);
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("保存", BrowserUi.blue(this), v -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                toast("标题不能为空");
                return;
            }
            SavedPages.rename(this, e.id, name);
            p.dismiss();
            toast("标题已更新");
            showSavedPagesPanel();
        });
        p.show();
    }

    /** 网页触发下载：按设置交给内置下载或系统下载器，未设置时让用户选择。 */
    private void handleDownload(final String url, final String mime,
                                final long size, final String nameHint) {
        final String name = nameHint == null || nameHint.isEmpty()
                ? Downloader.suggestedName(url, currentTitle, mime) : nameHint;
        BrowserUi.Panel p = BrowserUi.panel(this, "要下载此文件吗？");
        p.body.addView(BrowserUi.row(this, name,
                "文件大小：" + (size > 0 ? sizeText(size) : "未知"), null));
        p.addAction("复制链接", BrowserUi.secondary(this), v -> {
            p.dismiss();
            copyLink(url);
        });
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("确定", BrowserUi.blue(this), v -> {
            p.dismiss();
            startDownload(url, name);
        });
        p.show();
    }

    /** 确认后按当前下载方式执行：内置或系统，二选一。 */
    private void startDownload(final String url, final String name) {
        if (BrowserStore.DOWNLOAD_SYSTEM.equals(store.downloadMode())) {
            Downloader.enqueueDirectNamed(this, url, currentUrl, name);
        } else {
            startInternalDownload(url, name);
        }
    }

    // ---------------- 内置下载进度界面 ----------------

    private DownloadJob activeJob;

    private boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    /** 内置下载：先弹液态进度弹窗，可最小化为可拖动的悬浮胶囊。 */
    private void startInternalDownload(final String url, final String name) {
        final DownloadJob job = new DownloadJob(name);
        activeJob = job;
        job.show();
        Downloader.downloadDirectNamed(this, url, currentUrl, name, new Downloader.Listener() {
            @Override
            public void onProgress(int pct, long done, long total) {
                if (alive()) {
                    job.progress(pct, done, total);
                }
            }

            @Override
            public void onDone(Downloader.Item item) {
                if (activeJob == job) {
                    activeJob = null;
                }
                if (alive()) {
                    job.done(item);
                }
            }

            @Override
            public void onFail(String msg) {
                if (activeJob == job) {
                    activeJob = null;
                }
                if (alive()) {
                    job.fail(msg);
                }
            }
        });
    }

    /** 单个内置下载的进度弹窗 / 悬浮胶囊 / 完成提示。 */
    private final class DownloadJob {
        final String name;
        BrowserUi.Panel panel;
        ProgressBar bar;
        TextView state;
        View capsule;
        TextView capsuleLabel;
        int lastPct = -1;
        long done;
        long total;

        DownloadJob(String name) {
            this.name = name;
        }

        /** 从胶囊回到进度弹窗：按当前进度重建弹窗。 */
        void openPanel() {
            removeCapsule();
            show();
        }

        void show() {
            if (panel != null) {
                panel.dismiss();
                panel = null;
            }
            BrowserUi.Panel p = BrowserUi.panel(BrowserActivity.this, "正在下载");
            p.body.addView(BrowserUi.row(BrowserActivity.this, name,
                    "保存到 Download/" + Downloader.downloadDirName(), null));
            bar = new ProgressBar(BrowserActivity.this, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(0);
            bar.setProgressTintList(ColorStateList.valueOf(BrowserUi.blue(BrowserActivity.this)));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(
                    Color.argb(40, 128, 128, 128)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, BrowserUi.dp(BrowserActivity.this, 6));
            blp.topMargin = BrowserUi.dp(BrowserActivity.this, 10);
            blp.leftMargin = BrowserUi.dp(BrowserActivity.this, 4);
            blp.rightMargin = BrowserUi.dp(BrowserActivity.this, 4);
            p.body.addView(bar, blp);
            state = BrowserUi.text(BrowserActivity.this, "准备中…", 12.5f,
                    BrowserUi.secondary(BrowserActivity.this), false);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = BrowserUi.dp(BrowserActivity.this, 6);
            slp.leftMargin = BrowserUi.dp(BrowserActivity.this, 4);
            p.body.addView(state, slp);

            p.addAction("最小化", BrowserUi.blue(BrowserActivity.this), v -> {
                p.dismiss();
                panel = null;
                showCapsule();
            });
            p.addAction("后台下载", BrowserUi.secondary(BrowserActivity.this), v -> {
                p.dismiss();
                panel = null;
                removeCapsule();
            });
            panel = p;
            p.show();
            // 从胶囊返回时直接显示当前进度
            progress(lastPct, done, total);
        }

        void progress(int pct, long done, long totalBytes) {
            this.done = done;
            if (totalBytes > 0) {
                total = totalBytes;
            }
            if (pct < 0) {
                if (bar != null) {
                    bar.setIndeterminate(true);
                    bar.setProgress(0);
                }
                if (state != null) {
                    state.setText(done > 0 ? "已下载 " + sizeText(done) : "准备中…");
                }
                if (capsuleLabel != null) {
                    capsuleLabel.setText(capsuleText(-1));
                }
                return;
            }
            lastPct = pct;
            if (bar != null) {
                bar.setIndeterminate(false);
                bar.setProgress(pct);
            }
            if (state != null) {
                String size = sizeText(done) + (total > 0 ? " / " + sizeText(total) : "");
                state.setText(pct + "%   " + size);
            }
            if (capsuleLabel != null) {
                capsuleLabel.setText(capsuleText(pct));
            }
        }

        String capsuleText(int pct) {
            String n = name.length() > 14 ? name.substring(0, 13) + "…" : name;
            return pct >= 0 ? n + "  " + pct + "%" : n + "  下载中";
        }

        /** 最小化后在网页上悬浮一个可拖动的进度胶囊。 */
        void showCapsule() {
            removeCapsule();
            ViewGroup content = findViewById(R.id.lbContent);
            if (content == null) {
                return;
            }
            LinearLayout box = new LinearLayout(BrowserActivity.this);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setBackground(BrowserUi.fieldBackground(BrowserActivity.this));
            int ph = BrowserUi.dp(BrowserActivity.this, 12);
            int pv = BrowserUi.dp(BrowserActivity.this, 7);
            box.setPadding(ph, pv, ph, pv);
            box.addView(BrowserUi.text(BrowserActivity.this, "↓", 14,
                    BrowserUi.blue(BrowserActivity.this), true));
            capsuleLabel = BrowserUi.text(BrowserActivity.this, capsuleText(lastPct), 12.5f,
                    BrowserUi.primary(BrowserActivity.this), false);
            capsuleLabel.setSingleLine(true);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.leftMargin = BrowserUi.dp(BrowserActivity.this, 6);
            box.addView(capsuleLabel, llp);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.topMargin = BrowserUi.dp(BrowserActivity.this, 130);
            lp.rightMargin = BrowserUi.dp(BrowserActivity.this, 12);
            content.addView(box, lp);
            capsule = box;
            attachCapsuleDrag(content, box);
            box.setOnClickListener(v -> openPanel());
            box.setAlpha(0f);
            box.animate().alpha(1f).setDuration(180).start();
        }

        /** 胶囊可拖动，限制在网页区域内；轻点回到下载进度弹窗。 */
        void attachCapsuleDrag(final ViewGroup content, final View box) {
            final int slop = ViewConfiguration.get(BrowserActivity.this).getScaledTouchSlop();
            box.setOnTouchListener(new View.OnTouchListener() {
                float downX;
                float downY;
                float startTx;
                float startTy;
                boolean moved;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = e.getRawX();
                            downY = e.getRawY();
                            startTx = v.getTranslationX();
                            startTy = v.getTranslationY();
                            moved = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downX;
                            float dy = e.getRawY() - downY;
                            if (!moved && Math.abs(dx) < slop && Math.abs(dy) < slop) {
                                return true;
                            }
                            moved = true;
                            float nx = startTx + dx;
                            float ny = startTy + dy;
                            int gap = BrowserUi.dp(BrowserActivity.this, 4);
                            int maxLeft = Math.max(0, content.getWidth() - v.getWidth() - gap);
                            int maxTop = Math.max(0, content.getHeight() - v.getHeight() - gap);
                            float left = v.getLeft() + nx;
                            float top = v.getTop() + ny;
                            if (left < 0) {
                                nx -= left;
                            } else if (left > maxLeft) {
                                nx -= (left - maxLeft);
                            }
                            if (top < 0) {
                                ny -= top;
                            } else if (top > maxTop) {
                                ny -= (top - maxTop);
                            }
                            v.setTranslationX(nx);
                            v.setTranslationY(ny);
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (!moved) {
                                v.performClick();
                            }
                            return true;
                        default:
                            return false;
                    }
                }
            });
        }

        void removeCapsule() {
            if (capsule == null) {
                return;
            }
            final View v = capsule;
            capsule = null;
            capsuleLabel = null;
            ViewParent parent = v.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(v);
            }
        }

        void done(Downloader.Item item) {
            if (panel != null) {
                panel.dismiss();
                panel = null;
            }
            removeCapsule();
            if (!alive()) {
                return;
            }
            BrowserUi.Panel p = BrowserUi.panel(BrowserActivity.this, "下载完成");
            p.body.addView(BrowserUi.row(BrowserActivity.this, name,
                    "已保存到 Download/" + Downloader.downloadDirName()
                            + " · " + sizeText(item.size), null));
            p.addAction("关闭", BrowserUi.secondary(BrowserActivity.this), v -> p.dismiss());
            p.addAction("查看", BrowserUi.secondary(BrowserActivity.this), v -> {
                p.dismiss();
                showDownloadPage();
            });
            p.addAction("打开", BrowserUi.blue(BrowserActivity.this), v -> {
                p.dismiss();
                openDownloadItem(item);
            });
            p.show();
        }

        void fail(String msg) {
            if (panel != null) {
                panel.dismiss();
                panel = null;
            }
            removeCapsule();
            if (alive()) {
                toast("下载失败：" + msg);
            }
        }

        /** 任务被删除时收起进度弹窗与胶囊。 */
        void cancelUi() {
            if (panel != null) {
                panel.dismiss();
                panel = null;
            }
            removeCapsule();
        }
    }

    private void showDownloadModePanel() {
        final String current = store.downloadMode();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "下载方式");
        String[][] modes = {
                {BrowserStore.DOWNLOAD_INTERNAL, "内置下载",
                        "应用内下载，保存到 Download/OKBrowser"},
                {BrowserStore.DOWNLOAD_SYSTEM, "系统下载",
                        "交给系统下载管理器，通知栏可查看"}
        };
        for (final String[] m : modes) {
            p.body.addView(BrowserUi.rowAction(this, m[1], m[2],
                    m[0].equals(current) ? "使用中" : "设为",
                    m[0].equals(current) ? BrowserUi.blue(this) : BrowserUi.secondary(this),
                    v -> {
                        store.setDownloadMode(m[0]);
                        p.dismiss();
                        toast("下载方式：" + m[1]);
                    }));
            p.body.addView(BrowserUi.divider(this));
        }
        p.addBackAction(this);
        p.show();
    }

    private String downloadModeLabel() {
        return BrowserStore.DOWNLOAD_SYSTEM.equals(store.downloadMode())
                ? "系统下载" : "内置下载";
    }

    private String downloadManagerHint() {
        return BrowserStore.DOWNLOAD_SYSTEM.equals(store.downloadMode())
                ? "系统下载列表" : "内置下载列表";
    }

    /** 下载管理入口跟随下载方式：系统→系统下载页，内置→内置下载页。 */
    private void openDownloadManager() {
        if (BrowserStore.DOWNLOAD_SYSTEM.equals(store.downloadMode())) {
            openDownloads();
        } else {
            showDownloadPage();
        }
    }

    // ---------------- 全屏下载页 ----------------

    private View downloadPage;
    private LinearLayout downloadListBox;
    private LinearLayout downloadChipRow;
    private EditText downloadSearch;
    private int downloadFilter;
    private static final String[] DOWNLOAD_FILTERS = {
            "全部", "安装包", "视频", "音频", "图片", "压缩包", "文档"
    };

    private void showDownloadPage() {
        closeDownloadPage();
        ViewGroup content = findViewById(R.id.lbContent);
        if (content == null) {
            return;
        }
        FrameLayout page = new FrameLayout(this);
        page.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BrowserUi.color(this, R.color.lb_bg_top),
                        BrowserUi.color(this, R.color.lb_bg_bottom)}));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = BrowserUi.dp(this, 14);
        // 浏览器是 edge-to-edge，全屏页要自己让出状态栏，否则返回键和标题会压在时间/电量上
        int topPad = BrowserUi.dp(this, 10)
                + (statusBarInset > 0 ? statusBarInset : BrowserUi.dp(this, 24));
        col.setPadding(pad, topPad, pad, BrowserUi.dp(this, 12));
        page.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton back = new ImageButton(this);
        back.setBackgroundResource(R.drawable.lb_bg_circle_ripple);
        back.setImageResource(R.drawable.lb_ic_back);
        back.setImageTintList(ColorStateList.valueOf(BrowserUi.icon(this)));
        int bs = BrowserUi.dp(this, 40);
        int bp = BrowserUi.dp(this, 9);
        back.setPadding(bp, bp, bp, bp);
        back.setOnClickListener(v -> closeDownloadPage());
        head.addView(back, new LinearLayout.LayoutParams(bs, bs));

        TextView title = BrowserUi.text(this, "下载", 20, BrowserUi.primary(this), true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = BrowserUi.dp(this, 8);
        head.addView(title, tlp);

        TextView sys = BrowserUi.text(this, "系统下载", 13, BrowserUi.blue(this), false);
        sys.setPadding(BrowserUi.dp(this, 10), BrowserUi.dp(this, 6),
                BrowserUi.dp(this, 10), BrowserUi.dp(this, 6));
        sys.setOnClickListener(v -> openDownloads());
        head.addView(sys);
        col.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        downloadSearch = new EditText(this);
        downloadSearch.setSingleLine(true);
        downloadSearch.setHint("搜索下载文件");
        downloadSearch.setTextSize(13.5f);
        downloadSearch.setTextColor(BrowserUi.primary(this));
        downloadSearch.setHintTextColor(BrowserUi.secondary(this));
        downloadSearch.setBackground(BrowserUi.fieldBackground(this));
        int sp = BrowserUi.dp(this, 14);
        downloadSearch.setPadding(sp, BrowserUi.dp(this, 8), sp, BrowserUi.dp(this, 8));
        downloadSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = BrowserUi.dp(this, 12);
        col.addView(downloadSearch, slp);
        downloadSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshDownloadList();
            }
        });

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        downloadChipRow = new LinearLayout(this);
        downloadChipRow.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(downloadChipRow);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = BrowserUi.dp(this, 10);
        col.addView(hsv, hlp);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        downloadListBox = new LinearLayout(this);
        downloadListBox.setOrientation(LinearLayout.VERTICAL);
        downloadListBox.setPadding(0, 0, 0, BrowserUi.dp(this, 24));
        scroll.addView(downloadListBox);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        downloadPage = page;
        applyInternalPageStatus();
        updateDownloadChips();
        refreshDownloadList();
    }

    private void closeDownloadPage() {
        if (downloadPage == null) {
            return;
        }
        ViewParent parent = downloadPage.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(downloadPage);
        }
        downloadPage = null;
        downloadListBox = null;
        downloadChipRow = null;
        downloadSearch = null;
        restorePageStatus();
    }

    private void updateDownloadChips() {
        if (downloadChipRow == null) {
            return;
        }
        downloadChipRow.removeAllViews();
        for (int i = 0; i < DOWNLOAD_FILTERS.length; i++) {
            final int index = i;
            boolean active = index == downloadFilter;
            TextView chip = BrowserUi.text(this, DOWNLOAD_FILTERS[i], 12.5f,
                    active ? BrowserUi.blue(this) : BrowserUi.primary(this), active);
            // 液态玻璃胶囊：半透明渐变 + 细描边，选中用蓝色淡底
            int top = active ? BrowserUi.color(this, R.color.lb_accent_soft)
                    : BrowserUi.color(this, R.color.lb_glass_top);
            int bottom = active ? BrowserUi.color(this, R.color.lb_accent_soft)
                    : BrowserUi.color(this, R.color.lb_glass_bottom);
            GradientDrawable bg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
            bg.setCornerRadius(BrowserUi.dp(this, 18));
            bg.setStroke(BrowserUi.dp(this, 1), active
                    ? BrowserUi.blue(this) : BrowserUi.color(this, R.color.lb_glass_stroke));
            chip.setBackground(bg);
            chip.setPadding(BrowserUi.dp(this, 14), BrowserUi.dp(this, 6),
                    BrowserUi.dp(this, 14), BrowserUi.dp(this, 6));
            chip.setOnClickListener(v -> {
                downloadFilter = index;
                updateDownloadChips();
                refreshDownloadList();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = BrowserUi.dp(this, 8);
            downloadChipRow.addView(chip, lp);
        }
    }

    private void refreshDownloadList() {
        if (downloadListBox == null) {
            return;
        }
        String q = downloadSearch == null ? ""
                : downloadSearch.getText().toString().trim().toLowerCase(Locale.US);
        downloadListBox.removeAllViews();
        String lastDay = "";
        int shown = 0;
        for (Downloader.Item it : mergedDownloads()) {
            if (!downloadMatches(it, downloadFilter)) {
                continue;
            }
            if (!q.isEmpty() && !it.name.toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            String day = new SimpleDateFormat("M月d日 EEEE", Locale.CHINA)
                    .format(new Date(it.time <= 0 ? System.currentTimeMillis() : it.time));
            if (!day.equals(lastDay)) {
                TextView h = BrowserUi.text(this, day, 12, BrowserUi.secondary(this), false);
                h.setPadding(BrowserUi.dp(this, 2), BrowserUi.dp(this, 12),
                        BrowserUi.dp(this, 2), BrowserUi.dp(this, 4));
                downloadListBox.addView(h);
                lastDay = day;
            }
            downloadListBox.addView(downloadFileRow(it));
            shown++;
        }
        if (shown == 0) {
            TextView empty = BrowserUi.text(this, "还没有下载文件", 13,
                    BrowserUi.secondary(this), false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, BrowserUi.dp(this, 60), 0, 0);
            downloadListBox.addView(empty);
        }
    }

    private List<Downloader.Item> mergedDownloads() {
        List<Downloader.Item> out = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (Downloader.Item it : Downloader.items()) {
            seen.add(it.name);
            out.add(it);
        }
        for (Downloader.Item it : Downloader.scanFiles(this)) {
            if (!seen.contains(it.name)) {
                seen.add(it.name);
                out.add(it);
            }
        }
        out.sort((a, b) -> Long.compare(b.time, a.time));
        return out;
    }

    private boolean downloadMatches(Downloader.Item it, int filter) {
        if (filter <= 0) {
            return true;
        }
        String n = it.name.toLowerCase(Locale.US);
        String[] list;
        switch (filter) {
            case 1:
                list = new String[]{".apk"};
                break;
            case 2:
                list = new String[]{".mp4", ".mkv", ".webm", ".ts", ".m4v", ".mov", ".flv"};
                break;
            case 3:
                list = new String[]{".mp3", ".aac", ".m4a", ".wav", ".flac"};
                break;
            case 4:
                list = new String[]{".jpg", ".jpeg", ".png", ".gif", ".webp"};
                break;
            case 5:
                list = new String[]{".zip", ".rar", ".7z", ".tar", ".gz"};
                break;
            default:
                list = new String[]{".pdf", ".doc", ".docx", ".xls", ".xlsx",
                        ".ppt", ".pptx", ".txt"};
                break;
        }
        for (String e : list) {
            if (n.endsWith(e)) {
                return true;
            }
        }
        return false;
    }

    private View downloadFileRow(final Downloader.Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(BrowserUi.dp(this, 2), BrowserUi.dp(this, 9),
                BrowserUi.dp(this, 2), BrowserUi.dp(this, 9));

        String ext = extensionOf(it.name);
        TextView icon = BrowserUi.text(this, ext.toUpperCase(Locale.US), 9.5f,
                Color.WHITE, true);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable ibg = new GradientDrawable();
        ibg.setCornerRadius(BrowserUi.dp(this, 11));
        ibg.setColor(downloadColorFor(ext));
        icon.setBackground(ibg);
        row.addView(icon, new LinearLayout.LayoutParams(
                BrowserUi.dp(this, 42), BrowserUi.dp(this, 42)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = BrowserUi.text(this, it.name, 14, BrowserUi.primary(this), false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        TextView sub = BrowserUi.text(this, downloadSubLine(it), 11.5f,
                BrowserUi.secondary(this), false);
        texts.addView(name);
        texts.addView(sub);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = BrowserUi.dp(this, 12);
        row.addView(texts, tlp);

        row.setOnClickListener(v -> {
            if ("已完成".equals(it.status)) {
                openDownloadItem(it);
            }
        });
        row.setOnLongClickListener(v -> {
            showDownloadItemMenu(it);
            return true;
        });

        // 最右侧：进行中的内置下载可暂停 / 继续
        boolean active = it.url != null && !it.url.isEmpty()
                && ("进行中".equals(it.status) || "已暂停".equals(it.status));
        if (active) {
            TextView toggle = BrowserUi.text(this, it.paused ? "继续" : "暂停", 12.5f,
                    BrowserUi.blue(this), true);
            int px = BrowserUi.dp(this, 10);
            int py = BrowserUi.dp(this, 6);
            toggle.setPadding(px, py, px, py);
            toggle.setOnClickListener(v -> {
                Downloader.setPaused(it, !it.paused);
                refreshDownloadList();
            });
            LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tgLp.leftMargin = BrowserUi.dp(this, 8);
            row.addView(toggle, tgLp);
        }
        return row;
    }

    /** 下载条目长按菜单：重新下载、复制链接、分享、删除。 */
    private void showDownloadItemMenu(final Downloader.Item it) {
        final String url = it.url == null ? "" : it.url;
        final boolean hasUrl = !url.isEmpty();
        // 紧凑弹窗：随内容高度收缩
        BrowserUi.Panel p = BrowserUi.panel(this, it.name);
        p.body.addView(BrowserUi.row(this, "重新下载",
                hasUrl ? "从原链接重新下载" : "缺少下载链接", v -> {
                    p.dismiss();
                    if (!hasUrl) {
                        toast("缺少下载链接");
                        return;
                    }
                    startDownload(url, it.name);
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "复制下载链接",
                hasUrl ? null : "缺少下载链接", v -> {
                    p.dismiss();
                    if (!hasUrl) {
                        toast("缺少下载链接");
                        return;
                    }
                    copyLink(url);
                }));
        p.body.addView(BrowserUi.row(this, "分享",
                hasUrl ? null : "缺少下载链接", v -> {
                    p.dismiss();
                    if (!hasUrl) {
                        toast("缺少下载链接");
                        return;
                    }
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, url);
                    try {
                        startActivity(Intent.createChooser(send, "分享下载链接"));
                    } catch (Exception e) {
                        toast("没有可分享的应用");
                    }
                }));
        p.body.addView(BrowserUi.divider(this));
        p.body.addView(BrowserUi.row(this, "删除", "同时删除已下载的文件", v -> {
            p.dismiss();
            deleteDownload(it);
        }));
        p.addBackAction(this);
        p.show();
    }

    /** 删除下载任务及其文件，进行中的任务会同时停止。 */
    private void deleteDownload(final Downloader.Item it) {
        boolean hasFile = it.uri != null || it.file != null;
        // 若该任务正显示进度弹窗或胶囊，先收起
        if (activeJob != null && activeJob.name.equals(it.name)) {
            activeJob.cancelUi();
            activeJob = null;
        }
        Downloader.removeItem(it);
        boolean deleted = false;
        try {
            if (it.uri != null) {
                deleted = getContentResolver().delete(it.uri, null, null) > 0;
            } else if (it.file != null) {
                deleted = it.file.delete();
            }
        } catch (Exception ignored) {
        }
        refreshDownloadList();
        if (!hasFile) {
            toast("已从列表删除");
        } else {
            toast(deleted ? "已删除" : "删除失败");
        }
    }

    private String downloadSubLine(Downloader.Item it) {
        if ("已完成".equals(it.status)) {
            return sizeText(it.size);
        }
        if ("已暂停".equals(it.status)) {
            return it.progress >= 0 ? ("已暂停 " + it.progress + "%") : "已暂停";
        }
        if ("失败".equals(it.status)) {
            return "下载失败";
        }
        return it.progress >= 0 ? ("下载中 " + it.progress + "%") : "下载中";
    }

    private String extensionOf(String name) {
        if (name == null) {
            return "?";
        }
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String e = name.substring(dot + 1).toLowerCase(Locale.US);
            return e.length() > 4 ? e.substring(0, 4) : e;
        }
        return "?";
    }

    private int downloadColorFor(String ext) {
        switch (ext) {
            case "apk":
                return 0xFF4E7CF6;
            case "zip":
            case "rar":
                return 0xFFF2A33C;
            case "mp4":
            case "mkv":
            case "ts":
            case "webm":
                return 0xFFE05252;
            case "mp3":
            case "aac":
            case "m4a":
                return 0xFF3FB27F;
            case "jpg":
            case "jpeg":
            case "png":
            case "gif":
            case "webp":
                return 0xFF8F7BF6;
            case "pdf":
            case "doc":
            case "txt":
                return 0xFF6D93F8;
            default:
                return 0xFF8A9099;
        }
    }

    private void openDownloadItem(Downloader.Item it) {
        try {
            if (it.uri != null) {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(it.uri, mimeOf(it.name));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } else {
                toast("文件位置：Download/" + Downloader.downloadDirName() + "/" + it.name);
            }
        } catch (Exception e) {
            toast("没有可打开该文件的应用");
        }
    }

    private String sizeText(long bytes) {
        if (bytes <= 0) {
            return "大小未知";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024f);
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }

    private String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) {
            return "video/mp4";
        }
        if (n.endsWith(".webm")) {
            return "video/webm";
        }
        if (n.endsWith(".mkv")) {
            return "video/x-matroska";
        }
        if (n.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (n.endsWith(".aac")) {
            return "audio/aac";
        }
        if (n.endsWith(".ts")) {
            return "video/mp2t";
        }
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (n.endsWith(".png")) {
            return "image/png";
        }
        if (n.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (n.endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        return "application/octet-stream";
    }

    private void openDownloads() {
        try {
            Intent i = new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("系统没有下载管理界面");
        }
    }

    // ---------------- 视频探测 ----------------

    private void showMedia() {
        List<MediaSniffer.Item> items = sniffer.items();
        BrowserUi.Panel p = BrowserUi.listPanel(this, "视频探测");
        if (items.isEmpty()) {
            p.body.addView(BrowserUi.row(this, "暂未探测到视频",
                    "播放网页视频后再打开这里试试", null));
        }
        for (final MediaSniffer.Item it : items) {
            String kind = MediaSniffer.kindLabel(it.kind);
            String sub = kind + " · " + hostOf(it.pageUrl);
            if (it.playlist != null) {
                p.body.addView(BrowserUi.rowAction(this, it.name(),
                        "HLS 流 · 已获取解密播放列表 · " + hostOf(it.pageUrl), "下载",
                        BrowserUi.blue(this), v -> {
                            p.dismiss();
                            confirmHlsText(it);
                        }));
            } else if ("hls".equals(it.kind)) {
                p.body.addView(BrowserUi.rowAction(this, it.name(), sub, "下载",
                        BrowserUi.blue(this), v -> {
                            p.dismiss();
                            confirmHls(it);
                        }));
            } else if (Downloader.isDirectKind(it.kind) && it.downloadable()) {
                p.body.addView(BrowserUi.rowAction(this, it.name(), sub, "下载",
                        BrowserUi.blue(this), v -> {
                            p.dismiss();
                            handleDownload(it.url, null, -1, it.name());
                        }));
            } else {
                p.body.addView(BrowserUi.rowAction(this, it.name(),
                        sub + "（流式分片，暂不支持直接下载）", "复制", BrowserUi.secondary(this),
                        v -> copyLink(it.url)));
            }
            p.body.addView(BrowserUi.divider(this));
        }
        p.body.addView(BrowserUi.sectionLabel(this,
                "结果来自当前网页的网络请求与 video 元素；网页本地解密的 HLS 已自动捕获"));
        p.addBackAction(this);
        p.show();
    }

    private void confirmHls(MediaSniffer.Item it) {
        BrowserUi.Panel p = BrowserUi.panel(this, "下载 HLS 视频");
        p.body.addView(BrowserUi.text(this,
                "将按播放列表顺序拉取分片并合并为 .ts 文件，保存到 Download/LiquidBrowser。\n"
                        + "视频较长时耗时较久，请保持页面在前台。",
                12.5f, BrowserUi.secondary(this), false));
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("开始下载", BrowserUi.blue(this), v -> {
            p.dismiss();
            Downloader.saveHls(this, it.url, it.pageUrl, it.name());
        });
        p.show();
    }

    private void confirmHlsText(MediaSniffer.Item it) {
        BrowserUi.Panel p = BrowserUi.panel(this, "下载 HLS 视频");
        p.body.addView(BrowserUi.text(this,
                "该网页已在本地解密播放列表，将直接拉取分片合并为 .ts 文件，保存到 Download/LiquidBrowser。\n"
                        + "视频较长时耗时较久，请保持页面在前台。",
                12.5f, BrowserUi.secondary(this), false));
        p.addAction("取消", BrowserUi.secondary(this), v -> p.dismiss());
        p.addAction("开始下载", BrowserUi.blue(this), v -> {
            p.dismiss();
            Downloader.saveHlsText(this, it.playlist, it.pageUrl, it.name());
        });
        p.show();
    }

    private void copyLink(String url) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("链接", url));
            toast("链接已复制");
        }
    }

    // ---------------- 生命周期 ----------------

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
        }
        startScrimSampler();
    }

    @Override
    protected void onPause() {
        stopScrimSampler();
        if (web != null) {
            web.onPause();
        }
        CookieManager.getInstance().flush();
        rememberLastPage();
        super.onPause();
    }

    /** 记录最后浏览的网页，供「默认打开上次关闭的网页」使用。 */
    private void rememberLastPage() {
        if (store == null || incognito || currentUrl == null || currentUrl.isEmpty()) {
            return;
        }
        if (currentUrl.startsWith("file:///android_asset/")
                || currentUrl.startsWith("about:")) {
            return;
        }
        store.setLastPage(currentUrl);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) {
            web.saveState(outState);
        }
        outState.putString(STATE_URL, currentUrl);
        outState.putBoolean(STATE_MARK, markMode);
        saveCurrentTab();
        String[] urls = new String[tabs.size()];
        String[] titles = new String[tabs.size()];
        for (int i = 0; i < tabs.size(); i++) {
            urls[i] = tabs.get(i).url;
            titles[i] = tabs.get(i).title;
        }
        outState.putStringArray(STATE_TAB_URLS, urls);
        outState.putStringArray(STATE_TAB_TITLES, titles);
        outState.putInt(STATE_TAB_INDEX, tabIndex);
    }

    @Override
    public void onBackPressed() {
        if (downloadPage != null) {
            closeDownloadPage();
            return;
        }
        if (fullscreenShowing) {
            if (customViewCallback != null) {
                customViewCallback.onCustomViewHidden();
            }
            return;
        }
        if (immersive) {
            setFullscreenMode(false);
            return;
        }
        if (address != null && address.hasFocus()) {
            address.clearFocus();
            hideKeyboard();
            return;
        }
        if (canGoBackAny()) {
            navigateBack();
            return;
        }
        // 由其它应用「在浏览器中打开」拉起时，网页退到起点后按返回把浏览器退到后台，
        // 直接露出并回到来源应用，而不是回 OK 主页（否则用户会觉得"退不出去"）。
        // 用 moveTaskToBack 而非 finish：保留浏览器标签页状态，下次点图标还能回来。
        if (launchedFromExternal) {
            launchedFromExternal = false;
            moveTaskToBack(true);
            return;
        }
        if (!isHome()) {
            loadHome();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(snapshotHideTask);
        main.removeCallbacks(autoUploadTask);
        main.removeCallbacks(clipCheckTask);
        main.removeCallbacks(clipTipTimeout);
        main.removeCallbacks(liquidToastTimeout);
        main.removeCallbacks(swipeIdleHideTask);
        clearPageCache();
        if (web != null) {
            if (incognito) {
                clearPrivateData();
            }
            web.removeJavascriptInterface("LB");
            web.loadUrl("about:blank");
            web.stopLoading();
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    /** 液态玻璃胶囊 toast：所有提示统一自绘，不走系统 Toast。底部居中，淡入淡出。 */
    private void toast(String msg) {
        if (isFinishing() || msg == null) {
            return;
        }
        main.post(() -> {
            removeLiquidToast();
            ViewGroup content = findViewById(R.id.lbContent);
            if (content == null) {
                return;
            }
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setBackground(BrowserUi.fieldBackground(this));
            int ph = BrowserUi.dp(this, 15);
            int pv = BrowserUi.dp(this, 9);
            box.setPadding(ph, pv, ph, pv);

            TextView label = BrowserUi.text(this, msg, 13f, BrowserUi.primary(this), false);
            label.setMaxWidth(BrowserUi.dp(this, 300));
            label.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(label, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // 底部居中，浮在底栏胶囊上方
            int bottom = bottomHiddenNow() ? BrowserUi.dp(this, 28)
                    : measuredDockHeight() + BrowserUi.dp(this, 18);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.leftMargin = BrowserUi.dp(this, 12);
            lp.rightMargin = BrowserUi.dp(this, 12);
            lp.bottomMargin = bottom;
            content.addView(box, lp);
            liquidToast = box;
            box.setAlpha(0f);
            box.animate().alpha(1f).setDuration(180).start();
            main.postDelayed(liquidToastTimeout, 2200);
        });
    }

    private void removeLiquidToast() {
        main.removeCallbacks(liquidToastTimeout);
        if (liquidToast == null) {
            return;
        }
        final View v = liquidToast;
        liquidToast = null;
        v.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            ViewParent parent = v.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(v);
            }
        }).start();
    }

    /** 网页脚本回调：媒体地址、点选元素、主页搜索。 */
    public class Bridge {
        @JavascriptInterface
        public void media(final String url, final String kind) {
            main.post(() -> {
                if (sniffer.add(url, kind)) {
                    updateVideoBadge();
                }
            });
        }

        @JavascriptInterface
        public void mark(final String selector, final String tag, final String text) {
            main.post(() -> confirmHide(selector, tag, text));
        }

        @JavascriptInterface
        public void markBox(final String selector, final String tag, final String text,
                            final float left, final float top, final float width,
                            final float height) {
            main.post(() -> onMarkBox(selector, tag, text, left, top, width, height));
        }

        @JavascriptInterface
        public void search(final String q) {
            main.post(() -> navigate(q));
        }

        @JavascriptInterface
        public void bookmarkMenu(final String url) {
            main.post(() -> showBookmarkMenu(url));
        }

        @JavascriptInterface
        public void addBookmark() {
            main.post(() -> showHomeAddBookmarkPanel());
        }

        /** 主页提示条「不再提醒」：持久化隐藏，后续加载不再显示。 */
        @JavascriptInterface
        public void pinTipDismiss() {
            main.post(() -> store.setHomeTipBarHidden(true));
        }

        @JavascriptInterface
        public void open(final String url) {
            main.post(() -> navigate(url));
        }

        @JavascriptInterface
        public void scroll(final float y) {
            main.post(() -> onPageScroll(y, 0));
        }

        @JavascriptInterface
        public void scroll(final float y, final float delta) {
            main.post(() -> onPageScroll(y, delta));
        }

        /** 兼容旧缓存页面：显隐现在完全由视频全屏状态驱动，普通播放不再隐藏胶囊。 */
        @JavascriptInterface
        public void videoState(final boolean playing) {
            // no-op
        }

        @JavascriptInterface
        public void playlist(final String blobUrl, final String text) {
            main.post(() -> {
                if (sniffer.addPlaylist(blobUrl, text)) {
                    updateVideoBadge();
                }
            });
        }
    }
}

