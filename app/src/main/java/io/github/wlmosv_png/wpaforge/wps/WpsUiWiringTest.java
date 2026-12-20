package io.github.wlmosv_png.wpaforge.wps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import io.github.wlmosv_png.wpaforge.TestPaths;

/**
 * WPS 页接线守卫（1.9.106 按新设计重写）。
 *
 * <h3>为什么是「扫源码」而不是跑 UI</h3>
 * {@code MainActivity} 依赖 Android API，离线跑不起来。历史上这块出过多次
 * 「逻辑修好了、页面没接线」和「接线被回退」的事故，所以直接扫源码文本。
 *
 * <h3>本轮的契约变了（1.9.106）</h3>
 * 上一版这里钉的是「断点续跑 / 阶段 2 前缀守卫 / 重置确认 / 拆半游标记账」。
 * 拆半攻击已从产品移除（本机读不到前后两轮可比的协议日志，且 11000 次 × 8~30 秒
 * = 24~92 小时），随之一并移除的还有断点、续跑、重置、阶段分母 ——
 * 这些断言的对象不存在了。
 *
 * <p>现在钉的是**新设计**的接线：
 * <ol>
 *   <li>计划是唯一决策点，且显示与执行同源（{@code wpsCurrentPlan}）；</li>
 *   <li>拆半不能偷偷回来；</li>
 *   <li>接管自动启用、恢复在网络恢复在 finally 最前面；</li>
 *   <li>协议仪表盘真的接线（以前只定义、没人调）；</li>
 *   <li>日志按级别筛选，不再按文案子串猜；</li>
 *   <li>台账与「命中≠已验证」的口径不变。</li>
 * </ol>
 */
public final class WpsUiWiringTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    private static void info(String s) { System.out.println("  ·    " + s); }

    private static String read(String pkgRelative) throws IOException {
        return new String(Files.readAllBytes(
                Paths.get(TestPaths.javaSrcRoot() + pkgRelative)), StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== WPS 页接线守卫（1.9.106）===");
        String ma = read("io/github/wlmosv_png/wpaforge/MainActivity.java");

        // ---------------------------------------------------------- 1 计划唯一决策点
        info("① 计划是唯一决策点，显示与执行同源");
        ok("存在 wpsCurrentPlan 单点", ma.contains("private io.github.wlmosv_png.wpaforge.wps.WpsPlan.Plan wpsCurrentPlan("),
                "两处各自算候选数 → 界面说 68 条、实跑 65 条");
        ok("界面渲染用它", ma.contains("WpsPlan.Plan plan = wpsCurrentPlan(t)"), "渲染未接线");
        ok("执行链也用它", ma.contains("wpsCurrentPlan(wpsTargetMgr.selected())"), "执行未接线");
        ok("启动前有计划闸门（不跑注定无效的尝试）",
                ma.contains("!plan.runnable || plan.totalCount <= 0"), "缺闸门");
        ok("闸门会解释理由而不是静默退出",
                ma.contains("plan.headline(zhUi())"), "没说理由");

        // ---------------------------------------------------------- 2 拆半彻底移除
        info("② 拆半攻击不得回来（UI / 执行 / 文案全无）");
        ok("没有拆半主循环", !ma.contains("runHalfAttack"), "仍有 runHalfAttack");
        ok("没有阶段 2 前缀守卫", !ma.contains("halfPrefix.length() != 4"), "仍有守卫");
        ok("没有阶段分母", !ma.contains("phaseTotal("), "仍有阶段分母");
        ok("没有 WpsBatchPlan 调用", !ma.contains("WpsBatchPlan.account("), "仍有拆半记账");
        ok("没有拆半确认框", !ma.contains("halfDlg.setPositive("), "仍有确认框");
        ok("模式数组不含拆半", !ma.contains("拆半攻击（先前 4 位"), "仍列拆半");
        ok("不再出现「11000」这类次数承诺", !ma.contains("11000 次"), "仍承诺 11000 次");
        ok("WpsPlan 侧也不产生 HALF 步骤（见 WpsPlanTest 全组合扫描）",
                !read("io/github/wlmosv_png/wpaforge/wps/WpsPlan.java").contains("\"HALF\""),
                "Plan 仍输出 HALF");

        // ---------------------------------------------------------- 3 接管
        info("③ 接管：自动启用 + 恢复永远是第一件事");
        ok("开始前自动启用接管",
                ma.contains("wpsTakeoverEnabled = true;"), "未自动启用");
        ok("自动启用前检查可行性", ma.contains("WpsNative.canTakeOver(this)"), "未检查");
        ok("恢复标记写在停网之前（在 WpsNative 里，见 WpsTakeoverWiringTest）",
                ma.contains("WpsNative.stop(this);"), "缺恢复调用");
        ok("恢复按钮是逃生舱", ma.contains("onForceRestoreNetwork()"), "无兜底入口");
        ok("恢复后刷新引擎状态行", ma.contains("renderWpsEngineLine();"), "界面不更新");

        // ---------------------------------------------------------- 4 协议仪表盘接线
        info("④ 协议仪表盘必须真的接线（以前只定义、没人调）");
        {
            int def = ma.indexOf("private void renderWpsProtoCard(");
            int call = ma.lastIndexOf("runOnUiThread(() -> renderWpsProtoCard(");
            ok("renderWpsProtoCard 有调用点", def > 0 && call > def,
                    "定义了却没接线 → 永远停在「等待任务…」");
            ok("新任务会清零仪表盘", ma.contains("renderWpsProtoCard(\"\", 0, 0, false, false, false, -1, -1)"),
                    "上一轮的结论会残留");
            ok("字段级事实（E-Hash1/2）来自 WpsController.Result",
                    ma.contains("final int fH1 = r.hash1"), "没接 hash1");
        }

        // ---------------------------------------------------------- 5 日志
        info("⑤ 日志：按级别筛选，不再按文案子串猜");
        ok("写入仍走 WpsLogManager", ma.contains("wpsLogMgr.log("), "未接线");
        ok("有显式级别的写法", ma.contains("wpsLogAt(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level."),
                "新代码无法给级别");
        ok("界面按级别取条目", ma.contains("wpsLogMgr.entries(wpsLogMin)"), "仍在扫字符串");
        ok("三档筛选胶囊接线",
                ma.contains("setWpsLogLevel(") && ma.contains("WpsLogManager.Level.WARN"),
                "没有分级筛选");
        ok("不再用子串匹配判重要性", !ma.contains("private static boolean isWpsKeyLine("),
                "旧的 isWpsKeyLine 仍在");
        ok("级别上色", ma.contains("ForegroundColorSpan(wpsLogColor(e.level))"), "日志仍是单色");
        ok("日志同时进 logcat（可取证）", ma.contains("\"WPAForgeWPS\""), "无系统日志埋点");

        // ---------------------------------------------------------- 6 台账
        info("⑥ 台账：开任务 / 同步 / 收尾都接线");
        ok("开任务", ma.contains("wpsTaskStart(wpsTargetMgr.selected().bssid"), "未接线");
        ok("同步进度", ma.contains("wpsTaskSync("), "未接线");
        ok("收尾写状态与原因", ma.contains("wpsTaskFinish("), "未接线");
        ok("命中时写证据到台账",
                ma.contains("WpsEngine.evidenceSummary(wpsSession)"), "未接线");
        ok("终止原因区分暂停/异常/命中",
                ma.contains("WpsLedger.ST_PAUSED") && ma.contains("WpsLedger.ST_FAILED"),
                "未区分");
        ok("历史入口", ma.contains("showWpsHistoryDialog"), "无");
        ok("证据入口", ma.contains("showWpsEvidenceDialog"), "无");

        // ---------------------------------------------------------- 7 显示口径
        info("⑦ 显示与执行口径一致（不许把「能力」读成「命中」）");
        ok("显示最近 PIN 与结果", ma.contains("s.lastPin"), "无");
        ok("能力声明与命中分开表述", ma.contains("AP 能力声明"), "无");
        ok("疑似/他网计数可见",
                ma.contains("s.suspectCount") && ma.contains("s.notTargetCount"), "无");
        ok("命中时显示证据摘要", ma.contains("evidenceSummary(s)"), "无");
        ok("进度分母来自计划（不是写死 10000）",
                ma.contains("wpsPlanCount") && !ma.contains("s.halfPhase == 2 ? 1000 : 10000"),
                "仍写死分母");

        // ---------------------------------------------------------- 8 可信边界
        info("⑧ 命中日志的可信边界没被放宽");
        ok("命中日志声明「非独立验证」",
                ma.contains("helper 报命中") && ma.contains("非独立验证"), "无");
        ok("命中日志不再宣称「协议确认」",
                !ma.contains("已命中（协议确认 + 目标归属成立）"), "旧文案仍在");
        ok("命中日志建议用户自行验证", ma.contains("亲自连一次"), "无");
        ok("疑似命中在日志里说明不判命中",
                ma.contains("疑似命中（证据不足，已记录、不判命中）"), "无");

        System.out.println();
        System.out.println("=== WpsUiWiringTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
