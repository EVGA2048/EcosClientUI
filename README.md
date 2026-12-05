# ECOS Client UI · 0.4.0

ES² 9.5.0 / Loose Screw — 客户端声明式终端运行时。NeoForge 1.21.1 / Java 21。

服务端不装此模组；未安装客户端模组的玩家仍使用 ES2UniPlugin 的箱子/书页终端。

## Architecture

```
ES2UniPlugin
  TerminalHub --> ClientUiBridge --> SCREEN (live data)
                              \--> ui.json (versioned document)
                                        |
                              ecos:ui / protocol 1
                                        |
                           UiClient / UiCache
                                        |
                        UiDocument + Motion + EcosUiScreen
```

客户端不保存具体页面业务，不执行远端脚本。SCREEN 的页签、标题、文字与按钮由服务端生成，
客户端只根据文档布局呈现这些数据，点击返回原始 ACTION。权限、事务和价格由服务端负责。

### Document schema 2

服务端文件 `plugins/ES2UniPlugin/ui.json`：

| 字段 | 功能 |
|---|---|
| theme | accent / background / panel / panel2 / text / muted / line / hover，#RRGGBB |
| window | maxWidth / maxHeight（GUI 逻辑像素） |
| shell | brand / caption / navigation (rail 或 top) / railWidth / gap |
| motion | open / close / page / hover / scroll（毫秒，0 禁用） |
| labels | close / back / empty |
| navigationCodes | 页签 ID 到编号的映射 |
| templates.default | 通用页面区块序列 |
| templates.pages | 页 ID 到区块序列，覆盖默认模板 |

区块类型：heading（绑定 title/subtitle）、text（绑定 text）、actions（绑定 buttons）、
label（静态文本）、divider（分隔线）、space（留白）。
区块可设置 label；actions 支持 columns 1–4、include/exclude（筛选服务端已有 action ID）；
actions 的 style 可为 list 或 launcher（应用启动网格）；space/divider 支持 size。屏幕变窄时自动减少列数。未知类型忽略，无有效区块时使用内置模板。

例如把首页改成列表并关闭页切换：

```json
{
  "schema": 2,
  "motion": {"page": 0},
  "templates": {
    "default": [{"type":"heading"},{"type":"text"},{"type":"actions","columns":2}],
    "pages": {
      "home-screen": [
        {"type":"heading"},
        {"type":"actions","label":"常用功能","columns":1,"include":["app:wallet-app","app:contacts-app"]},
        {"type":"text"},
        {"type":"actions","columns":2,"exclude":["app:wallet-app","app:contacts-app"]}
      ]
    }
  }
}
```

服务端执行 `/ecos uireload` 即可刷新在线客户端，窗口已打开时也生效。
HELLO / DEF_BEGIN / DEF_CHUNK / DEF_END / SCREEN / ACTION / CLOSE / FAILED 沿用协议 1；
定义按 SHA-256 前 16 个十六进制字符标识，验证后写入 `config/ecos-ui-cache.json`。
旧 schema 1 主题仍可读取；服务端升级时会备份旧文件再写入 schema 2 默认文档。

## Build and test

```bash
./gradlew build
# 已下载依赖时可加 --offline
# build/libs/ecos-ui-0.4.0.jar
./gradlew uiSmoke -PuiDefinition=../ES2UniPlugin/src/main/resources/ui.json
```

Windows: `gradlew.bat build` 若仓库中没有 bat，使用本机 Gradle 9.2.1 或 Git Bash 执行
`./gradlew build`。客户端 JAR 放入客户端实例 mods/，删除旧版 ecos-ui JAR。
服务端配套分支： [ES2UniPlugin / ecos-9.5.0-ui](https://github.com/EVGA2048/ES2UniPlugin/tree/ecos-9.5.0-ui)。

检查握手、窗口开关、页签导航、滚动裁剪、动作回传、GUI scale、热更新、无模组回退和强制 plugin 模式。
uiSmoke 验证文档解析、动作分组、参数范围、动画端点与帧率独立性；实际联机/渲染需要测试机。

## Scope

0.4.0 是系统层级重制预览：原生 Minecraft 渲染的受限声明式 UI，而非 Chromium / HTML / CSS / JS 引擎。
现有原版 GUI 动作继续打开服务端箱子 GUI；富文本表单、图标、数据图表、完整自由嵌套布局暂未实现。
已支持的文档属性和业务数据无需频繁更新模组；新增运行时组件或协议能力时才需要客户端更新。

## Navigation shell (0.4.0)

服务端 SCREEN 可选字段：trail（有序 id/label 对象）、root（当前全局入口 ID）、
back（是否显示返回按钮）、tabs[].count（未读数）。客户端不认识具体业务路由。
返回按钮、Alt+Left、鼠标后退键发送 nav.back，由服务器维护历史。
返回时恢复本地滚动位置，进入时按方向过渡；兼容无 trail 的旧 SCREEN。
应用启动器由 actions/style=launcher 描述，不在客户端硬编码任何应用。
全局首页 / 收件箱 / 账户及各应用入口由服务端定义。

## Etharia / native HUD

0.4.0 使用 Minecraft 原生 Font 与 item renderer；不附带字体或外部材质。
ui.json 的 icons 可指定 launcher 的物品注册 ID，未知 ID 使用几何标记。
HUD 独立于 ECOS Screen：地区、好友状态、新邮件、定义同步均为短时提示；
F1 和其他原版 GUI 隐藏游戏 HUD，ECOS 窗口中提示靠右下方。
通知最多显示 hud.maxVisible 个（默认 3），滑入/退出采用单调时钟。
地区和邮件状态按服务器每 20 tick 的快照更新，好友通知由服务器事件触发。
同步百分比依据已收分块，100% 只在 SHA 校验与解析成功后显示，不制造等待。
终端页脚显示真实服务器 ping 与分段延迟指示，收件箱未读数动态更新。
服务端可通过 /ecos uireload 修改 hud 开关、时间、文案与图标；握手仍为协议 1。

## Terminal opening (0.4.1)

motion.openStyle=sequence（默认）：钴蓝基准线从中心横向延伸，窗口上下展开，原生字体和内容由上至下显现。关闭反向播放；ESC 可中途取消，动画期间屏蔽业务点击，数据刷新不重播。计时从首次渲染开始，独立于 Tick；motion.open / close 控制时长，0 禁用，simple 为简化模式。

## Personal workspace / 0.5.0

Home is no longer an application grid. The native inventory player model follows the cursor gently, with the player's actual skin/equipment and health meter. Profile fields are sent by the server. At narrow GUI scales the two columns stack; the workspace and bookmarks scroll independently. Left bookmarks extend outward when selected, retract on selection change, and remain selected inside child pages. shell.bookmarkPull and motion.bookmark control the travel distance and animation; workspace.modelWidth/modelHeight/followMouse/fields control the home layout. Existing server routes remain authoritative.


## Etharia / AllMusic 0.6.0
Dark bookmark navigation, a larger character stage, diagonal graphic details, light canvas and a contrasting music panel; original Minecraft font retained. The server music block supports full and compact layouts. AllMusic remains the audio player. Lyrics prefer the matching native AllMusic HUD, with server fallback; artwork prefers the existing AllMusic image buffer, then optionally fetches only HTTPS NetEase CDN (pN.music.126.net, no redirects, bounded decode). Unsupported or unavailable artwork uses a music disc placeholder. The fallback is controlled by music.cdnFallback. No AllMusic source files modified. Existing AllMusic HUD remains unchanged.
