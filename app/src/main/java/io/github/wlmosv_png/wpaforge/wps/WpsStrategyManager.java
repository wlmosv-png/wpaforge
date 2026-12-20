package io.github.wlmosv_png.wpaforge.wps;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * WPS 验证策略的**注册表**（纯逻辑）。
 *
 * <h3>职责</h3>
 * 把「四种策略」的元信息（名称 / 说明 / 前置条件）与「候选生成」收在一处，
 * 供 UI 渲染与执行链查询。**不重写策略本身** —— 候选仍由
 * {@link WpsVendorPins} / {@link WpsCandidates} 产出，本类只做登记与前置判断。
 *
 * <h3>前置条件（不再让 UI 自行推断）</h3>
 * <ul>
 *   <li>厂商算法：只对存在公开可预测规则的 OUI / 固定值有意义；可选 SN 恒空 → 依赖 SN 的规则不入默认；</li>
 *   <li>内置弱 PIN 表：无额外前置；</li>
 *   <li>我的列表：需要用户先导入，否则候选为空；</li>
 *   <li>拆半：无数据前置，但耗时以十小时计且可能触发 AP 锁定。</li>
 * </ul>
 */
public final class WpsStrategyManager {

    public static final int MODE_VENDOR = 0;
    public static final int MODE_WEAK = 1;
    public static final int MODE_CUSTOM = 2;
    public static final int MODE_HALF = 3;

    /** 一个策略的登记项。 */
    public static final class Strategy {
        public final int mode;
        private final String zh, en;
        private final String descZh, descEn;

        Strategy(int mode, String zh, String en, String descZh, String descEn) {
            this.mode = mode;
            this.zh = zh;
            this.en = en;
            this.descZh = descZh;
            this.descEn = descEn;
        }

        public String label(boolean zhLang) {
            return zhLang ? zh : en;
        }

        public String description(boolean zhLang) {
            return zhLang ? descZh : descEn;
        }
    }

    /** 前置条件检查结果。 */
    public static final class Readiness {
        /** 是否具备执行条件（候选非空）。 */
        public boolean ready;
        /** 人话原因（ready=true 时为空串）。 */
        public String reasonZh = "";
        public String reasonEn = "";
        /** 按当前数据能产出的候选条数。 */
        public int candidateCount;
        /**
         * 是否「可用但达不到宣称的效果」（1.9.102）。
         *
         * <p>典型：拆半在「读不到 WPS 协议消息」的机器上仍能跑，
         * 但**无法判断前 4 位对错**，退化成逐条等满窗口 ——
         * 那时说「可用」而不加限定就是在骗用户。
         */
        public boolean degraded;
        /** degraded 的原因（ready=true 时也可能非空）。 */
        public String degradeZh = "";
        public String degradeEn = "";

        public String degrade(boolean zhLang) {
            return zhLang ? degradeZh : degradeEn;
        }

        public String reason(boolean zhLang) {
            return zhLang ? reasonZh : reasonEn;
        }
    }

    private static final Strategy[] REGISTRY = {
            new Strategy(MODE_VENDOR,
                    "厂商算法（BSSID 派生）", "Vendor algorithms",
                    "按 BSSID 算出有来源的厂商默认 PIN（D-Link / ASUS / Airocon 等）；"
                            + "只对存在公开可预测规则的机型有效，不保证成功。",
                    "Derive sourced factory PINs from the BSSID; only for models with "
                            + "publicly known rules - no success guarantee."),
            new Strategy(MODE_WEAK,
                    "内置弱 PIN 表", "Built-in weak PINs",
                    "65 个出厂默认 / 常见弱值，无需额外数据；覆盖老设备，不保证成功。",
                    "65 factory / common weak values; covers older devices, no guarantee."),
            new Strategy(MODE_CUSTOM,
                    "我的列表（导入）", "My list (imported)",
                    "你自己导入的候选（粘贴或从文件）。非法 8 位会原样保留并提示。",
                    "Your own imported candidates (paste or file); invalid kept verbatim."),
            new Strategy(MODE_HALF,
                    "拆半攻击（先前 4 位、再后 3 位）", "Half-PIN (prefix then suffix)",
                    "依次穷举前 4 位（1 万次）与后 3 位（1 千次），覆盖合法 8 位 PIN 的"
                            + "取值空间；耗时按单次窗口累计（页面给出真实估计），"
                            + "可能触发 AP 锁定，不保证成功。",
                    "Try first 4 digits then last 3; spans the valid 8-digit space. "
                            + "Hours-long, may trip AP lock-out - no guarantee."),
    };

    private WpsStrategyManager() {
    }

    /** 全部策略（按 mode 顺序）。 */
    public static List<Strategy> all() {
        List<Strategy> out = new ArrayList<>();
        for (Strategy s : REGISTRY) out.add(s);
        return out;
    }

    public static Strategy of(int mode) {
        for (Strategy s : REGISTRY) if (s.mode == mode) return s;
        return REGISTRY[0];
    }

    public static int count() {
        return REGISTRY.length;
    }

    // ---------------- 候选生成（委托现有实现，不重写） ----------------

    /**
     * 按策略生成候选。
     *
     * @param mode   策略
     * @param bssid  目标（厂商算法需要）
     * @param dir    应用私有目录（「我的列表」需要；可为 null）
     */
    public static List<String> candidates(int mode, String bssid, File dir) {
        List<String> out = new ArrayList<>();
        switch (mode) {
            case MODE_VENDOR:
                for (WpsVendorPins.Candidate c : WpsVendorPins.suggest(bssid, "")) {
                    out.add(c.pin);
                }
                break;
            case MODE_WEAK:
                out.addAll(WpsCandidates.builtinWeak());
                break;
            case MODE_CUSTOM:
                if (dir != null) out.addAll(WpsCandidates.loadCustom(dir));
                break;
            case MODE_HALF:
            default:
                // 拆半不产生"候选列表"（由 stage1Pin/stage2Pin 逐条生成）
                break;
        }
        return out;
    }

    /**
     * 前置条件检查（UI 显示"为什么不可用"，而不是点了没反应）。
     *
     * @param mode      策略
     * @param candidateCount 当前策略能产出的候选条数（调用方用 {@link #candidates} 算好传入）
     * @param hasTarget 是否已选目标
     */
    public static Readiness readiness(int mode, int candidateCount, boolean hasTarget) {
        /* 旧签名保留（等价于「协议消息可读性未知」）。
         * 生产路径必须走四参版本 —— 拆半的可用性依赖事件通道的实测结论。 */
        return readiness(mode, candidateCount, hasTarget, "UNKNOWN", 30);
    }

    /**
     * 带「协议消息可读性」与「单次窗口」的可用性判定（1.9.102）。
     *
     * <h3>为什么拆半需要这两个参数</h3>
     * 拆半的全部价值在于「前 4 位被接受 → 只跑 1000 次；被拒 → 换下一个前缀」。
     * 这个判断依赖 <b>WPS 协议消息</b>（M2D 之后还有没有消息）。
     * 真机实测（ColorOS 15 / Android 15）：{@code logcat -s wpa_supplicant}
     * 里 WPS 相关行数为 <b>0</b>，本机唯一可能的来源是控制接口事件流。
     *
     * <p>因此：
     * <ul>
     *   <li>{@code protocolReadable=false}（事件流也没观测到 WPS 事件）→
     *       拆半**不可用**，原因写明「读不到协议消息，无法判断前缀是否被接受」；</li>
     *   <li>{@code protocolReadable=true} → 可用；</li>
     *   <li>未知（没跑过任何一次尝试）→ 可用但标记 {@code degraded}，
     *       并在说明里写明「先跑一次以确认通道」。</li>
     * </ul>
     *
     * @param evReadability 本机观测 WPS 协议消息的能力：
     *                      {@code READABLE} / {@code NOT_OBSERVED} / {@code UNKNOWN}
     * @param perTrySec      单次尝试的窗口秒数（用于给出真实耗时估计）
     */
    public static Readiness readiness(int mode, int candidateCount, boolean hasTarget,
                                      String evReadability, int perTrySec) {
        Readiness r = new Readiness();
        r.candidateCount = candidateCount;
        if (!hasTarget) {
            r.ready = false;
            r.reasonZh = "尚未选择目标 AP";
            r.reasonEn = "no target selected yet";
            return r;
        }
        if (mode == MODE_HALF) {
            /* 拆半不需要候选列表，但**需要**协议消息可读（1.9.102）。
             *
             * 三态分别处理，绝不把「没测过」当成「测过且失败」：
             *   NOT_OBSERVED → 不可用（已经跑过，确实一条协议消息都没出现）
             *   READABLE     → 可用
             *   UNKNOWN      → 可用但 degraded（还没跑过，先跑一条确认通道）
             */
            final String evr = evReadability == null ? "UNKNOWN" : evReadability;
            final int total = 10000 + 1000;
            final int hours = (int) Math.ceil(total * (double) Math.max(1, perTrySec) / 3600.0);
            if ("NOT_OBSERVED".equals(evr)) {
                r.ready = false;
                r.reasonZh = "本机观测不到 WPS 协议消息（logcat 无 WPS 日志、事件流也没收到 WPS 事件）"
                        + "，无法判断前 4 位是否被接受 —— 拆半会退化成逐条等满窗口";
                r.reasonEn = "no WPS protocol messages observable on this device; "
                        + "the half-PIN attack cannot tell whether the prefix was accepted";
                return r;
            }
            r.ready = true;
            if ("UNKNOWN".equals(evr)) {
                r.degraded = true;
                r.degradeZh = "通道未验证：先跑一次内置弱 PIN，确认能读到协议消息再拆半"
                        + "（最坏 " + hours + " 小时）";
                r.degradeEn = "channel unverified: run one built-in PIN first (worst ~"
                        + hours + "h)";
            } else {
                r.degradeZh = "预计最坏 " + hours + " 小时（" + total + " 次 × " + perTrySec + " 秒窗口）";
                r.degradeEn = "worst case ~" + hours + "h (" + total + " tries x " + perTrySec + "s)";
            }
            return r;
        }
        if (candidateCount <= 0) {
            r.ready = false;
            if (mode == MODE_VENDOR) {
                r.reasonZh = "该 BSSID 没有可用的厂商规则（或规则依赖序列号，本机拿不到）";
                r.reasonEn = "no applicable vendor rule for this BSSID";
            } else if (mode == MODE_CUSTOM) {
                r.reasonZh = "「我的列表」为空 —— 先导入候选，或换一个策略";
                r.reasonEn = "your list is empty - import candidates or switch strategy";
            } else {
                r.reasonZh = "当前策略没有可用候选";
                r.reasonEn = "no candidates for this strategy";
            }
            return r;
        }
        r.ready = true;
        return r;
    }
}
