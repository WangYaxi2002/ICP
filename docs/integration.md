# 子项目接入约定

## 标识与管理范围

每个子项目使用稳定的小写应用编码。ICP 使用 `icp`，例如未来的工单服务可使用 `tickets`。权限码由应用、资源和动作三段组成，例如 `tickets:ticket:read`。角色名称可由企业修改，权限判断使用权限码。账号和企业通过 UUID 关联，用户名、企业名称和双语菜单文案只用于展示。

在平台登记权限目录，提供中英文名称。为特定企业开通功能后，企业管理员才能把对应权限分配给角色。菜单需要稳定的路由标识、中英文名称和可选的显示权限。菜单层级和排序由平台维护。新增 Vue 业务模块时，把路由标识加入后端允许的路由目录和前端的页面映射，再登记菜单。

## 首版接口

| 接口 | 用途 |
|---|---|
| `GET /api/v1/me` | 返回当前账号、可访问的企业及当前企业标识 |
| `GET /api/v1/apps/catalog` | 返回平台已启用且当前用户可进入的子应用。切换企业会重新计算。休闲游戏的 `games` 数组只包含已启用玩法。父子分别按 `sortOrder`、`code` 排序，名称提供 `nameZh` 和 `nameEn` |
| `POST /api/v1/auth/switch-tenant` | 凭当前会话和 CSRF 令牌提交 `{"tenantId":"<uuid>"}`，校验成员资格并切换企业 |
| `GET /api/v1/tenants/{tenantId}/access` | 读取该账号在当前企业的角色、有效权限和菜单 |

平台 Vue 客户端从同源 `/api/v1` 访问 REST 接口。菜单和按钮可见性用于引导操作，每个业务接口负责校验身份、企业以及所需权限。企业业务记录应归属于明确的企业，关联数据也须校验企业归属。使用平台服务端会话时，写请求先获取 `GET /api/v1/auth/csrf` 返回的令牌，按响应指定的请求头提交。详见 [管理接口](admin-api.md)。

## 登录、会话和邀请

下表中的路径以 `/api/v1` 为前缀。浏览器通过同源的 HttpOnly Cookie 保存会话，密码、CSRF 令牌和邀请令牌均不应写入日志。所有 POST、PUT、PATCH 和 DELETE 请求都需要 CSRF 令牌。先调用 `GET /auth/csrf`，再将响应中的 `headerName` 和 `token` 作为请求头名称和值。登录、注册或改密成功后重新获取令牌。

| 方法与路径 | 请求 | 成功响应 |
|---|---|---|
| `GET /auth/csrf` | 无 | `{headerName, token}` |
| `POST /auth/login` | `{username, password}` | 当前账号及可访问企业，与 `GET /me` 相同 |
| `POST /auth/change-password` | `{currentPassword, newPassword}` | 更新后的账号信息。改密会让其他登录会话失效 |
| `POST /auth/logout` | 无 | 204，当前会话结束 |
| `GET /invitations/{token}` | 无需登录 | 企业名称、角色、到期时间、状态 `status` 与能否注册 `registrationAvailable` |
| `POST /auth/register` | `{username, password, token}`，可选 `displayName` | 创建并登录全局账号，返回与 `GET /me` 相同的数据 |
| `POST /invitations/{token}/accept` | 已登录，用户确认后发送。请求体为空 | 加入企业并切换当前企业，返回更新后的账号与成员资格 |

管理员创建邀请时仅能取得一次原始令牌，网页邀请地址为 `/invite/{token}`，有效期为 48 小时。预览链接不会改变邀请状态。已有账号可以登录后确认加入。新用户使用有效邀请注册，再显式确认加入。一次邀请只能注册一个新账号。注册成功时邀请绑定到该账号，已绑定的邀请须由该账号确认。并发接受同一邀请时只有一次可以成功。过期、撤销或已使用的邀请会拒绝接受。

普通密码至少 10 个 Unicode 字符，UTF-8 编码最多 72 字节。如果 `GET /me` 返回 `mustChangePassword: true`，客户端应先进入改密页面。API 错误以 `{ "code": "..." }` 返回，界面根据当前语言显示错误消息。

## 独立部署的子项目

首版交付平台自身的会话认证。首次接入独立部署的应用时实施 OpenID Connect 授权码流程和 PKCE，为该应用配置独立客户端和回调地址，约定令牌签发者、受众、主体标识及企业授权查询方式。子项目以平台账号 UUID 为稳定主体，通过受控接口取得企业内的有效权限。平台的会话 Cookie、Redis 和数据库凭据属于平台运行环境。
