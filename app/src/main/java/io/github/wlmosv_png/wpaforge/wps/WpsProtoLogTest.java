package io.github.wlmosv_png.wpaforge.wps;

/**
 * {@link WpsProtoLog} 的判据测试（1.9.103）。
 *
 * <h3>样本全部来自真机实测</h3>
 * 下面每条日志片段都是 OnePlus PJX110 / ColorOS 15 上
 * 自带 wpa_supplicant v2.10 真实输出的形态（无关行已略去）。
 * 期望结论按 **WSC 规范**给出，不复制生产代码的判定逻辑。
 *
 * <h3>钉死的三条</h3>
 * <ol>
 *   <li><b>E-Hash 是权威判据</b>：E-Hash1 匹配 = 前 4 位对，不匹配 = 错；
 *       不能用「M2D 之后有消息」这种启发式替代；</li>
 *   <li><b>ABORT_AFTER_M2D 必须被识别</b>：真机两个 AP 都是
 *       {@code M2D → ACK → EAP-FAILURE}，必须 10 秒收工，不能跑满窗口；</li>
 *   <li><b>没有 M2D 不等于被打</b>：只说明 AP 不在配对窗口，要说「未进入配对」。</li>
 * </ol>
 */
public final class WpsProtoLogTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    public static void main(String[] args) {
        System.out.println("=== WpsProtoLog（-dd 协议日志判据） ===");

        // ── 1. 真机实测形态：M2D → ACK → EAP-FAILURE（Broadcom 系 AP） ──
        {
            String log = ""
                    + "WPS: Received WSC_MSG\n"
                    + "WPS: Received M2D\n"
                    + "wlan0: WPS-M2D dev_password_id=0 config_error=0\n"
                    + "WPS: Building Message WSC_ACK\n"
                    + "EAP-WSC: Sending out 60 bytes (message sent completely)\n"
                    + "EAP: Received EAP-Failure\n"
                    + "wlan0: CTRL-EVENT-EAP-FAILURE EAP authentication failed\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("M2D→ACK→EAP-FAILURE 判 ABORT_AFTER_M2D（early-fail）",
                    r.verdict == WpsProtoLog.Verdict.ABORT_AFTER_M2D, r.toString());
            ok("ABORT_AFTER_M2D 时不允许继续跑（省掉 12000 次）",
                    !r.continueAllowed(), "仍允许继续");
            ok("ABORT_AFTER_M2D 是终局（不必等满窗口）", r.terminal(), "不算终局");
            ok("M2D 事实被记录", r.sawM2D, "sawM2D=false");
        }

        // ── 2. E-Hash1 不匹配 = 前 4 位错 ────────────────────────────────
        {
            String log = ""
                    + "WPS: Received M2D\n"
                    + "WPS: Received M4\n"
                    + "WPS: E-Hash1 derived from E-S1 does not match with the pre-committed value\n"
                    + "EAP: Received EAP-Failure\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("E-Hash1 不匹配 → PREFIX_WRONG",
                    r.verdict == WpsProtoLog.Verdict.PREFIX_WRONG, r.toString());
            ok("PREFIX_WRONG 允许继续（换下一个前缀）", r.continueAllowed(), "被误判为终止");
        }

        // ── 3. E-Hash1 匹配 = 前 4 位对 ─────────────────────────────────
        {
            String log = ""
                    + "WPS: Received M2D\n"
                    + "WPS: Received M4\n"
                    + "WPS: Enrollee proved knowledge of the first half of the device password\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("E-Hash1 匹配 → PREFIX_OK",
                    r.verdict == WpsProtoLog.Verdict.PREFIX_OK, r.toString());
            ok("PREFIX_OK 表示交换真的起来了", r.sawMessageExchange, "sawMessageExchange=false");
        }

        // ── 4. 两个 Hash 都过 = 整条 PIN 对 ─────────────────────────────
        {
            String log = ""
                    + "WPS: Received M2D\nWPS: Received M4\nWPS: Received M6\n"
                    + "WPS: Enrollee proved knowledge of the first half of the device password\n"
                    + "WPS: Enrollee proved knowledge of the second half of the device password\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("E-Hash1+2 都匹配 → PIN_OK", r.verdict == WpsProtoLog.Verdict.PIN_OK, r.toString());
            ok("PIN_OK 不再继续", !r.continueAllowed(), "仍允许继续");
        }

        // ── 5. 成功：M8 / WPS-SUCCESS 优先于一切 ────────────────────────
        {
            String log = ""
                    + "WPS: Received M2D\nWPS: Received M8\n"
                    + "WPS: Enrollee proved knowledge of the first half of the device password\n"
                    + "wlan0: WPS-SUCCESS\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("有 M8/WPS-SUCCESS → SUCCESS（优先级最高）",
                    r.verdict == WpsProtoLog.Verdict.SUCCESS, r.toString());
        }

        // ── 6. 锁定优先于 E-Hash ────────────────────────────────────────
        {
            String log = "WPS: Received M2D\nwlan0: WPS-AP-SETUP-LOCKED\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("AP Setup Locked → AP_LOCKED", r.verdict == WpsProtoLog.Verdict.AP_LOCKED, r.toString());
            ok("锁定后不允许继续（避免越打越锁）", !r.continueAllowed(), "仍允许继续");
        }

        // ── 7. 没有 M2D：不是「被打」，是「没进配对」 ─────────────────────
        {
            WpsProtoLog.Result r = WpsProtoLog.parse("CTRL-EVENT-SCAN-RESULTS\n");
            ok("无 M2D 且无 EAP 失败 → NO_M2D", r.verdict == WpsProtoLog.Verdict.NO_M2D, r.toString());
            ok("NO_M2D 文案说明「未进入配对」而不说「失败」",
                    WpsProtoLog.verdictText(WpsProtoLog.Verdict.NO_M2D, true).contains("没有进入"),
                    WpsProtoLog.verdictText(WpsProtoLog.Verdict.NO_M2D, true));
        }

        // ── 8. 有 EAP 失败但完全没有 WPS：通道/兼容问题 ──────────────────
        {
            WpsProtoLog.Result r = WpsProtoLog.parse("EAP: Received EAP-Failure\n");
            ok("无 WPS 消息 + EAP 失败 → EAP_FAIL_NO_WPS",
                    r.verdict == WpsProtoLog.Verdict.EAP_FAIL_NO_WPS, r.toString());
        }

        // ── 9. WPS-FAIL 的结构化原因 ────────────────────────────────────
        {
            String log = "WPS: Received M2D\nWPS: Received M4\n"
                    + "wlan0: WPS-FAIL msg=5 config_error=15\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("WPS-FAIL 结构化字段被解析（msg=5 / config_error=15）",
                    r.failMsg == 5 && r.failConfigError == 15, r.toString());
        }

        // ── 10. 进行中：有 M2D 但既没失败也没结论 ────────────────────────
        {
            WpsProtoLog.Result r = WpsProtoLog.parse("WPS: Received M2D\n");
            ok("只有 M2D、没有失败 → RUNNING（还要等）",
                    r.verdict == WpsProtoLog.Verdict.RUNNING, r.toString());
            ok("RUNNING 不是终局", !r.terminal(), "被当成终局");
        }

        // ── 11. 空日志 / null 不崩、不误判 ──────────────────────────────
        {
            ok("空日志 → RUNNING（不是 NO_M2D，避免过早下结论）",
                    WpsProtoLog.parse("").verdict == WpsProtoLog.Verdict.RUNNING,
                    WpsProtoLog.parse("").toString());
            ok("null 日志 → RUNNING",
                    WpsProtoLog.parse(null).verdict == WpsProtoLog.Verdict.RUNNING, "null 崩了");
        }

        // ── 12. 摘录不含凭据（只留 WPS/EAP 行） ──────────────────────────
        {
            String log = "WPS: Received M2D\npsk=deadbeefcafe\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("摘录只含 WPS/EAP 行，不夹带 psk",
                    !r.excerpt.contains("deadbeef"), r.excerpt);
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
