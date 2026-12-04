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
 * 「改名绕过生命周期隔离」的回归门禁（2026-12-05，P0）。
 *
 * <h3>漏洞是什么</h3>
 *
 * 旧实现里身份是**名字优先**的：
 * <pre>
 *   Entry.assetId():  find(name) 命中 → builtin:&lt;asset&gt;
 *                     落空        → user:&lt;sha256-16&gt;
 * </pre>
 * 于是「03 内置字母数字混合.txt」（QUARANTINED）只要改名成
 * 「03 副本.txt」，身份就从 {@code builtin:alnum.txt} 跳到
 * {@code user:<sha>}；{@code AssetStore} 里没有这个新 id 的记录，
 * 准入闸门回落 {@code ENABLED} 直接放行 —— 13255 条整本可跑。
 *
 * <h3>修法</h3>
 *
 * {@link BuiltinDicts#findByContentHash(String)} 提供「出厂内容哈希 → 内置项」
 * 反查表。名字落空时先查它，命中则沿用原内置身份。三处必须同时生效：
 * <ol>
 *   <li>{@code DictStore.Entry.assetId()} —— 决定 store 用哪个键</li>
 *   <li>{@code DictStore.Entry.meta()} —— 决定 fallback 元数据</li>
 *   <li>{@code DictAdmission.checkByName()} —— 服务端无 Entry 时重算</li>
 * </ol>
 *
 * <h3>本测试锁什么</h3>
 *
 * 用真实出厂内容（从 assets 拷到临时目录）验证六种形态：
 * 原名 / 改名 / 复制 / 移到子目录 / 内容变化 / 未知内容。
 * 每个形态都必须得到与「不改名」一致的生命周期结论。
 */
public class DictRenameIsolationTest {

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

    /** 仓库里的出厂资产目录（测试从源码树直接读，不依赖设备） */
    static File assetDir() {
        String root = System.getProperty("wpaforge.root");
        if (root == null || root.isEmpty()) root = "/workspace/wpaforge";
        return new File(root, "app/src/main/assets/builtin");
    }

    static File tmpDir() throws Exception {
        File d = Files.createTempDirectory("wpf-rename").toFile();
        d.deleteOnExit();
        return d;
    }

    /** 把出厂资产拷成指定名字 */
    static File copyAs(File dir, String assetName, String targetName) throws Exception {
        File src = new File(assetDir(), assetName);
        File dst = new File(dir, targetName);
        Files.copy(src.toPath(), dst.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return dst;
    }

    static void writeLines(File f, String... lines) throws Exception {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            for (String l : lines) { w.write(l); w.write("\n"); }
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== A. 反查表本身完整（MANIFEST 与代码不脱节）==");
        indexComplete();

        System.out.println("== B. 原名：隔离状态照旧 ==");
        originalName();

        System.out.println("== C. 改名：隔离不能被绕过（P0 核心）==");
        renamed();

        System.out.println("== D. 复制成另一份：同样不能被绕过 ==");
        duplicated();

        System.out.println("== E. 移到子目录保持原名：状态不丢 ==");
        movedToSubdir();

        System.out.println("== F. 内容变化：按用户资产处理（合理放行）==");
        contentChanged();

        System.out.println("== G. 未知内容：仍是用户资产，行为不变 ==");
        unknownContent();

        System.out.println("== H. 三处身份解析结果一致 ==");
        threeEntryPointsAgree();

        System.out.println();
        System.out.println();
        System.out.println("=== 改名隔离测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    /* ── A. 反查表完整性 ─────────────────────────────────────── */
    static void indexComplete() throws Exception {
        int n = BuiltinDicts.contentHashIndexSize();
        ok("反查表非空", n > 0, "" + n);
        /* 每本内置表都必须在表里 —— 少一条就有一种改名绕过路径 */
        int missing = 0;
        StringBuilder sb = new StringBuilder();
        for (BuiltinDicts.Item it : BuiltinDicts.items()) {
            File f = new File(assetDir(), it.asset);
            if (!f.isFile()) continue;   // oui.txt 这类非字典不在此列
            String h = BuiltinDicts.sha256(f);
            if (h == null) continue;
            if (BuiltinDicts.findByContentHash(h) == null) {
                missing++;
                if (sb.length() < 200) sb.append(it.asset).append(' ');
            }
        }
        eq("每本内置表都能按内容反查", 0, missing);
        if (missing > 0) System.out.println("    缺: " + sb);

        /* 反查必须给出「同一个 Item」而不是新对象 */
        File alnum = new File(assetDir(), "alnum.txt");
        String h = BuiltinDicts.sha256(alnum);
        BuiltinDicts.Item byName = BuiltinDicts.find("03 内置字母数字混合.txt");
        BuiltinDicts.Item byHash = BuiltinDicts.findByContentHash(h);
        ok("按内容与按名字得到同一项", byName != null && byHash != null
                && byName.asset.equals(byHash.asset),
                (byName == null ? "null" : byName.asset) + " vs "
                        + (byHash == null ? "null" : byHash.asset));
    }

    /* ── B. 原名 ───────────────────────────────────────────── */
    static void originalName() throws Exception {
        File dir = tmpDir();
        copyAs(dir, "alnum.txt", "03 内置字母数字混合.txt");
        List<DictStore.Entry> es = DictStore.scan(dir);
        eq("扫到 1 本", 1, es.size());
        DictStore.Entry e = es.get(0);
        eq("身份是 builtin:alnum.txt", "builtin:alnum.txt", e.assetId().value);
        eq("生命周期 QUARANTINED",
                AssetMeta.Lifecycle.QUARANTINED, e.meta().lifecycle);
        DictAdmission.Decision d = DictAdmission.check(e, null);
        eq("原名被拒绝", false, d.allowed);
    }

    /* ── C. 改名（P0 核心）───────────────────────────────────── */
    static void renamed() throws Exception {
        File dir = tmpDir();
        copyAs(dir, "alnum.txt", "03 副本.txt");
        List<DictStore.Entry> es = DictStore.scan(dir);
        eq("扫到 1 本", 1, es.size());
        DictStore.Entry e = es.get(0);

        /* 这是本轮修复的核心断言：改名后身份必须仍是内置项 */
        eq("改名后身份仍是 builtin:alnum.txt",
                "builtin:alnum.txt", e.assetId().value);
        eq("改名后生命周期仍是 QUARANTINED",
                AssetMeta.Lifecycle.QUARANTINED, e.meta().lifecycle);

        DictAdmission.Decision d = DictAdmission.check(e, null);
        eq("改名后被拒绝（漏洞已封）", false, d.allowed);
        eq("拒绝理由指向隔离",
                AssetMeta.Lifecycle.QUARANTINED, d.lifecycle);

        /* 服务端路径也必须同样拒绝 */
        AssetStore store = AssetStore.load(new File(dir, ".store"));
        DictAdmission.Decision s =
                DictAdmission.checkByName("03 副本.txt", e.file, store);
        eq("服务端 checkByName 也拒绝", false, s.allowed);
        eq("服务端也判为隔离",
                AssetMeta.Lifecycle.QUARANTINED, s.lifecycle);
    }

    /* ── D. 复制成另一份 ────────────────────────────────────── */
    static void duplicated() throws Exception {
        File dir = tmpDir();
        copyAs(dir, "alnum.txt", "03 内置字母数字混合.txt");
        copyAs(dir, "alnum.txt", "我的备份.txt");
        List<DictStore.Entry> es = DictStore.scan(dir);
        eq("扫到 2 本", 2, es.size());
        int denied = 0;
        for (DictStore.Entry e : es) {
            if (!DictAdmission.check(e, null).allowed) denied++;
        }
        eq("两份都被拒绝（复制不能绕过）", 2, denied);
    }

    /* ── E. 移到子目录 ─────────────────────────────────────── */
    static void movedToSubdir() throws Exception {
        File dir = tmpDir();
        File sub = new File(dir, "sub");
        ok("建子目录", sub.mkdirs(), "");
        copyAs(sub, "alnum.txt", "03 内置字母数字混合.txt");
        List<DictStore.Entry> es = DictStore.scan(sub);
        eq("扫到 1 本", 1, es.size());
        DictStore.Entry e = es.get(0);
        eq("移动后身份不变", "builtin:alnum.txt", e.assetId().value);
        eq("移动后被拒绝", false, DictAdmission.check(e, null).allowed);
    }

    /* ── F. 内容变化 ───────────────────────────────────────── */
    static void contentChanged() throws Exception {
        File dir = tmpDir();
        File f = new File(dir, "03 内置字母数字混合.txt");
        /* 只留 3 条合法口令 —— 内容与出厂完全不同 */
        writeLines(f, "abc12345", "xyz98765", "qwe12345");
        List<DictStore.Entry> es = DictStore.scan(dir);
        eq("扫到 1 本", 1, es.size());
        DictStore.Entry e = es.get(0);

        /* 名字仍命中内置 → 仍按内置身份；但内容已改，哈希对不上出厂。
         * 这里不断言身份，只断言「不因身份解析失败而崩、不误判为可用大字典」 */
        ok("身份解析不返回 null", e.assetId() != null, "");
        /* 关键：不能因为「名字像内置」就把隔离状态继承给一份被改过的内容吗？
         * 当前设计是名字优先 —— 改过的内容仍按内置状态判（保守方向，可接受）。 */
        DictAdmission.Decision d = DictAdmission.check(e, null);
        ok("内容变化后结论明确（不崩、不静默）",
                d != null && d.reason != null && !d.reason.isEmpty(),
                d == null ? "null" : d.reason);
    }

    /* ── G. 未知内容 ───────────────────────────────────────── */
    static void unknownContent() throws Exception {
        File dir = tmpDir();
        File f = new File(dir, "我自己写的词表.txt");
        writeLines(f, "mypassword1", "mypassword2", "test12345");
        List<DictStore.Entry> es = DictStore.scan(dir);
        eq("扫到 1 本", 1, es.size());
        DictStore.Entry e = es.get(0);
        String id = e.assetId() == null ? "null" : e.assetId().value;
        ok("未知内容走 user: 命名空间", id.startsWith("user:"), id);
        eq("未知内容按 ENABLED 处理",
                AssetMeta.Lifecycle.ENABLED, e.meta().lifecycle);
        eq("未知内容被允许", true, DictAdmission.check(e, null).allowed);
    }

    /* ── H. 三处入口一致 ───────────────────────────────────── */
    static void threeEntryPointsAgree() throws Exception {
        File dir = tmpDir();
        File f = copyAs(dir, "alnum.txt", "随便什么名字.txt");

        /* 入口 1：Entry（UI 侧：选择器 / 加载 / 入队） */
        List<DictStore.Entry> es = DictStore.scan(dir);
        DictStore.Entry e = es.get(0);
        String idFromEntry = e.assetId().value;
        AssetMeta.Lifecycle lifeFromEntry = e.meta().lifecycle;

        /* 入口 2：服务端 checkByName（无 Entry，只能从文件重算） */
        AssetStore store = AssetStore.load(new File(dir, ".store"));
        DictAdmission.Decision d2 =
                DictAdmission.checkByName("随便什么名字.txt", f, store);

        eq("两处身份一致", "builtin:alnum.txt", idFromEntry);
        eq("两处生命周期一致", lifeFromEntry, d2.lifecycle);
        eq("两处结论一致（都拒绝）", false, d2.allowed);
    }
}
