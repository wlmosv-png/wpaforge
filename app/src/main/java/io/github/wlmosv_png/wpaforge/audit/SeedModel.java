package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.util.ArrayList;
import java.util.List;

/**
 * 目标的已知线索（社会工程学画像）。
 *
 * 设计依据（2026-10-26 重做）：扒了 CUPP(6.6k★)、elpscrk(964★)、rhodiola、
 * pcfg_cracker 之后的结论 —— 主流工具做的是**画像**，不是字符串变形。
 * 它们只问"关于这个人你知道什么"，每个维度只出极少数**人真会写**的形态，
 * 再靠"维度之间互相组合"来扩展。
 *
 * 所以本类只负责"存事实"，不负责"变形"。变形由 {@link SeedDeriver} 按
 * 明确的档位与闸门来做。
 *
 * 三条硬约束：
 *  1. 全部字段可留空。为空时派生结果与"只有 SSID"的旧版本一致。
 *  2. 不用 org.json（android.jar 里是 stub），保持桌面单测可跑 —— 见 encode()/decode()。
 *  3. 只存本机；任何展示与日志都走 masked()，原值不外流。
 */
public final class SeedModel {

    /** 手机号，最多 4 个（户主 / 家人 / 宽带装机号） */
    public final List<String> phones = new ArrayList<>();
    /** 姓名 / 昵称 / 家人名 的拼音，最多 4 个（zhangwei、xiaobao…） */
    public final List<String> names = new ArrayList<>();
    /** 生日，原样存：19900101 / 900101 / 0101 / 1990-01-01 都接受 */
    public String birthday = "";
    /** 门牌 / 楼层 / 房间号 */
    public String houseNo = "";
    /** 固话或宽带账号 */
    public String landline = "";
    /**
     * 该目标**以前用过的口令**。
     *
     * 只允许填同一个目标的旧口令（人改密码基本是在旧密码上微调，
     * 这是画像里价值最高的一条）。**不做跨目标复用** ——
     * 拿 A 网的密码去试 B 网不在"自有/授权网络"这条线内。
     */
    public String oldPassword = "";
    /** 自由词，最多 8 条（常用数字、爱好、常去的店名…） */
    public final List<String> customs = new ArrayList<>();
    /**
     * 是否也生成"跟 SSID 相关"的候选。
     *
     * 默认关：本机 107 次真实命中里没有一次来自 SSID 派生，
     * 而它现在是候选量最大的一块，把前排位置挤掉了。
     * 想试的人可以打开，打开后它排在所有画像候选之后。
     *
     * <p><b>证据等级：RECORDED</b>（见 {@link DesignEvidence}）——
     * 只有 HANDOFF 的汇总记录，仓库内无逐条原始数据，**不可复核**。
     * 这个默认值仍保持「关」，因为它是保守方向（少生成候选），
     * 改动风险大于收益；但请勿把它当成已证实的结论继续引用。
     */
    public boolean useSsid = false;

    public static final int MAX_PHONES = 4;
    public static final int MAX_NAMES = 4;
    public static final int MAX_CUSTOMS = 8;

    /** 单字段最长接受长度，防手滑粘进一整段文本 */
    private static final int MAX_FIELD = 32;

    public SeedModel() {}

    // ---------------------------------------------------------------- 语义

    /** 一条线索都没填 */
    public boolean isEmpty() {
        return phones.isEmpty()
                && names.isEmpty()
                && t(birthday).isEmpty()
                && t(houseNo).isEmpty()
                && t(landline).isEmpty()
                && t(oldPassword).isEmpty()
                && customs.isEmpty();
    }

    /** 非空字段数，用于界面与日志说"已启用 N 项" */
    public int count() {
        int n = 0;
        if (!phones.isEmpty()) n++;
        if (!names.isEmpty()) n++;
        if (!t(birthday).isEmpty()) n++;
        if (!t(houseNo).isEmpty()) n++;
        if (!t(landline).isEmpty()) n++;
        if (!t(oldPassword).isEmpty()) n++;
        if (!customs.isEmpty()) n++;
        return n;
    }

    /** 原值清单：排序器用它判断"这条候选精确等于某条线索" */
    public List<String> rawValues() {
        List<String> out = new ArrayList<>();
        out.addAll(phones);
        out.addAll(names);
        addIf(out, birthday);
        addIf(out, houseNo);
        addIf(out, landline);
        addIf(out, oldPassword);
        out.addAll(customs);
        return out;
    }

    /**
     * 指纹：内容变了指纹就变。
     * 只有一个用途 —— 落盘字典的文件名带指纹，避免换了画像还在跑旧候选。
     */
    public String fingerprint() {
        StringBuilder sb = new StringBuilder();
        for (String p : phones) sb.append('p').append(p);
        for (String x : names) sb.append('n').append(x.toLowerCase(java.util.Locale.ROOT));
        sb.append('b').append(t(birthday));
        sb.append('h').append(t(houseNo));
        sb.append('l').append(t(landline));
        sb.append('o').append(t(oldPassword));
        for (String c : customs) sb.append('c').append(c);
        sb.append('s').append(useSsid ? 1 : 0);
        if (sb.length() == 0) return "none";
        long h = 0xcbf29ce484222325L;
        for (byte b : sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            h ^= (b & 0xff);
            h *= 0x100000001b3L;
        }
        return String.format(java.util.Locale.ROOT, "%08x", h & 0xffffffffL);
    }

    // ---------------------------------------------------------------- 掩码

    /** 掩码摘要。手机号留前三后四，其它只报"填了没"。原值不出本机存储。 */
    public String masked() {
        List<String> parts = new ArrayList<>();
        for (String p : phones) parts.add(mask(p));
        if (!names.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(mask(t(names.get(i))));
            }
            parts.add(L.s("拼音 ", "names ") + sb);
        }
        if (!t(birthday).isEmpty()) parts.add(L.s("生日", "birthday"));
        if (!t(houseNo).isEmpty()) parts.add(L.s("门牌 ", "house ") + mask(t(houseNo)));
        if (!t(landline).isEmpty()) parts.add(L.s("宽带/固话", "landline"));
        if (!t(oldPassword).isEmpty()) parts.add(L.s("旧口令(已记)", "old pw (kept)"));
        if (!customs.isEmpty()) parts.add(L.s("自由词 ", "custom ") + customs.size() + L.s(" 条", ""));
        if (useSsid) parts.add(L.s("含 SSID 派生", "with SSID"));
        return String.join(" / ", parts);
    }

    private static String mask(String v) {
        String s = t(v);
        if (s.isEmpty()) return "";
        if (s.length() <= 4) return s.charAt(0) + "***";
        return s.substring(0, Math.min(3, s.length() - 4)) + "****"
                + s.substring(s.length() - 4);
    }

    // ---------------------------------------------------------------- 序列化

    /**
     * 最小转义格式：`phones=a,b§names=x,y§birthday=..§house=..§landline=..§old=..§custom=..§ssid=1`
     * 分隔符与转义符都做百分号转义，字段值里出现任何字符都不会破坏结构。
     * 老版本（1.9.26 测试版）写的 `pinyin=` 会被当作 names 读进来。
     */
    public String encode() {
        StringBuilder sb = new StringBuilder();
        if (!phones.isEmpty()) sb.append("phones=").append(joinEsc(phones));
        if (!names.isEmpty()) {
            if (sb.length() > 0) sb.append('§');
            sb.append("names=").append(joinEsc(names));
        }
        append(sb, "birthday", t(birthday));
        append(sb, "house", t(houseNo));
        append(sb, "landline", t(landline));
        append(sb, "old", t(oldPassword));
        if (!customs.isEmpty()) {
            if (sb.length() > 0) sb.append('§');
            sb.append("custom=").append(joinEsc(customs));
        }
        if (useSsid) {
            if (sb.length() > 0) sb.append('§');
            sb.append("ssid=1");
        }
        return sb.toString();
    }

    /** 解回来。任何损坏都当空模型 —— 画像丢了大不了回退到旧行为，不能崩。 */
    public static SeedModel decode(String s) {
        SeedModel m = new SeedModel();
        if (s == null || s.isEmpty()) return m;
        for (String kv : s.split("§")) {
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            String k = kv.substring(0, eq);
            String v = kv.substring(eq + 1);
            if ("phones".equals(k)) {
                for (String x : splitEsc(v)) addPhone(m, x);
            } else if ("names".equals(k) || "pinyin".equals(k)) {
                for (String x : splitEsc(v)) addName(m, x);
            } else if ("birthday".equals(k)) {
                m.birthday = clip(unesc(v));
            } else if ("house".equals(k)) {
                m.houseNo = clip(unesc(v));
            } else if ("landline".equals(k)) {
                m.landline = clip(unesc(v));
            } else if ("old".equals(k)) {
                m.oldPassword = clip(unesc(v));
            } else if ("custom".equals(k)) {
                for (String x : splitEsc(v)) addCustom(m, x);
            } else if ("ssid".equals(k)) {
                m.useSsid = "1".equals(v);
            }
        }
        return m;
    }

    // ---------------------------------------------------------------- 写入校验

    /** 加一个手机号：只留数字，必须 1 开头的 11 位；重复忽略 */
    public static boolean addPhone(SeedModel m, String raw) {
        String d = digits(raw);
        if (d.length() != 11 || d.charAt(0) != '1') return false;
        if (m.phones.contains(d)) return false;
        if (m.phones.size() >= MAX_PHONES) return false;
        m.phones.add(d);
        return true;
    }

    /** 加一个姓名拼音：只留字母转小写，2~24 字符 */
    public static boolean addName(SeedModel m, String raw) {
        StringBuilder sb = new StringBuilder();
        for (char c : t(raw).toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            if (c >= 'a' && c <= 'z') sb.append(c);
        }
        String v = sb.toString();
        if (v.length() < 2 || v.length() > 24) return false;
        if (m.names.contains(v)) return false;
        if (m.names.size() >= MAX_NAMES) return false;
        m.names.add(v);
        return true;
    }

    public static boolean addCustom(SeedModel m, String raw) {
        String v = clip(t(raw));
        if (v.isEmpty() || m.customs.contains(v)) return false;
        if (m.customs.size() >= MAX_CUSTOMS) return false;
        m.customs.add(v);
        return true;
    }

    // ---------------------------------------------------------------- 工具

    /**
     * 生日归一。<b>2026-12-03 重写：加严格校验，歧义一律拒绝。</b>
     *
     * <h3>旧实现错在哪（审计 P0-4）</h3>
     * <pre>
     *   输入 '199001'   → full = "19" + "199001" = "19199001"   ❌ 用户想说的是 1990 年 1 月
     *   输入 '199001011'→ full = "99001011"                     ❌ 多打一位就整体错位
     *   输入 '19900230' → full = "19900230"                     ❌ 2 月没有 30 日
     *   输入 '19901301' → full = "19901301"                     ❌ 13 月
     *   输入 '99999999' → full = "99999999"                     ❌
     * </pre>
     * 后果不是"少给一条"，而是<b>给出一条看起来合法但错的候选</b>，
     * 还占着 VALUE 层前排位置，用户从界面上看不出任何异常。
     *
     * <h3>现在的规则（按位数分流，不再猜）</h3>
     * <pre>
     *   8 位  YYYYMMDD  必须是真实存在的日期（月 1-12、日按月份与闰年）
     *   6 位  YYMMDD    → 完整形式补 "19"（1900-1999）。**这是唯一允许的补全**
     *                    因为 6 位只可能是 YYMMDD，不存在第二种解释
     *   4 位  MMDD      必须是合法月日（月 1-12、日按月份；2 月按 29 算）
     *   其他长度          全部拒绝（返回全空），包括 5 / 7 / 9 / 10 位
     * </pre>
     *
     * <p><b>为什么 6 位不再"猜"</b>：旧代码把 6 位当成 YYMMDD 补 "19"，
     * 但 199001 这种「YYYYMM」写法同样 6 位 —— 两者无法从字符串本身区分。
     * 现在的处置是：6 位按 YYMMDD 解释（补 19），且<b>校验月日必须合法</b>；
     * 若用户想表达 YYYYMM，应当填 8 位完整日期。界面提示会说明这一点。
     *
     * <p><b>为什么不抛异常</b>：本方法是派生链上的纯函数，签名被
     * {@link SeedDeriver} 与排序器依赖。改为"非法即返回全空"，
     * 调用方拿到的仍是长度 3 的数组，但全为空串 —— 派生层因此一条都不产出。
     *
     * @return {@code {YYYYMMDD, YYMMDD, MMDD}}，非法/无法解释的部分为空串
     */
    public static String[] birthdayForms(String raw) {
        String d = digits(raw);
        String full = "", yy = "", mmdd = "";
        if (d.length() == 8) {
            if (!isValidDate(d.substring(0, 4), d.substring(4, 6), d.substring(6, 8))) {
                return new String[]{"", "", ""};      // 无效完整日期：整条拒绝
            }
            full = d;
            yy = d.substring(2);
            mmdd = d.substring(4);
        } else if (d.length() == 6) {
            String y2 = d.substring(0, 2), mo = d.substring(2, 4), da = d.substring(4, 6);
            if (!isValidDate("19" + y2, mo, da)) {
                return new String[]{"", "", ""};      // 6 位但月日不合法：拒绝，不猜
            }
            yy = d;
            full = "19" + d;
            mmdd = d.substring(2);
        } else if (d.length() == 4) {
            String mo = d.substring(0, 2), da = d.substring(2, 4);
            // 2 月按 29 算：用户可能只是想给"月日"，年份未定
            if (!isValidDate("2000", mo, da)) {
                return new String[]{"", "", ""};
            }
            mmdd = d;
        }
        // 5 / 7 / 9 / 10+ 位：无法唯一解释，全部拒绝（旧实现会截断或前补，都是猜）
        return new String[]{full, yy, mmdd};
    }

    /**
     * 日期是否真实存在。
     *
     * @param y 四位年（可为 "2000" 这种占位年，用于只校验月日的场景）
     * @param m 两位月
     * @param d 两位日
     */
    public static boolean isValidDate(String y, String m, String d) {
        try {
            int yy = Integer.parseInt(y);
            int mm = Integer.parseInt(m);
            int dd = Integer.parseInt(d);
            if (mm < 1 || mm > 12) return false;
            if (dd < 1 || dd > daysInMonth(yy, mm)) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 某年某月的天数（含闰年规则：能被 4 整除且不是 100 的倍数，或能被 400 整除）。 */
    public static int daysInMonth(int year, int month) {
        switch (month) {
            case 1: case 3: case 5: case 7: case 8: case 10: case 12:
                return 31;
            case 4: case 6: case 9: case 11:
                return 30;
            case 2:
                boolean leap = (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0);
                return leap ? 29 : 28;
            default:
                return 0;
        }
    }

    /**
     * 生日输入是否**可被解释**（界面校验用）。
     *
     * <p>与 {@link #birthdayForms} 同源，避免"界面说可以、派生却不产出"。
     */
    public static boolean birthdayAcceptable(String raw) {
        String d = digits(raw);
        if (d.isEmpty()) return true;                 // 留空合法（不填）
        String[] f = birthdayForms(raw);
        return !f[0].isEmpty() || !f[2].isEmpty();
    }

    /** 生日输入的可读格式说明（界面提示用）。 */
    public static String birthdayHint() {
        return L.s("8 位 YYYYMMDD（如 19900101）或 6 位 YYMMDD（如 900101）或 4 位 MMDD（如 0101）；"
                        + "必须是真实存在的日期，其他长度不接受",
                "8-digit YYYYMMDD (19900101), 6-digit YYMMDD (900101), or 4-digit MMDD (0101); "
                        + "must be a real calendar date, other lengths are rejected");
    }

    private static void addIf(List<String> out, String v) {
        String s = t(v);
        if (!s.isEmpty()) out.add(s);
    }

    private static void append(StringBuilder sb, String k, String v) {
        if (v.isEmpty()) return;
        if (sb.length() > 0) sb.append('§');
        sb.append(k).append('=').append(esc(v));
    }

    static String t(String s) { return s == null ? "" : s.trim(); }

    private static String clip(String s) {
        return s.length() <= MAX_FIELD ? s : s.substring(0, MAX_FIELD);
    }

    /** 只保留数字字符（供表单校验判断「是否重复」用，2026-12-05 改 public）。 */
    public static String digits(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : t(s).toCharArray()) if (Character.isDigit(c)) sb.append(c);
        return sb.toString();
    }

    private static String joinEsc(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String x : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(esc(x));
        }
        return sb.toString();
    }

    private static List<String> splitEsc(String v) {
        List<String> out = new ArrayList<>();
        if (v.isEmpty()) return out;
        for (String x : v.split(",", -1)) out.add(unesc(x));
        return out;
    }

    private static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '%': sb.append("%25"); break;
                case ',': sb.append("%2C"); break;
                case '§': sb.append("%A7"); break;
                case '=': sb.append("%3D"); break;
                case '|': sb.append("%7C"); break;
                default: sb.append(c); break;
            }
        }
        return sb.toString();
    }

    private static String unesc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                String hex = s.substring(i + 1, i + 3);
                try {
                    sb.append((char) Integer.parseInt(hex, 16));
                    i += 2;
                    continue;
                } catch (NumberFormatException ignored) {}
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
