<!-- GitHub Release 正文。标题：WPAForge 1.9.117 · 修 Android 8.0–10 点击破解闪退（API 兼容） -->
<!-- tag: v1.9.117   target: main -->
<!-- 正文只写本版内容；1.9.85 之后的既有功能见对应版本说明，不在此重复。 -->

# WPAForge 1.9.117 (212)

本版为兼容性修复，不涉及破解判定链（`DIRECT / INFERRED / NONE` 与证据分级）的任何改动。

## 修复：Android 8.0–10 点击「开始破解」闪退

**现象**：Android 8.0–10（API 26–29）设备上点击「开始破解」，应用立即退出。并非所有设备都有此现象；Android 11 及以上不触发此条。

**原因**：`CrackService.buildNotification` 中 `new Notification.Action.Builder(null, …)`，首参 `null` 字面量在编译期匹配到 `(Icon, CharSequence, PendingIntent)` 构造器，该重载自 API 31（Android 12）起才存在。在 API 26–30 上该构造器不存在，抛出 `NoSuchMethodError`；`onStartCommand` 外层仅 `catch (Exception)`，未能捕获 `Error`，致进程终止。

**修复**：
- 改用 `int` 首参重载 `new Notification.Action.Builder(int, CharSequence, PendingIntent)`（API 23 起可用）。
- `CompatApiTest` 增加规则：生产源码中再次出现 `Action.Builder(null,` 即判失败。
- 三个操作按钮（开始 / 暂停 / 停止）的点击入口统一加 `Throwable` 兜底：异常只记日志并写入 `logs/ui-error-*.txt`，不再直接终止进程。

## 系统版本与功能范围

| 项目 | 说明 |
| --- | --- |
| 安装 | Android 8.0 及以上（minSdk 26） |
| 破解、WPS | 需 Android 11 及以上（API 30）；依赖 `cmd wifi` 的 `status` / `list-networks` / `connect-network` |
| Android 8.0–10 可用功能 | 观测（扫描 / 信道）、离线校验、字典管理 |

## 若点击「开始破解」仍有异常

本版对点击入口已加兜底并把堆栈写入 `logs/ui-error-*.txt`（应用私有外部目录 `Android/data/io.github.wlmosv_png.wpaforge/files/logs/`）。如仍出现退出或异常，请提供该文件，或提供 `logcat` 中对应时刻的堆栈。常见可能原因（依设备 / ROM 不同而异）：

- 机型或 ROM 对前台服务、通知或 `cmd wifi` 的行为差异；
- 未授予 root 权限，或 root 管理器拒绝本次提权；
- 目标网络 / 字典 / 队列状态异常；
- 系统内存不足或应用被系统终止。

## 其他

- 覆盖安装即可，无需卸载；签名证书未变更；数据格式未变更。
- 门禁：11,338 项通过，0 项失败，300 个测试类。
