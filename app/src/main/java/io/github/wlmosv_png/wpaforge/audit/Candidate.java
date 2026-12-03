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
     * <p>只有 {@code Origin=USER_SEED} 且 {@code Tier=VALUE} 才算。
     * UI 在展示「哪些是用户填的」时必须用这个判断，
     * 不能用 {@code origin == USER_SEED}（那会把派生猜测也算进去）。
     */
    public boolean isUserFact() {
        return origin == Origin.USER_SEED && tier == Tier.VALUE;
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
