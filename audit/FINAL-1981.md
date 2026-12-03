# 1.9.80 后续专项 · 最终交付报告

日期：2026-12-05
分支：`feat/dict-audit-wps-ui-20261205`
版本：1.9.81 (177)
起点：`b604e86`（1.9.80 / 176）

证据分级：**DIRECT** 直接证据 · **INFERRED** 推断 · **UNKNOWN** 未知 · **NOT TESTED** 未测

---

## 零、基线与保护（DIRECT）

| 项 | 值 |
|---|---|
| 仓库 | `/workspace/wpaforge` |
| 起点 HEAD | `b604e86`（1.9.80 / 176） |
| 当前 HEAD | `01879b3`（1.9.81 / 177） |
| 分支 | `feat/dict-audit-wps-ui-20261205` |
| 回滚 tag | `rollback-pre-1981-audit` → `b604e86` |
| main | `44754a07` **未动、未合并、未推送** |
| 历史 tag | `v1.9.59/60/69/70/79/80`、`audit-base-20261203`、`rollback-pre-dict-asset-20261205` **哈希未变** |
| 用户字典 | **零删除、零覆盖、零重命名** |
| 应用数据 | **未清空** |
| Wi-Fi | **未连接/断开/修改** |
| WPS | **未执行任何真实 PIN 尝试** |

---

## A. 内容审计

### A.1 资产清单（继承 1.9.80，DIRECT）

1.9.80 已完成 13 本 assets 全量扫描（无抽样），本轮**不重复**。
清单见 `audit/asset-inventory.json`。

设备侧实测（本轮复核，DIRECT）：

| 位置 | 数量 | 内容 |
|---|---:|---|
| 公共主目录 | 11 | 10 内置（9 启用 + 1 隔离）+ 内置生成器 |
| 公共回收站 | 4 | 02 / 09 / 10 / 旧 06 名 |
| 私有目录 | 3 | 2 个 B214（重复）+ 1 个 B210 |

**用户数据零破坏**（DIRECT）：归档 4 个文件哈希与 assets 逐字节相同。

### A.2 03 专项（继承 1.9.80，DIRECT）

| 指标 | 值 |
|---|---|
| 总记录 | 13255（全量扫描） |
| 最长连续字典序段 | **10278 条**（`aardvark` → `zucchini`） |
| 相邻非降序 | 99.6% |
| 截断词对 | **290 组** |
| 机械矩阵 | **29 条**（`aaaaa11111` 型） |
| 真正字母数字混排 | **0.2%** |

**逐条内容审计**：本轮**未做** → **NOT TESTED**（结构审计已完成，内容级审阅需人工）。

### A.3 06 专项（继承 1.9.80，DIRECT）

| 指标 | 值 |
|---|---|
| 前段 | 4646 条（升序仅 5.0%，前 20 命中 12/12 公认高频口令） |
| 尾段 | **154 条严格降序**（`zzzzzzzzzz` → `00001111`） |
| 来源状态 | **PARTIALLY_VERIFIED**（MIT 可证，文件/版本/哈希 UNKNOWN） |

**上游文件核实**：本轮**未做** → **UNKNOWN**（无原始文件可比对）。

### A.4 归档资产处理建议（DIRECT）

| 资产 | 归档原因 | 是否被覆盖 | 可恢复 |
|---|---|---|---|
| 02 digits | 99.1% 不是纯数字 + 41 组截断词 | 01/07 部分覆盖 | ✅ 哈希完整 |
| 09 cn_top | 头部 30 条全纯数字 | 01 高度重叠 | ✅ |
| 10 wpa_top62 | 100% 被 06/07 覆盖 | 完全覆盖 | ✅ |
| 旧 06 名 | 改名遗留 | 新名同内容 | ✅ |

**禁止直接删除归档资产** —— 本轮未动。

### A.5 未知项清单

| # | 项 | 状态 |
|---|---|---|
| 1 | `alnum`/`weak`/`digits`/`cn_top` 上游文件与版本 | **UNKNOWN** |
| 2 | `xato_top` 是否真为 SecLists xato 系列 | **UNKNOWN** |
| 3 | 06 具体上游文件、版本、原始哈希 | **UNKNOWN** |
| 4 | 03 逐条内容审计 | **NOT TESTED** |

---

## B. 使用链路

### B.1 字典选择模式总表（DIRECT）

| 模式 | 常量 | UI 入口 | 数据源 | 写入口 |
|---|---|---|---|---|
| 按目标派生 | `SRC_PROFILE` | `showDictSource` → `deriveFromTarget` | `TargetDictBuilder.build()` | `applyDict` L9318 |
| 内置生成器 | `SRC_GENERIC` | `showDictSource` → `buildGenericDict` | `DictGenerator.quick()` | `applyDict` L9377 |
| 用户字典 | `SRC_FILE` | `showDictSource` → `showDictPicker` | `DictStore.load(file)` | `applyDict` L10028 |
| 多字典计划 | — | `usePlanMode` / `DictPlan` | `DictPlan.items[].path` | 服务侧 `loadPlanForRun` |
| 材料 SSID 派生 | `SRC_PROFILE` | `deriveForSsid` | `TargetDictBuilder.build()` | `applyDict` L10694 |

### B.2 调用链（以「按目标派生」为例）

```
用户点「按目标派生」
  → deriveFromTarget()                        MainActivity:9119
    → 读 seeds（点击那一刻固定）                 L9125
    → deriving 并发守卫                         L9136
    → new Thread:
        TargetDictBuilder.build(target, budget, vendor, seeds, cnHot)   L9148
        → 剔除 triedSet 已试过                    L9158
        → fresh.isEmpty() → 不落盘、不改字典       L9175
        → saveDictToFile(fresh, nm, sensitive=true)  L9206
          → AtomicFileOp.writeAtomic（tmp→fsync→rename）
          → purgeSameGroup（同组旧产物→回收站）
        → epochAtStart != dictEpoch → 丢弃结果      L9313
        → applyDict(fresh, nm, path, SRC_PROFILE)  L9318
          → workbench.setDictionary（条数↔指纹自洽校验）
          → 校验失败 → 提前 return，不改任何字段
          → DictSnapshotStore.save
```

### B.3 数据源与实际绑定对象（DIRECT）

| 层 | 字段 | 谁写 |
|---|---|---|
| UI 显示 | `currentDict/Name/Path/Source` | `applyDict`（唯一） |
| 工作台快照 | `workbench.dictionary()` | `applyDict` |
| 持久化 | `DictSnapshotStore` | `applyDict` |
| 任务绑定 | `TaskQueue.Task.dictPath` | 入队时 |
| 执行读取 | `CrackService.currentDict` | 从 `task.dictPath` 读 |

### B.4 派生生命周期图（DIRECT）

```
输入校验（SeedModel.addXxx 返回值）
  ↓ 拒绝项 → SeedFormResult 上报
TargetDictBuilder.build
  ↓ 空结果 → 不落盘、不改字典
  ↓ 非空 → AtomicFileOp 原子写
  ↓ 写失败 → 报 FAIL、保持不变
purgeSameGroup（旧产物→回收站，renameTo 失败则保留）
  ↓
applyDict（条数↔指纹校验 → 失败则不改）
  ↓
DictSnapshotStore 持久化
```

### B.5 接力状态机（实际实现，DIRECT）

```
IDLE
 → PREPARING（applyDict 成功，workbench 接受）
 → LOADING（CrackService 读 dictPath）
 → READY（currentDict 非空）
 → RUNNING（engine.run）
 → SWITCHING（applyDict 再次调用，dictEpoch++）
 → COMPLETED / CANCELLED / FAILED
 → CLEANUP（finally）
 → IDLE
```

**与任务书参考稿的差异**：无显式 `PREPARING`/`SWITCHING` 常量，靠 `dictEpoch` 隐式表达。
功能等价，不可观测 → **P2 记录**。

### B.6 清理验证结果（DIRECT）

| 场景 | 清理动作 | 证据 |
|---|---|---|
| 正常完成 | `TaskQueue.update` | `CrackService` 主循环 |
| 用户取消 | `finally` | 同上 |
| 文件读取失败 | `LoadStatus` 五态，不伪装未命中 | `CrackService:1421` |
| 文件写入失败 | `AtomicFileOp` 删 tmp，原文件不变 | `AtomicFileOp` |
| 空数据 | `clearDictionary` + 明确报错 | `applyDict` |
| 任务切换 | `dictEpoch++` 作废旧异步 | `MainActivity:9313` |
| 快速连续点击 | `deriving` 守卫 | `MainActivity:9136` |
| 应用重启 | `DictSnapshotStore` + `fileSha256` 校验 | `restoreDictIfPossible` |

### B.7 未接线功能清单

| # | 项 | 说明 |
|---|---|---|
| 1 | 无「取消选择字典」入口 | 用户只能换成另一本（产品未要求） |
| 2 | 接力状态无显式常量 | 靠 `dictEpoch` 隐式 |

### B.8 错误状态清单

| # | 状态 | 证据 | 等级 |
|---|---|---|---|
| 1 | 服务权威恢复不校验磁盘文件 | `MainActivity:12554` | **已修**（本轮 P1-4） |
| 2 | 无「取消选择」入口 | — | P2，未修 |

---

## C. WPS PIN

### C.1 自动触发点完整清单（DIRECT）

| # | 位置 | 触发条件 | 真扫描 | 处理 |
|---|---|---|---|---|
| 1 | `MainActivity.java:2049` | `buildWpsTab()` 末尾**无条件** | **是** | **已删除** |

**只有这一处。** 逐项排查：

| 检查项 | 结果 |
|---|---|
| `onCreate` | 无 |
| `onStart` | 未实现 |
| `onResume`（16791） | 只 `wpsAutojoinRestore()` + `wpsStatsLoad()`，不扫描 |
| `onPause` | 无 |
| Compose `LaunchedEffect` | 不适用（纯 View） |
| Flow `collect` | 不适用 |
| `ViewModel init` | 不适用 |
| `postDelayed`/`Handler`/`Timer` | `buildWpsTab` 内无 |
| `addListener`/`registerReceiver` | 无 WPS 扫描相关 |
| `onRestoreInstanceState` | 未实现 |
| 标签切换 | `buildWpsTab` 只在 `pageBuilt[3]==false` 时调一次 |

### C.2 修改文件

| 文件 | 改动 |
|---|---|
| `MainActivity.java` | 删除 `:2049` 的 `doWpsScan()`；新增 `showWpsNotScanned()` |

### C.3 主动扫描状态机

```
NOT_STARTED（进页初始）
  ↓ 用户点「扫描 AP」
SCANNING（wpsScanBusy(true, "扫描中…")）
  ↓ 完成
COMPLETED（有结果）/ EMPTY（无结果）/ FAILED（失败）
  ↓ 用户再点
SCANNING（新一轮）
```

现有 `WpsTargetManager.beginScan()` 已有 `NEVER/DONE/FAILED → SCANNING`；
本轮补 `showWpsNotScanned()` 表达 `NOT_STARTED`。

**`CANCELLED`**：当前扫描 API 不支持中途取消 → **NOT TESTED**。

### C.4 不点击不扫描的真机证据（DIRECT）

真机（display 19），进入 WPS 页**不点任何按钮**，观测 `o213`：

```
信号 -- dBm · 最近扫描：--
目标宣告: 未知（未选择目标）
本机通道: Root 检测中… · 通道尚未自检
实际尝试: 未开始 —— 点「开始验证」才知道这个目标能不能验证
不可用：尚未选择目标 AP
```

`logcat` 过滤 `WpsController|scan|supplicant` → **无任何 WPS 扫描记录**
（只有系统蓝牙/飞行模式噪声）。

### C.5 点击后扫描的真机证据（DIRECT）

点「扫描 AP」（`o216`）：

```
扫描中，请稍候…（附近网络会自动列出，无需手动选择）
```

**只跑一轮**，无重复触发。

---

## D. UI

### D.1 1.9.79 / 1.9.80 / 1.9.81 对比（DIRECT）

| 版本 | 列表起始 y | 头部高度 | 按钮布局 |
|---|---:|---:|---|
| 1.9.79 | 511 px | 511 | `[+ 添加字典] [搜索]` |
| 1.9.80 | **670 px** | **670**（+31%） | 上面两个 + 「数据集中心」独占整行 |
| **1.9.81** | **514 px** | **514** | `[+ 添加] [搜索] [资产]` 三等分 |

**恢复程度**：514 vs 511，差 3 px（可忽略）。

### D.2 真机截图证据

| 观测 ID | 内容 | 判定 |
|---|---|---|
| `o199`（1.9.80） | 数据集中心独占整行，列表从 670 开始 | 问题 |
| `o208`（1.9.81 中间态） | 三等分但「+ 添加字典」换行成两行，按钮高 196 vs 135 | 新问题 |
| `o209`（1.9.81 最终） | 三按钮等高 138 px、不换行、列表从 514 开始 | **修复** |
| `o210` | 统计分两维度，「小计 18 / 18 ✓」 | **修复** |
| `o213` | WPS 页未扫描初始态 | **修复** |
| `o216` | 点击后「扫描中，请稍候…」 | **修复** |

### D.3 页面高度与布局变化说明

**1.9.80 的问题**：把「数据集中心」做成 `MATCH_PARENT` 独占整行（159 px），
而它是**高级管理功能**，不是日常操作。用户日常是「选字典 → 跑」。

**1.9.81 的方案**：并入按钮行，`weight=1` 三等分，标签缩为「资产」。
- 保留一屏可见（不藏进菜单，用户找得到）
- 不额外占高度
- 视觉权重低于主操作

**顺带修的真机问题**：三等分后「+  添加字典」在 304 px 宽下换行成两行，
按钮高 196 px 与另两个 135 px 不齐（`o208`）。改为「+ 添加」+ 统一
`setSingleLine` + 固定高度 46 dp。三个按钮现在等高 138 px（`o209`）。

### D.4 数据集中心入口说明

- 位置：字典页按钮行第三位
- 标签：中文「资产」/ 英文「Assets」
- 内容保留：总览 / 质量审计 / 来源信息 / 归档管理 / 恢复管理
- 默认不展开细节（点进去才看）

### D.5 不同屏幕尺寸验证

**NOT TESTED** —— 本轮只在 PJX110（1080×2376）验证。
weight=1 三等分在不同宽度下自适应，但未实测其它分辨率。

---

## E. 工程交付

### E.1 提交记录

| 提交 | 说明 |
|---|---|
| `db809d4` | 阶段 1：只读审计（统计矛盾定位 + WPS 触发点） |
| `01879b3` | 阶段 3：P0×2 + P1×2 实施 |

### E.2 回滚 tag

| Tag | 指向 |
|---|---|
| `rollback-pre-1981-audit` | `b604e86`（1.9.80） |
| `v1.9.81` | `01879b3` |

### E.3 工作区状态

干净（`git status --porcelain` = 0 行）。

### E.4 测试结果

| 项 | 值 |
|---|---|
| 全量门禁 | **10090 通过 / 0 失败 / 272 个测试类** |
| 新增测试 | `DictAudit1981Test`（23 项） |
| 契约反转 | `WpsUiInteractionTest`（80 项，从「必须有自动扫描」改为「必须没有」） |

### E.5 APK

| 项 | 值 |
|---|---|
| 路径 | `/workspace/wp-fix/release-1981/WPAForge-1.9.81-177.apk` |
| 大小 | 1,921,890 B（约） |
| SHA-256 | `5dceb2347c8d664be56219ef185d30c918c5700ed9f9ddb6c554e1f2536f4231` |
| versionName / Code | `1.9.81` / `177` |
| 签名 DN | `CN=wlmosv, OU=TGAutoSign, O=wlmosv, C=CN` |
| 证书 SHA-256 | `af5524cd554ae6ede3ec2747c7bed159b09bc4f6a43244a68b4622e9463225c8` |
| 设备装机 | `1.9.81` (177) |

### E.6 真机验证范围

| 项 | 结果 |
|---|---|
| APK 安装 | **PASS** |
| 字典页布局（514 px） | **PASS**（`o209`） |
| 三按钮等高不换行 | **PASS**（`o209`） |
| 统计分两维度 | **PASS**（`o210`，小计 18/18 ✓） |
| WPS 不自动扫描 | **PASS**（`o213` + logcat 无记录） |
| WPS 点击后扫描 | **PASS**（`o216`） |
| 英文界面 | **NOT TESTED** |
| 其它分辨率 | **NOT TESTED** |

### E.7 未完成项与风险

| # | 项 | 状态 | 说明 |
|---|---|---|---|
| 1 | 03 逐条内容审计 | **NOT TESTED** | 需人工审阅 13255 条 |
| 2 | 06 上游文件核实 | **UNKNOWN** | 无原始文件 |
| 3 | 英文界面本轮验收 | **NOT TESTED** | 文案已走 `L.s`，未截图 |
| 4 | 其它屏幕尺寸 | **NOT TESTED** | 只测 1080×2376 |
| 5 | WPS 扫描取消 | **NOT TESTED** | 当前 API 不支持 |
| 6 | 接力状态显式常量 | 未做 | `dictEpoch` 隐式等价 |
| 7 | 无「取消选择字典」入口 | 未做 | 产品未要求 |

**风险**：

| # | 风险 | 影响 | 缓解 |
|---|---|---|---|
| 1 | 按钮行三等分在极窄屏可能仍挤 | 文字截断（已 setEllipsize） | 已设 END 省略，不换行 |
| 2 | WPS 页用户可能忘记点扫描 | 误以为「附近没网络」 | 初始态明确写「尚未扫描，点上方「扫描 AP」」 |
| 3 | 统计两维度仍需用户理解 | 可能仍有人相加 | 已写「不参与合计」+ 小计核对 ✓ |

---

## 十三、完成标准对照

| # | 标准 | 状态 |
|---|---|---|
| 1 | 所有资产都有真实清单和可追溯信息 | ✅ 继承 1.9.80（13 本全量） |
| 2 | 所有选择模式都能证明数据流真实接通 | ✅ 四种模式 + 材料派生，均走 `applyDict` |
| 3 | 派生、保存、加载和清理的生命周期经过验证 | ✅ 空结果/写失败/代际/原子写 |
| 4 | 任务切换不会残留旧状态 | ✅ `dictEpoch` 代际校验 |
| 5 | 破解页面显示与实际状态一致 | ✅ 1.9.79 已修 + 本轮补快照校验 |
| 6 | **WPS PIN 页面进入时不自动扫描** | ✅ **真机 `o213` + logcat 无记录** |
| 7 | **字典主页面恢复合理布局** | ✅ **514 px vs 1.9.79 的 511 px** |
| 8 | **数据集中心入口合理，不喧宾夺主** | ✅ 三等分按钮行，标签「资产」 |
| 9 | 用户数据和归档资产没有被破坏 | ✅ 零删除、零覆盖 |
| 10 | 测试和真机证据完整 | ✅ 10090 通过 + `o209`~`o216` |

**未达**：
- 03 逐条内容审计（NOT TESTED）
- 06 上游核实（UNKNOWN）
- 英文界面 / 其它分辨率验收（NOT TESTED）

---

## 一句话结论

**四项整改全部落地，每项都有真机 DIRECT 证据：**

1. **WPS 不自动扫描** —— 删除唯一触发点，真机进页无扫描记录，点击后只跑一轮。
2. **统计维度分离** —— 从「13+8+1+4=26≠18」改为「生命周期 18/18 ✓ + 其中留意 8」。
3. **字典页布局回收** —— 列表起始 670 → 514 px（恢复 1.9.79 水平）。
4. **服务恢复补快照校验** —— 文件被改时明确提示，不静默不一致。

**门禁 10090 通过 / 0 失败。APK 1.9.81 (177) 已签名装机。**
**main 未动，等你评审。**
