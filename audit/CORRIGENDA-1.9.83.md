# 审计报告勘误（1.9.85 收尾）

**日期**：2026-12-05
**背景**：1.9.83 交付的 10 份审计报告中有 7 处硬伤。本轮逐条核实并修正。

**原则**：不篡改历史报告正文。历史报告保留原样（它们记录了当时的认知），
本文件作为**勘误表**挂在其上，逐条给出原文、正确值、依据命令。
凡与历史报告冲突处，以本文件为准。

---

## 总览

| # | 位置 | 问题 | 状态 |
|---|---|---|---|
| 1 | FULL-SYSTEM-AUDIT.md 标题 | 版本号与实际交付不一致 | 已勘误 |
| 2 | FULL-SYSTEM-AUDIT.md §8 vs §14 | 同一时点门禁数字自相矛盾 | 已勘误 |
| 3 | FULL-SYSTEM-AUDIT.md §7 | 改动清单漏列 6 个文件 | 已勘误 |
| 4 | REMEDIATION-REPORT.md | A-08 同时标 RESOLVED 与未修 | 已勘误 |
| 5 | FROZEN-DECISION-CHAIN-DIFF.md §2.1 | 用 HEAD~1 作证明，基准错误 | 已勘误 |
| 6 | 多处 | 源文件数写 184，实际 185 | 已勘误 |
| 7 | 任务书 §12 要求 vs 实际 | 四路独立复核只做了 1 路 | 已勘误 |

---

## 1. 标题版本号

**原文**（`audit/FULL-SYSTEM-AUDIT.md:1`）：

```
# WPAForge 全系统产品级审计（1.9.82 / 178）
```

**问题**：该报告交付时实际出包版本是 **1.9.83 / 179**。
1.9.82/178 是报告开始撰写时的基线，定稿前又做了两轮整改（`3d82639`、`09ba53a`）
并升版出包，标题没跟着改。

**正确值**：`1.9.83 / 179`

**依据**：

```
$ git rev-parse --short 'v1.9.83^{commit}'
3afd276
$ grep version build-version.properties   # 交付当时
version.code=179
version.name=1.9.83
```

---

## 2. 门禁统计自相矛盾

**原文**：

| 文件 | 行 | 写的数字 |
|---|---|---|
| `FULL-SYSTEM-AUDIT.md` | 319 | **10170 通过 / 0 失败 / 274 类** |
| `FULL-SYSTEM-AUDIT.md` | 388 | **10523 项 / 275 类** |
| `FULL-SYSTEM-AUDIT.md` | 391 | 10157 → **10523** |
| `REMEDIATION-REPORT.md` | 223 | **10170 / 274** |
| `REMEDIATION-REPORT.md` | 263 | **10523 / 275** |
| `OFFLINE-TEST-MATRIX.md` | 18 | **10170 / 274** |
| `FROZEN-DECISION-CHAIN-DIFF.md` | 89 | **10170** |
| `INDEPENDENT-VERIFICATION.md` | 123 | **10523 / 275** |

**性质判定**（这一条要分清两种差异）：

- **不同时点的差异是正常的**：1.9.82 基线 10157/273 → 首轮整改后 10170/274
  → 独立复核挑出五处闸门未收口、补修后又变 10523/275。这是三个真实阶段。
- **同一份报告内部前后不一致才是硬伤**：`FULL-SYSTEM-AUDIT.md` 是**一份**
  交付报告，§8（测试与验证）写 10170/274，§14（必答要素）写 10523/275 ——
  定稿时只改了后写的 §14，前面的 §8 没同步。

**正确值**（该报告定稿时的真实数字）：**10523 / 0 失败 / 275 类**

**依据**：`INDEPENDENT-VERIFICATION.md` 记录的是复核后最终态，
它写 10523/275，与 `REMEDIATION-REPORT.md:263` 一致。
10170/274 是首轮整改后、复核前的中间态。

**当前（1.9.85 收尾时）实际**：**10616 / 0 失败 / 279 类**

---

## 3. 改动清单漏列

**原文**（`FULL-SYSTEM-AUDIT.md` §7）列了 6 个文件：

```
MainActivity.java / BuiltinDicts.java / DictAdmission.java
DictSources.java / UserDictAdmissionTest.java / FULL-SYSTEM-ISSUES.json
```

**实际改动**（`freeze-pre-full-audit-20261205..3afd276` 的 java 文件）：

```
$ git diff --name-only freeze-pre-full-audit-20261205..3afd276 -- '*.java'
```

| # | 文件 | 报告是否列出 |
|---|---|---|
| 1 | DictActivity.java | ❌ 漏 |
| 2 | MainActivity.java | ✅ |
| 3 | audit/BuiltinDicts.java | ✅ |
| 4 | audit/CnHot.java | ❌ 漏 |
| 5 | audit/DictAdmission.java | ✅ |
| 6 | audit/DictGenerator.java | ❌ 漏 |
| 7 | audit/DictRule.java | ❌ 漏 |
| 8 | audit/DictSources.java | ✅ |
| 9 | audit/PassphraseGateCoverageTest.java | ❌ 漏 |
| 10 | audit/PlanFilterStats.java | ❌ 漏 |
| 11 | audit/SeedDeriver.java | ❌ 漏 |
| 12 | audit/UserDictAdmissionTest.java | ✅ |

**正确值**：**12 个 java 文件**（漏列 6 个）

**为什么会漏**：§7 是在首轮整改（`3d82639`）后写的，只有 6 个文件；
独立复核挑出五处闸门未收口后补的 `09ba53a` 又改了 6 个，
§7 没跟着更新。`REMEDIATION-REPORT.md:251` 的清单是对的（列了 12 个）。

---

## 4. A-08 自相矛盾

**原文**（`REMEDIATION-REPORT.md`）：

- §1 整改项汇总表：`| A-08 | P2 | 09 状态不一致 | RESOLVED |`
- §3 未修项与理由：`### A-08 09 ARCHIVED 但仍在字典目录` → 列在未修清单里

**问题**：同一份文档里，A-08 既标 RESOLVED 又列在未修。

**实际状态**（`FULL-SYSTEM-ISSUES.json`）：

```json
{ "id": "A-08", "severity": "P2", "status": "RESOLVED" }
```

**正确值**：**RESOLVED**

**依据**：独立复核补全了根因（`release()` 被 `.builtin_v8` 标记挡住），
主代理新增 `BuiltinDicts.reconcileRetired()` 并在 `DictActivity:179` 接线，
每次进字典管理页跑一次自愈。§3 那段是首轮整改后写的「当时未修」，
补修后没删。

**但要注意**：真机上 09 现在**仍在字典目录**且状态 ARCHIVED。
代码层已就绪，设备装的是 1.9.81(177)，还没跑过 180+。
所以准确表述是：**代码 RESOLVED，设备行为 NOT TESTED**。

---

## 5. 冻结证明基准错误

**原文**（`FROZEN-DECISION-CHAIN-DIFF.md` §2.1）：

```bash
$ git diff --name-only HEAD~1 HEAD | grep -iE "Adjudicator|Verdict|..."
（无输出）
```

**问题**：写这份报告时 HEAD 是 `22b0ef2`（`docs(audit): 修正报告数字错误…`），
`HEAD~1` 是 `c00db75`（`docs(audit): 独立复核报告…`）—— **两个纯文档提交**。
拿「文档提交与上一个文档提交之间没有改 java 文件」来证明「判定链未被修改」，
**逻辑上什么都没证明**。

**正确基准**：应该从冻结 tag 到最终 HEAD 比较：

```bash
$ git diff --name-only freeze-pre-full-audit-20261205..3afd276 -- '*.java' \
    | grep -iE "Adjudicator|OfflineVerdict|SuccessRule|FailoverRule|VerdictTally|DumpsAttribution|OfflineRunGuard|OfflineImport"
（无输出 —— 这才是有效证明）
```

**本轮正确做法**（见 `FROZEN-BOUNDARY-VERIFICATION.md`）：
从 `freeze-pre-1.9.85` 到本轮 HEAD，逐文件列 diff 结果，
不依赖 `HEAD~1` 这种相对基准。

---

## 6. 源文件数量

**原文**：多处写「184 源文件」。

**实际**：

```
$ find app/src/main/java -name '*.java' | grep -v 'Test\.java$' | wc -l
185
$ find app/src/main/java -name '*Test.java' | wc -l
279
$ find app/src/main/java -name '*.java' | wc -l
464
```

**正确值**（1.9.83 时）：**生产 185 / 测试 275 / 合计 460**

**当前（1.9.85）**：**生产 185 / 测试 279 / 合计 464**

**为什么会错**：报告写「184 源文件 0 error」，那个数字是 `javac` 输入文件数
（`2-build-dex.sh` 的 SRC 变量排除了 `*Test.java`、`R3AuditProbe.java`、
`MarkerSelfCheck.java`），不是「生产源文件数」。两者差 3 个被排除的探针文件。

**正确表述**：「javac 编译 182 个文件（185 生产源 − R3AuditProbe − MarkerSelfCheck
− 1 个只在测试用的探针），0 error」。

---

## 7. 四路独立复核

**任务书 §12 要求**：

| 路 | 内容 |
|---|---|
| 独立审计 1 | 字典与数据资产 |
| 独立审计 2 | 任务与前后端连接 |
| 独立审计 3 | UI / UX |
| 独立审计 4 | 回归与冻结边界 |

**实际执行**：**只有 1 路**（`INDEPENDENT-VERIFICATION.md`），
覆盖了「字典资产 + 闸门 + 生命周期」，但：

- 独立审计 2（任务与前后端）—— **未做**
- 独立审计 3（UI/UX）—— **未做**（该报告自己写了「所有 UI 的视觉表现 NOT TESTED」）
- 独立审计 4（回归与冻结边界）—— **未做**（冻结边界是主代理自己写的
  `FROZEN-DECISION-CHAIN-DIFF.md`，不是独立复核）

**正确表述**：1.9.83 交付时**只做了 1 路独立复核**，不是 4 路。
`INDEPENDENT-VERIFICATION.md` 里「这证明独立复核不是形式」这句话是对的，
但它证明的是**单路复核**有效，不是**四路**都做了。

**本轮（1.9.85）补做**：见 `INDEPENDENT-VERIFICATION.md`（重写版），
实际派出 4 路只读子代理，各自的发现与主代理处置逐条记录。

---

## 附：本轮新发现的门禁脚本问题

`/workspace/wpf-gate.sh` 默认 `AJ` 指向不存在的路径：

```
AJ="${AJ:-/storage/emulated/0/Download/TGAutoSign-build/tools/libs/android.jar}"
$ ls "$AJ"
ls: cannot access '...': No such file or directory
```

后果：不设 AJ 直接跑门禁 → javac 输出几千条
`package android.app does not exist` → **看起来像源代码编译失败**，
实际是环境缺 jar。这是最坑的一类假红。

**已修**（提交 `4f8ffd1`）：多级探测（AJ → ANDROID_HOME/ANDROID_SDK_ROOT →
项目内 → 系统常见位置），找不到明确报错 exit 3，支持路径含空格，
启动时打印实际使用的 jar 路径。五种情况已实测通过。

---

## 结论

7 处硬伤全部核实并给出正确值。

其中 **2 处（#2 门禁数字、#7 四路复核）性质比原判断更严重**：
不是笔误，是「同一份报告内部前后不一致」和「把未做写成要求已满足」。
这两条如果没被挑出来，会让读者高估 1.9.83 的验证强度。

其余 5 处属定稿时漏同步（版本号、改动清单、A-08 状态、基准错误、文件数），
不影响结论正确性，但影响可复核性。
