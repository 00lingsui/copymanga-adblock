package com.chunse.copymanga.adblock;

import android.util.Log;

import com.chunse.copymanga.adblock.hook.AdActivityHooker;
import com.chunse.copymanga.adblock.hook.AdLoadHooker;
import com.chunse.copymanga.adblock.hook.AdWindowHooker;
import com.chunse.copymanga.adblock.hook.DnsBlockHooker;
import com.chunse.copymanga.adblock.hook.Probe;
import com.chunse.copymanga.adblock.hook.SdkInitHooker;
import com.chunse.copymanga.adblock.hook.ViewAdHooker;
import com.chunse.copymanga.adblock.hook.WebViewAdHooker;

import java.lang.reflect.Executable;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam;
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

/**
 * 模块入口。基于 libxposed 现代 API（API 102）。
 *
 * <p>模块只在 scope.list 声明的 {@link #TARGET_PACKAGE} 进程里被加载。</p>
 */
public final class AdBlockModule extends XposedModule {

    /** 目标 App：拷贝漫画。 */
    public static final String TARGET_PACKAGE = "com.copymanga.app";

    public static final String TAG = "CopyMangaAdBlock";

    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);

    private volatile String processName = "";
    private volatile ClassLoader appClassLoader;
    private volatile boolean mainProcess = true;

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
        d("onModuleLoaded: process=" + processName);
    }

    /**
     * 用 onPackageReady 而不是 onPackageLoaded：
     * 它在所有 API 等级都会被调用，并且能拿到 App 真正使用（可能被 AppComponentFactory 替换过）的 ClassLoader。
     */
    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!TARGET_PACKAGE.equals(param.getPackageName())) {
            return;
        }
        appClassLoader = param.getClassLoader();
        mainProcess = processName == null
                || processName.isEmpty()
                || TARGET_PACKAGE.equals(processName);

        if (!mainProcess && Config.MAIN_PROCESS_ONLY) {
            d("skip sub process: " + processName);
            return;
        }
        installHooks("package-ready");
    }

    // ------------------------------------------------------------------
    // API 102 热重载：不重启 App 也能换新代码
    // ------------------------------------------------------------------

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        if (appClassLoader == null) {
            // 没在目标 App 里安装过 hook，没必要热重载
            return false;
        }
        try {
            // 把 App 的 ClassLoader 交给下一代代码：它是框架创建的，不属于模块 ClassLoader，可以安全传递
            param.setSavedInstanceState(appClassLoader);
            d("onHotReloading: handing over classloader");
            return true;
        } catch (Throwable t) {
            e("onHotReloading failed", t);
            return false;
        }
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        processName = param.getProcessName();
        // 先摘掉旧一代的 hook（默认实现也是这么做的）
        try {
            param.getOldHookHandles().forEach(XposedInterface.HookHandle::unhook);
        } catch (Throwable t) {
            e("unhook old handles failed", t);
        }
        Object state = param.getSavedInstanceState();
        if (state instanceof ClassLoader) {
            appClassLoader = (ClassLoader) state;
            INSTALLED.set(false);
            installHooks("hot-reload");
        } else {
            d("onHotReloaded: classloader not handed over, module idle until process restart");
        }
    }

    // ------------------------------------------------------------------
    // 安装
    // ------------------------------------------------------------------

    private void installHooks(String reason) {
        if (!INSTALLED.compareAndSet(false, true)) {
            d("hooks already installed, skip (" + reason + ")");
            return;
        }
        ClassLoader cl = appClassLoader;
        d("========== install hooks [" + reason + "] cl=" + cl + " ==========");

        // ⚠ 本 App 是 360 加固 + Flutter。安全模式（运行期开关）一键暂停全部激进层。
        if (Config.safeMode()) {
            d("safe_mode 已开启：只做「广告 View 类名匹配」+「广告 Activity 关闭」");
        }

        // v1.9.0 起：所有层一律常驻安装，是否生效由每个 intercept 里的 Config 运行时值决定。
        // 这样设置页拨任何开关都是「约 1 秒生效」，不需要重启拷贝漫画。
        // 各 intercept 全部 fail-open：层被关掉时等价于没有这个 hook。
        SdkInitHooker.install(this, cl);
        AdLoadHooker.install(this, cl);
        AdActivityHooker.install(this, cl);
        // 弹窗层：插屏/激励视频这类「窗口广告」必须整个 dismiss，否则会留下遮罩把人卡住
        AdWindowHooker.install(this, cl);
        ViewAdHooker.install(this, cl);
        WebViewAdHooker.install(this, cl);
        DnsBlockHooker.install(this, cl);

        // 注意：这里**不**探测广告 SDK。
        // 360 加固的 dex 此刻还没解密，探测结果必然是空，见 Probe 的注释。
        // 探测被推迟到第一个 Activity 可见时（AdActivityHooker#hookOnResume -> Probe.reportLazily）。
        d("========== install done ==========");
    }

    // ------------------------------------------------------------------
    // 给各 Hooker 用的公共设施
    // ------------------------------------------------------------------

    /** 统一用 PROTECTIVE 模式：hook 里抛异常只会被记录，不会把 App 带崩。 */
    public XposedInterface.HookHandle hookMethod(Executable target, int priority,
                                                 XposedInterface.Hooker hooker) {
        return hook(target)
                .setPriority(priority)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker);
    }

    public ClassLoader appClassLoader() {
        return appClassLoader;
    }

    /** 目标包名，给自检日志用。 */
    public String targetPackageName() {
        return TARGET_PACKAGE;
    }

    public boolean isMainProcess() {
        return mainProcess;
    }

    public void d(String msg) {
        if (Config.debugLog()) {
            log(Log.INFO, TAG, msg);
        }
    }

    public void e(String msg, Throwable t) {
        log(Log.ERROR, TAG, msg, t);
    }
}
