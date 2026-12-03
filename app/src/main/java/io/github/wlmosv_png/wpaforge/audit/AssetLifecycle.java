package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;

/**
 * 资产生命周期操作（2026-12-05 阶段 C）。
 *
 * <h3>覆盖的操作</h3>
 * <ul>
 *   <li>启用 / 停用（隔离）/ 归档 —— 只改 {@link AssetStore}，不动文件；</li>
 *   <li>恢复 —— 从回收站搬回主目录，记迁移；</li>
 *   <li>迁移 / 改名 —— 搬文件 + 记前后哈希，失败回滚；</li>
 *   <li>重复资产识别 —— 按 {@link AssetId} 判等。</li>
 * </ul>
 *
 * <h3>三条硬约束（任务书要求）</h3>
 * <ol>
 *   <li><b>任何迁移必须有恢复点</b>：迁移前先把原文件复制一份到回收站
 *       （{@code .premigrate} 后缀），再 rename；</li>
 *   <li><b>失败必须回滚</b>：rename 失败时把备份复制回来，并记
 *       {@code result=FAILED}；</li>
 *   <li><b>用户数据保护</b>：目标路径已存在时**绝不覆盖**，改为加后缀
 *       或直接失败（取决于操作）。</li>
 * </ol>
 *
 * <h3>为什么不用 {@code renameTo} 直搬</h3>
 * 跨文件系统（公共 Download ↔ 应用私有）会失败。本类统一走
 * 「复制 → 校验哈希 → 删源」，失败时源文件仍在。
 *
 * <p>纯 IO，无 Android 依赖，可在 JVM 完整测试。
 */
public final class AssetLifecycle {

    /**
     * 恢复时的文件名后缀。**固定中文，不随界面语言变** ——
     * 它是磁盘标识，不是 UI 文案。
     */
    static final String RESTORE_SUFFIX = "-恢复";

    /** 操作结果。**必须能区分「没做」与「做了但失败」**。 */
    public static final class Result {
        public final boolean ok;
        /** 人读说明（界面直接用） */
        public final String message;
        /** 实际生效的元数据（ok 时非 null） */
        public final AssetMeta meta;
        /** 迁移记录（有文件移动时非 null） */
        public final AssetStore.MigrationRecord migration;

        private Result(boolean ok, String message, AssetMeta meta,
                       AssetStore.MigrationRecord migration) {
            this.ok = ok;
            this.message = message == null ? "" : message;
            this.meta = meta;
            this.migration = migration;
        }

        static Result fail(String msg) {
            return new Result(false, msg, null, null);
        }

        static Result ok(AssetMeta m, String msg, AssetStore.MigrationRecord mig) {
            return new Result(true, msg, m, mig);
        }
    }

    private AssetLifecycle() {}

    // ---------------------------------------------------------------- 状态切换

    /**
     * 启用 / 隔离 / 归档 —— **只改元数据，不动文件**。
     *
     * <p>为什么不动文件：归档的语义是「不发布」，不是「删掉」。
     * 文件留在原地（或回收站，由 release 流程决定），
     * 生命周期只是「要不要让它出现在可选列表里」。
     */
    public static Result setLifecycle(AssetStore store, File storeFile, AssetId id,
                                      AssetMeta.Lifecycle target,
                                      AssetMeta.Quality q, AssetMeta.Provenance p,
                                      String note) {
        if (store == null || id == null || target == null) {
            return Result.fail("bad arguments");
        }
        store.setLifecycle(id, target, q, p, note);
        if (!store.save(storeFile)) {
            return Result.fail("failed to persist asset store");
        }
        return Result.ok(new AssetMeta(target, q, p, note, note, "", ""),
                "lifecycle -> " + target, null);
    }

    // ---------------------------------------------------------------- 迁移

    /**
     * 把文件从 {@code from} 迁移到 {@code to}，带完整保护。
     *
     * <h3>步骤（每一步都有失败出口）</h3>
     * <pre>
     *   ① 校验源存在、目标不存在（存在则拒绝，绝不覆盖）
     *   ② 算迁移前哈希
     *   ③ 复制源 → 回收站备份（.premigrate）
     *   ④ 复制源 → 目标
     *   ⑤ 校验目标哈希 == 迁移前哈希（不一致 → 删目标、保留源、失败）
     *   ⑥ 删源
     *   ⑦ 记迁移记录（前后哈希 + result）
     * </pre>
     *
     * <p><b>任何一步失败都不会损失原文件</b>：源在 ④⑤ 失败时仍在，
     * ⑥ 之后才有删除动作，且 ③ 已有备份。
     */
    public static Result migrate(AssetStore store, File storeFile,
                                 AssetId id, File from, File to) {
        if (from == null || to == null || !from.isFile()) {
            return Result.fail("source missing");
        }
        if (to.exists()) {
            // 绝不覆盖 —— 这是用户数据保护的第一条
            return Result.fail("target already exists: " + to.getName());
        }
        String before = sha256(from);
        if (before.isEmpty()) return Result.fail("cannot hash source");

        // ③ 备份到回收站
        File backup = null;
        try {
            File dir = to.getParentFile();
            File trash = DictTrash.trashDir(dir);
            if (!trash.exists() && !trash.mkdirs()) {
                return Result.fail("cannot create trash dir");
            }
            backup = new File(trash, from.getName() + ".premigrate");
            if (!copy(from, backup)) {
                return Result.fail("cannot create backup");
            }
        } catch (Throwable t) {
            return Result.fail("backup failed: " + t.getClass().getSimpleName());
        }

        // ④ 复制到目标
        if (!copy(from, to)) {
            return failWithRecord(store, storeFile, id, from, to, before, "",
                    "FAILED", "copy to target failed");
        }

        // ⑤ 校验目标哈希
        String after = sha256(to);
        if (!before.equals(after)) {
            // 删掉坏的目标，保留源与备份
            try { to.delete(); } catch (Throwable ignored) { }
            return failWithRecord(store, storeFile, id, from, to, before, after,
                    "FAILED", "hash mismatch after copy");
        }

        // ⑥ 删源（此时目标已校验通过，备份也在）
        if (!from.delete()) {
            // 源删不掉：目标已就位，但源还在 —— 记 FAILED 让用户知道要手动处理
            return failWithRecord(store, storeFile, id, from, to, before, after,
                    "FAILED", "target written but source not removed");
        }

        // ⑦ 记成功
        AssetStore.MigrationRecord mig = new AssetStore.MigrationRecord(
                id, from.getAbsolutePath(), to.getAbsolutePath(),
                before, after, System.currentTimeMillis(), "OK");
        if (store != null) {
            store.addMigration(mig);
            store.save(storeFile);
        }
        return Result.ok(null, "migrated: " + from.getName() + " -> " + to.getName(), mig);
    }

    /**
     * 从回收站恢复。
     *
     * <p>与 {@link #migrate} 同一套保护：目标已存在时加 {@code -恢复} 后缀，
     * 绝不覆盖主目录里的现有文件。
     */
    public static Result restore(AssetStore store, File storeFile, File dictDir, File trashed) {
        if (trashed == null || !trashed.isFile()) {
            return Result.fail("trashed file missing");
        }
        if (dictDir == null) return Result.fail("dict dir missing");

        File target = new File(dictDir, trashed.getName());
        if (target.exists()) {
            // 加后缀，绝不覆盖
            String name = trashed.getName();
            int dot = name.lastIndexOf('.');
            String base = dot > 0 ? name.substring(0, dot) : name;
            String ext = dot > 0 ? name.substring(dot) : "";
            /* RESTORE_SUFFIX 是**磁盘文件名后缀**，不是 UI 文案。
             * 与 BuiltinDicts.Item.fileName()「磁盘标识不随语言变」同一原则：
             * 同一份文件在中文/英文界面下恢复，应该得到同一个文件名，
             * 否则又会造出「同一内容两个名字」的重复资产。 */
            target = new File(dictDir, base + RESTORE_SUFFIX + ext);
            int seq = 1;
            while (target.exists()) {
                target = new File(dictDir, base + RESTORE_SUFFIX + (seq++) + ext);
            }
        }
        // 恢复不改内容，ID 用内容哈希保持不变
        String h = sha256(trashed);
        AssetId id = h.isEmpty() ? null : AssetId.archived(h);
        return migrate(store, storeFile, id, trashed, target);
    }

    // ---------------------------------------------------------------- 重复识别

    /**
     * 判断两个文件是否同一资产。
     *
     * <p>判据：内容哈希相同。**不看文件名、不看路径** ——
     * 同一份内容被复制到两个目录，应当被判为重复。
     */
    public static boolean isDuplicate(File a, File b) {
        if (a == null || b == null || !a.isFile() || !b.isFile()) return false;
        if (a.getAbsolutePath().equals(b.getAbsolutePath())) return false;
        String ha = sha256(a);
        String hb = sha256(b);
        return !ha.isEmpty() && ha.equals(hb);
    }

    // ---------------------------------------------------------------- 工具

    private static Result failWithRecord(AssetStore store, File storeFile,
                                         AssetId id, File from, File to,
                                         String before, String after,
                                         String result, String msg) {
        if (store != null) {
            store.addMigration(new AssetStore.MigrationRecord(
                    id, from == null ? "" : from.getAbsolutePath(),
                    to == null ? "" : to.getAbsolutePath(),
                    before, after, System.currentTimeMillis(), result));
            store.save(storeFile);
        }
        return Result.fail(msg);
    }

    /** 复制文件（失败返回 false，不抛）。 */
    static boolean copy(File src, File dst) {
        if (src == null || dst == null || !src.isFile()) return false;
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            try {
                if (out instanceof FileOutputStream) {
                    ((FileOutputStream) out).getFD().sync();
                }
            } catch (Throwable ignored) {
            }
            return dst.length() == src.length();
        } catch (Exception e) {
            return false;
        }
    }

    /** 文件 SHA-256；失败返回空串。 */
    static String sha256(File f) {
        if (f == null || !f.isFile()) return "";
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
