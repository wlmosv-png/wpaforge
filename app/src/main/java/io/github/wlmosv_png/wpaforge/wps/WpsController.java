package io.github.wlmosv_png.wpaforge.wps;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * WPS 攻击的 App 侧控制器。
 *
 * 执行链：App → {@code su -c "CLASSPATH=<apk> app_process ... WpsHelper <cmd>"}
 * → supplicant 控制接口。helper 的类就在本 APK 的 dex 里，不需要额外资源文件。
 *
 * 为什么必须走 root：supplicant 的控制 socket 属主是 wifi:wifi(0770)，
 * 且 SELinux 只放行特定域，普通应用进程两者都过不去。
 */
public final class WpsController {

    private static final String HELPER = "io.github.wlmosv_png.wpaforge.wps.WpsHelper";

    /**
     * 本机「能否读到 WPS 协议消息」的最近结论（1.9.102）。
     *
     * <p>取值 {@code READABLE} / {@code NOT_OBSERVED} / {@code UNKNOWN}。
     * 只由实测结果更新：任何一次尝试观测到 WPS 事件即升级为 READABLE 并**保持**
     * （本机是否转发事件是设备能力，不会一会儿有一会儿没）；
     * 只有「跑过尝试但一条都没见到」才置 NOT_OBSERVED。
     *
     * <p>语义边界：NOT_OBSERVED 只说明「在这台机器上没观测到」，
     * 不代表 AP 不支持 —— UI 必须这么写。
     */
    private static volatile String evReadability = "UNKNOWN";
    /** 最近一次给出结论的时间（毫秒）。 */
    private static volatile long evReadabilityAt = 0L;

    public static String lastEvReadability() {
        return evReadability;
    }

    public static long lastEvReadabilityAt() {
        return evReadabilityAt;
    }

    /* ---- supplicant 命令能力（1.9.102，真机取证）----
     *
     * 真机实测（OnePlus PJX110 / ColorOS 15）：这个 supplicant 的 ctrl_iface
     * 被厂商大幅裁剪 —— 只有 STATUS / WPS_PIN / BSS / SIGNAL_POLL 可用，
     * WPS_CANCEL / WPS_PBC / DISCONNECT / SCAN / LIST_NETWORKS 全部回
     * "UNKNOWN COMMAND"。
     *
     * 这件事必须让用户看得见：它解释了「为什么清理不了 WPS 状态」，
     * 也解释了「为什么某些操作在这台机器上没有反应」。
     */
    private static volatile Boolean cancelCommandSupported = null;

    /** 本机 supplicant 是否支持 WPS_CANCEL；null = 还没探测。 */
    public static Boolean cancelCommandSupported() {
        return cancelCommandSupported;
    }

    /**
     * 探测 WPS_CANCEL 是否被本机 supplicant 识别（**安全**：只取消自己的
     * WPS 状态，不接触任何 AP；本机的实现直接回 UNKNOWN COMMAND）。
     *
     * @return true/false；探测失败（通道不可用等）返回 null
     */
    public static Boolean probeCancelSupport(android.content.Context ctx) {
        Boolean cached = cancelCommandSupported;
        if (cached != null) return cached;
        String out;
        try {
            out = run(ctx, 12, null, "raw", "WPS_CANCEL");
        } catch (Throwable t) {
            return null;
        }
        if (out == null || out.trim().isEmpty()) return null;
        boolean sawReply = false;
        for (String ln : out.split("\n")) {
            String t = ln.trim();
            if (!t.startsWith("REPLY=")) continue;
            sawReply = true;
            String v = t.substring("REPLY=".length());
            if (v.startsWith("UNKNOWN COMMAND")) {
                cancelCommandSupported = Boolean.FALSE;
                return Boolean.FALSE;
            }
            if (v.startsWith("OK")) {
                cancelCommandSupported = Boolean.TRUE;
                return Boolean.TRUE;
            }
        }
        return sawReply ? null : null;
    }

    /** 由结果更新可读性结论（READABLE 具有粘性）。 */
    static void noteEvReadability(String v) {
        if (v == null || v.isEmpty()) return;
        String cur = evReadability;
        if ("READABLE".equals(cur)) return;          // 已确认可读，不降级
        if ("READABLE".equals(v)) {
            evReadability = "READABLE";
            evReadabilityAt = System.currentTimeMillis();
        } else if ("NOT_OBSERVED".equals(v) && !"READABLE".equals(cur)) {
            evReadability = "NOT_OBSERVED";
            evReadabilityAt = System.currentTimeMillis();
        }
    }

    private WpsController() {
    }

    /** 一次尝试的结果。 */
    public static final class Result {
        public String pin = "";
        /**
         * SUCCESS / SUCCESS_UNVERIFIED / REJECTED / PIN_REJECTED / NO_ASSOC /
         * NO_RESPONSE / HALF_OK / CMD_FAIL / LINK_LOST / TIMEOUT / SKIPPED_INVALID / ERROR
         *
         * <p>SUCCESS = 协议确认且目标归属成立（可判命中）；
         * SUCCESS_UNVERIFIED = 状态像成功但证据不足（只能记疑似）。
         */
        public String status = "ERROR";
        public long elapsedMs;
        public int assocCount;
        public long maxAssocMs;
        /** AP 是否真跟我们建立了 WPS 会话（出现过 km=WPS 的关联） */
        public boolean wpsSession;
        /**
         * supplicant 日志指纹：NONE / EAP_ONLY / M2D_ONLY / M2D_STALL / EAP_STALL / M2D_THEN_MORE。
         * 拆半攻击靠它判断「PIN 前 4 位是否被 AP 接受」。
         */
        public String logKind = "";
        /** 从 WPS-M2D 到本轮结束的毫秒数（-1 = 没看到 M2D）—— 拆半的时序判据 */
        public long m2dToEndMs = -1;
        /** 本轮结束时 AP 是否 WPS 锁定：1=已锁 0=未锁 -1=没查到 */
        public int apLocked = -1;
        public String raw = "";

        /**
         * 本次尝试是否**可以判为命中**。
         *
         * <p>2026-12-03（P0 修复）：不再等于 {@code "SUCCESS".equals(status)}。
         * 判命中必须同时满足「状态是 SUCCESS」**且**「判词是 HIT_CONFIRMED」。
         * 理由见 {@link WpsEngine} 的 fail-closed 注释：SUCCESS 只表示
         * helper 那一侧认为状态像成功，判词才是证据结论；判词缺失时
         * 我们既不能判命中，也不能判失败。
         *
         * <p>注意：这**不是**把标准抬高到无法达成 —— 正常路径下 helper
         * 判出 HIT_CONFIRMED 才会写 RESULT=SUCCESS，两者本来就同时成立。
         * 收紧只是把「证据丢了」这一异常分支挡在成功之外。
         */
        public boolean isSuccess() {
            return "SUCCESS".equals(status) && WpsHitJudge.isHit(hitVerdict);
        }

        /** 状态是 SUCCESS 但没有可用判词 —— 证据缺失，不是命中。 */
        public boolean isSuccessWithoutEvidence() {
            return "SUCCESS".equals(status) && !WpsHitJudge.isHit(hitVerdict);
        }

        /** 状态像成功，但证据不足以判命中（不得渲染成「已命中」）。 */
        public boolean isUnverified() {
            return "SUCCESS_UNVERIFIED".equals(status);
        }

        /** 本次尝试是否产生了任何命中证据（用于 UI 与记账）。 */
        public boolean hasHitEvidence() {
            return !hitVerdict.isEmpty();
        }

        /**
         * 证据行是否**没有配对成功**（2026-12-03 新增）。
         *
         * <p>true 表示：这条 PIN 的 RESULT 行后面没有紧随一条 PIN 相同的
         * HIT 证据行（进程被杀、stdout 截断、行序错位、或 helper 异常）。
         * 这类结果**绝不能**被当成命中 —— 见 {@link WpsEngine} 的 fail-closed 判定。
         * 它也不该被当成「密码错」：我们只是没拿到结论。
         */
        public boolean evidenceUnpaired;

        /* ---- 事件流证据（1.9.102）----
         * 本机 logcat 不含 WPS 协议日志（实测 0 行），事件通道是唯一可能
         * 拿到 M2D / 终局 / FAIL 结构的地方。这些字段只作为**证据输入**，
         * 判定仍由 WpsHitJudge 负责。 */
        /** 事件流可读性：READABLE / NOT_OBSERVED / UNKNOWN。 */
        public String evReadability = "UNKNOWN";
        /** 本轮事件流里见过 WPS-M2D。 */
        public boolean evM2D;
        /** M2D 之后还有 WPS 消息（前 4 位被接受的直接证据）。 */
        public boolean evAfterM2D;
        /** 见过 WPS-SUCCESS / WPS-CRED-RECEIVED。 */
        public boolean evTerminal;
        /** 见过 WPS-FAIL（形如 m<msg>e<config_error>）。 */
        public String evFail = "0";

        /* ---- 接管模式的协议结论（1.9.103）----
         * PROTO 是 WpsProtoLog.Verdict 名（权威判据），
         * H1/H2 是 E-Hash 校验结论（+1 对 / -1 错 / 0 未做）。
         * 空串 / 0 = 本次没用接管模式。 */
        public String proto = "";
        public int hash1 = 0;
        /** 本次会话是否已明确失败（WPS-FAIL / EAP-Failure）。 */
        public boolean protoFailed;
        /** WPS-FAIL 的 msg= 与 config_error=（-1 = 没有）。 */
        public int protoFailMsg = -1;
        public int protoFailCfg = -1;
        public int hash2 = 0;

        /**
         * helper 侧日志里**真的**出现了 WPS-SUCCESS / WPS-M8（2026-12-03）。
         *
         * <p>这是「协议终局成功」的直接证据。为 false 只表示「没读到」，
         * 不表示「没成功」—— logcat 在部分 ROM 上读不到 supplicant tag。
         * 因此它只用于**升级**可信等级，绝不用于降级或判失败。
         */
        public boolean sawWpsTerminalSuccess;

        /**
         * 已保存配置里的口令**恰好等于本次 PIN**（2026-12-03）。
         *
         * <p>这是 DIRECT 级证据：AP 接受了 PIN 才会下发口令，读回来一比就知道。
         * false 只表示「没读到/对不上」，不表示 PIN 错。
         */
        public boolean credentialMatchesPin;

        // ---------------- 命中证据（与状态同源，一次尝试一份） ----------------

        /** HIT_CONFIRMED / HIT_UNVERIFIED / NOT_TARGET / NO_HIT。 */
        public String hitVerdict = "";
        /** 为什么是这个结论（{@link WpsHitJudge#why}）。 */
        public String hitWhy = "";
        /** 可确认的事实位：PROTOCOL / CREDENTIAL / STORED / ONLINE，逗号分隔。 */
        public String hitFacts = "";
        /** 命中时的目标 SSID（我们发出去的参照物）。 */
        public String targetSsid = "";
        /** 命中时 supplicant 报的「当前连着的」SSID / BSSID / IP。 */
        public String hitSsid = "";
        public String hitBssid = "";
        public String hitIp = "";
        /** 600ms 复核：1 仍在线 / 0 已掉 / -1 没取到。 */
        public int hitConfirm = -1;
        /** 本次是否与**目标**做过 km=WPS 的关联（归属判据的一半）。 */
        public boolean sawTargetWpsSession;
        /** 命中帧的 netId 与基线 netId。 */
        public int hitNetId = -1;
        public int baseNetId = -1;
        /** 当前是否真的联网（IP 有效）—— 独立事实，不参与命中结论。 */
        public boolean online() {
            return WpsHitJudge.hasValidIp(hitIp);
        }

        /** AP 是否在跟我们做 WPS —— 命中与否都算，这是「可攻击」的判据。 */
        public boolean apIsTalking() {
            return wpsSession || "REJECTED".equals(status)
                    || "PIN_REJECTED".equals(status) || "HALF_OK".equals(status);
        }

        /**
         * 拆半阶段 1 的判据：PIN 的前 4 位被 AP 接受了。
         * 表现是「M2D 之后 AP 还回了消息」—— 正常错 PIN 会一直静默到超时。
         */
        public boolean halfPrefixAccepted() {
            return "HALF_OK".equals(status) || "M2D_THEN_MORE".equals(logKind);
        }

        /** 结果 → 人话（双语）。 */
        public String label(boolean zh) {
            switch (status) {
                case "SUCCESS":
                    return zh ? "命中" : "HIT";
                case "SUCCESS_UNVERIFIED":
                    return zh ? "疑似命中（证据不足）" : "SUSPECT (weak evidence)";
                case "PIN_REJECTED":
                    // 修复前这条没有 case，原样打印 "PIN_REJECTED" —— 用户在日志里
                    // 看到英文内部码，会以为程序出错了。
                    return zh ? "PIN 被拒（AP 在做 WPS）" : "PIN rejected (AP is doing WPS)";
                case "HALF_OK":
                    return zh ? "前 4 位被接受" : "first half accepted";
                case "SKIPPED_INVALID":
                    return zh ? "跳过（校验位不合法）" : "skipped (bad checksum)";
                case "REJECTED":
                    return zh ? "PIN 被拒（AP 在做 WPS）" : "PIN rejected (AP is doing WPS)";
                case "NO_ASSOC":
                    return zh ? "关联被拒" : "assoc rejected";
                case "NO_RESPONSE":
                    return zh ? "无响应（未进配对）" : "no response (not pairing)";
                case "CMD_FAIL":
                    return zh ? "命令被 supplicant 拒绝" : "command refused by supplicant";
                /* 1.9.102：本机 supplicant 裁剪导致的两类新结果。
                 * 必须给人话说清，不能让用户看到内部码。 */
                case "CMD_UNSUPPORTED":
                    return zh ? "本机 supplicant 不支持该命令（被厂商裁剪）"
                              : "this supplicant does not support the command (OEM-trimmed)";
                case "CMD_BUSY":
                    return zh ? "WPS 忙（上一次流程未结束）"
                              : "WPS busy (previous run still active)";
                case "LINK_LOST":
                    return zh ? "控制接口断开（已自动退出本轮）" : "control interface lost";
                case "TIMEOUT":
                    return zh ? "超时" : "timeout";
                case "ERROR":
                    return zh ? "错误" : "error";
                default:
                    return status;
            }
        }
    }

    /** 扫描到的 WPS 目标。 */
    public static final class Target {
        public String bssid = "";
        public String ssid = "";
        public int rssi;
        public int freq;
        /** PIN_OK / NO_PIN / LOCKED / UNKNOWN —— 来自 AP 自己宣告的 WSC 配置方法 */
        public String wpsVerdict = "UNKNOWN";
        /** 原始 wps_config_methods，例如 0x2008 */
        public String wpsMethods = "";
        /** AP 自报的设备名，便于用户辨认（如 fiberhome ONT） */
        public String wpsDevice = "";
        /** Selected Registrar：1 = AP 正处于配对待机（现在打才有意义），0 = 没开，-1 = 未知 */
        public int pairingWindow = -1;
        /** Device Password ID：4 = PushButton，0 = Default，1 = User-specified，-1 = 未知 */
        public int devPwdId = -1;
        /** 扫描时是否从 supplicant BSS 表读到过这个 AP（true=读到但 WPS 段缺失/未知；false=BSS 都没查到）。 */
        public boolean haveBss;

        /** 体检结论："" 未体检 / HIT / READY / INSTANT / NOWPS / LOCKED */
        public String recon = "";
        /** 体检细节（关联毫秒 + 日志指纹），列表上一起显示 */
        public String reconDetail = "";

        /** 已知可打（Pixie）名单的命中结果；null = 未命中，或设备名还没读到 */
        public VulnWsc.Match vuln;

        /** 命中名单的短标记（列表胶囊用）；没命中返回空串 */
        public String vulnShort(boolean zh) {
            return VulnUi.shortLabel(vuln, zh);
        }

        /** 体检结论 → 人话。READY 才是「值得开打」的目标。 */
        public String reconLabel(boolean zh) {
            switch (recon == null ? "" : recon) {
                case "HIT":
                    return zh ? "★ 直接命中" : "★ HIT";
                case "READY":
                    return zh ? "✓ 可破（真做 WPS）" : "✓ attackable (real WPS)";
                case "INSTANT":
                    return zh ? "✗ 关联即断（没在等配对）" : "✗ instant disconnect";
                case "NOWPS":
                    return zh ? "✗ 不响应 WPS" : "✗ no WPS response";
                case "LOCKED":
                    return zh ? "✗ 已锁定" : "✗ locked";
                case "MAYBE":
                    return zh ? "△ 关联够长，但没看到 WPS 交换（需再确认）"
                              : "△ long assoc but no WPS exchange seen";
                case "SKIP":
                    return zh ? "— 跳过（声明不收外部 PIN）" : "— skipped (no external PIN)";
                case "WEAK":
                    return zh ? "△ WPS 有响应，但关联采不到（多半已被试退）"
                              : "△ WPS responds but assoc unmeasurable (likely worn down)";
                default:
                    return "";
            }
        }

        /** 是否值得开打（只有体检确认过的才算）。 */
        public boolean reconReady() {
            return "READY".equals(recon) || "HIT".equals(recon);
        }

        /** 体检结论是否可能是"偶发"（需再测一次确认）。 */
        public boolean reconUnsure() {
            return "MAYBE".equals(recon) || "WEAK".equals(recon);
        }

        /** 该 AP 是否值得跑 PIN。UNKNOWN 表示没查到（不阻断，靠运行时兜底）。 */
        public boolean pinWorthTrying() {
            return !"NO_PIN".equals(wpsVerdict) && !"LOCKED".equals(wpsVerdict);
        }

        public String capLabel(boolean zh) {
            StringBuilder sb = new StringBuilder();
            switch (wpsVerdict) {
                case "PIN_OK":
                    sb.append(zh ? "PIN 可打" : "PIN OK");
                    break;
                case "NO_PIN":
                    sb.append(zh ? "不收外部 PIN" : "No external PIN");
                    break;
                case "LOCKED":
                    sb.append(zh ? "AP 已锁定" : "AP locked");
                    break;
                default:
                    sb.append(zh ? "能力未知" : "Unknown");
                    break;
            }
            // 「有能力」不等于「现在肯收」：配对窗口没开的话，发 PIN 出去也会被秒断
            if (pairingWindow == 1) {
                sb.append(zh ? " · 配对窗口已开" : " · pairing window OPEN");
            } else if (pairingWindow == 0) {
                sb.append(zh ? " · 配对窗口未开" : " · pairing window closed");
            }
            if (devPwdId == 4) sb.append(zh ? " · 按键模式" : " · PushButton mode");
            return sb.toString();
        }

        public String describe() {
            return ssid + "  " + bssid + "  " + rssi + "dBm";
        }
    }

    /** supplicant / 连接状态快照。 */
    public static final class Status {
        public String ssid = "";
        public String bssid = "";
        public String state = "";
        public String keyMgmt = "";
        public String netId = "";
        public String ip = "";
        public boolean ok;

        public boolean connected() {
            return "COMPLETED".equals(state);
        }
    }

    /** 进度回调。 */
    public interface Listener {
        void onLine(String line);

        void onResult(Result r);

        /** 返回 true 表示请求中止。 */
        boolean isCancelled();
    }

    // ---------------- 基础能力 ----------------

    /** root 是否可用（能读到 supplicant 状态即视为可用）。 */
    public static boolean available(android.content.Context ctx) {
        return status(ctx).ok;
    }

    /** 注入 SELinux 规则（幂等）。 */
    public static void injectSelinux(android.content.Context ctx) {
        run(ctx, 20, null, "selinux");
    }

    /** 按住/放开 framework 的自动重连。 */
    public static void setAutojoin(android.content.Context ctx, boolean enable) {
        run(ctx, 20, null, "autojoin", enable ? "on" : "off");
    }

    /** 当前连接状态（结构化）。 */
    public static Status status(android.content.Context ctx) {
        Status st = new Status();
        String out = run(ctx, 20, null, "status");
        for (String line : out.split("\n")) {
            line = line.trim();
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i);
            String v = line.substring(i + 1);
            switch (k) {
                case "SSID": st.ssid = v; break;
                case "BSSID": st.bssid = v; break;
                case "STATE": st.state = v; break;
                case "KEYMGMT": st.keyMgmt = v; break;
                case "NETID": st.netId = v; break;
                case "IP": st.ip = v; break;
                case "STATUS_OK": st.ok = "1".equals(v); break;
                default: break;
            }
        }
        return st;
    }

    /**
     * 扫描周边，返回支持 WPS 的 AP。
     * 每个目标都附带 AP 自己宣告的 WPS 能力（能否收 PIN / 是否被锁），
     * 这样用户在列表阶段就能筛掉必然打不动的目标，不用等跑完一轮才知道。
     */
    public static List<Target> scan(android.content.Context ctx) {
        return scan(ctx, null);
    }

    /**
     * 扫描目标。传 listener 可以拿到流式输出（helper 会边扫边发
     * PHASE= / PROGRESS= / AP= 行），界面就能实时显示进度和目标，
     * 而不是干等三十秒然后一次性蹦出来。
     */
    public static List<Target> scan(android.content.Context ctx, Listener listener) {
        List<Target> out = new ArrayList<>();
        String raw = run(ctx, 240, listener, "scan");
        for (String line : raw.split("\n")) {
            line = line.trim();
            if (!line.startsWith("AP=")) continue;
            Target t = parseApLine(line);
            if (t != null) out.add(t);
        }
        return out;
    }

    /** 解析 helper 的 AP= 行（流式渲染与一次性解析共用同一套规则）。 */
    public static Target parseApLine(String line) {
        String[] p = line.substring(3).split("\\|", 9);
        if (p.length < 4) return null;
        Target t = new Target();
        t.bssid = p[0];
        t.ssid = p[1];
        t.rssi = parseInt(p[2], 0);
        t.freq = parseInt(p[3], 0);
        if (p.length >= 5) t.wpsVerdict = p[4].isEmpty() ? "UNKNOWN" : p[4];
        if (p.length >= 6) t.wpsMethods = p[5];
        if (p.length >= 7) t.wpsDevice = p[6];
        if (p.length >= 8) t.pairingWindow = parseInt(p[7], -1);
        if (p.length >= 9) t.devPwdId = parseInt(p[8], -1);
        // 第 10 段（2026-11-08 扫描修复）：supplicant BSS 表是否真读到过这个 AP。
        if (p.length >= 10) t.haveBss = "1".equals(p[9]);
        return t;
    }

    /** 单个 AP 的 WPS 能力画像。 */
    public static final class Info {
        public String bssid = "";
        public String ssid = "";
        public String device = "";
        public String state = "";
        public String methods = "";
        /** AP 的 IE 十六进制串（供本地 WPS IE 解析；空 = 未取到）。 */
        public String ieHex = "";
        public int mask = -1;
        public boolean pinCapable;
        public boolean pbcCapable;
        public boolean locked;
        /** Selected Registrar：1 = 正处于配对待机，0 = 未开，-1 = 未知 */
        public int pairingWindow = -1;
        /** Device Password ID：4 = PushButton */
        public int devPwdId = -1;
        /** 命令本身是否成功（BSS 表里有这个 AP 且能读出 WPS 段） */
        public boolean ok;
        /** PIN_OK / NO_PIN / LOCKED / NO_WPS */
        /**
         * PIN_OK / NO_PIN / LOCKED / NO_WPS / UNKNOWN。
         *
         * <p>2026-11-09（P0-1）：默认值由 {@code NO_WPS} 改为 {@code UNKNOWN} ——
         * 没读到 ≠ 没有；只有 helper 明确回 NO_WPS 时才采信。
         */
        public String verdict = "UNKNOWN";
        /** 该次读取是否成功（helper 的 WPS_READ=OK/FAILED）；false=读失败。 */
        public boolean readOk;

        public boolean hopeless() {
            return "NO_PIN".equals(verdict) || "LOCKED".equals(verdict);
        }

        public String reason(boolean zh) {
            if ("LOCKED".equals(verdict)) {
                return zh ? "AP 处于 WPS 锁定状态（AP Setup Locked）" : "AP is WPS-locked";
            }
            if ("NO_PIN".equals(verdict)) {
                return zh ? "AP 未声明 PIN 输入能力（config_methods=" + methods + "）"
                          : "AP does not accept an external PIN (config_methods=" + methods + ")";
            }
            if ("NO_WPS".equals(verdict)) {
                return zh ? "该 AP 未广播 WPS 信息（确认无 WPS）"
                          : "AP broadcasts no WPS information (confirmed)";
            }
            if ("UNKNOWN".equals(verdict) || verdict == null || verdict.isEmpty()) {
                return zh ? "未读到该 AP 的 WPS 信息（读取失败或数据不完整，不能判定为不支持）"
                          : "could not read WPS info (read failed / incomplete - not a negative)";
            }
            return zh ? "AP 声明可接受 PIN" : "AP accepts PIN";
        }
    }

    /** 查单个 AP 的 WPS 能力（BSS 表里没有则 verdict=NO_WPS，不阻塞后续）。 */
    public static Info info(android.content.Context ctx, String bssid) {
        return parseInfo(run(ctx, 20, null, "wpsinfo", bssid));
    }

    static Info parseInfo(String out) {
        Info f = new Info();
        if (out == null) return f;
        for (String line : out.split("\n")) {
            line = line.trim();
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i);
            String v = line.substring(i + 1).trim();
            switch (k) {
                case "WPS_BSSID": f.bssid = v; break;
                case "WPS_SSID": f.ssid = v; break;
                case "WPS_DEV": f.device = v; break;
                case "WPS_STATE": f.state = v; break;
                case "WPS_METHODS": f.methods = v; break;
                case "WPS_IE": f.ieHex = v; break;
                case "WPS_PIN_CAPABLE": f.pinCapable = "1".equals(v); break;
                case "WPS_PBC_CAPABLE": f.pbcCapable = "1".equals(v); break;
                case "WPS_LOCKED": f.locked = "1".equals(v); break;
                case "WPS_SEL_REG": f.pairingWindow = parseInt(v, -1); break;
                case "WPS_DEV_PWD_ID": f.devPwdId = parseInt(v, -1); break;
                case "WPS_VERDICT": f.verdict = v; break;
                case "WPS_OK": f.ok = "1".equals(v); break;
                case "WPS_READ": f.readOk = "OK".equals(v); break;
                default: break;
            }
        }
        if (f.methods.startsWith("0x") || f.methods.startsWith("0X")) {
            try {
                f.mask = (int) Long.parseLong(f.methods.substring(2), 16);
            } catch (Throwable ignored) {
                f.mask = -1;
            }
        }
        return f;
    }

    // ---------------- 尝试 ----------------

    /** 单次 PIN 尝试。 */
    public static Result tryPin(android.content.Context ctx, String bssid, String pin, int tryTimeoutSec) {
        return tryPin(ctx, bssid, "", pin, tryTimeoutSec);
    }

    /**
     * 单次 PIN 尝试（带目标 SSID）。
     *
     * <p>SSID 参与命中归属判定：只认「连上的网络就是目标」才算命中。
     * 未知时传空串，helper 侧退化为「只用 BSSID 归属」，判不出来记疑似。
     */
    public static Result tryPin(android.content.Context ctx, String bssid, String targetSsid,
                                String pin, int tryTimeoutSec) {
        String out = run(ctx, tryTimeoutSec + 20, null, "pin", bssid, pin,
                String.valueOf(tryTimeoutSec), enc(targetSsid));
        return parseOne(out);
    }

    /**
     * 批量尝试：一次 helper 进程内跑多个 PIN，省掉反复启动 app_process 的开销。
     * 命中即返回（helper 侧会 break），剩余候选由调用方续跑。
     */
    public static List<Result> batch(android.content.Context ctx, String bssid,
                                     List<String> pins, int perTrySec, int budgetSec,
                                     Listener listener) {
        return batch(ctx, bssid, "", pins, perTrySec, budgetSec, listener);
    }

    /**
     * 批量尝试（带目标 SSID，并合并每条尝试的命中证据）。
     *
     * <p>返回的列表长度 = helper **实际处理过的**候选数，不是请求数。
     * 调用方必须按这个长度推进游标 —— 否则暂停 / 预算耗尽时，
     * 没跑到的候选会被记成「已跑过」，永远不再尝试。
     */
    public static List<Result> batch(android.content.Context ctx, String bssid, String targetSsid,
                                     List<String> pins, int perTrySec, int budgetSec,
                                     Listener listener) {
        List<Result> results = new ArrayList<>();
        if (pins == null || pins.isEmpty()) return results;

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pins.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(pins.get(i));
        }
        String out = run(ctx, budgetSec + 40, listener,
                "batch", bssid, sb.toString(), String.valueOf(perTrySec),
                String.valueOf(budgetSec), enc(targetSsid));
        /* 2026-12-03（全链路仿真发现）：run() 返回 null 时必须当「无输出」处理。
         *
         * 生产默认实现内部 catch 后返回空串，所以历史上没暴露；但 Runner 是
         * 可替换接口，任何实现返回 null 都会在这里 NPE，把「helper 起不来」
         * 变成一次崩溃 —— 而不是一次可诊断的失败。
         * 现在统一收敛成空串，后续解析自然得到 0 条结果。 */
        if (out == null) out = "";
        String[] lines = out.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.startsWith("PIN=") || !line.contains("RESULT=")) continue;
            Result r = parseBatchLine(line);
            /* 紧跟其后的 "HIT …" 行是这条尝试的证据行（值 URL 编码）。
             *
             * 2026-12-03（P0 加固）：不只看前缀，还要**核对 PIN 一致**。
             * 旧实现只认 `next.startsWith("HIT ")`，一旦输出里出现
             * 「PIN 行 A / HIT 行 A / PIN 行 B / HIT 行 B」之外的任何错位
             * （例如某条 PIN 的 HIT 行因异常没打出来），后面的 HIT 行
             * 就会被安到错误的 PIN 上 —— 那等于把证据嫁接到别的候选。
             * 现在：证据行里的 PIN 必须与当前 PIN 行完全相同，否则丢弃并
             * 记为「证据未配对」，由 WpsEngine 判为无结论（fail-closed）。 */
            if (i + 1 < lines.length) {
                String next = lines[i + 1].trim();
                if (next.startsWith("HIT ")) {
                    String evPin = pinOfEvidenceLine(next);
                    /* 2026-12-03（独立复审修复）：**证据行必须带 PIN，且必须相同**。
                     *
                     * 修复前是 `evPin.isEmpty() || evPin.equals(r.pin)` ——
                     * evPin 为空时直接放行。而证据行被截断（进程被杀、stdout
                     * 截断）恰恰会丢掉 PIN= 字段，于是「没有 PIN 的证据行」
                     * 会被安到当前这条候选上 —— 那正是嫁接通道。
                     *
                     * 独立复审用反例复现：
                     *   PIN=11111118 RESULT=SUCCESS
                     *   HIT PIN=20172527 VERDICT=HIT_CONFIRMED   ← 属于别的 PIN
                     * 若校验宽松，第二条会盖到第一条上。现在两侧都必须有 PIN
                     * 且逐字相等，否则记 evidenceUnpaired、不采纳。 */
                    if (!evPin.isEmpty() && evPin.equals(r.pin)) {
                        applyEvidence(r, next);
                    } else {
                        r.evidenceUnpaired = true;
                    }
                } else {
                    r.evidenceUnpaired = true;
                }
            } else {
                r.evidenceUnpaired = true;
            }
            /* 1.9.102：把事件通道的可读性沉淀成设备级事实（页面据此决定
             * 是否还能承诺「拆半」）。 */
            noteEvReadability(r.evReadability);
            results.add(r);
            if (listener != null) listener.onResult(r);
        }
        return results;
    }

    /** 从证据行里取出 PIN（未编码前的原文）；取不到返回空串。 */
    static String pinOfEvidenceLine(String hitLine) {
        if (hitLine == null) return "";
        for (String tok : hitLine.split("\\s+")) {
            if (tok.startsWith("PIN=")) {
                return dec(tok.substring(4));
            }
        }
        return "";
    }

    /** URL 编码（与 helper 侧 {@code enc} 对称）。 */
    static String enc(String v) {
        if (v == null) return "";
        try {
            return java.net.URLEncoder.encode(v, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * URL 解码；解不开时**保留原文**（宁可显示成乱码，也不要把证据丢掉）。
     */
    static String dec(String v) {
        if (v == null) return "";
        try {
            return java.net.URLDecoder.decode(v, "UTF-8");
        } catch (Throwable t) {
            return v;
        }
    }

    /**
     * 把 helper 的证据行合并进结果（纯函数，离线可测）。
     *
     * <p>格式：{@code HIT PIN=.. VERDICT=.. TSSID=.. CSSID=.. CBSSID=.. IP=.. CID=..
     * BASE=.. CONFIRM=.. SESS=.. FACTS=.. WHY=..}，值全部 URL 编码。
     */
    static void applyEvidence(Result r, String hitLine) {
        if (r == null || hitLine == null) return;
        /* 2026-12-03（独立复审加固）：已确认的判词不得被后续证据行覆盖。
         *
         * 反例：同一 PIN 若收到两条证据行（重复行 / 日志混入 / 未来某处
         * 重复调用），后一条 NO_HIT 会把前一条 HIT_CONFIRMED 冲掉 ——
         * 表现为「明明命中了却变成未命中」。反向（先 NO_HIT 后 CONFIRMED）
         * 则应允许升级。所以规则是：一旦是 HIT_CONFIRMED，就不再接受覆盖。 */
        if (WpsHitJudge.isHit(r.hitVerdict)) return;
        /* 2026-12-03（独立复审加固第二层）：**在函数内部**也校验 PIN 归属。
         *
         * batch() 里已经校验过一次，但那是调用方的责任。如果将来有人新增
         * 调用点而忘了校验，证据就会被嫁接到别的候选上 —— 独立复审用
         * 「PIN=11111118 的结果 + PIN=20172527 的证据行」复现过这条路径。
         * 现在把校验下沉到这里：证据行必须自带 PIN，且与 r.pin 逐字相等；
         * 否则整行丢弃（不改任何字段）。
         */
        String evPin = pinOfEvidenceLine(hitLine);
        if (evPin.isEmpty() || r.pin == null || !evPin.equals(r.pin)) {
            r.evidenceUnpaired = true;
            return;
        }
        for (String tok : hitLine.split("\\s+")) {
            int i = tok.indexOf('=');
            if (i <= 0) continue;
            String k = tok.substring(0, i);
            String v = tok.substring(i + 1);
            switch (k) {
                case "VERDICT": r.hitVerdict = dec(v); break;
                case "WHY": r.hitWhy = dec(v); break;
                case "FACTS": r.hitFacts = dec(v); break;
                case "TSSID": r.targetSsid = dec(v); break;
                case "CSSID": r.hitSsid = dec(v); break;
                case "CBSSID": r.hitBssid = dec(v); break;
                case "IP": r.hitIp = dec(v); break;
                case "CID": r.hitNetId = parseInt(v, -1); break;
                case "BASE": r.baseNetId = parseInt(v, -1); break;
                case "CONFIRM": r.hitConfirm = parseInt(v, -1); break;
                case "SESS": r.sawTargetWpsSession = "1".equals(v); break;
                case "TERM": r.sawWpsTerminalSuccess = "1".equals(v); break;
                case "CRED": r.credentialMatchesPin = "1".equals(v); break;
                default: break;
            }
        }
    }

    // ---------------- 执行 ----------------

    static String buildCommand(android.content.Context ctx, String... args) {
        StringBuilder sb = new StringBuilder();
        /* 1.9.103：接管模式下把 ctrl 目录与协议日志路径传给 helper。
         *
         * 只在**真的接管中**才注入 —— 没接管时 helper 走系统 supplicant，
         * 行为与旧版完全一致（无回归）。
         * 用单引号包住路径：私有目录名可能含空格（各 ROM 不同）。 */
        final String ctrl = WpsNative.ctrlDir();
        final String proto = WpsNative.logFile();
        sb.append("CLASSPATH=").append(ctx.getPackageCodePath());
        sb.append(" app_process /system/bin ").append(HELPER);
        /* 1.9.105：**用命令行参数**而不是环境变量传接管信息。
         * 真机实测：app_process 起来之后 getenv 拿不到外面设的变量，
         * 于是 helper 一直连系统 supplicant（SCAN 回 UNKNOWN COMMAND），
         * 接管等于白接。参数是唯一可靠的通道。 */
        if (!ctrl.isEmpty()) sb.append(" --ctrl-dir=").append(ctrl);
        if (!proto.isEmpty()) sb.append(" --proto-log=").append(proto);
        for (String a : args) sb.append(' ').append(a);
        return sb.toString();
    }

    /**
     * 在 **root helper 进程**里做一次环境自检，返回结构化结果（2026-12-03）。
     *
     * <h3>为什么必须走 helper</h3>
     * 真机事故（OnePlus PJX110 / Android 15 / ColorOS 15）：
     * supplicant socket 是 {@code /data/vendor/wifi/wpa/sockets/wlan0}，
     * 目录权限 {@code 770 wifi:wifi}。App 进程是 u0_a290，
     * **既不是 root 也不在 wifi 组**，直接调 {@code WpsHelper.resolveSock()}
     * 必然读不到目录 —— UI 于是报「找不到 supplicant 控制口」，
     * 而同一条命令在 root 下跑是 CHANNEL_OK / COMPLETED。
     *
     * <p>所以探测必须在 root helper 里做：App 只负责解析 helper 的输出。
     *
     * @return 三项探测结果；任何一项拿不到都按「未通过」处理（fail-closed）
     */
    public static final class EnvProbe {
        public boolean rootOk;
        public String sockPath = "";
        public boolean socketReplies;
        public String diag = "";
        /** helper 侧给出的通道结论（CHANNEL_OK / CH_SOCKET_MISSING / ...）。 */
        public String channel = "";
        /** helper 侧读到的 wpa_state。 */
        public String state = "";
    }

    /** 在 root helper 里跑 selftest 并解析结果。 */
    public static EnvProbe probeEnv(android.content.Context ctx) {
        EnvProbe out = new EnvProbe();
        try {
            String raw = run(ctx, 30, null, "selftest");
            if (raw == null) {
                out.diag = "helper 无输出";
                return out;
            }
            for (String line : raw.split("\n")) {
                String t = line.trim();
                if (t.startsWith("SOCK_EXISTS=")) {
                    out.rootOk = "1".equals(t.substring(12).trim());
                } else if (t.startsWith("SOCK_PATH=")) {
                    String v = t.substring(10).trim();
                    out.sockPath = "-".equals(v) ? "" : v;
                } else if (t.startsWith("SOCK_DIAG=")) {
                    out.diag = t.substring(10).trim();
                } else if (t.startsWith("CHANNEL=")) {
                    out.channel = t.substring(8).trim();
                } else if (t.startsWith("CHANNEL_STATE=")) {
                    out.state = t.substring(14).trim();
                } else if (t.startsWith("CHANNEL_ERR=")) {
                    out.diag = t.substring(12).trim();
                }
            }
            /* socket 能回话 = helper 给出了 CHANNEL_OK（它内部真的发过 STATUS
             * 并校验了回复形态）。只看 SOCK_EXISTS 不够 —— 那只是文件存在。 */
            out.socketReplies = "CHANNEL_OK".equals(out.channel);
            /* rootOk 用 SOCK_EXISTS 不够严谨：helper 本身能跑起来就说明 su 通了。
             * 但若 SOCK_EXISTS=0 也可能是 root 通而 socket 缺失，
             * 所以 root 判定用「helper 有没有给出任何一行结果」。 */
            out.rootOk = raw.contains("SOCK_EXISTS=") || raw.contains("CHANNEL=");
        } catch (Throwable t) {
            out.diag = String.valueOf(t);
        }
        return out;
    }

    /**
     * helper 进程执行器（2026-12-03 专项：可注入适配层）。
     *
     * <h3>为什么需要它</h3>
     * WPS 的真实链路是「App → su → app_process → WpsHelper → supplicant」。
     * 要对这条链路做**确定性**测试（故障注入、批量反例、超时/截断/乱序），
     * 必须能替换最外层那一跳，否则测试只能靠真机或只测纯函数。
     *
     * <p>设计约束（刻意最小化）：
     * <ul>
     *   <li>**默认实现就是原来的 Runtime.exec 代码**，生产行为一字未改；</li>
     *   <li>只替换「跑一条命令拿输出」这一层，解析 / 判定 / 统计全走生产代码；</li>
     *   <li>测试只能通过 {@link #setRunnerForTest} 注入，生产代码从不调用它。</li>
     * </ul>
     *
     * <p>注意：注入的是**helper 输出**，不是最终判定结果。
     * 也就是说测试仍然要经过 parseBatchLine → applyEvidence → WpsEngine.observe
     * → WpsHitJudge，任何环节的缺陷都会暴露。
     */
    public interface Runner {
        /**
         * 跑一次 helper，返回它的完整 stdout。
         *
         * @param args      helper 子命令参数（如 "batch", bssid, pins, ...）
         * @param timeoutSec 调用方给的时间上限（秒）
         * @param listener 逐行回调；为 null 表示不需要流式
         * @return stdout 全文；null 表示「跑不起来」
         */
        String run(android.content.Context ctx, int timeoutSec, Listener listener,
                   String... args);
    }

    /** 生产默认实现：su + app_process，与历史行为完全一致。 */
    private static final Runner DEFAULT_RUNNER = WpsController::runReal;

    /** 可被测试替换的执行器；生产路径永远不会写它。 */
    private static volatile Runner runner = DEFAULT_RUNNER;

    /**
     * 注入测试执行器（仅测试使用）。
     *
     * @param r 为 null 时恢复生产实现
     */
    public static void setRunnerForTest(Runner r) {
        runner = (r == null) ? DEFAULT_RUNNER : r;
    }

    /** 当前执行器是否为生产实现（供门禁断言）。 */
    public static boolean usingProductionRunner() {
        return runner == DEFAULT_RUNNER;
    }

    /**
     * 对外入口：走当前执行器。
     *
     * <p>2026-12-03（全链路仿真发现）：**出口统一收敛 null → 空串**。
     * 原实现把执行器的返回值原样返回，而 status / scan 两处调用点直接
     * {@code out.split("\n")} —— 任何 Runner 实现返回 null 都会 NPE，
     * 把「helper 起不来」变成一次崩溃，而不是一次可诊断的失败。
     * 生产默认实现内部 catch 后本来就返回空串，所以这里不改变生产行为，
     * 只是把契约写实。
     */
    static String run(android.content.Context ctx, int timeoutSec,
                      Listener listener, String... args) {
        Runner r = runner;
        String out;
        if (r == DEFAULT_RUNNER) {
            out = runReal(ctx, timeoutSec, listener, args);
        } else {
            out = r.run(ctx, timeoutSec, listener, args);
        }
        return out == null ? "" : out;
    }

    /** 真实执行：su -c "app_process … WpsHelper …"。 */
    private static String runReal(android.content.Context ctx, int timeoutSec,
                                  Listener listener, String... args) {
        Process p = null;
        StringBuilder all = new StringBuilder();
        try {
            String cmd = buildCommand(ctx, args);
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            final Process fp = p;

            Thread killer = new Thread(() -> {
                try {
                    Thread.sleep(Math.max(3, timeoutSec) * 1000L);
                    fp.destroy();
                } catch (Throwable ignored) {
                }
            }, "wps-timeout");
            killer.setDaemon(true);
            killer.start();

            BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                all.append(line).append('\n');
                if (listener != null) {
                    listener.onLine(line);
                    if (listener.isCancelled()) {
                        p.destroy();
                        break;
                    }
                }
            }
            br.close();
            killer.interrupt();
        } catch (Throwable t) {
            if (p != null) p.destroy();
        }
        return all.toString();
    }

    // ---------------- 解析 ----------------

    static Result parseOne(String out) {
        Result r = new Result();
        r.raw = out == null ? "" : out;
        if (out == null) {
            r.status = "ERROR";
            return r;
        }
        for (String line : out.split("\n")) {
            line = line.trim();
            if (line.startsWith("RESULT=")) {
                r.status = line.substring(7).trim();
            } else if (line.startsWith("ELAPSED_MS=")) {
                r.elapsedMs = parseLong(line.substring(11).trim());
            } else if (line.startsWith("ASSOC_COUNT=")) {
                r.assocCount = (int) parseLong(line.substring(12).trim());
            } else if (line.startsWith("MAX_ASSOC_MS=")) {
                r.maxAssocMs = parseLong(line.substring(13).trim());
            } else if (line.startsWith("PIN=")) {
                r.pin = line.substring(4).trim();
            } else if (line.startsWith("WPS_SESSION=")) {
                r.wpsSession = "1".equals(line.substring(12).trim());
            } else if (line.startsWith("LOG_KIND=")) {
                r.logKind = line.substring(9).trim();
            } else if (line.startsWith("M2D_TO_END_MS=")) {
                r.m2dToEndMs = parseLong(line.substring(14).trim());
            } else if (line.startsWith("AP_LOCKED=")) {
                r.apLocked = (int) parseLong(line.substring(10).trim());
            } else if (line.startsWith("HIT_VERDICT=")) {
                r.hitVerdict = dec(line.substring(12).trim());
            } else if (line.startsWith("HIT_WHY=")) {
                r.hitWhy = dec(line.substring(8).trim());
            } else if (line.startsWith("HIT_FACTS=")) {
                r.hitFacts = dec(line.substring(10).trim());
            } else if (line.startsWith("HIT_SSID=")) {
                r.hitSsid = dec(line.substring(9).trim());
            } else if (line.startsWith("HIT_BSSID=")) {
                r.hitBssid = dec(line.substring(10).trim());
            } else if (line.startsWith("HIT_IP=")) {
                r.hitIp = dec(line.substring(7).trim());
            } else if (line.startsWith("HIT_CONFIRM=")) {
                r.hitConfirm = parseInt(line.substring(12).trim(), -1);
            } else if (line.startsWith("HIT_NETID=")) {
                r.hitNetId = parseInt(line.substring(10).trim(), -1);
            } else if (line.startsWith("HIT_BASE_NETID=")) {
                r.baseNetId = parseInt(line.substring(15).trim(), -1);
            } else if (line.startsWith("HIT_TARGET_SSID=")) {
                r.targetSsid = dec(line.substring(16).trim());
            } else if (line.startsWith("HIT_TERMINAL=")) {
                r.sawWpsTerminalSuccess = "1".equals(line.substring(13).trim());
            } else if (line.startsWith("HIT_CREDMATCH=")) {
                r.credentialMatchesPin = "1".equals(line.substring(14).trim());
            }
        }
        if (r.status.isEmpty()) r.status = "ERROR";
        return r;
    }

    static Result parseBatchLine(String line) {
        Result r = new Result();
        r.raw = line;
        for (String tok : line.split("\\s+")) {
            int i = tok.indexOf('=');
            if (i <= 0) continue;
            String k = tok.substring(0, i);
            String v = tok.substring(i + 1);
            switch (k) {
                case "PIN": r.pin = v; break;
                case "RESULT": r.status = v; break;
                case "ELAPSED_MS": r.elapsedMs = parseLong(v); break;
                case "ASSOC_COUNT": r.assocCount = (int) parseLong(v); break;
                case "MAX_ASSOC_MS": r.maxAssocMs = parseLong(v); break;
                case "WPS_SESSION": r.wpsSession = "1".equals(v); break;
                case "LOG_KIND": r.logKind = v; break;
                case "M2D_MS": r.m2dToEndMs = parseLong(v); break;
                case "LOCKED": r.apLocked = (int) parseLong(v); break;
                /* 1.9.102：事件流证据（见 WpsEventTap）。 */
                case "EV_READ": r.evReadability = v; break;
                case "EV_M2D": r.evM2D = "1".equals(v); break;
                case "EV_AFTER": r.evAfterM2D = "1".equals(v); break;
                case "EV_TERM": r.evTerminal = "1".equals(v); break;
                case "EV_FAIL": r.evFail = v; break;
                case "PROTO": r.proto = v; break;
                case "H1": r.hash1 = (int) parseLong(v); break;
                case "FAILED": r.protoFailed = parseLong(v) == 1; break;
                case "FMSG": r.protoFailMsg = (int) parseLong(v); break;
                case "FCFG": r.protoFailCfg = (int) parseLong(v); break;
                case "H2": r.hash2 = (int) parseLong(v); break;
                default: break;
            }
        }
        return r;
    }

    static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }
}
