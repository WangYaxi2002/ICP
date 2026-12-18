# 灵账的账户、分类、项目与流水接口

所有路径位于 `/api/v1/tenants/{tenantId}/ledger` 下，使用平台会话。访问目标企业前须切换到该企业。读请求需 `ledger:book:read`，写请求同时需 `ledger:book:read`、`ledger:book:write` 和有效的 CSRF 令牌。平台停用 `ledger` 后业务接口返回 403。企业账本按人民币记账，金额最多两位小数，单个录入金额的绝对值上限为 999999999999.99 元。

## 基础资料

| 集合路径 | 录入字段 | 查询结果中的附加字段 |
|---|---|---|
| `/accounts` | `name, openingBalance, archived` | `id, balance, createdAt`，余额包含期初值和全部历史流水，期初值可为负数 |
| `/categories` | `name, type, archived` | `id, createdAt`，类型为 `INCOME` 或 `EXPENSE`，创建后固定 |
| `/projects` | `name, budget, archived` | `id, createdAt`，预算可为空或非负金额 |

`GET` 集合返回数组，包括归档项。`POST` 集合创建条目，默认为启用，账户期初默认为零。`PUT /{集合}/{id}` 全量修改并返回该条目，写入时传回 `archived` 的布尔值。名称为 1–100 个 Unicode 码点，在企业和同类资料内忽略大小写后唯一，收入和支出分类可以分别使用同名。新企业从空账本开始，记账前先创建账户。归档后可保留历史流水中的原引用，也可恢复使用。

`PUT` 可同时提交 `expectedItem` 对象，包含上次读取的全部录入字段。服务端锁定这一行后比对旧值，内容变化返回 409 `CONFLICT`。其他流水引起的账户余额变化不影响比对。省略 `expectedItem` 时保持原有更新行为。

## 流水

| 方法和路径 | 用途 |
|---|---|
| `GET /entries/{id}` | 查看单条流水 |
| `POST /entries` | 创建一条流水，可在请求头 `Idempotency-Key` 传一个新 UUID 作为流水 ID，同一用户重试相同内容将得到已有记录 |
| `PUT /entries/{id}` | 全量编辑同一条流水。可传 `expectedUpdatedAt`，以检测他人已提交的更改 |
| `DELETE /entries/{id}` | 删除流水，成功返回 204。可传查询参数 `expectedUpdatedAt` |

收入示例：

```json
{
  "type": "INCOME",
  "date": "2026-12-01",
  "amount": "1280.50",
  "accountId": "11111111-1111-4111-8111-111111111111",
  "categoryId": null,
  "projectId": null,
  "note": "十二月服务费"
}
```

`type` 为 `INCOME`、`EXPENSE` 或 `TRANSFER`。正数 `amount` 表示本次变动金额，`accountId` 表示收支账户或转出账户。转账必须另传不同的 `toAccountId`，同时将 `categoryId` 留空。收支可选类型匹配的分类。三类流水均可选择项目，未选即未分组。`date` 使用 ISO 日历日期，创建时省略则取北京时间当日。备注最多 500 个 Unicode 码点。

创建与更新响应包含 `id, type, date, amount, accountId, toAccountId, categoryId, projectId, note, createdBy, updatedBy, createdAt, updatedAt`。金额字段以 JSON 十进制数返回。建议编辑时原样传回 `updatedAt` 为 `expectedUpdatedAt`；过期版本返回 409 `CONFLICT`，客户端应重新读取。引用不在目标企业的条目返回 404 `NOT_FOUND`。无效金额、转账方向、分类类型或选用已归档资料返回 400 `INVALID_REQUEST`。收支、转账的余额变化由同一条流水计算，修改和删除立即反映到账面余额。

[筛选、分页、统计与 CSV 导出](ledger-reports.md)
