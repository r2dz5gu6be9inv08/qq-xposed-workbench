# 更新记录

## 2026-12-25 · 第 41 轮：导入按钮箭头居中（对齐）

- 反馈：「导入按钮不好看，它都没对齐」。截图像素实测：`+` 图标墨迹中心与按钮盒中心重合（1781 vs 1781），
  `ic_return_24` 墨迹中心偏上 5.5px、偏左 5px（≈2dp / 1.8dp，density 2.75）。
- 根因：path 照搬 Material keyboard_return（x 2..19 / y 4..16），在 24 视口里视觉中心是 (10.5,10)，不是 (12,12)。
- 改 `shell/res/drawable/ic_return_24.xml`：path 整体平移 (x+1.5, y+2) → 包围盒 x 3.5..20.5 / y 6..18，中心 (12,12)。
- 构建/部署：`tools/build.sh` → `apk_reverse_sign`(androidkey/android) → `dist/qqxw-shell.apk` sha256 497f7fdf…
  → `ih_tools` Success → lspd modules enable → `tools/fix-perms.sh`；未重启 QQ（只改壳 UI）；
  aapt2 dump 确认 pathData 已进 APK。已同步 `/storage/emulated/0/Download/qqxw-shell.apk`。
- 未验证（UI 红线）：居中的实际观感需用户打开面板看。

## 2026-12-25 · 第 40 轮：picker 收尾（自绘回车 / × 关面板 / 左下 + 新建分组 / snack 撤销 / 小白线拖动）

- 新 drawable `ic_return_24.xml`：自绘回车箭头（Material keyboard_return 形 path），替换字体字符 `\u21B5`。
- 分组 picker（`GroupPickerDialog`）：
  - 左下角两个 44dp 圆角方按钮：**「+ 新建分组」**（`ic_add_24`）+ **「导入插件」**（`ic_return_24`）；
    点 + → AlertDialog 输名 → 新组挂根级 → `reloadCfg()` 重读并重建列表；
  - ADD 模式恒为多选（不能退出）；右上 × 直接 `dialog.dismiss()` 关掉整个面板；
  - `cfg/groups` 改非 final，支持新建后重读。
- 轻提示 + 撤销（Snack，4s 自动消失，撤销恢复 cfg 快照）：
  - 分组页：加入分组（已添加 N项）/ 单条移出（已移出 1项）/ 多选移出（已移出 N项）；
  - 主页：移入分组（已移入 N项）/ 移出分组（已移出 N项）/ 长按移入（已移入 1项）/ 新建分组（已新建分组「x」）。
- 16 语言新增：`snack_added_count` / `snack_removed_count` / `snack_moved_count` / `snack_group_created`。
- `ActionSheet` 小白线拖动重做：窗口改全屏（`lp.height=MATCH_PARENT`）+ 底部对齐 wrap；拖动改 `sheet.setTranslationY(dy)`
  （不靠 window lp.y），>90dp 松手 dismiss，否则动画回弹；点面板外空白也关闭（wrap 点击）。
- 构建/部署：`tools/build.sh` → `apk_reverse_sign`(androidkey/android) → `dist/qqxw-shell.apk` sha256 a9b79046…
  → `ih_tools` Success → `tools/fix-perms.sh`；未重启 QQ（只改壳 UI）。
- 未验证（UI 红线）：新按钮 / 新建分组 / × 关面板 / snack 撤销 / 小白线拖动 需用户开界面看。

## 2026-12-25 · 第 39 轮：主页面 FAB + 分组 picker 勾选联动 / 树线 / 导入 / 去取消

- 主页面：删掉底部「新建分组 / 导入插件」两个大按钮 → 右下角正方形圆角 + FAB（`fabMain`，`bg_fab` + `ic_add_24`，56dp）；
  点 FAB 弹 ActionSheet「新建分组 / 导入插件」；多选模式下 FAB 隐藏。
- 分组 picker（`GroupPickerDialog`）：
  - 默认进入就是多选；右上多选按钮图标换成 ×（`ic_close_24`）；
  - **勾选联动（单向）**：勾分组 → 其内插件 + 嵌套子组全部勾上；取消分组 → 一起取消；
    取消勾某个插件 → 它的祖先分组跟着取消；手动把组内插件全勾上 → **不会**自动把分组勾上；
  - 展开分组后，子级左侧按嵌套层数显示竖线（细白线，嵌套几层就几根）；
  - 底部删掉「取消」按钮，只留右下「确定」；
  - 左下角新增「↵」方块按钮 = 导入插件（`OnImport` 回调，GroupActivity 接 `PluginImport.start`；导入成功后重新打开 picker）。
  - `selectable` 改由 config 全量构建（不受折叠影响），`confirm()` 折掉被父组覆盖的子键只交顶层 key。
- 新增 `PluginImport`（SAF + 校验 + 落盘 + 启用 + 同步），MainActivity / GroupActivity 共用。
- 16 语言新增 `cd_add`；`empty_plugins` 改为「点右下角 + 导入插件」。
- 构建/部署：`tools/build.sh` → `apk_reverse_sign`(androidkey/android) → `dist/qqxw-shell.apk` sha256 059c68f0…
  → `ih_tools` Success 0.4.0 → `tools/fix-perms.sh`；未重启 QQ（只改壳 UI）。
- 未验证（UI 红线）：需用户开界面看 FAB / picker 联动 / 竖线 / 导入 / 无取消按钮。

## 2026-12-25 · 第 37 轮：面板新增 `checklist` 控件（勾选列表）→ auto-signin 改勾选选群

- 用户：「咱们非得自己手动输入群号吗？为啥不能勾选呀？？？」→ 面板 schema 没有多选控件，属 **SDK 缺口**，
  给壳补一个通用 `checklist` 类型（**Api.VERSION 2 → 3**），auto-signin 面板改用它。
- 壳（`shell/.../PluginPanelDialog.java`）新增 `type:"checklist"`：
  - 读 `data/<dataKey>.json` 的条目（顶层数组 / items / list / data），逐行「○ 未选 / ● 已选 ✓」勾选；
  - schema 字段：`key`(prefs 键)、`dataKey`、`valueField`、`titleField`、`subField`、`selectAll`、`invert`（后两个给了文案才出小号文字按钮）；
  - 勾选集写回 prefs `key`（换行分隔），插件 `ctx.getConfig("selected")` 直接读；
  - 每行 44dp 可点、checkbox 22dp 圆形（描边/实心 + ✓）；
  - 头部 `已选 N / 总数`；数据文件被插件改写后 800ms 轮询 mtime 自动重画（弹窗关掉即停）。
- api：`Api.VERSION = "3"`；docs/PLUGIN_API.md 补 checklist 一行 + 版本历史 v3。
- 插件 `auto-signin`：
  - `qxw-api-version` 2 → 3；面板 9 项：`enabled` → `mode` → `note` → 「签到」区（sign_now / 签到记录）→ 「群聊」区（刷新群列表 / **checklist 已选群聊**）；
  - 删掉 `input selected`（手动敲群号）+ `sel_toggle` / `sel_invert` 按钮 + `data 群列表` 行；
  - `AutoSigninPlugin.java` 删掉 4 条 `_act_sel_*` 命令轮询 + `selectKind()` + `joinLines()`（死代码，且每 400ms 少 4 次跨进程读）。
- 构建/部署：`tools/build.sh` → sign → `dist/qqxw-shell.apk`(sha 83a8575e…) → ih_tools Success
  → lspd cli modules enable → `sh tools/fix-perms.sh`（appops 两级 + 10008 + PingReceiver）
  → `build-plugin.sh` → sign → `dist/auto-signin-plugin.apk`(sha a3135c89…) → cp 到 /sdcard/qqxw/plugins、壳 files/plugins(u0_a238 600)、Download
  → silent_ops 静默重启 QQ → log `auto-signin loaded` / `host loaded ok=6 fail=0`；runtime_status 里 `plugin_api:"3"`。
- 未验证（UI 红线）：勾选列表实际渲染与勾选交互需用户打开面板看一眼（无前台走查）。

## 2026-12-25 · 第 36 轮：auto-signin 面板重排（分区 + 按钮瘦身）

- 用户反馈「自动签到的 UI 懒得喷」→ 面板结构重做，**只改 `plugins/auto-signin/`，不动壳**。
- 原问题：5 个 48dp 全宽主色按钮连排（刷新 / 全选 / 全不选 / 反选 / 立即签到）没有层级；
  「已选群号」输入框排在按钮后面（改完看不到结果）；群列表入口在最底（选之前看不到有哪些群）；全篇无分区；标题与开关 label 重复「自动签到」。
- 改 `assets/qxw-panel.json`：
  - 顺序 → 开关 → 名单模式 → 说明 → 「群聊」分区（群列表 / 刷新群列表 / 已选群号 / 全选·全不选 / 反选）→ 「签到」分区（立即签到 / 签到记录）；
  - 新增两个 `text` 分区标题（群聊 / 签到），15 语言；
  - 全选 + 全不选 合并成一个切换按钮 `sel_toggle`（已全选 → 清空，否则 → 全选），按钮 5 → 4；
  - 开关 label「自动签到」→「每天自动签到」，desc →「每天为已选群聊签到一次」（15 语言）。
- 改 `AutoSigninPlugin.java`：新增命令 `_act_sel_toggle` / `_sel_toggle_seen` + `selectKind("toggle")`；旧 `sel_all` / `sel_none` 通道保留。
- 构建/部署：build-plugin.sh → apk_reverse_sign(keystore androidkey/android) → `dist/auto-signin-plugin.apk`（sha256 cb7e230f…）
  → cp `/sdcard/qqxw/plugins/auto-signin.apk` + 壳 `files/plugins/auto-signin.apk`（chown u0_a238 600）+ `Download/auto-signin-plugin.apk`
  → silent_ops 静默重启 QQ → log「auto-signin loaded / host loaded ok=6 fail=0」。
- 实测切换按钮：selected 33 群 → toggle → 0 → toggle → 33（log「select toggle -> 0 / 33」），已复原 33。
- 面板 UI 即时生效：`PluginPanelDialog` 每次开面板都从插件 APK 重新读 schema，无需重启壳。

## 2026-12-25 · 第 35 轮：新插件 auto-signin（QQ 群打卡自动签到）

- 新插件 `plugins/auto-signin/`（id `auto-signin`，api v2，基准 QQ 9.3.95）。**只加插件，不动壳/API**。
- 机制：`com.tencent.mobileqq.troop.clockin.handler.TroopClockInHandler.y0(groupUin, uid)` → `OidbSvc.0xeb7`（service_type 1）签到；
  回包经 `BusinessHandler.notifyUI(type=1, ok, Object[]{troopUin, memberUin, StSignInWriteRsp})` 抓取 → `ret.code/msg`。
  群列表 `QRoute.api(ITroopListRepoApi.class).getTroopListFromCache()` → `List<TroopInfo>`（troopuin / troopname）。
- 面板：`enabled` 开关（每天自动一次）、`mode` 白名单/黑名单（默认白名单）、
  `refresh` / `sel_all` / `sel_none` / `sel_invert` / `sign_now` 按钮、
  `selected`（每行一个群号，按钮会改写它）、`data` 群列表 / 签到记录；15 语言。
- 全反射，无 QQ 编译期依赖；worker 单线程串行签到（1.8s 间隔 / 12s 超时）；命令通道 `_act_*` + `*_seen` 游标。
- 坑：未登录 / 后台冷启动时 `isTroopListInited()==false` 群缓存恒 0（用户登录后立刻 33 群），别为此改代码。
- 沉淀：`shared/knowledge/qq/qq-group-signin-oidb-0xeb7.md`。

## 2026-12-25 · 第 30 轮：修分组页漏多语言（语言=English 时快捷按钮还是原始 JSON）

- 现象：分组页里插件行的快捷按钮显示成 `{"zh":"立即扫描","en":"Scan now","ru":"Сканировать сейчас"}` 原文，
  行内插件名仍是中文（防撤回 / 批量撤回）——语言设置是 English，切不到。
- 根因：第 29 轮的多语言只接了 `MainActivity` / `PluginPanelDialog` / `DataListActivity`，`GroupActivity` 是漏网之鱼：
  - `buildRow` 的 quick button 用 `qItem.optString("label", …)` → 多语言对象被 toString 成 JSON 原文
    （长文本还把 weight=1 的名字列压到 0 宽，看起来像名字没显示）；
  - 插件名只 `customName → m.label → id`，没有 `PanelI18n.pick(schema,"title")`；
  - quick options 读 `opts.optString(i)` 原始字符串、Dialog 标题 `optString("label")`；
  - `addPlugins` 候选列表同样漏 title。
- 修（只改 `shell/src/.../GroupActivity.java`，不动 api/插件）：
  - `schemaOf(id)` 提到取名字之前；名字链 = customName → PanelI18n.pick(schema,"title") → meta.label → id；
  - quick button → `PanelI18n.pick(qItem,"label", getString(R.string.plugin_btn_run))`；
  - quick options → `PanelI18n.parseOptions` 拆 value/label，显示 labelOf、存 value，Dialog 标题 pick；
  - `addPlugins` 标签补 title 回退。
- 构建/部署：`tools/build.sh` → apk_reverse_sign(keystore androidkey/android) → `dist/qqxw-shell.apk` → ih_tools Success(vc4)
  → pm grant ×2 + appops READ/WRITE/10008 allow → PingReceiver 广播（runtime_status.json 在）。
- 未验证（UI 红线）：分组页渲染需用户实机看一眼：English 下 Other 组应显 "Scan now"，Recall 组应显 "Anti-recall" / "Batch recall"。

## 2026-12-25 · 第 29 轮：插件面板多语言（随设置切语言）+ 壳扩到 16 种语言

- 现象：设置里选 English / Deutsch / 其它语言，壳界面切了，但**插件面板（qxw-panel.json 里的 label / title）还是中文**——因为插件文案是各插件 assets 里写死的纯字符串，没有任何多语言机制。
- 根因：`PluginPanelDialog` / `MainActivity` 直接 `it.optString("label")` 取原文；`qxw-panel.json` schema 也没有语言维度。
- 壳（**加插件不动壳，只是补齐缺失的语言维度**）：
  - 新增 `PanelI18n`：schema 字段值可为「纯字符串」（旧写法）或「语言表对象」`{"zh":"…","en":"…","ja":"…"}`；
    解析顺序 `toLanguageTag → 语言码 → 语言-地区 → en → 表内第一个 → def`（大小写/`_`-`-` 归一）。
    另含 `parseOptions`（options 元素可写 `{"value":存prefs的值,"label":语言表}`）与 `labelOf`。
  - `PluginPanelDialog`：label / desc / hint / title / example title+hint+lines / note 的 `text` 字段 / options 全部走 PanelI18n；
    options 的「存值」与「显示名」分离（`增量`/`全量`、`系统 TTS`/`AI TTS`、`OpenAI兼容` 这些值写 prefs 不变；中文值写死的 plugin 代码不受影响）。
    顺手修：`note` 项以前只读 `label`，tts-read 写在 `text` 里 → 笔记一直是空白；现在 label 空则回落 `text`。
    顺手修：`已复制 <token>` 的 toast 改字符串资源。
  - `MainActivity`：插件列表显示名优先用 schema 的本地化 `title`（再退 meta.label / id）；quick button/options 的 label 也走 PanelI18n。
  - `DataListActivity`：刷新/已刷新/复制/暂无数据/已复制/N条 等写死中文改走字符串资源。
  - `SettingsActivity`：修语言弹窗的去重判断（原来拿 LANG_NAMES 跟 lang 码比，永远不相等）。
  - 新增字符串 `act_refresh` / `toast_refreshed` / `toast_copied_token`；补齐 7 个旧语言缺的 `cd_more` / `accounts_inactive_tip`。
- 语言扩到 **16 种**：新增 `values-zh-rTW`(繁體) / `values-pt` / `values-it` / `values-nl` / `values-tr` / `values-vi` / `values-th` / `values-id`；
  `ThemeManager.LANGS/LANG_NAMES` 同步（3 张表顺序一致，Settings 语言单选里出现）。每种 117 条 key，全部对齐（脚本核对过）。
- 插件：5 个 `plugins/*/assets/qxw-panel.json` 改多语言（每份 15 个语言：zh/en/ru/ja/ko/fr/de/es/it/pt/nl/tr/vi/th/id，共 40 处语言表；缺 zh-TW 时自然回落到 zh）。
  版本：anti-recall 0.1.1 / batch-recall 0.1.1 / msg-display 0.1.2 / signature-history 0.2.1 / tts-read 0.3.3；壳 0.3.0→0.4.0。
- 构建/部署：build.sh + 5 插件构建 → apk_reverse_sign(keystore androidkey) → ih_tools 装壳(vc4) → 插件 cp 到 /sdcard/qqxw/plugins + 壳 files/plugins(chown u0_a238 600) →
  lspd modules enable → pm grant ×2 + appops set --uid READ/WRITE allow + appops 10008 allow → PingReceiver 广播 → silent_ops 静默重启 QQ。
  验证：/sdcard/qqxw/log.txt `host loaded ok=5 fail=0`；aapt2 dump configurations 里出现 id/it/nl/pt/th/tr/vi/zh-rTW。
- 未验证（UI 红线）：切语言后插件面板实际渲染需用户实机看；QQ 内插件 toast/弹窗文案（batch-recall / tts-read）本轮未接多语言，仍中文。
- 沉淀：`shared/knowledge/android/panel-json-i18n-by-field.md`。

## 2026-12-25 · msg-display 0.1.1：修尾注与表情回应重叠（锚点跟随最靠下兄弟）

- 现象：群消息有「表情回应」时，尾注（时间戳+seq）与表情回应叠在同一行（截图为证）。
- 根因：尾注 TOP 固定 `connect(TOP → 气泡 BOTTOM)`，表情回应（msgtail 容器）同样挂在气泡下方 → 同一行。
- 修：`plugins/msg-display` 新增「锚点跟随」——
  `pickBottomAnchor()` 挑底部最靠下的可见兄弟（排除尾注自己）→ `applyConstraints(root, rec, topAnchorId)` 把 TOP 挂到它 BOTTOM；
  左右对齐仍跟气泡（位置不变）；`OnLayoutChangeListener` + `OnGlobalLayoutListener` 后重算，表情回应增删/展开会自动重锚；
  锚点 id 不变则不重复 applyTo（`WeakHashMap<View,Integer>` 记录），避免 68/s 高频重排。
- 中间还查了 QQ 9.3.95 dex：表情回应视图在 `com.tencent.mobileqq.aio.msglist.holder.component.msgtail`（`AIOGeneralMsgTailContentComponent` / `MsgTailFrameLayout` / `AIOEmoReplyAdapter`）。
- versionCode 1→2 / 0.1.0→0.1.1。产物 `dist/msg-display-plugin.apk` sha256 6a9c6acd…，已置 `/sdcard/qqxw/plugins/msg-display.apk` + Download，静默重启 QQ → 5 插件 loaded。
- 未验证（UI 红线）：需用户在群里滑到有表情回应的消息确认尾注已在表情回应下方。

## 2026-12-25 · tts-read 0.3.2：修语音点播放立刻停（silk 采样率只认 8/12/16/24k）

- 现象：AI TTS 语音发出去了，但点播放立刻停。日志 `silk encode ok: sr=32000`。
- 根因：MiniMax 返回 32kHz；`SilkCodec.isSupportedSampleRate` 之前把 32k/44.1k/48k 也算「支持」，于是按 32k 编码 → 流能发不能播。
  （QAuxv TTS 实现同样只允许 8000/12000/16000/24000。）
- 修：`isSupportedSampleRate` 收紧到 8/12/16/24k，新增 `normalizeSampleRate`（不支持 → 24000）；encode 里重采样到 24000。
  MiniMax 请求体 `audio_setting.sample_rate` 32000 → 24000（解码后即 24k，无需重采样）。
- 产物：`dist/tts-read-plugin.apk` sha256 bd906d65…，已部署 + 静默重启 QQ。

## 2026-12-25 · tts-read 0.3.1：加 MiniMax T2A v2 协议

- 根因：用户 AI TTS 报 HTTP 404。`ai_url` 配错（`/v1/mt2a_v2` → 应为 `/v1/t2a_v2`），且插件只发 OpenAI 请求体，不认 MiniMax 的 hex JSON 响应。
- 面板加 `ai_protocol`（OpenAI兼容 / MiniMax T2A v2）；地址含 `t2a_v2` 时自动按 MiniMax 走。
- `TtsPlayer.doAiHttp` 拆 `buildOpenAiBody` / `buildMinimaxBody`：
  - MiniMax：`{model,text,stream:false,output_format:"hex",voice_setting:{voice_id,speed∈[0.5,2],vol,pitch},audio_setting:{format,sample_rate:32000,bitrate,channel:1}}`；
  - 响应 JSON 解析：`base_resp.status_code!=0` 报 `MiniMax 错误 <code>: <msg>`；成功取 `data.audio` hex → 字节（`hexToBytes`），再交给 AudioDecoder 自动转 PCM。
- 已把用户配置 `ai_url` 修正为 `https://api.minimaxi.com/v1/t2a_v2`、写入 `ai_protocol=MiniMax T2A v2`（直连实测 HTTP 200 / base_resp 0 / audio hex=ID3 mp3）。
- 产物：`dist/tts-read-plugin.apk` sha256 5ac648dc…，已部署 + 静默重启 QQ → tts-read loaded。

## 2026-12-25 · tts-read 0.3.0：AI TTS 任意格式自动转 PCM 发送

- 新增 `AudioDecoder`：任意音频格式（mp3 / wav / opus / aac / flac）→ PCM16LE 单声道。
  - MediaExtractor（按内容嗅探容器）+ MediaCodec 解码；float / 8bit 输出转 16bit；多声道下混到单声道；
  - 裸 PCM 按 24kHz 单声道 16bit LE 直通；选了 pcm 但实际返回容器格式时按嗅探结果解码。
- `TtsSender`：去掉「AI TTS 只能 pcm 才能发语音」的限制；任何格式经 `decodeAndSend` 解码后走原 silk 发送链路。
- 面板 `ai_format` 下加一行说明；versionCode 3→4 / versionName 0.2.1→0.3.0。
- 产物：`dist/tts-read-plugin.apk` sha256 64676fdf…，已置 `/sdcard/qqxw/plugins/tts-read.apk` + Download，静默重启 QQ → 5 插件 loaded，tts-read 43/43 hook。

## 2026-12-25 · 封口壳 API（合入 improved 包，本机重编 + 部署验证）

- 壳：
  - DataListActivity 数据路径对齐 `/sdcard/qqxw/data`（保留 `files/data` 回退），右上加「刷新」+ onResume 自动重载；
  - PluginPanelDialog `countDataItems` 改收原文、支持顶层 JSON 数组；未知 `type` 安静跳过（不再误渲染成小标题）；
  - PluginContextImpl：Hook 回调异常不再 `catch (Throwable ignored)`，统一 `Log.e("QXW", "[<id>] hook <phase> error at <target>", t)`；
  - RuntimeInfo 心跳 1.5s→3s / 活跃窗口 4.5s→9.5s；SharePrefs 临时文件 `.tmp.<pid>`。
- 新增根目录 `AGENTS.md`（加插件只动 `plugins/<id>/` 硬约束 + v2 API 速查 + 弱网根因 + 重装权限四连），`docs/PLUGIN_API.md` 同步。
- 产物：`dist/qqxw-shell.apk`（291098B，sha256 6b0add29…）；已 ih_tools 安装、授权、启用模块、PingReceiver 唤醒、静默重启 QQ → 5 插件 loaded。
- 弱网（:MSF `ShouldUseInterpreterEntrypoint` SIGSEGV）与本次壳改动无关。
- **弱网解法（随后验证成功）**：`cmd package compile -m verify -f com.tencent.mobileqq`（卸掉 speed-profile AOT）→ 静默重启 QQ → :MSF 0 崩（>2.5 分钟，MSF 全程存活）。bg-dexopt 回填后可能复发，复发再跑。

## 2026-12-24 · 弱网排查 + 文件通道 IPC（未解决 MSF ART 崩溃）

- 弱网根因：`com.tencent.mobileqq:MSF` 每 ~10s `art::ClassLinker::ShouldUseInterpreterEntrypoint` SIGSEGV。
  二分到底：只要主进程 `Class.forName(PluginHost)` 一行就触发（不调用/无 IPC/无插件/无 hook），
  不是我们代码哪行能绕的。详见 shared/pitfalls/xposed/vector-msf-art-crash-module-classload.md。
- IPC 大改（仍保留，功能可跑）：ContentProvider → /sdcard/qqxw 文件通道
  - 新增 SharePrefs（文件版 SharedPreferences）；HostChannel 全改文件读写；
  - SignStore.dataDir → /sdcard/qqxw/data；RuntimeInfo 读文件；PluginStore.syncShare 镜像 config + 插件 APK；
  - Manifest 加 READ/WRITE_EXTERNAL_STORAGE + requestLegacyExternalStorage；已 pm grant；旧 prefs 已迁移。
- XposedEntry：不再 hook android.app.Application#attach（改 ActivityThread 反射轮询 getApplication）。
- 心跳：挪后台线程，400ms→1500ms（ACTIVE_WINDOW 1200→4500ms）。
- 控制实验用的 dummy 模块已卸载；产物 dist/qqxw-shell.apk 已同步 Download。

## 2026-12-24 · 下拉刷新第二轮：数字匀速爬升 / 全局刷新标志 / 抓取提速 / 跨进程死锁

- signature-history 插件：
  - **全量 = 从头重数**：全量 job 不再预载旧数据（旧文件留到抓完才覆盖），进度从 0 起；增量仍以旧数据打底。
  - **每抓到一条就上报** `_progress = uin:count:pages:ts`（不再等整页）；新增 `_queue`（当前+排队 uin）作为刷新状态的唯一真相；
    进度/队列/putData 全部经独立 `qxw-sig-pub` 线程发（原先在 synchronized 内直接 `ctx.setConfig` 跨进程 IPC，
    provider 不响应时锁不释放 → QQ 主线程超时回调被堵 → 抓取永久卡死，实测 06:43 发生过一次）。
  - 提速：命令轮询 1200→300ms、页间 800→150ms、等回包 15s→8s。
  - 失败包 ret≠0 直接 abort（不落盘、不覆盖旧数据）；全量抓不到东西/未 over 时不覆盖旧数据。
- 壳：
  - 列表页数字改为「每 60ms 读一次真实条数，显示值每次最多 +1」→ 匀速、每个数字都过一遍，永不超出真实值；
    去掉补间动画；行只建一次、原地改数字/圆环（不再整表重建）；`_queue`/`_progress` 驱动状态。
  - 详情页同样认 `_queue`/`_progress`：外面批量刷新时点进去立刻亮刷新标志，头部条数跟着涨。
  - **PtrLayout z 序修复**：content 插到 0 层（原先 spinner 被内容盖住 → 下拉/刷新根本看不到圆环）；
    push 模式回弹走动画不再瞬跳；截获首帧即显示圆环；刷新中转风格圆环立即跟着变（读外层 googleColors）。
- 产物：dist/qqxw-shell.apk、dist/signature-history-plugin.apk 已重签、安装、部署，静默重启 QQ；实测全量 1948819587 → count 160。

## 2026-12-24 · 面板卡片化 / 下拉刷新 / 实时激活 / 三插件修复

- 壳（v0.2.0，本轮必须改壳）：
  - 插件面板：所有开关/滑块/选项/输入/占位符都放进圆角卡片（surfaceContainerLow + 1px 描边）；标签 15sp medium、
    描述 12sp sub；`text` 改分组小标题（13sp medium 主题色）；新增 schema 类型 `note`（浅色提示条）
    与 `example`（等宽 + 主题色使用示例块，支持 `lines` / `title` / `hint`）；switch 支持 `desc`。
  - 模块激活判定：心跳 60s→400ms，新鲜窗口 3min→1.2s；主页每 200ms 只刷 hero 状态（不重建列表）。
  - 历史个签 QQ 列表页：PtrLayout 下拉刷新（Google 四色/主题色圆环、阻尼、阈值、悬浮/下推）；
    右上三点 → 刷新交互小窗；刷新中该行圆环 + 内容右移；400ms 轮询 + 条数滚动动画；
    下拉一键批量重抓所有 QQ；模块未激活时 Snack 轻提示；404 → 明细页也加了下拉刷新 + 500ms 实时刷新。
  - 新增 PtrLayout.java / RingSpinner.java / ic_more_vert_24.xml；strings 增 cd_more / accounts_inactive_tip。
- signature-history 插件：支持 `_act_batch` + `_act_batch_uins` 批量刷新队列。
- msg-display 插件：锚点改为「面积最大的带 id 子 View」（+ 首次布局完成后重算），修表情消息尾注与表情重叠。
- batch-recall 插件：多选栏 5 个按钮改 weight=1 等分（去 margin，居中）。
- tts-read 插件：PttElement 补 `waveAmplitudes`（32 段 PCM 峰值），疑为本端气泡空白主因（待实测确认）；
  面板开关改名「语音发送（#tts）」+ desc + `example` 使用示例。
- 产物：dist/qqxw-shell.apk（278810B）、tts-read / msg-display / batch-recall / signature-history 插件均已重签、安装部署、静默重启 QQ，5 插件 loaded。

## tts-read 0.2.1：修本端语音空白 / 末尾截断 / 加试听弹窗（2026-12-23）

- `plugins/tts-read` 0.2.1（versionCode 3）：
  - 长按发送改为弹窗：可编辑文本 + **试听**（按当前引擎读，不关窗）/ 发送 / 取消；
  - 发语音改走 QQ 自己的 `IMsgUtilApi.createPttElement(origPath, durationMs)`（QRoute.api）：QQ 会把 silk 拷到
    自己富媒体目录并设好 PttElement.filePath → 修本端气泡空白、点不了播放（对端正常）的问题；失败回退手搓 PttElement；
  - duration 改 `ceil(实际秒)` 并传毫秒（QQ 内部 `roundToInt(ms/1000)`）→ 修语音末尾几个字被截断；
  - SilkCodec 尾部不足 20ms 的 PCM 补零凑整帧。
- 产物：`dist/tts-read-plugin.apk`（66006B，sha256 af80b5aa…），已同步 Download 与壳 `files/plugins/tts-read.apk`；静默重启 QQ 后 loaded。
- 弹窗/试听/本端气泡显示需用户实机验证。

## tts-read：长按发送 → QQ 语音（2026-12-23）

- `plugins/tts-read` 0.2.0（versionCode 2）：
  - 输入 `#tts` 换行文本 → 长按发送按钮 → 系统 TTS 合成 PCM → silk 编码 → 直接发一条 QQ 语音消息；
  - 输入栏：hook `com.tencent.mobileqq.aio.input.simpleui.a#d(ViewBinding)` after，按类型取 Button/EditText → `setOnLongClickListener`；
  - 会话：hook `com.tencent.aio.base.chat.ChatPie#t(...)` after，取字段 h=AIOParam → AIOSession → AIOContact(d/e/f)；
  - 发送：`com.tencent.qqnt.msg.f.f()` → `ag.generateMsgUniqueId/sendMsg` + `MsgElement(elementType=4)+PttElement`；
  - silk：QQ 自带 `com.tencent.mobileqq.utils.SilkCodecWrapper`（libcodecsilk），头 `RecordParams.getSilkHeadBytes(sr)`，
    20ms/帧 + `[u16 LE len][payload]`，与 QQ/QAuxv 的 silk 文件格式一致；
  - 系统 TTS PCM：`UtteranceProgressListener.onAudioAvailable`，空则回退解析 synthesizeToFile 的 WAV；
    AI TTS 走 `requestAiBytes`，发送语音时仅支持 `ai_format=pcm`（24k）。
  - 面板新增 switch `send_enabled`（默认 true）。
- 产物：`dist/tts-read-plugin.apk`（61910B，sha256 3a13d92814d8646a…），已同步 Download 与壳 `files/plugins/tts-read.apk`；静默重启 QQ 后 logcat 见 hooks installed + plugin loaded。
- 端到端长按发送未实机走查（需用户试）。

## 插件全量迁 API v2 + 壳 v2 安装（2026-12-23）

- 5 个插件（signature-history / anti-recall / msg-display / batch-recall / tts-read）的 hook 全部改用 v2 `ctx.hook(...)` + `HookParam`；6 个插件 `qxw-api-version` 升 2。
- PluginLoader：旧版只按 apk 大小判断换没换、决定是否清 odex —— 恰好遇到等长更新会复用旧 dex。改为 `len:mtime` stamp 文件，变了就清 `odex/<id>`。
- 已安装壳 v2（ih_tools）并把插件写入工作台 `files/plugins/`，静默重启 QQ 验证：5 插件全部 loaded，无新 crash。
- 产物：`dist/qqxw-shell.apk`（258252B，sha256 3c55624e5b6d7849…）+ `dist/*-plugin.apk`；/storage/emulated/0/Download/ 已同步。

## API v2 封口：加插件不再改壳（2026-12-23）

- 背景：此前每加一个插件都要扩展壳 API（hookMethodEx → hookMethodExResult → …）或往 PluginPanelDialog 里加控件类型，壳被追着改。
- api 包（向后兼容，`Api.VERSION` 1→2）：
  - 统一 hook 契约：`hook` / `hookConstructor` / `hookAllMethods` / `hookAllConstructors` + `HookParam`（thisObject/args/setArgs/isBefore/result/setResult/throwable/setThrowable）；
  - `findClass(className)`；旧 hookMethod / hookMethodEx / hookMethodExResult 保留；
  - `Api.compatible(required)`：插件 meta `qxw-api-version` <= 壳版本即可加载（旧插件 api=1 继续可用）。
- 壳：
  - PluginContextImpl 实现 v2 hook（HookParamImpl 包装 MethodHookParam）；
  - 新增 `DataListActivity`（通用数据页）：读 `files/data/<key>.json`（数组 / items / list / data 四种形状），支持 titleField / timeField / subField / copyField，点条复制、右上复制全部；
  - 面板 schema `data` 项通用化（signature_history 保留旧账户页兼容），并可透传上述字段；
  - Manifest 注册 DataListActivity；versionCode 2 / versionName 0.2.0；
  - PluginLoader 改为 `Api.compatible` 检查。
- 文档：新增 `docs/PLUGIN_API.md`（插件契约：加插件只动 plugins/，壳与 api 不动；schema 全表；hook API；版本兼容规则）。
- MainActivity 导入插件时的 api 校验同步改为 `Api.compatible`（否则会拦截 api=1 的老插件）。
- 产物：`dist/qqxw-shell.apk`（258252B，sha256 99d0aeb8e5f19df5…）、`dist/qqxw-api.jar`，已复制 `/storage/emulated/0/Download/qqxw-shell.apk`；未安装。

## 文字消息转语音插件 tts-read + 壳 hookMethodExResult（2026-12-23）

- 新增 `plugins/tts-read`（id `tts-read`，APK：`tts-read-plugin.apk`，QQ 9.3.95）：
  - 长按任意带文本的消息 → 弹出菜单追加一项「朗读」；点击后读该消息文本。
    - 内容菜单列表：hook 内容组件基类 `BaseContentComponent` 的全部 43 个 `f2()Ljava/util/List;` 实现类，
      after 里把「朗读」项（`com.tencent.qqnt.aio.menu.i`，即 CopyMenuItem，构造 `(Context, AIOMsgItem)`）追加到返回 List（新建 ArrayList）。
    - 菜单项行为：`com.tencent.qqnt.aio.menu.ui.e`（9.3.95 的 AbstractQQCustomMenuItem）的 `b()`=图标、`c()`=viewId、
      `g()/h()`=标题、`f()`=副标题、`k()`=点击、`i()/j()`=布尔；用 WeakHashMap 认出我们自己的实例后逐个替换（其余返回 KEEP 不改）。
    - 文本提取：`AIOMsgItem.getMsgRecord().getElements() → getTextElement().getContent()`，空文本不显示菜单项。
  - 插件面板配置：`tts_engine`（系统 TTS / AI TTS）；系统语速/音调（50–200%）；
    AI TTS：`ai_url`（默认 OpenAI `https://api.openai.com/v1/audio/speech`）、`ai_key`、`ai_model`、`ai_voice`、
    `ai_format`（mp3/wav/opus/aac/flac/pcm）、`ai_speed`、`ai_instructions`、`ai_extra`（额外 JSON 合并进请求体）。
    - AI TTS 走 OpenAI 兼容 HTTP POST（JSON body → 音频字节），落 `cache/qxw_tts/` 后 MediaPlayer 播放；pcm 用 AudioTrack（24kHz 单声道）。
  - 壳 API 扩展（向后兼容，`Api.VERSION` 仍为 1）：`PluginContext.HookCallbackWithResult` + `KEEP` 哨兵 + `hookMethodExResult`（after 返回值可替换原结果）；
    `PluginContextImpl.hookMethodExResult` 实现。**壳 `qqxw-shell.apk` 需与插件一起更新**。
  - 未安装、未重启 QQ（用户自装）；未实机走查。
- 产物：`dist/qqxw-shell.apk`（250060B，sha256 68273d28…）、`dist/tts-read-plugin.apk`（37334B，sha256 90ad32a4…），
  已复制 `/storage/emulated/0/Download/{qqxw-shell.apk,tts-read-plugin.apk}`。
- 沉淀：`shared/knowledge/xposed/qq-9-3-95-aiomenu-tts.md`。

## 修复：加载 batch-recall 后 QQ 无法打开（2026-12-23）

- 根因：`BatchRecallPlugin.onLoad`（运行在 `Application.attach` 的 after hook 里，QFix `ApplicationDelegate` 尚未初始化）做了
  `Field.get(null)` 静态字段读取，触发 `multifoward.b.<clinit>` → `ViewUtils.<clinit>` → `ApplicationDelegate.getResources()` NPE，
  `ExceptionInInitializerError` 让 `ViewUtils` 在该进程永久初始化失败；之后 QQ 启动
  `LiuHaiUtils.<clinit>` → `ViewUtils.dip2px` 抛 `NoClassDefFoundError`，`SplashActivity.onCreate` 闪退，形成启动必崩循环。
- 修复：onLoad 只注册 hook（`Class.forName(..., false)` 不初始化类），把反射初始化改成 `ensureReflection()`，
  延迟到点击图标（`doRecall`）时执行；补 `selectUtil` 空值保护。
- 产物：`dist/batch-recall-plugin.apk`（sha256 `090fa664…`），已复制壳 `files/plugins/` 与 `/storage/emulated/0/Download/`。

## 批量撤回插件 batch-recall（2026-12-23）

- 新增 `plugins/batch-recall`（id `batch-recall`，APK：`batch-recall-plugin.apk`）：
  - hook `com.tencent.mobileqq.aio.input.multiselect.MultiSelectBarVB#onCreateView`，
    在多选操作栏末尾插入紫色撤回图标（#BA9DF5，矢量路径沿用 QAuxv 的 recall 图标）。
  - 点击后从 `multifoward.b.f(mviContext)` 取选中消息 msgId，按每批 10 条调用
    `IKernelMsgService.recallMsg(Contact, ArrayList<Long>, IOperateCallback)`，批次间隔 3.5s，随后退出多选。
  - 会话信息取自 VB 的 AIO 上下文 → `AIOParam.p() → AIOSession.b() → AIOContact(d/e/f)`；
    Contact 用 `kernelpublic.nativeinterface.Contact`。
  - 仅适配 QQ 9.3.95；未安装、未重启 QQ、未前台走查。
- 产物：`dist/batch-recall-plugin.apk`（33238B，sha256 1cd97cf1…），已复制 `/storage/emulated/0/Download/batch-recall-plugin.apk`。

## 消息显示插件 msg-display + 壳 hookMethodEx（2026-12-23）

- 新增 `plugins/msg-display`（id `msg-display`，APK：`msg-display-plugin.apk`）：
  - hook `AIOBubbleMsgItemVB#handleUIState(MviUIState)`，气泡绑定时在气泡根 ConstraintLayout 里追加一行小字
    （LinearLayout id 0x114515 + TextView id 0x114516，ConstraintSet clone → connect → applyTo，对齐同 QAuxv）。
  - 默认：圆角灰底 + `msg_format = ${formatTime} ${shmsgseq}`，`time_format = yyyy-MM-dd HH:mm:ss`；
    `gray_bg` / `detail_info` 两个开关（圆角灰底 / 点击显示 MsgRecord 详情）。
  - 可编辑占位符 29 个（✅ 面板 `placeholders` 蓝字可点复制，同防撤回）：
    `${senderuin} ${frienduin} ${peeruin} ${senderuid} ${peeruid} ${chattype} ${istroop} ${msgtype} ${submsgtype} ${readableMsgType} ${extraflag} ${extStr} ${formatTime} ${time} ${msg} ${text} ${issend} ${isread} ${msgUid} ${shmsgseq} ${msgseq} ${uniseq} ${simpleName} ${msgid} ${clientseq} ${random} ${sendname} ${sendstatus} ${sendtype}`。
    模板留空 → 不显示；灰条消息（msgType=5）不显示。
  - 反射/配置全部缓存（handleUIState 约 68 次/秒），配置 1.2s 刷新，面板改动无需重启 QQ。
- 壳 API 扩展（向后兼容，`Api.VERSION` 仍为 1）：
  - `PluginContext.HookCallbackEx`（`before(thisObject,args)` / `after(thisObject,args,result)`）+ `PluginContext.hookMethodEx`；
  - `PluginContextImpl.hookMethodEx` 透出 `param.thisObject`。
  - 只新增方法，旧插件二进制仍可加载；**壳 `qqxw-shell.apk` 需要与插件一起更新**。
- 适配 QQ 9.3.95 实测：`handleUIState` 存在；消息对象从 ViewHolder 的 AIOMsgItem 字段按类型取
  （`MviUIState` 实现类在 9.3.95 没有返回 AIOMsgItem 的 0 参方法，QAuxv 的 `args[0].b()` 不可用）；
  `getHostView()` 在父类 `com.tencent.aio.base.mvvm.a`；根 View 是 ConstraintLayout；`setTailMessage` 已不存在。
- 产物：`dist/msg-display-plugin.apk`、`dist/qqxw-shell.apk`（均已复制到 `/storage/emulated/0/Download/`）。
- 仅构建/签名，未安装、未重启 QQ、未前台走查。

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
