package com.chunse.copymanga.adblock.util;

import android.content.Context;
import android.content.Intent;

import com.chunse.copymanga.adblock.hook.Probe;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 拦截统计（跑在拷贝漫画进程里，数字上报给设置页）。
 *
 * <p><b>为什么有用：</b>「模块到底有没有在干活」以前只能看 LSPosed 日志。
 * 现在每次真拦掉东西都计数，由后台线程定期广播到设置页展示 ——
 * 数字在涨 = 模块活着；一直为 0 而广告还在 = 规则漏了，该加自定义前缀。</p>
 *
 * <p><b>通道：</b>目标进程 -> 模块进程只能靠广播（反向拉不到）。
 * 统计广播 {@link #ACTION_STATS} 显式指定模块包名；设置页打开时发
 * {@link #ACTION_REQ_STATS}，目标进程的 receiver 收到就立刻回一包，
 * 不用等下一个周期。</p>
 *
 * <p>发布线程是 daemon，每 {@value #PUBLISH_INTERVAL_MS} 秒一包；
 * 设置页没在前台时系统直接丢弃（没有常驻 receiver），代价约等于零。</p>
 */
public final class Stats {

    /** 目标进程 -> 设置页：上报一包计数。 */
    public static final String ACTION_STATS = "com.chunse.copymanga.adblock.STATS";

    /** 设置页 -> 目标进程：请求立即回一包。 */
    public static final String ACTION_REQ_STATS = "com.chunse.copymanga.adblock.REQ_STATS";

    /** 模块自己的包名（广播显式目标）。 */
    public static final String MODULE_PACKAGE = "com.chunse.copymanga.adblock";

    private static final long PUBLISH_INTERVAL_MS = 4000L;

    private static final AtomicInteger VIEWS = new AtomicInteger();
    private static final AtomicInteger SWEEPS = new AtomicInteger();
    private static final AtomicInteger WINDOWS = new AtomicInteger();
    private static final AtomicInteger ACTIVITIES = new AtomicInteger();
    private static final AtomicInteger HOSTS = new AtomicInteger();

    private static volatile boolean started;

    private Stats() {
    }

    // ---------------------------------------------------------------- 计数

    public static void viewHidden() {
        VIEWS.incrementAndGet();
    }

    public static void sweepHidden(int n) {
        if (n > 0) {
            SWEEPS.addAndGet(n);
        }
    }

    public static void windowClosed() {
        WINDOWS.incrementAndGet();
    }

    public static void activityClosed() {
        ACTIVITIES.incrementAndGet();
    }

    public static void hostBlocked() {
        HOSTS.incrementAndGet();
    }

    public static int views() {
        return VIEWS.get();
    }

    public static int sweeps() {
        return SWEEPS.get();
    }

    public static int windows() {
        return WINDOWS.get();
    }

    public static int activities() {
        return ACTIVITIES.get();
    }

    public static int hosts() {
        return HOSTS.get();
    }

    public static int total() {
        return VIEWS.get() + SWEEPS.get() + WINDOWS.get()
                + ACTIVITIES.get() + HOSTS.get();
    }

    // ---------------------------------------------------------------- 发布

    /** 启动定期发布线程（幂等；在第一个 Activity onCreate 时调用）。 */
    public static synchronized void start() {
        if (started) {
            return;
        }
        if (Env.context() == null) {
            return;
        }
        started = true;
        try {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        try {
                            Thread.sleep(PUBLISH_INTERVAL_MS);
                        } catch (InterruptedException e) {
                            return;
                        }
                        Context c = Env.context();
                        if (c == null) {
                            continue;
                        }
                        try {
                            publish(c);
                        } catch (Throwable ignored) {
                            // 上报失败无所谓，下个周期再试
                        }
                    }
                }
            }, "cmab-stats");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            started = false;
        }
    }

    /** 立即发一包（响应设置页的 REQ_STATS）。 */
    public static void publish(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            Intent i = new Intent(ACTION_STATS);
            i.setPackage(MODULE_PACKAGE);
            i.putExtra("views", VIEWS.get());
            i.putExtra("sweeps", SWEEPS.get());
            i.putExtra("windows", WINDOWS.get());
            i.putExtra("activities", ACTIVITIES.get());
            i.putExtra("hosts", HOSTS.get());
            i.putExtra("sdk_found", Probe.lastSdkFound());
            i.putExtra("ts", System.currentTimeMillis());
            // 配置通道健康度：让设置页能看出"开关是否真的读得到"，
            // 而不是 fail-open 之后假装一切正常
            i.putExtra("cfg_loads", ConfigClient.channelLoads());
            i.putExtra("cfg_fails", ConfigClient.channelFailures());
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) {
            // 发送失败不影响拦截本身
        }
    }
}
