package io.github.wlmosv_png.wpaforge.audit;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;

import io.github.wlmosv_png.wpaforge.L;
import io.github.wlmosv_png.wpaforge.Prefs;

/**
 * 全链路环境诊断。
 *
 * <h3>为什么需要它</h3>
 * 用户报障时只能看到「没连上」「跳过判定」这类结果，看不到**卡在哪一层**。
 * 判定链有 4 层判据，执行通道只有 Root（su + cmd wifi），
 * 任何一层不通，表现都是同一句「没判定」。
 *
 * 这个类把每一层能测的都测一遍，逐项给出「通了 / 不通 / 为什么」，
 * 结果既打到界面也写进日志文件，用户直接发出来就能定位。
 *
 * <h3>双语（2026-12-05）</h3>
 * 本类的每一行都会原样出现在「通道自检」弹窗与日志文件里，
 * 是用户**直接阅读**的界面文本，因此必须走 {@link L#s}。
 * 此前整段硬编码中文，英文界面下会看到一整屏中文诊断。
 */
public final class EnvDiagnostics {

    /** 诊断结果 */
    public static final class Report {
        public final StringBuilder text = new StringBuilder();
        public boolean allCriticalOk = true;

        public void line(String s) {
            text.append(s).append('\n');
        }

        /** 关键项失败时标记（不影响非关键项） */
        public void failCritical() {
            allCriticalOk = false;
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    private EnvDiagnostics() {}

    /**
     * 跑一遍完整诊断。
     *
     * @param mode     当前执行方式（Prefs.MODE_*）
     * @param shell    shell 通道（可能为 null）
     */
    public static Report run(Context ctx, int mode, CrackEngine.ShellChannel shell) {
        Report r = new Report();

        r.line(L.s("══════ 环境诊断 ══════", "══════ Environment diagnostics ══════"));

        // ---------- 1. 设备与系统 ----------
        r.line(L.s("① 设备环境", "1. Device"));
        r.line(L.s("  厂商/型号: ", "  Vendor/model: ")
                + Build.MANUFACTURER + " " + Build.MODEL);
        r.line("  Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        r.line(L.s("  安全补丁: ", "  Security patch: ") + Build.VERSION.SECURITY_PATCH);
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?";
        r.line("  ABI: " + abi);
        r.line("");

        // ---------- 2. 权限 ----------
        r.line(L.s("② 应用权限", "2. App permissions"));
        checkPerm(r, ctx, android.Manifest.permission.ACCESS_FINE_LOCATION,
                L.s("定位（Android 12 以下扫描必需）", "Location (required for scanning below Android 12)"));
        if (Build.VERSION.SDK_INT >= 33) {
            checkPerm(r, ctx, "android.permission.NEARBY_WIFI_DEVICES",
                    L.s("附近设备（Android 13+ 扫描必需）", "Nearby devices (required for scanning on Android 13+)"));
        }
        checkPerm(r, ctx, android.Manifest.permission.ACCESS_WIFI_STATE,
                L.s("读取 WiFi 状态", "Read Wi-Fi state"));
        checkPerm(r, ctx, android.Manifest.permission.CHANGE_WIFI_STATE,
                L.s("修改 WiFi 状态", "Change Wi-Fi state"));
        checkPerm(r, ctx, android.Manifest.permission.ACCESS_NETWORK_STATE,
                L.s("读取网络状态", "Read network state"));
        r.line("");

        // ---------- 3. 执行通道 ----------
        r.line(L.s("③ 执行通道（模式: ", "3. Execution channel (mode: ")
                + modeName(mode) + L.s("）", ")"));

        {
            r.line(L.s("  · Root 模式", "  · Root mode"));
            String id = io.github.wlmosv_png.wpaforge.audit.RootProber.exec(
                    null, new String[]{"su", "-c", "id"}, 12000);
            if (id == null) {
                r.line(L.s("    ✗ su 不可用 —— 未 root 或未授予本应用 root",
                        "    ✗ su unavailable — not rooted, or root not granted to this app"));
                r.failCritical();
            } else if (!id.contains("uid=0")) {
                r.line(L.s("    ✗ su 返回非 root: ", "    ✗ su returned non-root: ") + id.trim());
                r.failCritical();
            } else {
                r.line(L.s("    ✓ root 可用 (", "    ✓ root available (") + id.trim() + ")");
            }
        }
        r.line("");

        // ---------- 4. shell 通道实测 ----------
        if (shell != null) {
            r.line(L.s("④ shell 通道实测", "4. Shell channel probe"));
            long t0 = System.currentTimeMillis();
            String st = null;
            try { st = shell.exec("cmd wifi status", 8000); } catch (Throwable t) {
                r.line(L.s("    ✗ exec 抛异常: ", "    ✗ exec threw: ") + t.getClass().getSimpleName());
            }
            long cost = System.currentTimeMillis() - t0;
            r.line("    cmd wifi status: "
                    + (st == null
                        ? L.s("无返回", "no output")
                        : (st.trim().isEmpty() ? L.s("返回空", "empty output") : "OK"))
                    + L.s("（", " (") + cost + "ms" + L.s("）", ")"));
            if (st == null || st.trim().isEmpty()) {
                r.line(L.s("    ✗ shell 命令没有输出 —— 通道未真正生效",
                        "    ✗ shell command produced no output — channel not actually working"));
                r.failCritical();
            } else {
                String cur = StatusParser.currentSsid(st);
                r.line(L.s("    当前 SSID: ", "    Current SSID: ")
                        + (cur == null ? L.s("（未连接）", "(not connected)") : cur));
            }

            // logcat 可读性
            //
            // 一次性探测会误报：此刻系统可能刚好没有这个 tag 的新日志
            // （实测：同一台机器上有时读到 300+ 行、有时读到 0 行，
            //   系统对每个进程有日志配额；而 App 自己的通道自检曾据此打印过
            //   「logcat 可读: 否」，误导排查方向）。
            // 改成两步探测：先立即读一次，没内容就等 600ms 再读一次；
            // 仍为空时说明「本刻未读到」而不是断言「不可读」。
            String log = WifiStateLog.read(shell, 50);
            boolean logOk = log != null && !log.trim().isEmpty();
            if (!logOk) {
                try { Thread.sleep(600); } catch (InterruptedException ignored) {}
                String log2 = WifiStateLog.read(shell, 50);
                logOk = log2 != null && !log2.trim().isEmpty();
            }
            if (logOk) {
                r.line(L.s("    logcat 可读: 是（判定可用「状态机日志」层）",
                        "    logcat readable: yes (the state-machine log layer can be used)"));
            } else {
                r.line(L.s("    logcat 可读: 本刻未读到内容（可能本刻无新日志，或系统日志配额丢弃）；"
                                + "判定会自动回退到 status+netId 层，这不代表通道不可用",
                        "    logcat readable: nothing this moment (no new lines, or the system "
                                + "log quota dropped them); the verdict falls back to the status+netId "
                                + "layer — this does not mean the channel is broken"));
            }

            // list-networks（netId 归因需要）
            String nets = null;
            try { nets = shell.exec("cmd wifi list-networks", 5000); } catch (Throwable ignored) {}
            r.line("    list-networks: "
                    + (nets != null && nets.contains("SSID") ? "OK" : L.s("无输出", "no output")));
            r.line("");
        } else {
            r.line(L.s("④ shell 通道: 未设置", "4. Shell channel: not set"));
            r.line("");
        }

        // ---------- 5. 判定信号 ----------
        r.line(L.s("⑤ 判定信号", "5. Verdict signals"));
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            String cur = null;
            if (wm != null && wm.getConnectionInfo() != null) {
                cur = wm.getConnectionInfo().getSSID();
                if (cur != null && cur.startsWith("\"") && cur.endsWith("\"") && cur.length() >= 2) {
                    cur = cur.substring(1, cur.length() - 1);
                }
            }
            boolean known = cur != null && !cur.isEmpty() && !"<unknown ssid>".equals(cur);
            r.line(L.s("    WifiInfo 当前 SSID: ", "    WifiInfo current SSID: ")
                    + (known ? cur : L.s("读不到", "unreadable"))
                    + (known ? "" : L.s(" （⚠ 缺定位权限时读不到，会严重影响判定）",
                            " (⚠ unreadable without location permission; this badly hurts the verdict)")));
            if (!known) {
                r.line(L.s("    ⚠ 若刚连上网络仍读不到，请检查定位权限是否已授予",
                        "    ⚠ If it stays unreadable right after connecting, check the location permission"));
            }
        } catch (Throwable t) {
            r.line(L.s("    ✗ 读 WifiInfo 失败: ", "    ✗ Reading WifiInfo failed: ")
                    + t.getClass().getSimpleName());
        }
        r.line("");

        r.line(L.s("══════ 诊断结束 ══════", "══════ End of diagnostics ══════"));
        if (!r.allCriticalOk) {
            r.line(L.s("结论: 有关键项不通，先解决上面标 ✗ 的条目。",
                    "Conclusion: a critical item failed — fix the ✗ entries above first."));
        } else {
            r.line(L.s("结论: 环境检查通过。若仍判不出，请看每次尝试的分层日志。",
                    "Conclusion: environment OK. If verdicts still fail, read the per-attempt layered log."));
        }

        return r;
    }

    private static void checkPerm(Report r, Context ctx, String perm, String label) {
        try {
            int res = ctx.checkSelfPermission(perm);
            boolean ok = res == PackageManager.PERMISSION_GRANTED;
            r.line("  " + (ok ? "✓" : "✗") + " " + label);
            if (!ok && perm.contains("LOCATION")) {
                r.line(L.s("      → 缺定位权限会让扫描/判定拿不到 SSID",
                        "      → Without location permission, scanning/verdict cannot read the SSID"));
            }
        } catch (Throwable t) {
            r.line("  ? " + label + L.s("（无法查询）", " (query failed)"));
        }
    }

    private static String yesNo(boolean b) {
        return b ? L.s("是", "yes") : L.s("否", "no");
    }

    private static String modeName(int mode) {
        return "Root";
    }
}
