package io.github.wlmosv_png.wpaforge.wps;

/**
 * **真实协议日志**回归（1.9.106）。
 *
 * <h3>为什么这条测试比其它 WPS 测试更重要</h3>
 * 其它测试用的是合成日志：自己写的字符串，再断言自己写的规则。
 * 那只能证明「规则和字符串自洽」，证明不了「规则对得上真实设备吐出来的东西」。
 *
 * <p>本测试的夹具是 **wpa_supplicant 2.10 在真实 WSC 会话里输出的原始行**，
 * 由作者在 2026-12-20 于本机实跑得到（Debian linux 6.12 + mac80211_hwsim
 * 虚拟 802.11 链路，AP=hostapd+WPS，客户端=wpa_supplicant 2.10，
 * 与 app 打包的 supplicant 同版本）。两次会话只有 PIN 不同：
 *
 * <pre>
 *   PIN 12345670（正确）→ M2 → E-Hash1/2 → M4(M5) → M6(M7) → M8(Credential)
 *                        → "Registrar proved knowledge of the first half"
 *                        → "Registrar proved knowledge of the second half"
 *                        → "WPS: Negotiation completed successfully"
 *                        → 落盘 psk="labtest12345" 且 wpa_state=COMPLETED
 *
 *   PIN 12345678（错，前 4 位与正确值相同）→ M2 → E-Hash1/2 → M4 → M6
 *                        → "WPS: Registrar proved knowledge of the first half of the device password"
 *                        → "WPS-FAIL msg=10 config_error=18"
 *                        → AP 侧 "WPS: Full PIN information revealed and negotiation failed"
 * </pre>
 *
 * <h3>钉住的三条</h3>
 * <ol>
 *   <li>命中（M8 + 凭据）必须被判成 SUCCESS —— 这是「能用」的定义；</li>
 *   <li>错 PIN 绝不能被判成 SUCCESS —— 这是「不能骗人」的底线；</li>
 *   <li>错 PIN 里「前 4 位通过、后 4 位错」必须被如实拆开：hash1 通过、
 *       hash2 未通过、且 {@code failed} 为真（界面据此同时说清两件事）。</li>
 * </ol>
 */
public final class WpsRealLogTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    /** 真实日志：PIN 正确那次（节选自客户端 supplicant 的 -dd 输出）。 */
    private static final String LOG_PIN_OK =
            "EAP-WSC: MESG -> MESG\n"
            + "WPS: Processing received message (len=112 op_code=4)\n"
            + "WPS: Received WSC_MSG\n"
            + "WPS: Received M4\n"
            + "WPS: Registrar proved knowledge of the first half of the device password\n"
            + "WPS: Received M6\n"
            + "WPS: Registrar proved knowledge of the second half of the device password\n"
            + "WPS: Received M8\n"
            + "WPS: Encrypted Settings - hexdump(len=96): ac 95 26 0e b5 ad 55 92\n"
            + "WPS: Processing decrypted Encrypted Settings attribute\n"
            + "WPS: Received Credential\n"
            + "WPS: Process Credential\n"
            + "WPS: SSID - hexdump_ascii(len=12):\n"
            + "WPS: Authentication Type: 0x20\n"
            + "WPS: Encryption Type: 0x8\n"
            + "WPS: Network Key - hexdump(len=12): [REMOVED]\n"
            + "WPS: Replace WPS network block based on the received credential\n"
            + "EAP-WSC: MESG -> FAIL\n"
            + "WPS: Network configuration replaced - try to associate with the received credential (freq=2437)\n"
            + "WPA: Key negotiation completed with 02:00:00:00:00:00 [PTK=CCMP GTK=CCMP]\n"
            + "wlan1: CTRL-EVENT-CONNECTED - Connection to 02:00:00:00:00:00 completed\n";

    /** 真实日志：PIN 错误那次（12345678 —— 前 4 位与正确值 12345670 相同）。 */
    private static final String LOG_PIN_WRONG =
            "WPS: Processing received message (len=152 op_code=4)\n"
            + "WPS: Received WSC_MSG\n"
            + "WPS: Received M2\n"
            + "WPS:  * E-Hash1\n"
            + "WPS: E-Hash1 - hexdump(len=32): 50 e7 be dd 6f d1 09 74 80 b0 f7 e6\n"
            + "WPS:  * E-Hash2\n"
            + "WPS: E-Hash2 - hexdump(len=32): dc ea f2 eb 14 f3 c3 76 3e c7 35 21\n"
            + "WPS: Received M4\n"
            + "WPS: Registrar proved knowledge of the first half of the device password\n"
            + "WPS: Received M6\n"
            + "wlan1: WPS-FAIL msg=10 config_error=18\n"
            + "WPS:  * Configuration Error (18)\n"
            + "EAP: Received EAP-Failure\n"
            + "WPS: PIN registration with 02:00:00:00:00:00 did not succeed\n";

    public static void main(String[] args) {
        System.out.println("=== 真实 WSC 日志判据回归 ===");

        // ── 1. 命中那次：必须是 SUCCESS ────────────────────────────────
        {
            WpsProtoLog.Result r = WpsProtoLog.parse(LOG_PIN_OK);
            ok("正确 PIN：判为 SUCCESS（拿到凭据）",
                    r.verdict == WpsProtoLog.Verdict.SUCCESS, r.verdict.name());
            ok("正确 PIN：sawTerminal 为真", r.sawTerminal, "");
            ok("正确 PIN：E-Hash1 通过", r.hash1 == 1, "" + r.hash1);
            ok("正确 PIN：E-Hash2 通过", r.hash2 == 1, "" + r.hash2);
            ok("正确 PIN：sawMessageExchange 为真", r.sawMessageExchange, "");
            ok("正确 PIN：没有把正常结束误判成失败",
                    !r.failed || r.sawEapFailure == false, "把 EAP-WSC 的正常收尾当成失败");
            ok("正确 PIN：文案含「凭据」",
                    WpsProtoLog.verdictText(r.verdict, true).contains("凭据"),
                    WpsProtoLog.verdictText(r.verdict, true));
        }

        // ── 2. 错 PIN 那次：绝不能是 SUCCESS ──────────────────────────
        {
            WpsProtoLog.Result r = WpsProtoLog.parse(LOG_PIN_WRONG);
            ok("错 PIN：不得判为 SUCCESS",
                    r.verdict != WpsProtoLog.Verdict.SUCCESS, r.verdict.name());
            ok("错 PIN：mark 为失败", r.failed, "failed=false 会让界面把失败说成进行中");
            ok("错 PIN：捕获 WPS-FAIL msg=10", r.failMsg == 10, "" + r.failMsg);
            ok("错 PIN：捕获 config_error=18", r.failConfigError == 18, "" + r.failConfigError);
            ok("错 PIN：E-Hash1 通过（前 4 位确实对）", r.hash1 == 1, "" + r.hash1);
            ok("错 PIN：E-Hash2 未通过（后 4 位错）", r.hash2 == 0, "" + r.hash2);
            ok("错 PIN：结论是「前 4 位正确」而不是「成功」",
                    r.verdict == WpsProtoLog.Verdict.PREFIX_OK, r.verdict.name());
        }

        // ── 2b. 真机实测：M2D 中止的 AP（PIN 从未被校验）─────────────
        /* 夹具来自 2026-12-20 真机：Honor HLB-600（SSID 贵常发艺）。
         * 它收到 M1 后回 M2D（只有版本与 nonce，没有 Encrypted Settings），
         * 我们回 WSC_ACK，它立刻 EAP-Failure。整场没有 M3/M4/M5/M6，也没有 E-Hash。 */
        {
            String log = "WPS: Processing received message (len=206 op_code=4)\n"
                    + "WPS: Received WSC_MSG\n"
                    + "WPS: Received M2D\n"
                    + "WPS: Manufacturer - hexdump_ascii(len=20): 48 6f 6e 6f 72\n"
                    + "wlan0: WPS-M2D dev_password_id=0 config_error=0\n"
                    + "WPS: Building Message WSC_ACK\n"
                    + "EAP: Received EAP-Failure\n";
            WpsProtoLog.Result r = WpsProtoLog.parse(log);
            ok("M2D 中止：判为 ABORT_AFTER_M2D",
                    r.verdict == WpsProtoLog.Verdict.ABORT_AFTER_M2D, r.verdict.name());
            ok("M2D 中止：PIN 明确是「未被校验」", !r.pinEvaluated,
                    "pinEvaluated=true 会让界面说成「PIN 被判错」——那是编造原因");
            ok("M2D 中止：hash1/hash2 都为 0", r.hash1 == 0 && r.hash2 == 0, "");
            ok("M2D 中止：文案写明 PIN 未被校验",
                    WpsProtoLog.verdictText(r.verdict, true).contains("PIN 未被校验"),
                    WpsProtoLog.verdictText(r.verdict, true));
            ok("M2D 中止：文案不再说「不接受外部 PIN 注册」这种含糊说法",
                    !WpsProtoLog.verdictText(r.verdict, true).contains("不接受外部 PIN 注册"),
                    WpsProtoLog.verdictText(r.verdict, true));
        }

        // ── 2c. 对照：真的校验过 PIN 的失败必须标记为「已校验」──────
        {
            WpsProtoLog.Result r = WpsProtoLog.parse(LOG_PIN_WRONG);
            ok("错 PIN（有 E-Hash）：pinEvaluated 为真", r.pinEvaluated,
                    "把「校验过」说成「没校验」同样不诚实");
        }

        // ── 3. 文案不得再承诺已移除的「第 2 阶段」 ────────────────────
        {
            String t = WpsProtoLog.verdictText(WpsProtoLog.Verdict.PREFIX_OK, true);
            ok("PREFIX_OK 文案不含「继续后 3 位」（折半已移除）",
                    !t.contains("继续后 3 位"), t);
            ok("PREFIX_OK 文案陈述「前 4 位正确」", t.contains("前 4 位正确"), t);
        }

        // ── 4. 两份日志的判据必须彼此可分（不能都判同一个）────────────
        {
            WpsProtoLog.Result a = WpsProtoLog.parse(LOG_PIN_OK);
            WpsProtoLog.Result b = WpsProtoLog.parse(LOG_PIN_WRONG);
            ok("同一套规则能把「命中」与「错 PIN」区分开",
                    a.verdict != b.verdict, a.verdict + " vs " + b.verdict);
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
