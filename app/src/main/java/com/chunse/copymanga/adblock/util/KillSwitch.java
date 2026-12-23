package com.chunse.copymanga.adblock.util;

import android.content.Context;

import com.chunse.copymanga.adblock.Config;

import java.io.File;

/**
 * 急停开关：模块完全静默的总闸。
 *
 * <p><b>v1.9.0 起主通道是设置页里的开关</b>（{@code kill} 键，经 {@link ConfigClient}
 * 约 1 秒内生效，不用重启 App）。如果模块在真机上导致 App 异常（闪退、界面缺块、
 * 卡住等），打开设置页把「急停开关」拨到开即可，无需卸载、无需重装。</p>
 *
 * <p><b>legacy 文件通道（仅 Android 10 及以下可用）：</b>用文件管理器在
 * {@code /sdcard/Android/data/com.copymanga.app/files/} 下建一个空文件
 * {@code cmab_stop.txt}（内容随意）并重启 App，同样整体静默；删掉即恢复。
 * Android 11+ 的分区存储不允许第三方访问别的 App 的 Android/data 目录，
 * 所以那条路上建不了文件 —— 用设置页开关代替。</p>
 *
 * <p>legacy 文件的检查带磁盘 I/O，只在第一个 Activity 创建时由 {@link #prewarm}
 * 丢到后台线程做一次；{@link #isOff} 本体只读内存字段。</p>
 */
public final class KillSwitch {

    /** 开关文件名（放在 App 外部私有目录，无需任何存储权限）。 */
    public static final String FILE_NAME = "cmab_stop.txt";

    /** legacy 文件检查结果。null = 还没检查过。 */
    private static volatile Boolean legacyOff = null;

    private static volatile boolean prewarmStarted = false;

    private KillSwitch() {
    }

    /**
     * 预热：把 legacy 文件的首次检查丢到后台线程。
     *
     * <p>只做一次；即使失败也不影响功能（设置页开关通道不依赖它）。</p>
     */
    public static void prewarm(final Context ctx) {
        if (ctx == null || legacyOff != null || prewarmStarted) {
            return;
        }
        prewarmStarted = true;
        try {
            final Context app = ctx.getApplicationContext() == null
                    ? ctx : ctx.getApplicationContext();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        legacyOff = Boolean.valueOf(checkFile(app));
                    } catch (Throwable ignored) {
                        // 预热失败无所谓
                    }
                }
            }, "cmab-killswitch");
            t.setDaemon(true);
            t.start();
        } catch (Throwable ignored) {
            // 起线程失败也不影响功能
        }
    }

    /**
     * 模块是否应完全静默。
     *
     * <p>两条通道取或：设置页开关（{@link Config#killed()}，带 0.8 秒缓存）
     * 或 legacy 文件存在。调用点在 {@code addView} 热路径上，因此不碰磁盘。</p>
     */
    public static boolean isOff() {
        Boolean legacy = legacyOff;
        if (legacy != null && legacy.booleanValue()) {
            return true;
        }
        try {
            return Config.killed();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 是否已经检查过 legacy 文件（日志用）。 */
    public static boolean checked() {
        return legacyOff != null;
    }

    private static boolean checkFile(Context ctx) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            File f = dir == null ? null : new File(dir, FILE_NAME);
            return f != null && f.exists();
        } catch (Throwable t) {
            return false;
        }
    }
}
