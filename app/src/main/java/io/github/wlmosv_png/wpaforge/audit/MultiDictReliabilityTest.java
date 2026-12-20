package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public final class MultiDictReliabilityTest {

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

    static File dictFile(File dir, String name, String content) throws Exception {
        File f = new File(dir, name);
        java.io.FileOutputStream os = new java.io.FileOutputStream(f);
        os.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        os.close();
        return f;
    }

    static DictPlan.Item item(File f, int size) {
        DictPlan.Item it = new DictPlan.Item(f.getAbsolutePath(), f.getName());
        it.sha256 = DictPlan.sha256Of(f);
        it.dictSize = size;
        return it;
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== 多字典全链路可靠性（1.9.86）===");
        File dir = java.nio.file.Files.createTempDirectory("wpf-reliability").toFile();

        System.out.println("-- 1 执行游标");
        {
            DictPlan.Item it = new DictPlan.Item("/d/a.txt", "a");
            it.dictSize = 1000;
            it.setCursor(0, 44);
            ok("A1 全 TIMEOUT 一轮：offset 仍 0，execOffset=44",
                    it.offset == 0 && it.execOffset == 44, it.offset + "/" + it.execOffset);
            ok("A2 resumeStart 优先 execOffset", it.resumeStart() == 44,
                    String.valueOf(it.resumeStart()));
            it.setCursor(10, 12);
            ok("A3 offset 只前进", it.offset == 10, String.valueOf(it.offset));
            it.setCursor(5, 8);
            ok("A4 offset 不回退", it.offset == 10, String.valueOf(it.offset));
            ok("A5 execOffset 不回退", it.execOffset == 44, String.valueOf(it.execOffset));

            DictPlan.Item it2 = new DictPlan.Item("/d/b.txt", "b");
            it2.dictSize = 100;
            it2.execOffset = 3;
            it2.setCursor(30, 5);
            ok("A6 execOffset 被抬到 offset", it2.execOffset >= it2.offset,
                    it2.offset + "/" + it2.execOffset);

            DictPlan.Item it3 = new DictPlan.Item("/d/c.txt", "c");
            it3.dictSize = 10;
            it3.offset = 999;
            it3.execOffset = 500;
            it3.normalizeCursor();
            ok("A7 越界 offset 归零", it3.offset == 0, String.valueOf(it3.offset));
            ok("A8 越界 execOffset 作废", it3.execOffset == -1, String.valueOf(it3.execOffset));

            DictPlan p = new DictPlan();
            DictPlan.Item x = new DictPlan.Item("/d/x.txt", "x");
            x.dictSize = 100; x.offset = 60; x.execOffset = 88;
            x.local = DictPlan.State.DONE_MISS; x.skipped = 3; x.skipReason = "原因";
            p.add(x);
            p.resetProgress();
            DictPlan.Item y = p.items.get(0);
            ok("A9 重置清 offset", y.offset == 0, String.valueOf(y.offset));
            ok("A10 重置清 execOffset", y.execOffset == -1, String.valueOf(y.execOffset));
            ok("A11 重置清 dictSize", y.dictSize == 0, String.valueOf(y.dictSize));
            ok("A12 重置清 local", y.local == DictPlan.State.IDLE, y.local.name());
            ok("A13 重置清 skipped/skipReason",
                    y.skipped == 0 && y.skipReason.isEmpty(), y.skipped + "/" + y.skipReason);
            ok("A14 重置后 resumeStart 归零", y.resumeStart() == 0,
                    String.valueOf(y.resumeStart()));
            ok("A15 重置保留成员", p.items.size() == 1, String.valueOf(p.items.size()));
        }

        System.out.println("-- 2 队列作废范围");
        {
            ok("B1 isLive PENDING", TaskQueue.isLive(TaskQueue.State.PENDING), "");
            ok("B2 isLive RUNNING", TaskQueue.isLive(TaskQueue.State.RUNNING), "");
            ok("B3 isLive PAUSED", TaskQueue.isLive(TaskQueue.State.PAUSED), "");
            ok("B4 isLive 不含 DONE_HIT", !TaskQueue.isLive(TaskQueue.State.DONE_HIT), "");
            ok("B5 isLive 不含 DONE_MISS", !TaskQueue.isLive(TaskQueue.State.DONE_MISS), "");
            ok("B6 isLive 不含 STOPPED", !TaskQueue.isLive(TaskQueue.State.STOPPED), "");
            int live = 0;
            for (TaskQueue.State s : TaskQueue.State.values()) if (TaskQueue.isLive(s)) live++;
            ok("B7 isLive 恰好 3 个状态", live == 3, String.valueOf(live));
        }

        System.out.println("-- 3 计划状态归一");
        {
            DictPlan p = new DictPlan();
            DictPlan.Item it = new DictPlan.Item("/d/a.txt", "a");
            p.add(it);
            p.state = DictPlan.State.RUNNING;
            it.local = DictPlan.State.RUNNING;
            DictPlan.State s = p.recoverInPlace();
            ok("C1 顶层 RUNNING -> PAUSED", s == DictPlan.State.PAUSED, s.name());
            ok("C2 条目 local RUNNING -> PAUSED", it.local == DictPlan.State.PAUSED,
                    it.local.name());
            ok("C3 静态 recover(RUNNING)", DictPlan.recover(DictPlan.State.RUNNING)
                    == DictPlan.State.PAUSED, "");
            ok("C4 静态 recover(null)", DictPlan.recover(null) == DictPlan.State.IDLE, "");
            ok("C5 静态 recover(DONE_HIT) 保持", DictPlan.recover(DictPlan.State.DONE_HIT)
                    == DictPlan.State.DONE_HIT, "");
            DictPlan p2 = new DictPlan();
            p2.add(new DictPlan.Item("/d/b.txt", "b"));
            p2.state = DictPlan.State.IDLE;
            ok("C6 IDLE 归一不变", p2.recoverInPlace() == DictPlan.State.IDLE, "");
        }

        System.out.println("-- 4 准入与跳过语义");
        {
            File empty = dictFile(dir, "empty.txt", "");
            ok("D1 空字典不可用",
                    !DictAdmission.checkByName("empty", empty, null).allowed, "");
            ok("D2 不存在的字典不可用",
                    !DictAdmission.checkByName("nofile", new File(dir, "nofile.txt"), null).allowed, "");
            File good = dictFile(dir, "good.txt", "12345678\n87654321\n");
            ok("D3 正常字典可用", DictAdmission.checkByName("good", good, null).allowed, "");

            DictPlan p = new DictPlan();
            p.autoAdvance = true;
            p.state = DictPlan.State.RUNNING;
            p.add(item(empty, 0));
            p.add(item(good, 2));
            DictPlan.Step st = p.apply(DictPlan.Outcome.MISS);
            ok("D4 第一本不可用 -> 按 MISS 前进", st.advanced && p.index == 1
                    && p.state == DictPlan.State.RUNNING,
                    st.advanced + "/" + p.index + "/" + p.state.name());
            ok("D5 前进后停在第二本", p.current() != null
                    && p.current().name.equals("good.txt"),
                    p.current() == null ? "null" : p.current().name);
            ok("D6 不可用本记 DONE_MISS",
                    p.items.get(0).local == DictPlan.State.DONE_MISS,
                    p.items.get(0).local.name());
        }

        System.out.println("-- 5 持久化");
        {
            File f = new File(dir, "persist.json");
            DictPlan p = new DictPlan();
            DictPlan.Item it = new DictPlan.Item("/d/a.txt", "a");
            it.sha256 = "aaa"; it.dictSize = 100;
            p.add(it);
            p.state = DictPlan.State.RUNNING;
            ok("E1 首次落盘成功", p.save(f), "save 失败");
            ok("E2 rev 前进", p.rev >= 1, String.valueOf(p.rev));
            ok("E3 坏 JSON -> 空计划", DictPlan.fromJsonString("{not json").items.isEmpty(), "");
            ok("E4 版本不符 -> 空计划",
                    DictPlan.fromJsonString("{\"v\":999,\"items\":[]}").items.isEmpty(), "");

            DictPlan q = new DictPlan();
            DictPlan.Item qi = new DictPlan.Item("/d/b.txt", "b");
            qi.sha256 = "bbb"; qi.dictSize = 500;
            qi.offset = 7; qi.execOffset = 42;
            qi.skipped = 2; qi.skipReason = "已隔离";
            q.add(qi);
            q.state = DictPlan.State.PAUSED;
            DictPlan back = DictPlan.fromJsonString(q.toJsonString());
            ok("E5 execOffset 往返", back.items.get(0).execOffset == 42,
                    String.valueOf(back.items.get(0).execOffset));
            ok("E6 skipReason 往返", "已隔离".equals(back.items.get(0).skipReason),
                    back.items.get(0).skipReason);
            ok("E7 skipped 往返", back.items.get(0).skipped == 2,
                    String.valueOf(back.items.get(0).skipped));
            ok("E8 计划里没有口令", !back.toJsonString().contains("password")
                    && !back.toJsonString().contains("口令"), "");
        }

        System.out.println("-- 6 恢复决策");
        {
            File a = dictFile(dir, "A.txt", "11111111\n");
            File b = dictFile(dir, "B.txt", "22222222\n");

            DictPlan p = new DictPlan();
            p.autoAdvance = false;
            p.targetKey = "bKEY";
            DictPlan.Item i1 = item(a, 1);
            i1.local = DictPlan.State.DONE_MISS;
            p.add(i1);
            p.add(item(b, 1));
            p.state = DictPlan.State.PAUSED;
            PlanRecovery.Decision d = PlanRecovery.decide(p,
                    new ArrayList<TaskQueue.Task>(), "bKEY");
            ok("F1 关自动连跑 + 已完成 -> 不 ADVANCE_THEN_CREATE",
                    d.action != PlanRecovery.Action.ADVANCE_THEN_CREATE, d.action.name());
            info("F1 决策 = " + d.action);

            DictPlan p2 = new DictPlan();
            p2.autoAdvance = true;
            p2.targetKey = "bKEY";
            DictPlan.Item j1 = item(a, 1);
            j1.local = DictPlan.State.DONE_MISS;
            p2.add(j1);
            DictPlan.Item j2 = item(b, 100);
            j2.offset = 0; j2.execOffset = 37;
            p2.add(j2);
            p2.state = DictPlan.State.PAUSED;
            PlanRecovery.Decision d2 = PlanRecovery.decide(p2,
                    new ArrayList<TaskQueue.Task>(), "bKEY");
            ok("F2 开自动连跑 -> ADVANCE_THEN_CREATE",
                    d2.action == PlanRecovery.Action.ADVANCE_THEN_CREATE, d2.action.name());
            ok("F3 推进起点用 execOffset=37", d2.offset == 37, String.valueOf(d2.offset));

            DictPlan p3 = new DictPlan();
            p3.targetKey = "bKEY";
            p3.add(item(a, 1));
            p3.state = DictPlan.State.STOPPED;
            ok("F4 STOPPED -> BLOCK", PlanRecovery.decide(p3,
                    new ArrayList<TaskQueue.Task>(), "bKEY").action
                    == PlanRecovery.Action.BLOCK, "");

            DictPlan p4 = new DictPlan();
            p4.targetKey = "otherKEY";
            p4.add(item(a, 1));
            p4.state = DictPlan.State.PAUSED;
            ok("F5 目标不一致 -> NONE", PlanRecovery.decide(p4,
                    new ArrayList<TaskQueue.Task>(), "bKEY").action
                    == PlanRecovery.Action.NONE, "");

            DictPlan p5 = new DictPlan();
            p5.targetKey = "bKEY";
            p5.add(item(a, 1));
            p5.state = DictPlan.State.PAUSED;
            TaskQueue.Task t = TaskQueue.Task.from(
                    new io.github.wlmosv_png.wpaforge.core.NetRecord("ssid", "bssid", -50, 2437,
                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2,
                            false, ""),
                    a.getAbsolutePath(), a.getName(), false, false, 0, "");
            t.state = TaskQueue.State.PAUSED;
            t.fromPlan = true;
            List<TaskQueue.Task> q = new ArrayList<>();
            q.add(t);
            PlanRecovery.Decision d5 = PlanRecovery.decide(p5, q, "bKEY");
            ok("F6 已有任务 -> RUN_EXISTING",
                    d5.action == PlanRecovery.Action.RUN_EXISTING, d5.action.name());
            ok("F7 PAUSED 要求复活", d5.revivePaused, "");
        }

        System.out.println("-- 7 跨字典隔离");
        {
            File a = dictFile(dir, "iso-a.txt", "11111111\n");
            File b = dictFile(dir, "iso-b.txt", "22222222\n");
            DictPlan p = new DictPlan();
            p.autoAdvance = true;
            p.state = DictPlan.State.RUNNING;
            p.add(item(a, 100));
            p.add(item(b, 200));
            p.current().setCursor(60, 60);
            DictPlan.Step st = p.apply(DictPlan.Outcome.MISS);
            ok("G1 第一本完成 -> 前进", st.advanced && p.index == 1,
                    st.advanced + "/" + p.index);
            DictPlan.Item cur = p.current();
            ok("G2 第二本起点独立 0", cur.resumeStart() == 0,
                    String.valueOf(cur.resumeStart()));
            ok("G3 第二本 dictSize 独立", cur.dictSize == 200, String.valueOf(cur.dictSize));
            ok("G4 第一本游标保留", p.items.get(0).offset == 60
                    && p.items.get(0).dictSize == 100,
                    p.items.get(0).offset + "/" + p.items.get(0).dictSize);
            cur.setCursor(30, 30);
            ok("G5 写第二本不影响第一本", p.items.get(0).offset == 60,
                    String.valueOf(p.items.get(0).offset));
            p.move(1, -1);
            ok("G6 调序进度随条目走", p.items.get(0).name.equals("iso-b.txt")
                    && p.items.get(0).offset == 30,
                    p.items.get(0).name + "/" + p.items.get(0).offset);
            ok("G7 调序 index 跟着条目", p.current() != null
                    && p.current().name.equals("iso-b.txt"),
                    p.current() == null ? "null" : p.current().name);
        }

        System.out.println("-- 8 连续 12 本");
        {
            DictPlan p = new DictPlan();
            p.autoAdvance = true;
            p.state = DictPlan.State.RUNNING;
            final int N = 12;
            for (int i = 0; i < N; i++) {
                File f = dictFile(dir, "seq-" + i + ".txt", "pw" + i + "12345\n");
                p.add(item(f, 10 + i));
            }
            ok("H1 12 本全部加入", p.items.size() == N, String.valueOf(p.items.size()));
            int advanced = 0;
            for (int i = 0; i < N; i++) {
                ok("H2." + i + " 下标正确", p.index == i, String.valueOf(p.index));
                p.current().setCursor(5, 7);
                DictPlan.Step st = p.apply(DictPlan.Outcome.MISS);
                if (st.advanced) advanced++;
                if (i < N - 1) ok("H3." + i + " 仍在 RUNNING",
                        p.state == DictPlan.State.RUNNING, p.state.name());
            }
            ok("H4 前 N-1 本都前进", advanced == N - 1, String.valueOf(advanced));
            ok("H5 最后一本 -> DONE_MISS", p.state == DictPlan.State.DONE_MISS, p.state.name());
            ok("H6 终态后不前进", !p.apply(DictPlan.Outcome.MISS).advanced, "");
            boolean allMiss = true;
            for (DictPlan.Item it : p.items) if (it.local != DictPlan.State.DONE_MISS) allMiss = false;
            ok("H7 每本都保留自己的结论", allMiss, "");
            java.util.Set<Integer> sizes = new java.util.HashSet<>();
            for (DictPlan.Item it : p.items) sizes.add(it.dictSize);
            ok("H8 每本游标互不串用", sizes.size() == N, String.valueOf(sizes.size()));
            ok("H9 DONE_MISS 终态", p.state.isTerminal(), p.state.name());
            ok("H10 DONE_MISS 不可继续", !p.state.isResumable(), p.state.name());
        }

        System.out.println("-- 9 命中即停");
        {
            DictPlan p = new DictPlan();
            p.autoAdvance = true;
            p.state = DictPlan.State.RUNNING;
            for (int i = 0; i < 5; i++) {
                p.add(item(dictFile(dir, "hit-" + i + ".txt", "pw" + i + "12345\n"), 10));
            }
            p.apply(DictPlan.Outcome.MISS);
            p.apply(DictPlan.Outcome.MISS);
            DictPlan.Step st = p.apply(DictPlan.Outcome.HIT);
            ok("I1 命中 -> DONE_HIT", p.state == DictPlan.State.DONE_HIT, p.state.name());
            ok("I2 命中不前进", !st.advanced && p.index == 2, st.advanced + "/" + p.index);
            ok("I3 命中后终止", p.state.isTerminal(), p.state.name());
            ok("I4 命中后 apply 无效",
                    p.apply(DictPlan.Outcome.MISS).state == DictPlan.State.DONE_HIT, "");
            ok("I5 后续字典从未执行", p.items.get(3).local == DictPlan.State.IDLE
                    && p.items.get(4).local == DictPlan.State.IDLE,
                    p.items.get(3).local.name() + "/" + p.items.get(4).local.name());
        }

        System.out.println("-- 10 暂停/继续/停止/阻塞");
        {
            File a = dictFile(dir, "ps-a.txt", "11111111\n");
            File b = dictFile(dir, "ps-b.txt", "22222222\n");

            DictPlan p = new DictPlan();
            p.autoAdvance = true;
            p.state = DictPlan.State.RUNNING;
            p.add(item(a, 100));
            p.add(item(b, 200));
            p.current().setCursor(40, 40);
            DictPlan.Step st = p.apply(DictPlan.Outcome.PAUSED);
            ok("J1 暂停不前进", !st.advanced && p.index == 0, st.advanced + "/" + p.index);
            ok("J2 暂停可继续", p.state.isResumable(), p.state.name());
            ok("J3 暂停保留游标 40", p.current().resumeStart() == 40,
                    String.valueOf(p.current().resumeStart()));
            p.state = DictPlan.State.RUNNING;
            ok("J4 继续后起点仍 40", p.current().resumeStart() == 40,
                    String.valueOf(p.current().resumeStart()));
            DictPlan.Step st2 = p.apply(DictPlan.Outcome.STOPPED);
            ok("J5 停止不前进", !st2.advanced && p.index == 0, st2.advanced + "/" + p.index);
            ok("J6 停止终态", p.state.isTerminal(), p.state.name());
            ok("J7 停止不可继续", !p.state.isResumable(), p.state.name());
            ok("J8 第二本从未执行", p.items.get(1).local == DictPlan.State.IDLE,
                    p.items.get(1).local.name());

            DictPlan p2 = new DictPlan();
            p2.autoAdvance = true;
            p2.state = DictPlan.State.RUNNING;
            p2.add(item(a, 100));
            p2.add(item(b, 200));
            DictPlan.Step st3 = p2.apply(DictPlan.Outcome.BLOCKED);
            ok("J9 阻塞不前进", !st3.advanced && p2.index == 0, st3.advanced + "/" + p2.index);
            ok("J10 阻塞非终态", !p2.state.isTerminal(), p2.state.name());
            ok("J11 阻塞可继续", p2.state.isResumable(), p2.state.name());
            ok("J12 阻塞不伪装成未命中",
                    p2.items.get(0).local == DictPlan.State.BLOCKED,
                    p2.items.get(0).local.name());

            DictPlan p3 = new DictPlan();
            p3.autoAdvance = true;
            p3.state = DictPlan.State.RUNNING;
            p3.add(item(a, 100));
            p3.add(item(b, 200));
            DictPlan.Step st4 = p3.apply(DictPlan.Outcome.INCOMPLETE);
            ok("J13 未跑完不前进", !st4.advanced && p3.index == 0, st4.advanced + "/" + p3.index);
            ok("J14 未跑完落 PAUSED", p3.state == DictPlan.State.PAUSED, p3.state.name());
            ok("J15 未跑完不写成 DONE_MISS",
                    p3.items.get(0).local == DictPlan.State.PAUSED,
                    p3.items.get(0).local.name());
        }

        System.out.println("-- 11 关自动连跑");
        {
            File a = dictFile(dir, "single-a.txt", "11111111\n");
            File b = dictFile(dir, "single-b.txt", "22222222\n");
            DictPlan p = new DictPlan();
            p.autoAdvance = false;
            p.state = DictPlan.State.RUNNING;
            p.add(item(a, 100));
            p.add(item(b, 200));
            DictPlan.Step st = p.apply(DictPlan.Outcome.MISS);
            ok("K1 关自动连跑 + 有余本 -> PAUSED",
                    p.state == DictPlan.State.PAUSED, p.state.name());
            ok("K2 不前进", !st.advanced && p.index == 0, st.advanced + "/" + p.index);
            ok("K3 不谎报全部跑完", p.state != DictPlan.State.DONE_MISS, p.state.name());

            DictPlan p2 = new DictPlan();
            p2.autoAdvance = false;
            p2.state = DictPlan.State.RUNNING;
            p2.add(item(a, 100));
            p2.apply(DictPlan.Outcome.MISS);
            ok("K4 单本 -> DONE_MISS", p2.state == DictPlan.State.DONE_MISS, p2.state.name());
        }

        System.out.println();
        System.out.println("=== 多字典可靠性: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String s : failures) System.out.println("  - " + s);
            System.exit(1);
        }
    }
}
