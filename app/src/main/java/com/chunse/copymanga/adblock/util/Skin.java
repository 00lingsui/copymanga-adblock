package com.chunse.copymanga.adblock.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;

import com.chunse.copymanga.adblock.R;

/**
 * 皮肤解析器（v1.10.0 双皮肤：MD3E / MIUIX）。
 *
 * <p><b>设计：</b>布局与代码只引用 {@code ?attr/cmabXxx}（见 res/values/attrs.xml），
 * 两套主题各自给这些属性赋不同值；本类负责在运行期把属性解析成具体的
 * drawable 资源 id / 颜色值，并按偏好选出当前主题 id。</p>
 *
 * <p><b>切换：</b>{@link #set} 写偏好后由调用方重新 {@code setTheme} 并重建视图
 * （v1.10.2 起改为原地换肤，不再 {@code recreate()}，避免系统 Activity 过场的缩放动画）。</p>
 *
 * <p><b>偏好存放：</b>与开关同一个 SharedPreferences（{@code cmab_switches}）。
 * {@code ui_style} 键不影响 hook 侧 —— 皮肤只修饰设置页，不改变任何拦截行为。</p>
 */
public final class Skin {

    /** Material 3 Expressive：高饱和品牌蓝、tonal 色面、大圆角、全胶囊（默认）。 */
    public static final String STYLE_MD3E = "md3e";

    /** MIUIX：灰底白卡、HyperOS 蓝强调、圆角方形徽章、圆角矩形按钮。 */
    public static final String STYLE_MIUIX = "miuix";

    private static final String PREFS = "cmab_switches";
    private static final String KEY_UI_STYLE = "ui_style";

    private Skin() {
    }

    /** 当前皮肤；读取异常时回落 MD3E。 */
    public static String current(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String s = sp.getString(KEY_UI_STYLE, STYLE_MD3E);
            return STYLE_MIUIX.equals(s) ? STYLE_MIUIX : STYLE_MD3E;
        } catch (Throwable t) {
            return STYLE_MD3E;
        }
    }

    public static boolean isMiuiX(Context ctx) {
        return STYLE_MIUIX.equals(current(ctx));
    }

    /** 当前皮肤对应的主题资源 id（在 setContentView 之前 setTheme）。 */
    public static int themeStyle(Context ctx) {
        return isMiuiX(ctx)
                ? R.style.Theme_CopyMangaAdBlock_MiuiX
                : R.style.Theme_CopyMangaAdBlock;
    }

    /** 写入皮肤偏好（调用方负责重新 setTheme 并重建视图）。 */
    public static void set(Context ctx, String style) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_UI_STYLE, style).apply();
        } catch (Throwable ignored) {
            // 写不进去就当没切过，保持原皮肤
        }
    }

    // ------------------------------------------------------------------
    // 属性解析
    // ------------------------------------------------------------------

    /**
     * 解析 {@code ?attr} 得到 drawable 资源 id；解析不到返回 0（调用方按「无背景」处理）。
     *
     * <p>主题里颜色/引用类属性一律写成 {@code @color/xxx} / {@code @drawable/xxx}
     * （见 themes.xml 的约定），因此这里统一走 resourceId。</p>
     */
    public static int ref(Context ctx, int attr) {
        try {
            TypedValue tv = new TypedValue();
            if (ctx.getTheme().resolveAttribute(attr, tv, true) && tv.resourceId != 0) {
                return tv.resourceId;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 解析 {@code ?attr} 得到颜色值；解析不到回落 {@code fallback}。 */
    public static int color(Context ctx, int attr, int fallback) {
        try {
            TypedValue tv = new TypedValue();
            if (ctx.getTheme().resolveAttribute(attr, tv, true)) {
                if (tv.resourceId != 0) {
                    return ctx.getColor(tv.resourceId);
                }
                // 主题里直接写字面量颜色的兜底（TYPE_FIRST_COLOR 是隐藏常量，
                // 这里用四个公开的 TYPE_INT_COLOR_* 逐一判断）
                if (tv.type == TypedValue.TYPE_INT_COLOR_ARGB8
                        || tv.type == TypedValue.TYPE_INT_COLOR_RGB8
                        || tv.type == TypedValue.TYPE_INT_COLOR_ARGB4
                        || tv.type == TypedValue.TYPE_INT_COLOR_RGB4) {
                    return tv.data;
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }
}
