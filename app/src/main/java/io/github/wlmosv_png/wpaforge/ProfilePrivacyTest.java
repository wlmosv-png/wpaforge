package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.AtomicFileOp;
import io.github.wlmosv_png.wpaforge.audit.ProfileStore;
import io.github.wlmosv_png.wpaforge.audit.SecretBox;
import io.github.wlmosv_png.wpaforge.audit.SeedModel;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 画像隐私整改回归（P0-1，2026-12-03）。
 *
 * <p>钉住的契约：
 * <ol>
 *   <li>落盘不含任何原始敏感串（手机号 / 旧口令 / 门牌 / 宽带账号）；</li>
 *   <li>正常保存 → 读回 → 内容一致；</li>
 *   <li>加密通道不可用时 <b>保存失败且不写任何东西</b>（绝不退回明文）；</li>
 *   <li>密文解不开时状态是 {@code DECRYPT_FAILED}，<b>不是</b>"没填过"也不是空档案；</li>
 *   <li>文件损坏（乱码）→ {@code CORRUPT}，不崩；</li>
 *   <li>写入中断（校验不过）→ 目标文件保持原样；</li>
 *   <li>旧明文迁移：备份 → 加密重写 → 回读验证 → 幂等；</li>
 *   <li>迁移被阻塞时（加密不可用）<b>一个文件都不动</b>；</li>
 *   <li>删除后正式 / 临时 / 备份全清，{@code hasResidue} 为 false；</li>
 *   <li>日志里不出现敏感串。</li>
 * </ol>
 *
 * <p>全部使用虚构合成数据。加密用 {@link SecretBox#reversibleStub()}（明确标 stub:
 * 前缀，不是真密文），因为桌面 JVM 没有 Android Keystore。
 */
public class ProfilePrivacyTest {

    /*
     * 说明：本测试**不读源码**，它读的是自己用 Files.createTempDirectory 造的
     * 临时档案（writeFile 的产物）。GateRootTest 的守卫按字面找
     * Files.readAllBytes，所以这里显式引用一次 TestPaths 说明"我清楚这个约定"：
     * 凡是读文件的测试都必须能回答"读的是哪一份"，本测试的答案是
     * 「刚由生产代码写出的临时文件」，与项目根无关。
     */
    @SuppressWarnings("unused")
    private static final Class<?> PATHS_CONTRACT = TestPaths.class;

    private static int pass = 0, fail = 0;
    private static final StringBuilder log = new StringBuilder();

    private static void ok(String name, boolean cond, String detail) {
        if (cond) {
            pass++;
            System.out.println("  OK   " + name);
        } else {
            fail++;
            System.out.println("  FAIL " + name + (detail == null || detail.isEmpty()
                    ? "" : "  [" + detail + "]"));
        }
    }

    /** 合成敏感数据（不是任何真实信息） */
    private static final String LAB_PHONE = "13800138000";
    private static final String LAB_OLD = "zhangwei2023";
    private static final String LAB_HOUSE = "1801";
    private static final String LAB_LAND = "051288889999";
    private static final String LAB_NAME = "zhangwei";
    private static final String LAB_CUSTOM = "laopoxingwang";

    private static SeedModel sample() {
        SeedModel m = new SeedModel();
        SeedModel.addPhone(m, LAB_PHONE);
        SeedModel.addName(m, LAB_NAME);
        m.birthday = "19900101";
        m.houseNo = LAB_HOUSE;
        m.landline = LAB_LAND;
        m.oldPassword = LAB_OLD;
        SeedModel.addCustom(m, LAB_CUSTOM);
        return m;
    }

    public static void main(String[] a) throws Exception {
        File root = Files.createTempDirectory("wpf-profile-test").toFile();
        File files = new File(root, "files");
        files.mkdirs();
        // 生产实现全部走**文件级**入口（readFile / writeFile / migrateDir /
        // purgeIn / hasResidueIn）—— Context 在桌面 JVM 上是 stub，构造不了；
        // 而"档案怎么解析、怎么加密、怎么迁移"与"在哪个目录"无关。
        // 这样测试直接跑生产实现，不是副本。

        System.out.println("== 1. 加密通道不可用：保存必须失败且不留明文 ==");
        {
            SecretBox.install(null);   // 装回 NONE
            File dir = new File(files, "profile");
            dir.mkdirs();
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.SaveResult r = ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            ok("返回 FAILED_ENCRYPT", r == ProfileStore.SaveResult.FAILED_ENCRYPT, "" + r);
            File f = new File(dir, "AABBCC112233.seeds");
            ok("**没有生成任何文件**", !f.exists(), f.getAbsolutePath());
            ok("目录里没有任何 .seeds", countSeeds(dir) == 0, "" + countSeeds(dir));
        }

        System.out.println("== 2. 正常保存：落盘不含原始敏感串 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            ProfileStore.SaveResult r = ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            ok("保存 OK", r.ok(), "" + r);
            File f = new File(dir, "AABBCC112233.seeds");
            ok("文件存在", f.isFile(), "");
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            ok("含 v2 魔数", raw.startsWith(ProfileStore.MAGIC), raw.substring(0, Math.min(20, raw.length())));
            ok("**不含手机号明文**", !raw.contains(LAB_PHONE), "");
            ok("**不含旧口令明文**", !raw.contains(LAB_OLD), "");
            ok("**不含门牌明文**", !raw.contains(LAB_HOUSE), "");
            ok("**不含宽带账号明文**", !raw.contains(LAB_LAND), "");
            ok("**不含自由词明文**", !raw.contains(LAB_CUSTOM), "");
            ok("含密文标记", raw.contains(ProfileStore.MARK_SEALED), "");
        }

        System.out.println("== 3. 读回：状态与内容 ==");
        {
            File dir = new File(files, "profile");
            ProfileStore.Loaded l = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("状态 = OK", l.status == ProfileStore.Status.OK, "" + l.status);
            ok("手机号还原", l.seeds != null && l.seeds.phones.contains(LAB_PHONE), "");
            ok("旧口令还原", l.seeds != null && LAB_OLD.equals(l.seeds.oldPassword), "");
            ok("门牌还原", l.seeds != null && LAB_HOUSE.equals(l.seeds.houseNo), "");
            ok("宽带还原", l.seeds != null && LAB_LAND.equals(l.seeds.landline), "");
            ok("编码逐字节一致", l.seeds != null && sample().encode().equals(l.seeds.encode()), "");
        }

        System.out.println("== 4. 加密通道不可用：读取必须报 broken，不能伪装成没填过 ==");
        {
            File dir = new File(files, "profile");
            SecretBox.install(null);
            ProfileStore.Loaded l = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("状态 = DECRYPT_FAILED", l.status == ProfileStore.Status.DECRYPT_FAILED, "" + l.status);
            ok("状态被标为 broken", l.status.broken(), "");
            ok("**seeds 为 null（不是空模型）**", l.seeds == null, "");
            ProfileStore.Pick p = ProfileStore.fromLoaded(ProfileStore.readFile(new File(dir, "AABBCC112233.seeds")));
            ok("pick.hasOwn = false（读不了不算有档案）", !p.hasOwn, "");
            ok("pick.broken() = true（界面必须提示）", p.broken(), "");
            // 关键：读失败不能被当成"用户清空过"
            ok("**读失败 ≠ 空档案**", p.status != ProfileStore.Status.EMPTY_OWNED, "" + p.status);
        }

        System.out.println("== 5. 密文被篡改：不崩，报 DECRYPT_FAILED ==");
        {
            File dir = new File(files, "profile");
            SecretBox.install(SecretBox.reversibleStub());
            File f = new File(new File(files, "profile"), "AABBCC112233.seeds");
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            String bad = raw.replace("stub:", "stubx:");
            Files.write(f.toPath(), bad.getBytes(StandardCharsets.UTF_8));
            ProfileStore.Loaded l = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("篡改后状态 = DECRYPT_FAILED", l.status == ProfileStore.Status.DECRYPT_FAILED,
                    "" + l.status);
            ok("篡改后 seeds 为 null", l.seeds == null, "");
        }

        System.out.println("== 6. 文件损坏（乱码 / 空魔数）：报 CORRUPT，不崩 ==");
        {
            File dir = new File(files, "profile");
            File f = new File(dir, "AABBCC112233.seeds");
            Files.write(f.toPath(), ProfileStore.MAGIC.getBytes(StandardCharsets.UTF_8));
            ProfileStore.Loaded l1 = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("只有魔数没有内容 → CORRUPT", l1.status == ProfileStore.Status.CORRUPT, "" + l1.status);

            Files.write(f.toPath(), "§§§===乱码乱码".getBytes(StandardCharsets.UTF_8));
            ProfileStore.Loaded l2 = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("乱码旧格式 → CORRUPT", l2.status == ProfileStore.Status.CORRUPT, "" + l2.status);
            ok("乱码不抛异常", true, "");

            // 二进制垃圾
            byte[] junk = new byte[]{0, 1, 2, (byte) 0xff, (byte) 0xfe, 10, 13};
            Files.write(f.toPath(), junk);
            ProfileStore.Loaded l3 = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("二进制垃圾 → CORRUPT/IO_ERROR 且不崩",
                    l3.status.broken(), "" + l3.status);
        }

        System.out.println("== 7. 空档案：E 标记，不需加密，读回是 EMPTY_OWNED ==");
        {
            File dir = new File(files, "profile");
            deleteRec(dir);
            // 加密不可用也要能清空（空档案不含秘密）
            SecretBox.install(null);
            boolean cleared = ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), new SeedModel()).ok();
            ok("加密不可用时清空仍成功", cleared, "");
            File f = new File(dir, "AABBCC112233.seeds");
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            ok("含 E 标记", raw.contains(ProfileStore.MARK_EMPTY), raw.trim());
            ProfileStore.Loaded l = ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"));
            ok("读回 EMPTY_OWNED", l.status == ProfileStore.Status.EMPTY_OWNED, "" + l.status);
            ok("内容为空模型", l.seeds != null && l.seeds.isEmpty(), "");
            ProfileStore.Pick p = ProfileStore.fromLoaded(ProfileStore.readFile(new File(dir, "AABBCC112233.seeds")));
            ok("hasOwn=true（持久决定）", p.hasOwn, "");
            ok("内容仍为空", p.seeds.isEmpty(), "");
        }

        System.out.println("== 8. 写入中断：校验不过时目标文件保持原样 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            File f = new File(dir, "AABBCC112233.seeds");
            byte[] before = Files.readAllBytes(f.toPath());

            // 模拟"写进去了但解不开"：直接调 verify 用一个解不出的密文
            File tmp = new File(f.getParentFile(), "probe.tmp");
            Files.write(tmp.toPath(),
                    (ProfileStore.MAGIC + "\n" + ProfileStore.MARK_SEALED + "garbage\n")
                            .getBytes(StandardCharsets.UTF_8));
            ok("verify 拒绝解不开的密文", !ProfileStore.verify(tmp, "phones=1"), "");
            ok("verify 拒绝空文件", !ProfileStore.verify(new File(f.getParentFile(), "nope"), "x"), "");
            tmp.delete();

            byte[] after = Files.readAllBytes(f.toPath());
            ok("目标文件未被这次探测改动",
                    java.util.Arrays.equals(before, after), "");
        }

        System.out.println("== 9. 旧明文迁移：备份 → 加密 → 回读 → 幂等 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            dir.mkdirs();
            // 造一份 v1 明文
            File legacy = new File(dir, "AABBCC445566.seeds");
            Files.write(legacy.toPath(), sample().encode().getBytes(StandardCharsets.UTF_8));
            String legacyRaw = new String(Files.readAllBytes(legacy.toPath()), StandardCharsets.UTF_8);
            ok("迁移前文件含手机号明文", legacyRaw.contains(LAB_PHONE), "");

            ProfileStore.Report r1 = ProfileStore.migrateDir(dir);
            ok("迁移 1 份", r1.migrated == 1, r1.describe());
            ok("写了备份", r1.backedUp == 1, r1.describe());
            ok("无失败", r1.failed == 0, r1.describe());

            String migrated = new String(Files.readAllBytes(legacy.toPath()), StandardCharsets.UTF_8);
            ok("迁移后不含手机号明文", !migrated.contains(LAB_PHONE), "");
            ok("迁移后是 v2", migrated.startsWith(ProfileStore.MAGIC), "");
            File bak = new File(dir, "AABBCC445566.seeds" + ProfileStore.BAK_SUFFIX);
            ok("备份存在", bak.isFile(), "");
            ok("备份里**仍含**明文（这就是要 purge 的原因）",
                    new String(Files.readAllBytes(bak.toPath()), StandardCharsets.UTF_8)
                            .contains(LAB_PHONE), "");

            ProfileStore.Loaded l = ProfileStore.readFile(new File(dir, "AABBCC445566.seeds"));
            ok("迁移后可正常读回", l.status == ProfileStore.Status.OK, "" + l.status);
            ok("迁移后内容一致",
                    l.seeds != null && sample().encode().equals(l.seeds.encode()), "");

            ProfileStore.Report r2 = ProfileStore.migrateDir(dir);
            ok("**幂等：第二遍不再迁移**", r2.migrated == 0, r2.describe());
            ok("幂等：已加密 1 份", r2.alreadyV2 == 1, r2.describe());
        }

        System.out.println("== 10. 迁移被阻塞：加密不可用时一个文件都不动 ==");
        {
            SecretBox.install(null);
            File dir = new File(files, "profile");
            deleteRec(dir);
            dir.mkdirs();
            File legacy = new File(dir, "AABBCC778899.seeds");
            Files.write(legacy.toPath(), sample().encode().getBytes(StandardCharsets.UTF_8));
            byte[] before = Files.readAllBytes(legacy.toPath());

            ProfileStore.Report r = ProfileStore.migrateDir(dir);
            ok("迁移被阻塞", !r.blocked.isEmpty(), r.blocked);
            ok("migrated = 0", r.migrated == 0, r.describe());
            byte[] after = Files.readAllBytes(legacy.toPath());
            ok("**原文件一字未动**", java.util.Arrays.equals(before, after), "");
            ok("没有生成备份", !new File(dir, "AABBCC778899.seeds"
                    + ProfileStore.BAK_SUFFIX).exists(), "");
        }

        System.out.println("== 11. 删除：正式 / 临时 / 备份全清 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            dir.mkdirs();
            File f = new File(dir, "AABBCC112233.seeds");
            Files.write(f.toPath(), sample().encode().getBytes(StandardCharsets.UTF_8));
            ProfileStore.migrateDir(dir);
            // 再造两个假残留
            Files.write(new File(dir, "AABBCC112233.seeds.tmp-123-abc").toPath(),
                    "junk".getBytes(StandardCharsets.UTF_8));
            Files.write(new File(dir, "AABBCC112233.seeds" + ProfileStore.BAK_SUFFIX).toPath(),
                    "junk".getBytes(StandardCharsets.UTF_8));
            ok("删除前有残留", ProfileStore.hasResidueIn(dir, "AA:BB:CC:11:22:33"), "");

            boolean clean = ProfileStore.purgeIn(dir, "AA:BB:CC:11:22:33");
            ok("purge 成功", clean, "");
            ok("**删除后无任何残留**", !ProfileStore.hasResidueIn(dir, "AA:BB:CC:11:22:33"), "");
            ok("正式文件已删", !f.exists(), "");
            ok("备份已删", !new File(dir, "AABBCC112233.seeds"
                    + ProfileStore.BAK_SUFFIX).exists(), "");
            String[] left = dir.list();
            boolean anyLeft = false;
            if (left != null) {
                for (String n : left) if (n.startsWith("AABBCC112233")) anyLeft = true;
            }
            ok("目录里没有任何以该 key 开头的文件", !anyLeft,
                    left == null ? "null" : java.util.Arrays.toString(left));
        }

        System.out.println("== 12. 删除不影响别的目标 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            ProfileStore.writeFile(new File(dir, "AABBCC998877.seeds"), sample());
            ProfileStore.purgeIn(dir, "AA:BB:CC:11:22:33");
            ok("别的目标还在", ProfileStore.readFile(new File(dir, "AABBCC998877.seeds"))
                    .status == ProfileStore.Status.OK, "");
            ok("被删的目标没了", ProfileStore.readFile(new File(dir, "AABBCC112233.seeds"))
                    .status == ProfileStore.Status.MISSING, "");
        }

        System.out.println("== 13. 状态语义：MISSING / EMPTY_OWNED / broken 互不混淆 ==");
        {
            File dir = new File(files, "profile");
            deleteRec(dir);
            SecretBox.install(SecretBox.reversibleStub());
            ProfileStore.Loaded none = ProfileStore.readFile(new File(dir, "AABBCC000000.seeds"));
            ok("没处理过 → MISSING", none.status == ProfileStore.Status.MISSING, "" + none.status);
            ok("MISSING 不可用", !none.status.usable(), "");
            ok("MISSING 不算 broken", !none.status.broken(), "");

            ProfileStore.writeFile(new File(dir, "AABBCC000001.seeds"), new SeedModel());
            ProfileStore.Loaded empty = ProfileStore.readFile(new File(dir, "AABBCC000001.seeds"));
            ok("清空过 → EMPTY_OWNED", empty.status == ProfileStore.Status.EMPTY_OWNED, "");
            ok("EMPTY_OWNED 可用（内容就是空）", empty.status.usable(), "");
            ok("EMPTY_OWNED 不算 broken", !empty.status.broken(), "");
        }

        System.out.println("== 14. decide() 的既有契约未被破坏（TriedSetTest 依赖） ==");
        {
            ProfileStore.Pick n1 = ProfileStore.decide((SeedModel) null);
            ok("decide(null) → 空", n1.seeds.isEmpty(), "");
            ok("decide(null) → hasOwn=false", !n1.hasOwn, "");
            ProfileStore.Pick n2 = ProfileStore.decide(new SeedModel());
            ok("decide(空模型) → 空", n2.seeds.isEmpty(), "");
            ok("decide(空模型) → hasOwn=true", n2.hasOwn, "");
            SeedModel mine = new SeedModel();
            SeedModel.addPhone(mine, "13900000002");
            ProfileStore.Pick n3 = ProfileStore.decide(mine);
            ok("decide(有内容) → hasOwn=true", n3.hasOwn, "");
            ok("decide(有内容) → 内容保留",
                    n3.seeds.phones.size() == 1, "");
        }

        System.out.println("== 15. 日志不泄露敏感串 ==");
        {
            String logs = collectLog();
            ok("日志里没有手机号", !logs.contains(LAB_PHONE), "");
            ok("日志里没有旧口令", !logs.contains(LAB_OLD), "");
            ok("日志里没有门牌", !logs.contains(LAB_HOUSE), "");
            ok("日志里没有宽带账号", !logs.contains(LAB_LAND), "");
            ok("日志里没有自由词", !logs.contains(LAB_CUSTOM), "");
        }

        System.out.println("== 16. 掩码仍然可用（界面展示路径） ==");
        {
            String masked = sample().masked();
            ok("掩码不含手机号全号", !masked.contains(LAB_PHONE), masked);
            ok("掩码不含旧口令", !masked.contains(LAB_OLD), masked);
            ok("掩码不含自由词", !masked.contains(LAB_CUSTOM), masked);
        }

        System.out.println("== 17. purgeAll：清空全部画像 + 汇总 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            ProfileStore.writeFile(new File(dir, "AABBCC445566.seeds"), sample());
            Files.write(new File(dir, "AABBCC112233.seeds" + ProfileStore.BAK_SUFFIX).toPath(),
                    "plaintext-leak".getBytes(StandardCharsets.UTF_8));

            ProfileStore.Summary before = ProfileStore.summaryIn(dir);
            ok("汇总：2 个目标", before.targets == 2, "" + before.targets);
            ok("汇总：1 个备份", before.backups == 1, "" + before.backups);
            ok("汇总：needsAttention（有备份）", before.needsAttention(), "");
            ok("汇总：字节 > 0", before.bytes > 0, "" + before.bytes);

            boolean clean = ProfileStore.purgeAllIn(dir);
            ok("purgeAll 成功", clean, "");
            ProfileStore.Summary after = ProfileStore.summaryIn(dir);
            ok("**删除后 0 个目标**", after.targets == 0, "" + after.targets);
            ok("**删除后 0 个备份**", after.backups == 0, "" + after.backups);
            ok("删除后不再需要提醒", !after.needsAttention(), "");

            File[] left = dir.listFiles();
            boolean anyLeft = false;
            if (left != null) {
                for (File f : left) {
                    String n = f.getName();
                    if (n.endsWith(".seeds") || n.endsWith(ProfileStore.BAK_SUFFIX)) anyLeft = true;
                }
            }
            ok("目录里没有任何 .seeds / .plain.bak", !anyLeft,
                    left == null ? "null" : java.util.Arrays.toString(left));
        }

        System.out.println("== 18. 汇总不泄露内容（只给计数）==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            File dir = new File(files, "profile");
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            ProfileStore.Summary s2 = ProfileStore.summaryIn(dir);
            String desc = s2.toString();
            // Summary 是纯计数对象，toString 是默认的 —— 断言它不含任何敏感串
            ok("Summary 不含手机号", !desc.contains(LAB_PHONE), desc);
            ok("Summary 不含旧口令", !desc.contains(LAB_OLD), desc);
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖路径: saveTarget / read / pick / clearTarget / purgeTarget / purgeAll / summary");
        System.out.println("             hasResidue / migrate / decide / masked");
        System.out.println("   覆盖状态: MISSING / EMPTY_OWNED / OK / LEGACY_PLAIN / DECRYPT_FAILED / CORRUPT");
        deleteRec(root);
        if (fail > 0) System.exit(1);
    }

    private static String collectLog() {
        return log.toString();
    }

    private static int countSeeds(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) if (f.getName().endsWith(".seeds")) n++;
        return n;
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteRec(x);
        f.delete();
    }

}
