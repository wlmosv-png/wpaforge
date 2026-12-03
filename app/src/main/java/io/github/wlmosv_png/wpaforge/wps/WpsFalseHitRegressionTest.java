package io.github.wlmosv_png.wpaforge.wps;

/**
 * 假命中回归门禁（2026-12-03，P0 修复配套）。
 *
 * <h3>要挡住的事故</h3>
 * 审计复现：{@code status=SUCCESS, hitVerdict="", hitIp="", hitSsid=""}
 * 会得到 {@code verdict=HIT, hitPin=20172527} —— 用户拿着这条 PIN 去连目标，
 * 连不上。触发面是真实的：批量模式下 helper 每条输出两行
 * （{@code PIN=… RESULT=…} 与 {@code HIT …}），App 侧在超时/停止时
 * 直接 {@code p.destroy()}，完全可能截断在两行之间。
 *
 * <h3>本类的契约（全部断言生产代码，不重写判定）</h3>
 * 判命中必须同时满足：
 * <ol>
 *   <li>{@code status} 是 {@code SUCCESS}；</li>
 *   <li>{@code hitVerdict} 是 {@code HIT_CONFIRMED}。</li>
 * </ol>
 * 任何一条不成立 → 不判 HIT、不占 hitPin、不进「已确认」统计。
 * 缺判词的 SUCCESS 单独记 {@code evidenceMissingCount}，既不冒充成功也不静默丢弃。
 *
 * <p>本类只构造输入，判定全部走 {@link WpsEngine} / {@link WpsHitJudge} /
 * {@link WpsController} / {@link WpsStats} 的生产实现。
 */
public final class WpsFalseHitRegressionTest {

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

    private static final String TARGET_BSSID = "a4:2b:b0:11:22:33";
    private static final String TARGET_SSID = "TARGET-AP";

    /** 造一条「helper 侧回来的结果」。 */
    private static WpsController.Result result(String pin, String status, String verdict,
                                               String connSsid, String connBssid,
                                               String ip, int confirm, boolean sess) {
        WpsController.Result r = new WpsController.Result();
        r.pin = pin;
        r.status = status;
        r.hitVerdict = verdict == null ? "" : verdict;
        r.hitSsid = connSsid == null ? "" : connSsid;
        r.hitBssid = connBssid == null ? "" : connBssid;
        r.hitIp = ip == null ? "" : ip;
        r.hitConfirm = confirm;
        r.sawTargetWpsSession = sess;
        r.targetSsid = TARGET_SSID;
        /* 2026-12-03：补 netId 基线。App 侧二次复核会把这两个值带进
         * WpsHitJudge.judge()，而 judge 的第一条规则是
         * 「baseId < 0 || curId < 0 → NO_HIT」。
         * 原来测试不设这两个字段（默认 -1），在没有二次复核时不影响结果，
         * 加上复核后就全都判不出来 —— 这是测试数据不全，不是生产缺陷。 */
        r.baseNetId = 1;
        r.hitNetId = 2;
        /* 2026-12-03 对抗审计：judge 现在把「协议终局」与「凭据匹配」
         * 作为命中的必要条件，测试构造的「完整证据」必须带上这两项，
         * 否则它本来就该判 UNVERIFIED。 */
        r.sawWpsTerminalSuccess = true;
        r.credentialMatchesPin = true;
        return r;
    }

    /** 喂一条结果进会话，返回会话。 */
    private static WpsEngine.Session feed(WpsController.Result r) {
        WpsEngine.Session s = new WpsEngine.Session();
        /* 2026-12-03 对抗审计：Session 必须有目标真值，否则 App 复核
         * 会以「目标真值缺失」fail-closed（这是有意为之的安全行为）。 */
        s.taskTargetSsid = TARGET_SSID;
        s.taskTargetBssid = TARGET_BSSID;
        WpsEngine.observe(s, new WpsEngine.Attempt(r));
        return s;
    }

    /** 复制一份判定输入（便于对同一基线构造多个反例）。 */
    private static WpsHitJudge.In cloneIn(WpsHitJudge.In src) {
        WpsHitJudge.In d = new WpsHitJudge.In();
        d.targetBssid = src.targetBssid;
        d.targetSsid = src.targetSsid;
        d.baseId = src.baseId;
        d.curId = src.curId;
        d.state = src.state;
        d.keyMgmt = src.keyMgmt;
        d.connBssid = src.connBssid;
        d.connSsid = src.connSsid;
        d.connIp = src.connIp;
        d.confirm = src.confirm;
        d.sawTargetWpsSession = src.sawTargetWpsSession;
        d.sawWpsSessionElsewhere = src.sawWpsSessionElsewhere;
        d.sawWpsTerminalSuccess = src.sawWpsTerminalSuccess;
        d.credentialMatchesPin = src.credentialMatchesPin;
        return d;
    }

    private static boolean isHit(WpsEngine.Session s) {
        return WpsEngine.V_HIT.equals(s.verdict);
    }

    public static void main(String[] args) {
        System.out.println("== WPS 假命中回归（2026-12-03 P0）==");

        // ---------- 1. SUCCESS + 空证据 ----------
        info("① SUCCESS + 空判词 / 空 IP / 空 SSID（审计原始复现输入）");
        {
            WpsController.Result r = result("20172527", "SUCCESS", "", "", "", "", -1, false);
            WpsEngine.Session s = feed(r);
            ok("不判 HIT", !isHit(s), s.verdict);
            ok("不占 hitPin", s.hitPin == null, String.valueOf(s.hitPin));
            ok("计入 evidenceMissingCount", s.evidenceMissingCount == 1,
                    "" + s.evidenceMissingCount);
            ok("isSuccess() = false", !r.isSuccess());
            ok("isSuccessWithoutEvidence() = true", r.isSuccessWithoutEvidence());
        }

        // ---------- 2. SUCCESS + 缺少关键字段 ----------
        info("② SUCCESS + 有判词但缺 IP / 缺 SSID");
        {
            /* 2026-12-03 契约变更：**判词不再是唯一权威**。
             *
             * 全链路仿真发现「helper 说 CONFIRMED、但归属/会话/复核不成立」
             * 会被 App 照单全收（单点信任）。现在 App 侧会用同一套
             * WpsHitJudge 再算一次，两次都 CONFIRMED 才算命中。
             *
             * 本用例：判词 CONFIRMED，但 connSsid/connBssid 全空、
             * SESS=false、confirm=-1 —— App 复核判 UNVERIFIED。
             * 旧断言「判词是唯一权威 → 认命中」已被这次加固推翻，
             * 新断言是「复核不过 → 不命中」。 */
            WpsController.Result r = result("12345670", "SUCCESS", "HIT_CONFIRMED",
                    "", "", "", -1, false);
            WpsEngine.Session s = feed(r);
            ok("判词 CONFIRMED 但证据残缺 → App 复核拦下，不判命中",
                    !isHit(s), s.verdict);
            ok("拦下后记入 suspectCount（不是静默丢弃）",
                    s.suspectCount == 1, "" + s.suspectCount);

            // 但 helper 侧不会这么判：归属读不到 → UNVERIFIED
            WpsHitJudge.In in = new WpsHitJudge.In();
            in.targetBssid = TARGET_BSSID;
            in.targetSsid = TARGET_SSID;
            in.baseId = 1;
            in.curId = 2;
            in.state = "COMPLETED";
            in.keyMgmt = "WPA2-PSK";
            in.connSsid = "";
            in.connBssid = "";
            in.connIp = "";
            in.confirm = WpsHitJudge.CONFIRM_PASS;
            in.sawTargetWpsSession = true;
            String v = WpsHitJudge.judge(in);
            ok("归属读不到 → UNVERIFIED（不是 CONFIRMED）",
                    WpsHitJudge.C_UNVERIFIED.equals(v), v);
        }

        // ---------- 3. SUCCESS + 乱码证据 ----------
        info("③ SUCCESS + 乱码/未知判词");
        {
            for (String bad : new String[]{"GARBAGE", "hit_confirmed", "CONFIRMED",
                    "HIT", "HIT_CONFIRMED\n", " ", "null"}) {
                WpsController.Result r = result("11111118", "SUCCESS", bad,
                        TARGET_SSID, TARGET_BSSID, "192.168.1.5", 1, true);
                WpsEngine.Session s = feed(r);
                ok("乱码判词 [" + bad + "] 不判 HIT", !isHit(s), s.verdict);
                ok("乱码判词 [" + bad + "] 不占 hitPin", s.hitPin == null,
                        String.valueOf(s.hitPin));
            }
        }

        // ---------- 4. PIN 行存在但 HIT 行丢失 ----------
        info("④ PIN 行存在但 HIT 行丢失（截断在两行之间）");
        {
            // 这是 App 侧 parseBatchLine 的真实产物：只有 PIN 行，没有证据行
            WpsController.Result r = WpsController.parseBatchLine(
                    "PIN=20172527 RESULT=SUCCESS ELAPSED_MS=8000 ASSOC_COUNT=1 "
                            + "MAX_ASSOC_MS=1200 WPS_SESSION=1 LOG_KIND=M2D_ONLY "
                            + "M2D_MS=800 LOCKED=0");
            ok("解析出 SUCCESS", "SUCCESS".equals(r.status), r.status);
            ok("判词为空", !r.hasHitEvidence(), r.hitVerdict);
            WpsEngine.Session s = feed(r);
            ok("不判 HIT", !isHit(s), s.verdict);
            ok("不占 hitPin", s.hitPin == null, String.valueOf(s.hitPin));
            ok("记入 evidenceMissingCount", s.evidenceMissingCount == 1,
                    "" + s.evidenceMissingCount);
        }

        // ---------- 5. 进程在两行输出之间被杀 ----------
        info("⑤ 进程在两行之间被杀（batch 只收到 PIN 行）");
        {
            String fakeOut = "BATCH_START=3\n"
                    + "PIN=20172527 RESULT=SUCCESS ELAPSED_MS=9000 ASSOC_COUNT=1 "
                    + "MAX_ASSOC_MS=1500 WPS_SESSION=1 LOG_KIND=M2D_ONLY M2D_MS=900 LOCKED=0\n";
            // 直接走解析：模拟 WpsController.batch 里对行数组的处理
            String[] lines = fakeOut.split("\n");
            WpsController.Result got = null;
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (!line.startsWith("PIN=") || !line.contains("RESULT=")) continue;
                got = WpsController.parseBatchLine(line);
                if (i + 1 < lines.length) {
                    String next = lines[i + 1].trim();
                    if (next.startsWith("HIT ")) WpsController.applyEvidence(got, next);
                }
            }
            ok("拿到 1 条结果", got != null);
            if (got != null) {
                ok("状态是 SUCCESS", "SUCCESS".equals(got.status), got.status);
                ok("没有判词", !got.hasHitEvidence(), got.hitVerdict);
                WpsEngine.Session s = feed(got);
                ok("不判 HIT", !isHit(s), s.verdict);
                ok("不占 hitPin", s.hitPin == null, String.valueOf(s.hitPin));
            }
        }

        // ---------- 6. 用户主动停止时输出被截断 ----------
        info("⑥ 用户停止 → 输出截断在半条证据行");
        {
            // 证据行被截断成半行（没有 VERDICT= 字段）
            String halfEvidence = "HIT PIN=20172527 TSSID=VEFORGE";
            WpsController.Result r = WpsController.parseBatchLine(
                    "PIN=20172527 RESULT=SUCCESS ELAPSED_MS=8000");
            WpsController.applyEvidence(r, halfEvidence);
            ok("半条证据行不产生判词", !r.hasHitEvidence(), r.hitVerdict);
            WpsEngine.Session s = feed(r);
            ok("不判 HIT", !isHit(s), s.verdict);
            ok("不占 hitPin", s.hitPin == null, String.valueOf(s.hitPin));
        }

        // ---------- 7. 旧 HIT 状态不能污染新任务 ----------
        info("⑦ 旧 HIT 不能污染新任务（新 Session 必须是干净的）");
        {
            WpsEngine.Session oldS = feed(result("12345670", "SUCCESS", "HIT_CONFIRMED",
                    TARGET_SSID, TARGET_BSSID, "192.168.1.5", 1, true));
            ok("旧会话确实命中了（前置条件）", isHit(oldS), oldS.verdict);

            WpsEngine.Session fresh = new WpsEngine.Session();
            ok("新会话初始不是 HIT", !isHit(fresh), fresh.verdict);
            ok("新会话 hitPin 为空", fresh.hitPin == null, String.valueOf(fresh.hitPin));

            WpsEngine.observe(fresh, new WpsEngine.Attempt(
                    result("99998888", "SUCCESS", "", "", "", "", -1, false)));
            ok("新会话收到无证据 SUCCESS 仍不判 HIT", !isHit(fresh), fresh.verdict);
            ok("新会话不继承旧 PIN", !"12345670".equals(fresh.hitPin),
                    String.valueOf(fresh.hitPin));
        }

        // ---------- 8. INFERRED 不得变成 DIRECT ----------
        info("⑧ INFERRED 不得变成 DIRECT");
        {
            WpsHitJudge.In in = new WpsHitJudge.In();
            in.targetBssid = TARGET_BSSID;
            in.targetSsid = TARGET_SSID;
            in.baseId = 1;
            in.curId = 2;
            in.state = "COMPLETED";
            in.keyMgmt = "WPA2-PSK";
            in.connSsid = TARGET_SSID;
            in.connBssid = TARGET_BSSID;
            in.connIp = "192.168.1.5";
            in.confirm = WpsHitJudge.CONFIRM_UNKNOWN;   // 复核未知
            in.sawTargetWpsSession = true;
            String v = WpsHitJudge.judge(in);
            ok("confirm=UNKNOWN 不产生 NOT_TARGET", !WpsHitJudge.C_NOT_TARGET.equals(v), v);
            ok("judge 结果只有四档之一",
                    java.util.Arrays.asList(WpsHitJudge.ALL_CONCLUSIONS).contains(v), v);

            // 复核明确失败 → 降级为 UNVERIFIED（不是命中）
            in.confirm = WpsHitJudge.CONFIRM_FAIL;
            String v2 = WpsHitJudge.judge(in);
            ok("confirm=FAIL → UNVERIFIED", WpsHitJudge.C_UNVERIFIED.equals(v2), v2);
            ok("confirm=FAIL 不是命中", !WpsHitJudge.isHit(v2), v2);
        }

        // ---------- 9. NONE 不得变成 HIT ----------
        info("⑨ NONE（无任何证据）不得变成 HIT");
        {
            // 状态不对
            WpsHitJudge.In in = new WpsHitJudge.In();
            in.baseId = 1;
            in.curId = 2;
            in.state = "DISCONNECTED";
            in.keyMgmt = "WPA2-PSK";
            ok("state 非 COMPLETED → NO_HIT",
                    WpsHitJudge.C_NO_HIT.equals(WpsHitJudge.judge(in)));

            // netId 读不到
            WpsHitJudge.In in2 = new WpsHitJudge.In();
            in2.baseId = -1;
            in2.curId = 2;
            in2.state = "COMPLETED";
            in2.keyMgmt = "WPA2-PSK";
            ok("netId 读不到 → NO_HIT",
                    WpsHitJudge.C_NO_HIT.equals(WpsHitJudge.judge(in2)));

            // 仍在 WPS
            WpsHitJudge.In in3 = new WpsHitJudge.In();
            in3.baseId = 1;
            in3.curId = 2;
            in3.state = "COMPLETED";
            in3.keyMgmt = "WPS";
            ok("km 仍是 WPS → NO_HIT",
                    WpsHitJudge.C_NO_HIT.equals(WpsHitJudge.judge(in3)));

            // netId 没变
            WpsHitJudge.In in4 = new WpsHitJudge.In();
            in4.baseId = 2;
            in4.curId = 2;
            in4.state = "COMPLETED";
            in4.keyMgmt = "WPA2-PSK";
            ok("netId 未变 → NO_HIT",
                    WpsHitJudge.C_NO_HIT.equals(WpsHitJudge.judge(in4)));

            ok("以上四例都不是命中",
                    !WpsHitJudge.isHit(WpsHitJudge.judge(in))
                            && !WpsHitJudge.isHit(WpsHitJudge.judge(in2))
                            && !WpsHitJudge.isHit(WpsHitJudge.judge(in3))
                            && !WpsHitJudge.isHit(WpsHitJudge.judge(in4)));
        }

        // ---------- 10. 只有满足明确证据条件才能进入 HIT ----------
        info("⑩ 只有「归属成立 + 本次目标 WPS 会话 + 复核非 FAIL + 判词 CONFIRMED」才 HIT");
        {
            WpsHitJudge.In good = new WpsHitJudge.In();
            good.targetBssid = TARGET_BSSID;
            good.targetSsid = TARGET_SSID;
            good.baseId = 1;
            good.curId = 2;
            good.state = "COMPLETED";
            good.keyMgmt = "WPA2-PSK";
            good.connSsid = TARGET_SSID;
            good.connBssid = TARGET_BSSID;
            good.connIp = "192.168.1.5";
            good.confirm = WpsHitJudge.CONFIRM_PASS;
            good.sawTargetWpsSession = true;
            /* 2026-12-03：judge 已把「协议终局」与「凭据匹配」列为命中必要条件，
             * 「完整证据」必须包含这两项。 */
            good.sawWpsTerminalSuccess = true;
            good.credentialMatchesPin = true;

            ok("完整证据 → CONFIRMED",
                    WpsHitJudge.C_CONFIRMED.equals(WpsHitJudge.judge(good)),
                    WpsHitJudge.judge(good));
            ok("CONFIRMED 才算命中", WpsHitJudge.isHit(WpsHitJudge.judge(good)));

            // 去掉「本次目标 WPS 会话」
            WpsHitJudge.In noSess = new WpsHitJudge.In();
            noSess.targetBssid = TARGET_BSSID;
            noSess.targetSsid = TARGET_SSID;
            noSess.baseId = 1;
            noSess.curId = 2;
            noSess.state = "COMPLETED";
            noSess.keyMgmt = "WPA2-PSK";
            noSess.connSsid = TARGET_SSID;
            noSess.connBssid = TARGET_BSSID;
            noSess.connIp = "192.168.1.5";
            noSess.confirm = WpsHitJudge.CONFIRM_PASS;
            noSess.sawTargetWpsSession = false;
            ok("没有目标 WPS 会话 → UNVERIFIED",
                    WpsHitJudge.C_UNVERIFIED.equals(WpsHitJudge.judge(noSess)),
                    WpsHitJudge.judge(noSess));

            // 只在别处见过会话
            WpsHitJudge.In elsewhere = new WpsHitJudge.In();
            elsewhere.targetBssid = TARGET_BSSID;
            elsewhere.targetSsid = TARGET_SSID;
            elsewhere.baseId = 1;
            elsewhere.curId = 2;
            elsewhere.state = "COMPLETED";
            elsewhere.keyMgmt = "WPA2-PSK";
            elsewhere.connSsid = TARGET_SSID;
            elsewhere.connBssid = TARGET_BSSID;
            elsewhere.connIp = "192.168.1.5";
            elsewhere.confirm = WpsHitJudge.CONFIRM_PASS;
            elsewhere.sawTargetWpsSession = true;
            elsewhere.sawWpsSessionElsewhere = true;
            ok("会话在别处 → UNVERIFIED",
                    WpsHitJudge.C_UNVERIFIED.equals(WpsHitJudge.judge(elsewhere)),
                    WpsHitJudge.judge(elsewhere));
        }

        // ---------- 11. 统计口径不得虚增「已确认」 ----------
        info("⑪ WpsStats：SUCCESS 无判词不得计入 CONFIRMED");
        {
            WpsStats st = new WpsStats();
            st.add("SUCCESS", "", 8000L);
            ok("无判词 SUCCESS 不计入 CONFIRMED",
                    st.countOf(WpsStats.C_CONFIRMED) == 0,
                    "" + st.countOf(WpsStats.C_CONFIRMED));
            ok("无判词 SUCCESS 计入 evidenceMissing",
                    st.evidenceMissingCount() == 1, "" + st.evidenceMissingCount());
            ok("无判词 SUCCESS 归入 INSUFFICIENT",
                    st.countOf(WpsStats.C_INSUFFICIENT) == 1,
                    "" + st.countOf(WpsStats.C_INSUFFICIENT));

            WpsStats st2 = new WpsStats();
            st2.add("SUCCESS", "HIT_CONFIRMED", 8000L);
            ok("有判词 SUCCESS 才计入 CONFIRMED",
                    st2.countOf(WpsStats.C_CONFIRMED) == 1,
                    "" + st2.countOf(WpsStats.C_CONFIRMED));
            ok("有判词 SUCCESS 不计入 evidenceMissing",
                    st2.evidenceMissingCount() == 0, "" + st2.evidenceMissingCount());

            WpsStats st3 = new WpsStats();
            st3.add("SUCCESS", "HIT_UNVERIFIED", 8000L);
            ok("HIT_UNVERIFIED 不计入 CONFIRMED",
                    st3.countOf(WpsStats.C_CONFIRMED) == 0,
                    "" + st3.countOf(WpsStats.C_CONFIRMED));
        }

        // ---------- 12. 证据行配对必须核对 PIN ----------
        info("⑫ 证据行 PIN 与结果行不一致时不得嫁接");
        {
            WpsController.Result r = WpsController.parseBatchLine(
                    "PIN=20172527 RESULT=SUCCESS");
            String wrongPinEvidence = "HIT PIN=99998888 VERDICT=HIT_CONFIRMED "
                    + "TSSID=T CSSID=T CBSSID=a4:2b:b0:11:22:33 IP=192.168.1.5 "
                    + "CID=2 BASE=1 CONFIRM=1 SESS=1";
            WpsController.applyEvidence(r, wrongPinEvidence);
            // applyEvidence 本身不校验 PIN（它是底层合并），
            // 校验发生在 batch 的行遍历里；这里直接验证 PIN 提取函数。
            ok("能取出证据行里的 PIN",
                    "99998888".equals(WpsController.pinOfEvidenceLine(wrongPinEvidence)),
                    WpsController.pinOfEvidenceLine(wrongPinEvidence));
            ok("PIN 不一致时调用方能识别",
                    !"20172527".equals(WpsController.pinOfEvidenceLine(wrongPinEvidence)));
        }

        // ---------- 13. 正常命中路径必须仍然成立 ----------
        info("⑬ 正常命中路径不被误伤");
        {
            WpsController.Result r = result("12345670", "SUCCESS", "HIT_CONFIRMED",
                    TARGET_SSID, TARGET_BSSID, "192.168.1.5", 1, true);
            WpsEngine.Session s = feed(r);
            ok("完整证据 → HIT", isHit(s), s.verdict);
            ok("hitPin 是正确 PIN", "12345670".equals(s.hitPin), String.valueOf(s.hitPin));
            ok("isSuccess() = true", r.isSuccess());
            ok("evidenceMissingCount 不增长", s.evidenceMissingCount == 0,
                    "" + s.evidenceMissingCount);
            ok("命中后 shouldStop = true", WpsEngine.shouldStop(s));
        }

        // ---------- 14. 命中后不得被后续失败覆盖 ----------
        info("⑭ 命中后后续失败事件不得改口");
        {
            WpsEngine.Session s = feed(result("12345670", "SUCCESS", "HIT_CONFIRMED",
                    TARGET_SSID, TARGET_BSSID, "192.168.1.5", 1, true));
            ok("先命中", isHit(s), s.verdict);
            WpsEngine.observe(s, new WpsEngine.Attempt(
                    result("00000000", "REJECTED", "", "", "", "", -1, false)));
            ok("失败事件后仍是 HIT", isHit(s), s.verdict);
            ok("hitPin 未被覆盖", "12345670".equals(s.hitPin), String.valueOf(s.hitPin));
        }

        // ---------- 15. XML 实体与大小写无关定位（复审修复的回归） ----------
        info("⑮ WifiConfigStore 解析：XML 实体解码 + 大小写无关定位");
        {
            String xml = "<network>\n"
                    + "  <string name=\"SSID\">\"Home&amp;Guest\"</string>\n"
                    + "  <string name=\"PreSharedKey\">\"20172527\"</string>\n"
                    + "</network>\n"
                    + "<network>\n"
                    + "  <string name=\"SSID\">\"Other\"</string>\n"
                    + "  <string name=\"PreSharedKey\">\"11111118\"</string>\n"
                    + "</network>\n";
            String psk = WpsHelper.pskOf(xml, "Home&Guest");
            ok("SSID 含 & 时能匹配（实体已解码）",
                    "20172527".equals(psk), String.valueOf(psk));
            ok("不会跨块误匹配",
                    "11111118".equals(WpsHelper.pskOf(xml, "Other")),
                    String.valueOf(WpsHelper.pskOf(xml, "Other")));
            ok("不存在的 SSID 返回 null",
                    WpsHelper.pskOf(xml, "Nope") == null);

            // 大写标签也应能定位（原实现靠 toLowerCase，有偏移风险）
            String upper = "<NETWORK>\n"
                    + "  <string name=\"SSID\">\"A\"</string>\n"
                    + "  <string name=\"PreSharedKey\">\"00000000\"</string>\n"
                    + "</NETWORK>\n";
            ok("大写 NETWORK 标签也能解析",
                    "00000000".equals(WpsHelper.pskOf(upper, "A")),
                    String.valueOf(WpsHelper.pskOf(upper, "A")));

            ok("&lt; 解码为 <",
                    "<".equals(WpsHelper.unescapeXml("&lt;")),
                    WpsHelper.unescapeXml("&lt;"));
            ok("&amp;lt; 只解一层（不重复解码）",
                    "&lt;".equals(WpsHelper.unescapeXml("&amp;lt;")),
                    WpsHelper.unescapeXml("&amp;lt;"));
            ok("数字实体 &#65; → A",
                    "A".equals(WpsHelper.unescapeXml("&#65;")),
                    WpsHelper.unescapeXml("&#65;"));
        }

        // ---------- 16. 独立复审反例：证据行 PIN 归属（双层校验） ----------
        info("⑯ 证据行必须自带 PIN 且与结果 PIN 一致（applyEvidence 内层校验）");
        {
            WpsController.Result r = WpsController.parseBatchLine("PIN=11111118 RESULT=SUCCESS");
            WpsController.applyEvidence(r, "HIT PIN=20172527 VERDICT=HIT_CONFIRMED");
            ok("PIN 不一致的证据行被丢弃", !r.hasHitEvidence(), r.hitVerdict);
            ok("标记 evidenceUnpaired", r.evidenceUnpaired);
            ok("不判命中", !r.isSuccess(), r.status);

            WpsController.Result r2 = WpsController.parseBatchLine("PIN=11111118 RESULT=SUCCESS");
            WpsController.applyEvidence(r2, "HIT VERDICT=HIT_CONFIRMED TSSID=T");
            ok("证据行缺 PIN 字段被丢弃", !r2.hasHitEvidence(), r2.hitVerdict);

            WpsController.Result r3 = WpsController.parseBatchLine("PIN=11111118 RESULT=SUCCESS");
            WpsController.applyEvidence(r3, "HIT PIN=11111118 VERDICT=HIT_CONFIRMED");
            ok("PIN 一致时正常采纳", "HIT_CONFIRMED".equals(r3.hitVerdict), r3.hitVerdict);
        }

        // ---------- 17. 已确认不得被后续证据行覆盖 ----------
        info("⑰ HIT_CONFIRMED 是终态，后续 NO_HIT 不得覆盖");
        {
            WpsController.Result r = WpsController.parseBatchLine("PIN=20172527 RESULT=SUCCESS");
            WpsController.applyEvidence(r, "HIT PIN=20172527 VERDICT=HIT_CONFIRMED");
            WpsController.applyEvidence(r, "HIT PIN=20172527 VERDICT=NO_HIT");
            ok("仍为 HIT_CONFIRMED", "HIT_CONFIRMED".equals(r.hitVerdict), r.hitVerdict);

            WpsController.Result r2 = WpsController.parseBatchLine("PIN=20172527 RESULT=SUCCESS");
            WpsController.applyEvidence(r2, "HIT PIN=20172527 VERDICT=NO_HIT");
            WpsController.applyEvidence(r2, "HIT PIN=20172527 VERDICT=HIT_CONFIRMED");
            ok("允许从 NO_HIT 升级为 CONFIRMED",
                    "HIT_CONFIRMED".equals(r2.hitVerdict), r2.hitVerdict);
        }

        // ---------- 18. L_CONFIRMED 只在两条硬证据同时成立且归属正确时可达 ----------
        info("⑱ L_CONFIRMED 的准入条件（同任务/同 BSSID/同 PIN）");
        {
            WpsHitJudge.In base = new WpsHitJudge.In();
            base.targetBssid = TARGET_BSSID;
            base.targetSsid = TARGET_SSID;
            base.baseId = 1;
            base.curId = 2;
            base.state = "COMPLETED";
            base.keyMgmt = "WPA2-PSK";
            base.connSsid = TARGET_SSID;
            base.connBssid = TARGET_BSSID;
            base.connIp = "192.168.1.5";
            base.confirm = WpsHitJudge.CONFIRM_PASS;
            base.sawTargetWpsSession = true;

            ok("无证据 → 待验证",
                    WpsHitJudge.L_PENDING.equals(WpsHitJudge.level(base)),
                    WpsHitJudge.level(base));

            WpsHitJudge.In onlyTerm = cloneIn(base);
            onlyTerm.sawWpsTerminalSuccess = true;
            ok("仅协议终局 → 待验证",
                    WpsHitJudge.L_PENDING.equals(WpsHitJudge.level(onlyTerm)),
                    WpsHitJudge.level(onlyTerm));

            WpsHitJudge.In onlyCred = cloneIn(base);
            onlyCred.credentialMatchesPin = true;
            ok("仅凭据匹配（可能旧配置）→ 待验证",
                    WpsHitJudge.L_PENDING.equals(WpsHitJudge.level(onlyCred)),
                    WpsHitJudge.level(onlyCred));

            WpsHitJudge.In both = cloneIn(base);
            both.sawWpsTerminalSuccess = true;
            both.credentialMatchesPin = true;
            /* 2026-12-03 可信边界整改：L_CONFIRMED 不可达。
             * 两条硬证据都成立时，最高到「App 复核自洽」。 */
            ok("两条都成立 → App 复核自洽（非已确认）",
                    WpsHitJudge.L_APP_CONSISTENT.equals(WpsHitJudge.level(both)),
                    WpsHitJudge.level(both));
            ok("两条都成立也不到 L_CONFIRMED",
                    !WpsHitJudge.L_CONFIRMED.equals(WpsHitJudge.level(both)),
                    WpsHitJudge.level(both));

            // 旁路 1：会话在别处
            WpsHitJudge.In elsewhere = cloneIn(both);
            elsewhere.sawWpsSessionElsewhere = true;
            ok("会话在别处 → 不得已确认",
                    !WpsHitJudge.L_CONFIRMED.equals(WpsHitJudge.level(elsewhere)),
                    WpsHitJudge.level(elsewhere));

            // 旁路 2：连到别的网络
            WpsHitJudge.In other = cloneIn(both);
            other.connSsid = "OTHER";
            other.connBssid = "ff:ff:ff:ff:ff:ff";
            ok("连到别的网络 → 不得已确认",
                    !WpsHitJudge.L_CONFIRMED.equals(WpsHitJudge.level(other)),
                    WpsHitJudge.level(other));

            // 旁路 3：复核明确失败
            WpsHitJudge.In fail = cloneIn(both);
            fail.confirm = WpsHitJudge.CONFIRM_FAIL;
            ok("复核失败 → 不得已确认",
                    !WpsHitJudge.L_CONFIRMED.equals(WpsHitJudge.level(fail)),
                    WpsHitJudge.level(fail));
        }

        System.out.println();
        System.out.println("WpsFalseHitRegressionTest: " + pass + " 通过 / " + fail + " 失败");
        if (fail > 0) System.exit(1);
    }
}
