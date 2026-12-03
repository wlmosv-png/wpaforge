package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * 生命周期与迁移测试（2026-12-05 阶段 C）。
 *
 * <p>钉住三件任务书硬要求：
 * <ol>
 *   <li>迁移必须有备份、前后哈希、失败回滚；</li>
 *   <li>目标已存在时**绝不覆盖**；</li>
 *   <li>任何失败都不能损失原文件。</li>
 * </ol>
 */
public final class AssetLifecycleTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) pass++;
        else {
            fail++;
            System.out.println("  FAIL " + name + (detail.isEmpty() ? "" : "  → " + detail));
        }
    }

    private static void eq(String name, Object want, Object got) {
        boolean same = (want == null) ? (got == null) : want.equals(got);
        ok(name, same, "期望 " + want + "，实际 " + got);
    }

    private static File tmpDir(String name) {
        File d = new File(System.getProperty("java.io.tmpdir"), name);
        if (d.exists()) {
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) deleteRec(f);
        }
        d.mkdirs();
        return d;
    }

    private static void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File c : fs) deleteRec(c);
        }
        f.delete();
    }

    private static File write(File dir, String name, String content) {
        File f = new File(dir, name);
        try (OutputStreamWriter w = new OutputStreamWriter(
                new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(content);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return f;
    }

    public static void main(String[] a) {
        System.out.println("== 1. 生命周期持久化 ==");
        {
            File dir = tmpDir("wpf-lifecycle");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);

            AssetId id = AssetId.builtin("alnum.txt", false);
            eq("初始无记录", null, store.get(id));

            AssetLifecycle.Result r = AssetLifecycle.setLifecycle(store, storeFile, id,
                    AssetMeta.Lifecycle.QUARANTINED, AssetMeta.Quality.BAD,
                    AssetMeta.Provenance.UNKNOWN, "78.8% 词典");
            ok("设置成功", r.ok, r.message);

            // 重新加载验证持久化
            AssetStore reloaded = AssetStore.load(storeFile);
            AssetStore.LifeRecord lr = reloaded.get(id);
            ok("重载后有记录", lr != null, "");
            if (lr != null) {
                eq("生命周期持久化", AssetMeta.Lifecycle.QUARANTINED, lr.lifecycle);
                eq("质量持久化", AssetMeta.Quality.BAD, lr.quality);
                eq("来源持久化", AssetMeta.Provenance.UNKNOWN, lr.provenance);
                eq("note 持久化", "78.8% 词典", lr.note);
            }
        }

        System.out.println("== 2. 后写覆盖先写 ==");
        {
            File dir = tmpDir("wpf-lifecycle2");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);
            AssetId id = AssetId.builtin("weak.txt", false);

            AssetLifecycle.setLifecycle(store, storeFile, id,
                    AssetMeta.Lifecycle.ENABLED, AssetMeta.Quality.PARTIAL,
                    AssetMeta.Provenance.UNKNOWN, "第一次");
            AssetLifecycle.setLifecycle(store, storeFile, id,
                    AssetMeta.Lifecycle.ARCHIVED, AssetMeta.Quality.PARTIAL,
                    AssetMeta.Provenance.UNKNOWN, "第二次");

            AssetStore re = AssetStore.load(storeFile);
            eq("后写生效", AssetMeta.Lifecycle.ARCHIVED, re.get(id).lifecycle);
            eq("note 是后写的", "第二次", re.get(id).note);
            eq("只有一条记录", 1, re.allLife().size());
        }

        System.out.println("== 3. 迁移成功（前后哈希一致）==");
        {
            File dir = tmpDir("wpf-migrate");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);

            File src = write(dir, "old.txt", "12345678\nabcdefgh\n");
            File dst = new File(dir, "new.txt");
            String before = AssetLifecycle.sha256(src);

            AssetLifecycle.Result r = AssetLifecycle.migrate(store, storeFile,
                    AssetId.user(before), src, dst);
            ok("迁移成功", r.ok, r.message);
            ok("源已删除", !src.exists(), "");
            ok("目标存在", dst.exists(), "");
            eq("目标哈希 == 源哈希", before, AssetLifecycle.sha256(dst));
            ok("迁移记录非空", r.migration != null, "");
            if (r.migration != null) {
                ok("记录 hashPreserved", r.migration.hashPreserved(), "");
                eq("记录 result", "OK", r.migration.result);
            }
            // 备份存在
            File backup = new File(DictTrash.trashDir(dir), "old.txt.premigrate");
            ok("回收站有备份", backup.isFile(), backup.getAbsolutePath());
            eq("备份内容与源一致", before, AssetLifecycle.sha256(backup));
        }

        System.out.println("== 4. 目标已存在 → 拒绝，不覆盖 ==");
        {
            File dir = tmpDir("wpf-migrate2");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);

            File src = write(dir, "a.txt", "12345678\n");
            File dst = write(dir, "b.txt", "zzzzzzzz\n");   // 已存在，内容不同
            String dstHash = AssetLifecycle.sha256(dst);

            AssetLifecycle.Result r = AssetLifecycle.migrate(store, storeFile,
                    AssetId.user(AssetLifecycle.sha256(src)), src, dst);
            ok("拒绝迁移", !r.ok, r.message);
            ok("源仍在", src.exists(), "");
            eq("目标未被覆盖", dstHash, AssetLifecycle.sha256(dst));
        }

        System.out.println("== 5. 源缺失 → 失败，无副作用 ==");
        {
            File dir = tmpDir("wpf-migrate3");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);
            File src = new File(dir, "nope.txt");
            File dst = new File(dir, "out.txt");

            AssetLifecycle.Result r = AssetLifecycle.migrate(store, storeFile,
                    AssetId.user("0".repeat(64)), src, dst);
            ok("失败", !r.ok, r.message);
            ok("目标未创建", !dst.exists(), "");
        }

        System.out.println("== 6. 重复识别（按内容哈希，不看文件名）==");
        {
            File dir = tmpDir("wpf-dup");
            File f1 = write(dir, "one.txt", "12345678\nabcdefgh\n");
            File f2 = write(dir, "two.txt", "12345678\nabcdefgh\n");  // 同内容不同名
            File f3 = write(dir, "three.txt", "99999999\n");

            ok("同内容不同名判为重复", AssetLifecycle.isDuplicate(f1, f2), "");
            ok("不同内容不重复", !AssetLifecycle.isDuplicate(f1, f3), "");
            ok("自己与自己不重复（同路径）", !AssetLifecycle.isDuplicate(f1, f1), "");
        }

        System.out.println("== 7. 恢复：重名加后缀，绝不覆盖 ==");
        {
            File dir = tmpDir("wpf-restore");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);
            File trash = DictTrash.trashDir(dir);
            trash.mkdirs();

            // 主目录已有一份同名文件
            File existing = write(dir, "dict.txt", "existing\n");
            String existingHash = AssetLifecycle.sha256(existing);
            // 回收站里有一份待恢复
            File trashed = write(trash, "dict.txt", "12345678\nabcdefgh\n");

            AssetLifecycle.Result r = AssetLifecycle.restore(store, storeFile, dir, trashed);
            ok("恢复成功", r.ok, r.message);
            ok("原有文件未被覆盖", existing.exists(), "");
            eq("原有内容不变", existingHash, AssetLifecycle.sha256(existing));
            File restored = new File(dir, "dict-恢复.txt");
            ok("恢复出 -恢复 后缀", restored.isFile(), restored.getAbsolutePath());
        }

        System.out.println("== 8. 迁移记录可查询 ==");
        {
            File dir = tmpDir("wpf-migrate4");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);
            File src = write(dir, "x.txt", "12345678\n");
            String h = AssetLifecycle.sha256(src);
            AssetId id = AssetId.user(h);
            AssetLifecycle.migrate(store, storeFile, id, src, new File(dir, "y.txt"));

            AssetStore re = AssetStore.load(storeFile);
            ok("重载后有迁移记录", re.allMigrations().size() == 1,
                    "" + re.allMigrations().size());
            ok("按 ID 查得到", re.migrationsOf(id).size() == 1,
                    "" + re.migrationsOf(id).size());
            if (!re.migrationsOf(id).isEmpty()) {
                AssetStore.MigrationRecord m = re.migrationsOf(id).get(0);
                ok("记录 hashPreserved", m.hashPreserved(), "");
            }
        }

        System.out.println("== 9. effectiveMeta：生命周期用持久化，质量回退到默认 ==");
        {
            File dir = tmpDir("wpf-eff");
            File storeFile = AssetStore.fileFor(dir);
            AssetStore store = AssetStore.load(storeFile);
            AssetId id = AssetId.builtin("wpa_top4800.txt", false);

            // 只改生命周期，质量/来源留 UNKNOWN
            AssetLifecycle.setLifecycle(store, storeFile, id,
                    AssetMeta.Lifecycle.ARCHIVED, AssetMeta.Quality.UNKNOWN,
                    AssetMeta.Provenance.UNKNOWN, "用户停用");

            AssetMeta fallback = new AssetMeta(AssetMeta.Lifecycle.ENABLED,
                    AssetMeta.Quality.PARTIAL, AssetMeta.Provenance.PARTIALLY_VERIFIED,
                    "", "", "", "");
            AssetMeta eff = AssetStore.load(storeFile).effectiveMeta(id, fallback);
            eq("生命周期用持久化", AssetMeta.Lifecycle.ARCHIVED, eff.lifecycle);
            eq("质量回退到默认", AssetMeta.Quality.PARTIAL, eff.quality);
            eq("来源回退到默认", AssetMeta.Provenance.PARTIALLY_VERIFIED, eff.provenance);
        }

        System.out.println();
        System.out.println("=== 生命周期测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
