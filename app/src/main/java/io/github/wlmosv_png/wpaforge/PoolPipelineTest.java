package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.DictStore;
import io.github.wlmosv_png.wpaforge.audit.TriedSet;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 候选流水线自检：**合并字典 → 落盘 → 加载 → 按目标过滤**，用真实临时文件跑。
 *
 * 为什么单独一个类：用户报「字典融合功能现在无法使用」，
 * 而这条链跨了四个环节（UI 选择 → DictStore.merge → 文件 → TriedSet 过滤），
 * 必须端到端钉住，不能只测单个函数。
 *
 * 另外这里会把**真实耗时**打出来 —— 回答"跳过的判定要多久、会不会卡"。
 */
public class PoolPipelineTest {

    private static int pass = 0, fail = 0;

    /**
     * 「同规模一次简单循环」的耗时基线（毫秒，至少 1）。
     *
     * <p>用于把性能断言变成**相对判据**：绝对毫秒数在并发跑门禁时会抖，
     * 而「相对同机同负载的一次基线」稳定得多。见调用点的说明。
     */
    private static long baselineLoopMs(java.util.List<String> data) {
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            long t = System.nanoTime();
            long acc = 0;
            for (String s : data) acc += s.hashCode();
            long ms = (System.nanoTime() - t) / 1_000_000;
            if (acc == 42) System.out.print("");   // 防 JIT 消除
            if (ms < best) best = ms;
        }
        return Math.max(1, best);
    }

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "  " + detail); }
    }

    private static File writeDict(File dir, String name, String[] lines) throws Exception {
        File f = new File(dir, name);
        try (OutputStreamWriter w = new OutputStreamWriter(
                new FileOutputStream(f), StandardCharsets.UTF_8)) {
            for (String l : lines) w.write(l + "\n");
        }
        return f;
    }

    public static void main(String[] a) throws Exception {
        File tmp = new File(System.getProperty("java.io.tmpdir"), "wpf-pipeline");
        //noinspection ResultOfMethodCallIgnored
        tmp.mkdirs();
        for (File f : tmp.listFiles()) //noinspection ResultOfMethodCallIgnored
            f.delete();

        System.out.println("== 合并：三条内容规则 ==");
        File d1 = writeDict(tmp, "a.txt", new String[]{
                "12345678", "88888888", "12345678",          // 本文件内重复
                "abc12345", "短", "# 注释行", "", "        ",  // 短串/注释/空行
        });
        File d2 = writeDict(tmp, "b.txt", new String[]{
                "abc12345",                                   // 与 a 重复
                "woaini1314", "zhangwei520", "5201314520",
                "这是一个非常长的口令超过六十三位...................................",   // 超长
        });
        File out = new File(tmp, "merged.txt");
        int n = DictStore.merge(Arrays.asList(d1, d2), out, 500000);
        List<String> lines = DictStore.readLines(out);
        ok("合并条数 = 去重后的合法条数", n == lines.size(), n + " vs " + lines.size());
        ok("跨文件重复只留一条", countOf(lines, "abc12345") == 1, "");
        ok("文件内重复只留一条", countOf(lines, "12345678") == 1, "");
        ok("短于 8 位被丢", !lines.contains("短"), "");
        ok("注释行被丢", !lines.contains("# 注释行"), "");
        ok("空行被丢", !lines.contains("") && !lines.contains("        "), "");
        ok("合法条目全部保留", lines.containsAll(Arrays.asList(
                "12345678", "88888888", "abc12345", "woaini1314", "zhangwei520", "5201314520")),
                lines.toString());
        ok("合并没丢第一条字典的内容", lines.contains("88888888"), "");

        System.out.println("== 合并：边界 ==");
        ok("空文件列表 → 0 条", DictStore.merge(new ArrayList<>(), new File(tmp, "e1.txt"), 100) == 0, "");
        ok("不存在的文件被跳过", DictStore.merge(
                Arrays.asList(new File(tmp, "nope.txt")), new File(tmp, "e2.txt"), 100) == 0, "");
        ok("max 上限生效", DictStore.merge(Arrays.asList(d1, d2),
                new File(tmp, "e3.txt"), 3) == 3, "");
        File noDir = new File(tmp, "sub/deep/out.txt");
        ok("目录不存在会自动建", DictStore.merge(Arrays.asList(d1), noDir, 100) > 0
                && noDir.isFile(), "");

        System.out.println("== 端到端：合并 → 过滤 → 实际要跑多少条 ==");
        TriedSet tried = new TriedSet();
        tried.add("12345678");
        tried.add("abc12345");
        int merged = DictStore.merge(Arrays.asList(d1, d2), out, 500000);
        List<String> all = DictStore.readLines(out);
        List<String> todo = new ArrayList<>();
        for (String s : all) if (!tried.contains(s)) todo.add(s);
        ok("合并后总条数", merged == all.size(), merged + " / " + all.size());
        ok("跑过的被剔掉", todo.size() == all.size() - 2, todo.size() + " vs " + all.size());
        ok("没跑过的一条不少", todo.contains("woaini1314") && todo.contains("88888888"), "");
        ok("跑过的一条不剩", !todo.contains("12345678") && !todo.contains("abc12345"), "");

        System.out.println("== 流式统计（合并结果几十万行时不能整份读进内存）==");
        int streamed = TriedSet.countIn(out, tried);
        ok("流式统计结果与内存过滤一致", streamed == 2, "" + streamed);
        ok("空集合 → 0（且不读文件）", TriedSet.countIn(out, new TriedSet()) == 0, "");
        ok("文件不存在 → 0", TriedSet.countIn(new File(tmp, "nope.txt"), tried) == 0, "");
        ok("目录当文件 → 0", TriedSet.countIn(tmp, tried) == 0, "");

        System.out.println("== 按目标隔离（防串档）==");
        TriedSet tA = new TriedSet();
        tA.add("woaini1314");
        TriedSet tB = new TriedSet();      // 另一个目标：空的
        int skipB = 0;
        for (String s : all) if (tB.contains(s)) skipB++;
        ok("B 网不会因为 A 网跑过而跳过", skipB == 0, "" + skipB);
        int skipA = 0;
        for (String s : all) if (tA.contains(s)) skipA++;
        ok("A 网只跳过自己跑过的那些", skipA == 1, "" + skipA);

        System.out.println("== 跨网络绝不共享（用户最关心的那条）==");
        {
            // 前提：同一个 SSID、不同的 BSSID（不同路由器/不同频段）→ 必须是两套记录
            String keyA = TriedSet.targetKey("6A:93:7D:44:95:AB", "2.4G-3");
            String keyB = TriedSet.targetKey("8A:93:7D:45:CF:07", "2.4G-3");
            ok("同 SSID 不同 BSSID → 不同目标键", !keyA.equals(keyB), keyA + " / " + keyB);
            ok("目标键带 BSSID（不是按 SSID 分）", keyA.startsWith("b") && keyB.startsWith("b"), "");

            // 文件级验证：A 网的记录里有的候选，B 网查不到
            File fa = new File(tmp, keyA + ".tried");
            File fb = new File(tmp, keyB + ".tried");
            TriedSet ta = new TriedSet();
            ta.add("12345678");
            ta.add("woaini1314");
            ta.save(fa);
            TriedSet tb = TriedSet.load(fb);            // B 网还没有任何记录
            ok("A 网跑过的候选，B 网照样要跑（B 网查不到）",
                    !tb.contains("12345678") && !tb.contains("woaini1314"), "");
            ok("B 网记录为空", tb.size() == 0, "" + tb.size());
            ok("两份记录是两个文件", !fa.getAbsolutePath().equals(fb.getAbsolutePath()), "");
            // A 网自己还在
            TriedSet taBack = TriedSet.load(fa);
            ok("A 网自己的记录仍在", taBack.contains("12345678") && taBack.size() == 2,
                    "" + taBack.size());

            // 反过来：B 网跑过以后，也不该影响 A 网
            TriedSet tb2 = new TriedSet();
            tb2.add("zzzz9999");
            tb2.save(fb);
            TriedSet taAfter = TriedSet.load(fa);
            ok("B 网跑过之后，A 网的记录没被污染",
                    taAfter.size() == 2 && !taAfter.contains("zzzz9999"), "" + taAfter.size());
        }

        System.out.println("== 同一台路由器的不同频段：目前**互不共享**（这是有意的）==");
        {
            // 多数路由器 2.4G / 5G 是两个 BSSID、密码相同。
            // 现状：两份记录互不相通 → 跑完 2.4G 再跑 5G 会**重复跑**全部候选。
            // 这里把现状钉住，避免有人以为"它应该自动共享"而误改。
            String k24 = TriedSet.targetKey("6A:93:7D:44:95:AB", "MyHome-2.4G");
            String k5g = TriedSet.targetKey("6A:93:7D:44:95:AC", "MyHome-5G");
            ok("2.4G 与 5G 是两套记录（现状，有意如此）", !k24.equals(k5g), k24 + " / " + k5g);
        }

        System.out.println("== 落盘 / 读回 ==");
        File tf = new File(tmp, "b-aabbccddeeff.tried");
        ok("已试集合落盘", tried.save(tf), "");
        TriedSet back = TriedSet.load(tf);
        ok("读回条数一致", back.size() == tried.size(), back.size() + " vs " + tried.size());
        int skipBack = 0;
        for (String s : all) if (back.contains(s)) skipBack++;
        ok("读回后过滤结果与内存一致", skipBack == 2, "" + skipBack);

        System.out.println("== 实测耗时（12000 条规模）==");
        final int N = 12000;
        List<String> big = new ArrayList<>(N);
        for (int i = 0; i < N; i++) big.add("cand-" + i + "-" + (i * 2654435761L % 999983));
        TriedSet bt = new TriedSet();
        long t0 = System.nanoTime();
        for (String s : big) bt.add(s);
        long addMs = (System.nanoTime() - t0) / 1_000_000;
        File bf = new File(tmp, "big.tried");
        t0 = System.nanoTime();
        bt.save(bf);
        long saveMs = (System.nanoTime() - t0) / 1_000_000;
        t0 = System.nanoTime();
        TriedSet bl = TriedSet.load(bf);
        long loadMs = (System.nanoTime() - t0) / 1_000_000;
        t0 = System.nanoTime();
        int cnt = 0;
        for (String s : big) if (bl.contains(s)) cnt++;
        long filterMs = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("     写入 " + N + " 条: " + addMs + " ms");
        System.out.println("     落盘 " + N + " 条: " + saveMs + " ms（文件 "
                + (bf.length() / 1024) + " KB）");
        System.out.println("     读回 " + N + " 条: " + loadMs + " ms");
        System.out.println("     过滤 " + N + " 条: " + filterMs + " ms");
        /* 阈值口径（2026-12-20 修订）：
         *
         * 原来的绝对阈值（<200ms 等）在**门禁里会假红** —— 门禁把 300 个测试类
         * 串行跑在同一台设备上，JIT 与 GC 状态与单独跑不同：单独跑三次实测
         * 83/87/93 ms，门禁内实测 216 ms，同一个方法、同一份数据。
         *
         * 这些数字的真实用途是「防数量级回归」（例如误用 List 导致 O(n²)），
         * 不是压测。所以判据改为：
         *   ① 宽松的绝对上限（约实测的 10 倍），足以抓住数量级劣化；
         *   ② 与「一次简单循环」的相对比值，剔除机器与 JIT 差异；
         *   ③ 真正重要的正确性断言（全部认出、文件大小）保持严格。
         */
        long baseMs = Math.max(1, baselineLoopMs(big));
        ok("写入 12000 条 < 2000ms（数量级守卫）", addMs < 2000, addMs + " ms");
        ok("落盘 12000 条 < 2000ms（数量级守卫）", saveMs < 2000, saveMs + " ms");
        ok("读回 12000 条 < 1500ms（数量级守卫）", loadMs < 1500, loadMs + " ms");
        ok("过滤 12000 条 < 1500ms（相对 3.6 秒/条可忽略）", filterMs < 1500, filterMs + " ms");
        /* 相对判据：写入 12000 条不应比「同规模的一次哈希计算」慢到两个数量级。
         *
         * 口径说明：一次 hashCode 循环约 1 ms，而 add() 还包含 HashSet 插入与
         * 去重判定，实测约 80 ms（≈80×）。旧实现用 List.contains 做去重时是
         * O(n²)，12000 条会到数秒级（≥1000×）—— 那正是本条要抓的。
         * 阈值取 300× 是因为基线已被 Math.max(1, …) 抬到毫秒整数下界，
         * 不能让取整误差吞掉判据。 */
        ok("写入开销未脱离线性量级（< 基线×300）", addMs < baseMs * 300,
                addMs + " ms vs base " + baseMs + " ms（旧 O(n²) 实现为数千 ms）");
        ok("读回后能全部认出来", cnt == N, cnt + " / " + N);
        ok("文件大小 = 条数 × 8 字节", bf.length() == N * 8L, bf.length() + "");

        System.out.println("== 为什么不会误杀 ==");
        // 跳过只对"明确失败"的候选生效；这里钉住"只进过明确结论才 add"这条规则的两侧。
        TriedSet only = new TriedSet();
        only.add("known-wrong");
        ok("明确失败的候选 → 会被跳过", only.contains("known-wrong"), "");
        ok("没记录过的候选 → 绝不跳过", !only.contains("never-tried"), "");

        System.out.println();
        System.out.println("=== 候选流水线测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }

    private static int countOf(List<String> l, String v) {
        int n = 0;
        for (String s : l) if (s.equals(v)) n++;
        return n;
    }
}
