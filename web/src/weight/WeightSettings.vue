<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { isWeightDisabled, useWeightLocale, type Profile } from './model'
import { send } from '../api'
import LanguageSelect from '../components/LanguageSelect.vue'
const props = defineProps<{ profile: Profile; latest: number | null; today: string }>()
const emit = defineEmits<{ close: []; saved: []; disabled: [error: unknown] }>()
const { t, problem } = useWeightLocale()
const form = reactive({
  height: props.profile.heightCm == null ? '' : String(props.profile.heightCm),
  type: props.profile.goal?.type || '',
  start: String(props.profile.goal?.startKg ?? props.latest ?? ''),
  target: String(props.profile.goal?.targetKg ?? ''),
  deadline: props.profile.goal?.targetDate || '',
})
const pending = ref(false),
  error = ref<unknown>(),
  invalid = ref('')
function kg(s: string) {
  return /^\d+(\.\d{1,2})?$/.test(s) && Number(s) >= 20 && Number(s) <= 400
}
async function submit() {
  invalid.value = ''
  error.value = undefined
  if (
    form.height &&
    (!/^\d+(\.\d{1,2})?$/.test(form.height) ||
      Number(form.height) <= 0 ||
      Number(form.height) > 999.99)
  )
    invalid.value = 'WEIGHT_HEIGHT'
  if (
    form.type &&
    (!kg(form.start) ||
      !kg(form.target) ||
      !form.deadline ||
      (form.type === 'lose' && Number(form.target) >= Number(form.start)) ||
      (form.type === 'gain' && Number(form.target) <= Number(form.start)))
  )
    invalid.value = 'WEIGHT_GOAL'
  if (invalid.value || pending.value) return
  pending.value = true
  try {
    await send('/weight/profile', 'PUT', {
      heightCm: form.height ? Number(form.height) : null,
      goal: form.type
        ? {
            type: form.type,
            startKg: Number(form.start),
            targetKg: Number(form.target),
            targetDate: form.deadline,
          }
        : null,
    })
    emit('saved')
  } catch (e) {
    if (isWeightDisabled(e)) emit('disabled', e)
    else error.value = e
  } finally {
    pending.value = false
  }
}
function close() {
  if (!pending.value) emit('close')
}
</script>
<template>
  <ElDialog
    :model-value="true"
    append-to-body
    :title="t('config')"
    class="wt-dialog"
    align-center
    :close-on-click-modal="false"
    :before-close="close"
  >
    <form class="wt-form" id="wt-settings-form" @submit.prevent="submit" novalidate>
      <label
        >{{ t('height') }} <span>cm · {{ t('optional') }}</span
        ><input
          v-model="form.height"
          inputmode="decimal"
          data-testid="weight-height"
          placeholder="170"
        /><small>{{ t('heightHint') }}</small></label
      >
      <label
        >{{ t('goalType')
        }}<select v-model="form.type" data-testid="weight-goal-type">
          <option value="">{{ t('noGoal') }}</option>
          <option v-for="type in ['lose', 'gain', 'maintain']" :key="type" :value="type">
            {{ t(type) }}
          </option>
        </select></label
      >
      <template v-if="form.type">
        <div class="wt-input-pair">
          <label
            >{{ t('start') }} <span>kg</span
            ><input v-model="form.start" inputmode="decimal" data-testid="weight-start"
          /></label>
          <label
            >{{ t('target') }} <span>kg</span
            ><input v-model="form.target" inputmode="decimal" data-testid="weight-target"
          /></label>
        </div>
        <label
          >{{ t('deadline')
          }}<input v-model="form.deadline" type="date" data-testid="weight-deadline"
        /></label>
        <small v-if="form.type === 'maintain'">{{ t('maintainHint') }}</small>
      </template>
      <p v-if="invalid || error" class="wt-error" role="alert">
        {{ invalid ? t('errors.' + invalid) : problem(error) }}
      </p>
    </form>
    <template #footer
      ><div class="wt-dialog-foot">
        <LanguageSelect /><button class="wt-button" @click="close" :disabled="pending">
          {{ t('cancel') }}</button
        ><button
          data-testid="weight-save-settings"
          class="wt-button wt-primary"
          type="submit"
          form="wt-settings-form"
          :disabled="pending"
        >
          {{ t('saveSettings') }}
        </button>
      </div></template
    >
  </ElDialog>
</template>
