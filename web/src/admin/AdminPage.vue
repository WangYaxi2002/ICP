<script setup lang="ts">
import './messages'
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus'
import 'element-plus/es/components/dropdown/style/css'
import {
  Activity,
  Building2,
  ChevronLeft,
  ChevronRight,
  CircleAlert,
  Ellipsis,
  FileKey2,
  FolderTree,
  Inbox,
  KeyRound,
  ListFilter,
  LoaderCircle,
  MailPlus,
  Pencil,
  Plus,
  RefreshCw,
  Search,
  ShieldCheck,
  UsersRound,
  X,
} from 'lucide-vue-next'
import { api, errorText } from '../api'
import { useSession } from '../session'
import AdminEditor from './AdminEditor.vue'
import {
  builtinCodes,
  columns,
  endpoint,
  isTenantPage,
  localizedName,
  rowKey,
  type Action,
  type AdminRecord,
  type RoleOption,
  type Section,
} from './model'
import './admin.css'

const props = withDefaults(
  defineProps<{ section: Section; tenantId?: string; permissions?: string[] }>(),
  { permissions: () => [] },
)
const { t, te, locale } = useI18n()
const session = useSession()
const rows = ref<AdminRecord[]>([])
const roleOptions = ref<RoleOption[]>([])
const loading = ref(false)
const failure = ref<unknown>(null)
const search = ref('')
const filter = ref('')
const page = ref(1)
const pageSize = ref(10)
const editing = ref<{ action: Action; record: AdminRecord } | null>(null)
const notice = ref<'' | 'saved' | 'memberChanged'>('')
let generation = 0
const icons = {
  tenants: Building2,
  accounts: UsersRound,
  permissions: FileKey2,
  menus: FolderTree,
  members: UsersRound,
  roles: ShieldCheck,
  invites: MailPlus,
  audit: Activity,
}
const tenantScope = computed(() => isTenantPage(props.section, props.tenantId))
const statusOptions = computed(() =>
  props.section === 'invites'
    ? ['pending', 'used', 'revoked', 'expired']
    : ['accounts', 'tenants', 'members', 'menus'].includes(props.section)
      ? ['enabled', 'disabled']
      : [],
)
const canManage = computed(() => {
  if (!tenantScope.value) return true
  const code: Partial<Record<Section, string>> = {
    members: 'icp:member:manage',
    roles: 'icp:role:manage',
    invites: 'icp:member:invite',
  }
  return !!code[props.section] && props.permissions.includes(code[props.section]!)
})
const enterpriseAdmin = computed(() => session.access?.roles.some((role) => role.isAdmin) === true)
const canCreate = computed(
  () =>
    canManage.value &&
    (['tenants', 'menus', 'permissions', 'roles', 'invites'].includes(props.section) ||
      (props.section === 'members' && enterpriseAdmin.value)),
)
const hasActions = computed(() => canManage.value && props.section !== 'audit')
const dateFormat = computed(
  () =>
    new Intl.DateTimeFormat(locale.value, {
      year: 'numeric',
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    }),
)
const integerFormat = computed(() => new Intl.NumberFormat(locale.value))
function formatDate(value?: string) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : dateFormat.value.format(date)
}
function columnTitle(column: string) {
  if (column === 'identity') return t('admin.identity.' + props.section)
  const label = column === 'createdAt' && props.section === 'audit' ? 'eventTime' : column
  return t('admin.labels.' + label)
}

async function load() {
  const revision = ++generation
  loading.value = true
  failure.value = null
  try {
    const resource = endpoint(props.section, props.tenantId)
    const needsOptions =
      props.section === 'invites' || (props.section === 'members' && canManage.value)
    const [data, options] = await Promise.all([
      api<AdminRecord[]>(resource),
      needsOptions
        ? api<RoleOption[]>('/tenants/' + encodeURIComponent(props.tenantId!) + '/role-options')
        : Promise.resolve([]),
    ])
    if (revision !== generation) return
    rows.value = data
    roleOptions.value = options
  } catch (error) {
    if (revision !== generation) return
    failure.value = error
    rows.value = []
    roleOptions.value = []
  } finally {
    if (revision === generation) loading.value = false
  }
}
watch(
  () => [props.section, props.tenantId],
  () => {
    rows.value = []
    roleOptions.value = []
    search.value = ''
    filter.value = ''
    page.value = 1
    editing.value = null
    notice.value = ''
    void load()
  },
  { immediate: true },
)

function eventName(action?: string) {
  if (!action) return '—'
  const key = 'admin.events.' + action.replaceAll('.', '_')
  return te(key) ? t(key) : action
}
function roleNames(row: AdminRecord) {
  if (row.roles?.length)
    return row.roles.map((role) => (role.isAdmin ? t('admin.labels.tenantAdmin') : role.name))
  return (row.roleIds || []).map((id) => {
    const role = roleOptions.value.find((item) => item.id === id)
    return role ? (role.isAdmin ? t('admin.labels.tenantAdmin') : role.name) : id.slice(0, 8)
  })
}
function appNames(row: AdminRecord) {
  const apps = [...new Set((row.appPermissionCodes || []).map((code) => code.split(':')[0]))]
  return apps.map((code) => {
    const app = session.apps.find((option) => option.code === code)
    const key = 'admin.memberApps.' + code
    const name = app ? localizedName(app, locale.value) : te(key) ? t(key) : code
    if (code !== 'ledger') return name
    const level = row.appPermissionCodes?.includes('ledger:book:write') ? 'write' : 'read'
    return name + ' · ' + t('admin.memberApps.' + level)
  })
}
function title(row: AdminRecord) {
  switch (props.section) {
    case 'accounts':
    case 'members':
      return row.displayName || row.username || '—'
    case 'menus':
    case 'permissions':
      return localizedName(row, locale.value)
    case 'roles':
      return row.isAdmin ? t('admin.labels.tenantAdmin') : row.name || '—'
    case 'invites':
      return roleNames(row).join(', ') || t('admin.labels.noRoles')
    case 'audit':
      return eventName(row.action)
    default:
      return row.name || '—'
  }
}
function subline(row: AdminRecord) {
  if (['tenants', 'permissions'].includes(props.section)) return row.code
  if (['members', 'accounts'].includes(props.section))
    return row.username !== title(row) ? row.username : undefined
  if (props.section === 'roles') return row.description
  if (props.section === 'menus') {
    const parent = rows.value.find((item) => item.id === row.parentId)
    return parent
      ? t('admin.labels.menuParent') + ' · ' + localizedName(parent, locale.value)
      : undefined
  }
}
function status(row: AdminRecord) {
  return props.section === 'invites'
    ? (row.status || '').toLowerCase()
    : row.enabled
      ? 'enabled'
      : 'disabled'
}
const treeRows = computed(() => {
  if (props.section !== 'menus') return rows.value
  const ordered: AdminRecord[] = []
  const seen = new Set<string>()
  const sorted = [...rows.value].sort((a, b) => (a.sortOrder || 0) - (b.sortOrder || 0))
  function append(row: AdminRecord) {
    if (!row.id || seen.has(row.id)) return
    seen.add(row.id)
    ordered.push(row)
    sorted.filter((item) => item.parentId === row.id).forEach(append)
  }
  sorted.filter((item) => !item.parentId).forEach(append)
  sorted.forEach(append)
  return ordered
})
const filtered = computed(() => {
  const term = search.value.trim().toLocaleLowerCase(locale.value)
  return treeRows.value.filter((row) => {
    if (filter.value && filter.value !== status(row)) return false
    if (!term) return true
    return [
      title(row),
      subline(row),
      row.code,
      row.nameZh,
      row.nameEn,
      row.description,
      row.username,
      row.actorName,
      row.subject,
      row.action,
      row.permissionCode,
      row.route,
      ...roleNames(row),
    ].some((value) => value?.toLocaleLowerCase(locale.value).includes(term))
  })
})
const totalPages = computed(() => Math.max(1, Math.ceil(filtered.value.length / pageSize.value)))
const visible = computed(() =>
  filtered.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value),
)
watch([search, filter, pageSize], () => {
  page.value = 1
})
watch(totalPages, (n) => {
  page.value = Math.min(page.value, n)
})
function canDelegate(row: AdminRecord) {
  return (row.roleIds || []).every((id) => roleOptions.value.some((role) => role.id === id))
}
function rowActions(row: AdminRecord): Action[] {
  if (!canManage.value) return []
  switch (props.section) {
    case 'tenants':
      return row.enabled ? ['edit', 'adminInvite'] : ['edit']
    case 'permissions':
      return builtinCodes.includes(row.code || '') ? ['edit'] : ['edit', 'delete']
    case 'menus':
      return ['edit', 'delete']
    case 'accounts':
      return row.id === session.me?.id ? [] : ['reset', 'toggle']
    case 'members': {
      const managesApps =
        enterpriseAdmin.value ||
        (row.appPermissionCodes || []).every((code) => props.permissions.includes(code))
      return canDelegate(row) && managesApps ? ['edit'] : []
    }
    case 'roles':
      if (
        row.isAdmin ||
        !(row.permissionCodes || []).every((code) => props.permissions.includes(code))
      )
        return []
      return ['edit', 'delete']
    case 'invites':
      return row.status === 'PENDING' && canDelegate(row) ? ['revoke'] : []
    default:
      return []
  }
}
function actionText(action: Action, row: AdminRecord) {
  return t('admin.actions.' + (action === 'toggle' ? (row.enabled ? 'disable' : 'enable') : action))
}
function open(action: Action, row: AdminRecord = {}) {
  notice.value = ''
  editing.value = { action, record: row }
}
async function staleMember() {
  editing.value = null
  notice.value = 'memberChanged'
  await load()
}
async function changed() {
  const refreshSession =
    props.section === 'members'
      ? !!session.me && editing.value?.record.accountId === session.me.id
      : ['roles', 'menus', 'permissions'].includes(props.section)
  notice.value = 'saved'
  await load()
  if (refreshSession) {
    try {
      await session.reload()
    } catch (error) {
      failure.value = error
    }
  }
}
</script>

<template>
  <section class="ad-page">
    <header class="ad-page-heading">
      <div>
        <h1>{{ t('admin.sections.' + section) }}</h1>
        <p>{{ t('admin.descriptions.' + section) }}</p>
      </div>
      <button
        v-if="canCreate"
        type="button"
        class="ad-btn ad-primary"
        data-testid="admin-create"
        :disabled="section === 'members' && (loading || !!failure)"
        @click="open('create')"
      >
        <Plus :size="17" />
        {{ t('admin.create.' + section) }}
      </button>
    </header>
    <div
      v-if="notice && !editing"
      class="ad-notice"
      :class="{ 'ad-notice-warning': notice === 'memberChanged' }"
      role="status"
    >
      <component :is="notice === 'saved' ? ShieldCheck : CircleAlert" :size="15" />
      {{ t('admin.feedback.' + notice) }}
      <button
        type="button"
        class="ad-icon"
        :aria-label="t('admin.actions.close')"
        @click="notice = ''"
      >
        <X :size="14" />
      </button>
    </div>
    <div class="ad-panel">
      <div class="ad-toolbar">
        <label class="ad-search">
          <Search :size="16" />
          <input
            v-model="search"
            type="search"
            :aria-label="t('admin.actions.search')"
            :placeholder="t('admin.actions.search')"
          />
        </label>
        <label v-if="statusOptions.length" class="ad-filter">
          <ListFilter :size="15" />
          <select v-model="filter" :aria-label="t('admin.labels.status')">
            <option value="">{{ t('admin.labels.allStatuses') }}</option>
            <option v-for="state in statusOptions" :key="state" :value="state">
              {{ t('admin.labels.' + state) }}
            </option>
          </select>
        </label>
        <button
          type="button"
          class="ad-icon ad-refresh"
          :title="t('admin.actions.refresh')"
          :aria-label="t('admin.actions.refresh')"
          :disabled="loading"
          @click="load"
        >
          <RefreshCw :size="16" :class="{ 'ad-spin': loading }" />
        </button>
      </div>
      <div v-if="failure" class="ad-state" role="alert">
        <CircleAlert :size="27" />
        <strong>{{ errorText(failure, t) }}</strong>
        <button class="ad-btn" type="button" @click="load">{{ t('admin.actions.retry') }}</button>
      </div>
      <div v-else-if="loading && !rows.length" class="ad-state" role="status">
        <LoaderCircle :size="22" class="ad-spin" />
        {{ t('admin.feedback.loading') }}
      </div>
      <div v-else class="ad-table-scroll">
        <table class="ad-table" role="table" :aria-label="t('admin.sections.' + section)">
          <thead role="rowgroup">
            <tr role="row">
              <th v-for="col in columns[section]" :key="col" scope="col" role="columnheader">
                {{ columnTitle(col) }}
              </th>
              <th v-if="hasActions" class="ad-actions-col" scope="col" role="columnheader">
                {{ t('admin.labels.actions') }}
              </th>
            </tr>
          </thead>
          <tbody role="rowgroup">
            <tr v-for="row in visible" :key="rowKey(row)" role="row" data-testid="admin-row">
              <td v-for="col in columns[section]" :key="col" role="cell" :class="'ad-col-' + col">
                <span
                  v-if="!['identity', 'event', 'status'].includes(col)"
                  class="ad-cell-label"
                  aria-hidden="true"
                >{{ columnTitle(col) }}</span>
                <div v-if="col === 'identity'" class="ad-identity">
                  <span class="ad-record-icon" :class="'ad-kind-' + section">
                    <component :is="icons[section]" :size="17" />
                  </span>
                  <div>
                    <strong>{{ title(row) }}</strong>
                    <small v-if="subline(row)">{{ subline(row) }}</small>
                  </div>
                </div>
                <time
                  v-else-if="col === 'createdAt' || col === 'expiresAt'"
                  :datetime="row[col]"
                  class="ad-date"
                >
                  {{ formatDate(row[col]) }}
                </time>
                <span v-else-if="col === 'status'" class="ad-status" :class="'ad-' + status(row)">
                  <i />
                  {{ t('admin.labels.' + status(row)) }}
                </span>
                <span v-else-if="col === 'featureCount'" class="ad-neutral">
                  <KeyRound :size="13" />
                  {{
                    row.isAdmin
                      ? t('admin.labels.allPermissions')
                      : integerFormat.format(row.permissionCodes?.length || 0)
                  }}
                </span>
                <span v-else-if="col === 'accountType'">
                  {{
                    t(
                      row.platformAdmin
                        ? 'admin.labels.platformAdmin'
                        : 'admin.labels.standardAccount',
                    )
                  }}
                </span>
                <span v-else-if="col === 'roleType'">
                  {{ t(row.isAdmin ? 'admin.labels.systemRole' : 'admin.labels.customRole') }}
                </span>
                <div v-else-if="col === 'roleNames'" class="ad-tags">
                  <span v-for="name in roleNames(row)" :key="name" class="ad-neutral">
                    {{ name }}
                  </span>
                  <span v-if="!roleNames(row).length">—</span>
                </div>
                <div
                  v-else-if="col === 'memberApps'"
                  class="ad-tags"
                  data-testid="member-app-summary"
                >
                  <span v-for="name in appNames(row)" :key="name" class="ad-neutral">{{
                    name
                  }}</span>
                  <span v-if="!appNames(row).length" class="ad-muted">—</span>
                </div>
                <span v-else-if="col === 'route'">
                  {{
                    row.route
                      ? t('admin.sections.' + (row.route === 'invitations' ? 'invites' : row.route))
                      : t('admin.labels.menuGroup')
                  }}
                </span>
                <code v-else-if="col === 'permissionCode'">{{ row.permissionCode || '—' }}</code>
                <span v-else-if="col === 'sortOrder'">
                  {{ integerFormat.format(row.sortOrder || 0) }}
                </span>
                <span v-else-if="col === 'description'">{{ row.description || '—' }}</span>
                <strong v-else-if="col === 'event'">{{ eventName(row.action) }}</strong>
                <span v-else-if="col === 'actor'">
                  {{ row.actorName || t('admin.labels.system') }}
                </span>
                <code v-else-if="col === 'subject'">{{ row.subject || '—' }}</code>
              </td>
              <td
                v-if="hasActions"
                class="ad-actions-col"
                :class="{ 'ad-no-actions': !rowActions(row).length }"
                role="cell"
              >
                <div class="ad-row-actions">
                  <button
                    v-if="rowActions(row).includes('edit')"
                    data-testid="admin-edit"
                    type="button"
                    class="ad-row-btn"
                    :aria-label="actionText('edit', row) + ' ' + title(row)"
                    @click="open('edit', row)"
                  >
                    <Pencil :size="14" />
                    <span>{{ t('admin.actions.edit') }}</span>
                  </button>
                  <button
                    v-else-if="rowActions(row).length === 1"
                    type="button"
                    class="ad-row-btn"
                    @click="open(rowActions(row)[0], row)"
                  >
                    {{ actionText(rowActions(row)[0], row) }}
                  </button>
                  <ElDropdown
                    v-if="rowActions(row).length > 1"
                    trigger="click"
                    @command="(action: Action) => open(action, row)"
                  >
                    <button
                      type="button"
                      class="ad-icon"
                      :aria-label="t('admin.labels.actionsFor', { name: title(row) })"
                    >
                      <Ellipsis :size="17" />
                    </button>
                    <template #dropdown>
                      <ElDropdownMenu>
                        <ElDropdownItem
                          v-for="action in rowActions(row).filter((item) => item !== 'edit')"
                          :key="action"
                          :command="action"
                        >
                          {{ actionText(action, row) }}
                        </ElDropdownItem>
                      </ElDropdownMenu>
                    </template>
                  </ElDropdown>
                  <span v-if="!rowActions(row).length" class="ad-muted">—</span>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-if="!visible.length" class="ad-state">
          <span class="ad-empty-icon"><Inbox :size="25" /></span>
          <strong>
            {{ t(search || filter ? 'admin.feedback.emptySearch' : 'admin.feedback.empty') }}
          </strong>
          <p v-if="search || filter">{{ t('admin.feedback.tryFilter') }}</p>
        </div>
      </div>
      <footer v-if="!failure" class="ad-footer">
        <span>
          {{ t('admin.labels.records', { count: integerFormat.format(filtered.length) }) }}
        </span>
        <div class="ad-pages">
          <select v-model.number="pageSize" :aria-label="t('admin.labels.pageSize')">
            <option v-for="size in [10, 25, 50]" :key="size" :value="size">
              {{ integerFormat.format(size) }}
            </option>
          </select>
          <button
            type="button"
            class="ad-icon"
            :disabled="page === 1"
            :aria-label="t('admin.actions.previous')"
            @click="page--"
          >
            <ChevronLeft :size="16" />
          </button>
          <span>
            {{
              t('admin.labels.page', {
                page: integerFormat.format(page),
                total: integerFormat.format(totalPages),
              })
            }}
          </span>
          <button
            type="button"
            class="ad-icon"
            :disabled="page === totalPages"
            :aria-label="t('admin.actions.next')"
            @click="page++"
          >
            <ChevronRight :size="16" />
          </button>
        </div>
      </footer>
    </div>
    <AdminEditor
      v-if="editing"
      :section="section"
      :tenant-id="tenantId"
      :action="editing.action"
      :record="editing.record"
      :records="rows"
      :role-options="roleOptions"
      :permissions="permissions"
      :enterprise-admin="enterpriseAdmin"
      @close="editing = null"
      @changed="changed"
      @stale="staleMember"
    />
  </section>
</template>
