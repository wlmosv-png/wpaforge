package io.github.wlmosv_png.wpaforge.wps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * supplicant 控制接口探测的离线测试（2026-12-03）。
 *
 * <h3>要挡住的事故</h3>
 * 修复前 {@code WpsHelper.SOCK} 写死 {@code /data/vendor/wifi/wpa/sockets/wlan0}，
 * 于是 wlan1 / wlp2s0 / ap0 等接口的设备上 WPS 整个功能静默失效 ——
 * 用户看不到任何错误，只看到「一直失败」。
 *
 * <h3>本类能证明什么 / 不能证明什么</h3>
 * <ul>
 *   <li><b>能</b>：候选排序逻辑正确（优先表命中靠前、其余字典序、不丢不重）；</li>
 *   <li><b>能</b>：候选目录列表覆盖常见布局；</li>
 *   <li><b>不能</b>：真实设备上哪个 socket 真能连通 —— 那需要真机，本类不做。</li>
 * </ul>
 */
public final class WpsSocketProbeTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) {
            pass++;
            System.out.println("  OK   " + name);
        } else {
            fail++;
            System.out.println("  FAIL " + name + "   " + detail);
        }
    }

    private static void ok(String name, boolean cond) {
        ok(name, cond, "");
    }

    private static void info(String s) {
        System.out.println("  ·    " + s);
    }

    private static List<String> pref() {
        return Arrays.asList(WpsHelper.SOCK_IFACE_PREF);
    }

    public static void main(String[] args) {
        System.out.println("== supplicant socket 探测（离线）==");

        // ---------- 1. 候选目录覆盖常见布局 ----------
        info("① 候选目录必须覆盖常见 supplicant 布局");
        {
            List<String> dirs = Arrays.asList(WpsHelper.SOCK_DIRS);
            ok("含 /data/vendor/wifi/wpa/sockets", dirs.contains("/data/vendor/wifi/wpa/sockets"));
            ok("含 /data/misc/wifi/sockets", dirs.contains("/data/misc/wifi/sockets"));
            ok("含 /data/vendor/wifi/sockets", dirs.contains("/data/vendor/wifi/sockets"));
            ok("目录数 >= 3", dirs.size() >= 3, "" + dirs.size());
        }

        // ---------- 2. wlan0 优先 ----------
        info("② wlan0 在优先表里排第一");
        {
            List<String> c = new ArrayList<>(Arrays.asList(
                    "/data/vendor/wifi/wpa/sockets/wlan1",
                    "/data/vendor/wifi/wpa/sockets/wlan0",
                    "/data/vendor/wifi/wpa/sockets/p2p0"));
            WpsHelper.sortCandidates(c, pref());
            ok("wlan0 排第一", c.get(0).endsWith("wlan0"), c.toString());
        }

        // ---------- 3. 非 wlan0 也能被选中 ----------
        info("③ 只有 wlan1 时，wlan1 必须是首选（修复前会被写死的 wlan0 挡住）");
        {
            List<String> c = new ArrayList<>(Arrays.asList(
                    "/data/vendor/wifi/wpa/sockets/wlan1",
                    "/data/vendor/wifi/wpa/sockets/p2p0"));
            WpsHelper.sortCandidates(c, pref());
            ok("wlan1 排第一", c.get(0).endsWith("wlan1"), c.toString());
        }

        // ---------- 4. 未知接口名按字典序 ----------
        info("④ 优先表之外的接口名按字典序（保证可复现）");
        {
            List<String> c = new ArrayList<>(Arrays.asList(
                    "/x/zzz", "/x/aaa", "/x/mmm"));
            WpsHelper.sortCandidates(c, pref());
            ok("字典序 aaa < mmm < zzz",
                    c.get(0).endsWith("aaa")
                            && c.get(1).endsWith("mmm")
                            && c.get(2).endsWith("zzz"), c.toString());
        }

        // ---------- 5. 排序不丢不重 ----------
        info("⑤ 排序不丢不重");
        {
            List<String> c = new ArrayList<>(Arrays.asList(
                    "/a/wlan2", "/a/wlan0", "/b/wlan1", "/c/p2p0", "/d/ap0"));
            int before = c.size();
            WpsHelper.sortCandidates(c, pref());
            ok("数量不变", c.size() == before, c.size() + " vs " + before);
            ok("无重复", c.stream().distinct().count() == c.size());
            ok("wlan0 第一", c.get(0).endsWith("wlan0"), c.toString());
            ok("wlan1 第二", c.get(1).endsWith("wlan1"), c.toString());
            ok("wlan2 第三", c.get(2).endsWith("wlan2"), c.toString());
        }

        // ---------- 6. rankOf 语义 ----------
        info("⑥ rankOf：命中优先表返回下标，未命中返回 pref.size()");
        {
            ok("wlan0 → 0", WpsHelper.rankOf("/x/wlan0", pref()) == 0,
                    "" + WpsHelper.rankOf("/x/wlan0", pref()));
            ok("wlan1 → 1", WpsHelper.rankOf("/x/wlan1", pref()) == 1,
                    "" + WpsHelper.rankOf("/x/wlan1", pref()));
            ok("未知 → pref.size()",
                    WpsHelper.rankOf("/x/unknown0", pref()) == pref().size(),
                    "" + WpsHelper.rankOf("/x/unknown0", pref()));
        }

        // ---------- 7. 单候选不崩 ----------
        info("⑦ 边界：空列表 / 单元素");
        {
            List<String> empty = new ArrayList<>();
            WpsHelper.sortCandidates(empty, pref());
            ok("空列表不抛异常", empty.isEmpty());

            List<String> one = new ArrayList<>(Arrays.asList("/x/wlan1"));
            WpsHelper.sortCandidates(one, pref());
            ok("单元素保持", one.size() == 1 && one.get(0).endsWith("wlan1"));
        }

        // ---------- 8. 探测失败必须可诊断 ----------
        info("⑧ 探测状态可读（初始态）");
        {
            // resetSockProbe 会把缓存清空；这里只验证接口存在且不抛异常。
            // 真实「连不上」的诊断需要真机，本类不伪造。
            WpsHelper.resetSockProbe();
            String d = WpsHelper.sockDiagnosis();
            ok("诊断串非空", d != null && !d.isEmpty(), String.valueOf(d));
        }

        // ---------- 9. STATUS 回复必须是 supplicant 形态 ----------
        info("⑨ 不能只看「有回复」—— 必须像 wpa_supplicant 的 STATUS");
        {
            ok("空串不算",
                    !WpsHelper.looksLikeSupplicantStatus(""), "");
            ok("空白不算",
                    !WpsHelper.looksLikeSupplicantStatus("   \n  "), "");
            ok("真实 supplicant STATUS 算",
                    WpsHelper.looksLikeSupplicantStatus(
                            "bssid=a4:2b:b0:11:22:33\nfreq=2412\nssid=TARGET\n"
                                    + "id=2\nwpa_state=COMPLETED\nkey_mgmt=WPA2-PSK\n"
                                    + "ip_address=192.168.1.5\n"));
            ok("只有 wpa_state 也算",
                    WpsHelper.looksLikeSupplicantStatus("wpa_state=DISCONNECTED"));
            ok("hostapd 的 state= 不算（防误认）",
                    !WpsHelper.looksLikeSupplicantStatus(
                            "state=ENABLED\nbssid[0]=aa:bb:cc:dd:ee:ff\nfreq=2412"));
            ok("无关文本不算",
                    !WpsHelper.looksLikeSupplicantStatus("OK"), "");
            ok("P2P 设备地址也算 supplicant",
                    WpsHelper.looksLikeSupplicantStatus(
                            "p2p_device_address=02:00:00:00:00:01"));
        }

        System.out.println();
        System.out.println("WpsSocketProbeTest: " + pass + " 通过 / " + fail + " 失败");
        if (fail > 0) System.exit(1);
    }
}
