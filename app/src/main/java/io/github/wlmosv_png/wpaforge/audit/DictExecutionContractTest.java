package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 字典执行体系**契约测试**（1.9.87）。
 *
 * <h3>它锁的是什么</h3>
 * 1.9.87 的整改不是加判断，而是把「谁能推进计划」「谁算不可用」「整体进度怎么算」
 * 这三件事钉成契约。每条断言都能**复现整改前的错误行为**。
 *
 * <table>
 *   <tr><th>组</th><th>锁定的契约</th></tr>
 *   <tr><td>A 隔离</td><td>隔离来自内置表硬编码或用户显式操作，不来自运行期副作用</td></tr>
 *   <tr><td>B 准入</td><td>不可用字典不得进入计划；拒绝必须带原因</td></tr>
 *   <tr><td>C 去重</td><td>同一本字典在同一目标下只能有一条活动任务</td></tr>
 *   <tr><td>D 作废</td><td>停止必须覆盖 PENDING/RUNNING/PAUSED，不得漏网</td></tr>
 *   <tr><td>E 进度</td><td>跳过不等于完成；整体进度只按已得出结论的本数算</td></tr>
 *   <tr><td>F 唯一责任方</td><td>skipCurrentPlanItem 不得自行推进计划</td></tr>
 * </table>
 */
public final class DictExecutionContractTest {

    static int pass = 0, fail = 0;
    static final List<String> failures = new ArrayList<>();

    static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; }
        else {
            fail++;
            failures.add(name + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]"));
            System.out.println("  FAIL " + name + (detail == null ? "" : "  " + detail));
        }
    }

    static void info(String s) { System.out.println("  -- " + s); }

    static String read(String rel) {
        try {
            File f = new File(io.github.wlmosv_png.wpaforge.TestPaths.root(),
                    "app/src/main/java/io/github/wlmosv_png/wpaforge/" + rel);
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 去掉行注释与块注释，只留代码行（避免把历史说明当成现行代码）。 */
    static String codeOnly(String src) {
        if (src == null) return "";
        StringBuilder out = new StringBuilder(src.length());
        boolean inLine = false, inBlock = false;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            char n = i + 1 < src.length() ? src.charAt(i + 1) : 0;
            if (inLine) {
                if (c == '\n') { inLine = false; out.append(c); }
                continue;
            }
            if (inBlock) {
                if (c == '*' && n == '/') { inBlock = false; i++; }
                continue;
            }
            if (c == '/' && n == '/') { inLine = true; i++; continue; }
            if (c == '/' && n == '*') { inBlock = true; i++; continue; }
            out.append(c);
        }
        return out.toString();
    }

    /** 截取一个方法体（从签名到下一个顶层右花括号）。 */
    static String methodBody(String code, String sig) {
        if (code == null) return "";
        int i = code.indexOf(sig);
        if (i < 0) return "";
        int j = code.indexOf("\n    }", i);
        return j < 0 ? code.substring(i) : code.substring(i, j);
    }

    static File dict(File dir, String name, String content) throws Exception {
        File f = new File(dir, name);
        java.io.FileOutputStream os = new java.io.FileOutputStream(f);
        os.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        os.close();
        return f;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== 字典执行体系契约（1.9.87）===");
        File dir = java.nio.file.Files.createTempDirectory("wpf-contract").toFile();

        // ================================================================
        System.out.println("-- A 隔离来源");
        // ================================================================
        {
            String bi = read("audit/BuiltinDicts.java");
            ok("A1 内置表里确实有硬编码隔离项（这是 03 被隔离的真实来源）",
                    bi != null && bi.contains("Status.QUARANTINED"), "未找到");
            ok("A2 内置表里确实有归档项（02/09/10 等）",
                    bi != null && bi.contains("Status.ARCHIVED"), "未找到");

            /* 关键：运行期不得自动写隔离状态。全仓搜「自动隔离」的写入点。 */
            String cs = read("CrackService.java");
            ok("A3 执行服务不写生命周期（隔离不是执行副作用）",
                    cs != null && !cs.contains("AssetLifecycle.setLifecycle"), "执行路径会改隔离");
            String ma = read("MainActivity.java");
            ok("A4 破解页不写生命周期", ma != null && !ma.contains("AssetLifecycle.setLifecycle"), "");

            String da = read("DictActivity.java");
            ok("A5 只有字典管理页能改生命周期（唯一写入点）",
                    da != null && da.contains("AssetLifecycle.setLifecycle"), "");

            /* 用户没操作时，store 文件不存在 = 没有用户级隔离。 */
            ok("A6 AssetStore 文件名固定且可预测（便于核查是否存在用户隔离）",
                    read("audit/AssetStore.java").contains("\"dict-assets.v1\""), "");
        }

        // ================================================================
        System.out.println("-- B 准入：不可用字典不得进计划");
        // ================================================================
        {
            File empty = dict(dir, "empty.txt", "");
            File good = dict(dir, "good.txt", "12345678\n87654321\n");

            ok("B1 空字典不可用", !DictAdmission.checkByName("empty", empty, null).allowed, "");
            ok("B2 正常字典可用", DictAdmission.checkByName("good", good, null).allowed, "");
            ok("B3 不存在的字典不可用",
                    !DictAdmission.checkByName("nofile", new File(dir, "nofile.txt"), null).allowed, "");
            ok("B4 拒绝必须带原因",
                    !DictAdmission.checkByName("nofile", new File(dir, "nofile.txt"), null)
                            .reason.isEmpty(), "");

            String da = read("DictActivity.java");
            ok("B5 加入计划前必须过准入（不再只做 SHA 去重）",
                    da != null && da.contains("DictAdmission.check(e, store)"), "缺准入");
            /* 只检查**代码行**，排除注释里的历史说明（注释提到旧写法是应该的）。 */
            ok("B6 「加入选中」不再隐式全选",
                    da != null && !codeOnly(da).contains("src.addAll(DictStore.scanBoth(this))"),
                    "仍在全选");

            String ma = read("MainActivity.java");
            ok("B7 启动前对整条计划逐本预检",
                    ma != null && ma.contains("validatePlanBeforeStart"), "缺预检");
            /* 1.9.112：判据从裸 usePlanMode 换成 planModeActive()。
             * 语义不变（多字典模式不看 currentDictPath），但顺带排除了终态计划 ——
             * 计划结束后用户要跑的是单字典，这条路必须重新把关。 */
            ok("B8 多字典模式不再用单字典 currentDictPath 把关",
                    ma != null && ma.contains("if (!planModeActive() && currentDictPath != null"),
                    "仍在误用");
        }

        // ================================================================
        System.out.println("-- C 去重：同一本字典只能有一条活动任务");
        // ================================================================
        {
            String tq = read("audit/TaskQueue.java");
            ok("C1 deriveForPlan 自带幂等（同路径 + 活动态则复用）",
                    tq != null && tq.contains("1.9.87（P0）：派生必须"), "缺幂等");
            ok("C2 有 dedupePlanTasks 自愈入口",
                    tq != null && tq.contains("public static int dedupePlanTasks"), "缺自愈");

            String cs = read("CrackService.java");
            ok("C3 runQueue 开跑前调用自愈",
                    cs != null && cs.contains("TaskQueue.dedupePlanTasks(this)"), "未接入");

            /* 行为验证：同一路径派生两次，只应有一条活动任务。 */
            StoreSeamTest.MemStore mem = new StoreSeamTest.MemStore();
            TaskQueue.setStoreForTest(mem);
            try {
                io.github.wlmosv_png.wpaforge.core.NetRecord net =
                        new io.github.wlmosv_png.wpaforge.core.NetRecord(
                                "ssid", "AA:BB:CC:DD:EE:FF", -50, 2437,
                                io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2,
                                false, "");
                TaskQueue.Task seed = TaskQueue.enqueuePlan(null, net, "/d/x.txt", "x");
                TaskQueue.Task a = TaskQueue.deriveForPlan(null, seed, "/d/a.txt", "a", 0, false, 0, "sha1", -1);
                TaskQueue.Task b = TaskQueue.deriveForPlan(null, seed, "/d/a.txt", "a", 0, false, 0, "sha1", -1);
                ok("C4 同一路径派生两次 → 返回同一条任务", a != null && b != null && a.id.equals(b.id),
                        (a == null ? "null" : a.id) + " vs " + (b == null ? "null" : b.id));

                int live = 0;
                for (TaskQueue.Task t : TaskQueue.load(null)) {
                    if (t.fromPlan && TaskQueue.isLive(t.state)
                            && "/d/a.txt".equals(t.dictPath)) live++;
                }
                ok("C5 队列里该字典只有 1 条活动任务", live == 1, String.valueOf(live));
            } finally {
                TaskQueue.setStoreForTest(null);
            }
        }

        // ================================================================
        System.out.println("-- D 作废：停止必须覆盖全部活动态");
        // ================================================================
        {
            String cs = read("CrackService.java");
            ok("D1 stopAll 走统一 isLive 判据",
                    cs != null && cs.contains("if (t != null && TaskQueue.isLive(t.state))"), "仍在只判 PENDING");
            ok("D2 stopAll 不再只判 PENDING",
                    cs != null && !cs.contains("if (t.state == TaskQueue.State.PENDING) {\n                t.state = TaskQueue.State.STOPPED;"), "");

            int live = 0;
            for (TaskQueue.State s : TaskQueue.State.values()) if (TaskQueue.isLive(s)) live++;
            ok("D3 isLive 恰好三个状态", live == 3, String.valueOf(live));
            ok("D4 PAUSED 也算活动态（这是旧实现漏掉的那一类）",
                    TaskQueue.isLive(TaskQueue.State.PAUSED), "");
        }

        // ================================================================
        System.out.println("-- E 整体进度：跳过不等于完成");
        // ================================================================
        {
            DictPlan p = new DictPlan();
            p.autoAdvance = true;
            p.state = DictPlan.State.RUNNING;
            for (int i = 0; i < 5; i++) {
                DictPlan.Item it = new DictPlan.Item("/d/" + i + ".txt", "d" + i);
                it.dictSize = 100;
                it.local = DictPlan.State.IDLE;
                p.add(it);
            }
            // 第 0 本：跑完没命中
            p.items.get(0).local = DictPlan.State.DONE_MISS;
            // 第 1 本：不可用被跳过
            p.items.get(1).local = DictPlan.State.DONE_MISS;
            p.items.get(1).skipReason = "该字典已隔离";
            // 第 2 本：出错
            p.items.get(2).local = DictPlan.State.ERROR;
            // 第 3 本：正在跑
            p.items.get(3).local = DictPlan.State.RUNNING;
            // 第 4 本：等待
            p.index = 3;

            DictPlan.Progress pg = p.snapshot();
            ok("E1 总数正确", pg.total == 5, String.valueOf(pg.total));
            ok("E2 完成 2 本（含 1 本被跳过）", pg.done == 2, String.valueOf(pg.done));
            ok("E3 其中跳过 1 本（与「跑完」分开计）", pg.skipped == 1, String.valueOf(pg.skipped));
            ok("E4 失败 1 本", pg.failed == 1, String.valueOf(pg.failed));
            ok("E5 执行中 1 本", pg.running == 1, String.valueOf(pg.running));
            ok("E6 等待 1 本", pg.waiting == 1, String.valueOf(pg.waiting));
            /* 已得出结论 = 完成 2 + 失败 1 = 3 本；3/5 = 60%。
             * 执行中与等待中的**都不计入** —— 这正是「不虚构精确百分比」。 */
            ok("E7 整体进度按「已得出结论的本数」算（3/5 = 60%）",
                    pg.percent == 60, String.valueOf(pg.percent));
            info("E7 口径：已得出结论 = 完成 + 失败 + 停止 + 命中；执行中/等待不计入");

            String ma = read("MainActivity.java");
            ok("E8 UI 使用 snapshot 而不是单一浮点数",
                    ma != null && ma.contains("live.snapshot()"), "仍在用 progress()");
            ok("E9 文案含完成/跳过/失败/剩余四项",
                    ma != null && ma.contains("pg.labelZh()"), "");
        }

        // ================================================================
        System.out.println("-- F 唯一责任方：只有 reportToPlan 推进计划");
        // ================================================================
        {
            String cs = read("CrackService.java");
            ok("F1 skipCurrentPlanItem 不再自行 apply(MISS)",
                    cs != null && !cs.contains("DictPlan.Step st = p.apply(DictPlan.Outcome.MISS);\n            if (!p.save(DictPlan.fileFor(this, planFileKey))) {\n                log(L.s(\"计划落盘失败：跳过的记录可能不被保留\""),
                    "仍在自行推进");
            String skipBody = cs == null ? "" : methodBody(cs, "private void skipCurrentPlanItem");
            ok("F2 skipCurrentPlanItem 不再自行 deriveForPlan",
                    !codeOnly(skipBody).contains("deriveForPlan"), "仍在自行派生");
            ok("F3 skipCurrentPlanItem 交给 finishTaskEarly 统一收尾",
                    cs != null && cs.substring(cs.indexOf("private void skipCurrentPlanItem"),
                            cs.indexOf("private void skipCurrentPlanItem") + 2600)
                            .contains("finishTaskEarly(task, TaskQueue.State.DONE_MISS"), "");

            /* 全仓统计：谁调用了 deriveForPlan —— 只允许 reportToPlan 与 createPlanTask。 */
            int calls = 0;
            int from = 0;
            while ((from = cs.indexOf("TaskQueue.deriveForPlan(", from)) >= 0) { calls++; from++; }
            ok("F4 deriveForPlan 调用点不超过 2 处（接力 + 跳过共用同一处）",
                    calls <= 2, "实际 " + calls + " 处");
        }

        System.out.println();
        System.out.println("=== 字典执行契约: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String s : failures) System.out.println("  - " + s);
            System.exit(1);
        }
    }
}
