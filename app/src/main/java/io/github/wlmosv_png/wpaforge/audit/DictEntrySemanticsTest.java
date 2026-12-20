package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 「字典入口」的用户语义回归（1.9.112）。
 *
 * <h3>它防的是哪三件事</h3>
 * 2026-12-20 真机，用户连报三轮，每一轮都是**同一类病**：
 * <ol>
 *   <li><b>入口被劫持</b>：点「字典」却进了「管理计划顺序」。
 *       第一轮修了判据同源，第二轮才被否掉 —— 用户要的是「点字典 = 选字典」；</li>
 *   <li><b>同一本字典两个名字</b>：顶部「内置生成器」、勾选行「通用弱口令表」，
 *       看着就是两本；</li>
 *   <li><b>界面不跟着跑</b>：下面在跑，字典选择页与破解页的进度都冻在打开那一刻。</li>
 * </ol>
 *
 * <h3>为什么这里只钉源码结构</h3>
 * 仓库没有 instrumentation 环境，桌面 JVM 也实例化不了 {@code android.view.View}。
 * 所以钉的是「这些话必须由同一个人说」——
 * 名字只有一个出处、进度只有一条刷新路径、点击只有一种去向。
 *
 * <p><b>反面教训（写在这里防止下次又钉错）</b>：上一版把「两处都调同一个函数」
 * 当成正确契约，结果同源只能保证「两个错的地方错得一样」。
 * 结构断言要钉**用户能感知的语义**，不是内部实现的自洽。
 */
public class DictEntrySemanticsTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static void ok(String name, boolean cond) { ok(name, cond, ""); }

    /** 剥掉注释：本测试多是「不该出现某种写法」，注释里的反例不能算代码。 */
    private static String stripComments(String src) {
        if (src == null) return "";
        StringBuilder out = new StringBuilder(src.length());
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String code(String rel) {
        try {
            return stripComments(new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaSrcRoot() + rel)), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "";
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 字典入口：名字 / 刷新 / 去向 ===");

        String ma = code("io/github/wlmosv_png/wpaforge/MainActivity.java");
        ok("MainActivity 可读", !ma.isEmpty(), "");

        // ── 1. 一本字典只能有一个名字 ─────────────────────────────────
        System.out.println("-- 1. 字典名唯一（同一本不许两个名字）--");
        ok("sourceLabel 对 SRC_GENERIC 返回 generatorName()",
                ma.contains("if (SRC_GENERIC.equals(code))\n"
                        + "            return io.github.wlmosv_png.wpaforge.audit"
                        + ".DerivedDicts.generatorName();"),
                "界面第二名字 → 顶部与勾选行对不上");
        ok("源码里不再写死「通用弱口令表」",
                !ma.contains("L.s(\"通用弱口令表\""),
                "界面自造的名字，与磁盘文件名 generatorName 不同源");

        // ── 2. 字典选择页跟着跑 ───────────────────────────────────────
        System.out.println("-- 2. 字典选择页的状态行必须实时刷新 --");
        ok("存在 dictSourceHeaderText（唯一取数口径）",
                ma.contains("private String dictSourceHeaderText(int triedCount)"),
                "没有把状态行抽成方法 → 只能一次性拼死");
        ok("状态行用 1 秒心跳重算",
                ma.contains("ui.postDelayed(srcHeaderTick, 1000);"),
                "下面在跑、上面不动");
        ok("心跳在弹窗关闭后自杀",
                ma.contains("if (!d.raw().isShowing()) return;"),
                "弹窗关了还在空转");
        ok("状态行取数与破解页同源（liveQueueTask）",
                ma.contains("private String dictSourceHeaderText(int triedCount) {")
                        && ma.contains("liveQueueTask();"),
                "另算一套 → 会出现两个口径");

        // ── 3. 破解页字典卡跟着跑 ─────────────────────────────────────
        System.out.println("-- 3. 破解页字典卡随每条候选刷新 --");
        ok("onAttempt 里刷新字典行",
                ma.contains("updateConnectDict();\n                updateDictStatus();"),
                "onQueueChanged 只在任务切换时推 → 运行期间冻住");

        // ── 4. 同一事实不在两行里重复 ─────────────────────────────────
        System.out.println("-- 4. 一行只说一件事 --");
        ok("状态行不再复述字典名（去掉第二种说法）",
                !ma.contains("+ sourceLabel(currentDictSource) + \" · \" + n"),
                "同一张卡把名字说两遍，两处的字段还可能漂移");

        // ── 5. 点击去处只有一种 ───────────────────────────────────────
        System.out.println("-- 5. 「字典」这一行只有一个去处 --");
        ok("点击 = showDictSource()，无分支",
                ma.contains("connectDictView.setOnClickListener(v -> showDictSource());"),
                "按模式分流 → 用户换个方式就被劫持");

        System.out.println();
        System.out.println("=== DictEntrySemanticsTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
