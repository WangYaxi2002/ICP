<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ChevronLeft, ChevronRight, Flag, Handshake, History, Repeat2 } from 'lucide-vue-next'
import type { GameRoom } from './model'
import './boards/boards.css'

import GobanGrid from './boards/GobanGrid.vue'
import type { Match } from './boards/gomoku'
interface Position extends Match {
  turn: string
  history: Match[]
  drawVotes: string[]
  rematchVotes: string[]
}
const props = defineProps<{ room: GameRoom; meId: string; busy: boolean }>()
const emit = defineEmits<{ act: [action: string, payload?: Record<string, unknown>] }>()
const { t } = useI18n()
const state = computed(() => props.room.state as unknown as Position)
const selected = ref(-1),
  cursor = ref(0),
  confirming = ref(false)
watch(
  () => props.room.id,
  () => {
    selected.value = -1
    confirming.value = false
  },
)
const history = computed(() => state.value.history || [])
const replay = computed(() => selected.value >= 0)
const match = computed(() => history.value[selected.value] || state.value)
const moves = computed(() => match.value.moves || [])
const visible = computed(() => (replay.value ? moves.value.slice(0, cursor.value) : moves.value))
const line = computed(() =>
  !replay.value || cursor.value === moves.value.length ? match.value.winningLine || [] : [],
)
const player = computed(() => [state.value.black, state.value.white].includes(props.meId))
const myTurn = computed(
  () =>
    !replay.value && props.room.phase === 'PLAY' && state.value.turn === props.meId && !props.busy,
)
const seatName = (id: string | undefined | null) =>
  props.room.members.find((m) => m.id === id)?.name || t('gamesBoards.formerPlayer')
function chooseReplay(event: Event) {
  selected.value = Number((event.target as HTMLSelectElement).value)
  cursor.value = moves.value.length
}
function resign() {
  confirming.value = false
  emit('act', 'resign')
}
function place(i: number) {
  if (myTurn.value) emit('act', 'place', { x: i % 15, y: Math.floor(i / 15) })
}
</script>
<template>
  <section v-if="state.black" class="match-workbench">
    <div class="board-plate">
      <div class="board-head">
        <b>{{ t('gamesBoards.board') }}</b>
        <span>{{ t('gamesBoards.moveCount', { n: visible.length }) }}</span>
      </div>
      <GobanGrid
        :moves="visible"
        :white="match.white"
        :winning="line"
        :interactive="myTurn"
        @place="place"
      />
      <div v-if="history.length" class="replay-bar">
        <label>
          <History :size="15" />
          {{ t('gamesBoards.replay') }}
          <select :value="selected" @change="chooseReplay">
            <option :value="-1">{{ t('gamesBoards.live') }}</option>
            <option v-for="(_, i) in history" :key="i" :value="i">
              {{ t('gamesBoards.matchN', { n: i + 1 }) }}
            </option>
          </select>
        </label>
        <div v-if="replay" class="stepper">
          <button :aria-label="t('gamesBoards.previous')" :disabled="cursor <= 0" @click="cursor--">
            <ChevronLeft :size="18" />
          </button>
          <input
            v-model.number="cursor"
            type="range"
            min="0"
            :max="moves.length"
            :aria-label="t('gamesBoards.replay')"
          />
          <button
            :aria-label="t('gamesBoards.next')"
            :disabled="cursor >= moves.length"
            @click="cursor++"
          >
            <ChevronRight :size="18" />
          </button>
        </div>
      </div>
    </div>
    <aside class="play-details">
      <h3>{{ t('gamesBoards.players') }}</h3>
      <div v-for="color in ['black', 'white'] as const" :key="color" class="go-seat">
        <i class="go-stone" :class="{ white: color === 'white' }" />
        <div>
          <small>{{ t('gamesBoards.' + color) }}</small>
          <strong>{{ seatName(match[color]) }}</strong>
        </div>
      </div>
      <p class="match-status" aria-live="polite">
        {{
          replay
            ? t('gamesBoards.replay')
            : state.reason
              ? t('gamesBoards.reason.' + state.reason)
              : myTurn
                ? t('gamesBoards.yourTurn')
                : t('gamesBoards.whoseTurn', { name: seatName(state.turn) })
        }}
        <strong v-if="!replay && state.winner">
          {{ t('gamesBoards.winner', { name: seatName(state.winner) }) }}
        </strong>
      </p>
      <div v-if="!replay && player && room.phase === 'PLAY'" class="board-actions">
        <button
          class="board-action"
          :disabled="busy || state.drawVotes?.includes(meId)"
          @click="emit('act', 'draw')"
        >
          <Handshake :size="16" />
          {{ t(state.drawVotes?.length ? 'gamesBoards.acceptDraw' : 'gamesBoards.offerDraw') }}
        </button>
        <button v-if="!confirming" class="board-action" :disabled="busy" @click="confirming = true">
          <Flag :size="15" />
          {{ t('gamesBoards.resign') }}
        </button>
        <template v-else>
          <span>{{ t('gamesBoards.confirmResign') }}</span>
          <button class="board-action danger" @click="resign">{{ t('gamesBoards.resign') }}</button>
          <button class="board-action" @click="confirming = false">
            {{ t('gamesBoards.cancel') }}
          </button>
        </template>
      </div>
      <button
        v-if="!replay && player && room.phase === 'FINISHED'"
        class="board-action"
        :disabled="busy || state.rematchVotes?.includes(meId)"
        @click="emit('act', 'rematch')"
      >
        <Repeat2 :size="16" />
        {{
          t(
            state.rematchVotes?.includes(meId)
              ? 'gamesBoards.awaitingOther'
              : 'gamesBoards.rematch',
          )
        }}
      </button>
    </aside>
  </section>
</template>
