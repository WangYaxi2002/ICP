<script setup lang="ts">
import { ArrowDownLeft, ArrowLeftRight, ArrowUpRight, Inbox, Pencil, Trash2 } from 'lucide-vue-next'
import { useLedgerLocale, type Entry, type Dictionary } from './model'
const props = withDefaults(
  defineProps<{ rows: Entry[]; dict: Dictionary; writable: boolean; compact?: boolean }>(),
  { compact: false },
)
const emit = defineEmits<{ edit: [row: Entry]; remove: [row: Entry] }>()
const { t, date, money } = useLedgerLocale()
const icons = { INCOME: ArrowDownLeft, EXPENSE: ArrowUpRight, TRANSFER: ArrowLeftRight }
function name(kind: keyof Dictionary, id: string | null) {
  return id ? props.dict[kind].find((i) => i.id === id)?.name : undefined
}
</script>
<template>
  <div v-if="rows.length" class="lg-table-wrap">
    <table class="lg-table lg-entries" :class="{ compact }">
      <thead>
        <tr>
          <th>{{ t('date') }}</th>
          <th>{{ t('flow') }}</th>
          <th>{{ t('account') }}</th>
          <th>{{ t('project') }}</th>
          <th>{{ t('note') }}</th>
          <th class="lg-number">{{ t('amount') }}</th>
          <th v-if="writable && !compact">{{ t('actions') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.id" :data-testid="'ledger-entry-row-' + row.id">
          <td :data-label="t('date')">
            <time>{{ date(row.date) }}</time>
          </td>
          <td :data-label="t('flow')">
            <span class="lg-flow" :class="'lg-' + row.type"
              ><component :is="icons[row.type]" :size="13" />{{ t(row.type) }}</span
            ><small v-if="row.type !== 'TRANSFER'">{{
              name('categories', row.categoryId) || t('uncategorized')
            }}</small>
          </td>
          <td :data-label="t('account')">
            {{ name('accounts', row.accountId) || '—'
            }}<template v-if="row.toAccountId">
              → {{ name('accounts', row.toAccountId) || '—' }}</template
            >
          </td>
          <td :data-label="t('project')">
            {{ name('projects', row.projectId) || t('ungrouped') }}
          </td>
          <td class="lg-note-cell" :data-label="t('note')">{{ row.note || '—' }}</td>
          <td class="lg-number" :data-label="t('amount')">
            <b :class="'lg-amt-' + row.type"
              >{{ row.type === 'EXPENSE' ? '−' : row.type === 'INCOME' ? '+' : ''
              }}{{ money(row.amount) }}</b
            >
          </td>
          <td v-if="writable && !compact" :data-label="t('actions')">
            <span class="lg-row-buttons"
              ><button
                class="lg-icon-btn"
                data-testid="ledger-entry-edit"
                :aria-label="t('edit') + ' ' + row.date"
                @click="emit('edit', row)"
              >
                <Pencil :size="15" /></button
              ><button
                class="lg-icon-btn"
                data-testid="ledger-entry-delete"
                :aria-label="t('delete') + ' ' + row.date"
                @click="emit('remove', row)"
              >
                <Trash2 :size="15" /></button
            ></span>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-else class="lg-empty">
    <Inbox :size="22" />
    <p>{{ t('emptyFilter') }}</p>
  </div>
</template>
