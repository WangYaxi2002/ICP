<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElDialog } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import {
  Brush,
  Check,
  ChevronDown,
  ChevronRight,
  CircleAlert,
  Gamepad2,
  BookOpen,
  Grid3X3,
  Layers3,
  LoaderCircle,
  Pencil,
  RefreshCw,
  Weight,
  Sparkles,
  Type,
  X,
} from 'lucide-vue-next'
import LanguageSelect from '../components/LanguageSelect.vue'
import { api, send, errorText } from '../api'
import { useSession } from '../session'
import { catalogName, type AppItem, type CatalogFields, type GameItem } from './catalog'
import en from './en-US.json'
import zh from './zh-CN.json'
import './app-admin.css'

type Row = AppItem | GameItem
type Target = { kind: 'app' | 'game'; row: Row }
const { t, locale } = useI18n({ useScope: 'local', messages: { 'en-US': en, 'zh-CN': zh } })
const { t: globalT } = useI18n({ useScope: 'global' })
const session = useSession()
const list = ref<AppItem[]>([])
const loading = ref(true),
  loadError = ref<unknown>()
const opened = ref(true)
const target = ref<Target>(),
  saving = ref(false),
  validation = ref(''),
  saveError = ref<unknown>()
const saved = ref(false),
  navStale = ref(false)
const form = reactive({ nameZh: '', nameEn: '', enabled: true, order: '' })
const focusInput = ref<HTMLInputElement>()
let lastRequest = 0
const appIcons = { games: Gamepad2, weight: Weight, ledger: BookOpen }
const gameIcons = { MIND_SYNC: Sparkles, WORD_CHAIN: Type, GOMOKU: Grid3X3, DRAW_GUESS: Brush }
function byOrder<T extends Row>(items: T[]): T[] {
  return [...items].sort((a, b) => a.sortOrder - b.sortOrder || a.code.localeCompare(b.code, 'en'))
}
const apps = computed(() => byOrder(list.value))
function otherName(item: Row) {
  return locale.value.startsWith('zh') ? item.nameEn : item.nameZh
}
async function load() {
  const token = ++lastRequest
  loading.value = true
  loadError.value = undefined
  try {
    const rows = await api<AppItem[]>('/platform/apps')
    if (token === lastRequest) list.value = rows
  } catch (e) {
    if (token === lastRequest) loadError.value = e
  } finally {
    if (token === lastRequest) loading.value = false
  }
}
onMounted(load)
function edit(kind: Target['kind'], row: Row) {
  target.value = { kind, row }
  Object.assign(form, {
    nameZh: row.nameZh,
    nameEn: row.nameEn,
    enabled: row.enabled,
    order: String(row.sortOrder),
  })
  saveError.value = undefined
  validation.value = ''
  saved.value = false
  navStale.value = false
}
function close() {
  if (!saving.value) target.value = undefined
}
function focusFirst() {
  nextTick(() => focusInput.value?.focus())
}
async function refreshCatalog() {
  await Promise.all([
    load(),
    session.loadApps().then(
      () => {
        navStale.value = false
      },
      () => {
        navStale.value = true
      },
    ),
  ])
}

async function save() {
  if (!target.value || saving.value) return
  saveError.value = undefined
  validation.value = ''
  const nameZh = form.nameZh.trim(),
    nameEn = form.nameEn.trim()
  if (!nameZh || !nameEn) {
    validation.value = 'invalidNames'
    return
  }
  const order = Number(form.order)
  if (
    !form.order.trim() ||
    !Number.isSafeInteger(order) ||
    order < -2147483648 ||
    order > 2147483647
  ) {
    validation.value = 'invalidOrder'
    return
  }
  const { kind, row } = target.value
  const payload: CatalogFields = { nameZh, nameEn, enabled: form.enabled, sortOrder: order }
  const path =
    kind === 'app' ? '/platform/apps/' + row.code : '/platform/apps/games/games/' + row.code
  saving.value = true
  try {
    await send(path, 'PUT', payload)
    Object.assign(row, payload)
    saved.value = true
    target.value = undefined
    await refreshCatalog()
  } catch (e) {
    saveError.value = e
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <section class="app-admin">
    <header class="aa-heading">
      <div>
        <h1>{{ t('title') }}</h1>
        <p>{{ t('description') }}</p>
      </div>
      <button class="aa-btn" type="button" :disabled="loading || saving" @click="refreshCatalog">
        <RefreshCw :size="15" :class="{ 'aa-spin': loading }" />{{ t('refresh') }}
      </button>
    </header>
    <p v-if="saved" role="status" class="aa-notice">
      <Check :size="16" />{{ t(navStale ? 'errorRefresh' : 'saved')
      }}<button type="button" class="aa-icon" :aria-label="t('close')" @click="saved = false">
        <X :size="14" />
      </button>
    </p>
    <p v-if="loadError" role="alert" class="aa-error">
      <CircleAlert :size="16" />{{ errorText(loadError, globalT)
      }}<button class="aa-link" @click="refreshCatalog">{{ t('retry') }}</button>
    </p>
    <div class="aa-catalog" role="region" :aria-label="t('catalog')" :aria-busy="loading">
      <div v-if="!apps.length && loading" role="status" class="aa-empty">
        <LoaderCircle class="aa-spin" :size="20" />{{ t('loading') }}
      </div>
      <div v-else-if="!apps.length && !loadError" class="aa-empty">
        <Layers3 :size="25" />{{ t('empty') }}
      </div>
      <template v-if="apps.length">
        <div class="aa-columns aa-grid" aria-hidden="true">
          <span>{{ t('item') }}</span
          ><span>{{ t('status') }}</span
          ><span>{{ t('order') }}</span
          ><span>{{ t('actions') }}</span>
        </div>
        <article
          v-for="app in apps"
          :key="app.code"
          class="aa-app"
          :aria-label="catalogName(app, locale)"
        >
          <div class="aa-grid aa-row" :data-testid="'app-admin-row-' + app.code">
            <div class="aa-identity">
              <span class="aa-app-icon" :class="'aa-family-' + app.code"
                ><component :is="appIcons[app.code]" :size="21"
              /></span>
              <div class="aa-ident-text">
                <strong>{{ catalogName(app, locale) }}</strong
                ><small :lang="locale === 'zh-CN' ? 'en' : 'zh-CN'">{{ otherName(app) }}</small>
              </div>
              <button
                v-if="app.code === 'games'"
                type="button"
                class="aa-expand"
                data-testid="app-admin-game-toggle"
                aria-controls="app-admin-games"
                :aria-expanded="opened"
                :aria-label="t(opened ? 'collapse' : 'expand', { name: catalogName(app, locale) })"
                @click="opened = !opened"
              >
                {{ t('childCount', { count: app.games.length })
                }}<ChevronDown v-if="opened" :size="13" /><ChevronRight v-else :size="13" />
              </button>
            </div>
            <span class="aa-status" :class="{ on: app.enabled }"
              ><i aria-hidden="true" />{{ t(app.enabled ? 'enabled' : 'disabled') }}</span
            >
            <span class="aa-order"
              ><span>{{ t('order') }} </span>{{ app.sortOrder }}</span
            >
            <button
              class="aa-edit"
              type="button"
              data-testid="app-admin-edit"
              :aria-label="t('editItem', { name: catalogName(app, locale) })"
              @click="edit('app', app)"
            >
              <Pencil :size="14" />{{ t('edit') }}
            </button>
          </div>
          <div
            v-if="app.code === 'games' && opened"
            id="app-admin-games"
            class="aa-game-list"
            role="group"
            :aria-label="t('games')"
          >
            <div
              v-for="game in byOrder(app.games)"
              :key="game.code"
              class="aa-grid aa-row aa-game-row"
              :data-testid="'app-admin-row-' + game.code"
            >
              <div class="aa-identity">
                <span class="aa-game-icon"
                  ><component :is="gameIcons[game.code]" :size="16"
                /></span>
                <div class="aa-ident-text">
                  <strong>{{ catalogName(game, locale) }}</strong
                  ><small :lang="locale === 'zh-CN' ? 'en' : 'zh-CN'">{{ otherName(game) }}</small>
                </div>
              </div>
              <span
                class="aa-status"
                :class="{ on: game.enabled && app.enabled, parent: game.enabled && !app.enabled }"
                :title="game.enabled && !app.enabled ? t('parentHint') : undefined"
                ><i aria-hidden="true" />{{
                  t(game.enabled ? (app.enabled ? 'enabled' : 'parentDisabled') : 'disabled')
                }}</span
              >
              <span class="aa-order"
                ><span>{{ t('order') }} </span>{{ game.sortOrder }}</span
              >
              <button
                class="aa-edit"
                type="button"
                data-testid="app-admin-edit"
                :aria-label="t('editItem', { name: catalogName(game, locale) })"
                @click="edit('game', game)"
              >
                <Pencil :size="14" />{{ t('edit') }}
              </button>
            </div>
          </div>
        </article>
      </template>
    </div>
    <ElDialog
      v-if="target"
      :model-value="true"
      align-center
      append-to-body
      class="app-admin-dialog"
      :close-on-click-modal="false"
      :before-close="close"
      :title="t(target.kind === 'game' ? 'editGame' : 'editApp')"
      @opened="focusFirst"
    >
      <form id="app-admin-form" novalidate class="aa-form" @submit.prevent="save">
        <label
          >{{ t('zhName') }} *<input
            ref="focusInput"
            v-model="form.nameZh"
            required
            maxlength="100"
            data-testid="app-admin-name-zh"
            lang="zh-CN"
            autocomplete="off"
        /></label>
        <label
          >{{ t('enName') }} *<input
            v-model="form.nameEn"
            required
            maxlength="100"
            data-testid="app-admin-name-en"
            lang="en"
            autocomplete="off"
        /></label>
        <div class="aa-form-pair">
          <label
            >{{ t('status')
            }}<select v-model="form.enabled" data-testid="app-admin-enabled">
              <option :value="true">{{ t('on') }}</option>
              <option :value="false">{{ t('off') }}</option>
            </select></label
          >
          <label
            >{{ t('order')
            }}<input
              v-model="form.order"
              type="text"
              inputmode="numeric"
              required
              data-testid="app-admin-order"
              aria-describedby="aa-order-hint"
          /></label>
        </div>
        <p class="aa-hint" id="aa-order-hint">{{ t('orderHint') }}</p>
        <p v-if="!form.enabled" class="aa-warning">
          <CircleAlert :size="15" />{{
            t(target.row.code === 'games' ? 'disableGames' : 'disableHelp')
          }}
        </p>
        <p v-if="validation || saveError" role="alert" class="aa-error">
          {{ validation ? t(validation) : errorText(saveError, globalT) }}
        </p>
      </form>
      <template #footer
        ><div class="aa-dialog-footer">
          <LanguageSelect /><button class="aa-btn" type="button" :disabled="saving" @click="close">
            {{ t('cancel') }}
          </button>
          <button
            class="aa-btn aa-primary"
            type="submit"
            form="app-admin-form"
            data-testid="app-admin-save"
            :disabled="saving"
          >
            <LoaderCircle v-if="saving" class="aa-spin" :size="15" />{{
              t(saving ? 'saving' : 'save')
            }}
          </button>
        </div></template
      >
    </ElDialog>
  </section>
</template>
