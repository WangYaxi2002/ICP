<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { BarChart3, ChartNoAxesCombined } from 'lucide-vue-next'
import { useLedgerLocale, type Stats } from './model'

const props = defineProps<{ stats: Stats }>()
const { t, money, date, month, locale } = useLedgerLocale()
const daily = computed(() => props.stats.days !== undefined)
const compactDay = computed(
  () => new Intl.DateTimeFormat(locale.value, { month: 'numeric', day: 'numeric' }),
)
const periods = computed(
  () =>
    props.stats.days?.map((d) => ({
      ...d,
      key: d.date,
      label: date(d.date),
      tick: compactDay.value.format(new Date(d.date + 'T12:00:00')),
    })) ??
    props.stats.months.map((m) => ({
      ...m,
      key: m.month,
      label: month(m.month),
      tick: month(m.month),
    })),
)
const peak = computed(() => periods.value.reduce((max, p) => Math.max(max, p.income, p.expense), 0))
const axisNumber = computed(() => new Intl.NumberFormat(locale.value, { maximumFractionDigits: 3 }))
const selectedKey = ref('')
watch(
  () => props.stats,
  () => {
    const lastActive = periods.value.filter((p) => p.income || p.expense).at(-1)
    selectedKey.value = lastActive?.key ?? ''
  },
  { immediate: true },
)
const selected = computed(() => periods.value.find((p) => p.key === selectedKey.value))
const dayTicks = computed(() => {
  const last = periods.value.length - 1
  const intervals = Math.min(last, 4)
  return new Set(
    Array.from({ length: intervals + 1 }, (_, i) => Math.round((i * last) / (intervals || 1))),
  )
})
</script>

<template>
  <section class="lg-panel" data-testid="ledger-trend" :data-interval="daily ? 'day' : 'month'">
    <header class="lg-panel-head">
      <h2>
        <BarChart3 :size="17" />{{ t('trend')
        }}<small class="lg-trend-interval">{{ t(daily ? 'daily' : 'monthly') }}</small>
      </h2>
      <div class="lg-key">
        <span><i class="in" />{{ t('income') }}</span
        ><span><i class="out" />{{ t('expense') }}</span>
      </div>
    </header>
    <template v-if="peak">
      <div class="lg-trend">
        <div class="lg-chart-axis" aria-hidden="true">
          <span>{{ axisNumber.format(peak) }}</span
          ><span>{{ axisNumber.format(peak / 2) }}</span
          ><span>0</span>
        </div>
        <div class="lg-chart-scroll" aria-hidden="true">
          <div
            class="lg-month-groups"
            :class="{ 'lg-daily-groups': daily }"
            :style="daily ? undefined : { minWidth: periods.length * 56 + 'px' }"
          >
            <div
              v-for="(item, index) in periods"
              :key="item.key"
              class="lg-month"
              :class="{ 'lg-current-period': selectedKey === item.key }"
              @click="selectedKey = item.key"
            >
              <div class="lg-bars">
                <i class="in" :style="{ height: (item.income / peak) * 100 + '%' }" />
                <i class="out" :style="{ height: (item.expense / peak) * 100 + '%' }" />
              </div>
              <small v-if="!daily || dayTicks.has(index)">{{ item.tick }}</small>
            </div>
          </div>
        </div>
      </div>
      <div v-if="selected" class="lg-trend-selection">
        <select
          class="lg-mini-select"
          v-model="selectedKey"
          :aria-label="t(daily ? 'date' : 'monthly')"
        >
          <option v-for="item in periods" :key="item.key" :value="item.key">
            {{ item.label }}
          </option>
        </select>
        <output aria-live="polite"
          ><span
            >{{ t('income') }} <b>{{ money(selected.income) }}</b></span
          ><span
            >{{ t('expense') }} <b>{{ money(selected.expense) }}</b></span
          ></output
        >
      </div>
      <details class="lg-chart-data">
        <summary>{{ t(daily ? 'showDailyTable' : 'showTrendTable') }}</summary>
        <div class="lg-table-wrap">
          <table class="lg-table">
            <thead>
              <tr>
                <th>{{ t(daily ? 'date' : 'monthly') }}</th>
                <th>{{ t('income') }}</th>
                <th>{{ t('expense') }}</th>
                <th>{{ t('net') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in periods" :key="item.key">
                <td>{{ item.label }}</td>
                <td>{{ money(item.income) }}</td>
                <td>{{ money(item.expense) }}</td>
                <td>{{ money(item.net) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </details>
    </template>
    <div v-else class="lg-empty lg-chart-placeholder">
      <ChartNoAxesCombined :size="29" />
      <p>{{ t('monthlyEmpty') }}</p>
    </div>
  </section>
</template>
