import { useI18n } from 'vue-i18n'
import zh from './zh-CN.json'
import en from './en-US.json'
import { i18n } from '../i18n'
import { ApiError, errorText } from '../api'

export type Period = '7' | '30' | '90' | 'all'
export type GoalType = 'lose' | 'gain' | 'maintain'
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
export interface Summary {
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
  bmiCategory: 'underweight' | 'normal' | 'overweight' | 'obese' | null
}
export interface Dashboard {
  today: string
  range: Period
  entries: Entry[]
  stats: Summary
  weeks: { startDate: string; count: number; averageKg: number | null }[]
  profile: Profile
  goalStats: {
    progressPercent: number
    remainingKg: number
    reached: boolean
    estimatedDays: number | null
  } | null
}
export function isWeightDisabled(error: unknown): boolean {
  return (
    error instanceof ApiError &&
    error.status === 403 &&
    (error.code === 'APP_DISABLED' || error.code === 'FORBIDDEN')
  )
}

export function useWeightLocale() {
  const { t, te, locale } = useI18n({ useScope: 'local', messages: { 'en-US': en, 'zh-CN': zh } })
  function problem(error: unknown) {
    if (error instanceof ApiError && te('errors.' + error.code)) return t('errors.' + error.code)
    return errorText(error, (key) => i18n.global.t(key))
  }
  function number(value: number | null | undefined) {
    return value == null
      ? '—'
      : new Intl.NumberFormat(locale.value, { maximumFractionDigits: 2 }).format(value)
  }
  function date(value: string, year = false) {
    return new Intl.DateTimeFormat(locale.value, {
      month: 'short',
      day: 'numeric',
      ...(year ? { year: 'numeric' } : {}),
    }).format(new Date(value + 'T12:00:00'))
  }
  return { t, locale, problem, number, date }
}
