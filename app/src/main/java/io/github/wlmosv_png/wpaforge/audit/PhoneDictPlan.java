package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.util.ArrayList;
import java.util.List;

/**
 * 手机号字典的**分层计划**（唯一决策点）。
 *
 * <h2>为什么需要它</h2>
 * 手机号字典原本只有一个对话框：填号段、填年龄、勾「只跑高频尾号」。问题不在输入方式，
 * 在于**用户根本不知道自己承诺了什么**：
 * <ul>
 *   <li>「本地 1 个号段 + 后 4 位全排列」= 1 万条 = 按 6 秒/条要跑 <b>16.7 小时</b>；</li>
 *   <li>「全国 54 个号段 × 后 8 位」= 54 亿条 = <b>1000 多年</b>（在线不可能）；</li>
 *   <li>而「全国 54 个号段 × 高频尾号」只有约 1800 条 = <b>3 小时</b>，是可以跑的。</li>
 * </ul>
 * 也就是说：**决定能不能跑的是"尾号怎么采样"，不是"号段取多少"**。
 * 旧界面把这两件事混在一个复选框里，于是用户要么跑不完、要么以为跑不完。
 *
 * <h2>本类做的三件事</h2>
 * <ol>
 *   <li><b>分层</b>：把空间按「段范围 × 尾号族」切成 {@link Tier}，每层自带宽尾号采样精度；</li>
 *   <li><b>预算反选</b>：用户只说「我最多等多久」，本类给出该预算下覆盖最大的组合；
 *       最小组合都超预算时<b>只给导出建议</b>，绝不返回一个跑不完的在线计划；</li>
 *   <li><b>单一计算口径</b>：条数只由 {@link #entriesOf} 算、时间只由
 *       {@link DictSources#estimateSeconds} 算。界面显示与真正生成必须同源，
 *       否则会出现「预览 1 万、建出来 1 亿」。</li>
 * </ol>
 *
 * <h2>纯逻辑</h2>
 * 不依赖 Android，可离线逐条钉死（{@code PhoneDictPlanTest}）。
 */
public final class PhoneDictPlan {

    /** 段范围（前 7 位 or 前 3 位）。 */
    public enum Scope {
        /** 单个/少数本地 7 位号段 —— 采样密度最高，但只覆盖本地。 */
        LOCAL,
        /** 按运营商挑的全国 3 位号段 —— 覆盖全国同网用户。 */
        NATIONAL_OP,
        /** 按启用年代挑的全国 3 位号段 —— 对应「某年龄段的人当年办的卡」。 */
        NATIONAL_ERA,
        /** 全部 54 个 3 位号段（即「全国」）。 */
        NATIONAL_ALL
    }

    /**
     * 尾号采样族。**顺序即精度递增**，条目数递增。
     *
     * <p>为什么要分三级而不是一个「高频尾号」：<br>
     * T1 只有 34 条，配上 54 个全国号段才 1836 条 ≈ 3 小时，<b>这是手机上真正跑得完的
     * 最大覆盖面</b>；T2/T3 加的是「个人化尾号」（出生年、月日），命中率次之，
     * 只有在预算还够时才加。
     */
    public enum TailTier {
        /** 全同 / 顺子 / ABAB —— 选号偏好，最像"人会设的密码尾号"。 */
        T1("结构尾号", "structural tails"),
        /** 再补出生年（nowYear-60 … nowYear-8）。 */
        T2("结构 + 出生年", "structural + birth years"),
        /** 再补月日 / 谐音（0101 / 0214 / 0520 / 1314 …）。 */
        T3("结构 + 出生年 + 月日", "structural + birth years + dates"),
        /** 8 位结构尾号 —— **专门配 3 位全国段**（3+8=11 位才合法）。 */
        T1L8("结构尾号(8 位)", "structural 8-digit tails"),
        /** 不采样：后 4 位全排列 0000–9999（仅对 7 位段有意义）。 */
        FULL4("后 4 位全排列", "all 4-digit tails"),
        /** 不采样：后 8 位全排列（仅 3 位段，54 亿级，只能导出）。 */
        FULL8("后 8 位全排列", "all 8-digit tails");

        public final String zh;
        public final String en;

        TailTier(String zh, String en) {
            this.zh = zh;
            this.en = en;
        }

        public String label(boolean z) {
            return z ? zh : en;
        }

        /** 是否属于「采样」（相对全排列）。 */
        public boolean sampled() {
            return this == T1 || this == T2 || this == T3 || this == T1L8;
        }

        /** 这一族的尾号位数。4 位族配 7 位段，8 位族配 3 位段。 */
        public int tailLen() {
            return this == T1L8 || this == FULL8 ? 8 : 4;
        }

        /** 对应的尾号清单；全排列族返回 null。 */
        public List<String> tails(int nowYear) {
            switch (this) {
                case T1: return PhoneSegs.tailTier1();
                case T2: return PhoneSegs.tailTier2(nowYear);
                case T3: return PhoneSegs.tailTier3(nowYear);
                case T1L8: return PhoneSegs.tailTier1Len8();
                default: return null;
            }
        }
    }

    /** 计划里的一步。 */
    public static final class Step {
        public final Scope scope;
        public final TailTier tier;
        /** 参与的前缀：7 位号段（LOCAL）或 3 位号段（NATIONAL_*）。 */
        public final List<String> prefixes;
        public final long entries;
        public final long seconds;
        public final String whyZh;
        public final String whyEn;

        Step(Scope scope, TailTier tier, List<String> prefixes,
             long entries, long seconds, String whyZh, String whyEn) {
            this.scope = scope;
            this.tier = tier;
            this.prefixes = prefixes;
            this.entries = entries;
            this.seconds = seconds;
            this.whyZh = whyZh;
            this.whyEn = whyEn;
        }

        public String why(boolean z) {
            return z ? whyZh : whyEn;
        }

        /** 这一档能不能在线跑完。 */
        public boolean online() {
            return DictSources.onlineFeasible(entries);
        }

        /** 「54 段 × 结构尾号」这样的一行摘要。 */
        public String summary(boolean z) {
            String head = prefixes.size() + (z ? " 段 × " : " segs x ")
                    + tier.label(z);
            if (tier.sampled()) {
                int n = tier.tails(2026).size();
                head += "(" + n + (z ? " 种)" : ")");
            }
            if (!DictSources.onlineFeasible(entries)) {
                head += z ? "  · 只能导出" : "  · export only";
            }
            return head;
        }
    }

    /** 决策结果。 */
    public static final class Plan {
        /** 在线可执行的步骤（按优先级，已按预算裁剪）。 */
        public final List<Step> steps = new ArrayList<>();
        /**
         * 备选档：预算内但没被选中的、或略超预算的更深档位。
         *
         * <p>为什么要有它：本类的默认策略是「号段覆盖优先于尾号精度」，
         * 所以「一整天」预算下会给「3 段 × T3（3 小时）」而不是
         * 「1 段 × 全尾号（16.7 小时）」。这不一定符合每个人 ——
         * 有人就想把某一个段打穿。与其替他决定，不如把备选摆出来让他自己点。
         */
        public final List<Step> alternatives = new ArrayList<>();
        /** 只适合导出的选项（永远附带，供用户选离线路线）。 */
        public final List<Step> exportOnly = new ArrayList<>();
        public long totalEntries;
        public long totalSeconds;
        public String headlineZh = "";
        public String headlineEn = "";

        public String headline(boolean z) {
            return z ? headlineZh : headlineEn;
        }

        /** 有没有能在线跑的步骤。 */
        public boolean hasOnline() {
            return !steps.isEmpty() && totalEntries > 0;
        }
    }

    /** 预算档位（秒）。界面直接摆这几颗胶囊，不让用户填数字。 */
    public static final long BUDGET_15M = 15L * 60;
    public static final long BUDGET_1H = 1L * 3600;
    public static final long BUDGET_4H = 4L * 3600;
    public static final long BUDGET_8H = 8L * 3600;
    public static final long BUDGET_24H = 24L * 3600;

    /** 界面用的预算档位（秒 → 标签由界面给，这里只给值）。 */
    public static long[] budgets() {
        return new long[]{BUDGET_15M, BUDGET_1H, BUDGET_4H, BUDGET_8H, BUDGET_24H};
    }

    private PhoneDictPlan() {}

    /**
     * 条数 —— **全 App 唯一的手机号字典条数口径**。
     *
     * <p>界面上的「约 N 条」与真正写盘/展开的条数必须由这里给出。
     * 7 位前缀配采样族 = 段数 × 尾号数；配 FULL4 = 段数 × 10000；
     * 3 位前缀配 FULL8 = 段数 × 10^8。
     *
     * <p>3 位前缀配<b>采样族</b>也合法：这正是「全国号段 × 结构尾号」那条
     * 真正能在手机上跑完的路线。
     */
    public static long entriesOf(List<String> prefixes, TailTier tier, int nowYear) {
        if (prefixes == null || prefixes.isEmpty() || tier == null) return 0;
        int len7 = 0, len3 = 0;
        for (String p : prefixes) {
            if (p == null) continue;
            String t = p.trim();
            if (t.length() == 7) len7++;
            else if (t.length() == 3) len3++;
        }
        /* 尾号位数必须让总长落在 8–63（WPA 合法口令）。
         *   7 位段 + 4 位尾号 = 11 位 ✅
         *   3 位段 + 8 位尾号 = 11 位 ✅
         *   3 位段 + 4 位尾号 = 7 位 ❌ —— 若不拦，界面会显示"1836 条"，
         *   而真正展开时全被 expandTails 的 8 位下限过滤掉 → 生成 0 条。
         *   这正是本类要防的"假条数"，所以这里必须返回 0。 */
        final boolean ok7 = len7 > 0 && tier.tailLen() == 4;
        final boolean ok3 = len3 > 0 && tier.tailLen() == 8;

        if (tier.sampled()) {
            int tails = tier.tails(nowYear == 0 ? 2026 : nowYear).size();
            long n = 0;
            if (ok7) n += (long) len7 * tails;
            if (ok3) n += (long) len3 * tails;
            return n;
        }
        if (tier == TailTier.FULL4) {
            return ok7 ? (long) len7 * PhoneSegs.TAILS_PER_SEG : 0;
        }
        return ok3 ? (long) len3 * PhoneSegs.PREFIX3_SPACE : 0;
    }

    /** 秒数（与 {@link #entriesOf} 同一口径）。 */
    public static long secondsOf(List<String> prefixes, TailTier tier, int nowYear) {
        return DictSources.estimateSeconds(entriesOf(prefixes, tier, nowYear));
    }

    /**
     * 生成计划。
     *
     * @param localSeg7   本地 7 位号段（可能为空）
     * @param nationalP3  用户筛出来的全国 3 位号段（可能为空）
     * @param budgetSec   用户愿意等的秒数
     * @param nowYear     当前年份（用于出生年尾号）
     */
    public static Plan decide(List<String> localSeg7, List<String> nationalP3,
                              long budgetSec, int nowYear) {
        Plan p = new Plan();
        final int yr = nowYear <= 1990 ? 2026 : nowYear;
        final long budget = budgetSec <= 0 ? BUDGET_15M : budgetSec;

        List<String> local = clean(localSeg7, 7);
        List<String> nat = clean(nationalP3, 3);

        if (local.isEmpty() && nat.isEmpty()) {
            p.headlineZh = "还没有号段 —— 填一个本地号段、或筛选全国号段，最少要有一边。";
            p.headlineEn = "No segments yet - add a local one, or filter national ones.";
            return p;
        }

        /* ── 候选步骤，按「每个候选的平均命中概率」从高到低排 ──
         *
         * 排序依据（不是拍脑袋）：
         *   ① 本地段永远优先于全国段 —— 屋主住这里，他的号大概率是本地在用段；
         *   ② 同一范围内，尾号精度 T1 → T2 → T3 → 全排列；
         *   ③ 段数越少越先跑（先把最强的几个段打透，再铺开）。
         *
         * 注意 FULL4/FULL8 也进候选，但几乎必然超预算 —— 超预算的会被挪到
         * exportOnly，而不是悄悄丢掉（用户可能就是想导出）。
         */
        /* ── 候选方案：按「预算内覆盖最大」贪心 ──
         *
         * <b>为什么不能把 T1/T2/T3 累加</b>：T1 ⊂ T2 ⊂ T3 是<b>包含关系</b>
         * （T3 就是旧的 tailPatterns 全量）。累加等于把同一批候选重复跑一遍，
         * 白白多花时间；FULL4 更是包含全部 4 位尾号。
         * 所以同一号段集合上只取<b>一个</b>尾号族 —— 取预算内最大的那个。
         *
         * 两条路线（本地 / 全国）号段不同、互不包含，可以叠加。
         */
        List<Step> localCands = new ArrayList<>();
        if (!local.isEmpty()) {
            int[] segSteps = {local.size(), Math.min(10, local.size()),
                    Math.min(5, local.size()), Math.min(3, local.size()), 1};
            // 尾号族从"最能覆盖"到"最便宜"：FULL4 → T3 → T2 → T1
            TailTier[] tiers = {TailTier.FULL4, TailTier.T3, TailTier.T2, TailTier.T1};
            for (TailTier t : tiers) {
                for (int n : segSteps) {
                    List<String> seg = head(local, n);
                    Step st = step(Scope.LOCAL, t, seg, yr,
                            "本地 " + seg.size() + " 段 × " + t.label(true)
                                    + " —— 屋主住这里，本地段最可能",
                            "local " + seg.size() + " segments x " + t.label(false)
                                    + " - the owner lives here, local segments are likeliest");
                    localCands.add(st);
                }
            }
        }

        /* 全国路线只能用 8 位尾号（3+4=7 位不是合法 WPA 口令）。
         *
         * 真实定位必须说清：手机后 8 位由运营商连号分配，用户选不到，
         * 所以命中率**远低于**本地 7 位段 + 后 4 位。它的价值只有一个 ——
         * 不知道目标归属地时，用几小时广撒网覆盖全国所有号段的靓号。
         * 界面文案照这个写，不许吹成"全国精准"。 */
        final List<String> natUse = nat.isEmpty()
                ? PhoneSegs.prefixesOf(PhoneSegs.all()) : nat;
        final Scope natScope = nat.isEmpty() ? Scope.NATIONAL_ALL : Scope.NATIONAL_OP;
        /* 全国路线同样要能"逐级减段" —— 否则预算小时就只剩「跑不完」一个结论。
         * 实测：54 段 × 36 种 = 1944 条 ≈ 3.2 小时，15 分钟预算下必须能降到
         * 「2 段 × 36 = 72 条 ≈ 7 分钟」才有意义。 */
        List<Step> natStepsCand = new ArrayList<>();
        int[] natSteps = {natUse.size(), Math.min(20, natUse.size()),
                Math.min(10, natUse.size()), Math.min(5, natUse.size()),
                Math.min(3, natUse.size()), 1};
        java.util.LinkedHashSet<Integer> seenN = new java.util.LinkedHashSet<>();
        for (int n : natSteps) {
            if (n <= 0 || !seenN.add(n)) continue;
            List<String> use = head(natUse, n);
            natStepsCand.add(step(natScope, TailTier.T1L8, use, yr,
                    "全国 " + use.size() + " 段 × 8 位结构尾号 —— 不知道归属地时的广撒网"
                            + "（后 8 位是运营商连号分配，命中率低于本地段，别当主力）",
                    "national " + use.size() + " segments x 8-digit structural tails - "
                            + "a wide net when the region is unknown (carriers assign the "
                            + "last 8 digits, so the hit rate is lower than local segments)"));
        }
        natStepsCand.add(step(natScope, TailTier.FULL8, natUse, yr,
                "全国 " + natUse.size() + " 段 × 后 8 位全排列 —— 只能导出给 PC 显卡",
                "national " + natUse.size() + " segments, all 8 digits - export for a PC GPU"));

        /* 选：每个路线挑「预算内条数最大」的一档；两条路线都放得下时叠加。 */
        Step bestLocal = pickLargest(localCands, budget);
        Step bestNat = pickLargest(natStepsCand, budget);

        long accEntries = 0, accSeconds = 0;
        if (bestLocal != null) {
            p.steps.add(bestLocal);
            accEntries += bestLocal.entries;
            accSeconds += bestLocal.seconds;
        }
        if (bestNat != null) {
            if (bestLocal == null || accSeconds + bestNat.seconds <= budget) {
                p.steps.add(bestNat);
                accEntries += bestNat.entries;
                accSeconds += bestNat.seconds;
            } else {
                /* 「预算内放不下」和「根本跑不完」是两件事 ——
                 * 10 分钟的档塞进 15 分钟预算的剩余 8 分钟里放不下，
                 * 但它本身完全能在线跑（延长预算即可）。这类只能进备选，
                 * 不能标成"只能导出"，否则用户会以为非得用 PC 显卡。 */
                if (bestNat.online()) p.alternatives.add(bestNat);
                else p.exportOnly.add(bestNat);
            }
        }

        /* 备选：预算内没被选中的（更深或更浅的档），按条数降序只留几档。
         * 超过一天的才进 exportOnly —— 那已经不是"愿不愿意等"的问题。 */
        for (Step c : localCands) {
            if (c == bestLocal || c.entries <= 0) continue;
            if (c.online()) p.alternatives.add(c); else p.exportOnly.add(c);
        }
        for (Step c : natStepsCand) {
            if (c == bestNat || c == bestLocal || c.entries <= 0) continue;
            if (c.online()) p.alternatives.add(c); else p.exportOnly.add(c);
        }
        sortSteps(p.alternatives);
        if (p.alternatives.size() > 3) {
            p.alternatives.subList(3, p.alternatives.size()).clear();
        }
        // 去重（同 tier + 同段数只留一份）
        dedupe(p.exportOnly);

        p.totalEntries = accEntries;
        p.totalSeconds = accSeconds;

        if (p.steps.isEmpty()) {
            p.headlineZh = "当前号段下没有能在预算内跑完的组合 —— "
                    + "缩小号段范围或延长时间；也可以直接导出给 PC 跑全量。";
            p.headlineEn = "Nothing fits the budget for these segments - narrow the "
                    + "segments, allow more time, or export the full space for a PC.";
        } else {
            p.headlineZh = "共 " + p.steps.size() + " 步 · "
                    + DictRule.formatCount(p.totalEntries) + " 条 · "
                    + RateModel.textOfSeconds(p.totalSeconds)
                    + (DictSources.onlineFeasible(p.totalEntries)
                    ? " · 可以在线跑完"
                    : " · 超过一天，建议过夜或缩小范围");
            p.headlineEn = p.steps.size() + " step(s) · "
                    + DictRule.formatCount(p.totalEntries) + " entries · "
                    + RateModel.textOfSeconds(p.totalSeconds);
        }
        return p;
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 在候选里挑「预算内最该跑」的那一档。
     *
     * <p><b>排序原则：先比号段覆盖，再比尾号精度。</b>
     * 不是简单比条数 —— 实测算过：15 分钟预算下，
     * 「1 段 × T3」有 104 条、「2 段 × T1」只有 70 条，按条数会选前者；
     * 但**号段猜错就全错**，而尾号形态只是"概率高低"。
     * 所以宁可少试几个尾号，也要多覆盖一个号段。
     *
     * <p>没有能塞下的就返回 null —— <b>绝不返回一个超预算的步骤</b>。
     * 这正是旧实现的问题：它会把 16 小时的步骤塞进「15 分钟预算」。
     */
    private static Step pickLargest(List<Step> cands, long budget) {
        Step best = null;
        for (Step s : cands) {
            if (s.entries <= 0) continue;
            if (s.seconds > budget) continue;
            if (best == null) { best = s; continue; }
            // ① 段数多的优先
            if (s.prefixes.size() != best.prefixes.size()) {
                if (s.prefixes.size() > best.prefixes.size()) best = s;
                continue;
            }
            // ② 段数相同 → 条数多的优先（尾号族更全）
            if (s.entries > best.entries) best = s;
        }
        return best;
    }

    /** 按条数降序。 */
    private static void sortSteps(List<Step> xs) {
        java.util.Collections.sort(xs, new java.util.Comparator<Step>() {
            @Override
            public int compare(Step a, Step b) {
                return Long.compare(b.entries, a.entries);
            }
        });
    }

    /** 导出列表去重（同一 tier + 同前缀数只留一条，按条数降序）。 */
    private static void dedupe(List<Step> xs) {
        List<Step> keep = new ArrayList<>();
        for (Step s : xs) {
            boolean dup = false;
            for (Step k : keep) {
                if (k.tier == s.tier && k.prefixes.size() == s.prefixes.size()) {
                    dup = true;
                    break;
                }
            }
            if (!dup) keep.add(s);
        }
        xs.clear();
        xs.addAll(keep);
        java.util.Collections.sort(xs, new java.util.Comparator<Step>() {
            @Override
            public int compare(Step a, Step b) {
                return Long.compare(b.entries, a.entries);
            }
        });
    }

    private static Step step(Scope scope, TailTier tier, List<String> prefixes,
                             int nowYear, String whyZh, String whyEn) {
        long e = entriesOf(prefixes, tier, nowYear);
        long s = DictSources.estimateSeconds(e);
        return new Step(scope, tier, prefixes, e, s, whyZh, whyEn);
    }

    /** 取前 n 个（保持调用方给的优先级顺序）。 */
    private static List<String> head(List<String> xs, int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < xs.size() && i < n; i++) out.add(xs.get(i));
        return out;
    }

    /** 只留长度匹配、纯数字的前缀，去重保序。 */
    static List<String> clean(List<String> xs, int len) {
        List<String> out = new ArrayList<>();
        if (xs == null) return out;
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (String x : xs) {
            if (x == null) continue;
            String t = x.trim();
            if (t.length() != len || !allDigits(t)) continue;
            if (seen.add(t)) out.add(t);
        }
        return out;
    }

    private static boolean allDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /**
     * 把计划里的一步落成{@link DictRule}（或采样明文清单）。
     *
     * <p>生成侧只允许走这里，保证「预览的条数 == 建出来的条数」。
     */
    public static DictRule ruleOf(Step s) {
        if (s == null || s.prefixes.isEmpty()) return null;
        if (s.tier.sampled()) return null;   // 采样族走明文展开
        String prefix = join(s.prefixes);
        DictRule r = new DictRule();
        r.prefix = prefix;
        r.suffix = "";
        if (s.tier == TailTier.FULL4) {
            r.start = "0000";
            r.end = "9999";
        } else {
            r.start = "00000000";
            r.end = "99999999";
        }
        r.step = 1;
        return r;
    }

    /** 采样族的明文候选（最多 limit 条）。 */
    public static List<String> expandOf(Step s, int nowYear, int limit) {
        if (s == null || s.prefixes.isEmpty() || !s.tier.sampled()) return new ArrayList<>();
        int yr = nowYear <= 1990 ? 2026 : nowYear;
        return PhoneSegs.expandTails(s.prefixes, s.tier.tails(yr), limit);
    }

    private static String join(List<String> xs) {
        StringBuilder sb = new StringBuilder();
        for (String x : xs) {
            if (sb.length() > 0) sb.append(',');
            sb.append(x);
        }
        return sb.toString();
    }

    /** 预算 → 「15 分钟 / 1 小时 / 今晚 / 一天」。 */
    public static String budgetLabel(long sec, boolean z) {
        if (sec <= BUDGET_15M) return z ? "15 分钟" : "15 min";
        if (sec <= BUDGET_1H) return z ? "1 小时" : "1 hour";
        if (sec <= BUDGET_4H) return z ? "4 小时" : "4 hours";
        if (sec <= BUDGET_8H) return z ? "过夜（8 小时）" : "overnight (8h)";
        return z ? "一整天" : "a full day";
    }

    /** 档位说明（界面第二行小字，讲清这一档在做什么）。 */
    public static String tierNote(TailTier t, boolean z) {
        switch (t) {
            case T1:
                return z ? "尾号只取全同 / 顺子 / ABAB 这类最像人设的形态"
                        : "only repeated / runs / ABAB tails";
            case T2:
                return z ? "在上面的基础上加出生年"
                        : "plus birth years";
            case T3:
                return z ? "再加月日与谐音（0101 / 0520 / 1314）"
                        : "plus dates and homophones";
            case T1L8:
                return z ? "8 位全同 / 顺子 / 重复型 —— 广撒网，命中率低于本地段"
                        : "repeated / run 8-digit tails - wide net, lower hit rate";
            case FULL4:
                return z ? "后 4 位 0000–9999 全跑，最彻底但也最慢"
                        : "every last 4 digits, most thorough and slowest";
            default:
                return z ? "后 8 位全跑，手机上不可能，只能导出"
                        : "every last 8 digits - export only";
        }
    }
}
