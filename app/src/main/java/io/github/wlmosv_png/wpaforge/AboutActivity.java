package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.ui.AmberTheme;
import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.wlmosv_png.wpaforge.ui.AuthorCard;

/**
 * 关于页。与「设置」分开 —— 这里只讲人和项目，不放功能开关。
 */
public class AboutActivity extends Activity {

    private static final int BG       = AmberTheme.BG;
    private static final int SURFACE  = AmberTheme.CARD;
    private static final int ACCENT   = AmberTheme.ACCENT;
    private static final int TEXT     = AmberTheme.TEXT;
    private static final int TEXT_DIM = AmberTheme.TEXT_DIM;
    private static final int OK_GREEN = AmberTheme.OK;

    private static final String GH     = "https://github.com/wlmosv-png";
    private static final String TG     = "https://t.me/wlmosv_bunny";

    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        L.init(this);
        dp = getResources().getDisplayMetrics().density;
        buildUi();
    }

    private int px(float v) { return Math.round(v * dp); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(io.github.wlmosv_png.wpaforge.ui.GlassKit.ambient(this));

        // 标题栏
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(20), px(44), px(20), px(10));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(AmberTheme.FS_HERO);
        back.setTextColor(ACCENT);
        back.setPadding(0, 0, px(14), 0);
        back.setOnClickListener(v -> finish());
        head.addView(back);

        TextView title = new TextView(this);
        title.setText(L.s("关于", "About"));
        title.setTextSize(AmberTheme.FS_DISPLAY);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.addView(title);
        root.addView(head);

        ScrollView sv = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(px(16), px(6), px(16), px(32));

        // ---- 作者卡片（带头像）----
        AuthorCard card = new AuthorCard(this);
        card.set("wlmosv", L.s("Android · Xposed · 逆向", "Android · Xposed · Reverse engineering"), "W");
        try {
            android.graphics.Bitmap bmp = BitmapFactory.decodeResource(
                    getResources(), R.drawable.author_avatar);
            if (bmp != null) card.setAvatar(bmp);
        } catch (Exception ignored) {}
        content.addView(card);

        // ---- 链接 ----
        LinearLayout links = new LinearLayout(this);
        links.setOrientation(LinearLayout.HORIZONTAL);
        links.setPadding(0, px(12), 0, px(6));
        links.addView(linkChip("GitHub", v -> open(GH)));
        links.addView(linkChip("Telegram", v -> open(TG)));
        content.addView(links);

        // ---- 一句话 ----
        content.addView(section(L.s("关于我", "About me")));
        content.addView(block(L.s("写 Android 工具，做 Xposed 模块，折腾逆向。", "I build Android tools, write Xposed modules, and dig into reverse engineering.")
                + L.s("只写能复现的东西 —— 每个结论都配得上一条命令、一段日志，", "I only write down things I can reproduce — every claim comes with a command, a log,")
                + L.s("或者一个能跑的用例。\n\n", "or a runnable case.\n\n")
                + "TG：@wlmosv_bunny"));

        // ---- 项目 ----
        content.addView(section(L.s("项目", "Projects")));

        content.addView(projectCard(
                "WPAForge",
                L.s("这个应用本身", "This app itself"),
                L.s("WPA 密码破解工具。扫描周边网络、按目标派生候选、", "A WPA passphrase cracker. Scans nearby networks, derives candidates from the target,")
                + L.s("逐条尝试连接。所有算法自研，加密部分过了 RFC 3174 / 2202 / 6070 三套标准向量。", "and tries them one by one. All algorithms are self-implemented; the crypto passes RFC 3174 / 2202 / 6070 vectors."),
                new String[]{L.s("当前项目", "Current project"), "Apache-2.0"},
                null));

        content.addView(projectCard(
                "TGAutoSign",
                L.s("Telegram 自动签到 Xposed 模块", "Xposed module for automated Telegram check-ins"),
                L.s("多账号槽位、群签到判定、定时计划、多主题界面、按钮学习、中英双语。", "Multi-account slots, group check-in classification, scheduled plans, multi-theme UI, button learning, bilingual.")
                + L.s("已适配官方 Telegram 与 NagramX。管理入口：任意聊天发 /jmb。", "Works with official Telegram and NagramX. Entry point: send /jmb in any chat."),
                new String[]{"Xposed", L.s("多账号", "Multi-account"), L.s("多主题", "Multi-theme")},
                v -> showTgAutoSign()));

        content.addView(projectCard(
                "apk-index",
                L.s("APK 静态索引与逆向检索工具", "Static APK indexing and RE search tool"),
                L.s("解 AXML、逐 dex 建索引、按字符串 / 签名 / 结构反查 hook 点，", "Parses AXML, indexes every dex, finds hook points by string / signature / structure,")
                + L.s("支持跨版本混淆名漂移对比。可作为 MCP 服务接入。", "and diffs obfuscated names across versions. Usable as an MCP service."),
                new String[]{L.s("逆向", "Reverse engineering"), "MCP", "APK"},
                v -> open(GH)));

        // ---- 感谢 ----
        content.addView(section(L.s("致谢", "Credits")));
        content.addView(block(L.s(
                "内置字典的出处与许可（每条都可查）：\n"
                        + "· SecLists（MIT，Copyright (c) 2018 Daniel Miessler）：\n"
                        + "  06 WPA 专用 TOP 4800、10 WPA 起步 TOP 62\n"
                        + "· 本项目自制（仅区间规则，不含第三方数据）：\n"
                        + "  90/91/92/93/94 五份规则\n"
                        + "· 其余数份搬运自第三方工具的内置表或来源页未记录，\n"
                        + "  **原始出处与许可未声明** —— 仅供本机使用；\n"
                        + "  如需再分发请自行核实来源与许可。\n\n",
                "Where the built-in lists come from:\n"
                        + "· SecLists (MIT, (c) 2018 Daniel Miessler):\n"
                        + "  06 WPA top 4800, 10 WPA starter top 62\n"
                        + "· Made by this project (interval rules, no third-party data):\n"
                        + "  90/91/92/93/94\n"
                        + "· The rest were carried over from third-party tools or have no\n"
                        + "  recorded source; **their original licence is unstated**.\n"
                        + "  For local use only — verify before redistributing.\n\n")
                + L.s("感谢所有把工具和知识公开出来的人。",
                        "Thanks to everyone who publishes their tools and knowledge.")));

        // ---- 版本 ----
        content.addView(section(L.s("版本", "Version")));
        TextView ver = new TextView(this);
        ver.setText(Ver.labeled(this));
        ver.setTextSize(AmberTheme.FS_BODY);
        ver.setTextColor(TEXT_DIM);
        content.addView(ver);

        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private TextView section(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(AmberTheme.FS_SMALL);
        t.setTextColor(TEXT_DIM);
        t.setLetterSpacing(0.12f);
        t.setPadding(px(4), px(20), 0, px(10));
        return t;
    }

    private TextView block(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(AmberTheme.FS_BODY);
        t.setTextColor(TEXT_DIM);
        t.setLineSpacing(px(5), 1f);
        t.setBackground(roundBgStroked(SURFACE, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        t.setPadding(px(18), px(16), px(18), px(16));
        return t;
    }

    private Button linkChip(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(AmberTheme.FS_BODY);
        b.setTextColor(ACCENT);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(roundBgStroked(AmberTheme.CARD_2, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setPadding(px(16), px(10), px(16), px(10));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(9);
        b.setLayoutParams(lp);
        return b;
    }

    private View projectCard(String title, String tagline, String desc,
                             String[] tags, View.OnClickListener onClick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundBgStroked(SURFACE, AmberTheme.EDGE, AmberTheme.RADIUS_CARD, 0.8f));
        box.setPadding(px(18), px(16), px(18), px(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(10);
        box.setLayoutParams(lp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(AmberTheme.FS_STATE);
        t.setTextColor(TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        box.addView(t);

        TextView tag = new TextView(this);
        tag.setText(tagline);
        tag.setTextSize(AmberTheme.FS_SMALL);
        tag.setTextColor(ACCENT);
        tag.setPadding(0, px(4), 0, 0);
        box.addView(tag);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(AmberTheme.FS_BODY);
        d.setTextColor(TEXT_DIM);
        d.setLineSpacing(px(4), 1f);
        d.setPadding(0, px(8), 0, 0);
        box.addView(d);

        if (tags != null && tags.length > 0) {
            LinearLayout tagRow = new LinearLayout(this);
            tagRow.setOrientation(LinearLayout.HORIZONTAL);
            tagRow.setPadding(0, px(10), 0, 0);
            for (String s2 : tags) {
                TextView chip = new TextView(this);
                chip.setText(s2);
                chip.setTextSize(AmberTheme.FS_MICRO);
                chip.setTextColor(TEXT_DIM);
                chip.setBackground(roundBg(AmberTheme.CARD_3, AmberTheme.RADIUS_CHIP));
                chip.setPadding(px(9), px(3), px(9), px(3));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = px(6);
                tagRow.addView(chip, clp);
            }
            box.addView(tagRow);
        }

        if (onClick != null) box.setOnClickListener(onClick);
        return box;
    }

    private android.graphics.drawable.Drawable roundBg(int color, float radiusDp) {
        // 1.9.97：深色表面走磨砂玻璃，亮色保持实心
        if (!isLight(color)) {
            return io.github.wlmosv_png.wpaforge.ui.GlassKit.glassFill(px(radiusDp));
        }
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        g.setColor(color);
        g.setCornerRadius(px(radiusDp));
        return g;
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

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void showTgAutoSign() {
        io.github.wlmosv_png.wpaforge.ui.NetDialog d =
                new io.github.wlmosv_png.wpaforge.ui.NetDialog(this, "TGAutoSign",
                        L.s("Telegram 自动签到的 Xposed 模块。\n\n",
                                "An Xposed module for automated Telegram check-ins.\n\n")
                        + L.s("· 管理入口：任意聊天发 /jmb\n",
                                "· Entry point: send /jmb in any chat\n")
                        + L.s("· 多账号槽位，每个账号独立配置\n",
                                "· Multi-account slots, each configured independently\n")
                        + L.s("· 群签到判定：6 类互斥归类\n",
                                "· Group check-in verdict: six mutually exclusive classes\n")
                        + L.s("· 定时计划：可设每天几点跑，跨天窗口也对\n",
                                "· Schedules: pick a daily time; cross-midnight windows handled\n")
                        + L.s("· 面板新鲜度检测：按钮过期会自动取最新的重发\n",
                                "· Panel freshness: a stale button is refetched and re-sent\n")
                        + L.s("· 多主题（Prism）、按钮学习、中英双语\n\n",
                                "· Multi-theme (Prism), button learning, bilingual\n\n")
                        + L.s("适配官方 Telegram、NagramX、NekoX 等宿主。",
                                "Works on official Telegram, NagramX, NekoX and similar hosts."));
        d.addHint(L.s("需要 LSPosed 环境。", "Requires an LSPosed environment."));
        d.setNegative(L.s("关闭", "Close"), null);
        d.setPositive(L.s("去 GitHub", "Open GitHub"), dd -> open(GH));
        d.show();
    }
}
