package io.github.wlmosv_png.wpaforge.wps;

import android.content.Context;

import io.github.wlmosv_png.wpaforge.L;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * 「接管模式」：用自带 supplicant 独占 {@code wlan0}，跑完再由本类恢复系统 Wi-Fi。
 *
 * <h2>它为什么存在</h2>
 * 见 {@link WpsBundled} 的说明：系统 supplicant 被厂商裁剪，WPS 相关命令与
 * 协议日志都不存在。接管模式是这台机器上唯一能让 WPS 真正工作的办法。
 *
 * <h2>生命周期（**每一步都可逆，且都必须能恢复**）</h2>
 * <pre>
 *   start()  ①检查 root/arm64/资产 → ②svc wifi disable → ③等 wlan0 断开
 *            → ④写「需要恢复」标记 → ⑤启动自带 supplicant → ⑥等控制 socket
 *   stop()   ①杀进程 → ②svc wifi enable → ③清标记 → ④校验 Wi-Fi 回来
 * </pre>
 *
 * <h3>三条不可退让的规则</h3>
 * <ol>
 *   <li><b>写标记必须早于停网</b>：这样即使进程在「停了网但还没恢复」的瞬间被杀，
 *       下次启动看到标记就知道要恢复（{@link #recoverIfNeeded}）。</li>
 *   <li><b>恢复必须幂等</b>：{@code svc wifi enable} 重复执行无害；
 *       标记清掉后 {@code recoverIfNeeded} 不再动作。</li>
 *   <li><b>不许静默失败</b>：任何一步失败都要把原因写进 {@link State#lastError}，
 *       界面能显示「为什么没接管起来」，而不是「点了没反应」。</li>
 * </ol>
 *
 * <h3>svc 必须用绝对路径</h3>
 * 真机实测：终端环境里 {@code svc} 会被 busybox 劫持成 runsv supervisor，
 * {@code svc wifi disable} **什么都不做且不报错**。所以这里一律
 * {@code /system/bin/svc}。
 *
 * <p>本类只做进程与系统开关操作，不含任何 Wi-Fi 攻击逻辑。
 */
public final class WpsNative {

    public enum Phase {
        /** 从未启用。 */
        IDLE,
        /** 正在准备（检查资产 / 停网 / 等接口）。 */
        PREPARING,
        /** 接管中，supplicant 已就绪，可以发命令。 */
        ACTIVE,
        /** 正在恢复。 */
        RESTORING,
        /** 已恢复（或本来就没接管）。 */
        RESTORED,
        /** 失败。 */
        FAILED
    }

    /** 状态快照（界面只读它）。 */
    public static final class State {
        public Phase phase = Phase.IDLE;
        /** 人话错误（空 = 无错误）。 */
        public String lastError = "";
        /** 控制 socket 目录（ACTIVE 时有效）。 */
        public String ctrlDir = "";
        /** supplicant 日志文件（协议证据来源）。 */
        public String logFile = "";
        /** 接口名。 */
        public String iface = "wlan0";
        /** supplicant 进程 PID（0 = 没有）。 */
        public int pid = 0;
        /** 一句进度说明（界面状态行）。 */
        public String hint = "";

        public boolean active() {
            return phase == Phase.ACTIVE;
        }
    }

    private static final Object LOCK = new Object();
    private static final State S = new State();
    /** 需要恢复的标记文件名。 */
    private static final String MARK = "wps_takeover.need_restore";
    private static final String PREF = "wps_takeover";

    private WpsNative() {}

    /** 当前状态快照（副本，调用方随便读）。 */
    public static State state() {
        synchronized (LOCK) {
            State c = new State();
            c.phase = S.phase;
            c.lastError = S.lastError;
            c.ctrlDir = S.ctrlDir;
            c.logFile = S.logFile;
            c.iface = S.iface;
            c.pid = S.pid;
            c.hint = S.hint;
            return c;
        }
    }

    public static boolean isActive() {
        synchronized (LOCK) {
            return S.phase == Phase.ACTIVE;
        }
    }

    /** 控制 socket 目录（未接管时空串）。 */
    public static String ctrlDir() {
        synchronized (LOCK) {
            return S.phase == Phase.ACTIVE ? S.ctrlDir : "";
        }
    }

    /** supplicant 日志路径（未接管时空串）。 */
    public static String logFile() {
        synchronized (LOCK) {
            return S.phase == Phase.ACTIVE ? S.logFile : "";
        }
    }

    private static File markFile(Context ctx) {
        return new File(ctx.getFilesDir(), MARK);
    }

    private static void setNeedRestore(Context ctx, boolean need) {
        try {
            File f = markFile(ctx);
            if (need) {
                OutputStream os = new FileOutputStream(f);
                os.write(Long.toString(System.currentTimeMillis()).getBytes("UTF-8"));
                os.close();
            } else {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 是否存在「上次没恢复完」的标记。 */
    public static boolean hasPendingRestore(Context ctx) {
        return markFile(ctx).isFile();
    }

    // ------------------------------------------------------------------ 环境

    /** root 可用？ */
    public static boolean hasRoot() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id -u"});
            java.io.InputStream in = p.getInputStream();
            byte[] b = new byte[32];
            int n = in.read(b);
            p.waitFor();
            String s = n > 0 ? new String(b, 0, n, "UTF-8").trim() : "";
            return "0".equals(s);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 本机 ABI 是否 arm64（资产是 aarch64 二进制）。 */
    public static boolean abiSupported() {
        for (String abi : android.os.Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi)) return true;
        }
        return false;
    }

    /**
     * 能否接管：root + arm64 + 资产已解压。
     *
     * <p>资产未解压时返回 false（先让界面提示「准备中」，由
     * {@link WpsBundled#ensure} 在后台完成，不要在主线程解压 17MB）。
     */
    public static boolean canTakeOver(Context ctx) {
        if (!abiSupported()) return false;
        if (!hasRoot()) return false;
        return WpsBundled.ready(ctx);
    }

    // ------------------------------------------------------------------ 执行

    /** 协议日志留存目录（每次运行一份，只留最近若干份）。 */
    public static File logArchiveDir(android.content.Context ctx) {
        return new File(ctx.getFilesDir(), "wps-logs");
    }

    /** 留存份数上限：够复核，又不会把用户存储塞满。 */
    private static final int LOG_ARCHIVE_KEEP = 20;

    /**
     * 把本轮 supplicant 的完整协议日志抄到 {@code files/wps-logs/}。
     *
     * <p>命名带时间戳与目标 BSSID（能从日志里认出来的话），便于事后对照某一次尝试。
     * 失败一律静默——留存是附属功能，不能影响恢复网络这条主链路。
     */
    static void preserveProtocolLog(android.content.Context ctx) {
        try {
            String src = S.logFile;
            if (src == null || src.isEmpty()) return;
            File from = new File(src);
            if (!from.isFile() || from.length() <= 0) return;

            File dir = logArchiveDir(ctx);
            if (!dir.isDirectory() && !dir.mkdirs()) return;

            String bssid = "";
            try {
                String head = readHead(from, 4096);
                int i = head.indexOf("associate with ");
                if (i >= 0) {
                    String rest = head.substring(i + "associate with ".length()).trim();
                    int sp = rest.indexOf(' ');
                    if (sp > 0) bssid = rest.substring(0, sp).replace(":", "");
                }
            } catch (Throwable ignored) {
            }

            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                    java.util.Locale.US).format(new java.util.Date());
            File dst = new File(dir, stamp
                    + (bssid.isEmpty() ? "" : "-" + bssid) + ".log");

            /* 关键：日志是 **root 进程**写的（supplicant 由 su 启动），
             * 属主 root、权限 640 —— app 自己 FileInputStream 打不开。
             * 2026-12-20 实测：直接读会静默失败，目录建了但是空的。
             * 所以走 root 复制，并把属主改回 app，否则用户/别的组件读不到。 */
            int uid = android.os.Process.myUid();
            boolean ok = false;
            if (!from.canRead()) {
                su("cp '" + from.getAbsolutePath() + "' '" + dst.getAbsolutePath() + "'"
                        + " && chown " + uid + ":" + uid + " '" + dst.getAbsolutePath() + "'"
                        + " && chmod 600 '" + dst.getAbsolutePath() + "'", 15);
                ok = dst.isFile() && dst.length() > 0;
            }
            if (!ok) {
                java.io.InputStream in = new java.io.FileInputStream(from);
                java.io.OutputStream out = new java.io.FileOutputStream(dst);
                try {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    ok = true;
                } finally {
                    try { in.close(); } catch (Throwable ignored) { }
                    try { out.close(); } catch (Throwable ignored) { }
                }
            }
            if (!ok) return;

            // 只保留最近 N 份（按文件名排序即时间序）
            File[] all = dir.listFiles();
            if (all != null && all.length > LOG_ARCHIVE_KEEP) {
                java.util.Arrays.sort(all, (a, b) -> a.getName().compareTo(b.getName()));
                for (int i = 0; i < all.length - LOG_ARCHIVE_KEEP; i++) {
                    //noinspection ResultOfMethodCallIgnored
                    all[i].delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 读文件开头若干字节（用于从日志里认目标 BSSID）。 */
    private static String readHead(File f, int max) {
        java.io.InputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            byte[] buf = new byte[max];
            int n = in.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, "UTF-8");
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }

    private static String su(String cmd, int timeoutSec) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            final Process fp = p;
            Thread killer = new Thread(() -> {
                try {
                    Thread.sleep(Math.max(2, timeoutSec) * 1000L);
                    fp.destroy();
                } catch (Throwable ignored) {
                }
            });
            killer.setDaemon(true);
            killer.start();
            StringBuilder sb = new StringBuilder();
            java.io.InputStream in = p.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static File runDir(Context ctx) {
        return new File(ctx.getFilesDir(), "wpsrun");
    }

    /** 读 /sys/class/net/<if>/operstate 判连接（不依赖 supplicant）。 */
    private static boolean ifaceConnected(String iface) {
        try {
            String p = "/sys/class/net/" + iface + "/operstate";
            java.io.FileInputStream in = new java.io.FileInputStream(p);
            byte[] b = new byte[32];
            int n = in.read(b);
            in.close();
            String s = n > 0 ? new String(b, 0, n, "UTF-8").trim() : "";
            return "up".equals(s);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 接管 {@code wlan0}。
     *
     * @return 成功返回 true；失败时 {@link State#lastError} 写明原因
     */
    public static boolean start(Context ctx) {
        synchronized (LOCK) {
            if (S.phase == Phase.ACTIVE) return true;
            S.lastError = "";
            S.phase = Phase.PREPARING;

            if (!abiSupported()) {
                return fail(L.s("本机不是 arm64，无法运行自带 supplicant",
                        "this device is not arm64; the bundled supplicant cannot run"));
            }
            if (!WpsBundled.ensure(ctx)) {
                return fail(L.s("自带 supplicant 解压失败（磁盘空间不足或资产损坏）",
                        "failed to extract the bundled supplicant (disk space or corrupt asset)"));
            }
            if (!hasRoot()) {
                return fail(L.s("没有 root 权限，无法接管 Wi-Fi",
                        "no root - cannot take over Wi-Fi"));
            }

            File rd = runDir(ctx);
            WpsBundled.deleteRecursive(rd);
            /* 1.9.106 真机修复：这个目录里的东西是 **root 进程**写的
             *（supplicant.log / wpa.conf / pid 全是 root 建的），
             * 所以应用自己删不掉它 —— deleteRecursive 会静默失败，
             * 目录留着 root 属主 755，接着写 wpa.conf 就是 EACCES。
             *
             * 现象很难查：日志只说「写配置文件失败」，看不出是权限问题。
             * 现在删不掉就用 root 删（反正 supplicant 本来就要 root 起）。 */
            if (rd.exists() && !rd.canWrite()) {
                su("rm -rf '" + rd.getAbsolutePath() + "'", 10);
            }
            if (!rd.mkdirs() && !rd.isDirectory()) {
                return fail(L.s("无法创建运行目录", "cannot create the run directory"));
            }
            if (!rd.canWrite()) {
                return fail(L.s("运行目录不可写（属主可能是 root，尝试用 root 清理）",
                        "run directory is not writable (owner may be root)"));
            }

            File conf = new File(rd, "wpa.conf");
            File pidf = new File(rd, "supplicant.pid");
            File logf = new File(rd, "supplicant.log");
            try {
                OutputStream os = new FileOutputStream(conf);
                os.write(("ctrl_interface=" + rd.getAbsolutePath() + "\n"
                        + "update_config=0\n"
                        + "ap_scan=1\n").getBytes("UTF-8"));
                os.close();
            } catch (Throwable t) {
                /* 1.9.106：把「为什么写不进去」现场取证。
                 *
                 * 真机踩到过：应用私有目录被 root 操作过后（属主或 SELinux
                 * 类别变掉），open() 只回一个 EACCES，看不出是谁不给权限。
                 * 这里把路径、是否存在、是否可写、uid 一起带进错误 --
                 * 这类问题靠猜是猜不出来的。 */
                String diag = L.s(
                        "（目录 " + rd.getAbsolutePath() + " 存在=" + rd.exists()
                                + " 是目录=" + rd.isDirectory() + " 可写=" + rd.canWrite()
                                + " uid=" + android.os.Process.myUid() + "）",
                        " (dir " + rd.getAbsolutePath() + " exists=" + rd.exists()
                                + " isDir=" + rd.isDirectory() + " writable=" + rd.canWrite()
                                + " uid=" + android.os.Process.myUid() + ")");
                return fail(L.s("写配置文件失败：" + t, "failed to write the config: " + t) + diag);
            }

            /* ① 先写恢复标记，再动系统网络 —— 顺序不能反。
             *    否则「停了网、进程被杀」会留下一个永远连不上的手机。 */
            setNeedRestore(ctx, true);

            S.hint = L.s("正在暂停系统 Wi-Fi…", "pausing system Wi-Fi…");
            su("/system/bin/svc wifi disable", 20);

            /* ② 等接口真的放开（最多 15 秒）。系统断开是异步的。 */
            long t0 = SystemClock.elapsedRealtime();
            while (SystemClock.elapsedRealtime() - t0 < 15000) {
                if (!ifaceConnected(S.iface)) break;
                SystemClock.sleep(500);
            }
            if (ifaceConnected(S.iface)) {
                restore(ctx);
                return fail(L.s("系统 Wi-Fi 没有按时断开，未能接管（已恢复网络）",
                        "system Wi-Fi did not disconnect in time; takeover aborted (network restored)"));
            }

            /* ③ 启动自带 supplicant。 */
            S.hint = L.s("正在启动自带 supplicant…", "starting the bundled supplicant…");
            String cmd = WpsBundled.launchCmd(ctx, S.iface, conf, pidf, logf, true);
            String out = su(cmd, 25);

            /* ④ 等控制 socket 出现（最多 12 秒）。 */
            t0 = SystemClock.elapsedRealtime();
            File sock = new File(rd, S.iface);
            while (SystemClock.elapsedRealtime() - t0 < 12000) {
                if (sock.exists()) break;
                SystemClock.sleep(400);
            }
            if (!sock.exists()) {
                restore(ctx);
                return fail(L.s("自带 supplicant 没起来（" + oneLine(out) + "）",
                        "bundled supplicant did not start (" + oneLine(out) + ")"));
            }

            S.ctrlDir = rd.getAbsolutePath();
            S.logFile = logf.getAbsolutePath();
            S.pid = readPid(pidf);

            /* ---- 1.9.103b（真机必需）：先扫描一次 ----
             *
             * 自带 supplicant 是全新进程，**没有任何扫描缓存**。
             * 不预扫描时第一条 WPS_PIN 找不到目标 BSSID → 直接 NO_RESPONSE
             * （真机实测：ELAPSED 6.2s / ASSOC_COUNT 0 / PROTO=NO_M2D）。
             * 系统 supplicant 有 framework 在持续扫描，所以旧路径没有这个问题。
             */
            S.hint = L.s("正在扫描附近 AP…", "scanning nearby APs…");
            prescan(sock, logf);

            S.hint = "";
            S.phase = Phase.ACTIVE;
            return true;
        }
    }

    /**
     * 最小 supplicant 控制口客户端（1.9.103b）。
     *
     * <p>只为「发一条命令、读一条回复」而生。与 {@code WpsHelper.Conn} 同一套
     * 传输（UNIX DGRAM，绑定自己的抽象地址后连到文件 socket），
     * 但**不依赖 helper 进程** —— 预扫描发生在 helper 启动之前。
     *
     * @return 回复文本；失败返回空串
     */
    static String ctrlSend(File sockFile, String cmd, int timeoutMs) {
        android.net.LocalSocket ls = null;
        try {
            if (sockFile == null || !sockFile.exists()) return "";
            String name = "wpaforge_nat_" + android.os.Process.myPid()
                    + "_" + (System.nanoTime() % 1000000L);
            ls = new android.net.LocalSocket(android.net.LocalSocket.SOCKET_DGRAM);
            ls.bind(new android.net.LocalSocketAddress(
                    name, android.net.LocalSocketAddress.Namespace.ABSTRACT));
            ls.connect(new android.net.LocalSocketAddress(
                    sockFile.getAbsolutePath(),
                    android.net.LocalSocketAddress.Namespace.FILESYSTEM));
            ls.setSoTimeout(Math.max(500, timeoutMs));
            java.io.OutputStream os = ls.getOutputStream();
            os.write((cmd + "\n").getBytes("UTF-8"));
            os.flush();
            java.io.InputStream in = ls.getInputStream();
            byte[] buf = new byte[8192];
            int n = in.read(buf);
            return n > 0 ? new String(buf, 0, n, "UTF-8") : "";
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (ls != null) ls.close(); } catch (Throwable ignored) { }
        }
    }

    /**
     * 预扫描：发 SCAN，等扫描结果（最多 12 秒）。1.9.103b。
     *
     * <p>失败**不阻断**：AP 可能已在驱动缓存里，后续 WPS 仍可能成功。
     * 所以这里只尽力而为，不抛错、不改状态。
     */
    private static void prescan(File sock, File logf) {
        long t0 = SystemClock.elapsedRealtime();
        try {
            ctrlSend(sock, "SCAN", 3000);
            while (SystemClock.elapsedRealtime() - t0 < 12000) {
                if (logHasScanDone(logf)) return;
                // 兜底：控制口能列出 BSS 就说明有扫描结果了
                if (SystemClock.elapsedRealtime() - t0 > 4000
                        && !ctrlSend(sock, "BSS 00:00:00:00:00:00", 1200).startsWith("FAIL")) {
                    return;
                }
                SystemClock.sleep(500);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 日志尾部是否已出现扫描结果。 */
    private static boolean logHasScanDone(File logf) {
        java.io.RandomAccessFile raf = null;
        try {
            if (logf == null || !logf.isFile()) return false;
            long len = logf.length();
            long from = Math.max(0, len - 65536);
            raf = new java.io.RandomAccessFile(logf, "r");
            raf.seek(from);
            byte[] b = new byte[(int) (len - from)];
            int n = raf.read(b);
            String s = n > 0 ? new String(b, 0, n, "UTF-8") : "";
            return s.contains("CTRL-EVENT-SCAN-RESULTS")
                    || s.contains("nl80211: Received scan results");
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignored) { }
        }
    }

    private static boolean fail(String why) {
        S.phase = Phase.FAILED;
        S.lastError = why == null ? L.s("未知错误", "unknown error") : why;
        return false;
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        String t = s.trim().replace('\n', ' ');
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }

    private static int readPid(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[32];
            int n = in.read(b);
            in.close();
            if (n <= 0) return 0;
            return Integer.parseInt(new String(b, 0, n, "UTF-8").trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * 结束接管并**恢复系统 Wi-Fi**（幂等）。
     *
     * <p>顺序：先杀自带 supplicant（否则它继续占着 wlan0，系统连不上），
     * 再开 Wi-Fi 开关，最后清标记。任何一步失败都不影响后面的步骤 ——
     * **恢复网络比清理进程重要**。
     */
    public static void stop(Context ctx) {
        synchronized (LOCK) {
            S.phase = Phase.RESTORING;
            S.hint = L.s("正在恢复系统 Wi-Fi…", "restoring system Wi-Fi…");
            int pid = S.pid;
            File rd = runDir(ctx);

            // ① 杀进程：优先用 pid 文件，其次按进程名兜底
            if (pid > 0) su("kill -9 " + pid, 10);
            su("pkill -9 -f '" + new File(WpsBundled.dir(ctx), WpsBundled.F_BIN)
                    .getAbsolutePath() + "'", 10);
            SystemClock.sleep(600);

            // ② 开 Wi-Fi
            su("/system/bin/svc wifi enable", 20);

            // ③ 等系统真的连上（最多 20 秒）；连上就提前结束
            long t0 = SystemClock.elapsedRealtime();
            while (SystemClock.elapsedRealtime() - t0 < 20000) {
                if (ifaceConnected(S.iface)) break;
                SystemClock.sleep(700);
            }

            /* ④ 先留存协议日志，再清标记 + 清运行目录。
             *
             * 2026-12-20 实测踩到：deleteRecursive 一删，本轮所有 WPS 协议证据就没了。
             * 用户报「跑了没结果」时没有任何原始记录可核对，连作者自己也查不了
             *（那次想复核「贵常发艺」为什么中止，日志已经被上一步删掉了）。
             * 所以删之前先抄一份到 files/wps-logs/。 */
            preserveProtocolLog(ctx);
            setNeedRestore(ctx, false);
            WpsBundled.deleteRecursive(rd);

            S.ctrlDir = "";
            S.logFile = "";
            S.pid = 0;
            S.hint = "";
            S.phase = Phase.RESTORED;
        }
    }

    /**
     * 进程启动时调用：若上次没恢复完，立刻恢复。
     *
     * <p>这是「崩了也不会把手机网络搞没」的最后一道保险。
     *
     * @param ctx 上下文
     * @return true = 本次确实做了一次恢复
     */
    public static boolean recoverIfNeeded(Context ctx) {
        if (!hasPendingRestore(ctx)) return false;
        // 标记还在 = 上次 stop() 没跑完，或者进程被系统杀了
        su("/system/bin/svc wifi enable", 20);
        setNeedRestore(ctx, false);
        // 顺手清掉残留进程
        su("pkill -9 -f '" + new File(WpsBundled.dir(ctx), WpsBundled.F_BIN)
                .getAbsolutePath() + "'", 10);
        synchronized (LOCK) {
            S.phase = Phase.RESTORED;
            S.ctrlDir = "";
            S.logFile = "";
            S.pid = 0;
        }
        return true;
    }

    /**
     * 内部用：失败路径上先恢复再报错。
     *
     * <p>与 {@link #stop} 等价，单独列出来只是让调用点读起来清楚：
     * 「这里是收尾，不是正常停止」。
     */
    private static void restore(Context ctx) {
        S.phase = Phase.RESTORING;
        su("/system/bin/svc wifi enable", 20);
        setNeedRestore(ctx, false);
        S.ctrlDir = "";
        S.logFile = "";
        S.pid = 0;
    }

    /**
     * 轻度自检：supplicant 进程还活着吗？
     *
     * <p>看门狗用它判断「接管中途死掉」→ 自动恢复网络，
     * 而不是让用户对着一台断网的手机猜。
     */
    public static boolean processAlive(Context ctx) {
        try {
            File pidf = new File(runDir(ctx), "supplicant.pid");
            int pid = readPid(pidf);
            if (pid <= 0) return false;
            return new File("/proc/" + pid).isDirectory();
        } catch (Throwable t) {
            return false;
        }
    }
}
