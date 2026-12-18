<script setup lang="ts">
import { ChevronLeft, ChevronRight } from 'lucide-vue-next'
import { useI18n } from 'vue-i18n'

defineProps<{ total: number }>()
const cursor = defineModel<number>({ required: true })
const { t } = useI18n()
</script>
<template>
  <div v-if="total" class="stepper">
    <button :aria-label="t('gamesBoards.previous')" :disabled="cursor <= 0" @click="cursor--">
      <ChevronLeft :size="18" />
    </button>
    <input
      v-model.number="cursor"
      type="range"
      min="0"
      :max="total"
      :aria-label="t('gamesBoards.replay')"
      :aria-valuetext="t('gamesBoards.moveCount', { n: cursor })"
    />
    <button :aria-label="t('gamesBoards.next')" :disabled="cursor >= total" @click="cursor++">
      <ChevronRight :size="18" />
    </button>
    <small>{{ cursor }} / {{ total }}</small>
  </div>
</template>
