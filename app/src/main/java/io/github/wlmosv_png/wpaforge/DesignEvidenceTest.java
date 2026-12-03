package io.github.wlmosv_png.wpaforge;

import io.github.wlmosv_png.wpaforge.audit.DesignEvidence;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * 设计依据可信度回归（P2，2026-12-03）。
 *
 * <h3>要防的是什么</h3>
 * 仓库里有 8 处注释把「本机 18 个目标 / 107 次真实命中」当判据用，
 * 但审计核实：<b>仓库内没有任何原始数据</b>，不可复核。
 * 其中一处（{@code SeedDeriver:112}）已经是明确误读 ——
 * 把「9 位口令有 20 条」（长度分布）读成「9 位口令来自手机号派生」（来源结论）。
 *
 * <h3>本轮怎么处置</h3>
 * <ul>
 *   <li><b>不改行为</b>：SSID 派生仍默认关、预算仍 120、内置表仍精选。
 *       这些选择是保守方向，推翻它们风险大于收益。</li>
 *   <li><b>加标注</b>：每处引用都标出证据等级 + 是否可复核。</li>
 *   <li><b>建清单</b>：{@link DesignEvidence} 把所有已知依据分级，
 *       后来的人不必重新 grep 一遍。</li>
 * </ul>
 */
public class DesignEvidenceTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaPkgDir(), rel)), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void main(String[] a) {
        System.out.println("== 1. 分级模型自洽 ==");
        {
            ok("VERIFIED 可支撑默认行为",
                    DesignEvidence.supportsDefaultBehavior(DesignEvidence.Grade.VERIFIED), "");
            ok("REPRODUCIBLE 可支撑默认行为",
                    DesignEvidence.supportsDefaultBehavior(DesignEvidence.Grade.REPRODUCIBLE), "");
            ok("**RECORDED 不足以支撑默认行为**",
                    !DesignEvidence.supportsDefaultBehavior(DesignEvidence.Grade.RECORDED), "");
            ok("EXPERIENCE 不足以支撑",
                    !DesignEvidence.supportsDefaultBehavior(DesignEvidence.Grade.EXPERIENCE), "");
            ok("UNKNOWN 不足以支撑",
                    !DesignEvidence.supportsDefaultBehavior(DesignEvidence.Grade.UNKNOWN), "");

            ok("五级各有 label", nonEmptyLabels(), "");
            ok("summary 能算出分布", DesignEvidence.summary().contains("可复算"),
                    DesignEvidence.summary());
            System.out.println("     " + DesignEvidence.summary());
        }

        System.out.println("== 2. 「107 次命中」被标为 RECORDED（不是 VERIFIED）==");
        {
            List<DesignEvidence.Claim> recorded =
                    DesignEvidence.claims(DesignEvidence.Grade.RECORDED);
            boolean found = false;
            for (DesignEvidence.Claim c : recorded) {
                if (c.text.contains("107")) found = true;
            }
            ok("存在含「107」的 RECORDED 依据", found, "");
            ok("**没有任何依据被标为 VERIFIED**（仓库内无原始数据）",
                    DesignEvidence.claims(DesignEvidence.Grade.VERIFIED).isEmpty(),
                    "" + DesignEvidence.claims(DesignEvidence.Grade.VERIFIED).size());
        }

        System.out.println("== 3. SeedDeriver 那条误读被标为 UNKNOWN ==");
        {
            List<DesignEvidence.Claim> unknown =
                    DesignEvidence.claims(DesignEvidence.Grade.UNKNOWN);
            ok("存在 UNKNOWN 等级的依据", !unknown.isEmpty(), "" + unknown.size());
            boolean foundMisread = false;
            for (DesignEvidence.Claim c : unknown) {
                if (c.text.contains("9 位") && c.note.contains("误读")) foundMisread = true;
            }
            ok("「9 位口令 → 手机号派生」被标为已知误读", foundMisread, "");
        }

        System.out.println("== 4. 有测试支撑的依据被标为 REPRODUCIBLE ==");
        {
            List<DesignEvidence.Claim> rep =
                    DesignEvidence.claims(DesignEvidence.Grade.REPRODUCIBLE);
            ok("存在 REPRODUCIBLE 等级的依据", rep.size() >= 2, "" + rep.size());
            boolean hasLayer = false, hasId = false;
            for (DesignEvidence.Claim c : rep) {
                if (c.text.contains("三层分级")) hasLayer = true;
                if (c.text.contains("SHA-256")) hasId = true;
            }
            ok("三层分级被标为 REPRODUCIBLE", hasLayer, "");
            ok("候选身份被标为 REPRODUCIBLE", hasId, "");
        }

        System.out.println("== 5. 8 处源码引用都已加证据等级标注 ==");
        {
            String[][] targets = {
                    {"audit/SeedModel.java", "RECORDED"},
                    {"audit/SeedDeriver.java", "UNKNOWN"},
                    {"audit/TargetDictBuilder.java", "RECORDED"},
                    {"audit/BuiltinDicts.java", "RECORDED"},
                    {"audit/CostMeter.java", "RECORDED"},
                    {"audit/SourceRank.java", "RECORDED"},
                    {"audit/DictGenerator.java", "RECORDED"},
                    {"Prefs.java", "RECORDED"},
            };
            for (String[] t : targets) {
                String src = read(t[0]);
                boolean has = src != null && src.contains("证据等级：" + t[1]);
                ok(t[0] + " 标注为 " + t[1], has, "");
            }
        }

        System.out.println("== 6. 标注里必须写明「不可复核」（RECORDED 类）==");
        {
            String[] recordedFiles = {
                    "audit/SeedModel.java", "audit/TargetDictBuilder.java",
                    "audit/BuiltinDicts.java", "audit/CostMeter.java",
                    "audit/SourceRank.java", "audit/DictGenerator.java", "Prefs.java",
            };
            for (String f : recordedFiles) {
                String src = read(f);
                ok(f + " 明确写了「不可复核」",
                        src != null && src.contains("不可复核"), "");
            }
        }

        System.out.println("== 7. 误读那一处明确写了「误读」而不是含糊带过 ==");
        {
            String src = read("audit/SeedDeriver.java");
            ok("SeedDeriver 写明「误读」", src != null && src.contains("误读"), "");
            ok("SeedDeriver 写明「长度分布」不能推出「来源结论」",
                    src != null && src.contains("长度分布"), "");
            ok("SeedDeriver 说明本轮未删（保守）",
                    src != null && src.contains("本轮未删"), "");
        }

        System.out.println("== 8. 行为未被改动（保守处置的证据）==");
        {
            String sm = read("audit/SeedModel.java");
            ok("SSID 派生仍默认关", sm != null && sm.contains("public boolean useSsid = false"), "");

            String prefs = read("Prefs.java");
            /* 2026-12-05 方案 B：预算不再由用户调，改为内部安全阀 DERIVE_CAP。
             * 断言从「默认值 120」改为「有内部上限且 deriveBudget 恒返回它」——
             * 这才是当前设计意图（候选量由画像内容决定，不由用户设定）。 */
            ok("派生上限为内部安全阀（用户不可调）",
                    prefs != null && prefs.contains("DERIVE_CAP = ")
                            && prefs.contains("return DERIVE_CAP;"), "");
            ok("预算滑块已从设置页移除",
                    prefs != null && prefs.contains("BUDGET_CHOICES = {}"), "");

            /* 内置表清单仍是精选版：ITEMS 里只注册小表，大表只出现在
             * OBSOLETE_NAMES（待回收名单）里 —— 那个名单的作用是**删除**它们。 */
            String bd = read("audit/BuiltinDicts.java");
            boolean hasCore = bd != null && bd.contains("wpa_top62.txt");
            boolean bigInObsolete = bd != null
                    && bd.contains("OBSOLETE_NAMES")
                    && bd.contains("04 内置英文单词.txt");
            // 大表不得出现在 ITEMS.add(...) 里
            boolean bigRegistered = bd != null
                    && bd.contains("new Item(\"words.txt\"")
                    || (bd != null && bd.contains("new Item(\"04 "));
            ok("内置清单仍保留精选小表", hasCore, "");
            ok("大表只出现在待回收名单，未被注册", bigInObsolete && !bigRegistered, "");
        }

        System.out.println("== 9. DesignEvidence 与 EvidenceGrade 是两个不同的东西 ==");
        {
            // 命名撞车过一次（本轮差点覆盖掉判定证据模型），必须钉住
            String de = read("audit/DesignEvidence.java");
            String eg = read("audit/EvidenceGrade.java");
            ok("DesignEvidence 存在且是设计依据", de != null
                    && de.contains("class DesignEvidence")
                    && de.contains("设计依据"), "");
            ok("EvidenceGrade 仍是判定证据强度", eg != null
                    && eg.contains("class EvidenceGrade")
                    && eg.contains("证据强度"), "");
            ok("DesignEvidence 注释里说明了与 EvidenceGrade 的区别",
                    de != null && de.contains("不是一回事"), "");
            ok("EvidenceGrade 的 Level 枚举仍在（未被覆盖）",
                    eg != null && eg.contains("enum Level"), "");
        }

        System.out.println();
        System.out.println("== 结果: " + pass + " 通过 / " + fail + " 失败 ==");
        System.out.println("   覆盖: DesignEvidence 分级模型 / 8 处源码标注 / 误读标注");
        System.out.println("         「不可复核」措辞 / 行为未改动 / 命名不撞车");
        if (fail > 0) System.exit(1);
    }

    private static boolean nonEmptyLabels() {
        for (DesignEvidence.Grade g : DesignEvidence.Grade.values()) {
            if (DesignEvidence.label(g) == null || DesignEvidence.label(g).isEmpty()) return false;
        }
        return true;
    }
}
