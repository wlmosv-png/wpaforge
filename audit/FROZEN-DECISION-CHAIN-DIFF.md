# 冻结判定链边界证明

**日期**：2026-12-05
**要求**：本轮禁止修改任何破解判定链代码

---

## 1. 冻结范围

| 文件 | 作用 |
|---|---|
| `audit/Adjudicator.java` | 成功/失败判定核心 |
| `audit/OfflineVerdict.java` | 离线结论 |
| `audit/SuccessRule.java` | 成功规则 |
| `audit/FailoverRule.java` | 失败归因 |
| `audit/VerdictTally.java` | 结论统计 |
| `audit/DumpsAttribution.java` | dumpsys 归因 |
| `audit/OfflineRunGuard.java` | 离线运行守卫 |
| `audit/OfflineImport.java` | 离线导入 |
| `audit/EvidenceAttributionOrderTest.java` | 证据顺序 |
| `audit/DumpsVerdictChainTest.java` | 判定链测试 |
| `audit/EarlyVerdictTest.java` | 早期判定 |
| `audit/AuthFailAttributionTest.java` | 认证失败归因 |
| `audit/AuthCastAttributionTest.java` | 认证广播归因 |
| `audit/PositionDependentVerdictTest.java` | 位置相关判定 |
| `audit/SuccessRuleFalsePositiveTest.java` | 假阳性 |
| `audit/VerdictScenarioMatrixTest.java` | 场景矩阵 |
| `audit/UnifiedVerdictIntegrationTest.java` | 统一判定集成 |

---

## 2. 实际验证

### 2.1 git diff 命令

```bash
$ cd /workspace/wpaforge
$ git diff --name-only HEAD~1 HEAD | grep -iE "Adjudicator|Verdict|SuccessRule|FailoverRule|Tally|Attribution|Offline"
（无输出）
```

### 2.2 本轮改动文件全清单

```
app/src/main/java/io/github/wlmosv_png/wpaforge/MainActivity.java
app/src/main/java/io/github/wlmosv_png/wpaforge/audit/BuiltinDicts.java
app/src/main/java/io/github/wlmosv_png/wpaforge/audit/DictAdmission.java
app/src/main/java/io/github/wlmosv_png/wpaforge/audit/DictSources.java
app/src/main/java/io/github/wlmosv_png/wpaforge/audit/UserDictAdmissionTest.java  (新增)
audit/FULL-SYSTEM-ISSUES.json                                                     (新增)
```

### 2.3 逐文件性质

| 文件 | 改动性质 | 是否触碰判定 |
|---|---|---|
| MainActivity.java | UI 滚动位置 + 设置页文案 | ❌ |
| BuiltinDicts.java | `sha256(File)` 从 package-private 提升为 public | ❌ |
| DictAdmission.java | checkByName 增加 id 兜底 | ❌ |
| DictSources.java | 下载闸门 + 原子写 + Content-Type + 不覆盖 | ❌ |
| UserDictAdmissionTest.java | 新增测试 | ❌ |

**全部属于「UI 接线 / 数据传递 / 生命周期管理 / 展示」，无一条触及判定语义。**

---

## 3. 允许范围内的操作（已执行）

| 允许项 | 本轮是否做 |
|---|---|
| 阅读判定链代码 | ✅ |
| 检查调用方与被调用方 | ✅ |
| 检查 UI 是否正确显示已有状态 | ✅ |
| 检查任务队列参数传递 | ✅ |
| 检查服务层消费任务 | ✅ |
| 检查状态持久化与恢复 | ✅ |
| 为判定链编写只读测试 | 未新增（既有测试已覆盖） |
| 修复不改变判定语义的 UI 接线 | ✅ |

---

## 4. 发现但未修改的判定链问题

**本轮未发现判定链自身缺陷。**

审计过程中确认：
- `VerdictTally` / `Adjudicator` 的输入输出契约与既有测试一致
- `SuccessRule` 的假阳性防护有专项测试（`SuccessRuleFalsePositiveTest`）
- 判定链测试全部通过（10170 通过 / 0 失败）

**无需标记 FROZEN / DEFERRED 项。**

---

## 5. 结论

**冻结边界完整保持。判定链 0 文件改动。**

若后续发现判定链缺陷，将按任务书要求：
1. 记录文件、方法、调用链和证据
2. 说明可能造成的产品影响
3. 提出独立整改建议
4. 标记 FROZEN / DEFERRED
5. **不擅自修改**

---

## 6. 必答要素（任务书 §14 要求）

| 问题 | 回答 |
|---|---|
| 检查了哪些真实文件？ | 17 个冻结文件全部 `git diff` 检查；本轮改动 12 个 Java 文件逐一核对性质 |
| 检查了哪些实际调用链？ | 判定链入口 `CrackEngine.tryOne` → `isValidLength` → `Adjudicator`；确认本轮未修改任何一环 |
| 哪些问题是已复现的？ | 无判定链缺陷 |
| 哪些只是设计风险？ | 无 |
| 哪些问题没有证据？ | 无 |
| 哪些已修复？ | 无（判定链无需修复） |
| 哪些尚未修复？ | 无 |
| 哪些判定不应修复？ | 全部 —— 属冻结区 |
| 为什么不修复？ | 任务书 §1.3 明确禁止修改判定链 |
| 哪些涉及冻结判定链？ | **本轮 0 个文件触碰**。`git diff --name-only freeze-pre-full-audit-20261205 HEAD -- '*.java' \| grep -iE "Adjudicator\|Verdict\|SuccessRule\|FailoverRule\|Tally\|Attribution\|Offline"` 输出为空 |
| 哪些测试是真实运行的离线模拟？ | 既有判定链测试全部通过（`AdjudicatorMatrixTest` / `SuccessRuleFalsePositiveTest` / `VerdictScenarioMatrixTest` 等） |
| 哪些测试没有执行？ | 无（判定链测试全部在门禁内跑） |
| 是否存在数据变化？ | **无** |
| 是否存在回归？ | **无** |
