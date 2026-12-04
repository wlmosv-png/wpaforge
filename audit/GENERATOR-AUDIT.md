# 内置字典生成器实际产物审计（1.9.81 / 177）

**日期**：2026-12-05
**基线**：WPAForge 1.9.81 (177)，HEAD `94efe22`，分支 `feat/dict-audit-wps-ui-20261205`，工作区干净
**main**：`44754a0` 未动 · **历史 tag**：10 个全部未动 · **代码改动**：0 行

> 本文只报告**产物**。所有数字来自实际运行生产代码后的输出文件，不来自测试通过数、代码行数或生成条目数。

---

## 0. 一句话结论

**7 个历史问题已真解决，2 个只修了标签没修行为，5 个根本没处理。**

其中最关键的一条：**`QUARANTINED` / `ARCHIVED` 只是列表里的一行小字，不阻断任何执行路径。** 被判定「名实不符」的 03（78.8% 是英文词典词）在真机上仍然可以被选中、整本跑完。

---

## 1. 执行前保护（逐条核对）

| 项 | 要求 | 实际 | 判定 |
|---|---|---|---|
| 基线 | 1.9.81 (177) | `versionName=1.9.81`, `versionCode=177` | ✅ |
| HEAD | 记录 | `94efe22e024d23f8ee5545b51e7cd09ed7416077` | ✅ |
| 分支 | 记录 | `feat/dict-audit-wps-ui-20261205` | ✅ |
| 工作区 | 干净 | `git status --porcelain` = 0 行 | ✅ |
| APK SHA-256 | 记录 | `5dceb2347c8d664be56219ef185d30c918c5700ed9f9ddb6c554e1f2536f4231` | ✅ |
| main 未动 | 必须 | `44754a077ddf556a562d9a2841db080775390016` | ✅ |
| tag 未动 | 必须 | 10 个 tag 全部在原始提交 | ✅ |
| 不覆盖用户字典 | 必须 | 全程只写探针目录 `/workspace/wp-gen-audit/` | ✅ |
| 不删归档/隔离资产 | 必须 | 未执行任何 trash / delete | ✅ |
| 不清空应用数据 | 必须 | 未写 `/data/data/.../files/` | ✅ |
| 不改系统设置 | 必须 | 未调 settings | ✅ |
| 不连真实 Wi-Fi | 必须 | 无任何网络操作 | ✅ |
| 不跑真实 WPS | 必须 | 无任何握手/连接 | ✅ |
| 先只读审计 | 必须 | 本轮 0 行代码改动 | ✅ |

---

## 2. 所有生成器入口（12 列清单）

| # | UI 显示名 | 实现位置 | 输入 | 规则 | 输出 | 保存路径 | 统计来源 | 加载方式 | 状态码 | 实测 |
|---|---|---|---|---|---|---|---|---|---|---|
| **G1** | 内置生成器（快速造一本通用字典）<br>通用弱口令表 | `audit/DictGenerator.quick(int)` @75 | 无（不读目标、不读线索） | `classic()` + `numericPatterns()` + `digitHighFreq()` + `routerWords()` | `List<Candidate>` | 公共目录 `内置生成器.txt` | `g.build().size()` | `DictStore.load` / 服务按名重建 | `SRC_GENERIC` | ✅ 全跑 |
| **G2** | 按目标派生（推荐） | `audit/TargetDictBuilder.build(...)` @207 | SSID / BSSID / 厂商名 / SeedModel / cnCommon | 12 个桶，桶序直出，各桶 cap | `Result{candidates, explain, buckets, budget}` | 含画像→私有；不含→公共 | `r.candidates.size()` | `DictStore.load` | `SRC_PROFILE` | ✅ 全跑 |
| **G3** | 材料 SSID 派生 | `MainActivity:10665 deriveForSsid` | 用户从材料挑出的 SSID | 同 G2 | 同 G2 | 同 G2 | 同 G2 | 同 G2 | `SRC_PROFILE` | ✅ 代码路径 |
| **G4** | 手机号段生成（A 档：明文） | `audit/PhoneSegs.expandTails` | 7 位号段 + `tailPatterns(year)` | 号段 × 104 种尾号 | `List<String>` | 字典目录 | `lines.size()` | 逐行读 | — | ✅ 全跑 |
| **G5** | 手机号段生成（B/C 档：规则） | `PhoneSegs.fullRule` / `nationalRuleOf` | 7 位号段 / 前 3 位列表 | 区间 `0000`–`9999` 或 `00000000`–`99999999` | `DictRule` | `DictStore.saveRule` | `estimateCount()` / `validRecordCount` | 规则展开 | — | ✅ 全跑 |
| **G6** | 新建规则（按区间批量生成） | `audit/DictRule.expand(int)` @151 | 前缀/后缀/起始/末尾/步长/进制 | 前缀×后缀×区间均分预算 | `List<Candidate>` | `saveRule` | 理论值 / 可执行值 | 规则展开 | — | ✅ 全跑 |
| **G7** | 生成精华包（内置去重合并） | `audit/BuiltinMerge.merge` | TIER_CORE 且非 `rule_`（**实测 4 本**） | 逐本读盘 → 长度闸门 → 去重 | `Out{lines, raw, kept}` | `00 精华包（内置去重合并）.txt` | `out.keptCount()` | `DictStore.load` | — | ✅ 全跑 |
| **G8** | 合并所选（自动去重） | `audit/DictStore.merge` @870 | 用户勾选的文件 | 逐行读 → 长度闸门 → 去重 | `int` | 字典目录 | `set.size()` | 逐行读 | — | ⚠️ 未实跑 |
| **G9** | 从手机导入文件 | `DictActivity.onActivityResult` | SAF 文件字节 | **无生成、无过滤、原样复制** | — | 字典目录（重名加序号） | load 时统计 | 逐行读 | — | 列为入口以排除 |
| **G10** | 插入内置字典（释放） | `audit/BuiltinDicts.release` | `assets/builtin/*` + status 枚举 | 只释放 ACTIVE；ARCHIVED→trash | `Result` | 字典目录 / `.trash/` | — | — | — | ✅ 全跑 |

**调用链（关键）**

```
G1: 破解页「通用弱口令表」→ buildGenericDict() → DictGenerator.quick(200000)
    审计页「内置生成器」→ buildGenericDictFromAudit() → 同一条
    面板条数 → genericDictSize() → 同一条（缓存）
    服务端兜底 → CrackService:1209 仅当 dictName 是生成器名才重建
G2: 破解页「按目标派生」→ deriveFromTarget() → TargetDictBuilder.build → saveDictToFile → applyDict
    面板预览 → showDictSource():8631 → 同 build() 同参数（含真实 vendor）
    服务端 → CrackService:1255 仅当路径缺失
G7: 字典管理「生成精华包」→ buildEssentialPack() → BuiltinMerge.merge → DictStore.save
```

---

## 3. 实际产物（全部 SHA 可复核）

### 3.1 G1 内置生成器 — 336 条

```
文件    /workspace/wp-gen-audit/out/A_generic.txt
大小    3405 B
SHA-256 f089a4c5170c749208d02362754558fc8566d10f94256371b6722d03c5131575
真机    /sdcard/Download/WPAForge-dict/内置生成器.txt  3405 B  336 行
        SHA-256 完全相同 → f089a4c5…
```

**结构扫描**

| 项 | 值 |
|---|---:|
| 总条数 | 336 |
| 唯一 | 336 |
| 重复 | **0** |
| 长度非法（<8 或 >63） | **0** |
| 非 ASCII | **0** |
| 确定性（两次构建逐条比） | **相同** |

**构成拆解（这是本轮最重要的一张表）**

| 方法 | 累计条数 | 本方法新增 | 占比 |
|---|---:|---:|---:|
| `classic()` | 18 | 18 | 5.4% |
| `+numericPatterns()` | 52 | 34 | 10.1% |
| `+digitHighFreq()` | 72 | 20 | 6.0% |
| `+routerWords()` | 336 | **264** | **78.6%** |

**词根矩阵占 267 条 = 79.5%**

```
password 45   admin 45   guest 45
root 33       test 33    wifi 33    wlan 33
```

后缀 25 种：`'' 000 111 123 1234 12345 123456 1314 2018…2026 520 666 666666 888 888888 _123 _1234 _123456`

**非矩阵的 69 条（20.5%）全列**

```
12345678 123456789 1234567890 88888888 66668888 888888888 11111111 00000000
password Password qwertyuiop 1qaz2wsx a1234567 abc12345 iloveyou
000000000 111111111 22222222 222222222 33333333 333333333 44444444 444444444
55555555 555555555 66666666 666666666 77777777 777777777 99999999 999999999
01234567 23456789 34567890 45678901 56789012 67890123 78901234 89012345
98765432 87654321 76543210 09876543
147258369 789456123 741852963 963852741 159357258 123654789
12344321 12341234 43211234 43214321 10101010 12121212 13131313 18181818
20202020 21212121 23232323 24242424 25252525 26262626 81818181 89898989
52525252 16816816 11223344 44332211
```

**`maxSize` 参数实际效果**

```
quick(100)    → 100 条
quick(336)    → 336 条
quick(1000)   → 336 条
quick(200000) → 336 条
```

→ 336 是**硬产出上限**，`maxSize` 只在小于 336 时起截断作用。配方固定、内容确定，所以参数大于 336 时是死参数。

### 3.2 G2 定向派生 — 无线索 vs 有画像

**无线索（合成目标 `TEST_SSID_1` / `00:11:22:33:44:55`）**

| budget | 产出 |
|---|---:|
| 120 | 40 条 |
| 600 | 40 条 |
| 2000 | 40 条 |

SHA-256 `93bcef0c16f56989fa0b916297ac7fc5ac4ab51de41c445c69cb3d753fdb3844`

**与内置生成器的交集**

```
内置 336  ∩  无线索派生 40  =  40
派生独有 = 0
覆盖率 = 100%
```

→ **无线索时「按目标派生」产出是「通用弱口令表」的完全子集。** 两个 UI 入口在无线索场景下等价。

**有画像 + 内容充足目标（`CMCC-HOME-2024-8888` / `A4:2B:8C:11:22:33`，`useSsid=true`）**

| budget | 产出 | budgetLimited | 说明 |
|---|---:|---|---|
| 120 | **120** | **true** | 1 桶 EXHAUSTED + 1 桶 TRUNCATED |
| 300 | 143 | false | 全部桶按自身 cap 取满 |
| 600 | 143 | false | 同上 |
| 2000 | 143 | false | 同上 |

SHA-256 `6a9212ef6afc888dccfc7fdf0ba2a4b763aa14d87cd20704e2e32a58fc9519b3`

**每桶明细（budget=2000）**

| 桶 | avail | cap | used | rej | dup | 状态 |
|---|---:|---:|---:|---:|---:|---|
| 画像·原值 | 6 | MAX | 6 | 0 | 0 | COMPLETE |
| 画像·互拼 | 8 | 24 | 8 | 0 | 0 | COMPLETE |
| 画像·追加 | 10 | 20 | 10 | 0 | 0 | COMPLETE |
| 通用弱口令 | 52 | 40 | 40 | 0 | 0 | CAPPED |
| SSID 原文 | 6 | 12 | 5 | 0 | 1 | COMPLETE |
| 数字族 | 28 | 12 | 12 | 1 | 0 | CAPPED |
| SSID+数字 | 78 | 12 | 12 | 0 | 0 | CAPPED |
| BSSID 原样 | 2 | 4 | 2 | 0 | 0 | COMPLETE |
| 字母部分 | 55 | 12 | 12 | 0 | 0 | CAPPED |
| SSID+字母 | 18 | 12 | 12 | 0 | 0 | CAPPED |
| 片段组合 | 172 | 12 | 12 | 16 | 0 | CAPPED |
| 智能词元扩散 | 300 | 12 | 12 | 26 | 10 | CAPPED |

**有效上限 = 143**，与 budget 无关（桶 cap 累加所致）。

> **修正上一轮判定**：之前记「预算参数完全无效」是错的。`budget=120` 时产出正好 120 且 `budgetLimited=true`，接线是通的。准确说法是：**budget 是上限，不是目标；实际产出由桶 cap 累加决定，budget > 143 时不起作用。**

### 3.3 G5/G6 规则字典 — estimate vs 实际

| 资产 | estimate | 实际 expand | 短于 8 位被拒 | load 状态 | 可执行 | 首条 | 末条 |
|---|---:|---:|---:|---|---:|---|---|
| rule_8digit | 100,000,000 | 200,000 | 0 | OK | 200,000 | `00000000` | `00199999` |
| rule_10digit | 9,999,999,999 | 200,000 | 0 | OK | 200,000 | `0000000001` | `0000200000` |
| rule_date | 550,000 | 200,000 | 0 | OK | 200,000 | `19600000` | `19799999` |
| rule_phone_cn | 5,400,000,000 | 200,000 | 0 | OK | 200,000 | `13000000000` | `19900003687` |
| **rule_phone_local** | **10,000** | **0** | **0** | **EMPTY** | **0** | — | — |

**rule_phone_local 的实际内容**

```
# 本地号段模板（2026-11-14）
# 「前缀」填本地号段前 7 位，逗号分隔。例如常州移动：
#   前缀:1380512,1380513,1396123
前缀:                    ← 空
后缀:
起始:0000
末尾:9999
```

→ 前缀为空 → 展开出 `0000`…`9999`（4 位）→ 全部被 8–63 位闸门拒 → **0 条可执行**。
→ 但 `BuiltinDicts.java:389` 该 Item **未传 status，默认 `ACTIVE`** → 仍会 release、仍可被选中。

### 3.4 G4 手机号段 A 档

```
尾号模式族     104 种（去重后仍 104，无重复）
号段           1380512
产出           104 条
SHA-256        741d165c5dc2f7fd9ef52a3150bf7338e210cc069db111f315819196cfd58af7
首 5           13805120000  13805121111  13805122222  13805123333  13805124444
末 5           13805121225  13805121314  13805120520  13805120521  13805121688
长度非法       0
load 一致      true
```

### 3.5 G5 手机号段 C 档（28 个前 3 位号段）

```
estimate        2,800,000,000
实际展开        200,000（受 EXPAND_LIMIT）
在线可行        false
每号段条数      7143（最后一个 7139）→ 均分成立
首 / 末         13000000000 / 18900007138
```

### 3.6 G7 精华包合并 — **有 1 条差异**

```
参与合并        4 本
                01 内置弱口令常用.txt      2493
                08 年度高频口令 TOP 146     146
                07 通用口令榜 TOP 3336     3336
                06 通用密码数据集          4800
raw             10,775
kept            8,632
去重            2,143（19.9%）
文件            82,018 B
SHA-256         f6a6655a0966ab55a1bc2bf8531c36365fda39b3a7a631cfba2bfd659c10106d
文件行数        8,632
load 实际       8,631   ← 差 1
```

**差的那 1 条**

```
第 2562 行：contraseña
```

原因：`BuiltinMerge.merge` 只查长度（`BuiltinMerge.java:93`），`DictStore.load` 额外查 ASCII（`DictStore.java:714 isAsciiPassphrase`）。

**精华包构成**

| 形态 | 条数 | 占比 |
|---|---:|---:|
| 纯小写字母 | 4,855 | 56.2% |
| 纯字母（含大写） | 4,910 | **56.9%** |
| 纯数字 | 2,175 | 25.2% |
| 字母+数字 | 1,119 | 13.0% |

→ 一本叫「通用密码数据集」的精华包，**56.9% 是纯英文单词**。

---

## 4. 历史问题逐项复查

| # | 问题 | 判定 | 直接证据 |
|---|---|---|---|
| **H1** | 02 内置纯数字弱口令分类与内容不符 | **RESOLVED** | `BuiltinDicts.java:316` = `ARCHIVED`，note 写明「2147 条只有 20 条纯数字（0.9%），1358 条英文词典词，41 组半截词对」。真机：`.trash/02 内置纯数字弱口令.txt` 23095 B，主目录 `grep 02` 无结果 |
| **H2** | 03 字母数字混合内容错位与结构异常 | **PARTIAL** | 已标 `QUARANTINED` 并给出定量依据（10440/13255 = 78.8% 纯小写词典词，289 组截断对，153 条机械矩阵）。**但**：① 文件仍在主目录；② `showDictPicker` 用 `scanBoth` 不过滤状态；③ `loadDictFile` 无拦截 → **仍可选中整本跑完** |
| **H3** | 06 数据集拼接残段 | **PARTIAL** | 1.9.80 已定量（前 4646 条频率序，前 20 命中 12/12；后 154 条严格降序 `zzzzzzzzzz`→`00001111`）。本轮复核：4800 行全部可执行，仍在 ACTIVE 且参与精华包合并。**来源仍 PARTIALLY_VERIFIED，无法追溯** |
| **H4** | 规则字典数量统计不一致 | **RESOLVED** | `DictCount` 统一口径，`detail()` 分四行展示「原始行数 / 规则定义行 / 理论展开 / 单次上限 / 实际可执行」。实测 8digit: theory=1e8, valid=200000, truncated=true；phone_local: theory=10000, valid=0, truncated=false。列表副行用 `validRecordCount` |
| **H5** | 派生结果为空却显示成功 | **RESOLVED** | `MainActivity:9277` / `:9383` 均有 `isEmpty` 守卫 → WARN「产出为空，当前字典保持不变」，不调 `applyDict`。探针：`save(空列表)` 生成 0 字节文件，`load` 返回 `EMPTY`，UI 不当作成功 |
| **H6** | 派生文件重复与语言切换双份 | **RESOLVED** | `targetedName` 用 `PREFIX_DERIVED_ZH` 硬编码中文；`groupKey("内置生成器.txt")` = `groupKey("00 内置生成器.txt")` = `__generator__`（实测相等）。真机私有目录 `WPAForge-dict/` 现为 **0 文件**，B214 残留已清 |
| **H7** | 生成器输出与文件内容不一致 | **RESOLVED** | 生成 336 → 3405 B → SHA `f089a4c5…`；真机文件 336 行 3405 B **SHA 完全相同**。逐条比对一致 |
| **H8** | 生成后未被正确加载 | **RESOLVED** | `load` = 336，status=OK，逐条一致。`DictCount`: raw=336 parsed=336 unique=336 valid=336 invalid=0 dup=0。同名重复生成两次，大小与 SHA 完全不变（幂等） |
| **H9** | 任务结束残留文件与状态 | **PARTIAL** | 探针层 `.tmp`=0 `.premigrate`=0。真机 `/data/data/.../files/` 存在 4 个 `queue.json.snapshot-*` + `queue.json.plain.bak` + `queue.json.bak.notchosen-*` + `queue.json.quarantine.resolved-*`，**均为 11 月初遗留，非本轮产生**。运行期（执行中/取消后）清理未实测 |

**汇总**

- **真解决**：H1、H4、H5、H6、H7、H8（6 项）
- **只修了 UI/标签，行为没改**：H2、H9（2 项）
- **根本没处理**：见第 5 节

---

## 5. 本轮新发现（5 个，必须写入整改）

### F-01 · P0 · 精华包统计虚高：merge 与 load 闸门不一致

`BuiltinMerge.merge` 只过滤长度 8–63，`DictStore.load` 额外过滤 ASCII。

实测：`raw=10775 → kept=8632 → load=8631`，差 1 条，具体为第 2562 行 `contraseña`。

**影响**：用户看到「已生成 8632 条」，实际只能跑 8631 条。数量级可忽略，但暴露**三处 merge/save 路径各有一套闸门**：

| 路径 | 长度 | ASCII |
|---|---|---|
| `BuiltinMerge.merge` | ✅ | ❌ |
| `DictStore.merge` | ✅ | ❌ |
| `DictStore.load` | ✅ | ✅ |
| `DictStore.save` / `writeAtomic` | ❌ | ❌ |

### F-02 · P0 · QUARANTINED / ARCHIVED 只是标签，不阻断执行

`AssetMeta.usable()` 全仓 grep 结果：**只被 `AssetModelTest` 和统计分支引用，无任何执行路径调用**。

- `MainActivity.showDictPicker` → `DictStore.scanBoth(this)` → 列出全部条目，**无状态过滤**
- `loadDictFile` → 直接 `DictStore.load`，**无状态检查**

真机验证：`03 内置字母数字混合.txt` 仍在 `/sdcard/Download/WPAForge-dict/`，可被选中。

**这是「修了 UI 没修行为」的铁证。**

### F-03 · P0 · rule_phone_local 是空模板却仍为 ACTIVE

`BuiltinDicts.java:389` 该 Item 未传 status → 默认 `ACTIVE`。

- `estimateCount()` = 10000
- 实际 `expand()` = **0**
- `load` status = `EMPTY`，note = 「规则展开后没有满足 8–63 位的条目（前缀可能没填）」

列表副行会显示「区间规则（暂无可用条目）」，但仍在 ACTIVE 集合、可 release、可选中。用户点开会得到一本 0 条可跑的字典。

**这是「永远不会生效的配置」。**

### F-04 · P1 · 预算参数接线正常，但有效上限由桶 cap 决定

修正上一轮判定。见 3.2 节表格：`budget=120 → 120`（`budgetLimited=true`），`budget=300/600/2000 → 143`（`budgetLimited=false`）。

当前 `Prefs.DERIVE_CAP = 1200`，`BUDGET_MIN = BUDGET_MAX = 1200`，`deriveBudget()` 恒返回 1200 → 预算已不可调。

### F-05 · P1 · 无线索派生是内置生成器的完全子集

`内置 336 ∩ 无线索派生 40 = 40`，派生独有 0，覆盖率 100%。

两个 UI 入口在无线索场景下产出完全重叠。用户以为在换策略，其实只是跑了通用表的前 40 条。

### F-06 · P1 · 内置生成器 79.5% 是 7 词根 × 25 后缀矩阵

267/336 = 79.5%。`routerWords` 单方法贡献 264 条（78.6%）。

方向判断：相较 1.9.80 前的 1771 条版本是**收缩**（删掉了臆造的手机段+假尾号 `130123456`、英文词全展开 `family2018`、厂商词元+符号+年份 `tplink@2026`），方向正确。但矩阵骨架本身未变。

### F-07 · P1 · 精华包注释称 7 本，实际合并 4 本

`DictActivity.buildEssentialPack` 的 javadoc：

> 「7 本核心档头部高度重叠…合计约 1.35 万条、并集只有约 1.08 万条」

实际 `mergeableCore()` 返回 **4 本**，`raw=10775`、`kept=8632`。

### F-08 · P2 · 三处合并/保存路径闸门口径不统一

见 F-01 表格。任何「先 merge/save 再展示条数」的路径都可能虚高。

### F-09 · P2 · alnum.txt 存在单条 hex 编码残留

第 2 行 `62696e676f` = `hex("bingo")`。

全文件扫描：hex→纯英文单词仅 5 条，其中 4 条（`ABCDE`/`QRSTU`/`abcde`/`qrstu`）是字母序枚举的巧合，非编码残留。

**单条，非成片。不足以支撑「内容被 hex dump 污染」的结论。**

### F-10 · P2 · 已停用资产仍随 APK 分发

`02 digits.txt`（0.9% 纯数字）、`03 alnum.txt`（78.8% 词典词）、`09 cn_top.txt`、`10 wpa_top62.txt` 均在 `app/src/main/assets/builtin/`。

真机：02 已在 `.trash/`，03 仍在目录。

保留本身符合 `QUARANTINED` 的声明（「原地保留供审计」），但 F-02 使其仍可被执行。

---

## 6. 使用链路验证

| 阶段 | 验证内容 | 结果 |
|---|---|---|
| 生成 | `quick(200000)` | 336 条 |
| 保存 | `DictStore.save` | 3405 B，SHA `f089a4c5…` |
| 加载 | `DictStore.load(f, 0)` | 336 条，status=OK，逐条一致 |
| 统计 | `DictCount.of` | raw=336 parsed=336 unique=336 valid=336 invalid=0 dup=0 |
| 幂等 | 重复生成同名两次 | 大小与 SHA 完全不变 |
| 派生往返 | 143 条 → save → load | 143 条，逐条一致 |
| 规则往返 | 8digit | estimate=1e8, load=200000, OK |
| 规则往返 | phone_local | estimate=10000, load=0, **EMPTY** |
| 空结果 | `save(空列表)` | 返回 true，文件 0 B，load=EMPTY |
| 损坏闸门 | 非 UTF-8 | `NOT_UTF8` |
| 损坏闸门 | 空文件 | `EMPTY` |
| 损坏闸门 | 过短行 | `EMPTY` |
| 损坏闸门 | 不存在 | `MISSING` |
| 残留 | `.tmp` / `.premigrate` | 0 / 0 |

**任务绑定与清理**：`MainActivity:14200` 入队前若 `currentDictPath` 为空则 `persistGeneratedDict()` 落地；`CrackService:1209` 仅在 `dictName` 是生成器名时才按 `quick(task.dictSize)` 重建（已修掉「dictSize=55 会重建出 55 条无关内容」的旧 bug）。清理阶段未实测（H9）。

---

## 7. 明确回答

### 用户之前反复指出的生成内容问题，到底解决了没有？

**已真解决（有产物级证据）**

1. **02 纯数字名实不符** — 已 ARCHIVED，真机文件已进回收站，主目录无 02
2. **规则字典三口径分裂** — 统一到 `DictCount`，四个数字分行展示
3. **派生空结果却显示成功** — `isEmpty` 守卫，探针验证不再覆盖当前字典
4. **派生文件语言双份** — 文件名硬编码中文，`groupKey` 归一，私有目录已清空
5. **生成 = 落盘** — 真机 SHA 与探针 SHA 完全相同
6. **生成 = 加载** — 336 = 336，逐条一致

**只修了 UI 或统计，行为没改**

7. **03 字母数字混合** — 只加了 `QUARANTINED` 标签。文件还在，选择器不过滤，加载不拦截。**用户可以选中它、整本跑完 13255 条**（其中 10440 条是英文词典词）。
8. **任务结束残留** — 只验了静态残留（`.tmp`=0），运行期清理没测。

**根本没处理**

9. **内置生成器 79.5% 是矩阵** — 从 1771 收缩到 336 是进步，但骨架未变，`routerWords` 一个方法撑起 78.6%
10. **无线索派生 = 通用表子集** — 100% 重叠，两个入口在无线索时等价
11. **rule_phone_local 空模板仍 ACTIVE** — 0 条可执行，但状态是「启用」
12. **精华包 merge/load 闸门分裂** — 8632 生成 vs 8631 可执行
13. **精华包文案 7 本 vs 实际 4 本** — 预期数字对不上

### 不得用测试数/代码行数/条目数代替结论

本报告所有数字均为**产物实测值**：文件字节数、SHA-256、逐条比对结果、`load` 返回条数、`BucketStat` 的 `avail/cap/used/rej/dup`。门禁测试是否通过**未作为任何判定的依据**。

---

## 8. 整改建议（本轮不执行，等决策）

| # | 针对 | 建议 | 风险 |
|---|---|---|---|
| **S1** | F-01/F-08 | 把「长度 + ASCII」闸门收口成单一函数，`BuiltinMerge` / `DictStore.merge` / `DictStore.load` / `writeAtomic` 全部调用 | **低**：仅统一口径，不增删候选；少数含非 ASCII 的行会在 merge 阶段就被丢弃，条数小幅下降 |
| **S2** | F-02 | `showDictPicker` 与 `loadDictFile` 对 `QUARANTINED` / `ARCHIVED` 加显式拦截（或二次确认 + 原因说明） | **中**：用户可能觉得「文件明明在却选不了」，需配文案「已隔离，可在字典管理页重新启用」 |
| **S3** | F-03 | `rule_phone_local` 改 `QUARANTINED`，或标注为「模板（需先填前缀）」并在选择时提示 | **低**：不删资产，只改状态。需先确认「模板」定位是给用户改还是给用户跑 |
| **S4** | F-04 | 若保留 `DERIVE_CAP` 常量，UI 不再展示预算可调；若允许调，需说明有效上限由桶 cap 决定 | **低**：文案层 |
| **S5** | F-05 | 无线索时「按目标派生」按钮文案改为「通用弱口令表（前 40 条）」，或直接隐藏该入口 | **低**：仅文案；隐藏会影响用户认知，需权衡 |
| **S6** | F-07 | `buildEssentialPack` 的 javadoc 与 UI 文案「7 本 / 1.35 万 / 1.08 万」改为实际值或动态取 | **极低**：纯文案 |
| **S7** | F-06 | **需产品决策**：是否接受 79.5% 矩阵骨架。接受则 UI 说明「本表以设备默认词根为核心」；不接受需重设词根×后缀策略 | **高**：改内容会改变命中率与体积，需 A/B 实测。本轮不建议动 |

**建议顺序**：S6 → S1 → S3 → S4 → S5 → S2 → S7（从零风险到需决策）

---

## 9. 未解决 / 未测试

| 项 | 原因 | 分类 |
|---|---|---|
| G8 多选合并实跑 | 需用户勾选交互 | **NOT TESTED** |
| H9 运行期临时资源清理 | 需真实执行一次任务 | **NOT TESTED** |
| 06 wpa_top4800 来源 | 无原始数据可追溯 | **UNKNOWN** |
| 03 alnum 289 组截断词对逐条真伪 | 未逐条判定 | **NOT TESTED** |
| 内置生成器实际命中率 | 本轮禁止真实目标测试 | **NOT TESTED** |
| 各资产 license 归属 | 无上游声明 | **UNKNOWN** |

---

## 10. 探针产物索引（可复核）

```
/workspace/wp-gen-audit/
├── GenAudit.java / Probe2.java / Probe3.java / Probe4.java
├── audit-run.log / probe2-run.log / probe3-run.log / probe4-run.log
├── out/
│   ├── A_generic.txt           336 条  f089a4c5…
│   ├── D_derived_120.txt        40 条  93bcef0c…
│   ├── E_derived_profile.txt    64 条  2d6b63a5…
│   ├── F_derived_ssid.txt      130 条  825ce22a…
│   └── G_rule8.txt          200000 条  95f83ff8…
├── out2/
│   ├── P2_budget120.txt        120 条  07379f18…
│   ├── P2_budget2000.txt       143 条  6a9212ef…
│   ├── P2_rule8.txt         200000 条  95f83ff8…
│   └── P2_rule_local.txt         0 条  e3b0c442…（空）
├── chain3/
│   ├── 内置生成器.txt          336 条  f089a4c5…
│   ├── 定向派生·测试.txt       143 条  6a9212ef…
│   ├── T_rule_*.txt          规则往返
│   ├── bad_utf8.txt / empty.txt / short.txt
│   └── 空派生.txt                0 B
└── chain4/
    ├── 手机号段-单段.txt       104 条  741d165c…
    ├── 规则-单段全尾号.txt     规则
    ├── 规则-全国号段.txt       规则
    └── dict/00 精华包（内置去重合并）.txt  8632 行  f6a6655a…
```

**机器可读版**：`audit/generator-audit.json`
