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
 * 「唯一闸门」的结构性门禁（2026-12-05 全系统审计，独立复核后新增）。
 *
 * <h3>为什么需要这个测试</h3>
 * 独立复核发现：1.9.82 声称「PassphraseGate 是唯一闸门」，
 * 但当时只收口了五处（BuiltinMerge / DictStore.merge / DictStore.load /
 * DictCount.isValid / DictSources.download），**还有 5 处各写各的**：
 *
 * <table>
 *   <tr><th>位置</th><th>旧规则</th><th>后果</th></tr>
 *   <tr><td>{@code PlanFilterStats:96}</td><td>只判长度</td>
 *       <td>出厂 top2025 在这里算 146，load 只得 145</td></tr>
 *   <tr><td>{@code DictRule.isPassphraseLength}</td><td>只判长度</td>
 *       <td>规则写「前缀:密码」→ 中文候选直通到 CrackEngine</td></tr>
 *   <tr><td>{@code CnHot}</td><td>{@code ch < 33 || ch > 126}</td>
 *       <td>比闸门更严，连含空格的合法口令都拒</td></tr>
 *   <tr><td>{@code DictGenerator.add}</td><td>只判长度</td>
 *       <td>importLines 灌入中文时不拦</td></tr>
 *   <tr><td>{@code SeedDeriver.isPassphraseLength}</td><td>只判长度</td>
 *       <td>VALUE 层不经 add()，中文姓名直通</td></tr>
 * </table>
 *
 * <p>本测试锁住这五处，防止再漂移。
 *
 * <p><b>不覆盖</b>：{@code CrackEngine.isValidLength} —— 它在判定链里，
 * 属冻结区，本轮不动。它的存在是「最后一道防御」，不是「唯一闸门」。
 */
public class PassphraseGateCoverageTest {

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
        File d = Files.createTempDirectory("wpf-gatecov").toFile();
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
        System.out.println("== A. CnHot 不再比闸门更严 ==");
        cnHotAligned();

        System.out.println("== B. DictRule 展开不再放行非 ASCII ==");
        dictRuleAligned();

        System.out.println("== C. DictGenerator 拦非 ASCII（importLines 路径）==");
        generatorAligned();

        System.out.println("== D. SeedDeriver 源头拦非 ASCII ==");
        seedDeriverAligned();

        System.out.println("== E. PlanFilterStats 与 load 口径一致 ==");
        planFilterAligned();

        System.out.println();
        System.out.println();
        System.out.println("=== 闸门覆盖面测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    /* ── A. CnHot ─────────────────────────────────────────────── */
    static void cnHotAligned() throws Exception {
        /* CnHot.load(Context) 需要 Android Context，桌面测不了。
         * 改为直接验证它的过滤规则已改为 PassphraseGate ——
         * 通过反射读源码不可行，改用行为等价检查：
         * 若 CnHot 仍用 ch<33，含空格的串会被拒；现在应当接受。
         *
         * 由于无法在桌面调 load()，这里只做**静态断言**：
         * 用正则扫源码，确认 CnHot.java 里不再有 ch < 33 这类手写规则，
         * 且引用了 PassphraseGate。 */
        String src = new String(java.nio.file.Files.readAllBytes(
                new File(io.github.wlmosv_png.wpaforge.TestPaths.javaPkgDir(),
                        "audit/CnHot.java").toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        ok("CnHot 已引用 PassphraseGate", src.contains("PassphraseGate.accept"), "");
        /* 断言要查**代码**而不是注释 —— 说明注释里会引用旧实现。
         * 旧代码的确切形态是 `if (ch < 33 || ch > 126) break that;`。 */
        ok("CnHot 不再手写可见性判断",
                !src.contains("if (ch < 33 || ch > 126) break that;"), "");
        ok("CnHot 不再手写长度判断",
                !src.contains("if (s.length() < 8 || s.length() > 63) break that;"), "");
    }

    /* ── B. DictRule ──────────────────────────────────────────── */
    static void dictRuleAligned() throws Exception {
        // 规则：前缀=中文，起始 0000 末尾 0002 → 展开 3 条全非 ASCII
        DictRule r = DictRule.parse("前缀:密码\n后缀:\n起始:0000\n末尾:0002\n");
        ok("规则 isValid", r.isValid(), "");
        List<Candidate> ex = r.expand(100);
        eq("中文前缀展开 0 条（旧实现会出 3 条）", 0, ex.size());
        for (Candidate c : ex) {
            ok("展开结果必过闸门: " + c.password,
                    PassphraseGate.accept(c.password), "");
        }

        // 正常规则不受影响
        DictRule r2 = DictRule.parse("前缀:1380512\n后缀:\n起始:0000\n末尾:0002\n");
        List<Candidate> ex2 = r2.expand(100);
        eq("数字前缀仍正常展开 3 条", 3, ex2.size());
        ok("首条 = 13805120000", ex2.get(0).password.equals("13805120000"),
                ex2.get(0).password);
    }

    /* ── C. DictGenerator ─────────────────────────────────────── */
    static void generatorAligned() throws Exception {
        // importLines 灌入混合内容
        List<String> lines = new ArrayList<>();
        lines.add("12345678");
        lines.add("中文密码123");
        lines.add("ｗｉｆｉ1234");     // 全角
        lines.add("📶home123");
        lines.add("admin123");
        DictGenerator g = new DictGenerator(1000).importLines(lines);
        List<Candidate> out = g.build();
        eq("只留下 2 条合法", 2, out.size());
        for (Candidate c : out) {
            ok("生成器产物必过闸门: " + c.password,
                    PassphraseGate.accept(c.password), "");
        }
        ok("含 12345678", out.stream().anyMatch(c -> c.password.equals("12345678")), "");
        ok("含 admin123", out.stream().anyMatch(c -> c.password.equals("admin123")), "");

        // 原配方产出不变
        List<Candidate> quick = DictGenerator.quick(200000).build();
        eq("quick(200000) 仍是 336 条", 336, quick.size());
        for (Candidate c : quick) {
            ok("原配方全部合法", PassphraseGate.accept(c.password), c.password);
        }
    }

    /* ── D. SeedDeriver ───────────────────────────────────────── */
    static void seedDeriverAligned() {
        // 中文姓名不应进入 VALUE 层
        SeedModel m = new SeedModel();
        SeedModel.addName(m, "张三");
        List<SeedDeriver.Item> items = SeedDeriver.profile(m);
        for (SeedDeriver.Item it : items) {
            ok("派生项必过闸门: " + it.value,
                    PassphraseGate.accept(it.value), it.tier.name());
        }
        // 正常中文拼音仍工作
        SeedModel m2 = new SeedModel();
        SeedModel.addName(m2, "zhangwei");
        List<SeedDeriver.Item> items2 = SeedDeriver.profile(m2);
        ok("拼音姓名仍能派生", !items2.isEmpty(), "" + items2.size());
        ok("含 zhangwei", items2.stream().anyMatch(i -> i.value.equals("zhangwei")), "");
    }

    /* ── E. PlanFilterStats ───────────────────────────────────── */
    static void planFilterAligned() throws Exception {
        File dir = tmpDir();
        // 复刻出厂 top2025 的形态：145 条合法 + 1 条 contraseña
        File f = write(dir, "top2025.txt",
                "12345678", "password", "qwerty123", "contraseña", "admin123");
        int loadCount = DictStore.load(f, 0).size();
        eq("load 得 4 条（拒 contraseña）", 4, loadCount);

        // PlanFilterStats 应当给出同样条数
        List<File> files = new ArrayList<>();
        files.add(f);
        PlanFilterStats r = PlanFilterStats.compute(files, null, null, null, 10000);
        eq("PlanFilterStats 与 load 一致", loadCount, r.totalCandidates);
    }
}
