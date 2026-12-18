<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ChevronDown, ChevronUp, CircleAlert, CreditCard, Wallet } from 'lucide-vue-next'
import Trend from './Trend.vue'
import { money, type Stats } from './model'

const props = defineProps<{ stats: Stats; lang: string }>()
const zh = computed(() => props.lang.startsWith('zh'))
const tr = (cn: string, en: string) => (zh.value ? cn : en)
const amount = (value: number) => money(value, props.lang)
const percent = computed(
  () => new Intl.NumberFormat(props.lang, { style: 'percent', maximumFractionDigits: 1 }),
)
const totalBalance = computed(
  () =>
    props.stats.accounts.reduce((sum, account) => sum + Math.round(account.balance * 100), 0) / 100,
)
const accountCount = computed(() => props.stats.accounts.length)
const categoryType = ref<'EXPENSE' | 'INCOME'>('EXPENSE')
const showCategories = ref(false)
const showProjects = ref(false)
const showAccounts = ref(false)
const categories = computed(() =>
  props.stats.categories
    .filter((item) => item.type === categoryType.value)
    .map((item) => ({ ...item, amount: item.type === 'EXPENSE' ? item.expense : item.income }))
    .filter((item) => item.amount > 0)
    .sort((a, b) => b.amount - a.amount),
)
const categoryTotal = computed(() => categories.value.reduce((sum, item) => sum + item.amount, 0))
const budgets = computed(() =>
  props.stats.projects
    .filter((p) => p.id && p.budget !== null)
    .sort(
      (a, b) =>
        Number(a.archived) - Number(b.archived) ||
        Number(b.overBudget) - Number(a.overBudget) ||
        (b.lifetimeProgress ?? 0) - (a.lifetimeProgress ?? 0),
    ),
)
watch(categoryType, () => {
  showCategories.value = false
})
</script>

<template>
  <view class="overview">
    <view class="balance-card" data-testid="mobile-ledger-balance">
      <view class="balance-top">
        <text class="balance-label">{{ tr('账户总余额', 'Total account balance') }}</text>
        <view class="wallet-mark" aria-hidden="true"
          ><Wallet :size="20" :stroke-width="1.7"
        /></view>
      </view>
      <text class="balance-amount">{{ amount(totalBalance) }}</text>
      <text class="balance-meta"
        >CNY ·
        {{
          zh
            ? accountCount + ' 个账户'
            : accountCount + (accountCount === 1 ? ' account' : ' accounts')
        }}</text
      >
      <view class="period-totals">
        <view class="period-item"
          ><text class="period-label">{{ tr('区间收入', 'Period income') }}</text
          ><text class="period-value credit">{{ amount(stats.income) }}</text></view
        >
        <view class="period-item"
          ><text class="period-label">{{ tr('区间支出', 'Period expenses') }}</text
          ><text class="period-value debit">{{ amount(stats.expense) }}</text></view
        >
        <view class="period-item"
          ><text class="period-label">{{ tr('区间结余', 'Period net') }}</text
          ><text class="period-value">{{ amount(stats.net) }}</text></view
        >
      </view>
    </view>

    <Trend :stats="stats" :lang="lang" />

    <view class="panel" data-testid="mobile-ledger-categories">
      <view class="panel-head">
        <text class="heading">{{ tr('分类占比', 'By category') }}</text>
        <view class="switcher">
          <button
            class="switch"
            :class="{ active: categoryType === 'EXPENSE' }"
            :aria-pressed="categoryType === 'EXPENSE'"
            @click="categoryType = 'EXPENSE'"
          >
            {{ tr('支出', 'Expenses') }}
          </button>
          <button
            class="switch"
            :class="{ active: categoryType === 'INCOME' }"
            :aria-pressed="categoryType === 'INCOME'"
            @click="categoryType = 'INCOME'"
          >
            {{ tr('收入', 'Income') }}
          </button>
        </view>
      </view>
      <view v-if="categories.length" class="category-list">
        <view
          v-for="item in showCategories ? categories : categories.slice(0, 3)"
          :key="item.id || 'none'"
        >
          <view class="row"
            ><text class="row-name">{{ item.name || tr('未分类', 'Uncategorized') }}</text
            ><text class="row-value">{{ amount(item.amount) }}</text></view
          >
          <view class="category-share">
            <view class="track"
              ><view
                class="fill"
                :class="categoryType === 'EXPENSE' ? 'expense-fill' : 'income-fill'"
                :style="{ width: (100 * item.amount) / categoryTotal + '%' }"
            /></view>
            <text>{{ percent.format(item.amount / categoryTotal) }}</text>
          </view>
        </view>
      </view>
      <text v-else class="empty">{{
        categoryType === 'EXPENSE'
          ? tr('所选期间没有支出', 'No expenses in this period')
          : tr('所选期间没有收入', 'No income in this period')
      }}</text>
      <button
        v-if="categories.length > 3"
        class="expand"
        :aria-expanded="showCategories"
        @click="showCategories = !showCategories"
      >
        {{
          showCategories
            ? tr('收起', 'Show less')
            : tr('查看全部分类', 'Show all categories') + ' (' + categories.length + ')'
        }}
        <ChevronUp v-if="showCategories" :size="15" /><ChevronDown v-else :size="15" />
      </button>
    </view>

    <view class="panel" data-testid="mobile-ledger-budgets">
      <view class="panel-head"
        ><text class="heading">{{ tr('项目预算', 'Project budgets') }}</text
        ><text class="scope">{{ tr('项目全期', 'Lifetime') }}</text></view
      >
      <view v-if="budgets.length" class="budget-list">
        <view v-for="project in showProjects ? budgets : budgets.slice(0, 3)" :key="project.id!">
          <view class="row">
            <view class="named"
              ><text class="row-name">{{ project.name }}</text
              ><text v-if="project.archived" class="archived">{{
                tr('已归档', 'Archived')
              }}</text></view
            >
            <text v-if="project.overBudget" class="over"
              ><CircleAlert :size="12" />{{ tr('超预算', 'Over budget') }}</text
            >
          </view>
          <view class="budget-values"
            ><text
              >{{ tr('已用', 'Spent') }}
              <text class="budget-spent">{{ amount(project.lifetimeExpense ?? 0) }}</text></text
            ><text>{{ tr('预算', 'Budget') }} {{ amount(project.budget ?? 0) }}</text></view
          >
          <view class="track"
            ><view
              class="fill"
              :class="project.overBudget ? 'over-fill' : 'budget-fill'"
              :style="{
                width:
                  Math.min(100, project.overBudget ? 100 : (project.lifetimeProgress ?? 0)) + '%',
              }"
          /></view>
        </view>
      </view>
      <text v-else class="empty">{{
        tr('所选项目尚未设置预算', 'No budgets set for these projects')
      }}</text>
      <button
        v-if="budgets.length > 3"
        class="expand"
        :aria-expanded="showProjects"
        @click="showProjects = !showProjects"
      >
        {{
          showProjects
            ? tr('收起', 'Show less')
            : tr('查看全部预算', 'Show all budgets') + ' (' + budgets.length + ')'
        }}
        <ChevronUp v-if="showProjects" :size="15" /><ChevronDown v-else :size="15" />
      </button>
    </view>

    <view class="panel" data-testid="mobile-ledger-balances">
      <view class="panel-head"
        ><text class="heading">{{ tr('各账户余额', 'Account balances') }}</text
        ><text class="scope">{{ tr('当前余额', 'Current') }}</text></view
      >
      <view v-if="accountCount" class="accounts">
        <view
          v-for="account in showAccounts ? stats.accounts : stats.accounts.slice(0, 3)"
          :key="account.id"
          class="account-row"
        >
          <view class="account-icon" aria-hidden="true"
            ><CreditCard :size="17" :stroke-width="1.7"
          /></view>
          <view class="named"
            ><text class="row-name">{{ account.name }}</text
            ><text v-if="account.archived" class="archived">{{
              tr('已归档', 'Archived')
            }}</text></view
          >
          <text class="row-value">{{ amount(account.balance) }}</text>
        </view>
      </view>
      <text v-else class="empty">{{ tr('尚无账户', 'No accounts yet') }}</text>
      <button
        v-if="accountCount > 3"
        class="expand"
        :aria-expanded="showAccounts"
        @click="showAccounts = !showAccounts"
      >
        {{
          showAccounts
            ? tr('收起', 'Show less')
            : tr('查看全部账户', 'Show all accounts') + ' (' + accountCount + ')'
        }}
        <ChevronUp v-if="showAccounts" :size="15" /><ChevronDown v-else :size="15" />
      </button>
    </view>
  </view>
</template>

<style scoped>
.overview {
  display: grid;
  gap: 14px;
  color: #17233b;
  font-variant-numeric: tabular-nums;
}
.balance-card,
.panel {
  min-width: 0;
  box-sizing: border-box;
  border-radius: 20px;
}
.balance-card {
  overflow: hidden;
  padding: 18px 18px 16px;
  position: relative;
  isolation: isolate;
  background: linear-gradient(120deg, #252658 0%, #353777 75%, #484f99 100%);
  color: white;
  box-shadow: 0 5px 13px rgba(48, 48, 101, 0.12);
}
.balance-card::before,
.balance-card::after {
  content: '';
  position: absolute;
  z-index: -1;
  pointer-events: none;
  width: 230px;
  height: 230px;
  border: 1px solid rgba(212, 218, 255, 0.12);
  border-radius: 50%;
  right: -108px;
  top: -148px;
}
.balance-card::after {
  width: 278px;
  height: 278px;
  right: -136px;
  top: -145px;
}
.balance-top,
.panel-head,
.row,
.budget-values,
.account-row,
.named,
.category-share {
  display: flex;
  align-items: center;
  gap: 8px;
}
.balance-top,
.panel-head,
.row,
.budget-values {
  justify-content: space-between;
}
.balance-label {
  font-size: 14px;
  color: #e4e7ff;
  font-weight: 600;
}
.wallet-mark {
  width: 33px;
  height: 33px;
  box-sizing: border-box;
  border-radius: 11px;
  display: grid;
  place-items: center;
  border: 1px solid rgba(234, 236, 255, 0.19);
  background: rgba(244, 246, 255, 0.09);
  color: #e8eaff;
}
.balance-amount {
  display: block;
  font-size: clamp(26px, 7vw, 35px);
  font-weight: 700;
  line-height: 1.18;
  letter-spacing: -0.06em;
  overflow-wrap: anywhere;
}
.balance-meta {
  display: block;
  margin-top: 7px;
  font-size: 12px;
  font-weight: 500;
  color: #c7cdea;
}
.period-totals {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: 17px;
  padding-top: 14px;
  border-top: 1px solid rgba(221, 225, 255, 0.2);
}
.period-label,
.period-value {
  display: block;
}
.period-item {
  min-width: 0;
  font-size: 11px;
  color: #d3d7ef;
}
.period-totals .period-value {
  margin-top: 4px;
  font-size: clamp(12px, 3.2vw, 16px);
  font-weight: 650;
  color: #fff;
  overflow-wrap: anywhere;
}
.period-totals .credit {
  color: #a9e7d2;
}
.period-totals .debit {
  color: #ffd4bf;
}
.panel {
  padding: 17px 16px 16px;
  border: 1px solid #e3e7f0;
  background: #fff;
}
.heading {
  font-size: 16px;
  font-weight: 700;
  letter-spacing: -0.025em;
}
.scope,
.empty {
  color: #647187;
  font-size: 12px;
}
.empty {
  display: block;
  padding: 25px 0 16px;
  text-align: center;
}
.switcher {
  display: inline-flex;
  padding: 3px;
  border-radius: 9px;
  background: #eff1f7;
}
.switch,
.expand {
  margin: 0;
  border: 0;
  background: none;
  font: inherit;
  line-height: 1.25;
  cursor: pointer;
}
.switch::after,
.expand::after {
  border: 0;
}
.switch {
  padding: 7px 9px;
  font-size: 12px;
  border-radius: 7px;
  color: #58657a;
}
.switch.active {
  background: white;
  color: #4b4daf;
  font-weight: 650;
  box-shadow: 0 1px 4px rgba(38, 47, 78, 0.12);
}
.category-list,
.budget-list {
  display: grid;
  gap: 16px;
  margin-top: 17px;
}
.row-name {
  font-weight: 550;
  overflow-wrap: anywhere;
  line-height: 1.4;
}
.row-name,
.row-value {
  font-size: 14px;
  min-width: 0;
}
.row-value {
  text-align: right;
  font-weight: 650;
  overflow-wrap: anywhere;
  margin-left: auto;
}
.category-share {
  margin-top: 5px;
  color: #66748a;
  font-size: 11px;
}
.track {
  height: 5px;
  flex: 1;
  border-radius: 10px;
  overflow: hidden;
  background: #eff1f6;
}
.fill {
  height: 100%;
  border-radius: inherit;
}
.income-fill {
  background: #428f80;
}
.expense-fill {
  background: #c68165;
}
.budget-fill {
  background: #747acb;
}
.over-fill {
  background: #c67658;
}
.budget-values {
  flex-wrap: wrap;
  gap: 4px 12px;
  color: #66748a;
  font-size: 12px;
  margin: 8px 0;
}
.budget-spent {
  color: #303b54;
  font-weight: 600;
}
.named {
  min-width: 0;
  flex-wrap: wrap;
  gap: 4px 7px;
}
.archived,
.over {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px 6px;
  border-radius: 5px;
  font-size: 10px;
  line-height: 1.3;
  white-space: nowrap;
}
.archived {
  background: #f0f2f6;
  color: #66748a;
}
.over {
  background: #fff1e9;
  color: #a64226;
  font-weight: 600;
}
.account-row {
  margin-top: 11px;
  gap: 9px;
}
.account-icon {
  flex-shrink: 0;
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  color: #6569a4;
  background: #f1f2fb;
  border-radius: 9px;
}
.expand {
  color: #4f53ae;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 12px 5px 0;
  margin-top: 12px;
  width: 100%;
  border-top: 1px solid #edf0f5;
  font-size: 12px;
  font-weight: 600;
  border-radius: 0;
}
</style>
