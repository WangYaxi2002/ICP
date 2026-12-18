<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  ArrowRight,
  ArrowUpRight,
  BookOpen,
  Building2,
  CalendarDays,
  ChevronDown,
  ChevronRight,
  Download,
  FolderTree,
  Gamepad2,
  KeyRound,
  LayoutGrid,
  MailPlus,
  RefreshCw,
  Weight,
  ScrollText,
  Search,
  ShieldCheck,
  UsersRound,
} from 'lucide-vue-next'
import { api, errorText } from '../api'
import { catalogName, launchPermission, type AppItem } from '../apps/catalog'
import { useSession } from '../session'
import gamesArt from './overview-art/games.svg?no-inline'
import weightArt from './overview-art/weight.svg?no-inline'
import ledgerArt from './overview-art/ledger.svg?no-inline'
import './overview.css'

interface PlatformOverview {
  tenantCount: number
  accountCount: number
  permissionCount: number
  tenants: { id: string; name: string; code: string; enabled: boolean; createdAt: string }[]
}

const session = useSession()
const route = useRoute()
const { locale, t } = useI18n()
const platform = computed(() => route.name === 'platform-home')
const enterprise = computed(() => route.name === 'tenant-home')
const tenantId = computed(() => String(route.params.tenantId || ''))
const access = computed(() =>
  enterprise.value && session.access?.tenant.id === tenantId.value ? session.access : null,
)
const tenantName = computed(
  () =>
    access.value?.tenant.name ||
    session.me?.memberships.find((m) => m.tenantId === tenantId.value)?.tenantName ||
    '',
)
const memberships = computed(() => session.me?.memberships || [])
const appIcons = { weight: Weight, games: Gamepad2, ledger: BookOpen }
const appArt = { weight: weightArt, games: gamesArt, ledger: ledgerArt }
const managementIcons = {
  members: UsersRound,
  roles: KeyRound,
  invites: MailPlus,
  audit: ScrollText,
  downloads: Download,
}
const platformShortcuts = [
  { key: 'accounts', icon: UsersRound },
  { key: 'apps', icon: LayoutGrid },
  { key: 'permissions', icon: ShieldCheck },
  { key: 'menus', icon: FolderTree },
]
const menuRoutes = computed(
  () =>
    new Set(
      (access.value?.menus || [])
        .filter((menu) => menu.enabled && menu.route)
        .map((menu) => menu.route),
    ),
)
const apps = computed(() =>
  session.apps.filter((app) => {
    if (!app.enabled) return false
    if (app.code === 'weight') return !enterprise.value || !!access.value
    return (
      !!access.value && session.can(launchPermission[app.code]) && menuRoutes.value.has(app.code)
    )
  }),
)
const management = computed(() => {
  const seen = new Set<string>()
  return (access.value?.menus || []).flatMap((menu) => {
    const key = menu.route === 'invitations' ? 'invites' : menu.route
    if (!menu.enabled || !key || !Object.hasOwn(managementIcons, key) || seen.has(key)) return []
    if (key === 'downloads' && !session.canDownload) return []
    seen.add(key)
    return [
      {
        key,
        name: catalogName(menu, locale.value),
        icon: managementIcons[key as keyof typeof managementIcons],
      },
    ]
  })
})
function appPath(app: AppItem) {
  return app.code === 'weight'
    ? '/apps/weight'
    : '/t/' + encodeURIComponent(tenantId.value) + '/' + app.code
}
function appDetail(app: AppItem) {
  if (app.code === 'games')
    return t('overview.gamesAvailable', app.games.filter((game) => game.enabled).length)
  if (app.code === 'ledger')
    return t(session.can('ledger:book:write') ? 'overview.ledgerWrite' : 'overview.ledgerRead')
  return t('overview.personalWeight')
}

const summary = ref<PlatformOverview | null>(null)
const term = ref('')
const query = computed(() => term.value.trim())
const displayedQuery = ref('')
const retry = ref(0)
const loading = ref(false)
const error = ref<unknown>(null)
watch(
  [platform, query, retry],
  ([isPlatform, search], previous, onCleanup) => {
    if (!isPlatform) {
      summary.value = null
      term.value = ''
      loading.value = false
      error.value = null
      return
    }
    loading.value = true
    error.value = null
    const controller = new AbortController()
    async function fetchOverview() {
      try {
        const suffix = search ? '?' + new URLSearchParams({ q: search }).toString() : ''
        const result = await api<PlatformOverview>('/platform/overview' + suffix, {
          signal: controller.signal,
        })
        if (!controller.signal.aborted) {
          summary.value = result
          displayedQuery.value = search
        }
      } catch (e) {
        if (!controller.signal.aborted) error.value = e
      } finally {
        if (!controller.signal.aborted) loading.value = false
      }
    }
    let timer: ReturnType<typeof setTimeout> | undefined
    if (previous?.[0] && previous[1] !== search) timer = setTimeout(fetchOverview, 250)
    else void fetchOverview()
    onCleanup(() => {
      controller.abort()
      clearTimeout(timer)
    })
  },
  { immediate: true },
)

const counts = [
  { key: 'tenantCount', label: 'nav.tenants', icon: Building2, color: 'blue' },
  { key: 'accountCount', label: 'nav.accounts', icon: UsersRound, color: 'purple' },
  { key: 'permissionCount', label: 'nav.permissions', icon: ShieldCheck, color: 'teal' },
] as const
const numberFormat = computed(() => new Intl.NumberFormat(locale.value))
const dateFormat = computed(
  () => new Intl.DateTimeFormat(locale.value, { year: 'numeric', month: 'short', day: 'numeric' }),
)
const today = new Date()
</script>

<template>
  <div class="wb">
    <header class="wb-heading">
      <div>
        <h1>
          {{
            t(
              platform
                ? 'overview.platformTitle'
                : enterprise
                  ? 'overview.tenantTitle'
                  : 'overview.myWorkspace',
            )
          }}
        </h1>
        <p v-if="platform">{{ t('overview.platformDescription') }}</p>
        <p v-else-if="enterprise && tenantName" class="wb-tenant-name">
          <Building2 :size="14" aria-hidden="true" />{{ tenantName }}
        </p>
      </div>
      <time class="wb-date" :datetime="today.toISOString()"
        ><CalendarDays :size="15" aria-hidden="true" />{{ dateFormat.format(today) }}</time
      >
    </header>
    <template v-if="platform">
      <div v-if="error" role="alert" class="notice error">
        {{ errorText(error, t) }}
        <button class="text-button" @click="retry++">
          <RefreshCw :size="14" />{{ t('general.retry') }}
        </button>
      </div>
      <div class="wb-counts">
        <article class="stat" v-for="stat in counts" :key="stat.key">
          <div class="stat-top">
            <span>{{ t(stat.label) }}</span
            ><span :class="['metric-icon', stat.color]"
              ><component :is="stat.icon" :size="18"
            /></span>
          </div>
          <strong>{{ summary ? numberFormat.format(summary[stat.key]) : '—' }}</strong>
        </article>
      </div>
      <div class="wb-platform-grid">
        <section class="panel wb-panel directory">
          <header class="wb-panel-head">
            <div>
              <h2>{{ t('overview.directory') }}</h2>
            </div>
            <RouterLink class="inline-link" to="/p/tenants"
              >{{ t('general.viewAll') }}<ArrowUpRight :size="14"
            /></RouterLink>
          </header>
          <label class="wb-search"
            ><Search :size="15" /><input
              v-model="term"
              type="search"
              maxlength="200"
              data-testid="overview-tenant-search"
              :placeholder="t('overview.findTenant')"
              :aria-label="t('overview.findTenant')"
          /></label>
          <div :aria-busy="loading" data-testid="overview-enterprise-directory">
            <table
              v-if="summary?.tenants.length && displayedQuery === query && !error"
              class="wb-table"
            >
              <thead>
                <tr>
                  <th scope="col">{{ t('overview.enterprise') }}</th>
                  <th scope="col">{{ t('overview.status') }}</th>
                  <th scope="col">{{ t('overview.created') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in summary.tenants" :key="row.id">
                  <td>
                    <div class="wb-org">
                      <span class="org-icon"><Building2 :size="16" /></span>
                      <div>
                        <b>{{ row.name }}</b
                        ><small>{{ row.code }}</small>
                      </div>
                    </div>
                  </td>
                  <td>
                    <span :class="['status-pill', { off: !row.enabled }]"
                      ><i></i>{{ t(row.enabled ? 'general.enabled' : 'general.disabled') }}</span
                    >
                  </td>
                  <td class="wb-created">{{ dateFormat.format(new Date(row.createdAt)) }}</td>
                </tr>
              </tbody>
            </table>
            <div v-else-if="!error" class="wb-empty" role="status">
              <Building2 :size="23" /><span>{{
                t(loading ? 'general.loading' : query ? 'general.noResults' : 'overview.noTenants')
              }}</span>
              <RouterLink v-if="!loading && !query" class="inline-link" to="/p/tenants"
                >{{ t('overview.manageTenants') }}<ArrowRight :size="14"
              /></RouterLink>
            </div>
          </div>
        </section>
        <section class="panel wb-panel">
          <header class="wb-panel-head">
            <h2>{{ t('overview.shortcuts') }}</h2>
          </header>
          <div class="wb-links">
            <RouterLink v-for="item in platformShortcuts" :key="item.key" :to="'/p/' + item.key">
              <span class="shortcut-icon"><component :is="item.icon" :size="17" /></span
              ><span>{{ t('nav.' + item.key) }}</span
              ><ChevronRight :size="15" />
            </RouterLink>
          </div>
        </section>
      </div>
    </template>
    <template v-else>
      <section v-if="enterprise || apps.length" class="wb-apps" aria-labelledby="wb-app-title">
        <h2 id="wb-app-title">{{ t('overview.myApps') }}</h2>
        <div v-if="apps.length" class="wb-app-grid">
          <RouterLink
            v-for="app in apps"
            :key="app.code"
            :to="appPath(app)"
            class="wb-app"
            :class="'wb-' + app.code"
            :data-testid="'overview-app-' + app.code"
          >
            <span class="wb-app-mark"
              ><component :is="appIcons[app.code]" :size="24" :stroke-width="1.65"
            /></span>
            <img
              class="wb-app-art"
              :src="appArt[app.code]"
              width="184"
              height="108"
              alt=""
              decoding="async"
            />
            <div class="wb-app-label">
              <strong>{{ catalogName(app, locale) }}</strong
              ><small>{{ appDetail(app) }}</small>
            </div>
            <ArrowRight :size="17" class="wb-launch" aria-hidden="true" />
          </RouterLink>
        </div>
        <p v-else-if="access" class="wb-app-empty">
          <LayoutGrid :size="19" />{{ t('overview.noApps') }}
        </p>
        <p v-else role="status" class="muted">{{ t('general.loading') }}</p>
      </section>
      <section
        v-if="enterprise && management.length"
        class="panel wb-panel"
        data-testid="overview-management"
      >
        <header class="wb-panel-head">
          <h2>{{ t('overview.management') }}</h2>
        </header>
        <div class="wb-links wb-management">
          <RouterLink
            v-for="item in management"
            :key="item.key"
            :to="'/t/' + encodeURIComponent(tenantId) + '/' + item.key"
          >
            <span class="shortcut-icon"><component :is="item.icon" :size="17" /></span
            ><span>{{ item.name }}</span
            ><ChevronRight :size="15" />
          </RouterLink>
        </div>
      </section>
      <details v-if="access" class="wb-access" data-testid="overview-access">
        <summary>
          <KeyRound :size="15" />{{ t('overview.myAccess')
          }}<ChevronDown class="wb-disclosure" :size="15" />
        </summary>
        <div v-if="access.roles.length" class="wb-role-line">
          <span>{{ t('overview.assignedRoles') }}</span>
          <ul>
            <li v-for="role in access.roles" :key="role.id">
              {{ role.isAdmin ? t('overview.tenantAdmin') : role.name }}
            </li>
          </ul>
        </div>
        <dl>
          <div>
            <dt>{{ t('overview.permissions') }}</dt>
            <dd>{{ numberFormat.format(access.permissions.length) }}</dd>
          </div>
          <div>
            <dt>{{ t('overview.availableMenus') }}</dt>
            <dd>{{ numberFormat.format(menuRoutes.size) }}</dd>
          </div>
        </dl>
      </details>
      <section v-if="!enterprise" class="panel wb-panel">
        <template v-if="memberships.length"
          ><header class="wb-panel-head">
            <h2>{{ t('overview.myEnterprises') }}</h2>
          </header>
          <div class="wb-links">
            <RouterLink
              v-for="m in memberships"
              :key="m.tenantId"
              :to="'/t/' + encodeURIComponent(m.tenantId) + '/overview'"
              ><span class="shortcut-icon"><Building2 :size="16" /></span
              ><span>{{ m.tenantName }}</span
              ><ChevronRight :size="15"
            /></RouterLink>
          </div>
        </template>
        <div v-else class="wb-empty">
          <Building2 :size="23" />
          <h2>{{ t('overview.noWorkspaces') }}</h2>
          <p>{{ t('overview.noWorkspaceHint') }}</p>
        </div>
      </section>
    </template>
  </div>
</template>
