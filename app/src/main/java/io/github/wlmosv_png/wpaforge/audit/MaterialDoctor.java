package io.github.wlmosv_png.wpaforge.audit;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.github.wlmosv_png.wpaforge.L;

/**
 * 材料完整度诊断 —— 判断一份 22000 材料**能不能真的跑**。
 *
 * <h3>为什么不能只看字段非空</h3>
 * 22000 是导出的文本格式，字段"存在"不等于"有意义"。真实会遇到的坏情况：
 *
 * <ul>
 *   <li>EAPOL 帧里的 MIC 字段**必须全零**（格式约定：MIC 由导出工具抹掉，
 *       校验时再算）。非零说明导出时没抹 —— 拿它去算 MIC 必然对不上，
 *       而用户会以为"密码错了"；</li>
 *   <li>EAPOL 帧的 key nonce（offset 17..48）全零 = 废帧，PTK 派生无意义；</li>
 *   <li>key version（key info 低 3 位）不是 1/2/3 时，不知道该用
 *       HMAC-MD5 / HMAC-SHA1 / AES-CMAC 哪一种，跑出来的结论没有意义；</li>
 *   <li>ESSID 超过 32 字节不可能是真实 SSID；</li>
 *   <li>PMKID 值为全零 = 根本没抓到。</li>
 * </ul>
 *
 * <p>把这些判成 blocker 之后，材料异常就**不会被包装成"密码未命中"**。
 *
 * <h3>2026-11-06（1.9.44）：给出四种明确状态</h3>
 * 用户要求「使用明确状态：可执行 / 信息不完整 / 格式错误 / 不支持」。
 * 光有一句「材料不完整」不够 —— 用户要知道**是自己抓少了还是文件本身是坏的**：
 * <ul>
 *   <li>{@link Status#UNSUPPORTED}：记录类型不在支持范围（WPA*01 / WPA*02 之外）；</li>
 *   <li>{@link Status#MALFORMED}：字段长度/取值根本不合格式（长度错、nonce 全零、
 *       MIC 字段没被抹零、Key Version 读不出）—— 文件本身是坏的，重新导出才行；</li>
 *   <li>{@link Status#INCOMPLETE}：格式没问题，但**关键信息缺失**
 *       （没有 SSID、SSID 超长、校验值全零）—— 抓包时没抓到有效值；</li>
 *   <li>{@link Status#RUNNABLE}：可以执行。</li>
 * </ul>
 * 分类只看 blocker 的性质，与文案无关；界面直接显示 {@link Status#label()}。
 *
 * <h3>双语（2026-12-05）</h3>
 * 本类产出的每一个 blocker / warning / fact 都会原样出现在审计页的
 * 「材料诊断」卡片与日志里，是用户直接阅读的界面文本。
 * 此前 blockers、warnings、facts 的键与值全部硬编码中文，
 * 英文界面下会看到一整块中文诊断。现在统一走 {@link L#s}。
 *
 * <p>纯逻辑，无 Android 依赖。
 */
public final class MaterialDoctor {

    /** EAPOL-Key 帧固定部分的最小长度：MIC 偏移 81 + MIC 16 + key data length 2。 */
    private static final int EAPOL_MIN = Hc22000.EAPOL_MIC_OFFSET + 16 + 2;
    /** 802.11 的 SSID 长度上限。 */
    private static final int SSID_MAX = 32;

    /** 材料的可用性状态。 */
    public enum Status {
        /** 具备执行条件。 */
        RUNNABLE,
        /** 格式有问题（长度/取值不合格式，文件本身坏了）。 */
        MALFORMED,
        /** 信息不完整（格式对，但关键字段缺失/全零）。 */
        INCOMPLETE,
        /** 记录类型不支持。 */
        UNSUPPORTED;

        /** 界面用的一句话。 */
        public String label() {
            switch (this) {
                case RUNNABLE:    return L.s("可执行", "Runnable");
                case MALFORMED:   return L.s("格式错误", "Malformed");
                case INCOMPLETE:  return L.s("信息不完整", "Incomplete");
                default:          return L.s("不支持", "Unsupported");
            }
        }
    }

    /** 阻断项的性质（决定 {@link Status}）。 */
    private enum Tag { MALFORMED, INCOMPLETE, UNSUPPORTED }

    /** 诊断结果。 */
    public static final class Report {
        public final boolean executable;
        /** 阻断项（不可执行的原因），已本地化。 */
        public final List<String> blockers;
        public final List<Tag> blockerTags;
        /** 警告（可执行但可疑），已本地化。 */
        public final List<String> warnings;
        /** 事实清单，每项 {键, 值}，键与值均已本地化。 */
        public final List<String[]> facts;

        public Report(boolean executable, List<String> blockers, List<Tag> blockerTags,
                      List<String> warnings, List<String[]> facts) {
            this.executable = executable;
            this.blockers = blockers;
            this.blockerTags = blockerTags;
            this.warnings = warnings;
            this.facts = facts;
        }

        /**
         * 四种状态之一。
         *
         * <p>优先级：不支持 &gt; 格式错误 &gt; 信息不完整 —— 类型都不在支持范围时，
         * 再谈字段完整性没有意义。
         */
        public Status status() {
            if (executable) return Status.RUNNABLE;
            boolean malformed = false;
            boolean incomplete = false;
            for (Tag t : blockerTags) {
                if (t == Tag.UNSUPPORTED) return Status.UNSUPPORTED;
                if (t == Tag.MALFORMED) malformed = true;
                if (t == Tag.INCOMPLETE) incomplete = true;
            }
            if (malformed) return Status.MALFORMED;
            if (incomplete) return Status.INCOMPLETE;
            return Status.MALFORMED;   // 有阻断项但没打标签：按格式问题处理，不假装可执行
        }

        /** 状态 + 一句话。 */
        public String statusLabel() {
            Status s = status();
            if (s == Status.RUNNABLE) {
                return warnings.isEmpty()
                        ? L.s("可执行", "Runnable")
                        : L.s("可执行（有警告）", "Runnable (with warnings)");
            }
            return s.label();
        }

        /** 缺什么、为什么不能跑（给用户看的完整句子）。 */
        public String whyNot() {
            if (executable) return "";
            StringBuilder sb = new StringBuilder();
            for (String b : blockers) {
                if (sb.length() > 0) sb.append(L.s("；", "; "));
                sb.append(b);
            }
            return sb.toString();
        }

        /** 一句话结论。 */
        public String summary() {
            if (executable) {
                return warnings.isEmpty()
                        ? L.s("材料完整，可执行", "Material complete, runnable")
                        : L.s("材料可执行（有警告）", "Material runnable (with warnings)");
            }
            return L.s("材料不完整，未执行：", "Material incomplete, not executed: ")
                    + (blockers.isEmpty()
                        ? L.s("未知原因", "unknown reason")
                        : blockers.get(0));
        }

        /** 所有问题拼成一行（阻断 + 警告）。 */
        public String allIssues() {
            StringBuilder sb = new StringBuilder();
            for (String b : blockers) {
                if (sb.length() > 0) sb.append(L.s("；", "; "));
                sb.append(b);
            }
            for (String w : warnings) {
                if (sb.length() > 0) sb.append(L.s("；", "; "));
                sb.append(L.s("(警告) ", "(warning) ")).append(w);
            }
            return sb.toString();
        }
    }

    /** 诊断一份材料。 */
    public static Report examine(Hc22000.Entry e) {
        List<String> blockers = new ArrayList<String>();
        List<Tag> tags = new ArrayList<Tag>();
        List<String> warnings = new ArrayList<String>();
        List<String[]> facts = new ArrayList<String[]>();

        if (e == null) {
            blockers.add(L.s("材料为空", "material is null"));
            tags.add(Tag.INCOMPLETE);
            return new Report(false, blockers, tags, warnings, facts);
        }

        // ---- 公共字段 ----
        String kind = e.isPmkid() ? "PMKID" : "EAPOL";
        facts.add(new String[]{L.s("类型", "Type"), kind});
        facts.add(new String[]{"SSID", e.ssidLabel()});
        if (!e.ssidExact) {
            facts.add(new String[]{L.s("SSID 编码", "SSID encoding"),
                    L.s("不是合法 UTF-8 —— 已按原始 ",
                            "not valid UTF-8 — computed over the raw ")
                            + (e.ssidBytes == null ? 0 : e.ssidBytes.length)
                            + L.s(" 字节参与计算（如 GBK 中文 SSID）",
                            " bytes as-is (e.g. a GBK Chinese SSID)")});
        }
        facts.add(new String[]{"AP MAC", Hc22000.hexMac(e.apMac)});
        facts.add(new String[]{"STA MAC", Hc22000.hexMac(e.staMac)});

        if (e.type != Hc22000.TYPE_PMKID && e.type != Hc22000.TYPE_EAPOL) {
            blockers.add(L.s("记录类型不支持（", "record type unsupported (")
                    + e.type + L.s("）", ")"));
            tags.add(Tag.UNSUPPORTED);
        }
        if (e.micOrPmkid == null || e.micOrPmkid.length != 16) {
            blockers.add(L.s("校验值不是 16 字节", "checksum value is not 16 bytes"));
            tags.add(Tag.MALFORMED);
        } else if (allZero(e.micOrPmkid)) {
            blockers.add(L.s("校验值全零（没抓到有效值）",
                    "checksum value is all zero (nothing valid captured)"));
            tags.add(Tag.INCOMPLETE);
        }
        if (e.apMac == null || e.apMac.length != 6) {
            blockers.add(L.s("AP MAC 不是 6 字节", "AP MAC is not 6 bytes"));
            tags.add(Tag.MALFORMED);
        }
        if (e.staMac == null || e.staMac.length != 6) {
            blockers.add(L.s("STA MAC 不是 6 字节", "STA MAC is not 6 bytes"));
            tags.add(Tag.MALFORMED);
        }
        if (e.apMac != null && e.staMac != null && e.apMac.length == 6 && e.staMac.length == 6
                && sameBytes(e.apMac, e.staMac)) {
            warnings.add(L.s("AP MAC 与 STA MAC 相同，不像真实抓包",
                    "AP MAC equals STA MAC — does not look like a real capture"));
        }

        // 必须用**原始字节**判断长度：非 UTF-8 的 SSID 一旦被当 String 转回，
        // 长度会膨胀（每个非法字节变 3 字节），10 字节的 GBK SSID 会变成 30 字节。
        byte[] essid = e.ssidBytes == null ? new byte[0] : e.ssidBytes;
        if (essid.length == 0) {
            blockers.add(L.s("缺少 SSID", "SSID missing"));
            tags.add(Tag.INCOMPLETE);
        } else if (essid.length > SSID_MAX) {
            blockers.add(L.s("SSID 超过 ", "SSID exceeds ") + SSID_MAX
                    + L.s(" 字节（802.11 上限）", " bytes (802.11 limit)"));
            tags.add(Tag.INCOMPLETE);
        } else {
            for (byte b : essid) {
                if (b == 0) {
                    warnings.add(L.s("SSID 含 NUL 字节", "SSID contains a NUL byte"));
                    break;
                }
            }
        }

        // ---- PMKID 专属 ----
        if (e.type == Hc22000.TYPE_PMKID) {
            facts.add(new String[]{"PMKID", hex(e.micOrPmkid)});
            facts.add(new String[]{L.s("计算量", "Work"),
                    L.s("PBKDF2 + 1 次 HMAC（比 EAPOL 快约一倍）",
                            "PBKDF2 + 1 HMAC (about twice as fast as EAPOL)")});
        }

        // ---- EAPOL 专属 ----
        if (e.type == Hc22000.TYPE_EAPOL) {
            byte[] frame = e.eapol;
            facts.add(new String[]{"MIC", hex(e.micOrPmkid)});
            facts.add(new String[]{"ANonce", hex(e.aNonce)});
            if (frame == null) {
                blockers.add(L.s("缺少 EAPOL 帧", "EAPOL frame missing"));
                tags.add(Tag.INCOMPLETE);
            } else {
                facts.add(new String[]{L.s("EAPOL 帧长度", "EAPOL frame length"),
                        frame.length + L.s(" 字节", " bytes")});
                int keyVer = Hc22000.keyVersionOf(frame);
                facts.add(new String[]{"Key Version",
                        keyVer <= 0 ? L.s("(读不到)", "(unreadable)") : String.valueOf(keyVer)});
                facts.add(new String[]{L.s("MIC 算法", "MIC algorithm"), micAlgoName(keyVer)});
                facts.add(new String[]{"Message Pair",
                        e.messagePair == null || e.messagePair.isEmpty()
                                ? L.s("(空)", "(empty)") : e.messagePair});

                if (frame.length < EAPOL_MIN) {
                    blockers.add(L.s("EAPOL 帧过短（", "EAPOL frame too short (")
                            + frame.length + " < " + EAPOL_MIN + L.s(" 字节）", " bytes)"));
                    tags.add(Tag.MALFORMED);
                } else {
                    // 帧内 nonce：material 实际提供且能可靠提取时才展示
                    byte[] frameNonce = Hc22000.sNonceOf(frame);
                    facts.add(new String[]{L.s("SNonce(帧内)", "SNonce (in frame)"), hex(frameNonce)});
                    if (frameNonce == null || allZero(frameNonce)) {
                        blockers.add(L.s("EAPOL 帧的 key nonce 全零（废帧）",
                                "EAPOL frame key nonce is all zero (dead frame)"));
                        tags.add(Tag.MALFORMED);
                    }
                    // MIC 字段必须被抹零
                    byte[] micField = slice(frame, Hc22000.EAPOL_MIC_OFFSET, 16);
                    if (micField != null && !allZero(micField)) {
                        blockers.add(L.s("EAPOL 帧的 MIC 字段未置零（导出时没抹掉，结果必然对不上）",
                                "EAPOL frame MIC field is not zeroed (the export did not blank it, "
                                        + "so the result can never match)"));
                        tags.add(Tag.MALFORMED);
                    }
                    // key version 决定 MIC 算法
                    if (keyVer < 1 || keyVer > 3) {
                        blockers.add(L.s("Key Version 不是 1/2/3，无法确定 MIC 算法",
                                "Key Version is not 1/2/3; the MIC algorithm is undetermined"));
                        tags.add(Tag.MALFORMED);
                    } else if (keyVer == 3) {
                        // 引擎只实现 HMAC-MD5 / HMAC-SHA1。这里必须拦下：
                        // 放行的话算出的 MIC 永远不等，最后会被报成「未命中」——
                        // 把「算不了」伪装成「密码错」，是最危险的结论。
                        blockers.add(L.s("Key Version 3（AES-CMAC）暂不支持，"
                                        + "离线比对给不出结论（不要当成密码错误）",
                                "Key Version 3 (AES-CMAC) is not supported; offline comparison "
                                        + "cannot reach a conclusion (do not read it as a wrong passphrase)"));
                        tags.add(Tag.UNSUPPORTED);
                    }
                    // 声明的长度与实际长度
                    int declared = declaredLength(frame);
                    if (declared > 0) {
                        int actual = frame.length - 4;
                        if (Math.abs(actual - declared) > 8) {
                            warnings.add(L.s("帧声明长度 ", "frame declares length ") + declared
                                    + L.s(" 与实际 ", " but is actually ") + actual
                                    + L.s(" 差得多，可能被截断", " — far off, possibly truncated"));
                        }
                    }
                }
            }
            if (e.aNonce == null || e.aNonce.length != 32) {
                blockers.add(L.s("ANonce 不是 32 字节", "ANonce is not 32 bytes"));
                tags.add(Tag.MALFORMED);
            } else if (allZero(e.aNonce)) {
                blockers.add(L.s("ANonce 全零", "ANonce is all zero"));
                tags.add(Tag.INCOMPLETE);
            }
        }

        return new Report(blockers.isEmpty(), blockers, tags, warnings, facts);
    }

    // ------------------------------------------------------------------ 小工具

    /** Key Version -> MIC 算法名（给用户看的口径）。 */
    public static String micAlgoName(int keyVer) {
        switch (keyVer) {
            case 1:  return "HMAC-MD5";
            case 2:  return "HMAC-SHA1";
            case 3:  return L.s("AES-128-CMAC（本应用不支持）",
                    "AES-128-CMAC (not supported by this app)");
            default: return L.s("(未知)", "(unknown)");
        }
    }

    private static int declaredLength(byte[] frame) {
        if (frame == null || frame.length < 4) return -1;
        return ((frame[2] & 0xFF) << 8) | (frame[3] & 0xFF);
    }

    private static byte[] slice(byte[] a, int off, int len) {
        if (a == null || off < 0 || off + len > a.length) return null;
        byte[] out = new byte[len];
        System.arraycopy(a, off, out, 0, len);
        return out;
    }

    private static boolean allZero(byte[] a) {
        if (a == null || a.length == 0) return true;
        for (byte b : a) {
            if (b != 0) return false;
        }
        return true;
    }

    private static boolean sameBytes(byte[] a, byte[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) return false;
        }
        return true;
    }

    /** 十六进制展示；null/空返回 {@code "(空)"}。 */
    public static String hex(byte[] a) {
        if (a == null || a.length == 0) return L.s("(空)", "(empty)");
        StringBuilder sb = new StringBuilder(a.length * 2);
        for (byte b : a) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
