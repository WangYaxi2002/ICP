<script setup lang="ts">
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  Eraser,
  Palette,
  RefreshCw,
  Send,
  SkipForward,
  Timer,
  Trophy,
  Undo2,
} from 'lucide-vue-next'
import GameConfirm from './GameConfirm.vue'
import type { GameRoom } from './model'
import './boards/boards.css'
type XY = [number, number]
interface Stroke {
  points: XY[]
  color: string
  width: number
}
interface Drawing {
  artist: string
  turnNumber: number
  totalTurns: number
  candidates?: string[]
  candidatesEn?: string[]
  word?: string
  wordEn?: string
  strokes?: Stroke[]
  scores?: { player: string; score: number; correct: number }[]
  solved?: string[]
  messages?: { player: string; text: string; correct: boolean }[]
  reason?: string
  history?: { turnNumber: number; artist: string; word: string; wordEn?: string; reason: string }[]
}
const props = defineProps<{ room: GameRoom; meId: string; busy: boolean; error?: string }>()
const emit = defineEmits<{
  act: [action: string, payload?: Record<string, unknown>, done?: (ok: boolean) => void]
}>()
const { t, locale } = useI18n()
const state = computed(() => props.room.state as unknown as Drawing)
const english = computed(() => locale.value.startsWith('en'))
const artist = computed(() => state.value.artist === props.meId)
const painting = computed(() => artist.value && props.room.phase === 'DRAW')
const canSkip = computed(
  () =>
    ['DRAW', 'PICK'].includes(props.room.phase) &&
    (artist.value || props.room.hostId === props.meId),
)
const canGuess = computed(
  () =>
    props.room.myRole === 'PLAYER' &&
    !artist.value &&
    props.room.phase === 'DRAW' &&
    !state.value.solved?.includes(props.meId),
)
const name = (id: string) =>
  props.room.members.find((m) => m.id === id)?.name || t('gamesBoards.formerPlayer')
const prompt = ref(''),
  guess = ref(''),
  color = ref('#25314A'),
  width = ref(6)
const colors = ['#25314A', '#E75D64', '#EBA426', '#17866B', '#3672C9', '#8764C9']
const now = ref(Date.now())
const timer = window.setInterval(() => (now.value = Date.now()), 1000)
onUnmounted(() => window.clearInterval(timer))
const seconds = computed(() => {
  if (!props.room.deadlineAt) return null
  return Math.max(0, Math.ceil((Date.parse(props.room.deadlineAt) - now.value) / 1000))
})
const confirm = ref<'clear' | 'skip' | null>(null)
const confirmFailed = ref(false)
watch(confirm, () => (confirmFailed.value = false))
const pending = ref<Stroke[]>([])
const pointer = ref<number | null>(null),
  path = ref<XY[]>([]),
  svg = ref<SVGSVGElement>()
const canEdit = computed(
  () =>
    painting.value &&
    !props.busy &&
    !pending.value.length &&
    pointer.value === null &&
    !!state.value.strokes?.length,
)
watch([() => props.room.id, () => props.room.phaseSeq], () => {
  now.value = Date.now()
  prompt.value = ''
  guess.value = ''
  pointer.value = null
  path.value = []
  pending.value = []
  confirm.value = null
})
watch(canSkip, (allowed) => {
  if (!allowed && confirm.value === 'skip') confirm.value = null
})
function act(action: string, payload?: Record<string, unknown>) {
  if (!props.busy) emit('act', action, payload)
}
function strokePoints(p: XY[]) {
  return p.map(([x, y]) => (x * 1000).toFixed(1) + ',' + (y * 650).toFixed(1)).join(' ')
}
function position(event: PointerEvent): XY {
  const r = svg.value!.getBoundingClientRect()
  const clamp = (n: number) => Math.min(1, Math.max(0, n))
  return [clamp((event.clientX - r.left) / r.width), clamp((event.clientY - r.top) / r.height)]
}
function start(event: PointerEvent) {
  if (
    !painting.value ||
    (props.busy && !pending.value.length) ||
    pointer.value !== null ||
    event.button !== 0 ||
    !svg.value
  )
    return
  svg.value.setPointerCapture(event.pointerId)
  pointer.value = event.pointerId
  path.value = [position(event)]
}
function move(event: PointerEvent) {
  if (pointer.value !== event.pointerId) return
  const xy = position(event),
    prev = path.value.at(-1)!
  if (Math.hypot(xy[0] - prev[0], xy[1] - prev[1]) < 0.002) return
  path.value.push(xy)
  if (path.value.length >= 256) path.value = path.value.filter((_, i) => i % 2 === 0 || i === 255)
}
function end(event: PointerEvent) {
  if (pointer.value !== event.pointerId) return
  const points = [...path.value, position(event)].slice(0, 256)
  pointer.value = null
  path.value = []
  if (!painting.value) return
  pending.value.push({ points, color: color.value, width: width.value })
  if (pending.value.length === 1) sendStroke()
}
// Keep drawing locally during a slow request, but publish strokes in order.
function sendStroke() {
  const stroke = pending.value[0]
  emit('act', 'stroke', { ...stroke }, async () => {
    await nextTick()
    if (pending.value[0] !== stroke) return // A new turn discarded the old queue.
    pending.value.shift()
    if (pending.value.length) sendStroke()
  })
}
function cancel(event: PointerEvent) {
  if (pointer.value !== event.pointerId) return
  pointer.value = null
  path.value = []
}
function validWord(value: string) {
  return /[\p{L}\p{N}\p{M}]/u.test(value.normalize('NFKC')) && !/\p{Cc}/u.test(value.trim())
}
function submitGuess() {
  const text = guess.value.trim()
  if (validWord(text) && canGuess.value && !props.busy) {
    emit('act', 'guess', { text }, (ok) => {
      if (ok && guess.value.trim() === text) guess.value = ''
    })
  }
}
function confirmAction() {
  const action = confirm.value
  if (!action || props.busy || !(action === 'clear' ? canEdit.value : canSkip.value)) return
  emit('act', action, {}, (ok) => {
    if (ok) confirm.value = null
    else confirmFailed.value = true
  })
}
</script>
<template>
  <section class="match-workbench drawing-workbench" v-if="state.artist">
    <div class="board-plate sketch-plate">
      <div class="board-head">
        <b>
          <Palette :size="18" />
          {{ t('gamesBoards.turnN', { n: state.turnNumber, total: state.totalTurns }) }}
        </b>
        <span
          v-if="seconds !== null"
          class="draw-timer"
          role="timer"
          :class="{ urgent: seconds <= 10 }"
        >
          <Timer :size="16" />
          {{ Math.floor(seconds / 60) }}:{{ String(seconds % 60).padStart(2, '0') }}
        </span>
        <button
          v-if="canSkip"
          class="board-action"
          :disabled="busy || pointer !== null"
          @click="confirm = 'skip'"
        >
          <SkipForward :size="16" />
          {{ t('gamesBoards.skip') }}
        </button>
      </div>
      <div class="prompt-strip" v-if="state.word">
        <small>
          {{ t(artist && room.phase === 'DRAW' ? 'gamesBoards.yourWord' : 'gamesBoards.answer') }}
        </small>
        <strong>{{ (english && state.wordEn) || state.word }}</strong>
      </div>
      <div v-else-if="room.phase === 'DRAW'" class="prompt-strip">
        {{ t('games.drawUi.drawing', { name: name(state.artist) }) }}
      </div>
      <div v-if="room.phase === 'PICK' && artist" class="picker-block">
        <h3>{{ t('gamesBoards.chooseWord') }}</h3>
        <small>{{ t('games.drawUi.autoChoose') }}</small>
        <div class="prompt-options">
          <button
            v-for="(c, index) in english && state.candidatesEn?.length
              ? state.candidatesEn
              : state.candidates"
            :key="index"
            :disabled="busy"
            @click="act('choose', { index })"
          >
            {{ c }}
          </button>
        </div>
        <button class="board-action" :disabled="busy" @click="act('refresh')">
          <RefreshCw :size="15" />
          {{ t('gamesBoards.refresh') }}
        </button>
        <form
          class="word-form"
          @submit.prevent="validWord(prompt) && act('choose', { word: prompt.trim() })"
        >
          <input
            v-model="prompt"
            maxlength="32"
            :aria-label="t('gamesBoards.custom')"
            :placeholder="t('gamesBoards.custom')"
          />
          <button :disabled="busy || !validWord(prompt)">{{ t('gamesBoards.use') }}</button>
          <small v-if="prompt.trim() && !validWord(prompt)" role="alert">{{
            t('games.drawUi.invalid')
          }}</small>
        </form>
      </div>
      <p v-else-if="room.phase === 'PICK'" class="match-status">
        {{ t('gamesBoards.artistChoosing', { name: name(state.artist) }) }}
      </p>
      <div v-else class="sketch-paper">
        <svg
          ref="svg"
          viewBox="0 0 1000 650"
          preserveAspectRatio="none"
          :class="{ drawable: painting }"
          role="img"
          :aria-label="t('gamesBoards.canvas')"
          @pointerdown="start"
          @pointermove="move"
          @pointerup="end"
          @pointercancel="cancel"
          @lostpointercapture="cancel"
        >
          <g
            v-for="(s, i) in state.strokes"
            :key="i"
            v-memo="[s]"
            :stroke="s.color"
            :stroke-width="s.width"
            stroke-linecap="round"
            stroke-linejoin="round"
            fill="none"
          >
            <polyline :points="strokePoints(s.points)" />
            <circle
              v-if="
                s.points.length &&
                s.points.every(([x, y]) => x === s.points[0][0] && y === s.points[0][1])
              "
              :cx="s.points[0][0] * 1000"
              :cy="s.points[0][1] * 650"
              :r="s.width / 2"
              :fill="s.color"
              stroke="none"
            />
          </g>
          <polyline
            v-for="(s, i) in pending"
            :key="i"
            :points="strokePoints(s.points)"
            :stroke="s.color"
            :stroke-width="s.width"
            stroke-linecap="round"
            stroke-linejoin="round"
            fill="none"
          />
          <polyline
            v-if="path.length"
            :points="strokePoints(path)"
            :stroke="color"
            :stroke-width="width"
            stroke-linecap="round"
            stroke-linejoin="round"
            fill="none"
          />
        </svg>
      </div>
      <div class="drawing-tools" v-if="painting">
        <div class="swatches" :aria-label="t('gamesBoards.color')">
          <button
            v-for="(c, i) in colors"
            type="button"
            :key="c"
            :aria-label="t('gamesBoards.colorN', { n: i + 1 })"
            :aria-pressed="color === c"
            :disabled="pointer !== null"
            :style="{ '--paint': c }"
            @click="color = c"
          />
        </div>
        <label>
          {{ t('gamesBoards.pen') }}
          <input
            v-model.number="width"
            type="range"
            min="2"
            max="22"
            step="2"
            :disabled="pointer !== null"
          />
          <output>{{ width }}</output>
        </label>
        <button class="board-action" :disabled="!canEdit" @click="act('undo')">
          <Undo2 :size="16" />
          {{ t('gamesBoards.undo') }}
        </button>
        <button class="board-action" :disabled="!canEdit" @click="confirm = 'clear'">
          <Eraser :size="16" />
          {{ t('gamesBoards.clear') }}
        </button>
      </div>
      <form v-if="canGuess" class="word-form" @submit.prevent="submitGuess">
        <input
          v-model="guess"
          maxlength="64"
          :aria-label="t('gamesBoards.guess')"
          :placeholder="t('gamesBoards.guess')"
        />
        <button :disabled="busy || !validWord(guess)">
          <Send :size="15" />
          {{ t('gamesBoards.send') }}
        </button>
        <small v-if="guess.trim() && !validWord(guess)" role="alert">{{
          t('games.drawUi.invalid')
        }}</small>
      </form>
      <p v-else-if="state.solved?.includes(meId) && room.phase === 'DRAW'" class="match-status">
        {{ t('gamesBoards.solved') }}
      </p>
      <p
        v-if="state.reason && (room.phase === 'REVEAL' || room.phase === 'FINISHED')"
        class="match-status"
      >
        {{ t('gamesBoards.reason.' + state.reason) }}
      </p>
    </div>
    <aside class="play-details">
      <div v-if="state.messages?.length" class="recent-guesses">
        <h3>{{ t('gamesBoards.guesses') }}</h3>
        <ul class="guess-feed" aria-live="polite">
          <li v-for="(m, i) in state.messages.slice(-12).reverse()" :key="i">
            <b>{{ name(m.player) }}</b>
            {{ m.correct ? t('gamesBoards.hit') : m.text || t('games.drawUi.missed') }}
          </li>
        </ul>
      </div>
      <h3>
        <Trophy :size="16" />
        {{ t(room.phase === 'FINISHED' ? 'games.drawUi.finalScore' : 'gamesBoards.scores') }}
      </h3>
      <ol class="scoreboard">
        <li v-for="(s, i) in state.scores" :key="s.player">
          <span>{{ i + 1 }}</span>
          <div>
            <b>{{ name(s.player) }}</b>
            <small>{{ t('gamesBoards.correctN', { n: s.correct }) }}</small>
          </div>
          <strong>{{ s.score }}</strong>
        </li>
      </ol>
      <details v-if="state.history?.length">
        <summary>{{ t('gamesBoards.roundHistory') }}</summary>
        <ol class="round-history">
          <li v-for="r in state.history" :key="r.turnNumber">
            {{ r.turnNumber }} · {{ (english && r.wordEn) || r.word || '—' }} · {{ name(r.artist) }}
          </li>
        </ol>
      </details>
    </aside>
    <GameConfirm
      v-if="confirm"
      :title="t(confirm === 'clear' ? 'gamesBoards.clear' : 'gamesBoards.skip')"
      :confirm-label="t(confirm === 'clear' ? 'gamesBoards.confirmClear' : 'gamesBoards.skip')"
      :busy="busy"
      :error="confirmFailed ? error : ''"
      @cancel="confirm = null"
      @confirm="confirmAction"
    >
      <p>{{ t(confirm === 'clear' ? 'games.drawUi.clearHint' : 'games.drawUi.skipHint') }}</p>
    </GameConfirm>
  </section>
</template>

<style scoped>
.board-head {
  flex-wrap: wrap;
}
.board-head .draw-timer {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 0.875rem;
  font-variant-numeric: tabular-nums;
}
.picker-block .word-form {
  margin-top: 0;
}
.prompt-options button {
  flex: 1 1 auto;
}
.board-head .urgent,
.word-form small {
  color: #a23523;
}
.word-form small {
  flex-basis: 100%;
}
.recent-guesses {
  grid-column: 1 / -1;
  min-width: 0;
}
.guess-feed {
  margin-top: 8px;
}
.swatches button {
  width: 34px;
  height: 36px;
}
.swatches button::after {
  width: 22px;
  height: 22px;
  margin: auto;
}
.drawing-tools output {
  width: 2ch;
  font-variant-numeric: tabular-nums;
}
@media (max-width: 640px) {
  .board-head {
    font-size: 0.875rem;
  }
  .drawing-tools {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .swatches,
  .drawing-tools label {
    grid-column: 1 / -1;
    justify-content: space-between;
  }
  .drawing-tools input {
    flex: 1;
    height: 36px;
  }
  .board-action,
  .word-form button {
    min-height: 42px;
  }
}
@media (max-width: 360px) {
  .board-head b svg {
    display: none;
  }
}
</style>
