<script setup lang="ts">
import './messages'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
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
} from 'lucide-vue-next'
import { api, ApiError, errorText, send } from '../api'
import { useSession } from '../session'
import GameArt from './GameArt.vue'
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
const listing = computed(() => {
  const current = room.value || visibleRooms.value.find((r) => r.id === roomId.value)
  return current && enabled(current.game) ? current : null
})
const joined = computed(() => !!room.value?.myRole)
const isHost = computed(() => joined.value && room.value?.hostId === meId.value)
const roles = computed(() => (listing.value ? roomRoles(listing.value, meId.value) : []))
const players = computed(() => (room.value ? countPlayers(room.value) : 0))
const canStart = computed(
  () =>
    room.value?.status === 'WAITING' &&
    isHost.value &&
    players.value >= room.value.minPlayers &&
    players.value <= room.value.maxPlayers,
)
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
  lastReports = Date.now()
  const url = roomId.value
    ? base.value + '/' + encodeURIComponent(roomId.value) + '/reports'
    : '/tenants/' + encodeURIComponent(tenantId.value) + '/games/reports'
  try {
    const data = await api<GameReport[]>(url)
    if (seq === reportRequest && showHistory.value)
      reports.value = data.filter((r) => enabled(r.game))
  } catch (e) {
    if (seq === reportRequest && showHistory.value) actionError.value = e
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
    return
  }
  void open(id)
}
function chooseGame(kind: GameKind) {
  selected.value = kind
  localError.value = ''
  actionError.value = null
}
async function operation(fn: (isCurrent: () => boolean) => Promise<void>) {
  if (busy.value || tenantId.value !== session.activeTenantId) return
  stopPoll()
  const started = scope
  const isCurrent = () => started === scope
  busy.value = true
  actionError.value = null
  localError.value = ''
  let updateCatalog = false
  try {
    await fn(isCurrent)
  } catch (e) {
    if (isCurrent()) {
      actionError.value = e
      if (catalogDenied(e)) {
        clearPrivateData()
        updateCatalog = true
      }
    }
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
  const name = newName.value.trim() || t('games.defaultName', { name: gameName(game) })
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
  if (!listing.value || !enabled(listing.value.game)) return Promise.resolve()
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
function act(type: string, payload: Record<string, unknown> = {}) {
  if (room.value)
    void roomUpdate('/actions', 'POST', { type, payload, phaseSeq: room.value.phaseSeq })
}
function updateSettings() {
  if (!editName.value.trim()) {
    localError.value = 'required'
    return
  }
  const currentScope = scope
  void roomUpdate('', 'PATCH', {
    name: editName.value.trim(),
    settings:
      room.value?.game === 'DRAW_GUESS'
        ? { cycles: cycles.value, durationSeconds: duration.value }
        : room.value?.settings || {},
  }).then(() => {
    if (currentScope === scope && !actionError.value) showSettings.value = false
  })
}
function edit() {
  if (!room.value) return
  showSettings.value = !showSettings.value
  editName.value = room.value.name
  cycles.value = Number(room.value.settings.cycles) || 1
  duration.value = Number(room.value.settings.durationSeconds) || 90
}
function leave() {
  void operation(async (isCurrent) => {
    await send(base.value + '/' + encodeURIComponent(roomId.value) + '/leave', 'POST')
    if (isCurrent()) await open('')
  })
}
async function copyLink() {
  try {
    await navigator.clipboard.writeText(roomLink.value)
    copied.value = true
    window.clearTimeout(copyTimer)
    copyTimer = window.setTimeout(() => {
      copied.value = false
    }, 1800)
  } catch {
    showLink.value = true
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
    roomCode.value = ''
    role.value = 'PLAYER'
    showHistory.value = false
    showSettings.value = false
    confirmLeave.value = false
    showLink.value = false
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
        :aria-expanded="showHistory"
        @click="toggleHistory"
      >
        <History :size="15" />{{ t('games.myReports') }}
      </button>
    </div>
    <div v-else class="game-room-nav">
      <button class="text-button" data-testid="game-back" @click="open('')">
        <ArrowLeft :size="15" />{{ appName }}
      </button>
      <div v-if="app && listing" class="game-actions">
        <button class="game-btn compact" @click="copyLink">
          <component :is="copied ? Check : Link2" :size="14" />{{
            t(copied ? 'games.copied' : 'games.copyLink')
          }}</button
        ><button v-if="joined" class="game-btn compact" @click="confirmLeave = !confirmLeave">
          <LogOut :size="14" />{{ t('games.leave') }}
        </button>
      </div>
    </div>
    <label v-if="showLink && app && listing" class="game-field"
      >{{ t('games.copyManually')
      }}<input :value="roomLink" readonly @focus="($event.target as HTMLInputElement).select()"
    /></label>
    <div v-if="connectionError" role="alert" class="notice error">
      <span>{{ failure(connectionError) }}</span
      ><button class="text-button" @click="refresh(true)">
        <RefreshCw :size="14" />{{ t('general.retry') }}
      </button>
    </div>
    <div v-if="actionError || localError" role="alert" class="notice error">
      {{ localError ? t('games.validation.' + localError) : failure(actionError) }}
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
      <section v-if="showHistory" class="game-panel game-report game-myreports">
        <header class="game-panel-head">
          <h2>{{ t('games.myReports') }}</h2>
        </header>
        <GameReports :reports="reports" />
      </section>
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
          <form class="game-panel-footer" @submit.prevent="create">
            <label class="game-field"
              >{{ t('games.roomName')
              }}<input
                v-model="newName"
                data-testid="game-name"
                maxlength="64"
                :placeholder="t('games.defaultName', { name: gameName(selected) })" /></label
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
                v-model="roomCode"
                data-testid="game-code"
                autocomplete="off"
                :placeholder="t('games.codeHint')" /></label
            ><button class="primary" data-testid="game-join">
              <DoorOpen :size="16" />{{ t('games.findRoom') }}
            </button>
          </form>
        </section>
        <section class="game-panel game-rooms">
          <header class="game-panel-head">
            <div>
              <h2>{{ t('games.publicRooms') }}</h2>
              <p>{{ t('games.publicHint') }}</p>
            </div>
            <button
              class="game-btn compact"
              :aria-label="t('general.retry')"
              @click="refresh(true)"
            >
              <RefreshCw :size="15" />
            </button>
          </header>
          <div v-if="visibleRooms.length" class="game-room-list">
            <button
              v-for="item in visibleRooms"
              :key="item.id"
              class="game-room-link game-room-list-row"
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
                  <strong>{{ item.name }}</strong
                  ><small
                    >{{ gameName(item.game) }} ·
                    {{ t('games.seats', { n: countPlayers(item), max: item.maxPlayers }) }}</small
                  >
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
            <Gamepad2 :size="24" />{{ t(loading ? 'general.loading' : 'games.noRooms') }}
          </div>
        </section>
      </div>
    </template>
    <template v-else-if="listing">
      <header class="game-room-heading game-match-banner">
        <GameArt :kind="artKinds[listing.game]" aria-hidden="true" />
        <div>
          <div class="game-stage-meta"><Gamepad2 :size="15" />{{ gameName(listing.game) }}</div>
          <h1>{{ listing.name }}</h1>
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
      <div v-if="confirmLeave && joined" class="notice">
        <span>{{ t('games.leaveConfirm') }}</span
        ><button
          data-testid="game-leave"
          class="game-btn danger compact"
          :disabled="busy"
          @click="leave"
        >
          {{ t('games.leave') }}</button
        ><button class="text-button" @click="confirmLeave = false">{{ t('games.cancel') }}</button>
      </div>
      <div class="game-room-grid">
        <div>
          <section v-if="!joined || listing.status === 'WAITING'" class="game-panel game-play">
            <h2>{{ t(joined ? 'games.waiting' : 'games.joinRoom') }}</h2>
            <p class="game-muted">{{ t('games.rules.' + listing.game) }}</p>
            <form
              v-if="roles.length"
              class="game-form"
              @submit.prevent="roomUpdate('/join', 'POST', { role })"
            >
              <label class="game-field"
                >{{ t('games.seat')
                }}<select v-model="role" data-testid="game-role">
                  <option v-for="r in roles" :key="r" :value="r">
                    {{ t('games.roles.' + r) }}
                  </option>
                </select></label
              >
              <button
                v-if="!joined || role !== listing.myRole"
                class="game-btn"
                data-testid="game-enter"
                :disabled="busy"
              >
                {{ t(joined ? 'games.switchSeat' : 'games.joinRoom') }}<ArrowRight :size="15" />
              </button>
            </form>
            <template v-if="joined && room"
              ><div class="game-actions">
                <button
                  v-if="isHost"
                  class="primary"
                  :disabled="busy || !canStart"
                  data-testid="game-start"
                  @click="roomUpdate('/start')"
                >
                  <Play :size="15" />{{ t('games.start') }}</button
                ><button v-if="isHost" class="game-btn" @click="edit">
                  <Settings2 :size="15" />{{ t('games.settings') }}
                </button>
              </div>
              <p class="game-rule-summary game-small">
                {{ t(isHost ? 'games.minPlayers' : 'games.waitHost', { n: room.minPlayers }) }}
              </p>
              <form
                v-if="showSettings && isHost"
                class="game-form"
                @submit.prevent="updateSettings"
              >
                <label class="game-field"
                  >{{ t('games.roomName') }}<input v-model="editName" maxlength="64"
                /></label>
                <div v-if="room.game === 'DRAW_GUESS'" class="game-settings">
                  <label class="game-field"
                    >{{ t('games.cycles')
                    }}<select v-model.number="cycles">
                      <option v-for="n in [1, 2, 3]" :key="n" :value="n">{{ n }}</option>
                    </select></label
                  ><label class="game-field"
                    >{{ t('games.duration')
                    }}<select v-model.number="duration">
                      <option v-for="n in [60, 90, 120]" :key="n" :value="n">
                        {{ t('games.seconds', { n }) }}
                      </option>
                    </select></label
                  >
                </div>
                <button class="primary" :disabled="busy">{{ t('general.save') }}</button>
              </form>
            </template>
          </section>
          <template v-else-if="room">
            <GameBoard
              v-if="room.game === 'GOMOKU'"
              :room="room"
              :me-id="meId"
              :busy="busy"
              @act="act"
            />
            <DrawingGame
              v-else-if="room.game === 'DRAW_GUESS'"
              :room="room"
              :me-id="meId"
              :busy="busy"
              @act="act"
            />
            <WordGames v-else :room="room" :me-id="meId" :busy="busy" @act="act" />
          </template>
          <section v-if="joined" class="game-panel game-report">
            <button class="game-room-link" :aria-expanded="showHistory" @click="toggleHistory">
              <span class="game-section-title"
                ><History :size="17" /><strong>{{ t('games.reports') }}</strong></span
              ><ChevronRight :size="16" /></button
            ><GameReports v-if="showHistory" :reports="reports" />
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
                <span class="game-player-name">{{ m.name }}</span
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
