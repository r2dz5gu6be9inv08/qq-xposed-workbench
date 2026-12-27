# QQ 表情码表（[em]e<code>[/em] → emoji）

## 码表文件
- `shell/res/raw/emoji_codes.txt`（604 条，`code=值`）
  - 值 = unicode emoji（有对应 emoji 的）或 `[名字]`（QQ 原创小黄脸，无 unicode）
- `PanelI18n.decodeEmoji(Context, String)`：正则 `\[em\]e(\d+)\[/em\]` 替换
- `PanelI18n.decodeEmojiIn(Context, Object)`：递归解码 JSON 里的字符串
- `PanelI18n.emojiByCodepoint(code)`：QQ空间「200000+Unicode码点」家族直出（e328552 → 😨）

## 码表来源（可重现、不依赖已抓数据）
1. koishijs/QFace QQNT表情库 v2：`https://koishi.js.org/QFace/assets/qq_emoji/_index.v2.json`
   （546 条 emoji 定义：qzoneCode / emojiId / qcid / describe）
2. 手机QQ：`/data/data/com.tencent.mobileqq/files/emoji/sys_emoji_config.json`
   （471 条：qzoneCode / emojiId / qcid / describe）
3. npm `@fraqjs/plugin-ai` dist/index.mjs 里的 `faces_default`（350 条 emCode / qSid / qCid / qDes）
4. 推导：`qzoneCode = codepoint + 272310` 在 0x1F601..0x1F633 区块（19 条官方样本验证）→ 补齐 32 条

## 运行时规则（无表也可转）
- 若 code−200000 落在 emoji 码点区间（1F000-1FAFF / 2600-27BF / 2B00-2BFF / 2300-23FF / 2190-21FF）→ 直接吐该字符
- 表里没有、码点也不合法 → 输出 `[表情]`

## 应用点
- SignHistoryActivity.load()：对 root / photos / visitors / messages 全部 decodeEmojiIn（后续展示、复制、弹窗全走解码后）
- qzoneNick / latestSignature：decodeEmoji
- QzoneExport.doAll()：导出前四份 JSON 都 decodeEmojiIn
- DataListActivity.addArray()：decodeEmojiIn

## 新增表情时怎么办
- QFace 同步了新表情 → 重新下载 `_index.v2.json` + 重跑生成脚本 → 更新 emoji_codes.txt → rebuild 壳即可。
- ‘200000+码点’ 家族无需更新表（规则自动生效）。
