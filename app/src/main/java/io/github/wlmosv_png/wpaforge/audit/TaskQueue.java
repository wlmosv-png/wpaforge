package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.github.wlmosv_png.wpaforge.core.NetRecord;

/**
 * 破解任务队列，持久化到磁盘。
 *
 * 用于三件事：
 *  1. 多目标排队 —— 队列本身
 *  2. 断点续跑 —— 每个任务里的 offset 记录跑到哪了
 *  3. 后台运行 —— 服务被系统回收后能恢复现场
 *
 * 存储格式是 JSON（android 自带 org.json，无第三方依赖）。
 */
public final class TaskQueue {

    /** 任务状态 */
    public enum State {
        PENDING,     // 排队中
        RUNNING,     // 正在跑
        PAUSED,      // 暂停（可续跑）
        DONE_HIT,    // 完成，已命中
        DONE_MISS,   // 完成，未命中
        STOPPED      // 用户手动停止
    }

    /** 一个破解任务 */
    public static final class Task {
        public String id;
        public String ssid;
        public String bssid;
        public int rssi;
        public int frequencyMhz;
        /** 加密类型序号（对应 NetRecord.Security.ordinal） */
        public int securityOrdinal;
        /** 字典文件绝对路径，空表示用内置生成器 */
        public String dictPath;
        public String dictName;
        /** 字典总条数（加载后回填） */
        public int dictSize;
        /** 已测试到第几条 —— 断点续跑的关键字段 */
        public int offset;
        /** 已命中口令（**内存值**，空表示未命中）。落盘走 {@link #hitTag} + {@link #hitSeal}。 */
        public String hitPassword;
        /**
         * 命中口令的**脱敏标签**（R12）—— 落盘的是它，可对照、不可还原。
         * 例：{@code #29ff2d(len=9)}。
         */
        public String hitTag = "";
        /**
         * 命中口令的密文（R12）：{@link SecretBox} 的 Android Keystore AES/GCM 输出。
         * 空串 = 加密通道不可用 —— 此时**不落明文**，代价是重启后看不到口令。
         */
        public String hitSeal = "";
        /** 这条任务是不是从**旧格式（明文 hit）**读出来的 —— 迁移用，不落盘。 */
        public transient boolean legacyHitPlain = false;
        public State state = State.PENDING;
        /**
         * 这条任务是否由**多字典计划**派生。
         *
         * <p>它是「任务来源」的唯一标记，把计划任务与用户显式入队的普通任务分开。
         * 执行侧据此决定要不要让计划接管 —— 计划只接管「计划自己派生」的待办；
         * 用户普通任务永远按单字典语义执行，不被计划终态阻塞（P0 修复）。
         */
        public boolean fromPlan = false;
        /**
         * 字典文件**内容身份**（SHA-256，小写十六进制；拿不到为空串）。
         *
         * <p>用途：字典续命。路径会变、内容不会 —— 靠它判断「这本字典上次跑到哪」
         * 能不能继承，而不是靠路径字符串。空串表示入队时没算（旧数据/内置生成器）。
         */
        public String dictSha = "";

        /* 内置生成器的配方档位（2026-12-05）。
         *
         * 为什么必须记进任务：CrackService 在 dictPath 为空时靠
         * DictGenerator.quick(task.dictSize) 重建候选，用它对齐续跑 offset。
         * 现在有两档配方（quick 336 条 / lean 127 条），若任务不记住自己
         * 是哪一档，重建出来的序列长度就不同 —— offset 直接错位，
         * 已跑过的会重跑、没跑的会漏掉。
         *
         * 取值：""（旧数据 / 非生成器，按 quick 重建）、"quick"、"lean"。
         * 向后兼容：旧任务读不到这个键 → 空串 → 走 quick，与升级前一致。 */
        public String genProfile = "";
        public long createdAt;
        public long elapsedMs;
        /** 本次实际试过多少条（不算续跑前的） */
        public int testedThisRun;
        /** 本轮实时的绝对位置（服务每次进度回调写入，**不落盘**、不参与续跑判定）。
         *  只用于让「进度卡 / 任务卡 / 进度条」三处显示同一个数字。 */
        public int liveRoundTested;
        /** 1.9.69：本目标**已排除**条数（= TriedSet.size，累计）。界面「已排除」唯一来源，
         *  不再拿 offset（那是个位置，不是计数）。 */
        public int excluded = 0;
        /**
         * **执行游标**（1.9.69，P 坐标 = 原始字典下标）：下一条要执行的候选。
         *
         * <p>与 {@link #offset} 的区别（这是真续跑的核心）：
         * <ul>
         *   <li>{@code offset} = 判定边界，只由 DIRECT 推进 —— 目标不给证据时它不动；</li>
         *   <li>{@code execIndex} = 执行到哪，**执行完一条就 +1，与结论无关**。</li>
         * </ul>
         * 旧版本拿 offset 当续跑起点，于是「本轮全是无结论」时续跑必然从头跑。
         * {@code -1} = 旧数据/尚未开始（此时回退到 offset，保持向后兼容）。
         */
        public int execIndex = -1;
        /** 待复验候选的 P 下标（逗号分隔，空串 = 无）。持久化，暂停/退出不丢。 */
        public String recheckCsv = "";
        /** 1 = 第一轮，2 = 复验轮。 */
        public int phase = 1;
        /**
         * 续跑状态**签名**（1.9.69 加固）：P 空间 + 目标 + 强制重跑的指纹。
         * 与 execIndex/recheckCsv/phase 一起落盘；恢复时重算比对，不一致即作废从头。
         * 空串 = 未记录（历史任务/首次加固）→ 不重置，只回填。
         */
        public String resumeSig = "";

        /** 待复验候选下标（P 坐标）。非法项自动丢弃，绝不因脏数据崩。 */
        public int[] recheckIndices() {
            if (recheckCsv == null || recheckCsv.isEmpty()) return new int[0];
            String[] parts = recheckCsv.split(",");
            int[] tmp = new int[parts.length];
            int n = 0;
            for (String p : parts) {
                try {
                    int v = Integer.parseInt(p.trim());
                    if (v >= 0) tmp[n++] = v;
                } catch (Exception ignored) { }
            }
            int[] out = new int[n];
            System.arraycopy(tmp, 0, out, 0, n);
            return out;
        }

        /** 写入待复验下标（去重 + 保序由调用方保证；这里只做序列化）。 */
        public void setRecheckIndices(int[] idx) {
            if (idx == null || idx.length == 0) { recheckCsv = ""; return; }
            StringBuilder sb = new StringBuilder();
            for (int v : idx) {
                if (v < 0) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(v);
            }
            recheckCsv = sb.toString();
        }

        /** 待复验条数（界面「待复验」一栏的唯一来源）。 */
        public int recheckCount() {
            return recheckIndices().length;
        }

        /** 续跑起点（P 坐标）：优先执行游标，旧数据回退到 offset。 */
        public int resumeFrom() {
            return execIndex >= 0 ? execIndex : Math.max(0, offset);
        }
        /**
         * 上次运行里**已证实失败**（AUTH_FAIL）的条数。
         * <p>与 {@link #missInconclusive} 一起回答：「未命中」到底是"试过了没有"，
         * 还是"根本没拿到证据"。旧数据缺这两个字段 → 0（表示未记录，不猜）。
         */
        public int missConfirmedFail;
        /**
         * 上次运行里**无结论**（TIMEOUT/UNKNOWN）的条数。
         * <p>&gt;0 时界面不得把这次结束说成"未命中"—— 那是证据不足，不是密码错。
         */
        public int missInconclusive;
        /** 是否启用目标派生（入队时记录，执行时按此决定） */
        public boolean useTargetDict = false;
        /** 是否启用智能排序 */
        public boolean useSmartSort = false;
        /**
         * 用户线索（手机号 / 生日 / 拼音 / 门牌 / 自由词）的编码串，见 SeedModel.encode()。
         *
         * <p><b>这是内存值，不落盘。</b>落盘走 {@link #seedsSeal}。
         *
         * <h4>2026-12-04：这条曾经是绕过画像加密的漏洞</h4>
         * 上一轮把 {@code ProfileStore} 改成 Keystore 加密后，
         * {@code toJson()} 仍然写 {@code o.put("seeds", seedsJson)} ——
         * 也就是说手机号全号、旧口令原文、门牌、宽带账号
         * 在 {@code files/queue.json} 里是<b>明文</b>，
         * 而同一个 App 的 {@code files/profile/*.seeds} 已经是密文。
         * 加密层被整体绕开了，且 {@code PlaintextMigration} 只扫 {@code "hit"} 字段，
         * 完全看不见这一处。
         *
         * <p>现在与命中口令同一套处置：明文只活在内存里，
         * 落盘只有 {@link #seedsSeal}（{@link SecretBox} 密文）。
         * <b>加密不可用时写空串</b> —— 续跑会退化为"无线索重建"，
         * 代价是那一轮候选与入队时不同（续跑校验会拦住并提示重跑），
         * 这比在磁盘上留一份明文画像要可接受得多。
         */
        public String seedsJson = "";

        /**
         * 线索的 {@link SecretBox} 密文（落盘形态）。
         *
         * <p>空串有两种含义：① 本来就没有线索；② 加密通道不可用。
         * 读回时用 {@code seedsJson.isEmpty() && !seedsSeal.isEmpty()} 区分。
         */
        public String seedsSeal = "";

        /** 线索密文是否已尝试生成（区分"没线索"与"加密失败"）。 */
        public boolean seedsSealTried = false;

        /**
         * 设置线索：同时更新内存明文与落盘密文（唯一写入口）。
         *
         * <p>与 {@link #setHitPassword} 同一纪律：不允许直接给
         * {@link #seedsJson} 赋值，否则密文与明文会不一致。
         */
        public void setSeeds(String plain) {
            seedsJson = plain == null ? "" : plain;
            seedsSealTried = true;
            if (seedsJson.isEmpty()) {
                seedsSeal = "";
                return;
            }
            String seal = SecretBox.seal(seedsJson);
            // 加密不可用 → 密文留空，**绝不退回明文落盘**
            seedsSeal = seal == null ? "" : seal;
        }

        /**
         * 取线索明文：优先内存值；没有则尝试解密密文。
         *
         * @return 明文；解不开返回空串（调用方按"无线索"处理，并应记录原因）
         */
        public String seedsPlain() {
            if (seedsJson != null && !seedsJson.isEmpty()) return seedsJson;
            if (seedsSeal == null || seedsSeal.isEmpty()) return "";
            String open = SecretBox.open(seedsSeal);
            return open == null ? "" : open;
        }

        /** 落盘形态里是否还残留明文线索（迁移判定用）。 */
        public boolean hasPlaintextSeedsOnDisk() {
            return legacySeedsPlain;
        }

        /** 这条记录是不是从**旧格式（明文 seeds）**读出来的 —— 迁移用。 */
        public boolean legacySeedsPlain = false;
        /** 破解模式：恒为 0=Root（历史字段，1/2 已在 1.9.24 废弃） */
        public int crackMode = 0;
        /**
         * 本轮是否**被进程中断**过（R7）。
         *
         * <p>进程被杀时盘上会留下 {@code RUNNING}；下次启动由
         * {@link TaskQueue#normalizeInterrupted} 归一为 PAUSED 并置本标志。
         * 注意：它只说明「上一轮没跑完」，**不代表**上一轮的实时证据仍然有效 ——
         * 续跑会用新的 runId 重新确立证据。旧数据没有这个字段 → 默认 false。
         */
        public boolean interrupted = false;
        /**
         * 上一次运行（run）的标识（R7）：续跑时作为**血缘**保留，
         * 只用于事后追问「这条结果出自哪一次运行」，新 run 绝不复用该 id。
         * 旧数据没有这个字段 → 默认空串。
         */
        public String lastRunId = "";
        /**
         * 跨字典去重档位（1.9.39）：0=保守（默认）/ 1=省时。
         *
         * <p>存在**任务**上而不是全局读一次，是为了让「同一次任务的过滤口径」
         * 在整轮执行里保持一致 —— 中途去设置页改档位不会让前一半候选按旧档、
         * 后一半按新档过滤。旧数据没有这个字段 → 0（与 1.9.38 行为一致）。
         */
        public int skipPolicyId = 0;
        /**
         * 本条任务是否要求**强制重跑**：绕过本次的历史过滤。
         *
         * <p>它**只影响读**，不清空、不改写任何历史记录 —— 想真正丢掉历史，
         * 要用字典页的「清空本目标已试记录」。旧数据没有这个字段 → false。
         */
        public boolean forceRerun = false;

        /**
         * 本条任务**没跑起来**的原因（1.9.86）。
         *
         * <p>与 {@link DictPlan.Item#skipReason} 同一事实，但存在任务上是为了
         * 让「队列卡片」也能说清楚 —— 否则用户只看到一条 STOPPED 任务，
         * 不知道它是"我按了停止"还是"这本字典根本不能用"。
         *
         * <p>空串 = 正常执行过（或从未涉及准入判断）。
         */
        public String skipReason = "";

        public Task() {}

        public NetRecord toNetRecord() {
            NetRecord.Security[] secur = NetRecord.Security.values();
            NetRecord.Security sec = (securityOrdinal >= 0 && securityOrdinal < secur.length)
                    ? secur[securityOrdinal] : NetRecord.Security.WPA2;
            NetRecord r = new NetRecord(ssid, bssid, rssi, frequencyMhz, sec, false, "");
            return r;
        }

        public static Task from(NetRecord r, String dictPath, String dictName,
                                boolean useTargetDict, boolean useSmartSort, int crackMode) {
            return from(r, dictPath, dictName, useTargetDict, useSmartSort, crackMode, "");
        }

        /** 带线索的构造：seedsJson 见 {@link SeedModel#encode()}，空串表示无线索 */
        public static Task from(NetRecord r, String dictPath, String dictName,
                                boolean useTargetDict, boolean useSmartSort, int crackMode,
                                String seedsJson) {
            Task t = new Task();
            t.id = "t" + System.currentTimeMillis() + "_" + (int) (Math.random() * 1000);
            t.ssid = r.ssid;
            t.bssid = r.bssid;
            t.rssi = r.rssi;
            t.frequencyMhz = r.frequencyMhz;
            t.securityOrdinal = r.security.ordinal();
            t.dictPath = dictPath == null ? "" : dictPath;
            t.dictName = dictName == null ? "" : dictName;
            t.createdAt = System.currentTimeMillis();
            t.useTargetDict = useTargetDict;
            t.useSmartSort = useSmartSort;
            t.crackMode = crackMode;
            t.setSeeds(seedsJson);          // 同时算密文；加密不可用时密文为空
            return t;
        }

        /** 进度 0..1 */
        public float progress() {
            if (dictSize <= 0) return 0f;
            return Math.min(1f, (float) offset / dictSize);
        }

        /**
         * **已经跑到第几条**（1.9.68 修正）。
         *
         * <p>{@code offset} 只在任务**结束时**才由服务写回（它的语义是「续跑安全边界」，
         * 跑动中不能动，否则断点续跑会跳过未排除的候选）。
         * 于是运行中/暂停时卡片一直显示「进度 0 / 3336」，而「本轮试了 22 条」——
         * 两个数字互相矛盾。
         *
         * <p>这里给出**纯展示口径**：已完成 = 续跑边界 + 本轮已试。不写回任何字段，
         * 不参与断点续跑，只在 UI 上让数字自洽。
         */
        public int completedCount() {
            // 1.9.69（口径统一）：**已试 = 执行游标 execIndex**（真实执行位置，P 坐标）。
            // 为什么优先 execIndex：offset 是「DIRECT 判定边界」，把它与 testedThisRun
            // 相加会把位置和次数混算 → 虚高（真机进度卡 21、任务卡 26 打架）。
            // 但旧数据/未接线时 execIndex 为 -1，必须保留回退路径：
            //   · liveRoundTested：服务在进度回调里写的本轮绝对位置；
            //   · offset + testedThisRun：轮末落盘的安全边界 + 历次已试（最保守的下界）。
            int n;
            if (execIndex >= 0) {
                n = execIndex;
            } else {
                n = Math.max((long) offset + Math.max(0, testedThisRun),
                        Math.max(0, liveRoundTested)) > Integer.MAX_VALUE
                        ? Integer.MAX_VALUE
                        : (int) Math.max((long) offset + Math.max(0, testedThisRun),
                                Math.max(0, liveRoundTested));
            }
            if (dictSize > 0 && n > dictSize) n = dictSize;
            return Math.max(0, n);
        }

        /** 展示用进度（0..1），与 {@link #completedCount()} 同源。 */
        public float displayProgress() {
            if (dictSize <= 0) return 0f;
            return Math.min(1f, (float) completedCount() / dictSize);
        }

        public String stateLabel() {
            switch (state) {
                case PENDING: return L.s("排队中", "Queued");
                case RUNNING: return L.s("进行中", "Running");
                case PAUSED: return L.s("已暂停", "Paused");
                case DONE_HIT: return L.s("已命中", "Hit");
                case DONE_MISS: return L.s("未命中", "No match");
                case STOPPED: return L.s("已停止", "Stopped");
                default: return "?";
            }
        }

        /**
         * 设置命中口令：同时算出脱敏标签与密文（R12 的唯一写入口）。
         *
         * <p>直接给 {@link #hitPassword} 赋值会让标签/密文不一致 ——
         * 所以所有生产路径都走这里，有测试钉住。
         */
        public void setHitPassword(String plain) {
            hitPassword = plain == null ? "" : plain;
            if (hitPassword.isEmpty()) {
                hitTag = "";
                hitSeal = "";
                return;
            }
            hitTag = io.github.wlmosv_png.wpaforge.ui.Redact.pw(hitPassword);
            String seal = SecretBox.seal(hitPassword);
            hitSeal = seal == null ? "" : seal;
        }

        /** 这条记录的落盘形态里是否还残留明文口令（迁移判定用）。 */
        public boolean hasPlaintextOnDisk() {
            return legacyHitPlain;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("ssid", ssid == null ? "" : ssid);
                o.put("bssid", bssid == null ? "" : bssid);
                o.put("rssi", rssi);
                o.put("freq", frequencyMhz);
                o.put("sec", securityOrdinal);
                o.put("dictPath", dictPath == null ? "" : dictPath);
                o.put("dictName", dictName == null ? "" : dictName);
                o.put("dictSize", dictSize);
                o.put("offset", offset);
                o.put("execIndex", execIndex);
                o.put("excluded", excluded);
                o.put("recheck", recheckCsv == null ? "" : recheckCsv);
                o.put("phase", phase);
                o.put("resumeSig", resumeSig == null ? "" : resumeSig);
                o.put("missFail", missConfirmedFail);
                o.put("missUnk", missInconclusive);
                // R12：**绝不写明文**。
                // 原来这一行把命中口令原样写进 queue.json —— 任务日志做过脱敏，
                // 队列却一直漏着，等于在磁盘上留一份长期口令清单。
                // 现在只写「脱敏标签 + 密文」，明文只活在内存里给界面用。
                o.put("hit", "");
                o.put("hitTag", hitTag == null ? "" : hitTag);
                o.put("hitSeal", hitSeal == null ? "" : hitSeal);
                o.put("state", state.name());
                o.put("created", createdAt);
                o.put("elapsed", elapsedMs);
                o.put("tested", testedThisRun);
                o.put("useTargetDict", useTargetDict);
                o.put("useSmartSort", useSmartSort);
                // 2026-12-04：**绝不写明文线索**。
                // 旧实现这一行把 SeedModel.encode() 原样落盘，
                // 等于在 queue.json 里留一份手机号/旧口令/门牌的明文，
                // 把 ProfileStore 的 Keystore 加密整体绕开。
                o.put("seeds", "");                       // 显式清空（兼容旧读取方）
                o.put("seedsSeal", seedsSeal == null ? "" : seedsSeal);
                o.put("crackMode", crackMode);
                o.put("interrupted", interrupted);
                o.put("lastRunId", lastRunId == null ? "" : lastRunId);
                o.put("skipPolicyId", skipPolicyId);
                o.put("forceRerun", forceRerun);
                o.put("fromPlan", fromPlan);
                o.put("dictSha", dictSha == null ? "" : dictSha);
                o.put("genProfile", genProfile == null ? "" : genProfile);
                o.put("skipReason", skipReason == null ? "" : skipReason);
            } catch (Exception ignored) {}
            return o;
        }

        public static Task fromJson(JSONObject o) {
            Task t = new Task();
            t.id = o.optString("id", "t" + System.currentTimeMillis());
            t.ssid = o.optString("ssid", "");
            t.bssid = o.optString("bssid", "");
            t.rssi = o.optInt("rssi", -60);
            t.frequencyMhz = o.optInt("freq", 2432);
            t.securityOrdinal = o.optInt("sec", NetRecord.Security.WPA2.ordinal());
            t.dictPath = o.optString("dictPath", "");
            t.dictName = o.optString("dictName", "");
            t.dictSize = o.optInt("dictSize", 0);
            t.offset = o.optInt("offset", 0);
            // 1.9.69：执行游标 / 待复验队列 / 阶段。旧数据缺这三项 → -1 / 空 / 1，
            // resumeFrom() 会回退到 offset，行为与旧版一致。
            t.execIndex = o.optInt("execIndex", -1);
            t.excluded = o.optInt("excluded", 0);
            t.recheckCsv = o.optString("recheck", "");
            t.phase = Math.max(1, Math.min(2, o.optInt("phase", 1)));
            t.resumeSig = o.optString("resumeSig", "");
            // 旧数据缺这两个字段 → 0（不猜）
            t.missConfirmedFail = o.optInt("missFail", 0);
            t.missInconclusive = o.optInt("missUnk", 0);
            // R12 读取：新格式看 hitSeal/hitTag；旧数据的 "hit" 是明文，读进内存过渡，
            // 由 PlaintextMigration 在下次启动时**先备份后重写**。
            t.hitSeal = o.optString("hitSeal", "");
            t.hitTag = o.optString("hitTag", "");
            String legacyHit = o.optString("hit", "");
            if (!legacyHit.isEmpty()) {
                t.setHitPassword(legacyHit);
                t.legacyHitPlain = true;
            } else if (!t.hitSeal.isEmpty()) {
                String pw = SecretBox.open(t.hitSeal);
                t.hitPassword = pw == null ? "" : pw;
            }
            try {
                t.state = State.valueOf(o.optString("state", "PENDING"));
            } catch (Exception e) {
                t.state = State.PENDING;
            }
            t.createdAt = o.optLong("created", System.currentTimeMillis());
            t.elapsedMs = o.optLong("elapsed", 0);
            t.testedThisRun = o.optInt("tested", 0);
            t.useTargetDict = o.optBoolean("useTargetDict", false);
            t.useSmartSort = o.optBoolean("useSmartSort", false);
            /* 线索读取（2026-12-04）：
             *   新格式 → seedsSeal 解密
             *   旧格式 → "seeds" 是明文，读进内存并标记 legacy，由迁移重写
             * 解不开（换机/改签名/Keystore 被清）→ 空串 + legacySeedsPlain=false，
             * 调用方按"无线索"重建并触发续跑校验，不伪造。 */
            String sealedSeeds = o.optString("seedsSeal", "");
            String plainSeeds = o.optString("seeds", "");
            if (!sealedSeeds.isEmpty()) {
                String open = SecretBox.open(sealedSeeds);
                t.seedsJson = open == null ? "" : open;
                t.seedsSeal = sealedSeeds;
                t.seedsSealTried = true;
                t.legacySeedsPlain = false;
            } else if (!plainSeeds.isEmpty()) {
                t.seedsJson = plainSeeds;          // 旧明文：内存可用，盘上待迁移
                t.seedsSeal = "";
                t.seedsSealTried = false;
                t.legacySeedsPlain = true;
            } else {
                t.seedsJson = "";
                t.seedsSeal = "";
                t.seedsSealTried = false;
                t.legacySeedsPlain = false;
            }
            t.crackMode = o.optInt("crackMode", 0);
            // 旧版本数据没有这两个字段 → 取默认值，不抛异常、不伪造
            t.interrupted = o.optBoolean("interrupted", false);
            t.lastRunId = o.optString("lastRunId", "");
            // 1.9.39：旧数据缺这两个字段 → 保守档 + 不强制重跑（= 旧行为，不猜）
            t.skipPolicyId = o.optInt("skipPolicyId", 0);
            t.forceRerun = o.optBoolean("forceRerun", false);
            t.fromPlan = o.optBoolean("fromPlan", false);
            t.dictSha = o.optString("dictSha", "");
            t.genProfile = o.optString("genProfile", "");
            t.skipReason = o.optString("skipReason", "");
            return t;
        }
    }

    // ---------------------------------------------------------------- R7 状态恢复

    /**
     * 进程重启后的**状态归一**：把盘上残留的 {@code RUNNING} 归为可恢复状态。
     *
     * <h3>为什么必须做</h3>
     * {@code RUNNING} 只由正在跑的服务写入（见 {@code CrackService.executeTask}）。
     * 进程被杀 / 服务被回收后没人再改它 —— 于是界面会**永久**显示「进行中」，
     * 而实际上没有任何线程在跑（审计 R7）。
     *
     * <h3>归类（三条都要明确）</h3>
     * <ul>
     *   <li><b>可恢复</b>：{@code RUNNING → PAUSED}（offset 原样保留，点「继续」即可续跑）</li>
     *   <li><b>必须标为中断</b>：{@code interrupted = true}（用户能看到「上一轮被中断」）</li>
     *   <li><b>必须重新验证</b>：续跑不继承上一轮的实时证据 —— 由新的 runId +
     *       每个候选自己的窗口标记重新确立（见 {@code AttemptMarker}）</li>
     * </ul>
     *
     * <p>幂等：第二次调用不会再把 PAUSED 改回什么，也不会重复计数。
     *
     * @return 被归一的条数（0 = 没有残留的 RUNNING）
     */
    public static int normalizeInterrupted(List<Task> tasks) {
        if (tasks == null || tasks.isEmpty()) return 0;
        int n = 0;
        for (Task t : tasks) {
            if (t == null) continue;
            if (t.state == State.RUNNING) {
                t.state = State.PAUSED;
                t.interrupted = true;
                n++;
            }
        }
        return n;
    }

    private static final String FILE = "queue.json";

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE);
    }

    // ------------------------------------------------------------------ 存储接缝（P0-0）

    /**
     * 测试注入的存储实现；{@code null} = 使用生产实现。
     *
     * <p>包级可见，生产代码在包内也没有调用者（只有本类与测试会用）。
     * 默认 null 时行为与改造前完全一致。
     */
    private static volatile StoreIo testStore;

    /**
     * **仅供测试**：注入存储实现。传 {@code null} 恢复生产实现。
     *
     * <p>它只替换「字节怎么进出」，不改变 {@link #load}/{@link #save} 的任何判断逻辑。
     */
    static void setStoreForTest(StoreIo io) {
        testStore = io;
    }

    /** 当前生效的存储实现（注入优先）。 */
    private static StoreIo store(Context ctx) {
        StoreIo injected = testStore;
        if (injected != null) return injected;
        return new StoreIo.FileImpl(ctx.getFilesDir());
    }

    // 上一次 load 是不是**读失败**（而不是队列真的空）
    //
    // 2026-10-23 真事：队列里 16 个任务（含 5 条已爆破出的口令）被写成了 `[]`。
    // 链条是这样的：
    //   queue.json 读不到（比如 SELinux 标签不对）
    //     → load() 静默吞掉异常、返回空列表
    //     → 调用方（删除、清理、入队都一样）拿着空列表回写
    //     → 整个队列**永久消失**
    // 所以 load 失败必须留下痕迹，并且**拒绝接下来的空写入**。
    private static volatile boolean loadFailedFlag = false;

    /** 上一次 load 是否读失败 */
    public static boolean lastLoadFailed() { return loadFailedFlag; }

    /**
     * **仅供测试**：复位读取失败标志。
     *
     * <p>生产代码没有任何调用者；它只是让测试能在同一进程内构造
     * 「先失败、再成功」的序列。默认值本来就是 false，因此复位不改变生产语义。
     */
    static void resetLoadFailedForTest() { loadFailedFlag = false; }

    /**
     * 纯逻辑：这次写盘要不要拒绝。
     *
     * <p>只有「刚刚读失败过」+「要写空列表」同时成立才拒绝 ——
     * 用户自己清空队列（读取正常）不受影响，不能把正常功能也堵了。
     */
    public static boolean refuseSave(List<?> tasks, boolean loadFailed) {
        return loadFailed && (tasks == null || tasks.isEmpty());
    }

    /**
     * 原始 queue.json 文本里是否还有**明文命中口令**（纯函数，可离线断言）。
     *
     * <p>新格式永远写 {@code "hit":""}，所以只要出现非空的 {@code "hit":"…"}，
     * 就说明这份数据是旧版本留下的。
     */
    public static boolean hasLegacyPlaintextHit(String rawJson) {
        if (rawJson == null || rawJson.isEmpty()) return false;
        int at = 0;
        while ((at = rawJson.indexOf("\"hit\"", at)) >= 0) {
            int colon = rawJson.indexOf(':', at);
            if (colon < 0) return false;
            int q = rawJson.indexOf('"', colon + 1);
            if (q < 0) return false;
            if (q + 1 < rawJson.length() && rawJson.charAt(q + 1) != '"') return true;
            at = colon + 1;
        }
        return false;
    }

    // ------------------------------------------------------------------ 四态读取（P0-2a）

    /**
     * 一次读取的**完整状态**。
     *
     * <h3>为什么必须区分这四种</h3>
     * 旧实现只有「读到 / 没读到」两种表现，且都返回空列表 ——
     * 于是「文件本来就不存在」「文件坏了」「读不到（权限/IO）」在调用方眼里
     * **完全一样**，任何一次读失败后紧跟的写入都会把原文件覆盖掉。
     *
     * <ul>
     *   <li>{@link #COMPLETE} —— 存在、读全、解析全成功。**唯一允许据此写回的「有数据」状态。**</li>
     *   <li>{@link #ABSENT}   —— 确认文件不存在。写空是合法的（初始化新队列）。</li>
     *   <li>{@link #CORRUPT}  —— 存在但内容为空/非法/截断/部分元素损坏。**禁止覆盖。**</li>
     *   <li>{@link #IO_ERROR} —— 读的过程中发生真实 IO 异常。**禁止覆盖。**</li>
     * </ul>
     */
    public enum ReadState {
        COMPLETE, ABSENT, CORRUPT, IO_ERROR,
        /**
         * 已隔离（P0-2d）：base 与 .bak 同时存在，无法判断哪份可信。
         *
         * <p>两份原始文件**原样保留**，禁止任何写入，直到用户显式选择恢复来源。
         * 该状态由磁盘上的隔离标记持久化，**进程重启后仍然有效**。
         */
        QUARANTINED
    }

    /** 一次读取的结果（状态 + 数据 + 诊断）。 */
    public static final class ReadResult {
        public final ReadState state;
        /** COMPLETE 时是全部任务；其余状态一律为空列表（绝不给「部分结果」）。 */
        public final List<Task> tasks;
        /** 诊断串（不含敏感数据，不进任何判定）。 */
        public final String detail;

        ReadResult(ReadState state, List<Task> tasks, String detail) {
            this.state = state;
            this.tasks = tasks;
            this.detail = detail == null ? "" : detail;
        }

        public boolean usable() { return state == ReadState.COMPLETE; }
    }

    /** 最近一次读取的状态。**生产判定用它，不再依赖裸 boolean。** */
    private static volatile ReadState lastReadState = ReadState.ABSENT;

    /** 最近一次读取的状态（排查与测试用）。 */
    public static ReadState lastReadState() { return lastReadState; }

    private static ReadResult corrupt(String detail) {
        return new ReadResult(ReadState.CORRUPT, new ArrayList<Task>(), detail);
    }

    private static ReadResult ioError(String detail) {
        return new ReadResult(ReadState.IO_ERROR, new ArrayList<Task>(), detail);
    }

    // ------------------------------------------------------------------ 隔离（P0-2d）

    /** 隔离标记文件名。 */
    static final String QUARANTINE = FILE + ".quarantine";
    /** AtomicFile 会优先使用的事务备份名；与应用层冲突，正是隔离的触发条件。 */
    static final String LEGACY_BAK = FILE + ".bak";

    /** 是否已被隔离（只看标记，不碰数据文件）。 */
    static boolean isQuarantined(StoreIo io) {
        return io.isFile(QUARANTINE);
    }

    /**
     * 是否需要进入隔离。
     *
     * <p><b>修复（P0-2e）</b>：不再「base + .bak 同时存在就无条件隔离」。
     * 应用层自 P0-3 起改用 {@code .snapshot-<ts>} 备份，**不会再写 {@code .bak}**；
     * 因此当前出现的 {@code .bak} 只可能是「旧版代码残留」或「AtomicFile 事务残留」。
     * 把它无条件当作「两份都可能是权威」会让健康主文件被历史残留永久阻塞。
     *
     * <p>新判据：
     * <ul>
     *   <li>base 能完整解析 → **不需要隔离**（.bak 是历史残留，归档保留后继续读 base）。</li>
     *   <li>base 损坏/不可解析 → **需要隔离**（base 坏了，.bak 可能是唯一可救数据）。</li>
     * </ul>
     *
     * <p>不变式保持：base + .bak 同时存在时，仍**不调用 AtomicFile.openRead**
     * （它会优先读 .bak），读取 base 走的是本类的流式读取，不受 AtomicFile 干扰。
     */
    static boolean needsQuarantine(StoreIo io) {
        if (!io.isFile(FILE) || !io.isFile(LEGACY_BAK)) return false;
        // base 能完整解析 → 健康主文件，历史 .bak 不阻塞它
        return tryCountTasks(io, FILE) < 0;
    }

    /**
     * 把历史遗留的 .bak 归档为 .notchosen-<ts>（保留，不删除），
     * 让健康的 base 恢复正常读取。归档失败则保持原状（返回 false），
     * 由调用方决定后续（宁可下次再归档，也不强行覆盖）。
     */
    static boolean archiveLegacyBak(StoreIo io) {
        if (!io.isFile(LEGACY_BAK)) return true; // 已经没有了，幂等成功
        String dst = LEGACY_BAK + ".notchosen-" + System.currentTimeMillis();
        return io.rename(LEGACY_BAK, dst);
    }

    /** 读全部字节并算 SHA-256；失败返回 null。 */
    static String sha256Of(StoreIo io, String name) {
        try (java.io.InputStream in = io.openRead(name)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 建立隔离标记。**必须先于任何文件移动/隔离动作**。
     *
     * @return null = 成功；否则为失败原因
     */
    static String tryQuarantine(StoreIo io) {
        String baseSha = sha256Of(io, FILE);
        String bakSha = sha256Of(io, LEGACY_BAK);
        if (baseSha == null || bakSha == null) {
            return "无法读取原始文件以计算校验值（base=" + baseSha + " bak=" + bakSha + "）";
        }
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("store", FILE);
            o.put("reason", "BASE_AND_BAK");
            o.put("since", System.currentTimeMillis());
            org.json.JSONArray arr = new org.json.JSONArray();
            org.json.JSONObject b1 = new org.json.JSONObject();
            b1.put("role", "base");
            b1.put("name", FILE);
            b1.put("size", io.length(FILE));
            b1.put("sha256", baseSha);
            arr.put(b1);
            org.json.JSONObject b2 = new org.json.JSONObject();
            b2.put("role", "bak");
            b2.put("name", LEGACY_BAK);
            b2.put("size", io.length(LEGACY_BAK));
            b2.put("sha256", bakSha);
            arr.put(b2);
            o.put("entries", arr);
        } catch (Throwable t) {
            return "构造标记失败: " + t;
        }
        String payload = o.toString();
        try (java.io.OutputStream os = io.openWrite(QUARANTINE)) {
            os.write(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return "写标记失败: " + t;
        }
        // 回读校验：写不进去等于没隔离，绝不能当作成功
        String back = null;
        try (java.io.InputStream in = io.openRead(QUARANTINE)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            back = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "回读标记失败: " + t;
        }
        if (!payload.equals(back)) return "标记回读不一致（写入不完整）";
        return null;
    }

    // ------------------------------------------------------------------ 隔离恢复（P0-2e）

    /**
     * 用户选择的恢复来源。**没有默认值、没有无参重载** ——
     * 恢复只能由用户显式指定「恢复哪一份」，杜绝任何自动猜测。
     */
    public enum Role { BASE, BAK }

    /**
     * 隔离标记里记录的、可用于恢复决策的完整信息。
     *
     * <p>UI 必须据此展示「两份各是什么状态」，让用户决定恢复哪一份。
     * 字段只含 size/sha256/mtime，不含任何口令内容。
     */
    public static final class QuarantineInfo {
        public final String reason;
        public final long since;
        public final String baseSha256;
        public final long baseSize;
        public final long baseMtime;
        public final boolean baseParsable;
        public final int baseTaskCount;
        public final String bakSha256;
        public final long bakSize;
        public final long bakMtime;
        public final boolean bakParsable;
        public final int bakTaskCount;

        QuarantineInfo(String reason, long since,
                       String baseSha256, long baseSize, long baseMtime,
                       boolean baseParsable, int baseTaskCount,
                       String bakSha256, long bakSize, long bakMtime,
                       boolean bakParsable, int bakTaskCount) {
            this.reason = reason;
            this.since = since;
            this.baseSha256 = baseSha256;
            this.baseSize = baseSize;
            this.baseMtime = baseMtime;
            this.baseParsable = baseParsable;
            this.baseTaskCount = baseTaskCount;
            this.bakSha256 = bakSha256;
            this.bakSize = bakSize;
            this.bakMtime = bakMtime;
            this.bakParsable = bakParsable;
            this.bakTaskCount = bakTaskCount;
        }
    }

    /** 用 StoreIo 直接拿某个文件的 mtime（毫秒）；失败返回 -1。 */
    private static long mtimeOf(StoreIo io, String name) {
        try {
            java.io.File f = new java.io.File(io.describe().substring("file:".length()), name);
            return f.lastModified();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 只读尝试解析某份文件，返回任务数；解析失败返回 -1。 */
    private static int tryCountTasks(StoreIo io, String name) {
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    io.openRead(name), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) Task.fromJson(arr.getJSONObject(i));
            return arr.length();
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 读取隔离标记，返回可展示的结构化信息；无标记或标记损坏返回 null。
     *
     * <p>只读，不修改任何文件。UI 用它在「恢复状态」里正确展示队列隔离态，
     * 而不是继续显示「没有待处理的恢复记录」。
     */
    public static QuarantineInfo quarantineInfo(Context ctx) {
        StoreIo io = store(ctx);
        if (!isQuarantined(io)) return null;
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    io.openRead(QUARANTINE), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            JSONObject o = new JSONObject(sb.toString());
            String reason = o.optString("reason", "");
            long since = o.optLong("since", -1);
            JSONArray arr = o.optJSONArray("entries");
            String baseSha = "", bakSha = "";
            long baseSize = -1, bakSize = -1;
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                String role = e.optString("role", "");
                if ("base".equals(role)) {
                    baseSha = e.optString("sha256", "");
                    baseSize = e.optLong("size", -1);
                } else if ("bak".equals(role)) {
                    bakSha = e.optString("sha256", "");
                    bakSize = e.optLong("size", -1);
                }
            }
            long baseMtime = mtimeOf(io, FILE);
            long bakMtime = mtimeOf(io, LEGACY_BAK);
            int baseCount = tryCountTasks(io, FILE);
            int bakCount = tryCountTasks(io, LEGACY_BAK);
            return new QuarantineInfo(reason, since,
                    baseSha, baseSize, baseMtime, baseCount >= 0, baseCount,
                    bakSha, bakSize, bakMtime, bakCount >= 0, bakCount);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 解除隔离：用户显式选择恢复 base 或 bak。
     *
     * <p>流程（对应设计文档 §5.2，不变式 I5/I6/I7）：
     * <ol>
     *   <li>校验隔离标记存在（无标记 = 不在隔离态，直接失败）。</li>
     *   <li>校验所选那份的当前 SHA-256 与隔离标记里记录的一致（防隔离期间被篡改）。</li>
     *   <li>校验所选那份可完整解析成任务数组（防「恢复一份坏数据」）。</li>
     *   <li>把未选中的那份改名为 {@code .notchosen-<ts>}（**保留，不删除**）。</li>
     *   <li>删除隔离标记（原子性：先改名未选份、再删标记）。</li>
     *   <li>重新读取并验证队列，返回结果。</li>
     * </ol>
     *
     * <p><b>原子性保证</b>：未选份改名失败 → 中止，标记不动，两份都保留；
     * 标记删除失败 → 下次启动仍识别 QUARANTINED（幂等，可重试），不丢数据。
     *
     * @param chosen 用户显式选择的恢复来源（不允许为 null）
     * @return 恢复后的读取结果；state==COMPLETE 表示恢复成功且队列可读
     */
    public static ReadResult resolveQuarantine(Context ctx, Role chosen) {
        if (chosen == null) {
            return new ReadResult(ReadState.IO_ERROR, new ArrayList<Task>(),
                    "恢复来源未指定（必须用户显式选择 base 或 bak）");
        }
        StoreIo io = store(ctx);
        if (!isQuarantined(io)) {
            return new ReadResult(ReadState.IO_ERROR, new ArrayList<Task>(),
                    "当前不在隔离态，无需恢复");
        }

        // 1. 读隔离标记，取所选份的 sha256
        String chosenName = (chosen == Role.BASE) ? FILE : LEGACY_BAK;
        String chosenSha = null;
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    io.openRead(QUARANTINE), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            JSONObject o = new JSONObject(sb.toString());
            JSONArray arr = o.optJSONArray("entries");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e != null && chosenName.equals(e.optString("name", ""))) {
                    chosenSha = e.optString("sha256", "");
                }
            }
        } catch (Throwable t) {
            return new ReadResult(ReadState.IO_ERROR, new ArrayList<Task>(),
                    "隔离标记损坏，无法恢复: " + t);
        }
        if (chosenSha == null || chosenSha.isEmpty()) {
            return new ReadResult(ReadState.IO_ERROR, new ArrayList<Task>(),
                    "隔离标记里找不到所选份（" + chosenName + "）的记录");
        }

        // 2. 校验所选份 SHA-256（I6：防隔离期间被篡改）
        String nowSha = sha256Of(io, chosenName);
        if (nowSha == null || !nowSha.equals(chosenSha)) {
            return new ReadResult(ReadState.QUARANTINED, new ArrayList<Task>(),
                    "完整性校验失败：所选份 SHA-256 与隔离记录不一致（" + chosenName + "）");
        }

        // 3. 校验所选份可完整解析（防恢复坏数据）
        if (tryCountTasks(io, chosenName) < 0) {
            return new ReadResult(ReadState.QUARANTINED, new ArrayList<Task>(),
                    "所选份无法完整解析，拒绝恢复（" + chosenName + "）");
        }

        // 4. 未选中的那份 → .notchosen-<ts>（I7：保留，不删除）
        String otherName = (chosen == Role.BASE) ? LEGACY_BAK : FILE;
        if (io.isFile(otherName)) {
            String notChosen = otherName + ".notchosen-" + System.currentTimeMillis();
            if (!io.rename(otherName, notChosen)) {
                return new ReadResult(ReadState.QUARANTINED, new ArrayList<Task>(),
                        "未选中份改名失败，中止恢复（两份都保留）: " + otherName);
            }
        }

        // 5. 删除隔离标记（原子性：未选份已安全改名后才删标记）
        if (!io.delete(QUARANTINE)) {
            // 标记删不掉 → 下次仍识别 QUARANTINED，但未选份已被改名。
            // 此时 base 已就位、.bak 已改名，下次 needsQuarantine 不会再触发，
            // 只剩 isQuarantined 会命中。为幂等起见，尝试直接返回可读状态。
            // 实际上标记删除失败应视为恢复未完成，但数据已安全（base 在位）。
            return new ReadResult(ReadState.IO_ERROR, new ArrayList<Task>(),
                    "隔离标记删除失败（数据已安全，可重试恢复）: " + QUARANTINE);
        }

        // 6. 重新读取验证
        ReadResult r = read(io);
        lastReadState = r.state;
        return r;
    }

    /**
     * 读取队列的**唯一实现**：状态判定 + 全量解析。
     *
     * <p><b>部分解析必须整体失败</b>：任何一个元素坏掉，整个文件判 CORRUPT，
     * 不返回「前缀」。因为调用方拿到前缀后会原样写回，等于把尾部任务永久删除。
     */
    static ReadResult read(StoreIo io) {
        // ---- 0. 隔离检查（先于一切读取）
        if (isQuarantined(io)) {
            return new ReadResult(ReadState.QUARANTINED,
                    new ArrayList<Task>(), "已隔离，等待用户选择恢复来源");
        }
        // 健康 base + 历史 .bak：不隔离，归档 .bak 后继续读 base
        if (io.isFile(FILE) && io.isFile(LEGACY_BAK) && !needsQuarantine(io)) {
            if (!archiveLegacyBak(io)) {
                // 归档失败：保持原状，但 base 是健康的，仍可继续读。
                // 下次启动会再尝试归档；不因此阻塞队列读取。
                android.util.Log.w("WPAForge",
                        "历史 .bak 归档失败（base 仍健康，继续读取）: " + LEGACY_BAK);
            } else {
                android.util.Log.w("WPAForge",
                        "历史 .bak 已归档为 .notchosen（base 健康，不隔离）");
            }
        }
        if (needsQuarantine(io)) {
            String err = tryQuarantine(io);
            if (err == null) {
                return new ReadResult(ReadState.QUARANTINED,
                        new ArrayList<Task>(), "base 损坏且 .bak 存在，已隔离（两份原样保留）");
            }
            // 隔离失败 = 无法保证原文件安全 → 一律按 IO_ERROR 处理，禁止后续写入
            return ioError("隔离失败，拒绝继续: " + err);
        }

        // ---- 1. 存在性
        if (!io.isFile(FILE)) {
            // 存在但不是普通文件（目录/特殊文件）→ 内容不可信
            if (io.exists(FILE)) {
                return corrupt(FILE + " 存在但不是普通文件");
            }
            return new ReadResult(ReadState.ABSENT, new ArrayList<Task>(), "文件不存在");
        }

        // ---- 2. 读字节
        String text;
        try {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    io.openRead(FILE), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            text = sb.toString();
        } catch (java.io.FileNotFoundException e) {
            // FNFE **不能无条件当 ABSENT**：文件明明在，却报找不到 = 访问受限
            if (io.exists(FILE)) {
                return ioError("存在但打开时报 FileNotFound: " + e.getMessage());
            }
            return new ReadResult(ReadState.ABSENT, new ArrayList<Task>(), "读取时文件已不存在");
        } catch (java.io.IOException e) {
            return ioError("IO 异常: " + e);
        } catch (Throwable t) {
            return ioError("读取异常: " + t);
        }

        // ---- 3. 内容判定
        if (text.trim().isEmpty()) {
            // 空文件 / 纯空白：与「合法的空数组 []」必须区分
            return corrupt("内容为空（区别于合法的空数组）");
        }
        JSONArray arr;
        try {
            arr = new JSONArray(text);
        } catch (Throwable t) {
            return corrupt("JSON 非法: " + t);
        }
        List<Task> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            try {
                out.add(Task.fromJson(arr.getJSONObject(i)));
            } catch (Throwable t) {
                // 任一元素坏 → 整体 CORRUPT，**不返回前缀**
                return corrupt("第 " + i + " 个元素非法: " + t);
            }
        }
        return new ReadResult(ReadState.COMPLETE, out, "ok");
    }

    /**
     * **写失效镜像**（1.9.86 性能专项）。
     *
     * <h3>它解决什么</h3>
     * {@code notifyQueue()} 每次都 {@code load()} —— 一次完整文件读取 + 全量 JSON 解析，
     * 只为了把「刚写下去的同一份数据」再读回来。而一次任务收尾/派生下一本会调它十余次，
     * 全部发生在 worker 线程上，与引擎的 su 调用抢 IO。
     *
     * <h3>为什么不能简单缓存</h3>
     * 只缓存「本进程写进去的内容」是安全的：{@link #save} 成功后把刚写的那份
     * 设为镜像，任何一次读失败（{@link ReadState#CORRUPT} / {@link ReadState#IO_ERROR}）
     * 或外部可能改动（{@link #resetMirror}）都立刻失效。
     * <b>镜像永远只是"我自己刚写下去的东西"，不承担任何恢复判定。</b>
     */
    private static volatile List<Task> mirror = null;
    private static volatile String mirrorStore = "";

    /** 让镜像失效（外部可能改了文件 / 需要重新验证盘上状态时调用）。 */
    public static void resetMirror() {
        mirror = null;
    }

    /**
     * **界面推送专用**的队列读取（1.9.86 性能专项）。
     *
     * <h3>为什么不改 {@link #load}</h3>
     * {@code load} 承担「判断盘上数据是否可信」的职责（四态读取、隔离、
     * 读失败标志），任何缓存都会掩盖 CORRUPT / IO_ERROR —— 那是拿正确性换速度，
     * 绝不允许。
     *
     * <p>但 {@code notifyQueue()} 只是把「本进程刚写下去的那份数据」推给界面，
     * 它不需要重新验证盘上状态。所以单独开这个入口：**有写失效镜像就直接用，
     * 没有才回落真实 {@link #load}**。镜像只在 {@link #save} 成功后更新，
     * 任何读失败都会清掉它。
     */
    public static List<Task> loadSnapshot(Context ctx) {
        List<Task> m = mirror;
        if (m != null && store(ctx).describe().equals(mirrorStore)) {
            return new ArrayList<>(m);
        }
        return load(ctx);
    }

    /** 读取整个队列（对外兼容入口：返回列表，状态经 {@link #lastReadState()} 查询）。 */
    public static List<Task> load(Context ctx) {
        ReadResult r = read(store(ctx));
        lastReadState = r.state;
        // 兼容旧语义：只有 COMPLETE/ABSENT 不算「读失败」
        loadFailedFlag = (r.state != ReadState.COMPLETE && r.state != ReadState.ABSENT);
        if (loadFailedFlag) mirror = null;   // 读失败 → 镜像不可信，立即失效
        if (r.state != ReadState.COMPLETE && r.state != ReadState.ABSENT) {
            android.util.Log.e("WPAForge",
                    "队列读取失败（不当作空队列）: state=" + r.state
                            + " " + ctx(store(ctx)) + "/" + FILE + " → " + r.detail);
        }
        return r.tasks;
    }

    private static String ctx(StoreIo io) { return io == null ? "?" : io.describe(); }

    /**
     * 写回整个队列。
     *
     * <h3>写回前安全闸门（P0-2b）</h3>
     * <b>闸门判断依据是「本次写入前自己读到的状态」，不是调用方先前的 load 结果。</b>
     * 这样才能挡住「读失败 → 调用方拿空列表 → 写回」这条覆盖链，
     * 也不会被调用方之间的时序差异绕过。
     *
     * <pre>
     *   COMPLETE  → 允许写
     *   ABSENT    → 允许写（初始化新队列）
     *   CORRUPT   → 拒绝（原文件可能还有救，绝不覆盖）
     *   IO_ERROR  → 拒绝（读都读不到，写入等于赌命）
     * </pre>
     */
    public static boolean save(Context ctx, List<Task> tasks) {
        if (tasks == null) return false;
        try {
            StoreIo io = store(ctx);

            // ---- 闸门：以本次读取的真实状态为准
            ReadResult gate = read(io);
            lastReadState = gate.state;
            loadFailedFlag = (gate.state == ReadState.CORRUPT
                    || gate.state == ReadState.IO_ERROR);
            // 白名单：只有 COMPLETE / ABSENT 允许写。
            // 新增状态（QUARANTINED 等）默认拒绝 —— 宁可拒绝一次合法写入，
            // 也不能在无法证明原始数据安全的情况下覆盖用户数据。
            if (gate.state != ReadState.COMPLETE && gate.state != ReadState.ABSENT) {
                android.util.Log.e("WPAForge",
                        "拒绝写回：队列状态 " + gate.state + "（" + gate.detail + "）");
                return false;
            }

            JSONArray arr = new JSONArray();
            for (Task t : tasks) arr.put(t.toJson());
            // 二次防线（保留旧语义，QueueGuardTest 覆盖）
            if (refuseSave(tasks, loadFailedFlag)) {
                android.util.Log.e("WPAForge", "队列读取失败过，拒绝用空列表覆盖，避免误删");
                return false;
            }
            // ---- 写空之前先备一份（P0-3：**不再使用 <base>.bak**）
            //
            // 为什么改名：android.util.AtomicFile 把 `<base>.bak` 当作它自己的
            // 事务备份，并在 openRead 时**优先用它覆盖 base**。应用层若继续写
            // 同名文件，两套机制会互相吞掉对方的数据（已实测，见设计文档 §0.2）。
            // 因此应用层快照改用 `.snapshot-<ts>`，与 AtomicFile 的文件空间完全隔离。
            if (tasks.isEmpty() && io.isFile(FILE) && io.length(FILE) > 4) {
                String snapName = snapshotName(io);
                if (!copyFile(io, FILE, snapName)) {
                    // 备份失败必须明确处理：宁可拒绝这次清空，也不静默丢保护能力
                    android.util.Log.e("WPAForge", "清空前快照失败，拒绝本次清空: " + snapName);
                    return false;
                }
                android.util.Log.w("WPAForge", "队列被清空，已快照为 " + snapName);
            }

            // ---- 事务写（P0-3）：startWrite → 写 → finishWrite / failWrite
            java.io.OutputStream handle = null;
            try {
                handle = io.beginWrite(FILE);
                java.io.OutputStreamWriter w =
                        new java.io.OutputStreamWriter(handle, StandardCharsets.UTF_8);
                w.write(arr.toString());
                w.flush();
                // 注意：**不能 close**，句柄要交给 finishWrite 处理
            } catch (Throwable t) {
                if (handle != null) io.abortWrite(FILE, handle);
                android.util.Log.e("WPAForge", "写入事务失败（已回滚）: " + t);
                return false;
            }
            if (!io.finishWrite(FILE, handle)) {
                io.abortWrite(FILE, handle);
                android.util.Log.e("WPAForge", "提交事务失败（已回滚），原文件保持不变");
                mirror = null;
                return false;
            }
            /* 1.9.86：写成功 → 这份内容就是当前队列的权威快照（界面推送用）。
             * 存**副本**，避免调用方后续改自己的 list 污染镜像。
             * 注入测试用 StoreIo 时**不建镜像** —— 那会让「读失败必须被真实捕获」
             * 这类断言看到假数据，把正确性测试变成缓存命中测试。 */
            if (testStore == null) {
                mirror = new ArrayList<>(tasks);
                mirrorStore = io.describe();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 快照文件名：`.snapshot-<毫秒>`，并保证不与已有文件重名（防时间戳碰撞）。 */
    static String snapshotName() {
        long ts = System.currentTimeMillis();
        for (int i = 0; i < 1000; i++) {
            String name = FILE + ".snapshot-" + ts + (i == 0 ? "" : "-" + i);
            // 冲突检查交给调用方（需要 io），这里只给出候选；实际由 snapshotName(io) 保证
            return name;
        }
        return FILE + ".snapshot-" + ts;
    }

    /** 带冲突检测的快照命名（供 save 使用）。 */
    static String snapshotName(StoreIo io) {
        long ts = System.currentTimeMillis();
        for (int i = 0; i < 1000; i++) {
            String name = FILE + ".snapshot-" + ts + (i == 0 ? "" : "-" + i);
            if (!io.exists(name) && !io.isFile(name)) return name;
        }
        return FILE + ".snapshot-" + ts + "-overflow";
    }

    /** 复制文件（用流，保证跨实现可用）；失败返回 false。 */
    static boolean copyFile(StoreIo io, String from, String to) {
        try (java.io.InputStream in = io.openRead(from);
             java.io.OutputStream os = io.openWrite(to)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 加一个任务到队尾 */
    /** 兼容旧调用：默认两个开关都关 */
    public static Task enqueue(Context ctx, NetRecord target, String dictPath, String dictName) {
        return enqueue(ctx, target, dictPath, dictName, false, false, 0);
    }

    public static Task enqueue(Context ctx, NetRecord target, String dictPath, String dictName,
                               boolean useTargetDict, boolean useSmartSort) {
        return enqueue(ctx, target, dictPath, dictName, useTargetDict, useSmartSort, 0);
    }

    public static Task enqueue(Context ctx, NetRecord target, String dictPath, String dictName,
                               boolean useTargetDict, boolean useSmartSort, int crackMode) {
        return enqueue(ctx, target, dictPath, dictName, useTargetDict, useSmartSort, crackMode, "");
    }

    /** 带线索入队。seedsJson 必须落盘 —— 续跑要靠它重建同一份候选列表。 */
    public static Task enqueue(Context ctx, NetRecord target, String dictPath, String dictName,
                               boolean useTargetDict, boolean useSmartSort, int crackMode,
                               String seedsJson) {
        List<Task> list = load(ctx);
        // 同一个目标 + 同一个字典，避免重复排队
        for (Task t : list) {
            if (t.ssid.equals(target.ssid)
                    && t.dictPath.equals(dictPath == null ? "" : dictPath)
                    && (t.state == State.PENDING || t.state == State.RUNNING
                        || t.state == State.PAUSED)) {
                return t;
            }
        }
        Task t = Task.from(target, dictPath, dictName, useTargetDict, useSmartSort, crackMode,
                seedsJson);
        list.add(t);
        save(ctx, list);
        return t;
    }

    /**
     * 由**计划**派生下一本字典的任务。
     *
     * <h3>为什么不用 {@link #enqueue}</h3>
     * {@code enqueue} 带「同目标 + 同字典且仍在进行中 → 直接返回已有任务」的
     * 幂等逻辑，那是给用户手动排队用的。计划的派生需要两件 enqueue 不能保证的事：
     * <ul>
     *   <li>**offset 由计划说了算**（计划是唯一真相源，队列只是派生物）；</li>
     *   <li>档位与「强制重跑」必须跟着计划走，而不是读全局设置。</li>
     * </ul>
     *
     * <p>只继承目标与线索相关的字段（SSID / BSSID / 加密方式 / 派生开关 /
     * 智能排序 / 线索），**不继承**命中与统计字段 —— 那些是本字典自己的战果。
     */
    public static Task deriveForPlan(Context ctx, Task from, String dictPath, String dictName,
                                     int skipPolicyId, boolean forceRerun, int offset) {
        return deriveForPlan(ctx, from, dictPath, dictName, skipPolicyId, forceRerun,
                offset, "", -1);
    }

    /**
     * 由计划派生下一本字典的任务（带**内容身份**与**执行游标**）。
     *
     * <h3>1.9.86 为什么必须多两个参数</h3>
     * <ul>
     *   <li>{@code dictSha}：续命与去重靠内容身份而不是路径。旧实现派生完再由
     *       调用方 {@code TaskQueue.update} 补写一次 —— 中间窗口里任务的身份是空的，
     *       崩溃恢复后这本字典的历史就认不出来了。</li>
     *   <li>{@code execOffset}：起点必须是「真实执行位置」而不是 DIRECT 边界。
     *       旧实现只传 {@code nx.offset}（全 TIMEOUT 时恒 0），
     *       于是「计划说从第 45 条继续、派生出来的任务从第 1 条跑」。</li>
     * </ul>
     *
     * @param execOffset 计划里这一本的执行游标；{@code < 0} 表示未记录（回退 offset）
     */
    public static Task deriveForPlan(Context ctx, Task from, String dictPath, String dictName,
                                     int skipPolicyId, boolean forceRerun, int offset,
                                     String dictSha, int execOffset) {
        /* 1.9.87：ctx 允许为 null（与 enqueue / ensurePlanTask 一致）——
         * 注入 StoreIo 的测试与「服务未绑定」场景都走这条。旧实现要求 ctx 非空，
         * 而 enqueue 允许为空，两个入口行为不一致，导致同一段调用在测试里
         * 静默返回 null。 */
        if (from == null) return null;
        List<Task> list = load(ctx);
        /*
         * 1.9.87（P0）：派生必须**幂等**。
         *
         * 真机实证：同一本字典在队列里出现了两条任务（一条 STOPPED、一条 PAUSED），
         * 根因是两条路径各调了一次派生。虽然那次的具体病灶已经修掉，
         * 但「派生」这个动作本身就该自带去重 —— 只要它可能被调用两次，
         * 队列就一定会出现重复项，而重复项会被 nextPending 逐条执行。
         *
         * <p>判据：**同目标 + 同字典路径 + 仍是活动态**（PENDING/RUNNING/PAUSED）。
         * 命中则复用并校正由计划说了算的字段，不新建。
         * 已终结（DONE_* / STOPPED）的不复用 —— 那是历史记录，必须保留。
         */
        for (Task t0 : list) {
            if (t0 == null || !t0.fromPlan) continue;
            /* 跳过 seed 自身：它可能是同一目标上的另一本字典，
             * 也可能是「用户点开始」那条种子任务。命中它会把任务
             * 改写成下一本，破坏调用方语义。 */
            if (from.id != null && from.id.equals(t0.id)) continue;
            String tp = t0.dictPath == null ? "" : t0.dictPath;
            if (dictPath != null && !dictPath.isEmpty() && dictPath.equals(tp)
                    && isLive(t0.state)
                    && t0.ssid != null && t0.ssid.equals(from.ssid)) {
                t0.skipPolicyId = skipPolicyId == 1 ? 1 : 0;
                t0.forceRerun = forceRerun;
                t0.offset = Math.max(0, offset);
                if (execOffset >= 0 && execOffset > t0.resumeFrom()) {
                    t0.execIndex = Math.max(0, execOffset);
                }
                if (dictSha != null && !dictSha.isEmpty()) t0.dictSha = dictSha;
                return save(ctx, list) ? t0 : null;
            }
        }
        Task t = Task.from(from.toNetRecord(), dictPath, dictName,
                from.useTargetDict, from.useSmartSort, from.crackMode, from.seedsJson);
        t.skipPolicyId = skipPolicyId == 1 ? 1 : 0;
        t.forceRerun = forceRerun;
        t.offset = Math.max(0, offset);
        t.execIndex = execOffset < 0 ? -1 : Math.max(0, execOffset);
        t.dictSize = 0;
        t.dictSha = dictSha == null ? "" : dictSha;
        t.fromPlan = true;          // 来源标记：计划派生
        list.add(t);
        // 2026-11-02 审计修复：原来忽略 save 的返回值、无条件返回 t，
        // 于是调用方的「派生失败」分支成了死代码，写盘失败时静默丢一本。
        return save(ctx, list) ? t : null;
    }

    /**
     * **幂等**地保证「计划当前那一本」在队列里有可执行任务。
     *
     * <h3>它与 {@link #deriveForPlan} 的区别</h3>
     * {@code deriveForPlan} 每次都新建（给「刚跑完一本、要开下一本」用）；
     * 本方法给**恢复**用：同一本可能已经被补建过（重复启动、连续恢复），
     * 所以先找同字典且仍在进行中的任务 —— 找到就复用并只校正由计划说了算的
     * 字段（档位 / 强制重跑 / offset），找不到才新建。
     *
     * <h3>PAUSED 的处理</h3>
     * 计划模式下，计划已经把状态置为 RUNNING 并**明确指向这一本**，
     * 那么这条 PAUSED 就是「计划要跑的那一本」，恢复为 PENDING。
     * 普通队列模式不走这里，原暂停语义不受影响。
     *
     * @return 可执行的任务；{@code null} = 落盘失败（**不假装成功**）
     */
    public static Task ensurePlanTask(Context ctx, io.github.wlmosv_png.wpaforge.core.NetRecord target,
                                     String dictPath, String dictName,
                                     int skipPolicyId, boolean forceRerun, int offset,
                                     boolean useTargetDict, boolean useSmartSort,
                                     int crackMode, String seedsJson) {
        return ensurePlanTask(ctx, target, dictPath, dictName, skipPolicyId, forceRerun,
                offset, "", -1, useTargetDict, useSmartSort, crackMode, seedsJson);
    }

    /**
     * 幂等补建（带内容身份与执行游标，1.9.86）。
     *
     * @param dictSha    计划里这一本的内容身份；用于补齐任务身份，空串表示未知
     * @param execOffset 计划里这一本的执行游标；{@code < 0} 表示未记录（回退 offset）
     */
    public static Task ensurePlanTask(Context ctx, io.github.wlmosv_png.wpaforge.core.NetRecord target,
                                     String dictPath, String dictName,
                                     int skipPolicyId, boolean forceRerun, int offset,
                                     String dictSha, int execOffset,
                                     boolean useTargetDict, boolean useSmartSort,
                                     int crackMode, String seedsJson) {
        if (ctx == null || target == null) return null;
        List<Task> list = load(ctx);
        for (Task t : list) {
            if (t == null) continue;
            String tp = t.dictPath == null ? "" : t.dictPath;
            /*
             * 1.9.86 修复（P2）：复用条件必须同时满足三条。
             *
             * 旧实现只比 dictPath + 活动态，于是「用户手动入队的一份与计划第 N 本
             * 同路径的普通任务」会被计划**当成自己的任务**复用，并且被改写
             * offset/skipPolicy —— 用户那条普通任务的进度被计划无声篡改。
             * 现在要求：① 同一路径；② 活动态；③ **本身就是计划派生的**；
             * ④ 目标网络一致（不同网络的同名任务绝不能互相顶替）。
             */
            if (dictPath != null && !dictPath.isEmpty() && dictPath.equals(tp)
                    && t.fromPlan
                    && isLive(t.state)
                    && t.ssid != null && t.ssid.equals(target.ssid)) {
                t.skipPolicyId = skipPolicyId == 1 ? 1 : 0;
                t.forceRerun = forceRerun;
                t.offset = Math.max(0, offset);
                /* 1.9.86：复用路径同样要校正内容身份与执行游标 ——
                 * 否则「计划说从第 45 条继续」在这条分支上依然被丢掉。 */
                if (dictSha != null && !dictSha.isEmpty()) t.dictSha = dictSha;
                if (execOffset >= 0 && execOffset > t.resumeFrom()) {
                    t.execIndex = Math.max(0, execOffset);
                }
                if (t.state == State.PAUSED) t.state = State.PENDING;
                return save(ctx, list) ? t : null;
            }
        }
        Task t = Task.from(target, dictPath, dictName, useTargetDict, useSmartSort,
                crackMode, seedsJson);
        t.skipPolicyId = skipPolicyId == 1 ? 1 : 0;
        t.forceRerun = forceRerun;
        t.offset = Math.max(0, offset);
        t.execIndex = execOffset < 0 ? -1 : Math.max(0, execOffset);
        t.dictSha = dictSha == null ? "" : dictSha;
        t.fromPlan = true;          // 来源标记：计划派生
        list.add(t);
        return save(ctx, list) ? t : null;
    }

    /**
     * 计划模式显式入队：把「用户点了开始计划」这条种子任务标成计划派生。
     *
     * <p>与 {@link #enqueue} 的差别只有来源标记 —— 去重、字段填充完全一致。
     * 有了这个标记，执行侧才能区分「用户单字典任务」与「计划任务」。
     */
    public static Task enqueuePlan(Context ctx, NetRecord target, String dictPath,
                                   String dictName) {
        return enqueuePlan(ctx, target, dictPath, dictName, 0);
    }

    public static Task enqueuePlan(Context ctx, NetRecord target, String dictPath,
                                   String dictName, int crackMode) {
        Task t = enqueue(ctx, target, dictPath, dictName, false, false, crackMode, "");
        if (t == null) return null;
        if (!t.fromPlan) {
            List<Task> list = load(ctx);
            boolean changed = false;
            for (Task x : list) {
                if (x != null && t.id.equals(x.id) && !x.fromPlan) {
                    x.fromPlan = true;
                    changed = true;
                }
            }
            if (changed) save(ctx, list);
            t.fromPlan = true;
        }
        return t;
    }

    /** 队列里是否有「计划派生」的待办任务（用于执行侧判断该不该让计划接管）。 */
    public static boolean hasPlanWork(Context ctx) {
        for (Task t : load(ctx)) {
            if (t != null && t.fromPlan
                    && (t.state == State.PENDING || t.state == State.RUNNING
                        || t.state == State.PAUSED)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 这条任务是否「还能被跑起来」（= {@link #nextPending} 会选中它）。
     *
     * <p>1.9.86 提取：PENDING / RUNNING / PAUSED 三态在
     * {@code nextPending}、{@code hasWork}、{@code stopPlanTasks} 里各写了一遍，
     * 只要有一处漏写就会出现「作废了却还能跑」这种自相矛盾。现在只有一个定义。
     */
    public static boolean isLive(State s) {
        return s == State.PENDING || s == State.RUNNING || s == State.PAUSED;
    }

    /**
     * 清理**重复的计划任务**（1.9.87）。
     *
     * <h3>为什么需要它（而不是只靠 deriveForPlan 幂等）</h3>
     * 幂等只能防「以后不再重复」。但真机上已经存在的重复项（同一目标 +
     * 同一字典路径 + 多条活动任务）会被 {@code nextPending} 逐条执行 ——
     * 用户看到的是「同一本字典跑了两遍」。旧版本产生的这类脏队列必须能自愈。
     *
     * <p>规则：同一 {@code targetKey} + 同一 {@code dictPath} 的多条 fromPlan 活动任务中，
     * <b>保留进度最靠后的一条</b>（{@code resumeFrom()} 最大，其次取最新的），
     * 其余置 STOPPED 并写 {@code skipReason}，让用户知道它们为什么没跑。
     *
     * <p>不碰：非计划任务、已终结任务、不同目标的同名任务。
     *
     * @return 被作废的条数
     */
    public static int dedupePlanTasks(Context ctx) {
        List<Task> list = load(ctx);
        if (list == null || list.size() < 2) return 0;
        java.util.Map<String, Task> keep = new java.util.HashMap<>();
        int n = 0;
        for (Task t : list) {
            if (t == null || !t.fromPlan || !isLive(t.state)) continue;
            String key = TriedSet.targetKey(t.bssid, t.ssid) + "|"
                    + (t.dictPath == null ? "" : t.dictPath);
            Task prev = keep.get(key);
            if (prev == null) {
                keep.put(key, t);
                continue;
            }
            /* 保留进度更靠后的那条；并列则保留创建更晚的（更可能是当前有效任务）。 */
            Task winner = prev.resumeFrom() > t.resumeFrom() ? prev
                    : (prev.resumeFrom() < t.resumeFrom() ? t
                    : (prev.createdAt >= t.createdAt ? prev : t));
            Task loser = winner == prev ? t : prev;
            loser.state = State.STOPPED;
            loser.skipReason = "重复的计划任务（同一本字典已在队列中），已自动作废";
            keep.put(key, winner);
            n++;
        }
        if (n > 0) save(ctx, list);
        return n;
    }

    /**
     * 作废计划派生的**全部活动任务**（PENDING / RUNNING / PAUSED → STOPPED）。
     *
     * <h3>1.9.86 修复（P1）：范围从「只 PENDING」扩到三个活动态</h3>
     * 旧实现判据写死 {@code t.state == State.PENDING}。而
     * {@link #nextPending} 把 PAUSED / RUNNING 也算待办，于是：
     * <pre>
     *   计划 STOPPED → stopPlanTasks 只作废 PENDING
     *     → 那条 PAUSED 的计划任务留在队头
     *     → 下次 startQueue：planRelevant=true → decide 因终态 BLOCK
     *     → 又一次 stopPlanTasks，还是不改它 → 任务永久卡在队头
     *   若同时有普通任务：hasPlainWork=true 放行 →
     *     runQueue 无 planMode → **计划任务被当普通任务跑掉**
     * </pre>
     * 这正是用户报的「计划说结束了，实际还在跑，不知道跑的是哪一本」。
     *
     * <p>RUNNING 也一并作废：调用点都在「计划已终态 / 用户显式停止」路径上，
     * 此时那条 RUNNING 只可能是残留（真正在跑的那条由 {@code stopAll} 处理）。
     *
     * @return 被改动的任务数
     */
    public static int stopPlanTasks(Context ctx) {
        List<Task> list = load(ctx);
        int n = 0;
        for (Task t : list) {
            if (t != null && t.fromPlan && isLive(t.state)) {
                t.state = State.STOPPED;
                n++;
            }
        }
        if (n > 0) save(ctx, list);
        return n;
    }


    /**
     * **移除**「计划派生」的任务（彻底清理）。
     *
     * <p>与 {@link #stopPlanTasks} 的区别：本方法把条目从队列里删掉，
     * 适合「删除计划」时一并清干净。同样只动 fromPlan 任务。
     *
     * @return 被移除的任务数
     */
    public static int removePlanTasks(Context ctx) {
        List<Task> list = load(ctx);
        int before = list.size();
        List<Task> keep = new java.util.ArrayList<>(list.size());
        for (Task t : list) {
            if (t != null && t.fromPlan) continue;
            keep.add(t);
        }
        int removed = before - keep.size();
        if (removed > 0) save(ctx, keep);
        return removed;
    }

    /**
     * 取下一个待处理任务（跳过已完成的）。
     *
     * <p>1.9.86：判据收敛到 {@link #isLive(State)}。旧实现把三个状态写死在这里，
     * 而 {@code stopPlanTasks} 只作废 PENDING —— 两边判据不一致，
     * 才会出现「作废了却还能被 nextPending 选中」这种自相矛盾。
     */
    public static Task nextPending(Context ctx) {
        for (Task t : load(ctx)) {
            if (t != null && isLive(t.state)) return t;
        }
        return null;
    }

    /**
     * 作废**指定目标**上「非计划派生」的活动任务（1.9.99）。
     *
     * <h3>为什么切换模式必须清它</h3>
     * 用户先按单字典入队一条任务（{@code fromPlan=false}）、随后改用多字典计划。
     * 那条单字典待办会一直躺在队列里：
     * <ul>
     *   <li>计划模式开跑时 {@code nextPending} 先取到它，
     *       {@code applyPlanOverrides} 把它的字典**静默换成**计划当前本 ——
     *       用户以为自己选的字典在跑，其实跑的是另一本；</li>
     *   <li>计划结束后它又会被当普通任务执行（用户早已忘记它存在）。</li>
     * </ul>
     * 所以开始计划前明确作废同目标的单字典待办，并在界面说清楚。
     *
     * <p>边界（一条不少地守住）：只碰**同一目标**、只碰 PENDING/PAUSED/RUNNING、
     * 绝不碰 {@code fromPlan=true} 的计划任务、绝不删条目（只置 STOPPED，可追溯）。
     *
     * @return 被作废的条数
     */
    public static int stopPlainTasksForTarget(Context ctx, String targetKey) {
        if (targetKey == null || targetKey.isEmpty()) return 0;
        List<Task> list = load(ctx);
        int n = 0;
        for (Task t : list) {
            if (t == null || t.fromPlan) continue;
            if (t.state != State.PENDING && t.state != State.PAUSED
                    && t.state != State.RUNNING) continue;
            if (!targetKey.equals(TriedSet.targetKey(t.bssid, t.ssid))) continue;
            t.state = State.STOPPED;
            n++;
        }
        if (n > 0) save(ctx, list);
        return n;
    }

    /**
     * 作废**指定目标**的全部活动任务（计划任务 + 单字典任务都算）。
     *
     * <h3>为什么需要它（1.9.114）</h3>
     * 用户跑着多字典计划，暂停，然后改选一本普通字典 —— 他表达的是
     * 「这个跑法我不跑了」，而不是「请给我两个跑法」。
     *
     * <p>旧实现只会把 {@code usePlanMode} 置 false，队列里那条 PAUSED 计划任务
     * 原样留着，于是同一个目标上同时存在两种跑法的待办：
     * <ul>
     *   <li>「继续」接着跑那条计划任务（旧字典）；</li>
     *   <li>「开始」按新字典另起一条；</li>
     * </ul>
     * 用户必须在两个按钮之间猜哪个才是自己要的 —— 这就是「怎么只有停止才管用」。
     *
     * <p>本方法让「换跑法」成为一次**交接**：旧跑法的待办作废，新跑法接管。
     * 已试记录（{@link TriedSet}，按目标键存）**一条不动** —— 换字典后
     * 跑过的口令照样会被跳过，进度不会白费。
     *
     * <p>边界：只碰同一目标、只碰活动态、只置 STOPPED（不删条目，可追溯）。
     *
     * @return 被作废的条数
     */
    public static int stopAllLiveTasksForTarget(Context ctx, String targetKey) {
        if (targetKey == null || targetKey.isEmpty()) return 0;
        List<Task> list = load(ctx);
        int n = 0;
        for (Task t : list) {
            if (t == null || !isLive(t.state)) continue;
            if (!targetKey.equals(TriedSet.targetKey(t.bssid, t.ssid))) continue;
            t.state = State.STOPPED;
            n++;
        }
        if (n > 0) save(ctx, list);
        return n;
    }

    /**
     * 取**指定目标**的下一条待办（1.9.99）。
     *
     * <h3>为什么必须有它</h3>
     * 队列允许同时存在多个目标的条目（用户先后在几个网络上建过任务）。
     * {@link #nextPending} 只看状态、不看目标，于是：
     * <ul>
     *   <li>计划按「队首任务的目标」加载 —— 可能是另一个网络；</li>
     *   <li>界面显示的是用户刚选的目标，「继续」实际却跑到别的网络上。</li>
     * </ul>
     * 真机 2026-12-20：队列首条 92:93 的暂停计划任务、第三条 6A:93 的暂停任务，
     * 顶部显示 6A:93、继续跑 92:93。
     *
     * <p>一次运行只服务一个目标：服务端开跑时锁定目标键，之后只用本方法取待办。
     *
     * @param targetKey 目标键（{@code TriedSet.targetKey}）；空串等价于 {@link #nextPending}
     * @return 该目标的第一条 PENDING/RUNNING/PAUSED；没有则 null
     */
    public static Task nextPendingForTarget(Context ctx, String targetKey) {
        if (targetKey == null || targetKey.isEmpty()) return nextPending(ctx);
        List<Task> all = load(ctx);
        /* 1.9.99：两轮扫描 —— 先 PENDING/RUNNING（「已经排好、就等执行」），
         * 再 PAUSED（需要用户点继续才会跑）。
         *
         * 旧实现按文件顺序直接返回第一条活动任务。于是「刚被置为 PENDING 的那条」
         * 只要排在某个 PAUSED 之后，就会被跳过 —— 真机上表现为
         * 「点了继续，服务却去接管另一条暂停任务」。
         */
        for (Task t : all) {
            if (t == null) continue;
            if (t.state != State.PENDING && t.state != State.RUNNING) continue;
            if (targetKey.equals(TriedSet.targetKey(t.bssid, t.ssid))) return t;
        }
        for (Task t : all) {
            if (t == null || t.state != State.PAUSED) continue;
            if (targetKey.equals(TriedSet.targetKey(t.bssid, t.ssid))) return t;
        }
        return null;
    }

    /** 更新某个任务（按 id 匹配） */
    public static boolean update(Context ctx, Task task) {
        List<Task> list = load(ctx);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(task.id)) {
                list.set(i, task);
                return save(ctx, list);
            }
        }
        list.add(task);
        return save(ctx, list);
    }

    /** 删除某个任务 */
    public static boolean remove(Context ctx, String id) {
        List<Task> list = load(ctx);
        List<Task> out = new ArrayList<>();
        for (Task t : list) if (!t.id.equals(id)) out.add(t);
        return save(ctx, out);
    }

    /** 清空已完成/已停止的任务 */
    public static int clearFinished(Context ctx) {
        List<Task> list = load(ctx);
        List<Task> out = new ArrayList<>();
        int removed = 0;
        for (Task t : list) {
            if (t.state == State.DONE_HIT || t.state == State.DONE_MISS
                    || t.state == State.STOPPED) {
                removed++;
            } else {
                out.add(t);
            }
        }
        save(ctx, out);
        return removed;
    }

    /** 队列里是否还有活干（判据同 {@link #nextPending}，统一走 {@link #isLive}）。 */
    public static boolean hasWork(Context ctx) {
        for (Task t : load(ctx)) {
            if (t != null && isLive(t.state)) return true;
        }
        return false;
    }

    /**
     * 只更新进度字段（offset / elapsedMs），**不碰 state**。
     *
     * <p>为什么必须单独开一个入口：任务运行期间盘上的 state 可能已经被 UI 改过
     * （用户点暂停 / 继续）。拿内存里那个**任务开始时的快照**整对象回写，
     * 就会把用户刚点出来的新状态覆盖回旧值 —— 实测表现就是
     * 「暂停收尾期点了继续，却没反应」（2026-10-23 08:52:38 实机）。
     */
    public static boolean updateProgress(Context ctx, String id, int offset, long elapsedMs) {
        List<Task> list = load(ctx);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                list.get(i).offset = offset;
                list.get(i).elapsedMs = elapsedMs;
                return save(ctx, list);
            }
        }
        return false;
    }

    /**
     * 只更新「续跑三件套」：执行游标 / 待复验队列 / 阶段（1.9.69）。
     *
     * <p>为什么不能复用 {@link #updateProgress}：那个方法要求 offset &gt; 0
     * （调用方 saveProgress 在 offset &lt;= 0 时直接返回），而本轮全是无结论时
     * offset 恰好是 0 —— 也正是最需要落盘执行游标的时候。
     */
    public static boolean updateCursorState(Context ctx, String id,
                                            int execIndex, String recheckCsv, int phase) {
        return updateCursorState(ctx, id, execIndex, recheckCsv, phase, -1);
    }

    /** 写游标状态 + 已排除计数（{@code excluded < 0} = 不改它）。 */
    public static boolean updateCursorState(Context ctx, String id,
                                            int execIndex, String recheckCsv, int phase,
                                            int excluded) {
        List<Task> list = load(ctx);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                list.get(i).execIndex = execIndex;
                list.get(i).recheckCsv = recheckCsv == null ? "" : recheckCsv;
                list.get(i).phase = Math.max(1, Math.min(2, phase));
                if (excluded >= 0) list.get(i).excluded = excluded;
                return save(ctx, list);
            }
        }
        return false;
    }

    /**
     * 是否**确实有人点了继续**（只有 PENDING 才算）。
     *
     * <p>与 {@link #hasWork} 的区别：hasWork 把 PAUSED / RUNNING 也算「有事可做」，
     * 拿它判断「要不要补一次启动」会把普通的重复 start 也算进去，导致空转。
     */
    public static boolean hasPending(Context ctx) {
        for (Task t : load(ctx)) {
            if (t.state == State.PENDING) return true;
        }
        return false;
    }
}
