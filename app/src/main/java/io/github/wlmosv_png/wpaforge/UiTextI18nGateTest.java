package io.github.wlmosv_png.wpaforge;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * **界面文本双语门禁**（2026-12-05）。
 *
 * <h3>它防的是什么</h3>
 * 这个仓库的文案层是 {@link L#s(String, String)}：中文和英文写在一起，
 * 改文案时不会出现「改了中文忘了改英文」。但 L 只能保护**走了它**的文案。
 * 直接写 {@code tv.setText("开始")} 的字符串照样编译通过、照样跑绿，
 * 直到用户切到英文界面才发现整页中文。
 *
 * <p>2026-12-05 这轮就抓到五处这样的漏面，全部是「整段功能模块硬编码中文」：
 * <ul>
 *   <li>{@code EnvDiagnostics}（36 处）—— 通道自检弹窗一整屏中文；</li>
 *   <li>{@code MaterialDoctor}（59 处）—— 审计页材料诊断卡片；</li>
 *   <li>{@code ProbeReport} + {@code Evidence} + {@code LanProbe} —— 导出的自查报告；</li>
 *   <li>{@code WpsFacade} —— 写死 {@code zh = true}，WPS 页按钮全中文；</li>
 *   <li>{@code CrackPhaseView.Phase.label} —— 英文下返回机器键。</li>
 * </ul>
 *
 * <h3>规则（不做过度推断）</h3>
 * <p>本门禁**不**要求所有中文字面量都必须走 L.s —— 那会误伤大量合理场景：
 * 日志 tag、正则、协议字段名、测试断言的期望值、注释里的示例。
 * 它只钉一条可判定的硬规则：
 *
 * <blockquote>
 * 一个中文字面量如果**既没有被 L.s / L.f / L.j 包裹**，
 * **又不是三元表达式的一支**（说明没有英文对照），
 * 那么它所在的文件必须出现在 {@link #ALLOWLIST} 里。
 * </blockquote>
 *
 * <p>allowlist 的每一项都要写清理由。新增项 = 明确承认「这里的文案单语」，
 * 而不是悄悄漏过去。反过来，把某块改好了就要把它的条目删掉 ——
 * {@link #staleAllowlist()} 会报出已经不成立的条目，防止 allowlist 烂掉。
 *
 * <p>纯文件扫描，不需要 Android 运行时。
 */
public class UiTextI18nGateTest {

    /**
     * 允许存在「单语中文字面量」的文件（相对 {@code app/src/main/java/}）。
     *
     * <p>每一项都必须给出理由。**改好了就删掉这一项** ——
     * 条目失效会被 {@link #staleAllowlist()} 报出来。
     */
    static final String[][] ALLOWLIST = {
        // ---- 只进日志/终端、不进界面的工具（合理保留）----
        {"io/github/wlmosv_png/wpaforge/App.java",
         "启动自检写本地日志文件，用户不读界面；内容本身已是诊断数据"},
        {"io/github/wlmosv_png/wpaforge/audit/MarkerSelfCheck.java",
         "命令行自检工具（main 方法），输出给终端，不进界面"},
        {"io/github/wlmosv_png/wpaforge/audit/DesignEvidence.java",
         "设计依据清单，只在注释与测试里被引用，无界面出口"},
        {"io/github/wlmosv_png/wpaforge/audit/BuiltinDicts.java",
         "内置字典显示名，Item 构造器已有 zh/en 双字段，扫描器按行判定会误报"},
        {"io/github/wlmosv_png/wpaforge/R3AuditProbe.java",
         "审计探针，命令行工具，无界面"},

        // ---- 待整改（本轮未覆盖，明确登记而不是假装干净）----
        // 每一条都是「界面上确实会出现中文」的真漏面。
        // 注释里的数字是本轮门禁实测的裸中文字面量条数。
        // 改完一条就删一条 —— 删早了会被 staleAllowlist() 报出来，不会悄悄漏掉。
        {"io/github/wlmosv_png/wpaforge/CrackService.java", "CrackService.java"},   // 待整改：Activity/Service 内联文案未全量双语，3 处
        {"io/github/wlmosv_png/wpaforge/DictActivity.java", "DictActivity.java"},   // 待整改：Activity/Service 内联文案未全量双语，6 处
        {"io/github/wlmosv_png/wpaforge/MainActivity.java", "MainActivity.java"},   // 待整改：Activity/Service 内联文案未全量双语，11 处
        {"io/github/wlmosv_png/wpaforge/TestPaths.java", "TestPaths.java"},   // 门禁基础设施自身的异常文案，只在配置错误时抛给开发者，2 处
        {"io/github/wlmosv_png/wpaforge/audit/Adjudicator.java", "audit/Adjudicator.java"},   // 待整改：审计/恢复链路文案未全量双语，2 处
        {"io/github/wlmosv_png/wpaforge/audit/AttemptLedger.java", "audit/AttemptLedger.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/audit/BuiltinMerge.java", "audit/BuiltinMerge.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        /* 2026-12-05 阶段 C：RESTORE_SUFFIX = "-恢复" 是**磁盘文件名后缀**，
         * 不是 UI 文案。与 BuiltinDicts.Item.fileName()「磁盘标识不随语言变」同一原则：
         * 同一份文件在中文/英文界面下恢复，必须得到同一个文件名，
         * 否则又会造出「同一内容两个名字」的重复资产。
         * 这是**合理保留**，不是待整改项。 */
        {"io/github/wlmosv_png/wpaforge/audit/AssetLifecycle.java",
         "恢复时的磁盘文件名后缀，不随界面语言变（同 BuiltinDicts.fileName 原则）"},
        {"io/github/wlmosv_png/wpaforge/audit/ConfigRestorer.java", "audit/ConfigRestorer.java"},   // 待整改：审计/恢复链路文案未全量双语，8 处
        {"io/github/wlmosv_png/wpaforge/audit/CostMeter.java", "audit/CostMeter.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/audit/CrackEngine.java", "audit/CrackEngine.java"},   // 待整改：审计/恢复链路文案未全量双语，6 处
        {"io/github/wlmosv_png/wpaforge/audit/DerivedDicts.java", "audit/DerivedDicts.java"},   // 待整改：审计/恢复链路文案未全量双语，3 处
        {"io/github/wlmosv_png/wpaforge/audit/DictPlan.java", "audit/DictPlan.java"},   // 待整改：审计/恢复链路文案未全量双语，3 处
        {"io/github/wlmosv_png/wpaforge/audit/DictResume.java", "audit/DictResume.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/audit/DictRule.java", "audit/DictRule.java"},   // 待整改：审计/恢复链路文案未全量双语，4 处
        {"io/github/wlmosv_png/wpaforge/audit/DictSources.java", "audit/DictSources.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/audit/DictStore.java", "audit/DictStore.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/audit/HistStore.java", "audit/HistStore.java"},   // 待整改：审计/恢复链路文案未全量双语，2 处
        {"io/github/wlmosv_png/wpaforge/audit/PlanFilterStats.java", "audit/PlanFilterStats.java"},   // 待整改：审计/恢复链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/audit/PlanRecovery.java", "audit/PlanRecovery.java"},   // 待整改：审计/恢复链路文案未全量双语，10 处
        {"io/github/wlmosv_png/wpaforge/audit/ProfileStore.java", "audit/ProfileStore.java"},   // 待整改：审计/恢复链路文案未全量双语，6 处
        {"io/github/wlmosv_png/wpaforge/audit/RestoreGuard.java", "audit/RestoreGuard.java"},   // 待整改：审计/恢复链路文案未全量双语，12 处
        {"io/github/wlmosv_png/wpaforge/audit/RestoreJournal.java", "audit/RestoreJournal.java"},   // 待整改：审计/恢复链路文案未全量双语，7 处
        {"io/github/wlmosv_png/wpaforge/audit/RestorePlan.java", "audit/RestorePlan.java"},   // 待整改：审计/恢复链路文案未全量双语，12 处
        {"io/github/wlmosv_png/wpaforge/audit/RestoreRunner.java", "audit/RestoreRunner.java"},   // 待整改：审计/恢复链路文案未全量双语，6 处
        {"io/github/wlmosv_png/wpaforge/audit/SeedDeriver.java", "audit/SeedDeriver.java"},   // 待整改：审计/恢复链路文案未全量双语，4 处
        {"io/github/wlmosv_png/wpaforge/audit/TaskQueue.java", "audit/TaskQueue.java"},   // 待整改：审计/恢复链路文案未全量双语，10 处
        {"io/github/wlmosv_png/wpaforge/scan/LanProbeExecutor.java", "scan/LanProbeExecutor.java"},   // 待整改：扫描链路文案未全量双语，3 处
        {"io/github/wlmosv_png/wpaforge/scan/PrivScanReader.java", "scan/PrivScanReader.java"},   // 待整改：扫描链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/scan/Scanner.java", "scan/Scanner.java"},   // 待整改：扫描链路文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/ui/AuthorCard.java", "ui/AuthorCard.java"},   // 待整改：UI 辅助类文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/ui/LogFilter.java", "ui/LogFilter.java"},   // 待整改：UI 辅助类文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsBatchPlan.java", "wps/WpsBatchPlan.java"},   // 待整改：WPS 页文案未全量双语，4 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsCandidates.java", "wps/WpsCandidates.java"},   // 待整改：WPS 页文案未全量双语，12 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsCapabilityManager.java", "wps/WpsCapabilityManager.java"},   // 待整改：WPS 页文案未全量双语，10 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsCheckpointStore.java", "wps/WpsCheckpointStore.java"},   // 待整改：WPS 页文案未全量双语，8 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsEngine.java", "wps/WpsEngine.java"},   // 待整改：WPS 页文案未全量双语，4 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsHelper.java", "wps/WpsHelper.java"},   // 待整改：WPS 页文案未全量双语，5 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsHitJudge.java", "wps/WpsHitJudge.java"},   // 待整改：WPS 页文案未全量双语，7 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsIeParser.java", "wps/WpsIeParser.java"},   // 待整改：WPS 页文案未全量双语，4 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsLedgerStore.java", "wps/WpsLedgerStore.java"},   // 待整改：WPS 页文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsStats.java", "wps/WpsStats.java"},   // 待整改：WPS 页文案未全量双语，20 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsStrategyManager.java", "wps/WpsStrategyManager.java"},   // 待整改：WPS 页文案未全量双语，10 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsTaskManager.java", "wps/WpsTaskManager.java"},   // 待整改：WPS 页文案未全量双语，1 处
        {"io/github/wlmosv_png/wpaforge/wps/WpsVendorPins.java", "wps/WpsVendorPins.java"},   // 待整改：WPS 页文案未全量双语，15 处
        /* ---- 纯逻辑层：中英成对出现在同一个构造调用里，显示由调用方选语言 ---- */
        {"io/github/wlmosv_png/wpaforge/wps/WpsPlan.java",
         "计划步骤自带 zh/en 两份文案（Step.labelZh/whyZh 与 labelEn/whyEn 成对），"
                 + "界面渲染时才用 L.s 之外的方式二选一；它不是 UI 文案，不该被 L 绑定"},
        {"io/github/wlmosv_png/wpaforge/wps/WpsLogManager.java",
         "级别推断用的关键词表（异常/失败/跳过…）是**匹配日志内容**的字面量，"
                 + "不是界面文案；它们出现在这里正是为了识别中文日志"},
        {"io/github/wlmosv_png/wpaforge/audit/PhoneDictPlan.java",
         "计划步骤自带 zh/en 两份理由（whyZh 与 whyEn 成对，字段 no. Step.why(zh)），"
                 + "与 WpsPlan 同一模式：文案必须两份同时存在才能按调用方语言二选一，"
                 + "不能用全局 L.s 覆盖"},
    };

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) {
        System.out.println("== 界面文本双语门禁 ==");
        System.out.println("  被测根: " + TestPaths.identity());

        Set<String> allow = new LinkedHashSet<String>();
        for (String[] row : ALLOWLIST) allow.add(row[0]);

        List<String> violations = new ArrayList<String>();
        List<String> scanned = new ArrayList<String>();

        File srcRoot = new File(TestPaths.javaSrcRoot());
        collect(srcRoot, srcRoot, allow, violations, scanned);

        System.out.println("  扫描文件数: " + scanned.size());

        System.out.println();
        System.out.println("-- 1. 单语中文字面量只允许出现在 allowlist 里 --");
        if (violations.isEmpty()) {
            ok("没有未登记的单语中文字面量");
        } else {
            for (String v : violations) System.out.println("    " + v);
            ok("没有未登记的单语中文字面量（实际 " + violations.size() + " 处）", false);
        }

        System.out.println();
        System.out.println("-- 2. allowlist 不得烂掉（改好了就要删条目）--");
        List<String> stale = staleAllowlist(srcRoot, allow);
        if (stale.isEmpty()) {
            ok("allowlist 里没有失效条目");
        } else {
            for (String s : stale) System.out.println("    失效: " + s);
            ok("allowlist 里没有失效条目（实际 " + stale.size() + " 条）", false);
        }

        System.out.println();
        System.out.println("-- 3. 本轮修好的五处必须留在白名单外 --");
        String[] fixed = {
            "io/github/wlmosv_png/wpaforge/audit/MaterialDoctor.java",
            "io/github/wlmosv_png/wpaforge/audit/Hc22000.java",
            "io/github/wlmosv_png/wpaforge/scan/ProbeReport.java",
            "io/github/wlmosv_png/wpaforge/scan/Evidence.java",
            "io/github/wlmosv_png/wpaforge/wps/WpsFacade.java",
            "io/github/wlmosv_png/wpaforge/ui/CrackPhaseView.java",
        };
        for (String f : fixed) {
            ok(f.substring(f.lastIndexOf('/') + 1) + " 不在 allowlist 里", !allow.contains(f));
        }

        System.out.println();
        System.out.println("=== 界面文本双语门禁: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ 扫描

    private static void collect(File dir, File srcRoot, Set<String> allow,
                                List<String> violations, List<String> scanned) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (f.isDirectory()) {
                collect(f, srcRoot, allow, violations, scanned);
                continue;
            }
            String name = f.getName();
            if (!name.endsWith(".java")) continue;
            // 测试类不参与：它们的字符串是断言的期望值，本来就该是中文
            if (name.endsWith("Test.java") || name.endsWith("Probe.java")) continue;

            String rel = relativize(srcRoot, f);
            scanned.add(rel);

            String src;
            try {
                src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                violations.add(rel + "  读取失败: " + e.getClass().getSimpleName());
                continue;
            }
            List<Integer> lines = bareChineseLines(src);
            if (lines.isEmpty()) continue;
            if (allow.contains(rel)) continue;
            for (int ln : lines) {
                violations.add(rel + ":" + ln + "  单语中文字面量未走 L.s 且不在 allowlist");
            }
        }
    }

    /**
     * 找出「裸」中文字面量所在行号。
     *
     * <p>判定：字面量含中文，且
     * <ol>
     *   <li>不在 {@code L.s(} / {@code L.f(} / {@code L.j(} 的实参范围内；</li>
     *   <li>所在行不是三元表达式的一支（三元说明有英文对照）；</li>
     *   <li>不在 {@code if (zh) { ... } else { ... }} 的**任一分支**里
     *       —— 这是本仓库另一种合法的双语写法（两支各写一遍，
     *       适合拼接逻辑不同的场合，例如英文要换语序）。
     *       注意：进了 {@code if (zh)} 分支就算已双语，因为 else 分支
     *       必然存在（没有 else 的话中文会在英文下也出现，那是真 bug，
     *       但那种写法极其罕见，由 {@link #allowlistHygiene} 之外的
     *       代码评审负责，本门禁不猜）。</li>
     * </ol>
     */
    static List<Integer> bareChineseLines(String raw) {
        String src = stripComments(raw);
        List<int[]> lits = literals(src);
        List<int[]> covered = coveredRanges(src);
        List<Integer> out = new ArrayList<Integer>();

        String[] lines = src.split("\n", -1);
        // 两种三元判据取并集：
        //   a) 按行看 ? / : —— 覆盖单行三元（zhR ? "甲" : "乙" 这类变量名不叫 zh 的）
        //   b) 按语句看 zh ? ... : ... —— 覆盖跨几十行的三元（帮助文档那种）
        Set<Integer> ternaryLines = new LinkedHashSet<Integer>();
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (l.indexOf('?') >= 0 || l.indexOf(':') >= 0) ternaryLines.add(i + 1);
        }
        ternaryLines.addAll(zhTernaryStatementLines(src));
        Set<Integer> zhBranchLines = zhBranchLines(lines);

        Set<Integer> hit = new LinkedHashSet<Integer>();
        for (int[] r : lits) {
            String body = src.substring(r[0] + 1, r[1] - 1);
            if (!hasHan(body)) continue;
            boolean inside = false;
            for (int[] c : covered) {
                if (r[0] >= c[0] && r[0] <= c[1]) { inside = true; break; }
            }
            if (inside) continue;
            int ln = 1;
            for (int i = 0; i < r[0]; i++) if (src.charAt(i) == '\n') ln++;
            // 三元：同行或上下 3 行内出现 ? / :，视为有英文对照
            boolean ternary = false;
            for (int d = -3; d <= 3; d++) {
                if (ternaryLines.contains(ln + d)) { ternary = true; break; }
            }
            if (ternary) continue;
            // if (zh) / else 分支内部：已是双语
            if (zhBranchLines.contains(ln)) continue;
            // 同一行或相邻行有成对字面量（中文 + 纯 ASCII 英文）：
            // 这是本仓库第三种合法写法 —— 数组 zh[]/en[] 并行赋值、
            // hasAny(t, "中文", "English")、emptyHintZh/emptyHintEn 相邻赋值这类。
            // 有英文对照就不算漏。
            if (pairedNear(lines, ln)) continue;
            hit.add(ln);
        }
        out.addAll(hit);
        return out;
    }

    /**
     * 该行是否「中英文成对出现」。
     *
     * <p>用于识别本仓库的第三种双语写法：不调 L.s，也不写三元，
     * 而是把中英两串并排放 —— 例如
     * <pre>
     *   "厂商算法（BSSID 派生）", "Vendor algorithms",
     *   hasAny(t, "任务完成，未命中", "finished, no match")
     * </pre>
     * 这种写法有英文对照，只是没走统一入口。本门禁不强制迁移
     * （迁移面太大、风险高于收益），只要求它确实成对存在。
     */
    private static boolean pairedOnLine(String[] lines, int lineNo) {
        if (lineNo < 1 || lineNo > lines.length) return false;
        String l = lines[lineNo - 1];
        List<int[]> lits = literals(l);
        if (lits.size() < 2) return false;
        boolean hasZh = false;
        boolean hasAscii = false;
        for (int[] r : lits) {
            String body = l.substring(r[0] + 1, r[1] - 1);
            if (hasHan(body)) hasZh = true;
            else if (body.length() >= 2 && isMostlyAsciiLetters(body)) hasAscii = true;
        }
        return hasZh && hasAscii;
    }

    /**
     * 该行是否「中英文成对出现」。
     *
     * <p>只认**同一行内**的配对。曾试过放宽到相邻行，结果放太松：
     * 任何一行中文只要挨着一行英文注释/变量名就被判成「已双语」，
     * 七个文件被误判成干净。宁可漏报也不假绿 —— 漏报由 allowlist
     * 的显式登记兜住，假绿没有兜底。
     */
    private static boolean pairedNear(String[] lines, int lineNo) {
        if (pairedOnLine(lines, lineNo)) return true;
        return pairedZhEnField(lines, lineNo);
    }

    /**
     * 该行是否是 {@code xxxZh = "..."} 且紧邻行是 {@code xxxEn = "..."}（或反之）。
     *
     * <p>这是本仓库第四种双语写法：成对的 *_Zh / *_En 字段各占一行。
     * 只在**同一字段名的 Zh/En 版本紧邻**时认，不做任何模糊匹配 ——
     * 否则「一行中文挨着一行英文」就会被误判成已双语。
     */
    private static boolean pairedZhEnField(String[] lines, int lineNo) {
        if (lineNo < 1 || lineNo > lines.length) return false;
        String name = assignedFieldName(lines[lineNo - 1]);
        if (name == null) return false;
        String base;
        String other;
        if (name.endsWith("Zh")) { base = name.substring(0, name.length() - 2); other = base + "En"; }
        else if (name.endsWith("En")) { base = name.substring(0, name.length() - 2); other = base + "Zh"; }
        else return false;
        for (int d = -1; d <= 1; d++) {
            if (d == 0) continue;
            int ln = lineNo + d;
            if (ln < 1 || ln > lines.length) continue;
            if (other.equals(assignedFieldName(lines[ln - 1]))) return true;
        }
        return false;
    }

    /** 该行形如 {@code foo.bar = ...} 或 {@code foo = ...} 时返回字段名，否则 null。 */
    private static String assignedFieldName(String line) {
        int eq = line.indexOf('=');
        if (eq < 0) return null;
        if (line.indexOf("==") >= 0 && line.indexOf("==") < eq) return null;
        String lhs = line.substring(0, eq).trim();
        int dot = lhs.lastIndexOf('.');
        String name = dot >= 0 ? lhs.substring(dot + 1) : lhs;
        if (name.isEmpty()) return null;
        for (int i = 0; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) return null;
        }
        return name;
    }

    private static boolean lineHasHan(String[] lines, int lineNo) {
        if (lineNo < 1 || lineNo > lines.length) return false;
        for (int[] r : literals(lines[lineNo - 1])) {
            if (hasHan(lines[lineNo - 1].substring(r[0] + 1, r[1] - 1))) return true;
        }
        return false;
    }

    private static boolean lineHasEnglishLiteral(String[] lines, int lineNo) {
        if (lineNo < 1 || lineNo > lines.length) return false;
        String l = lines[lineNo - 1];
        for (int[] r : literals(l)) {
            String body = l.substring(r[0] + 1, r[1] - 1);
            if (!hasHan(body) && body.length() >= 2 && isMostlyAsciiLetters(body)) return true;
        }
        return false;
    }

    private static boolean isMostlyAsciiLetters(String s) {
        int letters = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) letters++;
            else if (c > 0x7e) return false;
        }
        return letters >= 2;
    }

    /**
     * 标出「{@code zh ? ... : ...} 语句」覆盖的行号。
     *
     * <p>为什么要按**语句**而不是按行：本仓库有一处 40 行的三元
     * （{@code showWpsHelpDialog} 里 {@code String body = zh ? "1. ..." : "1. ..."}），
     * {@code ?} 在第一行、中文在随后几十行。按行看，那些行「看起来」是裸中文；
     * 按语句看，它整段都在三元的 zh 分支里，早已双语。
     *
     * <p>实现：扫到 {@code ?} 且它的前一个标识符是 {@code zh} 时，
     * 从语句起点记到语句终点（括号深度 0 处的 {@code ;}），整段算已双语。
     * 语句可能跨多行，所以按字符偏移算完再折成行号。
     */
    static Set<Integer> zhTernaryStatementLines(String src) {
        Set<Integer> out = new LinkedHashSet<Integer>();
        int n = src.length();
        // 先按语句切分（括号深度 0 的 ; 为界）
        int stmtStart = 0;
        int depth = 0;
        for (int i = 0; i < n; i++) {
            char c = src.charAt(i);
            if (c == '"') {
                i++;
                while (i < n) {
                    char d = src.charAt(i);
                    if (d == '\\') { i += 2; continue; }
                    if (d == '"') break;
                    i++;
                }
                continue;
            }
            // 只用圆括号计深度：花括号是块界，不是语句界；
            // 若把 { 算进深度，整个方法体里 depth 永不为 0，语句永远切不开。
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ';' && depth == 0) {
                markIfZhTernary(src, stmtStart, i, out);
                stmtStart = i + 1;
            }
        }
        markIfZhTernary(src, stmtStart, n, out);
        return out;
    }

    private static void markIfZhTernary(String src, int from, int to, Set<Integer> out) {
        String seg = src.substring(from, Math.min(to, src.length()));
        int p = seg.indexOf('?');
        boolean isZh = false;
        while (p >= 0) {
            int k = p - 1;
            while (k >= 0 && Character.isWhitespace(seg.charAt(k))) k--;
            int end = k + 1;
            while (k >= 0 && (Character.isJavaIdentifierPart(seg.charAt(k)))) k--;
            String ident = seg.substring(k + 1, end);
            if ("zh".equals(ident)) { isZh = true; break; }
            p = seg.indexOf('?', p + 1);
        }
        if (!isZh) return;
        int firstLine = 1;
        for (int i = 0; i < from && i < src.length(); i++) if (src.charAt(i) == '\n') firstLine++;
        int lastLine = firstLine;
        for (int i = from; i < Math.min(to, src.length()); i++) if (src.charAt(i) == '\n') lastLine++;
        for (int ln = firstLine; ln <= lastLine; ln++) out.add(ln);
    }

    /**
     * 标出 {@code if (zh) {...} else {...}} 覆盖的行号。
     *
     * <p>实现取巧但够用：找到 {@code if (zh)} / {@code if (!zh)} / {@code if (zh == ...)}
     * 这类判定行，从该行起按花括号配对扫到块结束；如果紧跟着 {@code else}，
     * 把 else 块也算进来。只处理显式带花括号的写法（本仓库全是这种）。
     */
    static Set<Integer> zhBranchLines(String[] lines) {
        Set<Integer> out = new LinkedHashSet<Integer>();
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (!isZhCondLine(l)) continue;
            int end = blockEnd(lines, i);
            if (end < 0) continue;
            for (int k = i; k <= end; k++) out.add(k + 1);
            // 紧接着的 else
            int nxt = end + 1;
            while (nxt < lines.length && lines[nxt].trim().isEmpty()) nxt++;
            if (nxt < lines.length && lines[nxt].trim().startsWith("else")) {
                int eEnd = blockEnd(lines, nxt);
                if (eEnd > 0) for (int k = nxt; k <= eEnd; k++) out.add(k + 1);
            }
        }
        return out;
    }

    private static boolean isZhCondLine(String l) {
        String t = l.trim();
        if (!t.startsWith("if")) return false;
        int p = t.indexOf('(');
        if (p < 0) return false;
        String cond = t.substring(p + 1);
        // 只认纯 zh / !zh / zh == true 这类，避免把 if (zhCount > 0) 当成语言判定
        return cond.startsWith("zh)") || cond.startsWith("!zh)")
                || cond.startsWith("zh ==") || cond.startsWith("zh !=")
                || cond.startsWith("zh &&") || cond.startsWith("zh ||");
    }

    /** 从 startLine 起找配对花括号的结束行；找不到返回 -1。 */
    private static int blockEnd(String[] lines, int startLine) {
        int depth = 0;
        boolean opened = false;
        for (int i = startLine; i < lines.length; i++) {
            String l = lines[i];
            for (int k = 0; k < l.length(); k++) {
                char c = l.charAt(k);
                if (c == '{') { depth++; opened = true; }
                else if (c == '}') {
                    depth--;
                    if (opened && depth == 0) return i;
                }
            }
        }
        return -1;
    }

    private static List<String> staleAllowlist(File srcRoot, Set<String> allow) {
        List<String> stale = new ArrayList<String>();
        for (String rel : allow) {
            File f = new File(srcRoot, rel);
            if (!f.isFile()) { stale.add(rel + "（文件不存在）"); continue; }
            String src;
            try {
                src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                stale.add(rel + "（读取失败）");
                continue;
            }
            if (bareChineseLines(src).isEmpty()) {
                stale.add(rel + "（已经没有裸中文字面量，删掉这条 allowlist）");
            }
        }
        return stale;
    }

    // ------------------------------------------------------------------ 词法

    /** 把注释替换成等长空白（保留换行），避免注释里的中文被当成字面量。 */
    static String stripComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                int j = s.indexOf('\n', i);
                if (j < 0) j = n;
                for (int k = i; k < j; k++) out.append(' ');
                i = j;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int j = s.indexOf("*/", i + 2);
                j = j < 0 ? n : j + 2;
                for (int k = i; k < j; k++) out.append(s.charAt(k) == '\n' ? '\n' : ' ');
                i = j;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** 所有字符串字面量的 [起, 止) 区间（含引号）。 */
    static List<int[]> literals(String s) {
        List<int[]> out = new ArrayList<int[]>();
        int i = 0;
        int n = s.length();
        while (i < n) {
            if (s.charAt(i) == '"') {
                int j = i + 1;
                while (j < n) {
                    char c = s.charAt(j);
                    if (c == '\\') { j += 2; continue; }
                    if (c == '"') break;
                    j++;
                }
                out.add(new int[]{i, Math.min(j + 1, n)});
                i = j + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    /** {@code L.s(} / {@code L.f(} / {@code L.j(} 的实参括号区间。 */
    static List<int[]> coveredRanges(String s) {
        List<int[]> out = new ArrayList<int[]>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            if (s.startsWith("L.s(", i) || s.startsWith("L.f(", i) || s.startsWith("L.j(", i)) {
                int st = i + 3;              // '('
                int depth = 0;
                int k = st;
                while (k < n) {
                    char c = s.charAt(k);
                    if (c == '(') depth++;
                    else if (c == ')') {
                        depth--;
                        if (depth == 0) break;
                    } else if (c == '"') {
                        k++;
                        while (k < n) {
                            char d = s.charAt(k);
                            if (d == '\\') { k += 2; continue; }
                            if (d == '"') break;
                            k++;
                        }
                    }
                    k++;
                }
                out.add(new int[]{st, Math.min(k, n)});
                i = k + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    static boolean hasHan(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff') return true;
        }
        return false;
    }

    private static String relativize(File root, File f) {
        String r = root.getAbsolutePath();
        String a = f.getAbsolutePath();
        if (a.startsWith(r)) {
            a = a.substring(r.length());
            if (a.startsWith("/")) a = a.substring(1);
        }
        return a.replace(File.separatorChar, '/');
    }

    // ------------------------------------------------------------------ 断言

    private static void ok(String name) { ok(name, true); }

    private static void ok(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name); }
    }
}
