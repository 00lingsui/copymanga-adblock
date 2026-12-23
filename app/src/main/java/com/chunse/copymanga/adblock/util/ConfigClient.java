package com.chunse.copymanga.adblock.util;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

import com.chunse.copymanga.adblock.rules.AdRules;

/**
 * 运行期配置的读取端（跑在拷贝漫画进程里）。
 *
 * <p><b>为什么走 ContentProvider：</b>v1.8.0 把开关写在 {@code /sdcard/Download/cmab_config.txt}，
 * 由 hook 侧直接 File 读。这个方案在 Android 11+ 的分区存储下<b>读不到</b>
 * （非媒体文件走原始路径需要 MANAGE_EXTERNAL_STORAGE），Android 10 及以下也要求
 * 拷贝漫画自己持有存储权限 —— 结果是开关在设置页里拨得动、实际完全不生效。</p>
 *
 * <p>改成：设置页把开关写进<b>自己进程</b>的 SharedPreferences，并通过导出的只读
 * {@link com.chunse.copymanga.adblock.ConfigProvider} 提供出来；本类用
 * {@link ContentResolver#call} 拉取。全程不需要任何存储权限，全 Android 版本一致。</p>
 *
 * <p><b>性能：</b>{@code ViewGroup#addView} 是热路径，因此带 TTL 缓存：
 * 一次拉取到的 Bundle 快照在 {@link #TTL_MS} 内直接复用，最坏情况是开关旧 0.8 秒
 * （对用户就是"即时生效"）。连续拉取失败时按次数退避，避免热路径上反复跨进程失败。</p>
 *
 * <p><b>安全：</b>任何异常都吞掉并回落到编译期默认值（fail-open）——
 * 模块绝不能因为读不到配置就改变行为或崩溃。</p>
 *
 * <p><b>可观测性：</b>fail-open 的代价是"开关静默失效时用户毫无知觉"。
 * 因此这里统计 {@link #channelLoads()} / {@link #channelFailures()}，
 * 由 {@link Stats} 的统计广播带回设置页的诊断卡 ——
 * 通道异常时会明确显示"连续失败 N 次，开关可能不生效"，而不是假装正常。</p>
 */
public final class ConfigClient {

    /** 与 ConfigProvider 的 android:authorities 保持一致。 */
    public static final String AUTHORITY = "com.chunse.copymanga.adblock.config";

    private static final Uri CONFIG_URI = Uri.parse("content://" + AUTHORITY);

    /** 快照复用窗口。热路径上最坏"旧 0.8 秒"。 */
    private static final long TTL_MS = 800L;

    /** Bundle 快照。null = 还没拉到过。 */
    private static volatile Bundle snapshot;

    private static volatile long lastLoad;

    /** 连续失败次数，用于退避。 */
    private static volatile int failures;

    /** 成功拉取次数（诊断用：0 = 还从没读到过配置）。 */
    private static volatile int loads;

    /** 已经下发给 AdRules 的自定义前缀（变化时才重建匹配缓存）。 */
    private static volatile String appliedPrefixes;

    private ConfigClient() {
    }

    /** 读一个开关。拉取不到 / 键不存在时返回 {@code def}。 */
    public static boolean getBool(String key, boolean def) {
        try {
            Bundle b = snapshot();
            return b == null ? def : b.getBoolean(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    /** 读一个字符串配置（目前只有自定义前缀）。 */
    public static String getString(String key, String def) {
        try {
            Bundle b = snapshot();
            if (b == null) {
                return def;
            }
            String v = b.getString(key, null);
            return v == null ? def : v;
        } catch (Throwable t) {
            return def;
        }
    }

    // ------------------------------------------------------------------
    // 诊断：通道健康度（由 Stats 广播带回设置页）
    // ------------------------------------------------------------------

    /** 成功拉取次数。0 = 目标进程还从没读到过配置（刚启动 / 模块没触发过读取）。 */
    public static int channelLoads() {
        return loads;
    }

    /**
     * 当前连续失败次数。
     *
     * <p>{@code loads > 0 && failures > 0} = 曾经读到过、现在读不到
     * （典型原因：模块进程被系统干掉、ROM 限制了跨进程 provider 访问），
     * 此时开关已静默回落默认值，诊断卡会显示异常。</p>
     */
    public static int channelFailures() {
        return failures;
    }

    // ------------------------------------------------------------------

    private static Bundle snapshot() {
        Bundle cached = snapshot;
        long now = System.currentTimeMillis();
        if (cached != null) {
            long window = TTL_MS + Math.min(failures, 8) * TTL_MS;
            if (now - lastLoad < window) {
                return cached;
            }
        }
        Bundle fresh = load();
        lastLoad = now;
        if (fresh != null) {
            snapshot = fresh;
            failures = 0;
            loads++;
            applyPrefixes(fresh);
            return fresh;
        }
        failures++;
        // 拉取失败：继续用旧快照；从没拉到过就返回 null，调用方回落默认值
        return cached;
    }

    /** 自定义前缀变化时刷新 AdRules 的匹配结构（并清掉类名判定缓存）。 */
    private static void applyPrefixes(Bundle fresh) {
        try {
            String p = fresh.getString("extra_prefixes", "");
            if (p == null) {
                p = "";
            }
            if (!p.equals(appliedPrefixes)) {
                appliedPrefixes = p;
                AdRules.setExtraPrefixes(p);
            }
        } catch (Throwable ignored) {
            // 规则刷新失败不影响开关读取
        }
    }

    private static Bundle load() {
        Context ctx = Env.context();
        if (ctx == null) {
            return null;
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            if (cr == null) {
                return null;
            }
            return cr.call(CONFIG_URI, "get", null, null);
        } catch (Throwable t) {
            // 进程没起来 / provider 被禁 / ROM 限制：都静默失败
            return null;
        }
    }
}
