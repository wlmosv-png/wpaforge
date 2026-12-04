package io.github.wlmosv_png.wpaforge.audit;

/**
 * WPA passphrase 的**唯一校验闸门**（2026-12-05，P0 整改 F-01）。
 *
 * <h3>为什么必须收口到一个类</h3>
 * 审计实测（GENERATOR-AUDIT.md §3.6）：
 * <pre>
 *   raw=10775  →  kept=8632  →  load=8631
 * </pre>
 * 差的那 1 条是第 2562 行 {@code contraseña}。根因是**四条路径各有一套闸门**：
 *
 * <table>
 *   <tr><th>路径<\/th><th>长度<\/th><th>ASCII<\/th><\/tr>
 *   <tr><td>{@code BuiltinMerge.merge}<\/td><td>✅<\/td><td>❌<\/td><\/tr>
 *   <tr><td>{@code DictStore.merge}<\/td><td>✅<\/td><td>❌<\/td><\/tr>
 *   <tr><td>{@code DictStore.load}<\/td><td>✅<\/td><td>✅<\/td><\/tr>
 *   <tr><td>{@code DictStore.save} \/ {@code writeAtomic}<\/td><td>❌<\/td><td>❌<\/td><\/tr>
 * <\/table>
 *
 * 于是同一条数据在合并阶段被接受、保存后又在加载阶段被拒绝 ——
 * 用户看到「已生成 8632 条」，实际只能跑 8631 条。
 *
 * <h3>闸门规则（唯一真相）</h3>
 * WPA passphrase 规范：**8–63 个 ASCII 可打印字符（0x20–0x7E）**。
 * <ul>
 *   <li>长度 &lt; 8 或 &gt; 63 → 拒（物理上不可能是 WPA 口令）<\/li>
 *   <li>含 &lt; 0x20 或 &gt; 0x7E 的字符 → 拒（中文、全角、emoji、控制符）<\/li>
 *   <li>空串 / null → 拒<\/li>
 * <\/ul>
 *
 * <p><b>为什么不做 trim<\/b>：调用方负责 trim（读行时已 trim）。
 * 这里 trim 会让「两侧带空格的密码」变成另一个密码，属于静默改内容。
 * 但首尾空格本身是 0x20（合法 ASCII），所以 trim 过的串与没 trim 的串
 * 在这里结论一致 —— 闸门只管「这个串本身能不能当口令」。
 *
 * <h3>不负责的事<\/h3>
 * <ul>
 *   <li>不去重（去重是调用方的集合语义）<\/li>
 *   <li>不判内容质量（那是 {@link AssetMeta.Quality} 的事）<\/li>
 *   <li>不判生命周期（那是 {@link DictAdmission} 的事）<\/li>
 * <\/ul>
 */
public final class PassphraseGate {

    /** WPA passphrase 最短长度。 */
    public static final int MIN_LEN = 8;
    /** WPA passphrase 最长长度。 */
    public static final int MAX_LEN = 63;

    private PassphraseGate() {}

    /**
     * 这个串能不能当 WPA passphrase。
     *
     * @param s 待判定的串（调用方通常已 trim）
     * @return true = 长度合法且全部为 ASCII 可打印字符
     */
    public static boolean accept(String s) {
        if (s == null) return false;
        int n = s.length();
        if (n < MIN_LEN || n > MAX_LEN) return false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E) return false;
        }
        return true;
    }

    /**
     * 拒绝原因（供统计与 UI 说明）。accept 返回 true 时返回 {@link Reason#OK}。
     *
     * <p>把「为什么拒」拆成可枚举的几种，是为了让
     * {@code rejectedRecordCount} 有明确含义 —— 任务书要求
     * 「明确记录拒绝原因和数量」，只给一个总数不够。
     */
    public static Reason check(String s) {
        if (s == null || s.isEmpty()) return Reason.EMPTY;
        int n = s.length();
        if (n < MIN_LEN) return Reason.TOO_SHORT;
        if (n > MAX_LEN) return Reason.TOO_LONG;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E) return Reason.NON_ASCII;
        }
        return Reason.OK;
    }

    /** 拒绝原因。 */
    public enum Reason {
        /** 通过 */
        OK,
        /** null 或空串 */
        EMPTY,
        /** 短于 8 位 */
        TOO_SHORT,
        /** 长于 63 位 */
        TOO_LONG,
        /** 含非 ASCII 可打印字符（中文 / 全角 / emoji / 控制符） */
        NON_ASCII;

        public boolean accepted() {
            return this == OK;
        }
    }
}
