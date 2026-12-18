import { ApiError } from '../shared/api'
import {
  today,
  type Category,
  type Dictionary,
  type Entry,
  type Flow,
  type Kind,
  type Named,
  type Page,
  type Project,
  type Stats,
} from './model'

export type LedgerData = Dictionary & { entries: Entry[] }
type Body = Record<string, unknown>
type Stored = { createdAt?: string }

function invalid(): never {
  throw new ApiError(400, 'INVALID_REQUEST')
}
function missing(): never {
  throw new ApiError(404, 'NOT_FOUND')
}
function conflict(): never {
  throw new ApiError(409, 'CONFLICT')
}

function date(value: unknown) {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\d$/.test(value) || value.startsWith('0000'))
    invalid()
  const time = Date.parse(value)
  if (!Number.isFinite(time) || new Date(time).toISOString().slice(0, 10) !== value) invalid()
  return value
}

function note(value: unknown) {
  if (value == null) return ''
  if (typeof value !== 'string' || value.includes('\0') || [...value.trim()].length > 500) invalid()
  return value.trim()
}

function uuid(value: unknown) {
  if (value == null || value === '') return null
  if (typeof value !== 'string' || !/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(value))
    invalid()
  return value.toLowerCase()
}

function money(value: unknown) {
  if (typeof value !== 'number' && typeof value !== 'string') invalid()
  if (!/^-?0*\d{1,12}(\.\d{1,2}0*)?$/.test(String(value))) invalid()
  return Number(value)
}

// Every input has at most 14 significant digits. Sum integer cents even for large ledgers.
const cents = (amount: number) => BigInt(Math.round(amount * 100))
const yuan = (amount: bigint) => Number(amount) / 100

function balances(data: LedgerData) {
  const amounts = new Map(data.accounts.map((a) => [a.id, cents(a.openingBalance)]))
  for (const row of data.entries) {
    const value = cents(row.amount)
    const from = amounts.get(row.accountId) ?? 0n
    amounts.set(row.accountId, from + (row.type === 'INCOME' ? value : -value))
    if (row.type === 'TRANSFER' && row.toAccountId)
      amounts.set(row.toAccountId, (amounts.get(row.toAccountId) ?? 0n) + value)
  }
  return amounts
}

// Directory names may have changed since the last server snapshot.
function withNames(data: LedgerData) {
  const names = (rows: Named[]) => new Map(rows.map((row) => [row.id, row.name]))
  const accounts = names(data.accounts)
  const categories = names(data.categories)
  const projects = names(data.projects)
  return (row: Entry): Entry => ({
    ...row,
    accountName: accounts.get(row.accountId) ?? row.accountName,
    toAccountName: row.toAccountId ? accounts.get(row.toAccountId) ?? row.toAccountName : null,
    categoryName: row.categoryId ? categories.get(row.categoryId) ?? row.categoryName : null,
    projectName: row.projectId ? projects.get(row.projectId) ?? row.projectName : null,
  })
}

function directoryOrder(a: Named, b: Named) {
  return (
    Number(a.archived) - Number(b.archived) ||
    a.name.toLowerCase().localeCompare(b.name.toLowerCase()) ||
    a.id.localeCompare(b.id)
  )
}
function accounts(data: LedgerData) {
  const amounts = balances(data)
  return data.accounts
    .map((a) => ({ ...a, balance: yuan(amounts.get(a.id)!) }))
    .sort(directoryOrder)
}

function directory(
  data: LedgerData,
  kind: Kind,
  body: Body,
  id: string,
  stamp: string,
  creating: boolean,
) {
  const prior = data[kind].find((row) => row.id === id)
  if (creating && prior) conflict()
  if (!creating && !prior) missing()
  const name = typeof body.name === 'string' ? body.name.trim() : ''
  if (!name || [...name].length > 100 || /[\x00-\x1f\x7f-\x9f]/.test(name)) invalid()
  const archived = creating ? body.archived ?? false : body.archived
  if (typeof archived !== 'boolean') invalid()
  if (data[kind].some((row) =>
    row.id !== id && row.name.toLowerCase() === name.toLowerCase() &&
    (!('type' in row) || row.type === body.type),
  )) conflict()
  const common = { id, name, archived, createdAt: (prior as Stored | undefined)?.createdAt ?? stamp }
  function save<T extends Named>(rows: T[], value: T) {
    if (creating) rows.push(value)
    else rows[rows.findIndex((row) => row.id === id)] = value
    return value
  }
  if (kind === 'accounts') {
    const openingBalance = money(creating ? body.openingBalance ?? 0 : body.openingBalance)
    const value = save(data.accounts, { ...common, openingBalance, balance: openingBalance })
    if (!creating) value.balance = yuan(balances(data).get(id)!)
    return value
  }
  if (kind === 'categories') {
    const type = body.type
    if (type !== 'INCOME' && type !== 'EXPENSE') invalid()
    if (prior && 'type' in prior && prior.type !== type) conflict()
    return save<Category>(data.categories, { ...common, type })
  }
  const budget = body.budget == null ? null : money(body.budget)
  if (budget != null && budget < 0) invalid()
  return save(data.projects, { ...common, budget })
}

function reference<T extends Named>(rows: T[], id: string | null, previous?: string | null) {
  if (!id) return null
  const item = rows.find((row) => row.id === id) ?? missing()
  if (item.archived && id !== previous) invalid()
  return item
}

export function write(
  data: LedgerData,
  path: string,
  method: 'POST' | 'PUT' | 'DELETE',
  body: Body,
  id: string,
  stamp: string,
): unknown {
  const [route, query] = path.split('?')
  const [, kind, target, extra] = route.split('/')
  const creating = method === 'POST'
  if (extra != null || creating === !!target) missing()
  if (!creating) id = uuid(target) ?? missing()
  if (kind !== 'entries') {
    if (method === 'DELETE' || (kind !== 'accounts' && kind !== 'projects' && kind !== 'categories'))
      missing()
    return directory(data, kind, body, id, stamp, creating)
  }
  const index = data.entries.findIndex((row) => row.id === id)
  const prior: (Entry & Stored) | undefined = data.entries[index]
  if (!creating) {
    if (!prior) missing()
    const expected = method === 'DELETE'
      ? new URLSearchParams(query).get('expectedUpdatedAt')
      : body.expectedUpdatedAt
    if (expected != null && expected !== prior.updatedAt) conflict()
    if (method === 'DELETE') {
      data.entries.splice(index, 1)
      return
    }
  }
  const type = body.type
  const amount = money(body.amount)
  const accountId = uuid(body.accountId)
  const toAccountId = uuid(body.toAccountId)
  const categoryId = uuid(body.categoryId)
  const projectId = uuid(body.projectId)
  if (!accountId || amount <= 0) invalid()
  if (type === 'TRANSFER') {
    if (!toAccountId || accountId === toAccountId || categoryId) invalid()
  } else if ((type !== 'INCOME' && type !== 'EXPENSE') || toAccountId) invalid()
  const fields = {
    date: date(body.date ?? today()), amount, accountId, toAccountId, categoryId, projectId,
    note: note(body.note),
  }
  if (creating && prior) {
    const keys = Object.keys(fields) as (keyof typeof fields)[]
    if (prior.type !== type || keys.some((key) => prior[key] !== fields[key])) conflict()
    return withNames(data)(prior)
  }
  const account = reference(data.accounts, accountId, prior?.accountId)!
  const to = reference(data.accounts, toAccountId, prior?.toAccountId)
  const project = reference(data.projects, projectId, prior?.projectId)
  const category = reference(data.categories, categoryId, prior?.categoryId)
  if (category && category.type !== type) invalid()
  const row: Entry & Stored = {
    ...prior, ...fields, id, type, createdAt: prior?.createdAt ?? stamp, updatedAt: stamp,
    accountName: account.name, toAccountName: to?.name ?? null,
    projectName: project?.name ?? null, categoryName: category?.name ?? null,
  }
  if (creating) data.entries.push(row)
  else data.entries[index] = row
  return row
}

function filter(data: LedgerData, query: URLSearchParams) {
  const from = query.get('from') || ''
  const to = query.get('to') || ''
  if (from) date(from)
  if (to) date(to)
  if (to && from > to) invalid()
  const type = query.get('type')
  if (type && !['INCOME', 'EXPENSE', 'TRANSFER'].includes(type)) invalid()
  const account = uuid(query.get('accountId'))
  const category = uuid(query.get('categoryId'))
  const projectId = query.get('projectId')
  const project = projectId === 'none' ? null : uuid(projectId) ?? undefined
  const q = note(query.get('q')).toLowerCase()
  const rows = data.entries.filter((row) =>
    row.date >= from && (!to || row.date <= to) &&
    (!type || type === row.type) &&
    (!account || account === row.accountId || account === row.toAccountId) &&
    (!category || category === row.categoryId) &&
    (project === undefined || project === row.projectId) &&
    (!q || row.note.toLowerCase().includes(q)),
  )
  return { rows, from, to, project }
}

function newest(a: Entry & Stored, b: Entry & Stored) {
  const created = (row: Entry & Stored) => (row.createdAt ?? row.updatedAt).replace(/Z$/, '')
  return b.date.localeCompare(a.date) || created(b).localeCompare(created(a)) || b.id.localeCompare(a.id)
}

const empty = () => ({ income: 0n, expense: 0n })
type Amounts = ReturnType<typeof empty>
function totals({ income, expense } = empty()) {
  return { income: yuan(income), expense: yuan(expense), net: yuan(income - expense) }
}
function group<K>(groups: Map<K, Amounts>, key: K) {
  if (!groups.has(key)) groups.set(key, empty())
  return groups.get(key)!
}

function stats(data: LedgerData, { rows, from, to, project }: ReturnType<typeof filter>): Stats {
  const total = empty()
  const byProject = new Map<string | null, Amounts>()
  const byMonth = new Map<string, Amounts>()
  const byDay = new Map<string, Amounts>()
  const byCategory = new Map<string, Amounts & { id: string | null; type: Flow; name: string | null }>()
  const names = new Map(data.categories.map((row) => [row.id, row.name]))
  const day = 86400000
  if (from && to && Date.parse(to) - Date.parse(from) < 31 * day) {
    for (let t = Date.parse(from); t <= Date.parse(to); t += day)
      byDay.set(new Date(t).toISOString().slice(0, 10), empty())
  }
  for (const row of rows) {
    if (row.type === 'TRANSFER') continue
    const field = row.type === 'INCOME' ? 'income' : 'expense'
    const amount = cents(row.amount)
    total[field] += amount
    group(byProject, row.projectId)[field] += amount
    group(byMonth, row.date.slice(0, 7))[field] += amount
    if (byDay.size) byDay.get(row.date)![field] += amount
    const id = row.categoryId
    const key = row.type + id
    if (!byCategory.has(key))
      byCategory.set(key, { ...empty(), id, type: row.type, name: id ? names.get(id) ?? null : null })
    byCategory.get(key)![field] += amount
  }
  // Budget alerts and balances use the complete ledger, independent of the report filters.
  const lifetime = new Map<string, bigint>()
  for (const row of data.entries)
    if (row.projectId && row.type === 'EXPENSE')
      lifetime.set(row.projectId, (lifetime.get(row.projectId) ?? 0n) + cents(row.amount))
  const projects: (Project | null)[] = data.projects
    .filter((row) => project === undefined || row.id === project)
    .sort(directoryOrder)
  if (!project) projects.push(null)
  const report: Stats = {
    ...totals(total),
    accounts: accounts(data),
    projects: projects.map((row) => {
      const id = row?.id ?? null
      const values = byProject.get(id) ?? empty()
      const spent = id ? lifetime.get(id) ?? 0n : null
      const budget = row?.budget ?? null
      const limit = budget === null ? null : cents(budget)
      const percent = (value: bigint | null) =>
        limit && value !== null ? Number((value * 10000n + limit / 2n) / limit) / 100 : null
      return {
        ...totals(values), id, name: row?.name ?? null, archived: row?.archived ?? false, budget,
        progress: percent(values.expense),
        lifetimeExpense: spent === null ? null : yuan(spent),
        lifetimeProgress: percent(spent),
        overBudget: limit !== null && spent !== null && spent > limit,
      }
    }),
    categories: [...byCategory.values()]
      .sort((a, b) => a.type.localeCompare(b.type) || (a.name ?? '\uffff').localeCompare(b.name ?? '\uffff'))
      .map(({ id, name, type, income, expense }) => ({ id, name, type, income: yuan(income), expense: yuan(expense) })),
    months: [...byMonth.keys()].sort().map((month) => ({ month, ...totals(byMonth.get(month)) })),
  }
  if (byDay.size) report.days = [...byDay].map(([date, values]) => ({ date, ...totals(values) }))
  return report
}

function numberParam(value: string | null, fallback: number, max: number) {
  if (value == null) return fallback
  if (!/^\d+$/.test(value) || Number(value) < 1 || Number(value) > max) invalid()
  return Number(value)
}

export function read(data: LedgerData, path: string): unknown {
  const [route, params] = path.split('?')
  if (route === '/accounts') return accounts(data)
  if (route === '/categories') return [...data.categories].sort(directoryOrder)
  if (route === '/projects') return [...data.projects].sort(directoryOrder)
  if (route.startsWith('/entries/')) {
    const id = uuid(route.slice('/entries/'.length))
    return withNames(data)(data.entries.find((row) => row.id === id) ?? missing())
  }
  const query = new URLSearchParams(params)
  if (route === '/stats') return stats(data, filter(data, query))
  if (route !== '/entries') missing()
  const page = numberParam(query.get('page'), 1, 2147483647)
  const pageSize = numberParam(query.get('pageSize'), 20, 100)
  const { rows } = filter(data, query)
  const items = rows.sort(newest).slice((page - 1) * pageSize, page * pageSize).map(withNames(data))
  return { page, pageSize, total: rows.length, items } satisfies Page
}

function cell(value: string | null) {
  const text = value ?? ''
  const formula = /^[\s\p{Cf}\u001c-\u001f]*[=+@-]/u.test(text.normalize('NFKC'))
  const prefix = formula || /^[\t\r\n]/.test(text) ? "'" : ''
  return '"' + prefix + text.replace(/"/g, '""') + '"'
}

export function csv(data: LedgerData, path: string): string {
  const query = new URLSearchParams(path.split('?')[1])
  const english = query.get('lang')?.toLowerCase().startsWith('en')
  const types = { INCOME: '收入', EXPENSE: '支出', TRANSFER: '内部转账' }
  const lines = [english
    ? 'date,type,amount,account,to_account,category,project,note'
    : '日期,类型,金额,账户,转入账户,分类,项目,备注']
  const named = withNames(data)
  for (const entry of filter(data, query).rows.sort(newest)) {
    const row = named(entry)
    const values = [row.accountName, row.toAccountName, row.categoryName, row.projectName, row.note]
    lines.push([row.date, english ? row.type : types[row.type], row.amount.toFixed(2), ...values.map(cell)].join(','))
  }
  return '\ufeff' + lines.join('\r\n') + '\r\n'
}
