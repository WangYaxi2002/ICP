<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { ArrowDownLeft, ArrowLeftRight, ArrowUpRight, Plus } from 'lucide-vue-next'
import LanguageSelect from '../components/LanguageSelect.vue'
import { api } from '../api'
import { today, useLedgerLocale, type Dictionary, type Entry, type Flow } from './model'
const props = defineProps<{ base: string; existing: Entry | null; dict: Dictionary }>()
const emit = defineEmits<{ close: []; saved: []; newAccount: [] }>()
const { t, problem } = useLedgerLocale()
const old = props.existing
// Keep the same key if a successful commit is followed by a lost HTTP response.
function entryKey() {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return [
    hex.slice(0, 8),
    hex.slice(8, 12),
    hex.slice(12, 16),
    hex.slice(16, 20),
    hex.slice(20),
  ].join('-')
}
const createKey = old ? null : entryKey()
const form = reactive({
  type: old?.type ?? ('EXPENSE' as Flow),
  date: old?.date ?? today(),
  amount: old ? String(old.amount) : '',
  accountId: old?.accountId ?? '',
  toAccountId: old?.toAccountId ?? '',
  categoryId: old?.categoryId ?? '',
  projectId: old?.projectId ?? '',
  note: old?.note ?? '',
})
const accounts = computed(() =>
  props.dict.accounts.filter((a) => !a.archived || a.id === old?.accountId),
)
const targets = computed(() =>
  props.dict.accounts.filter(
    (a) => (!a.archived || a.id === old?.toAccountId) && a.id !== form.accountId,
  ),
)
const categories = computed(() =>
  props.dict.categories.filter(
    (c) => (!c.archived || c.id === old?.categoryId) && c.type === form.type,
  ),
)
const projects = computed(() =>
  props.dict.projects.filter((a) => !a.archived || a.id === old?.projectId),
)
const icons = { INCOME: ArrowDownLeft, EXPENSE: ArrowUpRight, TRANSFER: ArrowLeftRight }
const pending = ref(false),
  validation = ref(''),
  error = ref<unknown>()
watch(
  accounts,
  (next) => {
    if (!form.accountId && next.length) form.accountId = next[0].id
  },
  { immediate: true },
)
watch(
  () => form.type,
  () => {
    if (!categories.value.some((c) => c.id === form.categoryId)) form.categoryId = ''
  },
)
watch(
  () => form.accountId,
  () => {
    if (form.toAccountId === form.accountId) form.toAccountId = ''
  },
)
function close() {
  if (!pending.value) emit('close')
}
async function save() {
  if (pending.value) return
  error.value = undefined
  validation.value = ''
  const amount = form.amount.trim()
  if (!/^\d+(\.\d{1,2})?$/.test(amount) || Number(amount) <= 0 || Number(amount) > 999999999999.99)
    validation.value = 'positiveAmount'
  else if (!form.date || !/^\d{4}-\d{2}-\d{2}$/.test(form.date)) validation.value = 'dateRequired'
  else if (!form.accountId) validation.value = 'fromAccountRequired'
  else if (form.type === 'TRANSFER' && (!form.toAccountId || form.accountId === form.toAccountId))
    validation.value = 'differentAccounts'
  else if ([...form.note].length > 500) validation.value = 'notesLength'
  if (validation.value) return
  pending.value = true
  try {
    const body = {
      type: form.type,
      date: form.date,
      amount,
      accountId: form.accountId,
      toAccountId: form.type === 'TRANSFER' ? form.toAccountId : null,
      categoryId: form.type === 'TRANSFER' ? null : form.categoryId || null,
      projectId: form.projectId || null,
      note: form.note.trim(),
      ...(old ? { expectedUpdatedAt: old.updatedAt } : {}),
    }
    await api(props.base + '/entries' + (old ? '/' + encodeURIComponent(old.id) : ''), {
      method: old ? 'PUT' : 'POST',
      headers: createKey ? { 'Idempotency-Key': createKey } : undefined,
      body: JSON.stringify(body),
    })
    emit('saved')
  } catch (e) {
    error.value = e
  } finally {
    pending.value = false
  }
}
</script>
<template>
  <ElDialog
    :model-value="true"
    align-center
    append-to-body
    class="lg-dialog"
    :title="t(old ? 'editEntry' : 'newEntry')"
    :close-on-click-modal="false"
    :before-close="close"
  >
    <form id="ledger-entry-form" class="lg-form" novalidate @submit.prevent="save">
      <label class="lg-field"
        >{{ t('flow')
        }}<span class="lg-select-wrap"
          ><component :is="icons[form.type]" :size="16" /><select
            v-model="form.type"
            data-testid="ledger-entry-type"
          >
            <option v-for="kind in ['EXPENSE', 'INCOME', 'TRANSFER']" :key="kind" :value="kind">
              {{ t(kind) }}
            </option>
          </select></span
        ></label
      >
      <div class="lg-field-pair">
        <label class="lg-field"
          >{{ t('amount') }} · CNY *<span class="lg-currency-input"
            ><b>¥</b
            ><input
              v-model="form.amount"
              required
              autocomplete="off"
              inputmode="decimal"
              placeholder="0.00"
              data-testid="ledger-entry-amount" /></span></label
        ><label class="lg-field"
          >{{ t('date') }} *<input
            v-model="form.date"
            required
            type="date"
            data-testid="ledger-entry-date"
        /></label>
      </div>
      <div v-if="!accounts.length" class="lg-inline-notice">
        <span>{{ t('accountRequiredHint') }}</span>
        <button type="button" class="lg-link" @click="emit('newAccount')">
          <Plus :size="14" />{{ t('newAccount') }}
        </button>
      </div>
      <div :class="{ 'lg-field-pair': form.type === 'TRANSFER' }">
        <label class="lg-field"
          >{{ t(form.type === 'TRANSFER' ? 'fromAccount' : 'account') }} *
          <select v-model="form.accountId" data-testid="ledger-entry-account">
            <option value="">{{ t('chooseAccount') }}</option>
            <option v-for="a in accounts" :key="a.id" :value="a.id">
              {{ a.name }}{{ a.archived ? ' · ' + t('archived') : '' }}
            </option>
          </select></label
        >
        <label v-if="form.type === 'TRANSFER'" class="lg-field"
          >{{ t('toAccount') }} *<select v-model="form.toAccountId" data-testid="ledger-entry-to">
            <option value="">{{ t('chooseAccount') }}</option>
            <option v-for="a in targets" :key="a.id" :value="a.id">
              {{ a.name }}{{ a.archived ? ' · ' + t('archived') : '' }}
            </option>
          </select></label
        >
      </div>
      <p v-if="form.type === 'TRANSFER'" class="lg-small">
        {{ t('transferHint') }}
        <button
          v-if="!targets.length && accounts.length"
          type="button"
          class="lg-link"
          @click="emit('newAccount')"
        >
          {{ t('newAccount') }}
        </button>
      </p>
      <div :class="{ 'lg-field-pair': form.type !== 'TRANSFER' }">
        <label v-if="form.type !== 'TRANSFER'" class="lg-field"
          >{{ t('category')
          }}<select v-model="form.categoryId" data-testid="ledger-entry-category">
            <option value="">{{ t('uncategorized') }}</option>
            <option v-for="c in categories" :key="c.id" :value="c.id">
              {{ c.name }}{{ c.archived ? ' · ' + t('archived') : '' }}
            </option>
          </select></label
        >
        <label class="lg-field"
          >{{ t('project')
          }}<select v-model="form.projectId" data-testid="ledger-entry-project">
            <option value="">{{ t('ungrouped') }}</option>
            <option v-for="p in projects" :key="p.id" :value="p.id">
              {{ p.name }}{{ p.archived ? ' · ' + t('archived') : '' }}
            </option>
          </select></label
        >
      </div>
      <label class="lg-field"
        >{{ t('note')
        }}<textarea
          v-model="form.note"
          rows="2"
          :placeholder="t('optional')"
          data-testid="ledger-entry-note"
        />
      </label>
      <p v-if="validation || error" class="lg-error" role="alert">
        {{ validation ? t(validation) : problem(error) }}
      </p>
    </form>
    <template #footer
      ><div class="lg-dialog-foot">
        <LanguageSelect /><button class="lg-button" :disabled="pending" @click="close">
          {{ t('cancel') }}</button
        ><button
          form="ledger-entry-form"
          type="submit"
          class="lg-button lg-primary"
          data-testid="ledger-entry-save"
          :disabled="pending || !accounts.length"
        >
          {{ t(pending ? 'saving' : 'save') }}
        </button>
      </div></template
    >
  </ElDialog>
</template>
