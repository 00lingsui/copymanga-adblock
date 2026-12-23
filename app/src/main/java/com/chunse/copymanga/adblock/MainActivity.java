package com.chunse.copymanga.adblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.chunse.copymanga.adblock.util.ConfigClient;
import com.chunse.copymanga.adblock.util.Skin;
import com.chunse.copymanga.adblock.util.Stats;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 模块设置页（Material Design 3 观感，纯 framework 实现）。
 *
 * <p>只展示状态与说明，真正的逻辑在 {@link AdBlockModule}。
 * 页面同时承担"引导"职责：一键打开拷贝漫画、一键打开 LSPosed 管理器。</p>
 *
 * <p><b>为什么不用 Material Components 库</b>：它会给 APK 带来约 3 MB dex + 1 MB 资源表，
 * 而只被这一个页面用到。MD3 的观感（圆角卡片、胶囊、涟漪、深浅色）用 framework 自带的
 * {@code shape} / {@code RippleDrawable} / 自定义 TextAppearance 就能完整复现，
 * 于是整个模块回到"零第三方依赖"。</p>
 *
 * <p><b>v1.9.0 起：</b>开关写本进程 SharedPreferences，经 {@link ConfigProvider} 给 hook 读，
 * <b>拨完约 1 秒生效、不用重启拷贝漫画</b>；新增拦截统计、自定义广告前缀、
 * 急停开关（设置页内一键静默）。</p>
 */
public final class MainActivity extends Activity {

    /** 目标 App 包名。 */
    private static final String TARGET_PACKAGE = "com.copymanga.app";

    /** 与 ConfigProvider 共用的 SharedPreferences 文件名。 */
    private static final String PREFS = ConfigProvider.PREFS;

    /** legacy 急停文件路径（仅 Android 10 及以下建得起来，见 KillSwitch）。 */
    private static final String KILL_SWITCH_PATH =
            "/sdcard/Android/data/" + TARGET_PACKAGE + "/files/cmab_stop.txt";

    /** 常见的 Xposed / LSPosed 管理器包名，逐个尝试拉起。 */
    private static final String[] MANAGER_PACKAGES = {
            "org.lsposed.manager",
            "io.github.lsposed.manager",
            "de.robv.android.xposed.installer",
            "com.solohsu.android.edxp.manager",
            "org.meowcat.edxposed.manager",
    };

    /** 安全模式开启时被强制暂停的层（与 Config.gated() 语义一致）。 */
    private static final Set<String> SAFE_MODE_GATED = new HashSet<>(Arrays.asList(
            "clean_views_by_id", "sweep_resumed", "block_hosts_webview",
            "block_sdk_init", "block_ad_load", "block_ad_show",
            "block_hosts_dns", "block_deeplink"));

    private static final int STATE_ON = 0;
    private static final int STATE_OFF = 1;
    private static final int STATE_NEUTRAL = 2;
    private static final int STATE_WARN = 3;

    /** 一层拦截的展示数据。key 是配置键，def 是出厂默认。 */
    private static final class Layer {
        final String key;
        final String name;
        final String desc;
        final boolean def;

        Layer(String key, String name, String desc, boolean def) {
            this.key = key;
            this.name = name;
            this.desc = desc;
            this.def = def;
        }
    }

    /** 默认开启的安全层。 */
    private static final Layer[] SAFE_LAYERS = {
            new Layer("clean_views", "视图层隐藏广告",
                    "拦 ViewGroup.addView，广告控件只隐藏不入渲染", Config.CLEAN_AD_VIEWS),
            new Layer("clean_views_by_id", "按资源 id 名匹配",
                    "id 名分词命中广告关键字才判定，避免误伤", Config.CLEAN_AD_VIEWS_BY_ID),
            new Layer("close_windows", "广告弹窗关闭",
                    "Dialog / PopupWindow 类广告整窗 dismiss", Config.CLOSE_AD_WINDOWS),
            new Layer("close_activity", "广告页自动关闭",
                    "广告 SDK 的 Activity 直接 finish", Config.CLOSE_AD_ACTIVITY),
            new Layer("sweep_resumed", "页面可见兜底扫描",
                    "onResume 后延迟扫描视图树补漏", Config.SWEEP_ON_ACTIVITY_RESUMED),
            new Layer("block_hosts_webview", "WebView 域名拦截",
                    "命中广告域名的网页不加载", Config.BLOCK_AD_HOSTS_WEBVIEW),
    };

    /** 默认关闭的激进层 + 安全模式（排第一，开启后暂停其余层）。 */
    private static final Layer[] AGGRESSIVE_LAYERS = {
            new Layer("safe_mode", "安全模式",
                    "只保留类名匹配与广告页关闭，暂停其余全部层", Config.SAFE_MODE),
            new Layer("block_sdk_init", "拦截 SDK 初始化",
                    "让广告 SDK 拿不到实例（可能闪退）", Config.BLOCK_SDK_INIT),
            new Layer("block_ad_load", "拦截广告加载",
                    "吞掉 load* 调用（可能卡住等回调的逻辑）", Config.BLOCK_AD_LOAD),
            new Layer("block_ad_show", "拦截广告展示",
                    "吞掉 show* 调用（可能卡住等回调的逻辑）", Config.BLOCK_AD_SHOW),
            new Layer("block_hosts_dns", "DNS 层拦截",
                    "广告域名解析返回 127.0.0.1", Config.BLOCK_AD_HOSTS_DNS),
            new Layer("block_deeplink", "拦截广告跳转",
                    "market:// 等广告落地页跳转（易误伤）", Config.BLOCK_AD_DEEPLINK),
    };

    /** 全量开关的当前值（SharedPreferences 的镜像）。 */
    private final Map<String, Boolean> switches = new LinkedHashMap<>();

    /** 开关行缓存：key -> 行 View / Switch / 监听器（安全模式切换后要整体刷新）。 */
    private final Map<String, View> rowViews = new LinkedHashMap<>();
    private final Map<String, Switch> rowSwitches = new LinkedHashMap<>();
    private final Map<String, CompoundButton.OnCheckedChangeListener> rowListeners =
            new LinkedHashMap<>();

    /** 目标 App 的 PackageInfo，onDestroy 时置空。 */
    private PackageInfo targetInfo;

    // ---------------------------------------------------------------- 统计

    private boolean statsReceived;
    private int statsViews;
    private int statsWindows;
    private int statsActivities;
    private int statsHosts;
    private int statsSdkFound = -1;
    private long statsTs;

    /** 配置通道健康度（目标进程经统计包带回，见 ConfigClient.channelLoads/Failures）。 */
    private int statsCfgLoads;
    private int statsCfgFails;

    private final Handler statsTick = new Handler(Looper.getMainLooper());
    private final Runnable statsTicker = new Runnable() {
        @Override
        public void run() {
            refreshStatsUi();
            statsTick.postDelayed(this, 5000L);
        }
    };

    /** 拷贝漫画进程上报的拦截计数。 */
    private final BroadcastReceiver statsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            statsReceived = true;
            statsViews = intent.getIntExtra("views", 0) + intent.getIntExtra("sweeps", 0);
            statsWindows = intent.getIntExtra("windows", 0);
            statsActivities = intent.getIntExtra("activities", 0);
            statsHosts = intent.getIntExtra("hosts", 0);
            statsSdkFound = intent.getIntExtra("sdk_found", -1);
            statsTs = intent.getLongExtra("ts", 0L);
            statsCfgLoads = intent.getIntExtra("cfg_loads", 0);
            statsCfgFails = intent.getIntExtra("cfg_fails", 0);
            refreshStatsUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applySkinTheme();
        setContentView(R.layout.activity_main);
        bindContent();
    }

    /**
     * 按当前偏好套主题，并同步窗口底色。
     *
     * <p>窗口背景在 Activity attach 时就从清单主题取定了，{@code setTheme} 改不动它，
     * 必须再手动刷一次，否则换肤瞬间会露出旧皮肤底色。</p>
     */
    private void applySkinTheme() {
        // v1.10.0 双皮肤：先按偏好套主题，再 inflation（布局里全是 ?attr/cmabXxx 引用）
        setTheme(Skin.themeStyle(this));
        int pageBg = Skin.ref(this, R.attr.cmabPageBg);
        if (pageBg != 0) {
            getWindow().setBackgroundDrawableResource(pageBg);
        }
    }

    /**
     * 整页绑定。onCreate 与「原地换肤」共用同一份，保证两条路径产出的界面一致。
     *
     * <p>重建前必须先清空行缓存，否则 {@code rowViews} 里会残留上一轮的游离 View。</p>
     */
    private void bindContent() {
        rowViews.clear();
        rowSwitches.clear();
        rowListeners.clear();

        loadSwitches();
        bindRuntimeStatus();
        bindStyleCard();
        bindStatsCard();
        bindLayers();
        bindKillSwitch();
        bindCustomRules();
        bindActions();
        bindDiagnostics();

        TextView version = findViewById(R.id.tv_version);
        version.setText(ownVersion());

        if (Config.safeMode()) {
            TextView chip = findViewById(R.id.chip_framework);
            chip.setText("安全模式");
            styleChip(chip, STATE_WARN);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 统计广播来自拷贝漫画进程（另一个 App），receiver 必须导出
        IntentFilter filter = new IntentFilter(Stats.ACTION_STATS);
        if (Build.VERSION.SDK_INT >= 33) {
            // API 33+ 必须显式声明导出属性；4 参 int 重载不存在，用 3 参版
            registerReceiver(statsReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(statsReceiver, filter);
        }
        requestStats();
        statsTick.postDelayed(statsTicker, 5000L);
    }

    @Override
    protected void onStop() {
        statsTick.removeCallbacks(statsTicker);
        try {
            unregisterReceiver(statsReceiver);
        } catch (Throwable ignored) {
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        targetInfo = null;
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 各区块

    /** 从 SharedPreferences 装载全量开关（没写过就用出厂默认）。 */
    private void loadSwitches() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        switches.clear();
        for (Layer layer : SAFE_LAYERS) {
            switches.put(layer.key, sp.getBoolean(layer.key, layer.def));
        }
        for (Layer layer : AGGRESSIVE_LAYERS) {
            switches.put(layer.key, sp.getBoolean(layer.key, layer.def));
        }
        switches.put("debug_log", sp.getBoolean("debug_log", Config.DEBUG_LOG));
        switches.put("kill", sp.getBoolean("kill", false));
    }

    /** 写一个开关并刷新所有行的显示状态。 */
    private void saveSwitch(String key, boolean value) {
        switches.put(key, value);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(key, value).apply();
        refreshRows();
    }

    /**
     * 行的「生效态」。安全模式开启时，被它管辖的层显示为关闭
     * （底层值不变，关掉安全模式即恢复）。
     */
    private boolean effective(String key) {
        Boolean v = switches.get(key);
        if (v == null) {
            return false;
        }
        if ("safe_mode".equals(key) || "kill".equals(key)
                || !SAFE_MODE_GATED.contains(key)) {
            return v;
        }
        return v && !Boolean.TRUE.equals(switches.get("safe_mode"));
    }

    /** 安全模式 / 急停切换后，把每一行刷新到真实生效态。 */
    private void refreshRows() {
        for (Map.Entry<String, View> e : rowViews.entrySet()) {
            String key = e.getKey();
            Switch sw = rowSwitches.get(key);
            if (sw == null) {
                continue;
            }
            boolean eff = effective(key);
            // 先摘监听再 setChecked，避免程序性赋值触发保存；随后原样装回
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(eff);
            sw.setOnCheckedChangeListener(rowListeners.get(key));
            if ("safe_mode".equals(key) || "kill".equals(key)) {
                styleRowWarn(e.getValue(), sw, eff);
            } else {
                styleRow(e.getValue(), sw, eff);
            }
        }
    }

    /** 运行状态卡：作用域 / 目标应用（含真实图标）/ 框架。 */
    private void bindRuntimeStatus() {
        TextView chipScope = findViewById(R.id.chip_scope);
        chipScope.setText("静态声明");
        styleChip(chipScope, STATE_ON);

        TextView chipFramework = findViewById(R.id.chip_framework);
        if (!Config.safeMode()) {
            chipFramework.setText("API 102");
            styleChip(chipFramework, STATE_NEUTRAL);
        }

        TextView tvTarget = findViewById(R.id.tv_target);
        TextView chipTarget = findViewById(R.id.chip_target);
        ImageView ivIcon = findViewById(R.id.iv_app_icon);

        targetInfo = targetPackageInfo();
        if (targetInfo != null) {
            String name = targetInfo.applicationInfo == null
                    ? "拷贝漫画"
                    : String.valueOf(targetInfo.applicationInfo.loadLabel(getPackageManager()));
            tvTarget.setText(name + " · "
                    + (targetInfo.versionName == null ? "未知版本" : "v" + targetInfo.versionName));
            chipTarget.setText("已安装");
            styleChip(chipTarget, STATE_ON);
            try {
                Drawable icon = targetInfo.applicationInfo == null ? null
                        : targetInfo.applicationInfo.loadIcon(getPackageManager());
                if (icon != null) {
                    ivIcon.setImageDrawable(icon);
                }
            } catch (Throwable ignored) {
                // 图标加载失败不影响状态展示
            }
        } else {
            tvTarget.setText("未检测到，模块不会生效");
            chipTarget.setText("未安装");
            styleChip(chipTarget, STATE_WARN);
        }
    }

    // ---------------------------------------------------------------- 界面风格

    /**
     * 原地换肤：重套主题 + 重建整页视图，不经过 Activity 过场。
     *
     * <p><b>为什么不再用 recreate()</b>：Android 12 起，每次 Activity 重开都会跑系统默认的
     * "缩放 + 淡入" 过场（HyperOS / MIUI 上幅度更大），设置页里换一套皮肤就整页缩一下，
     * 观感很跳。原地 {@code setTheme} + {@code setContentView} 完全绕开窗口动画，切换是瞬时的。</p>
     *
     * <p>代价：系统不再帮我们保存视图状态（recreate 时 EditText 草稿和滚动位置是系统自动接续的），
     * 所以这里手动接续输入框内容、光标与滚动位置。</p>
     */
    private void switchSkin(String style) {
        if (style.equals(Skin.current(this))) {
            return;
        }

        // —— 先记下会被重建冲掉的视图状态 ——
        EditText etOld = findViewById(R.id.et_prefixes);
        String draft = etOld == null || etOld.getText() == null
                ? null : etOld.getText().toString();
        int caret = etOld == null ? 0 : etOld.getSelectionStart();
        ScrollView scrollOld = findViewById(R.id.scroll);
        int scrollY = scrollOld == null ? 0 : scrollOld.getScrollY();

        Skin.set(this, style);
        applySkinTheme();
        setContentView(R.layout.activity_main);
        bindContent();

        // —— 接续状态 ——
        EditText etNew = findViewById(R.id.et_prefixes);
        if (etNew != null && draft != null) {
            etNew.setText(draft);
            try {
                etNew.setSelection(Math.max(0, Math.min(caret, draft.length())));
            } catch (Throwable ignored) {
                // 光标越界不影响内容
            }
        }
        ScrollView scrollNew = findViewById(R.id.scroll);
        if (scrollNew != null && scrollY > 0) {
            scrollNew.post(() -> scrollNew.scrollTo(0, scrollY));
        }

        // 自检：新主题没真正接管时（极少数 ROM 会忽略运行期 setTheme），
        // 退回 recreate 保证皮肤一定换成功（代价是会带上系统过场动画）
        if (!skinApplied()) {
            recreate();
            return;
        }

        // 极短淡入：只动透明度，没有缩放；避免整页硬切看着像闪了一下
        View content = findViewById(android.R.id.content);
        if (content != null) {
            content.setAlpha(0f);
            content.animate().alpha(1f).setDuration(130L).start();
        }
    }

    /**
     * 校验换肤是否真的落地：拿页面根容器的实际底色和当前主题属性比一次。
     * 两者不一致说明 inflation 用的还是旧主题，调用方应回退 recreate。
     */
    private boolean skinApplied() {
        View root = findViewById(R.id.root);
        if (root == null || !(root.getBackground() instanceof ColorDrawable)) {
            return true; // 判断不了就当成功，别让回退路径误伤
        }
        int expected = Skin.color(this, R.attr.cmabPageBg, 0);
        return expected == 0 || ((ColorDrawable) root.getBackground()).getColor() == expected;
    }

    /** 「界面风格」卡：MD3E / MIUIX 两块可选预览，点击即换肤（原地重建，无过场动画）。 */
    private void bindStyleCard() {
        LinearLayout container = findViewById(R.id.container_style);
        if (container == null) {
            return;
        }
        container.removeAllViews();

        String cur = Skin.current(this);
        TextView chip = findViewById(R.id.chip_style);
        if (chip != null) {
            chip.setText(Skin.STYLE_MIUIX.equals(cur) ? "MIUIX" : "MD3E");
            styleChip(chip, STATE_ON);
        }

        addStyleTile(container, Skin.STYLE_MD3E, "MD3E", "灵动 · 大圆角 · tonal 色面", true);
        addStyleTile(container, Skin.STYLE_MIUIX, "MIUIX", "简洁 · 灰底白卡 · 像系统设置", false);
    }

    /**
     * 单块皮肤预览。选中态：强调色描边 + 主容器底；未选：中性底 + 细分割线描边。
     * 预览条是微缩示意图（渐变胶囊 = MD3E，灰底白卡 = MIUIX），用 GradientDrawable 现画，
     * 不占任何图片资源。
     */
    private void addStyleTile(LinearLayout container, final String style,
                              String name, String desc, boolean md3e) {
        boolean selected = style.equals(Skin.current(this));

        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        tile.setLayoutParams(lp);

        GradientDrawable tileBg = new GradientDrawable();
        tileBg.setCornerRadius(dp(20));
        tileBg.setColor(Skin.color(this,
                selected ? R.attr.cmabChipOnBg : R.attr.cmabChipNeutralBg, 0));
        tileBg.setStroke(selected ? dp(2) : dp(1),
                Skin.color(this, selected ? R.attr.cmabAccent : R.attr.cmabDivider, 0));
        tile.setBackground(tileBg);

        // ---- 微缩预览条 ----
        FrameLayout preview = new FrameLayout(this);
        preview.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
        GradientDrawable previewBg = new GradientDrawable();
        previewBg.setCornerRadius(dp(12));
        if (md3e) {
            previewBg.setColors(new int[]{0xFF0A62D0, 0xFF1890E6, 0xFF64C1FF});
            previewBg.setOrientation(GradientDrawable.Orientation.TL_BR);
        } else {
            previewBg.setColor(0xFFF2F4F8);
        }
        preview.setBackground(previewBg);

        if (md3e) {
            // MD3E：渐变底上两条白色胶囊
            LinearLayout pills = new LinearLayout(this);
            pills.setOrientation(LinearLayout.HORIZONTAL);
            pills.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            plp.gravity = Gravity.CENTER;
            pills.setLayoutParams(plp);
            pills.addView(previewPill(dp(34), dp(8), 0xE6FFFFFF));
            pills.addView(previewGap(dp(6)));
            pills.addView(previewPill(dp(18), dp(8), 0x8CFFFFFF));
            preview.addView(pills);
        } else {
            // MIUIX：灰底上一张白色小卡，卡内蓝条 + 灰条
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            int m = dp(6);
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
            clp.setMargins(m, m, m, m);
            card.setLayoutParams(clp);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setCornerRadius(dp(8));
            cardBg.setColor(0xFFFFFFFF);
            card.setBackground(cardBg);
            LinearLayout bars = new LinearLayout(this);
            bars.setOrientation(LinearLayout.VERTICAL);
            bars.setGravity(Gravity.CENTER_HORIZONTAL);
            bars.addView(previewPill(dp(26), dp(5), 0xFF3482FF));
            bars.addView(previewGap(dp(3)));
            bars.addView(previewPill(dp(18), dp(3), 0xFFD8DCE4));
            card.addView(bars);
            preview.addView(card);
        }
        tile.addView(preview);

        // ---- 名称行（含选中勾选） ----
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(10);
        nameRow.setLayoutParams(nlp);

        TextView tvName = new TextView(this);
        tvName.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tvName.setText(name);
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setTextColor(getColor(R.color.md_on_surface));
        nameRow.addView(tvName);

        ImageView check = new ImageView(this);
        check.setLayoutParams(new LinearLayout.LayoutParams(dp(16), dp(16)));
        check.setImageResource(R.drawable.ic_check_circle);
        check.setImageTintList(ColorStateList.valueOf(
                Skin.color(this, R.attr.cmabAccent, 0)));
        check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        nameRow.addView(check);
        tile.addView(nameRow);

        // ---- 说明 ----
        TextView tvDesc = new TextView(this);
        tvDesc.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        tvDesc.setText(desc);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvDesc.setTextColor(getColor(R.color.md_on_surface_variant));
        tile.addView(tvDesc);

        tile.setOnClickListener(v -> switchSkin(style));
        container.addView(tile);
    }

    /** 预览条里的小胶囊（纯色圆角条）。 */
    private View previewPill(int w, int h, int color) {
        View pill = new View(this);
        pill.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(h / 2f);
        bg.setColor(color);
        pill.setBackground(bg);
        return pill;
    }

    /** 预览条里的占位间隙。 */
    private View previewGap(int w) {
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(w, dp(1)));
        return gap;
    }

    /** 两层拦截列表，每行带 Switch；日志开关挂在安全层卡底部。 */
    private void bindLayers() {
        fillLayers(findViewById(R.id.container_safe), SAFE_LAYERS);
        fillLayers(findViewById(R.id.container_aggressive), AGGRESSIVE_LAYERS);

        LinearLayout logRow = findViewById(R.id.container_log);
        if (logRow != null) {
            logRow.removeAllViews();
            View row = LayoutInflater.from(this).inflate(R.layout.item_layer, logRow, false);
            ((TextView) row.findViewById(R.id.tv_name)).setText("详细日志");
            ((TextView) row.findViewById(R.id.tv_desc)).setText(
                    "输出判定细节到 LSPosed 日志，排查问题时打开");
            Switch sw = row.findViewById(R.id.sw);
            boolean on = Boolean.TRUE.equals(switches.get("debug_log"));
            rowViews.put("debug_log", row);
            rowSwitches.put("debug_log", sw);
            sw.setChecked(on);
            styleRow(row, sw, on);
            row.setOnClickListener(v -> sw.toggle());
            CompoundButton.OnCheckedChangeListener listener = (button, checked) -> {
                saveSwitch("debug_log", checked);
                snack((checked ? "已开启" : "已关闭") + "「详细日志」，约 1 秒内生效，无需重启");
            };
            rowListeners.put("debug_log", listener);
            sw.setOnCheckedChangeListener(listener);
            logRow.addView(row);
        }
    }

    private void fillLayers(LinearLayout container, Layer[] layers) {
        container.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (Layer layer : layers) {
            View row = inflater.inflate(R.layout.item_layer, container, false);

            ((TextView) row.findViewById(R.id.tv_name)).setText(layer.name);
            ((TextView) row.findViewById(R.id.tv_desc)).setText(layer.desc);

            Switch sw = row.findViewById(R.id.sw);
            boolean eff = effective(layer.key);
            rowViews.put(layer.key, row);
            rowSwitches.put(layer.key, sw);
            sw.setChecked(eff);
            if ("safe_mode".equals(layer.key)) {
                styleRowWarn(row, sw, eff);
            } else {
                styleRow(row, sw, eff);
            }

            // 整行点击 = 拨开关（Switch 自身 clickable=false，事件统一走行）
            row.setOnClickListener(v -> sw.toggle());
            CompoundButton.OnCheckedChangeListener listener = (button, checked) -> {
                saveSwitch(layer.key, checked);
                String suffix = "safe_mode".equals(layer.key)
                        ? (checked ? "，已暂停其余全部层" : "，各层恢复原设置")
                        : SAFE_MODE_GATED.contains(layer.key)
                                && Boolean.TRUE.equals(switches.get("safe_mode"))
                        ? "，安全模式开启中，此层暂不生效"
                        : "，约 1 秒内生效，无需重启";
                snack((checked ? "已开启「" : "已关闭「") + layer.name + "」" + suffix);
            };
            rowListeners.put(layer.key, listener);
            sw.setOnCheckedChangeListener(listener);

            container.addView(row);
        }
    }

    /** 急停开关卡：一键让整个模块静默。 */
    private void bindKillSwitch() {
        LinearLayout container = findViewById(R.id.container_kill);
        if (container == null) {
            return;
        }
        container.removeAllViews();
        View row = LayoutInflater.from(this).inflate(R.layout.item_layer, container, false);
        ((TextView) row.findViewById(R.id.tv_name)).setText("急停：整体静默");
        ((TextView) row.findViewById(R.id.tv_desc)).setText(
                "开启后不隐藏任何广告、不关任何页面，约 1 秒内生效");
        Switch sw = row.findViewById(R.id.sw);
        boolean on = Boolean.TRUE.equals(switches.get("kill"));
        rowViews.put("kill", row);
        rowSwitches.put("kill", sw);
        sw.setChecked(on);
        styleRowWarn(row, sw, on);
        row.setOnClickListener(v -> sw.toggle());
        CompoundButton.OnCheckedChangeListener listener = (button, checked) -> {
            saveSwitch("kill", checked);
            snack(checked
                    ? "急停已开启，模块将在约 1 秒内完全静默"
                    : "急停已关闭，拦截已恢复");
        };
        rowListeners.put("kill", listener);
        sw.setOnCheckedChangeListener(listener);
        container.addView(row);
    }

    /** 行的视觉状态：圆点色、开关配色、开启时淡色底（全部随皮肤解析）。 */
    private void styleRow(View row, Switch sw, boolean on) {
        View dot = row.findViewById(R.id.dot);
        dot.setBackgroundTintList(ColorStateList.valueOf(
                Skin.color(this, on ? R.attr.cmabAccent : R.attr.cmabDotOff, 0)));
        row.setBackgroundResource(on ? Skin.ref(this, R.attr.cmabRowOnBg) : 0);
        int thumb = Skin.color(this,
                on ? R.attr.cmabSwitchOnThumb : R.attr.cmabSwitchOffThumb, 0);
        int track = Skin.color(this,
                on ? R.attr.cmabSwitchOnTrack : R.attr.cmabSwitchOffTrack, 0);
        sw.setTrackTintList(ColorStateList.valueOf(track));
        sw.setThumbTintList(ColorStateList.valueOf(thumb));
    }

    /** 急停 / 安全模式行：开启时用错误色，视觉上更警觉（错误色两套皮肤共用）。 */
    private void styleRowWarn(View row, Switch sw, boolean on) {
        View dot = row.findViewById(R.id.dot);
        dot.setBackgroundTintList(ColorStateList.valueOf(on
                ? getColor(R.color.md_error)
                : Skin.color(this, R.attr.cmabDotOff, 0)));
        row.setBackgroundResource(on ? Skin.ref(this, R.attr.cmabRowWarnBg) : 0);
        if (on) {
            sw.setTrackTintList(ColorStateList.valueOf(getColor(R.color.md_error_container)));
            sw.setThumbTintList(ColorStateList.valueOf(getColor(R.color.md_error)));
        } else {
            sw.setTrackTintList(ColorStateList.valueOf(
                    Skin.color(this, R.attr.cmabSwitchOffTrack, 0)));
            sw.setThumbTintList(ColorStateList.valueOf(
                    Skin.color(this, R.attr.cmabSwitchOffThumb, 0)));
        }
    }

    // ---------------------------------------------------------------- 统计卡

    private void bindStatsCard() {
        refreshStatsUi();
    }

    /** 主动向拷贝漫画进程要一包实时计数（它活着才会回）。 */
    private void requestStats() {
        try {
            Intent i = new Intent(Stats.ACTION_REQ_STATS);
            i.setPackage(TARGET_PACKAGE);
            sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    private void refreshStatsUi() {
        refreshDiagState();
        TextView total = findViewById(R.id.tv_stats_total);
        TextView views = findViewById(R.id.tv_stats_views);
        TextView windows = findViewById(R.id.tv_stats_windows);
        TextView activities = findViewById(R.id.tv_stats_activities);
        TextView hosts = findViewById(R.id.tv_stats_hosts);
        TextView status = findViewById(R.id.tv_stats_status);
        TextView chip = findViewById(R.id.chip_stats);

        if (!statsReceived) {
            total.setText("—");
            views.setText("—");
            windows.setText("—");
            activities.setText("—");
            hosts.setText("—");
            status.setText("打开一次拷贝漫画后，这里会显示实时拦截计数");
            chip.setText("未检测到");
            styleChip(chip, STATE_OFF);
            return;
        }

        int sum = statsViews + statsWindows + statsActivities + statsHosts;
        total.setText(String.valueOf(sum));
        views.setText(String.valueOf(statsViews));
        windows.setText(String.valueOf(statsWindows));
        activities.setText(String.valueOf(statsActivities));
        hosts.setText(String.valueOf(statsHosts));

        // 超过 30 秒没有新包：目标进程大概率已经退出，别再显示"运行中"
        if (statsTs > 0 && System.currentTimeMillis() - statsTs > 30_000L) {
            chip.setText("已退出");
            styleChip(chip, STATE_OFF);
            status.setText("上次上报 " + relTime(statsTs) + "，拷贝漫画进程可能已退出");
            return;
        }

        chip.setText("运行中");
        styleChip(chip, STATE_ON);

        StringBuilder sb = new StringBuilder("上次上报 ").append(relTime(statsTs));
        if (statsSdkFound >= 0) {
            sb.append(" · 检测到 ").append(statsSdkFound).append(" 个广告 SDK 入口");
        }
        status.setText(sb.toString());
    }

    private String relTime(long ts) {
        if (ts <= 0) {
            return "时间未知";
        }
        long d = System.currentTimeMillis() - ts;
        if (d < 10_000L) {
            return "刚刚";
        }
        if (d < 60_000L) {
            return (d / 1000L) + " 秒前";
        }
        if (d < 3_600_000L) {
            return (d / 60_000L) + " 分钟前";
        }
        return (d / 3_600_000L) + " 小时前";
    }

    // ---------------------------------------------------------------- 自定义规则

    private void bindCustomRules() {
        EditText et = findViewById(R.id.et_prefixes);
        Button save = findViewById(R.id.btn_save_prefixes);
        String cur = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(ConfigProvider.KEY_EXTRA_PREFIXES, "");
        if (cur != null) {
            et.setText(cur);
        }
        save.setOnClickListener(v -> {
            String raw = et.getText() == null ? "" : et.getText().toString();
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(ConfigProvider.KEY_EXTRA_PREFIXES, raw).apply();
            int n = countPrefixes(raw);
            snack("已保存" + (n > 0 ? " " + n + " 条前缀" : "") + "，约 1 秒内生效，无需重启");
        });
    }

    private static int countPrefixes(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0;
        }
        int n = 0;
        for (String p : raw.split("[,\\s]+")) {
            if (!p.trim().isEmpty()) {
                n++;
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- 行为

    /** 三个操作按钮：打开拷贝漫画 / 打开管理器 / 复制 legacy 急停路径。 */
    private void bindActions() {
        Button open = findViewById(R.id.btn_open);
        open.setOnClickListener(v -> openTarget());

        Button manager = findViewById(R.id.btn_manager);
        manager.setOnClickListener(v -> openManager());

        Button copy = findViewById(R.id.btn_copy_path);
        if (copy != null) {
            copy.setOnClickListener(v -> copyPath());
        }
    }

    /** 诊断信息卡：设备 / 系统 / 框架 / 目标 App / 配置通道 / 急停 / 规则 / 统计。 */
    private void bindDiagnostics() {
        setDiag(R.id.diag_device,
                android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
        setDiag(R.id.diag_system, "Android " + android.os.Build.VERSION.RELEASE
                + " (API " + android.os.Build.VERSION.SDK_INT + ")");
        setDiag(R.id.diag_framework, "libxposed API 102 · minSdk 26");
        setDiag(R.id.diag_target, targetInfo == null
                ? "未安装 com.copymanga.app"
                : "v" + (targetInfo.versionName == null ? "?" : targetInfo.versionName)
                        + " (" + targetInfo.versionCode + ")");
        refreshDiagState();

        Button copy = findViewById(R.id.btn_copy_diag);
        copy.setOnClickListener(v -> copyDiagnostics());
    }

    /** 急停 / 规则 / 统计 / 配置通道这几行会随交互变化，单独刷新。 */
    private void refreshDiagState() {
        setDiag(R.id.diag_kill, Boolean.TRUE.equals(switches.get("kill"))
                ? "已开启（模块静默中）" : "关闭");
        String prefixes = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(ConfigProvider.KEY_EXTRA_PREFIXES, "");
        setDiag(R.id.diag_rules, countPrefixes(prefixes) + " 条自定义前缀");
        setDiag(R.id.diag_stats, statsReceived
                ? (statsViews + statsWindows + statsActivities + statsHosts) + " 次（本次运行）"
                : "未收到上报");
        setDiagState(R.id.diag_config, configChannelText(), configChannelState());
    }

    /**
     * 配置通道健康度文案。
     *
     * <p>通道 = 设置页 SharedPreferences -&gt; {@link ConfigProvider} -&gt; 拷贝漫画进程。
     * 它一旦读不通，所有开关都会静默回落默认值（fail-open），必须在这里显形。</p>
     */
    private String configChannelText() {
        if (!statsReceived) {
            return "等待拷贝漫画运行";
        }
        if (statsCfgLoads <= 0) {
            return "目标进程尚未读取";
        }
        if (statsCfgFails <= 0) {
            return "正常 · 已读取 " + statsCfgLoads + " 次";
        }
        return "异常 · 连续失败 " + statsCfgFails + " 次，开关可能不生效";
    }

    private int configChannelState() {
        if (!statsReceived || statsCfgLoads <= 0) {
            return STATE_NEUTRAL;
        }
        return statsCfgFails <= 0 ? STATE_ON : STATE_WARN;
    }

    private void setDiag(int id, String text) {
        TextView tv = findViewById(id);
        if (tv != null) {
            tv.setText(text);
        }
    }

    /** 诊断行的带色版本：正常用主题色、异常用错误色。 */
    private void setDiagState(int id, String text, int state) {
        TextView tv = findViewById(id);
        if (tv == null) {
            return;
        }
        tv.setText(text);
        switch (state) {
            case STATE_ON:
                tv.setTextColor(Skin.color(this, R.attr.cmabAccent, 0));
                break;
            case STATE_WARN:
                tv.setTextColor(getColor(R.color.md_error));
                break;
            default:
                tv.setTextColor(getColor(R.color.md_on_surface_variant));
                break;
        }
    }

    // ---------------------------------------------------------------- 行为

    /** 引导打开拷贝漫画；未安装时给出明确处置路径。 */
    private void openTarget() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(TARGET_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(launch);
            } catch (Throwable t) {
                snack("启动失败：" + t.getClass().getSimpleName());
            }
            return;
        }

        new AlertDialog.Builder(this, R.style.Theme_CopyMangaAdBlock_Dialog)
                .setTitle("未检测到拷贝漫画")
                .setMessage("设备上没有找到 " + TARGET_PACKAGE + "。\n\n"
                        + "本模块只对拷贝漫画生效，需要先装好它。\n"
                        + "装好后回到这里，点「打开拷贝漫画」即可。")
                .setPositiveButton("去应用市场搜索", (d, w) -> searchStore())
                .setNegativeButton("知道了", null)
                .show();
    }

    private void searchStore() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=copymanga")));
        } catch (ActivityNotFoundException | SecurityException e) {
            snack("没有可用的应用市场，请自行安装拷贝漫画");
        }
    }

    /** 逐个尝试常见的 LSPosed / Xposed 管理器包名。 */
    private void openManager() {
        PackageManager pm = getPackageManager();
        for (String pkg : MANAGER_PACKAGES) {
            Intent intent = pm.getLaunchIntentForPackage(pkg);
            if (intent == null) {
                continue;
            }
            try {
                startActivity(intent);
                return;
            } catch (Throwable ignored) {
                // 继续试下一个
            }
        }
        snack("没找到 LSPosed / Xposed 管理器，请在桌面手动打开");
    }

    private void copyPath() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            snack("剪贴板不可用");
            return;
        }
        cm.setPrimaryClip(ClipData.newPlainText("cmab_stop_path", KILL_SWITCH_PATH));
        snack("路径已复制");
    }

    /** 复制诊断信息：报 issue / 求助时直接粘贴。 */
    private void copyDiagnostics() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            snack("剪贴板不可用");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("模块：拷贝漫画去广告 ").append(ownVersion()).append('\n');
        sb.append("包名：").append(getPackageName()).append('\n');
        sb.append("设备：").append(android.os.Build.MANUFACTURER).append(' ')
                .append(android.os.Build.MODEL).append('\n');
        sb.append("系统：Android ").append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        sb.append("目标：").append(targetInfo == null ? "未安装" : "v"
                + (targetInfo.versionName == null ? "?" : targetInfo.versionName)
                + " (" + targetInfo.versionCode + ")").append('\n');
        sb.append("配置：ContentProvider ").append(ConfigClient.AUTHORITY)
                .append(" · ").append(configChannelText()).append('\n');
        sb.append("急停：").append(Boolean.TRUE.equals(switches.get("kill")) ? "开" : "关")
                .append('\n');
        String prefixes = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(ConfigProvider.KEY_EXTRA_PREFIXES, "");
        sb.append("自定义前缀：").append(countPrefixes(prefixes)).append(" 条\n");
        sb.append("统计：").append(statsReceived
                ? (statsViews + statsWindows + statsActivities + statsHosts) + " 次（本次运行）"
                : "未收到上报").append('\n');
        sb.append("开关：");
        for (Map.Entry<String, Boolean> e : switches.entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue() ? "1" : "0").append(' ');
        }
        cm.setPrimaryClip(ClipData.newPlainText("cmab_diag", sb.toString()));
        snack("诊断信息已复制，可直接粘贴到求助帖");
    }

    // ---------------------------------------------------------------- 工具

    @SuppressWarnings("deprecation")
    private PackageInfo targetPackageInfo() {
        try {
            return getPackageManager().getPackageInfo(TARGET_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private String ownVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return (info.versionName == null ? "?" : info.versionName) + " (" + info.versionCode + ")";
        } catch (PackageManager.NameNotFoundException e) {
            return "未知";
        }
    }

    /** 状态胶囊：按状态换底色与文字色（全部随皮肤解析）。 */
    private void styleChip(TextView chip, int state) {
        int bg;
        int fg;
        switch (state) {
            case STATE_ON:
                bg = R.attr.cmabChipOnBg;
                fg = R.attr.cmabChipOnFg;
                break;
            case STATE_WARN:
                bg = R.attr.cmabChipWarnBg;
                fg = R.attr.cmabChipWarnFg;
                break;
            case STATE_NEUTRAL:
                bg = R.attr.cmabChipNeutralBg;
                fg = R.attr.cmabChipNeutralFg;
                break;
            case STATE_OFF:
            default:
                bg = R.attr.cmabChipOffBg;
                fg = R.attr.cmabChipOffFg;
                break;
        }
        chip.setBackgroundTintList(ColorStateList.valueOf(Skin.color(this, bg, 0)));
        chip.setTextColor(Skin.color(this, fg, 0));
    }

    /**
     * 底部提示条。替代 Material 的 Snackbar —— 行为一致（淡入、2.2 秒后淡出、悬浮在底部），
     * 但不引入依赖。
     */
    private void snack(String message) {
        // 必须声明为 ViewGroup（addView / removeView 是它的方法）——根布局是 FrameLayout
        FrameLayout root = findViewById(R.id.root);
        if (root == null) {
            return;
        }
        refreshDiagState();
        TextView bar = new TextView(this);
        bar.setText(message);
        bar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        bar.setTextColor(getColor(R.color.md_inverse_on_surface));
        bar.setBackgroundResource(Skin.ref(this, R.attr.cmabSnackbarBg));
        int padH = dp(16);
        int padV = dp(14);
        bar.setPadding(padH, padV, padH, padV);
        bar.setAlpha(0f);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(dp(20), dp(20), dp(20), dp(28));
        root.addView(bar, lp);

        bar.animate().alpha(1f).setDuration(180).start();
        bar.postDelayed(() -> bar.animate().alpha(0f).setDuration(180)
                .withEndAction(() -> {
                    if (bar.getParent() == root) {
                        root.removeView(bar);
                    }
                }).start(), 2200);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
