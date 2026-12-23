package com.chunse.copymanga.adblock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * 配置的跨进程出口（跑在模块自己进程里，给 hook 侧读）。
 *
 * <p><b>为什么需要它：</b>开关由设置页（模块进程）写、由 hook（拷贝漫画进程）读，
 * 两个进程没有共享的 SharedPreferences。v1.8.0 用公共目录文件当中转，
 * 在 Android 11+ 分区存储下 hook 侧根本读不到（详见 {@link com.chunse.copymanga.adblock.util.ConfigClient}）。
 * ContentProvider 是唯一"无需任何权限、全版本一致"的跨进程通道。</p>
 *
 * <p><b>安全说明：</b>provider 是导出的，但<b>只读</b> —— 只响应 {@code call("get")}
 * 返回一包布尔开关，不提供 query/insert/update/delete。任何 App 都能读到这些开关值，
 * 但它们只是"要不要拦广告"的偏好，不涉及隐私，也无法通过本 provider 改写。</p>
 *
 * <p>写入侧在 {@link MainActivity}（SharedPreferences {@value #PREFS}），这里只负责读。</p>
 */
public final class ConfigProvider extends ContentProvider {

    /** 与 ConfigClient.AUTHORITY 保持一致。 */
    public static final String AUTHORITY = "com.chunse.copymanga.adblock.config";

    /** 设置页与 provider 共用的 SharedPreferences 文件名。 */
    public static final String PREFS = "cmab_switches";

    /** 自定义广告包名前缀（逗号/换行分隔的字符串）。 */
    public static final String KEY_EXTRA_PREFIXES = "extra_prefixes";

    @Override
    public boolean onCreate() {
        return true;
    }

    /**
     * 返回全量开关。键名与 {@code Config} 的运行时键一一对应。
     *
     * <p>默认值直接取自 {@link Config} 的编译期常量 —— 设置页没写过的键
     * （例如刚装完第一次读取）也能得到和 hook 侧一致的出厂值。</p>
     */
    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!"get".equals(method)) {
            return null;
        }
        Context ctx = getContext();
        if (ctx == null) {
            return null;
        }
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Bundle out = new Bundle();
        out.putBoolean("clean_views",
                sp.getBoolean("clean_views", Config.CLEAN_AD_VIEWS));
        out.putBoolean("hide_not_drop",
                sp.getBoolean("hide_not_drop", Config.HIDE_NOT_DROP));
        out.putBoolean("clean_views_by_id",
                sp.getBoolean("clean_views_by_id", Config.CLEAN_AD_VIEWS_BY_ID));
        out.putBoolean("close_windows",
                sp.getBoolean("close_windows", Config.CLOSE_AD_WINDOWS));
        out.putBoolean("close_activity",
                sp.getBoolean("close_activity", Config.CLOSE_AD_ACTIVITY));
        out.putBoolean("sweep_resumed",
                sp.getBoolean("sweep_resumed", Config.SWEEP_ON_ACTIVITY_RESUMED));
        out.putBoolean("block_hosts_webview",
                sp.getBoolean("block_hosts_webview", Config.BLOCK_AD_HOSTS_WEBVIEW));
        out.putBoolean("block_sdk_init",
                sp.getBoolean("block_sdk_init", Config.BLOCK_SDK_INIT));
        out.putBoolean("block_ad_load",
                sp.getBoolean("block_ad_load", Config.BLOCK_AD_LOAD));
        out.putBoolean("block_ad_show",
                sp.getBoolean("block_ad_show", Config.BLOCK_AD_SHOW));
        out.putBoolean("block_hosts_dns",
                sp.getBoolean("block_hosts_dns", Config.BLOCK_AD_HOSTS_DNS));
        out.putBoolean("block_deeplink",
                sp.getBoolean("block_deeplink", Config.BLOCK_AD_DEEPLINK));
        out.putBoolean("debug_log",
                sp.getBoolean("debug_log", Config.DEBUG_LOG));
        out.putBoolean("safe_mode",
                sp.getBoolean("safe_mode", Config.SAFE_MODE));
        out.putBoolean("kill", sp.getBoolean("kill", false));
        out.putString(KEY_EXTRA_PREFIXES,
                sp.getString(KEY_EXTRA_PREFIXES, ""));
        return out;
    }

    // ------------------------------------------------------------------
    // 以下全部不实现：本 provider 只读
    // ------------------------------------------------------------------

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only provider");
    }
}
