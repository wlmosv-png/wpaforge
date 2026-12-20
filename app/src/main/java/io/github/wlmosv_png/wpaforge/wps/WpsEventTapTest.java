package io.github.wlmosv_png.wpaforge.wps;

/**
 * {@link WpsEventTap} 的解析与聚合测试（1.9.102）。
 *
 * <h3>它钉死什么</h3>
 * <ol>
 *   <li><b>拆半判据的语义</b>：只有「M2D 之后还有 WPS 消息」才算前 4 位被接受；
 *       仅 M2D 不算（这正是真机要区分的东西）；</li>
 *   <li><b>顺序敏感</b>：M3 出现在 M2D 之前不得算作「afterM2D」——
 *       防止把上一轮残留的 M3 当成这一轮的进展；</li>
 *   <li><b>FAIL 的结构化字段</b>：msg / config_error 要能取到，用于区分
 *       「PIN 错」与「设备忙 / 通道问题」；</li>
 *   <li><b>可读性三态</b>：空样本 = UNKNOWN（未测），有样本但无 WPS 事件 =
 *       NOT_OBSERVED（本次未观测到）；两者**不得**被当成「失败」；</li>
 *   <li><b>增量切片</b>：一次尝试只取自己的事件，不串上一轮的。</li>
 * </ol>
 *
 * <p>纯逻辑，不依赖 Android，也不发起任何网络操作。
 */
public final class WpsEventTapTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    public static void main(String[] args) {
        System.out.println("=== WpsEventTap（协议事件解析） ===");

        // ── 1. normalize ────────────────────────────────────────────────
        ok("normalize 去掉接口名前缀",
                "WPS-M2D dev_password_id=0".equals(
                        WpsEventTap.normalize("wlan0 WPS-M2D dev_password_id=0")),
                WpsEventTap.normalize("wlan0 WPS-M2D dev_password_id=0"));
        ok("normalize 去掉 logcat 前缀",
                "WPS-FAIL msg=5 config_error=15".equals(WpsEventTap.normalize(
                        "12-20 09:32:15.666 23190 23190 I wpa_supplicant: "
                                + "WPS-FAIL msg=5 config_error=15")),
                WpsEventTap.normalize(
                        "12-20 09:32:15.666 23190 23190 I wpa_supplicant: "
                                + "WPS-FAIL msg=5 config_error=15"));
        ok("normalize 保留 CTRL-EVENT- 前缀", WpsEventTap.normalize("CTRL-EVENT-CONNECTED -")
                        .startsWith("CTRL-EVENT-"), "前缀被吃掉");

        // ── 2. 拆半语义：M2D 之后有消息 = 前 4 位被接受 ──────────────────
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample(
                    "WPS-M2D dev_password_id=0 config_error=0", "WPS-M3"));
            ok("M2D → M3：sawAfterM2D=true（前 4 位被接受）", f.sawAfterM2D && f.sawM2D,
                    f.toString());
        }
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample(
                    "WPS-M2D dev_password_id=0 config_error=0"));
            ok("仅 M2D：sawAfterM2D=false（前 4 位未被证实）",
                    f.sawM2D && !f.sawAfterM2D, f.toString());
        }

        // ── 3. 顺序敏感：M3 在 M2D 之前不算 ─────────────────────────────
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample("WPS-M3", "WPS-M2D"));
            ok("M3 出现在 M2D 之前不得算作 afterM2D", !f.sawAfterM2D, f.toString());
        }

        // ── 4. 终局与失败 ───────────────────────────────────────────────
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample("WPS-SUCCESS"));
            ok("WPS-SUCCESS → sawTerminalSuccess", f.sawTerminalSuccess, f.toString());
        }
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample("WPS-CRED-RECEIVED"));
            ok("WPS-CRED-RECEIVED 也算协议终局", f.sawTerminalSuccess, f.toString());
        }
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample(
                    "WPS-FAIL msg=5 config_error=15 reason=15 (NO_SESSION)"));
            ok("WPS-FAIL 结构化：msg=5 / config_error=15",
                    f.sawFail && f.failMsg == 5 && f.failConfigError == 15, f.toString());
        }
        {
            WpsEventTap.Facts f = WpsEventTap.parse(WpsEventTap.sample(
                    "WPS-AP-SETUP-LOCKED"));
            ok("WPS-AP-SETUP-LOCKED → sawApLocked", f.sawApLocked, f.toString());
        }

        // ── 5. 可读性三态（**不得**把「未观测到」当成失败） ───────────────
        ok("空样本 = UNKNOWN（未测）",
                WpsEventTap.parse("").readability() == WpsEventTap.Readability.NOT_OBSERVED,
                "空样本被当成 READABLE？");
        ok("无样本列表 = UNKNOWN",
                WpsEventTap.readabilityOf(null) == WpsEventTap.Readability.UNKNOWN,
                "null 列表没返回 UNKNOWN");
        ok("只有非 WPS 事件 = NOT_OBSERVED（不是失败）",
                WpsEventTap.parse(WpsEventTap.sample("CONNECTED", "DISCONNECTED"))
                        .readability() == WpsEventTap.Readability.NOT_OBSERVED,
                "非 WPS 事件被当成 READABLE");
        /* 1.9.102 关键修正：**本地状态事件不能当协议可读证据**。
         * 我们每轮收尾都会发一次 WPS_CANCEL，若把 WPS-CANCEL 当 READABLE，
         * 拆半会永远显示「可用」（假 READABLE）——比不判更糟。 */
        ok("有 M2D（AP 参与） = READABLE",
                WpsEventTap.parse(WpsEventTap.sample("WPS-M2D")).readability()
                        == WpsEventTap.Readability.READABLE, "M2D 没被判为可读");
        ok("WPS-FAIL（AP 明确拒绝） = READABLE",
                WpsEventTap.parse(WpsEventTap.sample("WPS-FAIL msg=5 config_error=15"))
                        .readability() == WpsEventTap.Readability.READABLE,
                "AP 的 FAIL 没被判为可读");
        ok("只有 WPS-CANCEL（本地事件） ≠ READABLE",
                WpsEventTap.parse(WpsEventTap.sample("WPS-CANCEL")).readability()
                        != WpsEventTap.Readability.READABLE,
                "把自己发的 CANCEL 当成协议可读 = 假 READABLE");
        ok("只有 WPS-PIN-ACTIVE（本地事件） ≠ READABLE",
                WpsEventTap.parse(WpsEventTap.sample("WPS-PIN-ACTIVE")).readability()
                        != WpsEventTap.Readability.READABLE,
                "本地状态事件被当成协议可读");
        ok("sawAnyWpsEvent 仍然记录（诊断用）",
                WpsEventTap.parse(WpsEventTap.sample("WPS-CANCEL")).sawAnyWpsEvent,
                "诊断位丢了");

        // ── 6. 增量切片：不串上一轮 ─────────────────────────────────────
        {
            WpsEventTap.Buffer b = new WpsEventTap.Buffer();
            b.append("wlan0 WPS-M2D\n");     // 上一轮残留
            b.begin();                        // 本轮开始
            b.append("wlan0 WPS-FAIL msg=5 config_error=15\n");
            String got = b.sinceMark();
            WpsEventTap.Facts f = WpsEventTap.parse(got);
            ok("增量只含本轮事件（不含上一轮 M2D）",
                    !got.contains("M2D") && f.sawFail, got);
            ok("推进标记后再次取为空",
                    b.sinceMark().trim().isEmpty(), "重复取到了内容");
        }

        // ── 7. 真实日志形态：本机 logcat 的私有行不应被误认 ───────────────
        {
            String native_ = "wlan0: command[CONNECT_STATUS 1], reply:SUCCESS\n"
                    + "wlan0: command[PENDING_TIME 44943935], reply:SUCCESS";
            WpsEventTap.Facts f = WpsEventTap.parse(native_);
            ok("本机「command[...] reply:SUCCESS」不算 WPS 协议事件",
                    !f.sawAnyWpsEvent, f.toString());
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
