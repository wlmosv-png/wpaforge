package io.github.wlmosv_png.wpaforge.wps;

/**
 * WPS PIN 尝试的调度与判定。纯逻辑，不碰 Android API，可离线测试。
 *
 * 这里承载的是整个功能的「专业判断」部分：怎么从一串尝试结果里
 * 分辨出「这个 AP 不支持」「这个 AP 把我们锁了」「一切正常，继续跑」。
 * 分辨错了后果很重 —— 用户会对着一个永远不会成功的 AP 等几个小时。
 */
public final class WpsEngine {

    private WpsEngine() {
    }

    /** 单次尝试的结果快照。 */
    public static final class Attempt {
        public final String pin;
        public final String status;
        public final long elapsedMs;
        public final int assocCount;
        public final long maxAssocMs;

        /** AP 是否真跟我们建立了 WPS 会话（km=WPS） */
        public final boolean wpsSession;
        /** 日志指纹（拆半判据） */
        public final String logKind;
        /** 拆半：前 4 位被接受 */
        public final boolean halfAccepted;
        /** M2D→结束 的毫秒数（-1 = 没看到 M2D） */
        public final long m2dToEndMs;
        /** AP 是否 WPS 锁定：1/0/-1 */
        public final int apLocked;

        // ---- 命中证据（第二阶段；非 final：老构造器不传，留空 = 无证据） ----
        /** WpsHitJudge 的结论：HIT_CONFIRMED / HIT_UNVERIFIED / NOT_TARGET / NO_HIT。 */
        public String hitVerdict = "";
        /** 日志里真的出现了 WPS-SUCCESS / WPS-M8（协议终局证据）。 */
        public boolean sawWpsTerminalSuccess;
        /** 已保存口令恰好等于本次 PIN（DIRECT 级证据）。 */
        public boolean credentialMatchesPin;
        /** 证据行没能与 PIN 行配对（截断/错位）—— 用于统计与日志。 */
        public boolean evidenceUnpaired;
        public String hitWhy = "";
        public String hitFacts = "";
        public String targetSsid = "";
        public String hitSsid = "";
        public String hitBssid = "";
        public String hitIp = "";
        public int hitConfirm = -1;
        public int hitNetId = -1;
        public int baseNetId = -1;
        /** 本次是否在目标上见过 km=WPS 会话。 */
        public boolean sawTargetWpsSession;
        /** 该结果所属任务 ID（空 = 未绑定）。用于「旧任务事件不得改动新任务结果」。 */
        public String taskId = "";

        /** 当前是否真的联网（IP 有效）—— 独立事实，不参与命中结论。 */
        public boolean online() {
            return WpsHitJudge.hasValidIp(hitIp);
        }

        public Attempt(String pin, String status, long elapsedMs, int assocCount, long maxAssocMs) {
            this(pin, status, elapsedMs, assocCount, maxAssocMs, false, "");
        }

        public Attempt(String pin, String status, long elapsedMs, int assocCount,
                       long maxAssocMs, boolean wpsSession) {
            this(pin, status, elapsedMs, assocCount, maxAssocMs, wpsSession, "");
        }

        public Attempt(String pin, String status, long elapsedMs, int assocCount,
                       long maxAssocMs, boolean wpsSession, String logKind) {
            this(pin, status, elapsedMs, assocCount, maxAssocMs, wpsSession, logKind, -1, -1);
        }

        public Attempt(String pin, String status, long elapsedMs, int assocCount,
                       long maxAssocMs, boolean wpsSession, String logKind,
                       long m2dToEndMs, int apLocked) {
            this.m2dToEndMs = m2dToEndMs;
            this.apLocked = apLocked;
            this.pin = pin;
            this.status = status;
            this.elapsedMs = elapsedMs;
            this.assocCount = assocCount;
            this.maxAssocMs = maxAssocMs;
            this.wpsSession = wpsSession;
            this.logKind = logKind == null ? "" : logKind;
            this.halfAccepted = "HALF_OK".equals(status) || "M2D_THEN_MORE".equals(this.logKind);
        }

        public Attempt(WpsController.Result r) {
            this(r.pin, r.status, r.elapsedMs, r.assocCount, r.maxAssocMs,
                    r.wpsSession, r.logKind, r.m2dToEndMs, r.apLocked);
            // 命中证据随结果一起进来：判定要用它，历史记录也要它
            this.hitVerdict = r.hitVerdict;
            this.sawWpsTerminalSuccess = r.sawWpsTerminalSuccess;
            this.credentialMatchesPin = r.credentialMatchesPin;
            this.evidenceUnpaired = r.evidenceUnpaired;
            this.hitWhy = r.hitWhy;
            this.hitFacts = r.hitFacts;
            this.targetSsid = r.targetSsid;
            this.hitSsid = r.hitSsid;
            this.hitBssid = r.hitBssid;
            this.hitIp = r.hitIp;
            this.hitConfirm = r.hitConfirm;
            this.hitNetId = r.hitNetId;
            this.baseNetId = r.baseNetId;
            this.sawTargetWpsSession = r.sawTargetWpsSession;
        }
    }

    /** 会话判定结论。 */
    public static final String V_RUNNING = "RUNNING";
    public static final String V_UNSUPPORTED = "UNSUPPORTED";  // AP 压根不进配对待机
    public static final String V_LOCKED = "LOCKED";            // 曾经正常，现在被锁
    public static final String V_HIT = "HIT";
    /** 前置画像：AP 自己宣告不收外部 PIN（config_methods 无 KEYPAD/LABEL）。 */
    public static final String V_NO_PIN = "NO_PIN";
    /** 前置画像：AP 报 AP Setup Locked。 */
    public static final String V_AP_LOCKED = "AP_LOCKED";
    /** 运行时：连续多次连关联都没进过 —— AP 多半不在 WPS 配对窗口。 */
    public static final String V_NO_WINDOW = "NO_WINDOW";
    /** 运行时：目标把我们锁了（关联骤降 / beacon 报 AP Setup Locked）。 */
    public static final String V_LOCKED_NOW = "LOCKED_NOW";

    /** 时序偏离基线多少算「AP 有额外动作」（拆半备判据）。 */
    public static final double TIMING_DEV = 0.35;
    /** 关联短于这个值算「瞬时关联」。 */
    public static final long INSTANT_MS = 600;
    /** 曾经真的做过 WPS，之后连续这么多次瞬时关联 → 判被锁。 */
    public static final int LOCK_AFTER = 5;

    /** 关联停留低于这个值 = 「被踢」（AP 没在跟我们做 WPS）。 */
    public static final long FAST_KICK_MS = 900;
    /** 关联停留高于这个值 = AP 确实在做 EAP-WSC 交换。 */
    public static final long REAL_WPS_MS = 2000;
    /** 连续多少次被踢才下结论（太小会误判，太大会白等）。 */
    public static final int UNSUPPORTED_AFTER = 8;
    /** 连续多少次「连关联都没进」就判 AP 不在配对窗口。 */
    public static final int NO_WINDOW_AFTER = 3;

    /**
     * 关联停留超过这个值 + 是 km=WPS 会话 = 「AP 真的在跑 WPS 交换」。
     *
     * 实测（2026-10-22）：真目标 CMCC-6339 关联 11876~12089ms；
     * 「关联即断」的 BroadcomAP 系只有 201ms。两者差 60 倍，
     * 比任何间接推测都可靠 —— 这是「目标可打」的硬证据。
     */
    public static final long REAL_WPS_ASSOC_MS = 1500;

    /** 会话统计。 */
    public static final class Session {

        /**
         * 本次任务的目标网络（2026-12-03 全链路仿真新增）。
         *
         * <h3>为什么必须有它</h3>
         * 此前 App 侧做证据复核时只能拿 helper 回传的 TSSID 当「目标 SSID」——
         * 那等于让 helper 自己证明自己：只要 helper 把 TSSID 写成它实际连上的
         * 那个网络，App 的归属校验就永远成立。
         *
         * 全链路仿真用合成数据复现了这条：
         *   目标 = TARGET-AP，helper 连到了 OTHER-NET 并回 TSSID=OTHER-NET，
         *   结果 App 复核认为「SSID 一致」→ 误判命中。
         *
         * 现在由 UI 在**开任务时**把用户选中的目标写进 Session，
         * App 复核用这个真值，不再信 helper 的自述。
         *
         * <p>留空表示「调用方没设目标」——此时复核退化为仅按 BSSID/会话判定，
         * 仍不会凭空放行（judge 会判 UNVERIFIED）。
         */
        public String taskTargetSsid = "";
        /** 同上，物理身份。 */
        public String taskTargetBssid = "";

        /**
         * 阶段 1 已穷尽、且**未检测到半接受信号**（2026-11-15）。
         *
         * <p>只用于界面与日志：说明「拆半对本 AP 不成立、阶段 2 无前缀可用」，
         * 以免状态卡停在「进行中」而线程其实已经退出。
         * **不参与任何判定**，也不改变 {@link #verdict}。
         */
        public boolean halfPhase1Exhausted;
        public int tried;
        public int everLongAssoc;      // 出现过「真 WPS」的次数
        public int consecutiveKick;    // 连续被踢次数
        public long maxAssocMs;        // 历史最长关联
        public long totalMs;           // 累计耗时
        public String verdict = V_RUNNING;
        public String hitPin = null;
        /** 前置画像的原始结论（PIN_OK / NO_PIN / LOCKED / NO_WPS / UNKNOWN） */
        public String precheck = "UNKNOWN";
        /** 前置画像里的 config_methods 原文，展示用 */
        public String precheckMethods = "";
        /** 前置画像确认可打 PIN */
        public boolean pinCapable;
        /** 用户明知不可打仍强制运行 */
        public boolean forced;
        /** 是否见过 AP 真的在跟我们做 WPS（km=WPS 的关联）—— 一旦见过就一直为真 */
        public boolean everWpsSession;
        /** 进入过 WPS 会话的次数 */
        public int wpsSessionCount;
        /** 连续「无响应」次数 */
        public int consecutiveNoResponse;
        /** 连续「PIN 被拒」次数 */
        public int consecutiveRejected;
        /** 最近一次结果码，UI 展示用 */
        public String lastResult = "";
        /** 最近一次尝试的 PIN（UI 与台账都要它；修复前只在日志行里一闪而过） */
        public String lastPin = "";
        /** 见过真实 WPS 交换（关联 ≥1.5s 且 km=WPS）—— 目标可打的硬证据 */
        public boolean everRealWps;

        // ---- 命中证据与终态（第二阶段） ----
        /** 命中的判定结论与明细（只有 HIT_CONFIRMED 才允许渲染成「已命中」）。 */
        public String hitVerdict = "";
        public String hitWhy = "";
        public String hitFacts = "";
        public String hitSsid = "";
        public String hitBssid = "";
        public String hitIp = "";
        public int hitConfirm = -1;
        public int hitNetId = -1;
        public int baseNetId = -1;
        /** 命中那一刻是否真的联网 —— 独立事实，不参与「是不是命中」的判断。 */
        public boolean hitOnline;

        // ---- HIT 纠错（P0-3）：原始判定与最终修正结果同时保留，绝不删除原始证据 ----
        /** 本任务的任务 ID（空 = 未绑定；用于隔离旧任务事件）。 */
        public String taskId = "";
        /** 原始命中判定（一旦写入永不覆盖，供审计）。 */
        public String hitOriginalVerdict = "";
        /** 原始命中 PIN（纠正后仍保留；当前有效 PIN 见 {@link #hitPin}）。 */
        public String hitOriginalPin = "";
        /** 是否发生过反证纠正。 */
        public boolean hitCorrected;
        /** 命中时日志里是否真的出现了 WPS-SUCCESS / WPS-M8。 */
        public boolean hitTerminalSuccess;
        /** 命中时已保存口令是否恰好等于本次 PIN。 */
        public boolean hitCredentialMatchesPin;
        /** 纠正后的最新判定（HIT_CONFIRMED 之外的强反证，如 NOT_TARGET）。 */
        public String hitCorrectedVerdict = "";
        /** 纠正原因（可读）。 */
        public String hitCorrectionReason = "";
        /** 纠正发生时刻（毫秒）。 */
        public long hitCorrectedAtMs;
        /** 命中时本次是否在**目标**上见过 km=WPS 会话（归属判据的一半）。 */
        public boolean sawTargetWpsSession;
        /**
         * 疑似命中（证据不足）：只记录，不判命中、不停任务。
         *
         * <p>为什么不停：停下来会让「其实是真命中、只是证据没读全」的那一条永远拿不到；
         * 而继续跑没有任何额外风险 —— 证据已经落进台账，用户看得到。
         */
        public int suspectCount;
        public String suspectPin = "";
        public String suspectNote = "";
        /** 被丢弃的「连到别的网络」次数（诊断用：这块以前会误报命中）。 */
        public int notTargetCount;

        /**
         * 「SUCCESS 但判词缺失」的次数（2026-12-03 新增）。
         *
         * <p>为什么单独计数：这是通道层面的故障 —— helper 判了 SUCCESS，
         * 但证据行没送达 App（进程被杀、stdout 截断、两行之间被打断）。
         * 修复前这类事件被当成命中；现在既不判命中，也不能静默丢掉，
         * 否则用户看到「试了 5000 条、0 命中、0 疑似」会以为工具没工作。
         * 单列出来，日志与统计都能回答「有多少次是证据丢了」。
         */
        public int evidenceMissingCount;

        /** 「证据行未能与 PIN 行配对」的次数（截断/行序错位）。 */
        public int evidenceUnpairedCount;

        // ---- 拆半攻击状态 ----
        /** 拆半阶段：0=未启用 1=找前 4 位 2=找后 3 位 */
        public int halfPhase;
        /** 阶段游标（阶段 1：0..9999；阶段 2：0..999） */
        public int halfCursor;
        /** 阶段 1 已确认的前 4 位 */
        public String halfPrefix = "";
        /** 本阶段已试次数 */
        public int halfTried;
        /** 瞬态：刚发现前 4 位候选（上层读到后处理并清） */
        public boolean halfPrefixHit;
        /** 拆半累计尝试次数（跨阶段） */
        public int halfTotalTried;

        // ---- 可靠判断用的数据 ----
        /** M2D→结束 的时长样本（最多 30 个），用来算基线 */
        public final java.util.List<Long> m2dTails = new java.util.ArrayList<>();
        /** 时序基线（样本中位数；-1 = 还没建立） */
        public long m2dBaseline = -1;
        /** 连续多少次「瞬时关联」 */
        public int consecutiveInstant;
        /** beacon 报告 AP Setup Locked */
        public boolean beaconLocked;
        /** 拆半判据累计触发次数（日志线索 + 时序异常） */
        public int halfSignalCount;

        public long avgMs() {
            return tried == 0 ? 0 : totalMs / tried;
        }
    }

    /**
     * 跑之前先把 AP 的能力画像灌进会话。
     *
     * 这一步是整块的关键：AP 在 beacon 里宣告的 WSC 配置方法就能决定
     * PIN 攻击有没有意义，不该让用户白跑 8 次 × 20 秒才知道。
     * NO_WPS / UNKNOWN 不阻断 —— BSS 表偶有查不到的时候，交给运行时兜底。
     */
    public static void precheck(Session s, WpsController.Info info) {
        if (s == null || info == null) return;
        s.precheck = info.verdict;
        s.precheckMethods = info.methods;
        if ("PIN_OK".equals(info.verdict)) {
            s.pinCapable = true;
            return;
        }
        if ("NO_PIN".equals(info.verdict)) {
            s.verdict = V_NO_PIN;
        } else if ("LOCKED".equals(info.verdict)) {
            s.verdict = V_AP_LOCKED;
        }
    }

    /** 前置画像是否已给出终态（运行时观测不得改口）。 */
    /**
     * 是否已经是不该被运行时观测改口的终态。
     *
     * <p>修好了第二阶段审计里的「命中可被覆盖」：修复前这里只保护
     * NO_PIN / AP_LOCKED，任何后来的失败事件都能把 {@code HIT} 改回
     * {@code RUNNING}（界面于是从「已命中」变回「进行中 PIN=xxx」）。
     */
    public static boolean presetTerminal(Session s) {
        return s != null && (V_NO_PIN.equals(s.verdict) || V_AP_LOCKED.equals(s.verdict)
                || V_HIT.equals(s.verdict));
    }

    /**
     * 把一次尝试喂进会话，更新统计与结论。
     * 判定规则：
     *   · 从来没出现过「真 WPS」且已经被踢够多次  → 不支持
     *   · 出现过「真 WPS」，但最近连续被踢          → 疑似被锁（应退避）
     *   · 否则                                      → 继续
     */
    public static void observe(Session s, Attempt a) {
        s.tried++;
        s.totalMs += a.elapsedMs;
        if (a.maxAssocMs > s.maxAssocMs) s.maxAssocMs = a.maxAssocMs;
        s.lastResult = a.status;
        s.lastPin = a.pin == null ? "" : a.pin;

        // 命中是终态：普通失败/无关事件不得覆盖它。
        // 但更强的反证（NOT_TARGET，且确属同一任务/同一目标）可以触发重新评估 —— 见 maybeCorrect。
        if (V_HIT.equals(s.verdict)) {
            maybeCorrect(s, a);
            return;
        }

        // 「AP 在跟我们做 WPS」= 出现过 km=WPS 的关联。命中与否都算。
        boolean talking = a.wpsSession || "REJECTED".equals(a.status);
        if (talking) {
            s.everWpsSession = true;
            s.wpsSessionCount++;
            if (a.maxAssocMs >= REAL_WPS_ASSOC_MS) s.everRealWps = true;
        }

        if (a.status.startsWith("SUCCESS")) {
            /* 2026-12-03（P0 修复）：**空判词绝不等于命中**。
             *
             * 修复前的写法是：
             *   boolean noEvidence = (v == null || v.isEmpty());
             *   if ("SUCCESS".equals(a.status) && (noEvidence || isHit(v))) { HIT }
             * 于是「读不到证据」被当成「证据成立」，任何一次
             * 「PIN 行写出来了、HIT 证据行没写出来」都会直接判命中并写入
             * hitPin。已实测复现：
             *   status=SUCCESS, hitVerdict="", hitIp="", hitSsid=""
             *   → verdict=HIT, hitPin=20172527   ← 用户拿这条去连，连不上
             *
             * 触发面是真实的，不是理论：批量模式下 helper 每条输出两行
             * （PIN=… 与 HIT …），而 App 侧 run() 在超时/停止时直接
             * p.destroy()，完全可能截断在两行之间；applyEvidence 又只认
             * 「紧接着的下一行」。所以必须 fail-closed：
             * **没有明确判词 = 没有命中**，只能记「疑似/无结论」。
             *
             * 这不是把标准抬高，而是把「未知」和「成功」彻底分开 ——
             * 与 WpsHitJudge 的分层设计一致：只有 C_CONFIRMED 才是命中。
             */
            String v = a.hitVerdict;
            boolean hasVerdict = (v != null && !v.isEmpty());

            if ("SUCCESS".equals(a.status) && hasVerdict && WpsHitJudge.isHit(v)) {
                /* 2026-12-03（全链路仿真发现）：**App 侧必须独立复核一次**。
                 *
                 * 此前这里直接采信 helper 的 VERDICT=HIT_CONFIRMED，不做任何
                 * 二次校验。生产 helper 确实会自洽（它内部调的就是同一个
                 * WpsHitJudge），但这是**单点信任**：只要 helper 输出被污染
                 * （行错位、别的任务的证据行、旧日志混入），App 就会照单全收。
                 *
                 * 全链路仿真用合成数据复现了三种本该被拦下的情形：
                 *   · 连到别的网络（CBSSID 不符）却标 CONFIRMED；
                 *   · SESS=0（本次没在目标上见到 WPS 会话）却标 CONFIRMED；
                 *   · CONFIRM=0（600ms 后已掉线）却标 CONFIRMED。
                 * 这三种在真机上会表现为「用户拿到一条连不上的 PIN」。
                 *
                 * 现在用同一套 WpsHitJudge 在 App 侧重算一次：
                 * helper 说 CONFIRMED **且** App 复核也 CONFIRMED 才算命中。
                 * 不满足则降级为「疑似」，不判命中、不占 hitPin。 */
                /* 忠实重建判定输入：
                 *   · state 恒为 COMPLETED —— 能走到这条分支说明 helper 的
                 *     isWpsHit 已经验过「state==COMPLETED 且 km!=WPS」；
                 *   · keyMgmt 用非 WPS 值（同上）；
                 *   · baseId / curId 原样带入，让 judge 自己判「有没有新配置」。 */
                /* 目标 BSSID 不在 Attempt 里（helper 侧判定时已用过它），
                 * App 侧只能用目标 SSID 做逻辑归属；SSID 读不到时
                 * judge 会走 BSSID 兜底，两者都空则判 UNVERIFIED（fail-closed）。 */
                /* 目标真值的取值顺序（2026-12-03）：
                 *   ① Session.taskTargetSsid —— UI 开任务时写入的用户选择，**优先**；
                 *   ② 退化为 a.targetSsid —— 调用方没设目标时的兼容路径
                 *      （单元测试与旧调用点属于这一类）。
                 * 注意 ② 仍是「信 helper 自述」，但它只在 ① 缺失时启用，
                 * 且下面的归属/会话/复核三项仍会独立把关。 */
                /* 2026-12-03 独立对抗审计修复（攻击 ⑧）：
                 * **删除「退化为 a.targetSsid」这条路径**。
                 *
                 * 攻击复现：Session 不设 taskTargetSsid，helper 把 TSSID 写成
                 * 它实际连上的 ATTACKER-AP，App 复核就把 ATTACKER-AP 当成
                 * 「目标」—— 归属校验永远成立。这等于让 helper 自己定义目标。
                 *
                 * 现在：taskTargetSsid 为空 → 直接判「目标真值缺失」，
                 * 不判命中（fail-closed）。生产 UI 在 doStartWps() 一定会写，
                 * 只有测试或异常调用点会走到这里 —— 那时宁可不出结果。 */
                if (s.taskTargetSsid == null || s.taskTargetSsid.isEmpty()) {
                    s.suspectCount++;
                    s.suspectPin = a.pin;
                    s.suspectNote = "目标真值缺失（Session.taskTargetSsid 为空）"
                            + " —— 无法证明归属，不判命中";
                    return;
                }
                String appTargetSsid = s.taskTargetSsid;
                WpsHitJudge.In appCheck = new WpsHitJudge.In(
                        s.taskTargetBssid == null ? "" : s.taskTargetBssid,
                        appTargetSsid,
                        a.baseNetId, a.hitNetId,
                        "COMPLETED", "WPA2-PSK");
                appCheck.connSsid = a.hitSsid;
                appCheck.connBssid = a.hitBssid;
                appCheck.connIp = a.hitIp;
                appCheck.confirm = a.hitConfirm;
                appCheck.sawTargetWpsSession = a.sawTargetWpsSession;
                appCheck.sawWpsSessionElsewhere = false;
                appCheck.sawWpsTerminalSuccess = a.sawWpsTerminalSuccess;
                appCheck.credentialMatchesPin = a.credentialMatchesPin;

                boolean appAgrees = WpsHitJudge.C_CONFIRMED.equals(
                        WpsHitJudge.judge(appCheck));

                if (appAgrees) {
                    s.verdict = V_HIT;
                    s.hitPin = a.pin;
                    recordHitEvidence(s, a);
                    return;
                }
                /* helper 说命中、App 复核不通过 → 绝不判命中。
                 * 但要区分「连到别的网络」和「证据不足」：
                 * 前者是明确的 NOT_TARGET（本次 PIN 与这条连接无关），
                 * 后者才是疑似。混成一个计数会让用户看不出「是不是选错了目标」。 */
                String appVerdict = WpsHitJudge.judge(appCheck);
                if (WpsHitJudge.C_NOT_TARGET.equals(appVerdict)) {
                    s.notTargetCount++;
                } else {
                    s.suspectCount++;
                    s.suspectPin = a.pin;
                    s.suspectNote = "helper 报 HIT_CONFIRMED 但 App 复核未通过"
                            + "（" + appVerdict + "）";
                }
                return;
            }
            // 记下来，不判命中，也绝不停任务。判定顺序：归属冲突优先 ——
            // 「连到了别的网络」和「证据没读全」是两件事，不能混成一个计数。
            if (hasVerdict && WpsHitJudge.C_NOT_TARGET.equals(v)) {
                s.notTargetCount++;
            } else if ("SUCCESS_UNVERIFIED".equals(a.status)
                    || (hasVerdict && WpsHitJudge.isUncertain(v))) {
                s.suspectCount++;
                s.suspectPin = a.pin;
                s.suspectNote = a.hitWhy == null || a.hitWhy.isEmpty()
                        ? "证据不足" : a.hitWhy;
            } else if ("SUCCESS".equals(a.status) && !hasVerdict) {
                // 证据行缺失/未配对：与 evidenceMissingCount 同一类通道故障
                if (a.evidenceUnpaired) s.evidenceUnpairedCount++;
                /* SUCCESS 但判词缺失：这是「证据没送达」，不是「证据成立」。
                 * 单独计数，方便事后从日志/统计看出「有多少次是通道丢了证据行」，
                 * 而不是把它们静默算进成功或静默丢掉。 */
                s.evidenceMissingCount++;
                s.suspectPin = a.pin;
                s.suspectNote = "证据行缺失（SUCCESS 但无判词）—— 不判命中";
            }
        }
        if (presetTerminal(s)) return;

        // ---- 可靠性数据采集（每次尝试都做）----
        // 时序判据必须在更新基线之前算，否则本次样本会污染自己的基线
        boolean timingOdd = false;
        if (a.m2dToEndMs >= 0 && s.m2dBaseline > 0) {
            double dev = Math.abs(a.m2dToEndMs - s.m2dBaseline) / (double) s.m2dBaseline;
            if (dev >= TIMING_DEV) timingOdd = true;
        }
        if (a.m2dToEndMs >= 0) {
            s.m2dTails.add(a.m2dToEndMs);
            while (s.m2dTails.size() > 30) s.m2dTails.remove(0);
            s.m2dBaseline = median(s.m2dTails);
        }
        if (a.maxAssocMs > 0 && a.maxAssocMs < INSTANT_MS) {
            s.consecutiveInstant++;
        } else if (a.maxAssocMs >= INSTANT_MS) {
            s.consecutiveInstant = 0;
        }
        if (a.apLocked == 1) s.beaconLocked = true;

        // ---- 锁定判定（优先级最高：被锁了再跑就是白耗）----
        if (s.everRealWps && (s.consecutiveInstant >= LOCK_AFTER || s.beaconLocked)) {
            s.verdict = V_LOCKED_NOW;
            return;
        }

        // ---- 拆半判据（双路）----
        // 路 1：日志里 M2D 之后还有后续消息
        // 路 2：M2D→结束 的时长明显偏离基线（AP 继续交换会改变这个值）
        if (a.halfAccepted || timingOdd) {
            s.halfPrefixHit = true;
            s.halfSignalCount++;
            s.everRealWps = true;
            s.everWpsSession = true;
            s.halfTried++;
            s.halfTotalTried++;
            return;
        }
        if (s.halfPhase > 0) {
            s.halfTried++;
            s.halfTotalTried++;
            // 拆半模式下的普通失败不触发「放弃」判定 —— 11000 次里绝大多数都是失败的
            s.everWpsSession = s.everWpsSession || a.wpsSession;
            if (a.wpsSession && a.maxAssocMs >= REAL_WPS_ASSOC_MS) s.everRealWps = true;
            s.verdict = V_RUNNING;
            return;
        }

        if (talking) {
            s.consecutiveRejected++;
            s.consecutiveNoResponse = 0;
            s.consecutiveKick = 0;
        } else if ("NO_RESPONSE".equals(a.status)) {
            s.consecutiveNoResponse++;
            s.consecutiveKick++;
            s.consecutiveRejected = 0;
        } else {
            // TIMEOUT / NO_ASSOC 等：沿用关联时长兜底（兼容没有 WPS_SESSION 的旧输出）
            s.consecutiveRejected = 0;
            if (a.maxAssocMs >= REAL_WPS_MS) {
                s.everLongAssoc++;
                s.consecutiveKick = 0;
            } else if (a.maxAssocMs < FAST_KICK_MS) {
                s.consecutiveKick++;
            } else {
                s.consecutiveKick = 0;   // 中等时长：不确定，重置计数避免误判
            }
        }

        if (s.everWpsSession) {
            // 已经在做 WPS 协商 → 任何「放弃」判定都不该触发。
            // 这里跟旧版最大的区别：以前「关联短」就判不支持，
            // 而真机实测里 PIN 被拒也只会关联 1.2 秒，会被误杀。
            s.verdict = V_RUNNING;
        } else if (s.consecutiveNoResponse >= NO_WINDOW_AFTER) {
            s.verdict = V_NO_WINDOW;
        } else if (s.everLongAssoc == 0 && s.consecutiveKick >= UNSUPPORTED_AFTER) {
            s.verdict = V_UNSUPPORTED;
        } else if (s.everLongAssoc > 0 && s.consecutiveKick >= UNSUPPORTED_AFTER) {
            s.verdict = V_LOCKED;
        } else {
            s.verdict = V_RUNNING;
        }
    }

    /**
     * HIT 终态的纠错通道（P0-3）。
     *
     * <h3>设计（不删除终态保护，只增加受控的反证通道）</h3>
     * <ul>
     *   <li><b>普通失败/无关事件</b>（NO_RESPONSE / PIN_REJECTED / TIMEOUT …）：
     *       不带强反证 → 不动判定（原样保留 HIT）；<\/li>
     *   <li><b>更强反证</b>：仅当本次结果明确是 {@link WpsHitJudge#C_NOT_TARGET}
     *       （连接指向**别的网络**），且**确属同一任务/同一目标**时才触发；<\/li>
     *   <li><b>旧任务事件不得改新任务结果<\/b>：反证必须与当前会话目标一致
     *       （targetSsid 非空且相等），且 taskId 若双方都非空必须相等；否则整条忽略；<\/li>
     *   <li><b>原始证据不删除<\/b>：原始判定/PIN 存进 hitOriginalVerdict / hitOriginalPin；<\/li>
     *   <li><b>原始与修正同时保留<\/b>：hitCorrectedVerdict 记录最新修正结果，
     *       hitCorrectionReason / hitCorrectedAtMs 记录原因与时间。<\/li>
     * <\/ul>
     *
     * <h3>并发说明<\/h3>
     * observe() 的调用点全部串行发生在结果回调线程上（batch/单发结果按顺序到达），
     * 因此纠错读写不需要额外锁；将来若引入并发投递，需要在此方法外加互斥。
     */
    static void maybeCorrect(Session s, Attempt a) {
        if (s == null || a == null) return;
        // 幂等：已进入纠错后不再重复处理（防重复回调 / 并发投递导致的状态抖动）。
        // 需要「再次纠错」的场景不存在 —— 一个 HIT 只可能被一次撤回。
        if (s.hitCorrected) return;
        if (!WpsHitJudge.C_NOT_TARGET.equals(a.hitVerdict)) return;   // 只认「连到别的网」这一强反证

        // 归属隔离（保守化）：**必须有明确证据**证明「同任务」或「同目标」，
        // 缺字段一律不动 —— 绝不「缺身份 → 默认同目标」。
        boolean taskKnown = !a.taskId.isEmpty() && !s.taskId.isEmpty();
        boolean taskSame = taskKnown && a.taskId.equals(s.taskId);
        boolean taskConflict = taskKnown && !taskSame;

        boolean ssidKnown = !a.targetSsid.isEmpty() && !s.hitSsid.isEmpty();
        boolean ssidSame = ssidKnown && a.targetSsid.equals(s.hitSsid);
        boolean ssidConflict = ssidKnown && !ssidSame;

        boolean bssidKnown = !a.hitBssid.isEmpty() && !s.hitBssid.isEmpty();
        boolean bssidSame = bssidKnown && a.hitBssid.equalsIgnoreCase(s.hitBssid);
        boolean bssidConflict = bssidKnown && !bssidSame;

        // 任一维度明确冲突 → 属旧任务 / 别的目标 → 拒绝纠错
        if (taskConflict || ssidConflict) return;
        // 三个维度都没有「明确相同」的证据 → 保守拒绝（不默认同目标）
        if (!taskSame && !ssidSame && !bssidSame) return;

        s.hitCorrected = true;
        // 原始**判定**（HIT_CONFIRMED 之类），不是会话状态码（HIT）
        if (s.hitOriginalVerdict.isEmpty()) s.hitOriginalVerdict = s.hitVerdict;
        if (s.hitOriginalPin.isEmpty()) s.hitOriginalPin = s.hitPin == null ? "" : s.hitPin;
        s.hitCorrectedVerdict = WpsHitJudge.C_NOT_TARGET;
        s.hitCorrectionReason = "更强反证：连接指向「" + a.hitSsid
                + (a.hitBssid.isEmpty() ? "" : " / " + a.hitBssid)
                + "」，不是目标「" + s.hitSsid
                + (s.hitBssid.isEmpty() ? "" : " / " + s.hitBssid) + "」→ 撤销命中";
        s.hitCorrectedAtMs = System.currentTimeMillis();
        // 撤销命中：回到进行中（可继续），当前有效判定不再渲染成「已命中」
        s.hitPin = null;
        s.hitVerdict = WpsHitJudge.C_NOT_TARGET;
        s.hitWhy = s.hitCorrectionReason;
        s.verdict = V_RUNNING;
    }

    /** 纠错摘要（供日志/历史展示；无纠错时为空串）。 */
    public static String correctionSummary(Session s) {
        if (s == null || !s.hitCorrected) return "";
        return "corrected: " + s.hitOriginalVerdict + " -> " + s.hitCorrectedVerdict
                + " reason=" + s.hitCorrectionReason
                + " originalPin=" + (s.hitOriginalPin.isEmpty() ? "-" : s.hitOriginalPin);
    }

    /** 把命中证据落到会话上（历史台账与 UI 都读它）。 */
    static void recordHitEvidence(Session s, Attempt a) {
        s.hitVerdict = a.hitVerdict == null ? "" : a.hitVerdict;
        s.hitWhy = a.hitWhy == null ? "" : a.hitWhy;
        s.hitFacts = a.hitFacts == null ? "" : a.hitFacts;
        s.hitSsid = a.hitSsid == null ? "" : a.hitSsid;
        s.hitBssid = a.hitBssid == null ? "" : a.hitBssid;
        s.hitIp = a.hitIp == null ? "" : a.hitIp;
        s.hitConfirm = a.hitConfirm;
        s.hitNetId = a.hitNetId;
        s.baseNetId = a.baseNetId;
        s.hitOnline = WpsHitJudge.hasValidIp(a.hitIp);
        s.sawTargetWpsSession = a.sawTargetWpsSession;
        s.hitTerminalSuccess = a.sawWpsTerminalSuccess;
        s.hitCredentialMatchesPin = a.credentialMatchesPin;
    }

    /** 命中证据一行的可读摘要（写历史台账与日志用）。 */
    public static String evidenceSummary(Session s) {
        if (s == null || !V_HIT.equals(s.verdict)) return "";
        StringBuilder sb = new StringBuilder();
        /* 2026-12-03：旧写法在 hitVerdict 为空时输出 "HIT_CONFIRMED(legacy)" ——
         * 把「没有判词」洗成了「已确认」。判词为空现在根本进不了 V_HIT，
         * 所以这里只需要如实打印；万一历史数据里真有这种记录，
         * 也必须显示成「无判词」而不是「已确认」。 */
        sb.append("verdict=").append(s.hitVerdict.isEmpty() ? "（无判词，非已确认）" : s.hitVerdict);
        sb.append(" connSsid=").append(s.hitSsid.isEmpty() ? "?" : s.hitSsid);
        sb.append(" connBssid=").append(s.hitBssid.isEmpty() ? "?" : s.hitBssid);
        sb.append(" ip=").append(s.hitIp.isEmpty() ? "(无)" : s.hitIp);
        sb.append(" online=").append(s.hitOnline ? 1 : 0);
        sb.append(" confirm=").append(s.hitConfirm);
        sb.append(" netId=").append(s.hitNetId).append("/base=").append(s.baseNetId);
        if (!s.hitFacts.isEmpty()) sb.append(" facts=").append(s.hitFacts);
        return sb.toString();
    }

    public static boolean shouldStop(Session s) {
        return V_HIT.equals(s.verdict) || V_UNSUPPORTED.equals(s.verdict)
                || V_NO_PIN.equals(s.verdict) || V_AP_LOCKED.equals(s.verdict)
                || V_NO_WINDOW.equals(s.verdict) || V_LOCKED_NOW.equals(s.verdict);
    }

    /** 样本中位数（时序基线）。 */
    static long median(java.util.List<Long> v) {
        if (v == null || v.isEmpty()) return -1;
        java.util.List<Long> c = new java.util.ArrayList<>(v);
        java.util.Collections.sort(c);
        return c.get(c.size() / 2);
    }

    /** 每分钟尝试次数（UI 速率 / ETA 用）。 */
    public static double ratePerMin(Session s) {
        if (s == null || s.tried <= 0 || s.totalMs <= 0) return 0;
        return s.tried * 60000.0 / s.totalMs;
    }

    public static boolean shouldBackoff(Session s) {
        return V_LOCKED.equals(s.verdict);
    }

    // ---------------- 展示辅助 ----------------

    /** 把毫秒数说成人话；超过一天就明确说「天」。 */
    public static String human(long ms) {
        if (ms <= 0) return "—";
        long sec = ms / 1000;
        if (sec < 60) return sec + "s";
        long min = sec / 60;
        if (min < 60) return min + "min";
        long hour = min / 60;
        if (hour < 24) return hour + "h" + (min % 60) + "m";
        return (hour / 24) + "d" + (hour % 24) + "h";
    }

    /** 剩余时间估算。样本不足时返回 null，让界面显示「估算中」。 */
    public static String eta(Session s, int remaining) {
        if (s == null || remaining <= 0 || s.avgMs() <= 0) return null;
        return human(s.avgMs() * remaining);
    }

    /** 判定 → 文案（双语）。 */
    public static String verdictText(String verdict, boolean zh) {
        if (V_LOCKED_NOW.equals(verdict)) {
            return zh ? "目标已把我们锁住（关联骤降 / beacon 报 AP Setup Locked）—— 等待或重启路由后再试"
                      : "Target locked us out (assoc collapsed / AP Setup Locked)";
        }
        if (V_NO_WINDOW.equals(verdict)) {
            return zh ? "AP 当前不在 WPS 配对窗口（连续多次连关联都没进）"
                      : "AP is not in a WPS pairing window";
        }
        if (V_NO_PIN.equals(verdict)) {
            return zh ? "该 AP 未声明 PIN 输入能力，PIN 攻击无意义"
                      : "AP declares no PIN-input method — PIN attack is moot";
        }
        if (V_AP_LOCKED.equals(verdict)) {
            return zh ? "该 AP 处于 WPS 锁定状态（AP Setup Locked）"
                      : "AP is WPS-locked (AP Setup Locked)";
        }
        if (V_UNSUPPORTED.equals(verdict)) {
            return zh ? "该 AP 不接受 WPS 配对（关联即被断）"
                      : "This AP does not accept WPS pairing";
        }
        if (V_LOCKED.equals(verdict)) {
            return zh ? "疑似触发 AP 锁定，已暂停"
                      : "AP appears rate-limited — paused";
        }
        if (V_HIT.equals(verdict)) {
            return zh ? "已命中" : "PIN found";
        }
        return zh ? "进行中" : "Running";
    }
}
