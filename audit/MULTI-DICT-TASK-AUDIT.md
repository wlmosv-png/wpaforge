# 多字典任务审计

**日期**：2026-12-05
**范围**：TaskQueue / DictPlan / CrackService 接力状态机
**方法**：代码路径追踪（未装机，属代码推断）

---

## 1. Task 字段权威性

| 字段 | 写入方 | 读取方 | 权威来源 |
|---|---|---|---|
| `id` | `TaskQueue.enqueue` | 全局 | 唯一 |
| `dictPath` | 入队时 / `executeTask` 拒绝时置空 | `executeTask` | 任务自身 |
| `dictName` | 入队时 | 日志 / 准入判定 | 任务自身 |
| `dictSize` | 入队时 / 拒绝时置 0 | `executeTask` 重建判断 | 任务自身 |
| `dictSha` | 入队后 / 计划同步 | 续跑校验 | `TaskQueue` |
| `offset` | 执行中更新 | 续跑起点 | 任务自身 |
| `seedsJson` | 入队时 | `executeTask` 重建候选 | 任务自身 |
| `fromPlan` | `enqueuePlan` | 计划接管判断 | 任务自身 |
| `state` | 各阶段 | 全局 | 任务自身 |

**结论**：Task 是自洽的，无「同一字段两处各自维护」的情况。

---

## 2. 统计口径追踪

| UI 数字 | 来源 | 计算方式 | 评价 |
|---|---|---|---|
| 任务总数 | `queueCache.size()` | 队列长度 | ✅ |
| 字典数量 | `DictPlan.items.size()` | 计划成员数 | ✅ |
| 每本记录数 | `DictCount.validRecordCount` | 过闸门后的条数 | ✅ |
| 实际处理数量 | `task.testedThisRun` | 本轮实际尝试 | ✅ |
| 当前进度 | `task.offset / dictSize` | 偏移比 | ⚠️ dictSize 是加载条数，非原始行数（正确） |
| 剩余数量 | `dictSize - offset` | 差值 | ✅ |
| 失败数量 | `task.missConfirmedFail` | 判定链产出 | ✅（冻结区，不改） |
| 跳过数量 | `task.excluded` | TriedSet 过滤 | ✅ |

**未发现「用计划数量冒充实际处理数量」或「用文件原始行数冒充有效记录数」的情况。** 1.9.82 的 `DictCount` 统一口径已生效。

---

## 3. 接力状态机

```
loadPlanForRun()
  → 计划未终态 && 目标一致 && 有成员
  → createPlanTask(p, dictPath, dictName, offset)
      ├─ 写盘失败 → stopSelfSafe() + return true（不假装成功）✅
      └─ 成功 → 补 dictSha → return false（正常流程继续）
  → executeTask(task)
      ├─ 准入拒绝 → dictPath="" + dictSize=0 + TaskQueue.update
      │   → base=空 → 候选为空 → finishTaskEarly(DONE_MISS)
      │   → reportToPlan() → 计划推进到下一本 ✅
      └─ 正常 → 执行 → finishTask → reportToPlan
```

**关键结论**：**拒绝后计划不会卡死**。`finishTaskEarly` 会 `reportToPlan`，计划正常推进到下一本。

---

## 4. 发现的问题

### M-01（P1）计划接力不预检准入

`createPlanTask` 直接用 `p.current()` 的 dictPath/dictName 建任务，无准入检查。
真正的拦截在 `executeTask`（第四道防线）。

**后果**：被拒绝后任务卡闪一下再变 DONE_MISS。用户看到的是「任务建立了但立刻结束」，而不是「这本不能用，已跳过」。

**为什么不判 P0**：不导致数据错误，不导致计划卡死。属体验与效率问题。

**建议修复**：`createPlanTask` 前先调 `DictAdmission.checkByName`，不可用则直接跳过并记入计划日志。

### M-02（NOT A BUG）生成器任务拒绝后仍重建

审计初判为问题，核实后确认安全：

```java
// 拒绝分支
task.dictSize = 0;
// 后续判断
if (isGeneratorTask && task.dictSize > 0) { ... }  // 不成立
else if (task.dictSize > 0) { ... }                // 不成立
else { base = new ArrayList<>(); }                 // 走这里
```

`dictSize` 被置 0 后，两个重建分支都不成立。安全。

---

## 5. 未验证

| 项 | 原因 |
|---|---|
| 接力完整状态机（多本连续） | 需装机 + 构造计划 |
| 服务重建后计划恢复 | 同上 |
| 历史任务重新打开 | 同上 |
| 快速连续点击去重 | 同上 |

**以上全部标记 NOT TESTED（代码推断）。**

---

## 7. 必答要素（任务书 §14 要求）

| 问题 | 回答 |
|---|---|
| 检查了哪些真实文件？ | `audit/TaskQueue.java`、`audit/DictPlan.java`、`audit/DictResume.java`、`CrackService.java`（executeTask / loadPlanForRun / createPlanTask / finishTaskEarly / reportToPlan） |
| 检查了哪些实际调用链？ | `MainActivity.startConnect` → `TaskQueue.enqueue` / `enqueuePlan` → `CrackService.executeTask` → `DictAdmission.checkByName` → `DictStore.load` → `finishTask` / `finishTaskEarly` → `reportToPlan` |
| 哪些问题是已复现的？ | M-01（计划接力不预检准入）—— 代码路径确认，但**未在真机复现**（需装机） |
| 哪些只是设计风险？ | M-01 属体验问题，不导致数据错误 |
| 哪些问题没有证据？ | 服务重建后计划恢复、历史任务重开、快速连续点击去重 —— **全部 NOT TESTED**，只有代码推断 |
| 哪些已修复？ | 无（本轮未改多字典代码） |
| 哪些尚未修复？ | M-01（计划接力不预检准入） |
| 哪些判定不应修复？ | M-02（生成器任务拒绝后重建）—— 核实后确认 `dictSize=0` 使两个重建分支都不成立，安全 |
| 为什么不修复 M-01？ | 不导致数据错误、不导致计划卡死（`finishTaskEarly` 会 `reportToPlan`），优先级低于 P0/P1 数据问题 |
| 哪些涉及冻结判定链？ | **无**。判定链的 `missConfirmedFail` / `missInconclusive` 只读取不修改 |
| 哪些测试是真实运行的离线模拟？ | 既有 `DictRelayChainTest` 60 项、`DictPlanTest` 52 项、`DictResumeAndPlanTest` 75 项、`DictExecChainTest` 12 项（全部通过） |
| 哪些测试没有执行？ | 服务重建、进程重建、历史任务重开、快速连续点击 —— **均需装机，NOT TESTED** |
| 是否存在数据变化？ | **无**。本轮未改动多字典相关生产代码 |
| 是否存在回归？ | **无** |
