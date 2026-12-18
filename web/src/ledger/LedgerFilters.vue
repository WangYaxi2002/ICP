<script setup lang="ts">
import { reactive, watch, ref } from 'vue'
import { CalendarRange, Filter, Search } from 'lucide-vue-next'
import { blankFilters, rangeDates, useLedgerLocale, type Filters, type Dictionary } from './model'
const props = defineProps<{ value: Filters; dict: Dictionary; full: boolean }>()
const emit = defineEmits<{ apply: [filters: Filters] }>()
const { t } = useLedgerLocale(),
  draft = reactive<Filters>({ ...props.value }),
  invalid = ref(false),
  open = ref(props.full)
watch(
  () => props.full,
  (value) => {
    open.value = value
  },
)
const period = ref('month')
function currentPeriod() {
  const period = ['month', 'previous', 'year', 'allDates'].find((key) => {
    const range = rangeDates(key)
    return range.from === props.value.from && range.to === props.value.to
  })
  return period || 'custom'
}
watch(
  () => props.value,
  (next) => {
    Object.assign(draft, next)
    period.value = currentPeriod()
    invalid.value = false
  },
  { immediate: true },
)
function changeRange(event: Event) {
  const key = (event.target as HTMLSelectElement).value
  period.value = key
  if (key === 'custom') {
    open.value = true
    return
  }
  Object.assign(draft, rangeDates(key))
  apply()
}
function apply() {
  if (draft.from && draft.to && draft.from > draft.to) {
    invalid.value = true
    return
  }
  invalid.value = false
  emit('apply', { ...draft, q: draft.q.trim() })
}
function reset() {
  Object.assign(draft, blankFilters())
  apply()
}
</script>
<template>
  <section class="lg-filters">
    <div class="lg-filter-head">
      <label class="lg-period"
        ><CalendarRange :size="15" /><select
          :value="period"
          :aria-label="t('range')"
          data-testid="ledger-period"
          @change="changeRange"
        >
          <option
            v-for="key in ['month', 'previous', 'year', 'allDates', 'custom']"
            :key="key"
            :value="key"
          >
            {{ t(key) }}
          </option>
        </select></label
      >
      <span class="lg-filter-summary" v-if="value.from || value.to"
        >{{ value.from || '…' }} – {{ value.to || '…' }}</span
      ><button
        class="lg-button lg-filter-toggle"
        :aria-expanded="open"
        data-testid="ledger-filter-toggle"
        @click="open = !open"
      >
        <Filter :size="14" />{{ t('filters') }}
      </button>
    </div>
    <form v-if="open" class="lg-filter-form" novalidate @submit.prevent="apply">
      <label class="lg-field"
        >{{ t('from')
        }}<input
          type="date"
          v-model="draft.from"
          data-testid="ledger-filter-from"
          @input="period = 'custom'"
      /></label>
      <label class="lg-field"
        >{{ t('to')
        }}<input
          type="date"
          v-model="draft.to"
          data-testid="ledger-filter-to"
          @input="period = 'custom'"
      /></label>
      <label class="lg-field"
        >{{ t('flow')
        }}<select v-model="draft.type" data-testid="ledger-filter-type">
          <option value="">{{ t('all') }}</option>
          <option v-for="f in ['EXPENSE', 'INCOME', 'TRANSFER']" :key="f" :value="f">
            {{ t(f) }}
          </option>
        </select></label
      >
      <label class="lg-field"
        >{{ t('account')
        }}<select v-model="draft.accountId" data-testid="ledger-filter-account">
          <option value="">{{ t('all') }}</option>
          <option v-for="a in dict.accounts" :key="a.id" :value="a.id">{{ a.name }}</option>
        </select></label
      >
      <label class="lg-field"
        >{{ t('category')
        }}<select v-model="draft.categoryId" data-testid="ledger-filter-category">
          <option value="">{{ t('all') }}</option>
          <option v-for="c in dict.categories" :key="c.id" :value="c.id">
            {{ c.name }} · {{ t(c.type) }}
          </option>
        </select></label
      >
      <label class="lg-field"
        >{{ t('project')
        }}<select v-model="draft.projectId" data-testid="ledger-filter-project">
          <option value="">{{ t('all') }}</option>
          <option value="none">{{ t('ungrouped') }}</option>
          <option v-for="p in dict.projects" :key="p.id" :value="p.id">{{ p.name }}</option>
        </select></label
      >
      <label class="lg-field"
        >{{ t('keyword')
        }}<input
          type="search"
          v-model="draft.q"
          data-testid="ledger-filter-q"
          :placeholder="t('searchNote')"
      /></label>
      <div class="lg-filter-buttons">
        <button type="submit" data-testid="ledger-filter-apply" class="lg-button lg-primary">
          <Search :size="14" />{{ t('apply') }}</button
        ><button class="lg-link" type="button" @click="reset">{{ t('reset') }}</button>
      </div>
      <p v-if="invalid" class="lg-error" role="alert">{{ t('dateRangeError') }}</p>
    </form>
  </section>
</template>
