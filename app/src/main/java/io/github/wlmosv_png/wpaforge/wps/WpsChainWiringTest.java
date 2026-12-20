package io.github.wlmosv_png.wpaforge.wps;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * WPS 执行链的**接线**断言（1.9.102）。
 *
 * <h3>为什么需要源码级断言</h3>
 * 这一轮修的三件事都发生在「helper 与 supplicant 的实际交互」里，
 * 桌面 JVM 起不来 socket，单元测试无法真实驱动。而它们恰恰是
 * 「WPS 看起来能点、实际没用」的根源，必须有回归保护。
 *
 * <p>做法与仓里既有惯例一致（见 {@code CrackPageLayoutTest}）：
 * 只断言**结构性事实**（某个调用存在、某个分支存在、某个顺序成立），
 * 不复制生产逻辑，也不假装验证真机行为。
 *
 * <h3>钉死的三条真机事实</h3>
 * <ol>
 *   <li><b>E1</b> 历史实现从不发 {@code WPS_CANCEL}（全仓 0 处）→ 第二次起
 *       {@code WPS_PIN} 返回 FAIL-BUSY → 「只能试第一条」；</li>
 *   <li><b>E2</b> 本机 logcat 无 WPS 协议日志（实测 0 行）→ 拆半判据失效，
 *       必须改用控制接口事件流，并把「读不到」变成可观测事实；</li>
 *   <li><b>E3</b> 单次窗口 30 秒 × 12000 次 ≈ 100 小时，页面不得宣称「十小时」。</li>
 * </ol>
 */
public final class WpsChainWiringTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    /**
     * 读源码：**必须**经 {@link io.github.wlmosv_png.wpaforge.TestPaths} 解析根目录
     * （门禁 {@code GateRootTest} 钉死这一点，防止测试写死某台机器的路径）。
     */
    private static String read(String rel) {
        File f = new File(io.github.wlmosv_png.wpaforge.TestPaths.root(), rel);
        if (!f.isFile()) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int countOf(String hay, String needle) {
        if (hay == null || needle == null || needle.isEmpty()) return 0;
        int c = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { c++; i += needle.length(); }
        return c;
    }

    public static void main(String[] args) {
        System.out.println("=== WPS 执行链接线（E1 状态清理 / E2 事件通道 / E3 数字诚实） ===");

        final String HELPER = "app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsHelper.java";
        final String CTRL = "app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsController.java";
        final String STRAT = "app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsStrategyManager.java";
        final String MA = "app/src/main/java/io/github/wlmosv_png/wpaforge/MainActivity.java";

        String helper = read(HELPER);
        String ctrl = read(CTRL);
        String strat = read(STRAT);
        String ma = read(MA);

        ok("能读到 WpsHelper", helper != null, "路径不对或文件缺失");
        ok("能读到 WpsController", ctrl != null, "路径不对或文件缺失");
        if (helper == null || ctrl == null || strat == null || ma == null) {
            System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
            System.exit(1);
        }

        // ── E1：WPS 状态清理 ────────────────────────────────────────────
        ok("E1 helper 提供 WPS_CANCEL 清理实现",
                helper.contains("static boolean wpsCancel(Conn c)")
                        && helper.contains("\"WPS_CANCEL\""),
                "没有 wpsCancel / 没有发 WPS_CANCEL");
        ok("E1 runOne 收尾路径会清理（非 SUCCESS 时）",
                helper.contains("if (!st.result.startsWith(\"SUCCESS\")) {")
                        && helper.contains("wpsCancel(c);"),
                "收尾没有清理 WPS 状态");
        ok("E1 FAIL-BUSY 会先清理再重试一次（而不是直接丢弃）",
                helper.contains("\"FAIL-BUSY\"") && helper.contains("retry"),
                "FAIL-BUSY 没有重试分支");

        // ── E1b：命令接受判定必须捕获 UNKNOWN COMMAND（真机裁剪） ─────────
        ok("E1b UNKNOWN COMMAND 被识别为「命令不存在」而不是「已发出」",
                helper.contains("\"UNKNOWN COMMAND\"")
                        && helper.contains("CMD_UNSUPPORTED"),
                "仍只判断 FAIL 前缀 → UNKNOWN COMMAND 会被白等满窗口");
        ok("E1b WPS_PIN 回复必须带本条 PIN 才算发出",
                helper.contains("if (!rp.contains(pin))"),
                "空回复/异常回复会被当成已发出");
        ok("E1b 本机不支持 WPS_CANCEL 时不再白发（缓存事实）",
                helper.contains("cancelSupported == 0")
                        && helper.contains("CANCEL_SUPPORTED=0"),
                "每轮仍在发不存在的命令");
        ok("E1b 新增状态进分类链（CMD_UNSUPPORTED / CMD_BUSY → 命令被拒）",
                read("app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsStats.java")
                        .contains("if (\"CMD_UNSUPPORTED\".equals(s)) return C_CMD_REFUSED;")
                        && read("app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsStats.java")
                        .contains("if (\"CMD_BUSY\".equals(s)) return C_CMD_REFUSED;"),
                "新状态没进分类 → 会被算成 INSUFFICIENT");

        ok("E1b 本机命令能力在环境检查里可见（WPS_CANCEL 不支持要说出来）",
                ma.contains("probeCancelSupport(")
                        && ma.contains("本机 supplicant 不支持 WPS_CANCEL"),
                "用户看不到命令能力这一事实");

        ok("诊断：WPS 日志同时进 logcat（报障可完整取证）",
                ma.contains("WPAForgeWPS"),
                "WPS 日志仍只在内存里，用户报障无法取证");

        // ── E2：事件通道作为协议证据源 ──────────────────────────────────
        ok("E2 helper 有事件流读端（ATTACH + 后台线程）",
                helper.contains("class EventReader")
                        && helper.contains("\"ATTACH\"")
                        && helper.contains("WpsEventTap.Buffer"),
                "事件流没接进 helper");
        ok("E2 batch 创建并复用事件读端",
                helper.contains("ev = new EventReader()") && helper.contains("ev.close()"),
                "batch 没有创建/关闭事件读端");
        ok("E2 循环内事件流优先于 logcat（本机 logcat 无 WPS 日志）",
                helper.contains("boolean eventsLive = false;")
                        && helper.contains("if (eventsLive) {")
                        && helper.contains("eventsLive = true"),
                "事件流没有进入判定循环");
        ok("E2 事件流的 afterM2D 直接产出 HALF_OK（拆半真正的省时点）",
                helper.contains("if (ef.sawAfterM2D) {")
                        && helper.contains("st.logKind = \"M2D_THEN_MORE\";")
                        && helper.contains("st.result = \"HALF_OK\";"),
                "事件流证据没接到拆半结论");
        ok("E2 事件流 M2D 但无后续时补齐 M2D_ONLY 指纹",
                helper.contains("st.logKind = \"M2D_ONLY\";"),
                "M2D_ONLY 事实会丢失");
        ok("E2 本地状态事件不参与可读性判定（防假 READABLE）",
                read("app/src/main/java/io/github/wlmosv_png/wpaforge/wps/WpsEventTap.java")
                        .contains("public boolean sawPeerProtocol()"),
                "仍用「任何 WPS 事件」判可读");
        ok("E2 runOne 收尾把事件事实并入结果（EV_* 输出）",
                helper.contains("EV_READ=") && helper.contains("EV_M2D=")
                        && helper.contains("EV_AFTER=") && helper.contains("EV_TERM="),
                "事件事实没有回传给 App");
        ok("E2 App 侧能解析 EV_* 字段",
                ctrl.contains("case \"EV_READ\"") && ctrl.contains("case \"EV_AFTER\""),
                "WpsController 没解析 EV_*");
        ok("E2 可读性是设备级事实且 READABLE 粘性（不降级）",
                ctrl.contains("public static String lastEvReadability()")
                        && ctrl.contains("if (\"READABLE\".equals(cur)) return;"),
                "可读性状态缺失或不粘性");

        // ── E2b：拆半的前置条件真的生效 ────────────────────────────────
        ok("E2b 拆半 readiness 依赖协议可读性（NOT_OBSERVED → 不可用）",
                strat.contains("\"NOT_OBSERVED\".equals(evr)") && strat.contains("r.ready = false"),
                "拆半仍无条件 ready");
        ok("E2b 页面传真实可读性与真实窗口",
                ma.contains("WpsController.lastEvReadability()")
                        && ma.contains("WPS_PER_TRY_SEC)"),
                "页面没把实测事实传给 readiness");
        /* 1.9.106：策略选择器（含「受限」态的策略行）已移除，三态改由
         * 「引擎能不能用 / 计划能不能跑」表达：
         *   引擎不可用 → 「引擎受限」，计划不可跑 → 「这个目标打不了」，
         *   否则 → 「可以打 · N 次」。这里钉住「受限」这一档没被抹掉。 */
        ok("E2b 页面三态显示（受限 ≠ 可用）",
                ma.contains("引擎受限") && ma.contains("这个目标打不了")
                        && ma.contains("可以打"),
                "缺少「受限」态");

        // ── E3：数字诚实 ────────────────────────────────────────────────
        ok("E3 拆分文案不再写死「十小时」",
                !ma.contains("耗时以十小时计"), "仍宣称十小时");
        ok("E3 拆分耗时由 readiness 按真实窗口计算",
                strat.contains("worst case ~"), "没有动态估计");

        // ── 安全边界：不得声称已真机验证 WPS 命中 ────────────────────────
        ok("安全：拆半文案仍保留「可能触发 AP 锁定」警示",
                ma.contains("可能触发 AP 锁定"), "警示被删掉了");

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
