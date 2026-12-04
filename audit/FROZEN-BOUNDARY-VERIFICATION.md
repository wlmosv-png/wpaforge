# 冻结边界验证（1.9.85）

**日期**：2026-12-05
**基线**：`freeze-pre-1.9.85` → `ba03434`（1.9.84 / 180）
**终点**：本轮 HEAD
**方法**：**逐文件** `git diff`，不使用 `HEAD~1` 这类相对基准。

> 上一轮（1.9.83）的 `FROZEN-DECISION-CHAIN-DIFF.md` 用
> `git diff --name-only HEAD~1 HEAD` 作证明，而 `HEAD~1` 当时是纯文档提交 ——
> 逻辑上什么都没证明。本文件改用明确的冻结 tag 作起点。

---

## 1. 冻结文件清单与逐文件结果

命令：

```bash
cd /workspace/wpaforge
git diff --numstat freeze-pre-1.9.85..HEAD -- <每个文件的路径>
```

### 判定链核心（11 个）

| 文件 | 作用 | 结果 |
|---|---|---|
| `audit/Adjudicator.java` | 成功/失败判定核心 | **UNCHANGED** |
| `audit/OfflineVerdict.java` | 离线结论 | **UNCHANGED** |
| `audit/SuccessRule.java` | 成功规则 | **UNCHANGED** |
| `audit/FailoverRule.java` | 失败归因 | **UNCHANGED** |
| `audit/VerdictTally.java` | 结论统计 | **UNCHANGED** |
| `audit/DumpsAttribution.java` | dumpsys 归因 | **UNCHANGED** |
| `audit/OfflineRunGuard.java` | 离线运行守卫 | **UNCHANGED** |
| `audit/OfflineImport.java` | 离线导入 | **UNCHANGED** |
| `audit/CrackEngine.java` | 破解引擎（含判定分支） | **UNCHANGED** |
| `wps/WpsEngine.java` | WPS 引擎 | **UNCHANGED** |
| `wps/WpsHitJudge.java` | WPS 命中判定 | **UNCHANGED** |

### 判定链测试（11 个）

| 文件 | 结果 |
|---|---|
| `audit/EvidenceAttributionOrderTest.java` | **UNCHANGED** |
| `audit/DumpsVerdictChainTest.java` | **UNCHANGED** |
| `audit/EarlyVerdictTest.java` | **UNCHANGED** |
| `audit/AuthFailAttributionTest.java` | **UNCHANGED** |
| `audit/AuthCastAttributionTest.java` | **UNCHANGED** |
| `audit/PositionDependentVerdictTest.java` | **UNCHANGED** |
| `audit/SuccessRuleFalsePositiveTest.java` | **UNCHANGED** |
| `audit/VerdictScenarioMatrixTest.java` | **UNCHANGED** |
| `audit/UnifiedVerdictIntegrationTest.java` | **UNCHANGED** |
| `wps/WpsFalseHitRegressionTest.java` | **UNCHANGED** |
| `wps/WpsHitAttributionTest.java` | **UNCHANGED** |

**合计 22 个冻结文件，全部 UNCHANGED。**

---

## 2. 本轮实际改动文件（逐个说明为什么不触碰判定语义）

```bash
git diff --name-only freeze-pre-1.9.85..HEAD -- '*.java' | grep -v 'Test\.java$'
```

| 文件 | 改动性质 | 是否触碰判定 |
|---|---|---|
| `audit/BuiltinDicts.java` | 新增 `findByContentHash()` + `CONTENT_HASH_INDEX` 13 条 | ❌ |
| `audit/DictStore.java` | `assetId()` / `meta()` 加内容哈希兜底 | ❌ |
| `audit/DictAdmission.java` | `checkByName()` 加内容哈希兜底 | ❌ |
| `audit/AssetId.java` | `of()` 加内容哈希兜底（死代码，防未来误用） | ❌ |
| `audit/DictSnapshot.java` | 新增 `selfPathUsable` / `findOnDiskByContent` / `findOnDiskByName` | ❌ |
| `audit/DictPlan.java` | `Item` 新增 `skipReason` 字段 + 序列化 | ❌ |
| `CrackService.java` | `reportToPlan` / `createPlanTask` 加准入预检 | ❌ |
| `MainActivity.java` | `restoreDictIfPossible` 三级判定 + 13 处弹窗替换 | ❌ |
| `DictActivity.java` | 3 处展示加内容哈希兜底 + 1 处弹窗替换 | ❌ |
| `ui/NetDialog.java` | 新增 `setNeutral` / `leadCount` / `show` 守卫 / `MaxHeightScrollView` / `addNumberPasswordField` | ❌ |

**新增文件（非测试）**：无（全部改动落在既有文件上）。

**新增测试**（不影响生产语义）：
`DictRenameIsolationTest` / `PlanPrecheckTest` / `DictSnapshotEmptyNameTest` / `CrackLifecycleSimTest`

---

## 3. `CrackService.java` 改动的语义审计

这是唯一一个「包含大量业务逻辑」的被改文件，必须单独说明。

改了两处，都在**任务编排**层，不在判定层：

### 3.1 `reportToPlan`（约 2152 行）

**改前**：
```java
if (st.advanced) {
    DictPlan.Item nx = p.current();
    TaskQueue.Task nt = TaskQueue.deriveForPlan(this, ft, nx.path, nx.name, ...);
    ...
}
```

**改后**：加了一个 `while` 循环，循环体首部查 `DictAdmission.checkByName`，
不可用则 `skipped++ / skipReason=原因 / apply(MISS) / continue`，
遇到可用才 `deriveForPlan`。

**为什么不算触碰判定**：
- 它决定的是「**跑不跑**这本字典」，不是「跑出来算成功还是失败」。
- `apply(MISS)` 是**计划状态机**的既有入口，语义是「这本没命中」。
  预检拒绝时用它推进，是因为 `DictPlan.Outcome` 枚举里没有 SKIPPED
  （见 `DictPlan.java:115-135`），而新增枚举值会改动状态机契约、
  让 `DictPlanTest` 的穷举表失效 —— 那才是更大的改动。
- 真实的成功/失败判定仍然由 `Adjudicator` / `SuccessRule` 做出，
  本处**完全没有读也没有写**那些类。

### 3.2 `createPlanTask`（约 2301 行）

同样是在建任务前加循环预检，逻辑与 3.1 一致。
这条是进程被杀后恢复补建的路径，不经过 `reportToPlan`，
所以必须单独加 —— 只在接力路径预检会漏掉「重启后撞上已隔离字典」。

### 3.3 未改动的部分

`executeTask` 里的第四道防线（约 1187-1199）**原样保留**：

```java
DictAdmission.Decision __ad = DictAdmission.checkByName(task.dictName, __df, __st);
if (!__ad.allowed) { log(...); task.dictPath = ""; task.dictSize = 0; ... }
```

预检是「提前告知 + 少走一格」，不是「替代最后一道门」。

---

## 4. main 与 tag

| 项 | 值 | 是否变动 |
|---|---|---|
| `main` | `44754a077ddf556a562d9a2841db080775390016` | **未动** |
| `origin/main` | 同 `44754a0` | **未动** |
| tag 总数 | 19（原 18 + 本轮 `freeze-pre-1.9.85`） | 只增不删 |
| 强制推送 | 无 | — |

---

## 5. 用户字典数据

```bash
git diff --stat freeze-pre-1.9.85..HEAD -- app/src/main/assets/builtin/*.txt
（无输出）
```

**assets 里 13 个字典 txt 零字节改动。**

真机 `/sdcard/Download/WPAForge-dict/` 核对（11 个内置字典）：

| 项 | 结果 |
|---|---|
| SHA 与 MANIFEST 一致 | **11 / 11** |
| 不一致 | **0** |
| 09 中文高频口令 | **已移入 `.trash/`**，SHA `76291cb0…` 与出厂值逐字节相同 |

**09 这一条是 A-08 的真机验证**：上一轮报告标的是
「代码 RESOLVED，设备行为 NOT TESTED」，现在设备上 09 确实进了回收站，
且内容未被破坏（大小 6634 B、SHA 与 assets 完全相等）。
`BuiltinDicts.reconcileRetired()` 在真机上生效了。

---

## 6. 结论

| 项 | 结论 |
|---|---|
| 判定链 11 个核心文件 | **全部 UNCHANGED** |
| 判定链 11 个测试文件 | **全部 UNCHANGED** |
| 本轮改动是否触碰判定语义 | **否**（逐文件说明见 §2、§3） |
| main | **未动** |
| tag | **只增不删** |
| 用户字典内容 | **零改动** |
| 09 归档 | **真机已验证移入回收站，内容完好** |

**冻结边界完整保持。**
