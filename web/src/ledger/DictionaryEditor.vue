<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { send } from '../api'
import LanguageSelect from '../components/LanguageSelect.vue'
import { useLedgerLocale, type Account, type Category, type Project, type Kind } from './model'
const props = defineProps<{
  base: string
  kind: Kind
  existing: Account | Category | Project | null
}>()
const emit = defineEmits<{ close: []; saved: [] }>()
const { t, problem } = useLedgerLocale(),
  old = props.existing
const form = reactive({
  name: old?.name || '',
  archived: old?.archived ?? false,
  amount:
    old && 'budget' in old && old.budget != null
      ? String(old.budget)
      : old && 'openingBalance' in old
        ? String(old.openingBalance)
        : props.kind === 'accounts'
          ? '0'
          : '',
  type: old && 'type' in old ? old.type : 'EXPENSE',
})
const keys = {
  accounts: ['newAccount', 'editAccount'],
  categories: ['newCategory', 'editCategory'],
  projects: ['newProject', 'editProject'],
}
const pending = ref(false),
  validation = ref(''),
  error = ref<unknown>()
function close() {
  if (!pending.value) emit('close')
}
async function save() {
  if (pending.value) return
  validation.value = ''
  error.value = undefined
  const n = form.name.trim(),
    s = form.amount.trim()
  if (!n || [...n].length > 100) validation.value = 'dictRequired'
  else if (
    props.kind !== 'categories' &&
    s !== '' &&
    (!/^-?\d+(\.\d{1,2})?$/.test(s) || Math.abs(Number(s)) > 999999999999.99)
  )
    validation.value = 'invalidMoney'
  else if (props.kind === 'projects' && Number(s) < 0) validation.value = 'negativeBudget'
  if (validation.value) return
  pending.value = true
  try {
    const extra =
      props.kind === 'accounts'
        ? { openingBalance: s || '0' }
        : props.kind === 'categories'
          ? { type: form.type }
          : { budget: s === '' ? null : s }
    await send(
      props.base + '/' + props.kind + (old ? '/' + encodeURIComponent(old.id) : ''),
      old ? 'PUT' : 'POST',
      { name: n, archived: form.archived, ...extra },
    )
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
    :title="t(keys[kind][old ? 1 : 0])"
    :before-close="close"
    :close-on-click-modal="false"
  >
    <form id="ledger-dict-form" class="lg-form" novalidate @submit.prevent="save">
      <label class="lg-field"
        >{{ t('name') }} *<input
          v-model="form.name"
          required
          maxlength="100"
          autocomplete="off"
          data-testid="ledger-dict-name"
      /></label>
      <label v-if="kind === 'categories'" class="lg-field"
        >{{ t('groupType')
        }}<select v-model="form.type" :disabled="!!old" data-testid="ledger-dict-type">
          <option value="EXPENSE">{{ t('EXPENSE') }}</option>
          <option value="INCOME">{{ t('INCOME') }}</option>
        </select></label
      >
      <label v-else class="lg-field"
        >{{ t(kind === 'accounts' ? 'opening' : 'budget') }} · CNY<span class="lg-currency-input"
          ><b>¥</b
          ><input
            v-model="form.amount"
            data-testid="ledger-dict-amount"
            inputmode="decimal"
            :placeholder="kind === 'projects' ? t('optional') : '0.00'" /></span
      ></label>
      <template v-if="old"
        ><label class="lg-field"
          >{{ t('status')
          }}<select v-model="form.archived" data-testid="ledger-dict-archived">
            <option :value="false">{{ t('active') }}</option>
            <option :value="true">{{ t('archived') }}</option>
          </select></label
        ><small>{{ t('archiveHint') }}</small></template
      >
      <p v-if="validation || error" class="lg-error" role="alert">
        {{ validation ? t(validation) : problem(error) }}
      </p>
    </form>
    <template #footer
      ><div class="lg-dialog-foot">
        <LanguageSelect /><button class="lg-button" :disabled="pending" @click="close">
          {{ t('cancel') }}</button
        ><button
          class="lg-button lg-primary"
          data-testid="ledger-dict-save"
          form="ledger-dict-form"
          type="submit"
          :disabled="pending"
        >
          {{ t(pending ? 'saving' : 'save') }}
        </button>
      </div></template
    >
  </ElDialog>
</template>
