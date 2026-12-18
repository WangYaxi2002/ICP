<script setup lang="ts">
import './messages'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  ArrowLeft,
  ArrowRight,
  Check,
  ChevronRight,
  DoorOpen,
  Gamepad2,
  History,
  Link2,
  LogOut,
  Play,
  Plus,
  RefreshCw,
  Settings2,
  UsersRound,
  X,
} from 'lucide-vue-next'
import { api, ApiError, errorText, send } from '../api'
import { useSession } from '../session'
import GameArt from './GameArt.vue'
import GameConfirm from './GameConfirm.vue'
import DrawingSettings from './DrawingSettings.vue'
import { useGameCatalog } from './useGameCatalog'
import WordGames from './WordGames.vue'
import GameReports from './GameReports.vue'
import GameBoard from './GameBoard.vue'
import DrawingGame from './DrawingGame.vue'
import {
  artKinds,
  countPlayers,
  roomRoles,
  type GameKind,
  type GameRoom,
  type GameReport,
  type RoomRole,
} from './model'
import './games.css'

const { t, te } = useI18n()
const session = useSession(),
  route = useRoute(),
  router = useRouter()
const { app, appName, codes, gameName, enabled } = useGameCatalog()
const catalogReady = ref(false)
const meId = computed(() => session.me?.id || '')
const tenantId = computed(() => String(route.params.tenantId || ''))
const roomId = computed(() => (typeof route.query.room === 'string' ? route.query.room : ''))
const base = computed(() => '/tenants/' + encodeURIComponent(tenantId.value) + '/games/rooms')
const rooms = ref<GameRoom[]>([]),
  room = ref<GameRoom | null>(null),
  reports = ref<GameReport[]>([])
const selected = ref<GameKind | null>(null),
  newName = ref(''),
  roomCode = ref(''),
  role = ref<RoomRole>('PLAYER')
const codeInput = ref<HTMLInputElement>()
const linkInput = ref<HTMLInputElement>()
const roomFilter = ref('all')
const loadingReports = ref(false)
const reportError = ref<unknown>(null)
const copied = ref(false),
  showLink = ref(false),
  showHistory = ref(false),
  showSettings = ref(false),
  confirmLeave = ref(false)
const editName = ref(''),
  cycles = ref(1),
  duration = ref(90)
const busy = ref(false),
  loading = ref(true),
  connectionError = ref<unknown>(null),
  actionError = ref<unknown>(null),
  localError = ref('')
const heartbeatMs = 3500
const metadataMs = 15000
let scope = 0
let poll: AbortController | null = null
let reportRequest = 0
let lastCatalog = 0
let lastReports = 0
let copyTimer: number | undefined
watch(
  codes,
  (available) => {
    if (!selected.value || !available.includes(selected.value))
      selected.value = available[0] ?? null
  },
  { immediate: true },
)
const visibleRooms = computed(() => rooms.value.filter((r) => enabled(r.game)))
const filteredRooms = computed(() =>
  visibleRooms.value.filter((r) => {
    if (roomFilter.value === 'mine') return !!r.myRole
    if (roomFilter.value === 'open') return r.status === 'WAITING' && countPlayers(r) < r.maxPlayers
    return true
  }),
)
const listing = computed(() => (room.value && enabled(room.value.game) ? room.value : null))
const defaultName = computed(() =>
  selected.value
    ? Array.from(t('games.defaultName', { name: gameName(selected.value) }))
        .slice(0, 80)
        .join('')
    : '',
)
const joined = computed(() => !!room.value?.myRole)
const isHost = computed(() => joined.value && room.value?.hostId === meId.value)
const roles = computed(() => (listing.value ? roomRoles(listing.value, meId.value) : []))
const players = computed(() => (room.value ? countPlayers(room.value) : 0))
const offlinePlayers = computed(
  () => room.value?.members.filter((m) => m.role === 'PLAYER' && !m.online) ?? [],
)
const pendingSeat = computed(() => joined.value && role.value !== room.value?.myRole)
const seatsHint = computed(() => {
  const current = room.value
  if (!current) return ''
  if (pendingSeat.value) return t('games.pendingSeat')
  if (players.value < current.minPlayers)
    return t('games.needPlayers', current.minPlayers - players.value)
  if (offlinePlayers.value.length)
    return t('games.waitOnline', { names: offlinePlayers.value.map((p) => p.name).join(', ') })
  return t(isHost.value ? 'games.ready' : 'games.waitHost')
})
const canStart = computed(
  () =>
    room.value?.status === 'WAITING' &&
    isHost.value &&
    !pendingSeat.value &&
    !offlinePlayers.value.length &&
    players.value >= room.value.minPlayers &&
    players.value <= room.value.maxPlayers,
)
const leaveHint = computed(() => {
  const r = room.value
  if (!r) return ''
  if (r.members.length === 1) return t('games.leaveLast')
  if (r.myRole === 'PLAYER' && r.status === 'RUNNING') {
    if (r.game === 'GOMOKU') return t('games.leaveForfeit')
    if (
      (r.game === 'MIND_SYNC' && Array.isArray(r.state.players) && r.state.players.length === 2) ||
      (r.game === 'WORD_CHAIN' && r.phase === 'CLUE_ENTRY' && !r.state.myCharacter)
    )
      return t('games.leaveEndsMatch')
    if (
      r.game === 'DRAW_GUESS' &&
      r.state.artist === meId.value &&
      ['PICK', 'DRAW'].includes(r.phase)
    )
      return t('games.leaveArtist')
    return t('games.leavePlaying')
  }
  return t('games.leaveSeat', { role: t('games.roles.' + r.myRole) })
})
const actionMessage = computed(() => (actionError.value ? failure(actionError.value) : ''))
const ranges: Record<GameKind, string> = {
  MIND_SYNC: '2–6',
  WORD_CHAIN: '2',
  GOMOKU: '2',
  DRAW_GUESS: '2–8',
}
const roomLink = computed(
  () =>
    window.location.origin +
    router.resolve({ path: route.path, query: { room: roomId.value } }).href,
)
function failure(err: unknown) {
  if (err instanceof ApiError && te('games.errors.' + err.code))
    return t('games.errors.' + err.code)
  return errorText(err, t)
}
function updateRole(sync = false) {
  if (!roles.value.includes(role.value)) role.value = roles.value[0] || 'SPECTATOR'
  if (sync && room.value?.myRole && roles.value.includes(room.value.myRole))
    role.value = room.value.myRole
}
function stopPoll() {
  poll?.abort()
  poll = null
}
function clearPrivateData() {
  room.value = null
  rooms.value = []
  reports.value = []
  reportRequest++
  loadingReports.value = false
  reportError.value = null
  showHistory.value = false
  showSettings.value = false
  confirmLeave.value = false
  showLink.value = false
}
function catalogDenied(e: unknown) {
  return e instanceof ApiError && ['APP_DISABLED', 'GAME_DISABLED'].includes(e.code)
}
async function readRoom(url: string, signal: AbortSignal) {
  // Preview exposes the public roster. Only members can request their individual game view.
  if (!room.value?.myRole) {
    const preview = await api<GameRoom>(url + '/preview', { signal })
    if (!preview.myRole || signal.aborted) return preview
  }
  return api<GameRoom>(url, { signal })
}
function acceptRoom(next: GameRoom) {
  const previous = room.value
  room.value = next
  if (!previous || previous.myRole !== next.myRole) updateRole(true)
  if (previous?.phaseSeq !== next.phaseSeq) actionError.value = null
  if (next.status !== 'WAITING' || !isHost.value) showSettings.value = false
  if (!next.myRole || previous?.status !== next.status) confirmLeave.value = false
  if (showHistory.value && next.myRole && previous?.phaseSeq !== next.phaseSeq) void fetchReports()
}
async function refresh(force = false) {
  if (
    !tenantId.value ||
    tenantId.value !== session.activeTenantId ||
    document.hidden ||
    busy.value ||
    (poll && !force)
  )
    return
  stopPoll()
  const request = new AbortController()
  poll = request
  const { signal } = request
  const id = roomId.value
  const url = base.value + (id ? '/' + encodeURIComponent(id) : '')
  try {
    // The router loads the catalog on entry. Each room read enforces the current app and
    // game switches, so a live room can refresh its display names separately from its heartbeat.
    const catalogDue =
      force ||
      !app.value ||
      !codes.value.length ||
      (id && room.value?.myRole ? Date.now() - lastCatalog >= metadataMs : !loading.value)
    let prefetched: GameRoom | null = null
    if (catalogDue) {
      if (id && room.value?.myRole && app.value && enabled(room.value.game)) {
        // A slow directory must not delay the player's presence update.
        const [snapshot] = await Promise.all([readRoom(url, signal), session.loadApps()])
        prefetched = snapshot
      } else {
        await session.loadApps()
      }
      if (signal.aborted) return
      lastCatalog = Date.now()
    }
    catalogReady.value = true
    if (!app.value || !codes.value.length || (room.value && !enabled(room.value.game))) {
      clearPrivateData()
      connectionError.value = id && app.value ? new ApiError(403, 'GAME_DISABLED') : null
      return
    }
    if (id) {
      const next = prefetched ?? (await readRoom(url, signal))
      if (signal.aborted) return
      if (!enabled(next.game)) throw new ApiError(403, 'GAME_DISABLED')
      acceptRoom(next)
    } else {
      const data = await api<GameRoom[]>(url, { signal })
      if (signal.aborted) return
      rooms.value = data
      if (showHistory.value && Date.now() - lastReports >= metadataMs) void fetchReports()
    }
    connectionError.value = null
    updateRole(loading.value)
  } catch (e) {
    if (signal.aborted) return
    connectionError.value = e
    if (e instanceof ApiError && [401, 403, 404].includes(e.status)) clearPrivateData()
    if (catalogDenied(e)) {
      // Remove the room immediately; a separate catalog read updates the shell and labels.
      lastCatalog = 0
      try {
        await session.loadApps()
      } catch {
        /* The next heartbeat retries. */
      }
    }
  } finally {
    if (poll === request) {
      loading.value = false
      poll = null
    }
  }
}
async function fetchReports() {
  const seq = ++reportRequest
  loadingReports.value = true
  reportError.value = null
  lastReports = Date.now()
  const url = roomId.value
    ? base.value + '/' + encodeURIComponent(roomId.value) + '/reports'
    : '/tenants/' + encodeURIComponent(tenantId.value) + '/games/reports'
  try {
    const data = await api<GameReport[]>(url)
    if (seq === reportRequest && showHistory.value)
      reports.value = data.filter((r) => enabled(r.game))
  } catch (e) {
    if (seq === reportRequest && showHistory.value) reportError.value = e
  } finally {
    if (seq === reportRequest) loadingReports.value = false
  }
}
function toggleHistory() {
  showHistory.value = !showHistory.value
  if (showHistory.value) void fetchReports()
}
async function open(id: string) {
  await router.push({ path: route.path, query: id ? { room: id } : {} })
}
function goToCode() {
  if (busy.value) return
  localError.value = ''
  actionError.value = null
  const value = roomCode.value.trim()
  let id = value
  if (value.includes('?')) {
    try {
      id = new URL(value, window.location.origin).searchParams.get('room') || ''
    } catch {
      id = ''
    }
  }
  if (!/^[a-f\d]{8}-(?:[a-f\d]{4}-){3}[a-f\d]{12}$/i.test(id)) {
    localError.value = 'invalidRoom'
    codeInput.value?.focus()
    return
  }
  void open(id)
}
function chooseGame(kind: GameKind) {
  selected.value = kind
  actionError.value = null
}
async function operation(fn: (isCurrent: () => boolean) => Promise<void>) {
  if (busy.value || tenantId.value !== session.activeTenantId) return false
  stopPoll()
  const started = scope
  const isCurrent = () => started === scope
  busy.value = true
  actionError.value = null
  let updateCatalog = false
  try {
    await fn(isCurrent)
    return isCurrent()
  } catch (e) {
    if (isCurrent()) {
      actionError.value = e
      if (catalogDenied(e)) {
        clearPrivateData()
        updateCatalog = true
      }
    }
    return false
  } finally {
    if (isCurrent()) {
      busy.value = false
      if (updateCatalog) void refresh(true)
    }
  }
}
function create() {
  const game = selected.value
  if (!game || !enabled(game)) return
  const name = newName.value.trim() || defaultName.value
  void operation(async (isCurrent) => {
    const data = await send<GameRoom>(base.value, 'POST', {
      game,
      name,
      settings:
        game === 'DRAW_GUESS' ? { cycles: cycles.value, durationSeconds: duration.value } : {},
    })
    if (isCurrent()) await open(data.id)
  })
}
function roomUpdate(path: string, method = 'POST', payload?: unknown) {
  const id = roomId.value
  if (!listing.value) return Promise.resolve(false)
  return operation(async (isCurrent) => {
    const data = await send<GameRoom>(
      base.value + '/' + encodeURIComponent(id) + path,
      method,
      payload,
    )
    if (!isCurrent()) return
    acceptRoom(data)
    connectionError.value = null
    updateRole(true)
  })
}
async function act(
  type: string,
  payload: Record<string, unknown> = {},
  done?: (ok: boolean) => void,
) {
  const currentScope = scope
  const ok =
    !!room.value &&
    (await roomUpdate('/actions', 'POST', { type, payload, phaseSeq: room.value.phaseSeq }))
  if (scope === currentScope) done?.(ok)
}
function startGame() {
  if (canStart.value) void roomUpdate('/start')
}
function closeDialog() {
  if (busy.value) return
  showSettings.value = false
  confirmLeave.value = false
  actionError.value = null
  localError.value = ''
}
function updateSettings() {
  if (!editName.value.trim()) {
    localError.value = 'required'
    return
  }
  localError.value = ''
  void roomUpdate('', 'PATCH', {
    name: editName.value.trim(),
    settings:
      room.value?.game === 'DRAW_GUESS'
        ? { cycles: cycles.value, durationSeconds: duration.value }
        : room.value?.settings || {},
  }).then((ok) => {
    if (ok) showSettings.value = false
  })
}
function edit() {
  if (!room.value) return
  actionError.value = null
  showSettings.value = true
  editName.value = room.value.name
  cycles.value = Number(room.value.settings.cycles) || 1
  duration.value = Number(room.value.settings.durationSeconds) || 90
}
function askToLeave() {
  actionError.value = null
  confirmLeave.value = true
}
function leave() {
  void operation(async (isCurrent) => {
    await send(base.value + '/' + encodeURIComponent(roomId.value) + '/leave', 'POST')
    if (isCurrent()) await router.replace({ path: route.path })
  })
}
async function copyLink() {
  const currentScope = scope
  try {
    await navigator.clipboard.writeText(roomLink.value)
    if (scope !== currentScope) return
    showLink.value = false
    copied.value = true
    window.clearTimeout(copyTimer)
    copyTimer = window.setTimeout(() => {
      copied.value = false
    }, 1800)
  } catch {
    if (scope !== currentScope) return
    showLink.value = true
    await nextTick()
    linkInput.value?.select()
  }
}
watch(
  [tenantId, roomId, () => session.activeTenantId],
  () => {
    scope++
    stopPoll()
    clearPrivateData()
    busy.value = false
    lastCatalog = Date.now()
    newName.value = ''
    cycles.value = 1
    duration.value = 90
    roomCode.value = ''
    role.value = 'PLAYER'
    roomFilter.value = 'all'
    window.clearTimeout(copyTimer)
    copied.value = false
    loading.value = true
    connectionError.value = null
    localError.value = ''
    actionError.value = null
    void refresh()
  },
  { immediate: true },
)
let timer: number
function resume() {
  if (document.hidden) stopPoll()
  else void refresh(true)
}
onMounted(() => {
  timer = window.setInterval(() => void refresh(), heartbeatMs)
  window.addEventListener('online', resume)
  document.addEventListener('visibilitychange', resume)
})
onUnmounted(() => {
  scope++
  reportRequest++
  stopPoll()
  window.clearInterval(timer)
  window.clearTimeout(copyTimer)
  window.removeEventListener('online', resume)
  document.removeEventListener('visibilitychange', resume)
})
</script>
<template>
  <div class="games-page">
    <div v-if="!roomId" class="page-heading game-room-heading game-lobby-banner">
      <div class="game-banner-main">
        <span class="game-banner-icon" aria-hidden="true"
          ><Gamepad2 :size="32" :stroke-width="1.6"
        /></span>
        <div>
          <h1>{{ appName }}</h1>
          <p>{{ t('games.lobbyHint') }}</p>
        </div>
      </div>
      <button
        v-if="app && codes.length"
        class="game-btn"
        data-testid="game-my-reports"
        aria-haspopup="dialog"
        @click="toggleHistory"
      >
        <History :size="15" />{{ t('games.myReports') }}
      </button>
    </div>
    <div v-else class="game-room-nav">
      <button class="text-button" data-testid="game-back" :disabled="busy" @click="open('')">
        <ArrowLeft :size="15" />{{ t('games.lobby') }}
      </button>
      <div v-if="app && listing" class="game-actions">
        <button class="game-btn compact" data-testid="game-share" @click="copyLink">
          <component :is="copied ? Check : Link2" :size="14" />
          <span aria-live="polite">{{ t(copied ? 'games.copied' : 'games.copyLink') }}</span>
        </button>
        <button
          v-if="joined"
          class="game-btn compact danger"
          :disabled="busy"
          data-testid="game-leave-open"
          aria-haspopup="dialog"
          @click="askToLeave"
        >
          <LogOut :size="14" />{{ t('games.leave') }}
        </button>
      </div>
    </div>
    <div v-if="showLink && app && listing" class="game-share" @keydown.esc="showLink = false">
      <label class="game-field">
        {{ t('games.copyManually') }}
        <input ref="linkInput" :value="roomLink" readonly @focus="linkInput?.select()" />
      </label>
      <button class="icon-button" :aria-label="t('general.close')" @click="showLink = false">
        <X :size="17" />
      </button>
    </div>
    <div v-if="connectionError" role="alert" class="notice error">
      <span>{{ failure(connectionError) }}</span
      ><button class="text-button" @click="refresh(true)">
        <RefreshCw :size="14" />{{ t('general.retry') }}
      </button>
    </div>
    <div
      v-if="actionMessage && !showSettings && !confirmLeave"
      role="alert"
      class="notice error game-action-error"
    >
      {{ actionMessage }}
      <button class="icon-button" :aria-label="t('general.close')" @click="actionError = null">
        <X :size="16" />
      </button>
    </div>
    <section
      v-if="catalogReady && !app"
      class="game-panel game-empty"
      role="status"
      data-testid="game-unavailable"
    >
      <Gamepad2 :size="24" />{{ t('games.errors.APP_DISABLED') }}
      <RouterLink class="text-button" :to="'/t/' + tenantId + '/overview'">{{
        t('nav.overview')
      }}</RouterLink>
    </section>
    <section
      v-else-if="!roomId && catalogReady && !codes.length"
      class="game-panel game-empty"
      role="status"
      data-testid="game-empty-catalog"
    >
      <Gamepad2 :size="24" />{{ t('games.noEnabledGames') }}
    </section>
    <div v-else-if="!catalogReady && !connectionError" class="game-empty">
      {{ t('general.loading') }}
    </div>
    <template v-else-if="!roomId && app && selected">
      <ElDialog
        v-if="showHistory"
        :model-value="true"
        append-to-body
        align-center
        class="game-dialog game-myreports"
        :title="t('games.myReports')"
        :before-close="toggleHistory"
      >
        <GameReports
          :reports="reports"
          :loading="loadingReports"
          :error="reportError ? failure(reportError) : ''"
          @retry="fetchReports"
        />
      </ElDialog>
      <div class="game-lobby">
        <section class="game-panel game-library">
          <header class="game-panel-head">
            <div>
              <h2>{{ t('games.createRoom') }}</h2>
              <p>{{ t('games.pickGame') }}</p>
            </div>
          </header>
          <div class="game-library-grid" role="group" :aria-label="t('games.pickGame')">
            <button
              v-for="game in codes"
              :key="game"
              class="game-choice"
              :class="{ selected: selected === game }"
              :aria-pressed="selected === game"
              :disabled="busy"
              :data-testid="'game-type-' + game"
              @click="chooseGame(game)"
            >
              <GameArt :kind="artKinds[game]" />
              <span class="game-selected-mark" aria-hidden="true" v-if="selected === game"
                ><Check :size="13" :stroke-width="3"
              /></span>
              <span class="game-card-label"
                ><strong>{{ gameName(game) }}</strong
                ><small
                  ><UsersRound :size="13" />{{
                    t('games.playerRange', { range: ranges[game] })
                  }}</small
                ></span
              >
            </button>
          </div>
          <div class="game-rule">
            <p>{{ t('games.rules.' + selected) }}</p>
          </div>
          <DrawingSettings
            v-if="selected === 'DRAW_GUESS'"
            v-model:cycles="cycles"
            v-model:duration="duration"
          />
          <form class="game-panel-footer" @submit.prevent="create">
            <label class="game-field"
              >{{ t('games.roomName')
              }}<input
                v-model="newName"
                data-testid="game-name"
                maxlength="80"
                :disabled="busy"
                :placeholder="defaultName" /></label
            ><button class="primary" data-testid="game-create" :disabled="busy">
              <Plus :size="16" />{{ t('games.createRoom') }}
            </button>
          </form>
        </section>
        <section class="game-panel game-join-panel">
          <h2>{{ t('games.joinRoom') }}</h2>
          <p class="game-muted">{{ t('games.joinHint') }}</p>
          <form class="game-form" @submit.prevent="goToCode">
            <label class="game-field"
              >{{ t('games.roomCode')
              }}<input
                ref="codeInput"
                v-model="roomCode"
                :aria-invalid="!!localError"
                :aria-describedby="localError ? 'game-code-error' : undefined"
                @input="localError = ''"
                data-testid="game-code"
                autocomplete="off"
                :placeholder="t('games.codeHint')" /></label
            ><button class="primary" data-testid="game-join" :disabled="busy">
              <DoorOpen :size="16" />{{ t('games.findRoom') }}
            </button>
          </form>
          <p v-if="localError" class="game-field-error" id="game-code-error" role="alert">
            {{ t('games.validation.' + localError) }}
          </p>
        </section>
        <section class="game-panel game-rooms">
          <header class="game-panel-head">
            <div>
              <h2>{{ t('games.publicRooms') }}</h2>
              <p>{{ t('games.publicHint') }}</p>
            </div>
            <div class="game-actions">
              <select
                v-model="roomFilter"
                class="game-btn"
                data-testid="game-room-filter"
                :aria-label="t('games.filterRooms')"
              >
                <option value="all">{{ t('games.filterAll') }}</option>
                <option value="mine">{{ t('games.filterMine') }}</option>
                <option value="open">{{ t('games.filterOpen') }}</option>
              </select>
              <button
                class="game-btn"
                :aria-label="t('games.refresh')"
                :disabled="busy"
                @click="refresh(true)"
              >
                <RefreshCw :size="15" />
              </button>
            </div>
          </header>
          <div v-if="filteredRooms.length" class="game-room-list">
            <button
              v-for="item in filteredRooms"
              :key="item.id"
              class="game-room-link game-room-list-row"
              :disabled="busy"
              @click="open(item.id)"
            >
              <div class="listed-room">
                <span
                  class="game-room-symbol"
                  :class="'symbol-' + artKinds[item.game]"
                  aria-hidden="true"
                  ><Gamepad2 :size="17"
                /></span>
                <div>
                  <strong>{{ item.name }}</strong>
                  <span v-if="item.myRole" class="game-badge">{{ t('games.filterMine') }}</span>
                  <small>
                    {{ gameName(item.game) }} ·
                    <span class="listed-room-seats">{{
                      t('games.seats', { n: countPlayers(item), max: item.maxPlayers })
                    }}</span>
                  </small>
                </div>
              </div>
              <span class="game-room-status"
                ><span class="game-status" :data-status="item.status">{{
                  t('games.status.' + item.status)
                }}</span
                ><ChevronRight :size="16"
              /></span>
            </button>
          </div>
          <div v-else class="game-empty">
            <Gamepad2 :size="24" />{{
              t(
                loading
                  ? 'general.loading'
                  : visibleRooms.length
                    ? 'games.noMatches'
                    : 'games.noRooms',
              )
            }}
          </div>
        </section>
      </div>
    </template>
    <template v-else-if="listing">
      <header
        class="game-room-heading game-match-banner"
        :class="{ active: joined && listing.status !== 'WAITING' }"
      >
        <GameArt :kind="artKinds[listing.game]" aria-hidden="true" />
        <div>
          <div class="game-stage-meta"><Gamepad2 :size="15" />{{ gameName(listing.game) }}</div>
          <h1 :title="listing.name">{{ listing.name }}</h1>
          <div class="game-room-meta">
            <span class="game-status" :data-status="listing.status">{{
              t('games.status.' + listing.status)
            }}</span
            ><span>{{
              t('games.seats', { n: countPlayers(listing), max: listing.maxPlayers })
            }}</span>
          </div>
        </div>
      </header>
      <GameConfirm
        v-if="confirmLeave && joined"
        :title="t('games.leaveConfirm')"
        :confirm-label="t('games.confirmLeave')"
        confirm-test-id="game-leave"
        :busy="busy"
        :error="actionMessage"
        @cancel="closeDialog"
        @confirm="leave"
      >
        <p class="game-confirm-room">{{ listing.name }}</p>
        <p>{{ leaveHint }}</p>
        <p v-if="isHost && listing.members.length > 1">{{ t('games.transferHost') }}</p>
      </GameConfirm>
      <ElDialog
        v-if="showSettings && isHost"
        :model-value="true"
        align-center
        append-to-body
        class="game-dialog"
        :title="t('games.settings')"
        :close-on-click-modal="false"
        :show-close="!busy"
        :before-close="closeDialog"
      >
        <form id="game-settings-form" class="game-form" @submit.prevent="updateSettings">
          <label class="game-field">
            {{ t('games.roomName') }}
            <input
              v-model="editName"
              maxlength="80"
              data-testid="game-edit-name"
              :disabled="busy"
              :aria-invalid="!!localError"
              @input="localError = ''"
            />
          </label>
          <DrawingSettings
            v-if="listing.game === 'DRAW_GUESS'"
            v-model:cycles="cycles"
            v-model:duration="duration"
          />
          <p v-if="actionMessage || localError" role="alert" class="game-field-error">
            {{ localError ? t('games.validation.' + localError) : actionMessage }}
          </p>
        </form>
        <template #footer>
          <button class="button" :disabled="busy" @click="closeDialog">
            {{ t('games.cancel') }}
          </button>
          <button
            class="primary"
            form="game-settings-form"
            :disabled="busy"
            data-testid="game-save-settings"
          >
            {{ t('general.save') }}
          </button>
        </template>
      </ElDialog>
      <div class="game-room-grid">
        <div>
          <section v-if="!joined || listing.status === 'WAITING'" class="game-panel game-play">
            <h2>{{ t(joined ? 'games.waiting' : 'games.joinRoom') }}</h2>
            <p class="game-muted">{{ t('games.rules.' + listing.game) }}</p>
            <p v-if="listing.game === 'DRAW_GUESS'" class="game-small game-drawing-rules">
              {{
                t('games.drawingRules', {
                  cycles: listing.settings.cycles,
                  seconds: listing.settings.durationSeconds,
                })
              }}
            </p>
            <form
              class="game-form game-seats"
              @submit.prevent="roomUpdate('/join', 'POST', { role })"
            >
              <label v-if="roles.length > 1" class="game-field">
                {{ t('games.seat') }}
                <select v-model="role" :disabled="busy" data-testid="game-role">
                  <option v-for="r in roles" :key="r" :value="r">
                    {{ t('games.roles.' + r) }}
                  </option>
                </select>
              </label>
              <button
                v-if="!joined || pendingSeat"
                :class="joined ? 'game-btn' : 'primary'"
                data-testid="game-enter"
                :disabled="busy"
              >
                {{
                  t(
                    joined
                      ? 'games.switchSeat'
                      : role === 'SPECTATOR'
                        ? 'games.watch'
                        : 'games.joinRoom',
                  )
                }}
                <ArrowRight :size="15" />
              </button>
              <button
                v-if="pendingSeat"
                class="text-button"
                type="button"
                :disabled="busy"
                @click="updateRole(true)"
              >
                {{ t('games.cancel') }}
              </button>
            </form>
            <template v-if="joined">
              <p role="status" class="game-rule-summary game-small">{{ seatsHint }}</p>
              <div v-if="isHost" class="game-actions">
                <button
                  class="primary"
                  :disabled="busy || !canStart"
                  data-testid="game-start"
                  @click="startGame"
                >
                  <Play :size="15" />{{ t('games.start') }}
                </button>
                <button class="game-btn" data-testid="game-settings" :disabled="busy" @click="edit">
                  <Settings2 :size="15" />{{ t('games.settings') }}
                </button>
              </div>
            </template>
          </section>
          <template v-else-if="room">
            <GameBoard
              v-if="room.game === 'GOMOKU'"
              :room="room"
              :me-id="meId"
              :busy="busy"
              :error="actionMessage"
              @act="act"
            />
            <DrawingGame
              v-else-if="room.game === 'DRAW_GUESS'"
              :room="room"
              :me-id="meId"
              :busy="busy"
              :error="actionMessage"
              @act="act"
            />
            <WordGames
              v-else
              :room="room"
              :me-id="meId"
              :busy="busy"
              :error="actionMessage"
              @act="act"
            />
          </template>
          <section v-if="joined" class="game-panel game-report">
            <button class="game-room-link" :aria-expanded="showHistory" @click="toggleHistory">
              <span class="game-section-title"
                ><History :size="17" /><strong>{{ t('games.reports') }}</strong></span
              ><ChevronRight :size="16" /></button
            ><GameReports
              v-if="showHistory"
              :reports="reports"
              :loading="loadingReports"
              :error="reportError ? failure(reportError) : ''"
              @retry="fetchReports"
            />
          </section>
        </div>
        <aside class="game-panel game-players">
          <h2>{{ t('games.participants') }}</h2>
          <div class="game-players-list">
            <div v-for="m in listing.members" :key="m.id" class="game-player">
              <span class="game-player-avatar" :data-online="m.online">{{
                m.name.slice(0, 1)
              }}</span>
              <div>
                <span class="game-player-name"
                  >{{ m.name
                  }}<span v-if="m.id === meId" class="game-self">{{ t('games.you') }}</span></span
                ><small
                  >{{ t('games.roles.' + m.role) }} ·
                  {{ t(m.online ? 'games.online' : 'games.offline') }}</small
                >
              </div>
              <span v-if="m.id === listing.hostId" class="game-badge game-points">{{
                t('games.host')
              }}</span>
            </div>
          </div>
        </aside>
      </div>
    </template>
    <div v-else-if="loading" class="game-empty">{{ t('general.loading') }}</div>
  </div>
</template>
