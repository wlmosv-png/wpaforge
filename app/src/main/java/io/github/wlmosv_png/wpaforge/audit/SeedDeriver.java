package io.github.wlmosv_png.wpaforge.audit;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 画像派生器（v2，2026-10-26 推倒重写）。
 *
 * ── 为什么重写 ────────────────────────────────────────────────
 * v1 把"线索"当成另一个 SSID 做字符串变形，结果对手机号 19395408514
 * 吐出 00408514 / 40851411 / 40851488 / 9540851495408514 这类
 * **没有任何人会设**的串，还把候选从 800 撑到 1495（按 3.6 秒/条 = 1 小时）。
 *
 * 参考了主流项目之后改成"画像"：
 *   · CUPP(6.6k★)      —— 只问人的信息（名/昵称/生日/伴侣/孩子/宠物/公司），
 *                          且有长度闸门 wcfrom=5 wcto=12
 *   · elpscrk(964★)    —— 每个维度只出 2~4 种形态，靠"维度互拼"扩展；
 *                          手机号只有 全号 / 前四 / 后四 三种
 *   · hashcat 年度规则  —— 变形只有"追加 1 / 12 / 123 / 年份 / 符号"这几种原子操作
 *   · pcfg_cracker     —— 输出必须按概率排序，评价指标是"平均第几次命中"
 *
 * ── 三层，按证据密度排序 ─────────────────────────────────────
 *   VALUE  原值：几乎就是答案本身，一个字段只给 1~3 条
 *   COMBO  互拼：拼音+生日 / 拼音+门牌 / 拼音+手机后四位…
 *   MANGLE 追加：只在原值后面加 1 / 12 / 123 / 年份 / 520 / ！…
 *
 * 本类**不负责**长度闸门与去重 —— 那些在 TargetDictBuilder.add() 里统一做，
 * 避免两处规则漂移。
 */
public final class SeedDeriver {

    /** 三层标签，供排序与界面说明用 */
    public enum Tier {
        VALUE,   // 原值
        COMBO,   // 互拼
        MANGLE   // 追加
    }

    public static final class Item {
        public final String value;
        public final Tier tier;
        /** 来源说明（拼音/手机号/生日…），只用于解释，不参与判定 */
        public final String from;

        Item(String v, Tier t, String from) {
            this.value = v;
            this.tier = t;
            this.from = from;
        }
    }

    /** 组合层上限：两条信息互拼，维度一多就会爆，必须封顶 */
    public static final int MAX_COMBO = 24;
    /** 追加层上限：只对最高价值的几个原值做追加 */
    public static final int MAX_MANGLE = 20;
    /** 参与追加的原值个数 */
    private static final int MANGLE_BASES = 3;

    /** 旧口令"换年份"用的年份（往前也要给 —— 很多人是隔几年改一次） */
    private static final String[] MANGLE_YEARS = {
            "2026", "2025", "2024", "2023", "2022", "2021", "2020",
    };
    /** 旧口令"换尾数"用的高频数字 */
    private static final String[] MANGLE_TAILS = {
            "0", "00", "1", "12", "123", "1234", "520", "1314", "888", "666", "123456",
    };

    /** 追加用的数字/符号（顺序即优先级，抄 hashcat top10_2025.rule 的高频段） */
    private static final String[] APPEND = {
            "1", "123", "1234", "520", "1314", "888", "666", "8", "88", "!",
    };

    private SeedDeriver() {}

    // ---------------------------------------------------------------- 主入口

    /** 生成全部画像候选，顺序 = 优先级（VALUE → COMBO → MANGLE） */
    public static List<Item> profile(SeedModel s) {
        List<Item> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;

        List<String> phones = new ArrayList<>();
        for (String p : s.phones) {
            String d = SeedModel.digits(p);
            if (d.length() == 11 && d.charAt(0) == '1') phones.add(d);
        }
        List<String> names = new ArrayList<>();
        for (String n : s.names) {
            String v = norm(n);
            if (!v.isEmpty() && !names.contains(v)) names.add(v);
        }
        String[] bd = SeedModel.birthdayForms(SeedModel.t(s.birthday));
        String full8 = bd[0], yy6 = bd[1], mmdd = bd[2];
        String year = full8.length() == 8 ? full8.substring(0, 4) : "";
        String land = SeedModel.digits(s.landline);
        String house = SeedModel.digits(s.houseNo);
        String old = SeedModel.t(s.oldPassword);

        List<String> values = new ArrayList<>();
        List<Item> combos = new ArrayList<>();
        List<Item> mangles = new ArrayList<>();

        // ---- VALUE：旧口令排最前（人改密码基本是在旧密码上微调）----
        if (!old.isEmpty()) values.add(old);

        // ---- VALUE：手机号 ----
        // 只给三种形态：全号 / 后 8 位 / "1"+后 8 位。
        // 后四位、前四位只有 4 个字符，WPA 口令最短 8 位 —— 单独用不可能成立，
        // 所以它们只在组合层当零件（name+后四位），不占原值额度。
        /* 依据：本机 107 次真实命中里 9 位有 20 条 ——
         * **证据等级：UNKNOWN** —— 这条依据已被审计判为误读
         * （见 {@link DesignEvidence}）：
         * 「9 位口令有 20 条」是**长度分布**，不能推出「9 位口令来自手机号派生」。
         *
         * 本轮未删这两种形态（保守：删掉会减少用户可能需要的候选），
         * 但请勿再把它当作支持证据引用。若将来要收紧，应先把
         * 「手机号变形」与「9 位纯数字口令」分开统计。 */
        for (String p : phones) {
            values.add(p);
            values.add(p.substring(3));
            values.add("1" + p.substring(3));
        }

        // ---- VALUE：生日 ----
        // 8 位整串是唯一能单独成立（>=8 位）的形态；6 位/月日留给组合层。
        if (full8.length() == 8) values.add(full8);

        // ---- VALUE：姓名拼音 ----
        // 只有长度 >= 8 的拼音才能单独当口令（zhangwei=8 ✓，wangwei=7 ✗）。
        // 短的（含首字母）一律只进组合层 —— 这是"不给没人会设的形态"的关键。
        for (String n : names) {
            if (n.length() >= 8) {
                values.add(n);
                values.add(cap(n));
            }
        }

        // ---- VALUE：宽带账号 / 固话 ----
        if (land.length() >= 8) {
            values.add(land);
            values.add(land.substring(land.length() - 8));
        }

        // ---- VALUE：自由词 ----
        for (String c : s.customs) {
            String v = SeedModel.t(c);
            if (v.length() >= 8) values.add(v);
        }

        java.util.LinkedHashSet<String> seen = new LinkedHashSet<>(values);
        for (String v : seen) out.add(new Item(v, Tier.VALUE, "原值"));

        /* ---- COMBO：维度互拼（这是主流工具真正的杀招）----
         *
         * <h4>2026-12-03：改为**按名字轮转**取（P1-6）</h4>
         * 旧实现是「外层 for names、内层把该名字的组合全部 push 完」，
         * 一旦 {@link #MAX_COMBO} 被前面几个名字吃满，后面的名字<b>一条组合都没有</b>。
         * 实测（4 拼音 + 1 手机 + 生日 + 门牌）：各名字出现在 COMBO 里的条数
         * = [6, 6, 3, 0] —— 第 4 个名字完全白填，而界面上看不出来。
         *
         * 现在按「每个名字轮流贡献 1 条」的方式展开：
         * 先给每个名字分配它的候选序列，然后第 1 轮各取 1 条、第 2 轮各取 1 条…
         * 直到 MAX_COMBO。这样 4 个名字都能进，只是每个名字的组合深度浅一点。
         *
         * 取舍说明：轮转**不是**为了"更公平好看"，而是因为
         * 「用户填了 4 个家人名字，其中 1 个被静默丢弃」是不可接受的 ——
         * 那是用户提供的事实被系统吃掉。深度换广度在这里是对的。 */
        java.util.LinkedHashSet<String> cseen = new LinkedHashSet<>();
        // 每个名字各自一份候选序列（保持名字内的优先级顺序）
        /* 每个名字的候选序列，按**维度分层**（2026-12-05）。
         *
         * <h4>为什么必须分层</h4>
         * 旧实现把所有维度平铺进一个序列，且手机维度排在最前（每手机 3 条）。
         * 于是手机一多，序列前段全被手机占满：
         *   1 个手机 → 序列 = [p1,p2,p3, mmdd1, mmdd2, house, year, ini…]
         *   4 个手机 → 序列 = [p1..p12, mmdd1, mmdd2, house, year, …]
         * 而轮转要走到第 13 轮才碰到生日，MAX_COMBO=24 / 4 名 = 6 轮就满了。
         *
         * 实测（Agent A 探针）：手机数 → 生日/门牌/年份组合是否出现
         *   0 个 → ✓✓✓    1 个 → ✓✓✗    2/3/4 个 → ✗✗✗
         * 也就是说**用户填得越全，丢得越多** —— 与「事实优先」的设计声明相反。
         *
         * <h4>修法：按维度轮转，不按条轮转</h4>
         * 每个名字的候选先按「维度」分组（手机 / 生日 / 门牌 / 年份 / 首字母），
         * 再在维度之间轮转取。这样无论填了几个手机，每个维度都有机会进。
         *
         * <p>这**不改任何形态规则**：候选串本身一模一样，只改「谁先被取」。
         * 维度内部的顺序也不变（手机按填写顺序、生日先原值后大写…）。 */
        List<List<List<String>>> perNameByDim = new ArrayList<>();
        for (String n : names) {
            String ini = initials(n);
            List<List<String>> dims = new ArrayList<>();

            // 维度 1：姓名 + 手机后四位（主流工具标准形态，最高价值）
            if (!phones.isEmpty()) {
                List<String> d = new ArrayList<>();
                java.util.LinkedHashSet<String> s1 = new java.util.LinkedHashSet<>();
                for (String p : phones) {
                    String t4 = p.substring(7);
                    push(s1, d, n + t4);
                    push(s1, d, cap(n) + t4);
                }
                if (!d.isEmpty()) dims.add(d);
            }
            // 维度 2：姓名 + 生日月日
            if (!mmdd.isEmpty()) {
                List<String> d = new ArrayList<>();
                java.util.LinkedHashSet<String> s2 = new java.util.LinkedHashSet<>();
                push(s2, d, n + mmdd);
                push(s2, d, cap(n) + mmdd);
                if (!d.isEmpty()) dims.add(d);
            }
            // 维度 3：姓名 + 门牌
            if (!house.isEmpty()) {
                List<String> d = new ArrayList<>();
                java.util.LinkedHashSet<String> s3 = new java.util.LinkedHashSet<>();
                push(s3, d, n + house);
                if (!d.isEmpty()) dims.add(d);
            }
            // 维度 4：姓名 + 出生年
            if (!year.isEmpty()) {
                List<String> d = new ArrayList<>();
                java.util.LinkedHashSet<String> s4 = new java.util.LinkedHashSet<>();
                push(s4, d, n + year);
                if (!d.isEmpty()) dims.add(d);
            }
            // 维度 5：首字母 + 月日/门牌/年
            if (!ini.isEmpty()) {
                List<String> d = new ArrayList<>();
                java.util.LinkedHashSet<String> s5 = new java.util.LinkedHashSet<>();
                if (!mmdd.isEmpty()) push(s5, d, ini + mmdd);
                if (!house.isEmpty()) push(s5, d, ini + house);
                if (!year.isEmpty()) push(s5, d, ini + year);
                if (!d.isEmpty()) dims.add(d);
            }
            // 维度 6：手机后八位 + 首字母（价值最低，放最后）
            if (!phones.isEmpty() && !ini.isEmpty()) {
                List<String> d = new ArrayList<>();
                java.util.LinkedHashSet<String> s6 = new java.util.LinkedHashSet<>();
                for (String p : phones) {
                    push(s6, d, p.substring(3) + ini);
                }
                if (!d.isEmpty()) dims.add(d);
            }
            if (!dims.isEmpty()) perNameByDim.add(dims);
        }

        /* 轮转展开：外层按「维度轮次」，内层遍历每个名字。
         *
         * 第 r 轮 = 每个名字的第 r 个维度各取 1 条。
         * 这样 4 个手机 + 4 个名字时，第 1 轮取「姓名+手机」，第 2 轮取
         * 「姓名+生日」，第 3 轮「姓名+门牌」，第 4 轮「姓名+年」……
         * 每个维度都能进，不会因为手机多就被挤掉。 */
        /* 三层轮转：维度轮次 → 名字 → 该维度内的第几条。
         *
         * <h4>为什么必须三层（2026-12-05 实测修正）</h4>
         * 两层轮转（维度 → 名字 → 该维度全取）在 4 手机 + 4 名字时仍然是
         * 「姓名+手机」吃掉全部 24 条：维度 1 每个名字有 8 条（4 手机 × 2 大小写），
         * 4 个名字 × 8 = 32 > 24，第 2 个维度永远轮不到。
         *
         * 实测（修正前）：4 手机 + 4 名字 → COMBO 全量是
         *   zhangwei8000 / Zhangwei8000 / zhangwei5678 / …（24 条全是姓名+手机）
         * 生日 / 门牌 / 年 一条都没有。
         *
         * 现在加第三层：同一维度内也轮转（每个名字每个维度每轮只取 1 条）。
         * 于是第 1 轮：每个名字的「姓名+第1个手机」= 4 条；
         *     第 2 轮：「姓名+第2个手机」= 4 条；… 第 5 轮才进维度 2。
         * 4 手机 × 2（大小写） = 8 轮后维度 1 取完，但 MAX_COMBO=24 在
         * 第 6 轮就满了 —— 所以仍然可能轮不到生日。
         *
         * <p>因此**每个维度的总配额也要封顶**：单维度最多取
         * {@code MAX_COMBO / 维度数} 条，保证每个维度都能进。
         * 这是配额分配，不是形态改动。 */
        /* 三层轮转：**轮次 → 名字 → 维度**，每格每轮只取 1 条。
         *
         * <h4>为什么是这三层的这个顺序（2026-12-05 实测三轮修正）</h4>
         * 目标是「每个名字的每个维度都能进」，因为用户填的每一项都是事实，
         * 丢任何一项都是「系统吃掉用户输入」。
         *
         * 前两版都失败：
         *   ① 维度 → 名字 → 该维度全取：4 手机时 dim0 每名字 8 条，
         *      4 名 × 8 = 32 > 24，后面维度永远轮不到。
         *   ② 加维度配额：zhangwei 吃满前两个维度，其他名字被挤。
         *
         * 现在是「第 r 轮：每个名字的每个维度各取第 r 条」：
         *   round 0 → zhangwei+手机8000 / zhangwei+生日0101 / zhangwei+门牌1801 …
         *             然后 lixiaobao 的同样 6 条，再 wangfang…
         * 4 名字 × 6 维度 = 24 条，正好填满 MAX_COMBO，一个不饿死。
         *
         * <p>这**不改任何形态规则**：候选串本身一模一样（`n+t4` 还是 `n+t4`），
         * 只改「谁先被取」。维度内部的顺序也不变。 */
        int round = 0;
        boolean any = true;
        while (any && combos.size() < MAX_COMBO) {
            any = false;
            for (List<List<String>> dims : perNameByDim) {
                if (combos.size() >= MAX_COMBO) break;
                for (List<String> d : dims) {
                    if (combos.size() >= MAX_COMBO) break;
                    if (round >= d.size()) continue;
                    String v = d.get(round);
                    if (cseen.contains(v)) continue;
                    any = true;
                    addCombo(combos, cseen, v, "拼音组合");
                }
            }
            round++;
        }

        /* 名字互拼与「门牌/宽带 + 月日」放在轮转之后 ——
         * 它们是跨维度的少数几条，不该跟单名字组合抢前面的额度。 */
        for (int i = 0; i < names.size(); i++) {
            for (int j = 0; j < names.size(); j++) {
                if (i == j) continue;
                addCombo(combos, cseen, names.get(i) + names.get(j), "两个名字互拼");
            }
        }
        if (!house.isEmpty() && !mmdd.isEmpty()) addCombo(combos, cseen, house + mmdd, "门牌+生日月日");
        if (!land.isEmpty() && !mmdd.isEmpty()) addCombo(combos, cseen, land + mmdd, "宽带账号+生日月日");
        if (combos.size() > MAX_COMBO) combos = combos.subList(0, MAX_COMBO);
        out.addAll(combos);

        /* ---- MANGLE ------------------------------------------------
         * **两种 base 的处理不一样**，这是社会工程学审查改出来的：
         *
         *  · 旧口令：人改密码是在旧密码上**微调**，不是把它当词根乱拼。
         *    zhangwei2023 → 换年份/换尾数（zhangwei2024、zhangwei2025、
         *    zhangwei520…），而不是 zhangwei20231234、zhangwei20231314
         *    那种"拼得越长越像密码"的堆砌（审查时被抓出来的）。
         *
         *  · 姓名 / 自由词：本来就是词根，追加后缀是对的
         *    （zhangwei → zhangwei520）。 */
        java.util.LinkedHashSet<String> mseen = new LinkedHashSet<>();
        if (!old.isEmpty()) {
            String stem = stripTrailingDigits(old);
            if (!stem.isEmpty() && stem.length() >= 4) {
                // 有尾数 → 换尾（长度不变，最符合"改了改"的真实形态）
                for (String y : MANGLE_YEARS) {
                    if (mangles.size() >= MAX_MANGLE) break;
                    addMangle(mangles, mseen, stem + y, "旧口令换年份");
                }
                for (String n : MANGLE_TAILS) {
                    if (mangles.size() >= MAX_MANGLE) break;
                    addMangle(mangles, mseen, stem + n, "旧口令换尾数");
                }
            } else {
                // 没有尾数可分（比如纯数字口令）→ 退回追加
                for (String ap : APPEND) {
                    if (mangles.size() >= MAX_MANGLE) break;
                    addMangle(mangles, mseen, old + ap, "旧口令追加");
                }
            }
        }
        /* 词根选取（2026-12-05，P1）。
         *
         * 旧实现：先把 names 填满 MANGLE_BASES=3 个槽，再轮到 customs。
         * 于是 names >= 3 个时，**自由词一条都进不来**（实测 4 名字 +
         * 1 自由词：MANGLE 全是 zhangwei/lina，woaini520 零条）。
         * 更糟的是 bases 里前两个名字各吃满 10 条 APPEND，
         * 第 3、4 个名字拿到 0 条 —— 用户填的 4 个家人名字只用了 2 个。
         *
         * 修法与 COMBO 层同一思路：**按词根轮转**，每个词根每轮取 1 条，
         * 直到 MAX_MANGLE。词根池 = names + customs（都算用户事实，
         * 不因为它是"自由词"就排后面）。
         *
         * 这**不改任何形态规则**：`b + ap` 还是 `b + ap`，只改"谁先被取"。 */
        List<String> bases = new ArrayList<>();
        for (String n : names) {
            if (!bases.contains(n)) bases.add(n);
        }
        for (String c : s.customs) {
            String v = SeedModel.t(c);
            if (!v.isEmpty() && !bases.contains(v)) bases.add(v);
        }
        if (!bases.isEmpty()) {
            int mround = 0;
            boolean progressed = true;
            while (progressed && mangles.size() < MAX_MANGLE) {
                progressed = false;
                for (String b : bases) {
                    if (mangles.size() >= MAX_MANGLE) break;
                    if (mround >= APPEND.length) continue;
                    progressed = true;
                    /* 词根已带数字尾巴时不追加数字（2026-12-05）。
                     *
                     * 自由词常常本身就带数字（woaini520、qwerty123）。
                     * 旧实现对它照样 `b + ap`，产出 woaini520520、
                     * woaini5201234、woaini5201314 —— 同一段数字叠两遍，
                     * 没人会这么设，纯占预算。
                     *
                     * 处理：如果 APPEND[mround] 是纯数字且词根已以数字结尾，
                     * 跳过该组合；标点/字母后缀（"!"、"a"）仍然追加，
                     * 因为 woaini520! 是真实存在的形态。
                     *
                     * 这**不删任何词根**，只是不再生成"数字叠数字"。 */
                    String ap = APPEND[mround];
                    if (isAllDigits(ap) && endsWithDigit(b)) continue;
                    addMangle(mangles, mseen, b + ap, "追加");
                }
                mround++;
            }
        }
        out.addAll(mangles);

        return out;
    }

    /** 只要原值层（界面预览、排序器加分用） */
    public static List<String> values(SeedModel s) {
        List<String> out = new ArrayList<>();
        for (Item it : profile(s)) {
            if (it.tier == Tier.VALUE) out.add(it.value);
        }
        return out;
    }

    /**
     * 短片段集合（长度 >= 4）：给排序器判断"候选里出现了画像的一部分"。
     * 例：手机后四位出现在 zhangwei8514 里 → 这条值得加分。
     */
    public static List<String> shortFragments(SeedModel s) {
        return fragments(s, false);
    }

    /**
     * **区分度低的片段**：命中了也不能说明什么，必须与强片段区别对待。
     *
     * <p>为什么单独给（2026-12-03，P1-8）：审计实测
     * {@code shortFragments} 里含手机号前四位 {@code 1380} —— 那是号段，
     * 几乎所有 138 号段用户的手机号都会产出它。而排序器命中任一片段就 +500，
     * 于是 {@code abc1380xyz}（纯噪声）得 605 分，比真实高频口令
     * {@code 12345678}（435 分）还高。
     *
     * <p>这里列出**所有应当降权或忽略**的片段：
     * <ul>
     *   <li>手机号前 4 位（号段，公共信息）</li>
     *   <li>手机号前 3 位（同上，更短）</li>
     *   <li>出生年前 2 位（{@code 19}，毫无区分度）</li>
     * </ul>
     * 排序器用 {@link #shortFragments} 时应当把这些排除或按很低权重处理。
     */
    public static List<String> weakFragments(SeedModel s) {
        return fragments(s, true);
    }

    private static List<String> fragments(SeedModel s, boolean weakOnly) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (s == null) return new ArrayList<>();
        for (String p : s.phones) {
            String d = SeedModel.digits(p);
            if (d.length() != 11) continue;
            if (weakOnly) {
                out.add(d.substring(0, 4));   // 号段前四位（公共）
                out.add(d.substring(0, 3));   // 号段前三位
            } else {
                out.add(d.substring(3));   // 后八位
                out.add(d.substring(7));   // 后四位
                // 前四位（号段）**不再进强片段** —— 它是公共信息，见 weakFragments
            }
        }
        String[] bd = SeedModel.birthdayForms(SeedModel.t(s.birthday));
        if (!bd[0].isEmpty()) {
            if (weakOnly) {
                out.add(bd[0].substring(0, 2));   // "19" / "20" —— 无区分度
            } else {
                out.add(bd[0]);
                out.add(bd[0].substring(0, 4));   // 出生年
                out.add(bd[2]);                   // 月日
            }
        }
        if (!weakOnly) {
            for (String n : s.names) {
                String v = norm(n);
                if (v.length() >= 4) out.add(v.substring(0, 4));
                String ini = initials(v);
                if (ini.length() >= 2) out.add(ini);
            }
            String h = SeedModel.digits(s.houseNo);
            if (h.length() >= 3) out.add(h);
            String l = SeedModel.digits(s.landline);
            if (l.length() >= 4) out.add(l.substring(Math.max(0, l.length() - 4)));
            for (String c : s.customs) {
                String v = SeedModel.t(c);
                if (v.length() >= 4) out.add(v);
            }
            if (!SeedModel.t(s.oldPassword).isEmpty()) out.add(SeedModel.t(s.oldPassword));
        }

        List<String> list = new ArrayList<>();
        for (String x : out) {
            String v = x.toLowerCase(Locale.ROOT);
            if (v.length() >= 2) list.add(v);
        }
        return list;
    }

    // ---------------------------------------------------------------- 工具

    /** 往「某个名字的候选序列」里加一条（同名字内去重，不跨名字）。 */
    private static void push(LinkedHashSet<String> local, List<String> mine, String v) {
        String s = SeedModel.t(v);
        if (s.isEmpty() || tooLongForCombining(s)) return;
        if (local.add(s)) mine.add(s);
    }

    private static void addCombo(List<Item> out, LinkedHashSet<String> seen, String v, String from) {
        if (out.size() >= MAX_COMBO) return;
        String s = SeedModel.t(v);
        if (s.isEmpty() || tooLongForCombining(s)) return;
        /* 下限闸门（2026-12-05，P1）。
         *
         * WPA passphrase 最短 8 位。旧实现只查上限，于是 COMBO 层会先造出
         * zw0101(6) / lina802(7) / la0101(6) / wf0101(6) / lq0101(6)
         * 这类物理上不可能的串，**占掉 MAX_COMBO 的轮转名额**，
         * 最后在 TargetDictBuilder.add() 才被长度闸门丢掉。
         *
         * 后果不是"多几条垃圾"这么轻：轮转按 round 取，被拒的串占了一轮，
         * 下一轮才轮到别的维度 —— 相当于用废串把真候选往后挤。
         * 实测 4 名字场景：COMBO available=24、rejected=5，全是太短的。
         *
         * 现在在源头就不生成。这**不删任何形态规则**，只是不产出
         * "长度上不可能成立"的串。 */
        if (!isPassphraseLength(s)) return;
        if (seen.add(s)) out.add(new Item(s, Tier.COMBO, from));
    }

    /**
     * 组合/追加之后的长度上限：**纯数字 13 位、混排 20 位**。
     *
     * <p>为什么区分：真实世界里
     * {@code zhangxiaoming520}（13+3=16 位，姓名+520）是常见形态，
     * 而 {@code 0512888899990101}（宽带账号 12 位 + 月日 = 16 位纯数字）
     * 没人会这么设 —— 这是"无脑延伸"，审查时被抓出来的。
     *
     * <p>纯数字的天花板按真实形态定：手机号 11、宽带账号 12~13。
     * 注意**只约束组合/追加层**；用户自己填的原值不受限（见 TargetDictBuilder 的闸门）。
     */
    /**
     * 长度是否落在 WPA passphrase 允许区间（8–63）。
     *
     * <p>字符集由 {@code TargetDictBuilder.add()} 统一把关（它要拦中文 /
     * 全角 / emoji），但**长度必须在源头就拦** —— 太短的串会占掉
     * COMBO/MANGLE 的轮转名额，等于用废串把真候选往后挤。
     */
    static boolean isPassphraseLength(String s) {
        /* 2026-12-05 全系统审计：改为统一闸门。
         *
         * 旧实现只判长度，靠注释说「字符集由 TargetDictBuilder.add() 把关」。
         * 但 VALUE 层与部分 MANGLE 层不经过 add()，直接把用户填的原始值
         * 塞进 profile() —— 用户填中文姓名时，非 ASCII 会一路走到候选列表。
         *
         * 现在源头就按 PassphraseGate 判（长度 + ASCII 0x20–0x7E），
         * 不依赖下游兜底。 */
        return PassphraseGate.accept(s);
    }

    static boolean tooLongForCombining(String s) {
        boolean digits = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') { digits = false; break; }
        }
        return digits ? s.length() > 13 : s.length() > 20;
    }

    private static void addMangle(List<Item> out, LinkedHashSet<String> seen, String v, String from) {
        if (out.size() >= MAX_MANGLE) return;
        String s = SeedModel.t(v);
        if (s.isEmpty() || tooLongForCombining(s)) return;
        // 与 addCombo 同一道下限闸门（见那里的说明）。MANGLE 层同样会产出
        // lina1(5) / lina123(7) / lina520(7) 这种不可能成立的串。
        if (!isPassphraseLength(s)) return;
        if (seen.add(s)) out.add(new Item(s, Tier.MANGLE, from));
    }

    /**
     * 去掉末尾的连续数字，留下"词根"。
     * 旧口令换尾时用它：{@code zhangwei2023 → zhangwei}。
     * 全是数字的输入会返回空串（调用方据此退回"追加"策略）。
     */
    /** 是否全为 ASCII 数字。 */
    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /** 末字符是否 ASCII 数字。 */
    private static boolean endsWithDigit(String s) {
        return s != null && !s.isEmpty()
                && s.charAt(s.length() - 1) >= '0' && s.charAt(s.length() - 1) <= '9';
    }

    static String stripTrailingDigits(String s) {
        if (s == null) return "";
        int i = s.length();
        while (i > 0 && s.charAt(i - 1) >= '0' && s.charAt(i - 1) <= '9') i--;
        return i == s.length() ? s : s.substring(0, i);
    }

    static String norm(String raw) {
        StringBuilder sb = new StringBuilder();
        for (char c : SeedModel.t(raw).toLowerCase(Locale.ROOT).toCharArray()) {
            if (c >= 'a' && c <= 'z') sb.append(c);
        }
        String s = sb.toString();
        return s.length() > 24 ? s.substring(0, 24) : s;
    }

    /**
     * 姓名首字母。用标准普通话音节表做贪心最长匹配切分，全部切成功才给首字母，
     * 切不动就返回空 —— 宁可少给一条候选，也不给一条错的。
     *
     * zhangwei -> zhang|wei -> zw
     */
    public static String initials(String pinyin) {
        if (pinyin == null || pinyin.length() < 2) return "";
        List<String> syl = new ArrayList<>();
        int i = 0;
        while (i < pinyin.length()) {
            String hit = null;
            int max = Math.min(6, pinyin.length() - i);
            for (int len = max; len >= 1; len--) {
                String cand = pinyin.substring(i, i + len);
                if (SYLLABLES.contains(cand)) { hit = cand; break; }
            }
            if (hit == null) return "";
            syl.add(hit);
            i += hit.length();
        }
        if (syl.size() < 2) return "";
        StringBuilder sb = new StringBuilder();
        for (String s : syl) sb.append(s.charAt(0));
        return sb.toString();
    }

    private static String cap(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** 标准普通话音节表，只为音节切分用 */
    private static final java.util.Set<String> SYLLABLES = new java.util.HashSet<>();
    static {
        String all = "a ai an ang ao "
                + "ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu "
                + "ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng chi "
                + "chong chou chu chua chuai chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo "
                + "da dai dan dang dao de dei den deng di dia dian diao die ding diu dong dou du "
                + "duan dui dun duo "
                + "e ei en eng er "
                + "fa fan fang fei fen feng fo fou fu "
                + "ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo "
                + "ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo "
                + "ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun "
                + "ka kai kan kang kao ke ken keng kong kou ku kua kuai kuan kuang kui kun kuo "
                + "la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu long lou "
                + "lu luan lun luo lv lve "
                + "ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu "
                + "na nai nan nang nao ne nei nen neng ni nian niang niao nie nin ning niu nong "
                + "nou nu nuan nuo nv nve "
                + "o ou "
                + "pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu "
                + "qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun "
                + "ran rang rao re ren reng ri rong rou ru rua ruan rui run ruo "
                + "sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng shi "
                + "shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo "
                + "ta tai tan tang tao te teng ti tian tiao tie ting tong tou tu tuan tui tun tuo "
                + "wa wai wan wang wei wen weng wo wu "
                + "xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun "
                + "ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun "
                + "za zai zan zang zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhen zheng zhi "
                + "zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi zong zou zu zuan zui zun zuo";
        for (String s : all.split(" ")) if (!s.isEmpty()) SYLLABLES.add(s);
    }
}
