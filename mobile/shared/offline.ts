import { reactive } from 'vue'
import {
  ApiError, cancelRequests, exportLocal, hasStorage, installStore, online,
  readLocal, remote, writeLocal,
} from './api'
import { ledger } from './i18n'
import { canForce, describeConflict, pull, push } from './cloud'
import {
  acknowledge, affected, applyChange, copy, countItems, importMissing, merged, translate, translatePath,
} from './changes'
import * as book from '../ledger/local'
import * as journal from '../weight/local'
import type { Data, LocalDocument } from './offlineTypes'
import type { Me } from './session'

interface Status {
  state: 'local' | 'offline' | 'manual' | 'syncing' | 'synced' | 'conflict' | 'error'
  pending: number
  lastSync: string
  auto: boolean
  issue: string
  importCount: number
  offerImport: boolean
  conflict: null | { path: string; local: unknown; cloud: unknown; canForce: boolean; count: number }
}
const initial: Status = {
  state: 'local', pending: 0, lastSync: '', auto: true, issue: '', importCount: 0,
  offerImport: false, conflict: null,
}
export const syncStatus = reactive<Status>({ ...initial })

interface Identity {
  address: string
  me: Me
  writable: boolean
}
interface Space extends Identity {
  root: string
  key: string
  doc: LocalDocument
  aliases: Map<string, string>
  running: boolean
  checking: boolean
}

let active: Space | undefined
let serial = Promise.resolve()
let scheduled: ReturnType<typeof setTimeout> | undefined
// Serialize SQLite read/modify/write operations, never queue local edits behind a network call.
function locked<T>(action: () => Promise<T>) {
  const result = serial.then(action)
  serial = result.then(() => {}, () => {})
  return result
}
function assertActive(space: Space) {
  if (space !== active) throw new ApiError(0, 'CANCELLED')
}
function notify() {
  window.dispatchEvent(new Event('icp:local-change'))
}
function issue(error: unknown) {
  const code = error instanceof ApiError ? error.code : 'LOCAL_STORAGE_ERROR'
  syncStatus.issue = code
  syncStatus.state = code === 'NETWORK_ERROR' ? 'offline' : 'error'
}
function empty(data: Data): LocalDocument {
  return { data, pending: [], modified: '', lastSync: '', imported: '', auto: true }
}
function paths(me: Me) {
  return {
    root: ledger ? '/tenants/' + me.activeTenantId + '/ledger' : '',
    key: 'v1:' + me.id + (ledger ? ':ledger:' + me.activeTenantId : ':weight'),
  }
}

export async function checkAccess(user: Me) {
  const [catalog, access] = await Promise.all([
    remote<{ code: string; enabled: boolean }[]>('/apps/catalog'),
    ledger && user.activeTenantId
      ? remote<{ permissions: string[]; menus: { enabled: boolean; route: string }[] }>(
          '/tenants/' + user.activeTenantId + '/access',
        )
      : null,
  ])
  const allowed = catalog.some(app => app.enabled && app.code === (ledger ? 'ledger' : 'weight'))
  const supported = !ledger || (!!access && access.permissions.includes('ledger:book:read')
    && access.menus.some(menu => menu.enabled && menu.route === 'ledger'))
  return { allowed: allowed && supported, writable: !ledger || !!access?.permissions.includes('ledger:book:write') }
}

async function persist(s: Space, doc: LocalDocument) {
  assertActive(s)
  await writeLocal(s.address, s.key, doc)
  assertActive(s)
  s.doc = doc
  syncStatus.auto = doc.auto
  syncStatus.pending = doc.pending.length
  syncStatus.lastSync = doc.lastSync
  if (syncStatus.conflict && doc.pending.length)
    syncStatus.conflict.count = affected(doc.pending).size
}

function start(identity: Identity, doc: LocalDocument, count: number, offer: boolean) {
  const s: Space = {
    ...identity, ...paths(identity.me), doc, aliases: new Map(), running: false, checking: false,
  }
  if (!s.address) s.key = 'device'
  // A failed SQLite transaction during sign-out must not revive the previous account.
  // Only clear this independent fuse after saving a new, verified identity.
  try { localStorage.removeItem('icp.mobile.signedOut') } catch {}
  active = s
  Object.assign(syncStatus, initial, {
    state: !s.address ? 'local' : !doc.auto ? 'manual' : online() ? 'synced' : 'offline',
    auto: doc.auto, pending: doc.pending.length, lastSync: doc.lastSync,
    importCount: count, offerImport: !!count && offer && identity.writable,
  })
}

export async function openDevice() {
  const me: Me = {
    id: 'local', username: 'local', activeTenantId: 'local', memberships: [], mustChangePassword: false,
  }
  return locked(async () => {
    const doc = await readLocal<LocalDocument>('', 'device') ?? empty(ledger
      ? { entries: [], accounts: [], categories: [], projects: [] }
      : { entries: [], profile: { goal: null, heightCm: null } })
    const identity = { me, writable: true, address: '' }
    await writeLocal('', 'active', identity)
    start(identity, doc, 0, false)
    return identity
  })
}

export async function openCloud(identity: Identity, restoring = false) {
  const { address, me } = identity
  const { root, key } = paths(me)
  if (!address || !me.id || me.mustChangePassword || (ledger && !me.activeTenantId))
    throw new ApiError(403, 'FORBIDDEN')
  const saved = await locked(() => readLocal<LocalDocument>(address, key))
  if (!saved && restoring) throw new ApiError(0, 'LOCAL_STORAGE_ERROR')
  const doc = saved ?? empty(await pull(root))
  await locked(async () => {
    if (!saved) {
      doc.lastSync = new Date().toISOString()
      await writeLocal(address, key, doc)
    }
    const guest = await readLocal<LocalDocument>('', 'device')
    const count = guest && guest.modified !== doc.imported ? countItems(guest.data) : 0
    if (!restoring) await writeLocal('', 'active', identity)
    start(identity, doc, count, !restoring)
  })
  if (saved) automatic()
}

export async function restore(address: string) {
  try {
    if (localStorage.getItem('icp.mobile.signedOut')) return 'signed-out'
  } catch {}
  const saved = await locked(() => readLocal<Identity | 'signed-out'>('', 'active'))
  if (!saved || saved === 'signed-out') return saved
  if (!saved.address) return openDevice()
  if (saved.address !== address) return 'signed-out'
  await openCloud(saved, true)
  return saved
}

export function suspendSpace() {
  clearTimeout(scheduled)
  active = undefined
  cancelRequests()
  Object.assign(syncStatus, initial)
}
export function closeSpace() {
  suspendSpace()
  if (!hasStorage) return Promise.resolve()
  try { localStorage.setItem('icp.mobile.signedOut', '1') } catch {}
  return locked(() => writeLocal('', 'active', 'signed-out'))
}

function schedule(delay = 180) {
  const s = active
  if (!s?.address || !s.doc.auto || syncStatus.conflict) return
  clearTimeout(scheduled)
  if (!s.running) syncStatus.state = online() ? 'syncing' : 'offline'
  scheduled = setTimeout(() => {
    if (active === s && s.doc.auto && !syncStatus.conflict) void sync()
  }, delay)
}

function afterEdit(s: Space) {
  if (!s.address || s.running || syncStatus.conflict) return
  if (!s.doc.auto) syncStatus.state = 'manual'
  else schedule()
}
function current(path: string) {
  const s = active
  if (!s || !path.startsWith(s.root + (ledger ? '/' : '/weight')))
    throw new ApiError(403, 'FORBIDDEN')
  return s
}

if (hasStorage) installStore({
  async request(path, method, body, headers) {
    const s = current(path)
    if (method === 'GET') {
      const route = translatePath(path.slice(s.root.length), s.aliases)
      const data = s.doc.data
      return copy('profile' in data ? journal.read(data, route) : book.read(data, route))
    }
    return locked(async () => {
      assertActive(s)
      if (!s.writable) throw new ApiError(403, 'FORBIDDEN')
      const doc = copy(s.doc)
      const fields = copy(body ?? {}) as Record<string, unknown>
      translate(fields, s.aliases)
      const route = translatePath(path.slice(s.root.length), s.aliases)
      const result = applyChange(doc, !!s.address, route, method, fields, headers['Idempotency-Key'])
      await persist(s, doc)
      afterEdit(s)
      return result
    })
  },
  async export(path, filename) {
    const s = current(path)
    const route = translatePath(path.slice(s.root.length), s.aliases)
    const data = s.doc.data
    await exportLocal(s.address, filename, 'profile' in data ? journal.csv(data, route) : book.csv(data, route))
  },
})

export function skipImport() {
  syncStatus.offerImport = false
}
export async function importDevice() {
  const s = active
  if (!s?.address || !s.writable || s.running || !syncStatus.importCount) return
  skipImport()
  try {
    await locked(async () => {
      assertActive(s)
      const guest = await readLocal<LocalDocument>('', 'device')
      if (!guest) return
      const doc = copy(s.doc)
      await importMissing(doc, guest, s.root)
      await persist(s, doc)
      syncStatus.importCount = 0
      afterEdit(s)
      notify()
    })
  } catch (e) {
    if (s === active) issue(e)
  }
}
export async function toggleAuto() {
  const s = active
  if (!s?.address || s.running) return
  clearTimeout(scheduled)
  try {
    await locked(async () => {
      await persist(s, { ...s.doc, auto: !s.doc.auto })
      if (syncStatus.conflict) return
      if (s.doc.auto) schedule(0)
      else syncStatus.state = 'manual'
    })
  } catch (e) {
    if (s === active) issue(e)
  }
}

// Recheck the server session and permissions before any upload. The cached identity is
// solely for offline use and is never sufficient to authorize a remote operation.
async function verify(s: Space) {
  const me = await remote<Me>('/me')
  assertActive(s)
  if (me.id !== s.me.id || me.mustChangePassword || me.activeTenantId !== s.me.activeTenantId) {
    window.dispatchEvent(new Event('icp:check-access'))
    return false
  }
  const access = await checkAccess(me)
  assertActive(s)
  if (!access.allowed || s.writable !== access.writable) {
    window.dispatchEvent(new Event('icp:check-access'))
    return false
  }
  if (JSON.stringify(me) !== JSON.stringify(s.me)) {
    await locked(async () => {
      assertActive(s)
      await writeLocal('', 'active', { address: s.address, me, writable: s.writable })
      assertActive(s)
      s.me = me
      window.dispatchEvent(new CustomEvent('icp:identity', { detail: me }))
    })
  }
  return true
}

function showConflict(s: Space, cloud: Data) {
  const op = s.doc.pending[0]
  const server = describeConflict(cloud, op)
  syncStatus.state = 'conflict'
  syncStatus.conflict = {
    path: op.path, local: op.after, cloud: server, canForce: canForce(op, server),
    count: affected(s.doc.pending).size,
  }
}

export async function sync(choice?: 'local' | 'cloud') {
  const s = active
  if (!s?.address || s.running) return
  clearTimeout(scheduled)
  if (!online()) {
    syncStatus.state = syncStatus.conflict ? 'conflict' : 'offline'
    return
  }
  const decision = choice && syncStatus.conflict ? copy(syncStatus.conflict) : null
  s.running = true
  syncStatus.state = 'syncing'
  syncStatus.issue = ''
  let retry = false
  try {
    if (!(await verify(s))) return
    let cloud = await pull(s.root)
    assertActive(s)
    if (!s.writable && s.doc.pending.length) {
      // A read-only downgrade must neither upload nor silently discard offline edits.
      await locked(async () => {
        await persist(s, { ...s.doc, data: merged(cloud, s.doc.pending) })
        notify()
      })
      throw new ApiError(403, 'FORBIDDEN')
    }
    let force = false
    if (decision && s.doc.pending.length) {
      const live = describeConflict(cloud, s.doc.pending[0])
      if (JSON.stringify(live) !== JSON.stringify(decision.cloud)) {
        showConflict(s, cloud)
        return
      }
      if (choice === 'cloud') {
        await locked(async () => {
          assertActive(s)
          const discard = affected(s.doc.pending)
          if (discard.size !== decision.count) throw new ApiError(409, 'SYNC_CONFLICT')
          const pending = s.doc.pending.filter(op => !discard.has(op.stamp))
          await persist(s, { ...s.doc, data: merged(cloud, pending), pending })
          syncStatus.conflict = null
          notify()
        })
      } else force = decision.canForce
    }
    while (s.doc.pending.length) {
      assertActive(s)
      if (!s.writable) throw new ApiError(403, 'FORBIDDEN')
      const change = s.doc.pending[0]
      let saved
      try {
        saved = await push(s.root, cloud, change, force)
      } catch (error) {
        if (!(error instanceof ApiError) || error.code !== 'SYNC_CONFLICT') throw error
        // A server-side version check can fail after pull. Show the actual competing version.
        assertActive(s)
        cloud = await pull(s.root)
        await locked(async () => {
          await persist(s, { ...s.doc, data: merged(cloud, s.doc.pending) })
          showConflict(s, cloud)
          notify()
        })
        return
      }
      force = false
      await locked(async () => {
        assertActive(s)
        const doc = copy(s.doc)
        const aliases = acknowledge(doc, saved)
        await persist(s, doc)
        for (const [from, to] of aliases) s.aliases.set(from, to)
        syncStatus.conflict = null
      })
    }
    await locked(async () => {
      assertActive(s)
      // A save may have completed while we were waiting for the SQLite writer.
      if (s.doc.pending.length) {
        retry = true
        return
      }
      const changed = JSON.stringify(cloud) !== JSON.stringify(s.doc.data)
      await persist(s, { ...s.doc, data: cloud, lastSync: new Date().toISOString() })
      syncStatus.conflict = null
      syncStatus.state = 'synced'
      if (changed) notify()
    })
  } catch (e) {
    if (s === active) issue(e)
  } finally {
    s.running = false
    if (s === active && retry) {
      if (s.doc.auto) schedule(0)
      else syncStatus.state = 'manual'
    }
  }
}

export function automatic() {
  const s = active
  if (!s?.address || document.hidden || s.running) return
  if (s.doc.auto && !syncStatus.conflict) return schedule(0)
  // The sync toggle controls business data only. Still honor revoked access and expired
  // sessions when the app returns to the foreground or the network comes back.
  if (!online() || s.checking) return
  s.checking = true
  void verify(s).catch(e => {
    if (s === active && e instanceof ApiError && [401, 403].includes(e.status))
      window.dispatchEvent(new Event('icp:check-access'))
  }).finally(() => { s.checking = false })
}
