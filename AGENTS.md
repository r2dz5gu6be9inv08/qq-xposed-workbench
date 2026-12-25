# AGENTS.md · QQ Xposed 工作台开发硬约束

> 本文件面向所有后续接手本仓库的 AI / 开发者。**改动前先读完。**

## 1. 铁律：加插件不动壳

- **新增或修改插件，只允许修改 `plugins/<id>/`。**
- **禁止**在加插件时顺手修改 `shell/` 或 `api/`。
- 只有同时满足以下两条，才允许改壳/升 `Api.VERSION`：
  1. 现有 API v2（`PluginContext` + `qxw-panel.json`）在技术上确实无法表达该能力；
  2. 先向用户说明这是 **SDK 缺口** 还是 **插件自身实现**，获得确认后再动 `shell/`。

## 2. 现有通用能力速查（优先组合，不要改壳）

- **Hook（v2 统一契约，见 `docs/PLUGIN_API.md`）**：
  - `ctx.hook(className, methodName, paramTypes, Hook)`
  - `ctx.hookConstructor(className, paramTypes, Hook)`
  - `ctx.hookAllMethods(className, methodName, Hook)`
  - `ctx.hookAllConstructors(className, Hook)`
  - `ctx.findClass(className)`（等价 `Class.forName(name, false, cl)`，**不要在 `onLoad` 里做触发 `<clinit>` 的静态字段反射**）
- **跨进程配置与数据**：
  - `ctx.getConfig(key, def)` / `ctx.setConfig(key, value)` → `/sdcard/qqxw/prefs/plugin_<id>.json`
  - `ctx.putData(key, json)` → `/sdcard/qqxw/data/<key>.json`
  - 面板 `button` 触发 `_act_<key>` = 时间戳，插件后台线程轮询（**不要在 `synchronized` 块内直接调跨进程/文件写操作**）。
- **面板控件（`assets/qxw-panel.json`）**：
  - `text`（分组小标题）、`note`（浅色提示条）、`example`（等宽示例块：`title`/`lines`/`hint`）
  - `switch`（支持 `desc`）、`slider`/`progress`、`options`、`input`（`multiline`/`hint`）
  - `button`、`placeholders`（蓝字点击复制）
  - `data`（跳转通用 `DataListActivity`，自动识别顶层数组 / `items` / `list` / `data`，已对齐 `/sdcard/qqxw/data` 并带右上「刷新」）
  - 未知 `type` 会被壳安静跳过，不会报错也不会误渲染为标题。
- **插件内复杂交互/自定义 UI**：
  - 需要弹窗、预览、试听、多选栏按钮等交互时，直接用 `hostApp()` / 当前 Activity `Context` 在**插件内部**构建 View / Dialog，不要为单个插件往 `shell/` 新增专用 Activity。

## 3. 弱网问题已知根因（`:MSF` ART 崩溃循环）

- 2026-12-23 / 2026-12-24 实测结论：
  - `com.tencent.mobileqq:MSF` 每 ~10 秒触发 `art::ClassLinker::ShouldUseInterpreterEntrypoint` SIGSEGV，导致 MSF 反复重启 → 弱网。
  - **二分结论**：禁用模块 0 崩；极小 dummy 模块 0 崩；主进程只跑 `FrameworkDetector` 不加载 `PluginHost` 0 崩；主进程只要执行 `Class.forName("PluginHost")` 就必崩。
  - 当前已做的缓解：
    1. 跳过非主进程（`XposedEntry` 仅在 `com.tencent.mobileqq` 主进程继续）；
    2. IPC 从 `ContentProvider` 切到 `/sdcard/qqxw` 文件通道；
    3. 不再 hook `android.app.Application#attach`，改反射轮询 `ActivityThread.getApplication()`；
    4. 心跳放宽至 3s 间隔 / 9.5s 活跃窗口，减少后台磁盘 IO；
    5. Hook 回调异常统一打 `Log.e("QXW", ...)`，不再静默吞掉。
- **不要再误判**：后续排查弱网时，先做对照实验（切换 LSPosed / 新版 Vector、清理 QQ oat/dex2oat 或 `compile -m verify`），不要在未验证前提下反复改 `shell/` 的 IPC 代码。
- **解法（2026-12-25 实测成功）**：`cmd package compile -m verify -f com.tencent.mobileqq` → 静默重启 QQ → :MSF 不再崩。
  根因是 QQ 的 speed-profile AOT 产物在跨进程 deopt 下让 `ShouldUseInterpreterEntrypoint` 崩，卸掉优化代码即可。
  bg-dexopt 回填后可能复发，复发再跑一次 verify；不需要换框架。

## 4. 重装壳 APK 后必检权限

重装 `qqxw-shell.apk` 后，Android/MIUI 会重置存储权限导致工作台读不到 `/sdcard/qqxw/prefs/runtime_status.json`（假「未激活」）：

```bash
pm grant com.operit.qqxposed.workbench android.permission.READ_EXTERNAL_STORAGE
pm grant com.operit.qqxposed.workbench android.permission.WRITE_EXTERNAL_STORAGE
appops set --uid com.operit.qqxposed.workbench READ_EXTERNAL_STORAGE allow
appops set --uid com.operit.qqxposed.workbench WRITE_EXTERNAL_STORAGE allow
```
