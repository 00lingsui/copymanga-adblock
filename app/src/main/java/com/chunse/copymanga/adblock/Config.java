package com.chunse.copymanga.adblock;

import com.chunse.copymanga.adblock.util.ConfigClient;

/**
 * 模块开关。常量是「出厂默认值」，运行期以设置页为准。
 *
 * <p><b>关于目标 App（com.copymanga.app 3.0.9）的两条实测结论：</b></p>
 * <ol>
 *     <li><b>360 加固</b>：{@code AndroidManifest} 里 Application 是 {@code com.stub.StubApp}，
 *         {@code classes.dex} 只有 505 个字符串 / 4 个类定义 —— 真实代码被加密，
 *         运行期才由 {@code libjiagu} 解密。所以本模块<b>全部使用名称匹配</b>，
 *         不依赖任何类在静态期存在。</li>
 *     <li><b>Flutter 应用</b>：{@code libflutter.so} + {@code libapp.so}，
 *         漫画正文、书架、阅读器全部由 Flutter 引擎绘制在一个 Surface 上，
 *         不是 Android View。因此视图层 hook <b>在结构上无法触及漫画内容</b>。</li>
 * </ol>
 *
 * <p><b>运行时开关（v1.9.0）：</b>除 {@link #MAIN_PROCESS_ONLY} 外所有图层都能在设置页
 * 直接拨，值经 {@link com.chunse.copymanga.adblock.ConfigProvider} 跨进程下发，
 * 由 {@link ConfigClient} 读取（带 0.8 秒缓存 + fail-open）。<b>拨完约 1 秒生效，
 * 不需要重启拷贝漫画</b>；拷贝漫画没在运行时下次打开自动应用。</p>
 *
 * <p><b>安全模式</b>（{@link #SAFE_MODE}）现在也是运行期开关：开启后按语义强制暂停
 * id 名匹配、兜底扫描与全部激进层，只留「类名匹配 + 广告 Activity 关闭」。
 * 编译期常量只充当「设置页从没写过这个键」时的出厂值。</p>
 */
public final class Config {

    private Config() {
    }

    /**
     * 安全模式（出厂默认关闭）。开启后只保留：
     * <ul>
     *     <li>广告 View 的<b>类名匹配</b>（包前缀命中，零误伤）</li>
     *     <li>广告 Activity 自动关闭</li>
     * </ul>
     * 暂停：id 名匹配、视图树兜底扫描、WebView / DNS / SDK 初始化 / 加载 / 跳转拦截。
     *
     * <p>排查"是不是模块影响了 App"时，先在设置页打开它。</p>
     */
    public static final boolean SAFE_MODE = false;

    /** 输出详细日志到 LSPosed 日志（排查/适配新版本时打开）。 */
    public static final boolean DEBUG_LOG = true;

    /** 只挂主进程，不挂 :push / :remote 之类子进程。 */
    public static final boolean MAIN_PROCESS_ONLY = true;

    // ===================== 默认开启的图层 =====================

    /** 视图层清理：拦截 ViewGroup.addView，广告 View 直接不加入视图树。 */
    public static final boolean CLEAN_AD_VIEWS = true;

    /**
     * ★ 命中广告后的处理方式（v1.2.0 起默认隐藏而非吞掉）。
     *
     * <p><b>true（默认，推荐）</b>：View 照常加入视图树，但立刻设为 {@code GONE} ——
     * 广告不可见、不占布局空间，但 SDK 与 App 持有的引用、getParent()、attach 回调
     * 全部成立。v1.1.x 的"不加入视图树"方式在真机上会导致
     * SDK/Flutter 桥接代码拿着已注册的引用操作一个从未入树的 View（getParent()==null），
     * 进详情页时直接空指针闪退 —— 这就是"点漫画就闪退"的根因。</p>
     *
     * <p><b>false（激进旧模式）</b>：View 从未入树。仅当 GONE 方式仍出现广告闪现时使用。</p>
     */
    public static final boolean HIDE_NOT_DROP = true;

    /**
     * 额外按 View 的 id 名猜广告容器。
     *
     * <p>分词后与关键字<b>完全相等</b>才命中。关键字表刻意剔除了
     * {@code splash} / {@code banner} / {@code gg} 三个通用词 ——
     * 实测它们会把 App 自己的界面卷进来：
     * {@code rl_splash_container} / {@code id_splash_container} / {@code fl_splash_video}（启动页）、
     * {@code compliance_icon_banner} / {@code banner_text}（合规提示条）。</p>
     *
     * <p>剔除后，本 APK 的 2330 个资源 id 中命中 409 个，<b>全部是真广告控件</b>；
     * 被剔除的那部分（如 {@code ksad_banner_*} / {@code mimo_splash_*}）
     * 由其 View 的类名规则兜住。</p>
     *
     * <p>万一某个界面仍然丢了控件，把它关掉即可 —— 那时只剩"类名属于广告 SDK"这一条强规则。</p>
     */
    public static final boolean CLEAN_AD_VIEWS_BY_ID = true;

    /** 广告 Activity（插屏/激励视频/开屏落地页）自动 finish。 */
    public static final boolean CLOSE_AD_ACTIVITY = true;

    /**
     * ★ 广告弹窗自动关闭（v1.3.0 新增，务必保持开启）。
     *
     * <p>插屏 / 激励视频这类广告是以 {@code Dialog} / {@code PopupWindow} <b>窗口</b>形式弹出的，
     * 窗口自带一层系统遮罩（dim）。v1.2.0 只把窗口里的广告内容设成 {@code GONE}，
     * 结果窗口和遮罩留着 —— 表现为「屏幕多了一层阴影、里面什么都没有、没有关闭按钮、卡住」。</p>
     *
     * <p>开启后：SDK 自己的广告弹窗直接 dismiss；
     * App 自己的弹窗只在「内含广告」且「遮掉广告后只剩空壳」时才 dismiss
     * （所以更新提示、登录框、以及「弹窗 + 底部广告位」都不会被误关）。</p>
     */
    public static final boolean CLOSE_AD_WINDOWS = true;

    /** Activity 可见后再扫一遍视图树，兜住「hook 安装之前就已经加进去」的广告 View。 */
    public static final boolean SWEEP_ON_ACTIVITY_RESUMED = true;

    /** WebView 加载已知广告域名时直接拦截。 */
    public static final boolean BLOCK_AD_HOSTS_WEBVIEW = true;

    // ===================== 激进模式（默认关闭） =====================

    /**
     * 拦截广告 SDK 初始化（穿山甲 TTAdSdk.init、优量汇 GDTADManager.initWith、
     * 快手 KsAdSDKManager.init、Mintegral MBridgeSDK.init ...）。
     *
     * <p><b>在 360 加固 + Flutter 的 App 上不建议打开</b>：SDK 实例为 null 时
     * 加固壳或 Flutter 侧的空指针会让 App 直接闪退。</p>
     */
    public static final boolean BLOCK_SDK_INIT = false;

    /**
     * 拦截广告对象加载与展示（load* / show* / fetchAdOnly ...）。
     * show 被吞掉后，某些 App 的「等回调再进主页」逻辑会卡住。
     */
    public static final boolean BLOCK_AD_LOAD = false;

    /** 是否在 BLOCK_AD_LOAD 里一并吞掉 show()/showAd() 之类展示方法。 */
    public static final boolean BLOCK_AD_SHOW = false;

    /**
     * 域名层拦截（Hook InetAddress.getAllByName，命中广告域名返回 127.0.0.1）。
     * 对使用 HTTPDNS 自建解析的 App 无效，且会引入少量连接超时。默认关闭。
     */
    public static final boolean BLOCK_AD_HOSTS_DNS = false;

    /** 拦截跳转到应用市场/广告落地页（market:// 等），容易误伤正常跳转。默认关闭。 */
    public static final boolean BLOCK_AD_DEEPLINK = false;

    // ===================== 运行时读取层 =====================
    // 设置页写 SharedPreferences -> ConfigProvider -> ConfigClient（0.8s 缓存）。
    // 读不到一律回落到上面的编译期默认值（fail-open）。

    /** 原样读取（不被安全模式影响）。 */
    private static boolean raw(String key, boolean def) {
        return ConfigClient.getBool(key, def);
    }

    /** 安全模式语义层：安全模式开启时强制视为关闭。 */
    private static boolean gated(String key, boolean def) {
        return !safeMode() && raw(key, def);
    }

    /** 急停：整个模块静默（设置页开关，或 legacy 文件，见 KillSwitch）。 */
    public static boolean killed() {
        return raw("kill", false);
    }

    public static boolean safeMode() {
        return raw("safe_mode", SAFE_MODE);
    }

    public static boolean cleanAdViews() {
        return raw("clean_views", CLEAN_AD_VIEWS);
    }

    public static boolean hideNotDrop() {
        return raw("hide_not_drop", HIDE_NOT_DROP);
    }

    public static boolean cleanAdViewsById() {
        return gated("clean_views_by_id", CLEAN_AD_VIEWS_BY_ID);
    }

    public static boolean closeAdActivity() {
        return raw("close_activity", CLOSE_AD_ACTIVITY);
    }

    public static boolean closeAdWindows() {
        return raw("close_windows", CLOSE_AD_WINDOWS);
    }

    public static boolean sweepOnActivityResumed() {
        return gated("sweep_resumed", SWEEP_ON_ACTIVITY_RESUMED);
    }

    public static boolean blockAdHostsWebview() {
        return gated("block_hosts_webview", BLOCK_AD_HOSTS_WEBVIEW);
    }

    public static boolean blockSdkInit() {
        return gated("block_sdk_init", BLOCK_SDK_INIT);
    }

    public static boolean blockAdLoad() {
        return gated("block_ad_load", BLOCK_AD_LOAD);
    }

    public static boolean blockAdShow() {
        return gated("block_ad_show", BLOCK_AD_SHOW);
    }

    public static boolean blockAdHostsDns() {
        return gated("block_hosts_dns", BLOCK_AD_HOSTS_DNS);
    }

    public static boolean blockAdDeeplink() {
        return gated("block_deeplink", BLOCK_AD_DEEPLINK);
    }

    public static boolean debugLog() {
        return raw("debug_log", DEBUG_LOG);
    }

    /** 自定义广告包名前缀（逗号 / 换行分隔），目前只在日志与诊断里展示。 */
    public static String extraPrefixes() {
        return ConfigClient.getString("extra_prefixes", "");
    }
}
