package io.github.wlmosv_png.wpaforge.audit;

/**
 * 1.9.81 整改回归测试（2026-12-05）。
 *
 * <p>钉住本轮三个修复点：
 * <ol>
 *   <li><b>WPS 页不自动扫描</b> —— 源码里 buildWpsTab 末尾不得有 doWpsScan()；</li>
 *   <li><b>统计分两维度</b> —— 生命周期与质量/来源不得写成同级列表；</li>
 *   <li><b>字典页头部不再多占整行</b> —— 数据集中心不得用 MATCH_PARENT 独占一行。</li>
 * </ol>
 *
 * <p>为什么用源码扫描而不是运行时断言：这三条都是「结构约束」
 * （不该出现的调用、不该并列的字段、不该用的布局参数），
 * 运行时断言看不到它们，只有源码扫描能钉住。
 */
public final class DictAudit1981Test {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) pass++;
        else {
            fail++;
            System.out.println("  FAIL " + name + (detail.isEmpty() ? "" : "  → " + detail));
        }
    }

    private static String read(String rel) {
        try {
            java.io.File f = new java.io.File(
                    io.github.wlmosv_png.wpaforge.TestPaths.javaSrcRoot(), rel);
            return new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** 取一个方法的正文（从签名到下一个同级方法或类尾）。 */
    private static String methodBody(String src, String sig) {
        int a = src.indexOf(sig);
        if (a < 0) return "";
        // 找配对的大括号
        int i = src.indexOf('{', a);
        if (i < 0) return "";
        int depth = 0;
        for (int j = i; j < src.length(); j++) {
            char c = src.charAt(j);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(a, j + 1);
            }
        }
        return "";
    }

    public static void main(String[] a) {
        String ma = read("io/github/wlmosv_png/wpaforge/MainActivity.java");
        String da = read("io/github/wlmosv_png/wpaforge/DictActivity.java");
        ok("读到 MainActivity", !ma.isEmpty(), "");
        ok("读到 DictActivity", !da.isEmpty(), "");

        System.out.println("== 1. WPS 页不自动扫描 ==");
        {
            String body = methodBody(ma, "private void buildWpsTab()");
            ok("buildWpsTab 存在", !body.isEmpty(), "");
            // 去掉注释后再判，避免注释里提到 doWpsScan 造成误判
            String code = body.replaceAll("(?s)/\\*.*?\\*/", "")
                    .replaceAll("(?m)//.*$", "");
            /* 断言必须区分「无条件调用」与「点击回调」。
             *
             * 第一版断言写成「body 里不含 doWpsScan()」—— 但按钮接线
             * `scanBtn.setOnClickListener(v -> doWpsScan())` 本来就该在
             * buildWpsTab 里，那是**用户主动触发**的唯一入口。
             * 断言过严会把正确实现判成失败。
             *
             * 正确判据：把 setOnClickListener 的 lambda 从代码里剥掉，
             * 剩下的部分不允许再出现 doWpsScan()。 */
            String withoutListeners = code.replaceAll(
                    "(?s)\\.setOnClickListener\\([^)]*?\\)\\)", "");
            ok("buildWpsTab 内**没有**无条件 doWpsScan() 调用",
                    !withoutListeners.contains("doWpsScan()"), "仍有自动扫描");
            ok("buildWpsTab 内有 showWpsNotScanned()（初始状态明确）",
                    code.contains("showWpsNotScanned()"), "");
            ok("showWpsNotScanned 方法存在",
                    ma.contains("private void showWpsNotScanned()"), "");
            ok("初始文案含「尚未扫描」",
                    ma.contains("尚未扫描") && ma.contains("Not scanned yet"), "");
        }

        System.out.println("== 2. 扫描仍可由用户主动触发 ==");
        {
            ok("扫描按钮接线仍在",
                    ma.contains("scanBtn.setOnClickListener(v -> doWpsScan())"), "");
            String body = methodBody(ma, "private void doWpsScan()");
            ok("doWpsScan 存在且非空", !body.isEmpty(), "");
            ok("doWpsScan 有运行中守卫", body.contains("isRunning()"), "");
        }

        System.out.println("== 3. 统计分两维度 ==");
        {
            String body = methodBody(da, "private void showAssetHub()");
            ok("showAssetHub 存在", !body.isEmpty(), "");
            String code = body.replaceAll("(?s)/\\*.*?\\*/", "")
                    .replaceAll("(?m)//.*$", "");
            /* 1.9.88 起本页改成「按用途分组」的四段式：
             *   【能直接用的字典】【需要先配置才能用的】
             *   【已经不参与执行的】【需要留意的】
             *
             * 原 1.9.81 的契约是「生命周期 / 其中需要留意」两段。
             * 名字变了，但**要钉的那根骨头没变**：
             *   「能不能用」和「数据本身可不可信」必须是两个不同的分组维度，
             *   不许写成同一行里的「· 待审查: N」并列列表。
             * 所以断言跟着新文案改，判据仍是维度分离。 */
            ok("有「能直接用的字典」分组标题",
                    code.contains("【能直接用的字典】")
                            && code.contains("[Directly usable dictionaries]"), "");
            ok("有「需要先配置才能用的」分组标题",
                    code.contains("【需要先配置才能用的】")
                            && code.contains("[Need setup first]"), "");
            ok("有「已经不参与执行的」分组标题",
                    code.contains("【已经不参与执行的】")
                            && code.contains("[Not in execution]"), "");
            ok("有「需要留意的」分组标题（质量/来源维度独立成段）",
                    code.contains("【需要留意的】")
                            && code.contains("[Worth checking]"), "");
            ok("写明「资产数 ≠ 可用字典数」",
                    code.contains("资产数 ≠ 可用字典数")
                            || code.contains("Items ≠ runnable"), "");
            ok("有可执行小计与总数核对",
                    code.contains("usable") && code.contains("小计"), "");
            ok("可执行小计排除了规则模板",
                    code.contains("wordlists + rules + derived + generator"), "");
            ok("生命周期不再是唯一维度（出现用途角色计数）",
                    code.contains("rules") && code.contains("templates")
                            && code.contains("quarantined"), "");
            ok("不再把 warn 与 enabled 写成同级「·」列表",
                    !code.contains("· 待审查: "), "仍有同级列表");
        }

        System.out.println("== 4. 字典页头部不再多占整行 ==");
        {
            String body = methodBody(da, "private void buildUi()");
            ok("buildUi 存在", !body.isEmpty(), "");
            String code = body.replaceAll("(?s)/\\*.*?\\*/", "")
                    .replaceAll("(?m)//.*$", "");
            // 数据集中心按钮必须用 weight（0, WRAP_CONTENT, 1f）而不是 MATCH_PARENT
            int hubAt = code.indexOf("showAssetHub");
            ok("找到数据集中心按钮", hubAt > 0, "");
            if (hubAt > 0) {
                // 取 hub 定义前后 400 字符
                int from = Math.max(0, hubAt - 400);
                int to = Math.min(code.length(), hubAt + 400);
                String around = code.substring(from, to);
                ok("数据集中心按钮用 weight 而非 MATCH_PARENT 独占整行",
                        around.contains(", 1f)") && !around.contains("MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);"),
                        around.replace("\n", " ").substring(0, Math.min(120, around.length())));
            }
            ok("三个按钮都用 weight=1 等分",
                    code.contains("0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f"), "");
        }

        System.out.println("== 5. 服务权威恢复有快照校验 ==");
        {
            ok("有 dict-restore-verify 线程（快照校验）",
                    ma.contains("dict-restore-verify"), "");
            ok("校验用 fileSha256 比对",
                    ma.contains("saved.fileSha256") && ma.contains("wantHash"), "");
            ok("不一致时有明确提示文案",
                    ma.contains("当前字典文件已被外部改动")
                            && ma.contains("changed on disk"), "");
        }

        System.out.println();
        System.out.println("=== 1.9.81 整改回归测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
