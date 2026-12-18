import type { LedgerData } from '../ledger/local'
import type { WeightData } from '../weight/local'

export type Data = LedgerData | WeightData
export interface Change {
  path: string
  method: 'POST' | 'PUT' | 'DELETE'
  body: Record<string, unknown>
  id: string
  stamp: string
  before: unknown
  after: unknown
}

// The document and its outbox are committed together in one SQLite transaction.
export interface LocalDocument {
  data: Data
  pending: Change[]
  lastSync: string
  modified: string
  auto: boolean
  imported: string
}
