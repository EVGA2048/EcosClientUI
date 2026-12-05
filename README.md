# ECOS Client UI

ECOS 服务端插件（ES2UniPlugin）的可选客户端界面。**不装这个模组也能正常进服**，终端会自动使用插件自带的箱子界面。

## 目标行为

| 客户端模组 | 服务端 `terminal.ui-mode` | 实际界面 |
|---|---|---|
| 未安装 | `plugin` | 箱子界面 |
| 未安装 | `auto` | 箱子界面 |
| 已安装 | `plugin` | 箱子界面（服务端强制） |
| 已安装 | `auto` | 客户端 UI |

- 服务端**不需要**安装本模组，只通过插件消息通道 `ecos:ui` 通信。
- 模组只负责渲染和回传操作；所有权限、价格、物品、冷却都由服务端插件校验。
- 协议/版本不匹配、界面解析失败、模组缺失时，服务端继续用箱子界面，不会踢人。

## 架构

```
服务端 ES2UniPlugin
  TerminalHub ──> HybridTerminalView
                     ├─ ClientUiBridge  ── ecos:ui ──> 客户端模组
                     └─ InventoryTerminalView（fallback 箱子界面）
```

- 服务端把当前 `TerminalPage` 序列化成通用界面模型（标题、页签、文本行、按钮）。
- 客户端 `EcosUiScreen` 是一个声明式渲染器，不包含任何具体菜单逻辑。
- 客户端点击按钮只发送 `ACTION {action, raw}`；服务端调用原有 `TerminalHub.click`，再由 `refresh` 下发新界面。

## 缓存与版本

1. 服务端 `plugins/ES2UniPlugin/ui.json` 是主题/窗口尺寸等界面定义，内容 SHA-256 前 16 位作为版本号。
2. 客户端缓存到 `config/ecos-ui-cache.json`，结构：`{version, definition}`。
3. 进服 2 秒后客户端发送 `HELLO {protocol, uiVersion}`。
4. 服务端比较版本：
   - 相同 → 不下发，直接用缓存。
   - 不同 → `DEF_BEGIN / DEF_CHUNK / DEF_END` 分块下发，客户端写回缓存。
5. `/ecos reload` 会重新读取 `ui.json` 并向在线模组玩家推送新定义（热更新）。

## 协议（v1，JSON over `ecos:ui`）

客户端 → 服务端：

- `{"t":"HELLO","protocol":1,"uiVersion":"...","mod":"0.1.0"}`
- `{"t":"ACTION","action":"checkin","raw":""}`
- `{"t":"FAILED","reason":"..."}`

服务端 → 客户端：

- `{"t":"HELLO_OK","mode":"auto|plugin","protocol":1,"uiVersion":"...","needDef":true}`
- `{"t":"DEF_BEGIN","transfer":"uuid","total":1,"version":"..."}`
- `{"t":"DEF_CHUNK","transfer":"uuid","i":0,"data":"base64"}`
- `{"t":"DEF_END","transfer":"uuid"}`
- `{"t":"SCREEN","page":"overview","title":"概览","subtitle":"...","tabs":[...],"text":[...],"buttons":[...]}`
- `{"t":"CLOSE"}`

## 服务端配置

```yaml
terminal:
  inventory-ui: true   # 箱子界面（fallback）
  ui-mode: auto        # auto | plugin
  client-ui:
    enabled: true
    protocol: 1
```

## 构建

```bash
./gradlew build --offline
# 产物 build/libs/ecos-ui-0.1.0.jar
```

当前开发机缓存的是 NeoForge `21.1.231`；客户端实际运行 `21.1.249`，同一 21.1.x 小版本二进制兼容。

## 安装

把 `ecos-ui-0.1.0.jar` 放进客户端实例的 `mods/` 即可。服务端不装。

## v1 限制

- 界面是通用“文本 + 按钮网格 + 页签”，还没有富组件（进度条、图标、表单）。
- 部分按钮仍会打开服务端原生的箱子 GUI（例如签到日历、Kit 列表）；这些是插件既有页面，后续可改为 SCREEN 组件。
- 暂不支持在客户端本地缓存完整页面数据；页面内容每次由服务端实时生成。
