export type AppCode = 'games' | 'weight' | 'ledger'
export type EnterpriseApp = Exclude<AppCode, 'weight'>
export const launchPermission: Record<AppCode, string> = {
  games: 'games:room:play',
  weight: 'weight:journal:use',
  ledger: 'ledger:book:read',
}
export type GameCode = 'MIND_SYNC' | 'WORD_CHAIN' | 'GOMOKU' | 'DRAW_GUESS'

export interface Names {
  nameZh: string
  nameEn: string
}
export interface CatalogFields extends Names {
  enabled: boolean
  sortOrder: number
}
export interface GameItem extends CatalogFields {
  code: GameCode
}
export interface AppItem extends CatalogFields {
  code: AppCode
  games: GameItem[]
}

export function catalogName(item: Names, locale: string): string {
  return locale.startsWith('zh') ? item.nameZh : item.nameEn
}
