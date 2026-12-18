<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  ArrowDownUp,
  BookOpen,
  CalendarDays,
  Check,
  ChevronDown,
  CircleAlert,
  LayoutGrid,
  LockKeyhole,
  Plus,
  SlidersHorizontal,
  WalletCards,
} from 'lucide-vue-next'
import { api, download } from '../shared/api'
import { locale, tr, problem } from '../shared/i18n'
import Directories from './Directories.vue'
import Editors from './Editors.vue'
import FilterSheet from './FilterSheet.vue'
import Journal from './Journal.vue'
import Overview from './Overview.vue'
import {
  blankFilters,
  dates,
  key,
  query,
  type Account,
  type Category,
  type Dictionary,
  type Editor,
  type Entry,
  type Filters,
  type Kind,
  type Page,
  type Period,
  type Project,
  type Stats,
  type Tab,
} from './model'
import './ledger.css'

const props = defineProps<{ tenantId: string; writable: boolean; refresh: number }>()
const base = computed(() => '/tenants/' + encodeURIComponent(props.tenantId) + '/ledger')
const tab = ref<Tab>('overview')
const pages = computed(() => [
  { key: 'overview' as Tab, name: tr('概览', 'Overview'), icon: LayoutGrid },
  { key: 'entries' as Tab, name: tr('流水', 'Transactions'), icon: ArrowDownUp },
  { key: 'directories' as Tab, name: tr('资料', 'Directories'), icon: WalletCards },
])
const ranges = computed(() => [
  { key: 'month' as Period, label: tr('本月', 'This month') },
  { key: 'previous' as Period, label: tr('上月', 'Last month') },
  { key: 'year' as Period, label: tr('今年', 'This year') },
  { key: 'all' as Period, label: tr('全部日期', 'All time') },
  { key: 'custom' as Period, label: tr('自定义日期', 'Custom dates') },
])
const filters = ref<Filters>({ ...blankFilters(), ...dates('month') })
const period = ref<Period>('month')
const rangeIndex = computed(() =>
  Math.max(
    0,
    ranges.value.findIndex((r) => r.key === period.value),
  ),
)
const filterCount = computed(
  () =>
    [
      filters.value.type,
      filters.value.accountId,
      filters.value.categoryId,
      filters.value.projectId,
      filters.value.q,
    ].filter(Boolean).length,
)
const filtering = ref(false)
const chosenPeriod = ref<Period>('month')
const emptyPage = (): Page => ({ items: [], page: 1, pageSize: 20, total: 0 })
const page = ref(emptyPage())
const number = ref(1)
const dict = ref<Dictionary>({ accounts: [], categories: [], projects: [] })
const stats = ref<Stats>()
const loading = ref(false),
  loadError = ref<unknown>(),
  exportError = ref<unknown>(),
  exporting = ref(false)
const editor = ref<Editor>(),
  parentEntry = ref<Editor>(),
  editorRef = ref<{ handleBack: () => boolean }>()
const saving = ref(false),
  editorError = ref<unknown>(),
  notice = ref<'saved' | 'deleted'>()
const ready = ref(false)
let dirtyDict = true,
  statsDirty = true,
  pageDirty = true,
  seq = 0,
  mounted = false
let noticeTimer: ReturnType<typeof setTimeout> | undefined

async function load(all = false) {
  if (all) {
    dirtyDict = true
    statsDirty = true
    pageDirty = true
  }
  const needDict = dirtyDict,
    needStats = tab.value === 'overview' && statsDirty,
    needPage = tab.value === 'entries' && pageDirty
  if (!needDict && !needStats && !needPage) {
    ++seq
    loading.value = false
    loadError.value = undefined
    return
  }
  const token = ++seq
  const root = base.value
  loading.value = true
  loadError.value = undefined
  try {
    const [directory, report, result] = await Promise.all([
      needDict
        ? Promise.all([
            api<Account[]>(root + '/accounts'),
            api<Category[]>(root + '/categories'),
            api<Project[]>(root + '/projects'),
          ])
        : null,
      needStats ? api<Stats>(root + '/stats' + query(filters.value)) : null,
      needPage
        ? api<Page>(
            root + '/entries' + query(filters.value, { page: String(number.value), pageSize: '20' }),
          )
        : null,
    ])
    if (token !== seq || !mounted) return
    if (directory) {
      const [accounts, categories, projects] = directory
      dict.value = { accounts, categories, projects }
      dirtyDict = false
      ready.value = true
    }
    if (report) {
      stats.value = report
      statsDirty = false
    }
    if (result) {
      const last = Math.max(1, Math.ceil(result.total / result.pageSize))
      if (number.value > last) {
        number.value = last
        await load()
        return
      }
      page.value = result
      pageDirty = false
    }
  } catch (e) {
    if (mounted && token === seq) loadError.value = e
  } finally {
    if (mounted && token === seq) loading.value = false
  }
}
function go(next: Tab) {
  if (tab.value === next) return
  tab.value = next
  exportError.value = undefined
  void load()
  uni.pageScrollTo({ scrollTop: 0, duration: 0 })
}
function apply(next: Filters, nextPeriod: Period) {
  filters.value = next
  period.value = nextPeriod
  filtering.value = false
  number.value = 1
  pageDirty = true
  statsDirty = true
  stats.value = undefined
  page.value = emptyPage()
  exportError.value = undefined
  void load()
}
function chooseRange(index: number) {
  const next = ranges.value[index]?.key
  if (!next) return
  if (next === 'custom') {
    openFilter(next)
    return
  }
  apply({ ...filters.value, ...dates(next) }, next)
}
function openFilter(value: Period = period.value) {
  chosenPeriod.value = value
  filtering.value = true
}
function changePage(n: number) {
  number.value = n
  pageDirty = true
  void load()
  uni.pageScrollTo({ scrollTop: 0, duration: 0 })
}
function open(kind: Kind | 'entries', record?: Entry | Account | Category | Project) {
  if (!props.writable || !ready.value) return
  editor.value = { kind, key: key(), record }
  editorError.value = undefined
}
function addAccount(draft: Record<string, unknown>) {
  if (!editor.value || saving.value) return
  parentEntry.value = { ...editor.value, draft }
  open('accounts')
}
function returnFromEditor(account?: Account) {
  const parent = parentEntry.value
  if (parent && account && parent.draft) {
    if (!parent.draft.accountId) parent.draft.accountId = account.id
    else if (parent.draft.type === 'TRANSFER' && !parent.draft.toAccountId)
      parent.draft.toAccountId = account.id
  }
  editor.value = parent
  parentEntry.value = undefined
  editorError.value = undefined
}
function announce(value: 'saved' | 'deleted') {
  clearTimeout(noticeTimer)
  notice.value = value
  noticeTimer = setTimeout(() => {
    notice.value = undefined
  }, 3000)
}
async function save(payload: Record<string, unknown>) {
  const target = editor.value
  if (!props.writable || !target || saving.value) return
  saving.value = true
  editorError.value = undefined
  const url =
    base.value + '/' + target.kind + (target.record ? '/' + encodeURIComponent(target.record.id) : '')
  try {
    const headers =
      target.kind === 'entries' && !target.record ? { 'Idempotency-Key': target.key } : undefined
    const record = await api<Account | Entry | Category | Project>(
      url,
      target.record ? 'PUT' : 'POST',
      target.record && target.kind !== 'entries'
        ? { ...payload, expectedItem: target.record } : payload,
      headers,
    )
    if (!mounted || editor.value?.key !== target.key) return
    if (parentEntry.value && target.kind === 'accounts') {
      const created = record as Account
      dict.value = { ...dict.value, accounts: [...dict.value.accounts, created] }
      returnFromEditor(created)
    } else returnFromEditor()
    announce('saved')
    number.value = 1
    await load(true)
  } catch (e) {
    if (mounted && editor.value?.key === target.key) editorError.value = e
  } finally {
    if (mounted) saving.value = false
  }
}
async function remove() {
  const target = editor.value,
    row = target?.record as Entry | undefined
  if (!props.writable || target?.kind !== 'entries' || !row || saving.value) return
  saving.value = true
  editorError.value = undefined
  try {
    await api(
      base.value +
        '/entries/' +
        encodeURIComponent(row.id) +
        '?expectedUpdatedAt=' +
        encodeURIComponent(row.updatedAt),
      'DELETE',
    )
    if (!mounted || editor.value?.key !== target.key) return
    returnFromEditor()
    announce('deleted')
    await load(true)
  } catch (e) {
    if (mounted && editor.value?.key === target.key) editorError.value = e
  } finally {
    if (mounted) saving.value = false
  }
}
async function reloadEditor() {
  const target = editor.value
  if (!target?.record || target.kind !== 'entries' || saving.value) return
  saving.value = true
  try {
    const fresh = await api<Entry>(base.value + '/entries/' + encodeURIComponent(target.record.id))
    if (mounted && editor.value?.key === target.key) {
      editor.value = { kind: 'entries', key: key(), record: fresh }
      editorError.value = undefined
    }
  } catch (e) {
    if (mounted && editor.value?.key === target.key) editorError.value = e
  } finally {
    if (mounted) saving.value = false
  }
}
async function exportCsv() {
  if (exporting.value) return
  exporting.value = true
  exportError.value = undefined
  try {
    await download(
      base.value + '/export.csv' + query(filters.value, { lang: locale.value }),
      'ledger-transactions.csv',
    )
  } catch (e) {
    if (mounted) exportError.value = e
  } finally {
    if (mounted) exporting.value = false
  }
}
function back(event: Event) {
  if (event.defaultPrevented) return
  if (editor.value) {
    event.preventDefault()
    if (!editorRef.value?.handleBack() && !saving.value) returnFromEditor()
  } else if (filtering.value) {
    event.preventDefault()
    filtering.value = false
  } else if (tab.value !== 'overview') {
    event.preventDefault()
    go('overview')
  }
}
watch(
  () => props.refresh,
  () => {
    if (mounted) void load(true)
  },
)
watch(
  () => props.writable,
  (value) => {
    if (!value) {
      editor.value = undefined
      parentEntry.value = undefined
    }
  },
)
onMounted(() => {
  mounted = true
  void load(true)
  window.addEventListener('icp:back', back)
})
onBeforeUnmount(() => {
  mounted = false
  ++seq
  clearTimeout(noticeTimer)
  window.removeEventListener('icp:back', back)
})
</script>
<template>
  <view class="ml-app">
    <view class="ml-heading"
      ><view class="ml-identity"
        ><view class="ml-appmark"><BookOpen :size="24" :stroke-width="1.8" /></view>
        <view
          ><text class="ml-h1">{{ tr('灵账', 'Ling Ledger') }}</text
          ><text class="ml-subtitle">{{ tenantId === 'local' ? tr('本机账本', 'Local ledger') : tr('企业共享账本', 'Shared ledger') }}</text></view
        ></view
      >
      <button
        v-if="writable"
        class="ml-primary"
        data-testid="mobile-ledger-new"
        :disabled="!ready"
        @click="open('entries')"
      >
        <Plus :size="17" />{{ tr('记一笔', 'Add entry') }}
      </button>
      <view v-else class="ml-readonly"><LockKeyhole :size="14" />{{ tr('只读', 'Read only') }}</view>
    </view>
    <view v-if="tab !== 'directories'" class="ml-scope"
      ><picker
        mode="selector"
        :range="ranges"
        range-key="label"
        :value="rangeIndex"
        @change="chooseRange(Number($event.detail.value))"
      >
        <view class="ml-range" data-testid="mobile-ledger-period"
          ><CalendarDays :size="16" />{{ ranges[rangeIndex].label }}<ChevronDown :size="14" /></view
      ></picker>
      <view class="ml-range-dates" v-if="period === 'custom'"
        >{{ filters.from || '…' }} — {{ filters.to || '…' }}</view
      >
      <button
        class="ml-filter"
        :class="{ selected: filterCount }"
        data-testid="mobile-ledger-filter"
        @click="openFilter()"
      >
        <SlidersHorizontal :size="16" />{{ tr('筛选', 'Filters')
        }}<text v-if="filterCount" class="ml-count">{{ filterCount }}</text>
      </button>
    </view>
    <view v-if="notice" class="ml-saved" role="status"
      ><Check :size="17" />{{
        notice === 'saved' ? tr('已保存', 'Saved') : tr('流水已删除', 'Transaction deleted')
      }}</view
    >
    <view v-if="loadError || exportError" class="ml-failure" role="alert"
      ><CircleAlert :size="17" /><text>{{ problem(loadError || exportError) }}</text
      ><button class="ml-text-btn" @click="loadError ? load(true) : exportCsv()">
        {{ tr('重试', 'Retry') }}
      </button></view
    >
    <view
      v-if="
        loading &&
        (!ready || (tab === 'overview' && !stats) || (tab === 'entries' && !page.items.length))
      "
      class="ml-loading"
      role="status"
      >{{ tr('正在加载账本…', 'Loading ledger…') }}</view
    >
    <Overview v-if="tab === 'overview' && stats" :stats="stats" :lang="locale" />
    <Journal
      v-else-if="tab === 'entries' && ready"
      :page="page"
      :writable="writable"
      :busy="loading"
      :exporting="exporting"
      :keyword="filters.q"
      @page="changePage"
      @edit="open('entries', $event)"
      @search="apply({ ...filters, q: $event }, period)"
      @export="exportCsv"
    />
    <Directories
      v-else-if="tab === 'directories' && ready"
      :dict="dict"
      :writable="writable"
      @edit="open"
    />
    <view class="ml-nav" role="navigation" :aria-label="tr('账本导航', 'Ledger navigation')"
      ><view>
        <button
          v-for="item in pages"
          :key="item.key"
          :data-testid="'mobile-ledger-tab-' + item.key"
          :class="{ active: tab === item.key }"
          :aria-current="tab === item.key ? 'page' : undefined"
          @click="go(item.key)"
        >
          <component :is="item.icon" :size="20" :stroke-width="tab === item.key ? 2.2 : 1.7" /><text>{{
            item.name
          }}</text>
        </button>
      </view></view
    >
    <FilterSheet
      v-if="filtering"
      :filters="filters"
      :period="chosenPeriod"
      :dict="dict"
      @close="filtering = false"
      @apply="apply"
    />
    <Editors
      v-if="editor"
      ref="editorRef"
      :key="editor.key"
      :editor="editor"
      :dict="dict"
      :lang="locale"
      :busy="saving"
      :error="editorError ? problem(editorError) : ''"
      @save="save"
      @remove="remove"
      @reload="reloadEditor"
      @close="!saving && returnFromEditor()"
      @new-account="addAccount"
    />
  </view>
</template>
