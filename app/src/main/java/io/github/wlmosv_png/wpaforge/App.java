package io.github.wlmosv_png.wpaforge;

import android.app.Application;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 应用入口。
 *
 * 这里装一个全局未捕获异常处理器，目标都是**让应用在任何环境都能打开**：
 *
 *   1. 装一个全局未捕获异常处理器
 *      即使真的崩了，也把堆栈写进文件，用户能拿来反馈，
 *      不用非得连电脑抓 logcat。
 */
public class App extends Application {

    private static final String TAG = "WPAForge";

    /**
     * 日志子目录名。
     *
     * 放在应用自己的外部目录下（getExternalFilesDir），因为
     * targetSdk 30+ 的 scoped storage 下应用无权直接写 /sdcard/Download ——
     * 实测对那个路径 open 会返回 Permission denied。
     * 应用私有外部目录则任何 ROM 上都必然可写，用户也能在
     * 文件管理器里找到（Android/data/<包名>/files/）。
     */
    private static final String LOG_SUBDIR = "logs";

    @Override
    public void onCreate() {
        super.onCreate();


        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            writeCrashLog(throwable);
            if (prev != null) prev.uncaughtException(thread, throwable);
        });

        // R11 / R12：基础设施与旧数据迁移。
        //   · SecretBox          —— 敏感串加密（Android Keystore，AES/GCM）；
        //                           装不上时**拒绝落明文**（宁可少显示，不留明文）
        //   · RestoreJournal     —— 配置恢复记录载体（进程被杀后靠它补做恢复）
        //   · PlaintextMigration —— 旧版本的明文命中口令：**先备份，后重写**
        try {
            io.github.wlmosv_png.wpaforge.audit.SecretBox.install(
                    io.github.wlmosv_png.wpaforge.audit.SecretBox.device(this));
            io.github.wlmosv_png.wpaforge.audit.RestoreJournal.install(
                    io.github.wlmosv_png.wpaforge.audit.RestoreStoreFile.file(this));
        } catch (Throwable t) {
            Log.w(TAG, "secret infra unavailable: " + t);
        }

        // F1/F2：补做入口从 CrackService 扩到**应用启动** —— 否则用户只打开 App
        // 不再起服务时，上一次未完成的配置恢复永远不会被补做。
        // 内部是「异步 + 单飞 + 一把锁」，不会与任务收尾恢复并发操作同一份 journal，
        // 也不会阻塞主线程。
        try {
            io.github.wlmosv_png.wpaforge.audit.RestoreRunner
                    .requestStartupRecovery("app-start");
        } catch (Throwable t) {
            Log.w(TAG, "restore runner unavailable: " + t);
        }

        new Thread(() -> {
            try {
                if (!io.github.wlmosv_png.wpaforge.audit.PlaintextMigration.needed(this)) return;
                io.github.wlmosv_png.wpaforge.audit.PlaintextMigration.Report r =
                        io.github.wlmosv_png.wpaforge.audit.PlaintextMigration.run(this);
                Log.i(TAG, "plaintext migration: " + r.describe());
            } catch (Throwable t) {
                Log.w(TAG, "plaintext migration failed: " + t);
            }
        }, "wpaforge-migrate").start();

        /* 画像档案明文 → 加密迁移（P0-1，2026-12-03）。
         *
         * 与上面的 PlaintextMigration 同一形态：**异步 + 幂等 + 不阻塞启动**。
         * 区别是这里迁移的是 files/profile/<bssid>.seeds（手机号 / 旧口令 / 门牌），
         * 而上面迁的是 history.csv / queue.json 里的命中口令。
         *
         * 纪律（见 ProfileStore.migrate 的注释）：
         *   · 加密通道不可用 → 一个文件都不动，只记一条日志说明被阻塞；
         *   · 先备份 *.plain.bak，再原子重写，回读验证通过才算成功；
         *   · 备份里仍是明文 —— 由设置页的「清除明文备份」入口清掉（用户主动）。
         * 这里**不打印任何档案内容**，只打印计数。 */
        new Thread(() -> {
            try {
                io.github.wlmosv_png.wpaforge.audit.ProfileStore.Report r =
                        io.github.wlmosv_png.wpaforge.audit.ProfileStore.migrate(this);
                Log.i(TAG, "profile migration: " + r.describe());
            } catch (Throwable t) {
                Log.w(TAG, "profile migration failed: " + t.getClass().getSimpleName());
            }
        }, "wpaforge-profile-migrate").start();

        // 启动自证：把环境信息写一份，用户不接电脑也能反馈
        writeStartupLog();
    }

    /**
     * 写启动日志。
     *
     * 目的很明确：**让应用自己把环境说清楚**。
     * 之前排查"列表空"只能靠连电脑抓 logcat，用户拿不到日志就没法定位。
     * 现在每次启动都会覆盖写一份，里面包含权限、WiFi 状态、特权通道可用性。
     */
    private void writeStartupLog() {
        new Thread(() -> {
            try {
                File dir = logDir();
                File f = new File(dir, "startup-last.txt");

                StringBuilder sb = new StringBuilder();
                sb.append("WPAForge 启动自检\n");
                sb.append("时间: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                        Locale.US).format(new Date())).append('\n');
                sb.append("设备: ").append(Build.MANUFACTURER).append(' ')
                        .append(Build.MODEL).append('\n');
                sb.append("系统: Android ").append(Build.VERSION.RELEASE)
                        .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
                sb.append("应用: ").append(getPackageName()).append('\n');
                try {
                    sb.append("版本: ").append(getPackageManager()
                            .getPackageInfo(getPackageName(), 0).versionName).append('\n');
                } catch (Throwable ignored) {}
                sb.append('\n');

                // P2-8：敏感串加解密自检。
                // 只用应用自己生成的**合成串**（不是任何真实口令、不落盘），
                // 走一遍 seal → open，只写结论 —— 恢复原口令完全依赖这条通道，
                // 而 open() 在真机上从来没有被执行过。
                sb.append("-- 敏感串（Android Keystore）--\n");
                sb.append("  加解密通道: ")
                        .append(io.github.wlmosv_png.wpaforge.audit.SecretBox.available()
                                ? "可用" : "不可用（将拒绝落任何秘密）")
                        .append('\n');
                sb.append("  seal→open 往返自检: ")
                        .append(io.github.wlmosv_png.wpaforge.audit.SecretBox.roundTrip(
                                io.github.wlmosv_png.wpaforge.audit.SecretBox.selfTestProbe())
                                ? "PASS" : "FAIL")
                        .append('\n');
                sb.append('\n');

                // 权限
                sb.append("-- 权限 --\n");
                for (String p : new String[]{
                        "android.permission.NEARBY_WIFI_DEVICES",
                        "android.permission.ACCESS_FINE_LOCATION",
                        "android.permission.ACCESS_WIFI_STATE",
                        "android.permission.CHANGE_WIFI_STATE",
                        "android.permission.POST_NOTIFICATIONS"}) {
                    int r = checkSelfPermission(p);
                    sb.append(r == android.content.pm.PackageManager.PERMISSION_GRANTED
                            ? "  [有] " : "  [缺] ").append(p).append('\n');
                }
                sb.append('\n');

                // WiFi 与扫描
                sb.append("-- 网络 --\n");
                try {
                    android.net.wifi.WifiManager wm =
                            (android.net.wifi.WifiManager) getSystemService(WIFI_SERVICE);
                    sb.append("  WiFi 开关: ").append(wm != null && wm.isWifiEnabled()
                            ? "开" : "关").append('\n');
                    if (wm != null) {
                        int n = -1;
                        try {
                            java.util.List<?> res = wm.getScanResults();
                            n = res == null ? -1 : res.size();
                        } catch (Throwable t) {
                            sb.append("  getScanResults 抛异常: ")
                                    .append(t.getClass().getSimpleName()).append('\n');
                        }
                        sb.append("  getScanResults 条数: ").append(n).append('\n');
                    } else {
                        sb.append("  WifiManager 不可用\n");
                    }
                } catch (Throwable t) {
                    sb.append("  WiFi 查询失败: ").append(t.getClass().getSimpleName()).append('\n');
                }
                sb.append('\n');

                // 定位开关（系统级，不在权限体系里）：关着时扫描结果一定是空的。
                // 历史事故：用户装完给了定位权限、系统开关没开，日志里查不到任何线索。
                sb.append("-- 定位开关 --\n");
                try {
                    android.location.LocationManager lm =
                            (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
                    boolean locOn = lm == null || (Build.VERSION.SDK_INT >= 28
                            ? lm.isLocationEnabled()
                            : android.provider.Settings.Secure.getInt(getContentResolver(),
                                    android.provider.Settings.Secure.LOCATION_MODE, 0) != 0);
                    sb.append(locOn ? "  定位开关: 开\n" : "  定位开关: 关（扫描一定是空的）\n");
                } catch (Throwable t) {
                    sb.append("  定位开关: 查询失败 ").append(t.getClass().getSimpleName()).append('\n');
                }
                sb.append('\n');

                // 特权通道（只有 Root；Shizuku 与免 Root 已在 1.9.24 移除）
                sb.append("-- 特权通道 --\n");
                try {
                    boolean hasPriv = io.github.wlmosv_png.wpaforge.scan.PrivScanReader.hasPrivilegedChannel();
                    sb.append("  Root 通道可用: ").append(hasPriv ? "是" : "否（su 不可用）").append('\n');
                } catch (Throwable t) {
                    sb.append("  特权通道查询失败: ").append(t.getClass().getSimpleName()).append('\n');
                }

                // 引擎通道自检（含判定信号可用性）
                //
                // 用户反复遇到「密码对却识别不到」，而线上看不到任何证据。
                // 现在每次启动都把它写进这份文件，报障时直接发文件就行。
                //
                // 先写版本门槛（纯读 SDK_INT，不跑命令）：
                // Android 11 以下不可能跑通，日志第一行就说清楚，
                // 免得用户以为是自己 root 没配好。
                sb.append('\n').append("-- 版本门槛 --\n");
                sb.append(io.github.wlmosv_png.wpaforge.audit.RootProber
                        .versionGateLine()).append('\n');
                try {
                    sb.append('\n').append("-- 引擎通道自检 --\n");
                    int mode = io.github.wlmosv_png.wpaforge.Prefs.mode(App.this);
                    sb.append("  当前模式: Root\n");
                    io.github.wlmosv_png.wpaforge.audit.CrackEngine eng =
                            new io.github.wlmosv_png.wpaforge.audit.CrackEngine(App.this, mode);
                    eng.setShellChannel(new io.github.wlmosv_png.wpaforge.audit.CrackEngine.ShellChannel() {
                        @Override
                        public String exec(String cmd, long timeoutMs) {
                            return io.github.wlmosv_png.wpaforge.audit.RootProber
                                    .exec(null, new String[]{"su", "-c", cmd}, timeoutMs);
                        }
                        @Override public String name() { return "Root"; }
                    });
                    io.github.wlmosv_png.wpaforge.audit.CrackEngine.ChannelProbe cp = eng.probeChannel();
                    // 拼成一个字符串再一次性追加。
                    // 之前逐行 append 出现过 steps 全部空白的情况，
                    // 排查成本太高，改成先 join 再写。
                    StringBuilder ps = new StringBuilder();
                    ps.append("  结论: ")
                      .append(cp.ok ? "已接入" : "未接入")
                      .append(" (").append(cp.summary).append(')').append('\n');
                    ps.append("  检查项 ").append(cp.steps.size()).append(" 条:").append('\n');
                    for (int i = 0; i < cp.steps.size(); i++) {
                        ps.append("    [").append(i + 1).append("] ")
                          .append(cp.steps.get(i)).append('\n');
                    }
                    if (!cp.detail.isEmpty()) {
                        ps.append("  详情:").append('\n');
                        ps.append(cp.detail).append('\n');
                    }
                    sb.append(ps);
                } catch (Throwable t) {
                    sb.append("  引擎自检异常: ")
                            .append(t.getClass().getSimpleName()).append('\n');
                }

                try (FileWriter w = new FileWriter(safeTruncate(f))) {
                    w.write(sb.toString());
                }
                Log.i(TAG, "启动自检已写入 " + f.getAbsolutePath());
            } catch (Throwable t) {
                // 不能再静默吞掉了 —— 之前就是这样导致"文件没出来但不知道为啥"。
                // 把异常本身也尽量落盘。
                Log.e(TAG, "启动自检写入失败", t);
                try {
                    File dir = logDir();
                    try (FileWriter w = new FileWriter(safeTruncate(new File(dir, "startup-error.txt")))) {
                        w.write("启动自检写入失败\n");
                        w.write(t.toString() + "\n\n");
                        java.io.StringWriter sw = new java.io.StringWriter();
                        t.printStackTrace(new java.io.PrintWriter(sw));
                        w.write(sw.toString());
                    }
                } catch (Throwable ignored) {}
            }
        }, "wpaforge-startup-log").start();
    }

    private static File safeTruncate(File f) {
        try {
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
        return f;
    }

    /**
     * 记录一次 UI 入口里的异常（2026-12-28）。
     *
     * <p>与 {@link #writeCrashLog} 的区别：那是**进程真的要死**时的最后记录；
     * 这里是 UI 入口已经兜住、进程继续存活时留下的证据 —— 用户点「开始破解」
     * 出问题时，日志里要能看到到底是谁抛的、在哪一行。
     */
    public static void noteUiError(android.content.Context ctx, String tag, Throwable t) {
        try {
            String line = "\n=== UI 错误 " + tag + " @ "
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + " ===\n" + android.util.Log.getStackTraceString(t) + "\n";
            Log.e(TAG, "UI error (" + tag + "): " + t);
            File base = ctx.getExternalFilesDir(null);
            if (base == null) base = ctx.getFilesDir();
            File dir = new File(base, LOG_SUBDIR);
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "ui-error-" + System.currentTimeMillis() + ".txt");
            try (FileWriter w = new FileWriter(f)) {
                w.write("设备: " + Build.MANUFACTURER + " " + Build.MODEL + "\n");
                w.write("系统: Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n");
                w.write(line);
            }
        } catch (Throwable ignored) { }
    }

    /** 日志目录（应用私有外部目录下的 logs/），保证可写 */
    private File logDir() {
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        File dir = new File(base, LOG_SUBDIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** 把崩溃堆栈写到外部目录，方便用户反馈 */
    private void writeCrashLog(Throwable t) {
        try {
            File dir = logDir();
            File f = new File(dir, "crash-" + System.currentTimeMillis() + ".txt");

            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("时间: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    Locale.US).format(new Date()));
            pw.println("设备: " + Build.MANUFACTURER + " " + Build.MODEL);
            pw.println("系统: Android " + Build.VERSION.RELEASE
                    + " (API " + Build.VERSION.SDK_INT + ")");
            pw.println();
            t.printStackTrace(pw);
            pw.flush();

            try (FileWriter w = new FileWriter(f)) {
                w.write(sw.toString());
            }
            Log.e(TAG, "崩溃日志已写入 " + f.getAbsolutePath());
        } catch (Throwable ignored) {
            // 写日志本身失败就算了，不能让处理崩溃的过程再崩一次
        }
    }
}
