package io.github.wlmosv_png.wpaforge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * **历史修复回归核查**（1.9.109 收尾）。
 *
 * <h3>为什么需要这条</h3>
 * 1.9.106 那一轮为了重做 WPS 页，在 MainActivity 里删了 18 个方法、加了 17 个，
 * 单文件改动 2373 行。门禁里的行为测试大多是「合成输入 → 期望输出」，
 * 覆盖不到「某个历史修复的接线还在不在」。
 *
 * <p>这个测试把 1.9.98 ~ 1.9.104 期间**真机踩出来的每个 bug 的修复点**
 * 逐条捞一遍：只验证「修复还在」，不重复验证业务逻辑（那由各自的测试负责）。
 * 任何一条消失，说明那次事故的根因重新具备了复发条件。
 *
 * <h3>判定口径</h3>
 * 每条都写清「当时是什么现象、修复点是什么符号」。只断言符号存在与关键顺序，
 * 不做措辞比对（措辞会随产品文案调整，那不是回归）。
 */
public class HistoryRegressionTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "  " + detail); }
    }

    /**
     * 剥掉注释后的源码。
     *
     * <p><b>凡是要比较「谁在前谁在后」的断言，必须用这个。</b>
     * 本文件第一版就踩了：`svc wifi disable` 在文件头文档注释里先出现过一次，
     * `indexOf` 直接命中注释，于是「恢复标记写在停网之前」被判红 ——
     * 而真实调用顺序（399 → 402）是对的。这是典型的测试假红，
     * 会让人去改本来正确的代码。
     */
    private static String readCode(String rel) {
        return DictListUiTest.stripComments(read(rel));
    }

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaSrcRoot() + rel)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static void main(String[] a) {
        String MA = read("io/github/wlmosv_png/wpaforge/MainActivity.java");
        String CS = read("io/github/wlmosv_png/wpaforge/CrackService.java");
        String DA = read("io/github/wlmosv_png/wpaforge/DictActivity.java");
        String PR = read("io/github/wlmosv_png/wpaforge/Prefs.java");
        ok("MainActivity 可读", !MA.isEmpty(), "");
        ok("CrackService 可读", !CS.isEmpty(), "");
        ok("DictActivity 可读", !DA.isEmpty(), "");
        ok("Prefs 可读", !PR.isEmpty(), "");

        System.out.println("== 1.9.98 多字典计划「点开始就结束」==");
        /* 现象：多字典计划一点开始就立刻结束。
         * 根因：loadPlanForRun 里先把状态置 RUNNING，再调 recoverInPlace()，
         *       而 recoverInPlace 会把 RUNNING 改回 PAUSED → 判定为「没有要跑的」。
         * 修复：把「怎么从盘上的计划恢复」抽成纯函数 runningForResume()。 */
        ok("DictPlan.runningForResume 仍在（纯函数，可单测）",
                !read("io/github/wlmosv_png/wpaforge/audit/DictPlan.java").isEmpty()
                        && read("io/github/wlmosv_png/wpaforge/audit/DictPlan.java")
                                .contains("runningForResume"), "修复点消失");

        System.out.println("== 1.9.99 破解页目标权威链 ==");
        /* 现象：① 恢复链先用 Prefs 记忆填目标，导致活动任务的 BOUND 被挡；
         *       ② 「继续」按队列顺序取 PAUSED，取到别人的进度；③ 点继续后空跑。
         * 修复：ResumeTargetArbiter（RUNNING > PENDING > PAUSED，优先同 targetKey）
         *       + TaskQueue.nextPendingForTarget。 */
        String arb = read("io/github/wlmosv_png/wpaforge/audit/ResumeTargetArbiter.java");
        ok("ResumeTargetArbiter 仍在", !arb.isEmpty() && arb.contains("class ResumeTargetArbiter"),
                "仲裁器消失 → 换目标后可能串进度");
        String tq = read("io/github/wlmosv_png/wpaforge/audit/TaskQueue.java");
        ok("TaskQueue.nextPendingForTarget 仍在", tq.contains("nextPendingForTarget"),
                "按目标取 PENDING 的能力消失 → 点继续可能空跑");
        ok("破解页仍走仲裁器", MA.contains("ResumeTargetArbiter"), "接线消失");

        System.out.println("== 1.9.101 显示一致性（11 处）==");
        /* 这一批是「显示与执行口径不一致」，最典型：
         *   同名 AP 必须靠 BSSID 区分；跳过不能说成未命中；进度卡冷启动不能空。 */
        ok("同名 AP 用 BSSID 区分（bssid 参与行渲染）",
                MA.contains(".bssid"), "同名 AP 又可能被读成同一个");
        ok("进度/结果区分「跳过」与「未命中」",
                MA.contains("SKIPPED") || MA.contains("跳过"), "跳过可能又被说成未命中");

        System.out.println("== 1.9.102 WPS 执行链四处硬修复 ==");
        /* ① 全仓 WPS_CANCEL 0 处 → 连跑必 FAIL-BUSY，必须有 cancel 探测；
         * ② 命令接受判定只看 startsWith("FAIL") → 漏 UNKNOWN COMMAND，白等满窗口；
         * ③ 拆半承诺「十小时」实测 100 小时 → 数字必须动态算（拆半已移除，此条自然消失）；
         * ④ 单次窗口必须来自同一个常量。 */
        String wh = read("io/github/wlmosv_png/wpaforge/wps/WpsHelper.java");
        ok("WPS_CANCEL 支持性探测仍在", wh.contains("CANCEL_SUPPORTED"), "连跑可能又卡 BUSY");
        ok("命令接受判定不只认 FAIL 前缀",
                wh.contains("UNKNOWN") || wh.contains("unknown"), "UNKNOWN COMMAND 可能又被当成已接受");
        ok("单次窗口常量来自 WpsPlan（显示与执行同一个数）",
                MA.contains("WpsPlan.SEC_PER_TRY_SLOW"), "界面估算与执行可能又用两个数");

        System.out.println("== 1.9.103/104 接管模式安全不变量 ==");
        /* 现象：系统 supplicant 被厂商裁剪，必须自带 supplicant 接管 wlan0。
         * 安全闭环：先写恢复标记再停网、stop() 先杀进程再开开关、
         *          攻击线程 finally 第一件事恢复网络。 */
        String nat = read("io/github/wlmosv_png/wpaforge/wps/WpsNative.java");
        /* 注意：这里必须用剥注释后的源码比对先后 —— 文件头文档注释里
         * 也会出现 "svc wifi disable" / "svc wifi enable"，用原文会被注释骗。 */
        String natCode = readCode("io/github/wlmosv_png/wpaforge/wps/WpsNative.java");
        int iMark = natCode.indexOf("setNeedRestore(ctx, true)");
        int iDisable = natCode.indexOf("/system/bin/svc wifi disable");
        ok("恢复标记写在停网之前",
                iMark >= 0 && iDisable > iMark,
                "顺序反了 → 停网后崩掉会留下连不上网的手机 (mark=" + iMark
                        + " disable=" + iDisable + ")");
        int iKill = natCode.indexOf("kill -9");
        int iEnable = natCode.indexOf("/system/bin/svc wifi enable");
        ok("stop() 先杀 supplicant 再开 Wi-Fi",
                iKill >= 0 && iEnable > iKill,
                "顺序反了 → 网卡被占着开不起来 (kill=" + iKill + " enable=" + iEnable + ")");
        ok("攻击线程 finally 里恢复网络",
                MA.contains("WpsNative.stop(this)"), "恢复可能被跳过");
        ok("停/开 Wi-Fi 用 /system/bin/svc 绝对路径",
                nat.contains("/system/bin/svc"), "裸 svc 会被 busybox 劫持而静默无效");

        System.out.println("== 1.9.105/106 WPS 页重做后的关键约束 ==");
        ok("计划是唯一决策点（显示与执行同源）",
                MA.contains("wpsCurrentPlan("), "两处各自算 → 界面说 68 条实跑 65 条");
        ok("拆半没有被偷偷加回来", !MA.contains("runHalfAttack"), "拆半主循环又出现了");
        ok("启动闸门仍在（不跑注定无效的尝试）",
                MA.contains("totalCount <= 0"), "又会对着必然失败的 AP 等十几分钟");
        ok("协议仪表盘有调用点（不是只定义）",
                MA.lastIndexOf("renderWpsProtoCard(") > MA.indexOf("private void renderWpsProtoCard("),
                "又变成「定义了没人调」，停在等待任务");
        ok("日志按级别筛选，不按文案子串猜",
                MA.contains("wpsLogMgr.entries(wpsLogMin)"), "又退回按字符串匹配");

        System.out.println("== 1.9.107 判据修复（真实日志暴露）==");
        String pl = read("io/github/wlmosv_png/wpaforge/wps/WpsProtoLog.java");
        ok("E-Hash 判据与角色无关（registrar/enrollee 都能认）",
                pl.contains("\"proved knowledge of the first half\""), "又只认单侧文案 → hash 永远 0");
        ok("PIN 是否被校验可区分（pinEvaluated）",
                pl.contains("pinEvaluated"), "「未校验」可能又被说成「PIN 判错」");

        System.out.println("== 1.9.108/109 日志留存 + 诚实标注 ==");
        {
            /* 注意：deleteRecursive(rd) 在 start() 里也有一处（开始前清旧目录），
             * 所以不能在全文里比 indexOf —— 必须切到 stop() 的方法体内比。
             * 这是本文件第二个「全文扫描被同名词骗」的坑。 */
            String nc = readCode("io/github/wlmosv_png/wpaforge/wps/WpsNative.java");
            int stopAt = nc.indexOf("static void stop(");
            String stopBody = stopAt >= 0 ? nc.substring(stopAt) : "";
            int iPreserve = stopBody.indexOf("preserveProtocolLog(ctx)");
            int iDelete = stopBody.indexOf("deleteRecursive(rd)");
            ok("删除运行目录前留存协议日志（在 stop() 内）",
                    stopAt >= 0 && iPreserve >= 0 && iDelete > iPreserve,
                    "日志又会被自己删掉，事后无法复核 (stopAt=" + stopAt
                            + " preserve=" + iPreserve + " delete=" + iDelete + ")");
        }
        ok("日志是 root 写的 → 用 root 复制并 chown 回 app",
                nat.contains("chown") && nat.contains("canRead"), "app 又读不到自己留下的日志");

        System.out.println("== 非 WPS 功能：源码层零改动核对 ==");
        ok("CrackService 仍存在字典/任务链", CS.contains("TaskQueue") && CS.contains("Dict"), "");
        ok("DictActivity 仍读同一份字典源",
                DA.contains("DictStore") && DA.contains("DictSources"), "");
        ok("Prefs 仍是偏好单一入口", PR.contains("public static"), "");

        System.out.println();
        System.out.println("=== 历史修复回归: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
