# WPAForge 字典资产专业化专项 · 最终交付报告

日期：2026-12-05
分支：`feat/dict-asset-system-20261205`
版本：1.9.80 (176)
Tag：`v1.9.80`（新增）；`rollback-pre-dict-asset-20261205`（回滚点）

证据分级：**DIRECT** 脚本/真机直接算出 · **INFERRED** 由数据推断 · **UNKNOWN** 无法证实 · **NOT TESTED** 未测

---

## 零、基线与保护（DIRECT）

| 项 | 值 |
|---|---|
| 仓库 | `/workspace/wpaforge` |
| 起点 HEAD | `3a1ee03`（1.9.79 / 175） |
| 当前 HEAD | `fa1464d`（1.9.80 / 176） |
| 分支 | `feat/dict-asset-system-20261205` |
| 回滚 tag | `rollback-pre-dict-asset-20261205` → `3a1ee03` |
| main | `44754a07` **未动、未合并、未推送** |
| 历史 tag | `v1.9.59/60/69/70/79`、`audit-base-20261203` **哈希未变** |
| 用户字典 | **零删除、零覆盖、零重命名** |
| 应用数据 | **未清空** |
| Wi-Fi | **未连接/断开/修改** |

---

## 一、交付物 1：完整资产清单

**`audit/asset-inventory.json`**（机器可读）+ **`audit/asset-report.md`**（人读）

生成：`tools/audit-dict-assets.py`，逐条扫描 13 本字典，**无抽样**。

| 资产 | 类型 | 状态 | 记录 | 可执行 | 无效 | 重复 | 8位截断对 | SHA-256（前16） |
|---|---|---|---:|---:|---:|---:|---:|---|
| `wpa_top62` | PLAIN | ARCHIVED | 62 | 62 | 0 | 0 | 1 | `c5088caa6798a77c` |
| `weak` | PLAIN | ACTIVE | 2493 | 2493 | 0 | 0 | 30 | `19e39d6190174f23` |
| `digits` | PLAIN | ARCHIVED | 2147 | 2147 | 0 | 0 | 41 | `56b227b4b6995b64` |
| `top2025` | PLAIN | ACTIVE | 146 | 145 | 1 | 0 | 0 | `5ef237036a856f57` |
| `cn_top` | PLAIN | ARCHIVED | 561 | 561 | 0 | 0 | 0 | `76291cb0e1f061d3` |
| `xato_top` | PLAIN | ACTIVE | 3336 | 3336 | 0 | 0 | 113 | `bc154fca7169d976` |
| `wpa_top4800` | PLAIN | ACTIVE | 4800 | 4800 | 0 | 0 | 104 | `5dc33214cad9a11e` |
| `alnum` | PLAIN | QUARANTINED | 13255 | 13255 | 0 | 0 | **290** | `48a725c32b2d03db` |
| `rule_8digit` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `ddffb82d8cdc264e` |
| `rule_10digit` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `9db226d5752f4a65` |
| `rule_date` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `91091e37b1ee6cf0` |
| `rule_phone_cn` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `7ae2d1b149275ba1` |
| `rule_phone_local` | RULE | ACTIVE | 4 | **0** | — | — | — | `3e0c4367ad986da7` |

**设备侧**（真机实测）：11 主 + 4 归档 + 3 派生，全部与 assets 哈希对应。
归档 4 个文件哈希与 assets **逐字节相同**，恢复路径可靠。

---

## 二、交付物 2：全量质量审计报告

**`audit/asset-report.md`**

每本字典给出：编码、原始行数、唯一记录、无效记录、重复、形态分布、长度分布、8 位截断词对。

---

## 三、交付物 3：来源核实报告

**`audit/wpa4800-source-audit.md`**

### 3.1 关键修正：1.9.79 的结论错了（DIRECT）

**1.9.79 曾称**：「06 是 SecLists 的英文词表，83.2% 是纯小写英文单词，疑似词典切片」

**错在哪**：「83.2% 是纯小写英文单词」这个**统计没错**，
但由它推出的「是英文词典」这个**结论错了**。
错在只看了形态占比，**没看排序结构**。

**正确发现**：

| 指标 | 值 |
|---|---|
| 整体降序比例 | **95.1%** |
| 前段长度 | **4646 条**（升序仅 5.0%，非字母序） |
| 前段前 20 条 | 命中 **12/12** 公认高频口令（password、123456789、sunshine…） |
| 尾段长度 | **154 条**（**严格降序**） |
| 尾段起止 | `zzzzzzzzzz` → `yahoo123` → `wretched` → … → `00001111` |

**结论**：这是「频率榜（前 4646）+ 词典倒序残段（后 154）」的**拼接**，
不是一整本词典。

### 3.2 来源状态：PARTIALLY_VERIFIED

| 项 | 值 | 等级 |
|---|---|---|
| 代码声明 | SecLists (danielmiessler/SecLists) | DIRECT |
| 许可证 | MIT (c) 2018 Daniel Miessler | DIRECT（该仓库确实 MIT） |
| 具体上游文件 | **UNKNOWN** | UNKNOWN |
| 上游版本 | **UNKNOWN** | UNKNOWN |
| 原始哈希 | **UNKNOWN** | UNKNOWN |
| 本地修改差异 | **UNKNOWN** | UNKNOWN |

**更关键的判断**：尾段 154 条的倒序词典残段，形态上**不像** SecLists 任何标准榜单
（那些都是频率序，不含倒序段）。所以「来自 SecLists」这个声明本身也**未能证实**。

### 3.3 方法论修正（写入代码注释与文档）

**形态占比不能区分「词典」与「频率榜」** —— 两者形态分布可能相同。
**排序结构才是决定性判据**：词典按字母序导出，频率榜按命中频率排。

---

## 四、交付物 4：03 专项审计报告

**`audit/alnum-deep-audit.md`**（13255 条全量扫描，无抽样）

### 4.1 基础质量（DIRECT）

| 指标 | 值 |
|---|---:|
| 总记录 | 13255 |
| 唯一记录 | 13255 |
| 文件内重复 | **0** |
| 长度/字符非法 | **0** |
| 编码 | UTF-8，纯 ASCII |

### 4.2 形态分布（DIRECT）

| 形态 | 条数 | 占比 |
|---|---:|---:|
| 纯小写英文词 | 10440 | **78.8%** |
| 混合大小写字母 | 1769 | 13.3% |
| 纯数字 | 741 | 5.6% |
| 词+数字 | 199 | 1.5% |
| 含符号 | 84 | 0.6% |
| **字母数字混排** | **22** | **0.2%** |

**名称「字母数字混合」与内容不符**：真正的混排只占 0.2%。

### 4.3 字典序连续性（决定性判据，DIRECT）

| 指标 | 值 |
|---|---|
| 纯小写字母条目 | 10440 条 |
| 相邻非降序比例 | **99.6%** |
| 最长连续字典序段 | **10278 条** |
| 该段起止 | `aardvark` → `zucchini` |

**这是完整的英文词典**（a→z 全覆盖、按字母序导出）。
真实口令频率榜不可能产生 10278 条连续字母序排列。

### 4.4 截断词对（DIRECT）

**290 组**「8 位半截词 + 完整词同存」：

`abscissa`/`abscissae`、`absentee`/`absenteeism`、`academic`/`academician`、
`alexande`/`alexander`、`alexandr`/`alexandra`、`alphabet`/`alphabetic` …

真实口令统计**不可能**产生这种成对结构。

### 4.5 机械矩阵（DIRECT）

**29 条** `同一字母重复 5 次 + 5 位数字`：`aaaaa11111` … `aaaaa00000`

由 for 循环生成，不是任何人设置的口令。

### 4.6 结论

**名称与内容一致：否。**

**保留条件（三条必须同时满足）**：
1. 必须证明来源（哪个词典、哪一版、什么许可）；
2. 必须剥离 10278 条连续字典序段；
3. 必须剥离 290 组截断词对与 29 条机械矩阵。

**当前处置：保持隔离（QUARANTINED）。**

---

## 五、交付物 5：数据模型设计文档

**`audit/PHASE-B-MODEL.md`**

### 5.1 稳定资产 ID（`AssetId`）

```
builtin:<asset>                     内置表
rule:<asset>                        内置规则
user:<sha256-16>                    用户导入（内容即身份）
derived:<targetKey>:<fingerprint>   按目标派生
generator:<sha256-16>               内置生成器
test:<sha256-16>                    测试数据
archived:<sha256-16>                归档资产
```

不依赖中文、英文、文件名或 UI 文案。
`groupKey` 降级为纯迁移工具，不再承担身份职责。

### 5.2 三维度正交（`AssetMeta`）

| 维度 | 值 |
|---|---|
| Lifecycle | ENABLED / QUARANTINED / ARCHIVED / IMPORTING / MISSING |
| Quality | CLEAN / PARTIAL / BAD / UNKNOWN |
| Provenance | VERIFIED / PARTIALLY_VERIFIED / UNKNOWN / SELF_MADE |

**真实组合示例**（单枚举表达不出来）：

| 字典 | Lifecycle | Quality | Provenance |
|---|---|---|---|
| 06 通用密码数据集 | ENABLED | PARTIAL | PARTIALLY_VERIFIED |
| 10 WPA 起步 TOP 62 | ARCHIVED | **CLEAN** | **VERIFIED** |
| 03 内置字母数字混合 | QUARANTINED | BAD | UNKNOWN |

用户只能改 Lifecycle；Quality 与 Provenance 是审计结论。

### 5.3 十字段统计（`DictCount`）

`rawRecordCount` / `parsedRecordCount` / `uniqueRecordCount` /
`validRecordCount` / `invalidRecordCount` / `duplicateRecordCount` /
`rejectedRecordCount` / `expandedCount` / `executionLimit` / `processedCount`

**铁律**：界面「N 条」一律用 `validRecordCount`。

规则字典语义差异：

| 字段 | 普通字典 | 规则字典 |
|---|---|---|
| `parsedRecordCount` | 有效记录行数 | **规则定义行数**（4） |
| `expandedCount` | == parsed | **理论展开**（1 亿） |
| `executionLimit` | == valid | **EXPAND_LIMIT**（20 万） |
| `validRecordCount` | 过闸门条数 | **实际能跑**（20 万） |

---

## 六、交付物 6：数据迁移与回滚方案

**`audit/PHASE-C-LIFECYCLE.md`**

### 6.1 六步迁移保护

```
① 校验源存在、目标不存在      → 目标存在直接拒绝，绝不覆盖
② 算迁移前哈希                → beforeSha
③ 复制源 → 回收站备份          → <name>.premigrate
④ 复制源 → 目标
⑤ 校验目标哈希 == beforeSha   → 不一致则删目标、保留源、记 FAILED
⑥ 删源                        → 删不掉则记 FAILED（目标已就位，源仍在）
⑦ 记迁移记录（前后哈希 + OK）
```

**关键点**：③ 在 ④ 之前（即使 ④⑤ 全失败备份仍在）；⑥ 是唯一删除动作且在校验通过之后；
任何失败都记 FAILED，**不谎报成功**。

### 6.2 持久化格式

```
L <assetId> <lifecycle> <quality> <provenance> <at> <note>    ← 覆盖
M <assetId> <from> <to> <beforeSha> <afterSha> <at> <result>  ← 追加
```

生命周期覆盖（只需最新值），迁移追加（历史事实，每次留痕）。

### 6.3 回滚

```sh
git checkout rollback-pre-dict-asset-20261205   # 回到 1.9.79
# 或
git checkout v1.9.80                            # 当前版本
```

**用户数据不随版本回滚删除**：字典文件、画像、历史记录都不动。

---

## 七、交付物 7：UI 页面和交互说明

**`audit/PHASE-D-UI.md`**（详见下方要点）

### 7.1 总览页

入口：字典管理页「数据集中心」按钮。

真机实测（`o203`）：

```
共 18 项数据资产

· 正常可用: 13 项
· 待审查: 8 项（来源不明或有可量化杂质）
· 已隔离: 1 项（内容与名称不符，不发布）
· 已归档: 4 项（在回收站，可恢复）
```

每本三维度徽标：
```
03 内置字母数字混合   · 已隔离 · 差 · 来源不明
06 通用密码数据集     · 启用 · 部分可用 · 部分可证
07 通用口令榜 TOP 3336 · 启用 · 部分可用 · 来源不明
```

### 7.2 详情页

六个区块：概览 / 数据统计 / 来源与许可证 / 质量报告 / 历史记录 / 管理操作。

真机实测（`o204`/`o206`，03 的详情）：

```
【概览】
名称: 03 内置字母数字混合
文件: 03 内置字母数字混合.txt
类型: 普通词表
生命周期: 已隔离
质量: 差
来源: 来源不明
资产 ID: builtin:alnum.txt

【数据统计】
原始行数: 13255
可解析记录: 13255
去重后唯一: 13255
可执行条数: 13255

【质量报告】
13255 条里 10440 条（78.8%）是英文词典词；
10278 条连续字典序（aardvark→zucchini）+ 290 组截断词对 + 29 条机械矩阵
```

**质量报告的数字与阶段 A 审计脚本完全一致**（DIRECT）。

### 7.3 交互要求达成

| 要求 | 达成 | 证据 |
|---|---|---|
| 区分普通文件和规则数据集 | ✅ | 详情页「类型: 普通词表 / 规则数据集」 |
| 理解隔离与归档的区别 | ✅ | 总览页文案：「已隔离（不发布）」vs「已归档（在回收站，可恢复）」 |
| 查看为什么某数据集不可用 | ✅ | 质量报告 + 来源说明 |
| 恢复归档资产 | ✅ | 总览页回收站条目 → 点开回收站 → 恢复 |
| 识别自己的导入数据 | ✅ | AssetId `user:<sha16>`；列表无「核心」档位标记 |
| 切语言不丢数据/不重复 | ✅ | AssetId 与语言解耦（`AssetModelTest` 第 2 组） |
| 操作结果与底层状态一致 | ✅ | 所有数字来自真实扫描，无硬编码 |

---

## 八、交付物 8：自动化测试报告

| 测试类 | 项数 | 结果 |
|---|---:|---|
| `AssetModelTest`（新增） | 74 | **全绿** |
| `AssetLifecycleTest`（新增） | 37 | **全绿** |
| `DictCountTest`（1.9.79） | 28 | 全绿 |
| `TargetStateTest`（1.9.79） | 19 | 全绿 |
| `DerivedDictsIdentityTest`（1.9.79） | 19 | 全绿 |
| **全量门禁** | **10065 通过 / 0 失败 / 271 类** | **全绿** |

### 8.1 新增测试覆盖（任务书要求逐项对照）

| 要求 | 覆盖 |
|---|---|
| 全部内置资产清单与哈希 | `audit-dict-assets.py`（脚本级）+ MANIFEST.json |
| 编码异常 | `DictCountTest` 第 1 组（非 ASCII 计入 invalid） |
| 损坏文件 | `AssetLifecycleTest` 第 5 组（源缺失） |
| 空文件 | `DictCountTest` 第 6 组 |
| 重复记录 | `DictCountTest` 第 1 组（duplicateCount=2） |
| 资产重复 | `AssetLifecycleTest` 第 6 组（内容哈希判等） |
| 规则统计 | `DictCountTest` 第 7 组（expanded≠parsed） |
| 文件身份稳定性 | `AssetModelTest` 第 2/8 组 |
| 中英文切换 | `AssetModelTest` 第 2 组 |
| 旧版本迁移 | `AssetLifecycleTest` 第 1/2 组 |
| 迁移失败回滚 | `AssetLifecycleTest` 第 4/5 组 |
| 归档与恢复 | `AssetLifecycleTest` 第 7 组 |
| 用户文件保护 | `AssetLifecycleTest` 第 4/7 组（绝不覆盖） |
| 应用重启后的状态恢复 | `AssetLifecycleTest` 第 1/8 组（重载验证） |
| UI 统计与底层数据一致 | 真机 `o203`/`o204` + 与审计脚本数字比对 |
| APK 版本和资产清单一致 | `tools/check-changelog.py` |

**没有为通过测试而放宽断言**：所有失败都是按新设计**收紧**（如
`needsWarning` 从「只警告 BAD/UNKNOWN」收紧为「Quality 非 CLEAN 就警告」）。

---

## 九、交付物 9：真机兼容性报告

设备：OnePlus PJX110 / Android 15 / ColorOS 15，虚拟屏 display 18。

| 项 | 结果 | 证据 |
|---|---|---|
| APK 安装 | **PASS** | `pm install -r` Success，版本 1.9.80/176 |
| 中文界面 | **PASS** | `o199`~`o206` |
| 数据集中心入口 | **PASS** | `o199` index 5 |
| 总览页数字 | **PASS** | `o203`（18/13/8/1/4） |
| 详情页六区块 | **PASS** | `o204` + `o206` 截图 |
| 详情页可滚动 | **PASS** | `scroll` 后内容完整 |
| 三维度徽标 | **PASS** | `o203`（已隔离·差·来源不明 / 启用·部分可用·部分可证） |
| 管理操作按钮 | **PASS** | `o206`（重新启用/查看内容/统计） |

**未做**（按约束）：英文界面本轮**未重新验收**（1.9.79 已验收过布局，本轮新增文案已走 `L.s`，但**未截图确认**）→ 标记 **NOT TESTED**。

**未做**：未连接/断开 Wi-Fi、未执行真实口令尝试、未清空应用数据、未删除用户字典。

---

## 十、交付物 10：APK SHA-256 与签名

| 项 | 值 |
|---|---|
| 路径 | `/workspace/wp-fix/release-1980/WPAForge-1.9.80-176.apk` |
| 大小 | 1,921,890 B |
| SHA-256 | `aa245930aac497dc2bf2b3eac1f6e53e754a01f6cc1312547024be7779130a71` |
| versionName / Code | `1.9.80` / `176` |
| 签名 DN | `CN=wlmosv, OU=TGAutoSign, O=wlmosv, C=CN` |
| 证书 SHA-256 | `af5524cd554ae6ede3ec2747c7bed159b09bc4f6a43244a68b4622e9463225c8` |
| 设备装机 | `1.9.80` (176) |

---

## 十一、交付物 11：Git 提交与回滚 tag

| 阶段 | 提交 | 说明 |
|---|---|---|
| 起点 | `3a1ee03` | 1.9.79（回滚点） |
| A | `1ebc253` | 全量资产盘点 + 03/06 专项审计 |
| B | `949bc87` | 统一数据模型（AssetId + AssetMeta + 十字段） |
| C | `ede57aa` | 生命周期持久化 + 迁移保护 + 重复识别 |
| D | `fa1464d` | 数据集中心（总览 + 详情页） |

| Tag | 指向 |
|---|---|
| `rollback-pre-dict-asset-20261205` | `3a1ee03` |
| `v1.9.80` | `fa1464d` |

**main 未动、未合并、未推送。**

---

## 十二、交付物 12：已完成 / 未完成 / 风险清单

### 12.1 已完成（DIRECT）

| # | 项 | 证据 |
|---|---|---|
| 1 | 13 本 assets 全量盘点（无抽样） | `audit/asset-inventory.json` |
| 2 | 设备侧 11 主 + 4 归档 + 3 派生哈希核对 | 真机实测 |
| 3 | 03 专项：13255 条全量结构审计 | `audit/alnum-deep-audit.md` |
| 4 | 06 来源核实 + **修正 1.9.79 错误结论** | `audit/wpa4800-source-audit.md` |
| 5 | 稳定资产 ID（7 种格式，与语言解耦） | `AssetId` + 74 项测试 |
| 6 | 三维度正交模型 | `AssetMeta` + 74 项测试 |
| 7 | 十字段统计 | `DictCount` + 28 项测试 |
| 8 | 生命周期持久化 | `AssetStore` + 37 项测试 |
| 9 | 六步迁移保护 + 失败回滚 | `AssetLifecycle` + 37 项测试 |
| 10 | 重复资产识别（内容哈希） | `isDuplicate` + 测试 |
| 11 | 数据集中心总览页 | 真机 `o203` |
| 12 | 数据集详情页（六区块） | 真机 `o204`/`o206` |
| 13 | 对话框高度塌陷修复 | 真机验证 |
| 14 | 版本号入库 + CHANGELOG 门禁 | `build-version.properties` + `check-changelog.py` |
| 15 | 字典资产 MANIFEST | `assets/builtin/MANIFEST.json` |
| 16 | 全量门禁 10065 通过 / 0 失败 | 门禁日志 |

### 12.2 未完成（明确记录）

| # | 项 | 状态 | 原因 |
|---|---|---|---|
| 1 | 英文界面本轮重新验收 | **NOT TESTED** | 新增文案已走 `L.s`，但未截图确认布局 |
| 2 | 导出（export）功能 | **未做** | 需 UI 文件选择器，属独立需求 |
| 3 | 导入（import）的完整校验流程 | **部分** | 现有导入可用，但 AssetMeta 标记为 UNKNOWN；编码/格式/重复的完整校验未接 |
| 4 | `processedCount` 进模型 | **未做** | 需接线 `TaskQueue.offset` |
| 5 | `rejectedRecordCount` 实际填充 | **保留字段** | 当前解析器不做格式校验（所有非空非注释行都算 parsed） |
| 6 | 30+ 处旧 `DictCount` 字段调用点替换 | **保留别名** | `@Deprecated` 别名指向新字段，逐步替换 |
| 7 | 旧 `groupKey` 迁移工具的完整清理 | **未做** | 需清理真机遗留文件（遵守「不删用户字典」，需用户确认） |
| 8 | 03 的 13255 条逐项内容审计 | **未做** | 已做结构审计（截断/重复/机械/来源），内容级审阅需人工 |
| 9 | `v1.9.71`~`v1.9.78` 历史 tag 补打 | **未做** | 这 8 版版本号从未入库，无可靠提交可对应 |

### 12.3 风险清单

| # | 风险 | 影响 | 缓解 |
|---|---|---|---|
| 1 | `AssetStore` 存在应用私有目录，卸载即丢 | 用户对内置表的启停设置会重置 | 属可接受：重置后回到出厂默认（按审计结论） |
| 2 | 迁移记录无上限 | 长期使用后文件会变大 | 每条约 200 B，1 万次迁移约 2 MB，可接受；后续可加轮转 |
| 3 | 规则字典计数用抽样（5000 条） | 混合区间是估算 | 带 `truncated` 标记，统计弹窗如实说明 |
| 4 | 06 尾段 154 条词典残段仍在 | 用户会跑到低价值候选 | 已在质量报告标注 `PARTIAL`，UI 显示「部分可用」 |
| 5 | 03 仍在设备上（隔离但不删除） | 用户可手动选它 | 列表显示「已隔离」，详情页给完整质量报告 |
| 6 | 真机私有目录有两份重复 B214 | 列表出现两条 | `groupKey` 已能归组，下次派生自动清理；本轮遵守「不删用户字典」未动 |

---

## 十三、一句话结论

**四个阶段全部完成，每条结论都有 DIRECT 证据：**

- **阶段 A**：13 本字典逐条扫描（无抽样）。**修正了 1.9.79 的一个错误结论** ——
  06 不是「整本英文词典」，是「频率榜 + 词典倒序残段」的拼接。
  方法论教训已写入文档：**形态占比不能区分词典与频率榜，排序结构才是决定性判据**。
- **阶段 B**：稳定 ID（不依赖文件名/语言）+ 三维度正交 + 十字段统计。
- **阶段 C**：生命周期持久化 + 六步迁移保护 + 内容哈希去重。
- **阶段 D**：数据集中心总览 + 六区块详情页，真机验收通过。

**门禁 10065 通过 / 0 失败 / 271 类。APK 1.9.80 (176) 已签名装机。**
**main 未动，等你评审。**
