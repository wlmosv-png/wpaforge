package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

/**
 * 每条候选耗时的**唯一来源**（2026-12-03 统一口径）。
 *
 * <h3>为什么单独抽出来</h3>
 * 审计（{@code /workspace/dict-audit-20261203/REPORT.md} §P1-1）实测发现同一句
 * 「120 条要多久」在四个页面给出四个答案：
 *
 * <pre>
 *   CostMeter.SEC_PER_CANDIDATE  = 6.0 秒/条   → 720 秒
 *   DictSources.RATE_PER_SEC     = 1.5 条/秒   → 80 秒
 *   Prefs.avgMsPerItem 默认       = 1000 ms     → 120 秒
 *   DictActivity 规则弹窗写死      = 7 秒/条     → 840 秒
 * </pre>
 *
 * 最大与最小相差 **10.5 倍**。用户在不同页面看到的「要跑多久」互相矛盾，
 * 于是对所有数字都不再信任。
 *
 * <h3>权威值为什么是 6 秒</h3>
 * 不是拍的：本机历史（18 个目标、1530 条候选、8639 秒）实测 ——
 * 命中快的轮次约 1.35 秒/条（每条几乎立刻就中），
 * 整本跑完的长跑轮次 6.6–9.0 秒/条（中位 7.46）。
 * 取 6.0 是**偏乐观但不离谱**的中间值：宁可让用户觉得跑得比预估快。
 *
 * <p><b>这条历史数据本身不可复核</b>（见审计 §7.3）—— 它是设计假设，不是
 * 可验证结论。所以本类提供 {@link #basisNote()}，界面在显示预估时必须能
 * 说明「这个数字从哪来」。将来接入真实统计后，只需改 {@link #SEC_PER_CANDIDATE}
 * 一处，全 App 的预估同时变。
 *
 * <h3>纪律</h3>
 * <ul>
 *   <li>任何时间预估<b>只允许</b>走 {@link #estimateText(int)}；</li>
 *   <li>不允许各页面自己乘一个数、或硬编码「7 秒/条」这类常量；</li>
 *   <li>条数为 0 / 负数时返回空串，**不返回「约 0 秒」这种假精确**。</li>
 * </ul>
 */
public final class RateModel {

    /**
     * 每条候选的秒数（全 App 唯一来源）。
     *
     * <p>依据见类注释：本机历史中位 7.46 秒/条，取 6.0 作为偏乐观的预估。
     * <b>这是设计假设，不是可复核结论</b> —— 换机、换 ROM、换 AP 都会变。
     */
    public static final double SEC_PER_CANDIDATE = 6.0;

    /** 每条候选的毫秒数（由 {@link #SEC_PER_CANDIDATE} 推导，不再单独定义）。 */
    public static final long MS_PER_CANDIDATE = Math.round(SEC_PER_CANDIDATE * 1000.0);

    private RateModel() {}

    /**
     * 条数 → 「约 N 秒 / 分钟 / 小时 / 天」。
     *
     * @param entries 候选条数；{@code <= 0} 返回空串（不显示假数字）
     */
    public static String estimateText(long entries) {
        // 注意：入参是**条数**。已算好的秒数请用 textOfSeconds（否则会乘两次）。
        if (entries <= 0) return "";
        long sec = (long) (entries * SEC_PER_CANDIDATE);
        if (sec < 60) return L.s("约 " + sec + " 秒", "~" + sec + " s");
        if (sec < 3600) return L.s("约 " + (sec / 60) + " 分钟", "~" + (sec / 60) + " min");
        if (sec < 86400) return L.s("约 " + (sec / 3600) + " 小时", "~" + (sec / 3600) + " h");
        if (sec < 86400L * 365) {
            return L.s("约 " + (sec / 86400) + " 天", "~" + (sec / 86400) + " d");
        }
        return L.s("约 " + (sec / (86400L * 365)) + " 年", "~" + (sec / (86400L * 365)) + " y");
    }

    /**
     * **秒数** → 「约 N 分钟 / 小时 / 天」。
     *
     * <p>与 {@link #estimateText(long)} 的区别：那个收的是**条数**，内部会乘
     * {@link #SEC_PER_CANDIDATE}；这个收的是**已经算好的秒数**，不再乘。
     *
     * <p>为什么必须有它：2026-12-20 在手机号字典计划里踩了坑 —— 把「秒数」
     * 传给了 {@code estimateText}，结果 630 秒（10.5 分钟）被显示成「约 1 小时」，
     * 21 小时被显示成「约 5 天」，全都夸大 6 倍。两个语义相近的方法必须名字不同、
     * 文档互相指认，否则迟早再错一次。
     */
    public static String textOfSeconds(long sec) {
        if (sec <= 0) return "";
        if (sec < 60) return L.s("约 " + sec + " 秒", "~" + sec + " s");
        if (sec < 3600) return L.s("约 " + (sec / 60) + " 分钟", "~" + (sec / 60) + " min");
        if (sec < 86400) return L.s("约 " + (sec / 3600) + " 小时", "~" + (sec / 3600) + " h");
        if (sec < 86400L * 365) {
            return L.s("约 " + (sec / 86400) + " 天", "~" + (sec / 86400) + " d");
        }
        return L.s("约 " + (sec / (86400L * 365)) + " 年", "~" + (sec / (86400L * 365)) + " y");
    }

    /**
     * 预估的**依据说明** —— 界面在给出数字时必须能回答「凭什么」。
     *
     * <p>按审计要求：预计耗时必须注明计算依据和适用条件，不能只甩一个数字。
     */
    public static String basisNote() {
        return L.s("按每条约 " + trim(SEC_PER_CANDIDATE) + " 秒估算（本机历史中位 7.46 秒/条，"
                        + "此处取偏乐观值；实际受信号、AP 退避、锁屏策略影响）",
                "Estimated at ~" + trim(SEC_PER_CANDIDATE) + " s per attempt "
                        + "(local median 7.46 s; this uses an optimistic value. Actual speed "
                        + "depends on signal, AP backoff and doze policy)");
    }

    /** 短依据（空间不够时用，仍保留「估算」二字，不冒充实测）。 */
    public static String shortBasis() {
        return L.s("按 " + trim(SEC_PER_CANDIDATE) + " 秒/条估算",
                "~" + trim(SEC_PER_CANDIDATE) + " s/attempt (estimated)");
    }

    /** 6.0 → "6"，6.5 → "6.5"（不显示无意义的小数位） */
    static String trim(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) return String.valueOf((long) Math.rint(v));
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }
}
