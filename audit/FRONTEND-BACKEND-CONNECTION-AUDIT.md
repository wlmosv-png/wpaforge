# 前后端接线审计

**日期**：2026-12-05
**方法**：沿真实调用链追踪，不靠方法名搜索

---

## 1. 字典选择链

```
用户点「更换字典」
  → MainActivity.showDictPicker()
      → DictStore.scanBoth(this)        扫公共 + 私有目录
      → for each Entry:
          DictAdmission.check(e, store)  ← 防线 ①
          if allowed → entries.add
          else → blockedNotes.add(name + reason)
      → 只把 allowed 的列进弹窗
  → 用户点某一本
      → MainActivity.loadDictFile(e)
          → DictAdmission.check(e, __store)  ← 防线 ②
          if !allowed → 弹窗 + return（不动当前字典）
          → DictStore.load(e, DICT_LOAD_LIMIT)
          → applyDict(list, name, path, SRC_FILE)
```

**接线正确。** 两道防线都在 UI 进程内，且第二道不依赖第一道的过滤结果。

---

## 2. 任务入队链

```
用户点「开始」
  → MainActivity.startConnect()
      → if (currentDictPath 为空) persistGeneratedDict()
      → DictAdmission.checkByName(currentDictName, file, store)  ← 防线 ③
          if !allowed → appendStreamColored + 弹窗 + return
      → TaskQueue.enqueue(...) 或 TaskQueue.enqueuePlan(...)
```

**接线正确。**

---

## 3. 服务端执行链

```
CrackService.executeTask(task)
  → DictAdmission.checkByName(task.dictName, file, store)  ← 防线 ④（权威）
      if !allowed → log + task.dictPath="" + task.dictSize=0 + TaskQueue.update
  → if (dictPath 非空) DictStore.load(file, 0)
  → else if (isGeneratorTask && dictSize>0) DictGenerator.quick(dictSize).build()
  → else base = 空
  → ... 执行 ...
```

**接线正确，但曾有一个 P0 缺陷（A-01）**：

`checkByName` 对非内置字典 `id = null` → `check(file, null, ENABLED, store)` 里 `id != null` 不成立 → **store 完全不查**。

后果：用户在 UI 停用自备字典 → 写入 AssetStore（键 `user:<sha256-16>`）→ 服务端算不出同一个 id → 一律 ENABLED 放行。

**已修**：非内置时按文件内容 sha256 构造 `AssetId.user(...)`，与 `DictStore.Entry.assetId()` 同规则。

---

## 4. 状态源唯一性检查

| 业务状态 | 权威来源 | 是否有第二处推导 | 评价 |
|---|---|---|---|
| 当前字典 | `currentDictPath` + `currentDictName` | `restoreDictIfPossible` 从 SP 恢复 | ✅ 单一来源 |
| 字典生命周期 | `AssetStore`（持久化） | `BuiltinDicts.Item.status`（出厂默认） | ✅ store 优先，fallback 合理 |
| 字典可执行条数 | `DictCount.validRecordCount` | `DictStore.load().size()` | ✅ 1.9.82 已统一 |
| 任务状态 | `TaskQueue.Task.state` | — | ✅ |
| 计划状态 | `DictPlan.state` | — | ✅ |
| 破解结果 | 判定链（冻结） | — | ✅ 不碰 |

**未发现「同一事实被多处各自维护」的情况。**

---

## 5. 发现的问题

| ID | 等级 | 问题 |
|---|---|---|
| A-01 | **P0** | 服务端 checkByName 无法重建用户字典 id（已修） |
| M-01 | P1 | 计划接力不预检准入（未修） |

---

## 6. 未验证

服务端拒绝路径的真机日志 —— 需装机后构造隔离字典排队任务。**NOT TESTED**。

---

## 7. 必答要素（任务书 §14 要求）

| 问题 | 回答 |
|---|---|
| 检查了哪些真实文件？ | `MainActivity.java`（showDictPicker / loadDictFile / startConnect / restoreDictIfPossible / applyDict）、`CrackService.java`（executeTask / createPlanTask）、`audit/DictAdmission.java`、`audit/AssetStore.java`、`audit/DictStore.java`、`audit/BuiltinDicts.java` |
| 检查了哪些实际调用链？ | 字典选择 4 条（选择器/加载/入队/服务端）+ 任务入队 + 状态源唯一性 6 项（当前字典/生命周期/可执行条数/任务状态/计划状态/破解结果） |
| 哪些问题是已复现的？ | **A-01**（P0）—— 用户停用自备字典后服务端放行，`UserDictAdmissionTest` S5 实证（修前 ALLOW，修后 DENY） |
| 哪些只是设计风险？ | 「隔离由文件名决定身份」—— 改名/复制即绕过，独立复核 S9 实证（03 改名后 ALLOW valid=13255），但属架构选择非实现 bug |
| 哪些问题没有证据？ | 服务端拒绝路径的真机日志 —— **NOT TESTED** |
| 哪些已修复？ | A-01（checkByName 用文件 sha256 构造 AssetId.user 兜底） |
| 哪些尚未修复？ | 「隔离非硬边界」（改名绕过）、M-01（计划接力不预检） |
| 哪些判定不应修复？ | 无 |
| 为什么不修复改名绕过？ | 本质是「内容即身份 vs 名字即身份」的架构选择，改起来会动整个 `AssetId` 体系，风险不小，建议单独一轮 |
| 哪些涉及冻结判定链？ | **无**。`CrackEngine` 的判定语义完全未动 |
| 哪些测试是真实运行的离线模拟？ | `UserDictAdmissionTest` 13 项（含 store 落盘+重载）、`DictAdmissionGateTest` 62 项 |
| 哪些测试没有执行？ | 真机上的四道防线实际表现 —— **NOT TESTED**（需装机） |
| 是否存在数据变化？ | **无**。用户字典零改动 |
| 是否存在回归？ | **无**。门禁 10523/0 |
