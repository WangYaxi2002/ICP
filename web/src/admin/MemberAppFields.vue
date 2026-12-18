<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { MemberAppOption } from './model'

const props = defineProps<{
  options: MemberAppOption[]
  modelValue: string[]
  custom: boolean
  canSwitchMode: boolean
}>()
const emit = defineEmits<{
  'update:modelValue': [codes: string[]]
  'update:custom': [value: boolean]
}>()
const { t, locale } = useI18n()
type Level = { value: string; label: string; codes: string[] }
const labels = computed(() =>
  props.options.map((app) => {
    const name = locale.value.startsWith('zh') ? app.nameZh : app.nameEn
    const none = { value: 'none', label: t('admin.memberApps.none'), codes: [] }
    const levels: Level[] = [none]
    if (app.appCode === 'ledger') {
      const read = app.permissions.find((item) => item.code === 'ledger:book:read')
      const write = app.permissions.find((item) => item.code === 'ledger:book:write')
      if (read)
        levels.push({ value: 'read', label: t('admin.memberApps.read'), codes: [read.code] })
      if (read && write)
        levels.push({
          value: 'write',
          label: t('admin.memberApps.write'),
          codes: [read.code, write.code],
        })
    } else if (app.permissions.length === 1) {
      levels.push({
        value: 'use',
        label: t('admin.memberApps.use'),
        codes: [app.permissions[0].code],
      })
    }
    return { app, name, levels }
  }),
)
function levelValue(app: MemberAppOption) {
  if (app.appCode === 'ledger') {
    if (props.modelValue.includes('ledger:book:write')) return 'write'
    if (props.modelValue.includes('ledger:book:read')) return 'read'
  } else if (app.permissions.some((item) => props.modelValue.includes(item.code))) return 'use'
  return 'none'
}
function setLevel(app: MemberAppOption, level: Level | undefined) {
  if (!level) return
  const owned = new Set(app.permissions.map((item) => item.code))
  emit('update:modelValue', [
    ...props.modelValue.filter((code) => !owned.has(code)),
    ...level.codes,
  ])
}
</script>
<template>
  <fieldset class="ad-options member-app-options">
    <legend>{{ t('admin.labels.memberApps') }}</legend>
    <label v-if="canSwitchMode" class="member-mode">
      <input
        type="checkbox"
        data-testid="member-custom-apps"
        :checked="custom"
        @change="emit('update:custom', ($event.target as HTMLInputElement).checked)"
      />
      {{ t('admin.memberApps.custom') }}
    </label>
    <small>{{ t(custom ? 'admin.memberApps.customHint' : 'admin.memberApps.inheritHint') }}</small>
    <div v-if="labels.length" class="member-grants">
      <label
        v-for="{ app, name, levels } in labels"
        :key="app.appCode"
        class="ad-field member-grant"
      >
        <span>{{ name }}</span>
        <select
          :data-testid="'member-access-' + app.appCode"
          :value="levelValue(app)"
          :disabled="!custom"
          @change="
            setLevel(
              app,
              levels.find((level) => level.value === ($event.target as HTMLSelectElement).value),
            )
          "
        >
          <option v-for="level in levels" :key="level.value" :value="level.value">
            {{ level.label }}
          </option>
        </select>
      </label>
    </div>
    <small v-else class="member-no-apps">{{ t('admin.memberApps.noOptions') }}</small>
  </fieldset>
</template>
