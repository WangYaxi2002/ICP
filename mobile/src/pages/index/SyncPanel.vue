<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ChevronRight, Cloud, CloudAlert, CloudOff, LoaderCircle, X } from 'lucide-vue-next'
import { ApiError } from '../../../shared/api'
import { ledger, locale, problem, tr } from '../../../shared/i18n'
import { syncStatus } from '../../../shared/offline'

const props = defineProps<{ label: string; username: string; writable: boolean }>()
type Action = 'connect' | 'sync' | 'skip' | 'import' | 'keepLocal' | 'useCloud' | 'toggleAuto'
const emit = defineEmits<(event: Action) => void>()
const panel = ref<'' | 'details' | 'import' | 'confirm'>('')
const local = computed(() => syncStatus.state === 'local')
const busy = computed(() => syncStatus.state === 'syncing')
const canWrite = computed(() => !ledger || props.writable)
const conflict = computed(() => syncStatus.conflict)
const issue = computed(() => syncStatus.issue && problem(new ApiError(0, syncStatus.issue)))
const importing = computed(() =>
  !local.value && syncStatus.importCount > 0 && (syncStatus.offerImport || panel.value === 'import'),
)
const state = computed(() => ({
  local: tr('仅存本机', 'On this device'),
  manual: tr('手动同步', 'Manual sync'),
  offline: tr('离线', 'Offline'),
  syncing: tr('同步中', 'Syncing'),
  synced: tr('已同步', 'Synced'),
  conflict: tr('同步冲突', 'Sync conflict'),
  error: tr('同步失败', 'Sync failed'),
})[syncStatus.state])
const pending = computed(() => tr(`${syncStatus.pending} 项待同步`, `${syncStatus.pending} pending`))
const lastSync = computed(() => syncStatus.lastSync
  ? tr('上次同步 ', 'Last sync ') + new Date(syncStatus.lastSync).toLocaleString(
    locale.value, { dateStyle: 'short', timeStyle: 'short' },
  )
  : tr('尚未同步', 'Never synced'))
const title = computed(() => importing.value
  ? tr('导入本机数据？', 'Import local data?')
  : panel.value === 'confirm' ? tr('使用云端版本？', 'Use the cloud version?') : state.value)
const resolution = computed(() => {
  if (!conflict.value?.canForce)
    return tr('此冲突无法强制覆盖。关闭面板即可保留待同步数据。', 'This change cannot be forced. Close the panel to keep it pending.')
  if (conflict.value.local == null)
    return tr('选择「保留本机」将重试删除云端的这条记录。', '“Keep local” will retry deleting this record from the cloud.')
  return tr('选择「保留本机」只会重试当前冲突项。', '“Keep local” retries only this conflicting change.')
})

function act(action: Action) {
  if (busy.value) return
  if (action !== 'toggleAuto') panel.value = ''
  emit(action)
}
function close() {
  if (importing.value) act('skip')
  else panel.value = panel.value === 'confirm' ? 'details' : ''
}
function back(event: Event) {
  if (panel.value || importing.value) {
    event.preventDefault()
    close()
  }
}
onMounted(() => window.addEventListener('icp:back', back, true))
onUnmounted(() => window.removeEventListener('icp:back', back, true))
watch([() => props.username, () => props.label], () => { panel.value = '' })
watch([conflict, () => conflict.value?.count, () => syncStatus.pending], () => {
  if (panel.value === 'confirm') panel.value = 'details'
})

function describe(value: unknown, device = false) {
  if (value == null) return device ? tr('已删除', 'Deleted') : tr('记录已不存在', 'Record no longer exists')
  const row = value as Record<string, unknown>
  const types: Record<string, string> = {
    INCOME: tr('收入', 'Income'), EXPENSE: tr('支出', 'Expense'), TRANSFER: tr('转账', 'Transfer'),
  }
  const fields = [
    row.date, row.name, types[String(row.type)], row.amount != null && `¥${row.amount}`,
    row.accountName, row.toAccountName && `→ ${row.toAccountName}`, row.categoryName, row.projectName,
    row.archived && tr('已归档', 'Archived'), row.kg != null && `${row.kg} kg`, row.note,
  ]
  if (row.openingBalance != null) fields.push(tr('期初 ', 'Opening ') + '¥' + row.openingBalance)
  if (row.budget != null) fields.push(tr('预算 ', 'Budget ') + '¥' + row.budget)
  if (row.heightCm != null) fields.push(`${row.heightCm} cm`)
  if (row.goal) {
    const goal = row.goal as Record<string, unknown>
    fields.push(`${goal.startKg} → ${goal.targetKg} kg`, goal.targetDate)
  }
  return fields.filter(Boolean).join(' · ') || tr('未设置', 'Not set')
}
</script>

<template>
  <view
    class="sync-strip"
    data-testid="sync-status"
    :data-state="syncStatus.state"
    :data-pending="syncStatus.pending"
  >
    <button class="sync-info" data-testid="sync-details" @click="panel = 'details'">
      <LoaderCircle v-if="busy" class="icp-spin" :size="17" />
      <CloudAlert v-else-if="conflict || syncStatus.issue" :size="18" />
      <CloudOff v-else-if="local || syncStatus.state === 'offline'" :size="18" />
      <Cloud v-else :size="18" />
      <text aria-live="polite">{{ state }}{{ syncStatus.pending ? ' · ' + pending : '' }}</text>
      <ChevronRight :size="14" />
    </button>
    <button v-if="local" class="sync-action" data-testid="connect-cloud" @click="act('connect')">
      {{ tr('登录同步', 'Sign in to sync') }}
    </button>
    <button v-else-if="conflict" class="sync-action" @click="panel = 'details'">
      {{ tr('查看冲突', 'Review') }}
    </button>
    <button v-else class="sync-action" data-testid="sync-now" :disabled="busy" @click="act('sync')">
      {{ tr('同步', 'Sync') }}
    </button>
  </view>
  <view v-if="panel || importing" class="icp-overlay" @click.self="close">
    <view class="icp-card sync-panel" role="dialog" aria-modal="true" :aria-label="title">
      <button class="icp-circle icp-x" data-testid="close-sync" :aria-label="tr('关闭', 'Close')" @click="close">
        <X :size="19" />
      </button>
      <view class="icp-name">{{ title }}</view>
      <view v-if="local">
        {{ tr('数据只保存在这台设备上。登录后可选择导入本机数据。', 'Your data stays on this device. You can import it after signing in.') }}
      </view>
      <template v-else>
        <view class="sync-target">
          <view>{{ tr('账号', 'Account') }} · {{ username }}</view>
          <view v-if="ledger">{{ tr('企业账本', 'Enterprise ledger') }} · {{ label }}</view>
        </view>
        <view v-if="!canWrite">{{ tr('当前账本只读，无法上传本机数据。', 'This ledger is read-only. You cannot upload local data.') }}</view>
        <template v-if="importing">
          <view>{{ ledger
            ? tr('只复制共享账本中缺少的数据，沿用同名资料，跳过已有流水。', 'Copy only missing data to the shared ledger. Reuse matching names and skip existing entries.')
            : tr('只复制该账号缺少的数据，保留已有日期的打卡记录和现有设置。', 'Copy only missing data to this account. Keep existing check-ins and settings.')
          }}</view>
          <view>{{ tr(
            `本机原有的 ${syncStatus.importCount} 项数据会保留。也可以稍后点同步状态栏导入。`,
            `All ${syncStatus.importCount} items will stay on this device. You can also import later from the sync bar.`,
          ) }}</view>
          <button class="icp-submit" data-testid="import-local" :disabled="busy || !canWrite" @click="act('import')">
            {{ tr('导入本机数据', 'Import local data') }}
          </button>
          <button class="icp-text" data-testid="skip-import" :disabled="busy" @click="act('skip')">
            {{ tr('暂不导入', 'Not now') }}
          </button>
        </template>
        <template v-else-if="panel === 'confirm' && conflict">
          <view class="icp-error" role="alert">{{ tr(
            `将放弃这条记录的本机更改和直接依赖它的更改（共 ${conflict.count} 项），并使用云端数据。其他待同步操作会保留。此操作无法撤销。`,
            `Discard changes to this record and any that depend directly on it (${conflict.count} in total). Other pending changes will be kept. This cannot be undone.`,
          ) }}</view>
          <button class="icp-submit sync-danger" data-testid="confirm-cloud" :disabled="busy" @click="act('useCloud')">
            {{ tr('确认使用云端', 'Use cloud version') }}
          </button>
          <button class="icp-text" @click="close">{{ tr('取消', 'Cancel') }}</button>
        </template>
        <template v-else>
          <view>{{ pending }} · {{ lastSync }}</view>
          <view>
            <button
              class="sync-auto"
              data-testid="auto-sync"
              role="switch"
              :aria-checked="syncStatus.auto"
              :disabled="busy"
              @click="act('toggleAuto')"
            >
              {{ tr('自动云同步', 'Automatic cloud sync') }}
              <view class="sync-switch" :class="{ on: syncStatus.auto }"></view>
            </button>
            <view class="icp-hint">{{ tr(
              '开启后，应用在前台时、保存更改后和恢复联网时自动同步。关闭后需手动同步。',
              'Sync while the app is open, after saving and when back online. Turn off to sync manually.',
            ) }}</view>
          </view>
          <template v-if="conflict">
            <view class="sync-record">
              <strong>{{ tr('本机', 'Device') }}</strong>{{ describe(conflict.local, true) }}
            </view>
            <view class="sync-record">
              <strong>{{ tr('云端', 'Cloud') }}</strong>{{ describe(conflict.cloud) }}
            </view>
            <view v-if="canWrite">{{ resolution }}</view>
            <button class="icp-submit" data-testid="keep-local" :disabled="busy || !canWrite || !conflict.canForce" @click="act('keepLocal')">
              {{ tr('保留本机', 'Keep local') }}
            </button>
            <button class="icp-text" data-testid="use-cloud" :disabled="busy" @click="panel = 'confirm'">
              {{ tr('使用云端', 'Use cloud') }}
            </button>
          </template>
          <template v-else>
            <view v-if="issue" class="icp-error">{{ issue }}</view>
            <button v-if="syncStatus.importCount" class="icp-submit" data-testid="open-import" :disabled="busy || !canWrite" @click="panel = 'import'">
              {{ tr('导入本机数据', 'Import local data') }} ({{ syncStatus.importCount }})
            </button>
          </template>
        </template>
      </template>
    </view>
  </view>
</template>

<style scoped>
.sync-strip {
  position: sticky;
  top: 54px;
  z-index: 5;
  display: flex;
  max-width: 860px;
  margin: auto;
  padding: 0 16px 4px;
  background: var(--ground);
  color: var(--deep);
  font-size: 13px;
}
.sync-info, .sync-action {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 44px;
  padding: 4px 12px;
  background: var(--pale);
}
.sync-info {
  flex: 1;
  text-align: left;
  border-radius: 14px 0 0 14px;
}
.sync-action {
  border-radius: 0 14px 14px 0;
  font-weight: 650;
}
.sync-strip[data-state='conflict'], .sync-strip[data-state='error'] {
  --pale: #fff0dc;
  color: #8e4408;
}
.sync-panel {
  display: grid;
  gap: 12px;
  font-size: 14px;
  overflow-wrap: anywhere;
  overscroll-behavior: contain;
}
.sync-target, .sync-record {
  background: var(--ground);
  border-radius: 12px;
  padding: 12px;
}
.sync-auto {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  min-height: 44px;
  font-weight: 600;
}
.sync-switch {
  padding: 3px;
  width: 42px;
  border-radius: 14px;
  background: #8691a2;
}
.sync-switch::before {
  content: '';
  display: block;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: white;
}
.sync-switch.on {
  background: var(--accent);
}
.sync-switch.on::before {
  margin-left: auto;
}
.sync-record strong {
  display: block;
  color: var(--deep);
  margin-bottom: 3px;
}
.sync-danger {
  background: #ad3434;
  box-shadow: none;
}
</style>
