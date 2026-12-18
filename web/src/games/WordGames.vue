<script setup lang="ts">
import { computed, ref, watch, onUnmounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { ArrowRight, Check, Clock3, Heart, Lightbulb, Star, Vote, Eye, Flag } from 'lucide-vue-next'
import type { GameRoom } from './model'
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
const props = defineProps<{ room: GameRoom; meId: string; busy: boolean }>()
const emit = defineEmits<{ act: [type: string, payload?: Record<string, unknown>] }>()
const { t, locale } = useI18n()
const state = computed(() => props.room.state as unknown as WordState)
const mind = computed(() => props.room.game === 'MIND_SYNC')
const phase = computed(() => state.value.phase || props.room.phase)
const draft = ref(''),
  swapped = ref(false),
  validation = ref(''),
  now = ref(Date.now())
const timer = window.setInterval(() => {
  now.value = Date.now()
}, 1000)
onUnmounted(() => window.clearInterval(timer))
watch([() => props.room.id, () => state.value.round, phase], () => {
  draft.value = ''
  validation.value = ''
  swapped.value = false
})
const remaining = computed(() => {
  if (!props.room.deadlineAt) return ''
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
  return props.room.members.find((m) => m.id === id)?.name || id
}
function submit(type: 'SUBMIT_WORD' | 'SUBMIT_CHAR' | 'SUBMIT_SENTENCE') {
  validation.value = ''
  const text = draft.value.trim()
  if (!text) {
    validation.value = 'required'
    return
  }
  if (type === 'SUBMIT_CHAR' && !/^\p{L}$/u.test(text)) {
    validation.value = 'oneLetter'
    return
  }
  const field = { SUBMIT_WORD: 'word', SUBMIT_CHAR: 'character', SUBMIT_SENTENCE: 'sentence' }[type]
  emit('act', type, { [field]: text })
}
const format = (n: number) => new Intl.NumberFormat(locale.value).format(n)
</script>
<template>
  <section class="game-panel game-play" data-testid="game-panel">
    <div class="game-stage-meta">
      <Lightbulb :size="15" />{{ t('games.round', { n: format(state.round || 1) }) }}
      <span v-if="remaining && phase === 'WRITING'" class="game-badge"
        ><Clock3 :size="13" />{{ remaining }}</span
      >
    </div>
    <template v-if="mind">
      <h2>
        {{
          t(
            'games.word.' +
              (room.status === 'FINISHED'
                ? 'finished'
                : phase === 'WORD_ENTRY'
                  ? 'enter'
                  : 'reveal'),
          )
        }}
      </h2>
      <div v-if="room.status === 'FINISHED' && state.finalWord" class="game-letter-pair">
        <strong>{{ state.finalWord }}</strong>
      </div>
      <p v-if="room.status === 'FINISHED' && state.result" class="game-muted">
        {{ t('games.word.result.' + state.result) }}
      </p>
      <div v-if="phase === 'WORD_ENTRY'">
        <p class="game-muted">
          {{ t(state.previous?.length ? 'games.word.associate' : 'games.word.hint') }}
        </p>
        <ul v-if="state.previous?.length" class="game-answers">
          <li v-for="entry in state.previous" :key="entry.playerId" class="game-answer">
            <small>{{ name(entry.playerId) }}</small
            ><strong>{{ entry.word }}</strong>
          </li>
        </ul>
        <form
          v-if="allowed('SUBMIT_WORD')"
          class="game-form"
          @submit.prevent="submit('SUBMIT_WORD')"
        >
          <label class="game-field"
            >{{ t('games.word.yourWord')
            }}<input
              v-model="draft"
              data-testid="game-word"
              autocomplete="off"
              maxlength="48" /></label
          ><button data-testid="game-submit" class="primary" :disabled="busy">
            {{ t('games.submit') }}
          </button>
        </form>
        <p v-else-if="state.myWord" class="game-piece game-small">
          <Check :size="14" />{{ t('games.word.mySubmitted', { text: state.myWord }) }}
        </p>
        <p class="game-rule-summary game-small">
          {{
            t('games.progress', {
              n: state.submitted?.length || 0,
              total: state.players?.length || 0,
            })
          }}
        </p>
      </div>
      <template v-if="phase === 'WORD_REVEAL' || room.status === 'FINISHED'">
        <ul v-if="mindAnswers.length" class="game-answers">
          <li v-for="entry in mindAnswers" :key="entry.playerId" class="game-answer">
            <small>{{ name(entry.playerId) }}</small
            ><strong>{{ entry.word }}</strong>
          </li>
        </ul>
        <p v-if="room.status !== 'FINISHED'" class="game-rule-summary game-small">
          {{
            t('games.word.voteCount', {
              votes: state.votes?.length || 0,
              needed: state.votesNeeded || 1,
            })
          }}
        </p>
        <div class="game-actions">
          <button
            v-if="allowed('AGREE')"
            class="game-btn"
            :disabled="busy"
            data-testid="game-agree"
            @click="emit('act', 'AGREE', {})"
          >
            <Vote :size="16" />{{ t('games.word.agree') }}</button
          ><button
            v-if="allowed('NEXT_ROUND')"
            class="primary"
            :disabled="busy"
            data-testid="game-next"
            @click="emit('act', 'NEXT_ROUND', {})"
          >
            {{ t('games.nextRound') }}<ArrowRight :size="16" />
          </button>
        </div>
      </template>
    </template>
    <template v-else>
      <h2>
        {{
          t(
            'games.sentence.' +
              (room.status === 'FINISHED'
                ? 'finished'
                : phase === 'CLUE_ENTRY'
                  ? 'clueTitle'
                  : phase === 'WRITING'
                    ? 'writeTitle'
                    : 'revealTitle'),
          )
        }}
      </h2>
      <div v-if="room.status !== 'FINISHED' && phase === 'CLUE_ENTRY'">
        <p class="game-muted">{{ t('games.sentence.clueHint') }}</p>
        <form
          v-if="allowed('SUBMIT_CHAR')"
          class="game-form"
          @submit.prevent="submit('SUBMIT_CHAR')"
        >
          <label class="game-field"
            >{{ t('games.sentence.letter')
            }}<input v-model="draft" data-testid="game-word" autocomplete="off" /></label
          ><button class="primary" data-testid="game-submit" :disabled="busy">
            {{ t('games.submit') }}
          </button>
        </form>
        <p v-else-if="state.myCharacter" class="game-piece game-small">
          <Check :size="15" />{{ t('games.word.mySubmitted', { text: state.myCharacter }) }}
        </p>
        <p class="game-rule-summary game-small">
          {{
            t('games.progress', {
              n: state.clueSubmitted?.length || 0,
              total: state.writers?.length || 0,
            })
          }}
        </p>
      </div>
      <div v-if="clues.length" class="game-letter-pair">
        <template v-for="(clue, index) in clues" :key="clue.playerId"
          ><ArrowRight v-if="index" :size="18" /><strong>{{ clue.character }}</strong></template
        ><button
          v-if="phase === 'WRITING' && room.status !== 'FINISHED'"
          class="game-btn compact"
          @click="swapped = !swapped"
        >
          {{ t('games.sentence.swap') }}
        </button>
      </div>
      <template v-if="phase === 'WRITING' && room.status !== 'FINISHED'"
        ><p class="game-muted">{{ t('games.sentence.writeHint') }}</p>
        <form
          v-if="allowed('SUBMIT_SENTENCE')"
          class="game-form"
          @submit.prevent="submit('SUBMIT_SENTENCE')"
        >
          <label class="game-field"
            >{{ t('games.sentence.yourLine')
            }}<textarea v-model="draft" data-testid="game-line" maxlength="500" /></label
          ><button data-testid="game-submit" class="primary" :disabled="busy">
            {{ t('games.submit') }}
          </button>
        </form>
        <p v-else-if="state.mySentence" class="game-piece game-small">
          <Check :size="14" />{{ t('games.word.mySubmitted', { text: state.mySentence }) }}
        </p>
        <p class="game-rule-summary game-small">
          {{
            t('games.progress', {
              n: state.sentenceSubmitted?.length || 0,
              total: state.participants?.length || 0,
            })
          }}
        </p>
      </template>
      <div class="game-actions">
        <button
          v-if="allowed('JOIN_WRITING')"
          data-testid="game-enroll"
          class="game-btn"
          :disabled="busy"
          @click="emit('act', 'JOIN_WRITING', {})"
        >
          {{ t('games.sentence.enroll') }}</button
        ><button
          v-if="allowed('REVEAL')"
          data-testid="game-reveal"
          class="game-btn"
          :disabled="busy"
          @click="emit('act', 'REVEAL', {})"
        >
          <Eye :size="15" />{{ t('games.sentence.earlyReveal') }}
        </button>
      </div>
      <ul
        v-if="(phase === 'SENTENCE_REVEAL' || room.status === 'FINISHED') && sentences.length"
        class="game-answers"
      >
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
            <span v-else class="game-badge"><Heart :size="13" />{{ format(entry.likes) }}</span>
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
      <div v-if="allowed('NEXT_ROUND')" class="game-actions">
        <button
          class="primary"
          :disabled="busy"
          data-testid="game-next"
          @click="emit('act', 'NEXT_ROUND', {})"
        >
          {{ t('games.nextRound') }}<ArrowRight :size="16" />
        </button>
      </div>
    </template>
    <p v-if="validation" role="alert" class="notice error">
      {{ t('games.validation.' + validation) }}
    </p>
    <details v-if="allowed('FINISH_GAME')" class="game-history">
      <summary>{{ t('games.endGame') }}</summary>
      <p class="game-small">{{ t('games.endHint') }}</p>
      <button
        class="game-btn danger compact"
        :disabled="busy"
        @click="emit('act', 'FINISH_GAME', {})"
      >
        <Flag :size="13" />{{ t('games.confirmEnd') }}
      </button>
    </details>
  </section>
</template>
