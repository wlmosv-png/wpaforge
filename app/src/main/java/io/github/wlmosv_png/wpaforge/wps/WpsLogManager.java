package io.github.wlmosv_png.wpaforge.wps;

import java.util.ArrayList;
import java.util.List;

/**
 * WPS 结构化日志（纯逻辑，线程安全）。
 *
 * <h3>职责</h3>
 * 统一「事件 → 带时间戳、带级别的一行」的格式，持有有界缓冲，
 * 提供按级别筛选、计数、快照与导出。
 *
 * <h3>1.9.106：从「一坨字符串」升级为「带级别的条目」</h3>
 * 旧实现只有 {@code StringBuilder} + 手写裁剪，界面靠 <b>对行内容做子串匹配</b>
 * 猜哪一行重要（{@code line.contains("[结论]")}）—— 那是把语义放在文案里，
 * 改一句话筛选就失效。现在每条日志都有 {@link Level} 与 {@code tag}：
 * <ul>
 *   <li>界面按级别上色（不用再猜）；</li>
 *   <li>筛选按级别（全部 / 关键 / 仅问题），不再按字符串；</li>
 *   <li>级别计数可用于「有问题 N 条」的角标。</li>
 * </ul>
 *
 * <h3>兼容</h3>
 * 老的 {@link #log(String)} 仍然可用：会从 {@code [tag] } 前缀里取出 tag，
 * 并按内容给出保守的级别推断（见 {@link #inferLevel}）。
 * 已有的 200+ 处调用点不需要改，但新代码应当显式给级别。
 *
 * <h3>约定</h3>
 * <ul>
 *   <li>每行前缀 {@code HH:mm:ss}；</li>
 *   <li>缓冲有界（超出裁掉最旧的），<b>不静默丢当前事件</b>，并统计丢弃行数；</li>
 *   <li>不记录任何凭据（导出前会做一次明显口令形态的遮蔽）。</li>
 * </ul>
 */
public final class WpsLogManager {

    /** 缓冲上限（字符）。 */
    public static final int MAX_CHARS = 16000;
    /** 裁剪后保留（字符）。 */
    public static final int KEEP_CHARS = 12000;

    /** 日志级别，序号越大越重要（筛选即 {@code level >= min}）。 */
    public enum Level {
        /** 过程细节：每轮读完就要忘的东西。 */
        DEBUG(0),
        /** 常规过程。 */
        INFO(1),
        /** 有进展 / 成功 / 已恢复。 */
        OK(2),
        /** 需要注意：跳过、降级、不可用。 */
        WARN(3),
        /** 失败 / 异常。 */
        ERR(4);

        public final int rank;

        Level(int rank) {
            this.rank = rank;
        }

        public boolean atLeast(Level other) {
            return other == null || this.rank >= other.rank;
        }
    }

    /** 一条日志。 */
    public static final class Entry {
        public final long atMs;
        public final Level level;
        /** 分类标签（可为空）。 */
        public final String tag;
        /** 不含时间戳的正文（含 {@code [tag] } 前缀，保持旧渲染一致）。 */
        public final String text;

        Entry(long atMs, Level level, String tag, String text) {
            this.atMs = atMs;
            this.level = level == null ? Level.INFO : level;
            this.tag = tag == null ? "" : tag;
            this.text = text == null ? "" : text;
        }

        /** 完整一行：{@code HH:mm:ss  [tag] 正文}。 */
        public String line() {
            return stamp(atMs) + "  " + text;
        }
    }

    private final ArrayList<Entry> entries = new ArrayList<>();
    private long seq;              // 事件序号（测试与去重用）
    private int dropped;           // 因裁剪丢弃的行数（统计，不静默）
    private int chars;             // 当前正文总字符（近似，用于有界裁剪）

    public WpsLogManager() {
    }

    // ---------------------------------------------------------------- 写入

    /** 追加一行（级别由内容推断，tag 从 {@code [tag]} 前缀取）。 */
    public void log(String line) {
        log(line, System.currentTimeMillis());
    }

    /** 追加一行（显式时间，便于测试）。 */
    public void log(String line, long atMs) {
        String text = line == null ? "" : line;
        append(new Entry(atMs, inferLevel(text), inferTag(text), text));
    }

    /** 追加一条结构化事件：{@code [tag] msg}，显式级别。 */
    public void log(Level level, String tag, String msg) {
        log(level, tag, msg, System.currentTimeMillis());
    }

    /** 追加一条结构化事件（显式时间，便于测试）。 */
    public void log(Level level, String tag, String msg, long atMs) {
        String t = tag == null ? "" : tag;
        String body = (t.isEmpty() ? "" : "[" + t + "] ") + (msg == null ? "" : msg);
        append(new Entry(atMs, level, t, body));
    }

    /** 结构化事件：{@code [tag] msg}（级别按内容推断）。 */
    public void event(String tag, String msg) {
        log(null, tag, msg);
    }

    private void append(Entry e) {
        synchronized (entries) {
            seq++;
            entries.add(e);
            chars += e.text.length() + 11;      // 8 位时间戳 + 2 空格 + 换行
            if (chars > MAX_CHARS) {
                int target = KEEP_CHARS;
                int idx = 0;
                while (idx < entries.size() && chars > target) {
                    chars -= entries.get(idx).text.length() + 11;
                    idx++;
                    dropped++;
                }
                if (idx > 0) entries.subList(0, idx).clear();
            }
        }
    }

    // ---------------------------------------------------------------- 读取

    /** 当前全文快照（全部级别）。 */
    public String snapshot() {
        synchronized (entries) {
            StringBuilder sb = new StringBuilder(chars + 64);
            for (Entry e : entries) sb.append(e.line()).append('\n');
            return sb.toString();
        }
    }

    /** 按最低级别筛选后的文本（界面直接用）。 */
    public String render(Level min) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : entries(min)) sb.append(e.line()).append('\n');
        return sb.toString();
    }

    /** 按最低级别筛选后的条目副本。 */
    public List<Entry> entries(Level min) {
        ArrayList<Entry> out = new ArrayList<>();
        synchronized (entries) {
            for (Entry e : entries) if (e.level.atLeast(min)) out.add(e);
        }
        return out;
    }

    /** 全部条目副本。 */
    public List<Entry> all() {
        return entries(Level.DEBUG);
    }

    /** 达到某级别的条数（用于角标）。 */
    public int count(Level min) {
        int n = 0;
        synchronized (entries) {
            for (Entry e : entries) if (e.level.atLeast(min)) n++;
        }
        return n;
    }

    /** 某级别的条数（精确）。 */
    public int countOf(Level exact) {
        int n = 0;
        synchronized (entries) {
            for (Entry e : entries) if (e.level == exact) n++;
        }
        return n;
    }

    /** 是否为空。 */
    public boolean isEmpty() {
        synchronized (entries) {
            return entries.isEmpty();
        }
    }

    /** 事件序号（每写一行 +1）。 */
    public long seq() {
        synchronized (entries) {
            return seq;
        }
    }

    /** 因上限被裁掉的行数。 */
    public int droppedLines() {
        synchronized (entries) {
            return dropped;
        }
    }

    /** 清空（清空后写一行「已清空」由调用方决定）。 */
    public void clear() {
        synchronized (entries) {
            entries.clear();
            chars = 0;
        }
    }

    /** 按行导出（保持插入顺序）。 */
    public List<String> lines() {
        List<String> out = new ArrayList<>();
        for (String l : snapshot().split("\n")) {
            if (!l.isEmpty()) out.add(l);
        }
        return out;
    }

    /**
     * 导出文本；对明显口令形态做遮蔽（防御性，保留长度与首尾）。
     *
     * <p>只处理形如 {@code PIN=12345678} / {@code password=xxxx} 的值 —— 我们本来
     * 也不会把 Wi-Fi 明文口令写进日志，这里是双保险。
     */
    public String exportRedacted() {
        StringBuilder sb = new StringBuilder();
        for (String l : snapshot().split("\n")) {
            sb.append(redactLine(l)).append('\n');
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 推断

    /**
     * 从旧式一行内容推断级别（保守：只在有明确信号时升级）。
     *
     * <p>这是给 200+ 处老调用点的兼容垫片，不追求精确；
     * 需要精确的地方请直接调 {@link #log(Level, String, String)}。
     */
    static Level inferLevel(String line) {
        if (line == null || line.isEmpty()) return Level.INFO;
        String s = line;
        if (s.contains("[err]") || s.contains("[error]") || s.contains("异常")
                || s.contains("Exception") || s.contains("失败")) {
            return Level.ERR;
        }
        if (s.contains("[!]") || s.contains("不可用") || s.contains("无法")
                || s.contains("跳过") || s.contains("受限") || s.contains("降级")) {
            return Level.WARN;
        }
        if (s.contains("命中") || s.contains("成功") || s.contains("已恢复")
                || s.contains("就绪") || s.contains("通过")) {
            return Level.OK;
        }
        return Level.INFO;
    }

    /** 从 {@code [tag] } 前缀取标签（取不到返回空串）。 */
    static String inferTag(String line) {
        if (line == null || line.isEmpty() || line.charAt(0) != '[') return "";
        int close = line.indexOf(']');
        if (close <= 1 || close > 12) return "";
        return line.substring(1, close);
    }

    private static String redactLine(String l) {
        if (l == null) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < l.length()) {
            int eq = l.indexOf('=', i);
            if (eq < 0) {
                sb.append(l, i, l.length());
                break;
            }
            int sp = eq;
            while (sp > i && isKeyChar(l.charAt(sp - 1))) sp--;
            String key = l.substring(sp, eq);
            sb.append(l, i, sp).append(key).append('=');
            int end = eq + 1;
            while (end < l.length() && l.charAt(end) != ' ' && l.charAt(end) != '\n') end++;
            String val = l.substring(eq + 1, end);
            String kl = key.toLowerCase(java.util.Locale.US);
            boolean secret = kl.contains("pass") || kl.contains("pin") || kl.contains("psk")
                    || kl.contains("secret");
            sb.append(secret ? mask(val) : val);
            i = end;
        }
        return sb.toString();
    }

    private static boolean isKeyChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-';
    }

    private static String mask(String v) {
        if (v == null || v.length() <= 2) return "***";
        return v.substring(0, 1) + "***" + v.substring(v.length() - 1);
    }

    /** 毫秒 → HH:mm:ss（不依赖 Android，便于单测）。 */
    static String stamp(long ms) {
        long sec = ms / 1000;
        long h = (sec / 3600) % 24, m = (sec / 60) % 60, s = sec % 60;
        return two(h) + ":" + two(m) + ":" + two(s);
    }

    private static String two(long v) {
        return (v < 10 ? "0" : "") + v;
    }
}
