<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElDialog } from 'element-plus'
import {
  ArrowDownLeft,
  ArrowUpRight,
  BookOpen,
  Check,
  ChevronLeft,
  ChevronRight,
  CircleAlert,
  Download,
  FolderKanban,
  Inbox,
  LayoutDashboard,
  Layers3,
  List,
  LockKeyhole,
  Pencil,
  Plus,
  RefreshCw,
  X,
} from 'lucide-vue-next'
import { api, ApiError, send } from '../api'
import { useSession } from '../session'
import { catalogName } from '../apps/catalog'
import {
  blankFilters,
  query,
  rangeDates,
  useLedgerLocale,
  type Account,
  type Category,
  type Dictionary,
  type Entry,
  type Filters,
  type Kind,
  type Page,
  type Project,
  type ProjectStat,
  type Stats,
  type Tab,
} from './model'
import LedgerFilters from './LedgerFilters.vue'
import LedgerOverview from './LedgerOverview.vue'
import EntriesList from './EntriesList.vue'
import EntryEditor from './EntryEditor.vue'
import DictionaryEditor from './DictionaryEditor.vue'
import './ledger.css'

const props = defineProps<{ tenantId: string }>()
const base = '/tenants/' + encodeURIComponent(props.tenantId) + '/ledger'
const { t, locale, problem, money, num, date } = useLedgerLocale(),
  session = useSession()
const writable = computed(
  () => session.activeTenantId === props.tenantId && session.can('ledger:book:write'),
)
const appName = computed(() => {
  const item = session.apps.find((a) => String(a.code) === 'ledger')
  return item ? catalogName(item, locale.value) : t('title')
})
const tenantName = computed(
  () => session.me?.memberships.find((m) => m.tenantId === props.tenantId)?.tenantName,
)
const tab = ref<Tab>('overview'),
  dictionary = ref<'accounts' | 'categories'>('accounts'),
  filterStatus = ref('all')
const pages: Tab[] = ['overview', 'entries', 'projects', 'dictionaries']
const navIcons = {
  overview: LayoutDashboard,
  entries: List,
  projects: FolderKanban,
  dictionaries: Layers3,
}
const dict = ref<Dictionary>({ accounts: [], categories: [], projects: [] })
const stats = ref<Stats>(),
  entries = ref<Page>({ items: [], page: 1, pageSize: 20, total: 0 }),
  page = ref(1),
  pageSize = ref(20)
const filters = ref<Filters>({ ...blankFilters(), ...rangeDates('month') })
const loading = ref(true),
  error = ref<unknown>(),
  exporting = ref(false),
  exportError = ref<unknown>()
const entryTarget = ref<{ row: Entry | null }>(),
  dictTarget = ref<{ kind: Kind; row: Account | Category | Project | null }>()
const deleteTarget = ref<Entry>(),
  deletePending = ref(false),
  deleteError = ref<unknown>(),
  notice = ref('')
let sequence = 0
const totalPages = computed(() => Math.max(1, Math.ceil(entries.value.total / pageSize.value)))
const dictionaries = computed(() =>
  dict.value[dictionary.value].filter(
    (item) => filterStatus.value === 'all' || item.archived === (filterStatus.value === 'archived'),
  ),
)
type NamedProjectStat = Project & ProjectStat
const projectRows = computed(() =>
  (stats.value?.projects ?? []).filter(
    (p): p is NamedProjectStat =>
      p.id !== null &&
      p.name !== null &&
      (filterStatus.value === 'all' || p.archived === (filterStatus.value === 'archived')),
  ),
)
const ungrouped = computed(() =>
  filterStatus.value !== 'archived'
    ? stats.value?.projects.find((p) => p.id === null && (p.expense > 0 || p.income > 0))
    : undefined,
)
async function load(scope: 'all' | 'reports' | 'page' = 'all') {
  const token = ++sequence
  loading.value = true
  error.value = undefined
  try {
    const needDictionaries = scope === 'all' || !stats.value
    const needStats = scope !== 'page' || !stats.value
    const [tables, report, result] = await Promise.all([
      needDictionaries
        ? Promise.all([
            api<Account[]>(base + '/accounts'),
            api<Category[]>(base + '/categories'),
            api<Project[]>(base + '/projects'),
          ])
        : null,
      needStats ? api<Stats>(base + '/stats' + query(filters.value)) : null,
      api<Page>(
        base + '/entries' + query(filters.value, { page: page.value, pageSize: pageSize.value }),
      ),
    ])
    if (token !== sequence) return
    if (tables) {
      const [accounts, categories, projects] = tables
      dict.value = { accounts, categories, projects }
    }
    if (report) stats.value = report
    entries.value = result
    if (page.value > totalPages.value) {
      page.value = totalPages.value
      await load('page')
    }
  } catch (e) {
    if (token === sequence) error.value = e
  } finally {
    if (token === sequence) loading.value = false
  }
}
onMounted(() => load())
function goTab(next: Tab) {
  tab.value = next
  notice.value = ''
  filterStatus.value = 'all'
  if (next === 'overview' && page.value !== 1) {
    page.value = 1
    void load('page')
  }
}
function applyFilter(value: Filters) {
  filters.value = value
  page.value = 1
  void load('reports')
}
function goPage(n: number) {
  page.value = Math.min(totalPages.value, Math.max(1, n))
  void load('page')
}
function resizePage() {
  page.value = 1
  void load('page')
}
function editEntry(row: Entry | null = null) {
  if (writable.value) {
    notice.value = ''
    entryTarget.value = { row }
  }
}
function editDict(kind: Kind, row: Account | Category | Project | null = null) {
  if (writable.value) {
    notice.value = ''
    dictTarget.value = { kind, row }
  }
}
function requestDelete(row: Entry) {
  if (writable.value) {
    deleteError.value = undefined
    deleteTarget.value = row
  }
}
async function entrySaved() {
  entryTarget.value = undefined
  notice.value = 'saved'
  page.value = 1
  await load()
}
async function dictSaved() {
  dictTarget.value = undefined
  notice.value = 'saved'
  await load()
}
async function removeEntry() {
  const row = deleteTarget.value
  if (!row || deletePending.value || !writable.value) return
  deletePending.value = true
  deleteError.value = undefined
  try {
    await send(
      base +
        '/entries/' +
        encodeURIComponent(row.id) +
        '?expectedUpdatedAt=' +
        encodeURIComponent(row.updatedAt),
      'DELETE',
    )
    deleteTarget.value = undefined
    notice.value = 'deleteDone'
    await load()
  } catch (e) {
    deleteError.value = e
  } finally {
    deletePending.value = false
  }
}
async function exportCsv() {
  if (exporting.value) return
  exportError.value = undefined
  exporting.value = true
  try {
    const search = new URLSearchParams(query(filters.value))
    search.set('lang', locale.value)
    const resp = await fetch('/api/v1' + base + '/export.csv?' + search, {
      credentials: 'same-origin',
      cache: 'no-store',
    })
    if (!resp.ok) {
      const body = await resp.json().catch(() => ({}))
      throw new ApiError(resp.status, body.code || 'HTTP_' + resp.status)
    }
    const url = URL.createObjectURL(await resp.blob()),
      anchor = document.createElement('a')
    anchor.href = url
    anchor.download = 'ledger-transactions.csv'
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
  } catch (e) {
    exportError.value = e
  } finally {
    exporting.value = false
  }
}
</script>
<template>
  <main class="lg-page">
    <header class="lg-header">
      <div class="lg-title-line">
        <i class="lg-app-icon"><BookOpen :size="23" /></i>
        <div>
          <h1>{{ appName }}</h1>
          <p>{{ tenantName }}<span v-if="tenantName"> · </span>{{ t('subtitle') }}</p>
        </div>
      </div>
      <div class="lg-head-actions">
        <span v-if="!writable" class="lg-mode"><LockKeyhole :size="13" />{{ t('readOnly') }}</span
        ><button
          class="lg-button lg-export"
          :aria-label="t('export')"
          :title="t('export')"
          data-testid="ledger-export"
          :disabled="exporting"
          @click="exportCsv"
        >
          <Download :size="16" /><span>{{ t('export') }}</span></button
        ><button
          v-if="writable"
          class="lg-button lg-primary"
          data-testid="ledger-entry-new"
          @click="editEntry()"
        >
          <Plus :size="16" />{{ t('add') }}
        </button>
      </div>
    </header>
    <nav class="lg-tabs" :aria-label="t('nav')">
      <button
        v-for="key in pages"
        :key="key"
        :data-testid="'ledger-tab-' + key"
        :aria-current="tab === key ? 'page' : undefined"
        @click="goTab(key)"
      >
        <component :is="navIcons[key]" :size="16" />{{ t(key) }}
      </button>
    </nav>
    <div v-if="notice" role="status" class="lg-notice">
      <Check :size="16" />{{ t(notice)
      }}<button class="lg-icon-btn" :aria-label="t('close')" @click="notice = ''">
        <X :size="14" />
      </button>
    </div>
    <div v-if="error || exportError" role="alert" class="lg-error">
      <CircleAlert :size="15" />{{ problem(error || exportError)
      }}<button v-if="error" class="lg-link" @click="load()">{{ t('retry') }}</button
      ><button v-else class="lg-link" @click="exportCsv">{{ t('retry') }}</button>
    </div>
    <LedgerFilters
      v-if="tab !== 'dictionaries'"
      :value="filters"
      :dict="dict"
      :full="tab === 'entries'"
      @apply="applyFilter"
    />
    <p v-if="loading && !stats" class="lg-empty" role="status">{{ t('loading') }}</p>
    <template v-if="stats">
      <LedgerOverview
        v-if="tab === 'overview'"
        :stats="stats"
        :dict="dict"
        :recent="entries.items.slice(0, 5)"
        :writable="writable"
        @navigate="goTab"
        @new-account="editDict('accounts')"
      />
      <section
        v-if="tab === 'entries'"
        class="lg-panel"
        data-testid="ledger-entries"
        :aria-busy="loading"
      >
        <header class="lg-panel-head">
          <h2>
            {{ t('entries') }} <span class="lg-counter">{{ num(entries.total) }}</span>
          </h2>
          <button class="lg-icon-btn" :aria-label="t('refresh')" @click="load()">
            <RefreshCw :size="15" />
          </button>
        </header>
        <EntriesList
          :rows="entries.items"
          :dict="dict"
          :writable="writable"
          @edit="editEntry"
          @remove="requestDelete"
        />
        <footer class="lg-pagination">
          <span>{{ t('totalRows', { n: num(entries.total) }) }}</span>
          <div>
            <select
              v-model.number="pageSize"
              :aria-label="t('pageSize')"
              data-testid="ledger-page-size"
              @change="resizePage"
            >
              <option v-for="size in [10, 20, 50, 100]" :value="size" :key="size">
                {{ size }}
              </option></select
            ><button
              class="lg-icon-btn"
              :aria-label="t('prev')"
              :disabled="page <= 1"
              @click="goPage(page - 1)"
            >
              <ChevronLeft :size="16" /></button
            >{{ t('page', { page: num(page), max: num(totalPages) })
            }}<button
              class="lg-icon-btn"
              :aria-label="t('next')"
              :disabled="page >= totalPages"
              @click="goPage(page + 1)"
            >
              <ChevronRight :size="16" />
            </button>
          </div>
        </footer>
      </section>
      <section v-if="tab === 'projects'" class="lg-panel" data-testid="ledger-projects">
        <header class="lg-panel-head">
          <div>
            <h2>{{ t('projects') }}</h2>
            <p>{{ t('projectHint') }}</p>
          </div>
          <div class="lg-inline-actions">
            <select v-model="filterStatus" :aria-label="t('status')" class="lg-mini-select">
              <option value="all">{{ t('allStatuses') }}</option>
              <option value="active">{{ t('active') }}</option>
              <option value="archived">{{ t('archived') }}</option></select
            ><button
              v-if="writable"
              class="lg-button"
              data-testid="ledger-dict-new"
              @click="editDict('projects')"
            >
              <Plus :size="14" />{{ t('newProject') }}
            </button>
          </div>
        </header>
        <div v-if="projectRows.length" class="lg-projects">
          <article
            v-for="project in projectRows"
            :key="project.id"
            class="lg-project"
            :data-testid="'ledger-dict-row-' + project.id"
          >
            <header>
              <div>
                <FolderKanban :size="16" /><strong>{{ project.name }}</strong
                ><span v-if="project.archived" class="lg-state">{{ t('archived') }}</span>
              </div>
              <button
                v-if="writable"
                class="lg-icon-btn"
                data-testid="ledger-dict-edit"
                :aria-label="t('edit') + ' ' + project.name"
                @click="editDict('projects', project)"
              >
                <Pencil :size="14" />
              </button>
            </header>
            <div class="lg-project-metrics">
              <div>
                <span>{{ t('periodIncome') }}</span
                ><b>{{ money(project.income) }}</b>
              </div>
              <div>
                <span>{{ t('periodExpense') }}</span
                ><b>{{ money(project.expense) }}</b>
              </div>
              <div>
                <span>{{ t('periodNet') }}</span
                ><b>{{ money(project.net) }}</b>
              </div>
            </div>
            <div class="lg-budget-line">
              <span>{{
                project.budget == null
                  ? t('noBudget')
                  : t('spentOf', {
                      amount: money(project.lifetimeExpense),
                      budget: money(project.budget),
                    })
              }}</span
              ><strong v-if="project.lifetimeProgress != null"
                >{{ num(project.lifetimeProgress) }}%</strong
              >
            </div>
            <div
              v-if="project.budget != null"
              class="lg-track"
              :class="{ over: project.overBudget }"
            >
              <i
                :style="{
                  width:
                    (project.overBudget ? 100 : Math.min(100, project.lifetimeProgress ?? 0)) + '%',
                }"
              ></i>
            </div>
            <small v-if="project.overBudget" class="lg-over"
              ><CircleAlert :size="13" />{{ t('overBudget') }}</small
            >
          </article>
        </div>
        <div v-else-if="!ungrouped" class="lg-empty">
          <FolderKanban :size="24" />{{ t(dict.projects.length ? 'noProjectMatch' : 'noProjects') }}
        </div>
        <div v-if="ungrouped" class="lg-ungrouped">
          <b>{{ t('ungrouped') }}</b
          ><span>{{ t('income') }} {{ money(ungrouped.income) }}</span
          ><span>{{ t('expense') }} {{ money(ungrouped.expense) }}</span
          ><span>{{ t('net') }} {{ money(ungrouped.net) }}</span>
        </div>
      </section>
      <section v-if="tab === 'dictionaries'" class="lg-panel" data-testid="ledger-dictionaries">
        <header class="lg-panel-head">
          <div class="lg-segment">
            <button
              v-for="kind in ['accounts', 'categories'] as const"
              :key="kind"
              :data-testid="'ledger-dict-' + kind"
              :aria-pressed="dictionary === kind"
              @click="dictionary = kind"
            >
              {{ t(kind) }}
            </button>
          </div>
          <div class="lg-inline-actions">
            <select v-model="filterStatus" class="lg-mini-select" :aria-label="t('status')">
              <option value="all">{{ t('allStatuses') }}</option>
              <option value="active">{{ t('active') }}</option>
              <option value="archived">{{ t('archived') }}</option></select
            ><button
              v-if="writable"
              class="lg-button"
              data-testid="ledger-dict-new"
              @click="editDict(dictionary)"
            >
              <Plus :size="14" />{{ t(dictionary === 'accounts' ? 'newAccount' : 'newCategory') }}
            </button>
          </div>
        </header>
        <div v-if="dictionaries.length" class="lg-table-wrap">
          <table class="lg-table">
            <thead>
              <tr>
                <th>{{ t('name') }}</th>
                <th>{{ t(dictionary === 'accounts' ? 'opening' : 'groupType') }}</th>
                <th v-if="dictionary === 'accounts'">{{ t('balance') }}</th>
                <th>{{ t('status') }}</th>
                <th v-if="writable">{{ t('actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="item in dictionaries"
                :key="item.id"
                :data-testid="'ledger-dict-row-' + item.id"
              >
                <td :data-label="t('name')">
                  <b>{{ item.name }}</b>
                </td>
                <td v-if="'openingBalance' in item" :data-label="t('opening')">
                  {{ money(item.openingBalance) }}
                </td>
                <td v-else :data-label="t('groupType')">
                  <span class="lg-flow" :class="'lg-' + item.type"
                    ><ArrowDownLeft v-if="item.type === 'INCOME'" :size="13" /><ArrowUpRight
                      v-else
                      :size="13"
                    />{{ t(item.type) }}</span
                  >
                </td>
                <td v-if="'balance' in item" :data-label="t('balance')">
                  {{ money(item.balance) }}
                </td>
                <td :data-label="t('status')">
                  <span class="lg-state" :class="{ live: !item.archived }">{{
                    t(item.archived ? 'archived' : 'active')
                  }}</span>
                </td>
                <td v-if="writable" :data-label="t('actions')">
                  <button
                    class="lg-link"
                    data-testid="ledger-dict-edit"
                    @click="editDict(dictionary, item)"
                  >
                    <Pencil :size="14" />{{ t('edit') }}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="lg-empty"><Inbox :size="23" />{{ t('emptyDirectory') }}</div>
      </section>
    </template>
    <EntryEditor
      v-if="entryTarget && writable"
      :base="base"
      :dict="dict"
      :existing="entryTarget.row"
      @close="entryTarget = undefined"
      @saved="entrySaved"
      @new-account="editDict('accounts')"
    />
    <DictionaryEditor
      v-if="dictTarget && writable"
      :base="base"
      :kind="dictTarget.kind"
      :existing="dictTarget.row"
      @close="dictTarget = undefined"
      @saved="dictSaved"
    />
    <ElDialog
      v-if="deleteTarget && writable"
      :model-value="true"
      append-to-body
      align-center
      class="lg-dialog"
      :title="t('deleteEntry')"
      :close-on-click-modal="false"
      :before-close="
        () => {
          if (!deletePending) deleteTarget = undefined
        }
      "
      ><p>
        {{
          t('deleteInfo', {
            date: date(deleteTarget.date),
            type: t(deleteTarget.type),
            amount: money(deleteTarget.amount),
          })
        }}
      </p>
      <p v-if="deleteError" role="alert" class="lg-error">{{ problem(deleteError) }}</p>
      <template #footer
        ><div class="lg-dialog-foot">
          <button class="lg-button" :disabled="deletePending" @click="deleteTarget = undefined">
            {{ t('cancel') }}</button
          ><button
            class="lg-button lg-danger"
            data-testid="ledger-delete-confirm"
            :disabled="deletePending"
            @click="removeEntry"
          >
            {{ t('delete') }}
          </button>
        </div></template
      ></ElDialog
    >
  </main>
</template>
