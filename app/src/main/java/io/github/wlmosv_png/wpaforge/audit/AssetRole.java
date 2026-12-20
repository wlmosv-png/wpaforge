package io.github.wlmosv_png.wpaforge.audit;

/**
 * 资产的**用途角色**（1.9.88）。
 *
 * <h3>它解决什么问题</h3>
 * 旧模型把「内置词表 / 区间规则 / 派生数据 / 生成器产物 / 回收站残留」
 * 全部塞进同一个 {@code AssetMeta.Lifecycle} 维度里表达。于是用户打开资产中心
 * 看到 16 项、11 项「启用」，却完全不知道：
 * <ul>
 *   <li>其中 5 项是**规则模板**（本身只有 4 行配置，展开后才是字典）；</li>
 *   <li>其中 1 项是**模板**（前缀为空，展开 0 条，根本跑不了）；</li>
 *   <li>其中 1 项是**派生数据**（含手机号线索，属于隐私产物）；</li>
 *   <li>其中 1 项是**生成器产物**（每次重新生成，不是固定词表）；</li>
 *   <li>回收站里 1 项与公共目录里 1 项**内容完全相同**（同一份数据两个名字）。</li>
 * </ul>
 * 这些差异是**用途**差异，不是**状态**差异。用状态维度表达用途，
 * 用户永远看不懂。
 *
 * <h3>与 Lifecycle 的关系</h3>
 * <b>正交</b>：Role 回答「这是什么」，Lifecycle 回答「现在能不能用」。
 * <pre>
 *   Role      = WORDLIST / RULE / TEMPLATE / DERIVED / GENERATOR / UNKNOWN
 *   Lifecycle = ENABLED / QUARANTINED / ARCHIVED / IMPORTING / MISSING
 * </pre>
 * 一个 RULE 可以是 ENABLED（90 规则-8位数字），也可以是 TEMPLATE（94 号段模板
 * 前缀为空）。把这两件事分开之后，「能不能执行」的判据才说得清。
 */
public final class AssetRole {

    private AssetRole() {}

    /** 资产的用途分类。**与生命周期正交，不互相覆盖。** */
    public enum Kind {
        /** 固定词表：一行一条口令，直接可跑。 */
        WORDLIST,
        /** 区间规则：4 行配置，展开后才是字典（可能上亿条）。 */
        RULE,
        /** 规则模板：配置项为空，展开 0 条 —— **本身不可执行**，需要用户先填参数。 */
        TEMPLATE,
        /** 按目标/线索派生的产物：含隐私线索，随目标变化。 */
        DERIVED,
        /** 内置生成器产物：每次按参数重新生成，不是固定词表。 */
        GENERATOR,
        /** 来源与用途都无法判定。 */
        UNKNOWN
    }

    /**
     * 判定一个资产的角色。
     *
     * @param name     显示名（不含扩展名）
     * @param isRule   文件是否被识别为规则格式（含「起始:」等字段）
     * @param hasValid 展开后是否有可执行条目（{@code DictCount.validRecordCount > 0}）
     * @param inPrivate 是否位于应用私有目录（派生数据写在这里）
     */
    public static Kind of(String name, boolean isRule, boolean hasValid, boolean inPrivate) {
        String n = name == null ? "" : name.trim();
        if (n.startsWith("定向派生")) return Kind.DERIVED;
        if (n.startsWith("内置生成器")) return Kind.GENERATOR;
        if (isRule) {
            /* 规则但展开不出任何条目 → 模板（需要用户先填前缀/区间）。 */
            return hasValid ? Kind.RULE : Kind.TEMPLATE;
        }
        if (inPrivate) return Kind.DERIVED;
        return n.isEmpty() ? Kind.UNKNOWN : Kind.WORDLIST;
    }

    /** 该角色是否**可能**被执行引擎直接使用（模板与未知都不行）。 */
    public static boolean executable(Kind k) {
        return k == Kind.WORDLIST || k == Kind.RULE
                || k == Kind.DERIVED || k == Kind.GENERATOR;
    }

    /** 该角色是否**需要用户先配置**才能用。 */
    public static boolean needsSetup(Kind k) {
        return k == Kind.TEMPLATE;
    }

    /** 普通用户能看懂的一句话说明（中文）。 */
    public static String explainZh(Kind k) {
        switch (k) {
            case WORDLIST:
                return "固定词表：一行一条口令，选中就能跑";
            case RULE:
                return "区间规则：按你填的范围自动展开成字典（可能很多条）";
            case TEMPLATE:
                return "模板：还没填参数，展开后是 0 条，现在跑不了";
            case DERIVED:
                return "派生数据：按目标网络和线索临时生成，含你的线索信息";
            case GENERATOR:
                return "内置生成器：按参数现场生成，不是固定词表";
            default:
                return "来源与用途无法确认";
        }
    }

    public static String explainEn(Kind k) {
        switch (k) {
            case WORDLIST:
                return "Wordlist: one passphrase per line, ready to run";
            case RULE:
                return "Range rule: expands into a dictionary from the range you set";
            case TEMPLATE:
                return "Template: no parameters yet, expands to nothing";
            case DERIVED:
                return "Derived: generated from the target and your hints";
            case GENERATOR:
                return "Generator: built on the fly from parameters";
            default:
                return "Purpose and source cannot be determined";
        }
    }
}
