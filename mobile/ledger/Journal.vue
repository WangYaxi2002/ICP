<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  ArrowDownLeft,
  ArrowLeftRight,
  ArrowUpRight,
  ChevronLeft,
  ChevronRight,
  Download,
  ListFilter,
  PencilLine,
  Search,
  X,
} from 'lucide-vue-next'
import { locale, tr } from '../shared/i18n'
import { money, type Entry, type Page } from './model'

const props = defineProps<{
  page: Page
  writable: boolean
  busy: boolean
  exporting: boolean
  keyword: string
}>()
const emit = defineEmits<{
  edit: [row: Entry]
  page: [value: number]
  export: []
  search: [keyword: string]
}>()
const search = ref(props.keyword)
const expanded = ref('')
watch(
  () => props.keyword,
  (value) => {
    search.value = value
  },
)
watch(
  () => props.page,
  () => {
    expanded.value = ''
  },
)
const groups = computed(() => {
  const rows: { date: string; entries: Entry[] }[] = []
  for (const entry of props.page.items) {
    let current = rows[rows.length - 1]
    if (!current || current.date !== entry.date) {
      current = { date: entry.date, entries: [] }
      rows.push(current)
    }
    current.entries.push(entry)
  }
  return rows
})
const pages = computed(() => Math.max(1, Math.ceil(props.page.total / props.page.pageSize)))
const flow = (row: Entry) =>
  row.type === 'EXPENSE'
    ? tr('支出', 'Expense')
    : row.type === 'INCOME'
      ? tr('收入', 'Income')
      : tr('转账', 'Transfer')
function dayLabel(value: string) {
  return new Intl.DateTimeFormat(locale.value, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    weekday: 'short',
  }).format(new Date(value + 'T12:00:00'))
}
function submit() {
  emit('search', search.value.trim())
}
function clearSearch() {
  search.value = ''
  submit()
}
</script>
<template>
  <view class="ml-journal">
    <view class="ml-search"
      ><Search :size="18" /><input
        v-model="search"
        data-testid="mobile-ledger-search"
        confirm-type="search"
        :placeholder="tr('搜索流水备注', 'Search transaction notes')"
        maxlength="500"
        @confirm="submit"
      />
      <button
        v-if="search"
        class="ml-icon"
        :aria-label="tr('清空搜索', 'Clear search')"
        @click="clearSearch"
      >
        <X :size="15" />
      </button>
      <button class="ml-search-go" @click="submit">{{ tr('搜索', 'Search') }}</button>
    </view>
    <view class="ml-section-head"
      ><view class="ml-title-count"
        ><text class="ml-h2">{{ tr('流水明细', 'Transactions') }}</text
        ><text class="ml-count">{{ page.total }}</text></view
      >
      <button
        class="ml-plain"
        :disabled="exporting"
        data-testid="mobile-ledger-export"
        @click="emit('export')"
      >
        <Download :size="16" />{{ tr('导出 CSV', 'Export CSV') }}
      </button>
    </view>
    <view v-if="!page.items.length" class="ml-card ml-empty"
      ><ListFilter :size="27" /><text>{{
        tr('当前筛选下没有流水', 'No transactions match these filters')
      }}</text></view
    >
    <view v-for="group in groups" :key="group.date" class="ml-day">
      <text class="ml-date-label">{{ dayLabel(group.date) }}</text>
      <view class="ml-card ml-entry-list">
        <view v-for="row in group.entries" :key="row.id" class="ml-entry">
          <button
            class="ml-row"
            :data-testid="'mobile-ledger-entry-' + row.id"
            :aria-expanded="expanded === row.id"
            @click="expanded = expanded === row.id ? '' : row.id"
          >
            <view class="ml-row-symbol" :class="row.type"
              ><component
                :is="
                  row.type === 'INCOME'
                    ? ArrowDownLeft
                    : row.type === 'EXPENSE'
                      ? ArrowUpRight
                      : ArrowLeftRight
                "
                :size="19"
            /></view>
            <view class="ml-row-copy"
              ><text class="ml-row-title">{{ row.note || row.categoryName || flow(row) }}</text
              ><text class="ml-row-desc"
                >{{ row.accountName }}{{ row.toAccountName ? ' → ' + row.toAccountName : '' }}</text
              ></view
            >
            <view class="ml-amount" :class="row.type"
              >{{ row.type === 'EXPENSE' ? '−' : row.type === 'INCOME' ? '+' : ''
              }}{{ money(row.amount, locale) }}</view
            >
          </button>
          <view v-if="expanded === row.id" class="ml-row-details">
            <view
              ><text>{{ tr('类型', 'Type') }}</text
              ><strong>{{ flow(row) }}</strong></view
            >
            <view v-if="row.type !== 'TRANSFER'"
              ><text>{{ tr('分类', 'Category') }}</text
              ><strong>{{ row.categoryName || tr('未分类', 'Uncategorized') }}</strong></view
            >
            <view
              ><text>{{ tr('项目', 'Project') }}</text
              ><strong>{{ row.projectName || tr('未分组', 'Ungrouped') }}</strong></view
            >
            <view v-if="row.note"
              ><text>{{ tr('备注', 'Note') }}</text
              ><strong>{{ row.note }}</strong></view
            >
            <button
              v-if="writable"
              class="ml-plain"
              data-testid="mobile-ledger-entry-edit"
              @click="emit('edit', row)"
            >
              <PencilLine :size="15" />{{ tr('编辑流水', 'Edit transaction') }}
            </button>
          </view>
        </view>
      </view>
    </view>
    <view v-if="pages > 1" class="ml-paging">
      <button
        class="ml-secondary"
        :disabled="busy || page.page <= 1"
        :aria-label="tr('上一页', 'Previous page')"
        @click="emit('page', page.page - 1)"
      >
        <ChevronLeft :size="17" />
      </button>
      <text>{{ page.page }} / {{ pages }}</text>
      <button
        class="ml-secondary"
        :disabled="busy || page.page >= pages"
        :aria-label="tr('下一页', 'Next page')"
        @click="emit('page', page.page + 1)"
      >
        <ChevronRight :size="17" />
      </button>
    </view>
  </view>
</template>
