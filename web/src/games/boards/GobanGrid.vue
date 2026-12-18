<script setup lang="ts">
import { computed, ref } from 'vue'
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
// Reach the board with one tab, then use arrows to move between legal intersections.
const focused = ref(112)
const tabStop = computed(() => {
  if (!props.interactive) return -1
  for (let offset = 0; offset < 225; offset++) {
    const i = (focused.value + offset) % 225
    if (!stones.value.has(i)) return i
  }
  return -1
})
const steps: Record<string, number> = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: 15, ArrowUp: -15 }
function moveFocus(event: KeyboardEvent, index: number) {
  const step = steps[event.key]
  if (!step || event.altKey || event.ctrlKey || event.metaKey) return
  event.preventDefault()
  for (let i = index + step; i >= 0 && i < 225; i += step) {
    if (Math.abs(step) === 1 && Math.floor(i / 15) !== Math.floor(index / 15)) return
    if (stones.value.has(i)) continue
    const board = (event.currentTarget as HTMLButtonElement).parentElement
    board?.querySelector<HTMLButtonElement>(`[data-cell="${i}"]`)?.focus()
    return
  }
}
function label(i: number) {
  const coordinate = letters[i % 15] + (15 - Math.floor(i / 15))
  const stone = stones.value.get(i)
  if (!stone) return coordinate
  return coordinate + ' · ' + t(stone === props.white ? 'gamesBoards.white' : 'gamesBoards.black')
}
</script>
<template>
  <div class="goban" role="group" :aria-label="t('gamesBoards.board')">
    <button
      v-for="n in 225"
      :key="n"
      class="intersection"
      :class="{ legal: interactive && !stones.has(n - 1) }"
      :data-cell="n - 1"
      :aria-label="label(n - 1)"
      :tabindex="n - 1 === tabStop ? 0 : -1"
      :disabled="!interactive || stones.has(n - 1)"
      @focus="focused = n - 1"
      @keydown="moveFocus($event, n - 1)"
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
