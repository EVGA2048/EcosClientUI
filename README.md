# ECOS Client UI

ES² 9.5.0 / Loose Screw · NeoForge 1.21.1 · Java 21

ECOS 是 EtherStories 的客户端终端。服务端提供界面定义、页面数据与业务操作；客户端负责渲染、动效及输入。未安装客户端模组时使用服务端箱子或书页界面。

## 安装

构建：`./gradlew build`。产物：`build/libs/ecos-ui-0.8.0.jar`。
客户端安装模组；服务端安装 ES2UniPlugin 1.20.93。

## 界面

个人工作区显示原版玩家模型、生命值及个人信息。书签切换功能页面，支持独立滚动、键盘导航和路由回退。
好友、邮件、同步通知使用 Minecraft 原版 Toast 队列；地区指示位于左侧。管理员书签显示审计日志；资产恢复申请及异常申请使用原版通知。
音乐页使用原生文本输入框，支持搜索、结果分页和 ID 点歌。AllMusic 继续负责音频、费用、队列与点歌结果。
封面优先使用 AllMusic 图像数据；可选 HTTPS 网易云 CDN 回退。无封面时显示唱片。

## 服务端定义

`plugins/ES2UniPlugin/ui.json`，schema 2；管理员执行 `/ecos uireload` 更新界面。
通信通道：`ecos:ui`，协议 1。客户端缓存定义哈希，校验并解析后应用；不执行远端脚本。

| 字段 | 用途 |
|---|---|
| theme | 颜色 |
| window | 窗口尺寸 |
| shell | 标题、书签布局、外伸距离 |
| motion | 动画时长 |
| labels | 界面文案 |
| templates | 页面区块 |
| workspace | 角色模型尺寸、跟随鼠标、个人信息字段 |
| music | 音乐组件、封面尺寸、翻译、CDN 回退 |
| hud | 通知启用状态、地区指示时长 |

区块类型：heading、text、actions、label、divider、space、workspace、music、district。
操作权限、费用及事务由服务端校验。

地区编辑器显示服务端选区、顶点编号与传送点，支持拖动顶点；世界内渲染仅显示当前测绘选区。
