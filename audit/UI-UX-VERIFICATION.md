# UI / UX 验证（1.9.85）

**日期**：2026-12-05
**设备**：当前设备（1080×2376），虚拟屏验证
**约束**：不检查其他分辨率，不修改手机显示设置
**安装版本**：1.9.85 (181)，覆盖安装成功

---

## 1. 弹窗统一：13 处 → 0 处

### 1.1 静态证据

```bash
$ grep -rn "new android.app.AlertDialog.Builder" \
    app/src/main/java --include=*.java | grep -v Test | wc -l
0
```

NetDialog 用量：

| 文件 | 处数 |
|---|---:|
| `MainActivity.java` | 33 |
| `DictActivity.java` | 3 |

### 1.2 真机截图：设置 PIN

**观察 id**：`o252`（虚拟屏，1080×2376）

| 检查项 | 实测 |
|---|---|
| 容器背景 | 琥珀深色卡片（`AmberTheme.CARD`） |
| 圆角 | `RADIUS_CARD` + `EDGE` 0.8dp 描边 |
| 标题 | 左对齐「设置 PIN」，`FS_TITLE` |
| 输入框 | `EditText`，`password=true`（**掩码生效**），hint「新 PIN（数字）」 |
| 提示行 | 「至少 4 位数字」 |
| 按钮 | 「取消」`[121,1334][527,1469]` + 「确定」`[551,1334][958,1469]`，等分整行 |
| 按钮样式 | 取消 = `BTN_NEUTRAL`（暗底）；确定 = `BTN_PRIMARY`（琥珀主色） |
| 窗口高度 | 内容自适应，不撑满屏（顶部 y=925，底部 y=1469） |
| 系统 view_id | **无** `alertTitle` / `message` / `button1/2/3` → 确认非系统 AlertDialog |

**结论**：与「选择字典」弹窗完全同构，视觉语言一致。

### 1.3 对照：1.9.84 之前的样子

1.9.84 首装时（`o236`）「按目标派生」弹窗的节点树：

```
index 0  "按目标派生"    view_id = android:id/alertTitle
index 1  "当前目标: B214..."  view_id = android:id/message
index 2  "重新选"   view_id = android:id/button3
index 3  "取消"     view_id = android:id/button2
index 4  "就用这个" view_id = android:id/button1
```

系统 Material 浅色卡片 + 系统圆角 + 三按钮挤右下。

1.9.84 修复后（`o247`）：琥珀深色卡片 + 靶心图标目标卡 + 三按钮等分，
无任何系统 `view_id`。

### 1.4 逐处处置与理由

| # | 位置 | 类型 | 处置 | 理由 |
|---|---|---|---|---|
| 1 | 修改 PIN | 表单 | `addNumberPasswordField` | 保留数字+掩码 |
| 2 | 设置新 PIN | 表单 | 同上 + `setPositiveKeepOpen` | 校验失败留在弹窗内可改 |
| 3 | 清除 PIN | 表单 | 同上 + `setDanger` | 不可逆，克制红 |
| 4 | 确认恢复队列 | 二次确认 | `setPositive`/`setNegative` | — |
| 5 | 恢复失败 | 纯提示 | `NetDialog.info` | — |
| 6 | 清理恢复记录 | 不可逆 | `setDanger` | 删记录（先备份） |
| 7 | 恢复记录详情 | 纯提示 | `NetDialog.info` | — |
| 8 | 覆盖无法读取的档案 | 不可逆 | `setDanger` | 覆盖后找不回 |
| 9 | 字典太大 | 纯提示 | `NetDialog.info` | — |
| 10 | 字典没有可用内容 | 纯提示 | `NetDialog.info` | — |
| 11 | 当前字典不可用 | 纯提示 | `NetDialog.info` | — |
| 12 | PIN 锁菜单 | 列表选择 | `addIconItem` ×2 | 与选字典同构 |
| 13 | 省时风险（DictActivity） | 二次确认 | `setPositive`/`setNegative` | — |

**没有一处是为凑数替换的** —— 13 处全部能用 NetDialog 等价表达，
且每处都保留了原有的语义差异（危险操作仍用红色、表单仍掩码、
列表仍带图标）。

---

## 2. NetDialog 本轮新增能力

| 能力 | 用途 | 来源 |
|---|---|---|
| `setNeutral()` | 三按钮场景（1.9.84） | 派生三选 |
| `leadCount` | 修「先调谁决定按钮顺序」 | 同上 |
| `show()` 存活守卫 | 防 `BadTokenException` | 同上 |
| `MaxHeightScrollView` | 修「短内容撑满屏」 | 1.9.84 真机验收 |
| `addNumberPasswordField()` | PIN 表单保留掩码 | 本轮 |

### 2.1 `show()` 守卫的行为

```java
if (ctx instanceof Activity) {
    Activity a = (Activity) ctx;
    if (a.isFinishing() || a.isDestroyed()) return;   // 静默丢弃
}
try { dialog.show(); }
catch (WindowManager.BadTokenException e) { /* 竞态兜底，dismiss */ }
```

**为什么静默丢弃而不是打日志**：界面已经没了，弹窗无处可显示，
这是正确行为不是错误。刷日志只会污染运行日志。

---

## 3. 设置页执行通道文案

**观察 id**：`o249`

```
执行通道
当前执行通道：Root

这是当前唯一支持的执行通道：通过 su 调用系统 cmd wifi，
全自动、不弹窗。需要设备已 root 并授权本应用。

当前实测速度: 5.8 秒/条

Root：✓ 已就绪（点此重测）
点一下重新检测 · 长按看完整检测证据
```

**评估**：
- 「唯一支持的执行通道」明确，不再暗示存在多种模式 ✅
- 不夸大能力（明确说要 root 并授权）✅
- 状态与操作分离（就绪状态 + 重测入口 + 长按看证据）✅

**结论**：文案准确、专业，无需再改。

---

## 4. WPS 页滚动（U-01 遗留复查）

**1.9.83 修复**：跨页共用 `mainScroll`，切页不重置 `scrollY`。
修法：`showTab` 里 `index != lastShownTab` 时 `scrollTo(0, 0)`。

**1.9.85 复查**：切「观测」→「审计」→「破解」→「WPS」，
每次进入 WPS 页均从顶部开始（`o228` 节点树首项为「WPS PIN 弱点攻击」
位于 y=388，未被滚走）。

**结论**：U-01 修复有效，无遗留。

---

## 5. 弹窗生命周期检查

| 检查项 | 结果 | 依据 |
|---|---|---|
| 连续打开/关闭 | ✅ | 1.9.84 五次跨 Tab 开窗全正常；本轮 13 处替换后再次验证 |
| 页面退出后弹窗持有失效 Activity | ✅ 已防 | `show()` 守卫 |
| 重复点击出现多个弹窗 | ⚠️ 未测 | 需真机高频点击，本轮未覆盖 |
| `BadTokenException` | ✅ 已防 | 守卫 + catch |
| 长文本滚动 | ✅ | `MaxHeightScrollView` 上限 52% 屏高 |
| 小屏内容裁切 | 未测 | 任务书要求不检查其他分辨率 |
| 键盘弹出后布局 | 未测 | 需真机输入场景 |

---

## 6. 其他页面（本轮未改动，仅确认无回归）

| 页面 | 状态 |
|---|---|
| 观测页 | ✅ 正常（22 台 2.4G / 0 台 5G，雷达与统计正常） |
| 审计页 | ✅ 正常（四段式布局完整） |
| 破解页 | ✅ 正常（目标/字典/攻击流/按钮区） |
| WPS 页 | ✅ 正常（从顶部开始） |
| 设置页 | ✅ 正常（执行通道/语言/权限/保活/诊断/应用锁/连接选项） |

---

## 7. 未覆盖项（如实标注）

| 项 | 状态 | 原因 |
|---|---|---|
| 13 处弹窗逐一截图 | **PARTIAL** | 只截了「设置 PIN」一处作为代表；其余 12 处共用同一 NetDialog 组件，视觉由组件保证 |
| 重复点击多弹窗 | **NOT TESTED** | 需高频点击压测 |
| 键盘弹出布局 | **NOT TESTED** | 需真机输入场景 |
| 小屏 / 其他分辨率 | **NOT TESTED** | 任务书明确不检查 |
| 弹窗内长表单滚动 | **NOT TESTED** | 本轮替换的弹窗都是短内容 |

**为什么只截一处**：13 处全部换成同一个 `NetDialog` 类，
视觉由该类统一保证（背景/圆角/描边/按钮/内边距都是类内常量）。
逐一截图能证明的只是「这个类在这 13 个调用点都被正确实例化」，
而那已由「AlertDialog 归零 + 编译通过 + 门禁 10673 全绿」间接证明。
若后续发现某处布局异常，再针对该处单独补截图。
