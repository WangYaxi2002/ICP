import { ApiError } from '../shared/api'
import type { Dashboard, Entry, Goal, Profile } from './model'

export type WeightData = { entries: Entry[]; profile: Profile }

// Dates in the journal are Beijing calendar dates, regardless of the phone's time zone.
const dayMs = 86400000
const todayNumber = () => Math.floor((Date.now() + 8 * 3600000) / dayMs)
const dayNumber = (date: string) => Date.parse(date) / dayMs
const iso = (day: number) => new Date(day * dayMs).toISOString().slice(0, 10)
const byDate = (a: Entry, b: Entry) => b.date.localeCompare(a.date)
const hundredths = (value: number) => Math.round(value * 100)
const average = (sum: number, count: number) => count ? Math.round(sum / count) / 100 : null

function validDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000'))
    return false
  const day = dayNumber(value)
  return Number.isFinite(day) && iso(day) === value
}

function decimal(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value) && hundredths(value) / 100 === value
}

function profile(body: Record<string, unknown>): Profile {
  const heightCm = body.heightCm ?? null
  if (heightCm !== null && (!decimal(heightCm) || heightCm <= 0 || heightCm > 999.99))
    throw new ApiError(400, 'WEIGHT_HEIGHT')
  if (body.goal == null) return { heightCm, goal: null }
  const { type, startKg, targetKg, targetDate } = body.goal as Goal
  if (!['lose', 'gain', 'maintain'].includes(type) || !validDate(targetDate))
    throw new ApiError(400, 'WEIGHT_GOAL')
  for (const kg of [startKg, targetKg]) {
    if (typeof kg !== 'number' || kg < 20 || kg > 400) throw new ApiError(400, 'WEIGHT_VALUE')
    if (!decimal(kg)) throw new ApiError(400, 'WEIGHT_GOAL')
  }
  if ((type === 'gain' && targetKg <= startKg) || (type === 'lose' && targetKg >= startKg))
    throw new ApiError(400, 'WEIGHT_GOAL')
  return { heightCm, goal: { type, startKg, targetKg, targetDate } }
}

export function write(
  data: WeightData,
  path: string,
  method: 'POST' | 'PUT' | 'DELETE',
  body: Record<string, unknown>,
  _id: string,
  stamp: string,
): unknown {
  const [route, query] = path.split('?')
  if (method === 'PUT' && route === '/weight/profile') {
    data.profile = profile(body)
    return
  }
  if (method === 'DELETE' && route === '/weight/entries') {
    if (body.confirm !== true) throw new ApiError(400, 'WEIGHT_CONFIRM')
    data.entries = []
    return
  }
  const date = /^\/weight\/entries\/([^/]+)$/.exec(route)?.[1]
  if (!date || method === 'POST') throw new ApiError(404, 'NOT_FOUND')
  if (!validDate(date) || dayNumber(date) > todayNumber()) throw new ApiError(400, 'WEIGHT_DATE')
  const deleting = method === 'DELETE'
  const expected = deleting ? new URLSearchParams(query).get('expectedUpdatedAt') : body.expectedUpdatedAt
  const original = deleting ? date : body.originalDate ?? date
  const index = data.entries.findIndex((e) => e.date === original)
  const previous = data.entries[index]
  if (!previous && (deleting || body.originalDate != null || expected != null))
    throw new ApiError(404, 'NOT_FOUND')
  if (expected != null && previous.updatedAt !== expected)
    throw new ApiError(409, 'WEIGHT_STALE_ENTRY')
  if (deleting) {
    data.entries.splice(index, 1)
    return
  }
  if (original !== date && data.entries.some((e) => e.date === date))
    throw new ApiError(409, 'WEIGHT_DATE_TAKEN')
  if (!decimal(body.weight)) throw new ApiError(400, 'WEIGHT_VALUE')
  if (body.unit !== 'kg' && body.unit !== 'jin') throw new ApiError(400, 'WEIGHT_UNIT')
  const value = hundredths(body.weight) / (body.unit === 'jin' ? 2 : 1)
  if (value < 2000 || value > 40000) throw new ApiError(400, 'WEIGHT_VALUE')
  const note = String(body.note ?? '').trim()
  if (Array.from(note).length > 200) throw new ApiError(400, 'WEIGHT_NOTE')
  const entry: Entry = {
    date,
    kg: Math.round(value) / 100,
    note,
    createdAt: previous?.createdAt ?? stamp,
    updatedAt: stamp,
  }
  if (previous) data.entries[index] = entry
  else data.entries.push(entry)
  return entry
}

function progress(goal: Goal | null, all: Entry[]): Dashboard['goalStats'] {
  if (!goal || !all.length) return null
  const remaining = (kg: number) => {
    const delta = hundredths(kg) - hundredths(goal.targetKg)
    const distance = goal.type === 'maintain' ? Math.abs(delta) - 100 : goal.type === 'lose' ? delta : -delta
    return Math.max(0, distance) / 100
  }
  const remainingKg = remaining(all[0].kg)
  const reached = remainingKg === 0
  const initial = remaining(goal.startKg)
  const progressPercent = reached ? 100 : initial === 0 ? 0
    : Math.max(0, Math.min(99, Math.round(100 * (1 - remainingKg / initial))))
  let estimatedDays = null
  // Mirror the server's regression on the latest 14 observations, including gaps.
  const recent = all.slice(0, 14)
  const firstDay = dayNumber(recent[recent.length - 1].date)
  if (!reached && goal.type !== 'maintain' && recent.length >= 3 && dayNumber(all[0].date) - firstDay >= 7) {
    let x = 0, y = 0, xy = 0, xx = 0
    for (const entry of recent) {
      const days = dayNumber(entry.date) - firstDay
      const mass = hundredths(entry.kg)
      x += days
      y += mass
      xy += days * mass
      xx += days * days
    }
    const slope = (recent.length * xy - x * y) / (recent.length * xx - x * x) / 100
    if (goal.type === 'lose' ? slope < -1e-10 : slope > 1e-10)
      estimatedDays = Math.ceil(remainingKg / Math.abs(slope) - 1e-10)
  }
  return { progressPercent, remainingKg, reached, estimatedDays }
}

export function read(data: WeightData, path: string): Dashboard {
  const [route, query] = path.split('?')
  if (route !== '/weight') throw new ApiError(404, 'NOT_FOUND')
  const range = new URLSearchParams(query).get('range') ?? '30'
  if (range !== '7' && range !== '30' && range !== '90' && range !== 'all')
    throw new ApiError(400, 'WEIGHT_RANGE')
  const today = todayNumber()
  const since = range === 'all' ? -Infinity : today - Number(range) + 1
  const monday = today - ((new Date(today * dayMs).getUTCDay() + 6) % 7)
  const firstWeek = monday - 49
  const weeks = Array.from({ length: 8 }, (_, i) => ({
    startDate: iso(firstWeek + i * 7),
    count: 0,
    sum: 0,
  }))
  const all = [...data.entries].sort(byDate)
  const latest = all[0]
  const latestDay = latest ? dayNumber(latest.date) : -Infinity
  const entries: Entry[] = []
  let sum = 0, min = Infinity, max = -Infinity, streak = 0
  for (const e of all) {
    const day = dayNumber(e.date)
    if (latestDay >= today - 1 && day === latestDay - streak) streak++
    const week = weeks[Math.floor((day - firstWeek) / 7)]
    if (week) {
      week.count++
      week.sum += hundredths(e.kg)
    }
    if (day < since) continue
    entries.push(e)
    min = Math.min(min, e.kg)
    max = Math.max(max, e.kg)
    sum += hundredths(e.kg)
  }
  const count = entries.length
  const height = data.profile.heightCm
  const bmi = latest && height ? Math.round(latest.kg / (height / 100) ** 2 * 1e8) / 1e8 : null
  return {
    today: iso(today),
    range,
    entries,
    profile: data.profile,
    goalStats: progress(data.profile.goal, all),
    stats: {
      latestKg: latest?.kg ?? null,
      latestDate: latest?.date ?? null,
      count,
      averageKg: average(sum, count),
      minKg: count ? min : null,
      maxKg: count ? max : null,
      changeKg: count ? (hundredths(entries[0].kg) - hundredths(entries[count - 1].kg)) / 100 : null,
      totalCount: all.length,
      weekCount: weeks[7].count,
      streak,
      bmi: bmi === null ? null : Math.round(bmi * 10) / 10,
      bmiCategory: bmi === null ? null : bmi < 18.5 ? 'underweight' : bmi < 24 ? 'normal' : bmi < 28 ? 'overweight' : 'obese',
    },
    weeks: weeks.map(({ startDate, count, sum }) => ({ startDate, count, averageKg: average(sum, count) })),
  }
}

export function csv(data: WeightData, path: string): string {
  const english = new URLSearchParams(path.split('?')[1]).get('lang')?.startsWith('en')
  let text = '\uFEFF' + (english ? 'date,kg,jin,note,updated_at' : '日期,公斤,斤,备注,更新时间') + '\r\n'
  for (const e of [...data.entries].sort(byDate)) {
    const note = (/^\s*[=+@-]/.test(e.note) ? "'" : '') + e.note.replace(/"/g, '""')
    text += [e.date, e.kg.toFixed(2), (e.kg * 2).toFixed(2), '"' + note + '"', e.updatedAt].join(',') + '\r\n'
  }
  return text
}
