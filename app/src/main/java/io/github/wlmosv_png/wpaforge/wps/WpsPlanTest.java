package io.github.wlmosv_png.wpaforge.wps;

/**
 * {@link WpsPlan} 的决策测试（1.9.105 建立，1.9.106 按「移除拆半」重写）。
 *
 * <h3>样本来自真机扫描</h3>
 * <pre>
 *   B212        0x2008  BroadcomAP     → 明确不收外部 PIN（本机最常见）
 *   VVV         0x210c  XiaoMiRouter   → 可打
 *   CMCC-6339   0x218c  RalinkAPS_0    → 可打
 *   FAST_E972   无 IE                  → UNKNOWN（实测才知道）
 * </pre>
 *
 * <h3>钉死的五条</h3>
 * <ol>
 *   <li>AP 明确不收 PIN → 一步都不跑，直接给结论（不浪费用户时间）；</li>
 *   <li>可打时步骤有序：自定义 → 厂商 → 弱 PIN；</li>
 *   <li><b>拆半攻击已从产品移除</b>：任何输入都不产生 HALF 步骤；</li>
 *   <li>UNKNOWN 不等于 NO：要说「没读到」而不是「不支持」；</li>
 *   <li>三条来源全空 → 判「不可打」，理由指向「没有 PIN 来源」，不是「目标不支持」。</li>
 * </ol>
 */
public final class WpsPlanTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    private static int countKind(WpsPlan.Plan p, String kind) {
        int n = 0;
        for (WpsPlan.Step s : p.steps) if (kind.equals(s.kind)) n++;
        return n;
    }

    public static void main(String[] args) {
        System.out.println("=== WpsPlan（这个 AP 该怎么打的唯一决策） ===");

        // ── 1. 真机最常见：0x2008 明确不收 PIN ──────────────────────────
        {
            WpsPlan.Plan p = WpsPlan.decide(WpsPlan.ApPin.NO, 0, 0, 65);
            ok("0x2008（无 Keypad/Label）→ 不可打", !p.runnable, "仍判可打");
            ok("不可打时一步都不跑", p.activeSteps().isEmpty(),
                    "还有 " + p.activeSteps().size() + " 步");
            ok("连步骤表都不生成（界面上不出现无法执行的项）", p.steps.isEmpty(),
                    "仍有 " + p.steps.size() + " 条");
            ok("结论说清「不接受 PIN」", p.headlineZh.contains("不接受 PIN"),
                    p.headlineZh);
            ok("不可打时预计次数为 0", p.totalCount == 0, "" + p.totalCount);
        }

        // ── 2. 可打：0x210c 小米路由器 ──────────────────────────────────
        {
            WpsPlan.Plan p = WpsPlan.decide(WpsPlan.ApPin.YES, 3, 0, 65);
            ok("0x210c → 可打", p.runnable, "被误判不可打");
            java.util.List<WpsPlan.Step> a = p.activeSteps();
            ok("步骤顺序：厂商 → 弱 PIN（拆半已移除）",
                    a.size() == 2 && "VENDOR".equals(a.get(0).kind)
                            && "WEAK".equals(a.get(1).kind),
                    a.size() + " 步");
            ok("预计次数 = 3 + 65", p.totalCount == 3 + 65, "" + p.totalCount);
            ok("**任何情况下都不出现 HALF 步骤**", countKind(p, "HALF") == 0, "出现了拆半");
        }

        // ── 3. 有自定义列表时排最前 ────────────────────────────────────
        {
            WpsPlan.Plan p = WpsPlan.decide(WpsPlan.ApPin.YES, 3, 12, 65);
            java.util.List<WpsPlan.Step> a = p.activeSteps();
            ok("自定义列表排第一（用户数据最可能命中）",
                    "CUSTOM".equals(a.get(0).kind), a.get(0).kind);
            ok("三条来源都在时总共 3 步",
                    a.size() == 3, "" + a.size());
            ok("总计 = 12 + 3 + 65", p.totalCount == 80, "" + p.totalCount);
        }

        // ── 4. 拆半彻底不存在（对每种 ApPin × 各种计数全扫一遍）──────────
        {
            boolean any = false;
            WpsPlan.ApPin[] pins = {WpsPlan.ApPin.YES, WpsPlan.ApPin.NO, WpsPlan.ApPin.UNKNOWN, null};
            int[] nums = {0, 1, 65, 11000};
            for (WpsPlan.ApPin pin : pins) {
                for (int v : nums) {
                    for (int c : nums) {
                        for (int w : nums) {
                            WpsPlan.Plan p = WpsPlan.decide(pin, v, c, w);
                            if (countKind(p, "HALF") > 0) any = true;
                            for (WpsPlan.Step s : p.steps) {
                                if (s.labelZh.contains("拆半") || s.labelEn.contains("Half")) any = true;
                            }
                        }
                    }
                }
            }
            ok("全组合扫描：拆半既不作为步骤也不出现在文案里", !any, "仍有拆半残留");
        }

        // ── 5. UNKNOWN 不等于 NO ───────────────────────────────────────
        {
            WpsPlan.Plan p = WpsPlan.decide(WpsPlan.ApPin.UNKNOWN, 0, 0, 65);
            ok("UNKNOWN 仍可打（实测才知道）", p.runnable, "被当成不可打");
            ok("UNKNOWN 的文案说「没读到」而不是「不接受」",
                    p.headlineZh.contains("没读到") && !p.headlineZh.contains("不接受"),
                    p.headlineZh);
        }

        // ── 6. 位掩码判定（与真机样本对齐） ────────────────────────────
        {
            ok("0x2008 → NO（Display+PBC，无 Keypad/Label）",
                    WpsPlan.apPinOf(true, 0x2008) == WpsPlan.ApPin.NO,
                    WpsPlan.apPinOf(true, 0x2008).name());
            ok("0x210c → YES（小米，含 Keypad）",
                    WpsPlan.apPinOf(true, 0x210c) == WpsPlan.ApPin.YES,
                    WpsPlan.apPinOf(true, 0x210c).name());
            ok("0x218c → YES（Ralink，含 Keypad）",
                    WpsPlan.apPinOf(true, 0x218c) == WpsPlan.ApPin.YES,
                    WpsPlan.apPinOf(true, 0x218c).name());
            ok("只有 Display(0x0008) → NO（AP 自己显示 PIN，不是收我们的）",
                    WpsPlan.apPinOf(true, 0x0008) == WpsPlan.ApPin.NO,
                    WpsPlan.apPinOf(true, 0x0008).name());
            ok("只有 Label(0x0004) → YES", WpsPlan.apPinOf(true, 0x0004) == WpsPlan.ApPin.YES,
                    WpsPlan.apPinOf(true, 0x0004).name());
            ok("没有 IE → UNKNOWN（不是 NO）",
                    WpsPlan.apPinOf(false, 0) == WpsPlan.ApPin.UNKNOWN,
                    WpsPlan.apPinOf(false, 0).name());
        }

        // ── 7. 空环境：不可打，且理由不是「目标不支持」 ────────────────
        {
            WpsPlan.Plan p = WpsPlan.decide(null, 0, 0, 0);
            ok("三条来源全空 → 不可打", !p.runnable, "仍判可打（会点开始后空跑）");
            ok("理由指向「没有 PIN 来源」而不是「目标不支持」",
                    p.headlineZh.contains("没有可用的 PIN 来源")
                            && !p.headlineZh.contains("不接受"),
                    p.headlineZh);
        }

        // ── 8. 时间估算诚实：给区间，不给单点 ──────────────────────────
        {
            WpsPlan.Plan p = WpsPlan.decide(WpsPlan.ApPin.YES, 0, 0, 65);
            ok("最坏 = 65 × 30 秒", p.slowSeconds() == 65 * 30, "" + p.slowSeconds());
            ok("最好 = 65 × 8 秒", p.fastSeconds() == 65 * 8, "" + p.fastSeconds());
            ok("快于慢", p.fastSeconds() < p.slowSeconds(), "区间反了");
            ok("人类可读：65×30 秒 ≈ 32 分钟",
                    WpsPlan.humanDuration(p.slowSeconds(), true).contains("32"),
                    WpsPlan.humanDuration(p.slowSeconds(), true));
            ok("人类可读：0 秒 → 破折号",
                    "—".equals(WpsPlan.humanDuration(0, true))
                            && "-".equals(WpsPlan.humanDuration(0, false)), "");
            ok("人类可读：3600 秒 → 1 小时",
                    WpsPlan.humanDuration(3600, true).contains("1 小时"),
                    WpsPlan.humanDuration(3600, true));
            ok("人类可读：英文版不带中文", !WpsPlan.humanDuration(3600, false).contains("小时"),
                    WpsPlan.humanDuration(3600, false));
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
