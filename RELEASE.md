<!-- GitHub Release 正文。标题：WPAForge 1.9.117 · 点击破解闪退修复与点击入口兜底 -->
<!-- tag: v1.9.117   target: main -->
<!-- 正文只写本版内容；1.9.85 之后的既有功能见对应版本说明，不在此重复。 -->

# WPAForge 1.9.117 (212)

本版为兼容性修复，不涉及破解判定链（`DIRECT / INFERRED / NONE` 与证据分级）的任何改动。

## 修复：点击「开始破解」闪退

**现象**：部分设备上点击操作后应用立即退出（用户反馈涵盖 Android 15 机型，如红米）。

**已定位的成因之一**（只影响 Android 8.0–10，API 26–29）：`CrackService.buildNotification` 中 `new Notification.Action.Builder(null, …)`，首参 `null` 在编译期匹配到 `(Icon, CharSequence, PendingIntent)` 构造器，该重载自 API 31（Android 12）起才存在。API 26–30 上该构造器不存在 → 抛 `NoSuchMethodError`；`onStartCommand` 外层仅 `catch (Exception)`，未捕获 `Error`，进程终止。触发入口为绕过版本门槛直接启动服务的路径（继续 / 任务卡上的开始 / 计划结果卡继续 / 恢复任务）；点主按钮「开始破解」时会先经 `RootProber.check` 的版本判定并提示，不会走到这里。

**尚未定位**：Android 15 机型（红米）上的退出，本版未确认成因。已加入点击入口兜底，避免再次直接退出；如仍出现，请提供 `logs/ui-error-*.txt` 或对应时刻 `logcat` 堆栈。

**修复**：
- 改用 `int` 首参重载 `new Notification.Action.Builder(int, CharSequence, PendingIntent)`（API 23 起可用）。
- `CompatApiTest` 增加规则：生产源码中再次出现 `Action.Builder(null,` 即判失败。
- 三个操作按钮（开始 / 暂停 / 停止）的点击入口统一加 `Throwable` 兜底：异常记日志并写入 `logs/ui-error-*.txt`，不再直接终止进程。

> 说明：第 1–2 项只覆盖 Android 8.0–10 的该条成因；Android 15 机型上的退出**尚未确认成因**，第 3 项兜底可避免再次直接退出。

## 系统版本

| 项目 | 说明 |
| --- | --- |
| 最低安装版本 | Android 8.0（minSdk 26） |
| 实际可用版本 | **Android 11 及以上（API 30）** |
| Android 8.0–10 | 可以安装；点「开始破解」时版本判定不通过并提示（`cmd wifi` 的 `status` / `list-networks` / `connect-network` 自 API 30 才存在），**功能不可用** |

## 若点击「开始破解」仍有异常

本版对点击入口已加兜底并把堆栈写入 `logs/ui-error-*.txt`（应用私有外部目录 `Android/data/io.github.wlmosv_png.wpaforge/files/logs/`）。如仍出现退出或异常，请提供该文件，或提供 `logcat` 中对应时刻的堆栈。常见可能原因（依设备 / ROM 不同而异）：

- 机型或 ROM 对前台服务、通知或 `cmd wifi` 的行为差异；
- 未授予 root 权限，或 root 管理器拒绝本次提权；
- 目标网络 / 字典 / 队列状态异常；
- 系统内存不足或应用被系统终止。

## 其他

- 覆盖安装即可，无需卸载；签名证书未变更；数据格式未变更。
- 门禁：11,338 项通过，0 项失败，300 个测试类。
