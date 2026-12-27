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

    <McPageHeader title="概览" description="实时状态、性能指标与快捷操作入口">
      <template #actions>
        <el-tag :type="rconTag.type" size="small" effect="dark">
          <span class="status-dot" :class="rconTag.dot" />
          RCON {{ rconTag.text }}
        </el-tag>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
      </template>
    </McPageHeader>

    <!-- 指标卡片 -->
    <el-row :gutter="12">
      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">在线玩家</div>
          <div class="stat-value">
            {{ data.onlinePlayers ?? '—' }}
            <span class="stat-unit" v-if="data.maxPlayers">/ {{ data.maxPlayers }}</span>
          </div>
          <div class="stat-sub">
            <span v-if="data.onlinePlayers === null && data.onlinePlayersError" class="warn">
              解析失败：{{ data.onlinePlayersError }}
            </span>
            <span v-else-if="data.onlinePlayers === null" class="warn">未获取到玩家数据</span>
            <span v-else>{{ data.worldName ? `世界：${data.worldName}` : '实时统计' }}</span>
          </div>
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">TPS</div>
          <div class="stat-value" :class="tpsClass">
            {{ tpsText }}
          </div>
          <div class="stat-sub">
            <span v-if="data.tps?.error" class="warn">{{ data.tps.error }}</span>
            <span v-else-if="data.tps">1m / 5m / 15m</span>
            <span v-else>暂无数据（需 Paper/Spigot 的 tps 命令）</span>
          </div>
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">内存占用</div>
          <div class="stat-value">{{ memoryText }}</div>
          <el-progress
            v-if="memoryPercent !== null"
            :percentage="memoryPercent"
            :stroke-width="6"
            :show-text="false"
            :status="memoryPercent > 90 ? 'exception' : memoryPercent > 75 ? 'warning' : 'success'"
            style="margin-top: 8px"
          />
          <div class="stat-sub">
            <span v-if="data.memory?.error" class="warn">{{ data.memory.error }}</span>
            <span v-else>{{ memorySub }}</span>
          </div>
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="12" :md="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">服务器版本</div>
          <div class="stat-value version">{{ data.serverVersion || data.serverType || '—' }}</div>
          <div class="stat-sub">
            <el-tag v-if="data.serverSoftware" size="small" type="info" style="margin-right: 6px">
              {{ data.serverSoftware }}
            </el-tag>
            <span>{{ statusText }}</span>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="12" style="margin-top: 12px">
      <!-- 快捷操作 -->
      <el-col :xs="24" :md="14">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>快捷操作</span>
              <span class="section-kicker">QUICK ACTIONS</span>
            </div>
          </template>
          <div class="quick-grid">
            <el-button
              v-for="action in quickActions"
              :key="action.key"
              :type="action.type"
              :disabled="!instanceId || action.disabled"
              :loading="actionLoading === action.key"
              @click="runQuickAction(action)"
            >
              {{ action.label }}
            </el-button>
          </div>
          <div class="quick-tip">
            高危操作（停服 / 保存 / 备份）均带二次确认；备份期间会自动
            <code>save-off</code> → <code>save-all flush</code> → 打包 → <code>save-on</code>。
          </div>
        </el-card>
      </el-col>

      <!-- 世界概览 -->
      <el-col :xs="24" :md="10">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>世界概览</span>
              <el-button size="small" link type="primary" @click="go('/worlds')">世界管理 →</el-button>
            </div>
          </template>
          <el-table :data="worlds" size="small" empty-text="暂无世界数据">
            <el-table-column prop="name" label="世界" min-width="110" show-overflow-tooltip>
              <template #default="{ row }">
                <span>{{ row.name }}</span>
                <el-tag v-if="row.isCurrent" size="small" type="success" style="margin-left: 6px">
                  当前
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="difficulty" label="难度" width="80" />
            <el-table-column prop="weather" label="天气" width="80" />
            <el-table-column label="时间" width="110">
              <template #default="{ row }">{{ formatMinecraftTime(row.timeOfDay) }}</template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>

    <div class="meta-foot" v-if="data.lastUpdated">
      最后更新：{{ formatTime(data.lastUpdated) }} · 自动刷新 5s
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getDashboard,
  saveAll,
  backupWorld,
  setTime,
  type McDashboard,
  type McWorldSummary,
  type RconRuntimeParams
} from '@/api/mc'
import { useInstanceId, usePolling, formatTime, formatBytes, errMsg } from '@/composables/useInstance'

const instanceId = useInstanceId()
const router = useRouter()

const data = reactive<Partial<McDashboard>>({
  onlinePlayers: null,
  maxPlayers: null
})
const worlds = ref<McWorldSummary[]>([])
const loading = ref(false)
const actionLoading = ref('')

/** dev 模式把 RCON 参数透传给后端（Wujie 下由后端读 McConnectionConfig） */
const runtimeParams = computed<RconRuntimeParams | undefined>(() => {
  const props = window.$wujie?.props ?? {}
  const port = Number(props.rconPort)
  const pwd = props.rconPassword
  const host = props.rconHost
  const out: RconRuntimeParams = {}
  if (Number.isFinite(port) && port > 0) out.rconPort = port
  if (typeof pwd === 'string' && pwd) out.rconPassword = pwd
  if (typeof host === 'string' && host) out.rconHost = host
  return Object.keys(out).length ? out : undefined
})

const tpsText = computed(() => {
  const t = data.tps
  if (!t) return '—'
  const fmt = (v: number | null | undefined) => (v === null || v === undefined ? '—' : v.toFixed(1))
  return `${fmt(t.tps1m)} / ${fmt(t.tps5m)} / ${fmt(t.tps15m)}`
})

const tpsClass = computed(() => {
  const v = data.tps?.tps1m
  if (v === null || v === undefined) return ''
  if (v < 15) return 'danger'
  if (v < 19) return 'warn-text'
  return ''
})

const memoryPercent = computed(() => {
  const m = data.memory
  if (!m) return null
  if (m.usedPercent !== null && m.usedPercent !== undefined) {
    return Math.min(100, Math.max(0, Math.round(m.usedPercent)))
  }
  if (m.usedBytes !== null && m.usedBytes !== undefined && m.maxBytes) {
    return Math.min(100, Math.round((m.usedBytes / m.maxBytes) * 100))
  }
  return null
})

const memoryText = computed(() => {
  const m = data.memory
  if (!m) return '—'
  if (m.usedBytes === null || m.usedBytes === undefined) return '—'
  return formatBytes(m.usedBytes)
})

const memorySub = computed(() => {
  const m = data.memory
  if (!m) return '暂无数据'
  if (m.maxBytes) return `上限 ${formatBytes(m.maxBytes)}`
  return m.source ? `数据源：${m.source}` : '未获取到堆上限'
})

const rconTag = computed(() => {
  if (!instanceId.value) return { type: 'info' as const, dot: 'stopped', text: '未连接' }
  if (data.rconConnected === true) return { type: 'success' as const, dot: 'running', text: '已连接' }
  if (data.rconConnected === false)
    return { type: 'danger' as const, dot: 'error', text: '连接失败' }
  return { type: 'info' as const, dot: 'stopped', text: '未知' }
})

const statusText = computed(() => {
  if (data.runStatusDesc) return data.runStatusDesc
  if (data.runStatus) return data.runStatus
  return '—'
})

const quickActions = computed(() => [
  { key: 'console', label: '打开控制台', type: 'primary' as const, disabled: false },
  { key: 'save', label: '保存世界', type: 'default' as const, disabled: false },
  { key: 'backup', label: '立即备份', type: 'default' as const, disabled: false },
  { key: 'night', label: '切到夜晚', type: 'default' as const, disabled: false },
  { key: 'day', label: '切到白天', type: 'default' as const, disabled: false },
  { key: 'logs', label: '查看日志', type: 'default' as const, disabled: false }
])

function formatMinecraftTime(ticks?: number | null): string {
  if (ticks === null || ticks === undefined) return '—'
  // MC 一天 24000 tick，0 = 日出（06:00）
  const total = ((ticks % 24000) + 24000) % 24000
  const hours = Math.floor(total / 1000 + 6) % 24
  const minutes = Math.floor(((total % 1000) / 1000) * 60)
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}`
}

function go(path: string): void {
  void router.push(path)
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    const result = await getDashboard(instanceId.value, runtimeParams.value)
    Object.assign(data, result ?? {})
    if (Array.isArray(result?.worlds)) worlds.value = result.worlds
    data.lastUpdated = result?.lastUpdated ?? Date.now()
  } catch (e) {
    data.rconConnected = false
    data.rconError = errMsg(e)
  } finally {
    loading.value = false
  }
}

async function runQuickAction(action: { key: string }): Promise<void> {
  if (!instanceId.value) return
  actionLoading.value = action.key
  try {
    switch (action.key) {
      case 'console':
        go('/console')
        break
      case 'logs':
        go('/logs')
        break
      case 'save': {
        await ElMessageBox.confirm(
          '将执行 save-all flush 强制落盘。世界较大时可能造成短暂卡顿，确认继续？',
          '保存世界',
          { type: 'warning', confirmButtonText: '保存', cancelButtonText: '取消' }
        )
        await saveAll(instanceId.value, true)
        ElMessage.success('save-all flush 已下发')
        break
      }
      case 'backup': {
        await ElMessageBox.confirm(
          '将执行 save-off → save-all flush → 打包 → save-on 的完整备份流程（自动恢复自动保存）。确认立即备份？',
          '立即备份',
          { type: 'warning', confirmButtonText: '开始备份', cancelButtonText: '取消' }
        )
        await ElMessageBox.confirm(
          '备份可能持续数分钟，世界越大越久。执行期间请勿手动停服。',
          '备份进行中提示',
          { type: 'info', confirmButtonText: '继续', cancelButtonText: '取消' }
        )
        await backupWorld(instanceId.value)
        ElMessage.success('备份任务已提交，可在「备份」页查看进度')
        break
      }
      case 'night':
        await setTime(instanceId.value, 'night')
        ElMessage.success('已切换到夜晚')
        await refresh()
        break
      case 'day':
        await setTime(instanceId.value, 'day')
        ElMessage.success('已切换到白天')
        await refresh()
        break
    }
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(`操作失败：${errMsg(e)}`)
  } finally {
    actionLoading.value = ''
  }
}

watch(instanceId, () => void refresh(), { immediate: true })
usePolling(refresh, 5000)
</script>

<style scoped>
.mc-page {
  padding: var(--platform-content-padding);
}

.stat-card {
  margin-bottom: 12px;
}

.stat-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.stat-value {
  font-size: 26px;
  font-weight: 600;
  line-height: 1.2;
  margin: 8px 0 4px;
  font-variant-numeric: tabular-nums;
}

.stat-value.version {
  font-size: 18px;
  word-break: break-all;
}

.stat-value.danger {
  color: var(--el-color-danger);
}

.stat-value.warn-text {
  color: var(--el-color-warning);
}

.stat-unit {
  font-size: 14px;
  font-weight: 400;
  color: var(--el-text-color-secondary);
  margin-left: 4px;
}

.stat-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  min-height: 18px;
}

.stat-sub .warn {
  color: var(--el-color-warning);
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.quick-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.quick-tip {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--platform-line);
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.7;
}

.quick-tip code {
  font-family: var(--el-font-family-mono);
  padding: 1px 4px;
  border-radius: 3px;
  background: var(--platform-surface-0);
  color: var(--platform-cyan);
}

.meta-foot {
  margin-top: 12px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
</style>
