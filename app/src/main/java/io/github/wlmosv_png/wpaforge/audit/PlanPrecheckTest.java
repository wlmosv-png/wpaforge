package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 多字典计划接力预检的回归门禁（2026-12-05，M-01）。
 *
 * <h3>问题</h3>
 *
 * 旧实现 {@code reportToPlan} 在 {@code st.advanced} 时直接
 * {@code deriveForPlan} 建下一本任务，**不查准入**。那本若已被停用 /
 * 隔离 / 归档 / 删除，任务会先建起来、再在 {@code executeTask} 的第四道
 * 防线被拒 —— 用户看到「任务闪一下就变 DONE_MISS」，既没说明原因，
 * 也让计划白走一格。
 *
 * <h3>修法与风险</h3>
 *
 * 在接力点加预检。**但不能「拒绝就不建」** —— 那会让计划卡在 RUNNING、
 * 队列无任务、下次启动重复撞同一本。正确做法是：
 *
 * <pre>
 *   while (可推进) {
 *       查准入 → 不可用：skipped++ / skipReason=原因 / apply(MISS) 推进 → continue
 *       可用   → deriveForPlan → break
 *   }
 * </pre>
 *
 * <p>全部不可用时 {@code apply(MISS)} 在「无余本」落 DONE_MISS，
 * {@code isTerminal()} 为真，后续 {@code apply} 被终态拦截 —— 不死循环。
 *
 * <h3>本测试锁什么</h3>
 *
 * 由于 {@code reportToPlan} 是 Android Service 的实例方法（JVM 里无法
 * 直接 new），这里复刻它的**纯函数部分**：{@code planOutcomeOf} +
 * {@code DictPlan.apply} 的状态推进循环，验证各种可用性组合下的终态。
 * 这与 {@code DictRelayChainTest} 的做法一致（按生产顺序重放生产方法）。
 *
 * <p>同时用真实 {@link DictAdmission} 判断合成文件的准入结论，
 * 保证「哪些本会被跳过」不是假想。
 */
public class PlanPrecheckTest {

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

    static File assetDir() {
        String root = System.getProperty("wpaforge.root");
        if (root == null || root.isEmpty()) root = "/workspace/wpaforge";
        return new File(root, "app/src/main/assets/builtin");
    }

    static File tmpDir() throws Exception {
        File d = Files.createTempDirectory("wpf-precheck").toFile();
        d.deleteOnExit();
        return d;
    }

    static void writeLines(File f, String... lines) throws Exception {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            for (String l : lines) { w.write(l); w.write("\n"); }
        }
    }

    /** 造一本「可用」字典：全新内容 → user: 命名空间 → ENABLED */
    static File usable(File dir, String name) throws Exception {
        File f = new File(dir, name);
        writeLines(f, "goodpass1", "goodpass2", "goodpass3");
        return f;
    }

    /** 造一本「不可用」字典：内容等于隔离的 alnum.txt → QUARANTINED */
    static File quarantined(File dir, String name) throws Exception {
        File f = new File(dir, name);
        Files.copy(new File(assetDir(), "alnum.txt").toPath(), f.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return f;
    }

    /**
     * 复刻 {@code reportToPlan} 的预检推进循环（纯函数部分）。
     *
     * @return 最终停在的计划（状态 + 下标 + 每本是否被跳过）
     */
    static DictPlan runPrecheck(DictPlan p, List<File> files, AssetStore store) {
        /* 第一本已经「跑完未命中」，进入接力 */
        DictPlan.Outcome o = DictPlan.Outcome.MISS;
        DictPlan.Step st = p.apply(o);
        if (!st.advanced) return p;

        int guard = 0;
        while (st.advanced && guard++ <= p.items.size()) {
            DictPlan.Item nx = p.current();
            if (nx == null) break;

            DictAdmission.Decision d = DictAdmission.checkByName(nx.name,
                    new File(nx.path), store);
            if (!d.allowed) {
                nx.skipped++;
                nx.skipReason = d.reason == null ? "" : d.reason;
                st = p.apply(DictPlan.Outcome.MISS);
                continue;
            }
            break;   // 遇到可用的，停在这里（生产里接着 deriveForPlan）
        }
        return p;
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== A. 全部可用：接力到第 2 本，无跳过 ==");
        allUsable();

        System.out.println("== B. 第一项不可用：跳过它，落到第 2 本 ==");
        firstBad();

        System.out.println("== C. 中间项不可用：跳过后继续 ==");
        middleBad();

        System.out.println("== D. 最后一项不可用：走到终态，不死循环 ==");
        lastBad();

        System.out.println("== E. 全部不可用：DONE_MISS 终态，不死循环 ==");
        allBad();

        System.out.println("== F. 跳过的本不计入实际处理 ==");
        skippedNotCounted();

        System.out.println("== G. 预检通过 ≠ 已执行 ==");
        precheckIsNotExecution();

        System.out.println("== H. 跳过原因可持久化（重启后仍可见）==");
        skipReasonPersists();

        System.out.println();
        System.out.println();
        System.out.println("=== 计划预检测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    static DictPlan plan(String... paths) {
        DictPlan p = new DictPlan();
        p.state = DictPlan.State.RUNNING;
        p.index = 0;
        p.autoAdvance = true;
        for (String path : paths) {
            DictPlan.Item it = new DictPlan.Item(path, new File(path).getName());
            p.items.add(it);
        }
        return p;
    }

    static AssetStore emptyStore() {
        return AssetStore.load(new File(System.getProperty("java.io.tmpdir"),
                ".wpf-precheck-store-" + System.nanoTime()));
    }

    /* ── A ─────────────────────────────────────────────────── */
    static void allUsable() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt"), a2 = usable(dir, "B.txt"), a3 = usable(dir, "C.txt");
        DictPlan p = plan(a1.getAbsolutePath(), a2.getAbsolutePath(), a3.getAbsolutePath());
        p = runPrecheck(p, Arrays.asList(a1, a2, a3), emptyStore());
        eq("停在第 2 本（index=1）", 1, p.index);
        eq("状态仍 RUNNING", DictPlan.State.RUNNING, p.state);
        eq("无跳过", 0, p.items.get(1).skipped);
    }

    /* ── B ─────────────────────────────────────────────────── */
    static void firstBad() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt");
        File b = quarantined(dir, "B.txt");
        File c = usable(dir, "C.txt");
        DictPlan p = plan(a1.getAbsolutePath(), b.getAbsolutePath(), c.getAbsolutePath());
        p = runPrecheck(p, Arrays.asList(a1, b, c), emptyStore());
        eq("跳过第 2 本，停在第三本（index=2）", 2, p.index);
        eq("第 2 本被标记跳过", 1, p.items.get(1).skipped);
        ok("第 2 本有跳过原因", !p.items.get(1).skipReason.isEmpty(),
                p.items.get(1).skipReason);
        eq("第 3 本没被跳过", 0, p.items.get(2).skipped);
    }

    /* ── C ─────────────────────────────────────────────────── */
    static void middleBad() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt");
        File b = quarantined(dir, "B.txt");
        DictPlan p = plan(a1.getAbsolutePath(), b.getAbsolutePath());
        p = runPrecheck(p, Arrays.asList(a1, b), emptyStore());
        /* A 跑完 → 接力到 B → B 不可用 → 无余本 → DONE_MISS */
        eq("无余本 → DONE_MISS", DictPlan.State.DONE_MISS, p.state);
        ok("计划已终态", p.state.isTerminal(), p.state.name());
        eq("B 被标记跳过", 1, p.items.get(1).skipped);
    }

    /* ── D ─────────────────────────────────────────────────── */
    static void lastBad() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt");
        File a2 = usable(dir, "B.txt");
        File c = quarantined(dir, "C.txt");
        DictPlan p = plan(a1.getAbsolutePath(), a2.getAbsolutePath(), c.getAbsolutePath());
        p = runPrecheck(p, Arrays.asList(a1, a2, c), emptyStore());
        eq("停在第二本（可用）", 1, p.index);
        eq("状态 RUNNING", DictPlan.State.RUNNING, p.state);
        eq("第三本尚未被评估（还没走到）", 0, p.items.get(2).skipped);
    }

    /* ── E ─────────────────────────────────────────────────── */
    static void allBad() throws Exception {
        File dir = tmpDir();
        File a = quarantined(dir, "A.txt");
        File b = quarantined(dir, "B.txt");
        File c = quarantined(dir, "C.txt");
        DictPlan p = plan(a.getAbsolutePath(), b.getAbsolutePath(), c.getAbsolutePath());

        long t0 = System.currentTimeMillis();
        p = runPrecheck(p, Arrays.asList(a, b, c), emptyStore());
        long ms = System.currentTimeMillis() - t0;

        eq("全部不可用 → DONE_MISS", DictPlan.State.DONE_MISS, p.state);
        ok("计划已终态", p.state.isTerminal(), p.state.name());
        ok("没有死循环（耗时 < 2s）", ms < 2000, ms + "ms");
        /* 第 1 本算「已跑完」，第 2、3 本被跳过 */
        int skipped = 0;
        for (DictPlan.Item it : p.items) skipped += it.skipped;
        eq("两本被跳过", 2, skipped);
    }

    /* ── F ─────────────────────────────────────────────────── */
    static void skippedNotCounted() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt");
        File b = quarantined(dir, "B.txt");
        DictPlan p = plan(a1.getAbsolutePath(), b.getAbsolutePath());
        p.items.get(1).dictSize = 13255;   // 假装这本有 13255 条
        p = runPrecheck(p, Arrays.asList(a1, b), emptyStore());

        /* 关键：被跳过的本 dictSize 不为 0，但它一条都没跑。
         * 计划里必须能从 skipped / skipReason 看出「这本没执行」，
         * 而不是靠 dictSize 推断。 */
        eq("B 的 dictSize 保留原值", 13255, p.items.get(1).dictSize);
        eq("B 的 skipped=1 表明整本未执行", 1, p.items.get(1).skipped);
        ok("B 的 skipReason 说明原因", !p.items.get(1).skipReason.isEmpty(), "");
    }

    /* ── G ─────────────────────────────────────────────────── */
    static void precheckIsNotExecution() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt");
        File a2 = usable(dir, "B.txt");
        DictPlan p = plan(a1.getAbsolutePath(), a2.getAbsolutePath());
        p = runPrecheck(p, Arrays.asList(a1, a2), emptyStore());

        /* 预检通过只代表「能跑」，不代表「跑过」 */
        DictPlan.Item cur = p.current();
        ok("停在的那本 offset 仍是 0（未执行）", cur.offset == 0, "" + cur.offset);
        eq("停在的那本 skipped=0", 0, cur.skipped);
    }

    /* ── H ─────────────────────────────────────────────────── */
    static void skipReasonPersists() throws Exception {
        File dir = tmpDir();
        File a1 = usable(dir, "A.txt");
        File b = quarantined(dir, "B.txt");
        DictPlan p = plan(a1.getAbsolutePath(), b.getAbsolutePath());
        p = runPrecheck(p, Arrays.asList(a1, b), emptyStore());
        String reason = p.items.get(1).skipReason;
        ok("有跳过原因", !reason.isEmpty(), reason);

        /* 走一遍 encode/decode（DictPlan 的落盘格式） */
        File planFile = new File(dir, "plan.json");
        ok("计划能落盘", p.save(planFile), "");
        DictPlan back = DictPlan.load(planFile);
        ok("重新读出来", back != null, "");
        eq("跳过原因往返保持", reason, back.items.get(1).skipReason);
        eq("跳过计数往返保持", 1, back.items.get(1).skipped);
    }
}
