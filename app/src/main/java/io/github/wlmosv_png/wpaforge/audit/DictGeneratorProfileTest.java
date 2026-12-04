package io.github.wlmosv_png.wpaforge.audit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 生成器双档配方的结构性门禁（2026-12-05，产品反馈驱动）。
 *
 * <h3>为什么需要这个测试</h3>
 *
 * <p>真机反馈「内置生成器造出来的密码根本用不上」。实测 336 条的构成：
 * {@code routerWords()} 占 322 条（95.8%），其中 124 组**仅大小写不同**
 * （{@code root2018} 与 {@code Root2018} 各占一条），37% 以 2018–2026
 * 九年铺满的年份结尾，22% 以连号结尾。按实测 5.8 秒/条，336 条要跑 32 分钟。
 *
 * <p>于是新增 {@link DictGenerator#lean(int)} 作为默认档（127 条，约 12 分钟），
 * {@link DictGenerator#quick(int)} 原样冻结 —— 它是存量任务续跑重建的唯一依据，
 * 改它的产出等于让所有任务的 offset 错位。
 *
 * <h3>本测试锁什么</h3>
 *
 * <ol>
 *   <li>{@code quick()} 产出**必须仍是 336 条**。这是回归防线：
 *       任何人改动它，存量任务续跑就会错位，测试立刻红。</li>
 *   <li>{@code lean()} 必须显著更小，但**不能把 classic 经典弱口令砍掉**。</li>
 *   <li>{@code lean()} 内部不得出现仅大小写不同的重复对（那是它存在的主要理由）。</li>
 *   <li>两档都必须 100% 过 {@link PassphraseGate}。</li>
 *   <li>{@code lean()} 必须是 {@code quick()} 的真子集 —— 精简只能删，不能引入
 *       新候选，否则「精简档」就成了另一套配方，用户切档会看到意外内容。</li>
 * </ol>
 */
public class DictGeneratorProfileTest {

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

    /** 取出候选口令集合 */
    static Set<String> passwords(List<Candidate> list) {
        Set<String> s = new HashSet<>();
        for (Candidate c : list) s.add(c.password);
        return s;
    }

    public static void main(String[] a) {
        System.out.println("== A. quick() 冻结：产出必须仍是 336 条 ==");
        quickFrozen();

        System.out.println("== B. lean() 显著更小，但经典弱口令一条不砍 ==");
        leanSmallerButKeepsClassic();

        System.out.println("== C. lean() 无「仅大小写不同」的重复对 ==");
        leanNoCaseDuplicate();

        System.out.println("== D. 两档全部过 PassphraseGate ==");
        bothPassGate();

        System.out.println("== E. lean() 是 quick() 的真子集 ==");
        leanIsSubset();

        System.out.println();
        System.out.println();
        System.out.println("=== 生成器档位测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) {
            System.out.println("失败项:");
            for (String f : failures) System.out.println("  · " + f);
            System.exit(1);
        }
    }

    /* ── A. quick 冻结 ──────────────────────────────────────────── */
    static void quickFrozen() {
        List<Candidate> q = DictGenerator.quick(200000).build();
        /* 这个数字是「存量任务 offset 的锚」。它变了，所有暂停/崩溃后
         * 续跑的任务都会重跑或漏跑。要改它必须同时做任务迁移，
         * 不能靠改这一行数字让测试变绿。 */
        eq("quick() 条数锁死 336", 336, q.size());
    }

    /* ── B. lean 更小但保留经典 ─────────────────────────────────── */
    static void leanSmallerButKeepsClassic() {
        List<Candidate> l = DictGenerator.lean(200000).build();
        Set<String> lp = passwords(l);

        ok("lean() 明显小于 quick()", l.size() < 336 * 0.6,
                "lean=" + l.size() + " quick=336");
        ok("lean() 非空", !l.isEmpty(), "" + l.size());

        /* classic() 的 18 条是密度最高的一批，精简档必须全留。
         * 少一条就意味着「精简」变成了「阉割」。 */
        String[] classic = {
                "12345678", "123456789", "1234567890", "88888888", "66668888",
                "888888888", "11111111", "00000000", "password", "Password",
                "password123", "admin123", "admin888", "qwertyuiop", "1qaz2wsx",
                "a1234567", "abc12345", "iloveyou"
        };
        int missing = 0;
        StringBuilder miss = new StringBuilder();
        for (String c : classic) {
            if (!lp.contains(c)) {
                missing++;
                miss.append(c).append(' ');
            }
        }
        eq("classic 18 条全在 lean 里", 0, missing);
        if (missing > 0) System.out.println("    缺: " + miss);

        /* 数字结构族也不能砍 —— digitHighFreq / numericPatterns 是
         * 密度最高的部分，本轮只砍「词根 × 后缀 × 大小写」的机械膨胀。 */
        ok("数字结构族仍在（147258369 键盘列）", lp.contains("147258369"), "");
        ok("数字结构族仍在（12341234 镜像重复）", lp.contains("12341234"), "");
        ok("数字结构族仍在（11111111 单数字重复）", lp.contains("11111111"), "");
    }

    /* ── C. lean 无大小写重复对 ─────────────────────────────────── */
    static void leanNoCaseDuplicate() {
        List<Candidate> l = DictGenerator.lean(200000).build();
        /* classic() 里 password / Password 是一对**刻意保留**的经典弱口令
         * （真实设备两种都常见），不算机械膨胀，必须排除在外。
         * 这里检查的是 routerWordsLean() 产出的「词根+后缀」段 ——
         * 也就是本轮真正砍掉的那批机械双写。 */
        Set<String> classicExact = new HashSet<>();
        classicExact.add("password");
        classicExact.add("Password");
        classicExact.add("password123");
        classicExact.add("admin123");
        classicExact.add("admin888");

        Set<String> lower = new HashSet<>();
        int dup = 0;
        StringBuilder sb = new StringBuilder();
        for (Candidate c : l) {
            String p = c.password;
            if (classicExact.contains(p)) continue;
            /* 只看「词根开头」的那批：7 个词根之一打头 */
            boolean fromRoot = false;
            for (String w : new String[]{"admin", "password", "root", "guest", "test", "wifi", "wlan"}) {
                if (p.toLowerCase(java.util.Locale.ROOT).startsWith(w)) {
                    fromRoot = true;
                    break;
                }
            }
            if (!fromRoot) continue;
            if (!lower.add(p.toLowerCase(java.util.Locale.ROOT))) {
                dup++;
                if (sb.length() < 120) sb.append(p).append(' ');
            }
        }
        eq("词根段无「仅大小写不同」的重复", 0, dup);
        if (dup > 0) System.out.println("    重复例: " + sb);
    }

    /* ── D. 两档全过闸门 ───────────────────────────────────────── */
    static void bothPassGate() {
        int badQuick = 0, badLean = 0;
        for (Candidate c : DictGenerator.quick(200000).build()) {
            if (!PassphraseGate.accept(c.password)) badQuick++;
        }
        for (Candidate c : DictGenerator.lean(200000).build()) {
            if (!PassphraseGate.accept(c.password)) badLean++;
        }
        eq("quick() 全部过闸门", 0, badQuick);
        eq("lean() 全部过闸门", 0, badLean);
    }

    /* ── E. lean ⊂ quick ───────────────────────────────────────── */
    static void leanIsSubset() {
        Set<String> qp = passwords(DictGenerator.quick(200000).build());
        Set<String> lp = passwords(DictGenerator.lean(200000).build());
        int extra = 0;
        StringBuilder sb = new StringBuilder();
        for (String p : lp) {
            if (!qp.contains(p)) {
                extra++;
                if (sb.length() < 150) sb.append(p).append(' ');
            }
        }
        eq("lean() 没有 quick() 之外的候选", 0, extra);
        if (extra > 0) System.out.println("    多出: " + sb);
    }
}
