package io.github.wlmosv_png.wpaforge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 死代码治理回归（P1-7，2026-12-03）。
 *
 * <h3>被治理的是什么</h3>
 * 审计实测：{@code smartSortEnabled} / {@code targetDictEnabled} 两个字段
 * 声明处就 {@code = false}，<b>全仓再无任何赋值点</b>；对应开关 UI 早在
 * {@code e639cbc} 就被移除；{@code updateSmartToggle()} /
 * {@code updateTargetDictToggle()} 从未被调用。
 *
 * <p>后果链：
 * <pre>
 *   enqueue(..., targetDictEnabled=false, smartSortEnabled=false, ...)
 *     → Task.useTargetDict = false, Task.useSmartSort = false
 *     → CrackService:1210  if (task.useTargetDict) { ... }   不执行
 *     → CrackService:1231  if (task.useSmartSort)   { ... }   不执行
 * </pre>
 *
 * <h3>为什么用源码守卫而不是行为测试</h3>
 * 「某字段不再存在」这件事无法通过调用它来验证（那正是要禁止的）。
 * 所以这里读源码做静态守卫 —— 这也是仓库既有的做法
 * （{@code SettingsPageAuditTest} / {@code AuditPageLayoutTest} 都这么干）。
 *
 * <h3>保留了什么，为什么</h3>
 * <ul>
 *   <li>{@code Task.useTargetDict} / {@code Task.useSmartSort} <b>保留</b>：
 *       老任务的 JSON 里可能写着 {@code true}（{@code TaskQueue:419} 的
 *       {@code optBoolean(..., false)}），那是它们唯一的执行路径。
 *       删掉会让老任务静默改变行为 —— 违反「不擅自清空用户数据」。</li>
 *   <li>{@code SmartSorter} 整个类 <b>保留</b>：它是通用的候选重排组件，
 *       有独立测试覆盖（{@code SortTest} / {@code SortChainAuditTest} /
 *       {@code SeedDeriveTest}），且本轮还在修它的弱片段权重。
 *       「生产路径暂不启用」不等于「组件该删」。</li>
 *   <li>{@code CrackService} 的两个 {@code if} 分支 <b>保留</b>：
 *       它们服务于上面的老任务兼容路径。</li>
 * </ul>
 */
public class DeadCodeGovernanceTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaPkgDir(), rel)), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 去掉行注释与块注释，避免"注释里提到"被当成"代码里还在用"。 */
    private static String stripComments(String src) {
        if (src == null) return null;
        StringBuilder sb = new StringBuilder(src.length());
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i += 2;
            } else if (c == '"') {
                sb.append(c); i++;
                while (i < n) {
                    char d = src.charAt(i);
                    sb.append(d);
                    if (d == '\\' && i + 1 < n) { sb.append(src.charAt(i + 1)); i += 2; continue; }
                    i++;
                    if (d == '"') break;
                }
            } else {
                sb.append(c); i++;
            }
        }
        return sb.toString();
    }

    public static void main(String[] a) {
        String ma = read("MainActivity.java");
        String svc = read("CrackService.java");
        String tq = read("audit/TaskQueue.java");
        String sorter = read("audit/SmartSorter.java");

        ok("MainActivity 可读", ma != null, "");
        ok("CrackService 可读", svc != null, "");
        ok("TaskQueue 可读", tq != null, "");
        ok("SmartSorter 可读", sorter != null, "");

        String maCode = stripComments(ma);
        String svcCode = stripComments(svc);
        String tqCode = stripComments(tq);

        System.out.println("== 1. 死字段已删除（代码里，不含注释）==");
        {
            ok("MainActivity 代码里没有 smartSortEnabled",
                    maCode != null && !maCode.contains("smartSortEnabled"), "");
            ok("MainActivity 代码里没有 targetDictEnabled",
                    maCode != null && !maCode.contains("targetDictEnabled"), "");
            ok("MainActivity 代码里没有 smartToggle 字段",
                    maCode != null && !maCode.contains("smartToggle"), "");
            ok("MainActivity 代码里没有 targetDictToggle 字段",
                    maCode != null && !maCode.contains("targetDictToggle"), "");
        }

        System.out.println("== 2. 死方法已删除 ==");
        {
            ok("没有 updateSmartToggle()",
                    maCode != null && !maCode.contains("updateSmartToggle"), "");
            ok("没有 updateTargetDictToggle()",
                    maCode != null && !maCode.contains("updateTargetDictToggle"), "");
        }

        System.out.println("== 3. enqueue 实参改成字面量 false ==");
        {
            // 找 enqueue(...) 那一段的实参
            boolean literal = maCode != null
                    && maCode.contains("false, false, Prefs.mode(this)");
            ok("enqueue 传字面量 false, false", literal, "");
            ok("不再有「恒 false 字段当实参」的写法",
                    maCode != null && !maCode.contains("targetDictEnabled, smartSortEnabled"), "");
        }

        System.out.println("== 4. 永不打印的日志已删 ==");
        {
            ok("没有「智能排序: 开」这类永不触发的日志",
                    maCode != null && !maCode.contains("\"智能排序: 开\""), "");
            ok("没有「目标派生: 开」这类永不触发的日志",
                    maCode != null && !maCode.contains("\"目标派生: 开\""), "");
        }

        System.out.println("== 5. 老任务兼容路径**必须保留** ==");
        {
            ok("Task 仍有 useTargetDict 字段",
                    tqCode != null && tqCode.contains("useTargetDict"), "");
            ok("Task 仍有 useSmartSort 字段",
                    tqCode != null && tqCode.contains("useSmartSort"), "");
            ok("TaskQueue 反序列化仍读 useTargetDict",
                    tqCode != null && tqCode.contains("optBoolean(\"useTargetDict\""), "");
            ok("TaskQueue 反序列化仍读 useSmartSort",
                    tqCode != null && tqCode.contains("optBoolean(\"useSmartSort\""), "");
            ok("CrackService 仍有 useTargetDict 分支（老任务用）",
                    svcCode != null && svcCode.contains("if (task.useTargetDict)"), "");
            ok("CrackService 仍有 useSmartSort 分支（老任务用）",
                    svcCode != null && svcCode.contains("if (task.useSmartSort)"), "");
        }

        System.out.println("== 6. SmartSorter 组件保留（通用能力，不因未启用而删）==");
        {
            ok("SmartSorter 类仍存在", sorter != null && sorter.contains("class SmartSorter"), "");
            ok("SmartSorter.prioritize 仍在",
                    sorter != null && sorter.contains("public static List<Candidate> prioritize"), "");
            ok("SmartSorter 仍有 describe（界面说明用）",
                    sorter != null && sorter.contains("public static String describe"), "");
        }

        System.out.println("== 7. 新任务的行为是确定的：不排序、不注入 ==");
        {
            // 这是「诚实」的核心：新任务一定走桶序，一定不执行期注入。
            // 老任务可能还是 true —— 那是兼容，不是新行为。
            ok("enqueue 处有注释说明为什么传 false",
                    ma != null && ma.contains("useTargetDict / useSmartSort 传 false"), "");
            ok("字段删除处有注释说明后果链",
                    ma != null && ma.contains("从来没生效过"), "");
        }

        System.out.println("== 8. 没有留下「声明了但全仓无人读写」的 boolean 字段 ==");
        {
            /* 真正该防的是「声明后既没赋值也没读取」。
             * 光数字段个数没有意义（MainActivity 本来就有 20+ 个正常状态位）。
             * 这里对每个 private boolean 字段做一次全仓引用计数：
             * 声明行 1 次 + 任何读写，总共必须 > 1。 */
            java.util.List<String> dead = new java.util.ArrayList<>();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("private\\s+boolean\\s+(\\w+)\\s*(=|;)")
                    .matcher(maCode == null ? "" : maCode);
            while (m.find()) {
                String name = m.group(1);
                int uses = countWord(maCode, name);
                // 只有声明处 1 次 → 死字段
                if (uses <= 1) dead.add(name);
            }
            ok("MainActivity 没有「只有声明、无读写」的 boolean 字段",
                    dead.isEmpty(), "" + dead);
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖: MainActivity / CrackService / TaskQueue / SmartSorter 源码守卫");
        System.out.println("   保留: Task.useTargetDict / Task.useSmartSort / SmartSorter 类 / 两个 if 分支");
        System.out.println("   删除: 2 字段 + 2 死方法 + 2 行永不打印日志 + 2 处置 null");
        if (fail > 0) System.exit(1);
    }

    /** 按词边界统计出现次数（避免 flag 命中 flagXxx）。 */
    private static int countWord(String s, String word) {
        if (s == null || word == null || word.isEmpty()) return 0;
        int n = 0, i = 0;
        while (true) {
            i = s.indexOf(word, i);
            if (i < 0) break;
            boolean leftOk = i == 0 || !Character.isJavaIdentifierPart(s.charAt(i - 1));
            int end = i + word.length();
            boolean rightOk = end >= s.length() || !Character.isJavaIdentifierPart(s.charAt(end));
            if (leftOk && rightOk) n++;
            i = end;
        }
        return n;
    }

    private static int countOf(String s, String sub) {
        if (s == null) return 0;
        int n = 0, i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) { n++; i += sub.length(); }
        return n;
    }
}
