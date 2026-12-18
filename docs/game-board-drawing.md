# 五子棋与画猜接口

动作类型使用小写。客户端向 `POST /rooms/{id}/actions` 提交 `type`、`payload` 和最近收到的 `phaseSeq`。表中的玩家字段均为账号 UUID。进行中用房间的 `members` 显示玩家姓名，回看战报用战报的 `names` 快照。完整 URL、房间权限和轮询方式见[多人游戏房间接口](games-api.md)。

## 五子棋 · GOMOKU

两名玩家按入座顺序分执黑白，黑先。开局后的 `phase` 为 `PLAY`。棋盘为 15 × 15 个交叉点，以左上角为 `(0,0)`，横向向右为 x，纵向向下为 y。

| 动作 | payload | 规则 |
|---|---|---|
| `place` | `{"x":7,"y":7}` | 轮到的玩家可在空交叉点落一子，坐标为 0–14 的整数。横、竖或对角线连续达到五子即胜，满盘仍无五连则和棋 |
| `draw` | `{}` | 任一方可提议，两名玩家都同意后和棋。落子会清除尚未达成的求和投票 |
| `resign` | `{}` | 对局中任一玩家可认输，对手获胜 |
| `rematch` | `{}` | 在 `FINISHED` 阶段，两名原玩家均未退出且分别同意后互换黑白，清空棋面开始下一局 |

主动退出立即判对手胜。服务端按最后心跳计算掉线时间，达到 120 秒判负。若检查时双方均已达到阈值，记为无胜方。终局原因 `reason` 取 `FIVE`、`BOARD_FULL`、`AGREED_DRAW`、`RESIGNED`、`LEFT` 或 `DISCONNECTED`。

| state 字段 | 含义 |
|---|---|
| `black`、`white`、`turn` | 执子双方和下一手玩家。终局时 `turn` 为 null |
| `moves`、`winningLine` | `moves` 按顺序记录 `{x,y,player}`。胜线为坐标数组 `[{x,y}]`，可覆盖超过五子的连续棋子 |
| `winner`、`reason` | 胜方账号及终局原因。进行中两者均为 null，和棋时 `winner` 为 null |
| `drawVotes`、`rematchVotes` | 已同意求和、换色再战的玩家 ID 数组 |
| `history` | 最近 20 局的已结束棋谱，按结束顺序排列。每局包含 `black, white, moves, winningLine, winner, reason` |

观众看到相同的棋面。复盘第 n 手时取该局 `moves` 的前 n 项重绘。每局结束均生成独立战报，战报 `data` 与单条 `history` 的字段相同。

## 你画我猜 · DRAW_GUESS

支持 2–8 名玩家，按入座顺序轮流作画。`settings.cycles` 为每人作画次数，可选 1、2、3，默认 1。`durationSeconds` 为每轮绘画秒数，可选 60、90、120，默认 90。阶段和绝对截止时间读取房间的 `phase`、`deadlineAt`。

1. `PICK` 为画家提供三个候选词。30 秒到期后自动使用当前第一项开始绘画。
2. `DRAW` 期间，画家绘制，其他参赛者猜词。每位猜者每轮首次答对获得 `max(20, 100 − 2 × 已过去的整秒数)` 分，画家同时获得 15 分。计时起点为本轮开画时刻。
3. `REVEAL` 公开答案和本轮结果，5 秒后轮换画家。退出玩家的后续席次自动跳过。轮次用尽或余下参赛者少于两人时进入 `FINISHED`。

| 阶段 | 动作 | payload 和权限 |
|---|---|---|
| PICK | `choose` | 画家提交 `{"index":0}` 选择第 0–2 个候选词，或提交 `{"word":"热气球"}` 自定义 1–32 个 Unicode 码点的词 |
| PICK | `refresh` | 画家提交 `{}` 更换全部三个候选词，原选词截止时间继续生效 |
| DRAW | `stroke` | 画家提交一笔，例如 `{"points":[[0.1,0.2],[0.3,0.4]],"color":"#2655AA","width":4}` |
| DRAW | `undo`、`clear` | 画家提交 `{}` 撤销最后一笔或清空画布 |
| DRAW | `guess` | 猜者提交 `{"text":"hot air balloon"}`，长度 1–64 个 Unicode 码点。内建词接受中文或对应英文，自定义词匹配原词。比较时使用 Unicode NFKC、忽略大小写，只保留字母、数字与组合标记 |
| PICK / DRAW | `skip` | 画家或房主提交 `{}`，立即结束本轮 |

画布采用左上角为原点的归一化坐标，x、y 均在闭区间 [0,1]。每笔 1–256 个点、六位十六进制颜色、1–24 的整数线宽。当前画布最多 256 笔并累计最多 8192 个点。服务器将坐标舍入至四位小数。前端按返回的笔画顺序重绘，落笔单点可呈现为圆点。

| state 字段 | 含义与可见范围 |
|---|---|
| `artist, turnNumber, totalTurns, durationSeconds` | 当前画家、从 1 开始的席次、计划总席次及绘画时限 |
| `candidates, candidatesEn` | 仅选词阶段的画家收到。两个数组按同一索引提供中英词 |
| `word, wordEn` | 画家可见当前词，未选词时为 null。其余成员从揭晓开始可见。这些字段于猜词期间从猜者与观众响应中省略 |
| `strokes, solved` | 当前笔画数组及已猜中玩家 ID 数组 |
| `messages` | 本轮最近 80 项猜词 `{player,text,correct}`。猜中及含完整答案的消息令 `text` 为空，客户端可据 `correct` 显示猜中提示 |
| `scores` | 排名数组 `[{player,score,correct}]`，依次按总分、累计猜中次数降序排列，二者均相同时保留座次顺序 |
| `reason, history` | 当前揭晓原因及全部已揭晓席次。每条记录含 `turnNumber, artist, word, wordEn, reason, solved, awards`。`awards` 将各猜中者 ID 映射到该轮所得分数 |

所有在线猜者答对时记 `ALL_SOLVED`，画布计时到期为 `TIMEOUT`，手动跳过为 `SKIPPED`。画家主动离开为 `ARTIST_LEFT`，达到房间 30 秒心跳离线阈值为 `ARTIST_OFFLINE`。绘画期间已无在线猜者记 `NO_GUESSERS`。未选词即揭晓时，答案字段为 null。完局战报 `data` 包含最终 `scores` 和 `history`。

两款游戏对非法输入返回 `400 GAME_INVALID_MOVE`，当前阶段无法执行的动作返回 `409 GAME_ACTION_UNAVAILABLE`，当前身份无权执行的动作返回 `403 GAME_ACTION_DENIED`。客户端依错误码显示本地化反馈。
