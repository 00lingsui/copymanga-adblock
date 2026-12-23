package com.chunse.copymanga.adblock.hook;

import android.net.Uri;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.Config;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Reflect;
import com.chunse.copymanga.adblock.util.Stats;

import java.lang.reflect.Method;
import java.util.Map;

import io.github.libxposed.api.XposedInterface;

/**
 * WebView 层的广告域名拦截。
 *
 * <p>H5 / 落地页广告、以及部分 App 用 WebView 承载的信息流广告，都会走 {@code WebView.loadUrl}。
 * 命中黑名单域名就直接不加载。</p>
 *
 * <p>只拦已知广告域名，正文内容域名不受影响。</p>
 */
public final class WebViewAdHooker {

    private WebViewAdHooker() {
    }

    public static void install(AdBlockModule module, ClassLoader cl) {
        Class<?> webViewClass = Reflect.findClass("android.webkit.WebView", cl);
        if (webViewClass == null) {
            return;
        }

        int hooked = 0;
        hooked += hook(module, webViewClass, "loadUrl", new Class<?>[]{String.class});
        hooked += hook(module, webViewClass, "loadUrl", new Class<?>[]{String.class, Map.class});
        module.d("[webview] " + hooked + " loadUrl method(s) hooked");
    }

    private static int hook(AdBlockModule module, Class<?> webViewClass,
                            String name, Class<?>[] params) {
        Method method = Reflect.findMethod(webViewClass, name, params);
        if (method == null) {
            return 0;
        }
        try {
            method.setAccessible(true);
            module.hookMethod(method, XposedInterface.PRIORITY_HIGHEST,
                    new XposedInterface.Hooker() {
                        @Override
                        public Object intercept(XposedInterface.Chain chain) throws Throwable {
                            // fail-open：模块自身出错时，一定要让页面正常加载
                            try {
                                if (!Config.blockAdHostsWebview()) {
                                    return chain.proceed();
                                }
                                Object first = chain.getArg(0);
                                if (first instanceof String) {
                                    String url = (String) first;
                                    String host = hostOf(url);
                                    if (AdRules.isBlockedHost(host)) {
                                        Stats.hostBlocked();
                                        module.d("[webview] blocked " + host + " <= " + shorten(url));
                                        return null;
                                    }
                                }
                            } catch (Throwable t) {
                                module.e("[webview] judge failed, load anyway", t);
                            }
                            return chain.proceed();
                        }
                    });
            return 1;
        } catch (Throwable t) {
            module.e("hook WebView#" + name + " failed", t);
            return 0;
        }
    }

    static String hostOf(String url) {
        if (url == null) {
            return null;
        }
        try {
            return Uri.parse(url).getHost();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String shorten(String url) {
        return url.length() <= 90 ? url : url.substring(0, 90) + "...";
    }
}
