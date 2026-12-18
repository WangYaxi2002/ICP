<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { today, type Dictionary, type Flow, type Kind } from './model'
type Selection = 'accountId' | 'toAccountId' | 'categoryId' | 'projectId'
type Editor = {
  key: string
  kind: Kind | 'entries'
  record?: {
    id: string
    name?: string
    type?: string
    amount?: number
    openingBalance?: number
    budget?: number | null
    archived?: boolean
    accountId?: string
    toAccountId?: string | null
    categoryId?: string | null
    projectId?: string | null
    date?: string
    note?: string
    updatedAt?: string
  } | null
  draft?: Record<string, unknown>
}
type Option = { id: string; label: string }
type SelectField = { key: Selection; label: string; choices: Option[] }
const props = defineProps<{ editor: Editor; dict: Dictionary; lang: string; busy: boolean; error: string }>()
const emit = defineEmits<{
  close: []
  save: [payload: Record<string, unknown>]
  remove: []
  reload: []
  newAccount: [draft: Record<string, unknown>]
}>()

const tr = (zh: string, en: string) => (props.lang.startsWith('zh') ? zh : en)
const flowNames = computed(() => ({
  EXPENSE: tr('支出', 'Expense'),
  INCOME: tr('收入', 'Income'),
  TRANSFER: tr('转账', 'Transfer'),
}))
const flowTypes: Flow[] = ['EXPENSE', 'INCOME', 'TRANSFER']
const isEntry = computed(() => props.editor.kind === 'entries')
const title = computed(() => {
  const editing = !!props.editor.record
  switch (props.editor.kind) {
    case 'entries':
      return editing ? tr('编辑流水', 'Edit entry') : tr('记一笔', 'New entry')
    case 'accounts':
      return editing ? tr('编辑账户', 'Edit account') : tr('新建账户', 'New account')
    case 'categories':
      return editing ? tr('编辑分类', 'Edit category') : tr('新建分类', 'New category')
    case 'projects':
      return editing ? tr('编辑项目', 'Edit project') : tr('新建项目', 'New project')
  }
})
const form = reactive({
  type: 'EXPENSE' as Flow,
  date: '',
  amount: '',
  accountId: '',
  toAccountId: '',
  categoryId: '',
  projectId: '',
  note: '',
  name: '',
  archived: false,
})
const issue = ref(''),
  confirmDelete = ref(false)
watch(
  () => props.editor.key,
  () => {
    const r = props.editor.record,
      draft = props.editor.draft
    const value = (key: string, fallback: string) =>
      typeof draft?.[key] === 'string' ? (draft[key] as string) : fallback
    const originalAmount =
      props.editor.kind === 'accounts'
        ? (r?.openingBalance ?? 0)
        : props.editor.kind === 'projects'
          ? r?.budget
          : r?.amount
    Object.assign(form, {
      type: value('type', r?.type ?? 'EXPENSE'),
      date: value('date', r?.date ?? today()),
      amount: value('amount', originalAmount == null ? '' : String(originalAmount)),
      accountId: value('accountId', r?.accountId ?? ''),
      toAccountId: value('toAccountId', r?.toAccountId ?? ''),
      categoryId: value('categoryId', r?.categoryId ?? ''),
      projectId: value('projectId', r?.projectId ?? ''),
      note: value('note', r?.note ?? ''),
      name: r?.name ?? '',
      archived: r?.archived ?? false,
    })
    if (!form.accountId) form.accountId = props.dict.accounts.find((a) => !a.archived)?.id ?? ''
    issue.value = ''
    confirmDelete.value = false
  },
  { immediate: true },
)

const options = (rows: { id: string; name: string; archived: boolean }[], oldId?: string | null): Option[] =>
  rows
    .filter((row) => !row.archived || row.id === oldId)
    .map((row) => ({ id: row.id, label: row.name + (row.archived ? tr(' · 已归档', ' · Archived') : '') }))

const accounts = computed(() => options(props.dict.accounts, props.editor.record?.accountId))
const targets = computed(() =>
  options(props.dict.accounts, props.editor.record?.toAccountId).filter((row) => row.id !== form.accountId),
)
watch(accounts, (available) => {
  if (!form.accountId && available.length) form.accountId = available[0].id
})
const fields = computed((): SelectField[] => {
  const transfer = form.type === 'TRANSFER'
  const rows: SelectField[] = [
    {
      key: 'accountId',
      label: transfer ? tr('转出账户', 'From account') : tr('账户', 'Account'),
      choices: accounts.value,
    },
  ]
  if (transfer) rows.push({ key: 'toAccountId', label: tr('转入账户', 'To account'), choices: targets.value })
  else
    rows.push({
      key: 'categoryId',
      label: tr('分类', 'Category'),
      choices: [
        { id: '', label: tr('未分类', 'Uncategorized') },
        ...options(
          props.dict.categories.filter((c) => c.type === form.type),
          props.editor.record?.categoryId,
        ),
      ],
    })
  rows.push({
    key: 'projectId',
    label: tr('项目', 'Project'),
    choices: [
      { id: '', label: tr('未分组', 'No project') },
      ...options(props.dict.projects, props.editor.record?.projectId),
    ],
  })
  return rows
})
function chooseType(kind: Flow) {
  if (props.busy || kind === form.type) return
  form.type = kind
  form.categoryId = ''
  issue.value = ''
}
function selectField(field: SelectField, index: number) {
  if (props.busy || !field.choices[index]) return
  form[field.key] = field.choices[index].id
  if (field.key === 'accountId' && form.accountId === form.toAccountId) form.toAccountId = ''
}
function activeChoice(field: SelectField) {
  return field.choices.findIndex((option) => option.id === form[field.key])
}
const optionalMoney = computed(() => props.editor.kind === 'projects')
const validation = computed(() => {
  const messages: Record<string, string> = {
    amount: tr(
      '请填写大于零的金额，最多 12 位整数、2 位小数。',
      'Enter a positive amount with up to 12 whole digits and 2 decimals.',
    ),
    value: tr('金额最多 12 位整数、2 位小数。', 'Use up to 12 whole digits and 2 decimals.'),
    budget: tr('预算须为零或正数。', 'Enter a budget of zero or more.'),
    date: tr('请选择有效的记账日期。', 'Choose a valid transaction date.'),
    account: tr('请选择一个可用账户。', 'Select an available account.'),
    destination: tr('转入和转出需要两个不同的账户。', 'Choose different accounts for this transfer.'),
    notes: tr('备注最多 500 个字符。', 'Keep the note within 500 characters.'),
    name: tr('请输入 1 至 100 个字符的名称。', 'Enter a name of 1 to 100 characters.'),
  }
  return messages[issue.value] ?? ''
})
function normalizedAmount() {
  return form.amount
    .trim()
    .replace(/^(-?)\.(?=\d)/, (_match, sign: string) => sign + '0.')
    .replace(/(\d)\.$/, '$1')
}
function validDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000')) return false
  const parsed = new Date(value + 'T00:00:00Z')
  return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value
}
function save() {
  if (props.busy) return
  issue.value = ''
  const amount = normalizedAmount()
  const validMoney = /^-?0*\d{1,12}(\.\d{1,2})?$/.test(amount)
  if (isEntry.value) {
    if (!validMoney || Number(amount) <= 0) issue.value = 'amount'
    else if (!validDate(form.date)) issue.value = 'date'
    else if (!accounts.value.some((a) => a.id === form.accountId)) issue.value = 'account'
    else if (form.type === 'TRANSFER' && !targets.value.some((a) => a.id === form.toAccountId))
      issue.value = 'destination'
    else if ([...form.note.trim()].length > 500) issue.value = 'notes'
    if (issue.value) return
    const old = props.editor.record
    emit('save', {
      date: form.date,
      type: form.type,
      amount,
      accountId: form.accountId,
      categoryId: form.type === 'TRANSFER' ? null : form.categoryId || null,
      toAccountId: form.type === 'TRANSFER' ? form.toAccountId : null,
      projectId: form.projectId || null,
      note: form.note.trim(),
      ...(old ? { expectedUpdatedAt: old.updatedAt } : {}),
    })
  } else {
    const name = form.name.trim()
    if (!name || [...name].length > 100 || /[\u0000-\u001F\u007F-\u009F]/.test(name)) issue.value = 'name'
    else if (props.editor.kind !== 'categories' && amount && !validMoney) issue.value = 'value'
    else if (optionalMoney.value && Number(amount) < 0) issue.value = 'budget'
    if (issue.value) return
    const extra =
      props.editor.kind === 'accounts'
        ? { openingBalance: amount || '0' }
        : props.editor.kind === 'projects'
          ? { budget: amount || null }
          : { type: form.type }
    emit('save', { name, archived: form.archived, ...extra })
  }
}
function newAccount() {
  emit('newAccount', {
    type: form.type,
    date: form.date,
    amount: form.amount,
    accountId: form.accountId,
    toAccountId: form.toAccountId,
    categoryId: form.categoryId,
    projectId: form.projectId,
    note: form.note,
  })
}
function handleBack() {
  if (props.busy) return true
  if (!confirmDelete.value) return false
  confirmDelete.value = false
  return true
}
function changeArchived(event: Event) {
  form.archived = (event as CustomEvent<{ value: boolean }>).detail.value
}
function close() {
  if (!handleBack()) emit('close')
}
defineExpose({ handleBack })
function confirmRemoval() {
  confirmDelete.value = false
  emit('remove')
}
</script>

<template>
  <view class="led-mask" @click.self="close">
    <view class="led-sheet" role="dialog" aria-modal="true" :aria-label="title" @click.stop>
      <view class="led-grip" />
      <view class="led-head">
        <text class="led-title">{{ title }}</text>
        <button class="led-cross" :aria-label="tr('关闭', 'Close')" :disabled="busy" @click="close">×</button>
      </view>
      <scroll-view class="led-body" scroll-y>
        <view v-if="isEntry" class="led-fields">
          <view class="led-segments">
            <button
              v-for="type in flowTypes"
              :key="type"
              class="led-segment"
              :class="{ 'led-selected': form.type === type }"
              :aria-pressed="form.type === type"
              :disabled="busy"
              @click="chooseType(type)"
            >
              {{ flowNames[type] }}
            </button>
          </view>
          <view class="led-amount-box">
            <text class="led-amount-label">{{ tr('金额', 'Amount') }} · CNY</text>
            <view class="led-amount-line"
              ><text>¥</text>
              <input
                v-model="form.amount"
                data-testid="mobile-ledger-amount"
                class="led-big-input"
                type="digit"
                inputmode="decimal"
                :maxlength="20"
                :disabled="busy"
                placeholder="0.00"
                :aria-label="tr('金额', 'Amount')"
              />
            </view>
          </view>
          <view class="led-list">
            <picker
              mode="date"
              :value="form.date"
              :disabled="busy"
              @change="form.date = String($event.detail.value)"
            >
              <view class="led-row"
                ><text>{{ tr('日期', 'Date') }}</text
                ><view class="led-choice"
                  ><text>{{ form.date }}</text
                  ><view class="led-chevron" /></view
              ></view>
            </picker>
            <picker
              v-for="field in fields"
              :key="field.key"
              mode="selector"
              :disabled="busy || !field.choices.length"
              :range="field.choices"
              range-key="label"
              :value="Math.max(activeChoice(field), 0)"
              @change="selectField(field, Number($event.detail.value))"
            >
              <view class="led-row">
                <text>{{ field.label }}</text>
                <view class="led-choice" :class="{ 'led-muted': !form[field.key] }">
                  <text>{{
                    field.choices[activeChoice(field)]?.label || tr('选择账户', 'Select account')
                  }}</text
                  ><view class="led-chevron" />
                </view>
              </view>
            </picker>
          </view>
          <view v-if="!accounts.length || (form.type === 'TRANSFER' && !targets.length)" class="led-notice">
            <text>{{
              accounts.length
                ? tr('转账需要另一个账户。', 'Transfers need a second account.')
                : tr('先创建账户，即可记账。', 'Create an account to record an entry.')
            }}</text>
            <button class="led-text-button" :disabled="busy" @click="newAccount">
              {{ tr('新建账户', 'New account') }}
            </button>
          </view>
          <label class="led-field">
            <text>{{ tr('备注', 'Note') }}</text>
            <textarea
              v-model="form.note"
              class="led-note"
              data-testid="mobile-ledger-note"
              :maxlength="1000"
              :disabled="busy"
              :aria-label="tr('备注', 'Note')"
              :placeholder="tr('选填', 'Optional')"
            />
          </label>
          <button
            v-if="editor.record"
            data-testid="mobile-ledger-remove"
            class="led-delete"
            :disabled="busy"
            @click="confirmDelete = true"
          >
            {{ tr('删除这笔流水', 'Delete entry') }}
          </button>
        </view>
        <view v-else class="led-fields">
          <label class="led-field"
            ><text>{{ tr('名称', 'Name') }}</text>
            <input
              v-model="form.name"
              class="led-input"
              data-testid="mobile-ledger-name"
              :maxlength="200"
              :disabled="busy"
              :aria-label="tr('名称', 'Name')"
              :placeholder="tr('请输入名称', 'Enter a name')"
            />
          </label>
          <view v-if="editor.kind === 'categories'" class="led-field">
            <text>{{ tr('收支类型', 'Category type') }}</text>
            <view class="led-segments">
              <button
                v-for="type in flowTypes.slice(0, 2)"
                :key="type"
                class="led-segment"
                :class="{ 'led-selected': form.type === type }"
                :aria-pressed="form.type === type"
                :disabled="busy || !!editor.record"
                @click="chooseType(type)"
              >
                {{ flowNames[type] }}
              </button>
            </view>
          </view>
          <label v-else class="led-field">
            <text
              >{{ optionalMoney ? tr('项目总预算', 'Project budget') : tr('期初余额', 'Opening balance') }} ·
              CNY</text
            >
            <view class="led-money-field"
              ><text>¥</text>
              <input
                v-model="form.amount"
                class="led-money-input"
                data-testid="mobile-ledger-amount"
                :type="optionalMoney ? 'digit' : 'text'"
                :maxlength="20"
                :disabled="busy"
                :aria-label="optionalMoney ? tr('预算', 'Budget') : tr('期初余额', 'Opening balance')"
                :placeholder="optionalMoney ? tr('选填', 'Optional') : '0.00'"
              />
            </view>
          </label>
          <view v-if="editor.record" class="led-archive">
            <view
              ><text class="led-field-label">{{ tr('归档', 'Archive') }}</text>
              <text class="led-help">{{
                tr('归档后仍可查看历史流水。', 'Past entries remain available after archiving.')
              }}</text>
            </view>
            <switch
              color="#5155cb"
              :checked="form.archived"
              :disabled="busy"
              :aria-label="tr('归档', 'Archive')"
              @change="changeArchived"
            />
          </view>
        </view>
      </scroll-view>
      <view class="led-foot">
        <view v-if="validation || error" class="led-problem" role="alert">
          <text>{{ validation || error }}</text>
          <button
            v-if="error && isEntry && editor.record"
            class="led-text-button"
            :disabled="busy"
            @click="emit('reload')"
          >
            {{ tr('载入最新记录', 'Reload latest') }}
          </button>
        </view>
        <button
          class="led-save"
          data-testid="mobile-ledger-save"
          :disabled="busy || (isEntry && !accounts.length)"
          @click="save"
        >
          {{ busy ? tr('保存中…', 'Saving…') : tr('保存', 'Save') }}
        </button>
      </view>
      <view v-if="confirmDelete" class="led-confirm-mask">
        <view class="led-confirm" role="alertdialog" :aria-label="tr('删除流水', 'Delete entry')">
          <text class="led-title">{{ tr('删除这笔流水？', 'Delete this entry?') }}</text>
          <text class="led-help">{{
            tr('账户余额将随之更新。此操作无法撤销。', 'Account balances will update. This cannot be undone.')
          }}</text>
          <view class="led-confirm-actions">
            <button class="led-cancel" @click="confirmDelete = false">{{ tr('取消', 'Cancel') }}</button>
            <button
              class="led-danger"
              data-testid="mobile-ledger-confirm-remove"
              :disabled="busy"
              @click="confirmRemoval"
            >
              {{ tr('删除', 'Delete') }}
            </button>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.led-mask,
.led-confirm-mask {
  position: fixed;
  inset: 0;
  z-index: 80;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgba(19, 28, 54, 0.46);
  box-sizing: border-box;
}
.led-sheet {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 540px;
  max-height: 92vh;
  max-height: 92dvh;
  background: #fff;
  border-radius: 23px 23px 0 0;
  box-shadow: 0 -12px 60px rgba(21, 29, 61, 0.14);
  color: #1b2540;
  overflow: hidden;
  text-align: left;
  font-size: 15px;
}
.led-sheet,
.led-sheet * {
  box-sizing: border-box;
}
.led-sheet button {
  display: flex;
  align-items: center;
  justify-content: center;
  appearance: none;
  margin: 0;
  font: inherit;
  line-height: 1.2;
  border: none;
  border-radius: 12px;
  cursor: pointer;
}
.led-sheet button::after {
  border: none;
}
.led-sheet button[disabled] {
  opacity: 0.53;
}
.led-grip {
  flex: none;
  width: 32px;
  height: 4px;
  background: #d6dae4;
  border-radius: 8px;
  margin: 9px auto 0;
}
.led-head {
  padding: 10px 20px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex: none;
}
.led-title {
  font-size: 21px;
  line-height: 1.3;
  font-weight: 730;
  letter-spacing: -0.5px;
}
.led-head .led-cross {
  width: 38px;
  height: 38px;
  line-height: 34px;
  padding: 0;
  text-align: center;
  border-radius: 50%;
  font-size: 25px;
  color: #626c81;
  background: #f2f4f9;
}
.led-body {
  flex: 0 1 auto;
  min-height: 0;
  max-height: 65vh;
  max-height: 65dvh;
  overflow: auto;
}
.led-fields {
  display: flex;
  flex-direction: column;
  gap: 17px;
  padding: 0 20px 20px;
}
.led-segments {
  display: flex;
  gap: 3px;
  padding: 4px;
  background: #eff1f7;
  border-radius: 12px;
}
.led-segments .led-segment {
  flex: 1;
  min-width: 0;
  padding: 10px 4px;
  text-align: center;
  color: #586580;
  font-size: 14px;
  font-weight: 600;
  background: transparent;
  box-shadow: none;
  border-radius: 9px;
}
.led-segments .led-selected {
  background: white;
  color: #4549b3;
  box-shadow: 0 1px 5px rgba(23, 32, 70, 0.14);
}
.led-amount-box {
  padding: 16px 17px 14px;
  background: #f0f1fc;
  border: 1px solid #e0e2fb;
  border-radius: 15px;
}
.led-amount-label,
.led-field-label,
.led-field > text {
  font-size: 13px;
  font-weight: 650;
}
.led-amount-label {
  color: #505692;
}
.led-amount-line,
.led-money-field {
  display: flex;
  align-items: center;
  gap: 8px;
}
.led-amount-line {
  margin-top: 3px;
  color: #292e67;
  font-size: 29px;
  font-weight: 650;
}
.led-big-input {
  background: transparent;
  flex: 1;
  min-width: 0;
  height: 43px;
  line-height: 43px;
  font-size: 32px;
  font-weight: 700;
  color: #262c62;
  font-variant-numeric: tabular-nums;
}
.led-list {
  border: 1px solid #e1e5ef;
  border-radius: 13px;
  overflow: hidden;
}
.led-list picker:not(:last-child) .led-row,
.led-list uni-picker:not(:last-child) .led-row {
  border-bottom: 1px solid #e9ecf3;
}
.led-row,
.led-archive,
.led-notice,
.led-confirm-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.led-row {
  min-height: 49px;
  padding: 9px 13px;
  color: #28334e;
  font-size: 14px;
}
.led-row > text,
.led-row > uni-text {
  flex: none;
  font-weight: 550;
}
.led-choice {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: flex-end;
  gap: 9px;
  text-align: right;
}
.led-choice > text,
.led-choice > uni-text {
  min-width: 0;
  white-space: nowrap;
  text-overflow: ellipsis;
  overflow: hidden;
}
.led-muted,
.led-help {
  color: #66718a;
}
.led-chevron {
  width: 7px;
  height: 7px;
  flex: none;
  margin-right: 2px;
  border-top: 1.5px solid #8290a8;
  border-right: 1.5px solid #8290a8;
  transform: rotate(45deg);
}
.led-field {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.led-input,
.led-money-field,
.led-note {
  width: 100%;
  background: #f8f9fc;
  border: 1px solid #dce1ed;
  border-radius: 11px;
  padding: 10px 12px;
  color: #25314a;
  font-size: 16px;
}
.led-input,
.led-money-field {
  height: 47px;
}
.led-money-field > text {
  font-weight: 600;
  color: #77829a;
}
.led-money-input {
  flex: 1;
  min-width: 0;
  height: 26px;
  font-size: 16px;
}
.led-note {
  height: 73px;
  min-height: 65px;
  resize: vertical;
}
.led-help {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  line-height: 1.5;
}
.led-archive {
  padding-top: 2px;
}
.led-archive > view {
  min-width: 0;
}
.led-archive switch {
  flex: none;
}
.led-notice,
.led-problem {
  background: #f0f1fb;
  border-radius: 10px;
  padding: 9px 12px;
  font-size: 13px;
  color: #454c8a;
  line-height: 1.5;
}
.led-notice .led-text-button,
.led-problem .led-text-button {
  background: transparent;
  color: #4649b4;
  font-size: 13px;
  font-weight: 650;
  padding: 7px 0;
  flex: none;
}
.led-fields .led-delete {
  min-height: 42px;
  color: #b24138;
  background: #fff5f3;
  font-size: 14px;
  font-weight: 600;
}
.led-foot {
  padding: 12px 20px calc(14px + env(safe-area-inset-bottom));
  background: #fff;
  border-top: 1px solid #e9ebf2;
  flex: none;
}
.led-foot .led-save,
.led-confirm-actions button {
  width: 100%;
  height: 46px;
  font-weight: 650;
}
.led-foot .led-save {
  background: #5056cd;
  color: #fff;
}
.led-foot .led-problem {
  background: #fff3ef;
  color: #92382f;
  margin-bottom: 8px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}
.led-confirm-mask {
  position: absolute;
  align-items: center;
  padding: 20px;
  z-index: 2;
  background: rgba(25, 33, 54, 0.34);
}
.led-confirm {
  width: 100%;
  max-width: 360px;
  background: #fff;
  border-radius: 18px;
  padding: 22px;
}
.led-confirm-actions {
  margin-top: 20px;
}
.led-confirm-actions .led-danger {
  color: white;
  background: #a93c35;
}
.led-confirm-actions .led-cancel {
  color: #3e4960;
  background: #f0f2f8;
}
@media (max-height: 520px) {
  .led-sheet {
    max-height: 98vh;
    max-height: 98dvh;
  }
  .led-grip {
    display: none;
  }
  .led-head {
    padding-top: 7px;
    padding-bottom: 6px;
  }
  .led-foot {
    padding-top: 6px;
    padding-bottom: 6px;
  }
}
</style>
