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
 * DictSnapshot 空名 / 未落盘误判的回归门禁（2026-12-05）。
 *
 * <h3>真机现象</h3>
 *
 * 审计页显示：
 * <pre>
 *   上次使用的字典「」（336 条，指纹 F089A4C5170C）只存在于内存里，应用重开后已失效
 * </pre>
 * 而 {@code /sdcard/Download/WPAForge-dict/内置生成器.txt} 好好躺在盘上。
 *
 * <h3>根因</h3>
 *
 * {@code onDisk()} 要求 {@code filePath} 与 {@code fileSha256} 都非空。
 * 快照是在 {@code setDictionary(name, source, path, list)} 那一刻建的 ——
 * 那次若传了空 path（生成器先算候选、稍后才落盘），这条快照就**永久**
 * 是「未落盘」，此后哪怕文件确实写到盘上，界面仍说它死了。
 *
 * <h3>修法</h3>
 *
 * 1. {@link DictSnapshot#selfPathUsable()} —— 只回答「快照自身记的路径可信吗」，
 *    不再单方面宣布失效；
 * 2. {@link DictSnapshot#findOnDiskByContent(File...)} —— 按**内容指纹**在盘上找回，
 *    内容即身份，与文件名无关；
 * 3. {@link DictSnapshot#findOnDiskByName(File...)} —— 只作提示，不作身份依据；
 * 4. 调用方（MainActivity.restoreDictIfPossible）三级判定：自带路径 → 内容找回 →
 *    真的找不到才说失效，且文案说明「找不到同内容文件」。
 *
 * <h3>本测试锁什么</h3>
 *
 * <ul>
 *   <li>空名不影响身份判断（名字不是身份）；</li>
 *   <li>path 为空但盘上有同内容文件 → 能按内容找回；</li>
 *   <li>名字对但内容不同 → **不能**拿它当身份（内容说了算）；</li>
 *   <li>真的找不到 → 才判失效；</li>
 *   <li>空名往返编解码不丢（历史兼容）；</li>
 *   <li>空名不会导致覆盖当前有效字典。</li>
 * </ul>
 */
public class DictSnapshotEmptyNameTest {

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
        File d = Files.createTempDirectory("wpf-snap").toFile();
        d.deleteOnExit();
        return d;
    }

    static List<Candidate> dict(String... pws) {
        List<Candidate> l = new ArrayList<>();
        for (String p : pws) l.add(new Candidate(p, Candidate.Origin.DIGITS));
        return l;
    }

    static void writeLines(File f, String... lines) throws Exception {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            for (String l : lines) { w.write(l); w.write("\n"); }
        }
    }

    public static void main(String[] a) throws Exception {
        System.out.println("== A. 空名不影响身份（名字不是身份）==");
        emptyNameNotIdentity();

        System.out.println("== B. path 为空但盘上有同内容文件 → 按内容找回 ==");
        findOnDiskByContent();

        System.out.println("== C. 名字对但内容不同 → 不能当身份 ==");
        nameMatchButContentDiffers();

        System.out.println("== D. 真的找不到 → 才判失效 ==");
        trulyMissing();

        System.out.println("== E. 空名往返编解码不丢（历史兼容）==");
        emptyNameRoundTrip();

        System.out.println("== F. selfPathUsable 语义 ==");
        selfPathSemantics();

        System.out.println("== G. 空名不导致覆盖当前有效字典 ==");
        noOverwriteOnEmpty();

        System.out.println();
        System.out.println();
        System.out.println("=== 快照空名测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    /* ── A ─────────────────────────────────────────────────── */
    static void emptyNameNotIdentity() throws Exception {
        File dir = tmpDir();
        File f = new File(dir, "内置生成器.txt");
        writeLines(f, "12345678", "password", "admin123");
        List<Candidate> l = dict("12345678", "password", "admin123");

        /* 空名 + 空 path —— 正是真机撞到的形态 */
        DictSnapshot s = DictSnapshot.of("", DictSnapshot.SRC_GENERIC, "", l);
        eq("快照有内容", true, s.present());
        eq("名字为空", "", s.name);
        eq("条数正确", 3L, s.count);
        ok("内容指纹非空", !s.contentSha256.isEmpty(), "");
        /* 关键：名字空不影响它是不是一个有效快照 */
        ok("空名快照仍自洽", s.consistent(), "");
        /* 空名 + 空 path → 自带路径不可用（但这不是「已死」的结论） */
        eq("selfPathUsable=false", false, s.selfPathUsable());
    }

    /* ── B ─────────────────────────────────────────────────── */
    static void findOnDiskByContent() throws Exception {
        File dir = tmpDir();
        File f = new File(dir, "内置生成器.txt");
        writeLines(f, "12345678", "password", "admin123");
        List<Candidate> l = dict("12345678", "password", "admin123");

        /* 建快照时没给 path —— 模拟「先算候选、后落盘」 */
        DictSnapshot s = DictSnapshot.of("", DictSnapshot.SRC_GENERIC, "", l);
        eq("快照自认未落盘", false, s.selfPathUsable());

        /* 但盘上确实有同内容文件 */
        File found = s.findOnDiskByContent(dir);
        ok("按内容能找到", found != null, found == null ? "null" : found.getName());
        eq("找到的就是那份", f.getName(), found == null ? "" : found.getName());
    }

    /* ── C ─────────────────────────────────────────────────── */
    static void nameMatchButContentDiffers() throws Exception {
        File dir = tmpDir();
        File f = new File(dir, "内置生成器.txt");
        /* 盘上这份内容与快照不同（模拟文件被覆盖 / 换了一份） */
        writeLines(f, "different1", "different2", "different3");
        List<Candidate> l = dict("12345678", "password", "admin123");
        DictSnapshot s = DictSnapshot.of("内置生成器", DictSnapshot.SRC_GENERIC, "", l);

        /* 名字能匹配到文件 */
        File byName = s.findOnDiskByName(dir);
        ok("按名字能找到（只作提示）", byName != null, "");

        /* 但内容指纹对不上 —— 不能当身份 */
        File byContent = s.findOnDiskByContent(dir);
        eq("按内容找不到（内容不同）", null, byContent);
    }

    /* ── D ─────────────────────────────────────────────────── */
    static void trulyMissing() throws Exception {
        File dir = tmpDir();
        writeLines(new File(dir, "别的.txt"), "zzz11111", "zzz22222", "zzz33333");
        List<Candidate> l = dict("12345678", "password", "admin123");
        DictSnapshot s = DictSnapshot.of("", DictSnapshot.SRC_GENERIC, "", l);

        eq("内容找不到", null, s.findOnDiskByContent(dir));
        eq("名字也找不到（空名）", null, s.findOnDiskByName(dir));
        /* 这时才算真的失效 —— 由调用方据此给用户提示 */
        ok("确实没有任何可用线索",
                s.findOnDiskByContent(dir) == null && s.findOnDiskByName(dir) == null, "");
    }

    /* ── E ─────────────────────────────────────────────────── */
    static void emptyNameRoundTrip() throws Exception {
        List<Candidate> l = dict("12345678", "password");
        DictSnapshot s = DictSnapshot.of("", DictSnapshot.SRC_GENERIC, "/x/y.txt", l);
        DictSnapshot back = DictSnapshot.decode(s.encode());
        eq("空名往返保持为空", "", back.name);
        eq("条数往返", s.count, back.count);
        eq("内容指纹往返", s.contentSha256, back.contentSha256);
        eq("来源往返", s.source, back.source);
    }

    /* ── F ─────────────────────────────────────────────────── */
    static void selfPathSemantics() throws Exception {
        File dir = tmpDir();
        File f = new File(dir, "a.txt");
        writeLines(f, "11112222", "33334444");
        List<Candidate> l = dict("11112222", "33334444");

        DictSnapshot good = DictSnapshot.of("a", DictSnapshot.SRC_FILE, f.getAbsolutePath(), l);
        eq("路径有效且哈希对得上 → true", true, good.selfPathUsable());

        /* 路径写了但文件不存在 */
        DictSnapshot missing = DictSnapshot.of("ghost", DictSnapshot.SRC_FILE,
                new File(dir, "nothere.txt").getAbsolutePath(), l);
        eq("路径不存在 → false", false, missing.selfPathUsable());

        /* 文件存在但内容变了 */
        writeLines(f, "99998888", "77776666");
        eq("文件内容变了 → false", false, good.selfPathUsable());
    }

    /* ── G ─────────────────────────────────────────────────── */
    static void noOverwriteOnEmpty() throws Exception {
        /* AuditWorkflow 是字典状态的唯一持有者。
         * 空列表必须被拒绝，且不动已有快照 —— 这条是既有设计，这里锁住不回归。 */
        AuditWorkflow wf = new AuditWorkflow();
        List<Candidate> good = dict("11111111", "22222222");
        boolean set1 = wf.setDictionary("good", DictSnapshot.SRC_FILE, "/x/good.txt", good);
        ok("先设一本有效字典", set1, "");
        DictSnapshot before = wf.dictionary();

        boolean set2 = wf.setDictionary("", "", "", new ArrayList<Candidate>());
        eq("空列表被拒绝", false, set2);
        DictSnapshot after = wf.dictionary();
        eq("快照未被清空", before.count, after.count);
        eq("名字未被改写", before.name, after.name);
    }
}
