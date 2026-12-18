<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ChevronLeft, ChevronRight } from 'lucide-vue-next'
import type { Match } from './boards/gomoku'
import GobanGrid from './boards/GobanGrid.vue'
import './boards/boards.css'
const props = defineProps<{ data: Record<string, unknown>; names?: Record<string, string> }>()
const { t } = useI18n(),
  cursor = ref(0)
const match = computed(() => props.data as unknown as Match)
const moves = computed(() => match.value.moves || [])
watch(
  [() => match.value.black, () => moves.value.length],
  () => {
    cursor.value = moves.value.length
  },
  { immediate: true },
)
</script>
<template>
  <details class="archived-game">
    <summary>{{ t('gamesBoards.replay') }}</summary>
    <p v-if="match.winner">
      {{
        t('gamesBoards.winner', { name: names?.[match.winner] || t('gamesBoards.formerPlayer') })
      }}
    </p>
    <GobanGrid
      :moves="moves.slice(0, cursor)"
      :white="match.white"
      :winning="cursor === moves.length ? match.winningLine || [] : []"
    />
    <div class="stepper">
      <button :aria-label="t('gamesBoards.previous')" :disabled="!cursor" @click="cursor--">
        <ChevronLeft :size="16" />
      </button>
      <input
        type="range"
        :aria-label="t('gamesBoards.replay')"
        min="0"
        :max="moves.length"
        v-model.number="cursor"
      />
      <button
        :aria-label="t('gamesBoards.next')"
        :disabled="cursor === moves.length"
        @click="cursor++"
      >
        <ChevronRight :size="16" />
      </button>
      <small>{{ cursor }} / {{ moves.length }}</small>
    </div>
  </details>
</template>
<style scoped>
.archived-game {
  width: 100%;
  margin-block: 8px;
  max-width: 520px;
  color: #354d55;
}
.archived-game summary {
  cursor: pointer;
  font-weight: 600;
}
.archived-game .goban,
.archived-game .stepper {
  margin-top: 10px;
}
</style>
