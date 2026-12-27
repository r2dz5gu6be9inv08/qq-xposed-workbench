# 插件开发契约（API v4）

**铁律：加插件只动 `plugins/<id>/`。壳 `shell/` 与 `api/` 不动。**
新插件需要新能力时，先确认是不是 SDK 缺口——是缺口才动 API（并升 `Api.VERSION`），不是缺口就属于插件实现。
AI 开发约束见仓库根目录 `AGENTS.md`。

---

## 1. 插件目录与元数据

```
plugins/<id>/
├── AndroidManifest.xml    # meta-data（见下）
├── src/...                # 实现 QqPlugin 的入口类
└── assets/qxw-panel.json  # 可选：配置面板 schema
```

manifest 必须带：

| meta-data | 值 |
|---|---|
| `qxw-plugin` | `true` |
| `qxw-plugin-id` | 与目录名一致 |
| `qxw-entry` | 入口类全名（实现 `com.operit.qqxposed.api.QqPlugin`） |
| `qxw-api-version` | 插件要求的最低 API 版本（数字，当前最小 1；新插件写 2） |
| `qxw-target-versions` | **必须声明**。插件支持的 QQ 版本（区间表达式，见 1.1） |

兼容规则：`插件要求版本 <= 壳 Api.VERSION` 即可加载（`Api.compatible(String)`）。壳版本只增不删。

### 1.1 声明支持的 QQ 版本（`qxw-target-versions`）

写在 plugin 的 `AndroidManifest.xml` 里：

```xml
<meta-data android:name="qxw-target-versions" android:value="9.3.90~9.4.0, >=9.4.5" />
```

支持的写法（多条用逗号 / 分号 / 空白分隔，**任一命中即支持**）：

| 写法 | 含义 |
|---|---|
| `9.3.95` | 精确一个版本 |
| `9.3.90~9.4.0` | 闭区间（`~` `～` `-` 都能当区间符） |
| `>=9.3.95` / `>9.3.95` | 只有下界 |
| `<=9.4.0` / `<9.4.0` | 只有上界 |
| `9.3.95+` | 下界简写，同 `>=9.3.95` |
| `=9.3.95` | 精确（显式写法） |

- 版本号按段数字比较：`9.3.9 < 9.3.95`；缺段补 0（`9.3` 等于 `9.3.0`）。
- 忽略 `v` 前缀与全角数字。
- 老插件只写了 `qxw-tested-target-version`（单个基准版本）也认，当成一条精确规则。

壳拿**当前 QQ 的 versionName**（运行时心跳 → 已安装 APK）去匹配：

- 命中 → 已验证，列表行不显示任何提示，插件面板里显示「适配 QQ 9.3.95」；
- 不命中 / 没声明 / 读不到当前 QQ 版本 → **列表行与面板显示「未验证 ·支持 …」**（红字），**不阻止加载**。

构建：`bash tools/build-plugin.sh plugins/<id>` → `dist/<id>-plugin.apk`。

## 2. PluginContext（插件在 QQ 进程内拿到的全部能力）

```java
ctx.pluginId() / apiVersion() / processName()
ctx.hostClassLoader()      // QQ 的 classLoader
ctx.hostApp()              // QQ Application，可能为 null
ctx.filesDir()             // QQ files 目录
ctx.log(msg)
ctx.getConfig(key, def) / setConfig(key, value)   // 面板/插件配置（/sdcard/qqxw/prefs/plugin_<id>.json）
ctx.putData(key, json)     // 存 /sdcard/qqxw/data/<key>.json（工作台 UI 读）
ctx.findClass(name)        // 宿主类加载器查类（等价 Class.forName(name,false,cl)）
```

### 2.1 Hook（v2 统一契约，够用一生）

```java
ctx.hook(className, methodName, paramTypes, hook);
ctx.hookConstructor(className, paramTypes, hook);
ctx.hookAllMethods(className, methodName, hook);
ctx.hookAllConstructors(className, hook);

interface Hook {
  default void before(HookParam p) throws Throwable {}
  default void after(HookParam p) throws Throwable {}
}
interface HookParam {
  Object thisObject();  Object[] args();  void setArgs(Object[] newArgs);
  boolean isBefore();   Object result();   void setResult(Object result);
  Throwable throwable(); void setThrowable(Throwable t);
}
```

- `before` 里 `setResult(x)` 即跳过原方法（x 可为 null）。
- `after` 里 `setResult(x)` 替换返回值。
- 改实参用 `setArgs(...)`；改异常用 `setThrowable(...)`。
- 回调异常不会带崩 QQ，壳会统一用 `Log.e("QXW", "[<pluginId>] hook <phase> error at <target>", t)` 记录日志。
- `paramTypes` 用 `Class<?>[]`；`new Class<?>[0]` 表示无参。
- 旧接口 `hookMethod/hookMethodEx/hookMethodExResult` 保留但不再扩展，新代码用上面四个。

### 2.2 线程与初始化注意

- 插件 `onLoad` 跑在后台线程拿到 `Application` 之后：**不要在 `onLoad` 里做静态字段反射（触发 QQ 类 `<clinit>`）**，用 `Class.forName(name,false,cl)` 注册 hook，懒初始化丢到 Hook 回调里。
- 不要在 `synchronized` 块里直接调 `ctx.setConfig` / `ctx.putData`，放到独立发布线程避免阻塞回调。

## 3. 面板 schema（assets/qxw-panel.json）

```json
{"quick":"key","items":[ ... ]}
```

| type | 字段 | 行为 |
|---|---|---|
| `text` | `label`,可选 `value` | 分组小标题 |
| `note` | `label` | 浅色提示条 |
| `example` | `lines:[]` 或 `label`, 可选 `title`,`hint` | 等宽使用示例块 |
| `switch` | `key`,`label`,`default`,可选 `desc` | 布尔开关 → prefs `plugin_<id>` |
| `input` | `key`,`label`,`default`,`multiline`,`hint` | 文本输入（实时写 prefs） |
| `slider` / `progress` | `key`,`label`,`min`,`max`,`step`,`unit`,`default` | 数值条 |
| `options` | `key`,`label`,`options:[]`,`default` | 单选列表 |
| `button` | `key`,`label` | 写 `_act_<key>`=时间戳 → 插件轮询命令通道 |
| `placeholders` | `label`,`items:[]` | 蓝字占位符，点击复制 |
| `data` | `key`,`label`, 可选 `titleField` `timeField` `subField` `copyField` | 一行入口，显示条数；点击进通用数据列表页 `DataListActivity`（带「刷新」与「复制」） |
| `checklist` | `key`,`label`,`dataKey`, 可选 `valueField` `titleField` `subField` `selectAll` `selectNone` `invert` | 读 `data/<dataKey>.json` 的条目，逐行勾选；勾选集写回 prefs `key`（换行分隔）。`selectAll`/`invert` 给了文案才显示这两个小号文字按钮；`selectAll` 当全部勾上时自动切成 `selectNone`（没给 `selectNone` 用壳的 `sel_none`）。数据文件被改后自动重画（800ms 轮询 mtime，弹窗关闭即停）。v3+ |

`data` 的数据来自 `ctx.putData(key, json)`（存 `/sdcard/qqxw/data/<key>.json`，兼容旧 `files/data/`），JSON 形状：顶层数组 / `{"items":[…]}` / `{"list":[…]}` / `{"data":[…]}`。
默认标题字段自动探（`text`/`title`/`name`/`content`/`msg`/`value`/`id`）；点击复制该条，右上「复制」复制全部。
（历史遗留：`key == "signature_history"` 仍进账户页，保持兼容。）
未知的未来 `type` 会被壳安静跳过，不会误渲染或崩溃。

### 3.0 声明式 accounts 绑定（`accountsKey` / `dataPrefix`）
多账号插件（历史个签 / QQ空间 / 匿问我答）在 `qxw-panel.json` 里用两个字段声明“数据属于哪些 QQ”，壳里不再写插件名分支：
```json
{"type": "data", "key": "my_data", "label": {...}, "accountsKey": "my_accounts", "dataPrefix": "my_data"}
{"type": "input", "key": "target_uin", "label": {...}, "accountsKey": "my_accounts"}
```
- `accountsKey` → `/sdcard/qqxw/data/<accountsKey>.json`，形如 `{"uins":["123456"]}`（账户页的「已存 QQ」列表）。
- `data` 项声明后：显示的条数 = **所有已存 QQ 的条数之和**（逐个读 `data/<dataPrefix>_<uin>.json` 的顶层 `count`，缺失时回退 legacy `data/<dataPrefix>.json` 且要求其 `uin` 与当前 uin 相等）；点击仍进通用账户页。
- `input` 项声明后：面板打开时输入框回填「已存 QQ 列表」（逗号连接）并同步写入 prefs，保证与账户页一致。

**新插件想要自定义全屏页，不需要改壳**：写 `putData` + schema `data` 即可。

### 3.1 面板多语言（随设置里的语言切换）

schema 里任何「显示文案」字段（`title` / `label` / `desc` / `hint` / `text` / `lines[]` / `options[]`）都可以写两种形式：

```json
"label": "防撤回"                                       // 旧写法：任何语言都显示这一份
"label": {"zh": "防撤回", "en": "Anti-recall", "de": "Anti-Rückruf"}
```

取值顺序：`toLanguageTag`（zh-TW）→ 语言码（zh）→ 语言-地区（zh-CN）→ `en` → 表内第一个非空值 → 默认。
大小写与 `_`/`-` 归一。**语言表缺某个语言时回落 en，不会白屏**；`zh-TW` 缺省份回落到 `zh`。

`options` 的元素要「存值不变、显示名可翻」时写成对象：

```json
"options": [
  {"value": "增量", "label": {"zh": "增量", "en": "Incremental"}},
  {"value": "全量", "label": {"zh": "全量", "en": "Full"}}
]
```

`value` 就是写进 prefs 的值（插件代码里 `ctx.getConfig(key)` 拿到的仍是它，**中文值不用改**），`label` 只用于显示。
纯字符串元素沿用旧行为（值 = 显示名）。

插件在列表里的显示名也优先取这个 schema 的本地化 `title`（再退 `meta.label` / `id`）。

## 4. 版本历史

| 版本 | 内容 |
|---|---|
| 1 | 初始：hookMethod/hookMethodEx/hookMethodExResult，面板 switch/slider/options/button/input/placeholders/data |
| 2 | `hook/hookConstructor/hookAllMethods/hookAllConstructors` + `HookParam`；`findClass`；`data` 通用 `DataListActivity`（已对齐 `/sdcard/qqxw/data`、支持顶层数组计数与手动刷新）；`note`/`example`/`desc` 卡片控件；`Api.compatible`；Hook 异常统一打日志 |
| 3 | 面板新增 `checklist` 控件：读 `data/<dataKey>.json` 逐行勾选，勾选集写回 prefs `key`（换行分隔）；可选 `selectAll`/`invert` 小号文字按钮；数据文件变更自动重画 |
| 4 | 全面升级交互与声明式原语：① 新增 `collection` 原语（`indexKey` / `dataPrefix` / `idLabel` / `emptyText` / `commands: {fetchOne, fetchAll, stop}` / `detail`）；② `PluginPanelDialog` 新增顶部实时任务状态栏（基于 `_queue` / `_progress` 自适应轮询 + 一键停止）及 `input` 内联清空按钮；③ 首页 `MainActivity` 实时显示各插件后台运行徽标；④ `DataListActivity` 新增实时搜索过滤、清空按钮、排序切换、筛选计数、长按操作菜单（复制文本 / 复制原始 JSON）；⑤ `SettingsActivity` 支持直接输入 HEX 主题色、长按复制与一键恢复默认；⑥ 全局自适应轮询（活跃 `250ms~500ms` / 空闲 `1500ms~2000ms`） |

---

## 5. 壳纯洁化与 v4 泛化路线图（消除单插件耦合）

历史迭代中，`shell/` 被逐步塞入了 3 个插件（`signature-history`、`qzone-dump`、`anonymous-qa`）的专属页面、导出器和文案。为了彻底实现「加插件不动壳」，后续如果需要重构或扩展工作台，必须抽象为以下 **3 个插件无关的通用原语**：

### 5.1 通用多实体集合页（替代 `SignatureAccountsActivity` 硬编码分支）

不再写 `"accounts": "qzone"` 让壳去 `if/else` 分发，改为插件在 `qxw-panel.json` 中**完整声明数据源与文案**（支持 `PanelI18n` 多语言对象）：

```json
{
  "type": "collection",
  "key": "my_items",
  "label": {"zh": "我的数据", "en": "My Data"},
  "indexKey": "my_plugin_accounts",
  "dataPrefix": "my_plugin_item",
  "idLabel": {"zh": "编号 / QQ号", "en": "ID"},
  "emptyText": {"zh": "暂无数据", "en": "No data"},
  "commands": {
    "fetchOne": "fetch_uin",
    "fetchAll": "batch",
    "stop": "stop"
  },
  "detail": {
    "mode": "feed",
    "header": {"avatarField": "avatar", "titleField": "nick", "subtitleField": "bio"},
    "stats": [
      {"key": "visitors", "label": {"zh": "访客", "en": "Visitors"}, "dataKey": "my_plugin_visitor_{id}"}
    ],
    "exportCommand": "export"
  }
}
```

- 壳只负责按 schema 渲染通用列表、轮询 `_queue` / `_progress`、触发 `commands.*`，**永远不认识任何具体 pluginId 或业务名词**。
- 新插件想做「按 QQ号/群号/话题分文件抓取 + 列表 + 进度 + 详情 + 子列表」，只需改自己的 `qxw-panel.json`。

### 5.2 通用详情/动态页（替代 `SignHistoryActivity` + `QzoneVisitorsActivity`）

将当前 `SignHistoryActivity` 里的 `isQzone` / `isAnon` 分支拆解为通用的 JSON 驱动区块：

- `header`：头像 + 标题 + 副标题 + 元信息（通用组件）
- `stats[]`：等分 KPI 统计格，配置 `dataKey` 后自动可点击，跳转到通用 `DataListActivity`（直接淘汰 `QzoneVisitorsActivity`）
- `sections[]`：横向卡片轮播（替代硬编码留言板 `addMessages`）
- `media[]`：通用 `{type: "image"|"video", url, cover}` 横滑缩略条 + 内置预览器
- `counters[]`：通用 `{icon: "like"|"comment"|"share"|"view", count}` 图标计数条
- `collapsible` / `selectable`：布尔配置项，不再由 `isQzone` 控制

### 5.3 导出下沉到插件侧（替代 `QzoneExport.java`）

- 壳不负责理解任何插件的 HTML/MD/ZIP 导出格式。
- 详情页右上角仅提供一个通用「导出」动作按钮：触发插件的 `_act_export`（带上当前实体 `id`），由插件在后台完成媒体下载、格式生成和落盘，再通过通知/Toast 或结果文件回传。
- 这意味着以后任何插件的导出逻辑改动，都只更新插件 APK，永远不再重编或重装 `qqxw-shell.apk`。
