package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.SeedDeriver;
import io.github.wlmosv_png.wpaforge.audit.SeedModel;

import java.util.List;

/**
 * 生日与输入校验回归（P0-4 / P1 输入标准化，2026-12-03）。
 *
 * <p>审计发现（{@code REPORT.md} §P0-4）：
 * <pre>
 *   '199001'    → '19199001'   用户想说的是 1990 年 1 月
 *   '199001011' → '99001011'   多打一位就整体错位
 *   '19900230'  → '19900230'   2 月没有 30 日
 *   '19901301'  → '19901301'   13 月
 *   '99999999'  → '99999999'
 * </pre>
 * 这不是"少给一条"，而是<b>给出一条看起来合法但错的候选</b>，
 * 还占着 VALUE 层前排位置。
 *
 * <p>本测试钉住新的分流规则与拒绝行为。
 */
public class BirthdayInputTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static String j(String[] f) {
        return "full=" + (f[0].isEmpty() ? "-" : f[0])
                + " yy=" + (f[1].isEmpty() ? "-" : f[1])
                + " mmdd=" + (f[2].isEmpty() ? "-" : f[2]);
    }

    public static void main(String[] a) {
        System.out.println("== 1. 合法输入（三种格式）==");
        {
            String[] f = SeedModel.birthdayForms("19900101");
            ok("8 位 → full/yy/mmdd 全给", "19900101".equals(f[0])
                    && "900101".equals(f[1]) && "0101".equals(f[2]), j(f));

            f = SeedModel.birthdayForms("900101");
            ok("6 位 YYMMDD → 补 19 成 19900101", "19900101".equals(f[0]), j(f));
            ok("6 位 → yy 保留原样", "900101".equals(f[1]), j(f));

            f = SeedModel.birthdayForms("0101");
            ok("4 位 MMDD → 只给 mmdd", f[0].isEmpty() && "0101".equals(f[2]), j(f));

            f = SeedModel.birthdayForms("1990-01-01");
            ok("带分隔符等价于 19900101", "19900101".equals(f[0]), j(f));

            f = SeedModel.birthdayForms("1990/01/01");
            ok("斜杠分隔也接受", "19900101".equals(f[0]), j(f));
        }

        System.out.println("== 2. 旧实现产错的输入，现在必须整条拒绝 ==");
        {
            String[][] bad = {
                    // '199001' 按 YYMMDD 解释 = 19 年 90 月 01 日 → 月 90 非法 → 拒绝。
                    // 这正是「6 位无法同时表达 YYYYMM 与 YYMMDD」的体现：
                    // 想给 1990 年 1 月请填 8 位 19900101 或 4 位 0101。
                    {"199001", "按 YYMMDD 是 19 年 90 月，非法"},
                    {"199001011", "9 位"},
                    {"1990010", "7 位"},
                    {"199001010", "9 位"},
                    {"19900230", "2 月 30 日"},
                    {"19901301", "13 月"},
                    {"99999999", "全 9"},
                    {"00000000", "全 0"},
                    {"19000229", "1900 不是闰年"},
                    {"20230229", "2023 不是闰年"},
                    {"0230", "4 位但 2 月 30 日"},
                    {"1301", "4 位但 13 月"},
                    {"0000", "4 位全 0"},
            };
            for (String[] c : bad) {
                String[] f = SeedModel.birthdayForms(c[0]);
                boolean empty = f[0].isEmpty() && f[1].isEmpty() && f[2].isEmpty();
                ok("'" + c[0] + "' 被拒绝（" + c[1] + "）", empty, j(f));
            }
        }

        System.out.println("== 3. 闰年规则 ==");
        {
            ok("2000-02-29 接受（400 倍数）",
                    !SeedModel.birthdayForms("20000229")[0].isEmpty(), "");
            ok("2024-02-29 接受（4 倍数）",
                    !SeedModel.birthdayForms("20240229")[0].isEmpty(), "");
            ok("1900-02-29 拒绝（100 倍数但非 400）",
                    SeedModel.birthdayForms("19000229")[0].isEmpty(), "");
            ok("2023-02-29 拒绝（非 4 倍数）",
                    SeedModel.birthdayForms("20230229")[0].isEmpty(), "");
        }

        System.out.println("== 4. 留空与无法解析的输入 ==");
        {
            ok("空串可接受（不填是合法的）", SeedModel.birthdayAcceptable(""), "");
            ok("纯字母可接受（会被当没填）", SeedModel.birthdayAcceptable("abc"), "");
            ok("空串产出全空", SeedModel.birthdayForms("")[0].isEmpty(), "");
            ok("null 不崩", SeedModel.birthdayForms(null)[0].isEmpty(), "");
            ok("null 可接受", SeedModel.birthdayAcceptable(null), "");
        }

        System.out.println("== 5. 非法输入不产出任何候选（关键）==");
        {
            for (String bad : new String[]{"19900230", "19901301", "99999999", "00000000"}) {
                SeedModel m = new SeedModel();
                m.birthday = bad;
                List<SeedDeriver.Item> p = SeedDeriver.profile(m);
                ok("生日='" + bad + "' → 0 条候选", p.isEmpty(), "产出 " + p.size() + " 条");
            }
            // 合法输入必须仍能产出
            SeedModel good = new SeedModel();
            good.birthday = "19900101";
            ok("生日='19900101' → 至少 1 条", !SeedDeriver.profile(good).isEmpty(),
                    "产出 " + SeedDeriver.profile(good).size() + " 条");
        }

        System.out.println("== 6. birthdayAcceptable 与 birthdayForms 同源（不会说可以却产不出）==");
        {
            String[] samples = {"19900101", "900101", "0101", "19900230", "19901301",
                    "99999999", "199001011", "199001", "", "abc", "20000229", "19000229"};
            for (String s : samples) {
                boolean acc = SeedModel.birthdayAcceptable(s);
                String[] f = SeedModel.birthdayForms(s);
                boolean hasContent = !f[0].isEmpty() || !f[2].isEmpty();
                String digits = s == null ? "" : s.replaceAll("[^0-9]", "");
                // 留空/非数字：acceptable=true 但 hasContent=false，这是预期（当没填）
                boolean expectConsistent = digits.isEmpty() ? acc : (acc == hasContent);
                ok("'" + s + "' 两个入口一致（acc=" + acc + " hasContent=" + hasContent + "）",
                        expectConsistent, j(f));
            }
        }

        System.out.println("== 7. 天数表 ==");
        {
            ok("1 月 31 天", SeedModel.daysInMonth(2024, 1) == 31, "");
            ok("4 月 30 天", SeedModel.daysInMonth(2024, 4) == 30, "");
            ok("2024 年 2 月 29 天", SeedModel.daysInMonth(2024, 2) == 29, "");
            ok("2023 年 2 月 28 天", SeedModel.daysInMonth(2023, 2) == 28, "");
            ok("2000 年 2 月 29 天", SeedModel.daysInMonth(2000, 2) == 29, "");
            ok("1900 年 2 月 28 天", SeedModel.daysInMonth(1900, 2) == 28, "");
            ok("13 月 → 0 天", SeedModel.daysInMonth(2024, 13) == 0, "");
        }

        System.out.println("== 8. 格式提示文案存在且提到三种格式 ==");
        {
            String hint = SeedModel.birthdayHint();
            ok("提示提到 YYYYMMDD", hint.contains("YYYYMMDD"), hint);
            ok("提示提到 YYMMDD", hint.contains("YYMMDD"), hint);
            ok("提示提到 MMDD", hint.contains("MMDD"), hint);
            ok("提示说明必须真实存在", hint.contains("真实存在"), hint);
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖: birthdayForms / birthdayAcceptable / daysInMonth");
        System.out.println("         isValidDate / birthdayHint / SeedDeriver 联动");
        if (fail > 0) System.exit(1);
    }
}
