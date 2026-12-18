<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { CalendarDays, ChartNoAxesCombined, ChevronDown } from 'lucide-vue-next'
import { money, type Stats } from './model'

const props = defineProps<{ stats: Stats; lang: string }>()
const tr = (cn: string, en: string) => (props.lang.startsWith('zh') ? cn : en)
const daily = computed(() => props.stats.days !== undefined)
const series = computed(
  () =>
    props.stats.days?.map((row) => ({ ...row, key: row.date })) ??
    props.stats.months.map((row) => ({ ...row, key: row.month })),
)
const selectedKey = ref('')
watch(
  series,
  (rows) => {
    const active = rows.filter((row) => row.income > 0 || row.expense > 0)
    const lastActive = active[active.length - 1]
    selectedKey.value = lastActive?.key ?? rows[rows.length - 1]?.key ?? ''
  },
  { immediate: true },
)
const selectedIndex = computed(() => series.value.findIndex((row) => row.key === selectedKey.value))
const selected = computed(() => series.value[selectedIndex.value])
const hasFlow = computed(() => series.value.some((row) => row.income > 0 || row.expense > 0))
const shown = computed(() => {
  if (daily.value || series.value.length <= 12) return series.value
  const start = Math.max(0, Math.floor(selectedIndex.value / 12)) * 12
  return series.value.slice(start, start + 12)
})
const peak = computed(() =>
  Math.max(0, ...shown.value.map((row) => Math.max(row.income, row.expense))),
)
const axisNumber = computed(
  () => new Intl.NumberFormat(props.lang, { notation: 'compact', maximumFractionDigits: 2 }),
)
const dateLabels = computed(
  () =>
    new Intl.DateTimeFormat(
      props.lang,
      daily.value
        ? { month: 'short', day: 'numeric', year: 'numeric' }
        : { month: 'short', year: 'numeric' },
    ),
)
const tickLabels = computed(
  () =>
    new Intl.DateTimeFormat(
      props.lang,
      daily.value ? { month: 'numeric', day: 'numeric' } : { month: 'short', year: '2-digit' },
    ),
)
const asDate = (key: string) => new Date((daily.value ? key : key + '-01') + 'T12:00:00')
const choices = computed(() => series.value.map((row) => dateLabels.value.format(asDate(row.key))))
const ticks = computed(() => {
  const last = shown.value.length - 1
  const count = Math.min(shown.value.length, daily.value ? 4 : 3)
  return Array.from({ length: count }, (_, i) => {
    const index = Math.round((i * last) / Math.max(1, count - 1))
    return {
      key: shown.value[index].key,
      label: tickLabels.value.format(asDate(shown.value[index].key)),
    }
  })
})
function choose(event: { detail: { value: number | string } }) {
  const period = series.value[Number(event.detail.value)]
  if (period) selectedKey.value = period.key
}
function height(value: number) {
  return value > 0 && peak.value ? Math.max(1.4, (100 * value) / peak.value) + '%' : '0'
}
</script>

<template>
  <view
    class="trend-panel"
    data-testid="mobile-ledger-trend"
    :data-interval="daily ? 'day' : 'month'"
  >
    <view class="trend-head">
      <text class="heading">{{ tr('收支趋势', 'Cash flow') }}</text>
      <view class="legend">
        <view class="legend-item"><text class="dot in" />{{ tr('收入', 'Income') }}</view>
        <view class="legend-item"><text class="dot out" />{{ tr('支出', 'Expenses') }}</view>
      </view>
    </view>
    <template v-if="hasFlow && selected">
      <view class="plot">
        <view class="y-axis" aria-hidden="true"
          ><text>{{ axisNumber.format(peak) }}</text
          ><text>{{ axisNumber.format(peak / 2) }}</text
          ><text>0</text></view
        >
        <view class="plot-content">
          <view class="bars" aria-hidden="true">
            <view
              v-for="row in shown"
              :key="row.key"
              class="group"
              :class="{ chosen: selectedKey === row.key }"
              @click="selectedKey = row.key"
            >
              <view class="bar in" :style="{ height: height(row.income) }" />
              <view class="bar out" :style="{ height: height(row.expense) }" />
            </view>
          </view>
          <view class="x-axis" aria-hidden="true"
            ><text v-for="tick in ticks" :key="tick.key">{{ tick.label }}</text></view
          >
        </view>
      </view>
      <view class="selection">
        <picker
          class="picker"
          :range="choices"
          :value="selectedIndex"
          data-testid="mobile-ledger-trend-picker"
          :aria-label="tr('选择统计日期', 'Choose a period')"
          @change="choose"
        >
          <view class="picker-face"
            ><CalendarDays :size="15" /><text>{{ choices[selectedIndex] }}</text
            ><ChevronDown :size="13"
          /></view>
        </picker>
        <view class="details" aria-live="polite">
          <view
            ><text class="metric-label">{{ tr('收入', 'Income') }}</text
            ><text class="metric in-text">{{ money(selected.income, lang) }}</text></view
          >
          <view
            ><text class="metric-label">{{ tr('支出', 'Expenses') }}</text
            ><text class="metric out-text">{{ money(selected.expense, lang) }}</text></view
          >
        </view>
      </view>
    </template>
    <view v-else class="empty"
      ><ChartNoAxesCombined :size="23" :stroke-width="1.5" /><text>{{
        tr('所选期间暂无收支', 'No income or expenses in this period')
      }}</text></view
    >
  </view>
</template>

<style scoped>
.trend-panel {
  min-width: 0;
  padding: 17px 16px 14px;
  border: 1px solid #e3e7f0;
  border-radius: 20px;
  background: #fff;
  box-sizing: border-box;
  overflow: hidden;
}
.trend-head,
.legend,
.legend-item,
.selection,
.picker-face {
  display: flex;
  align-items: center;
}
.trend-head,
.selection {
  justify-content: space-between;
  gap: 9px;
}
.heading {
  color: #17233b;
  font-weight: 700;
  letter-spacing: -0.025em;
  font-size: 16px;
}
.legend {
  gap: 10px;
  color: #5d6a81;
  font-size: 11px;
}
.legend-item {
  gap: 4px;
}
.dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 2px;
}
.in {
  background: #4c9a89;
}
.out {
  background: #ce8a6d;
}
.plot {
  display: grid;
  grid-template-columns: minmax(18px, max-content) minmax(0, 1fr);
  gap: 7px;
  margin-top: 20px;
}
.plot-content {
  min-width: 0;
}
.y-axis {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  align-items: flex-end;
  height: 94px;
  font-size: 10px;
  color: #68758b;
  line-height: 1;
}
.bars {
  display: flex;
  align-items: stretch;
  gap: 1px;
  height: 94px;
  background: linear-gradient(
    to bottom,
    #e8ecf2 1px,
    transparent 1px,
    transparent calc(50% - 0.5px),
    #edf0f5 calc(50% - 0.5px),
    #edf0f5 calc(50% + 0.5px),
    transparent calc(50% + 0.5px),
    transparent calc(100% - 1px),
    #dce2ed calc(100% - 1px)
  );
}
.group {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  flex: 1;
  gap: 1px;
  min-width: 0;
  border-radius: 3px 3px 0 0;
  cursor: pointer;
}
.group.chosen {
  background: rgba(82, 89, 176, 0.07);
  box-shadow: inset 0 -2px #5c60b4;
}
.bar {
  flex: 0 1 32%;
  min-width: 1px;
  max-width: 13px;
  border-radius: 2px 2px 0 0;
  pointer-events: none;
}
.x-axis {
  display: flex;
  gap: 4px;
  justify-content: space-between;
  color: #68758b;
  font-size: 10px;
  margin-top: 6px;
  white-space: nowrap;
}
.x-axis > :only-child {
  margin-inline: auto;
}
.selection {
  flex-wrap: wrap;
  padding-top: 11px;
  border-top: 1px solid #ecf0f6;
  margin-top: 13px;
}
.picker {
  display: inline-block;
  max-width: 100%;
}
.picker-face {
  gap: 5px;
  min-height: 33px;
  padding: 0px 8px;
  box-sizing: border-box;
  border-radius: 8px;
  background: #f1f2fa;
  color: #515695;
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
}
.details {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 13px;
}
.metric-label,
.metric {
  display: block;
}
.metric-label {
  font-size: 10px;
  color: #647187;
}
.metric {
  font-size: 12px;
  font-weight: 650;
  overflow-wrap: anywhere;
  margin-top: 2px;
}
.in-text {
  color: #287467;
}
.out-text {
  color: #a55638;
}
.empty {
  display: grid;
  justify-items: center;
  gap: 9px;
  padding: 29px 4px 19px;
  color: #647187;
  font-size: 12px;
}
</style>
