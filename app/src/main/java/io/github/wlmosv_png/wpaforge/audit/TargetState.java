package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.wlmosv_png.wpaforge.core.NetRecord;

/**
 * 目标状态的**唯一来源**（2026-12-05 破解页整改）。
 *
 * <h3>为什么必须新建这个类</h3>
 * 审计真机实测：破解页显示「未选择目标 —— 点这里选择」，
 * 同时字典来源面板显示「本目标: B210 · B4:CF:E0:49:04:85」。
 * 同一个屏幕、同一个时刻，两个组件对「当前目标」给出相反答案。
 *
 * <p>根因是**两个数据源**：
 * <ul>
 *   <li>破解页读内存字段 {@code targetNet}（进程重启后是 null）；</li>
 *   <li>字典面板读 {@code Prefs.targetLabel}（持久化过，有值）。</li>
 * </ul>
 * 而 {@code restoreSelectionFromAuthority()} 只在「存在非终态任务」时才把
 * Prefs 恢复进 {@code targetNet} —— 用户没有活动任务时，两个源永远不一致。
 *
 * <h3>四种「目标」必须分清</h3>
 * <table>
 *   <tr><th>概念</th><th>来源</th><th>是否代表「当前有效目标」</th></tr>
 *   <tr><td>上次记忆的目标</td><td>{@code Prefs} 里的 key/label</td>
 *       <td>否 —— 只是历史，可能已失效</td></tr>
 *   <tr><td>当前选择的目标</td><td>用户本次点选的 {@link NetRecord}</td>
 *       <td>是 —— 但可能还没绑定任务</td></tr>
 *   <tr><td>当前任务绑定的目标</td><td>{@code TaskQueue} 里 RUNNING 的任务</td>
 *       <td>是 —— 最高权威，与界面选择无关</td></tr>
 *   <tr><td>当前目标是否有效</td><td>{@link #validity}</td>
 *       <td>由前两者推导</td></tr>
 * </table>
 *
 * <p><b>关键设计</b>：{@link #load} 恢复的是「上次记忆」，并**明确标记为
 * {@link Validity#REMEMBERED}** —— 它不是「当前有效目标」。
 * 只有用户点选（{@link #select}）或任务绑定（{@link #bindTask}）才升级为
 * {@link Validity#SELECTED} / {@link Validity#BOUND}。
 *
 * <p>这样界面可以诚实地说：「上次用的是 B210（未确认）」
 * 而不是把历史值当成当前有效值。
 */
public final class TargetState {

    /** 目标的确认程度。**顺序即权威度**（后面的覆盖前面的）。 */
    public enum Validity {
        /** 没有任何目标 */
        NONE,
        /** 从 Prefs 恢复的历史目标 —— **不代表当前有效** */
        REMEMBERED,
        /** 用户本次点选的目标 —— 当前有效，但尚未绑定任务 */
        SELECTED,
        /** 当前任务绑定的目标 —— 最高权威 */
        BOUND
    }

    private static final String PREF = "wpaforge_prefs";
    private static final String K_KEY = "target_key";
    private static final String K_LABEL = "target_label";
    private static final String K_SSID = "target_ssid";
    private static final String K_BSSID = "target_bssid";
    private static final String K_RSSI = "target_rssi";
    private static final String K_FREQ = "target_freq";
    private static final String K_SEC = "target_sec";

    /** 当前目标网络；NONE / REMEMBERED 且无完整记录时为 null */
    public final NetRecord net;
    /** TriedSet / ProfileStore 用的目标键 */
    public final String key;
    /** 显示名（SSID · BSSID） */
    public final String label;
    /** 确认程度 */
    public final Validity validity;

    private TargetState(NetRecord net, String key, String label, Validity validity) {
        this.net = net;
        this.key = key == null ? "" : key;
        this.label = label == null ? "" : label;
        this.validity = validity == null ? Validity.NONE : validity;
    }

    public static TargetState none() {
        return new TargetState(null, "", "", Validity.NONE);
    }

    /** 是否有一个**可用**的目标（SELECTED / BOUND） */
    public boolean active() {
        return validity == Validity.SELECTED || validity == Validity.BOUND;
    }

    /** 是否只是历史记忆（界面应标「上次」而非「当前」） */
    public boolean rememberedOnly() {
        return validity == Validity.REMEMBERED;
    }

    /**
     * 从持久化恢复「上次记忆的目标」。
     *
     * <p><b>这不是「当前有效目标」</b> —— 返回的 {@link Validity} 是
     * {@link Validity#REMEMBERED}。界面必须据此区分文案，
     * 不能把历史值直接当成「已选择」。
     *
     * <p>恢复条件：key 非空**且**能还原出完整的 NetRecord。
     * 只有 label 没有 bssid/ssid 的旧数据视为「不可还原」，
     * 返回 REMEMBERED 但 net=null（界面只能显示 label，不能当目标用）。
     */
    public static TargetState load(Context ctx) {
        if (ctx == null) return none();
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String key = sp.getString(K_KEY, "");
        String label = sp.getString(K_LABEL, "");
        if (key == null || key.isEmpty()) return none();

        String ssid = sp.getString(K_SSID, "");
        String bssid = sp.getString(K_BSSID, "");
        if (ssid == null || ssid.isEmpty() || bssid == null || bssid.isEmpty()) {
            /* 老版本只存了 key + label，没有完整 NetRecord。
             * 这种情况**不能**造一个假 NetRecord（SSID 都不知道），
             * 只能保留 label 供界面说「上次是 X」，标记为 REMEMBERED。 */
            return new TargetState(null, key, label, Validity.REMEMBERED);
        }
        int rssi = sp.getInt(K_RSSI, -70);
        int freq = sp.getInt(K_FREQ, 2437);
        int secOrd = sp.getInt(K_SEC, 3);
        NetRecord.Security[] all = NetRecord.Security.values();
        NetRecord.Security sec = (secOrd >= 0 && secOrd < all.length)
                ? all[secOrd] : NetRecord.Security.WPA2;
        NetRecord net = new NetRecord(ssid, bssid, rssi, freq, sec, false, "");
        return new TargetState(net, key, label, Validity.REMEMBERED);
    }

    /**
     * 用户点选了一个目标 —— 这是「当前选择的目标」，升级为 {@link Validity#SELECTED}。
     *
     * <p>同时写入持久化，供下次启动的 {@link #load} 恢复。
     */
    public static TargetState select(Context ctx, NetRecord net) {
        if (net == null) return none();
        String key = TriedSet.targetKey(net.bssid, net.ssid);
        String label = (net.ssid == null || net.ssid.isEmpty() ? "?" : net.ssid)
                + (net.bssid == null || net.bssid.isEmpty() ? "" : " · " + net.bssid);
        if (ctx != null) {
            ctx.getApplicationContext()
                    .getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(K_KEY, key)
                    .putString(K_LABEL, label)
                    .putString(K_SSID, net.ssid == null ? "" : net.ssid)
                    .putString(K_BSSID, net.bssid == null ? "" : net.bssid)
                    .putInt(K_RSSI, net.rssi)
                    .putInt(K_FREQ, net.frequencyMhz)
                    .putInt(K_SEC, net.security == null ? 3 : net.security.ordinal())
                    .apply();
        }
        return new TargetState(net, key, label, Validity.SELECTED);
    }

    /**
     * 当前任务绑定的目标 —— 最高权威，升级为 {@link Validity#BOUND}。
     *
     * <p>与 {@link #select} 的区别：select 是「用户想跑这个」，
     * bindTask 是「任务正在跑这个」。后者覆盖前者 ——
     * 因为任务实际跑的才是真相，界面的选择可能已经过期。
     */
    public static TargetState bindTask(Context ctx, NetRecord net) {
        TargetState s = select(ctx, net);
        return new TargetState(s.net, s.key, s.label, Validity.BOUND);
    }

    /** 清空（用户主动取消选择） */
    public static TargetState clear(Context ctx) {
        if (ctx != null) {
            ctx.getApplicationContext()
                    .getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .remove(K_KEY).remove(K_LABEL).remove(K_SSID).remove(K_BSSID)
                    .remove(K_RSSI).remove(K_FREQ).remove(K_SEC)
                    .apply();
        }
        return none();
    }

    /**
     * 界面显示名。
     *
     * <p>三种情况给三种文案，**不混用**：
     * <ul>
     *   <li>NONE → 「未选择目标」</li>
     *   <li>REMEMBERED → 「上次: X（未确认）」—— 明确说这是历史</li>
     *   <li>SELECTED / BOUND → 真实显示名</li>
     * </ul>
     */
    public String displayName() {
        if (validity == Validity.NONE) {
            return L.s("未选择目标", "No target");
        }
        if (validity == Validity.REMEMBERED) {
            return label.isEmpty()
                    ? L.s("上次的目标（未确认）", "Last target (unconfirmed)")
                    : L.s("上次: " + label + "（未确认）", "Last: " + label + " (unconfirmed)");
        }
        if (net != null) return net.displayName();
        return label.isEmpty() ? L.s("未选择目标", "No target") : label;
    }

    @Override
    public String toString() {
        return "TargetState{" + validity + ", key=" + key + ", label=" + label
                + ", net=" + (net == null ? "null" : net.ssid) + '}';
    }
}
