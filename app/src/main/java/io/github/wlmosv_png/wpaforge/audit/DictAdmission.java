package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;

/**
 * 字典**准入判定**（2026-12-05，P0 整改 F-02）。
 *
 * <h3>为什么需要它</h3>
 * 审计实测：{@code AssetMeta.usable()} 全仓 grep 后确认
 * **只被测试和统计分支引用，没有任何执行路径调用它**。
 * 于是：
 * <ul>
 *   <li>{@code MainActivity.showDictPicker} 用 {@code DictStore.scanBoth} 列出全部条目，
 *       不过滤状态 → 03（78.8% 是英文词典词）照样出现在「选择字典」里；</li>
 *   <li>{@code loadDictFile} 直接 {@code DictStore.load}，无状态检查；</li>
 *   <li>{@code CrackService.executeTask} 直接按 {@code task.dictPath} 读盘。</li>
 * </ul>
 * 结论：{@code QUARANTINED} / {@code ARCHIVED} 只是列表里的一行小字，
 * **不阻断任何执行路径**。这是「修了 UI 没修行为」。
 *
 * <h3>设计原则</h3>
 * <ol>
 *   <li><b>单一语义</b>：能不能执行只由 {@link #check} 回答，别处不许再写判断；</li>
 *   <li><b>不可绕过</b>：UI 过滤只是「提前告知」，加载与执行前必须各再查一次；</li>
 *   <li><b>不静默回退</b>：拒绝时给明确原因，绝不悄悄换成别的字典；</li>
 *   <li><b>空内容也算不准入</b>：{@code validRecordCount == 0} 的字典
 *       跑起来是 0 条，与「不可用」等价（F-03 的 94 模板就是这种）；</li>
 *   <li><b>不依赖 Android Context</b>：{@link AssetStore} 与 {@link File} 都可注入，
 *       桌面单测能直接跑。</li>
 * </ol>
 *
 * <h3>调用点（全部必须走这里）</h3>
 * <table>
 *   <tr><th>位置</th><th>做什么</th></tr>
 *   <tr><td>{@code MainActivity.showDictPicker}</td><td>列表阶段过滤 + 拒绝项不展示为可选</td></tr>
 *   <tr><td>{@code MainActivity.loadDictFile}</td><td>加载阶段再验一次</td></tr>
 *   <tr><td>{@code MainActivity.startConnect}</td><td>入队前再验一次</td></tr>
 *   <tr><td>{@code CrackService.executeTask}</td><td>执行前再验一次（服务是权威）</td></tr>
 * </table>
 */
public final class DictAdmission {

    private DictAdmission() {}

    /**
     * 准入结论。
     *
     * <p>{@code allowed=false} 时调用方**必须**拒绝加载/执行，
     * 并把这句原因原样显示给用户 —— 不许静默换成别的字典。
     *
     * <p>理由在构造时就按当前语言定好（{@code L.s} 调用点集中在本类），
     * 调用方直接读 {@link #reason}，不需要再关心双语。
     */
    public static final class Decision {
        /** 是否允许作为可执行字典。 */
        public final boolean allowed;
        /** 判定所依据的生命周期（可能来自持久化覆盖）。 */
        public final AssetMeta.Lifecycle lifecycle;
        /** 拒绝原因（已按当前语言解析）。allowed=true 时为空串。 */
        public final String reason;
        /** 实际可执行条数（0 也构成拒绝理由）。 */
        public final int validRecords;

        Decision(boolean allowed, AssetMeta.Lifecycle lifecycle,
                 String reason, int validRecords) {
            this.allowed = allowed;
            this.lifecycle = lifecycle;
            this.reason = reason == null ? "" : reason;
            this.validRecords = validRecords;
        }

        @Override
        public String toString() {
            return "Decision{" + (allowed ? "ALLOW" : "DENY")
                    + " lifecycle=" + lifecycle + " valid=" + validRecords
                    + (allowed ? "" : " reason=" + reason) + '}';
        }
    }

    /**
     * 按文件 + 已知元数据 + 已算好的计数判定。
     *
     * <p>这是**唯一**的判定实现，其余重载都收敛到这里。
     *
     * @param file  字典文件（可为 null）
     * @param meta  该资产的有效元数据（可为 null → 视为缺失）
     * @param count 该文件的计数（可为 null → 现算；传 null 会读盘一次）
     */
    public static Decision check(File file, AssetMeta meta, DictCount count) {
        if (file == null || !file.isFile() || file.length() <= 0) {
            return new Decision(false, AssetMeta.Lifecycle.MISSING,
                    io.github.wlmosv_png.wpaforge.L.s(
                            "字典文件不存在或为空",
                            "dictionary file is missing or empty"), 0);
        }
        AssetMeta m = meta == null ? AssetMeta.of(AssetMeta.Lifecycle.MISSING) : meta;
        DictCount c = count == null ? DictCount.of(file, DictStore.detectRule(file)) : count;
        int valid = c.validRecordCount;

        switch (m.lifecycle) {
            case QUARANTINED:
                return new Decision(false, m.lifecycle,
                        io.github.wlmosv_png.wpaforge.L.s(
                                "该字典已隔离：内容与名称不符，不作为可执行字典。"
                                        + "如需使用，请到「字典管理」重新启用。",
                                "This dictionary is quarantined: its content does not match "
                                        + "its name. Re-enable it in Dictionary management "
                                        + "if you really need it."), valid);
            case ARCHIVED:
                return new Decision(false, m.lifecycle,
                        io.github.wlmosv_png.wpaforge.L.s(
                                "该字典已归档（文件在回收站）。"
                                        + "请先在「字典管理 → 回收站」恢复。",
                                "This dictionary is archived (file is in the trash). "
                                        + "Restore it from Dictionary management first."), valid);
            case IMPORTING:
                return new Decision(false, m.lifecycle,
                        io.github.wlmosv_png.wpaforge.L.s(
                                "该字典正在导入，尚未完成校验。",
                                "This dictionary is still being imported and has not been "
                                        + "validated."), valid);
            case MISSING:
                return new Decision(false, m.lifecycle,
                        io.github.wlmosv_png.wpaforge.L.s(
                                "该字典记录存在但文件已不在。",
                                "The record exists but the file is gone."), valid);
            case ENABLED:
            default:
                break;
        }

        if (valid <= 0) {
            /* 空内容也算不准入（F-03）。
             *
             * 94 规则-本地号段模板 前缀为空 → 展开 0 条 → 状态却是 ACTIVE。
             * 用户选中它，任务会「加载 0 条 → 候选为空 → 跳过」，
             * 表现像程序坏了。这里把它拦在准入层，并说明原因。
             */
            return new Decision(false, m.lifecycle, c.isRule
                    ? io.github.wlmosv_png.wpaforge.L.s(
                            "该规则展开后没有可执行条目（前缀可能没填）。",
                            "This rule expands to nothing usable "
                                    + "(the prefix may be empty).")
                    : io.github.wlmosv_png.wpaforge.L.s(
                            "该字典没有任何通过校验的条目。",
                            "This dictionary has no entry that passes validation."), 0);
        }
        return new Decision(true, m.lifecycle, "", valid);
    }

    /**
     * 按文件 + 资产身份 + 持久化覆盖判定。
     *
     * <p>生命周期以 {@link AssetStore} 的持久化记录为**权威**（用户可能
     * 手动停用过某本），{@code fallback} 只在无记录时使用。
     *
     * @param store 资产状态库，可为 null（此时只用 fallback）
     */
    public static Decision check(File file, AssetId id, AssetMeta fallback, AssetStore store) {
        AssetMeta meta = fallback;
        if (id != null && store != null) {
            meta = store.effectiveMeta(id, fallback);
        }
        return check(file, meta, null);
    }

    /**
     * 按 {@link DictStore.Entry} 判定 —— UI 层最常用的入口。
     *
     * @param store 资产状态库，可为 null
     */
    public static Decision check(DictStore.Entry e, AssetStore store) {
        if (e == null) {
            return new Decision(false, AssetMeta.Lifecycle.MISSING,
                    io.github.wlmosv_png.wpaforge.L.s(
                            "没有选择字典", "no dictionary selected"), 0);
        }
        return check(e.file, e.assetId(), e.meta(), store);
    }

    /**
     * 名字级判定 —— 给「服务端只拿到 dictName + dictPath」的场景用。
     *
     * <p>服务进程通常拿不到 UI 层的 {@link DictStore.Entry}，
     * 但内置表的状态可以从 {@link BuiltinDicts#find(String)} 直接查到。
     *
     * <h3>2026-12-05 全系统审计 A-01 修复</h3>
     * 旧实现里非内置字典的 {@code id} 恒为 null，于是：
     * <pre>
     *   用户在字典管理页停用一本自备字典
     *     → UI 侧写入 AssetStore（id = user:&lt;sha256-16&gt;）
     *     → 服务端 checkByName 拿不到 id
     *     → check(file, null, ENABLED, store) 里 id==null 分支跳过 store
     *     → 一律 ENABLED 放行
     * </pre>
     * 用户以为已停用的字典照样整本跑完。这是隔离被绕过。
     *
     * <p>现在按 {@link DictStore.Entry#assetId()} 的同一套规则兜底：
     * 非内置 → 用**文件内容 sha256** 构造 {@code AssetId.user(...)}。
     * 只要文件没被改动，服务端算出的 id 与 UI 侧完全一致，store 就能命中。
     */
    public static Decision checkByName(String dictName, File file, AssetStore store) {
        if (file == null || !file.isFile() || file.length() <= 0) {
            return new Decision(false, AssetMeta.Lifecycle.MISSING,
                    io.github.wlmosv_png.wpaforge.L.s(
                            "字典文件不存在或为空",
                            "dictionary file is missing or empty"), 0);
        }
        AssetMeta fallback;
        AssetId id = null;
        BuiltinDicts.Item bi = BuiltinDicts.find(dictName);
        if (bi != null) {
            fallback = bi.meta;
            id = bi.assetId;
        } else {
            /* 2026-12-05（P0 改名绕过隔离）：与 DictStore.Entry.assetId() 同规则。
             *
             * 名字落空时**先按内容哈希反查内置表**，命中则沿用该内置身份 ——
             * 否则「03 副本.txt」这类改名文件会被当成全新用户字典放行。
             *
             * 为什么必须在这里也算一遍：AssetStore 里的记录键就是那个 id，
             * 服务端拿不到 Entry，只能从文件重新算。算不出来（读失败）时
             * 保持 id=null —— 宁可放行也不能因为读不了就误拦。 */
            String h = io.github.wlmosv_png.wpaforge.audit.BuiltinDicts.sha256(file);
            BuiltinDicts.Item byHash =
                    (h == null || h.length() != 64) ? null : BuiltinDicts.findByContentHash(h);
            if (byHash != null) {
                fallback = byHash.meta;
                id = byHash.assetId;
            } else {
                fallback = AssetMeta.of(AssetMeta.Lifecycle.ENABLED);
                if (h != null && h.length() >= 16) {
                    try {
                        id = AssetId.user(h);
                    } catch (IllegalArgumentException ignored) {
                        id = null;
                    }
                }
            }
        }
        return check(file, id, fallback, store);
    }
}
