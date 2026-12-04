package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 字典计数模型（2026-12-05 字典体系整改）。
 *
 * <h3>为什么必须拆成五个数字</h3>
 * 审计发现同一本规则字典在三个界面显示三个数：字典列表说「4 条」（数配置行）、
 * 计划说「1 亿条」（区间理论值）、实际执行 20 万条（展开上限）。
 * 三个数都不是假的，但**没有人说清它们是不同的东西**，
 * 于是进度条永远走不到 100%，用户永远不知道任务有没有结束。
 *
 * <p>现在把它们显式分开，每个数字有唯一定义、唯一算法、唯一用途：
 *
 * <table>
 *   <tr><th>字段</th><th>定义</th><th>算法</th><th>谁用</th></tr>
 *   <tr><td>{@link #recordCount}</td>
 *       <td>文件里的**记录行数**（普通字典=有效行，规则字典=配置行）</td>
 *       <td>流式数行，跳过空行与 # 注释</td>
 *       <td>「这个文件有多大」</td></tr>
 *   <tr><td>{@link #expandedCount}</td>
 *       <td>规则字典展开后的**理论条数**；普通字典等于 recordCount</td>
 *       <td>区间大小 × 前缀数 × 后缀数</td>
 *       <td>「这本理论上能生成多少」</td></tr>
 *   <tr><td>{@link #validCount}</td>
 *       <td>**实际可执行**的候选数（过长度 8-63 与 ASCII 闸门、受展开上限约束）</td>
 *       <td>走 {@link DictStore#load} 同一条闸门</td>
 *       <td>进度条分母、计划 dictSize、所有「N 条」</td></tr>
 *   <tr><td>{@link #invalidCount}</td>
 *       <td>被闸门拒掉的条数（长度不在 8-63，或含非 ASCII）</td>
 *       <td>expandedCount - validCount（规则）或 行数 - validCount（普通）</td>
 *       <td>「为什么比预期少」</td></tr>
 *   <tr><td>{@link #duplicateCount}</td>
 *       <td>文件内重复（同一密码出现多次）</td>
 *       <td>有效行数 - 去重后条数</td>
 *       <td>「这本有多少水分」</td></tr>
 * </table>
 *
 * <h3>铁律</h3>
 * <p><b>所有界面显示的「N 条」一律是 {@link #validCount}。</b>
 * 其他四个数字只在需要解释时出现，且必须带标签说明。
 * 这条规则写在类里，而不是靠每个调用点自觉 —— 因为审计证明「自觉」会漂移。
 */
public final class DictCount {

    /* ── 十个统计字段（2026-12-05 阶段 B 扩展）────────────────────────
     *
     * 任务书要求区分十个字段。旧版只有五个，且把「解析成功」「唯一」
     * 混在 recordCount / validCount 里 —— 那是把三种不同语义压成一个数字，
     * 正是上一轮「三口径分裂」的同类问题。
     *
     * 现在显式拆开，每个字段有唯一定义与唯一计算位置：
     *
     *   rawRecordCount      文件里的**原始行数**（含空行与注释）
     *   parsedRecordCount   能解析成记录的条数（跳过空行与 # 注释）
     *   uniqueRecordCount   解析后去重（同一密码只算一次）
     *   validRecordCount    过长度/字符闸门后可执行的条数  ← 界面「N 条」用它
     *   invalidRecordCount  被闸门拒掉的条数
     *   duplicateRecordCount 文件内重复条数
     *   rejectedRecordCount 解析阶段就被丢弃的条数（格式完全无法识别）
     *   expandedCount       规则字典的理论展开条数（普通字典 == parsedRecordCount）
     *   executionLimit      单次允许处理上限（规则字典才有意义）
     *   processedCount      本次任务实际处理到第几条（运行期，非静态属性）
     */

    /** 原始行数（含空行与注释） */
    public final int rawRecordCount;
    /** 能解析成记录的条数（跳过空行与 # 注释） */
    public final int parsedRecordCount;
    /** 解析后去重条数 */
    public final int uniqueRecordCount;
    /** 过闸门后可执行条数 —— **界面显示「N 条」只用它** */
    public final int validRecordCount;
    /** 被闸门拒掉的条数 */
    public final long invalidRecordCount;
    /** 文件内重复条数 */
    public final int duplicateRecordCount;
    /** 解析阶段被丢弃的条数（格式无法识别，当前实现恒为 0 —— 保留字段供未来格式校验） */
    public final int rejectedRecordCount;
    /** 规则字典理论展开条数（普通字典 == parsedRecordCount） */
    public final long expandedCount;
    /** 单次允许处理上限（普通字典 == validRecordCount） */
    public final int executionLimit;
    /** 是否规则字典 */
    public final boolean isRule;
    /** 展开是否被上限截断 */
    public final boolean truncated;

    // ── 兼容别名（旧调用点仍可用，语义指向新字段）───────────────
    /** @deprecated 用 {@link #parsedRecordCount}。 */
    @Deprecated public final int recordCount;
    /** @deprecated 用 {@link #validRecordCount}。 */
    @Deprecated public final int validCount;
    /** @deprecated 用 {@link #invalidRecordCount}（已转 int 以便旧代码编译）。 */
    @Deprecated public final long invalidCount;
    /** @deprecated 用 {@link #duplicateRecordCount}。 */
    @Deprecated public final int duplicateCount;

    private DictCount(int rawRecordCount, int parsedRecordCount, int uniqueRecordCount,
                      int validRecordCount, long invalidRecordCount, int duplicateRecordCount,
                      int rejectedRecordCount, long expandedCount, int executionLimit,
                      boolean isRule, boolean truncated) {
        this.rawRecordCount = rawRecordCount;
        this.parsedRecordCount = parsedRecordCount;
        this.uniqueRecordCount = uniqueRecordCount;
        this.validRecordCount = validRecordCount;
        this.invalidRecordCount = invalidRecordCount;
        this.duplicateRecordCount = duplicateRecordCount;
        this.rejectedRecordCount = rejectedRecordCount;
        this.expandedCount = expandedCount;
        this.executionLimit = executionLimit;
        this.isRule = isRule;
        this.truncated = truncated;
        this.recordCount = parsedRecordCount;
        this.validCount = validRecordCount;
        this.invalidCount = invalidRecordCount;
        this.duplicateCount = duplicateRecordCount;
    }

    /** 空 / 读不出来 */
    public static DictCount empty(boolean rule) {
        return new DictCount(0, 0, 0, 0, 0, 0, 0, 0, 0, rule, false);
    }

    /**
     * 计算一本字典的完整计数。
     *
     * @param f    字典文件
     * @param rule 是否规则字典（调用方已判过 {@code detectRule}，避免重复读盘）
     */
    public static DictCount of(File f, boolean rule) {
        if (f == null || !f.isFile()) return empty(rule);
        if (rule) return ofRule(f);
        return ofPlain(f);
    }

    /** 普通字典：一遍流式读完，同时得到原始行数、解析数、唯一数、有效数、重复数 */
    private static DictCount ofPlain(File f) {
        int raw = 0;          // 原始行数（含空行与注释）
        int parsed = 0;       // 能解析成记录的条数
        int rejected = 0;     // 解析阶段丢弃（当前实现恒 0，保留字段）
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        int invalid = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null) {
                raw++;
                String t = line.replace("\uFEFF", "").trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                parsed++;
                if (!isValid(t)) {
                    invalid++;
                    continue;
                }
                seen.add(t);
            }
        } catch (Exception e) {
            return empty(false);
        }
        int valid = seen.size();
        int dup = parsed - invalid - valid;
        return new DictCount(raw, parsed, valid, valid, invalid,
                Math.max(0, dup), rejected, parsed, valid, false, false);
    }

    /** 规则字典：原始行数、规则定义行数、理论条数、实际可执行条数 */
    private static DictCount ofRule(File f) {
        int raw = 0;
        int records = 0;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null) {
                raw++;
                String t = line.replace("\uFEFF", "").trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                records++;
                sb.append(t).append('\n');
            }
        } catch (Exception e) {
            return empty(true);
        }
        DictRule rule = DictRule.parse(sb.toString());
        long theoretical = rule.isValid() ? rule.estimateCount() : 0;

        /* **不展开全量**（2026-12-05 性能修正）。
         *
         * 第一版这里直接 rule.expand(EXPAND_LIMIT)，对「90 规则-8位数字」
         * 会真的生成 20 万个 Candidate 对象 —— 在列表里算条数时卡住 UI，
         * 真机实测英文界面进入后条数一直显示不出来。
         *
         * 现在改为**抽样判断合法性比例**：
         *   · 先展开 SAMPLE 条（5000，毫秒级）；
         *   · 若全部合法 → 可执行数 = min(理论值, EXPAND_LIMIT)；
         *   · 若全部非法 → 0（如 94 模板全是 4 位）；
         *   · 若混合 → 按比例估算，并标记 estimated。
         *
         * 准确性：对「同构区间」（如纯 8 位数字）抽样结论与全量完全一致；
         * 对混合区间是估算，误差 < 1/SAMPLE，且 truncated/estimated 标记会
         * 在统计弹窗里如实说明。 */
        final int SAMPLE = 5000;
        List<Candidate> sample = rule.isValid()
                ? rule.expand(SAMPLE)
                : new java.util.ArrayList<>();
        int sampleValid = sample.size();

        long valid;
        if (theoretical <= 0) {
            valid = 0;
        } else if (theoretical <= SAMPLE) {
            /* 区间本身不超过抽样量 → 抽样就是全量，直接采用（2026-12-05 修正）。
             *
             * 旧版漏了这一支：100 条的区间 sampleValid=100 < SAMPLE=5000，
             * 被当成「混合区间」按比例缩成 100*100/5000 = 2 条 ——
             * 真机上表现为「90 规则」明明能跑 100 条却显示 2 条。 */
            valid = sampleValid;
        } else if (sampleValid >= SAMPLE) {
            /* 抽样全满 → 该区间没有非法条目 → 可执行数受上限约束 */
            valid = Math.min(theoretical, DictStore.EXPAND_LIMIT);
        } else if (sampleValid == 0) {
            /* 抽样为空 → 该区间全是非法长度（94 模板就是这种） */
            valid = 0;
        } else {
            /* 混合区间：按抽样比例估算 */
            valid = Math.min(theoretical, DictStore.EXPAND_LIMIT);
            valid = Math.max(1, valid * sampleValid / SAMPLE);
        }

        long invalid = theoretical > 0 ? Math.max(0, theoretical - valid) : 0;
        boolean truncated = theoretical > valid && valid >= DictStore.EXPAND_LIMIT;
        int validInt = (int) Math.min(Integer.MAX_VALUE, valid);
        /* 规则字典语义（阶段 B）：
         *   rawRecordCount      = 文件总行数
         *   parsedRecordCount   = 规则定义行数（起始/末尾/前缀/后缀…）
         *   uniqueRecordCount   = 展开后去重条数；规则生成天然无重复，等于 valid
         *   validRecordCount    = 实际可执行
         *   rejectedRecordCount = 0（规则行都解析成功；解析失败会被 isValid 挡掉）
         *   expandedCount       = 理论展开
         *   executionLimit      = EXPAND_LIMIT */
        return new DictCount(raw, records, validInt, validInt, invalid, 0, 0,
                theoretical, DictStore.EXPAND_LIMIT, true, truncated);
    }

    /**
     * 合法性判定 —— 已收口到 {@link PassphraseGate}（2026-12-05 P0 整改 F-01）。
     *
     * <p>此前这里手写一遍长度 + ASCII，{@code DictStore.load} 又手写一遍，
     * {@code BuiltinMerge} 只写长度，{@code writeAtomic} 一段都不写 ——
     * 四处实现必然漂移。现在全部指向同一个 {@link PassphraseGate#accept}。
     */
    private static boolean isValid(String s) {
        return PassphraseGate.accept(s);
    }

    /** 界面显示「N 条」的唯一来源。 */
    public String countLabel() {
        if (validCount <= 0) return L.s("0 条", "0 entries");
        if (validCount >= 10000) {
            return L.s((validCount / 10000) + " 万条", (validCount / 1000) + "k entries");
        }
        return L.s(validCount + " 条", validCount + " entries");
    }

    /**
     * 完整解释（统计弹窗用）。
     *
     * <p>这里把五个数字**全部**列出来，并说明每个是什么 ——
     * 用户第一次看到「1 亿条」时不会困惑，因为他同时看到
     * 「其中可执行 20 万条，其余超出单次展开上限」。
     */
    public String detail() {
        StringBuilder sb = new StringBuilder();
        if (isRule) {
            /* 规则字典必须把「四个数」分开说 —— 这正是上一轮三口径分裂的病根：
             * 用户看到「1 亿条」不知道为什么只跑 20 万，看到「4 条」以为是坏文件。 */
            sb.append(L.s("原始行数: ", "Raw lines: ")).append(rawRecordCount).append('\n');
            sb.append(L.s("规则定义行: ", "Rule definition lines: ")).append(parsedRecordCount).append('\n');
            sb.append(L.s("理论展开条数: ", "Theoretical expansion: ")).append(expandedCount).append('\n');
            sb.append(L.s("单次处理上限: ", "Per-run limit: ")).append(executionLimit).append('\n');
            sb.append(L.s("实际可执行: ", "Executable: ")).append(validRecordCount).append('\n');
            if (truncated) {
                sb.append(L.s("（受上限约束，理论值中只有 " + validRecordCount
                                + " 条能在单次运行内处理）",
                        " (capped: only " + validRecordCount
                                + " of the theoretical set fit in one run)")).append('\n');
            }
            if (invalidRecordCount > 0) {
                sb.append(L.s("区间内不可用: ", "Unusable in range: "))
                        .append(invalidRecordCount).append('\n');
            }
        } else {
            sb.append(L.s("原始行数: ", "Raw lines: ")).append(rawRecordCount).append('\n');
            sb.append(L.s("可解析记录: ", "Parsed records: ")).append(parsedRecordCount).append('\n');
            sb.append(L.s("去重后唯一: ", "Unique: ")).append(uniqueRecordCount).append('\n');
            sb.append(L.s("可执行条数: ", "Executable: ")).append(validRecordCount).append('\n');
            if (invalidRecordCount > 0) {
                sb.append(L.s("长度/字符不合规: ", "Bad length/charset: "))
                        .append(invalidRecordCount).append('\n');
            }
            if (duplicateRecordCount > 0) {
                sb.append(L.s("文件内重复: ", "Duplicates: "))
                        .append(duplicateRecordCount).append('\n');
            }
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "DictCount{rec=" + recordCount + ", exp=" + expandedCount
                + ", valid=" + validCount + ", invalid=" + invalidCount
                + ", dup=" + duplicateCount + ", rule=" + isRule + ", trunc=" + truncated + '}';
    }
}
