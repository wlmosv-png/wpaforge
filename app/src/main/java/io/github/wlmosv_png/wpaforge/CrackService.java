package io.github.wlmosv_png.wpaforge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.content.pm.ServiceInfo;

import java.util.ArrayList;
import java.util.List;

import io.github.wlmosv_png.wpaforge.audit.AttemptLedger;
import io.github.wlmosv_png.wpaforge.audit.Candidate;
import io.github.wlmosv_png.wpaforge.audit.CnHot;
import io.github.wlmosv_png.wpaforge.audit.CrackEngine;
import io.github.wlmosv_png.wpaforge.audit.DictPlan;
import io.github.wlmosv_png.wpaforge.audit.PlanRecovery;
import io.github.wlmosv_png.wpaforge.audit.DictGenerator;
import io.github.wlmosv_png.wpaforge.audit.DictStore;
import io.github.wlmosv_png.wpaforge.audit.EvidenceGrade;
import io.github.wlmosv_png.wpaforge.audit.RootProber;
import io.github.wlmosv_png.wpaforge.audit.SeedModel;
import io.github.wlmosv_png.wpaforge.audit.ShellSession;
import io.github.wlmosv_png.wpaforge.audit.SmartSorter;
import io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder;
import io.github.wlmosv_png.wpaforge.audit.TaskQueue;
import io.github.wlmosv_png.wpaforge.audit.TriedSet;
import io.github.wlmosv_png.wpaforge.core.NetRecord;

/**
 * 破解任务的前台服务。
 *
 * 解决的问题：
 *  1. 后台运行 —— 前台服务不会被系统随手回收，切应用/锁屏都继续跑
 *  2. 多目标队列 —— 依次执行队列里的任务
 *  3. 断点续跑 —— 每个任务记住 offset，中断后从那里继续
 *
 * 通知栏显示当前目标、进度、剩余时间，可以点通知回到应用。
 */
public class CrackService extends Service {

    public static final String ACTION_START = "io.github.wlmosv_png.wpaforge.START";
    public static final String ACTION_PAUSE = "io.github.wlmosv_png.wpaforge.PAUSE";
    public static final String ACTION_STOP = "io.github.wlmosv_png.wpaforge.STOP";

    private static final String CHANNEL = "wpaforge_crack";
    private static final int NOTI_ID = 1001;

    /** 全局单例引用，UI 直接绑定 */
    private static CrackService instance;

    public static boolean isRunning() {
        return instance != null && instance.running;
    }

    public static CrackService get() {
        return instance;
    }

    /** 状态回调给 UI */
    public interface UiCallback {
        void onQueueChanged(List<TaskQueue.Task> queue);
        void onAttempt(int index, int total, String candidate);
        void onAttemptResult(String candidate, boolean hit, long ms, String detail);

        /**
         * 带 **Verdict** 的版本（U1）。
         *
         * <p>为什么必须加：旧签名只给一个 {@code boolean hit}，界面无从区分
         * AUTH_FAIL / NETWORK_AUTH_FAIL / TIMEOUT / INCOMPLETE /
         * TERMINATED_UNKNOWN / ERROR —— 六种情况在列表里长得一模一样（都是 ✗）。
         * 用户会据此认为「这批密码都错了」，那是错的结论。
         *
         * <p>用 default 实现：老实现类不必改，服务侧已保证新方法总被调用。
         */
        default void onAttemptResult(String candidate, boolean hit, long ms, String detail,
                                     CrackEngine.Verdict verdict) {
            onAttemptResult(candidate, hit, ms, detail);
        }

        /**
         * 带**证据等级**的结果回调（2026-11-21）。
         *
         * <p>UI 需要它来区分「AUTH_FAIL + DIRECT（已证实错误）」与
         * 「AUTH_FAIL + INFERRED（推断）」—— 后者**不得**显示成「已证实」。
         * 旧回调只带 Verdict，UI 无从判断。
         */
        default void onAttemptResultFull(String candidate, boolean hit, long ms,
                                         String detail, CrackEngine.Verdict verdict,
                                         io.github.wlmosv_png.wpaforge.audit
                                                 .EvidenceGrade.Level grade,
                                         String reason) {
            onAttemptResultFull(candidate, hit, ms, detail, verdict, grade);
        }

        /**
         * **唯一结果落地入口**（1.9.66）：额外带 attemptId 与确认来源。
         *
         * <p>服务端只调用本方法（不再分别调 5 参与 7 参），避免每条结果被追加两次；
         * 默认转交旧 Full 实现，老实现类无需改动。
         */
        default void onAttemptResultDetail(String candidate, boolean hit, long ms, String detail,
                                          CrackEngine.Verdict verdict,
                                          io.github.wlmosv_png.wpaforge.audit
                                                  .EvidenceGrade.Level grade,
                                          String reason, String attemptId, String source) {
            onAttemptResultFull(candidate, hit, ms, detail, verdict, grade, reason);
        }

        /** 旧签名（无 reason），保留兼容。 */
        default void onAttemptResultFull(String candidate, boolean hit, long ms,
                                         String detail, CrackEngine.Verdict verdict,
                                         io.github.wlmosv_png.wpaforge.audit
                                                 .EvidenceGrade.Level grade) {
            onAttemptResult(candidate, hit, ms, detail, verdict);
        }

        /**
         * 实时**结论分布**（UI 第二轮：让「已证实错误 / 未确定」在运行时就能看见）。
         *
         * <p>为什么需要单独一条回调：{@code onProgress} 只带 tested/total/rate/eta，
         * 界面拿不到「有多少条是已证实错误、多少条是没结论」。任务结束后能从
         * {@code task.miss*} 读到，但运行中是一片空白 —— 用户看着 43/335
         * 却不知道这 43 条到底证伪了多少。
         *
         * <p>数字口径与 {@code VerdictTally} 完全一致：
         * <ul>
         *   <li>{@code confirmed}：AUTH_FAIL 且 grade=DIRECT（候选级证伪）；</li>
         *   <li>{@code inconclusive}：TIMEOUT/UNKNOWN/INCOMPLETE/TERMINATED_UNKNOWN
         *       /ERROR/TARGET_GONE + NETWORK_AUTH_FAIL + 推断失败。</li>
         * </ul>
         * <b>不含 SUCCESS / ABORTED</b>（前者单独显示，后者未结案）。
         *
         * <p>用 default 实现：老实现类不必改。
         */
        default void onTally(int confirmed, int inconclusive, int networkAuthFail) { }

        /**
         * 完整统计口径（2026-11-21 新增）。
         *
         * <p>恒等式（服务端已保证，UI 可直接展示）：
         * <pre>
         *   tested == executed + environmentErrors + hit
         * </pre>
         *
         * <p>旧回调 {@link #onTally(int,int,int)} 无法表达
         * 「环境错误」与「命中」两项，于是界面上的「已执行」
         * 与「已证实 + 未确定」在对不上时**没有任何解释入口**。
         *
         * @param confirmed      已证实错误（AUTH_FAIL + DIRECT）
         * @param inconclusive   未确定（TIMEOUT/UNKNOWN/INCOMPLETE/TERMINATED_UNKNOWN
         *                       + NETWORK_AUTH_FAIL + 推断失败）
         * @param networkAuthFail 网络级认证失败（含在 inconclusive 里，单列便于表达）
         * @param environmentErrors 环境错误（通道异常 / 命令没生效 / 目标消失）
         * @param executed       已执行（不含命中与环境错误）
         * @param hit            命中条数（0 或 1）
         */
        default void onTallyFull(int confirmed, int inconclusive, int networkAuthFail,
                                 int environmentErrors, int executed, int hit) {
            onTally(confirmed, inconclusive, networkAuthFail);
        }

        /**
         * 按**用户可理解类别**的统计（2026-11-22）。
         *
         * <p>与 {@link #onTallyFull} 的区别：那一个是既有契约（已证实 / 未确定 /
         * 网络级 / 环境 / 已执行 / 命中），本方法额外给出：
         * <ul>
         *   <li>{@code suspectedWrong}：有失败证据但归因不足（未持久化）</li>
         *   <li>{@code notFinished}：超时 / 未收敛 / 终止无归因 / 中断</li>
         *   <li>{@code undecided}：UNKNOWN 且非环境原因</li>
         * </ul>
         * 这三个数字让用户能区分「为什么没结论」。
         */
        /** 1.9.69：实时「未命中」条数（跑一条就该 +1，让用户看见它在动）。 */
        default void onTallyNoMatch(int noMatch) { }

        default void onTallyCategorized(int suspectedWrong, int notFinished,
                                        int undecided, int envErrors) {
        }
        void onProgress(int tested, int total, double rate, long etaMs);

        /**
         * 执行游标 / 待复验 / 阶段（1.9.69）。
         *
         * <p>界面只有拿到它，才能把「已试 / 已排除 / 待复验 / 待执行」四个数
         * 和阶段进度一次画对 —— 旧的 {@link #onProgress} 只有一个 tested，
         * 分母还来自计划口径，于是同一屏出现过 15.5% 与 1.2% 两个百分比。
         *
         * @param execIndexP  执行游标（原始字典下标，= 已执行条数）
         * @param recheckCount 待复验条数
         * @param phase       1 = 第一轮，2 = 复验轮
         * @param phaseTotal  当前阶段总条数
         * @param phaseDone   当前阶段已完成条数
         */
        default void onCursorState(int execIndexP, int recheckCount, int phase,
                                   int phaseTotal, int phaseDone) { }

        void onTaskDone(TaskQueue.Task task, String hitPassword, String outcome);
        void onLog(String line);
        /**
         * 收尾（把用户原来的网络配置写回去）结束。
         *
         * <p>用 default 实现：这是给界面加的一条**补充信息**，
         * 老实现类不必为了它改代码。
         *
         * @param summary 人类可读的结论，例：{@code 已恢复 : OK}
         */
        default void onRestoreDone(String summary) { }
    }

    /**
     * UI 回调列表。
     *
     * <p><b>1.9.86：改为 CopyOnWriteArrayList。</b>旧实现是普通
     * {@code ArrayList}，而 {@code addCallback/removeCallback} 跑在 UI 线程、
     * {@code for (UiCallback cb : callbacks)} 跑在 worker/引擎线程 ——
     * Activity 重建时两边并发会抛 {@code ConcurrentModificationException}，
     * 该异常被 {@code runQueue} 的 {@code catch (Exception)} 吞成一行
     * 「队列执行异常」，任务就永久停在 RUNNING、计划收不到结论。
     * 写少读多，CopyOnWrite 是最省心的正确解。
     */
    private final List<UiCallback> callbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile boolean running = false;
    private Thread worker;
    /** 统一引擎实例（取消/暂停走它） */
    private volatile CrackEngine engineRef;
    /**
     * 当前正在执行的任务。
     *
     * <p>1.9.86：加 {@code volatile}。它由 worker 线程写、由 UI 线程的
     * {@code pause()/stopAll()/current()} 读 —— 没有 volatile 时 UI 可能
     * 读到 null 或旧引用，表现就是「点暂停/停止没反应，只打了个日志」。
     */
    private volatile TaskQueue.Task currentTask;

    /** 连续 exec 超时计数（通道熔断用） */
    private int execTimeouts = 0;
    private static final int EXEC_TIMEOUT_LIMIT = 5;
    private volatile boolean whitelistEnsured = false;
    /** 保活悬浮窗（1×1 透明） */
    private android.view.View keepAliveOverlay;
    private android.view.WindowManager keepAliveWm;
    private android.os.PowerManager.WakeLock wakeLock;
    private android.net.wifi.WifiManager.WifiLock wifiLock;
    /**
     * 保活静音音轨。
     *
     * <p>为什么需要它（2026-10-23 实测定论）：ColorOS 15 会冻结「没有可见窗口」
     * 的后台进程 —— 实测后台时进程 CPU 10 秒消耗 0 ticks，su 调用随之超时，
     * 任务停滞。前台服务 + WakeLock + 待机桶 EXEMPTED 全都拦不住。
     *
     * <p>而**正在播放媒体**的进程属于另一个待遇档位，系统不冻它。
     * 这里持续写入全 0（完全无声）的 PCM，不申请音频焦点，不会影响其它 App 出声。
     */
    private android.media.AudioTrack silentTrack;
    private Thread silentThread;
    private volatile boolean silentRunning = false;
    private List<Candidate> currentDict = new ArrayList<>();
    /**
     * 本轮「过滤前的原始候选列表 P」（P1-2）。
     *
     * <p>{@code null} = 本轮没发生过滤（K == P），换算恒等。
     */
    private java.util.List<Candidate> originalDictForResume;
    /** 本轮「过滤后的候选列表 K」（P1-2）。引擎的 cursor 是它的下标。 */
    private java.util.List<Candidate> keptDictForResume;
    private long taskStartAt;
    /** 上次把 offset 写盘的时刻（节流用） */
    private long lastOffsetSaveAt = 0L;
    /** 上次写盘时的 offset（节流用，避免无变化也写） */
    private int lastSavedOffset = -1;

    public class LocalBinder extends Binder {
        public CrackService service() { return CrackService.this; }
    }

    private final LocalBinder binder = new LocalBinder();

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        L.init(this);
        instance = this;
        // R11：先装好两个基础设施，后面所有恢复动作才有落脚点。
        //   SecretBox         —— 恢复记录里的原口令靠它加密（装不上就拒绝落明文）
        //   RestoreJournal    —— 恢复记录载体（进程被杀后靠它补做）
        try {
            io.github.wlmosv_png.wpaforge.audit.SecretBox.install(
                    io.github.wlmosv_png.wpaforge.audit.SecretBox.device(this));
        } catch (Throwable ignored) {}
        try {
            io.github.wlmosv_png.wpaforge.audit.RestoreJournal.install(
                    io.github.wlmosv_png.wpaforge.audit.RestoreStoreFile.file(this));
        } catch (Throwable ignored) {}
        createChannel();
        recoverInterrupted();
        // F1/F2：补做未完成的恢复一律**异步 + 单飞**（RestoreRunner 内部一把锁），
        // 这里不再同步跑 —— 原来在 onCreate（主线程）里最多阻塞十几秒会 ANR。
        io.github.wlmosv_png.wpaforge.audit.RestoreRunner.requestStartupRecovery("service-start");
    }

    // ──────────────────────────────── R11：配置恢复 ────────────────────────────────

    /**
     * 本次任务的恢复记录（**内存副本 = 权威来源**）。
     *
     * <p>为什么内存这份是权威：盘上那份可能因为写入失败而停留在**上一个任务**的内容。
     * 收尾恢复只认这一份，并且要核对 `taskId` 属于本任务（F3）。
     */
    private volatile io.github.wlmosv_png.wpaforge.audit.RestoreJournal.Entry restoreEntry;

    /**
     * 在任何破坏性动作之前：快照原配置 → 加密 → 落盘 → 过 fail-closed 闸门。
     *
     * <p>顺序不能变：引擎第一条候选就会 `cmd wifi forget-network`，
     * 删掉之后原口令再也拿不回来，所以**快照必须在删除之前**，
     * 而**持久化必须在动手之前**（进程被杀时才补得回来）。
     *
     * @return 闸门结论；{@code proceed=false} 时调用方**不得**进入引擎
     */
    private io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Decision armRestore(TaskQueue.Task task) {
        io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.Snapshot snap = null;
        boolean journalSaved = false;
        try {
            if (task == null || task.ssid == null || task.ssid.isEmpty()) {
                return new io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Decision(
                        false, io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Reason
                        .CHANNEL_UNREADABLE, L.s("任务缺少目标 SSID", "task has no target SSID"));
            }
            // 1) 冲突 / 记录不可解析 / 记录堆积（1.9.28）。
            //    判据只按「同一目标 + 未解决风险」—— 别人的失败记录不再一票否决：
            //    记录已按 taskId 分槽，本次写盘不会覆盖任何别人的记录。
            io.github.wlmosv_png.wpaforge.audit.RestoreRunner.Block blk =
                    io.github.wlmosv_png.wpaforge.audit.RestoreRunner
                            .checkNewTask(task.id, task.ssid);
            if (!blk.note.isEmpty()) log(L.s("提示: ", "note: ") + blk.note);
            if (blk.blocked) {
                // 被挡下：不快照、不写盘（写下去会覆盖/污染盘上那份别人的记录）。
                return new io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Decision(
                        false, blk.reason, blk.detail);
            }

            String sec = io.github.wlmosv_png.wpaforge.audit.ConfigRestorer
                    .securityArg(task.toNetRecord().security);
            String lineage = (task.lastRunId == null || task.lastRunId.isEmpty())
                    ? task.id : task.lastRunId;
            snap = io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.snapshot(
                    task.id, task.ssid, task.bssid, sec, lineage);
            journalSaved = io.github.wlmosv_png.wpaforge.audit.RestoreJournal.save(snap.entry);
            restoreEntry = snap.entry;
            log(L.s("配置恢复登记: ", "Restore journal: ")
                    + io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.describe(snap.entry)
                    + L.f(" · task=%s · 落盘=%s", " · task=%s · persisted=%s",
                          task.id, journalSaved ? "yes" : "NO"));
        } catch (Throwable t) {
            log(L.s("配置恢复登记异常: ", "restore journal threw: ") + t);
        }

        if (snap == null) {
            return new io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Decision(
                    false, io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Reason
                    .JOURNAL_UNWRITABLE, L.s("快照未能采集", "snapshot failed"));
        }
        return io.github.wlmosv_png.wpaforge.audit.RestoreGuard.decide(
                snap.facts(false, journalSaved,
                        io.github.wlmosv_png.wpaforge.audit.RestoreJournal.pendingUnknown(),
                        io.github.wlmosv_png.wpaforge.audit.RestoreJournal.pendingCount()));
    }

    /**
     * 收尾恢复。**每一个终态都必须走到这里**：命中、未命中、暂停、取消、异常。
     *
     * <p>同步执行（不另起线程）：它必须在服务真正停下来之前完成，
     * 否则 {@code stopSelf} 会把这个线程一起结束掉。
     * 与「启动补做」通过 {@code RestoreRunner} 的同一把锁串行化（F1）。
     *
     * @param taskId 当前任务 id —— 记录归属不符时**不动**目标配置
     */
    /**
     * 收尾恢复。**每一个终态都必须走到这里**：命中、未命中、暂停、取消、异常。
     *
     * <p>两条路（1.9.25 起）：
     * <ul>
     *   <li><b>命中</b>（{@code hit=true}）→ 系统里那条配置就是**正确口令**，
     *       走「保留」：一步删除都不做，手机会保持连着、以后自动重连；</li>
     *   <li><b>其余终态</b> → 标准恢复：删掉候选残留，再用原口令把目标加回去。</li>
     * </ul>
     * 保留条件不成立（回读不到目标配置）时自动退回标准恢复，不会留下中间态。
     *
     * @param hit 本轮是否命中 —— 由任务状态给出，**判定链本身不参与**
     */
    private void restoreAfterRun(String taskId, String outcome, boolean hit) {
        try {
            io.github.wlmosv_png.wpaforge.audit.RestoreJournal.Entry mine = restoreEntry;
            if (mine == null) return;
            log(hit
                    ? L.s("收尾保留（命中）：那条配置就是正确口令，不删除…",
                          "keeping hit config (it is the correct passphrase), no deletion…")
                    : L.s("收尾恢复（", "restoring after ") + outcome + L.s("）…", ")…"));
            io.github.wlmosv_png.wpaforge.audit.RestorePlan.Outcome o =
                    io.github.wlmosv_png.wpaforge.audit.RestoreRunner.runExclusiveForTask(
                            mine, taskId,
                            e2 -> io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.settle(hit, e2));
            if (o == null) {
                String why = io.github.wlmosv_png.wpaforge.audit.RestoreRunner.lastSummary();
                log(L.s("本次未执行收尾恢复: ", "no restore this time: ") + why);
                for (UiCallback cb : callbacks) cb.onRestoreDone(why);
                return;
            }
            restoreEntry = mine;
            log(L.s("配置收尾结论: ", "Config settle result: ") + o.summary());
            for (UiCallback cb : callbacks) cb.onRestoreDone(o.summary());
        } catch (Throwable t) {
            log(L.s("配置恢复异常（不影响任务本身）: ",
                    "restore threw (task itself unaffected): ") + t);
        }
    }

    /**
     * R7：启动时把盘上残留的 {@code RUNNING} 归一为可恢复状态。
     *
     * <p>{@code RUNNING} 只由正在跑的服务写入，进程被杀后没人再改它 ——
     * 界面会永久显示「进行中」而实际没有线程（审计 R7）。这里：
     * RUNNING → PAUSED + interrupted=true，offset 原样保留（可续跑），
     * 并明确告知用户「上一轮的实时证据不继承，续跑会重新验证」。
     */
    private void recoverInterrupted() {
        try {
            java.util.List<TaskQueue.Task> all = TaskQueue.load(this);
            int n = TaskQueue.normalizeInterrupted(all);
            if (n > 0) {
                TaskQueue.save(this, all);
                log(L.f("检测到 %d 个上次未跑完的任务：已标记为「被中断」并置为可续跑"
                                + "（续跑会重新验证，不沿用上一轮的实时证据）",
                        "%d task(s) from a previous run were interrupted: marked as "
                                + "interrupted and made resumable (evidence is re-established "
                                + "on resume, not inherited)", n));
                notifyQueue();
            }
        } catch (Throwable t) {
            log(L.s("中断状态归一失败（不影响其它功能）",
                    "failed to normalise interrupted state (harmless)") + ": " + t);
        }
    }

    /** 是否成功进入前台模式 */
    private volatile boolean foregroundOk = false;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_PAUSE.equals(action)) {
            pause();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            stopAll();
            return START_NOT_STICKY;
        }

        // Android 12+ 禁止从后台启动前台服务。
        // 从 Activity 里点按钮触发时是没问题的；但被系统重启、
        // 或从后台拉起时会抛 ForegroundServiceStartNotAllowedException。
        // 这里捕获它并降级为普通后台服务 —— 功能仍可用，只是不如
        // 前台服务稳（系统可能更早回收）。
        try {
            Notification pre = buildNotification(L.s("准备中", "Preparing"),
                    L.s("正在初始化…", "Initialising…"), 0, 0);
            if (Build.VERSION.SDK_INT >= 29) {
                // 必须与 manifest 的 foregroundServiceType 一致；
                // mediaPlayback 是为了让系统把本进程当「正在放媒体」，避免后台被冻结。
                startForeground(NOTI_ID, pre,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                                | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTI_ID, pre);
            }
            foregroundOk = true;
        } catch (Exception e) {
            foregroundOk = false;
            android.util.Log.w("WPAForgeSvc", L.s("无法进入前台模式，降级运行: ", "Cannot enter foreground mode, degraded: ") + e);
            // 仍然给出通知（如果允许），至少让用户看得到
            try {
                NotificationManager nm =
                        (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.notify(NOTI_ID, buildNotification(L.s("准备中", "Preparing"), L.s("正在初始化…", "Initialising…"), 0, 0));
                }
            } catch (Exception ignored) {}
        }

        startQueue();
        // 被系统杀掉后不要自动重启（避免意外消耗），由用户手动再开
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        super.onDestroy();
        instance = null;
        running = false;
        if (worker != null) worker.interrupt();
    }

    // ---------------- 对外接口 ----------------

    public void addCallback(UiCallback cb) {
        if (cb != null && !callbacks.contains(cb)) callbacks.add(cb);
    }

    public void removeCallback(UiCallback cb) {
        callbacks.remove(cb);
    }

    /**
     * 是否正在破解。
     *
     * 以**队列状态**为唯一真相，不看 running 标志 ——
     * running 只表示"工作线程存在"，停止后要等线程自然退出才变 false，
     * 拿它判断会让 UI 状态滞后，也会让停止按钮失效。
     */
    public boolean isWorking() {
        for (TaskQueue.Task t : TaskQueue.load(this)) {
            if (t.state == TaskQueue.State.RUNNING) return true;
        }
        return false;
    }

    public TaskQueue.Task current() {
        return currentTask;
    }

    /** 本目标的"已试候选"集合（跑的时候往里记，下次不重复） */
    private volatile TriedSet triedSet;
    /** P0：过滤**之前**的候选列表快照（仅用于换算等效续跑位置）。 */
    private java.util.List<Candidate> workBeforeFilter = null;
    /**
     * 载入 triedSet 时用的目标键。
     *
     * <p>落盘必须用它，**不能用"界面上当前的目标"** —— 用户可以排了 B209 的队、
     * 再切到 B211 看，这样写就会把 B209 的记录写到 B211 档案里，
     * 直接违反"跨目标绝不共享"这条不变式。
     */
    private volatile String triedKey;
    private int triedSinceFlush = 0;

    /**
     * 本目标的**候选执行历史账本**（跨字典去重的依据）。
     *
     * <h3>与 triedSet 的分工（不要混）</h3>
     * <ul>
     *   <li>{@link #triedSet} 只收 {@code DIRECT} 结论 —— 它是**永久排除**，
     *       进了就不再来。</li>
     *   <li>账本收所有「已执行完成」的结论，**不参与永久排除**；
     *       默认档除了 CONFIRMED_WRONG 一条都不跳。它的价值是：换字典时
     *       能跳过「上轮已经跑过、但没有候选级证据」的候选，并把这两类
     *       跳过的条数分别报给界面。</li>
     * </ul>
     * 两者的目标隔离口径完全一致（同一个 targetKey），绝不跨网络共享。
     */
    private volatile AttemptLedger ledger;
    /** 账本用的目标键 —— 与 {@link #triedKey} 同源，由 executeTask 一并赋值。 */
    private volatile String ledgerKey;
    private int ledgerSinceFlush = 0;
    /**
     * 本轮的跨字典去重档位（任务入队时定，执行期不变）。
     *
     * <p>默认 {@link AttemptLedger.SkipPolicy#CONSERVATIVE} —— 绝不静默跳过
     * 任何未确定候选，行为与 1.9.38 一致。
     */
    private volatile AttemptLedger.SkipPolicy skipPolicy = AttemptLedger.SkipPolicy.CONSERVATIVE;
    /** 本轮是否强制重跑：绕过历史过滤，但**不删除、不篡改**任何历史记录。 */
    private volatile boolean forceRerun = false;

    /**
     * 多字典执行计划（计划模式下非 null）。
     *
     * <p><b>计划是唯一真相源</b>：顺序、每本进度、档位、强制重跑都从它读；
     * {@code queue.json} 里的任务只是**派生物**。这样就不存在「两个文件各写一半」
     * 的中间态 —— 任意时刻被杀，盘上要么是新计划要么是旧计划。
     */
    private volatile DictPlan plan;
    /** 当前计划文件的目标键（加载时定下，落盘时用同一份，避免跨目标串写）。 */
    private volatile String planFileKey = "";
    /** 本轮是否处于计划模式（计划文件可用，且目标与当前队列一致）。 */
    private volatile boolean planMode = false;
    /** 本轮是否发生过通道级阻塞（要把计划标成 BLOCKED，而不是伪装成未命中）。 */
    private volatile boolean planBlockedThisRun = false;
    /**
     * 本轮用户是否**主动暂停过**。
     *
     * <p>计划模式需要区分两种 PAUSED：<b>上一轮遗留</b>（应恢复，否则「继续」
     * 永远点不动）与<b>本轮用户刚按的</b>（必须真的停下来）。只靠盘上的状态
     * 分不出来，所以在内存里记一笔：{@link #pause()} 置真，每轮 runQueue 开头清零。
     */
    private volatile boolean userPausedThisRun = false;
    /**
     * 服务**正在使用**的那份候选列表（只读用途：界面回前台后重建显示）。
     *
     * <p>为什么由服务给而不是界面自己读盘：界面与引擎必须是同一份数据来源 ——
     * 界面自己再读一遍盘，就可能出现「界面显示 1771 条、引擎实际跑的是另一份」
     * 这种对不上的情况。这里直接给出引擎正在用的引用。
     */
    public java.util.List<Candidate> dictForDisplay() {
        return currentDict;
    }

    /** 排队一个目标 */
    public TaskQueue.Task enqueue(NetRecord target, String dictPath, String dictName) {
        TaskQueue.Task t = TaskQueue.enqueue(this, target, dictPath, dictName);
        notifyQueue();
        return t;
    }

    /** 开始/继续执行队列 */
    /**
     * 用户在 worker 仍活着时点过「继续」—— 收尾时补一次启动。
     *
     * <p>场景：点「暂停」后马上又点「继续」（或通知栏按钮连按）。那一刻
     * 引擎正在收尾、worker 线程还没退出，{@link #startQueue()} 会被
     * 「已有任务在运行」挡回去并**静默失效** —— 任务停在 PENDING，
     * 没有任何线程会去跑它，用户看到的就是「点了继续没反应」。
     */
    private volatile boolean restartWanted = false;

    /** 开始/继续执行队列 */
    public void startQueue() {
        if (worker != null && worker.isAlive()) {
            if (TaskQueue.hasPending(this)) {
                // 队列里有 PENDING（＝有人点过继续）：记一笔，收尾时接上。
                restartWanted = true;
                log(L.s("上一轮正在收尾，「继续」已记下，收尾后自动开始",
                        "Previous run is wrapping up; resume queued"));
            } else {
                log(L.s("已有任务在运行", "A task is already running"));
            }
            return;
        }
        /* 计划优先于队列（2026-11-02 审计修复；同日 P0 再修）。
         *
         * 旧实现在这里直接用 hasWork() 判「有没有 PENDING 任务」—— 但
         * 「计划已推进、派生任务之前进程被杀」时队列里**恰好没有** PENDING，
         * 于是计划根本没被读到就收工了，下一本字典永久丢失（真机复现）。
         *
         * P0 再修：计划**只接管「计划派生」的待办**。用户显式入队的普通任务
         * (fromPlan=false) 永远不被计划终态阻塞 —— 旧实现无条件调
         * recoverPlanForRun()，一个已结束的残留计划会让普通任务也永远跑不起来。
         * 队列为空时仍走计划恢复（崩溃窗口：计划已推进、派生任务之前进程被杀）。 */
        /* 1.9.99：用「本轮目标」的待办判断，而不是队首任意任务 ——
         * 否则别的目标的残留任务会让本次运行按错误目标初始化计划。 */
        TaskQueue.Task nextPending = nextForRun();
        boolean planRelevant = PlanRecovery.planRelevant(nextPending);
        if (planRelevant && recoverPlanForRun()) return;

        if (!TaskQueue.hasWork(this)) {
            log(L.s("队列里没有待办任务", "No pending tasks in the queue"));
            stopSelfSafe();
            return;
        }
        stopRequested = false;
        running = true;
        worker = new Thread(this::runQueue, "wpaforge-crack");
        worker.start();
    }

    /** 暂停：当前任务保留进度，队列原地等待 */
    public void pause() {
        userPausedThisRun = true;      // 见字段注释：区分「遗留暂停」与「本轮暂停」
        flushTried();   // 暂停时把"已试"落盘，避免被系统回收后重跑一截
        // ★ 最关键的一步：把「暂停」真正送到引擎。
        //
        // 历史事故（2026-10-23 实机复现）：这里以前**只**通知免-root
        // 执行器（那两个引用在 Root 模式下都是 null），于是 pause() 退化成
        // 纯 UI 动作：队列标成 PAUSED、日志写「正在暂停…」，引擎毫不知情、
        // 继续逐条往下跑。当天实测：点暂停后 offset 25 秒里从 82 涨到 88。
        CrackEngine eng = engineRef;
        if (eng != null) eng.pause();
        // 立刻把当前任务标 PAUSED，UI 马上能看到
        TaskQueue.Task cur = currentTask;
        if (cur != null && cur.state == TaskQueue.State.RUNNING) {
            cur.state = TaskQueue.State.PAUSED;
            TaskQueue.update(this, cur);
            notifyQueue();
        }
        log(L.s("正在暂停…（进度会保留）", "Pausing… (progress kept)"));
    }

    /** 用户点过停止 */
    private volatile boolean stopRequested = false;

    /**
     * 立即停止。
     *
     * 做法：把正在跑的任务直接标记为 STOPPED（队列是唯一真相，
     * 改完 UI 立刻能看到），同时通知工作线程退出。
     * 不动 running 标志 —— 那会和线程状态打架。
     */
    public void stopAll() {
        // P3：这个标志只表示「本轮的停止意图」。
        // 它不再永久否决之后的「继续」—— 收尾逻辑改看队列里是否真有 PENDING
        // （见 runQueue 的 finally）。否则「停止 → 立刻继续」会卡死在 PENDING。
        stopRequested = true;

        CrackEngine eng = engineRef;
        if (eng != null) eng.cancel();

        /* 计划必须一起落 STOPPED（2026-11-02 审计修复）。
         *
         * 旧实现只动任务：worker 已经退出时 currentTask 为 null、队列里也没有
         * PENDING，于是 stopAll() 什么都没写 —— 真机上表现为「点了停止，
         * 队列仍是 PAUSED、计划仍是 RUNNING」，下次启动还会自动继续。
         * 用户明确要求：停止必须持久化，且不得被错误恢复成自动继续。 */
        planStop();

        /*
         * 1.9.87 修复（P0）：**统一作废全部活动任务**。
         *
         * 旧实现有两个洞，真机实证（2026-12-09 12:30/12:31）：
         *   ① 当前任务只在 {@code state == RUNNING} 时才改成 STOPPED ——
         *      用户是「先暂停、再停止」时，那一刻任务是 PAUSED，
         *      **这条 PAUSED 任务被原样留在队列里**；
         *   ② 排队循环只处理 PENDING，PAUSED / RUNNING 都不碰。
         *
         * 结果：队列里留下一条 PAUSED 的计划任务（queue.json 实测两条同名任务，
         * 一条 STOPPED 一条 PAUSED，execIndex 都是 4）。下次启动它被
         * nextPending 选中，计划已经被清空 → 被当成普通任务跑掉。
         *
         * <p>现在：判据统一到 {@link TaskQueue#isLive}（PENDING|RUNNING|PAUSED），
         * 与 {@code nextPending} / {@code hasWork} / {@code stopPlanTasks} 完全一致。
         * 「停止」的语义是**这条队列不再有活干**，不允许任何状态漏网。
         */
        List<TaskQueue.Task> all = TaskQueue.load(this);
        boolean changed = false;
        for (TaskQueue.Task t : all) {
            if (t != null && TaskQueue.isLive(t.state)) {
                t.state = TaskQueue.State.STOPPED;
                changed = true;
            }
        }
        if (changed) TaskQueue.save(this, all);

        log(L.s("正在停止…", "Stopping…"));
        notifyQueue();
    }

    // ---------------- 队列执行 ----------------

    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "wpaforge:crack");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(12 * 3600 * 1000L); // 最多保活 12 小时
            }
        } catch (Throwable ignored) {}

        try {
            if (wifiLock == null) {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    wifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wpaforge:wifilock");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) {
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {}

        startSilentAudio();
    }

    /**
     * 启动静音音轨（保活最后一层）。
     *
     * <p>实测（2026-10-23）：ColorOS 15 会把「没有可见窗口」的后台进程冻死 ——
     * 后台时进程 CPU 10 秒消耗 0 ticks，su 调用随之超时、任务停滞。
     * 前台服务 + WakeLock + 待机桶 EXEMPTED 全都拦不住；而本机的
     * 1x1 悬浮窗 addView 一直抛异常（不可用）。
     *
     * <p>持续播放**无声** PCM 让进程被系统归入「媒体播放」档位，从而不被冻结。
     * 不申请音频焦点，不会打断其它 App 的播放。
     *
     * <p>任何一步失败都静默降级 —— 它只是加分项，绝不能影响主流程。
     */
    private void startSilentAudio() {
        if (silentRunning) return;
        try {
            if (silentTrack == null) {
                int sr = 8000;
                int minBuf = android.media.AudioTrack.getMinBufferSize(sr,
                        android.media.AudioFormat.CHANNEL_OUT_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT);
                if (minBuf <= 0) minBuf = 4096;
                silentTrack = new android.media.AudioTrack.Builder()
                        .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setAudioFormat(new android.media.AudioFormat.Builder()
                                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sr)
                                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(minBuf)
                        .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                        .build();
            }
            silentTrack.play();
            silentRunning = true;
            final short[] buf = new short[400];
            silentThread = new Thread(() -> {
                while (silentRunning) {
                    try {
                        silentTrack.write(buf, 0, buf.length);
                    } catch (Throwable t) {
                        break;
                    }
                }
            }, "wpaforge-silent-audio");
            silentThread.setDaemon(true);
            silentThread.start();
            log(L.s("已启用静音音频保活（防止后台被系统冻结）",
                    "silent-audio keep-alive enabled (prevents background freeze)"));
        } catch (Throwable t) {
            silentRunning = false;
            log(L.s("静音音频保活不可用: ", "silent-audio keep-alive unavailable: ")
                    + t.getClass().getSimpleName());
        }
    }

    private void stopSilentAudio() {
        silentRunning = false;
        try {
            if (silentThread != null) {
                silentThread.interrupt();
                silentThread = null;
            }
        } catch (Throwable ignored) {}
        try {
            if (silentTrack != null) {
                if (silentTrack.getPlayState() == android.media.AudioTrack.PLAYSTATE_PLAYING) {
                    silentTrack.stop();
                }
                silentTrack.release();
                silentTrack = null;
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 显示一个 1×1 的透明悬浮窗，仅用于保活。
     *
     * <p>为什么需要它：实测（OnePlus PJX110 / ColorOS 15）后台应用会被系统冻结 ——
     * 30 秒内 CPU 实际运行 0 ms，连待机桶已是 EXEMPTED、WakeLock 持有中、
     * 前台服务在跑都拦不住。而带**可见窗口**的进程属于另一个待遇档位，
     * 系统通常不冻它。
     *
     * <p>权限用 root 直接授（`appops set <pkg> SYSTEM_ALERT_WINDOW allow`），
     * 不让用户去设置里翻。
     */
    private void showKeepAliveOverlay() {
        try {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                        new String[]{"su", "-c", "appops set " + getPackageName()
                                + " SYSTEM_ALERT_WINDOW allow"}, 6000);
            }
            if (keepAliveOverlay != null) return;
            if (keepAliveWm == null) {
                keepAliveWm = (android.view.WindowManager)
                        getSystemService(android.content.Context.WINDOW_SERVICE);
            }
            // ★ 关键修复（2026-10-23 实测定论）★
            // 本方法从工作线程 wpaforge-crack 调用，而 WindowManager.addView()
            // 内部会 new ViewRootImpl -> new Handler，要求线程已 Looper.prepare()。
            // 工作线程没有 Looper，因此稳定抛：
            //   java.lang.RuntimeException: Can't create handler inside thread
            //   Thread[wpaforge-crack,5,main] that has not called Looper.prepare()
            // 异常被 catch(Throwable) 吞成一行「悬浮窗不可用: RuntimeException」——
            // 于是保活悬浮窗从上线起一次都没成功，后台无可见窗口 -> ColorOS 冻死进程
            // -> su 调用超时 -> 任务停滞（用户现象：切出去就不跑了）。
            // 正解：addView 一律 post 到主线程执行。
            final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
            main.post(() -> {
                try {
                    if (keepAliveOverlay != null) return;
                    if (keepAliveWm == null) return;
                    keepAliveOverlay = new android.view.View(CrackService.this);
                    android.view.WindowManager.LayoutParams lp =
                            new android.view.WindowManager.LayoutParams(
                                    1, 1,
                                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                                    android.graphics.PixelFormat.TRANSPARENT);
                    lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                    lp.x = 0;
                    lp.y = 0;
                    keepAliveWm.addView(keepAliveOverlay, lp);
                    log(L.s("已显示保活悬浮窗（1×1 透明，防止后台被系统冻结）",
                            "keep-alive overlay shown (1x1 transparent)"));
                } catch (Throwable t) {
                    log(L.s("悬浮窗不可用: ", "overlay unavailable: ")
                            + android.util.Log.getStackTraceString(t));
                }
            });
        } catch (Throwable t) {
            log(L.s("悬浮窗不可用: ", "overlay unavailable: ")
                    + android.util.Log.getStackTraceString(t));
        }
    }

    private void hideKeepAliveOverlay() {
        try {
            // 与 addView 同理：removeView 也必须在有 Looper 的线程。
            final android.view.View v = keepAliveOverlay;
            final android.view.WindowManager wm = keepAliveWm;
            if (wm != null && v != null) {
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> { try { wm.removeView(v); } catch (Throwable ignored) {} });
            }
        } catch (Throwable ignored) {
        } finally {
            keepAliveOverlay = null;
        }
    }

    private void releaseLocks() {
        hideKeepAliveOverlay();
        stopSilentAudio();
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {}
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 确保系统侧白名单包含本应用。
     *
     * <p>实测（OnePlus PJX110 / ColorOS 15）两个坑：
     * <ul>
     *   <li>不在**电池优化白名单** → 进入 Doze 后被限制</li>
     *   <li>不在 ColorOS 的**深度睡眠白名单**（{@code lspdoze.deepsleep.whitelist}）
     *       → 关屏后系统会强制断开该 UID 的网络并拦截网络操作
     *       （{@code force_uid_disconnect=1}、{@code intercept_disable_network=1}）</li>
     * </ul>
     * 两项都能用 root 直接写，不需要用户去系统设置里翻。
     */
    private void ensureSystemWhitelist() {
        if (whitelistEnsured) return;
        whitelistEnsured = true;
        final String pkg = getPackageName();
        new Thread(() -> {
            try {
                io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                        new String[]{"su", "-c", "dumpsys deviceidle whitelist +" + pkg}, 8000);
            } catch (Throwable ignored) {}
            try {
                String cur = io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                        new String[]{"su", "-c",
                                "settings get global lspdoze.deepsleep.whitelist"}, 6000);
                if (cur != null && !cur.contains(pkg)) {
                    String merged = cur.trim().isEmpty() ? pkg : cur.trim() + "," + pkg;
                    io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                            new String[]{"su", "-c",
                                    "settings put global lspdoze.deepsleep.whitelist '" + merged + "'"},
                            6000);
                    log(L.s("已加入系统深度睡眠白名单（关屏后不再被断网）",
                            "added to system deep-sleep whitelist"));
                }
            } catch (Throwable ignored) {}
        }, "wpaforge-whitelist").start();
    }

    // ---------------------------------------------------------------- 界面快照
    // 静态只读快照：界面不必持有 Service 引用，也不会因为服务被回收而拿到空值。
    // 里面只有「条数」与「计划摘要」—— 不含任何候选、口令或内部标识。

    private static volatile int LAST_SKIPPED_CONFIRMED = 0;
    private static volatile int LAST_SKIPPED_UNDETERMINED = 0;
    private static volatile String LAST_PLAN_SUMMARY = "";

    /** 本次因「已证实错误」被跳过的候选条数（界面用）。 */
    public static int lastSkippedConfirmed() { return LAST_SKIPPED_CONFIRMED; }

    /** 本次因「没跑出结果」被跳过的候选条数（界面用；默认档恒为 0）。 */
    public static int lastSkippedUndetermined() { return LAST_SKIPPED_UNDETERMINED; }

    /** 多字典计划的一行摘要；空串 = 本次没启用计划。 */
    public static String planSummary() { return LAST_PLAN_SUMMARY; }

    /** 上次运行的过滤档位（0=保守 / 1=省时）；界面显示用。 */
    private static volatile int LAST_SKIP_POLICY_ID = 0;
    /** 上次运行的可执行候选总数（过滤后）；界面显示用。 */
    private static volatile int LAST_WORK_TOTAL = 0;
    /** 上次运行是否为计划模式。 */
    private static volatile boolean LAST_PLAN_MODE = false;

    public static int lastSkipPolicyId() { return LAST_SKIP_POLICY_ID; }
    public static int lastWorkTotal() { return LAST_WORK_TOTAL; }
    public static boolean lastPlanMode() { return LAST_PLAN_MODE; }

    /**
     * 跑完一个任务之后，**整条队列**是否应当就此停下来。
     *
     * <h3>为什么要抽成一个纯函数</h3>
     * {@link #runQueue()} 是 Android Service 的私有方法，桌面 JVM 起不来，
     * 所以「命中之后到底停不停」这条判定如果只写在循环里，就只能靠肉眼审读。
     * 抽出来之后它是可穷举、可断言的生产代码 —— {@code QueueTerminationTest}
     * 直接调用它，不是复制一份模拟逻辑。
     *
     * <p>目前只有命中会终止整条队列：
     * <ul>
     *   <li>{@code DONE_HIT} → **停**（命中，再跑下去只会破坏已连上的配置）；</li>
     *   <li>{@code DONE_MISS} → 继续（未命中就是继续试下一本的意思）；</li>
     *   <li>{@code PAUSED} / {@code STOPPED} → 交给外层既有逻辑（暂停/停止各自有出口）。</li>
     * </ul>
     */
    public static boolean queueStopsAfter(TaskQueue.State st) {
        return st == TaskQueue.State.DONE_HIT;
    }

    /**
     * 本轮该跑哪一条待办（1.9.99）。
     *
     * <p>优先「界面当前目标」（{@code Prefs} 里由 {@code TargetState} 写入的键）——
     * 那样「顶部显示的网络」与「实际开跑的网络」永远是同一个。
     * 当前目标没有活动任务时才回退到队列里任意活动任务（保持旧行为，
     * 崩溃恢复、残留任务清理都依赖这个回退）。
     */
    private TaskQueue.Task nextForRun() {
        String key = Prefs.targetKey(this);
        TaskQueue.Task t = TaskQueue.nextPendingForTarget(this, key);
        if (t == null) t = TaskQueue.nextPending(this);
        return t;
    }

    private void runQueue() {
        acquireLocks();
        ensureSystemWhitelist();
        showKeepAliveOverlay();
        /* 1.9.87：开跑前先自愈「同一本字典多条活动任务」的脏队列。
         * 旧版本可能已经留下这种队列；不清掉，nextPending 会把同一本跑两遍。 */
        try {
            int dup = TaskQueue.dedupePlanTasks(this);
            if (dup > 0) {
                log(L.f("队列自愈：作废 %d 条重复的计划任务（同一本字典只保留一条）",
                        "queue self-heal: %d duplicate plan task(s) voided "
                                + "(one per dictionary)", dup));
                notifyQueue();
            }
        } catch (Throwable ignored) { }
        /* 1.9.99：**一次运行只服务一个目标**。
         *
         * 队列允许混着多个目标的条目（真机现场：92:93 与 6A:93 各有一条暂停任务）。
         * 旧实现每轮都取 nextPending（不看目标），于是计划按队首目标加载、
         * 界面按另一个目标显示 —— 用户看到「显示 A、跑 B」。
         *
         * 现在开跑前锁定一个目标键，整轮只用它取待办；别的目标的活动任务
         * 原样留在队列里，等用户切到那个目标再跑。
         */
        String runTargetKey = "";
        try {
            TaskQueue.Task first = nextForRun();
            if (first != null) {
                runTargetKey = TriedSet.targetKey(first.bssid, first.ssid);
            }
        } catch (Throwable ignored) { }
        planMode = loadPlanForRun(runTargetKey);
        planBlockedThisRun = false;
        userPausedThisRun = false;
        try {
            while (!stopRequested) {
                if (Thread.currentThread().isInterrupted()) break;
                // 计划模式下：计划一旦不在「运行中」，本轮就不再取新任务。
                // 这条防的是「用户点了停止/计划已终态，队列里还躺着别的待办」——
                // 那些待办不该被这次运行顺手牵走。
                if (planMode && plan != null && plan.state != DictPlan.State.RUNNING) {
                    log(L.f("计划状态为 %s：本轮不再取新任务",
                            "plan state is %s: not taking new tasks", plan.state.name()));
                    break;
                }
                TaskQueue.Task task = runTargetKey.isEmpty()
                        ? TaskQueue.nextPending(this)
                        : TaskQueue.nextPendingForTarget(this, runTargetKey);
                if (task == null) {
                    /* 本轮目标已无待办（1.9.99 修正）。
                     *
                     * 旧实现直接 break，于是「用户点了继续的那条任务在别的目标下」
                     * 时，本轮一条候选都不跑就报「队列已结束」（真机 02:06）。
                     *
                     * 现在：先看有没有**别的目标的 PENDING** —— PENDING 意味着
                     * 「已经排好、就等执行」，那是用户明确要继续的对象，改锁它继续。
                     * 只有 PAUSED 时不自动接管（那需要用户显式点继续）。
                     */
                    TaskQueue.Task other = TaskQueue.nextPending(this);
                    if (other != null && other.state == TaskQueue.State.PENDING) {
                        String nk = TriedSet.targetKey(other.bssid, other.ssid);
                        log(L.f("本轮目标已无待办；改跑「%s」的待执行任务（用户已把它置为待执行）",
                                "no pending task for this target; switching to \"%s\" "
                                        + "(it was queued for execution)", other.ssid));
                        runTargetKey = nk;
                        continue;
                    }
                    if (other != null) {
                        log(L.f("本轮目标已无待办；队列里还有「%s」的暂停任务，"
                                        + "切到该目标后再继续",
                                "no pending tasks for this target; other targets still "
                                        + "have paused tasks — switch to that target to resume",
                                other.ssid));
                    }
                    break;
                }
                /*
                 * 1.9.86 修复（P0）：**计划派生的任务绝不允许当普通任务跑掉**。
                 *
                 * 旧实现只看 task.state，不看 task.fromPlan。于是「计划已经终态
                 * （停止/命中/全部跑完）、但队列里还躺着一条 fromPlan 的 PAUSED」
                 * 时，loadPlanForRun 因终态返回 false → planMode=false →
                 * 这条计划任务被当成用户单字典任务执行：
                 *   · 界面显示「单字典 · 待执行 N」，用户不知道跑的是计划里的哪一本；
                 *   · 跑完 reportToPlan 因 planMode=false 直接返回，计划永远不推进；
                 *   · 正是用户报的「实际在跑，但我也不知道跑的是哪一本」。
                 *
                 * 现在：没有活着的计划（未接管/已终态/已清空）时，计划任务一律作废。
                 * 这不是"丢任务"—— 计划本身已经是终态或不可接管，它的任务本来就不该跑。
                 */
                if (task.fromPlan && (!planMode || plan == null
                        || plan.state != DictPlan.State.RUNNING)) {
                    task.state = TaskQueue.State.STOPPED;
                    TaskQueue.update(this, task);
                    log(L.f("作废残留的计划任务「%s」：计划当前不处于运行态",
                            "voided leftover plan task \\\"%s\\\": plan is not running",
                            task.dictName));
                    notifyQueue();
                    continue;
                }
                /* 1.9.99：计划模式却取到了非计划任务。
                 * MainActivity 在开始计划前会作废同目标的单字典待办；
                 * 走到这里说明是**别的入口**留下的（旧版本残留、直接调服务等）。
                 * 不静默：这条任务的字典会被 applyPlanOverrides 校正成计划当前本，
                 * 用户必须知道「你选的那本不会生效」。 */
                if (planMode && !task.fromPlan && plan != null) {
                    DictPlan.Item curItem = plan.current();
                    log(L.f("注意：队列里的「%s」不是计划派生的任务，"
                                    + "将按计划第 %d 本「%s」执行（你手选的字典不生效）",
                            "note: task \"%s\" is not plan-derived; it will run as plan #%d "
                                    + "\"%s\" (your chosen dictionary will not be used)",
                            task.dictName == null ? "-" : task.dictName,
                            plan.displayIndex(),
                            curItem == null ? "-" : curItem.name));
                }
                if (task.state == TaskQueue.State.PAUSED) {
                    /* 计划模式下，计划已经明确指向这一本 —— 那条 PAUSED 就是
                     * 「计划要跑的那一本」，应当恢复执行而不是中断整条队列。
                     * （2026-11-02 真机确证：这里 break 会让「继续」与
                     *  「进程被杀后恢复」双双失效。）
                     *
                     * 但**本轮用户刚按的暂停**必须尊重：用 userPausedThisRun
                     * 区分，否则「暂停」会被自己立刻撤销。 */
                    if (planMode && plan != null && !userPausedThisRun
                            && plan.state == DictPlan.State.RUNNING
                            && PlanRecovery.sameDict(task, plan.current())) {
                        task.state = TaskQueue.State.PENDING;
                        TaskQueue.update(this, task);
                        log(L.f("计划模式：接管当前字典「%s」的暂停状态，继续执行",
                                "plan mode: taking over the paused dictionary \"%s\"",
                                task.ssid));
                    } else {
                        log(L.f("任务「%s」处于暂停，跳过",
                                "Task “%s” is paused, skipping", task.ssid));
                        break;
                    }
                }
                executeTask(task);
                if (stopRequested) break;
                // 命中即终止**整条队列**。
                //
                // 旧实现只把命中的那条任务标成 DONE_HIT，循环照旧往下取下一个
                // PENDING 任务 —— 于是「第一本命中，第二本接着跑」。那不只是
                // 浪费时间：后一本会 forget 掉刚刚连上的配置，把已经拿到的
                // 正确口令从系统里抹掉（restoreAfterRun 之外的一次覆盖）。
                // 多字典计划最硬的一条要求就是命中不继续，所以这一步放在循环里，
                // 而不是只在新计划模块里绕过。
                if (queueStopsAfter(task.state)) {
                    log(L.f("任务「%s」已命中：终止整个队列，不再执行后续任务",
                            "task \"%s\" hit: stopping the whole queue", task.ssid));
                    break;
                }
            }
        } catch (Exception e) {
            log(L.f("队列执行异常: %s", "Queue error: %s", String.valueOf(e)));
        } finally {
            releaseLocks();
            currentTask = null;
            planMode = false;          // 每次运行重新评估，不把上一轮的结论带进来
            /*
             * 1.9.86 修复（P0）：**必须同时清掉计划对象本身**。
             *
             * 旧实现只清 planMode，`plan` 字段留着上一轮那个 DictPlan。
             * 而 planForDisplay() 无条件返回它 —— 于是计划已经 STOPPED / DONE_HIT
             * 之后，界面仍然读到"计划还在"，显示成
             * 「多字典计划 · 已结束（点此清理或重选）」甚至「当前第 N 本」，
             * 而队列里其实已经在跑普通任务。用户看到的就是
             * 「说结束了还在跑，而且不知道跑的是哪一本」。
             *
             * 清空之后，planForDisplay() 返回 null，界面只能如实显示
             * 队列里真实在跑的那条任务。
             */
            plan = null;
            planFileKey = "";
            notifyQueue();

            // 收尾前补一次：用户在 worker 还活着时点过「继续」，
            // 那一次 startQueue 被上面的分支挡下了。不补这一下，
            // 任务会永远停在 PENDING（用户看到「点了继续没反应」）。
            boolean wantRestart = restartWanted;
            restartWanted = false;   // 一次性：判定过就清，免得日后误触发
            // P3 修复：判据从「!stopRequested」改成「队列里真的有 PENDING」。
            //
            // 旧实现要求 !stopRequested —— 但 stopAll() 把 stopRequested 置 true 后
            // **没有任何地方会清它**（除了下次 startQueue）。于是：
            //   停止 → 收尾窗口内点「继续」→ startQueue 被「worker 还活着」挡回，
            //   只记 restartWanted；收尾时 stopRequested 仍为 true → 不重启。
            //   任务停在 PENDING，没有线程会跑它 = 用户看到「点继续没反应」，
            //   必须再点一次才生效（第二次 worker 已退出，走正常 startQueue）。
            //
            // 「有没有待办」是队列自己说了算的事实；stopRequested 只是上一轮的
            // 遗留意图，不该否决用户新下的「继续」。
            if (wantRestart && TaskQueue.hasPending(this)) {
                log(L.s("接上「继续」请求，重新开始队列",
                        "Picking up the resume request, restarting the queue"));
                stopRequested = false;   // 用户已明确要继续，清掉上一轮的停止意图
                worker = new Thread(this::runQueue, "wpaforge-crack");
                worker.start();
                return;
            }
            running = false;
            log(L.s("队列已结束", "Queue finished"));
            stopSelfSafe();
        }
    }

    private void executeTask(TaskQueue.Task task) {
        currentTask = task;
        // 计划模式下先按计划校正档位 / 强制重跑 / 续跑位置 —— 队列是派生物。
        applyPlanOverrides(task);
        /*
         * 1.9.86 修复（P1）：**先过准入，再置 RUNNING**。
         *
         * 旧顺序是「置 RUNNING → 落盘 → 后面第四道防线才发现字典不可用」。
         * 于是盘上出现一条 RUNNING 且 dictPath 已被清空的任务；
         * 若进程恰好在这中间被杀，下次启动就带着这条坏任务恢复 ——
         * 既没有候选可跑，也没人知道它为什么空。
         *
         * 现在把准入提到最前面：不可用就**不进入 RUNNING**，
         * 直接按"这本没跑"的语义收尾（STOPPED + 原因），计划按 MISS 前进。
         */
        if (task.dictPath != null && !task.dictPath.isEmpty()) {
            java.io.File df = new java.io.File(task.dictPath);
            io.github.wlmosv_png.wpaforge.audit.AssetStore st =
                    io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                            io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision ad =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.checkByName(
                            task.dictName, df, st);
            if (!ad.allowed) {
                log(L.f("拒绝执行：字典「%s」不可用 —— %s",
                        "Refusing to run: dictionary \"%s\" is not usable - %s",
                        task.dictName, ad.reason));
                /* 不动 dictPath（旧实现清空它，导致"这本是什么"永久丢失）。 */
                skipCurrentPlanItem(task, ad.reason);
                return;
            }
        }
        task.state = TaskQueue.State.RUNNING;
        TaskQueue.update(this, task);
        notifyQueue();

        log(L.s("===== 开始任务: ", "===== Starting task: ") + task.ssid + " =====");

        // P0（F3/F6）：**任何破坏性动作之前**先做快照 + 加密 + 持久化，并过 fail-closed 闸门。
        // 快照拿不到 / 配置读不到 / 口令加密失败 / 记录写不进盘 / 盘上还有别的未完成恢复
        // —— 任一成立都不进入破坏性操作。任务置 PAUSED（可续跑，不丢进度）。
        io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Decision gate = armRestore(task);
        if (!gate.proceed) {
            log(L.s("已阻止本次运行: ", "run blocked: ")
                    + io.github.wlmosv_png.wpaforge.audit.RestoreGuard.describe(gate));
            // P1：把「阻塞原因 + 下一步」写给用户 —— 不把定向拦截伪装成普通暂停。
            log(io.github.wlmosv_png.wpaforge.audit.RestoreRunner.blockHelp(gate));
            // 环境不可用 ≠ 用户暂停：标成阻塞，计划不得把它当成正常未命中。
            planBlockedThisRun = true;
            finishTaskEarly(task, TaskQueue.State.PAUSED, L.s("环境闸门未通过", "gate blocked"));
            return;
        }

        // ── R7：运行标识与续跑血缘 ────────────────────────────────────────────
        // 续跑时**开新 run**（绝不复用旧 id）：旧 run 只作为血缘保留在记录里，
        // 旧证据（日志窗口、连接状态）一律不继承 —— 由新 run + 每条候选自己的
        // 窗口标记重新确立。这样「恢复」不会假装已丢失的实时证据仍然有效。
        try {
            io.github.wlmosv_png.wpaforge.audit.AttemptId.ResumeTicket tk =
                    io.github.wlmosv_png.wpaforge.audit.AttemptId.adoptForResume(
                    task.lastRunId, task.offset, System.currentTimeMillis(),
                    task.ssid, 0);
            if (tk.newRunId != null && engineRef != null) {
                engineRef.presetRunId(tk.newRunId);
                task.lastRunId = tk.newRunId;
                task.interrupted = false;      // 已开始新的一轮，中断标记清掉
                TaskQueue.update(this, task);
                if (tk.previousRunId != null) {
                    log(L.f("续跑：自第 %d 条继续；上一轮运行标识 %s，本轮 %s（不继承其证据）",
                            "resume from #%d; previous run %s, current run %s "
                                    + "(evidence is not inherited)",
                            tk.resumeFromOffset, tk.previousRunId, tk.newRunId));
                } else {
                    log(L.f("本轮运行标识: %s", "run id: %s", tk.newRunId));
                }
            }
        } catch (Throwable t) {
            log(L.s("运行标识生成失败（不影响判定，但这次没有可追溯标识）",
                    "failed to create a run id (verdicts unaffected, but this run "
                            + "has no traceable id)") + ": " + t);
        }

        // 本次是否因「本目标试过」过滤而缩短了候选列表。
        // 必须在下面那个候选准备块**之外**声明：块内赋值、块外决定续跑位置。
        boolean filteredBeforeRun = false;

        // 准备候选。按任务入队时记录的开关决定，不再无条件叠加。
        // 续跑时必须用完全相同的规则重建列表，否则 offset 会对不上。
        {
            List<Candidate> base;
            /* 执行前准入 —— 第三道防线，也是**服务端权威**（2026-12-05 P0 整改 F-02）。
             *
             * 前两道在 UI 进程（选择器过滤、loadDictFile 校验）。但服务是独立进程，
             * 任务可能来自：
             *   · 队列里的历史任务（入队时字典还 ACTIVE，现在已被隔离）
             *   · 计划接力（DictPlan 存的是路径，成员可能已被停用）
             *   · 界面恢复（applyDict 从服务权威恢复，绕开选择器）
             * 所以这里必须再查一次。**服务是最后一道门，它说不行就不行。**
             *
             * 拒绝时不加载任何候选、不静默换成别的字典、不清空队列 ——
             * 只把 dictPath 置空让下面的分支走「候选为空」，并把原因写进日志。
             * 之所以要真的改任务：否则每次重试都会再撞一次同一道墙。 */
            if (task.dictPath != null && !task.dictPath.isEmpty()) {
                java.io.File __df = new java.io.File(task.dictPath);
                io.github.wlmosv_png.wpaforge.audit.AssetStore __st =
                        io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                                io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
                io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision __ad =
                        io.github.wlmosv_png.wpaforge.audit.DictAdmission.checkByName(
                                task.dictName, __df, __st);
                if (!__ad.allowed) {
                    log(L.f("拒绝执行：字典「%s」不可用 —— %s",
                            "Refusing to run: dictionary \"%s\" is not usable - %s",
                            task.dictName, __ad.reason));
                    task.dictPath = "";
                    task.dictSize = 0;
                    TaskQueue.update(this, task);
                }
            }

            if (task.dictPath != null && !task.dictPath.isEmpty()) {
                base = DictStore.load(new java.io.File(task.dictPath), 0);
                log(L.f("加载字典 %s -> %d 条", "Loaded dictionary %s -> %d entries",
                        task.dictName, base.size()));
            } else {
                // **重点**：dictPath 为空有两种情况
                //   a) 任务是用「内置生成器」建的 —— 候选只在内存里，从没落盘
                //   b) 真的是空任务
                //
                // 旧代码一律当 (b) 处理，于是「内置生成器 1771 条」的任务
                // 一进 executeTask 就 base 为空 → 直接走「候选为空，跳过」。
                // 表现就是：三种模式点开始都秒结束，看起来像模式坏的，
                // 其实是候选根本没被重建出来。
                //
                // 这里按入队时记录的名字/条数判断，并用完全相同的参数重建 ——
                // 必须与 startConnect() 里生成时用的参数一致，否则 offset 对不上。
                /* 2026-12-04：只有**确实是内置生成器**的任务才允许重建。
                 *
                 * 旧实现只要 task.dictSize > 0 就 quick(dictSize) —— 而
                 * quick(int) 的参数是 maxSize，于是 dictSize=55 会重建出
                 * 55 条通用弱口令头部，与任何派生内容无关；
                 * 界面显示的条数却来自当初那份派生列表。
                 * 这是"跑的不是显示的那本"的一类来源。
                 *
                 * 判据：dictName 必须是生成器的规范名（DerivedDicts.generatorName()
                 * 或历史名）。派生/材料字典落盘失败时 dictPath 会是空串，
                 * 那种情况必须明确失败，不能拿通用词顶替。 */
                boolean isGeneratorTask = task.dictName != null
                        && (task.dictName.equals(
                                io.github.wlmosv_png.wpaforge.audit.DerivedDicts.generatorName())
                            || task.dictName.contains("内置生成器")
                            || task.dictName.toLowerCase(java.util.Locale.ROOT)
                                    .contains("built-in generator"));
                if (isGeneratorTask && task.dictSize > 0) {
                    /* 按任务记住的档位重建（2026-12-05）。
                     *
                     * 旧实现恒用 quick() —— 那时只有一档，没问题。
                     * 现在有两档（quick 336 / lean 127），重建必须与入队时同档，
                     * 否则序列长度不同 → offset 错位 → 续跑重跑或漏跑。
                     *
                     * genProfile 为空 = 升级前的老任务或非生成器路径 → 走 quick，
                     * 与升级前行为完全一致。 */
                    boolean lean = "lean".equals(task.genProfile);
                    base = (lean ? DictGenerator.lean(task.dictSize)
                                 : DictGenerator.quick(task.dictSize)).build();
                    log(L.f("重建内置字典 %s -> %d 条（%s 档）",
                            "Rebuilt built-in dictionary %s -> %d entries (%s profile)",
                            task.dictName, base.size(), lean ? "lean" : "quick"));
                } else if (task.dictSize > 0) {
                    // 非生成器任务却没有路径 → 这是落盘失败留下的坏状态，明确报出来
                    log(L.s("字典文件路径为空，且不是内置生成器 —— 无法重建候选。"
                                    + "请重新选择或重新派生字典。",
                            "Dictionary path is empty and this is not a built-in generator "
                                    + "- cannot rebuild candidates. Please pick or derive again."));
                    base = new ArrayList<>();
                } else {
                    base = new ArrayList<>();
                }
            }

            List<Candidate> work = base;

            // 线索：**必须与入队时完全一致**，否则续跑的 offset 会对不上。
            // 线索存在任务里（seedsJson），不是从界面现读 —— 界面可能已经改了。
            /* 线索：必须与入队时完全一致（续跑 offset 靠它）。
             *
             * 2026-12-04：改用 seedsPlain() —— 它会优先取内存值、
             * 否则解密 seedsSeal。task.seedsJson 现在是**内存值**，
             * 从盘上读回来的 Task 只带密文。
             *
             * 解不开（换机/改签名/Keystore 被清）时返回空串 →
             * 按"无线索"重建 → 与入队时的候选列表不同 →
             * 下游的 resumeSig 校验会拦住并要求重跑，不会静默跑错列表。 */
            final String seedsPlain = task.seedsPlain();
            final SeedModel seeds = SeedModel.decode(seedsPlain);
            if (!seedsPlain.isEmpty() && seeds.isEmpty()) {
                log(L.s("线索密文解不开或内容已损坏 —— 本轮按无线索重建候选；"
                                + "若续跑位置对不上会要求重跑。",
                        "Seeds could not be decrypted or are corrupt - rebuilding "
                                + "candidates without hints. Resume will ask for a re-run "
                                + "if the offset no longer matches."));
            }
            final List<String> cnCommon = CnHot.load(this);
            if (!seeds.isEmpty()) {
                log(L.f("线索: 已启用 %d 项（%s）", "Seeds: %d item(s) (%s)",
                        seeds.count(), seeds.masked()));
            }

            if (task.useTargetDict) {
                // 预算与界面一致：候选只出"密度最高的一小撮"，不铺长尾
                TargetDictBuilder.Result dr = TargetDictBuilder.build(task.toNetRecord(),
                        Prefs.deriveBudget(this),
                        io.github.wlmosv_png.wpaforge.scan.OuiLookup.vendor(this, task.bssid),
                        seeds, cnCommon);
                if (!dr.candidates.isEmpty()) {
                    List<Candidate> merged = new ArrayList<>();
                    java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
                    for (Candidate c : dr.candidates) if (seen.add(c.password)) merged.add(c);
                    for (Candidate c : base) if (seen.add(c.password)) merged.add(c);
                    work = merged;
                    log(L.f("目标派生: 已启用，插入 %d 条候选",
                            "Target derivation: on, %d inserted", dr.candidates.size()));
                }
            } else {
                log(L.s("目标派生: 已关闭", "Target derivation: off"));
            }

            if (task.useSmartSort) {
                work = SmartSorter.prioritize(task.toNetRecord(), work, 0, seeds, cnCommon);
                log(L.s("智能排序: 已启用", "Smart ranking: on"));
            } else {
                log(L.s("智能排序: 已关闭", "Smart ranking: off"));
            }

            /* ── 跳过本目标已经试过的候选 ────────────────────────────────
             * 这是"换字典不再重复劳动"的落点。判据是**候选的哈希**，不是 offset ——
             * offset 只对同一份字典有效，换字典/合并字典就作废，而哈希集合照常生效。
             *
             * 只在本目标内生效：同一个候选在别的网失败，不代表这个网也失败。 */
            {
                triedKey = TriedSet.targetKey(task.bssid, task.ssid);
                triedSet = TriedSet.load(TriedSet.fileFor(this, triedKey));
                triedSinceFlush = 0;

                /* ── 跨字典去重：账本（与 triedSet 同源目标键，语义不同）───────
                 * triedSet = 已证实候选级错误 → 永久排除；
                 * 账本     = 执行历史       → 默认档不排除任何未确定候选。
                 * 档位与「强制重跑」都来自任务本身（入队时定），执行期不变 ——
                 * 中途改全局设置不会让同一次任务的过滤口径前后不一致。 */
                ledgerKey = triedKey;
                ledger = AttemptLedger.load(AttemptLedger.fileFor(this, ledgerKey));
                ledgerSinceFlush = 0;
                skipPolicy = AttemptLedger.SkipPolicy.of(task.skipPolicyId);
                forceRerun = task.forceRerun;

                // P0：换算等效续跑位置需要「过滤前的原列表」——
                // 过滤只保持相对顺序，位置可由「前 o 条里被删了几条」精确得出。
                workBeforeFilter = work;
                FilterOutcome f = filterCandidates(work, triedSet, ledger, skipPolicy, forceRerun);
                if (f.totalSkipped() > 0) {
                    log(L.f("已跳过 %d 条本目标试过的候选（%d 条已确定错误、%d 条未确定）",
                            "Skipped %d candidates already tried on this target "
                                    + "(%d proven wrong, %d undetermined)",
                            f.totalSkipped(), f.skippedConfirmed, f.skippedUndetermined));
                }
                if (forceRerun) {
                    log(L.s("本次强制重跑：不套用历史过滤（已有历史记录保持不动）",
                            "force re-run: history filtering is off (existing history kept)"));
                }
                work = f.kept;
                filteredBeforeRun = (f.totalSkipped() > 0);
                LAST_SKIPPED_CONFIRMED = f.skippedConfirmed;
                LAST_SKIPPED_UNDETERMINED = f.skippedUndetermined;
                LAST_SKIP_POLICY_ID = skipPolicy == null ? 0 : skipPolicy.id;
                LAST_WORK_TOTAL = work.size();
                LAST_PLAN_MODE = planMode;
                if (triedSet.isOverflow()) {
                    log(L.s("提示: 本目标的已试记录已达上限，更早的记录不再计入。",
                            "Note: tried-record limit reached for this target."));
                }
            }

            /* ── 目标改过密码？自动自愈（2026-11-15，用户实报）─────────────
             * 场景：某个网之前攻破过，对方改了密码，再用**同一本字典**跑，
             * 软件「直接不跑了」—— 一条都没尝试。成因是历史排除：
             * triedSet / 账本 / offset 全都建立在「这本字典在本目标上已经跑过」
             * 这个前提上，而**密码一改，这个前提就不成立了**：旧记录里被排除的
             * 候选，现在都可能成为新密码（对方完全可能挑一个当年被我们试过的串）。
             *
             * 处置取最保守的一档：只有「接着跑下去会是 0 条」时才动历史，
             * 而且是**移档**（改名留档）不是删除。于是：
             *   · 没改密码的普通重跑，行为一字不变（该跳的照跳）；
             *   · 改过密码那种「不跑了」，直接变成「从头重跑整本」；
             *   · 万一判错，旧记录还躺在盘上，随时能翻回来。
             * 判定与位置换算都不写进判定链：本块只改「跑哪些候选」，不改任何判词。
             */
            if (!forceRerun && task.offset > 0) {
                int runnableNow = runnableCount(work, workBeforeFilter, triedSet, ledger,
                        skipPolicy, task.offset, false);
                String prevHit = prevHitPassword(task.bssid, task.ssid);
                boolean hasHistory = (triedSet != null && triedSet.size() > 0)
                        || (ledger != null && ledger.size() > 0);
                if (shouldAutoClearHistory(false, prevHit != null, hasHistory, runnableNow)) {
                    log(L.s("本目标有命中记录，但按历史过滤后一条都跑不了（0/" + safeSize(workBeforeFilter)
                                    + "）—— 对方很可能改过密码：已把本目标的已试/账本记录移档，"
                                    + "本次从头重跑整本字典。",
                            "This target was cracked before, yet history filtering leaves zero "
                                    + "candidates — the password was probably changed. Old records "
                                    + "were archived; this run restarts the dictionary from scratch."));
                    int moved = quarantineHistory(triedKey);
                    log(L.s("已移档 " + moved + " 份历史记录（改名留档，未删除）",
                            "Archived " + moved + " history file(s) — renamed, not deleted"));
                    triedSet = new TriedSet();
                    ledger = new AttemptLedger();
                    triedSinceFlush = 0;
                    ledgerSinceFlush = 0;
                    skipPolicy = AttemptLedger.SkipPolicy.CONSERVATIVE;
                    forceRerun = true;
                    task.offset = 0;
                    task.execIndex = -1;
                    task.recheckCsv = "";
                    task.phase = 1;
                    task.resumeSig = "";
                    work = workBeforeFilter;
                    workBeforeFilter = null;
                    filteredBeforeRun = false;
                } else if (prevHit != null && runnableNow <= 0) {
                    log(L.s("本目标有历史命中记录，但接着跑会是 0 条；本次未动历史（无命中记录或已被强制重跑）。",
                            "History hit exists but nothing would run; history left untouched."));
                }
            }

            currentDict = work;
            // P1-2（2026-11-21）：保存「原列表 P」与「过滤后列表 K」，
            // 供 onCursor 把引擎的 K 下标换算成 P 下标再落盘。
            // 不换算的话，续跑时会把 K 下标当 P 下标用 → 位置偏小 → 重复执行。
            originalDictForResume = workBeforeFilter;
            keptDictForResume = work;
            if (task.dictSize <= 0) {
                task.dictSize = currentDict.size();
                TaskQueue.update(this, task);
            }
        }

        /* ── 续跑状态有效性校验（1.9.69 加固）───────────────────────────
         * execIndex / recheckCsv 都是**原始列表（P 空间）下标**。只要 P 空间变化
         * （字典内容/顺序、目标派生、智能排序、线索、目标网络、强制重跑），
         * 旧下标就会指向别的候选 —— 必须先作废再从头，绝不能套用到新集合。
         * 失效后：已由 DIRECT 证实错误的仍在 TriedSet 中被跳过；**尚未证实的都会重跑**。 */
        {
            java.util.List<Candidate> pSpace =
                    workBeforeFilter != null ? workBeforeFilter : currentDict;
            io.github.wlmosv_png.wpaforge.audit.ResumeGuard.Decision rg =
                    io.github.wlmosv_png.wpaforge.audit.ResumeGuard.validate(
                            pSpace, TriedSet.targetKey(task.bssid, task.ssid), task.forceRerun,
                            task.execIndex, task.recheckCsv, task.phase, task.resumeSig);
            if (rg.reset) {
                log(L.s("续跑状态失效（" + rg.reason + "）→ 执行游标与复验队列作废，本次从头跑"
                                + "（已证实错误的仍被跳过、未证实的都会重试）",
                        "resume state invalidated (" + rg.reason + "); restarting from scratch "
                                + "(proven-wrong kept skipped, unproven retried)"));
                task.execIndex = -1;
                task.recheckCsv = "";
                task.phase = 1;
                task.offset = 0;
            } else {
                task.execIndex = rg.execIndex;
                task.setRecheckIndices(rg.recheckP);
                task.phase = rg.phase;
            }
            if (!rg.sig.equals(task.resumeSig)) {
                task.resumeSig = rg.sig;
            }
            TaskQueue.update(this, task);   // 落盘校验结果（含签名），供崩溃后恢复
        }

        if (currentDict.isEmpty()) {
            /* 2026-12-04：**必须区分"字典真空"与"字典读不出来"**。
             *
             * 旧实现一律走 DONE_MISS（= 正常跑完但未命中），于是文件被删/
             * 改名/读失败时，用户看到的是「这本字典跑完了没命中」，
             * 实际一条都没跑；计划还会据此推进到下一本。
             *
             * 这是判定链级别的假结论，不是 UI 瑕疵。 */
            io.github.wlmosv_png.wpaforge.audit.DictStore.LoadStatus ls =
                    io.github.wlmosv_png.wpaforge.audit.DictStore.lastLoadStatus();
            if (ls == io.github.wlmosv_png.wpaforge.audit.DictStore.LoadStatus.MISSING
                    || ls == io.github.wlmosv_png.wpaforge.audit.DictStore.LoadStatus.IO_ERROR
                    /* 2026-12-05：新增 NOT_UTF8。旧实现漏了这一档 ——
                     * 编码闸门刚拦下时 load 返回空列表、状态 NOT_UTF8，
                     * 而这里只认 MISSING/IO_ERROR，于是落到下面
                     * 「候选为空，跳过」分支，被当成「这本字典跑完了没命中」。
                     * 与 P0-1 同一类假结论：没跑却报「跑完」。 */
                    || ls == io.github.wlmosv_png.wpaforge.audit.DictStore.LoadStatus.NOT_UTF8) {
                log(L.f("字典文件读不出来（%s: %s）—— 本轮未执行任何候选，"
                                + "不算作「未命中」。请重新选择字典。",
                        "Dictionary file unreadable (%s: %s) - no candidate was executed; "
                                + "this is NOT a miss. Please pick the dictionary again.",
                        ls, io.github.wlmosv_png.wpaforge.audit.DictStore.lastLoadNote()));
                restoreAfterRun(task.id, TaskQueue.State.STOPPED.name(), false);
                // STOPPED 而不是 DONE_MISS：计划不会据此前进，用户也不会被误导
                finishTaskEarly(task, TaskQueue.State.STOPPED, "字典读不出来");
                return;
            }
            if (triedSet != null && triedSet.size() > 0) {
                log(L.s("这本字典的候选在本目标上都试过了 —— 换一本字典，或到字典页清空已试记录。",
                        "Every candidate here has already been tried on this target \u2014 "
                                + "use another dictionary or clear the tried record."));
            } else {
                log(L.s("候选为空，跳过", "Empty candidate set, skipping"));
            }
            // 这一本确实没有可跑的候选 —— 属于「正常跑完但未命中」，
            // 必须走统一收尾，否则计划收不到结论（真机复现的缺陷）。
            // P0（多字典接力）：候选为空时本任务**从未真正改动过配置**，
            // 但 armRestore 已经登记了一条恢复记录。必须把它**收尾**，
            // 否则同一目标上的下一本字典会被 RestoreGuard 的 OTHER_PENDING
            // 闸门挡住（真机实测：A 全被过滤 → B 直接被 BLOCKED，接力中断）。
            restoreAfterRun(task.id, TaskQueue.State.DONE_MISS.name(), false);
            finishTaskEarly(task, TaskQueue.State.DONE_MISS,
                    L.s("候选为空", "no candidates"));
            return;
        }

        taskStartAt = System.currentTimeMillis();
        lastOffsetSaveAt = 0L;
        lastSavedOffset = -1;
        // P0：**不再因为「有过过滤」就把位置归零**。
        //
        // 旧实现走 effectiveStartOffset(offset, filtered)，过滤时无条件返回 0，
        // 续跑会把 offset 之前的未试候选全部重跑一遍 —— 真机表现就是「从零开始」。
        // 现在按「原列表前 o 条里被删掉几条」精确换算（过滤保持顺序，位置可算）。
        /* 1.9.69：续跑起点改用**执行游标**（execIndex），不是判定边界 offset。
         *
         * 旧实现拿 offset 当起点，而 offset 只由 DIRECT 推进 —— 目标网络不给证据时
         * （连续 TIMEOUT → NONE）offset 恒为 0，用户点「继续」引擎真的从第 1 条重跑，
         * 界面却写着「已试 52 条」。真机日志（2026-11-22 10:13）：
         *   「引擎点火：弹药 331 发」→「已暂停，进度 0/336」。
         *
         * 现在：resumeFrom() 优先取 execIndex（执行到哪），旧数据才回退 offset；
         * offset 继续保留「DIRECT 边界」语义，喂账本/审计，不再决定起点。
         */
        final int resumeP = task.resumeFrom();
        final int startOffset = workBeforeFilter != null
                ? resumeIndexAfterFilter(workBeforeFilter, triedSet, ledger, skipPolicy,
                        resumeP, forceRerun)
                : effectiveStartOffset(resumeP, filteredBeforeRun);
        if (startOffset != resumeP) {
            log(L.s("续跑位置按「已试过滤」换算：第 " + resumeP + " 条 -> 第 "
                            + startOffset + " 条（过滤后列表内）",
                    "resume cursor remapped after tried-filtering: "
                            + resumeP + " -> " + startOffset));
        } else if (startOffset > 0) {
            log(L.s("从第 ", "Resuming from ") + startOffset + L.s(" 条继续", " entries"));
        }

        final TaskQueue.Task ft = task;

        // **三种模式统一走 CrackEngine**
        //
        // 之前每条通道各有一套逻辑、各有一套判定，结果同一个 bug
        // 要在两三个地方修，还修不全（双重 onFinished、配置复用假阳性
        // 都同时存在于两条通道）。现在通道只负责「把一条候选发出去」，
        // 判定全部由引擎统一做。
        runViaEngine(task, startOffset);
    }

    /**
     * 统一引擎入口。
     *
     * 只有 Root 通道：su + cmd wifi。
     * 判定全在引擎里，不分正两份。
     */
    private void runViaEngine(final TaskQueue.Task ft, int startOffset) {
        /* 1.9.69：阶段与待复验队列（必须在 runViaEngine 里算 —— executeTask 的作用域
         * 到不了引擎调用点）。待复验队列持久化在 P 坐标，进引擎前换算成 K 下标：
         * 换算错位会让复验指向别的候选，比"从头跑"更严重。 */
        final java.util.List<Candidate> pList =
                workBeforeFilter != null ? workBeforeFilter : currentDict;
        final int[] p2k = pToKMap(pList, currentDict);
        final int resumePhase = (ft.phase == 2 && ft.recheckCount() > 0) ? 2 : 1;
        int[] seedTmp = new int[0];
        if (ft.recheckCount() > 0) {
            int[] src = ft.recheckIndices();
            int[] tmp = new int[src.length];
            int n = 0;
            for (int pIdx : src) {
                int k = (pIdx >= 0 && pIdx < p2k.length) ? p2k[pIdx] : -1;
                if (k >= 0) tmp[n++] = k;
            }
            seedTmp = new int[n];
            System.arraycopy(tmp, 0, seedTmp, 0, n);
            log(L.s("待复验队列: " + ft.recheckCount() + " 条 · 阶段 " + resumePhase,
                    "Recheck queue: " + ft.recheckCount() + " · phase " + resumePhase));
        } else if (ft.phase == 2) {
            ft.phase = 1;   // 队列已空 → 阶段回到第一轮
        }
        final int[] recheckSeedK = seedTmp;

        logFile = null;   // 每次任务新建一个日志文件
        final CrackEngine engine = new CrackEngine(this, ft.crackMode);
        // D2：运行序号从落盘基线续接 —— bootId 读不到时，
        // 「同毫秒跨进程」也不再可能算出相同 runId（旧证据串窗）。
        engine.setRunOrdinalBase(Prefs.runOrdinalBase(this));
        engineRef = engine;

        {
        // 常驻会话（2026-10-23 实测）：App 里每起一次 su 要 ~137ms，
        // 一条候选约 28 次，光起进程就 3.8 秒 —— 这是「每条 5 秒」的真正大头。
        // 改成一个常驻 `su -c sh` 会话里连打命令，实测 88ms/次 → 20ms/次。
        // 会话不可用就退回一次性 su：功能不丢，只是慢回去。
        final ShellSession sess = new ShellSession();
        final int[] sessFails = {0};
        final boolean[] sessOff = {false};
        engine.setShellChannel(new CrackEngine.ShellChannel() {
            @Override
            public String exec(String cmd, long timeoutMs) {
                // P1-5（2026-11-21 修复）：**不能用全局静态 lastTimedOut 判断本轮是否超时**。
                //
                // 旧实现读 RootProber.lastTimedOut()，那是 `private static volatile`，
                // 只有 RootProber.exec 会写。而常驻会话成功返回时**根本不调**
                // RootProber.exec —— 于是静态值保留着**上一次**（可能是
                // EnvDiagnostics 的 `su -c id`、或 ensureSystemWhitelist 的 su）
                // 的结果。任一次超时留下 true，后续每条**成功**命令都会被计成超时，
                // 5 条后熔断 → stopAll() → 任务 STOPPED、计划永久 STOPPED（不可续），
                // 而日志写的是「任务已暂停，点继续即可」。
                //
                // 现在改为**每次调用自己判断**：只有「本次确实没拿到输出」
                // 才计入超时。语义与文案「连续多次」一致。
                String out = sessOff[0] ? null : sess.exec(cmd, timeoutMs);
                boolean thisTimedOut = false;
                if (out == null) {
                    // 这一帧没拿到（超时 / 会话死了）。连续几次就彻底不再试，
                    // 免得每轮白付一次启动成本。
                    if (!sessOff[0] && ++sessFails[0] >= 3) {
                        sessOff[0] = true;
                        log(L.s("常驻 shell 会话不可用，已退回逐条 su（会慢一些）",
                                "persistent shell unavailable; falling back to per-call su"));
                    }
                    out = RootProber.exec(null, new String[]{"su", "-c", cmd}, timeoutMs);
                    // RootProber.exec 本次调用后才更新 lastTimedOut ——
                    // 在**同一线程的同一调用**里立刻读它是安全的，
                    // 不会跨命令串扰（旧 bug 是读到了别的调用的残留值）。
                    thisTimedOut = RootProber.lastTimedOut();
                } else {
                    sessFails[0] = 0;
                    thisTimedOut = false;
                }
                // ---- 通道熔断 ----
                // 连续多次命令超时，说明通道已经不可用（进程被系统限制、su 被反复卡住……）。
                // 这时继续跑只会让每条候选都耗在超时上 —— 界面看着像「在跑」，
                // 实际一步没动。与其无声卡住，不如停下来把情况讲清楚。
                {
                    if (thisTimedOut) {
                        if (++execTimeouts >= EXEC_TIMEOUT_LIMIT) {
                            execTimeouts = 0;
                            log(L.s(
                                    "连续多次命令超时 —— 通道已被系统限制，任务已停止。"
                                    + "重新开始任务即可（前台运行时不受此限制）。",
                                    "Repeated command timeouts - channel throttled. Task stopped; "
                                    + "restart the task from the app."));
                            stopAll();
                        }
                    } else {
                        // 只要这一次**没有超时**就清零 —— 旧写法要求 out != null，
                        // 于是合法的空输出（命令成功但无内容）不清零，
                        // 5 次超时不必连续也能累加到熔断，与文案矛盾。
                        execTimeouts = 0;
                    }
                }
                return out;
            }
            @Override
            public void close() {
                sess.close();
            }
            // F4：这里原来有一份「删净旧配置」实现（内含 cmd wifi forget-network）。
            // 自 verifyHit() 删除后它已无调用者，且引擎判定用的是自带的
            // CrackEngine.forgetTargetByShell / removeTargetConfig —— 同一个动作
            // 两处实现只会带来不一致。接口方法已降级为 @Deprecated 空默认实现。
            @Override
            public String name() { return "Root"; }
        });
        }

        log(L.s("引擎模式: Root", "Engine mode: Root"));

        engine.run(ft.toNetRecord(), currentDict, startOffset, 0L, new CrackEngine.Listener() {
            @Override
            public void onAttemptStart(int index, int total, String candidate) {
                for (UiCallback cb : callbacks) cb.onAttempt(index, total, candidate);
                updateNotification(L.f("正在破解 %s", "Cracking %s", ft.ssid),
                        // 通知栏是最暴露的面（锁屏可见），候选一律脱敏
                        io.github.wlmosv_png.wpaforge.ui.Redact.pw(candidate)
                                + "   " + index + "/" + total, index, total);
            }

            @Override
            public void onAttemptResult(CrackEngine.Attempt a) {
                // 心跳：回到前台时用它判断「后台期间是不是被系统挂起过」
                Prefs.beat(CrackService.this, System.currentTimeMillis());

                /* 记入"本目标已试"。
                 * **只记有明确结论的**（密码错误 / 命中）——
                 * 超时、无结论、通道出错都不记：那些下次还应该再试一次，
                 * 记进去等于把没真正验证过的候选当成"已排除"。 */
                if (triedSet != null && a.password != null && !a.password.isEmpty()) {
                    // 证据模型分流：只有 DIRECT 进永久集合；INFERRED 只进本轮内存。
                    //
                    // **命中（SUCCESS）永远不写 triedSet**（2026-11-02 审计修复）：
                    // triedSet 的语义是「这条密码已证实是错的」，而命中恰恰证明
                    // 它是对的。旧实现把 SUCCESS 也当成 persistable 写进去，
                    // 于是正确口令长期占着「已排除」的名额 —— 换个目标再用同一份
                    // 字典时，它会因为是「已试过的错误密码」而被跳过。
                    if (a.verdict == CrackEngine.Verdict.SUCCESS) {
                        // 明确不写：命中属于结果，不属于「已试错误」。
                    } else if (EvidenceGrade.persistable(a.grade)) {
                        if (triedSet.add(a.password) && ++triedSinceFlush >= 32) {
                            triedSinceFlush = 0;
                            flushTried();
                        }
                    }
                    // 非 DIRECT（含 INFERRED / NONE）只记录日志，不进任何排除集合：
                    // 它们既不能写永久记录，也不能代表「这条候选已经被排除」。

                    /* ── 账本：只记「执行过什么」，不参与永久排除 ──────────────
                     * 分类由 AttemptLedger.Level.classify 单点决定：
                     *   AUTH_FAIL+DIRECT              → CONFIRMED_WRONG
                     *   NETWORK_AUTH_FAIL             → NETWORK_TERMINATED
                     *   TERMINATED_UNKNOWN            → TERMINATED_UNKNOWN
                     *   TIMEOUT                       → TIMEOUT
                     *   UNKNOWN（还连着目标）          → UNKNOWN_ON_TARGET
                     *   INCOMPLETE / ABORTED / ERROR  → 不记（任何档位都不会因此跳过）
                     * 强制重跑时同样如实记录 —— 它是真实执行结果，不是污染。 */
                    AttemptLedger lg = ledger;
                    if (lg != null) {
                        AttemptLedger.Level lv =
                                AttemptLedger.Level.classify(a.verdict, a.grade);
                        if (lv != null && lg.record(a.password, lv)
                                && ++ledgerSinceFlush >= 32) {
                            ledgerSinceFlush = 0;
                            flushLedger();
                        }
                    }
                }
                // 不要再覆盖引擎给出的 detail。
                //
                // 旧代码把 UNKNOWN 一律改写成「无法确认（当前连着目标，但可能是原有连接）」，
                // 抹掉了引擎辛苦区分出来的真实原因（通道没响应 / 未见尝试 / 证据不足），
                // 用户因此永远看不到问题出在哪。现在原样透传。
                String detail = a.detail;
                if (a.isSuccess() && a.confirmedBy != null && !a.confirmedBy.isEmpty()) {
                    // 命中时补上判定依据，便于自证：wifistate / status / watcher / wifiinfo
                    detail = L.s(detail + "（依据: ", detail + " (via: ") + a.confirmedBy + "）";
                }
                for (UiCallback cb : callbacks) {
                    // 1.9.66：只调唯一入口，带 attemptId 与来源，每条只落一次
                    // （修复旧实现「5 参 + 7 参」导致的双重追加）。
                    cb.onAttemptResultDetail(a.password, a.isSuccess(), a.elapsedMs, detail,
                            a.verdict, a.grade, a.reason, a.attemptId, a.confirmedBy);
                }
                // 实时结论分布（UI 第二轮）：口径与 VerdictTally 一致，
                // 用引擎的累计值（它本来就是唯一统计入口）。
                {
                    CrackEngine eng = engineRef;
                    if (eng != null) {
                        int c = eng.confirmedFailCount();
                        int i = eng.inconclusiveCount();
                        int n = eng.networkAuthFailCount();
                        int env = eng.environmentErrorCount();
                        int hitN = eng.hitCount();
                        int exec = eng.testedCount() - env - hitN;
                        if (exec < 0) exec = 0;
                        for (UiCallback cb : callbacks) {
                            cb.onTally(c, i, n);
                            cb.onTallyFull(c, i, n, env, exec, hitN);
                            cb.onTallyNoMatch(eng.noMatchCount());
                            cb.onTallyCategorized(eng.suspectedWrongCount(),
                                    eng.notFinishedCount(), eng.undecidedCount(), env);
                        }
                    }
                }
            }

            @Override
            public void onProgress(int tested, int total, double rate, long etaMs) {
                // tested = 已尝试数，只用于进度显示。
                // **不要拿它写盘 offset** —— 那会让断点续跑跳过未排除的候选
                // （正确密码判 INFERRED 后被跳过，2026-11-02 真机事故）。
                // 1.9.69：把本轮实时绝对位置写给任务对象 —— 任务卡、
                // 进度卡、进度条从此都从 Task.completedCount() 取同一个数。
                // 只用于显示：不落盘、不参与续跑（offset 仍只由 onCursor 写）。
                if (ft != null && tested > ft.liveRoundTested) ft.liveRoundTested = tested;
                for (UiCallback cb : callbacks) cb.onProgress(tested, total, rate, etaMs);
            }

            @Override
            public void onExecCursor(int nextK) {
                /* 1.9.69：执行游标 —— 执行到哪，与结论无关。
                 * 只前进不回退（重启后从新位置继续，不会把已执行的候选重跑）。
                 * K 下标 → P 下标落盘，与 offset 口径一致。 */
                int p = kIndexToOriginal(originalDictForResume, currentDict, nextK);
                if (p > ft.execIndex) ft.execIndex = p;
                if (ft.phase != 2) ft.phase = 1;
                saveCursorState(ft, false);
                for (UiCallback cb : callbacks) {
                    cb.onCursorState(Math.max(0, ft.execIndex), ft.recheckCount(),
                            ft.phase, 0, 0);
                }
            }

            @Override
            public void onRecheck(int[] kIndices) {
                /* 待复验队列快照 → 转 P 坐标立即落盘。
                 * 队列变化是「下次能不能再试到正确密码」的唯一依据，所以不节流。 */
                int n = kIndices == null ? 0 : kIndices.length;
                int[] tmp = new int[n];
                int m = 0;
                for (int i2 = 0; i2 < n; i2++) {
                    int p = kIndexToOriginal(originalDictForResume, currentDict, kIndices[i2]);
                    if (p >= 0) tmp[m++] = p;
                }
                int[] out = new int[m];
                System.arraycopy(tmp, 0, out, 0, m);
                ft.setRecheckIndices(out);
                saveCursorState(ft, true);
                for (UiCallback cb : callbacks) {
                    cb.onCursorState(Math.max(0, ft.execIndex), ft.recheckCount(),
                            ft.phase, 0, 0);
                }
            }

            @Override
            public void onPhase(int phase, int total2, int done) {
                ft.phase = Math.max(1, Math.min(2, phase));
                saveCursorState(ft, true);
                for (UiCallback cb : callbacks) {
                    cb.onCursorState(Math.max(0, ft.execIndex), ft.recheckCount(),
                            ft.phase, total2, done);
                }
            }

            @Override
            public void onCursor(int cursor) {
                // 断点续跑的关键：把「安全续跑边界」写盘。cursor 只由 DIRECT 推进，
                // 任何未定结论都钉住它，保证续跑不会漏掉未排除的候选。
                //
                // P1-2（2026-11-21）：引擎给的是**过滤后列表 K** 的下标，
                // 而落盘/续跑换算的语义是**原始列表 P** 的下标。这里必须换算，
                // 否则 K 下标被当成 P 下标用 → 位置偏小 → 已完成的候选被重跑。
                int pOffset = kIndexToOriginal(originalDictForResume,
                        keptDictForResume, cursor);
                saveProgress(ft, pOffset, false);
            }

            @Override
            public void onLog(String line) { log(line); }

            @Override
            public void onFinished(int tested, int offset, String hitPassword, String outcome) {
                // P1-2：offset 同样是**过滤后列表 K** 的下标，落盘前换成 P 下标。
                // 否则任务结束时写下的 offset 与续跑换算的口径不一致。
                offset = kIndexToOriginal(originalDictForResume, keptDictForResume, offset);
                // C1 修复：先把本轮结论分布取出来，再清 engineRef。
                // 旧顺序（先 null 再读）让 missConfirmedFail/missInconclusive 恒为 0。
                // C1 修复：**先取快照，再清 engineRef**。
                // 旧顺序（先 null 再读）让 missConfirmedFail/missInconclusive 恒为 0。
                int[] miss = snapshotMissCounts(engineRef);
                // D2：把本轮用到的最大 runOrdinal 落盘，供下次进程从 base+1 起。
                // 必须在清 engineRef 之前读取；写失败也不影响判定（只是退化回 bootId 兜底）。
                try {
                    if (engineRef != null) {
                        Prefs.bumpRunOrdinal(CrackService.this, engineRef.runOrdinalNow());
                    }
                } catch (Throwable ignored) { }
                engineRef = null;
                finishTask(ft, outcome, tested, offset, hitPassword, miss);
            }

            @Override
            public void onBlocked(String title, String detail) {
                log(L.f("无法开始: %s", "Cannot start: %s", title));
                for (UiCallback cb : callbacks) cb.onLog(title + "\n" + detail);
                engineRef = null;
                /* 通道/环境阻塞与「用户主动停止」是两回事：
                 * 前者是环境不行（计划要标 BLOCKED），后者是用户不想跑了（STOPPED）。
                 * 混在一起会让计划把「跑不动」显示成「未命中」—— 那是在说谎。 */
                planBlockedThisRun = true;
                ft.state = TaskQueue.State.STOPPED;
                TaskQueue.update(CrackService.this, ft);
                restoreAfterRun(ft.id, "BLOCKED", false);
                /*
                 * 1.9.86 修复（P0）：**必须让本轮真正收工**。
                 *
                 * 旧实现只置 running=false + stopSelfSafe()，既没有 stopRequested=true，
                 * 也没有把结论上报计划。后果是：
                 *   ① runQueue 的 while (!stopRequested) 不退出，继续取下一本 fromPlan
                 *      任务接着跑 —— 环境已经坏了，却把后面每一本都跑成 STOPPED；
                 *   ② 计划收不到 BLOCKED，永远停在 RUNNING，与队列彻底分叉；
                 *   ③ 后面每本的 onBlocked 都重复一遍上面的破坏。
                 *
                 * 现在：先上报 BLOCKED（让计划落盘成可续的阻塞态），再置停止意图。
                 */
                reportToPlan(ft, false);
                stopRequested = true;
                running = false;
                notifyQueue();
                stopSelfSafe();
            }

        }, recheckSeedK, resumePhase);
    }

    /**
     * 本次任务的实时速率（毫秒/条）；没有任务在跑时返回 0。
     *
     * <p>为什么不能用 Prefs 的历史值：那是跨任务累计的指数滑动平均，
     * 新任务的真实速度会被历史样本压住。用户看到「每条约 1.2 秒」而实际每条 10 秒，
     * 就是这么来的 —— 状态行必须显示**本次**的实测值。
     */
    public long currentRateMs() {
        try {
            CrackEngine e = engineRef;
            if (e == null || !running) return 0;
            int n = e.testedCount();
            // 优先「最近 20 条」的滑窗均值：它才是此刻的真实节奏。
            // （整轮平均会被开头的慢批次拖住 —— 用户实测：显示 5.2 秒，实际 2.2 秒。）
            long recent = e.liveRecentAvgMs();
            if (recent > 0) return recent;
            // 窗口还空（刚开始）：退回整轮平均。
            // 必须用**运行中**的累计值：lastPureTryMs 只在整轮循环结束后才赋值，
            // 任务进行中它恒为 0，于是界面永远显示上一个任务的历史数字。
            long pure = e.livePureTryMs();
            if (n > 0 && pure > 0) return pure / n;
        } catch (Throwable ignored) {}
        return 0;
    }

    /**
     * 记录速率时该用哪个耗时。
     *
     * 优先用引擎报的净尝试耗时（只含逐条尝试）；拿不到才退回墙钟。
     * 墙钟会把 WiFi 重置、基线断开、通道自检都摊进来，
     * 导致 perItem 被高估、开始前的预估偏慢。
     */
    private long rateSampleMs(int tested) {
        try {
            CrackEngine e = engineRef;
            if (e != null) {
                long pure = e.lastPureTryMs();
                if (pure > 0) return pure;
            }
        } catch (Throwable ignored) {}
        return System.currentTimeMillis() - taskStartAt;
    }

    /**
     * 把当前进度写盘（断点续跑的依据）。
     *
     * 为什么需要：offset 以前只在任务开始与结束时写。跑到第 3000 条
     * 被系统回收，磁盘上记的还是 0 —— 用户看到的就是「进度没记录」。
     *
     * 为什么节流：每条都全量重写 JSON 会产生密集 IO。
     * 按「≥2 秒 或 ≥20 条」落一次，可靠性与开销兼顾。
     * 命中时由 finishTask 立即落盘，不走这里。
     */
    /** 把"已试集合"落盘。失败只记一行日志 —— 丢了最多重跑，不会出错。 */
    private void flushTried() {
        TriedSet t = triedSet;
        String key = triedKey;
        if (t == null || key == null || key.isEmpty() || !t.isDirty()) return;
        t.save(TriedSet.fileFor(this, key));
    }

    /**
     * 把**候选执行历史账本**落盘。节奏与 triedSet 相同（每 32 条 + 任务收尾）。
     *
     * <p>失败只记一行日志。账本与 triedSet 的失败代价完全不同：
     * triedSet 丢了会让已证实的错误被重试；账本丢了只是「换字典时多跑几条」。
     * 两者都不会把未验证的候选当成已排除 —— 那条线由
     * {@link EvidenceGrade#persistable} 独自守住。
     */
    private void flushLedger() {
        AttemptLedger l = ledger;
        String key = ledgerKey;
        if (l == null || key == null || key.isEmpty()) return;
        if (!l.isDirty()) return;          // 无新记录 → 不做整表落盘
        if (!l.save(AttemptLedger.fileFor(this, key))) {
            log(L.s("账本落盘失败（不影响判定，下次可能多跑几条）",
                    "failed to persist the attempt ledger (verdicts unaffected)"));
        }
        ledgerSinceFlush = 0;
    }

    // ================================================================ 多字典计划

    /**
     * 本轮是否启用多字典计划。
     *
     * <p>三条准入条件，缺一不接管（不接管就退回既有的单字典队列行为，
     * 也就是「与单字典模式保持一致」）：
     * <ol>
     *   <li>计划文件可用且里面有字典；</li>
     *   <li>计划未处于终态（命中/停止/全部跑完都不该再自动跑）；</li>
     *   <li>计划的**目标**与队列里第一个待办任务的目标一致 ——
     *       换了目标却沿用旧计划，等于把别的网络的进度套上来。</li>
     * </ol>
     *
     * <p>用户点「继续」时，计划从可继续态（PAUSED / BLOCKED / ERROR / IDLE）
     * 转入 RUNNING；这是唯一让它重新动起来的方式（阻塞与出错都需要人显式确认）。
     */
    private boolean loadPlanForRun() {
        return loadPlanForRun("");
    }

    /**
     * @param runTargetKey 本轮锁定的目标键（空串 = 按队首待办推导，旧行为）
     */
    private boolean loadPlanForRun(String runTargetKey) {
        try {
            LAST_PLAN_SUMMARY = "";
            LAST_SKIPPED_CONFIRMED = 0;
            LAST_SKIPPED_UNDETERMINED = 0;
            planFileKey = "";
            /* 目标键必须是**本轮要跑的那条任务**的目标 —— 与 triedSet/账本同源，
             * 计划按这个键隔离（每个 Wi-Fi 目标一份计划）。
             * 1.9.99：不再无条件取队首：队列里可能躺着别的目标的残留任务。 */
            TaskQueue.Task t0 = (runTargetKey == null || runTargetKey.isEmpty())
                    ? TaskQueue.nextPending(this)
                    : TaskQueue.nextPendingForTarget(this, runTargetKey);
            if (t0 == null) { plan = null; return false; }
            String key = TriedSet.targetKey(t0.bssid, t0.ssid);
            DictPlan p = DictPlan.load(DictPlan.fileFor(this, key));
            if (p.items.isEmpty()) { plan = null; return false; }
            if (p.state.isTerminal()) {
                // 终态计划**不退回普通队列**：退回就意味着命中之后残留的 PENDING
                // 会在下次「开始」时被当普通任务执行（审计点名场景）。
                log(L.f("多字典计划已结束（%s）：不自动执行任何残留计划任务"
                                + "（普通单字典任务不受影响；如需再跑计划，请清理或重建）",
                        "plan already finished (%s): leftover plan tasks will not auto-run "
                                + "(plain single-dictionary tasks are unaffected; clear or rebuild to run the plan again)",
                        p.state.name()));
                plan = null;
                planFileKey = "";
                // 1.9.69 修复：终态计划**不接管**，就不该在界面上留痕。
                // 旧代码把 p.summary() 写进静态字段，而 UI 只要字段非空就渲染 →
                // 用户切回「单字典」模式后，屏幕上仍挂着「计划第 2/2 本 · 已命中」，
                // 与同一屏的「单字典 · 待执行 336」直接打架（真机截图）。
                // 终态结论由结算卡/历史负责，这里清空。
                LAST_PLAN_SUMMARY = "";
                // 1.9.69 修复：终态计划的**残留 PENDING 计划任务**也必须作废。
                // 否则它们躺在队列里，下次「开始」会被当普通任务执行
                // （审计点名场景：命中之后残留 PENDING 被顺手跑掉）。
                int killed = TaskQueue.stopPlanTasks(this);
                if (killed > 0) {
                    log(L.s("已作废 " + killed + " 条残留的计划任务（计划已结束）",
                            "voided " + killed + " leftover plan task(s); plan already finished"));
                    notifyQueue();
                }
                return false;
            }
            // 上个进程死在执行中（盘上 RUNNING）→ 归一为可解释的中断状态
            p.state = DictPlan.recover(p.state);
            // 计划自身 targetKey 若为空（旧计划/未绑定），在此绑定到当前目标并落盘
            if (p.targetKey == null || p.targetKey.isEmpty()) {
                p.targetKey = key;
            }
            if (!p.targetKey.equals(key)) {
                log(L.f("计划目标与队列目标不一致（计划 %s / 队列 %s）：不接管",
                        "plan target differs from queue target (%s vs %s): not taking over",
                        p.targetKey, key));
                plan = null;
                planFileKey = "";
                LAST_PLAN_SUMMARY = "";   // 不接管 → 不留痕（同上）
                return false;
            }
            planFileKey = key;
            /* 1.9.86：进入接管之前先对**当前这一本**做准入预检。
             *
             * 旧实现完全不查：第一本若已被隔离/停用/删除，任务照样被建起来、
             * 被置 RUNNING、再在 executeTask 第四道防线被拒 → 计一次 MISS 推进。
             * 用户只看到「任务闪一下就变未命中」，既不知道这本根本没跑，
             * 也看不出是被准入拒了。而后续每一本的预检早就做了（reportToPlan /
             * createPlanTask），唯独第一本漏着 —— 这是最容易被撞到的一本。
             *
             * 现在：先按同一判据推进到第一本可用的；全部不可用则计划落终态。
             */
            /* 1.9.98 修复（P0，1.9.86 引入的回归）：**归一与置运行态必须成对且有序**。
             *
             * 旧写法是「先置 RUNNING，再 recoverInPlace()」—— 后者做的正是
             * 「RUNNING → PAUSED」，于是刚设好的 RUNNING 立刻被打回 PAUSED：
             *   loadPlanForRun 返回 true（planMode 成立）
             *   → 但 plan.state == PAUSED
             *   → runQueue 第一道守卫 {@code plan.state != RUNNING} 直接 break
             *   → 一条候选都没执行就打出「队列已结束」。
             *
             * 真机症状（1.9.86 ~ 1.9.97）：多字典计划点开始后立刻结束，
             * 日志只有「计划状态为 PAUSED：本轮不再取新任务」+「队列已结束」，
             * 且**缺少**下面那行「多字典计划继续运行（RUNNING）」。
             *
             * 现在：recoverInPlace() 只负责修 Item.local（存档一致性），
             * 顶层状态一律交给 DictPlan.runningForResume() —— 顺序内建，
             * 调用方无法写反。断言见 DictPlanResumeStateTest。
             */
            p.recoverInPlace();
            p.state = DictPlan.runningForResume(p.state);
            if (!precheckPlanCurrent(p)) {
                /* 全部不可用：计划已落终态，本次不接管（残留任务已作废）。 */
                plan = null;
                planFileKey = "";
                LAST_PLAN_SUMMARY = p.summary();
                return false;
            }
            p.save(DictPlan.fileFor(this, planFileKey));
            if (p.state == DictPlan.State.RUNNING) {
                log(L.f("多字典计划继续运行（%s）", "resuming multi-dictionary plan (%s)",
                        p.state.name()));
            }
            plan = p;
            LAST_PLAN_SUMMARY = p.summary();
            DictPlan.Item cur = p.current();
            log(L.f("多字典计划已启用：共 %d 本，自动连跑 %s，当前第 %d 本「%s」",
                    "plan enabled: %d dictionaries, auto-advance %s, now #%d \"%s\"",
                    p.items.size(), p.autoAdvance ? "开" : "关",
                    p.displayIndex(), cur == null ? "-" : cur.name));
            return true;
        } catch (Throwable e) {
            log(L.f("读取多字典计划失败（按普通队列执行）: %s",
                    "failed to read the plan (falling back to a plain queue): %s",
                    String.valueOf(e)));
            plan = null;
            planFileKey = "";
            LAST_PLAN_SUMMARY = "";
            return false;
        }
    }

    /**
     * 计划当前这一本的**准入预检**（1.9.86 统一入口）。
     *
     * <h3>为什么必须收敛成一个函数</h3>
     * 准入判据原本散在三处、且**漏了最重要的一处**：
     * <ul>
     *   <li>{@code reportToPlan} 的接力预检 —— 只覆盖「跑完一本自动前进」；</li>
     *   <li>{@code createPlanTask} 的恢复预检 —— 只覆盖「进程被杀后补建」；</li>
     *   <li><b>启动时接管第一本 —— 完全没有预检</b>。</li>
     * </ul>
     * 于是第一本若已被隔离/停用/删除，流程是：
     * 建任务 → 置 RUNNING → executeTask 第四道防线拒绝 → 候选为空 → DONE_MISS
     * → 计划按 MISS 前进。用户看到的是「任务闪一下就变未命中」，
     * 完全不知道这本根本没跑，也不知道原因；而进程若在中间被杀，
     * 盘上就留下「RUNNING 且 dictPath 已空」的坏状态。
     *
     * <p>现在三处共用这一个实现：**当前本不可用就按 MISS 语义推进**，
     * 并把拒绝原因写进 {@code skipReason} 供界面显示；推进到终态则返回 false。
     *
     * @return true = 当前本可用（可以建任务/执行）；false = 计划已推进到终态
     */
    private boolean precheckPlanCurrent(DictPlan p) {
        if (p == null || p.items.isEmpty()) return false;
        final io.github.wlmosv_png.wpaforge.audit.AssetStore st =
                io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                        io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
        int guard = 0;
        while (guard++ <= p.items.size()) {
            DictPlan.Item cur = p.current();
            if (cur == null) return false;
            java.io.File f = (cur.path == null || cur.path.isEmpty())
                    ? null : new java.io.File(cur.path);
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision d =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.checkByName(
                            cur.name, f, st);
            if (d.allowed) return true;

            cur.skipped++;
            cur.skipReason = d.reason == null ? "" : d.reason;
            log(L.f("跳过「%s」（第 %d/%d 本）：%s",
                    "skipping \"%s\" (#%d of %d): %s",
                    cur.name, p.displayIndex(), p.items.size(), d.reason));
            DictPlan.Step sp = p.apply(DictPlan.Outcome.MISS);
            if (p.state.isTerminal()) {
                /* 全部不可用 → 计划终结。残留计划任务一并作废，
                 * 否则它们会在下次「开始」被当普通任务跑掉。 */
                p.save(DictPlan.fileFor(this, planFileKey));
                int killed = TaskQueue.stopPlanTasks(this);
                if (killed > 0) {
                    log(L.f("计划结束：已作废 %d 条残留计划任务",
                            "plan ended: %d leftover plan task(s) invalidated", killed));
                    notifyQueue();
                }
                return false;
            }
            if (!sp.advanced) {
                /* 关掉自动连跑时 apply(MISS) 会停在 PAUSED 且不前进 ——
                 * 这时当前本仍然不可用，继续循环只会原地打转。
                 * 明确返回 false，让用户看到「这本不可用，需处理」。 */
                p.save(DictPlan.fileFor(this, planFileKey));
                return false;
            }
        }
        return false;
    }

    /**
     * 计划模式下用计划校正任务字段：**计划是唯一真相源**。
     *
     * <p>要校正三样：续跑位置、去重档位、强制重跑。不校正它们，就会出现
     * 「计划说从第 500 条继续、队列却从 0 开始」这类对不上的情况。
     */
    void applyPlanOverrides(TaskQueue.Task task) {
        DictPlan p = plan;
        if (!planMode || p == null || task == null) return;
        task.skipPolicyId = p.skipPolicyId;
        task.forceRerun = p.forceRerun;
        DictPlan.Item cur = p.current();
        if (cur == null) return;
        /*
         * 1.9.86 修复（P1）：换字典的判据从「路径不同」改成「**内容身份不同**」。
         *
         * 旧实现只在 path 变化时作废 execIndex / recheckCsv / phase / resumeSig。
         * 于是同一路径被换成另一份内容时（用户直接改文件、或同名覆盖），
         * 旧的复验队列与执行游标全都沿用 —— 而它们指向的是**旧候选列表的下标**，
         * 换算到新列表就是「复验指向别的候选」，比从头跑更危险（原注释自己写了这点）。
         *
         * 现在：路径变了 **或** 内容 SHA 变了，一律作废并重新开始这一本。
         * 同时把 dictSha 校正为计划里的身份，让后续去重/续命口径一致。
         */
        boolean pathChanged = cur.path != null && !cur.path.isEmpty()
                && !cur.path.equals(task.dictPath);
        boolean contentChanged = cur.sha256 != null && !cur.sha256.isEmpty()
                && task.dictSha != null && !task.dictSha.isEmpty()
                && !cur.sha256.equals(task.dictSha);
        if (pathChanged || contentChanged) {
            task.dictPath = cur.path;
            task.dictName = cur.name;
            task.dictSize = 0;
            // 换字典/换内容 → 旧 P 下标/复验队列/签名全部作废
            task.execIndex = -1;
            task.recheckCsv = "";
            task.phase = 1;
            task.resumeSig = "";
            log(L.f("按计划换用字典「%s」（第 %d/%d 本）%s",
                    "switching to plan dictionary \"%s\" (#%d of %d)%s",
                    cur.name, p.displayIndex(), p.items.size(),
                    contentChanged ? L.s("（内容已变化，进度重新开始）",
                            " (content changed, progress restarted)") : ""));
        }
        if (cur.sha256 != null && !cur.sha256.isEmpty()) task.dictSha = cur.sha256;
        /*
         * 1.9.86 修复（P0）：**执行游标也要按计划校正**。
         *
         * 旧实现只写 task.offset（DIRECT 边界，全 TIMEOUT 时恒 0），从不写 execIndex。
         * 而计划里明明存着 execOffset=44 —— 计划说"从第 45 条继续"，
         * 任务却从第 1 条开始跑。真机现象：界面写「已试 45 条」，实际重头跑。
         *
         * 现在：起点一律用 Item.resumeStart()（优先 execOffset），
         * 并且当计划游标比任务游标更靠后时，以计划为准 —— 计划是唯一真相源。
         */
        int planStart = Math.max(0, cur.resumeStart());
        task.offset = Math.max(0, cur.offset);
        if (planStart > 0 && planStart > task.resumeFrom()) {
            task.execIndex = planStart;
        }
        planBlockedThisRun = false;
    }

    /**
     * 任务终态 → 计划结论（纯函数，可穷举）。
     *
     * <p>优先级：命中 &gt; 阻塞 &gt; 停止 &gt; 暂停 &gt; 未命中 &gt; 其它（未跑完）。
     * 「阻塞」必须排在「停止」前面 —— 两者最终都会把任务标成 STOPPED，
     * 分不清就会把「通道跑不动」显示成「用户不想跑了」。
     */
    public static DictPlan.Outcome planOutcomeOf(TaskQueue.State st, boolean blocked, boolean hit) {
        if (hit) return DictPlan.Outcome.HIT;
        if (blocked) return DictPlan.Outcome.BLOCKED;
        if (st == TaskQueue.State.STOPPED) return DictPlan.Outcome.STOPPED;
        if (st == TaskQueue.State.PAUSED) return DictPlan.Outcome.PAUSED;
        if (st == TaskQueue.State.DONE_MISS) return DictPlan.Outcome.MISS;
        return DictPlan.Outcome.INCOMPLETE;
    }

    /**
     * 把本本结论上报给计划，并按状态机规则决定要不要派出下一本。
     *
     * <p>这是「多字典连续执行」的落点。所有前进/停止的判断都在
     * {@link DictPlan#next} 里（纯函数、已穷举测试），这里只负责搬运 ——
     * 不在这里写任何规则，避免规则出现第二份实现。
     */
    void reportToPlan(TaskQueue.Task ft, boolean hit) {
        DictPlan p = plan;
        if (!planMode || p == null || ft == null) return;

        DictPlan.Item cur = p.current();
        if (cur != null) {
            /*
             * 1.9.86 修复（P0）：两个游标必须**一起、单调地**写。
             *
             * 旧实现各写各的：
             *   cur.offset     = ft.offset      （DIRECT 边界，全 TIMEOUT 时恒 0）
             *   cur.execOffset = ft.resumeFrom()（真实执行位置，可能 44）
             * 于是计划文件里出现 offset=0 / execOffset=44 的分裂状态；
             * 而恢复路径一半读 offset、一半读 execOffset，最终「已试 45 条却从头跑」。
             *
             * 现在统一走 Item.setCursor：offset 只前进不后退，execOffset 取较大值，
             * 并强制 execOffset >= offset（执行位置不可能早于已证实边界）。
             */
            cur.setCursor(ft.offset, ft.resumeFrom());
            if (ft.dictSize > 0) cur.dictSize = ft.dictSize;
        }
        // 目标快照：崩溃后队列可能被清空，计划要能**独立**重建任务
        // （见 DictPlan.targetSsid 的说明）。每次上报刷新，代价可忽略。
        if (ft.ssid != null && !ft.ssid.isEmpty()) {
            p.targetSsid = ft.ssid;
            p.targetBssid = ft.bssid == null ? "" : ft.bssid;
            p.targetRssi = ft.rssi;
            p.targetFreq = ft.frequencyMhz;
            p.targetSec = ft.securityOrdinal;
            if (p.targetKey == null || p.targetKey.isEmpty()) {
                p.targetKey = TriedSet.targetKey(ft.bssid, ft.ssid);
            }
        }

        DictPlan.Outcome o = planOutcomeOf(ft.state, planBlockedThisRun, hit);
        DictPlan.Step st = p.apply(o);
        if (!p.save(DictPlan.fileFor(this, planFileKey))) {
            log(L.s("计划落盘失败：本轮计划的进度可能不被保留（已给出的判定不受影响）",
                    "failed to persist the plan (verdicts are unaffected)"));
        }
        planBlockedThisRun = false;
        LAST_PLAN_SUMMARY = p.summary();
        log(L.f("多字典计划：%s → %s（第 %d/%d 本）",
                "plan: %s -> %s (#%d of %d)",
                o.name(), p.state.name(), p.displayIndex(), p.items.size()));

        if (st.advanced) {
            /*
             * 1.9.86：接力预检改为调用**统一实现** precheckPlanCurrent。
             *
             * 旧代码在这里内联了一份 while 循环，与 createPlanTask 里那份、
             * 以及「启动接管第一本」那条完全缺失的路径各写一套 ——
             * 三份判据只要有一处漏写，就会出现「某条路径上的不可用字典
             * 被当成未命中、悄悄消耗一格」。
             *
             * 现在：不可用本记 skipped + skipReason 并按 MISS 推进，
             * 直到遇到第一本可用的；全部不可用则计划落终态并作废残留任务。
             */
            if (st.advanced && precheckPlanCurrent(p)) {
                DictPlan.Item nx = p.current();
                if (nx == null) {
                    log(L.s("预检后计划没有当前字典 —— 停在这里，可手动继续",
                            "no current dictionary after precheck; the plan stays here"));
                } else {
                    /*
                     * 1.9.86：派生时**一次就把内容身份与执行游标带上**。
                     *
                     * 旧实现先 derive 再 update 补 dictSha —— 中间窗口里任务身份是空的，
                     * 崩溃恢复后这本字典的历史就认不出来；而且起点只传 nx.offset
                     * （DIRECT 边界，全 TIMEOUT 时恒 0），于是「计划说第 45 条、任务从第 1 条跑」。
                     */
                    TaskQueue.Task nt = TaskQueue.deriveForPlan(this, ft, nx.path, nx.name,
                            p.skipPolicyId, p.forceRerun, nx.offset,
                            nx.sha256, nx.execOffset);
                    log(L.f("自动继续下一本「%s」（第 %d/%d 本）",
                            "auto-advancing to \"%s\" (#%d of %d)",
                            nx.name, p.displayIndex(), p.items.size()));
                    if (nt == null) {
                        log(L.s("派生下一本失败 —— 计划停在这里，可手动继续",
                                "failed to derive the next task; the plan stays here"));
                    }
                }
            }
            /* 预检把计划推进到终态时，残留计划任务也要作废（与下面 else 分支同理）。 */
            if (p.state.isTerminal()) {
                int killed2 = TaskQueue.stopPlanTasks(this);
                if (killed2 > 0) {
                    log(L.f("计划结束：已作废 %d 条残留计划任务",
                            "plan ended: %d leftover plan task(s) invalidated", killed2));
                }
            }
        } else if (p.state.isTerminal()) {
            log(L.f("多字典计划结束：%s", "plan finished: %s", p.state.name()));
            // P0：计划终态 -> 作废该计划派生的残留待办，避免被当普通任务误跑、
            // 也避免下一次启动被终态计划挡住。不碰用户普通任务 / 账本 / 字典文件。
            int killed = TaskQueue.stopPlanTasks(this);
            if (killed > 0) {
                log(L.f("计划结束：已作废 %d 条残留计划任务",
                        "plan ended: %d leftover plan task(s) invalidated", killed));
            }
        }
    }

    /**
     * 给界面用：引擎当前正在使用的计划。
     *
     * <p>1.9.86：**必须以 planMode 为前提**。旧实现直接 {@code return plan;}，
     * 而 planMode 在 runQueue 的 finally 里先被清成 false、plan 字段却留着 ——
     * 界面于是永远拿到一个"已经结束"的旧对象，显示成
     * 「计划已结束」或「当前第 N 本」，与队列实际执行的东西完全脱节。
     */
    public DictPlan planForDisplay() { return planMode ? plan : null; }


    // ---------------------------------------------------------------- 计划恢复

    /**
     * 启动前的**计划恢复**（2026-11-02 审计新增）。
     *
     * <h3>它修的是什么</h3>
     * 旧流程是「先看队列有没有 PENDING → 没有就收工」。但进程可能死在
     * 「计划已推进、派生任务之前」这个窗口里，那时队列恰好没有 PENDING，
     * 于是计划根本没被读到，下一本字典**永久丢失**（真机复现日志：
     * {@code 队列里没有待办任务}）。
     *
     * <p>现在改为：计划优先。<b>幂等</b> —— 重复调用只会复用已有任务，
     * 不会重复建；连续启动两次、三次结果一致。
     *
     * @return true = 已经处理完（调用方不要再走普通队列流程）
     */
    private boolean recoverPlanForRun() {
        DictPlan p;
        try {
            /*
             * 1.9.86 修复（P1）：目标键必须与 loadPlanForRun 用**同一口径**。
             *
             * 旧实现这里取「队列第一个任务」（不过滤状态），而 loadPlanForRun 用
             * nextPending（跳过 DONE_*）。队首若是一条已完成的 A 网络任务、
             * 第二条才是待跑的 B 网络任务，两条路径会读到**不同的 plan.json**，
             * 却共用同一个 planFileKey 字段 —— 之后 planStop / reportToPlan
             * 落盘写哪个目标取决于谁最后赋值，可能跨目标串写。
             *
             * 现在：队列里有待办就用它的目标（与执行侧完全一致）；
             * 队列为空时退化为「最后一个活跃计划」—— 那正是崩溃窗口
             * （计划已推进、派生任务之前进程被杀）需要恢复的情形。
             */
            TaskQueue.Task head = nextForRun();
            String key = head == null ? "" : TriedSet.targetKey(head.bssid, head.ssid);
            planFileKey = key;
            p = key.isEmpty() ? new DictPlan() : DictPlan.load(DictPlan.fileFor(this, key));
            if (p.items.isEmpty()) {
                /* 队列为空 / 目标不符：找盘上唯一一个「可继续」的计划。
                 * 只有恰好一个时才接管 —— 多个目标各有计划时无法判断用户意图，
                 * 宁可不动，也不要拿错网络的进度去跑。 */
                java.io.File dir = new java.io.File(getFilesDir(), "plans");
                java.io.File[] all = dir.listFiles();
                DictPlan only = null;
                int n = 0;
                if (all != null) {
                    for (java.io.File f : all) {
                        if (f == null || !f.isFile() || !f.getName().endsWith(".plan.json")) continue;
                        DictPlan c = DictPlan.load(f);
                        if (c.items.isEmpty() || c.state.isTerminal()) continue;
                        n++;
                        only = c;
                        if (key.isEmpty()) key = c.targetKey == null ? "" : c.targetKey;
                    }
                }
                if (n == 1 && only != null && !key.isEmpty()) {
                    planFileKey = key;
                    p = only;
                } else {
                    return false;
                }
            }
        } catch (Throwable t) {
            return false;
        }
        if (p.items.isEmpty()) return false;

        PlanRecovery.Decision d = PlanRecovery.decide(p, TaskQueue.load(this), planTargetKey(p));
        switch (d.action) {
            case NONE:
                return false;

            case BLOCK:
                log(L.s("多字典计划：", "plan: ") + d.reason);
                if (d.planState != null) {
                    p.state = d.planState;
                    p.save(DictPlan.fileFor(this, planFileKey));
                }
                LAST_PLAN_SUMMARY = p.summary();
                // P0：作废该计划派生的残留待办 —— 它们既不该被误跑，也不该挡住普通任务。
                int killedBlk = TaskQueue.stopPlanTasks(this);
                if (killedBlk > 0) {
                    log(L.f("已作废 %d 条计划残留任务（不影响普通任务）",
                            "invalidated %d leftover plan task(s) (plain tasks unaffected)",
                            killedBlk));
                }
                // 队列里还有**用户普通任务** -> 放行，让单字典流程继续跑（旧实现一律 stopSelf）。
                if (PlanRecovery.hasPlainWork(TaskQueue.load(this))) {
                    log(L.s("检测到普通任务：计划不接管，按单字典流程继续",
                            "plain task present: plan not taking over"));
                    return false;
                }
                stopSelfSafe();
                return true;

            case ADVANCE_THEN_CREATE:
                // 崩溃窗口：这一本已完成、计划没跟上 → 先推进，再补建下一本
                p.state = DictPlan.recover(p.state);
                p.apply(d.advanceWith);
                if (!p.save(DictPlan.fileFor(this, planFileKey))) {
                    log(L.s("计划推进落盘失败：本次不启动（避免丢字典）",
                            "failed to persist the advanced plan; not starting"));
                    stopSelfSafe();
                    return true;
                }
                log(L.f("计划推进：%s", "plan advanced: %s", d.reason));
                return createPlanTask(p, d.dictPath, d.dictName, d.offset);

            case CREATE_NEXT:
                return createPlanTask(p, d.dictPath, d.dictName, d.offset);

            case RUN_EXISTING:
                /* 1.9.86：先把「上一轮死在执行中」归一掉，再置 RUNNING。
                 * 旧实现直接 p.state = RUNNING，把 RUNNING→PAUSED 的归一吞了，
                 * 于是 decide 的 RUNNING 复活分支永远看不到真实状态。 */
                p.recoverInPlace();
                p.state = DictPlan.State.RUNNING;
                p.save(DictPlan.fileFor(this, planFileKey));
                if (d.revivePaused && !revivePlanTask(d.taskId)) {
                    /* 计划说这一本在跑，但队列里找不到它的任务 ——
                     * 不能假装成功：回落到 PAUSED，让用户点「继续」时重新补建。 */
                    p.state = DictPlan.State.PAUSED;
                    p.save(DictPlan.fileFor(this, planFileKey));
                    log(L.s("计划与队列不一致（当前字典没有任务）：计划已回落为已暂停",
                            "plan/queue mismatch (no task for the current dictionary): "
                                    + "plan fell back to paused"));
                    LAST_PLAN_SUMMARY = p.summary();
                    return false;
                }
                LAST_PLAN_SUMMARY = p.summary();
                log(L.s("多字典计划：", "plan: ") + d.reason);
                return false;

            default:
                return false;
        }
    }

    /**
     * 当前这本字典**不可用** → 明确记为「跳过」，不是「未命中」。
     *
     * <h3>为什么不能复用 finishTaskEarly(DONE_MISS)</h3>
     * {@code DONE_MISS} 的语义是「这本跑完了、没命中」。而这本**一条候选都没执行**，
     * 把它写成未命中是假信息：用户会以为密码不在这本字典里，
     * 而真相是这本字典根本没被允许跑。
     *
     * <h3>为什么也不能走 STOPPED</h3>
     * {@code planOutcomeOf(STOPPED)} → {@code Outcome.STOPPED} → 整条计划落终态。
     * 那会让「第一本被隔离」直接终结整个计划，后续字典永远不跑 ——
     * 正是用户要求「不允许因为某一本不可用而导致整个计划卡死」的反面。
     *
     * <p>所以这里单独一条路径：任务置 STOPPED（"没在跑"），
     * 计划记 skipped + skipReason 并按 **MISS 语义前进**（派下一本）。
     */
    private void skipCurrentPlanItem(TaskQueue.Task task, String reason) {
        String why = reason == null ? "" : reason;
        /*
         * 1.9.87 修复（P0，1.9.86 引入的回归）：**这里只记事实，不推进计划**。
         *
         * 1.9.86 把准入闸门提到置 RUNNING 之前，并在拒绝分支调用了本方法；
         * 但本方法当时**自己**又做了一次 `apply(MISS)` + `precheckPlanCurrent`
         * + `deriveForPlan`。而调用它的 executeTask 返回后，runQueue 循环继续，
         * finishTaskEarly → reportToPlan 里**再做一次同样的推进与派生**。
         *
         * 结果（真机 2026-12-09 12:30/12:31 日志 + queue.json 实证）：
         * 队列里同一本字典出现**两条任务**（一条 STOPPED、一条 PAUSED），
         * 日志里「跳过「03 内置字母数字混合」」打印了两次。
         *
         * <p><b>现在唯一的计划推进责任方是 {@link #reportToPlan}</b>：
         * 本方法只把「这本没跑起来、原因是 X」写到任务与当前条目上，
         * 然后交给 finishTaskEarly → reportToPlan 统一推进与派生。
         * 禁止任何其他路径再调 apply()/deriveForPlan()。
         */
        task.state = TaskQueue.State.STOPPED;
        task.skipReason = why;
        TaskQueue.update(this, task);
        log(L.f("任务未开跑：字典「%s」不可用 —— %s",
                "task not started: dictionary \"%s\" is not usable - %s",
                task.dictName, why));

        DictPlan p = plan;
        if (planMode && p != null && !p.items.isEmpty()) {
            DictPlan.Item cur = p.current();
            if (cur != null) {
                cur.skipped++;
                cur.skipReason = why;
            }
        }
        /* 推进与派生交给唯一责任方。 */
        finishTaskEarly(task, TaskQueue.State.DONE_MISS,
                L.s("字典不可用（按跳过处理）", "dictionary not usable (skipped)"));
    }

    /**
     * 任务在**真正开跑之前**就结束时的统一收尾。
     *
     * <h3>它修的是什么</h3>
     * 2026-11-02 控制流审计：{@code executeTask} 里有两处提前 {@code return}
     * （环境闸门未通过、候选为空）各自改了状态就返回，**绕过 {@code finishTask}**
     * —— 于是多字典计划永远收不到本本结论，停在第 N 本不动，后面的字典不跑
     * （真机复现：{@code 候选为空，跳过} → {@code 队列已结束}，计划仍是 RUNNING）。
     *
     * <p>现在所有终结路径都经过这里：落盘任务状态 → 上报计划 → 通知界面。
     * 与 {@code finishTask} 的差别只有「没有引擎统计」，因此不写
     * missConfirmedFail / missInconclusive（那两项描述的是候选执行结果）。
     *
     * @param st  终态。**调用方必须选对**：环境不可用/通道异常走 PAUSED + planBlocked，
     *            候选为空走 DONE_MISS；不得把错误伪装成「未命中」。
     */
    private void finishTaskEarly(TaskQueue.Task task, TaskQueue.State st, String why) {
        task.state = st;
        TaskQueue.update(this, task);
        log(L.s("任务结束（未开跑）：", "task ended before running: ") + why);
        reportToPlan(task, st == TaskQueue.State.DONE_HIT);
        for (UiCallback cb : callbacks) cb.onTaskDone(task, null, st.name());
        notifyQueue();
    }

    /** 幂等补建当前字典的任务；返回 false = 让正常流程继续跑它。 */
    private boolean createPlanTask(DictPlan p, String dictPath, String dictName, int offset) {
        /*
         * 1.9.86：预检收敛到统一实现 precheckPlanCurrent（与启动接管、
         * 接力前进三处共用同一判据）。
         *
         * 旧代码在这里内联了一份 while 循环，与 reportToPlan 里那份各写一遍；
         * 现在只保留一个实现 —— 判据分散是三份里必有一处漏写。
         *
         * 不可用的本记入 skipped + skipReason 并按 MISS 语义推进；
         * 全部不可用 → 计划落终态，返回 true 让调用方不要启动执行。
         */
        if (!precheckPlanCurrent(p)) {
            return true;   // 已处理完（计划终结或停在不可用的那本）
        }
        DictPlan.Item next = p.current();
        if (next == null) return true;
        dictPath = next.path;
        dictName = next.name;
        /* 1.9.86：起点用**执行游标**（resumeStart 优先 execOffset），
         * 不再用 offset —— 后者只由 DIRECT 推进，全 TIMEOUT 时恒 0，
         * 于是恢复后从第 1 条重跑（真机「已试 45 条又从头跑」）。 */
        offset = Math.max(0, next.resumeStart());

        TaskQueue.Task seed = null;
        for (TaskQueue.Task t : TaskQueue.load(this)) {
            if (t.dictPath != null && !t.dictPath.isEmpty() && t.dictPath.equals(dictPath)) {
                seed = t;
                break;
            }
        }
        DictPlan.Item cur = p.current();
        TaskQueue.Task nt = TaskQueue.ensurePlanTask(this, p.toNetRecord(), dictPath, dictName,
                p.skipPolicyId, p.forceRerun, offset,
                cur == null ? "" : cur.sha256,
                cur == null ? -1 : cur.execOffset,
                seed != null && seed.useTargetDict,
                seed != null && seed.useSmartSort,
                seed != null ? seed.crackMode : 0,
                seed != null ? seed.seedsJson : "");
        if (nt == null) {
            // 写盘失败**不假装成功**：宁可这次不启动，也不留下「计划说在跑、
            // 实际没有任务」的假状态。
            log(L.s("计划恢复失败：无法写回队列，本次不启动（避免丢字典）",
                    "plan recovery failed: cannot persist the queue; not starting"));
            stopSelfSafe();
            return true;
        }
        log(L.f("计划恢复：已就绪第 %d/%d 本「%s」（自第 %d 条）",
                "plan recovery: ready #%d of %d \"%s\" (from #%d)",
                p.displayIndex(), p.items.size(), dictName, offset));
        LAST_PLAN_SUMMARY = p.summary();
        return false;
    }

    /**
     * 计划模式下把「计划指向的那一本」恢复为可执行。
     *
     * <h3>1.9.86 修复（P0）：PAUSED 与 RUNNING 都要处理</h3>
     * 旧实现只认 PAUSED。而 {@code PlanRecovery.decide} 的判据是
     * {@code match.state == PAUSED || match.state == RUNNING} ——
     * 于是「上个进程死在执行中、盘上仍是 RUNNING」时：
     * <pre>
     *   decide → RUN_EXISTING + revivePaused=true
     *   → 计划被落盘成 RUNNING
     *   → revivePlanTask 找不到 PAUSED，**静默什么都不做**
     *   → 那条 RUNNING 任务带着旧 execIndex 直接被当正常任务跑
     * </pre>
     * 结果是「上一轮没跑完这件事被完全掩盖」，且续跑位置来路不明。
     *
     * <p>现在：两种状态都归一为 PENDING，并明确写日志；
     * 找不到任务时返回 false，由调用方决定要不要提示。
     *
     * @return true = 确实改到了某条任务
     */
    private boolean revivePlanTask(String taskId) {
        if (taskId == null) return false;
        for (TaskQueue.Task t : TaskQueue.load(this)) {
            if (taskId.equals(t.id) && TaskQueue.isLive(t.state)) {
                boolean wasRunning = t.state == TaskQueue.State.RUNNING;
                t.state = TaskQueue.State.PENDING;
                /* 上一轮没跑完 → 标记中断。续跑会用新 runId 重新确立证据，
                 * 旧 run 的实时结论一概不继承（与 normalizeInterrupted 同语义）。 */
                if (wasRunning) t.interrupted = true;
                TaskQueue.update(this, t);
                log(L.f("计划模式：当前字典的任务已恢复为待执行（原状态 %s）",
                        "plan mode: current dictionary revived to pending (was %s)",
                        wasRunning ? "RUNNING" : "PAUSED"));
                return true;
            }
        }
        log(L.s("计划模式：找不到当前字典对应的任务，无法恢复（计划保持不动）",
                "plan mode: current dictionary task not found; plan left as is"));
        return false;
    }

    /**
     * 用户点停止时**同步把计划落成 STOPPED**。
     *
     * <p>不这么做就会出现「worker 已退出、计划仍 RUNNING」的假状态，
     * 下次启动还会自动继续 —— 真机审计确证过。
     */
    private void planStop() {
        DictPlan p = plan;
        /*
         * 1.9.86 修复（P1）：**不能拿空键去 load**。
         *
         * 旧实现在 plan == null 时直接用 planFileKey 读盘。而 planFileKey 只在
         * loadPlanForRun / recoverPlanForRun 里赋值 —— worker 从未跑过、
         * 或上一轮已把 planFileKey 清成 "" 时，DictPlan.fileFor(ctx, "")
         * 会落到 plans/unbound.plan.json，读到空计划 → items.isEmpty() → 直接 return。
         * 结果：用户点了停止，真正的 plans/<targetKey>.plan.json 仍是 RUNNING，
         * 下次启动照样自动继续（正是注释声称已修的那个故障）。
         *
         * 现在：键为空时按「当前队列第一个任务的目标」推导；
         * 连队列也没有才真的放弃（并写日志说明原因，不静默）。
         */
        String key = planFileKey;
        if (key == null || key.isEmpty()) key = planTargetKey(p);
        if (key == null || key.isEmpty()) {
            log(L.s("计划停止：拿不到目标键，无法落盘（队列为空且内存无计划）",
                    "plan stop: no target key available, cannot persist "
                            + "(queue empty and no in-memory plan)"));
            return;
        }
        if (p == null) {
            try { p = DictPlan.load(DictPlan.fileFor(this, key)); } catch (Throwable t) { return; }
        }
        if (p == null || p.items.isEmpty()) return;
        if (p.state.isTerminal()) {
            /* 1.9.115：已终态也得收敛成员。
             *
             * 旧实现这里直接 return，于是「先暂停、再停止」留下的
             * local=PAUSED 永远修不掉 —— 管理页显示「计划已结束」+
             * 「第 1 本 已暂停」，用户以为还能继续那一本。
             * settleMembers() 幂等：没有残留时返回 0、不写盘。 */
            if (p.settleMembers() > 0) {
                p.save(DictPlan.fileFor(this, key));
                log(L.s("计划已是终态，已把残留的活动成员收敛为已停止",
                        "plan already terminal; leftover active members settled to stopped"));
            }
            return;
        }
        p.apply(DictPlan.Outcome.STOPPED);
        if (!p.save(DictPlan.fileFor(this, key))) {
            /* 落盘失败必须说出来 —— 否则下次启动会「自动继续」一个用户以为已停的计划。 */
            log(L.s("计划停止落盘失败：下次启动可能仍会自动继续，请手动清理计划",
                    "failed to persist STOPPED: the plan may auto-resume next start; "
                            + "please clear it manually"));
        }
        planBlockedThisRun = false;
        LAST_PLAN_SUMMARY = p.summary();
        log(L.s("多字典计划：已随停止一同落盘（STOPPED）",
                "plan: persisted as STOPPED together with the user stop"));
    }

    /** 计划的目标键；计划里没有就退化为队列第一个任务的目标。 */
    private String planTargetKey(DictPlan p) {
        if (p != null && p.targetKey != null && !p.targetKey.isEmpty()) return p.targetKey;
        for (TaskQueue.Task t : TaskQueue.load(this)) {
            return TriedSet.targetKey(t.bssid, t.ssid);
        }
        return "";
    }

    /** 上次落盘「续跑三件套」的时刻（节流用）。 */
    /** 1.9.69：本目标「已排除」实时计数（= TriedSet.size），供界面读（不落盘）。 */
    public static volatile int LAST_EXCLUDED = 0;
    public static int lastExcludedCount() { return LAST_EXCLUDED; }

    private long lastCursorSaveAt = 0L;

    /**
     * 落盘执行游标 / 待复验队列 / 阶段（1.9.69）。
     *
     * <p>为什么不能复用 {@link #saveProgress}：它要求 {@code offset > 0}，
     * 而「本轮全是无结论」时 offset 恰好是 0 —— 正是最需要落盘的时刻。
     * 这也就是旧版「点继续从不接着跑」的最后一块拼图。
     *
     * @param force true = 忽略节流（队列/阶段变化必须立刻落）
     */
    private void saveCursorState(TaskQueue.Task ft, boolean force) {
        if (ft == null) return;
        LAST_EXCLUDED = triedSet == null ? 0 : triedSet.size();
        ft.excluded = LAST_EXCLUDED;
        long now = System.currentTimeMillis();
        if (!force && now - lastCursorSaveAt < 1500L) return;
        lastCursorSaveAt = now;
        try {
            TaskQueue.updateCursorState(this, ft.id, Math.max(0, ft.execIndex),
                    ft.recheckCsv, ft.phase, LAST_EXCLUDED);
        } catch (Throwable ignored) {
            // 展示/续跑信息写失败不应炸掉破解流程
        }
    }

    /** P（原始字典）下标 → K（过滤后列表）下标；对不上给 -1。 */
    static int[] pToKMap(java.util.List<Candidate> original,
                         java.util.List<Candidate> kept) {
        int[] map = new int[original == null ? 0 : original.size()];
        java.util.Arrays.fill(map, -1);
        if (original == null || kept == null) return map;
        int ki = 0;
        for (int pi = 0; pi < original.size() && ki < kept.size(); pi++) {
            Candidate pc = original.get(pi);
            Candidate kc = kept.get(ki);
            String pp = pc == null ? null : pc.password;
            String kp = kc == null ? null : kc.password;
            if (pp != null && pp.equals(kp)) { map[pi] = ki; ki++; }
        }
        return map;
    }

    private void saveProgress(TaskQueue.Task ft, int offset, boolean force) {
        if (ft == null || offset <= 0) return;
        long now = System.currentTimeMillis();
        boolean changed = offset != lastSavedOffset;
        boolean due = (now - lastOffsetSaveAt >= 2000L)
                || (offset - lastSavedOffset >= 20);
        if (!force && (!changed || !due)) return;
        // 写前日志（write-ahead）：先把「已试集合 + 账本」落盘，再推 offset。
        //
        // 为什么顺序不能反：offset 是**跳过依据**的一部分（续跑时按它定位），
        // 若 offset 先落盘而账本没记，崩溃后 offset 之前的候选既没记录也不会重跑
        // —— 同一个口令换到别的字典里就不会被过滤（漏过滤 / 重复尝试）。
        // 反过来（账本先落、offset 后落）最坏只是「多几条可从账本识别」，
        // 有账本兜底，不会重复执行、也不会漏判。
        flushTried();
        flushLedger();
        ft.offset = offset;
        ft.elapsedMs = now - taskStartAt;
        // 只写进度字段：盘上的 state 才是用户最新的操作。
        // 旧写法拿内存快照整对象回写，会把用户点的「继续」（PENDING）
        // 又改回 PAUSED —— 就是「点了继续没反应」的最后一层原因。
        TaskQueue.updateProgress(this, ft.id, ft.offset, ft.elapsedMs);
        lastOffsetSaveAt = now;
        lastSavedOffset = offset;
    }

    /**
     * 把「本轮结论分布」写到任务上（包级可见，便于纯逻辑单测）。
     *
     * <p>从 {@code finishTask} 里原样抽出，**行为完全一致**：
     * {@code eng == null} 一律记 0。抽出的唯一目的是让这段赋值
     * 能在没有 Android Context 的环境下被真实执行与断言。
     *
     * @param ft  目标任务（直接写字段）
     * @param eng 本轮引擎；{@code null} 表示拿不到
     */
    /**
     * 候选过滤结果。
     */
    public static final class TriedFilter {
        public final List<Candidate> kept;
        public final int skipped;
        public TriedFilter(List<Candidate> kept, int skipped) {
            this.kept = kept;
            this.skipped = skipped;
        }
    }

    /**
     * 按**永久已试记录**过滤候选（纯函数）。
     *
     * <p>只认 {@code triedSet}（其中只有 DIRECT 结论）。
     * 「本轮推断失败」（INFERRED）不参与排除 ——
     * 证据不足以排除的候选，必须在续跑/重跑时还有机会。
     */
    public static TriedFilter filterTried(List<Candidate> work, TriedSet triedSet) {
        java.util.List<Candidate> keep = new java.util.ArrayList<>(work.size());
        int skipped = 0;
        for (Candidate c : work) {
            if (triedSet.contains(c.password)) { skipped++; continue; }
            keep.add(c);
        }
        return new TriedFilter(keep, skipped);
    }

    /**
     * 候选过滤的统一出口（跨字典去重）。
     *
     * <h3>为什么要收敛成一个入口</h3>
     * 过滤规则一旦分散，「triedSet 怎么算」和「ledger 怎么算」就会各写一份，
     * 两处迟早不一致 —— 那正是历史上 B1~B5 那一批不一致的成因。
     * 现在跳过判定只有 {@link #isSkipped} 一个实现，过滤与位置换算共用它。
     */
    public static final class FilterOutcome {
        /** 过滤后仍要执行的候选（顺序保持）。 */
        public final java.util.List<Candidate> kept;
        /** 因「已确定错误」被跳过的条数（triedSet 或账本 CONFIRMED_WRONG）。 */
        public final int skippedConfirmed;
        /** 因「已执行但未确定」被跳过的条数（**只在省时档会发生**）。 */
        public final int skippedUndetermined;

        FilterOutcome(java.util.List<Candidate> k, int sc, int su) {
            kept = k; skippedConfirmed = sc; skippedUndetermined = su;
        }

        public int totalSkipped() { return skippedConfirmed + skippedUndetermined; }
    }

    /**
     * 这条候选是否应被跳过。
     *
     * <p>**唯一的跳过判定**，过滤与位置换算都调它，保证口径一致。
     *
     * @param forceRerun 本次强制重跑 → 一律不跳（不修改任何历史记录）
     */
    public static boolean isSkipped(String pw, TriedSet tried,
                                    AttemptLedger ledger, AttemptLedger.SkipPolicy policy,
                                    boolean forceRerun) {
        return isSkipped(pw, tried, ledger, policy, forceRerun, null);
    }

    /**
     * 这条候选是否应被跳过（含**身份冲突保护**）。
     *
     * <p>需求（第三节第 9 条）：**使用完整密码文本作为最终去重依据，不能只依赖短哈希**。
     * 账本/已试集合只存 64 位身份（见 {@link io.github.wlmosv_png.wpaforge.audit.CandidateId}）。
     * 当**本轮候选列表内**出现两个不同口令映射到同一身份（哈希碰撞，概率极低但非零）
     * 时，无法安全地把「已记录」归因到具体某一条 —— 这时**一律不跳过**（保守保留），
     * 宁可多跑一条，也不赌碰撞。
     *
     * @param ambiguous 本轮内身份冲突的 id 集合；{@code null}/空 = 无冲突
     */
    public static boolean isSkipped(String pw, TriedSet tried,
                                    AttemptLedger ledger, AttemptLedger.SkipPolicy policy,
                                    boolean forceRerun, java.util.Set<Long> ambiguous) {
        if (forceRerun || pw == null) return false;
        if (ambiguous != null && !ambiguous.isEmpty()
                && ambiguous.contains(io.github.wlmosv_png.wpaforge.audit.CandidateId.of(pw))) {
            return false;      // 身份在本轮内冲突 → 不凭短哈希排除
        }
        if (tried != null && tried.contains(pw)) return true;      // 已确定错误（永久）
        if (ledger == null) return false;
        // 账本口径只此一处：档位规则全部在 SkipPolicy.skips()（纯函数，可穷举）。
        // NOT_EXECUTED（没跑过）与 UNKNOWN_ON_TARGET（当时还连着目标）任何档都不跳。
        return policy != null && policy.skips(ledger.level(pw));
    }

    /**
     * 本轮候选里**身份冲突**的 id（≥2 个不同口令映射到同一 CandidateId）。
     *
     * <p>纯函数；{@link #filterCandidates} 与 {@link #resumeIndexAfterFilter}
     * 都基于**同一份原列表**调用它，保证「过滤」与「位置换算」口径一致。
     */
    public static java.util.Set<Long> ambiguousIds(java.util.List<Candidate> work) {
        if (work == null || work.size() < 2) return java.util.Collections.emptySet();
        java.util.HashMap<Long, String> firstSeen = new java.util.HashMap<>();
        java.util.HashSet<Long> amb = null;
        for (Candidate c : work) {
            if (c == null || c.password == null) continue;
            long id = io.github.wlmosv_png.wpaforge.audit.CandidateId.of(c.password);
            String prev = firstSeen.get(id);
            if (prev == null) {
                firstSeen.put(id, c.password);
            } else if (!prev.equals(c.password)) {
                if (amb == null) amb = new java.util.HashSet<>();
                amb.add(id);
            }
        }
        return amb == null ? java.util.Collections.emptySet() : amb;
    }

    /**
     * 历史自愈的判据（纯函数，可穷举测试）。
     *
     * <p>「改了密码，同一本字典再跑」这件事，工具侧唯一的线索是：
     * <b>这个目标以前命中过</b> + <b>按历史过滤后一条都跑不了</b>。
     * 两个条件缺一不可 ——
     * <ul>
     *   <li>没命中过：谈不上「密码被改」，只是普通的重跑，不该动历史；</li>
     *   <li>还有候选可跑：那就正常跑，没必要把历史推倒；</li>
     *   <li>用户已经选了强制重跑：本就是「忽略历史」，无需自愈。</li>
     * </ul>
     *
     * @param forceRerun    本次是否已强制重跑
     * @param hasPrevHit    本目标是否有过命中记录
     * @param hasHistory    是否存在已试集合 / 执行账本
     * @param runnableCount 按当前过滤与游标，实际还能执行多少条
     */
    static boolean shouldAutoClearHistory(boolean forceRerun, boolean hasPrevHit,
                                          boolean hasHistory, int runnableCount) {
        if (forceRerun) return false;
        if (!hasPrevHit) return false;
        if (!hasHistory) return false;
        return runnableCount <= 0;
    }

    /**
     * 接着跑下去**实际会执行**多少条（0 = 一条都没有）。纯函数。
     *
     * <p><b>为什么必须同时吃「过滤后的列表」和「过滤前的原列表」</b>：
     * 引擎跑的是过滤后的 {@code filtered}，而游标 {@code offset} 是原列表里的位置，
     * 换算靠 {@link #resumeIndexAfterFilter}。只拿其中一个算都会得出错的数字 ——
     * 曾经的第一版只拿原列表算，于是「整本都被过滤掉」被算成「还有 5 条要跑」，
     * 自愈永远不会触发（门禁当场抓到，见 {@code HistorySelfHealTest}）。
     *
     * @param filtered 过滤后的候选（引擎真正会遍历的那份）
     * @param original 过滤前的原列表（用来换算游标）
     */
    static int runnableCount(java.util.List<Candidate> filtered, java.util.List<Candidate> original,
                             TriedSet tried, AttemptLedger ledger,
                             AttemptLedger.SkipPolicy policy, int offset, boolean forceRerun) {
        if (filtered == null) return 0;
        int total = filtered.size();
        if (original == null) return Math.max(0, total - Math.max(0, Math.min(offset, total)));
        int start = resumeIndexAfterFilter(original, tried, ledger, policy, offset, forceRerun);
        return Math.max(0, total - start);
    }

    /** 列表长度（null 安全，只用于日志）。 */
    static int safeSize(java.util.List<Candidate> list) {
        return list == null ? 0 : list.size();
    }

    /**
     * 本目标历史上命中过的口令；没有就返回 null。
     *
     * <p>两个来源，先队列后历史表：
     * <ol>
     *   <li>{@link TaskQueue} 里同目标、状态 {@code DONE_HIT} 的任务（明文在内存里，
     *       落盘的是密文，能用 Keystore 解开）；</li>
     *   <li>{@code history.csv}（{@code audit.HistStore}）里同目标最近一条命中记录。</li>
     * </ol>
     * 换设备 / 换签名后密文解不开时两者都可能拿不到 —— 那就不自愈（保守）。
     */
    private String prevHitPassword(String bssid, String ssid) {
        try {
            for (TaskQueue.Task t : TaskQueue.load(this)) {
                if (t == null || t.state != TaskQueue.State.DONE_HIT) continue;
                if (!sameTarget(t.ssid, ssid, t.bssid, bssid)) continue;
                if (t.hitPassword != null && !t.hitPassword.isEmpty()) return t.hitPassword;
            }
        } catch (Throwable ignored) {
        }
        try {
            for (io.github.wlmosv_png.wpaforge.audit.HistStore.Record r
                    : io.github.wlmosv_png.wpaforge.audit.HistStore.load(this)) {
                if (r == null || !r.hit) continue;
                if (!sameTarget(r.ssid, ssid, r.bssid, bssid)) continue;
                if (r.password != null && !r.password.isEmpty()) return r.password;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** SSID 精确比、BSSID 忽略大小写比；两边都可能缺字段，缺就不算同一个目标。 */
    static boolean sameTarget(String aSsid, String bSsid, String aBssid, String bBssid) {
        if (aSsid == null || bSsid == null || !aSsid.equals(bSsid)) return false;
        if (aBssid == null || bBssid == null) return true;
        return aBssid.equalsIgnoreCase(bBssid);
    }

    /**
     * 把本目标的已试集合与执行账本改名留档（**不删除**）。返回移档成功的份数。
     * 命名带时间戳，重复自愈不会互相覆盖。
     */
    private int quarantineHistory(String key) {
        if (key == null || key.isEmpty()) return 0;
        String stamp = String.valueOf(System.currentTimeMillis());
        int n = 0;
        java.io.File a = TriedSet.fileFor(this, key);
        java.io.File b = AttemptLedger.fileFor(this, key);
        n += renameAside(a, stamp);
        n += renameAside(b, stamp);
        return n;
    }

    private static int renameAside(java.io.File f, String stamp) {
        try {
            if (f == null || !f.isFile() || f.length() <= 0) return 0;
            java.io.File dst = new java.io.File(f.getAbsolutePath() + ".stale-" + stamp);
            return f.renameTo(dst) ? 1 : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 过滤候选（默认档，不强制重跑）。 */
    public static FilterOutcome filterCandidates(java.util.List<Candidate> work,
                                                 TriedSet tried, AttemptLedger ledger,
                                                 AttemptLedger.SkipPolicy policy) {
        return filterCandidates(work, tried, ledger, policy, false);
    }

    /** 过滤候选：保留顺序，分开统计「已确定错误」与「未确定」两类跳过。 */
    public static FilterOutcome filterCandidates(java.util.List<Candidate> work,
                                                 TriedSet tried, AttemptLedger ledger,
                                                 AttemptLedger.SkipPolicy policy,
                                                 boolean forceRerun) {
        java.util.List<Candidate> keep = new java.util.ArrayList<>(
                work == null ? 0 : work.size());
        java.util.Set<Long> ambiguous = ambiguousIds(work);   // 身份冲突保护
        int sc = 0, su = 0;
        if (work != null) {
            for (Candidate c : work) {
                if (isSkipped(c.password, tried, ledger, policy, forceRerun, ambiguous)) {
                    boolean byTried = tried != null && tried.contains(c.password);
                    AttemptLedger.Level lv = ledger == null
                            ? AttemptLedger.Level.NOT_EXECUTED : ledger.level(c.password);
                    if (!byTried && lv.executed && lv != AttemptLedger.Level.CONFIRMED_WRONG) {
                        su++;   // 已执行完，但没有候选级证据 → 计入「未确定」
                    } else {
                        sc++;   // 已确定错误（triedSet 或账本 CONFIRMED_WRONG）
                    }
                    continue;
                }
                keep.add(c);
            }
        }
        return new FilterOutcome(keep, sc, su);
    }

    /**
     * 过滤之后**实际可用的续跑位置**（纯函数）。
     *
     * <h3>要修的缺陷</h3>
     * {@code task.offset} 是「上一轮在同一份列表里跑到第几条」。
     * 但本轮候选列表**已被本目标试过的记录过滤掉一部分**，长度与内容都变了：
     * <pre>
     *   字典 [A,B,C,D,E]，试过 {A,C}，上轮 offset=3
     *   -> 过滤后列表 = [B,D,E]（长度 3）
     *   -> 若仍从 offset=3 开始，等于**一条都不跑**（越界），
     *      而 B、D、E 从未在该目标上验证过 —— 直接被漏掉。
     * </pre>
     * 过滤后的列表里已经不含已试候选，从头跑不会产生重复劳动，
     * 因此正确的语义是：**一旦发生过滤，续跑位置回到列表开头**。
     *
     * @param savedOffset   任务里保存的 offset
     * @param filtered      本次是否发生过过滤
     */
    public static int effectiveStartOffset(int savedOffset, boolean filtered) {
        if (filtered) return 0;
        return savedOffset < 0 ? 0 : savedOffset;
    }

    /**
     * **过滤之后的等效续跑位置**（P0 修复，纯函数）。
     *
     * <h3>它修的是什么</h3>
     * 旧规则 {@link #effectiveStartOffset}：只要发生过「已试过滤」就返回 {@code 0}。
     * 那条规则的前提是「过滤可能删掉任意条目，位置不可换算」，但实际过滤
     * <b>保持顺序</b>，所以位置是可精确换算的：
     * <pre>
     *   原列表 P[0..n)，已试集合 T，过滤后 K = P 去掉 T 的成员（保序）
     *   原 offset = o
     *   d = 「P[0..o) 中被删掉的条数」
     *   等效位置 = o - d
     * </pre>
     *
     * <h3>为什么归零是错的</h3>
     * 归零会让续跑重试 <b>offset 之前的全部未试候选</b>，
     * 且 {@code tested} 从 0 重新计 —— 用户看到的就是「从零开始」。
     * 真机现象（2026-11-02）：跑 23 条后停止，继续时界面从第 1 条附近重来。
     *
     * <h3>边界</h3>
     * <ul>
     *   <li>{@code offset <= 0} → 0</li>
     *   <li>{@code offset >= n} → 过滤后列表长度（越界收敛，不越界访问）</li>
     *   <li>{@code d > o} 不可能发生（d 统计的就是 P[0..o) 的子集）</li>
     * </ul>
     *
     * @param original 过滤前的候选列表（顺序即字典顺序）
     * @param tried    已试集合（决定哪些条目会被删掉）
     * @param offset   任务里保存的 offset
     * @return 过滤后列表中的等效起跑下标
     */
    public static int resumeIndexAfterFilter(List<Candidate> original,
                                             java.util.Set<String> tried, int offset) {
        return resumeIndexAfterFilterInternal(original,
                tried == null ? null : (String pw) -> tried.contains(pw), offset);
    }

    /**
     * 过滤后的等效续跑位置（含账本与去重档）。
     *
     * <p>与 {@link #filterCandidates} 共用 {@link #isSkipped} ——
     * 「过滤时怎么算」与「位置换算时怎么算」必须是同一个答案，
     * 否则会出现「跳过了 5 条，但位置只前移了 3 格」这种错位。
     */
    public static int resumeIndexAfterFilter(List<Candidate> original, TriedSet tried,
                                             AttemptLedger ledger,
                                             AttemptLedger.SkipPolicy policy,
                                             int offset) {
        return resumeIndexAfterFilter(original, tried, ledger, policy, offset, false);
    }

    /** 同上，可指定强制重跑（强制重跑时位置不换算）。 */
    public static int resumeIndexAfterFilter(List<Candidate> original, TriedSet tried,
                                             AttemptLedger ledger,
                                             AttemptLedger.SkipPolicy policy,
                                             int offset, boolean forceRerun) {
        // 与 filterCandidates 用**同一份原列表**算身份冲突，保证口径完全一致。
        final java.util.Set<Long> ambiguous = ambiguousIds(original);
        return resumeIndexAfterFilterInternal(original,
                (String pw) -> isSkipped(pw, tried, ledger, policy, forceRerun, ambiguous), offset);
    }

    /** 重载：直接吃 {@link TriedSet}（生产路径用这个，避免构造中间 Set）。 */
    public static int resumeIndexAfterFilter(List<Candidate> original,
                                             TriedSet tried, int offset) {
        return resumeIndexAfterFilterInternal(original,
                tried == null ? null : tried::contains, offset);
    }

    /**
     * 把「过滤后列表 K 的下标」换算成「原始列表 P 的下标」（P1-2 修复，2026-11-21）。
     *
     * <h3>为什么必须有这一步</h3>
     * {@code CrackEngine.run()} 的 {@code cursor} 是**过滤后列表 K** 的下标
     * （它遍历的 {@code candidates} 就是 K）。而 {@link #resumeIndexAfterFilter}
     * 的入参语义是**原始列表 P** 的下标（它按 {@code P[0..o)} 统计被删条数）。
     *
     * <p>修复前两者混用：K 下标被直接当成 P 下标写盘，续跑时再按 P 语义换算。
     * 后果是位置系统性偏小 —— 表现为**重复执行**已完成的候选
     * （最坏情形下叠加 ABORTED 覆盖还会漏判，见 P1-1）。
     *
     * <h3>映射规则</h3>
     * K 是 P 的保序子序列（过滤只删不改序），所以：
     * <pre>
     *   k &lt; K.size()  → 返回 K[k] 在 P 中的位置
     *   k == K.size()  → 返回 P.size()（全部跑完）
     * </pre>
     * 语义校验：K[0..k) 全部是 DIRECT（在 triedSet 里），P 中排在 K[k] 之前、
     * 但不在 K 里的候选全部是被过滤掉的（也已排除）。两类都可以安全跳过，
     * 所以「P 下标」正好等于「续跑应开始的位置」。
     *
     * @param original 过滤前的候选列表 P；{@code null} 表示没有发生过滤（K == P）
     * @param kept     过滤后的候选列表 K
     * @param k        K 下标
     * @return P 下标（无法换算时保守返回 {@code k}）
     */
    public static int kIndexToOriginal(java.util.List<Candidate> original,
                                       java.util.List<Candidate> kept, int k) {
        if (original == null || kept == null) return Math.max(0, k);
        if (k <= 0) return 0;
        if (k >= kept.size()) return original.size();
        int ki = 0;
        for (int pi = 0; pi < original.size(); pi++) {
            Candidate pc = original.get(pi);
            Candidate kc = kept.get(ki);
            String pp = pc == null ? null : pc.password;
            String kp = kc == null ? null : kc.password;
            if (pp != null && pp.equals(kp)) {
                if (ki == k) return pi;
                ki++;
                if (ki >= kept.size()) break;
            }
        }
        // 理论上到不了（K 必为 P 的子序列）。到不了就保守：不换算。
        return Math.max(0, Math.min(k, original.size()));
    }

    private interface PwMatch { boolean test(String pw); }

    private static int resumeIndexAfterFilterInternal(List<Candidate> original,
                                                      PwMatch tried, int offset) {
        if (original == null || original.isEmpty()) return 0;
        if (offset <= 0) return 0;
        int o = Math.min(offset, original.size());
        int d = 0;
        for (int i = 0; i < o; i++) {
            String pw = original.get(i).password;
            if (tried != null && pw != null && tried.test(pw)) d++;
        }
        return Math.max(0, o - d);
    }

    static void applyMissCounts(TaskQueue.Task ft,
                                io.github.wlmosv_png.wpaforge.audit.CrackEngine eng) {
        ft.missConfirmedFail = eng == null ? 0 : eng.confirmedFailCount();
        ft.missInconclusive = eng == null ? 0 : eng.inconclusiveCount();
    }

    /**
     * 取「本轮结论分布」的快照：{@code [已证实失败数, 无结论数]}。
     *
     * <p><b>必须在清 {@code engineRef} 之前调用</b>。这条不变式就是 C1 的修复本体：
     * 旧代码在 {@code onFinished} 第一行把 {@code engineRef} 置空，之后才去读它，
     * 于是两个计数恒为 0，「未命中」与「无结论」在持久化层永远无法区分。
     *
     * @param eng 本轮引擎；{@code null} 表示拿不到（记 0/0）
     */
    static int[] snapshotMissCounts(io.github.wlmosv_png.wpaforge.audit.CrackEngine eng) {
        return new int[]{
                eng == null ? 0 : eng.confirmedFailCount(),
                eng == null ? 0 : eng.inconclusiveCount()
        };
    }

    private void finishTask(TaskQueue.Task ft, String outcomeName,
                            int tested, int offset, String hitPassword,
                            int[] missCounts) {
        flushTried();
        flushLedger();
        ft.offset = offset;
        ft.testedThisRun += tested;
        ft.liveRoundTested = 0;      // 本轮实时值并进 testedThisRun，避免重复计数
        ft.elapsedMs += System.currentTimeMillis() - taskStartAt;

        /*
         * 1.9.86 修复（P1）：**先读一次盘上状态**，让"用户最后下的指令"优先。
         *
         * 旧实现只在 PAUSED 分支回读，DONE_MISS / DONE_HIT 分支一律用内存对象覆盖。
         * 于是引擎收尾那几十~几百毫秒里用户点了「停止」：
         *   stopAll() 刚把盘上写成 STOPPED，
         *   finishTask 又用内存里的 DONE_MISS 写回去 ——
         * 停止被抹成"跑完了没命中"，而且计划收到 MISS 会**自动前进下一本**。
         * 更糟的是 nextPending 会把这条 STOPPED 任务重新捡起来跑。
         *
         * 现在把回读提到最前面，四个分支共用同一份 onDisk。
         */
        TaskQueue.Task onDisk = null;
        try {
            for (TaskQueue.Task t : TaskQueue.load(this)) {
                if (t.id.equals(ft.id)) { onDisk = t; break; }
            }
        } catch (Throwable ignored) { }
        boolean stoppedOnDisk = onDisk != null && onDisk.state == TaskQueue.State.STOPPED;
        boolean pendingOnDisk = onDisk != null && onDisk.state == TaskQueue.State.PENDING;

        if (hitPassword != null && !hitPassword.isEmpty()) {
            ft.setHitPassword(hitPassword);   // R12：标签/密文一并生成，明文不落盘
            ft.execIndex = -1;                // 命中即终态：续跑状态作废
            ft.recheckCsv = "";
            ft.phase = 1;
            ft.resumeSig = "";
            ft.state = TaskQueue.State.DONE_HIT;
            log(L.f("任务结束: %s 已命中（试了 %d 条）",
                    "Task finished: %s hit (%d tried)", ft.ssid, tested));
            // 记录实测速度
            if (tested > 0) {
                Prefs.recordRate(this, rateSampleMs(tested), tested);
            }
        } else if ("PAUSED".equals(outcomeName)) {
            // 以**盘上状态**为准：引擎收尾要花十几到几百毫秒，
            // 用户可能就在这个窗口里点了「继续」（盘上状态已改成 PENDING）。
            // 这时直接写回 PAUSED 就把那次点击吞了：界面又变回「已暂停」，
            // 用户看到的是「点了继续没反应」（必须再点一次）。
            if (pendingOnDisk) {
                ft.state = TaskQueue.State.PENDING;
                log(L.s("暂停收尾期间已点过「继续」，保持待运行",
                        "resume was clicked while pausing; keeping it queued"));
            } else if (stoppedOnDisk) {
                // P1-3（2026-11-21）：**用户已经点过停止，不得改回暂停**。
                //
                // 旧实现只看 PENDING，其余一律写 PAUSED。于是「暂停 → 停止」连按时，
                // stopAll() 刚落的 STOPPED 会被这里覆盖回 PAUSED；
                // 而 TaskQueue.hasWork() 把 PAUSED 也算「有活」，
                // 单字典模式下会被 startQueue() 再跑起来 —— 停止形同虚设。
                //
                // 停止是比暂停更强的意图：盘上已经是 STOPPED 就保持不动。
                ft.state = TaskQueue.State.STOPPED;
                log(L.s("暂停收尾期间用户已点「停止」，保持已停止",
                        "stop was pressed while pausing; keeping it stopped"));
            } else {
                ft.state = TaskQueue.State.PAUSED;
                log(L.f("已暂停，进度 %d/%d", "Paused at %d/%d", offset, ft.dictSize));
            }
        } else if ("STOPPED".equals(outcomeName)) {
            ft.state = TaskQueue.State.STOPPED;
            log(L.f("已停止，进度 %d/%d", "Stopped at %d/%d", offset, ft.dictSize));
        } else {
            /*
             * 1.9.86：DONE_MISS 也要尊重盘上的 STOPPED。
             * 用户已经在收尾窗口里按了停止 → 这条任务是"被停止"，不是"跑完未命中"。
             * 写成 MISS 会让计划自动前进下一本，把用户明确的停止意图吃掉。
             */
            if (stoppedOnDisk) {
                ft.state = TaskQueue.State.STOPPED;
                log(L.s("收尾期间用户已点「停止」：本次按已停止处理，不计为未命中",
                        "stop was pressed while finishing; treating as stopped, not a miss"));
            } else {
                ft.state = TaskQueue.State.DONE_MISS;
                // 把本轮结论分布记到任务上：**「未命中」只有在其余条目都有失败证据时才成立**。
                // 无结论（TIMEOUT/UNKNOWN）条目并不证明密码错 —— 它们只是没拿到证据。
                ft.missConfirmedFail = missCounts == null ? 0 : missCounts[0];
                ft.missInconclusive = missCounts == null ? 0 : missCounts[1];
                if (ft.missInconclusive > 0) {
                    log(L.f("任务完成：未命中，但其中 %d 条无结论（未能证实密码错；建议核对环境后重跑）",
                            "Task complete: no match, but %d attempts were inconclusive "
                                    + "(not proof of a wrong passphrase)",
                            ft.missInconclusive));
                } else {
                    log(L.f("任务完成，未命中（试了 %d 条，均有失败证据）",
                            "Task complete, no match (%d tried, all with failure evidence)", tested));
                }
                if (tested > 0) {
                    Prefs.recordRate(this, rateSampleMs(tested), tested);
                }
            }
        }

        ft.excluded = triedSet == null ? 0 : triedSet.size();
        LAST_EXCLUDED = ft.excluded;
        TaskQueue.update(this, ft);

        // ── 多字典计划：上报本本结论，并按状态机派出下一本 ──────────────────
        // 必须在 update(ft) 之后：下一本任务由这里派生，runQueue 的下一轮
        // 会从盘上取到它（顺序与状态都已经落稳）。
        reportToPlan(ft, hitPassword != null && !hitPassword.isEmpty());

        // R11：**所有终态**（命中 / 未命中 / 暂停 / 取消）都要走收尾。
        // 命中时系统里留下的就是**正确口令** —— 保留它（不删），手机保持连着、
        // 以后自动重连；其余情况则把候选留下的错误口令换成用户原来的配置。
        restoreAfterRun(ft.id, ft.state.name(), ft.state == TaskQueue.State.DONE_HIT);
        for (UiCallback cb : callbacks) cb.onTaskDone(ft, hitPassword, ft.state.name());
        notifyQueue();

        if (ft.state == TaskQueue.State.STOPPED) running = false;
    }

    // ---------------- 通知 ----------------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        L.s("破解进度", "Crack progress"), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(L.s("显示破解任务的实时进度", "Shows live progress of crack tasks"));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String title, String text, int idx, int total) {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent pausePi = PendingIntent.getService(this, 1,
                new Intent(this, CrackService.class).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getService(this, 2,
                new Intent(this, CrackService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.stat_sys_data_bluetooth, "暂停", pausePi).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.stat_sys_data_bluetooth, L.s("停止", "Stop"), stopPi).build());

        if (total > 0) {
            b.setProgress(total, idx, false);
        }
        return b.build();
    }

    private void updateNotification(String title, String text, int idx, int total) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification n = buildNotification(title, text, idx, total);
            if (foregroundOk) {
                nm.notify(NOTI_ID, n);
            } else {
                // 非前台模式下也更新，但不用 startForeground
                nm.notify(NOTI_ID, n);
            }
        } catch (Exception e) {
            android.util.Log.w("WPAForgeSvc", L.s("更新通知失败: ", "Failed to update notification: ") + e);
        }
    }

    // ---------------- 工具 ----------------

    private void log(String line) {
        android.util.Log.i("WPAForgeSvc", line);
        for (UiCallback cb : callbacks) cb.onLog(line);
        appendFileLog(line);
    }

    /**
     * 把日志同时写一份到文件，便于用户报障时直接发出来。
     *
     * 路径：/sdcard/Download/WPAForge-log-YYYYMMDD-HHMMSS.txt
     * 每次任务开始时新建一个文件（文件名由 {@link #ensureFileLog()} 生成）。
     * 写失败静默 —— 日志只是辅助，绝不能因为它影响主流程。
     */
    private java.io.File logFile = null;

    private void ensureFileLog() {
        if (logFile != null) return;
        try {
            // 用应用自己的外部私有目录：无需任何存储权限，root/文件管理器也能拿到。
            // 公共 Download 目录在 Android 10+ 需要 MANAGE_EXTERNAL_STORAGE，太重。
            java.io.File dir = CrackService.this.getExternalFilesDir("logs");
            if (dir == null) dir = CrackService.this.getFilesDir();
            if (dir != null && !dir.exists()) dir.mkdirs();
            String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                    .format(new java.util.Date());
            logFile = new java.io.File(dir, "WPAForge-log-" + ts + ".txt");
        } catch (Throwable ignored) {}
    }

    /**
     * 把日志复制到公共 Download 目录，方便用户直接取出发送。
     * 应用私有目录普通文件管理器不好进，这里主动导一份。
     */
    public java.io.File exportLogToDownload() {
        try {
            ensureFileLog();
            if (logFile == null || !logFile.exists()) return null;
            java.io.File dir = android.os.Environment
                    .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) return null;
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, logFile.getName());
            java.io.FileInputStream in = new java.io.FileInputStream(logFile);
            java.io.FileOutputStream os = new java.io.FileOutputStream(out);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            in.close();
            os.close();
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /*
     * 1.9.86 性能专项（P0）：日志落盘改为**批量 + 常开句柄**。
     *
     * 旧实现每写一行日志就 FileWriter(append) → write → close：
     * 每条候选的每次轮询都会打日志，于是「一次 open + 一次 close」
     * 就是一条候选里最贵的系统调用之一（外置存储上尤其明显）。
     *
     * 现在：行先进内存缓冲，攒到 32 行或距上次落盘 >= 800ms 才真正写一次，
     * 并且整个任务期间**复用同一个 FileWriter**（不再反复 open/close）。
     * 退出、收尾、崩溃前都要调 flushFileLog()，保证日志不丢。
     */
    private static final int LOG_FLUSH_LINES = 32;
    private static final long LOG_FLUSH_MS = 800L;

    private java.io.FileWriter logWriter = null;
    private final StringBuilder logBuf = new StringBuilder(4096);
    private int logBufLines = 0;
    private long logLastFlushAt = 0L;

    private void appendFileLog(String line) {
        synchronized (logBuf) {
            try {
                java.text.SimpleDateFormat fmt = HMS.get();
                if (logBufLines == 0) {
                    logBuf.append('[').append(fmt.format(new java.util.Date())).append("] ");
                } else {
                    logBuf.append('\n').append('[').append(fmt.format(new java.util.Date()))
                            .append("] ");
                }
                logBuf.append(line);
                logBufLines++;
                long now = System.currentTimeMillis();
                boolean due = logBufLines >= LOG_FLUSH_LINES
                        || (now - logLastFlushAt) >= LOG_FLUSH_MS;
                if (due) flushFileLogLocked(now);
            } catch (Throwable ignored) {}
        }
    }

    /** 把内存里的日志行真正写进文件（幂等；无内容时直接返回）。 */
    private void flushFileLog() {
        synchronized (logBuf) {
            flushFileLogLocked(System.currentTimeMillis());
        }
    }

    private void flushFileLogLocked(long now) {
        if (logBufLines == 0) return;
        try {
            ensureFileLog();
            if (logFile == null) { logBuf.setLength(0); logBufLines = 0; return; }
            if (logWriter == null) {
                logWriter = new java.io.FileWriter(logFile, true);
            }
            logWriter.write(logBuf.toString());
            logBuf.append('\n');
            logWriter.write("\n");
            logWriter.flush();
            logBuf.setLength(0);
            logBufLines = 0;
            logLastFlushAt = now;
        } catch (Throwable t) {
            /* 写失败：丢掉这一批，绝不因为日志影响主流程。
             * 句柄也一并作废，下次重新打开。 */
            logBuf.setLength(0);
            logBufLines = 0;
            try { if (logWriter != null) logWriter.close(); } catch (Throwable ignored) {}
            logWriter = null;
        }
    }

    /** 关闭日志句柄（任务结束/服务销毁时调用，保证最后一批不丢）。 */
    private void closeFileLog() {
        synchronized (logBuf) {
            flushFileLogLocked(System.currentTimeMillis());
            try { if (logWriter != null) logWriter.close(); } catch (Throwable ignored) {}
            logWriter = null;
        }
    }

    /** 日志时间戳格式器（SimpleDateFormat 非线程安全，每线程一份）。 */
    private static final ThreadLocal<java.text.SimpleDateFormat> HMS =
            new ThreadLocal<java.text.SimpleDateFormat>() {
                @Override protected java.text.SimpleDateFormat initialValue() {
                    return new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
                }
            };

    /**
     * 把队列状态推给界面。
     *
     * <h3>1.9.86 性能专项（P0）</h3>
     * 旧实现每次 {@code TaskQueue.load(this)} —— 一次完整文件读取 + 全量 JSON 解析，
     * 只为了把「刚写下去的同一份数据」再读回来。而 {@code notifyQueue()} 在
     * 任务收尾、派生下一本、作废残留等路径上被调用十余次，全部在 worker 线程上，
     * 与引擎的 su 调用抢 IO。
     *
     * <p>改用 {@link TaskQueue#loadSnapshot}：优先用「本进程刚成功写入」的镜像，
     * 没有镜像才真读盘。<b>校验盘上数据可信度的 {@code load()} 一字未动</b> ——
     * 缓存只服务界面推送，不参与任何恢复/判定。
     */
    private void notifyQueue() {
        List<TaskQueue.Task> q = TaskQueue.loadSnapshot(this);
        for (UiCallback cb : callbacks) cb.onQueueChanged(q);
    }

    private void stopSelfSafe() {
        try {
            // 先把通知撤掉再退出前台，否则会残留一条"正在初始化…"
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTI_ID);
            if (foregroundOk) stopForeground(true);
        } catch (Exception ignored) {}
        foregroundOk = false;
        stopSelf();
    }

    /** 启动服务的便捷方法 */
    public static void start(Context ctx) {
        Intent i = new Intent(ctx, CrackService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }
}
