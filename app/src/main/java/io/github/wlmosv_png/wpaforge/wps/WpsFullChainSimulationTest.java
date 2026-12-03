package io.github.wlmosv_png.wpaforge.wps;

import java.util.ArrayList;
import java.util.List;

/**
 * WPS 全链路虚拟仿真测试（2026-12-03 专项）。
 *
 * <h3>与既有测试的分工</h3>
 * <ul>
 *   <li>{@link WpsFalseHitRegressionTest}：直接构造 {@code Result} 喂给 Engine，
 *       验「判定层」的准入规则；</li>
 *   <li><b>本类</b>：注入 {@link FakeHelper} 到 {@link WpsController.Runner}，
 *       从 {@code batch()} 入口走**完整生产链路**：
 *       helper 输出 → parseBatchLine → applyEvidence → WpsEngine.observe
 *       → WpsHitJudge → WpsStats。</li>
 * </ul>
 * 也就是说本类能抓到「解析层 / 配对层」的缺陷，而前者抓不到。
 *
 * <h3>证据等级声明</h3>
 * 所有输入都是**合成数据**（FakeHelper 按生产协议拼字符串）。
 * 本类的结论只能标「虚拟环境验证」，**不能**标「真实设备验证」。
 */
public final class WpsFullChainSimulationTest {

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

    /** 跑一次完整链路：FakeHelper → batch() → Engine，返回会话与结果。 */
    private static final class Run {
        WpsEngine.Session session = new WpsEngine.Session();
        List<WpsController.Result> results;
        FakeHelper helper;
        boolean hit;
        String hitPin;
    }

    private static Run runChain(FakeHelper helper) {
        Run run = new Run();
        run.helper = helper;
        // 模拟 UI 开任务：把用户选中的目标写进 Session
        run.session.taskTargetSsid = TARGET_SSID;
        run.session.taskTargetBssid = TARGET_BSSID;
        WpsController.setRunnerForTest(helper);
        try {
            List<String> pins = new ArrayList<>();
            for (FakeHelper.Attempt a : helper.attempts) pins.add(a.pin);
            if (pins.isEmpty()) pins.add("00000000");

            run.results = WpsController.batch(null, TARGET_BSSID, TARGET_SSID,
                    pins, 30, 240, new WpsController.Listener() {
                        @Override public void onLine(String line) { }
                        @Override public void onResult(WpsController.Result r) {
                            WpsEngine.observe(run.session, new WpsEngine.Attempt(r));
                        }
                        @Override public boolean isCancelled() { return false; }
                    });
            run.hit = WpsEngine.V_HIT.equals(run.session.verdict);
            run.hitPin = run.session.hitPin;
        } finally {
            WpsController.setRunnerForTest(null);
        }
        return run;
    }

    public static void main(String[] args) {
        System.out.println("== WPS 全链路虚拟仿真（合成数据）==");
        ok("默认执行器是生产实现", WpsController.usingProductionRunner());

        // ---------- 1. 正常路径：完整证据 → HIT ----------
        info("① 正常：完整证据 → HIT");
        {
            FakeHelper h = new FakeHelper()
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
            Run r = runChain(h);
            ok("链路跑通，拿到 1 条结果", r.results.size() == 1,
                    "size=" + r.results.size());
            ok("判为 HIT", r.hit, r.session.verdict);
            ok("hitPin 正确", "12345670".equals(r.hitPin), String.valueOf(r.hitPin));
            ok("helper 被调用 1 次", h.callCount == 1, "" + h.callCount);
        }

        // ---------- 2. 空输出 / null 输出 ----------
        info("② helper 返回 null / 空串 → 无结果、不判 HIT");
        for (FakeHelper.Mode m : new FakeHelper.Mode[]{
                FakeHelper.Mode.NULL_OUTPUT, FakeHelper.Mode.EMPTY_OUTPUT}) {
            FakeHelper h = new FakeHelper(m)
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED"));
            Run r = runChain(h);
            ok(m + " → 0 条结果", r.results.isEmpty(), "size=" + r.results.size());
            ok(m + " → 不判 HIT", !r.hit, r.session.verdict);
        }

        // ---------- 3. 证据行被截断 ----------
        info("③ TRUNCATE_EVIDENCE：只有 PIN 行 → 不判 HIT");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.TRUNCATE_EVIDENCE)
                    .add(new FakeHelper.Attempt("20172527", "SUCCESS", "HIT_CONFIRMED"));
            Run r = runChain(h);
            ok("拿到 1 条结果", r.results.size() == 1);
            ok("状态是 SUCCESS", "SUCCESS".equals(r.results.get(0).status));
            ok("但无判词", !r.results.get(0).hasHitEvidence(),
                    r.results.get(0).hitVerdict);
            ok("不判 HIT", !r.hit, r.session.verdict);
            ok("hitPin 为空", r.hitPin == null, String.valueOf(r.hitPin));
            ok("计入 evidenceMissingCount",
                    r.session.evidenceMissingCount == 1,
                    "" + r.session.evidenceMissingCount);
        }

        // ---------- 4. 证据行 PIN 错配 ----------
        info("④ MISMATCH_EVIDENCE_PIN：证据属于别的 PIN → 丢弃");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.MISMATCH_EVIDENCE_PIN)
                    .add(new FakeHelper.Attempt("11111118", "SUCCESS", "HIT_CONFIRMED"));
            Run r = runChain(h);
            ok("拿到 1 条结果", r.results.size() == 1);
            ok("不判 HIT", !r.hit, r.session.verdict);
            ok("标记 evidenceUnpaired", r.results.get(0).evidenceUnpaired);
            ok("无判词", !r.results.get(0).hasHitEvidence());
        }

        // ---------- 5. 证据行缺 PIN 字段 ----------
        info("⑤ EVIDENCE_WITHOUT_PIN：证据行无 PIN → 丢弃");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.EVIDENCE_WITHOUT_PIN)
                    .add(new FakeHelper.Attempt("11111118", "SUCCESS", "HIT_CONFIRMED"));
            Run r = runChain(h);
            ok("不判 HIT", !r.hit, r.session.verdict);
            ok("标记 evidenceUnpaired", r.results.get(0).evidenceUnpaired);
        }

        // ---------- 6. 顺序颠倒 ----------
        info("⑥ REVERSED_ORDER：证据行在 PIN 行之前 → 配不上");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.REVERSED_ORDER)
                    .add(new FakeHelper.Attempt("11111118", "SUCCESS", "HIT_CONFIRMED"));
            Run r = runChain(h);
            ok("不判 HIT", !r.hit, r.session.verdict);
        }

        // ---------- 7. 重复行 ----------
        info("⑦ DUPLICATE_LINES：同一条 PIN 输出两遍");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.DUPLICATE_LINES)
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
            Run r = runChain(h);
            ok("判为 HIT（第一条已命中）", r.hit, r.session.verdict);
            ok("命中 PIN 正确", "12345670".equals(r.hitPin), String.valueOf(r.hitPin));
            // 命中是终态：第二条不得改口
            ok("命中后不再改口", WpsEngine.V_HIT.equals(r.session.verdict),
                    r.session.verdict);
        }

        // ---------- 8. stderr 混入 ----------
        info("⑧ STDERR_MIXED：stderr 噪声混进 stdout");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.STDERR_MIXED)
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
            Run r = runChain(h);
            /* 噪声行 "E some stderr noise" 不以 PIN= 开头，会被解析层跳过；
             * 它紧跟在 PIN 行之后，会让「紧邻的下一行是证据行」这个配对条件失效
             * —— 这正是真实 stdout 混入 stderr 时的行为：证据行被推后一行，
             * 当前这条 PIN 配不上证据 → fail-closed（不判命中）。
             * 这比「硬凑成命中」更安全。 */
            ok("噪声导致配对失败 → 不判 HIT（fail-closed）",
                    !r.hit, r.session.verdict);
            ok("结果条数正确", r.results.size() == 1, "size=" + r.results.size());
            ok("标记 evidenceUnpaired", r.results.get(0).evidenceUnpaired);
        }

        // ---------- 9. 交错 ----------
        info("⑨ INTERLEAVED：A 的证据行跑到 B 后面");
        {
            FakeHelper h = new FakeHelper(FakeHelper.Mode.INTERLEAVED)
                    .add(new FakeHelper.Attempt("11111118", "TIMEOUT", null))
                    .add(new FakeHelper.Attempt("20172527", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
            Run r = runChain(h);
            // A 后面跟的是 B 的证据行 → PIN 不一致 → A 不采纳
            ok("A 不采纳 B 的证据", !r.results.get(0).hasHitEvidence(),
                    r.results.get(0).hitVerdict);
            ok("A 标记 evidenceUnpaired", r.results.get(0).evidenceUnpaired);
            // B 自己的证据行仍在（B 后面是它自己的）
            ok("B 仍能命中", r.hit, r.session.verdict);
        }

        // ---------- 10. 无判词的 SUCCESS 各种形态 ----------
        info("⑩ SUCCESS + 判词缺失/乱码/非 CONFIRMED → 一律不 HIT");
        {
            String[] badVerdicts = {"", "NO_HIT", "HIT_UNVERIFIED", "NOT_TARGET",
                    "hit_confirmed", "GARBAGE"};
            for (String v : badVerdicts) {
                FakeHelper h = new FakeHelper()
                        .add(new FakeHelper.Attempt("12345670", "SUCCESS", v)
                                .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
                Run r = runChain(h);
                ok("判词[" + v + "] 不 HIT", !r.hit, r.session.verdict);
                ok("判词[" + v + "] 不占 hitPin", r.hitPin == null,
                        String.valueOf(r.hitPin));
            }
        }

        // ---------- 11. 归属不符 ----------
        info("⑪ 连到别的网络 → NOT_TARGET，不 HIT");
        {
            FakeHelper h = new FakeHelper()
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid("OTHER-NET").cbssid("ff:ff:ff:ff:ff:ff")
                            .ip("10.0.0.9"));
            Run r = runChain(h);
            ok("不判 HIT", !r.hit, r.session.verdict);
            ok("记入 notTargetCount", r.session.notTargetCount == 1,
                    "" + r.session.notTargetCount);
        }

        // ---------- 12. 会话在别处 ----------
        info("⑫ SESS=0（本次没在目标上见到 WPS 会话）→ 不 HIT");
        {
            FakeHelper h = new FakeHelper()
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5")
                            .sess(0));
            Run r = runChain(h);
            ok("不判 HIT", !r.hit, r.session.verdict);
        }

        // ---------- 13. 复核失败 ----------
        info("⑬ CONFIRM=0（600ms 后掉线）→ UNVERIFIED");
        {
            FakeHelper h = new FakeHelper()
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5")
                            .confirm(0));
            Run r = runChain(h);
            ok("不判 HIT", !r.hit, r.session.verdict);
        }

        // ---------- 14. 多任务隔离 ----------
        info("⑭ 两个独立会话：前一个 HIT 不污染后一个");
        {
            FakeHelper h1 = new FakeHelper()
                    .add(new FakeHelper.Attempt("12345670", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
            Run r1 = runChain(h1);
            ok("会话1 命中", r1.hit);

            FakeHelper h2 = new FakeHelper()
                    .add(new FakeHelper.Attempt("11111118", "SUCCESS", ""));
            Run r2 = runChain(h2);
            ok("会话2 不命中", !r2.hit, r2.session.verdict);
            ok("会话2 hitPin 为空", r2.hitPin == null, String.valueOf(r2.hitPin));
            ok("会话2 不继承会话1 的 PIN",
                    !"12345670".equals(r2.hitPin), String.valueOf(r2.hitPin));
        }

        // ---------- 15. 统计口径 ----------
        info("⑮ WpsStats：只有带 CONFIRMED 判词的 SUCCESS 计入 CONFIRMED");
        {
            WpsStats st = new WpsStats();
            FakeHelper h = new FakeHelper()
                    .add(new FakeHelper.Attempt("11111118", "SUCCESS", ""))
                    .add(new FakeHelper.Attempt("20172527", "SUCCESS", "HIT_CONFIRMED")
                            .cssid(TARGET_SSID).cbssid(TARGET_BSSID).ip("192.168.1.5"));
            WpsController.setRunnerForTest(h);
            try {
                WpsController.batch(null, TARGET_BSSID, TARGET_SSID,
                        java.util.Arrays.asList("11111118", "20172527"),
                        30, 240, new WpsController.Listener() {
                            @Override public void onLine(String line) { }
                            @Override public void onResult(WpsController.Result r) {
                                st.add(r.status, r.hitVerdict, r.elapsedMs);
                            }
                            @Override public boolean isCancelled() { return false; }
                        });
            } finally {
                WpsController.setRunnerForTest(null);
            }
            ok("CONFIRMED 计数 = 1", st.countOf(WpsStats.C_CONFIRMED) == 1,
                    "" + st.countOf(WpsStats.C_CONFIRMED));
            ok("evidenceMissing 计数 = 1", st.evidenceMissingCount() == 1,
                    "" + st.evidenceMissingCount());
        }

        // ---------- 16. 生产执行器未被污染 ----------
        info("⑯ 测试结束后执行器恢复生产实现");
        {
            ok("usingProductionRunner", WpsController.usingProductionRunner());
        }

        System.out.println();
        System.out.println("WpsFullChainSimulationTest: " + pass + " 通过 / " + fail + " 失败");
        if (fail > 0) System.exit(1);
    }
}
