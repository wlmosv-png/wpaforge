package io.github.wlmosv_png.wpaforge.audit;

import java.io.File;

/**
 * 数据资产**稳定身份**（2026-12-05 阶段 B）。
 *
 * <h3>为什么需要它</h3>
 * 当前身份依赖三样东西，没有一样是稳定的：
 * <ul>
 *   <li>{@code BuiltinDicts.Item.asset}（如 {@code "alnum.txt"}）—— 只对内置有效；</li>
 *   <li>{@code DictStore.Entry.name}（去扩展名的文件名）—— 用户一改名就变；</li>
 *   <li>{@code sha256} —— 内容一改就变。</li>
 * </ul>
 * 于是「用户导入了一本、后来改了个名」这件事在系统里**无法追溯**：
 * 系统会认为是两本不同的字典。
 *
 * <h3>设计原则</h3>
 * <ul>
 *   <li><b>不依赖中文、英文、文件名或 UI 文案</b>（任务书硬要求）；</li>
 *   <li>按**来源类型**分段，不同类型各有各的稳定锚点；</li>
 *   <li>同一份内容在不同路径下必须得到同一个 ID（去重基础）。</li>
 * </ul>
 *
 * <h3>ID 格式</h3>
 * <pre>
 *   builtin:&lt;asset&gt;                        内置表（随包，asset 名稳定）
 *   rule:&lt;asset&gt;                           内置规则（同上）
 *   user:&lt;sha256-16&gt;                       用户导入（内容即身份）
 *   derived:&lt;targetKey&gt;:&lt;fingerprint&gt;      按目标派生（目标+线索指纹）
 *   generator:&lt;sha256-16&gt;                  内置生成器产物（内容即身份）
 *   test:&lt;sha256-16&gt;                       测试用合成数据
 *   archived:&lt;sha256-16&gt;                   归档资产（内容即身份，可恢复）
 * </pre>
 *
 * <p><b>为什么 user / archived 用内容哈希</b>：用户可能把同一份词表复制两份
 * 放在不同目录。用内容哈希，两份会被认成同一个资产 —— 这正是
 * {@link #sameAsset(AssetId)} 想表达的「这是同一本」。
 * 文件名只是显示属性，不是身份。
 *
 * <h3>为什么异常消息用英文</h3>
 * <p>{@link IllegalArgumentException} 是**内部契约违规**（调用方传了空值），
 * 不是 UI 文案。走 {@code L.s()} 反而会让「哪个参数错了」这个技术信息
 * 随界面语言变，不利于日志检索。UI 层若需要提示，应在调用前校验并
 * 用 {@code L.s()} 给出本地化文案。
 *
 * <p><b>为什么 derived 不用内容哈希</b>：派生结果是「目标 + 线索」的确定函数，
 * 但用户改过线索后重新派生会得到不同内容 —— 那时应当视为**新资产**。
 * 用 targetKey + fingerprint 能表达「同一目标、同一线索 → 同一资产」，
 * 换线索 → 换 ID，符合直觉。
 */
public final class AssetId {

    /** 资产来源类型。**与生命周期、质量、来源可信度正交**。 */
    public enum Kind {
        /** 随包发布的内置字典表 */
        BUILTIN,
        /** 随包发布的内置规则（区间展开） */
        RULE,
        /** 用户从手机导入或手写的词表 */
        USER_IMPORTED,
        /** 按目标 / 线索现场派生 */
        DERIVED,
        /** 内置生成器（DictGenerator）产物 */
        GENERATOR,
        /** 测试用合成数据（不参与发布） */
        TEST,
        /** 已归档资产（原文件在回收站，可恢复） */
        ARCHIVED
    }

    /** 完整 ID 字符串，如 {@code "builtin:alnum.txt"}。 */
    public final String value;
    /** 来源类型。 */
    public final Kind kind;

    private AssetId(String value, Kind kind) {
        this.value = value;
        this.kind = kind;
    }

    // ---------------------------------------------------------------- 工厂

    /** 内置表 / 内置规则。{@code asset} 是包内文件名，稳定。 */
    public static AssetId builtin(String asset, boolean rule) {
        String a = norm(asset);
        if (a.isEmpty()) throw new IllegalArgumentException("asset must not be empty");
        return new AssetId((rule ? "rule:" : "builtin:") + a,
                rule ? Kind.RULE : Kind.BUILTIN);
    }

    /** 用户导入：内容哈希即身份。 */
    public static AssetId user(String sha256) {
        return new AssetId("user:" + shortHash(sha256), Kind.USER_IMPORTED);
    }

    /** 按目标派生：targetKey + 线索指纹。 */
    public static AssetId derived(String targetKey, String fingerprint) {
        String t = norm(targetKey);
        String f = norm(fingerprint);
        if (t.isEmpty()) throw new IllegalArgumentException("targetKey must not be empty");
        return new AssetId("derived:" + t + ":" + (f.isEmpty() ? "none" : f),
                Kind.DERIVED);
    }

    /** 内置生成器产物：内容哈希。 */
    public static AssetId generator(String sha256) {
        return new AssetId("generator:" + shortHash(sha256), Kind.GENERATOR);
    }

    /** 测试数据：内容哈希。 */
    public static AssetId test(String sha256) {
        return new AssetId("test:" + shortHash(sha256), Kind.TEST);
    }

    /** 归档资产：内容哈希（归档不改内容，恢复后 ID 不变）。 */
    public static AssetId archived(String sha256) {
        return new AssetId("archived:" + shortHash(sha256), Kind.ARCHIVED);
    }

    /**
     * 按文件推断 ID（无法判断来源类型时的**保守兜底**）。
     *
     * <p>优先用内置清单匹配；匹配不上则按内容哈希当作用户导入。
     * 这条路径不应作为主要入口 —— 调用方通常知道自己在处理什么。
     */
    public static AssetId of(File f, String sha256) {
        if (f == null) throw new IllegalArgumentException("file must not be null");
        String name = f.getName();
        // 内置清单里有这个名字 → 内置
        BuiltinDicts.Item bi = BuiltinDicts.find(name);
        if (bi != null) {
            return builtin(bi.asset, bi.asset.startsWith("rule_"));
        }
        /* 2026-12-05（P0 改名绕过隔离）：名字落空时按内容哈希反查内置表。
         *
         * 本方法目前**零调用点**（生产与测试都没有），是历史遗留的兜底入口。
         * 但它是 public 的，将来有人用它取身份就会重新引入「改名即绕过」。
         * 与其留个陷阱，不如现在补上与 DictStore.Entry.assetId() 一致的兜底。
         *
         * 判定顺序与另两处完全相同：名字 → 内容哈希 → user:。 */
        BuiltinDicts.Item byHash =
                (sha256 == null || sha256.length() != 64)
                        ? null : BuiltinDicts.findByContentHash(sha256);
        if (byHash != null) {
            return builtin(byHash.asset, byHash.asset.startsWith("rule_"));
        }
        return user(sha256);
    }

    // ---------------------------------------------------------------- 比较

    /**
     * 是否同一资产。
     *
     * <p><b>只看 value，不看文件名、不看路径</b> —— 这正是稳定的含义。
     * 同一份内容被复制到两个目录，{@code user:&lt;sha16&gt;} 相同，判为同一资产。
     */
    public boolean sameAsset(AssetId other) {
        return other != null && value.equals(other.value);
    }

    /** 解析已知格式的 ID 字符串（用于持久化恢复）。格式不认识时返回 null。 */
    public static AssetId parse(String s) {
        if (s == null) return null;
        String v = s.trim();
        int at = v.indexOf(':');
        if (at <= 0) return null;
        String head = v.substring(0, at);
        String tail = v.substring(at + 1);
        if (tail.isEmpty()) return null;
        switch (head) {
            case "builtin":   return new AssetId(v, Kind.BUILTIN);
            case "rule":      return new AssetId(v, Kind.RULE);
            case "user":      return new AssetId(v, Kind.USER_IMPORTED);
            case "derived":   return new AssetId(v, Kind.DERIVED);
            case "generator": return new AssetId(v, Kind.GENERATOR);
            case "test":      return new AssetId(v, Kind.TEST);
            case "archived":  return new AssetId(v, Kind.ARCHIVED);
            default:          return null;
        }
    }

    // ---------------------------------------------------------------- 工具

    private static String norm(String s) {
        return s == null ? "" : s.trim();
    }

    /** 取哈希前 16 位（碰撞概率对单机资产库可忽略，且更易读）。 */
    private static String shortHash(String sha256) {
        String h = norm(sha256).toLowerCase(java.util.Locale.ROOT);
        if (h.length() < 16) {
            throw new IllegalArgumentException(
                    "needs a full sha256, got " + h.length() + " chars");
        }
        return h.substring(0, 16);
    }

    @Override
    public String toString() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof AssetId && value.equals(((AssetId) o).value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }
}
