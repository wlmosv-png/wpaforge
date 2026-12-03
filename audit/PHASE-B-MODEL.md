# 阶段 B：统一数据模型设计

日期：2026-12-05
分支：`feat/dict-asset-system-20261205`

---

## 一、问题陈述

1.9.79 的数据模型有三个结构性缺陷：

### 1.1 身份不稳定

| 现有"身份" | 稳定性问题 |
|---|---|
| `BuiltinDicts.Item.asset` | 只对内置有效 |
| `DictStore.Entry.name`（文件名） | 用户改名就变 |
| `sha256` | 内容一改就变 |
| `DerivedDicts.groupKey` | 迁移层，随语言/前缀格式变 |

**后果**：用户导入一本词表、后来改了个名，系统认为是两本不同字典。
这正是「派生文件双份堆积」的同类问题 —— 身份不可靠，去重就不可能可靠。

### 1.2 一个枚举装三件事

`BuiltinDicts.Status` 只有三个值，却要同时表达：

```
ACTIVE      → 能用 + 内容可信 + 来源清楚
QUARANTINED → 不发布 + 内容有问题
ARCHIVED    → 停用 + 进回收站
```

**真实组合表达不出来**：

| 字典 | 生命周期 | 质量 | 来源 |
|---|---|---|---|
| 06 通用密码数据集 | 启用 | 部分可用（154 条残段） | 部分可证（MIT 可证，文件不可证） |
| 10 WPA 起步 TOP 62 | 归档 | **干净** | **可证** |
| 03 内置字母数字混合 | 隔离 | 差 | 不明 |

10 是「内容干净、来源可证，但零增量所以归档」——
单个枚举无法表达「它其实质量没问题」。

### 1.3 统计字段混用

旧 `DictCount` 五个字段里，「记录行数」「解析数」「唯一数」被压成一个 `recordCount`。
于是「文件有多少行」和「有多少条能解析」分不开。

---

## 二、设计方案

### 2.1 稳定资产 ID（`AssetId`）

**核心原则：不依赖中文、英文、文件名或 UI 文案。**

```
builtin:<asset>                     内置表（随包，asset 名稳定）
rule:<asset>                        内置规则（同上）
user:<sha256-16>                    用户导入（内容即身份）
derived:<targetKey>:<fingerprint>   按目标派生（目标+线索指纹）
generator:<sha256-16>               内置生成器产物
test:<sha256-16>                    测试合成数据
archived:<sha256-16>                归档资产
```

**为什么 user 用内容哈希**：
用户可能把同一份词表复制两份放在不同目录。用内容哈希，两份会被认成
**同一资产** —— 这正是去重的基础。文件名只是显示属性。

**为什么 derived 不用内容哈希**：
派生结果是「目标 + 线索」的确定函数。用户改了线索重新派生会得到不同内容，
那时应当视为**新资产**。用 `targetKey + fingerprint` 表达
「同一目标、同一线索 → 同一资产」，换线索 → 换 ID，符合直觉。

**迁移层定位**：`DerivedDicts.groupKey` 降级为**纯迁移工具**，
只用于清理历史遗留文件，不再承担身份职责（任务书明确要求）。

### 2.2 三维度正交（`AssetMeta`）

```
Lifecycle（生命周期）  ENABLED / QUARANTINED / ARCHIVED / IMPORTING / MISSING
Quality（数据质量）    CLEAN / PARTIAL / BAD / UNKNOWN
Provenance（来源可信度）VERIFIED / PARTIALLY_VERIFIED / UNKNOWN / SELF_MADE
```

**关键约束**：
- 用户**只能改 Lifecycle**（启用/停用/归档/恢复）；
- Quality 与 Provenance 是**审计结论**，只能由审计流程更新。

**判定依据**（全部来自阶段 A 的 DIRECT 证据）：

| 字典 | Lifecycle | Quality | Provenance |
|---|---|---|---|
| 01 内置弱口令常用 | ENABLED | PARTIAL（30 组截断词） | UNKNOWN |
| 02 内置纯数字弱口令 | ARCHIVED | **BAD**（0.9% 是数字） | UNKNOWN |
| 03 内置字母数字混合 | QUARANTINED | **BAD**（78.8% 词典） | UNKNOWN |
| 06 通用密码数据集 | ENABLED | **PARTIAL**（154 条残段） | **PARTIALLY_VERIFIED** |
| 07 通用口令榜 TOP 3336 | ENABLED | PARTIAL（113 组截断词） | UNKNOWN |
| 08 年度高频 TOP 146 | ENABLED | CLEAN（1 条被闸门拦） | UNKNOWN |
| 09 中文高频口令 | ARCHIVED | PARTIAL（头部重复） | UNKNOWN |
| 10 WPA 起步 TOP 62 | ARCHIVED | **CLEAN** | **VERIFIED** |
| 90~94 规则 | ENABLED | CLEAN | SELF_MADE |

**「needsWarning」收紧**：只要 Quality 不是 CLEAN 或 Provenance 是 UNKNOWN 就提示。
理由：PARTIAL 意味着有可量化杂质（如 06 的 154 条残段），
用户有权在选之前知道，而不是跑了才发现。

### 2.3 十字段统计（`DictCount` 扩展）

| 字段 | 定义 | 计算位置 | 更新时机 |
|---|---|---|---|
| `rawRecordCount` | 原始行数（含空行与注释） | `DictCount.ofPlain/ofRule` | 扫描时 |
| `parsedRecordCount` | 能解析成记录的条数 | 同上（跳过空行/#） | 扫描时 |
| `uniqueRecordCount` | 解析后去重条数 | 同上（LinkedHashSet） | 扫描时 |
| `validRecordCount` | 过闸门后可执行 | 同上（长度 8-63 + ASCII） | 扫描时 |
| `invalidRecordCount` | 被闸门拒掉 | 同上 | 扫描时 |
| `duplicateRecordCount` | 文件内重复 | `parsed - invalid - valid` | 扫描时 |
| `rejectedRecordCount` | 解析阶段丢弃 | 当前恒 0（保留字段） | — |
| `expandedCount` | 规则理论展开 | `rule.estimateCount()` | 扫描时 |
| `executionLimit` | 单次处理上限 | `EXPAND_LIMIT` 常量 | 编译期 |
| `processedCount` | 本次任务实际处理到第几条 | `TaskQueue.offset` | 运行期 |

**规则字典 vs 普通字典的语义差异**：

| 字段 | 普通字典 | 规则字典 |
|---|---|---|
| `rawRecordCount` | 文件总行数 | 文件总行数 |
| `parsedRecordCount` | 有效记录行数 | **规则定义行数**（4 行） |
| `expandedCount` | == parsedRecordCount | **理论展开**（1 亿） |
| `executionLimit` | == validRecordCount | **EXPAND_LIMIT**（20 万） |
| `validRecordCount` | 过闸门条数 | **实际能跑条数**（20 万） |

**铁律**：界面显示「N 条」**一律用 `validRecordCount`**。
其他数字只在统计详情页出现，且必须带标签。

### 2.4 兼容策略

`DictCount` 保留四个 `@Deprecated` 别名：
- `recordCount` → `parsedRecordCount`
- `validCount` → `validRecordCount`
- `invalidCount` → `invalidRecordCount`
- `duplicateCount` → `duplicateRecordCount`

**为什么保留**：30+ 处调用点，一次全改风险大于收益。
别名指向新字段，语义一致，不会漂移。后续逐步替换。

---

## 三、验证

`AssetModelTest`（74 项全绿）：

| 组 | 覆盖 |
|---|---|
| 1 | AssetId 七种格式 + sameAsset |
| 2 | 与语言解耦（切中英文 ID 不变） |
| 3 | parse 往返（7 种格式 + 垃圾输入） |
| 4 | 三维度正交（4 种真实组合） |
| 5 | BuiltinDicts 映射正确（02/03/06/10/90） |
| 6 | 普通字典十字段语义（raw≥parsed≥unique≥valid） |
| 7 | 规则字典十字段语义（expanded≠parsed） |
| 8 | Entry 挂 AssetId/AssetMeta + 内容变 ID 变 |

---

## 四、未做（明确记录）

| # | 项 | 原因 |
|---|---|---|
| 1 | `AssetMeta` 持久化 | 当前按 `BuiltinDicts` 静态映射，用户导入的质量/来源仍是 UNKNOWN。持久化需阶段 C 的生命周期存储 |
| 2 | `processedCount` 进模型 | 目前在 `TaskQueue.offset`，需阶段 C 接线 |
| 3 | `rejectedRecordCount` 实际填充 | 当前解析器不做格式校验（所有非空非注释行都算 parsed），字段保留供未来 |
| 4 | 30+ 处旧字段调用点替换 | 保留 deprecated 别名，逐步替换 |

---

## 五、下一步（阶段 C）

1. 生命周期操作（启用/停用/归档/恢复/导入/导出/迁移）
2. `AssetMeta` 持久化（用户导入的质量/来源可记录）
3. 迁移的记录与回滚（前后哈希 + 迁移日志）
4. 重复资产识别（按 AssetId 去重）
