# 1.9.85 收尾整改 · 最终报告

**日期**：2026-12-05
**版本**：1.9.85 (181)
**分支**：`fix/final-1.9.85-20261205`
**基线**：`freeze-pre-1.9.85` → `ba03434`（1.9.84 / 180）

---

## 0. 一句话结论

本轮 7 项整改全部落地并有证据；**P0 改名绕过隔离已封堵**；
**判定链 22 个文件零改动**；全量门禁 **10673 通过 / 0 失败 / 280 类**。
4 项如实标 NOT TESTED（需装机的运行时行为），不伪装。

---

## 1. 问题总表

| ID | 等级 | 问题 | 状态 | 证据 |
|---|---|---|---|---|
| P0-1 | **P0** | 字典改名绕过生命周期隔离 | **RESOLVED** | 30 项测试 + 哈希表三方一致 |
| P1-1 | P1 | M-01 计划接力不预检准入 | **RESOLVED** | 27 项测试 |
| P1-2 | P1 | DictSnapshot 空名/未落盘误判 | **RESOLVED** | 25 项测试 |
| P1-3 | P1 | 剩余 13 处 AlertDialog | **RESOLVED** | 归零 + 真机截图 |
| P1-4 | P1 | 破解前/中/后生命周期未验证 | **PARTIAL** | 57 项离线模拟；Service 运行时 NOT TESTED |
| P2-1 | P2 | 审计报告 7 处硬伤 | **RESOLVED** | `CORRIGENDA-1.9.83.md` |
| P2-2 | P2 | wpf-gate.sh SDK 路径 | **RESOLVED** | 五种情况实测 |
| — | — | A-03 下载来源元数据 | **DEFERRED** | 任务书明确不做 |

---

## 2. P0-1 改名绕过隔离

### 2.1 根因

身份解析是**名字优先**的（`DictStore.Entry.assetId()`）：

```
find(name) 命中 → builtin:<asset>
落空            → user:<sha256-16>
```

于是「03 内置字母数字混合.txt」（QUARANTINED）改名成「03 副本.txt」后：

| | 原名 | 改名后 |
|---|---|---|
| `find(name)` | 命中 | **null** |
| 得到的 id | `builtin:alnum.txt` | `user:<sha>` |
| AssetStore 有记录吗 | 有（或静态 fallback 即 QUARANTINED） | **无** |
| 最终结论 | **DENY，valid=13255** | **ALLOW，valid=13255** |

**反直觉之处**：改内容反而逃不掉（名字仍命中 → 仍 QUARANTINED），
改名才逃得掉。这是「名字优先」设计的直接后果。

### 2.2 修复

`BuiltinDicts` 新增 `findByContentHash(String)`：出厂内容 SHA-256 →
内置 asset 名的反查表（13 条），由 `tools/gen-dict-manifest.py` 从
`assets/builtin/MANIFEST.json` 同步生成。

**四处**身份解析改为「名字优先 + 内容哈希兜底」：

| 位置 | 作用 |
|---|---|
| `DictStore.Entry.assetId()` | 决定 AssetStore 用哪个键 |
| `DictStore.Entry.meta()` | 决定 fallback 元数据 |
| `DictAdmission.checkByName()` | 服务端无 Entry 时从文件重算 |
| `AssetId.of()` | 死代码，防未来误用 |

**为什么必须四处都改**：准入判定是 `check(file, id, fallback, store)`。
只改 `assetId()` 不够 —— 改名后若 `meta()` 仍返回 ENABLED，
而 store 里没有该 id 的记录，闸门照样放行。

### 2.3 独立复核发现的两处漏网

复核时逐一核对全部 8 处 `BuiltinDicts.find(` 调用点，发现：

1. **`AssetId.of()`** 仍是纯名字优先 —— 但**零调用点**，不构成实际漏洞。
   仍补上兜底，防将来误用。
2. **`DictActivity` 三处展示**（1293 许可证 / 2115 状态徽标 / 2564 内容预览）
   只按名字查 —— **真实缺陷**：改名后「已隔离」徽标消失，
   用户看到一本看起来正常的字典，实际准入会拒绝它，两处说法打架。
   三处全改「名字 → 内容哈希」两级。

### 2.4 验证

**哈希表三方一致性**（自己跑 `sha256sum` 复核，不信任表本身）：

| 来源 | 条数 |
|---|---|
| 代码 `CONTENT_HASH_INDEX` | 13 |
| `MANIFEST.json` | 13 |
| 真实 `assets/*.txt` | 13 |
| **不一致项** | **0** |

**`DictRenameIsolationTest` 30 项全过**，覆盖：
原名 / 改名 / 复制 / 移到子目录 / 内容变化 / 未知内容 / 三处入口一致。

核心断言：

```
改名后 assetId 仍是 builtin:alnum.txt
改名后 meta 仍是 QUARANTINED
check(Entry) 仍拒绝
checkByName（服务端路径）也拒绝
```

---

## 3. P1-1 M-01 计划接力预检

### 3.1 问题

`reportToPlan` 在 `st.advanced` 时直接 `deriveForPlan` 建下一本任务，
**不查准入**；`createPlanTask`（进程被杀后恢复补建）同样不查。
那本若已被停用/隔离/归档/删除，任务会先建起来、再在 `executeTask`
第四道防线被拒 —— 用户看到「任务闪一下就变 DONE_MISS」，
既没说明原因，也让计划白走一格。

### 3.2 修法与关键风险

**两处**加预检（`reportToPlan` + `createPlanTask`），同一判据：

```
while (可推进) {
    查准入 → 不可用：skipped++ / skipReason=原因 / apply(MISS) 推进 → continue
    可用   → deriveForPlan / ensurePlanTask → break
}
```

**为什么不能「拒绝就不建」**：那会让计划卡在 RUNNING、队列无任务、
下次启动重复撞同一本（`recoverPlanForRun` 的 CREATE_NEXT 返回 false →
`hasWork()` 为空 → `stopSelfSafe()` → 下次又撞同一本）。必须推进。

**为什么不死循环**：`apply(MISS)` 在「无余本」时落 `DONE_MISS`，
`isTerminal()` 为真，后续 `apply` 被终态拦截。另有 `guard` 计数兜底。

**为什么不新增 `Outcome.SKIPPED`**：会动状态机契约、让 `DictPlanTest`
的穷举表失效 —— 那是更大的改动，超出本轮范围。

### 3.3 配套字段

`DictPlan.Item` 新增 `skipReason`，与既有 `skipped` 语义区分：

| 字段 | 语义 |
|---|---|
| `skipped` | 跑过了但跳过若干候选 |
| `skipReason` | **整本都没跑**，因为准入拒绝 |

两者必须分开显示，否则用户无法区分「跑了一部分」和「根本没执行」。
已进 `encode`/`decode`，重启后仍可见。

### 3.4 验证

`PlanPrecheckTest` 27 项全过：
全部可用 / 第一项不可用 / 中间不可用 / 最后不可用 / 全部不可用 /
跳过不计入实际处理 / 预检不等于执行 / 跳过原因持久化。

关键断言：全部不可用落到 `DONE_MISS` 且耗时 < 2s（不死循环）。

---

## 4. P1-2 DictSnapshot 空名误判

### 4.1 真机现象

审计页显示：

```
上次使用的字典「」（336 条，指纹 F089A4C5170C）只存在于内存里，应用重开后已失效
```

而 `/sdcard/Download/WPAForge-dict/内置生成器.txt` 好好躺在盘上。

### 4.2 根因（两处叠加）

1. `onDisk()` 要求 `filePath` 与 `fileSha256` 都非空。快照是在
   `setDictionary` 那一刻建的 —— 那次若传了空 path（生成器先算候选、
   稍后才落盘），这条快照就**永久**是「未落盘」，此后哪怕文件确实写到
   盘上，界面仍说它死了。
2. `name` 为空时界面直接显示「」，看着像数据损坏。

### 4.3 修法

`DictSnapshot` 新增三个方法：

| 方法 | 作用 |
|---|---|
| `selfPathUsable()` | 只回答「快照自身记的路径可信吗」，不再单方面宣布失效 |
| `findOnDiskByContent()` | 按内容指纹在盘上找回，**两级匹配** |
| `findOnDiskByName()` | 只作提示，不作身份依据 |

两级匹配（这是修复的关键）：

```
① 有 fileSha256（快照当时记了路径）→ 比文件字节哈希（快、严）
② 没有 fileSha256（建时没落盘）    → 把盘上文件读成候选算
                                     sha256OfCandidates，比 contentSha256
```

**为什么必须补 ②**：真机撞到的形态正是「path 空 → fileSha256 也空」，
只看 `fileSha256` 永远找不到 —— 明明文件就在盘上。那才是
「只存在于内存里」这条错误结论的来源。

`restoreDictIfPossible` 改**三级判定**：

```
① 快照自带 path 且哈希对得上 → 直接用
② 按内容指纹在两个字典目录里找 → 找到就用（内容即身份）
③ 都找不到 → 才说失效，文案明确说「找不到同内容文件」
```

空名三处兜底：恢复成功日志 / 失效提示 / 恢复时用文件名补名。

### 4.4 验证

`DictSnapshotEmptyNameTest` 25 项全过：
空名不影响身份 / 按内容找回 / 名字对但内容不同不能当身份 /
真找不到才判失效 / 空名往返编解码 / `selfPathUsable` 语义 /
空名不覆盖有效字典。

---

## 5. P1-3 剩余 13 处 AlertDialog

### 5.1 结果

全仓 `new android.app.AlertDialog.Builder` 从 **13 处降到 0 处**。
NetDialog 用量 36 处（MainActivity 33 + DictActivity 3）。

### 5.2 逐处判断（不是机械替换）

| # | 位置 | 用途 | 处置 |
|---|---|---|---|
| 1 | MainActivity 755 | 修改 PIN（验证旧 PIN） | `addNumberPasswordField` |
| 2 | 778 | 设置新 PIN | `addNumberPasswordField` + `setPositiveKeepOpen` |
| 3 | 805 | 清除 PIN | `addNumberPasswordField` + `setDanger` |
| 4 | 5026 | 确认恢复队列 | `setPositive` / `setNegative` |
| 5 | 5045 | 恢复失败 | `NetDialog.info` |
| 6 | 5245 | 清理恢复记录 | `setDanger` |
| 7 | 5306 | 恢复记录详情 | `NetDialog.info` |
| 8 | 9152 | 覆盖无法读取的档案 | `setDanger` |
| 9 | 10140 | 字典太大 | `NetDialog.info` |
| 10 | 10197 | 字典没有可用内容 | `NetDialog.info` |
| 11 | 14409 | 当前字典不可用 | `NetDialog.info` |
| 12 | 15762 | PIN 锁菜单（两选） | `addIconItem` ×2 |
| 13 | DictActivity 645 | 省时风险 | `setPositive` / `setNegative` |

**分类原则**：
- 纯提示（5/7/9/10/11）→ `NetDialog.info`，零风险
- 不可逆操作（3/6/8）→ `setDanger` 表达风险（克制红）
- 表单（1/2/3）→ **保留数字+掩码**，不退化成明文
- 列表选择（12）→ `addIconItem`，与「选择字典」同构

### 5.3 新增能力

`NetDialog.addNumberPasswordField(label, hint)`：
`TYPE_CLASS_NUMBER | TYPE_NUMBER_VARIATION_PASSWORD`
+ `PasswordTransformationMethod` 双重保证掩码
（部分 ROM 上 `TYPE_NUMBER_VARIATION_PASSWORD` 不自动掩码）。

### 5.4 真机验证

装 181 后开设置页 → PIN 锁 → 弹出「设置 PIN」：

| 检查项 | 结果 |
|---|---|
| 容器 | 深色卡片 + 圆角 + 描边（与选字典同源） |
| 标题 | 左对齐「设置 PIN」 |
| 输入框 | `password=true`（**掩码生效，非明文**） |
| 提示 | 「至少 4 位数字」 |
| 按钮 | 「取消」暗底次按钮 + 「确定」琥珀主按钮，等分整行 |
| 窗口高度 | 按内容收缩，不撑满屏 |

**截图证据**：`o252`（虚拟屏，1080×2376，当前设备设置）。

---

## 6. P1-4 破解生命周期离线模拟

### 6.1 做了什么

`CrackLifecycleSimTest` 57 项，**绝不执行真实 Wi-Fi/WPS 尝试**，
全部合成候选 + 纯函数状态机。

| 阶段 | 覆盖 |
|---|---|
| 破解前 | 目标/字典字段完整、空字典拒绝、文件不存在拒绝、**改名后的隔离资产仍拒绝**（P0 端到端） |
| 破解中 | PENDING→RUNNING→PAUSED→PENDING→RUNNING 流转、offset/execIndex/testedThisRun 恒等关系、暂停不丢进度 |
| 破解后 | DONE_MISS / DONE_HIT / STOPPED 三终态、`planOutcomeOf` 五种映射、JSON 序列化往返 |
| 状态一致性 | UI 与后端指向同一份业务状态的判据 |
| 七类失真 | 逐条核对（见下） |

七类失真核对结果：

| # | 失真 | 结论 |
|---|---|---|
| 1 | UI 显示运行中但服务未运行 | 残留 RUNNING 被 `normalizeInterrupted` 归一为 PAUSED ✅ |
| 2 | UI 显示暂停但后台继续 | PAUSED 不被 `queueStopsAfter` 当结束 ✅（真机时序 NOT TESTED） |
| 3 | 取消后仍接力 | 计划落 STOPPED 终态后 `apply` 不再接受新结论 ✅ |
| 4 | 已完成任务再执行 | DONE_HIT / DONE_MISS 是终态 ✅ |
| 5 | 进度重复累计 | `testedThisRun` 与 `liveRoundTested` 语义不同不混用 ✅ |
| 6 | 服务重建后任务丢失 | JSON 往返一致 ✅（真机进程被杀 NOT TESTED） |
| 7 | 历史任务被错误恢复成运行状态 | 终态任务不被归一改动 ✅ |

### 6.2 一个刻意的设计确认

命中口令**明文不落盘**。`setHitPassword` 只写 `hitTag`（脱敏标签）+
`hitSeal`（SecretBox 密文），序列化后 JSON 不含明文。
这是 R12 安全设计，不是 bug —— 测试锁住它。

### 6.3 不能证明的（如实标注）

- `CrackService` 作为 Android Service 的真实运行时（通知、WakeLock、
  进程被杀重建）—— **NOT TESTED**
- 服务重建后的实际恢复 —— **NOT TESTED**
- Activity 重建后的 UI 状态 —— **NOT TESTED**

原因：`CrackService extends Service`，JVM 里无法直接实例化
（需要 `Context` / `NotificationManager` / `AudioTrack` / `WifiLock`）。
本测试覆盖的是可脱离 Android 的那部分纯逻辑，
与既有 `DictRelayChainTest` 的做法一致。

---

## 7. P2-1 报告勘误

见 `CORRIGENDA-1.9.83.md`，7 处逐条核实。

**原则**：不篡改历史报告正文，勘误表挂在其上。凡冲突处以勘误为准。

其中 2 处性质比原判断更严重：

| # | 问题 | 为什么更严重 |
|---|---|---|
| 2 | `FULL-SYSTEM-AUDIT.md` §8 vs §14 门禁数字不一致 | 不是笔误，是同一份报告内部前后矛盾 |
| 7 | 四路独立复核实际只做 1 路 | 不是笔误，是把未做写成要求已满足 |

---

## 8. P2-2 wpf-gate.sh

### 8.1 问题

默认 `AJ` 指向不存在的路径：

```
AJ="${AJ:-/storage/emulated/0/Download/TGAutoSign-build/tools/libs/android.jar}"
```

后果：不设 AJ 直接跑门禁 → javac 输出几千条
`package android.app does not exist` → **看起来像源代码编译失败**，
实际是环境缺 jar。这是最坑的一类假红。

### 8.2 修法

多级探测，找不到明确报错 `exit 3`：

```
1. 环境变量 AJ（显式覆盖；给了但不存在也明确报错）
2. ANDROID_HOME / ANDROID_SDK_ROOT + platforms/android-*
3. 项目内 / 工作区：<root>/android-sdk、/workspace/android-sdk、
   /workspace/eta/android-sdk
4. 系统常见：$HOME/Android/Sdk、/opt/android-sdk、/usr/lib/android-sdk
```

同一 SDK 内优先高版本（android-36 > android-35）。全程加引号，
支持路径含空格。启动时打印实际使用的 jar 路径。

脚本已同步进仓库 `tools/wpf-gate.sh`，不再只存在于 `/workspace` 根。

### 8.3 五种情况实测

| # | 情况 | 结果 |
|---|---|---|
| 1 | 不设 AJ | 自动探测到 `android-36/android.jar` ✅ |
| 2 | AJ 显式有效 | 使用指定路径 ✅ |
| 3 | AJ 指向不存在 | 明确报错 + **exit 3** ✅ |
| 4 | 完全无 SDK | 明确报错 + **exit 3**（列出所有已尝试位置）✅ |
| 5 | 路径含空格 | 正常工作 ✅ |

---

## 9. 判定链冻结

见 `FROZEN-BOUNDARY-VERIFICATION.md`。

**22 个冻结文件全部 UNCHANGED**（11 个核心 + 11 个测试）。
逐文件 `git diff freeze-pre-1.9.85..HEAD` 确认，不用 `HEAD~1` 这类相对基准。

本轮改动 10 个生产文件，逐文件说明为什么不触碰判定语义（见该文件 §2、§3）。

---

## 10. 数据安全

| 项 | 结果 |
|---|---|
| `assets` 13 个字典 txt | **零字节改动** |
| 真机 11 个内置字典 SHA | **11/11 与 MANIFEST 一致** |
| 09 中文高频口令 | **已移入 `.trash/`，SHA `76291cb0…` 与出厂值逐字节相同** |
| `main` | `44754a0` **未动** |
| `origin/main` | 同 `44754a0` **未动** |
| tag 总数 | 19（原 18 + `freeze-pre-1.9.85`），**只增不删** |
| 强制推送 | 无 |

**09 这一条是 A-08 的真机验证**：上一轮标的是「代码 RESOLVED，
设备行为 NOT TESTED」，现在设备上 09 确实进了回收站且内容未破坏 ——
`BuiltinDicts.reconcileRetired()` 在真机上生效了。

---

## 11. 构建产物

| 项 | 值 |
|---|---|
| 版本 | **1.9.85 (181)** |
| APK | `build/out/wpaforge-1.9.85.apk` |
| 大小 | 1,969,673 B |
| SHA-256 | `1812a234f0cd7eafc856b9f9b4f54d845540ca78ef1d082a8995959cf8f350bb` |
| 证书 | `af5524cd…3225c8`，CN=wlmosv（与 177/180 同一把钥匙） |
| 设备安装 | ✅ 已装 181，覆盖安装成功 |
| APK 内版本 | 1.9.85（`AndroidManifest.xml`） |
| assets MANIFEST | 1.9.85 / 181（与 APK 一致） |

---

## 12. 门禁

```
===== 汇总: 10673 通过 / 0 失败 / 测试类 280 个 =====
站点链接门禁: 全部通过（版本 1.9.85 / 181）
```

**新增测试 4 个类 / 139 项**：

| 测试类 | 项数 |
|---|---:|
| `DictRenameIsolationTest` | 30 |
| `PlanPrecheckTest` | 27 |
| `DictSnapshotEmptyNameTest` | 25 |
| `CrackLifecycleSimTest` | 57 |

---

## 13. 未完成项（如实标注）

| 项 | 状态 | 原因 |
|---|---|---|
| A-03 下载来源元数据层 | **DEFERRED** | 任务书明确不做，不扩成功能开发 |
| CrackService 真实运行时（通知/WakeLock/进程重建） | **NOT TESTED** | 需装机跑真实任务，且不得执行真实 Wi-Fi 尝试 |
| Activity 重建后的 UI 状态 | **NOT TESTED** | 同上 |
| 服务重建后任务恢复 | **NOT TESTED** | 同上 |
| 下载链路运行时行为 | **NOT TESTED** | 禁止真实网络 |
| 09 归档的触发时序 | **NOT TESTED** | 设备历史 logcat 已滚动覆盖 |

---

## 14. 交付文件

| 文件 | 内容 |
|---|---|
| `audit/FINAL-REMEDIATION-REPORT.md` | 本文件 |
| `audit/CORRIGENDA-1.9.83.md` | 1.9.83 报告 7 处硬伤勘误 |
| `audit/FROZEN-BOUNDARY-VERIFICATION.md` | 冻结边界逐文件验证 |
| `audit/UI-UX-VERIFICATION.md` | UI 真机验证记录 |
| `audit/INDEPENDENT-VERIFICATION.md` | 独立复核记录（重写版） |
