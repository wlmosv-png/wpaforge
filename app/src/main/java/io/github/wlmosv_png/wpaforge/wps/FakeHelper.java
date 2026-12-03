package io.github.wlmosv_png.wpaforge.wps;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * 虚拟 Root Helper（2026-12-03 WPS 专项）。
 *
 * <h3>它是什么 / 不是什么</h3>
 * 这是一个 **合成数据源**：按生产 {@code WpsHelper} 的真实输出协议拼字符串，
 * 通过 {@link WpsController.Runner} 注入，让整条链路
 * （parseBatchLine → applyEvidence → WpsEngine.observe → WpsHitJudge → WpsStats）
 * 走**生产代码**。
 *
 * <p><b>它不能证明真实设备行为。</b>所有输出都是本类构造的合成数据，
 * 报告里必须标注「虚拟环境验证」，不得写成「真实设备验证」。
 *
 * <h3>覆盖的故障模式</h3>
 * 正常 / 空输出 / 输出截断 / 证据行丢失 / 证据行 PIN 错配 / 乱序 /
 * 重复行 / 超时（返回 null）/ 进程提前退出 / stderr 混入 / 多任务交错。
 */
public final class FakeHelper implements WpsController.Runner {

    /** 一次调用要返回什么。 */
    public enum Mode {
        /** 正常：每条 PIN 一行 RESULT，命中时紧跟证据行。 */
        NORMAL,
        /** 返回 null（等价于 helper 起不来 / su 被拒）。 */
        NULL_OUTPUT,
        /** 返回空串（等价于进程立刻退出、无任何输出）。 */
        EMPTY_OUTPUT,
        /** 只输出 PIN 行，不输出证据行（模拟 stdout 截断）。 */
        TRUNCATE_EVIDENCE,
        /** 证据行的 PIN 与 PIN 行不一致（模拟行序错位/嫁接）。 */
        MISMATCH_EVIDENCE_PIN,
        /** 证据行缺少 PIN= 字段（模拟证据行被截断）。 */
        EVIDENCE_WITHOUT_PIN,
        /** 输出顺序颠倒（证据行跑到 PIN 行前面）。 */
        REVERSED_ORDER,
        /** 同一条 PIN 输出两遍（模拟重复行）。 */
        DUPLICATE_LINES,
        /** stderr 混进 stdout（模拟 redirectErrorStream）。 */
        STDERR_MIXED,
        /** 多条 PIN 的证据行交错到别的 PIN 后面。 */
        INTERLEAVED,
    }

    /** 一条合成尝试的规格（可变，便于链式构造）。 */
    public static final class Attempt {
        public String pin;
        /** SUCCESS / SUCCESS_UNVERIFIED / REJECTED / TIMEOUT / ... */
        public String result = "TIMEOUT";
        /** 判词；null 表示不输出证据行。 */
        public String verdict;
        /** 证据行里的 PIN（null = 用 pin 本身；空串 = 省略 PIN= 字段）。 */
        public String evidencePin;
        public int confirm = 1;
        public int term = 1;
        public int cred = 1;
        public int sess = 1;
        public String cssid = "";
        public String cbssid = "";
        public String ip = "";

        public Attempt(String pin) {
            this.pin = pin;
        }

        public Attempt(String pin, String result, String verdict) {
            this.pin = pin;
            this.result = result;
            this.verdict = verdict;
        }

        public Attempt evPin(String v) { this.evidencePin = v; return this; }
        public Attempt confirm(int v) { this.confirm = v; return this; }
        public Attempt term(int v) { this.term = v; return this; }
        public Attempt cred(int v) { this.cred = v; return this; }
        public Attempt sess(int v) { this.sess = v; return this; }
        public Attempt cssid(String v) { this.cssid = v; return this; }
        public Attempt cbssid(String v) { this.cbssid = v; return this; }
        public Attempt ip(String v) { this.ip = v; return this; }
    }

    /** 本次调用要返回的尝试序列（按顺序）。 */
    public final List<Attempt> attempts = new ArrayList<>();
    /** 本次调用的模式。 */
    public Mode mode = Mode.NORMAL;
    /** 记录被调用了几次、带什么参数（供断言）。 */
    public int callCount;
    public final List<String[]> calls = new ArrayList<>();

    public FakeHelper() {
    }

    public FakeHelper(Mode m) {
        this.mode = m;
    }

    public FakeHelper add(Attempt a) {
        attempts.add(a);
        return this;
    }

    public FakeHelper add(String pin, String result, String verdict) {
        attempts.add(new Attempt(pin, result, verdict));
        return this;
    }

    @Override
    public String run(Context ctx, int timeoutSec, WpsController.Listener listener,
                      String... args) {
        callCount++;
        calls.add(args == null ? new String[0] : args.clone());

        // 只处理 batch 子命令；其它（selftest/scan/status）返回空，避免干扰
        if (args == null || args.length == 0 || !"batch".equals(args[0])) {
            return "";
        }

        if (mode == Mode.NULL_OUTPUT) return null;
        if (mode == Mode.EMPTY_OUTPUT) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("BATCH_START=").append(attempts.size()).append('\n');

        for (int idx = 0; idx < attempts.size(); idx++) {
            Attempt a = attempts.get(idx);

            if (mode == Mode.REVERSED_ORDER && a.verdict != null) {
                // 证据行先出，PIN 行后出 —— 生产解析按「PIN 行后紧邻证据行」
                // 配对，这种顺序下证据行应该配不上任何 PIN
                sb.append(evidenceLine(a)).append('\n');
            }
            sb.append(pinLine(a)).append('\n');
            if (mode == Mode.STDERR_MIXED) {
                sb.append("E some stderr noise from supplicant\n");
            }
            if (mode == Mode.DUPLICATE_LINES) {
                sb.append(pinLine(a)).append('\n');
            }
            if (mode == Mode.INTERLEAVED && idx + 1 < attempts.size()) {
                Attempt nxt = attempts.get(idx + 1);
                if (nxt.verdict != null) sb.append(evidenceLine(nxt)).append('\n');
            }

            boolean emitEvidence = a.verdict != null
                    && mode != Mode.TRUNCATE_EVIDENCE
                    && mode != Mode.REVERSED_ORDER;
            if (emitEvidence) {
                Attempt shown = a;
                if (mode == Mode.MISMATCH_EVIDENCE_PIN) {
                    shown = new Attempt(a.pin, a.result, a.verdict)
                            .evPin("99999999")
                            .confirm(a.confirm).term(a.term).cred(a.cred)
                            .sess(a.sess).cssid(a.cssid).cbssid(a.cbssid).ip(a.ip);
                } else if (mode == Mode.EVIDENCE_WITHOUT_PIN) {
                    shown = new Attempt(a.pin, a.result, a.verdict)
                            .evPin("")
                            .confirm(a.confirm).term(a.term).cred(a.cred)
                            .sess(a.sess).cssid(a.cssid).cbssid(a.cbssid).ip(a.ip);
                }
                sb.append(evidenceLine(shown)).append('\n');
            }
            if (listener != null) {
                listener.onLine(pinLine(a));
                if (listener.isCancelled()) break;
            }
        }
        sb.append("BATCH_END HIT=").append(anyHit() ? 1 : 0).append('\n');
        return sb.toString();
    }

    private boolean anyHit() {
        for (Attempt a : attempts) {
            if ("SUCCESS".equals(a.result)) return true;
        }
        return false;
    }

    /** 生产格式：{@code PIN=… RESULT=… ELAPSED_MS=… ASSOC_COUNT=… MAX_ASSOC_MS=… WPS_SESSION=… LOG_KIND=… M2D_MS=… LOCKED=…} */
    static String pinLine(Attempt a) {
        return "PIN=" + a.pin
                + " RESULT=" + a.result
                + " ELAPSED_MS=8000"
                + " ASSOC_COUNT=1"
                + " MAX_ASSOC_MS=1500"
                + " WPS_SESSION=" + a.sess
                + " LOG_KIND=M2D_ONLY"
                + " M2D_MS=900"
                + " LOCKED=0";
    }

    /** 生产格式：{@code HIT PIN=… VERDICT=… … TERM=… CRED=…} */
    static String evidenceLine(Attempt a) {
        String evPin = a.evidencePin;
        if (evPin == null) evPin = a.pin;
        StringBuilder sb = new StringBuilder("HIT");
        if (!evPin.isEmpty()) sb.append(" PIN=").append(evPin);
        sb.append(" VERDICT=").append(a.verdict == null ? "" : a.verdict);
        sb.append(" TSSID=").append(a.cssid);
        sb.append(" CSSID=").append(a.cssid);
        sb.append(" CBSSID=").append(a.cbssid);
        sb.append(" IP=").append(a.ip);
        sb.append(" CID=2");
        sb.append(" BASE=1");
        sb.append(" CONFIRM=").append(a.confirm);
        sb.append(" SESS=").append(a.sess);
        sb.append(" TERM=").append(a.term);
        sb.append(" CRED=").append(a.cred);
        return sb.toString();
    }
}
