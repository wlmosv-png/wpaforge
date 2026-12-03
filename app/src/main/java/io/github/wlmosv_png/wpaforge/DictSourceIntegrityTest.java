package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.Candidate;
import io.github.wlmosv_png.wpaforge.audit.SeedDeriver;
import io.github.wlmosv_png.wpaforge.audit.SeedModel;
import io.github.wlmosv_png.wpaforge.audit.SmartSorter;
import io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder;
import io.github.wlmosv_png.wpaforge.core.NetRecord;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 事实/推测分离 + 用户事实不被截断 + 组合轮转 + 弱片段降权
 * （P1-4 / P1-5 / P1-6 / P1-8，2026-12-03）。
 *
 * <p>审计的四条发现，本质是同一件事：<b>系统把自己猜的东西和用户给的东西混在一起了</b>。
 * <ul>
 *   <li>P1-4：只填 1 个拼音 → 12 条全标 USER_SEED，真原值只有 2 条；</li>
 *   <li>P1-5：VALUE cap=20 静默截掉 3 条用户亲手填的事实；</li>
 *   <li>P1-6：4 个名字的 COMBO 配额是 [6,6,3,0]，第 4 个白填；</li>
 *   <li>P1-8：号段前四位 1380 与精确手机号同权 +500，噪声压过真实高频。</li>
 * </ul>
 */
public class DictSourceIntegrityTest {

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
        SeedModel.addPhone(m, "13800138000");
        SeedModel.addPhone(m, "13900139000");
        SeedModel.addPhone(m, "13700137000");
        SeedModel.addPhone(m, "13600136000");
        SeedModel.addName(m, "zhangwei");
        SeedModel.addName(m, "lixiaobao");
        SeedModel.addName(m, "wangfang");
        SeedModel.addName(m, "chenjie");
        m.birthday = "19900101";
        m.houseNo = "1801";
        m.landline = "051288889999";
        m.oldPassword = "zhangwei2023";
        SeedModel.addCustom(m, "laopoxingwang");
        return m;
    }

    public static void main(String[] a) {
        List<String> cn = cn();

        System.out.println("== 1. P1-4：事实与推测必须分得开 ==");
        {
            SeedModel one = new SeedModel();
            SeedModel.addName(one, "zhangwei");
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("FAST_E972", "AA:BB:CC:44:95:A9"), 5000, null, one, cn);

            int seedTagged = 0, facts = 0, speculative = 0;
            List<String> factList = new ArrayList<>();
            for (Candidate c : r.candidates) {
                if (c.origin == Candidate.Origin.USER_SEED) {
                    seedTagged++;
                    if (c.isUserFact()) { facts++; factList.add(c.password); }
                    if (c.isSpeculative()) speculative++;
                }
            }
            ok("USER_SEED 标签数 = 12（与审计一致）", seedTagged == 12, "" + seedTagged);
            ok("其中真正的「用户事实」只有 2 条（zhangwei / Zhangwei）",
                    facts == 2, "" + facts + " " + factList);
            ok("其余 10 条被标为推测（COMBO/MANGLE）", speculative == 10, "" + speculative);
            ok("zhangwei 被认定为事实", factList.contains("zhangwei"), "" + factList);
            ok("zhangwei! 不被认定为事实", !factList.contains("zhangwei!"), "" + factList);
            ok("zhangwei520 不被认定为事实", !factList.contains("zhangwei520"), "" + factList);
        }

        System.out.println("== 2. Candidate.Tier 的三层映射正确 ==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("FAST_E972", "AA:BB:CC:44:95:A9"), 5000, null, fullSeeds(), cn);
            int value = 0, combo = 0, mangle = 0, builtin = 0, unknown = 0;
            for (Candidate c : r.candidates) {
                switch (c.tier) {
                    case VALUE: value++; break;
                    case COMBO: combo++; break;
                    case MANGLE: mangle++; break;
                    case BUILTIN: builtin++; break;
                    default: unknown++;
                }
            }
            ok("存在 VALUE 层（用户事实）", value > 0, "" + value);
            ok("存在 COMBO 层", combo > 0, "" + combo);
            ok("存在 MANGLE 层", mangle > 0, "" + mangle);
            ok("存在 BUILTIN 层", builtin > 0, "" + builtin);
            ok("派生结果里没有 UNKNOWN（全部标注）", unknown == 0, "" + unknown);
            ok("四层之和 = 候选总数",
                    value + combo + mangle + builtin == r.candidates.size(),
                    (value + combo + mangle + builtin) + " vs " + r.candidates.size());
        }

        System.out.println("== 3. P1-5：用户填的事实一条都不能丢 ==");
        {
            SeedModel m = fullSeeds();
            List<String> valueVals = new ArrayList<>();
            for (SeedDeriver.Item it : SeedDeriver.profile(m)) {
                if (it.tier == SeedDeriver.Tier.VALUE) valueVals.add(it.value);
            }
            ok("VALUE 产出 > 20（旧 cap=20 会截断）", valueVals.size() > 20,
                    "" + valueVals.size());

            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK", m, cn);
            Set<String> got = new HashSet<>();
            for (Candidate c : r.candidates) got.add(c.password);
            List<String> missing = new ArrayList<>();
            for (String v : valueVals) if (!got.contains(v)) missing.add(v);
            ok("全部 " + valueVals.size() + " 条 VALUE 都进了池", missing.isEmpty(),
                    "缺 " + missing);

            // 审计点名的三条
            ok("宽带账号 051288889999 未被截断", got.contains("051288889999"), "");
            ok("宽带后 8 位 88889999 未被截断", got.contains("88889999"), "");
            ok("自由词 laopoxingwang 未被截断", got.contains("laopoxingwang"), "");

            // VALUE 桶的状态应该是 COMPLETE 或 CAPPED，不是被 cap 掐死
            TargetDictBuilder.BucketStat valueBucket = null;
            for (TargetDictBuilder.BucketStat b : r.buckets) {
                if (b.name.contains("原值")) { valueBucket = b; break; }
            }
            ok("找到 VALUE 桶统计", valueBucket != null, "");
            if (valueBucket != null) {
                ok("VALUE 桶 used = 全部 VALUE 条数",
                        valueBucket.used == valueVals.size(),
                        valueBucket.used + " vs " + valueVals.size());
                ok("VALUE 桶状态不是 CAPPED（没被单桶上限掐）",
                        valueBucket.status != TargetDictBuilder.Status.CAPPED,
                        "" + valueBucket.status);
            }
        }

        System.out.println("== 4. P1-6：4 个名字都要参与组合（轮转）==");
        {
            SeedModel m = new SeedModel();
            SeedModel.addName(m, "zhangwei");
            SeedModel.addName(m, "lixiaobao");
            SeedModel.addName(m, "wangfang");
            SeedModel.addName(m, "chenjie");
            SeedModel.addPhone(m, "13800138000");
            m.birthday = "19900101";
            m.houseNo = "1801";

            String[] names = {"zhangwei", "lixiaobao", "wangfang", "chenjie"};
            int[] perName = new int[4];
            int combos = 0;
            for (SeedDeriver.Item it : SeedDeriver.profile(m)) {
                if (it.tier != SeedDeriver.Tier.COMBO) continue;
                combos++;
                String v = it.value.toLowerCase(Locale.ROOT);
                for (int k = 0; k < 4; k++) if (v.contains(names[k])) perName[k]++;
            }
            ok("COMBO 总数 = 24（上限）", combos == 24, "" + combos);
            boolean allIn = true;
            for (int k = 0; k < 4; k++) if (perName[k] == 0) allIn = false;
            ok("**4 个名字全部参与组合**（旧实现是 [6,6,3,0]）", allIn,
                    java.util.Arrays.toString(perName));
            // 分布应当接近均匀（轮转的直接后果）
            int min = Integer.MAX_VALUE, max = 0;
            for (int k = 0; k < 4; k++) { min = Math.min(min, perName[k]); max = Math.max(max, perName[k]); }
            ok("各名字配额接近均匀（max-min <= 2）", max - min <= 2,
                    java.util.Arrays.toString(perName));
        }

        System.out.println("== 5. P1-8：弱片段不进强片段集合 ==");
        {
            SeedModel m = new SeedModel();
            SeedModel.addPhone(m, "13800138000");
            List<String> strong = SeedDeriver.shortFragments(m);
            List<String> weak = SeedDeriver.weakFragments(m);

            ok("强片段含后八位 00138000", strong.contains("00138000"), "" + strong);
            ok("强片段含后四位 8000", strong.contains("8000"), "" + strong);
            ok("**强片段不含号段前四位 1380**", !strong.contains("1380"), "" + strong);
            ok("弱片段含号段前四位 1380", weak.contains("1380"), "" + weak);
            ok("弱片段含号段前三位 138", weak.contains("138"), "" + weak);
            /* 判交集只看结果集合是否为空。
             * 注意 retainAll 的返回值是「本集合是否被改动过」——
             * [00138000,8000] ∩ [1380,138] = ∅ 时它照样返回 true
             * （因为集合从 2 个元素变成了 0 个）。用它当判据是错的。 */
            Set<String> overlap = new HashSet<>(strong);
            overlap.retainAll(new HashSet<>(weak));
            ok("强片段与弱片段不重叠", overlap.isEmpty(), "交集 = " + overlap);
        }

        System.out.println("== 6. P1-8：噪声候选不再压过真实高频 ==");
        {
            SeedModel m = new SeedModel();
            SeedModel.addPhone(m, "13800138000");
            List<Candidate> pool = new ArrayList<>();
            pool.add(new Candidate("13800138000", Candidate.Origin.USER_SEED, Candidate.Tier.VALUE));
            pool.add(new Candidate("abc1380xyz", Candidate.Origin.USER_DICT, Candidate.Tier.BUILTIN));
            pool.add(new Candidate("12345678", Candidate.Origin.DIGITS, Candidate.Tier.BUILTIN));

            List<Candidate> sorted = SmartSorter.prioritize(
                    net("FAST_E972", "AA:BB:CC:44:95:A9"), pool, 0, m, null);
            int posExact = -1, posNoise = -1, posCommon = -1;
            for (int i = 0; i < sorted.size(); i++) {
                String p = sorted.get(i).password;
                if ("13800138000".equals(p)) posExact = i;
                else if ("abc1380xyz".equals(p)) posNoise = i;
                else if ("12345678".equals(p)) posCommon = i;
            }
            ok("精确手机号排第一", posExact == 0, "" + posExact);
            ok("**只含号段的噪声排在真实高频之后**", posNoise > posCommon,
                    "noise=" + posNoise + " common=" + posCommon);
            ok("噪声排最后", posNoise == 2, "" + posNoise);
        }

        System.out.println("== 7. 弱片段覆盖出生年前两位 ==");
        {
            SeedModel m = new SeedModel();
            m.birthday = "19900101";
            List<String> weak = SeedDeriver.weakFragments(m);
            List<String> strong = SeedDeriver.shortFragments(m);
            ok("弱片段含 19（出生年前两位）", weak.contains("19"), "" + weak);
            ok("强片段含 1990（出生年）", strong.contains("1990"), "" + strong);
            ok("强片段不含 19", !strong.contains("19"), "" + strong);
        }

        System.out.println("== 8. Candidate 兼容性：老构造点不受影响 ==");
        {
            Candidate old = new Candidate("abc", Candidate.Origin.USER_DICT);
            ok("老构造 tier = UNKNOWN", old.tier == Candidate.Tier.UNKNOWN, "" + old.tier);
            ok("老构造 isUserFact=false", !old.isUserFact(), "");
            ok("老构造 isSpeculative=false", !old.isSpeculative(), "");
            ok("equals 仍按口令比较", old.equals(new Candidate("abc",
                    Candidate.Origin.DIGITS, Candidate.Tier.BUILTIN)), "");
            ok("toString 带 tier", new Candidate("x", Candidate.Origin.USER_SEED,
                    Candidate.Tier.VALUE).toString().contains("VALUE"), "");
        }

        System.out.println("== 9. 事实占比可算（UI 用）==");
        {
            TargetDictBuilder.Result r = TargetDictBuilder.build(
                    net("TP-LINK_8F2C", "AA:BB:CC:8F:2C:11"), 5000, "TP-LINK",
                    fullSeeds(), cn);
            int fact = 0, spec = 0;
            for (Candidate c : r.candidates) {
                if (c.isUserFact()) fact++;
                if (c.isSpeculative()) spec++;
            }
            ok("事实条数 > 0", fact > 0, "" + fact);
            ok("推测条数 > 0", spec > 0, "" + spec);
            ok("事实 + 推测 <= 总数", fact + spec <= r.candidates.size(),
                    fact + "+" + spec + " vs " + r.candidates.size());
            // 事实只占少数 —— 这正是需要如实展示的原因
            ok("事实占比 < 50%（所以 UI 不能只报总数）",
                    fact * 2 < r.candidates.size(), fact + "/" + r.candidates.size());
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖: Candidate.Tier / isUserFact / isSpeculative");
        System.out.println("         TargetDictBuilder 三层标注 / VALUE 不截断");
        System.out.println("         SeedDeriver 轮转 / shortFragments / weakFragments");
        System.out.println("         SmartSorter 弱片段降权");
        if (fail > 0) System.exit(1);
    }
}
