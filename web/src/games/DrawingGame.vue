<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { Eraser, Palette, RefreshCw, Send, SkipForward, Trophy, Undo2 } from 'lucide-vue-next'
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
const props = defineProps<{ room: GameRoom; meId: string; busy: boolean }>()
const emit = defineEmits<{ act: [action: string, payload?: Record<string, unknown>] }>()
const { t, locale } = useI18n()
const state = computed(() => props.room.state as unknown as Drawing)
const english = computed(() => locale.value.startsWith('en'))
const artist = computed(() => state.value.artist === props.meId)
const painting = computed(() => artist.value && props.room.phase === 'DRAW')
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
const pointer = ref<number | null>(null),
  path = ref<XY[]>([]),
  svg = ref<SVGSVGElement>()
watch([() => props.room.id, () => props.room.phaseSeq], () => {
  prompt.value = ''
  guess.value = ''
  pointer.value = null
  path.value = []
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
  if (!painting.value || props.busy || pointer.value !== null || event.button !== 0 || !svg.value)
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
  if (painting.value) act('stroke', { points, color: color.value, width: width.value })
}
function cancel(event: PointerEvent) {
  if (pointer.value !== event.pointerId) return
  pointer.value = null
  path.value = []
}
function submitGuess() {
  const text = guess.value.trim()
  if (text && canGuess.value && !props.busy) {
    act('guess', { text })
    guess.value = ''
  }
}
const clearConfirm = ref(false)
watch(
  () => props.room.phaseSeq,
  () => {
    clearConfirm.value = false
  },
)
function clearCanvas() {
  if (clearConfirm.value) act('clear')
  clearConfirm.value = !clearConfirm.value
}
</script>
<template>
  <section class="match-workbench drawing-workbench" v-if="state.artist">
    <div class="board-plate sketch-plate">
      <div class="board-head">
        <b>
          <Palette :size="18" />
          {{ t('gamesBoards.canvas') }}
        </b>
        <span>{{ t('gamesBoards.turnN', { n: state.turnNumber, total: state.totalTurns }) }}</span>
      </div>
      <div class="prompt-strip" v-if="state.word">
        <small>
          {{ t(artist && room.phase === 'DRAW' ? 'gamesBoards.yourWord' : 'gamesBoards.answer') }}
        </small>
        <strong>{{ (english && state.wordEn) || state.word }}</strong>
      </div>
      <div v-if="room.phase === 'PICK' && artist" class="picker-block">
        <h3>{{ t('gamesBoards.chooseWord') }}</h3>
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
        <form class="word-form" @submit.prevent="act('choose', { word: prompt.trim() })">
          <input
            v-model="prompt"
            maxlength="32"
            :aria-label="t('gamesBoards.custom')"
            :placeholder="t('gamesBoards.custom')"
          />
          <button :disabled="busy || !prompt.trim()">{{ t('gamesBoards.use') }}</button>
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
            :style="{ '--paint': c }"
            @click="color = c"
          />
        </div>
        <label>
          {{ t('gamesBoards.pen') }}
          <input v-model.number="width" type="range" min="2" max="22" step="2" />
        </label>
        <button
          class="board-action"
          :disabled="busy || !state.strokes?.length"
          @click="act('undo')"
        >
          <Undo2 :size="16" />
          {{ t('gamesBoards.undo') }}
        </button>
        <button
          class="board-action"
          :disabled="busy || !state.strokes?.length"
          @click="clearCanvas"
        >
          <Eraser :size="16" />
          {{ t(clearConfirm ? 'gamesBoards.confirmClear' : 'gamesBoards.clear') }}
        </button>
      </div>
      <form v-if="canGuess" class="word-form" @submit.prevent="submitGuess">
        <input
          v-model="guess"
          maxlength="64"
          :aria-label="t('gamesBoards.guess')"
          :placeholder="t('gamesBoards.guess')"
        />
        <button :disabled="busy || !guess.trim()">
          <Send :size="15" />
          {{ t('gamesBoards.send') }}
        </button>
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
      <h3>
        <Trophy :size="16" />
        {{ t('gamesBoards.scores') }}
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
      <template v-if="state.messages?.length">
        <h3>{{ t('gamesBoards.guesses') }}</h3>
        <ul class="guess-feed">
          <li v-for="(m, i) in state.messages.slice(-12)" :key="i">
            <b>{{ name(m.player) }}</b>
            {{ m.correct ? t('gamesBoards.hit') : m.text }}
          </li>
        </ul>
      </template>
      <button
        v-if="['DRAW', 'PICK'].includes(room.phase) && (artist || room.hostId === meId)"
        class="board-action"
        :disabled="busy"
        @click="act('skip')"
      >
        <SkipForward :size="16" />
        {{ t('gamesBoards.skip') }}
      </button>
      <details v-if="state.history?.length">
        <summary>{{ t('gamesBoards.roundHistory') }}</summary>
        <ol class="round-history">
          <li v-for="r in state.history" :key="r.turnNumber">
            {{ r.turnNumber }} · {{ (english && r.wordEn) || r.word || '—' }} · {{ name(r.artist) }}
          </li>
        </ol>
      </details>
    </aside>
  </section>
</template>
