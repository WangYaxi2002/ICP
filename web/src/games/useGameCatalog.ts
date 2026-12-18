import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { catalogName } from '../apps/catalog'
import { useSession } from '../session'
import { gameKinds, type GameKind } from './model'

export function useGameCatalog() {
  const session = useSession()
  const { t, locale } = useI18n()
  const app = computed(() => session.apps.find((item) => item.code === 'games' && item.enabled))
  const games = computed(() =>
    (app.value?.games ?? [])
      .filter((item) => item.enabled && gameKinds.includes(item.code))
      .sort((a, b) => a.sortOrder - b.sortOrder || a.code.localeCompare(b.code)),
  )
  const byCode = computed(() => new Map(games.value.map((game) => [game.code, game])))
  const codes = computed(() => games.value.map((game) => game.code))
  const appName = computed(() =>
    app.value ? catalogName(app.value, locale.value) : t('nav.games'),
  )
  const enabled = (code: GameKind) => byCode.value.has(code)
  function gameName(code: GameKind) {
    const row = byCode.value.get(code)
    return row ? catalogName(row, locale.value) : t('games.names.' + code)
  }
  return { app, appName, codes, gameName, enabled }
}
