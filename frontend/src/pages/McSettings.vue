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

    <McPageHeader title="服务器配置" description="编辑 server.properties；带「需重启生效」标记的键必须重启服务器才会生效">
      <template #actions>
        <el-tag v-if="pendingRestart" type="warning" size="small" effect="dark">有改动待重启生效</el-tag>
        <el-button size="small" :loading="loading" @click="load">重新加载</el-button>
        <el-button
          size="small"
          type="primary"
          :disabled="!instanceId || dirtyCount === 0"
          :loading="saving"
          @click="onSave"
        >
          保存改动<template v-if="dirtyCount">（{{ dirtyCount }}）</template>
        </el-button>
      </template>
    </McPageHeader>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
      title="服务端每次启动都会重写 server.properties（注释会被丢弃，缺失键会补默认值），本页按 key/value 语义读写，不做行序 diff"
    />

    <!-- 高危：online-mode 单独置顶 -->
    <el-card shadow="never" class="danger-card">
      <template #header>
        <div class="card-header">
          <span class="danger-title">高危配置</span>
          <span class="section-kicker">HIGH RISK</span>
        </div>
      </template>

      <div class="high-risk-row">
        <div class="hr-info">
          <div class="hr-label">
            <code>online-mode</code>
            <el-tag type="danger" size="small" effect="dark">高危</el-tag>
            <el-tag type="warning" size="small" effect="plain">需重启生效</el-tag>
          </div>
          <div class="hr-desc">
            开启时服务端会向 Mojang 校验正版账号。关闭后任何人都能使用任意用户名进入（冒名风险），
            且 <b>UUID 规则会改变</b>：离线模式使用 <code>OfflinePlayer:&lt;name&gt;</code> 的 MD5，
            已有的正版玩家存档（按正版 UUID 存储）将不再被识别。修改后服务器会拒绝所有玩家的现有身份。
          </div>
          <div class="hr-current">
            当前值：
            <el-tag :type="currentOnlineMode ? 'success' : 'danger'" size="small">
              {{ currentOnlineMode ? 'true（正版校验开启）' : 'false（离线模式，无校验）' }}
            </el-tag>
          </div>
        </div>
        <div class="hr-switch">
          <el-switch
            v-model="onlineModeDraft"
            :disabled="!instanceId"
            active-text="true"
            inactive-text="false"
            inline-prompt
            style="--el-switch-on-color: var(--el-color-danger)"
            @change="onOnlineModeChange"
          />
        </div>
      </div>
    </el-card>

    <!-- 属性表单 -->
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>server.properties</span>
          <div class="header-tools">
            <el-input
              v-model="keyword"
              size="small"
              placeholder="过滤键名或说明"
              clearable
              style="width: 220px"
            />
            <el-switch v-model="onlyRestart" size="small" active-text="仅看需重启项" />
          </div>
        </div>
      </template>

      <div v-loading="loading">
        <div v-for="group in groupedProperties" :key="group.name" class="prop-group">
          <div class="group-title">
            <span>{{ group.name }}</span>
            <span class="group-count">{{ group.items.length }}</span>
          </div>

          <el-form label-width="210px" size="small" class="prop-form">
            <el-form-item v-for="prop in group.items" :key="prop.key" :class="{ 'is-high-risk': isHighRisk(prop) }">
              <template #label>
                <div class="prop-label">
                  <code :class="{ 'key-high-risk': isHighRisk(prop) }">{{ prop.key }}</code>
                  <el-tag v-if="requiresRestart(prop)" type="warning" size="small" effect="plain" class="tag-mini">
                    需重启生效
                  </el-tag>
                  <el-tag v-if="isHighRisk(prop)" type="danger" size="small" effect="dark" class="tag-mini">
                    高危
                  </el-tag>
                </div>
              </template>

              <div class="prop-control">
                <!-- 布尔值 -->
                <el-switch
                  v-if="isBooleanProp(prop)"
                  :model-value="getDraft(prop)"
                  :disabled="!instanceId"
                  active-text="true"
                  inactive-text="false"
                  inline-prompt
                  @update:model-value="(v: any) => setDraft(prop, String(Boolean(v)))"
                />
                <!-- 枚举值 -->
                <el-select
                  v-else-if="prop.options && prop.options.length"
                  :model-value="getDraft(prop)"
                  :disabled="!instanceId"
                  style="width: 100%"
                  @update:model-value="(v: any) => setDraft(prop, String(v))"
                >
                  <el-option v-for="opt in prop.options" :key="opt" :label="opt" :value="opt" />
                  <el-option
                    v-if="getDraft(prop) && !prop.options.includes(getDraft(prop))"
                    :label="getDraft(prop)"
                    :value="getDraft(prop)"
                  />
                </el-select>
                <!-- 文本 -->
                <el-input
                  v-else
                  :model-value="getDraft(prop)"
                  :disabled="!instanceId"
                  :type="isSecretProp(prop) ? 'password' : 'text'"
                  :show-password="isSecretProp(prop)"
                  @update:model-value="(v: string) => setDraft(prop, v)"
                />
              </div>

              <div class="prop-meta">
                <span v-if="prop.description">{{ prop.description }}</span>
                <span v-if="prop.defaultValue !== undefined && prop.defaultValue !== null" class="prop-default">
                  默认：<code>{{ prop.defaultValue }}</code>
                </span>
                <span v-if="isDirty(prop)" class="prop-dirty">● 已修改</span>
              </div>
            </el-form-item>
          </el-form>
        </div>

        <el-empty v-if="!allProperties.length && !loading" description="暂无配置项" :image-size="60" />
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getServerProperties,
  saveServerProperties,
  type ServerPropertyDef,
  type ServerPropertiesState
} from '@/api/mc'
import { useInstanceId, errMsg } from '@/composables/useInstance'

const instanceId = useInstanceId()

const loading = ref(false)
const saving = ref(false)
const keyword = ref('')
const onlyRestart = ref(false)

const allProperties = ref<ServerPropertyDef[]>([])
const original = reactive<Record<string, string>>({})
const draft = reactive<Record<string, string>>({})
const pendingRestart = ref(false)

/** 后端未声明时的本地兜底：这些键只在启动时读取，必须重启 */
const RESTART_KEYS_FALLBACK = new Set([
  'server-port',
  'server-ip',
  'level-name',
  'level-seed',
  'level-type',
  'generator-settings',
  'max-players',
  'view-distance',
  'simulation-distance',
  'online-mode',
  'motd',
  'enable-rcon',
  'rcon.port',
  'rcon.password',
  'enable-query',
  'query.port',
  'server-id',
  'white-list',
  'prevent-proxy-connections',
  'network-compression-threshold'
])

/** 高危键（后端声明优先，本地兜底） */
const HIGH_RISK_KEYS_FALLBACK = new Set(['online-mode', 'enable-rcon', 'rcon.password'])
const highRiskKeys = ref<string[]>([])
const restartKeys = ref<string[]>([])

const onlineModeDraft = ref(false)
const currentOnlineMode = computed(() => original['online-mode'] === 'true')

function requiresRestart(prop: ServerPropertyDef): boolean {
  if (prop.requiresRestart) return true
  if (restartKeys.value.includes(prop.key)) return true
  return RESTART_KEYS_FALLBACK.has(prop.key)
}

function isHighRisk(prop: ServerPropertyDef): boolean {
  if (prop.highRisk) return true
  if (highRiskKeys.value.includes(prop.key)) return true
  return HIGH_RISK_KEYS_FALLBACK.has(prop.key)
}

const SECRET_KEYS = new Set(['rcon.password', 'management-server-secret', 'resource-pack-sha1'])

function isSecretProp(prop: ServerPropertyDef): boolean {
  return SECRET_KEYS.has(prop.key) || /password|secret|token/i.test(prop.key)
}

function isBooleanProp(prop: ServerPropertyDef): boolean {
  const v = draft[prop.key] ?? prop.value
  return v === 'true' || v === 'false'
}

function getDraft(prop: ServerPropertyDef): string {
  return draft[prop.key] ?? prop.value ?? ''
}

function setDraft(prop: ServerPropertyDef, value: string): void {
  draft[prop.key] = value
}

function isDirty(prop: ServerPropertyDef): boolean {
  return (draft[prop.key] ?? '') !== (original[prop.key] ?? '')
}

const dirtyKeys = computed(() =>
  allProperties.value.filter((p) => isDirty(p)).map((p) => p.key)
)
const dirtyCount = computed(() => dirtyKeys.value.length)

const filteredProperties = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return allProperties.value.filter((p) => {
    if (onlyRestart.value && !requiresRestart(p)) return false
    if (!kw) return true
    return (
      p.key.toLowerCase().includes(kw) ||
      (p.description ?? '').toLowerCase().includes(kw)
    )
  })
})

const groupedProperties = computed(() => {
  const map = new Map<string, ServerPropertyDef[]>()
  for (const prop of filteredProperties.value) {
    const group = prop.group || '其他'
    if (!map.has(group)) map.set(group, [])
    map.get(group)!.push(prop)
  }
  return [...map.entries()].map(([name, items]) => ({ name, items }))
})

/** 归一化后端两种返回形态：[def] 或 { key: value } */
function normalize(state: ServerPropertiesState | undefined): ServerPropertyDef[] {
  if (!state) return []
  const raw = state.properties
  if (Array.isArray(raw)) return raw as ServerPropertyDef[]
  if (raw && typeof raw === 'object') {
    return Object.entries(raw as Record<string, string>).map(([key, value]) => ({
      key,
      value: String(value ?? ''),
      requiresRestart: RESTART_KEYS_FALLBACK.has(key)
    }))
  }
  return []
}

async function load(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    const state = await getServerProperties(instanceId.value)
    const props = normalize(state)

    // 后端返回的 restartRequiredKeys / highRiskKeys 覆盖本地兜底
    restartKeys.value = state?.restartRequiredKeys ?? []
    highRiskKeys.value = state?.highRiskKeys ?? []

    // 重新排序：高危与需重启项靠前，便于用户识别
    allProperties.value = [...props].sort((a, b) => {
      const rank = (p: ServerPropertyDef) => (isHighRisk(p) ? 0 : requiresRestart(p) ? 1 : 2)
      return rank(a) - rank(b) || a.key.localeCompare(b.key)
    })

    for (const key of Object.keys(original)) delete original[key]
    for (const key of Object.keys(draft)) delete draft[key]
    for (const prop of props) {
      original[prop.key] = prop.value ?? ''
      draft[prop.key] = prop.value ?? ''
    }
    onlineModeDraft.value = original['online-mode'] === 'true'
    pendingRestart.value = Boolean(state?.pendingRestart)
  } catch (e) {
    ElMessage.error(`加载配置失败：${errMsg(e)}`)
  } finally {
    loading.value = false
  }
}

/** online-mode 单独走高危确认 */
async function onOnlineModeChange(value: boolean | string | number): Promise<void> {
  const next = Boolean(value)
  if (next === currentOnlineMode.value) {
    // 恢复原值，仅清掉草稿
    delete draft['online-mode']
    onlineModeDraft.value = currentOnlineMode.value
    return
  }
  try {
    await ElMessageBox.confirm(
      `即将把 online-mode 从 ${currentOnlineMode.value} 改为 ${next}。\n\n` +
        (next
          ? '开启正版校验后将拒绝所有非正版客户端连接；离线模式账号的 UUID 与正版不同，相关玩家数据会“丢失”（实际是另一个 UUID）。'
          : '关闭正版校验后，任何人可用任意用户名进入服务器，存在冒名与封禁绕过风险；现有正版玩家按正版 UUID 存储的存档将不再被识别。') +
        '\n\n该配置需要重启服务器才能生效。确认修改？',
      '⚠ online-mode 高危变更',
      {
        type: 'error',
        confirmButtonText: '我已知晓风险，确认修改',
        cancelButtonText: '取消',
        dangerouslyUseHTMLString: false,
        customClass: 'mc-online-mode-box'
      }
    )
    draft['online-mode'] = String(next)
  } catch {
    onlineModeDraft.value = currentOnlineMode.value
    delete draft['online-mode']
  }
}

async function onSave(): Promise<void> {
  if (!instanceId.value || !dirtyCount.value) return

  const changes: Record<string, string> = {}
  for (const key of dirtyKeys.value) changes[key] = draft[key] ?? ''

  const touchedRestart = dirtyKeys.value.filter((k) => {
    const prop = allProperties.value.find((p) => p.key === k)
    return prop ? requiresRestart(prop) : RESTART_KEYS_FALLBACK.has(k)
  })

  const ok = await ElMessageBox.confirm(
    `将保存 ${dirtyCount.value} 项改动：\n\n${dirtyKeys.value.join(', ')}\n\n` +
      (touchedRestart.length
        ? `其中 ${touchedRestart.length} 项【需重启生效】：${touchedRestart.join(', ')}\n保存后服务器当前运行状态不会改变。`
        : '所改动项均可在下次重启后自然生效（当前运行状态不受影响）。'),
    '保存 server.properties',
    { type: 'warning', confirmButtonText: '保存', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return

  // online-mode 额外一次确认（保存动作本身再确认一遍）
  if (changes['online-mode'] !== undefined && changes['online-mode'] !== original['online-mode']) {
    const ok2 = await ElMessageBox.confirm(
      '再次确认：你正在修改 online-mode（高危项）。保存后需要重启服务器才会生效，且会改变玩家身份识别方式。',
      'online-mode 二次确认',
      { type: 'error', confirmButtonText: '确认保存', cancelButtonText: '取消' }
    ).catch(() => false)
    if (!ok2) return
  }

  saving.value = true
  try {
    const result = await saveServerProperties(instanceId.value, changes, {
      confirmHighRisk: changes['online-mode'] !== undefined
    })
    ElMessage.success(
      result?.requiresRestart
        ? `已保存；${(result.changedKeys ?? dirtyKeys.value).join(', ')} 需重启服务器生效`
        : '配置已保存'
    )
    await load()
  } catch (e) {
    ElMessage.error(`保存失败：${errMsg(e)}`)
  } finally {
    saving.value = false
  }
}

watch(instanceId, () => void load(), { immediate: true })
</script>

<style scoped>
.mc-page {
  padding: var(--platform-content-padding);
}

.danger-card {
  margin-bottom: 12px;
  border-color: rgba(240, 100, 106, 0.45) !important;
  background: linear-gradient(180deg, rgba(240, 100, 106, 0.07), transparent);
}

.danger-title {
  color: var(--el-color-danger);
  font-weight: 600;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.header-tools {
  display: flex;
  align-items: center;
  gap: 12px;
}

.high-risk-row {
  display: flex;
  gap: 20px;
  align-items: flex-start;
}

.hr-info {
  flex: 1;
}

.hr-label {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.hr-label code {
  font-family: var(--el-font-family-mono);
  font-size: 14px;
  font-weight: 600;
  color: var(--el-color-danger);
}

.hr-desc {
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--el-text-color-regular);
}

.hr-desc code {
  font-family: var(--el-font-family-mono);
  background: var(--platform-surface-0);
  padding: 1px 4px;
  border-radius: 3px;
}

.hr-current {
  margin-top: 10px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.hr-switch {
  padding-top: 4px;
}

.prop-group {
  margin-bottom: 18px;
}

.group-title {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
  margin-bottom: 8px;
  border-bottom: 1px dashed var(--platform-line);
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-secondary);
}

.group-count {
  font-size: 11px;
  font-weight: 400;
  color: var(--el-text-color-placeholder);
}

.prop-form :deep(.el-form-item) {
  margin-bottom: 14px;
  align-items: flex-start;
}

.prop-form :deep(.el-form-item.is-high-risk) {
  padding: 6px 10px;
  border-radius: 5px;
  background: rgba(240, 100, 106, 0.07);
}

.prop-label {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
  justify-content: flex-end;
  line-height: 1.4;
}

.prop-label code {
  font-family: var(--el-font-family-mono);
  font-size: 12px;
  color: var(--el-text-color-regular);
  word-break: break-all;
}

.prop-label code.key-high-risk {
  color: var(--el-color-danger);
  font-weight: 600;
}

.tag-mini {
  font-size: 10px;
  height: 17px;
  padding: 0 4px;
}

.prop-control {
  flex: 1;
  min-width: 200px;
}

.prop-meta {
  width: 100%;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 3px;
  font-size: 11.5px;
  color: var(--el-text-color-placeholder);
  line-height: 1.6;
}

.prop-default code {
  font-family: var(--el-font-family-mono);
}

.prop-dirty {
  color: var(--el-color-warning);
  font-weight: 600;
}
</style>
