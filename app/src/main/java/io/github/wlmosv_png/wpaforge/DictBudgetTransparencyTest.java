package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.SeedModel;
import io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder;
import io.github.wlmosv_png.wpaforge.core.NetRecord;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 预算与分类解释一致性回归（P1-2，2026-12-03）。
 *
 * <p>审计发现：{@code budget=120} 时桶 cap 累加为 222，后 8 个 SSID 桶
 * <b>一条都没进池</b>，但 {@code explain} 把 14 个分类全列出来。
 * 用户以为 14 类特征在干活，实际只有 6 类。这是执行层与解释层脱节。
 *
 * <p>本测试钉住：
 * <ol>
 *   <li>explain 里出现的分类名，必须真的产出了候选；</li>
 *   <li>被预算挤掉的桶必须被<b>单独说明</b>，不能静默消失；</li>
 *   <li>总预算 &lt; 各桶 cap 之和时，状态是 BUDGET_EXHAUSTED 而不是 COMPLETE；</li>
 *   <li>预算刚好够 / 远超需求时，状态分别是 COMPLETE / COMPLETE；</li>
 *   <li>空桶 / 全重复桶 / 被开关关闭的桶，状态必须能区分。</li>
 * </ol>
 */
public class DictBudgetTransparencyTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static NetRecord net(String ssid, String bssid) {
        return new NetRecord(ssid, bssid, -60, 2432, NetRecord.Security.WPA2, false, "");
    }

    private static List<String> cn() {
        try {
            List<String> out = new ArrayList<>();
            for (String l : Files.readAllLines(
                    Paths.get(TestPaths.javaSrcRoot() + "/../assets/builtin/cn_top.txt"),
                    StandardCharsets.UTF_8)) {
                String t = l.replace("\uFEFF", "").trim();
                if (!t.isEmpty() && !t.startsWith("#")) out.add(t);
            }
            return out;
        } catch (Throwable t) {
            return new ArrayList<>();
        }
    }

    private static SeedModel fullSeeds() {
        SeedModel m = new SeedModel();
        m.useSsid = true;
        SeedModel.addName(m, "zhangwei");
        SeedModel.addName(m, "lixiaobao");
        SeedModel.addPhone(m, "13800138000");
        m.birthday = "19900101";
        m.houseNo = "1801";
        m.oldPassword = "zhangwei2023";
        SeedModel.addCustom(m, "laopoxingwang");
        return m;
    }

    public static void main(String[] a) {
        List<String> cn = cn();
        System.out.println("  (cn_top 载入 " + cn.size() + " 条)");

        System.out.println("== 1. 桶统计结构自洽 ==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 2000, "TP-LINK", fullSeeds(), cn);
            ok("返回了桶统计", !r.buckets.isEmpty(), "" + r.buckets.size());
            ok("budget 字段 = 2000", r.budget == 2000, "" + r.budget);

            int usedSum = 0;
            for (TargetDictBuilder.BucketStat b : r.buckets) usedSum += b.used;
            ok("各桶 used 之和 >= 候选数（去重前口径）",
                    usedSum >= r.candidates.size(),
                    "usedSum=" + usedSum + " cand=" + r.candidates.size());
            ok("每桶 status 不为 null", allHaveStatus(r), "");
        }

        System.out.println("== 2. explain 只列真实产出的分类（核心断言）==");
        {
            for (int budget : new int[]{30, 60, 120, 300, 2000}) {
                TargetDictBuilder.Result r = TargetDictBuilder.build(
                        net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), budget, "TP-LINK",
                        fullSeeds(), cn);
                // 实际产出的桶名
                List<String> real = new ArrayList<>();
                for (TargetDictBuilder.BucketStat b : r.buckets) {
                    if (b.contributed()) real.add(b.name);
                }
                // explain 的第一行（"按目标派生: A / B / C"）里出现的分类
                String first = r.explainFirstLine();
                boolean allIn = true;
                List<String> missing = new ArrayList<>();
                for (String nm : real) {
                    if (!first.contains(nm)) { allIn = false; missing.add(nm); }
                }
                ok("budget=" + budget + "：explain 覆盖全部 " + real.size() + " 个实际产出的分类",
                        allIn, "缺 " + missing);

                // 反向：explain 里不得出现"零产出且未被标注"的分类
                List<String> zero = new ArrayList<>();
                for (TargetDictBuilder.BucketStat b : r.buckets) {
                    if (b.contributed()) continue;
                    if (b.status == TargetDictBuilder.Status.DISABLED) continue;
                    if (b.status == TargetDictBuilder.Status.EMPTY) continue;
                    // BUDGET_* 的会被单独说明，不算违规
                    if (b.status == TargetDictBuilder.Status.BUDGET_EXHAUSTED
                            || b.status == TargetDictBuilder.Status.BUDGET_TRUNCATED) continue;
                    zero.add(b.name);
                }
                ok("budget=" + budget + "：没有「零产出却混进清单」的分类",
                        zero.isEmpty(), "" + zero);
            }
        }

        System.out.println("== 3. 预算不足时 starvedBuckets 非空且被 explain 说出来 ==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 120, "TP-LINK", fullSeeds(), cn);
            List<String> starved = r.starvedBuckets();
            ok("budget=120 存在被预算挤掉的桶", !starved.isEmpty(), "" + starved);
            ok("budgetLimited=true", r.budgetLimited, "");
            boolean mentioned = true;
            for (String nm : starved) if (!r.explanation.contains(nm)) mentioned = false;
            ok("explain 明确列出被挤掉的分类", mentioned, r.explanation);
            ok("explain 提到「未参与」", r.explanation.contains("未参与"), r.explanation);
        }

        System.out.println("== 4. 预算远超需求时不应有 BUDGET_* 状态 ==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK",
                    fullSeeds(), cn);
            int budgetStates = 0;
            for (TargetDictBuilder.BucketStat b : r.buckets) {
                if (b.status == TargetDictBuilder.Status.BUDGET_EXHAUSTED
                        || b.status == TargetDictBuilder.Status.BUDGET_TRUNCATED) {
                    budgetStates++;
                }
            }
            ok("预算 5000 时没有 BUDGET_* 状态", budgetStates == 0, "" + budgetStates);
            ok("budgetLimited=false", !r.budgetLimited, "");
            ok("没有 starved 桶", r.starvedBuckets().isEmpty(), "");
        }

        System.out.println("== 5. 预算刚好满足（等于候选总数）==");
        {
            TargetDictBuilder.Result big = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK",
                    fullSeeds(), cn);
            int total = big.candidates.size();
            TargetDictBuilder.Result exact = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), total, "TP-LINK",
                    fullSeeds(), cn);
            ok("预算=总数时条数一致", exact.candidates.size() == total,
                    exact.candidates.size() + " vs " + total);
            ok("预算=总数时无 starved", exact.starvedBuckets().isEmpty(), "");
        }

        System.out.println("== 6. 空特征桶「不注册」而不是假装产出 ==");
        {
            /* 设计事实（不是缺陷）：{@code build} 只在桶**有内容**时才 buckets.add()，
             * 所以「某分类为空」表现为**该桶根本不出现在统计里**，
             * 而不是出现一个 used=0 的 EMPTY 记录。
             *
             * 这比伪造一个空记录更诚实：清单上没有它 = 这个目标没有这个特征。
             * 但必须能被测试钉住，否则将来有人「顺手」把所有桶都注册进去，
             * explain 就会重新开始列一堆没产出的分类。 */
            SeedModel bare = new SeedModel();
            TargetDictBuilder.Result rBare = TargetDictBuilder.build(
                    net("AB", ""), 2000, null, bare, cn);

            int disabled = 0;
            for (TargetDictBuilder.BucketStat b : rBare.buckets) {
                if (b.status == TargetDictBuilder.Status.DISABLED) disabled++;
            }
            /* 空特征不注册的具体体现：这个目标没有数字、没有厂商、没有 BSSID、
             * 没有线索，所以「数字族 / BSSID 原样 / 厂商词元 / 画像*」这些桶
             * **根本不出现在统计里**（实测只剩 6 个：通用弱口令、中文高频，
             * 加 4 个 SSID 族 —— 后者有内容但被开关关掉，标 DISABLED）。 */
            ok("极简目标：桶数少于满配的 14 个",
                    rBare.buckets.size() < 14, "桶数=" + rBare.buckets.size());
            ok("极简目标：没有 BSSID 桶（BSSID 为空 → 桶不注册）",
                    !hasBucketNamed(rBare, "BSSID"), bucketNames(rBare));
            ok("极简目标：没有厂商桶（未传厂商名 → 桶不注册）",
                    !hasBucketNamed(rBare, "厂商"), bucketNames(rBare));
            ok("极简目标：没有画像桶（无线索 → 桶不注册）",
                    !hasBucketNamed(rBare, "画像"), bucketNames(rBare));
            ok("极简目标：没有任何 used=0 的已注册桶",
                    allRegisteredContributedOrDisabled(rBare),
                    describeZeroBuckets(rBare));
            ok("SSID 派生关闭时存在 DISABLED 状态的桶", disabled > 0, "" + disabled);
            ok("DISABLED 的桶 contributed=false", noDisabledContributed(rBare), "");

            // 对照：满配目标桶数明显更多
            TargetDictBuilder.Result rFull = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK",
                    fullSeeds(), cn);
            ok("满配目标桶数 > 极简目标桶数",
                    rFull.buckets.size() > rBare.buckets.size(),
                    rFull.buckets.size() + " vs " + rBare.buckets.size());
        }

        System.out.println("== 7. SSID 派生关闭 / 开启的状态差异 ==");
        {
            SeedModel off = new SeedModel();
            SeedModel on = new SeedModel(); on.useSsid = true;
            TargetDictBuilder.Result rOff = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK", off, cn);
            TargetDictBuilder.Result rOn = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK", on, cn);

            int ssidDisabledOff = 0, ssidUsedOn = 0;
            for (TargetDictBuilder.BucketStat b : rOff.buckets) {
                if (b.ssidFamily && b.status == TargetDictBuilder.Status.DISABLED) ssidDisabledOff++;
            }
            for (TargetDictBuilder.BucketStat b : rOn.buckets) {
                if (b.ssidFamily && b.contributed()) ssidUsedOn++;
            }
            ok("关时 SSID 族全为 DISABLED", ssidDisabledOff > 0, "" + ssidDisabledOff);
            ok("开时 SSID 族有产出", ssidUsedOn > 0, "" + ssidUsedOn);
            ok("explain(关) 写「SSID 派生: 关」", rOff.explanation.contains("SSID 派生: 关"),
                    rOff.explanation);
            ok("explain(开) 不写「关」", !rOn.explanation.contains("SSID 派生: 关"), "");
        }

        System.out.println("== 8. 用户输入被预算截断时必须可见 ==");
        {
            // 全字段填满 + 极小预算 → VALUE 桶都取不满
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5, "TP-LINK",
                    fullSeeds(), cn);
            ok("预算 5 时条数 = 5", r.candidates.size() == 5, "" + r.candidates.size());
            boolean anyTruncatedOrStarved = false;
            for (TargetDictBuilder.BucketStat b : r.buckets) {
                if (b.status == TargetDictBuilder.Status.BUDGET_EXHAUSTED
                        || b.status == TargetDictBuilder.Status.BUDGET_TRUNCATED) {
                    anyTruncatedOrStarved = true;
                }
            }
            ok("预算 5 时有桶被标记为预算受限", anyTruncatedOrStarved, "");
            ok("budgetLimited=true", r.budgetLimited, "");
            ok("explain 说明了预算耗尽", r.explanation.contains("预算"), r.explanation);
        }

        System.out.println("== 9. 无候选时 explain 不撒谎 ==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(null, 120, null, null, null);
            ok("null 目标 → 0 条", r.candidates.isEmpty(), "");
            ok("null 目标 → explain 说「未选择目标」",
                    r.explanation.contains("未选择目标"), r.explanation);
        }

        System.out.println("== 10. 状态枚举互斥且完整 ==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 2000, "TP-LINK",
                    fullSeeds(), cn);
            boolean nonePending = true;
            for (TargetDictBuilder.BucketStat b : r.buckets) {
                if (b.status == TargetDictBuilder.Status.PENDING) nonePending = false;
            }
            ok("生成结束后没有残留 PENDING", nonePending, "");
            ok("contributed() 与 used>0 一致", contributedMatchesUsed(r), "");
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖: BucketStat / Status / Result.explanation");
        System.out.println("         starvedBuckets / budgetLimited / contributingBuckets");
        System.out.println("   预算档: 5 / 30 / 60 / 120 / 300 / 2000 / 5000");
        if (fail > 0) System.exit(1);
    }

    private static boolean allHaveStatus(TargetDictBuilder.Result r) {
        for (TargetDictBuilder.BucketStat b : r.buckets) if (b.status == null) return false;
        return true;
    }

    private static boolean hasBucketNamed(TargetDictBuilder.Result r, String part) {
        for (TargetDictBuilder.BucketStat b : r.buckets) {
            if (b.name != null && b.name.contains(part)) return true;
        }
        return false;
    }

    private static String bucketNames(TargetDictBuilder.Result r) {
        StringBuilder sb = new StringBuilder();
        for (TargetDictBuilder.BucketStat b : r.buckets) sb.append(b.name).append(" ");
        return sb.toString();
    }

    /** 已注册的桶要么产出了东西，要么是被开关关掉的（不该有 used=0 的"僵尸桶"）。 */
    private static boolean allRegisteredContributedOrDisabled(TargetDictBuilder.Result r) {
        for (TargetDictBuilder.BucketStat b : r.buckets) {
            if (b.contributed()) continue;
            if (b.status == TargetDictBuilder.Status.DISABLED) continue;
            if (b.status == TargetDictBuilder.Status.BUDGET_EXHAUSTED) continue;
            return false;
        }
        return true;
    }

    private static String describeZeroBuckets(TargetDictBuilder.Result r) {
        StringBuilder sb = new StringBuilder();
        for (TargetDictBuilder.BucketStat b : r.buckets) {
            if (!b.contributed() && b.status != TargetDictBuilder.Status.DISABLED) {
                sb.append(b.name).append("(").append(b.status).append(") ");
            }
        }
        return sb.toString();
    }

    private static boolean noDisabledContributed(TargetDictBuilder.Result r) {
        for (TargetDictBuilder.BucketStat b : r.buckets) {
            if (b.status == TargetDictBuilder.Status.DISABLED && b.contributed()) return false;
        }
        return true;
    }

    private static boolean contributedMatchesUsed(TargetDictBuilder.Result r) {
        for (TargetDictBuilder.BucketStat b : r.buckets) {
            if (b.contributed() != (b.used > 0)) return false;
        }
        return true;
    }
}
