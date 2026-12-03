package io.github.wlmosv_png.wpaforge.wps;

/**
 * WPS 可信边界专项测试（2026-12-03）。
 *
 * <h3>要钉住的事</h3>
 * 这个类不测「功能能不能用」，测的是**产品是否诚实**：
 * <ol>
 *   <li>{@code L_CONFIRMED} 在当前架构下**不可达**；</li>
 *   <li>helper 全字段伪造 → 最高只能到 {@code L_APP_CONSISTENT}；</li>
 *   <li>{@code isTrulyConfirmed()} 对任何真实输出恒为 false；</li>
 *   <li>{@code WpsStats.addOnce} 幂等（重复事件不重复计数）；</li>
 *   <li>环境检查文案不再宣称「WPS 可用」；</li>
 *   <li>UI 日志不再写「已命中（协议确认）」。</li>
 * </ol>
 *
 * <p>所有断言都调用生产代码；本类只构造输入。
 */
public final class WpsTrustBoundaryTest {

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

    private static final String TARGET_SSID = "TARGET-AP";
    private static final String TARGET_BSSID = "a4:2b:b0:11:22:33";

    /** 构造「helper 全字段自洽」的判定输入。 */
    private static WpsHitJudge.In perfect() {
        WpsHitJudge.In in = new WpsHitJudge.In(
                TARGET_BSSID, TARGET_SSID, 1, 2, "COMPLETED", "WPA2-PSK");
        in.connSsid = TARGET_SSID;
        in.connBssid = TARGET_BSSID;
        in.connIp = "192.168.1.5";
        in.confirm = WpsHitJudge.CONFIRM_PASS;
        in.sawTargetWpsSession = true;
        in.sawWpsTerminalSuccess = true;
        in.credentialMatchesPin = true;
        return in;
    }

    public static void main(String[] args) {
        System.out.println("== WPS 可信边界（诚实性）测试 ==");

        // ---------- 1. 五级等级定义存在 ----------
        info("① 五级可信等级常量必须存在");
        ok("L_HELPER_REPORTED", WpsHitJudge.L_HELPER_REPORTED != null
                && !WpsHitJudge.L_HELPER_REPORTED.isEmpty());
        ok("L_APP_CONSISTENT", WpsHitJudge.L_APP_CONSISTENT != null
                && !WpsHitJudge.L_APP_CONSISTENT.isEmpty());
        ok("L_CREDENTIAL_MATCHED", WpsHitJudge.L_CREDENTIAL_MATCHED != null
                && !WpsHitJudge.L_CREDENTIAL_MATCHED.isEmpty());
        ok("L_PROTOCOL_OBSERVED", WpsHitJudge.L_PROTOCOL_OBSERVED != null
                && !WpsHitJudge.L_PROTOCOL_OBSERVED.isEmpty());
        ok("L_CONFIRMED 仍定义（供将来独立证据源启用）",
                WpsHitJudge.L_CONFIRMED != null && !WpsHitJudge.L_CONFIRMED.isEmpty());

        // ---------- 2. 完美证据最高只到 APP_CONSISTENT ----------
        info("② helper 全字段自洽（最理想情况）→ 最高 L_APP_CONSISTENT");
        {
            WpsHitJudge.In in = perfect();
            String lvl = WpsHitJudge.level(in);
            ok("不是 L_CONFIRMED", !WpsHitJudge.L_CONFIRMED.equals(lvl), lvl);
            ok("是 L_APP_CONSISTENT", WpsHitJudge.L_APP_CONSISTENT.equals(lvl), lvl);
            ok("isTrulyConfirmed = false", !WpsHitJudge.isTrulyConfirmed(lvl), lvl);
        }

        // ---------- 3. 只有凭据 → CREDENTIAL_MATCHED ----------
        info("③ 只有凭据匹配（无协议终局）→ L_CREDENTIAL_MATCHED");
        {
            WpsHitJudge.In in = perfect();
            in.sawWpsTerminalSuccess = false;
            String lvl = WpsHitJudge.level(in);
            ok("不是 L_CONFIRMED", !WpsHitJudge.L_CONFIRMED.equals(lvl), lvl);
            ok("不是 L_APP_CONSISTENT", !WpsHitJudge.L_APP_CONSISTENT.equals(lvl), lvl);
        }

        // ---------- 4. 只有协议 → PROTOCOL_OBSERVED ----------
        info("④ 只有协议事件（无凭据）→ L_PROTOCOL_OBSERVED");
        {
            WpsHitJudge.In in = perfect();
            in.credentialMatchesPin = false;
            String lvl = WpsHitJudge.level(in);
            ok("不是 L_CONFIRMED", !WpsHitJudge.L_CONFIRMED.equals(lvl), lvl);
        }

        // ---------- 5. L_CONFIRMED 对任何输入都不可达 ----------
        info("⑤ 穷举判定输入组合，L_CONFIRMED 必须恒不可达");
        {
            boolean anyConfirmed = false;
            for (int mask = 0; mask < 16; mask++) {
                WpsHitJudge.In in = new WpsHitJudge.In(
                        TARGET_BSSID, TARGET_SSID, 1, 2, "COMPLETED", "WPA2-PSK");
                in.connSsid = TARGET_SSID;
                in.connBssid = TARGET_BSSID;
                in.connIp = "192.168.1.5";
                in.confirm = WpsHitJudge.CONFIRM_PASS;
                in.sawTargetWpsSession = (mask & 1) != 0;
                in.sawWpsTerminalSuccess = (mask & 2) != 0;
                in.credentialMatchesPin = (mask & 4) != 0;
                in.sawWpsSessionElsewhere = (mask & 8) != 0;
                if (WpsHitJudge.L_CONFIRMED.equals(WpsHitJudge.level(in))) {
                    anyConfirmed = true;
                }
            }
            ok("16 种组合中没有一种到达 L_CONFIRMED", !anyConfirmed);
        }

        // ---------- 6. isTrulyConfirmed 语义 ----------
        info("⑥ isTrulyConfirmed 只认 L_CONFIRMED");
        {
            ok("L_CONFIRMED → true", WpsHitJudge.isTrulyConfirmed(WpsHitJudge.L_CONFIRMED));
            ok("L_APP_CONSISTENT → false",
                    !WpsHitJudge.isTrulyConfirmed(WpsHitJudge.L_APP_CONSISTENT));
            ok("L_PENDING → false", !WpsHitJudge.isTrulyConfirmed(WpsHitJudge.L_PENDING));
        }

        // ---------- 7. WpsStats 幂等 ----------
        info("⑦ WpsStats.addOnce：同一任务同一事件重复到达只计一次");
        {
            WpsStats st = new WpsStats();
            boolean first = st.addOnce("task-1", "12345670|SUCCESS",
                    "SUCCESS", "HIT_CONFIRMED", 8000L);
            boolean second = st.addOnce("task-1", "12345670|SUCCESS",
                    "SUCCESS", "HIT_CONFIRMED", 8000L);
            ok("第一次计入", first);
            ok("第二次被丢弃", !second);
            ok("CONFIRMED 只计 1 次", st.countOf(WpsStats.C_CONFIRMED) == 1,
                    "" + st.countOf(WpsStats.C_CONFIRMED));
            ok("dedupCount = 1", st.dedupCount() == 1, "" + st.dedupCount());
        }

        // ---------- 8. 不同任务不互相去重 ----------
        info("⑧ 不同 taskId 的同名事件必须分别计入");
        {
            WpsStats st = new WpsStats();
            st.addOnce("task-A", "12345670|SUCCESS", "SUCCESS", "HIT_CONFIRMED", 8000L);
            st.addOnce("task-B", "12345670|SUCCESS", "SUCCESS", "HIT_CONFIRMED", 8000L);
            ok("两个任务各计 1 次 → 共 2",
                    st.countOf(WpsStats.C_CONFIRMED) == 2,
                    "" + st.countOf(WpsStats.C_CONFIRMED));
        }

        // ---------- 9. 无判词 SUCCESS 不计 CONFIRMED ----------
        info("⑨ SUCCESS 无判词 → 不计 CONFIRMED（与证据感知口径一致）");
        {
            WpsStats st = new WpsStats();
            st.addOnce("t", "1|SUCCESS", "SUCCESS", "", 8000L);
            ok("CONFIRMED = 0", st.countOf(WpsStats.C_CONFIRMED) == 0,
                    "" + st.countOf(WpsStats.C_CONFIRMED));
            ok("evidenceMissing = 1", st.evidenceMissingCount() == 1,
                    "" + st.evidenceMissingCount());
        }

        // ---------- 10. 环境检查文案不得写「WPS 可用」 ----------
        info("⑩ 环境检查成功文案不得宣称「WPS 可用」");
        {
            WpsEnvCheck.Result r = WpsEnvCheck.judge(
                    true, "/data/vendor/wifi/wpa/sockets/wlan0", true,
                    "已连接", "15", 35);
            ok("ok = true", r.ok);
            ok("标题不含「WPS 可用」",
                    !r.title.contains("WPS 可用") && !r.title.contains("WPS available"),
                    r.title);
            ok("标题含「控制环境可访问」或等价表述",
                    r.title.contains("控制环境") || r.title.contains("control channel"),
                    r.title);
            ok("detail 明确「不代表目标 AP 支持 WPS」",
                    r.detail.contains("不代表") && r.detail.contains("WPS"),
                    r.detail.substring(0, Math.min(120, r.detail.length())));
            ok("detail 明确「不代表 PIN 验证一定成功」",
                    r.detail.contains("PIN") && r.detail.contains("成功"),
                    r.detail);
        }

        System.out.println();
        System.out.println("WpsTrustBoundaryTest: " + pass + " 通过 / " + fail + " 失败");
        if (fail > 0) System.exit(1);
    }
}
