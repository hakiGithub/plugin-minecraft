/**
 * 我的世界插件 API：与后端 /api/plugin/minecraft 控制器一一对应（契约 §3）
 *
 * 路径风格与参考实现 plugin-7dtd 保持一致：实例维度资源统一挂在
 * /instances/{instanceId}/ 下，便于后端单点做实例归属校验。
 *
 * 运行时配置约定（dev 模式可用的兜底）：
 *   ?instanceId=1  -> 指定实例
 *   ?rconPort= / ?rconPassword= / ?rconHost= -> 只在 dev 模式透传给后端做 RCON 探测
 */
import api from './request'

export const API_PREFIX = '/api/plugin/minecraft'

/** 实例级运行时连接参数（dev 兜底；Wujie 环境由后端读 McConnectionConfig） */
export interface RconRuntimeParams {
  rconPort?: number
  rconPassword?: string
  rconHost?: string
}

// ============================== 概览 ==============================

export interface TpsSample {
  tps1m: number | null
  tps5m: number | null
  tps15m: number | null
  source?: string
  error?: string
}

export interface MemoryInfo {
  usedBytes: number | null
  maxBytes: number | null
  allocatedBytes?: number | null
  usedPercent?: number | null
  source?: string
  error?: string
}

export interface McDashboard {
  instanceId?: number
  instanceName?: string
  /** RUNNING / STOPPED / ...（宿主实例状态描述） */
  runStatus?: string
  runStatusDesc?: string
  /** 在线人数；解析失败时为 null（不是 0）——调研 §0.2 判断五 */
  onlinePlayers: number | null
  maxPlayers: number | null
  onlinePlayersError?: string | null
  /** 服务端版本，如 "Paper 1.21.11" / "26.4.1" */
  serverVersion?: string | null
  serverType?: string | null
  /** 服务端软件（paper / fabric / forge / vanilla ...） */
  serverSoftware?: string
  tps?: TpsSample | null
  memory?: MemoryInfo | null
  rconConnected?: boolean
  rconError?: string | null
  uptimeSeconds?: number | null
  worldName?: string | null
  /** 世界列表（dashboard 快捷展示用，可空） */
  worlds?: McWorldSummary[]
  lastUpdated?: number
}

export interface McWorldSummary {
  name: string
  difficulty?: string | null
  timeOfDay?: number | null
  weather?: string | null
  sizeBytes?: number | null
  isCurrent?: boolean
  seed?: string | null
  type?: string | null
}

export function getDashboard(instanceId: number, runtime?: RconRuntimeParams) {
  return api.get<McDashboard>(`/instances/${instanceId}/dashboard`, runtime as Record<string, any>)
}

export function getInfo() {
  return api.get<Record<string, any>>('/info')
}

// ============================== RCON 连接 ==============================

export interface ConnectionConfig {
  rconHost?: string
  rconPort?: number
  rconName?: string
  /** 敏感字段不回传（契约 §4） */
  hasRconPassword?: boolean
  queryPort?: number
  enableQuery?: boolean
  updatedAt?: number
}

export function getConnectionConfig(instanceId: number) {
  return api.get<ConnectionConfig>(`/instances/${instanceId}/connection-config`)
}

export function saveConnectionConfig(
  instanceId: number,
  data: {
    rconHost?: string
    rconPort?: number
    rconPassword?: string
    rconName?: string
    queryPort?: number
    enableQuery?: boolean
  }
) {
  return api.put<void>(`/instances/${instanceId}/connection-config`, data)
}

export function testConnection(instanceId: number, runtime?: RconRuntimeParams) {
  return api.post<{ ok: boolean; message?: string; latencyMs?: number }>(
    `/instances/${instanceId}/connection-config/test`,
    runtime ?? {}
  )
}

// ============================== 控制台 ==============================

export interface ConsoleEntry {
  timestamp: number
  command: string
  output: string
  error: boolean
  /** 后端若做了多包拼接，这里会标出 noTerminator 降级状态（契约 §6） */
  noTerminator?: boolean
  truncated?: boolean
}

/** 契约 §3 示例路径：/rcon/execute */
export function executeConsole(instanceId: number, command: string, runtime?: RconRuntimeParams) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/rcon/execute`, {
    command,
    ...(runtime ?? {})
  })
}

export function getConsoleHistory(instanceId: number, limit = 50) {
  return api.get<ConsoleEntry[]>(`/instances/${instanceId}/console/history`, { limit })
}

export function clearConsoleHistory(instanceId: number) {
  return api.delete<void>(`/instances/${instanceId}/console/history`)
}

// ============================== 玩家管理 ==============================

export interface OnlinePlayer {
  name: string
  uuid?: string | null
  level?: number | null
  gamemode?: string | null
  x?: number | null
  y?: number | null
  z?: number | null
  ping?: number | null
  /** 后端做过的增强字段（Query / 日志），可空 */
  ip?: string | null
  isOp?: boolean | null
  isWhitelisted?: boolean | null
  [key: string]: any
}

export interface PlayerListResult {
  /** rcon / query / log / unknown —— 解析失败时 online 为 null 而不是 0 */
  source: string
  onlineCount: number | null
  maxPlayers: number | null
  players: OnlinePlayer[]
  error?: string | null
}

/** 契约 §3 示例路径：/players/list */
export function getPlayers(instanceId: number, runtime?: RconRuntimeParams) {
  return api.get<PlayerListResult>(
    `/instances/${instanceId}/players/list`,
    runtime as Record<string, any>
  )
}

export function kickPlayer(instanceId: number, playerName: string, reason?: string) {
  return api.post<ConsoleEntry>(
    `/instances/${instanceId}/players/${encodeURIComponent(playerName)}/kick`,
    { reason: reason || undefined }
  )
}

export interface BanRecord {
  id?: string
  name?: string
  playerName?: string
  uuid?: string | null
  reason?: string
  /** 0 或 null 表示永久 */
  minutes?: number | null
  source?: string
  created?: string | null
  expires?: string | null
  status?: string
  spec?: Record<string, any>
}

export function banPlayer(
  instanceId: number,
  data: { playerName: string; reason?: string; minutes?: number | null }
) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/players/ban`, data)
}

export function unbanPlayer(instanceId: number, playerName: string) {
  return api.post<ConsoleEntry>(
    `/instances/${instanceId}/players/${encodeURIComponent(playerName)}/pardon`,
    {}
  )
}

export function getBans(instanceId: number) {
  return api.get<BanRecord[]>(`/instances/${instanceId}/players/bans`)
}

export function opPlayer(instanceId: number, playerName: string, level?: number) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/players/${encodeURIComponent(playerName)}/op`, {
    level
  })
}

export function deopPlayer(instanceId: number, playerName: string) {
  return api.post<ConsoleEntry>(
    `/instances/${instanceId}/players/${encodeURIComponent(playerName)}/deop`,
    {}
  )
}

export interface WhitelistEntry {
  id?: string
  name: string
  uuid?: string | null
  addedAt?: number | null
  note?: string
  spec?: Record<string, any>
}

export interface WhitelistState {
  enabled: boolean | null
  entries: WhitelistEntry[]
  error?: string | null
}

export function getWhitelist(instanceId: number) {
  return api.get<WhitelistState>(`/instances/${instanceId}/players/whitelist`)
}

export function addWhitelist(instanceId: number, playerName: string) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/players/whitelist`, { playerName })
}

export function removeWhitelist(instanceId: number, playerName: string) {
  return api.delete<ConsoleEntry>(
    `/instances/${instanceId}/players/whitelist/${encodeURIComponent(playerName)}`
  )
}

/** 白名单开关：whitelist on / off（只改内存，重启后看 server.properties） */
export function setWhitelistEnabled(instanceId: number, enabled: boolean) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/players/whitelist/toggle`, { enabled })
}

// ============================== 世界管理 ==============================

export interface McWorld {
  name: string
  difficulty?: string | null
  timeOfDay?: number | null
  /** clear / rain / thunder */
  weather?: string | null
  sizeBytes?: number | null
  isCurrent?: boolean
  seed?: string | null
  type?: string | null
  lastModified?: number | null
  gamerules?: Record<string, string> | null
}

export function getWorlds(instanceId: number) {
  return api.get<McWorld[]>(`/instances/${instanceId}/worlds`)
}

export function setDifficulty(instanceId: number, difficulty: string) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/worlds/difficulty`, { difficulty })
}

export function setTime(instanceId: number, time: string | number) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/worlds/time`, { time })
}

export function setWeather(instanceId: number, weather: string, durationSeconds?: number) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/worlds/weather`, {
    weather,
    durationSeconds
  })
}

export function setGameRule(instanceId: number, rule: string, value: string) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/worlds/gamerule`, { rule, value })
}

export function saveAll(instanceId: number, flush = true) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/worlds/save-all`, { flush })
}

/** 备份当前世界（后端内部走 save-off → save-all flush → 打包 → save-on，try/finally 保证 save-on） */
export function backupWorld(instanceId: number, worldName?: string) {
  return api.post<BackupEntry>(`/instances/${instanceId}/worlds/backup`, { worldName })
}

// ============================== 插件与模组 ==============================

export interface InstalledPlugin {
  /** 文件名，如 EssentialsX-2.20.1.jar */
  fileName: string
  /** 元数据里的名字（plugin.yml name / fabric.mod.json id） */
  name: string
  version?: string | null
  author?: string | null
  description?: string | null
  /** bukkit / paper / fabric / forge / neoforge / unknown */
  loadType?: string
  enabled: boolean
  /** 被重命名为 .disabled 的停用态 */
  disabledBySuffix?: boolean
  dependencies?: string[]
  apiVersion?: string | null
}

export function getInstalledPlugins(instanceId: number, kind?: 'plugin' | 'mod') {
  return api.get<InstalledPlugin[]>(`/instances/${instanceId}/plugins`, { kind })
}

/** Modrinth 搜索（后端代理，需带 User-Agent，调研 §6.1） */
export interface ModrinthHit {
  projectId: string
  slug: string
  title: string
  description: string
  author?: string
  downloads?: number
  follows?: number
  iconUrl?: string | null
  versions?: string[]
  /** 关键：client_only 的 mod 装到服务端没用，后端应已过滤 */
  environment?: string
  projectType?: string
}

export interface ModrinthSearchResult {
  hits: ModrinthHit[]
  totalHits: number
  offset: number
  limit: number
}

export function searchModrinth(params: {
  query: string
  gameVersion?: string
  loader?: string
  limit?: number
  offset?: number
  projectType?: 'mod' | 'plugin' | 'datapack'
}) {
  return api.get<ModrinthSearchResult>('/plugins/search', params as Record<string, any>)
}

export interface ModrinthVersion {
  id: string
  projectId: string
  name: string
  versionNumber: string
  versionType: string
  gameVersions: string[]
  loaders: string[]
  downloads?: number
  fileName?: string
  fileSize?: number
  downloadUrl?: string
  publishedAt?: string | null
}

export function listModrinthVersions(slugOrId: string, gameVersion?: string, loader?: string) {
  return api.get<ModrinthVersion[]>(
    `/plugins/versions/${encodeURIComponent(slugOrId)}`,
    { gameVersion, loader }
  )
}

/** 契约 §3 示例路径：/plugins/install */
export function installPlugin(
  instanceId: number,
  data: { projectId?: string; versionId?: string; slug?: string; downloadUrl?: string }
) {
  return api.post<InstalledPlugin>(`/instances/${instanceId}/plugins/install`, data)
}

export function installPluginFromUpload(instanceId: number, file: File) {
  return api.upload<InstalledPlugin>(`/instances/${instanceId}/plugins/install-upload`, file)
}

export function enablePlugin(instanceId: number, fileName: string) {
  return api.post<void>(
    `/instances/${instanceId}/plugins/${encodeURIComponent(fileName)}/enable`,
    {}
  )
}

export function disablePlugin(instanceId: number, fileName: string) {
  return api.post<void>(
    `/instances/${instanceId}/plugins/${encodeURIComponent(fileName)}/disable`,
    {}
  )
}

export function deletePlugin(instanceId: number, fileName: string) {
  return api.delete<void>(`/instances/${instanceId}/plugins/${encodeURIComponent(fileName)}`)
}

/** 已加载插件（RCON `plugins` 命令输出） */
export function getLoadedPlugins(instanceId: number) {
  return api.get<{ raw: string; names: string[]; error?: string | null }>(
    `/instances/${instanceId}/plugins/loaded`
  )
}

// ============================== 服务器配置 ==============================

export interface ServerPropertyDef {
  key: string
  value: string
  defaultValue?: string | null
  /** 需重启才生效（server.properties 只在启动时读一次，调研 §4.3 坑 3） */
  requiresRestart: boolean
  /** 高危键（online-mode 等），后端另可用 highRiskKeys 全局声明 */
  highRisk?: boolean
  description?: string
  group?: string
  /** 可选值枚举 */
  options?: string[] | null
}

export interface ServerPropertiesState {
  path?: string
  properties: ServerPropertyDef[] | Record<string, string>
  /** 后端声明的需重启生效键集合（契约要求显式标出） */
  restartRequiredKeys?: string[]
  highRiskKeys?: string[]
  /** 是否有未生效的改动（写入文件但服务端未重启） */
  pendingRestart?: boolean
  lastModified?: number | null
  /** 服务端启动时会把文件重写（注释丢弃），提示用 */
  warning?: string
}

export function getServerProperties(instanceId: number) {
  return api.get<ServerPropertiesState>(`/instances/${instanceId}/settings/server-properties`)
}

/**
 * 保存 server.properties。
 * 后端负责 Properties 转义（`:` `=` `\` `#` `!` 与开头空格），前端只管原值。
 */
export function saveServerProperties(
  instanceId: number,
  changes: Record<string, string>,
  options?: { confirmHighRisk?: boolean }
) {
  return api.put<{ requiresRestart: boolean; changedKeys: string[] }>(
    `/instances/${instanceId}/settings/server-properties`,
    { changes, ...(options ?? {}) }
  )
}

// ============================== 日志 ==============================

export interface LogResult {
  lines: number
  content: string[]
  source?: string
  totalLines?: number
  /** tail 游标，用于增量拉取 */
  cursor?: string | null
  truncated?: boolean
  error?: string | null
}

export function getLogs(
  instanceId: number,
  params?: { lines?: number; keyword?: string; level?: string; cursor?: string; source?: string }
) {
  return api.get<LogResult>(`/instances/${instanceId}/logs`, params as Record<string, any>)
}

export interface CrashReport {
  fileName: string
  timestamp?: number | null
  description?: string | null
  content?: string
}

export function getCrashReports(instanceId: number) {
  return api.get<CrashReport[]>(`/instances/${instanceId}/logs/crash-reports`)
}

export function getCrashReport(instanceId: number, fileName: string) {
  return api.get<CrashReport>(
    `/instances/${instanceId}/logs/crash-reports/${encodeURIComponent(fileName)}`
  )
}

// ============================== 备份 ==============================

export interface BackupEntry {
  id?: string
  name: string
  fileName?: string
  sizeBytes?: number | null
  createdAt?: number | null
  worldName?: string | null
  /** pending / running / success / failed */
  status?: string
  message?: string | null
  createdBy?: string | null
  /** 打包包含的路径（world / plugins / config） */
  includes?: string[]
}

export function getBackups(instanceId: number) {
  return api.get<BackupEntry[]>(`/instances/${instanceId}/backups`)
}

export function createBackup(
  instanceId: number,
  data?: { name?: string; includes?: string[]; stopServer?: boolean }
) {
  return api.post<BackupEntry>(`/instances/${instanceId}/backups`, data ?? {})
}

export function restoreBackup(instanceId: number, backupId: string) {
  return api.post<BackupEntry>(
    `/instances/${instanceId}/backups/${encodeURIComponent(backupId)}/restore`,
    {}
  )
}

export function deleteBackup(instanceId: number, backupId: string) {
  return api.delete<void>(`/instances/${instanceId}/backups/${encodeURIComponent(backupId)}`)
}

export function downloadBackupUrl(instanceId: number, backupId: string): string {
  return `${API_PREFIX}/instances/${instanceId}/backups/${encodeURIComponent(backupId)}/download`
}

// ============================== 定时任务 ==============================

export interface ScheduleTask {
  id?: string
  name: string
  /** cron 表达式（5 或 6 段，后端约定为准） */
  cron: string
  /** restart / broadcast / backup / command / save */
  type: string
  enabled: boolean
  /** 定时重启前广播警告的秒数序列，如 [300,60,30,10,5] */
  warnSeconds?: number[]
  command?: string | null
  message?: string | null
  lastRunAt?: number | null
  nextRunAt?: number | null
  lastResult?: string | null
  createdBy?: string | null
}

export function getSchedules(instanceId: number) {
  return api.get<ScheduleTask[]>(`/instances/${instanceId}/schedules`)
}

export function createSchedule(instanceId: number, data: Partial<ScheduleTask>) {
  return api.post<ScheduleTask>(`/instances/${instanceId}/schedules`, data)
}

export function updateSchedule(instanceId: number, taskId: string, data: Partial<ScheduleTask>) {
  return api.put<ScheduleTask>(
    `/instances/${instanceId}/schedules/${encodeURIComponent(taskId)}`,
    data
  )
}

export function deleteSchedule(instanceId: number, taskId: string) {
  return api.delete<void>(`/instances/${instanceId}/schedules/${encodeURIComponent(taskId)}`)
}

export function setScheduleEnabled(instanceId: number, taskId: string, enabled: boolean) {
  return api.post<ScheduleTask>(
    `/instances/${instanceId}/schedules/${encodeURIComponent(taskId)}/toggle`,
    { enabled }
  )
}

export function runScheduleNow(instanceId: number, taskId: string) {
  return api.post<ScheduleTask>(
    `/instances/${instanceId}/schedules/${encodeURIComponent(taskId)}/run`,
    {}
  )
}

export const mcApi = {
  // 概览
  getDashboard,
  getInfo,
  // 连接
  getConnectionConfig,
  saveConnectionConfig,
  testConnection,
  // 控制台
  executeConsole,
  getConsoleHistory,
  clearConsoleHistory,
  // 玩家
  getPlayers,
  kickPlayer,
  banPlayer,
  unbanPlayer,
  getBans,
  opPlayer,
  deopPlayer,
  getWhitelist,
  addWhitelist,
  removeWhitelist,
  setWhitelistEnabled,
  // 世界
  getWorlds,
  setDifficulty,
  setTime,
  setWeather,
  setGameRule,
  saveAll,
  backupWorld,
  // 插件与模组
  getInstalledPlugins,
  searchModrinth,
  listModrinthVersions,
  installPlugin,
  installPluginFromUpload,
  enablePlugin,
  disablePlugin,
  deletePlugin,
  getLoadedPlugins,
  // 配置
  getServerProperties,
  saveServerProperties,
  // 日志
  getLogs,
  getCrashReports,
  getCrashReport,
  // 备份
  getBackups,
  createBackup,
  restoreBackup,
  deleteBackup,
  // 定时任务
  getSchedules,
  createSchedule,
  updateSchedule,
  deleteSchedule,
  setScheduleEnabled,
  runScheduleNow
}

export default mcApi
