package io.github.wlmosv_png.wpaforge.wps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import io.github.wlmosv_png.wpaforge.TestPaths;

/**
 * WPS 页 UI 与交互接线守卫（源码文本级）。
 *
 * <p>MainActivity 依赖 Android API，离线跑不起来；这里照 {@link WpsUiWiringTest}
 * 的做法扫源码文本，把「UI 与真实业务是否接线」的契约固定下来：
 * 停止按钮真的能停、状态标签真的刷新、弹窗真的走统一组件、帮助入口真的存在。
 */
public final class WpsUiInteractionTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    private static void info(String s) { System.out.println("  ·    " + s); }

    private static final String NL = "\n";

    private static String read(String pkgRelative) throws IOException {
        return new String(Files.readAllBytes(
                Paths.get(TestPaths.javaSrcRoot() + pkgRelative)), StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== WPS 页 UI / 交互 接线守卫 ===");
        String ma = read("io/github/wlmosv_png/wpaforge/MainActivity.java");

        // ---------------------------------------------------------- 1 停止按钮
        info("① 停止按钮必须真的能停（P0）");
        // 2026-11-09（架构升级）：运行状态机被 WpsTaskManager 封装，UI 只经它查询
        ok("运行状态由 WpsTaskManager 统一持有",
                ma.contains("wpsTaskMgr().isRunning()") && ma.contains("WpsTaskManager"), "未接线");
        ok("旧的裸布尔 wpsRunning 已移除", !ma.contains("wpsRunning"), "仍存在裸字段");
        // 2026-11-09：按钮可用性改由 WpsFacade 按钮矩阵决定（不再 UI 自算）
        ok("停止按钮可用性来自按钮矩阵",
                ma.contains("wpsStopBtn.setEnabled(ui.stopEnabled)"), "未接线");
        ok("停止按钮显示来自按钮矩阵", ma.contains("wpsStopBtn.setText(ui.stopLabel)"), "无");
        ok("stopWps 走状态机 requestStop", ma.contains("wpsTaskMgr().requestStop()"), "未接线");
        ok("停止请求写真实取消信号", ma.contains("wpsCancel = true;"), "未设置取消信号");
        ok("worker 退出复位状态机", ma.contains("wpsTaskMgr().workerExited()"), "未复位");

        // ---------------------------------------------------------- 2 扫描/能力状态同步
        info("② 扫描完成 / 选中目标后状态标签必须刷新（不再一律「待检测」）");
        ok("能力标签由真实字段映射", ma.contains("private int wpsCapStateOf("), "无");
        ok("标签区分「能力未知」与「不支持」",
                ma.contains("WPS_TAG_UNKNOWN") && ma.contains("WPS_TAG_NO_PIN")
                        && ma.contains("WPS_TAG_OK") && ma.contains("WPS_TAG_LOCKED"), "未区分");
        ok("能力未知不写成成功", ma.contains("能力未知") && !ma.contains("WPS_TAG_OK = 0"), "");
        ok("顶部目标卡 SSID/BSSID 是成员字段（可刷新）",
                ma.contains("private TextView wpsTargetSsidV;")
                        && ma.contains("private TextView wpsTargetBssidV;"), "仍是局部变量");
        ok("扫描完成回调刷新目标卡", ma.contains("refreshWpsPickedMeta();"), "未接线");

        // ---------------------------------------------------------- 3 扫描优先（不阻断）
        info("③ 扫描优先：无目标不阻断页面、不禁用扫描");
        // 2026-11-09：空态文案移入 WpsFacade（UI 不再自行推断），此处校验接线
        ok("空态文案由 WpsFacade 提供",
                ma.contains("wpsFacadeState()"), "仍是 UI 自行推断");
        ok("扫描按钮始终可点（无禁用语句）",
                !ma.contains("scanBtn.setEnabled(false)"), "扫描按钮被禁用");
        /* **契约反转**（2026-12-05 产品决策）。
         *
         * 旧契约要求「进页自动扫描一次」，注释与实现都在 MainActivity:2049。
         * 新需求明确要求「进入页面不自动扫描，必须用户主动点击」。
         *
         * 所以断言从「必须有自动扫描」反转为「必须**没有**无条件自动扫描，
         * 且必须由用户点击触发」。
         *
         * 判据：剥掉 setOnClickListener 的 lambda 后，不允许再出现 doWpsScan()；
         * 同时必须有 scanBtn 的点击接线。
         */
        ok("扫描按钮接线仍在（用户主动触发）",
                ma.contains("scanBtn.setOnClickListener(v -> doWpsScan())"), "按钮未接线");
        /* 剥掉 setOnClickListener(...) 整段。
         * 正则要匹配到**行末分号**，因为 lambda 体内有括号：
         *   scanBtn.setOnClickListener(v -> doWpsScan());
         * 用 [^)]*? 会在第一个 ')' 就停，剥不干净。 */
        /* 三层剥除，缺一不可（否则误判）：
         *   ① 注释：2048 行的注释里提到 doWpsScan()
         *   ② setOnClickListener(...)：1761 行的按钮接线（合法）
         *   ③ 方法定义 `private void doWpsScan() {`：2602 行（合法）
         * 剥完还剩下 doWpsScan() 才是真的无条件调用。 */
        String maNoCall = ma
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)//.*$", "")
                .replaceAll("(?m)\\.setOnClickListener\\s*\\(.*?\\);", "")
                .replaceAll("(?m)^\\s*private void doWpsScan\\(\\)\\s*\\{", "");
        ok("进页**不再**自动扫描（契约已反转）",
                !maNoCall.contains("doWpsScan()"), "仍有无条件自动扫描");
        ok("进页显示「尚未扫描」初始态",
                ma.contains("showWpsNotScanned()"), "缺少初始态提示");

        // ---------------------------------------------------------- 4 统一弹窗
        info("④ WPS 弹窗统一走 NetDialog（不再用默认 AlertDialog）");
        ok("历史走 NetDialog.textInfo",
                ma.contains("NetDialog.textInfo(this, L.s(\"WPS 历史任务\""), "未统一");
        ok("证据走 NetDialog.textInfo",
                ma.contains("NetDialog.textInfo(this, L.s(\"命中证据\""), "未统一");
        ok("运行记录走 NetDialog.textInfo",
                ma.contains("NetDialog.textInfo(this, L.s(\"运行记录\""), "未统一");
        ok("重置入口已随断点一起移除（有界计划不需要重置进度）",
                !ma.contains("重置 WPS 进度？"), "重置入口仍在");
        ok("导入走 NetDialog(addView)",
                ma.contains("pasteDlg.addView(box)"), "未统一");
        ok("手动添加走 NetDialog(addView)", ma.contains("addDlg.addView(in)"), "未统一");
        ok("拆半确认框已随拆半一起移除", !ma.contains("halfDlg.setPositive("), "拆半回来了");

        // ---------------------------------------------------------- 5 帮助入口
        info("⑤ 问号帮助入口 + 内容完整");
        // 2026-11-10：变量随样式统一改名（helpBtn -> wpsHelpBtn），断言同步；
        // 并钉住「与审计页 / 破解页同一套」，防止有人再退回琥珀圆钮。
        ok("帮助入口存在", ma.contains("wpsHeader.addView(wpsHelpBtn"), "无");
        ok("帮助入口与另两页同一套组件",
                ma.contains("wpsHelpBtn.setImageDrawable(DictIcons.sized(DictIcons.Kind.HELP,"),
                "未统一");
        ok("帮助打开方法存在", ma.contains("private void showWpsHelpDialog()"), "无");
        ok("帮助走统一组件", ma.contains("NetDialog.textInfo(this,\n                    L.s(\"WPS PIN 弱点攻击 · 说明\""), "未统一");
        ok("帮助含「WPS PIN 是什么」", ma.contains("1. WPS PIN 是什么"), "缺条目");
        ok("帮助含「Root/通道正常≠目标支持」", ma.contains("Root 和 supplicant 通道正常"), "缺条目");
        ok("帮助含「扫描到 WPS 不代表一定能验证」", ma.contains("扫描到 WPS，不代表一定能验证"), "缺条目");
        ok("帮助含授权范围", ma.contains("仅在你本人拥有"), "缺条目");

        // ---------------------------------------------------------- 6 命名与措辞
        info("⑥ 命名与措辞（不承诺成功率）");
        ok("页面标题为「WPS PIN 弱点攻击」",
                ma.contains("WPS PIN 弱点攻击"), "未改名");
        ok("不再出现「11000 次必中」", !ma.contains("11000 次必中"), "仍有确定性措辞");
        ok("不出现「必中/guaranteed」",
                !ma.contains("必中") && !ma.contains("11k, guaranteed"), "仍有");

        // ---------------------------------------------------------- 7 目标/扫描状态机接线
        info("⑦ 目标与扫描状态由 WpsTargetManager 统一持有（UI 不自行推断）");
        ok("MainActivity 使用 WpsTargetManager",
                ma.contains("new io.github.wlmosv_png.wpaforge.wps.WpsTargetManager()"), "未接线");
        ok("裸布尔 wpsScanning 已移除", !ma.contains("wpsScanning"), "仍有裸字段");
        ok("裸时间戳 wpsScanAt 已移除", !ma.contains("wpsScanAt"), "仍有裸字段");
        ok("裸失败原因 wpsScanFailReason 已移除", !ma.contains("wpsScanFailReason"), "仍有裸字段");
        ok("裸选中字段 wpsPicked 已移除", !ma.contains("WpsController.Target wpsPicked;"), "仍有裸字段");
        ok("扫描开始走状态机 beginScan", ma.contains("wpsTargetMgr.beginScan()"), "未接线");
        ok("扫描成功收尾走 finishScan", ma.contains("wpsTargetMgr.finishScan("), "未接线");
        ok("扫描失败走 failScan", ma.contains("wpsTargetMgr.failScan("), "未接线");
        ok("选中走 select()", ma.contains("wpsTargetMgr.select("), "未接线");
        ok("渲染走门面快照（含扫描态）", ma.contains("WpsFacade.UiState"), "未接线");

        // ---------------------------------------------------------- 8 日志
        info("⑦ 结构化详细日志");
        ok("日志委托 WpsLogManager（时间戳/有界缓冲在那边）",
                ma.contains("wpsLogMgr.log("), "未接线");
        ok("日志记录任务创建", ma.contains("\"[任务] 创建 \""), "无");
        ok("日志记录目标身份", ma.contains("\"[目标] SSID=\""), "无");
        /* 1.9.106：执行改为「按计划走」，[策略] 那行会误导（wpsMode 不再决定跑什么），
         * 改成记录计划本身。 */
        ok("日志记录执行计划", ma.contains("\"[计划] \""), "无");
        // 2026-11-09（P0-1）：不再用单一"检测完成"冒充结论；改为 通道A原始 + 双通道合并
        ok("日志记录通道A原始读取", ma.contains("\"[能力] 通道A(root) read=\""), "无");
        ok("能力结论唯一来源=能力缓存",
                ma.contains("wpsCapByBssid.put(") && ma.contains("wpsCapByBssid.get("), "无");
        ok("重新扫描清空能力缓存", ma.contains("wpsCapByBssid.clear()"), "无");
        ok("计划由 WpsPlan 单点决策（不再有策略选择器）",
                ma.contains("wpsCurrentPlan(") && ma.contains("WpsPlan.Plan"), "无");
        ok("「没有可用 PIN 来源」不等于「目标不可攻击」",
                ma.contains("wpsStrategyNoData"), "无");
        ok("能力未判定时明确交底",
                ma.contains("[能力] 未能判定（"), "无");
        ok("旧含糊文案已移除",
                !ma.contains("厂商算法对这个 BSSID 没算出结果"), "仍存在");
        // 2026-11-10：卡面从「三段长文」压成三行，两个旧断言同步改写。
        ok("能力卡压成三行，不再铺三段长文",
                ma.contains("wpsCapValue") && ma.contains("wpsEnvValue")
                        && ma.contains("wpsTryValue")
                        && !ma.contains("【AP 能力状态】") && !ma.contains("【实际尝试】"),
                "无");
        ok("「未知 ≠ 不支持」的释义改由能力文案承载（卡上只说一遍）",
                ma.contains(".capVerdictText(") && ma.contains("capabilityRowColor("), "无");
        ok("卡面不再透出内部枚举名（WpsRunState.label 是日志用）",
                !ma.contains("env.append(L.s(\"状态：\", \"state: \")).append(execLbl)"), "无");
        ok("「?」入口与审计页 / 破解页同一套（弱底 chip + DictIcons.HELP）",
                ma.contains("wpsHelpBtn.setImageDrawable(DictIcons.sized(DictIcons.Kind.HELP,")
                        && ma.contains("wpsHelpBtn.setBackground(roundBg(AmberTheme.CARD_3,")
                        && !ma.contains("roundBgStroked(AmberTheme.ACCENT_BG, ACCENT, 999f, 1f)"),
                "无");
        ok("帮助入口有可访问性描述",
                ma.contains("wpsHelpBtn.setContentDescription(L.s(\"WPS PIN 说明\", \"About WPS PIN\"))"),
                "无");
        ok("卡片与标签共用同一能力来源",
                ma.contains("wpsCapabilityOf(") , "无");
        ok("能力人话走 WpsUiKit", ma.contains(".capVerdictText("), "无");
        ok("按钮矩阵在 Facade 内实现",
                WpsUiKit.capStateOf("PIN_OK") == WpsUiKit.CAP_OK, "");
        ok("日志记录停止请求", ma.contains("\"[停止] 请求已发出"), "无");
        // 2026-11-09（P0-3）：最终日志必须同时给出 执行状态 | 判定 | 证据等级
        ok("日志记录最终三段式结果",
                ma.contains("\"[结果] 执行状态=\"") && ma.contains(" | 判定=")
                        && ma.contains(" | 证据等级="), "无");
        ok("停止后落到 STOPPED 终态",
                ma.contains("workerExited(wpsTerminal)") && ma.contains("WpsRunState.STOPPED"), "无");
        ok("STOPPED 明确标注非失败", ma.contains("（用户停止，非失败）"), "无");

        // ---------------------------------------------------------- 8 第二阶段模块接线
        info("⑧ 第二阶段模块均有生产调用点");
        ok("WpsStrategyManager 产出候选",
                ma.contains(".candidates(") && ma.contains("WpsStrategyManager"), "未接线");
        ok("WpsDataManager 读取条数", ma.contains("WpsDataManager.count("), "未接线");
        ok("WpsDataManager 保存", ma.contains("WpsDataManager\n                .save(")
                || ma.contains("WpsDataManager.save("), "未接线");
        ok("WpsTaskManager 绑定任务", ma.contains("wpsTaskMgr().bind("), "未接线");
        /* 1.9.106：计划有界（65~100 条），不做断点续跑 —— 保存断点的接线随之移除。 */
        ok("不再保存断点（有界计划无需续跑）", !ma.contains("saveCheckpoint("), "断点又回来了");
        ok("WpsEvidenceManager 记录判定", ma.contains("wpsEvidenceMgr.record("), "未接线");
        ok("WpsLogManager 记录日志", ma.contains("wpsLogMgr.log("), "未接线");
        ok("WpsFacade 组装 UI 快照", ma.contains("WpsFacade.snapshot("), "未接线");
        ok("WpsUiKit 承担能力状态映射", ma.contains("WpsUiKit.capStateOf("), "未接线");
        ok("双通道合并接入生产", ma.contains("WpsCapabilityManager" + NL + "                            .combine(")
                || ma.contains("WpsCapabilityManager.combine("), "未接线");
        ok("本地 IE 通道接入（通道 B）", ma.contains("WpsIeParser.parseIeHex(wi.ieHex)"), "未接线");
        ok("能力结论映射收敛到 WpsUiKit（不再 UI 内联推断）",
                !ma.contains("equals(v)) return WPS_TAG_OK"), "仍在 UI 内联");

        System.out.println();
        System.out.println("=== WpsUiInteractionTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
