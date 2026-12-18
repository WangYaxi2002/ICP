import * as book from '../ledger/local'
import * as journal from '../weight/local'
import { key } from '../ledger/model'
import type { Change, Data, LocalDocument } from './offlineTypes'

export function copy<T>(value: T): T {
  return value == null ? value : JSON.parse(JSON.stringify(value))
}

function previous(data: Data, path: string, body: Change['body']) {
  const parts = path.split('?')[0].split('/')
  if ('profile' in data) {
    if (path === '/weight/profile') return data.profile
    return data.entries.find(row => row.date === (body.originalDate ?? parts[3])) ?? null
  }
  const kind = parts[1] as keyof book.LedgerData
  return data[kind]?.find(row => row.id === parts[2]) ?? null
}

// Mutate a private copy. The caller commits both data and outbox before reporting success.
export function applyChange(
  doc: LocalDocument, queue: boolean, path: string, method: Change['method'],
  body: Change['body'], id = key(),
) {
  const data = doc.data
  if ('profile' in data && path === '/weight/entries' && method === 'DELETE' && body.confirm === true) {
    // Only delete versions the user saw. Other devices may have added days in the meantime.
    for (const row of data.entries.slice()) {
      applyChange(doc, queue, '/weight/entries/' + row.date + '?expectedUpdatedAt=' +
        encodeURIComponent(row.updatedAt), 'DELETE', {})
    }
    return
  }
  const stamp = new Date(Math.max(Date.now(), (Date.parse(doc.modified) || 0) + 1)).toISOString()
  // A background pull may have completed while an editor was open.
  const before = body.expectedItem ?? body.expectedProfile ?? previous(data, path, body)
  const value = 'profile' in data
    ? journal.write(data, path, method, body, id, stamp)
    : book.write(data, path, method, body, id, stamp)
  if (queue) {
    const after = 'profile' in data && path === '/weight/profile' ? data.profile : value ?? null
    doc.pending.push({ path, method, body, id, stamp, before, after })
  }
  doc.modified = stamp
  return copy(value)
}

// Directory inserts get a server UUID. Every acknowledged write may get a fresh version.
// Translate only references, never notes, search text, names or other user-provided strings.
const refs = ['id', 'accountId', 'toAccountId', 'categoryId', 'projectId', 'expectedUpdatedAt', 'updatedAt']
export function translate(value: unknown, aliases: Map<string, string>) {
  if (!value || typeof value !== 'object') return
  const fields = value as Record<string, unknown>
  for (const field of refs) {
    const target = fields[field]
    if (typeof target === 'string' && aliases.has(target)) fields[field] = aliases.get(target)
  }
}
export function translatePath(path: string, aliases: Map<string, string>) {
  if (!aliases.size) return path
  const [route, query] = path.split('?')
  const mapped = route.split('/').map(part => aliases.get(part) ?? part).join('/')
  if (!query) return mapped
  const params = new URLSearchParams(query)
  for (const field of refs) {
    const target = params.get(field)
    if (target && aliases.has(target)) params.set(field, aliases.get(target)!)
  }
  return mapped + '?' + params.toString()
}
export function acknowledge(doc: LocalDocument, saved: unknown) {
  const change = doc.pending.shift()!
  const aliases = new Map<string, string>()
  if (change.after && saved) {
    for (const field of ['id', 'updatedAt']) {
      const from = (change.after as Record<string, string>)[field]
      const to = (saved as Record<string, string>)[field]
      if (from && to && from !== to) aliases.set(from, to)
    }
  }
  if (aliases.size) {
    for (const rows of Object.values(doc.data)) {
      if (Array.isArray(rows)) for (const row of rows) translate(row, aliases)
    }
    for (const op of doc.pending) {
      op.path = translatePath(op.path, aliases)
      translate(op.body, aliases)
      translate(op.before, aliases)
      translate(op.after, aliases)
    }
  }
  return aliases
}

// A conflict affects a single record and later changes depending on its local identity.
// Never discard the rest of the outbox when the user picks the server's version.
export function affected(pending: Change[]) {
  const blocked = new Set<string>()
  const missingRefs = new Set<string>()
  const stamps = new Set<string>()
  for (const op of pending) {
    const [_, kind, id, day] = op.path.split('?')[0].split('/')
    const weight = kind === 'weight'
    const oldDate = (op.before as { date?: string } | null)?.date
    const target = weight ? oldDate ?? day ?? 'profile' : id ?? op.id
    const depends = ['accountId', 'toAccountId', 'categoryId', 'projectId']
      .some(field => missingRefs.has(op.body[field] as string))
    if (!stamps.size || blocked.has(target) || depends) {
      stamps.add(op.stamp)
      blocked.add(target)
      if (!weight && kind !== 'entries' && op.method === 'POST') missingRefs.add(target)
      if (weight && day) blocked.add(day)
    }
  }
  return stamps
}

// Overlay pending records on a fresh server snapshot so unrelated incoming edits are visible
// even while waiting for a decision. Versions in the outbox still refer to the original base.
export function merged(cloud: Data, pending: Change[]): Data {
  const data = copy(cloud)
  for (const op of pending) {
    const [, kind, id, date] = op.path.split('?')[0].split('/')
    if ('profile' in data) {
      if (id === 'profile') data.profile = op.after as journal.WeightData['profile']
      else {
        const from = (op.before as { date: string } | null)?.date
        data.entries = data.entries.filter(row => row.date !== date && row.date !== from)
        if (op.after) data.entries.push(op.after as journal.WeightData['entries'][number])
      }
    } else {
      const rows = data[kind as keyof book.LedgerData] as { id: string }[]
      const index = rows.findIndex(row => row.id === (id ?? op.id))
      if (index >= 0) rows.splice(index, 1)
      if (op.after) rows.push(op.after as { id: string })
    }
  }
  return data
}

export function countItems(data: Data) {
  return data.entries.length + ('profile' in data
    ? Number(!!(data.profile.goal || data.profile.heightCm))
    : data.accounts.length + data.categories.length + data.projects.length)
}

// Server entry UUIDs are globally unique. Importing the same phone journal to a different
// enterprise must not collide with a previous import, even when both are on the same server.
async function importId(root: string, id: string) {
  const bytes = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(root + '/' + id)))
  bytes[6] = (bytes[6] & 15) | 0x50
  bytes[8] = (bytes[8] & 63) | 0x80
  const hex = Array.from(bytes.slice(0, 16), b => b.toString(16).padStart(2, '0')).join('')
  return hex.replace(/^(........)(....)(....)(....)(............)$/, '$1-$2-$3-$4-$5')
}

export async function importMissing(doc: LocalDocument, device: LocalDocument, root: string) {
  const source = device.data, destination = doc.data
  if ('profile' in source && 'profile' in destination) {
    for (const row of source.entries) {
      if (!destination.entries.some(record => row.date === record.date))
        applyChange(doc, true, '/weight/entries/' + row.date, 'PUT', { weight: row.kg, unit: 'kg', note: row.note })
    }
    if (!destination.profile.heightCm && !destination.profile.goal && (source.profile.heightCm || source.profile.goal))
      applyChange(doc, true, '/weight/profile', 'PUT', { ...source.profile })
  } else if ('accounts' in source && 'accounts' in destination) {
    const ids = new Map<string, string>()
    const archive: (() => void)[] = []
    for (const kind of ['accounts', 'categories', 'projects'] as const) {
      for (const row of source[kind]) {
        const match = destination[kind].find(r => r.name.toLowerCase() === row.name.toLowerCase()
          && (!('type' in r) || ('type' in row && r.type === row.type)))
        if (match) {
          ids.set(row.id, match.id)
          continue
        }
        const fields = 'openingBalance' in row ? { openingBalance: row.openingBalance }
          : 'type' in row ? { type: row.type } : { budget: row.budget }
        const body = { name: row.name, ...fields }
        const id = key()
        ids.set(row.id, id)
        applyChange(doc, true, '/' + kind, 'POST', { ...body, archived: false }, id)
        if (row.archived) archive.push(() =>
          applyChange(doc, true, '/' + kind + '/' + id, 'PUT', { ...body, archived: true }))
      }
    }
    for (const row of source.entries) {
      const id = await importId(root, row.id)
      if (destination.entries.some(item => item.id === id)) continue
      const { accountId, categoryId, projectId, toAccountId, date, amount, type, note } = row
      const body = { accountId, categoryId, projectId, toAccountId, date, amount, type, note }
      translate(body, ids)
      applyChange(doc, true, '/entries', 'POST', body, id)
    }
    archive.forEach(save => save())
  }
  doc.imported = device.modified
}
