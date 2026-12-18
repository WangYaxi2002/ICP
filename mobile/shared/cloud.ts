import { ApiError, remote } from './api'
import type { Change, Data } from './offlineTypes'
import type { Account, Category, Entry, Page, Project } from '../ledger/model'
import type { Entry as CheckIn, Profile } from '../weight/model'

// Pages are individually consistent, but a second device can insert or delete
// between requests. Never install a partial or duplicate snapshot.
async function ledgerSnapshot(root: string) {
  const page = (n: number) => remote<Page>(root + '/entries?page=' + n + '&pageSize=100')
  const [accounts, categories, projects, first] = await Promise.all([
    remote<Account[]>(root + '/accounts'),
    remote<Category[]>(root + '/categories'),
    remote<Project[]>(root + '/projects'),
    page(1),
  ])
  const entries: Entry[] = []
  const ids = new Set<string>()
  for (let n = 1; ; n++) {
    const result = n === 1 ? first : await page(n)
    if (
      result.page !== n ||
      result.total !== first.total ||
      result.items.length !== Math.min(100, first.total - entries.length)
    ) return null
    for (const row of result.items) {
      if (ids.has(row.id)) return null
      ids.add(row.id)
      entries.push(row)
    }
    if (entries.length === first.total) break
  }
  const accountIds = new Set(accounts.map((r) => r.id))
  const categoryIds = new Set(categories.map((r) => r.id))
  const projectIds = new Set(projects.map((r) => r.id))
  if (accountIds.size !== accounts.length || categoryIds.size !== categories.length ||
      projectIds.size !== projects.length) return null
  if (entries.some((r) =>
    !accountIds.has(r.accountId) ||
    (r.toAccountId && !accountIds.has(r.toAccountId)) ||
    (r.categoryId && !categoryIds.has(r.categoryId)) ||
    (r.projectId && !projectIds.has(r.projectId))
  )) return null
  return { accounts, categories, projects, entries }
}

export async function pull(root: string): Promise<Data> {
  if (!root) {
    const { entries, profile } = await remote<{ entries: CheckIn[]; profile: Profile }>(
      '/weight?range=all',
    )
    if (!profile || !Array.isArray(entries) ||
        new Set(entries.map((r) => r.date)).size !== entries.length)
      throw new ApiError(502, 'BAD_SERVER')
    return { entries, profile }
  }
  const data = (await ledgerSnapshot(root)) ?? (await ledgerSnapshot(root))
  if (!data) throw new ApiError(503, 'BAD_SERVER')
  return data
}

// Match only writable fields. A balance, joined display name or timestamp
// changing cannot by itself turn a successful retry into a second insertion.
const fields = {
  accounts: ['name', 'archived', 'openingBalance'],
  categories: ['name', 'archived', 'type'],
  projects: ['name', 'archived', 'budget'],
  entries: ['type', 'date', 'amount', 'accountId', 'toAccountId', 'categoryId', 'projectId', 'note'],
  weight: ['date', 'kg', 'note'],
}
type Row = Account | Category | Project | Entry | CheckIn

function same(left: unknown, right: unknown, keys: string[]) {
  if (!left || !right) return left === right
  const a = left as Record<string, unknown>, b = right as Record<string, unknown>
  return keys.every((key) => a[key] === b[key])
}

function sameProfile(profile: Profile, other: Profile | null) {
  if (!other) return profile.heightCm === null && profile.goal === null
  return profile.heightCm === other.heightCm &&
    same(profile.goal, other.goal, ['type', 'startKg', 'targetKg', 'targetDate'])
}

function conflict(): never {
  throw new ApiError(409, 'SYNC_CONFLICT')
}

interface Target {
  rows: Row[]
  current?: Row
  collision?: Row | null
  kind: keyof typeof fields
}

function target(data: Data, change: Change): Target {
  const path = change.path.split('?')[0]
  if ('profile' in data) {
    const date = /^\/weight\/entries\/(\d{4}-\d\d-\d\d)$/.exec(path)?.[1]
    if (!date) return conflict()
    const original = (change.before as CheckIn | null)?.date ?? date
    const current = data.entries.find((e) => e.date === original)
    const collision = date === original ? undefined : data.entries.find((e) => e.date === date)
    return { rows: data.entries, current, collision, kind: 'weight' }
  }
  const [, collection, id] = path.split('/')
  if (collection === 'entries') {
    const current = data.entries.find((e) => e.id === (id || change.id))
    // The server allows an archived reference only on an edit that keeps it.
    const wanted = change.after as Entry | null
    if (wanted) {
      for (const field of ['accountId', 'toAccountId', 'categoryId', 'projectId'] as const) {
        if (!wanted[field] || wanted[field] === current?.[field]) continue
        const rows = field === 'categoryId' ? data.categories
          : field === 'projectId' ? data.projects : data.accounts
        const ref = rows.find((r) => r.id === wanted[field])
        if (!ref || ref.archived)
          return { rows: data.entries, current, collision: ref ?? null, kind: 'entries' }
      }
    }
    return { rows: data.entries, current, kind: 'entries' }
  }
  if (collection !== 'accounts' && collection !== 'categories' && collection !== 'projects')
    return conflict()
  const rows: (Account | Category | Project)[] = data[collection]
  const wanted = change.after as Category
  const match = rows.find((r) =>
    r.name.toLowerCase() === wanted.name.toLowerCase() && (!('type' in r) || r.type === wanted.type),
  )
  const current = change.method === 'POST' ? match : rows.find((r) => r.id === id)
  return { rows, current, collision: match !== current ? match : undefined, kind: collection }
}

export function describeConflict(cloud: Data, change: Change): unknown {
  if ('profile' in cloud && change.path === '/weight/profile') return cloud.profile
  const { current, collision } = target(cloud, change)
  return collision !== undefined ? collision : current ?? null
}

// An explicit resolution can replace the same record, never a different
// directory item with a colliding name or a check-in at an occupied destination.
export function canForce(change: Change, server: unknown): boolean {
  if (!server || typeof server !== 'object' || change.method === 'POST') return false
  if (change.path === '/weight/profile') return true
  if (change.path.startsWith('/weight/entries/')) {
    const original = (change.before as CheckIn | null)?.date ?? change.path.split('?')[0].split('/')[3]
    return original === (server as CheckIn).date
  }
  if (change.path.startsWith('/entries/') && !('updatedAt' in server)) return false
  return 'id' in server && change.path.split('?')[0].split('/')[2] === server.id
}

async function submit(root: string, cloud: Data, change: Change, force: boolean) {
  const { method, before, after } = change
  if ('profile' in cloud && change.path === '/weight/profile') {
    const desired = (after ?? change.body) as Profile
    if (sameProfile(cloud.profile, desired)) return cloud.profile
    if (!force && !sameProfile(cloud.profile, before as Profile | null)) return conflict()
    await remote(change.path, 'PUT', { ...desired, expectedProfile: cloud.profile })
    cloud.profile = desired
    return desired
  }

  const { rows, current, collision, kind } = target(cloud, change)
  const keys = fields[kind]
  if (collision !== undefined) {
    // A date move can have succeeded just before the connection failed.
    if (collision && !current && 'profile' in cloud && same(collision, after, keys)) return collision
    return conflict()
  }
  if (current && same(current, after, keys)) return current
  if (!current && method === 'DELETE') return null
  if (!current && before != null) return conflict()
  if (current && (!same(current, before, [...keys, 'updatedAt']) || method === 'POST')) {
    if (!force || !canForce(change, current)) return conflict()
  }

  let path = root + change.path.split('?')[0]
  const body = { ...change.body }
  const versioned = kind === 'entries' || kind === 'weight'
  if (!current && 'profile' in cloud) {
    body.createOnly = true
  } else if (current && !versioned) {
    // The directory has no revision number. Only its editable fields belong
    // in the compare-and-set condition, especially for a changing balance.
    body.expectedItem = Object.fromEntries(Object.entries(current).filter(([key]) => keys.includes(key)))
  } else if (current) {
    if (!('updatedAt' in current) || !current.updatedAt) throw new ApiError(502, 'BAD_SERVER')
    if (method === 'DELETE') path += '?expectedUpdatedAt=' + encodeURIComponent(current.updatedAt)
    else {
      body.expectedUpdatedAt = current.updatedAt
      if ('profile' in cloud) {
        body.originalDate = current.date
        delete body.createOnly
      }
    }
  }
  const headers = method === 'POST' && change.path === '/entries'
    ? { 'Idempotency-Key': change.id }
    : undefined
  const result = await remote<Row>(path, method, method === 'DELETE' ? undefined : body, headers)
  if (method !== 'DELETE' && (
    !result ||
    (!('profile' in cloud) && !('id' in result && result.id)) ||
    (versioned && !('updatedAt' in result && result.updatedAt))
  )) throw new ApiError(502, 'BAD_SERVER')
  if (current) rows.splice(rows.indexOf(current), 1)
  if (method === 'DELETE') return null
  // Ledger mutation replies omit display names, which the local view resolves by ID.
  const saved = { ...(after as Row), ...result }
  rows.push(saved)
  return saved
}

export async function push(root: string, cloud: Data, change: Change, force: boolean): Promise<unknown> {
  try {
    return await submit(root, cloud, change, force)
  } catch (e) {
    if (e instanceof ApiError && (e.status === 409 || e.status === 404)) return conflict()
    throw e
  }
}
