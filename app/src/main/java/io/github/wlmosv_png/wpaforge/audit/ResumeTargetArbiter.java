package io.github.wlmosv_png.wpaforge.audit;

import java.util.List;

/**
 * 「现在该显示谁、点继续会跑谁」的唯一仲裁者（1.9.99，P0 真机事故）。
 *
 * <h2>它修的是什么</h2>
 * 真机实测（2026-12-20，1.9.98 装机后）：
 * 队列里躺着一条 {@code 92:93:7D:45:DC:EF} 的 PAUSED 计划任务，
 * 而破解页顶部网络卡显示的是 {@code 上次: 2.4G-3 · 6A:93:7D:41:CC:3B（未确认）}
 * —— <b>另一个网络</b>。用户点「继续」时，实际跑的是队列里那条 92:93，
 * 界面却告诉他在 6A:93 上。
 *
 * <p>两个独立原因叠在一起：
 * <ol>
 *   <li>界面目标优先取 {@code Prefs} 里的「上次记忆」，把「正在跑的任务」挡掉了；</li>
 *   <li>「继续」按钮按<b>队列顺序</b>取第一条 PAUSED，与界面显示的目标没有任何关系 ——
 *       队列里有两个目标的暂停任务时，点继续到底跑哪个纯看谁先入队。</li>
 * </ol>
 *
 * <h2>规则（顺序即优先级）</h2>
 * <ol>
 *   <li><b>RUNNING 最高</b>：正在跑的必须显示、也必须是「继续/暂停」作用的对象。
 *       即使用户刚点选了别的目标，也不能把正在跑的网络藏起来。</li>
 *   <li><b>PAUSED 优先同目标</b>：多条暂停任务时，优先与界面当前目标同 key 的那条 ——
 *       这样「继续」与顶部显示永远指向同一个网络。</li>
 *   <li><b>用户刚点选了新目标</b>（{@code userPickedThisSession}）时，
 *       不再用<b>其它目标</b>的暂停任务去覆盖界面 —— 否则用户选完 B、界面立刻跳回 A。
 *       此时返回 {@code null}：界面保持用户的选择，继续按钮按「无任务」处理。</li>
 *   <li>没有同 key 的暂停任务、用户也没新选目标：退到第一条 PAUSED，
 *       但 {@link Pick#binding} 为 true —— 界面必须跟着它走，不能各说各的。</li>
 * </ol>
 *
 * <p>纯逻辑、无 Android 依赖，见 {@code ResumeTargetArbiterTest}（穷举上述组合）。
 */
public final class ResumeTargetArbiter {

    /** 仲裁结果。 */
    public static final class Pick {
        /** 应当显示/恢复的任务；null = 没有活动任务。 */
        public final TaskQueue.Task task;
        /**
         * 是否应把界面目标**绑定**到该任务（BOUND）。
         *
         * <p>true 时界面必须显示这条任务的目标 —— 因为「继续」会跑它。
         * false 只出现在「用户本次已选该目标、界面无需变化」的等价情形。
         */
        public final boolean binding;
        /** 诊断原因（写日志用，不面向用户的固定文案）。 */
        public final String reason;

        Pick(TaskQueue.Task task, boolean binding, String reason) {
            this.task = task;
            this.binding = binding;
            this.reason = reason == null ? "" : reason;
        }

        public boolean found() {
            return task != null;
        }
    }

    private ResumeTargetArbiter() {}

    /**
     * @param queue                队列快照（可含任意状态；只看 RUNNING / PAUSED）
     * @param targetKey            界面当前目标的 key（空串 = 没有目标）
     * @param userPickedThisSession 本次界面会话里用户是否亲手点选过目标
     */
    public static Pick pick(List<TaskQueue.Task> queue, String targetKey,
                            boolean userPickedThisSession) {
        if (queue == null || queue.isEmpty()) return new Pick(null, false, "empty-queue");

        final String key = targetKey == null ? "" : targetKey;

        // ① RUNNING 最高：正在跑的网络必须被显示，也必须是被操作的那条。
        TaskQueue.Task runningSame = null;
        TaskQueue.Task runningAny = null;
        for (TaskQueue.Task t : queue) {
            if (t == null || t.state != TaskQueue.State.RUNNING) continue;
            if (runningAny == null) runningAny = t;
            if (runningSame == null && !key.isEmpty() && key.equals(taskKey(t))) {
                runningSame = t;
            }
        }
        if (runningSame != null) {
            return new Pick(runningSame, true, "running-same-target");
        }
        if (runningAny != null) {
            return new Pick(runningAny, true, "running-other-target");
        }

        /* ①½ PENDING（1.9.99 补）。
         *
         * PENDING 的含义是「已经排好、就等执行」—— 用户刚点「继续」时，
         * resumeTask 正是把目标任务置成 PENDING。若这里只认 PAUSED，
         * 那条 PENDING 就看不见，仲裁会退而绑定**另一个目标的 PAUSED**，
         * 把界面目标改走 → 服务端按错误目标加载计划 → 一条候选都不跑。
         * 真机 02:06 就是这样「点继续 → 队列已结束」。
         */
        TaskQueue.Task pendingSame = null;
        TaskQueue.Task pendingAny = null;
        for (TaskQueue.Task t : queue) {
            if (t == null || t.state != TaskQueue.State.PENDING) continue;
            if (pendingAny == null) pendingAny = t;
            if (pendingSame == null && !key.isEmpty() && key.equals(taskKey(t))) {
                pendingSame = t;
            }
        }
        if (pendingSame != null) {
            return new Pick(pendingSame, true, "pending-same-target");
        }
        if (pendingAny != null) {
            if (userPickedThisSession) {
                return new Pick(null, false, "pending-other-target-user-picked");
            }
            return new Pick(pendingAny, true, "pending-other-target");
        }

        // ② PAUSED：优先同目标，保证「继续」与顶部显示指向同一网络。
        TaskQueue.Task pausedSame = null;
        TaskQueue.Task pausedAny = null;
        for (TaskQueue.Task t : queue) {
            if (t == null || t.state != TaskQueue.State.PAUSED) continue;
            if (pausedAny == null) pausedAny = t;
            if (pausedSame == null && !key.isEmpty() && key.equals(taskKey(t))) {
                pausedSame = t;
            }
        }
        if (pausedSame != null) {
            return new Pick(pausedSame, true, "paused-same-target");
        }
        if (pausedAny != null) {
            if (userPickedThisSession) {
                /* 用户本次刚点了别的目标：不要把其它目标的旧暂停任务顶到界面上。
                 * 让他点「开始」跑新目标；点「继续」会明确提示没有可继续的任务。 */
                return new Pick(null, false, "paused-other-target-user-picked");
            }
            return new Pick(pausedAny, true, "paused-other-target");
        }

        return new Pick(null, false, "no-active-task");
    }

    /** 任务的所属目标键；字段缺失时回退空串（**不猜**）。 */
    static String taskKey(TaskQueue.Task t) {
        if (t == null) return "";
        if (t.ssid == null || t.ssid.isEmpty()) return "";
        return TriedSet.targetKey(t.bssid, t.ssid);
    }
}
