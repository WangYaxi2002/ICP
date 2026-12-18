export type Section =
  | 'tenants'
  | 'accounts'
  | 'menus'
  | 'permissions'
  | 'members'
  | 'roles'
  | 'invites'
  | 'audit'

export type Action = 'create' | 'edit' | 'delete' | 'adminInvite' | 'toggle' | 'reset' | 'revoke'

export interface RoleOption {
  id: string
  name: string
  isAdmin: boolean
}

export interface AppPermissionOption {
  code: string
  nameZh: string
  nameEn: string
}
export interface MemberAppOption {
  appCode: string
  nameZh: string
  nameEn: string
  permissions: AppPermissionOption[]
}

export interface AdminRecord {
  id?: string
  accountId?: string
  code?: string
  name?: string
  nameZh?: string
  nameEn?: string
  username?: string
  displayName?: string
  enabled?: boolean
  platformAdmin?: boolean
  isAdmin?: boolean
  description?: string
  permissionCodes?: string[]
  parentId?: string | null
  route?: string | null
  permissionCode?: string | null
  sortOrder?: number
  appPermissionCodes?: string[]
  appsExplicit?: boolean
  roleIds?: string[]
  roles?: RoleOption[]
  createdAt?: string
  expiresAt?: string
  status?: string
  actorName?: string
  actorId?: string
  action?: string
  subject?: string
}

export function rowKey(row: AdminRecord): string {
  return row.id ?? row.accountId ?? row.code ?? ''
}

export function endpoint(section: Section, tenantId?: string): string {
  const resource = section === 'invites' ? 'invitations' : section
  const tenantScope =
    ['members', 'roles', 'invites'].includes(section) || (section === 'audit' && tenantId)
  if (tenantScope && !tenantId) throw new Error('Tenant is required')
  return tenantScope
    ? '/tenants/' + encodeURIComponent(tenantId!) + '/' + resource
    : '/platform/' + resource
}

export const supportedRoutes = ['members', 'roles', 'invites', 'audit', 'downloads', 'games', 'ledger']
export const builtinCodes = [
  'icp:member:read',
  'icp:member:manage',
  'icp:member:invite',
  'icp:role:read',
  'icp:role:manage',
  'icp:audit:read',
  'icp:file:download',
  'games:room:play',
  'ledger:book:read',
  'ledger:book:write',
  'weight:journal:use',
]

export const columns: Record<Section, string[]> = {
  tenants: ['identity', 'featureCount', 'status', 'createdAt'],
  accounts: ['identity', 'accountType', 'status', 'createdAt'],
  permissions: ['identity', 'description'],
  menus: ['identity', 'route', 'permissionCode', 'sortOrder', 'status'],
  members: ['identity', 'roleNames', 'memberApps', 'status', 'createdAt'],
  roles: ['identity', 'featureCount', 'roleType'],
  invites: ['identity', 'status', 'createdAt', 'expiresAt'],
  audit: ['event', 'actor', 'subject', 'createdAt'],
}

export function isTenantPage(section: Section, tenantId?: string) {
  return ['members', 'roles', 'invites'].includes(section) || (section === 'audit' && !!tenantId)
}

export function localizedName(row: AdminRecord, locale: string) {
  return (locale.startsWith('zh') ? row.nameZh : row.nameEn) || row.name || row.code || ''
}
