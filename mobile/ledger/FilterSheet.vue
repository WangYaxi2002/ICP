<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ChevronDown, X } from 'lucide-vue-next'
import { tr } from '../shared/i18n'
import { blankFilters, dates, type Dictionary, type Filters, type Period } from './model'

const props = defineProps<{ filters: Filters; period: Period; dict: Dictionary }>()
const emit = defineEmits<{ close: []; apply: [filters: Filters, period: Period] }>()
const draft = reactive({ ...props.filters })
const period = ref<Period>(props.period)
const all = computed(() => ({ id: '', name: tr('全部', 'All') }))
const choices = computed(() => ({
  type: [
    all.value,
    { id: 'EXPENSE', name: tr('支出', 'Expense') },
    { id: 'INCOME', name: tr('收入', 'Income') },
    { id: 'TRANSFER', name: tr('转账', 'Transfer') },
  ],
  accountId: [all.value, ...props.dict.accounts],
  categoryId: [all.value, ...props.dict.categories.filter((c) => !draft.type || draft.type === c.type)],
  projectId: [all.value, { id: 'none', name: tr('未分组', 'Ungrouped') }, ...props.dict.projects],
}))
type SelectKey = keyof typeof choices.value
const fields = computed<{ key: SelectKey; label: string }[]>(() => [
  { key: 'type', label: tr('流水类型', 'Type') },
  { key: 'accountId', label: tr('账户', 'Account') },
  { key: 'categoryId', label: tr('分类', 'Category') },
  { key: 'projectId', label: tr('项目', 'Project') },
])
const ranges = computed<{ key: Period; label: string }[]>(() => [
  { key: 'month', label: tr('本月', 'This month') },
  { key: 'previous', label: tr('上月', 'Last month') },
  { key: 'year', label: tr('今年', 'This year') },
  { key: 'all', label: tr('全部', 'All time') },
  { key: 'custom', label: tr('自定义', 'Custom') },
])
const invalidDate = computed(() => Boolean(draft.from && draft.to && draft.from > draft.to))
function setRange(next: Period) {
  period.value = next
  if (next !== 'custom') Object.assign(draft, dates(next))
}
function setSelect(key: SelectKey, index: number) {
  draft[key] = choices.value[key][index]?.id ?? ''
  if (key === 'type' && !choices.value.categoryId.some((x) => x.id === draft.categoryId))
    draft.categoryId = ''
}
const dateKeys = ['from', 'to'] as const
function reset() {
  Object.assign(draft, blankFilters())
  period.value = 'all'
}
</script>
<template>
  <view class="ml-overlay" @click.self="emit('close')">
    <view
      class="ml-sheet"
      role="dialog"
      aria-modal="true"
      :aria-label="tr('筛选流水', 'Filter transactions')"
    >
      <view class="ml-grip"></view>
      <view class="ml-sheet-head"
        ><text class="ml-h2">{{ tr('筛选条件', 'Filters') }}</text>
        <button class="ml-icon" :aria-label="tr('关闭', 'Close')" @click="emit('close')">
          <X :size="20" />
        </button>
      </view>
      <view class="ml-sheet-body">
        <text class="ml-label">{{ tr('日期区间', 'Date range') }}</text>
        <view class="ml-chips"
          ><button
            v-for="r in ranges"
            :key="r.key"
            class="ml-chip"
            :class="{ selected: period === r.key }"
            @click="setRange(r.key)"
          >
            {{ r.label }}
          </button></view
        >
        <view v-if="period === 'custom'" class="ml-duo">
          <view v-for="k in dateKeys" :key="k">
            <text class="ml-field-label">{{
              k === 'from' ? tr('开始日期', 'From') : tr('结束日期', 'To')
            }}</text>
            <picker mode="date" :value="draft[k]" @change="draft[k] = $event.detail.value"
              ><view class="ml-control"
                >{{ draft[k] || tr('请选择', 'Choose') }} <ChevronDown :size="14" /></view
            ></picker>
            <button v-if="draft[k]" class="ml-text-btn" @click="draft[k] = ''">
              {{ tr('清除', 'Clear') }}
            </button>
          </view>
        </view>
        <view class="ml-duo">
          <view v-for="field in fields" :key="field.key">
            <text class="ml-field-label">{{ field.label }}</text>
            <picker
              mode="selector"
              :range="choices[field.key]"
              range-key="name"
              :value="
                Math.max(
                  0,
                  choices[field.key].findIndex((x) => x.id === draft[field.key]),
                )
              "
              @change="setSelect(field.key, Number($event.detail.value))"
            >
              <view class="ml-control"
                ><text>{{
                  choices[field.key].find((x) => x.id === draft[field.key])?.name || all.name
                }}</text
                ><ChevronDown :size="14"
              /></view>
            </picker>
          </view>
        </view>
        <text class="ml-field-label">{{ tr('备注关键词', 'Note contains') }}</text>
        <input
          v-model="draft.q"
          class="ml-input"
          :placeholder="tr('搜索流水备注', 'Search transaction notes')"
          maxlength="500"
        />
        <text v-if="invalidDate" class="ml-error" role="alert">{{
          tr('开始日期不能晚于结束日期。', 'The end date must be on or after the start date.')
        }}</text>
      </view>
      <view class="ml-sheet-footer"
        ><button class="ml-secondary" @click="reset">{{ tr('重置', 'Reset') }}</button>
        <button
          class="ml-primary"
          :disabled="invalidDate"
          data-testid="mobile-ledger-filter-apply"
          @click="emit('apply', { ...draft }, period)"
        >
          {{ tr('应用筛选', 'Apply filters') }}
        </button>
      </view>
    </view>
  </view>
</template>
