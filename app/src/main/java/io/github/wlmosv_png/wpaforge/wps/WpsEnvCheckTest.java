package io.github.wlmosv_png.wpaforge.wps;

/**
 * WPS 运行环境检查的离线测试（2026-12-03）。
 *
 * <h3>要挡住的事故</h3>
 * ① 把「破解的 Android 11 门槛」直接套到 WPS 上 —— WPS 走 supplicant
 *    socket，与 {@code cmd wifi connect-network} 无关，8~10 理论上能跑；
 * ② 反过来对 8~10 说「一定能用」—— 真正的门槛是 socket 能不能连通；
 * ③ 失败时只给一句「不可用」，用户不知道是 root、socket 还是 SELinux。
 *
 * <p>本类只测「什么探测组合 → 什么结论」，真机探测不在本类范围。
 */
public final class WpsEnvCheckTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) {
            pass++;
            System.out.println("  OK   " + name);
        } else {
            fail++;
            System.out.println("  FAIL " + name + "   " + detail);
        }
    }

    private static void ok(String name, boolean cond) {
        ok(name, cond, "");
    }

    private static void info(String s) {
        System.out.println("  ·    " + s);
    }

    private static final String SOCK = "/data/vendor/wifi/wpa/sockets/wlan0";

    public static void main(String[] args) {
        System.out.println("== WPS 运行环境检查（离线）==");

        // ---------- 1. 全通过 ----------
        info("① 三项都过 → 可用");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    true, SOCK, true, "已连接", "11", 30);
            ok("ok = true", r.ok);
            ok("failedKey 为空", r.failedKey.isEmpty(), r.failedKey);
            /* 2026-12-03 可信边界整改：标题不再写「WPS 可用」——
             * 那会让用户以为目标 AP 能打、PIN 一定成功。
             * 现在只声称「本机控制环境可访问」。 */
            ok("title 声明的是「控制环境可访问」而非「WPS 可用」",
                    r.title.contains("控制环境") || r.title.contains("control channel"),
                    r.title);
            ok("title 不含「WPS 可用」",
                    !r.title.contains("WPS 可用") && !r.title.contains("WPS available"),
                    r.title);
        }

        // ---------- 2. Android 8~10 只要 socket 通就该可用 ----------
        info("② Android 8 / 9 / 10 —— 不能因为版本低就判不可用");
        {
            String[][] vers = {{"8.0.0", "26"}, {"9", "28"}, {"10", "29"}};
            for (String[] v : vers) {
                WpsEnvCheck.Result r = WpsEnvCheck.judge(
                        true, SOCK, true, "已连接", v[0], Integer.parseInt(v[1]));
                ok("Android " + v[0] + " socket 通 → 可用", r.ok,
                        "title=" + r.title + " key=" + r.failedKey);
            }
        }

        // ---------- 3. Android 11+ 但 socket 不通 → 不可用 ----------
        info("③ Android 11+ 但 socket 连不上 → 仍然不可用（版本不是保证）");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    true, SOCK, false, "连不上", "14", 34);
            ok("ok = false", !r.ok);
            ok("failedKey = no_reply", WpsEnvCheck.K_NO_REPLY.equals(r.failedKey),
                    r.failedKey);
        }

        // ---------- 4. 没 Root ----------
        info("④ 没有 Root → 不可用，且说明是 root 问题");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    false, SOCK, true, "", "13", 33);
            ok("ok = false", !r.ok);
            ok("failedKey = no_root", WpsEnvCheck.K_NO_ROOT.equals(r.failedKey),
                    r.failedKey);
            ok("detail 提到 root", r.detail.toLowerCase().contains("root"), r.detail);
        }

        // ---------- 5. 找不到 socket ----------
        info("⑤ 找不到 socket → 不可用，且列出探测过的目录");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    true, null, false, "未找到任何 supplicant socket", "12", 31);
            ok("ok = false", !r.ok);
            ok("failedKey = no_socket", WpsEnvCheck.K_NO_SOCKET.equals(r.failedKey),
                    r.failedKey);
            ok("detail 提到目录", r.detail.contains("/data/vendor/wifi/wpa/sockets"),
                    r.detail);
        }

        // ---------- 6. 空串 socketPath 等同没找到 ----------
        info("⑥ socketPath 是空串 → 按「没找到」处理");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    true, "", true, "", "13", 33);
            ok("ok = false", !r.ok);
            ok("failedKey = no_socket", WpsEnvCheck.K_NO_SOCKET.equals(r.failedKey),
                    r.failedKey);
        }

        // ---------- 7. 失败优先级：root 先于 socket ----------
        info("⑦ 同时没 root 且没 socket → 先报 root（更根本）");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    false, null, false, "", "13", 33);
            ok("failedKey = no_root", WpsEnvCheck.K_NO_ROOT.equals(r.failedKey),
                    r.failedKey);
        }

        // ---------- 8. 每条失败都给出可操作原因 ----------
        info("⑧ 每条失败都必须说清「为什么」而不是只说不支持");
        {
            WpsEnvCheck.Result noRoot = WpsEnvCheck.judge(false, SOCK, true, "", "13", 33);
            WpsEnvCheck.Result noSock = WpsEnvCheck.judge(true, null, false, "d", "13", 33);
            WpsEnvCheck.Result noReply = WpsEnvCheck.judge(true, SOCK, false, "d", "13", 33);
            ok("no_root 有 detail", noRoot.detail.length() > 50, "" + noRoot.detail.length());
            ok("no_socket 有 detail", noSock.detail.length() > 50, "" + noSock.detail.length());
            ok("no_reply 有 detail", noReply.detail.length() > 50, "" + noReply.detail.length());
            ok("no_reply 提到 socket 路径", noReply.detail.contains(SOCK), noReply.detail);
        }

        // ---------- 9. 检查项清单 ----------
        info("⑨ 检查项清单逐条标出 ✓/✗");
        {
            java.util.List<String> all = WpsEnvCheck.checklist(true, SOCK, true);
            ok("三项全 ✓", all.size() == 3
                    && all.get(0).startsWith("✓")
                    && all.get(1).startsWith("✓")
                    && all.get(2).startsWith("✓"), all.toString());

            java.util.List<String> none = WpsEnvCheck.checklist(false, null, false);
            ok("三项全 ✗", none.size() == 3
                    && none.get(0).startsWith("✗")
                    && none.get(1).startsWith("✗")
                    && none.get(2).startsWith("✗"), none.toString());
        }

        // ---------- 10. 成功文案必须说明「不要求 Android 11」 ----------
        info("⑩ 成功文案要解释 WPS 与破解的门槛不同（避免用户误解）");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(true, SOCK, true, "", "9", 28);
            ok("提到 connect-network 与 WPS 不同",
                    r.detail.contains("connect-network"), r.detail);
            ok("提到不要求 Android 11",
                    r.detail.contains("不要求 Android 11") || r.detail.contains("not require Android 11"),
                    r.detail);
        }

        System.out.println();
        System.out.println("WpsEnvCheckTest: " + pass + " 通过 / " + fail + " 失败");
        if (fail > 0) System.exit(1);
    }
}
