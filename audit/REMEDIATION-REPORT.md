# 整改报告

**日期**：2026-12-05
**提交**：`3d82639`
**回滚点**：`rollback-post-first-fix-20261205`

---

## 1. 整改项汇总

| ID | 等级 | 标题 | 状态 |
|---|---|---|---|
| A-01 | **P0** | 服务端隔离被绕过 | **RESOLVED** |
| A-02 | P1 | 下载闸门与主链路不一致 | **RESOLVED** |
| A-04 | P1 | 下载无原子性 | **RESOLVED** |
| A-05 | P1 | 不校验 Content-Type | **RESOLVED** |
| A-06 | P1 | 重复下载静默覆盖 | **RESOLVED** |
| U-01 | P1 | WPS 页自动跳下方 | **PARTIAL** |
| U-02 | P2 | 执行通道文案误导 | **RESOLVED** |

**未修**：A-03（下载元数据层）、A-08（09 状态不一致）、U-03（弹窗统一）、M-01（计划预检）

---

## 2. 逐项详情

### A-01（P0）服务端隔离被绕过

**根因**

`DictAdmission.checkByName` 对非内置字典 `id` 恒为 `null`：

```java
BuiltinDicts.Item bi = BuiltinDicts.find(dictName);
if (bi != null) { fallback = bi.meta; id = bi.assetId; }
else { fallback = AssetMeta.of(ENABLED); }   // ← id 保持 null
return check(file, id, fallback, store);
//           ↑ check 里 if (id != null && store != null) 不成立 → store 完全不查
```

**影响**：用户在字典管理页停用一本自备字典 → 写入 `AssetStore`（键 `user:<sha256-16>`）→ 服务端 `checkByName` 拿不到 id → 一律 ENABLED 放行 → **用户以为停用了，实际照跑**。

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

**配套**：`BuiltinDicts.sha256(File)` 从 package-private 提升为 `public`。

**验证**：新增 `UserDictAdmissionTest`（13 项全过）
- 同内容不同名 → 同一 id
- 不同内容 → 不同 id
- UI 路径与服务端路径对同一停用操作给出相同结论
- 停用后两条路径都拒绝，重新启用后都放行

---

### A-02（P1）下载闸门

**修复前**
```java
if (t.length() >= 8 && t.length() <= 63) seen.add(t);
```

**修复后**
```java
if (PassphraseGate.accept(t)) { seen.add(t); }
else if (!t.isEmpty()) { dropped++; }
```

并 `cb.onNote` 上报「已剔除 N 条不合规记录（长度或字符集）」。

**为什么这是 P1 不是 P0**：不导致数据损坏，但会导致「统计条数 > 实际可跑条数」，与 1.9.82 修掉的 F-01 同类。

---

### A-04（P1）下载原子性

**修复前**：直接 `new FileOutputStream(out)`，中断留残缺。

**修复后**：
```java
File tmp = new File(out.getAbsolutePath() + ".tmp");
try (FileOutputStream fo = new FileOutputStream(tmp)) {
    for (String s : seen) fo.write((s + "\n").getBytes("UTF-8"));
    fo.flush();
    try { fo.getFD().sync(); } catch (Throwable ignored) {}
}
if (!tmp.renameTo(out)) {
    // rename 失败退化覆盖写，再删 tmp
    try (FileOutputStream fo = new FileOutputStream(out)) { ... }
    tmp.delete();
}
```

---

### A-05（P1）Content-Type 闸门

**修复前**：只判 `cc == 200`。

**修复后**：
```java
String ctype = c.getContentType();
if (ctype != null) {
    String low = ctype.toLowerCase(Locale.ROOT);
    if (low.contains("text/html") || low.contains("application/json")) {
        lastErr = "服务器返回了网页而不是字典: " + low;
        c.disconnect();
        continue;   // 换下一个镜像
    }
}
```

**保守设计**：空 Content-Type 或 `octet-stream` / `text/plain` 一律放行 —— 很多 raw 镜像不设头。

---

### A-06（P1）不覆盖用户文件

**修复后**：
```java
File out = new File(destDir, safeName + ".txt");
if (out.exists()) {
    int seq = 2;
    File alt;
    do { alt = new File(destDir, safeName + "-" + (seq++) + ".txt"); }
    while (alt.exists() && seq < 1000);
    if (!alt.exists()) {
        out = alt;
        cb.onNote("同名文件已存在，本次保存为 " + out.getName());
    }
}
```

与 `DictTrash` / `BuiltinDicts.release` 的「不覆盖用户改动」纪律一致。

---

### U-01（P1）WPS 页滚动 —— PARTIAL

**两层根因**

① 五页共用 `mainScroll`，切页不重置 `scrollY`
② `buildWpsTab` 末尾 `runWpsEnvCheck()` 写日志触发 `wpsLogScroll.fullScroll(FOCUS_DOWN)`

**已修 ①**
```java
if (mainScroll != null && index != lastShownTab) {
    lastShownTab = index;
    mainScroll.post(() -> mainScroll.scrollTo(0, 0));
}
```
新增字段 `private int lastShownTab = -1;`。

**未修 ②**：日志区自身滚动属正常行为（日志本就该看最新），但进页即触发观感不佳。需真机确认是否仍影响，故标 PARTIAL。

---

### U-02（P2）执行通道文案

**修复前**
```
当前: Root 模式（推荐）
通过 su 调用系统的 cmd wifi，全自动、不弹窗。
需要设备已 root 并授权本应用。
```

**修复后**
```
当前执行通道：Root
这是当前唯一支持的执行通道：通过 su 调用系统 cmd wifi，全自动、不弹窗。
需要设备已 root 并授权本应用。
```

**依据**：`Prefs.mode()` 恒返回 `MODE_ROOT`；Shizuku/免 Root 已在 1.9.24 移除。

---

## 3. 未修项与理由

### A-03 下载零来源记录

**为什么不修**：这不是 bug，是**功能缺失**。需要新增 sidecar 元数据层（`<name>.meta.json`：url / downloadedAt / bytes / sha256 / sourceName / license），涉及新数据结构、新持久化、新 UI 展示。属独立功能迭代，不应塞进本轮整改。

**建议**：下轮单独立项。

### A-08 09 ARCHIVED 但仍在字典目录

**为什么不修**：根因未查明。已确认：
- 09 的 SHA 与 assets 完全一致（用户未改）
- `.builtin_manifest` 里**没有 09 的记录**
- 按 `release()` 判据 `last == null || UNKNOWN.equals(last) || last.equals(h)` 应移入回收站
- 但 02 和 10（同为 ARCHIVED、同样无记录）都进了回收站

差异点不明。可能是某次升级时 09 尚未标 ARCHIVED、之后未再触发 release。需设备历史 logcat，已滚动覆盖。

**建议**：下次装机后手动触发一次「插入内置字典」→ 观察 09 是否进回收站。

### U-03 两套弹窗并存

**为什么不修**：需要视觉设计决策（统一到什么风格、错误提示用什么形态、表单用什么形态），且 15 处替换需逐处截图对比。属独立 UI 专项。

### M-01 计划接力不预检准入

**为什么不修**：不导致数据错误，不导致计划卡死（`finishTaskEarly` 会 `reportToPlan`）。属体验优化，优先级低于 P0/P1 数据问题。

---

## 4. 验证

| 项 | 结果 |
|---|---|
| 生产代码编译 | ✅ 184 源文件 0 error |
| 全量门禁 | **10170 通过 / 0 失败 / 274 类** |
| 新增测试 | `UserDictAdmissionTest` 13 项全过 |
| 判定链零改动 | ✅ git diff 确认 |
| 用户字典零改动 | ✅ 12 个文件 SHA 逐一比对 |
| 生成器产出零改动 | ✅ 仍 `f089a4c5…` |

---

## 5. 回滚

```bash
cd /workspace/wpaforge

# 回到审计前（1.9.82）
git reset --hard freeze-pre-full-audit-20261205

# 或只回滚本轮整改，保留审计报告
git revert 3d82639
```

**main 始终是 `44754a0`，未受影响。**
