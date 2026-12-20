package io.github.wlmosv_png.wpaforge.wps;

import java.util.ArrayList;
import java.util.List;

/**
 * supplicant **事件流**（CTRL-EVENT）的解析与聚合（1.9.102）。
 *
 * <h2>为什么需要它</h2>
 * 拆半攻击的判据是「PIN 前 4 位是否被 AP 接受」，而这只体现在
 * <b>WPS 协议消息</b>上（EAP-WSC 的 M2D / M3…）。历史上这条判据靠
 * {@code logcat -s wpa_supplicant} 里找 {@code WPS-M2D}。
 *
 * <p>真机实测（OnePlus PJX110 / ColorOS 15 / Android 15，2026-12-20）：
 * <pre>
 *   logcat -d -s wpa_supplicant:V | grep -cE "WPS|EAP-METHOD|4-Way|ASSOC-REJECT"  → 0
 *   logcat -d -s wpa_supplicant:V | wc -l                                          → 1
 * </pre>
 * 本机 supplicant 只往 logcat 写 {@code command[...] reply:SUCCESS} 这类私有行，
 * <b>一条 WPS 协议日志都没有</b>。于是 {@code logKind()} 恒为 {@code NONE}，
 * {@code HALF_OK} / {@code M2D_STALL} 永不触发 —— 拆半退化成「每条等满整个窗口」，
 * 且**无法判断前 4 位对错**。
 *
 * <p>同一个二进制里这些事件名是存在的，且它们走的是控制接口的事件通道：
 * <pre>
 *   strings /vendor/bin/hw/wpa_supplicant | grep -E "^WPS-"
 *     WPS-AP-SETUP-LOCKED / WPS-CRED-RECEIVED / WPS-FAIL / WPS-M2D /
 *     WPS-PBC-ACTIVE / WPS-PIN-ACTIVE / WPS-SUCCESS / WPS-TIMEOUT / WPS-CANCEL …
 * </pre>
 * 实测 {@code wpa_cli -a} 能收到事件（{@code wlan0 CONNECTED} / {@code wlan0 WPS-CANCEL}），
 * 证明事件通道本身是通的 —— 只是**没走 WPS 流程时不会有 WPS 事件**（用不存在的
 * BSSID 测试时只有 CONNECTED，这是正确的）。
 *
 * <h2>本类的职责边界</h2>
 * 只做两件事：把事件行规范化，从一段事件文本里提取「协议证据」。
 * <b>不做判定</b>——是否命中仍由 {@link WpsHitJudge} 决定，
 * 本类只回答「这次尝试里 AP 到底回了什么 WPS 消息」。
 *
 * <p>纯文本解析，无 Android 依赖，可离线测试（见 {@code WpsEventTapTest}）。
 */
public final class WpsEventTap {

    /** 协议消息可读性的三态。**UNKNOWN 不等于不可读**。 */
    public enum Readability {
        /** 还没测过。 */
        UNKNOWN,
        /** 观测到过至少一条 WPS 协议消息（M2D/M3..M8/WPS-FAIL/SUCCESS 等）。 */
        READABLE,
        /**
         * 探测过但一条 WPS 协议消息都没见到。
         *
         * <p>这只说明「在这个样本里没出现」，不等于「本机永远读不到」——
         * 所以 UI 必须把它说成「本次未观测到」，不能断言「本机不支持」。
         */
        NOT_OBSERVED
    }

    /** 一次尝试里从事件流提取到的协议事实。 */
    public static final class Facts {
        /** 见过 WPS-M2D（AP 进入 WSC 交换、并且回了我们第一条消息）。 */
        public boolean sawM2D;
        /** 见过 WPS-M3 及之后的消息（M4..M8）—— 前 4 位被接受的直接证据。 */
        public boolean sawAfterM2D;
        /** 见过 WPS-SUCCESS / WPS-CRED-RECEIVED —— 协议终局成功的直接证据。 */
        public boolean sawTerminalSuccess;
        /** 见过 WPS-FAIL。 */
        public boolean sawFail;
        /** WPS-FAIL 的 config_error 数值（-1 = 没解析到）。 */
        public int failConfigError = -1;
        /** WPS-FAIL 的 msg 类型（-1 = 没解析到）。 */
        public int failMsg = -1;
        /** 见过 WPS-AP-SETUP-LOCKED / WPS-AP-PIN-DISABLED。 */
        public boolean sawApLocked;
        /** 见过 WPS-OVERLAP-DETECTED（另一台设备同时在做 WPS）。 */
        public boolean sawOverlap;
        /** 见过 WPS-TIMEOUT。 */
        public boolean sawTimeout;
        /** 任何 WPS-* 事件（**只用于诊断**，不用于判断协议是否可读）。 */
        public boolean sawAnyWpsEvent;
        /**
         * 是否观测到**AP 侧协议事实**（1.9.102 修正）。
         *
         * <p>为什么不能拿「任何 WPS-* 事件」当可读性判据：
         * {@code WPS-CANCEL} / {@code WPS-PBC-ACTIVE} / {@code WPS-PIN-ACTIVE}
         * 都是**本地状态事件** —— 我们自己发一条 {@code WPS_CANCEL} 就会产生一条
         * {@code WPS-CANCEL}，而 AP 可能压根没回过任何协议消息。
         * 拿它判「可读」会让拆半永远显示可用（假 READABLE），比不判更糟。
         *
         * <p>所以可读性只认**对端参与**的事实：M2D（AP 回了第一段 WSC 数据）、
         * 终局成功、WPS-FAIL（AP 明确拒绝）、AP 锁定宣告、重叠检测、超时。
         */
        public boolean sawPeerProtocol() {
            return sawM2D || sawAfterM2D || sawTerminalSuccess
                    || sawFail || sawApLocked || sawOverlap || sawTimeout;
        }
        /** 本轮事件原文（截断到合理长度，供日志与取证）。 */
        public String raw = "";

        /** 是否有任何 WPS 协议进展（M2D 及之后，或终局）。 */
        public boolean hasProtocolProgress() {
            return sawM2D || sawAfterM2D || sawTerminalSuccess;
        }

        /**
         * 可读性结论：只有看到**AP 侧协议事实**才算 READABLE。
         *
         * <p>只有本地状态事件（如 {@code WPS-CANCEL}）时返回 NOT_OBSERVED ——
         * 那不能证明本机能读到协议消息。
         */
        public Readability readability() {
            return sawPeerProtocol() ? Readability.READABLE : Readability.NOT_OBSERVED;
        }

        @Override
        public String toString() {
            return "Facts{ M2D=" + sawM2D + " afterM2D=" + sawAfterM2D
                    + " success=" + sawTerminalSuccess + " fail=" + sawFail
                    + "(msg=" + failMsg + ",err=" + failConfigError + ")"
                    + " locked=" + sawApLocked + " overlap=" + sawOverlap
                    + " timeout=" + sawTimeout + " }";
        }
    }

    /**
     * 规范化一行事件。
     *
     * <p>控制接口的事件格式是 {@code <ifname> <EVENT> [args]}，
     * 有时前面还会带 {@code CTRL-EVENT-} 前缀（不同版本/回显路径）。
     * 这里统一成 {@code EVENT [args]}，让后续匹配只关心事件名。
     *
     * @return 规范化后的文本；无法识别的事件返回空串
     */
    public static String normalize(String line) {
        if (line == null) return "";
        String s = line.trim();
        if (s.isEmpty()) return "";
        // 去掉 logcat 前缀（-v threadtime 时是 "MM-DD HH:MM:SS.mmm  pid  tid I TAG : "）
        int tagAt = s.indexOf("wpa_supplicant: ");
        if (tagAt > 0) s = s.substring(tagAt + "wpa_supplicant: ".length()).trim();
        // 去掉接口名前缀（wlan0 / p2p0 等）：第一段若是 "xxxN" 形式且后面还有内容
        int sp = s.indexOf(' ');
        if (sp > 0) {
            String head = s.substring(0, sp);
            if (head.startsWith("wlan") || head.startsWith("p2p") || head.startsWith("eth")) {
                s = s.substring(sp + 1).trim();
            }
        }
        if (s.startsWith("CTRL-EVENT-")) return s;
        return s;
    }

    /**
     * 从一段事件文本里提取协议事实（**纯函数**）。
     *
     * <p>输入既可以是事件流累积的多行文本，也可以是 logcat 里抓到的片段 ——
     * 两条来源的文本形态一致，所以共用同一套解析，避免两份实现漂移。
     */
    public static Facts parse(String events) {
        Facts f = new Facts();
        if (events == null || events.trim().isEmpty()) return f;
        StringBuilder raw = new StringBuilder();
        boolean sawM2dAt = false;
        for (String lineRaw : events.split("\n")) {
            String line = normalize(lineRaw);
            if (line.isEmpty()) continue;
            if (!line.contains("WPS")) continue;
            if (raw.length() < 4000) {
                if (raw.length() > 0) raw.append(" | ");
                raw.append(line);
            }
            f.sawAnyWpsEvent = true;

            if (line.contains("WPS-M2D")) {
                f.sawM2D = true;
                sawM2dAt = true;
                /* WPS-M2D 之后如果同批文本里已经出现后续消息，也算 afterM2D
                 * （顺序扫描：后面的行自然会在后面的迭代里命中下面的分支）。 */
                continue;
            }
            /* 只有「M2D 之后」的消息才能证明前 4 位被接受。
             * M3/M4/M5/M6/M7/M8 都会出现；WPS-FAIL/SUCCESS 另算。 */
            if (sawM2dAt && (line.contains("WPS-M3") || line.contains("WPS-M4")
                    || line.contains("WPS-M5") || line.contains("WPS-M6")
                    || line.contains("WPS-M7") || line.contains("WPS-M8"))) {
                f.sawAfterM2D = true;
                continue;
            }
            if (line.contains("WPS-SUCCESS") || line.contains("WPS-CRED-RECEIVED")) {
                f.sawTerminalSuccess = true;
                continue;
            }
            if (line.contains("WPS-AP-SETUP-LOCKED") || line.contains("WPS-AP-PIN-DISABLED")) {
                f.sawApLocked = true;
                continue;
            }
            if (line.contains("WPS-OVERLAP-DETECTED")) {
                f.sawOverlap = true;
                continue;
            }
            if (line.contains("WPS-TIMEOUT")) {
                f.sawTimeout = true;
                continue;
            }
            if (line.contains("WPS-FAIL")) {
                f.sawFail = true;
                f.failMsg = intField(line, "msg=");
                f.failConfigError = intField(line, "config_error=");
            }
        }
        f.raw = raw.toString();
        return f;
    }

    /** 从 {@code key=123} 形式里取整数；取不到返回 -1。 */
    static int intField(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return -1;
        int p = i + key.length();
        int e = p;
        while (e < s.length() && (Character.isDigit(s.charAt(e)) || s.charAt(e) == '-')) e++;
        if (e == p) return -1;
        try {
            return Integer.parseInt(s.substring(p, e));
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 判断「本次事件样本能否作为协议证据源」。
     *
     * <p>注意语义：{@code NOT_OBSERVED} **只**说明样本里没出现 WPS 事件，
     * 可能是「AP 没进配对流程」，也可能是「本机不转发事件」。
     * 因此它不能用于判「失败」，只能用于**提示与策略前置条件**。
     */
    public static Readability readabilityOf(List<String> samples) {
        if (samples == null || samples.isEmpty()) return Readability.UNKNOWN;
        for (String s : samples) {
            if (parse(s).sawPeerProtocol()) return Readability.READABLE;
        }
        return Readability.NOT_OBSERVED;
    }

    /**
     * 事件缓冲：把并发读到的多段文本按顺序累积，并支持「自某个位置以来的增量」。
     *
     * <p>用它而不是直接读 socket，是因为 {@code Conn.read()} 有 1.2s 超时，
     * 在 30 秒的尝试窗口里同步读会拖慢轮询。改为后台线程持续读、这里只做切片。
     */
    public static final class Buffer {
        private final StringBuilder sb = new StringBuilder();
        private int mark = 0;

        public synchronized void append(String chunk) {
            if (chunk == null || chunk.isEmpty()) return;
            sb.append(chunk);
            /* 截断保护：一次尝试的事件最多几 KB，超过 64KB 说明没在消费，
             * 只保留尾部（清掉前半，同时调整 mark）。 */
            if (sb.length() > 65536) {
                int cut = sb.length() - 32768;
                sb.delete(0, cut);
                mark = Math.max(0, mark - cut);
            }
        }

        /** 打一个标记（一次尝试开始）。 */
        public synchronized void begin() {
            mark = sb.length();
        }

        /** 取出自 {@link #begin()} 以来的新增事件；同时推进标记。 */
        public synchronized String sinceMark() {
            if (mark < 0 || mark > sb.length()) mark = 0;
            String out = sb.substring(mark);
            mark = sb.length();
            return out;
        }

        /** 全部内容（诊断用）。 */
        public synchronized String all() {
            return sb.toString();
        }

        public synchronized void clear() {
            sb.setLength(0);
            mark = 0;
        }
    }

    private WpsEventTap() {}

    // ------------------------------------------------------------------ 测试辅助

    /** 供离线测试构造样本：把事件名列表拼成事件文本。 */
    public static String sample(String... events) {
        List<String> l = new ArrayList<>();
        for (String e : events) l.add("wlan0 " + e);
        return join(l, "\n");
    }

    private static String join(List<String> l, String sep) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) b.append(sep);
            b.append(l.get(i));
        }
        return b.toString();
    }
}
