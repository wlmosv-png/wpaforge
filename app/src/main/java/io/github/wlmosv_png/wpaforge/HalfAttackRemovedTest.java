package io.github.wlmosv_png.wpaforge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 折半攻击「已从产品移除」的守卫（1.9.106，取代 {@code HalfAttackExhaustedTest}）。
 *
 * <h3>为什么从「穷尽处理」改成「不许回来」</h3>
 * 上一版这条门禁钉的是：拆半跑完阶段 1 后要给出结论与后路、不许静默收工。
 * 那一版的前提是「拆半会跑」，而 1.9.106 的结论是**拆半在本机根本不成立**：
 *
 * <ol>
 *   <li>拆半的判据是「前 4 位正确时 AP 回 M3」。本机系统 supplicant 的 logcat 里
 *       <b>0 条</b> WPS 协议日志；接管模式虽有 -dd 日志，但每轮尝试都会新建会话，
 *       前后两轮日志不能当作同一次配对的连续过程 → 前缀对不对无法可靠判定。</li>
 *   <li>11000 次 × 8~30 秒 = <b>24~92 小时</b>，中途必然触发 AP 限流/锁定。</li>
 *   <li>真机 26 个 AP 里 8 个明确声明不收外部 PIN（0x2008），对它们跑拆半是纯无效负载。</li>
 * </ol>
 *
 * <p>所以「怎么把拆半跑完」这个问题不再有答案 —— 产品里没有拆半。
 * 本测试改为钉住**移除**这件事：MainActivity 里不能有拆半的执行路径、
 * 界面文案，也不能有「11000 次」这种基于拆半的次数承诺。
 * 一旦有人把拆半加回来，这里立刻判红，逼他先解释上面三条怎么变了。
 */
public class HalfAttackRemovedTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "  " + detail); }
    }

    private static void ok(String name, boolean cond) {
        ok(name, cond, "");
    }

    public static void main(String[] a) {
        String main = read(TestPaths.under(
                "app/src/main/java/io/github/wlmosv_png/wpaforge/MainActivity.java"));
        String plan = read(TestPaths.under(
                "app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsPlan.java"));
        ok("MainActivity 可读", main != null);
        ok("WpsPlan 可读", plan != null);
        if (main == null || plan == null) System.exit(1);

        String c = DictListUiTest.stripComments(main);
        String p = DictListUiTest.stripComments(plan);

        System.out.println("== 执行链里没有拆半 ==");
        ok("没有 runHalfAttack", !c.contains("runHalfAttack"));
        ok("没有半接受状态推进（halfPrefixHit）", !c.contains("halfPrefixHit"));
        ok("没有阶段 2 前缀展开", !c.contains("stage2Pin("));
        ok("没有拆半游标推进", !c.contains("halfCursor"));
        ok("没有拆半阶段机", !c.contains("halfPhase"));

        System.out.println("== 界面里没有拆半 ==");
        ok("模式数组不含拆半", !c.contains("拆半攻击（先前 4 位"));
        ok("没有拆半确认框", !c.contains("halfDlg"));
        ok("没有「11000 次」承诺", !c.contains("11000"));
        ok("没有「阶段 1 已穷尽」这类只有拆半才有的状态",
                !c.contains("阶段 1 已穷尽") && !c.contains("阶段 1 已试完"));

        System.out.println("== 决策层不产出拆半步骤 ==");
        ok("WpsPlan 没有 HALF 分支", !p.contains("\"HALF\""));
        ok("WpsPlan 文档写明移除理由", plan != null && plan.contains("拆半"));
        ok("WpsPlan 只输出三类来源",
                p.contains("\"CUSTOM\"") && p.contains("\"VENDOR\"") && p.contains("\"WEAK\""));

        System.out.println("== 引擎侧仍保留（纯数据，不再被 UI 调用）==");
        String eng = read(TestPaths.under(
                "app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsEngine.java"));
        ok("WpsEngine 可读", eng != null);
        ok("halfPhase1Exhausted 仍声明（供历史记录读取）",
                eng != null && eng.contains("public boolean halfPhase1Exhausted;"));
        ok("它不参与任何判定（文档已写明）",
                eng != null && eng.contains("不参与任何判定"));

        System.out.println();
        System.out.println("=== 拆半已移除: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }

    private static String read(String p) {
        try {
            return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return null;
        }
    }
}
