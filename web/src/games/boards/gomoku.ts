export interface Point {
  x: number
  y: number
}
export interface Move extends Point {
  player: string
}
export interface Match {
  black: string
  white: string
  moves: Move[]
  winner?: string | null
  reason?: string | null
  winningLine?: Point[]
}
