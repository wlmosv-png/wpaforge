# 03 内置字母数字混合 —— 全量结构审计

生成：`tools/audit-alnum-deep.py`（逐条全量扫描，无抽样，可复现）

- 文件哈希：`48a725c32b2d03db985a5c420be722b1cb1bc7a557f4040e32f8ad819373b0c4`（DIRECT）
- 大小：138099 B（DIRECT）
- 总记录：13255 条（DIRECT）

## 一、基础质量

| 指标 | 值 | 等级 |
|---|---:|---|
| 文件内重复 | 0 | DIRECT |
| 长度/字符非法 | 0 | DIRECT |
| 唯一记录 | 13255 | DIRECT |

## 二、形态分布（DIRECT）

| 形态 | 条数 | 占比 |
|---|---:|---:|
| LOWERCASE_WORD | 10440 | 78.8% |
| ALPHA_MIXED_CASE | 1769 | 13.3% |
| DIGITS_ONLY | 741 | 5.6% |
| WORD_DIGITS | 199 | 1.5% |
| HAS_SYMBOL | 84 | 0.6% |
| ALNUM_MIXED | 22 | 0.2% |

## 三、字典序连续性（决定性判据，DIRECT）

- 纯小写字母条目：**10440 条**
- 相邻非降序比例：**99.6%**
- 最长连续字典序段：**10278 条**
- 该段起止：`aardvark` → `zucchini`

> 连续 10278 条按字典序排列，且从 'aardvark' 到 'zucchini' 覆盖完整字母区间 —— 这是英文词典（按字母序导出）的特征，不是口令频率榜的特征。

## 四、截断词对（DIRECT）

共 **290 组**。样例：

| 半截（8 位） | 完整词 |
|---|---|
| `abscissa` | `abscissae` |
| `absentee` | `absenteeism` |
| `abstract` | `abstracter` |
| `academic` | `academician` |
| `accident` | `accidental` |
| `accredit` | `accreditate` |
| `acquaint` | `acquaintance` |
| `addition` | `additional` |
| `afforest` | `afforestation` |
| `alexande` | `alexander` |
| `alexandr` | `alexandra` |
| `alphabet` | `alphabetic` |
| `ambrosia` | `ambrosial` |
| `American` | `americana` |
| `amethyst` | `amethystine` |
| `Anglican` | `anglicanism` |
| `antipode` | `antipodes` |
| `appointe` | `appointee` |
| `argument` | `argumentation` |
| `asdfghjk` | `asdfghjkl` |

> 同一文件里同时存在「被砍到 8 位的半截词」与「完整词」（如 alexande / alexander）。真实口令统计不可能产生这种成对结构 —— 这是把词典按 8 位截断后倒入的结果。

## 五、机械矩阵（DIRECT）

- 模式：同一字母重复 5 次 + 5 位数字（aaaaa11111 型）
- 条数：**29**
- 样例：`aaaaa11111`, `aaaaa22222`, `aaaaa33333`, `aaaaa44444`, `aaaaa55555`, `aaaaa66666`, `aaaaa77777`, `aaaaa88888`, `aaaaa99999`, `aaaaa00000`

> 由 for 循环生成，不是任何人设置的口令。

## 六、与口令榜形态对比（INFERRED）

| 指标 | 本文件 | wpa_top4800（对照） |
|---|---:|---:|
| 纯数字占比 | 5.6% | 3.1% |
| 含符号占比 | 0.6% | 0.1% |
| 最长字典序段 | 10278 条 | 4 条 |

> 公开口令榜（如 wpa_top4800）的数字占比 3.1%、符号占比 0.1%，且有 12% 的词+数字形态；本文件数字仅 5.6%、符号 0.6%，主体是纯小写英文词（78.8%）。形态分布与口令榜显著不同。

## 七、来源核实（UNKNOWN）

| 项 | 值 |
|---|---|
| 代码内声明 | 搬运自某第三方 WiFi 工具的内置表（原工具未声明来源） |
| 许可证 | 未声明 |
| 上游文件 | **UNKNOWN** |
| 上游版本 | **UNKNOWN** |
| 上游哈希 | **UNKNOWN** |

> 仓库内没有任何记录指向具体上游文件或版本。无法与任何公开词典/词库做逐字节比对（本地无副本）。因此来源核实状态为 UNKNOWN —— 不是「疑似」也不是「部分核实」。

## 八、结论

**名称与内容是否一致：否**（DIRECT）

> 文件名「字母数字混合」，但 78.8% 是纯小写英文词典词，字母数字混排只占 0.2%。命名不成立。

**后续保留条件（三条必须同时满足）：**

1. 若要保留，必须先证明来源（哪个词典、哪一版、什么许可）
2. 若要保留，必须剥离 10278 条连续字典序段（那是词典，不是口令）
3. 若要保留，必须剥离 290 组截断词对与 29 条机械矩阵
4. 若不满足以上三条，应保持隔离状态，不得作为「弱口令」发布

**当前处置：保持隔离（QUARANTINED）。** 不发布、不作为核心展示、不参与精华包合并；资产原地保留供审计。
