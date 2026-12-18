<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import {
  Activity,
  CalendarDays,
  Check,
  ChevronLeft,
  ChevronRight,
  CircleAlert,
  Download,
  Flag,
  Flame,
  LineChart,
  LockKeyhole,
  Pencil,
  Plus,
  Ruler,
  Weight,
  MoveHorizontal,
  TrendingDown,
  Settings2,
  Target,
  Trash2,
  TrendingUp,
  X,
} from 'lucide-vue-next'
import { api, ApiError, send } from '../api'
import { useSession } from '../session'
import { catalogName } from '../apps/catalog'
import WeightChart from './WeightChart.vue'
import WeightSettings from './WeightSettings.vue'
import { isWeightDisabled, useWeightLocale, type Dashboard, type Entry, type Period } from './model'
import './weight.css'
const { t, locale, problem, number, date } = useWeightLocale()
const session = useSession()
const appName = computed(() => {
  const app = session.apps.find((item) => item.code === 'weight')
  return app ? catalogName(app, locale.value) : ''
})
const period = ref<Period>('30'),
  data = ref<Dashboard>(),
  loading = ref(false),
  error = ref<unknown>()
const formDate = ref(''),
  value = ref(''),
  unit = ref<'kg' | 'jin'>(localStorage.getItem('icp.weight.unit') === 'jin' ? 'jin' : 'kg')
const note = ref(''),
  editing = ref<Entry>(),
  validation = ref(''),
  saveError = ref<unknown>(),
  pending = ref(false),
  notice = ref('')
const settings = ref(false),
  confirm = ref<'clear' | Entry>(),
  confirmError = ref<unknown>(),
  deleting = ref(false)
const entryForm = ref<HTMLElement>(),
  weightField = ref<HTMLInputElement>(),
  page = ref(1)
const noteLength = computed(() => [...note.value].length)
let revision = 0
onBeforeUnmount(() => {
  revision++
  data.value = undefined
})
function handleDisabled(e: unknown) {
  if (!isWeightDisabled(e)) return false
  revision++
  data.value = undefined
  loading.value = false
  settings.value = false
  confirm.value = undefined
  confirmError.value = undefined
  notice.value = ''
  resetForm()
  error.value = e
  // Keep the disabled message visible even if the catalog refresh loses connectivity.
  void session.loadApps().catch(() => {})
  return true
}
async function load() {
  const op = ++revision
  loading.value = true
  error.value = undefined
  try {
    const next = await api<Dashboard>('/weight?range=' + period.value)
    if (op === revision) {
      data.value = next
      if (!formDate.value) formDate.value = next.today
    }
  } catch (e) {
    if (op === revision && !handleDisabled(e)) error.value = e
  } finally {
    if (op === revision) loading.value = false
  }
}
watch(
  period,
  () => {
    page.value = 1
    void load()
  },
  { immediate: true },
)
watch(unit, (next, previous) => {
  localStorage.setItem('icp.weight.unit', next)
  const n = Number(value.value)
  if (next !== previous && value.value !== '' && Number.isFinite(n))
    value.value = String(Number((next === 'jin' ? n * 2 : n / 2).toFixed(2)))
})
const maxPage = computed(() => Math.max(1, Math.ceil((data.value?.entries.length || 0) / 8)))
const visible = computed(
  () => data.value?.entries.slice((page.value - 1) * 8, page.value * 8) || [],
)
watch(maxPage, (max) => {
  page.value = Math.min(page.value, max)
})
function resetForm() {
  formDate.value = data.value?.today || ''
  value.value = ''
  note.value = ''
  editing.value = undefined
  validation.value = ''
  saveError.value = undefined
}
function edit(row: Entry) {
  editing.value = row
  formDate.value = row.date
  value.value = String(unit.value === 'jin' ? Number((row.kg * 2).toFixed(2)) : row.kg)
  note.value = row.note
  notice.value = ''
  validation.value = ''
  saveError.value = undefined
  entryForm.value?.scrollIntoView({ behavior: 'smooth', block: 'center' })
  weightField.value?.focus({ preventScroll: true })
}
async function save() {
  if (pending.value || !data.value) return
  validation.value = ''
  saveError.value = undefined
  notice.value = ''
  const n = Number(value.value),
    kg = unit.value === 'kg' ? n : n / 2
  if (
    !formDate.value ||
    formDate.value > data.value.today ||
    !/^\d{4}-\d{2}-\d{2}$/.test(formDate.value)
  )
    validation.value = 'WEIGHT_DATE'
  else if (!/^\d+(\.\d{1,2})?$/.test(value.value.trim()) || kg < 20 || kg > 400)
    validation.value = 'WEIGHT_VALUE'
  else if (noteLength.value > 200) validation.value = 'WEIGHT_NOTE'
  if (validation.value) return
  pending.value = true
  try {
    await send('/weight/entries/' + formDate.value, 'PUT', {
      weight: n,
      unit: unit.value,
      note: note.value,
      originalDate: editing.value?.date || null,
      expectedUpdatedAt: editing.value?.updatedAt || null,
    })
    resetForm()
    notice.value = 'saved'
    await load()
  } catch (e) {
    if (!handleDisabled(e)) {
      saveError.value = recordError(e)
      if (entryChanged(e)) await load()
    }
  } finally {
    pending.value = false
  }
}
function ask(row: 'clear' | Entry) {
  confirm.value = row
  confirmError.value = undefined
}
async function remove() {
  const entry = confirm.value
  if (!entry || deleting.value) return
  deleting.value = true
  confirmError.value = undefined
  try {
    if (entry === 'clear') await send('/weight/entries', 'DELETE', { confirm: true })
    else {
      const version = new URLSearchParams({ expectedUpdatedAt: entry.updatedAt })
      await send('/weight/entries/' + entry.date + '?' + version, 'DELETE')
    }
    confirm.value = undefined
    notice.value = entry === 'clear' ? 'cleared' : 'deleted'
    if (entry === 'clear' || editing.value?.date === entry.date) resetForm()
    await load()
  } catch (e) {
    if (!handleDisabled(e)) {
      confirmError.value = recordError(e)
      if (entryChanged(e)) await load()
    }
  } finally {
    deleting.value = false
  }
}
function entryChanged(e: unknown) {
  return e instanceof ApiError && (e.code === 'WEIGHT_STALE_ENTRY' || e.code === 'NOT_FOUND')
}
function recordError(e: unknown) {
  return e instanceof ApiError && e.code === 'NOT_FOUND' ? new ApiError(404, 'WEIGHT_MISSING') : e
}
function closeConfirmation() {
  if (!deleting.value) confirm.value = undefined
}
async function profileSaved() {
  settings.value = false
  notice.value = 'settingsSaved'
  await load()
}
const weekDate = computed(
  () => new Intl.DateTimeFormat(locale.value, { month: 'numeric', day: 'numeric' }),
)
const ranges: Period[] = ['7', '30', '90', 'all']
const dateTime = (s: string) =>
  new Intl.DateTimeFormat(locale.value, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    timeZone: 'Asia/Shanghai',
  }).format(new Date(s))
const stats = computed(() => data.value?.stats)
const seriesLabels = [
  ['count', 'count'],
  ['mean', 'averageKg'],
  ['min', 'minKg'],
  ['max', 'maxKg'],
] as const
async function exportCsv() {
  try {
    const response = await fetch(
      '/api/v1/weight/export.csv?lang=' + encodeURIComponent(locale.value),
      {
        credentials: 'same-origin',
        cache: 'no-store',
      },
    )
    if (!response.ok) {
      const body = await response.json().catch(() => ({}))
      throw new ApiError(response.status, body.code || 'HTTP_' + response.status)
    }
    const file = await response.blob()
    if (!data.value) return
    const link = document.createElement('a')
    link.href = URL.createObjectURL(file)
    link.download = 'weight-history.csv'
    document.body.append(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(link.href), 1000)
  } catch (e) {
    if (!handleDisabled(e))
      error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK_ERROR')
  }
}
</script>
<template>
  <div class="wt-page">
    <header class="wt-heading">
      <div>
        <div class="wt-title">
          <span class="wt-app-icon"><Weight :size="26" /></span>
          <h1 v-if="appName">{{ appName }}</h1>
        </div>
        <p>{{ t('subtitle') }}</p>
      </div>
      <div class="wt-heading-actions">
        <span class="wt-private"><LockKeyhole :size="13" />{{ t('personal') }}</span>
        <button
          class="wt-button"
          data-testid="weight-settings"
          :disabled="!data"
          @click="settings = true"
        >
          <Settings2 :size="16" />{{ t('config') }}
        </button>
      </div>
    </header>
    <p v-if="error" class="wt-error" role="alert">
      <CircleAlert :size="16" />{{ problem(error) }}
      <button class="wt-text" @click="load">{{ t('retry') }}</button>
    </p>
    <p v-if="!data && !error" class="wt-loading">{{ t('loading') }}</p>
    <p v-if="notice" class="wt-notice" role="status">
      <Check :size="16" />{{ t(notice)
      }}<button :aria-label="t('close')" class="wt-icon" @click="notice = ''">
        <X :size="14" />
      </button>
    </p>
    <template v-if="data && stats">
      <div class="wt-metrics">
        <article class="wt-metric wt-current">
          <div><Weight :size="17" />{{ t('current') }}</div>
          <strong>{{ number(stats.latestKg) }}<small>kg</small></strong
          ><span>{{ stats.latestDate ? date(stats.latestDate, true) : t('noneYet') }}</span>
        </article>
        <article class="wt-metric wt-change">
          <div>
            <component
              :is="
                stats.changeKg == null || stats.changeKg === 0
                  ? MoveHorizontal
                  : stats.changeKg < 0
                    ? TrendingDown
                    : TrendingUp
              "
              :size="17"
            />
            {{ t('change') }}
          </div>
          <strong
            >{{ stats.changeKg != null && stats.changeKg > 0 ? '+' : '' }}{{ number(stats.changeKg)
            }}<small>kg</small></strong
          ><span>{{ t('periodHint') }}</span>
        </article>
        <article class="wt-metric wt-streak">
          <div><Flame :size="17" />{{ t('streak') }}</div>
          <strong
            >{{ number(stats.streak) }}<small>{{ t('days') }}</small></strong
          ><span>{{ t('streakHint') }}</span>
        </article>
        <article class="wt-metric">
          <div><CalendarDays :size="17" />{{ t('total') }}</div>
          <strong
            >{{ number(stats.totalCount) }}<small>{{ t('times') }}</small></strong
          ><span>{{ t('weekCount', { count: number(stats.weekCount) }) }}</span>
        </article>
      </div>
      <div class="wt-top-grid">
        <section class="wt-card wt-trend">
          <header class="wt-card-head">
            <h2><LineChart :size="19" />{{ t('trend') }}</h2>
            <div
              class="wt-segments"
              data-testid="weight-range"
              role="group"
              :aria-label="t('range')"
            >
              <button
                v-for="range in ranges"
                :key="range"
                :aria-pressed="period === range"
                @click="period = range"
              >
                {{ t(range === 'all' ? 'all' : 'week' + range) }}
              </button>
            </div>
          </header>
          <WeightChart
            :entries="data.entries"
            :today="data.today"
            :range="data.range"
            :total="stats.totalCount"
          />
          <div class="wt-range-stats">
            <div v-for="[label, key] in seriesLabels" :key="key">
              <span>{{ t(label) }}</span
              ><b
                >{{ number(stats[key])
                }}<small v-if="key !== 'count' && stats[key] != null"> kg</small></b
              >
            </div>
          </div>
        </section>
        <section ref="entryForm" class="wt-card wt-entry">
          <header class="wt-card-head">
            <h2>
              <Pencil v-if="editing" :size="18" /><Plus v-else :size="18" />{{
                t(editing ? 'editTitle' : 'record')
              }}
            </h2>
          </header>
          <form class="wt-form" novalidate @submit.prevent="save">
            <div class="wt-input-pair">
              <label
                >{{ t('date')
                }}<input
                  v-model="formDate"
                  type="date"
                  :max="data.today"
                  data-testid="weight-date"
                  required
              /></label>
              <label
                >{{ t('weight') }}
                <div class="wt-weight-input">
                  <input
                    ref="weightField"
                    v-model="value"
                    data-testid="weight-value"
                    inputmode="decimal"
                    autocomplete="off"
                    placeholder="0.00"
                    :aria-label="t('weight')"
                  /><select v-model="unit" data-testid="weight-unit" :aria-label="t('unit')">
                    <option value="kg">{{ t('kg') }}</option>
                    <option value="jin">{{ t('jin') }}</option>
                  </select>
                </div></label
              >
            </div>
            <label
              >{{ t('note') }} <span>{{ t('optional') }}</span
              ><textarea
                v-model="note"
                rows="2"
                data-testid="weight-note"
                :placeholder="t('notePlaceholder')"
              ></textarea>
            </label>
            <div class="wt-entry-info">
              <small>{{ t('editedHint') }}</small
              ><small>{{ noteLength }}/200</small>
            </div>
            <p v-if="validation || saveError" class="wt-error" role="alert">
              {{ validation ? t('errors.' + validation) : problem(saveError) }}
            </p>
            <div class="wt-form-actions">
              <button v-if="editing" type="button" class="wt-button" @click="resetForm">
                {{ t('cancel') }}</button
              ><button
                type="submit"
                class="wt-button wt-primary"
                data-testid="weight-save"
                :disabled="pending"
              >
                <Check :size="16" />{{ t(pending ? 'saving' : 'save') }}
              </button>
            </div>
          </form>
        </section>
      </div>
      <div class="wt-details-grid">
        <section class="wt-card">
          <header class="wt-card-head">
            <h2><Activity :size="18" />{{ t('weeks') }}</h2>
          </header>
          <p class="wt-sub">{{ t('weeksHint') }}</p>
          <div class="wt-weeks">
            <div
              v-for="week in data.weeks"
              :key="week.startDate"
              class="wt-week"
              :title="
                date(week.startDate, true) +
                ' · ' +
                number(week.averageKg) +
                ' kg · ' +
                t('weekCount', { count: week.count })
              "
            >
              <strong>{{ number(week.averageKg) }}</strong>
              <div class="wt-bar-slot">
                <i :style="{ height: (week.count / 7) * 100 + '%' }"></i>
              </div>
              <b>{{ week.count }}</b
              ><small>{{ weekDate.format(new Date(week.startDate + 'T12:00:00')) }}</small>
            </div>
          </div>
          <div class="wt-week-key">
            <span><i />{{ t('weekN') }}</span
            ><span>{{ t('weekMean') }} · kg</span>
          </div>
        </section>
        <section class="wt-card">
          <header class="wt-card-head">
            <h2><Flag :size="18" />{{ t('goal') }}</h2>
            <button class="wt-icon" :aria-label="t('config')" @click="settings = true">
              <Settings2 :size="16" />
            </button>
          </header>
          <template v-if="data.profile.goal"
            ><div class="wt-goal-line">
              <span>{{ t(data.profile.goal.type) }}</span
              ><strong>{{ number(data.profile.goal.targetKg) }} <small>kg</small></strong>
            </div>
            <p class="wt-sub">
              {{ t('deadline') }} · {{ date(data.profile.goal.targetDate, true) }}
            </p>
            <template v-if="data.goalStats"
              ><div
                class="wt-progress"
                role="progressbar"
                :aria-label="t('progress')"
                :aria-valuenow="data.goalStats.progressPercent"
                aria-valuemin="0"
                aria-valuemax="100"
              >
                <i :style="{ width: data.goalStats.progressPercent + '%' }"></i>
              </div>
              <div class="wt-goal-info">
                <b>{{ data.goalStats.progressPercent }}%</b
                ><span>{{ t(data.goalStats.reached ? 'achieved' : 'inProgress') }}</span>
              </div>
              <p class="wt-sub">
                {{ t('remaining') }} · {{ number(data.goalStats.remainingKg) }} kg
              </p>
              <p
                v-if="data.profile.goal.type !== 'maintain' && !data.goalStats.reached"
                class="wt-sub"
              >
                {{
                  data.goalStats.estimatedDays != null
                    ? t('estimated') +
                      ' · ' +
                      number(data.goalStats.estimatedDays) +
                      ' ' +
                      t('days')
                    : t('estimateData')
                }}
              </p>
            </template>
            <p v-else class="wt-sub">{{ t('noLatest') }}</p>
            <p v-if="data.profile.goal.type === 'maintain'" class="wt-sub">
              {{ t('maintainHint') }}
            </p>
          </template>
          <div v-else class="wt-no-goal">
            <Target :size="24" /><span>{{ t('goalEmpty') }}</span
            ><button class="wt-text" @click="settings = true">{{ t('setGoal') }}</button>
          </div>
        </section>
        <section class="wt-card wt-bmi">
          <header class="wt-card-head">
            <h2><Ruler :size="18" />BMI</h2>
          </header>
          <template v-if="stats.bmi != null"
            ><strong>{{ number(stats.bmi) }}</strong
            ><b>{{ t(stats.bmiCategory!) }}</b>
            <p>{{ t('bmiHint') }}</p>
            <small>18.5 · 24 · 28</small></template
          >
          <div v-else class="wt-no-goal">
            <p>{{ t('bmiMissing') }}</p>
            <button class="wt-text" @click="settings = true">{{ t('config') }}</button>
          </div>
        </section>
      </div>
      <section class="wt-card wt-history" data-testid="weight-history">
        <header class="wt-card-head">
          <h2>
            {{ t('history') }} <span class="wt-count">{{ number(stats.count) }}</span>
          </h2>
          <div class="wt-history-tools">
            <button data-testid="weight-export" class="wt-button" @click="exportCsv">
              <Download :size="15" />{{ t('export') }}</button
            ><button
              data-testid="weight-clear"
              class="wt-icon"
              :disabled="!stats.totalCount"
              :title="t('clear')"
              :aria-label="t('clear')"
              @click="ask('clear')"
            >
              <Trash2 :size="16" />
            </button>
          </div>
        </header>
        <div v-if="visible.length" class="wt-table-wrap">
          <table>
            <thead>
              <tr>
                <th>{{ t('date') }}</th>
                <th>{{ t('weight') }}</th>
                <th>{{ t('note') }}</th>
                <th>{{ t('updated') }}</th>
                <th>{{ t('actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="entry in visible" :key="entry.date">
                <td>
                  <b>{{ date(entry.date, true) }}</b>
                </td>
                <td>{{ number(entry.kg) }} kg</td>
                <td class="wt-note-cell" :class="{ 'wt-no-note': !entry.note }">
                  {{ entry.note || '—' }}
                </td>
                <td :data-label="t('updated')">{{ dateTime(entry.updatedAt) }}</td>
                <td>
                  <div class="wt-row-tools">
                    <button
                      class="wt-icon"
                      :aria-label="t('edit') + ' ' + entry.date"
                      @click="edit(entry)"
                    >
                      <Pencil :size="15" /></button
                    ><button
                      class="wt-icon"
                      :aria-label="t('remove') + ' ' + entry.date"
                      @click="ask(entry)"
                    >
                      <Trash2 :size="15" />
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="wt-history-empty">{{ t('emptyHistory') }}</p>
        <div v-if="maxPage > 1" class="wt-pager">
          <button class="wt-icon" :aria-label="t('prev')" :disabled="page === 1" @click="page--">
            <ChevronLeft :size="16" /></button
          >{{ t('page', { page, max: maxPage })
          }}<button
            class="wt-icon"
            :aria-label="t('next')"
            :disabled="page === maxPage"
            @click="page++"
          >
            <ChevronRight :size="16" />
          </button>
        </div>
      </section>
      <WeightSettings
        v-if="settings"
        :profile="data.profile"
        :latest="stats.latestKg"
        :today="data.today"
        @saved="profileSaved"
        @disabled="handleDisabled"
        @close="settings = false"
      />
      <ElDialog
        v-if="confirm"
        :model-value="true"
        append-to-body
        class="wt-dialog"
        align-center
        :title="t(confirm === 'clear' ? 'confirmClear' : 'confirmDelete')"
        :close-on-click-modal="false"
        :before-close="closeConfirmation"
      >
        <p>
          {{
            confirm === 'clear'
              ? t('clearHint', { count: stats.totalCount })
              : t('deleteHint', { day: date(confirm.date, true) })
          }}
        </p>
        <p v-if="confirmError" class="wt-error" role="alert">{{ problem(confirmError) }}</p>
        <template #footer
          ><div class="wt-dialog-foot">
            <button class="wt-button" :disabled="deleting" @click="closeConfirmation">
              {{ t('cancel') }}</button
            ><button
              data-testid="weight-confirm-delete"
              class="wt-button wt-danger"
              :disabled="deleting"
              @click="remove"
            >
              {{ t(confirm === 'clear' ? 'clear' : 'remove') }}
            </button>
          </div></template
        >
      </ElDialog>
    </template>
  </div>
</template>
