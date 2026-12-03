# 阶段 A：字典资产全量盘点报告

日期：2026-12-05
分支：`feat/dict-asset-system-20261205`
起点：`3a1ee03`（1.9.79 / 175）
回滚 tag：`rollback-pre-dict-asset-20261205`

证据分级：**DIRECT** = 脚本直接算出 · **INFERRED** = 由数据推断 · **UNKNOWN** = 无法证实

生成工具（全部可复现，同输入同输出）：
- `tools/audit-dict-assets.py` → `audit/asset-inventory.json` + `audit/asset-report.md`
- `tools/audit-alnum-deep.py` → `audit/alnum-deep-audit.json` + `.md`
- `tools/audit-wpa4800-source.py` → `audit/wpa4800-source-audit.json` + `.md`

---

## 零、执行前保护核实（DIRECT）

| 项 | 值 |
|---|---|
| 仓库 | `/workspace/wpaforge` |
| 远端 | `https://github.com/wlmosv-png/wpaforge.git` |
| 起点 HEAD | `3a1ee03eacd76f959ecd97507ef9a393bf58cc0b` |
| 起点 tag | `v1.9.79`（annotated → `3a1ee03`） |
| 起点 APK | SHA-256 `8ea5692ad9271f1fe9776d12a992309ccaaa5a6716b7dafefd72ad30f1968738` |
| 证书 | `CN=wlmosv, OU=TGAutoSign, O=wlmosv, C=CN` / `af5524cd…25c8` |
| main | `44754a077ddf556a562d9a2841db080775390016` **未动、未合并、未推送** |
| 历史 tag | `v1.9.59/60/69/70`、`audit-base-20261203` **哈希未变** |
| 新分支 | `feat/dict-asset-system-20261205` |
| 回滚 tag | `rollback-pre-dict-asset-20261205` → `3a1ee03` |
| 用户字典备份 | `/workspace/wp-fix/backup/`（17 个文件，含哈希） |
| 用户数据备份 | `/workspace/wp-fix/userdata/`（profile / queue / history / dictplan / prefs） |

**本轮未删除、未覆盖、未重命名任何用户字典。未清空应用数据。**

---

## 一、全量资产清单（DIRECT）

### 1.1 assets 侧（13 本字典，全量扫描）

| 资产 | 类型 | 状态 | 记录 | 可执行 | 无效 | 重复 | 8位截断对 | SHA-256（前16） |
|---|---|---|---:|---:|---:|---:|---:|---|
| `wpa_top62.txt` | PLAIN | ARCHIVED | 62 | 62 | 0 | 0 | 1 | `c5088caa6798a77c` |
| `weak.txt` | PLAIN | ACTIVE | 2493 | 2493 | 0 | 0 | 30 | `19e39d6190174f23` |
| `digits.txt` | PLAIN | ARCHIVED | 2147 | 2147 | 0 | 0 | 41 | `56b227b4b6995b64` |
| `top2025.txt` | PLAIN | ACTIVE | 146 | 145 | 1 | 0 | 0 | `5ef237036a856f57` |
| `cn_top.txt` | PLAIN | ARCHIVED | 561 | 561 | 0 | 0 | 0 | `76291cb0e1f061d3` |
| `xato_top.txt` | PLAIN | ACTIVE | 3336 | 3336 | 0 | 0 | 113 | `bc154fca7169d976` |
| `wpa_top4800.txt` | PLAIN | ACTIVE | 4800 | 4800 | 0 | 0 | 104 | `5dc33214cad9a11e` |
| `alnum.txt` | PLAIN | QUARANTINED | 13255 | 13255 | 0 | 0 | **290** | `48a725c32b2d03db` |
| `rule_8digit.txt` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `ddffb82d8cdc264e` |
| `rule_10digit.txt` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `9db226d5752f4a65` |
| `rule_date.txt` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `91091e37b1ee6cf0` |
| `rule_phone_cn.txt` | RULE | ACTIVE | 4 | 200,000 | — | — | — | `7ae2d1b149275ba1` |
| `rule_phone_local.txt` | RULE | ACTIVE | 4 | **0** | — | — | — | `3e0c4367ad986da7` |

### 1.2 设备侧（真机实测，DIRECT）

**主目录** `/sdcard/Download/WPAForge-dict/`（11 个 .txt）

| 文件 | SHA-256（前16） | 与 assets 对应 |
|---|---|---|
| `01 内置弱口令常用.txt` | `19e39d6190174f23` | = `weak.txt` ✓ |
| `03 内置字母数字混合.txt` | `48a725c32b2d03db` | = `alnum.txt` ✓ |
| `06 通用密码数据集.txt` | `5dc33214cad9a11e` | = `wpa_top4800.txt` ✓ |
| `07 通用口令榜 TOP 3336.txt` | `bc154fca7169d976` | = `xato_top.txt` ✓ |
| `08 年度高频口令 TOP 146.txt` | `5ef237036a856f57` | = `top2025.txt` ✓ |
| `90~94 规则字典` | 见上表 | ✓ 全部一致 |
| `内置生成器.txt` | `f089a4c5170c7492` | 派生产物（336 条） |

**回收站** `/sdcard/Download/WPAForge-dict/.trash/`（4 个文件）

| 文件 | SHA-256 | 与 assets | 恢复路径 |
|---|---|---|---|
| `02 内置纯数字弱口令.txt` | `56b227b4b6995b64` | = `digits.txt` ✓ | 回收站 → 恢复 |
| `06 WPA 专用 TOP 4800.txt` | `5dc33214cad9a11e` | = `wpa_top4800.txt` ✓ | 回收站 → 恢复（旧名） |
| `09 中文高频口令.txt` | `76291cb0e1f061d3` | = `cn_top.txt` ✓ | 回收站 → 恢复 |
| `10 WPA 起步 TOP 62.txt` | `c5088caa6798a77c` | = `wpa_top62.txt` ✓ | 回收站 → 恢复 |

**归档无损**：4 个文件哈希与 assets 逐字节相同，恢复只需改名回主目录。

**私有目录** `/data/data/.../files/WPAForge-dict/`（3 个派生文件）

| 文件 | 大小 | 状态 |
|---|---:|---|
| `Targeted · B214 · d710dbcf.txt` | 1207 B | **重复**（与下一行同内容） |
| `定向派生 · B214 · d710dbcf.txt` | 1207 B | 同上 |
| `定向派生 · B210.txt` | 808 B | 正常 |

**DERIVED 重复资产**：前两行 SHA-256 相同（`40eac88a…`），
是语言切换遗留（1.9.79 已修 `targetedName`，但旧文件仍在）。

---

## 二、03 专项审计（全量 13255 条，DIRECT）

完整报告：`audit/alnum-deep-audit.md`

### 2.1 基础质量

| 指标 | 值 | 等级 |
|---|---:|---|
| 总记录 | 13255 | DIRECT |
| 唯一记录 | 13255 | DIRECT |
| 文件内重复 | **0** | DIRECT |
| 长度/字符非法 | **0** | DIRECT |
| 编码 | UTF-8，纯 ASCII | DIRECT |

### 2.2 形态分布（DIRECT）

| 形态 | 条数 | 占比 |
|---|---:|---:|
| `LOWERCASE_WORD`（纯小写英文词） | 10440 | **78.8%** |
| `ALPHA_OTHER_CASE` | 1769 | 13.3% |
| `DIGITS_ONLY` | 741 | 5.6% |
| `WORD_DIGITS` | 199 | 1.5% |
| `HAS_SYMBOL` | 84 | 0.6% |
| `ALNUM_MIXED`（真正的字母数字混排） | **22** | **0.2%** |

**名称「字母数字混合」与内容不符**：真正的混排只占 0.2%，主体是纯英文词。

### 2.3 字典序连续性（**决定性判据**，DIRECT）

| 指标 | 值 |
|---|---|
| 纯小写字母条目 | 10440 条 |
| 相邻非降序比例 | **99.6%** |
| 最长连续字典序段 | **10278 条** |
| 该段起止 | `aardvark` → `zucchini` |

**这是完整的英文词典**（a→z 全覆盖、按字母序导出）。
真实口令频率榜不可能产生 10278 条连续字母序排列。

### 2.4 截断词对（DIRECT）

**290 组**「8 位半截词 + 完整词同存」：

| 半截 | 完整 | 半截 | 完整 |
|---|---|---|---|
| `abscissa` | `abscissae` | `alexande` | `alexander` |
| `absentee` | `absenteeism` | `alexandr` | `alexandra` |
| `academic` | `academician` | `alphabet` | `alphabetic` |
| `accident` | `accidental` | `ambrosia` | `ambrosial` |
| `accredit` | `accreditate` | `amethyst` | `amethystine` |
| `acquaint` | `acquaintance` | `Anglican` | `anglicanism` |

真实口令统计**不可能**产生这种成对结构。这是词典被 8 位截断后倒入的结果。

### 2.5 机械矩阵（DIRECT）

**29 条** `同一字母重复 5 次 + 5 位数字`：
`aaaaa11111` `aaaaa22222` … `aaaaa00000`

由 for 循环生成，不是任何人设置的口令。

### 2.6 来源（UNKNOWN）

| 项 | 值 |
|---|---|
| 代码声明 | 「搬运自某第三方 WiFi 工具的内置表（原工具未声明来源）」 |
| 许可证 | 未声明 |
| 上游文件 / 版本 / 哈希 | **UNKNOWN**（仓库无记录，本地无副本） |

### 2.7 结论

**名称与内容一致：否。**
- 78.8% 是英文词典词，真正的字母数字混排只占 0.2%；
- 10278 条连续字典序段（`aardvark`→`zucchini`）证明是词典；
- 290 组截断词对 + 29 条机械矩阵证明经过截断与机械生成；
- 来源 UNKNOWN。

**保留条件（三条必须同时满足）**：
1. 必须证明来源（哪个词典、哪一版、什么许可）；
2. 必须剥离 10278 条连续字典序段；
3. 必须剥离 290 组截断词对与 29 条机械矩阵。

**当前处置：保持隔离（QUARANTINED）。**

---

## 三、06 来源核实（**修正上一轮结论**）

完整报告：`audit/wpa4800-source-audit.md`

### 3.1 上一轮错在哪（DIRECT）

**1.9.79 审计报告称**：
> 「06 WPA 专用 TOP 4800：83.2% 是纯小写英文单词，是 SecLists 的英文词表 + 少量高频口令」

**「83.2% 是纯小写英文单词」这个统计本身没错**，但由它推出的
「是英文词典 / 疑似词典切片」这个**结论错了**。

错在只看了形态占比，**没看排序结构**。

### 3.2 正确发现（DIRECT）

逐条扫描排序结构：

| 指标 | 值 |
|---|---|
| 整体升序比例 | 4.9% |
| 整体降序比例 | **95.1%** |
| 前段长度 | **4646 条**（升序仅 5.0%，**非字母序**） |
| 尾段长度 | **154 条**（**严格降序**） |
| 尾段起止 | `zzzzzzzzzz` → `00001111` |

**尾段实样**（第 4647 条起）：

```
zzzzzzzzzz
yahoo123
wretched
winthrop
whirlwind
westwind
weinberg
tumbleweed
trashman
toronto1
threesome
thomas01
thibault
syndrome
swinging
```

严格 z→y→w→t→s→r 倒序扫描。

### 3.3 前段是频率序（INFERRED）

前 20 条命中 **12/12** 个公认高频口令：
`password` `123456789` `12345678` `1q2w3e4r` `sunshine` `football`
`1234567890` `computer` `superman` `internet` `iloveyou` `1qaz2wsx`

结合前段非字母序（升序仅 5.0%），形态与「按泄露频率排序的口令榜」一致。
**但这是形态推断，不能证明来自某个具体公开榜单。**

### 3.4 来源核实结论：PARTIALLY_VERIFIED

| 项 | 值 | 等级 |
|---|---|---|
| 代码声明 | SecLists (danielmiessler/SecLists) 的通用密码榜 | DIRECT |
| 许可证 | MIT (c) 2018 Daniel Miessler | DIRECT（该仓库确实 MIT） |
| 具体上游文件 | **UNKNOWN** | UNKNOWN |
| 上游版本 | **UNKNOWN** | UNKNOWN |
| 原始哈希 | **UNKNOWN** | UNKNOWN |
| 本地修改差异 | **UNKNOWN** | UNKNOWN |

**更关键的判断**：尾段 154 条的倒序词典残段，
形态上**不像** SecLists 的任何标准榜单（那些都是频率序，不含倒序段）。
所以「来自 SecLists」这个声明本身也**未能证实**。

### 3.5 结论

- **可作口令候选：PARTIALLY** —— 前 4646 条形态符合口令榜；
  后 154 条是词典残段，价值低。
- **不整本停用**（前段有价值），但应在数据模型里标注「含 154 条低价值残段」。
- 名称已由 1.9.79 从「WPA 专用」改为「通用密码数据集」，方向正确。

### 3.6 教训（写入方法论）

**形态占比（纯字母 83%）不能区分「词典」与「频率榜」** ——
两者形态分布可能相同。**排序结构才是决定性判据**：
词典按字母序导出，频率榜按命中频率排。

上一轮用错了判据，本轮修正。

---

## 四、02 / 09 / 10 归档资产核实（DIRECT）

| 资产 | assets 哈希 | 回收站哈希 | 一致 | 恢复路径 |
|---|---|---|---|---|
| `digits.txt`（02） | `56b227b4b6995b64` | `56b227b4b6995b64` | ✓ | 回收站 → 恢复 |
| `cn_top.txt`（09） | `76291cb0e1f061d3` | `76291cb0e1f061d3` | ✓ | 回收站 → 恢复 |
| `wpa_top62.txt`（10） | `c5088caa6798a77c` | `c5088caa6798a77c` | ✓ | 回收站 → 恢复 |
| `wpa_top4800.txt`（旧名 06） | `5dc33214cad9a11e` | `5dc33214cad9a11e` | ✓ | 回收站 → 恢复（旧名） |

**归档不意味着删除**：四个文件逐字节完整，恢复只需从 `.trash/` 移回主目录。

---

## 五、稳定资产 ID 现状（UNKNOWN → 需迁移方案）

**当前状态**：没有任何稳定资产 ID。身份依赖：
- `BuiltinDicts.Item.asset`（如 `"alnum.txt"`）—— 仅对内置有效；
- `DictStore.Entry.name`（去扩展名的文件名）—— 对用户导入有效，但会随改名变；
- `sha256` —— 内容身份，但改名/编辑就变。

**问题**：
1. 用户导入的字典没有 ID，改名后无法追溯「这是同一本」；
2. 语言切换曾导致派生文件双份（1.9.79 已修命名，但历史文件仍在）；
3. `groupKey` 是迁移层，不应承担永久身份职责（任务书明确要求）。

**迁移方案（阶段 B 实施）**：

```
AssetId = "builtin:" + asset            // 内置：稳定，随包
        | "user:" + sha256_16           // 用户导入：内容身份
        | "derived:" + targetKey + ":" + fingerprint  // 派生：目标+线索
        | "rule:" + asset               // 规则：稳定
```

**不依赖中文、英文、文件名或 UI 文案**。文件名可变，ID 不变。

---

## 六、统计字段现状（DIRECT）

任务书要求的十个字段 vs 当前实现：

| 要求字段 | 当前对应 | 状态 |
|---|---|---|
| `rawRecordCount` | `DictCount.recordCount` | ✅ 已有 |
| `parsedRecordCount` | 同上（普通字典解析即读取） | ⚠️ 未分离 |
| `uniqueRecordCount` | 同上（`load` 去重后） | ⚠️ 未分离 |
| `validRecordCount` | `DictCount.validCount` | ✅ 已有 |
| `invalidRecordCount` | `DictCount.invalidCount` | ✅ 已有 |
| `duplicateRecordCount` | `DictCount.duplicateCount` | ✅ 已有 |
| `rejectedRecordCount` | 无（被闸门拒 = invalid） | ❌ 缺 |
| `expandedCount` | `DictCount.expandedCount` | ✅ 已有 |
| `executionLimit` | `DictStore.EXPAND_LIMIT` 常量 | ⚠️ 未进模型 |
| `processedCount` | 运行时 offset（在 TaskQueue） | ⚠️ 未进模型 |

**阶段 B 需补齐**：`parsedRecordCount` / `uniqueRecordCount` 分离、
`rejectedRecordCount`、`executionLimit` 进模型、`processedCount` 关联。

---

## 七、阶段 A 结论

### 7.1 已确认（DIRECT）

1. 13 本 assets 字典全部逐条扫描完毕，无抽样。
2. 设备侧 11 主 + 4 归档 + 3 派生，哈希与 assets 全部对应。
3. 归档资产无损，恢复路径可靠。
4. **03 是英文词典**：10278 条连续字典序（`aardvark`→`zucchini`）、290 组截断词对、29 条机械矩阵。
5. **06 是「频率榜 + 词典倒序残段」的拼接**：前 4646 条频率序，后 154 条严格降序。
6. 上一轮「06 整本是英文词典」的结论**错误**，本轮修正。

### 7.2 已确认（INFERRED）

1. 06 前段形态符合泄露频率榜（前 20 命中 12/12 公认高频口令）。
2. 06 尾段是词典倒序导出的残留。

### 7.3 未知（UNKNOWN）

1. `alnum` / `weak` / `digits` / `cn_top` 的具体上游文件与版本。
2. `xato_top` 是否真为 SecLists xato 系列。
3. 06 的具体上游文件、版本、原始哈希、本地修改差异。
4. 各字典的许可证（除 SecLists 声明的 MIT 外，其余「未声明」）。

### 7.4 需在阶段 B 解决

1. 稳定资产 ID（当前完全没有）。
2. 统计字段补齐（`parsedRecordCount` / `uniqueRecordCount` / `rejectedRecordCount` / `executionLimit` / `processedCount`）。
3. 生命周期 / 质量 / 来源可信度**三个正交维度**建模（当前 `Status` 一个枚举混装）。
4. `groupKey` 降级为迁移层，不再承担身份职责。

---

## 八、交付物清单

| 交付物 | 路径 | 状态 |
|---|---|---|
| 完整资产清单 | `audit/asset-inventory.json` | ✅ |
| 资产盘点报告 | `audit/asset-report.md` | ✅ |
| 03 专项审计 | `audit/alnum-deep-audit.json` / `.md` | ✅ |
| 06 来源核实 | `audit/wpa4800-source-audit.json` / `.md` | ✅ |
| 审计脚本（可复现） | `tools/audit-dict-assets.py` / `audit-alnum-deep.py` / `audit-wpa4800-source.py` | ✅ |
| 本报告 | `audit/PHASE-A-INVENTORY.md` | ✅ |

**阶段 A 完成。等评审后进入阶段 B（统一数据模型）。**
