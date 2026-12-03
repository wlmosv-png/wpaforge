package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资产生命周期与迁移记录存储（2026-12-05 阶段 C）。
 *
 * <h3>为什么需要持久化</h3>
 * 阶段 B 的 {@link AssetMeta} 对内置表是静态映射（写在 {@code BuiltinDicts} 里），
 * 但用户导入的字典、用户对内置表的操作（停用/归档/恢复）必须**记住**。
 * 否则重启后：
 * <ul>
 *   <li>用户停用的字典又变回可用；</li>
 *   <li>用户恢复的归档资产又被当成归档；</li>
 *   <li>迁移记录丢失，出问题时无法追溯。</li>
 * </ul>
 *
 * <h3>存储格式</h3>
 * <pre>
 *   # 注释行
 *   L &lt;assetId&gt; &lt;lifecycle&gt; &lt;quality&gt; &lt;provenance&gt; &lt;updatedAt&gt; &lt;note&gt;
 *   M &lt;assetId&gt; &lt;fromPath&gt; &lt;toPath&gt; &lt;beforeSha&gt; &lt;afterSha&gt; &lt;at&gt; &lt;result&gt;
 * </pre>
 * <ul>
 *   <li>{@code L} = 生命周期记录（每个 assetId 一条，后写覆盖先写）；</li>
 *   <li>{@code M} = 迁移记录（追加，永不覆盖，用于审计与回滚）；</li>
 * </ul>
 *
 * <h3>安全</h3>
 * <p>所有写入走 {@link AtomicFileOp}：写 tmp → fsync → 原子替换。
 * 失败时**原文件保持不变**，不会出现半截记录。
 *
 * <p>纯 IO，无 Android 依赖，可在 JVM 完整测试。
 */
public final class AssetStore {

    private static final String FILE_NAME = "dict-assets.v1";
    private static final String HDR_LIFE = "L";
    private static final String HDR_MIGR = "M";

    /** 一条生命周期记录。 */
    public static final class LifeRecord {
        public final AssetId id;
        public final AssetMeta.Lifecycle lifecycle;
        public final AssetMeta.Quality quality;
        public final AssetMeta.Provenance provenance;
        public final long updatedAt;
        public final String note;

        LifeRecord(AssetId id, AssetMeta.Lifecycle lc, AssetMeta.Quality q,
                   AssetMeta.Provenance p, long at, String note) {
            this.id = id;
            this.lifecycle = lc;
            this.quality = q;
            this.provenance = p;
            this.updatedAt = at;
            this.note = note == null ? "" : note;
        }

        public AssetMeta toMeta() {
            return new AssetMeta(lifecycle, quality, provenance, note, note, "", "");
        }
    }

    /** 一条迁移记录。**追加型，永不覆盖。** */
    public static final class MigrationRecord {
        public final AssetId id;
        public final String fromPath;
        public final String toPath;
        public final String beforeSha;
        public final String afterSha;
        public final long at;
        /** OK / FAILED / ROLLED_BACK */
        public final String result;

        MigrationRecord(AssetId id, String from, String to, String beforeSha,
                        String afterSha, long at, String result) {
            this.id = id;
            this.fromPath = from == null ? "" : from;
            this.toPath = to == null ? "" : to;
            this.beforeSha = beforeSha == null ? "" : beforeSha;
            this.afterSha = afterSha == null ? "" : afterSha;
            this.at = at;
            this.result = result == null ? "" : result;
        }

        /** 哈希是否一致（迁移无损的判据）。 */
        public boolean hashPreserved() {
            return !beforeSha.isEmpty() && beforeSha.equals(afterSha);
        }
    }

    /** 内存模型：assetId → 最新生命周期记录 */
    private final Map<String, LifeRecord> life = new LinkedHashMap<>();
    /** 迁移记录（追加序） */
    private final List<MigrationRecord> migrations = new ArrayList<>();

    // ---------------------------------------------------------------- 读取

    public static File fileFor(File dir) {
        return new File(dir, FILE_NAME);
    }

    public static AssetStore load(File f) {
        AssetStore s = new AssetStore();
        if (f == null || !f.isFile()) return s;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                String[] p = t.split("\t", -1);
                if (p.length < 2) continue;
                if (HDR_LIFE.equals(p[0]) && p.length >= 6) {
                    AssetId id = AssetId.parse(p[1]);
                    if (id == null) continue;
                    AssetMeta.Lifecycle lc = parseLifecycle(p[2]);
                    AssetMeta.Quality q = parseQuality(p[3]);
                    AssetMeta.Provenance pv = parseProvenance(p[4]);
                    long at = parseLong(p[5]);
                    String note = p.length >= 7 ? p[6] : "";
                    // 后写覆盖先写
                    s.life.put(id.value, new LifeRecord(id, lc, q, pv, at, note));
                } else if (HDR_MIGR.equals(p[0]) && p.length >= 8) {
                    AssetId id = AssetId.parse(p[1]);
                    if (id == null) continue;
                    s.migrations.add(new MigrationRecord(id, p[2], p[3], p[4], p[5],
                            parseLong(p[6]), p[7]));
                }
            }
        } catch (Exception ignored) {
        }
        return s;
    }

    // ---------------------------------------------------------------- 写入

    /** 记录一次生命周期变更（同一 assetId 后写覆盖先写）。 */
    public void setLifecycle(AssetId id, AssetMeta.Lifecycle lc,
                             AssetMeta.Quality q, AssetMeta.Provenance p, String note) {
        if (id == null) return;
        life.put(id.value, new LifeRecord(id, lc, q, p, System.currentTimeMillis(), note));
    }

    /** 追加一条迁移记录（永不覆盖）。 */
    public void addMigration(MigrationRecord m) {
        if (m != null) migrations.add(m);
    }

    /** 原子落盘。返回 true = 成功；false = 失败（**原文件保持不变**）。 */
    public boolean save(File f) {
        if (f == null) return false;
        final StringBuilder sb = new StringBuilder();
        sb.append("# WPAForge dict asset store v1\n");
        sb.append("# L <assetId> <lifecycle> <quality> <provenance> <at> <note>\n");
        sb.append("# M <assetId> <from> <to> <beforeSha> <afterSha> <at> <result>\n");
        for (LifeRecord r : life.values()) {
            sb.append(HDR_LIFE).append('\t')
                    .append(r.id.value).append('\t')
                    .append(r.lifecycle.name()).append('\t')
                    .append(r.quality.name()).append('\t')
                    .append(r.provenance.name()).append('\t')
                    .append(r.updatedAt).append('\t')
                    .append(esc(r.note)).append('\n');
        }
        for (MigrationRecord m : migrations) {
            sb.append(HDR_MIGR).append('\t')
                    .append(m.id.value).append('\t')
                    .append(esc(m.fromPath)).append('\t')
                    .append(esc(m.toPath)).append('\t')
                    .append(m.beforeSha).append('\t')
                    .append(m.afterSha).append('\t')
                    .append(m.at).append('\t')
                    .append(m.result).append('\n');
        }
        AtomicFileOp.Result r = AtomicFileOp.writeAtomic(f, stream -> {
            java.io.BufferedWriter w = new java.io.BufferedWriter(
                    new java.io.OutputStreamWriter(stream, StandardCharsets.UTF_8));
            w.write(sb.toString());
            w.flush();
        }, AtomicFileOp.nonEmpty());
        return r.ok();
    }

    // ---------------------------------------------------------------- 查询

    /** 取某资产的生命周期记录；没有返回 null（调用方回退到静态默认）。 */
    public LifeRecord get(AssetId id) {
        return id == null ? null : life.get(id.value);
    }

    /** 全部生命周期记录（界面「数据集中心」用）。 */
    public List<LifeRecord> allLife() {
        return new ArrayList<>(life.values());
    }

    /** 全部迁移记录（审计页用）。 */
    public List<MigrationRecord> allMigrations() {
        return new ArrayList<>(migrations);
    }

    /** 某资产的迁移历史。 */
    public List<MigrationRecord> migrationsOf(AssetId id) {
        List<MigrationRecord> out = new ArrayList<>();
        if (id == null) return out;
        for (MigrationRecord m : migrations) if (m.id.sameAsset(id)) out.add(m);
        return out;
    }

    /** 解析出「生效的元数据」：优先用持久化记录，回退到内置默认。 */
    public AssetMeta effectiveMeta(AssetId id, AssetMeta fallback) {
        LifeRecord r = get(id);
        if (r == null) return fallback;
        AssetMeta base = r.toMeta();
        /* 质量与来源：持久化里如果是 UNKNOWN，说明用户只是改了生命周期，
         * 不该把审计结论也覆盖成 UNKNOWN —— 用 fallback 的质量与来源。 */
        AssetMeta.Quality q = base.quality == AssetMeta.Quality.UNKNOWN
                && fallback != null ? fallback.quality : base.quality;
        AssetMeta.Provenance p = base.provenance == AssetMeta.Provenance.UNKNOWN
                && fallback != null ? fallback.provenance : base.provenance;
        return new AssetMeta(base.lifecycle, q, p,
                base.qualityNoteZh, base.qualityNoteEn,
                base.provenanceNoteZh, base.provenanceNoteEn);
    }

    // ---------------------------------------------------------------- 工具

    private static String esc(String s) {
        return s == null ? "" : s.replace("\t", " ").replace("\n", " ");
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static AssetMeta.Lifecycle parseLifecycle(String s) {
        try {
            return AssetMeta.Lifecycle.valueOf(s.trim());
        } catch (Exception e) {
            return AssetMeta.Lifecycle.MISSING;
        }
    }

    private static AssetMeta.Quality parseQuality(String s) {
        try {
            return AssetMeta.Quality.valueOf(s.trim());
        } catch (Exception e) {
            return AssetMeta.Quality.UNKNOWN;
        }
    }

    private static AssetMeta.Provenance parseProvenance(String s) {
        try {
            return AssetMeta.Provenance.valueOf(s.trim());
        } catch (Exception e) {
            return AssetMeta.Provenance.UNKNOWN;
        }
    }
}
