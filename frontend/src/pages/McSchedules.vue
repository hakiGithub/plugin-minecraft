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

    <McPageHeader title="定时任务" description="定时重启、广播、备份与自定义命令；重启前会自动广播倒计时">
      <template #actions>
        <el-button size="small" type="primary" :disabled="!instanceId" @click="openCreate">
          新建任务
        </el-button>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
      </template>
    </McPageHeader>

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>计划列表（{{ schedules.length }}）</span>
          <span class="section-kicker">SCHEDULES</span>
        </div>
      </template>

      <el-table :data="schedules" size="small" stripe v-loading="loading" empty-text="尚无定时任务">
        <el-table-column label="名称" min-width="160">
          <template #default="{ row }">
            <div class="name-cell">
              <span>{{ row.name }}</span>
              <el-tag size="small" type="info" effect="plain">{{ typeLabel(row.type) }}</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="cron" width="150">
          <template #default="{ row }"><code class="mono">{{ row.cron }}</code></template>
        </el-table-column>
        <el-table-column label="计划" min-width="200">
          <template #default="{ row }">{{ describeCron(row.cron) }}</template>
        </el-table-column>
        <el-table-column label="启用" width="90">
          <template #default="{ row }">
            <el-switch
              :model-value="row.enabled"
              size="small"
              :loading="toggling === row.id"
              @update:model-value="(v: any) => onToggle(as<ScheduleTask>(row), Boolean(v))"
            />
          </template>
        </el-table-column>
        <el-table-column label="上次执行" width="175">
          <template #default="{ row }">{{ formatTime(row.lastRunAt) }}</template>
        </el-table-column>
        <el-table-column label="上次结果" width="120">
          <template #default="{ row }">
            <el-tag
              v-if="row.lastResult"
              size="small"
              :type="/fail|error|异常/i.test(row.lastResult) ? 'danger' : 'success'"
              effect="plain"
            >
              {{ row.lastResult }}
            </el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="primary" plain @click="onRunNow(as<ScheduleTask>(row))">立即执行</el-button>
            <el-button size="small" @click="openEdit(as<ScheduleTask>(row))">编辑</el-button>
            <el-button size="small" type="danger" plain @click="onDelete(as<ScheduleTask>(row))">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 新建 / 编辑弹窗 -->
    <el-dialog v-model="dialog" :title="editing ? '编辑定时任务' : '新建定时任务'" width="560px" append-to-body>
      <el-form label-width="110px" size="small">
        <el-form-item label="任务名称" required>
          <el-input v-model="form.name" placeholder="例如：每日凌晨重启" />
        </el-form-item>

        <el-form-item label="任务类型" required>
          <el-select v-model="form.type" style="width: 100%">
            <el-option v-for="t in TASK_TYPES" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="cron 表达式" required>
          <div class="cron-row">
            <el-input
              v-model="form.cron"
              placeholder="分 时 日 月 周，例如 0 4 * * *"
              class="cron-input"
            >
              <template #prefix><el-icon><Timer /></el-icon></template>
            </el-input>
            <el-dropdown trigger="click" @command="(p: string) => (form.cron = p)">
              <el-button size="small">常用</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="p in CRON_PRESETS" :key="p.cron" :command="p.cron">
                    {{ p.label }} — {{ p.cron }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
          <div class="cron-hint" :class="{ 'cron-bad': cronError }">
            <span v-if="cronError">✗ {{ cronError }}</span>
            <span v-else-if="form.cron">✓ {{ describeCron(form.cron) }}</span>
            <span v-else>格式：分 时 日 月 周（5 段），如 <code>0 4 * * *</code> 表示每天 04:00</span>
          </div>
        </el-form-item>

        <!-- 重启专用：广播警告 -->
        <el-form-item v-if="form.type === 'restart'" label="重启前广播">
          <el-select v-model="form.warnSeconds" multiple collapse-tags style="width: 100%" placeholder="选择倒计时广播节点">
            <el-option v-for="s in WARN_OPTIONS" :key="s" :label="warnLabel(s)" :value="s" />
          </el-select>
          <div class="cron-hint">
            重启流程：广播警告 → <code>save-all flush</code> → <code>stop</code> → 由宿主重启实例
          </div>
        </el-form-item>

        <!-- 命令任务 -->
        <el-form-item v-if="form.type === 'command'" label="控制台命令" required>
          <el-input
            v-model="form.command"
            type="textarea"
            :rows="3"
            placeholder="支持多行，每行一条命令（不带前导 /）"
          />
        </el-form-item>

        <!-- 广播任务 -->
        <el-form-item v-if="form.type === 'broadcast'" label="广播内容" required>
          <el-input v-model="form.message" type="textarea" :rows="2" placeholder="将通过 say 命令广播给所有玩家" />
        </el-form-item>

        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!formValid" @click="doSave">
          {{ editing ? '保存' : '创建' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Timer } from '@element-plus/icons-vue'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getSchedules,
  createSchedule,
  updateSchedule,
  deleteSchedule,
  setScheduleEnabled,
  runScheduleNow,
  type ScheduleTask
} from '@/api/mc'
import { useInstanceId, formatTime, errMsg } from '@/composables/useInstance'
import { as } from '@/utils/types'

const instanceId = useInstanceId()

const schedules = ref<ScheduleTask[]>([])
const loading = ref(false)
const saving = ref(false)
const toggling = ref('')
const dialog = ref(false)
const editing = ref<ScheduleTask | null>(null)

const TASK_TYPES = [
  { value: 'restart', label: '定时重启（带广播倒计时）' },
  { value: 'backup', label: '定时备份' },
  { value: 'command', label: '执行控制台命令' },
  { value: 'broadcast', label: '定时广播' },
  { value: 'save', label: '定时保存世界（save-all flush）' }
]

const CRON_PRESETS = [
  { label: '每小时整点', cron: '0 * * * *' },
  { label: '每 4 小时', cron: '0 */4 * * *' },
  { label: '每天 04:00', cron: '0 4 * * *' },
  { label: '每天 12:00', cron: '0 12 * * *' },
  { label: '每天 00:00 和 12:00', cron: '0 0,12 * * *' },
  { label: '每周一 04:00', cron: '0 4 * * 1' },
  { label: '每 30 分钟', cron: '*/30 * * * *' },
  { label: '每 10 分钟', cron: '*/10 * * * *' }
]

const WARN_OPTIONS = [600, 300, 120, 60, 30, 10, 5]

const form = reactive({
  name: '',
  type: 'restart',
  cron: '0 4 * * *',
  enabled: true,
  warnSeconds: [300, 60, 30] as number[],
  command: '',
  message: ''
})

const flower = { min: [0, 59], hour: [0, 23], dom: [1, 31], month: [1, 12], dow: [0, 7] }

/**
 * cron 校验：支持 5 段、星号、步长（星号斜杠 n）、a-b 范围、a,b 列表、纯数字。
 * 注意：注释里不要出现紧邻的 "星号+斜杠" 组合，会被当成块注释结束符。
 */
function validateCron(expr: string): string | null {
  const parts = expr.trim().split(/\s+/)
  if (parts.length !== 5) return `需要 5 段（分 时 日 月 周），当前 ${parts.length} 段`
  const names = ['分', '时', '日', '月', '周']
  const ranges = [flower.min, flower.hour, flower.dom, flower.month, flower.dow]

  for (let i = 0; i < 5; i += 1) {
    const field = parts[i]
    const [min, max] = ranges[i]
    const segments = field.split(',')
    for (const seg of segments) {
      let body = seg
      if (body.includes('/')) {
        const [b, stepStr] = body.split('/')
        const step = Number(stepStr)
        if (!Number.isInteger(step) || step <= 0) return `${names[i]} 段的步长非法：${seg}`
        body = b === '*' ? `${min}-${max}` : b
      }
      if (body === '*') continue
      if (body.includes('-')) {
        const [a, b] = body.split('-').map(Number)
        if (!Number.isInteger(a) || !Number.isInteger(b) || a < min || b > max || a > b) {
          return `${names[i]} 段范围非法：${seg}（应在 ${min}-${max}）`
        }
      } else {
        const n = Number(body)
        if (!Number.isInteger(n) || n < min || n > max) {
          return `${names[i]} 段数值非法：${seg}（应在 ${min}-${max}）`
        }
      }
    }
  }
  return null
}

const cronError = computed(() => (form.cron ? validateCron(form.cron) : null))

/** 把常见 cron 转成中文描述（不追求完整解析，覆盖高频用法） */
function describeCron(expr: string): string {
  if (!expr) return '—'
  if (validateCron(expr)) return '表达式非法'
  const [m, h, dom, mon, dow] = expr.trim().split(/\s+/)

  const dayPart = (() => {
    if (dom === '*' && dow === '*') return '每天'
    if (dow !== '*') {
      const map = ['周日', '周一', '周二', '周三', '周四', '周五', '周六', '周日']
      const d = Number(dow)
      if (Number.isInteger(d) && map[d]) return `每${map[d]}`
      return `每周 ${dow}`
    }
    return `每月 ${dom} 日`
  })()

  const timePart = (() => {
    const pad = (s: string) => s.padStart(2, '0')
    if (m.startsWith('*/') && h === '*') return `每 ${m.slice(2)} 分钟`
    if (/^\d+$/.test(m) && /^\d+$/.test(h)) return `${pad(h)}:${pad(m)}`
    if (/^\d+$/.test(m) && h === '*') return `每小时第 ${m} 分`
    if (/^\d+$/.test(m) && h.startsWith('*/')) return `每 ${h.slice(2)} 小时`
    return `${h}:${m}`
  })()

  const monthPart = mon !== '*' ? `${mon} 月 ` : ''
  return `${monthPart}${dayPart} ${timePart}`
}

function typeLabel(type: string): string {
  return TASK_TYPES.find((t) => t.value === type)?.label.split('（')[0] ?? type
}

function warnLabel(seconds: number): string {
  if (seconds >= 60) return `${seconds / 60} 分钟前`
  return `${seconds} 秒前`
}

const formValid = computed(() => {
  if (!form.name.trim()) return false
  if (!form.cron || cronError.value) return false
  if (form.type === 'command' && !form.command.trim()) return false
  if (form.type === 'broadcast' && !form.message.trim()) return false
  return true
})

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    schedules.value = (await getSchedules(instanceId.value)) ?? []
  } catch (e) {
    ElMessage.error(`加载定时任务失败：${errMsg(e)}`)
  } finally {
    loading.value = false
  }
}

function resetForm(): void {
  form.name = ''
  form.type = 'restart'
  form.cron = '0 4 * * *'
  form.enabled = true
  form.warnSeconds = [300, 60, 30]
  form.command = ''
  form.message = ''
}

function openCreate(): void {
  editing.value = null
  resetForm()
  dialog.value = true
}

function openEdit(row: ScheduleTask): void {
  editing.value = row
  form.name = row.name
  form.type = row.type
  form.cron = row.cron
  form.enabled = row.enabled
  form.warnSeconds = row.warnSeconds?.length ? [...row.warnSeconds] : [300, 60, 30]
  form.command = row.command ?? ''
  form.message = row.message ?? ''
  dialog.value = true
}

async function doSave(): Promise<void> {
  if (!instanceId.value || !formValid.value) return
  saving.value = true
  const payload: Partial<ScheduleTask> = {
    name: form.name.trim(),
    type: form.type,
    cron: form.cron.trim(),
    enabled: form.enabled,
    warnSeconds: form.type === 'restart' ? form.warnSeconds : undefined,
    command: form.type === 'command' ? form.command : undefined,
    message: form.type === 'broadcast' ? form.message : undefined
  }
  try {
    if (editing.value?.id) {
      await updateSchedule(instanceId.value, editing.value.id, payload)
      ElMessage.success('已保存')
    } else {
      await createSchedule(instanceId.value, payload)
      ElMessage.success('已创建')
    }
    dialog.value = false
    await refresh()
  } catch (e) {
    ElMessage.error(`保存失败：${errMsg(e)}`)
  } finally {
    saving.value = false
  }
}

async function onToggle(row: ScheduleTask, enabled: boolean): Promise<void> {
  if (!instanceId.value || !row.id) return
  if (!enabled && row.type === 'restart') {
    try {
      await ElMessageBox.confirm(`确认停用定时重启任务「${row.name}」？停用后服务器将不再自动重启。`, '停用确认', {
        type: 'warning',
        confirmButtonText: '停用',
        cancelButtonText: '取消'
      })
    } catch {
      return
    }
  }
  toggling.value = row.id
  try {
    await setScheduleEnabled(instanceId.value, row.id, enabled)
    row.enabled = enabled
    ElMessage.success(enabled ? '已启用' : '已停用')
  } catch (e) {
    ElMessage.error(`切换失败：${errMsg(e)}`)
  } finally {
    toggling.value = ''
  }
}

async function onRunNow(row: ScheduleTask): Promise<void> {
  if (!instanceId.value || !row.id) return
  const risk = row.type === 'restart'
  try {
    await ElMessageBox.confirm(
      risk
        ? `立即执行定时重启任务「${row.name}」？\n\n服务器将按配置广播倒计时后执行 save-all flush 并停止，随后由宿主重启实例，所有在线玩家会被断开。`
        : `立即执行任务「${row.name}」（${typeLabel(row.type)}）？`,
      risk ? '⚠ 立即重启服务器' : '立即执行',
      {
        type: risk ? 'error' : 'warning',
        confirmButtonText: risk ? '确认重启' : '执行',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return
  }
  try {
    await runScheduleNow(instanceId.value, row.id)
    ElMessage.success('任务已触发')
    await refresh()
  } catch (e) {
    ElMessage.error(`执行失败：${errMsg(e)}`)
  }
}

async function onDelete(row: ScheduleTask): Promise<void> {
  if (!instanceId.value || !row.id) return
  try {
    await ElMessageBox.confirm(`确认删除定时任务「${row.name}」？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await deleteSchedule(instanceId.value, row.id)
    ElMessage.success('已删除')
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

.mono {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  color: var(--platform-cyan);
}

.cron-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.cron-input {
  flex: 1;
}

.cron-input :deep(.el-input__inner) {
  font-family: var(--el-font-family-mono);
}

.cron-hint {
  width: 100%;
  margin-top: 5px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}

.cron-hint.cron-bad {
  color: var(--el-color-danger);
}

.cron-hint code {
  font-family: var(--el-font-family-mono);
  background: var(--platform-surface-0);
  padding: 1px 4px;
  border-radius: 3px;
}
</style>
