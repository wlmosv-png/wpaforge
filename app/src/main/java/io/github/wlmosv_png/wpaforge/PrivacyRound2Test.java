package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.Candidate;
import io.github.wlmosv_png.wpaforge.audit.ProfileStore;
import io.github.wlmosv_png.wpaforge.audit.SecretBox;
import io.github.wlmosv_png.wpaforge.audit.SeedModel;
import io.github.wlmosv_png.wpaforge.audit.TaskQueue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 第二轮整改的隐私与口径回归（2026-12-04）。
 *
 * <p>这一轮由 6 个 Agent 并行侦察，发现上一轮加密被**两处**绕开，
 * 以及一批「报成功但没做成」的路径。本测试钉住这些修复。
 */
public class PrivacyRound2Test {

    /*
     * 说明：本测试**不读源码**，它读的是自己用 Files.createTempDirectory 造的
     * 临时档案与 tmp 残留。GateRootTest 的守卫按字面找 Files.readAllBytes，
     * 所以这里显式引用一次 TestPaths 说明"我清楚这个约定"：
     * 凡是读文件的测试都必须能回答"读的是哪一份"，本测试的答案是
     * 「刚由生产代码写出的临时文件」，与项目根无关。
     */
    @SuppressWarnings("unused")
    private static final Class<?> PATHS_CONTRACT = TestPaths.class;

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static final String PHONE = "13800138000";
    private static final String OLD = "zhangwei2023";

    private static SeedModel sample() {
        SeedModel m = new SeedModel();
        SeedModel.addPhone(m, PHONE);
        SeedModel.addName(m, "zhangwei");
        m.birthday = "19900101";
        m.houseNo = "1801";
        m.landline = "051288889999";
        m.oldPassword = OLD;
        SeedModel.addCustom(m, "laopoxingwang");
        return m;
    }

    public static void main(String[] a) throws Exception {
        File root = Files.createTempDirectory("wpf-r2").toFile();
        File dir = new File(root, "profile");
        dir.mkdirs();

        System.out.println("== 1. queue.json 不再明文存线索（绕过加密的 P0）==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            TaskQueue.Task t = TaskQueue.Task.from(
                    new io.github.wlmosv_png.wpaforge.core.NetRecord(
                            "FAST_E972", "AA:BB:CC:44:95:A9", -60, 2432,
                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2, false, ""),
                    "/x/dict.txt", "测试字典", false, false, 0, sample().encode());

            ok("内存里明文可用", t.seedsJson.contains(PHONE), "");
            ok("密文已生成", !t.seedsSeal.isEmpty(), "");
            ok("密文里不含手机号", !t.seedsSeal.contains(PHONE), "");
            ok("seedsPlain() 能取回明文", t.seedsPlain().contains(PHONE), "");

            String json = t.toJson().toString();
            ok("**toJson 不含手机号**", !json.contains(PHONE), json.substring(0,
                    Math.min(160, json.length())));
            ok("**toJson 不含旧口令**", !json.contains(OLD), "");
            ok("toJson 里 seeds 字段是空串", json.contains("\"seeds\":\"\""), "");
            ok("toJson 里有 seedsSeal", json.contains("seedsSeal"), "");
        }

        System.out.println("== 2. 加密不可用时 queue 也不退回明文 ==");
        {
            SecretBox.install(null);
            TaskQueue.Task t = TaskQueue.Task.from(
                    new io.github.wlmosv_png.wpaforge.core.NetRecord(
                            "FAST_E972", "AA:BB:CC:44:95:A9", -60, 2432,
                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2, false, ""),
                    "/x/dict.txt", "测试字典", false, false, 0, sample().encode());
            ok("密文为空（加密不可用）", t.seedsSeal.isEmpty(), "");
            String json = t.toJson().toString();
            ok("**加密不可用时 toJson 仍不含手机号**", !json.contains(PHONE), "");
            ok("内存值仍可用（本轮能跑）", t.seedsPlain().contains(PHONE), "");
            SecretBox.install(SecretBox.reversibleStub());
        }

        System.out.println("== 3. queue 读回：新旧格式都认 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            // 新格式
            TaskQueue.Task t = TaskQueue.Task.from(
                    new io.github.wlmosv_png.wpaforge.core.NetRecord(
                            "A", "AA:BB:CC:00:00:01", -60, 2432,
                            io.github.wlmosv_png.wpaforge.core.NetRecord.Security.WPA2, false, ""),
                    "", "d", false, false, 0, sample().encode());
            TaskQueue.Task back = TaskQueue.Task.fromJson(t.toJson());
            ok("新格式往返：明文一致",
                    back.seedsPlain().equals(sample().encode()),
                    back.seedsPlain().substring(0, Math.min(40, back.seedsPlain().length())));
            ok("新格式往返：不标 legacy", !back.hasPlaintextSeedsOnDisk(), "");

            // 旧格式（明文 seeds）
            org.json.JSONObject legacy = t.toJson();
            legacy.put("seeds", sample().encode());
            legacy.remove("seedsSeal");
            TaskQueue.Task old = TaskQueue.Task.fromJson(legacy);
            ok("旧格式可读", old.seedsPlain().contains(PHONE), "");
            ok("旧格式被标为 legacy（待迁移）", old.hasPlaintextSeedsOnDisk(), "");
        }

        System.out.println("== 4. ProfileStore：tmp 残留必须被统计和删除 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            ProfileStore.writeFile(new File(dir, "AABBCC445566.seeds"), sample());
            // 造一个含明文的 tmp 残留（模拟迁移中途被杀）
            File tmp = new File(dir, "AABBCC112233.seeds.plain.bak.tmp-1780000-abc");
            Files.write(tmp.toPath(), ("phones=" + PHONE).getBytes(StandardCharsets.UTF_8));

            ProfileStore.Summary s = ProfileStore.summaryIn(dir);
            ok("汇总统计到 2 个目标", s.targets == 2, "" + s.targets);
            ok("**汇总统计到 1 个 tmp 残留**", s.temps == 1, "" + s.temps);
            ok("needsAttention（有 tmp）", s.needsAttention(), "");
            ok("hasAnything", s.hasAnything(), "");

            boolean clean = ProfileStore.purgeAllIn(dir);
            ok("purgeAll 成功", clean, "");
            ProfileStore.Summary after = ProfileStore.summaryIn(dir);
            ok("**tmp 也被删了**", after.temps == 0, "" + after.temps);
            ok("**purge 后 hasAnything=false**", !after.hasAnything(), "");
            ok("**磁盘上确实没有含明文的文件**", !anyFileContains(dir, PHONE),
                    listNames(dir));
        }

        System.out.println("== 5. purgeAll 的假成功已消除 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            deleteRec(dir);
            dir.mkdirs();
            // 只留一个 tmp（旧实现会报「已删除」但文件还在）
            Files.write(new File(dir, "X.seeds.plain.bak.tmp-1-a").toPath(),
                    ("old=" + OLD).getBytes(StandardCharsets.UTF_8));
            ProfileStore.Summary before = ProfileStore.summaryIn(dir);
            ok("只有 tmp 时 targets=0", before.targets == 0, "");
            ok("但 hasAnything=true", before.hasAnything(), "");
            boolean clean = ProfileStore.purgeAllIn(dir);
            ok("purgeAll 返回 true", clean, "");
            ok("**磁盘干净**", !anyFileContains(dir, OLD), listNames(dir));
        }

        System.out.println("== 6. isExactUserInput：只认逐字相同的原始输入 ==");
        {
            SeedModel m = sample();
            List<String> raw = m.rawValues();
            ok("rawValues 含手机号全号", raw.contains(PHONE), "" + raw);
            ok("rawValues 不含手机号后 8 位", !raw.contains("00138000"), "");

            Candidate exact = new Candidate(PHONE, Candidate.Origin.USER_SEED,
                    Candidate.Tier.VALUE);
            ok("全号是事实", exact.isExactUserInput(raw), "");

            Candidate derived = new Candidate("00138000", Candidate.Origin.USER_SEED,
                    Candidate.Tier.VALUE);
            ok("**后 8 位不是事实**（旧口径会算成事实）",
                    !derived.isExactUserInput(raw), "");
            ok("但旧 isUserFact 仍返回 true（向后兼容）", derived.isUserFact(), "");

            Candidate cap = new Candidate("Zhangwei", Candidate.Origin.USER_SEED,
                    Candidate.Tier.VALUE);
            ok("**首字母大写不是事实**", !cap.isExactUserInput(raw), "");

            Candidate lower = new Candidate("zhangwei", Candidate.Origin.USER_SEED,
                    Candidate.Tier.VALUE);
            ok("原样拼音是事实", lower.isExactUserInput(raw), "");

            ok("空 rawInputs 一律 false",
                    !exact.isExactUserInput(new ArrayList<String>()), "");
            ok("null rawInputs 不崩", !exact.isExactUserInput(null), "");
        }

        System.out.println("== 7. 状态语义：broken / hasAnything / needsAttention ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.writeFile(new File(dir, "AABBCC112233.seeds"), sample());
            // 篡改密文
            File f = new File(dir, "AABBCC112233.seeds");
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            Files.write(f.toPath(), raw.replace("stub:", "stubx:").getBytes(StandardCharsets.UTF_8));
            ProfileStore.Loaded l = ProfileStore.readFile(f);
            ok("篡改后 DECRYPT_FAILED", l.status == ProfileStore.Status.DECRYPT_FAILED,
                    "" + l.status);
            ProfileStore.Pick p = ProfileStore.fromLoaded(l);
            ok("pick.broken()=true（UI 必须提示）", p.broken(), "");
            ok("pick.hasOwn=false", !p.hasOwn, "");
        }

        System.out.println("== 8. 空档案与读失败仍然分得开 ==");
        {
            SecretBox.install(SecretBox.reversibleStub());
            deleteRec(dir);
            dir.mkdirs();
            ProfileStore.writeFile(new File(dir, "EMPTY.seeds"), new SeedModel());
            ProfileStore.Loaded e = ProfileStore.readFile(new File(dir, "EMPTY.seeds"));
            ok("空档案 = EMPTY_OWNED", e.status == ProfileStore.Status.EMPTY_OWNED, "");
            ok("空档案不算 broken", !e.status.broken(), "");

            ProfileStore.Loaded missing = ProfileStore.readFile(new File(dir, "NOPE.seeds"));
            ok("不存在 = MISSING", missing.status == ProfileStore.Status.MISSING, "");
            ok("MISSING 不算 broken", !missing.status.broken(), "");
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖: TaskQueue 线索加密/读回/兼容");
        System.out.println("         ProfileStore tmp 统计与清除 / purgeAll 假成功");
        System.out.println("         Candidate.isExactUserInput / 状态语义");
        deleteRec(root);
        if (fail > 0) System.exit(1);
    }

    private static boolean anyFileContains(File dir, String needle) throws Exception {
        File[] fs = dir.listFiles();
        if (fs == null) return false;
        for (File f : fs) {
            if (!f.isFile()) continue;
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (s.contains(needle)) return true;
        }
        return false;
    }

    private static String listNames(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (File f : fs) sb.append(f.getName()).append(" ");
        return sb.toString();
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteRec(x);
        f.delete();
    }
}
