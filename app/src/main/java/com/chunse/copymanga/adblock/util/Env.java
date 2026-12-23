package com.chunse.copymanga.adblock.util;

import android.content.Context;

/**
 * 目标 App 的 Application Context 持有者。
 *
 * <p><b>为什么需要它：</b>hook 代码运行在拷贝漫画的进程里，但 libxposed 的生命周期回调
 * （{@code onPackageReady} 等）不提供 Context。而运行期配置读取（{@link ConfigClient}）
 * 与统计上报（{@link Stats}）都需要 Context 才能拿到 ContentResolver / 发广播。</p>
 *
 * <p>获取时机：第一个 Activity 的 {@code onCreate}（{@code AdActivityHooker} 里
 * {@link #attach}），必要时兜底用 View 的 context（{@code ViewAdHooker}）。
 * 只保存 Application Context，不持有 Activity，无泄漏风险。</p>
 */
public final class Env {

    private static volatile Context app;

    private Env() {
    }

    /** 保存 Application Context。重复调用无副作用（先到者胜）。 */
    public static void attach(Context ctx) {
        if (ctx == null || app != null) {
            return;
        }
        Context a = ctx.getApplicationContext();
        app = a == null ? ctx : a;
    }

    /** 可能为 null（第一个 Activity 还没创建时）。 */
    public static Context context() {
        return app;
    }
}
