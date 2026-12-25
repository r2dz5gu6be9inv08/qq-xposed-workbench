# QQ 工作台

**功能全由插件组成，想要什么功能自己加。**

宿主壳只做三件事：管理插件、管配置、记日志。目标应用进程里的入口负责加载插件。自带 6 个插件（历史个签 / 防撤回 / 消息显示 / 批量撤回 / 文字转语音 / 自动签到）当作示例，想加新功能只写 `plugins/<id>/`，不用碰壳。

## 框架兼容范围

本工程目前使用传统 `de.robv.android.xposed.IXposedHookLoadPackage` / `XC_MethodHook` 接口，适用于实现 Legacy Xposed API 兼容层的框架，例如 Vector、LSPosed 及其保持该接口的衍生分支。构建脚本使用 `api-82.jar`，模块声明的最低 Xposed API 级别同步为 82。框架名称由目标进程运行时尽力识别；无法识别具体实现时会显示“Xposed API 兼容框架（具体实现未识别）”。

这不等于支持所有模块框架 API：仅提供现代 `libxposed` API、而不提供传统 Xposed 兼容层的框架，当前入口不能直接加载本模块，需要另写对应 API 的入口和适配层。

## 运行状态

- 工作台的“模块已激活”不是根据插件配置推测，而是 QQ 进程成功进入模块后回传的运行时心跳。
- 心跳每 3 秒更新；超过 9.5 秒未收到心跳，工作台显示“未激活”。
- 关闭框架中的模块开关后，已经运行的 QQ 进程仍可能保留已注入代码；需要重启 QQ，工作台才能确认没有新的注入心跳。
- 目标应用显示名和版本从 PackageManager / 目标进程动态读取，不固定写成 QQ 9.3.95。

## QQ 版本兼容提示

宿主壳的注入入口并不绑定某个 QQ 版本，但具体插件可能使用 QQ 私有类、私有方法和字段，因此不能据此保证所有 QQ 版本都兼容。

目前 `signature-history`（历史个签）插件的协议和字段结构以 QQ **9.3.95** 为测试基准。插件 APK 声明此基准版本；工作台会将当前安装版本与测试基准比较，版本不一致时显示“未验证”提示，插件启动日志也会记录警告。版本不同不代表一定不可用，但 QQ 更新后私有 API 变化可能导致抓取失败，需要针对新版本重新验证并适配。

## 工程组成

- `shell/`：工作台 APK 壳、Xposed 入口、Provider 跨进程通道和运行状态上报。
- `api/`：插件 API。
- `plugins/`：示例插件、历史个签插件、防撤回插件（`anti-recall`，QQ 9.3.95，模板可在插件面板编辑）、消息显示插件（`msg-display`，QQ 9.3.95，占位符模板可在插件面板编辑）、批量撤回插件（`batch-recall`，QQ 9.3.95）与文字转语音插件（`tts-read`，QQ 9.3.95，长按文本消息菜单里加「朗读」，支持系统 TTS 与 AI TTS；输入 #tts 换行文本后长按发送按钮，合成并发 QQ 语音）。
- `docs/PLUGIN_API.md`：插件开发契约（API v2）。**加插件只写 `plugins/<id>/`，不改 `shell/` 与 `api/`。**
- `tools/`：无 Gradle 构建脚本。
- `dist/`：预编译产物（`qqxw-shell.apk`、`signature-history-plugin.apk`、`anti-recall-plugin.apk`、`msg-display-plugin.apk`、`batch-recall-plugin.apk`、`tts-read-plugin.apk`）。

## 构建

先准备构建脚本要求的依赖文件：`tools/bin/aapt2`、`tools/libs/android.jar`、`tools/libs/api-82.jar` 和 `tools/libs/r8.jar`，再运行：

```bash
bash tools/build.sh
bash tools/build-plugin.sh plugins/hello
bash tools/build-plugin.sh plugins/signature-history
```

本仓库不包含上述二进制依赖（`android.jar`（platform 34）、`api-82.jar`、`r8.jar`、`aapt2`），缺失时只能检查源码，不能直接产出 APK。

## 许可

[MIT](LICENSE)
