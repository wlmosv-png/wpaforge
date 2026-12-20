package io.github.wlmosv_png.wpaforge.audit;

import io.github.wlmosv_png.wpaforge.L;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 字典仓库。负责发现、读取、保存、编辑字典文件。
 *
 * 支持两种格式：
 *  1. 普通字典 —— 每行一条密码
 *  2. 规则字典 —— 含"起始:/末尾:"等字段，按规则展开（见 DictRule）
 *
 * 所有字典都是纯文本文件，用户能直接用任何编辑器查看和修改。
 */
public final class DictStore {

    /**
     * 单次加载的候选上限（2026-12-05 提取为常量）。
     *
     * <p>原本是 {@code load()} 里的字面量 {@code 200_000}，而
     * {@link DictCount} 需要用它判断「规则字典展开是否被截断」，
     * 两处各写一遍必然漂移。现在只有一个定义。
     *
     * <p>为什么是 20 万：按 3.6 秒/条算约 200 小时，远超单次任务的实际时长；
     * 再大的字典本来就该导出到 PC 跑，手机上加载更多只会 OOM。
     */
    public static final int EXPAND_LIMIT = 200_000;

    /** 一个字典条目 */
    public static final class Entry {
        public final File file;
        public final String name;
        public final long sizeBytes;
        public final boolean isRule;
        public int lineCount;      // 懒加载
        /**
         * 完整计数（懒加载，2026-12-05 字典体系整改）。
         *
         * <p>这是**唯一**的计数来源。以前 `lineCount` 只数行、`DictStore.count()`
         * 算区间、`load()` 再算一遍展开，三个数字互不相干。
         * 现在统一由 {@link DictCount} 一次算出五个数字，
         * 列表 / 计划 / 统计 / 进度条都从这里取，不再各算一套。
         */
        public DictCount count;
        /** 稳定资产 ID（懒计算） */
        private AssetId assetId;
        /** 文件内容 SHA-256（懒计算） */
        private String sha256;

        Entry(File f, boolean rule) {
            this.file = f;
            this.name = f.getName().replaceAll("\\.(txt|lst|dic)$", "");
            this.sizeBytes = f.length();
            this.isRule = rule;
        }

        /**
         * 取计数，没有就算一次并缓存。
         *
         * <p>缓存条件是「文件大小 + 修改时间」都没变 —— 用户改了文件就会重算。
         */
        public DictCount count() {
            if (count == null) count = DictCount.of(file, isRule);
            return count;
        }

        /**
         * 稳定资产 ID（2026-12-05 阶段 B）。
         *
         * <p>内置表走 {@code builtin:}/{@code rule:}（asset 名稳定）；
         * 用户导入走 {@code user:<sha256-16>}（内容即身份，改名不影响）。
         *
         * <p>为什么用户导入用内容哈希：用户可能把同一份词表复制两份放在
         * 不同目录 —— 用内容哈希，两份会被认成同一资产，这正是「去重」的基础。
         */
        public AssetId assetId() {
            if (assetId == null) {
                BuiltinDicts.Item bi = BuiltinDicts.find(name);
                if (bi == null) {
                    /* 2026-12-05（P0 改名绕过隔离）：名字落空时先按**内容哈希**
                     * 反查内置表，再退 user: 命名空间。
                     *
                     * 旧实现名字一落空就直接造 user:<sha>，于是「03 内置字母数字
                     * 混合.txt」改名成「03 副本.txt」后，身份从 builtin:alnum.txt
                     * 跳到 user:<sha>，隔离状态整条丢失 —— 准入闸门看到一个
                     * 「从没见过的用户字典」，回落 ENABLED 放行。
                     *
                     * 现在内容哈希命中内置表 → 仍用该内置身份 → 隔离/归档/模板
                     * 状态照旧生效。改内容则不命中，按用户资产处理（合理：
                     * 用户确实改动过这份文件）。 */
                    String h0 = sha256Hex();
                    BuiltinDicts.Item byHash =
                            h0.isEmpty() ? null : BuiltinDicts.findByContentHash(h0);
                    if (byHash != null) {
                        assetId = byHash.assetId;
                    } else {
                        assetId = h0.isEmpty() ? null : AssetId.user(h0);
                    }
                } else {
                    assetId = bi.assetId;
                }
            }
            return assetId;
        }

        /** 三维度元数据（内置表按审计结论，用户表为 UNKNOWN）。 */
        public AssetMeta meta() {
            BuiltinDicts.Item bi = BuiltinDicts.find(name);
            if (bi != null) return bi.meta;
            /* 2026-12-05（P0 改名绕过隔离）：与 {@link #assetId()} 同一判据。
             *
             * 只改 assetId 不够 —— 准入判定用的是 {@code check(file, id, fallback, store)}，
             * 其中 fallback 就是本方法的结果。改名后若这里仍返回 ENABLED，
             * 而 AssetStore 里又没有该 id 的记录，闸门照样放行。
             * 两处必须同时按内容哈希兜底，否则只堵一半。 */
            String h = sha256Hex();
            BuiltinDicts.Item byHash =
                    h.isEmpty() ? null : BuiltinDicts.findByContentHash(h);
            if (byHash != null) return byHash.meta;
            return new AssetMeta(AssetMeta.Lifecycle.ENABLED,
                    AssetMeta.Quality.UNKNOWN, AssetMeta.Provenance.UNKNOWN,
                    "", "", "", "");
        }

        /** 文件内容 SHA-256（懒计算并缓存）。 */
        private String sha256Hex() {
            if (sha256 == null) {
                try (java.io.InputStream in = new java.io.FileInputStream(file)) {
                    java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                    byte[] buf = new byte[1 << 16];
                    int r;
                    while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
                    StringBuilder sb = new StringBuilder();
                    for (byte b : md.digest()) {
                        sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                        sb.append(Character.forDigit(b & 0xF, 16));
                    }
                    sha256 = sb.toString();
                } catch (Exception e) {
                    sha256 = "";
                }
            }
            return sha256;
        }

        /** 界面显示「N 条」的唯一入口。 */
        public String countLabel() {
            return count().countLabel();
        }

        public String sizeLabel() {
            if (sizeBytes < 1024) return sizeBytes + " B";
            if (sizeBytes < 1024 * 1024) return (sizeBytes / 1024) + " KB";
            return String.format("%.1f MB", sizeBytes / 1024.0 / 1024.0);
        }
    }

    /**
     * 字典目录。
     *
     * 三级降级，因为 Android 10+ 的分区存储可能让应用写不了公共 Download 目录：
     *   1. /sdcard/Download/WPAForge-dict/   用户找得到（首选）
     *   2. 应用专属外部目录                   一定可写，文件管理器也能看到
     *   3. 应用内部目录                       兜底
     *
     * 结果会缓存，避免每次调用都做 IO。
     */
    private static File cachedDir = null;
    private static int cachedTier = 0;
    /** 用户在设置里手动指定过的目录（可选） */
    private static File userPickedDir = null;
    private static final String PREF = "wpaforge_prefs";
    private static final String K_PICKED_DIR = "picked_dict_dir";

    /** 手动指定目录并持久化。重启后仍然生效。 */
    public static void setDir(Context ctx, File dir) {
        userPickedDir = dir;
        cachedDir = null;
        cachedTier = 0;
        if (ctx != null) {
            try {
                ctx.getApplicationContext()
                        .getSharedPreferences(PREF, Context.MODE_PRIVATE)
                        .edit()
                        .putString(K_PICKED_DIR, dir == null ? "" : dir.getAbsolutePath())
                        .apply();
            } catch (Throwable ignored) {}
        }
    }

    /** 清掉手动指定，恢复自动选择 */
    public static void clearDir(Context ctx) {
        setDir(ctx, null);
    }

    /** 启动时把上次选的目录读回来 */
    public static void restorePickedDir(Context ctx) {
        if (ctx == null || userPickedDir != null) return;
        try {
            String p = ctx.getApplicationContext()
                    .getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString(K_PICKED_DIR, "");
            if (p != null && !p.isEmpty()) {
                File d = new File(p);
                if (d.isDirectory() || d.mkdirs()) userPickedDir = d;
            }
        } catch (Throwable ignored) {}
    }

    /**
     * **私有目录**：只给「含用户画像的派生产物」用。
     *
     * <h3>为什么必须有这一条（2026-12-04，Agent E 发现）</h3>
     * {@link #defaultDir} 优先返回 {@code /sdcard/Download/WPAForge-dict} ——
     * 那是**公共存储**，任何有存储权限的应用、MTP/USB、文件管理器、
     * {@code adb pull} 都能读，且卸载应用不会删除。
     *
     * <p>而「按目标派生」写出的字典就是**画像展开后的候选**：
     * 手机号全号、后 8 位、拼音+生日、门牌组合……全部在里面。
     * 于是出现一个荒唐的局面：档案本体被 Keystore 加密保护，
     * 而它派生出的每一条候选躺在公共目录里，文件名还带着 SSID。
     * 加密层被整体绕开了 —— 这是与 {@code queue.json} 同一类问题的另一半。
     *
     * <p>现在的分流规则：
     * <ul>
     *   <li><b>含画像的派生产物</b> → 本方法（应用私有 {@code files/}，其他应用读不到）</li>
     *   <li><b>内置表 / 用户自备字典</b> → {@link #defaultDir}（可以留在公共目录，
     *       用户要能自己往里放文件）</li>
     * </ul>
     *
     * <p>私有目录不可写时回落到 {@link #defaultDir}，并把 {@link #lastDirIsPrivate()}
     * 置 false —— 调用方据此在日志里说明「本次派生产物落在了公共目录」，
     * 不静默降级。
     */
    public static File privateDir(Context ctx) {
        if (ctx == null) return defaultDir(null);
        File inner = new File(ctx.getFilesDir(), "WPAForge-dict");
        if (ensureWritable(inner)) {
            lastDirPrivate = true;
            return inner;
        }
        lastDirPrivate = false;
        return defaultDir(ctx);
    }

    /** 最近一次 {@link #privateDir} 是否真的落在了私有目录（false = 已降级到公共）。 */
    private static volatile boolean lastDirPrivate = false;

    public static boolean lastDirIsPrivate() { return lastDirPrivate; }

    public static File defaultDir(Context ctx) {
        if (userPickedDir != null) return userPickedDir;
        if (cachedDir != null) return cachedDir;

        // 第 1 级：公共 Download
        File publicDir = new File("/sdcard/Download/WPAForge-dict");
        if (ensureWritable(publicDir)) {
            cachedDir = publicDir;
            cachedTier = 1;
            return cachedDir;
        }

        // 第 2 级：应用专属外部目录
        if (ctx != null) {
            File ext = ctx.getExternalFilesDir("dict");
            if (ext != null && ensureWritable(new File(ext, "WPAForge-dict"))) {
                cachedDir = new File(ext, "WPAForge-dict");
                cachedTier = 2;
                return cachedDir;
            }
            // 第 3 级：内部目录
            File inner = new File(ctx.getFilesDir(), "WPAForge-dict");
            if (ensureWritable(inner)) {
                cachedDir = inner;
                cachedTier = 3;
                return cachedDir;
            }
        }

        // 全部失败也要返回一个（后续操作会报错，但至少不是 null）
        cachedDir = publicDir;
        cachedTier = 0;
        return cachedDir;
    }

    /**
     * 目录是否真的可用。
     *
     * 必须**同时**满足三件事，缺一不可：
     *   1. 是目录
     *   2. 能写（写探针再删）
     *   3. **能列目录**（listFiles 返回非 null）
     *
     * 第 3 条是后加的。之前只看前两条，结果在无 root 机的 scoped storage 下
     * 出现过一个很怪的现象：程序以为目录可用，把内置字典「跳过」了
     * （说明 exists() 返回了 true），但界面列表里一个都扫不出来，
     * 因为 listFiles() 被系统拒绝返回 null。
     * 用户看到的就是「释放 0 个，跳过 8 个」+「目录里还没有字典」。
     */
    private static boolean ensureWritable(File dir) {
        try {
            if (!dir.exists() && !dir.mkdirs()) return false;
            if (!dir.isDirectory()) return false;

            // 能写
            File probe = new File(dir, ".wprobe");
            try (java.io.FileOutputStream f = new java.io.FileOutputStream(probe)) {
                f.write(1);
            } catch (Exception e) {
                return false;
            }
            //noinspection ResultOfMethodCallIgnored
            probe.delete();

            // 能列目录
            File[] probeList = dir.listFiles();
            if (probeList == null) return false;

            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 当前用的是第几级目录（1/2/3），0 表示全部失败 */
    public static int dirTier() {
        if (cachedDir == null) return 0;
        return cachedTier;
    }

    /** 目录说明，给界面显示 */
    public static String dirLabel(Context ctx) {
        File d = defaultDir(ctx);
        switch (dirTier()) {
            case 1: return d.getAbsolutePath();
            case 2: return d.getAbsolutePath() + "（应用专属目录）";
            case 3: return d.getAbsolutePath() + "（内部存储）";
            default: return d.getAbsolutePath() + "（不可写）";
        }
    }

    /** 目录不可写时的可读原因 */
    public static String dirProblem(Context ctx) {
        int tier = dirTier();
        if (tier == 0) {
            return "无法写入任何字典目录。请检查存储权限与剩余空间。";
        }
        return dirLabel(ctx);
    }

    /** 兼容旧签名。没有 Context 时只能尝试公共目录。 */
    public static File defaultDir() {
        return defaultDir(null);
    }

    /** 旧版本用过的目录，启动时会把里面的东西迁过来 */
    private static final String OLD_DIR = "/sdcard/Download/NetScope-dict";

    /**
     * 从旧目录迁移字典。只搬文件，不删旧目录（用户可自行清理）。
     * @return 迁移的文件数
     */
    public static int migrateFromOldDir() {
        File oldDir = new File(OLD_DIR);
        if (!oldDir.isDirectory()) return 0;
        File[] fs = oldDir.listFiles();
        if (fs == null || fs.length == 0) return 0;

        File dst = defaultDir(null);
        if (!ensureWritable(dst)) return 0;

        int moved = 0;
        for (File f : fs) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase();
            if (!(n.endsWith(".txt") || n.endsWith(".lst") || n.endsWith(".dic"))) continue;

            File target = new File(dst, f.getName());
            if (target.exists()) {
                String base = f.getName().replaceAll("\\.(txt|lst|dic)$", "");
                String ext = f.getName().substring(base.length());
                int seq = 1;
                while (target.exists()) {
                    target = new File(dst, base + "-legacy" + (seq == 1 ? "" : seq) + ext);
                    seq++;
                }
            }
            try {
                if (!f.renameTo(target)) copyFile(f, target);
                if (target.exists() && target.length() > 0) moved++;
            } catch (Exception ignored) {}
        }
        return moved;
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (java.io.InputStream in = new java.io.FileInputStream(src);
             java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    /** 扫描目录下的所有字典文件 */
    /**
     * 扫**两个目录**：公共目录 + 私有目录。
     *
     * <h3>为什么必须扫两处（2026-12-04）</h3>
     * 上一轮把「含画像的派生产物」改成写 {@link #privateDir}（应用私有
     * {@code files/WPAForge-dict}），因为它里面有手机号/拼音+生日/门牌组合，
     * 不能躺在公共存储里。但 {@code scan} 只扫 {@link #defaultDir} ——
     * 于是**用户刚派生的字典在字典管理页里看不见**：
     * 破解页显示「定向派生 · 2.4G-3 · 120 条」，进字典管理却只有 14 本内置表。
     *
     * <p>真机实测确认（2026-12-04）：私有目录有 1 个派生文件，
     * 字典管理页显示「共 14 本」，那个派生文件完全不可见。
     *
     * <p>现在两处都扫；同名的以公共目录为准（用户在公共目录手动放的文件优先）。
     */
    /**
     * 目录**存在且能列出内容**（只读判据，不要求可写）。
     *
     * <p>与 {@link #ensureWritable} 的区别：那个还要求能写，用于回答
     * 「新文件写哪里」；这里只问「能不能看见里面的字典」。
     * 两件事必须分开 —— 见 {@link #readableDirs}。
     */
    private static boolean isReadableDir(File dir) {
        try {
            if (dir == null || !dir.isDirectory()) return false;
            return dir.listFiles() != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * **所有可能含有字典的目录**（读用）。
     *
     * <h3>为什么读的集合不能由「写目录」推导（1.9.116 真机事故）</h3>
     * 旧实现 {@code scanBoth = scan(defaultDir) + scan(privateDir)}。
     * 而 {@code defaultDir} 会在公共目录不可写时**降级**到私有目录 ——
     * 于是真机出现这一幕：
     * <pre>
     *   升级前：defaultDir = /sdcard/Download/WPAForge-dict  → 列出 15 本
     *   升级后：该目录属主变成 com.android.providers.media.module，
     *           应用没有 WRITE_EXTERNAL，ensureWritable 失败
     *        → defaultDir 降到私有目录 → 只列出 12 本
     *   用户看到：字典从 15 本变 12 本，像是丢了 3 本
     *          （其实 12 本还在公共目录里，只是不再被扫）
     * </pre>
     *
     * <p>根因是把两件事耦合成一件：
     * <b>能写哪里</b> ≠ <b>能读哪里</b>。写只能落在可写目录（Android 的硬约束），
     * 但读必须覆盖**所有历史上用过的目录**，否则用户放进去的字典会凭空消失。
     *
     * <p>返回顺序即优先级：{@link #defaultDir} 在前（同名文件以它为准），
     * 然后是其它历史目录。
     */
    public static List<File> readableDirs(Context ctx) {
        List<File> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        // ① 当前默认（写目录）：同名文件以它那份为准
        addReadableDir(out, seen, defaultDir(ctx));
        // ② 公共 Download（历史默认，也是用户最常自己往里放文件的目录）
        addReadableDir(out, seen, new File("/sdcard/Download/WPAForge-dict"));
        // ③ 更早版本的目录
        addReadableDir(out, seen, new File(OLD_DIR));
        // ④ 应用专属外部目录
        if (ctx != null) {
            File ext = ctx.getExternalFilesDir("dict");
            if (ext != null) addReadableDir(out, seen, new File(ext, "WPAForge-dict"));
            // ⑤ 内部目录（含画像的派生产物按设计写在这里）
            addReadableDir(out, seen, new File(ctx.getFilesDir(), "WPAForge-dict"));
        }
        return out;
    }

    private static void addReadableDir(List<File> out, java.util.Set<String> seen, File d) {
        if (!isReadableDir(d)) return;
        try {
            String p = d.getCanonicalPath();
            if (!seen.add(p)) return;
        } catch (Exception ignored) {
            return;
        }
        out.add(d);
    }

    /**
     * 扫描**所有已知目录**里的字典（读的唯一入口）。
     *
     * <p>名字冲突时保留排在前面的那份 —— {@link #readableDirs} 已把
     * {@code defaultDir} 排在首位，所以「当前目录里的那份」优先，
     * 与旧行为一致，但不再因为目录降级而漏掉整批字典。
     */
    public static List<Entry> scanBoth(Context ctx) {
        List<Entry> all = new ArrayList<>();
        java.util.Set<String> names = new java.util.HashSet<>();
        for (File d : readableDirs(ctx)) {
            for (Entry e : scan(d)) {
                if (names.add(e.name)) all.add(e);
            }
        }
        all.sort((a, b) -> Long.compare(b.sizeBytes, a.sizeBytes));
        return all;
    }

    public static List<Entry> scan(File dir) {
        List<Entry> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] fs = dir.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase();
            if (!(n.endsWith(".txt") || n.endsWith(".lst") || n.endsWith(".dic"))) continue;
            out.add(new Entry(f, detectRule(f)));
        }
        out.sort((a, b) -> Long.compare(b.sizeBytes, a.sizeBytes));
        return out;
    }

    /** 判断是不是规则字典：文件前 512 字节含"起始:"或"start:" */
    /**
     * 判断是不是规则字典：文件前 20 行含「起始/末尾」或 {@code start:/end:}。
     *
     * <h3>2026-12-05 修复：语言切换导致识别失效</h3>
     * 旧实现用 {@code L.s("起始", "Start")} 做关键字 —— 这是**跟随界面语言**的：
     * <ul>
     *   <li>中文界面：找「起始」→ 中文规则文件匹配 ✓</li>
     *   <li>英文界面：找「Start」→ 中文规则文件**匹配不上** ✗</li>
     * </ul>
     * 真机实测：英文界面下「90 规则-8位数字」被当成普通字典，
     * 于是按行读只有 4 条配置行，副行显示「48 B · brute」没有条数。
     *
     * <p>规则文件的**内容**是数据，不随界面语言变 —— 所以识别也必须用
     * 固定字面量，中英两套都认。与 {@link BuiltinDicts.Item#fileName()}
     * 「磁盘标识不随语言变」是同一条原则。
     */
    public static boolean detectRule(File f) {
        if (f == null || !f.isFile()) return false;
        if (f.length() > 4096) return false;   // 规则文件都很小
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            int n = 0;
            while ((line = r.readLine()) != null && n++ < 20) {
                String t = line.trim();
                if (t.startsWith("#")) continue;          // 注释不算
                // 中文键（固定字面量，不随语言变）
                if (t.startsWith("起始:") || t.startsWith("末尾:")
                        || t.startsWith("前缀:") || t.startsWith("后缀:")) {
                    return true;
                }
                // 英文键（同样固定）
                if (t.startsWith("start:") || t.startsWith("end:")
                        || t.startsWith("prefix:") || t.startsWith("suffix:")) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** 读一个字典的所有行 */
    /**
     * 流式统计有效行数（跳过空行与 # 注释）—— **不把文件读进内存**。
     * 给字典列表显示"多少条"用：105 万条的字典要是用 readLines 数，
     * 一次性建 105 万个 String，手机上直接 OOM。
     */
    /**
     * 记录行数（跳过空行与 # 注释）——**只用于「文件有多大」**。
     *
     * <p>2026-12-05：本方法语义已收窄。它不再被用来当「N 条」显示 ——
     * 界面上的「N 条」一律走 {@link #countDetail} 的 {@code validCount}。
     * 保留它是因为「这个文件有多少行」本身是个合法的问题
     * （统计弹窗的「记录行数」那一行用它）。
     */
    public static int countLines(File f) {
        if (f == null || !f.isFile()) return 0;
        return countDetail(f).recordCount;
    }


    /** 编码检测结论。 */
    public static final class EncodingProbe {
        /** UTF-8（含 ASCII）或带 BOM 的 UTF-8 —— 可以安全读取。 */
        public final boolean utf8;
        /** 是否检测到 UTF-8 BOM。 */
        public final boolean bom;
        /** 人类可读的结论（失败时用于提示用户）。 */
        public final String note;

        EncodingProbe(boolean utf8, boolean bom, String note) {
            this.utf8 = utf8;
            this.bom = bom;
            this.note = note;
        }
    }

    /**
     * 探测字典文件是不是 UTF-8（2026-12-03，P2-3）。
     *
     * <p>为什么必须探测而不是「按 UTF-8 读，读坏了就乱码」：
     * WPA 口令可以是中文（如拼音、门店名），GBK 字典在 UTF-8 解码下
     * 会变成 U+FFFD 替换字符，候选永远试不中，而界面上显示「已加载」——
     * 用户完全不知道是编码问题。
     *
     * <p>策略：**不猜**。只判断「是不是合法 UTF-8」：
     * <ul>
     *   <li>合法 → 可以读；</li>
     *   <li>不合法 → 明确告诉用户「不是 UTF-8，请转码」，不尝试猜 GBK
     *       （猜错比报错更糟：会产出看似正常实则错误的候选）。</li>
     * </ul>
     */
    public static EncodingProbe probeEncoding(File f) {
        if (f == null || !f.isFile()) {
            return new EncodingProbe(false, false, L.s("文件不存在", "file not found"));
        }
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[64 * 1024];
            int n = in.read(buf);
            if (n <= 0) return new EncodingProbe(true, false, L.s("空文件", "empty file"));

            boolean bom = n >= 3 && (buf[0] & 0xFF) == 0xEF
                    && (buf[1] & 0xFF) == 0xBB && (buf[2] & 0xFF) == 0xBF;
            int start = bom ? 3 : 0;

            /* 手工校验 UTF-8 结构：不依赖 CharsetDecoder 的异常，
             * 因为它对「截断在多字节中间」这类情况的行为要看调用方式。
             * 这里只判断「已读到的字节前缀」是否是合法 UTF-8 序列。 */
            int i = start;
            while (i < n) {
                int b = buf[i] & 0xFF;
                int need;
                if (b < 0x80) { i++; continue; }
                /* 2026-12-03 复审修正：严格 UTF-8 排除过长编码。
                 * 0xC0/0xC1 是 2 字节过长编码（应直接判非法）；
                 * 0xF5~0xFF 超出 U+10FFFF。原实现把它们当合法首字节，
                 * 会让部分 GBK 字节序列被误判成 UTF-8。 */
                else if (b == 0xC0 || b == 0xC1) {
                    return new EncodingProbe(false, bom,
                            L.s("不是 UTF-8（过长编码 0xC0/0xC1）",
                                    "not UTF-8 (overlong 0xC0/0xC1)"));
                }
                else if ((b & 0xE0) == 0xC0) need = 1;
                else if ((b & 0xF0) == 0xE0) need = 2;
                else if ((b & 0xF8) == 0xF0) need = 3;
                else if (b >= 0xF5) {
                    return new EncodingProbe(false, bom,
                            L.s("不是 UTF-8（首字节超出 U+10FFFF 范围）",
                                    "not UTF-8 (lead byte beyond U+10FFFF)"));
                }
                else {
                    return new EncodingProbe(false, bom,
                            L.s("不是 UTF-8（遇到非法起始字节）",
                                    "not UTF-8 (invalid lead byte)"));
                }
                // 前缀在缓冲区末尾被截断：当作合法（后续读取会再校验）
                if (i + need >= n) break;
                for (int k = 1; k <= need; k++) {
                    if ((buf[i + k] & 0xC0) != 0x80) {
                        return new EncodingProbe(false, bom,
                                L.s("不是 UTF-8（续字节非法）",
                                        "not UTF-8 (invalid continuation byte)"));
                    }
                }
                i += need + 1;
            }
            return new EncodingProbe(true, bom,
                    bom ? L.s("UTF-8（带 BOM）", "UTF-8 with BOM") : "UTF-8");
        } catch (Exception e) {
            return new EncodingProbe(false, false,
                    L.s("读取失败：" + e, "read failed: " + e));
        }
    }

    /**
     * 读取字典行。
     *
     * <p>2026-12-03：先做编码探测。非 UTF-8 时返回空列表并把原因记进
     * {@link #lastReadError}，由 UI 明确提示「请转成 UTF-8」，
     * 而不是静默产出乱码候选。
     */
    public static List<String> readLines(File f) {
        List<String> out = new ArrayList<>();
        lastReadError = "";
        if (f == null || !f.isFile()) return out;
        EncodingProbe probe = probeEncoding(f);
        if (!probe.utf8) {
            lastReadError = L.s("字典不是 UTF-8 编码：" + probe.note
                            + "。请先转成 UTF-8（例如 iconv -f GBK -t UTF-8）再导入。",
                    "Dictionary is not UTF-8: " + probe.note
                            + ". Convert it to UTF-8 first (e.g. iconv -f GBK -t UTF-8).");
            return out;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.replace("\uFEFF", "").trim();
                if (!t.isEmpty() && !t.startsWith("#")) out.add(t);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 最近一次 readLines 的错误原因（空串 = 无错）。供 UI 提示。 */
    private static volatile String lastReadError = "";

    /** 取最近一次读字典的失败原因；空串表示没有失败。 */
    public static String lastReadError() {
        return lastReadError;
    }

    /**
     * 把字典转成候选列表。
     * 规则字典按规则展开，普通字典逐行读。
     */
    public static List<Candidate> load(Entry e, int max) {
        return load(e == null ? null : e.file, max);
    }

    public static List<Candidate> load(File f, int max) {
        List<Candidate> out = new ArrayList<>();
        if (f == null || !f.isFile()) {
            lastLoadStatus = LoadStatus.MISSING;
            lastLoadNote = f == null ? "null" : f.getName();
            return out;
        }
        int limit = max <= 0 ? EXPAND_LIMIT : max;

        /* 编码闸门（2026-12-05，P0）。
         *
         * 旧实现里编码探测只存在于 readLines()，而 load() 自己另起一条
         * BufferedReader 逐行读 —— 完全绕过了探测。实测（GBK 字典 8 条）：
         *   probeEncoding → utf8=false「不是 UTF-8（续字节非法）」
         *   readLines     → size=0 + 明确报错
         *   load          → size=8 status=OK，其中 4 条是 [�屿国...] 这种乱码
         *
         * 那 4 条会真的被拿去连 AP —— 既不可能命中，又白花 3.6 秒/条，
         * 还会进 TriedSet 污染「已试过」。同一份文件两条读路径结论相反，
         * 是「管理页说这本是坏的，破解页照跑不误」。
         *
         * 现在 load() 与 readLines() 用同一个闸门。
         */
        EncodingProbe probe = probeEncoding(f);
        if (!probe.utf8) {
            lastLoadStatus = LoadStatus.NOT_UTF8;
            lastLoadNote = probe.note;
            /* 不在这里打 Log：状态与 note 本身就是上报通道，
             * 调用方（CrackService / MainActivity）会把它们显示出来。
             * 也避免桌面单测踩到 android.util.Log 的 stub。 */
            return out;
        }

        if (detectRule(f)) {
            List<String> lines = readLines(f);
            StringBuilder sb = new StringBuilder();
            for (String l : lines) sb.append(l).append('\n');
            DictRule rule = DictRule.parse(sb.toString());
            if (rule.isValid()) {
                java.util.List<Candidate> expanded = rule.expand(limit);
                /* 规则展开为空时必须报 EMPTY，不能报 OK（2026-12-05，验收发现）。
                 *
                 * 「94 规则-本地号段模板」是出厂自带的一本模板：前缀为空，
                 * 起始 0000 / 末尾 9999，展开出来全是 4 位串 —— 被长度闸门
                 * 全部拦下后结果为空。若仍报 OK，界面会显示「已加载 0 条」
                 * 而没有任何解释，用户不知道是模板没填还是文件坏了。
                 *
                 * 报 EMPTY 后，loadDictFile 会走「文件能读但没有可用条目」
                 * 分支，并保持当前字典不变。 */
                lastLoadStatus = expanded.isEmpty() ? LoadStatus.EMPTY : LoadStatus.OK;
                lastLoadNote = expanded.isEmpty()
                        ? L.s("规则展开后没有满足 8–63 位的条目（前缀可能没填）",
                                "the rule expands to nothing 8-63 characters long "
                                        + "(the prefix may be empty)")
                        : "";
                return expanded;
            }
        }

        // 普通字典：逐行读，边读边去重
        lastLoadStatus = LoadStatus.OK;
        lastLoadNote = "";
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null && seen.size() < limit) {
                String t = line.replace("\uFEFF", "").trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                /* 闸门（2026-12-05 P0 整改 F-01）：长度 + 字符集收口到
                 * {@link PassphraseGate}。此前这里手写两段判断，而
                 * BuiltinMerge / DictStore.merge 只判长度、writeAtomic 一段都不判 ——
                 * 于是同一条数据「合并时接受、加载时拒绝」（实测 contraseña）。
                 * 现在全链路只认这一个实现。 */
                if (!PassphraseGate.accept(t)) continue;
                seen.add(t);
            }
        } catch (Exception e) {
            /* 2026-12-04：读失败不再静默。
             *
             * 旧实现 catch (Exception ignored) {} —— 文件被删、被截断、
             * 存储抖动时返回**已读到的部分**，调用方（CrackService）
             * 看到空列表就走「候选为空，跳过」，用户以为是"这本都试过了"，
             * 完全看不出是文件读不出来。
             *
             * 现在置状态与原因，由调用方决定怎么报。 */
            lastLoadStatus = LoadStatus.IO_ERROR;
            lastLoadNote = e.getClass().getSimpleName();
            android.util.Log.w("WPAForge", "DictStore.load 读中断: " + lastLoadNote);
        }

        for (String s : seen) out.add(new Candidate(s, Candidate.Origin.USER_DICT));
        if (out.isEmpty() && lastLoadStatus == LoadStatus.OK) {
            // 文件在、能读、但一条都没通过闸门 → 这是"空字典"，不是错误
            lastLoadStatus = LoadStatus.EMPTY;
        }
        return out;
    }

    /** 最近一次 {@link #load} 的状态。**必须能区分"空"与"读不出来"**。 */
    public enum LoadStatus {
        OK,
        /** 文件不存在 / 不是普通文件 */
        MISSING,
        /** 读的过程中出错（返回的是残缺内容） */
        IO_ERROR,
        /** 读成功但没有任何一条通过长度闸门 */
        EMPTY,
        /** 文件不是合法 UTF-8（或含非 ASCII 字符），已整体拒读 */
        NOT_UTF8
    }

    private static volatile LoadStatus lastLoadStatus = LoadStatus.OK;
    private static volatile String lastLoadNote = "";

    public static LoadStatus lastLoadStatus() { return lastLoadStatus; }

    public static String lastLoadNote() { return lastLoadNote; }

    /**
     * 是否全部落在 WPA passphrase 允许的字符范围内（0x20–0x7E）。
     *
     * <p>2026-12-05 P0 整改（F-01）：实现已收口到 {@link PassphraseGate}。
     * 这里保留方法只为兼容既有调用点，**语义与闸门完全一致** ——
     * 任何新增代码都应直接调 {@link PassphraseGate#accept(String)}。
     *
     * @deprecated 用 {@link PassphraseGate#accept(String)}。
     */
    @Deprecated
    static boolean isAsciiPassphrase(String p) {
        return PassphraseGate.accept(p);
    }

    /**
     * 可执行条数（2026-12-05 字典体系整改：口径统一）。
     *
     * <h3>语义变更（重要）</h3>
     * <p>旧实现：规则字典返回**区间理论值**（`rule_8digit` → 100,000,000）。
     * 那个数字被写进计划 {@code dictSize}，导致进度条永远停在 0.2%。
     *
     * <p>现在：一律返回 {@link DictCount#validCount} —— **实际能跑的条数**。
     * 规则字典受 {@link #EXPAND_LIMIT} 约束，所以 `rule_8digit` 返回 200,000，
     * 与 {@link #load} 真实产出条数完全一致。进度条因此能走到 100%。
     *
     * <p>需要「区间理论值」的调用方请用 {@link #countDetail}，
     * 并**必须带标签说明**它是理论值。
     */
    public static long count(File f) {
        if (f == null || !f.isFile()) return 0;
        return countDetail(f).validCount;
    }

    /**
     * 完整计数（五个数字，见 {@link DictCount}）。
     *
     * <p>这是所有计数的**唯一入口**：列表、计划、统计、进度条都从这里取，
     * 不再各自数行 / 估区间 / 展开一遍。
     */
    public static DictCount countDetail(File f) {
        if (f == null || !f.isFile()) return DictCount.empty(false);
        return DictCount.of(f, detectRule(f));
    }


    /**
     * 原子写一个文本文件：先写同目录 tmp，成功后 moveAtomic 替换。
     *
     * <p>2026-12-03 修复（P2-2）：三处字典写入原来都是直接
     * {@code new FileOutputStream(f)} 覆盖目标 —— 写一半被系统回收或断电，
     * 目标文件就只剩半截，用户丢掉整个字典。仓库里 TriedSet / HistStore /
     * AttemptLedger 早已统一走 AtomicFileOp，只有字典这块漏了。
     *
     * @return true = 写入并替换成功；false = 失败（**原文件保持不变**）
     */
    private static boolean writeAtomic(File f, java.util.List<String> lines) {
        File tmp = null;
        try {
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            tmp = new File(f.getAbsolutePath() + ".tmp");
            /* 2026-12-03（独立复审修复）：写完必须 fsync 再 rename。
             *
             * 只用 try-with-resources 关闭流，数据可能仍在页缓存里；
             * 此时若掉电，rename 可能已经生效而 tmp 内容为空 ——
             * 结果就是「原子替换了一个空文件」，用户字典被清空。
             * 必须先 FileOutputStream.flush() + getFD().sync()。 */
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
            try {
                OutputStreamWriter w = new OutputStreamWriter(fos, StandardCharsets.UTF_8);
                for (String l : lines) w.write(l + "\n");
                w.flush();
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                    // 部分文件系统不支持 sync；不影响功能，只降低断电保护强度
                }
            } finally {
                try { fos.close(); } catch (Throwable ignored) { }
            }
            if (!AtomicFileOp.moveAtomic(tmp, f)) return false;
            tmp = null;
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (tmp != null) {
                try { tmp.delete(); } catch (Throwable ignored) { }
            }
        }
    }

    /** 保存（覆盖）一个普通字典（原子写，失败不破坏原文件） */
    public static boolean save(File f, List<String> lines) {
        return writeAtomic(f, lines);
    }

    /** 保存一个规则字典（原子写，失败不破坏原文件） */
    public static boolean saveRule(File f, DictRule rule) {
        java.util.List<String> one = new java.util.ArrayList<>(1);
        one.add(rule.serialize());
        /* 注意：writeAtomic 会在每行末尾补 \n，规则字典原来不带换行。
         * 读取侧按行读，尾部多一个换行不影响解析；这里保持与普通字典同一条路径，
         * 换取「原子性」这一个更重要的属性。 */
        return writeAtomic(f, one);
    }

    /**
     * 合并多个字典去重后写出。用于L.s("合并字典", "Merged")功能。
     */
    public static int merge(List<File> sources, File target, int max) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (File f : sources) {
            if (set.size() >= max) break;
            for (String l : readLines(f)) {
                /* 闸门（2026-12-05 P0 整改 F-01）：与 load 同一实现。
                 * 旧实现只判长度，含非 ASCII 的行会被写进目标文件，
                 * 而 load 时被拒 —— 统计虚高。 */
                if (PassphraseGate.accept(l)) set.add(l);
                if (set.size() >= max) break;
            }
        }
        if (!writeAtomic(target, new java.util.ArrayList<>(set))) return 0;
        return set.size();
    }
}
