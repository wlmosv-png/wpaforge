package io.github.wlmosv_png.wpaforge.ui;

/**
 * 破解页日志的分级（纯逻辑，桌面 JVM 可测）。
 *
 * <h3>要解决的问题</h3>
 * 改版前「攻击流」里一大半是**启动自检**（保活、目标派生、智能排序、引擎模式、
 * 悬浮窗、凭据缓存……），真正的运行信息被淹在里面。用户打开页面看到十几行
 * 安装日志，会以为「它到底在干活没有」。
 *
 * <h3>分级</h3>
 * <ul>
 *   <li>{@link Kind#MILESTONE} —— 任务级节点：开始 / 命中 / 暂停 / 停止 / 结束 / 续跑。
 *       这些是「出事了要看的」。</li>
 *   <li>{@link Kind#REASON} —— 运行中每条的结论与「为什么没成」：
 *       每条的判定结果、早期失败 / 快速失败 / 命令超时 / 通道异常。
 *       <b>逐条结果必须留在这里</b>：它就是"正在干活"的心跳，
 *       全丢进 DETAIL 会让关键视图看起来像卡死（2026-10-24 实机反馈）。</li>
 *   <li>{@link Kind#DETAIL} —— 其余全部：启动自检、逐条候选结果、耗时汇总、监听器诊断。</li>
 * </ul>
 *
 * <p>页面上只给两个视图：<b>关键</b>（MILESTONE + REASON）与<b>全部</b>。
 * 规则按「先匹配先赢」排，逐条候选结果（`✗ 口令 (…ms …)`）**必须**排在 REASON 的关键词之前，
 * 否则它会被「回连」「超时」这类词误判成关键，一卷就是几千行。
 */
public final class LogFilter {

    public enum Kind { MILESTONE, REASON, DETAIL }

    private LogFilter() {}

    /** 逐条候选结果的行首（写入方在 appendStream… 里已把级别定死，这里只是兜底） */
    private static final String CAND_FAIL = "✗  ";
    private static final String CAND_HIT = "✓ 成功";

    public static Kind classify(String line) {
        if (line == null) return Kind.DETAIL;
        String t = line.trim();
        if (t.isEmpty()) return Kind.DETAIL;

        // ⓪ 技术诊断（1.9.68）：引擎打的事件摘要等，只在「详情」里出现。
        //    普通用户读不懂「事件 2: B212↑ B212↓」，但它必须保留可追溯。
        if (t.startsWith("· diag ")) return Kind.DETAIL;

        // ① 逐条候选结果：都是「关键」—— 它是运行中的心跳，不是噪音。
        //    （真正该藏的是启动自检，那些会落到末尾的 DETAIL。）
        if (t.startsWith(CAND_FAIL)) return Kind.REASON;
        if (t.startsWith(CAND_HIT)) return Kind.MILESTONE;

        /* ② 任务级节点
         *
         * 2026-12-05：**中英双语关键字**。
         *
         * 旧实现只用中文字面量匹配，而日志文本本身是走 {@code L.s()} 的 ——
         * 英文模式下日志行是英文，这些匹配**全部失效**，
         * 结果是「关键」视图里什么都筛不出来、日志分类与标色整体失灵。
         *
         * 现在每个关键字都成对给：任一命中即算。中文侧保持原样，
         * 英文侧取日志文本里真实出现的那几个词（见 L.s 的英文参数）。 */
        if (hasAny(t, "===== 开始任务", "Task started")) return Kind.MILESTONE;
        if (has(t, "开始任务:") || has(t, "Task started:")) return Kind.MILESTONE;
        if (hasAny(t, "密钥命中", "key matched", "★ HIT", "⚡")) return Kind.MILESTONE;
        if (hasAny(t, "已暂停，进度", "Paused at", "已停止，进度", "Stopped at")) {
            return Kind.MILESTONE;
        }
        if (hasAny(t, "已中止（现场", "Aborted (at")) return Kind.MILESTONE;
        if (hasAny(t, "任务完成，未命中", "finished, no match")) return Kind.MILESTONE;
        if (hasAny(t, "队列已结束", "Queue finished")) return Kind.MILESTONE;
        if (hasAny(t, "条继续", "entries left off")) return Kind.MILESTONE;
        if (hasAny(t, "处于暂停，跳过", "paused, skipped")) return Kind.MILESTONE;

        // ③ 失败/异常原因
        if (hasAny(t, "早期失败", "early failure")) return Kind.REASON;
        if (hasAny(t, "快速失败", "fast failure")) return Kind.REASON;
        if (hasAny(t, "命令超时", "command timed out")) return Kind.REASON;
        // 「不可信」只出现在真正的判定说明里；不再拿「无法确认 / 没有结论」当关键词 ——
        // 它们也出现在开跑前那段解释文案里，会把整段说明染成「关键」。
        if (hasAny(t, "不可信", "not trustworthy")) return Kind.REASON;
        if (hasAny(t, "旧配置未清除", "old config not cleared")) return Kind.REASON;
        if (hasAny(t, "通道可能没真正生效", "channel may not be effective")) return Kind.REASON;
        if (hasAny(t, "已退回逐条 su", "fell back to per-call su")) return Kind.REASON;
        if (hasAny(t, "常驻 shell 会话不可用", "persistent shell unavailable")) return Kind.REASON;

        return Kind.DETAIL;
    }

    /** 「关键」视图是否显示这一类 */
    public static boolean isKey(Kind k) {
        return k == Kind.MILESTONE || k == Kind.REASON;
    }

    /** 某个视图下是否显示 */
    public static boolean visible(Kind k, boolean keyOnly) {
        return keyOnly ? isKey(k) : true;
    }

    /**
     * 三态可见性（1.9.68）：关键 / 全部 / 详情。
     *
     * <p>「全部」过去等于「什么都显示」，于是技术诊断（`· diag …`）也混在里面，
     * 普通用户读不懂。现在「全部」= 用户相关的一切（含逐条结果与节点），
     * 只有显式打开「详情」才显示 {@link Kind#DETAIL}（诊断/自检/底层事件）。
     */
    public static boolean visible(Kind k, boolean keyOnly, boolean detail) {
        if (k == Kind.DETAIL) return detail;
        return keyOnly ? isKey(k) : true;
    }

    private static boolean has(String line, String needle) {
        return line.contains(needle);
    }

    /** 任一关键字命中即算（中英双语匹配用）。 */
    private static boolean hasAny(String line, String... needles) {
        for (String n : needles) {
            if (n != null && !n.isEmpty() && line.contains(n)) return true;
        }
        return false;
    }
}
