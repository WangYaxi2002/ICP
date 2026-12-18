# Administration API

All paths below start at `/api/v1`. Requests and responses use JSON. GET collections return arrays. IDs are UUIDs, dates are ISO instants. Errors use `{code}`. A successful write with no result returns 204. Platform calls require an active platform administrator. Tenant calls require the selected tenant and an active membership. Permission codes are independent of locale.

## Platform

| Method and path | Request | Result |
|---|---|---|
| GET /platform/overview?q= | Optional literal name or code substring, up to 200 characters | {tenantCount,accountCount,permissionCount,tenants}. Totals cover the platform. Up to six newest matching enterprises with id, code, name, enabled and createdAt |
| GET /platform/apps | | Top-level apps and all games, including disabled entries |
| PUT /platform/apps/{code} | {nameZh,nameEn,enabled,sortOrder} | Updated app with its games |
| PUT /platform/apps/games/games/{kind} | {nameZh,nameEn,enabled,sortOrder} | Updated game |
| GET /platform/tenants | | Tenant[] |
| POST /platform/tenants | {code,name,permissionCodes?: string[]} (defaults to all current permissions except `icp:file:download`) | {tenant:Tenant,inviteToken:string} for the first administrator |
| PUT /platform/tenants/{id} | {name,enabled,permissionCodes:string[]} | Tenant |
| POST /platform/tenants/{id}/admin-invitations | | {inviteToken:string} (replacement or additional administrator invitation) |
| GET /platform/accounts | | Account[] |
| PUT /platform/accounts/{id} | {enabled:boolean} | 204 |
| POST /platform/accounts/{id}/reset-password | {password:string} | 204. next login requires changing the password |
| GET /platform/permissions | | Permission[] |
| POST /platform/permissions | {code,nameZh,nameEn,description?} | Permission |
| PUT /platform/permissions/{code} | {nameZh,nameEn,description?} | Permission. Code is immutable |
| DELETE /platform/permissions/{code} | | 204 on success. A built-in permission or one referenced by a menu or tenant entitlement returns 409 |
| GET /platform/menus | | Menu[] |
| POST /platform/menus, PUT /platform/menus/{id} | {parentId?:UUID,nameZh,nameEn,route?:string,permissionCode?:string,sortOrder:int,enabled:boolean} | Menu |
| DELETE /platform/menus/{id} | | 204. remove children first |
| GET /platform/audit | | Audit[] for platform activities, newest first (up to 200) |

Tenant = {id,code,name,enabled,permissionCodes:string[],createdAt}.
Account = {id,username,displayName,enabled,platformAdmin,createdAt}.
Permission = {code,nameZh,nameEn,description}.
Menu = {id,parentId,nameZh,nameEn,route,permissionCode,sortOrder,enabled}.
Audit = {id,actorId,actorName,action,subject,createdAt}. Names and labels are rendered as text.
A menu route is either null (group) or one of `members`, `roles`, `invites`, `audit`, `downloads`, `games`, or `ledger` (implemented tenant views). Tenant and platform administrator identities are distinct permissions.

## Tenant

Prefix each path below with `/tenants/{tenantId}`. A role assignment belongs to one membership. The protected built-in tenant administrator role can always view, create, manage and invite members in its own tenant. Application access remains subject to tenant entitlements, platform availability and explicit member assignments.

| Method and path | Request | Result |
|---|---|---|
| GET /access | | {tenant,roles:Role[],permissions:string[],menus:Menu[]} |
| GET /permissions | | Permission[] from tenant catalog (for role editor) |
| GET /role-options | | [{id,name,isAdmin}] filtered to delegable roles for invitation and member editors |
| GET /members | | Member[] |
| GET /member-app-options | | Built-in tenant administrators receive `[{appCode,nameZh,nameEn,permissions:[{code,nameZh,nameEn}]}]` |
| POST /members | `{username,displayName?,temporaryPassword,roleIds:UUID[],appPermissionCodes:string[]}` | 201 with `{accountId,username,displayName,mustChangePassword:true}` |
| PUT /members/{accountId} | `{enabled?,roleIds?:UUID[],appPermissionCodes?:string[],expected?:MemberSnapshot}` | 204. Supply at least one change |
| GET /roles | | Role[] |
| POST /roles, PUT /roles/{id} | {name,description?,permissionCodes:string[]} | Role |
| DELETE /roles/{id} | | 204. assigned or invited roles must be released first |
| GET /invitations | | Invitation[] |
| POST /invitations | {roleIds:UUID[]} | {inviteToken:string} |
| DELETE /invitations/{id} | | 204 |
| GET /audit | | Audit[] from the tenant, newest first (up to 200) |
| GET /downloads | | Available Android packages as `{code,nameZh,nameEn,fileName,sizeBytes}[]` |
| GET /downloads/{code} | `ledger` or `weight` | APK attachment with private, no-store caching |

Member = {accountId,username,displayName,enabled,roleIds:UUID[],roles:[{id,name,isAdmin}],appsExplicit,appPermissionCodes:string[],createdAt}.
MemberSnapshot contains `enabled`, `roleIds`, `appsExplicit` and `appPermissionCodes` from the member list when the editor opened. Sending this optional snapshot protects the fields being edited against concurrent changes. A conflict returns 409 `MEMBER_CHANGED`. Reload the member before making a new edit.
Role = {id,name,description,isAdmin,permissionCodes:string[]}.
Invitation = {id,createdBy,createdAt,expiresAt,usedAt,revokedAt,roleIds:UUID[],status} where status is PENDING, USED, REVOKED, or EXPIRED.
Built-in permissions are `icp:member:read`, `icp:member:manage`, `icp:member:invite`, `icp:role:read`, `icp:role:manage`, `icp:audit:read`, `icp:file:download`.
System role labels should be localized using isAdmin; custom role names are shown verbatim.

Both download requests require `icp:file:download` in the current enterprise. Each file also requires its enabled app and either `ledger:book:read` for ledger or `weight:journal:use` for weight. The server checks the session and grants for each request. Anonymous requests return 401, denied access returns 403, and unknown or unavailable files return 404. Download URLs contain no access tokens.

Only the built-in tenant administrator may create an account directly or set `appPermissionCodes`. Account names are globally unique and case-insensitive. A duplicate returns 409 `USERNAME_TAKEN`. Existing accounts join other tenants through an invitation. A newly created account must change its temporary password on first login.

Application permissions are `games:room:play`, `weight:journal:use`, `ledger:book:read`, and `ledger:book:write`. Assign both ledger permissions for write access. Explicit assignments replace the app permissions inherited from roles within this tenant. Sending an empty list removes all currently assignable apps. An omitted field preserves existing settings, and temporary platform suspension preserves a previous grant.

In a selected tenant, the personal journal requires `weight:journal:use` through a role or an explicit member assignment. This applies to the app catalog and all `/weight` endpoints, including CSV export. Before tenant selection, the catalog combines grants from active memberships. A newly registered user awaiting their first invitation acceptance has no grants. A platform administrator without memberships retains personal journal access. Journal records belong to the account across its memberships and survive permission changes.
