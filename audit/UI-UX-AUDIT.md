# UI / UX 审计

**日期**：2026-12-05
**约束**：不检查其他分辨率，不修改手机显示设置，只在当前设备设置下验证

---

## 1. 弹窗体系（U-03）

### 现状

| 类型 | 数量 | 样式来源 |
|---|---:|---|
| `NetDialog`（自绘） | 18 处 | `AmberTheme` 配色 + `UiKit.roundStroked` 圆角 |
| `android.app.AlertDialog.Builder` | 15 处 | 系统默认主题 |

### 视觉差异

| 属性 | NetDialog | AlertDialog |
|---|---|---|
| 圆角 | `RADIUS_CARD` | 系统默认（Android 15 约 28dp） |
| 背景 | `AmberTheme.CARD` | 系统 surface |
| 描边 | `AmberTheme.EDGE` 0.8dp | 无 |
| 标题 | `FS_TITLE` + `AmberTheme.TEXT` | 系统 typography |
| 按钮 | 自绘，`ACCENT` / `TEXT_DIM` | 系统 Material 按钮 |
| 内边距 | 22dp 统一 | 系统默认 |

**结论：视觉语言割裂。** 同一 App 内两套弹窗，用户能明显感知。

### AlertDialog 使用位置（15 处）

`753 / 776 / 803 / 5004 / 5023 / 5223 / 5284 / 9080 / 10031 / 10058 / 10115 / 10160 / 10202 / 14297 / 15641`

其中 `10031 / 10058 / 10115 / 14297` 是本轮新增的准入拒绝弹窗 —— 为了与既有 `loadDictFile` 的错误弹窗保持一致，沿用了 AlertDialog。

### 建议

按风险分级替换：错误提示 → NetDialog（低风险），复杂表单 → 保留 AlertDialog 但套 `ThemeOverlay`。

**本轮未做** —— 需要视觉设计决策 + 逐处截图对比，属独立整改项。

---

## 2. WPS 页滚动（U-01）

### 现象

用户报告：进入 WPS PIN 界面时页面会自行跳到下面。

### 根因（两层）

**① 五页共用同一个 ScrollView，切页不重置**

```java
// MainActivity.java:928
mainScroll = new ScrollView(this);
ScrollView sv = mainScroll;
...
content.addView(pageObserve);
content.addView(pageAudit);
content.addView(pageConnect);
content.addView(pageWps);
content.addView(pageSettings);
```

五个页面都 `addView` 到同一个 `content`，切页只切 `setVisibility`。
`scrollY` 沿用上一页位置 → 用户在破解页滚到中部，切到 WPS 就停在「中部」。

**② buildWpsTab 末尾写日志触发日志区滚动**

```java
// MainActivity.java:2045
runWpsEnvCheck();   // 写日志

// MainActivity.java:2580-2585
if (wpsLogView != null) {
    runOnUiThread(() -> {
        wpsLogView.setText(wpsLogMgr.snapshot());
        if (wpsLogScroll != null) {
            wpsLogScroll.post(() -> wpsLogScroll.fullScroll(FOCUS_DOWN));
        }
    });
}
```

这是**日志区自身**的滚动（220dp 固定高度的小窗），属正常行为（日志本来就该看最新），但进页即触发观感不佳。

### 修复

**① 已修**：

```java
if (mainScroll != null && index != lastShownTab) {
    lastShownTab = index;
    mainScroll.post(() -> mainScroll.scrollTo(0, 0));
}
```

只在 index 真的变化时回顶部 —— 同页内滚动、页面重建恢复都不受影响。

**② 未修**：需真机确认是否仍影响观感。若仍跳，可改为「仅当用户已在底部时自动滚」。

**状态：PARTIAL**

---

## 3. 设置页执行通道（U-02）

### 现状

```java
sb.append(L.s("当前: Root 模式（推荐）", "Current: root mode (recommended)"));
sb.append(L.s("通过 su 调用系统的 cmd wifi，全自动、不弹窗。\n"
            + "需要设备已 root 并授权本应用。", ...));
```

### 问题

`Prefs.mode()` **恒返回 `MODE_ROOT`**：

```java
public static int mode(Context ctx) {
    // 只有 Root 一种执行方式。
    // 老版本可能存过 1（免 Root）/ 2（Shizuku），一律当 Root
    return MODE_ROOT;
}
```

Shizuku / 免 Root 已在 **1.9.24 彻底移除**。

「（推荐）」暗示存在其他可选模式 —— **制造了不存在的选择**。

### 修复

- `"当前: Root 模式（推荐）"` → `"当前执行通道：Root"`
- 说明句加「这是当前**唯一**支持的执行通道」

**状态：RESOLVED**

---

## 4. 其他页面检查

| 页面 | 检查项 | 结果 |
|---|---|---|
| 首页（观测） | 文字堆叠、按钮可点 | 未发现异常（代码层） |
| 审计页 | 三步卡片、按钮 | 未发现异常 |
| 字典页 | 副行截断、状态前置 | 1.9.82 已修（状态前置到副行最前） |
| 数据集中心 | 统计分维度 | 1.9.82 已修（生命周期 vs 质量正交） |
| 破解页 | 队列、进度 | 未发现异常 |
| 设置页 | 文案 | 已修（U-02） |
| WPS 页 | 滚动 | 部分修（U-01） |

**注**：以上为代码层审读结论，**未做真机截图验证**（本轮未装机 1.9.82+）。

---

## 5. 未验证

| 项 | 原因 | 分类 |
|---|---|---|
| 弹窗视觉对比截图 | 未装机 | NOT TESTED |
| WPS 滚动修复效果 | 需真机点一次 | NOT TESTED |
| 设置页文案渲染 | 同上 | NOT TESTED |
| 其他页面布局 | 同上 | NOT TESTED |

**本轮所有 UI 结论均为代码审读，不是视觉验收。**
