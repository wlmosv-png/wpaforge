package io.github.wlmosv_png.wpaforge.wps;

/**
 * 自带 supplicant 的 {@code -dd} 日志解析（1.9.103）。
 *
 * <h2>它取代了什么</h2>
 * 旧实现靠 {@code logcat -s wpa_supplicant} 找 {@code WPS-M2D}。真机实测本机
 * logcat 里 WPS 相关行数为 <b>0</b>，所以那条路永远是死路。
 * 接管模式自带 supplicant 可以用 {@code -f <file>} 把**完整**协议日志写到文件，
 * 里面有 M1/M2D/M3..M8、E-Hash 校验结论、EAP-FAILURE 原因 —— 这是唯一可信来源。
 *
 * <h2>为什么不用「M2D 之后还有消息」当判据</h2>
 * 那是启发式：M2D 之后出现任何一条消息就算「前缀对」。真机实测两个 AP 都是
 * {@code M2D → ACK → EAP-FAILURE}，这个启发式会给不出结论（也没有 M3 可看）。
 *
 * <p>本类改用 WSC 规范里**唯一的权威判据** —— E-Hash 校验结论：
 * <pre>
 *   WPS: Enrollee proved knowledge of the first half of the device password
 *     → 前 4 位正确（AP 用它自己的 PIN 算出的 E-Hash1 与我们的相同）
 *   WPS: E-Hash1 derived from E-S1 does not match with the pre-committed value
 *     → 前 4 位错误
 *   WPS: Enrollee proved knowledge of the second half ...
 *     → 后 3 位正确
 * </pre>
 * 这比「猜」强一个量级：它是协议内建的单向校验，不可能误判。
 *
 * <h2>early-fail：M2D 后立即中止</h2>
 * 真机实测（Broadcom 系 AP）：收到 M2D 后我方发 ACK，AP 立刻回 EAP-FAILURE，
 * 从不进入 M3/M4。这类 AP <b>不接受外部 PIN 注册</b>。
 * 识别它只需要一次尝试（约 10 秒），而不是傻跑 12000 次 ——
 * 这是本类对用户最直接的价值：<b>十秒告诉他这个 AP 打不了</b>。
 *
 * <p>纯文本解析，无 Android 依赖（{@code WpsProtoLogTest} 逐条钉死）。
 */
public final class WpsProtoLog {

    /** 一次尝试的协议结论。 */
    public enum Verdict {
        /** 还没跑完（日志里没有终局标记）。 */
        RUNNING,
        /** 没收到 M2D —— AP 没进 WPS 配对流程（多半不在配对窗口）。 */
        NO_M2D,
        /**
         * 收到 M2D，但随后 AP 直接 EAP-FAILURE，从未进入 M3/M4。
         *
         * <p>含义：AP 的 WPS 不接受外部 PIN 注册（只接受它自己的按钮/PIN 显示流程）。
         * 继续跑毫无意义 —— 这是最值钱的 early-fail。
         */
        ABORT_AFTER_M2D,
        /** 完整交换后 E-Hash1 不匹配 → 前 4 位错。 */
        PREFIX_WRONG,
        /** E-Hash1 匹配 → 前 4 位正确，继续第 2 阶段。 */
        PREFIX_OK,
        /** E-Hash1 与 E-Hash2 都匹配 → 整条 PIN 正确。 */
        PIN_OK,
        /** 拿到凭据（WPS-SUCCESS / 收到 M8 配置）→ 成功。 */
        SUCCESS,
        /** AP 宣告 WPS 锁定（AP Setup Locked）。 */
        AP_LOCKED,
        /** AP 明确拒绝（WPS-FAIL，带 config_error）。 */
        WPS_FAIL,
        /** 日志里出现 EAP-FAILURE 但没有任何 WPS 消息（通道/关联问题）。 */
        EAP_FAIL_NO_WPS,
        /** 其他未归类。 */
        UNKNOWN
    }

    /** 解析结果。 */
    public static final class Result {
        public Verdict verdict = Verdict.RUNNING;
        /** 是否见过 M2D。 */
        public boolean sawM2D;
        /** AP 是否进入过 M3/M4（前缀校验需要它）。 */
        public boolean sawMessageExchange;
        /** E-Hash1 校验结论：+1 匹配 / -1 不匹配 / 0 未做。 */
        public int hash1 = 0;
        /** E-Hash2 校验结论。 */
        public int hash2 = 0;
        /** 是否见过 EAP-FAILURE。 */
        public boolean sawEapFailure;
        /** 本次会话是否已明确失败（WPS-FAIL 或 EAP-Failure）。
         *
         * <p>与 {@link #hash1} 正交：真实日志里存在「E-Hash1 通过（前 4 位对）
         * 但整条 PIN 仍被判错」的情况（实测 config_error=18），
         * 界面必须能同时表达这两件事。 */
        public boolean failed;
        /**
         * PIN 到底被校验过没有。
         *
         * <p>WPS 的 PIN 校验发生在 M3/M5（用 E-Hash1/E-Hash2 证明）。
         * 一次会话里连 E-Hash 都没出现过，说明 AP 从头到尾**没有校验过 PIN** ——
         * 「PIN 被拒」实际与 PIN 无关，换任何 PIN 结果都一样（Honor HLB-600 实测如此）。
         */
        public boolean pinEvaluated;
        /** WPS-FAIL 的 msg / config_error（-1 = 没解析到）。 */
        public int failMsg = -1;
        public int failConfigError = -1;
        /** 见过 M8 或 WPS-SUCCESS。 */
        public boolean sawTerminal;
        /** 见过 AP SETUP LOCKED。 */
        public boolean sawApLocked;
        /** 剪裁过的原文片段（诊断用，不含凭据）。 */
        public String excerpt = "";

        /** 这次尝试是否已经可以收工（不需要再等窗口）。 */
        public boolean terminal() {
            switch (verdict) {
                case RUNNING:
                    return false;
                default:
                    return true;
            }
        }

        /** 是否值得继续跑（用于决定要不要换下一个候选）。 */
        public boolean continueAllowed() {
            return verdict != Verdict.ABORT_AFTER_M2D
                    && verdict != Verdict.AP_LOCKED
                    && verdict != Verdict.PIN_OK
                    && verdict != Verdict.SUCCESS
                    && verdict != Verdict.NO_M2D;
        }

        @Override
        public String toString() {
            return "Verdict{" + verdict + " m2d=" + sawM2D + " exch=" + sawMessageExchange
                    + " h1=" + hash1 + " h2=" + hash2 + " fail=" + failMsg + "/" + failConfigError + "}";
        }
    }

    /** 关键证据行（按顺序判定，命中即退出主扫描）。 */
    static final String K_M2D = "WPS: Received M2D";
    static final String K_M2D_EVT = "WPS-M2D";
    static final String K_M1 = "WPS: Received M1";
    static final String K_M3 = "WPS: Received M3";
    static final String K_M4 = "WPS: Received M4";
    static final String K_M5 = "WPS: Received M5";
    static final String K_M6 = "WPS: Received M6";
    static final String K_M7 = "WPS: Received M7";
    static final String K_M8 = "WPS: Received M8";
    static final String K_SUCCESS = "WPS-SUCCESS";
    static final String K_CRED = "WPS-CRED-RECEIVED";
    /**
     * 前缀 / 整条 PIN 正确。
     *
     * <p><b>必须用「角色无关」的子串。</b>这两个字符串在同一套 WSC 里因角色不同而不同：
     * <ul>
     *   <li>registrar 侧（hostapd 作 AP）打印 {@code Enrollee proved knowledge of the first half}；</li>
     *   <li>enrollee 侧（本 app 的 wpa_supplicant 用 WPS_PIN 打 AP）打印
     *       {@code Registrar proved knowledge of the first half}。</li>
     * </ul>
     *
     * <p>1.9.106 之前只认前者，而 app 打 AP 时永远是后者 —— 于是 {@code hash1/hash2}
     * 在真机上永远为 0，「前 4 位正确 / PIN 完整正确」这两个结论从来没被触发过。
     * 这是用真实 WSC 会话日志（{@code WpsRealLogTest}）才暴露出来的。
     */
    static final String K_H1_OK = "proved knowledge of the first half";
    static final String K_H2_OK = "proved knowledge of the second half";
    /** 前缀错误。 */
    static final String K_H1_BAD = "E-Hash1 derived from E-S1 does not match";
    static final String K_H2_BAD = "E-Hash2 derived from E-S2 does not match";
    static final String K_AP_LOCKED = "WPS-AP-SETUP-LOCKED";
    static final String K_AP_LOCKED2 = "AP Setup Locked";
    static final String K_EAP_FAIL = "EAP-FAILURE";
    static final String K_EAP_FAIL2 = "Received EAP-Failure";
    static final String K_WPS_FAIL = "WPS-FAIL";

    private WpsProtoLog() {}

    /**
     * 解析一段 {@code -dd} 日志。
     *
     * @param log 日志全文（可为 null / 空）
     */
    public static Result parse(String log) {
        Result r = new Result();
        if (log == null || log.isEmpty()) return r;

        StringBuilder ex = new StringBuilder();
        for (String raw : log.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;

            if (line.contains(K_M2D) || line.contains(K_M2D_EVT)) r.sawM2D = true;
            if (line.contains(K_M1) || line.contains(K_M3) || line.contains(K_M4)
                    || line.contains(K_M5) || line.contains(K_M6)
                    || line.contains(K_M7) || line.contains(K_M8)) {
                r.sawMessageExchange = true;
            }
            if (line.contains(K_H1_OK)) r.hash1 = 1;
            if (line.contains(K_H1_BAD)) r.hash1 = -1;
            if (line.contains(K_H2_OK)) r.hash2 = 1;
            if (line.contains(K_H2_BAD)) r.hash2 = -1;
            if (line.contains(K_SUCCESS) || line.contains(K_CRED) || line.contains(K_M8)) {
                r.sawTerminal = true;
            }
            if (line.contains(K_AP_LOCKED) || line.contains(K_AP_LOCKED2)) r.sawApLocked = true;
            if (line.contains(K_EAP_FAIL) || line.contains(K_EAP_FAIL2)) {
                r.sawEapFailure = true;
                r.failed = true;
            }
            if (line.contains(K_WPS_FAIL)) {
                r.failed = true;
                int m = intField(line, "msg=");
                int c = intField(line, "config_error=");
                if (m >= 0) r.failMsg = m;
                if (c >= 0) r.failConfigError = c;
            }
            // 诊断摘录：只留 WPS / EAP 相关行，最多 1200 字
            if (ex.length() < 1200
                    && (line.contains("WPS") || line.contains("EAP-FAIL"))) {
                if (ex.length() > 0) ex.append(" | ");
                ex.append(line.length() > 160 ? line.substring(0, 160) + "…" : line);
            }
        }
        r.excerpt = ex.toString();
        r.pinEvaluated = r.hash1 != 0 || r.hash2 != 0;
        r.verdict = decide(r);
        return r;
    }

    /**
     * 结论判定（**纯函数**，与解析分离，便于逐条钉死）。
     *
     * <p>顺序即优先级：终局 · 锁定 · E-Hash · early-fail · 无 M2D · 进行中。
     */
    static Verdict decide(Result r) {
        if (r == null) return Verdict.UNKNOWN;
        if (r.sawTerminal) return Verdict.SUCCESS;
        if (r.sawApLocked) return Verdict.AP_LOCKED;
        if (r.hash1 > 0 && r.hash2 > 0) return Verdict.PIN_OK;
        if (r.hash1 > 0) return Verdict.PREFIX_OK;
        if (r.hash1 < 0) return Verdict.PREFIX_WRONG;
        /* 没拿到 E-Hash 结论时的廉价判据：
         * M2D 有、交换没起来、并且已经 EAP-FAILURE → AP 不接受外部 PIN。
         * 这正是真机两个 AP 的表现，必须快速收工而不是等满窗口。 */
        if (r.sawM2D && !r.sawMessageExchange && r.sawEapFailure) {
            return Verdict.ABORT_AFTER_M2D;
        }
        if (!r.sawM2D) {
            if (r.sawEapFailure) return Verdict.EAP_FAIL_NO_WPS;
            return r.sawMessageExchange ? Verdict.UNKNOWN : Verdict.NO_M2D;
        }
        if (r.sawEapFailure) return Verdict.ABORT_AFTER_M2D;
        return Verdict.RUNNING;
    }

    /** 从 {@code key=123} 取整数；取不到返回 -1。 */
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
     * 给用户的结论文案（双语）。
     *
     * <p>原则：**说事实，不说推测**。ABORT_AFTER_M2D 明确说「这个 AP 不接受」，
     * 而不是含糊的「失败」—— 用户据此就知道不用再等了。
     */
    public static String verdictText(Verdict v, boolean zh) {
        if (v == null) return zh ? "未知" : "unknown";
        switch (v) {
            case RUNNING:
                return zh ? "进行中（还没有终局证据）" : "running (no terminal evidence yet)";
            case NO_M2D:
                return zh ? "AP 没有进入 WPS 配对（多半不在配对窗口，或已关闭 WPS）"
                          : "AP never entered WPS pairing (not in pairing window / WPS off)";
            case ABORT_AFTER_M2D:
                return zh ? "该 AP 不做 PIN 注册：收到 M2D 后直接中止（全程无 M3/M5，PIN 未被校验）"
                          : "this AP does not do PIN enrolment: aborts right after M2D "
                                  + "(no M3/M5 at all, so the PIN was never checked)";
            case PREFIX_WRONG:
                return zh ? "前 4 位错误（E-Hash1 校验不匹配）" : "first 4 digits wrong (E-Hash1 mismatch)";
            case PREFIX_OK:
                /* 1.9.106：折半攻击已移除，这里不再承诺「继续后 3 位」；
                 * 而且真实日志里 E-Hash1 通过、整条 PIN 仍会被 AP 判错
                 *（实测 config_error=18），所以只陈述「前 4 位对」这一事实。 */
                return zh ? "前 4 位正确（E-Hash1 校验通过）"
                          : "first 4 digits correct (E-Hash1 verified)";
            case PIN_OK:
                return zh ? "PIN 完整正确（E-Hash1/2 均通过）" : "full PIN correct (both E-Hashes verified)";
            case SUCCESS:
                return zh ? "成功：已拿到凭据" : "success: credentials received";
            case AP_LOCKED:
                return zh ? "该 AP 的 WPS 已锁定（AP Setup Locked），需要等它解锁"
                          : "AP WPS is locked (AP Setup Locked) - wait for it to unlock";
            case WPS_FAIL:
                return zh ? "AP 明确拒绝（WPS-FAIL）" : "AP rejected explicitly (WPS-FAIL)";
            case EAP_FAIL_NO_WPS:
                return zh ? "关联后 EAP 失败，但没有 WPS 消息（通道/兼容问题）"
                          : "EAP failed after association with no WPS messages";
            default:
                return zh ? "未归类（请看协议摘录）" : "unclassified (see protocol excerpt)";
        }
    }
}
