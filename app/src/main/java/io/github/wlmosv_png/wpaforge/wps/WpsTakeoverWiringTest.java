package io.github.wlmosv_png.wpaforge.wps;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 「接管模式」的接线与安全不变量（1.9.103）。
 *
 * <h3>为什么必须用源码级断言</h3>
 * 这一整套（自带 supplicant / 停网 / 恢复 / early-fail）只能在真机上跑，
 * 桌面 JVM 起不来 root 与 nl80211。但它们恰恰是「会不会把用户网络搞没」
 * 的地方，必须有一条回归防线。
 *
 * <p>只断言**结构性事实**（顺序、存在性、幂等设计），不复制生产逻辑。
 *
 * <h3>钉死的五条不变量</h3>
 * <ol>
 *   <li>恢复标记必须**先写**、再停网（否则崩在中间就是永久断网）；</li>
 *   <li>{@code stop()} 必须先杀 supplicant 再开 Wi-Fi 开关；</li>
 *   <li>攻击线程的 {@code finally} 第一件事是恢复网络，且在 try/catch 内；</li>
 *   <li>{@code svc} 必须用绝对路径 {@code /system/bin/svc}（本机被 busybox 劫持）；</li>
 *   <li>早期结论（AP 不收外部 PIN / 已锁定）必须能让批量立刻收工。</li>
 * </ol>
 */
public final class WpsTakeoverWiringTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("  OK   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "   " + detail); }
    }

    private static String read(String rel) {
        File f = new File(io.github.wlmosv_png.wpaforge.TestPaths.root(), rel);
        if (!f.isFile()) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int idx(String hay, String needle) {
        return hay == null || needle == null ? -1 : hay.indexOf(needle);
    }

    /** 从 from 之后找（用于跳过文档注释里出现的同名字符串）。 */
    private static int idxAfter(String hay, String needle, int from) {
        if (hay == null || needle == null || from < 0) return -1;
        return hay.indexOf(needle, from);
    }

    public static void main(String[] args) {
        System.out.println("=== WpsTakeoverWiring（接管模式安全不变量） ===");

        final String BASE = "app/src/main/java/io/github/wlmosv_png/wpaforge/";
        String nat = read(BASE + "wps/WpsNative.java");
        String bun = read(BASE + "wps/WpsBundled.java");
        String man = read(BASE + "MainActivity.java");
        String pro = read(BASE + "wps/WpsProtoLog.java");
        String hel = read(BASE + "wps/WpsHelper.java");

        ok("能读到 WpsNative", nat != null, "缺文件");
        ok("能读到 WpsBundled", bun != null, "缺文件");
        ok("能读到 MainActivity", man != null, "缺文件");
        ok("能读到 WpsProtoLog", pro != null, "缺文件");
        ok("能读到 WpsHelper", hel != null, "缺文件");
        if (nat == null || bun == null || man == null || pro == null || hel == null) {
            System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
            System.exit(1);
            return;
        }

        // ── ① 先写标记再停网 ────────────────────────────────────────────
        {
            int startBody = idx(nat, "public static boolean start(Context ctx)");
            int mark = idxAfter(nat, "setNeedRestore(ctx, true)", startBody);
            int disable = idxAfter(nat, "svc wifi disable", startBody);
            ok("① 恢复标记写在停网之前（崩在中途也能救）",
                    mark > 0 && disable > 0 && mark < disable,
                    "mark=" + mark + " disable=" + disable);
        }

        // ── ② stop() 先杀进程再开开关 ──────────────────────────────────
        {
            int body = idx(nat, "public static void stop(Context ctx)");
            int kill = idxAfter(nat, "kill -9", body);
            int enable = idxAfter(nat, "svc wifi enable", body);
            ok("② stop() 先杀 supplicant 再开 Wi-Fi（否则网卡被占着开不起来）",
                    body > 0 && kill > body && enable > kill,
                    "body=" + body + " kill=" + kill + " enable=" + enable);
        }

        // ── ③ finally 第一件事是恢复网络，且被 try/catch 包住 ─────────────
        {
            int runAtk = idx(man, "private void runWpsAttack(String bssid)");
            int finallyAt = idxAfter(man, "恢复网络永远是第一件事", runAtk);
            int restoreBlock = idxAfter(man, "if (wpsTakeoverUsed) {", runAtk);
            int restore = idxAfter(man, "WpsNative.stop(this)", runAtk);
            ok("③ 攻击线程 finally 里恢复网络，且注明「第一件事」",
                    finallyAt > runAtk && restoreBlock > finallyAt && restore > restoreBlock,
                    "finallyAt=" + finallyAt + " block=" + restoreBlock + " restore=" + restore);
            int autojoin = idxAfter(man, "setAutojoin(this, true)", runAtk);
            ok("③ 恢复网络排在「恢复自动重连」之前",
                    restoreBlock > 0 && autojoin > restore, "顺序不对");
        }

        // ── ④ svc 必须绝对路径 ─────────────────────────────────────────
        {
            ok("④ 停/开 Wi-Fi 用 /system/bin/svc 绝对路径",
                    nat.contains("/system/bin/svc wifi disable")
                            && nat.contains("/system/bin/svc wifi enable"),
                    "用了裸 svc（本机被 busybox 劫持，会静默失败）");
        }

        // ── ⑤ early-fail 能收工 ────────────────────────────────────────
        {
            ok("⑤ helper 在 ABORT_AFTER_M2D / AP_LOCKED 时提前退出批量",
                    hel.contains("EARLY_STOP=")
                            && hel.contains("WpsProtoLog.Verdict.ABORT_AFTER_M2D"),
                    "批量不会提前收工 → 会白跑 12000 次");
            ok("⑤ 界面收到 ABORT_AFTER_M2D 会置 wpsCancel（停止任务）",
                    man.contains("ABORT_AFTER_M2D.name().equals(r.proto)")
                            && man.contains("wpsCancel = true;"),
                    "UI 侧没有 early-fail 处理");
        }

        // ── ⑥ 协议判据不看 logcat ──────────────────────────────────────
        {
            ok("⑥ 接管模式从自带日志读协议（不依赖 logcat）",
                    hel.contains("WPS_PROTO_LOG") && hel.contains("readProtoTail("),
                    "仍依赖 logcat");
            ok("⑥ 注册器（我们）侧的 E-Hash 结论被识别为权威判据",
                    pro.contains("Enrollee proved knowledge of the first half")
                            && pro.contains("E-Hash1 derived from E-S1 does not match"),
                    "没有解析 E-Hash 结论");
        }

        // ── ⑦ 接管模式默认关（不能悄悄断网） ────────────────────────────
        {
            String prefs = read(BASE + "Prefs.java");
            ok("⑦ 接管模式默认关闭（必须用户显式开启）",
                    prefs != null && prefs.contains("K_WPS_TAKEOVER, false"),
                    "默认开着 = 用户会被莫名断网");
        }

        // ── ⑧ 解压安全：拒绝路径穿越 ────────────────────────────────────
        {
            ok("⑧ 资产解压拒绝含路径分隔符的条目（防穿越）",
                    bun.contains("name.contains(\"/\")") && bun.contains("name.contains(\"\\\\\")"),
                    "没有路径穿越防护");
            ok("⑧ 解压失败会清空目录（不留半成品）",
                    bun.contains("deleteRecursive(d);") && bun.contains("return false;"),
                    "可能留下半截文件");
        }

        // ── ⑨ 主线程不做 17MB 解压 ─────────────────────────────────────
        {
            /* 1.9.106：界面上的「启用接管」开关已删除（接管由「开始」自动完成），
             * 解压改由 WpsNative.start 在攻击线程里做 —— 那条线程由
             * MainActivity 的 new Thread(..., "wps-attack") 起，不在主线程。 */
            ok("⑨ 组件解压在后台线程执行（不在主线程）",
                    nat.contains("WpsBundled.ensure(") && man.contains("\"wps-attack\""),
                    "可能在主线程解压 → ANR");
        }

        System.out.println("--- " + pass + " 通过 / " + fail + " 失败 ---");
        if (fail > 0) System.exit(1);
    }
}
