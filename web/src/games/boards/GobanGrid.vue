<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { Move, Point } from './gomoku'
const props = defineProps<{
  moves: Move[]
  white: string
  winning: Point[]
  interactive?: boolean
}>()
const emit = defineEmits<{ place: [index: number] }>()
const { t } = useI18n()
const letters = 'ABCDEFGHIJKLMNO'
const stones = computed(() => new Map(props.moves.map((m) => [m.y * 15 + m.x, m.player])))
const latest = computed(() => props.moves.at(-1))
const line = computed(() => new Set(props.winning.map((p) => 15 * p.y + p.x)))
</script>
<template>
  <div class="goban" role="group" :aria-label="t('gamesBoards.board')">
    <button
      v-for="n in 225"
      :key="n"
      class="intersection"
      :class="{ legal: interactive && !stones.has(n - 1) }"
      :data-cell="n - 1"
      :aria-label="letters[(n - 1) % 15] + (15 - Math.floor((n - 1) / 15))"
      :disabled="!interactive || stones.has(n - 1)"
      @click="emit('place', n - 1)"
    >
      <span
        v-if="stones.has(n - 1)"
        class="go-stone"
        :class="{
          white: stones.get(n - 1) === white,
          last: latest?.x === (n - 1) % 15 && latest?.y === Math.floor((n - 1) / 15),
          winning: line.has(n - 1),
        }"
      />
      <i v-else-if="[48, 56, 112, 168, 176].includes(n - 1)" class="star-point" />
    </button>
  </div>
</template>
