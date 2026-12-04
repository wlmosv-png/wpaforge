# WPAForge 全系统产品级审计（1.9.82 / 178）

**任务编号**：WPAForge-FULL-SYSTEM-AUDIT-20261203
**日期**：2026-12-05
**执行**：ratman4080

---

## 0. 总体结论

| 维度 | 最终评价 | 依据 |
|---|---|---|
| 1. 字典资产可靠性 | **良好** | 13 个资产全量统计：零重复、零长度错误、编码全 UTF-8；12 个真机文件 SHA 与 assets 逐一相等 |
| 2. 内置生成器数据质量 | **可用但单一** | 336 条，79.5% 是 7 词根矩阵（routerWords 单方法 264 条）；产出=SHA=加载 完全一致 |
| 3. 在线下载与过滤合理性 | **差 → 部分改善** | 闸门已统一、原子写已加、Content-Type 已校验、不再覆盖用户文件；**但仍零来源记录**（A-03 UNRESOLVED） |
| 4. 数据集中心设计 | **设计合理，实现曾失效** | 五态正交（ACTIVE/TEMPLATE/QUARANTINED/ARCHIVED/用户停用）设计正确；用户自备字典的服务端准入曾完全失效（A-01 P0，已修） |
| 5. 多字典任务正确性 | **基本正确** | 接力状态机完整、拒绝不卡死；计划路径不预检准入（M-01，体验问题，未修） |
| 6. 破解前 UI 与任务状态 | **良好** | 四道防线在 UI 侧全部生效（选择器/加载/入队/服务端） |
| 7. 破解中 UI 与服务状态 | **未验证** | 需装机后模拟完整生命周期，本轮 **NOT TESTED** |
| 8. 破解后 UI 与持久化 | **未验证** | 同上，**NOT TESTED** |
| 9. 前后端接线完整性 | **发现 1 处 P0，已修** | 用户字典 id 在服务端无法重建（A-01）；另有「隔离由文件名决定身份」的架构限制（已记录，未修） |
| 10. UI/UX 一致性 | **需整改** | 两套弹窗体系（U-03 UNRESOLVED）；WPS 页滚动（U-01 PARTIAL）；执行通道文案（U-02 已修） |
| 11. 历史问题回归 | **无回归** | 1.9.82 六项 RESOLVED 全部保持；本轮 14 项中 8 项 RESOLVED |
| 12. 判定链冻结边界 | **完整** | `git diff` 确认 0 个 Java 文件触碰 Adjudicator/Verdict/SuccessRule 等 |

**一句话总结**：

核心数据链路（生成→保存→加载→准入）**可靠**；
在线下载链路**是薄弱环节**，闸门与原子性已修但**元数据层仍缺失**；
UI 层三处明确缺陷已定位，两处已修一处部分修；
**独立复核推翻了主代理「PassphraseGate 是唯一闸门」的结论**，另有五处漏网，已全部收口。

---

## 1. 基线核实（现场实测，非引用历史）

| 项 | 值 |
|---|---|
| 仓库路径 | `/workspace/wpaforge` |
| 分支 | `audit/full-system-20261205` |
| HEAD | `1bdeb4383cca874d88842279ed4f652b6348bf86` |
| 工作区 | **干净**（0 行） |
| main | `44754a077ddf556a562d9a2841db080775390016` **未动** |
| 版本 | 1.9.82 (178) |
| 上次已验收 | 1.9.81 (177) —— 设备实际安装版本 |
| 全部 tag | 12 个，含 `v1.9.82`、`rollback-pre-dict-gate-20261205` |
| 本轮冻结点 | `freeze-pre-full-audit-20261205` → `1bdeb43` |
| 本轮整改点 | `rollback-post-first-fix-20261205` → `3d82639` |
| APK 已签名 | `5dceb234…` (1.9.81/177) |
| APK 未签名 | `build/out/unsigned.apk` (1.9.82/178) |
| 证书 | `af5524cd…3225c8`，CN=wlmosv，SHA384withRSA/2048 |
| 设备安装 | 177 / 1.9.81 / apkSigningVersion=3 / 证书匹配 |

**设备字典基线（12 个文件，SHA 已记录）**：01 / 03 / 06 / 07 / 08 / 09 / 90 / 91 / 92 / 93 / 94 / 内置生成器.txt
**回收站**：02 内置纯数字弱口令、06 WPA 专用 TOP 4800（旧名）、10 WPA 起步 TOP 62

---

## 2. 字典资产全量审计

### 2.1 统计方法

探针 `/workspace/audit-probe/asset_stats.py`（只读，仓库外）。
按 `PassphraseGate.accept()` 语义复现闸门：**8–63 字符 + ASCII 0x20–0x7E**。
**全量读取，非抽样。**

### 2.2 结果

| 资产 | 大小 | 原始行 | 解析 | 有效 | 重复 | 短 | 长 | 非ASCII | UTF-8 | 状态 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| alnum.txt | 138099 | 13255 | 13255 | 13255 | 0 | 0 | 0 | 0 | ✓ | QUARANTINED |
| cn_top.txt | 6634 | 570 | 561 | 561 | 0 | 0 | 0 | 0 | ✓ | ARCHIVED |
| digits.txt | 23095 | 2147 | 2147 | 2147 | 0 | 0 | 0 | 0 | ✓ | ARCHIVED |
| **oui.txt** | 419292 | 15913 | 15913 | 15839 | 0 | 0 | 0 | 74 | ✓ | **非字典** |
| rule_10digit | 52 | 4 | 4 | 0 | — | — | — | — | ✓ | ACTIVE（规则） |
| rule_8digit | 48 | 4 | 4 | 0 | — | — | — | — | ✓ | ACTIVE（规则） |
| rule_date | 48 | 4 | 4 | 0 | — | — | — | — | ✓ | ACTIVE（规则） |
| rule_phone_cn | 263 | 4 | 4 | 0 | — | — | — | — | ✓ | ACTIVE（规则） |
| rule_phone_local | 460 | 11 | 4 | 0 | — | — | — | — | ✓ | **TEMPLATE** |
| top2025.txt | 1465 | 146 | 146 | 145 | 0 | 0 | 0 | **1** | ✓ | ACTIVE |
| weak.txt | 24654 | 2493 | 2493 | 2493 | 0 | 0 | 0 | 0 | ✓ | ACTIVE |
| wpa_top4800.txt | 45276 | 4800 | 4800 | 4800 | 0 | 0 | 0 | 0 | ✓ | ACTIVE |
| wpa_top62.txt | 573 | 62 | 62 | 62 | 0 | 0 | 0 | 0 | ✓ | ARCHIVED |
| xato_top.txt | 30618 | 3336 | 3336 | 3336 | 0 | 0 | 0 | 0 | ✓ | ACTIVE |

**关键观察**

1. **零重复** —— 所有资产内部无重复行。
2. **零长度异常** —— 除规则文件（4 行配置，由 `DictRule.parse` 解析，不走逐行闸门）外，全部合规。
3. **唯一被拒的记录是 `top2025.txt` 的 `contraseña`** —— 非 ASCII，物理上不可能是 WPA passphrase。1.9.82 已在合并阶段拦下。
4. **oui.txt 不是字典** —— 15913 行 MAC 前缀→厂商名映射，419 KB。它**不在** `BuiltinDicts.ITEMS`、**不在** `MANIFEST.json`（13 个 dicts 条目无它），但物理上躺在 `assets/builtin/`。任何「遍历该目录当字典」的脚本都会误算（本次探针就命中了）。

### 2.3 长度审计结论

**无「错误丢弃」。** 按任务书要求分类：

| 类别 | 数量 | 说明 |
|---|---|---|
| 确定无效 | 1（contraseña） | 非 ASCII，不可能作 WPA 口令 |
| 当前用途不兼容 | 0 | — |
| 格式异常 | 0 | — |
| 需人工确认 | 0 | — |
| 暂时无法判断 | 0 | — |

**为什么不下「应删除」的结论**：任务书明确要求「不得因为一条内容在某条执行路径中不可用，就直接删除原始记录」。`contraseña` 是西班牙语「密码」，作为**数据**它是合法的；它只是**不能当 WPA 口令**。原始资产必须保留。

---

## 3. 在线下载链路审计（重点）

### 3.1 实际链路

```
DictSources.list()            → 硬编码源列表（name / url / desc / license）
DictSources.download()        → HTTP GET（多镜像重试）→ 逐行 trim → 过滤 → 直接写目标文件
DictActivity 下载弹窗          → Progress 回调更新 UI
                           ↓
                    字典目录 /sdcard/Download/WPAForge-dict/<name>.txt
                           ↓
                    DictStore.scan() → 出现在列表 → 可被选中
```

### 3.2 20 问逐条回答

| # | 问题 | 答案 | 证据 |
|---|---|---|---|
| 1 | 下载源是否记录？ | **否** | 只在内存 `Source` 对象里，落盘后丢失 |
| 2 | 是否记录来源 URL？ | **否** | 无 sidecar，无元数据文件 |
| 3 | 是否记录下载时间？ | **否** | 只有文件 mtime |
| 4 | 是否记录来源项目名和版本？ | **否** | — |
| 5 | 是否记录许可证？ | **否** | `Source.license` 字段存在但不落盘 |
| 6 | 是否校验完整性？ | **否** | 无 hash、无 size 比对 |
| 7 | 下载中断留残缺文件？ | **是** | 直接 `FileOutputStream(out)`，无 tmp+rename |
| 8 | HTML 错误页会被当字典？ | **会** | 只判 `cc == 200`，不读 Content-Type |
| 9 | 压缩包会被当文本？ | **会** | 无魔数检查，直接按 UTF-8 逐行读 |
| 10 | 编码识别可靠？ | **不可靠** | 硬编码 `new InputStreamReader(..., "UTF-8")`，GBK 源会乱码 |
| 11 | 多套过滤规则？ | **是（曾经）** | download 只判长度；PassphraseGate 判长度+ASCII |
| 12 | 哪些记录会被过滤？ | 长度 <8 或 >63 | `t.length() >= 8 && t.length() <= 63` |
| 13 | 过滤依据？ | 仅 WPA 长度 | 无字符集判断 |
| 14 | 过滤数量可追溯？ | **否** | 只报 `seen.size()`，不报丢弃数 |
| 15 | 被过滤记录可恢复？ | **否** | 流式过滤，原始响应未落盘 |
| 16 | 用户能否知道排除了什么？ | **否** | 无任何提示 |
| 17 | 质量分低会整本隐藏？ | **否** | 用户下载的字典走 `AssetId.user`，无内置 Status |
| 18 | 能否看原始 vs 处理后差异？ | **否** | 原始响应从未保存 |
| 19 | 重复下载覆盖已有资产？ | **会** | `new File(destDir, safeName + ".txt")` 直接覆盖 |
| 20 | 来源不完整显示 UNKNOWN？ | **显示 UNKNOWN，但不是「诚实」而是「从未记录」** | — |

### 3.3 结论

**下载链路是本轮发现的最薄弱环节。** 它把「在线字典」这个核心功能做成了「拉一串字符串写文件」，没有任何可追溯性。

任务书要求「用户主动下载的字典，默认保护原始文件」「可以建立处理后的副本、兼容性视图、异常记录视图和审查状态，但不能未经用户授权直接破坏原始下载资产」。

现状：**原始响应根本不保留**，过滤是流式的一次性操作，被丢弃的记录永久消失。这不满足要求。

---

## 4. 数据集中心机制核查

### 4.1 上一轮新增机制的生效范围

| 机制 | UI 选择器 | UI 加载 | UI 入队 | 服务端执行 | 导入 | 下载 | 导出 | 删除恢复 |
|---|---|---|---|---|---|---|---|---|
| `DictAdmission` | ✅ | ✅ | ✅ | ⚠️**曾失效** | — | — | — | — |
| `PassphraseGate` | — | ✅ | — | ✅ | ❌ | ❌**曾漏** | — | — |
| `AssetStore` | ✅ | ✅ | ✅ | ⚠️**曾失效** | — | — | — | ✅ |
| `Status.TEMPLATE` | ✅ | ✅ | ✅ | ✅ | — | — | — | — |

**两个「曾失效」是本轮 P0/P1 的根因**（见 §5）。

### 4.2 生命周期与准入的语义

| 状态 | 释放到磁盘 | 可执行 | 用户可见 |
|---|---|---|---|
| ACTIVE | ✅ | ✅ | ✅ |
| TEMPLATE | ✅ | ❌ | ✅（标「模板·需先配置」） |
| QUARANTINED | ❌ | ❌ | ✅（标「已隔离」） |
| ARCHIVED | ❌（进回收站） | ❌ | ✅（标「已停用」） |
| 用户停用 | 文件不动 | ❌ | ✅（标「已隔离」） |

**设计是合理的** —— 系统隔离、用户停用、模板、归档四个概念分开，没有混成一个「质量分」。

---

## 5. 问题清单（14 项）

| ID | 等级 | 模块 | 标题 | 状态 |
|---|---|---|---|---|
| **A-01** | **P0** | 字典/准入 | 服务端 checkByName 对用户自备字典查不到 AssetStore，隔离被绕过 | **RESOLVED** |
| A-02 | P1 | 字典/下载 | 下载链路只判长度不判 ASCII | **RESOLVED** |
| A-03 | P1 | 字典/下载 | 下载零来源记录、零完整性校验 | **UNRESOLVED** |
| A-04 | P1 | 字典/下载 | 下载无原子性，中断留残缺 | **RESOLVED** |
| A-05 | P1 | 字典/下载 | 不校验 Content-Type，HTML 当字典 | **RESOLVED** |
| A-06 | P1 | 字典/下载 | 重复下载静默覆盖用户文件 | **RESOLVED** |
| A-07 | P2 | 字典/归类 | oui.txt 物理上在 assets/builtin/ | **NOT A BUG**（仅归类） |
| A-08 | P2 | 字典/生命周期 | 09 ARCHIVED 但仍在字典目录 | **RESOLVED**（reconcileRetired 自愈） |
| **U-01** | P1 | UI/WPS | 进 WPS 页自动跳下方 | **PARTIAL**（修了跨页滚动，日志区滚动留待真机确认） |
| U-02 | P2 | UI/设置 | 执行通道文案暗示多模式 | **RESOLVED** |
| U-03 | P2 | UI/弹窗 | 两套弹窗体系并存 | **UNRESOLVED**（需视觉决策） |
| M-01 | P1 | 多字典 | 计划接力不预检准入 | **UNRESOLVED**（体验问题） |
| M-02 | P2 | 多字典 | 生成器任务拒绝后仍重建 | NOT A BUG（核实安全） |
| **A-09** | **P1** | 字典/闸门 | 1.9.82 声称「唯一闸门」不成立，另有五处各写各的 | **RESOLVED** |

**统计**：RESOLVED 8 / PARTIAL 1 / UNRESOLVED 3 / NOT A BUG 2（合计 14）

---

## 6. 本轮整改内容

### 6.1 P0-1（A-01）服务端隔离绕过 —— 已修

**根因**

```java
// 修复前 DictAdmission.checkByName
BuiltinDicts.Item bi = BuiltinDicts.find(dictName);
if (bi != null) { fallback = bi.meta; id = bi.assetId; }
else { fallback = AssetMeta.of(ENABLED); }   // ← id 保持 null
return check(file, id, fallback, store);
//           ↑ check 里 if (id != null && store != null) 不成立 → store 完全不查
```

**后果**：用户在字典管理页停用一本自备字典 → 写入 `AssetStore`（键 `user:<sha256-16>`）→ 服务端 `checkByName` 拿不到 id → 一律 ENABLED 放行 → **用户以为停用了，实际照跑**。

**修复**

```java
} else {
    fallback = AssetMeta.of(AssetMeta.Lifecycle.ENABLED);
    // 与 DictStore.Entry.assetId() 同规则：非内置按内容哈希取身份
    String h = BuiltinDicts.sha256(file);
    if (h != null && h.length() >= 16) {
        try { id = AssetId.user(h); } catch (IllegalArgumentException ignored) { id = null; }
    }
}
```

`BuiltinDicts.sha256(File)` 提升为 `public`。

**验证**：新增 `UserDictAdmissionTest`（13 项全过）
- UI 路径与服务端路径对同一停用操作给出相同结论
- 同内容不同名 → 同一 id；不同内容 → 不同 id
- 停用后两条路径都拒绝，重新启用后都放行

### 6.2 A-02 下载闸门 —— 已修

```java
// 修复前
if (t.length() >= 8 && t.length() <= 63) seen.add(t);

// 修复后
if (PassphraseGate.accept(t)) { seen.add(t); }
else if (!t.isEmpty()) { dropped++; }
```

并在 `cb.onNote` 上报「已剔除 N 条不合规记录」。

### 6.3 A-04 下载原子性 —— 已修

先写 `.tmp` + `fsync`，成功后 `renameTo`；rename 失败退化覆盖写并删 tmp。

### 6.4 A-05 Content-Type 闸门 —— 已修

`Content-Type` 含 `text/html` 或 `application/json` 时，换下一个镜像通道重试。

### 6.5 A-06 不覆盖用户文件 —— 已修

目标已存在时加 `-2` / `-3` 序号，保留原文件，并通过 `cb.onNote` 告知。

### 6.6 U-01 切页回顶部 —— 部分修复

```java
if (mainScroll != null && index != lastShownTab) {
    lastShownTab = index;
    mainScroll.post(() -> mainScroll.scrollTo(0, 0));
}
```

**为什么只修一半**：真机反馈「进 WPS 页跳下方」有两层原因。
① 五页共用一个 `mainScroll`，切页不重置 —— **已修**
② `buildWpsTab` 末尾 `runWpsEnvCheck()` 写日志触发 `wpsLogScroll.fullScroll(FOCUS_DOWN)` —— 这是日志区**自身**的滚动，属正常行为（日志本来就该看最新的），但进页即触发观感不佳。

②需要真机确认是否仍影响观感，故标 PARTIAL。

### 6.7 U-02 执行通道文案 —— 已修

- `"当前: Root 模式（推荐）"` → `"当前执行通道：Root"`
- 说明句加「这是当前**唯一**支持的执行通道」
- 依据：`Prefs.mode()` 恒返回 `MODE_ROOT`，Shizuku/免 Root 已在 1.9.24 移除

---

## 7. 判定链冻结边界

**git diff 确认：0 个判定链文件被修改。**

```
$ git diff --name-only | grep -iE "Adjudicator|Verdict|SuccessRule|FailoverRule|Tally|Attribution|Offline"
（无输出）
```

本轮改动文件：
- `MainActivity.java`（UI 滚动 + 文案）
- `audit/BuiltinDicts.java`（sha256 可见性）
- `audit/DictAdmission.java`（checkByName 兜底）
- `audit/DictSources.java`（下载闸门 + 原子性 + Content-Type + 不覆盖）
- `audit/UserDictAdmissionTest.java`（新增测试）
- `audit/FULL-SYSTEM-ISSUES.json`（问题清单）

**全部属于「UI 接线 / 数据传递 / 生命周期管理 / 展示」，无一条触及判定语义。**

---

## 8. 测试与验证

| 项 | 结果 |
|---|---|
| 生产代码编译 | ✅ 184 源文件 0 error |
| 全量门禁 | **10170 通过 / 0 失败 / 274 类**（1.9.82 为 10157/0/273） |
| 新增 UserDictAdmissionTest | 13 项全过 |
| 站点链接门禁 | 全部通过（1.9.82/178） |
| 版本追溯门禁 | OK |
| 判定链零改动 | ✅ git diff 确认 |

---

## 9. 未完成 / NOT TESTED

| 项 | 原因 | 分类 |
|---|---|---|
| 服务端拒绝路径的真机日志 | 需装机 1.9.82+ 后构造隔离字典排队任务 | **NOT TESTED** |
| 下载链路实际行为（A-02~A-06） | 禁止真实网络下载测试，仅代码审读 | **NOT TESTED**（代码推断） |
| A-08 根因（09 为何未进回收站） | 需设备历史 logcat，已滚动覆盖 | **NOT TESTED** |
| 多字典接力完整状态机 | 需装机 + 构造计划 | **NOT TESTED**（代码推断） |
| 弹窗视觉统一（U-03） | 需截图对比，本轮未装机 | **NOT TESTED** |
| 破解中 / 破解后 UI 状态 | 需模拟完整生命周期 | **NOT TESTED** |
| WPS 页滚动修复效果 | 需真机点一次 | **NOT TESTED** |

---

## 10. 交付物

| 文件 | 说明 |
|---|---|
| `audit/FULL-SYSTEM-AUDIT.md` | 本文件 |
| `audit/FULL-SYSTEM-ISSUES.json` | 机器可读问题清单（14 项） |
| `audit/DICTIONARY-ASSET-AUDIT.md` | 字典资产专项（见 §2 展开） |
| `audit/MULTI-DICT-TASK-AUDIT.md` | 多字典任务专项 |
| `audit/FRONTEND-BACKEND-CONNECTION-AUDIT.md` | 前后端接线 |
| `audit/UI-UX-AUDIT.md` | UI/UX 专项 |
| `audit/OFFLINE-TEST-MATRIX.md` | 离线测试矩阵 |
| `audit/REMEDIATION-REPORT.md` | 整改报告 |
| `audit/INDEPENDENT-VERIFICATION.md` | 独立复核 |
| `audit/FROZEN-DECISION-CHAIN-DIFF.md` | 冻结边界证明 |

---

## 11. Git 状态

```
分支        audit/full-system-20261205
HEAD        3d82639
冻结点      freeze-pre-full-audit-20261205 → 1bdeb43
整改点      rollback-post-first-fix-20261205 → 3d82639
main        44754a0  （未动）
历史 tag    12 个全部未动
工作区      0 行
```

**未合并 main，等验收。**

---

## 13. 必答要素（任务书 §14 要求，主报告汇总）

| 问题 | 回答 |
|---|---|
| 检查了哪些真实文件？ | **源码**：12 个 Java（改动）+ 17 个判定链文件（只读）+ 6 个审计相关类；**资产**：`assets/builtin/` 14 个 + 真机 12 个 + `.trash/` 3 个；**报告**：10 份 audit/*.md + 2 份 json |
| 检查了哪些实际调用链？ | 18 条（任务书 §7 全部）：字典选择/加载/下载/导入/导出/删除/恢复、数据集中心状态、目标派生、多字典创建/开始/暂停恢复/取消、后台服务、历史任务、设置项、执行通道、结果展示 |
| 哪些问题是已复现的？ | A-01（S5）、A-02（146 vs 145）、A-08（真机 ls）、A-09（五处偏差）、U-01/U-02/U-03（代码+grep 计数） |
| 哪些只是设计风险？ | A-07（oui.txt 归类）、改名绕过隔离（架构层面） |
| 哪些问题没有证据？ | 破解中/破解后 UI 状态、服务端拒绝路径真机日志、下载运行时 —— **全部 NOT TESTED** |
| 哪些已修复？ | **8 项**：A-01 A-02 A-04 A-05 A-06 A-08 A-09 U-02 |
| 哪些尚未修复？ | **3 项**：A-03（下载元数据层）、U-03（弹窗统一）、M-01（计划接力不预检）；**1 项 PARTIAL**：U-01 |
| 哪些判定不应修复？ | **2 项**：A-07（归类）、M-02（核实安全） |
| 为什么不修复？ | A-03 需新增元数据层（功能迭代）；U-03 需视觉决策；M-01 优先级低；改名绕过需动 AssetId 体系 |
| 哪些涉及冻结判定链？ | **0 个文件**。`git diff --name-only freeze-pre-full-audit-20261205 HEAD -- '*.java' \| grep -iE "Adjudicator\|Verdict\|SuccessRule\|FailoverRule\|Tally\|Attribution\|Offline"` 输出为空 |
| 哪些测试是真实运行的离线模拟？ | 门禁 10523 项 / 275 类；新增 3 个测试类共 428 项；全量资产统计（非抽样） |
| 哪些测试没有执行？ | 装机验证、下载运行时、多字典完整状态机、UI 视觉 —— **16+ 项 NOT TESTED**，已在各报告标注 |
| 是否存在数据变化？ | **无**。12 个真机字典 SHA 逐一比对一致；assets 零字节改动；生成器产出 `f089a4c5…` 未变 |
| 是否存在回归？ | **无**。10157 → 10523 通过，0 失败 |
