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
 * 用户自备字典的准入一致性门禁（2026-12-05 全系统审计 A-01）。
 *
 * <h3>这个测试要证明什么</h3>
 * 审计发现 P0：服务端 {@code checkByName} 对非内置字典 {@code id == null}，
 * 于是用户在 UI 停用一本自备字典后，服务端查不到 AssetStore 记录，一律放行。
 *
 * <p>修复要点：服务端必须按**文件内容 sha256** 构造与 UI 侧相同的
 * {@code AssetId.user(...)}，这样两边算出的 id 一致，store 才能命中。
 *
 * <p>本测试验证：同一份文件，UI 路径（{@code check(Entry, store)}）与服务端路径
 * （{@code checkByName(name, file, store)}）对同一个停用操作**给出相同结论**。
 */
public class UserDictAdmissionTest {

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
        File d = Files.createTempDirectory("wpf-userdict").toFile();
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
        System.out.println("== A. 用户自备字典：UI 与服务端 id 必须一致 ==");
        idConsistency();

        System.out.println("== B. 停用后两条路径都必须拒绝 ==");
        bothPathsDeny();

        System.out.println("== C. 重新启用后两条路径都放行 ==");
        bothPathsAllow();

        System.out.println("== D. 文件内容变化后 id 变化（内容即身份）==");
        contentIdentity();

        System.out.println();
        System.out.println("=== 用户字典准入一致性: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    /* ── A. id 一致性 ─────────────────────────────────────────── */
    static void idConsistency() throws Exception {
        File dir = tmpDir();
        File f = write(dir, "我的字典.txt", "12345678", "admin123", "my pass 1");

        // UI 路径：Entry.assetId() 用文件内容 sha256
        DictStore.Entry e = new DictStore.Entry(f, DictStore.detectRule(f));
        AssetId uiId = e.assetId();
        ok("Entry.assetId() 非空", uiId != null, "");
        ok("Entry.assetId() 是 user: 前缀", uiId != null && uiId.value.startsWith("user:"),
                uiId == null ? "null" : uiId.value);

        // 服务端路径：checkByName 内部算出的 id 应当相同
        // 通过「先写 store 再让 checkByName 读」来间接验证
        File storeFile = AssetStore.fileFor(tmpDir());
        AssetStore store = AssetStore.load(storeFile);
        store.setLifecycle(uiId, AssetMeta.Lifecycle.QUARANTINED,
                AssetMeta.Quality.UNKNOWN, AssetMeta.Provenance.UNKNOWN, "user disabled");
        store.save(storeFile);
        AssetStore re = AssetStore.load(storeFile);

        // 若服务端算出的 id 与 uiId 不同，这里会读到 ENABLED → allowed=true → 测试失败
        DictAdmission.Decision server = DictAdmission.checkByName("我的字典", f, re);
        ok("服务端按内容哈希命中同一条 store 记录", !server.allowed, server.toString());
        eq("服务端拒绝原因是隔离",
                AssetMeta.Lifecycle.QUARANTINED, server.lifecycle);
    }

    /* ── B. 停用后都拒绝 ─────────────────────────────────────── */
    static void bothPathsDeny() throws Exception {
        File dir = tmpDir();
        File f = write(dir, "自备.txt", "12345678", "abcdefgh", "qwerty123");
        DictStore.Entry e = new DictStore.Entry(f, false);

        File storeFile = AssetStore.fileFor(tmpDir());
        AssetStore store = AssetStore.load(storeFile);
        store.setLifecycle(e.assetId(), AssetMeta.Lifecycle.QUARANTINED,
                AssetMeta.Quality.UNKNOWN, AssetMeta.Provenance.UNKNOWN, "test");
        store.save(storeFile);
        AssetStore re = AssetStore.load(storeFile);

        DictAdmission.Decision ui = DictAdmission.check(e, re);
        DictAdmission.Decision svc = DictAdmission.checkByName("自备", f, re);

        ok("UI 路径拒绝", !ui.allowed, ui.toString());
        ok("服务端路径拒绝", !svc.allowed, svc.toString());
        eq("两条路径生命周期一致", ui.lifecycle, svc.lifecycle);
        eq("两条路径可执行条数一致", ui.validRecords, svc.validRecords);
    }

    /* ── C. 重新启用后都放行 ─────────────────────────────────── */
    static void bothPathsAllow() throws Exception {
        File dir = tmpDir();
        File f = write(dir, "恢复.txt", "12345678", "abcdefgh", "qwerty123");
        DictStore.Entry e = new DictStore.Entry(f, false);

        File storeFile = AssetStore.fileFor(tmpDir());
        AssetStore store = AssetStore.load(storeFile);
        store.setLifecycle(e.assetId(), AssetMeta.Lifecycle.ENABLED,
                AssetMeta.Quality.UNKNOWN, AssetMeta.Provenance.UNKNOWN, "re-enabled");
        store.save(storeFile);
        AssetStore re = AssetStore.load(storeFile);

        DictAdmission.Decision ui = DictAdmission.check(e, re);
        DictAdmission.Decision svc = DictAdmission.checkByName("恢复", f, re);
        ok("UI 路径放行", ui.allowed, ui.toString());
        ok("服务端路径放行", svc.allowed, svc.toString());
        eq("两条路径可执行条数一致", ui.validRecords, svc.validRecords);
    }

    /* ── D. 内容即身份 ───────────────────────────────────────── */
    static void contentIdentity() throws Exception {
        File dir = tmpDir();
        File f1 = write(dir, "a.txt", "12345678", "abcdefgh");
        File f2 = write(dir, "b.txt", "12345678", "abcdefgh");
        File f3 = write(dir, "c.txt", "12345678", "abcdefgh", "zzzzzzzz");

        AssetId id1 = new DictStore.Entry(f1, false).assetId();
        AssetId id2 = new DictStore.Entry(f2, false).assetId();
        AssetId id3 = new DictStore.Entry(f3, false).assetId();

        eq("同内容不同名 → 同一 id", id1.value, id2.value);
        ok("不同内容 → 不同 id", !id1.value.equals(id3.value),
                id1.value + " vs " + id3.value);
    }
}
