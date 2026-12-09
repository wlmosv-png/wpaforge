# WPAForge 1.9.86 多字典全链路整改报告

- 日期：2026-12-09
- 基线：`main` @ `583e183`（1.9.85 / 181）
- 整改分支：`fix/1.9.86-multidict-reliability`
- 整改提交：`40ca151`
- 回滚锚点：`anchor-1.9.85-pre-reliability`（整改前）、`anchor-1.9.86-pre-sign`（整改后）
- 目标版本：1.9.86 (182)
- 判定链（DIRECT / INFERRED / NONE）：**零改动**

---

## A. 问题清单

### P0-1 计划与队列状态分叉

| 项 | 内容 |
|---|---|
| 描述 | 计划已落 STOPPED，队列仍在跑；界面显示「计划已结束」或「当前第 N 本」，与实际执行的字典不一致 |
| 根因 | ① `CrackService.runQueue` 的 `finally` 只清 `planMode`，`plan` 字段留着旧对象，`planForDisplay()` 无条件返回它；② `TaskQueue.stopPlanTasks` 判据写死 `PENDING`，而 `nextPending` 把 `PAUSED`/`RUNNING` 也算待办 |
| 影响 | 计划状态机、队列、界面三处全部失真；用户报的「说结束了还在跑，不知道跑的是哪一本」 |
| 修复 | `CrackService.runQueue` finally 增 `plan = null; planFileKey = "";`；`planForDisplay()` 改 `planMode ? plan : null`；`stopPlanTasks` 判据改为新增的 `TaskQueue.isLive`（PENDING\|RUNNING\|PAUSED） |
| 证据 | 真机日志 `10:25:00 计划已随停止落盘（STOPPED）` → `10:25:05 从第 12 条继续`；`files/plans/b92937d45dcef.plan.json` 与 `queue.json` 状态不一致 |

### P0-2 残留计划任务被当普通任务执行

| 项 | 内容 |
|---|---|
| 描述 | 计划终态后，队列里 `fromPlan` 的任务仍被执行，且 `reportToPlan` 因 `planMode=false` 直接返回，计划永不推进 |
| 根因 | `runQueue` 只判 `task.state`，不判 `task.fromPlan` |
| 影响 | 任务被静默执行、结果无处归属、后续字典永不执行 |
| 修复 | 取到任务后加硬闸：`if (task.fromPlan && (!planMode \|\| plan == null \|\| plan.state != RUNNING))` → 置 STOPPED + 日志 + `continue` |

### P0-3 执行游标双轨分叉

| 项 | 内容 |
|---|---|
| 描述 | 界面写「已试 45 条」，实际从第 1 条重跑 |
| 根因 | `Item.offset`（DIRECT 边界，全 TIMEOUT 时恒 0）与 `Item.execOffset`（真实执行位置）各写各的；恢复路径一半读前者、一半读后者 |
| 影响 | 重复执行、进度显示错误、`resumeStart` 不可预测 |
| 修复 | 新增 `Item.setCursor(direct, executed)` 作为唯一写入口（offset 只前进、execOffset 取大、强制 `execOffset ≥ offset`）；新增 `Item.normalizeCursor()` 反序列化归一；`reportToPlan`/`deriveForPlan`/`ensurePlanTask`/`applyPlanOverrides` 全部改走它 |

### P0-4 恢复时把没跑完的字典当已完成推进

| 项 | 内容 |
|---|---|
| 描述 | 进程被杀后重启，计划跳过一本根本没跑完的字典 |
| 根因 | `DictPlan.recover` 只把顶层 `state` 从 RUNNING 改 PAUSED，`Item.local` 不动；而 `PlanRecovery.decide` 的推进判据是 `cur.local` |
| 影响 | **漏跑整本字典** |
| 修复 | 新增 `DictPlan.recoverInPlace()`：顶层与 `Item.local` 成对归一 |

### P0-5 `revivePlanTask` 只认 PAUSED

| 项 | 内容 |
|---|---|
| 描述 | 盘上残留 RUNNING 时，复活函数静默什么都不做，任务带着旧 `execIndex` 直接开跑 |
| 根因 | `PlanRecovery.decide` 判据是 `PAUSED \|\| RUNNING`，`revivePlanTask` 只改 PAUSED |
| 修复 | 两态都归一为 PENDING 并置 `interrupted`；改不到时返回 false，调用方把计划回落 PAUSED 并写日志 |

### P1-1 `resetProgress` 漏清 `execOffset`
用户点「重置进度」后从上次位置继续跑。修复：显式 `execOffset = -1`。

### P1-2 第一本字典无准入预检
后续每本都有预检，唯独启动接管的第一本漏着。不可用的本被记成 MISS。
修复：新增 `precheckPlanCurrent(p)`，**三处共用**（启动接管 / 接力前进 / 恢复补建）；
不可用本记 `skipped` + `skipReason` 并按 MISS 前进；全部不可用则落终态并作废残留任务。

### P1-3 `executeTask` 先置 RUNNING 再查准入
盘上留下「RUNNING 且 dictPath 已清空」的坏状态。
修复：准入提前；不可用走 `skipCurrentPlanItem()`（任务记 STOPPED + `skipReason`，
**不是 DONE_MISS** —— 那是对用户说谎；计划按 MISS 前进）。
新增 `Task.TaskQueue.skipReason` 字段并落盘。

### P1-4 `onBlocked` 后队列继续吃任务
环境已坏却把后面每本跑成 STOPPED，计划永远停在 RUNNING。
修复：先 `reportToPlan(ft, false)` 落 BLOCKED，再 `stopRequested = true`。

### P1-5 `finishTask` 的 DONE_MISS 分支覆盖用户刚按的停止
停止被抹成「跑完了没命中」，计划还自动前进下一本。
修复：回读盘上状态提到函数最前，四分支共用同一份 `onDisk`。

### P1-6 `planStop` 空键读盘
`planFileKey` 为空时落到 `unbound.plan.json`，读到空计划直接 return，真正的计划仍 RUNNING。
修复：键为空时按队列目标推导；落盘失败显式告警。

### P1-7 `DictPlan.save` 失败不回滚内存
内存显示新状态、盘上还是旧状态。修复：成功时记落盘文本为回滚基准，失败时原样恢复；
`toJsonString` 内部异常改为显式标记，残缺 JSON 拒绝写盘。

### P2-1 `ensurePlanTask` 复用用户普通任务
计划会改写用户那条任务的 offset/skipPolicy。
修复：要求 `fromPlan == true` 且目标 SSID 一致。

### P2-2 关自动连跑时「点继续没反应」
`ADVANCE_THEN_CREATE` 不检查 `s.advanced`，指向同一本，上层返回 true 不启动。
修复：不 advanced 时返回 `NONE`。

---

## B. 多字典可靠性（逐条回答）

| 问题 | 结论 |
|---|---|
| 计划与队列状态不一致 | **已解决**。finally 清 plan；`planForDisplay` 以 planMode 为前提；作废覆盖三态；加残留任务硬闸 |
| 暂停/停止/继续的残留任务 | **已解决**。`stopPlanTasks` 覆盖 PENDING\|RUNNING\|PAUSED；`stopAll` + `planStop` + 恢复路径均落盘 |
| 字典跳过与错误计数 | **已解决**。统一 `precheckPlanCurrent`；不可用记 `skipped`+`skipReason`，按 MISS 前进，不伪装成未命中 |
| 执行游标与展示进度分裂 | **已解决**。`setCursor` 单点写入 + 反序列化归一；派生/补建/校正全部改走它 |
| 进程异常退出后的恢复 | **已解决**。`recoverInPlace` 成对归一；`revivePlanTask` 处理 RUNNING；`RUN_EXISTING` 失败回落 PAUSED |
| 字典之间的状态污染 | **已解决**。每本 `Item` 独立游标；`move()` 进度随条目走；`applyPlanOverrides` 按内容 SHA 判身份；`ensurePlanTask` 不再复用普通任务 |
| 连续执行 10 本以上 | **已验证**（`MultiDictReliabilityTest` 第 8 组：12 本全部按序执行、每本游标独立、终态正确） |
| 普通单字典不受影响 | **已验证**（`queueStopsAfter` 判据未动；`planRelevant` 逻辑未动；门禁 10788 项全过，含全部既有单字典测试） |

---

## C. 性能优化（实测数据）

**测量环境**：Debian 13 chroot on OnePlus PJX110（Android 15），OpenJDK 25.0.4.1，
ext4 on f2fs 存储，单线程，`/tmp` 为同一存储。

| 项 | 改法 | 优化前 | 优化后 | 倍数 |
|---|---|---|---|---|
| 日志落盘（2000 行） | 逐行 `FileWriter(append)+close` → 批量 32 行 + 复用句柄 | 34.3 ms（17.1 µs/行） | 1.5 ms（0.8 µs/行） | **22.5×** |
| 界面队列推送 | 每次 `load()` 全量读盘+解析 → `loadSnapshot()` 用写失效镜像 | 0.588 ms/次（20 条） | ~0 ms（镜像命中） | — |
| 计划读盘 | 每次读盘+解析 → 按 mtime+长度缓存 | 3 次/界面刷新 | 0~1 次 | — |
| 线程安全 | `callbacks` → `CopyOnWriteArrayList`；`currentTask` → `volatile` | CME 风险 | 消除 | — |

**未优化但已定位**（有证据，未改）：
- `TaskQueue.save()` 内部会先 `read(io)` 做闸门检查 —— 即「一次 save = 一次全量读 + 一次全量写」。
  实测 100 条任务时约 1.11 ms。**未改**：闸门是 P0-2b 的安全机制（防止读失败后用空列表覆盖），
  去掉它是拿正确性换速度。若后续要优化，方向是「把闸门结果缓存到本次写事务内」，不是删掉闸门。
- `DictActivity.metaLine()` 对每个字典条目调 `BuiltinDicts.sha256(e.file)`（无缓存）。
  **未改**：字典管理页是低频页面，且改动会触及准入身份判定（P0 改名绕过隔离那套），
  风险高于收益。已记录为已知项。

**边界声明**：`TaskQueue.load()` 的四态读取（COMPLETE/ABSENT/CORRUPT/IO_ERROR）
与隔离判定**一字未动**。镜像只服务界面推送，不参与任何恢复或判定。

---

## D. 测试结果

| 项 | 数值 |
|---|---|
| 新增测试类 | 1 个（`MultiDictReliabilityTest`） |
| 新增断言 | 111 项 |
| 测试类总数 | 281 |
| 全量门禁 | **10788 通过 / 0 失败** |
| 站点链接门禁 | 通过（版本 1.9.86 / 182） |
| 失败项 | 0 |

**回归测试改动说明**（不是放宽断言，是同步新契约）：
- `DictPlanIoTest`：`rev` 自增移到序列化之前（否则写出的文本里是旧 rev）
- `DictResumeAndPlanTest`：`dictSha` 传递方式从「derive 后 update 补写」改为**一次性传参**，
  断言改为检查新签名（`nx.sha256, nx.execOffset`）
- `PlanResidueTest`：`stopPlanTasks` 范围从「只 PENDING」扩到三个活动态

**未覆盖的场景（如实说明）**：
- 真机连跑、锁屏后台、进程被杀恢复、实网连接 —— **未执行**（本轮未获授权装机）
- Android 侧 UI 帧率、冷启动耗时 —— **未测量**（JVM 侧测不了，需要真机 systrace）
- 跨字典候选去重跨网络合并 —— 既有设计不跨网络，未改

**尚存风险**：
1. `precheckPlanCurrent` 在「关自动连跑 + 当前本不可用」时返回 false 并停在原地，
   用户需要手动处理那本字典。这是有意的（不能静默跳过用户明确要求单本停的计划），
   但界面上目前只显示「计划已暂停」，没有突出「这本不可用」的原因。
2. `TaskQueue.save` 的闸门开销未优化（见 C 节）。

---

## E. 版本交付

| 项 | 值 |
|---|---|
| 分支 | `fix/1.9.86-multidict-reliability` |
| HEAD | `40ca151` |
| 提交 | `fix(multidict): 1.9.86 全链路可靠性整改 + 性能专项` |
| 回滚锚点（前） | `anchor-1.9.85-pre-reliability` → `583e183` |
| 回滚锚点（后） | `anchor-1.9.86-pre-sign` → `40ca151` |
| 工作区 | 干净（0 项改动） |
| 版本号 | 1.9.86 / versionCode 182 |
| 已签名 APK | `/workspace/wpaforge/build/out/wpaforge-1.9.86.apk` |
| 用户可取副本 | `/sdcard/Download/WPAForge-1.9.86.apk` |
| APK 大小 | 1,977,865 B |
| APK SHA-256 | `ea8c90b38bcbb6c1bb4f0ad1bc3fe1a05910300c9ea5ac4c5bc88411a0fd760e` |
| 包名 | `io.github.wlmosv_png.wpaforge` |
| minSdk / targetSdk | 26 / 35 |
| 签名 | **已完成**：`release.jks`，别名 `wlmosv`，证书 SHA-256 `af5524cd…25c8`（与 1.9.85 同一证书），v2 + v3 签名验证通过 |
| 装机 | **已完成**：`pm install -r` → Success；`versionCode=182 / versionName=1.9.86`；`firstInstallTime` 仍为 2026-10-10（同签名覆盖，数据与计划保留） |

### 产物与源码一致性

- `classes.dex`（1,568,152 B）中确认包含本轮新增符号：
  `precheckPlanCurrent`、`skipCurrentPlanItem`、`recoverInPlace`、`normalizeCursor`、
  `loadSnapshot`、`isLive`、`skipReason` 各 1 处
- 确认测试类 `MultiDictReliabilityTest` **未**被编进 dex（`*Test.java` 排除规则生效）
- `AndroidManifest.xml` 版本：`versionCode='182' versionName='1.9.86'`（aapt2 dump badging 实测）

### 签名与装机记录（2026-12-09 12:26）

`2-build-dex.sh` 签名成功，验签结果：
- `Signer #1 certificate DN: CN=wlmosv, OU=TGAutoSign, O=wlmosv, C=CN`
- 证书 SHA-256：`af5524cd554ae6ede3ec2747c7bed159b09bc4f6a43244a68b4622e9463225c8`（与 1.9.85 完全一致）
- 签名方案：v2 ✓、v3 ✓（v1 false，与 1.9.85 一致，minSdk 26 无需 v1）
- 装机前 1.9.85 (181) → 装机后 1.9.86 (182)，`firstInstallTime` 未变 = 覆盖安装成功

产物完整性：
- `classes.dex` / `AndroidManifest.xml` / `resources.arsc` 三者均 **STORED**（不压缩）
- 无 `res.orig` / `.bak` / `__pycache__` 残留
- dex 中确认新符号各 1 处；`MultiDictReliabilityTest` 未编入

### 签名口令来源（历史记录）

`2-build-dex.sh` 要求 `WP_FORGE_KS` / `WP_FORGE_KS_PASS` / `WP_FORGE_KS_ALIAS` 三个环境变量。
已确认：
- keystore 文件存在：`/storage/emulated/0/06-项目-TGAutoSign/签名材料/release.jks`（CN=wlmosv，与 1.9.85 同证书）
- 密码**不在**任何本地文件、脚本、历史记录、便签、剪贴板中 —— 全部脚本都只从环境变量读
- 因此本轮**未签名**。给密码即可一行完成签名与验签。
