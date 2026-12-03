# WPS PIN 可信边界说明

> 最后更新：2026-12-03 · 对应提交 `e50d36f`
>
> 本文回答一个问题：**WPAForge 到底能不能证明某个 PIN 在目标 AP 上成功了？**
> 答案是不能。下面是为什么，以及产品是如何如实体现这一点的。

---

## 一、结论先行

**在当前 Android 权限模型下，WPAForge 无法独立证明某个 PIN 已在指定 BSSID 上成功。**

App 进程没有 root，读不到 `WifiConfigStore.xml`，也读不到 `wpa_supplicant` 日志。
所有「凭据匹配」「协议终局」证据**只能由 root helper 采集并回传**。
App 侧做的一切只是「检查 helper 自述是否自洽」，**不是独立验证**。

因此产品里**不再存在「已确认」这一档**（`L_CONFIRMED` 不可达）。

---

## 二、每个证据字段的真实来源

| 字段 | 由谁产生 | App 能否独立获得 | 强度 |
|---|---|---|---|
| 目标 SSID | 用户选择（UI 写入 Session） | ✅ **能** | 高（用户意图） |
| 目标 BSSID | 用户选择（UI 写入 Session） | ✅ **能** | 高（用户意图） |
| `state == COMPLETED` | supplicant STATUS | ❌ 需 root | 中（helper 自述） |
| `key_mgmt != WPS` | supplicant STATUS | ❌ 需 root | 中（helper 自述） |
| `netId` 变化 | supplicant STATUS | ❌ 需 root | 中（helper 自述） |
| `connSsid` / `connBssid` | supplicant STATUS | ❌ 需 root | 中（helper 自述） |
| `connIp` | supplicant STATUS | ❌ 需 root | 中（helper 自述） |
| `confirm`（600ms 复核） | supplicant STATUS | ❌ 需 root | 中（helper 自述） |
| `sawTargetWpsSession` | supplicant 日志 | ❌ 需 root | 中（helper 自述） |
| `sawWpsTerminalSuccess` | `wpa_supplicant` logcat | ❌ 需 root | **弱**（日志无 PIN 字段） |
| `credentialMatchesPin` | `WifiConfigStore.xml` 的 PSK | ❌ 需 root | **弱**（只能按 SSID 匹配，无法归属具体 BSSID） |
| `credentialPreexisting` | 任务前读同一份配置 | ❌ 需 root | 中（能区分「之前就有」） |

**关键事实**：App 独立掌握的信息只有「用户选了哪个目标」。其余全部是 helper 自述。

---

## 三、五级可信等级

| 等级 | 含义 | 是否代表真实命中 |
|---|---|---|
| `helper 自报` | helper 说成功，App 无任何佐证 | ❌ |
| `App 复核自洽` | helper 自述成功，且归属/会话/复核/凭据/终局五项彼此自洽 | ❌ **仍不是独立验证** |
| `凭据匹配` | 系统配置里的口令等于本次 PIN（helper 读，SSID-only 匹配） | ❌ 无法归属到目标 BSSID |
| `协议事件已观察` | 日志有 WPS-SUCCESS/M8（helper 读，日志无 PIN 字段） | ❌ 无法绑定到本次候选 |
| `已确认` | 真正独立确认 | **当前架构不可达** |

`level()` 最高只返回 `App 复核自洽`。
`isTrulyConfirmed(level)` 对任何真实输出恒为 `false`。

---

## 四、Helper 信任边界（威胁模型）

### 4.1 能被 App 检测的问题

| 问题 | App 能否发现 | 机制 |
|---|---|---|
| helper 输出格式损坏 | ✅ | 解析失败 → 0 条结果 |
| helper 返回空 / null | ✅ | `run()` 收敛为空串 |
| 证据行被截断 | ✅ | PIN 不一致 → `evidenceUnpaired` |
| 证据行 PIN 与候选不符 | ✅ | 双层 PIN 校验 |
| 行序错位 | ✅ | 只认「紧邻下一行」 |
| helper 自相矛盾（如报 CONFIRMED 但 CRED=0） | ✅ | `judge()` 把 CRED/TERM 列为必要条件 |
| 连到别的网络却报命中 | ✅ | BSSID 不符 → NOT_TARGET |
| 同 SSID 不同 BSSID | ✅ | → UNVERIFIED（不判命中） |
| 目标真值缺失 | ✅ | fail-closed，不判命中 |
| 旧 Session 污染新 Session | ✅ | Session 隔离 + `taskTargetSsid` |

### 4.2 只能由 Helper 自身检测的问题

| 问题 | 说明 |
|---|---|
| helper 内部逻辑错误 | App 只能看到它的输出，看不到它的推理 |
| helper 读到过期数据 | App 无法判断读取时刻 |
| helper 把旧任务数据嫁接给新任务 | 若字段自洽，App 无从分辨 |
| helper 采集时 SELinux 拦截导致空值 | helper 会返回 false，但 App 不知道是「没读到」还是「真的没有」 |

### 4.3 当前架构无法检测的问题

| 问题 | 说明 |
|---|---|
| **helper 全字段伪造** | App 复核用的 7 个字段全部来自 helper。它把每个字段都填成「通过」，复核必然通过。 |
| **凭据属于哪个 BSSID** | `WifiConfigStore.xml` 里只有 SSID，没有 BSSID。同 SSID 多 AP 时无法区分。 |
| **WPS-SUCCESS 属于哪个 PIN** | 日志行里没有 PIN 字段。 |

**必须明确：App 不能防御 helper 完全失陷。** 本产品的判定建立在「root helper 是可信计算边界」这个假设之上。

---

## 五、产品如何如实体现

### 5.1 UI 文案

| 位置 | 旧文案 | 新文案 |
|---|---|---|
| 环境检查成功 | 「WPS 可用」 | 「本机 WPS 控制环境可访问」+ 明确两条否定 |
| 命中日志 | 「★★★ 已命中（协议确认 + 目标归属成立）」 | 「★★ helper 报命中（App 复核自洽，非独立验证）」+ 建议自行验证 |
| 可信等级 | 「已确认」 | 最高「App 复核自洽」 |

环境检查 detail 现在明确写：

> 本检查只确认三件事：root 可用、supplicant 控制口存在、STATUS 有回复。
> **这不代表**目标 AP 支持 WPS，**也不代表** PIN 验证一定成功。

### 5.2 统计

`WpsStats` 新增幂等入口 `addOnce(taskId, attemptKey, status, hitVerdict, elapsed)`：
以 `taskId + 候选 PIN + status` 为键去重。重复回调不重复计数。
落盘失败不再静默，写一行日志。

### 5.3 历史

`WpsLedger` 保存的证据等级字段现在会存五级值之一，**不会**存成「已确认」。

---

## 六、用户应该怎么用

1. **看到「helper 报命中」时，用这条 PIN 亲自连一次目标网络。** 这是唯一可靠的确认方式。
2. **不要因为 App 说命中就认为它一定对。** App 只检查了 helper 的自述是否自洽。
3. **「待验证」是正常结果，不是失败。** 它表示证据不全，无法下结论。
4. **环境检查通过 ≠ 目标 AP 支持 WPS。** 前者只说明本机通道可用。

---

## 七、未来如何突破

要让 `L_CONFIRMED` 真正可达，需要至少一个**独立于 helper** 的证据源：

| 方案 | 可行性 |
|---|---|
| App 自身获得 root，直接读 `WifiConfigStore` + logcat | 需要 App 进程提权，当前架构不支持 |
| 通过 `RootProber` 在 App 进程内跑一次独立读取 | 技术上可行，但需要新增一条不经过 helper 的通道 |
| 用 `WifiManager` API 直接查询已保存网络 | 受 scoped storage 限制，拿不到 PSK |

在实现其中任何一条之前，`L_CONFIRMED` 保持不可达。
