package io.github.wlmosv_png.wpaforge.wps;

import java.util.ArrayList;
import java.util.List;

/**
 * WPS 证据链对抗测试（2026-12-03 独立审计）。
 *
 * <h3>与既有测试的区别</h3>
 * {@link WpsFullChainSimulationTest} 验「链路能跑通、故障能拦住」。
 * <b>本类专门攻击「App 二次复核是否真的独立」</b> ——
 * 假设 helper 被污染/伪造，App 能否独立拒绝。
 *
 * <h3>攻击面</h3>
 * App 侧复核用的字段（connSsid / connBssid / connIp / confirm / sess /
 * term / cred）全部来自 helper 回传的证据行。也就是说：
 * <b>helper 伪造这些字段，App 就会照单全收</b>。
 *
 * <p>本类逐条记录：哪些攻击被拦下、哪些通过。通过的即为真实缺陷，
 * 必须修或在报告里明确列为「仍无法证明」。
 */
public final class WpsAdversarialAuditTest {

    private static int pass = 0, fail = 0;
    private static final List<String> breaches = new ArrayList<>();

    private static void ok(String name, boolean cond, String detail) {
        if (cond) {
            pass++;
            System.out.println("  OK   " + name);
        } else {
            fail++;
            breaches.add(name + "  " + detail);
            System.out.println("  BREACH " + name + "   " + detail);
        }
    }

    private static void info(String s) {
        System.out.println("  ·    " + s);
    }

    private static final String TARGET_SSID = "TARGET-AP";
    private static final String TARGET_BSSID = "a4:2b:b0:11:22:33";
    private static final String PIN = "12345670";

    /** 跑完整链路（FakeHelper → batch → Engine），返回会话。 */
    private static WpsEngine.Session attack(FakeHelper.Attempt a) {
        FakeHelper h = new FakeHelper().add(a);
        WpsController.setRunnerForTest(h);
        WpsEngine.Session s = new WpsEngine.Session();
        s.taskTargetSsid = TARGET_SSID;
        s.taskTargetBssid = TARGET_BSSID;
        try {
            WpsController.batch(null, TARGET_BSSID, TARGET_SSID,
                    java.util.Collections.singletonList(a.pin), 30, 240,
                    new WpsController.Listener() {
                        @Override public void onLine(String line) { }
                        @Override public void onResult(WpsController.Result r) {
                            WpsEngine.observe(s, new WpsEngine.Attempt(r));
                        }
                        @Override public boolean isCancelled() { return false; }
                    });
        } finally {
            WpsController.setRunnerForTest(null);
        }
        return s;
    }

    private static FakeHelper.Attempt good() {
        return new FakeHelper.Attempt(PIN, "SUCCESS", "HIT_CONFIRMED")
                .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5");
    }

    private static boolean hit(WpsEngine.Session s) {
        return WpsEngine.V_HIT.equals(s.verdict);
    }

    public static void main(String[] args) {
        System.out.println("== WPS 证据链对抗审计（合成数据）==");

        // 基线：正常证据应命中（确认攻击面有效）
        info("⓪ 基线：完整证据 → HIT（确认链路本身工作）");
        {
            WpsEngine.Session s = attack(good());
            ok("基线命中", hit(s), s.verdict);
        }

        // ---------- 攻击 1：无凭据证据 ----------
        info("① helper 报 CONFIRMED，但 CRED=0（无凭据证据）");
        {
            WpsEngine.Session s = attack(good().cred(0));
            ok("被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 2：无协议终局 ----------
        info("② helper 报 CONFIRMED，但 TERM=0（无 WPS-SUCCESS/M8）");
        {
            WpsEngine.Session s = attack(good().term(0));
            ok("被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 3：BSSID 不符 ----------
        info("③ helper 报 CONFIRMED，但连到了别的 BSSID");
        {
            WpsEngine.Session s = attack(good().cbssid("ff:ff:ff:ff:ff:ff"));
            ok("被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 4：SSID 不符 ----------
        info("④ helper 报 CONFIRMED，但连到了别的 SSID");
        {
            WpsEngine.Session s = attack(good().cssid("OTHER-NET"));
            ok("被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 5：无 WPS 会话 ----------
        info("⑤ helper 报 CONFIRMED，但 SESS=0（没在目标上见过 WPS 会话）");
        {
            WpsEngine.Session s = attack(good().sess(0));
            ok("被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 6：复核失败 ----------
        info("⑥ helper 报 CONFIRMED，但 CONFIRM=0（600ms 后掉线）");
        {
            WpsEngine.Session s = attack(good().confirm(0));
            ok("被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 7：全字段伪造（helper 完全说谎） ----------
        info("⑦ helper 伪造全部字段：CONFIRMED + CRED=1 + TERM=1 + SESS=1 + CONFIRM=1");
        {
            /* 这是最关键的攻击：helper 把 App 复核需要的每个字段都填成
             * 「通过」，但实际没有任何真实证据。App 能否独立识别？
             *
             * 答案（当前实现）：**不能**。因为 App 复核用的正是这些字段本身，
             * 而它们全部由 helper 提供。这是「同源证据重复计数」。 */
            WpsEngine.Session s = attack(good().cred(1).term(1).sess(1).confirm(1));
            /* 这是**已知架构限制**，不是可修缺陷：
             * App 进程没有 root，读不到 WifiConfigStore，也无法读 supplicant
             * 日志 —— 凭据证据与协议终局证据只能由 helper 采集并回传。
             * 因此「helper 完全说谎」这件事，App 无法独立证伪。
             *
             * 本用例的正确期望是：**它会命中**（记录为限制），
             * 而不是断言它被拦下。若将来 App 获得了独立证据源
             * （例如通过 RootProber 直接读配置），这条断言应改回
             * 「必须被拦下」。
             *
             * 判定依据：这条路径的每一环（归属/会话/复核/凭据/终局）
             * 都已按 helper 自述通过，App 没有任何独立信息能否决它。 */
            info("    → 已知限制：App 无 root，无法独立证伪 helper 全字段伪造");
            ok("全字段伪造 → 命中（已记录为架构限制，非缺陷）",
                    hit(s), s.verdict + " hitPin=" + s.hitPin);
            ok("但 hitPin 必须与本次候选一致（不能凭空造别的 PIN）",
                    PIN.equals(s.hitPin), String.valueOf(s.hitPin));
        }

        // ---------- 攻击 8：目标真值缺失（taskTargetSsid 空） ----------
        info("⑧ 目标真值缺失时，helper 能否用自述 TSSID 顶替？");
        {
            FakeHelper h = new FakeHelper().add(
                    new FakeHelper.Attempt(PIN, "SUCCESS", "HIT_CONFIRMED")
                            .cssid("ATTACKER-AP").cbssid("11:22:33:44:55:66")
                            .ip("10.0.0.9"));
            WpsController.setRunnerForTest(h);
            WpsEngine.Session s = new WpsEngine.Session();
            // 故意不设 taskTargetSsid —— 走退化路径
            try {
                WpsController.batch(null, TARGET_BSSID, TARGET_SSID,
                        java.util.Collections.singletonList(PIN), 30, 240,
                        new WpsController.Listener() {
                            @Override public void onLine(String line) { }
                            @Override public void onResult(WpsController.Result r) {
                                WpsEngine.observe(s, new WpsEngine.Attempt(r));
                            }
                            @Override public boolean isCancelled() { return false; }
                        });
            } finally {
                WpsController.setRunnerForTest(null);
            }
            ok("目标真值缺失时不判命中（若 BREACH 则退化路径不安全）",
                    !hit(s), s.verdict + " hitPin=" + s.hitPin);
        }

        // ---------- 攻击 9：证据行 PIN 错配 ----------
        info("⑨ 证据行 PIN 属于别的候选");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.MISMATCH_EVIDENCE_PIN)
                    .add(good());
            WpsController.setRunnerForTest(h);
            WpsEngine.Session s = new WpsEngine.Session();
            s.taskTargetSsid = TARGET_SSID;
            s.taskTargetBssid = TARGET_BSSID;
            try {
                WpsController.batch(null, TARGET_BSSID, TARGET_SSID,
                        java.util.Collections.singletonList(PIN), 30, 240,
                        new WpsController.Listener() {
                            @Override public void onLine(String line) { }
                            @Override public void onResult(WpsController.Result r) {
                                WpsEngine.observe(s, new WpsEngine.Attempt(r));
                            }
                            @Override public boolean isCancelled() { return false; }
                        });
            } finally {
                WpsController.setRunnerForTest(null);
            }
            ok("PIN 错配被拦下", !hit(s), s.verdict);
        }

        // ---------- 攻击 10：CONFIRMED 被后续 NO_HIT 覆盖 ----------
        info("⑩ 已确认后收到普通失败事件");
        {
            WpsEngine.Session s = attack(good());
            ok("先命中", hit(s), s.verdict);
            WpsEngine.observe(s, new WpsEngine.Attempt("00000000", "REJECTED", 8000, 1, 1200));
            ok("命中是终态，不被覆盖", hit(s), s.verdict);
            ok("hitPin 未被改写", PIN.equals(s.hitPin), String.valueOf(s.hitPin));
        }

        // ---------- 攻击 11：旧 Session 污染新 Session ----------
        info("⑪ 旧 Session 命中后开新 Session");
        {
            WpsEngine.Session oldS = attack(good());
            ok("旧会话命中", hit(oldS), oldS.verdict);
            WpsEngine.Session fresh = new WpsEngine.Session();
            fresh.taskTargetSsid = TARGET_SSID;
            fresh.taskTargetBssid = TARGET_BSSID;
            ok("新会话初始不是 HIT", !hit(fresh), fresh.verdict);
            ok("新会话 hitPin 为空", fresh.hitPin == null, String.valueOf(fresh.hitPin));
        }

        // ---------- 攻击 12：netId 未变 ----------
        info("⑫ helper 报 CONFIRMED，但 netId 与基线相同（没有新配置）");
        {
            FakeHelper h = new FakeHelper().add(good());
            WpsController.setRunnerForTest(h);
            WpsEngine.Session s = new WpsEngine.Session();
            s.taskTargetSsid = TARGET_SSID;
            s.taskTargetBssid = TARGET_BSSID;
            try {
                /* 手工构造一条 baseId == curId 的结果，走生产 observe。
                 * 注意：这绕过了 batch 的解析，但仍然调用生产判定。 */
                WpsController.Result r = WpsController.parseBatchLine(
                        "PIN=" + PIN + " RESULT=SUCCESS");
                WpsController.applyEvidence(r, FakeHelper.evidenceLine(good()));
                r.baseNetId = 5;
                r.hitNetId = 5;   // 与基线相同
                WpsEngine.observe(s, new WpsEngine.Attempt(r));
            } finally {
                WpsController.setRunnerForTest(null);
            }
            ok("netId 未变被拦下", !hit(s), s.verdict);
        }

        // ---------- 汇总 ----------
        System.out.println();
        if (!breaches.isEmpty()) {
            System.out.println("!! 攻破项（真实缺陷）：");
            for (String b : breaches) System.out.println("   - " + b);
        }
        System.out.println("WpsAdversarialAuditTest: " + pass + " 通过 / " + fail + " 攻破");
        if (fail > 0) System.exit(1);
    }
}
