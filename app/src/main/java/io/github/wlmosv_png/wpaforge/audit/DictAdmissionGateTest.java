package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.io.OutputStreamWriter;
import java.io.FileOutputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 字典准入与闸门的一致性门禁（2026-12-05 P0/P1 整改）。
 *
 * <h3>这个测试要证明什么</h3>
 * <ol>
 *   <li><b>F-01</b>：{@link PassphraseGate} 是唯一闸门，merge → save → load 全链路
 *       接受结果一致 —— 不再出现「合并时接受、加载时拒绝」；</li>
 *   <li><b>F-02</b>：{@link DictAdmission} 拒绝 QUARANTINED / ARCHIVED / 空内容，
 *       且拒绝理由明确；ACTIVE 不受影响；</li>
 *   <li><b>F-03</b>：空模板（validRecordCount == 0）不可准入，即使生命周期是 ENABLED；</li>
 *   <li><b>统计口径</b>：raw / parsed / valid / rejected 之间有可追溯关系。</li>
 * </ol>
 *
 * <p>全部合成数据，不含真实目标信息。
 */
public class DictAdmissionGateTest {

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
        File d = Files.createTempDirectory("wpf-gate").toFile();
        d.deleteOnExit();
        return d;
    }

    static File write(File dir, String name, String... lines) throws Exception {
        File f = new File(dir, name);
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            for (String l : lines) { w.write(l); w.write("\n"); }
        }
        return f;
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== A. PassphraseGate 单一闸门 ==");
        gateCases();

        System.out.println("== B. merge / save / load 全链路一致（F-01 核心） ==");
        mergeSaveLoadConsistency();

        System.out.println("== C. DictAdmission 生命周期拒绝（F-02） ==");
        admissionLifecycle();

        System.out.println("== D. 空内容不可准入（F-03） ==");
        admissionEmpty();

        System.out.println("== E. 统计口径可追溯 ==");
        countTraceability();

        System.out.println();
        System.out.println("=== 字典准入与闸门: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }

    /* ── A. 闸门 ─────────────────────────────────────────────── */
    static void gateCases() {
        // 合法
        ok("8 位数字通过", PassphraseGate.accept("12345678"), "");
        ok("63 位通过", PassphraseGate.accept(rep('a', 63)), "");
        ok("含空格（0x20）通过", PassphraseGate.accept("my pass 1"), "");
        ok("含符号通过", PassphraseGate.accept("p@ssw0rd!"), "");

        // 长度
        ok("7 位拒绝", !PassphraseGate.accept("1234567"), "");
        ok("64 位拒绝", !PassphraseGate.accept(rep('a', 64)), "");
        eq("7 位原因 TOO_SHORT", PassphraseGate.Reason.TOO_SHORT,
                PassphraseGate.check("1234567"));
        eq("64 位原因 TOO_LONG", PassphraseGate.Reason.TOO_LONG,
                PassphraseGate.check(rep('a', 64)));

        // 字符集
        ok("中文拒绝", !PassphraseGate.accept("测试wifi123"), "");
        ok("全角拒绝", !PassphraseGate.accept("ｗｉｆｉ1234"), "");
        ok("emoji 拒绝", !PassphraseGate.accept("📶home123"), "");
        ok("contraseña 拒绝", !PassphraseGate.accept("contraseña"), "");
        eq("contraseña 原因 NON_ASCII", PassphraseGate.Reason.NON_ASCII,
                PassphraseGate.check("contraseña"));

        // 空
        ok("null 拒绝", !PassphraseGate.accept(null), "");
        ok("空串拒绝", !PassphraseGate.accept(""), "");
        eq("空串原因 EMPTY", PassphraseGate.Reason.EMPTY, PassphraseGate.check(""));

        // 控制符
        ok("含换行拒绝", !PassphraseGate.accept("1234\n5678"), "");
        ok("含 tab 拒绝", !PassphraseGate.accept("1234\t5678"), "");
    }

    /* ── B. 全链路一致性 ─────────────────────────────────────── */
    static void mergeSaveLoadConsistency() throws Exception {
        File dir = tmpDir();

        /* 关键用例：审计发现的那一条。
         * contraseña 含非 ASCII —— 旧实现 merge 收下、load 拒掉，
         * 于是「已生成 N 条」比实际能跑的多 1。 */
        File src = write(dir, "src.txt",
                "12345678",
                "contraseña",          // 非 ASCII，必须两处都拒
                "short",               // 太短
                "123456789",
                rep('x', 64),          // 太长
                "admin123",
                "12345678",            // 重复
                "# 注释行",
                "",
                "my pass 1");          // 含空格，合法

        // ① DictStore.merge（多选合并路径）
        File merged = new File(dir, "merged.txt");
        int n = DictStore.merge(java.util.Collections.singletonList(src), merged, 500000);
        List<Candidate> loaded = DictStore.load(merged, 0);
        eq("DictStore.merge 条数 == load 条数", n, loaded.size());
        ok("DictStore.merge 不含 contraseña",
                !contains(merged, "contraseña"), "");
        ok("DictStore.merge 不含 short", !contains(merged, "short"), "");
        ok("DictStore.merge 保留 my pass 1", contains(merged, "my pass 1"), "");

        // ② BuiltinMerge（精华包路径）—— 用同样的数据模拟一本"书"
        final List<String> lines = new ArrayList<>();
        for (String l : new String[]{"12345678", "contraseña", "short", "123456789",
                rep('x', 64), "admin123", "12345678", "# 注释", "", "my pass 1"}) {
            lines.add(l);
        }
        BuiltinMerge.LineSource src2 = item -> lines;
        // 造一个最小 Item 集合不现实（构造器包内可见），改用 dirSource
        File bookDir = tmpDir();
        write(bookDir, "01 内置弱口令常用.txt", lines.toArray(new String[0]));
        List<BuiltinDicts.Item> books = new ArrayList<>();
        for (BuiltinDicts.Item it : BuiltinDicts.items()) {
            if (it.asset.equals("weak.txt")) { books.add(it); break; }
        }
        BuiltinMerge.Out out = BuiltinMerge.merge(books, BuiltinMerge.dirSource(bookDir));
        File pack = new File(dir, "pack.txt");
        DictStore.save(pack, out.lines);
        List<Candidate> packLoaded = DictStore.load(pack, 0);
        eq("BuiltinMerge.keptCount == load 条数", out.keptCount(), packLoaded.size());
        ok("BuiltinMerge 拒掉 contraseña", out.rejectedCount >= 1,
                "rejected=" + out.rejectedCount);
        ok("BuiltinMerge 拒因含 NON_ASCII",
                out.rejectedByReason.containsKey(PassphraseGate.Reason.NON_ASCII), "");
        ok("BuiltinMerge 不含 contraseña", !contains(pack, "contraseña"), "");

        // ③ 幂等：同样输入两次，结果一致
        BuiltinMerge.Out out2 = BuiltinMerge.merge(books, BuiltinMerge.dirSource(bookDir));
        eq("两次 merge kept 相同", out.keptCount(), out2.keptCount());
        eq("两次 merge rejected 相同", out.rejectedCount, out2.rejectedCount);

        // ④ 保存失败不得报成功
        File badTarget = new File(dir, "nodir/sub/x.txt");
        // 父目录可建，所以这里测「目标本身是目录」这种真失败
        File asDir = new File(dir, "asdir.txt");
        asDir.mkdirs();
        boolean saved = DictStore.save(asDir, java.util.Collections.singletonList("12345678"));
        ok("目标是目录时 save 返回 false", !saved, "返回 " + saved);
    }

    /* ── C. 生命周期 ─────────────────────────────────────────── */
    static void admissionLifecycle() throws Exception {
        File dir = tmpDir();
        File good = write(dir, "good.txt", "12345678", "admin123", "my pass 1");

        // ACTIVE 通过
        DictAdmission.Decision d = DictAdmission.check(
                good, AssetMeta.of(AssetMeta.Lifecycle.ENABLED), null);
        ok("ENABLED 允许", d.allowed, d.toString());
        ok("ENABLED 无拒绝理由", d.reason.isEmpty(), d.reason);
        eq("ENABLED validRecords=3", 3, d.validRecords);

        // QUARANTINED 拒绝
        d = DictAdmission.check(good, AssetMeta.of(AssetMeta.Lifecycle.QUARANTINED), null);
        ok("QUARANTINED 拒绝", !d.allowed, d.toString());
        ok("QUARANTINED 有理由", !d.reason.isEmpty(), "");
        ok("QUARANTINED 理由提到隔离", d.reason.contains("隔离"), d.reason);
        eq("QUARANTINED lifecycle 字段正确",
                AssetMeta.Lifecycle.QUARANTINED, d.lifecycle);

        // ARCHIVED 拒绝
        d = DictAdmission.check(good, AssetMeta.of(AssetMeta.Lifecycle.ARCHIVED), null);
        ok("ARCHIVED 拒绝", !d.allowed, d.toString());
        ok("ARCHIVED 理由提到回收站", d.reason.contains("回收站"), d.reason);

        // MISSING 拒绝
        d = DictAdmission.check(good, AssetMeta.of(AssetMeta.Lifecycle.MISSING), null);
        ok("MISSING 拒绝", !d.allowed, d.toString());

        // IMPORTING 拒绝
        d = DictAdmission.check(good, AssetMeta.of(AssetMeta.Lifecycle.IMPORTING), null);
        ok("IMPORTING 拒绝", !d.allowed, d.toString());

        // 文件不存在
        d = DictAdmission.check(new File(dir, "nope.txt"),
                AssetMeta.of(AssetMeta.Lifecycle.ENABLED), null);
        ok("文件不存在拒绝", !d.allowed, d.toString());

        // 空文件
        File empty = new File(dir, "empty.txt");
        empty.createNewFile();
        d = DictAdmission.check(empty, AssetMeta.of(AssetMeta.Lifecycle.ENABLED), null);
        ok("空文件拒绝", !d.allowed, d.toString());

        // 持久化覆盖：fallback 是 ENABLED，但 store 里记着 QUARANTINED
        File storeFile = AssetStore.fileFor(tmpDir());
        AssetStore store = AssetStore.load(storeFile);
        AssetId id = AssetId.builtin("test.txt", false);
        store.setLifecycle(id, AssetMeta.Lifecycle.QUARANTINED,
                AssetMeta.Quality.UNKNOWN, AssetMeta.Provenance.UNKNOWN, "test");
        store.save(storeFile);
        AssetStore re = AssetStore.load(storeFile);
        d = DictAdmission.check(good, id, AssetMeta.of(AssetMeta.Lifecycle.ENABLED), re);
        ok("持久化覆盖优先于 fallback（QUARANTINED 生效）", !d.allowed, d.toString());

        // 用户改成 ENABLED 后应恢复
        re.setLifecycle(id, AssetMeta.Lifecycle.ENABLED,
                AssetMeta.Quality.UNKNOWN, AssetMeta.Provenance.UNKNOWN, "re-enable");
        re.save(storeFile);
        AssetStore re2 = AssetStore.load(storeFile);
        d = DictAdmission.check(good, id, AssetMeta.of(AssetMeta.Lifecycle.QUARANTINED), re2);
        ok("用户重新启用后允许（持久化优先）", d.allowed, d.toString());
    }

    /* ── D. 空内容 ───────────────────────────────────────────── */
    static void admissionEmpty() throws Exception {
        File dir = tmpDir();

        // 普通字典：全部是非法行 → valid=0
        File allBad = write(dir, "allbad.txt", "short", "tiny", "contraseña");
        DictAdmission.Decision d = DictAdmission.check(
                allBad, AssetMeta.of(AssetMeta.Lifecycle.ENABLED), null);
        ok("全非法普通字典拒绝", !d.allowed, d.toString());
        eq("全非法 validRecords=0", 0, d.validRecords);
        ok("拒绝理由提到没有任何通过校验", d.reason.contains("校验"), d.reason);

        // 空模板：94 的形态（前缀空、起始 0000、末尾 9999）
        File tpl = write(dir, "tpl.txt",
                "前缀:", "后缀:", "起始:0000", "末尾:9999");
        DictCount c = DictCount.of(tpl, true);
        ok("94 模板 isRule=true", c.isRule, "");
        eq("94 模板 validRecordCount=0", 0, c.validRecordCount);
        eq("94 模板 expandedCount=10000", 10000L, c.expandedCount);

        d = DictAdmission.check(tpl, AssetMeta.of(AssetMeta.Lifecycle.ENABLED), c);
        ok("空模板即使 ENABLED 也拒绝", !d.allowed, d.toString());
        ok("空模板理由提到前缀", d.reason.contains("前缀"), d.reason);

        // 填了前缀的同一模板 → 允许
        File filled = write(dir, "filled.txt",
                "前缀:1380512", "后缀:", "起始:0000", "末尾:9999");
        DictCount cf = DictCount.of(filled, true);
        ok("填了前缀 valid>0", cf.validRecordCount > 0, "" + cf.validRecordCount);
        d = DictAdmission.check(filled, AssetMeta.of(AssetMeta.Lifecycle.ENABLED), cf);
        ok("填了前缀后允许", d.allowed, d.toString());
    }

    /* ── E. 统计可追溯 ───────────────────────────────────────── */
    static void countTraceability() throws Exception {
        File dir = tmpDir();
        File f = write(dir, "trace.txt",
                "12345678",      // 有效
                "12345678",      // 重复
                "short",         // 非法（太短）
                "contraseña",    // 非法（非 ASCII）
                "# 注释",         // 跳过
                "",              // 跳过
                "admin123");     // 有效

        DictCount c = DictCount.of(f, false);
        eq("rawRecordCount=7", 7, c.rawRecordCount);
        eq("parsedRecordCount=5（跳过注释与空行）", 5, c.parsedRecordCount);
        /* uniqueRecordCount 的语义是「**通过闸门后**去重的条数」，
         * 不是「解析后去重」—— 非法行不参与唯一性（它们本来就不能用）。
         * 本例合法行：12345678、12345678（重复）、admin123 → 唯一 2 条。 */
        eq("uniqueRecordCount=2", 2, c.uniqueRecordCount);
        eq("validRecordCount=2", 2, c.validRecordCount);
        eq("invalidRecordCount=2", 2L, c.invalidRecordCount);
        eq("duplicateRecordCount=1", 1, c.duplicateRecordCount);

        // 恒等式：parsed = valid + invalid + duplicate
        eq("parsed == valid + invalid + duplicate",
                c.parsedRecordCount,
                (int) (c.validRecordCount + c.invalidRecordCount + c.duplicateRecordCount));

        // load 与 count 一致
        List<Candidate> loaded = DictStore.load(f, 0);
        eq("load 条数 == validRecordCount", c.validRecordCount, loaded.size());
    }

    /* ── 工具 ────────────────────────────────────────────────── */
    static String rep(char c, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(c);
        return sb.toString();
    }

    static boolean contains(File f, String needle) throws Exception {
        for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
            if (l.equals(needle)) return true;
        }
        return false;
    }
}
