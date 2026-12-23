package com.chunse.copymanga.adblock.rules;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 广告特征库。
 *
 * <p><b>规则来源（不是拍脑袋写的）：</b>本文件里的包前缀、广告组件、资源 id 关键字，
 * 全部来自对 {@code com.copymanga.app} 3.0.9 真实 APK 的静态分析 ——
 * 解出 AndroidManifest 的全部组件、resources.arsc 的全部 2330 个资源 id，
 * 再用下面的分词规则跑过一遍，确认命中的都是真广告控件。</p>
 *
 * <p><b>关于 360 加固：</b>该 APK 的 dex 被 360 加固加密（{@code classes.dex} 只有 505 个字符串、
 * 4 个类定义，真实代码运行期才解密）。所以这里全部使用<b>名称匹配</b>，
 * 不依赖任何类的静态存在性 —— 解密前后都能正常工作。</p>
 */
public final class AdRules {

    private AdRules() {
    }

    // ===================== 一、永不动名单（最优先判定） =====================

    /**
     * 这些前缀下的类<b>永远不判定为广告</b>，优先级高于一切广告规则。
     *
     * <p>这是"不妨碍看漫画"的硬保证：漫画的渲染、Flutter 引擎、AndroidX 组件、
     * 360 加固壳自身，都不可能被本模块碰到。</p>
     */
    public static final String[] PROTECTED_CLASS_PREFIXES = {
            // Android / AndroidX / Kotlin 基础库
            "android.",
            "androidx.",
            "com.android.",
            "java.",
            "javax.",
            "kotlin.",
            "kotlinx.",
            "dalvik.",
            "org.chromium.",                 // 系统 WebView
            "com.google.android.material.",  // Material 组件
            // Flutter 运行时 —— 漫画正文就是它画的，绝对不碰
            "io.flutter.",
            // 360 加固壳
            "com.stub.",
            // Xposed 框架自身
            "io.github.libxposed.",
            "de.robv.android.xposed.",
    };

    /** 这些 View 是渲染载体，即使名字可疑也不删（保护阅读界面）。 */
    public static final String[] PROTECTED_VIEW_CLASSES = {
            "io.flutter.embedding.android.FlutterView",
            "io.flutter.embedding.android.FlutterSurfaceView",
            "io.flutter.embedding.android.FlutterImageView",
            "android.view.SurfaceView",
            "android.view.TextureView",
    };

    // ===================== 二、广告 SDK 包前缀 =====================
    // 命中即认为这个类属于广告 SDK（用于判定广告 View / 广告 Activity）

    public static final String[] SDK_PACKAGE_PREFIXES = {
            // ---------- 字节系：穿山甲 Pangle / GroMore ----------
            "com.bytedance.sdk.openadsdk",
            "com.bytedance.msdk",
            "com.bytedance.sdk.pangle",
            "com.pangle.",
            "com.bytedance.android.openliveplugin",  // 穿山甲直播落地页
            "com.byted.live",                        // 直播透明宿主 Activity
            "com.byazt",                             // 字节广告 SDK 的混淆包名（本 APK 实测存在）
            "com.bykv.",                             // ★ 穿山甲新 SDK 运行时混淆包（libttmplayer_lite/libavmdl_lite 内嵌 com/bykv/vk x30/x27）
            "com.byakv.",                            // ★ 穿山甲 ugen 组件混淆包（libtt_ugen_layout 内嵌 com/byakv/q x6）
            "com.volcengine.",                       // 火山引擎（字节广告风控 / 云广告）
            "com.ss.android.downloadlib",            // 字节下载器（广告落地页用）
            "com.ss.android.socialbase",             // 字节广告下载器（manifest 含 DownloadHandle 等 Activity）
            "com.ss.android.ugc.",                   // 穿山甲直播落地页的抖音代理组件（openliveplugin 配套）
            "com.ss.android.sdk",                    // 早期聚合 SDK

            // ---------- 腾讯优量汇 GDT ----------
            "com.qq.e",
            "com.tencent.gdt",
            "com.gdt.",

            // ---------- 快手联盟 ----------
            "com.kwad",

            // ---------- 百度联盟 ----------
            "com.baidu.mobads",
            "com.mobads",

            // ---------- OPPO / 欢太 ----------
            "com.opos.mobad",
            "com.opos.cmn.an.transactivity",
            "com.heytap.msp.mobad",
            "com.heytap.msp",

            // ---------- 荣耀广告 ----------
            "com.hihonor.adsdk",

            // ---------- 华为广告 ----------
            "com.huawei.hms.ads",
            "com.huawei.openalliance.ad",

            // ---------- 倍孜 BeiZi ----------
            "com.beizi.ad",
            "com.beizi.fusion",

            // ---------- 京东广告 ----------
            "com.jd.ad",

            // ---------- 亿帆 ----------
            "com.yfanads",

            // ---------- Mimo ----------
            "com.mimo",

            // ---------- 其他联盟 ----------
            "com.sigmob",
            "com.czhj.sdk",
            "com.mbridge",
            "com.mintegral",
            "com.google.android.gms.ads",
            "com.anythink",

            // ---------- ⚠ 被"搬迁"进 App 自己包名下的广告组件 ----------
            // 这几家在打包时把 SDK 组件改到了 com.copymanga.app.* 下以规避检查，
            // 所以必须显式列出，否则会漏杀。注意 openaliance 是 SDK 自己的拼写。
            "com.copymanga.app.com.huawei.openaliance.ad",
            "com.copymanga.app.kwad",
            "com.copymanga.app.openadsdk",
    };

    // ===================== 三、广告 View id 关键字 =====================
    // 分词后需与关键字**完全相等**才命中： "tv_ad_title" -> [tv,ad,title] 命中 "ad"
    // "badge" -> [badge] 不命中；"adapter" -> [adapter] 不命中；"header" -> [header] 不命中
    //
    // ⚠ 这里刻意**不含** "splash" / "banner" / "gg" 这三个通用词。
    // 实测它们会把 App 自己的界面卷进来：
    //   rl_splash_container / id_splash_container / fl_splash_video  -> App 启动页
    //   compliance_icon_banner / banner_text                         -> 合规提示条
    // 剔除后，本 APK 2330 个资源 id 的命中全部是真广告控件，零误伤。
    // 而被剔除的那部分（如 ksad_banner_* / mimo_splash_*）由其 View 的类名规则兜住。

    private static final Set<String> AD_ID_TOKENS = unmodifiableSet(
            "ad", "ads",
            "adview", "adlayout", "adcontainer", "adbanner", "adbox", "adslot",
            "splashad", "interstitial", "feedad", "nativead", "expressad",
            "advert", "advertise", "advertisement",
            "guanggao");

    // ===================== 四、拦截目标类 =====================

    /** 广告 SDK 里"加载"类方法名。 */
    public static final Set<String> LOAD_METHODS = unmodifiableSet(
            "load", "loadAd", "loadAds", "loadSplashAd", "loadSplashAds",
            "loadFeedAd", "loadFeedAds", "loadNativeAd", "loadNativeAds",
            "loadBannerAd", "loadRewardVideoAd", "loadFullScreenVideoAd",
            "loadInteractionExpressAd", "loadInteractionAd", "loadExpressAd",
            "loadInterstitialAd", "loadRewardedAd", "loadRewardedInterstitialAd",
            "loadFullScreenAds", "fetchAdOnly", "fetchFullScreenAd",
            "preLoad", "preload", "loadWithBid", "loadByBid");

    /** 广告 SDK 里"展示"类方法名。 */
    public static final Set<String> SHOW_METHODS = unmodifiableSet(
            "show", "showAd", "showAds", "showSplashAd", "showRewardVideoAd",
            "showFullScreenAd", "showAsPopupWindow", "showInterstitialAd", "showRewardedAd");

    /** 广告 SDK 里"初始化"类方法名。 */
    public static final Set<String> INIT_METHODS = unmodifiableSet(
            "init", "initSDK", "initialize", "initialise", "start",
            "startWithAppId", "initWith", "preInit", "setUp", "setup");

    /** 初始化拦截的目标类（静态入口 / 单例入口）。不存在会被静默跳过。 */
    public static final String[] INIT_TARGET_CLASSES = {
            "com.bytedance.sdk.openadsdk.TTAdSdk",
            "com.bytedance.sdk.openadsdk.TTAdManager",
            "com.bytedance.msdk.api.v2.GMMediationAdSdk",
            "com.bytedance.msdk.api.v2.GMAdSDK",
            "com.qq.e.comm.managers.GDTADManager",
            "com.qq.e.comm.managers.GDTAdSdk",
            "com.kwad.sdk.api.KsAdSDKManager",
            "com.kwad.sdk.KsAdSDKImpl",
            "com.mbridge.msdk.out.MBridgeSDK",
            "com.mbridge.msdk.out.MBridgeSDKImpl",
            "com.sigmob.windad.WindAds",
            "com.google.android.gms.ads.MobileAds",
            "com.google.android.gms.ads.MobileAdsInitializer",
            "com.anythink.core.api.ATSDK",
            "com.huawei.hms.ads.HwAds",
    };

    /** 加载/展示拦截的目标类（必须是具体类）。 */
    public static final String[] LOAD_TARGET_CLASSES = {
            "com.bytedance.sdk.openadsdk.TTAdNativeImpl",
            "com.bytedance.sdk.openadsdk.TTNativeExpressAdImpl",
            "com.bytedance.sdk.openadsdk.SplashAdView",
            "com.qq.e.ads.splash.SplashAD",
            "com.qq.e.ads.interstitial2.UnifiedInterstitialAD",
            "com.qq.e.ads.banner2.UnifiedBannerView",
            "com.qq.e.ads.nativ.NativeUnifiedAD",
            "com.qq.e.ads.nativ.NativeExpressAD",
            "com.qq.e.ads.rewardvideo.RewardVideoAD",
            "com.qq.e.ads.cfg.VideoOption",
            "com.kwad.sdk.api.KsSplashScreenAd",
            "com.kwad.sdk.api.KsFullScreenVideoAd",
            "com.kwad.sdk.api.KsInterstitialAd",
            "com.baidu.mobads.sdk.api.SplashAd",
            "com.baidu.mobads.sdk.api.ExpressInterstitialAd",
            "com.baidu.mobads.sdk.api.BaiduNativeManager",
            "com.baidu.mobads.sdk.api.FeedNativeView",
            "com.mbridge.msdk.newout.RewardVideoAd",
            "com.mbridge.msdk.newinterstitial.out.NewInterstitialAd",
            "com.mbridge.msdk.out.MBBannerView",
            "com.mbridge.msdk.out.MBNativeAdvancedView",
            "com.sigmob.windad.Splash.WindSplashAd",
            "com.sigmob.windad.interstitial.WindInterstitialAd",
            "com.sigmob.windad.rewardVideo.WindRewardAd",
            "com.google.android.gms.ads.AdView",
            "com.google.android.gms.ads.interstitial.InterstitialAd",
            "com.google.android.gms.ads.rewarded.RewardedAd",
            "com.google.android.gms.ads.appopen.AppOpenAd",
            "com.huawei.hms.ads.banner.BannerView",
            "com.huawei.hms.ads.splash.SplashView",
            "com.huawei.hms.ads.interstitial.InterstitialAd",
            "com.anythink.splashad.api.ATSplashAd",
            "com.anythink.interstitial.api.ATInterstitial",
            "com.anythink.rewardvideo.api.ATRewardVideoAd",
            "com.anythink.banner.api.ATBannerView",
    };

    /** 自检用：日志里报告这些类是否存在。 */
    public static final String[] PROBE_CLASSES = {
            "com.bytedance.sdk.openadsdk.TTAdSdk",
            "com.bykv.vk.openadsdk.TTAdSdk",         // 穿山甲新运行时混淆包的入口
            "com.bytedance.msdk.api.v2.GMMediationAdSdk",
            "com.byazt.qde.Stub_Standard_Activity",
            "com.qq.e.comm.managers.GDTADManager",
            "com.qq.e.ads.splash.SplashAD",
            "com.kwad.sdk.api.KsAdSDKManager",
            "com.baidu.mobads.sdk.api.SplashAd",
            "com.opos.mobad.activity.AdActivity",
            "com.beizi.ad.v2.activity.BeiZiNewInterstitialActivity",
            "com.jd.ad.sdk.bl.adinteraction.deeplink.JADTransparentActivity",
            "com.hihonor.adsdk.interstitial.InterstitialActivity",
            "com.yfanads.android.core.act.YFInterstitialActivity",
            "com.huawei.openalliance.ad.activity.PPSLauncherActivity",
            "com.sigmob.windad.WindAds",
            "com.mbridge.msdk.out.MBridgeSDK",
            "com.google.android.gms.ads.MobileAds",
            "com.anythink.core.api.ATSDK",
    };

    /** 加固壳特征类：用来在日志里识别环境。 */
    public static final String[] SHELL_CLASSES = {
            "com.stub.StubApp",                          // 360 加固
            "com.secneo.apkwrapper.ApplicationWrapper",  // 梆梆
            "s.h.e.l.l.S",                               // 爱加密
            "com.wrapper.proxyapplication.WrapperProxyApplication",
    };

    // ===================== 五、广告域名 =====================

    public static final String[] AD_HOSTS = {
            "pangolin-sdk-toutiao.com", "pangolin-sdk-toutiao-b.com",
            "adsdk.toutiao.com", "ad.toutiao.com", "pangolin.snssdk.com",
            "pangle.io", "gromore.cn", "ads.toutiao.com",
            "v.gdt.qq.com", "pgdt.gtimg.cn", "e.qq.com", "adx.qq.com", "ads.qq.com", "gdt.qq.com",
            "adkwai.com", "ad.kuaishou.com", "kuaishouad.com",
            "mobads.baidu.com", "cpro.baidu.com", "pos.baidu.com", "ubmcmm.baidustatic.com",
            "sigmob.com", "sigmob.cn", "sigmobbid.com",
            "mbridge.com", "mintegral.com",
            "toponad.com", "topon.cc",
            "googleads.g.doubleclick.net", "pagead2.googlesyndication.com",
            "pubads.g.doubleclick.net", "ads.google.com",
            "ad.hicloud.com", "ads.huawei.com",
            "beizi.biz", "beiziad.com",                         // 倍孜
            "adx.jd.com", "jad.jd.com",                         // 京东
            "yfanads.com", "yfanad.com",                        // 亿帆
            "honorads.com", "hihonor.com",                      // 荣耀
    };

    // ===================== 六、判定函数 =====================

    /** 类是否属于"永不动"范围（最高优先级）。 */
    public static boolean isProtectedClass(String className) {
        if (className == null || className.isEmpty()) {
            return false;
        }
        for (String prefix : PROTECTED_CLASS_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 类名是否命中某一条前缀（保护名单优先，永不为广告）。 */
    private static boolean matchesAdPrefix(String className) {
        if (className == null || className.isEmpty()) {
            return false;
        }
        // 保护名单优先：Flutter / AndroidX / 加固壳 永远不会被判为广告
        if (isProtectedClass(className)) {
            return false;
        }
        for (String prefix : SDK_PACKAGE_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        // 用户在设置页加的自定义前缀（新 SDK 出现时不用等模块更新）
        for (String prefix : EXTRA_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 用户自定义的广告包名前缀（v1.9.0）。
     *
     * <p>由 {@code ConfigClient} 在配置快照里 {@code extra_prefixes} 变化时调用。
     * 解析很保守：去空白、丢空项、上限 64 条、单条上限 128 字符 ——
     * 这段字符串来自本机设置页，但仍按不可信输入处理。</p>
     */
    private static volatile String[] EXTRA_PREFIXES = new String[0];

    /**
     * 类名判定的缓存。热路径（addView / 弹窗内容扫描）会反复判同一个类，
     * 前缀匹配虽快，缓存掉更稳。规则变化时整体换一个新的 ClassValue 即可作废。
     */
    private static volatile ClassValue<Boolean> AD_CLASS_CACHE = newClassValue();

    private static ClassValue<Boolean> newClassValue() {
        return new ClassValue<Boolean>() {
            @Override
            protected Boolean computeValue(Class<?> type) {
                // 渲染载体先保护掉，再走广告类名判定
                if (isProtectedView(type)) {
                    return Boolean.FALSE;
                }
                return Boolean.valueOf(matchesAdPrefix(type.getName()));
            }
        };
    }

    /** 带缓存的「类是否属于广告 SDK」。替代直接调 {@link #isAdClass(String)}。 */
    public static boolean isAdClassCached(Class<?> type) {
        if (type == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(AD_CLASS_CACHE.get(type));
        } catch (Throwable t) {
            return isAdClass(type.getName());
        }
    }

    /** 更新自定义前缀；同时作废类名判定缓存。 */
    public static void setExtraPrefixes(String csv) {
        String[] parsed = parsePrefixes(csv);
        EXTRA_PREFIXES = parsed;
        AD_CLASS_CACHE = newClassValue();
    }

    /** 当前自定义前缀条数（诊断信息用）。 */
    public static int extraPrefixCount() {
        return EXTRA_PREFIXES.length;
    }

    private static String[] parsePrefixes(String csv) {
        if (csv == null || csv.trim().isEmpty()) {
            return new String[0];
        }
        String[] parts = csv.split("[,\\s]+");
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String p : parts) {
            String s = p.trim();
            if (s.isEmpty() || s.length() > 128) {
                continue;
            }
            // 包名前缀要以点分层，拒绝明显不是包名的输入
            if (!s.matches("[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)*")) {
                continue;
            }
            out.add(s);
            if (out.size() >= 64) {
                break;
            }
        }
        return out.toArray(new String[0]);
    }

    /** 类名是否属于广告 SDK。 */
    public static boolean isAdClass(String className) {
        return matchesAdPrefix(className);
    }

    /** 是否是渲染载体 View（即使名字可疑也不删）。 */
    public static boolean isProtectedView(Class<?> type) {
        if (type == null) {
            return false;
        }
        Class<?> c = type;
        while (c != null) {
            String name = c.getName();
            for (String p : PROTECTED_VIEW_CLASSES) {
                if (p.equals(name)) {
                    return true;
                }
            }
            c = c.getSuperclass();
        }
        return false;
    }

    /**
     * 是否是广告 Activity。
     *
     * <p>两个条件同时满足：类属于广告 SDK 包 + 名字带页面语义。
     * App 自己的 MainActivity 在 {@code com.copymanga.app} 下，不可能被命中。</p>
     */
    public static boolean isAdActivity(String className) {
        if (!isAdClass(className)) {
            return false;
        }
        String simple = className.substring(className.lastIndexOf('.') + 1);
        return simple.endsWith("Activity")
                || simple.endsWith("Page")
                || simple.endsWith("Dialog")
                || simple.contains("Landing")
                || simple.contains("Transparent")
                || simple.contains("Delegate");
    }

    /** 域名是否命中广告黑名单（含子域匹配）。 */
    public static boolean isBlockedHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        for (String blocked : AD_HOSTS) {
            if (h.equals(blocked) || h.endsWith("." + blocked)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 根据资源 id 名猜是不是广告容器。
     * 拆分规则：下划线 / 连字符 / 点 / 驼峰，全部转小写后按 token 精确匹配。
     */
    public static boolean isAdViewIdName(String entryName) {
        if (entryName == null || entryName.isEmpty()) {
            return false;
        }
        String separated = entryName
                .replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replaceAll("([A-Z]+)([A-Z][a-z])", "$1_$2")
                .toLowerCase(Locale.ROOT)
                .replace('-', '_')
                .replace('.', '_');

        for (String token : separated.split("_")) {
            if (!token.isEmpty() && AD_ID_TOKENS.contains(token)) {
                return true;
            }
        }
        return false;
    }

    // ===================== 七、小工具 =====================

    private static Set<String> unmodifiableSet(String... values) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }

    /** 方法返回类型的零值。吞掉原方法时用它兜底。 */
    public static Object defaultValue(Class<?> type) {
        if (type == null || type == void.class || !type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == char.class) {
            return (char) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        return null;
    }
}
