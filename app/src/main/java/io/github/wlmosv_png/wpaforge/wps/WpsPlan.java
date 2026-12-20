package io.github.wlmosv_png.wpaforge.wps;

import java.util.ArrayList;
import java.util.List;

/**
 * 「这个 AP 该怎么打」的唯一决策点（1.9.105 界面重做，1.9.106 收敛到「只留有胜算的路径」）。
 *
 * <h2>为什么需要它</h2>
 * 旧界面把四种策略（厂商算法 / 内置弱 PIN / 我的列表 / 拆半）平铺给用户选，
 * 但用户并不知道：
 * <ul>
 *   <li>这个 AP 在 WSC 里根本没声明 Keypad → PIN 攻击无意义；</li>
 *   <li>厂商算法只对特定 OUI 有效，绝大多数 AP 产 0 条；</li>
 *   <li>拆半要 11000 次、以十小时计，而且**本机读不到协议消息时它退化成逐条等满窗口**。</li>
 * </ul>
 * 结果就是「一堆选项，选哪个都像赌博」。
 *
 * <h2>1.9.106：拆半攻击从产品里移除</h2>
 * 理由不是「不好实现」，而是**它在本机不成立**：
 * <ol>
 *   <li>拆半的判据是「前 4 位被接受 → AP 回 M3」。本机系统 supplicant 的 logcat 里
 *       <b>0 条 WPS 协议日志</b>，接管模式虽能落盘协议日志，但那是每轮新建的会话，
 *       前后两轮的日志不能当作「同一次配对」的连续过程；</li>
 *   <li>11000 次 × 8~30 秒 = 24~92 小时，且中途必然触发 AP 限流/锁定；</li>
 *   <li>实测强证据：附近 26 个 AP 里，8 个明确声明不收外部 PIN（0x2008），
 *       对它们跑拆半是纯粹的无效负载。</li>
 * </ol>
 * 所以本类现在只输出**有胜算、有界、可验证**的三类步骤：我的列表 / 厂商默认 PIN / 常见弱 PIN。
 * 用户不会再看到一个自己无法判断对错的选项。
 *
 * <h2>决策规则（顺序即优先级）</h2>
 * <ol>
 *   <li><b>AP 明确不收外部 PIN</b>（WSC 有 IE 但无 Keypad/Label）→ 直接判「打不了」，不给任何步骤。
 *       这是本机最常见的现场，也是最该早点说清的。</li>
 *   <li>有自定义列表 → 先跑（用户自己的数据最可能命中）。</li>
 *   <li>厂商算法有命中可能（有规则且非空）→ 排第二。</li>
 *   <li>内置弱 PIN 表 → 必跑（65 条，成本极低）。</li>
 * </ol>
 *
 * <p>纯逻辑，无 Android 依赖（{@code WpsPlanTest} 逐条钉死）。
 */
public final class WpsPlan {

    /**
     * 单次尝试的耗时下界（秒）。
     *
     * <p>实测：AP 明确拒绝 / 关联即断时 1~3 秒；我们取 8 秒作保守下界，
     * 因为还要算上 setNetwork / 等待 WPS 会话建立的开销。
     */
    public static final int SEC_PER_TRY_FAST = 8;

    /**
     * 单次尝试的耗时上界（秒）。
     *
     * <p>等于 WPS 单次等待窗口（{@code WPS_PER_TRY_SEC = 30}）——
     * AP 不响应时会一直等到窗口结束，这是最坏情况。
     */
    public static final int SEC_PER_TRY_SLOW = 30;

    /** AP 是否接受外部 PIN（来自 WSC IE 的 config_methods）。 */
    public enum ApPin {
        /** 明确声明可接受（含 Keypad 或 Label）。 */
        YES,
        /** 明确声明不接受（有 WSC IE 但无 Keypad/Label）。 */
        NO,
        /** 没读到 WSC IE —— **不等于不支持**，只能实测。 */
        UNKNOWN
    }

    /** 一个执行步骤。 */
    public static final class Step {
        /** VENDOR / WEAK / CUSTOM（拆半已移除）。 */
        public final String kind;
        public final String labelZh;
        public final String labelEn;
        /** 预计尝试次数（0 = 未知）。 */
        public final int count;
        /** 为什么排在这里（人话，双语）。 */
        public final String whyZh;
        public final String whyEn;

        Step(String kind, String zh, String en, int count, String whyZh, String whyEn) {
            this.kind = kind;
            this.labelZh = zh;
            this.labelEn = en;
            this.count = count;
            this.whyZh = whyZh == null ? "" : whyZh;
            this.whyEn = whyEn == null ? "" : whyEn;
        }

        public String label(boolean zh) {
            return zh ? labelZh : labelEn;
        }

        public String why(boolean zh) {
            return zh ? whyZh : whyEn;
        }
    }

    /** 决策结果。 */
    public static final class Plan {
        /** 总判定：能不能打。 */
        public boolean runnable;
        /** 一句话结论（runnable=false 时就是拒绝理由）。 */
        public String headlineZh = "";
        public String headlineEn = "";
        /** 有序步骤（只含有胜算的；不再有 skipped 项）。 */
        public final List<Step> steps = new ArrayList<>();
        /** 预计总尝试次数。 */
        public int totalCount;

        public String headline(boolean zh) {
            return zh ? headlineZh : headlineEn;
        }

        /**
         * 实际要跑的步骤。
         *
         * <p>拆半移除后不再有「跳过」概念，所以它就是 {@link #steps} 的副本；
         * 保留这个名字是因为「界面展示的列表」与「执行用的列表」在语义上仍需分开读，
         * 将来若再加条件步骤，调用方不用改。
         */
        public List<Step> activeSteps() {
            return new ArrayList<>(steps);
        }

        /** 最坏情况耗时（秒）= 次数 × 慢窗口。 */
        public int slowSeconds() {
            return totalCount * SEC_PER_TRY_SLOW;
        }

        /** 最好情况耗时（秒）= 次数 × 快拒绝。 */
        public int fastSeconds() {
            return totalCount * SEC_PER_TRY_FAST;
        }
    }

    private WpsPlan() {
    }

    /**
     * 生成决策。
     *
     * @param apPin       AP 能力（来自扫描／能力检测）
     * @param vendorCount 厂商算法能产出的候选数（0 = 无规则）
     * @param customCount 用户自定义列表条数
     * @param weakCount   内置弱 PIN 条数（正常 65）
     */
    public static Plan decide(ApPin apPin, int vendorCount, int customCount, int weakCount) {
        Plan p = new Plan();
        final ApPin pin = apPin == null ? ApPin.UNKNOWN : apPin;

        /* ① AP 明确不收外部 PIN：不做任何步骤。
         *    这是本机最常见的现场（Broadcom 参考实现 0x2008）。 */
        if (pin == ApPin.NO) {
            p.runnable = false;
            p.headlineZh = "这个网络不接受 PIN（WSC 未声明 Keypad/Label），PIN 攻击对它无效。"
                    + "换一个目标，或改用路由器上的 WPS 按钮配对（本应用不做）。";
            p.headlineEn = "This network does not accept a PIN (no Keypad/Label in WSC); "
                    + "a PIN attack cannot work. Pick another target, or use the router's "
                    + "WPS button (not supported here).";
            return p;
        }

        /* ② 可打：按性价比排步骤。 */
        p.runnable = true;
        if (pin == ApPin.YES) {
            p.headlineZh = "这个网络声明接受 PIN —— 可以打。按下面的顺序自动试。";
            p.headlineEn = "This network declares PIN support - attackable. "
                    + "The steps below run in order.";
        } else {
            p.headlineZh = "没读到这个网络的 WPS 能力信息（也不代表不支持）—— 只能实测。"
                    + "先试最便宜的，若一直没响应，说明它此刻不在配对窗口。";
            p.headlineEn = "No WSC capability seen (that is not the same as unsupported) - "
                    + "only a real attempt can tell. Cheap steps first; a persistent "
                    + "no-response means it is not pairing right now.";
        }

        // 自定义列表优先（用户自己的数据最可能命中）
        if (customCount > 0) {
            p.steps.add(new Step("CUSTOM", "我的列表", "My list", customCount,
                    "你自己导入的 PIN，优先试", "your imported PINs, tried first"));
        }

        // 厂商算法
        if (vendorCount > 0) {
            p.steps.add(new Step("VENDOR", "厂商默认 PIN", "Vendor default PIN", vendorCount,
                    "这个 BSSID 命中公开可预测规则",
                    "this BSSID matches a public vendor rule"));
        }

        // 内置弱 PIN：必跑
        if (weakCount > 0) {
            p.steps.add(new Step("WEAK", "常见弱 PIN", "Common weak PINs", weakCount,
                    "出厂默认与高频弱值，成本很低",
                    "factory defaults and frequent weak values, very cheap"));
        }

        /* 三条都没数据：不是「打不了」，而是「拿什么去打」还没准备好。
         * 说清差别 —— 用户手动清空过列表时才可能走到这里。 */
        if (p.steps.isEmpty()) {
            p.runnable = false;
            p.headlineZh = "没有可用的 PIN 来源：内置弱 PIN 表为空，本目标也没有厂商规则、"
                    + "你没导入列表。先导入一份，或检查资源是否损坏。";
            p.headlineEn = "No PIN source available: the built-in weak table is empty, this "
                    + "target has no vendor rule, and you have not imported a list.";
            return p;
        }
        for (Step s : p.steps) p.totalCount += s.count;
        return p;
    }

    /**
     * 从 WSC config_methods 位掩码判断 PIN 能力。
     *
     * <p><b>与 {@code WpsHelper.pinCapable} 严格同口径：只认 Keypad(0x0100) 或
     * Label(0x0004)。</b>
     *
     * <p>为什么**不能**把 Display(0x0008) 算进来：Display 是「AP 自己显示一个 PIN」，
     * 那是 AP 作为 enrollee 的场景；我们要做的是「把 PIN 给 AP」（AP 做 registrar），
     * 必须有 Keypad（AP 能收键盘输入）或 Label（AP 身上贴了 PIN）。
     * 真机样本 0x2008 = Display + PushButton，实测就是 M2D 后立即中止 —— 印证了这一点。
     */
    public static ApPin apPinOf(boolean hasIe, int configMethods) {
        if (!hasIe) return ApPin.UNKNOWN;
        boolean keypad = (configMethods & 0x0100) != 0;
        boolean label = (configMethods & 0x0004) != 0;
        return (keypad || label) ? ApPin.YES : ApPin.NO;
    }

    /** 秒 → 「约 12 分钟」/「约 1 小时 20 分」（双语，界面直接用）。 */
    public static String humanDuration(int seconds, boolean zh) {
        if (seconds <= 0) return zh ? "—" : "-";
        int m = seconds / 60;
        if (m < 1) return zh ? "不到 1 分钟" : "<1 min";
        if (m < 60) return zh ? ("约 " + m + " 分钟") : ("~" + m + " min");
        int h = m / 60, rest = m % 60;
        if (zh) return rest == 0 ? ("约 " + h + " 小时") : ("约 " + h + " 小时 " + rest + " 分");
        return rest == 0 ? ("~" + h + "h") : ("~" + h + "h " + rest + "m");
    }
}
