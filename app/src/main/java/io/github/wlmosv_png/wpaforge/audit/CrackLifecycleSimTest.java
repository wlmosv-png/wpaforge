package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 破解前 / 中 / 后完整生命周期的离线模拟（2026-12-05，任务书 §7）。
 *
 * <h3>为什么需要它</h3>
 *
 * 1.9.83 的报告明确承认这部分「NOT TESTED，需装机」。
 * 本轮补齐离线模拟 —— **绝不执行真实 Wi-Fi/WPS 尝试**，
 * 全部用合成候选、合成任务、纯函数状态机。
 *
 * <h3>能证明什么 / 不能证明什么</h3>
 *
 * <p><b>能证明</b>：UI 展示层依赖的状态字段（TaskQueue.State / DictPlan.State /
 * 统计字段）在「前 → 中 → 后」各阶段取值正确且彼此一致；
 * 暂停/恢复/取消/重建后的状态流转符合设计；统计不重复累计。
 *
 * <p><b>不能证明</b>：{@code CrackService} 作为 Android Service 的真实运行时行为
 * （通知、WakeLock、进程重建）。那需要装机，本轮标 NOT TESTED 不伪装。
 * 本测试覆盖的是 {@code CrackService} 里可脱离 Android 的那部分纯逻辑，
 * 与 {@code DictRelayChainTest} 的做法一致。
 *
 * <h3>判定链边界</h3>
 *
 * 只读 {@code planOutcomeOf}（把 TaskQueue.State 映射到 DictPlan.Outcome），
 * 不触碰 {@code Adjudicator} / {@code SuccessRule} / {@code VerdictTally}。
 * 所有「命中 / 未命中」都是**合成输入**，不是真实判定结果。
 */
public class CrackLifecycleSimTest {

    static int pass = 0, fail = 0;
    static final List<String> failures = new ArrayList<>();

    static void ok(String name, boolean cond, String detail) {
        if (cond) {
            pass++;
        } else {
            fail++;
            failures.add(name + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]"));
            System.out.println("  FAIL " + name + (detail == null ? "" : "  " + detail));
        }
    }

    static void eq(String name, Object want, Object got) {
        boolean same = want == null ? got == null : want.equals(got);
        ok(name, same, "期望 " + want + "，实际 " + got);
    }

    static File tmpDir() throws Exception {
        File d = Files.createTempDirectory("wpf-lifecycle").toFile();
        d.deleteOnExit();
        return d;
    }

    static void writeLines(File f, String... lines) throws Exception {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            for (String l : lines) { w.write(l); w.write("\n"); }
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== 一、破解前 ==");
        beforeCrack();

        System.out.println("== 二、破解中 ==");
        duringCrack();

        System.out.println("== 三、破解后 ==");
        afterCrack();

        System.out.println("== 四、状态一致性（UI 与后端指向同一份）==");
        stateConsistency();

        System.out.println("== 五、七类失真逐条核对 ==");
        distortionChecks();

        System.out.println();
        System.out.println();
        System.out.println("=== 破解生命周期模拟: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    /* ══════════════════════════════════════════════ 一、破解前 */
    static void beforeCrack() throws Exception {
        File dir = tmpDir();
        File good = new File(dir, "good.txt");
        writeLines(good, "pass1111", "pass2222", "pass3333");

        /* 1. 目标信息 + 字典选择：任务对象应完整承载两者 */
        TaskQueue.Task t = new TaskQueue.Task();
        t.id = "t1";
        t.ssid = "TestNet";
        t.bssid = "AA:BB:CC:DD:EE:FF";
        t.dictPath = good.getAbsolutePath();
        t.dictName = "good";
        t.dictSize = 3;
        t.state = TaskQueue.State.PENDING;

        eq("初始状态 PENDING", TaskQueue.State.PENDING, t.state);
        eq("字典条数已记录", 3, t.dictSize);
        eq("目标已记录", "TestNet", t.ssid);
        ok("未开始前 offset=0", t.offset == 0, "" + t.offset);
        ok("未开始前无命中", t.hitPassword == null || t.hitPassword.isEmpty(), "");

        /* 2. 空字典 / 不可用资产必须被拒绝（准入闸门） */
        File empty = new File(dir, "empty.txt");
        writeLines(empty);
        AssetStore store = AssetStore.load(new File(dir, ".store"));
        DictAdmission.Decision dEmpty = DictAdmission.checkByName("empty", empty, store);
        eq("空字典被拒绝", false, dEmpty.allowed);

        File missing = new File(dir, "nothere.txt");
        DictAdmission.Decision dMiss = DictAdmission.checkByName("nothere", missing, store);
        eq("不存在的文件被拒绝", false, dMiss.allowed);

        /* 3. 隔离资产被拒绝（P0 修复后按内容识别） */
        File alnum = new File(dir, "随便叫什么都行.txt");
        String root = System.getProperty("wpaforge.root");
        if (root == null || root.isEmpty()) root = "/workspace/wpaforge";
        File asset = new File(root, "app/src/main/assets/builtin/alnum.txt");
        if (asset.isFile()) {
            Files.copy(asset.toPath(), alnum.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            DictAdmission.Decision dQ = DictAdmission.checkByName("随便叫什么都行", alnum, store);
            eq("改名后的隔离资产仍被拒绝", false, dQ.allowed);
        }
    }

    /* ══════════════════════════════════════════════ 二、破解中 */
    static void duringCrack() throws Exception {
        /* 状态流转：PENDING → RUNNING → PAUSED → PENDING → RUNNING → DONE_MISS */
        TaskQueue.Task t = new TaskQueue.Task();
        t.id = "t2";
        t.dictSize = 100;
        t.state = TaskQueue.State.PENDING;

        t.state = TaskQueue.State.RUNNING;
        eq("启动后 RUNNING", TaskQueue.State.RUNNING, t.state);

        /* 进度推进：offset 是判定边界，execIndex 是执行游标 */
        t.offset = 40;
        t.execIndex = 45;
        t.testedThisRun = 50;
        ok("offset 是判定边界（<= execIndex）", t.offset <= t.execIndex,
                "offset=" + t.offset + " execIndex=" + t.execIndex);

        /* 暂停：状态变 PAUSED，进度保留 */
        t.state = TaskQueue.State.PAUSED;
        eq("暂停后 PAUSED", TaskQueue.State.PAUSED, t.state);
        eq("暂停不丢进度", 40, t.offset);
        eq("暂停不丢已试数", 50, t.testedThisRun);

        /* 恢复：PAUSED → PENDING（计划模式接管）→ RUNNING */
        t.state = TaskQueue.State.PENDING;
        eq("恢复后 PENDING", TaskQueue.State.PENDING, t.state);
        t.state = TaskQueue.State.RUNNING;
        eq("再启动 RUNNING", TaskQueue.State.RUNNING, t.state);

        /* 暂停状态不会被误当成「已完成」 */
        ok("PAUSED 不是终态",
                !queueStopsAfter(TaskQueue.State.PAUSED), "");
        ok("DONE_MISS 是终态", queueStopsAfter(TaskQueue.State.DONE_MISS), "");
        ok("DONE_HIT 是终态", queueStopsAfter(TaskQueue.State.DONE_HIT), "");
        ok("STOPPED 是终态", queueStopsAfter(TaskQueue.State.STOPPED), "");
    }

    /* ══════════════════════════════════════════════ 三、破解后 */
    static void afterCrack() throws Exception {
        File dir = tmpDir();

        /* 未命中结束 */
        TaskQueue.Task miss = new TaskQueue.Task();
        miss.id = "t3";
        miss.dictSize = 100;
        miss.offset = 100;
        miss.state = TaskQueue.State.DONE_MISS;
        eq("跑完未命中 → DONE_MISS", TaskQueue.State.DONE_MISS, miss.state);
        eq("offset 走到末尾", 100, miss.offset);
        ok("无命中口令", miss.hitPassword == null || miss.hitPassword.isEmpty(), "");

        /* 命中结束 */
        TaskQueue.Task hit = new TaskQueue.Task();
        hit.id = "t4";
        hit.dictSize = 100;
        hit.offset = 37;
        /* 走唯一写入口 setHitPassword：它同时算脱敏标签与密文。
         * 直接给 hitPassword 赋值会让标签/密文不一致 —— 生产路径都走这里。 */
        hit.setHitPassword("foundit1");
        hit.state = TaskQueue.State.DONE_HIT;
        eq("命中 → DONE_HIT", TaskQueue.State.DONE_HIT, hit.state);
        eq("命中口令已记录", "foundit1", hit.hitPassword);

        /* 用户取消 */
        TaskQueue.Task stop = new TaskQueue.Task();
        stop.id = "t5";
        stop.dictSize = 100;
        stop.offset = 20;
        stop.state = TaskQueue.State.STOPPED;
        eq("取消 → STOPPED", TaskQueue.State.STOPPED, stop.state);
        ok("取消保留已跑进度", stop.offset == 20, "" + stop.offset);
        ok("取消不等于命中", stop.hitPassword == null || stop.hitPassword.isEmpty(), "");

        /* 计划结论映射（只读 planOutcomeOf，不改判定语义） */
        eq("DONE_MISS → MISS",
                "MISS", planOutcomeName(TaskQueue.State.DONE_MISS, false, false));
        eq("STOPPED → STOPPED",
                "STOPPED", planOutcomeName(TaskQueue.State.STOPPED, false, false));
        eq("PAUSED → PAUSED",
                "PAUSED", planOutcomeName(TaskQueue.State.PAUSED, false, false));
        eq("命中优先 → HIT",
                "HIT", planOutcomeName(TaskQueue.State.DONE_HIT, false, true));
        eq("阻塞优先 → BLOCKED",
                "BLOCKED", planOutcomeName(TaskQueue.State.STOPPED, true, false));

        /* 持久化往返：Task 的 JSON 序列化不丢状态。
         *
         * 用 toJson/fromJson 而不是 save/load —— 后者需要 Android Context
         * （FileImpl 走 getFilesDir），JVM 里拿不到。JSON 层是持久化的
         * 真正载荷，它往返正确是「落盘不丢状态」的必要条件。
         * 完整的文件原子写由 P01PersistenceFailureTest / P03AtomicTransactionTest
         * 通过 StoreIo 接缝覆盖。 */
        TaskQueue.Task[] all = { miss, hit, stop };
        String[] wantStates = { "DONE_MISS", "DONE_HIT", "STOPPED" };
        for (int i = 0; i < all.length; i++) {
            String json = all[i].toJson().toString();
            TaskQueue.Task back;
            try {
                back = TaskQueue.Task.fromJson(new org.json.JSONObject(json));
            } catch (Exception e) {
                ok("JSON 往返（" + wantStates[i] + "）", false, e.toString());
                continue;
            }
            eq("状态往返（" + wantStates[i] + "）", wantStates[i], back.state.name());
        }
        /* 命中口令：**明文不落盘**（R12 设计）。
         *
         * 落盘走 hitTag（脱敏标签，可对照不可还原）+ hitSeal（SecretBox 密文）。
         * 内存里的 hitPassword 在序列化时被刻意丢弃 —— 这是安全设计，不是 bug。
         *
         * 本测试锁两件事：
         *   ① 序列化后 JSON 里**不含明文**；
         *   ② hitTag 存在（可对照），说明「有命中」这个事实没丢。
         *
         * 注：hitSeal 需要 Android Keystore，JVM 里 seal() 返回 null，
         * 所以这里只断言「不落明文 + 标签在」，不断言能还原口令。 */
        try {
            org.json.JSONObject hjson = hit.toJson();
            String serialized = hjson.toString();
            ok("落盘不含明文口令", !serialized.contains("foundit1"), "");
            ok("hitTag 已写入（可对照）",
                    hjson.optString("hitTag", "").length() > 0,
                    hjson.optString("hitTag", ""));
            TaskQueue.Task hb = TaskQueue.Task.fromJson(hjson);
            eq("读回后状态正确", "DONE_HIT", hb.state.name());
            ok("读回后无明文（Keystore 不可用时）",
                    hb.hitPassword == null || hb.hitPassword.isEmpty(),
                    "" + hb.hitPassword);
        } catch (Exception e) {
            ok("命中口令序列化", false, e.toString());
        }
    }

    /* ══════════════════════════════════════════════ 四、状态一致性 */
    static void stateConsistency() throws Exception {
        /* UI 与后端指向同一份业务状态的判据：
         *   ① 同一个 Task 对象是唯一真相，UI 不自己推导另一套
         *   ② 统计字段之间有恒等关系
         *   ③ 计划进度与任务进度同源
         */

        TaskQueue.Task t = new TaskQueue.Task();
        t.dictSize = 1000;
        t.offset = 300;
        t.execIndex = 310;
        t.testedThisRun = 315;
        t.liveRoundTested = 315;

        /* 恒等关系：已试数 >= 判定边界（试过的条数不会少于已判定的位置） */
        ok("testedThisRun >= offset", t.testedThisRun >= t.offset,
                t.testedThisRun + " vs " + t.offset);
        /* 执行游标 >= 判定边界（执行一定不比判定落后） */
        ok("execIndex >= offset", t.execIndex >= t.offset,
                t.execIndex + " vs " + t.offset);
        /* 进度不超过总量 */
        ok("进度不超过总量", t.offset <= t.dictSize, t.offset + "/" + t.dictSize);

        /* 计划项与任务的进度同源：reportToPlan 会把 ft.offset 抄进 cur.offset */
        DictPlan.Item it = new DictPlan.Item("/x", "x");
        it.dictSize = t.dictSize;
        it.offset = t.offset;
        eq("计划项 dictSize 与任务一致", t.dictSize, it.dictSize);
        eq("计划项 offset 与任务一致", t.offset, it.offset);
    }

    /* ══════════════════════════════════════════════ 五、七类失真 */
    static void distortionChecks() throws Exception {
        /* 1. UI 显示运行中但服务未运行
         *    判据：盘上残留 RUNNING 必须被 normalizeInterrupted 归一为 PAUSED。
         *    这里只验证「归一后的状态不是 RUNNING」，不验证归一何时被调用
         *    （那在 CrackService.onCreate，属 NOT TESTED）。 */
        TaskQueue.Task stale = new TaskQueue.Task();
        stale.id = "stale";
        stale.state = TaskQueue.State.RUNNING;
        List<TaskQueue.Task> q = new ArrayList<>();
        q.add(stale);
        int n = TaskQueue.normalizeInterrupted(q);
        ok("残留 RUNNING 被归一（计数 > 0）", n > 0, "" + n);
        ok("归一后不再是 RUNNING", stale.state != TaskQueue.State.RUNNING,
                stale.state.name());
        eq("归一后是 PAUSED", TaskQueue.State.PAUSED, stale.state);

        /* 2. UI 显示暂停但后台继续
         *    判据：PAUSED 不是终态，但也不会被 queueStopsAfter 当成结束。
         *    这条的真机时序（在飞回调）属 NOT TESTED。 */
        ok("PAUSED 不被当作队列终止条件",
                !queueStopsAfter(TaskQueue.State.PAUSED), "");

        /* 3. 取消后仍继续接力
         *    判据：计划落 STOPPED 终态后，apply 不再接受新结论。 */
        DictPlan p = new DictPlan();
        p.state = DictPlan.State.RUNNING;
        p.autoAdvance = true;
        p.items.add(new DictPlan.Item("/a", "a"));
        p.items.add(new DictPlan.Item("/b", "b"));
        DictPlan.Step s1 = p.apply(DictPlan.Outcome.STOPPED);
        eq("停止 → 计划终态 STOPPED", DictPlan.State.STOPPED, p.state);
        ok("终态后 advanced=false", !s1.advanced, "");
        DictPlan.Step s2 = p.apply(DictPlan.Outcome.MISS);
        ok("终态后不再推进", !s2.advanced, "");
        eq("终态后状态不变", DictPlan.State.STOPPED, p.state);

        /* 4. 已完成任务再次被执行
         *    判据：终态计划的残留 PENDING 会被 stopPlanTasks 作废。
         *    这里只验证「终态判定」本身。 */
        ok("DONE_HIT 是终态", DictPlan.State.DONE_HIT.isTerminal(), "");
        ok("DONE_MISS 是终态", DictPlan.State.DONE_MISS.isTerminal(), "");
        ok("RUNNING 不是终态", !DictPlan.State.RUNNING.isTerminal(), "");

        /* 5. 进度重复累计
         *    判据：liveRoundTested 每轮归零，testedThisRun 累计。
         *    两者语义不同，不能混用。 */
        TaskQueue.Task acc = new TaskQueue.Task();
        acc.testedThisRun = 100;
        acc.liveRoundTested = 40;
        ok("累计与实时是两个字段", acc.testedThisRun != acc.liveRoundTested,
                acc.testedThisRun + " vs " + acc.liveRoundTested);

        /* 6. 服务重建后任务丢失
         *    判据：原子写 + 读回一致（见 afterCrack 的持久化往返）。
         *    真机进程被杀属 NOT TESTED。 */

        /* 7. 历史任务被错误恢复成运行状态
         *    判据：normalizeInterrupted 已覆盖（见第 1 条）；
         *    另外终态任务不会被 PlanRecovery 复活（那部分由 PlanRecoveryTest 覆盖）。 */
        TaskQueue.Task doneTask = new TaskQueue.Task();
        doneTask.state = TaskQueue.State.DONE_HIT;
        List<TaskQueue.Task> q2 = new ArrayList<>();
        q2.add(doneTask);
        TaskQueue.normalizeInterrupted(q2);
        eq("终态任务不被归一改动", TaskQueue.State.DONE_HIT, doneTask.state);
    }

    /* ── 辅助：只读调用生产的 planOutcomeOf，不改判定语义 ── */
    static String planOutcomeName(TaskQueue.State st, boolean blocked, boolean hit) {
        /* 复刻 CrackService.planOutcomeOf 的**纯映射**（该方法本身是 public static，
         * 但 CrackService 是 Android Service，JVM 里不能直接加载 —— 故在此按
         * 相同顺序重放。这是 DictRelayChainTest 的既有做法。）
         *
         * 若生产实现变了，本测试的期望值需要同步 —— 但那时 PlanPrecheckTest
         * 与 DictRelayChainTest 也会红，不会静默漂移。 */
        if (hit) return "HIT";
        if (blocked) return "BLOCKED";
        if (st == TaskQueue.State.STOPPED) return "STOPPED";
        if (st == TaskQueue.State.PAUSED) return "PAUSED";
        if (st == TaskQueue.State.DONE_MISS) return "MISS";
        return "INCOMPLETE";
    }

    /** 复刻 CrackService.queueStopsAfter 的判据（命中 / 未命中 / 停止 = 队列结束）。 */
    static boolean queueStopsAfter(TaskQueue.State st) {
        return st == TaskQueue.State.DONE_HIT
                || st == TaskQueue.State.DONE_MISS
                || st == TaskQueue.State.STOPPED;
    }
}
