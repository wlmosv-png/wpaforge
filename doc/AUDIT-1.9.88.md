# WPAForge 1.9.88 数据资产体系专项审计报告

> 任务书：数据资产体系专项审计与重新设计（A~I 交付物）。
> 审计日：2026-12-09。版本：1.9.88 (184)。
> 约束遵守：不改 main、不推远端、不装 APK、不跑真实破解、判定链零改动。

---

## A. 16 项资产完整调查表

全部 16 项逐一盘点（真机实测，非名称推测）：

| # | 名称 | 路径 | 字节 | 行数 | 去重 | 内部重复 | 来源 | Lifecycle | 角色 | 参与执行 |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 01 内置弱口令常用 | 公共目录 | 24654 | 2493 | 2493 | 0 | BuiltinDicts 硬编码 | ENABLED | WORDLIST | 是 |
| 2 | 03 内置字母数字混合 | 公共目录 | 138099 | 13255 | 13255 | 0 | BuiltinDicts（:387 审计隔离） | QUARANTINED | WORDLIST | 否 |
| 3 | 06 通用密码数据集 | 公共目录 | 45276 | 4800 | 4800 | 0 | BuiltinDicts（wpa_top4800.txt） | ENABLED | WORDLIST | 是 |
| 4 | 07 通用口令榜 TOP 3336 | 公共目录 | 30618 | 3336 | 3336 | 0 | BuiltinDicts（xato_top.txt） | ENABLED | WORDLIST | 是 |
| 5 | 08 年度高频口令 TOP 146 | 公共目录 | 1465 | 146 | 146 | 0 | BuiltinDicts（top2025.txt） | ENABLED | WORDLIST | 是 |
| 6 | 90 规则-8位数字 | 公共目录 | 460 | 4 | 配置 | — | BuiltinDicts（rule_8digit） | ENABLED | RULE（展开 1 亿条） | 是 |
| 7 | 91 规则-10位数字 | 公共目录 | 48 | 4 | 配置 | — | BuiltinDicts（rule_10digit） | ENABLED | RULE（展开 90 亿条） | 是 |
| 8 | 92 规则-生日 | 公共目录 | ~100 | 4 | 配置 | — | BuiltinDicts（rule_birthday） | ENABLED | RULE（19600000~20149999） | 是 |
| 9 | 93 规则-手机号 | 公共目录 | ~300 | 4 | 配置 | — | BuiltinDicts（rule_phone） | ENABLED | RULE（54 号段×8 位） | 是 |
| 10 | 94 号段模板 | 公共目录 | ~50 | 4 | 配置 | — | BuiltinDicts（rule_phone_prefix，前缀空） | ENABLED | **TEMPLATE**（展开 0 条） | 否 |
| 11 | 内置生成器 | 公共目录 | 1190 | 123 | 123 | 0 | DictGenerator 产物 | ENABLED | GENERATOR | 是 |
| 12 | 定向派生 · B101 | 私有目录 | 674 | 24 | — | — | 按目标派生（targetKey+线索指纹） | ENABLED | DERIVED（隐私产物） | 是 |
| 13 | TRASH-02 纯数字弱口令 | .trash/ | 23095 | 2147 | 2147 | 0 | 内置（Status.ARCHIVED） | ARCHIVED | WORDLIST | 否 |
| 14 | TRASH-06 WPA 专用 TOP 4800 | .trash/ | 45276 | 4800 | 4800 | 0 | 内置（与 06 同数据） | ARCHIVED | WORDLIST | 否 |
| 15 | TRASH-09 中文高频口令 | .trash/ | 6634 | 561 | 561 | 0 | 内置（Status.ARCHIVED） | ARCHIVED | WORDLIST | 否 |
| 16 | TRASH-10 WPA 起步 TOP 62 | .trash/ | 573 | 62 | 62 | 0 | 内置（wpa_top62.txt） | ARCHIVED | WORDLIST | 否 |

**来源溯源定论**：只有两个登记入口 ——
① `BuiltinDicts.java` 硬编码注册（12 项内置 + 4 项规则模板）；
② 用户显式 `DictActivity.applyLifecycle` → `AssetLifecycle.setLifecycle`。
真机 `files/dict-assets.v1` **不存在** → 用户从未手动操作过生命周期。
执行链（CrackService/MainActivity）全文无 setLifecycle 调用 → 无运行期副作用登记。

**资产数 ≠ 字典数**：16 项资产 ≠ 16 本可执行字典。
启用且可执行的仅 9 项：5 公共词表 + 3 规则（90/92/93）+ … 详见角色表；
94 是模板（0 条）、03 是隔离（英文词典词 78.8%）、4 项在回收站。

---

## B. 重复与内容分析报告

全部真实内容比对（读文件、去重、求交集、SHA-256）：

| 关系 | 数字 | 判级 | 处置 |
|---|---|---|---|
| 06 ↔ TRASH-06 | SHA-256 相同（`5dc33214…`） | **IDENTICAL** | 报告给用户，不自动删 |
| TRASH-10 ↔ 06/TRASH-06 | 62/62 = 100% 包含 | CONTAINED | 独立价值 ≈ 0，但不自动归档 |
| 07 ↔ 06 | 1662/3336 = 49.8% | MODERATE | 07 有 1674 条独有 → **保留** |
| 08 ↔ 06 | 77/146 = 52.7% | 重叠过半 | 08 另有 69 条独有 → 保留 |
| 01 ↔ 内置生成器 | 65 条重叠 | LIGHT~MODERATE | 各有用途，保留 |
| 90~94 规则互相 | 1~3 条公共短口令 | LIGHT | 忽略 |
| 各资产内部 | 全部 0 | — | 无内部重复 |

**红线遵守**：内容重复 ≠ 资产重复。本轮**零合并、零删除、零自动归档**。
`AssetDupes.analyze` 只输出关系报告；轻重叠（<20%）不打扰用户。

---

## C. 自动登记来源报告

| 机制 | 位置 | 是否自动登记 | 用户确认 |
|---|---|---|---|
| 内置注册 | `BuiltinDicts.release()` 释放到字典目录 | 是（随包） | 不需要（产品资产） |
| 目录扫描 | `DictStore.scanBoth`（公共+私有） | 只读展示，不登记 | — |
| 用户导入 | DictActivity 导入流程 | 是 | 用户主动发起 |
| 派生 | TaskQueue 派生写私有目录 | 是（执行产物） | 随任务产生 |
| 生成器 | DictGenerator | 是 | 用户主动发起 |
| 运行期副作用 | CrackService/MainActivity | **无**（全文无 setLifecycle） | — |

**结论**：不存在「用户不知情被加进可执行范围」的路径。
派生数据写私有目录并标 DERIVED 角色，UI 明示「含你的线索信息」。

---

## D. 生命周期机制报告

| 状态 | 真实含义 | 阻断执行 | 文件位置 | 恢复 |
|---|---|---|---|---|
| ENABLED | 可用 | 否 | 原地 | — |
| QUARANTINED | 内置审计结论（03）或用户停用 | 是 | 原地 | 可，回 ENABLED |
| ARCHIVED | 归档，文件在回收站 | 是 | .trash/ | 可，文件回位 |
| IMPORTING | 导入未完成 | 是 | — | — |
| MISSING | 记录在、文件没了 | 是 | — | — |

**已知设计缺陷（记录，本轮不拆）**：QUARANTINED 混合「审计结论」与「用户停用」两种语义。
拆枚举需要数据迁移，改动面大，单独排期。本轮以 **AssetRole 维度**缓解：
状态回答「能不能用」，Role 回答「这是什么」，用户不再需要从状态猜用途。

**转换规则**：任何非 ENABLED 一律阻断执行（DictAdmission.check 前置）；
恢复（restore）= 文件回位 + ENABLED，**不自动加入任何多字典配置**。

---

## E. 数据模型审查报告

**结论：Asset 确实同时承载了原始数据、派生数据、可执行性与状态 —— 需要拆，但拆的是「维度」不是「类」。**

旧模型问题：16 项资产共用一个 `AssetMeta.Lifecycle`，「启用 11 项」里混着
词表、规则配置、跑不了的模板、隐私派生产物。状态维度被用来表达用途维度，
用户永远看不懂。

**本轮方案**：新增正交维度，不改存储结构（避免迁移风险）：

- `AssetRole`（新）：WORDLIST / RULE / TEMPLATE / DERIVED / GENERATOR / UNKNOWN，
  回答「这是什么」；`executable()` / `needsSetup()` 给出执行资格判据；
- `AssetDupes`（新）：五级重复关系，回答「和别的数据什么关系」；
- `AssetId`（已有）：身份（builtin:/user:/derived:/generator:），已按来源分 Kind，够用。

「能不能执行」= `Role.executable() && Lifecycle == ENABLED && 文件存在`。
三层关系（资产 → 可执行字典 → 执行任务）在现有 Plan/Task 结构中已由
1.9.86/1.9.87 的游标与准入改造表达，本轮不重写。

---

## F. 新版产品设计

### 资产中心首页（四段式，普通用户语言）

```
共 16 项数据（含回收站）

【能直接用的字典】
· 固定词表 5 本（选中就能跑）
· 区间规则 4 本（按范围展开成字典）
· 派生数据 1 本（按目标生成，含你的线索）
· 生成器产物 1 本
  小计 11 本可参与执行

【需要先配置才能用的】
· 1 个规则模板（还没填参数，现在跑不了）

【已经不参与执行的】
· 你停用的 1 项
· 文件缺失 0 项
· 已归档（回收站）4 项，可恢复

【需要留意的】
· 启用项里有 N 项来源未确认或含重复/杂质

资产数 ≠ 可用字典数：规则模板和已停用项都不参与执行。
```

每项资产带角色徽标（可执行 / 区间规则 / 模板·需先配置 / 派生数据 / 生成器产物 / 已停用 / 文件缺失 / 已归档·可恢复）。

### 详情页（六区块）

1. **这是什么**：Role 一句话解释；
2. **数据量**：条目数 / 去重数 / 大小；
3. **来源**：内置 / 导入 / 派生 / 生成器，含说明；
4. **质量**：quality + provenance + 具体原因（不是光一个「差」字）；
5. **与其它数据的关系**：真实内容比对输出（IDENTICAL/CONTAINED/HEAVY…）；
6. **详细诊断**：needsWarning 的具体条目。

### 操作语义（不再重叠）

| 操作 | 语义 | 影响 |
|---|---|---|
| 停用 | 用户主动排除 | 不参与执行；**不是**质量判定 |
| 启用 | 恢复可选 | 不自动进任何计划 |
| 归档 | 文件移回收站 | 可恢复；不删数据 |
| 恢复 | 文件回位 + ENABLED | 不自动进计划 |
| 删除 | 真删 | 详情页明示不可逆 |

---

## G. 修改记录

| 文件 | 改动 | 原因 |
|---|---|---|
| `audit/AssetRole.java` | **新增** 114 行 | Role 维度与 Lifecycle 正交（任务书三） |
| `audit/AssetDupes.java` | **新增** 192 行 | 五级重复关系，只报告不合并（任务书 2.2） |
| `DictActivity.java` | 重写 `showAssetHub()`（四段式）、新增 `showAssetDetail()` 六区块、`roleBadge()`、`dupeRelationsFor()` | 任务书六 |
| `audit/AssetSystem1988Test.java` | **新增** 62 项测试 | 任务书八验证 |
| `audit/DictAudit1981Test.java` | 4 条断言同步到新四段式契约 | 旧断言锁过期文案 |
| `build-version.properties` | 183→184，1.9.87→1.9.88 | 版本 |
| `README.md` / `README_EN.md` | 出包示例 184/1.9.88 | 门禁一致性 |
| `CHANGELOG.md` / `RELEASE.md` | 新版本条目 | 交付物 I |

**未动**：CrackEngine、SuccessRule、判定链、DictAdmission 判定标准、BuiltinDicts 数据本身。

---

## H. 验证报告

| 验证项 | 方式 | 结果 |
|---|---|---|
| 全库回归 | wpf-gate.sh（283 类） | **10890 通过 / 0 失败** |
| 1.9.88 专项 | AssetSystem1988Test | 62/62（Role 13 + Dupes 14 + 真实资产 21 + 不污染 9 + 隔离语义 5） |
| 配置不污染 | 临时 plan/queue 文件 + setLifecycle 后比对内容与 mtime | plan/queue 零改动 ✅ |
| 隔离持久化 | AssetStore 落盘重读 | 重载后 QUARANTINED 生效 ✅ |
| 恢复不进队 | AssetLifecycle.restore 源码扫描 | 无 plan/queue 写入 ✅ |
| 站点门禁 | check-site-links.py | 版本 1.9.88/184 全部一致 ✅ |
| 真实资产分类 | 16 项逐条断言 | 与盘点表一致 ✅ |
| Dupes 真机口径 | 07↔06 1662 条 MODERATE 复刻 | 判级与实测一致 ✅ |

**未验证（明确标注）**：真机 UI 实际显示效果（未安装 1.9.88）；
`dupeRelationsFor` 在真机上的耗时（16 项全量内容比对，首次打开详情页可能秒级，属已知成本）。

---

## I. 发布交付

- 版本：**1.9.88 (184)**，tag 计划 `v1.9.88`
- 分支：`fix/1.9.86-multidict-reliability`（延续 1.9.87 基线）
- 门禁：10890/0 全绿后出包
- 签名：同 1.9.87 证书（SHA-256 `af5524cd…`），可覆盖安装
- **按约定：不安装、不发 Release、不推远端 —— 待用户确认**
