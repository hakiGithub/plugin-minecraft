# plugin-minecraft

GamePlatform 平台的 Minecraft（我的世界 Java 版）插件。

| 项 | 值 |
|---|---|
| plugin.id | `plugin-minecraft` |
| gameCode | `minecraft` |
| Java 包名 | `com.gameplatform.plugin.minecraft` |
| API 前缀 | `/api/plugin/minecraft/` |
| 前端前缀 | `Mc` |

> **当前状态**：MC-1 骨架（可编译、可被平台加载、可部署）。业务能力（RCON 方言客户端、玩家/世界/插件/配置/日志 API、定时任务）见 MC-2 票。
> 调研依据：`game_platform_manger/.scratch/plugin-research-2026-12/04-minecraft.md`；接口契约：同目录 `08-shared-contract.md`。

## 交付范围（MC-1）

| 物 | 说明 |
|---|---|
| `plugin-minecraft-core/pom.xml` | 依赖 `gpm-plugin` / `gpm-api` / `pf4j` / `spring-boot-starter(-web)` / `jackson-databind` 全部 `provided` |
| `plugin.properties` | 七项齐全（含 `plugin.gameCode`、`plugin.basePackage`） |
| `MinecraftPlugin` | PF4J 入口，仅生命周期日志 |
| `MinecraftConstants` | `GAME_CODE` / `GAME_NAME` / `VERSION` / `API_PREFIX` + 默认端口 |
| `MinecraftExtension` | `GameEnhancementExtension` 实现；菜单 9 项严格对齐契约 §2.1；声明 `docker-compose` 部署 |
| `deploy/MinecraftDeployConfig` | itzg/minecraft-server 的 compose 模板 + 12 项 variables 声明 |

## 通信路线

**主通道 RCON（TCP 25575），Query（UDP）为可选只读通道。**

| 通道 | 协议/端口 | 能力 | 启用条件 | 推荐度 |
|---|---|---|---|---|
| **RCON** | TCP **25575** | 执行任意服务端命令（`list`/`say`/`kick`/`op`/`whitelist`/`save-all`…），返回文本 | `ENABLE_RCON=TRUE` + `RCON_PASSWORD` | ⭐⭐⭐⭐⭐ 主通道 |
| **Query（GameSpy4）** | UDP **25566**（默认等于 `server-port`） | 只读：MOTD / 人数 / 上限 / 世界名 / **插件列表** | `ENABLE_QUERY=true` | ⭐⭐⭐⭐ 仪表盘 |
| Server List Ping | TCP 25565 | 只读：MOTD / version / players.online / favicon | 默认开启（`enable-status`） | ⭐⭐⭐⭐ 在线探测 |
| itzg WebSocket 控制台 | 容器内 `:80/console` | stdin 注入 + 最近 50 行日志 | `WEBSOCKET_CONSOLE=true` | ⭐⭐ 可选 |
| stdin / named pipe | `CREATE_CONSOLE_IN_PIPE=true` | 等价 RCON 语义 | 需 `mc-send-to-console` | ⭐⭐ 兜底 |

### 为什么必须自建 RCON 客户端（不在本票范围内）

宿主 `RconService` 按 **Source RCON（SRCDS）** 实现，而 Minecraft 在 3 个状态机细节上不同（调研 §3.2）：

1. **必须整包单次 write** —— MC 服务端期望每次 socket `read()` 恰好拿到一个包，否则断开连接。用缓冲流或把「命令包 + 哨兵包」合并下发会被随机踢线。
2. **无标准双包结束哨兵** —— MC 不回吐空 `RESPONSE_VALUE`，而是回 `Unknown request 0` 文本。长输出按 **4096 UTF-16 字符**分片，宿主只读一个包 → `list`/`help`/`plugins` 必被截断。
3. **鉴权无前置空包** —— MC 直接回 `AUTH_RESPONSE`(type 2)，失败时 id = `-1`。

> 结论：RCON 实现归插件侧（`MinecraftRconClient`，MC-2 落地），平台层零改动。算法照抄 itzg rcon-cli 的 `Execute()`：写命令包 → 读第一个同 id 包 → **此时才**写哨兵包 → 累积直到收到哨兵回包；哨兵超时则永久降级 `noTerminator=true`。

## 默认端口

| 端口 | 协议 | 用途 | 是否映射到宿主 |
|---|---|---|---|
| **25565** | TCP **+ UDP** | Java 版游戏端口（SLP 也在 TCP 上） | ✅ 两个协议都要映射 |
| **25566** | UDP | Query 查询端口（协议默认等于 25565） | ✅ |
| **25575** | TCP | RCON | ❌ **刻意不映射**（明文协议 + 最高权限） |
| 19132 | UDP | 基岩版 BDS 端口 —— **一期不纳入** | — |

`defaultPorts` 与 `games/minecraft.yml` 一致：`game: 25565 / query: 25566 / rcon: 25575`。

## 部署要点（`MinecraftDeployConfig`）

模板已按调研 §1.6(2) 的元数据缺陷清单逐条修正：

- **只挂 `/data`** —— `/config`、`/mods`、`/plugins` 在 itzg 镜像里都不存在，它们是 `/data` 的子目录；单独挂载会让世界落进容器临时层。
- **显式设 `RCON_PASSWORD`** —— 不设时 itzg 每次启动随机生成新密码，平台将永久连不上控制台。该变量 `required=true`、`type=password`。
- **25565 同时映射 TCP 与 UDP** —— Query 是 UDP，只映射 TCP 会拿不到任何查询响应。
- **RCON 不映射到宿主**，插件经 docker 网络访问 25575。
- 默认 `TYPE=PAPER`（社区事实标准）；`VERSION=1.21.11`（见下方已知限制）。

## 构建

前置：平台 SDK 已安装到本地仓库（`D:\dev\maven_repo`，由 `~/.m2/settings.xml` 指定）。

```powershell
# 编译（必须 EXIT=0）
mvn -B -o -f plugin-minecraft/pom.xml -DskipTests compile

# 单元测试（零失败）
mvn -B -o -f plugin-minecraft/pom.xml test

# 打包 → plugin-minecraft-core/target/plugin-minecraft-core-1.0.0.jar
mvn -B -o -f plugin-minecraft/pom.xml -DskipTests package
```

产物 JAR 内含 `META-INF/MANIFEST.MF`（PF4J `Plugin-Id`/`Plugin-Class` 等五项）、`plugin.properties` 与 `META-INF/extensions.idx`，可直接放进平台的 `backend/plugins/` 加载。

## 已知限制

1. **版本号体系已换 CalVer**：Mojang 自 2025-12-16 起改用 `年.掉落.补丁`，最新正式版为 **26.4.1**（2026-12-17）。默认值取 `1.21.11` 是因为**生态最全**；26.1+ 要求 **Java 25**（平台元数据的 `dependencies.java` 若写 `>=17` 已严重偏低），且世界存档格式被彻底重构（`DIM-1`/`DIM1` → `dimensions/minecraft/*`，`playerdata` → `players/data`），任何直接读玩家 NBT / 白名单的代码必须按版本分叉。
2. **`list` 输出格式有三代**，单条正则只能匹配一代：`There are 2/20 players online:`（< 1.20.3）、`There are 2 of a max of 20 players online:`（1.20.3 ~ 26.1）、`There are 2 out of maximum 20 players online.`（Paper 26.2+）。必须多正则 fallback，**解析失败应返回 null 而不是 0**。
3. **命令执行成功无法靠返回值判定**：`say`、`whitelist add`、`op` 都可能返回空串，且「命令不存在」也不会报错（wiki 原文：*there's no way of detecting unknown commands*）。
4. **`server.properties` 被服务端启动时重写**：注释会丢失，且所有值在文件里都是字符串，类型由键决定 —— 可视化表单必须内置键 → 类型 schema 表，不能从文件推断。`online-mode` 变更属高危，需二次确认。
5. **`ops.json` / `whitelist.json` 的「文件 vs 命令」双写不一致**：手工改文件后不 reload，服务端内存仍是旧列表；必须按版本分叉。
6. **RCON 字符集**：发送/接收用 UTF-8（中文 MOTD/玩家名往返正确），但对 `§` 颜色码（byte `0xA7`）需容错，解码异常回退 ISO-8859-1。
7. **Query 的 token 30 秒全局失效**且绑定客户端 IP:端口；token 错误时服务端**不回包**，只能靠超时判断。`full` 响应有 **5 秒缓存**。
8. **Paper 官方 API v2 已下线**（`api.papermc.io/v2` → HTTP 410 Gone），新地址为 `https://fill.papermc.io/v3/`。任何照抄旧教程的插件/模组下载集成会直接失败。
9. **基岩版（BDS）不纳入一期**：UDP 19132，**无 RCON**、无 GameSpy Query，仅 stdin + RakNet ping；平台原 `mcb.yml` 的端口配置整组错误。
10. **Waterfall 已 EOL**，不应推荐；代理用 Velocity。
11. **前端未交付**（MC-3）：`getIcon()` 指向的 `assets/icon.png` 与 `getFrontendEntry()` 指向的 `index.html` 暂不存在于 JAR 内。两者都是宿主侧的软引用（仅拼 URL），不影响插件加载与部署，但插件菜单在 UI 上会白屏，直到前端票交付 `src/main/resources/ui/`。
