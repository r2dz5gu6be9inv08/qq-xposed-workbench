# QQ 工作台

**功能全由自定义插件组成。想要什么功能自己加。**

工作台提供：管插件、管配置、记日志。
功能全靠插件。

项目提供 8 个示例插件：
- 历史个签
- 防撤回
- 消息显示
- 批量撤回
- 文字转语音
- 自动签到
- QQ空间下载
- 匿问我答

## 要求

- 框架：需要 Xposed API ≥ 82
- QQ 9.3.95 验证通过。换版本可能失效，版本对不上时插件面板会显示「未验证」。
- 插件在 manifest 里用 `qxw-target-versions` 声明支持的 QQ 版本：
  `9.3.95` / `9.3.90~9.4.0` / `>=9.3.95` / `<=9.4.0` / `9.3.95+`，逗号可写多个。

## 插件

- `signature-history` 历史个签
- `anti-recall` 防撤回，模板可在面板里改
- `msg-display` 消息显示，占位符模板可在面板里改
- `batch-recall` 批量撤回
- `tts-read` 文字转语音：长按文本消息「朗读」；输入 `#tts` 换行再长按发送，可发 QQ 语音
- `auto-signin` 自动签到
- `qzone-dump` QQ空间下载：按 QQ 号抓说说 / 相册 / 访客 / 留言板
- `anonymous-qa` 匿问我答：按 QQ 号抓问答

`qzone-dump` 的留言板 / 访客 / 心情数走 QZone CGI，cookie 来自 QQ 自带 webview；其余功能走 QQ 内部协议。

## 导入 / 导出

导入（右下角 + → 导入插件）支持一次选多个文件：

- `.apk` 单个插件
- `.json` 分组包：`{"groups":[{"name":"分组名","plugins":["插件id"],"groups":[…]}]}`（也认数组 / 单个 `{name,plugins}`）
- `.zip` 组合包：包内 `*.apk` + `groups.json` → 插件和分组一起导入

导出：分组长按 →「导出」，或右下角 + →「导出全部」，落盘 `/sdcard/Download/qqxw-*.zip`（`groups.json` + `*.apk`），可直接再导入。

Release 资产只有两个：`qqxw-shell.apk`（装壳）和 `qqxw-bundle-<版本>.zip`（8 个插件 + 3 个分组，工作台里一次导入）。

## 目录

- `shell/` 工作台本体：Xposed 入口 + 界面
- `api/` 插件 API（v3）
- `plugins/` 插件
- `docs/PLUGIN_API.md` 插件开发文档。
- `tools/` 构建脚本
- `dist/` 预编译 APK

## 构建

需要 `tools/bin/aapt2`、`tools/libs/android.jar`、`tools/libs/api-82.jar`、`tools/libs/r8.jar`，仓库里没带。

```bash
bash tools/build.sh
bash tools/build-plugin.sh plugins/hello
```

## 许可

[MIT](LICENSE)
