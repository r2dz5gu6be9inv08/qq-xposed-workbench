# 更新记录
## 2026-12-28 · Release 资产：2 个（壳 + 组合包）
- v1.4.1 资产：`qqxw-shell.apk` + `qqxw-bundle-v1.4.1.zip`（8 插件 + 3 分组：消息 / QQ 数据 / 日常），删掉原来 10 个散件资产。
- `tools/make_bundle.py <版本>` 生成组合包（groups.json + <id>.apk）。
## 2026-12-28 · 第 72 轮：导入插件 v2（多选 / 分组 / zip 组合包）+ 导出
- 导入（右下角 + → 导入插件；分组 picker 左下角同）改为 SAF 多选：一次可装多个 .apk。
- .json 分组包：`{"groups":[{"name","plugins","groups":[...]}]}`，也认数组 / 单个 `{name,plugins}`；支持嵌套子组。
- .zip 组合包：包内 `*.apk` + `*.json`（含 AndroidManifest.xml 的当 apk）→ 插件 + 分组一起导入。
- 分组重名自动加 " 2"；未安装的插件 id 跳过；一条总结 toast（N 插件 / N 分组 / 跳过 N / 未声明版本 N）。
- 导出：分组长按 →「导出」，右下角 + →「导出全部」→ `/sdcard/Download/qqxw-*.zip`（groups.json + *.apk），可直接再导入。
- 新增 11 条 string × 16 语种；门禁 --check-new PASS；build + sign + install + 重启 QQ，host loaded ok=8。
## 2026-12-28 · 文档：README 补全插件列表 + qzone-dump 数据来源
- README 插件列表补 qzone-dump（QQ空间下载）/ anonymous-qa（匿问我答），示例插件 6→8。
- 注明 qzone-dump 的留言板 / 访客 / 心情数走 QZone CGI（cookie 来自 QQ 自带 webview），其余功能走 QQ 内部协议。
## 2026-12-27 · 第 71 轮：合入 Gemini v4 升级包（API v4）+ 硬编码清零
- 21 文件：Api.VERSION 3→4；面板 collection 原语（indexKey/dataPrefix/commands/detail）；弹窗任务栏（_queue/_progress 自适应轮询+停止）；首页任务徽标；数据页搜索/排序/筛选计数/长按菜单；设置 HEX 主题色；轮询节奏 60ms→250/1500ms 自适应。
- 8 个插件：anonymous-qa/qzone-dump 全量重抓与重试去重；msg-display/anti-recall/auto-signin/batch-recall/tts-read 修复。
- Gemini 新增的 20 处中文硬编码 → 22 个通用 string 资源（list_* / home_task_* / panel_* / settings_hex_*）× 16 语种；sign_sort_ 插件前缀引用删除。
- 门禁 --check-new PASS（基线只吸收 Api.java hash）；build+sign+install+QQ 重启，host loaded ok=8 fail=0；plugin_api=4。
## 2026-12-27 · 第 70 轮：QQ表情码表解码
- [em]eNNNN[/em] → emoji：码表 shell/res/raw/emoji_codes.txt（604 条，QFace v2 + QQ sys_emoji_config + fraq + 1F601-1F633 区块推导）。
- PanelI18n.decodeEmoji / decodeEmojiIn / emojiByCodepoint；详情页/导出/通用数据页全量应用。
- 表外未知 → [表情]；「200000+码点」家族规则自动转。
## 2026-12-27 · 第 69 轮：面板条数求和 / 去「（我）」/ QQ号回填 / 留言板等宽 + 回复弹窗
- 面板 data 项（声明 accountsKey）条数改为所有已存 QQ 之和（qzone 10+8+16+753=787；anon 346；sig 264）。
- input 项（声明 accountsKey）打开面板时回填已存 QQ 列表（逗号），与账户页对齐。
- 账户页去掉「（我）」后缀；历史个签面板补 QQ号 input + 下载按钮（_act_dump 多号）；两插件面板加 accountsKey/dataPrefix。
- 留言卡片改固定尺寸 dp(150)×96（原来按内容 WRAP_CONTENT 高低参差）；点卡片 → 回复弹窗（replies：nick：content）。
- 空 =未开始 残留：壳私有目录的旧 qzone-dump.apk 副本；两份同 md5 后消失。
## 2026-12-27 · 第 68 轮：合入 v4 修复包 + 门禁 v2（3 个真 Bug + 通用 collection）
- 合入附带 zip：qqxw-shell-v4-fixes.zip（4 java）、qqxw-purity-guard-v2.zip（门禁 v2 脚本 + 基线 v2）。
- Bug1 SignStore：renameTo 失败时退回直写目标文件再删 tmp（FUSE 目标已存在时 renameTo 可失败 → 账户列表静默丢）；删未用 FileInputStream 导入。
- Bug2 SignHistoryActivity：items 与 extraItems 按 feedsId（空则 time+"\0"+text）HashSet 去重。
- Bug3 SignatureAccountsActivity：删死常量 PREF_PLUGIN。
- v4 泛化：PluginPanelDialog 的 addData 接 pluginId，支持 "type":"collection" / indexKey|accountsKey 声明式；SignatureAccountsActivity 读通用 Intent extra（pluginId/accountsKey/dataPrefix/titleText/emptyText/idLabel）、透传 titleText；SignHistoryActivity 用 titleText 渲染标题。
- 门禁 v2：16 语种 strings、api/ 哈希锁、layout 内容硬编码文案、res/ 全量 + Manifest、非 .java 扩展、结构清单锁（无 token 新增文件也 FAIL）。
- 构建/部署：build.sh OK → sign → 468064B sha256 ed4acbe2… → ih_tools Success → fix-perms.sh → lspd enable → silent restart QQ → host loaded ok=8。
## 2026-12-27 · 第 66 轮：匿问我答三处真问题
- 面板「空 = 未开始」仍在 → 上轮改完 qxw-panel.json 未重编，旧 apk（带 note）被壳 syncShare 覆盖回 /sdcard；本轮重编 signed（45526B），面板 asset 已无 note。
- 壳 files/plugins 的 apk 未同步 → normalize 把 anonymous-qa 从 enabled 删掉（ok=7），「查询 1948819587」请求空转；两份 apk + 两份 config.json 一起换，重启后 ok=8。
- 两个 QQ 显示同一条数（204）→ 插件写 legacy anonymous_qa.json 时 uin 写成 selfUin，壳 readUinOf 回退把它当「我」的数据；改 `agg.put("uin", uinOverride)`。
- 实测 1948819587：8 页 → 82 条 total 82 → done；数据 178493220=204 / 1948819587=82。

## 2026-12-27 · 第 65 轮：匿问我答重做（全量 + 全文）
- 根因：资料卡 SummaryCard businessType=19 只是预览（5 条 + 回答截断成 "...." + cookie 恒空）。
- 改：列表走原始 OIDB `OidbSvc.0xec4_1`（cookie 翻页），发送用 QQNT 的 `IOidbApi.sendOIDBRequest`（QRoute.api(IOidbApi.class)），
  回调 `IOidbApi$a.onResult`；cookie 回灌 ReqBody.bytes_cookie，`hasFinish=1` 停止；原始列表的 str_ans 即全文（无 "...."）。
- 实测 178493220：21 页 → 204 条 / total 215；hasEllipsis=0。
- qxw-panel.json：anonymous-qa / qzone-dump 删除「空 = 未开始」note。
- 其他：config.json enabled 补回 anonymous-qa（曾丢失 → host loaded ok=7）。

## 2026-12-27 · 第 64 轮：新插件「匿问我答」（anonymous-qa）
- 新增 plugins/anonymous-qa（id anonymous-qa，api2，target 9.3.95）：资料卡 businessType=19（oidb_0xec4）拿指定 QQ 的匿问我答。
  - 发起：IProfileProtocolService.requestProfileCard(Bundle{selfUin,targetUin,comeFromType=1})
  - 回包：hook AnonymousBusinessProcessor.onProcessProfileService → SparseArray.get(19).buffer → oidb_0xec4.RspBody
  - 命令链同 qzone-dump：_act_dump / _act_fetch_uin / _act_batch / _act_stop，_queue / _progress
  - 落盘 anonymous_qa_<uin>.json + anonymous_qa.json（putData），item 带 text(问：…
答：…)/time/likes/comments 等历史个签渲染字段
  - 服务端参数：comeFromType 必须 1（0 → iResult=1 SelfCard visit）；fetch_type 只能 1；num>10 无效；单次只回5条（total/answered 仍会给）
- 壳（SDK 缺口，2 处小改）：SignatureAccountsActivity page==anonymous 分支；SignHistoryActivity isAnon 标题；
  16 语言新增 anon_title / anon_title_uin / anon_count / anon_empty。
- 构建/部署：build-plugin → sign → /sdcard/qqxw/plugins + 壳 files/plugins；build.sh → sign → ih_tools → fix-perms → lspd enable → silent restart QQ → host loaded ok=8。
- 实测：178493220 → ret=0 total=215 answered=207 got=5 over=true。
## 2026-12-26 · 第 63 轮：QQ空间 — 昵称错（用了登录号昵称）+ 图片打不开（http 明文）+ 导出不全（漏 extraItems）
- 用户：名字错误 / 图片打不开 / 导出不全。
- 插件 qzone-dump：新 ownerNickFromFeed()（k(Map) → cell_userinfo.user.nickname）+ pageOwnerNick；selfNickname() 只在 uin==selfUin() 时回退。
- 壳：manifest usesCleartextTraffic=true；ImgLoader.httpsUrl()（http→https）+ QXWUI 失败日志；QzoneExport collectMoods()（items+extraItems、text||media、time 去重）+ fetch http→https。
## 2026-12-26 · 第 59 轮：QQ空间 — 访客可点（全屏访客页）+ 互动图标化 + 长按选字（不再点一下就复制）+ 留言卡统一底色 + 说说总数 9
- 用户要求（图 1/2）：①访客别再贴底下，像 QQ 一样点一下进全屏访客页 ②互动统计要图形化（别写「赞3·评0·转0·浏览50」一行字）③不要点击复制 → 长按选字 ④留言板 4 色卡片底色参差不齐 ⑤「说说实际 9 个，你只标了 6 个」。
- 壳（只改 shell/）：
  - 新增 `QzoneVisitorsActivity`（layout activity_qzone_visitors.xml）：顶部返回 + 标题「访客 390」 + 「已加载 30 ·共 390」 + 行卡片（40dp 头像 + 昵称 15 + 时间 12）；按 uin+time 去重、时间倒序；空态「暂无访客」。
  - `addQzoneStats`：访客格改为可点（bg_row_ripple + contentDescription + 起 Activity）；删 `addVisitors()`（不再贴在页面底部）。
  - `addItemStats`：文本 stat 行 → 图标+数字横排（新 4 个 vector：ic_stat_like_24 / ic_stat_comment_24 / ic_stat_share_24 / ic_stat_view_24，15dp 图标 + 12sp 数字，onSurfaceVariant）。share 为 0 时用 forward 顶。
  - 去「点击复制」：说说卡片在 QQ空间模式不设 OnClickListener；tvText / tvLikes / tvComments 改 setTextIsSelectable(true)；复制图标（item_sign 新增 id signCopyIcon）在 QQ空间模式隐藏。留言卡不再点击复制 → tvBody setTextIsSelectable。
  - 留言卡底色：删 4 色轮转 → 统一 `bg_msg_card`（14dp 圆角 + surfaceContainerHigh）。
  - 说说数：addQzoneStats 用 `qzone_mood_<uin>.moodTotal`（无则回退 items 数）。
  - load() 追加 root.extraItems（CGI 补全的 3 条）。
  - values/strings.xml +3：qzone_visitor_title / qzone_visitor_summary / qzone_visitor_summary_only。
  - AndroidManifest 注册 .QzoneVisitorsActivity。
- 插件 qzone-dump：
  - fetchVisitors：分页重复塞 → 加 seenVis（uin|time）去重（原来 150 条里同一批 30 人重复 5 次）；实测 30 条 pages=2 totalnum=390。
  - 新增 fetchMoodTotal：cookie → `emotion_cgi_msglist_v6`（g_tk）→ code=0 total=9 msglist=9 → 写 `qzone_mood_<uin>.moodTotal=9`；
    并把 msglist 里 items 没有的 3 条（created_time 不在 items.time 里的）写进 `extraItems`（text/time/media，pic url3→url2→url1→hd_url）。
    实测 extra=3：1795491882「Shell:/ $ rm -rf /China/...」、1795289149「信任的。。。人。。。吗？...」、1795112826「在基岩版 mc 中，ex 指令...」。
  - 未解：feed 协议 attach_info 自己写 total=6（两种 cmd 都 6），所以 6 条走 feed、3 条只能靠 msglist CGI 补。
- 构建/部署：build.sh + build-plugin → apk_reverse_sign(androidkey/android, pkcs12.keystore) → ih_tools 装壳 Success → sh fix-perms.sh → 插件 cp /sdcard/qqxw/plugins + /sdcard/Download → silent stop/launch QQ → host loaded ok=7 → prefs 触发 fetch。
- 实测：moodlist total=9 extra=3；visitor count=30 totalnum=390 pages=2；moodTotal=9 落盘。
- 静态验证：dex 含 QzoneVisitorsActivity / extraItems / moodTotal / ic_stat_like_24 / bg_msg_card；manifest 有 .QzoneVisitorsActivity。
- 未验证：界面观感（UI 红线，待用户看）。
## 2026-12-26 · 第 58 轮：QQ空间页按 QQ 的样子重排（头/统计行/留言横卡/全部动态）+ 昵称 + 数量对齐 + 个签刷新
- 用户要求：①头 = 头像 | 昵称 / 个签 / QQ号 ②其他大致像 QQ空间（图1：统计行 + 留言横滑卡片 + 全部动态）③说说卡片像图4 ④个签不更新 ⑤面板 8 条 vs 账户页 6 条 vs QQ 显示 12 条 ⑥上轮区块跳转条去掉。
- 壳 SignHistoryActivity（只改 shell/）：
  - addQzoneHeader 重写：64dp 头像 + 右列 昵称(18 medium) / 个签(13 sub,2行) / "QQ <uin>"(12 sub)。
  - 新 addQzoneStats：说说 / 相册 / 留言 / 访客（数字 18sp 在上 + 标签 12sp 在下，等分 4 列）。
  - addMessages → 横向滚动小卡片（150dp，4 色轮转 primaryContainer/secondaryContainer/tertiaryContainer/surfaceContainerHigh，22dp 头像+昵称+正文4行+"N 条回复"）。
  - 说说前加 sectionHead(「全部动态」)；「展开」文案合一为「查看全文」(zh)。
  - 去掉第57轮的 qzoneNav 跳转条（layout + buildQzoneNav/addNavChip/scrollToSection 全部删）。
  - doRefresh：isQzone 时顺手写 plugin_signature-history 的 `_act_target_uin/_act_fetch_uin` → 头部个签跟着刷。
  - 16 语言 +5：qzone_stat_mood / qzone_stat_album / qzone_stat_msg / qzone_stat_visitor / qzone_all_feed（.agent/tmp/add_qzone_round58_strings.py）。
- 插件 qzone-dump：
  - 昵称：rsp.loginuin_info.nickname 是空串（实测）→ 改 `MobileQQ.sMobileQQ.peekAppRuntime().getCurrentNickname()`（QQAppInterface 有该方法），写进 qzone_mood_<uin>.nick。
  - 汇总修：qzone_mood（面板 data）以前把所有 QQ 的说说混一起（6+2=8）→ 改成只放「updatedAt 最新的那个 uin」+ root.uin；qzone_accounts 仍列全部。
  - 试了 cmd=getProfileFeedsByTime(18)：回包页大小/总数与 getProfileFeeds 一样（6），attach `offset=0&total=6` → 服务端就认 6 条。
- 实测：nick=😨😨🈲🈲人类🈶㊙️😱；agg uin=1948819587 count=6 == 每 uin 6；visitor 150/390；msg 4；photo 57。
- 未解：QQ空间个人档显示「说说12」但服务端 feeds total=6（两种 cmd 都 6、翻页同页）——不是我们算错。
## 2026-12-26 · 第 57 轮：QQ空间页区块化（不再「生硬塞在底下」）+ 留言板乱码 + 访客分页 + 导出留言
- 用户：QQ 空间插件「就是很生硬地塞在底下，我也不知道你在干什么」+「没完成的东西继续做」。
- 壳 SignHistoryActivity（只改 shell/）：
  - 新增顶部区块跳转条 qzoneNav（HorizontalScrollView + chip，**不是 tab**）：说说 N / 留言板 · N / 访客 N，点一下 smoothScroll 到区块；条数已在此，顶部「共 N 条」在 QQ空间模式下收起，只在刷新时当进度显示。
  - 三个区块统一用 sectionHead（16sp medium + 计数，上下留白拉开），说说也加了「N条说说」标题。
  - 留言板：独立卡片（昵称 primary 13sp → 正文 15sp → 回复列表「昵称：内容」→ 时间），不再复用说说 item_sign 卡片。
  - 访客：头像（q1.qlogo.cn 36dp 圆）+ 昵称 + 时间，行卡片；标题「访客 150 / 390」（totalnum）。
  - 空态改 centered emptyHint；删掉死代码 addPhotos / sectionTitle。
  - layout activity_sign_history.xml：signCount 下新增 qzoneNavScroll/qzoneNav。
- 插件 qzone-dump：
  - **留言板乱码根因**：get_msgb 的 URL 没带 inCharset/outCharset（访客那支带了）→ 服务器回 GBK。补 `&inCharset=utf-8&outCharset=utf-8`；httpGet 再加「UTF-8 解出 U+FFFD 就退回 GBK 再试」的兜底。
  - **访客分页**：cgi_get_visitor_simple start=0/30/... 最多 5 页（150 条），重复页 / 短页 / 到 total 停；root.pages 记实际页数。实测 150 条 pages=5 totalnum=390。
- 壳 QzoneExport：导出补留言板（说说.json 的 messages/counts.message、说说.html 留言区块、资料.md「## 留言板」段）。
- 部署：build.sh + build-plugin → sign → ih_tools 装壳 → fix-perms → 插件拷 /sdcard/qqxw/plugins + 壳 files/plugins(10238 600) → silent stop/launch QQ → host loaded ok=7 → prefs 触发 dump。
- 实测：msgb 4 条中文正常（「不错哟」「你好」「咪」）；访客 150/150/5页；truncated 全文链照常。
- 未做：昵称里 QQ 表情 `[em]e328552[/em]` 未解码（QQ 表情 id → unicode 表没找到，全量 smali grep 超时）；访客上限 150（390 全拉会让 LinearLayout 卡）。
## 2026-12-26 · 第 56 轮：QQ空间 — 留言板 + 真实访客列表（QQ webview cookie → QZone CGI）
- 插件 qzone-dump：detail 完后新加 HTTP 阶段 STAGE_MSGB：
  - 反射 SwiftBrowserCookieMonster.g(url) 拿 QQ 自己的 webview cookie（含 skey/p_skey）→ g_tk。
  - get_msgb → 留言板（qzone_message_<uin>.json）；cgi_get_visitor_simple(mask=2) → 访客（qzone_visitor_<uin>.json）。
  - 实测：msgb 4 条；访客 30 条，totalnum=390。
- 壳 SignHistoryActivity：新 messages 字段 + addMessages() 段；stampOf/load 接入 qzone_message_<uin>；16 语言 +2。
- 部署：插件 + 壳（sign → ih_tools → fix-perms）均已上机；QQ 仅重启过一次（加载新插件）。
## 2026-12-26 · 第 54 轮：弱网复发诊断（根治未消）→ 转新对话做「去掉 LSPlant ShouldUseInterpreterEntrypoint hook」
- :MSF 仍 SIGSEGV at ShouldUseInterpreterEntrypoint（crash buffer 128 条，12-25 18:07~12-26 04:59）；verify/bg-dexopt=verify/Vector3120 均未止住。
- 定因：LSPlant 在 Android ≤12 仍 hook 该 ART 函数（PR#49 只 T+ 不 hook）；scope 无进程粒度（db schema 只到 app_pkg_name/user_id）；模块侧 processName 过滤无效。
- 用户选 C：自编去 hook 的 LSPlant/Vector → 开新对话新项目。
- 本轮无代码变更。善后：删 /sdcard/tmp_lspd。

## 2026-12-26 · 第 53 轮：QQ空间互动数据 + 说说全文(getDetail) + 与防撤回同包
- 全量 smali（/storage/emulated/0/Download/apktool_out，43 包）定位：`singlefeed` Map 的 key 是 cell 类型号，
  `com.qzone.proxy.feedcomponent.model.k(Map)` 负责解码（a=cell_comm / e=cell_summary / l=cell_comment / m=cell_like /
  n=cell_share / o=cell_forward / c=cell_id / f0=cell_forward_list）。
- 插件 `statsFromFeed()`（按 cell 类型名反射取值，不依赖混淆字段名）→ item.stats：
  like / likers(cell_like.likemans[].user.nickname) / comment / comments[].{name,text,time} /
  share / forward / forwarders(cell_forward_list.fwdmans) / view=cell_comm.comment_view_num（浏览）/
  truncated=cell_summary.hasmore>0；另 `_cellid`/`_subid`(cell_id) `_appid`(cell_comm.appid) 供 detail 用。
- 壳 `SignHistoryActivity.addItemStats()`：卡片底部「赞 N ·评 N ·转 N ·浏览 N」+「赞过：…」+「转发：…」+ 评论摘要；
  16 语言 +3：qzone_stat_bar / qzone_likers / qzone_forwarders（.agent/tmp/add_qzone_stats_strings.py）。
- 说说全文：`QzoneGetFeedDetailRequest(long uin, int appid, String cellid, String subid, int refresh_type,
  String attach_info, int count, Map busi_param)` → cmd `QzoneNewService.detail.shuoshuo` →
  `mobile_detail_rsp.detail_data.singledetail`(同款 Map) key4 = 全文。
  插件新 STAGE_DETAIL（在 photo 阶段后）：对 truncated 的逐条发 getDetail → 回包改写 text、truncated=false、回写 store+putData。
- detail 阶段超时只跳过当前那条（不再 finishCurrentLocked 结束整个 uin）。
- 实测：第 3 条 500 → 2657 字（truncated=false），确认 detail 链路通；之后连锁超时是 QQ 被系统重启（pid 反复改）+ 内存吃紧。
- 兼容：另一个 AI 第 52 轮（plugins/anti-recall 去重窗口 24h），只改插件；我这边没碰它。
- 产物：dist/qqxw-shell.apk + qzone-dump-plugin.apk + anti-recall-plugin.apk；/sdcard/Download 三件 +
  `qqxw-20261226-qzone-antirecall.zip`（三个一起）。
## 2026-12-26 · 第 52 轮：防撤回灰条重复（同一条撤回被 InfoSyncPush 反复重发）
- 用户截图：群里同一条撤回 `Talloran 试图撤回一条消息 [seq=89771]` 重复了 4+ 次。
- 日志实锤（/sdcard/qqxw/log.txt）：`blocked push ... InfoSyncPush items=1` 约每 8s 一次，同一条 seq=89771 在 6 分钟内被推送 25 次；
  - 原因：插件把 InfoSyncPush 吞掉（setResult(null) 跳过 native）→ 没有 ack → 服务端重发。
- 根因（去重）：AntiRecallPlugin.schedule() 去重键是 chatType|peerUid|msgSeq|operatorUid，且窗口只有 3000ms；
  8-10s 一条的重发全部穿过去 → 每条重发都新插一条灰条。
- 修改（plugins/anti-recall 只改插件）：
  - 去重键去掉 operatorUid，只留 chatType|peerUid|msgSeq；
  - 窗口 3000ms → DEDUP_WINDOW_MS = 24h；recentKeys LRU 128 → 512。
- 构建/部署：tools/build-plugin.sh anti-recall → apk_reverse_sign(androidkey/android) → dist/anti-recall-plugin.apk（sha256 3032e72b…）
  → 壳 files/plugins/anti-recall.apk（u0_a238 600）+ /sdcard/qqxw/plugins/anti-recall.apk + /sdcard/Download/anti-recall-plugin.apk。
- 未重启 QQ（用户说不用，自己重启）：重启后生效。
- 沉淀：shared/pitfalls/xposed/antirecall-infosyncpush-repeat-dedup.md。

## 2026-12-25 · 第 51 轮：媒体挂到对应说说下、折叠展开、点开看图/播视频、导出按说说分文件夹
- 用户：媒体要挂在对应说说下（不是全堆底部）；点图要能打开不是复制；说过长被截断要折叠可展开；要互动数据（赞/评论/转/分享/浏览）。
- 探针结论（Xposed 本地）：`single_feed.singlefeed` key "5" = 这条说说自己的媒体；
  图 = `photonjmaz.photo.store.qq.com/...`；视频 = `photovideo.photo.qq.com/<id>.f30/f20/f0.mp4`，封面色图在它前一个 photonjmaz。
  6 条说说：9+9+1 张图，1 条 1 图，最後 1 条 2 视频（封面对上）。
- plugin `mediaFromFeed()`：扫 key5 按出现顺序 ∩图片/∩视频（按 video id 去重，优先 f30，把前一个 photonjmaz 当封面）。
  写 `item.media = [{type:photo|video, url, cover?}]`。
- 壳 `SignHistoryActivity`：
  - `addItemMedia()`：说说卡片底部横向小条（96dp）——照片直接缩图、视频封面+▶；
    点照片 → `openImageViewer`（App内全屏 Dialog + ImgLoader.loadFull 1600px，点关闭）；点视频 → `openVideoViewer`（VideoView + MediaController）。
  - 移除底部 addPhotos() 大照片格（媒体已在各自说说下）；
  - 长文（>140 字）折叠 6 行 + 「展开/收起」；(16 语言 +2: qzone_expand / qzone_collapse)
  - 头部计数改为按说说的 media 统计。
- `ImgLoader.loadFull()`：fetch 加 maxPx 参数（320 缩略 / 1600 大图）。
- `QzoneExport` 重写：按说说分文件夹 `media/01_<feedid6>/p01.jpg、v01.mp4`（feedid 从 feedskey hex 解）；
  HTML 每条说说带自己的图/视频；说说.json 每条带 media；资料.md 不变。
- 互动数据：探到 `com.qzone.detail.business.protocol.MobileQQGetFeedDetailRequest(Map)` → cmd `QzoneNewService.getDetailMqq`
  req=`NS_MOBILE_FEEDS.mobile_detail_mqq_req{mqqinfo:HashMap}`（空 map encode=2319）；mqqinfo 的 key 还没对上 → 下一步。
- 构建/部署：plugin+shell 均已 build/sign/安装（silent 启停 QQ、fix-perms）。未重启后未验证 UI（红线）。

## 2026-12-25 · 第 50 轮：QQ空间视频直链（Xposed 本地读 VideoInfo）+ 视频封面
- 用户：不是 XP 本地直接抓吗 → 对，插件跑在 QQ 进程，PhotoCacheData.videodata 就是 VideoInfo，反射就行。
- `QzoneDumpPlugin.photosOf()`：videoflag!=0 时读 `pd.videodata`（com.qzone.proxy.feedcomponent.model.VideoInfo）：
  - videoUrl / originVideoUrl / downloadVideoUrl / h265NormalUrl / highBrUrl / lowBrUrl 取第一个 http（VideoUrl 对象 → 取 .url）；
  - coverUrl / bigUrl / originUrl / currentUrl 取封面（PictureUrl.url）；
  - item.url = vurl，thumb = vcover；另存 vurl/vcover/vdur(videoTime ms)。首次遇到视频 logs 整张 VideoInfo 字段表（describeFields）。
- 实测（1948819587）：vurl = https://photovideo.photo.qq.com/…f30.mp4?dis_k=…&dis_t=…&vuin=… → HTTP 200 video/mp4 2,746,598B；封面 200 image/jpeg；旧 picItem.bigUrl 的 `…mp4?ptype=http` 是 404。
- 注意：直链带 dis_t= 签发时间（约 1h 过期）→ dump 后尽快导出（过期重跑 dump）；失败仍记 url。
- 壳 addPhotos：视频格子若有封面（thumb 非 .mp4）就 ImgLoader，上面画 ▶。
- 重装：build-plugin → sign → cp /sdcard/qqxw/plugins + 壳 files/plugins(chown 10238 600) + Download → silent_stop_app → silent_launch_app → host loaded → prefs _act_fetch_uin 触发 dump → albumphoto 已写入 vurl/vcover/vdur。

## 2026-12-25 · 第 49 轮：QQ空间导出成「文件夹 + zip」+ 基本信息卡 + 单条导出 + 视频标记
- 用户：导出的要像 1948819587.zip 那样（说说.html / 说说.json / 资料.md / media/ 图片视频），但别 AI 味重、别啰嗦；工作台里也要能看图/视频、看基本信息、可单独导出说说、右上角全部导出。
- 新 `QzoneExport.java`（壳）：
  - exportAll → `/sdcard/Download/QQ空间_<uin>/`（说说.html / 说说.json / 资料.md / avatar.jpg / media/p001.avif…v001.mp4）+ 同名 `.zip`。
  - exportOne → `/sdcard/Download/QQ说说_<uin>_<yyyymmdd_HHmm>.txt`。
  - 数据源：qzone_mood_<uin> / qzone_albumphoto_<uin> / qzone_visitor_<uin> / signature_history_<uin>（SignStore）。
  - 媒体：albumphoto.url 直连下载；Content-Type 定扩展名（qpic 回 image/avif → .avif）；头像 q1.qlogo.cn/g?b=qq&nk=<uin>&s=640（免登录可用）。
  - 视频：albumphoto.url 是 `photovideo.photo.qq.com/...mp4?ptype=http` → 实测 404（换 https / 去 ptype 同样 404）。真实直链在 PhotoCacheData.videodata(VideoInfo) 里 → 等完整反编译。导出 ok=false 只记失败，HTML 标「视频下载失败」。
  - HTML 内联 CSS、浅/深色自适应、无 emoji 无套话；资料.md 只留签名/计数/说说。
- `SignHistoryActivity`（qzone 模式）：
  - `addQzoneHeader()` 顶部基本信息卡：56dp 圆头像（ImgLoader，q1.qlogo）+ QQ号 + 最新个签 + 「N 条说说 · N 张照片 · N 个视频」。
  - `addPhotos()` 每格改 FrameLayout：视频格子不 ImgLoader（thumb==mp4 会失败），中间画 ▶；点击仍复制原图 URL。
  - 说说卡片长按 → ActionSheet「导出这条说说」→ exportOne（点击仍复制）。
  - 右上角导出 → QzoneExport.exportAll（toast 目录；有失败媒体时带失败数）。
- 16 语言新增 6 条：qzone_exporting / qzone_export_partial / qzone_export_one / qzone_counts / qzone_video_cd / qzone_avatar_cd（`.agent/tmp/add_qzone_export_strings.py`）。
- 构建/部署：tools/build.sh OK → apk_reverse_sign(keystore androidkey/android) → dist/qqxw-shell.apk → ih_tools Success → tools/fix-perms.sh → INTERNET granted=true。
- 未验证（UI 红线）：基本信息卡观感、视频 ▶ 格子、长按菜单、导出结果（要用户开界面看/点）。未重启 QQ（只改壳）。
- 已知未做：视频直链（等 43 dex）、说说与相册媒体的对应（albumphoto.desc 与说说 text 时间对不上，不可靠）、昵称（免登录接口要 cookie）。


## 2026-12-25 · 第 48 轮：QQ空间 UI 接入（说说 + 照片网格 + 访客一页到底；右上角导出图标）

- 用户：QQ空间页要「像逛 QQ空间一样」一页看全，不要 tab 切换；右上角「复制」不写字，自绘一个小图标当导出。
- `SignHistoryActivity` 的 qzone 模式（pluginId=qzone-dump）：
  - `load()` 另读 `qzone_albumphoto_<uin>`（items）与 `qzone_visitor_<uin>`（items）；`stampOf()` 拼上两者的 updatedAt，数据变了照常刷新。
  - `render()` 末尾追加 `addPhotos()`（3 列缩略图网格，cell 按屏宽算；click 复制原图 URL）与 `addVisitors()`（无访客显示「暂无访客」）。
  - 区块小标题 `sectionTitle`：`照片 %d` / `访客 %d`。
  - 右上角按钮改自绘导出图标 `ic_export_24`（箭头+托盘，包围盒 x5..19 / y3..21，中心 (12,12)），
    与另一个 AI 的第 47 轮 `ic_copy_24` 对接：`copyAllBtn` 已是 ImageView，qzone 时 `setImageResource(ic_export_24)`，
    历史个签保持 `ic_copy_24`。点击分别 `exportQzone()` / `copyAll()`。
  - `exportQzone()`：写 `/sdcard/Download/QQ空间_<uin>.md`（说说 + 照片 URL + 访客），toast 全路径。
- 新 `ImgLoader`：m.qpic.cn 直链缩略图（HttpURLConnection + UA + inSampleSize≤320 + LruCache24MB + 3 线程池 + tag 防串图）。
- `AndroidManifest` 加 `<uses-permission android:name="android.permission.INTERNET"/>`（相册缩略图需要）。
- 16 语言新增 7 条：qzone_photos / qzone_visitors / qzone_no_visitor / qzone_photo_cd / qzone_exported / qzone_export_failed / cd_export（`.agent/tmp/add_qzone_ui_strings.py`）。
  坑：法语 `l'export`、荷兰语 `Foto's` 撇号必须写 `\'`，否则 aapt2 报 unescaped apostrophe。
- 构建/部署：tools/build.sh OK → apk_reverse_sign(keystore androidkey/android, pkcs12.keystore) → dist/qqxw-shell.apk
  → ih_tools Success → tools/fix-perms.sh（appops 两级 + PingReceiver）→ lspd modules enable（Enabled）→ dumpsys 见 INTERNET granted=true。
- 静态校验：APK 内 res/drawable/ic_export_24.xml + ic_copy_24.xml 在；dex 含 ImgLoader / exportQzone / qzone_no_visitor；strings 无重复 key（159 条）。
- 未验证（UI 红线）：图片实际加载 / 网格观感 / 导出图标观感 → 需用户开界面看。未重启 QQ（只改壳 UI + manifest 权限）。
- 并行：另一个 AI 第 47 轮把 copyAllBtn 从 TextView 改成 ImageView —— 本轮 Java 已按 ImageView 对接，无冲突。

## 2026-12-25 · 第 47 轮：历史个签「复制」改自绘图标

- 用户：「把 QQ 个签的那个复制改成图标，自己写一个，不要贴图」。
- 新 drawable `shell/res/drawable/ic_copy_24.xml`：自绘 copy 图标（24 视口）。
  前片 = 完整圆角矩形描边（x8.25..19.25 / y7.25..20.25，r2）；后片 = 只露左上角的竖边 + 顶边
  （M4.75,15.25 V5.75 A2,2 → 6.75,3.75 H13.75）；stroke 1.8、round cap/join、fill 透明；
  含描边包围盒中心 (12,12)（对齐第 41 轮「图标墨迹居中」结论）。白 stroke + ImageView `android:tint="@color/primary"`。
- 替换（只改壳 UI，未动 api / 插件）：
  - `activity_sign_history.xml` `copyAllBtn`：TextView「复制」→ ImageView 48×48（padding12、ripple 背景、contentDescription=act_copy）。
  - `item_sign.xml` 卡片底部「复制」TextView → ImageView 28×28（padding4，图标实绘 20dp）。
  - `SignHistoryActivity` 代码零改动（findViewById<View> + setOnClickListener 对 ImageView 同样成立）。
- 构建/部署：`tools/build.sh` OK → `apk_reverse_sign`(debug / pkcs12.keystore, alias androidkey)
  → `dist/qqxw-shell.apk` sha256 e433d4d5… → ih_tools Success → `tools/fix-perms.sh`（appops 两级 + PingReceiver）
  → lspd modules enable → cp `/sdcard/Download/qqxw-shell.apk`；未重启 QQ（只改壳 UI）。
- 验证：aapt2 dump resources 确认 `0x7f030027 drawable/ic_copy_24` 已进 APK；
  两个 layout 的 xmltree 里 copyAllBtn / 卡片尾部元素均为 ImageView 且 src=0x7f030027；
  已装 APK 内 res/drawable/ic_copy_24.xml 存在。
- 未验证（UI 红线）：图标实际观感 / 与「时间 ↓」的对齐需用户开界面看。

## 2026-12-25 · 第 46 轮：QQ空间 — 访客 / 相册 / 相册照片（每 uin 状态机）

- `qzone-dump` 插件从只抓「说说」扩成 4 阶段：说说 → 访客 → 相册列表 → 相册照片（逐个相册翻页）。
- 新增落盘 + `putData`：`qzone_visitor_<uin>`、`qzone_album_<uin>`（albums[]）、`qzone_albumphoto_<uin>`（items[]: url/thumb/desc/time/video/album/likenum/cmtnum）。
- 用 QQ 自带 `onJceRespParse(JceStruct)` 解析：相册 → `QZoneAlbumListRequest$a.c` (AlbumCacheData)；照片 → `QZonePhotoListRequest$b.e` (PhotoCacheData)。
  照片 URL 在 `picItem.bigUrl.url`（原图）/ `picItem.currentUrl.url`（缩略图）。
- 超时守卫：记 `curReq`，迟到的 `resultCode=301013` 回包直接丢，不再污染状态机。
- 实测：相册 1 个（说说和日志相册，57 张）；照片 50+7=57 条 URL 已落；访客 rsp=0 但 datalist 空（接口是「新访客通知」）。
- 未做：留言板（QQ9 为 H5/TRPC）；UI 侧接入。

## 2026-12-25 · 第 45 轮：历史个签滚到底后回滑被当成下拉刷新（PtrLayout 找 ScrollView 漏看自己）

- 反馈：「滑到最底部再往下滑是刷新，看不到上面的个签」。
- 根因：`PtrLayout.findScrollView(ViewGroup g)` 只遍历 `g` 的**子节点**，从不检查 `g` 本身。
  `SignHistoryActivity` / `SignatureAccountsActivity` 都是 `ptr.setContentView(scroll)` 把 ScrollView 直接当 content →
  遍历到的只是 ScrollView 里的 LinearLayout → 永远 null → `canScrollUp()` 恒 false →
  `onInterceptTouchEvent` 的 `dy > touchSlop && !canScrollUp()` 恒成立，任何向下拖都被拦成下拉刷新。
  （向上拖 dy<0 不拦，所以「能滑到底、回不去」。）
- 修（`shell/src/.../PtrLayout.java`）：`findScrollView` 开头 `if (g instanceof ScrollView) return (ScrollView) g;`；
  `canScrollUp()` 简化成 `sv != null && sv.canScrollVertically(-1)`（原 `scrollY>0 &&` 冗余）。
- 构建/部署：`tools/build.sh` → sign(androidkey/android) → `dist/qqxw-shell.apk` sha256 9bd2bfd2…
  → `ih_tools` Success → lspd modules enable → `tools/fix-perms.sh`；未重启 QQ（只改壳 UI）。
- 沉淀：`shared/pitfalls/android/pull-refresh-findscrollview-misses-root.md`。

## 2026-12-25 · 第 42 轮：插件声明支持的 QQ 版本（区间表达式）+ 对不上显示「未验证」

- 新增 manifest meta **`qxw-target-versions`**（每个插件都要声明）：
  `9.3.95`（单值）/ `9.3.90~9.4.0`（区间）/ `>=9.3.95` / `<=9.4.0` / `9.3.95+` / `=9.3.95`，
  逗号（中英文）、分号、空白分隔多条，任一命中即支持。老键 `qxw-tested-target-version` 兼容回退，当单条精确规则。
- 新壳类 `VersionRule`（表达式解析 + 逐段数字比较，缺段补 0，忽略 `v` 前缀 / 全角数字）
  与 `QqCompat`（当前 QQ versionName 判定：运行时心跳 → 已安装 APK）。
- 显示：插件行（`MainActivity` / `GroupActivity`）desc 未验证时红字「未验证 ·支持 …」，已验证仍隐藏；
  插件面板副标题下加适配行（已验证「适配 QQ 9.3.95」/ 未验证红字）；
  `PluginImport` 导入没声明版本的插件时 toast 提醒（不拦导入）。
- 16 语言新增 5 条文案：`plugin_unverified_range` / `plugin_unverified_none` /
  `plugin_unverified_unknown` / `plugin_versions_ok` / `import_ok_no_versions`。
- 7 个插件 manifest 改新键（6 个已装 + hello，均声明 `9.3.95`）；未动 `api/`，未升 `Api.VERSION`。
- 构建/部署：`tools/build.sh` → sign(androidkey/android) → `dist/qqxw-shell.apk` sha256 a016ee3e…（0.4.1 / vc5）
  → `ih_tools` Success → `tools/fix-perms.sh` → PingReceiver；7 个插件重编+签名，已同步 `/sdcard/qqxw/plugins`、
  壳 `files/plugins`（u0_a238 600）、`/storage/emulated/0/Download`。未重启 QQ（只改壳 UI + meta）。
- 验证：VersionRule 的 JVM 单测 44 项全通过（单值 / 区间 / 边界 / 多条 / 归一化 / 空非法）；dex 含 VersionRule/QqCompat 等符号。
- 未验证（UI 红线）：红字「未验证」、面板适配行的实际观感需用户开界面看。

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
