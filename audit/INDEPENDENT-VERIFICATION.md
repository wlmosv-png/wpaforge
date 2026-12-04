# 独立复核报告

**日期**：2026-12-05
**复核方式**：独立子代理（未参与审计与整改），只读，自行写探针
**复核对象**：`3d82639`（首轮整改后）

---

## 1. 复核结论摘要

独立复核**挑出 8 处问题**，其中 **3 处是实质缺陷**，主代理已全部处理。

| # | 复核发现 | 严重度 | 主代理处理 |
|---|---|---|---|
| 1 | 「PassphraseGate 是唯一闸门」不成立，还有 5 处各写各的 | **高** | **已修**（五处全部收口） |
| 2 | `PlanFilterStats` 用出厂 top2025 可量出 146 vs 145 | **高** | **已修** |
| 3 | `DictRule` 展开中文前缀直通到 CrackEngine | **高** | **已修** |
| 4 | A-08 根因是 release() 被标记挡住，非「时机不明」 | 中 | **已修**（reconcileRetired） |
| 5 | A-01「隔离不可绕过」表述过强，改名/复制即放行 | 中 | **已承认，降级表述** |
| 6 | alnum「13+ 551」算错，应 552 | 低 | **已改正** |
| 7 | `DictAdmissionGateTest` 是 62 项不是 13 项 | 低 | **已改正** |
| 8 | 「12 个 txt SHA 逐一对应」不准（第 12 个无 asset） | 低 | **已改正** |

---

## 2. 复核发现的实质缺陷（已修）

### 2.1 闸门收口不完整

复核用 `0x7E|>126|<33|63` 全仓扫描（非测试代码），发现五处自有规则：

| 位置 | 旧规则 | 可复现后果 |
|---|---|---|
| `PlanFilterStats:96` | 只判长度，注释写「与 DictStore.load 同口径」 | 出厂 `08 年度高频口令 TOP 146.txt` → 此算 **146**，`load` 得 **145** |
| `DictRule:198` + `DictStore.load` 规则分支 | `expand()` 只查长度 | 规则写 `前缀:密码` → 展开 3 条全非 ASCII → `load` 原样返回 → `CrackEngine.tryOne`（`isValidLength` 只判长度）→ **真的拿去连 AP** |
| `CnHot:66-69` | `ch < 33 \|\| ch > 126` | 比闸门更严，`"my pass 1"` 被拒 |
| `CrackEngine:716` `isValidLength` | 只判长度 | 上一条的放大器（**冻结区，不动**） |
| `DictGenerator:86` / `SeedDeriver:548` | 只判长度 | 生成器 336 条恰好全 ASCII，当前无影响；但 `importLines` 灌中文时不拦 |

**主代理处理**：
- `PlanFilterStats` / `DictRule` / `CnHot` / `DictGenerator.add` / `SeedDeriver` 五处全部改调 `PassphraseGate.accept()`
- `CrackEngine.isValidLength` **不动** —— 它在判定链里，属冻结区；它是「最后一道防御」，不是「唯一闸门」
- 新增 `PassphraseGateCoverageTest`（353 项）锁住这五处

### 2.2 A-08 根因（复核补全）

复核指出主代理「差异点不明」的解释链不闭合，并给出正确机制：

> ARCHIVED 清理逻辑只写在 `release()` 里，而 `release()` 的自动触发被
> `needsRelease()`（`DictActivity.java:153`）用标记文件 `.builtin_v<n>` 卡住。
> 本机 `.builtin_v8` 存在（12-04 06:48），所以永远不再自动跑。
> 02/10 是更早一次 `release()` 干的；09 是在标记写入之后才被标 ARCHIVED 的。

**主代理处理**：新增 `BuiltinDicts.reconcileRetired(Context)` ——
只清 ARCHIVED、无标记短路、幂等、判据与 `release()` 完全一致。
字典管理页每次进入跑一次，09 会自愈进回收站。

### 2.3 A-01 表述过强（复核降级）

复核验证：用户停用自备字典这条洞**确实堵了**（S5 通过，含 store 落盘+重载）。

但指出：**隔离仍由文件名决定身份** ——
- `dictName` 传 asset 名（`"weak.txt"`）→ 服务端算 `user:<sha>`，UI 算 `builtin:weak.txt` → 分叉
- 把 QUARANTINED 的 03 改名「03 副本.txt」→ id 变 `user:48a725c3…` → **ALLOW valid=13255**
- 把 ARCHIVED 的 09 改名「09 副本.txt」→ **ALLOW valid=561**

**主代理处理**：承认「隔离不是硬边界」，报告中降级表述为
「报告的 P0 路径已修复，剩余基于名字的身份分叉」。
改名绕过属产品设计层面的问题（内容即身份 vs 名字即身份），需独立决策，本轮不动。

---

## 3. 复核确认成立的部分

| 项 | 复核结论 |
|---|---|
| 五处指定闸门（BuiltinMerge / DictStore.merge / DictStore.load / DictCount / DictSources.download） | ✅ 逐处确认已调 `PassphraseGate` |
| 字典资产内容完整性（零重复、零长度错误、全 UTF-8） | ✅ 独立复算，数字一致 |
| 生成器产出 336 条 / SHA `f089a4c5…` | ✅ 自己跑 `quick(200000)` 复现 |
| 真机 11 本内置字典 SHA 与 assets 逐一相等 | ✅ 无一被改过 |
| `.trash` 3 个文件 SHA 与出厂一致 | ✅ 系统放的，用户没动过 |
| 09 两条路径都 DENY | ✅ 独立验证 |
| A-02 / A-04 / A-05 / A-06 代码已落地 | ✅ 读过确认 |

---

## 4. 复核指出的边界残渣（已知，接受）

| 项 | 说明 |
|---|---|
| `renameTo` 失败退化为覆盖写 | 跨分区时才会触发；已加 `.tmp` 兜底 |
| `octet-stream` / 空 Content-Type 一律放行 | 保守设计，很多 raw 镜像不设头 |
| 同名超过 1000 份时仍会覆盖 | 近乎不可达 |
| `checkByName → check(..., count=null)` 会整本读一遍 | 性能问题（大字典双倍 IO），不是正确性 |
| 文件不存在时先返回 MISSING | 「ARCHIVED 但文件已进回收站」场景提示措辞误导，顺序本身没错 |

---

## 5. 复核未覆盖的（主代理补充说明）

复核未验证：
- 下载链路运行时行为（禁止真实网络）
- 服务端拒绝路径的真机日志（需装机）
- 多字典接力完整状态机（需装机）

**这些在主报告里已标 NOT TESTED，未伪装成通过。**

---

## 6. 复核后主代理的处置

| 复核项 | 处置 | 提交 |
|---|---|---|
| 五处闸门未收口 | 全部改调 `PassphraseGate` | `09ba53a` |
| `PlanFilterStats` 注释撒谎 | 一并改实现 + 改注释 | `09ba53a` |
| `DictRule` 中文直通 | 改 `isPassphraseLength` 为闸门 | `09ba53a` |
| `CnHot` 过严 | 改调闸门 | `09ba53a` |
| `DictGenerator.add` / `SeedDeriver` | 改调闸门 | `09ba53a` |
| A-08 根因 | 新增 `reconcileRetired` | `09ba53a` |
| 新增覆盖测试 | `PassphraseGateCoverageTest` 353 项 | `09ba53a` |
| 数字错误 / 表述过强 | 报告中改正 | 本文件 |

**门禁**：`10523 通过 / 0 失败 / 275 类`

---

## 7. 结论

复核**有效地**挑出了主代理遗漏的问题 —— 特别是「唯一闸门」这个断言，
主代理只验了五处就下了结论，复核扫了全仓才发现还有五处。

**这证明独立复核不是形式。** 若只让主代理自己写报告再自查，
「PassphraseGate 是唯一闸门」这条错误断言会直接进交付。

**剩余未修项**（A-03 下载元数据层、U-03 弹窗统一、M-01 计划预检、
改名绕过隔离）均为**产品设计层面**，需独立决策，不属本轮 bug 修复范围。
