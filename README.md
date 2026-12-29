# plugin-minecraft

> Minecraft（Java 版）服务器管理插件 —— 自建 RCON 客户端 + 宿主文件/命令服务面 + Modrinth。

[![Test](https://github.com/hakiGithub/plugin-minecraft/actions/workflows/build.yml/badge.svg)](https://github.com/hakiGithub/plugin-minecraft/actions/workflows/build.yml)
[![Java](https://img.shields.io/badge/Java-17-blue)](https://openjdk.org/projects/jdk/17/)
[![Node.js](https://img.shields.io/badge/Node.js-18%2B-339933)](https://nodejs.org/)
[![GamePlatform SDK](https://img.shields.io/badge/GamePlatform%20SDK-1.0.0-6f42c1)](https://central.sonatype.com/artifact/io.github.hakigithub/gpm-plugin/1.0.0)

Minecraft（我的世界 Java 版）服务器管理插件，为 [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager) 提供基于 RCON 的控制台、玩家、世界、插件/模组、配置、日志、备份与定时任务管理。

## 目录

- [基本信息](#基本信息)
- [功能特性](#功能特性)
- [环境要求](#环境要求)
- [快速开始](#快速开始)
- [部署](#部署)
- [配置说明](#配置说明)
- [设计与实现](#设计与实现)
- [开发指南](#开发指南)
- [项目结构](#项目结构)
- [已知限制与版本注意事项](#已知限制与版本注意事项)
- [相关链接](#相关链接)
- [贡献](#贡献)
- [许可证](#许可证)

## 基本信息

| 项 | 值 |
|---|---|
| `plugin.id` | `plugin-minecraft` |
| `gameCode` | `minecraft` |
| 插件版本 | `1.0.0` |
| 平台登记状态 | 开发中（后端与前端功能已实现，待真实实例全面联调验收，权威状态见主仓库 `docs/plugins.md`） |
| 通信路线 | **自建 Minecraft RCON 客户端**（TCP 25575）+ 宿主文件/命令服务面 + Modrinth HTTP API |
| REST 前缀 | `/api/plugin/minecraft/` |
| Java 包名 | `com.gameplatform.plugin.minecraft` |
| 前端开发端口 | `3102`（`strictPort`） |

## 功能特性

### 管理菜单（9 项）

菜单由 `MinecraftExtension.getMenus()` 声明，前端页面与路由均已实现：

| 菜单 | 路由 | 说明 |
|---|---|---|
| 概览 | `/dashboard` | 服务器状态、在线人数与服务器信息、RCON 连接配置与连通性测试 |
| 控制台 | `/console` | RCON 命令下发、历史记录与协议降级（`noTerminator`）标记展示 |
| 玩家管理 | `/players` | 在线玩家查询、OP/管理员与白名单等命令操作 |
| 世界管理 | `/worlds` | 世界存档目录管理、世界相关操作与保存保护（`MinecraftSaveGuard`） |
| 插件与模组 | `/plugins` | 扫描实例 `plugins/` 或 `mods/` 目录并解析 JAR 元数据（`plugin.yml` / `paper-plugin.yml` / `fabric.mod.json` / `mods.toml`），支持 Modrinth 搜索下载与本地 JAR 上传 |
| 服务器配置 | `/settings` | `server.properties` 读写与可视化配置表单（内置键类型 schema） |
| 日志 | `/logs` | 实例运行日志查看 |
| 备份 | `/backups` | 实例存档备份、列表与恢复管理 |
| 定时任务 | `/schedules` | 定时备份、定时广播、自定义命令、定时重启、自动存档 5 类定时计划管理 |

### 平台扩展集成

- **`InstanceInfoProvider`**（`MinecraftInstanceInfoProvider`）：向主平台实例列表供给实时在线人数。
- **`ScheduledTaskHandler`**：注册上述 5 类定时任务处理器，统一走平台调度服务。
- **`ExtensionClient` 持久化**：RCON 连接配置存储于 `McConnectionConfig`（`Strategy.SHARED`，资源名约定 `instance-{instanceId}`）；**密码只写不读**，API 仅返回 `hasRconPassword` 标记。

## 环境要求

### 构建环境

- JDK 17+、Maven 3.8+、Node.js 18+
- 本仓库为独立聚合 POM（不继承 `gpm-parent`）。构建依赖全部从 Maven Central 解析：
  `io.github.hakigithub:gpm-plugin:1.0.0`（`provided`，传递包含 `gpm-api`）以及 Spring Boot 3.2.5 BOM，
  无需预先在本地安装平台父 POM 或 SDK。

### 运行环境

- 已部署的 [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager)。
- 目标主机已安装 Docker / Docker Compose，可拉取 `itzg/minecraft-server` 镜像。
- 平台后端能直连实例的 RCON 端口（默认 `25575`）。部署模板默认不把 RCON 端口映射到宿主机；若后端与游戏容器不在同一 Docker 网络，请在连接配置中填写平台后端可达的 `host:port`，并仅在受信内网开放。

## 快速开始

### 构建与测试

前端构建直接输出到后端资源目录 `plugin-minecraft-core/src/main/resources/ui/`，随后 `mvn package` 自动将其打入 JAR：

```powershell
# 1. 构建前端（可选类型检查 npm run typecheck）
Push-Location frontend
npm install
npm run build
Pop-Location

# 2. 运行后端测试
mvn test

# 3. 打包插件 JAR
mvn clean package -DskipTests
```

**构建产物**：`plugin-minecraft-core/target/plugin-minecraft-core-1.0.0.jar`。

产物 JAR 内包含 PF4J `MANIFEST.MF` 条目、根目录 `plugin.properties` 与 `META-INF/extensions.idx`（由 PF4J 注解处理器生成，**切勿在编译插件中显式配置 `annotationProcessorPaths` 覆盖默认处理器发现**，否则扩展点会静默丢失）。前端冒烟测试可运行 `cd frontend; npm run smoke`。

### 持续集成

仓库内置两条互不干扰的工作流：

- **单元测试 CI（[`.github/workflows/build.yml`](.github/workflows/build.yml)，工作流名 `test`）**：push 到 `main`/`master`、提交 Pull Request 时自动触发，只从 Maven Central 解析 GamePlatform SDK 并执行 `mvn -B clean test`；**不构建前端、不打包 JAR、不上传任何产物**，推送 `v*` tag 也不会触发。
- **手动打包 JAR（[`.github/workflows/release.yml`](.github/workflows/release.yml)，工作流名 `release`）**：只在 Actions 页面手动 `Run workflow` 触发，用于功能积累一批后打包看效果。流程包含前端构建、`mvn -B clean package` 与 `plugin.properties`/`ui/index.html`/`Plugin-Id` 校验；产物只上传到该次 Actions 运行页的 **Artifacts**（名称 `plugin-minecraft-jar`，保留 30 天）供下载测试，**不会创建或上传到 GitHub Release**。

下载 Artifact 后放入主平台 `game_platform_manger/backend/plugins/`（或用 `scripts/deploy-plugin.sh` 热部署），即可在「插件扩展台」加载。

## 部署

### 部署模板（`MinecraftDeployConfig`）

插件通过 `getDeployConfigs()` 声明 `docker-compose` 部署模板，基于 `itzg/minecraft-server` 镜像：

- **只挂载 `/data`**：`/config`、`/mods`、`/plugins` 在 itzg 镜像中都是 `/data` 的子目录，单独挂载会让世界存档落进容器临时层。
- **必须显式设置 `RCON_PASSWORD`**：不设时 itzg 每次启动随机生成新密码，平台将无法连接控制台。该变量声明为 `required=true`、`type=password`。
- **端口映射**：游戏端口 `25565` 需**同时映射 TCP 与 UDP**；默认类型 `TYPE=PAPER`。
- **RCON 端口 25575**：模板默认**不映射到宿主机**（RCON 为明文协议且权限极高）。若插件后端与游戏容器不在同一 Docker 网络内直连，请在连接配置中填写平台后端实际可达的 `host` 与映射端口，并确保仅在受信内网开放。

平台内置游戏元数据 `games/minecraft.yml` 保留默认端口：`game: 25565`、`query: 25566`、`rcon: 25575`。

### 手动部署

将 `plugin-minecraft-core-1.0.0.jar` 放入主平台 `backend/plugins/` 目录并启动平台。

### 热部署（免重启后端）

在主平台仓库（`game_platform_manger`）的 Git Bash 环境中执行：

```bash
PLUGIN_ID=plugin-minecraft JAR_NAME=plugin-minecraft-core-1.0.0.jar \
  bash scripts/deploy-plugin.sh --skip-build \
    --jar "D:/program/ai/gpm-workspace/plugin-minecraft/plugin-minecraft-core/target/plugin-minecraft-core-1.0.0.jar"
```

## 配置说明

### RCON 连接配置

连接信息由 `McConnectionConfig` 持久化（`ExtensionClient`），在插件「概览」或「控制台」页维护：

- 默认 RCON 端口 `25575`，默认连接超时 5s、命令超时 8s。
- `host` / `port` 必须填写**平台后端实际可达**的地址（同 Docker 网络可用容器名，跨网络需映射端口）。
- 密码只写不读：保存后 API 仅返回 `hasRconPassword`，不回传明文。
- `McConnectionConfig` 中的 `queryPort` / `enableQuery` 字段目前**仅保存、未启用 Query 探测**；在线玩家主要通过 RCON `list` 命令查询并做多代输出格式正则回退解析，解析失败返回"未知"（`null`）而非误报 0 人。

### `server.properties` 与白名单/OP

- 「服务器配置」页读写 `server.properties`，基于内置键 → 类型 schema 渲染表单；文件内所有值都是字符串，不能从文本反推类型。
- 修改 `online-mode` 属于高危操作，需二次确认。
- `ops.json` / `whitelist.json` 与 RCON 命令双写一致性：直接改文件后必须执行重载或命令同步，否则服务端内存列表仍是旧值。

## 设计与实现

### 通信路线：为什么自建 RCON 客户端

主通道是 **Minecraft RCON（TCP 25575）**，不使用宿主 `RconService`。

宿主 `RconService` 按 Source 引擎（SRCDS）协议实现，而 Minecraft 在三个状态机细节上不兼容：

1. **整包单次写入**：MC 服务端期望一次 socket `read()` 恰好拿到一个完整包，缓冲流分片或合并写入"命令包 + 哨兵包"会导致随机断连。
2. **无标准结束哨兵**：MC 不会像 SRCDS 那样回吐空 `RESPONSE_VALUE` 包，而是回 `Unknown request 0` 文本；长输出按 **4096 个 UTF-16 字符**分片，只读单包会截断 `list`/`help`/`plugins` 等输出。
3. **鉴权响应格式**：MC 直接回 `AUTH_RESPONSE`（type 2），鉴权失败时请求 ID 为 `-1`。

插件侧 `MinecraftRconClient` 参照 `itzg/rcon-cli` 的 `Execute()` 算法实现：写命令包 → 读首个同 ID 响应包 → 此时再发哨兵包 → 持续累积直到收到哨兵回包；若哨兵超时则自动降级为单包模式（`noTerminator=true`）。

### 玩家列表解析

`list` 输出在不同版本间存在多代格式（`< 1.20.3`、`1.20.3 ~ 26.1`、Paper `26.2+`），插件使用多组正则回退解析；无法识别时返回 `null`（"未知"），绝不误报 0 人。

### RCON 编码容错

默认 UTF-8 收发；遇到 Minecraft 颜色码 `§`（`0xA7`）等非 UTF-8 字节时回退 ISO-8859-1 解码。

### 保存保护

备份流程由 `MinecraftSaveGuard` 保护：执行 `save-off` 后必须在 `try/finally` 中恢复 `save-on`，避免服务器永久停止自动保存。

## 开发指南

### 前端开发调试

```powershell
Set-Location frontend
npm run dev    # http://localhost:3102（strictPort），/api 代理到主平台 http://localhost:8080
```

- dev 模式无宿主实例上下文，使用 `http://localhost:3102/?instanceId=<实例ID>` 指定实例。
- Wujie 模式由主应用注入 `instanceId` 与 token（hash 路由）。
- `getMenus()` 声明与 `frontend/src/router/index.ts` 的路由 path 必须一致。

### 冒烟测试与契约校验

- 前端冒烟测试：`cd frontend; npm run smoke`。
- 后端单元测试覆盖 RCON 分包拼接、`list` 多代格式解析、哨兵超时降级、保存保护与菜单/路由/API 契约；`mvn test` 会交叉校验 `getMenus()`、前端路由与后端接口路径。

## 项目结构

```text
plugin-minecraft/
├── pom.xml                                # 独立聚合 POM（无 parent，依赖由 Maven Central 解析）
├── plugin-minecraft-core/                 # PF4J 插件后端
│   └── src/
│       ├── main/java/com/gameplatform/plugin/minecraft/
│       │   ├── MinecraftPlugin.java       # PF4J 入口
│       │   ├── MinecraftExtension.java    # 扩展点实现、9 项菜单与部署声明
│       │   ├── controller/                # 11 个业务控制器与异常映射
│       │   ├── rcon/                      # MinecraftRconClient 与数据包编解码
│       │   ├── service/                   # RCON 语义、玩家、世界、插件/Modrinth、配置、备份、日志、调度服务
│       │   ├── extension/                 # McConnectionConfig 持久化模型
│       │   ├── schedule/                  # 5 类定时任务 Handler
│       │   └── deploy/                    # MinecraftDeployConfig（compose 模板）
│       └── resources/plugin.properties
└── frontend/                              # Vue 3 + Vite + Element Plus 子应用（9 个业务页面）
```

## 已知限制与版本注意事项

1. **游戏版本 CalVer 与 Java 要求**：Mojang 自 2025-12 起改用 `年.掉落.补丁` 版本号，26.1+ 要求 Java 25，且存档目录结构（如 `DIM-1`/`DIM1` → `dimensions/minecraft/*`、`playerdata` → `players/data`）有重大调整。部署模板默认 `VERSION` 取生态兼容性较好的 `1.21.11`，直接解析 NBT 或存档文件的逻辑需按版本分叉。
2. **`list` 输出多代格式并存**：`< 1.20.3`、`1.20.3 ~ 26.1` 与 Paper `26.2+` 的玩家数文本不同，插件已做多正则回退，但未来新版本若再改格式需同步维护。
3. **命令成功无可靠回执**：部分命令（如 `say`、`whitelist add`）成功时返回空串，命令不存在也可能不报错，不能仅凭返回文本判成败。
4. **`server.properties` 被启动重写**：游戏启动会重排并丢失注释，且文件内所有值都是字符串，配置表单需依赖内置键 → 类型 schema 而非从文本推断；修改 `online-mode` 属于高危操作。
5. **`ops.json` / `whitelist.json` 双写一致性**：直接改文件后必须执行重载或命令同步，否则服务端内存列表仍是旧值。
6. **RCON 编码容错**：默认 UTF-8 收发，遇到 Minecraft 颜色码 `§`（`0xA7`）等非 UTF-8 字节时需回退 ISO-8859-1 解码。
7. **Paper API 迁移**：Paper 官方旧下载 API `api.papermc.io/v2` 已下线（HTTP 410），相关 Paper 构建下载集成需使用新端点（插件市场走 Modrinth API，不受影响）。
8. **不含基岩版（BDS）与旧代理**：本插件面向 Java 版（TCP 25565），不支持基岩版 UDP 19132（无 RCON）；代理端推荐 Velocity（Waterfall 已 EOL）。

## 相关链接

- [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager) —— 宿主平台
- [GamePlatform Plugin SDK 1.0.0](https://central.sonatype.com/artifact/io.github.hakigithub/gpm-plugin/1.0.0) —— Maven Central 上的插件 SDK
- [插件登记表](https://github.com/hakiGithub/game_platform_manager/blob/main/docs/plugins.md) —— 各插件仓库与通信路线索引
- [itzg/docker-minecraft-server](https://github.com/itzg/docker-minecraft-server) —— 部署模板使用的服务端镜像
- [Modrinth API](https://docs.modrinth.com/) —— 插件/模组搜索与下载数据源
- [Minecraft 调研笔记](https://github.com/hakiGithub/game_platform_manager/blob/main/.scratch/plugin-research-2026-12/04-minecraft.md)

## 贡献

欢迎提交 Issue 或 Pull Request。提交前请确保：

- `mvn -B clean test` 全部通过；
- 修改菜单或路由时，`getMenus()`、`frontend/src/router/index.ts` 与后端 API 路径保持严格一致；
- 涉及 RCON 协议或存档/配置写入的改动，补充对应的单元测试。

## 许可证

本仓库暂未附带 `LICENSE` 文件，默认保留所有权利。
