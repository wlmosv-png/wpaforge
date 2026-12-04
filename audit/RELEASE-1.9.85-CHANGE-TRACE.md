# 1.9.85 发布变更追溯清单

**用途**：内部文档，保证 `CHANGELOG-1.9.85.md` 中每一项都有代码或提交支撑。
**不对外发布。**

---

## 一、版本区间

### 1.1 起点核实

| 项 | 值 | 依据 |
|---|---|---|
| **上一个实际对外发布版本** | **1.9.70 (166)** | `git ls-remote --tags origin` 远端最新 tag 为 `v1.9.70` |
| 对应提交 | `3d477cc` | `git log --oneline -1 'v1.9.70^{commit}'` |
| 版本号来源 | `1-aapt2.sh` 中 `VER_CODE="${WP_VERSION_CODE:-166}"` | 该版本尚无 `build-version.properties` |

**为什么不用 main 或审计基线作起点**：

| 候选 | 为什么不选 |
|---|---|
| `main` = `44754a0` | 它比 `v1.9.70` 多 5 个提交（全是文档/推广素材），**不是发布版本**；且 `v1.9.70` 是它的祖先 |
| `audit-base-20261203` | 这是审计基线 tag，不是发布版本 |
| `freeze-pre-full-audit-20261205` | 审计冻结点，不是发布版本 |

### 1.2 终点

| 项 | 值 |
|---|---|
| 目标版本 | **1.9.85 (181)** |
| 对应提交 | `22be359` |
| tag | `v1.9.85` |

### 1.3 区间规模

```bash
git rev-list --count 'v1.9.70^{commit}'..'v1.9.85^{commit}'   # 92
git diff --stat 'v1.9.70^{commit}'..HEAD -- 'app/src/main/java/**/*.java' \
  | grep -v Test | tail -1                                    # 123 files, +18756, -1277
```

| 项 | 数值 |
|---|---|
| 提交数 | 92 |
| 生产 java 文件改动 | 123 |
| 新增生产类 | 13 |
| 覆盖版本 | 1.9.79(175) / 1.9.80(176) / 1.9.81(177) / 1.9.82(178) / 1.9.83(179) / 1.9.84(180) / 1.9.85(181) |

**注意**：区间内**没有** 1.9.71–1.9.78 这八个版本号。
`v1.9.70` 之后直接是 `v1.9.79`。核验方式：

```bash
git log --oneline 'v1.9.70^{commit}'..HEAD --format="%s" | grep -oE "1\.9\.[0-9]+" | sort -u
# 输出：1.9.80 1.9.81 1.9.82 1.9.83 1.9.84 1.9.85（1.9.79 在 tag 名而非提交标题）
```

---

## 二、逐项追溯

### 2.1 字典管理与数据集体系

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 稳定资产身份 | `949bc87` | 新增 `AssetId.java` | `AssetModelTest` | 是（改名不产生副本错觉） | 否 |
| 三维度元数据 | `949bc87` | 新增 `AssetMeta.java` | `AssetModelTest` | 是（详情页展示） | 否 |
| 生命周期五态 | `ede57aa` | 新增 `AssetLifecycle.java` | `AssetLifecycleTest` | 是（列表状态徽标） | 否 |
| 生命周期持久化 | `ede57aa` | 新增 `AssetStore.java` | `AssetLifecycleTest` | 是（重启后状态保持） | 否 |
| 数据集中心 | `fa1464d` | 新增数据集中心页 | 真机截图 | 是 | 否 |
| 统计两维度分离 | `01879b3` | 数据集中心统计区 | `DictAudit1981Test` | 是 | 否 |
| 统一准入校验 | `14c368e` + `09ba53a` | 新增 `PassphraseGate.java` | `PassphraseGateCoverageTest`（353 项） | 是（条数一致） | 否 |
| 统计口径统一 | `3a1ee03` | 新增 `DictCount.java` | `DictCountTest` | 是（进度条能到 100%） | 否 |

**合并说明**：`14c368e`（1.9.82 首轮统一闸门）与 `09ba53a`（复核后补五处漏网）是同一项工作的两个阶段，在 CHANGELOG 中合并为「统一准入校验」一条，不拆成两条。

### 2.2 字典质量与兼容性

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 内容问题分类处理 | `14de19d` | `DictStore` 加载分支 | `DictAdmissionGateTest` | 是（说明具体原因） | 否 |
| 内置字典产品定义纠正 | `3a1ee03` | `BuiltinDicts.ITEMS` 状态调整 | 审计报告 `audit/asset-report.md` | 是（列表状态与说明） | 否 |
| 原始资产保护 | `cef09af` + `3a1ee03` | `DictTrash` 回收站 | 真机 `.trash/` 有 4 个文件 | 是（可恢复） | 否 |
| 空模板单独状态 | `14c368e` | `AssetMeta.Lifecycle.TEMPLATE` | `DictAdmissionGateTest` | 是 | 否 |

**数据依据**（`3a1ee03` 的审计结论，见 `audit/asset-report.md`）：

- `02 内置纯数字弱口令`：2147 条中仅 20 条纯数字（0.9%），1358 条英文词典词，41 组半截词与完整词同存
- `03 内置字母数字混合`：13255 条中 10440 条（78.8%）纯小写英文词典词，289 组截断词对
- `09 中文高频口令`：派生桶 cap=30 只取头部，头部全是纯数字与谐音数字

### 2.3 字典生成与目标派生

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 生成器分档（123 条） | `c98a235` + `1a0ba12` | `DictGenerator.lean()` + `routerWordsLean()` | `DictGeneratorProfileTest`（11 项） | 是（默认 12 分钟而非 32 分钟） | 否 |
| 原配方冻结 | `c98a235` | `DictGenerator.quick()` 未改 | `DictGeneratorProfileTest` 锁 336 条 | 否（内部） | 否 |
| 任务记档位 | `c98a235` | `TaskQueue.Task.genProfile` | `DictGeneratorProfileTest` | 否 | 否 |
| 输入框常驻标签 | `8ad1bab` | 线索表 7 个框 | 真机 | 是 | 否 |
| 生日严格校验 | `3e0414d` | `SeedDeriver` 日期解析 | 单测 | 是（非法日期被拒） | 否 |
| 空结果不替换当前字典 | `fd203c1` | `applyDict` 空列表分支 | `AuditDictChainTest` | 是 | 否 |
| 派生落私有目录 | `62f8bc1` | `DictStore.privateDir` | 真机 | 是（不在公共目录） | 否 |
| 列表扫双目录 | `5ad8d05` | `DictStore.scanBoth` | 真机（管理页 17 本 vs 破解页 15 本） | 是 | 否 |
| 组合层三层轮转 | `881018f` | `SeedDeriver` 组合层 | 单测 | 是（用户填的值不被挤掉） | 否 |
| 候选字符集闸门 | `e6c445a` | `TargetDictBuilder` | `PassphraseGateCoverageTest` | 是（不产生全角候选） | 否 |

**CHANGELOG 中刻意未写的内容**：具体的词根、后缀、组合规则、排序策略。这些属于内部实现，且不应对真实凭据猜测提供帮助。

### 2.4 多字典任务与执行管理

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 计划接力前预检 | `9301b07` | `CrackService.reportToPlan` + `createPlanTask` | `PlanPrecheckTest`（27 项） | 是（跳过原因可见） | 否 |
| 跳过原因区分 | `9301b07` | `DictPlan.Item.skipReason` | `PlanPrecheckTest` | 是 | 否 |
| 服务端最终准入保留 | `3d82639`（既有） | `CrackService.executeTask` | `UserDictAdmissionTest`（13 项） | 否（内部防线） | 否 |
| 双游标区分 | 1.9.69 既有 | `TaskQueue.Task.offset` / `execIndex` | `ProgressSemanticsTest` | 是（进度准确） | 否 |
| 中断状态归一 | 1.9.69 既有 | `TaskQueue.normalizeInterrupted` | `CrackLifecycleSimTest` | 是（重启后不显示假运行） | **是**（真机进程回收未测） |
| 计划状态机 | 1.9.69 既有 | `DictPlan` | `DictPlanTest`（52 项） | 是 | 否 |

**未完成验证的边界**（CHANGELOG 第四节 4.4 已如实说明）：
`CrackService` 作为 Android Service 的真实运行时（通知栏、WakeLock、
进程被系统回收后的恢复）**未在真机验证**。原因是 JVM 无法实例化 Service
（需要 `Context` / `NotificationManager` / `AudioTrack` / `WifiLock`）。

### 2.5 结果判定与可靠性保护

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 本次未改判定算法 | — | 22 个冻结文件 `git diff` 全 UNCHANGED | `audit/FROZEN-BOUNDARY-VERIFICATION.md` | — | — |
| 空证据不算成功 | `3aab6f8`（历史） | `WpsHitJudge` | `WpsFalseHitRegressionTest`（91 项） | 是 | 否 |
| 证据与状态一致性 | `e50d36f`（历史） | `WpsHitJudge` | `WpsHitAttributionTest` | 是 | 否 |
| 判定链边界维护 | `22be359` | 无代码改动 | 22 文件逐条核对 | — | — |

**重要**：CHANGELOG 第五节明确写了「本次不涉及判定算法」，
且把历史改进标注为「本次延续，非本轮新增」。这是刻意的边界划分。

### 2.6 WPS 模块与环境检查

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 改为主动扫描 | `01879b3` | `buildWpsTab` 去掉自动 `doWpsScan` | `WpsUiInteractionTest` 契约反转 | 是（进页面不再等 14 秒） | 否 |
| 三层环境检查 | `59ba5d5` + `0bdb00e` | 新增 `WpsEnvCheck.java` | `WpsEnvCheckTest` | 是 | **是**（真机 socket 行为未全验） |
| socket 运行时探测 | `c249c23` | `WpsHelper` | 单测 | 是 | 部分 |
| 假阳性防护 | `3aab6f8` + `81da7a4` | `WpsHitJudge` | 91 项回归 | 是 | 否 |
| 离线仿真 | `b8307fd` | 新增 `FakeHelper.java` | `WpsFullChainSimulationTest` | 否（测试工具） | — |
| 状态与统计展示 | `6d38698` + `de149ca` | WPS 页 | 真机截图 | 是 | 否 |

**CHANGELOG 中未写的**：`FakeHelper` 是测试辅助工具，不是用户功能。
CHANGELOG 只在「离线仿真和回归测试」一句中提及，且归入第六节末的工程说明。

### 2.7 UI 与交互体验

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 弹窗体系统一（16 处） | `c98a235`(3) + `2c0ab66`(13) | `ui/NetDialog.java` | AlertDialog grep 归零 + 真机截图 `o252` | 是 | **部分**（13 处只截 1 处） |

> 16 处可核验：`git show 3afd276:MainActivity.java | grep -c AlertDialog.Builder` = 15，
> `DictActivity` = 1，合计 16。1.9.84 换 3 处后剩 13（12+1），1.9.85 换完归零。
| 弹窗高度塌陷修复 | `ba03434` | `MaxHeightScrollView` | 真机 y 2046→1458 | 是 | 否 |
| 按钮文字截断修复 | `ba03434` | `NetDialog.button()` padding 14→6dp | 真机截图 | 是 | 否 |
| 三按钮顺序修复 | `c98a235` | `NetDialog.leadCount` | 真机 | 是 | 否 |
| 弹窗存活守卫 | `c98a235` | `NetDialog.show()` | 单测 | 是（不再有 BadToken） | **是**（高频点击未压测） |
| 派生目标选卡片列表 | `c98a235` | `pickTargetForDerive` | 真机 `o247` | 是 | 否 |
| 字典行条数前置 | `b32e9af` | `DictActivity` 行布局 | 真机第四轮 | 是 | 否 |
| 字典页头部回收 | `01879b3` | 三按钮三等分 | 真机（+159px → 回收） | 是 | 否 |
| 排序按钮挤出屏幕 | `a81dea4` | 英文标签收紧 | 真机 | 是 | 否 |
| 英文布局三处硬伤 | `3fbfe2b` | 弹性布局 | 真机虚拟屏 | 是 | 否 |
| 跨页滚动位置 | `3d82639` | `MainActivity.lastShownTab` | 真机 `o228` | 是（WPS 从顶部开始） | 否 |
| 双语门禁 | `66acdb8` | `UiTextI18nGateTest` | 单测 | 否（工程手段） | 否 |
| 多处硬编码中文 | `eb7d324` `d540be1` `ed9be2b` `c9dbf61` `9c7222d` `9bfeaef` | 各处 `L.s()` | 单测 | 是（英文界面真英文） | 否 |
| 执行通道文案 | `3d82639` | `MainActivity` 设置页 | 真机 `o249` | 是 | 否 |
| 帮助弹窗星号 | `e2187c0` | Markdown 转义 | 真机 | 是 | 否 |
| 线索弹窗开关 | `a8a9f06` | `addItemKeepOpen` | 真机 | 是 | 否 |

### 2.8 数据安全与稳定性

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 | 用户可见 | 未完成验证 |
|---|---|---|---|---|---|
| 改名绕过隔离（P0） | `7550b9a` + `0bcf577` | `BuiltinDicts.findByContentHash()` + 四处身份解析 | `DictRenameIsolationTest`（30 项） | 是（隔离不再被绕过） | 否 |
| 快照空名误判 | `56978a2` | `DictSnapshot.selfPathUsable` / `findOnDiskByContent` | `DictSnapshotEmptyNameTest`（25 项） | 是（重启能恢复） | 否 |
| 原子写 | `3d68281` `fd203c1` `e78a723` | `DictStore.writeAtomic` / `TaskQueue` / `DictPlan` | `P03AtomicTransactionTest` | 是（断电不损坏） | 否 |
| 画像加密 | `f746207` | `SecretBox` | `ProfilePrivacyTest` | 是 | 否 |
| 队列不存明文线索 | `416e284` | `TaskQueue` 序列化 | `PrivacyRound2Test` | 否（内部） | 否 |
| tmp 残留清理 | `413539c` | 画像迁移 | `PrivacyRound2Test` | 是（不占空间） | 否 |
| 回收站 | `cef09af` | `DictTrash` | 真机 `.trash/` | 是（可恢复） | 否 |
| 09 归档自愈 | `09ba53a` | `BuiltinDicts.reconcileRetired` | **真机验证**：09 已进 `.trash/`，SHA 与出厂值相同 | 是 | 否 |

**真机验证的特别说明**：
09 中文高频口令的归档在 1.9.83 时标为「代码 RESOLVED，设备 NOT TESTED」。
本轮装机 1.9.85 后确认：

```
/sdcard/Download/WPAForge-dict/.trash/09 中文高频口令.txt
sha256 = 76291cb0e1f061d31caab5050f373171dc649f0002e4ab0a1d3f460e1df940a3
与 app/src/main/assets/builtin/cn_top.txt 逐字节相同
```

这是 A-08 的真机闭环验证。

### 2.9 自动化测试与工程质量

| CHANGELOG 条目 | 提交 | 主要代码 | 验证证据 |
|---|---|---|---|
| 测试类 252→280 | 区间内全部 | — | 门禁输出 |
| 断言 10,673 项 | 区间内全部 | — | `sh wpf-gate.sh` |
| 改名隔离 30 项 | `7550b9a` | `DictRenameIsolationTest` | 单跑通过 |
| 计划预检 27 项 | `9301b07` | `PlanPrecheckTest` | 单跑通过 |
| 快照空名 25 项 | `56978a2` | `DictSnapshotEmptyNameTest` | 单跑通过 |
| 生成器档位 11 项 | `c98a235` | `DictGeneratorProfileTest` | 单跑通过 |
| 闸门一致性 353 项 | `09ba53a` | `PassphraseGateCoverageTest` | 单跑通过 |
| 生命周期模拟 57 项 | `86cfe76` | `CrackLifecycleSimTest` | 单跑通过 |
| 门禁 SDK 路径 | `4f8ffd1` | `tools/wpf-gate.sh` | 五种情况实测 |
| 资产清单工具 | `1ebc253` 附近 | `tools/gen-dict-manifest.py` | `MANIFEST.json` 生成 |
| 版本一致性检查 | 区间内 | `tools/check-site-links.py` | 门禁通过 |

---

## 三、CHANGELOG 与提交的映射完整性

### 3.1 已覆盖

CHANGELOG 九节覆盖了区间内 92 个提交中的**功能性提交**。
按主题统计：

| CHANGELOG 节 | 对应提交数（约） |
|---|---:|
| 一、字典管理与数据集体系 | 12 |
| 二、字典质量与兼容性 | 8 |
| 三、字典生成与目标派生 | 14 |
| 四、多字典任务与执行管理 | 6 |
| 五、结果判定与可靠性保护 | 4（历史延续） |
| 六、WPS 模块与环境检查 | 11 |
| 七、UI 与交互体验 | 18 |
| 八、数据安全与稳定性 | 12 |
| 九、自动化测试与工程质量 | 6 |
| 文档/审计/推广（未单列） | 12 |

### 3.2 刻意未写入 CHANGELOG 的提交

| 类型 | 提交示例 | 为什么不写 |
|---|---|---|
| 纯文档 | `22b0ef2` `c00db75` `1bdeb43` `94efe22` `b604e86` | 内部报告，非用户可见变化 |
| 纯审计 | `1ebc253` `d0cb746` `db809d4` | 只读审计，零代码改动 |
| 推广素材 | `5efbd07` `21d5989` `2fbcfb0` `f2f9768` | 站点/README，与 App 功能无关 |
| 版本声明纠正 | `44754a0` | 已在「兼容性与使用注意」提一句（Android 11+） |
| 死代码清理 | `fa0e52b` | 内部重构，无用户可见变化 |

### 3.3 合并处理的项

| CHANGELOG 条目 | 合并了哪些提交 | 为什么合并 |
|---|---|---|
| 统一准入校验 | `14c368e` + `09ba53a` | 同一项工作的两阶段（首轮 + 复核补漏） |
| 改名绕过隔离 | `7550b9a` + `0bcf577` | 主修 + 复核发现的补漏 |
| 弹窗体系统一 | `c98a235` + `2c0ab66` + `ba03434` | 同一目标的三批改动（3 处 + 13 处 + 布局修正） |
| 英文界面修复 | `eb7d324` `d540be1` `ed9be2b` `c9dbf61` `9c7222d` `9bfeaef` | 六次同类修复，用户感知是一个问题 |
| 字典页布局 | `b32e9af` `55681b3` `b4163bc` `3fbfe2b` `a81dea4` `fa867be` | 真机四轮微调，用户感知是一个结果 |

---

## 四、未完成项与已知限制

| 项 | CHANGELOG 位置 | 状态 |
|---|---|---|
| 后台服务真实运行时（通知/WakeLock/进程回收） | 第四节 4.4 + 已知限制 | **NOT TESTED** |
| WPS 真机完整验证 | 第六节 6.4 + 已知限制 | **NOT TESTED**（模块整体标实验性） |
| 13 处弹窗逐一截图 | 第七节 7.1（未单独声明） | **PARTIAL**（只截 1 处作代表） |
| 重复点击多弹窗 | — | **NOT TESTED** |
| 键盘弹出后布局 | — | **NOT TESTED** |
| 在线字典下载来源元数据 | 已知限制 | **DEFERRED**（本次明确不做） |

---

## 五、核对清单（任务书第七节要求）

| # | 核对项 | 结果 |
|---|---|---|
| 1 | 覆盖 v1.9.70 → 1.9.85 全部有效改动 | ✅ 92 提交逐条归类，功能性提交全覆盖 |
| 2 | 遗漏早期版本重要修复 | ✅ 1.9.69 的续跑/复验能力在第五节标注为「历史延续」；1.9.79–1.9.85 全部覆盖 |
| 3 | 重复整改合并为清晰功能描述 | ✅ 见 §3.3，5 组合并 |
| 4 | 无代码或证据支持的宣传内容 | ✅ 每项在 §2 有提交哈希与验证证据；无命中率/性能提升宣称 |
| 5 | 内部实现细节过多 | ✅ CHANGELOG 不含类名/方法名/文件名；派生规则与排序策略刻意不写 |
| 6 | 准确区分新增/优化/修复 | ✅ 见 §6 |
| 7 | 明确标注未完成验证 | ✅ 见 §4；CHANGELOG 第四节 4.4、第六节 6.4、已知限制三处标注 |
| 8 | 适合直接用于 GitHub Release | ✅ 正式书面语，无口语化，无自我表扬 |

---

## 六、新增 / 优化 / 修复 分类核对

### 新增功能（过去没有，现在可用）

| 能力 | CHANGELOG 位置 |
|---|---|
| 字典稳定身份识别 | 1.1 |
| 生命周期五态管理 | 1.2 |
| 数据集中心页面 | 1.3 |
| 生成器精简档 | 3.1 |
| 计划接力前预检 | 4.1 |
| 跳过原因展示 | 4.1 |
| WPS 三层环境检查 | 6.2 |
| 字典回收站 | 8.4 |
| 弹窗存活守卫 | 7.1 |

### 功能优化（原有功能的结构/体验/可靠性改善）

| 改善 | CHANGELOG 位置 |
|---|---|
| 统一准入校验（六处收敛为一处） | 1.4 |
| 统计口径统一（五个定义） | 1.5 |
| 内容问题分类处理 | 2.1 |
| 派生输入校验 | 3.2 |
| 派生结果目录与可见性 | 3.3 |
| 任务状态与统计一致性 | 4.3 |
| WPS 改主动扫描 | 6.1 |
| 弹窗体系统一（16 处） | 7.1 |
| 字典页布局与交互 | 7.3 |
| 双语界面 | 7.5 |
| 设置页文案 | 7.6 |
| 原子写持久化 | 8.3 |

### 问题修复（过去存在错误，现已修复）

| 问题 | CHANGELOG 位置 |
|---|---|
| 改名绕过生命周期隔离 | 8.1 |
| 快照空名误判失效 | 8.2 |
| 弹窗高度塌陷 | 7.1 |
| 按钮文字被截断 | 7.1 |
| 跨页滚动位置错乱 | 7.4 |
| 同一字典多个条数 | 1.5 |
| 统计数字加不起来 | 1.3 |
| 英文界面显示中文 | 7.5 |
| 排序按钮被挤出屏幕 | 7.3 |
| 帮助弹窗星号外露 | 7.1 |
| 线索弹窗开关失效 | 7.2 |
| 派生空结果清空当前字典 | 3.2 |
| 门禁脚本 SDK 路径假红 | 第九节 |
