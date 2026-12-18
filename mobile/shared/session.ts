import { computed, onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { api, ApiError, connect, native, forgetSession, hasStorage, online } from './api'
import { tr } from './i18n'
import {
  automatic, checkAccess, closeSpace, openCloud, openDevice, restore, suspendSpace, sync,
} from './offline'

interface Membership {
  tenantId: string
  tenantName: string
}
export interface Me {
  id: string
  username: string
  displayName?: string
  activeTenantId: string | null
  mustChangePassword: boolean
  memberships: Membership[]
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
  const deviceOnly = computed(() => me.value?.id === 'local')
  const label = computed(() => deviceOnly.value ? tr('本机空间', 'On this device') :
    current.value?.tenantName || tr('个人空间', 'Personal space'))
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
    void closeSpace().catch(e => { error.value = e })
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
    const access = await checkAccess(user)
    if (rev !== revision) return
    writable.value = access.writable
    if (access.allowed && hasStorage) {
      await openCloud({ me: user, address: address.value, writable: access.writable })
      if (rev !== revision) return
    }
    stage.value = access.allowed ? 'ready' : 'denied'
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
  function reload(quiet = false) {
    if (hasStorage && stage.value === 'ready') {
      if (deviceOnly.value) refresh.value++
      else return sync()
      return
    }
    return run(() => api<Me>('/me'), quiet)
  }
  function ready(identity: { me: Me; writable: boolean }) {
    clearPasswords()
    error.value = undefined
    sheet.value = ''
    me.value = identity.me
    writable.value = identity.writable
    stage.value = 'ready'
    lastRefresh = Date.now()
    refresh.value++
  }
  async function useDevice() {
    if (busy.value || !hasStorage) return
    busy.value = true
    try {
      ready(await openDevice())
      configuring.value = false
    } catch (e) {
      error.value = e
    } finally {
      busy.value = false
    }
  }
  function connectCloud() {
    signedOut()
    configuring.value = !address.value
    draft.value = address.value
  }
  async function startup() {
    try {
      const session = hasStorage ? await restore(address.value) : null
      if (session && session !== 'signed-out') {
        configuring.value = false
        ready(session)
      } else if (configuring.value || session === 'signed-out' || (hasStorage && !online()))
        stage.value = 'login'
      else await reload()
    } catch (e) {
      error.value = e
      stage.value = 'error'
    }
  }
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
    const switching = hasStorage && stage.value === 'ready'
    if (switching && me.value?.activeTenantId === id) return
    if (switching && !online()) {
      error.value = new ApiError(0, 'NETWORK_ERROR')
      return
    }
    stage.value = 'loading'
    if (switching) suspendSpace()
    await run(async () => {
      try {
        const user = await api<Me>('/auth/switch-tenant', 'POST', { tenantId: id })
        if (switching) await closeSpace()
        return user
      } catch (e) {
        if (switching && e instanceof ApiError && (e.status === 0 || e.status >= 500)) {
          const previous = await restore(address.value)
          if (previous && previous !== 'signed-out') ready(previous)
        } else if (switching) await closeSpace()
        throw e
      }
    }, switching)
  }
  async function logout() {
    if (busy.value) return
    busy.value = true
    if (hasStorage) {
      sheet.value = ''
      stage.value = 'loading'
    }
    try {
      await closeSpace()
      if (hasStorage && !online()) await forgetSession()
      else await api('/auth/logout', 'POST')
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
      void closeSpace().then(() => reload()).catch(e => {
        error.value = e
        stage.value = 'error'
      })
    }
  }
  function resume() {
    if (hasStorage) {
      automatic()
      return
    }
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
  const refreshData = () => {
    error.value = undefined
    refresh.value++
  }
  const identityChanged = (e: Event) => { me.value = (e as CustomEvent<Me>).detail }
  const syncNow = () => { void sync() }
  let timer: ReturnType<typeof setInterval>
  onMounted(() => {
    if (hasStorage) {
      window.addEventListener('icp:local-change', refreshData)
      window.addEventListener('icp:identity', identityChanged)
      window.addEventListener('icp:sync-now', syncNow)
      window.addEventListener('icp:connectivity', automatic)
      window.addEventListener('online', automatic)
      window.addEventListener('offline', automatic)
      timer = setInterval(automatic, 60000)
    }
    window.addEventListener('icp:expired', expired)
    window.addEventListener('icp:check-access', verifyAccess)
    window.addEventListener('icp:resume', resume)
    window.addEventListener('icp:back', back)
    document.addEventListener('visibilitychange', resume)
    void startup()
  })
  onUnmounted(() => {
    ++revision
    clearInterval(timer)
    window.removeEventListener('icp:local-change', refreshData)
    window.removeEventListener('icp:identity', identityChanged)
    window.removeEventListener('icp:sync-now', syncNow)
    window.removeEventListener('icp:connectivity', automatic)
    window.removeEventListener('online', automatic)
    window.removeEventListener('offline', automatic)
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
    deviceOnly,
    useDevice,
    connectCloud,
  }
}
