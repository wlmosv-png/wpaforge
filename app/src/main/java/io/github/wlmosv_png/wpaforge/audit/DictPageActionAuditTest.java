package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.TestPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 字典管理页「动作级」回归（1.9.116）—— 2026-12-20 在虚拟屏逐项操作后抓到的 5 个 bug。
 *
 * <h3>怎么测出来的</h3>
 * 在虚拟屏把字典管理页每个可点元素都点一遍：计划卡片（展开/收起、↑↓×、加入选中、
 * 清空、三个开关）、筛选、排序、行点击(看内容)、行长按(多选)、行菜单(移除/编辑/
 * 统计/重命名/复制/删除)、搜索、资产中心。
 *
 * <h3>共同病根</h3>
 * 与前一轮（破解页）同族：**显示依赖一个可能过期或为 0 的缓存，而不去查真实来源**。
 */
public class DictPageActionAuditTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name
                + (detail == null || detail.isEmpty() ? "" : "  [" + detail + "]")); }
    }

    private static void ok(String name, boolean cond) { ok(name, cond, ""); }

    private static String stripComments(String src) {
        if (src == null) return "";
        StringBuilder out = new StringBuilder(src.length());
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String code(String rel) {
        try {
            return stripComments(new String(Files.readAllBytes(
                    Paths.get(TestPaths.javaSrcRoot() + rel)), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "";
        }
    }

    private static String body(String src, String signature) {
        int i = src.indexOf(signature);
        if (i < 0) return "";
        int j = src.length();
        for (String stop : new String[]{"\n    private ", "\n    public ", "\n    /**"}) {
            int k = src.indexOf(stop, i + signature.length());
            if (k > 0 && k < j) j = k;
        }
        return src.substring(i, j);
    }

    public static void main(String[] a) {
        System.out.println("=== 字典管理页动作级回归 ===");

        String da = code("io/github/wlmosv_png/wpaforge/DictActivity.java");
        String dp = code("io/github/wlmosv_png/wpaforge/audit/DictPlan.java");
        ok("源码可读", !da.isEmpty() && !dp.isEmpty());

        // ── A 计划卡片不显示终态 ─────────────────────────────────────
        System.out.println("-- A 计划「已结束」在字典管理页被说成「当前第 N 本」--");
        ok("摘要行由状态推导（唯一构造点）",
                da.contains("planSummaryText(p)") && !da.contains("+ \" · 当前第 \" + p.displayIndex()"),
                "一律「当前第 N 本」→ 与破解页「已结束」互相打脸");
        String sum = body(da, "private String planSummaryText(DictPlan p)");
        ok("终态分支存在", sum.contains("p.state.isTerminal()"),
                "终态仍说「当前第 1 本 · 进度 0%」");
        ok("终态不说「当前第 N 本」", !sum.contains("当前第"));
        ok("终态指出下一步（重置进度）",
                sum.contains("重置进度") || sum.contains("reset progress"),
                "用户看完不知道还能不能跑");
        ok("运行/暂停各有分支",
                sum.contains("p.state == DictPlan.State.RUNNING")
                        && sum.contains("p.state == DictPlan.State.PAUSED"));

        // ── B 计划成员条数为 0 ──────────────────────────────────────
        System.out.println("-- B 成员显示「0/0」，而同屏列表写着「20 万条」--");
        ok("有按需回填（heal）", da.contains("healPlanItemSizes(p)"));
        String heal = body(da, "private int healPlanItemSizes(DictPlan p)");
        ok("缺条数时现场数文件",
                heal.contains("DictStore.count(f)"),
                "只在加入时填一次 → 历史成员永远 0");
        ok("只在确实有变化时落盘", heal.contains("if (healed > 0) p.save("),
                "每次刷新都写盘");
        ok("渲染前先补齐", body(da, "private void renderPlanCard()")
                .indexOf("healPlanItemSizes(p)") < body(da, "private void renderPlanCard()")
                        .indexOf("hint.setText("),
                "先渲染后补 = 这一帧还是 0/0");

        // ── C 加入计划后不清空多选 ──────────────────────────────────
        System.out.println("-- C 「加入选中」后「已选 N 本」一直挂着 --");
        /* 钉语义：加入成功 = 回到「非多选」态（而不是钉某一行清理代码）。
         * 第一版钉的是 selected.clear()，改成 exitSelectMode() 后就假红 ——
         * 这正是本仓反复踩的坑，见 PlanModeMatrixTest 的说明。 */
        final String addPlan = body(da, "private void addEntriesToPlan(");
        ok("加入成功后回到非多选态",
                addPlan.contains("exitSelectMode()"),
                "顶部汇总被「已选 N 本」顶掉，再点一次毫无反应");
        ok("加入失败不清选中",
                !addPlan.contains("selected.clear()"),
                "被拒/重复时把用户的勾选清掉，等于让他重选一遍");

        // ── C2 退出多选只归零一半 ───────────────────────────────────
        System.out.println("-- C2 顶部停在「已选 0 本」--");
        String exitSel = body(da, "private void exitSelectMode()");
        ok("退出多选收敛成一个方法",
                exitSel.contains("selectMode = false") && exitSel.contains("selected.clear()"),
                "只清一半 → 汇总不回退");
        ok("加入计划走它", body(da, "private void addEntriesToPlan(").contains("exitSelectMode()"),
                "只 selected.clear() → 「已选 0 本」");
        ok("删除选中走它", body(da, "private void confirmDeleteSelected()").contains("exitSelectMode()"),
                "两条路径各写一遍就会漏");

        // ── D 「20 万 条」多一个空格 ────────────────────────────────
        System.out.println("-- D 万级条数后面多一个空格 --");
        ok("条数+单位收敛成一个方法", da.contains("private static String fmtCountUnit(int n)"),
                "各拼各的 → 「20 万 条」");
        ok("metaLine 用它", da.contains("append(fmtCountUnit(e.lineCount))"),
                "还在 fmtCount(n) + \" 条\"");

        // ── E stateLabel 英文界面出中文 ─────────────────────────────
        System.out.println("-- E 英文界面显示「plan finished (已停止)」--");
        String sl = body(dp, "public static String stateLabel(State s)");
        ok("stateLabel 是双语",
                sl.contains("L.s(\"已停止\"") || sl.contains("L.s(\"已停止\", \"stopped\")"),
                "8 个调用点都把它拼进 L.s 的双语串里");
        ok("DictPlan 引入了 L", dp.contains("import io.github.wlmosv_png.wpaforge.L;"));

        // ── F 移除计划成员用过期下标 ────────────────────────────────
        System.out.println("-- F 「从计划移除」静默失败 --");
        ok("DictPlan 有按路径移除", dp.contains("public int removeByPath(String path)"));
        String tog = body(da, "private void togglePlanMembership(");
        ok("移除去实时读盘 + 按路径删",
                tog.contains("DictPlan.load(") && tog.contains("removeByPath(path)"),
                "用渲染快照的下标，磁盘一变就静默 false");
        ok("移除成功有反馈", tog.contains("已从计划移除"),
                "点了没反应，用户以为坏了");

        // ── G 终态成员在读入时也收敛 ────────────────────────────────
        System.out.println("-- G 历史遗留的「终态+成员已暂停」--");
        ok("字典管理读入即收敛", heal.contains("settleMembers()"));
        ok("破解页管理弹窗同样收敛",
                code("io/github/wlmosv_png/wpaforge/MainActivity.java")
                        .contains("if (p.state.isTerminal() && p.settleMembers() > 0)"),
                "只挂 apply/planStop 两条写入路径 → 历史数据永远修不掉");

        // ── I 目录降级导致字典「消失」 ──────────────────────────────
        System.out.println("-- I 目录降级后公共目录里的字典看不见了 --");
        String ds = code("io/github/wlmosv_png/wpaforge/audit/DictStore.java");
        ok("DictStore 有可读目录集合", ds.contains("public static List<File> readableDirs(Context ctx)"));
        String rd = body(ds, "public static List<File> readableDirs(Context ctx)");
        ok("覆盖公共 Download", rd.contains("/sdcard/Download/WPAForge-dict"));
        ok("覆盖应用专属外部目录", rd.contains("getExternalFilesDir(\"dict\")"));
        ok("覆盖内部目录", rd.contains("getFilesDir(), \"WPAForge-dict\""));
        ok("defaultDir 排在最前（同名以当前目录为准）",
                rd.indexOf("defaultDir(ctx)") > 0
                        && rd.indexOf("defaultDir(ctx)") < rd.indexOf("/sdcard/Download"),
                "顺序错 → 同名文件取到旧目录那份");
        ok("scanBoth 遍历全部可读目录",
                body(ds, "public static List<Entry> scanBoth(Context ctx)")
                        .contains("readableDirs(ctx)"),
                "旧实现 = defaultDir + privateDir → 降级后漏掉整批字典");
        ok("读判据不要求可写",
                ds.contains("private static boolean isReadableDir(File dir)"),
                "用 ensureWritable 判读 → 属主不是自己就判成「没有字典」");

        System.out.println();
        System.out.println("=== DictPageActionAuditTest: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
