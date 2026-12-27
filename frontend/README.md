# plugin-minecraft 插件前端（Wujie 子应用）

我的世界（Java Edition）服务器管理的微前端子应用，由 GamePlatform 主应用以 Wujie 方式加载。

## 技术栈

Vite 5 + Vue 3 + TypeScript + Element Plus + Pinia + Vue Router（hash 模式）。

## 命令

```bash
npm install
npm run dev        # 开发模式，端口 3102，/api 代理到 http://localhost:8080
npm run build      # 产物直接输出到 ../plugin-minecraft-core/src/main/resources/ui
npm run typecheck  # vue-tsc 类型检查
npm run smoke      # 渲染冒烟测试：用 jsdom 冷启动产物，验证 9 个路由都不白屏
```

### 渲染冒烟测试（`npm run smoke`）

构建通过 ≠ 页面能渲染。本工程曾出现两个"编译完全通过但首屏白屏"的缺陷，
均由 `scripts/smoke-render.mjs` 抓到并修复：

1. **首屏白屏**：vue-router 的首次导航是异步的。若 `app.mount()` 早于导航完成，
   `router-view` 会渲染成空注释占位符（`<!--v-if-->`），页面一片空白。
   修复：挂载后用 `nextTick` + 延时兜底补一次导航（见 `src/main.ts`）。
2. **兜底导航不尊重当前地址**：Wujie 直接打开 `/console` 时会被错误重定向到
   `/dashboard`。修复：兜底目标按 `props.route` → 当前 hash → `/dashboard` 的
   优先级取（见 `src/main.ts`）。

测试做法：每个路由起一个**独立 Node 子进程**，把 URL 设为 `http://localhost/#{path}`
冷启动产物（jsdom 不支持运行期 hash 导航，且同进程反复 `global-jsdom` 会串味
Vue 单例），然后断言页面渲染出该路由的标志性文本。覆盖契约 §2.1 全部 9 项。


## 开发模式

不带 `instanceId` 时页面会提示「未选择实例」，可通过查询参数指定：

```
http://localhost:3102/#/dashboard?instanceId=1
```

dev 模式下如需临时覆盖 RCON 连接参数，可在 Wujie props 中注入 `rconPort` / `rconPassword` / `rconHost`；
Wujie 正式环境由后端读取 `McConnectionConfig`（`@ExtensionModel`，密码不回传）。

## 路由（冻结契约 08-shared-contract.md §2.1）

路由路径必须与后端 `MinecraftExtension.getMenus()` **逐字一致**，否则点击菜单白屏。

| order | path | title | icon | 页面组件 |
|---:|---|---|---|---|
| 1 | `/dashboard` | 概览 | Odometer | `McDashboard.vue` |
| 10 | `/console` | 控制台 | Monitor | `McConsole.vue` |
| 20 | `/players` | 玩家管理 | User | `McPlayers.vue` |
| 30 | `/worlds` | 世界管理 | MapLocation | `McWorlds.vue` |
| 40 | `/plugins` | 插件与模组 | Box | `McPlugins.vue` |
| 50 | `/settings` | 服务器配置 | Setting | `McSettings.vue` |
| 60 | `/logs` | 日志 | Document | `McLogs.vue` |
| 70 | `/backups` | 备份 | FolderOpened | `McBackups.vue` |
| 80 | `/schedules` | 定时任务 | Timer | `McSchedules.vue` |

另有 `/`（重定向到 `/dashboard`）与 `/:pathMatch(.*)*`（404）。

## 结构

```
src/
├── api/
│   ├── request.ts        # fetch + Result 信封解包 + Wujie token 注入
│   └── mc.ts             # /api/plugin/minecraft 全部接口封装
├── components/
│   └── McPageHeader.vue  # 统一页头（kicker + 标题 + 操作区）
├── composables/
│   └── useInstance.ts    # 实例 ID 解析、轮询、格式化助手
├── pages/                # 9 个业务页面 + 404
├── router/index.ts       # hash 路由，路径与契约 §2.1 对齐
├── stores/plugin.ts      # instanceId / gameCode / token
├── styles/               # variables.scss + index.scss（复制自宿主 token，不跨目录 import）
└── utils/
    ├── runtime.ts        # detectMode(): wujie / dev
    ├── pluginSDK.ts      # 宿主通信
    ├── wujiePopperFix.ts # el-select 弹层漂移修正
    └── types.ts          # el-table 弱类型行插槽的类型转换助手
```

## 关键实现说明

### 与契约的对齐

- **API 前缀**：`/api/plugin/minecraft/`（契约 §3）
- **实例维度**：接口按 `/instances/{instanceId}/...` 组织，与参考实现 plugin-7dtd 一致
- **样式**：`variables.scss` / `index.scss` 为宿主 token 的**本地副本**。Wujie shadow DOM 不继承宿主 CSS 变量，因此禁止跨目录 `import` 宿主样式
- **弹层漂移**：使用 `wujiePopperFix`，**不使用** `popper-options` 或 `teleported`

### 高危操作（均带 `ElMessageBox` 二次确认）

| 页面 | 操作 | 确认方式 |
|---|---|---|
| 玩家管理 | 踢出（需填原因）、封禁、OP/撤 OP、白名单增删与开关、解封 | 单次确认框 |
| 服务器配置 | `online-mode` 切换 | **双重确认**：切换前一次 + 保存前再一次，两处均有风险说明 |
| 服务器配置 | `enable-rcon` / `rcon.password` | 标红 + 「高危」标签 |
| 世界管理 / 概览 | `save-all flush`、备份世界 | 确认框，说明 `save-off → save-all → 打包 → save-on` 流程 |
| 备份 | **恢复** | **三段式**：覆盖警告 + 停服提示 + 手打备份名 |
| 控制台 | `stop` / `op` / `ban` / `kick` / `reload` / `kill` 等 | 高危命令拦截确认 |
| 定时任务 | 立即执行重启任务 | 确认框，提示玩家会被断开 |
| 插件与模组 | 安装、启停、删除 | 确认框，提示需重启 / jar 可能被 JVM 锁定 |

### 服务器配置页的「需重启生效」标记

`server.properties` 只在服务端启动时读取一次，因此页面显式标注：

- 后端 `restartRequiredKeys` 优先，本地兜底集合覆盖 `server-port`、`level-name`、`max-players`、`view-distance`、`online-mode`、`motd` 等
- 列表按「高危 → 需重启 → 其他」排序，便于用户识别
- 支持「仅看需重启项」过滤
- 保存前提示哪些改动需要重启

### 在线人数解析失败语义

后端对 `list` 命令做三代格式容错解析，解析失败返回 `null` 而**不是 0**（调研判断五）。
前端对应处理：`onlinePlayers === null` 时显示 `—` 并提示「解析失败」，不会误显示为 "0 人在线"。

## 与后端接口的约定

`src/api/mc.ts` 是前后端的唯一接口契约点。后端 Controller 路径需与此文件对齐；
若后端实现与文件中的路径不同，优先改本文件（前端单点改动），不要散落到各页面。

主要接口分组：

| 分组 | 路径 |
|---|---|
| 概览 | `/instances/{id}/dashboard` |
| 连接配置 | `/instances/{id}/connection-config`（含 `/test`） |
| 控制台 | `/instances/{id}/rcon/execute`、`/console/history` |
| 玩家 | `/instances/{id}/players/list`（§3 示例）、`.../kick`、`.../ban`、`.../op`、`.../whitelist`、`.../bans` |
| 世界 | `/instances/{id}/worlds`（含 `difficulty` / `time` / `weather` / `gamerule` / `save-all` / `backup`） |
| 插件与模组 | `/instances/{id}/plugins`（含 `/install`、`/install-upload`、`/enable`、`/disable`、`/loaded`）、`/plugins/search`（Modrinth） |
| 服务器配置 | `/instances/{id}/settings/server-properties` |
| 日志 | `/instances/{id}/logs`、`/logs/crash-reports` |
| 备份 | `/instances/{id}/backups`（含 `/restore`、`/download`） |
| 定时任务 | `/instances/{id}/schedules`（含 `/toggle`、`/run`） |
