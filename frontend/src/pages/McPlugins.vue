<template>
  <div class="mc-page">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      show-icon
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      style="margin-bottom: 12px"
    />

    <McPageHeader title="插件与模组" description="Bukkit/Paper 插件与 Fabric/Forge 模组的安装与启停">
      <template #actions>
        <el-select v-model="kind" size="small" style="width: 120px" @change="refresh">
          <el-option label="插件 (plugins/)" value="plugin" />
          <el-option label="模组 (mods/)" value="mod" />
        </el-select>
        <el-button size="small" type="primary" @click="openSearch">从 Modrinth 安装</el-button>
        <el-upload :show-file-list="false" :before-upload="onUpload" accept=".jar">
          <el-button size="small">上传 jar 安装</el-button>
        </el-upload>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
      </template>
    </McPageHeader>

    <el-alert
      type="warning"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
      title="安装 / 删除 / 启停均需重启服务器后生效。服务端运行时 jar 可能被 JVM 锁定，删除操作请先停服。"
    />

    <!-- 已安装列表 -->
    <el-card shadow="never" class="mb">
      <template #header>
        <div class="card-header">
          <span>已安装（{{ plugins.length }}）</span>
          <span class="section-kicker">{{ kind === 'plugin' ? 'PLUGINS' : 'MODS' }}</span>
        </div>
      </template>

      <el-table :data="plugins" size="small" stripe v-loading="loading" empty-text="尚未安装任何插件/模组">
        <el-table-column label="名称" min-width="180">
          <template #default="{ row }">
            <div class="name-cell">
              <span class="pname">{{ row.name || row.fileName }}</span>
              <el-tag v-if="row.loadType && row.loadType !== 'unknown'" size="small" type="info" effect="plain">
                {{ row.loadType }}
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="版本" width="110">
          <template #default="{ row }"><span class="mono">{{ row.version || '—' }}</span></template>
        </el-table-column>
        <el-table-column label="作者" width="120" show-overflow-tooltip>
          <template #default="{ row }">{{ row.author || '—' }}</template>
        </el-table-column>
        <el-table-column label="文件" min-width="180" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono">{{ row.fileName }}</span></template>
        </el-table-column>
        <el-table-column label="描述" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">{{ row.description || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
              {{ row.enabled ? '已启用' : '已停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.enabled" size="small" @click="onToggle(as<InstalledPlugin>(row), false)">停用</el-button>
            <el-button v-else size="small" type="success" plain @click="onToggle(as<InstalledPlugin>(row), true)">启用</el-button>
            <el-button size="small" type="danger" plain @click="onDelete(as<InstalledPlugin>(row))">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 已加载插件（RCON plugins） -->
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>服务端已加载</span>
          <el-button size="small" link type="primary" :loading="loadingLoaded" @click="loadLoaded">
            查询 RCON plugins
          </el-button>
        </div>
      </template>
      <el-alert
        v-if="loadedError"
        type="info"
        :closable="false"
        show-icon
        :title="loadedError"
      />
      <div v-else class="loaded-list">
        <el-tag v-for="name in loadedNames" :key="name" size="small" effect="plain" class="loaded-tag">
          {{ name }}
        </el-tag>
        <span v-if="!loadedNames.length && loadedRaw === null" class="hint">尚未查询</span>
        <span v-if="loadedNames.length === 0 && loadedRaw !== null" class="hint">服务端未加载任何插件</span>
      </div>
      <pre v-if="loadedRaw" class="raw-output">{{ loadedRaw }}</pre>
    </el-card>

    <!-- Modrinth 搜索弹窗 -->
    <el-dialog v-model="searchDialog" title="从 Modrinth 安装" width="820px" append-to-body>
      <div class="search-bar">
        <el-input
          v-model="searchQuery"
          placeholder="搜索插件或模组，例如 EssentialsX / lithium / worldedit"
          clearable
          @keyup.enter="doSearch"
        >
          <template #append>
            <el-button :loading="searching" @click="doSearch">搜索</el-button>
          </template>
        </el-input>
      </div>
      <div class="search-filters">
        <el-select v-model="searchLoader" size="small" style="width: 140px" @change="doSearch">
          <el-option label="自动（全部）" value="" />
          <el-option v-for="l in LOADERS" :key="l" :label="l" :value="l" />
        </el-select>
        <el-input v-model="searchGameVersion" size="small" placeholder="游戏版本，如 1.21.11" style="width: 180px" />
        <span class="hint">已自动过滤仅客户端（client_only）的项目</span>
      </div>

      <el-table :data="searchHits" size="small" v-loading="searching" max-height="420" empty-text="输入关键字后搜索">
        <el-table-column label="项目" min-width="260">
          <template #default="{ row }">
            <div class="hit-cell">
              <img v-if="row.iconUrl" :src="row.iconUrl" class="hit-icon" alt="" loading="lazy" />
              <div class="hit-meta">
                <div class="hit-title">{{ row.title }}</div>
                <div class="hit-desc">{{ row.description }}</div>
                <div class="hit-sub">
                  <span>{{ row.author || '未知作者' }}</span>
                  <span>· {{ formatCount(row.downloads) }} 下载</span>
                  <span v-if="row.projectType">· {{ row.projectType }}</span>
                </div>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="primary" :loading="installing === row.slug" @click="onInstall(as<ModrinthHit>(row))">
              安装
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager" v-if="totalHits > searchLimit">
        <el-pagination
          layout="prev, pager, next"
          :total="totalHits"
          :page-size="searchLimit"
          :current-page="page"
          small
          @current-change="onPageChange"
        />
      </div>

      <template #footer>
        <el-button @click="searchDialog = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getInstalledPlugins,
  searchModrinth,
  installPlugin,
  installPluginFromUpload,
  enablePlugin,
  disablePlugin,
  deletePlugin,
  getLoadedPlugins,
  type InstalledPlugin,
  type ModrinthHit
} from '@/api/mc'
import { useInstanceId, errMsg } from '@/composables/useInstance'
import { as } from '@/utils/types'

const instanceId = useInstanceId()

const kind = ref<'plugin' | 'mod'>('plugin')
const plugins = ref<InstalledPlugin[]>([])
const loading = ref(false)

const loadedNames = ref<string[]>([])
const loadedRaw = ref<string | null>(null)
const loadedError = ref('')
const loadingLoaded = ref(false)

const searchDialog = ref(false)
const searchQuery = ref('')
const searchLoader = ref('')
const searchGameVersion = ref('')
const searchHits = ref<ModrinthHit[]>([])
const searching = ref(false)
const installing = ref('')
const page = ref(1)
const searchLimit = 20
const totalHits = ref(0)

const LOADERS = ['paper', 'spigot', 'bukkit', 'fabric', 'forge', 'neoforge', 'quilt']

function formatCount(n?: number): string {
  if (!n) return '0'
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`
  return String(n)
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    plugins.value = (await getInstalledPlugins(instanceId.value, kind.value)) ?? []
  } catch (e) {
    ElMessage.error(`加载列表失败：${errMsg(e)}`)
  } finally {
    loading.value = false
  }
}

async function loadLoaded(): Promise<void> {
  if (!instanceId.value) return
  loadingLoaded.value = true
  loadedError.value = ''
  try {
    const result = await getLoadedPlugins(instanceId.value)
    loadedNames.value = result?.names ?? []
    loadedRaw.value = result?.raw ?? ''
    if (result?.error) loadedError.value = result.error
  } catch (e) {
    loadedError.value = `查询失败：${errMsg(e)}（服务端可能未运行或 RCON 未连接）`
    loadedNames.value = []
  } finally {
    loadingLoaded.value = false
  }
}

function openSearch(): void {
  searchDialog.value = true
  if (!searchQuery.value) searchQuery.value = ''
}

async function doSearch(): Promise<void> {
  if (!instanceId.value) return
  if (!searchQuery.value.trim()) {
    ElMessage.warning('请输入搜索关键字')
    return
  }
  searching.value = true
  try {
    const result = await searchModrinth({
      query: searchQuery.value.trim(),
      gameVersion: searchGameVersion.value || undefined,
      loader: searchLoader.value || undefined,
      limit: searchLimit,
      offset: (page.value - 1) * searchLimit,
      projectType: kind.value === 'plugin' ? 'plugin' : 'mod'
    })
    searchHits.value = result?.hits ?? []
    totalHits.value = result?.totalHits ?? 0
  } catch (e) {
    ElMessage.error(`搜索失败：${errMsg(e)}`)
    searchHits.value = []
  } finally {
    searching.value = false
  }
}

function onPageChange(p: number): void {
  page.value = p
  void doSearch()
}

async function onInstall(hit: ModrinthHit): Promise<void> {
  if (!instanceId.value) return
  const ok = await ElMessageBox.confirm(
    `即将安装「${hit.title}」到服务器。\n\n安装后需要重启服务器才能生效，请确认该插件/模组与当前服务端版本（${searchGameVersion.value || '自动匹配'}）兼容。`,
    '安装确认',
    { type: 'warning', confirmButtonText: '安装', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return

  installing.value = hit.slug
  try {
    await installPlugin(instanceId.value, {
      projectId: hit.projectId,
      slug: hit.slug
    })
    ElMessage.success(`「${hit.title}」安装完成，重启服务器后生效`)
    await refresh()
  } catch (e) {
    ElMessage.error(`安装失败：${errMsg(e)}`)
  } finally {
    installing.value = ''
  }
}

async function onUpload(file: File): Promise<boolean> {
  if (!instanceId.value) return false
  try {
    const result = await installPluginFromUpload(instanceId.value, file)
    ElMessage.success(`「${result?.name ?? file.name}」上传安装完成，重启服务器后生效`)
    await refresh()
  } catch (e) {
    ElMessage.error(`上传安装失败：${errMsg(e)}`)
  }
  return false
}

async function onToggle(row: InstalledPlugin, enabled: boolean): Promise<void> {
  if (!instanceId.value) return
  const ok = await ElMessageBox.confirm(
    enabled
      ? `确认启用「${row.name || row.fileName}」？重启服务器后生效。`
      : `确认停用「${row.name || row.fileName}」？重启服务器后生效。\n\n停用通过重命名 jar 为 .disabled 实现（Bukkit 只加载 *.jar，属行为约定而非官方特性）。`,
    enabled ? '启用确认' : '停用确认',
    { type: 'warning', confirmButtonText: enabled ? '启用' : '停用', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return

  try {
    if (enabled) await enablePlugin(instanceId.value, row.fileName)
    else await disablePlugin(instanceId.value, row.fileName)
    ElMessage.success(enabled ? '已启用（重启后生效）' : '已停用（重启后生效）')
    await refresh()
  } catch (e) {
    ElMessage.error(`操作失败：${errMsg(e)}`)
  }
}

async function onDelete(row: InstalledPlugin): Promise<void> {
  if (!instanceId.value) return
  const ok = await ElMessageBox.confirm(
    `确认删除「${row.name || row.fileName}」？\n\n该操作不可恢复；服务端运行中 jar 可能被 JVM 锁定，删除可能失败，建议先停服。`,
    '删除确认',
    { type: 'error', confirmButtonText: '确认删除', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return

  try {
    await deletePlugin(instanceId.value, row.fileName)
    ElMessage.success('已删除（重启后生效）')
    await refresh()
  } catch (e) {
    ElMessage.error(`删除失败：${errMsg(e)}`)
  }
}

watch(instanceId, () => void refresh(), { immediate: true })
</script>

<style scoped>
.mc-page {
  padding: var(--platform-content-padding);
}

.mb {
  margin-bottom: 12px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.name-cell {
  display: flex;
  align-items: center;
  gap: 7px;
}

.pname {
  font-weight: 500;
}

.mono {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
}

.loaded-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.loaded-tag {
  font-family: var(--el-font-family-mono);
}

.hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.raw-output {
  margin: 10px 0 0;
  padding: 10px 12px;
  background: var(--platform-surface-0);
  border: 1px solid var(--platform-line);
  border-radius: 5px;
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--el-text-color-regular);
  max-height: 180px;
  overflow-y: auto;
}

.search-bar {
  margin-bottom: 10px;
}

.search-filters {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.hit-cell {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}

.hit-icon {
  width: 40px;
  height: 40px;
  border-radius: 6px;
  object-fit: cover;
  flex-shrink: 0;
  background: var(--platform-surface-3);
}

.hit-title {
  font-weight: 600;
  font-size: 13px;
}

.hit-desc {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin-top: 2px;
}

.hit-sub {
  font-size: 11px;
  color: var(--el-text-color-placeholder);
  margin-top: 4px;
  display: flex;
  gap: 6px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
}
</style>
