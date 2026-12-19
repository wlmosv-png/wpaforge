package io.github.wlmosv_png.wpaforge.audit;

/**
 * 钉死「接管计划并开跑」时的顶层状态（1.9.98，P0 回归）。
 *
 * <h3>它防的是哪一个 bug</h3>
 * {@code CrackService.loadPlanForRun} 曾经这么写：
 * <pre>
 *   if (p.state.isResumable()) p.state = RUNNING;
 *   p.recoverInPlace();                       // RUNNING → PAUSED
 * </pre>
 * 两句话单独看都对，只有先后关系错：刚设好的 RUNNING 被下一句立刻打回 PAUSED，
 * 于是 {@code runQueue} 的第一道守卫
 * （{@code planMode && plan.state != RUNNING}）直接 break，
 * 多字典计划点开始就结束，一条候选都不执行。
 *
 * <p>用户真机症状（1.9.86 ~ 1.9.97）：攻击流里只有
 * 「计划状态为 PAUSED：本轮不再取新任务」和「队列已结束」，
 * 且**没有**「多字典计划继续运行（RUNNING）」那一行。
 *
 * <h3>覆盖什么</h3>
 * <ol>
 *   <li>{@link DictPlan#runningForResume} 对每个输入状态的输出；</li>
 *   <li><b>顺序敏感性</b>：显式重放「先置 RUNNING、再 recoverInPlace」的错法，
 *       断言它确实会产出 PAUSED —— 证明本测试抓得住这次回归，
 *       不是一条永远为真的空断言；</li>
 *   <li>终态计划不被接管（保持原状态，不复活）。</li>
 * </ol>
 *
 * <p>纯逻辑，不驱动 Android Service。生产接线由源码审读保证：
 * {@code loadPlanForRun} 只调用 {@code runningForResume}，不再手写两句。
 */
public final class DictPlanResumeStateTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    public static void main(String[] args) {
        System.out.println("=== DictPlanResumeState（接管计划的状态归一顺序） ===");

        // ---- ① 每个输入状态的输出 ----
        // 可继续态 → RUNNING（用户点「开始/继续」就是要它跑起来）
        for (DictPlan.State s : new DictPlan.State[]{
                DictPlan.State.PAUSED, DictPlan.State.IDLE,
                DictPlan.State.BLOCKED, DictPlan.State.ERROR}) {
            ok("runningForResume(" + s + ") == RUNNING",
                    DictPlan.runningForResume(s) == DictPlan.State.RUNNING,
                    "得到 " + DictPlan.runningForResume(s));
        }

        // 关键回归：盘上是 RUNNING = 上个进程死在执行中 → 归一后仍要跑起来
        ok("runningForResume(RUNNING) == RUNNING（不是 PAUSED）",
                DictPlan.runningForResume(DictPlan.State.RUNNING) == DictPlan.State.RUNNING,
                "得到 " + DictPlan.runningForResume(DictPlan.State.RUNNING));

        ok("runningForResume(null) == RUNNING",
                DictPlan.runningForResume(null) == DictPlan.State.RUNNING,
                "得到 " + DictPlan.runningForResume(null));

        // ---- ② 终态不复活 ----
        for (DictPlan.State s : new DictPlan.State[]{
                DictPlan.State.STOPPED, DictPlan.State.DONE_MISS, DictPlan.State.DONE_HIT}) {
            ok("runningForResume(" + s + ") 保持终态",
                    DictPlan.runningForResume(s) == s,
                    "得到 " + DictPlan.runningForResume(s));
        }

        // ---- ③ 顺序敏感性：错法必须被判出来 ----
        // 现场重放 1.9.86 ~ 1.9.97 的写法（先置 RUNNING，再 recoverInPlace）
        ok("错法（先置 RUNNING 再归一）确实产出 PAUSED —— 本测试抓得住这次回归",
                reproduceBuggyOrder(DictPlan.State.PAUSED) == DictPlan.State.PAUSED,
                "得到 " + reproduceBuggyOrder(DictPlan.State.PAUSED));
        ok("正确写法产出 RUNNING",
                DictPlan.runningForResume(DictPlan.State.PAUSED) == DictPlan.State.RUNNING,
                "得到 " + DictPlan.runningForResume(DictPlan.State.PAUSED));

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }

    /**
     * 重放 1.9.86 的错顺序，仅供测试对照。
     *
     * <p>刻意**不复用**生产代码的 {@link DictPlan#runningForResume}：那样就成了
     * 「用错法验证对法」。这里直接照抄当年的两句，锁定它的实际产物。
     */
    private static DictPlan.State reproduceBuggyOrder(DictPlan.State onDisk) {
        DictPlan p = new DictPlan();
        p.state = onDisk;
        if (p.state != null && p.state.isResumable()) {
            p.state = DictPlan.State.RUNNING;   // ① 置运行态
        }
        p.recoverInPlace();                     // ② 归一 —— 把 ① 打回去
        return p.state;
    }
}
