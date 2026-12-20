package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 破解页「动作级」回归（1.9.115）—— 2026-12-20 在虚拟屏逐项操作后抓到的 5 个 bug。
 *
 * <h3>怎么测出来的</h3>
 * 在虚拟屏把破解页每个可点元素都点一遍：目标卡、说明、字典行、线索、派生、
 * 选文件、内置生成器、多字典计划、三个按钮、四个日志 chip、队列卡。
 *
 * <h3>共同根因</h3>
 * 五个里有四个是同一句话：<b>「本目标的状态」被写成了「全队列的状态」</b>。
 * <ul>
 *   <li>切到一条任务都没有的网络，字典行仍写「已暂停 · 别的网络的字典 7/1944」；</li>
 *   <li>进度卡仍显示那个网络的 0.36%；</li>
 *   <li>「开始破解」因为别处有暂停任务而永久禁用；</li>
 *   <li>日志空态提示永远写「点「全部」查看」，而「全部」按设计不显示那些行。</li>
 * </ul>
 * 第五个是终态不收敛：计划「已结束」+ 成员「已暂停」同时出现。
 */
public class CrackPageActionAuditTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static void ok(String name, boolean cond) { ok(name, cond, ""); }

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
        try {
            return stripComments(new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaSrcRoot() + rel)), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "";
        }
    }

    private static String body(String src, String signature) {
        int i = src.indexOf(signature);
        if (i < 0) return "";
        int j = src.length();
        for (String stop : new String[]{"\n    private ", "\n    public ", "\n    /**"}) {
            int k = src.indexOf(stop, i + signature.length());
            if (k > 0 && k < j) j = k;
        }
        return src.substring(i, j);
    }

    public static void main(String[] a) {
        System.out.println("=== 破解页动作级回归 ===");

        String ma = code("io/github/wlmosv_png/wpaforge/MainActivity.java");
        String dp = code("io/github/wlmosv_png/wpaforge/audit/DictPlan.java");
        String cs = code("io/github/wlmosv_png/wpaforge/CrackService.java");
        ok("源码可读", !ma.isEmpty() && !dp.isEmpty() && !cs.isEmpty());

        // ── BUG-1 显示层串目标 ───────────────────────────────────────
        System.out.println("-- BUG-1 切目标后显示别的网络的任务 --");
        ok("liveQueueTask 只保留一份实现（委托按目标版本）",
                body(ma, "private TaskQueue.Task liveQueueTask()")
                        .contains("liveQueueTaskForTarget(currentTargetKey())"),
                "自己再遍历一遍整条队列 → 切目标后串台");
        ok("liveQueueTask 自己不再遍历 queueCache",
                !body(ma, "private TaskQueue.Task liveQueueTask()").contains("for (TaskQueue.Task t"),
                "两处各遍历一次 = 两个真相");
        ok("进度卡取任务也按目标",
                body(ma, "private io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task "
                        + "runningTaskForProgress()")
                        .contains("liveQueueTaskForTarget(currentTargetKey())"),
                "进度卡显示别的网络的 0.36%");

        // ── BUG-2 开始按钮被别的目标禁用 ────────────────────────────
        System.out.println("-- BUG-2 「开始」被别的目标的暂停任务禁用 --");
        String sb = body(ma, "private void syncButtons()");
        ok("syncButtons 用本目标状态", sb.contains("targetQueueState()"),
                "遍历全队列 → 别处暂停就禁用开始");
        ok("syncButtons 不再自己遍历 queueCache",
                !sb.contains("for (TaskQueue.Task t : queueCache)"),
                "判据必须只有一个来源");
        ok("「开始」只在本目标 RUNNING 时禁用",
                sb.contains("setActionEnabled(startBtn, !running, ON_ACCENT)"),
                "暂停时也该能点「开始」（用当前字典重跑）");
        ok("本目标状态判据按目标过滤",
                body(ma, "private TaskQueue.State targetQueueState()")
                        .contains("TriedSet\n                            .targetKey(t.bssid, t.ssid)")
                        || body(ma, "private TaskQueue.State targetQueueState()")
                                .contains(".targetKey(t.bssid, t.ssid)"));
        ok("日志空态状态也按目标",
                body(ma, "private TaskQueue.State currentQueueState()")
                        .contains("targetQueueState()"));

        // ── BUG-3 空态文案死循环 ────────────────────────────────────
        System.out.println("-- BUG-3 提示让人点「全部」，而「全部」不显示那些行 --");
        ok("空态文案由筛选态推导",
                ma.contains("filterEmptyHint(streamLines.size())"),
                "硬编码「点全部查看」→ 点了没反应，提示还在劝他点");
        String feh = body(ma, "private String filterEmptyHint(int total)");
        ok("关键态指向「全部」或「详情」（按实际有没有内容）",
                feh.contains("countVisible(false, streamDetailMode)"),
                "不判断就指路 = 指错路");
        ok("全部态指向「详情」",
                feh.contains("点「详情」"),
                "全部不含 DETAIL，不指向详情用户就永远看不到");
        ok("与 LogFilter.visible 同一条规则",
                ma.contains("private int countVisible(boolean keyOnly, boolean detail)")
                        && ma.contains("io.github.wlmosv_png.wpaforge.ui.LogFilter\n"
                                + "                    .visible(l.kind, keyOnly, detail)")
                        || ma.contains(".visible(l.kind, keyOnly, detail)"),
                "两处各判一次 → 迟早不一致");
        ok("不再硬编码「已按「关键」筛选」",
                !ma.contains("\"已按「关键」筛选\\n共 \"" + " + streamLines.size()"),
                "那句话在全部态下是说谎");

        // ── BUG-4 计划终态不收敛成员 ────────────────────────────────
        System.out.println("-- BUG-4 计划「已结束」+ 成员「已暂停」 --");
        ok("DictPlan 有 settleMembers", dp.contains("public int settleMembers()"));
        ok("进入终态时立刻收敛", dp.contains("if (state.isTerminal()) settleMembers();"));
        ok("已是终态再 apply 也收敛（幂等）",
                body(dp, "public Step apply(Outcome out)")
                        .indexOf("settleMembers()") > 0,
                "两道「终态即返回」会吞掉收敛");
        ok("planStop 已终态时也收敛",
                body(cs, "private void planStop()").contains("p.settleMembers()"),
                "先暂停再停止的残留永远修不掉");

        // ── BUG-6 换目标后进度卡/计划行/按钮没重画 ───────────────────
        System.out.println("-- BUG-6 换目标后只刷了一半 --");
        String rui = body(ma, "private void refreshAllTargetDependentUi()");
        ok("换目标后的刷新收敛成一个方法", !rui.isEmpty());
        for (String need : new String[]{
                "updateTargetLabel()", "updateConnectDict()", "updateDictStatus()",
                "refreshPlanLine()", "updateConnectMode()", "renderProgressCardState()",
                "syncButtons()", "renderQueue()", "syncProgressModel(0)"}) {
            ok("  包含 " + need, rui.contains(need), "漏了它就是一个可见 bug");
        }
        ok("onTargetPicked 调用它而不是手写清单",
                body(ma, "private void onTargetPicked(").contains("refreshAllTargetDependentUi();"),
                "手写清单 = 每加一个显示就多一个漏点");

        // ── BUG-7 进度模型跨目标泄漏 ────────────────────────────────
        System.out.println("-- BUG-7 进度数字是上一个目标的 --");
        String spm = body(ma, "private void syncProgressModel(");
        ok("进度模型记了归属目标", ma.contains("private String pgModelTargetKey"));
        ok("目标变了整体归零",
                spm.contains("!key.equals(pgModelTargetKey)")
                        && spm.contains("pgExec = 0")
                        && spm.contains("pgDictSize = 0"),
                "切到零任务的目标仍显示「已试 7 / 1,944」");

        // ── BUG-5 状态行脏字符 ──────────────────────────────────────
        System.out.println("-- BUG-5 状态行挂着一个全角空格 --");
        ok("staleNote 不再以全角空格开头",
                !ma.contains("L.s(\"　\\n上一份多字典计划已结束（\""),
                "和上一段拼起来就是「…停止　」");

        System.out.println();
        System.out.println("=== CrackPageActionAuditTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
