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

    <McPageHeader title="备份" description="世界与插件配置备份、恢复与删除">
      <template #actions>
        <el-button size="small" type="primary" :loading="creating" :disabled="!instanceId" @click="openCreate">
          创建备份
        </el-button>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
      </template>
    </McPageHeader>

    <el-alert
      type="warning"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
      title="在线备份会自动执行 save-off → save-all flush → 打包 → save-on；save-on 在 finally 中保证执行，异常也会恢复自动保存"
    />

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>备份列表（{{ backups.length }}）</span>
          <span class="section-kicker">BACKUPS</span>
        </div>
      </template>

      <el-table :data="backups" size="small" stripe v-loading="loading" empty-text="尚无备份">
        <el-table-column label="名称" min-width="200">
          <template #default="{ row }">
            <div class="name-cell">
              <el-icon class="name-icon"><FolderOpened /></el-icon>
              <span>{{ row.name }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="世界" width="140">
          <template #default="{ row }">{{ row.worldName || '—' }}</template>
        </el-table-column>
        <el-table-column label="包含" min-width="180">
          <template #default="{ row }">
            <div class="includes">
              <el-tag
                v-for="item in row.includes ?? []"
                :key="item"
                size="small"
                effect="plain"
                type="info"
              >
                {{ item }}
              </el-tag>
              <span v-if="!(row.includes && row.includes.length)">—</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="大小" width="110">
          <template #default="{ row }">{{ formatBytes(row.sizeBytes) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.status)" size="small">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="175">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="warning" plain @click="onRestore(as<BackupEntry>(row))">恢复</el-button>
            <el-button size="small" type="danger" plain @click="onDelete(as<BackupEntry>(row))">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 创建备份弹窗 -->
    <el-dialog v-model="createDialog" title="创建备份" width="480px" append-to-body>
      <el-form label-width="90px" size="small">
        <el-form-item label="备份名称">
          <el-input v-model="createForm.name" placeholder="留空则自动按时间命名" />
        </el-form-item>
        <el-form-item label="包含内容">
          <el-checkbox-group v-model="createForm.includes">
            <el-checkbox value="world">世界存档 world/</el-checkbox>
            <el-checkbox value="plugins">插件 plugins/</el-checkbox>
            <el-checkbox value="config">配置 config/</el-checkbox>
            <el-checkbox value="properties">server.properties</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
      </el-form>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="登录/权限数据（LuckPerms 等插件库）在 plugins/ 内，建议一并备份；world/session.lock 会被自动排除"
      />
      <template #footer>
        <el-button @click="createDialog = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="doCreate">开始备份</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { FolderOpened } from '@element-plus/icons-vue'
import McPageHeader from '@/components/McPageHeader.vue'
import {
  getBackups,
  createBackup,
  restoreBackup,
  deleteBackup,
  type BackupEntry
} from '@/api/mc'
import { useInstanceId, formatBytes, formatTime, errMsg } from '@/composables/useInstance'
import { as } from '@/utils/types'

const instanceId = useInstanceId()

const backups = ref<BackupEntry[]>([])
const loading = ref(false)
const creating = ref(false)
const createDialog = ref(false)

const createForm = reactive({
  name: '',
  includes: ['world', 'plugins', 'properties'] as string[]
})

function statusLabel(status?: string): string {
  switch ((status ?? '').toLowerCase()) {
    case 'success':
    case 'completed':
      return '成功'
    case 'running':
    case 'pending':
      return '进行中'
    case 'failed':
    case 'error':
      return '失败'
    default:
      return status || '未知'
  }
}

function statusTag(status?: string): 'success' | 'warning' | 'danger' | 'info' {
  switch ((status ?? '').toLowerCase()) {
    case 'success':
    case 'completed':
      return 'success'
    case 'running':
    case 'pending':
      return 'warning'
    case 'failed':
    case 'error':
      return 'danger'
    default:
      return 'info'
  }
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    backups.value = (await getBackups(instanceId.value)) ?? []
  } catch (e) {
    ElMessage.error(`加载备份列表失败：${errMsg(e)}`)
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  createForm.name = ''
  createForm.includes = ['world', 'plugins', 'properties']
  createDialog.value = true
}

async function doCreate(): Promise<void> {
  if (!instanceId.value) return
  if (!createForm.includes.length) {
    ElMessage.warning('至少选择一项要备份的内容')
    return
  }
  creating.value = true
  try {
    await createBackup(instanceId.value, {
      name: createForm.name || undefined,
      includes: createForm.includes
    })
    ElMessage.success('备份任务已提交')
    createDialog.value = false
    await refresh()
  } catch (e) {
    ElMessage.error(`创建备份失败：${errMsg(e)}`)
  } finally {
    creating.value = false
  }
}

async function onRestore(row: BackupEntry): Promise<void> {
  if (!instanceId.value) return
  const id = row.id ?? row.name

  // 恢复是高危不可逆操作：三段式确认，最后要求手打备份名称
  try {
    await ElMessageBox.confirm(
      `即将用备份「${row.name}」覆盖当前世界数据。\n\n` +
        '当前世界将被完全替换，且此操作不可撤销。建议先对当前状态再创建一次备份。',
      '⚠ 恢复备份（1/3）',
      { type: 'error', confirmButtonText: '继续', cancelButtonText: '取消' }
    )
    await ElMessageBox.confirm(
      '恢复期间请确保没有玩家在线（否则可能造成区块损坏），并且服务器将停止再重新启动。\n\n确认继续？',
      '⚠ 恢复备份（2/3）',
      { type: 'error', confirmButtonText: '继续', cancelButtonText: '取消' }
    )
    await ElMessageBox.prompt(
      `请在下方输入备份名称「${row.name}」以确认本次覆盖操作。`,
      '⚠ 恢复备份（3/3）',
      {
        type: 'error',
        confirmButtonText: '执行恢复',
        cancelButtonText: '取消',
        inputPlaceholder: row.name,
        inputValidator: (value: string) => (value === row.name ? true : '输入与备份名称不一致')
      }
    )
  } catch {
    return
  }

  try {
    await restoreBackup(instanceId.value, String(id))
    ElMessage.success(`已提交恢复任务：${row.name}`)
    await refresh()
  } catch (e) {
    ElMessage.error(`恢复失败：${errMsg(e)}`)
  }
}

async function onDelete(row: BackupEntry): Promise<void> {
  if (!instanceId.value) return
  const id = row.id ?? row.name
  try {
    await ElMessageBox.confirm(
      `确认删除备份「${row.name}」？删除后备份文件不可恢复。`,
      '删除备份',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await deleteBackup(instanceId.value, String(id))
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

.name-icon {
  color: var(--platform-cyan);
}

.includes {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
</style>
