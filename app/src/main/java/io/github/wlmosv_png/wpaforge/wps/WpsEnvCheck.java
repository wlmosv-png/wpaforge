package io.github.wlmosv_png.wpaforge.wps;

import io.github.wlmosv_png.wpaforge.L;

import java.util.ArrayList;
import java.util.List;

/**
 * WPS 运行环境检查（2026-12-03）。
 *
 * <h3>为什么必须单独做，而不是照抄破解的门槛</h3>
 * 破解（逐条关联）依赖 {@code su + cmd wifi connect-network}，
 * 那三个子命令是 Android 11 (API 30) 才有的 —— 这是破解的硬门槛。
 *
 * <p>但 WPS 走的是**完全不同的执行机制**：直接连 wpa_supplicant 的
 * 控制 socket（{@code LocalSocket}），发 {@code WPS_PIN} 命令。
 * 它跟 {@code cmd wifi} 无关，因此在 Android 8~10 上**理论上是能跑的**。
 *
 * <p>所以不能一刀切写「Android 11+」，也不能反过来对 8~10 说「一定能用」。
 * 真正的门槛是：
 * <ol>
 *   <li>有 Root（helper 要以 root 跑 app_process）；</li>
 *   <li>supplicant 控制 socket 存在**且能连通**（不只是文件在）；</li>
 *   <li>能读到 wpa_state（通道真的在回话）。</li>
 * </ol>
 *
 * <p>本类只做**判定与说明**，不做任何会改变网络状态的动作。
 * 探测本身由 {@link WpsHelper#resolveSock()} 完成（它只发一条只读 STATUS）。
 */
public final class WpsEnvCheck {

    /** 检查结论。 */
    public static final class Result {
        /** 是否可用（true = 三项都过）。 */
        public final boolean ok;
        /** 一句话结论（给按钮/状态行）。 */
        public final String title;
        /** 详细说明（给对话框：具体哪一项没过、怎么办）。 */
        public final String detail;
        /** 命中的失败项键（供 UI 分类，可为空）。 */
        public final String failedKey;

        Result(boolean ok, String title, String detail, String failedKey) {
            this.ok = ok;
            this.title = title;
            this.detail = detail;
            this.failedKey = failedKey;
        }
    }

    /** 失败项：没有 Root。 */
    public static final String K_NO_ROOT = "no_root";
    /** 失败项：找不到 supplicant 控制口。 */
    public static final String K_NO_SOCKET = "no_socket";
    /** 失败项：socket 在但连不上 / 不回话。 */
    public static final String K_NO_REPLY = "no_reply";

    private WpsEnvCheck() {
    }

    /**
     * 纯逻辑判定：由调用方提供三项探测结果，本方法只做结论与文案。
     *
     * <p>抽成纯函数是为了可离线测试 —— 真机探测结果不可复现，
     * 但「什么组合对应什么结论」必须钉死。
     *
     * @param hasRoot         su 是否可用（id 返回 uid=0）
     * @param socketPath      探测到的 socket 路径；null = 没找到
     * @param socketReplies   socket 是否回了一条非空 STATUS
     * @param diag            socket 探测的诊断串（会拼进 detail）
     * @param androidRelease  Build.VERSION.RELEASE（仅用于说明文案，不参与判定）
     * @param sdkInt          Build.VERSION.SDK_INT（仅用于说明文案，不参与判定）
     */
    public static Result judge(boolean hasRoot, String socketPath, boolean socketReplies,
                               String diag, String androidRelease, int sdkInt) {
        if (!hasRoot) {
            return new Result(false,
                    L.s("WPS 不可用：没有 Root", "WPS unavailable: no root"),
                    L.s("WPS 需要以 root 身份运行 helper 进程，才能连接\n"
                                    + "wpa_supplicant 的控制接口。\n\n"
                                    + "请确认：\n"
                                    + "· 设备已 root（Magisk / KernelSU / APatch）\n"
                                    + "· 在 root 管理器里给本应用授予权限\n"
                                    + "· 授权后重新打开本应用",
                            "WPS needs a root helper process to talk to the\n"
                                    + "wpa_supplicant control socket.\n\n"
                                    + "Check that:\n"
                                    + "· the device is rooted (Magisk / KernelSU / APatch)\n"
                                    + "· this app is granted root in your root manager\n"
                                    + "· you reopen this app after granting"),
                    K_NO_ROOT);
        }
        if (socketPath == null || socketPath.isEmpty()) {
            return new Result(false,
                    L.s("WPS 不可用：找不到 supplicant 控制口",
                            "WPS unavailable: supplicant socket not found"),
                    L.s("在以下目录里没有找到可用的 wpa_supplicant 控制 socket：\n"
                                    + "· /data/vendor/wifi/wpa/sockets\n"
                                    + "· /data/misc/wifi/sockets\n"
                                    + "· /data/vendor/wifi/sockets\n"
                                    + "· /data/misc/wifi/hostapd\n\n"
                                    + "常见原因：\n"
                                    + "· 该 ROM 把 supplicant 换成了私有实现（部分国产 ROM）\n"
                                    + "· Wi-Fi 服务没有运行（先开一次 Wi-Fi 再试）\n"
                                    + "· SELinux 策略挡住了目录读取\n\n"
                                    + "探测详情：" + (diag == null ? "无" : diag),
                            "No usable wpa_supplicant control socket found under:\n"
                                    + "· /data/vendor/wifi/wpa/sockets\n"
                                    + "· /data/misc/wifi/sockets\n"
                                    + "· /data/vendor/wifi/sockets\n"
                                    + "· /data/misc/wifi/hostapd\n\n"
                                    + "Common causes:\n"
                                    + "· the ROM replaced supplicant with a private implementation\n"
                                    + "· the Wi-Fi service is not running (turn Wi-Fi on first)\n"
                                    + "· SELinux blocks reading those directories\n\n"
                                    + "Probe detail: " + (diag == null ? "none" : diag)),
                    K_NO_SOCKET);
        }
        if (!socketReplies) {
            return new Result(false,
                    L.s("WPS 不可用：控制口存在但不回话",
                            "WPS unavailable: socket exists but does not reply"),
                    L.s("找到了 supplicant 控制口：\n" + socketPath + "\n\n"
                                    + "但发 STATUS 之后没有拿到任何回复。常见原因：\n"
                                    + "· supplicant 进程已死（重启 Wi-Fi 或重启设备）\n"
                                    + "· SELinux 允许 connect 但不允许收发\n"
                                    + "· 该 socket 属于别的子系统（例如 hostapd 而不是 wpa_supplicant）\n\n"
                                    + "探测详情：" + (diag == null ? "无" : diag),
                            "Found the supplicant control socket:\n" + socketPath + "\n\n"
                                    + "But STATUS returned nothing. Common causes:\n"
                                    + "· the supplicant process is dead (restart Wi-Fi or the device)\n"
                                    + "· SELinux allows connect but blocks read/write\n"
                                    + "· the socket belongs to another subsystem (hostapd, not wpa_supplicant)\n\n"
                                    + "Probe detail: " + (diag == null ? "none" : diag)),
                    K_NO_REPLY);
        }
        /* 2026-12-03 可信边界整改：文案不再写「WPS 可用」。
         *
         * 「可用」这个词会让用户以为「这个 AP 能打」「PIN 一定能验」。
         * 实际这里只验了三件事：root 可用、supplicant 控制口存在、
         * STATUS 有回复 —— 仅此而已。目标 AP 是否支持 WPS、PIN 能否
         * 被接受，本检查一无所知。 */
        return new Result(true,
                L.s("本机 WPS 控制环境可访问（Android " + androidRelease + " · API " + sdkInt + "）",
                        "Local WPS control channel reachable (Android " + androidRelease
                                + " · API " + sdkInt + ")"),
                L.s("已连上 supplicant 控制口：\n" + socketPath + "\n\n"
                                + "本检查只确认三件事：\n"
                                + "  · root 可用\n"
                                + "  · supplicant 控制口存在\n"
                                + "  · STATUS 有回复\n\n"
                                + "**这不代表**目标 AP 支持 WPS，\n"
                                + "**也不代表** PIN 验证一定成功。\n"
                                + "目标 AP 的能力需要另外探测（扫描阶段的 km=WPS 判据）。\n\n"
                                + "另：WPS 走 supplicant 控制口，与「破解」所需的\n"
                                + "`cmd wifi connect-network` 不是同一套机制 ——\n"
                                + "所以它不要求 Android 11。",
                        "Connected to the supplicant control socket:\n" + socketPath + "\n\n"
                                + "This check confirms only three things:\n"
                                + "  · root is available\n"
                                + "  · the supplicant control socket exists\n"
                                + "  · STATUS returns a reply\n\n"
                                + "It does **NOT** mean the target AP supports WPS,\n"
                                + "nor that PIN verification will succeed.\n"
                                + "Target AP capability must be probed separately "
                                + "(km=WPS during scan).\n\n"
                                + "Note: WPS talks to the supplicant control socket, which is\n"
                                + "a different mechanism from the `cmd wifi connect-network`\n"
                                + "used by the crack path — so it does not require Android 11."),
                "");
    }

    /** 检查项清单（供 UI 逐条展示）。 */
    public static List<String> checklist(boolean hasRoot, String socketPath,
                                         boolean socketReplies) {
        List<String> out = new ArrayList<>();
        out.add((hasRoot ? "✓ " : "✗ ") + L.s("Root 权限", "Root access"));
        out.add((socketPath != null && !socketPath.isEmpty() ? "✓ " : "✗ ")
                + L.s("supplicant 控制口存在", "supplicant control socket present"));
        out.add((socketReplies ? "✓ " : "✗ ")
                + L.s("控制口能回话（STATUS 有回复）",
                        "socket replies (STATUS returns data)"));
        return out;
    }
}
