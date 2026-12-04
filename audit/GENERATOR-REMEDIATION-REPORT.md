# 内置生成器与字典数据链路整改报告（1.9.82 / 178）

**日期**：2026-12-05
**审计基线**：`d0cb746`（992 insertions）
**整改提交**：`14c368e`（20 文件 / +1085 / −87）
**分支**：`fix/dict-gate-lifecycle-20261205`
**回滚 tag**：`rollback-pre-dict-gate-20261205` → `d0cb746`
**main**：`44754a0` **未动** · 历史 10 个 tag **未动** · **未自动合并 main**

---

## 0. 结论速览

| 项 | 判定 |
|---|---|
| **P0-1** QUARANTINED/ARCHIVED 阻断执行（F-02） | **RESOLVED** |
| **P0-2** merge/save/load 统一闸门（F-01） | **RESOLVED** |
| **P1-1** 空模板 ACTIVE 状态（F-03） | **RESOLVED** |
| **P1-2** 文案与资产统计（F-07） | **RESOLVED** |
| S7 内容调整冻结 | **遵守**（生成器产出逐字节未变） |
| 全量门禁 | **10157 通过 / 0 失败 / 273 类** |
| 签名后真机验收 | **NOT TESTED**（缺 keystore 密码） |

---

## 1. 执行前保护核实

| 项 | 要求 | 实际 | 判定 |
|---|---|---|---|
| 仓库路径 | 核实 | `/workspace/wpaforge` | ✅ |
| 分支 | 新建独立整改分支 | `fix/dict-gate-lifecycle-20261205` | ✅ |
| HEAD | 记录 | `d0cb7460166e6913b1ac03f6fdec740a349f9457` | ✅ |
| 工作区 | 干净 | 提交前 0 行未跟踪（除本轮新增） | ✅ |
| 基线 tag | 不删不改 | 10 个历史 tag 全部在原始提交 | ✅ |
| 回滚 tag | **先建** | `rollback-pre-dict-gate-20261205` → `d0cb746` | ✅ |
| main | 不修改 | `44754a077ddf556a562d9a2841db080775390016` | ✅ |
| 自动合并 | 禁止 | 未合并，等验收 | ✅ |

**回滚方式**：`git reset --hard rollback-pre-dict-gate-20261205`（回到 1.9.81 状态）。

---

## 2. P0-1：QUARANTINED / ARCHIVED 真正阻断执行（F-02）

### 2.1 问题实证

审计结论：`AssetMeta.usable()` 全仓 grep 后确认**只被测试和统计分支引用，没有任何执行路径调用它**。

改前调用链（三条全部绕过状态）：

```
① MainActivity.showDictPicker
     DictStore.scanBoth(this) → 列全部条目 → 无状态过滤
     ↓
② MainActivity.loadDictFile
     DictStore.load(e, DICT_LOAD_LIMIT) → 无状态检查
     ↓
③ CrackService.executeTask
     DictStore.load(new File(task.dictPath), 0) → 无状态检查
```

真机后果：`03 内置字母数字混合.txt`（13255 条里 10440 条是英文词典词）仍在 `/sdcard/Download/WPAForge-dict/`，可被选中、可整本跑完。

### 2.2 改后调用链（四道防线）

```
① MainActivity.showDictPicker
     for (Entry e : scanBoth) {
         Decision d = DictAdmission.check(e, store);
         if (d.allowed) entries.add(e);
         else blockedNotes.add(e.name + " — " + d.reason);
     }
     ↓
② MainActivity.loadDictFile
     Decision __d = DictAdmission.check(e, __store);
     if (!__d.allowed) { 弹窗 + return; }   // 不动当前字典
     ↓
③ MainActivity.startConnect（入队前）
     Decision __cd = DictAdmission.checkByName(currentDictName, __cf, __cs);
     if (!__cd.allowed) { appendStreamColored + 弹窗 + return; }
     ↓
④ CrackService.executeTask（服务端权威）
     Decision __ad = DictAdmission.checkByName(task.dictName, __df, __st);
     if (!__ad.allowed) { log + task.dictPath = ""; TaskQueue.update; }
```

**四道各自独立**。任一处被绕过（例如从恢复状态、计划接力、历史任务重跑进入），其余三道仍生效。

### 2.3 单一判定实现

`audit/DictAdmission.java` 是唯一真相。其余重载全部收敛到：

```java
public static Decision check(File file, AssetMeta meta, DictCount count)
```

判定顺序：

| 顺序 | 条件 | 结论 |
|---|---|---|
| 1 | 文件不存在 / 为空 | DENY · MISSING |
| 2 | `lifecycle == QUARANTINED` | DENY · 隔离说明 |
| 3 | `lifecycle == ARCHIVED` | DENY · 回收站说明 |
| 4 | `lifecycle == IMPORTING` | DENY · 导入中说明 |
| 5 | `lifecycle == MISSING` | DENY · 文件已不在 |
| 6 | `validRecordCount == 0` | DENY · 空内容说明（规则/普通分开措辞） |
| 7 | 其余 | ALLOW |

### 2.4 生命周期权威

```java
AssetMeta meta = fallback;
if (id != null && store != null) {
    meta = store.effectiveMeta(id, fallback);   // 持久化优先
}
```

用户手动停用/重新启用的操作**立即生效**，压过代码里的默认值。
测试验证：fallback=ENABLED + store=QUARANTINED → 拒绝；改成 ENABLED 后 → 允许。

### 2.5 拒绝行为

| 要求 | 实现 |
|---|---|
| 给明确原因 | ✅ 五种原因分别措辞，走 `L.s` 双语 |
| 不清空当前字典 | ✅ 四条防线全部 `return`，不调 `applyDict` / `clearDictionary` |
| 不静默回退 | ✅ 无任何「换一本」逻辑 |
| 服务端不反复撞墙 | ✅ 拒绝时 `task.dictPath = ""` + `TaskQueue.update` |

### 2.6 验证

`DictAdmissionGateTest` C 段 13 项：

```
ENABLED 允许 / validRecords=3
QUARANTINED 拒绝 / 理由含「隔离」/ lifecycle 字段正确
ARCHIVED 拒绝 / 理由含「回收站」
MISSING 拒绝
IMPORTING 拒绝
文件不存在拒绝
空文件拒绝
持久化覆盖优先于 fallback（QUARANTINED 生效）
用户重新启用后允许（持久化优先）
```

---

## 3. P0-2：merge / save / load 统一闸门（F-01）

### 3.1 问题实证

改前四条路径各有一套闸门：

| 路径 | 长度 | ASCII | 代码位置 |
|---|---|---|---|
| `BuiltinMerge.merge` | ✅ | ❌ | `BuiltinMerge.java:93` |
| `DictStore.merge` | ✅ | ❌ | `DictStore.java:875` |
| `DictStore.load` | ✅ | ✅ | `DictStore.java:714` |
| `DictStore.save` / `writeAtomic` | ❌ | ❌ | `DictStore.java:815` |

实测后果（审计报告 §3.6）：

```
raw=10775  →  kept=8632  →  load=8631
差 1 条：top2025.txt 第 2562 行 contraseña
```

### 3.2 改后：单一闸门

新增 `audit/PassphraseGate.java`：

```java
public static boolean accept(String s) {
    if (s == null) return false;
    int n = s.length();
    if (n < MIN_LEN || n > MAX_LEN) return false;   // 8–63
    for (int i = 0; i < n; i++) {
        char c = s.charAt(i);
        if (c < 0x20 || c > 0x7E) return false;      // ASCII 可打印
    }
    return true;
}
```

六个调用点全部改调它：

| 位置 | 改前 | 改后 |
|---|---|---|
| `BuiltinMerge.merge` | 手写长度判断 | `PassphraseGate.check(p)` |
| `DictStore.merge` | 手写长度判断 | `PassphraseGate.accept(l)` |
| `DictStore.load` | 手写长度 + `isAsciiPassphrase` | `PassphraseGate.accept(t)` |
| `DictCount.isValid` | 手写长度 + ASCII | `PassphraseGate.accept(s)` |
| `TargetDictBuilder.isUsablePassphrase` | 手写长度 + ASCII | `PassphraseGate.accept(pw.trim())` |
| `DictStore.isAsciiPassphrase` | 手写实现 | `@Deprecated` 转发壳 |

### 3.3 拒绝原因可追溯

`BuiltinMerge.Out` 新增两个字段：

```java
public final int rejectedCount;
public final java.util.Map<PassphraseGate.Reason, Integer> rejectedByReason;
```

`PassphraseGate.Reason` 枚举：`OK / EMPTY / TOO_SHORT / TOO_LONG / NON_ASCII`。

UI 如实披露（`DictActivity.buildEssentialPack`）：

> 已生成 00 精华包…：10774 条 → 8631 条，去掉重复 2143 条（19.9%），…；另有 **1 条未通过校验（长度或字符集不合规）已剔除**

**不静默丢弃、不伪造计数** —— 任务书硬要求。

### 3.4 数字变化与解释

| 项 | 改前 | 改后 | 说明 |
|---|---:|---:|---|
| `raw` | 10775 | **10774** | contraseña 在合并阶段就被拒 |
| `kept` | 8632 | **8631** | 同上 |
| `load` | 8631 | **8631** | 不变 |
| 差 | **1** | **0** | ✅ 一致 |

> **这不是内容变少，是虚高的那 1 条被如实剔除。**
> 用户看到 8631，实际能跑 8631。

### 3.5 全链路一致性验证

`DictAdmissionGateTest` B 段 12 项，用同一份合成数据（含 contraseña / short / 64 位 / 重复 / 注释 / 空行 / 含空格）走三条路径：

| 断言 | 结果 |
|---|---|
| `DictStore.merge` 条数 == `load` 条数 | ✅ |
| `DictStore.merge` 不含 contraseña | ✅ |
| `DictStore.merge` 不含 short | ✅ |
| `DictStore.merge` 保留 `my pass 1`（含空格合法） | ✅ |
| `BuiltinMerge.keptCount` == `load` 条数 | ✅ |
| `BuiltinMerge` 拒掉 contraseña（rejected≥1） | ✅ |
| `BuiltinMerge` 拒因含 NON_ASCII | ✅ |
| 结果里不含 contraseña | ✅ |
| 两次 merge 结果一致（幂等） | ✅ |
| 目标是目录时 `save` 返回 false（保存失败不报成功） | ✅ |

---

## 4. P1-1：空模板不再伪装成可执行资产（F-03）

### 4.1 问题实证

```
assets/builtin/rule_phone_local.txt
  前缀:            ← 空
  后缀:
  起始:0000
  末尾:9999

estimateCount() = 10000
实际 expand()   = 0        ← 全部被 8–63 位闸门拒
load status     = EMPTY
BuiltinDicts.java:389 → 未传 status → 默认 ACTIVE
```

### 4.2 方案选择

**不用 QUARANTINED**。隔离的语义是「内容与名称不符」，而模板的问题是「还没填」，不是内容坏了。
用 QUARANTINED 会让它不再释放到磁盘 —— 用户就永远改不了它。

**新增 `Status.TEMPLATE`**，把「释放」与「可执行」拆成两个正交属性：

| 状态 | `releaseable()` | `active()` | 含义 |
|---|---|---|---|
| `ACTIVE` | ✅ | ✅ | 内容与名称一致 |
| `TEMPLATE` | ✅ | ❌ | 结构正确但内容未填 |
| `QUARANTINED` | ❌ | ❌ | 内容与名称不符 |
| `ARCHIVED` | ❌ | ❌ | 已停用，文件在回收站 |

### 4.3 代码变更

```java
// BuiltinDicts.Item
public boolean active()      { return status == Status.ACTIVE; }
public boolean releaseable() { return status == Status.ACTIVE || status == Status.TEMPLATE; }

// BuiltinDicts
public static List<Item> releaseableItems() { ... }   // 新增

// release() 与 migrateLegacyNames() 改用 releaseableItems()
```

`94 规则-本地号段模板` 改为：

```java
new Item("rule_phone_local.txt", ..., 0,
        Status.TEMPLATE,
        "模板：前缀为空，展开不出任何可用条目。填好本地号段前 7 位后才能用 —— "
                + "在「字典管理」里打开这本改「前缀:」那一行即可。",
        "Template: the prefix is empty, so it expands to nothing usable. ...")
```

### 4.4 通用规则（不只 94）

`DictAdmission` 里另有一条**不依赖生命周期**的判定：

```java
if (valid <= 0) {
    return new Decision(false, m.lifecycle,
            c.isRule ? "该规则展开后没有可执行条目（前缀可能没填）。"
                     : "该字典没有任何通过校验的条目。", 0);
}
```

这条覆盖**所有**空内容情形：用户自建的规则、导入后全被闸门拒掉的词表、损坏文件等。

### 4.5 UI 说明

- 列表副行：`模板·需先配置 · …`（`DictActivity.metaLine`）
- 状态说明：`statusNote()` 给完整原因

### 4.6 验证

`DictAdmissionGateTest` D 段 8 项：

```
全非法普通字典拒绝 / validRecords=0 / 理由含「校验」
94 模板 isRule=true / validRecordCount=0 / expandedCount=10000
空模板即使 ENABLED 也拒绝 / 理由含「前缀」
填了前缀后 valid>0 / 允许
```

`SourceRankTest` 新增 3 项：

```
穷举档四条规则仍在（94 已改为 TEMPLATE）
94 模板仍是 TEMPLATE 而非 ACTIVE/ARCHIVED
94 模板仍可释放（用户要能打开填前缀）
94 模板不在可发布集合里
```

---

## 5. P1-2：文案与资产统计（F-07）

### 5.1 问题

`DictActivity.buildEssentialPack` 的 javadoc：

> 「7 本核心档头部高度重叠…合计约 1.35 万条、**并集只有约 1.08 万条**」

而 `BuiltinMerge.mergeableCore()` 实际返回 **4 本**（02/09/10 已归档或隔离），实测 raw=10774、kept=8631。

### 5.2 修复

| 位置 | 改前 | 改后 |
|---|---|---|
| javadoc | 写死「7 本 / 1.35 万 / 1.08 万」 | 不写数字，说明「数字由运行期真实值给出」 |
| Toast | 只有 raw / kept / dup | 全部取自 `BuiltinMerge.Out`，并新增剔除条数说明 |

Toast 实际形态（本次合成数据实测）：

> 已生成 00 精华包（内置去重合并）.txt：10774 条 → 8631 条，去掉重复 2143 条（19.9%），约 14 小时 23 分；另有 **1 条未通过校验（长度或字符集不合规）已剔除**

中英文同一口径 —— `L.s(中文串, 英文串)` 里两个分支的变量完全相同。

---

## 6. 变更文件清单

### 新增（3）

| 文件 | 行数 | 作用 |
|---|---:|---|
| `audit/PassphraseGate.java` | 106 | 唯一校验闸门 |
| `audit/DictAdmission.java` | 206 | 唯一准入判定 |
| `audit/DictAdmissionGateTest.java` | 327 | 62 项自动化测试 |

### 修改（17）

| 文件 | 变更 | 性质 |
|---|---|---|
| `MainActivity.java` | +119 / −13 | 三道防线（选择器 / 加载 / 入队） |
| `CrackService.java` | +30 | 第四道防线（服务端） |
| `DictActivity.java` | +46 / −9 | 状态徽标、精华包文案、剔除说明 |
| `BuiltinDicts.java` | +56 / −8 | `Status.TEMPLATE`、`releaseable()`、94 改状态 |
| `BuiltinMerge.java` | +34 / −9 | 闸门统一 + 拒绝统计 |
| `DictStore.java` | +37 / −20 | 闸门统一 + `detectRule` 提为 public |
| `DictCount.java` | +15 / −9 | `isValid` 转发闸门 |
| `TargetDictBuilder.java` | +15 / −13 | `isUsablePassphrase` 转发闸门 |
| `SourceRankTest.java` | +25 / −4 | 期望值更新 + 3 条 TEMPLATE 断言 |
| `BuiltinDictAuditTest.java` | +25 / −4 | 期望值更新 + 2 条闸门断言 |
| `MANIFEST.json` | +6 / −6 | 94 的 status → TEMPLATE |
| `tools/gen-dict-manifest.py` | +2 / −2 | 识别 TEMPLATE |
| `build-version.properties` | 1.9.81(177) → 1.9.82(178) | 版本 |
| `CHANGELOG.md` | +98 | 1.9.82 段 |
| `README.md` / `README_EN.md` / `RELEASE.md` | 各 1 行 | 版本号与 tag |

---

## 7. 验收证据

### 7.1 全量门禁

```
改前（1.9.81）：10090 通过 / 0 失败 / 272 类
改后（1.9.82）：10157 通过 / 0 失败 / 273 类
增量：+67 通过 / +1 类（新增 DictAdmissionGateTest 62 项 + 既有测试新增断言）
```

站点链接门禁：全部通过（版本 1.9.82 / 178）。
版本追溯门禁：`OK 版本 1.9.82 (178) · CHANGELOG 齐全 · 字典清单一致`。

### 7.2 新增测试明细

`audit/DictAdmissionGateTest` — **62 项全过**：

| 段 | 项数 | 覆盖 |
|---|---:|---|
| A. PassphraseGate | 22 | 边界（7/8/63/64）、字符集（中文/全角/emoji/contraseña/控制符）、空值、原因枚举 |
| B. merge/save/load 一致 | 12 | 三路径条数一致、拒因分类、幂等、保存失败不报成功 |
| C. 生命周期拒绝 | 13 | 五种状态、持久化覆盖、用户重新启用 |
| D. 空内容拒绝 | 8 | 全非法词表、94 模板、填前缀后放行 |
| E. 统计可追溯 | 7 | raw/parsed/unique/valid/invalid/duplicate + 恒等式 + 与 load 一致 |

### 7.3 用户字典零改动

12 个文件逐一 `sha256sum` 比对，整改前后**完全一致**：

| 文件 | SHA-256（前 = 后） |
|---|---|
| 01 内置弱口令常用.txt | `19e39d61…401d84` |
| 03 内置字母数字混合.txt | `48a725c3…73b0c4` |
| 06 通用密码数据集.txt | `5dc33214…35c51` |
| 07 通用口令榜 TOP 3336.txt | `bc154fca…8cfddb` |
| 08 年度高频口令 TOP 146.txt | `5ef23703…42d7ed` |
| 09 中文高频口令.txt | `76291cb0…df940a3` |
| 90 规则-8位数字.txt | `ddffb82d…3036f50` |
| 91 规则-10位数字.txt | `9db226d5…28460b` |
| 92 规则-日期区间.txt | `91091e37…2b5f00` |
| 93 规则-中国手机号段.txt | `7ae2d1b1…e6ae55` |
| 94 规则-本地号段模板.txt | `3e0c4367…f19a23` |
| 内置生成器.txt | `f089a4c5…131575` |

**生成器产出逐字节未变** —— S7 冻结遵守。

### 7.4 生成器内容零改动

```
DictGenerator.quick(200000) → 336 条
SHA-256 f089a4c5170c749208d02362754558fc8566d10f94256371b6722d03c5131575
（与审计基线完全相同）
```

词根、后缀、组合规则、排序、预算策略 —— **一行未动**。

---

## 8. APK 状态

| 项 | 值 |
|---|---|
| 未签名包 | `build/out/unsigned.apk` |
| 大小 | 1,950,227 B |
| versionCode | **178** |
| versionName | **1.9.82** |
| 校验方式 | `aapt2 dump badging` |
| **签名状态** | **BLOCKED** —— 缺 keystore 密码 |

**阻塞原因**：`release.jks` 存在于 `/storage/emulated/0/Download/06-项目/密钥材料/release.jks`，
但 `WP_FORGE_KS_PASS` 未在环境中，`apksigner` 报 `keystore password was incorrect`。

**证书信息**（从已签名的 1.9.81 APK 读出，用于核对一致性）：

```
Owner:       CN=wlmosv, OU=TGAutoSign, O=wlmosv, C=CN
SHA-256:     AF:55:24:CD:55:4A:E6:ED:E3:EC:27:47:C7:BE:D1:59:
             B0:9B:C4:F6:A4:32:44:A6:8B:46:22:E9:46:32:25:C8
算法:        SHA384withRSA / 2048-bit
有效期:      2026-09-07 → 2054-01-23
```

**设备当前安装**：`versionCode=177 / versionName=1.9.81 / apkSigningVersion=3`，
证书 SHA-256 `af5524cd…3225c8` —— 与待签包一致，签好可直接覆盖升级。

**签名命令**（拿到密码后执行）：

```bash
export WP_FORGE_KS="/storage/emulated/0/Download/06-项目/密钥材料/release.jks"
export WP_FORGE_KS_PASS="<密码>"
export WP_FORGE_KEY_PASS="<密码>"
export WP_FORGE_KS_ALIAS="wlmosv"
sh 3-sign.sh
```

---

## 9. 未完成 / NOT TESTED

| 项 | 原因 | 判定 |
|---|---|---|
| 签名后 APK 装机验证 | 缺 keystore 密码 | **NOT TESTED** |
| 真机选中隔离字典的实际弹窗 | 需装机后手动点一次 | **NOT TESTED** |
| 真机 94 模板的「模板·需先配置」副行 | 同上 | **NOT TESTED** |
| 服务端拒绝路径的实际日志 | 需构造隔离字典的排队任务在真机跑 | **NOT TESTED** |
| G8 多选合并入口实跑 | 需用户勾选交互 | **NOT TESTED** |

---

## 10. 部分完成项

| 项 | 判定 | 说明 |
|---|---|---|
| 隔离项文件仍在字典目录 | **PARTIAL** | `03 内置字母数字混合.txt` 仍在 `/sdcard/Download/WPAForge-dict/`。这**符合** `QUARANTINED` 的设计（原地保留供审计），且执行路径已被四道防线阻断。**文件本身未删除、内容未整改** —— 本轮不处理内容（S7 冻结）。 |

---

## 11. 与审计报告的对应关系

| 审计发现 | 本轮处理 | 判定 |
|---|---|---|
| F-01 merge/load 闸门分裂 | PassphraseGate 收口六处 | **RESOLVED** |
| F-02 隔离只是标签 | DictAdmission 四道防线 | **RESOLVED** |
| F-03 空模板 ACTIVE | Status.TEMPLATE + 空内容通用规则 | **RESOLVED** |
| F-07 文案 7 本 vs 4 本 | 去硬编码，全部取真实值 | **RESOLVED** |
| F-04 预算有效上限 143 | 本轮不处理（不在任务书范围） | **NOT IN SCOPE** |
| F-05 无线索派生 = 生成器子集 | 本轮不处理（S7 冻结） | **NOT IN SCOPE** |
| F-06 79.5% 矩阵骨架 | 本轮不处理（S7 冻结） | **NOT IN SCOPE** |
| F-08 三处闸门不统一 | 同 F-01，已收口 | **RESOLVED** |
| F-09 alnum 单条 hex 残留 | 本轮不处理（S7 冻结） | **NOT IN SCOPE** |
| F-10 停用资产仍随包 | 本轮不处理（设计如此） | **NOT IN SCOPE** |

---

## 12. 回滚方式

```bash
cd /workspace/wpaforge

# 回到整改前（1.9.81 / d0cb746）
git reset --hard rollback-pre-dict-gate-20261205

# 或只回滚代码，保留报告
git revert 14c368e
```

**main 未受影响**，始终是 `44754a0`。

---

**等验收，未合并 main。**
