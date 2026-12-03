package io.github.wlmosv_png.wpaforge.audit;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 线索档案：**按目标分开存，仅此一种来源**。
 *
 * ── 为什么按目标分 ────────────────────────────────────────────
 * 用户的原话："每个网络都不一样，不能按照同一套词汇吧"。
 * 所以每个网一份 `files/profile/<bssid>.seeds`，互不影响。
 *
 * ── 为什么没有"默认模板" ─────────────────────────────────────
 * 上一版做过一个跨目标的"默认模板"，用户直接砍掉：
 * 「默认模块没必要存在，每个 wifi 都是不一样的，你把这个设计了有啥用」。
 * 事后看是对的 —— 它带来的唯一便利（同一家的多个 AP 不用重填）
 * 远小于它造成的困惑：模板内容会被自动填进每个新目标，
 * 于是"清空本目标"看起来完全失效（清完再打开，模板内容又冒出来）。
 * 现在打开就是空的。
 *
 * ── 两种"空"要分清 ──────────────────────────────────────────
 *   没有档案 = 从没处理过这个目标
 *   空档案   = 用户明确清空过（写空档案而不是删文件，让这个决定是持久的）
 *
 * <h3>2026-12-03 隐私整改（P0-1）</h3>
 *
 * <h4>为什么必须加密</h4>
 * 旧实现直接用 {@code FileOutputStream} 把 {@link SeedModel#encode()} 写下去，
 * 也就是把**手机号全号、旧口令原文、门牌、宽带账号**以纯文本落在
 * {@code /data/data/<pkg>/files/profile/<bssid>.seeds}。root 设备上任何
 * root 应用、任何一次 adb pull、任何一份"导出诊断包"都能直接读走。
 * 而同一个 App 里 {@code HistStore} 的命中口令早已走 {@code SecretBox}
 * （见 {@code PlaintextHygieneTest}）—— 两套标准，这一处是漏的。
 *
 * <h4>落盘格式（v2）</h4>
 * <pre>
 *   第 1 行：wpf-seeds-v2
 *   第 2 行：E                 ← 空档案（无任何用户数据，不需要加密）
 *        或  S:v1:&lt;b64 iv&gt;:&lt;b64 ct&gt;   ← SecretBox（Android Keystore AES-256-GCM）
 * </pre>
 * 空档案单独用 {@code E} 标记：它不含任何秘密，且必须能与"读失败"区分开
 * （读失败绝不能伪装成"用户清空过"）。
 *
 * <h4>三条硬纪律</h4>
 * <ol>
 *   <li><b>加密不可用就不写</b>：{@code SecretBox} 没装好时返回
 *       {@link SaveResult#FAILED_ENCRYPT}，**绝不退回明文**。
 *       代价是这次保存失败（界面上看得见），而不是悄悄留一份明文。</li>
 *   <li><b>写回读校验</b>：写完必须重新读回并解密，内容与原文逐字节一致才算成功。
 *       校验不过按失败处理，且 {@link AtomicFileOp} 保证目标文件保持原样。</li>
 *   <li><b>解密失败不覆盖</b>：读到 {@link Status#DECRYPT_FAILED} 时
 *       {@link #pick} 返回不可读状态，界面据此提示"档案无法解密"，
 *       **不会**用一个空模型顶替，也就不会在下次保存时把旧密文冲掉。</li>
 * </ol>
 *
 * <h4>旧明文怎么办</h4>
 * {@link #migrate} 负责把 v1（纯明文）升级成 v2：先备份 {@code *.plain.bak}，
 * 再原子重写，最后回读验证并删掉明文原件。它是幂等的，且
 * **加密不可用时不做任何破坏性动作**（宁可留着明文并报出来，也不删用户数据）。
 */
public final class ProfileStore {

    private static final String DIR = "profile";

    /** 上一版遗留的默认模板文件名；已废弃，会被清掉 */
    private static final String LEGACY_TEMPLATE = "_default.seeds";

    /** v2 格式标识（第 1 行） */
    public static final String MAGIC = "wpf-seeds-v2";
    /** 空档案标记（第 2 行）；不含任何用户数据 */
    public static final String MARK_EMPTY = "E";
    /** 密文行前缀（第 2 行） */
    public static final String MARK_SEALED = "S:";

    /** 迁移备份后缀。**只在这里出现一次**，删除时按它扫残留。 */
    public static final String BAK_SUFFIX = ".plain.bak";

    private ProfileStore() {}

    // ---------------------------------------------------------------- 状态

    /** 读取结果的状态。**必须能区分"没有"与"读不了"**。 */
    public enum Status {
        /** 从没处理过这个目标 */
        MISSING,
        /** 用户明确清空过（空档案，持久决定） */
        EMPTY_OWNED,
        /** 正常读到并解密成功 */
        OK,
        /** 读到的是旧版明文（内容可用，但磁盘上仍是明文，待迁移） */
        LEGACY_PLAIN,
        /** 文件存在但解不开（换机、改签名、Keystore 被清） */
        DECRYPT_FAILED,
        /** 文件存在但格式不认识（被外部改坏） */
        CORRUPT,
        /** IO 错误 */
        IO_ERROR;

        /** 是否拿到了**可用的**线索内容 */
        public boolean usable() {
            return this == OK || this == EMPTY_OWNED || this == LEGACY_PLAIN;
        }

        /** 是否属于"文件存在但读不出内容" */
        public boolean broken() {
            return this == DECRYPT_FAILED || this == CORRUPT || this == IO_ERROR;
        }
    }

    /** 一次读取的完整结果。 */
    public static final class Loaded {
        public final Status status;
        /** 可用内容；{@link Status#usable()} 为 false 时是 null（不是空模型！） */
        public final SeedModel seeds;

        Loaded(Status s, SeedModel m) {
            this.status = s;
            this.seeds = m;
        }

        static Loaded of(Status s, SeedModel m) { return new Loaded(s, m); }
    }

    /** 保存结果。**失败必须能被界面区分**，不能笼统说"保存失败"。 */
    public enum SaveResult {
        OK,
        /** 加密通道不可用或加密失败 —— **没有写任何东西**（尤其没有写明文） */
        FAILED_ENCRYPT,
        /** 写临时文件失败 */
        FAILED_WRITE,
        /** 落盘同步失败 */
        FAILED_SYNC,
        /** 写完回读校验不通过（内容对不上或解不开） */
        FAILED_VALIDATION,
        /** 原子替换失败 */
        FAILED_MOVE,
        /** 目标路径存在但不是普通文件 */
        TARGET_NOT_REGULAR,
        FAILED_UNKNOWN;

        public boolean ok() { return this == OK; }
    }

    // ---------------------------------------------------------------- 读

    /**
     * 本目标档案的完整读取结果（**生产路径请用这个**）。
     *
     * <p>与 {@link #loadTarget} 的区别：这里能区分「没有档案」和「档案读不了」。
     * 后者绝不能当成前者 —— 否则用户会看到"线索没了"，而实际是解不开。
     */
    public static Loaded read(Context ctx, String key) {
        return readFile(file(ctx, key));
    }

    /**
     * 文件级读取（**纯 IO，不依赖 Context**）。
     *
     * <p>分层理由：Android {@code Context} 在桌面 JVM 上是 stub，无法构造；
     * 而"档案怎么解析"这件事与"档案在哪个目录"无关。把两者分开，
     * 隐私与迁移逻辑就能被离线测试**直接跑生产实现**，不需要测试副本。
     */
    public static Loaded readFile(File f) {
        if (f == null || !f.isFile()) return Loaded.of(Status.MISSING, null);
        try {
            if (f.length() == 0) {
                // 旧版 clearTarget 写的是 0 字节文件。语义 = 用户清空过。
                return Loaded.of(Status.EMPTY_OWNED, new SeedModel());
            }
            String raw = readAll(f);
            if (raw.isEmpty()) return Loaded.of(Status.EMPTY_OWNED, new SeedModel());

            if (isV2(raw)) return decodeV2(raw);
            return decodeLegacy(raw);
        } catch (Throwable t) {
            warn("线索档案读取失败: " + t.getClass().getSimpleName());
            return Loaded.of(Status.IO_ERROR, null);
        }
    }

    /** 只取内容；读不到（含读不了）返回 {@code null}。**不把失败伪装成空**。 */
    public static SeedModel loadTarget(Context ctx, String key) {
        Loaded l = read(ctx, key);
        return l.seeds;
    }

    /** 本目标是否处理过（**空档案也算** —— 见 {@link #clearTarget} 的语义说明） */
    public static boolean hasTarget(Context ctx, String key) {
        return file(ctx, key).isFile();
    }

    // ---------------------------------------------------------------- 写

    /**
     * 保存本目标档案。
     *
     * <p><b>加密不可用时返回 {@link SaveResult#FAILED_ENCRYPT} 且不写任何东西。</b>
     * 空模型不需要加密（它不含任何用户数据），写 {@code E} 标记。
     */
    public static SaveResult saveTarget(Context ctx, String key, SeedModel m) {
        return writeFile(file(ctx, key), m);
    }

    /**
     * 清空本目标的线索。
     *
     * **写成"空档案"而不是删文件** —— 两者语义不一样：
     *   没有档案 = 从没处理过这个目标
     *   空档案   = 用户明确说过"这个网不用线索"
     * 前者将来可能被其它逻辑填充，后者永远保持空。
     *
     * <p>空档案不含用户数据，所以不需要加密通道；这也是为什么"清空"在
     * Keystore 不可用时仍然能成功。
     */
    public static boolean clearTarget(Context ctx, String key) {
        return writeFile(file(ctx, key), new SeedModel()).ok();
    }

    /**
     * 彻底删除本目标的档案（含临时文件、迁移备份）。
     *
     * <p>与 {@link #clearTarget} 的区别：那个是"我决定不用线索了"（留空档案），
     * 这个是"把这些信息从设备上抹掉"。后者会连备份一起删 ——
     * 否则备份里那份明文就等于没删。
     *
     * @return 删除后目录里**不再有任何**属于该 key 的文件
     */
    public static boolean purgeTarget(Context ctx, String key) {
        return purgeIn(dir(ctx), key);
    }

    /** 目录级删除（纯 IO）。删除后必须 {@code !hasResidueIn}。 */
    public static boolean purgeIn(File dir, String key) {
        String base = baseName(key);
        boolean clean = true;
        File[] fs = dir.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (!f.isFile()) continue;
                String n = f.getName();
                if (!n.startsWith(base)) continue;
                if (!n.equals(base + ".seeds")
                        && !n.startsWith(base + ".seeds.")) continue;   // .tmp- / .plain.bak
                if (!f.delete()) clean = false;
            }
        }
        return clean && !hasResidueIn(dir, key);
    }

    /**
     * 列出目录下所有画像档案的**汇总**（不返回内容，只返回数量与字节）。
     *
     * <p>界面用它回答「本机到底存了哪些信息、占多少」。只统计，不读内容 ——
     * 一个"列出全部画像"的界面本身就是新的信息泄露面。
     */
    public static Summary summary(Context ctx) {
        return summaryIn(dir(ctx));
    }

    /**
     * 目录级汇总（纯 IO）。
     *
     * <h4>2026-12-04 修正：必须把临时文件算进去</h4>
     * 旧实现只认 {@code .seeds} 与 {@code .seeds.plain.bak}，于是：
     * <ul>
     *   <li>迁移写备份时用 {@link AtomicFileOp}，临时名是
     *       {@code <name>.plain.bak.tmp-<ts>-<rand>}，里面是**旧明文原样**；</li>
     *   <li>进程在「写完 tmp、还没 rename」之间被杀 → 留下含明文的 tmp；</li>
     *   <li>旧 {@code summaryIn} 看不见它 → {@code purgeAllIn} 也不删它 →
     *       删完 {@code summaryIn} 报 0 → 界面弹「画像数据已删除」，
     *       而磁盘上明文还在；</li>
     *   <li>更糟：设置页那行的显示条件是 {@code targets>0 || backups>0}，
     *       只剩 tmp 时入口直接消失，用户连补救按钮都没有。</li>
     * </ul>
     * 现在把 {@code .tmp-*} 也算作残留，并单独计数。
     */
    public static Summary summaryIn(File dir) {
        File[] fs = dir.listFiles();
        int count = 0, legacyPlain = 0, backups = 0, temps = 0;
        long bytes = 0;
        if (fs != null) {
            for (File f : fs) {
                if (!f.isFile()) continue;
                String n = f.getName();
                if (LEGACY_TEMPLATE.equals(n)) continue;

                // ① 临时残留（可能是明文！）：任何 <something>.tmp-<ts>-<rand>
                if (n.contains(".tmp-")) {
                    temps++;
                    bytes += f.length();
                    continue;
                }
                // ② 迁移备份（含明文）
                if (n.endsWith(".seeds" + BAK_SUFFIX)) {
                    backups++;
                    bytes += f.length();
                    continue;
                }
                // ③ 正式档案
                if (!n.endsWith(".seeds")) continue;
                count++;
                bytes += f.length();
                Loaded l = readFile(f);
                if (l.status == Status.LEGACY_PLAIN) legacyPlain++;
            }
        }
        return new Summary(count, legacyPlain, backups, temps, bytes);
    }

    /** 画像存储概况（只含计数，不含任何内容）。 */
    public static final class Summary {
        /** 档案份数（每个目标一份） */
        public final int targets;
        /** 其中仍是旧明文、尚未迁移的份数 */
        public final int legacyPlain;
        /** 迁移备份文件数（**含明文**，应当提醒用户清理） */
        public final int backups;
        /**
         * 临时文件残留数（{@code *.tmp-*}）。
         *
         * <p><b>这些可能是明文</b>：迁移写备份时 tmp 里就是旧明文原样。
         * 进程被杀才会留下，但一旦留下，旧实现既不统计也不删除。
         */
        public final int temps;
        /** 总字节 */
        public final long bytes;

        Summary(int t, int lp, int b, int tm, long by) {
            this.targets = t;
            this.legacyPlain = lp;
            this.backups = b;
            this.temps = tm;
            this.bytes = by;
        }

        /** 是否需要提醒用户（有明文备份、未迁移明文、或临时残留） */
        public boolean needsAttention() {
            return legacyPlain > 0 || backups > 0 || temps > 0;
        }

        /** 是否还有任何文件（含 tmp）—— 删除后必须为 false */
        public boolean hasAnything() {
            return targets > 0 || backups > 0 || temps > 0;
        }
    }

    /**
     * 删除**全部**画像档案（含备份）。
     *
     * <p>与 {@link #purgeTarget} 的区别：那个按目标删，这个清空整个 profile 目录。
     * 界面必须二次确认 —— 这是不可撤销的数据销毁。
     *
     * @return 删除后目录里不再有任何 .seeds / .seeds.plain.bak
     */
    public static boolean purgeAll(Context ctx) {
        return purgeAllIn(dir(ctx));
    }

    /**
     * 目录级全清（纯 IO）。
     *
     * <h4>2026-12-04 修正：必须连临时文件一起删</h4>
     * 旧实现只删 {@code .seeds} 与 {@code .seeds.plain.bak}，
     * 然后**用同一个漏检的 {@code summaryIn} 自证清白** ——
     * 于是「删完了」这个结论是建立在「看不见 tmp」之上的假成功。
     *
     * <p>现在：删正式档案 + 备份 + 任何 {@code *.tmp-*}，
     * 并且用 {@link Summary#hasAnything()} 判定（它把 tmp 也算进去）。
     */
    public static boolean purgeAllIn(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (!f.isFile()) continue;
                String n = f.getName();
                if (LEGACY_TEMPLATE.equals(n)) continue;
                boolean target = n.endsWith(".seeds")
                        || n.endsWith(".seeds" + BAK_SUFFIX)
                        || n.contains(".tmp-");
                if (target) f.delete();
            }
        }
        return !summaryIn(dir).hasAnything();
    }

    /** 本目标是否还有任何残留文件（正式 / 临时 / 备份）。 */
    public static boolean hasResidue(Context ctx, String key) {
        return hasResidueIn(dir(ctx), key);
    }

    /** 目录级残留检查（纯 IO）。 */
    public static boolean hasResidueIn(File dir, String key) {
        String base = baseName(key);
        File[] fs = dir.listFiles();
        if (fs == null) return false;
        for (File f : fs) {
            if (!f.isFile()) continue;
            String n = f.getName();
            if (n.startsWith(base) && (n.equals(base + ".seeds")
                    || n.startsWith(base + ".seeds."))) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- 决策

    /**
     * 这个目标该用哪份线索。只有本目标档案这一种来源。
     *
     * <p>顺带做一次老数据迁移：上一版把线索存在 SharedPreferences 的单一槽里，
     * 现在把它迁到**当前目标**档案（用户填的就是他正在弄的那个网）。
     * 还不知道在弄哪个网就先留着，等有目标了再迁 —— 不凭空造一份模板。
     */
    public static Pick pick(Context ctx, String key) {
        migrateLegacyPrefs(ctx, key);
        removeLegacyTemplate(ctx);
        return fromLoaded(read(ctx, key));
    }

    /** 本目标档案键（与已试集合同一套规则：BSSID 优先） */
    public static String key(String bssid, String ssid) {
        return TriedSet.targetKey(bssid, ssid);
    }

    /** {@link #pick} 的纯逻辑部分（桌面单测用） */
    public static Pick decide(SeedModel own) {
        return new Pick(own == null ? new SeedModel() : own,
                own != null,
                own == null ? Status.MISSING : Status.OK);
    }

    /** 带状态的决策：读不了的档案**不会**被当成"用户清空过"。 */
    public static Pick fromLoaded(Loaded l) {
        if (l == null) return new Pick(new SeedModel(), false, Status.MISSING);
        if (l.status.usable()) {
            SeedModel m = l.seeds == null ? new SeedModel() : l.seeds;
            return new Pick(m, true, l.status);
        }
        // MISSING / DECRYPT_FAILED / CORRUPT / IO_ERROR：没有可用内容
        return new Pick(new SeedModel(), false, l.status);
    }

    public static final class Pick {
        /** 本目标档案（没有档案或读不了就是空模型） */
        public final SeedModel seeds;
        /** 本目标是否保存过（含"保存为空"= 用户说过这个网不用线索） */
        public final boolean hasOwn;
        /** 读取状态；{@link Status#broken()} 为 true 时界面必须提示而不是静默 */
        public final Status status;

        Pick(SeedModel s, boolean hasOwn, Status status) {
            this.seeds = s;
            this.hasOwn = hasOwn;
            this.status = status == null ? Status.MISSING : status;
        }

        /** 档案存在但读不出内容 —— 界面要明确说出来，不能装作没填过 */
        public boolean broken() { return status.broken(); }
    }

    // ---------------------------------------------------------------- 迁移

    /**
     * 把 {@code files/profile/} 下的旧明文档案升级成 v2 加密格式。
     *
     * <h3>纪律</h3>
     * <ol>
     *   <li><b>先备份</b>：原文件复制成 {@code <name>.plain.bak}，已存在就不覆盖
     *       （避免把最早那份盖掉）。</li>
     *   <li><b>加密不可用就什么都不做</b>：返回 0，并在 {@link Report#blocked}
     *       里说明原因。**绝不为了"迁移完成"而写明文或删数据。**</li>
     *   <li><b>回读验证通过才删原件</b>：验证不过就保留原件（宁可留着明文可读，
     *       也不能让用户的数据凭空消失）。</li>
     *   <li><b>幂等</b>：已经是 v2 的文件跳过，跑第二遍没有任何动作。</li>
     * </ol>
     */
    public static Report migrate(Context ctx) {
        return migrateDir(dir(ctx));
    }

    /**
     * 目录级迁移（**纯 IO**，可离线测试）。
     *
     * <p>语义与 {@link #migrate(Context)} 完全一致：先备份、加密重写、
     * 回读验证、幂等；加密不可用时一个文件都不动。
     */
    public static Report migrateDir(File dir) {
        Report r = new Report();
        if (!SecretBox.available()) {
            r.blocked = "加密通道不可用";
            return r;
        }
        if (dir == null || !dir.isDirectory()) return r;
        File[] fs = dir.listFiles();
        if (fs == null) return r;
        java.util.Arrays.sort(fs, (a, b) -> a.getName().compareTo(b.getName()));
        for (File f : fs) {
            if (!f.isFile()) continue;
            String n = f.getName();
            if (!n.endsWith(".seeds")) continue;
            if (LEGACY_TEMPLATE.equals(n)) continue;      // 已废弃，由 removeLegacyTemplate 处理
            try {
                String raw = readAll(f);
                if (isV2(raw)) { r.alreadyV2++; continue; }
                SeedModel m = parseLegacyBody(raw);
                if (m == null) { r.skipped++; continue; }

                // ① 备份（不覆盖已有备份）
                File bak = new File(dir, n + BAK_SUFFIX);
                if (!bak.exists()) {
                    if (copyFile(f, bak)) r.backedUp++; else { r.failed++; continue; }
                }

                // ② 原子重写
                SaveResult sr = writeFile(f, m);
                if (!sr.ok()) { r.failed++; continue; }

                // ③ 回读验证：必须解出来且内容一致
                Loaded back = readFile(f);
                if (back.status != Status.OK
                        || !m.encode().equals(back.seeds == null ? null : back.seeds.encode())) {
                    r.failed++;
                    continue;
                }
                r.migrated++;
            } catch (Throwable t) {
                r.failed++;
            }
        }
        return r;
    }

    /** 迁移结果。 */
    public static final class Report {
        /** 本次迁移成功的档案数 */
        public int migrated;
        /** 已经是 v2、跳过的 */
        public int alreadyV2;
        /** 内容解析不了、跳过的 */
        public int skipped;
        /** 写了备份的 */
        public int backedUp;
        /** 失败的 */
        public int failed;
        /** 非空表示整体被阻塞（例如加密不可用），此时**没有任何文件被改动** */
        public String blocked = "";

        public boolean changed() { return migrated > 0; }

        public String describe() {
            if (!blocked.isEmpty()) return "画像迁移已跳过（" + blocked + "）";
            if (migrated == 0 && failed == 0) return "画像无需迁移";
            return "画像迁移：成功 " + migrated + " · 备份 " + backedUp
                    + " · 已加密 " + alreadyV2 + " · 跳过 " + skipped + " · 失败 " + failed;
        }
    }

    // ---------------------------------------------------------------- 底层格式

    private static boolean isV2(String raw) {
        int nl = raw.indexOf('\n');
        String head = nl < 0 ? raw : raw.substring(0, nl);
        return MAGIC.equals(head.trim());
    }

    private static Loaded decodeV2(String raw) {
        int nl = raw.indexOf('\n');
        if (nl < 0) return Loaded.of(Status.CORRUPT, null);
        String body = raw.substring(nl + 1).trim();
        if (MARK_EMPTY.equals(body)) return Loaded.of(Status.EMPTY_OWNED, new SeedModel());
        if (!body.startsWith(MARK_SEALED)) return Loaded.of(Status.CORRUPT, null);
        String sealed = body.substring(MARK_SEALED.length());
        String plain = SecretBox.open(sealed);
        if (plain == null) return Loaded.of(Status.DECRYPT_FAILED, null);
        return Loaded.of(Status.OK, SeedModel.decode(plain));
    }

    private static Loaded decodeLegacy(String raw) {
        SeedModel m = parseLegacyBody(raw);
        if (m == null) return Loaded.of(Status.CORRUPT, null);
        if (m.isEmpty()) return Loaded.of(Status.EMPTY_OWNED, new SeedModel());
        return Loaded.of(Status.LEGACY_PLAIN, m);
    }

    /** 旧格式就是 {@link SeedModel#encode()} 的明文；空串 = 空档案。 */
    private static SeedModel parseLegacyBody(String raw) {
        String s = raw.replace("\r", "").replace("\n", "").trim();
        if (s.isEmpty()) return new SeedModel();
        // 旧格式只会以这些键开头；出现别的东西说明文件被改坏了
        if (!s.startsWith("phones=") && !s.startsWith("names=") && !s.startsWith("pinyin=")
                && !s.startsWith("birthday=") && !s.startsWith("house=")
                && !s.startsWith("landline=") && !s.startsWith("old=")
                && !s.startsWith("custom=") && !s.startsWith("ssid=")) {
            return null;
        }
        return SeedModel.decode(s);
    }

    /** 文件级原子写（纯 IO）。**加密不可用时不写任何东西**。 */
    public static SaveResult writeFile(File f, SeedModel m) {
        if (f == null || m == null) return SaveResult.FAILED_UNKNOWN;
        String plain = m.encode();
        final String body;
        if (plain.isEmpty()) {
            body = MARK_EMPTY;                      // 不含用户数据，无需加密
        } else {
            String sealed = SecretBox.seal(plain);
            if (sealed == null) return SaveResult.FAILED_ENCRYPT;   // **绝不退回明文**
            body = MARK_SEALED + sealed;
        }
        final String content = MAGIC + "\n" + body + "\n";

        AtomicFileOp.Result r = AtomicFileOp.writeAtomic(f, new AtomicFileOp.Body() {
            @Override public void write(OutputStream out) throws Exception {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
        }, tmp -> verify(tmp, plain));

        switch (r) {
            case OK: return SaveResult.OK;
            case FAILED_WRITE: return SaveResult.FAILED_WRITE;
            case FAILED_SYNC: return SaveResult.FAILED_SYNC;
            case FAILED_VALIDATION: return SaveResult.FAILED_VALIDATION;
            case FAILED_MOVE: return SaveResult.FAILED_MOVE;
            case TARGET_NOT_REGULAR: return SaveResult.TARGET_NOT_REGULAR;
            default: return SaveResult.FAILED_UNKNOWN;
        }
    }

    /**
     * 写回校验：临时文件必须能解回**完全相同的明文**。
     *
     * <p>这是"禁止把加密失败当成保存成功"的落点 —— 只检查"文件非空"是不够的，
     * 密文可能写进去但解不开（Keystore 抖动、写截断）。这里真解一遍。
     */
    public static boolean verify(File tmp, String expectedPlain) {
        if (tmp == null || !tmp.isFile() || tmp.length() == 0) return false;
        try {
            String raw = readAll(tmp);
            if (!isV2(raw)) return false;
            int nl = raw.indexOf('\n');
            if (nl < 0) return false;
            String body = raw.substring(nl + 1).trim();
            if (expectedPlain.isEmpty()) return MARK_EMPTY.equals(body);
            if (!body.startsWith(MARK_SEALED)) return false;
            String got = SecretBox.open(body.substring(MARK_SEALED.length()));
            return got != null && got.equals(expectedPlain);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 旧版 SP 迁移

    /**
     * 一次性迁移：老版本的单槽线索 → 当前目标档案。
     *
     * @param key 当前目标键；为空表示还不知道在弄哪个网，直接跳过（下次再迁）
     */
    public static synchronized void migrateLegacyPrefs(Context ctx, String key) {
        if (io.github.wlmosv_png.wpaforge.Prefs.profileMigrated(ctx)) return;
        if (key == null || key.isEmpty()) return;

        String legacy = io.github.wlmosv_png.wpaforge.Prefs.seedsRaw(ctx);
        if (legacy == null || legacy.isEmpty()) {
            // 没有旧值 → 可以直接烧标志（没什么可迁的）
            io.github.wlmosv_png.wpaforge.Prefs.setProfileMigrated(ctx);
            return;
        }

        SeedModel m = SeedModel.decode(legacy);
        if (m.isEmpty()) {
            // 旧值解析不出内容 → 清掉 SP 并烧标志
            io.github.wlmosv_png.wpaforge.Prefs.clearSeeds(ctx);
            io.github.wlmosv_png.wpaforge.Prefs.setProfileMigrated(ctx);
            return;
        }

        /* 2026-12-04 修正：**标志必须在写成功之后才烧**。
         *
         * 旧实现先 setProfileMigrated 再 writeFile：
         *   · 加密通道不可用 → writeFile 返回 FAILED_ENCRYPT
         *   · 但标志已置位 → 下一次启动直接 return → 永不再重试
         *   · 结果：shared_prefs 里那份 phones=/old= 明文永久留着，
         *     而「画像数据」汇总（只扫 files/profile/）看不见它，
         *     用户既不知道也无法删。
         *
         * 更隐蔽的一支：目标档案**已存在**（包括 DECRYPT_FAILED 的坏档案、
         * 或用户点过「清空本目标」写出的 E 空档案）时，
         * 旧代码连 writeFile 都不进，但标志照样烧了 —— 明文同样永久残留。
         *
         * 现在的规则：
         *   ① 目标档案已存在 → 说明这个目标已经有（或明确没有）档案，
         *      旧单槽值不再适用 → 清掉 SP 并烧标志（这是正确处置，不是失败）；
         *   ② 目标档案不存在 → 必须写成功才清 SP、才烧标志；
         *      写失败就**什么都不动**，下次启动继续重试。 */
        if (file(ctx, key).isFile()) {
            // 已有档案（含坏档案/空档案）→ 旧单槽值不再适用，清掉
            io.github.wlmosv_png.wpaforge.Prefs.clearSeeds(ctx);
            io.github.wlmosv_png.wpaforge.Prefs.setProfileMigrated(ctx);
            return;
        }

        if (writeFile(file(ctx, key), m).ok()) {
            io.github.wlmosv_png.wpaforge.Prefs.clearSeeds(ctx);
            io.github.wlmosv_png.wpaforge.Prefs.setProfileMigrated(ctx);
        }
        // 写失败：不动 SP、不烧标志 —— 下次启动重试
    }

    /** 清掉上一版遗留的默认模板文件（功能已砍，文件不该留在盘上） */
    public static void removeLegacyTemplate(Context ctx) {
        File f = new File(dir(ctx), LEGACY_TEMPLATE);
        if (f.isFile() && f.delete()) {
            warn("已清理上一版遗留的默认模板");
        }
    }

    // ---------------------------------------------------------------- 底层文件

    /** 日志只写事件，**不写内容**（手机号、口令一律不出现在日志里）。 */
    private static void warn(String msg) {
        try {
            android.util.Log.w("WPAForge", msg);
        } catch (Throwable ignored) {
        }
    }

    private static File dir(Context ctx) {
        File d = new File(ctx.getFilesDir(), DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 文件名主体（去掉 `.seeds`）。purge/hasResidue 共用同一个算法。 */
    private static String baseName(String key) {
        String k = key == null || key.isEmpty()
                ? "unknown" : key.replaceAll("[^0-9a-zA-Z_]", "");
        return k;
    }

    /** 由文件名反推 key（迁移时回读验证用） */
    private static String keyOfFile(String fileName) {
        return fileName.endsWith(".seeds")
                ? fileName.substring(0, fileName.length() - ".seeds".length()) : fileName;
    }

    private static File file(Context ctx, String key) {
        return new File(dir(ctx), baseName(key) + ".seeds");
    }

    private static String readAll(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            char[] b = new char[4096];
            int n;
            while ((n = r.read(b)) > 0) sb.append(b, 0, n);
        }
        return sb.toString();
    }

    private static boolean copyFile(File from, File to) {
        try (FileInputStream in = new FileInputStream(from)) {
            return AtomicFileOp.writeAtomic(to, out -> {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }, AtomicFileOp.nonEmpty()).ok();
        } catch (Throwable t) {
            return false;
        }
    }
}
