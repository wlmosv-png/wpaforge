# WPS 命中链路的可复现实验台

## 为什么需要它

本机是**单射频**：把手机自己变成 WPS AP 之后，同一个 radio 上的 STA
**收不到自己的信标**（实测：同信道定向扫描 `iw dev wlan0 scan freq <本机AP信道>`
返回 0 个本机 BSS；5G 开 AP 时 STA 只能扫 2.4G）。所以「一台手机自己打自己」
在物理上不成立。

要在**不用他人设备**的前提下验证「PIN 正确 → 拿到口令」这条链路，
就把 802.11 链路搬到内核里：`mac80211_hwsim` 造两个互通的虚拟射频，
一跑 hostapd 当 WPS AP，一跑 wpa_supplicant 当客户端。协议栈、EAP-WSC 帧、
E-Hash 校验、凭证加密下发、四次握手全是真的，只有「射频介质」是虚拟的。

## 组成

| 文件 | 作用 |
| --- | --- |
| `build.sh` | 下载 Debian 6.12 内核 + 模块 + hostapd + wpasupplicant + busybox，拼一个最小 initramfs |
| `init.sh` | 启动脚本：insmod hwsim → 起 AP → AP 侧登记 PIN → 先试错 PIN、再试对 PIN → 打印证据 |
| `hostapd.conf` | 本机当 WPS AP（`wps_state=2` + `eap_server=1`，AP 作 registrar） |

## 关键点（都踩过）

1. **`eap_server=1` 必须有**。缺了它 hostapd 会把 EAP-WSC 当 RADIUS 透传，
   日志里只会看到 `getDecision -> PASSTHROUGH`、`No authentication server configured`。
2. **角色决定文案**：app 打 AP 时客户端是 enrollee，日志打
   `Registrar proved knowledge of the first half`；hostapd 当 registrar 时打
   `Enrollee proved knowledge of ...`。判据必须用角色无关子串，否则永远是 0。
3. **`ap_pin` 不是这个场景**。`ap_pin` 用于「AP 当 enrollee、外部 registrar 配置它」；
   本场景要 AP 当 registrar，用 `hostapd_cli wps_pin any <PIN>` 登记，
   而且**每次协商后会被消耗**，下一轮要重新登记。
4. **WPA2 的组密钥要加密模块**：initramfs 只放 mac80211/cfg80211 时，hostapd 装
   GTK 会 `key addition failed (-2)`；要一并放 `crypto/` 下的 ccm/aes 等模块。
5. 内核 `CONFIG_MAC80211_HWSIM=m`（Debian 默认满足）。

## 跑法

```sh
sh build.sh                       # 产物：Image + initrd.cpio.gz
qemu-system-aarch64 -M virt -cpu cortex-a72 -smp 2 -m 640 -nic none \
  -kernel Image -initrd initrd.cpio.gz \
  -append "console=ttyAMA0 rdinit=/init" -nographic -no-reboot
```

## 一次真实运行的结果（1.9.107）

- 正确 PIN `12345670`：`M4 → 前半通过 → M6 → 后半通过 → M8 → 加密凭证`
  → 落盘 `psk` → `wpa_state=COMPLETED`（PTK=CCMP）；
  AP 侧 `WPS: PIN completed using internal Registrar` / `Negotiation completed successfully`。
- 错 PIN `12345678`（前 4 位相同）：`M4 → 前半通过 → M6 →`
  **`WPS-FAIL msg=10 config_error=18`** → `EAP-Failure`；
  AP 侧 `Full PIN information revealed and negotiation failed`。

原始日志见 `docs/evidence/wps-real-session-1p9p107.log`；
判据回归见 `WpsRealLogTest`。
