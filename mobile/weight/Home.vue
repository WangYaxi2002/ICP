<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  Activity,
  ArrowDownRight,
  ArrowRight,
  ArrowUpRight,
  BookOpen,
  CalendarCheck2,
  Check,
  CheckCheck,
  ChevronRight,
  CircleUserRound,
  Download,
  History,
  House,
  LineChart,
  List,
  LockKeyhole,
  Minus,
  Pencil,
  Plus,
  RefreshCw,
  Ruler,
  Scale,
  Settings2,
  ShieldCheck,
  Target,
  Trash2,
} from 'lucide-vue-next'
import { api, ApiError, download } from '../shared/api'
import { locale } from '../shared/i18n'
import {
  dateLabel,
  display,
  errorText,
  isoOffset,
  isStale,
  periods,
  rangeLabel,
  t,
  type Dashboard,
  type Entry,
  type Key,
  type Period,
  type Unit,
} from './model'
import Trend from './Trend.vue'
import WeightDial from './WeightDial.vue'
import EntrySheet from './EntrySheet.vue'
import ProfileSheet from './ProfileSheet.vue'
import Sheet from './Sheet.vue'
import './weight.css'

const props = defineProps<{ refresh: number }>()
type Tab = 'overview' | 'trend' | 'history' | 'profile'
type Dialog = 'entry' | 'profile' | 'delete' | 'clear'
const tabs = [
  { key: 'overview', label: 'overview', icon: House },
  { key: 'trend', label: 'trends', icon: LineChart },
  { key: 'history', label: 'records', icon: History },
  { key: 'profile', label: 'mine', icon: CircleUserRound },
] as const
const tab = ref<Tab>('overview'),
  period = ref<Period>('30'),
  data = ref<Dashboard>(),
  error = ref<unknown>(),
  loading = ref(true)
const requestedRange = computed<Period>(() => (tab.value === 'history' ? 'all' : period.value))
const dialog = ref<Dialog>(),
  item = ref<Entry>(),
  busy = ref(false),
  mutationError = ref<unknown>(),
  staleDelete = ref(false),
  notice = ref<Key>(),
  visibleCount = ref(12),
  exporting = ref(false)
const unit = ref<Unit>(readUnit())
let sequence = 0,
  noticeTimer: ReturnType<typeof setTimeout> | undefined
function readUnit(): Unit {
  try {
    return localStorage.getItem('icp.weight.unit') === 'jin' ? 'jin' : 'kg'
  } catch {
    return 'kg'
  }
}
function setUnit(u: Unit) {
  unit.value = u
  try {
    localStorage.setItem('icp.weight.unit', u)
  } catch {}
}
function close() {
  if (!busy.value) {
    dialog.value = undefined
    item.value = undefined
    mutationError.value = undefined
  }
}
function notify(key: Key) {
  clearTimeout(noticeTimer)
  notice.value = key
  noticeTimer = setTimeout(() => {
    notice.value = undefined
  }, 3500)
}
function handleDenied(e: unknown) {
  if (!(e instanceof ApiError) || (e.status !== 403 && e.status !== 401)) return false
  sequence++
  data.value = undefined
  dialog.value = undefined
  item.value = undefined
  notice.value = undefined
  error.value = e
  loading.value = false
  return true
}
async function load() {
  const id = ++sequence
  loading.value = true
  error.value = undefined
  try {
    const result = await api<Dashboard>('/weight?range=' + requestedRange.value)
    if (id === sequence) data.value = result
  } catch (e) {
    if (id === sequence && !handleDenied(e)) error.value = e
  } finally {
    if (id === sequence) loading.value = false
  }
}
watch([requestedRange, () => props.refresh], load, { immediate: true })
function go(next: Tab) {
  if (tab.value === next) return
  tab.value = next
  visibleCount.value = 12
  if (typeof window !== 'undefined') window.scrollTo(0, 0)
}
function onBack(e: Event) {
  if (e.defaultPrevented) return
  if (dialog.value) {
    e.preventDefault()
    close()
  } else if (tab.value !== 'overview') {
    e.preventDefault()
    go('overview')
  }
}
function onEscape(e: KeyboardEvent) {
  if (e.key === 'Escape' && dialog.value) close()
}
onMounted(() => {
  window.addEventListener('icp:back', onBack)
  window.addEventListener('keydown', onEscape)
})
onBeforeUnmount(() => {
  sequence++
  clearTimeout(noticeTimer)
  window.removeEventListener('icp:back', onBack)
  window.removeEventListener('keydown', onEscape)
})
const current = computed(() => data.value?.entries.find((e) => e.date === data.value?.today))
const historyRows = computed(() => data.value?.entries.slice(0, visibleCount.value) ?? [])
const weekDays = computed(() => {
  if (!data.value) return []
  const today = data.value.today,
    seen = new Set(data.value.entries.map((e) => e.date)),
    monday = isoOffset(today, -((new Date(today + 'T00:00:00Z').getUTCDay() + 6) % 7))
  const weekday = new Intl.DateTimeFormat(locale.value, { weekday: 'short', timeZone: 'UTC' })
  return Array.from({ length: 7 }, (_, i) => {
    const day = isoOffset(monday, i)
    return {
      day,
      number: Number(day.slice(-2)),
      label: weekday.format(new Date(day + 'T00:00:00Z')),
      logged: seen.has(day),
      today: day === today,
    }
  })
})
const trendReady = computed(() => data.value?.range === requestedRange.value)
const metrics = computed(() => data.value?.stats)
const goal = computed(() => data.value?.profile.goal)
const selectedWeek = ref<number | null>(null)
const weekInfo = computed(() => data.value?.weeks[selectedWeek.value ?? 7])
const weeklyMax = computed(() => Math.max(1, ...(data.value?.weeks.map((w) => w.count) || [])))
const sections: Record<Tab, Key> = {
  overview: 'title',
  trend: 'trend',
  history: 'history',
  profile: 'config',
}
function open(kind: Dialog, row?: Entry) {
  mutationError.value = undefined
  staleDelete.value = false
  item.value = row
  dialog.value = kind
}
function postSave(message: Key) {
  dialog.value = undefined
  item.value = undefined
  notify(message)
  void load()
}
async function remove() {
  if (!dialog.value || busy.value || staleDelete.value) return
  const clear = dialog.value === 'clear',
    row = item.value
  if (!clear && !row) return
  busy.value = true
  mutationError.value = undefined
  try {
    if (clear) await api('/weight/entries', 'DELETE', { confirm: true })
    else
      await api(
        '/weight/entries/' + row!.date + '?expectedUpdatedAt=' + encodeURIComponent(row!.updatedAt),
        'DELETE',
      )
    postSave(clear ? 'cleared' : 'deleted')
  } catch (e) {
    if (!handleDenied(e)) {
      mutationError.value = e
      if (isStale(e)) {
        staleDelete.value = true
        void load()
      }
    }
  } finally {
    busy.value = false
  }
}
async function csv() {
  if (exporting.value) return
  exporting.value = true
  error.value = undefined
  try {
    await download('/weight/export.csv?lang=' + locale.value, 'weight-history.csv')
    notify('exported')
  } catch (e) {
    if (!handleDenied(e)) error.value = e
  } finally {
    exporting.value = false
  }
}
const trendStats = [
  { label: 'mean', key: 'averageKg' },
  { label: 'min', key: 'minKg' },
  { label: 'max', key: 'maxKg' },
] as const
function dayHeading(day: string) {
  return new Intl.DateTimeFormat(locale.value, {
    weekday: 'long',
    month: 'long',
    day: 'numeric',
  }).format(new Date(day + 'T12:00:00'))
}
function monthHeading(day: string) {
  return new Intl.DateTimeFormat(locale.value, { year: 'numeric', month: 'long' }).format(
    new Date(day + 'T12:00:00'),
  )
}
</script>
<template>
  <view class="wm-app">
    <view class="wm-pagehead"
      ><view
        ><text class="wm-page-title" role="heading" aria-level="1">{{ t(sections[tab]) }}</text
        ><text v-if="data" class="wm-page-sub">{{
          tab === 'overview'
            ? dayHeading(data.today)
            : tab === 'history'
              ? t('historyCount', { count: data.stats.totalCount })
              : tab === 'profile'
                ? t('profileLead')
                : t('subtitle')
        }}</text></view
      >
      <view v-if="tab === 'overview'" class="wm-private"
        ><LockKeyhole :size="13" />{{ t('personal') }}</view
      >
      <button
        v-else-if="tab === 'history' && data"
        class="wm-round-add"
        data-testid="weight-new"
        :aria-label="t('record')"
        @click="open('entry')"
      >
        <Plus :size="22" />
      </button>
    </view>
    <view v-if="error" class="wm-error wm-between" role="alert" data-testid="weight-error"
      ><text>{{ errorText(error) }}</text
      ><button class="wm-action" @click="load">
        <RefreshCw :size="15" />{{ t('retry') }}
      </button></view
    >
    <view v-if="notice" class="wm-toast" role="status"
      ><CheckCheck :size="17" />{{ t(notice) }}</view
    >
    <view v-if="loading && !data" class="wm-card wm-empty">{{ t('loading') }}</view>
    <template v-if="data && metrics">
      <template v-if="tab === 'overview'">
        <view class="wm-hero">
          <view class="wm-hero-art"><WeightDial /></view>
          <view class="wm-herolabel"><Scale :size="17" />{{ t('current') }}</view>
          <view class="wm-hero-value">{{ display(metrics.latestKg) }}<text>kg</text></view>
          <text class="wm-hero-day">{{
            metrics.latestDate ? dateLabel(metrics.latestDate, true) : t('noneYet')
          }}</text>
          <button class="wm-hero-btn" data-testid="weight-new" @click="open('entry', current)">
            <component :is="current ? Pencil : Plus" :size="17" />{{
              t(current ? 'editToday' : 'record')
            }}<ArrowRight :size="15" />
          </button>
        </view>
        <view class="wm-card wm-weekcard">
          <view class="wm-between"
            ><view class="wm-section-name"><CalendarCheck2 :size="19" />{{ t('thisWeek') }}</view
            ><text class="wm-chip">{{ metrics.weekCount }} / 7</text></view
          >
          <view class="wm-weekline"
            ><view
              v-for="w in weekDays"
              :key="w.day"
              class="wm-weekday"
              :class="{ 'is-today': w.today, 'is-logged': w.logged }"
              ><text>{{ w.label }}</text
              ><view
                ><Check v-if="w.logged" :size="17" /><text v-else>{{ w.number }}</text></view
              ></view
            ></view
          >
        </view>
        <view class="wm-card">
          <view class="wm-between"
            ><view class="wm-section-name"><Activity :size="19" />{{ t('trend') }}</view
            ><button class="wm-link" @click="go('trend')">
              {{ rangeLabel(period) }}<ChevronRight :size="16" /></button
          ></view>
          <Trend :entries="data.entries" compact />
          <view class="wm-quickstats"
            ><view
              ><text>{{ t('change') }}</text
              ><strong
                >{{ (metrics.changeKg ?? 0) > 0 ? '+' : '' }}{{ display(metrics.changeKg) }}
                <small>kg</small></strong
              ></view
            ><view
              ><text>{{ t('streak') }}</text
              ><strong
                >{{ metrics.streak }} <small>{{ t('days') }}</small></strong
              ></view
            ><view
              ><text>{{ t('total') }}</text
              ><strong
                >{{ metrics.totalCount }} <small>{{ t('times') }}</small></strong
              ></view
            ></view
          >
        </view>
        <button class="wm-card wm-goal-link" @click="go('profile')">
          <view class="wm-glyph"><Target :size="20" /></view
          ><view class="wm-grow"
            ><strong>{{ t('goal') }}</strong
            ><text>{{
              goal ? display(goal.targetKg) + ' kg · ' + t(goal.type) : t('goalEmpty')
            }}</text></view
          ><ChevronRight :size="18" />
        </button>
      </template>
      <template v-if="tab === 'trend'">
        <view class="wm-ranges" :aria-label="t('range')"
          ><button
            v-for="r in periods"
            :key="r"
            :data-testid="'weight-range-' + r"
            :aria-pressed="period === r"
            :class="{ selected: period === r }"
            @click="period = r"
          >
            {{ rangeLabel(r) }}
          </button></view
        >
        <view v-if="!trendReady" class="wm-card wm-empty">{{
          error ? t('metricUnavailable') : t('loading')
        }}</view>
        <view v-else class="wm-card">
          <view class="wm-between"
            ><view class="wm-section-name"><Activity :size="19" />{{ t('trend') }}</view
            ><text class="wm-chip">{{ t('historyCount', { count: metrics.count }) }}</text></view
          >
          <Trend :entries="data.entries" />
          <view class="wm-delta"
            ><component
              :is="
                (metrics.changeKg ?? 0) > 0
                  ? ArrowUpRight
                  : (metrics.changeKg ?? 0) < 0
                    ? ArrowDownRight
                    : Minus
              "
              :size="19"
            /><text>{{ t('change') }}</text
            ><strong
              >{{ (metrics.changeKg ?? 0) > 0 ? '+' : ''
              }}{{ display(metrics.changeKg) }} kg</strong
            ></view
          >
          <view class="wm-quickstats"
            ><view v-for="s in trendStats" :key="s.key"
              ><text>{{ t(s.label) }}</text
              ><strong>{{ display(metrics[s.key]) }} <small>kg</small></strong></view
            ></view
          >
        </view>
        <view class="wm-card"
          ><view class="wm-section-name"><CalendarCheck2 :size="19" />{{ t('weeks') }}</view>
          <view class="wm-weekbars">
            <button
              v-for="(w, i) in data.weeks"
              :key="w.startDate"
              :class="{ selected: (selectedWeek ?? 7) === i }"
              :aria-label="dateLabel(w.startDate) + ' · ' + t('weekCount', { count: w.count })"
              @click="selectedWeek = i"
            >
              <view class="wm-bar-rail"
                ><view
                  class="wm-bar-fill"
                  :style="{ height: (w.count / weeklyMax) * 100 + '%' }" /></view
              ><text>{{ w.startDate.slice(5).replace('-', '/') }}</text>
            </button>
          </view>
          <view v-if="weekInfo" class="wm-week-detail"
            ><strong>{{ dateLabel(weekInfo.startDate) }}</strong
            ><text
              >{{ t('weekN') }} <b>{{ weekInfo.count }}</b></text
            ><text
              >{{ t('weekMean') }} <b>{{ display(weekInfo.averageKg) }} kg</b></text
            ></view
          >
        </view>
      </template>
      <template v-if="tab === 'history'">
        <view class="wm-card wm-history" data-testid="weight-history">
          <view v-if="!trendReady" class="wm-empty">{{
            t(loading ? 'loading' : 'metricUnavailable')
          }}</view>
          <view v-else-if="!historyRows.length" class="wm-empty"
            ><BookOpen :size="28" /><strong>{{ t('noneYet') }}</strong
            ><button class="wm-link" @click="open('entry')">
              {{ t('firstPrompt') }}<ArrowRight :size="15" /></button
          ></view>
          <template v-else v-for="(e, i) in historyRows" :key="e.date">
            <view
              v-if="i === 0 || historyRows[i - 1].date.slice(0, 7) !== e.date.slice(0, 7)"
              class="wm-month-label"
              >{{ monthHeading(e.date) }}</view
            >
            <view :data-testid="'weight-entry-' + e.date" class="wm-entry"
              ><view class="wm-entry-top"
                ><view class="wm-entry-date"
                  ><view class="wm-date-block">{{ Number(e.date.slice(-2)) }}</view
                  ><view
                    ><strong>{{ e.date === data.today ? t('today') : dateLabel(e.date) }}</strong
                    ><text v-if="e.note" class="wm-note">{{ e.note }}</text></view
                  ></view
                ><text class="wm-entry-value">{{ display(e.kg) }} <small>kg</small></text></view
              ><view class="wm-row-actions"
                ><button :data-testid="'weight-edit-' + e.date" @click="open('entry', e)">
                  <Pencil :size="13" />{{ t('edit') }}</button
                ><button :data-testid="'weight-delete-' + e.date" @click="open('delete', e)">
                  <Trash2 :size="13" />{{ t('remove') }}
                </button></view
              ></view
            >
          </template>
          <button
            v-if="trendReady && visibleCount < data.entries.length"
            class="wm-more"
            @click="visibleCount += 20"
          >
            {{ t('more') }}
          </button>
        </view>
      </template>
      <template v-if="tab === 'profile'">
        <view class="wm-card"
          ><view class="wm-between"
            ><view class="wm-section-name"><Target :size="19" />{{ t('goal') }}</view
            ><button data-testid="weight-settings" class="wm-link" @click="open('profile')">
              <Settings2 :size="15" />{{ t('edit') }}
            </button></view
          >
          <template v-if="goal"
            ><view class="wm-goal-number"
              >{{ display(goal.targetKg) }} <small>kg</small
              ><text class="wm-chip">{{ t(goal.type) }}</text></view
            ><view class="wm-between wm-sub"
              ><text>{{ t('start') }} · {{ display(goal.startKg) }} kg</text
              ><text>{{ dateLabel(goal.targetDate, true) }}</text></view
            >
            <template v-if="data.goalStats"
              ><view class="wm-progress"
                ><view :style="{ width: data.goalStats.progressPercent + '%' }" /></view
              ><view class="wm-between"
                ><text class="wm-sub">{{
                  t(data.goalStats.reached ? 'achieved' : 'progress')
                }}</text
                ><strong>{{ data.goalStats.progressPercent }}%</strong></view
              >
              <view class="wm-split"
                ><text
                  >{{ t('remaining') }} <b>{{ display(data.goalStats.remainingKg) }} kg</b></text
                ><text v-if="data.goalStats.estimatedDays !== null"
                  >{{ t('estimated') }}
                  <b>{{ data.goalStats.estimatedDays }} {{ t('days') }}</b></text
                ></view
              ></template
            >
            <text v-else class="wm-help">{{ t('noLatest') }}</text></template
          >
          <view v-else class="wm-goal-empty"
            ><strong>{{ t('goalEmpty') }}</strong
            ><text>{{ t('goalTip') }}</text
            ><button class="wm-secondary" @click="open('profile')">
              <Plus :size="16" />{{ t('setGoal') }}
            </button></view
          >
        </view>
        <view class="wm-card"
          ><view class="wm-between"
            ><view class="wm-section-name"><Activity :size="19" />{{ t('bmi') }}</view
            ><text class="wm-chip">{{
              metrics.bmiCategory ? t(metrics.bmiCategory) : 'BMI'
            }}</text></view
          >
          <view class="wm-goal-number">{{ display(metrics.bmi) }}<small>BMI</small></view
          ><view class="wm-bmi-scale"
            ><view
              v-for="(k, i) in ['underweight', 'normal', 'overweight', 'obese'] as const"
              :key="k"
              :class="['band-' + (i + 1), { active: metrics.bmiCategory === k }]"
          /></view>
          <text class="wm-help">{{ t(metrics.bmi === null ? 'bmiMissing' : 'bmiHint') }}</text>
          <button class="wm-row-link" @click="open('profile')">
            <Ruler :size="18" /><text>{{ t('height') }}</text
            ><strong>{{ display(data.profile.heightCm) }} cm</strong><ChevronRight :size="17" />
          </button>
        </view>
        <view class="wm-card"
          ><view class="wm-section-name"><List :size="19" />{{ t('management') }}</view
          ><view class="wm-unit-row"
            ><text>{{ t('metricUnit') }}</text
            ><view class="wm-units"
              ><button
                v-for="u in ['kg', 'jin'] as const"
                :key="u"
                :class="{ selected: unit === u }"
                @click="setUnit(u)"
              >
                {{ t(u) }}
              </button></view
            ></view
          >
          <button
            data-testid="weight-export"
            class="wm-row-link"
            :disabled="exporting"
            @click="csv"
          >
            <Download :size="18" /><text>{{ t('export') }}</text
            ><ChevronRight :size="17" /></button
          ><button
            data-testid="weight-clear"
            class="wm-row-link wm-danger-text"
            :disabled="!metrics.totalCount"
            @click="open('clear')"
          >
            <Trash2 :size="18" /><text>{{ t('clear') }}</text
            ><ChevronRight :size="17" />
          </button> </view
        ><view class="wm-privacy-note"><ShieldCheck :size="15" />{{ t('privacy') }}</view>
      </template>
    </template>
    <view class="wm-nav" role="navigation"
      ><view
        ><button
          v-for="n in tabs"
          :key="n.key"
          :aria-current="tab === n.key ? 'page' : undefined"
          :class="{ selected: tab === n.key }"
          :data-testid="'weight-tab-' + n.key"
          @click="go(n.key)"
        >
          <component :is="n.icon" :size="21" :stroke-width="tab === n.key ? 2.4 : 1.7" /><text>{{
            t(n.label)
          }}</text>
        </button></view
      ></view
    >
    <EntrySheet
      v-if="dialog === 'entry' && data"
      :today="data.today"
      :entries="data.entries"
      :range="data.range"
      :record="item"
      :unit="unit"
      @unit="setUnit"
      @busy="busy = $event"
      @close="close"
      @saved="postSave('saved')"
      @error="handleDenied"
      @stale="load"
    />
    <ProfileSheet
      v-if="dialog === 'profile' && data"
      :data="data"
      @busy="busy = $event"
      @close="close"
      @saved="postSave('settingsSaved')"
      @error="handleDenied"
    />
    <Sheet
      v-if="(dialog === 'delete' || dialog === 'clear') && data"
      :busy="busy"
      :title="t(dialog === 'clear' ? 'confirmClear' : 'confirmDelete')"
      @close="close"
    >
      <text class="wm-confirm-body">{{
        dialog === 'clear'
          ? t('clearHint', { count: data.stats.totalCount })
          : t('deleteHint', { day: dateLabel(item?.date || null, true) })
      }}</text>
      <view v-if="mutationError" class="wm-error" role="alert">{{ errorText(mutationError) }}</view>
      <view class="wm-confirm-actions"
        ><button class="wm-secondary" :disabled="busy" @click="close">
          {{ t(staleDelete ? 'close' : 'cancel') }}</button
        ><button
          v-if="!staleDelete"
          data-testid="weight-confirm"
          class="wm-danger"
          :disabled="busy"
          @click="remove"
        >
          {{ t(dialog === 'clear' ? 'clearAction' : 'remove') }}
        </button></view
      >
    </Sheet>
  </view>
</template>
