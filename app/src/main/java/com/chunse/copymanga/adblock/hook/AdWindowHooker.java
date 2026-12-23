package com.chunse.copymanga.adblock.hook;

import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupWindow;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.KillSwitch;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;

/**
 * 弹窗层：处理以「窗口」形式出现的广告（插屏、激励视频弹窗、互动广告、悬浮广告）。
 *
 * <p><b>为什么必须有这一层（v1.3.0 新增）：</b>插屏类广告不是普通 View，
 * 而是一个独立的 {@link Dialog} / {@link PopupWindow} 窗口，它自带一层<b>窗口级遮罩</b>
 * （dim，由系统按 {@code dimAmount} 绘制）。v1.2.0 只把窗口里的广告内容设成 {@code GONE}，
 * 弹窗窗口和遮罩依然存在 —— 用户看到的就是
 * 「屏幕上多了一层阴影、里面什么都没有、也没有关闭按钮、卡在那里出不去」。
 * 正确做法是<b>把整个窗口 dismiss 掉</b>，遮罩随之消失。</p>
 *
 * <p><b>判定规则（避免误关 App 自己的弹窗）：</b>只有两种情况才 dismiss：</p>
 * <ol>
 *     <li>弹窗类名本身属于广告 SDK（{@code AdRules.isAdClass}）—— SDK 自己的广告弹窗；</li>
 *     <li>弹窗内容里确实存在广告 View（类名或 id 名命中），<b>并且</b>遮掉广告后
 *         窗口里已经没有任何可见内容（只剩空壳）—— 这才是"纯广告窗口"。</li>
 * </ol>
 * <p>App 自己的弹窗（更新提示、登录、确认框）不含广告 View，第 2 条不成立，不会被关；
 * 「App 弹窗 + 底部广告位」这种混合情况里，广告被隐藏、弹窗保留。</p>
 */
public final class AdWindowHooker {

    /** 判定窗口内容时最多访问的层级 / 节点数。 */
    private static final int MAX_DEPTH = 6;
    private static final int MAX_NODES = 600;

    private AdWindowHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        hookDialog(module, cl);
        hookPopupWindow(module, cl);
    }

    // ------------------------------------------------------------------
    // Dialog
    // ------------------------------------------------------------------

    private static void hookDialog(AdBlockModule module, ClassLoader cl) {
        Class<?> dialogClass = Reflect.findClass("android.app.Dialog", cl);
        if (dialogClass == null) {
            module.e("[window] android.app.Dialog not found", null);
            return;
        }
        Method show = Reflect.findMethod(dialogClass, "show");
        if (show == null) {
            module.e("[window] Dialog#show not found", null);
            return;
        }
        try {
            show.setAccessible(true);
            module.hookMethod(show, XposedInterface.PRIORITY_DEFAULT,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object result = chain.proceed();
                            try {
                                Object self = chain.getThisObject();
                                if (self instanceof Dialog) {
                                    handleDialog(module, (Dialog) self);
                                }
                            } catch (Throwable t) {
                                module.e("[window] dialog judge failed", t);
                            }
                            return result;
                        }
                    });
            module.d("[window] Dialog#show hooked");
        } catch (Throwable t) {
            module.e("[window] hook Dialog#show failed", t);
        }
    }

    private static void handleDialog(AdBlockModule module, Dialog dialog) {
        if (!Config.closeAdWindows() || KillSwitch.isOff()) {
            return;
        }

        // 1) SDK 自己的广告弹窗：直接关
        if (AdRules.isAdClassCached(dialog.getClass())) {
            closeDialog(module, dialog, "sdk-dialog");
            return;
        }

        // 2) App 自己的弹窗：只有「内容里有广告」且「遮掉后什么都没剩」才关
        View decor;
        try {
            decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
        } catch (Throwable t) {
            return;
        }
        if (decor == null) {
            return;
        }
        if (!containsAd(module, decor)) {
            return; // 里面没广告，绝对不动
        }
        if (hasVisibleContent(decor)) {
            // 还有正常内容（例如「App 弹窗 + 底部广告位」），只隐藏广告、保留弹窗
            return;
        }
        closeDialog(module, dialog, "empty-ad-dialog");
    }

    private static void closeDialog(AdBlockModule module, Dialog dialog, String why) {
        module.d("[window] dismiss dialog (" + why + "): " + dialog.getClass().getName());
        Stats.windowClosed();
        try {
            dialog.dismiss();
        } catch (Throwable t) {
            module.e("[window] dialog dismiss failed", t);
        }
    }

    // ------------------------------------------------------------------
    // PopupWindow
    // ------------------------------------------------------------------

    private static void hookPopupWindow(AdBlockModule module, ClassLoader cl) {
        Class<?> popupClass = Reflect.findClass("android.widget.PopupWindow", cl);
        if (popupClass == null) {
            return;
        }
        hookPopupMethod(module, popupClass, "showAtLocation",
                View.class, int.class, int.class, int.class);
        hookPopupMethod(module, popupClass, "showAsDropDown", View.class);
    }

    private static void hookPopupMethod(AdBlockModule module, Class<?> popupClass,
                                        String name, Class<?>... params) {
        Method m = Reflect.findMethod(popupClass, name, params);
        if (m == null) {
            return;
        }
        try {
            m.setAccessible(true);
            module.hookMethod(m, XposedInterface.PRIORITY_DEFAULT,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            Object result = chain.proceed();
                            try {
                                Object self = chain.getThisObject();
                                if (self instanceof PopupWindow) {
                                    handlePopup(module, (PopupWindow) self);
                                }
                            } catch (Throwable t) {
                                module.e("[window] popup judge failed", t);
                            }
                            return result;
                        }
                    });
            module.d("[window] PopupWindow#" + name + " hooked");
        } catch (Throwable t) {
            module.e("[window] hook PopupWindow#" + name + " failed", t);
        }
    }

    private static void handlePopup(AdBlockModule module, PopupWindow popup) {
        if (!Config.closeAdWindows()) {
            return;
        }
        View content;
        try {
            content = popup.getContentView();
        } catch (Throwable t) {
            return;
        }
        if (content == null) {
            return;
        }
        if (KillSwitch.isOff()) {
            return;
        }
        boolean adClass = AdRules.isAdClassCached(content.getClass());
        boolean adInside = containsAd(module, content);
        if (!adClass && !adInside) {
            return;
        }
        if (!adClass && hasVisibleContent(content)) {
            return; // 混合内容，保留弹窗
        }
        module.d("[window] dismiss popup: " + content.getClass().getName());
        Stats.windowClosed();
        try {
            popup.dismiss();
        } catch (Throwable t) {
            module.e("[window] popup dismiss failed", t);
        }
    }

    // ------------------------------------------------------------------
    // 判定工具
    // ------------------------------------------------------------------

    /** 子树里是否存在广告 View（类名命中广告 SDK，或 id 名分词命中广告关键字）。 */
    private static boolean containsAd(AdBlockModule module, View root) {
        int[] budget = {MAX_NODES};
        return containsAd(module, root, 0, budget);
    }

    private static boolean containsAd(AdBlockModule module, View view, int depth, int[] budget) {
        if (view == null || depth > MAX_DEPTH || budget[0] <= 0) {
            return false;
        }
        budget[0]--;
        // 渲染载体整棵跳过（Flutter 内容绝不参与判定）
        if (AdRules.isProtectedView(view.getClass())) {
            return false;
        }
        try {
            if (ViewAdHooker.isAdView(module, view)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsAd(module, group.getChildAt(i), depth + 1, budget)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 子树里是否还有「可见的内容」。
     *
     * <p>递归到叶子：可见的非容器 View（TextView / ImageView / Button ...）算内容；
     * 可见但所有子节点都不可见的纯容器不算内容 —— 这正是"广告被隐藏后剩下的空壳"。</p>
     */
    private static boolean hasVisibleContent(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (!(view instanceof ViewGroup)) {
            return true; // 可见的叶子 View = 有内容
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (hasVisibleContent(group.getChildAt(i))) {
                return true;
            }
        }
        return false;
    }
}
