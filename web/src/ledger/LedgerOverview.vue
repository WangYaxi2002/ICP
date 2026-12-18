<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  ArrowDownLeft,
  ArrowRight,
  ArrowUpRight,
  FolderKanban,
  Layers3,
  Scale,
  Wallet,
} from 'lucide-vue-next'
import EntriesList from './EntriesList.vue'
import LedgerTrend from './LedgerTrend.vue'
import { useLedgerLocale, type Stats, type Dictionary, type Entry, type Tab } from './model'
const props = defineProps<{ stats: Stats; dict: Dictionary; recent: Entry[]; writable: boolean }>()
const emit = defineEmits<{ navigate: [tab: Tab]; newAccount: [] }>()
const { t, money, num } = useLedgerLocale()
const group = ref<'EXPENSE' | 'INCOME'>('EXPENSE')
const totals = computed(() => props.stats.accounts.reduce((s, a) => s + Number(a.balance), 0))
const breakdown = computed(() =>
  props.stats.categories
    .filter(
      (c) => c.type === group.value && Number(group.value === 'EXPENSE' ? c.expense : c.income) > 0,
    )
    .map((c) => ({
      id: c.id,
      name: c.name,
      value: Number(group.value === 'EXPENSE' ? c.expense : c.income),
    }))
    .sort((a, b) => b.value - a.value),
)
const groupTotal = computed(() => breakdown.value.reduce((sum, c) => sum + c.value, 0))
const projectActivity = computed(() =>
  props.stats.projects.filter((p) => p.income > 0 || p.expense > 0),
)
const cards = computed(() => [
  { key: 'periodIncome', value: props.stats.income, icon: ArrowDownLeft, color: 'in' },
  { key: 'periodExpense', value: props.stats.expense, icon: ArrowUpRight, color: 'out' },
  { key: 'periodNet', value: props.stats.net, icon: Scale, color: 'net' },
  { key: 'balanceTotal', value: totals.value, icon: Wallet, color: 'balance' },
])
</script>
<template>
  <div class="lg-metrics">
    <article
      v-for="card in cards"
      :key="card.key"
      class="lg-metric"
      :class="'lg-metric-' + card.color"
    >
      <div>
        <span>{{ t(card.key) }}</span
        ><i><component :is="card.icon" :size="17" /></i>
      </div>
      <strong>{{ money(card.value) }}</strong
      ><small v-if="card.color === 'balance'">{{ t('allPeriod') }}</small>
    </article>
  </div>
  <div class="lg-charts">
    <LedgerTrend :stats="stats" />
    <section class="lg-panel">
      <header class="lg-panel-head">
        <h2><Layers3 :size="17" />{{ t('breakdown') }}</h2>
        <select v-model="group" class="lg-mini-select" :aria-label="t('groupType')">
          <option value="EXPENSE">{{ t('EXPENSE') }}</option>
          <option value="INCOME">{{ t('INCOME') }}</option>
        </select>
      </header>
      <div v-if="breakdown.length" class="lg-distribution" :data-flow="group">
        <div v-for="item in breakdown" :key="item.id || 'none'">
          <div class="lg-distribution-line">
            <span>{{ item.name || t('uncategorized') }}</span
            ><strong
              >{{ money(item.value) }}
              <small>{{ num((100 * item.value) / groupTotal) }}%</small></strong
            >
          </div>
          <div class="lg-track">
            <i :style="{ width: (item.value / groupTotal) * 100 + '%' }"></i>
          </div>
        </div>
      </div>
      <div v-else class="lg-empty lg-chart-placeholder">
        <Layers3 :size="25" />
        <p>{{ t('noBreakdown') }}</p>
      </div>
    </section>
  </div>
  <section class="lg-panel">
    <header class="lg-panel-head">
      <h2>{{ t('recent') }}</h2>
      <button class="lg-link" @click="emit('navigate', 'entries')">
        {{ t('viewAll') }}<ArrowRight :size="14" />
      </button>
    </header>
    <EntriesList :rows="recent" :dict="dict" :writable="false" compact />
  </section>
  <div class="lg-charts">
    <section class="lg-panel">
      <header class="lg-panel-head">
        <h2><Wallet :size="17" />{{ t('balanceByAccount') }}</h2>
        <button class="lg-link" @click="emit('navigate', 'dictionaries')">
          {{ t('viewAll') }}<ArrowRight :size="14" />
        </button>
      </header>
      <div v-if="stats.accounts.length" class="lg-balance-list">
        <div v-for="a in stats.accounts" :key="a.id">
          <span
            >{{ a.name }} <small v-if="a.archived">{{ t('archived') }}</small></span
          ><strong>{{ money(a.balance) }}</strong>
        </div>
      </div>
      <div v-else class="lg-empty">
        <Wallet :size="24" />
        <p>{{ t('noAccounts') }}</p>
        <button v-if="writable" class="lg-link" @click="emit('newAccount')">
          {{ t('newAccount') }}
        </button>
      </div>
    </section>
    <section class="lg-panel">
      <header class="lg-panel-head">
        <h2><FolderKanban :size="17" />{{ t('projectReport') }}</h2>
        <button class="lg-link" @click="emit('navigate', 'projects')">
          {{ t('viewAll') }}<ArrowRight :size="14" />
        </button>
      </header>
      <div v-if="projectActivity.length" class="lg-balance-list">
        <div v-for="p in projectActivity" :key="p.id || 'none'">
          <span
            >{{ p.name || t('ungrouped') }}
            <small v-if="p.archived">{{ t('archived') }}</small></span
          ><strong>{{ money(p.net) }}</strong>
        </div>
      </div>
      <div v-else class="lg-empty">
        <FolderKanban :size="24" />
        <p>{{ t('noProjectStats') }}</p>
      </div>
    </section>
  </div>
</template>
