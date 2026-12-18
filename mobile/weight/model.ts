import { ApiError } from '../shared/api'
import { locale, problem } from '../shared/i18n'
import webZh from '../../web/src/weight/zh-CN.json'
import webEn from '../../web/src/weight/en-US.json'
import mobileZh from './zh-CN.json'
import mobileEn from './en-US.json'

const zh = { ...webZh, ...mobileZh }
const en = { ...webEn, ...mobileEn }

export type Period = '7' | '30' | '90' | 'all'
export type Unit = 'kg' | 'jin'
export type GoalType = 'lose' | 'gain' | 'maintain'
export type BmiType = 'underweight' | 'normal' | 'overweight' | 'obese'
export type Key = Exclude<keyof typeof en, 'errors'>
export interface Entry {
  date: string
  kg: number
  note: string
  createdAt: string
  updatedAt: string
}
export interface Goal {
  type: GoalType
  startKg: number
  targetKg: number
  targetDate: string
}
export interface Profile {
  heightCm: number | null
  goal: Goal | null
}
export interface Dashboard {
  today: string
  range: Period
  entries: Entry[]
  stats: {
    latestKg: number | null
    latestDate: string | null
    count: number
    averageKg: number | null
    minKg: number | null
    maxKg: number | null
    changeKg: number | null
    totalCount: number
    weekCount: number
    streak: number
    bmi: number | null
    bmiCategory: BmiType | null
  }
  profile: Profile
  weeks: { startDate: string; count: number; averageKg: number | null }[]
  goalStats: {
    progressPercent: number
    remainingKg: number
    reached: boolean
    estimatedDays: number | null
  } | null
}
export function t(key: Key, values: Record<string, string | number> = {}) {
  const message = (locale.value === 'en-US' ? en : zh)[key]
  return message.replace(/\{(\w+)\}/g, (_, name) => String(values[name] ?? ''))
}
export function errorText(e: unknown) {
  const errors = (locale.value === 'en-US' ? en : zh).errors
  const key = typeof e === 'string' ? e : e instanceof ApiError ? e.code : ''
  if (key === 'NOT_FOUND') return errors.WEIGHT_MISSING
  if (Object.prototype.hasOwnProperty.call(errors, key)) return errors[key as keyof typeof errors]
  return problem(e)
}
export function display(n: number | null | undefined) {
  return n == null
    ? '—'
    : new Intl.NumberFormat(locale.value, { maximumFractionDigits: 2 }).format(n)
}
export function dateLabel(day: string | null, year = false) {
  if (!day) return '—'
  return new Intl.DateTimeFormat(locale.value, {
    ...(year ? { year: 'numeric' } : {}),
    month: 'short',
    day: 'numeric',
  }).format(new Date(day + 'T12:00:00'))
}
export function isoOffset(iso: string, days: number) {
  const d = new Date(iso + 'T00:00:00Z')
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}
export const periods: Period[] = ['7', '30', '90', 'all']
export const rangeLabel = (p: Period) => t(p === 'all' ? 'all' : `week${p}`)
export function validWeight(value: string) {
  return /^\d+(\.\d{1,2})?$/.test(value.trim()) && Number(value) >= 20 && Number(value) <= 400
}
export function isStale(e: unknown) {
  return e instanceof ApiError && (e.code === 'WEIGHT_STALE_ENTRY' || e.code === 'NOT_FOUND')
}
