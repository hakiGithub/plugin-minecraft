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

    <McPageHeader title="玩家管理" description="在线玩家、封禁名单与白名单；所有高危操作均需二次确认">
      <template #actions>
        <el-tag v-if="onlineCount !== null" type="success" size="small" effect="dark">
          在线 {{ onlineCount }}<template v-if="maxPlayers"> / {{ maxPlayers }}</template>
        </el-tag>
        <el-tag v-else type="warning" size="small" effect="dark">在线人数未知</el-tag>
        <el-button size="small" :loading="loadingOnline" @click="refreshOnline">刷新</el-button>
      </template>
    </McPageHeader>

    <el-tabs v-model="activeTab" class="player-tabs">
      <!-- ================= 在线玩家 ================= -->
      <el-tab-pane label="在线玩家" name="online">
        <el-alert
          v-if="sourceNote"
          type="info"
          :closable="false"
          show-icon
          :title="sourceNote"
          style="margin-bottom: 10px"
        />

        <el-table :data="onlinePlayers" size="small" stripe v-loading="loadingOnline" empty-text="无在线玩家">
          <el-table-column label="玩家" min-width="150">
            <template #default="{ row }">
              <div class="player-cell">
                <el-avatar :size="22" :src="avatarUrl(as<OnlinePlayer>(row))" class="player-avatar">
                  {{ (row.name || '?').slice(0, 1).toUpperCase() }}
                </el-avatar>
                <span class="player-name">{{ row.name }}</span>
                <el-tag v-if="row.isOp" size="small" type="danger" effect="plain">OP</el-tag>
                <el-tag v-if="row.isWhitelisted" size="small" type="success" effect="plain">WL</el-tag>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="uuid" label="UUID" min-width="230" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="mono">{{ row.uuid || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="level" label="等级" width="70" />
          <el-table-column prop="gamemode" label="模式" width="100" />
          <el-table-column label="坐标" width="180">
            <template #default="{ row }">
              <span class="mono" v-if="hasCoords(as<OnlinePlayer>(row))">
                {{ fmt(row.x) }}, {{ fmt(row.y) }}, {{ fmt(row.z) }}
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column prop="ping" label="延迟" width="80">
            <template #default="{ row }">{{ row.ping !== null && row.ping !== undefined ? row.ping + 'ms' : '—' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="290" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="warning" plain @click="onKick(as<OnlinePlayer>(row))">踢出</el-button>
              <el-button size="small" type="danger" plain @click="openBan(as<OnlinePlayer>(row))">封禁</el-button>
              <el-button v-if="!row.isOp" size="small" plain @click="onOp(as<OnlinePlayer>(row))">OP</el-button>
              <el-button v-else size="small" plain @click="onDeop(as<OnlinePlayer>(row))">撤 OP</el-button>
              <el-button size="small" plain @click="onWhitelistToggle(as<OnlinePlayer>(row))">
                {{ row.isWhitelisted ? '移出白名单' : '加白名单' }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ================= 封禁名单 ================= -->
      <el-tab-pane label="封禁名单" name="bans">
        <div class="tab-toolbar">
          <el-button size="small" type="danger" plain :disabled="!instanceId" @click="openBan(null)">
            手动封禁
          </el-button>
          <el-button size="small" :loading="loadingBans" @click="refreshBans">刷新</el-button>
        </div>
        <el-table :data="bans" size="small" stripe v-loading="loadingBans" empty-text="封禁名单为空">
          <el-table-column label="玩家" min-width="150">
            <template #default="{ row }">{{ playerNameOf(row) }}</template>
          </el-table-column>
          <el-table-column label="UUID" min-width="230" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono">{{ uuidOf(row) || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="原因" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ reasonOf(row) || '—' }}</template>
          </el-table-column>
          <el-table-column label="时长" width="100">
            <template #default="{ row }">
              <span>{{ minutesOf(row) ? `${minutesOf(row)} 分钟` : '永久' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="isActiveBan(row) ? 'danger' : 'info'" size="small">
                {{ isActiveBan(row) ? '生效中' : '已失效' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="primary" plain @click="onUnban(as<BanRecord>(row))">解封</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ================= 白名单 ================= -->
      <el-tab-pane label="白名单" name="whitelist">
        <div class="tab-toolbar">
          <el-switch
            v-model="whitelistEnabled"
            :disabled="!instanceId || whitelistEnabledLoading"
            active-text="白名单开启"
            inactive-text="白名单关闭"
            inline-prompt
            @change="onWhitelistSwitch"
          />
          <el-input
            v-model="newWhitelistName"
            size="small"
            placeholder="输入玩家名添加白名单"
            style="width: 220px"
            :disabled="!instanceId"
            @keyup.enter="onAddWhitelist"
          />
          <el-button size="small" type="primary" :disabled="!newWhitelistName.trim()" @click="onAddWhitelist">
            添加
          </el-button>
          <el-button size="small" :loading="loadingWhitelist" @click="refreshWhitelist">刷新</el-button>
        </div>
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          title="白名单开关只改服务端内存，重启后以 server.properties 的 white-list 为准"
          style="margin-bottom: 10px"
        />
        <el-table :data="whitelist" size="small" stripe v-loading="loadingWhitelist" empty-text="白名单为空">
          <el-table-column prop="name" label="玩家" min-width="160" />
          <el-table-column label="UUID" min-width="240" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono">{{ row.uuid || '—' }}</span></template>
          </el-table-column>
          <el-table-column prop="note" label="备注" min-width="140" show-overflow-tooltip />
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button size="small" type="danger" plain @click="onRemoveWhitelist(as<WhitelistEntry>(row))">移除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- ================= 封禁弹窗 ================= -->
    <el-dialog v-model="banDialog" title="封禁玩家" width="460px" append-to-body>
      <el-form label-width="88px" size="small">
        <el-form-item label="玩家名">
          <el-input v-model="banForm.playerName" placeholder="玩家名或 UUID" />
        </el-form-item>
        <el-form-item label="时长（分）">
          <el-input-number v-model="banForm.minutes" :min="0" :step="60" style="width: 100%" />
          <div class="form-tip">0 表示永久封禁</div>
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="banForm.reason" placeholder="可选，会显示在封禁记录中" />
        </el-form-item>
      </el-form>
      <el-alert
        type="error"
        :closable="false"
        show-icon
        title="封禁会立即将玩家踢下线，并写入 banned-players.json"
        style="margin-top: 4px"
      />
      <template #footer>
        <el-button @click="banDialog = false">取消</el-button>
        <el-button type="danger" :loading="banning" @click="doBan">确认封禁</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import McPageHeader from '@/components/McPageHeader.vue'
import {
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
  type OnlinePlayer,
  type BanRecord,
  type WhitelistEntry,
  type RconRuntimeParams
} from '@/api/mc'
import { useInstanceId, usePolling, errMsg } from '@/composables/useInstance'
import { as } from '@/utils/types'

const instanceId = useInstanceId()
const activeTab = ref('online')

const onlinePlayers = ref<OnlinePlayer[]>([])
const onlineCount = ref<number | null>(null)
const maxPlayers = ref<number | null>(null)
const playerSource = ref('')
const playerSourceError = ref<string | null>(null)
const loadingOnline = ref(false)

const bans = ref<BanRecord[]>([])
const loadingBans = ref(false)

const whitelist = ref<WhitelistEntry[]>([])
const whitelistEnabled = ref(false)
const whitelistEnabledLoading = ref(false)
const loadingWhitelist = ref(false)
const newWhitelistName = ref('')

const banDialog = ref(false)
const banning = ref(false)
const banForm = reactive({ playerName: '', minutes: 0, reason: '' })

const sourceNote = computed(() => {
  if (playerSourceError.value) return `玩家列表解析失败：${playerSourceError.value}`
  const map: Record<string, string> = {
    rcon: '数据源：RCON list 命令解析',
    query: '数据源：Query（结构化，含延迟）',
    log: '数据源：日志事件推断',
    unknown: '数据源：未知'
  }
  return playerSource.value ? map[playerSource.value] ?? `数据源：${playerSource.value}` : ''
})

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

function fmt(v?: number | null): string {
  return v === null || v === undefined ? '—' : String(Math.round(v))
}

function hasCoords(row: OnlinePlayer): boolean {
  return row.x !== null && row.x !== undefined
}

function avatarUrl(row: OnlinePlayer): string {
  if (!row.uuid) return ''
  return `https://mc-heads.net/avatar/${row.uuid.replace(/-/g, '')}/32`
}

function playerNameOf(row: BanRecord): string {
  return row.playerName || row.name || String(row.spec?.playerName ?? row.spec?.name ?? '—')
}

function uuidOf(row: BanRecord): string {
  return row.uuid || String(row.spec?.uuid ?? '')
}

function reasonOf(row: BanRecord): string {
  return row.reason || String(row.spec?.reason ?? '')
}

function minutesOf(row: BanRecord): number {
  const v = row.minutes ?? (row.spec?.minutes as number | undefined) ?? 0
  return Number(v) || 0
}

function isActiveBan(row: BanRecord): boolean {
  if (row.status) return row.status.toUpperCase() === 'ACTIVE'
  return true
}

async function refreshOnline(): Promise<void> {
  if (!instanceId.value) return
  loadingOnline.value = true
  try {
    const result = await getPlayers(instanceId.value, runtimeParams())
    onlinePlayers.value = result?.players ?? []
    onlineCount.value = result?.onlineCount ?? null
    maxPlayers.value = result?.maxPlayers ?? null
    playerSource.value = result?.source ?? ''
    playerSourceError.value = result?.error ?? null
  } catch (e) {
    playerSourceError.value = errMsg(e)
    onlineCount.value = null
  } finally {
    loadingOnline.value = false
  }
}

async function refreshBans(): Promise<void> {
  if (!instanceId.value) return
  loadingBans.value = true
  try {
    bans.value = (await getBans(instanceId.value)) ?? []
  } catch (e) {
    ElMessage.error(`加载封禁名单失败：${errMsg(e)}`)
  } finally {
    loadingBans.value = false
  }
}

async function refreshWhitelist(): Promise<void> {
  if (!instanceId.value) return
  loadingWhitelist.value = true
  try {
    const state = await getWhitelist(instanceId.value)
    whitelist.value = state?.entries ?? []
    whitelistEnabled.value = state?.enabled === true
  } catch (e) {
    ElMessage.error(`加载白名单失败：${errMsg(e)}`)
  } finally {
    loadingWhitelist.value = false
  }
}

/** 通用二次确认包装：返回 true 表示用户确认 */
async function confirmDanger(title: string, message: string, confirmText = '确认执行'): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, {
      type: 'warning',
      confirmButtonText: confirmText,
      cancelButtonText: '取消',
      confirmButtonClass: 'el-button--danger'
    })
    return true
  } catch {
    return false
  }
}

async function onKick(row: OnlinePlayer): Promise<void> {
  if (!instanceId.value) return
  const reason = await ElMessageBox.prompt(
    `即将把玩家「${row.name}」踢下线。可填写原因（可留空）。`,
    '踢出玩家',
    {
      type: 'warning',
      confirmButtonText: '踢出',
      cancelButtonText: '取消',
      inputPlaceholder: '踢出原因（可空）'
    }
  ).catch(() => null)
  if (!reason) return
  try {
    await kickPlayer(instanceId.value, row.name, reason.value || undefined)
    ElMessage.success(`已踢出 ${row.name}`)
    await refreshOnline()
  } catch (e) {
    ElMessage.error(`踢出失败：${errMsg(e)}`)
  }
}

function openBan(row: OnlinePlayer | null): void {
  banForm.playerName = row?.name ?? ''
  banForm.minutes = 0
  banForm.reason = ''
  banDialog.value = true
}

async function doBan(): Promise<void> {
  if (!instanceId.value) return
  if (!banForm.playerName.trim()) {
    ElMessage.warning('玩家名不能为空')
    return
  }
  banning.value = true
  try {
    await banPlayer(instanceId.value, {
      playerName: banForm.playerName.trim(),
      reason: banForm.reason || undefined,
      minutes: banForm.minutes || 0
    })
    ElMessage.success(`已封禁 ${banForm.playerName}`)
    banDialog.value = false
    if (activeTab.value === 'bans') await refreshBans()
    await refreshOnline()
  } catch (e) {
    ElMessage.error(`封禁失败：${errMsg(e)}`)
  } finally {
    banning.value = false
  }
}

async function onUnban(row: BanRecord): Promise<void> {
  if (!instanceId.value) return
  const name = playerNameOf(row)
  const ok = await confirmDanger(
    '解封确认',
    `确认将「${name}」从封禁名单移除（pardon）？该玩家将立即可以重新连接。`,
    '解封'
  )
  if (!ok) return
  try {
    await unbanPlayer(instanceId.value, name)
    ElMessage.success(`已解封 ${name}`)
    await refreshBans()
  } catch (e) {
    ElMessage.error(`解封失败：${errMsg(e)}`)
  }
}

async function onOp(row: OnlinePlayer): Promise<void> {
  if (!instanceId.value) return
  const ok = await confirmDanger(
    '授予 OP 确认',
    `即将把「${row.name}」设为服务器管理员（OP）。OP 拥有完全控制权限，包括停服与执行任意命令，请确认对方可信。`,
    '授予 OP'
  )
  if (!ok) return
  try {
    await opPlayer(instanceId.value, row.name)
    ElMessage.success(`已授予 ${row.name} OP 权限`)
    await refreshOnline()
  } catch (e) {
    ElMessage.error(`授予 OP 失败：${errMsg(e)}`)
  }
}

async function onDeop(row: OnlinePlayer): Promise<void> {
  if (!instanceId.value) return
  const ok = await confirmDanger('撤销 OP 确认', `确认撤销「${row.name}」的管理员权限？`, '撤销 OP')
  if (!ok) return
  try {
    await deopPlayer(instanceId.value, row.name)
    ElMessage.success(`已撤销 ${row.name} 的 OP`)
    await refreshOnline()
  } catch (e) {
    ElMessage.error(`撤销 OP 失败：${errMsg(e)}`)
  }
}

async function onWhitelistToggle(row: OnlinePlayer): Promise<void> {
  if (!instanceId.value) return
  try {
    if (row.isWhitelisted) {
      const ok = await confirmDanger(
        '移出白名单确认',
        `确认将「${row.name}」移出白名单？若白名单已开启，该玩家下次连接会被拒绝。`,
        '移出白名单'
      )
      if (!ok) return
      await removeWhitelist(instanceId.value, row.name)
      ElMessage.success(`已移出白名单：${row.name}`)
    } else {
      await addWhitelist(instanceId.value, row.name)
      ElMessage.success(`已加入白名单：${row.name}`)
    }
    await refreshOnline()
    if (activeTab.value === 'whitelist') await refreshWhitelist()
  } catch (e) {
    ElMessage.error(`白名单操作失败：${errMsg(e)}`)
  }
}

async function onAddWhitelist(): Promise<void> {
  if (!instanceId.value || !newWhitelistName.value.trim()) return
  const name = newWhitelistName.value.trim()
  try {
    await addWhitelist(instanceId.value, name)
    ElMessage.success(`已加入白名单：${name}`)
    newWhitelistName.value = ''
    await refreshWhitelist()
  } catch (e) {
    ElMessage.error(`添加失败：${errMsg(e)}`)
  }
}

async function onRemoveWhitelist(row: WhitelistEntry): Promise<void> {
  if (!instanceId.value) return
  const ok = await confirmDanger(
    '移出白名单确认',
    `确认将「${row.name}」移出白名单？若白名单已开启，该玩家下次连接会被拒绝。`,
    '移出白名单'
  )
  if (!ok) return
  try {
    await removeWhitelist(instanceId.value, row.name)
    ElMessage.success(`已移出：${row.name}`)
    await refreshWhitelist()
  } catch (e) {
    ElMessage.error(`移除失败：${errMsg(e)}`)
  }
}

async function onWhitelistSwitch(value: boolean | string | number): Promise<void> {
  if (!instanceId.value) return
  const enabled = Boolean(value)
  const ok = await confirmDanger(
    enabled ? '开启白名单确认' : '关闭白名单确认',
    enabled
      ? '开启白名单后，仅白名单内的玩家可以进入服务器，其余玩家会被拒绝连接。确认开启？'
      : '关闭白名单后，任何玩家都可以加入服务器。确认关闭？',
    enabled ? '开启' : '关闭'
  )
  if (!ok) {
    whitelistEnabled.value = !enabled
    return
  }
  whitelistEnabledLoading.value = true
  try {
    await setWhitelistEnabled(instanceId.value, enabled)
    ElMessage.success(enabled ? '白名单已开启' : '白名单已关闭')
  } catch (e) {
    whitelistEnabled.value = !enabled
    ElMessage.error(`切换失败：${errMsg(e)}`)
  } finally {
    whitelistEnabledLoading.value = false
  }
}

watch(
  [instanceId, activeTab],
  () => {
    if (activeTab.value === 'online') void refreshOnline()
    if (activeTab.value === 'bans') void refreshBans()
    if (activeTab.value === 'whitelist') void refreshWhitelist()
  },
  { immediate: true }
)

usePolling(
  () => {
    if (activeTab.value === 'online') return refreshOnline()
  },
  5000,
  () => activeTab.value === 'online'
)
</script>

<style scoped>
.mc-page {
  padding: var(--platform-content-padding);
}

.player-tabs {
  margin-top: -4px;
}

.tab-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.player-cell {
  display: flex;
  align-items: center;
  gap: 7px;
}

.player-avatar {
  background: var(--platform-surface-3);
  font-size: 11px;
}

.player-name {
  font-weight: 500;
}

.mono {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
}

.form-tip {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
