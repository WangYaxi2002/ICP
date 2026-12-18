<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { Medal } from 'lucide-vue-next'
import type { GameReport } from './model'
import GomokuReplay from './GomokuReplay.vue'
import { useGameCatalog } from './useGameCatalog'
const props = defineProps<{ reports: GameReport[]; loading: boolean; error: string }>()
defineEmits<{ retry: [] }>()
const { t, locale } = useI18n()
const { gameName, enabled } = useGameCatalog()
const visibleReports = computed(() => props.reports.filter((r) => enabled(r.game)))
function name(report: GameReport, id: unknown) {
  return typeof id === 'string' ? report.names?.[id] || t('gamesBoards.formerPlayer') : '—'
}
function standings(report: GameReport): { player: string; score: number }[] {
  const scores = report.data.scores
  if (Array.isArray(scores))
    return scores.filter((x) => typeof x?.player === 'string' && typeof x?.score === 'number')
  if (scores && typeof scores === 'object')
    return Object.entries(scores)
      .filter(([, n]) => typeof n === 'number')
      .map(([player, score]) => ({ player, score: score as number }))
      .sort((a, b) => b.score - a.score)
  return []
}
function words(report: GameReport): { playerId: string; word: string }[] {
  return Array.isArray(report.data.words)
    ? report.data.words.filter(
        (w) => typeof w?.word === 'string' && typeof w?.playerId === 'string',
      )
    : []
}
const formatDate = computed(
  () => new Intl.DateTimeFormat(locale.value, { dateStyle: 'medium', timeStyle: 'short' }),
)
</script>
<template>
  <div v-if="error" role="alert" class="notice error">
    {{ error }}
    <button class="text-button" @click="$emit('retry')">{{ t('general.retry') }}</button>
  </div>
  <p v-else-if="!visibleReports.length" class="game-small game-report-empty" role="status">
    {{ t(loading ? 'general.loading' : 'games.noReports') }}
  </p>
  <article v-for="r in visibleReports" :key="r.id" class="game-report-entry">
    <header class="game-result-line">
      <h3>{{ r.roomName || gameName(r.game) }}</h3>
      <small>{{ formatDate.format(new Date(r.createdAt)) }}</small>
    </header>
    <p v-if="r.roomName" class="game-small">{{ gameName(r.game) }}</p>
    <template v-if="r.game === 'MIND_SYNC'"
      ><strong>{{
        t('games.report.word', { round: r.data.round || 1, word: r.data.finalWord || '—' })
      }}</strong>
      <p v-if="r.data.result" class="game-small">
        {{ t('games.word.result.' + String(r.data.result)) }}
      </p>
      <div v-if="words(r).length" class="game-report-tags">
        <span v-for="row in words(r)" :key="row.playerId" class="game-badge"
          >{{ name(r, row.playerId) }} · {{ row.word }}</span
        >
      </div>
    </template>
    <template v-else-if="r.game === 'GOMOKU'"
      ><strong>{{
        r.data.winner
          ? t('gamesBoards.winner', { name: name(r, r.data.winner) })
          : t('gamesBoards.reason.' + String(r.data.reason))
      }}</strong>
      <GomokuReplay :data="r.data" :names="r.names || {}" />
    </template>
    <template v-else>
      <p class="game-small">
        {{
          r.game === 'WORD_CHAIN'
            ? t('games.round', { n: r.data.round || 1 })
            : t('games.report.turns', {
                n: Array.isArray(r.data.history) ? r.data.history.length : 0,
              })
        }}
      </p>
      <ol v-if="standings(r).length" class="game-rankings">
        <li v-for="(row, index) in standings(r)" :key="row.player">
          <span class="game-section-title"
            ><Medal v-if="!index" :size="14" />{{ name(r, row.player) }}</span
          ><strong>{{ t('games.report.points', { n: row.score }) }}</strong>
        </li>
      </ol>
    </template>
  </article>
</template>
