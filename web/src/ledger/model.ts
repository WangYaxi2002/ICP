import { useI18n } from 'vue-i18n'
import { ApiError, errorText } from '../api'
import { i18n } from '../i18n'
import zh from './zh-CN.json'
import en from './en-US.json'

export type Flow = 'INCOME' | 'EXPENSE' | 'TRANSFER'
export type Kind = 'accounts' | 'categories' | 'projects'
export type Tab = 'overview' | 'entries' | 'projects' | 'dictionaries'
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
  date: string
  type: Flow
  amount: number
  accountId: string
  toAccountId: string | null
  categoryId: string | null
  projectId: string | null
  note: string
  createdAt: string
  updatedAt: string
}
export interface Page {
  items: Entry[]
  page: number
  pageSize: number
  total: number
}
export interface ProjectStat {
  id: string | null
  name: string | null
  archived: boolean
  budget: number | null
  income: number
  expense: number
  net: number
  progress: number | null
  lifetimeExpense: number | null
  lifetimeProgress: number | null
  overBudget: boolean
}
export interface Stats {
  income: number
  expense: number
  net: number
  accounts: Account[]
  projects: ProjectStat[]
  categories: {
    id: string | null
    name: string | null
    type: string
    income: number
    expense: number
  }[]
  months: { month: string; income: number; expense: number; net: number }[]
  days?: { date: string; income: number; expense: number; net: number }[]
}
export interface Filters {
  from: string
  to: string
  type: string
  accountId: string
  categoryId: string
  projectId: string
  q: string
}
export function today() {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(new Date())
  const part = (type: string) => parts.find((p) => p.type === type)!.value
  return part('year') + '-' + part('month') + '-' + part('day')
}
export function rangeDates(period: string) {
  const day = today()
  const [year, month] = day.split('-').map(Number)
  switch (period) {
    case 'month':
      return { from: day.slice(0, 7) + '-01', to: day }
    case 'previous':
      return {
        from: new Date(Date.UTC(year, month - 2, 1)).toISOString().slice(0, 10),
        to: new Date(Date.UTC(year, month - 1, 0)).toISOString().slice(0, 10),
      }
    case 'year':
      return { from: year + '-01-01', to: day }
    default:
      return { from: '', to: '' }
  }
}
export function blankFilters(): Filters {
  return { from: '', to: '', type: '', accountId: '', categoryId: '', projectId: '', q: '' }
}
export function query(filters: Filters, paging?: { page: number; pageSize: number }): string {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(filters))
    if (value.trim()) params.set(key, value.trim())
  if (paging) {
    params.set('page', String(paging.page))
    params.set('pageSize', String(paging.pageSize))
  }
  return params.size ? '?' + params.toString() : ''
}
export function useLedgerLocale() {
  const { t, te, locale } = useI18n({ useScope: 'local', messages: { 'zh-CN': zh, 'en-US': en } })
  function problem(e: unknown) {
    return e instanceof ApiError && te('errors.' + e.code)
      ? t('errors.' + e.code)
      : errorText(e, (k) => i18n.global.t(k))
  }
  function money(value: number | undefined | null) {
    return value == null
      ? '—'
      : new Intl.NumberFormat(locale.value, {
          style: 'currency',
          currency: 'CNY',
          currencyDisplay: 'narrowSymbol',
        }).format(value)
  }
  function num(value: number) {
    return new Intl.NumberFormat(locale.value, { maximumFractionDigits: 1 }).format(value)
  }
  function date(value: string, year = true) {
    return new Intl.DateTimeFormat(locale.value, {
      ...(year ? { year: 'numeric' } : {}),
      month: 'short',
      day: 'numeric',
    }).format(new Date(value + 'T12:00:00'))
  }
  function month(value: string) {
    return new Intl.DateTimeFormat(locale.value, { year: '2-digit', month: 'short' }).format(
      new Date(value + '-01T12:00:00'),
    )
  }
  return { t, locale, problem, money, num, date, month }
}
