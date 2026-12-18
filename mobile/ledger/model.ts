export type Flow = 'INCOME' | 'EXPENSE' | 'TRANSFER'
export type Kind = 'accounts' | 'categories' | 'projects'
export type Tab = 'overview' | 'entries' | 'directories'
export interface Named {
  id: string
  name: string
  archived: boolean
}
export interface Account extends Named {
  openingBalance: number
  balance: number
}
export interface Category extends Named {
  type: 'INCOME' | 'EXPENSE'
}
export interface Project extends Named {
  budget: number | null
}
export interface Dictionary {
  accounts: Account[]
  categories: Category[]
  projects: Project[]
}
export interface Entry {
  id: string
  type: Flow
  date: string
  amount: number
  accountId: string
  toAccountId: string | null
  categoryId: string | null
  projectId: string | null
  accountName: string
  toAccountName: string | null
  categoryName: string | null
  projectName: string | null
  note: string
  updatedAt: string
}
export interface Page {
  items: Entry[]
  total: number
  page: number
  pageSize: number
}
export interface Editor {
  kind: Kind | 'entries'
  key: string
  record?: Entry | Account | Category | Project
  draft?: Record<string, unknown>
}
export interface Totals {
  income: number
  expense: number
  net: number
}
export interface ProjectStat extends Totals {
  id: string | null
  name: string | null
  archived: boolean
  budget: number | null
  lifetimeExpense: number | null
  lifetimeProgress: number | null
  progress: number | null
  overBudget: boolean
}
export interface Stats extends Totals {
  accounts: Account[]
  projects: ProjectStat[]
  categories: { id: string | null; name: string | null; type: Flow; income: number; expense: number }[]
  months: (Totals & { month: string })[]
  days?: (Totals & { date: string })[]
}
export interface Filters {
  from: string
  to: string
  type: string
  accountId: string
  projectId: string
  categoryId: string
  q: string
}
export type Period = 'month' | 'previous' | 'year' | 'all' | 'custom'
export function today() {
  return new Date(Date.now() + 8 * 3600000).toISOString().slice(0, 10)
}
export function dates(period: Period) {
  const now = today()
  const [y, m] = now.split('-').map(Number)
  if (period === 'month') return { from: now.slice(0, 8) + '01', to: now }
  if (period === 'previous')
    return {
      from: new Date(Date.UTC(y, m - 2, 1)).toISOString().slice(0, 10),
      to: new Date(Date.UTC(y, m - 1, 0)).toISOString().slice(0, 10),
    }
  if (period === 'year') return { from: now.slice(0, 4) + '-01-01', to: now }
  return { from: '', to: '' }
}
export function blankFilters(): Filters {
  return { from: '', to: '', type: '', accountId: '', categoryId: '', projectId: '', q: '' }
}
export function query(filters: Filters, extra: Record<string, string> = {}) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries({ ...filters, ...extra }))
    if (value.trim()) params.set(key, value.trim())
  return params.size ? '?' + params.toString() : ''
}
const currency = new Map<string, Intl.NumberFormat>()
export function money(value: number | null | undefined, lang: string) {
  if (value == null) return '—'
  let format = currency.get(lang)
  if (!format) {
    format = new Intl.NumberFormat(lang, {
      style: 'currency',
      currency: 'CNY',
      currencyDisplay: 'narrowSymbol',
    })
    currency.set(lang, format)
  }
  return format.format(value)
}
export function key() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = Array.from(bytes, (n) => n.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join(
    '-',
  )
}
