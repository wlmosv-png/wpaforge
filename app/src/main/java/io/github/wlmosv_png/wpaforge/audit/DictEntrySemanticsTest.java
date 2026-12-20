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

        // ── 6. 启用入口：建过计划的人必须能把它用起来（1.9.113）─────────
        System.out.println("-- 6. 「启用」这件事必须有路可走 --");
        ok("存在唯一启用入口 activatePlan",
                ma.contains("private void activatePlan(final io.github.wlmosv_png.wpaforge"
                        + ".audit.DictPlan plan)"),
                "启用逻辑散在各处 → 迟早有一处漏");
        ok("picker 的「用这个计划」走 activatePlan",
                ma.contains("d.setPositive(L.s(\"用这个计划\", \"Use this plan\"), "
                        + "dd -> activatePlan(plan));"),
                "还在原地内联复制一份");
        ok("管理页也有「启用这份计划」",
                ma.contains("启用这份计划"),
                "1.9.112 的致命死锁：建过计划就再也进不了只有启用按钮的 picker");
        ok("管理页不再把「没启用」说成「本目标暂无有效计划」",
                ma.contains("下面这份计划还没启用"),
                "下面明明列着几本字典，副标题却说没有计划");
        ok("「改回单字典」只在计划模式时出现",
                ma.contains("if (planModeActive()) {\n"
                        + "            d.addItem(L.s(\"改回单字典模式\""),
                "没启用时点它没有任何反应");

        // ── 7. 未启用的计划不许说成「在跑」──────────────────────────────
        System.out.println("-- 7. 状态文案不许夸张 --");
        ok("未启用态单独成句",
                ma.contains("还没启用 · 点进去就能启用或调顺序")
                        || ma.contains("还没启用"),
                "IDLE 计划被写成「在跑」（真机复现）");
        ok("已启用但没开始也说清楚",
                ma.contains("已启用 · 第 %d/%d 本 · 还没开始%s"),
                "「在跑」与 plan.state 无关就是假话");
        ok("IDLE 不重复写「未开始」",
                ma.contains(".DictPlan.State.IDLE\n                                    ? \"\""),
                "真机出现过「…还没开始 · 未开始」");
        ok("暂停态单独一种说法",
                ma.contains("已暂停：第 %d/%d 本"),
                "暂停时还写「在跑」");

        // ── 8. 执行方式跟着目标走，并且记得住 ──────────────────────────
        System.out.println("-- 8. 启用状态：按目标持久化 --");
        String prefs = code("io/github/wlmosv_png/wpaforge/Prefs.java");
        ok("Prefs 有按目标的 planModeOn",
                prefs.contains("public static boolean planModeOn(Context ctx, String targetKey)")
                        && prefs.contains("K_PLAN_MODE_ON + targetKey"),
                "一个全局布尔会让所有目标共用同一个选择");
        ok("usePlanMode 只在 setPlanModeFlag 里被写",
                ma.contains("private void setPlanModeFlag(boolean on)")
                        && ma.contains("this.usePlanMode = on;"),
                "散落的裸赋值会让持久层与内存层不一致");
        ok("换目标时以持久记录为判据（不拿上一个目标的标志）",
                !ma.contains("private void revalidatePlanForCurrentTarget() {\n"
                        + "        if (!usePlanMode) return;"),
                "旧实现直接 return → B 目标启用过的记录永远读不回来");
        ok("进程重建后会把启用标志读回",
                ma.contains("restorePlanModeFlag();"),
                "重启应用又要重新点一次启用");
        ok("读回放在**目标恢复之后**",
                ma.indexOf("restorePlanModeFlag();") > ma.indexOf("private void restoreSelectionFromAuthority()"),
                "在最开头读 → currentTargetKey() 还是旧值，读不到自己写的那条");
        ok("内部重新判定只清内存，不覆盖用户的选择",
                ma.contains("private void clearPlanModeMemory()")
                        && ma.contains("if (usePlanMode) clearPlanModeMemory();"),
                "换目标/刷新队列时把「他启用过」的持久记录也清了");

        // ── 9. 执行方式只有一个，勾也只能有一个（1.9.113）──────────────
        System.out.println("-- 9. 单选语义：不许两行同时勾 --");
        ok("单字典四行在计划模式下不勾",
                ma.contains("final boolean planOn = planModeActive();")
                        && ma.contains("!planOn && SRC_PROFILE.equals(currentDictSource)"),
                "真机截图：计划与「按目标派生」同时高亮，读起来像两本一起跑");
        ok("顶部状态行在计划模式下说计划",
                ma.contains("当前: 多字典计划 · 第 %d/%d 本「%s」"),
                "顶部说「定向派生 · 82 条」，实际按计划跑另一本");

        System.out.println();
        System.out.println("=== DictEntrySemanticsTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
