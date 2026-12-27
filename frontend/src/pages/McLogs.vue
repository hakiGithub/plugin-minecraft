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

    <McPageHeader title="日志" description="logs/latest.log 实时查看，支持关键字过滤、级别过滤与 tail">
      <template #actions>
        <el-select v-model="lines" size="small" style="width: 110px">
          <el-option v-for="n in [100, 200, 500, 1000, 2000, 5000]" :key="n" :label="`${n} 行`" :value="n" />
        </el-select>
        <el-switch v-model="autoRefresh" size="small" active-text="tail" />
        <el-switch v-model="matchCase" size="small" active-text="区分大小写" />
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
      </template>
    </McPageHeader>

    <el-card shadow="never" class="toolbar-card">
      <div class="toolbar">
        <el-input
          v-model="keyword"
          size="small"
          placeholder="关键字过滤（玩家名 / 关键字 / 正则）"
          clearable
          style="width: 300px"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-checkbox v-model="useRegex" size="small">正则</el-checkbox>

        <el-select v-model="level" size="small" style="width: 120px" placeholder="级别">
          <el-option label="全部级别" value="" />
          <el-option label="INFO" value="INFO" />
          <el-option label="WARN" value="WARN" />
          <el-option label="ERROR" value="ERROR" />
          <el-option label="FATAL" value="FATAL" />
        </el-select>

        <el-button-group>
          <el-button size="small" :type="scrollMode === 'bottom' ? 'primary' : 'default'" @click="setScroll('bottom')">
            跟随最新
          </el-button>
          <el-button size="small" :type="scrollMode === 'top' ? 'primary' : 'default'" @click="setScroll('top')">
            最早
          </el-button>
          <el-button size="small" :type="paused ? 'warning' : 'default'" @click="paused = !paused">
            {{ paused ? '已暂停' : '暂停' }}
          </el-button>
        </el-button-group>

        <span class="match-count">
          {{ filteredLines.length }}<template v-if="filteredLines.length !== rawLines.length">
            / {{ rawLines.length }}</template
          >
          行
        </span>

        <el-button size="small" link type="primary" @click="copyVisible">复制</el-button>
      </div>
    </el-card>

    <div class="log-view" ref="logRef">
      <div v-if="filteredLines.length === 0" class="log-empty">暂无日志（或全部被过滤）</div>
      <div
        v-for="(line, i) in filteredLines"
        :key="i"
        class="log-line"
        :class="lineClass(line)"
      >
        <span class="line-no">{{ i + 1 }}</span>
        <span class="line-text">{{ line }}</span>
      </div>
    </div>

    <div class="foot">
      <span>数据源：logs/latest.log（服务端日志格式 <code>[HH:mm:ss] [Thread/LEVEL]: message</code>）</span>
      <span v-if="lastUpdated">· 更新于 {{ formatTime(lastUpdated) }}</span>
    </div>

    <!-- 崩溃报告 -->
    <el-card shadow="never" class="crash-card">
      <template #header>
        <div class="card-header">
          <span>崩溃报告</span>
          <el-button size="small" link type="primary" :loading="loadingCrash" @click="loadCrashReports">
            刷新列表
          </el-button>
        </div>
      </template>
      <el-table :data="crashReports" size="small" empty-text="无崩溃报告" max-height="220">
        <el-table-column prop="fileName" label="文件" min-width="280" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono">{{ row.fileName }}</span></template>
        </el-table-column>
        <el-table-column prop="description" label="摘要" min-width="220" show-overflow-tooltip />
        <el-table-column label="时间" width="170">
          <template #default="{ row }">{{ formatTime(row.timestamp) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="openCrash(as<CrashReport>(row))">查看</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-dialog v-model="crashDialog" :title="crashTitle" width="900px" append-to-body>
      <pre class="crash-content">{{ crashContent }}</pre>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, watch, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { as } from '@/utils/types'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getLogs,
  getCrashReports,
  getCrashReport,
  type CrashReport
} from '@/api/mc'
import { useInstanceId, usePolling, formatTime, errMsg } from '@/composables/useInstance'

const instanceId = useInstanceId()

const rawLines = ref<string[]>([])
const lines = ref(200)
const keyword = ref('')
const useRegex = ref(false)
const matchCase = ref(false)
const level = ref('')
const autoRefresh = ref(true)
const paused = ref(false)
const scrollMode = ref<'bottom' | 'top'>('bottom')
const loading = ref(false)
const lastUpdated = ref<number | null>(null)
const logRef = ref<HTMLElement | null>(null)

const crashReports = ref<CrashReport[]>([])
const loadingCrash = ref(false)
const crashDialog = ref(false)
const crashTitle = ref('')
const crashContent = ref('')

const LEVEL_RE = /\[(INFO|WARN|ERROR|FATAL)\]/i

const filteredLines = computed(() => {
  let result = rawLines.value
  if (level.value) {
    result = result.filter((l) => {
      const m = l.match(LEVEL_RE)
      return m ? m[1].toUpperCase() === level.value : false
    })
  }
  const kw = keyword.value.trim()
  if (!kw) return result

  if (useRegex.value) {
    try {
      const re = new RegExp(kw, matchCase.value ? '' : 'i')
      return result.filter((l) => re.test(l))
    } catch {
      // 正则非法时不静默报错，退化为子串匹配
      return result.filter((l) =>
        matchCase.value ? l.includes(kw) : l.toLowerCase().includes(kw.toLowerCase())
      )
    }
  }
  return result.filter((l) =>
    matchCase.value ? l.includes(kw) : l.toLowerCase().includes(kw.toLowerCase())
  )
})

function lineClass(line: string): string {
  const m = line.match(LEVEL_RE)
  if (!m) return ''
  const lv = m[1].toUpperCase()
  if (lv === 'ERROR' || lv === 'FATAL') return 'lv-error'
  if (lv === 'WARN') return 'lv-warn'
  return ''
}

function setScroll(mode: 'bottom' | 'top'): void {
  scrollMode.value = mode
  void nextTick(() => applyScroll(true))
}

function applyScroll(force = false): void {
  const el = logRef.value
  if (!el) return
  if (!force && paused.value) return
  if (scrollMode.value === 'bottom') el.scrollTop = el.scrollHeight
  else el.scrollTop = 0
}

async function refresh(): Promise<void> {
  if (!instanceId.value || paused.value) return
  loading.value = true
  try {
    const result = await getLogs(instanceId.value, {
      lines: lines.value,
      keyword: undefined
    })
    rawLines.value = result?.content ?? []
    lastUpdated.value = Date.now()
    await nextTick()
    applyScroll()
  } catch {
    /* 轮询失败静默 */
  } finally {
    loading.value = false
  }
}

async function loadCrashReports(): Promise<void> {
  if (!instanceId.value) return
  loadingCrash.value = true
  try {
    crashReports.value = (await getCrashReports(instanceId.value)) ?? []
  } catch {
    crashReports.value = []
  } finally {
    loadingCrash.value = false
  }
}

async function openCrash(row: CrashReport): Promise<void> {
  if (!instanceId.value) return
  crashTitle.value = `崩溃报告 - ${row.fileName}`
  crashContent.value = row.content ?? '加载中…'
  crashDialog.value = true
  if (!row.content) {
    try {
      const detail = await getCrashReport(instanceId.value, row.fileName)
      crashContent.value = detail?.content ?? '(空)'
    } catch (e) {
      crashContent.value = `加载失败：${errMsg(e)}`
    }
  }
}

async function copyVisible(): Promise<void> {
  try {
    await navigator.clipboard.writeText(filteredLines.value.join('\n'))
    ElMessage.success(`已复制 ${filteredLines.value.length} 行`)
  } catch {
    ElMessage.error('复制失败（浏览器可能禁用了剪贴板权限）')
  }
}

watch([instanceId, lines], () => void refresh(), { immediate: true })
watch(instanceId, () => void loadCrashReports())
usePolling(refresh, 2000, () => autoRefresh.value && !paused.value)
</script>

<style scoped>
.mc-page {
  padding: var(--platform-content-padding);
}

.toolbar-card {
  margin-bottom: 10px;
}

.toolbar-card :deep(.el-card__body) {
  padding: 10px 12px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.match-count {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-left: auto;
  font-family: var(--el-font-family-mono);
}

.log-view {
  height: 58vh;
  overflow-y: auto;
  background: #0a1520;
  border: 1px solid var(--platform-line);
  border-radius: 6px;
  padding: 8px 0;
  font-family: var(--el-font-family-mono);
  font-size: 12px;
}

.log-empty {
  padding: 24px;
  text-align: center;
  color: var(--el-text-color-placeholder);
}

.log-line {
  display: flex;
  gap: 10px;
  padding: 1px 12px;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--el-text-color-regular);
}

.log-line:hover {
  background: rgba(39, 181, 243, 0.07);
}

.line-no {
  flex-shrink: 0;
  width: 44px;
  text-align: right;
  color: var(--el-text-color-placeholder);
  user-select: none;
  opacity: 0.6;
}

.line-text {
  flex: 1;
}

.log-line.lv-warn .line-text {
  color: var(--el-color-warning);
}

.log-line.lv-error .line-text {
  color: var(--el-color-danger);
  font-weight: 500;
}

.foot {
  margin-top: 8px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.foot code {
  font-family: var(--el-font-family-mono);
}

.crash-card {
  margin-top: 14px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.mono {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
}

.crash-content {
  margin: 0;
  max-height: 60vh;
  overflow: auto;
  padding: 12px;
  background: var(--platform-surface-0);
  border-radius: 5px;
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--el-text-color-regular);
}
</style>
