<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronRight, CreditCard, FolderOpen, Layers, Plus } from 'lucide-vue-next'
import { locale, tr } from '../shared/i18n'
import { money, type Account, type Category, type Dictionary, type Kind, type Project } from './model'
type Item = Account | Category | Project
const props = defineProps<{ dict: Dictionary; writable: boolean }>()
const emit = defineEmits<{ edit: [kind: Kind, item?: Item] }>()
const kind = ref<Kind>('accounts')
const archived = ref(false)
const tabs = computed(() => [
  { key: 'accounts' as Kind, title: tr('账户', 'Accounts'), icon: CreditCard },
  { key: 'categories' as Kind, title: tr('分类', 'Categories'), icon: Layers },
  { key: 'projects' as Kind, title: tr('项目', 'Projects'), icon: FolderOpen },
])
const current = computed(() => tabs.value.find((x) => x.key === kind.value)!)
const items = computed(() => props.dict[kind.value].filter((x) => x.archived === archived.value))
const addLabel = computed(() =>
  kind.value === 'accounts'
    ? tr('新建账户', 'Add account')
    : kind.value === 'categories'
      ? tr('新建分类', 'Add category')
      : tr('新建项目', 'Add project'),
)
function detail(item: Item) {
  if ('openingBalance' in item)
    return tr('期初余额', 'Opening balance') + ' ' + money(item.openingBalance, locale.value)
  if ('budget' in item)
    return item.budget == null
      ? tr('未设预算', 'No budget set')
      : tr('项目预算', 'Budget') + ' ' + money(item.budget, locale.value)
  return item.type === 'INCOME' ? tr('收入分类', 'Income category') : tr('支出分类', 'Expense category')
}
function changeKind(next: Kind) {
  kind.value = next
  archived.value = false
}
</script>
<template>
  <view>
    <view class="ml-segment"
      ><button
        v-for="item in tabs"
        :key="item.key"
        :data-testid="'mobile-ledger-directory-' + item.key"
        :class="{ active: kind === item.key }"
        @click="changeKind(item.key)"
      >
        <component :is="item.icon" :size="16" />{{ item.title }}
      </button></view
    >
    <view class="ml-section-head">
      <view class="ml-title-count"
        ><text class="ml-h2">{{ current.title }}</text
        ><text class="ml-count">{{ items.length }}</text></view
      >
      <button
        v-if="writable"
        class="ml-plain"
        data-testid="mobile-ledger-directory-new"
        @click="emit('edit', kind)"
      >
        <Plus :size="16" />{{ addLabel }}
      </button>
    </view>
    <view class="ml-status"
      ><button :class="{ active: !archived }" @click="archived = false">
        {{ tr('使用中', 'Active') }}</button
      ><button :class="{ active: archived }" @click="archived = true">
        {{ tr('已归档', 'Archived') }}
      </button></view
    >
    <view v-if="!items.length" class="ml-card ml-empty"
      ><component :is="current.icon" :size="27" /><text>{{
        archived ? tr('还没有已归档资料', 'No archived items') : tr('还没有资料', 'No items yet')
      }}</text>
      <button v-if="!archived && writable" class="ml-text-btn" @click="emit('edit', kind)">
        {{ addLabel }}
      </button>
    </view>
    <view v-else class="ml-card ml-entry-list">
      <view v-for="row in items" :key="row.id" class="ml-entry">
        <button
          class="ml-row"
          :data-testid="'mobile-ledger-directory-item-' + row.id"
          :disabled="!writable"
          @click="emit('edit', kind, row)"
        >
          <view class="ml-row-symbol neutral"><component :is="current.icon" :size="18" /></view>
          <view class="ml-row-copy"
            ><text class="ml-row-title">{{ row.name }}</text
            ><text class="ml-row-desc">{{ detail(row) }}</text></view
          >
          <text v-if="'balance' in row" class="ml-dir-balance">{{ money(row.balance, locale) }}</text>
          <ChevronRight v-if="writable" :size="15" class="ml-chevron" />
        </button>
      </view>
    </view>
  </view>
</template>
