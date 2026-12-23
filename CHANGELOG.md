# 更新记录

## 修复弱网 + 防撤回阻断（2026-12-23）

- 弱网根因：QQ 子进程（`:MSF` 等）被注入模块后 ~5-8s 发生 ART `ShouldUseInterpreterEntrypoint` SIGSEGV，`MsfService` 被反复重启 → 弱网 / 消息延迟。修复：`XposedEntry.handleLoadPackage` 只在 QQ 主进程 `com.tencent.mobileqq` 继续，其余进程直接跳过（`skip non-main process`）。已验证 `onMsfPush` 的调用点（PushServlet / KMsgServlet）都在主进程，子进程不需要模块。
- 防撤回：`PluginContext.HookCallback.before` 改为返回 boolean，`true` 时壳调用 `param.setResult(null)` 跳过原方法；`onMsfPush` 命中撤回 → 改清 args 并直接跳过原方法（native 内核收不到这条 push）；legacy `handleRevokedNotifyAndNotify` 同样跳过。
- 诊断日志：`push cmd=…`（首次见到的 cmd）、`msgpush type=… sub=…`（首次 type/sub）、`recall push parsed empty…`。
- 兼容提示：插件 API 接口签名变更（before 返回 boolean），**壳 `qqxw-shell.apk` 与 `anti-recall-plugin.apk` / `signature-history-plugin.apk` 必须一起更新**。
- 产物：`dist/qqxw-shell.apk`、`dist/anti-recall-plugin.apk`、`dist/signature-history-plugin.apk`；已复制到 `/storage/emulated/0/Download/`。

## 防撤回插件 + 面板文本输入（2026-12-23）

- 新增 `plugins/anti-recall` 插件（id `anti-recall`，APK：`anti-recall-plugin.apk`）：
  - hook `IQQNTWrapperSession$CppProxy.onMsfPush(String, byte[], ...)`，解析 `MsgPush`（C2C 528/138、群 732/17）与 `InfoSyncPush` 群撤回，命中后清空 `cmd`/payload 阻止 native 处理。
  - 通过 `IKernelMsgService.getSingleMsg` 查原消息：查到 → 成功模板；查不到 → 未成功模板；用 `addLocalJsonGrayTipMsg` 写本地灰条。
  - 兜底 hook `MessageFacadeImpl.handleRevokedNotifyAndNotify` / `QQMessageFacade` 的 `(ArrayList, boolean)` 撤回通知，提取后清空列表。
  - 配置 `tpl_ok` / `tpl_fail` 两个可编辑模板，默认（注意空格）：
    `${name}试图撤回一条消息 [ seq =${shmsgseq} ]` / `${name}撤回了一条消息 [ seq =${shmsgseq} ]`；
    不再使用 `xxx`/`${seq}`；占位符列表：`${name}` `${senderuin}` `${senderuid}` `${frienduin}` `${peeruin}` `${peeruid}` `${chattype}` `${istroop}` `${msgtype}` `${submsgtype}` `${readableMsgType}` `${msgUid}` `${shmsgseq}` `${msgseq}` `${time}` `${formatTime}` `${msg}` `${text}` `${issend}` `${isread}` `${extraflag}` `${extStr}` `${uniseq}` `${simpleName}` `${cseq}` `${randomid}` `${authoruin}` `${authoruid}` `${authorname}`。留空回落默认。
- 工作台壳：`PluginPanelDialog` 新增 schema 控件类型 `input`（EditText，支持 multiline，实时写入 `plugin_<id>` prefs）与 `placeholders`（蓝色可点击占位符，点击复制到剪贴板）。
- 产物：`dist/anti-recall-plugin.apk`、`dist/qqxw-shell.apk`（同时已复制到 `/storage/emulated/0/Download/`）。
- 仅构建/签名，未安装、未重启 QQ（用户自行安装）。

## 修复：点击「模块未激活」卡闪退（2026-12-23）

- 根因：`SettingsActivity.setupRuntime()` 用 `getString(R.string.env_api, Api.VERSION)` 传字符串，而 `env_api` 的格式串是 `%1$d` → `IllegalFormatConversionException: d != java.lang.String`，设置页 onCreate 直接崩。
- 修复：9 套语言（zh 默认 + en/ru/ja/ko/fr/de/es）的 `env_api` 格式符 `%1$d` → `%1$s`；代码未改。
- 已重建 / 签名 / 安装，重新 enable 模块并 Ping 唤醒。

## 主题色修复 + 多语言（2026-12-23）

- 主题色真正生效：移除无效的 Resources 覆写，改用 ThemeTint 遍历 View 树按需重着色（文本色 / 图标 tint / 背景 Gradient·Layer·Ripple·ColorDrawable / 渐变 / 自绘开关）；预设与 RGB 自定义都会立即刷新全部页面（含弹窗、列表行、多选条）。
- 插件行底色改为主题浅容器 + 1dp 主题色描边（不再用绿色）；插件头像/分组头像改主题色圆底 + 反色图标（puzzle / folder）；插件行动作按钮（如立即扫描）改主题色实心胶囊。
- 插件面板右上角三个文字按钮（重命名/删除/关闭）替换为单个 ✕；点击即关闭。
- 底部动作表拖拽方向修正（原先往下拖反而上移）：gravity=BOTTOM 时 y 向上为正，改为 baseY - dy。
- 新增语言设置：跟随系统 / 简体中文 / English / Русский / 日本語 / 한국어 / Français / Deutsch / Español；设置页新增「语言」卡片，切换后全界面即时生效。
- 插件行去掉「适配 QQ 9.3.95」说明文字。

## UI 打磨 · 谷歌风（2026-12-23）

- 删除轻提示：底部黑底 snackbar（Snack），最右蓝色「撤销」；删除先改 `.trash`，撤销可还原，5 秒后真正删除（Undo）。
- 分组/插件区分：分组行黑底白字（bg_row_group / groupTxt 等），插件行绿底（bg_row_plugin）；去掉外层列表容器，改独立圆角行。
- 底部动作表：顶部横线可按住下拖（窗口跟随移动，>90dp 松手关闭，否则回弹）；重命名/删除/移入分组行加实底（surfaceContainerHighest / errorContainer）。
- 多选：全选 → 全不选，检测到本页全选后按钮自动变「全不选」（MainActivity / GroupActivity）。
- 长按插件加「移入分组」，分组内长按加「移出分组」。
- 历史个签页：时间排序与复制改为文字按钮（primary 14sp），「复制全部」改「复制」。
- 新全屏设置页（SettingsActivity）：明暗模式（跟随系统/浅色/深色）+ 主题色预设 7 色 + RGB 自定义 + 精简运行环境（状态/目标应用/框架/接口）。
- 主题引擎 ThemeManager：attachBaseContext 强制 UI_MODE、包装 Resources 覆盖 primary/secondaryContainer/hero 等角色；所有 Activity 改继承 ThemedActivity。
- 首页 hero 卡（Vector · QQ 版本）点击进设置页；移除原运行环境详情弹窗。

## UI 强化 · M3 Google 风格（2026-12-23）

- 建立 M3 颜色 token 双套（light/dark）：surface 家族 5 档、primary/secondary/tertiary/error 角色、outline/outlineVariant、inverse 等；全部布局改用角色引用，不再散装色值。
- 字体对齐 M3 typescale：标题 22sp / 区块 16sp / 列表主 16sp / 正文 16 / 辅助 12；按钮与 chip 用 14sp medium；日志 12sp 等宽。
- 形状对齐 M3 shape scale：hero 28、卡片 16、列表容器 20、chip 8、按钮 full、弹窗 28、抽屉顶 28。
- 状态层/点击：统一 ripple 为 primary 12%，列表项 mask ripple；禁用态不使用灰 hack。
- 组件重绘：hero 状态卡（渐变 + 统计分栏 + meta 药丸）、底部动作表和 M3 拖拽条、插件面板（24dp 内边距 / 分割线 / tonal 按钮）、返回图标换 vector arrow_back；选择条 chip 改用 secondaryContainer/onSecondaryContainer。
- 应用图标底色改 Google 蓝 #0B57D0。
- 仅构建验证（aapt2 + javac + d8 通过并签名到 dist/qqxw-shell.apk），未做真机/前台走查。

## 上一次优化

- 去除首页固定显示 `Vector` 的文案，运行时从注入进程尽力识别 Vector、LSPosed、EdXposed、SandHook、LSPatch、TaiChi / Exposed；其他兼容分支明确显示通用 Xposed 兼容层。
- 新增注入心跳。只有目标 QQ 进程实际进入模块后才记录状态，每分钟更新；超过 3 分钟无心跳显示“未激活”。
- 首页动态显示目标 QQ 名称和安装版本、检测到的框架、Legacy Xposed 接口要求、插件 API 版本和运行框架版本。
- 区分“配置启用”数量与“模块已激活”运行状态。
- 插件可声明测试目标包名和测试版本。历史个签插件标记 QQ 9.3.95 为测试基准；其他版本显示未验证提示，不自动阻断加载。
- 将 `xposedminversion` 调整为与构建脚本使用的 `api-82.jar` 对齐的 82。
- 更新浅色 / 深色 Material 3 风格调色板、卡片边框、圆角、按钮和间距。

## 验证边界

本次完成 XML 解析、资源 ID 对应、脚本语法和 Java 源码语法检查。上传的源码包缺少 `tools/bin/aapt2`、`tools/libs/android.jar`、`tools/libs/api-82.jar`、`tools/libs/r8.jar`，因此没有执行 Android 编译，也没有生成 APK。需要在具备这些依赖的原构建环境中完成最终构建和真机测试。
