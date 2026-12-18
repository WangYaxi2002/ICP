import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { api, send, ApiError } from './api'
import { launchPermission, type AppItem } from './apps/catalog'
export interface Membership {
  tenantId: string
  tenantName: string
  roleIds: string[]
  roleNames: string[]
}
export interface Me {
  id: string
  username: string
  displayName?: string
  platformAdmin: boolean
  mustChangePassword: boolean
  activeTenantId: string | null
  memberships: Membership[]
}
export interface Menu {
  id: string
  parentId: string | null
  nameZh: string
  nameEn: string
  route: string | null
  sortOrder: number
  enabled: boolean
  permissionCode: string | null
}
interface Access {
  tenant: { id: string; name: string }
  menus: Menu[]
  permissions: string[]
  roles: { id: string; name: string; isAdmin: boolean }[]
}
export const useSession = defineStore('session', () => {
  const me = ref<Me | null>(null),
    access = ref<Access | null>(null),
    apps = ref<AppItem[]>([]),
    ready = ref(false)
  const activeTenantId = computed(() => me.value?.activeTenantId || '')
  const permissions = computed(() => access.value?.permissions || [])
  const can = (code: string) => permissions.value.includes(code)
  const workspaceApps = computed(() =>
    apps.value.filter((app) => {
      if (!app.enabled || !can(launchPermission[app.code])) return false
      // The personal journal has no tenant menu route.
      return app.code === 'weight' || access.value?.menus.some((m) => m.enabled && m.route === app.code)
    }),
  )
  let generation = 0
  let appRequest = 0
  async function loadApps() {
    const request = ++appRequest
    if (!me.value || me.value.mustChangePassword) {
      apps.value = []
      return
    }
    const catalog = await api<AppItem[]>('/apps/catalog')
    if (request === appRequest) apps.value = catalog
  }
  async function refreshWorkspace() {
    const revision = ++generation
    const value = me.value
    const tenant = value?.activeTenantId && !value.mustChangePassword ? value.activeTenantId : null
    const [next] = await Promise.all([
      tenant ? api<Access>('/tenants/' + encodeURIComponent(tenant) + '/access') : null,
      loadApps(),
    ])
    if (revision === generation) access.value = next
  }
  async function setMe(value: Me | null) {
    if (me.value?.id !== value?.id || me.value?.activeTenantId !== value?.activeTenantId) {
      apps.value = []
      access.value = null
    }
    me.value = value
    await refreshWorkspace()
  }
  async function reload() {
    try {
      await setMe(await api<Me>('/me'))
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) await setMe(null)
      else throw e
    }
    ready.value = true
  }
  async function switchTenant(id: string) {
    const next = await send<Me>('/auth/switch-tenant', 'POST', { tenantId: id })
    await setMe(next)
  }
  async function logout() {
    await send('/auth/logout', 'POST')
    await setMe(null)
  }
  const canDownload = computed(
    () =>
      can('icp:file:download') &&
      !!access.value?.menus.some((menu) => menu.enabled && menu.route === 'downloads'),
  )
  return {
    me,
    access,
    apps,
    workspaceApps,
    ready,
    activeTenantId,
    permissions,
    can,
    canDownload,
    setMe,
    reload,
    loadApps,
    refreshWorkspace,
    switchTenant,
    logout,
  }
})
