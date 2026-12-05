# ECOS Client UI · 0.2.0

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
| labels | close / empty |
| navigationCodes | 页签 ID 到编号的映射 |
| templates.default | 通用页面区块序列 |
| templates.pages | 页 ID 到区块序列，覆盖默认模板 |

区块类型：heading（绑定 title/subtitle）、text（绑定 text）、actions（绑定 buttons）、
label（静态文本）、divider（分隔线）、space（留白）。
区块可设置 label；actions 支持 columns 1–4、include/exclude（筛选服务端已有 action ID）；
space/divider 支持 size。屏幕变窄时自动减少列数。未知类型忽略，无有效区块时使用内置模板。

例如把概览改成列表并关闭页切换：

```json
{
  "schema": 2,
  "motion": {"page": 0},
  "templates": {
    "default": [{"type":"heading"},{"type":"text"},{"type":"actions","columns":2}],
    "pages": {
      "overview": [
        {"type":"heading"},
        {"type":"actions","label":"常用功能","columns":1,"include":["checkin","mail"]},
        {"type":"text"},
        {"type":"actions","columns":2,"exclude":["checkin","mail"]}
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
# build/libs/ecos-ui-0.2.0.jar
./gradlew uiSmoke -PuiDefinition=../ES2UniPlugin/src/main/resources/ui.json
```

Windows: `gradlew.bat build` 若仓库中没有 bat，使用本机 Gradle 9.2.1 或 Git Bash 执行
`./gradlew build`。客户端 JAR 放入客户端实例 mods/，删除旧版 ecos-ui JAR。
服务端配套分支： [ES2UniPlugin / ecos-9.5.0-ui](https://github.com/EVGA2048/ES2UniPlugin/tree/ecos-9.5.0-ui)。

检查握手、窗口开关、页签导航、滚动裁剪、动作回传、GUI scale、热更新、无模组回退和强制 plugin 模式。
uiSmoke 验证文档解析、动作分组、参数范围、动画端点与帧率独立性；实际联机/渲染需要测试机。

## Scope

0.2.0 是首个重制预览：原生 Minecraft 渲染的受限声明式 UI，而非 Chromium / HTML / CSS / JS 引擎。
现有原版 GUI 动作继续打开服务端箱子 GUI；富文本表单、图标、数据图表、完整自由嵌套布局暂未实现。
已支持的文档属性和业务数据无需频繁更新模组；新增运行时组件或协议能力时才需要客户端更新。
