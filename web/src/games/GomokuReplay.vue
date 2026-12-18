<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { Match } from './boards/gomoku'
import GobanGrid from './boards/GobanGrid.vue'
import ReplayStepper from './boards/ReplayStepper.vue'
import './boards/boards.css'
const props = defineProps<{ data: Record<string, unknown>; names?: Record<string, string> }>()
const { t } = useI18n()
const match = computed(() => props.data as unknown as Match)
const moves = computed(() => match.value.moves || [])
const open = ref(false)
const cursor = ref(moves.value.length)
</script>
<template>
  <details class="archived-game" @toggle="open = ($event.target as HTMLDetailsElement).open">
    <summary>
      {{ t('gamesBoards.replay') }} · {{ t('gamesBoards.moveCount', { n: moves.length }) }}
    </summary>
    <template v-if="open">
      <p v-for="color in ['black', 'white'] as const" :key="color" class="go-seat">
        <i class="go-stone" :class="{ white: color === 'white' }" />
        {{ t('gamesBoards.' + color) }} ·
        {{ names?.[match[color]] || t('gamesBoards.formerPlayer') }}
      </p>
      <p v-if="match.winner && match.reason">{{ t('gamesBoards.reason.' + match.reason) }}</p>
      <GobanGrid
        v-if="moves.length"
        :moves="moves.slice(0, cursor)"
        :white="match.white"
        :winning="cursor === moves.length ? match.winningLine || [] : []"
      />
      <ReplayStepper v-model="cursor" :total="moves.length" />
    </template>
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
.archived-game p {
  margin: 8px 0;
  overflow-wrap: anywhere;
}
.archived-game .go-stone {
  width: 16px;
}
.archived-game .goban,
.archived-game .stepper {
  margin-top: 10px;
}
</style>
