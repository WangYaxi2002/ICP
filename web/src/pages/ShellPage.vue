<script setup lang="ts">
import { getPreference, savePreference } from '../preferences'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElDropdown, ElDropdownItem, ElDropdownMenu, type DropdownInstance } from 'element-plus'
import 'element-plus/es/components/dropdown/style/css'
import {
  LayoutDashboard,
  LayoutGrid,
  BookOpen,
  Gamepad2,
  Weight,
  Building2,
  UsersRound,
  FolderTree,
  ShieldCheck,
  ScrollText,
  ContactRound,
  KeyRound,
  MailPlus,
  LogOut,
  Check,
  ChevronsUpDown,
  ChevronRight,
  Menu as MenuIcon,
  X,
  Component as WorkspaceIcon,
  PanelLeftClose,
  PanelLeftOpen,
  UserRound,
} from 'lucide-vue-next'
import type { Component } from 'vue'
import Brand from '../components/Brand.vue'
import LanguageSelect from '../components/LanguageSelect.vue'
import { useSession } from '../session'
import { homePath } from '../router'
import { catalogName, launchPermission } from '../apps/catalog'
import { errorText } from '../api'
const { t, locale } = useI18n(),
  route = useRoute(),
  router = useRouter(),
  s = useSession()
const expanded = ref(false),
  drawerError = ref<unknown>(null),
  switching = ref(false)
const mobile = window.matchMedia('(max-width: 760px)')
const compact = ref(getPreference('icp.sidebar') === 'compact')
const opener = ref<HTMLButtonElement>()
const closer = ref<HTMLButtonElement>()
const workspacePicker = ref<DropdownInstance>()
const workspaceOpen = ref(false)
const toggleText = computed(() => t(compact.value ? 'shell.expand' : 'shell.collapse'))
function toggleSidebar() {
  compact.value = !compact.value
  savePreference('icp.sidebar', compact.value ? 'compact' : 'full')
}
async function openDrawer() {
  expanded.value = true
  await nextTick()
  closer.value?.focus()
}
async function closeDrawer() {
  if (workspaceOpen.value) workspacePicker.value?.handleClose()
  if (!expanded.value) return
  expanded.value = false
  await nextTick()
  if (mobile.matches) opener.value?.focus({ preventScroll: true })
}
const scope = computed(() => String(route.params.tenantId || ''))
const platform = computed(
  () => route.path.startsWith('/p/') || (!scope.value && s.me?.platformAdmin),
)
const workspace = computed(() => (platform.value ? 'platform' : scope.value || s.activeTenantId))
const workspaces = computed(() => {
  const items = s.me?.memberships.map((m) => ({ id: m.tenantId, name: m.tenantName })) || []
  if (s.me?.platformAdmin) items.unshift({ id: 'platform', name: t('shell.platform') })
  return items
})
const workspaceName = computed(() => workspaces.value.find((w) => w.id === workspace.value)?.name)
const canSwitch = computed(() => workspaces.value.some((w) => w.id !== workspace.value))
const icons: Record<string, Component> = {
  overview: LayoutDashboard,
  apps: LayoutGrid,
  games: Gamepad2,
  ledger: BookOpen,
  weight: Weight,
  tenants: Building2,
  accounts: ContactRound,
  menus: FolderTree,
  permissions: ShieldCheck,
  members: UsersRound,
  roles: KeyRound,
  invites: MailPlus,
  audit: ScrollText,
  account: UserRound,
}
type Entry = { id: string; name: string; path: string; group: boolean; depth: number }
const navigation = computed<Entry[]>(() => {
  if (s.me?.mustChangePassword) return []
  const base = platform.value ? '/p/' : workspace.value ? '/t/' + workspace.value + '/' : ''
  const label = (id: string) => ({
    id,
    name: t('nav.' + id),
    path: base + id,
    group: false,
    depth: 0,
  })
  if (!base) return []
  if (platform.value)
    return ['overview', 'tenants', 'accounts', 'apps', 'permissions', 'menus', 'audit'].map(label)
  const items: Entry[] = [label('overview')],
    menus = s.access?.menus || []
  const seen = new Set<string>()
  function visit(parent: string | null, depth: number) {
    for (const m of menus
      .filter((m) => m.enabled && (m.parentId || null) === parent)
      .sort((a, b) => a.sortOrder - b.sortOrder)) {
      if (seen.has(m.id)) continue
      seen.add(m.id)
      const key = m.route === 'invitations' ? 'invites' : m.route
      const name = locale.value === 'en-US' ? m.nameEn : m.nameZh
      if (!key || ['members', 'roles', 'invites', 'audit'].includes(key))
        items.push({ id: key || m.id, name, path: key ? base + key : '', group: !key, depth })
      visit(m.id, depth + 1)
    }
  }
  visit(null, 0)
  return items
})
const inEnterprise = computed(() => !platform.value && !!workspace.value)
const appLinks = computed(() =>
  s.apps
    .filter(
      (app) =>
        app.code === 'weight' ||
        !inEnterprise.value ||
        (s.can(launchPermission[app.code]) &&
          s.access?.menus.some((menu) => menu.route === app.code)),
    )
    .map((app) => ({
      code: app.code,
      name: catalogName(app, locale.value),
      path:
        app.code !== 'weight' && inEnterprise.value
          ? '/t/' + workspace.value + '/' + app.code
          : '/apps/' + app.code,
    })),
)
const currentApp = computed(() => s.apps.find((app) => app.code === route.meta.app))
// A different membership may grant an app which the currently selected one does not.
const choosingWorkspace = computed(
  () =>
    (route.name === 'game-entry' || route.name === 'ledger-entry') &&
    (s.me?.memberships.length ?? 0) > 1,
)
const unavailable = computed(
  () => !!route.meta.app && !currentApp.value && !choosingWorkspace.value,
)
const activeName = computed(() => {
  if (currentApp.value) return catalogName(currentApp.value, locale.value)
  if (unavailable.value) return t('shell.appUnavailable')
  if (choosingWorkspace.value) return t('nav.' + String(route.meta.app))
  return (
    navigation.value.find((n) => n.path === route.path)?.name ||
    t(route.name === 'account' ? 'nav.account' : 'nav.overview')
  )
})

async function refreshOnReturn() {
  if (document.visibilityState !== 'visible') return
  try {
    await s.refreshWorkspace()
  } catch (e) {
    drawerError.value = e
  }
}
onMounted(() => {
  document.addEventListener('visibilitychange', refreshOnReturn)
  mobile.addEventListener('change', closeDrawer)
})
onUnmounted(() => {
  document.removeEventListener('visibilitychange', refreshOnReturn)
  mobile.removeEventListener('change', closeDrawer)
})
watch(
  () => route.fullPath,
  () => {
    closeDrawer()
    drawerError.value = null
  },
)
async function changeWorkspace(id: string) {
  if (switching.value || id === workspace.value) return
  switching.value = true
  try {
    drawerError.value = null
    if (id !== 'platform' && s.activeTenantId !== id) await s.switchTenant(id)
    await router.push(id === 'platform' ? '/p/overview' : '/t/' + id + '/overview')
  } catch (e) {
    closeDrawer()
    drawerError.value = e
  } finally {
    switching.value = false
  }
}
async function signout() {
  try {
    await s.logout()
    await router.replace('/login')
  } catch (e) {
    closeDrawer()
    drawerError.value = e
  }
}
</script>
<template>
  <div
    class="app-shell"
    :class="{ compact }"
    @keydown.esc="workspaceOpen ? workspacePicker?.handleClose() : closeDrawer()"
  >
    <button
      v-if="expanded"
      class="scrim"
      tabindex="-1"
      :aria-label="t('general.close')"
      @click="closeDrawer"
    ></button>
    <aside id="workspace-sidebar" class="sidebar" :class="{ expanded }">
      <div class="sidebar-brand">
        <RouterLink to="/" :aria-label="t('home.top')"><Brand /></RouterLink>
        <button
          ref="closer"
          class="mobile-only icon-button"
          :aria-label="t('general.close')"
          @click="closeDrawer"
        >
          <X :size="18" />
        </button>
      </div>
      <ElDropdown
        v-if="!s.me?.mustChangePassword && workspaces.length"
        ref="workspacePicker"
        trigger="click"
        placement="bottom-start"
        popper-class="workspace-menu"
        max-height="clamp(72px, 100dvh - 176px, 320px)"
        :show-arrow="false"
        :teleported="false"
        :disabled="!canSwitch || switching"
        @visible-change="workspaceOpen = $event"
        @command="changeWorkspace"
      >
        <button
          type="button"
          class="workspace-select"
          data-testid="workspace"
          :aria-label="[t('shell.workspace'), workspaceName].join(' ')"
          :title="workspaceName"
          :disabled="!canSwitch"
          :aria-disabled="switching || undefined"
        >
          <span class="workspace-symbol"><WorkspaceIcon :size="20" /></span>
          <span class="workspace-label">
            <small>{{ t('shell.workspace') }}</small>
            <strong v-if="workspaceName">{{ workspaceName }}</strong>
          </span>
          <ChevronsUpDown v-if="canSwitch" :size="14" />
        </button>
        <template #dropdown>
          <ElDropdownMenu>
            <ElDropdownItem
              v-for="item in workspaces"
              :key="item.id"
              :command="item.id"
              :data-testid="'workspace-option-' + item.id"
              :aria-current="item.id === workspace"
            >
              <span>{{ item.name }}</span>
              <Check v-if="item.id === workspace" :size="16" aria-hidden="true" />
            </ElDropdownItem>
          </ElDropdownMenu>
        </template>
      </ElDropdown>
      <nav class="side-nav" :aria-label="t('shell.navigation')">
        <p v-if="navigation.length" class="nav-heading">{{ t('shell.navigation') }}</p>
        <template v-for="entry in navigation" :key="entry.id + '-' + entry.path + '-' + entry.name">
          <div v-if="entry.group" class="nav-group">{{ entry.name }}</div>
          <RouterLink
            v-else
            :to="entry.path"
            :title="entry.name"
            :aria-label="entry.name"
            @click="closeDrawer"
            :class="{ current: route.path === entry.path }"
            :style="{ 'padding-inline-start': 12 + Math.min(entry.depth, 3) * 9 + 'px' }"
          >
            <component :is="icons[entry.id] || FolderTree" :size="17" />
            <span>{{ entry.name }}</span>
          </RouterLink>
        </template>
        <template v-if="appLinks.length && !s.me?.mustChangePassword">
          <p class="nav-heading mini-nav-heading">{{ t('shell.miniApps') }}</p>
          <RouterLink
            v-for="app in appLinks"
            :key="app.code"
            :to="app.path"
            :title="app.name"
            :aria-label="app.name"
            @click="closeDrawer"
            :class="{ current: route.meta.app === app.code }"
          >
            <component :is="icons[app.code]" :size="17" />
            <span>{{ app.name }}</span>
          </RouterLink>
        </template>
      </nav>
      <div class="sidebar-bottom">
        <RouterLink
          to="/account"
          :title="t('nav.account')"
          :aria-label="t('nav.account')"
          @click="closeDrawer"
          :class="{ current: route.name === 'account' }"
        >
          <span class="avatar">{{ s.me?.username?.[0]?.toUpperCase() }}</span>
          <span>
            <strong>{{ s.me?.displayName || s.me?.username }}</strong>
            <small>{{ t('nav.account') }}</small>
          </span>
          <ChevronRight :size="14" />
        </RouterLink>
        <button
          class="icon-button"
          :aria-label="t('shell.logout')"
          :title="t('shell.logout')"
          @click="signout"
        >
          <LogOut :size="16" />
        </button>
      </div>
    </aside>
    <div class="main-area" :inert="expanded">
      <header class="app-bar">
        <div class="crumbs">
          <button
            class="mobile-only icon-button"
            :aria-label="t('shell.navigation')"
            ref="opener"
            aria-controls="workspace-sidebar"
            :aria-expanded="expanded"
            @click="openDrawer"
          >
            <MenuIcon :size="21" />
          </button>
          <button
            class="desktop-only icon-button"
            data-testid="toggle-sidebar"
            :title="toggleText"
            :aria-label="toggleText"
            :aria-expanded="!compact"
            aria-controls="workspace-sidebar"
            @click="toggleSidebar"
          >
            <component :is="compact ? PanelLeftOpen : PanelLeftClose" :size="18" />
          </button>
          <RouterLink
            class="crumb-root"
            :to="platform ? '/p/overview' : workspace ? '/t/' + workspace + '/overview' : '/workspaces'"
          >
            {{ workspaceName || t('shell.workspace') }}
          </RouterLink>
          <ChevronRight :size="13" />
          <strong>{{ activeName }}</strong>
        </div>
        <LanguageSelect />
      </header>
      <main class="main-content">
        <div v-if="drawerError" role="alert" class="notice error">
          {{ errorText(drawerError, t) }}
        </div>
        <section v-if="unavailable" class="panel empty-box no-workspaces">
          <LayoutGrid :size="30" />
          <h1>{{ t('shell.appUnavailable') }}</h1>
          <p>{{ t('shell.appNoAccess') }}</p>
          <RouterLink :to="homePath()" class="text-button">{{ t('nav.overview') }}</RouterLink>
        </section>
        <RouterView
          v-else
          :key="
            route.name === 'tenant-admin' || route.name === 'platform-admin'
              ? route.fullPath
              : undefined
          "
        />
      </main>
    </div>
  </div>
</template>
