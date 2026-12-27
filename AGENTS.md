# AGENTS.md · QQ Xposed 工作台开发硬约束

> 本文件面向所有后续接手本仓库的 AI / 开发者。**改动前先读完，改完必须跑门禁检查。**

## 1. 绝对铁律：永远不要为单个插件改动 QQ 工作台

- **新增或修改插件，只允许改动 `plugins/<id>/`。**
- **严禁**在 `shell/` 或 `api/` 中出现任何以下行为：
  - 新增插件专属 `Activity` / 导出类 / 工具类（如 `XxxVisitorsActivity`、`XxxExport`）；
  - 新增插件 ID 或业务名分支（如 `if ("foo".equals(page))`、`boolean isFoo`、`foo_accounts`）；
  - 在 `shell/res/values*/strings.xml` 中新增带插件前缀的文案（如 `qzone_*`、`anon_*`、`sign_*`）；
  - 在 `shell/res/layout/` 中新增单一插件专属布局，或在 `shell/res/drawable/` 新增单一业务图标。
- **「SDK 缺口」不是借口**：即使现有工作台缺少某个通用 UI 能力，也必须先用**三选一决策**：
  1. **优先组合现有能力**：`qxw-panel.json` + `DataListActivity` + `checklist` + `_act_*` 命令通道。
  2. **插件自建 UI / 导出**：需要弹窗、预览、试听、多选栏按钮或自定义导出格式（HTML/MD/ZIP）时，一律在 `plugins/<id>/` 内实现，**不要塞进 `shell/`**。
  3. **极少数真正的通用原语升级**：只有同时满足以下 **3 条**，并且用户**明确书面确认**后，才允许改 `shell/` 或 `api/`：
     - 该能力**至少能被 2 个不同类型插件复用**；
     - 设计成**纯声明式 / 插件无关的 schema 原语**（`shell/` 中零插件 ID、零硬编码字段名、零业务文案，所有标题/标签来自插件 `qxw-panel.json` + `PanelI18n`）；
     - 同步更新 `docs/PLUGIN_API.md` 并递增 `Api.VERSION`。

### 改前/改后必跑门禁

```bash
python3 tools/check_shell_purity.py --check-new
```

- 只要输出 `FAIL`，说明你在 `shell/` 中新增了插件耦合（新文件、新插件字符串、新硬编码分支或已有耦合计数上涨），**必须立即回滚并改写到 `plugins/<id>/`**。
- 首次初始化或清理完历史债务后，用 `python3 tools/check_shell_purity.py --save-baseline` 更新基线。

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
- **面板控件（`assets/qxw-panel.json`，v3）**：
  - `text`（分组小标题）、`note`（浅色提示条）、`example`（等宽示例块：`title`/`lines`/`hint`）
  - `switch`（支持 `desc`）、`slider`/`progress`、`options`、`input`（`multiline`/`hint`）
  - `button`、`placeholders`（蓝字点击复制）
  - `checklist`（读取 `data/<dataKey>.json` 逐行勾选，写回 prefs）
  - `data`（跳转通用 `DataListActivity`，自动识别顶层数组 / `items` / `list` / `data`，已对齐 `/sdcard/qqxw/data` 并带右上「刷新」）
  - 未知 `type` 会被壳安静跳过，不会报错也不会误渲染为标题。
- **插件内复杂交互 / 导出**：
  - 弹窗、预览、试听、多选栏按钮等交互直接在插件内部用 `hostApp()` / 当前 Activity `Context` 构建 View / Dialog。
  - 自定义导出（HTML / MD / TXT / ZIP）由插件自己监听 `_act_export` 完成落盘，不在 `shell/` 里写导出器。

## 3. 历史债务清单（只准减，不准增）

以下文件是在早期迭代中被特化塞进 `shell/` 的遗留债务，后续重构按 `docs/PLUGIN_API.md` 第 5 节的 v4 泛化方案逐步下沉或抽象：

- `shell/src/.../QzoneExport.java`（518 行）
- `shell/src/.../QzoneVisitorsActivity.java`（154 行）
- `shell/src/.../SignHistoryActivity.java`（1051 行，含 `isQzone` / `isAnon` 分支）
- `shell/src/.../SignatureAccountsActivity.java`（532 行，含 `qzone` / `anonymous` 硬编码分发）
- `shell/src/.../SignStore.java`（113 行）
- `shell/res/values*/strings.xml` 中 59 个插件前缀文案（`qzone_*`、`anon_*`、`sign_*`、`accounts_*`）

**禁止**再往以上任何一个文件里新增 `else if ("new-plugin".equals(pg))` 或新的 `isNewPlugin` 分支！

## 4. 弱网问题已知根因（`:MSF` ART 崩溃循环）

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
- **⚠️ 2026-12-25 12:50 补充：verify 必须在 QQ 完全停止状态下执行才生效。**
  - QQ 运行时跑 `compile -m verify`，`dumpsys` 虽显示 `status=verify`，但 :MSF 仍继续每 ~7 秒 SIGSEGV（旧 oat 映射在活着的进程里没卸载）。
  - 正确顺序：`silent_stop_app com.tencent.mobileqq` → 确认 `pidof com.tencent.mobileqq` 为空 → `cmd package compile -m verify -f com.tencent.mobileqq` → `silent_launch_app com.tencent.mobileqq`。
  - 停止状态下 verify 约 5 分钟（vdex 387MB）；dex2oat 期间 `dumpsys` 会短暂显示 `status=run-from-apk`，属正常，等 `Success` 落定即可。
  - 成功判据：新起的 :MSF pid 连续存活 >5 分钟不变、`logcat -b crash -d` 最后一条 Fatal signal 停在停止之前的时间点。

## 5. 重装壳 APK 后必检权限

重装 `qqxw-shell.apk` 后，Android/MIUI 会重置存储权限导致工作台读不到 `/sdcard/qqxw/prefs/runtime_status.json`（假「未激活」）：

```bash
pm grant com.operit.qqxposed.workbench android.permission.READ_EXTERNAL_STORAGE
pm grant com.operit.qqxposed.workbench android.permission.WRITE_EXTERNAL_STORAGE
appops set --uid com.operit.qqxposed.workbench READ_EXTERNAL_STORAGE allow
appops set --uid com.operit.qqxposed.workbench WRITE_EXTERNAL_STORAGE allow
```
