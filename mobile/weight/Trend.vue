<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Activity, ChevronLeft, ChevronRight } from 'lucide-vue-next'
import { dateLabel, display, t, type Entry } from './model'

const props = defineProps<{ entries: Entry[]; compact?: boolean }>()
const ascending = computed(() => props.entries.slice().reverse())
const position = ref(0)
watch(
  ascending,
  (list) => {
    position.value = Math.max(0, list.length - 1)
  },
  { immediate: true },
)
const selected = computed(() => ascending.value[position.value])
const bounds = computed(() => {
  let min = Infinity,
    max = -Infinity
  for (const e of ascending.value) {
    min = Math.min(min, e.kg)
    max = Math.max(max, e.kg)
  }
  if (!Number.isFinite(min)) return { low: 0, high: 1 }
  const pad = Math.max(0.25, (max - min) * 0.14)
  return { low: min - pad, high: max + pad }
})
const origin = 42,
  right = 332,
  top = 12,
  bottom = 120
const plot = computed(() => {
  const list = ascending.value
  if (!list.length) return []
  const first = Date.parse(list[0].date),
    span = Date.parse(list[list.length - 1].date) - first
  return list.map((e) => ({
    x: span
      ? origin + ((Date.parse(e.date) - first) / span) * (right - origin)
      : (origin + right) / 2,
    y:
      bottom -
      ((e.kg - bounds.value.low) / (bounds.value.high - bounds.value.low)) * (bottom - top),
  }))
})
const line = computed(() => {
  // Retain extremes in each horizontal pixel on very long histories.
  const points = plot.value
  if (points.length <= 600) return points
  const out = [points[0]]
  let i = 1
  while (i < points.length - 1) {
    const start = i,
      pixel = Math.floor(points[i].x)
    let low = i,
      high = i
    while (i < points.length - 1 && Math.floor(points[i].x) === pixel) {
      if (points[i].y < points[low].y) low = i
      if (points[i].y > points[high].y) high = i
      i++
    }
    const indexes = [...new Set([start, low, high, i - 1])].sort((a, b) => a - b)
    for (const n of indexes) out.push(points[n])
  }
  out.push(points[points.length - 1])
  return out
})
const path = computed(() =>
  line.value.map((p, i) => (i ? 'L' : 'M') + p.x.toFixed(2) + ' ' + p.y.toFixed(2)).join(' '),
)
const area = computed(() =>
  line.value.length > 1
    ? path.value +
      ' L' +
      line.value[line.value.length - 1].x +
      ' ' +
      bottom +
      ' L' +
      line.value[0].x +
      ' ' +
      bottom +
      ' Z'
    : '',
)
const active = computed(() => plot.value[position.value])
function pick(event: PointerEvent) {
  const node = event.currentTarget as SVGSVGElement,
    rect = node.getBoundingClientRect()
  const x = ((event.clientX - rect.left) / rect.width) * 344,
    points = plot.value
  if (!points.length) return
  let l = 0,
    r = points.length - 1
  while (l < r) {
    const mid = Math.floor((l + r) / 2)
    if (points[mid].x < x) l = mid + 1
    else r = mid
  }
  position.value = l > 0 && x - points[l - 1].x < points[l].x - x ? l - 1 : l
}
function step(n: number) {
  position.value = Math.max(0, Math.min(position.value + n, plot.value.length - 1))
}
const ticks = computed(() => [
  bounds.value.high,
  (bounds.value.high + bounds.value.low) / 2,
  bounds.value.low,
])
</script>
<template>
  <view v-if="!selected" class="wm-empty wm-chart-empty"
    ><Activity :size="28" /><text>{{ t('periodEmpty') }}</text
    ><text class="wm-sub">{{ t('rangeHint') }}</text></view
  >
  <view v-else class="wm-chart-block">
    <view v-if="!compact" class="wm-chart-focus">
      <view
        ><text class="wm-chart-dot" /><text>{{ dateLabel(selected.date, true) }}</text
        ><text class="wm-chart-value">{{ display(selected.kg) }} kg</text></view
      >
      <view class="wm-chart-arrows"
        ><button :aria-label="t('prevPoint')" :disabled="position === 0" @click="step(-1)">
          <ChevronLeft :size="17" /></button
        ><button
          :aria-label="t('nextPoint')"
          :disabled="position === ascending.length - 1"
          @click="step(1)"
        >
          <ChevronRight :size="17" /></button
      ></view>
    </view>
    <svg
      class="wm-plot"
      viewBox="0 0 344 142"
      preserveAspectRatio="none"
      :aria-label="t('trend')"
      role="img"
      @pointerdown="pick"
      @pointermove="
        (e: PointerEvent) => {
          if (e.buttons) pick(e)
        }
      "
    >
      <defs>
        <linearGradient id="wm-plot-wash" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#35a88b" stop-opacity=".24" />
          <stop offset="100%" stop-color="#35a88b" stop-opacity=".01" />
        </linearGradient>
      </defs>
      <g v-for="(v, i) in ticks" :key="i">
        <line
          :x1="origin"
          :x2="right"
          :y1="top + ((bottom - top) * i) / 2"
          :y2="top + ((bottom - top) * i) / 2"
          stroke="#dbe6e2"
          stroke-dasharray="3 4"
        />
        <component
          :is="'text'"
          x="0"
          :y="top + ((bottom - top) * i) / 2 + 3"
          fill="#61776d"
          font-size="10"
        >
          {{ display(Number(v.toFixed(1))) }}
        </component>
      </g>
      <path v-if="area" :d="area" fill="url(#wm-plot-wash)" />
      <path
        :d="path"
        fill="none"
        stroke="#13826d"
        stroke-width="2.7"
        stroke-linejoin="round"
        stroke-linecap="round"
        vector-effect="non-scaling-stroke"
      />
      <g v-if="plot.length <= 30">
        <circle v-for="(p, i) in plot" :key="i" :cx="p.x" :cy="p.y" r="2" fill="#16826c" />
      </g>
      <g v-if="active">
        <circle :cx="active.x" :cy="active.y" r="7" fill="#16826c" opacity=".13" />
        <circle
          :cx="active.x"
          :cy="active.y"
          r="3.4"
          fill="#16826c"
          stroke="#fff"
          stroke-width="1.5"
        />
      </g>
      <component
        :is="'text'"
        v-if="ascending.length === 1"
        :x="active.x"
        y="139"
        text-anchor="middle"
        fill="#61776d"
        font-size="10"
      >
        {{ dateLabel(selected.date) }}
      </component>
      <g v-else fill="#61776d" font-size="10">
        <component :is="'text'" :x="origin" y="139">{{ dateLabel(ascending[0].date) }}</component>
        <component :is="'text'" :x="right" y="139" text-anchor="end">
          {{ dateLabel(ascending[ascending.length - 1].date) }}
        </component>
      </g>
    </svg>
  </view>
</template>
