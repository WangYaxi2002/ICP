<script setup lang="ts">
import { ref } from 'vue'
import { Check } from 'lucide-vue-next'
import { api } from '../shared/api'
import { errorText, t, validWeight, type Dashboard, type GoalType } from './model'
import Sheet from './Sheet.vue'
const props = defineProps<{ data: Dashboard }>()
const emit = defineEmits<{ close: []; saved: []; error: [e: unknown]; busy: [value: boolean] }>()
const initial = props.data.profile,
  goal = initial.goal
const height = ref(initial.heightCm?.toString() || ''),
  type = ref<GoalType | ''>(goal?.type || '')
const start = ref(String(goal?.startKg ?? props.data.stats.latestKg ?? '')),
  target = ref(String(goal?.targetKg ?? ''))
const day = ref(goal?.targetDate || ''),
  issue = ref<unknown>(),
  saving = ref(false)
const available = ['', 'lose', 'gain', 'maintain'] as const
async function save() {
  if (saving.value) return
  issue.value = undefined
  const h = height.value.trim(),
    s = Number(start.value),
    v = Number(target.value)
  if (h && (!/^\d+(\.\d{1,2})?$/.test(h) || Number(h) <= 0 || Number(h) > 999.99)) {
    issue.value = 'WEIGHT_HEIGHT'
    return
  }
  if (
    type.value &&
    (!day.value ||
      !validWeight(start.value) ||
      !validWeight(target.value) ||
      (type.value === 'lose' && v >= s) ||
      (type.value === 'gain' && v <= s))
  ) {
    issue.value = 'WEIGHT_GOAL'
    return
  }
  saving.value = true
  emit('busy', true)
  try {
    await api('/weight/profile', 'PUT', {
      expectedProfile: initial,
      heightCm: h ? Number(h) : null,
      goal: type.value
        ? { type: type.value, startKg: s, targetKg: v, targetDate: day.value }
        : null,
    })
    emit('saved')
  } catch (e) {
    issue.value = e
    emit('error', e)
  } finally {
    saving.value = false
    emit('busy', false)
  }
}
</script>
<template>
  <Sheet :title="t('prefs')" :busy="saving" @close="$emit('close')">
    <view class="wm-fields">
      <label class="wm-field"
        ><text>{{ t('height') }} · cm</text
        ><input
          data-testid="weight-height"
          type="digit"
          inputmode="decimal"
          v-model="height"
          placeholder="—"
        /><text class="wm-help">{{ t('heightHint') }}</text></label
      >
      <label class="wm-field"
        ><text>{{ t('goalType') }}</text
        ><component
          :is="'select'"
          class="wm-native-select"
          data-testid="weight-goal-type"
          :value="type"
          @change="type = ($event.target as HTMLSelectElement).value as GoalType | ''"
          ><component v-for="kind in available" :is="'option'" :key="kind" :value="kind">{{
            t(kind || 'noGoal')
          }}</component></component
        ></label
      >
      <template v-if="type">
        <view class="wm-form-pair">
          <label class="wm-field"
            ><text>{{ t('start') }} · kg</text
            ><input
              data-testid="weight-goal-start"
              type="digit"
              inputmode="decimal"
              v-model="start"
              placeholder="—"
          /></label>
          <label class="wm-field"
            ><text>{{ t('target') }} · kg</text
            ><input
              data-testid="weight-goal-target"
              type="digit"
              inputmode="decimal"
              v-model="target"
              placeholder="—"
          /></label>
        </view>
        <label class="wm-field"
          ><text>{{ t('deadline') }}</text
          ><component
            :is="'input'"
            class="wm-native-date"
            type="date"
            data-testid="weight-goal-date"
            :value="day"
            @input="day = ($event.target as HTMLInputElement).value"
        /></label>
        <text v-if="type === 'maintain'" class="wm-help">{{ t('maintainHint') }}</text>
      </template>
      <view v-if="issue" role="alert" class="wm-error">{{ errorText(issue) }}</view>
      <button
        data-testid="weight-settings-save"
        class="wm-primary wm-wide"
        :disabled="saving"
        @click="save"
      >
        <Check :size="18" />{{ t(saving ? 'saving' : 'saveSettings') }}
      </button>
    </view>
  </Sheet>
</template>
