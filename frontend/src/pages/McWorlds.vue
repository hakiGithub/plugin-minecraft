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

    <McPageHeader title="世界管理" description="世界列表、运行时世界参数切换与当前世界备份">
      <template #actions>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
        <el-button size="small" type="default" @click="onSaveAll">save-all flush</el-button>
        <el-button size="small" type="primary" :loading="backingUp" @click="onBackupCurrent">
          备份当前世界
        </el-button>
      </template>
    </McPageHeader>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="难度 / 时间 / 天气走 RCON 命令，立即生效但不会写回 server.properties；重启后会回到配置文件中的值"
      style="margin-bottom: 12px"
    />

    <!-- 世界列表 -->
    <el-card shadow="never" class="mb">
      <template #header>
        <div class="card-header">
          <span>世界列表</span>
          <span class="section-kicker">WORLDS</span>
        </div>
      </template>
      <el-table :data="worlds" size="small" stripe v-loading="loading" empty-text="暂无世界数据">
        <el-table-column label="世界名" min-width="150">
          <template #default="{ row }">
            <span class="world-name">{{ row.name }}</span>
            <el-tag v-if="row.isCurrent" size="small" type="success" style="margin-left: 8px">当前</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="130">
          <template #default="{ row }">{{ row.type || '—' }}</template>
        </el-table-column>
        <el-table-column label="难度" width="100">
          <template #default="{ row }">
            <el-tag :type="difficultyTag(row.difficulty)" size="small" effect="plain">
              {{ difficultyLabel(row.difficulty) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="游戏内时间" width="120">
          <template #default="{ row }">{{ formatMinecraftTime(row.timeOfDay) }}</template>
        </el-table-column>
        <el-table-column label="天气" width="100">
          <template #default="{ row }">
            <span class="weather" :data-weather="row.weather">
              {{ weatherLabel(row.weather) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="大小" width="110">
          <template #default="{ row }">{{ formatBytes(row.sizeBytes) }}</template>
        </el-table-column>
        <el-table-column label="种子" min-width="160" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="mono">{{ row.seed || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="primary" plain @click="onBackupWorld(as<McWorld>(row))">备份</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-row :gutter="12">
      <!-- 难度 -->
      <el-col :xs="24" :md="8">
        <el-card shadow="never" class="mb">
          <template #header>
            <div class="card-header"><span>难度</span><span class="section-kicker">DIFFICULTY</span></div>
          </template>
          <el-radio-group v-model="pendingDifficulty" :disabled="!instanceId" class="stack">
            <el-radio-button v-for="d in DIFFICULTIES" :key="d.value" :value="d.value">
              {{ d.label }}
            </el-radio-button>
          </el-radio-group>
          <el-button
            type="primary"
            size="small"
            style="margin-top: 12px"
            :disabled="!instanceId || pendingDifficulty === currentDifficulty"
            :loading="applying === 'difficulty'"
            @click="onApplyDifficulty"
          >
            应用难度
          </el-button>
        </el-card>
      </el-col>

      <!-- 时间 -->
      <el-col :xs="24" :md="8">
        <el-card shadow="never" class="mb">
          <template #header>
            <div class="card-header"><span>时间</span><span class="section-kicker">TIME</span></div>
          </template>
          <div class="btn-grid">
            <el-button
              v-for="t in TIMES"
              :key="t.value"
              size="small"
              :disabled="!instanceId"
              :loading="applying === `time-${t.value}`"
              @click="onSetTime(t.value)"
            >
              {{ t.label }}
            </el-button>
          </div>
          <div class="set-row">
            <el-input-number v-model="customTicks" :min="0" :max="23999" size="small" style="width: 130px" />
            <el-button size="small" :disabled="!instanceId" :loading="applying === 'time-ticks'" @click="onSetTicks">
              设为 tick
            </el-button>
          </div>
          <div class="hint">当前：{{ formatMinecraftTime(currentWorld?.timeOfDay) }}</div>
        </el-card>
      </el-col>

      <!-- 天气 -->
      <el-col :xs="24" :md="8">
        <el-card shadow="never" class="mb">
          <template #header>
            <div class="card-header"><span>天气</span><span class="section-kicker">WEATHER</span></div>
          </template>
          <div class="btn-grid">
            <el-button
              v-for="w in WEATHERS"
              :key="w.value"
              size="small"
              :type="w.value === 'thunder' ? 'warning' : 'default'"
              :disabled="!instanceId"
              :loading="applying === `weather-${w.value}`"
              @click="onSetWeather(w.value)"
            >
              {{ w.label }}
            </el-button>
          </div>
          <div class="set-row">
            <el-input-number v-model="weatherDuration" :min="0" :step="60" size="small" style="width: 130px" />
            <span class="hint-inline">持续秒数（0 = 默认）</span>
          </div>
          <div class="hint">当前：{{ weatherLabel(currentWorld?.weather) }}</div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 最近一次命令输出 -->
    <el-card v-if="lastOutput" shadow="never">
      <template #header>
        <div class="card-header">
          <span>最近命令输出</span>
          <el-button size="small" link type="primary" @click="lastOutput = ''">清除</el-button>
        </div>
      </template>
      <pre class="cmd-output">{{ lastOutput }}</pre>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { as } from '@/utils/types'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getWorlds,
  setDifficulty,
  setTime,
  setWeather,
  saveAll,
  backupWorld,
  type McWorld,
  type ConsoleEntry
} from '@/api/mc'
import { useInstanceId, formatBytes, errMsg } from '@/composables/useInstance'

const instanceId = useInstanceId()

const worlds = ref<McWorld[]>([])
const loading = ref(false)
const applying = ref('')
const backingUp = ref(false)
const lastOutput = ref('')

const pendingDifficulty = ref('normal')
const customTicks = ref(6000)
const weatherDuration = ref(0)

const DIFFICULTIES = [
  { value: 'peaceful', label: '和平' },
  { value: 'easy', label: '简单' },
  { value: 'normal', label: '普通' },
  { value: 'hard', label: '困难' }
]

const TIMES = [
  { value: 'day', label: '白天' },
  { value: 'noon', label: '正午' },
  { value: 'night', label: '夜晚' },
  { value: 'midnight', label: '午夜' }
]

const WEATHERS = [
  { value: 'clear', label: '晴朗' },
  { value: 'rain', label: '下雨' },
  { value: 'thunder', label: '雷暴' }
]

const currentWorld = computed(() => worlds.value.find((w) => w.isCurrent) ?? worlds.value[0] ?? null)
const currentDifficulty = computed(() => currentWorld.value?.difficulty ?? 'normal')

function difficultyLabel(value?: string | null): string {
  return DIFFICULTIES.find((d) => d.value === value)?.label ?? value ?? '—'
}

function difficultyTag(value?: string | null): 'info' | 'success' | 'warning' | 'danger' {
  switch (value) {
    case 'peaceful':
      return 'info'
    case 'easy':
      return 'success'
    case 'normal':
      return 'info'
    case 'hard':
      return 'danger'
    default:
      return 'info'
  }
}

function weatherLabel(value?: string | null): string {
  return WEATHERS.find((w) => w.value === value)?.label ?? value ?? '—'
}

function formatMinecraftTime(ticks?: number | null): string {
  if (ticks === null || ticks === undefined) return '—'
  const total = ((ticks % 24000) + 24000) % 24000
  const hours = Math.floor(total / 1000 + 6) % 24
  const minutes = Math.floor(((total % 1000) / 1000) * 60)
  return `${String(hours).padStart(2, '0')}:${String(minutes).padStart(2, '0')}`
}

function reportOutput(entry: ConsoleEntry | undefined): void {
  if (!entry) return
  lastOutput.value = `> ${entry.command}\n${entry.output || '(无输出)'}`
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    worlds.value = (await getWorlds(instanceId.value)) ?? []
    if (currentWorld.value?.difficulty) {
      pendingDifficulty.value = currentWorld.value.difficulty
    }
  } catch (e) {
    ElMessage.error(`加载世界列表失败：${errMsg(e)}`)
  } finally {
    loading.value = false
  }
}

async function onApplyDifficulty(): Promise<void> {
  if (!instanceId.value) return
  applying.value = 'difficulty'
  try {
    const entry = await setDifficulty(instanceId.value, pendingDifficulty.value)
    reportOutput(entry)
    ElMessage.success(`难度已切换为 ${difficultyLabel(pendingDifficulty.value)}`)
    await refresh()
  } catch (e) {
    ElMessage.error(`切换难度失败：${errMsg(e)}`)
  } finally {
    applying.value = ''
  }
}

async function onSetTime(value: string | number): Promise<void> {
  if (!instanceId.value) return
  const key = typeof value === 'number' ? 'time-ticks' : `time-${value}`
  applying.value = key
  try {
    const entry = await setTime(instanceId.value, value)
    reportOutput(entry)
    ElMessage.success('时间已设置')
    await refresh()
  } catch (e) {
    ElMessage.error(`设置时间失败：${errMsg(e)}`)
  } finally {
    applying.value = ''
  }
}

async function onSetTicks(): Promise<void> {
  await onSetTime(customTicks.value)
}

async function onSetWeather(value: string): Promise<void> {
  if (!instanceId.value) return
  applying.value = `weather-${value}`
  try {
    const entry = await setWeather(instanceId.value, value, weatherDuration.value || undefined)
    reportOutput(entry)
    ElMessage.success(`天气已切换为 ${weatherLabel(value)}`)
    await refresh()
  } catch (e) {
    ElMessage.error(`切换天气失败：${errMsg(e)}`)
  } finally {
    applying.value = ''
  }
}

async function onSaveAll(): Promise<void> {
  if (!instanceId.value) return
  try {
    await ElMessageBox.confirm(
      '将执行 save-all flush 强制把所有区块落盘。世界较大时可能造成短暂卡顿，确认继续？',
      '保存世界',
      { type: 'warning', confirmButtonText: '保存', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    const entry = await saveAll(instanceId.value, true)
    reportOutput(entry)
    ElMessage.success('save-all flush 已下发')
  } catch (e) {
    ElMessage.error(`保存失败：${errMsg(e)}`)
  }
}

async function onBackupWorld(world: McWorld): Promise<void> {
  if (!instanceId.value) return
  const isCurrent = world.isCurrent ?? world.name === currentWorld.value?.name
  const ok = await ElMessageBox.confirm(
    isCurrent
      ? `即将备份世界「${world.name}」。备份流程会自动执行 save-off → save-all flush → 打包 → save-on（save-on 在 finally 中保证执行，不会导致服务端停止自动保存）。`
      : `即将备份世界「${world.name}」（非当前世界，无需暂停自动保存）。确认继续？`,
    '备份世界',
    { type: 'warning', confirmButtonText: '开始备份', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return

  backingUp.value = true
  try {
    await backupWorld(instanceId.value, world.name)
    ElMessage.success(`世界「${world.name}」备份任务已提交，可在「备份」页查看进度`)
  } catch (e) {
    ElMessage.error(`备份失败：${errMsg(e)}`)
  } finally {
    backingUp.value = false
  }
}

async function onBackupCurrent(): Promise<void> {
  const world = currentWorld.value
  if (!world) {
    ElMessage.warning('暂无当前世界信息，请先刷新')
    return
  }
  await onBackupWorld(world)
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

.world-name {
  font-weight: 500;
}

.mono {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
}

.weather[data-weather='thunder'] {
  color: var(--el-color-warning);
}

.weather[data-weather='rain'] {
  color: var(--el-color-primary);
}

.stack {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.btn-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.btn-grid :deep(.el-button + .el-button) {
  margin-left: 0;
}

.set-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}

.hint {
  margin-top: 10px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.hint-inline {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.cmd-output {
  margin: 0;
  padding: 10px 12px;
  background: var(--platform-surface-0);
  border: 1px solid var(--platform-line);
  border-radius: 5px;
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  color: var(--el-text-color-regular);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 240px;
  overflow-y: auto;
}
</style>
