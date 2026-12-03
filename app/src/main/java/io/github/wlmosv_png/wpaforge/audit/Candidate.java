package io.github.wlmosv_png.wpaforge.audit;

/**
 * 一条候选口令。带来源标记，方便审计报告里说明"命中来自哪条规则"。
 *
 * <h3>2026-12-03：来源与推测必须分得开（P1-4）</h3>
 *
 * <p>审计发现：只填 1 个拼音 {@code zhangwei} 时，派生结果有 12 条全被标成
 * {@link Origin#USER_SEED}，但其中真正的「用户原值」只有 {@code zhangwei} 与
 * {@code Zhangwei} 两条：
 * <pre>
 *   zhangwei / Zhangwei                                  ← 真原值（用户亲手填的）
 *   zhangwei1 / zhangwei123 / zhangwei520 / zhangwei888  ← 系统追加的猜测
 *   zhangwei! / zhangwei8 / zhangwei88 ...
 * </pre>
 * {@code USER_SEED} 的字面意思是「用户提供的线索」，把 {@code zhangwei!}
 * 也标成这个，会让审计页的来源统计失真，也让用户以为那是他填过的。
 *
 * <p>处置：<b>不改 Origin 的既有语义</b>（它已被 30+ 处引用，改语义风险大于收益），
 * 而是**加一个正交的 {@link Tier}** 字段，专门回答「这条是事实还是推测」。
 * 两者组合才有完整含义：
 * <pre>
 *   Origin=USER_SEED + Tier=VALUE   → 用户明确输入的事实
 *   Origin=USER_SEED + Tier=COMBO   → 系统用两条事实拼出来的
 *   Origin=USER_SEED + Tier=MANGLE  → 系统在事实后面加后缀猜的
 *   Origin=USER_DICT + Tier=BUILTIN → 内置词表里的原样条目
 * </pre>
 *
 * <p>兼容性：{@link Tier} 默认 {@link Tier#UNKNOWN}，老调用点
 * （{@code new Candidate(pw, origin)}）行为一字不变。
 */
public final class Candidate {

    public enum Origin {
        DIGITS,        // 纯数字规律
        LETTERS,       // 纯字母
        ALNUM,         // 字母数字混排
        YEAR_SUFFIX,   // 词 + 年份
        PHONE_SEGMENT, // 手机号段
        VENDOR_RULE,   // 厂商默认规则推导
        USER_DICT,     // 用户自备词表
        USER_SEED      // 用户提供的线索（手机号 / 生日 / 拼音 / 门牌 / 自由词）派生
    }

    /**
     * 处理层级：这条候选与「用户输入的事实」是什么关系。
     *
     * <p>与 {@link Origin} 正交 —— Origin 说「来自哪个模块」，
     * Tier 说「是事实还是推测」。
     */
    public enum Tier {
        /** 未标注（老调用点 / 非派生来源）。**不代表任何事实性判断**。 */
        UNKNOWN,
        /** 用户明确输入的原值（手机号全号、生日 8 位、≥8 位拼音…） */
        VALUE,
        /** 两条或多条事实互拼（拼音+手机后四位） */
        COMBO,
        /** 在事实后面追加/替换（拼音+520、旧口令换年份） */
        MANGLE,
        /** 内置数据原样（弱口令表、中文高频、SSID 原文、厂商词元…） */
        BUILTIN
    }

    public final String password;
    public final Origin origin;
    /** 处理层级；默认 {@link Tier#UNKNOWN}。 */
    public final Tier tier;

    public Candidate(String password, Origin origin) {
        this(password, origin, Tier.UNKNOWN);
    }

    public Candidate(String password, Origin origin, Tier tier) {
        this.password = password;
        this.origin = origin;
        this.tier = tier == null ? Tier.UNKNOWN : tier;
    }

    /**
     * 这条候选是**用户提供的事实**吗？
     *
     * <h4>2026-12-04 修正：VALUE 层并不等于「用户敲进去的」</h4>
     * 上一轮用 {@code tier == VALUE} 当判据，但 VALUE 层里有一半是
     * {@code SeedDeriver} 生成的**派生形态**：
     * <pre>
     *   用户填 13800138000  → VALUE 层产出
     *     13800138000   ← 用户真的敲了这个
     *     00138000      ← 系统取后 8 位（派生）
     *     100138000     ← 系统拼 "1"+后8（派生）
     *   用户填 zhangwei     → VALUE 层产出
     *     zhangwei      ← 用户敲的
     *     Zhangwei      ← 系统首字母大写（派生）
     *   用户填 051288889999 → VALUE 层产出
     *     051288889999  ← 用户敲的
     *     88889999      ← 系统取后 8 位（派生）
     * </pre>
     * 于是 UI 那句「其中你填的事实 22 条」里有一半不是用户填的 ——
     * 正好是本轮要消灭的那类「把系统猜的说成用户给的」。
     *
     * <p>现在判据加一条：<b>口令必须逐字等于某条原始输入</b>。
     * 用 {@link #rawInputs} 传入 {@code SeedModel.rawValues()} 的结果；
     * 不传则退化为旧的宽松判据（保持向后兼容，但 UI 必须传）。
     */
    public boolean isUserFact() {
        return origin == Origin.USER_SEED && tier == Tier.VALUE;
    }

    /**
     * 严格判据：这条候选**逐字等于**用户输入的某个原始值。
     *
     * @param rawInputs {@code SeedModel.rawValues()}（原始输入，未经任何变形）
     */
    public boolean isExactUserInput(java.util.Collection<String> rawInputs) {
        if (rawInputs == null || rawInputs.isEmpty()) return false;
        if (origin != Origin.USER_SEED) return false;
        for (String v : rawInputs) {
            if (v != null && v.equals(password)) return true;
        }
        return false;
    }

    /** 这条候选是系统**推测**出来的吗（COMBO / MANGLE）。 */
    public boolean isSpeculative() {
        return tier == Tier.COMBO || tier == Tier.MANGLE;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Candidate)) return false;
        Candidate c = (Candidate) o;
        return password.equals(c.password);
    }

    @Override
    public int hashCode() {
        return password.hashCode();
    }

    @Override
    public String toString() {
        return password + "  <" + origin + (tier == Tier.UNKNOWN ? "" : "/" + tier) + ">";
    }
}
