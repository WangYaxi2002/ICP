<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { Flag, Handshake, History, Repeat2 } from 'lucide-vue-next'
import type { GameRoom } from './model'
import GameConfirm from './GameConfirm.vue'
import GobanGrid from './boards/GobanGrid.vue'
import ReplayStepper from './boards/ReplayStepper.vue'
import type { Match } from './boards/gomoku'
import './boards/boards.css'

interface Position extends Match {
  turn: string | null
  history: Match[]
  drawVotes: string[]
  rematchVotes: string[]
}
const props = defineProps<{ room: GameRoom; meId: string; busy: boolean; error: string }>()
const emit = defineEmits<{
  act: [action: string, payload?: Record<string, unknown>, done?: (ok: boolean) => void]
}>()
const { t } = useI18n()
const state = computed(() => props.room.state as unknown as Position)
const selected = ref(-1),
  cursor = ref(0),
  confirming = ref(false),
  resignFailed = ref(false)
watch([() => props.room.id, () => props.room.phaseSeq], () => {
  selected.value = -1
  confirming.value = false
})
const history = computed(() => state.value.history || [])
const replay = computed(() => selected.value >= 0)
const match = computed(() => history.value[selected.value] || state.value)
const moves = computed(() => match.value.moves || [])
const visible = computed(() => (replay.value ? moves.value.slice(0, cursor.value) : moves.value))
const line = computed(() =>
  !replay.value || cursor.value === moves.value.length ? match.value.winningLine || [] : [],
)
const player = computed(
  () =>
    props.room.myRole === 'PLAYER' && [state.value.black, state.value.white].includes(props.meId),
)
const playing = computed(() => player.value && props.room.phase === 'PLAY')
const myTurn = computed(() => playing.value && state.value.turn === props.meId)
const canPlace = computed(() => myTurn.value && !replay.value && !props.busy && !confirming.value)
const bothSeated = computed(() =>
  [state.value.black, state.value.white].every((id) =>
    props.room.members.some((m) => m.id === id && m.role === 'PLAYER'),
  ),
)
const offeredDraw = computed(() => state.value.drawVotes?.includes(props.meId))
const offeredRematch = computed(() => state.value.rematchVotes?.includes(props.meId))
const drawLabel = computed(() => {
  if (offeredDraw.value) return t('gamesBoards.awaitingOther')
  return t(state.value.drawVotes?.length ? 'gamesBoards.acceptDraw' : 'gamesBoards.offerDraw')
})
const rematchLabel = computed(() => {
  if (offeredRematch.value) return t('gamesBoards.awaitingRematch')
  return t(state.value.rematchVotes?.length ? 'gamesBoards.acceptRematch' : 'gamesBoards.rematch')
})
const seatName = (id?: string | null) =>
  props.room.members.find((m) => m.id === id)?.name || t('gamesBoards.formerPlayer')
function chooseReplay(event: Event) {
  selected.value = Number((event.target as HTMLSelectElement).value)
  cursor.value = moves.value.length
}
function confirmResign() {
  resignFailed.value = false
  confirming.value = true
}
function resign() {
  if (!playing.value || props.busy || !confirming.value) return
  emit('act', 'resign', {}, (ok) => {
    resignFailed.value = !ok
    if (ok) confirming.value = false
  })
}
function place(i: number) {
  if (canPlace.value) emit('act', 'place', { x: i % 15, y: Math.floor(i / 15) })
}
</script>
<template>
  <section v-if="state.black" class="match-workbench gomoku">
    <div class="board-plate">
      <div class="board-head" aria-live="polite">
        <b v-if="replay"
          ><History :size="16" />{{ t('gamesBoards.replay') }} ·
          {{ t('gamesBoards.matchN', { n: selected + 1 }) }}</b
        >
        <b v-else-if="state.reason">{{ t('gamesBoards.reason.' + state.reason) }}</b>
        <b v-else :class="{ 'my-turn': myTurn }">
          <i class="go-stone" :class="{ white: state.turn === match.white }" />
          {{
            myTurn
              ? t('gamesBoards.yourTurn')
              : t('gamesBoards.whoseTurn', { name: seatName(state.turn) })
          }}
        </b>
        <span>{{ t('gamesBoards.moveCount', { n: visible.length }) }}</span>
      </div>
      <GobanGrid
        :moves="visible"
        :white="match.white"
        :winning="line"
        :interactive="canPlace"
        @place="place"
      />
      <div v-if="history.length" class="replay-bar">
        <label>
          <History :size="15" />
          <span v-if="!replay">{{ t('gamesBoards.replay') }}</span>
          <select :value="selected" :aria-label="t('gamesBoards.replay')" @change="chooseReplay">
            <option :value="-1">{{ t('gamesBoards.live') }}</option>
            <option v-for="(_, i) in history" :key="i" :value="i">
              {{ t('gamesBoards.matchN', { n: i + 1 }) }}
            </option>
          </select>
        </label>
        <button v-if="replay" class="board-action respond" @click="selected = -1">
          {{ t('gamesBoards.returnLive') }}
        </button>
        <ReplayStepper v-if="replay" v-model="cursor" :total="moves.length" />
      </div>
    </div>
    <aside class="play-details" :aria-label="t('gamesBoards.players')">
      <div v-for="color in ['black', 'white'] as const" :key="color" class="go-seat">
        <i class="go-stone" :class="{ white: color === 'white' }" />
        <div>
          <small>
            {{ t('gamesBoards.' + color) }}
            <b v-if="match[color] === meId"> · {{ t('games.you') }}</b>
          </small>
          <strong :title="seatName(match[color])">{{ seatName(match[color]) }}</strong>
        </div>
      </div>
      <p v-if="match.winner || replay" class="match-status">
        <span v-if="replay && match.reason">{{ t('gamesBoards.reason.' + match.reason) }}</span>
        <strong v-if="match.winner">
          {{ t('gamesBoards.winner', { name: seatName(match.winner) }) }}
        </strong>
      </p>
      <p v-if="replay && myTurn" class="match-status" role="status">
        {{ t('gamesBoards.live') }} · {{ t('gamesBoards.yourTurn') }}
      </p>
      <template v-if="!replay && playing">
        <p v-if="state.drawVotes?.length" class="match-status" role="status">
          {{ t(offeredDraw ? 'gamesBoards.drawSent' : 'gamesBoards.drawReceived') }}
          {{ t('gamesBoards.drawExpires') }}
        </p>
        <div class="board-actions">
          <button
            class="board-action"
            :class="{ respond: state.drawVotes?.length && !offeredDraw }"
            :disabled="busy || offeredDraw"
            @click="emit('act', 'draw')"
          >
            <Handshake :size="16" />
            {{ drawLabel }}
          </button>
          <button class="board-action danger" :disabled="busy" @click="confirmResign">
            <Flag :size="15" />
            {{ t('gamesBoards.resign') }}
          </button>
        </div>
        <GameConfirm
          v-if="confirming"
          :title="t('gamesBoards.confirmResign')"
          :confirm-label="t('gamesBoards.resign')"
          :busy="busy"
          :error="resignFailed ? error : ''"
          @cancel="confirming = false"
          @confirm="resign"
        >
          <p>{{ t('gamesBoards.resignResult') }}</p>
        </GameConfirm>
      </template>
      <template v-else-if="!replay && player && room.phase === 'FINISHED'">
        <button
          v-if="bothSeated"
          class="board-action"
          :class="{ respond: !offeredRematch }"
          :disabled="busy || offeredRematch"
          @click="emit('act', 'rematch')"
        >
          <Repeat2 :size="16" />
          {{ rematchLabel }}
        </button>
        <p v-else class="match-status">{{ t('gamesBoards.noRematch') }}</p>
      </template>
    </aside>
  </section>
</template>
<style scoped>
.gomoku {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
}
.gomoku .board-plate {
  flex: 4 1 430px;
  padding: clamp(10px, 1.3vw, 18px);
}
.gomoku .play-details {
  display: flex;
  flex: 1 1 202px;
  flex-wrap: wrap;
  gap: 14px;
  padding: 14px;
}
.go-seat {
  flex: 1 1 120px;
  min-width: 0;
}
.go-seat div {
  min-width: 0;
  font-size: 0.9rem;
}
.go-seat strong {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.board-head b,
.match-status {
  overflow-wrap: anywhere;
}
.board-head span,
.board-head .go-stone {
  flex: none;
}
.board-head .go-stone {
  width: 18px;
}
.my-turn,
.go-seat b {
  color: #14705c;
}
.match-status,
.board-actions,
.play-details > button {
  width: 100%;
}
.board-actions button {
  flex: 1 1 auto;
}
.replay-bar {
  font-size: 0.875rem;
}
.board-action svg {
  flex: none;
}
.board-action.respond {
  color: white;
  background: #236454;
  border-color: #236454;
}
.board-action:not(:disabled):hover {
  border-color: currentColor;
}
.board-action.respond:hover {
  background: #184a40;
}
</style>
