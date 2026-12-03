package io.github.wlmosv_png.wpaforge.wps;

/**
 * WPS 命中判定：把「一次尝试观察到的原始事实」映射成「结论 + 证据事实位」。
 *
 * <h3>为什么要把判定抽出来</h3>
 * 修复前的判定只有一行：
 * <pre>
 *   curId != baseId &amp;&amp; "COMPLETED".equals(state) &amp;&amp; !"WPS".equals(keyMgmt)
 * </pre>
 * 同一帧里明明取到了 {@code ssid}，却从不比较；{@code ip_address} 也不看。
 * 后果是：手机在这段时间里连上**任何别的网络**（回连家里的 WiFi、framework 自动切换、
 * 另一频段上的旧配置），都会满足这个不等式，然后被记成「目标 PIN 命中」，
 * 并且把你当时正在试的那条 PIN 当成命中 PIN —— 用户拿这条 PIN 去连目标，连不上。
 *
 * <h3>四种事实必须分开（本类存在的全部理由）</h3>
 * <ul>
 *   <li>{@link #F_PROTOCOL}：AP 在协议层接受了这个 PIN（WPS 交换完成、凭据交付）；</li>
 *   <li>{@link #F_CREDENTIAL}：凭据已落进系统网络配置（出现了新的 netId 且已连上）；</li>
 *   <li>{@link #F_STORED}：该配置已持久化（App 侧只能由「新 netId」间接推断）；</li>
 *   <li>{@link #F_ONLINE}：此刻真的联网（IP 有效）。</li>
 * </ul>
 * 这四件事**互不推导**：DHCP 失败（没有 IP）不等于 PIN 错，也不等于凭据没交付；
 * 反过来「有 IP」也不证明这是本次 PIN 换来的。修复前把它们压成了一个布尔。
 *
 * <h3>结论等级与允许产生的行为</h3>
 * <table border="1">
 *   <tr><th>结论</th><th>条件</th><th>允许做什么</th></tr>
 *   <tr><td>{@code HIT_CONFIRMED}</td><td>状态成立 + 归属成立 + 本次与目标做过 WPS 会话 + 二次确认未失败</td>
 *       <td>可判「已命中」，可停止任务，可写历史命中</td></tr>
 *   <tr><td>{@code HIT_UNVERIFIED}</td><td>状态像成功，但归属或确认不齐</td>
 *       <td><b>只能记「疑似」</b>；不得判命中、不得停止、不得写历史命中</td></tr>
 *   <tr><td>{@code NOT_TARGET}</td><td>连接明确指向别的网络</td>
 *       <td>这条连接与本次 PIN 无关，必须丢弃；<b>不得</b>当命中，也不得判本次 PIN 失败</td></tr>
 *   <tr><td>{@code NO_HIT}</td><td>其余</td><td>继续跑</td></tr>
 * </table>
 *
 * <p>{@code ip_address} 为空 <b>不降级</b>为 UNVERIFIED —— 那只是「还没拿到 IP」这个事实，
 * 由 {@link #F_ONLINE} 单独记录。反过来，{@code ip} 非空也<b>不能</b>作为命中的唯一条件。
 *
 * <p>纯逻辑，不碰 Android API，可离线测试。
 */
public final class WpsHitJudge {

    private WpsHitJudge() {
    }

    // ---------------- 结论 ----------------

    /** 协议确认 + 目标归属成立 → 可以判「已命中」。 */
    public static final String C_CONFIRMED = "HIT_CONFIRMED";
    /** 像成功但证据不齐 → 只能记「疑似」，不得判命中。 */
    public static final String C_UNVERIFIED = "HIT_UNVERIFIED";
    /** 明确连到别的网络 → 这条连接不能归因给本次 PIN。 */
    public static final String C_NOT_TARGET = "NOT_TARGET";
    /** 不是命中。 */
    public static final String C_NO_HIT = "NO_HIT";

    /** 全部结论（供遍历/自检用）。 */
    public static final String[] ALL_CONCLUSIONS = {
            C_CONFIRMED, C_UNVERIFIED, C_NOT_TARGET, C_NO_HIT};

    /** 只有这个结论允许被渲染成「已命中」。 */
    public static boolean isHit(String verdict) {
        return C_CONFIRMED.equals(verdict);
    }

    /** 结论是否属于「必须保留为不确定」的档（不得强行归类成命中或失败）。 */
    public static boolean isUncertain(String verdict) {
        return C_UNVERIFIED.equals(verdict);
    }

    // ---------------- 复核三态（P0-2） ----------------
    /** 明确复核成功：复核时仍 COMPLETED 且非 WPS。 */
    public static final int CONFIRM_PASS = 1;
    /** 明确复核失败：复核时已断开 / 仍在 WPS。 */
    public static final int CONFIRM_FAIL = 0;
    /** 复核未知：读取失败、超时、系统繁忙 —— **不等于 PASS**，也不抹除此前的独立事实。 */
    public static final int CONFIRM_UNKNOWN = -1;

    /** 复核值 → 三态名（供日志/文案，避免把 -1 说成「通过」）。 */
    public static String confirmState(int confirm) {
        if (confirm == CONFIRM_PASS) return "PASS";
        if (confirm == CONFIRM_FAIL) return "FAIL";
        return "UNKNOWN";
    }

    /**
     * 协议终局成功（M8 / WPS-SUCCESS）是否可被可靠确认。
     *
     * <p>当前 supplicant 控制接口不提供该事件，本实现**不伪造**：恒返回 false，
     * 使 {@link #F_WPS_TERMINAL_SUCCESS} 永不产生，{@link #level} 因此最多到「待验证」。
     * 一旦将来接入真实事件源，只需改这一处。
     */
    public static boolean terminalSuccessKnown(In in) {
        /* 2026-12-03：从「恒 false」改为读真实观测。
         *
         * 修复前这里是死值，导致 F_WPS_TERMINAL_SUCCESS 永不产生、
         * level() 永远停在「待验证」，L_CONFIRMED 成为死代码。
         *
         * 现在的依据是 WpsHelper 在命中帧处采集的 supplicant 日志：
         * 只有真的出现 WPS-SUCCESS / WPS-M8 才算。仍然不伪造 ——
         * 读不到就返回 false，等级保持「待验证」。 */
        return in != null && in.sawWpsTerminalSuccess;
    }

    // ---------------- 事实位 ----------------

    // 2026-11-08（P0-1 证据分层整改）：把「观察到的 WPS 会话」与「协议终局成功」彻底分开。
    // 旧代码把二者压进一个 F_PROTOCOL 事实位，读起来像「协议成功」，实际只证明
    // 「见过 km=WPS 关联 + 归属成立 + 复核通过」—— 这正是任务书点名要拆开的地方。

    /** ① 只证明：本次观察到 WPS 相关关联过程（km=WPS）。不代表任何成功。 */
    public static final String F_WPS_SESSION_OBSERVED = "WPS_SESSION_OBSERVED";
    /** ② 只证明：该 WPS 会话归属到**目标**（BSSID 对上，且未在别处看到会话）。 */
    public static final String F_TARGET_SESSION_ATTRIBUTED = "TARGET_SESSION_ATTRIBUTED";
    /**
     * ③ 只证明：协议流程到达真正的成功终局（M8 / WPS-SUCCESS）。
     *
     * <p><b>当前 supplicant 控制接口不提供该事件的可靠读取</b>（本实现不解析
     * M8/WPS-SUCCESS），因此该事实**恒不产生** —— 这是诚实的「UNKNOWN」，
     * 不是「已成功」。任何把 ①② 当成 ③ 的行为都视为缺陷。
     */
    public static final String F_WPS_TERMINAL_SUCCESS = "WPS_TERMINAL_SUCCESS";
    /** ④ 只证明：出现了一个新的网络配置（netId 变化 + 已连上）。不代表由本次任务创建。 */
    public static final String F_CREDENTIAL_CONFIG_CREATED = "CREDENTIAL_CONFIG_CREATED";
    /** ⑤ 只证明：当前连接**归属到目标**且已建立（跟随 confirm 三态）。 */
    public static final String F_TARGET_CONNECTION_CONFIRMED = "TARGET_CONNECTION_CONFIRMED";

    /** 事实：复核状态未知（读不到 ≠ 成功，也 ≠ 失败）。P0-2。 */
    public static final String F_CONFIRM_UNKNOWN = "CONFIRM_UNKNOWN";

    // ---- 旧常量（向后兼容别名）：语义已收敛到上面的诚实分层，不再自称「协议成功」----
    /** @deprecated 用 {@link #F_TARGET_SESSION_ATTRIBUTED}；旧名 PROTOCOL 会误导为「协议成功」。 */
    @Deprecated
    public static final String F_PROTOCOL = F_TARGET_SESSION_ATTRIBUTED;
    /** @deprecated 用 {@link #F_CREDENTIAL_CONFIG_CREATED}。 */
    @Deprecated
    public static final String F_CREDENTIAL = F_CREDENTIAL_CONFIG_CREATED;
    /** 事实：该配置已持久化（由「新 netId」间接推断，无法直接证实）。 */
    public static final String F_STORED = "STORED";
    /** 事实：此刻真的联网（IP 有效）。 */
    public static final String F_ONLINE = "ONLINE";

    // ---------------- 输入 ----------------

    /** 一次观察到的原始事实（全部来自**同一个** STATUS 帧，外加 600ms 复核）。 */
    public static final class In {
        /** 目标 BSSID（小写十六进制，带冒号）。 */
        public String targetBssid = "";
        /** 目标 SSID；未知时留空（手动添加目标时可能未知）。 */
        public String targetSsid = "";
        /** 发 WPS_PIN 之前的 supplicant netId；-1 = 读失败。 */
        public int baseId = -1;
        /** 当前帧的 supplicant netId；-1 = 读失败。 */
        public int curId = -1;
        /** 同一帧的 wpa_state。 */
        public String state = "";
        /** 同一帧的 key_mgmt。 */
        public String keyMgmt = "";
        /** 同一帧的 bssid（当前连着的 AP）。 */
        public String connBssid = "";
        /** 同一帧的 ssid（当前连着的网络名）。 */
        public String connSsid = "";
        /** 同一帧的 ip_address。 */
        public String connIp = "";
        /** 600ms 后复核：1 = 仍 COMPLETED 且非 WPS；0 = 已掉；-1 = 没取到。 */
        public int confirm = -1;
        /** 本次尝试里有没有看到「与**目标**建立 km=WPS 关联」。 */
        public boolean sawTargetWpsSession;
        /** 本次尝试里只在**别的** BSSID 上见过 WPS 会话。 */
        public boolean sawWpsSessionElsewhere;
        /**
         * supplicant 日志里**真的**出现了 WPS-SUCCESS / WPS-M8（2026-12-03）。
         *
         * <p>false 只表示「没读到」，不表示「没发生」—— logcat 在部分 ROM /
         * SELinux 策略下读不到 supplicant tag。因此它只能**升级**可信等级，
         * 不能用于降级或判失败。
         */
        public boolean sawWpsTerminalSuccess;
        /** 已保存口令恰好等于本次 PIN（DIRECT 级证据，2026-12-03）。 */
        public boolean credentialMatchesPin;

        public In() {
        }

        /** 便捷构造：只给核心字段（测试与调用方少写样板）。 */
        public In(String targetBssid, String targetSsid, int baseId, int curId,
                  String state, String keyMgmt) {
            this.targetBssid = targetBssid == null ? "" : targetBssid;
            this.targetSsid = targetSsid == null ? "" : targetSsid;
            this.baseId = baseId;
            this.curId = curId;
            this.state = state == null ? "" : state;
            this.keyMgmt = keyMgmt == null ? "" : keyMgmt;
        }
    }

    // ---------------- 判定 ----------------

    /**
     * 判定本次观察是什么。
     *
     * <p>规则顺序（每一步都必须可解释，出错时能直接读到是哪一条拦下的）：
     * <ol>
     *   <li>任一侧 netId 无效（&lt; 0）→ {@code NO_HIT}（判不了，不许当成功）；</li>
     *   <li>状态不是 COMPLETED、或 key_mgmt 仍是 WPS → {@code NO_HIT}；</li>
     *   <li>netId 与基线相同 → {@code NO_HIT}（没有任何变化）；</li>
     *   <li>归属冲突（SSID 已知且不一致，或 SSID 未知而 BSSID 不一致）→ {@code NOT_TARGET}；</li>
     *   <li>归属缺失（BSSID 与 SSID 都读不到、也没一项能对上）→ {@code HIT_UNVERIFIED}；</li>
     *   <li>本次没在目标上见过 WPS 会话（或只在别的 BSSID 上见过）→ {@code HIT_UNVERIFIED}；</li>
     *   <li>600ms 复核明确失败（confirm == 0）→ {@code HIT_UNVERIFIED}；</li>
     *   <li>以上都过 → {@code HIT_CONFIRMED}。</li>
     * </ol>
     *
     * <p>注意第 4 步的取向：<b>SSID 优先、BSSID 兜底</b>。同一个 SSID 的多个 BSSID
     * 属于同一张网，从 {@code ...2b} 漫游到 {@code ...2c} 不应该被判成「不是目标」。
     */
    public static String judge(In in) {
        if (in == null) return C_NO_HIT;
        if (in.baseId < 0 || in.curId < 0) return C_NO_HIT;
        if (!"COMPLETED".equals(in.state)) return C_NO_HIT;
        if ("WPS".equals(in.keyMgmt)) return C_NO_HIT;
        if (in.curId == in.baseId) return C_NO_HIT;

        boolean haveTargetSsid = !isBlank(in.targetSsid);
        boolean haveConnSsid = !isBlank(in.connSsid);
        boolean haveConnBssid = !isBlank(in.connBssid);
        boolean haveTargetBssid = !isBlank(in.targetBssid);

        boolean ssidMatch = logicalIdentityMatches(in);     // 逻辑身份（按 SSID）
        boolean bssidMatch = physicalIdentityMatches(in);   // 物理身份（按 BSSID）

        /* ④ 归属冲突。
         *
         * 2026-12-03 独立对抗审计修复（攻击 ③）：
         * 原逻辑是「SSID 匹配就放行，BSSID 不符也当漫游」——
         * 对普通联网是对的（同一张网多个 AP 漫游），
         * **但对 WPS 是错的**：PIN 是发给某一台具体 AP 的，
         * 在 B 台上被接受不能证明 A 台的 PIN 正确。
         *
         * 攻击复现：目标 a4:2b:…:33，helper 连到了 ff:ff:…:ff，
         * 只因 SSID 同为 TARGET-AP 就被判命中。
         *
         * 现在：**双方 BSSID 都已知时必须一致**；
         * 只要不一致就 NOT_TARGET，不再用 SSID 兜底放行。
         * BSSID 读不到时才退回 SSID 判定（那是「归属无法证实」，
         * 后面会判 UNVERIFIED 而不是命中）。 */
        if (haveConnSsid && haveTargetSsid && !ssidMatch) return C_NOT_TARGET;
        if (!haveConnSsid && haveConnBssid && haveTargetBssid && !bssidMatch) {
            return C_NOT_TARGET;
        }
        /* 2026-12-03 独立对抗审计（攻击 ③）：
         * **同 SSID 但 BSSID 不同 → UNVERIFIED，不是命中。**
         *
         * 旧逻辑把这种情况当「漫游」直接放行（见下方历史注释）。
         * 对「手机连上同一张网」这个目标是对的，但对 WPS 是错的：
         * PIN 是发给某一台具体 AP 的，在 B 台被接受不能证明 A 台的 PIN 正确。
         *
         * 但它也不是 NOT_TARGET —— 同一张网的另一个 AP 仍然是「目标网络」。
         * 所以正确的档位是 UNVERIFIED：观察到相关事件，但无法证明
         * 「本次 PIN 被目标 BSSID 接受」。
         *
         * 攻击复现：目标 a4:2b:…:33，helper 连到 a4:2b:…:2c（同 SSID），
         * 旧逻辑判 HIT；现在判 UNVERIFIED。 */
        if (haveConnBssid && haveTargetBssid && !bssidMatch) return C_UNVERIFIED;

        // ⑤ 归属缺失：连自己连到哪个网都读不出来，就不能把结论抬成命中
        if (!ssidMatch && !bssidMatch) return C_UNVERIFIED;

        // ⑥ 本次要有「跟目标做过 WPS 会话」这件事作陪
        if (!in.sawTargetWpsSession || in.sawWpsSessionElsewhere) return C_UNVERIFIED;

        // ⑦ 600ms 复核（三态：只有明确 FAIL 才降级；UNKNOWN 不降级也不抬升）
        if (in.confirm == CONFIRM_FAIL) return C_UNVERIFIED;

        /* ⑧ 2026-12-03 独立对抗审计修复：**两条硬证据必须是 CONFIRMED 的前提**。
         *
         * 攻击复现（WpsAdversarialAuditTest ①②）：
         *   helper 报 CONFIRMED，但 CRED=0 / TERM=0 —— 仍然判 HIT。
         * 原因：judge() 此前完全不看这两项，它们只在 level() 的
         * missingEvidence 里出现（那只是「可信等级」展示，不影响命中判定）。
         *
         * 后果：只要 helper 把 VERDICT 写成 HIT_CONFIRMED，即使它自己
         * 明确回传「没有凭据证据」「没有协议终局」，App 也会认。
         *
         * 现在把两者提升为**命中的必要条件**：
         *   · sawWpsTerminalSuccess —— 协议层确实收到了 WPS-SUCCESS/M8；
         *   · credentialMatchesPin —— 系统里读到的口令恰好是本次 PIN。
         * 任一缺失 → UNVERIFIED（保留为待验证，不判命中）。
         *
         * 注意：这两项仍由 helper 采集（App 无 root 读不到 WifiConfigStore），
         * 所以本修复解决的是「helper 自相矛盾时 App 仍照单全收」，
         * 而不是「helper 被完全替换」。后者见报告「仍无法证明」。 */
        if (!in.sawWpsTerminalSuccess) return C_UNVERIFIED;
        if (!in.credentialMatchesPin) return C_UNVERIFIED;

        return C_CONFIRMED;
    }

    // ---------------- 身份分离与因果（P0-4） ----------------

    /**
     * 逻辑网络身份是否一致（按 **SSID** 判定）。
     *
     * <p>SSID 相同只能证明「同一个名字」，**不能证明是同一个物理 AP** ——
     * 同名 SSID 可以存在于不同路由器 / 不同 BSSID / 不同频段。
     */
    public static boolean logicalIdentityMatches(In in) {
        if (in == null) return false;
        if (isBlank(in.targetSsid) || isBlank(in.connSsid)) return false;
        return in.connSsid.equals(in.targetSsid);
    }

    /**
     * 物理 AP 身份是否一致（按 **BSSID** 判定，忽略大小写）。
     *
     * <p>只有 BSSID 逐字相同才能证明「同一个物理 AP」。
     */
    public static boolean physicalIdentityMatches(In in) {
        if (in == null) return false;
        if (isBlank(in.targetBssid) || isBlank(in.connBssid)) return false;
        return in.connBssid.equalsIgnoreCase(in.targetBssid);
    }

    /**
     * 新配置能否被证明「由本次任务创建」。
     *
     * <p>仅有「netId 变化」**不足以**证明因果关系：可能是上一次任务、旧配置重新启用、
     * 系统自动切换、其他并发网络操作。当前实现没有「任务前后配置快照 + 任务 ID + 目标标识
     * + 事件时间线」的联合证据，因此**恒返回 false** —— 结论保留为未验证，
     * 绝不把「ID 变了」当成「我建的」。
     */
    public static boolean causalityProven(In in) {
        return false;
    }

    /**
     * 本帧可确认的事实位（逗号分隔，可能为空串）。与结论互相独立：
     * 一条 {@code NOT_TARGET} 的连接可能仍有 {@code ONLINE} 事实。
     */
    public static String facts(In in) {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        boolean attributed = attributed(in);
        boolean connected = "COMPLETED".equals(in.state) && !"WPS".equals(in.keyMgmt)
                && in.curId >= 0 && in.baseId >= 0 && in.curId != in.baseId;

        // ① 观察到 WPS 会话（不代表成功）
        if (in.sawTargetWpsSession || in.sawWpsSessionElsewhere) {
            add(sb, F_WPS_SESSION_OBSERVED);
        }
        // ② 会话归属到目标（不代表协议终局；也不代表成功）
        if (connected && attributed && in.sawTargetWpsSession && in.confirm != CONFIRM_FAIL) {
            add(sb, F_TARGET_SESSION_ATTRIBUTED);
        }
        // ③ 协议终局成功：当前接口读不到 → 恒不产生（诚实 UNKNOWN）
        if (terminalSuccessKnown(in)) {
            add(sb, F_WPS_TERMINAL_SUCCESS);
        }
        // ④ 新配置出现（不代表由本次任务创建 → 见 causalityProven）
        if (connected && attributed) {
            add(sb, F_CREDENTIAL_CONFIG_CREATED);
            add(sb, F_STORED);
        }
        // ⑤ 目标连接已确认（跟随 confirm 三态；UNKNOWN 不算 PASS）
        if (connected && attributed && in.confirm == CONFIRM_PASS) {
            add(sb, F_TARGET_CONNECTION_CONFIRMED);
        }
        // 复核状态未知：独立事实，不抹除上面任何一条
        if (in.confirm == CONFIRM_UNKNOWN) add(sb, F_CONFIRM_UNKNOWN);
        if (hasValidIp(in.connIp)) add(sb, F_ONLINE);
        return sb.toString();
    }

    /** 事实位串里是否包含某一项。 */
    public static boolean hasFact(String facts, String fact) {
        if (facts == null || fact == null || fact.isEmpty()) return false;
        for (String f : facts.split(",")) {
            if (fact.equals(f.trim())) return true;
        }
        return false;
    }

    /** IP 是否可用（非空、有小数点、且不是 0.0.0.0）。 */
    public static boolean hasValidIp(String ip) {
        if (isBlank(ip)) return false;
        String v = ip.trim();
        if (!v.contains(".")) return false;
        if ("0.0.0.0".equals(v)) return false;
        return true;
    }

    /** 归属是否成立（SSID 或 BSSID 至少一项对上，且无冲突）。 */
    public static boolean attributed(In in) {
        if (in == null) return false;
        boolean haveTargetSsid = !isBlank(in.targetSsid);
        boolean haveConnSsid = !isBlank(in.connSsid);
        boolean haveConnBssid = !isBlank(in.connBssid);
        if (haveTargetSsid && haveConnSsid) return in.connSsid.equals(in.targetSsid);
        if (haveConnBssid && !isBlank(in.targetBssid)) {
            return in.connBssid.equalsIgnoreCase(in.targetBssid);
        }
        return false;
    }

    // ---------------- 展示 ----------------

    /** 结论 → 人话（双语）。 */
    public static String text(String verdict, boolean zh) {
        if (C_CONFIRMED.equals(verdict)) {
            return zh ? "命中（协议确认 + 目标归属成立）"
                      : "HIT (protocol confirmed, attributed to target)";
        }
        if (C_UNVERIFIED.equals(verdict)) {
            return zh ? "疑似命中（证据不足，已记录，不判命中）"
                      : "SUSPECT (insufficient evidence - recorded, not a hit)";
        }
        if (C_NOT_TARGET.equals(verdict)) {
            return zh ? "连上的是别的网络（与本 PIN 无关）"
                      : "connected to another network (unrelated)";
        }
        return zh ? "未命中" : "no hit";
    }

    /** 为什么是这个结论（排查用，一行）。 */
    public static String why(In in, boolean zh) {
        if (in == null) return zh ? "无数据" : "no data";
        if (in.baseId < 0 || in.curId < 0) {
            return zh ? "netId 读不到（不可判定）" : "netId unreadable";
        }
        if (!"COMPLETED".equals(in.state)) {
            return zh ? ("状态不是 COMPLETED（" + in.state + "）") : ("state=" + in.state);
        }
        if ("WPS".equals(in.keyMgmt)) {
            return zh ? "仍在 WPS 会话中" : "still in WPS session";
        }
        if (in.curId == in.baseId) {
            return zh ? "netId 与基线相同（没有新配置）" : "netId unchanged";
        }
        if (C_NOT_TARGET.equals(judge(in))) {
            return zh ? ("连到了 " + in.connSsid + " / " + in.connBssid + "，不是目标")
                      : ("connected to " + in.connSsid + " / " + in.connBssid + ", not target");
        }
        if (!attributed(in)) {
            return zh ? "读不到当前连接的 SSID/BSSID（归属无法证实）"
                      : "connected SSID/BSSID unreadable";
        }
        if (!in.sawTargetWpsSession || in.sawWpsSessionElsewhere) {
            return zh ? "本次没在目标上看到 WPS 会话" : "no WPS session seen on target";
        }
        if (in.confirm == CONFIRM_FAIL) {
            return zh ? "600ms 后连接已掉（未稳定）" : "dropped within 600ms";
        }
        if (in.confirm == CONFIRM_UNKNOWN) {
            return zh ? "复核状态未知（未读到 ≠ 已通过）；协议终局未验证"
                      : "confirm UNKNOWN (not read != passed); terminal unverified";
        }
        return zh ? "归属+会话+复核成立；协议终局仍未经确认" 
                  : "attributed + session + confirm; terminal still unconfirmed";
    }

    /** 证据明细（一行，落到历史与日志里）。 */
    public static String detail(In in) {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("base=").append(in.baseId).append(" id=").append(in.curId);
        sb.append(" state=").append(in.state).append(" km=").append(in.keyMgmt);
        sb.append(" connSsid=").append(in.connSsid).append(" connBssid=").append(in.connBssid);
        sb.append(" ip=").append(in.connIp).append(" confirm=").append(in.confirm);
        sb.append(" wpsSession=").append(in.sawTargetWpsSession ? 1 : 0);
        String f = facts(in);
        sb.append(" facts=").append(f.isEmpty() ? "-" : f);
        return sb.toString();
    }

    // ---------------- 可信等级（供命中详情页三级展示） ----------------

    /* ══════════════════════════════════════════════════════════════════
     * 可信等级（2026-12-03 可信边界整改）
     *
     * <h3>为什么要拆成五级</h3>
     * 旧实现只有「已确认 / 待验证 / 未确认」三档，而「已确认」在真机上
     * 其实**无法被证明**：App 进程没有 root，读不到 WifiConfigStore，
     * 也读不到 supplicant 日志。所谓「协议终局」与「凭据匹配」，
     * 两项证据**全部由 root helper 采集并回传**。
     *
     * 也就是说：App 侧做的一切只是「检查 helper 自述是否自洽」，
     * 不是「独立验证」。把这种结果叫「已确认」，是把 helper 的自报
     * 包装成了客观事实。
     *
     * <h3>五级的含义</h3>
     * <ol>
     *   <li>{@link #L_HELPER_REPORTED} —— helper 说成功，App 没做任何校验；</li>
     *   <li>{@link #L_APP_CONSISTENT} —— helper 说成功，且 App 复核自洽
     *       （归属/会话/复核/凭据/终局五项都对得上）。
     *       <b>仍然只是「helper 自述自洽」，不是独立证据。</b></li>
     *   <li>{@link #L_CREDENTIAL_MATCHED} —— 系统配置里读到的口令等于本次 PIN。
     *       但该读取也由 helper 完成，且只能按 SSID 匹配，
     *       无法归属到具体 BSSID。</li>
     *   <li>{@link #L_PROTOCOL_OBSERVED} —— 日志里出现 WPS-SUCCESS / M8。
     *       同样由 helper 读日志得到，且日志无 PIN 字段，无法绑定到本次候选。</li>
     *   <li>{@link #L_CONFIRMED} —— 真正独立确认。
     *       <b>当前架构下不可达</b>（App 无独立证据源）。</li>
     * </ol>
     *
     * <p>保留 {@code L_CONFIRMED} 这个常量是为了将来接入独立证据源
     * （例如 App 自身拿到 root 直接读配置 + 读日志）时能直接启用；
     * 但现在 {@link #level} 永远不会返回它。
     */
    public static final String L_HELPER_REPORTED = "helper 自报";
    public static final String L_APP_CONSISTENT = "App 复核自洽";
    public static final String L_CREDENTIAL_MATCHED = "凭据匹配";
    public static final String L_PROTOCOL_OBSERVED = "协议事件已观察";
    /** 真正独立确认 —— 当前架构不可达，见类注释。 */
    public static final String L_CONFIRMED = "已确认";
    /** 待验证：观察到了相关事件，但还不能证明完整结果。 */
    public static final String L_PENDING = "待验证";
    /** 未确认：缺少关键证据，或结果与本次会话无法建立可靠关联。 */
    public static final String L_UNCONFIRMED = "未确认";

    /** 缺失证据的键（供 UI 列出"缺了什么"）。 */
    public static final String MISS_WPS_SUCCESS = "wps_success";      // 协议终局事件（WPS-SUCCESS/M8）
    public static final String MISS_CONFIG_ATTRIB = "config_attrib";  // 配置归属（该 netId 是否本次新建）
    public static final String MISS_CREDENTIAL = "credential";       // 凭据存在性（配置里有真口令吗）
    public static final String MISS_CONNECT = "connect";             // 当前连接是否正常（IP）
    public static final String MISS_KEEP = "keep";                   // 连接保持观察

    /**
     * 可信等级：基于结论 + 缺失证据清单。
     *
     * <p>任务书要求：不能把超时等同于 PIN 错误，不能把关联等同于 PIN 正确，
     * 不能把新 netId 等同于凭据交付。SUCCESS 必须严格证据门槛。
     *
     * <ul>
     *   <li>结论 = HIT_CONFIRMED：先把能达到的证据都算上，若仍缺
     *       WPS-SUCCESS / 凭据存在性 中的关键项 → 降级为「待验证」；</li>
     *   <li>结论 = HIT_UNVERIFIED：证据不足，一律「待验证」；</li>
     *   <li>结论 = NOT_TARGET / NO_HIT：未确认。</li>
     * </ul>
     *
     * <p>历史旧记录（无本会话证据）不得自动升级成「已确认」 —— 由
     * {@link #legacyLevel()} 单独处理。
     */
    /**
     * 可信等级（2026-12-03 可信边界整改）。
     *
     * <h3>核心原则</h3>
     * **App 无法独立证明「某个 PIN 在指定 BSSID 上成功」** ——
     * 因为 App 进程没有 root，读不到 WifiConfigStore 与 supplicant 日志，
     * 所有「凭据证据」「协议终局证据」都只能由 root helper 采集并回传。
     *
     * <p>因此本方法**最高只返回 {@link #L_APP_CONSISTENT}**，
     * 表示「helper 自述成功，且 App 复核未发现自相矛盾」。
     * 这不是独立验证，是「在 helper 可信前提下的自洽性检查」。
     *
     * <p>{@link #L_CONFIRMED} 在当前架构下**不可达**，保留常量供将来
     * 接入独立证据源时启用。
     *
     * <h3>分级依据</h3>
     * <ul>
     *   <li>judge 判 CONFIRMED 且两项硬证据齐全 → {@link #L_APP_CONSISTENT}；</li>
     *   <li>judge 判 CONFIRMED 但缺协议终局 → {@link #L_CREDENTIAL_MATCHED}
     *       （只有凭据匹配这一项）；</li>
     *   <li>judge 判 CONFIRMED 但缺凭据 → {@link #L_PROTOCOL_OBSERVED}；</li>
     *   <li>两项都缺 → {@link #L_HELPER_REPORTED}（只有 helper 自报）；</li>
     *   <li>judge 判 UNVERIFIED → 待验证；</li>
     *   <li>其余 → 未确认。</li>
     * </ul>
     */
    public static String level(In in) {
        String v = judge(in);
        if (!C_CONFIRMED.equals(v)) {
            if (C_UNVERIFIED.equals(v)) return L_PENDING;
            return L_UNCONFIRMED;
        }
        /* judge 判 CONFIRMED：说明 helper 自述的所有字段彼此自洽。
         * 但 App 无法独立验证其中任何一项，所以最高只能到「App 复核自洽」。 */
        boolean hasTerm = in != null && in.sawWpsTerminalSuccess;
        boolean hasCred = in != null && in.credentialMatchesPin;
        if (hasTerm && hasCred) return L_APP_CONSISTENT;
        if (hasCred) return L_CREDENTIAL_MATCHED;
        if (hasTerm) return L_PROTOCOL_OBSERVED;
        return L_HELPER_REPORTED;
    }

    /**
     * 该等级是否代表「真实命中」。
     *
     * <p>当前架构下**恒为 false** —— 因为 {@link #L_CONFIRMED} 不可达。
     * 所有调用方（UI / 台账 / 统计）都应当据此判断，
     * 而不是自己判断 {@code V_HIT}。
     */
    public static boolean isTrulyConfirmed(String level) {
        return L_CONFIRMED.equals(level);
    }

    /** 旧版 HIT 记录（无本会话观测）：只能「待验证」，不得自动升级成已确认。 */
    public static String legacyLevel() {
        return L_PENDING;
    }

    /**
     * 缺失证据清单（中文）。
     *
     * @param strict 是否按"已确认"的硬门槛评估（含协议终局/凭据存在性）。
     */
    public static java.util.List<String> missingEvidence(In in, boolean strict) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (in == null) {
            out.add(MISS_WPS_SUCCESS);
            out.add(MISS_CONFIG_ATTRIB);
            out.add(MISS_CREDENTIAL);
            out.add(MISS_CONNECT);
            out.add(MISS_KEEP);
            return out;
        }
        // 平台无法直接提供这些证据（Android 15 无 WPS API、本文档不读配置）→ 如实列出
        if (strict) {
            /* 2026-12-03：WPS_SUCCESS 不再无条件列为缺失 ——
             * 只有「本次观测确实没拿到协议终局证据」时才算缺失。
             * 拿到了就是拿到了，不能因为「实现过去读不到」而永远扣分。 */
            /* 2026-12-03：两条硬门槛都改为「拿到了就不算缺失」。
             * 协议终局：日志里出现 WPS-SUCCESS / WPS-M8；
             * 凭据存在性：读回系统配置里的口令，与本次 PIN 比对一致。
             * 读不到仍然算缺失 —— 诚实，不伪造。 */
            if (!in.sawWpsTerminalSuccess) out.add(MISS_WPS_SUCCESS);
            if (!in.credentialMatchesPin) out.add(MISS_CREDENTIAL);
            out.add(MISS_CONFIG_ATTRIB);    // 本实现不做 LIST_NETWORKS 前后对比
        }
        if (!"COMPLETED".equals(in.state) || in.state.isEmpty()) out.add(MISS_CONNECT);
        if (!hasValidIp(in.connIp)) out.add(MISS_CONNECT);
        // 连接保持观察是任务级事实，单帧观测本就不含 → 恒列
        out.add(MISS_KEEP);
        return out;
    }

    /** 缺失证据键 → 中文说明。 */
    public static String missingLabel(String key, boolean zh) {
        if (MISS_WPS_SUCCESS.equals(key)) {
            return zh ? "协议终局证据（WPS-SUCCESS / M8）：本实现不读取 supplicant 事件流"
                      : "protocol terminal evidence (WPS-SUCCESS/M8): not read";
        }
        if (MISS_CONFIG_ATTRIB.equals(key)) {
            return zh ? "配置归属（该 netId 是否本次会话新建）：未做 LIST_NETWORKS 前后对比"
                      : "config attribution (netId created this session?): not verified";
        }
        if (MISS_CREDENTIAL.equals(key)) {
            return zh ? "凭据存在性（配置里是否有真口令）：本实现不读取口令"
                      : "credential presence: not read";
        }
        if (MISS_CONNECT.equals(key)) {
            return zh ? "当前连接正常（IP 有效）：未确认" : "connection normal (valid IP): unconfirmed";
        }
        if (MISS_KEEP.equals(key)) {
            return zh ? "连接保持观察：未做（需任务级观测）" : "connection keep: not observed";
        }
        return zh ? ("缺失证据：" + key) : ("missing evidence: " + key);
    }

    /** 可信等级 → 中文文案（含说明）。 */
    public static String levelText(String level, boolean zh) {
        if (L_CONFIRMED.equals(level)) {
            return zh ? "已确认（独立证据完整，能证明结果）"
                      : "confirmed (independent evidence complete)";
        }
        if (L_APP_CONSISTENT.equals(level)) {
            return zh ? "App 复核自洽（helper 自述成功且无矛盾；"
                            + "但证据均由 helper 提供，非独立验证）"
                      : "app-consistent (helper claims success, no contradiction; "
                            + "all evidence from helper, not independently verified)";
        }
        if (L_CREDENTIAL_MATCHED.equals(level)) {
            return zh ? "凭据匹配（系统配置里的口令等于本次 PIN；"
                            + "但由 helper 读取，且只能按 SSID 匹配）"
                      : "credential matched (saved PSK equals this PIN; "
                            + "read by helper, SSID-only match)";
        }
        if (L_PROTOCOL_OBSERVED.equals(level)) {
            return zh ? "协议事件已观察（日志有 WPS-SUCCESS/M8；"
                            + "但日志无 PIN 字段，无法绑定到本次候选）"
                      : "protocol observed (WPS-SUCCESS/M8 in log; "
                            + "log has no PIN field, cannot bind to this candidate)";
        }
        if (L_HELPER_REPORTED.equals(level)) {
            return zh ? "helper 自报（仅 helper 声称成功，App 无任何独立佐证）"
                      : "helper-reported (only helper claims success)";
        }
        if (L_PENDING.equals(level)) {
            return zh ? "待验证（观察到相关事件，但还不能证明完整结果）"
                      : "pending (observed events, cannot yet prove full result)";
        }
        return zh ? "未确认（缺少关键证据或无法建立可靠关联）"
                  : "unconfirmed (missing key evidence or unreliable association)";
    }

    /**
     * 从引擎会话组装可信等级（供 UI）。
     * @param s 命中后的会话；null 或未命中 → 未确认
     */
    public static String levelField(io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session s) {
        if (s == null) return L_UNCONFIRMED;
        if (!io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_HIT.equals(s.verdict)) return L_UNCONFIRMED;
        In in = fromSession(s);
        // 历史/无归属会话：以 hitVerdict 为主，仍按严格门槛
        return level(in);
    }

    /** 从引擎会话组装缺失证据清单（供 UI 命中详情）。 */
    public static java.util.List<String> missing(io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session s) {
        if (s == null) return missingEvidence(null, true);
        return missingEvidence(fromSession(s), true);
    }

    /** 从引擎会话字段组装判定输入（辅助方法）。 */
    static In fromSession(io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session s) {
        In in = new In();
        in.baseId = s.baseNetId;
        in.curId = s.hitNetId;
        in.state = "COMPLETED";   // hitVerdict 成立的前提；此处仅用于缺失证据评估
        in.keyMgmt = "";          // 无法从 Session 还原，缺失清单不依赖它
        in.connSsid = s.hitSsid == null ? "" : s.hitSsid;
        in.connBssid = s.hitBssid == null ? "" : s.hitBssid;
        in.connIp = s.hitIp == null ? "" : s.hitIp;
        in.confirm = s.hitConfirm;
        in.sawTargetWpsSession = s.sawTargetWpsSession;
        in.sawWpsTerminalSuccess = s.hitTerminalSuccess;
        in.credentialMatchesPin = s.hitCredentialMatchesPin;
        return in;
    }

    // ---------------- internals ----------------

    private static void add(StringBuilder sb, String f) {
        if (sb.length() > 0) sb.append(',');
        sb.append(f);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
