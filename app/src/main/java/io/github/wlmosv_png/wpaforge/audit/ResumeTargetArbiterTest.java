package io.github.wlmosv_png.wpaforge.audit;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link ResumeTargetArbiter} 的组合矩阵（1.9.99）。
 *
 * <h3>为什么必须独立预期</h3>
 * 期望值按「用户能看见什么」写死，<b>不</b>调用生产代码推出来 ——
 * 否则就成了「用实现验证实现」。每条用例都写明：队列里有什么、
 * 界面当前目标是什么、用户是否刚点选过，以及**应该显示/继续哪一个**。
 *
 * <h3>钉死的真机事故</h3>
 * 2026-12-20 实测：队列首条是 92:93 的 PAUSED 计划任务，界面顶部却显示
 * 6A:93（Prefs 上次记忆）。点「继续」跑的是 92:93 —— 显示与执行分裂。
 * 见 CASE 4 / CASE 5 / CASE 7。
 */
public final class ResumeTargetArbiterTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    private static TaskQueue.Task t(String ssid, String bssid, TaskQueue.State st) {
        TaskQueue.Task x = new TaskQueue.Task();
        x.ssid = ssid;
        x.bssid = bssid;
        x.state = st;
        x.id = "t" + Math.abs((ssid + bssid + st).hashCode());
        return x;
    }

    private static String key(String ssid, String bssid) {
        return TriedSet.targetKey(bssid, ssid);
    }

    private static List<TaskQueue.Task> list(TaskQueue.Task... ts) {
        List<TaskQueue.Task> l = new ArrayList<>();
        for (TaskQueue.Task x : ts) if (x != null) l.add(x);
        return l;
    }

    public static void main(String[] args) {
        System.out.println("=== ResumeTargetArbiter（显示/继续 的目标仲裁） ===");

        final String A_SSID = "2.4G-3", A_BSSID = "92:93:7D:45:DC:EF";   // 在跑/待继续的那个
        final String B_SSID = "2.4G-3", B_BSSID = "6A:93:7D:41:CC:3B";   // Prefs 里的上次记忆
        final String A_KEY = key(A_SSID, A_BSSID);
        final String B_KEY = key(B_SSID, B_BSSID);

        // ── CASE 1 空队列 ────────────────────────────────────────────────
        {
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(), A_KEY, false);
            ok("CASE1 空队列 → 没有活动任务", !p.found() && !p.binding, p.reason);
        }

        // ── CASE 2 只有 RUNNING（同目标）─────────────────────────────────
        {
            TaskQueue.Task r = t(A_SSID, A_BSSID, TaskQueue.State.RUNNING);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(r), A_KEY, false);
            ok("CASE2 RUNNING 同目标 → 选中且绑定", p.task == r && p.binding, p.reason);
        }

        // ── CASE 3 RUNNING 是别的目标，PAUSED 是当前目标 ─────────────────
        // 正在跑的必须显示 —— 不能因为界面选着 A 就把正在跑的 B 藏起来。
        {
            TaskQueue.Task runningB = t(B_SSID, B_BSSID, TaskQueue.State.RUNNING);
            TaskQueue.Task pausedA = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(
                    list(pausedA, runningB), A_KEY, false);
            ok("CASE3 RUNNING 压过 PAUSED（哪怕目标不同）",
                    p.task == runningB && p.binding, p.reason);
        }

        // ── CASE 4 真机事故复现：两条 PAUSED、不同目标，界面目标=A ────────
        // 队列首条是 B（模拟上次记忆 B），第二条才是 A。必须选 A。
        {
            TaskQueue.Task pausedB = t(B_SSID, B_BSSID, TaskQueue.State.PAUSED);
            TaskQueue.Task pausedA = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(
                    list(pausedB, pausedA), A_KEY, false);
            ok("CASE4 暂停同目标优先（不按队列顺序）",
                    p.task == pausedA && p.binding, p.reason);
        }

        // ── CASE 5 两条 PAUSED、界面目标=A，但只有 B 可暂停 ───────────────
        // 不能出现「显示 A、继续却跑 B」：要么一起指向 B，要么不继续。
        {
            TaskQueue.Task pausedB = t(B_SSID, B_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(pausedB), A_KEY, false);
            ok("CASE5 只有别目标的暂停 → 绑定到它（显示与继续一致）",
                    p.task == pausedB && p.binding, p.reason);
        }

        // ── CASE 6 用户本次刚点了新目标（A），暂停的是 B ──────────────────
        // 这时点「继续」不该把用户跳到 B；界面保持 A，继续按钮按无任务处理。
        {
            TaskQueue.Task pausedB = t(B_SSID, B_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(pausedB), A_KEY, true);
            ok("CASE6 用户新选了目标 → 不被其它目标的暂停任务顶掉",
                    !p.found() && !p.binding, p.reason);
        }

        // ── CASE 7 同 CASE 6，但暂停的就是当前目标 → 正常继续 ────────────
        {
            TaskQueue.Task pausedA = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(pausedA), A_KEY, true);
            ok("CASE7 用户选的正是暂停目标 → 可继续",
                    p.task == pausedA && p.binding, p.reason);
        }

        // ── CASE 8 非活动状态（STOPPED / DONE_*）不算 ────────────────────
        // 1.9.99 规格修正：PENDING 从「不算」改为「算」——
        // 「继续」按钮正是把任务置 PENDING，它不是终态而是「就等执行」。
        // 旧断言把 PENDING 与 STOPPED/DONE 混在一起，掩盖了
        // 「点继续 → 仲裁看不到它 → 改绑别的目标」这条真机链路。
        {
            TaskQueue.Task stopped = t(A_SSID, A_BSSID, TaskQueue.State.STOPPED);
            TaskQueue.Task done = t(A_SSID, A_BSSID, TaskQueue.State.DONE_MISS);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(
                    list(stopped, done), A_KEY, false);
            ok("CASE8 STOPPED/DONE 都不是「可继续」", !p.found(), p.reason);
        }

        // ── CASE 8b 刚点继续（PENDING）必须被选中 ───────────────────────
        {
            TaskQueue.Task pendingA = t(A_SSID, A_BSSID, TaskQueue.State.PENDING);
            TaskQueue.Task pausedB = t(B_SSID, B_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(
                    list(pendingA, pausedB), A_KEY, false);
            ok("CASE8b PENDING（刚点继续）压过别目标的 PAUSED",
                    p.task == pendingA && p.binding, p.reason);
        }

        // ── CASE 8c PENDING 是别目标，但用户本次已选当前目标 ─────────────
        {
            TaskQueue.Task pendingB = t(B_SSID, B_BSSID, TaskQueue.State.PENDING);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(
                    list(pendingB), A_KEY, true);
            ok("CASE8c 用户新选目标 → 不被别目标的 PENDING 顶掉",
                    !p.found() && !p.binding, p.reason);
        }

        // ── CASE 9 界面没有目标（key 空）+ 一条 PAUSED → 绑定它 ──────────
        {
            TaskQueue.Task pausedA = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(pausedA), "", false);
            ok("CASE9 无目标时暂停任务仍然绑定（点继续有明确对象）",
                    p.task == pausedA && p.binding, p.reason);
        }

        // ── CASE 10 一条 RUNNING + 一条 PAUSED（同目标）→ RUNNING ────────
        {
            TaskQueue.Task r = t(A_SSID, A_BSSID, TaskQueue.State.RUNNING);
            TaskQueue.Task q = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(q, r), A_KEY, true);
            ok("CASE10 RUNNING 优先于 PAUSED", p.task == r, p.reason);
        }

        // ── CASE 11 同目标多条 PAUSED → 第一条（顺序仅在同目标内有效）─────
        {
            TaskQueue.Task q1 = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            TaskQueue.Task q2 = t(A_SSID, A_BSSID, TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(q1, q2), A_KEY, false);
            ok("CASE11 同目标多条暂停取第一条", p.task == q1, p.reason);
        }

        // ── CASE 12 缺 SSID 的坏任务不参与（不猜 key）────────────────────
        {
            TaskQueue.Task bad = t("", "", TaskQueue.State.PAUSED);
            ResumeTargetArbiter.Pick p = ResumeTargetArbiter.pick(list(bad), A_KEY, false);
            ok("CASE12 空 SSID 任务仍可选但 key 为空（不伪造同目标）",
                    p.task == bad && !A_KEY.equals(ResumeTargetArbiter.taskKey(bad)), p.reason);
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
