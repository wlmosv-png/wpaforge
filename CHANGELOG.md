# Changelog

## [1.9.109] - 2026-12-20

> ### 日志留存补一个坑：日志是 root 写的，app 自己读不到

- 1.9.108 加的「删运行目录前先留存协议日志」**实际没生效**：`supplicant.log` 由
  su 启动的进程写入，属主 root、权限 640，app（u0_a601）`FileInputStream`
  直接抛 EACCES —— 而那段代码把异常吞了，于是目录建出来了但是**空的**。
  真机跑完一看 `files/wps-logs/` 里什么都没有才发现。
- 现在：读不到就用 **root 复制**，并 `chown` 回 app 属主 + `chmod 600`，
  否则存下来的文件用户和其它组件同样打不开；复制失败才回退直接读。
  复制后校验目标文件非空才算成功。

## [1.9.108] - 2026-12-20

> ### 真机复核「贵常发艺」：链路没问题，但暴露两处必须改的地方

- **真机复现并定位**：贵常发艺（Honor HLB-600，`42:64:ad:63:05:df`，-39 dBm）在 app 里
  「直接不行」。用**与 app 同一份打包 supplicant** 复跑并留存完整 `-dd` 日志，
  确认不是链路问题：完成关联 → 收发 EAP-WSC → 收到 AP 的 **M2D**（只带版本与 nonce，
  **没有 Encrypted Settings**）→ 回 WSC_ACK → AP 立刻 `EAP-Failure`。
  **整场会话 M3/M4/M5/M6 出现 0 次，E-Hash 从未出现** —— WPS 的 PIN 校验发生在
  M3/M5，所以这台 AP **从未校验过 PIN**，换任何 PIN 结果都一样。
- **诚实性修复**：协议卡原来把这种情况写成「整条 PIN 被 AP 判错」，
  但 PIN 根本没被校验 —— 这是在编造原因。现在区分两种失败：
  - 有 E-Hash → 「整条 PIN 被 AP 判错（msg/config_error）」
  - 无 E-Hash → 「会话被 AP 中止（PIN 未被校验）」
  `WpsProtoLog` 新增 `pinEvaluated`（`hash1/hash2` 是否非 0）。
- **`ABORT_AFTER_M2D` 文案改写**：从「该 AP 不接受外部 PIN 注册」改为
  「该 AP 不做 PIN 注册：收到 M2D 后直接中止（全程无 M3/M5，PIN 未被校验）」。
- **协议日志留存（实测踩到的坑）**：`WpsNative.stop()` 恢复网络后会
  `deleteRecursive(runDir)`，把本轮全部协议证据一起删掉 —— 连作者本人想复核
  「为什么中止」时日志都已经没了。现在删之前先抄一份到
  `files/wps-logs/<时间戳>-<BSSID>.log`，只保留最近 20 份。
- `WpsRealLogTest` 扩到 23 项：新增「M2D 中止必须标记为 PIN 未被校验」
  与「有 E-Hash 的失败必须标记为已校验」两条对照。

## [1.9.107] - 2026-12-20

> ### 命中链路真机验证：真实 WSC 会话跑通，并修掉判据里的一个致命 bug

- **实跑了一次完整 WPS PIN 攻击**（不是单测、不是合成日志）：
  本机 Debian 6.12 + `mac80211_hwsim` 虚拟 802.11 链路，AP=hostapd(WPS, registrar)、
  客户端=与 app 同版本 wpa_supplicant 2.10(enrollee)。
  - PIN `12345670`（正确）：`Received M4` → *Registrar proved knowledge of the first half*
    → `Received M6` → *…second half* → `Received M8` → **拿到加密凭证，落盘 `psk`** →
    用该口令完成 WPA2 四次握手（`wpa_state=COMPLETED`, PTK=CCMP）。
    AP 侧：`WPS: PIN completed using internal Registrar` / `Negotiation completed successfully`。
  - PIN `12345678`（前 4 位相同、后 4 位不同）：`M2` → E-Hash1/2 → `M4`
    → *proved knowledge of the first half* → `M6` → **`WPS-FAIL msg=10 config_error=18`**
    → `EAP-Failure`；AP 侧 `Full PIN information revealed and negotiation failed`。
- **修掉判据 bug（由真实日志暴露）**：`WpsProtoLog` 只认
  `Enrollee proved knowledge of the first half`，而 app 打 AP 时客户端是 enrollee 角色，
  实际打印的是 `Registrar proved knowledge of the first half`。后果是
  `hash1/hash2` **在真机上永远为 0**，「前 4 位正确 / PIN 完整正确」这两个结论从未被触发。
  现在改用角色无关子串 `proved knowledge of the first half|second half`。
- `PREFIX_OK` 文案不再承诺「继续后 3 位」（折半已移除）；真实场景里
  「E-Hash1 通过 + 整条 PIN 被判错」是并存的，协议卡现在同时显示
  「前 4 位正确」与「本次整条 PIN 被 AP 判错（msg=10 config_error=18）」。
- 新增 `WpsRealLogTest`：夹具是上面两次真实会话的原始日志行，
  钉住「命中判 SUCCESS / 错 PIN 绝不判 SUCCESS / 前 4 位与后 4 位必须拆开」。
- 界面「依据」卡新增一行**命中验证**，如实标注：命中链路已在真实 WSC 会话上跑通，
  但**尚未在外部实体 AP 上验证**（本机单射频无法自环：同信道自己的 STA 收不到自己的信标，
  实测确认；附近唯一声明可收 PIN 的是他人设备，不在授权范围）。

## [1.9.106] - 2026-12-20

> ### WPS PIN 页重做：只留有胜算的路径

- **拆半攻击从产品移除**（不是「藏起来」，是删掉）。理由三条实测事实：
  ① 拆半靠「前 4 位对 → AP 回 M3」判定，而本机系统 supplicant 的 logcat 里
  WPS 协议日志为 **0 行**，接管模式每轮尝试又是新会话、前后轮日志不可比；
  ② 上万次 × 8~30 秒 = 一天以上，中途必然触发 AP 限流/锁定；
  ③ 附近 26 个 AP 里 8 个在 WSC 中明确声明不收外部 PIN（0x2008），对它们跑拆半
  是纯无效负载。随之移除的还有：策略选择器、拆半确认框、断点续跑、进度重置、
  阶段分母 —— 它们都只服务于拆半。
- **计划驱动执行（显示与执行同源）**：新增 `wpsCurrentPlan()` 作为唯一决策点，
  界面渲染与执行循环吃同一份 `WpsPlan`。此前界面说「依次试厂商 → 弱 PIN」，
  实际只跑了其中一条。
- **启动闸门**：目标明确不收 PIN / 没有可用 PIN 来源 → 直接拒绝并说明理由，
  不再「先弹提示再点一次强制运行」。旧行为会让用户对着必然失败的 AP 等十几分钟。
- **接管自动启用**：系统 WPS 命令被裁剪，不接管就什么都收不到。取消「启用引擎」
  开关（那是要求用户理解一个他没得选的东西），改为开始前自动接管并提前说明会断网；
  「恢复网络」按钮保留为异常兜底。
- **协议仪表盘接线**：`renderWpsProtoCard` 此前只定义、无人调用 → 永远停在
  「等待任务…」。现在每条结果把 M2D / M3+ / E-Hash1 / E-Hash2 字段级事实送进仪表盘。
- **日志系统升级**：从「一坨字符串 + 按文案子串猜重要性」改为**带级别的条目**
  （DEBUG/INFO/OK/WARN/ERR + tag）。筛选变成三档（关键 / 问题 / 全部），
  正文按级别上色，问题计数做角标。旧调用点仍可用，级别按内容保守推断。
- **目标列表进弹窗**：26 个 AP 平铺会把「能不能打」挤出两屏。改为当前目标一行 +
  「选择」弹窗（含手动输入 BSSID）。行渲染复用原实现，不另写一套列表。
- **页面结构**：结论带（能不能打 / 正在干什么）→ 目标 → 将尝试 → 依据 → 动作 →
  进度 → 协议 → 日志。时间给区间（8~30 秒/次）不给单点，并显示「协议消息是否可读」。
- **自测（真机 e7 / FAST_E972）中发现并修掉三个真 bug**：
  1. **接管必失败**：`files/wpsrun` 里的文件是 root 进程写的（supplicant.log /
     wpa.conf / pid），应用自己删不掉这个目录，`deleteRecursive` 静默失败后
     目录留着 root 属主 → 写配置 `EACCES`。现在删不掉就用 root 删，并在失败信息里
     带上「目录 / 存在 / 可写 / uid」的现场取证。
  2. **手动输入 BSSID 后页面不刷新**：结论带还写「先选一个目标」、计划是空的、
     「开始」是禁用态。现在补上按钮 / 计划 / 依据三处刷新。
  3. **跑完结论带仍显示「可以打」**：任务已有终局判定（如「AP 不在配对窗口」）
     时，结论带必须显示结论，否则会被读成「还没开始」。
- **协议卡接线**：`renderWpsProtoCard` 有调用点后，仪表盘才真的显示
  M2D / M3+ / E-Hash1/2 与结论（此前永远停在「等待任务…」）。
- 门禁：11079 通过 / 0 失败（新增 `WpsPlanTest`、`WpsLogLevelTest`、
  `HalfAttackRemovedTest`；`WpsUiWiringTest` 按新契约重写）。

## [1.9.104] - 2026-12-20

> ### WPS 接管模式：预扫描修复 + 环境事实揭示

- **预扫描**（真机必需）：自带 supplicant 无扫描缓存，不预扫描则第一条 WPS_PIN
  直接 NO_RESPONSE（实测 ASSOC_COUNT=0 / PROTO=NO_M2D）。现在接管就绪后先
  `SCAN` 并等结果（≤12s）再置 ACTIVE；控制口客户端内置到 WpsNative，
  不依赖 helper 启动。
- **环境事实**：本机附近 24 个 AP 多为 Broadcom 参考实现，WSC 里声明
  `0x2008`（Display+PBC，无 Keypad/Label）→ 不收外部 PIN，
  执行时确实 M2D 后立即中止。扫描期能力判定与执行期 M2D 实测**互相印证**。
- 门禁：11024+ 通过 / 0 失败。

## [1.9.103] - 2026-12-20

> ### WPS 接管模式：自带 wpa_supplicant v2.10（真正能跑）+ 安全自愈

- **根因确认**：系统 supplicant 被厂商裁剪（`WPS_CANCEL`/`DISCONNECT`/`SCAN` 全回
  `UNKNOWN COMMAND`，logcat 里 0 条 WPS 日志）→ WPS 与拆半攻击在本机从设计上不可能工作。
- **接管模式**：打包完整 v2.10（含 Debian 动态加载器与依赖，17MB → 压缩 6.8MB），
  停系统 Wi-Fi 后独占 wlan0；`-dd -f` 把完整协议日志写到私有目录。
- **判据升级**：不再用「M2D 之后有消息」的启发式，改用 WSC 规范级 E-Hash 校验
  （`Enrollee proved knowledge of the first half` / `E-Hash1 ... does not match`）。
- **early-fail**：识别「M2D→ACK→EAP-FAILURE」（AP 不收外部 PIN）与 `AP-SETUP-LOCKED`，
  立即收工并给结论，不再空跑 12000 次、避免把 AP 越打越锁。
- **安全闭环**：先写恢复标记再停网；`stop()` 先杀进程再开开关；攻击线程 finally
  第一件事恢复网络；启动时检测残留标记自动恢复；界面常驻「恢复网络」按钮。
- **`svc` 必须绝对路径**：本机 `svc` 被 busybox 劫持成 runsv，`svc wifi disable` 静默无效。
- 门禁：新增 `WpsProtoLogTest`（22 项）、`WpsTakeoverWiringTest`（18 项）。

## [1.9.102] - 2026-12-20

> ### WPS PIN：状态清理 / 协议事件通道 / 拆半诚实化（判定链零改动）

以「怀疑态度」重审 WPS 全链路后，三处硬问题（均有真机取证）：

- **P0 每次尝试后从不清 WPS 状态**：全仓 `WPS_CANCEL` 0 处。supplicant 的 `wps_pin`
  在上一次流程未结束时返回 `FAIL-BUSY`，旧代码把 `FAIL*` 一律当 `CMD_FAIL` 丢弃 →
  除第一条外全部被拒（用户看到「WPS 不正常」）。修：`wpsCancel()` + 收尾清理 +
  `FAIL-BUSY` 先清理再重试一次（`BUSY_RETRY` 独立记账）。
- **P0 拆半判据在本机失效**：实测 `logcat -d -s wpa_supplicant` 里 WPS 相关行数为 **0**
  （全部行数 1），故 `logKind()` 恒 `NONE`、`HALF_OK`/`M2D_STALL` 永不触发。
  修：新增 `WpsEventTap`（事件解析 + 三态可读性）与 helper 侧 `EventReader`
  （ATTACH 事件流，后台线程，整批复用），`runOne` 逐条切片并把 `EV_*` 回传。
- **P0 页面承诺做不到的事**：拆半 readiness 现在依赖实测可读性
  （`NOT_OBSERVED` → 不可用；`UNKNOWN` → 受限）；通道行新增「协议消息：可读/未观测到/未测」；
  耗时不再写死「十小时」，按 30s × 12000 次给出真实估计。

- **P0 命令接受判定漏掉「命令不存在」**：本机 supplicant 被厂商裁剪
  （`WPS_CANCEL`/`DISCONNECT`/`SCAN`/`LIST_NETWORKS` 全回 `UNKNOWN COMMAND`），
  而旧判定只看 `startsWith("FAIL")` → 命令没执行却被当成已发出，白等满窗口记 TIMEOUT。
  修：只认「回显 PIN」或 `OK`；`UNKNOWN COMMAND` → `CMD_UNSUPPORTED`；
  `FAIL-BUSY` 无清理时等待重试 → `CMD_BUSY`；两者均进分类链（命令被拒）；
  环境检查明确告知「本机不支持 WPS_CANCEL」。
- **诊断可取证**：WPS 日志原来只在内存（界面 TextView），既不落盘也不进系统日志，
  用户报障时无法取证。现在同时写 `logcat -s WPAForgeWPS`。

验证：新增 `WpsEventTapTest`（21 项）、`WpsChainWiringTest`（25 项）；
`WpsModulesTest` 增加拆半三态反例（NOT_OBSERVED 必须不可用）。
真机只做只读与假 BSSID 探测，**未对任何真实 AP 发起 WPS**。

## [1.9.101] - 2026-12-20

> ### 以用户视角走查后修掉的显示一致性（不改判定链、不改版式）

- **进度卡冷启动为空**：暂停任务重开应用后，任务卡「已试 8 / 2493」，进度卡「已执行 — / 总数 —」。
  修：`seedProgressFromQueue()` 从队列任务灌回同一口径的数字。
- **同名 AP 无法区分**：目标列表与网络卡都补 BSSID（92:93 与 6A:93 是两套进度）。
- **「跳过」被说成「全部跑完，未命中」**：计划管理页按 `skipReason` 显示「跳过：原因」。
- **字典弹窗「当前: 未选择 · 2493 条」**：有活动任务时用任务字典名，不再自相矛盾。
- **换字典不说明**：换字典后提示「继续跑旧字典 / 开始用新字典」。
- **暂停态常驻「速率 待测 / 剩余 待估」**：暂停/准备中收起该行。
- **计划模式第二行重复**：改为结构化进度（第 K/N 本 · 完成 · 跳过 · 失败 · 剩余 · 整体%）。
- **「可以开始」与灰色开始按钮矛盾**：暂停态改指向「继续 / 停止」。
- 门禁：10932+ 通过 / 0 失败。

## [1.9.99] - 2026-12-20

> ### 破解页目标权威链 + 多字典/单字典切换 + 计划模式恢复

- **P0 顶部显示错网络**：恢复链先填 Prefs 记忆、再做任务升级，导致活动任务的 BOUND 被挡住。
  真机（1.9.98）：队列首条 92:93 的暂停计划任务，顶部显示 6A:93（未确认），继续跑 92:93。
  修法：新增 `ResumeTargetArbiter` 纯逻辑仲裁 + 重排恢复链（任务优先，记忆兜底）。
- **P0「继续」与显示不一致**：继续按钮按队列顺序取 PAUSED。现在与顶部共用同一仲裁。
- **P0 多目标混跑**：新增 `TaskQueue.nextPendingForTarget`，服务端锁定本轮目标，计划按同一目标加载。
- **P0 进程重启丢计划模式**：补「队列 fromPlan 任务 + 盘上非终态计划」判据，不再依赖服务实例。
- **P1 切换目标/字典**：`onTargetPicked` 统一入口；换目标自动重判计划；开始计划前作废本目标单字典待办。
- **P0 点继续后什么都没跑**：`resumeTask` 置 PENDING 后仲裁看不到它，改绑了别的目标的 PAUSED，
  服务端按错目标加载已终态计划并作废首条 → 「队列已结束」。修法：仲裁加 PENDING 层、
  `nextPendingForTarget` 先 PENDING/RUNNING 再 PAUSED、`runQueue` 允许改锁到别处的 PENDING。
- 门禁：新增 `ResumeTargetArbiterTest`（14 项）、`TaskQueueTargetScopeTest`（13 项）。

## [1.9.98] - 2026-12-20

> ### 多字典计划「一点开始就结束」修复

**P0 回归（1.9.86 引入）**：多字典计划点「开始破解」后一条候选都不执行，攻击流只有
「计划状态为 PAUSED：本轮不再取新任务」+「队列已结束」，界面停在「准备中」。

- 根因：`CrackService.loadPlanForRun()` 中「置 RUNNING」写在「归一 RUNNING→PAUSED」之前，
  刚设好的运行态被下一句立刻打回 PAUSED，`runQueue` 的首道守卫直接 break。
- 修法：收敛为纯函数 `DictPlan.runningForResume(State)`，顺序内建，调用方无法写反。
- 门禁：新增 `DictPlanResumeStateTest`（11 项），含「显式重放错顺序必须产出 PAUSED」的对照断言。
- 影响面：仅多字典计划；单字典破解、判定链、WPS 与界面零改动。已有计划文件无需清理，升级后直接开始即可续跑。

## [1.9.97] - 2026-12-16

> ### 冰晶玻璃 UI + 漏洞利用台 + 多字典可靠性
>
> 自 1.9.85 以来的首次发布：整合此前已完成但尚未发版的**多字典可靠性整改（1.9.86）、字典执行体系（1.9.87）、数据资产体系（1.9.88）**，同时采用冰晶玻璃 UI，并新增漏洞利用台。
> 破解判定链（DIRECT / INFERRED / NONE）、WPS 逻辑全程零改动。

### 一、多字典与字典体系可靠性（自 1.9.85 以来首次发布）

**多字典全链路整改（1.9.86）**：修复「说结束了还在跑」「已试 N 条却从头跑」「崩溃把没跑完的当已完成」等 P0×3、P1×6、P2×2；执行游标双轨收敛为唯一写入口；计划/队列状态分叉修复；性能专项——日志落盘提速 **22.5×**、计划读盘缓存、界面推送改写镜像；新增 `MultiDictReliabilityTest`（111 项）。

**字典执行体系（1.9.87）**：隔离机制溯源——只有「内置审计结论」与「用户显式操作」两个来源，无第三来源；准入预检统一；不可用按「跳过 + 原因」表达；整体进度口径统一。

**数据资产体系（1.9.88）**：16 项资产逐项盘点；按用途分组（能直接用 / 需配置 / 已不参与 / 需留意）；重复关系用真实内容比对；**配置不污染、恢复不偷跑**。

### 二、冰晶玻璃 UI（全站）

**质感**：深色表面由实心色块统一改为半透明磨砂玻璃。

- 玻璃质感由**半透明渐变与页面环境光晕**共同呈现，不施加内容自模糊（自模糊会导致文字模糊）；
- 顶沿一线**暖色微光**、底部沉暗、极淡暖白描边，层次靠深渐变 + 投影，不靠白亮高光（不泛白）；
- 环境光底加**极淡噪点颗粒**（约 5%），玻璃有真实材质纹理；
- 卡片、对话框、字典编辑器、关于页、三个利用台的深色表面全部接入，亮色保持实心。

**弹性**：Material 3 Expressive 的「有弹性的物体」质感。

- 漏洞利用页模块卡**弹簧入场**（过冲回弹）；
- 按钮按下微缩、松手过冲弹回；
- 页签**长按放大 + 提亮抬升**，松手回弹。

**动效与导航**：

- 页面支持**横向滑动切页**：跟手拖动并配合弹簧回弹，避免松手瞬间硬切换；
- 导航恢复为**六页签**：观测 / 审计 / 破解 / WPS / 漏洞利用（页签简写「漏洞」）/ 设置；
  WPS 入口恢复（此前改造曾移除该入口，本版予以恢复）。

**细节**：

- 分区标题加左侧琥珀竖条（统一视觉锚点）；
- 选中页签、主/危险按钮加投影抬升；
- 设计系统文本组件统一 `includeFontPadding=false`，垂直节奏更紧凑一致。

### 三、漏洞利用台（三个模块，新增）

首页「漏洞」页提供三张模块卡，点击「打开利用台」进入对应控制台：

| 模块 | CVE | 能力 |
|---|---|---|
| ASUS 路由器提权 → root | CVE-2026-93489 | 伪造管理员访问票 → 启用 SSH + 注入公钥 → root |
| GL.iNet WebDAV 越权 | CVE-2026-19979 | COPY/MOVE 目标路径不鉴权 → 越权读写路由器文件 |
| TP-Link 管理员凭据恢复 | CVE-2026-109506 | 捕获一次登录 → 反推可用的管理员密码 |

- 三个利用台 UI 风格统一（状态徽标 + 表单 + 运行/清理 + 终端日志）；
- 加解密核心与公开 PoC 逐字节对拍；功能链路对 mock 靶机验证；
- 内置 `arpspoof` ARM64 资产（TP-Link 捕获用）。

### 四、测试

- 全量门禁：**10892 通过 / 0 失败 / 283 个测试类**；
- 站点链接门禁全过（版本 1.9.97 / 193）。

### 五、已知边界（如实说明）

- 漏洞利用为**管理面（HTTP/管理接口）**利用，仅在**已连上目标网络、与路由器同网段**时有效；
- 只对**存在对应漏洞的型号/固件**有意义，其它厂商/新固件不会命中；
- 票伪造/覆盖类操作是**实验性载荷**，可能改动设备配置，跑完需在利用台「清理」；
- 均为**自有或已授权设备**使用；
- 本版**未做真实路由器实网验收**（只对 mock 靶机验证链路）。

## [1.9.88] - 2026-12-09

> ### 数据资产体系重构
>
> 上一轮（1.9.87）回答了「隔离是什么」。这一轮回答更根本的问题：
> **这 16 项资产到底是什么、从哪来、哪些能跑、哪些该留意。**
> 判定链（DIRECT / INFERRED / NONE）零改动。

### 一、16 项资产盘点定论（真机实测 2026-12-09）

| 资产 | 条目数 | 去重 | 角色判定 |
|---|---|---|---|
| 01 内置弱口令常用 | 2493 | 2493 | 词表 |
| 03 内置字母数字混合 | 13255 | 13255 | 词表（内置审计隔离中） |
| 06 通用密码数据集 | 4800 | 4800 | 词表 |
| 07 通用口令榜 TOP 3336 | 3336 | 3336 | 词表 |
| 08 年度高频口令 TOP 146 | 146 | 146 | 词表 |
| 90~93 规则（4 本） | 配置 4 行 | 展开执行 | 区间规则 |
| 94 号段模板 | 配置 4 行 | 展开为 0 | **模板**（不可执行） |
| 内置生成器 | 123 | 123 | 生成器产物 |
| 定向派生 · B101 | 24 | — | 派生数据（私有目录） |
| TRASH 4 项 | 62~4800 | — | 已归档 |

### 二、重复关系（真实内容比对，非文件名猜测）

- **06 与 TRASH-06 SHA-256 完全相同** —— 同一份数据的两个名字；
- TRASH-10（62 条）被 06 / TRASH-06 100% 包含，独立价值 ≈ 0；
- 07 与 06 重叠 1662 条（49.8%），但 07 仍有 1674 条独有 → **不合并**；
- 08 与 06 重叠 77/146（52.7%），另有 69 条独有 → 保留；
- 内部重复：全部 0（每本去重后无内部重复）。

### 三、数据模型：新增 Role 维度（任务书第三节）

旧模型把「词表 / 规则 / 模板 / 派生 / 生成器」全塞进 Lifecycle 一个维度，
用户看到「启用 11 项」却不知道其中 4 项是规则配置、1 项根本跑不了。

新增 `audit/AssetRole`（与 Lifecycle **正交**）：
Role 回答「这是什么」（WORDLIST / RULE / TEMPLATE / DERIVED / GENERATOR），
Lifecycle 回答「现在能不能用」。「能不能执行」= Role.executable && Lifecycle==ENABLED。

新增 `audit/AssetDupes`：IDENTICAL / CONTAINED / HEAVY / MODERATE / LIGHT 五级，
只报告 ≥20% 重叠；**只报告关系，不做自动合并**（任务书红线）。

### 四、资产中心重写（任务书第六节）

首页从「技术统计弹窗」改为四段式普通用户语言：
【能直接用的字典】【需要先配置才能用的】【已经不参与执行的】【需要留意的】，
明确「资产数 ≠ 可用字典数」。
详情页六区块：这是什么 / 数据量 / 来源 / 质量 / 与其它数据的关系（真实内容比对）/ 详细诊断。

### 五、配置不污染（任务书第七节硬要求）

资产状态变更（`AssetLifecycle.setLifecycle`）**只写** `dict-assets.v1`，
不触碰 `plans/*.plan.json` 与 `queue.json` —— 新增测试用临时文件比对内容与 mtime 钉死。
恢复（restore）只回位文件 + ENABLED，**不自动加入任何多字典配置**。

### 六、验证

新增 `AssetSystem1988Test`（62 项）：Role 判定 / Dupes 五级 / 16 项真实资产分类 /
不污染临时文件验证 / 隔离语义。全库 283 个测试类 10890 项全绿。

## [1.9.87] - 2026-12-09

> ### 字典执行体系结构性整改
>
> 本轮不是修 Bug，而是把「隔离是什么」「谁能推进计划」「不可用怎么表达」
> 「整体进度怎么算」四件事钉成契约。**破解判定链（DIRECT / INFERRED / NONE）零改动。**

### 一、隔离机制溯源（任务书最高优先级）

**结论：现有隔离只有两个来源，没有第三个。**

| 来源 | 位置 | 性质 |
|---|---|---|
| 内置表硬编码 | `BuiltinDicts.ITEMS` 里的 `Status.QUARANTINED` / `ARCHIVED` / `TEMPLATE` | 随包发布的**审计结论** |
| 用户显式操作 | `DictActivity.applyLifecycle` → `AssetLifecycle.setLifecycle` | 用户点「停用 / 归档 / 重新启用」 |

**关键证据**：真机上 `/data/data/.../files/dict-assets.v1` **不存在** ——
说明用户从未手动隔离过任何字典。03「内置字母数字混合」的 QUARANTINED
完全来自 `BuiltinDicts.java:387` 的硬编码（78.8% 是英文词典词，名称不成立）。

`CrackService` 与 `MainActivity` **全文没有** `AssetLifecycle.setLifecycle` 调用 ——
执行过程不会产生隔离副作用。

**语义混用清单**（任务书要求拆清）：

| 枚举值 | 真实含义 | 是否阻断执行 |
|---|---|---|
| `ENABLED` | 可用 | 否 |
| `QUARANTINED` | 内置表内容审计不通过 / 用户手动停用 | 是 |
| `ARCHIVED` | 用户归档（文件在回收站） | 是 |
| `IMPORTING` | 导入未完成 | 是 |
| `MISSING` | 记录在、文件没了 | 是 |

前两个语义被同一个枚举承载：**「审计结论」与「用户选择」混在一起**。
本轮不拆枚举（改动面过大、会破坏兼容），但明确规则：
**任何非 ENABLED 一律阻断执行，且必须向用户显示原因**。

### 二、P0：十几本字典点开始无法启动（用户反馈）

**根因**：`MainActivity.startConnectAfterGuards` 的准入闸门无条件检查
`currentDictPath`。而多字典模式下这个字段是**上一轮单字典模式留下的残留**
（可能是空，也可能是某本已被隔离的旧字典）。一旦它指向隔离字典，
整条计划被一句「当前字典不可用」挡住 —— 而那本根本不在本次计划里。

**修复**：闸门加 `!usePlanMode` 前置条件；多字典改由新增的
`validatePlanBeforeStart(p)` 对整个计划逐本预检：
- 全部不可用 → 拒绝启动，**逐条列出哪一本、为什么**；
- 部分不可用 → 明确告知会跳过哪几本，然后照常启动。

### 三、P0：字典被静默自动加入计划

`DictActivity.planAddSelected` 旧实现：**用户一本都没勾选时，把目录里所有字典
一次性塞进计划**。这正是「不知道某些字典为什么会被自动加入」的直接来源。

**修复**：删掉兜底。没勾选 → 明确提示「请先长按进入多选」，什么都不加。

### 四、P0：加入计划时不做准入

`addEntriesToPlan` 旧实现只做「内容 SHA 去重」，不看生命周期。
用户可以把已隔离 / 已归档 / 文件已删的字典放进计划，等到点开始才被拒。

**修复**：加计划前先过 `DictAdmission.check`，分三类如实回报：
`added` / `dup` / `blocked`（带原因，并弹窗逐条列出）。

### 五、P0：重复派生（1.9.86 引入的回归）

`skipCurrentPlanItem` 自己做了 `apply(MISS)` + `precheckPlanCurrent` + `deriveForPlan`，
而 `executeTask` 返回后 `finishTaskEarly → reportToPlan` 又做一遍。
真机实证：队列里同一本字典两条任务（一条 STOPPED、一条 PAUSED），
日志「跳过「03 内置字母数字混合」」打印两次。

**修复**：`skipCurrentPlanItem` 只记事实（任务状态 + skipReason + 条目 skipped），
推进与派生交给**唯一责任方** `reportToPlan`。

### 六、P0：`stopAll` 漏作废 PAUSED 任务

旧实现：当前任务只在 `RUNNING` 时改 STOPPED；排队循环只处理 `PENDING`。
用户「先暂停、再停止」时，那条 PAUSED 任务被原样留在队列里
（queue.json 实测两条同名任务）。

**修复**：判据统一到 `TaskQueue.isLive`（PENDING|RUNNING|PAUSED），
与 `nextPending` / `hasWork` / `stopPlanTasks` 完全一致。

### 七、派生幂等 + 队列自愈

`deriveForPlan` 现在自带去重：同目标 + 同字典路径 + 活动态 → 复用不新建。
新增 `dedupePlanTasks`：`runQueue` 开跑前清理已存在的重复项
（保留进度最靠后的一条，其余置 STOPPED 并写原因）。旧版本留下的脏队列能自愈。

### 八、整体进度（产品需求）

旧实现只有一个 `progress()` 浮点数，把「跳过」算成完成、把「失败」也算完成。
新增 `DictPlan.snapshot()` 返回结构化 `Progress`：

```
第 3/5 本 · 完成 2 · 跳过 1 · 失败 1 · 剩余 1 · 整体 60%
```

**百分比口径（明确写死）**：`已得出结论的本数 / 总本数`。
当前本**不**按内部条数折算进整体进度 —— 不同字典条数差几十倍，
折算出来的百分比没有可比性。当前本自己的进度单独显示。

### 九、测试

新增 `DictExecutionContractTest`（36 项）：隔离来源、准入阻断、派生幂等、
作废范围、进度口径、唯一责任方。

门禁：**10824 通过 / 0 失败 / 282 个测试类**。


## [1.9.86] - 2026-12-09

> ### 多字典任务系统全链路可靠性整改 + 性能专项
>
> 本轮不是给已知 Bug 打补丁，而是把「计划 / 队列 / 执行游标 / 准入 / 持久化 / 界面」
> 六处的一致性收敛成明确契约。**破解判定链（DIRECT / INFERRED / NONE）零改动**，
> 不降低任何判定标准，不把 INFERRED / NONE 变成 SUCCESS。

### 一、P0：计划与队列状态分叉（用户报的「说结束了还在跑」）

真机日志实证：`10:25:00 计划已随停止落盘（STOPPED）` → `10:25:05 从第 12 条继续`。

两个病灶同时存在：

| 位置 | 旧行为 | 后果 |
|---|---|---|
| `CrackService.runQueue` finally | 只清 `planMode`，`plan` 字段留着 | `planForDisplay()` 永远返回上一轮的旧计划，界面永远显示「已结束 / 当前第 N 本」 |
| `TaskQueue.stopPlanTasks` | 只把 `PENDING → STOPPED` | `PAUSED`/`RUNNING` 的计划任务留在队头，下次被当**普通任务**跑掉 |

修复：finally 同时清 `plan`/`planFileKey`；`planForDisplay()` 以 `planMode` 为前提；
`stopPlanTasks` 覆盖 `PENDING|RUNNING|PAUSED`（判据收敛到新增的 `TaskQueue.isLive`，
`nextPending`/`hasWork` 也走同一个定义，不再有三份重复判据）。

另加一道硬闸：`runQueue` 取到任务后，若 `task.fromPlan` 而当前没有 RUNNING 的计划，
**一律作废并记日志**，绝不把它当单字典任务执行。

### 二、P0：执行游标双轨分叉（「已试 45 条却从头跑」）

`Item.offset`（DIRECT 边界，全 TIMEOUT 时恒 0）与 `Item.execOffset`（真实执行位置）
被各写各的；恢复路径一半读前者、一半读后者。

修复：新增 `Item.setCursor(directBoundary, executed)` 作为**唯一写入口**
（offset 只前进不后退、execOffset 取较大值、强制 `execOffset >= offset`）；
新增 `Item.normalizeCursor()` 在反序列化时清除越界游标；
`reportToPlan` / `deriveForPlan` / `ensurePlanTask` / `applyPlanOverrides` 全部改用它。

### 三、P0：`recover` 只改顶层状态，把没跑完的当已完成推进

`DictPlan.recover` 只把 `state` 从 RUNNING 改成 PAUSED，`Item.local` 不动。
而 `PlanRecovery.decide` 的推进判据是 `cur.local` —— 崩溃窗口里 `local` 可能是
`DONE_MISS`，恢复时就会**把一本根本没跑完的字典当成已完成，直接漏跑一本**。

修复：新增 `DictPlan.recoverInPlace()`，成对归一顶层与条目状态。

### 四、P1：`resetProgress` 漏清 `execOffset`

用户点「重置进度」后 `resumeStart()` 仍返回旧位置（如 44），计划从第 45 条开始跑。
修复：显式 `execOffset = -1`。

### 五、P1：第一本字典完全没有准入预检

后续每一本都有预检（`reportToPlan` / `createPlanTask`），**唯独启动接管的第一本漏着**。
于是第一本若已被隔离/停用/删除：建任务 → 置 RUNNING → 执行时被拒 → 候选为空 →
`DONE_MISS` → 计划按 MISS 前进。用户只看到「任务闪一下就变未命中」，既不知道
这本根本没跑，也不知道原因。

修复：新增统一实现 `precheckPlanCurrent(p)`，**三处共用**（启动接管、接力前进、
恢复补建）。不可用的本记 `skipped` + `skipReason` 并按 MISS 语义推进；
全部不可用则计划落终态并作废残留任务。

同时把 `executeTask` 的顺序改成「先过准入，再置 RUNNING」——旧顺序会在盘上留下
「RUNNING 且 dictPath 已被清空」的坏状态。不可用时走新增的
`skipCurrentPlanItem()`：任务记 `STOPPED` + `skipReason`（不是 `DONE_MISS`——
那是对用户说谎），计划按 MISS 前进。

### 六、P1：`onBlocked` 之后队列继续吃任务

旧实现只置 `running=false` + `stopSelfSafe()`，既没有 `stopRequested=true`，
也没把 BLOCKED 上报计划。于是环境已坏却把后面每一本都跑成 STOPPED，
计划永远停在 RUNNING。

修复：先 `reportToPlan(ft, false)` 落 BLOCKED，再 `stopRequested = true`。

### 七、P1：`finishTask` 的 DONE_MISS 分支会覆盖用户刚按的「停止」

旧实现只在 PAUSED 分支回读盘上状态。引擎收尾那几十~几百毫秒里用户点停止：
`stopAll` 落 STOPPED → `finishTask` 用内存的 DONE_MISS 写回 → 停止被抹成
「跑完了没命中」，计划还因此自动前进下一本。

修复：回读提到函数最前面，四个分支共用同一份 `onDisk`；`stoppedOnDisk` 时
一律按 STOPPED 处理。

### 八、P1：`revivePlanTask` 只认 PAUSED，RUNNING 假复活

`PlanRecovery.decide` 的判据是 `PAUSED || RUNNING`，但 `revivePlanTask` 只改 PAUSED。
盘上残留 RUNNING 时：计划被落成 RUNNING → 复活函数静默什么都不做 → 那条 RUNNING
带着旧 `execIndex` 直接被跑，「上一轮没跑完」这件事被完全掩盖。

修复：两种状态都归一为 PENDING 并置 `interrupted`；改不到任务时返回 false，
调用方把计划回落为 PAUSED 并写日志（不假装成功）。

### 九、P1：`planStop` 用空键读盘，静默不落 STOPPED

`planFileKey` 为空时 `fileFor(ctx, "")` 落到 `plans/unbound.plan.json`，
读到空计划直接 return —— 真正的计划文件仍是 RUNNING，下次启动照样自动继续。

修复：键为空时按「当前队列目标」推导；落盘失败显式写日志告警。

### 十、P1：`DictPlan.save` 失败不回滚内存

旧实现内存已改、盘上未改，之后 `planForDisplay` 显示新状态、`planStop` 又以这份
内存再写一次。修复：成功时把落盘文本记为回滚基准，失败时用它**原样恢复内存**；
`toJsonString()` 内部异常改为显式标记，残缺 JSON 拒绝写盘。

### 十一、P2：`ensurePlanTask` 会复用用户的普通任务

旧判据只有「同路径 + 活动态」，用户的普通任务会被计划当成自己的任务复用，
并改写 `offset`/`skipPolicy`。修复：要求 `fromPlan == true` 且目标网络一致。

### 十二、P2：`PlanRecovery` 关自动连跑时「点继续没反应」

`ADVANCE_THEN_CREATE` 分支不检查 `s.advanced`，关自动连跑时指向同一本，
上层 `apply(MISS)` 又落回 PAUSED，`createPlanTask` 返回 true 不启动。
修复：不 `advanced` 时返回 `NONE`（停在原地等用户决定）。

### 十三、性能专项（有实测数据）

| 项 | 改动 | 实测 |
|---|---|---|
| 日志落盘 | 逐行 `FileWriter(append)+close` → 批量 32 行 + 复用句柄 | **22.5×**（17.1 → 0.8 µs/行，2000 行） |
| 界面队列推送 | `notifyQueue` 每次全量读盘+解析 → `TaskQueue.loadSnapshot` 用写失效镜像 | 20 条任务省 0.59 ms/次，一次任务收尾调用十余次 |
| 计划读盘 | `filePlan()` 每次读盘+解析 → 按 mtime+长度缓存 | 一次界面刷新从 3 次读盘降为 0~1 次（全在主线程） |
| 线程安全 | `callbacks` 改 `CopyOnWriteArrayList`；`currentTask` 加 `volatile` | 消除 CME 导致任务卡 RUNNING 的隐患 |

**重要边界**：`TaskQueue.load()` 的四态读取（COMPLETE/ABSENT/CORRUPT/IO_ERROR）
与隔离判定**一字未动**。镜像只服务界面推送，不参与任何恢复或判定 ——
用正确性换速度是不允许的。

### 十四、界面一致性

`updateConnectDict()` 的显示优先级改为：
① 活计划（未终态）→ 计划第几本；② 无活计划但队列有 RUNNING/PAUSED 任务 →
**显示那条任务的字典名**；③ 都没有 → 单字典。

终态计划不再只是「拦住」：新增一键「重置进度并重跑」（保留成员与顺序，
只清零 index / offset / execOffset / local / skipped，不动已试记录与账本）。

### 十五、测试

新增 `MultiDictReliabilityTest`（111 项）：游标单调性、作废范围穷举、
状态归一、准入跳过语义、持久化往返、恢复决策五分支、跨字典隔离、
连续 12 本接力、命中即停、暂停/继续/停止/阻塞、关自动连跑。

门禁：**10788 通过 / 0 失败 / 281 个测试类**。


## [1.9.83] - 2026-12-05

> ### 全系统审计整改：闸门收口补全、隔离准入修复、下载链路加固、WPS 滚动修复

本轮来自 `WPAForge-FULL-SYSTEM-AUDIT-20261203`。**破解判定链零改动。**

### 一、P0：服务端隔离被绕过（A-01）

`DictAdmission.checkByName` 对非内置字典 `id` 恒为 `null`，跳过 `AssetStore` 查询。
用户在字典管理页停用一本自备字典 → 写入 store（键 `user:<sha256-16>`）→
服务端算不出同一个 id → 一律 `ENABLED` 放行。

修复：非内置时按**文件内容 sha256** 构造 `AssetId.user(...)`，
与 `DictStore.Entry.assetId()` 同规则。文件未改动则两边 id 一致。
`BuiltinDicts.sha256(File)` 提升为 `public`。

### 二、P1：闸门收口补全五处（A-09）

1.9.82 声称「PassphraseGate 是唯一闸门」，但独立复核全仓扫描发现还有五处各写各的：

| 位置 | 旧规则 | 可复现后果 |
|---|---|---|
| `PlanFilterStats:96` | 只判长度 | 出厂 `08 年度高频口令 TOP 146.txt` 在此算 **146**，`load` 得 **145** |
| `DictRule.expand` | 只判长度 | 规则写 `前缀:密码` → 中文候选直通 `CrackEngine.tryOne` |
| `CnHot` | `ch < 33 \|\| ch > 126` | 比闸门更严，`"my pass 1"` 被拒 |
| `DictGenerator.add` | 只判长度 | `importLines` 灌中文时不拦 |
| `SeedDeriver` | 只判长度 | VALUE 层不经 `add()`，中文姓名直通 |

全部改调 `PassphraseGate.accept()`。
`CrackEngine.isValidLength` **不动**（判定链冻结区，它是最后防御不是唯一闸门）。

新增 `PassphraseGateCoverageTest`（353 项）锁住这五处。

### 三、P1：下载链路加固（A-02/A-04/A-05/A-06）

| 问题 | 修复 |
|---|---|
| 只判长度不判 ASCII | 改用 `PassphraseGate.accept`，统计剔除条数并上报 |
| 直接写目标文件，中断留残缺 | 先写 `.tmp` + `fsync`，成功后 `renameTo` |
| 只判 200，HTML 错误页当字典 | `Content-Type` 含 `text/html` / `application/json` 时换通道 |
| 同名源静默覆盖用户文件 | 已存在时加 `-2`/`-3` 序号，保留原文件 |

### 四、P2：09 归档状态不自愈（A-08）

ARCHIVED 清理只写在 `release()` 里，而 `release()` 被 `.builtin_v8` 标记挡住后
永不自动跑。09 是在标记写入**之后**才被标 ARCHIVED 的，于是永远留在字典目录
（02/10 是更早那次 `release()` 清的）。

新增 `BuiltinDicts.reconcileRetired(Context)`：只清 ARCHIVED、无标记短路、幂等、
判据与 `release()` 完全一致。字典管理页每次进入跑一次即自愈。

### 五、UI：WPS 页滚动 + 执行通道文案（U-01/U-02）

**U-01** 两层根因：
1. `mainScroll` 五页共用，切页不重置 `scrollY` → **已修**（`lastShownTab` + `scrollTo(0,0)`）
2. `buildWpsTab` 调 `runWpsEnvCheck` 写日志触发 `fullScroll(FOCUS_DOWN)` → 属日志区自身滚动，留待真机确认

**U-02** `"当前: Root 模式（推荐）"` → `"当前执行通道：Root"`，
说明句加「这是当前**唯一**支持的执行通道」。
（`Prefs.mode()` 恒返回 `MODE_ROOT`，Shizuku/免 Root 已在 1.9.24 移除）

### 六、未修（记录在案）

- **A-03** 下载零来源记录 —— 需新增 sidecar 元数据层，属功能迭代
- **U-03** 两套弹窗并存（NetDialog 18 处 / AlertDialog 15 处）—— 需视觉设计决策
- **M-01** 计划接力不预检准入 —— 不导致数据错误，属体验优化
- **改名绕过隔离** —— 「内容即身份 vs 名字即身份」的架构选择，需独立决策

### 七、测试

新增 3 个测试类：
- `UserDictAdmissionTest` 13 项（UI 与服务端 id 一致性）
- `PassphraseGateCoverageTest` 353 项（五处闸门收口）
- `DictAdmissionGateTest` 62 项（1.9.82 已有，本轮保持）

全量门禁：**10523 通过 / 0 失败 / 275 类**（1.9.82 为 10157/0/273）。

## [1.9.82] - 2026-12-05

> ### 字典链路整改：统一闸门、隔离不可执行、空模板单独状态

本轮只修**正确性**，不动任何候选内容、词根、后缀、组合、排序、预算策略。
生成器产出与 1.9.81 逐条一致（`f089a4c5…`）。

### 一、P0-1：QUARANTINED / ARCHIVED 真正阻断执行（F-02）

**问题**（审计 `GENERATOR-AUDIT.md` §5 F-02）：
`AssetMeta.usable()` 全仓只被测试和统计分支引用，**没有任何执行路径调用它**。
于是隔离的 `03 内置字母数字混合`（13255 条里 10440 条是英文词典词）
照样出现在「选择字典」里、照样能被选中整本跑完。这是「修了 UI 没修行为」。

**修复**：新增 `audit/DictAdmission.java`，唯一准入判定。四道防线全部接上：

| 防线 | 位置 | 作用 |
|---|---|---|
| ① 列表 | `MainActivity.showDictPicker` | 不可用项不列入可选；改为附注说明「N 本已隔离/归档/为空」 |
| ② 加载 | `MainActivity.loadDictFile` | 选中后、读盘前再查一次 |
| ③ 入队 | `MainActivity.startConnect` | 点「开始」后、写队列前再查一次 |
| ④ 执行 | `CrackService.executeTask` | 服务端权威，加载候选前最后一次 |

四道**各自独立**，任一处被绕过其余仍生效。拒绝时：
- 给出明确原因（隔离/归档/导入中/缺失/空内容）
- **不清空当前字典**、**不静默换成别的字典**
- 服务端拒绝时把 `dictPath` 置空，避免每次重试都撞同一道墙

生命周期以 `AssetStore` 持久化记录为权威，用户手动停用/重新启用的操作优先生效。

### 二、P0-2：merge / save / load 共用同一校验闸门（F-01）

**问题**：四条路径各有一套闸门。

| 路径 | 长度 | ASCII |
|---|---|---|
| `BuiltinMerge.merge` | ✅ | ❌ |
| `DictStore.merge` | ✅ | ❌ |
| `DictStore.load` | ✅ | ✅ |
| `DictStore.save` / `writeAtomic` | ❌ | ❌ |

实测后果：精华包 `raw=10775 → kept=8632 → load=8631`。差的那 1 条是
`top2025.txt` 里的 `contraseña` —— 合并时收下、保存成功、统计报 8632，
加载时被 ASCII 闸门拒掉。用户看到「已生成 8632 条」，实际只能跑 8631 条。

**修复**：新增 `audit/PassphraseGate.java`，唯一闸门（8–63 位、0x20–0x7E）。
`BuiltinMerge` / `DictStore.merge` / `DictStore.load` / `DictCount.isValid` /
`TargetDictBuilder.isUsablePassphrase` 全部改调它。
`DictStore.isAsciiPassphrase` 保留为 `@Deprecated` 兼容壳，实现转发到闸门。

合并结果新增 `rejectedCount` 与 `rejectedByReason`，UI 如实报出
「另有 N 条未通过校验已剔除」—— 不静默丢弃、不伪造计数。

**数字变化**：`raw 10775→10774`、`kept 8632→8631`。
这不是内容变少，是**虚高的那 1 条被如实剔除**，统计与可执行数从此一致。

### 三、P1-1：空模板不再伪装成可执行资产（F-03）

**问题**：`94 规则-本地号段模板` 前缀为空 → 展开 0 条 → 实际不可执行，
但 `BuiltinDicts.java:389` 未传 status，默认 `ACTIVE`。

**修复**：`BuiltinDicts.Status` 新增 `TEMPLATE`。语义与另外两个都不同：

| 状态 | 释放到磁盘 | 可执行 | 含义 |
|---|---|---|---|
| `ACTIVE` | ✅ | ✅ | 内容与名称一致 |
| `TEMPLATE` | ✅ | ❌ | 结构正确但内容未填 |
| `QUARANTINED` | ❌ | ❌ | 内容与名称不符 |
| `ARCHIVED` | ❌（进回收站） | ❌ | 已停用 |

模板**必须释放**（用户要打开填前缀），但**不可执行**。
新增 `Item.releaseable()` 与 `BuiltinDicts.releaseableItems()` 表达这个区别；
`release()` 与 `migrateLegacyNames()` 改用 `releaseableItems()`。

`DictAdmission` 另有一条通用规则：`validRecordCount == 0` 一律不准入，
不管生命周期是什么 —— 这条覆盖所有「空内容」情形，不只 94。

### 四、P1-2：文案数字不再硬编码

**问题**：`buildEssentialPack` 的注释写「7 本核心档」「合计约 1.35 万条」
「并集约 1.08 万条」；而 `mergeableCore()` 实际只返回 4 本，实测 10774 / 8631。

**修复**：注释改为不写死数字；Toast 文案里的每个数字都取自
`BuiltinMerge.Out`（本次真实合并结果），并新增「被闸门剔除 N 条」的说明。

### 五、测试

新增 `audit/DictAdmissionGateTest.java`（62 项）：闸门边界、全链路一致性、
生命周期拒绝、空内容拒绝、统计恒等式。

既有测试按预期更新（不是放宽，是**期望值跟着真实行为变**）：
- `SourceRankTest`：可发布集合 9→8、穷举档 5→4（94 改为 TEMPLATE），
  并新增三条断言锁住「TEMPLATE 可释放但不可执行」
- `BuiltinDictAuditTest`：10775→10774、8632→8631、`[2493,75,3011,3053]`→`[2493,74,3011,3053]`，
  并新增两条断言：拒掉 1 条且原因是 `NON_ASCII`、结果里不含 `contraseña`

全量门禁：**10157 通过 / 0 失败 / 273 类**（1.9.81 为 10090 / 0 / 272）。

## [1.9.81] - 2026-12-05

> ### WPS 主动扫描 + 统计维度分离 + 字典页布局回收

### 一、WPS PIN 页改为用户主动扫描

**旧行为**：`MainActivity.java:2049` 在 `buildWpsTab()` 末尾无条件 `doWpsScan()` ——
用户一进 WPS 页就发起一轮主动扫描，必须等约 14 秒，且扫描要走 root 通道读 supplicant。

**新行为**：进页只做只读环境检查（`runWpsEnvCheck` 不扫描），
扫描必须由用户点「扫描 AP」触发。初始状态显示「尚未扫描」。

审计确认自动触发点**只有这一处**：`onResume` 只恢复 autojoin + 读统计，
`buildWpsTab` 只在 `pageBuilt[3]==false` 时调一次，无 `postDelayed`/`Handler`/监听器。

### 二、数据集中心统计分两维度

**旧展示**：
```
共 18 项
· 正常可用: 13   · 待审查: 8   · 已隔离: 1   · 已归档: 4
```
13+8+1+4 = 26 ≠ 18。因为「待审查」是**质量/来源**维度，
与生命周期**正交**，本来就该与 13 重叠。

**新展示**：
```
共 18 项数据资产

【生命周期】（互斥，合计 18）
· 启用 13 项
· 隔离 1 项
· 归档 4 项
  小计 18 / 18 ✓

【其中需要留意】（质量/来源维度，与上面重叠，不参与合计）
· 启用项里有 8 项来源不明或含可量化杂质
```

不是改 UI 数字掩盖，而是把两个维度显式分开。

### 三、字典页头部回收 159 px

**旧布局**：数据集中心按钮用 `MATCH_PARENT` 独占整行，
列表起始位置从 1.9.79 的 y=511 掉到 y=670（+31%），一屏少看 1~2 本字典。

**新布局**：三个按钮 `weight=1` 三等分 `[+ 添加字典] [搜索] [资产]`。
数据集中心是高级管理功能，不该为它让出 159 px；
但也不能藏进菜单（用户找不到），所以保留一屏可见，只缩小标签。

### 四、服务权威恢复补快照校验

`restoreSelectionFromAuthority` 从引擎恢复字典时直接赋 `currentDict`，
不校验磁盘文件是否已被改动 → 可能「UI 显示旧条数、实际跑新内容」。
现在补一道只读校验：文件哈希与快照不一致时记一条提示（不打断、不清空）。

### 五、测试

新增 `DictAudit1981Test`（23 项）：钉住上述四条结构约束。

`WpsUiInteractionTest` 契约反转：从「必须有进页自动扫描」改为
「必须没有无条件自动扫描 + 必须有按钮接线 + 必须有初始态提示」。

---

## [1.9.80] - 2026-12-05

> ### 字典资产专业化：数据模型 / 生命周期 / 数据集中心

把字典管理从「文件列表」升级为「数据资产管理系统」。

### 一、稳定资产身份（AssetId）

新增稳定 ID，不依赖中文、英文、文件名或 UI 文案：

```
builtin:<asset>                     内置表
rule:<asset>                        内置规则
user:<sha256-16>                    用户导入（内容即身份）
derived:<targetKey>:<fingerprint>   按目标派生
generator:<sha256-16>               内置生成器
test:<sha256-16>                    测试数据
archived:<sha256-16>                归档资产
```

用户导入用内容哈希：同一份词表复制两份放在不同目录会被认成同一资产。
`groupKey` 降级为纯迁移工具，不再承担身份职责。

### 二、三维度正交（AssetMeta）

`Lifecycle`（ENABLED/QUARANTINED/ARCHIVED/IMPORTING/MISSING）×
`Quality`（CLEAN/PARTIAL/BAD/UNKNOWN）×
`Provenance`（VERIFIED/PARTIALLY_VERIFIED/UNKNOWN/SELF_MADE）

旧 `Status` 一个枚举装三件事，无法表达真实组合：
- 06 → ENABLED + PARTIAL + PARTIALLY_VERIFIED（三维各不同）
- 10 → ARCHIVED + CLEAN + VERIFIED（内容干净、来源可证，但零增量）

用户只能改 Lifecycle；Quality 与 Provenance 是审计结论。

### 三、十字段统计（DictCount 扩展）

rawRecordCount / parsedRecordCount / uniqueRecordCount /
validRecordCount / invalidRecordCount / duplicateRecordCount /
rejectedRecordCount / expandedCount / executionLimit / processedCount

旧版把「记录行数」「解析数」「唯一数」压成一个 recordCount。
界面「N 条」一律用 validRecordCount。

### 四、生命周期持久化与迁移保护（AssetStore + AssetLifecycle）

- 生命周期记录覆盖写，迁移记录追加写（永不覆盖）；
- 六步迁移保护：校验目标不存在 → 前哈希 → 回收站备份 → 复制 → 后哈希校验 → 删源；
- 目标已存在时**绝不覆盖**；任何失败都不损失原文件；
- 恢复重名加 `-恢复` 后缀（磁盘标识，不随语言变）；
- 重复识别按内容哈希，不看文件名。

### 五、数据集中心（UI）

新增总览页 + 详情页：

- 总览：总数 / 正常 / 待审查 / 隔离 / 归档 / 回收站
- 详情：概览 / 数据统计（十字段）/ 来源与许可证 / 质量报告 / 历史记录 / 管理操作
- 未知来源明确显示 UNKNOWN，不做任何质量判断
- 停用、归档、重新启用都能在详情页直接操作

### 六、阶段 A 审计（全量，无抽样）

`tools/audit-dict-assets.py`：13 本字典逐条扫描。
`tools/audit-alnum-deep.py`：13255 条全量结构审计。
`tools/audit-wpa4800-source.py`：4800 条排序结构审计。

**修正 1.9.79 的一个错误结论**：
上一轮称「06 整本是英文词典」，错了。形态占比（纯字母 83.2%）没错，
但由它推出的结论错了 —— 错在只看形态，没看排序结构。

正确发现：前 4646 条升序仅 5.0%（非字母序，前 20 命中 12/12 公认高频口令），
后 154 条严格降序（zzzzzzzzzz → 00001111）。
所以是「频率榜 + 词典倒序残段」的拼接，不是一整本词典。

方法论修正：形态占比不能区分「词典」与「频率榜」，
**排序结构才是决定性判据**。

---

## [1.9.79] - 2026-12-05

> ### 字典体系整改：让数据、名称、统计与实际行为一致

本次不是增加字典数量，而是纠正错误的产品定义。审计发现三类问题同时存在：
**内容层**（三本字典 63~83% 是英文词典却叫「弱口令」）、
**计数层**（同一本字典有 4 / 1 亿 / 20 万 三个数字）、
**状态层**（破解页说「未选择目标」而字典面板说「本目标: B210」）。

### 一、字典产品决策

**停用归档（文件保留，移入回收站，可恢复）**

- `02 内置纯数字弱口令`：名为「纯数字」，实际 2147 条里只有 20 条是纯数字（0.9%），
  1358 条是英文词典词；且存在 41 组「半截词与完整词同存」（`alexande` / `alexander`），
  证明内容来自词典截断而非口令统计。来源不可述。
- `10 WPA 起步 TOP 62`：62 条全部已被 `06` 与 `07` 覆盖，没有独立增量价值。
- `09 中文高频口令`：派生时该桶 cap=30 只取头部，头部 30 条全是纯数字与谐音数字，
  与「通用弱口令」桶高度重复；真正的拼音 / 姓氏段在第 62 条之后，永远进不了桶。

**隔离（不发布、不作为核心展示，资产原地保留供审计）**

- `03 内置字母数字混合`：13255 条里 10440 条（78.8%）是纯小写英文词典词，
  289 组截断词对，153 条 `aaaaa11111` 类机械矩阵。名称不成立。

**改名保留**

- `06 WPA 专用 TOP 4800` → `06 通用密码数据集`。来源 SecLists（MIT）可证，
  但「WPA 专用」这个命名不成立 —— 其内容是通用密码，不是 WPA 专属统计。

### 二、计数口径统一

新增 `DictCount`，把一本字典的数字拆成五个明确定义：
`recordCount`（记录行数）/ `expandedCount`（理论条数）/
`validCount`（实际可执行）/ `invalidCount`（被闸门拒掉）/ `duplicateCount`（文件内重复）。

**界面显示「N 条」一律是 `validCount`。**
规则字典不再显示「4 条」（配置行数）或「1 亿条」（区间理论值），
而是「约 20 万条」—— 与 `load()` 真实产出完全一致，进度条因此能走到 100%。

### 三、目标状态单一来源

新增 `TargetState`，区分四种语义：
`NONE` / `REMEMBERED`（上次记忆，**不代表当前有效**）/ `SELECTED`（本次选择）/ `BOUND`（任务绑定）。

启动时无条件从持久化恢复，恢复出来标为 `REMEMBERED`，界面显示「上次: X（未确认）」——
不再把历史值当成当前有效目标，也不再出现「破解页说没有、字典面板说有」的同屏矛盾。

### 四、文件身份与语言解耦

`DerivedDicts.targetedName()` 的前缀改为**硬编码中文**，不再跟随界面语言。
`groupKey()` 增加前缀归一化：中英新旧四种写法（`定向派生 · ` / `Targeted · ` /
`SSID 派生 · ` / `SSID-derived `）全部映射到同一个组，滚动清理因此能认出对方。

新增 `BuiltinDicts.migrateLegacyNames()`：把历史英文名文件迁移到中文名，
三条安全判据（目标不存在、内容未被改过、rename 失败就放弃），迁移前先备份到回收站。

### 五、定向派生

- **预览与执行同源**：面板计算不再硬编码 `vendorName=null`，与真实派生传同一个厂商名
  （修复面板 70 条 vs 实际 82 条的偏差）。
- **输入不再静默丢弃**：新增 `SeedFormResult`，收集每一项被拒的「字段 + 原文 + 原因」
  并在保存时列出。中文姓名、含空格号码、重复项都会明确告知。
- **删除派生预算滑块**：实测 120 / 600 / 2000 三档产出完全相同（都是 117 条），
  滑块是空操作却按它算耗时预估。改为内部安全阀 `Prefs.DERIVE_CAP`。

### 六、版本与资产追溯

- 新增 `build-version.properties`（版本号入库），`1-aapt2.sh` 从中读取，
  读不到直接判错而不是静默用旧默认值。
- 新增 `tools/gen-dict-manifest.py`：生成 `assets/builtin/MANIFEST.json`，
  记录每本字典的哈希、条目数、来源、状态、形态分布。
- 新增 `tools/check-changelog.py`：版本号与 CHANGELOG 段必须对应，字典清单必须一致。

---

## [1.9.70] - 2026-11-23

> ### 标题条间距修正

- 修正顶部标题与状态栏之间的间距偏大的问题，调整为按标题字形顶部对齐，
  不同机型与字体大小下观感一致。

---

## [1.9.69] - 2026-11-23

> ### 执行可靠性专项：中断续跑、候选复验与结果展示

本版本围绕「长时间运行的任务如何可靠地中断、恢复与收尾」展开。核心变化是
把「已执行到哪里」与「哪些候选已有确定结论」分开管理，并在任务恢复时校验历史
进度是否仍然适用，从而使中断后的继续执行真正接续原有位置，而不是重新开始。

### 一、主要更新

**1. 中断后可从实际位置继续**

任务在暂停、停止或进程退出后重新开始时，以实际执行到的候选位置作为起点，
不再依赖「已取得确定判定的位置」这一旧口径。此前在目标网络长时间不返回明确
结果的情况下，该口径会停留在起点，导致继续执行时实际从第一条重新开始。

**2. 引入候选复验机制**

一次尝试未能取得明确结论的候选（如路由器响应缓慢、连接过程未完成、观察窗口
结束但无有效证据），不再被视为「已经排除」。这类候选进入独立的待复验队列，
在第一轮执行结束后按顺序再次尝试。复验仍未取得结论时保持未确认状态，不写入
永久排除记录，后续运行中仍有再次尝试的机会。

**3. 恢复时校验历史进度是否适用**

任务恢复前会核对当前候选集合、目标网络与执行策略是否与保存进度时一致。
字典内容或顺序变化、目标派生候选变化、智能排序变化、线索变化、目标网络变化
以及强制重跑状态变化，都会使历史进度失效并安全重建，避免将旧位置套用到
新的候选集合上。

**4. 多字典计划的执行位置与状态隔离**

多字典计划在异常恢复时记录并还原实际执行位置，恢复后从正确的候选位置继续。
已结束的计划不再向普通单字典任务遗留状态，两类任务的界面信息与进度互不影响。

### 二、破解执行与任务管理

- 完善暂停、继续、停止与多轮执行之间的进度衔接，执行位置只前进不回退。
- 复验阶段作为第一轮之后的追加阶段参与整体进度计算，阶段切换时进度连续推进，
  不出现回退或提前到达终点的显示。
- 复验队列、执行位置与执行阶段一并持久化，三者同步写入，避免出现只保存一部分
  状态而导致恢复后位置错乱的情况。
- 恢复时对复验队列做有效性整理，剔除越界条目、去重并保持原有顺序。
- 命中正确密码、切换字典、清理历史记录等场景下，旧进度状态同步失效，
  不会残留到后续任务中。

### 三、界面与交互优化

- 破解结果统一为三项用户可见分类：破解成功、未命中、环境异常。判定依据不足、
  连接过程未完成、网络侧认证失败等情况统一归入未命中，不再以内部判定术语
  出现在主要界面区域。
- 未命中数量随每条候选执行实时更新，与实际执行进度保持同步。
- 已尝试、已排除、未命中与待复验采用统一的统计来源，界面各处数字与进度条、
  百分比保持一致。
- 统计区域改为三格一行完整铺排，消除右侧留白与换行断列。
- 精简破解页面信息层级，保留运行状态、进度、统计与结果四类必要信息。
- 任务卡片中的进度数字随执行实时刷新，与顶部进度区域保持同步。
- 任务列表移除与卡片状态标记重复的汇总条。
- 未命中状态的文案改为中性陈述，避免将正常尝试过程表述为异常或故障。

### 四、稳定性改进

- 续跑状态在写入前完成一致性校验，校验结果与执行状态一并保存。
- 执行位置、复验队列与执行阶段的持久化顺序固定，异常退出后读取到的状态始终
  是完整的一组，不会出现相互矛盾的数据。
- 任务恢复路径统一经过有效性校验，恢复失败时回退到从头执行，而不是沿用不可信
  的历史位置。
- 界面展示调整仅作用于呈现层，证据等级划分、破解判定条件与永久排除规则保持
  独立，未因展示口径变化而改变。

---

## [1.9.68] - 2026-11-22

> ### 破解页体验专项：未命中口径统一 + Canvas 状态图标 + 控件比例重排

来自真机使用反馈的三类问题：**同一件事在四个地方四种说法**、
**状态图标是临时拼的 Unicode 字符**、**控件比例各自为政**。

### 一、未命中口径统一（表达层，判定链零改动）

1.9.67 仍残留「统计区说连接未完成、细分说未连上(无证据)、攻击流说别的」。
本轮统一为：

| 内部结果 | 用户看到的 |
|---|---|
| SUCCESS + DIRECT | 破解成功 |
| AUTH_FAIL + DIRECT | 已证实密码错误 |
| UNKNOWN / INCOMPLETE / NETWORK_AUTH_FAIL / TIMEOUT / 疑似 | **未命中** |
| ERROR / TARGET_GONE | 环境异常 |
| 字典跑完没找到 | 未找到匹配密码 |

- 统计区四格改为：**已确认成功 / 已证实错误 / 未命中 / 环境异常**；
  「连接未完成」不再作为独立分类出现。
- 「未命中」= 未完成 + 疑似 + 网络级 + 无法判断（`CrackStatsModel.missTotal`），
  口径与 `VerdictTally` 一致，数字没有重算。
- 细分行只留两句：`其中疑似密码错误 N` / `其他未命中 N`，
  不再把内部原因摆成统计分类。
- 环境异常**单列**，只有它 > 0 时才用红色——它是唯一需要用户处理的问题。

### 二、状态图标改为 Canvas 自绘（新增 `StatusIcons`）

- 上一版用 `▶ ‖ ✓ ✗ ■` 等 Unicode 字符：不同字体下字形与基线全不一样，
  22sp 文字旁挂一个小三角，看起来就是临时拼接。
- 现在 9 种状态各有一枚自绘图标（`CIRCLE / PLAY / PAUSE / STOP / CHECK /
  CROSS / DOT / WARN / DOTS`），画布 = 主文字行高，颜色与文字同色；
  20dp 与 40dp 比例一致，跨 ROM 不变形。
- 状态组件结构固定：**图标 + 文字**，垂直居中，所有状态只换图标/文字/色。
- 主状态文字与按钮文字里的字符图标全部移除（队列徽章与日志行属另一套组件）。

### 三、控件比例与间距统一

- **底部按钮**：统一 46dp 高、`RADIUS_CHIP` 圆角、`FS_STATE` 字号；
  权重 1.4 / 1 / 1；禁用时只把文字转为次级色，**不再整体压暗到看不清**；
  三种状态（未开始 / 运行中 / 暂停）布局不跳动。
- **攻击流工具条**：四个胶囊（关键/全部/详情/清空）统一 30dp 高、
  10dp 内边距、`RADIUS_CHIP` 圆角、8dp 间距；标题与胶囊同基线。
- **命中卡**：不再把引擎 detail 原样贴出（会带 `via: status` 这类英文技术串），
  改为「已确认密码正确，连接验证成功。」+ 耗时 + 第几条。

### 四、技术详情完整保留

详情行仍输出 `attempt / verdict / grade / reason / src / triedSet / cursor`，
审计页与日志一字未删；本轮只是**默认不摆在主界面**。

### 五、判定链零改动（逐条遵守）

`SuccessRule` / `Adjudicator` / `EvidenceGrade` / `DumpsAttribution` /
`WifiEvidenceProbe` / TriedSet / Cursor / Ledger **全部未改动**
（`git status` 中无 `audit/` 与 `CrackService.java`）。

### 六、测试

新增 `CrackStatsUnifyTest`(35)；`CrackStatsModelTest` 更新到新口径(27)；
`CrackPageLayoutTest`(69)、`UiRefactorTest`(25) 更新统计格标签与字段名
（未删断言、未放宽条件）。

## [1.9.67] - 2026-11-22

> ### 表达层整改：逐条未命中是**正常工作**，不是软件故障

WPAForge 是逐条验证字典候选的工具。候选连不上、换下一条，是它的工作方式。
1.9.66 把每条未命中都打成「尚无有效判定 / 连接未完成 / 网络级失败」，
用户看到的是「每试一次就出一次问题」。这一版**只改表达，不改判定**。

### 一、用户表达层（新增 `UserOutcome`，纯逻辑）

| 实际状态 | 主界面表达 |
|---|---|
| 正在尝试候选 | 正在运行 |
| 候选未成功，继续下一条 | **未命中** |
| 找到正确密码 | 破解成功 |
| 用户主动暂停 | 已暂停 |
| 字典跑完没找到 | 未找到匹配密码 |
| Wi-Fi / 权限 / Shell 故障 | 环境异常 |
| 任务被停止 | 已停止 |

- UNKNOWN / INCOMPLETE / NETWORK_AUTH_FAIL / SUSPECTED_WRONG **一律表达为「未命中」**；
- **只有 ENV_ERROR 才是「环境异常」**（唯一需要用户处理的项）；
- 技术真相（verdict / grade / reason / src / attemptId / TriedSet / Cursor）
  **一字未改**，全部保留在「详情」开关与审计页。

### 二、攻击流

- 主行用用户表达，不再暴露内部判定字段；
- 合并键改为**用户语义**：普通未命中不论 reason 都并成一条
  （`未命中 · 第 21–38 条 · 继续尝试 ×18`），避免刷屏；
- **环境异常仍按 reason 分开**，不同故障不会被并进同一条；
- 颜色：普通未命中中性灰，只有命中(绿)/已证实(红)/环境异常(红)才上色。

### 三、运行状态视觉

- 主状态从 15sp 提到 **22sp（FS_DISPLAY）**，成为卡片一级信息；
- 每个状态带图标（▶ 正在运行 / ‖ 已暂停 / ✓ 破解成功 / ✗ 已证实密码错误 /
  · 未命中 / ! 环境异常 / ■ 已停止 / ○ 未开始），色盲也能分辨；
- 「已执行 / 总数」留在统计层，完成率与剩余时间在辅助位置。

### 四、统计区

- 第四项从「尚无有效判定」改为 **「未命中」**（中性）；
- 细分标签改为用户语：未连上（网络拒绝）/ 未连上（无证据）/ 疑似密码错误 / 环境异常。

### 五、严格未改动（本轮禁令逐条遵守）

- SUCCESS 判定条件、AUTH_FAIL 归因、DIRECT/INFERRED/NONE 语义、
  TriedSet 写入条件、Cursor 推进条件 —— **判定链文件零改动**
  （`git status` 中无 `audit/` 与 `CrackService.java`）；
- 未删除任何审计证据或原始判定字段。

### 六、测试

新增 `UserOutcomeTest`(48)；`StreamFormatterTest` / `CrackPhaseViewTest` /
`CrackPageLayoutTest` / `UiRefactorTest` / `VerdictViewTest` 更新到 1.9.67 契约
（断言对象改为新文案与新合并规则，**未删除断言、未放宽条件**）。

## [1.9.66] - 2026-11-22

> ### 破解页整体重设计 + 判定链采集窗口/去重修正

### 一、破解页 UI 重设计（专项 A）

**统计区：四项核心 + 独立细分**

- 已确认成功 / 已证实错误 / 连接未完成 / **尚无有效判定**（取代旧的「未确定」含糊说法）。
- 「已执行 / 总数」下沉为进度层的一行计数，不再与结果统计混排。
- 尚无有效判定的细分（疑似密码错误 / 网络认证失败 / 无法判断 / 环境异常）
  独立成一行，固定顺序、零值隐藏、数字与标签分离。
- 恒等式校验：四项之和 == 总数；细分之和 == 尚无有效判定。

**攻击流：三层结构，不再重复**

- 主行：`类别 · 第 N 条（或第 A–B 条） · 耗时`；
- 事实行：一句简短准确的事实（**不重复类别措辞**）；
- 详情行（「详情」开关）：attempt / verdict / grade / reason / src / triedSet / cursor。
- 合并规则收紧为「类别 + reason」相邻合并；合并后保留**首条与末条序号**，
  不再丢失独立尝试身份（旧版只显示 ×N）。
- 修复**每条结果被追加两次**的缺陷：服务端曾先调 5 参再调 7 参，7 参又回调 5 参；
  现在只有 `onAttemptResultDetail` 一个落地入口。

**文案与颜色语义**

- 七类各有唯一主标签与一句事实；`UNKNOWN` 不再叫「密码错误」，
  `INCOMPLETE` 不再叫「密码错误」，`INFERRED` 不冒充 `DIRECT`。
- 语义色：成功绿 / 已证实红 / 疑似橙 / 未完成中性灰 / 无有效判定中性灰 / 环境紫灰；
  品牌琥珀只承担强调，不再一色包打所有状态。颜色之外一律带文字标签。

**计划与参数分层**

- 计划（第几本 / 跳过统计）与运行参数（目标 / 模式 / 过滤 / 待执行）拆成两个视图，
  不再挤在同一段落。

### 二、判定链修正（专项 B）

**采集窗口：按「落盘时刻」而不是只看 startTime**

- `mConnectionEvents` 的 `startTime` 是连接**开始**时刻，记录要等
  `startTime + durationMillis` 才写进 dump。旧实现只用 startTime 卡窗口终点，
  会把「本次开始、3.8~4.9s 后才落盘」的 WRONG_PSWD 误判为窗口外。
- 新增 `WifiEvidenceProbe.inAttemptWindow`：开始时刻落在窗口内，或连接生命期与
  窗口有交叠，均认；开始时刻晚于窗口终点的下一次尝试仍**不认**（防串线）。

**兜底补采覆盖 UNKNOWN**

- 1.9.65 的兜底轮询只在 `TERMINATED` 触发；循环退出时若状态读不到（UNKNOWN），
  事件可能尚未落盘却永远补不上。现在 `TERMINATED` 与 `UNKNOWN` 都触发；
  `ACTIVE` 仍不触发（连接还在跑，INCOMPLETE 才是正确语义）。
- 安全边界不变：只有 `TERMINATED` 才可能落到 `AUTH_FAIL + DIRECT`
  （Adjudicator 规则 3），UNKNOWN 下补采到的证据最多是网络级。

**防重复消费**

- `DumpsAttribution.evaluate` 支持排除「已认领事件的开始时间」，
  同一条连接事件不会被两个 attempt 先后认领；认领状态每候选清零。

### 三、测试

新增/更新：`CrackStatsModelTest`(27)、`ResultCopyTest`(37)、`StreamFormatterTest`(29)、
`DumpsGraceCoverageTest`(25)、`DumpsWindowSemanticsTest`(13)，
`DumpsAttributionSafetyTest` 扩到 29（含防重复消费）。
三个按旧结构写死的静态断言类更新到 1.9.66 契约（未放宽，仅改断言对象）。

## [1.9.65] - 2026-11-22

> ### 判据 D 采集时序整改：从「固定时刻各查一次」改为「生命周期驱动 + 有限轮询」

1.9.64 已经能从 `dumpsys wifi` 读出真实认证失败，但**采集时序**有缺陷：
只在 `commandAt+2600ms`、`+3600ms` 两个固定时刻各查一次，且 `dumpsProbedSlot`
是一次性计数——查过之后不再查。而真机的认证失败事件常在连接尝试结束后
**3.8~4.9 秒**才写入 `mConnectionEvents`（部分 AP / ROM / 弱信号重试更晚），
两个固定探测点都早于这部分事件，于是真实的 `AUTH_FAILURE_WRONG_PSWD`
被漏读、错误密码降级为 UNKNOWN。

### 修复：采集时序抽成纯逻辑类 `DumpsProbePlan`

- **固定时刻表兜底**：2600 / 3600 / **5200ms**（5200 覆盖真机 3.8~4.9s 落盘区间；
  它是兜底，不是唯一修复）。
- **生命周期终止立即触发**：观察到连接进入 `TERMINATED`，立刻再查一次，
  不必等下一个固定时刻。
- **主循环退出后有限轮询**：循环按时间预算退出时，在 **3s 截止时间**内
  按 600ms 有间隔地有限轮询；达到截止仍无证据，才交给裁决层降级为 UNKNOWN / INCOMPLETE。
- **一次未命中不再永久封锁**：`dumpsProbedSlot` 的一次性限制移除，
  固定时刻、终止触发、兜底轮询三条路径并行。

### 归因收紧：`DumpsAttribution`（与测试共用同一份代码）

认证失败必须**同时**满足：当前 attempt 的时间窗口、窗口内 target SSID 的
`uid=0` `ADD_OR_UPDATE` 配置关联、明确的 `AUTH_FAILURE_WRONG_PSWD` 或
`DISABLED_BY_WRONG_PASSWORD`、事件时间在窗口内；连接级还要求 BSSID 收窄
（同 SSID 不同 BSSID 不误认）。`uid=0` 本身**不能**单独证明失败属于当前候选。

### 判定与持久化不变量（不变）

| 结果 | 允许行为 |
|---|---|
| AUTH_FAIL + DIRECT | 写 TriedSet、推进 Cursor |
| AUTH_FAIL + INFERRED | 不永久排除 |
| UNKNOWN / INCOMPLETE | 不永久排除 |
| NETWORK_AUTH_FAIL | 不冒充候选级密码错误 |
| SUCCESS | 必须满足原有严格成功条件 |

### `m1retry` 来源审计

`m1retry` 来自 `logcat -d -s wpa_supplicant` 的「RX message 1 of 4-Way Handshake」
计数，且只在上一条目标记之后（`AttemptMarker.sliceAfter`）的切片里统计；
归属等级 AT1 / `NOT_CONNECTED`，**永不产生 AUTH_FAIL**。本机（PJX110）
`wpa_supplicant` 日志恒为 0 行，`m1retry` 实际不会触发——真正的候选级证据只能
来自判据 D（dumpsys），这正是本轮修复的对象。

### 破解页 UI：统计区 2×2 网格 + 未确定细分独立信息区

- 统计区由四列横排改为**窄屏 2×2 网格 / 宽屏 1×4**，每个指标独立容器，
  标签与数字分离，窄屏不再互相挤压。
- 「未确定」的细分（疑似密码错误 / 网络认证失败 / 连接未完成 / 环境异常 /
  无法判断）从「未确定」数字格里挪出，改为下方**独立信息区**，固定顺序、零值隐藏。

### 门禁

236 个测试类全部通过（+3 类 / +81 用例：DumpsProbePlanTest 27、
DumpsAttributionSafetyTest 27、CrackStatsModelTest 27）。

## [1.9.64] - 2026-11-22

> ### 判定证据链整改：接入 `dumpsys wifi` 里一直被丢弃的认证失败证据

这一版**不放松任何判定标准**，也不为了让界面好看而把 UNKNOWN 改成结论。
它做的是相反的事：把本机**已经存在、但被代码主动丢弃**的证据接进来。

### 根因：一条被真机推翻的注释

1.9.63 的 `WifiDumpsProbe` 类注释写着：

> `dumpsys wifi` **不能**证明「密码错误」：`reasonCode` 是
> `WifiAnnotations.DisconnectReasonCode`，本机实测值恒为 3
> （WIFI_DISABLED_BY_SYSTEM），**不是** supplicant 的 `reason=WRONG_KEY`。

前半句是对的（`reasonCode` 确实只有 -1 和 3 两个值）。
但由它推出「整份 dump 没用」是错的。真机复核（PJX110 / ColorOS 15，
4 MB / 18,187 行 dump 全量）在**同一份输出**里找到三条独立证据链：

| 证据 | 实测条数 | 带什么归属信息 |
|---|---|---|
| `WifiMetrics.mConnectionEvents` | 63 条，其中 **16 条 `AUTH_FAILURE_WRONG_PSWD`** | SSID + BSSID + 毫秒时间 + **发起者 uid** |
| `WifiConfigManager - Log` | 73 ADD / 33 REMOVE / 147 SELECTION，其中 **30 条 `DISABLED_BY_WRONG_PASSWORD`** | configKey（含加密类型）+ **配置创建者 uid** + 毫秒时间 |
| 内嵌 system log | 2 条 `reason=WRONG_KEY` | 时间戳 + `ssid="..."` |

而 `logcat -s wpa_supplicant` 在本机**恒为 0 行**（ColorOS 配额丢弃）。
也就是说：1.9.63 唯一依赖的失败通道在本机根本不存在，
唯一可用的失败通道被注释判定为「不可用」后整段跳过。

### 对照实验（同一台机、同一个 root 通道 uid=0）

| 目标 | framework 记录 | 1.9.63 判定 |
|---|---|---|
| `2.4G-3`（密码确实错误） | 连续 14 条 `AUTHENTICATION_FAILURE / AUTH_FAILURE_WRONG_PSWD`，duration 4182–4295ms | `UNKNOWN / netid-conflict`，永久重试 |
| `whoami`（无失败证据） | 10 条 `NEW_CONNECTION_ATTEMPT / FAILURE_REASON_UNKNOWN` | `UNKNOWN`（**这一条判对了**） |

第二行同样重要：它证明这个字段有真实区分能力，不是恒值；
也证明「UNKNOWN 多」不等于「证据被漏读」——不能硬造结论。

### 新增：`WifiEvidenceProbe`（纯逻辑，无 Android 依赖）

- 三个解析入口：`connectionEvents` / `configEvents` / `supplicantLines`
- 三个归属查询：`findWrongPsk` / `findWrongPasswordDisable` / `findNonPskFailure`
- **归属要求 `uid=0`**：只有 root 通道建的配置 uid 才是 0，
  系统自己是 1000、应用是 appId —— 三者天然可分，
  这比「SSID 相同」强一整级
- 时间窗**必须同天**：`parseStamp` 不含年份，跨天比对会产生巨大假差值，
  一律判为不可信（宁可少一条永久排除，不可错排除）
- 本类只解析，不产生 `Verdict`、不碰 `persistable`（有静态断言钉死）

### 新增：判据 D（接入判定链）

在「判据 A（status 四条件）」与「判据 B（supplicant 日志）」之间新增一段：

```
① 命令前目标配置已删净并回读（前置闸门保证）
② 窗口内出现 configKey="<目标SSID>" 的 uid=0 的 ADD_OR_UPDATE
③ 同一窗口内该 configKey 被 framework 标为 DISABLED_BY_WRONG_PASSWORD
④ 或 mConnectionEvents 里出现同 SSID、uid=0、connectionResult=0、
   level2FailureReason=AUTH_FAILURE_WRONG_PSWD
```

`①②③` 同时成立 = **AT3** → `AUTH_FAIL + DIRECT`（可永久排除）。
`④` 同样要求 `②` 成立，防止旧同名配置的失败被算到本条头上。

**查询时刻表**（相对连接命令发出时刻）：2600ms、3600ms 各一次。
依据全部来自实测：`dumpsys wifi` 整份 356ms（3 次：355/341/356），
解析本身只要 7ms/15ms；真机失败记录 4182–4295ms 才写入 framework 记账；
正确密码在 950ms 内已由判据 A 命中并提前返回，走不到这里。

### 修正：解析器漏掉 11/63 条记录

真机 `startTime` 的时/分/秒**不补前导零**：

```
startTime=11-22 1:0:6.775      ← 时、分、秒全是 1 位
startTime=11-21 18:18:4.284    ← 秒是 1 位
```

原正则要求 `\d{2}`，63 条里静默丢掉 11 条。已改为 `\d{1,2}`。

### 修正：`netid-conflict` 的 UI 提示在误导用户

1.9.63 把 `netid-conflict` 归为「目标曾连上并取得 IP，请人工复核」。
真机 `2.4G-3` 连续 14 次 `connectionResult=0`，**一次都没连上过** ——
那是在让用户复核一个不存在的命中。

`netid-conflict` 的真实含义是「netId 与本次配置不符」，**不蕴含**「连上过」。
真正的「连上过」只有 `status-unclear` 与 `on-target-unattributed` 能证明。
现在文案改为「连接归属存疑（netId 与本次配置不符）—— 未记录，下次会重试」。

### 修正：`no-evidence` 的文案说不清「为什么没结论」

真机 `whoami` 的 14 条属于「系统确实试过、确实失败、但原因不是密钥错误」。
旧文案「没拿到可归因的证据」会让用户以为是应用没跑。
现在这一类的文案明确写出「系统记录到本次连接失败，但原因不是『密钥错误』
（例如关联超时 / AP 无响应）—— 未记录，下次会重试」。

### 修正：收尾重复跑 `dumpsys wifi`

1.9.63 在每条候选收尾时又跑一次 `dumpsys wifi`（+356ms），
而判据 D 已在窗口内查过同一份 dump。已删除重复调用，
并改为直接复用判据 D 采集到的事实。

### 测试

| 测试类 | 用例 | 覆盖 |
|---|---|---|
| `WifiEvidenceProbeTest` | **83** | 逐条真机原文解析 + 归属查询 + 边界 |
| `WifiEvidenceProbeRealDumpTest` | **25** | 整份 4 MB dump 全量回归（含时间窗隔离、反例） |
| `DumpsVerdictChainTest` | **68** | 判据 D → Adjudicator 的完整契约 |
| `VerdictScenarioMatrixTest` | **62** | 任务书 §九 的 20 个场景 + 3 条核心不变式 |
| `ResultCategorySemanticsTest` | **58** | UI 语义修正 |

三条核心不变式（穷举核对，不是抽查）：

1. **错误密码不能被误判为 SUCCESS**：`WRONG_KEY` 在任何来源 × 归属 ×
   生命周期组合下都不产 SUCCESS（`Evidence.Source` × `Attribution` ×
   `Lifecycle` 全组合穷举）
2. **正确密码不能被误判为 AUTH_FAIL + DIRECT**：只可能来自
   `WRONG_KEY + AT3 + TERMINATED`（`Claim` × `Attribution` × `Lifecycle` 全组合穷举）
3. **NONE / INFERRED / UNKNOWN / INCOMPLETE 不能永久排除**：
   `persistable` / `advancesCursor` 当且仅当 `DIRECT`

### 仍然做不到的（如实记录）

- `mConnectionEvents` 只保留最近 63 条、`WifiConfigManager - Log` 只保留 122 行。
  长跑任务里早期条目会被挤掉，所以必须**每次尝试结束就查**，不能攒到最后。
- 若某 ROM 的 `dumpsys wifi` 不输出 `uid` 字段，判据 D 会整体退化为
  「查不到」→ 保持 UNKNOWN，不会误判。
- 真机端到端验证需要手动执行（见交付报告 §八），本轮未做联网真机测试。

## [1.9.63] - 2026-11-22

> ### 判定结果语义分类：六类互斥，不再一个「不确定」包打天下

真机 1.9.62 跑 2.4G-3 时，6 条候选在界面上全部显示「不确定」，
统计「已执行 12 / 已证实错误 0 / 未确定 5」。从设备日志
（`WPAForge-log-20261122-004418.txt`）恢复真实记录后确认：
6 条 verdict 全为 `UNKNOWN`，`reason` 却分属完全不同的事实。

#### 六类结果（互斥）

| 类别 | 条件 | 是否写已试记录 |
|---|---|---|
| 密码正确 | SUCCESS + DIRECT | 否（是命中，不是错误） |
| 已证实密码错误 | AUTH_FAIL + DIRECT | 是 |
| 疑似密码错误 | AUTH_FAIL + INFERRED/NONE | 否 |
| 网络认证失败 | NETWORK_AUTH_FAIL | 否 |
| 连接未完成 | TIMEOUT / INCOMPLETE / TERMINATED_UNKNOWN / ABORTED | 否 |
| 环境异常 | ERROR / TARGET_GONE / gate-* / not-attempted | 否 |
| 无法判断 | UNKNOWN（非环境原因） | 否 |

#### 关键改进：区分「没观察到」与「连上了但归因存疑」

`netid-conflict` 意味着**目标已连上并取得 IP、握手完成**，
只是 netId 与本次新建配置不符（2.4G-3 有 8 个 BSSID，多 AP mesh 常见）。
这种情况**密码可能是对的**，此前与「什么都没观察到」共用「不确定」一个词。

现在该类会显示：「目标曾连上并取得 IP，但无法确认是这条口令造成的 —— 请人工复核」。

#### UI

- 事件列表主标签改用六类结果，颜色按类别区分
  （已证实/环境→红，疑似/网络级/未完成/无法判断→黄）
- 「未确定」格下补细分副标题：`疑N 未完N 未判N 环境N`
- 说明行解释「这代表什么、要不要重试」

#### 边界

- **不改判定**：仍由后端 Verdict 决定，UI 不二次推断
- **不改持久化**：写已试记录仍只看 `EvidenceGrade.persistable()`
- **不伪造结论**：疑似类别明确标注「尚未证实」

新增 `ResultCategoryTest`（33 例）钉死分类契约。


## [1.9.62] - 2026-11-21

> ### 破解链路判定安全专项：假成功、游标漏跑、暂停恢复

本轮**只修判定安全**，不做 UI 美化。UI 改造（11 种细分状态）完整保留。

#### P0 —— 错误密码可能被记成命中

`cmd wifi list-networks` 的「读不到」与「确实没有」返回同一个 `-1`，
于是 `forgetTargetByShell` 把错误文本当成「已删净」，净检与基线闸门双双放行。
此时系统若仍挂着目标旧配置，`SSID + COMPLETED + IP` 立刻成立，
`SuccessRule` 又因 `netId` 缺失跳过冲突检查 → 判 SUCCESS → 写命中密文与历史。

现在三态严格分离（`>=0` 存在 / `-1` 确认没有 / `-2` 读不到），
且「读不到」一律走 `UNREADABLE` 闸门，绝不放行。
`SuccessRule` 新增带闸门强度的重载：只有前置闸门**实测确认**配置已删净时，
`netId` 缺失才允许放行（保住慢 AP 上的正确密码，不漏判）。

#### P1 —— 暂停时游标被覆盖，正确密码永久跳过

`CrackEngine` 的 ABORTED 分支曾写 `cursor = i`，把「安全续跑边界」
推到当前条，越过中间所有 TIMEOUT / UNKNOWN / INCOMPLETE 的候选。
穷举 1528 组合实测触发率 68.2%，且「暂停前存在非 DIRECT」这一必要条件命中率 100%。

现在中断**不推进**边界，保持原值。实测：`P=[A..H]`、`C=TIMEOUT`、F 处暂停
→ `cursor=2`，续跑从 C 重试，A/B 不重跑。

#### P1 —— 过滤后下标与原始下标混用

引擎的 `cursor` 是**过滤后列表 K** 的下标，却被当成**原始列表 P** 的下标落盘与换算，
导致位置系统性偏小、已完成的候选被重跑。新增 `kIndexToOriginal()` 做精确映射。

#### P1 —— 暂停后再停止，STOPPED 被覆盖回 PAUSED

收尾时 `pauseFlag` 优先于 `cancelFlag`，于是「先暂停再停止」报 PAUSED，
`finishTask` 又把 `stopAll()` 刚写的 STOPPED 改回 PAUSED；
而 `hasWork()` 认 PAUSED 算有活 → **停止后仍会被继续跑**。
现在取消优先，且 `finishTask` 见盘上 STOPPED 就保持不动。

#### P1 —— 熔断读全局静态标志，健康通道被误熔断

`RootProber.lastTimedOut()` 是 `static volatile`，常驻会话成功返回时**不刷新它**，
于是任一次旁路 su 超时留下的 `true` 会让后续每条成功命令都被计成超时，
5 条后 `stopAll()`，多字典计划被永久落 STOPPED（不可续）。
现在每次调用自己判断，空输出也正确清零。

#### P1 —— AUTH_FAIL + DIRECT 在本机不可达（安全降级，不降门槛）

supplicant 的 `[id=N]` 与 Android Net ID 实测**不是同一编号空间**，
因此「候选级证伪」实际不可达。这是刻意的安全取舍：
宁可每轮重试错误密码，也绝不错排除正确密码。
**未**为提高 TriedSet 命中率放宽任何门槛。

#### 统计与 UI 一致性

- `environmentErrors` 此前只在 `VerdictTally` 内部维护、**全仓无人读取**，
  导致「已执行 N」与「已证实 + 未确定」对不上且差值无处显示。
  现在它是 UI 一等数字，恒等式 `tested = executed + envErrors + hit` 成立。
- `VerdictTally` 新增 `hit` 计数与 `total()`。
- 破解页状态行：结束态不再用一句 outcome 文案压掉 11 种细分状态。
- 新任务开始时清掉上一轮的 Verdict / Grade / outcome，避免显示假信息。

#### CrackPhaseView

- **`AUTH_FAIL + INFERRED` / `NONE` 不再显示成「已证实错误」**
  （只有 `DIRECT` 才算已证实）。这是本轮新发现并修掉的界面安全问题。
- 镜像补全 `DONE_HIT` / `DONE_MISS`（此前被静默吞成 `STOPPED`）。
- 新增 `CrackPhaseViewTest`（45 例）—— 类注释声称存在、实际一直缺失。

#### 通道结果语义

- `ShellSession.execFrame()` 保留退出码（此前被 `split()` 之后直接丢弃）。
- `ShellExec.Result` 区分 `ok()`（仅表示没超时）与 `succeeded()`（退出码 0），
  新增 `hasExitCode()`。exit 127 / exit 1 / exit 0 / 超时 四者不再混淆。

#### 测试

新增 6 个测试类、共 139 例：`SuccessRuleFalsePositiveTest`、
`CandidateCursorResumeTest`、`PauseStopRaceTest`、`CrackPhaseViewTest`、
`ShellCommandResultTest`、`TriedSetPersistenceSafetyTest`。
门禁 **8418 通过 / 6 失败 / 224 类**；6 条失败为本轮**之前**既有的陈旧用例
（`P05AttributionTest` / `UnifiedVerdictIntegrationTest`，早于 2026-11-06 的
`lastLifecycle` 守卫），本轮**未修改**它们，也未放宽任何断言。


## [1.9.61] - 2026-11-15

> ### 标题条定位：改为按系统 inset 推导

标题条顶部内边距原为固定 34dp，且从未读取系统顶部 inset。该项在两种窗口模型下含义不同：

- **非 edge-to-edge**：窗口自状态栏下沿起，34dp 全部落在状态栏之外的空档中；
- **edge-to-edge**：窗口自屏幕顶起，同样的 34dp 被状态栏占用一部分。

实测本机（OnePlus PJX110 / ColorOS 15，显示尺寸 1080x2376 @480dpi）：
`overrideNonDecorInsets=[0,120][0,48]`、`overrideNonDecorFrame=[0,120][1080,2328]`
—— 状态栏位于应用窗口之外（非 edge-to-edge），标题实际自屏幕顶 222px 起。
同一版本在不同机型上，标题与状态栏的间距因此相差一整个状态栏高度。

现改为：**顶部内边距 = inset + 12dp**，inset 取「状态栏」与「刘海安全区」的较大者；
左右同理（横屏时刘海可能在侧边）；固定值仅作为拿不到 insets 时的兜底。

新增 `HeaderInsetTest`（11 条）：断言顶部间距由 inset 推导、刘海单独让位、
三段 insets 在同一处且在视图 attach 之后读取。

---

## [1.9.60] - 2026-11-15

> ### 手机号字典：先确定规模上界，再谈穷举

内置字典缺少手机号形态覆盖。公开统计中 11 位纯数字占家用 WiFi 口令约 13.9%，
其中绝大多数为手机号。该族必须补入，但必须先分档，否则实际形态是「发起后需百年级耗时」。

| 档 | 形态 | 规模 | 执行位置 |
|---|---|---|---|
| A 结构尾号 | 号段(前 7 位) × 高频尾号 | 数千条 | 在线，分钟至小时 |
| B 单号段全尾号 | 号段(前 7 位) × 0000–9999 | 10,000 条/号段 | 在线，约 1.9 小时 |
| C 全国号段 | 54 个前 3 位 × 后 8 位全排列 | 54 亿条 | 仅限离线导出（GPU 小时级） |

按同一口径（在线 1.5 条/秒）计算：C 档在线执行约需 114 年；同等规模在 PC 显卡
（hashcat 22000 模式）为小时级。因此 C 档的定位是离线导出，而非在线破解。

- 新增 `PhoneSegs`：54 个公开号段的启用年份表（出处：工信部公告 → 中文维基
  《中国大陆移动终端通信号码》号段分配表）、按年龄筛选号段的窗口算法、
  后 4 位高频形态表、号段抽取。年份为公开的启用时间，不含个人信息 ——
  单一号段覆盖上万人，其含义是「放号年份」，而非「号码归属」。
- `DictRule` 支持多前缀 / 多后缀：`前缀:130,131,138`（英文逗号、中文逗号、顿号、
  分号、竖线、空白均支持），条数按笛卡尔积计算；展开时预算在各前缀间均分 ——
  不均分会导致 54 个号段的规则被上限集中在首号段，等价于「仅对首个前缀抽样」。
  既有规则行为逐条不变（单前缀、空前缀、字母进位均维持原值）。
- 内置新增两条穷举档规则：`93 规则-中国手机号段`、`94 规则-本地号段模板`；释放版本 4 → 5。
- 字典页新增「按手机号段生成字典」：从粘贴文本中提取前 7 位（完整号码不写入文件），
  或按目标年龄区间自动选取号段，实时显示条数、预计耗时与在线可行性。
- 预览条数与实际生成条数由同一段代码给出（`PhoneSegs.entriesOf`）——
  分别计算必然产生偏差，而条数失真在爆破工具中等价于「已执行」与「未执行」的混淆。

新增 `PhoneSegsTest`（77 条），含「Java 号段表 ↔ 内置规则文件前缀表」逐项对齐的防漂移断言。

---

> ### WPS PIN：被拒 / 超时后自动暂停

PIN 被拒或超时后立即发送下一条候选，未考虑 AP 侧的 WPS 锁定窗口。
多数家用 AP 在连续数次 WPS 失败后锁定 WPS 一分钟，该时段内的尝试不会成功，
且可能延长锁定时间。修正前 WPS 执行链中不存在任何等待逻辑。

- 新增 `WpsPinBackoff`（纯逻辑，可穷举测试）：将每次尝试结果分为三类 ——
  被拒/超时（`REJECTED`/`PIN_REJECTED`/`TIMEOUT`/`NO_RESPONSE`/`NO_ASSOC`/`LINK_LOST`/
  `CMD_FAIL`/`ERROR`）、进展（`SUCCESS*`/`HALF_OK`/`M2D_THEN_MORE`）、未发出
  （`SKIPPED_INVALID`）。进展类结果不触发退避（该信号是拆半策略的有效依据），
  未发出的结果不计入连续计数，也不重置计数。
- 默认启用，60 秒。设置页新增「WPS PIN」分区：开关 + 时长（30/60/120/300 轮档）。
- 退避发生在批与批之间（`runWpsBatch` 入口）—— 每批结束均已落盘断点，
  无需额外写入检查点，游标语义不受影响。
- 退避期间每 200ms 检测一次 `wpsCancel`：按「停止」立即中断，不等待计时结束。
  状态行显示剩余秒数，避免误判为无响应而手动终止。
- 不复用 `wpsCancel` 作为暂停信号 —— 该变量决定任务终止原因，
  复用会将「自动退避」记录为「用户停止」。

新增 `WpsPinBackoffTest`（35 条）。

---

> ### 破解：目标更换密码后，同一字典不再发起尝试

目标更换密码后，以同一本字典重新执行时不会发起任何尝试。
成因为历史排除机制：`triedSet`、执行账本与续跑 offset 均以「该字典已在本目标执行过」为前提 ——
密码一旦变更，该前提不再成立：历史记录中已被排除的候选，此时均可能成为新密码。

- 新增历史自愈：任务启动时，若同时满足「本目标存在命中记录」「存在已试集合或账本」
  「按当前过滤与游标实际可执行 0 条」，则将该目标的已试集合与账本**改名归档**
  （`*.stale-<ts>`，不删除），并自第 0 条重新执行整本字典。
- 仅在「实际可执行 0 条」时修改历史；未更换密码的常规重跑行为逐条不变。
  判定有误时旧记录仍在磁盘上，可恢复。
- 判据与位置换算均为纯函数，不涉及判定链。

新增 `HistorySelfHealTest`（22 条）。

---

> ### 内置字典释放链：四个缺陷

四处缺陷均有现场证据：

- **废弃表无法删除**：原判据要求「磁盘内容与出厂 sha256 逐字节相等」。
  实测 `05 内置号码变形.txt`（4.8 MB）仍存在于字典目录，其 sha256 为 `5810d7b3…`，
  而废弃表记录值为 `4d57649d…` —— 哈希一旦漂移即永久无法删除，
  且该 48 万条废弃表仍可被选中执行。现改为：仅按文件名识别，且一律移入回收站（可恢复）。
- **内容更新不生效**：判定为 `out.exists() && length>0 → skip`，导致改动内置 asset 后，
  既有安装中的已释放文件无法获得更新；而 `RELEASE_VERSION` 的注释声明「改动内置内容时加一，
  下次启动会重新释放」，注释与实现不一致。现引入发行清单（`.builtin_manifest`）：
  记录上次释放的内容哈希，「未被修改」因此可证 → 可安全覆盖；已被修改的一律不覆盖。
- **文件名随语言变化**：`item.name()` 为 `L.s(中文名, 英文名)`，切换英文后会额外写入
  `01 Built-in common weak.txt`，中文文件保留，导致同一字典在列表中重复出现。
  现新增 `Item.fileName()`，磁盘文件名与语言解耦（显示名仍本地化）。
- **标记文件累积**：`.builtin_v1…5` 五个并存。现仅保留最新一个。

同时清理资产中永远无法执行的条目：`03 字母数字混合` 删除 1,890 条（长度 < 8，被长度闸门丢弃）、
`02 纯数字` 删除 41 条、`01 弱口令` 去除 1 行重复。
**11 份资产统一为 LF 且去除 BOM**：原八份字典与三份规则均为 CRLF，
运行时 `readLine` 本就会剥离 CR，**行为不变**，但 diff 逐行变化 ——
此举为使新增的形态门禁（无 BOM/CRLF）在后续版本中持续成立。
声称条数与实际可执行条数首次一致（此前 `03` 声称 15,146 条、实际可执行 13,255 条，差 12.5%）。

新增 `BuiltinDictAuditTest`（117 条）：声称条数 == 可执行条数、无长度越界条目、无重复行、
无 BOM/CRLF、文件名与语言无关、废弃名单不误伤当前清单、核心档跨文件重复率棘轮
（当前 20.5%，阈值 25%，目标 <5%）。

---

> ### 精华包：跨字典去重合并

不应以本机破解历史否定其余字典。本机 172 次命中仅能证明头部候选足够，
**不能证明长尾无效**：最深命中位次为 139，属样本未命中，而非候选不存在。
因此采用归并来源、不删减内容的浓缩方式。

- 新增 `BuiltinMerge`：将核心档 7 本按序合并去重。实测
  **13,545 条 → 10,765 条**（去除重复 2,780 条，20.5%）。
  原始 7 本不做任何改动 —— 单独使用某一本、或已修改某一本，均不受影响。
- 价值来源：运行时 `triedSet` 去重不完整 —— 该集合仅收录「已证实为错」的候选，
  而本机大量结果为「无结论」。按 7 秒/条计算，重复条目造成约 5.4 小时无效耗时。
- 入口：字典页 → 添加字典 → 「生成精华包（内置去重合并）」，输出「N 条 → M 条，
  去除重复 K 条（x%）」。数据取自磁盘上已释放的文件（修改后的内容才是实际执行内容）。

---

> ### 内置表出处与许可归档

内置 assets 属于随包再分发，其合规要求高于「在线下载、保存于设备」：
前者的分发方为本应用。此前 `Item` 中不存在任何出处字段，
而关于页致谢统一表述为「来自 SecLists 等项目」—— 该结论并不适用于其中数份。

- 新增 `PROVENANCE` 表与 `sourceOf` / `licenseOf` / `licenseUnclear`，13 条全覆盖；
- 仅登记可核实的结论：SecLists 的 LICENSE 实测为
  MIT License, Copyright (c) 2018 Daniel Miessler
  （danielmiessler/SecLists@master/LICENSE，2026-11-15 获取）；
- 无法核实的一律标注「未声明 / 待核实」，不代第三方声明许可；
- 关于页致谢改为逐条披露（MIT 条目、本项目自制条目、许可未声明且仅限本机使用的条目）。

新增门禁：每条内置表必须有非空出处与许可结论；SecLists 两条必须标注 MIT；自制规则必须标注本项目。

---

> ### 字典页：去除噪声，功能不变

字典页存在内容堆叠问题，根因在信息架构而非配色 ——
单屏内每个元素都要求完整阅读后才能决策。本次仅调整展示，功能无任何变更：

- 移除每行的「没跑过」徽标：30 本中 29 本均为该状态 —— 零信息量的负向文案，
  同时挤压副行导致截断（实测被截为「平均 :」），并使唯一一条「命中 67/83」淹没于低对比文本中。
  现在仅已执行过的行显示徽标（无进度时 `statusBadge` 返回 null，调用方跳过）。
- 排序与筛选分离：原 4 个排序 chip 与 3 个筛选 chip 形态、配色一致且同排排列，
  点击「命中率」时无法判断该操作属于筛选还是排序。现将排序收敛为
  「排序：命中率 ▾」按钮，点开为仅含排序方式的列表 —— 选项无任何减少。
- 体积单位随量级切换：顶部统计原固定使用 MB 取整，30 本字典合计约 175 KB 时显示为「0 MB」——
  数值正确但形似缺陷。现改为 B/KB/MB 自适应（`sizeText`）。
- 副行增加省略号：原字段较多时被直接截断，现使用 `setEllipsize(END)`。
- 添加字典弹窗按意图分为三组（从别处获取 / 自行构建 / 高级与整理），组内按使用频率排序；
  移除以文字模拟分节的「── 管理 ──」，改为具名条目「管理字典…」。七个动作全部保留。

新增 `DictListUiTest`（25 条）：对展示层做源码断言 —— 负向文案不得重新进入行渲染、
排序不得退回同形 chip 排列、体积不得固定单位、副行必须具备省略号；并实测 `sizeText` 的六个量级。
说明：UI 的噪声移除不会导致任何功能测试失败，若不设断言则后续极易被重新引入。

---

> ### 低版本适配：Android 9 不可用，定位到两条原因

`String.repeat(int)` 为 API 33 方法，而本工程 `minSdk = 26`、d8 不执行 libcore 兼容转换 ——
在 Android 8~12 上调用将抛出 `NoSuchMethodError`，且编译期无法发现。
生产代码中存在一处（`scan/LanProbeExecutor`，局域网探测进度条），已改为自建循环。

更关键的是 `cmd wifi` 子命令集随版本变化。实取 AOSP
`pie-release/service/java/com/android/server/wifi/WifiShellCommand.java`：
Android 9 的 `onHelp()` 仅输出四条调试命令
（`set-ipreach-disconnect` / `get-ipreach-disconnect` / `set-poll-rssi-interval-msecs` /
`get-poll-rssi-interval-msecs`）—— 不含 `status`，亦不含 `connect-network`，
而本引擎的破解链依赖 `connect-network`。

原自检判据为「输出包含 Wifi / Wi-Fi / wlan / connected 之一」，而该版本 help 首行为
`Wi-Fi (wifi) commands:` —— 包含 `Wi-Fi`，因此自检仍报告「通道已接入」，
实际无法执行任何尝试。

- 自检判据收紧：排除用法表（含 `commands:`），且必须包含状态语义
  （`Wifi is ` / `Wi-Fi is ` / `WifiInfo` / `connected to "`）方判定为状态输出；
- 新增子命令探测：执行 `cmd wifi` 获取用法表，逐项检测 `status` / `connect-network` /
  `forget-network` 是否存在；任一缺失即将通道判定为不可用，并输出「本机不支持（缺子命令）」。
- 关键约束：**探测无结果不等于探测到不存在**。受限 shell 与单元测试桩通道对未知命令返回空串，
  该情况属于「无法探测」—— 仅在获取到非空用法表时才可判定，否则一律按「未知」放行。
  首版未区分这两种情况，导致引擎整体被拒绝执行，门禁报出 14 项断言失败。

新增 `CompatApiTest`（13 条）：以 minSdk 为基准的库 API 黑名单（repeat / lines / strip /
isBlank / formatted / List.of / Map.of / readAllBytes / Path.of 等）扫描生产源码；
高版本框架调用必须处于 `SDK_INT` 判断内；并固定「子命令探测代码存在」这一约束。

---

## [1.9.59] - 2026-11-10

> ### 特效收敛到「单独控件的持续输出」

按用户定的方向改：**其他页面点进去不要入场特效**，特效集中在跑任务时
「控件自己的持续输出」上。

- **其他四个页面不再演入场**：`playPageAssemble` 里 `index != 0` 直接返回，
  只留冷启动那张页（装配管线保留，方便以后再开）。
- **运行中：状态大字自己脉动**（`ObjectAnimator` 无限往返，alpha 1↔0.42）。
  用**已有控件**表达「还在跑」，不新增 View、不改布局；停下立刻恢复不透明，
  系统关动画时不脉动。
- **攻击流新行入场高亮后淡出**：攻击流是单个 TextView + Spannable，用底色 span 做高光，
  同一时刻只保留一个（日志刷得快开销也有界），延时回调比对身份不会误摘新的那一发。
- **进度条流光速度跟实测挂钩**：`StagedProgress` 新增 `setFlowPeriodMs`，
  由实测单条耗时换算（单条越慢 → 扫描带越慢），快慢才真的表示输出速度。
  顺手修掉一个潜在问题：原来流光按**帧**推进，120Hz 屏上会比 60Hz 快一倍，
  现在改成按**时间**推进。

新增 `ContinuousOutputFxTest`（18 条）。

---
## [1.9.58] - 2026-11-10

> ### 入场特效推广到五个页面 + 与系统动画缩放解耦

- 分阶段入场动效不再只给观测页：**五个页面共用同一套实现**（`playPageAssemble(index)`），
  在 `showTab` 的「首次建页」分支里统一触发；页签「卡扣」只在冷启动那张页演一次，
  免得每切一页页签都要抖一下。
- **与系统动画缩放解耦**：用户把系统「动画程序时长缩放」设成了 0.5×，
  而 `ViewPropertyAnimator` 的时长会被它除一遍（460ms 实际只跑 230ms），
  特效里按墙上时间画的「标记」（四角对位框 / 扫描带 / 火花）却不受影响 ——
  两边各跑各的，观感就是时序不同步。现在整条时间轴的**墙上时间乘 1/scale**，
  标记与视图动画重新对齐，特效永远按设计速度播。
- 系统把动画关掉时（scale≈0）整套特效不播，尊重系统的无障碍设置。

---
## [1.9.57] - 2026-11-10

> ### 观测页「分阶段入场动效（充能扫描 + 装甲拼合 + 卡扣锁死）

- **B 充能扫描**：一条琥珀扫描带自上而下贯穿整页，前沿一道亮线。
- **A 装甲拼合**：每块卡从 0.92 缩放 + 2° 倾角 + 横向偏移吸附至位（衰减缓动），
  同时四角弹出对位框、外侧扩出一圈外扩描边，落位后附加一次极小回弹。逐块错开 95ms。
- **C 卡扣锁死**：五个页签依次 1.18→1.0 经 Overshoot 曲线落位（Overshoot），底边溅一道火花。

**边界（这次刻意守住的）**：只在 `buildObserveTab()` 最后一行插一次调用，
不动任何构建顺序（上一轮在启动路径上动顺序踩出过「首页停在正在扫描…」）；
只做可逆的属性动画，不改布局/背景/数据/点击；标记类特效全部画在自建的一层覆盖
View 上；按下即收工；2.6s 强制复位兜底——最坏情况等于没有特效。

新增 `ObserveAssembleFxTest`（21 条）钉住这些边界。

---
## [1.9.56] - 2026-11-10

> ### 观测页雷达的入场特效：雷达入场动效

**只改 `RadarSweep.java` 一个文件的绘制**——不碰启动时序、不碰 `Scanner`、
`MainActivity` 一行没动。

- 时间轴（约 1.9s）：背景压暗 + 入射光迹入射至盘心 → 收束环撞上 → 冲击闪光 +
  盘面被压扁回弹 + 18 道放射状裂纹线 → 4 道冲击环外扩 → 两道电弧 → 余辉散尽变回原样。
- 扫描线在撞击前 4 倍速，落定后缓降到正常速度（「能量散尽」）。
- 数据点全程照常绘制，特效画在盘之上，不遮不挡。
- 一个进程只播一次（冷启动第一次进观测页）；手一按下立刻收掉。
- 整段 `try/catch`：特效出任何问题当场恢复成原样，绝不影响雷达与扫描。
- 绘制预算：Paint / 渐变 / 顶点数组全部预建，`onDraw` 里不分配对象；
  特效结束走原路径，零开销。

---
## [1.9.55] - 2026-11-10

> ### 启动画面（Android 12+）

只动**资源**，Java 一行没改 —— 不碰启动时序，不引入任何等待。

- 新增 `values-v31/styles.xml`：12+ 的系统启动画面改成**近黑底 + 自绘琥珀锁孔**
  （此前显示的是启动器图标），退出动效 300ms。
- 新增 `drawable/wpf_splash_mark.xml`（288×288 规范画布，配色引用 `@color/wpf_accent`）。
- 主题结构重排：公共 item 移入 `WPFThemeBase`，`WPFTheme` 继承它，v31 只覆盖启动画面三项。
  因为资源限定符是「同名整体替换」—— 不这么做，31+ 上会静默丢掉 `alertDialogTheme`。
  这条关系由 `ThemeConsistencyTest` 钉住。
- Android 11 及以下无系统启动画面，行为与改动前完全一致。

---
## [1.9.54] - 2026-11-10

> ### WPS PIN 页：帮助入口统一 + 状态卡压成三行

只改**呈现**。判定链 / 证据分级 / 能力检测 / 通道自检 / 候选生成 / 日志未动。

### 「?」帮助入口与审计页、破解页统一
- 原实现是「琥珀填充底 + 琥珀描边 + 琥珀字」的圆形小钮 —— 在近黑底上最抢眼，
  却只是个「说明」，三页里只有它长这样。
- 现改为与另两页同一套：`DictIcons.Kind.HELP` 自绘图标 + `roundBg(CARD_3)` 弱底
  chip，38×38，附 `contentDescription`。

### 「能力与通道状态」卡：三段长文 → 三行状态
- 压掉的全是冗余：目标 SSID/BSSID（上方目标卡已有）、「未知」的释义
  （能力文案里已有）、「能不能验证看实际尝试」（第三行自己就在说）、
  Root/supplicant/SELinux 三行（同属「本机通道」）。
- 新形态：`目标宣告 / 本机通道 / 实际尝试` 三行 —— 左固定宽弱色标签 + 右值。
  长解释进长按详情（补上 SELinux 一行）与「?」帮助；卡底一行极淡的
  「长按本卡看能力详情」补上不可发现的长按手势。
- 取值来源一个没换：仍是 `WpsFacade.UiState` / `WpsChannelDiag` / `WpsEngine`。

### 清掉两个不该出现在界面上的东西
- 卡面不再透出内部枚举名（旧版显示「状态：IDLE」= `WpsRunState.label()` 的日志串）。
- 去掉 `**` 字面量（能力卡与详情弹窗各一处，TextView 不渲染 Markdown，只显示星号）。

### 门禁
- `WpsUiWiringTest` / `WpsUiInteractionTest` 的旧形态断言改写为代码形态断言：
  原先它们**靠注释里的旧字符串继续假绿**，注释一改就红。同时修掉三处描述旧卡形的
  注释与一处悬空 javadoc。

---
## [1.9.53] - 2026-11-10

> ### 设置页专项审计与整改

从功能完整性、代码架构、真实调用链、持久化与交互五个角度重审「设置」页。
**不触碰** WPA 在线判定、AuthCast、字典、TriedSet、队列核心与已完成的 WPS 证据规则。

### 补上「代码里有、界面上没有」的入口
- **派生预算**（`derive_budget`）此前只有键、默认值、落盘与生产取用点，
  **全工程无写入方**（javadoc 却写着「界面可调」）→ 用户根本改不了。
  现在「破解设置」有可选 60/120/300/600/1000 的一行，每档带本机实测耗时估计。
  默认仍是 120，行为不变；改动在**下一个任务**生效。
- `Prefs` 新增 `clampBudget`（纯函数，可离线单测）与 `BUDGET_MIN/MAX/CHOICES`。

### 空分组与重复内容
- 「破解设置」此前只有分组标题 + 一段静态说明，**零可操作项** → 改为真设置组，
  并统一用 `AmberTheme.card`（原先是裸 `rowBg`，与其它组不同类）。
- 速度说明在「破解设置」与「使用边界 · 关于速度」各写一份（内容重叠）→ 合并为一处。
- 「执行通道」同行出现「实测约 1 秒/条」与「0.1 条/秒」（= 10 秒/条）两组矛盾数字 →
  口径统一为**秒/条**（新增 `Prefs.avgSecLabel`），静态文案不再自报数字。
- 「保活状态」末尾多余空行已去掉。

### 新增：恢复默认设置
- 「工具」组末尾新增入口。只重置**纯偏好**：连接选项 / 派生预算 / 多字典默认 /
  语言 / 字典目录；**不动** PIN、目标线索、当前目标、破解记录、字典文件、任务队列、
  离线材料与实测速度统计。确认框逐条列出两侧，明确「这是偏好重置，不是清除数据」。
- 重置范围收敛到 `Prefs.RESET_KEYS` + `L.resetToAuto` + `DictStore.clearDir` 三处，
  用 `commit()` 并把写入结果回报给用户（不再「提示成功但其实没写」）。

### 保存反馈
- PIN 的设置 / 清除原本走 `apply()` —— 它无法回报失败，界面却一律提示「PIN 已设置」。
  PIN 是设置页里唯一的安全项，「以为锁上了其实没锁」比报错更糟 → 改 `commit()`，
  并把结果回报到提示文案（`Prefs.setPin/clearPin` 现在返回 boolean）。
  其余偏好项保持 `apply()`：可重复设置的廉价写入，不值得每次切开关都等 fsync。

### 生效时机写明
- 「锁定 AP」「更换随机 MAC」是任务开始时取值（`CrackEngine` 构造时读 `Prefs`），
  对正在跑的任务不生效 —— 这句话以前没有，现在写在连接选项说明里。

### 删除死代码
- `crack_mode` 键（`Prefs.mode()` 已恒返回 Root，无读写路径）。
- `Prefs.modeIsManual()` —— 全工程零调用者。

### 门禁
- 新增 `SettingsPageAuditTest`（57 条）：预算取值域、恢复默认重置清单契约（两头都钉）、
  设置页结构、速度口径统一、死代码已清。

---
## [1.9.52] - 2026-11-08

> ### WPS 扫描与页面临场修复

针对 1.9.51 用户实测反馈（点击 WPS 导航卡顿、扫不到任何 AP、策略区臃肿）做的专项整改。

### 扫描链修复（根因：三层 WPS 过滤把结果归零）
- **发现期**不再要求 `list-scan-results` 的 capabilities 列含 `[WPS]` token。
  很多 AP 驱动/固件不写这个 token 或格式随 ROM 变化 —— 写过严会把整表过滤成空。
  是否支持 WPS 改由 caps 阶段用 BSS 的 `wps_config_methods` 画像判定。
- **BSS 补源**同样放宽：WPS IE（`0050f204`）只作能力画像输入，不再当收录门槛。
  部分驱动 `ie` 字段回填不完整，之前会把「扫得到但补不进来」的目标一起丢掉。
- **caps 阶段**不再把「读不到 WPS 段」（verdict=UNKNOWN）的目标 `continue` 丢弃，
  改为统一输出。UNKNOWN 表达「未检测到 WPS 信息」而非「确定不支持」。
- 扫描结果分为原始 AP 列表 / 已解析 WPS 信息的 AP / 满足能力条件的 AP 三层，
  UI 逐层如实展示，不再只保留「支持 WPS」的目标。

### 导航卡顿修复（根因：主线程同步 root exec）
- `buildWpsTab` 首建时 `renderWpsSummary` 主线程跑 2 次 `WpsController.available()`
  （=4 次同步 `su -c app_process`），点击 WPS 导航即卡。已改为后台线程检测
  root 可用性，主线程先渲染「检测中」，跑完再刷新。
- `onResume` 的 autojoin 残留恢复（root exec）改后台线程。
- 扫描失败 / 空结果时如实显示真实原因（`SCAN_OK=0` / `ERROR=`），
  不再用「扫描完成：0 个 AP」掩盖。

### 策略区布局收敛
- 策略列表改紧凑单选行：第一行 = 单选标记 + 策略名 + 状态胶囊，第二行 = 一句说明。
- 导入入口（粘贴 / 文件 / 清空）不再常驻策略区底部，只在选中「我的列表」时显示。

### 目标卡信息补全
- 顶部目标卡增加信号强度 / 频段 / 最近扫描时间（选中目标与扫描完成后刷新）。

---
## [1.9.51] - 2026-11-08

> ### WPS PIN 专项重构与可靠性改造

把 WPS PIN 从「候选生成器 + 协议调用界面」改造成具备明确能力边界、
可靠证据展示、可恢复任务状态与完整操作保护的功能模块。

### 候选策略整改
- 完整枚举（10^7，≈3.2 年）已移除；UI 入口删除，mode=4 防御性回退到拆半；
  enumerate()/enumerateRange() 强制受 4096 硬上限，避免构造一千万条字符串打满内存。
- 厂商算法改为带元数据的登记表（来源/适用条件/参数要求/测试状态/可信度）；
  序列号依赖的 Belkin/EasyBox/Livebox 标记为不可用（生产恒传空 SN）；
  24 条无门槛通用变换退出默认策略；22 条固定出厂值单独归类。
- 内置弱 PIN 表保留（65 条，统一校验）。
- 用户导入重做：8 位非法校验位原样保留（绝不悄悄改写）；非 7/8 位数字串
  不静默丢尾巴，记 Issue+位置；输入/候选有硬上限并报告超限。

### 证据与状态整改
- 通道状态与 AP 能力彻底拆开：新增通道诊断（root/控制口/SELinux/supplicant/
  命令被拒/数据格式/正常）；AP 能力分 支持WPS/支持PIN方法/外部registrar可能/
  锁定；未知一律显示「信息不足」，不显示成「不支持」。
- SELINUX=ok 由真实执行结果支撑（逐条检查 magiskpolicy 退出码）：
  新增 helper `selftest` 真读一次回包定位通道问题。
- SUCCESS 三级可信等级：已确认/待验证/未确认。即便归属+协议+二次确认都成立，
  只要缺协议终局（WPS-SUCCESS）或凭据存在性（本机/Android 15 读不到），
  可信等级只到「待验证」；历史旧记录不自动升级成已确认。

### 任务与操作保护
- autojoin 生命周期：开始限制写持久化标记，finally 恢复清除，
  onResume 检查残留自动恢复 —— 异常退出遗留的「限制重连」不再永久残留。
- 拆半长任务门槛：11000 次（约 22~35 小时）首次启动弹确认框，
  明示成本、AP 限流/锁定风险、命中通常只到「待验证」。
- 专项统计：分类计数/平均/P50/P90/占比/锁定风险，实时累计原子落盘，
  跨进程可恢复；无数据显示「暂无数据」。

### 测试
- WPS 专项新增 8 测试类，1151 项全绿；整机门禁 7402 通过；
  原有 6 项在线判定链失败维持 C 方案（与本模块无关）。

## [1.9.50] - 2026-11-06

每次写很多更新日志，我终于学会了 —— 某大厂更新日志：

- 修复了一些已知问题

有问题尽量提交 Issue。WPAForge 致力成为手机端最好用的 WiFi 审计工具。



## [1.9.48] - 2026-11-06

> ### 离线校验全链路二次审计：16 处缺陷修复（2 处会静默给出错误结论）

对「材料导入 → 解析 → 诊断 → 字典（含派生）→ 离线比对 → 判定 → 持久化 → UI」
整条链做了一次独立复审。每条结论都用**独立实现**（Python hashlib/hmac 或公开向量）
交叉验证，不靠"编译过了/测试绿了"下结论。

### 一、两条会**静默给出错误结论**的缺陷（最高优先级）

**1) 非 UTF-8 的 SSID 被改写 → 真口令也判"未命中"**

`Hc22000` 把 ESSID 的 hex 解成 `String`，`WpaCore.derivePmk` 再用 UTF-8 编回去当
PBKDF2 的 salt。SSID 是任意字节串（GBK 中文 SSID 在国内极常见），
非 UTF-8 字节会被改写成 `EF BF BD` —— **salt 变了 → PMK 全错 → PMKID/MIC 全不匹配
→ 引擎正常跑完 → 界面报"未命中"**。这正是这个功能最不该犯的错。

修复：`Entry` 携带 `ssidBytes`（原始字节），计算链全程按原始字节走；
诊断用原始字节判长度（原来 10 字节的 GBK SSID 会被膨胀成 30 字节、误报"超过 32 字节"）；
展示层对非 UTF-8 的 SSID 明确标注"非 UTF-8 SSID，N 字节"，不再假装是可读文本。

**2) Key Version 1/3 被放行，但引擎只会 HMAC-SHA1 → 必然假"未命中"**

802.11 规定 MIC 算法由 Key Version 决定：1=HMAC-MD5、2=HMAC-SHA1、3=AES-CMAC。
诊断只拦"不是 1/2/3"，于是 v1 与 v3 的材料一律放行，而引擎无条件用 SHA1 ——
算出的 MIC 永不可能相等，最后被报成"未命中"。

修复：v1 按规范实现 HMAC-MD5（**新增支持**）；v3（AES-CMAC）在**诊断阶段就拦下**，
明确写"暂不支持，给不出结论（不要当成密码错误）"，引擎侧也拒绝执行 ——
宁可说"算不了"，也绝不伪装成"密码错"。

### 二、结果卡会**静默消失**的编解码缺陷

`OfflineVerdict.decode` 用 `split("(?<!\\)\\|")` 切字段：当**任一字段以反斜杠结尾**
（SSID、口令、路径都可能）时，转义后的 `\\|` 让分隔符被吞掉，17 个字段只切出 16 个
→ 判定格式不合法 → 返回 `none()` → 结果卡显示"还没有跑过"，
**最坏情况是刚命中的明文口令被丢掉**。

修复：改成逐字符扫描（只有不在转义对里的 `|` 才是分隔符），并补 8 种刁钻字段的往返断言。

### 三、状态与执行控制（跨实例 / 卡死 / 覆盖）

- **运行互斥改为进程级**：原来只靠 Activity 实例字段，返回键退出或被系统回收后重建，
  新实例以为自己是空闲的，同一个进程可以同时跑两次，结果互相覆盖、还停不掉。
  现在有 `OfflineRunGuard`（进程级独占 + 取消时刻 + "卡住"判据）。
- **取消加看门狗**：取消是协作式的，线程被冻结时引擎不返回 →
  界面上的"运行中"永远不解锁（开始按钮永久置灰、停止也无效，只能杀进程）。
  现在取消后 15 秒未退出就强制解锁，并如实写成"已取消（强制解锁）"，不是命中也不是未命中。
- **落盘运行痕迹**：进程被杀后重开，能明确说"上次那次没跑完（时间/材料/字典）"，
  不再让上一次的结果卡冒充这一轮。
- **字典写入"最后一次操作赢"**：所有异步写字典的入口（派生/加载/从快照恢复）
  加代际号；从快照恢复在回填前复核代际与占用，不再覆盖用户刚选的字典。
- **`applyDict` 两边一起成功或一起不动**：原来先写显示字段再 `setDictionary`，
  返回值被忽略 —— 被拒时字段是新值、快照是旧值（"显示 A、执行层是 B"）。
  现在被拒就整体不动并给出提示。
- **开始按钮不再隐藏**：运行时把"开始"设成 `GONE`，"停止"会上移顶到同一位置，
  双击"开始"的第二下正好打到"停止"，任务被立刻取消。现在位置恒定（置灰 + 改文案）。
- **结果卡的材料身份固定**：不再读可变字段，开跑那一刻固定，杜绝"跑着换材料"把结果记错文件。
- **结果读写要能被发现失败**：写盘改 `commit()` 并把结果返回；盘上存过却解不开时
  明确显示"上次的结果记录损坏了（已忽略）"，不再谎称"还没有跑过"。

### 四、导入判定的两处误判

- **UTF-8 BOM**：记事本导出的文件第一行必被当坏行，单条记录的文件整份被拒，
  而提示是"重新导出"—— 用户怎么导都一样。现在剥掉 BOM。
- **缺 SSID 的记录**（隐藏网络）原来算"不是合法的 22000 记录"，把用户引向走不通的
  "重新导出"。现在独立成 `INCOMPLETE` 状态，写明"记录合法但缺 SSID，
  SSID 是派生 PMK 必需的，换一份材料即可"；OK 时也会报出被跳过了几条。

### 五、其它

- 材料自动选中改为扫描**全部**条目（原来只看前 40 条，上千条记录的文件里
  唯一可执行的那条若排在后面，会选中不可执行的第 1 条 → 显示"就绪"却跑不了）。
- 去掉一处死代码：SAF 的 `takePersistableUriPermission` 全链路无人使用，
  失败还被静默吞掉，且每次导入占一个持久授权名额不释放。

### 六、测试

新增 2 个测试类（`OfflineChainAuditTest` / `OfflineStateAuditTest`），
向量全部由独立实现生成：RFC 6070 两条 PBKDF2 向量、802.11i 的 PMK 向量、
GBK 中文 SSID 的 PMKID 与 EAPOL、Key Version 1（HMAC-MD5）、Key Version 3（AES-CMAC）、
派生字典到引擎的**索引/顺序/位次**逐项对齐。全量门禁 **6506 通过 / 0 失败 / 182 个测试类**。

> 已知限制（明确告知，不伪装成"密码错"）：Key Version 3（AES-128-CMAC）不支持；
> 材料里超过 200 条记录时"从全部里选一条"的列表仍只列前 200 条。

---

## [1.9.47] - 2026-11-06

> ### 字典管理入口重做：新用户找得到

真机反馈：「字典管理不容易被新用户发现，那个位置真的不显眼。」

**根因是用词断裂 + 位置太深**：空状态提示写的是「请先去**字典管理**里新建或导入」，
而审计页上那一行叫「**字典工具（管理 / 生成）**」，而且排在第 4 行、
点开还只是一层弹窗。用户按提示去找「字典管理」，页面上根本没有这四个字。

### 改法

- **用词统一**：那一行改名为「**字典管理（新建 / 导入 / 清理）**」，
  并把「管理」二字与提示语对齐；点它**直达**字典管理页（不再套一层弹窗）。
- **提到第一位**：字典管理的入口现在是 ② 字典卡的**第一行**，并用琥珀色文字
  与其他行区分（它是入口，不是普通操作）。
- **空字典时给按钮，不是给句子**：一本字典都没有时，卡里直接出现
  「还没有字典…」+ 一个主按钮「**去字典管理新建 / 导入**」；
  同时把「更换字典」隐藏（一本都没有时点进去只能看到空列表）。
- **字典选择器的空状态也给入口**：原来只弹一句 Toast「请先去字典管理」，
  现在弹窗里直接有「打开字典管理」与「内置生成器（快速造一本）」两项。
- 总览的「当前字典」行在没字典时写「未选择（去 ② 新建或挑一本）」，先指个路。

### ② 字典卡的最终行序

```
字典管理（新建 / 导入 / 清理）   ← 第一行，琥珀色，直达
更换字典（从已有的里挑一本）      ← 没字典时隐藏
按目标派生（选一个扫描到的网络）
按材料的 SSID 派生字典（xxx）     ← 材料里没有 SSID 时隐藏
内置生成器（快速造一本通用字典）
```

> 说明：这一版只动审计页的入口位置与命名；字典管理页自身未改动，
> 判定体系、triedSet / cursor 规则、字典写入路径未改动。

---

## [1.9.46] - 2026-11-06

> ### 审计页重排：说明收进「?」，材料合并成一张卡，进度可见

真机反馈：「这一块 UI 很杂乱，那个按钮显示真难看，整体上用户都不知道怎么用，
也没有说明。说明统一做个问号按钮，和破解页一样不就行了？没必要弄个控件一一显示。」

问题是真的：上一版把「离线校验是什么」「材料为什么这样判断」等整段说明**直接铺在
页面上**，每个区块前面都顶一块灰底长文；材料还拆成「① 导入」「② 诊断」两张卡，
每条材料再配两条整行大按钮（展开详情 / 选这条做离线校验）。结果页面很长、
到处是按钮，用户仍然不知道「我现在该点哪」。

### 一、说明全部收进「?」（与破解页同一个做法）

- 审计页顶部第一张卡的右上角一个「?」图标（弱底 38dp，复刻破解页的
  `DictIcons.HELP` 入口）。
- 弹出的说明按「用户会依次产生的疑问」分七节：**怎么用（四步）→ 离线校验是什么
  → 材料那四种状态什么意思 → 结果有五种别混 → 字典指纹/「与当前选择一致」是什么
  → 未命中不等于安全 → 边界**。末尾直接给两个跳转（去导入材料 / 去选字典）。
- 页面上**不再有任何整段说明**（守卫：审计页源码区间内不得出现说明块）。

### 二、材料：两张卡合成一张，每条只有一个动作

- 「① 导入」与「② 诊断」合成 **① 握手材料**；状态条也从五步并成**四步**：
  `① 材料 ② 字典 ③ 校验 ④ 结果`（第一步同时表达「导入了没 / 选了一条没 /
  那条能不能跑」）。
- 每条材料从「两条整行大按钮」变成**一行**：`1. PMKID · SSID` + `AP xx:xx…`
  + 状态胶囊 + 展开箭头；**点整行 = 选中它并展开全部字段**，再点一次收起。
  选中态用左端 3dp 琥珀竖条，不再整行换色。
- 摘要一行给齐：`N 条 · PMKID a / EAPOL b · 导入时间` 与 `大小 · SHA-256`。
- 导入按钮文案随状态切换（导入材料 / 更换材料）；「清除材料」只在有材料时出现。

### 三、进度可见（这次是条，不是行字）

- 执行卡新增进度条（复用现成的 `ThinProgress`）：**条数 / 百分比 / 已用时间 /
  条每秒速率**，运行中实时刷新。

### 四、顺手修掉的

- 审计页文案里的 Markdown 星号（TextView 会原样显示成 `**`）已清除；
  门禁里加了两条结构约束：**审计页字符串里不得出现 `**`**、
  **MainActivity 里不得出现 `addView(x, null)`**（后者是上一版点审计页闪退的根因）。
- 审计页所有 `TruncateAt.MIDDLE` 改为 `END`（既有门禁要求整页不得出现 MIDDLE 省略）。

> 说明：这一版只改审计页的布局与表达；观测 / 破解 / WPS / 设置页未改动，
> 判定体系、triedSet / cursor 规则、字典写入路径未改动。

---

## [1.9.45] - 2026-11-06

> ### 审计页：材料有生命周期，结果自证来源

真机反馈：「我都不知道跑的是不是当前导入的，以往导入的怎么还残留？」
问题不在操作，在于页面**没有回答三个问题**：这份材料是什么时候导入的、
结果卡里那条结论用的是哪份材料哪本字典、两者是不是同一次。这一版补上。

### 材料

- ① 材料卡新增**导入时间**；② 顶部写明「这份材料于 HH:mm:ss 导入，共 N 条」。
- 新增**「清除材料（回到未导入）」**。清除只清材料 —— 结果卡作为历史保留，
  并会标明它与当前选择的关系（见下），所以留着不会误读。

### 结果卡：先自证，再谈结论

结果卡是常驻的（跨页面、跨重启），材料与字典却是随时会换的。现在结果卡顶部
第一件事就是给一句**一致性结论**：

- `✓ 这条结果就是当前材料 + 当前字典` —— 可以直接采信；
- `⚠ 这条结果不是当前材料：结果来自 xxx.hc22000（PMKID）；现在选中的是 yyy（EAPOL）`
  —— 并给一个「**用当前选择再跑一次**」的直接入口（条件满足时才出现）；
- `⚠ 字典已更换：这条结果用的是「甲 · 3336 条 · 指纹 …」；当前字典是「乙 · …」`；
- `⚠ 材料与字典都已更换：这条结果来自 … + 「…」`。

判定由纯逻辑 `AuditWorkflow.matchOf()` 给出，可离线测试（材料名 / 类型 / SSID /
AP MAC 四个字段 + 字典内容指纹）。1.9.43 写的旧结果（v1）没有字典指纹，
这种情况**不会**误报「字典已更换」。

- 结果卡里的「材料」一栏改名「**结果用的材料**」，不再让人以为是当前材料。

> 说明：这一版只改审计页的表达与判定；观测 / 破解 / WPS / 设置页未改动，
> 判定体系与 triedSet / cursor 规则未改动。

---

## [1.9.44] - 2026-11-06

> ### 审计页三轮：五步工作台 + 字典快照（显示什么就跑什么）

上一版（1.9.43）解决了「能不能停、结果丢不丢、日志有没有时间」，但页面上仍是
**一段说明 + 一堆行入口 + 两个日志框**：新用户看完还是不知道这个页面是干什么的、
该按什么顺序点、现在用的是哪本字典、跑出来的结果意味着什么。这一版把审计页
重做成一条主线：**导入 → 诊断 → 选字典 → 跑 → 结果**。

### 一、五步工作台（信息架构重做）

- 顶部「审计总览」：五步状态条（TODO / 就绪 / 进行中 / 完成 / 受阻，五种语义色）
  + 五条现状（当前状态 · 当前字典与候选数 · 已导入材料 · 最近一次校验 · 待处理异常）。
  点状态条直接跳到对应步骤卡。
- ① 导入材料：文件名 · 大小 · SHA-256 · 记录数 · PMKID / EAPOL 构成。
  导入主路径**直接打开系统文件选择器**（不再先弹一层「两条通道」），
  「扫描 Download」降为备用行。
- ② 材料诊断：每条材料独立成卡，可展开看全部字段；状态四分 ——
  **可执行 / 信息不完整 / 格式错误 / 不支持**。缺什么、为什么不能跑直接写在卡上。
  多条材料时在卡上选一条本次要校验的。
- ③ 选择字典：名称 · 来源 · 候选数 · **内容指纹** · 文件路径与**文件指纹** ·
  建立时间；五条入口（更换 / 字典管理 / 内置生成器 / 按目标派生 / 按材料 SSID 派生）。
- ④ 开始离线校验：「离线校验是什么？」说明块（可折叠、默认展开、选择被记住）
  + 执行前摘要（材料 · 目标 SSID · 类型 · 使用的字典与指纹 · 材料完整性）
  + 条件不足时**直接写出原因**；开始与停止是两个独立按钮；运行中有实时进度行。
- ⑤ 离线校验结果：常驻结果卡，含字典来源 / 内容指纹 / 文件指纹 / 完成数 /
  耗时 / 完成时间 / 结果标识；命中默认掩码可显示与复制；
  未命中、取消各自给出一句明确解释。

> 「离线校验是什么」的六条说明（不联网、不发包、本地处理、需要什么材料、
> 命中意味着什么、未命中**不代表安全**）现在真的在界面上，不再只活在开发文档里。

### 二、字典派生 → 离线执行：显示 A 就跑 A（根因修复）

**真实缺陷**：`TargetDictBuilder` 里 SSID 派生是否生效只由
`seeds != null && seeds.useSsid` 决定，而审计页的「按材料 SSID 派生」
调用的是 **两参重载**（`seeds == null`）—— 于是它实际产出的是一份
**与 SSID 毫无关系**的通用弱口令表（实测 40 条，build 自己给的说明写着
「SSID 派生: 关」），而字典名却是 `定向派生 · <SSID>`。
**名字说 A、内容其实是 B**，且用户事后无从核对。

修复与加固：

- 新增 `AuditWorkflow.seedModelForSsid()`：显式给一个 `useSsid = true` 的线索模型
  （克隆目标画像，绝不在内存里改用户保存的档案）。派生结果从此与 SSID 真的相关
  （实测 `HOME-A1B2` → 106 条、`OFFICE-9988` → 117 条，内容互不相同）。
- 「按材料 SSID 派生」改为**先落盘再替换**（原来传空路径，等于只在内存里换了字典，
  任何按路径读字典的下游都会拿到上一本），并明确记录文件指纹与内容指纹。
- 落盘前**不**按本目标的 `triedSet` 过滤：材料的网络不一定是破解页选中的那个，
  拿别的网络的已试集合去剔候选会静默丢料。
- 派生为空 / 派生失败 / 用户取消**都不改变当前字典**，并给出提示。

### 三、任务快照：界面显示什么，这一跑就用什么

- 新增 `DictSnapshot`（名字 / 来源 / 路径 / 文件 SHA-256 / 内容 SHA-256 / 条数 / 时间）。
  条数**只由候选列表本身算出**，不接受任何"自报条数"。
- 新增 `AuditWorkflow.beginRun()`：开跑前把候选**冻结成不可变副本**，
  并再做一次 `matches()` 校验（快照与列表脱节就拒绝开跑，宁可报错也不跑
  一份不知道是什么的字典）。之后界面上再怎么换字典，都动不了这一跑。
- `applyDict()` 成为当前字典的唯一写入口（显示 + 工作台快照 + 持久化三件事一处收口）；
  从服务 / 队列权威重建字典的两处也补上了同步，不再出现
  「破解页有字典、审计页说没有」。
- 新增 `DictSnapshotStore`：应用重开后按**文件指纹**把上次的字典读回来；
  文件不在了或内容变了就明确说「已失效」，绝不用来路不明的内容顶替。
- 结果卡现在记下本次的**字典来源 / 内容指纹 / 文件指纹 / 结果标识**，
  事后可以逐项核对。

### 四、运行记录：大块文本日志 → 结构化记录

- 四个频道：**离线校验 / 口令强度评估 / 字典操作 / 其他审计操作**，互不串台；
  频道条上带条数。
- 每条记录 = **时间 · 状态 · 操作对象 · 简短结果**，点一下看完整日志
  （多行、含文件指纹等细节）。
- 新记录自动滚到底；用户往上翻历史时不抢滚动；清空只清**当前频道**
  （不碰结果卡、不影响正在跑的任务）。
- 口令强度评估与离线校验彻底分开，并在卡上写明「这不是对材料做离线校验」。

### 五、撞到并修掉的两个真机缺陷

- **点审计页闪退**：总览第一行曾写 `addView(row, i == 0 ? null : topGap(5))`。
  这一版 Android 的 `ViewGroup.addViewInner` 会走
  `checkLayoutParams(null)` → `generateLayoutParams(null)` → `new LayoutParams(null)`，
  直接 NPE。改成 `topGap(0)`，并在门禁里加了一条**结构约束**：
  MainActivity 里出现 `addView(x, null)` 即判红（已做真阳性验证：把写法放回去门禁立刻报出来）。
- **审计页文案里的 Markdown 星号**：`**你输入的口令**` 在 TextView 上就是四个星号。
  已修正，并加了「审计页字符串字面量里不许出现 `**`」的检查
  （检查器是五态字符机，不是「先用正则去注释」—— 代码里存在星号斜杠组成的 MIME
  字面量，朴素正则会误吃代码，得出假的"干净"）。
- 顺带把字典来源为空时的措辞从「未选择」改成「未记录」（字典名明明写着
  「07 通用口令榜」，来源却写「未选择」会让人以为没选字典）；「建立时间」改名
  「快照时间」，避免被当成文件创建时间。

### 六、其他

- 「恢复状态」默认折叠，只在有待处理项时把摘要顶上来；原有恢复能力不变。
- `OfflineVerdict` 升级到 v2（多四个字典字段），**仍能读 v1 旧数据** ——
  升级不会让用户丢掉上一次的结果卡。
- 新增测试 6 个类（`DictSnapshotTest` / `AuditWorkflowTest` / `AuditDictChainTest` /
  `RunChannelTest` / `AuditPageLayoutTest` / `MaterialDoctorStatusTest`），
  共 **+460** 条断言；全量门禁 **6345 通过 / 0 失败 / 180 个测试类**。其中 `AuditDictChainTest` 用官方 hashcat 向量 + 真实
  `AuditEngine` 跑完整链路，验证「派生 B 之后这一跑真的用的是 B」，
  并保留「配 A 必不命中」的对照组。

---

## [1.9.43] - 2026-11-06

> ### 审计页二轮：能停、有结果、日志能看

### 离线校验可以停了

之前一旦跑起来就没有出路：3336 条要等十几分钟，`AuditEngine.cancel()`
早就有，UI 却没接。现在同一个按钮在跑的时候变成「停止比对」。

- 停止调的是真的 `engine.cancel()`，并显示「已请求停止，等待引擎退出…」，
  **不假报成功**；busy 在 finally 里释放。
- `AuditEngine.Result` 新增 `cancelled` 字段。**取消与未命中彻底分开** ——
  之前两者共用 `hit=false`，调用方无从分辨，把取消显示成了未命中。
- 取消不推进游标；连续开始 / 停止 / 重新开始均正常。

### 结果卡（常驻）

新增 `OfflineVerdict` 数据模型与 `OfflineRunStore` 持久化，结果卡在
**页面切换、应用重开后仍在**，展示：状态（命中 / 未命中 / 已取消 /
材料异常 / 执行失败）、材料名与摘要、SSID、AP MAC、字典名与候选数、
实际完成数、耗时、完成时间。

命中时密码**默认掩码**，可主动显示与复制；日志不输出密码明文。

### 运行记录重构

- 每条日志带**时间戳**（HH:mm:ss）与**级别**（进度/成功/失败/警告/取消），按级别配色。
- 新增**清空记录**（**不动最近结果、不影响正在跑的任务**）。
- 新记录自动滚底；**用户往上翻看历史时不自动抢滚动**。
- 删掉重复的文件名日志（“读取材料: x”与“文件: x”合并）。
- **口令强度评估与离线校验各自独立日志**，不再写进同一个框。

### 材料诊断（不能只看字段非空）

新增 `MaterialDoctor`，按 22000 格式与实际握手字段判定可执行性：

- EAPOL 帧的 **MIC 字段必须全零**（非零 = 导出异常，算出来必定对不上）；
- 帧内 key nonce 不能全零；**Key Version 必须是 1/2/3**（否则不知道用哪种 MIC 算法）；
- PMKID 不能全零；SSID 不能空且 ≤ 32 字节。

材料异常时**直接拒绝执行**，结果记为 BAD_MATERIAL 并列出缺失项。
引擎侧同步加了守卫（`Handshake.validate()` / `Pmkid.validate()`），
即使绕过 UI 也不会把材料异常报成密码错。

### 材料详情与字典联动

- 可展开查看：类型 / SSID / AP MAC / STA MAC / MIC / ANonce / **SNonce** /
  EAPOL 帧长度 / Message Pair / Key Version，以及完整性结论与缺失项。
- 导入成功后可一键「**按此目标派生字典**」，**必须经用户确认**，
  不擅自切换当前字典。

### 审计页结构

审计总览（顶部）→ 离线校验（含结果卡）→ 离线记录 → 字典 →
口令强度（独立日志）→ 恢复状态（**折叠**）。

### 测试

新增 4 个测试类共 169 项：

- `OfflineEngineTest`（官方向量正反向 + 取消语义 + 材料拒绝）
- `OfflineVerdictTest`（结果模型编解码 / 自洽性 / **日志不含密码明文**）
- `MaterialDoctorTest`（九种坏材料形态）
- `RunLogTest`（频道隔离 / 环形上限 / 时间戳）

---

## [1.9.42] - 2026-11-06

> ### 离线校验：EAPOL 材料终于能跑了
>
> 一句话：**修掉一个让 EAPOL 分支完全不可用的缺失**。

### 根因

`Hc22000.toHandshake()` 把 SNonce 硬编码传了 `null`：

```java
new AuditEngine.Handshake(e.ssid, e.apMac, e.staMac, e.aNonce, null, ...)
//                                                            ^^^^
```

`Handshake.validate()` 因此必判「SNonce 需 32 字节」，
**每一份 EAPOL 材料都在开跑前就被拦下**，用户看到的是
「材料不完整: 握手材料不完整: SNonce 需 32 字节」。

PMKID 分支不受影响，所以这个洞一直没被发现 ——
门禁里原有断言只查了 `micOffset`，**没查 `sNonce`**。

### 修了什么

- `toHandshake()` 改为从 EAPOL 帧的 **offset 17** 起取 32 字节 nonce
  （802.1X-2004 §7.6.2 的 key nonce 字段）。
  message pair 3/4 时该字段承载 ANonce、其余情况是 SNonce，
  但 PTK 派生对两个 nonce 做 Min/Max 排序，角色互换不改变结果，
  所以统一取帧内值即可。
- 新增 `Hc22000.sNonceOf(byte[])` 与两个偏移常量。

### 测试

- `Hc22000Test` 补 2 条断言（`sNonce` 32 字节、`validate()` 通过）与
  **官方 hashcat 向量端到端**：PMKID 与 EAPOL 各一条，密码 `hashcat!`，
  两条都必须命中。
- **真阳性已验证**：先只加测试不改源码 → `36 通过 5 失败`（失败项正是
  EAPOL 全部 5 条）；修完 production → `41 通过 0 失败`。

---

## [1.9.41] - 2026-11-06

> ### 离线校验：材料导入改走系统文件选择器
>
> 一句话：**不再依赖「把文件放进 Download」**，直接调系统文件选择器，
> 且每一种失败都给出具体原因与下一步。

### 根因

「选择材料文件」原来直接用 `new File("/sdcard/Download").listFiles()`
列目录。Android 11 起的分区存储下，应用在未申请
`MANAGE_EXTERNAL_STORAGE` 时**只能看到自己写入的** Download 文件；
其他应用或电脑放进去的材料一律不可见，且 `listFiles()`
返回 `null` 时静默跳过 —— 最终统一塔成一句「没找到文件」。

### 修了什么

| 项目 | 修前 | 修后 |
|---|---|---|
| 选择材料文件 | `File.listFiles()` 扫 `/sdcard/Download` | 打开**系统文件选择器**（SAF），任意目录可选 |
| 读取方式 | `FileInputStream` | `ContentResolver.openInputStream(uri)`，不假设 URI 能变路径 |
| 存储权限 | 隐式依赖「文件对本应用可见」 | **不需要任何存储权限** |
| 失败提示 | 一律「没找到 .hc22000 / .22000 文件」 | 区分 9 种状态，各带下一步 |
| 材料展示 | 只报条数 | 文件名 + 总条数 + PMKID/EAPOL 明细 + 逐条摘要 |
| 扫描 Download | 失败静默 | 仍保留作为次选，扫不到时说明原因 |

### 错误反馈（9 态）

没有选择文件 / 没有读取授权 / 文件不存在 / 文件无法读取 / 文件为空 /
格式不合法 / 记录类型不支持 / 超过 4 MB / 解析成功。

### 测试

- 新增 `OfflineImport`（纯逻辑，无 Android 依赖）与 `OfflineImportTest`（45 项）。
- 导入判定与 UI 走**同一条代码路径**（`OfflineImport.analyzeStream`）——
  不存在「测试测的和线上跑的不是同一段」。

---

## [1.9.40] - 2026-11-02

### 专项审计缺陷修复（生命周期 / 计划恢复 / 命中终止 / 候选身份）

对 1.9.39 的专项审计发现并修复了 **5 类真实缺陷**，每一类都先写了复现旧缺陷的
失败测试，再改生产代码。

#### 一、Attempt 生命周期（P0）
- **规则 3/4 增加生命周期门槛**：只有连接**已确认终止**才允许把 WRONG_KEY
  解释成失败结论。此前 `Lifecycle.ACTIVE` 时也会产出 `AUTH_FAIL + DIRECT`
  （写 triedSet 永久排除）与 `NETWORK_AUTH_FAIL`（进省时档跳过集合）。
- **规则 9 的 `UNKNOWN` 分支不再复用 TIMEOUT**：状态读不到 ≠ 请求已终止。
  现在产出 `INCOMPLETE`，reason 独立（`no-evidence-state-unknown`），
  与 `TERMINATED`（`no-evidence`）可区分。
- 新增 A 组矩阵 **884 项**：`Lifecycle × Evidence × Verdict × 账本档位 × 跳过策略`
  全组合断言，全部走真实 `Adjudicator` / `classifyDeadline` / `Level.classify`。
- `UnifiedVerdictIntegrationTest` 新增 U8：ACTIVE 下的失败证据**不得定案**（缺陷回归）。

#### 二、候选身份（P1）
- 新增 `CandidateId`：身份统一为 **SHA-256 前 8 字节（完整 64 位，不截断）**。
  `triedSet` 与账本不再各用一套规则（此前账本用 FNV-1a 的 55 位截断值）。
- 账本存储升到 **v2**：8 字节头（magic + 版本）+ 每条 16 字节（身份 8 + 等级 8）。
  等级不再占用身份位宽。
- 旧格式 / 版本不符 / 魔数不符 → **空账本**（安全降级：重跑，绝不误跳）。
- **命中（SUCCESS）不再写入 triedSet**：triedSet 的语义是「已证实是错的」，
  而命中恰恰证明它是对的。

#### 三、计划与队列一致性与崩溃恢复（P0）
- 新增 `PlanRecovery`：把「这一次启动该做什么」收成**一个纯函数**，
  `CrackService` 只负责执行。此前恢复逻辑散在三处，导致计划丢失。
- `startQueue` 不再因为「队列里没有 PENDING」就收工 —— 那个窗口恰好是
  「计划已推进、派生任务之前」崩溃后的状态，下一本字典会永久丢失。
- 计划恢复**幂等**：已有任务复用（必要时把 PAUSED 救回），没有则补建；
  补建失败**不假装成功**（检查写盘返回值）。
- 计划自带**目标快照**（SSID/BSSID/加密方式），崩溃后可以独立于队列重建任务。
- `DictPlan.recover` 真正接入生产恢复路径（此前只是未接线的测试代码）。
- `deriveForPlan` 检查 `save` 返回值（原先把失败分支变成了死代码）。

#### 四、计划模式下的暂停 / 停止 / 继续（P0，真机确证）
- **计划指向的那一本是 PAUSED 时不再中断整条队列**，改为按计划恢复执行。
  用内存标记 `userPausedThisRun` 区分「上一轮遗留」与「本轮用户刚按的」。
- **停止会同步把计划落 STOPPED**：不再出现「worker 已退出、计划仍 RUNNING」
  的假状态，也不会被下次启动错误地自动继续。
- 终态计划（命中/停止/全部跑完）**不退回普通队列**，残留 PENDING 不会被误执行。

#### 五、任务终结路径统一（P1）
- `executeTask` 的两处提前 `return`（环境闸门未通过、候选为空）过去**绕过**
  `finishTask`，多字典计划收不到本本结论（真机复现：候选为空 → 队列已结束、
  计划仍停在 RUNNING）。现在统一走 `finishTaskEarly`。
- 环境不可用 → 任务 PAUSED + 计划 **BLOCKED**；候选为空 → DONE_MISS。
  错误状态不会被伪装成「未命中」。

#### 测试
- 新增 A 组矩阵（884）/ E 组恢复矩阵与接线契约（34）/ 账本 v2 与身份（66）。
- 全量门禁 **4141 → 5263 通过 / 0 失败 / 160 测试类**。
- 9 个既有测试类因语义修正而更新断言（逐条列出理由，见交付报告）；
  其中 1 条是**误改后回退**（AuthCast C 场景），已在报告中如实说明。

#### 六、字典管理页与编辑器

- 计划卡片默认折叠，只留一行摘要（几本 / 当前第几本 / 进度 / 是否自动连跑）。
- 字典行显示条数、执行状态与「计划 #N」成员徽标；支持多选批量加入 / 移出计划。
- 删除改为**回收站**：移入 `<字典目录>/.trash/`，可恢复、可彻底删除；单本 / 多选 / 清空全部
  三处删除都走回收站。
- 新增带行号栏的字典编辑器（行号、光标行列、定位行、查找），行号结构上不会写进文件。

#### 七、多字典计划（破解页入口 + 目标隔离）

- 破解页字典来源新增「多字典计划」；计划模式下点「当前字典」卡直接打开轻量计划管理
  （上移 / 下移 / 移出、重置进度、改回单字典、清理本目标的计划）。
- 计划按 **Wi-Fi 目标**分文件存放（`plans/<targetKey>.plan.json`），换网络不串台；
  旧版单一 `dictplan.json` 自动迁移且不删原文件。
- 任务新增「来源」标记（是否由计划派生）：**计划只接管计划任务，普通单字典任务永不被
  计划终态阻塞**；终态计划会作废其残留任务，不会留下拦截后续任务的状态。
- 接力收尾：某本字典候选被全部过滤后，先收尾其恢复登记再结束，**不再把下一本闸死**。

#### 八、跨字典候选过滤与字典续命

- 计划级「真实候选交集」统计：按计划内实际候选与执行账本求交集，给出
  已证实错误 / 没跑出结果 / 将跳过 / 待执行；超出统计上限时显示「暂不可统计」，不编数字。
- 新增运行内身份冲突保护：同一轮候选里若两个不同口令撞到同一身份，一律不跳过。
- 新增字典续命（`Task.dictSha` + `DictResume`）：按**内容 SHA-256** 识别字典；
  内容相同（即使路径变了）可继承原 offset 并沿用原目标过滤记录；内容变化明确提示不继承。
- 落盘强化：`saveProgress` 改为写前日志（先落账本/已试集合，再推 offset）；
  `TriedSet` / `AttemptLedger` / `DictPlan` 的 save 统一走原子替换（**不再先删目标再改名**）。

#### 九、破解页 UI 收尾

- 移除破解页的 Wi-Fi 开关状态提示条（执行期为强制关联会短暂关开 Wi-Fi，查询落在该窗口
  会误报）。底层环境闸门与通道失败判定未改动；观测页的 Wi-Fi 检查保留。
- 多字典接力的结算卡按**真实计划状态**出文案：正在准备下一本 / 已暂停 / 被阻塞 / 已完成；
  下一本真正接管后自动收掉上一本的卡。单字典文案保持不变。
- 上述两项另配纯映射类 `PlanResultHint` 与 44 项状态映射测试。

#### 十、测试与验证边界（如实标注）

- 全量门禁 5663 项通过 / 0 失败 / 169 个测试类。
- 多字典暂停/续跑：**代码实现 + 自动化端到端测试**已覆盖（A/B/边界/过滤中暂停、
  续跑位置换算、快速暂停、终态清理）；**真机仅验证恢复路径**（PAUSED 计划启动后按原
  index 与 offset 继续），未在真实 AP 上逐位置暂停（受「不得改 Wi-Fi 配置」约束）。
- 字典续命：**代码实现 + 自动化测试**已覆盖（同内容继承 / 内容变化拒绝 / 换目标不继承 /
  越界归零）；真机仅确认 `dictSha` 正确落盘。
- 跨字典过滤：**代码实现 + 自动化测试 + 真机端到端**均已验证（A→B→C 逐本按目标账本跳过
  并正确接力至 DONE_MISS）。
- CandidateId 64 位身份：账本查找是精确匹配、无系统性误过滤；**真实 64 位哈希碰撞在数学上
  仍可能导致一次误跳**，概率约 2.7e-8 / 100 万条候选，本轮未做二次摘要加固。

## [1.9.39] - 2026-11-02

### 跨字典去重（候选执行历史） + 多字典自动连续执行

**一句话**：换字典不再重复跑同一批候选；一次可以排多本字典按顺序跑，命中立即停。

#### 一、跨字典去重（候选执行历史）
- 新增**候选执行历史**：只记「确实跑完」的候选与它的结论，**不参与永久排除**。
  默认档除了「已证实错误」一条都不跳 —— 行为与 1.9.38 完全一致，
  不存在「默认策略导致漏判」。
- 四类「没连上」**分开记**，不再混为一谈：网络级认证失败 / 终止原因不明 /
  超时 / 当时仍连着目标。界面按类分别计数。
- 「省时」档必须**显式开启**，开启前会显示：已证实错误 N 条、没跑出结果 M 条，
  以及「正确密码可能就在这 M 条里」的风险说明。
- 没跑完的候选（连接未结束 / 用户中断 / 通道故障）**任何档位都不跳过**。
- 同一候选多次执行采用**单调升级**：只有更强的证据能覆盖，
  弱证据不能把强结论降级。
- 「强制重跑」可绕过本次的历史过滤，**不删除、不改写**任何历史记录。

#### 二、多字典计划
- 字典页新增「多字典计划」：按顺序添加 / 移除 / 上下调序、自动跑下一本、
  跨字典去重档位、强制重跑、清空。
- **命中立即终止整个计划** —— 修复「第一本命中、第二本接着跑」
  （后者会把刚连上的正确配置再覆盖掉）。
- 通道异常 → 计划标记为**被阻塞**，不伪装成未命中。
- 没跑完 → 停在当前字典，绝不前进。
- 关闭「自动跑下一本」时行为与单字典模式一致。
- 字典身份用**完整内容 SHA-256**：改名 / 移动照旧沿用进度；
  内容被替换（哪怕等长改一行）则重新识别，不会拿旧进度套新内容。
- 每本字典有**自己的进度**，互不污染。

#### 三、持久化与故障恢复
- 计划、顺序、每本进度、当前下标、档位**全部写在一个文件里**，一次原子替换 ——
  不再存在「计划写了、队列没写」这类跨文件中间态。
- 计划文件损坏 / 版本不兼容 / 长度异常 → 一律当作空计划。
  **恢复失败宁可重跑，绝不静默跳过候选。**

#### 四、测试
- 新增 5 个测试类：候选执行历史（61）、跨字典去重接线（18）、
  计划状态机（52）、计划持久化与故障注入（40）、命中终止队列（17）。
- 全量门禁 **4329 通过 / 0 失败 / 158 测试类**（上一版 4141 / 153）。
- 新增测试全部驱动**真实生产方法**：`CrackService.filterCandidates` /
  `resumeIndexAfterFilter` / `queueStopsAfter` / `planOutcomeOf`、`DictPlan`、`AttemptLedger`。
  Android Service 的循环本身无法在桌面 JVM 启动，这部分**未在 JVM 验证**，
  需真机人工验收（命中终止、暂停恢复、连续执行）。


## [1.9.38] - 2026-11-02

### 收口：字号规范 + 日志两层 + 文案精简 + 状态视觉统一

主动审查整个破解页后的整体整改（不只修被指出的细节）。

- **字号规范 12 档**：全项目 115 处 setTextSize 里 49+ 处是裸数字、散成 15 种值。
  现在全部归入 AmberTheme 的 12 档语义字号（HERO…MICRO），裸数字为 0。
- **日志分两层**：普通视图给人读（未证实 · 第 23 条 · 0.1s），
  技术视图给排查用（attemptId / 候选哈希 / 归属来源）。
  两个版本同时保留，切「全部」即见，原始证据不丢。
- **文案精简**：说明全部收敛到 16 字以内（原 NETWORK_AUTH_FAIL 49 字折三行）。
- **状态三色 + 符号**：运行中 / 已暂停 / 准备中原共用一色，现按语义分开。
- **大字体不截断**：状态行允许折两行（1.3x 下不再切掉「进度已保留」）。

门禁 4131 -> **4141 通过 / 0 失败 / 153 测试类**。

---

## [1.9.37] - 2026-11-02

### 折叠箭头语义 + 空闲态不再摆占位

- **折叠箭头**：折叠 ▼ → **▶ 朝右**（里面还有内容），展开 **▼ 朝下**。
  上一版折叠态朝下，视觉上像「已经展开了」，方向被读反。
- **空闲态收紧**：没跑过时不再显示四列统计（全「—」）、速率/剩余（"待测/待估"）
  与右上角完成度「—」。没数据就不占位，卡片不再被撑出一大片留白。

门禁 **4126 通过 / 0 失败 / 152 测试类**。

---

## [1.9.36] - 2026-11-02

### 展开三角形 + 观测页提示条收敛（第二轮真机截图）

- **展开按钮**：32dp 圆钮 → 15sp 实心三角（▼/▲）。可点性改由触摸区保证
  （左右 padding 撑到 ~46dp），不再用视觉重量换点击面积。
- **观测页提示条**：三个各写各的写入点收敛为唯一决策点
  `refreshObserveNotice()`，每次渲染按**真实状态**重算 —— 权限／定位／WiFi
  开关任一恢复正常，提示自动消失，不再需要谁记得清。
- **破解中不再闪「WiFi 未连接」**：引擎切网时扫描结果时有时无，
  `onNotice` 现在只记录原因，且破解运行中一律不报「扫不到」
  （那是预期行为，不是故障）。

门禁 4117 → **4126 通过 / 0 失败 / 152 测试类**。

---

## [1.9.35] - 2026-11-02

### 日志窗可滚动 + 提示条不再残留 + 展开按钮重绘（真机截图驱动）

用户真机截图反馈的三件事，全部是真实缺陷。

#### ① 小窗里滚不动日志

折叠态 `setMaxLines(4) + ellipsize=END` 把 TextView 压成恰好 4 行高 ——
ScrollView 里没有可滚内容，手指白滑。现在高度只由容器决定
（132dp 折叠 / 320dp 展开），TextView 完整渲染、由 ScrollView 滚动，
切换折叠后自动回到底部。

#### ② 文字残留

同一根因的另一面：被裁掉的是**尾部**，小窗永远显示日志开头几行
（任务启动时的保活提示），判定结论一条看不到。

另外破解页那条「WiFi 未开启」来自**双父 bug**：`observeNotice` 被构造两次、
字段被后一个覆盖 —— 观测页提示条永不显示，Scanner 写的警告落到破解页，
且 WiFi 恢复后无人清除（就是用户看到的残留）。现拆成两个独立控件，
新增 `refreshConnectNotice()` 每次刷新都查真实 WiFi 状态，开着即隐藏。

#### ③ 展开按钮重绘

11.5sp 裸三角 → 32dp 圆形按钮（ACCENT 底、14sp 箭头、自带点击、无障碍描述）。

#### 测试

新增 `ConnectNoticeAndLogScrollTest`(23)。
门禁 4091 → **4117 通过 / 0 失败 / 152 测试类**。

---

## [1.9.34] - 2026-11-02

### 判定可靠性收口 + 破解页信息层级重构

判定内核不再改动语义；本轮修的是**表达一致性**与**运行控制可见性**。

#### P1b：「未证实」不再被说成「连接已终止」

用户实测：暂停后日志反复出现「连接已终止，但原因无法归因（不等于密码错误）」，
读起来像网络故障或密码错误。

真实路径：本机同网段还有已保存网络，错误密码发下去后系统几秒内**回连别的网**
→ `FailoverRule` 命中 → `FAILOVER / NOT_CONNECTED / AT1`，此时生命周期为
`TERMINATED` → 裁决 `TERMINATED_UNKNOWN`。**裁决正确，表达误导**。

- label「连接终止」→「未证实」
- 说明改为「本次没连上目标，但没有证据证明这条密码错了 —— 下次会重试」
- 判词 `=…终` → `=未证实` **并带判据来源**（failover / m1retry / wpalog）

#### 破解页第二轮

- **日志降噪**：相邻同 Verdict 合并成一行标 `×N`；同键说明只出现一次。
  原始证据全部保留（`streamLines` 全量、文件日志逐条）。
- **四列结论分布**：已执行 / 已证实错误 / 未确定 / 总数，运行时实时更新。
  新增 `UiCallback.onTally`，数字直接取引擎累计值，UI 不二次推断。
- **日志默认折叠**：160dp → 110dp（约 4 行），命中时自动展开。

#### 测试

新增 `P1bTerminatedWordingTest`(14)、`ResumeMatrixTest`(14)、
`VerdictPositionInvarianceTest`(18)、`EventDistortionTest`(22)、
`UiRefactorTest`(21)。
门禁 4000 → **4091 通过 / 0 失败 / 151 测试类**。

---

## [1.9.33] - 2026-11-02

### 判定链四条硬缺陷根治 + AT3 真机证据

本轮不改进攻能力，只修「判定正确性」。全部修复都先有可复现用例，再改代码。

#### D4 到期裁决并入唯一 Adjudicator

- **根因**：`tryOneShell` 在四种前置闸门失败时直接 `new Attempt(UNKNOWN)`，
  不经 Adjudicator；`AttemptState.Gate` 的 STALE_CONFIG / UNREADABLE /
  DISCONNECT_FAILED 在生产代码里**从未被构造**，规则 0 是死分支。
  同时 `classifyDeadline` 是并行的第二套判定，且函数末尾又叠一段
  「生命周期兜底」二次覆盖 verdict。
- **修复**：新增 `Adjudicator.gateBlocked()`（闸门失败唯一出口，拒绝 Gate.OK）；
  `classifyDeadline` 改为「输入翻译 → Adjudicator」；生命周期作为**入参**，
  删除二次覆盖。规则 9 按生命周期分派（ACTIVE→INCOMPLETE，
  其余→TIMEOUT）。

#### D2 运行序号基线落盘

- **根因**：runId 唯一性依赖 bootId；`boot_id` 读不到且两次进程落在同一毫秒时，
  旧 Attempt 的 attemptId 与新 Attempt 逐字节相同 → 证据串窗。
- **修复**：`runOrdinal` 从落盘基线续接（`Prefs.runOrdinalBase/bumpRunOrdinal`），
  跨进程单调，不再依赖 bootId 可读性与时钟精度。

#### D3 堵住「成功帧到达时 netId 未知」的假阳性通道

- **根因 a**：`targetNetId` 只在前 4 轮探测（≈80ms），而 netId 在
  connect 后 242~324ms 才出现 → 恒 -1 → SuccessRule 的冲突检查被**关闭**，
  系统回连旧的同名配置会被判 SUCCESS。
- **根因 b**：`currentOnTarget` 把「本条候选正在握手」误判成「旧连接残留」，
  慢 AP 的 ACTIVE 状态被报成 UNKNOWN 而不是 INCOMPLETE。
- **修复**：拿到 netId 之前每轮补探 + 成功帧来临时补探一次；
  `lastLifecycle == ACTIVE` 时不算 onTargetNow。

#### U3 全局判定表达唯一化

- TERMINATED_UNKNOWN 与 UNKNOWN 曾共用符号 `?` → 改为 `⊘`。
- `VerdictTally` 对 ERROR / TARGET_GONE 不再计入 executed（与 VerdictView 同口径）。
- `inconclusiveCount()` 补齐 NETWORK_AUTH_FAIL 与 inferred ——
  此前「无结论 N 条」漏掉这两类，结果卡会误说「这本字典里没有」。

#### AT3 真机证据（不可外推）

本机（OnePlus PJX110 / Android 15）实测：`TEMP-DISABLED id=` **恒为 0**，
Android netId 每次递增（1573/1574/1575）——**两个不同 ID 空间**。
因此 AT3 在本机不可达，失败结论稳定落在 `NETWORK_AUTH_FAIL`（不排除候选）。
详见 `doc/AT3-DEVICE-EVIDENCE.md`。

#### 测试

新增 6 个测试类：`DeadlineUnifiedTest`（96 格）、`GateReachesAdjudicatorTest`、
`D2IdentityLifecycleTest`、`D3DelayedEventTest`、`R12ExclusionResumeTest`、
`UiVerdictGlobalTest`、`AT3DeviceEvidenceTest`。
门禁从 3804 → **3920 通过 / 0 失败 / 140 测试类**。

---

## [1.9.32] - 2026-11-01

### 证据强度模型：失败结论分级，正确密码不再被一次误判永久锁死

一句话：**判定结论现在带「可信度」，只有 AP 直接否认才会永久排除候选。**

| 项目 | 现在的行为 |
|---|---|
| 证据分级 | 每条结论带 `DIRECT` / `INFERRED` / `NONE` 三级。`DIRECT` = 带归属的直接否认（wpa_supplicant 打出带本目标 SSID 的 WRONG_KEY 并伴随失败前导）；`INFERRED` = 间接推断（M1 重发、系统回连别的网、归属不明的认证失败广播）；`NONE` = 无结论 |
| 永久记录 | **只有 `DIRECT` 写入已试记录**。`INFERRED` 只在本轮内存里避免重复，不落盘 —— 一次推断失误不会再让正确密码在后续所有运行中被跳过 |
| M1 重发判据 | 补上「本条确实被执行过」前置，与其它三条失败判据对齐；系统后台用旧配置重试同一 AP 产生的 M1 不再算到本条头上 |
| 认证失败广播 | 增加**代际号**：每条候选发命令前自增，迟到的上一轮广播按代际丢弃，不再跨轮污染 |
| 广播归属 | 读不到 SSID 时**不再放行**（旧行为会把别的网络的失败算到目标头上），改为不采信 |
| 续跑游标 | 只有拿到可靠结论的候选才越过；超时/无结论的候选游标停在原地，下次重试（此前会被静默跳过） |
| 结论分布 | 任务记录里的「已证实失败 N 条 / 无结论 M 条」现在真正写入（此前恒为 0，「未命中」与「无结论」不可区分） |

### 测试

- 新增 `EvidenceGradeTest`（证据模型不变式 14 项）、`B3ResumeSkipTest`、`C1MissCountsTest`。
- `AuthCastTest` 增补代际校验与严格归属用例。
- 门禁 3284 项全部通过。

## [1.9.31] - 2026-11-01

### 已试记录：支持清空 + 忘记网络后自动提示重跑

- 字典页「本网络已试过 N 条」的判定基准说明里，新增「清空本网络已试记录」
  入口 —— 忘记 WiFi / 换密码后想从头重跑，一键清掉该网络的已试集合。
- 开始破解前自动检测：若目标已不在系统「已保存网络」列表（被 forget），
  但本网络仍有已试记录，弹窗询问是否清空并从头开始；不清空则按原记录续跑。
  目标仍在已保存列表时正常续跑、不打扰。
- 清空只删该目标的已试文件，不碰其他网络、不碰字典与破解历史；不静默清。
- 新增 deleteFile 的离线自测（删除存在文件 / 幂等 / null）。

## [1.9.30] - 2026-11-01

### 判定：握手窗口从命令发出起算 + 认证失败广播按轮隔离

- 单条候选的观察窗口从「连接命令真正发出」开始计时，前置清理
  （删旧配置、回读确认、断开旧连接）不再占用握手时间。连续多次
  错误尝试后目标进入关联退避、前置清理变慢时，正确密码仍有完整
  时限完成 4-Way Handshake。
- 每条候选发送连接命令前清空上一轮的「认证失败」广播残留。广播
  异步投递时，上一轮错误密码的失败广播不会落到下一轮正确密码头上，
  每条候选只认自己窗口内新到的失败广播。
- 新增 clear() 的离线自测（残留置位 → 清零 → 旧失败不再触发早退）。

## [1.9.29] - 2026-10-31

### 判定：wrong_key 日志判据补上归属（修复「正确密码被判错」）

- 原判据只比较 SSID 字符串：`sawWrongKeyFor(slice, ssid)`。
  系统后台用旧配置重试同一网络并失败时，也会打出
  `CTRL-EVENT-SSID-TEMP-DISABLED ssid="目标" reason=WRONG_KEY`，
  于是被算到**本条候选**头上，把正确密码判成 AUTH_FAIL。
- 新增 `sawWrongKeyForAttempt(slice, ssid, bssid)`：要求切片里**同时**出现
  ① 本 SSID 的 `Trying to associate`（证明本次确实发起过）
  ② 本次连接的失败前导（`4-Way Handshake failed` 或 `RX message 1`）
  才采信那条 TEMP-DISABLED。后台重试的 associate/handshake 行落在标记之前、
  已被切片切掉，因此不再满足条件。
- 顺带解析 `TEMP-DISABLED` 行自带的 `auth_failures=N`（`LogEvent.authFailures`），
  供后续归属分析使用。
- **未改动**：`SuccessRule`、`classifyDeadline`、SUCCESS/UNKNOWN 语义、
  Attempt 生命周期、候选排序、已试记录（TriedSet）。

## [1.9.28] - 2026-10-27

### 恢复链根因修复（真实事故：一条失败记录把整个应用锁死）

- 配置恢复与连接观察**彻底分开**：成败只看「原配置是否写回并被独立回读确认」，
  目标不在覆盖范围内 / 当前连着别的网 / 观察超时，只作为观察值记录，
  不再把恢复判成失败（旧行为会把每一次“不在范围内”的收尾都变成永久失败记录）。
- 解除永久阻塞：恢复记录按 taskId 分槽，判据收窄为「同一目标 + 仍有未解决风险」；
  别人的失败记录不再一票否决新任务。真正会拦的只剩：同目标未解决、
  记录文件损坏或版本不认识、待处理记录堆积到上限（6 条）。
- 生命周期明确化：`ARMED → RESTORED / KEPT / RESOLVED / FAILED / ARCHIVED`。
  自动重试有冷却（10 分钟）与上限（3 次），到顶写 `ARCHIVED` 终态并保留原因；
  1.9.27 及以前的失败记录自动迁移，最多再自动尝试 1 次。
- 破解页新增「恢复状态」区：目标 / BSSID / 任务 ID / 阶段 / 失败原因 /
  最近尝试 / 剩余重试，加「重试恢复」「清理记录」「查看详情」。
  清理前先做只读安全检查并备份 `restore.json`，文案写清
  **清理记录 ≠ 恢复原 Wi-Fi 配置**。
- 被闸门挡住时给出可读原因与下一步（不再只显示内部错误码），
  任务仍保持可续跑、进度不丢。
- 恢复状态卡与结算卡的操作按钮统一为等宽单行排列（此前最右侧按钮会被挤成两行、
  高度与另外两个不一致）。
- journal 的读改写加进程内锁：并发写记录不再互相覆盖。

### 测试

- 新增 `RestoreStateMachineTest`（86 项）。
- 恢复相关旧用例按新语义更新（连接观察不再决定成败）。
- 全量门禁 2891 通过 / 0 失败。

## [1.9.27] - 2026-10-26

### WPS 目标

- 目标行新增「已知可打（Pixie）」标记：比对 OneShot 维护的 vulnwsc 名单（按需下载约 3.5 KB，不打包进 APK）。
- 按设备自报的 WPS 设备名匹配；型号在名单但固件版本不同时标「可打?」并注明版本不同。
- 名单里写明的默认 PIN 会一起带出来（如 Tenda 123456）。
- 裸泛称设备名（Wireless Router / Wireless Access Point / ADSL Router 等）不再算命中 ——
  这类名字会被长条目反向包含，实测 6/6 全是误标。
- WPS 页新增通道诊断：读不到设备名与能力时直接说明是系统策略拦了回包，不再静默显示「能力未知」。

### 说明

- 部分系统（实测 ColorOS 15 / Android 15）的 SELinux 不允许 supplicant 向 root 域回包，
  需要一条放行规则才能读到 WPS 能力与设备名；见 README「WPS 通道」。

## [1.9.26] - 2026-10-26

### 内置字典

- 精简为 7 份；删除 16.8 万条英文词典、48 万条「字母+生日」静态表、TOP447（被 TOP4800 覆盖）。
- 新增 SecLists 的 WPA TOP 62 / TOP 4800（MIT 授权）。
- 内置资产 7.9 MB → 747 KB；APK 2.62 MB → 1.22 MB。
- 释放内置字典时按内容哈希清理旧版残留，用户修改过的文件不删。

### 字典管理

- 新增按本机命中率排序（默认），每本显示「历史命中 57/73 · 平均 2 条中一次」；
  统计只读历史前 8 列，不解密口令。
- 字典页改为紧凑行高、状态前置，支持全部 / 跑过 / 未跑筛选与大小 / 名称 / 最近 / 命中率排序。
- 「临时产物」默认折叠，可一键清理；同一目标仅保留最新一份，队列中引用的不删。

### 候选生成

- 删除无据可依的候选族：`130123456`（手机段拼假尾号）、`family2018`（词×年份）、
  `tplink@2026`（词+符号+年份）、写死的 wifi/wlan 后缀、夹心数字与碎片拼接。
  判据为作者本机 18 个目标、107 次真实命中中均未出现。
- 新增 8 位数字结构族：重复、阶梯、键盘图形、镜像、AB 交替。
- 生日候选改为按需生成，选择日期区间，界面先报预估条数与耗时。
- 内置生成器 1771 条 → 336 条。

### 观测页

- 雷达方位角改为信道：上半圆 2.4G 的 14 条信道，下半圆 5G 的 4 个 UNII 组；半径表示信号强度。
- 新增图例与五项统计：2.4G 台数、5G 台数、最挤信道、未加密台数、最强信号。
- 状态行显示「刚刚更新 / 最后更新 N 秒前」，结果变化时追加「新增 X 台 · 消失 Y 台」。
- 刷新加入过渡：新增淡入、消失淡出、位置缓动。
- 同一扇区同档位点位过多时显示 `xN` 聚合标记。

### 判定与稳定性

- 修复任务结束后仍显示「运行中」。
- 修复结果卡空指针。
- 修复收尾阶段卡住（工作线程访问 View）。
- 修复连续收尾时序、裸失败词误判。
- 统一结束态用词：运行中「正在尝试」，结束后「最后尝试」。
- 任务结束后显示结算卡：按结论分类，附本机累计数据与后续操作入口。

### 其他

- 历史记录页不再逐条解密，打开更快。
- 日志默认显示全部级别。
- 修复「?」图标不可见、点击卡顿、线索清空无效、字典合并入口不可用。

## [1.9.25] - 2026-10-24

> ### 判定链加固：失败必须有证据，每条结论可追溯
>
> 一句话：**不再把「没看到证据」当成「密码错了」**，并且每条结论都能对回是哪一次尝试。

### 判定更严

| 项目 | 现在的行为 |
|---|---|
| 未真正执行的候选 | 记为「未尝试」，**不再算作密码错**（命令被系统静默丢弃时） |
| 等满时限、没有任何失败证据 | 记为「超时（无结论）」，与「已证实密码错」严格分开 |
| 日志窗口 | 每条候选只采信**自己窗口内**的日志；起点标记之前的旧日志一律不计 |
| 静默 | 不再单独作为失败依据；失败只由可观察证据给出（AP 重发握手第 1 帧等） |
| 重复日志 | 同一时间戳的重复行不再被当成"AP 重发"，避免误判 |

### 成功判定

- 仍只认一种证据：4-Way Handshake 完成（SSID/状态/IP 同源于同一行输出）。
- 新增归属冲突检查：当本次尝试与状态两侧都拿到有效 netId 且不一致时，结果降级为
  「未确认」——**既不算成功，也不算密码错**。

### 可追溯与恢复

- 每次运行有独立运行标识，每条候选有尝试标识，逐条结果与命中记录都会带上它，
  事后可以精确回答「这条结论出自哪一次尝试」。
- 进程被中断后不再留下"永远进行中"的任务：状态归一为可续跑，并标注"上一轮被中断"；
  续跑使用**新的运行标识**，不继承上一轮的实时证据。

### 打包

- 发行包不再包含测试类与工具类（此前会被编入 APK）。

### 全局界面统一：WPAForge Obsidian Amber

一句话：**整个应用（含系统弹窗）用同一套设计系统**，配色只有一处出处，功能与数据层零改动。

| 项目 | 现在的行为 |
|---|---|
| 配色出处 | Java 侧 `ui/AmberTheme` 是唯一来源；各页不再出现 `Color.parseColor("#…")` 字面量 |
| 系统界面 | 新增 `res/values/{colors,styles}.xml`：`WPFTheme` + `WPFDialog` —— 系统 AlertDialog、状态栏/导航栏、窗口启动底色也走琥珀 + 近黑（此前是平台默认深灰 + 青色强调，和页面明显两张皮） |
| 三层表面 | 页面 `#101014` / 卡片 `#1B1B22` / 凹陷 `#14141A`，语义暗底（琥珀 / 成功 / 危险 / 等待）各自只有一个值 |
| 按钮语义 | 主操作 / 次操作 / 中性 / 危险四档一次定义（`AmberTheme.action`），危险操作统一为「暗底 + 红字 + 极淡红描边」，不再是实心红 |
| 圆角档位 | 卡片 16 / 胶囊 12 / 按钮 24 —— 改前散落着 10/12/14/16/18/20/22/24/26/30 十种取值 |
| 对话框 | 自定义弹窗（NetDialog）与系统弹窗统一底色、圆角、按钮语义与顺序；内容区可滚、按钮固定（编辑长文本时不再够不到保存） |
| 覆盖范围 | 破解 / 观测 / 审计 / WPS / 设置 / 字典管理 / 关于 / 局域网探测，以及弹窗、空状态、异常提示 |

破解页只修真实存在的细节：空状态与暂停状态文案分开、统计未就绪显示「—」而不是编一个 0、
按钮按真实可用性置灰、长网络名与长日志截断/滚动、底部控制栏避开系统手势区。

### 页面级重排（看得见的那一半）

上一版把配色收敛到一处，但页面布局没动 —— 观感上几乎没变化。这一版真正重排：

| 页面 | 现在的样子 |
|---|---|
| 观测页 | 雷达进卡片；信号分布 / 信道占用各自成卡；信道建议卡标题与正文分开；筛选片**有选中态**（实心琥珀）；网络列表改成卡片行 —— 左侧信号色条、等宽 dBm、安全类型胶囊、名称加大；空状态用统一空块 |
| 审计页 | 字典 / 强度检查 / 离线校验各自成卡（一整块内容，不再是散装控件）；日志区保留终端等宽字形并给出空状态引导 |
| WPS 页 | 目标 / 策略 / 进度三张卡；运行中与禁用态沿用既有逻辑 |
| 全局 | 页面底更深（`#0B0B0F`）、卡片带一条极低对比描边（分组才有边界感）、行高与内边距统一；弹窗面板与局域网探测的终端区同族描边 |

### 设置页重排 + 观测页视觉重做（第二轮反馈）

| 位置 | 现在的样子 |
|---|---|
| 设置页 | 改成「琥珀小节标题 + **一组一张卡** + 卡内行与分隔线」；所有操作行是**扁平行**（左标题 + 右 ›），不再是一页十几个大胶囊按钮。执行通道 / 语言 / 权限 / 保活 / 诊断 / 应用锁 / 连接选项 / 破解设置 / 工具 / 使用边界 / 版本各成一组；设置键、默认值、点击回调与确认条件逐字未改 |
| 雷达 | **一 AP 一点**（不再抽样）；**越强越靠里、越大越亮**（新档位色 `AmberTheme.signalColor`）；每点带独立相位，持续轻微跳动（扫描停了也还在跳）；方位角按黄金角铺开，几十台也不叠成一坨；未加密的点描一圈红边 |
| 信号分布 | 单调柱状图（只有形状、没有名字）换成「**五档统计** + 最强 10 台**横向条**（名字 + 强度条 + dBm）」；条色与雷达上的点同源，同一个网络两处一个颜色；其余网络在下方「发现网络」逐行列出。已无调用者的 `ui/SignalBars` 删除 |

### 雷达重做（第二次反馈）：从「一团黄球」到极坐标刻度盘

用户原话：扫描雷达的表现很怪异、点的跳动方式不符合软件美学。逐条对症：

| 上一版的毛病 | 现在的做法 |
|---|---|
| 点全挤在圆心 —— 半径按 `1-(rssi+100)/70` 连续映射，而实测网络集中在 -40~-70dBm，算出来全被夹到内圈下限，外圈完全空着 | **五道信号环就是刻度**（≥-50 / -60 / -70 / -80 / ≤-90 dBm，越强越靠里），每点落在自己档位那道环上，环上标出 dBm ——「越强越靠里」从此**可读**，不只是好看 |
| 光晕叠成一片黄雾（每个强点画 2.1 倍半径的半透明大圆） | 只有最强档加一层很淡的光晕（1.9 倍半径 / alpha≈0.24） |
| 点各自按相位做正弦抖动，像抽筋 | **不抖**：位置固定，直径按档位 3.0→5.4dp。唯一的「活」是扫描余辉 —— 被光束扫过的点最亮，随后按角度差缓慢回落 |
| 扫描结束后指针冻在半空，像坏掉的表现针 | 不转的时候**不画指针**，也不再后台出帧（省电），就是一张干净的刻度盘 |
| 同档多点会重叠 | 同一道环内的点沿圆周**均匀铺开**；每档再整体偏转 26°，避免不同环上的点排成同一根辐条 |

另外，「信号分布」的横向条改成**按档位取长**（5 档固定比例）：实测环境里大多数 AP 都在
-40~-60dBm，连续比例会让所有条看起来一样长。

### 稠密雷达 + 列表行不截断 + 审计页重做（第三次反馈）

| 问题 | 现在的做法 |
|---|---|
| **WiFi 很多会不会很糊** | 单环容量按「环周长 ÷ 点直径 ÷ 间隔」实时计算；同档超过容量就**自动拆子环**（最多 3 道，围绕该档环错开），点径再按层内点数收缩。当前尺寸下单环约 38 台不重叠，三环合计 ~110 台同档 AP 仍不粘连。刻度字加了一块与卡片同色的底 —— 点再多也不会把 dBm 刻度糊掉 |
| **列表条目显示不全**（"WP…"） | 上一版把地址、WPS、厂商、距离挤在一行再 ellipsize，长名字必然被切。现在拆成三层：名称（可截断）/ 地址行（MAC · ch · 频段）/ 信息行（带宽代际 · WPS · 厂商 · ≈距离，**允许折行**）；右侧指标区固定 76dp，左边永远不会被挤窄。字段一个没少 |
| **审计页不够"软件美学"** | 字典入口改成**行式**（与设置页同一套行 + 箭头）；强度检查把输入框与「评估」按钮放**同一行**，结论**就地显示**（与写进日志的那条同源同文案）；离线校验改成「说明块 + 一行入口」；日志区改成**终端卡**（等宽 + 下沉底 + 标题 + 空状态）。回调、字典来源与判定语义未改 |

### 雷达收敛 + 侦察入口行式 + WPS 重做 + 当前候选动效（第四次反馈）

| 位置 | 现在的样子 |
|---|---|
| 雷达 | 最内环 0.40 → 0.51（原来最强档的点与刻度字都挤在中心大数字旁）；刻度改成**纵轴刻度尺**；去掉会被看成"糊"的大光晕，最强档改成**一圈细亮环**；档位色重调（最亮那档由接近白的浅黄改成饱和琥珀） |
| 网络侦察 | 占满屏宽的大胶囊按钮 → **卡片行**（标题 + 副标题 + ›），与设置页/审计页同一套行结构 |
| WPS 页 | 扫描状态由居中大转圈改成**一条细进度线 + 阶段文字行**；目标列表由"塞四行居中文字的大按钮"改成**行卡**（名称 / BSSID · 频率 / 能力与体检 / 右侧 dBm + 状态胶囊）；扫描结论写进状态行，「目标」行只表示当前选中项 |
| 破解页当前候选 | 新增 `ui/CandidateRoll`：新候选从下方**顶上来**、旧的向上**淡出消散**（约 260ms），长跑不再只是"高亮一次"；系统关闭动画时自动退化为直接替换 |

### 修复：后台跑一会儿 / 暂停继续后，「目标」「字典」显示丢失

**现象**：后台跑一阵再回前台（或暂停后继续），破解页顶上的两张卡变成
「未选择目标 / 未选择字典」，而任务其实正在跑。

**根因**：这两个值只存在 Activity 的内存字段里。系统在后台回收 Activity、用户再回来时
Activity 是新建的 —— 字段为空。也就是**显示没有单一权威**：真正的权威（服务内存 + 持久化队列）
一直完好，只有界面自己忘了。

**方案：权威 + 派生显示**（判定、入队、续跑逻辑一行未改）

| 层次 | 做法 |
|---|---|
| 权威 | 正在运行的服务（内存）> 任务队列（持久化 `queue.json`） |
| 目标 | 缺失时用 `task.toNetRecord()` 从任务还原（任务里持久化了 SSID / BSSID / 信号 / 频率 / 加密类型） |
| 字典 | 优先直接采用**服务正在使用的**那份候选列表（同源、零成本）；服务不在时先用任务里的名称与条数显示，再**后台**按 `dictPath` 读盘补齐列表 |
| 覆盖规则 | **只在缺失时重建** —— 用户本次已选好的目标/字典绝不被动过 |
| 挂载点 | 服务绑定成功 / 队列变化回调 / 回前台 / 队列从盘重读（幂等，可重复调用） |
| 条数显示 | 不再依赖列表是否已载入（`dictCount()`），所以后台读盘期间也不会退回「未选择字典」 |

### 修复：「每条约 X 秒 / 条每分 / 剩余时间」口径不对（显示 5.2 秒，实际 2.2 秒）

**现象**：顶部显示「本次每条约 5.2 秒」、进度显示「11 条/分 · 剩 7 小时」，而当场实际每条约 2.2 秒。

**排查结论**：判定链没问题。真实逐条耗时本来就在 **2.1~5.7 秒**之间摆动 ——
走「系统广播认证失败」这条快速判据的批次约 2 秒/条，落到「观察窗口结束、无结论」（TIMEOUT）
的批次要等满窗口，均值能到 5 秒以上（应用自己的运行日志里，四段"近 20 条"汇总分别是
4950 / 5721 / 2129 / 4434 / 2208 ms）。而界面用的是**整轮平均**，被开头的慢批次一直拖着。

**修法（只改口径，判定/入队/续跑一行未改）**：

| 项 | 现在 |
|---|---|
| 新增 `audit/RateWindow` | 定长滑窗（默认最近 20 条）：未满窗就用已有样本，满窗淘汰最旧，非正耗时（中断/回退）不计入 |
| 顶部「每条约」 | 用滑窗均值，并在界面上写明口径：「本次每条约 X 秒（近 20 条）」 |
| 进度「条/分」与「剩余」 | 同一滑窗口径（窗口空时才退回整轮平均） |
| 整轮平均 | 保留：任务结束的汇总与下一次开始前的预估仍用它 |

### 显示打磨：「Root 通道」那行不再被截断 / ETA 超过一天说天数 / 小数按量级给精度

| 项 | 现在 |
|---|---|
| 「Root 通道 · …」那行 | 短标签 + 短单位：`Root 通道 · 3.8 秒/条 · 近 20 条`（未运行时 `Root 通道 · 上次 4.4 秒/条`），并**允许折两行** —— 原来 singleLine + ellipsize，窄屏必然被切成「（近 20…」 |
| 剩余时间 | 超过 24 小时改说天数：`剩 211 小时 36 分` → `剩 8 天 19 小时`（二十万条字典的 ETA 就是这个量级） |
| 进度百分比 | 按量级给精度：<0.1% 三位小数（`1/200000` → `0.001%`）、<1% 两位、其余一位。原来一律一位小数，跑前几千条会**一直**显示 `0.0%`，看着像卡死 |

### 修复（最终审计发现）：「未命中」与「无结论」必须分开

**缺陷**：任务结束一律写 `DONE_MISS` + 日志「任务完成，未命中（试了 N 条）」。
但一轮里如果大量条目是 `TIMEOUT`/`UNKNOWN`（**没拿到任何证据**），这句话就把"证据不足"
说成了"已证实密码不在字典里" —— 未知状态被升级成确定性结论。

**修法（判定链一行未改，纯记账 + 展示）**：

| 层 | 做法 |
|---|---|
| 记账 | 新增 `audit/VerdictTally`（纯逻辑）：分别统计 AUTH_FAIL（已证实失败）/ TIMEOUT+UNKNOWN（无结论）/ 执行数；SUCCESS 与 ABORTED 不计入；`missProven()` 只在**零无结论**时为真 |
| 日志 | 收尾如实打一行「本轮结论分布：已证实失败 X 条 · 无结论 Y 条（共执行 Z 条）」 |
| 任务 | `TaskQueue.Task` 新增 additive 字段 `missConfirmedFail` / `missInconclusive`（旧数据缺字段 → optInt 默认 0，不猜） |
| 收尾文案 | Y>0 →「任务完成：未命中，但其中 Y 条无结论（未能证实密码错；建议核对环境后重跑）」；Y=0 →「未命中（均有失败证据）」 |
| 界面 | 未命中且 Y>0：徽章换警示色，卡片正文补一行说明 —— 不再把"无结论"显示成"已证实未命中" |

### 重做「本机已存 WiFi」列表（口令完整可见）

**问题**：条目是弹窗的一行文本，而 `addItem` 会强制单行 + MIDDLE 省略号 ——
`fast_2345abcdef` 显示成 `fast_...2345`，这页最该看清的东西正好被省略掉了。

| 项 | 现在 |
|---|---|
| 每行 | 一张卡：SSID（可截断）+ **强度胶囊**（极弱/偏弱/一般/尚可 + 分数，四档配色）；口令**独占一行、等宽、最多折三行、绝不省略**；小字给出「长度 · 安全类型 · 点这一行复制口令」 |
| 交互 | **点整行复制口令**（写系统剪贴板 + Toast）；开放网络不挂点击，直接标注「（开放网络，无口令）」 |
| 过滤 | 顶部三枚胶囊：全部 / 弱口令 ≥50 / 开放网络（带计数）—— 只重建列表，**不重新读盘、不改评分** |

**未动**：`audit/SavedWifiReader`（读取/解析/评分口径）零 diff；root 校验、统计回填与观测页入口保持原样。

### 换新图标（开锁 + wifi）

- 用你给的那张 1024² 整图直出全部图标资源：`ic_launcher` / `ic_launcher_round` 就是整图缩放；
  自适应图标的 `foreground` 取同一位置的图形、`background` 为纯底色
  （底色 `#151719`、图形 `#FFC928`，均取自原图实测）——**不重画、不描轮廓**，所以没有锯齿。
- 五档密度全部重出（mdpi 108/48 → xxxhdpi 432/192）；`mipmap-anydpi-v26` 的 XML 只更新了注释。
- 与源码包内 mipmap 逐像素核对：不透明 / 半透明像素 RGB 完全一致。

**不改功能边界**：网络命令、判定算法、恢复机制、加密与迁移、设置键与数据格式全部零改动
（本次提交的业务层 diff 为空）。验收：`CrackPageLayoutTest` 48 项结构回归 +
`ThemeConsistencyTest` 52 项（配色单出处、Java 常量与资源同值、主题已接上、原有接线未被带走）。

### 配置恢复：跑完之后不再把你的网络留在错的口令上（命中就留下）

引擎为了保证归因，会先删掉目标的已保存配置再用候选口令加回来。于是任务结束时
系统里保存的是**最后一条候选的口令** —— 命中时恰好正确，未命中/暂停/取消时就是错的，
而你原来的配置已经被删掉。这一版把这件事收干净：

| 项目 | 现在的行为 |
|---|---|
| 破坏性动作之前 | 先登记目标原始配置（netId + 原口令），原口令用 Android Keystore（AES-256-GCM）加密后落盘 |
| 拿不到可靠快照 | **不进入任何破坏性操作**（fail closed）；任务保持「已暂停」，进度不丢，并给出原因码 |
| 盘上还有别的任务未完成的恢复 | 拦住，先把它处理掉 —— 避免拿旧记录去恢复**另一个目标** |
| 收尾（未命中 / 暂停 / 取消 / 异常） | 删掉候选残留 → 用原口令重建 → **读回验证** |
| 收尾（**命中**） | **保留**系统里那条配置 —— 它就是刚验证出来的正确口令：手机会保持连着、
  以后自动重连；只做一次「回读确认配置在列表里」，**一步删除都不做** |
| 保留判不出来（回读不到目标配置） | **自动退回**上面那套标准恢复，不留「既没保留也没清理」的中间态 |
| 命中保留也要结清登记 | 写终态 `KEPT` 并清掉恢复记录 —— 否则下次启动的补做会把刚留下的正确配置删掉 |
| 恢复成功判据 | 只有「目标是它 + 握手完成 + 有 IP」才算成功；`connect-network` 是哑命令，没有回执 |
| 恢复失败 | 记录转为失败态并**留在盘上**（可被下次启动重试），日志如实报出，**不伪报成功** |
| 进程被杀 / 系统强停 | 记录停在「已登记」，下次应用或服务启动时**自动补做**（异步、单飞、串行） |

### 日志窗口：不再清空全局日志缓冲

原来每条候选前都 `logcat -c` —— 这是个**全局副作用**（把整机其它组件的缓冲一起清掉，
你随后想抓任何现场都没了），而且清空是否成功从未被校验。这一版改为：

- **时间锚点**：`logcat -d -t '<MM-DD HH:MM:SS.mmm>'`，只读该时刻之后的行；
- **起点标记**：每条候选写入自己的 `WPF_PROBE|attempt=<id>`，切片必须从本条标记之后开始；
- **退出码哨兵**：`{ logcat … 2>&1; echo "__WP_LC_RC=$?"; } | grep … ; echo "__WP_LC_GREP=$?"`
  —— 把「上游 logcat 失败」「窗口内确实没有日志」「grep 自身失败」「命令没跑成」
  四种情况**分开**判定，不再靠「输出是不是空的」猜。

### 口令不再明文落盘

- `history.csv` 第 9 列改为**脱敏标签**，第 10 列为**密文**；`queue.json` 的 `hit` 字段固定写空，
  另存 `hitTag` / `hitSeal`。
- 旧数据在启动时**先备份（`*.plain.bak`）再重写**，读写路径同时兼容新旧两种格式；不删除任何记录。
- 加密通道不可用时**不落任何秘密**（宁可重启后看不到口令，也不写明文）。
- 导出功能（用户主动触发）仍输出明文，这是设计内的显式出口。

### 清理无调用者的危险死代码

- 删除引擎里已无调用者的「断开重连式复验」（`verifyHit` 及其返回类型）—— 它内含
  一条写死 netId 的删配置命令、一次直接断开连接、一次按 SSID 删配置的调用；
  一旦被接回去就会与收尾恢复互相拆台。
- `RootProber` 里那套**未加固的**判定链（自带 `AUTH_FAIL`/`TIMEOUT`、每条候选前删配置）
  同样无调用者，一并删除（571 行 → 175 行，只保留环境自检与同步执行）。
- `ShellChannel.forgetTarget` 降级为**弃用空实现**，删配置只保留一处入口。

### 兼容性

- 无需清除应用数据；旧格式（明文）的 `history.csv` / `queue.json` 会在启动时自动迁移并保留备份。
- 版本号未变（1.9.25 / 95）；与上一版判定链逻辑保持兼容，测试断言只做等价改写，未放宽。

### 已验证 / 已知限制

- 自动化：**2243 项全部通过**（含「命中保留」63 项：步骤计划 / 判据 / 记录终态 /
  源码接线守卫 / shell 层假壳实测「保留路径一次 `forget-network` 都没发」）。
- 真机已验证：日志时间锚点四态可分（正常 / 空 / 上游失败 / grep 失败）、
  `SecretBox` 加解密往返自检通过、配置恢复的「无需还原」与「原口令拿不到」两条分支
  （冷启动补做 A/B 两例）、图标资源与源码包逐像素一致。
- 仍**未在真机验证**：恢复里「用原口令重建」这一条分支（需要真正改到目标配置）；
  「记录在盘上 + 进程不在 → 下次启动补做」已覆盖，但恢复**执行途中**进程被杀未验证。
- 已知限制：WPS 功能路径不在本恢复机制覆盖范围内；
  设置页的「连接自测」会临时替换目标配置（结束自动还原，开跑前记不下原配置就不跑）。

---

## [1.9.24] - 2026-10-23

> ### 精简 + 破解页重做：只保留 Root 通道，界面按「一眼三问」重排
>
> 更少的依赖 · 更少的失败路径 · 更清楚的预期
>
> ⚠️ 运行环境：需要 Root（Android 8.0+）

### 🧹 移除

从代码到清单、从依赖到界面，Shizuku 与免 Root 两条通道**已彻底删除**：

- 删掉 `ShizukuRunner`、`SafeShizukuProvider`、`SpecifierProber`、`SuggestionProber`、
  `ConnectionProber` 五个类，以及随包附带的三个 Shizuku jar —— **本应用不再依赖任何第三方库**
- AndroidManifest 里的 Shizuku 权限、包可见性声明、V3 协议 meta-data 与 Provider 全部撤掉
- 界面残留一并清干净：失败弹窗里的模式切换入口、设置页的授权引导、队列行的模式标签
- 队列里老任务存过的旧模式值（1=免 Root / 2=Shizuku）一律按 Root 处理 ——
  不会因为一个历史值落到一条已经不存在的通道上

### 📋 为什么

- Shizuku 通道每次关联都要借一次 binder；免 Root 通道（`WifiNetworkSpecifier`）每条候选
  都要弹一次系统确认框 —— 两者都**撑不起逐条字典遍历**，实测无法作为可用的破解通道
- 留着它们的代价是真实的：探测逻辑、模式分支、第三方依赖、清单声明，
  以及「明明选了却跑不动」的困惑

### 🎛 界面：破解页按「一眼三问」重排

同一页里，重要信息和调试信息以前是平等的 —— 这次重排只回答三件事：
**跑到哪了 / 还要多久 / 刚才在试什么。**

- **进度只说一遍。** 原来「运行中 2 / 13255」「整个字典 0.0%」「已试 2 / 13255」
  三块在表达同一件事。现在只留一条进度，加一行「剩 2 小时 09 分」
  （提为主视觉，18sp）和一行「已试 1,204 / 13,255 · 5.4 条/分」。
  速度也改成**条/分** —— 单条 2~6 秒时，「0.2 条/秒」看着像没在动。
- **「正在试」独立成区。** 口令原来挤在进度条脚下的小字里、连标签都没有；
  现在是等宽大字，上面还留着刚试过的两条 —— 一眼能看出它在推进。
- **日志分级。** 新增「关键 / 全部」两个视图：**启动自检**（保活、目标派生、引擎模式……）、
  耗时汇总与监听器诊断归入明细、默认不显示；**里程碑**（开始 / 命中 / 暂停 / 停止 / 续跑）、
  **逐条候选结果**（它是「正在干活」的运行态脉动）与失败原因默认可见。切视图时从全量重建，
  不丢行，行数显示成「12 / 59」。
- **命中卡片。** 命中是产品的巅峰时刻，以前只是日志里的一行绿字。
  现在是一块卡：口令等宽大字、一键复制、证据与位置（第 3,204 / 13,255 条 · 712ms）。
- 顶栏压缩约 20dp，纵向空间让给主区。

### 🔐 日志脱敏

日志、通知栏与导出内容**不再出现明文口令**：候选一律以
`#<sha256 前 6 位>(len=N)` 呈现，并保留**顺序号**（形如 `#11 #29ff2d(len=9)`）——
顺序号是非敏感信息，排查时能对回字典，明文零输出。

- 覆盖范围：逐条候选结果、未命中时的「最近判定」尾巴、通知栏进度、导出日志、异常/调试输出
- 边界说明：6 位十六进制标签对**单字符**口令不保证不含该字符（哈希可能偶然含它）；
  判定链本身拒绝长度 <8 的口令，该边界在实际路径上不可达，已在测试里写明
- 命中卡片 / 正在试 / 破解记录属于**结果展示**（只出现在本机屏幕），保持明文

### 📋 兼容性与升级

- **运行环境：需要 Root（Magisk / KernelSU 等）**，判定依赖 `su + cmd wifi`
- 覆盖安装即可，签名与配置保持一致，**已保存的目标与破解进度完整保留**
- 系统要求：Android 8.0 及以上（minSdk 26）

回归测试 1151 用例，全部通过。

## [1.9.23] - 2026-10-23

> ### 重磅更新：全新常驻执行通道，单条提速 2.1 倍
>
> 破解速度整体提升 2.1 倍 · 暂停真正生效 · 队列不再可能被清空
>
> ⚠️ 运行环境：需要 Root（Android 8.0+）

### 🚀 重磅更新

本次采用全新的**常驻执行通道（Persistent Exec Channel）**，替换沿用多代的
「一条命令一次进程」模型：任务期间复用单一执行会话，配合序号帧校验，
确保每条命令的输出严格对应本条请求。

结果是 —— 同样的字典、同样的判定标准，时间几乎砍半。

### ⚡ 性能：单条从 4.9 秒降至 2.4 秒（2.1×）

| 环节 | 优化前 | 优化后 |
| --- | --- | --- |
| 单次执行通道开销 | 137 ms | 20 ms |
| 每轮日志读取量 | 33 KB | 0.6 KB（↓98%） |
| 删配置后的固定等待 | 300 ms | 150 ms |

- **全新常驻执行通道**：任务期间复用同一执行会话，消除逐条创建进程的固定开销。
- **日志采集侧预过滤**：只保留判定真正需要的信号，读取量下降 98%。
- **自适应时序调度**：去除多处固定等待，按实际响应推进。
- 实测总耗时：一本 3336 条的字典，从约 4.5 小时降至约 2.2 小时。

### 🛠 稳定性修复

- **修复「暂停」不生效**：Root 模式下点击暂停，界面显示已暂停、后台却仍在继续跑。
  现已从执行层彻底停止，进度即时落盘。
- **修复续跑请求丢失**：暂停瞬间再次点击「继续」，请求可能被吞掉、无法恢复。
  现已保证最后一次操作生效。
- **修复候选漏检**：中断发生在某条候选执行中途时，该条不再被误记为「已测试」，
  续跑会自动重试。

### 🔒 可靠性

- **修复极端情况下任务队列可能被清空的问题**：读取异常时不再按「空队列」处理；
  清空前自动保留一份队列备份。
- 破解进度、命中记录与断点续跑数据在异常场景下均可恢复。

### 📋 兼容性与升级

- **运行环境：需要 Root（Magisk / KernelSU 等）**，判定依赖 `su + cmd wifi`。
- 覆盖安装即可，签名与配置保持一致，**已保存的目标与破解进度完整保留**。
- 系统要求：Android 8.0 及以上（minSdk 26）。

回归测试 1000+ 用例，全部通过。

## [1.9.22] - 2026-10-23

### 性能：每条候选从 ~6 秒压到 ~3.7 秒（真机实测）

早退判据从 1 条扩到 3 条，**成功判定链一行未动**（四条件同行仍是唯一成功依据）：

| 判据 | 信号来源 | 单条实测 |
|---|---|---|
| 系统报告认证失败 | framework 广播 `SUPPLICANT_STATE_CHANGED_ACTION` + `ERROR_AUTHENTICATING` | 2.7~3.0 s |
| M1 之后握手无进展 | wpa_supplicant 日志（M1 后 600ms 无 `Key negotiation completed`） | 3.9~4.5 s |
| M1 被重发 ≥2 次 | wpa_supplicant 日志（第 2 次 M1 出现在第 1 次之后约 0.96 s） | — |

配套修掉三个坑（每个都有真机证据）：

1. **日志可读性一次性探测必然失败** —— 探测发生在 `logcat -c` 之后、连接命令刚发出时，
   缓冲里必然还没有 wpa_supplicant 行 → 整段日志判据被永久跳过（表现为始终 ~6 s/条）。
   改为**惰性置位**：每轮照常读，读到过就长期有效。
2. **早退的归属不能依赖关联行** —— `Trying to associate` 经常被系统日志配额丢掉
   （源码注释里已记录过这个坑），导致早退条件永不成立、静默回落到慢路径。
   改用 **M1 行自带的 BSSID** 做归属（`countHandshakeM1For`）。
3. **判据不能只靠 logcat** —— 实测同一台机器上 wpa_supplicant 日志「有时 300+ 行、有时 0 行」
   （系统按进程配额丢弃；重启 supplicant 会重置）。日志一断早退全失效。
   新增的**系统广播判据不经过 logcat**，厂商配额砍不掉它，也不需要 root。

实测（一加 Ace 3 Pro / ColorOS 15 / Android 15）：

- 受控靶场（日志稳定可读，3 轮交替）：基线 4312 / 4268 / 4505 ms → **2079 ms（2.16×）**
- App 内实测：旧版 6.2 s/条 → 新版 **3.74 s/条**（71 秒跑 19 条），慢路径 **0 次**回落
- 正确密码 4 次实测均判成功（582 / 686 / 524 / 747 ms），**无漏判**
- 单测：新增 33 例（早退 24 + 广播 9），全量 **37 类 / 947 例 / 0 失败**


**定位开关不再被漏掉；在线字典源从 11 个扩到 34 个，按类型分组、国内可下载。**

### 真问题（现网反馈）

安装时给了定位权限，但手机的系统定位开关没开，扫描结果一个网络都没有，
**应用没有任何提示**，用户只能自己猜。

这不是权限问题，是 Android 10 起的框架行为：定位关着时 `getScanResults()`
返回**空列表且不抛异常**。同机实测：

| 系统定位 | 两个权限 | WiFi | getScanResults |
| --- | --- | --- | --- |
| 开 | 已授予 | 开 | 37 条 |
| 关 | 已授予 | 开 | **0 条** |

### 一、定位开关

- `Scanner.isLocationEnabled()`：新增定位开关检查（API 28+ 用
  `LocationManager.isLocationEnabled()`，26/27 回退 `Settings.Secure.LOCATION_MODE`）。
- 扫描启动时若定位关着，直接提示「请下拉通知栏打开定位」，不再一片空白。
- 空结果诊断不再说误导性的「可能周围确实没有网络」，改为 `LOCATION_OFF` 并给出正确指引；
  `emit()` 补了兜底分支，其它异常原因也不再静默。
- 观测页空态文案补上「定位开关」；设置页权限区新增一行「系统定位开关（必须打开）」，
  并写明系统设置页里没有这一项、要去下拉通知栏开。
- 连接自检【1/6】与 `startup-last.txt` 各新增「定位开关」一项 —— 报障时一眼可见。

### 二、在线字典源：11 → 34 个

原来所有源都挤在 SecLists 一个仓库、镜像只有两个，国内用户经常只看到超时。

- **按类型分成 5 类**：WiFi / WPA 专用（conwnet/wpa-dictionary 等 8 个）、
  中文 / 国内常用（分层中文表、全拼、WifiDic、k8gege 等 11 个）、
  数字 / 生日 / 手机号（6 个）、设备与路由器默认口令（4 个）、通用高频（SecLists 9 个）。
- **条数是数出来的**：2026-10-23 逐个下载统计原始行数，写进条目，不是估算。
- **通道自动挑最快的**：每条链接展开成 3 个 GitHub 代理 + 3 个 jsDelivr CDN + 直连，
  下载前并行探测选最快，本会话记住冠军通道。实测拨不通的
  gh-proxy.com / hub.gitmirror.com / ghproxy.cc 已移除 —— 留着只会在每次下载白等超时。
- **中文文件名可用**：仓库里有中文名与带空格的路径，新增百分号编码。编错了就是 404，
  而 404 在界面上只会显示成「所有下载通道都不可用」，最难查。
- **界面标出「要跑多久」**：在线爆破每个候选都要真连一次 AP（约 1.5 条/秒），
  10 万条 = 18.5 小时、100 万条 = 8 天。条目上直接标预计耗时，超过 10 万条打警告。
- **许可如实标注**：SecLists 是 MIT，其余仓库**没有声明许可**，界面不再笼统写「MIT 许可」；
  本应用只提供下载入口，不打包任何数据。

---

## [1.9.21] - 2026-10-22

**WPS 从「挂着干等」改成「看得见、跑得快、有来源」。**

### 三个真问题（都有真机实测支撑）

1. **判据错了**。原来靠「关联停留 < 900ms 就判不支持」。实测 PIN 被拒时关联也只有
   1.2 秒 —— AP 明明在做 WPS，第 8 次就被误判成「不支持」并停下。

   | AP | 实测状态序列 | 真相 |
   | --- | --- | --- |
   | WIFI-8F65 | 6s SCANNING → ASSOCIATED `km=WPS` → 掉线 | **真的在做 WPS**，只是 PIN 不对 |
   | B201 | 6s SCANNING → ASSOCIATING → 掉线 | 关联都过不去，不在配对窗口 |

   `km=WPS`（supplicant 为 WPS 建的专用网络）才是「AP 在跟我们握手」的铁证。

2. **每次白等 20 秒**。`runOne` 只轮询状态、不看阶段；实测一轮 7.3 秒就出结果了。
   现在「关联一结束就收工」，单次 **20s → 7~9s**。

3. **20 个候选不够，方向也不对**。换成四层来源。

### 改动

**判据与速度**

- `runOne` 重写，结果分四类：`SUCCESS` / `REJECTED`（AP 在做 WPS，PIN 不对）/
  `NO_ASSOC` / `NO_RESPONSE`（没进配对窗口）。关联一回落即结束。
- `WpsEngine`：见过 `km=WPS` 后永不判「放弃」；连续 3 次 `NO_RESPONSE` 判
  `NO_WINDOW`（AP 不在配对窗口）并停下；新增 `ratePerMin()` 速率。

**候选四层**

- **厂商算法**（新 `WpsVendorPins`）：40+ 种 BSSID→PIN 算法（D-Link / ASUS / Airocon /
  Belkin / EasyBox / Livebox / Broadcom 固定值 / Realtek / HG532x …）+ OUI 前缀表。
  来源 3WiFi 的算法库，按 Python 版逐条对照验证。老路由器常常一次就中。
- **内置弱 PIN 表**（新 `WpsCandidates`）：约 60 个出厂默认 / 常见值。
- **我的列表**：粘贴或从文件导入（SAF），存 App 私有目录；8 位校验位不合法自动修正。
- 完整枚举保留在最后。

**可见性**

- 每次尝试一行：`PIN / 结果(人话) / 耗时 / [WPS]`。
- 顶部：策略、已试、**速率（次/分）**、平均耗时、`AP 在做 WPS ✓`、连续无响应数。
- 首次出现 `km=WPS` 时单独打一条 `★ 目标可攻击`。

**配对窗口**

- 解析 WSC 属性 `0x1041`(Selected Registrar) 与 `0x1012`(Device Password ID)，
  目标行标注 `配对窗口已开 / 未开`、`按键模式`。
- 实测本机周边 4 个 AP **全都没有 0x1041** —— 都不在配对窗口，
  这正是「发了 PIN 只关联 250ms 就被踢」的原因。

**导入**

- WPS 页新增：粘贴导入 / 从文件导入 / 清空列表，以及当前条数。

**拆半攻击**

- 前 4 位穷举 10000 次 + 后 3 位穷举 1000 次 = **11000 次必然覆盖**，不依赖厂商算法。
- 前 4 位被接受时 AP 会回 M3（`M2D_THEN_MORE`），据此进入阶段 2；见过 `km=WPS` 之后
  不判「放弃」。
- 断点存 SharedPreferences 并**绑 BSSID** —— 换目标不会接着上一条的进度跑，
  跨 App 重启与系统回收都能续。
- 时间尺度：11000 × 11s ≈ 33 小时，先看清「哪台值得跑」再决定。

### 测试

WPS 单测 **219 项全过**（1.9.20 为 114）；非 WPS 部分 651 项不受影响。厂商算法部分用 3WiFi Python 版输出做基准
逐条对照（`5C:A0:02:B5:8F:65` 与 `00:14:D1:11:22:33` 两组样本）。

### 顺带修掉

- `Reverse byte` 算法实现错了（按字节反转被写成按字符反转），基准对照当场抓出。

---

## [1.9.20] - 2026-10-22

**WPS 不再盲跑：扫描阶段就告诉你能不能打。**

### 问题

「这个 AP 不支持」以前只能靠跑出来。判定依据是「连续 8 次关联停留 < 900ms」，
每次窗口 20 秒 —— 最坏 **160 秒**才出结论；弱 PIN 模式更糟，20 个候选一次提交，
批内不看判定，第 8 次已经判死也照样跑完，**400 秒**白等。

而这个结论根本不需要跑：AP 在 beacon 里就宣告了自己的 WSC 配置方法。

### 实测（本机周边真扫）

| SSID | 设备名 | wps_config_methods | 能不能打 PIN |
| --- | --- | --- | --- |
| B212 / B209 / 2.4G-3 | BroadcomAP | `0x2008` | ✗ 只声明虚拟显示 |
| B201 | fiberhome ONT | `0x0100` | ✓ 有 Keypad |
| WIFI-8F65 | E5576-821 | `0x0380` | ✓ Keypad + 按键 |
| CMCC-6339 | RalinkAPS_0 | `0x218c` | ✓ Keypad |

`0x2008` 是 VIRTUAL_DISPLAY：这类 AP 只肯自己显示 PIN，不接受第三方 registrar
送来的 PIN，跑下去必然白跑。以前它和 B201 在列表里长得一模一样。

### 改动

1. **`WpsHelper` 新增 `wpsinfo <bssid>`**：读 supplicant 的 `BSS` 输出，解出
   `wps_state` / `wps_config_methods` / `wps_device_name`，并从 WSC IE 里解属性
   `0x1057`（AP Setup Locked）。按 WSC 规范，只有 `KEYPAD(0x0100)` 或
   `LABEL(0x0001)` 才说明 AP 接受外部 PIN；`PUSHBUTTON(0x0080)` 只是按键。
2. **扫描即带能力**：`scan` 对每个候选补一次 `BSS` 查询，目标行显示
   `[PIN 可打]` / `[不收外部 PIN]` / `[AP 已锁定]` + `config_methods` + AP 设备名，
   打不动的用警示色标出。
3. **引擎加前置判定**：`WpsEngine.precheck()` 把画像灌进会话，`NO_PIN` / `LOCKED`
   直接判停，**零次尝试**；前置终态不被运行时观测改口（真命中仍优先）。
4. **一次确认，二次放行**：选中打不动的目标点「开始」会被拦一次并说明原因，
   再点一次才强制运行；强制运行退回运行时判定（老行为）。
5. **弱 PIN 改分小批跑**（每批 5 个），每批结束过一遍判定 —— 不再「判死了还跑完」。
6. `verdictText` 增加 `NO_PIN` / `AP_LOCKED` 的中英文案。

### 测试

`WpsPinTest` 新增 39 项（配置方法位 0x2008/0x0100/0x0380/0x0001/0x0080、`0x1057`
锁定解析含真实 IE 样本与相邻 IE 干扰、helper 输出契约、前置判定与观测优先级、
目标可试性、文案），WPS 单测 **71 → 110 全过**。

---

## [1.9.18] - 2026-10-22

**按你的反馈修五处：查看给全貌、编辑给位置、搜索提到台面、长按修好、振动去掉。**

### 1. 查看：只显示 50 条 → 可展开到全部

`viewDict` 里写死 `Math.min(50, lines.size())`。原话是「有的用户就想看全部不行嘛」。
现在按 **500 条一段**显示，底部两个入口：「再显示 500 条」和「全部展开（可能较慢）」，
行号一并标出，方便和编辑 / 搜索结果对应。

（不一次把 16 万条塞进一个 TextView，是因为那会把文本测量卡死 —— 分段展开同样能看完。）

### 2. 编辑：给全貌 + 给位置

上一版做成「只知道追加」，看不到原有内容 —— 那不是编辑。现在分两档：

- **≤ 3000 条**：把**全部内容**放进可编辑框，想看哪看哪、想改哪改哪，保存整份写回
- **> 3000 条**：不塞进输入框（16 万行会卡死），改为 **「插入到第几行」**，
  留空即追加到末尾；原有内容一个字不动

### 3. 搜索：从菜单里提到顶上

上一版把搜索塞进「＋」→ 字典操作菜单里 —— 找不到就等于没有。
现在直接在字典页顶部放一个 `🔍 搜索字典内容` 按钮。

### 4. 长按多选：之前根本没触发

长按监听只挂在行容器上。手指落在**按钮或文字**上时，长按会被那个子控件吃掉，
所以怎么按都没反应。现在用 `attachLongPress()` 递归装到整行**每一个子控件**上。

### 5. 去掉按压振动

你明确说不需要。`UiKit.enableTapHaptic()` 改为不触发振动（保留接口，调用点不用改），
水波纹反馈保留。

### 测试

`651` 项全过。

---

## [1.9.17] - 2026-10-22

**字典管理整页重做：修好编辑、加上搜索、按压有反馈。**

### 1. 编辑：两个真问题

**①「没有保存按钮」——其实有，但你够不到**

编辑走 NetDialog，保存按钮在弹窗底部。而整个弹窗被塞进一个 ScrollView，
多行输入框会**吃掉滑动手势** —— 内容一高，底部按钮就被顶出屏幕，而且滑不到。

修法：弹窗改成三段式 —— 标题固定 / **只有内容区滚动** / 按钮固定在底部。
输入框也加了 10 行上限，不再把按钮区挤掉。

**② 编辑会丢数据（更危险）**

旧实现只载入前 2000 条，而保存是**全量覆盖**。字典有 5 万条时，改一行、点保存
→ 其余 48000 条直接没了。提示里写了，但这是设计缺陷，不该靠提示兜。

修法：**默认语义改成「追加」** —— 输入框只放你要新增的口令，原有内容一个字不动。
真要整份替换，走「替换全部…」按钮，二次确认时把「N 条 → M 条」写清楚。

### 2. 新增：字典内容搜索

字典操作菜单 → 「搜索字典内容」：

- 选一本字典 → 输入关键词 → 选匹配方式（**包含 / 前缀 / 后缀 / 正则**，点按钮轮换）
- 结果显示**行号 + 内容**，点一条即复制
- 还能「只保留命中项」，把匹配结果导出成一本新字典（原字典不动）
- 纯逻辑抽成 `DictSearch`，配 18 项测试：正则非法不能崩、大字典必须有条数上限

### 3.「选择」按钮：不是没用，是入口太深

它配合的是「合并所选」，那个功能藏在右上角菜单里 —— 光看按钮当然不知道它干嘛。
而且每行挤了 5 个按钮，本来就难按。

改成 **长按进入多选**（Android 标准交互）：长按任意一行即选中，出现
「已选 N 本 · 合并 / 清除」状态条，点整行可切换。每行按钮从 5 个减到 **3 个**
（查看 / 编辑 / 删除）。

顺带修了一个 bug：`refresh()` 里无条件 `selected.clear()`，而每次切换选择都会
refresh —— 所以即使原来能用，也会「选一个、刷一下、没了」。

### 4. 按压反馈：惠及全应用

根因就两行代码：

```java
b.setStateListAnimator(null);     // 关掉了系统按压动画
b.setBackground(roundBg(...));    // 静态圆角背景，没有 pressed 状态
```

新增 `ui/UiKit`：水波纹反馈（`RippleDrawable`）+ 禁用态压暗 + 按下轻微触觉。
策略是**只改各界面的 `roundBg()` 实现** —— 一处改动，主界面 / 字典页 / 所有弹窗
的调用点自动获得反馈，不必逐个按钮去改。

### 测试

`651` 项全过（633 → 651，新增 `DictSearchTest` 18 项）。

---

## [1.9.16] - 2026-10-22

**判定链双向加固：既不误判（错密码当对），也不漏判（对密码判不出）。**

这两件事其实不冲突 —— 关键是「判成功必须证据确凿」+「证据不足不判失败」。
这一版按这个原则把整条判定链又过了一遍。

### 防漏判（本次重点）

**1. netId 不再可否决一次命中**

原实现：

```java
if (netIdMismatch) {
    netIdRejects++;                     // 只计数
} else if (info.isTargetConnected(...)) {
    → SUCCESS                            // ← 整段被跳过
}
```

`targetNetId` 是「命令发出后去查到的值」，**时序敏感**：系统还没把配置建好时它是 -1，
系统换了连接之后它可能已经是别的连接的值。拿它当否决条件，就会出现
「密码正确、系统确实连上了目标，却因为 netId 对不上而判成超时」——
实测事故：正确密码 12 秒全超时。

现在 netId **只作为证据强度的标注**（`supplicant+netId` / `supplicant`），不参与判定。
归因由命令之前的两道闸门保证：目标配置删净并回读校验 + 命令前若连着目标已断开确认。

**2. 成功判定抽成唯一入口 `SuccessRule`**

规则写死在一个纯逻辑类里，配 16 项测试：目标 SSID + supplicant COMPLETED + 有效 IP。
三条缺一不可，而且 netId 在架构上就不可能参与。

**3. 目标一旦现身就延长看门狗**

status 里出现目标（关联中 / 握手中 / 已连上）说明这次尝试真的在推进，给它多 4 秒。
实测某些 AP 从关联到完成握手要 5~9 秒（-63dBm 那台 8.8 秒），窗口卡太紧会把
**正确密码**切断成「没结论」。只延一次，且只在看到目标时延 —— 错误密码通常不会
让目标出现在 status 里，所以不会拖慢整体。

**4. netId 冲突时如实报「不确定」**

出现过「目标 + COMPLETED + IP，但 netId 对不上」时，不再静默按超时丢掉，
而是报成 UNKNOWN 并把原因写清楚 —— 让用户自己复核，而不是悄悄抹掉一次可能的命中。

### 防误判（上一版已做，此处简述）

- 日志判据校验 **BSSID 归属**（`sawNegotiatedFor`），杜绝「系统回连别的网络被算成命中」
- 失败判据优先用带归属的 `sawWrongKeyFor`（行内带 `ssid="X"`）
- 超时与通道异常一律归 UNKNOWN，绝不判成功

### 测试

`633` 项全过。判定相关的两组是核心：

- `SuccessRuleTest` 16 项 —— 双向钉死（少一条不判成功 / 三条全了就必须判成功）
- `LogAttributionTest` 15 项 —— 事故复现 + 归属校验

---

## [1.9.15] - 2026-10-22

**修掉一个假阳性：日志判据从不校验「这个握手是谁的」。**

### 事故

目标 `2.4G-3` 被判「命中 redskins」，但密码其实是错的：

```
√ 成功 redskins (3240ms 日志确认握手完成（Key negotiation completed）（依据: wpalog）)
```

### 根因

引擎的日志成功判据是 `tried && sawNegotiated(wlog)`：

- `sawNegotiated` 只匹配 `Key negotiation completed`，**从不检查是哪个 AP**
- `tried` 只证明「日志里出现过目标的关联尝试」，**不能证明这个握手属于目标**

而本机日志里 `Key negotiation completed with <BSSID>` **不带 SSID**，只有 BSSID。

**假阳性路径**（与用户日志完全吻合）：

1. 系统尝试目标 `2.4G-3` → 日志出现 `Trying to associate with SSID '2.4G-3'` → `tried = true`
2. 目标失败 → **系统回连 B217 并握手成功** → 日志出现
   `Key negotiation completed with 28:93:7d:11:22:01`
3. 旧实现只问「有没有出现过协商完成」→ **判定 2.4G-3 = redskins** ✗

用户日志里的 `事件 6: B217↑ B217↓ B217↑ ...` 就是那次回连。

### 为什么现在才暴露

1.9.12 之前日志读取本身是坏的（`-t` 窗口截断 + 探测源错），判据从未真正生效。
1.9.12 修好读取后判据**第一次真正跑起来** —— 于是暴露了它自身的缺陷。
典型的「修好一层，露出下一层」。

### 修复：所有判据加归属校验

- `LogEvent` 增加 `bssid` 字段
- 各模式改为捕获归属：`Key negotiation completed with <BSSID>`、
  `CTRL-EVENT-CONNECTED - Connection to <BSSID>`、
  `RX message 1 ... from <BSSID>`、`CTRL-EVENT-SSID-TEMP-DISABLED ssid="X"`
- 新增 **`sawNegotiatedFor(log, targetBssid)`** —— 成功判定必须用它；
  目标 BSSID 为空时返回 false（宁可漏判，绝不误判）
- 新增 `sawWrongKeyFor(log, targetSsid)` —— 本机唯一带归属的失败信号
- `sawNegotiated` 保留但明确标注「禁止用于成功判定」
- 引擎改为：成功走 `sawNegotiatedFor(wlog, target.bssid)`；
  失败优先 `sawWrongKeyFor(wlog, target.ssid)`，其余失败信号仍要求本次见过目标的关联

### 彻查：还有没有别的假阳性路径

按 systematic-debugging 的方法，把引擎里**所有 SUCCESS 返回点**逐个过了一遍：

| 返回点 | 判据 | 归属校验 |
|---|---|---|
| status 四条件 | SSID + COMPLETED + IP + netId **同行同源** | ✓ 最强 |
| 日志 | `sawNegotiatedFor(..., target.bssid)` | ✓ 本次修 |
| 免 Root 回调 | `onAvailable` 后再复核 SSID | ✓（本机不走此路径） |

`NetworkWatcher` 事件**不参与成功判定**（只在失败时打诊断日志）；
`WifiStateLog.sawConnectedFor` 本身带 SSID 校验（原先就是对的）。

### 测试

`602 → 617` 项全过。新增 `LogAttributionTest` 15 项，其中两条是核心：

- `旧判据确实会被骗（事故可复现）` —— 证明这个 bug 真实存在
- `新判据：目标 BSSID 没握过手 -> 不算命中` —— 证明修复有效

---

## [1.9.14] - 2026-10-22

**后台保活：用「保活悬浮窗」绕开 ColorOS 的应用冻结。**

### 背景：Android 侧的白名单全试过了，不够

实测（OnePlus PJX110 / ColorOS 15）后台运行时应用会被系统完全冻结：

| 检查项 | 结果 |
|---|---|
| 待机桶 | 5 = EXEMPTED（Android 最优档） |
| Doze | `mState=ACTIVE`（未启用） |
| WakeLock | `wpaforge:crack` 持有中 |
| cgroup | `freezer:/`（不在标准冻结组） |
| **30 秒实际 CPU** | **0 ms**（同期连 Eta 自己也是 0 ms） |

也就是说 Android 的标准机制都没拦住它 —— 这是 ColorOS 的私有策略。
表现就是「切到后台任务不动、回到前台才继续」，而且每条候选会从 5~6 秒
膨胀到 40 秒以上（日志时间戳可直接看出来）。

### 做法：让进程拥有「可见窗口」

任务开始时显示一个 **1×1 的透明悬浮窗**（`TYPE_APPLICATION_OVERLAY`）。
带可见窗口的进程在系统里属于另一个待遇档位，通常不在冻结范围内。

- 权限由 root 直接授：`appops set <pkg> SYSTEM_ALERT_WINDOW allow`，
  不需要用户去设置里翻
- 任务结束 / 服务销毁时自动移除，不留残留窗口
- 悬浮窗不可用时不阻断任务，只在日志里说明

### 测试

`602` 项全过（本次为服务层改动，无新增纯逻辑测试）。

---

## [1.9.13] - 2026-10-22

**修掉一个会让整条引擎线程永久卡死的 bug —— 这就是「切到后台任务停住、回到前台才继续」的真身。**

### 1. 死锁：超时清理不彻底（本次核心）

`RootProber.exec` 超时后只 `destroyForcibly()` 了直接子进程，而
`su -c "cmd wifi ..."` 会派生**孙进程**（su → sh → cmd）。孙进程仍然持有管道写端，
上层 `readLine()` 永远等不到 EOF。

实测证据（2026-10-22，任务运行中）：

```
进度        offset 45 秒完全不变
CPU         WPAForge 10 秒消耗 0 ticks（同期 Eta 44 ticks）
线程栈      wpaforge-crack → libcore.io.Linux.readBytes
            Thread-2704    → Process.waitFor(RootProber.java:700)
进程        cgroup freezer:/（未被冻结）、State: S
```

也就是说：**进程活着、没被冻结，只是永远等在管道上**。回到前台时系统条件变化让这个
read 得以返回，于是表现为「打开软件才继续」。

修法：

- 抽出纯逻辑类 `ShellExec`：超时后 `descendants().destroyForcibly()` 终止整棵树，
  **并关闭三个流** —— 关掉读端是关键，否则阻塞在 read 上的线程即使子进程全死也不会醒
- 新增**死锁回归测试**：用例真的起一棵「父进程等着、孙进程长睡」的进程树，
  旧实现在这里会挂到测试超时（`ShellExecTest` 12 项）
- **通道熔断**：连续 5 次 exec 超时 → 判定通道被系统限制 → 暂停任务并说明原因
  （以前只会无声地一条条耗在超时上）

### 2. 保活：把之前手动做的事固化进应用

实测 ColorOS 的两层限制：

```
lspdoze.deepsleep.force_uid_disconnect=1        ← 关屏后强制断开该 UID 的网络
lspdoze.deepsleep.intercept_disable_network=1   ← 并且拦截网络操作
```

- 启动任务时**自动写入**两处白名单（需要 root）：
  - `dumpsys deviceidle whitelist +<pkg>` —— 电池优化豁免
  - `settings put global lspdoze.deepsleep.whitelist ...` —— ColorOS 深度睡眠白名单
- 设置页新增「保活状态」卡片与「一键修复」按钮
- 回到前台时**检测后台挂起**：运行态脉动间隔超过 90 秒就提示
  （运行态脉动由引擎在每条候选出结果时写入）

### 3. 前台服务类型：dataSync → connectedDevice

Android 15 对 `dataSync` 类型的前台服务有「每 24 小时最多 6 小时」的限制，
而一次完整任务实测约 5.3 小时（3336 条 × 5.7 秒），已经压在这个上限上。
改为 `connectedDevice`（语义为「与外部设备交互」，与反复关联 AP 相符，无时长上限），
并补权限 `FOREGROUND_SERVICE_CONNECTED_DEVICE`；
另加 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 作为无 root 场景的兜底。

### 测试

`590 → 602` 项全过，新增 `ShellExecTest` 12 项（含死锁回归用例）。

---

## [1.9.12] - 2026-10-22

**真机抓包定位：日志判据其实一直是失效的 —— 而且原因在代码里躺了很久。**

### 1. 被冤枉的「ROM 不输出」（旧结论作废）

`WpaLogReader` 的类注释里曾写着：

```
实测结论（本机 Color OS 15 / Android 15）:
  Key negotiation completed   ✗ 该 ROM 不输出
  4-Way Handshake failed      ✗ 该 ROM 不输出
```

2026-10-22 在任务运行中直接抓取（`-s wpa_supplicant`）证明**这两行一直都在**：

```
09:17:53.953 wlan0: WPA: Key negotiation completed with 28:93:7d:11:22:01 [PTK=CCMP GTK=TKIP]
09:19:24.107 wlan0: WPA: 4-Way Handshake failed - pre-shared key may be incorrect
09:19:24.107 wlan0: CTRL-EVENT-SSID-TEMP-DISABLED ... reason=WRONG_KEY
```

当年判「不输出」，是因为采样时机撞上了引擎自己的 `logcat -c` —— 清空后读当然是空的。
这个结论让失败加速形同虚设，注释里还写着「仅作参考」。

### 2. 三个让判据真正失效的 bug

- **探测源不对**：`logReadable` 用状态机日志（`-e ClientModeImpl`，本机只有 ContextImpl
  噪音）做探测，却去读 `wpa_supplicant` —— 探测结论与真实读取源无关。现在两者一致。
- **失败判据多了一个致命前置**：原来是 `if (tried && 握手失败)`，而 `tried` 要求先看到
  `Trying to associate`。ColorOS 对每个进程有日志配额（实测约 300 行 / 8 KB，超出丢弃），
  关联行一旦被丢，**失败行即使读到了也不会被采纳**，只能干等超时。现在去掉这个前置。
- **握手第 1 帧的模式写窄了**：只认 `WPA: RX message 1...`，真机打的是
  `RSN: RX message 1...` —— 功能静默失效。现在两种前缀都认。

这三个都是「拿真机原文当测试向量」才暴露出来的（新增 6 项真机样本测试）。

### 3. 其余修正

- 退避再加时间条件：只有**明显快于单发时限**（< 70%）的尝试才进采样窗口
- 实时速率改用运行中累计值 —— `lastPureTryMs` 只在整轮结束后才赋值，
  任务进行中恒为 0，所以状态行一直显示上一个任务的数字

### 4. 必须说清的现实

日志判据修好后，能省下的只有「信号到达 → 立即判负」这一段。**真正的耗时在 AP 侧**：
实测目标 AP 在 -63 dBm 下，从 `Trying to associate` 到吐出
`4-Way Handshake failed` 用了 **8.8 秒**。这不是软件能绕过的。

因此如果想让单条更快，**关掉「更换随机 MAC」值得一试**：每次新 MAC 会被 AP 当作
新客户端，可能走更慢的认证路径。这是可验证的假设，建议做对照测试。

### 测试

`583 → 590` 项全过。新增 6 项真机原文向量：失败行、`reason=WRONG_KEY`、成功行、
`CTRL-EVENT-CONNECTED`、关联行、握手第 1 帧。

---

## [1.9.11] - 2026-10-22

**上一版声称的「提速」在这台设备上等于没做 —— 这次修的是真正的瓶颈，
并补上几处会让用户误判的地方。**

### 1. 真相：本机根本没有 wifi 日志可读

1.9.10 修的是「`logcat -t N` 把早期日志挤出窗口」。但实测发现更根本的问题：

```
logcat -d -s wpa_supplicant     →  0 行
logcat -d -e ClientModeImpl     → 18 行，全是 ContextImpl: sendStickyBroadcast 噪音
```

ColorOS 把这台设备的 wifi 日志级别关掉了。**失败加速（assoc_reject / handshake failed）
与成功加速（Key negotiation completed）两条路都拿不到任何信号** —— 所以每条候选只能
等满 10 秒超时，用户看到的 10072ms / 10320ms / 10187ms 就是这么来的。

（1.9.10 里我「实测 17 行」只看了行数没看内容，验证不充分，这个锅我背。）

### 2. 用「系统回连别的网络」做失败加速（新增 `FailoverRule`）

日志没有信号，但有一条本地信号既可靠又免费：**系统不会同时连两个网络**。
它去连别的网络，就说明目标这次尝试已经结束、且没连上。

判据收进纯逻辑类 `FailoverRule`，三重保守约束（宁可漏判，绝不误判）：

- 必须先观察到「系统离开了命令前那条连接」
- 距命令发出 ≥ 2.5 秒
- 只判 `AUTH_FAIL`，绝不判 `SUCCESS`

`cmd wifi status` 本来就每轮在读（实测 18ms），零额外开销。真机已验证判据输入齐全：
`WifiInfo: SSID: "B212", ..., Supplicant state: COMPLETED` 两个字段在同一行。

### 3. 退避策略之前是负优化

1.9.10 的 `BackoffPolicy` 把「等满超时」当成「AP 变慢」，于是每条都触发冷却 1 秒 ——
越退越慢。现在只有 AP **给了明确结论**的尝试才进采样窗口
（`BackoffPolicy.countable`）：SUCCESS / AUTH_FAIL 算，
TIMEOUT / UNKNOWN / ERROR / TARGET_GONE / ABORTED 不算。

### 4. 状态行的速率是假的

「每条约 1.2 秒」来自跨任务的历史滑动平均，新任务的真实速度被历史样本压住。
现在任务进行中显示**本次实时速率**（引擎净尝试耗时 ÷ 已试条数），
没在跑时才退回历史值并标注「上次」。

### 5. 暂停后 WiFi 断着 —— 恢复逻辑从来没生效过

旧实现用 `cmd wifi connect-network '<ssid>' wpa2` 重连原网络，**而这条命令没有密码参数**，
系统不会认它。现在改成：先删掉最后一条候选留下的目标配置，再重启一次 WiFi，
让系统按已保存的凭据自己回连。暂停 / 中止 / 未命中三条路径都会恢复。

### 6. 连接参数现在会打印出来

开了「锁定 AP」「更换随机 MAC」却不知道有没有生效 —— 现在引擎点火后会打一行：

```
连接参数: connect-network 'CMCC-6339' wpa2 -b C8:98:28:11:22:11 -r non_persistent（每条换 MAC）
```

参数没带上、BSSID 形状不对、开关没生效，一眼就能看出。

### 测试

`555 → 583` 项全过。新增 `FailoverTest` 16 项、`BackoffPolicyTest` 补 6、
`ConnectSpecTest` 补 6。回连判据必须抽成纯逻辑类才测得到 ——
放在引擎里会因为引擎依赖 Android 而在桌面 JVM 上加载不起来。

---

## [1.9.10] - 2026-10-22

**判定链读日志的方式一直是错的 —— 这一版修掉它，并把离线校验接上界面。**

### 1. `logcat -t N` 会丢日志（本次最重要的修复）

`logcat -t N` 的语义是「先取全部缓冲的最后 N 行，**再**按 tag 过滤」。
本机实测：400 行全量日志只覆盖约 5 秒，而一次候选的判定窗口是 10 秒 ——
错误密码在 T+1~3 秒产生的 `CTRL-EVENT-ASSOC-REJECT` / `4-Way Handshake failed`，
到 T+5 秒之后就被挤出窗口、**再也读不到**，引擎只能空等到 10 秒超时。

同一台设备上的实测对比：

```
logcat -d -t 400 -s wpa_supplicant    →    4 行
logcat -d -s wpa_supplicant           →  305 行
logcat -d -t 600 -e ClientModeImpl    →    0 行
logcat -d -e ClientModeImpl           →   17 行
```

修法：`WpaLogReader` 去掉 `-t`（每条候选前已 `logcat -c`，读到的就是本次的日志）；
`WifiStateLog` 改用 `-e` 正则按行内容过滤（本机状态机 tag 带实例后缀
`WifiClientModeImpl[123:wlan0]`，用 `-s` 精确匹配一条都拿不到）。

这也解释了之前「每条约 8.8 秒」—— 大部分候选根本没吃到日志加速，在等超时。

### 2. 固定等待改成轮询

- 连接命令后原本固定 `sleep(400)` 再查 netId → 改成轮询，最快 100ms 继续、最多 600ms
- 轮询间隔 200ms → 100ms（实测 `su -c cmd wifi status` 只要 18ms、一次 logcat 读约 20ms，
  每轮真实成本不到 50ms，密一倍不心疼）
- 删旧配置从「删一次 + sleep(400) + 下一轮再查」改成「删 + 等 0.3s + 回读」
  压进同一次 shell 调用

### 3. 目标限流时自动冷却

新增 `BackoffPolicy`：最近 3 条连续偏慢（≥6 秒）就插一段随机冷却（0.4~1.5 秒）再继续。
单条偶发变慢不触发 —— 避免把正常节奏打断。

### 4. 厂商词元（目标派生新增一个桶）

OUI 表查到的厂商名本身就是强候选：很多 SSID 直接带品牌名，主人设密码也爱拿品牌加数字。
派生新增「厂商词元」桶（品牌名 + 年份 / 高频后缀 / 自重复）。
厂商名来自 IEEE 登记表，**查不到就整个桶不生成 —— 不编**。

### 5. 离线校验接上界面（审计页）

`AuditEngine` 的握手比对此前写完了却没有入口，这次补齐：

- 新增 `Hc22000`：解析 hashcat 22000 格式（`.hc22000` / `.22000`）
- 新增 `WpaCore.computePmkid / checkPmkid`：PMKID 只需 PBKDF2 + 一次 HMAC，
  比 EAPOL 少了 PTK 派生与 MIC 校验
- `AuditEngine` 增加 PMKID 模式
- 审计页新增「离线校验（外部材料）」：选 Download 下的材料文件 → 用当前字典比对 → 出结果

手机端不抓包（本机驱动不允许切 monitor，已实测），材料由电脑侧工具导出。

### 6. 删掉 358 行死代码

`CrackService.runWithRoot` / `runNoRoot` / `runNoRootImpl`、`RootProber.run`、
`SpecifierProber.run` 在全项目零调用点（现在只有 `runViaEngine` 一个入口）。
删除后 CrackService 990→807 行、RootProber 833→724、SpecifierProber 442→376。

### 测试

`475 → 555` 项全过。新增 `Hc22000Test` 33、`PmkidTest` 17、`BackoffPolicyTest` 20，
`TargetDictTest` 补 10 项厂商词元用例。PMKID 的期望值由 Python `hashlib` / `hmac`
**独立实现**算出，不是拿本项目代码反推。

---

## [1.9.9] - 2026-10-22

**在线尝试多了两个开关：锁定 AP、每次换随机 MAC。**

`cmd wifi connect-network` 本身就支持 `-b <bssid>` 与 `-r <scheme>`，
引擎一直没有用上。两项都在设置页可切换，**默认关闭 = 完全保持原行为**。
本机实测确认这两个参数确实被本 ROM 接受：用不存在的 SSID 发一次带参命令，
netId 正常建出（说明参数被解析而不是被忽略），随后清理掉探针配置。

### 1. 锁定 AP（-b）

同名 SSID 有多个 AP 时（Mesh、宿舍多基站），原来只能把 SSID 交给系统，
由它自己挑一个 —— 挑中的未必是信号最好的那个。开启后命令带上目标那一条
的 BSSID，只跟它打交道。

破解页的目标选择本来就把每个 AP 单独列出，所以「选中的是哪一条 AP」
是明确的，不需要另加界面。

### 2. 每次尝试换随机 MAC（-r non_persistent）

AP 侧对短时间内的反复关联会退避，甚至把 MAC 拉黑；这项让每次尝试都用
新的随机 MAC。反过来，目标若做了 MAC 白名单，开着会连不上 —— 所以默认关闭。

### 3. 顺带收敛了一处重复实现

`shellQuote` 原来在 `CrackEngine` / `RootProber` / `MainActivity` 里
各有一份实现。命令拼错不会报错，只会让 netId 建不出来、判定永远失败，
是本项目最难查的那类故障。现在统一到新增的 `ConnectSpec`，并把
「命令长什么样」写进测试（`ConnectSpecTest` 30 项）：引号与特殊字符转义、
BSSID 形状校验（脏值绝不拼进命令，宁可退回不指定）、两个参数的存在与组合。

判定链一行未动。

### 测试

`445 → 475` 项全过（新增 ConnectSpecTest 30 项）。

---

## [1.9.8] - 2026-10-21

**判定链放宽边界、候选更强、锁屏保活。**

### 1. 握手第 1 帧（M1）识别 → 看门狗动态延长

日志解析新增 `WPA: RX message 1 of 4-Way Handshake`。引擎在「已关联目标 +
见到 M1」时，把这条候选的截止时间延到至少还剩 2.5 秒（只延一次）。

修的是慢 AP / 弱信号下的漏报：密码其实对了，但 10 秒窗口内没握完手，
被判成密码错。顺带修了 `CTRL-EVENT-ASSOC-REJECT` 那行漏 `continue` 的问题
—— 它当时会继续被后面的模式再匹配一遍。

### 2. 智能词元扩散（目标派生新增一个桶）

SSID 按 `- _ . 空格 @` 以及 wifi / wlan / net / 5g / 2.4g 切词元，再做
字母与数字交界的二级切分；每个词元 × 当年及前三年 × `@` `#` 符号矩阵出组合，
3 字符以内的短词元做自重复（`ab` → `abab`），大小写变体都出。
词典来源里显示为「智能词元扩散」。

### 3. 破解保活：WakeLock + WifiLock

队列开跑时申请 CPU 唤醒锁（PARTIAL_WAKE_LOCK，上限 12 小时）与高性能
WifiLock，队列结束 / 服务销毁时释放 —— 锁屏后不再因为 CPU 休眠把进度拖死。

### 4. 加密类型显示区分

`WPA3` → `WPA3(SAE)`，`WPA2/3` → `WPA2/3(SAE)`，一眼看出是 SAE 而不是 PSK。

### 测试

445 项全过。

---

## [1.9.1 ~ 1.9.7] - 2026-10-13（追溯填写）

这七个版本当时没有留下更新日志，装机记录停在 1.9.7 (77)。
按代码与文件时间追溯，这段时间做的主要是**局域网侦察**：

- `LanProbe` / `LanProbeExecutor` — 连上后扫同网段存活主机与常见端口，
  只依赖系统自带二进制（`ping` / `nc` / `ip`），不打包任何外部程序；
  厂商识别复用已有的 OUI 表
- `Evidence` / `ProbeReport` / `ProbeHistory` — 把侦察结果整理成证据链与
  可导出的报告，历史可回溯
- `LanProbeActivity` — 侦察独立界面
- `AndroidManifest` 权限调整

每个条目具体对应哪个版本号已无法还原，因此合并记录。

---

## [1.9.0] - 2026-10-12

**观测页补齐两项：网卡厂商识别、WPS 专项筛选。**

### 1. 网卡厂商识别（IEEE OUI）

列表每行的 BSSID 后面现在会跟厂商名：

```
28:93:7D:11:22:01 · ch5 · WPA2 · 四川天邑康和 · ≈8.2m
5C:DE:34:11:22:0B · ch6 · WPA2 · 水星
F4:6A:92:11:22:0D · ch1 · WPA2 · FAST · ≈3.1m
```

**数据来源是 IEEE 官方 OUI 登记表**（`standards-oui.ieee.org/oui/oui.txt`，
40319 条 MA-L 段），按「网络设备」关键词裁剪到 15913 条，
压缩了机构名的冗余后缀（`Co., Ltd.` → 去掉、`Technologies` → `Tech`），
共 419 KB 打进 assets。

**为什么不用自己写一张常见厂商前缀表**：凭印象编 MAC 前缀必然出错，
而错报厂商比不报更糟 —— 用户会据此判断「这是不是我自己的路由器」。
宁可查不到显示空白，也不能显示一个编出来的名字。

**随机化 MAC 单独标出。** Android 10+ 默认对每个 SSID 使用随机 MAC，
特征是首字节 bit1（本地管理位）为 1。这类地址查 OUI 表必然落空，
但原因和「厂商未收录」完全不同 —— 前者是手机自己生成的地址，
后者是数据缺失。混在一起会让用户以为是数据有问题，所以分开显示。

实测校验（本机 9 个真实 BSSID）：

```
28:93:7D → 四川天邑康和    （做光猫的，宿舍楼常见）
5C:DE:34 → 深圳水星网络
C8:98:28 → 中兴
CC:2D:21 → 腾达
F4:6A:92 → 深圳迅捷 FAST    ← 与 SSID 里的 FAST_E972 吻合
```

### 2. WPS 专项筛选

筛选条新增「WPS」，只列开启了 WPS 的 AP。
`wpsSupported` 这个字段从 v0.5 起就一直在解析，但**从来没展示过** ——
现在既在行内标出（`· WPS`），也能单独筛。

顺带：列表行的细节行现在也带 WPS 标记，不用点进去看。

### 3. 新增测试

`OuiTest` 22 项：随机化判定（首字节 bit1）、各种 BSSID 写法
（冒号/连字符/无分隔/大小写）解析一致性、异常输入不崩、全 0 全 F 边界。

测试 `324 → 346` 全过。

---

## [1.8.6] - 2026-10-12

**日志终于能滚了；速率换成看得懂的写法；文案升级。**

### 1. 日志无法手动滚动（两个原因叠加）

**原因一：`setTextIsSelectable(true)`。**
可选模式的 `TextView` 会把手势吃掉 —— 它要处理文本选择，
滑动就传不到 `ScrollView`。上一版为了「能复制日志」开了它，
代价就是滚不动。现在关掉：需要日志时用「导出日志到 Download」，
比在界面上拖选实用得多。

**原因二：外层 ScrollView 抢手势。**
破解页整体是可滚的，手指落在日志区时外层会把滑动截走。
现在日志区在 `ACTION_DOWN` 时 `requestDisallowInterceptTouchEvent(true)`，
`ACTION_UP` / `ACTION_CANCEL` 时交还 —— 手指在日志里就只滚日志。

### 2. 速率显示：条/秒 → 每条约 X 秒

「实测 0.1 条/秒」看不懂 —— 0.1 像是「没在动」，实际含义是
「每条要 10 秒」。改成 **「Root 通道 · 每条约 8.8 秒」**，
一眼就知道该等多久。

### 3. 进度条不再来回跳

`onAttempt`（用 index）与 `onProgress`（用 tested）是两套计数，
交替刷新会让进度条抖动。现在进度条统一由 `onProgress` 负责，
`onAttempt` 只更新「当前载荷」那一行文字。

### 4. 文案升级（黑客风）

过程叙述换成更有质感的说法，**技术证据原样保留**（报障时要能读懂）：

```
候选流            →  攻击流
引擎启动：Root，共 3336 条，单条最长 10.0 秒
                  →  引擎点火：Root 通道 · 弹药 3336 发 · 单发时限 10.0 秒
重置 WiFi（清掉密钥缓存…）
                  →  清空凭据缓存（防止缓存的旧密钥污染判定）…
建立基线：当前连着目标 B212，先断开…
                  →  锚点校正：当前仍挂在目标 B212，先行脱离…
基线：当前连接 = 无（不是目标，可以直接开始）
                  →  锚点：当前挂载 = 无（非目标，可直接开火）
正在尝试 4 / 3336 →  运行中 4 / 3336
当前候选: baseball →  当前载荷: baseball
★ 命中！          →  ⚡ 密钥命中
已暂停（进度 …）  →  已挂起（现场 …）
```

### 测试

`324` 项全过。真机验证：日志可滚动、速率文案、「攻击流」标题，零崩溃。

---

## [1.8.5] - 2026-10-12

**日志区重做 + 两处弹窗/文案收尾。**

### 1. 日志区：逐行独立着色（这是「显示不好」的真因）

旧实现是：

```java
streamBuffer.append(line).append('\n');
connectStreamView.setText(streamBuffer.toString());
connectStreamView.setTextColor(color);   // ← 整段文本一起变色
```

`connectStreamView` 承载的是**整段**日志。所以每追加一行，整个日志区
的颜色都变成最后一行的颜色 —— 历史行的颜色不停被抹掉。

改用 `SpannableStringBuilder`，每行 append 时打上自己的
`ForegroundColorSpan`，互不干扰。裁掉旧行时一并移除那段的 span，
避免 span 错位。

### 2. 日志区：滚动条与「回到最新」

· **常显竖滚动条** —— ScrollView 默认不显示，用户不知道上面还有内容；
  同时关掉 fading，滚到底也保持可见。
· **加「↓ 回到最新」浮标** —— 用户上滑翻历史时出现在日志区右下角，
  点它回到底部并恢复自动跟随。已在底部时不显示（没用的按钮只挡视线）。
· **高度放宽** —— 折叠态 108dp → 160dp，展开态 240dp → 340dp。
· **保留行数 200 → 400**。Spannable 每行 span 几十字节，内存可忽略。

### 3. 「执行方式」那行：不可点 + 改文案

只有一种通道，点开弹「本版本仅支持 Root 模式」是纯噪音。现在：

· 去掉点击（`setClickable(false)`），删掉 `showModePicker()` 死代码
· 文案 `执行方式: Root · 实测 0.1 条/秒` → `Root 通道 · 实测 0.1 条/秒`，
  不再暗示可切换
· `updateConnectMode()` 里的 Shizuku / 免 Root 分支一并删掉 ——
  `Prefs.mode()` 恒返回 `MODE_ROOT`，那两个分支永远走不到

### 4. 「选择目标网络」弹窗也换成 NetDialog

上一轮只换了字典弹窗，目标弹窗漏了，用户看到的还是白底 Material 样式。
现在统一。

### 测试

`324` 项全过。真机验证：日志着色、滚动条、「回到最新」浮标、
目标弹窗样式、「Root 通道」文案，零崩溃。

---

## [1.8.3] - 2026-10-12

**假阳性加固 + 进度不再丢 + 速度预估不再吓人。**

### 1. 假阳性：判据 A 恢复了 netId 绑定（重点）

判据 A（SSID + `COMPLETED` + 有效 IP）此前**没有** netId 绑定。
代码注释自称「归因由两道前置闸门保证」，但第二道有洞：

```java
if (target.ssid.equals(snapshotSsid())) { 断开 }
```

`snapshotSsid()` 走 shell 的 `cmd wifi status`，超时/抖动时返回 `null`。
`target.ssid.equals(null)` 为 false → **不断开**。此时系统可能仍挂着
目标配置，判据 A 第一轮就看到「目标 + COMPLETED + IP」→ 误判成功。
这就是假阳性的入口。

两处修正：

**① 闸门②改为 SSID + netId 双通道。** SSID 读不到时看 `list-networks`
里目标的 netId；任一存在都要先断开。两条都拿不到才放行。

**② 判据 A 恢复 netId 绑定，但用「宽松式」。** 历史两头都踩过：完全不看
netId → 系统回连被误判；硬要求等于命令后 400ms 取到的值 → 那个值常常是
-1，正确密码永远判不出来。折中：**只在两侧都拿到有效 netId 时才强制相等**，
任一侧为 -1 视为证据不足、退回原三条件。(该值经常是 -1，硬卡会造成假阴性。)

命中证据也写进了 `confirmedBy`：`supplicant+netId` 表示 netId 也吻合（证据最强），
`supplicant` 表示只靠三条件。

新增 `FalsePositiveTest`（17 项）把这几条归因通路钉死：
回连别的网络不算命中、SSID 同 netId 不同不算同一条连接、
任一侧 -1 不构成不符、诱饵行不污染 netId、空输入不产生假阳性。

### 2. 进度不再丢：offset 定期落盘

`offset` 以前只在任务**开始**与**结束**时写盘。跑到第 3000 条被系统回收，
磁盘上记的还是 0 —— 用户看到的就是「进度没记录」。

现在引擎每条都会回调 `onProgress(tested, ...)`，`tested` 即当前游标。
在那里落盘，但**节流**：≥2 秒 或 ≥20 条 写一次。每条都全量重写 JSON
会产生密集 IO；命中/暂停/停止仍由 `finishTask` 立即落盘。

### 3. 速度预估不再偏高：用净尝试耗时算速率

`recordRate` 以前传的是**任务墙钟**（从任务开始到结束），里面混进了
WiFi 重置、基线断开、通道自检这些**一次性**开销，摊进「每条耗时」
让预估值被严重高估。

现在引擎单独累计 `pureTryMs`（只含「每条候选从发命令到出结论」），
通过 `lastPureTryMs()` 暴露给服务层，服务层优先用它记录速率。
界面上的「条/秒」与「预计剩余」也跟着改用净耗时。

### 4. 字典来源弹窗换成自研样式

「字典来源」与「选择字典文件」这两个弹窗原来是系统 `AlertDialog`
（Material 浅色风格），跟字典管理页里的 `NetDialog`（暗色圆角）
完全是两套视觉语言。现在统一走 `NetDialog`。

### 测试

`307 → 324` 项全过（新增 FalsePositiveTest 17 项）。
真机验证：四页签切换、字典三选一 → 内置生成器 → 立即生效、
任务进度实时刷新，零崩溃。

---

## [1.8.2] - 2026-10-12

**修 1.8.0 引入的闪退，并顺手堵两个内存炸弹。**

### 闪退：点「审计」「设置」必崩（1.8.1 修）

1.8.0 收按钮时用的是整行批量替换，把按钮工厂**定义体里**的
`makeButton(label, ACCENT)` 也当调用点换掉了，于是变成：

```java
private Button btnPrimary(String label) {
    Button b = btnPrimary(label);   // ← 自己调自己
}
```

栈立刻爆（StackOverflowError）。审计页与设置页大量用 `btnPrimary`，
所以一点就闪退；观测页与破解页用不到，所以看起来「只有两个页面坏」。

**教训**：批量替换必须排除定义体本身。编译能过、单测全绿
（单测不跑 UI 构建路径）都抓不到它 —— 这类 bug 只有真机点一遍才现形。

### 内存炸弹一：字典「统计」点不动（48 万行表必崩）

`DictActivity.showStats` 在后台线程 `load(e, 100000)` —— 把最多
10 万条读成 `Candidate` 对象。「05 内置号码变形」有 48 万行，
一次就是十几 MB，ColorOS 上直接 OOM。

统计本来就是对「抽样」做的：长度范围、数字/字母/混合占比，
抽 2000 条足够代表整表。上限从 100000 降到 **2000**。

### 内存炸弹二：加载大字典会崩

`loadDictFile` 用 `load(e, 200000)`，而且**没有捕获 OOM**。
`OutOfMemoryError` 是 Error 不是 Exception，`catch (Exception)` 拦不住，
后台线程里抛出来一样杀进程。

两处修正：
· 捕获 `Throwable`，OOM 时弹可读提示（建议改用 TOP 榜或按 SSID 派生），
  而不是闪退
· 上限 200000 → **120000**，并在被截断时明确告知 ——
  按实测约 1 秒/条，20 万条要跑 55 小时，本身就不可用，
  宁可明说也不能静默吃掉后半截

### 测试

`307` 项全过。真机冒烟：观测/审计/破解/设置四页签逐一切换、
字典三选一弹窗、48 万行表的「统计」，全部零崩溃。

---

## [1.8.0] - 2026-10-12

**可用性大修：字典能直接用了、设置页去噪、按钮收成一套。**

### 1. 破解页的字典终于能「直接应用」

以前破解页点字典行只能挑文件；想用内置生成器或按 SSID 派生，
得切到审计页，再切回来还可能没刷新。现在点字典行弹三选一，
全部在原地完成并立即刷新：

```
字典来源
  ├─ 选择字典文件
  ├─ 按目标 SSID 派生    ← 现场按 SSID/BSSID 造候选
  └─ 内置生成器（通用）
```

派生与生成的结果**先落盘再设为当前字典**。服务进程只认 `dictPath`，
不落地就会出现「候选显示正常但一跑就秒结束」——这正是之前
「显示出来了但应用不上」的根因。

### 2. 审计页补上「按 SSID 派生」

审计页原来只有「加载文件」「内置生成器」，按 SSID 派生却只在破解页。
现在审计页也有入口，与破解页**共用同一条实现**，不复制逻辑。

### 3. 设置页去噪

· **删掉「本版本仅支持 Root 模式…」整段解说** —— 只有一个执行方式，
  用户没得选，解释它纯属噪音。保留一行真实的可用性状态。
· **删掉「申请缺失的权限」按钮** —— 启动时已自动申请，
  放个手动按钮只会让人以为不点就不给。改成：权限齐全时什么都不显示，
  确实缺且系统不再弹窗时，才露出「去系统设置里允许」。
· **长按检测加了可见提示** —— 「点一下重新检测 · 长按看完整检测证据」
  直接写在下面，以前完全不可发现。

### 4. 按钮收成一套视觉语言

原来设置页一屏 6~7 个大长条，颜色在紫、绿、灰、暗灰之间乱跳，
用户读不出主次。现在固定四档：

| 档位 | 外观 | 用在哪 |
|------|------|--------|
| 主操作 | 琥珀实心 + 深色字 | 一屏至多一个 |
| 次操作 | 暗底 + 淡描边 | 其余全部 |
| 危险 | 暗底 + 红字 | 只给会丢东西的动作 |
| 幽灵 | 纯文字 | 行内操作 |

绿色从按钮上彻底移除，只留给状态文字（绿 = 安全/成功）。
页签选中态改成「底、字色、字重」三处同时变，扫一眼就能定位当前页。

### 5. 内置字典扩充

新增三份真实弱口令榜（已过滤为 8–63 位，即 WPA 合法长度、去重）：

```
06 WPA 高频真实口令 TOP 447.txt
07 通用口令榜 TOP 3336.txt
08 年度高频口令 TOP 146.txt
```

共 3929 条。放宽了「跨设备通用」的高命中表，排在算法大表之前，
先跑更可能中的。`BuiltinDicts.RELEASE_VERSION` 升到 2，
已装用户下次启动会自动补发缺失的那三份（不覆盖你改过的文件）。

### 测试

`307` 项全过。

---

## [1.7.0] - 2026-10-12

**观测页加了三样东西，判定链一行没动。**

### 1. 同一 SSID 的多 AP 不再被丢掉

旧行为是「同名 SSID 只保留信号最强的一条」。单 AP 环境没问题，
但 Mesh / 宿舍多基站场景会把关键信息直接抹掉：

```
CMCC-密码   ch1    -84dBm     <- 旧逻辑只留 -55 那条
CMCC-密码   ch36   -55dBm
CMCC-密码   ch149  -61dBm
```

用户看不到「这网其实有三个 AP、5G 那条特别强」，而这恰恰是决定
该连哪个的依据。

现在 `Scanner` 全量保留，展示层由 `SsidGroup` 聚合：组头显示
「N 个 AP · 跨 M 个信道 · 信号差 X dB」，组内按信号降序。
单 AP 场景退化成原来的平铺列表，不多一个字。

判定链不受影响：它处理的始终是单个 `NetRecord`，只是候选变多了。

### 2. 带宽 / Wi-Fi 代际上界面

`ScanResult` 里的 `getWifiStandard()`（11n/ac/ax/be）与
`getChannelWidth()`（20/40/80/160/320MHz）以前全部丢弃，
列表上只留一个 `ch11` —— 用户看不出 20MHz 和 160MHz 的差别。

新增 `ScanDetail` 承载这些**纯展示**字段，按 BSSID 旁挂在 `Scanner` 上，
**刻意不塞进 `NetRecord`**：`NetRecord` 是判定链的载体，每多一个字段
就多一处可能出错的地方，展示字段不能污染判定。

API 30+ 才有的方法走反射 + 静默降级，拿不到就显示空，不猜、不崩。

### 3. 信道建议终于有字了

`ChannelAnalyzer` 早就算出 `recommended24` / `recommended5`，但结果
只喂给 `ChannelBars` 画图 —— 图上那条绿色高亮没有任何文字说明，
用户得自己悟「绿的是最空的」。

现在图下方直接给结论：换哪条信道、当前那条有几个 AP 占着。
某频段没有数据就不显示对应行，不用「无数据」占位。

### 回归防线：诱饵行测试（`DecoyLineTest`）

今天实拉 `cmd wifi status` 时抓到一条**每台机器每次都会出现**的诱饵行：

```
WifiInfo: SSID: "B212", ..., Supplicant state: COMPLETED, IP: /192.168.1.2, ..., Net ID: 666
NetworkCapabilities: [ ... TransportInfo: <SSID: <unknown ssid>, ..., IP: /192.168.1.2,
                       Supplicant state: COMPLETED, ..., Net ID: -1 ...> ... SSID: "B212" ...]
```

第二条是 `NetworkCapabilities` 内嵌的 `TransportInfo`，SSID 显示为
`<unknown ssid>`、Net ID 是 -1，**但它同样带 COMPLETED 和有效 IP**。
任何「扫全文找关键词」的判定都会被它骗到。历史上真出过事故
（系统弹「无法连接到 BTWIFL_0923」，App 却报「已连上」）。

新增 10 项测试钉死这个行为：诱饵行在前 / 在后 / 只有诱饵行 /
把 `<unknown ssid>` 当目标，四种情况 + null/空串安全。

### 测试

`273 -> 307` 项全过（新增 `DecoyLineTest` 10 项、`SsidGroupTest` 24 项）。

---

## [1.6.0] - 2026-10-11

## [1.5.0] - 2026-10-11

**只保留 Root 模式，去掉 Shizuku 与免 Root。**

Shizuku 通道的 `cmd wifi` 字符串命令不稳定（会被 shell 转义/ROM 差异吞掉，
导致 netId 建不出来）、免 Root 在 Android 13+ 基本不可用。与其让普通用户
在三者之间踩坑，不如只留一条验证过能用的路：**Root + cmd wifi**。

### 改动

- `Prefs.mode()` 恒返回 Root 模式
- 设置页移除三个模式按钮，改成一行「本版本仅支持 Root 模式」说明
- 连接动作统一走 `cmd wifi connect-network`（Root 下本机实测可用）

判定不变：status「SSID + COMPLETED + IP」为主，日志「associate 之后
Key negotiation completed」为辅。

测试 275 项全过。

---

## [1.4.1] - 2026-10-11

**Shizuku 模式改用 binder 直调，绕开 `cmd wifi` 字符串命令。**

你另一台手机的连接自测里，【5/6】显示「新建配置 netId: -1」——
命令发出去了，但系统根本没建出目标配置。实测「连一个不存在的 SSID」
配置都能建出来（netId 不会是 -1），所以 netId=-1 只可能是
`cmd wifi connect-network` 这条字符串命令**被 shell 转义/ROM 差异吞掉了**。

`cmd wifi` 在不同 ROM 上行为不一、对 SSID/密码里的特殊字符敏感。
这是最大不稳定源。

### 改动

Shizuku 模式下，连接动作从「shell 字符串命令」改成 **binder 直调**：

    IWifiManager.addOrUpdateNetwork(WifiConfiguration) → 返回 netId
    IWifiManager.enableNetwork(netId, true)             → 发起连接

这是参考项目 bszapp 的核心做法：把 WifiConfiguration 对象直接交给系统，
不经 shell 拼接，SSID/密码里有什么字符都不影响。netId 直接拿到。

Root 模式仍走 `cmd wifi`（本机实测可用）。

### 判定不变

仍是双保险：status 的「SSID + COMPLETED + IP」为主，
日志「associate 之后 Key negotiation completed」为辅。

测试 275 项全过。

---

## [1.4.0] - 2026-10-11

**这版的目标：让一个普通用户装上去就能用，不再需要懂 root / Shizuku。**

### 1. 执行模式自动选择（修「没 root 的手机默认 Root 模式」）

以前默认值是 Root 模式，没 root 的手机一装上就是错的模式，点开始必失败，
还以为是密码不对。现在**首次启动自动探测**，按可用性排序：

   Root 可用 → Root；否则 Shizuku 就绪 → Shizuku；否则免 Root

用户手动选过才尊重手动选择，不再有「默认值害人」。

### 2. 判定：去掉时序敏感的 netId 阻断

上一版要求「连接的 netId == 命令后 400ms 取到的 netId」，那个值取不到时
是 -1，会让**所有**候选永远判不成功（实机：密码正确但 12 秒超时）。
现在归因改由两道前置闸门保证（命令前配置已删净 + 命令前未连着目标），
netId 只作加分记录，不再阻断。

### 3. 恢复参考项目（bszapp）验证过的日志判据

- 成功加速：日志出现「Trying to associate with SSID 'X'」且随后
  「WPA: Key negotiation completed」→ 命中
- 失败加速：日志出现「4-Way Handshake failed」或「CTRL-EVENT-ASSOC-REJECT」
  → 直接判密码错，不用空等超时

前提：命令发出前 `logcat -c`，读到的都是本次的行。

### 4. 连接自测改成「分 6 步报告」

设置页的「连接自测」现在逐步输出：权限 → 通道 → 清配置 → 断开 →
发命令 → 观察 15 秒（每秒 status 摘要），最后给结论。
用户报障时一眼看到卡在哪一步，不再只有一句笼统的成败。

### 判据汇总（双保险）

| 层 | 条件 |
|---|---|
| 主：status | SSID==目标 && Supplicant state: COMPLETED && IP 有效 |
| 辅：日志 | 目标 associate 之后 Key negotiation completed |

失败信号：4-Way Handshake failed / CTRL-EVENT-ASSOC-REJECT。

测试 275 项全过（16 个测试类）。

---

## [1.3.0] - 2026-10-11

**判定链推倒重来：只剩一条硬判据 —— 4-Way Handshake 完成。**

前面几个版本一直在「打补丁」：日志判据、网络回调判据、WifiInfo 判据、
netId 校验……每条都能被「系统回连别的已保存网络」满足，于是补丁越加越多，
假阳性还是漏。实机反复出现：自己的 2.4G 网、邻居家的网，都在第一条
`12345678` 上被判成功。

这次不再补，而是**砍到只剩一条**。

### 唯一判据

判定「密码对不对」的本质是 **4-Way Handshake 有没有完成**。
密码错误时握手必然失败，wpa_supplicant **永远到不了**
`Supplicant state: COMPLETED`。这是系统对「密钥协商成功」的宣告。

四个条件必须**同源于同一行 `WifiInfo`**，缺一不可：

| 条件 | 含义 |
|---|---|
| `SSID == 目标` | 是我们要连的那个网 |
| `Supplicant state: COMPLETED` | 4-Way Handshake 完成 = 密码正确 |
| `IP: /x.x.x.x`（非 0.0.0.0） | DHCP 成功 = 真的通了 |
| `Net ID == 本条新建的 netId` | 归因到本次候选，不是旧连接/回连 |

四者同行同源，**无法被「连上了别的网络」伪造**。

### 删掉了什么

- 判据 A（状态机日志）、C（NetworkWatcher）、D（WifiInfo）
  —— 全砍。它们在 Root 下能「加速」，但同样会被回连满足，是假阳性来源。
- 原则改为：**宁可漏判（把对的判成没连上），也绝不误判。**

### 新增

- `SupplicantParser`（纯逻辑，可离线测试）：解析 WifiInfo 行的
  SSID / state / IP / netId，并提供 `isTargetConnected()`
- `SupplicantParserTest` 25 项：含「回连别的网络不算命中」「握手未完成不算」
  「0.0.0.0 不算有效 IP」「含空格 SSID」等关键场景

### 实机验证（B214）

| 场景 | 结果 |
|---|---|
| 正确密码 12345678 | 800ms 命中，netId 642 == 642 → **判成功** |
| 错误密码 00000000 | 12 秒内从未出现「B214 + COMPLETED」，回连 B217 → **不判成功** |

测试：16 个测试类共 **275 项**全过。

---

## [1.2.5] - 2026-10-11

**修「假阳性」的最后一环：SSID 含空格时净检被静默绕过。**

用户和朋友实测：自己的 2.4G 网络、邻居家的网络，用不含正确密码的字典
跑，第一条 `12345678` 都被判成功 —— 实际上连不上。

### 真凶

`cmd wifi list-networks` 的输出是 `<netId>   <SSID>   <security>`。
解析一直用 `split("\\s+")` 取 `parts[1]` 当 SSID ——
**SSID 里只要有空格**（"My Net 5G"），就只能取到 "My"，匹配失败。

后果是连锁的：
- `netIdOfTarget()` 返回 -1 → 「旧配置没清干净」的净检**被静默绕过**
- `forgetTarget()` 同样匹配不到 → **配置根本没删掉**
- 系统随后拿**已保存的旧密码**连上（甚至只是保持原有连接）
- 判定看到「连着目标」→ 判成功 ✗

### 改动

- 新增 `ListNetworksParser`（纯逻辑，可离线测试）：
  取开头的数字当 netId，余下部分**按前缀匹配 SSID**，并要求 SSID 后
  紧跟空白（避免 "123" 误配 "1234..."）
- `CrackEngine` 与 `CrackService` 里两处重复的解析全部改走它
- **`forgetTarget` 收归引擎**（`forgetTargetByShell`）：
  以前由外部 `ShellChannel` 实现，服务里做了回读校验、
  自检和连接自测里却是**空实现**，行为不一致。现在谁调都一样，
  且删除失败时本条直接判 UNKNOWN
- `currentSsid()` 改为**优先走 `cmd wifi status`**：
  缺定位权限时 App 侧恒返回 `<unknown ssid>`，会让基线断开确认、
  「命令前不是目标」等防护静默失效
- 任务开始时**重置一次 WiFi**，清掉 WPA2 PMKSA 密钥缓存
  （缓存会让错误密码也可能连上）

### 测试

新增 `NetIdLineTest` 16 项（含空格 SSID、前缀误配、表头、垃圾行）。
全部 15 个测试类共 **250 项**通过。

---

## [1.2.4] - 2026-10-11

**修「不主动申请定位权限」。**

用户反馈：软件不会主动索取定位权限，有些手机上因此拿不到 SSID、
扫描为空、免 Root 连接直接 SecurityException。

原因：权限申请只在 `onCreate` 里跑一次。有些 ROM 在这个时机
Activity 还没真正可见，系统会把请求丢掉；用户一旦拒绝过，
后面再也不会弹窗，界面上也看不到任何提示。

### 改动

- **`onResume` 里复查并重新申请**：每次回到前台都检查一次，
  用户刚从系统设置里打开权限也能立刻生效
- **设置页新增「权限」区块**：
  - 逐项列出 `✓/✗ 定位`、`✓/✗ 附近设备（Android 13+）`
  - 提示「系统定位总开关也要打开」
  - 「申请缺失的权限」按钮 —— 强制申请一遍，不依赖之前问没问过
  - 「打开系统『应用信息』页」按钮 —— 用户勾过「不再询问」时，
    直接跳到系统设置手动开
- 权限请求回调里刷新状态行

### 为什么定位权限这么关键

- Android 12 及以下：**没有定位权限，扫描结果里拿不到 SSID/BSSID**
- Android 13+：`NEARBY_WIFI_DEVICES` 之外仍需要定位权限
  （本项目为了拿完整 SSID **刻意不加** `neverForLocation` 标志）
- 免 Root 模式的 `requestNetwork`：缺定位权限直接 `SecurityException`
- 判定层读 `WifiInfo.getSSID()`：缺权限永远返回 `<unknown ssid>`

测试 234 项全过。

---

## [1.2.3] - 2026-10-11

**堵住最后两条弱判据：watcher 与 wifiinfo 现在也必须过 netId 校验。**

用户新截图里关键一行：

   候选 password 已连上（依据: wifiinfo）

而系统弹窗明明白白写着「无法连接到 WLAN 网络 BTWIFL_0923」——
系统说连不上，App 却判了成功。问题出在判据 D（WifiInfo 本地 API）：

    WifiManager.getConnectionInfo().getSSID() 在「正在连接」时会瞬时
    指向目标网络名，这并不代表连上了。

它当时只看「当前 SSID == 目标 且 与命令前不同」，没有 netId 约束，
于是把一次失败的连接读成了成功。

### 改动

- **判据 D（wifiinfo）**：增加 `targetNetId > 0 && roundNetId == targetNetId`
- **判据 C（watcher）**：同上
- **`currentNetId()` 改为优先读 `cmd wifi status` 的 Net ID** —
  App 侧 `WifiInfo.getNetworkId()` 在连接中会返回 -1 或过期值，
  而判定最需要在那一刻拿到真实 netId
- 同一轮 `cmd wifi status` 的结果缓存复用（判据 B 读一次，C/D 直接用），
  避免每轮多起两次 shell

### 现在的四条判据，全部带 netId 硬校验

| 判据 | 条件 |
|---|---|
| A 状态机日志 | 日志出现目标 L2ConnectedState **且** status 的 Net ID == 本次 netId |
| B status | connected to 目标 **且** Net ID == 本次 netId |
| C watcher | 事件出现 **且** 本轮 Net ID == 本次 netId |
| D WifiInfo | 当前 SSID 是目标 **且** 本轮 Net ID == 本次 netId |

### 实机验证（B209 错误密码 00000000）

```
t=1..5s  Wifi is not connected        （status 里连 connected to 都没有）
t=6s     connected to "B214" / Net ID 631   （回连别的网络，≠ 目标 netId 635）
```

→ 四条判据全部无法成立 → 正确判为「未连上」。

测试 234 项全过。

---

## [1.2.2] - 2026-10-11

**修掉「4 个不同网络都在第 1 条 password 就判成功」的假阳性。**

用户实测截图：MIFI-4427 / BTWIFL_0923 / ChinaNet-3ad7 / 123，
四个毫不相关的网络，全部在第 1 条候选 `password` 上显示「已破解」。

根因是判定链上有三个口子，全在「当前状态」上做了过强的推断：

1. **「现在连着目标」直接判成功**
   系统回连、旧连接残留、缓存凭据……都会让这个条件为真，
   但它们跟当前候选毫无关系。**该分支已改为 UNKNOWN。**

2. **日志判据没有归因校验**
   只要日志里出现目标的 `L2ConnectedState` 就算命中。
   旧配置/缓存连上时同样会打这条日志。**现在必须再通过
   `status` + netId 交叉验证**（netId 必须是本次新建的）。

3. **netId 校验形同虚设**
   旧写法 `targetNetId < 0 || nowNetId < 0 || nowNetId == targetNetId`，
   任一边拿不到就放行。**现在要求 `targetNetId > 0 && nowNetId == targetNetId`。**

另外新增一道闸：**每条候选前回读验证目标配置已清除**
（`list-networks` 里目标不得还挂着 netId）。配置没清干净时，
系统会拿已保存的正确密码连上 —— 此时本条直接判 UNKNOWN，
不再污染结果。

### 现在的判据链（三条同时成立才算命中）

```
① 命令前：list-networks 里目标无 netId（配置确实清干净了）
② 命令后：list-networks 里目标的 netId = N（本次新建）
③ status：connected to "目标" 且 Net ID == N
```

这三条串起来，唯一可能的解释就是「本条候选创建的配置连上了目标」，
回连别的网络、旧配置复用都会被挡在外面。

### 实机验证（自家网络 B209，密码 12345678）

| 场景 | 命令前配置 | 命令后 netId | 最终 status | 判定 |
|---|---|---|---|---|
| 正确密码 | 0 | 633（新） | connected to "B209" / Net ID 633 | **成功** |
| 错误密码 00000000 | 0 | 634（新） | connected to "B214" / Net ID 631 | **不命中** |

测试 234 项全过。

---

## [1.2.0] - 2026-10-11

**新增「连接自测」与「导出日志」——一键定位卡在哪一层。**

用户反馈「诊断看着都正常，但正确密码仍判不成功」。光看结论分不清是
「命令没发出去」「连上了没识别到」还是「根本没连上」。这次给两个工具。

### 设置页新增两个按钮

- **连接自测**：填 SSID + 密码，真的发一次连接命令，然后输出：
  完整环境诊断、`verdict`（SUCCESS / AUTH_FAIL / UNKNOWN / ERROR）、
  **依据**（wifistate / status / watcher / wifiinfo）、耗时与详情
  （详情里带 `[层: 日志N/可读 · statusN/通 · 事件N]`）。
- **导出日志**：把最近一次运行日志复制到 Download 目录，直接可分享。

### 日志位置

`/sdcard/Android/data/io.github.wlmosv_png.wpaforge/files/logs/WPAForge-log-*.txt`

### 澄清

**Shamiko 是隐藏 root 的模块，与 WiFi 连接判定无关。** 没 root 的设备
只能用 Shizuku 或免 Root；Shizuku 服务未启动/未授权时通道就是不通的，
环境诊断会在「③ 执行通道」直接指出。

---

## [1.1.9] - 2026-10-11

**加了完整环境诊断，一眼看出卡在哪一层。**

### 新增 Emoji 环境诊断（`EnvDiagnostics`）

任务开始时自动跑一遍并写进日志，覆盖：
- **设备环境**：厂商/型号、Android 版本、API、安全补丁、ABI
- **应用权限**：定位 / 附近设备 / WiFi 状态 / 网络状态 逐项 ✔✗
- **执行通道**：
  - Shizuku 模式 → 是否安装、服务是否运行、**是否已授权本应用**、服务版本
  - Root 模式 → su 是否可用、返回的 uid
  - 免 Root 模式 → API 是否满足
- **shell 通道实测**：`cmd wifi status` 是否有输出、耗时；`logcat` 是否可读
  （决定能不能用「状态机日志」判据层）；`list-networks` 是否可用
- **判定信号**：WifiInfo 当前 SSID 是否读得到（缺定位权限会读不到）

自检入口不变：**设置页那行「执行方式: …」长按**，弹出的内容里现在包含完整诊断。

### 判定分层日志

每条候选结束后，未命中也会在候选流里带上该条的**分层证据**：
```
[层: 日志12/可读 · status8/通 · 事件0]
```
一眼看出是哪层没工作（比如 Shizuku 下「日志不可读」是正常的，
但若「status 断」就说明通道真的没通）。

### 重要说明

**Shamiko 是隐藏 root 的模块，与 WiFi 连接判定完全无关。**
没 root 的手机不能用 Root 模式，只能用 Shizuku 或免 Root；若 Shizuku
服务没启动或没授权，通道就是不通的 —— 新诊断会直接指着这一行告诉你。

---

## [1.1.8] - 2026-10-11

- 任务开始时打印完整环境诊断（见 1.1.9，功能同批加入）。

## [1.1.7] - 2026-10-11

**修掉「密码对却判不算命中」的真凶：复验一票否决 + 上一条连接残留造成的假阳性。**

### 移除「断开重连」式复验（关键）

之前命中后会再做一次复验：断开 → 用同一密码重连 → 只有这次也成功才算命中。
实测发现它弊大于利：

- 主判定用的是**四层硬证据**（状态机日志 / status+netId 绑定 / 网络事件 /
  WifiInfo），其中 netId 由系统分配、对不上就不算命中，归因已经足够严密；
- 复验要「断开再连一次」，**会打断用户当前的网络**；
- 部分路由器/AP 对短时间内的快速重连有退避，**正确密码也会「复验失败」** ——
  用户看到的就是「明明连上了却说不算命中」。实机日志：
  `候选 12345678 看起来连上了，正在复验… → ✗ 复验失败（14386ms）`。

现在：**命中即命中**，立刻结束并报成功；复验相关代码保留但不再调用。

### 修上一条连接残留导致的假阳性

`forget-target` 之后系统可能仍保持连接。此时对**错误密码**发命令，
判定看到「连着目标」就会误判成功。实机复现：B214 用正确密码 12345678
连上后，紧接着的 `88888888` 被判「看起来连上了」。

修法：每条尝试前，若当前正连着目标，**先真正断开并确认断开**
（`disconnectAndVerify`）再发命令；断不开则本条判 UNKNOWN 而不是成功。
正常情况（连着别的网络）零额外开销。

### 判定归类修正

- 通道活着（`cmd wifi status` 可读）时没连上 → `AUTH_FAIL`（密码错），
  不再一律 UNKNOWN；
- 连「尝试」都没有且通道无响应 → `UNKNOWN`（通道问题）。

### 诊断增强

- **每次任务自动写日志文件**：
  `/sdcard/Android/data/io.github.wlmosv_png.wpaforge/files/logs/WPAForge-log-*.txt`
- 命中时在候选流里显示**判定依据**（wifistate / status / watcher / wifiinfo）。
- 不再把 UNKNOWN 的 detail 覆盖成固定文案 —— 引擎算出的真实原因原样透出。

### 测试

234 项全部通过（新增 StatusParseTest 18 项、WifiStateLogTest 19 项）。
实机验证：正确密码 12345678 连上 B214；错误密码 88888888 不连上。

---

## [1.1.1] - 2026-10-11

**判定换血：不再依赖系统回调，改用 WiFi 状态机日志作为主判据。**

读透了参考项目（bszapp/android-wifi-pojie v3.x）的实现后做的架构调整。
参考项目用 wpa_supplicant 的 `WPA: Key negotiation completed` 判成功，但实测
本机（Color OS 15 / Android 15）**不输出这一行**，所以换用本机确实存在的证据。

### 新增

- **`WifiStateLog`**：解析 `WifiClientModeImpl` 状态机日志。
  - `ClientModeImpl$L2ConnectedState ... "SSID" AA:BB:CC:...` → **已连上该 AP**（成功判据）
  - `ClientModeImpl$ConnectableState ... "SSID"` → **正在尝试**（区分「没试」和「试了失败」）
  - 关键设计：失败后系统**回连别的已保存网络**时，`L2ConnectedState` 那行**不带 SSID**。
    只有 SSID 明确的连接才算命中，从根上排除「连上了别的网络」造成的假阳性。

### 修复（判定链）

- **主判据换成状态机日志**：`tryOneShell` 每轮读一次 `WifiClientModeImpl`，
  发现目标 SSID 的 `L2ConnectedState` 即判成功。之前依赖 `NetworkCallback`，
  而本机回调经常不触发或拿不到 SSID，导致**密码正确也判不出**。
- **三重印证**：状态机日志 / NetworkWatcher 事件 / `WifiInfo` 当前 SSID 任一确认即成功。
- **归因加固**：记录命令前的 SSID，只有当“当前连着目标且与命令前不同”才算命中，
  避免把命令前就存在的连接算到本条候选头上。
- **归类修正**：结束时「见过尝试但没连上」判 `AUTH_FAIL`；
  **「连尝试都没见到」判 `UNKNOWN`** 而不是 AUTH_FAIL —— 那是通道问题，
  不该把正确密码误报成密码错误。

### 实测验证（真机，非推测）

```
正确密码 12345678 → ConnectableState "B209" → L2ConnectedState ... "B209" 28:93:7d:...  ✓ 命中
错误密码 00000000 → ConnectableState "B209" → 无 B209 的 L2ConnectedState，回连 211    ✓ 不误判
```

### 测试

- 新增 `WifiStateLogTest` 15 项（含真机日志样本、回连场景、含空格 SSID）。
- 全部 13 个测试类共 **214 项** 全通过。

---

## [1.1.0] - 2026-10-11

- 去掉 `tryOneShell` 中 `MIN_HIT_MS` 时间门槛。用户日志证明目标已产生可用事件，
  却因「间隔 < 1.5 秒」被拒 → 误判 UNKNOWN，导致正确密码被跳过。
  归因已由 `firstAvailableAfter(ssid, commandAt)` 保证，门槛多余且有害。

## [1.0.4] - 2026-10-11

- 修 `tryOneShell` 里事件时间戳固定导致永远超时判 AUTH_FAIL 的 bug。

## [0.6.0] - 2026-10-11

**Shizuku 模式真正可用了。** 之前它显示「服务未运行」，而 Shizuku 应用里
明明显示 WPAForge 的开关是打开的 —— 根因是依赖不完整，不是权限问题。

### 修复（根因）

- **缺 `shizuku-aidl.jar`**：`rikka.shizuku.Shizuku` 的静态初始化块里有一句
  `SHIZUKU_APPLICATION = new IShizukuApplication(){...}`，而
  `moe.shizuku.server.IShizukuApplication` 这一系列 AIDL 类**不在 `shizuku-api.jar` 里**
  （官方把它拆成独立的 `dev.rikka.shizuku:aidl` 构件）。
  结果：`Shizuku` 类 `<clinit>` 直接 `NoClassDefFoundError`，
  **每一次 `pingBinder()` 都在类加载阶段就失败**，被 catch 后返回 false，
  界面只能显示「服务未运行」。
  现在补上 `aidl-13.1.5` 的 16 个类（`IShizukuApplication` / `IShizukuService` /
  `IRemoteProcess` / `IShizukuServiceConnection` 及其 Stub）。
- **binder 是异步推来的，却只在需要时查一次**：Shizuku 的 binder 通过
  ContentProvider 异步交给客户端。应用启动时服务还没起来（或刚重启过），
  `pingBinder()` 就一直 false 且**不会自己重试**。
  现在在 `Application.onCreate` 就注册 `addBinderReceivedListenerSticky`
  —— sticky 版在注册时若 binder 已就绪会**立即回调**，之后服务重启还会再回调。
- **授权结果回调走错了 API**：Shizuku 的授权结果是
  `addRequestPermissionResultListener`，不是 `Activity.onRequestPermissionsResult`。
  上一版接错了地方，授权状态永远不会刷新。
- **补全授权流程**：切到 Shizuku 模式现在会走完整链路 ——
  没装 → 给下载指引；装了没启动 → 一键跳 Shizuku 应用；没授权 → 直接弹授权框。

### 新增

- **Shizuku 通道自测**：启动时等 binder 就绪后真跑一条 `cmd wifi help`，
  结果写进启动自检。现在那份文件里会直接写着
  `Shizuku 通道实测: 可用（cmd wifi connect-network 已确认）` ——
  「能 ping 到 binder」和「能执行命令」是两回事，自测把后者也验了。
- **设置页模式状态可点击重测**，并带上模式名前缀，不会再出现
  「卡片写 Root、状态行说免 Root」的误读。

### 验证

本机（OnePlus PJX110 / Android 15 / Shizuku 13.6.0）实测输出：

```
-- 特权通道 --
  Shizuku 服务: 在
  Shizuku 授权: 已授权
  Shizuku 版本: 13
  Shizuku 通道实测: 可用（cmd wifi connect-network 已确认）
  特权扫描通道可用: 是
```

---

## [0.5.7] - 2026-10-11

### 修复（三种执行模式）

- **Shizuku 模式根本没有授权入口**：`ShizukuRunner.requestPermission()` 写了却从未被调用，
  `onRequestPermissionsResult` 也没有处理 Shizuku 的回调。表现是——选了 Shizuku、
  点开始，永远停在「尚未授权本应用」，而界面上**没有任何地方能触发授权**，死循环。
  现在切到 Shizuku 会自动走完整流程：没装→给下载指引；装了没启动→可一键跳到
  Shizuku 应用；没授权→直接弹系统授权框；授权结果回写到界面。
- **Shizuku 通道命令被错误包了一层 su**：`RootProber.execAsync()` 在 Shizuku 分支
  用 `String.join(" ", {"su","-c",X})` 拼出 `su -c X` 丢给 ShizukuRunner。
  Shizuku 本来就是 shell 身份、**没有 su**，命令必然失败。现在会剥掉 su 包装，
  只把真实命令交给 shell 身份执行。
- **免 Root 模式的失败原因全部丢失**：`addNetworkSuggestions` 返回非成功时只写
  logcat，界面上永远只有一句「本批未成功」。现在会把系统状态码翻成人话
  （权限缺失 / 重复条目 / 系统拒绝 / WEP 不支持）直接显示在候选流里。

### 改进（设置页与布局）

- **设置页补齐第三个模式**：之前只有「Root 模式」和「免 Root」两个按钮，
  Shizuku 只能从破解页的「执行方式」里换，用户在设置里根本找不到。现在是三个并排。
- **模式可用性实时检测**：设置页当前模式下方新增一行状态，直接显示
  `✓ Root 通道已就绪` 或 `✗ 尚未授权本应用` —— 不用点开始就知道能不能跑。
- **破解页顶部不再糊成一团**：进度条从状态卡里移出来单独放，并且**默认隐藏**，
  真正开始跑才出现。之前还没开始就画一个孤零零的「0%」，跟三行文字挤在一起。

---

## [0.5.5] - 2026-10-11

### 修复

- **扫描结果为空（根因）**：`NEARBY_WIFI_DEVICES` 曾带 `android:usesPermissionFlags="neverForLocation"`。
  该标志让系统认为本应用不需要位置信息来推断设备，于是在部分 ROM（实测 ColorOS 15）上
  直接把扫描结果里的 SSID\/BSSID 抹掉，返回 0 条且**不报任何错**。
  去掉该标志后 `getScanResults` 从 0 条恢复到 20+ 条。
- **观测页单点依赖**：以前只走 `WifiManager`，一旦拿不到就彻底空白。
  新增特权降级通道 —— 普通 API 无结果时自动通过 root\/Shizuku 执行
  `cmd wifi list-scan-results`（破解功能本就在用的通道），实测可取 24 条。
- **诊断静默**：扫描失败以前只显示「还没扫描到网络」。
  现在把真实原因（权限缺失 \/ WiFi 关闭 \/ 系统节流）直接印在界面上。
- **日志目录不可写**：`\/sdcard\/Download` 在 scoped storage 下对本应用只读，
  覆盖写入会 `EEXIST` 失败。日志改到应用私有外部目录，任何 ROM 上必然可写。
- **版本号显示错误**：设置页与关于页硬编码 `WPAForge 0.5.0 (5)`，
  与实装版本长期不一致。现统一由 `Ver` 类从 `PackageManager` 读取真实
  `versionName`\/`versionCode`，不再有任何手写常量。

### 新增

- **启动自检**：每次启动写一份
  `Android\/data\/<pkg>\/files\/logs\/startup-last.txt`，
  记录权限、WiFi 状态、扫描条数、特权通道可用性 —— 排查不用再靠复述现象。
- **特权扫描解析器**：解析 `cmd wifi list-scan-results` 文本输出，
  支持中文 SSID、含空格 SSID、隐藏网络、5G 频段；含 21 项测试。
- **信道占用横向条**：2.4G 全信道横排，条长表示拥挤度，按拥挤度分档配色（绿→橙→红），
  最空信道标「推荐」。
- **三层分段进度条**（`StagedProgress`）：破解是「整个字典 → 当前批次 → 当前候选」
  的嵌套过程，单条进度条语义会漂。现把三层同时画在一根轨道上（外暗内亮），
  命中后整条转绿。
- **候选流可折叠**：标题行可点，展开占满剩余空间，收起只留最近 5 行，
  把空间让给队列卡片；标题行实时显示行数。
- **本机已存 WiFi 独立卡片**：从设置页「工具」区提到**观测页**，
  显示已保存网络数与弱口令数（弱口令标红），点击查看明细；
  结果缓存在内存，不重复读 root。

### 改进

- **字典页操作收拢**：原两行六个大按钮占掉屏幕上部一整块，
  而六个功能里四个一周用不到一次。现全部收进右下角悬浮按钮（FAB）的弹窗，
  列表直接顶到标题下方。

### 测试

```
SelfTest        36 \/ 36   加密算法（RFC 3174 \/ 2202 \/ 6070 向量）
PrivScanTest    21 \/ 21   特权扫描输出解析
RuleTest        25 \/ 25   规则字典解析与展开
SortTest        14 \/ 14   智能排序
TargetDictTest  17 \/ 17   目标派生
E2ETest         10 \/ 10   握手比对端到端
------------------------ 合计 123 项全过
```

---

## [0.5.0] - 2026-10-10

**正式命名 WPAForge**（原 NetScope）。

### 新增

- **目标派生字典**：按 SSID / BSSID 现场生成候选。7 个类别（SSID 原文与变形、数字族、SSID+数字、BSSID 尾号、字母部分、SSID+字母、片段组合）轮流交错合并，保证前几十条覆盖所有类别
  - 对不足 8 位的片段自动补足（WPA 强制 8 位，但用户常想设 6–7 位）
  - 实测 `FAST_E972` 生成 547 条
- **智能排序**：按目标特征给候选打分重排。SSID 匹配 +900、数字串 +350、BSSID 尾号 +320、高频弱密码 +260
  - 1771 条排序耗时 28ms
  - 不增删候选，只改顺序
- **断点续跑**：每个任务记录 `offset`，进度实时存盘。暂停后从原位置继续
- **多目标队列**：排队自动执行，每项可单独暂停 / 继续 / 移除
- **前台服务**：后台运行，通知栏显示进度，可在通知上暂停/停止
- **破解记录**：每次破解自动落盘（成功/失败、字典、条数、耗时）
- **结果导出**：完整记录 + 纯密码表两种格式
- **本机已存 WiFi 自查**：读取系统配置中的已保存密码，按 0–100 打分给出弱密码评级
- **关于页**：独立页面，作者卡片 + 项目介绍
- **在线字典**：10 个公开来源（SecLists 等），边下边过滤 + 去重
- **内置字典**：8 个基础字典打包进 APK，首次启动释放
  - 不覆盖用户已改过的文件，带版本标记
- **旧目录自动迁移**：从 `NetScope-dict` 迁移到 `WPAForge-dict`

### 改进

- **新图标**：「靶心 + 穿刺箭头」自适应图标，五档密度，48px 下仍可辨识
- **字典管理界面重设计**：功能按钮从横向滚动改为两行三列，全部可见
- **队列卡片重做**：状态徽章（进行中/已暂停/待处理/已破解）+ 进度条 + 卡片底色随状态变化
- **弹窗全部自绘**：`NetDialog` 替代系统 `AlertDialog`，圆角胶囊按钮
- **停止按钮状态管理**：未运行时禁用，避免误点

### 修复

- **`ForegroundServiceStartNotAllowedException`**：Android 12+ 禁止从后台启动前台服务，会直接崩溃。现用 try/catch 捕获并降级为普通后台服务
- **`requestNetwork` 缺权限**：缺 `CHANGE_NETWORK_STATE` 导致 `SecurityException`
- **`removeCapability(NET_CAPABILITY_INTERNET)`**：错误的参数组合，导致请求被系统拒绝
- **假成功**：目标网络的旧配置被复用，导致传入任意密码都显示成功。现在每条尝试前先 `forget-network`
- **配置误删**：`cleanupConfig` 用 `contains` 匹配 SSID，会误删用户真实配置。改为精确匹配且不删除
- **停止按钮无响应**：`cancel()` 只设标志位，工作线程卡在阻塞调用里。改为记录子进程并 `destroyForcibly`
- **组包缺 STORED**：`AndroidManifest.xml` 与 `resources.arsc` 被压缩，Android 会拒绝安装。三者都改为 `zip -0`
- **R.java 未编译**：aapt2 生成的 `R.java` 从未进入 javac 源码列表，一旦引用资源就编译失败
- **资源未重编**：新增图片资源后未重跑 aapt2，导致 `R.drawable` 找不到

### 测试

```
SelfTest        36 / 36   加密算法（RFC 3174 / 2202 / 6070 向量）
RuleTest        25 / 25   规则字典解析与展开
E2ETest         10 / 10   握手比对端到端
SortTest        14 / 14   智能排序
TargetDictTest  17 / 17   目标派生
```

---

## [0.4.0] - 2026-10-10

- 新增关于页（作者卡片、项目介绍）
- 新增本机已存 WiFi 自查
- 新增破解记录与导出
- 加入作者头像（GitHub 头像）

## [0.3.0] - 2026-10-10

- 新增在线字典下载（10 个公开来源）
- 新增智能排序
- 新增字典导入 / 合并 / 编辑 / 统计
- 修复字典导入文件名丢失

## [0.2.0] - 2026-10-10

- 新增规则字典（区间生成：前缀/后缀/起始/末尾/步长/进制）
- 新增字典管理页
- 移除 500 条上限，支持全量破解
- 界面圆角化
- 修复停止按钮无响应

## [0.1.0] - 2026-10-10

首个可用版本。

- 周边网络扫描 + 信道分析
- 自绘雷达图与信号柱状图
- WPA 密钥派生（手写 SHA-1 / HMAC / PBKDF2 / PRF-512）
- 字典生成器
- 逐条连接尝试（`cmd wifi`，root）
- 实时候选流与进度
