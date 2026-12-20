package io.github.wlmosv_png.wpaforge.wps;

/**
 * {@link WpsLogManager} 的分级能力测试（1.9.106）。
 *
 * <h3>为什么要它</h3>
 * 旧日志只有一个绿色 TextView + 对行内容做子串匹配的「结论」筛选。
 * 那是把语义寄存在文案里：改一句提示语，筛选就静默失效，
 * 而且没有任何测试会发现。
 *
 * <p>这里钉死新契约：
 * <ol>
 *   <li>级别是可查询的字段，不是从文本猜出来的；</li>
 *   <li>筛选按 {@code level >= min}，与文案无关；</li>
 *   <li>旧式 {@code log(String)} 仍能推断出合理的 tag/级别（兼容 200+ 调用点）；</li>
 *   <li>有界缓冲不丢最新一行，并计数丢弃行。</li>
 * </ol>
 */
public final class WpsLogLevelTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    public static void main(String[] args) {
        System.out.println("=== WpsLogManager 分级 ===");

        // ── 1. 显式级别可查、可筛 ───────────────────────────────────────
        {
            WpsLogManager m = new WpsLogManager();
            m.log(WpsLogManager.Level.DEBUG, "dbg", "a", 1000L);
            m.log(WpsLogManager.Level.INFO, "i", "b", 2000L);
            m.log(WpsLogManager.Level.OK, "ok", "c", 3000L);
            m.log(WpsLogManager.Level.WARN, "w", "d", 4000L);
            m.log(WpsLogManager.Level.ERR, "e", "e", 5000L);

            ok("全部 5 条", m.all().size() == 5, "" + m.all().size());
            ok("INFO 及以上 4 条", m.count(WpsLogManager.Level.INFO) == 4,
                    "" + m.count(WpsLogManager.Level.INFO));
            ok("WARN 及以上 2 条", m.count(WpsLogManager.Level.WARN) == 2,
                    "" + m.count(WpsLogManager.Level.WARN));
            ok("ERR 精确 1 条", m.countOf(WpsLogManager.Level.ERR) == 1,
                    "" + m.countOf(WpsLogManager.Level.ERR));

            String warnOnly = m.render(WpsLogManager.Level.WARN);
            ok("按 WARN 筛只剩 w/e 两条",
                    warnOnly.contains("[w] d") && warnOnly.contains("[e] e")
                            && !warnOnly.contains("[i] b"),
                    warnOnly);
            ok("筛出的行仍带时间戳", warnOnly.contains("00:00:04"), warnOnly);
        }

        // ── 2. 筛选与文案无关（这是升级的核心理由）────────────────────
        {
            WpsLogManager m = new WpsLogManager();
            /* 一行「结论」文案但级别是过程 → 必须被 WARN 筛掉；
             * 一行普通文案但级别是错误 → 必须被筛进来。 */
            m.log(WpsLogManager.Level.INFO, "x", "结论：这条其实只是过程", 1000L);
            m.log(WpsLogManager.Level.ERR, "y", "plain words", 2000L);
            String s = m.render(WpsLogManager.Level.WARN);
            ok("级别优先于文案：含「结论」的 INFO 被筛掉", !s.contains("这条其实只是过程"), s);
            ok("级别优先于文案：无关键字的 ERR 被保留", s.contains("plain words"), s);
        }

        // ── 3. 旧调用点兼容：tag 与级别从内容推断 ─────────────────────
        {
            ok("tag 从 [任务] 前缀取",
                    "任务".equals(WpsLogManager.inferTag("[任务] 创建 wps-1")), "");
            ok("长前缀不当成 tag", "".equals(WpsLogManager.inferTag("[这是一个很长的前缀超过十二个字] x")), "");
            ok("不以 [ 开头 → 无 tag", "".equals(WpsLogManager.inferTag("普通一行")), "");
            ok("[err] → ERR",
                    WpsLogManager.inferLevel("[err] java.io.IOException") == WpsLogManager.Level.ERR, "");
            ok("「失败」→ ERR",
                    WpsLogManager.inferLevel("[能力] 读取失败") == WpsLogManager.Level.ERR, "");
            ok("[!] → WARN",
                    WpsLogManager.inferLevel("[!] 该目标已被判打不动") == WpsLogManager.Level.WARN, "");
            ok("「跳过」→ WARN",
                    WpsLogManager.inferLevel("拆半已跳过") == WpsLogManager.Level.WARN, "");
            ok("「命中」→ OK",
                    WpsLogManager.inferLevel("[结果] 命中 12345670") == WpsLogManager.Level.OK, "");
            ok("普通过程 → INFO",
                    WpsLogManager.inferLevel("[i] 读取 AP 的 WPS 能力") == WpsLogManager.Level.INFO, "");

            WpsLogManager m = new WpsLogManager();
            m.log("[err] boom", 1000L);
            m.log("[i] step", 2000L);
            ok("旧写法写入后也能按级别筛",
                    m.render(WpsLogManager.Level.WARN).contains("boom")
                            && !m.render(WpsLogManager.Level.WARN).contains("step"), "");
        }

        // ── 4. 有界缓冲：丢最旧、留最新、有计数 ───────────────────────
        {
            WpsLogManager m = new WpsLogManager();
            StringBuilder pad = new StringBuilder();
            for (int i = 0; i < 200; i++) pad.append('x');
            for (int i = 0; i < 400; i++) m.log("line-" + i + " " + pad, 1000L * i);
            ok("超出上限后有丢弃计数", m.droppedLines() > 0, "" + m.droppedLines());
            ok("最新一行一定还在", m.snapshot().contains("line-399"), "");
            ok("最旧一行已被裁掉", !m.snapshot().contains("line-0 "), "");
            ok("总长度不超过上限 + 余量",
                    m.snapshot().length() <= WpsLogManager.MAX_CHARS + 64,
                    "" + m.snapshot().length());
        }

        // ── 5. 清空 / 导出遮蔽 ─────────────────────────────────────────
        {
            WpsLogManager m = new WpsLogManager();
            m.log(WpsLogManager.Level.INFO, "凭据", "password=12345670 pin=12345670", 1000L);
            String red = m.exportRedacted();
            ok("口令形态被遮蔽", red.contains("1***0") && !red.contains("12345670"), red);
            m.clear();
            ok("清空后为空", m.isEmpty(), "");
            ok("清空后计数归零", m.count(WpsLogManager.Level.DEBUG) == 0, "");
            ok("清空后 seq 保留（便于判断是否写过）", m.seq() > 0, "" + m.seq());
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
