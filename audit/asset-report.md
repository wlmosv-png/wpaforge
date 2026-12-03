# WPAForge 字典资产全量审计报告

生成：`tools/audit-dict-assets.py`（可复现，同输入同输出）

证据分级：**DIRECT** = 脚本直接算出；**INFERRED** = 由数据推断；**UNKNOWN** = 无法证实。


## 一、总览

| 资产 | 类型 | 状态 | 记录数 | 可执行 | 无效 | 重复 | 哈希 |
|---|---|---|---:|---:|---:|---:|---|
| `wpa_top62.txt` | PLAIN | ARCHIVED | 62 | 62 | 0 | 0 | `c5088caa6798a77c` |
| `weak.txt` | PLAIN | ACTIVE | 2493 | 2493 | 0 | 0 | `19e39d6190174f23` |
| `digits.txt` | PLAIN | ARCHIVED | 2147 | 2147 | 0 | 0 | `56b227b4b6995b64` |
| `top2025.txt` | PLAIN | ACTIVE | 146 | 145 | 1 | 0 | `5ef237036a856f57` |
| `cn_top.txt` | PLAIN | ARCHIVED | 561 | 561 | 0 | 0 | `76291cb0e1f061d3` |
| `xato_top.txt` | PLAIN | ACTIVE | 3336 | 3336 | 0 | 0 | `bc154fca7169d976` |
| `wpa_top4800.txt` | PLAIN | ACTIVE | 4800 | 4800 | 0 | 0 | `5dc33214cad9a11e` |
| `alnum.txt` | PLAIN | QUARANTINED | 13255 | 13255 | 0 | 0 | `48a725c32b2d03db` |
| `rule_8digit.txt` | RULE | ACTIVE | 4 | 200000 | 99800000 | 0 | `ddffb82d8cdc264e` |
| `rule_10digit.txt` | RULE | ACTIVE | 4 | 200000 | 9999799999 | 0 | `9db226d5752f4a65` |
| `rule_date.txt` | RULE | ACTIVE | 4 | 200000 | 350000 | 0 | `91091e37b1ee6cf0` |
| `rule_phone_cn.txt` | RULE | ACTIVE | 4 | 200000 | 5399800000 | 0 | `7ae2d1b149275ba1` |
| `rule_phone_local.txt` | RULE | ACTIVE | 4 | 0 | 10000 | 0 | `3e0c4367ad986da7` |

## 二、逐本详情


### `wpa_top62.txt`

- 哈希：`c5088caa6798a77ca6d37f407a89da7fa843bdc8a54f6c585ce853b3deba6baf`（DIRECT）
- 大小：573 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：62（DIRECT）
- 唯一记录：62（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：LOWERCASE_WORD 44（71.0%） · WORD_DIGITS 8（12.9%） · DIGITS_ONLY 6（9.7%） · ALNUM_MIXED 4（6.5%）（DIRECT）
- **8 位截断词对：1 组**（DIRECT，样例：qwertyui←qwertyuiop）

### `weak.txt`

- 哈希：`19e39d6190174f231cb3e3d1402845a2e77d04109e8fd6f93b6ea87c3b401d84`（DIRECT）
- 大小：24654 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：2493（DIRECT）
- 唯一记录：2493（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：DIGITS_ONLY 883（35.4%） · LOWERCASE_WORD 713（28.6%） · WORD_DIGITS 713（28.6%） · ALNUM_MIXED 100（4.0%） · HAS_SYMBOL 60（2.4%） · ALPHA_OTHER_CASE 24（1.0%）（DIRECT）
- **8 位截断词对：30 组**（DIRECT，样例：aaaaaaaa←aaaaaaaaa, qqqqqqqq←qqqqqqqqq, qwertyui←qwertyuio, asdfasdf←asdfasdfasdf, zzzzzzzz←zzzzzzzzz）

### `digits.txt`

- 哈希：`56b227b4b6995b643a69c5969a834fd6eb75184558f02c300ec64def744eb1c0`（DIRECT）
- 大小：23095 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：2147（DIRECT）
- 唯一记录：2147（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：LOWERCASE_WORD 1358（63.3%） · ALPHA_OTHER_CASE 733（34.1%） · HAS_SYMBOL 29（1.4%） · DIGITS_ONLY 20（0.9%） · WORD_DIGITS 6（0.3%） · ALNUM_MIXED 1（0.0%）（DIRECT）
- **8 位截断词对：41 组**（DIRECT，样例：alexande←alexander, alexandr←alexandra, asdfghjk←asdfghjkl, beautifu←beautiful, charlott←charlotte）

### `top2025.txt`

- 哈希：`5ef237036a856f57251e5ca63044568f0bd7b72261400c8f51933ed61442d7ed`（DIRECT）
- 大小：1465 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：146（DIRECT）
- 唯一记录：145（DIRECT）
- 无效记录：1（DIRECT）　样例：'contraseña'
- 文件内重复：0（DIRECT）
- 形态分布：WORD_DIGITS 62（42.5%） · HAS_SYMBOL 31（21.2%） · DIGITS_ONLY 29（19.9%） · LOWERCASE_WORD 14（9.6%） · ALNUM_MIXED 9（6.2%） · ALPHA_OTHER_CASE 1（0.7%）（DIRECT）

### `cn_top.txt`

- 哈希：`76291cb0e1f061d31caab5050f373171dc649f0002e4ab0a1d3f460e1df940a3`（DIRECT）
- 大小：6634 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：561（DIRECT）
- 唯一记录：561（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：WORD_DIGITS 479（85.4%） · DIGITS_ONLY 66（11.8%） · ALNUM_MIXED 9（1.6%） · LOWERCASE_WORD 4（0.7%） · HAS_SYMBOL 3（0.5%）（DIRECT）

### `xato_top.txt`

- 哈希：`bc154fca7169d97633a146a5a61a4fd3edc748bc80464fe5e6ba903c818cfddb`（DIRECT）
- 大小：30618 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：3336（DIRECT）
- 唯一记录：3336（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：LOWERCASE_WORD 1566（46.9%） · DIGITS_ONLY 1406（42.1%） · WORD_DIGITS 284（8.5%） · ALNUM_MIXED 57（1.7%） · ALPHA_OTHER_CASE 19（0.6%） · HAS_SYMBOL 4（0.1%）（DIRECT）
- **8 位截断词对：113 组**（DIRECT，样例：password←passwords, Password←passwords, liverpoo←liverpool, qwertyui←qwertyuio, metallic←metallica）

### `wpa_top4800.txt`

- 哈希：`5dc33214cad9a11eb926de00f5ded20b1a5fc12ba3332319e054713265a35c51`（DIRECT）
- 大小：45276 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：4800（DIRECT）
- 唯一记录：4800（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：LOWERCASE_WORD 3992（83.2%） · WORD_DIGITS 580（12.1%） · DIGITS_ONLY 149（3.1%） · ALNUM_MIXED 53（1.1%） · ALPHA_OTHER_CASE 23（0.5%） · HAS_SYMBOL 3（0.1%）（DIRECT）
- **8 位截断词对：104 组**（DIRECT，样例：password←passwords, computer←computers, princess←princesse, maverick←mavericks, scorpion←scorpions）

### `alnum.txt`

- 哈希：`48a725c32b2d03db985a5c420be722b1cb1bc7a557f4040e32f8ad819373b0c4`（DIRECT）
- 大小：138099 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 记录行：13255（DIRECT）
- 唯一记录：13255（DIRECT）
- 无效记录：0（DIRECT）
- 文件内重复：0（DIRECT）
- 形态分布：LOWERCASE_WORD 10440（78.8%） · ALPHA_OTHER_CASE 1769（13.3%） · DIGITS_ONLY 741（5.6%） · WORD_DIGITS 199（1.5%） · HAS_SYMBOL 84（0.6%） · ALNUM_MIXED 22（0.2%）（DIRECT）
- **8 位截断词对：290 组**（DIRECT，样例：abscissa←abscissae, absentee←absenteeism, abstract←abstracter, academic←academician, accident←accidental）

### `rule_8digit.txt`

- 哈希：`ddffb82d8cdc264edbc1eb01205be4385c8d8a2f19ae7ddc855d801df3036f50`（DIRECT）
- 大小：48 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 规则定义行：4（DIRECT）
- 前缀数 × 后缀数：1 × 1（DIRECT）
- 区间：00000000 → 99999999（步长 1）（DIRECT）
- 理论展开：100000000 条（DIRECT）
- 允许处理上限：200000 条（DIRECT）
- 有效数据量：200000 条（INFERRED，抽样 5000 条中 5000 合法）
- **受上限截断**：实际能跑 200000 条，理论 100000000 条

### `rule_10digit.txt`

- 哈希：`9db226d5752f4a65ac9afa625af93a813a47be08a99a7b8bd45e0ef5ab28460b`（DIRECT）
- 大小：52 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 规则定义行：4（DIRECT）
- 前缀数 × 后缀数：1 × 1（DIRECT）
- 区间：0000000001 → 9999999999（步长 1）（DIRECT）
- 理论展开：9999999999 条（DIRECT）
- 允许处理上限：200000 条（DIRECT）
- 有效数据量：200000 条（INFERRED，抽样 5000 条中 5000 合法）
- **受上限截断**：实际能跑 200000 条，理论 9999999999 条

### `rule_date.txt`

- 哈希：`91091e37b1ee6cf0aabd055e8f0989e5fc4cd47a3a7eff7bf16189806d2b5f00`（DIRECT）
- 大小：48 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 规则定义行：4（DIRECT）
- 前缀数 × 后缀数：1 × 1（DIRECT）
- 区间：19600000 → 20149999（步长 1）（DIRECT）
- 理论展开：550000 条（DIRECT）
- 允许处理上限：200000 条（DIRECT）
- 有效数据量：200000 条（INFERRED，抽样 5000 条中 5000 合法）
- **受上限截断**：实际能跑 200000 条，理论 550000 条

### `rule_phone_cn.txt`

- 哈希：`7ae2d1b149275ba1b89191e657730e1f6b135f9a80b6c6d977aa133f7be6ae55`（DIRECT）
- 大小：263 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 规则定义行：4（DIRECT）
- 前缀数 × 后缀数：54 × 1（DIRECT）
- 区间：00000000 → 99999999（步长 1）（DIRECT）
- 理论展开：5400000000 条（DIRECT）
- 允许处理上限：200000 条（DIRECT）
- 有效数据量：200000 条（INFERRED，抽样 5000 条中 5000 合法）
- **受上限截断**：实际能跑 200000 条，理论 5400000000 条

### `rule_phone_local.txt`

- 哈希：`3e0c4367ad986da71ad9e5e5524b52a689cd759f489631af93a5351531f19a23`（DIRECT）
- 大小：460 B（DIRECT）
- 编码：UTF-8（DIRECT）
- 规则定义行：4（DIRECT）
- 前缀数 × 后缀数：1 × 1（DIRECT）
- 区间：0000 → 9999（步长 1）（DIRECT）
- 理论展开：10000 条（DIRECT）
- 允许处理上限：200000 条（DIRECT）
- 有效数据量：0 条（INFERRED，抽样 5000 条中 0 合法）
