package io.github.wlmosv_png.wpaforge.audit;

import java.util.ArrayList;
import java.util.List;

/**
 * 队列的「目标隔离」不变量（1.9.99）。
 *
 * <h3>钉死的真机事故</h3>
 * 2026-12-20：队列里同时有 {@code 92:93:7D:45:DC:EF} 与 {@code 6A:93:7D:41:CC:3B}
 * 两个目标的暂停任务。
 * <ul>
 *   <li>{@code nextPending} 只看状态不看目标 → 计划按队首（可能是另一个网络）加载；</li>
 *   <li>界面显示的是用户刚选的目标，「继续」却跑到别的网络上。</li>
 * </ul>
 *
 * <h3>本测试验证的三条不变量</h3>
 * <ol>
 *   <li>{@link TaskQueue#nextPendingForTarget} 只返回**同目标**的活动任务；</li>
 *   <li>它不影响既有 {@link TaskQueue#nextPending} 的语义（旧调用方行为不变）；</li>
 *   <li>{@link TaskQueue#stopPlainTasksForTarget} 只作废**同目标 + 非计划 + 活动态**，
 *       绝不碰别的目标、计划任务、已完成任务，也不删条目。</li>
 * </ol>
 *
 * <p>用真实 {@link TaskQueue} + 注入式内存存储（{@code StoreIo} 接缝），
 * 断言基于真实对象字段，不看日志文本。
 */
public final class TaskQueueTargetScopeTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    /** 内存版 StoreIo（与既有测试同一做法：只替换字节进出）。 */
    static final class MemStore implements StoreIo {
        final java.util.Map<String, byte[]> files = new java.util.HashMap<>();

        @Override public boolean isFile(String n) { return files.get(n) != null; }
        @Override public boolean exists(String n) { return files.containsKey(n); }
        @Override public long length(String n) {
            byte[] b = files.get(n); return b == null ? 0 : b.length;
        }
        @Override public java.io.InputStream openRead(String n) throws java.io.IOException {
            byte[] b = files.get(n);
            if (b == null) throw new java.io.FileNotFoundException(n);
            return new java.io.ByteArrayInputStream(b);
        }
        @Override public java.io.OutputStream openWrite(String n) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream() {
                @Override public void close() { files.put(n, toByteArray()); }
            };
            return bo;
        }
        @Override public java.io.OutputStream beginWrite(String n) { return openWrite(n); }
        @Override public boolean finishWrite(String n, java.io.OutputStream h) {
            try { h.close(); } catch (Exception ignored) {}
            return files.containsKey(n);
        }
        @Override public void abortWrite(String n, java.io.OutputStream h) {
            try { h.close(); } catch (Exception ignored) {}
        }
        @Override public boolean delete(String n) { return files.remove(n) != null; }
        @Override public boolean rename(String f, String t) {
            byte[] b = files.remove(f);
            if (b == null) return false;
            files.put(t, b);
            return true;
        }
        @Override public String[] list() { return files.keySet().toArray(new String[0]); }
        @Override public String describe() { return "mem:test"; }
    }

    private static TaskQueue.Task task(String id, String ssid, String bssid,
                                       TaskQueue.State st, boolean fromPlan) {
        TaskQueue.Task t = new TaskQueue.Task();
        t.id = id;
        t.ssid = ssid;
        t.bssid = bssid;
        t.state = st;
        t.fromPlan = fromPlan;
        t.dictName = "d-" + id;
        t.dictPath = "/tmp/" + id + ".txt";
        return t;
    }

    private static TaskQueue.Task find(List<TaskQueue.Task> l, String id) {
        for (TaskQueue.Task t : l) if (id.equals(t.id)) return t;
        return null;
    }

    public static void main(String[] args) {
        System.out.println("=== TaskQueueTargetScope（一次运行只服务一个目标） ===");

        final String A_SSID = "2.4G-3", A_BSSID = "92:93:7D:45:DC:EF";
        final String B_SSID = "2.4G-3", B_BSSID = "6A:93:7D:41:CC:3B";
        final String A_KEY = TriedSet.targetKey(A_BSSID, A_SSID);
        final String B_KEY = TriedSet.targetKey(B_BSSID, B_SSID);

        MemStore mem = new MemStore();
        try {
            TaskQueue.setStoreForTest(mem);

            List<TaskQueue.Task> src = new ArrayList<>();
            src.add(task("b1", B_SSID, B_BSSID, TaskQueue.State.PAUSED, true));   // 队首是别的目标
            src.add(task("a1", A_SSID, A_BSSID, TaskQueue.State.PAUSED, true));   // 目标 A 的计划任务
            src.add(task("a2", A_SSID, A_BSSID, TaskQueue.State.PENDING, false)); // 目标 A 的单字典任务
            src.add(task("a3", A_SSID, A_BSSID, TaskQueue.State.DONE_MISS, false));
            TaskQueue.Task saved = TaskQueue.save(null, src) ? src.get(0) : null;
            ok("前置：内存队列写入成功", saved != null, "save 返回 false");

            // ── 1. 按目标取待办 ─────────────────────────────────────────
            /* 1.9.99 规格修正：**PENDING 优先于 PAUSED**。
             *
             * 队列里 a2 是 PENDING（「已经排好、就等执行」，用户点继续后就是它），
             * a1 是 PAUSED（要等用户再点一次）。服务端当然应先跑 PENDING。
             * 旧断言要求「取 A 的第一条」= 按文件顺序，那正是
             * 「刚被置 PENDING 的任务被跳过、服务去接管另一条暂停任务」的来源。
             */
            TaskQueue.Task gotA = TaskQueue.nextPendingForTarget(null, A_KEY);
            ok("nextPendingForTarget(A) 取 A 的 PENDING（a2），而不是队首的 B、也不是 A 的 PAUSED",
                    gotA != null && "a2".equals(gotA.id),
                    gotA == null ? "null" : gotA.id);

            TaskQueue.Task gotB2 = TaskQueue.nextPendingForTarget(null, B_KEY);
            ok("目标只有 PAUSED 时回落 PAUSED（B → b1）",
                    gotB2 != null && "b1".equals(gotB2.id),
                    gotB2 == null ? "null" : gotB2.id);

            TaskQueue.Task gotB = TaskQueue.nextPendingForTarget(null, B_KEY);
            ok("nextPendingForTarget(B) 取到 B", gotB != null && "b1".equals(gotB.id),
                    gotB == null ? "null" : gotB.id);

            TaskQueue.Task gotEmpty = TaskQueue.nextPendingForTarget(null, "");
            ok("空 key 等价于 nextPending（旧语义不变）",
                    gotEmpty != null && "b1".equals(gotEmpty.id),
                    gotEmpty == null ? "null" : gotEmpty.id);

            TaskQueue.Task gotNone = TaskQueue.nextPendingForTarget(null, "deadbeef");
            ok("没有待办的目标返回 null（不误取别人的任务）", gotNone == null,
                    gotNone == null ? "-" : gotNone.id);

            // ── 2. 作废同目标的单字典待办 ───────────────────────────────
            int n = TaskQueue.stopPlainTasksForTarget(null, A_KEY);
            ok("只作废 1 条（A 的单字典 PENDING；A 的计划任务与 DONE 不动）", n == 1, "n=" + n);

            List<TaskQueue.Task> after = TaskQueue.load(null);
            TaskQueue.Task a1 = find(after, "a1");
            TaskQueue.Task a2 = find(after, "a2");
            TaskQueue.Task a3 = find(after, "a3");
            TaskQueue.Task b1 = find(after, "b1");
            ok("A 的计划任务仍是 PAUSED（不被误伤）",
                    a1 != null && a1.state == TaskQueue.State.PAUSED,
                    a1 == null ? "missing" : a1.state.name());
            ok("A 的单字典任务被置 STOPPED（条目仍在，可追溯）",
                    a2 != null && a2.state == TaskQueue.State.STOPPED,
                    a2 == null ? "missing" : a2.state.name());
            ok("已完成任务状态不变",
                    a3 != null && a3.state == TaskQueue.State.DONE_MISS,
                    a3 == null ? "missing" : a3.state.name());
            ok("别的目标的暂停任务完全不动",
                    b1 != null && b1.state == TaskQueue.State.PAUSED,
                    b1 == null ? "missing" : b1.state.name());

            // ── 3. 幂等：再作废一次不会重复计数 ─────────────────────────
            int n2 = TaskQueue.stopPlainTasksForTarget(null, A_KEY);
            ok("重复调用幂等（第二次作废 0 条）", n2 == 0, "n2=" + n2);

            // ── 4. 空 key 不做任何事（防止误清全队列）──────────────────
            int n3 = TaskQueue.stopPlainTasksForTarget(null, "");
            ok("空目标键 → 0 条（绝不误清）", n3 == 0, "n3=" + n3);

        } catch (Throwable t) {
            fail++;
            System.out.println("  FAIL 未预期异常: " + t);
            t.printStackTrace();
        } finally {
            TaskQueue.setStoreForTest(null);
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
