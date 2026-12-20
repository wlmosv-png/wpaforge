# WPS 功能：能力界限与验证状态

> 这份文件只讲一件事：**哪些是已验证的，哪些不是，以及为什么。**
> 目的不是免责，是让「这条结论凭什么」可查、可复核。最后更新：2026-12-20（1.9.109 / 204）

## 一句话结论

「PIN 正确 → 拿到口令」这条链路**已在真实 WSC 会话上跑通**；
但**没有在外部实体 AP 上打出过命中**——因为可验证的目标不存在，不是工具不行。

## 已验证（有原始日志）

### 1. 命中链路：真实 WSC 会话跑通

在 `mac80211_hwsim` 虚拟 802.11 链路上（Debian 6.12 + QEMU），
AP = hostapd（WPS，AP 作 registrar），客户端 = **与 app 打包同一份 wpa_supplicant 2.10**。

PIN `12345670`（正确）：

```
M4 → "Registrar proved knowledge of the first half"
   → M6 → "...second half"
   → M8 → 加密凭证 → psk 落盘 → WPA2 四次握手 COMPLETED（PTK=CCMP）
AP 侧：WPS: PIN completed using internal Registrar / Negotiation completed successfully
```

同一环境换 PIN `12345678`（前 4 位相同、后 4 位不同）→
`WPS-FAIL msg=10 config_error=18`，AP 侧 `Full PIN information revealed and negotiation failed`。

即：判据能分开「命中」与「错 PIN」，且口令是真拿到的（不是猜的）。

原始日志：`docs/evidence/wps-real-session-1p9p107.log`
复现方法：`tools/wps-lab/`
回归测试：`WpsRealLogTest`

### 2. 真机执行链：接管 / 协议 / 早停 / 恢复

真机（OnePlus PJX110）对「贵常发艺」（Honor HLB-600）实跑：

```
Root 可用 · 通道正常 · 协议消息 可读
关联成功 → EAP-WSC 双向 → 收到 AP 的 M2D → 回 WSC_ACK → AP 立刻 EAP-Failure
```

界面给结论 **「会话被 AP 中止（PIN 未被校验）」**，并自动早停（5/65），
结束后网络自动恢复（`wifi_on=1`、无残留进程、无恢复标记）。

原始日志：`docs/evidence/wps-real-honor-hlb600-m2d-abort.log`

## 未验证（以及为什么）

### 1. 外部实体 AP 上的命中 —— 未验证

**原因不是工具，是目标不存在：**

- 附近的 AP 绝大多数在 WSC 里就声明不收外部 PIN（`0x2008` / `0x0280` / `0x0000`）；
- 真正声明可收 PIN 的（`0x0100` / `0x0004` / `0x210c` / `0x200c`）都是**他人设备**；
- 用户自有且已保存口令的网络（36 个）里，没有一个是声明可收 PIN 的。

**为什么不"随便挑一个打"：** 那会拿到别人家 Wi-Fi 的真实口令——
这不是"验证工具"，是入侵；WPS 攻击还会在对方 AP 留日志、可能锁死其 WPS，
直接影响正在用网的人。

**补齐条件：** 一台**自有**、且收外部 PIN 的 AP（小米 / TP-Link 系常见），
并在其后台或机身标签拿到 8 位 PIN。用「我的列表」导入后几分钟可出结果。

### 2. 单机自环 —— 物理不可能（已实测排除）

这台机器单射频：把手机自己变成 WPS AP 后，**同 radio 上的 STA 收不到自己的信标**
（同信道 `iw dev wlan0 scan freq <本机AP信道>` 返回 0 个本机 BSS；
5G 开 AP 时 STA 只能扫到 2.4G）。phy 虽声明 `#{managed}<=1, #{AP}<=1`，
也挡不住本机 BSS 被固件过滤。所以"一机自打自"永远不成立，不必再试。

### 3. 其他未覆盖场景

| 场景 | 状态 | 说明 |
| --- | --- | --- |
| 窄屏 / 大字体 / 英文界面 | 未验 | 只在默认字号与中文下走过 |
| AP 锁定（`AP_LOCKED`）后的恢复 | 仅单测 | 真机没遇到过长时限流 |
| 弱 PIN 表实际命中 | 仅单测 | 需要一台 PIN 恰好是表内值的自有 AP |
| 厂商默认 PIN 命中 | 仅单测 | 同上，需要对应 OUI 的自有设备 |

## 明确不做（产品决策，非能力缺陷）

- **拆半攻击已移除**。理由：本机读不到前后两轮可比的协议日志（WPS 协议日志靠接管模式
  才有，而每轮是新会话）；上万次 × 8~30 秒 = 一天以上且必然触发限流；
  对不下发外部 PIN 的 AP 是纯无效负载。详见 `WpsPlan` 类注释。
- **不提供"强制打一个已知不支持的 AP"**。启动闸门直接拒绝并说明理由。
- **不做 WPS 按钮（PBC）配对**：本应用只做 PIN 审计。

## 界面如何体现这些界限

WPS 页「依据」卡有一行 **命中验证**：

> 命中链路已跑通（真实 WSC 会话：M8+凭证+口令）· 尚未在外部实体 AP 上验证

协议卡按事实分档，不合并表述：

| 协议事实 | 界面文案 |
| --- | --- |
| 有 E-Hash，整条被判错 | 整条 PIN 被 AP 判错（msg=… config_error=…） |
| 无 E-Hash，M2D 后中止 | 会话被 AP 中止（PIN 未被校验） |
| 拿到 M8 + 凭证 | 成功：已拿到凭据 |

「PIN 未被校验」和「PIN 判错」是两件不同的事，混为一谈就是编造原因。

## 复核方式

```sh
# 全量门禁（含历史修复回归）
AJ=/workspace/android.jar sh tools/wpf-gate.sh /workspace/wpaforge

# 只看历史修复是否还在
java -Dwpaforge.root=<项目根> -cp <classes> io.github.wlmosv_png.wpaforge.HistoryRegressionTest

# 重跑真实 WSC 会话（验证命中链路）
sh tools/wps-lab/build.sh && qemu-system-aarch64 -M virt -cpu cortex-a72 \
  -smp 2 -m 640 -nic none -kernel Image -initrd initrd.cpio.gz \
  -append "console=ttyAMA0 rdinit=/init" -nographic -no-reboot
```
