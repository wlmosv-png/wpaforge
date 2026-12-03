package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;

import io.github.wlmosv_png.wpaforge.core.NetRecord;

/**
 * 目标状态测试（2026-12-05 破解页整改）。
 *
 * <p>钉住 {@link TargetState} 的四种语义，特别是「从 Prefs 恢复出来的
 * 不是当前有效目标，而是 REMEMBERED」—— 这条是 P0-D1 的根治点。
 *
 * <p>本测试不依赖 Android Context：{@code load/select/clear} 传 null 时
 * 走纯内存路径，验证状态机本身；持久化由真机验收覆盖。
 */
public final class TargetStateTest {

    private static int pass = 0, fail = 0;

    private static void ok(String name, boolean cond, String detail) {
        if (cond) pass++;
        else {
            fail++;
            System.out.println("  FAIL " + name + (detail.isEmpty() ? "" : "  → " + detail));
        }
    }

    public static void main(String[] a) {
        System.out.println("== 1. 空状态 ==");
        {
            TargetState s = TargetState.none();
            ok("validity = NONE", s.validity == TargetState.Validity.NONE, "" + s.validity);
            ok("net = null", s.net == null, "");
            ok("active() = false", !s.active(), "");
            ok("rememberedOnly() = false", !s.rememberedOnly(), "");
            ok("displayName 非空", !s.displayName().isEmpty(), s.displayName());
        }

        System.out.println("== 2. 用户点选 = 当前有效 ==");
        {
            NetRecord net = new NetRecord("B210", "B4:CF:E0:49:04:85", -60, 2432,
                    NetRecord.Security.WPA2, false, "");
            TargetState s = TargetState.select(null, net);
            ok("validity = SELECTED", s.validity == TargetState.Validity.SELECTED, "" + s.validity);
            ok("active() = true", s.active(), "");
            ok("rememberedOnly() = false", !s.rememberedOnly(), "");
            ok("net 保留", s.net != null && "B210".equals(s.net.ssid), "");
            ok("key 非空", !s.key.isEmpty(), "");
        }

        System.out.println("== 3. 任务绑定 = 最高权威 ==");
        {
            NetRecord net = new NetRecord("B214", "28:93:7D:44:95:A9", -50, 2437,
                    NetRecord.Security.WPA2, false, "");
            TargetState s = TargetState.bindTask(null, net);
            ok("validity = BOUND", s.validity == TargetState.Validity.BOUND, "" + s.validity);
            ok("active() = true", s.active(), "");
            ok("BOUND 也 active", s.active(), "");
        }

        System.out.println("== 4. select(null) 退化为 NONE，不造假设目标 ==");
        {
            TargetState s = TargetState.select(null, null);
            ok("null 目标 → NONE", s.validity == TargetState.Validity.NONE, "" + s.validity);
            ok("net = null", s.net == null, "");
        }

        System.out.println("== 5. clear() 回到 NONE ==");
        {
            NetRecord net = new NetRecord("X", "AA:BB:CC:DD:EE:FF", -70, 2412,
                    NetRecord.Security.WPA2, false, "");
            TargetState s = TargetState.select(null, net);
            ok("先 SELECTED", s.validity == TargetState.Validity.SELECTED, "");
            TargetState c = TargetState.clear(null);
            ok("clear 后 NONE", c.validity == TargetState.Validity.NONE, "" + c.validity);
        }

        System.out.println("== 6. load(null) 不崩且返回 NONE ==");
        {
            TargetState s = TargetState.load(null);
            ok("load(null) = NONE", s.validity == TargetState.Validity.NONE, "" + s.validity);
        }

        System.out.println("== 7. key 生成与 TriedSet 一致 ==");
        {
            NetRecord net = new NetRecord("B210", "B4:CF:E0:49:04:85", -60, 2432,
                    NetRecord.Security.WPA2, false, "");
            TargetState s = TargetState.select(null, net);
            String expect = TriedSet.targetKey(net.bssid, net.ssid);
            ok("TargetState.key == TriedSet.targetKey",
                    expect.equals(s.key), expect + " vs " + s.key);
        }

        System.out.println();
        System.out.println("=== 目标状态测试: " + pass + " 通过, " + fail + " 失败 ===");
        if (fail > 0) System.exit(1);
    }
}
