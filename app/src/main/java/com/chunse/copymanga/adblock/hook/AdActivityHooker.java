package com.chunse.copymanga.adblock.hook;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Env;
import com.chunse.copymanga.adblock.util.KillSwitch;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;

/**
 * 处理「广告 SDK 自己拉起的整页广告」——插屏、激励视频、开屏落地页、下载引导页。
 *
 * <p>这类广告在实现上都是广告 SDK 包里的一个 Activity
 * （例如 {@code com.qq.e.ads.PortraitADActivity}、{@code com.kwad.sdk.api.proxy.app.KsRewardVideoActivity}），
 * 所以只要 hook 框架的 {@code Activity#onCreate}，判断当前 Activity 的类名是否属于广告 SDK，
 * 是就让它在创建完成后立刻 finish 掉。</p>
 *
 * <p>之所以先 {@code proceed()} 再 {@code finish()}，而不是直接不执行 onCreate：
 * 直接跳过会让 Activity 的字段全是 null，后续 onStart/onResume 反而容易崩。</p>
 *
 * <p>App 自己的 {@code com.copymanga.app.MainActivity} 不在任何广告包前缀下，
 * 结构上不可能被关闭。</p>
 *
 * <p><b>v1.9.0 起这个 hook 还兼任三件杂务</b>（在第一个 Activity onCreate 时各做一次）：</p>
 * <ol>
 *     <li>{@link Env#attach}：保存 App Context，供配置读取与统计上报使用；</li>
 *     <li>注册一个<b>只收统计请求</b>的导出 receiver，供设置页拉取实时计数；</li>
 *     <li>{@link Stats#start()}：启动定期上报线程。</li>
 * </ol>
 */
public final class AdActivityHooker {

    /** 只打一次启动时间线，用来量模块自身在冷启动里占了多少时间。 */
    private static final AtomicBoolean FIRST_RESUME = new AtomicBoolean(false);

    /** 杂务（context / receiver / 统计线程）只做一次。 */
    private static final AtomicBoolean BOOTSTRAPPED = new AtomicBoolean(false);

    private AdActivityHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        Class<?> activityClass = Reflect.findClass("android.app.Activity", cl);
        if (activityClass == null) {
            module.e("android.app.Activity not found", null);
            return;
        }

        hookOnCreate(module, activityClass);
        hookOnResume(module, activityClass);
    }

    // ------------------------------------------------------------------
    // 启动杂务
    // ------------------------------------------------------------------

    /**
     * 保存 Context、注册统计请求 receiver、启动统计线程。
     *
     * <p>receiver 只认 {@link Stats#ACTION_REQ_STATS}，且只回一包计数 ——
     * 不暴露任何可改写模块行为的能力。Android 13+ 必须显式声明
     * {@code RECEIVER_EXPORTED}（发送方是另一个 App），更低版本默认就是导出的。</p>
     */
    private static void bootstrap(AdBlockModule module, Activity activity) {
        if (!BOOTSTRAPPED.compareAndSet(false, true)) {
            return;
        }
        try {
            Env.attach(activity);
            KillSwitch.prewarm(activity);

            final Context ctx = Env.context();
            if (ctx != null) {
                IntentFilter filter = new IntentFilter(Stats.ACTION_REQ_STATS);
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        try {
                            Stats.publish(context);
                        } catch (Throwable ignored) {
                        }
                    }
                };
                if (Build.VERSION.SDK_INT >= 33) {
                    // API 33+ 必须显式声明导出属性；4 参 int 重载不存在，用 3 参版
                    ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
                } else {
                    ctx.registerReceiver(receiver, filter);
                }
                module.d("[stats] request-receiver registered");
            }
            Stats.start();
        } catch (Throwable t) {
            // 杂务失败不影响拦截主逻辑；放行下次重试
            BOOTSTRAPPED.set(false);
            module.e("[bootstrap] failed", t);
        }
    }

    // ------------------------------------------------------------------
    // Activity#onCreate：关闭整页广告 + 启动杂务
    // ------------------------------------------------------------------

    private static void hookOnCreate(AdBlockModule module, Class<?> activityClass) {
        Method onCreate = Reflect.findMethod(activityClass, "onCreate", Bundle.class);
        if (onCreate == null) {
            module.e("Activity#onCreate not found", null);
            return;
        }
        try {
            onCreate.setAccessible(true);
            module.hookMethod(onCreate, XposedInterface.PRIORITY_HIGHEST,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object self = chain.getThisObject();
                            if (self instanceof Activity) {
                                bootstrap(module, (Activity) self);
                            }
                            boolean ad = false;
                            try {
                                ad = self instanceof Activity
                                        && Config.closeAdActivity()
                                        && AdRules.isAdActivity(self.getClass().getName());
                                // 双保险：App 自身入口 Activity 无论如何不碰
                                if (ad && self instanceof Activity && "com.copymanga.app.MainActivity"
                                        .equals(self.getClass().getName())) {
                                    ad = false;
                                }
                                // 急停开关：设置页开关 / legacy 文件开着则整个模块静默
                                if (ad && self instanceof Activity
                                        && KillSwitch.isOff()) {
                                    module.d("[activity] kill-switch on, skip closing "
                                            + self.getClass().getName());
                                    ad = false;
                                }
                            } catch (Throwable t) {
                                module.e("[activity] judge failed", t);
                            }

                            Object result = chain.proceed();

                            if (ad) {
                                Activity activity = (Activity) self;
                                module.d("[activity] closing ad activity: "
                                        + activity.getClass().getName());
                                Stats.activityClosed();
                                try {
                                    activity.finish();
                                } catch (Throwable t) {
                                    module.e("[activity] finish failed", t);
                                }
                            }
                            return result;
                        }
                    });
            module.d("[activity] Activity#onCreate hooked");
        } catch (Throwable t) {
            module.e("hook Activity#onCreate failed", t);
        }
    }

    /**
     * 这个 hook 承担两件事：
     * <ol>
     *     <li>触发延迟自检（加固解密完成后才有意义的 SDK 探测）；</li>
     *     <li>触发布局层的兜底扫描，处理「hook 安装之前就已经进树」的广告 View。</li>
     * </ol>
     * 两者都在运行期开关的控制下，关掉即静默（自检还会顺带更新统计里的 SDK 计数）。
     */
    private static void hookOnResume(AdBlockModule module, Class<?> activityClass) {
        Method onResume = Reflect.findMethod(activityClass, "onResume");
        if (onResume == null) {
            module.e("Activity#onResume not found", null);
            return;
        }
        try {
            onResume.setAccessible(true);
            module.hookMethod(onResume, XposedInterface.PRIORITY_DEFAULT,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object result = chain.proceed();
                            try {
                                Object self = chain.getThisObject();
                                if (self instanceof Activity) {
                                    if (FIRST_RESUME.compareAndSet(false, true)) {
                                        module.d("[timeline] 首个 Activity onResume @ "
                                                + SystemClock.uptimeMillis()
                                                + "ms（进程启动起算）: "
                                                + self.getClass().getName());
                                    }
                                    Probe.reportLazily(module, (Activity) self);
                                    if (Config.sweepOnActivityResumed()) {
                                        ViewAdHooker.scheduleSweep(module, (Activity) self);
                                    }
                                }
                            } catch (Throwable t) {
                                module.e("[activity] post-resume work failed", t);
                            }
                            return result;
                        }
                    });
            module.d("[activity] Activity#onResume hooked (probe + view sweep)");
        } catch (Throwable t) {
            module.e("hook Activity#onResume failed", t);
        }
    }
}
