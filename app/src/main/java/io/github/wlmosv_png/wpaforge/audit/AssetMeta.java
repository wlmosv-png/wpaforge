package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

/**
 * 数据资产的**三个正交维度**（2026-12-05 阶段 B）。
 *
 * <h3>为什么要拆成三个</h3>
 * 1.9.79 用一个 {@code BuiltinDicts.Status} 枚举同时表达三件不同的事：
 * <pre>
 *   ACTIVE      → 既是「能用」又是「内容可信」又是「来源清楚」
 *   QUARANTINED → 既是「不发布」又是「内容有问题」
 *   ARCHIVED    → 既是「停用」又是「进回收站」
 * </pre>
 * 于是无法表达真实组合。举个真实例子：
 * <ul>
 *   <li>{@code 06 通用密码数据集}：生命周期 ACTIVE、质量 PARTIAL（含 154 条词典残段）、
 *       来源 PARTIALLY_VERIFIED —— 三个维度各不相同，一个枚举装不下；</li>
 *   <li>{@code 03 内置字母数字混合}：生命周期 QUARANTINED、质量 BAD（78.8% 是词典）、
 *       来源 UNKNOWN —— 如果只有一个枚举，就无法区分「因为质量差而隔离」
 *       还是「因为来源不明而隔离」。</li>
 * </ul>
 *
 * <h3>三个维度</h3>
 * <table>
 *   <tr><th>维度</th><th>回答的问题</th><th>谁改它</th></tr>
 *   <tr><td>{@link Lifecycle}</td><td>这份资产现在能不能用</td><td>用户操作 / 发布决策</td></tr>
 *   <tr><td>{@link Quality}</td><td>内容本身有多干净</td><td>审计脚本（客观测量）</td></tr>
 *   <tr><td>{@link Provenance}</td><td>来源有多可证</td><td>来源核实（人工 + 脚本）</td></tr>
 * </table>
 *
 * <p><b>关键约束</b>：质量与来源**不是用户能改的** —— 它们是审计结论，
 * 只能由审计流程更新。用户能改的只有生命周期（启用/停用/归档/恢复）。
 */
public final class AssetMeta {

    /**
     * 生命周期：这份资产现在处于什么状态、能不能用。
     *
     * <p>与 1.9.79 的 {@code Status} 一一对应（ACTIVE / QUARANTINED / ARCHIVED），
     * 但**只回答生命周期**，不再承担质量与来源语义。
     */
    public enum Lifecycle {
        /** 启用：可展示、可执行、可加入计划 */
        ENABLED,
        /** 隔离：不发布、不作为核心展示，资产原地保留供审计 */
        QUARANTINED,
        /** 归档：已停用，文件在回收站，可恢复 */
        ARCHIVED,
        /** 导入中：用户正在导入，尚未完成校验 */
        IMPORTING,
        /** 缺失：记录存在但文件已不在（路径失效） */
        MISSING
    }

    /**
     * 数据质量：内容本身有多干净。**客观测量结果，不是主观评价。**
     *
     * <p>判定依据（全部来自审计脚本的 DIRECT 证据）：
     * <ul>
     *   <li>{@link #CLEAN}：无重复、无非法、无截断词、无机械矩阵；</li>
     *   <li>{@link #PARTIAL}：有可量化的杂质（如少量词典残段），但主体可用；</li>
     *   <li>{@link #BAD}：主体不是它声称的东西（如「纯数字」99% 不是数字）；</li>
     *   <li>{@link #UNKNOWN}：未审计过。</li>
     * </ul>
     */
    public enum Quality {
        /** 干净：无重复、无非法、无截断词、无机械矩阵 */
        CLEAN,
        /** 部分可用：有可量化的杂质，主体仍可用 */
        PARTIAL,
        /** 差：主体与声称内容不符 */
        BAD,
        /** 未审计 */
        UNKNOWN
    }

    /**
     * 来源可信度：这份数据从哪来、能不能证实。
     *
     * <p>判定依据（对应阶段 A 的来源核实结论）：
     * <ul>
     *   <li>{@link #VERIFIED}：有明确上游文件 + 版本 + 哈希 + 许可，且已核对；</li>
     *   <li>{@link #PARTIALLY_VERIFIED}：许可证可证但文件/版本不可证；</li>
     *   <li>{@link #UNKNOWN}：完全无来源记录；</li>
     *   <li>{@link #SELF_MADE}：本项目自制（规则区间、生成器）。</li>
     * </ul>
     */
    public enum Provenance {
        /** 完全可证：上游文件 + 版本 + 哈希 + 许可，逐字节核对过 */
        VERIFIED,
        /** 部分可证：许可可证，文件/版本不可证 */
        PARTIALLY_VERIFIED,
        /** 来源不明 */
        UNKNOWN,
        /** 本项目自制 */
        SELF_MADE
    }

    /** 生命周期 */
    public final Lifecycle lifecycle;
    /** 数据质量 */
    public final Quality quality;
    /** 来源可信度 */
    public final Provenance provenance;
    /** 质量说明（空串 = 无补充） */
    public final String qualityNoteZh;
    public final String qualityNoteEn;
    /** 来源说明 */
    public final String provenanceNoteZh;
    public final String provenanceNoteEn;

    public AssetMeta(Lifecycle lifecycle, Quality quality, Provenance provenance,
                     String qualityNoteZh, String qualityNoteEn,
                     String provenanceNoteZh, String provenanceNoteEn) {
        this.lifecycle = lifecycle == null ? Lifecycle.MISSING : lifecycle;
        this.quality = quality == null ? Quality.UNKNOWN : quality;
        this.provenance = provenance == null ? Provenance.UNKNOWN : provenance;
        this.qualityNoteZh = qualityNoteZh == null ? "" : qualityNoteZh;
        this.qualityNoteEn = qualityNoteEn == null ? "" : qualityNoteEn;
        this.provenanceNoteZh = provenanceNoteZh == null ? "" : provenanceNoteZh;
        this.provenanceNoteEn = provenanceNoteEn == null ? "" : provenanceNoteEn;
    }

    /** 便捷构造：只有生命周期，质量与来源未审计。 */
    public static AssetMeta of(Lifecycle lc) {
        return new AssetMeta(lc, Quality.UNKNOWN, Provenance.UNKNOWN,
                "", "", "", "");
    }

    public String qualityNote() {
        return L.s(qualityNoteZh, qualityNoteEn);
    }

    public String provenanceNote() {
        return L.s(provenanceNoteZh, provenanceNoteEn);
    }

    /** 能否展示与执行 —— **只看生命周期**，不看质量与来源。 */
    public boolean usable() {
        return lifecycle == Lifecycle.ENABLED;
    }

    /**
     * 是否需要在 UI 上给出警告。
     *
     * <p>判定：**只要有一项不是「干净 / 可证 / 自制」就要提示**。
     * 这比旧版（只警告 BAD 与 UNKNOWN）更严 —— 理由是 PARTIAL
     * 意味着「有可量化的杂质」（如 06 的 154 条词典残段），
     * 用户有权在选之前知道，而不是跑了才发现。
     */
    public boolean needsWarning() {
        return quality != Quality.CLEAN || provenance == Provenance.UNKNOWN;
    }

    // ---------------------------------------------------------------- 文案

    public String lifecycleLabel() {
        switch (lifecycle) {
            case ENABLED:     return L.s("启用", "enabled");
            case QUARANTINED: return L.s("已隔离", "quarantined");
            case ARCHIVED:    return L.s("已归档", "archived");
            case IMPORTING:   return L.s("导入中", "importing");
            default:          return L.s("缺失", "missing");
        }
    }

    public String qualityLabel() {
        switch (quality) {
            case CLEAN:   return L.s("干净", "clean");
            case PARTIAL: return L.s("部分可用", "partial");
            case BAD:     return L.s("差", "bad");
            default:      return L.s("未审计", "unaudited");
        }
    }

    public String provenanceLabel() {
        switch (provenance) {
            case VERIFIED:           return L.s("来源可证", "verified");
            case PARTIALLY_VERIFIED: return L.s("部分可证", "partially verified");
            case SELF_MADE:          return L.s("本项目自制", "self-made");
            default:                 return L.s("来源不明", "unknown source");
        }
    }

    /** 三个维度压成一行徽标，用于列表副行。 */
    public String badge() {
        StringBuilder sb = new StringBuilder(lifecycleLabel());
        if (quality != Quality.CLEAN && quality != Quality.UNKNOWN) {
            sb.append(" · ").append(qualityLabel());
        }
        if (provenance != Provenance.VERIFIED && provenance != Provenance.SELF_MADE) {
            sb.append(" · ").append(provenanceLabel());
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "AssetMeta{" + lifecycle + "/" + quality + "/" + provenance + '}';
    }
}
