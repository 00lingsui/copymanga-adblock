package com.chunse.copymanga.adblock.hook;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseIntArray;
import android.view.View;
import android.view.ViewGroup;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Env;
import com.chunse.copymanga.adblock.util.KillSwitch;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 主力手段：视图层清理。
 *
 * <p>原理：所有 View 最终都要经过 {@code ViewGroup.addView(View, int, LayoutParams)} 进入视图树
 * （1 参、2 参、LayoutParams 几个重载内部都会走到这个 3 参版本）。在这一层判断
 * 「这个 View 是不是广告」，是就吞掉不加入 —— 广告从来没被绘制过。</p>
 *
 * <p><b>安全设计（针对 360 加固 + Flutter 的 App 专门加固过）：</b></p>
 * <ol>
 *     <li><b>fail-open</b>：hook 内部任何异常都 {@code chain.proceed()}，
 *         绝不因为模块自身出错而让一个正常 View 消失。
 *         这是必须的 —— {@code addView} 返回 void，PROTECTIVE 模式下的默认返回值是 null，
 *         如果异常逃逸出去，视图就会被静默丢弃。</li>
 *     <li><b>渲染载体保护</b>：{@code FlutterView} / {@code SurfaceView} / {@code TextureView}
 *         一律放过。漫画正文由 Flutter 引擎绘制，本模块在结构上无法触及。</li>
 *     <li>判定只用「类名属于广告 SDK」+「id 名分词命中广告关键字」两条，都不改动回调时序。</li>
 * </ol>
 */
public final class ViewAdHooker {

    /** 两次兜底扫描的延迟（毫秒）。 */
    private static final long[] SWEEP_DELAYS = {300L, 1200L};

    /** 单次扫描最多访问多少个节点。 */
    private static final int SWEEP_NODE_BUDGET = 3000;

    /**
     * 类是否属于广告 SDK 的判定已移入 {@link AdRules#isAdClassCached(Class)}
     * （ClassValue 缓存 + 自定义前缀变化时自动作废），这里直接复用。
     */

    /** 资源 id -> 是否广告容器。0 = 未知，1 = 否，2 = 是。 */
    private static final SparseIntArray ID_CACHE = new SparseIntArray();
    private static final Object ID_CACHE_LOCK = new Object();
    private static final int ID_UNKNOWN = 0;
    private static final int ID_NO = 1;
    private static final int ID_YES = 2;

    /** 已经扫描过的 Activity，避免同一个页面反复全树遍历。 */
    private static final Map<Activity, Boolean> SWEPT =
            Collections.synchronizedMap(new WeakHashMap<Activity, Boolean>());

    private ViewAdHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        Class<?> viewGroupClass = Reflect.findClass("android.view.ViewGroup", cl);
        if (viewGroupClass == null) {
            module.e("ViewGroup not found, view-layer cleaning disabled", null);
            return;
        }
        java.lang.reflect.Method addView = Reflect.findMethod(viewGroupClass, "addView",
                View.class, int.class, ViewGroup.LayoutParams.class);
        if (addView == null) {
            module.e("ViewGroup#addView not found, view-layer cleaning disabled", null);
            return;
        }

        try {
            addView.setAccessible(true);
            module.hookMethod(addView, io.github.libxposed.api.XposedInterface.PRIORITY_HIGHEST,
                    new io.github.libxposed.api.XposedInterface.Hooker() {
                        @Override
                        public Object intercept(io.github.libxposed.api.XposedInterface.Chain chain)
                                throws Throwable {
                            // fail-open：模块自身出错时，一定要让视图正常加入
                            try {
                                Object child = chain.getArg(0);
                                if (Env.context() == null && child instanceof View) {
                                    // 兜底：第一个 Activity 还没建到时的 context 来源
                                    Env.attach(((View) child).getContext());
                                }
                                if (child instanceof View
                                        && Config.cleanAdViews()
                                        && !AdRules.isProtectedView(child.getClass())
                                        && isAdView(module, (View) child)) {
                                    View adView = (View) child;
                                    if (Config.hideNotDrop()) {
                                        // ★ 安全模式：照常入树，只隐藏。
                                        // SDK/Flutter 桥接持有的引用、getParent()、回调全部成立，
                                        // 不会因为 View 缺席而空指针（v1.1.x 闪退的根因）。
                                        if (adView.getVisibility() != View.GONE) {
                                            adView.setVisibility(View.GONE);
                                        }
                                        Stats.viewHidden();
                                        module.d("[view] hide " + adView.getClass().getName()
                                                + " (id=" + idNameOf(adView) + ")");
                                    } else {
                                        // 激进旧模式：不 proceed，View 根本没进视图树
                                        Stats.viewHidden();
                                        module.d("[view] drop " + adView.getClass().getName()
                                                + " (id=" + idNameOf(adView) + ")");
                                        return null;
                                    }
                                }
                            } catch (Throwable t) {
                                // 静默降级：记录一次，然后照常放行
                                module.e("[view] judge failed, proceed anyway", t);
                            }
                            return chain.proceed();
                        }
                    });
            module.d("[view] ViewGroup#addView hooked (id-matching=" + Config.cleanAdViewsById() + ")");
        } catch (Throwable t) {
            module.e("hook ViewGroup#addView failed", t);
        }
    }

    // ------------------------------------------------------------------
    // 判定
    // ------------------------------------------------------------------

    public static boolean isAdView(AdBlockModule module, View view) {
        if (view == null) {
            return false;
        }
        // 急停开关：设置页开关（或 legacy 文件）开着则整个模块静默
        try {
            if (KillSwitch.isOff()) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        if (AdRules.isProtectedView(view.getClass())) {
            return false;
        }
        if (AdRules.isAdClassCached(view.getClass())) {
            return true;
        }
        if (!Config.cleanAdViewsById()) {
            return false;
        }
        int id = view.getId();
        if (id == View.NO_ID) {
            return false;
        }

        synchronized (ID_CACHE_LOCK) {
            int cached = ID_CACHE.get(id, ID_UNKNOWN);
            if (cached == ID_YES) {
                return true;
            }
            if (cached == ID_NO) {
                return false;
            }
        }

        boolean result = false;
        try {
            String entry = view.getResources().getResourceEntryName(id);
            result = AdRules.isAdViewIdName(entry);
        } catch (Throwable ignored) {
            // id 不是资源 id（运行时生成的），直接放过
        }

        synchronized (ID_CACHE_LOCK) {
            ID_CACHE.put(id, result ? ID_YES : ID_NO);
        }
        return result;
    }

    private static String idNameOf(View view) {
        try {
            int id = view.getId();
            return id == View.NO_ID ? "-" : view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return "?";
        }
    }

    // ------------------------------------------------------------------
    // 兜底扫描：处理「hook 安装之前就已经加进视图树」的广告
    // ------------------------------------------------------------------

    /** 在 Activity 可见后延迟扫几遍视图树。同一个 Activity 只扫一次。 */
    public static void scheduleSweep(AdBlockModule module, Activity activity) {
        if (!Config.sweepOnActivityResumed() || activity == null) {
            return;
        }
        if (SWEPT.put(activity, Boolean.TRUE) != null) {
            return; // 扫过了
        }
        View decor;
        try {
            decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        } catch (Throwable ignored) {
            return;
        }
        if (decor == null) {
            return;
        }

        Handler handler = new Handler(Looper.getMainLooper());
        for (long delay : SWEEP_DELAYS) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        int hidden = sweep(module, decor, new int[]{SWEEP_NODE_BUDGET});
                        if (hidden > 0) {
                            module.d("[sweep] hid " + hidden + " ad view(s) in "
                                    + activity.getClass().getName());
                        }
                    } catch (Throwable t) {
                        module.e("[sweep] failed", t);
                    }
                }
            }, delay);
        }
    }

    /**
     * 递归隐藏广告 View，返回本次新隐藏的数量。budget[0] 为剩余可访问节点数。
     *
     * <p>v1.2.0 起<b>只设 GONE，绝不 removeView</b>：
     * 把已入树的 View 摘掉同样会让持有它的 SDK/桥接代码空指针，
     * 和"不入树"是同一类风险。</p>
     */
    public static int sweep(AdBlockModule module, View root, int[] budget) {
        if (root == null || budget[0] <= 0) {
            return 0;
        }
        budget[0]--;
        if (!(root instanceof ViewGroup)) {
            return 0;
        }
        ViewGroup group = (ViewGroup) root;
        int hidden = 0;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            if (budget[0] <= 0) {
                break;
            }
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            if (AdRules.isProtectedView(child.getClass())) {
                continue;
            }
            if (isAdView(module, child)) {
                if (child.getVisibility() != View.GONE) {
                    try {
                        child.setVisibility(View.GONE);
                        hidden++;
                        module.d("[sweep] hide " + child.getClass().getName()
                                + " (id=" + idNameOf(child) + ")");
                    } catch (Throwable t) {
                        module.e("[sweep] setVisibility failed", t);
                    }
                }
            } else {
                hidden += sweep(module, child, budget);
            }
        }
        Stats.sweepHidden(hidden);
        return hidden;
    }
}
