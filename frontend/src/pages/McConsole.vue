<template>
  <div class="mc-page console-page">
    <el-alert
      v-if="!instanceId"
      type="warning"
      :closable="false"
      show-icon
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）"
      style="margin-bottom: 12px"
    />

    <McPageHeader title="控制台" description="通过 RCON 执行 Minecraft 服务端命令，输出按 4096 字符分片自动拼接">
      <template #actions>
        <el-tag size="small" type="info" effect="plain">
          <span class="status-dot" :class="connected ? 'running' : 'error'" />
          {{ connected ? 'RCON 在线' : 'RCON 离线' }}
        </el-tag>
        <el-switch v-model="autoScroll" size="small" active-text="自动滚动" />
        <el-button size="small" @click="clearLocal">清屏</el-button>
        <el-button size="small" @click="clearRemote">清空历史</el-button>
      </template>
    </McPageHeader>

    <!-- 终端区 -->
    <div class="terminal" ref="terminalRef">
      <div class="terminal-bar">
        <span class="dot dot-red" />
        <span class="dot dot-amber" />
        <span class="dot dot-green" />
        <span class="terminal-title">minecraft@rcon — server console</span>
        <span class="terminal-count">{{ entries.length }} 条</span>
      </div>

      <div class="terminal-body" ref="bodyRef">
        <div v-if="entries.length === 0" class="terminal-placeholder">
          <span class="prompt">$</span> 输入命令开始会话，例如 <code>list</code>、<code>tps</code>、
          <code>say hello</code>
        </div>

        <div
          v-for="(entry, i) in entries"
          :key="i"
          class="term-block"
          :class="{ 'is-error': entry.error }"
        >
          <div class="term-input-line">
            <span class="term-time">{{ formatTs(entry.timestamp) }}</span>
            <span class="prompt">&gt;</span>
            <span class="term-cmd">{{ entry.command }}</span>
            <el-tag v-if="entry.noTerminator" size="small" type="warning" class="term-badge">
              无终止符降级
            </el-tag>
            <el-tag v-if="entry.truncated" size="small" type="warning" class="term-badge">
              已截断
            </el-tag>
          </div>
          <pre class="term-output">{{ entry.output || '(无输出)' }}</pre>
        </div>
      </div>
    </div>

    <!-- 输入区 -->
    <div class="input-bar">
      <el-input
        ref="inputRef"
        v-model="command"
        :disabled="!instanceId"
        placeholder="输入命令后回车执行（例如 list / tps / say 你好 / whitelist list）"
        clearable
        class="cmd-input"
        @keyup.enter="send"
        @keyup.up.prevent="historyPrev"
        @keyup.down.prevent="historyNext"
      >
        <template #prepend><span class="prompt-mark">&gt;</span></template>
        <template #append>
          <el-button
            type="primary"
            :loading="sending"
            :disabled="!instanceId || !command.trim()"
            @click="send"
          >
            执行
          </el-button>
        </template>
      </el-input>
      <div class="input-hint">
        键盘 ↑ / ↓ 翻阅本地历史 · 危险命令（stop / op / ban / deop）带二次确认
      </div>
    </div>

    <!-- 快捷命令 -->
    <el-card shadow="never" class="quick-card">
      <template #header>
        <div class="card-header">
          <span>快捷命令</span>
          <span class="section-kicker">CLICK TO FILL</span>
        </div>
      </template>
      <div class="quick-groups">
        <div v-for="group in quickGroups" :key="group.label" class="quick-group">
          <div class="quick-group-label">{{ group.label }}</div>
          <div class="quick-chips">
            <el-button
              v-for="cmd in group.commands"
              :key="cmd"
              size="small"
              :class="{ 'chip-danger': isDangerous(cmd) }"
              :disabled="!instanceId"
              @click="command = cmd"
            >
              {{ cmd }}
            </el-button>
          </div>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, nextTick, watch, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  executeConsole,
  getConsoleHistory,
  clearConsoleHistory,
  type ConsoleEntry,
  type RconRuntimeParams
} from '@/api/mc'
import { useInstanceId, usePolling, errMsg } from '@/composables/useInstance'

const instanceId = useInstanceId()
const entries = ref<ConsoleEntry[]>([])
const command = ref('')
const sending = ref(false)
const connected = ref(false)
const autoScroll = ref(true)
const terminalRef = ref<HTMLElement | null>(null)
const bodyRef = ref<HTMLElement | null>(null)
const inputRef = ref<any>(null)

/** 本地命令历史（会话级） */
const localHistory = ref<string[]>([])
let historyIndex = -1

const quickGroups = [
  {
    label: '状态查询',
    commands: ['list', 'tps', 'mspt', 'version', 'plugins', 'seed', 'time query daytime', 'difficulty']
  },
  {
    label: '世界控制',
    commands: [
      'save-all flush',
      'time set day',
      'time set night',
      'weather clear',
      'weather rain',
      'weather thunder',
      'difficulty normal',
      'difficulty hard'
    ]
  },
  {
    label: '玩家与权限',
    commands: ['banlist', 'banlist ips', 'whitelist list', 'whitelist on', 'whitelist off', 'list uuids']
  },
  {
    label: '危险命令',
    commands: ['stop', 'save-off', 'save-on', 'kick @a']
  }
]

const DANGEROUS_PATTERNS = [
  /^stop\b/i,
  /^\/?op\s/i,
  /^deop\s/i,
  /^ban\s/i,
  /^ban-ip\s/i,
  /^kick\s/i,
  /^reload\b/i,
  /^save-off\b/i,
  /^kill\s/i,
  /^worldborder\s/i
]

function isDangerous(cmd: string): boolean {
  return DANGEROUS_PATTERNS.some((p) => p.test(cmd.trim()))
}

function formatTs(ts: number): string {
  try {
    return new Date(ts).toLocaleTimeString('zh-CN', { hour12: false })
  } catch {
    return ''
  }
}

const runtimeParams = (): RconRuntimeParams | undefined => {
  const props = window.$wujie?.props ?? {}
  const port = Number(props.rconPort)
  const pwd = props.rconPassword
  const host = props.rconHost
  const out: RconRuntimeParams = {}
  if (Number.isFinite(port) && port > 0) out.rconPort = port
  if (typeof pwd === 'string' && pwd) out.rconPassword = pwd
  if (typeof host === 'string' && host) out.rconHost = host
  return Object.keys(out).length ? out : undefined
}

async function scrollToBottom(): Promise<void> {
  if (!autoScroll.value) return
  await nextTick()
  const el = bodyRef.value
  if (el) el.scrollTop = el.scrollHeight
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  try {
    const history = await getConsoleHistory(instanceId.value, 50)
    entries.value = Array.isArray(history) ? history : []
    if (entries.value.length) connected.value = !entries.value[entries.value.length - 1]?.error
    await scrollToBottom()
  } catch {
    /* 轮询失败静默 */
  }
}

async function send(): Promise<void> {
  const cmd = command.value.trim()
  if (!instanceId.value || !cmd) return

  if (isDangerous(cmd)) {
    try {
      await ElMessageBox.confirm(
        `即将执行高危命令：\n${cmd}\n\n该命令可能影响在线玩家或使服务器停止。确认执行？`,
        '高危命令二次确认',
        {
          type: 'error',
          confirmButtonText: '确认执行',
          cancelButtonText: '取消',
          customClass: 'mc-danger-box'
        }
      )
    } catch {
      return
    }
  }

  sending.value = true
  try {
    const entry = await executeConsole(instanceId.value, cmd, runtimeParams())
    entries.value.push(
      entry ?? {
        timestamp: Date.now(),
        command: cmd,
        output: '',
        error: false
      }
    )
    connected.value = true
    localHistory.value.unshift(cmd)
    localHistory.value = localHistory.value.slice(0, 100)
    historyIndex = -1
    command.value = ''
    await scrollToBottom()
  } catch (e) {
    connected.value = false
    entries.value.push({
      timestamp: Date.now(),
      command: cmd,
      output: errMsg(e),
      error: true
    })
    await scrollToBottom()
  } finally {
    sending.value = false
    inputRef.value?.focus?.()
  }
}

function historyPrev(): void {
  if (!localHistory.value.length) return
  historyIndex = Math.min(historyIndex + 1, localHistory.value.length - 1)
  command.value = localHistory.value[historyIndex]
}

function historyNext(): void {
  if (!localHistory.value.length) return
  historyIndex -= 1
  if (historyIndex < 0) {
    historyIndex = -1
    command.value = ''
    return
  }
  command.value = localHistory.value[historyIndex]
}

async function clearLocal(): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '清屏仅影响当前页面显示，后端会话历史保留。若需清空后端历史，请用「清空历史」。',
      '清屏',
      {
        type: 'info',
        confirmButtonText: '本地清屏',
        cancelButtonText: '取消'
      }
    )
    entries.value = []
  } catch {
    /* cancel：什么都不做 */
  }
}

async function clearRemote(): Promise<void> {
  if (!instanceId.value) return
  try {
    await ElMessageBox.confirm('确认清空后端保存的控制台会话历史？', '清空历史', {
      type: 'warning',
      confirmButtonText: '清空',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await clearConsoleHistory(instanceId.value)
    entries.value = []
    ElMessage.success('后端历史已清空')
  } catch (e) {
    ElMessage.error(`清空失败：${errMsg(e)}`)
  }
}

onMounted(() => {
  void scrollToBottom()
  inputRef.value?.focus?.()
})

watch(instanceId, () => void refresh(), { immediate: true })
usePolling(refresh, 5000)
</script>

<style scoped>
.mc-page {
  padding: var(--platform-content-padding);
  display: flex;
  flex-direction: column;
}

.console-page {
  height: 100%;
}

/* ===== 终端外观 ===== */
.terminal {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--platform-line);
  border-radius: 8px;
  overflow: hidden;
  background: #0a1520;
  box-shadow: var(--platform-card-shadow);
}

.terminal-bar {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 8px 12px;
  background: linear-gradient(180deg, #16283a, #101e2b);
  border-bottom: 1px solid var(--platform-line);
}

.dot {
  width: 11px;
  height: 11px;
  border-radius: 50%;
  display: inline-block;
}

.dot-red {
  background: #f0646a;
}
.dot-amber {
  background: #f2b84b;
}
.dot-green {
  background: #52cf82;
}

.terminal-title {
  margin-left: 8px;
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.terminal-count {
  margin-left: auto;
  font-family: var(--el-font-family-mono);
  font-size: 11px;
  color: var(--el-text-color-placeholder);
}

.terminal-body {
  flex: 1;
  min-height: 320px;
  max-height: 52vh;
  overflow-y: auto;
  padding: 12px 14px;
  font-family: var(--el-font-family-mono);
  font-size: 12.5px;
  line-height: 1.65;
  background:
    repeating-linear-gradient(
      to bottom,
      rgba(255, 255, 255, 0.012) 0px,
      rgba(255, 255, 255, 0.012) 1px,
      transparent 1px,
      transparent 3px
    ),
    #0a1520;
}

.terminal-placeholder {
  color: var(--el-text-color-placeholder);
  font-family: var(--el-font-family-mono);
}

.terminal-placeholder code {
  color: var(--platform-cyan);
  background: rgba(39, 181, 243, 0.1);
  padding: 1px 5px;
  border-radius: 3px;
}

.term-block {
  margin-bottom: 10px;
}

.term-input-line {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.term-time {
  color: var(--el-text-color-placeholder);
  font-size: 11px;
}

.prompt {
  color: var(--platform-green);
  font-weight: 700;
}

.term-cmd {
  color: var(--platform-cyan);
  font-weight: 600;
  white-space: pre-wrap;
  word-break: break-all;
}

.term-badge {
  font-size: 10px;
}

.term-output {
  margin: 2px 0 0 0;
  padding-left: 14px;
  border-left: 2px solid var(--platform-line);
  color: var(--el-text-color-regular);
  white-space: pre-wrap;
  word-break: break-all;
  font-family: inherit;
}

.term-block.is-error .term-cmd {
  color: var(--el-color-danger);
}

.term-block.is-error .term-output {
  color: var(--el-color-danger);
  border-left-color: var(--el-color-danger);
}

/* ===== 输入区 ===== */
.input-bar {
  margin-top: 12px;
}

.cmd-input :deep(.el-input__inner) {
  font-family: var(--el-font-family-mono);
}

.prompt-mark {
  color: var(--platform-green);
  font-family: var(--el-font-family-mono);
  font-weight: 700;
}

.input-hint {
  margin-top: 6px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

/* ===== 快捷命令 ===== */
.quick-card {
  margin-top: 12px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.quick-groups {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.quick-group-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-bottom: 6px;
}

.quick-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.quick-chips :deep(.el-button) {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  padding: 0 9px;
  min-height: 26px;
  height: 26px;
}

.quick-chips :deep(.el-button.chip-danger) {
  border-color: rgba(240, 100, 106, 0.5);
  color: var(--el-color-danger);
}

.quick-chips :deep(.el-button.chip-danger:hover) {
  background: rgba(240, 100, 106, 0.12);
  border-color: var(--el-color-danger);
  color: var(--el-color-danger);
}
</style>
