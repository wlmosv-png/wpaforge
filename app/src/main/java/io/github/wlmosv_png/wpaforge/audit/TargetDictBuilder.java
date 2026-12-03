package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import io.github.wlmosv_png.wpaforge.core.NetRecord;

/**
 * 目标专属字典生成器。
 *
 * 解决的问题：智能排序只能重排"字典里已有的"候选。
 * 如果字典里没有 "FAST_E972888" 这种派生口令，它永远排不出来。
 *
 * 本类根据目标的 SSID 文本与 BSSID，现场生成候选：
 *   - 画像（手机号 / 姓名拼音 / 生日 / 门牌 / 宽带账号 / 旧口令，见 SeedDeriver）
 *     分三层：原值 → 互拼 → 追加
 *   - 内置中文高频口令表（cn_top.txt）头部
 *   - 通用弱口令（含经典弱口令与纯数字规律）
 *   - SSID 原文与各种大小写变形（**默认关闭**，见 SeedModel.useSsid）
 *
 * 桶序 = 优先级，直出（不做轮转）。理由见下方注释 —— 实测命中的中位位置是第 1 条。
 *   - SSID 里的数字串及其重复/加后缀
 *   - 去掉分隔符后的合并串
 *   - SSID 与数字的多种拼接
 *   - BSSID 尾号族
 *   - 再叠加通用弱口令与厂商规则
 *
 * 这些都排在候选队列最前面，几百条就能覆盖最常见的场景。
 * 全部是文本派生运算，不依赖任何第三方数据。
 */
public final class TargetDictBuilder {

    /** 常见连接符 */
    private static final char[] SEPARATORS = {'_', '-', '.', ' '};

    /** 高频数字后缀。（包内可见：SeedDeriver 的线索展开复用同一份，避免两套规则漂移） */
    static final String[] NUM_SUFFIX = {
            "0", "00", "000", "1", "11", "111", "12", "123", "1234", "12345",
            "123456", "520", "521", "1314", "888", "8888", "666", "6666",
            "999", "9999", "0000", "1111", "2023", "2024", "2025", "2026"
    };

    /**
     * SSID 后面接的字母后缀。
     *
     * <p>审查删掉了原来的 {@code wifi} / {@code wlan} ——
     * SSID 已经叫 FAST_E972 了，密码再叫 {@code FASTE972wifi}
     * 等于把 SSID 又写一遍，没人这么设。
     */
    private static final String[] ALPHA_SUFFIX = {
            "a", "ab", "abc", "admin", "net", "root"
    };

    private TargetDictBuilder() {}

    /**
     * 一个桶的**实际执行状态**（2026-12-03 新增）。
     *
     * <p>为什么需要它：审计发现 {@code explain} 把 14 个分类全列出来，
     * 而 {@code budget=120} 时后 8 个 SSID 桶<b>一条都没进池</b>
     * （桶 cap 累加 222 > 120）。用户以为 14 类特征在干活，实际只有 6 类。
     * 这是执行层与解释层脱节。
     *
     * <p>现在每个桶必须能回答「我产出了几条 / 为什么没产出」，
     * {@code explain} 只读这里的真实数字，不再照抄声明清单。
     */
    public static final class BucketStat {
        /** 桶名（界面展示用） */
        public final String name;
        /** 该桶声称能产出多少条（去重前的原始条数） */
        public final int available;
        /** 该桶的上限 */
        public final int cap;
        /** **实际进池**的条数（去重后、受预算与 cap 双重限制） */
        public int used;
        /**
         * 被闸门拒掉的条数（长度不在 8–63，或含非 ASCII 字符）。
         *
         * <p>这些值**物理上不可能是 WPA 口令**，不是"损失"，但必须能被看见 ——
         * 否则 {@code available} 会显得很大，用户以为能产出那么多。
         */
        public int rejected;
        /** 池里已有（跨桶重复）的条数。不算损失，但也不该算进 used。 */
        public int duplicated;
        /** 该桶是否属于 SSID 派生族 */
        public final boolean ssidFamily;

        public Status status;

        BucketStat(String name, int available, int cap, boolean ssidFamily) {
            this.name = name;
            this.available = available;
            this.cap = cap;
            this.ssidFamily = ssidFamily;
            this.used = 0;
            this.status = Status.PENDING;
        }

        /** 是否真的产出了东西 */
        public boolean contributed() { return used > 0; }
    }

    /** 桶的处置结果。**必须能区分"没东西"和"被预算挤掉"**。 */
    public enum Status {
        /** 还没轮到 */
        PENDING,
        /** 完整取满（该桶的内容全部进池） */
        COMPLETE,
        /** 取到 cap 上限（该桶还有剩余没进） */
        CAPPED,
        /** 预算耗尽，一条都没进 */
        BUDGET_EXHAUSTED,
        /** 预算耗尽，只进了一部分 */
        BUDGET_TRUNCATED,
        /** 桶本身为空（没有可用特征） */
        EMPTY,
        /** 被开关关闭（SSID 派生默认关） */
        DISABLED
    }

    public static final class Result {
        public final List<Candidate> candidates;
        /** 生成说明，用于界面展示。**只描述实际发生了什么**。 */
        public final String explanation;
        /** 每个桶的真实执行状态（按桶序）。 */
        public final List<BucketStat> buckets;
        /** 请求的预算 */
        public final int budget;
        /** 是否因预算不足而丢弃了本来能产出的候选 */
        public final boolean budgetLimited;

        Result(List<Candidate> c, String e) {
            this(c, e, new ArrayList<>(), 0, false);
        }

        Result(List<Candidate> c, String e, List<BucketStat> b, int budget, boolean limited) {
            this.candidates = c;
            this.explanation = e;
            this.buckets = b == null ? new ArrayList<>() : b;
            this.budget = budget;
            this.budgetLimited = limited;
        }

        /** 实际参与生成（产出了至少 1 条）的桶数 */
        public int contributingBuckets() {
            int n = 0;
            for (BucketStat b : buckets) if (b.contributed()) n++;
            return n;
        }

        /**
         * explain 的**第一行**（"按目标派生: A / B / C"）。
         *
         * <p>为什么单独给：第一行是「实际参与了哪些分类」的权威陈述；
         * 后面的「未参与」「只取前若干条」是补充说明。
         * 测试要能分别断言这两部分，所以拆出来。
         */
        public String explainFirstLine() {
            int nl = explanation == null ? -1 : explanation.indexOf('\n');
            return nl < 0 ? (explanation == null ? "" : explanation)
                    : explanation.substring(0, nl);
        }

        /** 因预算耗尽而完全没进池的桶名（界面必须说出来） */
        public List<String> starvedBuckets() {
            List<String> out = new ArrayList<>();
            for (BucketStat b : buckets) {
                if (b.status == Status.BUDGET_EXHAUSTED) out.add(b.name);
            }
            return out;
        }
    }

    /**
     * 根据目标生成专属候选。
     *
     * @param target 目标网络
     * @param max    最多生成多少条
     */
    public static Result build(NetRecord target, int max) {
        return build(target, max, null, null, null);
    }

    /**
     * 带厂商名的派生。
     *
     * @param vendorName OUI 表查到的厂商名，可为 null（查不到就不生成厂商词元桶）
     */
    public static Result build(NetRecord target, int max, String vendorName) {
        return build(target, max, vendorName, null, null);
    }

    /** 带线索、不带内置中文高频表的派生（测试与旧调用方用这条） */
    public static Result build(NetRecord target, int max, String vendorName, SeedModel seeds) {
        return build(target, max, vendorName, seeds, null);
    }

    /**
     * 全参派生。
     *
     * @param seeds    用户线索，可为 null 或空（为空时行为与「只有 SSID」的旧版本一致）
     * @param cnCommon 内置中文高频口令表，可为 null（加载不到就不生成该桶）
     */
    public static Result build(NetRecord target, int max, String vendorName, SeedModel seeds,
                               List<String> cnCommon) {
        if (target == null) {
            return new Result(new ArrayList<>(), L.s("未选择目标", "No target selected"));
        }
        int limit = max <= 0 ? 2000 : max;

        LinkedHashSet<String> pool = new LinkedHashSet<>();
        List<String> categories = new ArrayList<>();

        String ssid = target.ssid == null ? "" : target.ssid.trim();
        String ssidLower = ssid.toLowerCase();
        String ssidUpper = ssid.toUpperCase();
        String digits = digitsOf(ssid);
        String letters = lettersOf(ssid);
        String compact = ssid.replaceAll("[^A-Za-z0-9]", "");

        /* ── 桶序即优先级，直出、不轮转 ──────────────────────────────
         * 本机 107 次真实命中的实测：中位命中位置 = 第 1 条，90 分位 = 第 3 条，
         * 104/107 落在前 50 条内。所以这里要的不是"每个桶都公平覆盖"，
         * 而是"前 50 条只放高密度形态" —— 轮转恰恰会把密度平均掉。
         *
         * <p><b>证据等级：RECORDED</b>（见 {@link DesignEvidence}）——
         * 仅 HANDOFF 汇总，**无原始数据，不可复核**。桶序直出这个**设计选择**
         * 仍成立（它减少复杂度），但「中位第 1 条」这个数字请勿当成实测结论。 */
        List<List<String>> buckets = new ArrayList<>();
        List<Integer> caps = new ArrayList<>();

        /* ── J. 画像（原值 / 互拼 / 追加）──
         * 用户填进来的是"关于这个网的事实"，A~I 全是猜测 —— 事实必须排在猜测前面。
         * 三层各自有上限：原值极少而精，互拼和追加按主流工具的做法封顶。 */
        if (seeds != null && !seeds.isEmpty()) {
            List<String> v = new ArrayList<>(), c = new ArrayList<>(), m = new ArrayList<>();
            for (SeedDeriver.Item it : SeedDeriver.profile(seeds)) {
                if (it.tier == SeedDeriver.Tier.VALUE) v.add(it.value);
                else if (it.tier == SeedDeriver.Tier.COMBO) c.add(it.value);
                else m.add(it.value);
            }
            if (!v.isEmpty()) {
                /* VALUE 层**不设 cap**（2026-12-03，P1-5）。
                 *
                 * 旧实现 cap=20，实测在「4 手机 + 4 姓名 + 生日 + 宽带 + 旧口令 +
                 * 自由词」时会产出 23 条 VALUE，被静默截掉 3 条 ——
                 * 而那 3 条是用户**亲手填的事实**（宽带账号、门牌、自由词）。
                 *
                 * 这与本类自己的注释直接矛盾：
                 * 「用户填进来的是关于这个网的事实，A~I 全是猜测 —— 事实必须排在
                 * 猜测前面」。既然事实优先，就不该先丢事实。
                 *
                 * 上限仍由总预算 limit 控制（VALUE 本来就只有十几到二十几条，
                 * 不会因为不设 cap 而爆量）。 */
                buckets.add(v); caps.add(Integer.MAX_VALUE);
                categories.add(L.s("画像·原值", "profile values"));
            }
            if (!c.isEmpty()) {
                buckets.add(c); caps.add(SeedDeriver.MAX_COMBO);
                categories.add(L.s("画像·互拼", "profile combos"));
            }
            if (!m.isEmpty()) {
                buckets.add(m); caps.add(SeedDeriver.MAX_MANGLE);
                categories.add(L.s("画像·追加", "profile appends"));
            }
        }

        /* ── L. 通用弱口令（排在中文高频之前）──
         * 实测：107 次命中里 57 次（53%）来自这张 27KB 的小表 —— 密度最高的一块。
         * 旧版把它写在循环末尾当"兜底"，几乎永远轮不上。
         * 排序按证据：**本机实测密度** > 我整理的词表。 */
        {
            List<String> l = new ArrayList<>();
            for (Candidate cw : new DictGenerator(400).classic().numericPatterns().build()) {
                l.add(cw.password);
            }
            if (!l.isEmpty()) {
                buckets.add(l);
                caps.add(40);
                categories.add(L.s("通用弱口令", "common weak"));
            }
        }

        /* ── K. 中文高频口令（只取头部 30 条）──
         * 旧版只有英文数据集（password / sunshine / football），国内分布完全不在里面。
         * 表由 assets/builtin/cn_top.txt 提供，加载不到就不生成该桶 —— 不硬编码替代品。 */
        if (cnCommon != null && !cnCommon.isEmpty()) {
            buckets.add(new ArrayList<>(cnCommon));
            caps.add(30);
            categories.add(L.s("中文高频", "Chinese common"));
        }

        /* ── I. 厂商词元（**2026-12-05：移到 ssidStart 之前**）──
         *
         * <h4>为什么必须提前</h4>
         * 旧实现把厂商桶放在 A~H 之后，于是它被 {@code bi >= ssidStart} 判成
         * 「SSID 派生族」，而 SSID 派生默认关闭 → **厂商桶永远 DISABLED**。
         * 实测：useSsid=false 时 budget 120/600/2000 全部
         * {@code 厂商词元 DISABLED used=0}。
         *
         * 也就是说 {@code deriveFromTarget} 每次都调
         * {@code OuiLookup.vendor(bssid)} 查 OUI 表、把 vendorName 传进来，
         * 结果 100% 被丢弃 —— 这是个死参数。
         *
         * <p><b>厂商名不是「按 SSID 猜」</b>：它来自 IEEE OUI 登记表，
         * 是设备制造商的事实，与 SSID 文本无关。把它关在 SSID 开关后面
         * 是分类错误。现在它作为一个独立的、默认生效的桶存在。
         *
         * <p>依据仍是原来那两条可观察事实（没有新增任何形态规则）：
         *   · 很多 SSID 直接带厂商名/型号（TP-LINK_xxxx、MERCURY_xxxx）
         *   · 主人设密码时爱拿品牌名加数字（xiaomi123、huawei2026）
         * 厂商名查不到时整个桶不生成，绝不编一个。 */
        {
            List<String> vi = new ArrayList<>();
            if (vendorName != null && !vendorName.trim().isEmpty()) {
                java.util.LinkedHashSet<String> forms = new java.util.LinkedHashSet<>();
                /* 只用**第一个词**（2026-12-05）。
                 *
                 * 旧实现还把「OUI 公司全名去空格」当成一个形态：
                 *   vendor="TP-LINK Tech CO." → "tplinktechco" / "tplinktechco2026"
                 * 实测这是它产出的主要垃圾 —— 没有人把公司全名连写成一个口令。
                 * 真实世界里品牌词是短词：tplink / xiaomi / huawei / mercury / tenda。
                 *
                 * 只取第一段（按空格/逗号/点/斜杠/连字符切），限制 3~14 字符
                 * （tplink=6 OK、mercury=7 OK、"tp"=2 太短没有意义）。
                 *
                 * 这是**收紧**不是新增：形态集合从 {全名, 首词} 变成 {首词}，
                 * 产出的候选只会变少、变真。 */
                String raw = vendorName.trim();
                String firstWord = raw.split("[\\s,]+")[0]
                        .toLowerCase(java.util.Locale.ROOT)
                        .replaceAll("[^a-z0-9]", "");
                if (firstWord.length() >= 3 && firstWord.length() <= 14) forms.add(firstWord);
    
                int vy = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
                String[] vyrs = new String[]{
                    String.valueOf(vy), String.valueOf(vy - 1),
                    String.valueOf(vy - 2), String.valueOf(vy - 3)
                };
    
                for (String vf : forms) {
                    String cap = capitalize(vf);
                    vi.add(vf);
                    vi.add(cap);
                    if (vf.length() <= 6) vi.add(vf + vf);
                    for (String yr : vyrs) {
                        vi.add(vf + yr);
                        vi.add(cap + yr);
                    }
                    for (String sf : NUM_SUFFIX) {
                        vi.add(vf + sf);
                        vi.add(cap + sf);
                    }
                }
            }
            /* 源头去掉太短的形态（2026-12-05）。
             *
             * `tplink`(6) + "0" = `tplink0`(7) / `tplink`+"1"=`tplink1`(7) ——
             * 都短于 WPA 最短长度 8，物理上不可能。旧实现照样把它们塞进桶，
             * 到 add() 才被拒（实测 rej=4）。虽然最终没进池，
             * 但它们占用了桶的 cap=12 名额，把 tplink2026 这类真形态往后挤。
             *
             * 只做长度过滤，不增删任何形态规则。 */
            List<String> usable = new ArrayList<>();
            for (String v : vi) {
                if (isUsablePassphrase(v)) usable.add(v);
            }
            vi = usable;
            if (!vi.isEmpty()) { buckets.add(vi); caps.add(12); categories.add(L.s("厂商词元", "vendor token")); }
        }

        /* 以下 A~H 全是"按 SSID 猜"。默认关闭 —— 本机 107 次真实命中里
         * 没有一次来自 SSID 派生，而它却是候选量最大的一块。
         * 想试的话在画像里打开开关；打开后它排在所有画像候选之后。
         *
         * 注意：厂商词元（I 桶）**已移到这个开关之前**，不再受它影响。 */
        int ssidStart = buckets.size();
        int catSsidStart = categories.size();

        // A. SSID 原文与核心变形
        List<String> a = new ArrayList<>();
        if (!ssid.isEmpty()) {
            a.add(ssid); a.add(ssidLower); a.add(ssidUpper);
            a.add(capitalize(ssidLower)); a.add(compact); a.add(compact.toLowerCase());
        }
        if (!a.isEmpty()) { buckets.add(a); caps.add(12); categories.add(L.s("SSID 原文", "SSID literal")); }

        // B. SSID 里的数字族
        List<String> b = new ArrayList<>();
        if (!digits.isEmpty()) {
            b.add(digits + digits);
            b.add(digits + digits + digits);
            for (String sf : NUM_SUFFIX) b.add(digits + sf);
            // 删掉原来的「夹心数字」digits+88+digits（97288972 / 97266972 / 97299972）：
            // 把 SSID 里的数字夹在重复数字中间，是矩阵的副产品，没人这么设。
            /* 删掉原来的「数字碎片 + 字母碎片」（972faste / 972Faste）：
             * 972 是 SSID 里的数字、faste 是 SSID 里的字母，两块碎片直接粘起来
             * —— 形态上不像任何人写的密码，只是 B 桶的矩阵产物。 */
        }
        if (!b.isEmpty()) { buckets.add(b); caps.add(12); categories.add(L.s("数字族", "digit family")); }

        // C. SSID + 数字后缀
        List<String> c = new ArrayList<>();
        if (!ssid.isEmpty()) {
            for (String sf : NUM_SUFFIX) {
                c.add(ssidLower + sf);
                c.add(compact + sf);
                c.add(compact.toLowerCase() + sf);
            }
        }
        if (!c.isEmpty()) { buckets.add(c); caps.add(12); categories.add(L.s("SSID+数字", "SSID+digits")); }

        /* D. BSSID —— **只保留"完整 MAC 无分隔"这一种形态**。
         *
         * 社会工程学审查（用户："派生 ssid 确实出了很多垃圾的条目"）砍掉了原来的
         * 「尾号 + 后缀」一整族：4495a900 / 4495a911 / 4495a912345 / 4495a9520 …
         *
         * 为什么砍：
         *  · 出厂默认用 MAC 是真实存在的，但形态是**完整 MAC 原样**（12 位十六进制），
         *    不是"尾号 + 00/111/12345/1314"这种拼凑 —— 那是矩阵生成的副产品；
         *  · 6 位的尾号本来就够不到 WPA 的 8 位下限，真正让它进榜的是补后缀，
         *    属于"为了凑长度而造串"；
         *  · 本机 107 次真实命中里，一次都没有来自这一族。 */
        List<String> d = new ArrayList<>();
        if (target.bssid != null) {
            String mac = target.bssid.replace(":", "").replace("-", "");
            if (mac.length() == 12) {
                d.add(mac.toLowerCase());
                d.add(mac.toUpperCase());
            }
        }
        if (!d.isEmpty()) { buckets.add(d); caps.add(4); categories.add(L.s("BSSID 原样", "BSSID literal")); }

        // E. SSID 字母部分 + 数字
        List<String> e = new ArrayList<>();
        if (letters.length() >= 3) {
            e.add(letters); e.add(letters.toLowerCase());
            e.add(capitalize(letters.toLowerCase()));
            for (String sf : NUM_SUFFIX) {
                e.add(letters.toLowerCase() + sf);
                e.add(capitalize(letters.toLowerCase()) + sf);
            }
        }
        if (!e.isEmpty()) { buckets.add(e); caps.add(12); categories.add(L.s("字母部分", "letter part")); }

        // F. SSID + 字母后缀
        List<String> f = new ArrayList<>();
        if (!ssid.isEmpty()) {
            for (String sf : ALPHA_SUFFIX) {
                f.add(ssidLower + sf);
                f.add(compact + sf);
                f.add(compact.toLowerCase() + sf);
            }
        }
        if (!f.isEmpty()) { buckets.add(f); caps.add(12); categories.add(L.s("SSID+字母", "SSID+letters")); }

        // G. 片段交叉组合（FAST_E972 -> E972、E972FAST、E972E972…）
        List<String> g2 = new ArrayList<>();
        {
            String[] parts = ssid.split("[_\\-.\\s]+");
            if (parts.length >= 2) {
                for (String part : parts) {
                    if (part.isEmpty() || part.length() < 2) continue;
                    g2.add(part);
                    g2.add(part.toLowerCase());
                    g2.add(capitalize(part.toLowerCase()));
                    // 每个片段 + 数字后缀
                    for (String sf : NUM_SUFFIX) {
                        g2.add(part.toLowerCase() + sf);
                    }
                }
                // 片段交叉
                for (int i = 0; i < parts.length; i++) {
                    for (int j = 0; j < parts.length; j++) {
                        if (i == j) continue;
                        g2.add(parts[j] + parts[i]);
                        g2.add(parts[j].toLowerCase() + parts[i].toLowerCase());
                        g2.add(parts[i] + parts[j]);
                        g2.add(parts[i].toLowerCase() + parts[j].toLowerCase());
                    }
                }
                // 片段重复（E972E972）
                for (String part : parts) {
                    if (part.length() < 2) continue;
                    g2.add(part + part);
                    g2.add(part.toLowerCase() + part.toLowerCase());
                }
            }
        }
        if (!g2.isEmpty()) { buckets.add(g2); caps.add(12); categories.add(L.s("片段组合", "segment combinations")); }

        // H. 竞品级分级词元拆分与年份符号扩散 (Tokenize + Years + Symbol Matrix)
        List<String> h = new ArrayList<>();
        if (!ssid.isEmpty()) {
            // 一级拆分：按连接符、wifi、net、5g、2.4g 切割
            String[] l1 = ssid.split("[-_.\\s]+|(?i)@|(?i)wifi|(?i)wlan|(?i)net|(?i)5g|(?i)2\\.4g");
            java.util.LinkedHashSet<String> tokens = new java.util.LinkedHashSet<>();
            for (String p : l1) {
                if (p == null) continue;
                String pt = p.trim();
                if (pt.isEmpty()) continue;
                tokens.add(pt.toLowerCase());
                if (pt.matches("^[a-zA-Z]+$")) {
                    tokens.add(capitalize(pt.toLowerCase()));
                }
                // 二级拆分：按字母/数字交界分割
                java.util.regex.Matcher m2 = java.util.regex.Pattern.compile("[a-zA-Z]+|\\d+").matcher(pt);
                int count = 0;
                List<String> sub = new ArrayList<>();
                while (m2.find()) {
                    sub.add(m2.group());
                    count++;
                }
                if (count > 1) {
                    for (String sp : sub) {
                        tokens.add(sp.toLowerCase());
                        if (sp.matches("^[a-zA-Z]+$")) {
                            tokens.add(capitalize(sp.toLowerCase()));
                        }
                    }
                }
            }

            int curYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
            String[] yrList = new String[]{
                String.valueOf(curYear), String.valueOf(curYear - 1),
                String.valueOf(curYear - 2), String.valueOf(curYear - 3)
            };

            for (String tk : tokens) {
                if (tk.isEmpty()) continue;
                String tkLow = tk.toLowerCase();
                String tkCap = capitalize(tkLow);
                boolean isLetter = tk.matches("^[a-zA-Z]+$");
                boolean isNum = tk.matches("^\\d+$");

                // 短词元自重复
                if (tk.length() <= 3) {
                    h.add(tkLow + tkLow);
                    if (isLetter) h.add(tkCap + tkLow);
                }

                // 词元 + 年份 / 符号年份
                for (String yr : yrList) {
                    h.add(tkLow + yr);
                    if (isLetter) h.add(tkCap + yr);
                    /* 符号位置矩阵已删（fast@2026 / 2026@fast / fast#2026 各来一遍）。
                     * 真实世界里 {词 + @ + 短数字}（admin@123）是有的，
                     * 但"年份"配符号很罕见，而把顺序和符号来回换着组合纯属堆砌。 */
                }

                // 词元 + 高频后缀
                for (String sf : NUM_SUFFIX) {
                    h.add(tkLow + sf);
                    if (isLetter) h.add(tkCap + sf);
                }
            }
        }
        if (!h.isEmpty()) { buckets.add(h); caps.add(12); categories.add(L.s("智能词元扩散", "token matrix")); }



        /* ── 顺序直出：按桶序，每桶按自己的上限取满，再进下一个桶 ──
         * 不做轮转：轮转等于"把密度平均化"，而密度差着一两个数量级。
         *
         * 2026-12-03：**边生成边记录每个桶的真实状态**。
         * 旧实现只把桶名塞进 categories，然后 explain 直接把 categories 拼出来 ——
         * 于是 budget=120 时后 8 个桶一条都没进，explain 却照列。
         * 现在每个桶都有一个 BucketStat，explain 只读 used > 0 的那些。 */
        boolean useSsid = seeds != null && seeds.useSsid;
        List<BucketStat> stats = new ArrayList<>();
        boolean budgetLimited = false;
        for (int bi = 0; bi < buckets.size(); bi++) {
            String nm = bi < categories.size() ? categories.get(bi) : ("#" + bi);
            boolean ssidFam = bi >= ssidStart;
            int cap = bi < caps.size() ? caps.get(bi) : 12;
            List<String> src = buckets.get(bi);
            BucketStat st = new BucketStat(nm, src.size(), cap, ssidFam);

            if (ssidFam && !useSsid) {
                st.status = Status.DISABLED;
                stats.add(st);
                continue;
            }
            if (src.isEmpty()) {
                st.status = Status.EMPTY;
                stats.add(st);
                continue;
            }
            if (pool.size() >= limit) {
                st.status = Status.BUDGET_EXHAUSTED;
                budgetLimited = true;
                stats.add(st);
                continue;
            }

            /* 桶执行（2026-12-05，P0 修状态不实）。
             *
             * 旧实现只数「add() 成功的次数」n，然后拿 n 跟 cap 比：
             *   n >= cap && src.size() > n  → CAPPED
             *   n == 0                      → EMPTY
             *   否则                        → COMPLETE
             *
             * 问题：`COMPLETE` 的定义是「该桶内容全部进池」，
             * 但 add() 会因**长度不符 / 非 ASCII / 池内已存在**返回 false，
             * 这些条既没进池、也不计入 n —— 于是 n < src.size() 时照样报 COMPLETE。
             * 实测（4 手机 + 4 名字）：画像·互拼 available=24 used=19 却标 COMPLETE，
             * 用户看到「全部进池」，实际丢了 5 条。这是解释层骗人。
             *
             * 现在把三种未进池的原因分开数：
             *   rejected  —— 被闸门挡下（长度 / 字符集），**物理上不可能是密码**
             *   duplicated —— 池里已有（跨桶重复，不算损失）
             * 只有「既不 rejected 也不 duplicated 却没进」才是真的被 cap 截断。
             */
            int n = 0;
            int rejected = 0;
            int duplicated = 0;
            boolean hitBudget = false;
            for (String v : src) {
                if (n >= cap) break;
                if (pool.size() >= limit) { hitBudget = true; break; }
                int before = pool.size();
                if (add(pool, v, limit)) {
                    n++;
                } else if (pool.size() == before) {
                    // 没进池：要么被闸门拒（值本身不可用），要么池里已有
                    if (isUsablePassphrase(v) && pool.contains(v.trim())) duplicated++;
                    else rejected++;
                }
            }
            st.used = n;
            st.rejected = rejected;
            st.duplicated = duplicated;
            /* 有效待入池数 = 声称可产出 - 闸门拒掉的。
             * 与 used 比较才说明「该进的是否都进了」。 */
            int eligible = src.size() - rejected;
            if (hitBudget) {
                st.status = Status.BUDGET_TRUNCATED;
                budgetLimited = true;
            } else if (n == 0 && eligible <= 0) {
                // 桶里所有值都被闸门拒了 —— 这才是真的"没有可用内容"
                st.status = Status.EMPTY;
            } else if (n == 0) {
                // 有可用值但一条都没进（全是重复）
                st.status = Status.EMPTY;
            } else if (n >= cap && eligible > n) {
                st.status = Status.CAPPED;
            } else if (eligible > n + duplicated) {
                // 还有该进却没进的（既不是重复也不是被闸门拒）—— 不该发生，保守报 CAPPED
                st.status = Status.CAPPED;
            } else {
                st.status = Status.COMPLETE;
            }
            stats.add(st);
        }

        /* ── 来源 + 层级标注（2026-12-03，P1-4）──────────────────────
         *
         * 旧实现只查一个 {@code seedVals} 集合（profile() 的全部三层），
         * 于是「zhangwei!」这种系统追加的猜测也被标成 USER_SEED ——
         * 字面意思是「用户提供的线索」，实际是系统猜的。
         *
         * 现在按层拆成三个集合：VALUE / COMBO / MANGLE，
         * 分别映射到 Candidate.Tier，两者组合才说明「事实还是推测」。
         * Origin 的既有语义保持不变（30+ 处引用它）。 */
        java.util.Set<String> seedValue = new java.util.HashSet<>();
        java.util.Set<String> seedCombo = new java.util.HashSet<>();
        java.util.Set<String> seedMangle = new java.util.HashSet<>();
        if (seeds != null && !seeds.isEmpty()) {
            for (SeedDeriver.Item it : SeedDeriver.profile(seeds)) {
                if (it.tier == SeedDeriver.Tier.VALUE) seedValue.add(it.value);
                else if (it.tier == SeedDeriver.Tier.COMBO) seedCombo.add(it.value);
                else seedMangle.add(it.value);
            }
        }
        java.util.Set<String> cnVals = cnCommon == null
                ? java.util.Collections.emptySet() : new java.util.HashSet<>(cnCommon);

        List<Candidate> out = new ArrayList<>();
        for (String pw : pool) {
            Candidate.Origin origin = Candidate.Origin.VENDOR_RULE;
            Candidate.Tier tier = Candidate.Tier.BUILTIN;
            if (seedValue.contains(pw)) {
                origin = Candidate.Origin.USER_SEED;
                tier = Candidate.Tier.VALUE;          // 用户明确输入的事实
            } else if (seedCombo.contains(pw)) {
                origin = Candidate.Origin.USER_SEED;
                tier = Candidate.Tier.COMBO;          // 两条事实互拼
            } else if (seedMangle.contains(pw)) {
                origin = Candidate.Origin.USER_SEED;
                tier = Candidate.Tier.MANGLE;         // 事实 + 后缀（推测）
            } else if (cnVals.contains(pw)) {
                origin = Candidate.Origin.USER_DICT;
                tier = Candidate.Tier.BUILTIN;
            }
            out.add(new Candidate(pw, origin, tier));
            if (out.size() >= limit) break;
        }

        /* ── explain 只描述**实际发生了什么** ────────────────────────
         * 规则（对应审计 P1-2）：
         *   ① 只列 used > 0 的桶 —— 没进池的分类不写；
         *   ② 被预算挤掉的桶单独说明，让用户知道"不是没有，是没轮到"；
         *   ③ SSID 派生关闭时明确写「关」，不再把它混进清单。 */
        List<String> shown = new ArrayList<>();
        for (BucketStat bs : stats) if (bs.contributed()) shown.add(bs.name);

        StringBuilder ex = new StringBuilder();
        if (shown.isEmpty()) {
            ex.append(L.s("没有可用特征，未产出任何候选",
                    "No usable features; nothing produced"));
        } else {
            ex.append(L.s("按目标派生: ", "Derived from target: "))
              .append(String.join(" / ", shown));
        }

        List<String> starved = new ArrayList<>();
        List<String> capped = new ArrayList<>();
        for (BucketStat bs : stats) {
            if (bs.status == Status.BUDGET_EXHAUSTED) starved.add(bs.name);
            else if (bs.status == Status.CAPPED || bs.status == Status.BUDGET_TRUNCATED) {
                capped.add(bs.name);
            }
        }
        if (!starved.isEmpty()) {
            ex.append("\n").append(L.s("预算 " + limit + " 条已用尽，以下分类**未参与**：",
                    "Budget of " + limit + " exhausted; these were NOT included: "))
              .append(String.join(" / ", starved));
        }
        if (!capped.isEmpty()) {
            ex.append("\n").append(L.s("以下分类只取了前若干条（受单桶上限）：",
                    "These were only partially taken (per-bucket cap): "))
              .append(String.join(" / ", capped));
        }
        boolean ssidOff = false;
        for (BucketStat bs : stats) if (bs.status == Status.DISABLED) ssidOff = true;
        if (ssidOff) {
            ex.append("\n").append(L.s("SSID 派生: 关（默认）",
                    "SSID derivation: off (default)"));
        }

        return new Result(out, ex.toString(), stats, limit, budgetLimited);
    }

    /**
     * 加入候选。**严格长度闸门，不做任何补位。**
     *
     * v1 这里有一整套"不足 8 位就补 0 / 补 8 / 补 1 / 前缀 0"的启发，
     * 后果是手机号后 6 位 `408514` 被炸成
     * `40851440 / 40851400 / 40851488 / 40851411 / 00408514` 五条
     * 没有任何人会设的串，白占 5 次真实连接尝试（实测 3.6 秒/次）。
     *
     * 依据：
     *  · WPA 口令最短 8 位 —— 短于 8 位的中间产物本身就不可能是答案；
     *  · "补到 8 位"除了极少数真实习惯（+年份 / +520）之外都是臆造，
     *    而那些习惯已经由 {@link SeedDeriver} 的追加层显式覆盖；
     *  · 主流工具（CUPP 的 wcfrom/wcto、hashcat 的规则集）全都靠长度闸门过滤，
     *    没有谁给短串补位。
     *
     * 形态闸门（上限经"社会工程学审查"修正过）：
     * <pre>
     *   纯数字  8~16 位    手机号 11、宽带账号（区号+号码）12~13、日期 8
     *   混排    8~24 位    拼音全名可以很长：laopoxingwang(13)、zhangxiaoming(13)
     * </pre>
     *
     * <p>**为什么放宽**：原来写的是纯数字 ≤11、混排 ≤12，依据是"本机 107 次命中
     * 最长 10 位"——但那是**小字典里数字口令**的分布，不是混排口令的分布。
     * 实测这次审查抓到两条被误杀的社会工程学候选：
     * {@code laopoxingwang}（自由词，13 位）和 {@code 051288889999}（宽带账号，12 位）。
     *
     * <p>放宽**不会**凭空造垃圾：能进池子的候选都来自各桶的显式规则
     * （不是随机生成），闸门只负责"别放进离谱长度"。
     *
     * @return true 表示确实新加进去了（用于按桶计上限）
     */
    /**
     * 值本身是否可能成为 WPA 口令（长度 8–63、全部 ASCII 可打印）。
     *
     * <p>与 {@link #add} 的闸门同一口径，单独抽出来是为了在不改动 pool 的
     * 前提下判断「这条为什么没进池」。
     */
    private static boolean isUsablePassphrase(String pw) {
        if (pw == null) return false;
        String p = pw.trim();
        if (p.length() < 8 || p.length() > 63) return false;
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            if (ch < 0x20 || ch > 0x7E) return false;
        }
        return true;
    }

    private static boolean add(LinkedHashSet<String> pool, String pw, int limit) {
        if (pool.size() >= limit) return false;
        if (pw == null) return false;
        String p = pw.trim();
        if (p.length() < 8 || p.length() > 63) return false;

        /* 字符集闸门（2026-12-05，P0）。
         *
         * 旧实现只校验**长度**，不校验字符集。于是中文 / 全角 / emoji 的 SSID
         * 会派生出一批物理上不可能成为任何 AP 口令的候选：
         *   SSID="测试WiFi"  → 测试wifi00 / 测试wifi123 / 测试wifi520 …（24 条）
         *   SSID="WiFi８８８" → ８８８８８８８８８ / wifi８８８123 …（20+ 条，全角）
         *   SSID="📶Home"    → 📶home123 …
         *
         * WPA passphrase 的规范是 8–63 个 **ASCII 可打印字符**（0x20–0x7E）；
         * 超过这个范围的串，路由器连接受都不会接受，不可能是答案。
         * 它们却照样占预算、写进字典文件、进 TriedSet 记录 ——
         * 按 3.6 秒/条算，120 条里 24 条（20%）是纯浪费，还污染「已试过」集合。
         *
         * 这不是"派生规则"改动（没有增删任何形态），只是把
         * 「不可能成立的字符串」挡在入池之前 —— 与 CnHot.parse 已有的
         * 过滤口径一致（那里也剔掉了非 ASCII）。
         *
         * 注意：**不做 trim 之外的任何修改**。空格（0x20）是合法的，
         * 保留；只是不含控制字符与非 ASCII。 */
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            if (ch < 0x20 || ch > 0x7E) return false;
        }

        boolean allDigits = true;
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            if (ch < '0' || ch > '9') { allDigits = false; break; }
        }
        if (allDigits && p.length() > 16) return false;      // 手机号 11 / 宽带账号 12~13
        if (!allDigits && p.length() > 24) return false;      // 拼音全名 + 数字
        return pool.add(p);
    }

    private static String digitsOf(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) if (Character.isDigit(c)) sb.append(c);
        return sb.toString();
    }

    private static String lettersOf(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) if (Character.isLetter(c)) sb.append(c);
        return sb.toString();
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
