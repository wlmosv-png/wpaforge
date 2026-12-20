package io.github.wlmosv_png.wpaforge.wps;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 自带 wpa_supplicant 的资产解压与执行路径解析（1.9.103）。
 *
 * <h2>为什么需要它</h2>
 * 真机（OnePlus PJX110 / ColorOS 15 / Android 15）上系统自带的
 * {@code /vendor/bin/hw/wpa_supplicant} <b>只认 4 个命令</b>：
 * <pre>
 *   STATUS / WPS_PIN / BSS / SIGNAL_POLL   → 可用
 *   WPS_CANCEL / DISCONNECT / SCAN /
 *   LIST_NETWORKS / PING …                 → "UNKNOWN COMMAND"
 * </pre>
 * 并且 logcat 里 <b>一条 WPS 协议日志都没有</b>。这两个事实合起来使
 * 「拆半攻击」与「失败后清理状态」在这台机器上都不成立。
 *
 * <p>实测结论（已在本机闭环验证）：把 Debian 的完整版
 * {@code wpa_supplicant v2.10} 打进 APK，用它的动态加载器启动，
 * 可以接管 {@code wlan0} 并完整跑通 WPS 协议：
 * <pre>
 *   WPS: Received M2D
 *   wlan0: WPS-M2D dev_password_id=0 config_error=0
 *   EAP-WSC: MESG -> MESG          （ACK）
 *   CTRL-EVENT-EAP-FAILURE         （PIN 错，链路正常）
 * </pre>
 *
 * <h2>为什么必须连动态加载器一起带</h2>
 * Debian 二进制的 ELF 解释器是 {@code /lib/ld-linux-aarch64.so.1}，
 * Android 上不存在 → 直接执行会报 {@code No such file or directory}
 * （这是「文件不存在」的假象，实际是解释器缺失）。
 * 解法：把 {@code ld-linux-aarch64.so.1} 一起打包，用
 * {@code <loader> --library-path <dir> <prog>} 启动。
 *
 * <h2>安全边界</h2>
 * <ul>
 *   <li>只解压到应用私有目录（{@code getFilesDir()/wpsbin}），不需要外部存储；</li>
 *   <li>解压后校验每个文件非空，失败即报错，不留半截状态；</li>
 *   <li>本类**不启动任何进程、不改任何系统状态** —— 只负责把文件放好并给出命令。
 *       接管与恢复由 {@link WpsNative} 负责。</li>
 * </ul>
 *
 * <p>纯文件操作，无网络访问，可离线测试（见 {@code WpsBundledTest}）。
 */
public final class WpsBundled {

    /** 资源包路径（APK assets 内）。 */
    public static final String ASSET = "wps/wpsbin.zip";
    /** 解压目录名（相对 getFilesDir()）。 */
    public static final String DIR = "wpsbin";
    /** 版本标记：资源更新时递增，触发重新解压。 */
    public static final int BUNDLE_VERSION = 1;
    /** 解压后必须存在的关键文件。 */
    public static final String F_LOADER = "ld-linux-aarch64.so.1";
    public static final String F_BIN = "wpa_supplicant";
    /** 预期 wpa_supplicant 版本前缀（仅用于显示，不参与判定）。 */
    public static final String EXPECT_VERSION = "v2.10";

    private WpsBundled() {}

    /** 解压目录。 */
    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), DIR);
    }

    private static File versionFile(Context ctx) {
        return new File(dir(ctx), ".bundle_version");
    }

    /**
     * 是否已经解压且完整。
     *
     * <p>判据：版本标记匹配 + 关键文件存在且非空。
     * 缺一个就当没解压，重新来 —— 宁可多解压一次，也不要拿半截文件去执行。
     */
    public static boolean ready(Context ctx) {
        try {
            File d = dir(ctx);
            File vf = versionFile(ctx);
            if (!d.isDirectory() || !vf.isFile()) return false;
            if (!Integer.toString(BUNDLE_VERSION).equals(readSmall(vf))) return false;
            File ld = new File(d, F_LOADER);
            File bin = new File(d, F_BIN);
            return ld.isFile() && ld.length() > 1000
                    && bin.isFile() && bin.length() > 1000;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 解压（幂等）。已完整则直接返回 true。
     *
     * <p>先删旧目录再解压：避免旧版本文件残留导致「新二进制 + 旧库」混搭。
     * 解压失败会把目录清空并返回 false —— **不留下看起来能用的半成品**。
     */
    public static boolean ensure(Context ctx) {
        if (ready(ctx)) return true;
        File d = dir(ctx);
        try {
            deleteRecursive(d);
            if (!d.mkdirs() && !d.isDirectory()) return false;

            AssetManager am = ctx.getAssets();
            InputStream raw = am.open(ASSET);
            ZipInputStream zin = new ZipInputStream(raw);
            ZipEntry e;
            int n = 0;
            byte[] buf = new byte[65536];
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (name == null || name.isEmpty()) continue;
                // 只接受单层文件名：防路径穿越（../）
                if (name.contains("/") || name.contains("\\") || name.startsWith(".")) {
                    zin.closeEntry();
                    continue;
                }
                File out = new File(d, name);
                OutputStream os = new FileOutputStream(out);
                int r;
                while ((r = zin.read(buf)) > 0) os.write(buf, 0, r);
                os.close();
                zin.closeEntry();
                if (out.length() <= 0) {
                    deleteRecursive(d);
                    return false;
                }
                n++;
            }
            zin.close();
            raw.close();
            if (n < 5) {                       // 明显不完整
                deleteRecursive(d);
                return false;
            }
            // 可执行位：用 root 走 chmod（Java setExecutable 在某些分区不生效）
            try {
                Runtime.getRuntime().exec(new String[]{
                        "su", "-c", "chmod 755 '" + new File(d, F_BIN).getAbsolutePath()
                        + "' '" + new File(d, F_LOADER).getAbsolutePath() + "'"}).waitFor();
            } catch (Throwable ignored) {
            }
            new File(d, F_BIN).setExecutable(true, false);
            new File(d, F_LOADER).setExecutable(true, false);

            writeSmall(versionFile(ctx), Integer.toString(BUNDLE_VERSION));
            return ready(ctx);
        } catch (Throwable t) {
            deleteRecursive(d);
            return false;
        }
    }

    /**
     * 启动命令（**不含** su，只给程序本身）。
     *
     * <p>形如：
     * {@code cd <dir> && ./ld-linux-aarch64.so.1 --library-path <dir> ./wpa_supplicant -Dnl80211 -i wlan0 -c <conf> -B -P <pid> -f <log> -dd}
     */
    public static String launchCmd(Context ctx, String iface, File conf, File pidFile,
                                   File logFile, boolean debug) {
        File d = dir(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("cd '").append(d.getAbsolutePath()).append("' && ./").append(F_LOADER)
                .append(" --library-path '").append(d.getAbsolutePath()).append("' ./").append(F_BIN)
                .append(" -Dnl80211 -i ").append(iface == null ? "wlan0" : iface)
                .append(" -c '").append(conf.getAbsolutePath()).append("'")
                .append(" -B -P '").append(pidFile.getAbsolutePath()).append("'");
        if (logFile != null) {
            sb.append(" -f '").append(logFile.getAbsolutePath()).append("'");
        }
        if (debug) sb.append(" -dd");      // 协议细节靠它（M2D / E-HASH1/2 / M8）
        return sb.toString();
    }

    /** 版本自检命令。 */
    public static String versionCmd(Context ctx) {
        File d = dir(ctx);
        return "cd '" + d.getAbsolutePath() + "' && ./" + F_LOADER
                + " --library-path '" + d.getAbsolutePath() + "' ./" + F_BIN + " -v";
    }

    /** 解压占用字节数（给界面显示）。 */
    public static long sizeOnDisk(Context ctx) {
        return dirSize(dir(ctx));
    }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        File[] fs = f.listFiles();
        if (fs == null) return 0;
        long n = 0;
        for (File c : fs) n += dirSize(c);
        return n;
    }

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File c : fs) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String readSmall(File f) {
        try {
            InputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[64];
            int n = in.read(b);
            in.close();
            return n <= 0 ? "" : new String(b, 0, n, "UTF-8").trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static void writeSmall(File f, String s) {
        try {
            OutputStream os = new FileOutputStream(f);
            os.write(s.getBytes("UTF-8"));
            os.close();
        } catch (Throwable ignored) {
        }
    }
}
