package com.chunse.copymanga.adblock.hook;

import android.app.Activity;
import android.os.Build;
import android.os.SystemClock;

import com.chunse.copymanga.adblock.AdBlockModule;
import com.chunse.copymanga.adblock.rules.AdRules;
import com.chunse.copymanga.adblock.util.Reflect;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 环境自检 + 广告 SDK 探测。
 *
 * <p><b>为什么要延迟到界面出现后才探测：</b>拷贝漫画用 360 加固，
 * {@code classes.dex} 里只有壳代码（实测仅 505 个字符串 / 4 个类定义），
 * 真实类要等 {@code libjiagu} 在运行期解密并塞进自建 ClassLoader 之后才存在。
 * 如果在 {@code onPackageReady} 里探测，所有广告 SDK 都会报"不存在"，日志毫无价值。</p>
 *
 * <p>所以这里改成：等第一次 {@code Activity#onResume} 之后，
 * 用<b>那个 Activity 自己的 ClassLoader</b> 去探测 —— 此时加固已完成解密。</p>
 *
 * <p><b>v1.5.0 的启动期优化：</b>探测本身是"连续查几十个类名"的动作，
 * 在加固环境下每个不存在的类都要让壳的 ClassLoader 在多个 dex 里翻一遍，
 * 累加起来是可观的时间。之前这段代码是<b>同步跑在 UI 线程</b>的
 * （由 {@code Activity#onResume} 的 hook 直接调用），恰好卡在冷启动首帧之前，
 * 会直接加长开屏白屏。现在改为丢到独立后台线程执行，UI 线程只做一次 CAS。</p>
 */
public final class Probe {

    private static final AtomicBoolean DONE = new AtomicBoolean(false);
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static final AtomicInteger ATTEMPTS = new AtomicInteger(0);

    /** 最多探测几轮（加固解密可能需要一点时间）。 */
    private static final int MAX_ATTEMPTS = 3;

    /** 最近一轮探测到的广告 SDK 入口数；-1 = 还没探测过（统计上报用）。 */
    private static volatile int lastFound = -1;

    private Probe() {
    }

    /** 最近探测到的广告 SDK 入口数；-1 = 还没探测过。 */
    public static int lastSdkFound() {
        return lastFound;
    }

    /**
     * 由 {@link AdActivityHooker} 在 Activity 可见时调用。
     *
     * <p><b>这个方法在 UI 线程上只做几个原子操作就返回</b>，真正的类查找在后台线程。</p>
     */
    public static void reportLazily(AdBlockModule module, Activity activity) {
        if (!module.isMainProcess() || DONE.get()) {
            return;
        }
        ClassLoader cl;
        try {
            cl = activity.getClassLoader();
        } catch (Throwable t) {
            cl = module.appClassLoader();
        }
        if (cl == null) {
            return;
        }
        // 同一时刻只允许一轮在跑，避免每个 Activity 都起一个线程
        if (!IN_FLIGHT.compareAndSet(false, true)) {
            return;
        }
        final ClassLoader loader = cl;
        try {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        runProbe(module, loader);
                    } catch (Throwable t2) {
                        try {
                            module.e("[probe] failed", t2);
                        } catch (Throwable ignored) {
                        }
                    } finally {
                        IN_FLIGHT.set(false);
                    }
                }
            }, "cmab-probe");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t3) {
            IN_FLIGHT.set(false);
        }
    }

    private static void runProbe(AdBlockModule module, ClassLoader cl) {
        long t0 = SystemClock.uptimeMillis();
        int present = countPresent(cl);
        long cost = SystemClock.uptimeMillis() - t0;

        // 加固还没解密完：一个都找不到，等下一次 Activity 再试
        if (present == 0 && ATTEMPTS.incrementAndGet() < MAX_ATTEMPTS) {
            module.d("[probe] round " + ATTEMPTS.get() + " found 0 SDK ("
                    + cost + "ms), retry on next resume");
            return;
        }
        if (!DONE.compareAndSet(false, true)) {
            return;
        }
        lastFound = present;
        report(module, cl, present, cost);
    }

    private static int countPresent(ClassLoader cl) {
        int present = 0;
        for (String name : AdRules.PROBE_CLASSES) {
            if (Reflect.findClass(name, cl) != null) {
                present++;
            }
        }
        return present;
    }

    private static void report(AdBlockModule module, ClassLoader cl, int present, long cost) {
        StringBuilder sb = new StringBuilder();
        sb.append("===== 环境自检 =====\n");
        sb.append("Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("进程启动至今 ").append(SystemClock.uptimeMillis() / 1000.0)
                .append("s，本轮探测耗时 ").append(cost).append("ms（后台线程）\n");

        // 加固环境识别 —— 这决定了模块会不会被壳的反调试逻辑影响
        String shell = detectShell(cl);
        sb.append("加固环境 = ").append(shell).append('\n');

        String tgt = module.targetPackageName();
        sb.append("目标 App = ").append(tgt).append('\n');
        sb.append("探测用 ClassLoader = ").append(cl).append('\n');
        sb.append("----- 广告 SDK 探测 -----\n");

        for (String name : AdRules.PROBE_CLASSES) {
            boolean found = Reflect.findClass(name, cl) != null;
            sb.append(found ? "  [√] " : "  [ ] ").append(name).append('\n');
        }
        sb.append("命中 ").append(present).append(" / ").append(AdRules.PROBE_CLASSES.length)
                .append(" 个已知广告 SDK 入口\n");

        // 明确告诉用户：漫画正文在 Flutter 里，模块结构上碰不到
        sb.append("----- 安全性 -----\n");
        sb.append("  包名前缀匹配（零误伤）：").append(AdRules.SDK_PACKAGE_PREFIXES.length).append(" 条\n");
        sb.append("  永久保护（绝不处理）：").append(AdRules.PROTECTED_CLASS_PREFIXES.length)
                .append(" 条，含 io.flutter.* / androidx.* / com.stub.*\n");
        sb.append("  渲染载体保护：").append(AdRules.PROTECTED_VIEW_CLASSES.length)
                .append(" 类，FlutterView/SurfaceView/TextureView 不会被摘除\n");
        sb.append("===================");

        module.d(sb.toString());
    }

    private static String detectShell(ClassLoader cl) {
        String[] names = {"360 加固 (com.stub.StubApp)",
                "梆梆加固 (secneo)", "爱加密 (shell)", "腾讯乐固"};
        for (int i = 0; i < AdRules.SHELL_CLASSES.length; i++) {
            if (Reflect.findClass(AdRules.SHELL_CLASSES[i], cl) != null) {
                return names[i];
            }
        }
        return "未检测到已知加固壳（或壳类名不可见）";
    }
}
