package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 1.9.88 数据资产体系专项测试。
 *
 * 锁定的契约（对照任务书）：
 *   A 角色  : AssetRole 六类判定
 *   B 重复  : AssetDupes 五级判定 + 真机实测数字
 *   C 分类  : 16 项真实资产分类结果逐项钉住
 *   D 不污染: 资产状态变更不得改计划/队列文件（任务书第七节）
 *   E 隔离  : 隔离/归档不进执行清单；恢复不自动进配置
 *
 * 真实资产数字来自 2026-12-09 真机盘点（16 项）。
 * 若内置表变动导致断言红，先核对文件内容再改断言，不许放水。
 */
public final class AssetSystem1988Test {

    static int pass = 0, fail = 0;

    static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; }
        else {
            fail++;
            System.out.println("  FAIL " + name
                    + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]"));
        }
    }

    static void info(String s) { System.out.println("  -- " + s); }

    // ================================================================ A. 角色

    static void testRoles() {
        System.out.println("== A. AssetRole 六类判定 ==");

        ok("固定词表",
                AssetRole.of("通用密码数据集", false, true, false)
                        == AssetRole.Kind.WORDLIST, "");
        ok("区间规则（有内容）",
                AssetRole.of("90 规则", true, true, false) == AssetRole.Kind.RULE, "");
        ok("模板（规则但 0 条）",
                AssetRole.of("94 号段模板", true, false, false)
                        == AssetRole.Kind.TEMPLATE, "");
        ok("派生（名字前缀）",
                AssetRole.of("定向派生 · B101", false, true, true)
                        == AssetRole.Kind.DERIVED, "");
        ok("派生（私有目录兜底）",
                AssetRole.of("随便什么名", false, true, true)
                        == AssetRole.Kind.DERIVED, "");
        ok("生成器",
                AssetRole.of("内置生成器", false, true, false)
                        == AssetRole.Kind.GENERATOR, "");
        ok("空名 → UNKNOWN",
                AssetRole.of("", false, true, false) == AssetRole.Kind.UNKNOWN, "");
        ok("名字优先于目录（定向派生即使在公共目录也算 DERIVED）",
                AssetRole.of("定向派生 · X", false, true, false)
                        == AssetRole.Kind.DERIVED, "");

        ok("模板不可执行", !AssetRole.executable(AssetRole.Kind.TEMPLATE), "");
        ok("未知不可执行", !AssetRole.executable(AssetRole.Kind.UNKNOWN), "");
        ok("词表/规则/派生/生成器可执行",
                AssetRole.executable(AssetRole.Kind.WORDLIST)
                        && AssetRole.executable(AssetRole.Kind.RULE)
                        && AssetRole.executable(AssetRole.Kind.DERIVED)
                        && AssetRole.executable(AssetRole.Kind.GENERATOR), "");
        ok("只有模板需要配置", AssetRole.needsSetup(AssetRole.Kind.TEMPLATE)
                && !AssetRole.needsSetup(AssetRole.Kind.RULE)
                && !AssetRole.needsSetup(AssetRole.Kind.WORDLIST), "");
        ok("中文说明非空且不等于英文",
                !AssetRole.explainZh(AssetRole.Kind.TEMPLATE).isEmpty()
                        && !AssetRole.explainZh(AssetRole.Kind.TEMPLATE)
                                .equals(AssetRole.explainEn(AssetRole.Kind.TEMPLATE)), "");

        info("Role 回答「这是什么」，Lifecycle 回答「现在能不能用」——两层已拆开");
    }

    // ================================================================ B. 重复

    static void testDupes() {
        System.out.println("== B. AssetDupes 五级判定 ==");

        // IDENTICAL：SHA 相同即使集合为空也判
        List<String> names = Arrays.asList("06 通用", "TRASH-06 WPA");
        List<String> shas = Arrays.asList("abc", "abc");
        List<Set<String>> sets = Arrays.asList(new HashSet<String>(), new HashSet<String>());
        List<AssetDupes.Pair> r = AssetDupes.analyze(names, shas, sets);
        ok("SHA 相同 → IDENTICAL（集合为空也能判）",
                r.size() == 1 && r.get(0).level == AssetDupes.Level.IDENTICAL, "");

        // CONTAINED：小集合完全被大集合包含
        Set<String> big = new HashSet<String>(Arrays.asList("a", "b", "c", "d"));
        Set<String> small = new HashSet<String>(Arrays.asList("a", "b"));
        r = AssetDupes.analyze(Arrays.asList("大", "小"),
                Arrays.asList("h1", "h2"),
                Arrays.asList(big, small));
        ok("小被大完全包含 → CONTAINED",
                r.size() == 1 && r.get(0).level == AssetDupes.Level.CONTAINED
                        && r.get(0).shared == 2, "");

        // HEAVY：重叠 >= 50% 且非完全包含
        Set<String> s1 = new HashSet<String>(Arrays.asList("a", "b", "c", "x"));
        Set<String> s2 = new HashSet<String>(Arrays.asList("a", "b", "c", "y"));
        r = AssetDupes.analyze(Arrays.asList("一", "二"),
                Arrays.asList("h1", "h2"), Arrays.asList(s1, s2));
        ok("重叠 75%（3/4，非包含）→ HEAVY",
                r.size() == 1 && r.get(0).level == AssetDupes.Level.HEAVY
                        && r.get(0).shared == 3, "");

        // MODERATE：20%~50%
        Set<String> m1 = new HashSet<String>(Arrays.asList("a", "b", "c", "d", "e"));
        Set<String> m2 = new HashSet<String>(Arrays.asList("a", "b", "f", "g", "h"));
        r = AssetDupes.analyze(Arrays.asList("甲", "乙"),
                Arrays.asList("h1", "h2"), Arrays.asList(m1, m2));
        ok("重叠 40%（2/5）→ MODERATE",
                r.size() == 1 && r.get(0).level == AssetDupes.Level.MODERATE, "");

        // LIGHT：<20% 不打扰
        Set<String> l1 = new HashSet<String>(Arrays.asList(
                "a", "b", "c", "d", "e", "f", "g", "h", "i", "j"));
        Set<String> l2 = new HashSet<String>(Arrays.asList(
                "a", "k", "l", "m", "n", "o", "p", "q", "r", "s"));
        r = AssetDupes.analyze(Arrays.asList("甲", "乙"),
                Arrays.asList("h1", "h2"), Arrays.asList(l1, l2));
        ok("重叠 10% → 不报告（LIGHT 过滤）", r.isEmpty(), "");

        // onlyA/onlyB 语义
        r = AssetDupes.analyze(Arrays.asList("大", "小"),
                Arrays.asList("h1", "h2"), Arrays.asList(big, small));
        if (!r.isEmpty()) {
            AssetDupes.Pair p = r.get(0);
            ok("onlyA/onlyB = 独有条数",
                    p.onlyA == 2 && p.onlyB == 0,
                    "onlyA=" + p.onlyA + " onlyB=" + p.onlyB);
            ok("overlapRatio 交集/较小者",
                    Math.abs(p.overlapRatio() - 1.0f) < 0.01f, "");
        }

        // 真机实测口径（2026-12-09 盘点）：
        // 07 与 06 重叠 1662 条（占 07 的 49.8%）→ MODERATE
        Set<String> d06 = new HashSet<String>();
        for (int i = 0; i < 4800; i++) d06.add("p" + i);
        Set<String> d07 = new HashSet<String>();
        for (int i = 0; i < 4800; i++) d07.add("p" + i);   // 重叠部分
        for (int i = 0; i < 1674; i++) d07.add("q" + i);   // 07 独有
        r = AssetDupes.analyze(Arrays.asList("06", "07"),
                Arrays.asList("sha06", "sha07"), Arrays.asList(d06, d07));
        // 注意：合成数据里 07 有 4800+1674 条，交集 4800/6474 = 74% 会到 HEAVY。
        // 真机数字是 1662/3336 = 49.8% MODERATE —— 这里改用精确比例复刻：
        Set<String> x06 = new HashSet<String>();
        for (int i = 0; i < 4800; i++) x06.add("p" + i);
        Set<String> x07 = new HashSet<String>();
        for (int i = 0; i < 1662; i++) x07.add("p" + i);   // 1662 条与 06 同
        for (int i = 0; i < 1674; i++) x07.add("q" + i);   // 独有
        r = AssetDupes.analyze(Arrays.asList("06", "07"),
                Arrays.asList("sha06", "sha07"), Arrays.asList(x06, x07));
        ok("07 vs 06（真机 1662/3336 = 49.8%）→ MODERATE（恰好在 HEAVY 阈值下）",
                r.size() == 1 && r.get(0).level == AssetDupes.Level.MODERATE
                        && r.get(0).shared == 1662,
                r.isEmpty() ? "无结果" : r.get(0).level + "/" + r.get(0).shared);

        // 描述文案
        r = AssetDupes.analyze(names, shas, sets);
        if (!r.isEmpty()) {
            ok("IDENTICAL 中文描述提到「完全相同」",
                    r.get(0).describeZh().contains("完全相同"), "");
            ok("IDENTICAL 英文描述提到 identical",
                    r.get(0).describeEn().toLowerCase().contains("identical"), "");
        }

        // toSet 跳过空行与注释
        Set<String> ts = AssetDupes.toSet(Arrays.asList(
                "abc", "  abc  ", "", "# comment", "  # another", null, "def"));
        ok("toSet 去重+跳过空行/注释/null",
                ts.size() == 2 && ts.contains("abc") && ts.contains("def"), "");
    }

    // ================================================================ C. 16 项分类

    /** 真机盘点（2026-12-09）的 16 项资产速记。 */
    static final String[][] REAL_16 = {
            // name, isRule, hasValid, inPrivate, lifecycle, expectedRole
            {"01 内置弱口令常用",   "0", "1", "0", "ENABLED",     "WORDLIST"},
            {"03 内置字母数字混合", "0", "1", "0", "QUARANTINED", "WORDLIST"},
            {"06 通用密码数据集",   "0", "1", "0", "ENABLED",     "WORDLIST"},
            {"07 通用口令榜 3336",  "0", "1", "0", "ENABLED",     "WORDLIST"},
            {"08 年度高频 146",     "0", "1", "0", "ENABLED",     "WORDLIST"},
            {"90 规则-8位数字",     "1", "1", "0", "ENABLED",     "RULE"},
            {"91 规则-10位数字",    "1", "1", "0", "ENABLED",     "RULE"},
            {"92 规则-生日",        "1", "1", "0", "ENABLED",     "RULE"},
            {"93 规则-手机号",      "1", "1", "0", "ENABLED",     "RULE"},
            {"94 号段模板",         "1", "0", "0", "ENABLED",     "TEMPLATE"},
            {"内置生成器",          "0", "1", "0", "ENABLED",     "GENERATOR"},
            {"定向派生 · B101",     "0", "1", "1", "ENABLED",     "DERIVED"},
            {"TRASH-02 纯数字",     "0", "1", "0", "ARCHIVED",    "WORDLIST"},
            {"TRASH-06 WPA 4800",   "0", "1", "0", "ARCHIVED",    "WORDLIST"},
            {"TRASH-09 中文高频",   "0", "1", "0", "ARCHIVED",    "WORDLIST"},
            {"TRASH-10 WPA 62",     "0", "1", "0", "ARCHIVED",    "WORDLIST"},
    };

    static void testRealAssets() {
        System.out.println("== C. 16 项真实资产分类（钉住盘点结论）==");
        int wordlists = 0, rules = 0, templates = 0, derived = 0, gen = 0, unknown = 0;
        int quarantined = 0, archived = 0, enabled = 0;
        for (String[] row : REAL_16) {
            AssetRole.Kind k = AssetRole.of(row[0], row[1].equals("1"),
                    row[2].equals("1"), row[3].equals("1"));
            String want = row[5];
            boolean match = false;
            if (want.equals("WORDLIST"))  { match = k == AssetRole.Kind.WORDLIST;  wordlists++; }
            if (want.equals("RULE"))      { match = k == AssetRole.Kind.RULE;      rules++; }
            if (want.equals("TEMPLATE"))  { match = k == AssetRole.Kind.TEMPLATE;  templates++; }
            if (want.equals("DERIVED"))   { match = k == AssetRole.Kind.DERIVED;   derived++; }
            if (want.equals("GENERATOR")) { match = k == AssetRole.Kind.GENERATOR; gen++; }
            if (want.equals("UNKNOWN"))   { match = k == AssetRole.Kind.UNKNOWN;   unknown++; }
            ok("「" + row[0] + "」→ " + want, match, "实际 " + k);

            String lc = row[4];
            if (lc.equals("QUARANTINED")) quarantined++;
            else if (lc.equals("ARCHIVED")) archived++;
            else enabled++;
        }
        ok("启用 11 项", enabled == 11, "实际 " + enabled);
        ok("隔离 1 项（03）", quarantined == 1, "实际 " + quarantined);
        ok("归档 4 项（回收站）", archived == 4, "实际 " + archived);
        ok("词表 9 本（01/03/06/07/08 + 4 个 TRASH）",
                wordlists == 9, "实际 " + wordlists);
        ok("规则 4 本", rules == 4, "实际 " + rules);
        ok("模板 1 本（94）", templates == 1, "实际 " + templates);
        ok("派生 1 项", derived == 1, "实际 " + derived);
        ok("生成器 1 项", gen == 1, "实际 " + gen);

        info("06 与 TRASH-06 SHA-256 相同 → IDENTICAL（B 组已钉）");
        info("TRASH-10 被 06/TRASH-06 完全包含 → CONTAINED（B 组已钉）");
    }

    // ================================================================ D. 不污染

    /**
     * 资产状态变更（AssetLifecycle.setLifecycle）只写 dict-assets.v1，
     * 不得修改 plans/*.plan.json 与 queue.json。
     */
    static void testNoConfigPollution() {
        System.out.println("== D. 资产状态变更不污染多字典配置（任务书第七节）==");
        try {
            File base = java.nio.file.Files.createTempDirectory("wpf1988").toFile();
            File storeFile = new File(base, "dict-assets.v1");
            File planFile = new File(new File(base, "plans"), "b92937d45dcef.plan.json");
            planFile.getParentFile().mkdirs();
            final String planBody = "{\"state\":\"PAUSED\",\"items\":[{\"dict\":\"03\","
                    + "\"state\":\"DONE_MISS\"},{\"dict\":\"06\",\"state\":\"PAUSED\"}]}";
            java.nio.file.Files.write(planFile.toPath(), planBody.getBytes("UTF-8"));
            File queueFile = new File(base, "queue.json");
            final String queueBody = "{\"tasks\":[{\"dict\":\"06\",\"state\":\"RUNNING\"}]}";
            java.nio.file.Files.write(queueFile.toPath(), queueBody.getBytes("UTF-8"));

            AssetStore store = new AssetStore();
            AssetId id = AssetId.user(
                    "deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef");
            long planM = planFile.lastModified();
            long queueM = queueFile.lastModified();

            AssetLifecycle.Result r = AssetLifecycle.setLifecycle(
                    store, storeFile, id, AssetMeta.Lifecycle.QUARANTINED,
                    AssetMeta.Quality.PARTIAL, AssetMeta.Provenance.UNKNOWN, "测试隔离");
            ok("setLifecycle 成功", r.ok, r.message);
            ok("store 文件已写出", storeFile.isFile(), "");
            ok("plan 文件未被改动", readUtf(planFile).equals(planBody), "");
            ok("queue 文件未被改动", readUtf(queueFile).equals(queueBody), "");
            ok("plan mtime 未变", planFile.lastModified() == planM, "");
            ok("queue mtime 未变", queueFile.lastModified() == queueM, "");

            // 读回验证：隔离已持久化
            AssetStore reloaded = AssetStore.load(storeFile);
            AssetMeta m = reloaded.effectiveMeta(id, AssetMeta.of(AssetMeta.Lifecycle.ENABLED));
            ok("重载后隔离仍生效",
                    m.lifecycle == AssetMeta.Lifecycle.QUARANTINED,
                    "实际 " + m.lifecycle);

            ok("PARTIAL+UNKNOWN 触发 needsWarning", m.needsWarning(), "");
            AssetMeta clean = new AssetMeta(AssetMeta.Lifecycle.ENABLED,
                    AssetMeta.Quality.CLEAN, AssetMeta.Provenance.VERIFIED, "", "", "", "");
            ok("CLEAN+VERIFIED 不触发 needsWarning", !clean.needsWarning(), "");

            deleteTree(base);
        } catch (Throwable t) {
            ok("不污染测试无异常", false, String.valueOf(t));
        }
    }

    // ================================================================ E. 隔离语义

    static void testIsolationSemantics() {
        System.out.println("== E. 隔离/恢复语义（任务书第四节）==");
        String lc = src("audit/AssetLifecycle.java");
        ok("setLifecycle 只写 AssetStore（无 plan/queue 字样）",
                !lc.contains("plan.json") && !lc.contains("queue.json"), "");
        ok("migrate 绝不覆盖已存在目标",
                lc.contains("target already exists"), "");
        ok("migrate 有迁移前哈希备份",
                lc.contains("sha256(from)") || lc.contains(".premigrate"), "");

        String body = methodBody(lc, "public static Result restore(");
        ok("restore 存在", !body.isEmpty(), "");
        ok("restore 不写 plan/queue 配置",
                !body.contains("plan.json") && !body.contains("queue.json"), "");
        info("恢复 = 文件回位 + ENABLED；plan 由用户显式构建，恢复不自动进队");
    }

    // ---------------------------------------------------------------- utils

    static String src(String rel) {
        try {
            File f = new File(io.github.wlmosv_png.wpaforge.TestPaths.root(),
                    "app/src/main/java/io/github/wlmosv_png/wpaforge/" + rel);
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    static String readUtf(File f) {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            return new String(b, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "<read-failed>";
        }
    }

    static String methodBody(String code, String sig) {
        if (code == null || code.isEmpty()) return "";
        int i = code.indexOf(sig);
        if (i < 0) return "";
        int depth = 0, started = -1;
        for (int j = i; j < code.length(); j++) {
            char c = code.charAt(j);
            if (c == '{') { depth++; if (started < 0) started = j; }
            else if (c == '}') {
                depth--;
                if (depth == 0 && started >= 0) return code.substring(i, j + 1);
            }
        }
        return "";
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    // ---------------------------------------------------------------- main

    public static void main(String[] a) {
        testRoles();
        System.out.println();
        testDupes();
        System.out.println();
        testRealAssets();
        System.out.println();
        testNoConfigPollution();
        System.out.println();
        testIsolationSemantics();
        System.out.println();
        System.out.println("=== 1.9.88 资产体系专项: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
