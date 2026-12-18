# 多人游戏房间接口

同一企业中具有 `games:room:play` 权限的成员可以浏览大厅、创建或加入房间。当前会话所选企业须与路径中的 `tenantId` 一致。所有接口以 `/api/v1/tenants/{tenantId}/games` 为前缀。写请求采用平台会话和 CSRF 令牌。

| 方法与路径 | 输入或结果 |
|---|---|
| `GET /rooms` | 返回大厅房间数组，支持 `?game=GOMOKU`。优先显示已加入的房间，再按创建时间倒序，最多 100 条 |
| `POST /rooms` | `{game, name, settings?}`。创建者成为房主并占一个玩家席位 |
| `GET /rooms/{id}/preview` | 通过房间分享链接获取公开摘要及可选席位，无须先加入 |
| `GET /rooms/{id}` | 返回该成员的房间详情，同时更新在线心跳。建议每 3 至 5 秒轮询 |
| `POST /rooms/{id}/join` | `{role}`。可用席位为 `PLAYER`、`SPECTATOR`、`REFEREE`，仅首尾造句设一名裁判。等待期间可换席。开局后新成员可作为观众进入 |
| `PATCH /rooms/{id}` | 房主在等待期间提交 `{name?, settings?}`，若提交 settings 则整体替换设置 |
| `POST /rooms/{id}/start` | 房主开局，请求体为空。玩家数量及在线状态须满足当前游戏规则 |
| `POST /rooms/{id}/actions` | `{type, payload, phaseSeq?}`，例如五子棋落子需提供坐标。推荐回传界面对应的 phaseSeq |
| `POST /rooms/{id}/leave` | 返回 204。房主退出后由剩余玩家优先接任。最后一位成员离开后，房间从大厅关闭 |
| `GET /reports` | 当前账号曾加入的房间最近 100 条战报，包括已关闭房间 |
| `GET /rooms/{id}/reports` | 此房间当前或曾经加入的成员可读，按最近完局/完轮时间倒序返回战报 |

创建、加入、修改、开始和游戏动作均返回与详情相同的结构。房间名称限 1 至 80 个字符。游戏代码为 `MIND_SYNC`（心意相通）、`WORD_CHAIN`（首尾造句）、`GOMOKU`（五子棋）、`DRAW_GUESS`（你画我猜）。你画我猜支持 `settings.cycles` 为 1、2 或 3，`settings.durationSeconds` 为 60、90 或 120，默认分别为 1 和 90。其他游戏使用空设置对象。

## 房间响应

```json
{
  "id": "房间 UUID",
  "game": "GOMOKU",
  "name": "周五棋局",
  "hostId": "房主账号 UUID",
  "status": "WAITING",
  "phase": "WAITING",
  "phaseSeq": 0,
  "deadlineAt": null,
  "settings": {},
  "version": 0,
  "myRole": "PLAYER",
  "members": [{"id": "账号 UUID", "name": "小林", "role": "PLAYER", "online": true}],
  "minPlayers": 2,
  "maxPlayers": 2,
  "state": {}
}
```

`status` 为 `WAITING`、`RUNNING` 或 `FINISHED`。`phase` 为引擎的阶段代码。`deadlineAt` 为 ISO 8601 绝对时刻，可为空。阶段切换会递增 `phaseSeq`，过期阶段的动作返回 409 与错误码 `STALE_PHASE`，客户端应刷新详情。版本号 `version` 跟随房间业务变更。在线状态随时间独立计算。已超过 30 秒无心跳的在场成员标记为离线。进行中的游戏由服务端按规则处理超时及掉线，服务重启后继续推进。

大厅仅显示公开资料，`state` 为空，对未加入的用户 `myRole` 为空。详情投影 `state` 由服务器根据当前账号与游戏阶段生成，包含可以显示的牌面、笔画或文字与可执行动作。战报数组元素含 `id`、`roomId`、`roomName`、`createdAt`、`game`、`names`（账号 ID 到显示名称的快照）、`data`（对应游戏的公开战报）。五子棋同房再战仍保留前一局的记录。

各游戏的动作区分大小写。玩法、投影字段和战报格式见[心意相通与首尾造句](game-word-rules.md)及[五子棋与画猜](game-board-drawing.md)。
