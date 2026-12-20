package io.github.wlmosv_png.wpaforge.audit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * {@link PhoneDictPlan} 的决策测试（1.9.110）。
 *
 * <h3>这份测试要防的三类事故</h3>
 * <ol>
 *   <li><b>假条数</b>：界面说 1 万条、实际写出 1 亿条。⇒ 预览与生成必须同源，
 *       由 {@link PhoneDictPlan#entriesOf} 一处给出，这里逐组合核对。</li>
 *   <li><b>把跑不完说成能跑</b>：旧代码按「10 万条」判可在线，而 10 万条 × 6 秒
 *       = 6.9 天。⇒ 可行性只认秒数，这里用边界值钉死。</li>
 *   <li><b>超预算还给在线计划</b>：用户说「15 分钟」，结果给出 16 小时的步骤。
 *       ⇒ {@code decide} 必须按秒累加裁剪，塞不下的挪到 exportOnly。</li>
 * </ol>
 *
 * <h3>真机数据校准</h3>
 * 全 App 统一口径 {@code RateModel.SEC_PER_CANDIDATE = 6.0}（本机历史中位 7.46 秒/条，
 * 取偏乐观值）。所以本测试里所有「秒数」断言都按 6 秒/条。
 */
public final class PhoneDictPlanTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    private static final double SEC = RateModel.SEC_PER_CANDIDATE;

    /** 本地两个号段（常州移动的形态，与内置模板示例一致）。 */
    private static final List<String> LOCAL2 =
            Arrays.asList("1380512", "1390512");

    private static final int YR = 2026;

    public static void main(String[] args) {
        System.out.println("=== PhoneDictPlan（手机号字典分层与预算反选）===");

        // ── 1. 尾号族分级：T1 ⊂ T2 ⊂ T3，且并集 = 原 tailPatterns ──────
        {
            List<String> t1 = PhoneSegs.tailTier1();
            List<String> t2 = PhoneSegs.tailTier2(YR);
            List<String> t3 = PhoneSegs.tailTier3(YR);
            List<String> legacy = PhoneSegs.tailPatterns(YR);

            /* 实算 35：10 全同 + 7 升顺 + 7 降顺 + 12 ABAB = 36，其中 6666 重复 → 35。
             * 原以为 34 是把顺子算成 6 组（实际 0123456789 能切出 7 组 4 位顺子）。 */
            ok("T1 = 35 条（去重后）", t1.size() == 35, "" + t1.size());
            ok("T1 ⊂ T2", t2.containsAll(t1), "分层不是包含关系");
            ok("T2 ⊂ T3", t3.containsAll(t2), "分层不是包含关系");
            ok("T3 与旧 tailPatterns 完全一致（不改变既有字典内容）",
                    t3.size() == legacy.size() && t3.containsAll(legacy),
                    "T3=" + t3.size() + " legacy=" + legacy.size());
            ok("T2 = T1 + 出生年（53 个年份）", t2.size() == t1.size() + 53,
                    "" + t2.size());
            ok("T3 = T2 + 16 个月日/谐音", t3.size() == t2.size() + 16, "" + t3.size());
            ok("T1 全是 4 位数字", allFourDigits(t1), "");
        }

        // ── 2. 条数口径：与生成侧必须一致 ────────────────────────────────
        {
            long e1 = PhoneDictPlan.entriesOf(LOCAL2, PhoneDictPlan.TailTier.T1, YR);
            ok("2 段 × T1(35) = 70 条", e1 == 70, "" + e1);

            long eFull4 = PhoneDictPlan.entriesOf(LOCAL2, PhoneDictPlan.TailTier.FULL4, YR);
            ok("2 段 × 全尾号 = 20000 条", eFull4 == 20000, "" + eFull4);

            List<String> nat = PhoneSegs.prefixesOf(PhoneSegs.all());
            ok("54 个全国段", nat.size() == 54, "" + nat.size());

            /* 关键：3 位段 + 4 位尾号 = 7 位，不是合法 WPA 口令 → 必须判 0。
             * 旧实现会算成 54×35=1890，界面显示「1890 条」而实际生成 0 条。 */
            ok("3 位段 + 4 位尾号 = 非法组合 → 0（防假条数）",
                    PhoneDictPlan.entriesOf(nat, PhoneDictPlan.TailTier.T1, YR) == 0,
                    "" + PhoneDictPlan.entriesOf(nat, PhoneDictPlan.TailTier.T1, YR));

            int t8 = PhoneSegs.tailTier1Len8().size();
            long eNat8 = PhoneDictPlan.entriesOf(nat, PhoneDictPlan.TailTier.T1L8, YR);
            ok("全国 54 段 × 8 位结构尾号 = 54 × " + t8,
                    eNat8 == 54L * t8, "" + eNat8);
            ok("8 位族条数能在一天内跑完（广撒网的可行性）",
                    DictSources.onlineFeasible(eNat8),
                    eNat8 + " × 6s = " + (eNat8 * SEC / 3600) + "h");
            ok("8 位族每个尾号都是 8 位",
                    allLen(PhoneSegs.tailTier1Len8(), 8), "");
            ok("7 位段 + 8 位尾号 = 非法组合 → 0（防假条数）",
                    PhoneDictPlan.entriesOf(LOCAL2, PhoneDictPlan.TailTier.T1L8, YR) == 0, "");

            long eNatFull8 = PhoneDictPlan.entriesOf(nat, PhoneDictPlan.TailTier.FULL8, YR);
            ok("全国 54 段 × 全 8 位 = 54 亿条",
                    eNatFull8 == 54L * PhoneSegs.PREFIX3_SPACE, "" + eNatFull8);

            // 非法组合按 0 计，不返回"看起来能跑"的假数
            ok("3 位段配全尾号(4) 不合法 → 0",
                    PhoneDictPlan.entriesOf(nat, PhoneDictPlan.TailTier.FULL4, YR) == 0, "");
            ok("7 位段配全 8 位 不合法 → 0",
                    PhoneDictPlan.entriesOf(LOCAL2, PhoneDictPlan.TailTier.FULL8, YR) == 0, "");
            ok("空段 → 0", PhoneDictPlan.entriesOf(new ArrayList<>(), 
                    PhoneDictPlan.TailTier.T1, YR) == 0, "");
            ok("null → 0", PhoneDictPlan.entriesOf(null,
                    PhoneDictPlan.TailTier.T1, YR) == 0, "");
        }

        // ── 3. 可行性只认秒数（这条是 P0 修的那个 bug）─────────────────
        {
            ok("10000 条（16.7h）算可在线", DictSources.onlineFeasible(10000), "");
            ok("14400 条（24h，正好边界）算可在线", DictSources.onlineFeasible(14400), "");
            ok("20000 条（33h）**不**算可在线", !DictSources.onlineFeasible(20000),
                    "这是修掉的旧 bug：按 10 万条判断会误判");
            ok("100000 条（6.9 天）**不**算可在线", !DictSources.onlineFeasible(100000),
                    "旧 HUGE_ENTRIES=100000 会判可在线，实际 6.9 天");
            ok("0 条不算可在线（不给假结论）", !DictSources.onlineFeasible(0), "");
            ok("estimateSeconds 与 6 秒/条一致",
                    DictSources.estimateSeconds(1000) == 6000,
                    "" + DictSources.estimateSeconds(1000));
        }

        // ── 4. 预算反选：塞不下的不许出现在在线步骤里 ──────────────────
        {
            PhoneDictPlan.Plan p15 = PhoneDictPlan.decide(LOCAL2, null,
                    PhoneDictPlan.BUDGET_15M, YR);
            ok("15 分钟预算 → 有在线步骤", p15.hasOnline(), p15.headlineZh);
            ok("15 分钟预算 → 总秒数不超预算",
                    p15.totalSeconds <= PhoneDictPlan.BUDGET_15M,
                    p15.totalSeconds + "s > 900s");
            ok("15 分钟预算 → 只出 T1 档",
                    p15.steps.size() == 1
                            && p15.steps.get(0).tier == PhoneDictPlan.TailTier.T1,
                    p15.steps.size() + " 步");

            PhoneDictPlan.Plan p4h = PhoneDictPlan.decide(LOCAL2, null,
                    PhoneDictPlan.BUDGET_4H, YR);
            ok("4 小时预算 → 步数多于 15 分钟",
                    p4h.steps.size() > p15.steps.size(), p4h.steps.size() + " 步");
            ok("4 小时预算 → 总秒数不超预算",
                    p4h.totalSeconds <= PhoneDictPlan.BUDGET_4H,
                    p4h.totalSeconds + "s");
            ok("4 小时预算 → 条数单调增加",
                    p4h.totalEntries > p15.totalEntries,
                    p15.totalEntries + " -> " + p4h.totalEntries);

            PhoneDictPlan.Plan p24 = PhoneDictPlan.decide(LOCAL2, null,
                    PhoneDictPlan.BUDGET_24H, YR);
            ok("一天预算 → 覆盖 ≥ 4 小时预算",
                    p24.totalEntries >= p4h.totalEntries, "");
        }

        // ── 5. 全国号段：这是"强功能"的主体 ───────────────────────────
        {
            // 只筛出移动的老段（13x/15x），模拟"按运营商 + 年代"筛选后的结果
            List<String> mobileOld = new ArrayList<>();
            for (PhoneSegs.Seg s : PhoneSegs.all()) {
                if (s.op == PhoneSegs.OP_MOBILE && s.year <= 2008) mobileOld.add(s.p3);
            }
            ok("移动 2008 年前的老段有若干个（不是空筛）", mobileOld.size() >= 5,
                    "" + mobileOld.size());

            PhoneDictPlan.Plan pn = PhoneDictPlan.decide(
                    new ArrayList<String>(), mobileOld, PhoneDictPlan.BUDGET_4H, YR);
            ok("只给全国段（无本地段）也能出计划", pn.hasOnline(), pn.headlineZh);
            ok("全国段计划的字节数落在预算内",
                    pn.totalSeconds <= PhoneDictPlan.BUDGET_4H, pn.totalSeconds + "s");
            /* 全国段只能用 8 位尾号族（3+4=7 位不是合法口令），
             * 所以这里期望的是 T1L8 而不是 T1。 */
            ok("第一步是 8 位结构尾号（全国段唯一合法形态）",
                    pn.steps.get(0).tier == PhoneDictPlan.TailTier.T1L8,
                    pn.steps.get(0).tier.name());
            ok("全国段的条数 = 段数 × 尾号数（与 entriesOf 同源）",
                    pn.steps.get(0).entries
                            == PhoneDictPlan.entriesOf(mobileOld,
                                    PhoneDictPlan.TailTier.T1L8, YR),
                    "" + pn.steps.get(0).entries);
            ok("全国段第一步的条数 = 段数 × 8 位族条目数",
                    pn.steps.get(0).entries
                            == (long) mobileOld.size() * PhoneSegs.tailTier1Len8().size(),
                    "" + pn.steps.get(0).entries);
        }

        // ── 6. 没有号段时不许瞎猜 ──────────────────────────────────────
        {
            PhoneDictPlan.Plan p = PhoneDictPlan.decide(
                    new ArrayList<String>(), new ArrayList<String>(),
                    PhoneDictPlan.BUDGET_1H, YR);
            ok("两边都空 → 没有在线步骤", !p.hasOnline(), "");
            ok("两边都空 → 说明要去补号段",
                    p.headline( true).contains("号段"), p.headlineZh);
            ok("两边都空 → 总条数为 0", p.totalEntries == 0, "" + p.totalEntries);
        }

        // ── 7. 导出路线永远可用（跑不完的不能悄悄丢掉）─────────────────
        {
            PhoneDictPlan.Plan p = PhoneDictPlan.decide(LOCAL2, null,
                    PhoneDictPlan.BUDGET_15M, YR);
            ok("永远附带「全国全 8 位」导出项",
                    hasTier(p.exportOnly, PhoneDictPlan.TailTier.FULL8), "");
            ok("有本地段时附带「本地全尾号」导出项",
                    hasTier(p.exportOnly, PhoneDictPlan.TailTier.FULL4), "");
            boolean allExportHuge = true;
            for (PhoneDictPlan.Step s : p.exportOnly) {
                if (DictSources.onlineFeasible(s.entries)) allExportHuge = false;
            }
            ok("导出项都是「在线跑不完」的量级（否则不该标导出）", allExportHuge, "");
        }

        // ── 8. 生成侧与预览侧同源（防"预览 1 万建出 1 亿"）──────────────
        {
            PhoneDictPlan.Plan p = PhoneDictPlan.decide(LOCAL2, null,
                    PhoneDictPlan.BUDGET_4H, YR);
            boolean consistent = true;
            for (PhoneDictPlan.Step s : p.steps) {
                if (s.tier.sampled()) {
                    // 采样族：真实展开出来的条数必须等于 entriesOf
                    List<String> lines = PhoneDictPlan.expandOf(s, YR, 1_000_000);
                    if (lines.size() != s.entries) consistent = false;
                } else {
                    // 全排列族：DictRule 估出来的条数必须等于 entriesOf
                    DictRule r = PhoneDictPlan.ruleOf(s);
                    if (r == null || r.estimateCount() != s.entries) consistent = false;
                }
            }
            ok("每一步的「预览条数」都等于「生成条数」", consistent,
                    "有不一致 → 会出现假条数");

            // 展开出来的口令必须合法（8–63 位）
            PhoneDictPlan.Step first = p.steps.get(0);
            List<String> lines = PhoneDictPlan.expandOf(first, YR, 1_000_000);
            boolean lenOk = true;
            for (String x : lines) if (x.length() < 8 || x.length() > 63) lenOk = false;
            ok("展开出的候选都在 8–63 位（WPA 合法长度）", lenOk, "");
            ok("展开出的候选都是纯数字", allDigits(lines), "");
        }

        // ── 9. 预算标签与档位自洽 ──────────────────────────────────────
        {
            long[] bs = PhoneDictPlan.budgets();
            ok("预算档位数 = 5", bs.length == 5, "" + bs.length);
            boolean asc = true;
            for (int i = 1; i < bs.length; i++) if (bs[i] <= bs[i - 1]) asc = false;
            ok("档位严格递增", asc, "");
            ok("15 分钟档标签", PhoneDictPlan.budgetLabel(PhoneDictPlan.BUDGET_15M, true)
                    .contains("15"), "");
            ok("一天档标签与 8 小时档不同",
                    !PhoneDictPlan.budgetLabel(PhoneDictPlan.BUDGET_24H, true)
                            .equals(PhoneDictPlan.budgetLabel(PhoneDictPlan.BUDGET_8H, true)),
                    "");
        }

        // ── 10. 排序原则：本地优先于全国 ───────────────────────────────
        {
            PhoneDictPlan.Plan p = PhoneDictPlan.decide(LOCAL2,
                    PhoneSegs.prefixesOf(PhoneSegs.all()),
                    PhoneDictPlan.BUDGET_8H, YR);
            ok("同时有本地段与全国段时，第一步是本地",
                    !p.steps.isEmpty()
                            && p.steps.get(0).scope == PhoneDictPlan.Scope.LOCAL,
                    p.steps.isEmpty() ? "无步骤" : p.steps.get(0).scope.name());
        }

        System.out.println();
        System.out.println("=== PhoneDictPlan: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- 工具

    private static boolean hasTier(List<PhoneDictPlan.Step> xs,
                                   PhoneDictPlan.TailTier t) {
        for (PhoneDictPlan.Step s : xs) if (s.tier == t) return true;
        return false;
    }

    private static boolean allFourDigits(List<String> xs) {
        for (String s : xs) {
            if (s.length() != 4) return false;
            for (int i = 0; i < 4; i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        }
        return true;
    }

    private static boolean allLen(List<String> xs, int len) {
        for (String s : xs) if (s.length() != len) return false;
        return true;
    }

    private static boolean allDigits(List<String> xs) {
        for (String s : xs) {
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
            }
        }
        return true;
    }
}
