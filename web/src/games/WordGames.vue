<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { ArrowRight, Check, Clock3, Heart, Lightbulb, Star, Vote, Eye, Flag } from 'lucide-vue-next'
import type { GameRoom } from './model'
import GameConfirm from './GameConfirm.vue'
interface MindEntry {
  playerId: string
  word: string
}
interface SentenceEntry {
  authorId: string
  sentence: string
  likes: number
  likedByMe: boolean
  spotlight: boolean
}
interface WordState {
  round: number
  phase: string
  allowed: string[]
  players?: string[]
  submitted?: string[]
  myWord?: string | null
  entries?: unknown[]
  previous?: MindEntry[]
  votes?: string[]
  onlinePlayers?: string[]
  votesNeeded?: number
  finalWord?: string | null
  result?: string | null
  writers?: string[]
  participants?: string[]
  clueSubmitted?: string[]
  sentenceSubmitted?: string[]
  myCharacter?: string | null
  mySentence?: string | null
  clues?: { playerId: string; character: string }[]
  scores?: Record<string, number>
  spotlight?: string | null
}
const props = defineProps<{ room: GameRoom; meId: string; busy: boolean; error?: string }>()
const emit = defineEmits<{
  act: [type: string, payload?: Record<string, unknown>, done?: (ok: boolean) => void]
}>()
const { t, locale } = useI18n()
const state = computed(() => props.room.state as unknown as WordState)
const mind = computed(() => props.room.game === 'MIND_SYNC')
const phase = computed(() => state.value.phase || props.room.phase)
const draft = ref('')
const swapped = ref(false)
const validation = ref('')
const confirmAction = ref<'FINISH_GAME' | 'REVEAL' | null>(null)
const confirmFailed = ref(false)
const now = ref(Date.now())
const timer = window.setInterval(() => {
  now.value = Date.now()
}, 1000)
onUnmounted(() => window.clearInterval(timer))
watch([() => props.room.id, () => state.value.round, phase], () => {
  draft.value = ''
  validation.value = ''
  swapped.value = false
  confirmAction.value = null
})
watch(draft, () => (validation.value = ''))
watch(confirmAction, () => (confirmFailed.value = false))
const remaining = computed(() => {
  if (phase.value !== 'WRITING' || !props.room.deadlineAt) return ''
  const seconds = Math.max(0, Math.ceil((Date.parse(props.room.deadlineAt) - now.value) / 1000))
  return Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0')
})
const allowed = (action: string) => state.value.allowed?.includes(action) === true
const mindAnswers = computed(() => (state.value.entries || []) as MindEntry[])
const sentences = computed(() => (state.value.entries || []) as SentenceEntry[])
const clues = computed(() =>
  swapped.value ? [...(state.value.clues || [])].reverse() : state.value.clues || [],
)
const scores = computed(() => Object.entries(state.value.scores || {}).sort((a, b) => b[1] - a[1]))
function name(id: string) {
  return props.room.members.find((m) => m.id === id)?.name || t('gamesBoards.formerPlayer')
}
const entry = computed(() => {
  const s = state.value
  if (props.room.status === 'FINISHED') return
  switch (phase.value) {
    case 'WORD_ENTRY':
      return {
        action: 'SUBMIT_WORD',
        field: 'word',
        max: 48,
        label: 'games.word.yourWord',
        mine: s.myWord,
        submitted: s.submitted,
        participants: s.players,
      }
    case 'CLUE_ENTRY':
      return {
        action: 'SUBMIT_CHAR',
        field: 'character',
        max: 1,
        label: 'games.sentence.letter',
        mine: s.myCharacter,
        submitted: s.clueSubmitted,
        participants: s.writers,
      }
    case 'WRITING':
      return {
        action: 'SUBMIT_SENTENCE',
        field: 'sentence',
        max: 500,
        label: 'games.sentence.yourLine',
        mine: s.mySentence,
        submitted: s.sentenceSubmitted,
        participants: s.participants,
      }
  }
})
const title = computed(() => {
  if (props.room.status === 'FINISHED')
    return mind.value ? 'games.word.finished' : 'games.sentence.finished'
  if (!entry.value) return mind.value ? 'games.word.reveal' : 'games.sentence.revealTitle'
  if (entry.value.mine) return 'games.wordUi.waiting'
  if (!allowed(entry.value.action)) return 'games.wordUi.watching'
  if (mind.value) return 'games.word.enter'
  return phase.value === 'CLUE_ENTRY' ? 'games.sentence.clueTitle' : 'games.sentence.writeTitle'
})
const text = computed(() => draft.value.trim().normalize('NFC'))
const length = computed(() => Array.from(text.value).length)
const missing = computed(
  () => (state.value.participants?.length || 0) - (state.value.sentenceSubmitted?.length || 0),
)

function submit() {
  const form = entry.value
  if (!form || !allowed(form.action) || props.busy) return
  if (!text.value) validation.value = 'games.validation.required'
  else if (form.field === 'character' && !/^\p{L}$/u.test(text.value))
    validation.value = 'games.validation.oneLetter'
  else if (length.value > form.max) validation.value = 'games.wordUi.tooLong'
  else if (/\p{Cc}/u.test(text.value)) validation.value = 'games.wordUi.singleLine'
  else if (form.field === 'sentence' && !fitsClues(text.value))
    validation.value =
      clues.value[0]?.character === clues.value[1]?.character
        ? 'games.errors.SENTENCE_ENDPOINTS'
        : 'games.wordUi.endpoints'
  else emit('act', form.action, { [form.field]: text.value })
}

// Match WordChainRules.fits: ignore punctuation and whitespace, and allow either order.
function fitsClues(sentence: string) {
  const letters = Array.from(sentence.replace(/[\p{P}\s]/gu, ''))
  const [a, b] = clues.value
  if (!a || !b || letters.length < 2) return false
  const first = letters[0],
    last = letters.at(-1)
  return (
    (first === a.character && last === b.character) ||
    (first === b.character && last === a.character)
  )
}

function confirm() {
  const action = confirmAction.value
  if (!action || !allowed(action) || props.busy) return
  emit('act', action, {}, (ok) => {
    if (ok) confirmAction.value = null
    else confirmFailed.value = true
  })
}
const format = (n: number) => new Intl.NumberFormat(locale.value).format(n)
</script>
<template>
  <section class="game-panel game-play" data-testid="game-panel">
    <div class="game-stage-meta">
      <Lightbulb :size="15" />{{ t('games.round', { n: format(state.round || 1) }) }}
      <span v-if="remaining" class="game-badge" role="timer">
        <Clock3 :size="13" />{{ remaining }}
      </span>
      <span v-if="entry" class="word-progress" role="status">
        {{
          t('games.progress', {
            n: entry.submitted?.length || 0,
            total: entry.participants?.length || 0,
          })
        }}
      </span>
    </div>
    <h2 aria-live="polite">{{ t(title) }}</h2>
    <div v-if="clues.length" class="game-letter-pair">
      <template v-for="(clue, index) in clues" :key="clue.playerId">
        <ArrowRight v-if="index" :size="18" /><strong>{{ clue.character }}</strong>
      </template>
      <button
        v-if="allowed('SUBMIT_SENTENCE')"
        class="game-btn compact"
        :disabled="busy"
        @click="swapped = !swapped"
      >
        {{ t('games.sentence.swap') }}
      </button>
    </div>
    <template v-if="entry">
      <template v-if="mind">
        <p v-if="allowed('SUBMIT_WORD')" class="game-muted">
          {{ t(state.previous?.length ? 'games.word.associate' : 'games.word.hint') }}
        </p>
        <p v-else-if="state.previous?.length" class="game-muted">
          {{ t('games.wordUi.previous') }}
        </p>
        <ul v-if="state.previous?.length" class="game-answers">
          <li v-for="answer in state.previous" :key="answer.playerId" class="game-answer">
            <small>{{ name(answer.playerId) }}</small>
            <strong>{{ answer.word }}</strong>
          </li>
        </ul>
      </template>
      <template v-else-if="phase === 'CLUE_ENTRY'">
        <p v-if="!entry.mine" class="game-muted" role="status">
          {{
            t(
              state.participants?.includes(meId) && !allowed('SUBMIT_CHAR')
                ? 'games.wordUi.enrolled'
                : 'games.sentence.clueHint',
            )
          }}
        </p>
      </template>
      <template v-else>
        <p v-if="!entry.mine" class="game-muted">{{ t('games.sentence.writeHint') }}</p>
        <p
          v-if="!room.deadlineAt && !entry.submitted?.length"
          class="game-rule-summary game-small"
          role="status"
        >
          {{ t('games.wordUi.overtime') }}
        </p>
      </template>
      <form v-if="allowed(entry.action)" class="game-form" @submit.prevent="submit">
        <label class="game-field">
          <span class="game-result-line">
            {{ t(entry.label) }}
            <small :class="{ 'word-error': length > entry.max }"
              >{{ length }} / {{ entry.max }}</small
            >
          </span>
          <textarea
            v-if="phase === 'WRITING'"
            v-model="draft"
            data-testid="game-line"
            :placeholder="clues.map((c) => c.character).join('…')"
            :aria-invalid="!!validation"
            :aria-describedby="validation ? 'word-error' : undefined"
            :readonly="busy"
          />
          <input
            v-else
            v-model="draft"
            data-testid="game-word"
            autocomplete="off"
            :aria-invalid="!!validation"
            :aria-describedby="validation ? 'word-error' : undefined"
            :readonly="busy"
          />
        </label>
        <p v-if="validation" id="word-error" class="word-error game-small" role="alert">
          {{
            t(validation, { max: entry.max, first: clues[0]?.character, last: clues[1]?.character })
          }}
        </p>
        <button data-testid="game-submit" class="primary" :disabled="busy">
          {{ t('games.submit') }}
        </button>
      </form>
      <p v-else-if="entry.mine" class="word-submission game-piece game-small" role="status">
        <Check :size="16" />{{ t('games.word.mySubmitted', { text: entry.mine }) }}
      </p>
      <div v-if="allowed('JOIN_WRITING') || allowed('REVEAL')" class="game-actions">
        <button
          v-if="allowed('JOIN_WRITING')"
          data-testid="game-enroll"
          class="primary"
          :disabled="busy"
          @click="emit('act', 'JOIN_WRITING', {})"
        >
          {{ t('games.sentence.enroll') }}
        </button>
        <button
          v-if="allowed('REVEAL')"
          data-testid="game-reveal"
          class="game-btn"
          :disabled="busy"
          @click="confirmAction = 'REVEAL'"
        >
          <Eye :size="15" />{{ t('games.sentence.earlyReveal') }}
        </button>
      </div>
    </template>
    <template v-else-if="mind">
      <div v-if="state.finalWord" class="game-letter-pair">
        <strong>{{ state.finalWord }}</strong>
      </div>
      <p v-if="state.result" class="game-muted">{{ t('games.word.result.' + state.result) }}</p>
      <ul v-if="mindAnswers.length" class="game-answers">
        <li v-for="answer in mindAnswers" :key="answer.playerId" class="game-answer">
          <small>{{ name(answer.playerId) }}</small>
          <strong>{{ answer.word }}</strong>
        </li>
      </ul>
      <template v-if="phase === 'WORD_REVEAL'">
        <p class="game-rule-summary game-small" role="status">
          {{
            t('games.word.voteCount', {
              votes: state.votes?.length || 0,
              needed: state.votesNeeded || 1,
            })
          }}
        </p>
        <p v-if="allowed('NEXT_ROUND')" class="game-muted">{{ t('games.wordUi.voteHint') }}</p>
      </template>
    </template>
    <template v-else>
      <p v-if="sentences.length" class="game-muted">{{ t('games.wordUi.scoring') }}</p>
      <ul v-if="sentences.length" class="game-answers">
        <li v-for="entry in sentences" :key="entry.authorId" class="game-answer">
          <small>{{ name(entry.authorId) }}</small
          ><strong>{{ entry.sentence }}</strong>
          <div class="game-actions">
            <button
              v-if="allowed('LIKE') && entry.authorId !== meId && !entry.likedByMe"
              class="game-btn compact"
              :disabled="busy"
              @click="emit('act', 'LIKE', { authorId: entry.authorId })"
            >
              <Heart :size="13" />{{ t('games.sentence.like', { n: entry.likes }) }}
            </button>
            <span v-else class="game-badge">
              <Heart :size="13" :fill="entry.likedByMe ? 'currentColor' : 'none'" />
              {{
                entry.likedByMe
                  ? t('games.wordUi.liked', { n: format(entry.likes) })
                  : format(entry.likes)
              }}
            </span>
            <button
              v-if="allowed('SPOTLIGHT') && !entry.spotlight && entry.authorId !== meId"
              class="game-btn compact"
              :disabled="busy"
              @click="emit('act', 'SPOTLIGHT', { authorId: entry.authorId })"
            >
              <Star :size="13" />{{ t('games.sentence.highlight') }}
            </button>
            <span v-if="entry.spotlight" class="game-badge"
              ><Star :size="13" />{{ t('games.sentence.highlighted') }}</span
            >
          </div>
        </li>
      </ul>
      <div v-if="scores.length" class="game-history">
        <h3>{{ t('games.sentence.scoreboard') }}</h3>
        <div v-for="[id, score] in scores" :key="id" class="game-result-line">
          <span class="game-small">{{ name(id) }}</span
          ><strong>{{ format(score) }}</strong>
        </div>
      </div>
    </template>
    <div v-if="allowed('AGREE') || allowed('NEXT_ROUND')" class="game-actions word-actions">
      <button
        v-if="allowed('AGREE')"
        class="game-btn"
        :disabled="busy"
        data-testid="game-agree"
        @click="emit('act', 'AGREE', {})"
      >
        <Vote :size="16" />{{ t('games.word.agree') }}
      </button>
      <span
        v-else-if="state.votes?.includes(meId)"
        class="game-piece game-small word-voted"
        role="status"
      >
        <Check :size="16" />{{ t('games.wordUi.voted') }}
      </span>
      <button
        v-if="allowed('NEXT_ROUND')"
        :disabled="busy"
        class="primary"
        data-testid="game-next"
        @click="emit('act', 'NEXT_ROUND', {})"
      >
        {{ t('games.nextRound') }}<ArrowRight :size="16" />
      </button>
    </div>
    <div v-if="allowed('FINISH_GAME')" class="game-history">
      <button
        class="game-btn danger"
        :disabled="busy"
        data-testid="game-end"
        @click="confirmAction = 'FINISH_GAME'"
      >
        <Flag :size="15" />{{ t('games.endGame') }}
      </button>
    </div>
    <GameConfirm
      v-if="confirmAction && allowed(confirmAction)"
      :title="t(confirmAction === 'REVEAL' ? 'games.sentence.earlyReveal' : 'games.endGame')"
      :confirm-label="
        t(confirmAction === 'REVEAL' ? 'games.sentence.earlyReveal' : 'games.confirmEnd')
      "
      :confirm-test-id="confirmAction === 'REVEAL' ? 'game-confirm-reveal' : 'game-confirm-end'"
      :busy="busy"
      :error="confirmFailed ? error : ''"
      @cancel="confirmAction = null"
      @confirm="confirm"
    >
      <p v-if="confirmAction === 'REVEAL'">{{ t('games.wordUi.revealHint', { n: missing }) }}</p>
      <p v-else>{{ t('games.wordUi.finishHint') }} {{ t('games.endHint') }}</p>
    </GameConfirm>
  </section>
</template>

<style scoped>
.game-stage-meta,
.game-letter-pair {
  flex-wrap: wrap;
}
.word-progress {
  margin-left: auto;
}
.game-letter-pair strong,
.game-result-line,
.word-submission {
  min-width: 0;
  overflow-wrap: anywhere;
}
.word-submission {
  background: #e9f7f1;
  color: #27704e;
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: 8px;
}
.word-submission svg {
  flex-shrink: 0;
}
.word-voted {
  justify-content: center;
  min-height: 42px;
  color: #27704e;
}
.word-error {
  color: #9f3838;
}
.game-field [aria-invalid='true'] {
  border-color: #b44b4b;
}
@media (max-width: 500px) {
  .game-form .primary,
  .word-actions > * {
    width: 100%;
  }
}
</style>
