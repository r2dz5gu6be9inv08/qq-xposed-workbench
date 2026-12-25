# QQ 工作台

**功能全由插件组成。想要什么功能，自己加。**

别的模块功能都是定好的，没有就没有。这里壳只干三件事：管插件、管配置、记日志 —— 功能全在 `plugins/<id>/` 里，写一个插件放进去就行，不用改壳。

自带 6 个插件当示例：历史个签 / 防撤回 / 消息显示 / 批量撤回 / 文字转语音 / 自动签到。

## 要求

- 框架：需要 Legacy Xposed API（`IXposedHookLoadPackage` / `XC_MethodHook`），LSPosed、Vector 都行，最低 API 82。只支持 `libxposed` 的新框架跑不了。
- QQ 9.3.95 是测试基准。插件调的是 QQ 私有接口，换版本可能失效——版本对不上时插件面板会显示「未验证」。
- 「模块已激活」是 QQ 进程回传的心跳：3 秒一次，超过 9.5 秒没收到就显示未激活。关掉模块后已注入的代码要重启 QQ 才会消失。

## 插件

- `signature-history` 历史个签
- `anti-recall` 防撤回，模板可在面板里改
- `msg-display` 消息显示，占位符模板可在面板里改
- `batch-recall` 批量撤回
- `tts-read` 文字转语音：长按文本消息「朗读」；输入 `#tts` 换行再长按发送，可发 QQ 语音
- `auto-signin` 自动签到（勾选群聊）

## 目录

- `shell/` 壳：Xposed 入口 + 工作台界面
- `api/` 插件 API（v3）
- `plugins/` 插件
- `docs/PLUGIN_API.md` 插件开发文档。**加插件只写 `plugins/<id>/`，不动 `shell/` 和 `api/`**
- `tools/` 构建脚本（不用 Gradle）
- `dist/` 预编译 APK

## 构建

需要 `tools/bin/aapt2`、`tools/libs/android.jar`、`tools/libs/api-82.jar`、`tools/libs/r8.jar`，仓库里没带。

```bash
bash tools/build.sh
bash tools/build-plugin.sh plugins/hello
```

## 许可

[MIT](LICENSE)
