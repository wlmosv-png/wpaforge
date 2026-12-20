# WPAForge 1.9.87 字典执行体系结构性整改报告

- 日期：2026-12-09
- 基线：`fix/1.9.86-multidict-reliability` @ `2e87ce4`（1.9.86 / 182）
- 整改提交：`2c2aff9`
- 回滚锚点：`anchor-1.9.86-verified` → `2e87ce4`
- 目标版本：1.9.87 (183)
- 判定链（DIRECT / INFERRED / NONE）：**零改动**

---

## A. 原始问题与根因

### A-1 【P0】十几本字典点开始无法启动

**根因**（`MainActivity.java` 原第 14538 行）：

```java
if (currentDictPath != null && !currentDictPath.isEmpty()) {
    DictAdmission.Decision __cd = DictAdmission.checkByName(currentDictName, __cf, __cs);
    if (!__cd.allowed) { ...; return; }   // ← 整条计划在这里被挡住
}
```

这个闸门**没有区分模式**。多字典模式下 `currentDictPath` 是上一轮单字典模式
留下的残留字段，可能指向某本已被隔离的旧字典。一旦命中，用户排好的十几本计划
被一句「当前字典不可用：该字典已隔离」拒绝 —— 而那本根本不在计划里。

**证据**：`currentDictPath` 只在单字典路径（`applyDict` / `loadDictFile`）被赋值，
多字典路径（`showPlanPicker` / `enqueuePlan`）从不写它。

**修复**：闸门加 `!usePlanMode` 前置；多字典改由 `validatePlanBeforeStart(p)` 逐本预检。

### A-2 【P0】字典被静默自动加入计划

**根因**（`DictActivity.planAddSelected` 原第 565-567 行）：

```java
} else {
    src.addAll(DictStore.scanBoth(this));   // ← 没勾选就把全部字典塞进计划
}
```

用户只点了「加入选中」，得到十几本自己从没选过的字典（含已隔离的）。
这正是任务书里「不知道某些字典为什么会被自动加入」的直接来源。

**修复**：删掉兜底，没勾选 → 明确提示，什么都不加。

### A-3 【P0】加入计划时不做准入

**根因**（`DictActivity.addEntriesToPlan`）：只做「内容 SHA 去重」，完全不看生命周期。
已隔离 / 已归档 / 文件已删的字典可以进计划，直到点开始才被拒。

**修复**：加计划前过 `DictAdmission.check`，分 `added` / `dup` / `blocked` 三类回报，
blocked 逐条弹窗说明原因。

### A-4 【P0】重复派生（1.9.86 引入的回归）

**根因**：`skipCurrentPlanItem` 自己做了 `apply(MISS)` + `precheckPlanCurrent` +
`deriveForPlan`；而 `executeTask` 返回后 `finishTaskEarly → reportToPlan` 又做一遍。

**证据**（真机 2026-12-09 12:30/12:31）：

```
queue.json 实测：
  06 通用密码数据集 | STOPPED | execIndex=4
  06 通用密码数据集 | PAUSED  | execIndex=4     ← 同一本两条
日志：
  12:30:16 跳过「03 内置字母数字混合」（第 1/5 本）
  12:31:00 跳过「03 内置字母数字混合」（第 1/5 本）  ← 打印两遍
```

**修复**：`skipCurrentPlanItem` 只记事实，推进交给唯一责任方 `reportToPlan`。

### A-5 【P0】`stopAll` 漏作废 PAUSED

**根因**（`CrackService.stopAll` 原第 726-741 行）：当前任务只在 `RUNNING` 时改
STOPPED；排队循环只处理 `PENDING`。用户「先暂停、再停止」时，那条 PAUSED
任务被原样留在队列里。

**证据**：A-4 的 queue.json 里那条 PAUSED 就是它。

**修复**：判据统一到 `TaskQueue.isLive`。

---

## B. 原有架构问题

| 问题 | 表现 | 本轮处理 |
|---|---|---|
| 计划推进有多个责任方 | `reportToPlan` / `skipCurrentPlanItem` / `createPlanTask` 各自 `apply`+`derive` | 收敛为 `reportToPlan` 唯一推进；`deriveForPlan` 自带幂等 |
| 任务状态判据散落 | `nextPending` / `hasWork` / `stopPlanTasks` / `stopAll` 各写一遍 | 统一到 `TaskQueue.isLive` |
| 生命周期枚举语义混用 | `QUARANTINED` 同时表示「内置审计结论」与「用户手动停用」 | **未拆**（改动面过大），但明确「任何非 ENABLED 一律阻断且必须显示原因」 |
| 单字典与多字典共用字段 | `currentDictPath` 被多字典路径误读 | 闸门按模式分流 |
| 进度只有一个浮点数 | 跳过/失败都算完成 | 新增结构化 `Progress` |
| `deriveForPlan` 与 `enqueue` 的 ctx 契约不一致 | 前者要求非空，后者允许空 | 统一为允许空 |

---

## C. 隔离机制最终规则

### 触发来源（穷举，只有两个）

| 来源 | 代码位置 | 性质 |
|---|---|---|
| 内置表硬编码 | `BuiltinDicts.java:330/345/362`（ARCHIVED）、`:387`（QUARANTINED）、`:424`（TEMPLATE） | 随包审计结论 |
| 用户显式操作 | `DictActivity.applyLifecycle` → `AssetLifecycle.setLifecycle` → `AssetStore.setLifecycle` | 用户选择 |

**没有任何第三条路径。** 验证方式：
- `grep AssetLifecycle.setLifecycle` → 只有 `DictActivity` 一处调用
- `CrackService` / `MainActivity` 全文无此调用
- 真机 `files/dict-assets.v1` 不存在 → 用户从未手动隔离过

### 谁有权修改

只有 `DictActivity`（字典管理页的「停用 / 归档 / 重新启用」菜单）。

### 持久化位置

- 内置审计结论：编译期常量，在 APK 里
- 用户选择：`files/dict-assets.v1`，格式 `L <assetId> <lifecycle> ...`，原子写

### 如何参与多字典校验

三道闸门，全部走同一个 `DictAdmission`：
1. **加入计划时**（`addEntriesToPlan`）—— 新增
2. **点开始时**（`validatePlanBeforeStart`）—— 新增
3. **真正执行前**（`executeTask`）—— 已有

### 已知缺陷（记录，本轮不修）

`QUARANTINED` 同时承载「内置审计结论」与「用户手动停用」两种业务含义。
拆开需要改数据结构 + 迁移旧配置，单独排期。

---

## D. 多字典配置最终规则

### 现状（必须如实说明）

任务书要求的「字典管理页设置默认多字典范围 / 破解页临时调整 / 两者分离」
**当前不存在**。现有实现是：

| 概念 | 现状 |
|---|---|
| 默认配置 | **不存在**。计划成员就是唯一清单 |
| 本次配置 | 等于计划成员 |
| 执行队列 | 由计划派生 |

也就是说：**计划既是默认配置也是本次配置**。用户改计划 = 改默认 = 改本次。

### 本轮做到的

- 计划成员**只能由用户显式勾选产生**（删掉了自动全选）
- 加入时过滤不可用字典并说明原因
- 启动前逐本预检，不可用的本明确告知

### 下一轮要做的（未实现）

真正拆成三层：
1. `default_plan`：字典管理页里长期保存的选择
2. `session_plan`：破解页本次临时调整
3. `queue`：经准入后的执行清单

---

## E. 执行生命周期最终规则

```
用户点开始
  ↓
① 目标校验（targetNet 非空）
② 模式分流
   · 单字典：currentDict 非空 + currentDictPath 准入
   · 多字典：计划非空 + 非终态 + validatePlanBeforeStart 逐本预检
③ 入队（单字典 enqueue / 多字典 enqueuePlan）
④ CrackService.start → runQueue
  ↓
runQueue 循环
  ├─ dedupePlanTasks（自愈重复项）
  ├─ loadPlanForRun（读计划、recoverInPlace、precheckPlanCurrent）
  └─ while (!stopRequested)
       ├─ 计划不在 RUNNING → break
       ├─ nextPending
       ├─ fromPlan 但无活计划 → 作废 + continue
       ├─ PAUSED → 计划模式接管 or break
       ├─ executeTask
       │    ├─ applyPlanOverrides
       │    ├─ 准入 → 不可用：skipCurrentPlanItem → finishTaskEarly(DONE_MISS)
       │    ├─ 置 RUNNING
       │    └─ runViaEngine → finishTask
       │         ├─ 回读盘上状态（尊重用户已按的停止）
       │         ├─ reportToPlan ← **唯一推进责任方**
       │         │    ├─ apply(outcome)
       │         │    ├─ 终态 → stopPlanTasks
       │         │    └─ advanced → precheckPlanCurrent → deriveForPlan
       │         └─ restoreAfterRun
       └─ queueStopsAfter(DONE_HIT) → break
  ↓
finally：清 currentTask / planMode / plan / planFileKey
```

### 状态转换表（任务）

| 当前 | 事件 | 新状态 |
|---|---|---|
| PENDING | executeTask 开始 | RUNNING |
| RUNNING | 用户暂停 | PAUSED |
| RUNNING | 用户停止 | STOPPED |
| RUNNING | 自然结束未命中 | DONE_MISS |
| RUNNING | 命中 | DONE_HIT |
| PAUSED | 用户继续 | PENDING |
| PAUSED | 用户停止 | STOPPED（**本轮修复**） |
| 任意活动态 | 计划终态 | STOPPED |
| RUNNING | 进程被杀 | PAUSED（`normalizeInterrupted`） |

---

## F. 整体进度实现

### 计算口径（写死）

```
整体百分比 = (完成 + 失败 + 停止 + 命中) / 总本数
```

**当前本不按内部条数折算进整体进度。** 理由：不同字典条数差几十倍
（146 条 vs 13255 条），折算出来的百分比没有可比性，属于虚构精度。

### 数据来源

`DictPlan.snapshot()` 遍历 `items`，按 `Item.local` 分类计数：

| 字段 | 判据 |
|---|---|
| `done` | `local == DONE_MISS` |
| `skipped` | `local == DONE_MISS` **且** `skipReason` 非空 |
| `failed` | `local == ERROR \|\| BLOCKED` |
| `hit` | `local == DONE_HIT` |
| `stopped` | `local == STOPPED` |
| `running` | `local == RUNNING` |
| `waiting` | 其余（IDLE） |

### UI 表现

```
第 3/5 本 · 完成 2 · 跳过 1 · 失败 1 · 剩余 1 · 整体 60%　（本本 45%）
```

括号内是当前字典自己的进度，与整体进度**视觉分离**。

---

## G. UI 整改

| 页面 | 改动 |
|---|---|
| 字典管理 | 「加入选中」不再隐式全选；加入时过滤不可用并弹窗逐条说明 |
| 破解页（选计划） | 启动前 `validatePlanBeforeStart`：全部不可用则拦住并列出原因；部分不可用则提示会跳过哪几本 |
| 执行页（计划行） | 结构化整体进度（完成/跳过/失败/剩余/整体%），当前本进度独立显示 |

---

## H. 修复文件与职责变化

| 文件 | 关键函数 | 职责变化 |
|---|---|---|
| `MainActivity.java` | `startConnectAfterGuards` | 准入闸门按模式分流 |
| `MainActivity.java` | `validatePlanBeforeStart`（新增） | 启动前逐本预检，唯一入口 |
| `MainActivity.java` | `refreshPlanLine` | 改用 `snapshot()` |
| `DictActivity.java` | `planAddSelected` | 删掉隐式全选 |
| `DictActivity.java` | `addEntriesToPlan` | 加准入过滤 + 三类回报 |
| `CrackService.java` | `skipCurrentPlanItem` | 只记事实，不再推进 |
| `CrackService.java` | `stopAll` | 判据统一到 `isLive` |
| `CrackService.java` | `runQueue` | 开跑前调 `dedupePlanTasks` |
| `TaskQueue.java` | `deriveForPlan` | 自带幂等；ctx 允许为空 |
| `TaskQueue.java` | `dedupePlanTasks`（新增） | 清理历史重复项 |
| `DictPlan.java` | `Progress` / `snapshot`（新增） | 结构化整体进度 |

---

## I. 验证报告

### 测试

| 项 | 数值 |
|---|---|
| 新增测试类 | 1（`DictExecutionContractTest`） |
| 新增断言 | 36 |
| 测试类总数 | 282 |
| 全量门禁 | **10824 通过 / 0 失败** |
| 站点门禁 | 通过（1.9.87 / 183） |

### 关键验证点

| 验证 | 方法 | 结果 |
|---|---|---|
| 隔离只有两个来源 | 全仓 grep `setLifecycle` | 只有 `DictActivity` 一处 |
| 执行不产生隔离 | grep `CrackService` | 无 |
| 用户未手动隔离 | 真机 `dict-assets.v1` | 文件不存在 |
| 派生幂等 | 同路径派生两次 | 返回同一 id，队列 1 条活动任务 |
| 停止覆盖 PAUSED | 代码 + 单测 | `isLive` 三态 |
| 进度口径 | 5 本混合状态 | 60%（3/5），跳过单独计 |

### 失败项

无。

### 未验证项（如实说明）

1. **真机验收未执行**：未装机、未跑实网、未做异常退出恢复测试
2. **十几本字典的完整链路**：只有代码追踪与单测，没有真机端到端
3. **UI 视觉**：整体进度行的排版未在真机确认
4. **隔离枚举拆分**：未做

### 尚存风险

1. 隔离枚举语义混用（审计结论 vs 用户选择）—— 用户看到的「已隔离」可能是
   内置审计结论，而不是他自己的选择。这是既有设计，本轮只保证「原因可见」
2. 默认配置 / 本次配置 / 执行队列仍是同一份 —— 任务书 2.2 要求的三层分离未实现
3. `dedupePlanTasks` 的「保留进度最靠后的一条」策略在极端情况下可能保留错那条
   （例如两条都刚建、进度都是 0）—— 此时按 `createdAt` 取新的

---

## J. 发布交付

| 项 | 值 |
|---|---|
| 分支 | `fix/1.9.86-multidict-reliability` |
| HEAD | `2c2aff9` |
| 回滚锚点 | `anchor-1.9.86-verified` → `2e87ce4` |
| 工作区 | 干净（0 项） |
| 版本 | 1.9.87 / versionCode 183 |
| APK | `build/out/wpaforge-1.9.87.apk` |
| 大小 | 1,981,961 B |
| SHA-256 | `47fe954965c5b43ea5611bac29851a7cada1e16d52458e6ec180a4658870ea3a` |
| 签名 | CN=wlmosv，证书 SHA-256 `af5524cd…25c8`（与 1.9.85/1.9.86 同一证书），v2+v3 通过 |
| 装机 | **未执行**（任务书要求不擅自安装） |

### 产物完整性

- `classes.dex` / `AndroidManifest.xml` / `resources.arsc` 均 STORED
- dex 含新符号 `validatePlanBeforeStart` / `dedupePlanTasks` / `isLive` / `skipReason`
- 测试类与临时调试日志均未编入
- 无 `res.orig` / `.bak` / `__pycache__` 残留
