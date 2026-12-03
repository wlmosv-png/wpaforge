package io.github.wlmosv_png.wpaforge.ui;

import io.github.wlmosv_png.wpaforge.L;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 圆角自定义弹窗。替代系统 AlertDialog，跟应用整体视觉一致。
 *
 * 用法：
 *   NetDialog d = new NetDialog(ctx, "标题", "正文");
 *   d.addField(L.s("前缀", "Prefix"), "");
 *   d.setPositive(L.s("创建", "Create"), v -> {...});
 *   d.show();
 */
public final class NetDialog {

    private static final int SURFACE = AmberTheme.CARD;
    private static final int ACCENT  = AmberTheme.ACCENT;
    private static final int TEXT    = AmberTheme.TEXT;
    private static final int TEXT_DIM= AmberTheme.TEXT_DIM;
    private static final int DANGER  = AmberTheme.DANGER;
    private static final int FIELD_BG= AmberTheme.SUNKEN;

    private final Context ctx;
    private final Dialog dialog;
    private final LinearLayout body;
    private final LinearLayout rowButtons;
    private final float dp;

    private Button positiveBtn;
    private Button negativeBtn;

    public NetDialog(Context ctx, String title, String message) {
        this.ctx = ctx;
        this.dp = ctx.getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(io.github.wlmosv_png.wpaforge.ui.UiKit.roundStroked(
                SURFACE, AmberTheme.EDGE,
                px(AmberTheme.RADIUS_CARD), Math.max(1f, dp * 0.8f)));
        root.setPadding(px(22), px(22), px(22), px(16));

        if (title != null && !title.isEmpty()) {
            TextView t = new TextView(ctx);
            t.setText(title);
            t.setTextSize(AmberTheme.FS_TITLE);
            t.setTextColor(TEXT);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            root.addView(t);
        }

        body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        // 只有**内容区**滚动：标题与按钮都固定在弹窗里。
        //
        // 之前是整个 root 一起塞进 ScrollView，而多行输入框会吃掉滑动手势，
        // 于是内容一高，底部的按钮就够不到了 —— 用户的原话是
        // 「没办法正常编辑，都没有保存按钮」。按钮其实一直在，只是被顶出去了。
        ScrollView bodyScroll = new ScrollView(ctx);
        bodyScroll.setClipToPadding(false);
        bodyScroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = px(12);
        root.addView(bodyScroll, blp);

        if (message != null && !message.isEmpty()) {
            body.addView(textBlock(message));
        }

        rowButtons = new LinearLayout(ctx);
        rowButtons.setOrientation(LinearLayout.HORIZONTAL);
        /* 按钮等分整行（2026-12-05，英文界面专项）。
         *
         * 旧实现 gravity=END + 每个按钮 WRAP_CONTENT → 按钮只按文字撑开、
         * 永不收缩。英文两个按钮加起来超过弹窗宽度时，最右侧的 positive
         * 被硬裁在弹窗外（Agent C 实测：334dp vs 360dp 屏只有 287dp）。
         *
         * 改成 CENTER_VERTICAL 让 weight=1 的等分生效；
         * 每个按钮自己 setSingleLine + ellipsize(END)，
         * 文本过长出现「…」而不是整个按钮消失。 */
        rowButtons.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = px(16);
        root.addView(rowButtons, rlp);

        // 不再整体再包一层 ScrollView：按钮已经由 bodyScroll 之外的 root 固定住了，
        // 再包一层会出现双重滚动，手势归属也会打架。
        dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = 0.6f;
            lp.width = (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.92f);
            /* 必须给 height 一个上限（2026-12-05 阶段 D）。
             *
             * 旧实现只设 width、height 留 WRAP_CONTENT，而正文区是
             * weight=1 + ScrollView —— 两者相加时高度会塌陷成「内容一行高」，
             * 于是数据集详情页只显示到「原始行数: 13255」就被切掉。
             *
             * 现在给 82% 屏高：足够长的内容能滚动，短内容也不会撑满全屏
             * （Dialog 会按内容收缩，上限只是「不许超过」）。 */
            lp.height = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.82f);
            w.setAttributes(lp);
        }
        dialog.setCanceledOnTouchOutside(true);
    }

    /** 通用静态构造：立刻显示一个信息弹窗 */
    public static NetDialog info(Context ctx, String title, String message) {
        NetDialog d = new NetDialog(ctx, title, message);
        d.setPositive(L.s("知道了", "Got it"), null);
        d.show();
        return d;
    }

    /** 可滚动的大文本块 */
    public static NetDialog textInfo(Context ctx, String title, String body) {
        NetDialog d = new NetDialog(ctx, title, null);
        TextView tv = new TextView(ctx);
        tv.setText(body);
        tv.setTextSize(AmberTheme.FS_BODY);
        tv.setTextColor(TEXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setLineSpacing(4 * d.dp, 1f);

        ScrollView sv = new ScrollView(ctx);
        sv.setBackground(d.round(FIELD_BG, AmberTheme.RADIUS_CHIP));
        sv.setPadding(d.px(14), d.px(14), d.px(14), d.px(14));
        sv.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, d.px(320));
        d.body.addView(sv, lp);
        d.setPositive(L.s("关闭", "Close"), null);
        d.show();
        return d;
    }

    /** 单行文本块 */
    private TextView textBlock(String msg) {
        TextView tv = new TextView(ctx);
        tv.setText(msg);
        tv.setTextSize(AmberTheme.FS_MONO);
        tv.setTextColor(TEXT_DIM);
        tv.setLineSpacing(px(5), 1f);
        return tv;
    }

    /** 加一个输入框，返回它便于取值 */
    public EditText addField(String hint, String defaultValue) {
        return addField(null, hint, defaultValue);
    }

    /**
     * 加一个输入框，带**常驻标签**。
     *
     * @param label 输入框上方的字段名；null / 空串表示不加标签
     * @param hint  placeholder（示例值）
     *
     * <p>为什么需要（2026-12-05，P1）：{@code addField} 的 hint 只是
     * EditText 的 placeholder —— **一旦填了值就消失**。定向线索表有 7 个框
     * （手机号/姓名/生日/门牌/宽带/旧口令/自由词），用户填完再回头看，
     * 只剩一串值，分不清哪个是哪个。真机验收明确指出这一点。
     *
     * <p>标签与 placeholder 分开：标签说"这是什么字段"，placeholder 给示例值。
     * 填了值之后标签仍在。
     */
    public EditText addField(String label, String hint, String defaultValue) {
        if (label != null && !label.isEmpty()) {
            TextView lab = new TextView(ctx);
            lab.setText(label);
            lab.setTextSize(AmberTheme.FS_SMALL);
            lab.setTextColor(TEXT_DIM);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = px(10);
            body.addView(lab, llp);
        }
        EditText et = new EditText(ctx);
        et.setHint(hint);
        if (defaultValue != null) et.setText(defaultValue);
        et.setTextColor(TEXT);
        et.setHintTextColor(TEXT_DIM);
        et.setTextSize(AmberTheme.FS_ACTION);
        et.setSingleLine(true);
        et.setBackground(round(FIELD_BG, AmberTheme.RADIUS_CHIP));
        et.setPadding(px(14), px(13), px(14), px(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(9);
        body.addView(et, lp);
        return et;
    }

    /** 加一个多行输入框 */
    public EditText addTextArea(String hint, String defaultValue, int minLines) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        if (defaultValue != null) et.setText(defaultValue);
        et.setTextColor(TEXT);
        et.setHintTextColor(TEXT_DIM);
        et.setTextSize(AmberTheme.FS_BODY);
        et.setTypeface(Typeface.MONOSPACE);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setMinLines(minLines);
        // 上限 10 行：再多就让它自己内部滚，否则弹窗被撑满、按钮区被挤掉
        et.setMaxLines(Math.max(minLines, 10));
        et.setVerticalScrollBarEnabled(true);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setBackground(round(FIELD_BG, AmberTheme.RADIUS_CHIP));
        et.setPadding(px(14), px(13), px(14), px(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(9);
        body.addView(et, lp);
        return et;
    }

    /** 加一段小字说明 */
    public void addHint(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(AmberTheme.FS_SMALL);
        tv.setTextColor(TEXT_DIM);
        tv.setLineSpacing(px(4), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(10);
        body.addView(tv, lp);
    }

    /** 加一个自定义视图 */
    public void addView(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(10);
        body.addView(v, lp);
    }

    public interface OnClick {
        void onClick(NetDialog d);
    }

    public NetDialog setPositive(String label, OnClick cb) {
        positiveBtn = button(label, AmberTheme.BTN_PRIMARY);
        positiveBtn.setOnClickListener(v -> {
            if (cb != null) cb.onClick(this);
            dialog.dismiss();
        });
        rowButtons.addView(positiveBtn);
        return this;
    }

    /** 不自动关闭的确定按钮（用于校验失败时留在弹窗里） */
    public NetDialog setPositiveKeepOpen(String label, OnClick cb) {
        positiveBtn = button(label, AmberTheme.BTN_PRIMARY);
        positiveBtn.setOnClickListener(v -> {
            if (cb != null) cb.onClick(this);
        });
        rowButtons.addView(positiveBtn);
        return this;
    }

    public NetDialog setNegative(String label, OnClick cb) {
        negativeBtn = button(label, AmberTheme.BTN_NEUTRAL);
        negativeBtn.setOnClickListener(v -> {
            if (cb != null) cb.onClick(this);
            dialog.dismiss();
        });
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) negativeBtn.getLayoutParams();
        lp.rightMargin = px(10);
        negativeBtn.setLayoutParams(lp);
        rowButtons.addView(negativeBtn, 0);
        return this;
    }

    public NetDialog setDanger(String label, OnClick cb) {
        Button b = button(label, AmberTheme.BTN_DANGER);
        b.setOnClickListener(v -> {
            if (cb != null) cb.onClick(this);
            dialog.dismiss();
        });
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
        lp.rightMargin = px(10);
        b.setLayoutParams(lp);
        rowButtons.addView(b, 0);
        return this;
    }

    /** 加一个列表项（用于选择） */
    public TextView addItem(String text, OnClick cb) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(AmberTheme.FS_ACTION);
        t.setTextColor(TEXT);
        t.setPadding(px(16), px(15), px(16), px(15));
        t.setBackground(round(FIELD_BG, AmberTheme.RADIUS_CHIP));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(7);
        if (cb != null) {
            t.setOnClickListener(v -> {
                cb.onClick(this);
                dialog.dismiss();
            });
        }
        body.addView(t, lp);
        return t;
    }

    /**
     * 同 {@link #addItem}，但**点了不关弹窗**。
     *
     * <p>用于"就地改表单"的辅助动作（比如"从默认模板填充"）——
     * 关掉弹窗的话用户还得重新打开一遍才能保存。
     */
    public TextView addItemKeepOpen(String text, OnClick cb) {
        TextView t = addItem(text, null);
        if (cb != null) t.setOnClickListener(v -> cb.onClick(this));
        return t;
    }

    /**
     * 带自绘图标的列表项：`[图标] 标题 / 副标题 ………… [右侧图标]`
     *
     * 为什么另起一个方法而不改 {@link #addItem}：字典管理页等处还在用它，
     * 那些条目本来就短，加图标和副标题反而更挤。
     *
     * 这一版要解决的是"看不出能点"和"看不出当前选的哪个"：
     *   · 右侧一律有图标 —— 未选中是 `›`，选中是琥珀色的 `✓`；
     *   · 按下走 UiKit.rippleStroked，有真实按压反馈；
     *   · 选中项整行换成琥珀底 + 琥珀描边 + 琥珀标题。
     *
     * @return 句柄，可就地更新标题/副标题/选中态，不必重建整个弹窗
     */
    public IconRow addIconItem(DictIcons.Kind kind, String title, String subtitle,
                               boolean selected, OnClick cb) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(px(14), px(13), px(14), px(13));

        ImageView ic = new ImageView(ctx);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(px(22), px(22));
        icLp.rightMargin = px(13);
        row.addView(ic, icLp);

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(ctx);
        t.setTextSize(AmberTheme.FS_ACTION);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(t);
        TextView sub = new TextView(ctx);
        sub.setTextSize(AmberTheme.FS_SMALL);
        sub.setLineSpacing(px(3), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = px(3);
        col.addView(sub, subLp);
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView tr = new ImageView(ctx);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(px(18), px(18));
        trLp.leftMargin = px(10);
        trLp.topMargin = px(2);
        row.addView(tr, trLp);

        IconRow h = new IconRow(row, ic, tr, t, sub, kind, dp);
        h.set(title, subtitle, selected);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(7);
        if (cb != null) {
            row.setOnClickListener(v -> {
                cb.onClick(this);
                dialog.dismiss();
            });
        }
        body.addView(row, lp);
        return h;
    }

    /** {@link #addIconItem} 的返回句柄：就地刷新，不重建弹窗 */
    public static final class IconRow {
        public final View view;
        private final ImageView icon, trailing;
        private final TextView title, subtitle;
        private final DictIcons.Kind kind;
        private final float density;

        IconRow(View v, ImageView ic, ImageView tr, TextView t, TextView sub,
                DictIcons.Kind kind, float density) {
            this.view = v;
            this.icon = ic;
            this.trailing = tr;
            this.title = t;
            this.subtitle = sub;
            this.kind = kind;
            this.density = density;
        }

        /** 整体刷新：文案 + 选中态（底色/描边/图标配色一次到位） */
        public void set(String titleText, String subtitleText, boolean selected) {
            title.setText(titleText);
            subtitle.setText(subtitleText);
            int mainColor = selected ? ACCENT : TEXT;
            int dimColor = selected ? AmberTheme.ACCENT_MID : TEXT_DIM;
            title.setTextColor(mainColor);
            subtitle.setTextColor(dimColor);
            title.setTypeface(Typeface.create("sans-serif-medium",
                    selected ? Typeface.BOLD : Typeface.NORMAL));
            view.setBackground(UiKit.rippleStroked(
                    selected ? AmberTheme.ACCENT_BG : FIELD_BG,
                    selected ? AmberTheme.ACCENT_EDGE : AmberTheme.EDGE,
                    AmberTheme.RADIUS_CHIP * density, Math.max(1f, density)));
            icon.setImageDrawable(DictIcons.sized(kind, selected ? ACCENT : TEXT_DIM,
                    density, 22f));
            trailing.setImageDrawable(DictIcons.sized(
                    selected ? DictIcons.Kind.CHECK : DictIcons.Kind.ARROW,
                    selected ? ACCENT : TEXT_DIM, density, 18f));
        }
    }

    /**
     * 建按钮 —— 只选**语义**，外观由 {@link AmberTheme#action} 一处定义。
     *
     * <p>改前这里自己拼底色/字色/圆角：危险操作是**实心红**，而页面上的危险按钮
     * 是「暗底 + 红字 + 极淡红描边」。同一个「清空记录」在两处长得不一样。
     */
    /**
     * 建按钮 —— 只选**语义**，外观由 {@link AmberTheme#action} 一处定义。
     *
     * <h4>2026-12-05：按钮必须能收缩（英文界面专项）</h4>
     *
     * 旧实现是 {@code WRAP_CONTENT} —— 按钮只按文字撑开、**永不收缩**。
     * 中文 3~6 字时刚好；英文动辄 2~3 倍宽，两个按钮加起来就超过弹窗宽度
     * （{@code 0.92 × 屏宽 - 44dp}），最右侧的 positive 被硬裁在弹窗外。
     *
     * <p>Agent C 静态测量实测会炸的：
     * <pre>
     *   "Clear this network's tried record" + "Got it"  → 334dp（360dp 屏只有 287）
     *   "Clear and restart" + "Keep and continue"        → 307dp
     *   "Cancel" + "Open dictionary management"          → 298dp
     * </pre>
     * 全是「两个 WRAP_CONTENT 谁也不让」造成的。
     *
     * <p>现在改成 {@code weight=1}：多个按钮等分可用宽度，
     * 每个都 {@code setSingleLine + ellipsize(END)} —— 文本过长时出现「…」，
     * 而不是整个按钮消失。{@code minWidth=0} 防止系统给按钮加最小宽度。
     *
     * <p>只有一个按钮时它占满整行（比原来「贴右对齐的小按钮」更好按，
     * 也是 Android 设计规范推荐的做法）。
     *
     * <p><b>为什么不用 setAutoSizeText</b>：它要求固定高度，且 API 26+ 的
     * 行为在不同 ROM 上不一致；而「等分 + 省略号」在任何设备上都是确定的。
     */
    private Button button(String label, int kind) {
        Button b = AmberTheme.action(ctx, dp, label, kind);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(px(4));
        lp.setMarginEnd(px(4));
        b.setLayoutParams(lp);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        // 文字过长时不要把按钮撑高：保持单行，靠省略号
        b.setMaxLines(1);
        return b;
    }

    /**
     * 圆角背景 —— 统一走 UiKit：可点元素自带水波纹，禁用态压暗。
     * 之前这里返回静态 GradientDrawable，按下没有任何反馈。
     */
    private Drawable round(int color, float radiusDp) {
        return UiKit.ripple(color, radiusDp * dp);
    }

    private int px(float v) { return Math.round(v * dp); }

    public Dialog raw() { return dialog; }

    public void show() { dialog.show(); }

    public void dismiss() { dialog.dismiss(); }
}
