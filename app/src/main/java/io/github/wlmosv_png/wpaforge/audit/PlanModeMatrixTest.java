package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.TestPaths;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 「多字典计划 vs 单字典」模式判据的状态矩阵（1.9.111）。
 *
 * <h3>它防的是什么事故</h3>
 * 2026-12-20 真机：用户跑过多字典计划、计划进入终态（STOPPED），
 * 之后点破解页的字典行想换字典 —— **直接进了「管理计划顺序」**。
 * 而页面上那一行显示的却是单本字典的名字，两边对不上。
 *
 * <p>根因是三处判据不同源：
 * <ul>
 *   <li>显示（{@code updateConnectDict}）：{@code usePlanMode && !plan.state.isTerminal()}；</li>
 *   <li>点击（{@code connectDictView}）：**裸** {@code usePlanMode}；</li>
 *   <li>模式标签（{@code currentMode}）：{@code usePlanMode && filePlan() != null}，
 *       同样**不看终态**。</li>
 * </ul>
 * {@code usePlanMode} 一旦置 true，计划跑完后没有任何地方清零 ——
 * 于是「已结束的计划」永远占据着入口。
 *
 * <h3>本测试怎么钉</h3>
 * 不去跑 Android UI（跑不起来），而是：
 * <ol>
 *   <li>用 {@link DictPlan} 真实状态枚举验证「终态」口径；</li>
 *   <li>扫源码，要求三处判据都经过 {@code planModeActive()}，
 *       且不允许再出现裸 {@code usePlanMode} 决定去向的写法。</li>
 * </ol>
 */
public class PlanModeMatrixTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "  " + detail); }
    }

    private static void ok(String name, boolean cond) {
        ok(name, cond, "");
    }

    private static int countOf(String hay, String needle) {
        int c = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { c++; i += needle.length(); }
        return c;
    }

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaSrcRoot() + rel)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 剥掉注释。
     *
     * <p>源码扫描比较「有没有这个写法」时必须先剥注释 —— 否则文档里写的
     * 反例（比如本节解释「旧实现是 if (usePlanMode) ...」）会被当成真代码。
     * 本文件的所有断言都是「不该出现某种写法」，不剥注释会**假红**。
     */
    private static String stripComments(String src) {
        if (src == null) return "";
        StringBuilder out = new StringBuilder(src.length());
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String code(String rel) {
        return stripComments(read(rel));
    }

    public static void main(String[] a) {
        System.out.println("=== 计划模式 vs 单字典：状态矩阵 ===");

        // ── 1. 终态口径（这是修复的核心依据）──────────────────────────
        System.out.println("-- 1. 什么算「已终结」--");
        ok("STOPPED 是终态（用户停止 → 计划不再动）",
                DictPlan.State.STOPPED.isTerminal(), "");
        ok("DONE_MISS 是终态（全部跑完未命中）",
                DictPlan.State.DONE_MISS.isTerminal(), "");
        ok("DONE_HIT 是终态（命中即终止）",
                DictPlan.State.DONE_HIT.isTerminal(), "");

        ok("IDLE 不是终态（还没开始）", !DictPlan.State.IDLE.isTerminal(), "");
        ok("RUNNING 不是终态", !DictPlan.State.RUNNING.isTerminal(), "");
        ok("PAUSED 不是终态（可继续）", !DictPlan.State.PAUSED.isTerminal(), "");
        /* 这两条要特别确认：ERROR / BLOCKED 表示「跑不动了但还能救」，
         * 用户点字典仍应进管理页（那里能看原因、重置、清理）。
         * 如果把它们算终态，用户就没法从破解页处理异常计划了。 */
        ok("ERROR 不是终态（出错但可重置/重跑）", !DictPlan.State.ERROR.isTerminal(), "");
        ok("BLOCKED 不是终态（通道阻塞但可恢复）", !DictPlan.State.BLOCKED.isTerminal(), "");

        // ── 2. 源码接线：三处判据必须同源 ──────────────────────────────
        System.out.println("-- 2. 显示 / 点击 / 模式标签同源 --");
        String ma = code("io/github/wlmosv_png/wpaforge/MainActivity.java");
        ok("MainActivity 可读", !ma.isEmpty(), "");

        ok("存在唯一判据 planModeActive()",
                ma.contains("private boolean planModeActive()"), "缺少单一判据");
        ok("planModeActive 要求未终结",
                ma.contains("!fp.state.isTerminal()"),
                "不看终态 → 已结束的计划仍占据入口");
        ok("planModeActive 要求有计划文件",
                ma.contains("io.github.wlmosv_png.wpaforge.audit.DictPlan fp = filePlan();"),
                "不看文件 → 计划被删后仍以为在计划模式");

        ok("currentMode 走 planModeActive",
                ma.contains("if (planModeActive()) return \"MULTI\";"),
                "模式标签可能与点击不同源");

        /* 1.9.112：字典行的点击**不再分流**。
         *
         * 1.9.111 把它改成「按 planModeActive 分流进计划管理页」，解决了
         * 「显示单字典、点进去是多字典」，但用户第二轮反馈说明语义仍错：
         * 他要的是「点字典 = 选字典」，不是「点字典 = 管理计划」。
         * 入口一旦被劫持，用户就得在两个概念之间来回猜。 */
        ok("字典行点击不分流：永远进字典选择",
                ma.contains("connectDictView.setOnClickListener(v -> showDictSource());"),
                "又回到「点字典进计划页」的劫持");

        ok("字典行点击不再用裸 usePlanMode 决定去向",
                !ma.contains("if (usePlanMode) showPlanManager();"),
                "这就是 2026-12-20 事故的写法");

        /* 同一套判据也必须管到**启动**，否则「停止后跑不了单字典」——
         * 界面上是单字典，点开始却弹「计划已结束」。 */
        ok("启动分流走 planModeActive",
                ma.contains("if (planModeActive()) {\n            startConnectAfterGuards();"),
                "终态计划会让单字典点开始弹「计划已结束」");
        ok("入队时取哪份计划也走 planModeActive",
                ma.contains("planModeActive() ? filePlan() : null"),
                "裸 usePlanMode → 停止后仍拿终态计划入队");
        /* 1.9.114：参数行改走 runningMode()（队列真相）。
         *
         * 改法说明（这是本仓第 4 次踩同一个坑）：
         * 前三条断言都钉了**具体函数名**，于是每次重构正确实现都要改测试 ——
         * 而 1.9.111 那次更糟，断言钉住的正是错误实现，bug 出现了门禁却是绿的。
         *
         * 所以这里不再钉「必须调 planModeActive」，而是钉**语义**：
         *   ① 参数行必须用「现在跑什么」那个判据；
         *   ② 它不能自己另起一套（不许单独用 planModeActive / 裸 usePlanMode）。
         * 换句话说：钉「几处必须说同一件事」，而不是「必须调哪个函数」。 */
        ok("运行参数行用「现在跑什么」判据（runningMode）",
                ma.contains("String mode = RUN_PLAN.equals(runningMode())"),
                "单字典在跑，参数行却写着「计划」");
        ok("参数行不另起一套判据",
                !ma.contains("String mode = planModeActive()")
                        && !ma.contains("String mode = usePlanMode ?"),
                "三处各判一次 → 迟早各说各话");
        ok("字典行 / 状态行 / 参数行共用同一个判据",
                countOf(ma, "RUN_PLAN.equals(runningMode())") >= 3,
                "少于 3 处说明还有一层自己判了一遍");
        ok("单字典可用性预检走 planModeActive",
                ma.contains("!planModeActive() && currentDictPath != null"),
                "终态计划时跳过预检 → 拿坏字典就开跑");

        ok("显示端（updateConnectDict）也要求非终态",
                ma.contains("!lp.state.isTerminal()"),
                "显示与点击口径必须一致");

        // ── 3. 终态计划仍有入口（修 bug 不能把功能弄丢）────────────────
        System.out.println("-- 3. 修 bug 不能丢掉「查看/清理旧计划」的能力 --");
        /* 1.9.112：状态行回归**纯信息**。
         *
         * 1.9.111 给它绑了条件点击（只有终态计划时才响应），想给旧计划留个出口 ——
         * 结果用户又点进了管理页，于是有了第二轮「怎么老是跳到那里去」。
         * 出口改到字典页里一行**写着名字**的地方，不再靠隐形点击。 */
        ok("dictStatus 不绑点击（状态行回归纯信息）",
                !ma.contains("dictStatus.setOnClickListener"),
                "又一次把状态行做成隐形入口");
        ok("旧计划的出口是字典页里一行明码",
                ma.contains("多字典计划（按顺序接力）"),
                "入口被拿掉了，却没给新的地方");
        ok("计划三态如实显示（没建过 / 已结束 / 在跑）",
                ma.contains("还没建。把几本字典排成一个顺序")
                        && ma.contains("点进去可查看")
                        && ma.contains("在跑：第 %d/%d 本"),
                "把「上一次跑过的计划」当成「现在要跑的计划」");
        ok("存在 planOnDisk() 专门回答「盘上有没有计划」",
                ma.contains("private io.github.wlmosv_png.wpaforge.audit.DictPlan planOnDisk()"),
                "缺少「含终态」的查询");
        ok("状态行会提示上一份计划已结束",
                ma.contains("上一份多字典计划已结束"),
                "用户找不到那份旧计划");

        // ── 4. 运行中的计划依旧受保护 ───────────────────────────────────
        System.out.println("-- 4. 计划运行中仍然不能被换掉 --");
        ok("管理页有「执行中禁改」保护",
                ma.contains("计划正在执行，暂不能调整顺序") || ma.contains("if (executing) {"),
                "运行中可改顺序 → 任务错位");

        // ── 5. 判据是「读」而不是「改」──────────────────────────────────
        System.out.println("-- 5. 判据函数不得带副作用 --");
        int defIdx = ma.indexOf("private boolean planModeActive()");
        int endIdx = defIdx >= 0 ? ma.indexOf("\n    }", defIdx) : -1;
        String body = defIdx >= 0 && endIdx > defIdx ? ma.substring(defIdx, endIdx) : "";
        ok("planModeActive 内不修改 usePlanMode",
                !body.isEmpty() && !body.contains("usePlanMode ="), "判据函数带副作用很危险");
        ok("planModeActive 内不写盘",
                !body.contains("save("), "判据函数不该有 IO 副作用");

        System.out.println();
        System.out.println("=== PlanModeMatrixTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
