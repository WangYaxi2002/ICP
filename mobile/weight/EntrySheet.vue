<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { CalendarDays, Check } from 'lucide-vue-next'
import { api } from '../shared/api'
import {
  display,
  t,
  errorText,
  isStale,
  isoOffset,
  type Dashboard,
  type Entry,
  type Unit,
  type Period,
} from './model'
import Sheet from './Sheet.vue'
const props = defineProps<{
  today: string
  range: Period
  record?: Entry
  entries: Entry[]
  unit: Unit
}>()
const emit = defineEmits<{
  close: []
  saved: []
  stale: []
  error: [error: unknown]
  unit: [unit: Unit]
  busy: [value: boolean]
}>()
const day = ref(props.record?.date || props.today),
  unit = ref<Unit>(props.unit)
const value = ref(
  props.record ? String(Number((props.record.kg * (unit.value === 'jin' ? 2 : 1)).toFixed(2))) : '',
)
const note = ref(props.record?.note || ''),
  busy = ref(false),
  problem = ref<unknown>(),
  changed = ref(false)
const noteLength = computed(() => Array.from(note.value).length)
const matchingVersion = ref<Entry>()
watch(day, () => {
  matchingVersion.value = undefined
  problem.value = undefined
})
const existing = computed(
  () => props.entries.find((e) => e.date === day.value) || matchingVersion.value,
)
function switchUnit(to: Unit) {
  if (unit.value === to) return
  const old = Number(value.value)
  if (value.value !== '' && Number.isFinite(old))
    value.value = String(Number((to === 'jin' ? old * 2 : old / 2).toFixed(2)))
  unit.value = to
  emit('unit', to)
}
async function save() {
  if (busy.value || changed.value) return
  problem.value = undefined
  const entered = value.value.trim(),
    amount = Number(entered),
    kg = unit.value === 'kg' ? amount : amount / 2
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day.value) || day.value > props.today) {
    problem.value = 'WEIGHT_DATE'
    return
  }
  if (!/^\d+(\.\d{1,2})?$/.test(entered) || kg < 20 || kg > 400) {
    problem.value = 'WEIGHT_VALUE'
    return
  }
  if (noteLength.value > 200) {
    problem.value = 'WEIGHT_NOTE'
    return
  }
  busy.value = true
  emit('busy', true)
  // Dates already visible in history carry their read version even on a same-day quick check-in.
  const original = props.record || existing.value
  try {
    if (
      !original &&
      props.range !== 'all' &&
      day.value < isoOffset(props.today, 1 - Number(props.range))
    ) {
      const history = await api<Dashboard>('/weight?range=all')
      matchingVersion.value = history.entries.find((entry) => entry.date === day.value)
      if (matchingVersion.value) return
    }
    await api('/weight/entries/' + day.value, 'PUT', {
      weight: amount,
      unit: unit.value,
      note: note.value,
      originalDate: original?.date || null,
      expectedUpdatedAt: original?.updatedAt || null,
    })
    emit('saved')
  } catch (e) {
    problem.value = e
    emit('error', e)
    if (isStale(e)) {
      changed.value = true
      emit('stale')
    }
  } finally {
    busy.value = false
    emit('busy', false)
  }
}
</script>
<template>
  <Sheet :title="t(record ? 'editTitle' : 'record')" :busy="busy" @close="$emit('close')">
    <view class="wm-fields">
      <view class="wm-field"
        ><text>{{ t('weight') }}</text>
        <view class="wm-weigh-input"
          ><input
            data-testid="weight-value"
            class="wm-number-input"
            inputmode="decimal"
            type="digit"
            v-model="value"
            placeholder="0.0"
            :aria-label="t('weight')"
          />
          <view class="wm-units"
            ><button
              v-for="u in ['kg', 'jin'] as const"
              :key="u"
              :data-testid="'weight-unit-' + u"
              :class="{ selected: unit === u }"
              @click="switchUnit(u)"
            >
              {{ t(u) }}
            </button></view
          ></view
        >
      </view>
      <label class="wm-field"
        ><text>{{ t('date') }}</text
        ><view class="wm-input-wrap"
          ><CalendarDays :size="17" /><component
            :is="'input'"
            class="wm-native-date"
            data-testid="weight-date"
            type="date"
            :value="day"
            :max="today"
            :aria-label="t('date')"
            @input="day = ($event.target as HTMLInputElement).value" /></view
      ></label>
      <view v-if="!record && existing" class="wm-help"
        >{{ t(matchingVersion ? 'existingDateHint' : 'editedHint') }} ·
        {{ display(existing.kg) }} kg</view
      >
      <label class="wm-field"
        ><view class="wm-between"
          ><text>{{ t('note') }}</text
          ><text class="wm-sub">{{ t('optional') }}</text></view
        ><textarea
          data-testid="weight-note"
          v-model="note"
          :maxlength="-1"
          :placeholder="t('notePlaceholder')"
        /><text class="wm-note-count">{{ noteLength }} / 200</text></label
      >
      <view v-if="problem" role="alert" class="wm-error">{{ errorText(problem) }}</view>
      <button v-if="changed" class="wm-secondary" @click="$emit('close')">{{ t('close') }}</button>
      <button
        v-else
        class="wm-primary wm-wide"
        data-testid="weight-save"
        :disabled="busy"
        @click="save"
      >
        <Check :size="18" />{{ t(busy ? 'saving' : 'save') }}
      </button>
    </view>
  </Sheet>
</template>
