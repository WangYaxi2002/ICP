export const gameKinds = ['MIND_SYNC', 'WORD_CHAIN', 'GOMOKU', 'DRAW_GUESS'] as const
export type GameKind = (typeof gameKinds)[number]
export type RoomRole = 'PLAYER' | 'SPECTATOR' | 'REFEREE'
export interface GameMember {
  id: string
  name: string
  role: RoomRole
  online: boolean
}
export interface GameRoom {
  id: string
  game: GameKind
  name: string
  hostId: string
  status: 'WAITING' | 'RUNNING' | 'FINISHED'
  phase: string
  phaseSeq: number
  deadlineAt: string | null
  settings: Record<string, unknown>
  version: number
  myRole: RoomRole | null
  members: GameMember[]
  minPlayers: number
  maxPlayers: number
  state: Record<string, unknown>
}
export interface GameReport {
  id: string
  createdAt: string
  game: GameKind
  data: Record<string, unknown>
  roomName?: string
  roomId?: string
  names?: Record<string, string>
}
export function countPlayers(room: GameRoom) {
  return room.members.filter((member) => member.role === 'PLAYER').length
}
export function roomRoles(room: GameRoom, meId: string): RoomRole[] {
  if (room.status !== 'WAITING') return ['SPECTATOR']
  const roles: RoomRole[] = []
  if (countPlayers(room) < room.maxPlayers || room.myRole === 'PLAYER') roles.push('PLAYER')
  if (
    room.game === 'WORD_CHAIN' &&
    !room.members.some((member) => member.role === 'REFEREE' && member.id !== meId)
  )
    roles.push('REFEREE')
  roles.push('SPECTATOR')
  return roles
}
export const artKinds: Record<GameKind, string> = {
  MIND_SYNC: 'mind',
  WORD_CHAIN: 'sentence',
  GOMOKU: 'gomoku',
  DRAW_GUESS: 'draw',
}
