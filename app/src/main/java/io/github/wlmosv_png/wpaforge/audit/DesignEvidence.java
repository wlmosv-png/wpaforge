package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

/**
 * 设计依据的**证据等级**（2026-12-03，P2 历史可信度审计）。
 *
 * <p><b>命名说明</b>：本类与 {@code io.github.wlmosv_png.wpaforge.EvidenceGrade}
 * 不是一回事 —— 那个是**判定证据强度**（DIRECT/INFERRED/NONE，用于决定
 * 命中结论能否持久化）；本类是**设计依据可信度**（这条注释的依据有多硬）。
 * 两者正交，不要混用。
 *
 * <h3>为什么需要这个类</h3>
 * 仓库里有一批「本机 18 个目标 / 107 次真实命中」的说法，散落在 8 处注释里，
 * 被当作**判据**用于决定：
 * <ul>
 *   <li>SSID 派生默认关闭（影响 80~85 条候选是否生成）；</li>
 *   <li>内置表只留精选、删掉 48 万条号码变形表；</li>
 *   <li>候选预算默认 120；</li>
 *   <li>手机号「后 8 位 / 1+后 8 位」两种形态要不要生成。</li>
 * </ul>
 *
 * <p>审计（{@code REPORT.md} §7.3）核实：**仓库内没有任何原始数据支撑它**。
 * {@code HANDOFF.md} 有一张汇总表，但没有逐条记录、没有落库文件、
 * 无法复核、无法重算。而其中至少一处（{@code SeedDeriver:112}）已经是
 * **明确的误读**：把「9 位口令有 20 条」这个长度分布，读成
 * 「9 位口令来自手机号派生」这个来源结论。
 *
 * <h3>本类做什么 / 不做什么</h3>
 * <p><b>做</b>：给每条依据标一个等级，让读代码的人一眼看出「这是结论还是假设」。
 * 界面在展示依赖这些依据的数字时，可以说清来源强度。
 *
 * <p><b>不做</b>：不改变任何派生行为。这些依据**可能都是对的** ——
 * 问题不是它们错，而是它们<b>不可验证</b>。所以处置是「标注」而不是「推翻」：
 * SSID 派生仍然默认关（保守方向，改动风险大于收益）。
 *
 * <h3>分级标准</h3>
 * <pre>
 *   VERIFIED     有原始数据文件 + 可重算脚本（当前：0 条）
 *   REPRODUCIBLE 有可复现的自动化测试钉住（当前：若干，见各测试类）
 *   RECORDED     有汇总记录但无原始数据（当前：18 目标 / 107 命中 / 1530 条 / 8639 秒）
 *   EXPERIENCE   开发者经验判断，无记录（当前：多数「没人会这么设」类论断）
 *   UNKNOWN      来源不明 / 已知误读（当前：SeedDeriver:112 那一条）
 * </pre>
 */
public final class DesignEvidence {

    /** 依据的可信等级。**顺序即强度**（前面的更强）。 */
    public enum Grade {
        /** 有原始数据 + 可重算 */
        VERIFIED,
        /** 有可复现的自动化测试 */
        REPRODUCIBLE,
        /** 有汇总记录，但无原始数据可复核 */
        RECORDED,
        /** 开发者经验判断 */
        EXPERIENCE,
        /** 来源不明或已知误读 */
        UNKNOWN
    }

    /** 一条被引用的依据。 */
    public static final class Claim {
        /** 依据的原文摘要 */
        public final String text;
        public final Grade grade;
        /** 用在哪些决策上 */
        public final String usedFor;
        /** 复核状态说明（为什么是这个等级） */
        public final String note;

        Claim(String text, Grade grade, String usedFor, String note) {
            this.text = text;
            this.grade = grade;
            this.usedFor = usedFor;
            this.note = note;
        }
    }

    /**
     * 仓库内**已知的**主要依据清单。
     *
     * <p>这份清单本身是「审计产物」，不是运行期数据 —— 它让后来的人
     * 不必重新 grep 一遍就知道每条依据有多硬。
     */
    private static final Claim[] CLAIMS = {
            new Claim(
                    "本机 18 个目标、107 次真实命中；95% 命中在前 20 条内，中位第 2 条",
                    Grade.RECORDED,
                    "SSID 派生默认关 / 内置表精选 / 候选预算 120",
                    "HANDOFF.md:1157 有汇总表，但仓库内无逐条记录、无落库文件，"
                            + "无法重算。结论可能成立，但目前不可复核。"),

            new Claim(
                    "本机 1530 条候选 / 8639 秒，中位 7.46 秒/条",
                    Grade.RECORDED,
                    "RateModel.SEC_PER_CANDIDATE = 6.0（取偏乐观值）",
                    "同上，仅 HANDOFF 汇总。RateModel 的注释已明确写出"
                            + "「这是设计假设，不是可复核结论」。"),

            new Claim(
                    "9 位口令有 20 条 → 支持手机号「1+后8」形态",
                    Grade.UNKNOWN,
                    "SeedDeriver 手机号三种形态（VALUE 层占 2/3）",
                    "**已知误读**：长度分布 ≠ 来源结论。「存在 9 位口令」不能推出"
                            + "「9 位口令来自手机号派生」。该形态本轮未删（保守），"
                            + "但已标注为不可复核。"),

            new Claim(
                    "8 位密码里纯数字占 73%；11 位纯数字占全部 13.9%；"
                            + "字母+数字占 35.9%，其中 3 字母+8 数字占 31%",
                    Grade.RECORDED,
                    "DictGenerator 的数字族 / BirthdayTable 的形态选择",
                    "HANDOFF 标注来源为「CERNET 48,330 条真实 SSID+密码，公安部三所」。"
                            + "这是外部统计，但仓库内没有该数据集，无法在本机复算。"),

            new Claim(
                    "「没人会这么设」类论断（夹心数字、数字碎片+字母碎片、"
                            + "尾号+后缀、厂商词+符号+年份…）",
                    Grade.EXPERIENCE,
                    "TargetDictBuilder 各桶的删减",
                    "属于形态判断，无数据支撑。删减方向是**减少**候选，"
                            + "风险低于新增，但仍应视为经验而非结论。"),

            new Claim(
                    "三层分级（VALUE/COMBO/MANGLE）+ 长度闸门不补位",
                    Grade.REPRODUCIBLE,
                    "SeedDeriver / TargetDictBuilder.add()",
                    "有 SeedDeriveTest（75 条）、DictSourceIntegrityTest（44 条）、"
                            + "BirthdayInputTest（56 条）钉住契约。"),

            new Claim(
                    "候选身份 = SHA-256(口令) 前 8 字节",
                    Grade.REPRODUCIBLE,
                    "CandidateId / TriedSet / AttemptLedger",
                    "有 CandidateId 相关测试 + 生日碰撞概率量化（FinalReviewTest）。"),
    };

    private DesignEvidence() {}

    /** 全部已知依据（只读副本）。 */
    public static java.util.List<Claim> claims() {
        return java.util.Collections.unmodifiableList(java.util.Arrays.asList(CLAIMS));
    }

    /** 按等级筛选。 */
    public static java.util.List<Claim> claims(Grade g) {
        java.util.List<Claim> out = new java.util.ArrayList<>();
        for (Claim c : CLAIMS) if (c.grade == g) out.add(c);
        return out;
    }

    /**
     * 一条依据是否**足以支撑一个默认行为**。
     *
     * <p>这是本类唯一的"判断"能力，且刻意保守：
     * 只有 REPRODUCIBLE 及以上才算「足以支撑」。
     * RECORDED（含 107 次命中）只能支撑"保守方向"的选择，
     * 不能支撑"新增/扩大覆盖面"的选择。
     */
    public static boolean supportsDefaultBehavior(Grade g) {
        return g == Grade.VERIFIED || g == Grade.REPRODUCIBLE;
    }

    /** 等级 → 界面/文档用的一句话。 */
    public static String label(Grade g) {
        switch (g) {
            case VERIFIED:
                return L.s("有原始数据可复算", "verified against raw data");
            case REPRODUCIBLE:
                return L.s("有可复现测试", "covered by reproducible tests");
            case RECORDED:
                return L.s("仅有汇总记录，原始数据不可复核",
                        "summary only; raw data not available for review");
            case EXPERIENCE:
                return L.s("经验判断", "developer judgement");
            default:
                return L.s("来源不明或已知误读", "unknown source or known misreading");
        }
    }

    /** 审计摘要（写日志 / 报告用）。 */
    public static String summary() {
        int v = claims(Grade.VERIFIED).size();
        int r = claims(Grade.REPRODUCIBLE).size();
        int d = claims(Grade.RECORDED).size();
        int e = claims(Grade.EXPERIENCE).size();
        int u = claims(Grade.UNKNOWN).size();
        return "依据可信度：可复算 " + v + " · 可复现 " + r + " · 仅汇总 " + d
                + " · 经验 " + e + " · 存疑 " + u;
    }
}
