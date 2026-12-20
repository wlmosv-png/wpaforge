package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 「换跑法」的交接契约（1.9.114）。
 *
 * <h3>用户报的问题</h3>
 * <pre>
 *   用户选择多字典跑了一会不想跑了，直接暂停，然后换成派生或者别的字典类型，
 *   该怎么设计呀？难道只有停止才管用吗？感觉一点也不好。
 * </pre>
 *
 * <h3>旧设计的病根</h3>
 * 「执行方式」被做成一个<input>开关</input>（{@code usePlanMode}），而不是
 * 「这次要跑什么」的声明。于是：
 * <ol>
 *   <li>换字典只是把开关置 false，队列里那条 PAUSED 计划任务原样留着；</li>
 *   <li>同一个目标上并存两种跑法：「继续」跑旧的、「开始」跑新的；</li>
 *   <li>用户必须先点「停止」把旧任务清掉，才有一条清晰的路。</li>
 * </ol>
 *
 * <h3>新契约（本测试钉的就是它）</h3>
 * <ul>
 *   <li><b>一个目标同一时刻只有一种跑法</b>：换跑法 = 旧跑法的待办作废 + 新跑法接管；</li>
 *   <li><b>选择动作只在「真正应用」时才交接</b>：打开对话框、派生失败、用户取消
 *       都不得产生任何副作用；</li>
 *   <li><b>「现在跑什么」与「下次跑什么」是两个问题</b>：
 *       {@code runningMode()} 回答前者（队列优先），{@code planModeActive()}
 *       回答后者（用户选择）；</li>
 *   <li><b>进度不白费</b>：已试记录按目标键存，换字典不碰它。</li>
 * </ul>
 */
public class PlanSwitchHandoverTest {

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

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaSrcRoot() + rel)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static String code(String rel) { return stripComments(read(rel)); }

    /** 取某方法的方法体（从签名到下一个 private/public 方法或注释块开始）。 */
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
        System.out.println("=== 换跑法：交接契约 ===");

        String ma = code("io/github/wlmosv_png/wpaforge/MainActivity.java");
        String tq = code("io/github/wlmosv_png/wpaforge/audit/TaskQueue.java");
        ok("源码可读", !ma.isEmpty() && !tq.isEmpty());

        // ── 1. 一个目标同一时刻只有一种跑法 ───────────────────────────
        System.out.println("-- 1. 换跑法 = 交接，不是开关 --");
        ok("TaskQueue 有「作废本目标全部活动任务」",
                tq.contains("public static int stopAllLiveTasksForTarget(Context ctx, String targetKey)"),
                "没有它就只能作废单字典那一半，计划任务永远留着");
        ok("它按目标过滤（不误伤别的网络）",
                tq.contains("if (!targetKey.equals(TriedSet.targetKey(t.bssid, t.ssid))) continue;"),
                "全队列一把抓会把别目标的待办也停掉");
        ok("它只置 STOPPED、不删条目",
                body(tq, "public static int stopAllLiveTasksForTarget").contains("t.state = State.STOPPED;"),
                "删掉就失去可追溯性");

        String adopt = body(ma, "private void adoptSingleDictMode(String newName)");
        ok("存在 adoptSingleDictMode（换跑法唯一收口）", !adopt.isEmpty());
        ok("它先声明「下次跑单字典」", adopt.contains("setPlanModeFlag(false);"));
        ok("它作废本目标旧跑法的待办",
                adopt.contains("TaskQueue.stopAllLiveTasksForTarget(this, key)"),
                "不作废 → 「继续」仍指着另一本字典");
        ok("RUNNING 时先让引擎收尾再动作",
                adopt.indexOf("svc.stopAll()") > 0
                        && adopt.indexOf("svc.stopAll()") < adopt.indexOf("stopAllLiveTasksForTarget"),
                "直接改状态会与 worker 抢，它下一条候选又写回去");

        // ── 2. 选择动作只在真正应用时才交接 ───────────────────────────
        System.out.println("-- 2. 选择动作不得有前置副作用 --");
        for (String sig : new String[]{
                "private void showSeedDialog() {",
                "private void deriveFromTarget(final boolean toAudit) {",
                "private void buildGenericDict(final boolean toAudit) {",
                "private void deriveForSsid(final String ssid) {"}) {
            String b = body(ma, sig);
            ok("「" + sig.substring(13, Math.min(sig.length() - 2, 40)) + "」开头不切跑法",
                    !b.isEmpty() && !b.contains("setPlanModeFlag(false)"),
                    "打开对话框/派生失败也会把跑法切掉");
        }
        ok("loadDictFile 也不前置切跑法",
                !body(ma, "private void loadDictFile(").contains("setPlanModeFlag(false)"),
                "读盘可能失败，用户选的还可能就是计划里那一本");

        // ── 3. 用户换字典的统一入口 ───────────────────────────────────
        System.out.println("-- 3. 用户换字典走唯一入口 --");
        String aud = body(ma, "private void applyUserDict(");
        ok("存在 applyUserDict", !aud.isEmpty());
        ok("它**先交接、后应用**",
                aud.indexOf("adoptSingleDictMode(") > 0
                        && aud.indexOf("adoptSingleDictMode(") < aud.indexOf("applyDict("),
                "反过来 applyDict 会先弹「继续仍跑旧的」，那句信息随即失效");
        ok("被拒（条数/指纹不自洽）时不报「已换成」",
                aud.contains("if (dictEpoch == before) return;"),
                "失败还说换成功了，比不说更糟");
        ok("一条 Toast 说清新旧两件事",
                aud.contains("旧的「%s」已停下，已试 %d 条保留"),
                "分两条弹会互相覆盖");

        // 四个用户动作入口都走 applyUserDict
        int userCalls = 0;
        for (String s : new String[]{
                "applyUserDict(fresh, nm, path, SRC_PROFILE);",
                "applyUserDict(list, nm, path, SRC_GENERIC);",
                "applyUserDict(rl, e.name, e.file.getAbsolutePath(), SRC_FILE);"}) {
            int c = countOf(ma, s);
            userCalls += c;
        }
        ok("派生/生成/选文件三条路径都走 applyUserDict",
                userCalls == 4, "实际命中 " + userCalls + " 处（派生两处 + 生成 + 选文件）");

        // 恢复路径必须仍走 applyDict（绝不能在那里作废旧任务）
        ok("恢复路径仍走 applyDict（不误作废）",
                ma.contains("applyDict(r, restoreName, path, saved.source);"),
                "重启还原时把用户的活任务停掉是灾难");
        ok("清空路径仍走 applyDict",
                ma.contains("applyDict(java.util.Collections.<Candidate>emptyList()"),
                "清空不是「换跑法」");

        // ── 4. 两个问题各自一个判据 ───────────────────────────────────
        System.out.println("-- 4. 「现在跑什么」vs「下次跑什么」--");
        String rm = body(ma, "private String runningMode()");
        ok("存在 runningMode（显示用真相）", !rm.isEmpty());
        ok("它队列优先：有活任务就以任务来源为准",
                rm.indexOf("liveQueueTaskForTarget") > 0
                        && rm.indexOf("liveQueueTaskForTarget") < rm.indexOf("planModeActive()"),
                "先看用户选择 → 暂停计划时显示的还是计划");
        ok("它区分计划/单字典/未定三种",
                rm.contains("RUN_PLAN") && rm.contains("RUN_SINGLE") && rm.contains("RUN_NONE"));
        ok("liveQueueTaskForTarget 按目标过滤",
                body(ma, "private TaskQueue.Task liveQueueTaskForTarget(")
                        .contains("TriedSet\n                    .targetKey(t.bssid, t.ssid)")
                        || body(ma, "private TaskQueue.Task liveQueueTaskForTarget(")
                                .contains(".targetKey(t.bssid, t.ssid)"),
                "不看目标 → 别的网络的暂停任务会让本目标显示成计划");
        ok("字典卡显示用 runningMode 而不是裸 usePlanMode",
                ma.contains("if (RUN_PLAN.equals(runningMode())) {")
                        && !ma.contains("if (usePlanMode) {\n            io.github.wlmosv_png"),
                "暂停计划后换单字典，那一行必须立刻改口");

        // ── 5. 反向也对称 ─────────────────────────────────────────────
        System.out.println("-- 5. 换成计划时同样交接 --");
        ok("activatePlan 作废本目标的单字典待办",
                body(ma, "private void activatePlan(")
                        .contains("TaskQueue.stopPlainTasksForTarget(this, currentTargetKey())"),
                "留着它 → 计划开跑前先跑一条计划外任务");
        /* 真机实测（1.9.114 第一版）：作废只改了盘，界面判据读的是内存 queueCache，
         * 于是「参数行已是计划、字典行还是已暂停 · 单字典」同屏矛盾。 */
        ok("两个交接都会重载队列缓存",
                body(ma, "private void activatePlan(").contains("reloadQueueAndRender()")
                        && body(ma, "private void adoptSingleDictMode(")
                                .contains("reloadQueueAndRender()"),
                "只改盘不改缓存 → 界面判据读到已作废的任务");
        ok("存在 reloadQueueAndRender（盘↔内存唯一同步点）",
                !body(ma, "private void reloadQueueAndRender()").isEmpty());

        // ── 6. 用户不必先停止 ─────────────────────────────────────────
        System.out.println("-- 6. 界面上必须说出「不用先停止」--");
        ok("暂停态明确提示换跑法的路",
                ma.contains("想换跑法？直接点上面那行字典，不用先停止"),
                "用户只能自己试，试出来的结论就是「必须先停止」");
        /* 第一版只加在单字典分支里 —— 而用户报的场景是**计划**暂停，
         * 走的是计划分支，提示压根没出现（真机截图为证）。 */
        ok("这条提示覆盖计划分支（不只是单字典分支）",
                ma.contains("+ switchHint);")          // 计划分支
                        && ma.contains("+ switchHint + staleNote"),  // 单字典分支
                "计划暂停时提示不出现 → 用户依然以为必须先停止");
        ok("switchHint 只定义一次（两种跑法共用）",
                countOf(ma, "final String switchHint =") == 1,
                "各写一版 → 迟早有一版漏掉或措辞不一致");
        ok("提示按 PAUSED 判定，不按跑法判定",
                ma.contains("liveNow.state == io.github.wlmosv_png.wpaforge.audit"
                        + ".TaskQueue.State.PAUSED"),
                "按跑法判定必然漏掉另一种");

        System.out.println();
        System.out.println("=== PlanSwitchHandoverTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }

    private static int countOf(String hay, String needle) {
        int c = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { c++; i += needle.length(); }
        return c;
    }
}
