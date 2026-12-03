package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;

import io.github.wlmosv_png.wpaforge.L;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 计数模型测试（2026-12-05 字典体系整改）。
 *
 * <p>钉住 {@link DictCount} 五个数字的语义，特别是「规则字典的 validCount
 * 必须等于 load() 真实产出」—— 这条是进度条能走到 100% 的前提。
 */
public final class DictCountTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) {
            pass++;
        } else {
            fail++;
            System.out.println("  FAIL " + name + (detail.isEmpty() ? "" : "  → " + detail));
        }
    }

    private static void eq(String name, long want, long got) {
        ok(name, want == got, "期望 " + want + "，实际 " + got);
    }

    private static File tmpDir() {
        File d = new File(System.getProperty("java.io.tmpdir"), "wpf-dictcount");
        d.mkdirs();
        return d;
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

    private static boolean getZh() {
        try {
            java.lang.reflect.Field f = L.class.getDeclaredField("zh");
            f.setAccessible(true);
            return f.getBoolean(null);
        } catch (Exception e) {
            return true;
        }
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

    public static void main(String[] a) {
        File dir = tmpDir();

        System.out.println("== 1. 普通字典：五个数字的定义 ==");
        {
            /* 6 行：2 条合法、1 条太短、1 条非 ASCII、2 条重复。
             * 期望：record=6, valid=2, invalid=2, dup=2 */
            File f = write(dir, "plain.txt",
                    "12345678\n"      // 合法
                            + "abcdefgh\n"    // 合法
                            + "short\n"       // 长度 5，非法
                            + "中文密码\n"      // 非 ASCII，非法
                            + "12345678\n"    // 重复
                            + "abcdefgh\n");  // 重复
            DictCount c = DictStore.countDetail(f);
            ok("普通字典 isRule=false", !c.isRule, "" + c.isRule);
            eq("recordCount = 6", 6, c.recordCount);
            eq("expandedCount == recordCount", 6, c.expandedCount);
            eq("validCount = 2", 2, c.validCount);
            eq("invalidCount = 2", 2, c.invalidCount);
            eq("duplicateCount = 2", 2, c.duplicateCount);
            ok("count() 返回 validCount", DictStore.count(f) == 2, "" + DictStore.count(f));
            ok("countLines() 返回 recordCount", DictStore.countLines(f) == 6,
                    "" + DictStore.countLines(f));
        }

        System.out.println("== 2. 规则字典：理论值与可执行值必须分开 ==");
        {
            /* 8 位区间 100 条 → 理论 100，全部合法 → valid 100 */
            File f = write(dir, "rule_small.txt",
                    "前缀:\n后缀:\n起始:00000000\n末尾:00000099\n");
            DictCount c = DictStore.countDetail(f);
            ok("规则字典 isRule=true", c.isRule, "" + c.isRule);
            eq("recordCount = 4（配置行数）", 4, c.recordCount);
            eq("expandedCount = 100", 100, c.expandedCount);
            eq("validCount = 100", 100, c.validCount);
            eq("invalidCount = 0", 0, c.invalidCount);
            ok("count() 返回 validCount 而非理论值",
                    DictStore.count(f) == 100, "" + DictStore.count(f));
        }

        System.out.println("== 3. 规则字典：区间含非法长度时必须算进 invalid ==");
        {
            /* 4 位区间 100 条 → 全部短于 8 位 → valid 0, invalid 100 */
            File f = write(dir, "rule_short.txt",
                    "前缀:\n后缀:\n起始:0000\n末尾:0099\n");
            DictCount c = DictStore.countDetail(f);
            eq("expandedCount = 100", 100, c.expandedCount);
            eq("validCount = 0（全是 4 位）", 0, c.validCount);
            eq("invalidCount = 100", 100, c.invalidCount);
        }

        System.out.println("== 4. 规则字典：超过展开上限时 truncated = true ==");
        {
            /* 8 位全区间 = 1 亿条，远超 EXPAND_LIMIT(20万) */
            File f = write(dir, "rule_huge.txt",
                    "前缀:\n后缀:\n起始:00000000\n末尾:99999999\n");
            DictCount c = DictStore.countDetail(f);
            eq("validCount = EXPAND_LIMIT", DictStore.EXPAND_LIMIT, c.validCount);
            ok("expandedCount 远大于 validCount",
                    c.expandedCount > c.validCount, c.expandedCount + " vs " + c.validCount);
            ok("truncated = true", c.truncated, "" + c.truncated);
        }

        System.out.println("== 5. validCount 必须等于 load() 真实产出 ==");
        {
            File[] files = {
                    new File(dir, "plain.txt"),
                    new File(dir, "rule_small.txt"),
                    new File(dir, "rule_short.txt"),
            };
            for (File f : files) {
                DictCount c = DictStore.countDetail(f);
                int loaded = DictStore.load(f, 0).size();
                ok("validCount == load().size()  [" + f.getName() + "]",
                        c.validCount == loaded, c.validCount + " vs " + loaded);
            }
        }

        System.out.println("== 6. 规则字典识别不受界面语言影响 ==");
        {
            /* 2026-12-05 修复：detectRule 旧实现用 L.s("起始","Start")，
             * 英文界面下中文规则文件匹配不上 → 被当成普通字典 → 只读 4 行配置。
             * 现在用固定字面量，中英双语键都认。 */
            File f = write(dir, "rule_zh.txt",
                    "前缀:\n后缀:\n起始:00000000\n末尾:00000099\n");
            boolean zh = getZh();
            setZh(false);   // 切英文
            DictCount c = DictStore.countDetail(f);
            setZh(zh);
            ok("英文界面下仍识别为规则字典", c.isRule, "" + c.isRule);
            eq("英文界面下 validCount 仍为 100", 100, c.validCount);
        }

        System.out.println("== 7. 空 / 缺失文件不崩 ==");
        {
            DictCount c = DictStore.countDetail(new File(dir, "nope.txt"));
            eq("缺失文件 validCount = 0", 0, c.validCount);
            ok("缺失文件不抛异常", true, "");
            eq("count(null) = 0", 0, DictStore.count(null));
        }

        System.out.println();
        System.out.println("=== 计数模型测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
