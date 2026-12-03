package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * 数据模型测试（2026-12-05 阶段 B）。
 *
 * <p>钉住三件事：
 * <ol>
 *   <li><b>稳定 ID 不依赖文件名与语言</b> —— 改名、切语言后 ID 不变；</li>
 *   <li><b>三维度正交</b> —— 生命周期 / 质量 / 来源可以任意组合；</li>
 *   <li><b>十字段统计语义正确</b> —— 每个字段有唯一定义，不许混用。</li>
 * </ol>
 */
public final class AssetModelTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) pass++;
        else {
            fail++;
            System.out.println("  FAIL " + name + (detail.isEmpty() ? "" : "  → " + detail));
        }
    }

    private static void eq(String name, Object want, Object got) {
        ok(name, want.equals(got), "期望 " + want + "，实际 " + got);
    }

    private static void setZh(boolean v) {
        try {
            java.lang.reflect.Field f = L.class.getDeclaredField("zh");
            f.setAccessible(true);
            f.setBoolean(null, v);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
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
        System.out.println("== 1. AssetId 格式与稳定性 ==");
        {
            AssetId b = AssetId.builtin("alnum.txt", false);
            eq("内置 ID 格式", "builtin:alnum.txt", b.value);
            eq("内置 kind", AssetId.Kind.BUILTIN, b.kind);

            AssetId r = AssetId.builtin("rule_8digit.txt", true);
            eq("规则 ID 格式", "rule:rule_8digit.txt", r.value);
            eq("规则 kind", AssetId.Kind.RULE, r.kind);

            String h = "48a725c32b2d03db985a5c420be722b1cb1bc7a557f4040e32f8ad819373b0c4";
            AssetId u1 = AssetId.user(h);
            eq("用户 ID 格式（哈希前 16 位）", "user:48a725c32b2d03db", u1.value);
            eq("用户 kind", AssetId.Kind.USER_IMPORTED, u1.kind);

            // 同一份内容 → 同一个 ID（改名不影响）
            AssetId u2 = AssetId.user(h);
            ok("同内容同 ID", u1.sameAsset(u2), "");

            AssetId d = AssetId.derived("bb4cfe0490485", "d710dbcf");
            eq("派生 ID 格式", "derived:bb4cfe0490485:d710dbcf", d.value);

            AssetId d2 = AssetId.derived("bb4cfe0490485", "");
            eq("派生无指纹用 none", "derived:bb4cfe0490485:none", d2.value);
        }

        System.out.println("== 2. AssetId 与语言解耦 ==");
        {
            setZh(true);
            AssetId zh = AssetId.builtin("alnum.txt", false);
            setZh(false);
            AssetId en = AssetId.builtin("alnum.txt", false);
            setZh(true);
            ok("切语言后 ID 不变", zh.value.equals(en.value), zh.value + " vs " + en.value);
            ok("ID 不含中文", !zh.value.matches(".*[\\u4e00-\\u9fff].*"), zh.value);
        }

        System.out.println("== 3. AssetId.parse 往返 ==");
        {
            String[] samples = {
                    "builtin:alnum.txt", "rule:rule_8digit.txt",
                    "user:48a725c32b2d03db", "derived:bb4cfe0490485:d710dbcf",
                    "generator:f089a4c5170c7492", "test:abcd1234abcd1234",
                    "archived:56b227b4b6995b64",
            };
            for (String s : samples) {
                AssetId id = AssetId.parse(s);
                ok("parse(" + s + ") 非空", id != null, "");
                if (id != null) eq("往返一致", s, id.value);
            }
            ok("parse(垃圾) 返回 null", AssetId.parse("garbage") == null, "");
            ok("parse(null) 返回 null", AssetId.parse(null) == null, "");
        }

        System.out.println("== 4. AssetMeta 三维度正交 ==");
        {
            // 06 的真实组合：ENABLED + PARTIAL + PARTIALLY_VERIFIED
            AssetMeta m = new AssetMeta(AssetMeta.Lifecycle.ENABLED,
                    AssetMeta.Quality.PARTIAL, AssetMeta.Provenance.PARTIALLY_VERIFIED,
                    "含 154 条残段", "", "MIT 可证", "");
            ok("ENABLED 可用", m.usable(), "");
            ok("PARTIAL 需警告", m.needsWarning(), "");
            ok("PARTIAL 不是 BAD", m.quality != AssetMeta.Quality.BAD, "");

            // 03 的组合：QUARANTINED + BAD + UNKNOWN
            AssetMeta q = new AssetMeta(AssetMeta.Lifecycle.QUARANTINED,
                    AssetMeta.Quality.BAD, AssetMeta.Provenance.UNKNOWN,
                    "", "", "", "");
            ok("QUARANTINED 不可用", !q.usable(), "");
            ok("QUARANTINED 需警告", q.needsWarning(), "");

            // 10 的组合：ARCHIVED + CLEAN + VERIFIED（内容干净但零增量）
            AssetMeta arch = new AssetMeta(AssetMeta.Lifecycle.ARCHIVED,
                    AssetMeta.Quality.CLEAN, AssetMeta.Provenance.VERIFIED,
                    "", "", "", "");
            ok("ARCHIVED 不可用", !arch.usable(), "");
            ok("CLEAN+VERIFIED 不需警告", !arch.needsWarning(), "");

            // 规则：ENABLED + CLEAN + SELF_MADE
            AssetMeta rule = new AssetMeta(AssetMeta.Lifecycle.ENABLED,
                    AssetMeta.Quality.CLEAN, AssetMeta.Provenance.SELF_MADE,
                    "", "", "", "");
            ok("自制规则可用", rule.usable(), "");
            ok("自制规则不需警告", !rule.needsWarning(), "");
        }

        System.out.println("== 5. BuiltinDicts 三维度映射正确 ==");
        {
            BuiltinDicts.Item d02 = BuiltinDicts.find("02 内置纯数字弱口令.txt");
            ok("02 找到", d02 != null, "");
            if (d02 != null) {
                eq("02 生命周期", AssetMeta.Lifecycle.ARCHIVED, d02.meta.lifecycle);
                eq("02 质量", AssetMeta.Quality.BAD, d02.meta.quality);
                eq("02 来源", AssetMeta.Provenance.UNKNOWN, d02.meta.provenance);
            }
            BuiltinDicts.Item d03 = BuiltinDicts.find("03 内置字母数字混合.txt");
            if (d03 != null) {
                eq("03 生命周期", AssetMeta.Lifecycle.QUARANTINED, d03.meta.lifecycle);
                eq("03 质量", AssetMeta.Quality.BAD, d03.meta.quality);
            }
            BuiltinDicts.Item d06 = BuiltinDicts.find("06 通用密码数据集.txt");
            ok("06 找到", d06 != null, "");
            if (d06 != null) {
                eq("06 生命周期", AssetMeta.Lifecycle.ENABLED, d06.meta.lifecycle);
                eq("06 质量", AssetMeta.Quality.PARTIAL, d06.meta.quality);
                eq("06 来源", AssetMeta.Provenance.PARTIALLY_VERIFIED, d06.meta.provenance);
            }
            BuiltinDicts.Item d10 = BuiltinDicts.find("10 WPA 起步 TOP 62.txt");
            if (d10 != null) {
                eq("10 生命周期", AssetMeta.Lifecycle.ARCHIVED, d10.meta.lifecycle);
                eq("10 质量", AssetMeta.Quality.CLEAN, d10.meta.quality);
                eq("10 来源", AssetMeta.Provenance.VERIFIED, d10.meta.provenance);
            }
            BuiltinDicts.Item r90 = BuiltinDicts.find("90 规则-8位数字.txt");
            if (r90 != null) {
                eq("90 生命周期", AssetMeta.Lifecycle.ENABLED, r90.meta.lifecycle);
                eq("90 来源", AssetMeta.Provenance.SELF_MADE, r90.meta.provenance);
            }
        }

        System.out.println("== 6. 十字段统计语义 ==");
        {
            File dir = new File(System.getProperty("java.io.tmpdir"), "wpf-assetmodel");
            dir.mkdirs();
            /* 8 行文件：
             *   2 条注释/空行 → raw=10, parsed=8
             *   2 条太短 → invalid=2
             *   2 组重复 → dup=2
             *   4 条唯一合法 → valid=4 */
            File f = write(dir, "plain.txt",
                    "# 注释\n"
                            + "\n"
                            + "12345678\n"
                            + "abcdefgh\n"
                            + "short\n"
                            + "中文密码\n"
                            + "12345678\n"
                            + "abcdefgh\n"
                            + "ijklmnop\n"
                            + "qrstuvwx\n");
            DictCount c = DictStore.countDetail(f);
            eq("rawRecordCount = 10（含注释与空行）", 10, c.rawRecordCount);
            eq("parsedRecordCount = 8", 8, c.parsedRecordCount);
            eq("uniqueRecordCount = 4", 4, c.uniqueRecordCount);
            eq("validRecordCount = 4", 4, c.validRecordCount);
            eq("invalidRecordCount = 2", 2L, c.invalidRecordCount);
            eq("duplicateRecordCount = 2", 2, c.duplicateRecordCount);
            eq("rejectedRecordCount = 0", 0, c.rejectedRecordCount);
            eq("expandedCount = parsed（普通字典）", 8L, c.expandedCount);
            eq("executionLimit = valid（普通字典）", 4, c.executionLimit);
            ok("raw >= parsed >= unique >= valid",
                    c.rawRecordCount >= c.parsedRecordCount
                            && c.parsedRecordCount >= c.uniqueRecordCount
                            && c.uniqueRecordCount >= c.validRecordCount, c.toString());
        }

        System.out.println("== 7. 规则字典十字段语义 ==");
        {
            File dir = new File(System.getProperty("java.io.tmpdir"), "wpf-assetmodel");
            dir.mkdirs();
            File f = write(dir, "rule.txt",
                    "前缀:\n后缀:\n起始:00000000\n末尾:00000099\n");
            DictCount c = DictStore.countDetail(f);
            ok("isRule", c.isRule, "");
            eq("rawRecordCount = 4", 4, c.rawRecordCount);
            eq("parsedRecordCount = 4（规则定义行）", 4, c.parsedRecordCount);
            eq("expandedCount = 100", 100L, c.expandedCount);
            eq("executionLimit = EXPAND_LIMIT", DictStore.EXPAND_LIMIT, c.executionLimit);
            eq("validRecordCount = 100", 100, c.validRecordCount);
            ok("规则字典 expandedCount != parsedRecordCount",
                    c.expandedCount != c.parsedRecordCount,
                    c.expandedCount + " vs " + c.parsedRecordCount);
        }

        System.out.println("== 8. Entry 挂上 AssetId 与 AssetMeta ==");
        {
            File dir = new File(System.getProperty("java.io.tmpdir"), "wpf-assetmodel");
            dir.mkdirs();
            File f = write(dir, "mydict.txt", "12345678\nabcdefgh\n");
            DictStore.Entry e = new DictStore.Entry(f, false);
            AssetId id = e.assetId();
            ok("用户字典有 AssetId", id != null, "");
            ok("ID 前缀是 user:", id != null && id.value.startsWith("user:"), 
                    id == null ? "null" : id.value);
            AssetMeta m = e.meta();
            ok("用户字典 meta 非空", m != null, "");
            eq("用户字典生命周期", AssetMeta.Lifecycle.ENABLED, m.lifecycle);
            eq("用户字典质量未审计", AssetMeta.Quality.UNKNOWN, m.quality);

            // 同名不同内容 → 不同 ID（内容即身份）
            File f2 = write(dir, "mydict.txt", "99999999\nzzzzzzzz\n");
            DictStore.Entry e2 = new DictStore.Entry(f2, false);
            ok("内容变了 ID 就变", !id.sameAsset(e2.assetId()), 
                    id.value + " vs " + e2.assetId().value);
        }

        System.out.println();
        System.out.println("=== 数据模型测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
