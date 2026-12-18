<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ChartNoAxesCombined } from 'lucide-vue-next'
import { useWeightLocale, type Entry, type Period } from './model'
const props = defineProps<{ entries: Entry[]; today: string; range: Period; total: number }>()
const { t, date, number } = useWeightLocale()
const ordered = computed(() => [...props.entries].reverse())
const selected = ref(-1)
watch(
  () => props.entries,
  () => {
    selected.value = -1
  },
)
const ordinal = (d: string) => Date.parse(d + 'T00:00:00Z') / 86400000
const xBounds = computed(() => {
  const end = ordinal(props.today)
  if (props.range === 'all' && ordered.value.length) {
    return [
      ordinal(ordered.value[0].date),
      Math.max(ordinal(ordered.value[0].date) + 1, ordinal(ordered.value.at(-1)!.date)),
    ]
  }
  return [end - (Number(props.range) || 30) + 1, end]
})
const yBounds = computed(() => {
  if (!ordered.value.length) return [0, 1]
  let low = ordered.value[0].kg,
    high = low
  for (const entry of ordered.value) {
    low = Math.min(low, entry.kg)
    high = Math.max(high, entry.kg)
  }
  const step = Math.max(0.5, Math.ceil(((high - low) / 4) * 2) / 2)
  const bottom = Math.floor((low - 0.05) / step) * step
  return [bottom, Math.max(bottom + step * 4, Math.ceil((high + 0.05) / step) * step)]
})
const width = 640,
  height = 172
const points = computed(() =>
  ordered.value.map((e) => ({
    x: ((ordinal(e.date) - xBounds.value[0]) / (xBounds.value[1] - xBounds.value[0])) * width,
    y: height - ((e.kg - yBounds.value[0]) / (yBounds.value[1] - yBounds.value[0])) * height,
  })),
)
const line = computed(() =>
  points.value.map((p, i) => (i ? 'L' : 'M') + p.x.toFixed(2) + ',' + p.y.toFixed(2)).join(' '),
)
const fill = computed(
  () =>
    line.value +
    ' L' +
    points.value.at(-1)?.x +
    ',' +
    height +
    ' L' +
    points.value[0]?.x +
    ',' +
    height +
    ' Z',
)
const highlight = computed(() => (selected.value < 0 ? ordered.value.length - 1 : selected.value))
const active = computed(() => ordered.value[highlight.value])
function selectPoint(event: PointerEvent) {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const localX = ((event.clientX - rect.left) / rect.width) * width
  const samples = points.value
  let low = 0,
    high = samples.length - 1
  while (low < high) {
    const middle = Math.floor((low + high) / 2)
    if (samples[middle].x < localX) low = middle + 1
    else high = middle
  }
  selected.value =
    low > 0 && Math.abs(localX - samples[low - 1].x) <= Math.abs(samples[low].x - localX)
      ? low - 1
      : low
}
function dayAt(fraction: number) {
  const ord = xBounds.value[0] + Math.round(fraction * (xBounds.value[1] - xBounds.value[0]))
  return date(new Date(ord * 86400000).toISOString().slice(0, 10))
}
</script>
<template>
  <div v-if="ordered.length" class="wt-chart">
    <div class="wt-chart-reading" v-if="active">
      <span class="wt-dot"></span>{{ date(active.date) }}
      <strong>{{ number(active.kg) }} kg</strong>
    </div>
    <div class="wt-chart-layout">
      <div class="wt-y-axis">
        <span v-for="n in [4, 3, 2, 1, 0]" :key="n" :style="{ top: (4 - n) * 25 + '%' }">{{
          number(yBounds[0] + ((yBounds[1] - yBounds[0]) * n) / 4)
        }}</span>
      </div>
      <div
        class="wt-plot"
        tabindex="0"
        role="slider"
        :aria-label="t('trend')"
        :aria-valuemin="1"
        :aria-valuemax="ordered.length"
        :aria-valuenow="highlight + 1"
        :aria-valuetext="t('tooltip', { day: date(active.date, true), value: number(active.kg) })"
        @keydown.home.prevent="selected = 0"
        @keydown.end.prevent="selected = ordered.length - 1"
        @pointermove="selectPoint"
        @pointerdown="selectPoint"
        @keydown.left.prevent="selected = Math.max(0, highlight - 1)"
        @keydown.right.prevent="selected = Math.min(ordered.length - 1, highlight + 1)"
      >
        <svg
          :viewBox="'0 0 ' + width + ' ' + height"
          preserveAspectRatio="none"
          :aria-label="active && t('tooltip', { day: date(active.date), value: number(active.kg) })"
          role="img"
        >
          <defs>
            <linearGradient id="wt-trend-fill" x1="0" x2="0" y1="0" y2="1">
              <stop offset="0%" stop-color="var(--wt-accent)" stop-opacity=".22" />
              <stop offset="100%" stop-color="var(--wt-accent)" stop-opacity=".025" />
            </linearGradient>
          </defs>
          <line
            v-for="n in [0, 1, 2, 3, 4]"
            :key="n"
            x1="0"
            :x2="width"
            :y1="(height * n) / 4"
            :y2="(height * n) / 4"
            stroke="#e2e5ef"
            stroke-dasharray="3 5"
            vector-effect="non-scaling-stroke"
          />
          <path v-if="points.length > 1" :d="fill" fill="url(#wt-trend-fill)" />
          <path
            :d="line"
            stroke="var(--wt-accent)"
            stroke-linejoin="round"
            stroke-linecap="round"
            stroke-width="2.6"
            fill="none"
            vector-effect="non-scaling-stroke"
          />
          <line
            :x1="points[highlight].x"
            :x2="points[highlight].x"
            :y1="points[highlight].y"
            :y2="height"
            stroke="#8990cd"
            stroke-dasharray="4 4"
            vector-effect="non-scaling-stroke"
          />
        </svg>
        <template v-if="points.length <= 30">
          <span
            v-for="(point, i) in points"
            :key="ordered[i].date"
            aria-hidden="true"
            class="wt-sample-point"
            :style="{ left: (point.x / width) * 100 + '%', top: (point.y / height) * 100 + '%' }"
          ></span>
        </template>
        <span
          class="wt-chart-point"
          :style="{
            left: (points[highlight].x / width) * 100 + '%',
            top: (points[highlight].y / height) * 100 + '%',
          }"
        ></span>
      </div>
    </div>
    <div class="wt-x-axis">
      <span v-for="n in [0, 0.5, 1]" :key="n">{{ dayAt(n) }}</span>
    </div>
  </div>
  <div v-else class="wt-chart-empty">
    <ChartNoAxesCombined :size="29" /><strong>{{ t(total ? 'periodEmpty' : 'emptyChart') }}</strong>
    <p>{{ t(total ? 'rangeHint' : 'firstHint') }}</p>
  </div>
</template>
