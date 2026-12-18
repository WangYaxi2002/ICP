<script setup lang="ts">
import { ElDialog } from 'element-plus'
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  title: string
  confirmLabel: string
  confirmTestId?: string
  busy: boolean
  error?: string
}>()
const emit = defineEmits<{ cancel: []; confirm: [] }>()
const { t } = useI18n()
const cancelButton = ref<HTMLButtonElement>()
function cancel() {
  if (!props.busy) emit('cancel')
}
</script>
<template>
  <ElDialog
    :model-value="true"
    align-center
    append-to-body
    class="game-dialog game-confirm"
    :title="title"
    :show-close="false"
    :before-close="cancel"
    @opened="cancelButton?.focus({ preventScroll: true })"
  >
    <slot />
    <p v-if="error" class="notice error" role="alert">{{ error }}</p>
    <template #footer>
      <button ref="cancelButton" type="button" class="button" :disabled="busy" @click="cancel">
        {{ t('games.cancel') }}
      </button>
      <button
        type="button"
        class="primary"
        :data-testid="confirmTestId"
        :disabled="busy"
        @click="emit('confirm')"
      >
        {{ confirmLabel }}
      </button>
    </template>
  </ElDialog>
</template>
