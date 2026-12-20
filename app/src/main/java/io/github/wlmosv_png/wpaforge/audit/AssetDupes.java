package io.github.wlmosv_png.wpaforge.audit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 资产**重复关系**分析（1.9.88）。
 *
 * <h3>为什么必须区分「完全重复」与「部分重叠」</h3>
 * 真机实测（2026-12-09，16 项资产）：
 * <ul>
 *   <li>{@code 06 通用密码数据集} 与回收站 {@code 06 WPA 专用 TOP 4800}
 *       <b>SHA-256 完全相同</b> —— 同一份数据两个名字，属于**完全重复**，
 *       必须让用户知道（否则会以为有两本不同的字典）；</li>
 *   <li>{@code 07 通用口令榜 TOP 3336} 与 {@code 06} 重叠 1662 条（占 07 的 49.8%）——
 *       属于**部分重叠**，但 07 还剩 1674 条独有内容，<b>有独立价值</b>，
 *       绝不能因此合并；</li>
 *   <li>{@code 08 年度高频口令 TOP 146} 被 06 完全包含（77 条交集 + 07 也含 66 条）——
 *       属于**被覆盖**，独有价值很低，但也不是零（仍有 69 条不在 06 里）。</li>
 * </ul>
 * 任务书明确要求：「内容重复不等于资产重复」「不能为了降低资产数量而盲目合并」。
 * 所以这里只**报告关系**，不做任何自动合并决策。
 */
public final class AssetDupes {

    private AssetDupes() {}

    /** 两份资产的关系强度。 */
    public enum Level {
        /** 内容完全相同（SHA-256 一致）：同一份数据的两个副本。 */
        IDENTICAL,
        /** 一份被另一份完全包含：小的那份几乎没有独立价值。 */
        CONTAINED,
        /** 大量重叠（>= 50%）：仍有独有内容，需人工判断。 */
        HEAVY,
        /** 中度重叠（20% ~ 50%）：各自有明确独立价值。 */
        MODERATE,
        /** 轻微重叠（< 20%）：可以忽略。 */
        LIGHT
    }

    /** 一条重复关系。 */
    public static final class Pair {
        public final String a;
        public final String b;
        public final Level level;
        /** 交集条数。 */
        public final int shared;
        /** a 的去重条数。 */
        public final int sizeA;
        /** b 的去重条数。 */
        public final int sizeB;
        /** a 独有的条数。 */
        public final int onlyA;
        /** b 独有的条数。 */
        public final int onlyB;

        Pair(String a, String b, Level level, int shared, int sizeA, int sizeB) {
            this.a = a;
            this.b = b;
            this.level = level;
            this.shared = shared;
            this.sizeA = sizeA;
            this.sizeB = sizeB;
            this.onlyA = sizeA - shared;
            this.onlyB = sizeB - shared;
        }

        /** 交集占较小者的比例（0..1）。 */
        public float overlapRatio() {
            int small = Math.min(sizeA, sizeB);
            return small <= 0 ? 0f : (float) shared / small;
        }

        /** 中文一句话结论。 */
        public String describeZh() {
            switch (level) {
                case IDENTICAL:
                    return "内容完全相同（同一份数据的两个副本）";
                case CONTAINED:
                    return "一方被另一方完全包含，较小的那份几乎没有独立内容";
                case HEAVY:
                    return "重叠 " + shared + " 条（占较小者 "
                            + Math.round(overlapRatio() * 100) + "%），但各自仍有独有内容";
                case MODERATE:
                    return "重叠 " + shared + " 条，各有独立内容";
                default:
                    return "轻微重叠 " + shared + " 条";
            }
        }

        public String describeEn() {
            switch (level) {
                case IDENTICAL:
                    return "Identical content (two copies of the same data)";
                case CONTAINED:
                    return "One is fully contained in the other";
                case HEAVY:
                    return shared + " shared (" + Math.round(overlapRatio() * 100)
                            + "% of the smaller), each still has unique entries";
                case MODERATE:
                    return shared + " shared, both have unique entries";
                default:
                    return shared + " shared entries";
            }
        }
    }

    /**
     * 分析一批资产的重复关系。
     *
     * @param names 资产显示名（用于报告）
     * @param shas  内容 SHA-256（空串 = 拿不到，不参与 IDENTICAL 判定）
     * @param sets  去重后的口令集合（null 或空 = 不参与内容比对）
     * @return 所有达到 LIGHT 以上的关系，按严重度降序
     */
    public static List<Pair> analyze(List<String> names, List<String> shas,
                                     List<Set<String>> sets) {
        List<Pair> out = new ArrayList<>();
        if (names == null) return out;
        int n = names.size();

        /* 先按 SHA 找完全相同的组。 */
        Map<String, List<Integer>> bySha = new HashMap<>();
        for (int i = 0; i < n && i < shas.size(); i++) {
            String s = shas.get(i);
            if (s == null || s.isEmpty()) continue;
            bySha.computeIfAbsent(s, k -> new ArrayList<>()).add(i);
        }

        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                Set<String> sa = (sets != null && i < sets.size()) ? sets.get(i) : null;
                Set<String> sb = (sets != null && j < sets.size()) ? sets.get(j) : null;
                int sizeA = sa == null ? 0 : sa.size();
                int sizeB = sb == null ? 0 : sb.size();

                /* ① SHA 相同 → IDENTICAL（即使集合拿不到也能判定）。 */
                String ha = (shas != null && i < shas.size()) ? shas.get(i) : null;
                String hb = (shas != null && j < shas.size()) ? shas.get(j) : null;
                if (ha != null && !ha.isEmpty() && ha.equals(hb)) {
                    out.add(new Pair(names.get(i), names.get(j), Level.IDENTICAL,
                            Math.min(sizeA, sizeB), sizeA, sizeB));
                    continue;
                }

                if (sa == null || sb == null || sizeA == 0 || sizeB == 0) continue;

                int shared = 0;
                Set<String> small = sizeA <= sizeB ? sa : sb;
                Set<String> big = sizeA <= sizeB ? sb : sa;
                for (String p : small) if (big.contains(p)) shared++;
                if (shared == 0) continue;

                float ratio = (float) shared / Math.min(sizeA, sizeB);
                Level lv;
                if (shared == Math.min(sizeA, sizeB)) {
                    /* 小的一方被完全包含。 */
                    lv = Level.CONTAINED;
                } else if (ratio >= 0.50f) {
                    lv = Level.HEAVY;
                } else if (ratio >= 0.20f) {
                    lv = Level.MODERATE;
                } else {
                    lv = Level.LIGHT;
                }
                if (lv == Level.LIGHT) continue;   // 轻微重叠不值得打扰用户
                out.add(new Pair(names.get(i), names.get(j), lv, shared, sizeA, sizeB));
            }
        }
        /* 按严重度排序：IDENTICAL > CONTAINED > HEAVY > MODERATE */
        out.sort((x, y) -> x.level.ordinal() - y.level.ordinal());
        return out;
    }

    /** 把一批口令行去重成集合（跳过空行与 # 注释）。 */
    public static Set<String> toSet(List<String> lines) {
        Set<String> s = new HashSet<>();
        if (lines == null) return s;
        for (String l : lines) {
            if (l == null) continue;
            String t = l.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            s.add(t);
        }
        return s;
    }
}
