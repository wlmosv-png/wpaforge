# 阶段 1：只读审计报告

日期：2026-12-05
分支：`feat/dict-audit-wps-ui-20261205`
起点：`b604e86`（1.9.80 / 176）
回滚 tag：`rollback-pre-1981-audit`

证据分级：**DIRECT** 直接看到代码/数据 · **INFERRED** 推断 · **UNKNOWN** 未知 · **NOT TESTED** 未测

---

## 零、基线（DIRECT）

| 项 | 值 |
|---|---|
| 仓库 | `/workspace/wpaforge` |
| HEAD | `b604e86` |
| 分支 | `feat/dict-audit-wps-ui-20261205` |
| 工作区 | 干净（0 行） |
| main | `44754a07` **未动** |
| `v1.9.80` | annotated → `fa1464d` |
| `rollback-pre-dict-asset-20261205` | `ce673b0` |
| `rollback-pre-1981-audit` | `b604e86`（本轮新增） |
| APK SHA-256 | `aa245930aac497dc2bf2b3eac1f6e53e754a01f6cc1312547024be7779130a71` |
| 证书 | `CN=wlmosv, OU=TGAutoSign, O=wlmosv, C=CN` / `af5524cd…25c8` |
| 历史 tag | 全部未动 |

---

## 一、P0：统计矛盾调查（**已定量定位，DIRECT**）

### 1.1 报告的矛盾

1.9.80 数据集中心显示：

```
共 18 项数据资产
· 正常可用: 13 项
· 待审查: 8 项
· 已隔离: 1 项
· 已归档: 4 项
```

13 + 8 + 1 + 4 = **26 ≠ 18**。

### 1.2 根因（代码位置 `DictActivity.java:1102-1145`）

```java
final List<DictStore.Entry> all = DictStore.scanBoth(this);   // 14 个文件
final List<File> trashed = DictTrash.list(...);               // 4 个归档

int enabled = 0, warn = 0, quarantined = 0, archived = 0;
for (DictStore.Entry e : all) {
    switch (m.lifecycle) {
        case QUARANTINED: quarantined++; break;
        case ARCHIVED:    archived++;    break;
        default:          enabled++;     break;
    }
    if (m.needsWarning() && m.lifecycle == ENABLED) {
        warn++;                    // ← 第二个维度，与上面 switch 重叠
    }
}
archived += trashed.size();        // 4

body.append("共 " + (all.size() + trashed.size()) + " 项");   // 14 + 4 = 18
```

**三个数字来源不同**：

| 数字 | 来源 | 含义 |
|---|---|---|
| 18 | `all.size() + trashed.size()` = 14 + 4 | 文件总数 |
| 13 | `enabled`（遍历 `all`，默认分支） | 生命周期 ENABLED 的文件数 |
| 8 | `warn`（遍历同一个 `all`） | **质量/来源**维度告警数 |
| 1 | `quarantined` | 生命周期 QUARANTINED |
| 4 | `trashed.size()` | 回收站文件数 |

### 1.3 实测核对（DIRECT）

内置清单 13 项的生命周期分布（脚本实测）：

```
enabled=9  quarantined=1  archived=3  total=13
```

设备侧 `scanBoth` 返回 14 个文件 = 11 主目录 + 3 私有派生。
其中：
- 内置 13 项里有 10 个在盘上（3 个已归档的不在主目录）
- 加上 `内置生成器.txt` + 3 个派生文件 = 4 个用户/派生产物

所以 `all` = 10 + 4 = 14：
- ENABLED：9（内置）+ 4（用户/派生，meta 默认 ENABLED）= **13** ✓
- QUARANTINED：1（03） ✓
- ARCHIVED：0（都在回收站，不在 `all` 里）
- `archived += 4` → **4** ✓

`warn` 遍历 `all`，`needsWarning()` 为真的：
- 内置 ENABLED 且需警告：01（PARTIAL/UNKNOWN）、08（CLEAN/UNKNOWN）、07（PARTIAL/UNKNOWN）、06（PARTIAL/PARTIALLY） = **4**
- 用户/派生 4 个：meta 是 `ENABLED/UNKNOWN/UNKNOWN` → `needsWarning()` = true = **4**
- 合计 **8** ✓

### 1.4 结论

**这不是「统计 bug」，是「两个维度被并列展示」的设计错误。**

- `enabled/quarantined/archived` 是**生命周期**维度（互斥，可相加）
- `warn` 是**质量/来源**维度（与生命周期正交，可重叠）

把它们写成同级列表，用户自然相加 → 26。

**用户侧看不到「为什么 8 不是 13 的一部分」。**

### 1.5 修复方向（阶段 2 提交方案）

必须改成**两个独立的分组**：

```
生命周期分布（互斥，合计 = 18）：
  启用 13 · 隔离 1 · 归档 4

其中需要留意（质量/来源，与上面重叠）：
  13 个启用项里有 8 个来源不明或含可量化杂质
```

并且**不能靠改 UI 数字掩盖**：底层 `AssetMeta` 的 `needsWarning` 语义本身是对的，
错的是展示方式。

---

## 二、P0：WPS PIN 自动扫描（**已定位唯一触发点，DIRECT**）

### 2.1 自动触发点完整清单

| # | 位置 | 触发条件 | 是否真扫描 |
|---|---|---|---|
| 1 | `MainActivity.java:2049` | `buildWpsTab()` 末尾**无条件调用** | **是** |

**只有这一处。**

### 2.2 逐个排查结果（DIRECT）

| 检查项 | 结果 |
|---|---|
| `onCreate` | 无 WPS 扫描 |
| `onStart` | 未实现 |
| `onResume`（`16791`） | 只调 `wpsAutojoinRestore()` + `wpsStatsLoad()`，**不扫描** |
| `onPause` | 无 |
| `LaunchedEffect` / Compose | 不适用（纯 View 实现） |
| Flow `collect` | 不适用 |
| `ViewModel init` | 不适用 |
| `postDelayed` / `Handler` / `Timer` | `buildWpsTab` 内无 |
| `addListener` / `registerReceiver` | 无 WPS 扫描相关 |
| 页面恢复（`onRestoreInstanceState`） | 未实现 |
| 标签切换（`selectPage`） | `buildWpsTab` 只在 `pageBuilt[3]==false` 时调一次 |
| `wpsAutojoinRestore()` | 只调 `WpsController.setAutojoin()`，**不扫描** |
| `wpsStatsLoad()` | 只读统计文件，**不扫描** |

### 2.3 现有代码原文（`MainActivity.java:2044-2049`）

```java
        runWpsEnvCheck();
        // 2026-11-08：首次进入 WPS 页自动扫描一次 —— 页面本来就是空列表，
        // 让用户手动点「扫描 AP」再等 14s 不符合直觉；进页就直接发现附近网络，
        // 扫描中会如实显示「扫描中」，完成后自动列出并选中首个 AP。
        doWpsScan();
```

**注释明确写着「自动扫描一次」** —— 这就是要改的地方。

### 2.4 现有扫描入口

`doWpsScan()`（`MainActivity.java:2576`）：

```java
private void doWpsScan() {
    if (wpsTaskMgr().isRunning()) { Toast...; return; }
    wpsTargetMgr.targets().clear();
    wpsTargetMgr.clearSelection();
    wpsTargetMgr.beginScan();          // NEVER/DONE/FAILED → SCANNING
    ...
    WpsController.scan(this, listener)  // 实际扫描
}
```

### 2.5 现有状态管理

`WpsTargetManager.beginScan()` 有状态机：`NEVER / DONE / FAILED → SCANNING`。
**已有状态基础**，但缺少 `CANCELLED` 与「用户未发起」的显式文案。

### 2.6 修复方向（阶段 2 提交方案）

1. **删除** `MainActivity.java:2049` 的 `doWpsScan()` 调用
2. 首次进入页面时**只做环境检查**（`runWpsEnvCheck()` 是只读探测，不扫描）
3. 页面初始状态显示「尚未扫描，点「开始扫描」」
4. 保留 `scanBtn.setOnClickListener(v -> doWpsScan())`（`1761`）
5. 补 `NOT_STARTED` 状态与对应文案

**验收**：真机进 WPS 页不点按钮 → 观察日志无扫描记录。

---

## 三、P1：字典主页面布局（**已量化，DIRECT**）

### 3.1 布局变化（1.9.79 → 1.9.80）

| 版本 | 列表起始 y | 头部高度 |
|---|---:|---:|
| 1.9.79 | 511 px | 511 |
| 1.9.80 | **670 px** | **670**（+159 px，+31%） |

**原因**：1.9.80 在按钮行后新增了一个 **MATCH_PARENT 独占整行**的「数据集中心」按钮：

```java
Button hub = AmberTheme.action(this, dp,
        L.s("数据集中心", "Data asset center"), AmberTheme.BTN_SECONDARY);
hub.setOnClickListener(v -> showAssetHub());
LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,     // ← 独占整行
        ViewGroup.LayoutParams.WRAP_CONTENT);
hlp.topMargin = px(8);
head.addView(hub, hlp);
```

真机截图（`o199`）：

```
标题「字典管理」              y=175
路径 /sdcard/Download/...     y=248
共 14 本 · 241 KB · 跑过 1 本  y=302
[+ 添加字典] [搜索]            y=425
[      数据集中心      ]       y=590  ← 新增，独占整行
────── 列表从这里开始 ──────     y=670
```

### 3.2 问题

1. **数据集中心是高级管理功能，却占了主页面一整行**（159 px）；
2. 用户日常操作是「选字典 → 跑」，不是「看资产统计」；
3. 1.9.79 的列表从 511 开始，用户一屏能看到 6~7 本；现在只能看到 5~6 本。

### 3.3 修复方向（阶段 2 提交方案）

把「数据集中心」从独占整行改为：

**方案 A（推荐）**：并入按钮行，作为第三个次要按钮
```
[+ 添加字典] [搜索] [资产]
```
标题用「资产」或「数据集」，不写「数据集中心」（太长）。

**方案 B**：移入「+ 添加字典」菜单里作为一项
```
添加字典
  · 从手机导入文件
  · 插入内置字典
  · 数据集管理     ← 移到这里
  · 在线字典来源
```

**方案 C**：移到页面底部（滚动到底才看到）

**我倾向 A**：既保留可见性（不需要滚动），又不占额外高度。

---

## 四、P0：字典选择模式调用链（DIRECT）

### 4.1 四种来源模式

| 模式 | 常量 | UI 入口 | 数据源 | 写入口 |
|---|---|---|---|---|
| 按目标派生 | `SRC_PROFILE` | `showDictSource` → `deriveFromTarget` | `TargetDictBuilder.build()` 内存生成 → 落盘 | `applyDict(..., SRC_PROFILE)` L9318 |
| 内置生成器 | `SRC_GENERIC` | `showDictSource` → `buildGenericDict` | `DictGenerator.quick()` → 落盘 | `applyDict(..., SRC_GENERIC)` L9377 |
| 用户字典文件 | `SRC_FILE` | `showDictSource` → `showDictPicker` | `DictStore.load(file)` | `applyDict(..., SRC_FILE)` L10028 |
| 多字典计划 | — | `usePlanMode` / `DictPlan` | `DictPlan.items[].path` | 服务侧 `loadPlanForRun` |

### 4.2 `applyDict` 是唯一写入口（DIRECT）

```java
private void applyDict(List<Candidate> list, String name, String path, String source)
```

内部三件事：
1. 更新显示字段（`currentDict/Name/Path/Source`）
2. 更新工作台快照（`workbench.setDictionary`，做「条数↔指纹」自洽校验）
3. 持久化（`DictSnapshotStore.save`）

**校验失败时不改任何字段**（`accepted=false` → 提前 return）。

### 4.3 **发现一处绕过 applyDict 的直接赋值**（P1，DIRECT）

`MainActivity.java:12554-12575`（`restoreSelectionFromAuthority`）：

```java
currentDict = engineDict;              // ← 直接赋值
dictSizeShown = engineDict.size();
currentDictName = t.dictName;
currentDictPath = t.dictPath;
syncWorkbenchDict();                   // 事后同步工作台
```

**这是「从服务权威恢复」路径，绕过 applyDict 是有意的**（服务是权威），
但它：
1. 不调 `DictSnapshotStore.save()`（靠 `syncWorkbenchDict` 内部补）
2. **不校验 `DictSnapshot.fileSha256`**（文件可能已被改）

**风险**：服务说「当前字典是 A」，但磁盘上的 A 已被用户改过 → UI 显示 A 的条数，实际跑 A 的新内容。

**判定：P1**（不影响正常流程，但异常场景会不一致）。

### 4.4 其余 9 个问题的答案（DIRECT）

| # | 问题 | 答案 | 证据 |
|---|---|---|---|
| 1 | 用户选择的数据集是否真进入流程？ | **是** | 四种模式都走 `applyDict` → 落盘 → 服务读 `dictPath` |
| 2 | UI 状态与内部任务绑定一致？ | **基本一致**，但 4.3 处例外 | `applyDict` 单点写 |
| 3 | 默认值覆盖用户选择？ | **否** | `applyDict` 传用户选的 `path` |
| 4 | 空数据仍显示已加载？ | **否** | `applyDict` 对空列表走 `clearDictionary`；派生有 `fresh.isEmpty()` 守卫 |
| 5 | 旧字典被错误继续引用？ | **否** | `dictEpoch` 代际校验（L9313） |
| 6 | 切换模式后仍用旧缓存？ | **否** | 每次切换都重新 `applyDict` |
| 7 | 取消选择后内部对象仍保留？ | **部分** | 没有显式「取消选择」入口，用户只能换成另一本 |
| 8 | 页面显示与实际绑定不一致？ | **4.3 处可能** | 绕过快照校验 |
| 9 | 重启后错误恢复过期状态？ | **否** | `restoreDictIfPossible` 有 `fileSha256` 校验 |

---

## 五、P0：派生系统生命周期（DIRECT）

| 检查项 | 状态 | 证据 |
|---|---|---|
| 输入无效时生成空文件？ | **否** | `fresh.isEmpty()` → 不落盘、不改字典（L9268） |
| 生成失败覆盖原有字典？ | **否** | `saveDictToFile` 返回 `""` → 报 FAIL、保持不变（L9290） |
| 保存失败仍显示成功？ | **否** | 明确 `dictReport(FAIL)` + Toast |
| 派生文件能重新加载？ | **是** | 落盘后 `DictStore.load` 可读（真机验证过） |
| 稳定 ID？ | **是** | `AssetId.derived(targetKey, fingerprint)` |
| 语言切换重复文件？ | **已修** | 1.9.79 `targetedName` 硬编码中文 + `groupKey` 归一化 |
| 相同内容重复资产？ | **可识别** | `AssetLifecycle.isDuplicate`（内容哈希） |
| 取消后遗留临时状态？ | **否** | 无「取消派生」入口，`deriving` 标志在 finally 语义上重置 |
| 异常退出遗留未完成资产？ | **是**（P2） | 无「派生进行中」持久化标记，异常退出后文件可能半写（但 `AtomicFileOp` 保证不半写） |
| 清理失败明确报错？ | **是** | `purgeSameGroup` 失败时 `appendLog` 明确说明 |

**结论**：派生系统生命周期**基本可靠**，主要靠 `AtomicFileOp` + 代际校验 + 空结果守卫。

---

## 六、P0：字典接力与清理（DIRECT）

`CrackService` 的续跑与清理：

| 检查项 | 状态 | 证据 |
|---|---|---|
| 切换数据源释放旧引用 | **是** | `currentDict = work` 整体替换 |
| 旧任务能改新任务状态？ | **否** | `taskId` 校验 |
| 取消时释放资源 | **是** | `finally` 块 |
| 完成时清理 | **是** | `TaskQueue.update` |
| 异常时 finally 清理 | **是** | 见 `CrackService` 主循环 |
| 文件句柄关闭 | **是** | try-with-resources |
| 临时文件回收 | **是** | `AtomicFileOp` 失败时删 tmp |
| 缓存清理 | **是** | `wpsCapByBssid.clear()` 等 |
| 进度重置 | **是** | `ResumeGuard.validate` 失效时 `execIndex=-1, offset=0` |
| UI 残留旧名称 | **否** | `applyDict` 一次性更新所有字段 |

**接力状态机**（实际实现，非设计稿）：

```
IDLE
  → PREPARING（applyDict 成功，workbench 接受）
  → LOADING（CrackService 读 dictPath）
  → READY（currentDict 非空）
  → RUNNING（engine.run）
  → SWITCHING（applyDict 被再次调用，dictEpoch++）
  → COMPLETED / CANCELLED / FAILED
  → CLEANUP（finally）
  → IDLE
```

**与任务书参考状态机的差异**：没有显式 `PREPARING` 与 `SWITCHING` 状态常量，
靠 `dictEpoch` 隐式表达。功能等价，但不可观测。

---

## 七、P0：破解页状态一致性（DIRECT）

| 状态 | 来源 | 一致性 |
|---|---|---|
| 当前选择的数据集 | `currentDictName/Path/Source`（`applyDict` 写） | ✓ |
| 当前任务绑定的数据集 | `TaskQueue.Task.dictPath` | ✓（`applyDict` 落盘后服务才读） |
| 实际加载的数据集 | `CrackService.currentDict` | ✓（从 `task.dictPath` 读） |
| 当前处理阶段 | `task.phase` | ✓ |
| 当前进度 | `task.offset / task.dictSize` | ✓（1.9.79 已统一口径） |
| 已处理数量 | `task.offset` | ✓ |
| 任务完成状态 | `task.state` | ✓ |
| 清理状态 | `finally` 隐式 | ⚠️ 不可观测 |

**结论**：1.9.79 已修完主要一致性问题（`TargetState` + `DictCount`），本轮未发现新矛盾。

---

## 八、资产内容审计（继承 1.9.80 结论，DIRECT）

1.9.80 已完成 13 本全量扫描，本轮不重复：

| 资产 | 状态 | 关键结论 |
|---|---|---|
| 03 alnum | QUARANTINED | 10278 条连续字典序（aardvark→zucchini）+ 290 组截断词对 + 29 条机械矩阵 |
| 06 wpa_top4800 | ENABLED/PARTIAL | 前 4646 条频率序，后 154 条严格降序词典残段 |
| 02 digits | ARCHIVED | 99.1% 不是纯数字 |
| 09 cn_top | ARCHIVED | 头部 30 条全纯数字 |
| 10 wpa_top62 | ARCHIVED | 100% 被 06/07 覆盖 |

**03 逐条内容审计**：本轮**未做**（结构审计已完成，内容级审阅需人工）→ **NOT TESTED**。

**06 上游核实**：本轮**未做**（无原始文件可比对）→ **UNKNOWN**。

---

## 九、审计结论汇总

### 9.1 必须修（P0）

| # | 问题 | 证据 | 修复方向 |
|---|---|---|---|
| 1 | **WPS 页自动扫描** | `MainActivity.java:2049` | 删除该调用，改为主动触发 |
| 2 | **数据集中心统计并列** | `DictActivity.java:1102-1145` | 拆成两个维度分组展示 |

### 9.2 应修（P1）

| # | 问题 | 证据 | 修复方向 |
|---|---|---|---|
| 3 | 字典页头部 +159 px | 真机 `o199` vs 1.9.79 | 数据集中心并入按钮行 |
| 4 | 服务权威恢复绕过快照校验 | `MainActivity.java:12554` | 补 `fileSha256` 校验 |

### 9.3 记录不改（P2）

| # | 项 | 原因 |
|---|---|---|
| 5 | 接力状态机无显式 `PREPARING/SWITCHING` 常量 | 靠 `dictEpoch` 隐式等价，改动风险大于收益 |
| 6 | 无「取消选择」入口 | 产品未要求，用户可换另一本 |
| 7 | 清理状态不可观测 | 有 `finally` 保证，只缺日志 |

### 9.4 未做（NOT TESTED）

| # | 项 | 原因 |
|---|---|---|
| 8 | 03 逐条内容审计 | 需人工审阅 13255 条 |
| 9 | 06 上游文件核实 | 无原始文件 |
| 10 | 英文界面本轮验收 | 阶段 4 补 |

---

## 十、下一步

**阶段 2**：提交产品整改方案（含 UI 设计对比、WPS 状态机设计、统计展示设计）
**阶段 3**：按 P0 → P1 实施
**阶段 4**：测试 + 真机验收
**阶段 5**：最终报告 + APK
