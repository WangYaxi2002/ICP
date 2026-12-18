import { computed, onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { api, ApiError, connect, native, forgetSession } from './api'
import { ledger, tr } from './i18n'

interface Membership {
  tenantId: string
  tenantName: string
}
interface Me {
  id: string
  username: string
  displayName?: string
  activeTenantId: string | null
  mustChangePassword: boolean
  memberships: Membership[]
}
interface Access {
  permissions: string[]
  menus: { enabled: boolean; route: string }[]
}
type Stage = 'login' | 'password' | 'choose' | 'denied' | 'ready' | 'error' | 'loading'

export function useMobileSession() {
  const stage = ref<Stage>('loading')
  const me = shallowRef<Me>()
  const error = shallowRef<unknown>()
  const busy = ref(false),
    writable = ref(false),
    refresh = ref(0)
  const sheet = ref<'account' | 'workspace' | ''>('')
  const account = ref(''),
    secret = ref(''),
    replacement = ref(''),
    repeat = ref('')
  const address = ref(native?.server() || ''),
    draft = ref(address.value)
  const configuring = ref(!!native && !address.value)
  const current = computed(() =>
    me.value?.memberships.find((m) => m.tenantId === me.value?.activeTenantId),
  )
  const label = computed(() => current.value?.tenantName || tr('个人空间', 'Personal space'))
  const initial = computed(() =>
    Array.from(me.value?.displayName || me.value?.username || 'I')[0].toUpperCase(),
  )
  let revision = 0,
    lastRefresh = 0
  function clearPasswords() {
    secret.value = ''
    replacement.value = ''
    repeat.value = ''
  }
  function signedOut(expired = false) {
    ++revision
    sheet.value = ''
    clearPasswords()
    me.value = undefined
    writable.value = false
    busy.value = false
    stage.value = 'login'
    error.value = expired ? new ApiError(401, 'SESSION_EXPIRED') : undefined
  }
  async function resolveUser(user: Me, rev: number) {
    if (rev !== revision) return
    me.value = user
    if (user.mustChangePassword) {
      stage.value = 'password'
      return
    }
    if (!user.activeTenantId && user.memberships.length) {
      if (user.memberships.length > 1) {
        stage.value = 'choose'
        return
      }
      user = await api<Me>('/auth/switch-tenant', 'POST', {
        tenantId: user.memberships[0].tenantId,
      })
      if (rev !== revision) return
      me.value = user
    }
    const [catalog, access] = await Promise.all([
      api<{ code: string; enabled: boolean }[]>('/apps/catalog'),
      ledger && user.activeTenantId
        ? api<Access>('/tenants/' + user.activeTenantId + '/access')
        : null,
    ])
    if (rev !== revision) return
    const allowed = catalog.some(
      (app) => app.enabled && app.code === (ledger ? 'ledger' : 'weight'),
    )
    const canRead =
      !ledger ||
      (!!access &&
        access.permissions.includes('ledger:book:read') &&
        access.menus.some((menu) => menu.enabled && menu.route === 'ledger'))
    writable.value = !!access?.permissions.includes('ledger:book:write')
    stage.value = allowed && canRead ? 'ready' : 'denied'
    refresh.value++
    lastRefresh = Date.now()
  }
  async function run(action: () => Promise<Me>, quiet = false) {
    if (busy.value) return
    const rev = ++revision
    busy.value = true
    error.value = undefined
    try {
      const user = await action()
      if (rev !== revision) return
      clearPasswords()
      sheet.value = ''
      await resolveUser(user, rev)
    } catch (e) {
      if (rev !== revision) return
      if (
        e instanceof ApiError &&
        e.status === 401 &&
        ['UNAUTHENTICATED', 'SESSION_EXPIRED'].includes(e.code)
      ) {
        signedOut(!!me.value)
        return
      }
      error.value = e
      if (me.value && e instanceof ApiError && e.status === 403) {
        sheet.value = ''
        stage.value = 'denied'
      } else if (!quiet || stage.value !== 'ready') {
        if (
          !['login', 'password'].includes(stage.value) ||
          (me.value && !me.value.mustChangePassword)
        )
          stage.value = 'error'
      }
    } finally {
      if (rev === revision) busy.value = false
    }
  }
  const reload = (quiet = false) => run(() => api<Me>('/me'), quiet)
  async function submit() {
    const changing = stage.value === 'password'
    if ((!changing && !account.value.trim()) || !secret.value) {
      error.value = new ApiError(400, 'MISSING_FIELDS')
      return
    }
    if (changing && replacement.value !== repeat.value) {
      error.value = new ApiError(400, 'PASSWORD_MISMATCH')
      return
    }
    if (
      changing &&
      (Array.from(replacement.value).length < 10 ||
        new TextEncoder().encode(replacement.value).length > 72)
    ) {
      error.value = new ApiError(400, 'INVALID_PASSWORD')
      return
    }
    await run(() =>
      changing
        ? api<Me>('/auth/change-password', 'POST', {
            currentPassword: secret.value,
            newPassword: replacement.value,
          })
        : api<Me>('/auth/login', 'POST', {
            username: account.value.trim(),
            password: secret.value,
          }),
    )
  }
  async function saveServer() {
    if (busy.value) return
    busy.value = true
    error.value = undefined
    try {
      address.value = await connect(draft.value.trim())
      draft.value = address.value
      configuring.value = false
      account.value = ''
      clearPasswords()
    } catch (e) {
      error.value = e
    } finally {
      busy.value = false
    }
  }
  async function switchTenant(id: string) {
    if (busy.value) return
    sheet.value = ''
    stage.value = 'loading'
    await run(() => api<Me>('/auth/switch-tenant', 'POST', { tenantId: id }))
  }
  async function logout() {
    if (busy.value) return
    busy.value = true
    try {
      await api('/auth/logout', 'POST')
      signedOut()
      account.value = ''
    } catch (e) {
      if (native) {
        await forgetSession()
        signedOut()
        account.value = ''
      } else if (me.value) error.value = e
    } finally {
      busy.value = false
    }
  }
  function expired() {
    if (me.value) signedOut(true)
  }
  function verifyAccess() {
    if (!busy.value && stage.value === 'ready') {
      stage.value = 'loading'
      void reload()
    }
  }
  function resume() {
    if (
      !document.hidden &&
      me.value &&
      !busy.value &&
      stage.value === 'ready' &&
      Date.now() - lastRefresh > 3000
    )
      void reload(true)
  }
  function back(e: Event) {
    if (sheet.value || (configuring.value && address.value)) {
      e.preventDefault()
      sheet.value = ''
      configuring.value = false
      error.value = undefined
    }
  }
  onMounted(() => {
    window.addEventListener('icp:expired', expired)
    window.addEventListener('icp:check-access', verifyAccess)
    window.addEventListener('icp:resume', resume)
    window.addEventListener('icp:back', back)
    document.addEventListener('visibilitychange', resume)
    if (configuring.value) stage.value = 'login'
    else void reload()
  })
  onUnmounted(() => {
    ++revision
    window.removeEventListener('icp:expired', expired)
    window.removeEventListener('icp:check-access', verifyAccess)
    window.removeEventListener('icp:resume', resume)
    window.removeEventListener('icp:back', back)
    document.removeEventListener('visibilitychange', resume)
  })
  return {
    me,
    stage,
    busy,
    error,
    writable,
    refresh,
    sheet,
    account,
    secret,
    replacement,
    repeat,
    initial,
    configuring,
    address,
    draft,
    current,
    label,
    submit,
    switchTenant,
    reload,
    logout,
    saveServer,
  }
}
