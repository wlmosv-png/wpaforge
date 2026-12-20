package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.ui.AmberTheme;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;

import io.github.wlmosv_png.wpaforge.ui.DictIcons;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.wlmosv_png.wpaforge.audit.Candidate;
import io.github.wlmosv_png.wpaforge.audit.DictRule;
import io.github.wlmosv_png.wpaforge.audit.BuiltinDicts;
import io.github.wlmosv_png.wpaforge.audit.BuiltinMerge;
import io.github.wlmosv_png.wpaforge.audit.DictSources;
import io.github.wlmosv_png.wpaforge.audit.DerivedDicts;
import io.github.wlmosv_png.wpaforge.audit.DictStore;
import io.github.wlmosv_png.wpaforge.audit.DictPlan;
import io.github.wlmosv_png.wpaforge.audit.DictTrash;
import io.github.wlmosv_png.wpaforge.audit.AttemptLedger;
import io.github.wlmosv_png.wpaforge.audit.TriedSet;
import io.github.wlmosv_png.wpaforge.audit.PlanFilterStats;
import io.github.wlmosv_png.wpaforge.audit.PhoneDictPlan;
import io.github.wlmosv_png.wpaforge.audit.RateModel;
import io.github.wlmosv_png.wpaforge.audit.PhoneSegs;
import io.github.wlmosv_png.wpaforge.audit.TaskQueue;
import io.github.wlmosv_png.wpaforge.audit.SourceRank;
import io.github.wlmosv_png.wpaforge.ui.NetDialog;

/**
 * 字典管理。列表 / 查看 / 编辑 / 新建 / 导入 / 合并 / 删除。
 * 全部在设备上操作纯文本文件，用户可随时用文件管理器查看。
 */
public class DictActivity extends Activity {

    private static final int BG       = AmberTheme.BG;
    private static final int SURFACE  = AmberTheme.CARD;
    private static final int ACCENT   = AmberTheme.ACCENT;
    private static final int TEXT     = AmberTheme.TEXT;
    private static final int TEXT_DIM = AmberTheme.TEXT_DIM;
    private static final int DANGER   = AmberTheme.DANGER;
    private static final int OK_GREEN = AmberTheme.OK;

    private static final int REQ_PICK = 2001;

    /**
     * 是否展开「临时产物」分组。
     *
     * <p>派生产物是缓存（由目标 + 线索就能重算），默认**折叠成一行**，
     * 免得主列表被一次性产物淹没；要看/要删时点开。
     */
    private boolean showDerived = false;

    /**
     * 是否展开「多字典计划」卡片（第一批：默认折叠）。
     *
     * <p>计划卡片含开关/去重/每本进度等一堆信息，全展开会占掉半屏，
     * 把真正要看的字典列表挤下去。默认只给一行摘要，点开才看细节。
     * 这是界面折叠，不碰任何计划数据：成员、顺序、开关照常生效。
     */
    private boolean showPlan = false;

    /** 计划成员的绝对路径 -> 1 起顺序号（用于行内「计划 #N」徽标）。每次 refresh 重算。 */
    private final java.util.Map<String, Integer> planOrderByPath = new java.util.HashMap<>();

    /** 本机各字典的历史战绩（{@link SourceRank}）。懒加载 + 有历史记录变更时才重算 */
    private Map<String, io.github.wlmosv_png.wpaforge.audit.SourceRank.Stat> rankStats =
            new HashMap<>();
    private long rankLoadedAt = 0;
    private boolean rankLoading = false;

    private LinearLayout listBox;
    private TextView pathLabel;
    private TextView statLabel;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private float dp;
    /** 选中的字典（用于合并） */
    private final List<DictStore.Entry> selected = new ArrayList<>();

    /* ── 列表的筛选 / 排序 / 多选模式 ────────────────────────────────
     * 32 本字典、7 MB 的时候，用户要的是"按大小排，先跑小的"和
     * "哪些跑过、别重复跑"。所以列表必须能筛能排，而不是一个平铺的清单。 */
    private enum Filter { ALL, TRIED, UNTRIED }
    private enum SortBy { SIZE, NAME, RECENT, HITS }
    private Filter filter = Filter.ALL;
    /**
     * 默认按**本机真实战绩**排（{@link io.github.wlmosv_png.wpaforge.audit.SourceRank}）。
     * 没有历史时它退化成「小表优先」—— 试错成本最低，也是个合理的默认。
     */
    private SortBy sortBy = SortBy.HITS;

    /** 是否处于多选模式 —— 有模式才有分层：顶部报已选、底部升操作条 */
    private boolean selectMode = false;
    private LinearLayout selectBar;
    private TextView selectCount;

    /**
     * 每本字典的跑过进度：绝对路径 → {已跑条数, 总条数}。
     * 数据来自**任务队列**（Task.dictPath + offset/dictSize），不需要新增任何存储。
     */
    private final java.util.Map<String, int[]> progress = new java.util.HashMap<>();
    /** 每本字典最近用过的时间（毫秒），同样来自任务队列 */
    private final java.util.Map<String, Long> lastUsed = new java.util.HashMap<>();
    /**
     * 条数缓存：key = 路径 + 文件大小。
     * 没有它的话，每次 refresh（切筛选、勾选、返回页面）都会把每个文件重数一遍 ——
     * 7 MB 目录还好，几百 MB 的字典就是灾难。
     */
    private final java.util.Map<String, Integer> lineCountCache = new java.util.HashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        L.init(this);
        dp = getResources().getDisplayMetrics().density;
        buildUi();
        // 旧版单一计划文件 → 按目标分文件（一次性，幂等，不删旧文件）
        try { DictPlan.migrateLegacy(this); } catch (Throwable ignored) {}
        // 首次启动释放内置字典（后台做，不卡界面）
        new Thread(() -> {
            int migrated = DictStore.migrateFromOldDir();
            if (migrated > 0) {
                ui.post(() -> {
                    Toast.makeText(this, L.s("已从旧目录迁移 ", "Migrated ") + migrated + L.s(" 个字典", " dictionaries from the old folder"),
                            Toast.LENGTH_LONG).show();
                    refresh();
                });
            }
            if (BuiltinDicts.needsRelease(this)) {
                BuiltinDicts.Result r = BuiltinDicts.release(this);
                // 释放后立刻迁移历史英文名（2026-12-05 文件身份整改）。
                // 迁移只做「英文名 → 中文名」且目标不存在、内容未被改过的情况，
                // 失败不删任何文件。
                final int renamedLegacy = BuiltinDicts.migrateLegacyNames(this);
                ui.post(() -> {
                    String msg = r.message;
                    if (renamedLegacy > 0) {
                        msg += L.s("，另有 " + renamedLegacy + " 本按旧英文名释放的已改为中文名",
                                ", " + renamedLegacy + " legacy English-named file(s) renamed");
                    }
                    Toast.makeText(this, L.s("已释放内置字典：", "Built-in dictionaries restored: ") + msg,
                            Toast.LENGTH_LONG).show();
                    refresh();
                });
            }
            /* 停用资产对账（2026-12-05 全系统审计 A-08）。
             *
             * release() 被 .builtin_v<n> 标记挡住后就不再跑，于是「后来才被标
             * ARCHIVED」的资产（真机实证：09 中文高频口令）永远留在字典目录里，
             * 而同批 ARCHIVED 的 02/10 早已在回收站。
             *
             * reconcileRetired 只做 ARCHIVED 清理、无标记短路、幂等，
             * 判据与 release() 完全一致（只清能证明是我们放的、用户没改过的）。
             * 每次进字典管理页跑一次即可自愈。 */
            final int retired = BuiltinDicts.reconcileRetired(this);
            if (retired > 0) {
                ui.post(() -> Toast.makeText(this,
                        L.s("已把 " + retired + " 本停用字典移入回收站",
                                retired + " retired dictionary(ies) moved to trash"),
                        Toast.LENGTH_SHORT).show());
            }
        }).start();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回前台重读一次任务队列：刚跑完一本字典回来，徽标要立刻变
        progressLoadedAt = 0L;
        refresh();
    }

    private int px(float v) { return Math.round(v * dp); }

    /**
     * 字节数 → 人读的体积，**单位跟着量级走**。
     *
     * <p>原来顶部统计写死成 MB 取整，30 本字典合起来约 175 KB 就被显示成
     * 「0 MB」—— 数字没错，但看起来像 bug。字典是文本，KB 级才是常态。
     */
    static String sizeText(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 100) {
            return String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
        }
        return (bytes / 1024 / 1024) + " MB";
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(io.github.wlmosv_png.wpaforge.ui.GlassKit.ambient(this));

        // ── 标题区 ──
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(px(20), px(44), px(20), px(4));

        TextView t = new TextView(this);
        t.setText(L.s("字典管理", "Dictionary management"));
        t.setTextSize(AmberTheme.FS_STAT);
        t.setTextColor(TEXT);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.addView(t);

        // 目录路径：很长，所以中间省略 + 点一下复制（不占视觉重心）
        pathLabel = new TextView(this);
        pathLabel.setTextSize(AmberTheme.FS_MICRO);
        pathLabel.setTextColor(AmberTheme.TEXT_FAINT);
        pathLabel.setSingleLine(true);
        pathLabel.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        pathLabel.setPadding(0, px(2), 0, px(2));
        pathLabel.setOnClickListener(v -> copyPath());
        head.addView(pathLabel);

        statLabel = new TextView(this);
        statLabel.setTextSize(AmberTheme.FS_SMALL);
        statLabel.setTextColor(ACCENT);
        head.addView(statLabel);

        /* ── 主/次按钮 ────────────────────────────────────────────
         * 上一版把主入口（新建/导入/在线）藏在右下角一个「+」里，
         * 却把「搜索」做成铺满整行的实心琥珀按钮 —— 视觉权重正好反了。
         * 现在：主操作 = 添加字典（实心），次要 = 搜索（描边）。 */
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, px(10), 0, px(2));
        /* 三个按钮等分后每个只有约 304 px 宽（1080 / 3 - 间距）。
         *
         * 真机实测：中文「+  添加字典」在这个宽度下**换行成两行**，
         * 按钮高度从 135 px 涨到 196 px，与另两个不齐（截图 o208）。
         *
         * 修法：① 文案缩为「+ 添加」（与「搜索」「资产」同长度量级）；
         *       ② 三个按钮统一 setSingleLine + 统一高度，任何语言下都不换行。 */
        Button add = AmberTheme.action(this, dp,
                L.s("+ 添加", "+ Add"), AmberTheme.BTN_PRIMARY);
        add.setOnClickListener(v -> showAddMenu());
        /* 三个按钮等分（2026-12-05）。旧版前两个 WRAP_CONTENT、
         * 第三个 MATCH_PARENT 独占一行；现在统一 weight=1 三等分，
         * 任何语言下都不会溢出，也不额外占高度。 */
        btnRow.addView(add, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button search = AmberTheme.action(this, dp,
                L.s("搜索", "Search"), AmberTheme.BTN_SECONDARY);
        search.setOnClickListener(v -> showSearchPicker());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = px(8);
        btnRow.addView(search, slp);

        /* 数据集中心入口（2026-12-05 修正布局）。
         *
         * <h3>为什么从「独占整行」改成「并入按钮行」</h3>
         * 1.9.80 第一版把它做成 MATCH_PARENT 独占一行，真机实测列表起始位置
         * 从 y=511 掉到 y=670 —— 头部多吃 159 px（+31%），一屏少看 1~2 本字典。
         *
         * 而它是**高级管理功能**（看资产统计/审计/归档），不是日常操作。
         * 用户日常是「选字典 → 跑」，不该为它让出 159 px。
         *
         * 现在并入按钮行，作为第三个次要按钮，标签缩为「资产」：
         *   [+ 添加字典] [搜索] [资产]
         * 视觉权重低于主操作，但仍一屏可见（不需要滚动才发现）。
         *
         * 用 weight=1 三等分，任何语言下都不会溢出。 */
        Button hub = AmberTheme.action(this, dp,
                L.s("资产", "Assets"), AmberTheme.BTN_SECONDARY);
        hub.setOnClickListener(v -> showAssetHub());
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hlp.leftMargin = px(8);
        btnRow.addView(hub, hlp);

        /* 三个按钮统一「单行 + 固定高度」（2026-12-05 真机修正）。
         * 不设单行时，长文案在窄宽度下换行会把按钮撑高、与兄弟不齐。 */
        for (int i = 0; i < btnRow.getChildCount(); i++) {
            View ch = btnRow.getChildAt(i);
            if (ch instanceof Button) {
                Button btn = (Button) ch;
                btn.setSingleLine(true);
                btn.setEllipsize(android.text.TextUtils.TruncateAt.END);
                ViewGroup.LayoutParams lp = btn.getLayoutParams();
                lp.height = px(46);
                btn.setLayoutParams(lp);
            }
        }
        head.addView(btnRow);
        root.addView(head);

        FrameLayout stage = new FrameLayout(this);

        ScrollView sv = new ScrollView(this);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(px(12), px(6), px(12), px(112));
        sv.addView(listBox, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        stage.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ── 底部多选操作条（只在多选模式出现）──
        selectBar = new LinearLayout(this);
        selectBar.setOrientation(LinearLayout.HORIZONTAL);
        selectBar.setGravity(Gravity.CENTER_VERTICAL);
        selectBar.setVisibility(View.GONE);
        selectBar.setPadding(px(14), px(10), px(14), px(10));
        selectBar.setBackground(roundBgStroked(AmberTheme.CARD_2,
                AmberTheme.ACCENT_EDGE, AmberTheme.RADIUS_CARD, 1f));

        selectCount = new TextView(this);
        selectCount.setTextSize(AmberTheme.FS_MONO);
        selectCount.setTextColor(TEXT);
        selectBar.addView(selectCount, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        selectBar.addView(miniBtn(L.s("加入计划", "Add to plan"), ACCENT, v -> planAddSelected()));
        selectBar.addView(miniBtn(L.s("合并", "Merge"), AmberTheme.TEXT_DIM, v -> doMerge()));
        selectBar.addView(miniBtn(L.s("删除", "Delete"), AmberTheme.DANGER,
                v -> confirmDeleteSelected()));
        selectBar.addView(miniBtn(L.s("取消", "Cancel"), AmberTheme.TEXT_DIM,
                v -> exitSelectMode()));

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        blp.setMargins(px(12), 0, px(12), px(18));
        stage.addView(selectBar, blp);

        root.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    // ================================================================ 多字典计划

    /**
     * 多字典计划卡片（列表顶部）。
     *
     * <h3>第一批：默认折叠</h3>
     * 计划卡片含开关/去重/每本进度，全展开占半屏，把字典列表挤下去。
     * 默认只给一行摘要（几本 / 当前第几本 / 进度），点标题或箭头才展开细节。
     * 折叠是纯界面行为，计划数据（成员/顺序/开关）不因折叠而变。
     *
     * <h3>界面用语约定</h3>
     * 这里只用用户能理解的说法：「多字典计划」「已证实错误」「没确定的」。
     * 不出现 L1/L2/L3、账本、候选、targetKey 这些内部术语。
     */
    /**
     * 计划卡片的摘要行（唯一构造点）。
     *
     * @see #renderPlanCard() 里关于「两页互斥暗示」的说明
     */
    private String planSummaryText(DictPlan p) {
        final int pct = Math.round(p.progress() * 100);
        final String policy = p.autoAdvance
                ? L.s("自动连跑", "auto-advance") : L.s("单本停", "stop each");
        final String count = L.f("%d 本", "%d dictionaries", p.items.size());

        if (p.state.isTerminal()) {
            /* 终态：说清「已结束 / 结论」，并指出还能做什么。
             * 不写「当前第 K 本」—— 终止的计划没有当前。 */
            final String label = DictPlan.stateLabel(p.state);
            return L.f("%s · 已结束（%s）· 进度 %d%% · 想再跑请先重置进度",
                    "%s · finished (%s) · %d%% · reset progress to run again",
                    count, label, pct);
        }
        if (p.state == DictPlan.State.RUNNING) {
            return L.f("%s · 正在跑第 %d 本 · 进度 %d%% · %s",
                    "%s · running #%d · %d%% · %s",
                    count, p.displayIndex(), pct, policy);
        }
        if (p.state == DictPlan.State.PAUSED) {
            return L.f("%s · 已暂停在第 %d 本 · 进度 %d%% · %s",
                    "%s · paused at #%d · %d%% · %s",
                    count, p.displayIndex(), pct, policy);
        }
        /* IDLE / BLOCKED / ERROR：计划本身还没开跑（或跑不动）。 */
        return L.f("%s · %s · 进度 %d%% · %s",
                "%s · %s · %d%% · %s",
                count, DictPlan.stateLabel(p.state), pct, policy);
    }

    /**
     * 计划成员的条数自愈（1.9.116）。
     *
     * <h3>为什么必须自愈而不是只在加入时填</h3>
     * {@code DictPlan.Item.dictSize} 只在 {@link #addEntriesToPlan} 里写一次。
     * 旧版本加入的成员、或从别处（破解页、恢复路径）派生的成员，这个字段是 0，
     * 于是计划卡片显示成「0/0」，而同一本字典在下方列表里明明写着
     * 「20 万条」—— 同一屏两个数字打架。
     *
     * <p>更严重的是它不只是显示问题：{@code DictPlan.Item.progress()} 里
     * {@code if (dictSize <= 0) return 0f}，于是整份计划的「进度」永远 0%，
     * 摘要行也一直是「进度 0%」。
     *
     * <p>所以这里做一次**幂等回填**：文件还在就现场数一遍并落盘。
     * 数条数走 {@code DictStore} 的缓存（key = 路径@大小），重复调用几乎零成本；
     * 只有确实有变化时才 save，不会在每次刷新时写盘。
     *
     * @return 被回填的成员数
     */
    private int healPlanItemSizes(DictPlan p) {
        if (p == null || p.items.isEmpty()) return 0;
        /* 终态计划的活动成员必须在**读入时**也收敛（1.9.116）。
         *
         * 1.9.115 的 settleMembers() 只挂在 apply() 与 planStop() 两个**写入**路径上，
         * 于是历史遗留修不掉：真机上 b6a937d41cc3b 这份计划顶层是 STOPPED、
         * 第 1 本却还是 PAUSED，一直显示「计划已结束 + 第 1 本 已暂停」。
         *
         * 收敛是幂等的，且只有真的改了才落盘，所以放在读取路径上成本为零。
         */
        if (p.state.isTerminal() && p.settleMembers() > 0) {
            p.save(DictPlan.fileFor(this, planKey()));
        }
        int healed = 0;
        for (DictPlan.Item it : p.items) {
            if (it == null) continue;
            if (it.dictSize > 0) continue;
            if (it.path == null || it.path.isEmpty()) continue;
            java.io.File f = new java.io.File(it.path);
            if (!f.isFile()) continue;
            final long n = DictStore.count(f);
            if (n <= 0) continue;
            it.dictSize = (int) Math.min(Integer.MAX_VALUE, n);
            healed++;
        }
        if (healed > 0) p.save(DictPlan.fileFor(this, planKey()));
        return healed;
    }

    private void renderPlanCard() {
        DictPlan p = DictPlan.load(DictPlan.fileFor(this, planKey()));
        /* 先把缺的条数补齐再渲染 —— 否则「0/0」和下方列表的「20 万条」同屏打架
         * （见 healPlanItemSizes 的说明）。 */
        healPlanItemSizes(p);

        // 计划成员的绝对路径 -> 1 起顺序号（行内「计划 #N」徽标用）。
        // 路径即计划当前真实引用的文件；改名/移动会让计划引用失效，徽标也随之消失，
        // 这与「计划还能不能续跑」是同一事实，不粉饰。
        planOrderByPath.clear();
        for (int i = 0; i < p.items.size(); i++) {
            String path = p.items.get(i).path;
            if (path != null && !path.isEmpty()) planOrderByPath.put(path, i + 1);
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(14), px(12), px(14), px(12));
        card.setBackground(roundBgStroked(AmberTheme.CARD_2,
                AmberTheme.ACCENT_EDGE, AmberTheme.RADIUS_CARD, 1f));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = px(10);
        card.setLayoutParams(clp);

        // ── 头部：标题 + 折叠箭头（整行可点，点了就展开/收起）──
        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(L.s("多字典计划", "Multi-dictionary plan"));
        title.setTextSize(AmberTheme.FS_TITLE);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        headRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText(showPlan ? "▲" : "▼");
        arrow.setTextSize(AmberTheme.FS_BODY);
        arrow.setTextColor(AmberTheme.TEXT_DIM);
        arrow.setPadding(px(8), px(4), px(4), px(4));
        headRow.addView(arrow);
        card.addView(headRow);

        // ── 摘要行：空计划给引导，有计划给「几本 / 当前第几本 / 进度」──
        TextView hint = new TextView(this);
        /* 摘要行必须按**计划状态**说真话（1.9.116）。
         *
         * 旧实现只有两种说法：空计划给引导，非空一律「共 N 本 · 当前第 K 本 ·
         * 进度 X%」。于是真机出现这句：
         * <pre>
         *   破解页： 上一份多字典计划已结束（3 本 · 已停止）
         *   字典管理：共 3 本 · 当前第 1 本 · 进度 0% · 自动连跑     ← 像在等着跑
         * </pre>
         * 两页对同一份计划给出互斥的暗示：一边说结束了，一边说正在排队。
         * 用户按后者去点「开始破解」，却被告知「计划已结束」。
         *
         * <p>现在按状态分支，并且终态计划**不说「当前第 K 本」** ——
         * 终止的计划没有「当前」，只有「上次停在」。
         */
        hint.setText(p.items.isEmpty()
                ? L.s("还没有添加字典。长按下面的字典加入，或展开后点「加入选中」。",
                "No dictionaries yet. Long-press one below, or expand and use \"Add selected\".")
                : planSummaryText(p));
        hint.setTextSize(AmberTheme.FS_SMALL);
        hint.setTextColor(TEXT_DIM);
        hint.setPadding(0, px(4), 0, px(8));
        card.addView(hint);

        headRow.setOnClickListener(v -> { showPlan = !showPlan; refresh(); });

        // 折叠态到此为止：只留标题 + 摘要，不渲染明细与开关。
        if (!showPlan) {
            listBox.addView(card);
            return;
        }

        // ── 展开态：每本一行（序号 / 名称 / 进度 / 上移下移 / 移除）──
        for (int i = 0; i < p.items.size(); i++) {
            final int idx = i;
            DictPlan.Item it = p.items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, px(4), 0, px(4));

            TextView nm = new TextView(this);
            boolean active = (i == p.index);
            nm.setText((i + 1) + ". " + it.name + "   " + it.offset + "/" + it.dictSize);
            nm.setTextSize(AmberTheme.FS_MONO);
            nm.setTextColor(active ? ACCENT : TEXT);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            row.addView(nm, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.addView(miniBtn("↑", TEXT_DIM, v -> {
                if (planEdit().move(idx, -1)) { planEditSave(); refresh(); }
            }));
            row.addView(miniBtn("↓", TEXT_DIM, v -> {
                if (planEdit().move(idx, +1)) { planEditSave(); refresh(); }
            }));
            row.addView(miniBtn("×", AmberTheme.DANGER, v -> {
                DictPlan q = planEdit();
                q.removeAt(idx);
                planEditSave();
                refresh();
            }));
            card.addView(row);
        }

        // ── 主操作 ──
        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, px(8), 0, 0);
        acts.addView(miniBtn(L.s("加入选中", "Add selected"), ACCENT, v -> planAddSelected()));
        acts.addView(miniBtn(L.s("清空", "Clear"), AmberTheme.TEXT_DIM, v -> {
            DictPlan.delete(this, planKey());
            // 一并作废本计划的残留任务（不动字典文件、triedSet、账本）
            try { io.github.wlmosv_png.wpaforge.audit.TaskQueue.stopPlanTasks(this); }
            catch (Throwable ignored) {}
            refresh();
        }));
        card.addView(acts);

        // ── 自动连跑 ──
        card.addView(planSwitch(
                L.s("自动跑下一本", "Auto-advance"),
                L.s("关：跑完一本就停；开：没命中自动换下一本",
                        "Off: stop after each dictionary; On: continue on a miss"),
                p.autoAdvance, on -> {
                    Prefs.setPlanAutoAdvance(this, on);
                    DictPlan q = planEdit();
                    q.autoAdvance = on;
                    planEditSave();
                    refresh();
                }));

        // ── 跨字典去重档位 ──
        card.addView(planSwitch(
                L.s("省时：跳过上次没跑完的", "Save time: skip undetermined"),
                L.s("关（推荐）：没确定的候选这次会重试",
                        "Off (recommended): undetermined candidates are retried"),
                p.skipPolicyId == 1, on -> requestSkipPolicy(on)));

        // ── 强制重跑 ──
        card.addView(planSwitch(
                L.s("本次强制重跑（不删历史）", "Force re-run (keeps history)"),
                L.s("全部候选都重试一遍，已有的记录保留不动",
                        "Retry every candidate; existing records are kept"),
                p.forceRerun, on -> {
                    DictPlan q = planEdit();
                    q.forceRerun = on;
                    planEditSave();
                    refresh();
                }));

        // ── 跳过数量 / 未确定数量（如实拆开显示）──
        card.addView(planLedgerSummary(p));

        listBox.addView(card);
    }
    /**
     * 取出「正在编辑」的那份计划。
     *
     * <p>必须**先读盘再改再存**，一次编辑一个对象 —— 每次操作都重新 load
     * 一份新的，改动才会落到盘上；直接改刷新时读到的临时副本会静默丢弃。
     */
    private DictPlan planEdit() {
        pendingPlan = DictPlan.load(DictPlan.fileFor(this, planKey()));
        return pendingPlan;
    }

    /** 把 {@link #planEdit()} 取出的那份写回盘上。 */
    private void planEditSave() {
        if (pendingPlan == null) return;
        if (!pendingPlan.save(DictPlan.fileFor(this, planKey()))) {
            Toast.makeText(this, L.s("计划保存失败", "Failed to save the plan"),
                    Toast.LENGTH_SHORT).show();
        }
        pendingPlan = null;
    }

    /** 编辑中的计划（避免每次 save 都重新 load 丢改动）。 */
    private DictPlan pendingPlan;

    /**
     * 把选中的字典加入计划。
     *
     * <p>身份用**完整内容 SHA-256**：同一份内容换个名字再加一次会被拒（提示重复），
     * 而内容改过的同名文件会被当成新字典（进度不沿用）。
     */
    /**
     * 「加入选中」。
     *
     * <h3>1.9.87 修复（P0）：删掉「没选中就全选」的兜底</h3>
     * 旧实现：用户一本都没勾，就 {@code src.addAll(DictStore.scanBoth(this))} ——
     * <b>把目录里所有字典一次性塞进计划</b>。这正是用户说的
     * 「不知道某些字典为什么会被自动加入」的直接来源：他只是点了「加入选中」，
     * 却得到十几本自己从没选过的字典（含已隔离的）。
     *
     * <p>任务书硬要求：**不允许隐式扩大用户选择的字典范围**。
     * 所以现在：没选中任何一本 → 明确提示「请先勾选」，什么都不加。
     */
    private void planAddSelected() {
        // 匹配用 File 身份（绝对路径），不能拿 Entry 跟 String 比 —— 那会恒 false。
        List<DictStore.Entry> src = new ArrayList<>();
        if (!selected.isEmpty()) {
            for (DictStore.Entry e : DictStore.scanBoth(this)) {
                if (isSelected(e)) src.add(e);
            }
        }
        if (src.isEmpty()) {
            Toast.makeText(this,
                    L.s("请先长按字典进入多选，勾选要加入计划的字典",
                        "Long-press a dictionary to multi-select, then pick the ones to add"),
                    Toast.LENGTH_LONG).show();
            return;
        }
        addEntriesToPlan(src);
    }

    /** 某本字典是否在「多选」里（按文件身份，不是按对象引用）。 */
    private boolean isSelected(DictStore.Entry e) {
        for (DictStore.Entry sel : selected) {
            if (sel.file.getAbsolutePath().equals(e.file.getAbsolutePath())) return true;
        }
        return false;
    }

    /**
     * 打开「省时」档之前的风险确认。
     *
     * <p>需求要求：启用前必须显示**跳过数量、未确定数量**和漏掉正确候选的风险。
     * 这里把三个数字与那条风险一次说清，用户点「启用」才真的生效 ——
     * 不做「先开了再说」。
     */
    private void requestSkipPolicy(boolean on) {
        if (!on) {
            DictPlan q = DictPlan.load(DictPlan.fileFor(this, planKey()));
            q.skipPolicyId = 0;
            q.save(DictPlan.fileFor(this, planKey()));
            Prefs.setSkipPolicyId(this, 0);
            refresh();
            return;
        }
        final String key = planKey();
        final DictPlan plan = DictPlan.load(DictPlan.fileFor(this, key));
        final java.util.List<File> files = planDictFiles(plan);
        // 真实候选交集（第七节）：后台流式统计，避免大字典卡界面。
        new Thread(() -> {
            PlanFilterStats st;
            int ledgerUndetermined;
            try {
                TriedSet tried = TriedSet.load(TriedSet.fileFor(this, key));
                AttemptLedger lg = AttemptLedger.load(AttemptLedger.fileFor(this, key));
                ledgerUndetermined = lg.countUndetermined();
                st = PlanFilterStats.compute(files, tried, lg,
                        AttemptLedger.SkipPolicy.SAVE_TIME, PlanFilterStats.DEFAULT_CAP);
            } catch (Throwable t) {
                st = PlanFilterStats.empty("读取失败");
                ledgerUndetermined = 0;
            }
            final PlanFilterStats fs = st;
            final int lu = ledgerUndetermined;
            ui.post(() -> showSkipPolicyRisk(key, fs, lu));
        }, "wpaforge-skip-risk").start();
    }

    /** 「省时」档的风险确认（数字全部来自**真实候选交集**）。 */
    private void showSkipPolicyRisk(final String key, final PlanFilterStats st, int ledgerUndetermined) {
        int proven = st.reliable ? st.confirmedWrong : 0;
        int undetermined = st.reliable ? st.undetermined : ledgerUndetermined;
        String scope = st.reliable
                ? L.s("（按计划内 " + st.totalCandidates + " 条候选算出的真实交集）",
                      " (real intersection over " + st.totalCandidates + " plan candidates)")
                : L.s("（账本总量；候选统计暂不可用：" + st.note + "）",
                      " (ledger totals; candidate stats unavailable: " + st.note + ")");

        String msg = L.s("这个开关会跳过「上次跑过、但没跑出结果」的候选。\n\n"
                        + "本目标已记录" + scope + "：\n"
                        + "· 已证实错误（一定会跳过）：" + proven + " 条\n"
                        + "· 没跑出结果（开了才跳过）：" + undetermined + " 条\n\n"
                        + "风险：如果上次是因为信号差、路由器退避，或者你中途中断，"
                        + "正确的密码可能就在这 " + undetermined + " 条里 —— "
                        + "开了这次就不会再试它们。\n\n"
                        + "建议只在网络稳定、上一轮完整跑完时使用。",
                "This skips candidates that ran last time but produced no result.\n\n"
                        + "Recorded for this network" + scope + ":\n"
                        + "· proven wrong (always skipped): " + proven + "\n"
                        + "· undetermined (skipped only if on): " + undetermined + "\n\n"
                        + "Risk: if last run hit weak signal, router back-off or a manual "
                        + "stop, the correct passphrase may be among those "
                        + undetermined + " — with this on they will not be retried.\n\n"
                        + "Only use it when the network was stable and the last run "
                        + "finished cleanly.");
        /* U-03 统一（2026-12-05）：系统 AlertDialog → NetDialog。 */
        final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("开启「省时」的风险", "Risk of \"save time\""), msg);
        d.setNegative(L.s("保持关闭", "Keep off"), dd -> refresh());
        d.setPositive(L.s("我了解，启用", "Enable"), dd -> {
            DictPlan q = DictPlan.load(DictPlan.fileFor(this, planKey()));
            q.skipPolicyId = 1;
            q.save(DictPlan.fileFor(this, planKey()));
            Prefs.setSkipPolicyId(this, 1);
            refresh();
        });
        d.show();
    }

    /** 当前目标键（计划文件、账本、triedSet 同源）；没选目标时为空串 → 计划落 unbound。 */
    private String planKey() {
        String key = Prefs.targetKey(this);
        return key == null ? "" : key;
    }

    /**
     * 「本次会跳过多少条」——必须拆开显示。
     *
     * <p>「跳过 120 条」对用户没有信息量：119 条已证实错误和 120 条全是没确定
     * 是完全不同的两件事。所以这里永远分两行给出，并把「没确定的」单独标色。
     */
    private View planLedgerSummary(DictPlan p) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, px(8), 0, 0);

        final String key = p.targetKey.isEmpty() ? Prefs.targetKey(this) : p.targetKey;

        final TextView a = new TextView(this);
        a.setTextSize(AmberTheme.FS_SMALL);
        a.setTextColor(TEXT_DIM);
        box.addView(a);

        final TextView b = new TextView(this);
        b.setTextSize(AmberTheme.FS_SMALL);
        b.setTextColor(OK_GREEN);
        box.addView(b);

        if (key == null || key.isEmpty()) {
            a.setText(L.s("尚未绑定目标网络：先在上面选一个 Wi-Fi",
                    "No target network bound yet"));
            b.setText("");
            return box;
        }
        a.setText(L.s("正在按计划候选统计…", "Computing plan candidate stats…"));
        b.setText("");

        // 真实交集统计（第七节）：必须按**计划内真实候选**算，不能用账本总量。
        // 字典可能很大，所以放后台线程流式统计，算完再回主线程填字。
        final java.util.List<File> files = planDictFiles(p);
        final int policyId = p.skipPolicyId;
        new Thread(() -> {
            final PlanFilterStats st;
            try {
                TriedSet tried = TriedSet.load(TriedSet.fileFor(this, key));
                AttemptLedger lg = AttemptLedger.load(AttemptLedger.fileFor(this, key));
                int ledgerTotal = lg.count(AttemptLedger.Level.CONFIRMED_WRONG)
                        + lg.countUndetermined();
                st = PlanFilterStats.compute(files, tried, lg,
                        AttemptLedger.SkipPolicy.of(policyId), PlanFilterStats.DEFAULT_CAP);
                final int lt = ledgerTotal;
                ui.post(() -> applyPlanStats(a, b, st, policyId, lt));
            } catch (Throwable t) {
                ui.post(() -> {
                    a.setText(L.s("暂不可统计（读取失败）", "Stats unavailable (read failed)"));
                    b.setText("");
                });
            }
        }, "wpaforge-plan-stats").start();

        return box;
    }

    /** 计划内字典文件列表。 */
    private java.util.List<File> planDictFiles(DictPlan p) {
        java.util.List<File> out = new java.util.ArrayList<>();
        if (p == null) return out;
        for (DictPlan.Item it : p.items) {
            if (it == null || it.path == null || it.path.isEmpty()) continue;
            out.add(new File(it.path));
        }
        return out;
    }

    /** 把真实交集统计写进两行文字。 */
    private void applyPlanStats(TextView a, TextView b, PlanFilterStats st,
                                int policyId, int ledgerTotal) {
        if (!st.reliable) {
            a.setText(L.s("本目标记录 " + ledgerTotal + " 条（账本总量）",
                    "This network: " + ledgerTotal + " ledger records"));
            b.setText(L.s("暂不可统计：" + (st.note.isEmpty() ? "数据不足" : st.note),
                    "Stats unavailable: " + (st.note.isEmpty() ? "not enough data" : st.note)));
            b.setTextColor(AmberTheme.TEXT_DIM);
            return;
        }
        a.setText(L.s("计划内候选 " + st.totalCandidates + " 条 · 真实交集：已证实错误 "
                        + st.confirmedWrong + " · 没跑出结果 " + st.undetermined,
                "Plan candidates " + st.totalCandidates + " · real intersection: "
                        + st.confirmedWrong + " proven · " + st.undetermined + " undetermined"));
        a.setTextColor(TEXT_DIM);
        b.setText(L.s("本次将跳过 " + st.willSkip + " 条 · 实际待执行 " + st.willRun + " 条"
                        + (policyId == 1 && st.undetermined > 0
                            ? "（含 " + st.undetermined + " 条没跑出结果的）" : ""),
                "Will skip " + st.willSkip + " · will run " + st.willRun
                        + (policyId == 1 && st.undetermined > 0
                            ? " (incl. " + st.undetermined + " undetermined)" : "")));
        b.setTextColor(policyId == 1 && st.undetermined > 0 ? DANGER : OK_GREEN);
    }

    /** 一行标题 + 副标题 + 开关。 */
    private View planSwitch(String title, String sub, boolean on,
                            java.util.function.Consumer<Boolean> onSet) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, px(8), 0, 0);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(AmberTheme.FS_ACTION);
        t.setTextColor(TEXT);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((cb, v) -> onSet.accept(v));
        row.addView(sw);
        box.addView(row);

        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(AmberTheme.FS_SMALL);
        s.setTextColor(TEXT_DIM);
        box.addView(s);
        return box;
    }

    /** 底部操作条上的小按钮（比 chip 更紧凑） */
    private Button miniBtn(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_BODY);
        b.setTextColor(color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(px(12), px(8), px(12), px(8));
        b.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = px(8);
        b.setLayoutParams(lp);
        return b;
    }

    /** 路径太长，点一下复制 —— 比让用户用手指去选更实用 */
    private void copyPath() {
        java.io.File dir = DictStore.defaultDir(this);
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("path", dir.getAbsolutePath()));
            Toast.makeText(this, L.s("路径已复制", "Path copied"), Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 「+ 添加字典」：**只放"新增"这一类动作**。
     *
     * <p>上一版这个按钮打开的是 12 项的大杂烩（新建/导入/下载/搜索/合并/刷新/换目录/清空…），
     * 用户点「添加」看到「清空全部字典」是会害怕的。管理类动作挪到「管理」里。
     */
    /**
     * 添加字典（2026-11-15 按**意图**重排）。
     *
     * <p>原来 8 项平铺，且是按「我们怎么实现」排的（建表 / 建规则 / 生成…），
     * 外加上一行用文字假装分节的「── 管理 ──」。现在分三组、每组给一句人话标题，
     * 组内按实际使用频率排：**先「从别处拿一本」，再「自己造一本」，最后「高级」**。
     * 所有动作一个没少、名字没改，只是不再让用户读完 8 行才能做决定。
     */
    private void showAddMenu() {
        NetDialog d = new NetDialog(this, L.s("添加字典", "Add dictionary"), null);

        d.addHint(L.s("从别处拿一本", "Get one from somewhere else"));
        d.addItem(L.s("从手机导入文件", "Import a file from the device"),
                dd -> pickFile());
        d.addItem(L.s("插入内置字典", "Restore built-in dictionaries"),
                dd -> releaseBuiltin());
        d.addItem(L.s("已停用的内置字典（查看原因）", "Retired built-ins (why)"),
                dd -> showRetiredBuiltins());
        d.addItem(L.s("在线字典来源", "Online dictionary sources"),
                dd -> showOnlineSources());

        d.addHint(L.s("自己造一本", "Build one yourself"));
        d.addItem(L.s("手机号字典（智能向导）", "Mobile-number dictionary (guided)"),
                dd -> showPhoneDictWizard());
        d.addItem(L.s("生成精华包（内置去重合并）", "Build essential pack (de-duplicated)"),
                dd -> buildEssentialPack());
        d.addItem(L.s("手写一张表", "Hand-write a list"),
                dd -> dialogNewPlain());

        d.addHint(L.s("高级与整理", "Advanced and housekeeping"));
        d.addItem(L.s("新建规则（按区间批量生成）", "New rule (range-generated)"),
                dd -> dialogNewRule());
        d.addItem(L.s("管理字典（合并 / 清空 / 回收站）", "Manage (merge / clear / trash)"),
                dd -> showActionSheet());

        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /** 管理类操作（换目录/清空/合并/刷新等） */
    // ---------------- 字典内容搜索 ----------------

    /** 搜索入口：先选一本字典 */
    private void showSearchPicker() {
        final List<DictStore.Entry> all = DictStore.scanBoth(this);
        if (all.isEmpty()) {
            Toast.makeText(this, L.s("还没有字典", "no dictionaries yet"), Toast.LENGTH_SHORT).show();
            return;
        }
        NetDialog d = new NetDialog(this, L.s("搜索哪本字典？", "Search which dictionary?"), null);
        for (DictStore.Entry e : all) {
            final DictStore.Entry picked = e;
            d.addItem(e.name + "   (" + e.sizeLabel() + ")", dd -> showSearchDialog(picked));
        }
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /** 搜索对话框：关键词 + 匹配方式（点一下轮换） */
    private void showSearchDialog(final DictStore.Entry e) {
        final NetDialog dlg = new NetDialog(this, L.s("搜索 ", "Search ") + e.name, null);
        final EditText kw = dlg.addField(L.s("关键词", "Keyword"), "");
        final int[] mode = {io.github.wlmosv_png.wpaforge.audit.DictSearch.MODE_CONTAINS};
        final Button modeBtn = chip(
                L.s("匹配方式：", "Match: ")
                        + io.github.wlmosv_png.wpaforge.audit.DictSearch.modeLabel(mode[0]),
                v -> {
                    mode[0] = (mode[0] + 1) % 4;
                    ((Button) v).setText(L.s("匹配方式：", "Match: ")
                            + io.github.wlmosv_png.wpaforge.audit.DictSearch.modeLabel(mode[0]));
                });
        dlg.addView(modeBtn);
        dlg.addHint(L.s("点上面的按钮切换：包含 / 前缀 / 后缀 / 正则。",
                "Tap the button above to switch: contains / prefix / suffix / regex."));
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.setPositive(L.s("搜索", "Search"), d -> {
            String k = kw.getText().toString().trim();
            if (k.isEmpty()) {
                Toast.makeText(this, L.s("请输入关键词", "enter a keyword"), Toast.LENGTH_SHORT).show();
                return;
            }
            dlg.dismiss();
            runSearch(e, k, mode[0]);
        });
        dlg.show();
    }

    /** 执行搜索：读出内容 → 纯逻辑匹配（带条数上限） */
    private void runSearch(final DictStore.Entry e, final String kw, final int mode) {
        new Thread(() -> {
            final List<String> lines = DictStore.readLines(e.file);
            final List<io.github.wlmosv_png.wpaforge.audit.DictSearch.Match> hits =
                    io.github.wlmosv_png.wpaforge.audit.DictSearch.search(
                            lines, kw, mode, io.github.wlmosv_png.wpaforge.audit.DictSearch.DEFAULT_LIMIT);
            final int total = lines.size();
            ui.post(() -> showSearchResult(e, kw, mode, hits, total));
        }, "wpaforge-dict-search").start();
    }

    /** 结果：行号 + 内容；点一条复制，也可只保留命中项生成新字典 */
    private void showSearchResult(final DictStore.Entry e, String kw, int mode,
                                  final List<io.github.wlmosv_png.wpaforge.audit.DictSearch.Match> hits,
                                  int total) {
        String head = L.s(
                "在 " + total + " 条里按「" + io.github.wlmosv_png.wpaforge.audit.DictSearch.modeLabel(mode)
                        + "」匹配「" + kw + "」，找到 " + hits.size() + " 条"
                        + (hits.size() >= io.github.wlmosv_png.wpaforge.audit.DictSearch.DEFAULT_LIMIT
                        ? "（已达显示上限）" : ""),
                total + " entries, " + io.github.wlmosv_png.wpaforge.audit.DictSearch.modeLabel(mode)
                        + " match for \"" + kw + "\": " + hits.size());
        NetDialog d = new NetDialog(this, L.s("搜索结果", "Search results"), head);
        if (hits.isEmpty()) {
            d.setPositive(L.s("知道了", "Got it"), null);
        } else {
            for (final io.github.wlmosv_png.wpaforge.audit.DictSearch.Match m : hits) {
                d.addItem(L.s("第 " + m.lineNo + " 行   ", "#" + m.lineNo + "   ") + m.text, dd -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("pw", m.text));
                    }
                    Toast.makeText(this, L.s("已复制该条", "copied"), Toast.LENGTH_SHORT).show();
                });
            }
            d.setNegative(L.s("关闭", "Close"), null);
            d.setPositive(L.s("只保留命中项", "Keep only hits"), dd -> keepOnlyHits(e, kw, mode));
        }
        d.show();
    }

    /** 把命中的行导出成一本新字典（原字典不动） */
    private void keepOnlyHits(final DictStore.Entry e, final String kw, final int mode) {
        new Thread(() -> {
            List<String> lines = DictStore.readLines(e.file);
            List<io.github.wlmosv_png.wpaforge.audit.DictSearch.Match> hits =
                    io.github.wlmosv_png.wpaforge.audit.DictSearch.search(lines, kw, mode, 0);
            List<String> out = new ArrayList<>();
            for (io.github.wlmosv_png.wpaforge.audit.DictSearch.Match m : hits) out.add(m.text);
            if (out.isEmpty()) {
                ui.post(() -> Toast.makeText(this, L.s("没有命中项", "no hits"),
                        Toast.LENGTH_SHORT).show());
                return;
            }
            final File f = new File(DictStore.defaultDir(this), e.name + "-筛选.txt");
            boolean ok = DictStore.save(f, out);
            final int n = out.size();
            ui.post(() -> {
                Toast.makeText(this, ok
                                ? L.s("已生成新字典，共 " + n + " 条", "created a new dictionary: " + n)
                                : L.s("生成失败", "failed"),
                        Toast.LENGTH_SHORT).show();
                refresh();
            });
        }, "wpaforge-dict-filter").start();
    }

    private void showActionSheet() {
        NetDialog d = new NetDialog(this, L.s("字典操作", "Dictionary actions"), null);
        d.addItem(L.s("新建字典（空白普通表）", "New dictionary (blank list)"),
                dd -> dialogNewPlain());
        d.addItem(L.s("新建规则（区间批量生成）", "New rule (range-generated)"),
                dd -> dialogNewRule());
        d.addItem(L.s("从手机导入文件", "Import file from device"),
                dd -> pickFile());
        d.addItem(L.s("在线字典来源", "Online dictionary sources"),
                dd -> showOnlineSources());
        d.addItem(L.s("搜索字典内容", "Search inside a dictionary"),
                dd -> showSearchPicker());
        d.addItem(L.s("合并所选（自动去重）", "Merge selected (de-duplicated)"),
                dd -> doMerge());
        d.addItem(L.s("刷新列表", "Refresh list"), dd -> refresh());
        d.addItem(L.s("打开字典目录", "Open dictionary folder"), dd -> openFolder());
        d.addItem(L.s("选择字典目录", "Choose dictionary folder"),
                dd -> pickDictDir());
        d.addItem(L.s("恢复默认目录", "Reset to default folder"),
                dd -> resetDictDir());
        d.addItem(L.s("释放内置字典", "Restore built-in dictionaries"),
                dd -> releaseBuiltin());
        d.addItem(L.s("回收站", "Trash"),
                dd -> showTrash());
        d.addItem(L.s("清空全部字典", "Delete all dictionaries"),
                dd -> confirmClearAll());
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /** 等分权重布局参数 */
    private LinearLayout.LayoutParams weight1() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = px(8);
        return lp;
    }

    /** 两行操作按钮：主标题 + 小字说明 */
    private LinearLayout actionBtn(String title, String hint, View.OnClickListener l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(roundBgStroked(AmberTheme.CARD_2, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        box.setPadding(px(8), px(14), px(8), px(14));
        box.setClickable(true);
        box.setOnClickListener(l);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(AmberTheme.FS_ACTION);
        t.setTextColor(ACCENT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        box.addView(t);

        TextView h = new TextView(this);
        h.setText(hint);
        h.setTextSize(AmberTheme.FS_MICRO);
        h.setTextColor(TEXT_DIM);
        h.setGravity(Gravity.CENTER);
        h.setPadding(0, px(3), 0, 0);
        box.addView(h);

        return box;
    }

    /** 「更多」菜单 */
    private void showMoreMenu() {
        NetDialog d = new NetDialog(this, L.s("更多操作", "More actions"), null);
        d.addItem(L.s("刷新列表", "Refresh list"), dd -> refresh());
        d.addItem(L.s("打开字典目录", "Open dictionary folder"), dd -> openFolder());
        d.addItem(L.s("释放内置字典", "Restore built-in dictionaries"), dd -> releaseBuiltin());
        d.addItem(L.s("清空全部字典", "Delete all dictionaries"), dd -> confirmClearAll());
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    private static final int REQ_PICK_DIR = 2101;

    /**
     * 让用户选一个可写目录存字典。
     *
     * 为什么必需：Android 11+ 的 scoped storage 下，普通应用
     * 建不了 /sdcard/Download 下的新目录，程序会自动退到应用
     * 私有外部目录（Android/data/<pkg>/files/dict/）—— 那个路径
     * **文件管理器里看不到**，用户会以为释放失败了。
     */
    private void pickDictDir() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(i, REQ_PICK_DIR);
        } catch (Throwable t) {
            Toast.makeText(this, L.s("本机不支持选目录",
                    "This device does not support folder picking"), Toast.LENGTH_LONG).show();
        }
    }

    /** 处理用户选中的字典目录 */
    private void handlePickedDir(Intent data) {
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {}
        String path = uriToPath(uri);
        if (path == null) {
            NetDialog.info(this, L.s("无法使用该目录", "Cannot use that folder"),
                    L.s("选中的目录无法转成可写路径。\n\n"
                                    + "建议在手机存储里先建一个文件夹，"
                                    + "再选它。",
                            "That folder cannot be turned into a writable path.\n\n"
                                    + "Create a folder in device storage first, then pick it."));
            return;
        }
        File dir = new File(path, "WPAForge-dict");
        if (!dir.exists() && !dir.mkdirs()) {
            NetDialog.info(this, L.s("无法写入", "Not writable"),
                    L.s("选中的目录写不进去。\n",
                            "The selected folder is not writable.\n") + dir.getAbsolutePath());
            return;
        }
        DictStore.setDir(this, dir);
        refresh();
        Toast.makeText(this, L.s("已切换到: ", "Now using: ") + dir.getAbsolutePath(),
                Toast.LENGTH_LONG).show();
    }

    /** content URI → 真实路径；转不了返回 null */
    private static String uriToPath(Uri uri) {
        try {
            String p = uri.getPath();
            if (p == null) return null;
            int i = p.indexOf(": ");
            if (i >= 0) return p.substring(i + 2);
            final String[] IDS = {"/tree/primary:", "/tree/", "/document/primary:", "/document/"};
            for (String marker : IDS) {
                int j = p.indexOf(marker);
                if (j >= 0) {
                    String tail = p.substring(j + marker.length());
                    if (tail.startsWith("/")) return tail;
                    return "/sdcard/" + tail;
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private void resetDictDir() {
        DictStore.clearDir(this);
        refresh();
        Toast.makeText(this, L.s("已恢复自动选择目录",
                "Folder selection reset to automatic"), Toast.LENGTH_SHORT).show();
    }

    /**
     * 数据资产中心总览（1.9.88 重设计）。
     *
     * <h3>为什么重做</h3>
     * 旧版用「生命周期」维度组织：启用 / 隔离 / 归档。但用户看到 16 项、11 项「启用」，
     * 完全不知道其中 5 项是规则模板（只有 4 行配置）、1 项是模板（展开 0 条）、
     * 1 项是派生数据（含隐私线索）、1 项是生成器产物。这些是**用途**差异，
     * 不是状态差异 —— 用状态表达用途，用户永远看不懂。
     *
     * <p>新版按**普通用户能看懂的问题**组织：
     * <pre>
     *   ① 我能直接用的字典有几本？（固定词表 + 已配置的规则）
     *   ② 需要先填参数才能用的？（规则模板）
     *   ③ 需要注意的？（来源不明 / 含重复 / 含杂质）
     *   ④ 已经不参与执行的？（你停用的 / 归档的 / 文件缺失的）
     * </pre>
     * 每个数字都有明确口径，且**资产数 ≠ 可用字典数**。
     *
     * <p>本页只读展示 + 进入详情。所有破坏性操作都在详情页里，带影响范围说明。
     */
    private void showAssetHub() {
        final java.util.List<DictStore.Entry> all = DictStore.scanBoth(this);
        final io.github.wlmosv_png.wpaforge.audit.AssetStore store =
                io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                        io.github.wlmosv_png.wpaforge.audit.AssetStore
                                .fileFor(getFilesDir()));
        final java.util.List<File> trashed = DictTrash.list(DictStore.defaultDir(this));

        /* ---- 分类计数（口径明确，互斥）---- */
        int wordlists = 0;      // 固定词表（启用）
        int rules = 0;          // 规则（启用且能展开）
        int templates = 0;      // 模板（启用但展开 0 条）
        int derived = 0;        // 派生数据
        int generator = 0;      // 生成器产物
        int quarantined = 0;    // 你停用的
        int missing = 0;        // 文件缺失
        int warn = 0;           // 启用项里 needsWarning 的
        final java.util.List<DictStore.Entry> needReview = new ArrayList<>();
        for (DictStore.Entry e : all) {
            io.github.wlmosv_png.wpaforge.audit.AssetMeta m = effectiveMetaOf(e, store);
            if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.QUARANTINED) {
                quarantined++;
                continue;
            }
            if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.MISSING) {
                missing++;
                continue;
            }
            /* 启用项按**用途角色**细分 */
            io.github.wlmosv_png.wpaforge.audit.DictCount c = e.count();
            io.github.wlmosv_png.wpaforge.audit.AssetRole.Kind role =
                    io.github.wlmosv_png.wpaforge.audit.AssetRole.of(
                            e.name, e.isRule, c.validRecordCount > 0,
                            e.file.getAbsolutePath().contains("/files/WPAForge-dict"));
            switch (role) {
                case TEMPLATE: templates++; break;
                case DERIVED:   derived++;   break;
                case GENERATOR: generator++; break;
                case RULE:      rules++;     break;
                default:        wordlists++; break;
            }
            if (m.needsWarning()) {
                warn++;
                needReview.add(e);
            }
        }
        final int enabled = wordlists + rules + templates + derived + generator;
        final int usable = wordlists + rules + derived + generator;   // 排除模板
        final int total = all.size() + trashed.size();

        StringBuilder body = new StringBuilder();
        body.append(L.s("共 " + total + " 项数据（含回收站）\n\n",
                total + " data items (trash included)\n\n"));

        body.append(L.s("【能直接用的字典】", "[Directly usable dictionaries]")).append('\n');
        body.append(L.s("· 固定词表 " + wordlists + " 本（选中就能跑）\n",
                "· " + wordlists + " wordlists (ready to run)\n"));
        body.append(L.s("· 区间规则 " + rules + " 本（按范围展开成字典）\n",
                "· " + rules + " range rules (expand to a dictionary)\n"));
        body.append(L.s("· 派生数据 " + derived + " 本（按目标生成，含你的线索）\n",
                "· " + derived + " derived (from target, includes your hints)\n"));
        body.append(L.s("· 生成器产物 " + generator + " 本\n",
                "· " + generator + " generator output\n"));
        body.append(L.s("  小计 " + usable + " 本可参与执行\n\n",
                "  subtotal " + usable + " runnable\n\n"));

        body.append(L.s("【需要先配置才能用的】", "[Need setup first]")).append('\n');
        if (templates > 0) {
            body.append(L.s("· " + templates + " 个规则模板（还没填参数，现在跑不了）\n\n",
                    "· " + templates + " rule template(s) (no parameters yet)\n\n"));
        } else {
            body.append(L.s("· 无\n\n", "· none\n\n"));
        }

        body.append(L.s("【已经不参与执行的】", "[Not in execution]")).append('\n');
        body.append(L.s("· 你停用的 " + quarantined + " 项\n",
                "· " + quarantined + " quarantined by you\n"));
        body.append(L.s("· 文件缺失 " + missing + " 项\n",
                "· " + missing + " missing file\n"));
        body.append(L.s("· 已归档（回收站）" + trashed.size() + " 项，可恢复\n\n",
                "· " + trashed.size() + " archived in trash, recoverable\n\n"));

        body.append(L.s("【需要留意的】", "[Worth checking]")).append('\n');
        if (warn > 0) {
            body.append(L.s("· 启用项里有 " + warn + " 项来源未确认或含重复/杂质\n",
                    "· " + warn + " enabled item(s) have unconfirmed source or duplicates\n"));
        } else {
            body.append(L.s("· 无\n", "· none\n"));
        }
        body.append(L.s("\n资产数 ≠ 可用字典数：规则模板和已停用项都不参与执行。",
                "\nItems ≠ runnable: templates and quarantined are excluded."));

        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this,
                        L.s("数据资产中心", "Data asset center"), body.toString());

        d.addHint(L.s("点一本查看详情与操作", "Tap one for details & actions"));
        for (final DictStore.Entry e : all) {
            final io.github.wlmosv_png.wpaforge.audit.AssetMeta m = effectiveMetaOf(e, store);
            final io.github.wlmosv_png.wpaforge.audit.DictCount c = e.count();
            final io.github.wlmosv_png.wpaforge.audit.AssetRole.Kind role =
                    io.github.wlmosv_png.wpaforge.audit.AssetRole.of(
                            e.name, e.isRule, c.validRecordCount > 0,
                            e.file.getAbsolutePath().contains("/files/WPAForge-dict"));
            String badge = roleBadge(role, m);
            d.addItem(L.s(e.name + "   · " + badge, e.name + "   · " + badge),
                    dd -> showAssetDetail(e, store));
        }
        if (!trashed.isEmpty()) {
            d.addHint(L.s("回收站（已归档，可恢复）", "Trash (archived, recoverable)"));
            for (final File f : trashed) {
                final String nm = f.getName().replaceAll("\\.(txt|lst|dic)$", "");
                d.addItem(L.s(nm + "   · 已归档 · 可恢复", nm + "   · archived · recoverable"),
                        dd -> showTrash());
            }
        }
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();
    }

    /** 首页清单行的角色徽标（普通用户语言）。 */
    private String roleBadge(io.github.wlmosv_png.wpaforge.audit.AssetRole.Kind role,
                             io.github.wlmosv_png.wpaforge.audit.AssetMeta m) {
        if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.QUARANTINED) {
            return L.s("已停用", "disabled");
        }
        if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.MISSING) {
            return L.s("文件缺失", "missing");
        }
        switch (role) {
            case TEMPLATE:  return L.s("模板·需先配置", "template");
            case DERIVED:   return L.s("派生数据", "derived");
            case GENERATOR: return L.s("生成器产物", "generator");
            case RULE:      return L.s("区间规则", "rule");
            default:        return L.s("可执行", "runnable");
        }
    }

    /** 取某本的生效元数据：持久化优先，回退到内置默认。 */
    private io.github.wlmosv_png.wpaforge.audit.AssetMeta effectiveMetaOf(
            DictStore.Entry e, io.github.wlmosv_png.wpaforge.audit.AssetStore store) {
        io.github.wlmosv_png.wpaforge.audit.AssetMeta fallback = e.meta();
        io.github.wlmosv_png.wpaforge.audit.AssetId id = e.assetId();
        return id == null ? fallback : store.effectiveMeta(id, fallback);
    }

    /**
     * 某资产与其它资产的内容重复关系（1.9.88）。
     *
     * <p>计算是**真实内容比对**：读全部文件、去重、求交集。
     * 只报告「完全相同」与「高重叠」两类值得用户关心的关系；
     * 轻微重叠（<20%）不打扰。
     */
    private String dupeRelationsFor(DictStore.Entry me,
                                    io.github.wlmosv_png.wpaforge.audit.AssetStore store) {
        try {
            final java.util.List<DictStore.Entry> all = DictStore.scanBoth(this);
            java.util.List<String> names = new ArrayList<>();
            java.util.List<String> shas = new ArrayList<>();
            java.util.List<java.util.Set<String>> sets = new ArrayList<>();
            for (DictStore.Entry e : all) {
                names.add(e.name);
                String h = io.github.wlmosv_png.wpaforge.audit.DictPlan.sha256Of(e.file);
                shas.add(h == null ? "" : h);
                java.util.List<String> lines = new ArrayList<>();
                try {
                    BufferedReader br = new BufferedReader(new InputStreamReader(
                            new java.io.FileInputStream(e.file), java.nio.charset.StandardCharsets.UTF_8));
                    String ln;
                    while ((ln = br.readLine()) != null) lines.add(ln);
                    br.close();
                } catch (Throwable ignored) { }
                sets.add(io.github.wlmosv_png.wpaforge.audit.AssetDupes.toSet(lines));
            }
            java.util.List<io.github.wlmosv_png.wpaforge.audit.AssetDupes.Pair> rels =
                    io.github.wlmosv_png.wpaforge.audit.AssetDupes.analyze(names, shas, sets);
            StringBuilder sb = new StringBuilder();
            boolean found = false;
            for (io.github.wlmosv_png.wpaforge.audit.AssetDupes.Pair p : rels) {
                if (!p.a.equals(me.name) && !p.b.equals(me.name)) continue;
                found = true;
                String other = p.a.equals(me.name) ? p.b : p.a;
                sb.append(L.s("· 与「" + other + "」：" + p.describeZh() + "\n",
                        "· vs \"" + other + "\": " + p.describeEn() + "\n"));
            }
            if (!found) {
                sb.append(L.s("· 与其它数据没有明显重复\n",
                        "· No significant duplication with others\n"));
            }
            return sb.toString();
        } catch (Throwable t) {
            return L.s("· 重复关系计算失败\n", "· dup analysis failed\n");
        }
    }

    /**
     * 数据详情页（1.9.88 重设计）。
     *
     * <p>按普通用户能理解的问题组织，六个区块：
     * 用途 / 数据 / 来源 / 质量 / 重复关系 / 操作。
     * 技术术语（生命周期 / 质量维度 / 来源维度）只在末尾的「详细诊断」里保留。
     */
    private void showAssetDetail(final DictStore.Entry e,
                                 final io.github.wlmosv_png.wpaforge.audit.AssetStore store) {
        final io.github.wlmosv_png.wpaforge.audit.AssetMeta m = effectiveMetaOf(e, store);
        final io.github.wlmosv_png.wpaforge.audit.DictCount c = e.count();
        final io.github.wlmosv_png.wpaforge.audit.AssetId id = e.assetId();
        final io.github.wlmosv_png.wpaforge.audit.AssetRole.Kind role =
                io.github.wlmosv_png.wpaforge.audit.AssetRole.of(
                        e.name, e.isRule, c.validRecordCount > 0,
                        e.file.getAbsolutePath().contains("/files/WPAForge-dict"));

        StringBuilder sb = new StringBuilder();

        /* ── 1. 这是什么 / 能不能用 ── */
        sb.append(L.s("【这是什么】\n", "[What is this]\n"));
        sb.append(L.s("· " + io.github.wlmosv_png.wpaforge.audit.AssetRole.explainZh(role) + "\n",
                "· " + io.github.wlmosv_png.wpaforge.audit.AssetRole.explainEn(role) + "\n"));
        if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.QUARANTINED) {
            sb.append(L.s("· 状态：你已停用（不参与执行）\n",
                    "· Status: disabled by you\n"));
        } else if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.MISSING) {
            sb.append(L.s("· 状态：文件缺失（记录还在，文件不见了）\n",
                    "· Status: file missing\n"));
        } else if (io.github.wlmosv_png.wpaforge.audit.AssetRole.needsSetup(role)) {
            sb.append(L.s("· 状态：需要先填参数才能用\n",
                    "· Status: needs setup\n"));
        } else {
            sb.append(L.s("· 状态：可参与执行\n", "· Status: runnable\n"));
        }
        sb.append(L.s("· 文件：" + e.file.getAbsolutePath() + "（" + e.sizeLabel() + "）\n",
                "· File: " + e.file.getAbsolutePath() + " (" + e.sizeLabel() + ")\n"));

        /* ── 2. 数据量 ── */
        sb.append("\n").append(L.s("【数据量】\n", "[Data]\n"));
        sb.append(c.detail());

        /* ── 3. 来源 ── */
        sb.append("\n").append(L.s("【来源】\n", "[Source]\n"));
        String pnote = m.provenanceNote();
        if (pnote.isEmpty()) {
            sb.append(L.s("· 来源无法确认（不是数据无效，只是不知道从哪来的）\n",
                    "· Source cannot be confirmed (data may still be valid)\n"));
        } else {
            sb.append(L.s("· " + pnote + "\n", "· " + pnote + "\n"));
        }

        /* ── 4. 质量 ── */
        sb.append("\n").append(L.s("【质量】\n", "[Quality]\n"));
        String qnote = m.qualityNote();
        if (qnote.isEmpty()) {
            sb.append(L.s("· 未审计 —— 不做任何质量判断，不因此降低推荐度\n",
                    "· Not audited — no judgement, no penalty\n"));
        } else {
            sb.append(qnote).append('\n');
        }
        if (c.invalidRecordCount > 0) {
            sb.append(L.s("· 长度/字符不合规：" + c.invalidRecordCount + " 条\n",
                    "· Bad length/charset: " + c.invalidRecordCount + "\n"));
        }
        if (c.duplicateRecordCount > 0) {
            sb.append(L.s("· 文件内重复：" + c.duplicateRecordCount + " 条\n",
                    "· Duplicates inside: " + c.duplicateRecordCount + "\n"));
        }

        /* ── 5. 重复关系（跨资产）── */
        sb.append("\n").append(L.s("【与其它数据的关系】\n", "[Relations to others]\n"));
        sb.append(dupeRelationsFor(e, store));

        /* ── 6. 详细诊断（保留技术口径，供追溯）── */
        sb.append("\n").append(L.s("【详细诊断】\n", "[Technical]\n"));
        sb.append(L.s("· 生命周期: " + m.lifecycleLabel()
                + " · 质量: " + m.qualityLabel()
                + " · 来源: " + m.provenanceLabel() + "\n",
                "· lifecycle: " + m.lifecycleLabel()
                + " · quality: " + m.qualityLabel()
                + " · provenance: " + m.provenanceLabel() + "\n"));
        if (id != null) {
            sb.append(L.s("· 资产 ID: " + id.value + "\n", "· asset ID: " + id.value + "\n"));
        }
        java.util.List<io.github.wlmosv_png.wpaforge.audit.AssetStore.MigrationRecord> migs =
                id == null ? new ArrayList<>() : store.migrationsOf(id);
        if (!migs.isEmpty()) {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                    "MM-dd HH:mm", java.util.Locale.ROOT);
            sb.append(L.s("· 变更记录:\n", "· changes:\n"));
            for (io.github.wlmosv_png.wpaforge.audit.AssetStore.MigrationRecord r : migs) {
                sb.append("    ").append(fmt.format(new java.util.Date(r.at)))
                        .append(' ').append(r.result).append('\n');
            }
        }

        final String body = sb.toString();
        final io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this, e.name, body);

        // ── 6. 管理操作 ──
        if (m.lifecycle == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.ENABLED) {
            d.addItem(L.s("停用（隔离，不发布）", "Quarantine (unpublish)"),
                    dd -> applyLifecycle(e, store,
                            io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.QUARANTINED));
            d.addItem(L.s("归档（移入回收站，可恢复）", "Archive (move to trash, recoverable)"),
                    dd -> applyLifecycle(e, store,
                            io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.ARCHIVED));
        } else if (m.lifecycle
                == io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.QUARANTINED) {
            d.addItem(L.s("重新启用", "Re-enable"),
                    dd -> applyLifecycle(e, store,
                            io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle.ENABLED));
        }
        d.addItem(L.s("查看内容", "View contents"), dd -> viewDict(e));
        d.addItem(L.s("统计（抽样）", "Stats (sampled)"), dd -> showStats(e));
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();
    }

    /**
     * 应用生命周期变更并给出回执。
     *
     * <p><b>只改元数据，不动文件</b> —— 归档的语义是「不发布」，
     * 不是「删掉」。真正的文件移动由用户显式点「移入回收站」触发。
     */
    private void applyLifecycle(final DictStore.Entry e,
                                final io.github.wlmosv_png.wpaforge.audit.AssetStore store,
                                final io.github.wlmosv_png.wpaforge.audit.AssetMeta.Lifecycle target) {
        final io.github.wlmosv_png.wpaforge.audit.AssetId id = e.assetId();
        if (id == null) {
            Toast.makeText(this, L.s("无法确定资产身份", "Cannot determine asset identity"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final io.github.wlmosv_png.wpaforge.audit.AssetMeta cur = effectiveMetaOf(e, store);
        io.github.wlmosv_png.wpaforge.audit.AssetLifecycle.Result r =
                io.github.wlmosv_png.wpaforge.audit.AssetLifecycle.setLifecycle(
                        store, io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()),
                        id, target, cur.quality, cur.provenance, "");
        Toast.makeText(this, r.ok
                        ? L.s("已" + target.name(), "Set to " + target.name())
                        : L.s("操作失败: " + r.message, "Failed: " + r.message),
                Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void releaseBuiltin() {
        new Thread(() -> {
            BuiltinDicts.Result r = BuiltinDicts.release(this);
            ui.post(() -> {
                NetDialog.info(this, L.s("释放内置字典", "Restore built-in dictionaries"), r.message);
                refresh();
            });
        }).start();
    }

    /**
     * 「已停用的内置字典」说明页（2026-12-05 字典体系整改）。
     *
     * <p>用户升级后发现某本内置字典不见了，这里给名字 + 状态 + 原因三件套。
     * 目的不是解释技术细节，而是回答「我的东西是不是丢了」——
     * 答案是不会：文件仍在，归档的在回收站，隔离的原处未动。
     */
    private void showRetiredBuiltins() {
        java.util.List<BuiltinDicts.Item> retired = BuiltinDicts.retiredItems();
        if (retired.isEmpty()) {
            NetDialog.info(this, L.s("已停用的内置字典", "Retired built-ins"),
                    L.s("目前没有被停用的内置字典。", "Nothing is retired right now."));
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(L.s("以下内置字典已被停用或隔离，文件都没有删除。\n\n",
                "The following built-ins are retired or quarantined. No file was deleted.\n\n"));
        for (BuiltinDicts.Item it : retired) {
            boolean archived = it.status == BuiltinDicts.Status.ARCHIVED;
            sb.append("· ").append(it.name())
                    .append(archived ? L.s("（已归档）", " (archived)")
                            : L.s("（已隔离）", " (quarantined)"))
                    .append('\n');
            String note = it.statusNote();
            if (!note.isEmpty()) sb.append("  ").append(note).append('\n');
            sb.append("  ").append(archived
                            ? L.s("位置：字典目录的回收站，可恢复",
                                    "Where: the trash under the dictionary folder; recoverable")
                            : L.s("位置：仍在字典目录中，仅不发布",
                                    "Where: still in the dictionary folder, just not published"))
                    .append('\n');
        }
        NetDialog.info(this, L.s("已停用的内置字典", "Retired built-ins"), sb.toString());
    }

    /**
     * 回收站：列出、恢复、彻底删除。
     *
     * <p>移入回收站的字典不占主列表，这里统一管理。恢复是「搬回字典目录」，
     * 不改变计划成员身份；彻底删除才是真正不可恢复的动作，单独二次确认。
     */
    private void showTrash() {
        // 每本恢复/清空后都**关掉旧弹窗、按新列表重开**，保证连续恢复多本时
        // 列表实时刷新（旧实现 keepOpen 不刷新，已恢复的项还挂在上面，再点会报失败）。
        showTrashDialog(DictTrash.list(DictStore.defaultDir(this)));
    }

    private void showTrashDialog(final java.util.List<File> trash) {
        NetDialog d = new NetDialog(this, L.s("回收站", "Trash"),
                trash.isEmpty()
                        ? L.s("回收站是空的。", "The trash is empty.")
                        : L.s("共 " + trash.size() + " 个文件。点一条恢复，或底部清空。",
                                trash.size() + " file(s). Tap one to restore, or clear below."));
        for (final File f : trash) {
            final String shown = f.getName().replaceAll("\\.(txt|lst|dic)$", "");
            d.addItem(L.s("恢复 ", "Restore ") + shown, dd -> {
                File back = DictTrash.restore(DictStore.defaultDir(this), f);
                Toast.makeText(this, back != null
                                ? L.s("已恢复", "Restored")
                                : L.s("恢复失败", "Restore failed"), Toast.LENGTH_SHORT).show();
                refresh();
                // 重开回收站：列表已随 restore 变化，旧弹窗里那个条目已失效。
                showTrashDialog(DictTrash.list(DictStore.defaultDir(this)));
            });
        }
        d.setNegative(L.s("关闭", "Close"), null);
        if (!trash.isEmpty()) {
            d.setDanger(L.s("清空回收站（不可恢复）", "Empty trash (permanent)"), dd -> {
                int n = DictTrash.purgeAll(DictStore.defaultDir(this));
                Toast.makeText(this, L.s("已彻底删除 " + n + " 个文件", "Permanently deleted " + n),
                        Toast.LENGTH_SHORT).show();
                refresh();
                showTrashDialog(DictTrash.list(DictStore.defaultDir(this)));
            });
        }
        d.show();
    }

    private void confirmClearAll() {
        NetDialog d = new NetDialog(this, L.s("清空全部字典", "Move all to trash"),
                L.s("将把字典目录里的所有字典文件移入回收站，可随时恢复；不会立刻永久删除。",
                        "Moves every dictionary file into the trash; nothing is permanently deleted."));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setDanger(L.s("全部移入回收站", "Move all to trash"), dd -> {
            java.util.List<DictStore.Entry> list = DictStore.scanBoth(this);
            int n = 0;
            int failed = 0;
            for (DictStore.Entry e : list) {
                /* 回收站必须建在**文件自己所在的目录**下（2026-12-05，P0）。
                 *
                 * 旧实现固定用 DictStore.defaultDir(this)（/sdcard/...）。
                 * 私有目录字典在 /data/data/...，两者不在同一文件系统，
                 * File.renameTo 跨设备必返 false（EXDEV: Invalid cross-device link），
                 * 于是「移入回收站」对私有字典**完全无效**：
                 * 计数不变、文件还在、.trash 为空、也不报错。
                 *
                 * 真机实测两次复现。现在按文件所在目录取回收站，
                 * 并在失败时如实计数。 */
                if (DictTrash.trash(e.file.getParentFile(), e.file) != null) n++;
                else failed++;
            }
            Toast.makeText(this, L.s("已移入 " + n + " 个文件"
                            + (failed > 0 ? "，" + failed + " 个失败（已保留）" : ""),
                    "Moved " + n + " file(s)"
                            + (failed > 0 ? ", " + failed + " failed (kept)" : "")),
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
        d.show();
    }

    private Button chip(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_BODY);
        b.setTextColor(AmberTheme.ON_ACCENT);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(px(16), px(10), px(16), px(10));
        b.setBackground(roundBg(ACCENT, AmberTheme.RADIUS_BTN));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(10);
        b.setLayoutParams(lp);
        io.github.wlmosv_png.wpaforge.ui.UiKit.enableTapHaptic(b);
        return b;
    }

    // ---------------- 列表 ----------------

    private void refresh() {
        File dir = DictStore.defaultDir(this);
        pathLabel.setText(dir.getAbsolutePath());
        listBox.removeAllViews();
        renderPlanCard();

        /* 必须扫两处（2026-12-04）：
         * 含画像的派生产物写在应用私有目录（不在公共 Download），
         * 只扫 defaultDir 会让用户刚派生的字典在列表里完全消失。
         * 真机实测过：私有目录有 1 个派生文件，这里显示「共 14 本」。
         *
         * 路径行仍然显示公共目录（那是用户能自己放文件的地方），
         * 但列表要把私有目录那份也列出来 —— 并在下面给它标一个来源徽标。 */
        List<DictStore.Entry> entries = DictStore.scanBoth(this);
        loadRankStatsIfStale();
        pruneSelection(entries);
        loadProgressIfStale();
        loadMissingLineCounts(entries);
        sortEntries(entries);

        List<DictStore.Entry> shown = new ArrayList<>();
        for (DictStore.Entry e : entries) {
            boolean tried = progress.containsKey(e.file.getAbsolutePath());
            if (filter == Filter.TRIED && !tried) continue;
            if (filter == Filter.UNTRIED && tried) continue;
            shown.add(e);
        }

        long totalBytes = 0;
        int triedN = 0;
        for (DictStore.Entry e : entries) {
            totalBytes += e.sizeBytes;
            if (progress.containsKey(e.file.getAbsolutePath())) triedN++;
        }
        statLabel.setText(selectMode
                ? L.s("已选 " + selected.size() + " 本", selected.size() + " selected")
                : L.s("共 " + entries.size() + " 本 · " + sizeText(totalBytes)
                                + " · 跑过 " + triedN + " 本",
                        entries.size() + " dictionaries · " + sizeText(totalBytes)
                                + " · " + triedN + " tried"));

        if (entries.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(L.s("目录里还没有字典。\n\n点上面的「+ 添加字典」：\n"
                            + "· 新建普通表，手写几条\n"
                            + "· 新建规则，按区间批量生成（如 00000000→99999999）\n"
                            + "· 从手机里导入 txt\n"
                            + "· 用在线来源下载",
                    "No dictionaries yet.\n\nTap \"+ Add dictionary\" above to create, "
                            + "import or download one."));
            empty.setTextSize(AmberTheme.FS_MONO);
            empty.setTextColor(AmberTheme.TEXT_DIM);
            empty.setLineSpacing(px(5), 1f);
            empty.setBackground(roundBgStroked(AmberTheme.CARD, AmberTheme.EDGE,
                    AmberTheme.RADIUS_CARD, 0.8f));
            empty.setPadding(px(18), px(20), px(18), px(20));
            listBox.addView(empty);
        } else {
            listBox.addView(filterRow(entries.size(), triedN));
            View tl = targetLine();
            if (tl != null) listBox.addView(tl);
            if (shown.isEmpty()) {
                TextView none = new TextView(this);
                none.setText(filter == Filter.TRIED
                        ? L.s("这本网络还没有跑过任何字典。", "Nothing has been tried on this network yet.")
                        : L.s("没有未跑过的字典 —— 都被跑过了。", "No untried dictionaries left."));
                none.setTextSize(AmberTheme.FS_BODY);
                none.setTextColor(AmberTheme.TEXT_DIM);
                none.setPadding(px(4), px(16), px(4), px(16));
                listBox.addView(none);
            } else {
                // 主列表只放「资料」（用户自己下载/导入/新建的字典）；
                // 派生产物归到折叠分组 —— 它们是缓存，不该和资料排在一起
                List<DictStore.Entry> normals = new ArrayList<>();
                List<DictStore.Entry> derived = new ArrayList<>();
                for (DictStore.Entry e : shown) {
                    if (io.github.wlmosv_png.wpaforge.audit.DerivedDicts.isDerivedName(e.name)) {
                        derived.add(e);
                    } else {
                        normals.add(e);
                    }
                }
                for (DictStore.Entry e : normals) listBox.addView(row(e));
                if (!derived.isEmpty()) {
                    listBox.addView(derivedHeader(derived));
                    if (showDerived) for (DictStore.Entry e : derived) listBox.addView(row(e));
                }
            }
        }
        updateSelectBar();
    }

    /** 选择项随列表刷新清理（已删除的字典不该留在选择里） */
    private void pruneSelection(List<DictStore.Entry> entries) {
        List<DictStore.Entry> keep = new ArrayList<>();
        for (DictStore.Entry sel : selected) {
            for (DictStore.Entry cur : entries) {
                if (cur.file.equals(sel.file)) { keep.add(cur); break; }
            }
        }
        selected.clear();
        selected.addAll(keep);
    }

    // ---------------------------------------------------------------- 筛选 / 排序

    /**
     * 读本机战绩（只读历史前 8 列，**不解密**）。
     * 60 秒缓存：这个页面会被反复刷新，每次读盘 + 重排太浪费。
     */
    private void loadRankStatsIfStale() {
        long now = System.currentTimeMillis();
        if (rankLoading) return;
        if (rankLoadedAt > 0 && now - rankLoadedAt < 60000) return;
        rankLoading = true;
        new Thread(() -> {
            Map<String, io.github.wlmosv_png.wpaforge.audit.SourceRank.Stat> m =
                    io.github.wlmosv_png.wpaforge.audit.SourceRank.load(this);
            ui.post(() -> {
                rankStats = m;
                rankLoadedAt = System.currentTimeMillis();
                rankLoading = false;
                refresh();
            });
        }).start();
    }

    /**
     * 「临时产物」分组行：一份计数 + 一个展开开关 + 一个清理入口。
     *
     * <p>为什么不一进来就删：正在排队/正在跑的任务可能正引用着其中某一份，
     * 那些路径必须留着（否则续跑的 offset 对不上）。所以这里先说清
     * 「能清几份、正在进行的有几份」，由用户点。
     */
    private View derivedHeader(final List<DictStore.Entry> derived) {
        long bytes = 0;
        for (DictStore.Entry e : derived) bytes += e.sizeBytes;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStroked(AmberTheme.CARD, AmberTheme.EDGE,
                AmberTheme.RADIUS_CARD, 0.8f));
        box.setPadding(px(12), px(10), px(12), px(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(6);
        box.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(L.s("临时产物 " + derived.size() + " 份 · " + DerivedDicts.sizeLabel(bytes)
                        + "（派生 / 生成，用完可清）",
                "Temporary " + derived.size() + " \u00b7 " + DerivedDicts.sizeLabel(bytes)
                        + " (derived / generated)"));
        t.setTextSize(AmberTheme.FS_BODY);
        t.setTextColor(AmberTheme.TEXT_DIM);
        top.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(miniBtn(showDerived ? L.s("收起", "Hide") : L.s("展开", "Show"),
                AmberTheme.TEXT_DIM, v -> {
                    showDerived = !showDerived;
                    refresh();
                }));
        top.addView(miniBtn(L.s("清理", "Clean up"), AmberTheme.DANGER, v -> confirmCleanDerived()));
        box.addView(top);
        return box;
    }

    /** 一键清理临时产物：先算清「能删几份、有几份正被任务占着」，再让用户确认 */
    private void confirmCleanDerived() {
        File dir = DictStore.defaultDir(this);
        // 两个目录的派生产物都要算进来（否则"临时产物 N 份"与实际可删数不符）
        List<DictStore.Entry> all = DictStore.scanBoth(this);
        java.util.Set<String> prot;
        try {
            prot = DerivedDicts.protectedPaths(TaskQueue.load(this));
        } catch (Throwable t) {
            Toast.makeText(this, L.s("队列读不出来，为了安全先不动",
                    "Queue unreadable; nothing deleted"), Toast.LENGTH_LONG).show();
            return;
        }
        final List<DictStore.Entry> victims = DerivedDicts.victims(all,
                e -> e.name, e -> e.file.getAbsolutePath(), prot);
        final int busy = DerivedDicts.derivedOnly(all, e -> e.name).size() - victims.size();
        if (victims.isEmpty()) {
            Toast.makeText(this, busy > 0
                            ? L.s("这些产物正被排队/进行中的任务用着，现在不能删",
                                    "In use by queued/running tasks")
                            : L.s("没有可清理的临时产物", "Nothing to clean"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        long bytes = 0;
        for (DictStore.Entry e : victims) bytes += e.sizeBytes;
        String msg = L.s("将删除 " + victims.size() + " 份派生产物（"
                        + DerivedDicts.sizeLabel(bytes) + "）。\n\n"
                        + "它们是缓存：要用时按目标 + 线索随时能重算。",
                victims.size() + " derived file(s) (" + DerivedDicts.sizeLabel(bytes)
                        + ") will be deleted.\n\nThey are cache: reproducible from target + hints.");
        if (busy > 0) {
            msg += L.s("\n\n有 " + busy + " 份正被排队/进行中的任务引用，会保留。",
                    "\n\n" + busy + " file(s) in use by tasks are kept.");
        }
        NetDialog d = new NetDialog(this, L.s("清理临时产物", "Clean up temporary files"), msg);
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setDanger(L.s("清理", "Clean up"), dd -> {
            int ok = 0;
            for (DictStore.Entry e : victims) if (e.file.delete()) ok++;
            Toast.makeText(this, L.s("已清理 " + ok + " 份", "Removed " + ok),
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
        d.show();
    }

    private void sortEntries(List<DictStore.Entry> entries) {
        switch (sortBy) {
            case NAME:
                entries.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
                break;
            case RECENT:
                entries.sort((x, y) -> Long.compare(
                        lastUsed.getOrDefault(y.file.getAbsolutePath(), 0L),
                        lastUsed.getOrDefault(x.file.getAbsolutePath(), 0L)));
                break;
            case HITS: {
                List<String> names = new ArrayList<>();
                Map<String, Integer> sizes = new HashMap<>();
                for (DictStore.Entry e : entries) {
                    names.add(e.name);
                    sizes.put(e.name, e.lineCount > 0 ? e.lineCount
                            : (int) Math.min(Integer.MAX_VALUE, e.sizeBytes / 8));
                }
                List<String> ordered = SourceRank.order(names, rankStats, sizes);
                Map<String, Integer> pos = new HashMap<>();
                for (int i = 0; i < ordered.size(); i++) pos.put(ordered.get(i), i);
                entries.sort((x, y) -> Integer.compare(
                        pos.getOrDefault(x.name, Integer.MAX_VALUE),
                        pos.getOrDefault(y.name, Integer.MAX_VALUE)));
                break;
            }
            case SIZE:
            default:
                entries.sort((x, y) -> Long.compare(y.sizeBytes, x.sizeBytes));
                break;
        }
    }

    private View filterRow(int total, int triedN) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(2), 0, px(8));

        row.addView(filterChip(L.s("全部 " + total, "All " + total), Filter.ALL),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(filterChip(L.s("跑过 " + triedN, "Tried " + triedN), Filter.TRIED),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(filterChip(L.s("未跑 " + (total - triedN), "Untried " + (total - triedN)),
                Filter.UNTRIED), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* 排序按钮换到独立一行（2026-12-05，P1）。
         *
         * 旧实现把它塞进同一行、用一个 weight=1 的空白 TextView 往右推。
         * 中文三个 chip（全部/跑过/未跑）+「排序：命中率 ▾」刚好挤下；
         * 英文（All 15 / Tried 1 / Untried 14 / Sort: hit rate ▾）就超宽了，
         * 排序按钮右半被屏幕边缘切掉 —— 真机截图实测「Sort: hit rate ▾」
         * 的 ▾ 落在 x=1146（屏宽 1080）。
         *
         * 分成两行：筛选一行、排序一行靠右。任何语言都不会溢出。
         */
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, px(2), 0, px(8));
        row.setPadding(0, 0, 0, px(4));
        outer.addView(row);

        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView sp = new TextView(this);
        sp.setText("");
        sortRow.addView(sp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sortRow.addView(sortButton());
        outer.addView(sortRow);
        return outer;
    }

    /** 排序入口按钮：显示当前排序方式，点开换一种。 */
    private Button sortButton() {
        Button b = miniChip(L.s("排序：" + sortName(sortBy) + " ▾",
                        "Sort: " + sortNameEn(sortBy) + " ▾"),
                AmberTheme.TEXT_DIM, AmberTheme.CARD_3);
        b.setOnClickListener(v -> showSortPicker());
        return b;
    }

    /** 排序方式选择表。 */
    private void showSortPicker() {
        NetDialog d = new NetDialog(this, L.s("排序方式", "Sort by"), null);
        d.addItem(L.s("命中率（跑得多的在前）", "Hit rate (most tried first)"),
                dd -> pickSort(SortBy.HITS));
        d.addItem(L.s("最近跑过（新在前）", "Recently used"),
                dd -> pickSort(SortBy.RECENT));
        d.addItem(L.s("体积（大的在前）", "Size (largest first)"),
                dd -> pickSort(SortBy.SIZE));
        d.addItem(L.s("名称", "Name"), dd -> pickSort(SortBy.NAME));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    private void pickSort(SortBy sb) {
        sortBy = sb;
        refresh();
    }

    private static String sortName(SortBy sb) {
        switch (sb) {
            case RECENT: return "最近";
            case SIZE:   return "体积";
            case NAME:   return "名称";
            default:     return "命中率";
        }
    }

    private static String sortNameEn(SortBy sb) {
        switch (sb) {
            case RECENT: return "recent";
            case SIZE:   return "size";
            case NAME:   return "name";
            default:     return "hit rate";
        }
    }

    private Button filterChip(String label, Filter f) {
        boolean on = filter == f;
        Button b = miniChip(label, on ? AmberTheme.ON_ACCENT : AmberTheme.TEXT_DIM,
                on ? ACCENT : AmberTheme.CARD_3);
        b.setOnClickListener(v -> {
            filter = f;
            refresh();
        });
        return b;
    }

    private Button miniChip(String label, int textColor, int bgColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_SMALL);
        b.setTextColor(textColor);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(px(11), px(7), px(11), px(7));
        b.setBackground(roundBg(bgColor, AmberTheme.RADIUS_CHIP));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(6);
        b.setLayoutParams(lp);
        return b;
    }

    /** 当前目标那行小字（有记录时才出现） */
    private View targetLine() {
        String key = Prefs.targetKey(this);
        if (key == null || key.isEmpty()) return null;
        io.github.wlmosv_png.wpaforge.audit.TriedSet tried =
                io.github.wlmosv_png.wpaforge.audit.TriedSet.load(
                        io.github.wlmosv_png.wpaforge.audit.TriedSet.fileFor(this, key));
        if (tried.size() == 0) return null;
        TextView tv = new TextView(this);
        tv.setText(L.s("本网络已试过 " + tried.size() + " 条 · 跑字典时自动跳过 · 点这里看判定基准",
                tried.size() + " tried on this network \u00b7 skipped automatically "
                        + "\u00b7 tap for how it works"));
        tv.setTextSize(AmberTheme.FS_SMALL);
        tv.setTextColor(AmberTheme.OK);
        tv.setPadding(px(2), px(4), px(2), px(12));
        // 可点：把"过滤基准"讲清楚。
        // 用户的原话是"字典太大我没法测，我就想知道过滤的基准"——
        // 与其让人猜，不如把规则连同本机真实数字一起摆在页面上。
        tv.setOnClickListener(v -> showFilterBasis());
        return tv;
    }

    /**
     * 「过滤基准」说明。
     *
     * <p>为什么做成页面内可查：用户没法拿几百 MB 的字典做实验来验证"会不会重复跑"，
     * 所以把**判据、记账时机、会重复的三种情况、上限**连同**本机真实数字**一起写出来，
     * 他能自己对账（条数 = 记录文件字节数 ÷ 8）。
     */
    private void showFilterBasis() {
        String key = Prefs.targetKey(this);
        if (key == null || key.isEmpty()) return;
        io.github.wlmosv_png.wpaforge.audit.TriedSet tried =
                io.github.wlmosv_png.wpaforge.audit.TriedSet.load(
                        io.github.wlmosv_png.wpaforge.audit.TriedSet.fileFor(this, key));
        java.io.File f = io.github.wlmosv_png.wpaforge.audit.TriedSet.fileFor(this, key);
        String when = f.isFile()
                ? new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.ROOT)
                        .format(new java.util.Date(f.lastModified()))
                : L.s("还没写过", "not written yet");

        StringBuilder sb = new StringBuilder();
        sb.append(L.s("本网络已试过 ", "Tried on this network: ")).append(tried.size())
                .append(L.s(" 条\n记录文件 ", "\nRecord file: "))
                .append(f.isFile() ? (f.length() + " B") : "—")
                .append(L.s("（每条 8 字节，条数 = 字节数 ÷ 8）\n最近写入 ",
                        " (8 bytes each; count = bytes / 8)\nlast write: "))
                .append(when).append("\n\n");

        sb.append(L.s("▸ 判据是什么\n候选口令本身的 64 位哈希。不看字典文件、不看第几行、不看顺序。\n"
                        + "所以换任何字典、任何顺序，都不会重复跑已经试过的。\n\n",
                "▸ What counts as \"tried\"\nThe 64-bit hash of the candidate itself. "
                        + "Not the file, not the line number, not the order.\n\n"));
        sb.append(L.s("▸ 什么时候记账\n每条候选跑完、并且拿到**明确结论**（密码错误 / 命中）时才记。\n"
                        + "超时、无结论的不记 —— 那些下次会重新试，因为它们还没被真正排除。\n\n",
                "▸ When it is recorded\nAfter a candidate finishes with a **definite verdict** "
                        + "(wrong password / hit). Timeouts and inconclusive ones are NOT "
                        + "recorded.\n\n"));
        sb.append(L.s("▸ 唯一会重复的三种情况\n"
                        + "· 强杀进程：最后最多 32 条（约 2 分钟）的记账丢失\n"
                        + "· 没结论的候选：故意不记，下次再试\n"
                        + "· 换到别的网络：那是另一套记录（故意不共享 —— 同一个密码在别的网\n"
                        + "  失败不代表这个网也失败）\n\n",
                "▸ The only cases that repeat\n"
                        + "· Process killed: up to the last 32 recordings (~2 min) are lost\n"
                        + "· Inconclusive candidates: deliberately not recorded\n"
                        + "· Another network: separate record (never shared)\n\n"));
        sb.append(L.s("▸ 上限\n每个网络 100 万条（8 MB）。到顶会在日志里提示，不会静默丢弃。",
                "▸ Limit\n1,000,000 entries per network (8 MB); you get a notice when reached."));

        NetDialog d = new NetDialog(this, L.s("过滤基准", "How filtering works"), sb.toString());
        // 手动清空本网络的已试记录：忘记 WiFi / 换密码后想从头重跑时用。
        // 不静默清 —— 只在用户主动点这里时删，删完立刻刷新列表（条数归零）。
        d.setDanger(L.s("清空本网络已试记录", "Clear this network's tried record"), dd -> {
            boolean ok = io.github.wlmosv_png.wpaforge.audit.TriedSet.deleteFor(this, key);
            Toast.makeText(this,
                    ok ? L.s("已清空，下次破解会从头跑", "Cleared; the next run starts fresh")
                       : L.s("清空失败，请重试", "Failed to clear, try again"),
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
        d.setPositive(L.s("知道了", "Got it"), null);
        d.show();
    }

    // ---------------------------------------------------------------- 进度（来自任务队列）

    private long progressLoadedAt = 0L;

    /** 读任务队列（进页面、回前台、跑完回来时读一次就够，不必每次 refresh 都读） */
    private void loadProgressIfStale() {
        if (System.currentTimeMillis() - progressLoadedAt < 3000L) return;
        loadProgressAsync();
    }

    private void loadProgressAsync() {
        progressLoadedAt = System.currentTimeMillis();
        new Thread(() -> {
            java.util.List<io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task> q =
                    io.github.wlmosv_png.wpaforge.audit.TaskQueue.load(DictActivity.this);
            final java.util.Map<String, int[]> p = new java.util.HashMap<>();
            final java.util.Map<String, Long> lu = new java.util.HashMap<>();
            for (io.github.wlmosv_png.wpaforge.audit.TaskQueue.Task t : q) {
                if (t.dictPath == null || t.dictPath.isEmpty()) continue;
                int[] cur = p.get(t.dictPath);
                if (cur == null) {
                    cur = new int[]{0, 0};
                    p.put(t.dictPath, cur);
                }
                boolean done = t.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.DONE_HIT
                        || t.state == io.github.wlmosv_png.wpaforge.audit.TaskQueue.State.DONE_MISS;
                cur[0] = Math.max(cur[0], done ? t.dictSize : t.offset);
                cur[1] = Math.max(cur[1], t.dictSize);
                long when = t.createdAt + Math.max(0, t.elapsedMs);
                Long prev = lu.get(t.dictPath);
                if (prev == null || when > prev) lu.put(t.dictPath, when);
            }
            ui.post(() -> {
                progress.clear();
                progress.putAll(p);
                lastUsed.clear();
                lastUsed.putAll(lu);
                refresh();
            });
        }, "wpaforge-dict-progress").start();
    }

    /**
     * 后台补算「可执行条数」（2026-12-05 计数口径统一）。
     *
     * <h3>为什么规则字典不再跳过</h3>
     * 旧实现 {@code if (e.isRule) continue;} —— 规则字典永远不数，
     * 副行只显示「区间规则」，用户看不到「这本到底能跑多少」。
     * 而审计实测同一本 `90 规则-8位数字` 在三个界面显示 4 / 1亿 / 20万。
     *
     * <p>现在规则字典也走 {@link DictStore#countDetail}，
     * 拿到的是**实际可执行条数**（受 EXPAND_LIMIT 约束），与 load() 一致。
     *
     * <p>代价：规则字典要展开一遍（20 万条约几十毫秒）。只在首次扫描时算，
     * 结果缓存在 {@link DictStore.Entry#count} 上。
     */
    private void loadMissingLineCounts(final List<DictStore.Entry> entries) {
        final List<DictStore.Entry> todo = new ArrayList<>();
        for (DictStore.Entry e : entries) {
            Integer c = lineCountCache.get(cacheKey(e));
            if (c != null) {
                e.lineCount = c;
            } else if (e.lineCount <= 0) {
                todo.add(e);
            }
        }
        if (todo.isEmpty()) return;
        new Thread(() -> {
            boolean changed = false;
            for (DictStore.Entry e : todo) {
                // 走统一计数模型，规则字典得到 validCount 而非配置行数
                io.github.wlmosv_png.wpaforge.audit.DictCount dc = e.count();
                int n = dc.validCount;
                if (n > 0) {
                    lineCountCache.put(cacheKey(e), n);
                    e.lineCount = n;
                    changed = true;
                } else if (dc.recordCount > 0) {
                    // 有记录但可执行为 0（如 94 模板）—— 记 0 并触发刷新，
                    // 让副行能显示「0 条」而不是空白
                    lineCountCache.put(cacheKey(e), 0);
                    e.lineCount = 0;
                    changed = true;
                }
            }
            if (changed) ui.post(this::refresh);
        }, "wpaforge-dict-count").start();
    }

    private static String cacheKey(DictStore.Entry e) {
        return e.file.getAbsolutePath() + "@" + e.sizeBytes;
    }

    private static String fmtCount(int n) {
        if (n >= 10000) return L.s((n / 10000) + " 万", (n / 1000) + "k");
        return String.valueOf(n);
    }

    /**
     * 「条数 + 单位」的**唯一拼法**（1.9.116）。
     *
     * <h3>为什么不各拼各的</h3>
     * 旧实现是 {@code fmtCount(n) + L.s(" 条", " entries")}：
     * {@code fmtCount} 对上万条返回「20 万」（数字与「万」之间已有空格），
     * 再拼「 条」就得到真机上的这句：
     * <pre>
     *   48 B · 20 万 条 · 区间规则 · 穷举
     *              ^ 「万」和「条」之间多了一个空格
     * </pre>
     * 中文排版里「20 万条」不该在那里断，而「4800 条」需要那个空格 ——
     * 所以空格归谁管必须只有一个答案：**单位归这里管**，
     * 调用方只给数字。
     */
    private static String fmtCountUnit(int n) {
        if (n >= 10000) return L.s(fmtCount(n) + "条", fmtCount(n) + " entries");
        return n + L.s(" 条", " entries");
    }

    /** 副行：大小 · 条数 · 上次使用（文件名不重复写，标题就是它） */
    private String metaLine(DictStore.Entry e) {
        StringBuilder sb = new StringBuilder(e.sizeLabel());
        /* 条数一律是「可执行条数」（2026-12-05 计数口径统一）。
         *
         * 规则字典以前只写「区间规则」不写数字 —— 因为数字有三个版本
         * （配置行 4 / 区间 1 亿 / 展开 20 万），写哪个都是错的。
         * 现在只有 validCount 一个数字，规则字典也能如实显示。 */
        if (e.lineCount > 0) {
            sb.append(" · ").append(fmtCountUnit(e.lineCount));
        } else if (e.isRule) {
            sb.append(L.s(" · 区间规则（暂无可用条目）",
                    " \u00b7 range rule (no usable entries)"));
        }
        if (e.isRule && e.lineCount > 0) {
            sb.append(L.s(" · 区间规则", " \u00b7 range rule"));
        }
        /* 内置档位 / 状态（2026-12-05 字典体系整改）。
         *
         * <h3>为什么状态必须**前置**到副行最前</h3>
         * 副行是单行 + END 省略。真机英文界面实测：
         *   "134 KB · 13k entries · quarantined (not published) · Hit 1/2 · 1 per ~202"
         * 被截成 "134 KB · 13k entries · quarantined (not pu…" ——
         * **最关键的「已隔离」被切断，看起来像一本正常字典**。
         *
         * 现在状态放在最前面（紧跟文件名），保证任何语言、任何长度下
         * 用户第一眼看到的就是「这本能不能用」。 */
        /* 2026-12-05（P0 改名绕过隔离，展示侧）：
         * 只按名字查会让「改名后的隔离字典」丢掉「已隔离」徽标 ——
         * 用户看到一本看起来正常的字典，实际准入会拒绝它，两处说法打架。
         * 改为「名字 → 内容哈希」两级，与 DictStore.Entry.assetId() 同一判据。 */
        io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.Item bi =
                io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.find(e.name);
        if (bi == null) {
            String __h = io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.sha256(e.file);
            bi = (__h == null || __h.length() != 64)
                    ? null : io.github.wlmosv_png.wpaforge.audit.BuiltinDicts
                            .findByContentHash(__h);
        }
        if (bi != null
                && bi.status != io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.Status.ACTIVE) {
            String badge;
            switch (bi.status) {
                case ARCHIVED:
                    badge = L.s("已停用", "ARCHIVED");
                    break;
                case TEMPLATE:
                    badge = L.s("模板·需先配置", "TEMPLATE · needs setup");
                    break;
                case QUARANTINED:
                default:
                    badge = L.s("已隔离", "QUARANTINED");
                    break;
            }
            sb.insert(0, badge + " · ");
        }

        // 历史战绩：这是本工具跟别的字典工具最大的差别 —— 它会告诉你
        // 「这本表在你自己的网络里表现如何」，而不是只报一个体积
        io.github.wlmosv_png.wpaforge.audit.SourceRank.Stat st = rankStats.get(e.name);
        if (st != null && st.hasHistory()) {
            sb.append(" · ").append(st.label());
        }
        if (bi != null
                && bi.status == io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.Status.ACTIVE) {
            sb.append(" · ").append(tierLabel(bi.tier));
        }
        Long when = lastUsed.get(e.file.getAbsolutePath());
        if (when != null && when > 0) {
            sb.append(L.s(" · 上次 ", " \u00b7 last "))
                    .append(new java.text.SimpleDateFormat("MM-dd", java.util.Locale.ROOT)
                            .format(new java.util.Date(when)));
        }
        // 计划成员状态：这本是否已在多字典计划里、排第几。
        // 用「计划 #N」说人话，不写「成员/idx」这类内部词。
        Integer order = planOrderByPath.get(e.file.getAbsolutePath());
        if (order != null) {
            sb.append(L.s(" · 计划 #" + order, " \u00b7 plan #" + order));
        }
        return sb.toString();
    }

    /** 档位标签 */
    private static String tierLabel(int tier) {
        switch (tier) {
            case io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.TIER_CORE:
                return L.s("核心", "core");
            case io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.TIER_EXT:
                return L.s("扩展", "extended");
            default:
                return L.s("穷举", "brute");
        }
    }

    /** 状态徽标：这一本跑了没跑、跑了多少 —— 本 App 最该一眼看到的信息 */
    /**
     * 行尾状态徽标。**没有信息就不显示**（2026-11-15）。
     *
     * <p>原来「没跑过」在每一行都出现 —— 30 本里 29 本都是它，属于零信息量的负向文案：
     * 既把标题挤得无处可放（真机上副行被硬裁成「平均 :」），又让唯一那条「命中 67/83」
     * 淹没在一屏灰字里。现在只有**跑过**的行才有徽标，返回 null 由调用方跳过。
     */
    private TextView statusBadge(DictStore.Entry e) {
        int[] p = progress.get(e.file.getAbsolutePath());
        if (p == null) return null;
        TextView tv = new TextView(this);
        tv.setTextSize(AmberTheme.FS_LABEL);
        tv.setPadding(px(2), 0, px(2), 0);
        if (p[1] > 0 && p[0] >= p[1]) {
            tv.setText(L.s("✓ 跑过", "✓ done"));
            tv.setTextColor(AmberTheme.OK);
        } else {
            tv.setText(L.s("◐ " + fmtCount(p[0]) + "/" + fmtCount(p[1]),
                    "◐ " + p[0] + "/" + p[1]));
            tv.setTextColor(ACCENT);
        }
        return tv;
    }

    // ---------------------------------------------------------------- 行

    private View row(DictStore.Entry e) {
        final boolean sel = selected.contains(e);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        // 行高约 62dp：一屏 9 本左右（上一版 130dp，一屏 4 本）
        box.setBackground(sel ? roundBg(AmberTheme.ACCENT_BG, 14)
                : roundBg(AmberTheme.SUNKEN, 14));
        box.setPadding(px(12), px(10), px(12), px(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(6);
        box.setLayoutParams(lp);

        ImageView pick = new ImageView(this);
        pick.setImageDrawable(DictIcons.sized(
                sel ? DictIcons.Kind.PICKED : DictIcons.Kind.PICK,
                sel ? ACCENT : AmberTheme.TEXT_DIM, dp, 22f));
        pick.setVisibility((selectMode || sel) ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(px(24), px(24));
        plp.rightMargin = px(10);
        box.addView(pick, plp);
        pick.setOnClickListener(v -> {
            toggleSelect(e);
            refresh();
        });

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(e.name);
        name.setTextSize(AmberTheme.FS_ACTION);
        name.setTextColor(TEXT);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        TextView meta = new TextView(this);
        meta.setText(metaLine(e));
        meta.setTextSize(AmberTheme.FS_LABEL);
        meta.setTextColor(AmberTheme.TEXT_FAINT);
        meta.setSingleLine(true);
        // 副行字段一多会溢出被硬裁（真机截成「平均 :」）—— 明确用省略号收尾
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = px(2);
        col.addView(name);
        col.addView(meta, mlp);
        box.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = statusBadge(e);
        if (badge != null) box.addView(badge);

        ImageView more = new ImageView(this);
        more.setImageDrawable(DictIcons.sized(DictIcons.Kind.MORE, AmberTheme.TEXT_DIM, dp, 18f));
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(px(34), px(34));
        xlp.leftMargin = px(4);
        more.setLayoutParams(xlp);
        more.setPadding(px(8), px(8), px(8), px(8));
        box.addView(more);
        more.setOnClickListener(v -> showRowMenu(e));

        // 点整行 = 看内容（最高频动作）；长按 = 进多选，**给一次轻振动**
        box.setOnClickListener(v -> {
            if (selectMode) {
                toggleSelect(e);
                refresh();
            } else {
                viewDict(e);
            }
        });
        box.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            enterSelectMode(e);
            return true;
        });
        return box;
    }

    // ---------------------------------------------------------------- 多选模式

    private void enterSelectMode(DictStore.Entry e) {
        selectMode = true;
        if (!selected.contains(e)) selected.add(e);
        refresh();
    }

    /**
     * **退出多选**的唯一实现（1.9.116）。
     *
     * <h3>为什么必须成对</h3>
     * 顶部汇总行的文案判的是 {@code selectMode}：
     * <pre>
     *   statLabel.setText(selectMode ? "已选 N 本" : "共 15 本 · 261 KB · 跑过 5 本")
     * </pre>
     * 而「加入计划」那条路径只做了 {@code selected.clear()}、忘了 {@code selectMode = false}，
     * 于是真机出现「已选 0 本」——既不是多选（一本都没选），也不显示汇总，
     * 用户读到的意思是「选中了 0 本」，而实际状态是「不在多选」。
     *
     * <p>把两件事绑在一个方法里，任何「退出多选」都只能走这里，
     * 就不会再出现只归零一半的状态。
     */
    private void exitSelectMode() {
        selectMode = false;
        selected.clear();
        refresh();
    }

    private void updateSelectBar() {
        if (selectBar == null) return;
        selectBar.setVisibility(selectMode ? View.VISIBLE : View.GONE);
        if (selectMode && selectCount != null) {
            selectCount.setText(L.s("已选 " + selected.size() + " 本", selected.size() + " selected"));
        }
    }

    private void confirmDeleteSelected() {
        if (selected.isEmpty()) return;
        final List<DictStore.Entry> victims = new ArrayList<>(selected);
        int inPlan = 0;
        for (DictStore.Entry e : victims) if (planOrderByPath.containsKey(e.file.getAbsolutePath())) inPlan++;
        String body = L.s("将把 " + victims.size() + " 本移入回收站，可随时恢复。",
                victims.size() + " file(s) will be moved to the trash and can be restored.");
        if (inPlan > 0) {
            body += L.s("\n\n其中 " + inPlan + " 本在「多字典计划」里，移入回收站后这些引用会失效，\n但不删除计划本身或其他字典。",
                    "\n\n" + inPlan + " of them are in the plan; trashing breaks their references but deletes nothing else.");
        }
        NetDialog d = new NetDialog(this, L.s("移入回收站", "Move to trash"), body);
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setDanger(L.s("移入回收站", "Move to trash"), dd -> {
            int ok = 0;
            int bad = 0;
            for (DictStore.Entry e : victims) {
                // 同上：回收站建在文件自己所在目录，否则私有字典跨文件系统 rename 必失败
                if (DictTrash.trash(e.file.getParentFile(), e.file) != null) ok++;
                else bad++;
            }
            exitSelectMode();   // 已含 refresh()，不必再调一次
            Toast.makeText(this, L.s("已移入 " + ok + " 本"
                            + (bad > 0 ? "，" + bad + " 本失败（已保留）" : ""),
                    "Moved " + ok + " to trash"
                            + (bad > 0 ? ", " + bad + " failed (kept)" : "")),
                    Toast.LENGTH_SHORT).show();
        });
        d.show();
    }

    @Override
    public void onBackPressed() {
        if (selectMode) {
            exitSelectMode();
            return;
        }
        super.onBackPressed();
    }

    // ---------------------------------------------------------------- 行内「⋯」菜单

    private void showRowMenu(DictStore.Entry e) {
        NetDialog d = new NetDialog(this, e.name, metaLine(e));
        // 加入/移出计划是最高频的「对这本字典做的事」之一，放在菜单第一位。
        // 文案随当前成员状态翻转，点击调同一套 togglePlanMembership（三个入口同源）。
        boolean inPlan = planOrderByPath.containsKey(e.file.getAbsolutePath());
        d.addItem(inPlan
                        ? L.s("从计划移除", "Remove from plan")
                        : L.s("加入计划", "Add to plan"),
                dd -> togglePlanMembership(e));
        d.addItem(L.s("查看内容", "View contents"), dd -> viewDict(e));
        d.addItem(L.s("编辑", "Edit"), dd -> editDict(e));
        d.addItem(L.s("统计", "Stats"), dd -> showStats(e));
        d.addItem(L.s("重命名", "Rename"), dd -> renameDict(e));
        d.addItem(L.s("复制一份", "Duplicate"), dd -> duplicateDict(e));
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setDanger(L.s("删除", "Delete"), dd -> confirmDelete(e));
        d.show();
    }

    /**
     * 切换某本字典的计划成员状态：不在计划里就加入，在就移除。
     *
     * <p>三个入口（卡片「加入选中」、多选条「加入计划」、行菜单）里，
     * 「加入」都走 {@link #planAddSelected} 的同一套身份去重逻辑；
     * 「移除」走 {@link DictPlan#removeAt} 按下标删，不删字典文件。
     */
    private void togglePlanMembership(DictStore.Entry e) {
        /* 判「在不在计划里」和「移除哪一项」都用**实时读到的计划**（1.9.116）。
         *
         * 旧实现用 planOrderByPath（渲染快照）+ removeAt(下标)：
         * 磁盘一变，下标就错位，越界时 removeAt 返回 false 而调用方不看返回值 —
         * 用户点「从计划移除」界面毫无反应，计划也没变，且没有任何提示。
         * 按路径查是幂等的，不会错位。 */
        final String path = e.file.getAbsolutePath();
        DictPlan live = DictPlan.load(DictPlan.fileFor(this, planKey()));
        final int removed = live.removeByPath(path);
        if (removed > 0) {
            live.save(DictPlan.fileFor(this, planKey()));
            refresh();
            Toast.makeText(this, L.s("已从计划移除「" + e.name + "」",
                    "Removed \"" + e.name + "\" from the plan"), Toast.LENGTH_SHORT).show();
            return;
        }
        /* 不在计划里（或计划刚被别处改过）→ 加入。 */
        // 加入：只加这一本（不把别的字典带进来）。
        List<DictStore.Entry> one = new ArrayList<>();
        one.add(e);
        addEntriesToPlan(one);
    }

    /**
     * 把一批字典加入计划（身份去重 + 顺序追加）。{@link #planAddSelected} 与
     * {@link #togglePlanMembership} 共用这一条，保证「只加明确选中的、重复不加」。
     */
    /**
     * 把一批字典加入计划（身份去重 + 准入过滤 + 顺序追加）。
     *
     * <h3>1.9.87 修复（P0）：加计划时就要过准入</h3>
     * 旧实现只做「内容 SHA 去重」，**完全不看生命周期**。于是用户可以把
     * 一本已隔离 / 已归档 / 文件已删除的字典放进计划，等到点开始时才被拒 ——
     * 或者更糟：它被记成一次「未命中」，用户以为密码不在这本里。
     *
     * <p>现在分三类如实回报：
     * <ul>
     *   <li>{@code added} —— 真的加进去了；</li>
     *   <li>{@code dup} —— 同一份内容已在计划里（按 SHA 判，不是按名字）；</li>
     *   <li>{@code blocked} —— 准入拒绝，**带原因**，不加入。</li>
     * </ul>
     * 三类都告诉用户，不再把「不可用」混进「重复」里糊过去。
     */
    private void addEntriesToPlan(List<DictStore.Entry> src) {
        if (src == null || src.isEmpty()) {
            Toast.makeText(this, L.s("没有可加入的字典", "Nothing to add"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final io.github.wlmosv_png.wpaforge.audit.AssetStore store =
                io.github.wlmosv_png.wpaforge.audit.AssetStore.load(
                        io.github.wlmosv_png.wpaforge.audit.AssetStore.fileFor(getFilesDir()));
        DictPlan q = DictPlan.load(DictPlan.fileFor(this, planKey()));
        int added = 0, dup = 0;
        List<String> blocked = new ArrayList<>();
        for (DictStore.Entry e : src) {
            io.github.wlmosv_png.wpaforge.audit.DictAdmission.Decision d =
                    io.github.wlmosv_png.wpaforge.audit.DictAdmission.check(e, store);
            if (!d.allowed) {
                blocked.add(e.name + " —— " + d.reason);
                continue;
            }
            DictPlan.Item it = new DictPlan.Item(e.file.getAbsolutePath(), e.name);
            it.sha256 = DictPlan.sha256Of(e.file);
            it.parseRules = DictPlan.PARSE_RULES_VERSION;
            it.dictSize = (int) Math.min(Integer.MAX_VALUE, DictStore.count(e.file));
            if (q.add(it)) added++; else dup++;
        }
        if (q.targetKey.isEmpty()) q.targetKey = Prefs.targetKey(this);
        q.save(DictPlan.fileFor(this, planKey()));

        StringBuilder msg = new StringBuilder(L.s("已加入 " + added + " 本",
                "Added " + added));
        if (dup > 0) {
            msg.append(L.s("，" + dup + " 本重复已忽略", ", " + dup + " duplicate(s) ignored"));
        }
        if (!blocked.isEmpty()) {
            msg.append(L.s("，" + blocked.size() + " 本不可用已跳过",
                    ", " + blocked.size() + " unusable skipped"));
        }
        Toast.makeText(this, msg.toString(), Toast.LENGTH_LONG).show();
        /* 加入完成就把多选清掉（1.9.116）。
         *
         * 旧实现不清，于是真机里出现过：加完一本之后顶部一直挂着
         * 「已选 1 本」（汇总「共 15 本 · 261 KB · 跑过 5 本」被顶掉看不到了），
         * 而用户以为「已选」是某种持久状态。再点一次「加入选中」虽然被去重挡住，
         * 但界面上什么反应都没有 —— 一次点了不动的操作比没有更糟。
         *
         * 语义：一次「加入」是一次完整动作，做完就回到「没选中」的常态。 */
        if (added > 0 && selected != null) {
            /* 走统一出口：selectMode 与 selected 一起归零。
             * 只清 selected 会让顶部停在「已选 0 本」（真机实测）。 */
            exitSelectMode();
        }
        if (!blocked.isEmpty()) {
            /* 被拒的本必须**逐条说明原因** —— 用户需要知道是哪一本、为什么，
             * 而不是只看到「已跳过 3 本」。 */
            StringBuilder detail = new StringBuilder(
                    L.s("以下字典不可用，未加入计划：\n\n", "Not added (unusable):\n\n"));
            for (String b : blocked) detail.append("· ").append(b).append('\n');
            io.github.wlmosv_png.wpaforge.ui.NetDialog.info(this,
                    L.s("部分字典未加入", "Some dictionaries were not added"),
                    detail.toString());
        }
        refresh();
    }

    private void renameDict(DictStore.Entry e) {
        NetDialog d = new NetDialog(this, L.s("重命名", "Rename"), e.file.getName());
        final EditText et = d.addField(L.s("新名称", "New name"), e.name);
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setPositive(L.s("保存", "Save"), dd -> {
            String nn = et.getText().toString().trim().replaceAll("[/\\:*?\"<>|]", "_");
            if (nn.isEmpty()) return;
            File to = new File(e.file.getParentFile(), nn + ".txt");
            if (to.exists()) {
                Toast.makeText(this, L.s("同名已存在", "Name already exists"),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (e.file.renameTo(to)) {
                Toast.makeText(this, L.s("已重命名", "Renamed"), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, L.s("重命名失败", "Rename failed"), Toast.LENGTH_SHORT).show();
            }
            refresh();
        });
        d.show();
    }

    private void duplicateDict(DictStore.Entry e) {
        new Thread(() -> {
            File to = new File(e.file.getParentFile(), e.name + L.s(" 副本", " copy") + ".txt");
            int i = 2;
            while (to.exists()) {
                to = new File(e.file.getParentFile(),
                        e.name + L.s(" 副本", " copy") + i + ".txt");
                i++;
            }
            boolean ok = false;
            try (java.io.FileInputStream in = new java.io.FileInputStream(e.file);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(to)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                ok = true;
            } catch (Exception ignored) {}
            final boolean done = ok;
            ui.post(() -> {
                Toast.makeText(this, done ? L.s("已复制", "Duplicated")
                        : L.s("复制失败", "Copy failed"), Toast.LENGTH_SHORT).show();
                refresh();
            });
        }, "wpaforge-dict-dup").start();
    }

    private void attachLongPress(View v, View.OnLongClickListener l) {
        if (v == null) return;
        v.setOnLongClickListener(l);
        v.setLongClickable(true);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                attachLongPress(g.getChildAt(i), l);
            }
        }
    }

    /** 切换某本字典的选中状态（长按或多选态下点击整行触发） */
    private void toggleSelect(DictStore.Entry e) {
        boolean removed = false;
        for (int i = 0; i < selected.size(); i++) {
            if (selected.get(i).file.equals(e.file)) {
                selected.remove(i);
                removed = true;
                break;
            }
        }
        if (!removed) selected.add(e);
    }

    private Button smallBtn(String label, int color, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_SMALL);
        b.setTextColor(color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        // 内边距加大：原来纵向只有 7dp，行内按钮的可点区域偏小、不好按
        b.setPadding(px(14), px(10), px(14), px(10));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(7);
        b.setLayoutParams(lp);
        io.github.wlmosv_png.wpaforge.ui.UiKit.enableTapHaptic(b);
        return b;
    }

    /** 圆角背景 */
    /** 圆角背景 —— 走 UiKit：可点元素自带水波纹与禁用态压暗 */
    private android.graphics.drawable.Drawable roundBg(int color, float radiusDp) {
        // 1.9.97：深色表面走磨砂玻璃波纹，亮色保持实心波纹
        if (!isLight(color)) {
            return io.github.wlmosv_png.wpaforge.ui.UiKit.glassRipple(
                    px(radiusDp), io.github.wlmosv_png.wpaforge.ui.UiKit.rippleColorOf(color));
        }
        return io.github.wlmosv_png.wpaforge.ui.UiKit.ripple(color, px(radiusDp));
    }

    /** 亮度判定：与 MainActivity 同口径（1.9.97 玻璃化用）。 */
    private boolean isLight(int color) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        return (r * 299 + g * 587 + b * 114) / 1000 >= 140;
    }

    /** 同 {@link #roundBg}，外加一条极淡描边 —— 近黑底上「卡片/行」的分组靠它立住。 */
    private android.graphics.drawable.Drawable roundBgStroked(int fill, int edge,
                                                             float radiusDp, float strokeDp) {
        if (!isLight(fill)) {
            return io.github.wlmosv_png.wpaforge.ui.UiKit.glassRoundStroked(
                    px(radiusDp), Math.max(1f, px(strokeDp)));
        }
        return io.github.wlmosv_png.wpaforge.ui.UiKit.roundStroked(
                fill, edge, px(radiusDp), Math.max(1f, px(strokeDp)));
    }

    // ---------------- 查看 ----------------

    private void viewDict(DictStore.Entry e) {
        if (e.isRule) {
            List<String> lines = DictStore.readLines(e.file);
            StringBuilder sb = new StringBuilder();
            for (String l : lines) sb.append(l).append('\n');
            DictRule r = DictRule.parse(sb.toString());
            showDialog(L.s("规则字典: ", "Rule dictionary: ") + e.name,
                    r.serialize() + "\n展开后约 " + DictRule.formatCount(r.estimateCount())
                    + " 条\n\n首几条示例:\n" + previewOf(r, 10));
            return;
        }

        // 普通字典：先给一段，底部可以「再显示更多」直到全部看完。
        //
        // 旧实现只显示前 50 条 —— 用户的原话是「有的用户就想看全部不行嘛」。
        // 一次性把 16 万条塞进一个 TextView 会卡死，所以按段展开。
        new Thread(() -> {
            final List<String> lines = DictStore.readLines(e.file);
            ui.post(() -> showContentView(e, lines, VIEW_STEP));
        }, "wpaforge-dict-view").start();
    }

    /** 每段显示多少条 */
    private static final int VIEW_STEP = 500;

    /** 字典内容分段展示：带行号、可继续展开到全部 */
    private void showContentView(final DictStore.Entry e, final List<String> lines, final int want) {
        final int n = Math.min(want, lines.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(i + 1).append(".  ").append(lines.get(i)).append('\n');
        }
        // 内置字典顺带交代「为什么留着」——用户有权知道这份表凭什么占位置
        String sub = L.s("共 " + lines.size() + " 条，已显示 " + n + " 条",
                lines.size() + " total, " + n + " shown");
        /* 2026-12-05（P0 改名绕过隔离，展示侧）：名字 → 内容哈希两级 */
        io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.Item bi =
                io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.find(e.name);
        if (bi == null) {
            String __h = io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.sha256(e.file);
            bi = (__h == null || __h.length() != 64)
                    ? null : io.github.wlmosv_png.wpaforge.audit.BuiltinDicts
                            .findByContentHash(__h);
        }
        if (bi != null) sub = sub + "\n" + bi.reason();
        final NetDialog d = new NetDialog(this, L.s("字典内容：", "Contents: ") + e.name, sub);

        TextView tv = new TextView(this);
        tv.setText(sb.toString());
        tv.setTextSize(AmberTheme.FS_SMALL);
        tv.setTextColor(TEXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLineSpacing(px(3), 1f);
        tv.setTextIsSelectable(true);
        tv.setBackground(roundBg(SURFACE, AmberTheme.RADIUS_CHIP));
        tv.setPadding(px(12), px(12), px(12), px(12));
        d.addView(tv);

        if (n < lines.size()) {
            d.addItem(L.s("再显示 " + VIEW_STEP + " 条", "Show " + VIEW_STEP + " more"), dd -> {
                d.dismiss();
                showContentView(e, lines, n + VIEW_STEP);
            });
            d.addItem(L.s("全部展开（可能较慢）", "Show all (may be slow)"), dd -> {
                d.dismiss();
                showContentView(e, lines, lines.size());
            });
        }
        d.setNegative(L.s("关闭", "Close"), null);
        d.show();
    }

    private String previewOf(DictRule r, int n) {
        List<Candidate> list = r.expand(n);
        StringBuilder sb = new StringBuilder();
        for (Candidate c : list) sb.append(c.password).append('\n');
        return sb.toString();
    }

    // ---------------- 编辑 ----------------

    private void editDict(DictStore.Entry e) {
        new Thread(() -> {
            final List<String> lines = DictStore.readLines(e.file);
            ui.post(() -> showEditDialog(e, lines));
        }, "wpaforge-dict-edit").start();
    }

    /** 小文件直接给全貌可编辑；超过这个行数只提供「插入」，避免把大文件塞进输入框 */
    private static final int EDIT_INLINE_LIMIT = 3000;

    /**
     * 编辑字典。
     *
     * <p><b>给全貌</b>：小文件（≤ {@value #EDIT_INLINE_LIMIT} 条）直接把**全部内容**
     * 放进可编辑框，用户想看哪就想看哪、想改哪就改哪 —— 这才是「编辑」。
     *
     * <p><b>给位置</b>：大文件不塞进输入框（16 万行会卡死），改为「插入到第 N 行」，
     * 留空就是追加到末尾。原有内容一个字不动。
     *
     * <p>唯一会丢数据的动作是「替换全部…」，单独按钮 + 二次确认。
     */
    private void showEditDialog(final DictStore.Entry e, final List<String> lines) {
        final boolean fullEditable = lines.size() <= EDIT_INLINE_LIMIT;

        /* 全量编辑走**带行号栏的编辑器**（2026-11-02 重构）。
         *
         * 旧实现把整个文件塞进一个裸 EditText：没有行号、没有光标位置、
         * 改没改也看不出来。字典是按行使用的资产（「第 128 行那条要删掉」
         * 是最常见的诉求），没有行号就只能用眼睛数两千多行。
         *
         * 大文件（> EDIT_INLINE_LIMIT）仍走原来的「只插入」流程 ——
         * 那种规模下把全文摊进编辑框本身就不合适。
         */
        if (fullEditable) {
            DictEditorDialog.show(this, e.name, lines, raw -> {
                final List<String> out = splitClean(raw);      // 解析规则不变
                new Thread(() -> {
                    boolean ok = DictStore.save(e.file, out);
                    final int n = out.size();
                    ui.post(() -> {
                        Toast.makeText(this, ok ? L.s("已保存 " + n + " 条", "saved " + n)
                                        : L.s("保存失败", "Save failed"),
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                }).start();
            });
            return;
        }

        final NetDialog dlg = new NetDialog(this, L.s("编辑 ", "Edit ") + e.name, null);

        final TextView countTv = new TextView(this);
        countTv.setTextSize(AmberTheme.FS_SMALL);
        countTv.setTextColor(TEXT_DIM);
        countTv.setText(L.s("原有 " + lines.size() + " 条",
                lines.size() + " existing entries"));
        dlg.addView(countTv);

        final EditText area = dlg.addTextArea(
                fullEditable
                        ? L.s("全部内容（可直接修改）", "Full contents (editable)")
                        : L.s("要新增的口令（每行一个）", "Passphrases to ADD (one per line)"),
                "", fullEditable ? 10 : 8);

        final EditText atLine;
        if (fullEditable) {
            StringBuilder sb = new StringBuilder();
            for (String l : lines) sb.append(l).append('\n');
            area.setText(sb.toString());
            atLine = null;
            dlg.addHint(L.s("上面就是文件的全部内容。保存会整份写回。",
                    "That is the entire file. Saving writes it back as a whole."));
            dlg.setNegative(L.s("取消", "Cancel"), null);
            dlg.setPositive(L.s("保存", "Save"), d -> {
                final List<String> out = splitClean(area.getText().toString());
                dlg.dismiss();
                new Thread(() -> {
                    boolean ok = DictStore.save(e.file, out);
                    final int n = out.size();
                    ui.post(() -> {
                        Toast.makeText(this, ok ? L.s("已保存 " + n + " 条", "saved " + n)
                                        : L.s("保存失败", "Save failed"),
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                }).start();
            });
        } else {
            atLine = dlg.addField(
                    L.s("插入到第几行（留空 = 末尾）", "Insert at line (blank = end)"), "");
            dlg.addHint(L.s(
                    "文件较大（" + lines.size() + " 条），这里只做插入，原有内容不会被改动。"
                            + "要看全貌用「查看」，要定位用「搜索」。",
                    "Large file (" + lines.size() + " entries) - insert only. "
                            + "Use View for the whole file, Search to locate an entry."));
            dlg.setNegative(L.s("取消", "Cancel"), null);
            dlg.setPositive(L.s("插入", "Insert"), d -> {
                final List<String> add = splitClean(area.getText().toString());
                if (add.isEmpty()) {
                    Toast.makeText(this, L.s("没有新增内容", "nothing to add"),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                int at = lines.size();
                String raw = atLine.getText().toString().trim();
                if (!raw.isEmpty()) {
                    try {
                        at = Math.max(0, Math.min(Integer.parseInt(raw) - 1, lines.size()));
                    } catch (Throwable ignored) {
                        Toast.makeText(this, L.s("行号要填数字", "line must be a number"),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                final int pos = at;
                dlg.dismiss();
                new Thread(() -> {
                    List<String> all = new ArrayList<>(lines);
                    all.addAll(pos, add);
                    boolean ok = DictStore.save(e.file, all);
                    final int total = all.size();
                    final int added = add.size();
                    ui.post(() -> {
                        Toast.makeText(this, ok
                                        ? L.s("已插入 " + added + " 条到第 " + (pos + 1) + " 行，共 " + total + " 条",
                                              "inserted " + added + " at line " + (pos + 1) + ", " + total + " total")
                                        : L.s("保存失败", "Save failed"),
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                }).start();
            });
        }

        dlg.setDanger(L.s("替换全部…", "Replace all…"), d -> confirmReplaceAll(e, area));
        dlg.show();
    }

    /** 把文本切成干净的口令列表（去空行、去注释、去首尾空白） */
    private static List<String> splitClean(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            String t = l.trim();
            if (!t.isEmpty() && !t.startsWith("#")) out.add(t);
        }
        return out;
    }

    /**
     * 整份替换：把输入框内容当作**全部**内容。
     *
     * 这是唯一会丢数据的动作，所以单独一个按钮 + 二次确认，并且把
     * 「N 条 → M 条」写清楚。默认的编辑路径（追加）永远不会走到这里。
     */
    private void confirmReplaceAll(DictStore.Entry e, EditText area) {
        final List<String> fresh = splitClean(area.getText().toString());
        new Thread(() -> {
            final int old = DictStore.readLines(e.file).size();
            ui.post(() -> {
                NetDialog c = new NetDialog(this, L.s("替换全部？", "Replace everything?"),
                        L.s("将把 " + old + " 条整份替换为 " + fresh.size() + " 条，原内容不可恢复。",
                            "Replace all " + old + " entries with " + fresh.size()
                                    + " - this cannot be undone."));
                c.setNegative(L.s("取消", "Cancel"), null);
                c.setDanger(L.s("确认替换", "Replace"), d -> {
                    c.dismiss();
                    if (fresh.isEmpty()) {
                        Toast.makeText(this, L.s("内容为空，已取消", "empty - cancelled"),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new Thread(() -> {
                        boolean ok = DictStore.save(e.file, fresh);
                        final int n = fresh.size();
                        ui.post(() -> {
                            Toast.makeText(this, ok ? L.s("已替换为 " + n + " 条",
                                            "replaced with " + n)
                                            : L.s("保存失败", "Save failed"),
                                    Toast.LENGTH_SHORT).show();
                            refresh();
                        });
                    }).start();
                });
                c.show();
            });
        }).start();
    }

    // ---------------- 新建 ----------------

    private void dialogNewPlain() {
        NetDialog dlg = new NetDialog(this, L.s("新建普通字典", "New plain dictionary"), L.s("每行一个密码。", "One passphrase per line."));
        EditText nameEt = dlg.addField(L.s("字典名称", "Dictionary name"), L.s("我的弱口令", "My weak passphrases"));
        EditText bodyEt = dlg.addTextArea("每行一个密码", "", 7);
        dlg.addHint(L.s("长度不足 8 位的会被自动忽略（WPA 口令至少 8 位）。", "Entries shorter than 8 characters are skipped (WPA requires at least 8)."));
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.setPositive(L.s("创建", "Create"), d -> {
            String name = nameEt.getText().toString().trim();
            if (name.isEmpty()) name = "新字典";
            String body = bodyEt.getText().toString();
            /* 空内容不得落盘（2026-12-05，P1）。
             *
             * 旧实现无条件 save(f, splitLines(body))：内容为空时
             * splitLines 返回空列表，DictStore.save 照样创建了一个
             * 0 字节文件，界面报「已创建」。真机实测生成了
             * 「我的弱口令 / 0 B」这样的空字典，用户以为建好了。
             *
             * 更糟的是之后在破解页选中它会走 loadDictFile → 空列表。
             * （那条路径本轮也加了守卫，但这里更该拦住源头。）
             */
            java.util.List<String> lines = splitLines(body);
            if (lines.isEmpty()) {
                Toast.makeText(this, L.s(
                                "内容为空：至少要有一行 8 位以上的口令。未创建任何文件。",
                                "Nothing to create: at least one entry of 8+ characters is "
                                        + "required. No file was created."),
                        Toast.LENGTH_LONG).show();
                return;
            }
            File f = new File(DictStore.defaultDir(this), name + ".txt");
            final String fn = name;
            final java.util.List<String> content = lines;
            new Thread(() -> {
                boolean ok = DictStore.save(f, content);
                ui.post(() -> {
                    Toast.makeText(this, ok
                                    ? L.s("已创建 ", "Created ") + fn
                                    + L.s("（" + content.size() + " 条）",
                                            " (" + content.size() + " entries)")
                                    : L.s("创建失败", "Create failed"),
                            Toast.LENGTH_SHORT).show();
                    refresh();
                });
            }).start();
        });
        dlg.show();
    }

    private void dialogNewRule() {
        NetDialog dlg = new NetDialog(this, L.s("新建规则字典", "New rule dictionary"),
                L.s("用区间描述海量口令，不占空间。", "Describe huge sets with a range — takes no space."));
        EditText nameEt   = dlg.addField(L.s("名称", "Name"), "8位纯数字");
        EditText prefixEt = dlg.addField(L.s("前缀（可空）", "Prefix (optional)"), "");
        EditText suffixEt = dlg.addField(L.s("后缀（可空）", "Suffix (optional)"), "");
        EditText startEt  = dlg.addField(L.s("起始", "Start"), "00000000");
        EditText endEt    = dlg.addField(L.s("末尾", "End"), "99999999");
        EditText stepEt   = dlg.addField(L.s("步长（默认 1）", "Step (default 1)"), "1");

        TextView est = new TextView(this);
        est.setTextSize(AmberTheme.FS_SMALL);
        est.setTextColor(ACCENT);
        est.setPadding(px(4), px(8), px(4), px(4));
        dlg.addView(est);

        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) {
                try {
                    long st = Long.parseLong(startEt.getText().toString().trim());
                    long en = Long.parseLong(endEt.getText().toString().trim());
                    long sp = 1;
                    try { sp = Long.parseLong(stepEt.getText().toString().trim()); }
                    catch (Exception ignored) {}
                    if (sp <= 0) sp = 1;
                    if (en < st) { est.setText(L.s("起始大于末尾，不会生成任何口令", "Start is greater than end — nothing will be generated")); return; }
                    long n = (en - st) / sp + 1;
                    /* 2026-12-03：这里原来写死「7 秒/条」，与 CostMeter 的 6 秒/条、
                     * DictSources 的 0.67 秒/条、Prefs 的 1 秒/条 四套口径并存。
                     * 现在统一走 RateModel（全 App 唯一来源）。 */
                    est.setText(L.f("约 %s 条，", "about %s entries, ", DictRule.formatCount(n))
                            + io.github.wlmosv_png.wpaforge.audit.RateModel
                                    .estimateText(n));
                } catch (Exception ex) {
                    est.setText(L.s("填入纯数字的起始与末尾后会显示预估条数", "Fill in numeric start and end to see the estimated count"));
                }
            }
        };
        startEt.addTextChangedListener(watcher);
        endEt.addTextChangedListener(watcher);
        stepEt.addTextChangedListener(watcher);
        watcher.afterTextChanged(null);

        dlg.addHint(L.s("条数不是越多越好。",
                        "More entries is not better.")
                + "\n" + io.github.wlmosv_png.wpaforge.audit.RateModel.basisNote());
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.setPositive(L.s("创建", "Create"), dd -> {
            DictRule r = new DictRule();
            r.prefix = prefixEt.getText().toString().trim();
            r.suffix = suffixEt.getText().toString().trim();
            r.start = startEt.getText().toString().trim();
            r.end = endEt.getText().toString().trim();
            try { r.step = Integer.parseInt(stepEt.getText().toString().trim()); }
            catch (Exception ignored) { r.step = 1; }
            if (!r.isValid()) {
                Toast.makeText(this, L.s("起始和末尾必须填", "Start and end are required"), Toast.LENGTH_SHORT).show();
                return;
            }
            String name = nameEt.getText().toString().trim();
            if (name.isEmpty()) name = "新规则";
            File f = new File(DictStore.defaultDir(this), name + ".txt");
            final DictRule rule = r;
            final String fn = name;
            new Thread(() -> {
                boolean ok = DictStore.saveRule(f, rule);
                final long n = rule.estimateCount();
                ui.post(() -> {
                    Toast.makeText(this, ok
                            ? L.s("已创建 ", "Created ") + fn + "（约 " + DictRule.formatCount(n) + L.s(" 条）", " entries)")
                            : L.s("创建失败", "Create failed"), Toast.LENGTH_LONG).show();
                    refresh();
                });
            }).start();
        });
        dlg.show();
    }

    /**
     * 把内置核心档合并去重成一份「精华包」（2026-11-15）。
     *
     * <p>为什么值得单独一个入口：核心档头部高度重叠（{@code 12345678} 同时出现在多本里），
     * 运行期靠 {@code triedSet} 去重不彻底 ——
     * 它只收「已证实为错」的候选，在拿不到候选级证据的目标上，重复的头部会被每本各试一遍。
     * 合并一次能省掉两成在线时间，而且**原始各本一条不动**
     * （你单独用某本、或改过某本都不受影响）。
     *
     * <h3>数字不再写死（2026-12-05 P1 整改）</h3>
     * 旧注释写「7 本核心档」「合计约 1.35 万条」「并集约 1.08 万条」——
     * 而 {@link BuiltinMerge#mergeableCore()} 实际只返回 4 本（02/09/10 已归档或隔离），
     * 实测 raw=10774、kept=8631。文案与实现差着一整代。
     *
     * <p>现在这三处数字全部删掉，改为运行期从 {@link BuiltinMerge.Out} 取真实值，
     * 弹窗里显示的就是这次实际合并的结果。任务书要求「所有数量必须来自真实数据或
     * 统一统计接口，不得在 UI 中硬编码资产数量」。
     *
     * <p>取自**磁盘上已释放**的文件而不是 assets：你改过的内容才是你真正会跑的。
     */
    private void buildEssentialPack() {
        final File dir = DictStore.defaultDir(this);
        new Thread(() -> {
            java.util.List<io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.Item> books =
                    BuiltinMerge.mergeableCore();
            BuiltinMerge.Out out = BuiltinMerge.merge(books, BuiltinMerge.dirSource(dir));
            String msg;
            if (out.keptCount() <= 0) {
                msg = L.s("没找到可合并的内置字典 —— 先到「插入内置字典」释放一次",
                        "No built-in dictionaries found — restore them first");
            } else {
                File f = new File(dir, BuiltinMerge.mergedName());
                boolean ok = DictStore.save(f, out.lines);
                /* 文案里的每个数字都来自 out（本次真实合并结果）——
                 * 任务书要求「不得在 UI 中硬编码资产数量」。
                 * 被闸门拒掉的条数也如实报出来，否则用户会以为「少了几条是丢了」。 */
                String rejNote = out.rejectedCount > 0
                        ? L.s("；另有 " + out.rejectedCount
                                        + " 条未通过校验（长度或字符集不合规）已剔除",
                              "; " + out.rejectedCount
                                      + " entries failed validation (length/charset) and were dropped")
                        : "";
                msg = ok
                        ? L.s("已生成 " + f.getName() + "：" + out.rawCount + " 条 → "
                                + out.keptCount() + " 条，去掉重复 " + out.duplicates()
                                + " 条（"
                                + String.format(java.util.Locale.US, "%.1f", out.dupPercent())
                                + "%），" + PhoneSegs.estimateText(out.keptCount()) + rejNote,
                            "Built " + f.getName() + ": " + out.rawCount + " -> "
                                + out.keptCount() + " entries" + rejNote)
                        : L.s("生成失败", "Build failed");
            }
            final String m = msg;
            ui.post(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                refresh();
            });
        }, "wpaforge-merge").start();
    }

    // ================================================================ 手机号字典向导（1.9.110）

    /** 向导里用户筛出的全国 3 位号段（跨对话框保留，避免每次重选）。 */
    private final java.util.LinkedHashSet<String> phoneNatPicked =
            new java.util.LinkedHashSet<>();

    /** 上次向导选中的预算档（秒），默认 1 小时。 */
    private long phoneBudget = PhoneDictPlan.BUDGET_1H;

    /**
     * 手机号字典向导：只问三件事。
     *
     * <h3>为什么重做</h3>
     * 旧对话框是「填号段 / 填年龄 / 勾高频尾号」三件器械，用户勾完不知道自己
     * 承诺了 16 小时还是 139 天 —— 而这两个数字差 200 倍。
     *
     * <p>现在改成：<b>号段从哪来 → 愿意等多久 → 看计划</b>。
     * 中间所有取舍（尾号族、段数、能不能在线跑）由 {@link PhoneDictPlan} 算，
     * 界面只负责把「条数 / 耗时 / 为什么这么排」如实摆出来。
     *
     * <h3>不动的部分</h3>
     * 旧的 {@link #dialogNewPhoneDict()} 保留为「高级：手动填号段」，
     * 所以现有调用点与既有测试断言不受影响。
     */
    private void showPhoneDictWizard() {
        final int nowYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);

        NetDialog dlg = new NetDialog(this,
                L.s("手机号字典", "Mobile-number dictionary"),
                L.s("先说一件事：这只有在「WiFi 口令 = 屋主手机号」时才有用。"
                                + "公开统计里 11 位纯数字约占家用口令 13.9%，而其中多数是手机号。",
                        "This only helps when the Wi-Fi password is the owner's mobile "
                                + "number (11-digit numbers are ~13.9% of home passwords)."));

        // ── ① 号段来源 ────────────────────────────────────────────
        dlg.addHint(L.s("① 号段从哪来（两路可叠加）",
                "1) Where do the segments come from (both can combine)"));

        EditText segEt = dlg.addField(
                L.s("本地号段：粘贴你/家人的号码，只取前 7 位",
                        "Local segments: paste numbers you own (only first 7 digits kept)"),
                "");
        segEt.setInputType(InputType.TYPE_CLASS_TEXT);

        EditText ageEt = dlg.addField(
                L.s("屋主的年龄（可空，用来猜老号段）", "Owner's age (optional)"),
                "");
        ageEt.setInputType(InputType.TYPE_CLASS_NUMBER);

        // ── ② 全国号段筛选 ────────────────────────────────────────
        dlg.addHint(L.s("② 全国号段筛选（不知道归属地时用）",
                "2) National segment filter (when the region is unknown)"));

        LinearLayout natRow = new LinearLayout(this);
        natRow.setOrientation(LinearLayout.VERTICAL);

        final TextView natState = new TextView(this);
        natState.setTextSize(AmberTheme.FS_MICRO);
        natState.setLineSpacing(px(3), 1f);
        natState.setPadding(px(2), px(4), px(2), px(6));
        natState.setTextColor(AmberTheme.TEXT_DIM);

        /* 三个筛选维度：运营商 / 启用年代 / 手动勾段。
         * 每颗胶囊都是"再筛一层"，点开就是一个多选列表 —— 不放输入框，
         * 因为用户不可能记住 54 个号段前缀。 */
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView opChip = wizardChip(L.s("按运营商", "By carrier"), false);
        opChip.setOnClickListener(v -> pickNationalByCarrier(natState));
        chipRow.addView(opChip, wizardChipLp(8));

        TextView eraChip = wizardChip(L.s("按年代", "By era"), false);
        eraChip.setOnClickListener(v -> pickNationalByEra(natState));
        chipRow.addView(eraChip, wizardChipLp(8));

        TextView allChip = wizardChip(L.s("全选/清空", "All / none"), false);
        allChip.setOnClickListener(v -> {
            if (phoneNatPicked.isEmpty()) {
                for (PhoneSegs.Seg s : PhoneSegs.all()) phoneNatPicked.add(s.p3);
            } else {
                phoneNatPicked.clear();
            }
            renderNatState(natState);
            refreshWizardCost();
        });
        chipRow.addView(allChip, wizardChipLp(0));

        natRow.addView(chipRow);
        natRow.addView(natState);
        dlg.addView(natRow);

        // ── ③ 预算 ────────────────────────────────────────────────
        dlg.addHint(L.s("③ 我愿意等多久", "3) How long am I willing to wait"));

        LinearLayout budRow = new LinearLayout(this);
        budRow.setOrientation(LinearLayout.HORIZONTAL);
        final java.util.List<TextView> budChips = new java.util.ArrayList<>();
        final long[] budgets = PhoneDictPlan.budgets();
        for (long b : budgets) {
            final long fb = b;
            TextView chip = wizardChip(PhoneDictPlan.budgetLabel(b, L.s("a", "b").equals("a")), b == phoneBudget);
            chip.setOnClickListener(v -> {
                phoneBudget = fb;
                for (int i = 0; i < budgets.length; i++) {
                    styleWizardChip(budChips.get(i), budgets[i] == phoneBudget);
                }
                refreshWizardCost();
            });
            budChips.add(chip);
            budRow.addView(chip, wizardChipLp(budgets[budgets.length - 1] == b ? 0 : 6));
        }
        dlg.addView(budRow);

        // ── ④ 实时计划预览 ────────────────────────────────────────
        final TextView preview = new TextView(this);
        preview.setTextSize(AmberTheme.FS_SMALL);
        preview.setLineSpacing(px(4), 1f);
        preview.setPadding(px(6), px(10), px(6), px(6));
        preview.setBackground(roundBgStroked(AmberTheme.SUNKEN, AmberTheme.EDGE,
                AmberTheme.RADIUS_CHIP, 0.8f));
        dlg.addView(preview);

        /* 预览与生成必须同源：都走 wizardPlan()，否则会出现「预览 1 万、建出 1 亿」。 */
        this.wizardPreview = preview;
        this.wizardSegEt = segEt;
        this.wizardAgeEt = ageEt;
        this.wizardNowYear = nowYear;
        this.wizardNatState = natState;

        android.text.TextWatcher w = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { refreshWizardCost(); }
        };
        segEt.addTextChangedListener(w);
        ageEt.addTextChangedListener(w);

        renderNatState(natState);
        refreshWizardCost();

        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.setNeutral(L.s("高级", "Advanced"), dd -> dialogNewPhoneDict());
        dlg.setPositive(L.s("建这本字典", "Create"), dd -> {
            PhoneDictPlan.Plan p = wizardPlan();
            if (p == null || !p.hasOnline()) {
                Toast.makeText(this, L.s(
                                "当前条件下没有能在预算内跑完的组合 —— 缩小号段、延长时间，或导出全量",
                                "Nothing fits the budget - narrow segments, add time, or export"),
                        Toast.LENGTH_LONG).show();
                return;
            }
            createFromPlan(p, L.s("手机号字典", "phone dict"));
        });
        dlg.show();
    }

    /** 向导控件的临时引用（对话框关闭即失效，不参与持久状态）。 */
    private TextView wizardPreview;
    private EditText wizardSegEt;
    private EditText wizardAgeEt;
    private TextView wizardNatState;
    private int wizardNowYear;

    /** 按运营商挑全国号段。 */
    private void pickNationalByCarrier(TextView natState) {
        int[] ops = {PhoneSegs.OP_MOBILE, PhoneSegs.OP_UNICOM,
                PhoneSegs.OP_TELECOM, PhoneSegs.OP_BROADNET, PhoneSegs.OP_MVNO};
        NetDialog d = new NetDialog(this, L.s("按运营商筛号段", "Filter by carrier"), null);
        for (int op : ops) {
            int n = PhoneSegs.byOperator(op).size();
            d.addItem(PhoneSegs.opName(op) + L.s("（" + n + " 个号段）", " (" + n + " segs)"),
                    dd -> {
                        phoneNatPicked.clear();
                        for (PhoneSegs.Seg s : PhoneSegs.byOperator(op)) phoneNatPicked.add(s.p3);
                        renderNatState(natState);
                        refreshWizardCost();
                    });
        }
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /** 按启用年代挑全国号段（对应「某个年龄段的人当年办的卡」）。 */
    private void pickNationalByEra(TextView natState) {
        NetDialog d = new NetDialog(this, L.s("按启用年代筛号段", "Filter by era"), null);
        d.addHint(L.s("号段的启用年份是公开信息，不是个人信息 —— 一个号段覆盖上万人。",
                "Segment launch years are public - one segment covers tens of thousands."));
        final int[][] eras = {
                {1994, 2000}, {2001, 2007}, {2008, 2013}, {2014, 2019}, {2020, 2030}};
        for (int[] e : eras) {
            final int y1 = e[0], y2 = e[1];
            int n = 0;
            for (PhoneSegs.Seg s : PhoneSegs.all()) {
                if (s.year >= y1 && s.year <= y2) n++;
            }
            d.addItem(y1 + "–" + y2 + L.s("（" + n + " 个号段）", " (" + n + " segs)"),
                    dd -> {
                        phoneNatPicked.clear();
                        for (PhoneSegs.Seg s : PhoneSegs.all()) {
                            if (s.year >= y1 && s.year <= y2) phoneNatPicked.add(s.p3);
                        }
                        renderNatState(natState);
                        refreshWizardCost();
                    });
        }
        d.setNegative(L.s("取消", "Cancel"), null);
        d.show();
    }

    /** 刷新「已筛出几个全国段」。 */
    private void renderNatState(TextView natState) {
        if (natState == null) return;
        if (phoneNatPicked.isEmpty()) {
            natState.setText(L.s("未筛选 —— 将用全国 54 个号段广撒网（命中率低于本地段）",
                    "No filter - all 54 segments (wide net, lower hit rate)"));
            natState.setTextColor(AmberTheme.TEXT_FAINT);
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append(L.s("已筛出 " + phoneNatPicked.size() + " 个号段：",
                    phoneNatPicked.size() + " segments: "));
            int i = 0;
            for (String p : phoneNatPicked) {
                if (i++ >= 12) { sb.append("…"); break; }
                sb.append(p).append(' ');
            }
            natState.setText(sb.toString().trim());
            natState.setTextColor(ACCENT);
        }
    }

    /** 当前输入 → 计划（预览与创建的唯一来源）。 */
    private PhoneDictPlan.Plan wizardPlan() {
        if (wizardSegEt == null) return null;
        java.util.List<String> local = new java.util.ArrayList<>(
                PhoneSegs.extractSeg7(wizardSegEt.getText().toString()));

        // 没填本地段时，用年龄猜（与旧对话框一致的口径）
        if (local.isEmpty() && wizardAgeEt != null) {
            int age = 0;
            try {
                age = Integer.parseInt(wizardAgeEt.getText().toString().trim());
            } catch (Exception ignored) {
            }
            if (age > 0) {
                for (PhoneSegs.Seg s : PhoneSegs.forAge(age, wizardNowYear)) {
                    if (local.size() >= 3) break;
                    local.add(s.p3);
                }
            }
        }
        return PhoneDictPlan.decide(local, new java.util.ArrayList<>(phoneNatPicked),
                phoneBudget, wizardNowYear);
    }

    /** 刷新预览（条数 / 耗时 / 为什么这么排）。 */
    private void refreshWizardCost() {
        if (wizardPreview == null) return;
        final boolean zh = L.s("a", "b").equals("a");
        PhoneDictPlan.Plan p = wizardPlan();
        if (p == null) {
            wizardPreview.setText("");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(p.headline(zh));

        /* 每步一行，紧凑：段数 × 尾号族 → 条数 · 耗时。
         * 不再在每一步下面挂 why —— 两行 why 就会把预览撑出可视区，
         * 用户看到的是「只有第一步」（实测截图确认）。排序原则统一在下面说一句。 */
        for (PhoneDictPlan.Step s : p.steps) {
            sb.append('\n').append("· ").append(s.summary(zh))
                    .append(" → ").append(DictRule.formatCount(s.entries))
                    .append(zh ? " 条" : " entries")
                    .append(" · ").append(RateModel.textOfSeconds(s.seconds));
        }
        if (p.steps.size() > 1) {
            sb.append('\n').append(L.s(
                    "排序原则：先覆盖更多号段（段猜错就全错），再加深尾号",
                    "Order: cover more segments first (a wrong segment is a total miss), "
                            + "then deepen the tails"));
        }
        // 备选：覆盖优先策略下没被选中的更深档，让用户自己决定
        if (!p.alternatives.isEmpty()) {
            sb.append('\n').append(L.s("也可以选：", "Alternatives: "));
            boolean first = true;
            for (PhoneDictPlan.Step s : p.alternatives) {
                if (!first) sb.append(zh ? "、" : ", ");
                first = false;
                sb.append(s.summary(zh)).append(" ")
                        .append(RateModel.textOfSeconds(s.seconds));
            }
        }
        if (!p.exportOnly.isEmpty()) {
            PhoneDictPlan.Step e = p.exportOnly.get(0);
            sb.append('\n').append(L.s("只能导出：", "Export only: "))
                    .append(e.summary(zh)).append(" ")
                    .append(DictRule.formatCount(e.entries)).append(zh ? " 条" : " entries")
                    .append(zh ? "（手机上跑不完，用 PC 显卡）" : " (PC GPU only)");
        }
        if (!p.hasOnline() && !p.exportOnly.isEmpty()) {
            sb.append('\n').append(L.s("现在是「只能导出」状态 —— 想在线跑就延长时间或缩小号段。",
                    "Currently export-only - add time or narrow segments to run online."));
        }
        wizardPreview.setText(sb.toString());
        wizardPreview.setTextColor(p.hasOnline() ? TEXT : AmberTheme.WARN);
    }

    /** 按计划落盘（预览与生成同源）。 */
    private void createFromPlan(PhoneDictPlan.Plan p, String name) {
        final java.util.List<PhoneDictPlan.Step> steps = new java.util.ArrayList<>(p.steps);
        final int yr = wizardNowYear;
        final String fn = (name == null || name.trim().isEmpty())
                ? L.s("手机号字典", "phone dict") : name.trim();

        ui.post(() -> Toast.makeText(this,
                L.s("正在生成 " + DictRule.formatCount(p.totalEntries) + " 条…",
                        "Generating " + DictRule.formatCount(p.totalEntries) + " entries…"),
                Toast.LENGTH_SHORT).show());

        new Thread(() -> {
            /* 多步时合并成一个文件：先把每一步的候选/规则算出来，再统一落盘。
             * 注意 steps 之间在「号段」维度上互不重叠（本地段 vs 全国段），
             * 所以不会重复；同号段集合内的 T1/T2/T3 是包含关系，已由
             * PhoneDictPlan.pickLargest 保证只取一档。 */
            java.util.LinkedHashSet<String> lines = new java.util.LinkedHashSet<>();
            DictRule singleRule = null;
            long est = 0;

            for (PhoneDictPlan.Step s : steps) {
                est += s.entries;
                if (s.tier.sampled()) {
                    int limit = (int) Math.min(s.entries + 16, 2_000_000L);
                    lines.addAll(PhoneDictPlan.expandOf(s, yr, limit));
                } else {
                    // 全排列族：没法在内存里展开，只能存规则
                    DictRule r = PhoneDictPlan.ruleOf(s);
                    if (r != null && steps.size() == 1) singleRule = r;
                }
            }

            boolean ok;
            File f = new File(DictStore.defaultDir(this), fn + ".txt");
            if (singleRule != null && lines.isEmpty()) {
                ok = DictStore.saveRule(f, singleRule);
            } else {
                ok = DictStore.save(f, new java.util.ArrayList<>(lines));
            }

            final boolean tok = ok;
            final long en = lines.isEmpty() ? est : lines.size();
            ui.post(() -> {
                String msg = tok
                        ? L.s("已创建 " + fn + "（" + DictRule.formatCount(en) + " 条，"
                                        + RateModel.textOfSeconds(DictSources.estimateSeconds(en)) + "）",
                                "Created " + fn + " (" + DictRule.formatCount(en) + " entries, "
                                        + RateModel.textOfSeconds(DictSources.estimateSeconds(en)) + ")")
                        : L.s("创建失败", "Create failed");
                Toast.makeText(this, msg, tok ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                if (tok) refresh();
            });
        }, "phone-dict-gen").start();
    }

    // ---------------------------------------------------------------- 胶囊小工具

    /** 向导里的小胶囊（与 WPS 页日志筛选同一套观感）。 */
    private TextView wizardChip(String label, boolean on) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(AmberTheme.FS_MICRO);
        t.setGravity(android.view.Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(px(10), px(7), px(10), px(7));
        t.setClickable(true);
        t.setFocusable(true);
        styleWizardChip(t, on);
        return t;
    }

    private void styleWizardChip(TextView t, boolean on) {
        if (t == null) return;
        t.setTextColor(on ? AmberTheme.ON_ACCENT : AmberTheme.TEXT_DIM);
        t.setBackground(roundBg(on ? ACCENT : AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
    }

    private LinearLayout.LayoutParams wizardChipLp(int gapDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(gapDp);
        return lp;
    }

    /**
     * 按手机号段生成字典（2026-11-14 新增）。
     *
     * <p>为什么不让用户自己写规则：手机号的规模必须先算账 ——
     * 一个号段（前 7 位）× 后 4 位 = 1 万条 ≈ 在线 1.9 小时；
     * 54 个号段 × 后 8 位 = 54 亿条 ≈ 在线 114 年。
     * 所以这里把「条数 / 预计耗时 / 能不能在线跑」实时摆在按钮上方，
     * 用户按创建之前就知道自己在承诺什么。
     *
     * <p>号段只取前 7 位（{@link PhoneSegs#extractSeg7}），完整号码永远不会
     * 被写进字典文件。
     *
     * <p>没填号段时可填「屋主大致年龄」，按公开号段启用年份挑最接近的 3 段
     * （见 {@link PhoneSegs#forAge}）—— 这一路必然是 54 亿量级，只能离线。
     */
    private void dialogNewPhoneDict() {
        NetDialog dlg = new NetDialog(this, L.s("按手机号段生成字典", "Generate from mobile segments"),
                L.s("号段从你自己/家人的号码来，只保留前 7 位。",
                        "Segments come from numbers you already have; only the first 7 digits are kept."));
        EditText nameEt = dlg.addField(L.s("名称", "Name"), L.s("手机号字典", "phone dict"));
        EditText segEt  = dlg.addField(L.s("号段（前 7 位，可空）", "Segments (7 digits, optional)"),
                "1380512,1390512");
        segEt.setInputType(InputType.TYPE_CLASS_TEXT);
        EditText ageEt  = dlg.addField(L.s("屋主大致年龄（可空）", "Owner's rough age (optional)"), "40");
        ageEt.setInputType(InputType.TYPE_CLASS_NUMBER);

        CheckBox fast = new CheckBox(this);
        fast.setText(L.s("只跑后 4 位高频形态（快）", "Only common 4-digit tails (fast)"));
        fast.setTextColor(TEXT);
        fast.setTextSize(AmberTheme.FS_SMALL);
        fast.setChecked(true);
        dlg.addView(fast);

        TextView prev = new TextView(this);
        prev.setTextSize(AmberTheme.FS_SMALL);
        prev.setTextColor(ACCENT);
        prev.setPadding(px(4), px(8), px(4), px(4));
        dlg.addView(prev);

        final int nowYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);

        Runnable upd = () -> {
            List<String> segs = new ArrayList<>(PhoneSegs.extractSeg7(segEt.getText().toString()));
            boolean fromAge = false;
            if (segs.isEmpty()) {
                int age = 0;
                try { age = Integer.parseInt(ageEt.getText().toString().trim()); }
                catch (Exception ignored) {}
                if (age > 0) {
                    List<PhoneSegs.Seg> win = PhoneSegs.forAge(age, nowYear);
                    for (int i = 0; i < win.size() && i < 3; i++) segs.add(win.get(i).p3);
                    fromAge = !segs.isEmpty();
                }
            }
            if (segs.isEmpty()) {
                prev.setText(L.s("还没号段 —— 填一个本地号段，或填屋主年龄自动挑",
                        "No segments yet — enter a local one, or an age to pick for you"));
                return;
            }
            long entries = phoneEntries(segs, fast.isChecked(), nowYear);
            StringBuilder sb = new StringBuilder();
            sb.append(L.s("号段 ", "segments ")).append(segs.size());
            if (fromAge) sb.append(L.s("（按年龄挑）", " (picked by age)"));
            sb.append("  ·  ").append(DictRule.formatCount(entries)).append(L.s(" 条", " entries"));
            sb.append("  ·  ").append(PhoneSegs.estimateText(entries));
            sb.append("\n").append(PhoneSegs.onlineFeasible(entries)
                    ? L.s("可以在线跑", "runnable online")
                    : L.s("在线跑不完 —— 建好后用导出交给 PC 显卡", "Too large online — export it for a PC GPU"));
            prev.setText(sb.toString());
        };

        android.text.TextWatcher w = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { upd.run(); }
        };
        segEt.addTextChangedListener(w);
        ageEt.addTextChangedListener(w);
        fast.setOnCheckedChangeListener((btn, checked) -> upd.run());
        upd.run();

        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.setPositive(L.s("创建", "Create"), dd -> {
            List<String> segs = new ArrayList<>(PhoneSegs.extractSeg7(segEt.getText().toString()));
            int age = 0;
            try { age = Integer.parseInt(ageEt.getText().toString().trim()); }
            catch (Exception ignored) {}
            if (segs.isEmpty() && age > 0) {
                List<PhoneSegs.Seg> win = PhoneSegs.forAge(age, nowYear);
                for (int i = 0; i < win.size() && i < 3; i++) segs.add(win.get(i).p3);
            }
            if (segs.isEmpty()) {
                Toast.makeText(this, L.s("先填一个号段或屋主年龄", "Enter a segment or an age first"),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            String name = nameEt.getText().toString().trim();
            if (name.isEmpty()) name = L.s("手机号字典", "phone dict");
            final List<String> fs = segs;
            final boolean fastOn = fast.isChecked();
            final String fn = name;
            File f = new File(DictStore.defaultDir(this), name + ".txt");
            new Thread(() -> {
                boolean ok;
                long entries;
                if (fs.get(0).length() == 7) {
                    if (fastOn) {
                        List<String> lines = PhoneSegs.expandTails(fs, PhoneSegs.tailPatterns(nowYear), 500000);
                        entries = lines.size();
                        ok = DictStore.save(f, lines);
                    } else {
                        DictRule r = PhoneSegs.fullRule(fs);
                        entries = r.estimateCount();
                        ok = DictStore.saveRule(f, r);
                    }
                } else {
                    DictRule r = PhoneSegs.nationalRuleOf(fs);
                    entries = r.estimateCount();
                    ok = DictStore.saveRule(f, r);
                }
                final boolean tok = ok;
                final long en = entries;
                ui.post(() -> {
                    String msg = tok
                            ? L.s("已创建 ", "Created ") + fn + "（" + DictRule.formatCount(en)
                              + L.s(" 条，", " entries, ") + PhoneSegs.estimateText(en) + L.s("）", ")")
                              + (PhoneSegs.onlineFeasible(en) ? ""
                                 : L.s(" —— 在线跑不完，用导出交给 PC", " — export it for a PC"))
                            : L.s("创建失败", "Create failed");
                    Toast.makeText(this, msg, tok ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                    refresh();
                });
            }).start();
        });
        dlg.show();
    }

    /**
     * 手机号字典的条数。号段是 7 位则乘后 4 位的空间，是 3 位则乘后 8 位。
     * 与创建时的口径**必须一致**，否则预览说 1 万、建出来 1 亿。
     */
    static long phoneEntries(List<String> segs, boolean fast, int nowYear) {
        return PhoneSegs.entriesOf(segs, fast, nowYear);
    }

    private List<String> splitLines(String s) {
        List<String> out = new ArrayList<>();
        for (String l : s.split("\n")) {
            String t = l.trim();
            if (!t.isEmpty() && !t.startsWith("#")) out.add(t);
        }
        return out;
    }

    // ---------------- 导入 ----------------

    private void pickFile() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器: " + e, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;

        // 选目录（字典存放位置）
        if (req == REQ_PICK_DIR) {
            handlePickedDir(data);
            return;
        }

        if (req != REQ_PICK) return;

        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }

        new Thread(() -> {
            int ok = 0;
            StringBuilder report = new StringBuilder();
            for (Uri u : uris) {
                try {
                    // 关键：保留原文件名，别用时间戳
                    String orig = queryDisplayName(u);
                    if (orig == null || orig.isEmpty()) {
                        orig = "导入-" + System.currentTimeMillis() % 100000 + ".txt";
                    }
                    if (!orig.toLowerCase().endsWith(".txt")
                            && !orig.toLowerCase().endsWith(".lst")
                            && !orig.toLowerCase().endsWith(".dic")) {
                        orig = orig + ".txt";
                    }
                    File dst = new File(DictStore.defaultDir(this), orig);

                    // 重名时加序号，不覆盖已有字典
                    int seq = 1;
                    String base = orig.replaceAll("\\.(txt|lst|dic)$", "");
                    String ext = orig.substring(base.length());
                    while (dst.exists()) {
                        dst = new File(DictStore.defaultDir(this), base + "-" + (seq++) + ext);
                    }

                    try (InputStream in = getContentResolver().openInputStream(u);
                         FileOutputStream out = new FileOutputStream(dst)) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    report.append(dst.getName()).append("\n");
                    ok++;
                } catch (Exception e) {
                    report.append(L.s("失败: ", "Failed: ")).append(e).append("\n");
                }
            }
            final int n = ok;
            final String rep = report.toString();
            ui.post(() -> {
                Toast.makeText(this, L.s("导入 ", "Imported ") + n + L.s(" 个文件", " file(s)"), Toast.LENGTH_SHORT).show();
                if (!rep.isEmpty()) android.util.Log.i("WPAForge", L.s("导入结果:\n", "Import result:\n") + rep);
                refresh();
            });
        }).start();
    }

    /** 从 SAF 的 Uri 里取原始文件名 */
    private String queryDisplayName(Uri u) {
        try (android.database.Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return null;
    }

    // ---------------- 统计 / 合并 / 删除 ----------------

    private void showStats(DictStore.Entry e) {
        new Thread(() -> {
            /* 五个数字全部来自 DictCount（2026-12-05 计数口径统一）。
             * 以前这里用 DictStore.count() 报「条数」，规则字典会显示 1 亿，
             * 与「抽样 2000 条」放在一起用户无法理解。 */
            io.github.wlmosv_png.wpaforge.audit.DictCount dc = e.count();
            // 只抽样，不读全量。
            //
            // 原来这里是 100000：对 48 万行的号码变形表会一次
            // 造出十几 MB 的 Candidate 对象，ColorOS 上直接 OOM，
            // 用户点「统计」就闪退。统计本身是抽样语义，
            // 2000 条足够代表长度分布与字符构成。
            List<Candidate> sample = DictStore.load(e, 2000);
            int minLen = 99, maxLen = 0;
            long digits = 0, letters = 0, mixed = 0;
            for (Candidate c : sample) {
                int L = c.password.length();
                if (L < minLen) minLen = L;
                if (L > maxLen) maxLen = L;
                boolean d = c.password.matches("\\d+");
                boolean a = c.password.matches("[A-Za-z]+");
                if (d) digits++;
                else if (a) letters++;
                else mixed++;
            }
            final String body = L.s("文件: ", "File: ") + e.file.getName() + "\n"
                    + L.s("大小: ", "Size: ") + e.sizeLabel() + "\n"
                    + L.s("类型: ", "Type: ") + (e.isRule ? L.s("规则字典", "Rule dictionary") : L.s("普通字典", "Plain dictionary")) + "\n"
                    + "\n" + dc.detail()
                    + L.s("抽样 ", "Sampled ") + sample.size() + L.s(" 条:\n", " entries:\n")
                    + L.s("  纯数字: ", "  digits only: ") + digits + "\n"
                    + L.s("  纯字母: ", "  letters only: ") + letters + "\n"
                    + L.s("  混合: ", "  mixed: ") + mixed + "\n"
                    + L.s("  长度范围: ", "  length range: ") + (sample.isEmpty() ? "-" : minLen + " ~ " + maxLen);
            ui.post(() -> showDialog("统计: " + e.name, body));
        }).start();
    }

    private void doMerge() {
        if (selected.size() < 2) {
            Toast.makeText(this, L.s("先勾选至少 2 本字典：点每行左边的圆圈，或长按整行",
                            "Tick at least 2 dictionaries: tap the circle on the left, or long-press a row"),
                    Toast.LENGTH_LONG).show();
            return;
        }
        final List<File> files = new ArrayList<>();
        for (DictStore.Entry e : selected) files.add(e.file);

        String triedNote = "";
        {
            String key = Prefs.targetKey(this);
            if (key != null && !key.isEmpty()) {
                int n = io.github.wlmosv_png.wpaforge.audit.TriedSet.load(
                        io.github.wlmosv_png.wpaforge.audit.TriedSet.fileFor(this, key)).size();
                if (n > 0) {
                    triedNote = L.s("\n合并结果里跑过的 " + n + " 条候选会在跑的时候自动跳过（按目标分别记）。",
                            "\nThe " + n + " candidates already tried on this target will be "
                                    + "skipped automatically (tracked per target).");
                }
            }
        }
        NetDialog dlg = new NetDialog(this,
                L.s("合并 ", "Merge ") + files.size() + L.s(" 个字典", " dictionaries from the old folder"),
                L.s("重复项会自动去掉。", "Duplicates are removed automatically.") + triedNote);
        EditText et = dlg.addField(L.s("合并后的名称", "Merged name"),
                "合并-" + System.currentTimeMillis() % 10000);
        dlg.addHint(L.s("合并后生成一个新的普通字典，原字典不受影响。", "Creates a new plain dictionary; the originals are untouched."));
        dlg.setNegative(L.s("取消", "Cancel"), null);
        dlg.setPositive(L.s("合并", "Merge"), d -> {
            String name = et.getText().toString().trim();
            if (name.isEmpty()) name = L.s("合并字典", "Merged dictionary");
            File target = new File(DictStore.defaultDir(this), name + ".txt");
            new Thread(() -> {
                int n = DictStore.merge(files, target, 500000);
                // 合并完顺手报出"其中多少条已经跑过" —— 用户不用翻日志也知道会跳过什么
                int skipped = 0;
                String key = Prefs.targetKey(DictActivity.this);
                if (key != null && !key.isEmpty()) {
                    io.github.wlmosv_png.wpaforge.audit.TriedSet tried =
                            io.github.wlmosv_png.wpaforge.audit.TriedSet.load(
                                    io.github.wlmosv_png.wpaforge.audit.TriedSet.fileFor(
                                            DictActivity.this, key));
                    // 流式统计：合并结果可能有几十万行，不能整份读进内存
                    skipped = io.github.wlmosv_png.wpaforge.audit.TriedSet.countIn(target, tried);
                }
                final int skipN = skipped;
                ui.post(() -> {
                    Toast.makeText(DictActivity.this, skipN > 0
                                    ? L.s("合并完成，共 " + n + " 条；其中 " + skipN
                                            + " 条本目标跑过，开始时会自动跳过",
                                          "Merged " + n + " entries; " + skipN
                                                  + " already tried on this target will be skipped")
                                    : L.s("合并完成，共 " + n + " 条",
                                          "Merge complete, " + n + " entries"),
                            Toast.LENGTH_LONG).show();
                    refresh();
                });
            }).start();
        });
        dlg.show();
    }

    private void confirmDelete(DictStore.Entry e) {
        boolean inPlan = planOrderByPath.containsKey(e.file.getAbsolutePath());
        String body = L.s("「", "“") + e.name + L.s("」将移入回收站，可随时恢复。", "” will be moved to the trash and can be restored.");
        if (inPlan) {
            body += L.s("\n\n这本在「多字典计划」里：移入回收站后计划里它的引用会失效，\n但不会删掉其他字典或计划本身。",
                    "\n\nThis dictionary is in the plan: trashing it breaks the plan's reference to it, but deletes nothing else.");
        }
        NetDialog d = new NetDialog(this, L.s("移入回收站", "Move to trash"), body);
        d.setNegative(L.s("取消", "Cancel"), null);
        d.setDanger(L.s("移入回收站", "Move to trash"), dlg -> {
            /* 回收站建在文件自己所在目录（2026-12-05，P0）。
             * 固定用 defaultDir 时，私有目录字典跨文件系统 rename 必失败，
             * 「移入回收站」对它完全无效且不报错 —— 真机两次复现。 */
            File moved = DictTrash.trash(e.file.getParentFile(), e.file);
            Toast.makeText(this, moved != null
                            ? L.s("已移入回收站", "Moved to trash")
                            : L.s("移入失败（文件已保留）", "Move failed (file kept)"),
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
        d.show();
    }

    /** 在线字典源列表 */
    private void showOnlineSources() {
        java.util.List<DictSources.Source> sources = DictSources.list();
        NetDialog dlg = new NetDialog(this, L.s("在线字典", "Online sources"),
                L.s("共 ", "Total ") + sources.size()
                        + L.s(" 个公开来源，按类型分组（SecLists 为 MIT，其余多数未声明许可）。",
                                " public sources grouped by type (SecLists is MIT; most others declare no licence).")
                        + L.s("本应用只提供下载入口，不打包任何数据。",
                                " This app only links; it bundles no data.")
                        + L.s("\n在线爆破每个候选都要真连一次 AP。条目上标的是「预计」耗时：",
                                "\nEach candidate is a real association attempt. "
                                        + "The time shown is an **estimate**: ")
                        + io.github.wlmosv_png.wpaforge.audit.RateModel.shortBasis());
        String lastCat = "";
        for (DictSources.Source src : sources) {
            // 分类标题：源按类型分组，避免一屏全是看不懂的大表名字
            if (src.category != null && !src.category.isEmpty()
                    && !src.category.equals(lastCat)) {
                lastCat = src.category;
                TextView h = new TextView(this);
                h.setText(src.category);
                h.setTextSize(AmberTheme.FS_BODY);
                h.setTextColor(ACCENT);
                h.setPadding(px(4), px(12), px(4), px(4));
                dlg.addView(h);
            }
            // 每个源做成两行条目
            android.widget.LinearLayout item = new android.widget.LinearLayout(this);
            item.setOrientation(android.widget.LinearLayout.VERTICAL);
            item.setBackground(roundBg(AmberTheme.SUNKEN, AmberTheme.RADIUS_CHIP));
            item.setPadding(px(16), px(14), px(16), px(14));

            TextView n = new TextView(this);
            n.setText(src.name + "   " + src.sizeHint
                    + (src.entries > 0 ? " · " + DictSources.estimateText(src.entries) : "")
                    + (!DictSources.onlineFeasible(src.entries) && src.entries > 0
                    ? L.s("  ⚠ 太大，在线跑不完（建议导出给 PC）",
                          "  ! too large online (export for a PC)") : ""));
            n.setTextSize(AmberTheme.FS_ACTION);
            n.setTextColor(TEXT);
            item.addView(n);

            TextView d = new TextView(this);
            d.setText(src.desc);
            d.setTextSize(AmberTheme.FS_SMALL);
            d.setTextColor(TEXT_DIM);
            d.setPadding(0, px(4), 0, 0);
            item.addView(d);

            TextView lic = new TextView(this);
            lic.setText(L.s("许可: ", "License: ") + src.license + L.s("   点击下载", "   tap to download"));
            lic.setTextSize(AmberTheme.FS_MICRO);
            lic.setTextColor(ACCENT);
            lic.setPadding(0, px(5), 0, 0);
            item.addView(lic);

            item.setOnClickListener(v -> downloadSource(src));
            dlg.addView(item);
        }
        dlg.setNegative(L.s("关闭", "Close"), null);
        dlg.show();
    }

    /** 下载一个源 */
    private void downloadSource(DictSources.Source src) {
        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText(L.s("准备下载…", "Preparing download…"));
        tv.setTextSize(AmberTheme.FS_BODY);
        tv.setTextColor(TEXT);
        tv.setPadding(px(4), px(6), px(4), px(6));

        final NetDialog prog = new NetDialog(this, L.s("正在下载 ", "Downloading ") + src.name, null);
        prog.addView(tv);
        android.widget.TextView noteTv = new android.widget.TextView(this);
        noteTv.setTextSize(AmberTheme.FS_SMALL);
        noteTv.setTextColor(TEXT_DIM);
        noteTv.setPadding(px(4), px(2), px(4), px(6));
        prog.addView(noteTv);
        prog.addHint(L.s("自动过滤掉短于 8 位（WPA 下限）与超过 63 位的口令并去重，"
                        + "所以最终条数会比原始行数少；条目上写的是原始条数。",
                "Entries shorter than 8 (the WPA minimum) or longer than 63 are filtered and duplicates removed, "
                        + "so the final count is lower than the raw line count shown on the item."));
        prog.setNegative(L.s("后台继续", "Continue in background"), null);
        prog.show();

        new Thread(() -> DictSources.download(src, DictStore.defaultDir(this),
                new DictSources.Progress() {
                    @Override public void onNote(String line) {
                        ui.post(() -> noteTv.setText(line));
                    }
                    @Override public void onStart(int totalBytes) {
                        ui.post(() -> tv.setText(totalBytes > 0
                                ? L.s("开始下载，约 ", "Starting, about ") + (totalBytes / 1024) + " KB"
                                : L.s("开始下载…", "Starting…")));
                    }
                    @Override public void onProgress(long downloaded, int totalBytes) {
                        ui.post(() -> {
                            if (totalBytes > 0) {
                                int pct = (int) (downloaded * 100 / totalBytes);
                                tv.setText(L.s("已下载 ", "Downloaded ") + (downloaded / 1024) + " KB  /  "
                                        + (totalBytes / 1024) + " KB   (" + pct + "%)");
                            } else {
                                tv.setText(L.s("已下载 ", "Downloaded ") + (downloaded / 1024) + " KB");
                            }
                        });
                    }
                    @Override public void onDone(java.io.File file, int lines) {
                        ui.post(() -> {
                            prog.dismiss();
                            NetDialog.info(DictActivity.this, L.s("下载完成", "Download complete"),
                                    file.getName() + "\n\n可用口令 " + lines + L.s(" 条，已存入字典目录。", " entries, saved to the dictionary folder."));
                            refresh();
                        });
                    }
                    @Override public void onError(String message) {
                        ui.post(() -> {
                            prog.dismiss();
                            NetDialog.info(DictActivity.this, L.s("下载失败", "Download failed"), message);
                        });
                    }
                })).start();
    }

    /**
     * 打开字典目录。
     *
     * 没有通用的「打开文件夹」Intent，各 ROM 支持不同，所以多路尝试：
     *   1. 交给系统文件管理器（多数 ROM 认 resource/folder）
     *   2. 退而用 ACTION_GET_CONTENT 打开该目录所在位置
     *   3. 全失败则把路径复制到剪贴板并说明在哪找
     */
    private void openFolder() {
        File dir = DictStore.defaultDir(this);
        String path = dir.getAbsolutePath();

        // 1) 标准文件夹 Intent
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse("file://" + path), "resource/folder");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        } catch (Exception ignored) {}

        // 2) 试 DocumentsUI 打开父目录
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse("file://" + (dir.getParent() != null
                    ? dir.getParent() : path)), "vnd.android.document/directory");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        } catch (Exception ignored) {}

        // 3) 兜底：复制路径，并说清楚怎么去
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("path", path));
            }
        } catch (Exception ignored) {}

        NetDialog d = new NetDialog(this, L.s("字典目录", "Dictionary folder"),
                path);
        d.addHint(L.s("没有应用能直接打开文件夹，路径已复制到剪贴板。\n"
                        + "你可以用「文件管理」进入这个路径查看或替换字典文件。",
                "No app can open folders directly. The path is copied to the clipboard.\n"
                        + "Use a file manager to browse it."));
        d.setNegative(L.s("知道了", "Got it"), null);
        d.show();
    }

    private void showDialog(String title, String body) {
        NetDialog.textInfo(this, title, body);
    }
}
