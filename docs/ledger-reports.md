# 灵账流水、统计与导出

三个只读接口均位于 `/api/v1/tenants/{tenantId}/ledger`。调用者需要登录、切换到目标企业并具有账本读取权限。每个响应以同一数据库快照为准，金额为人民币元，使用十进制定点数。

| 接口 | 返回内容 |
| --- | --- |
| `GET /entries` | `{items,page,pageSize,total}`。每行包含 `id,type,date,amount,accountId,toAccountId,categoryId,projectId,note,createdAt,updatedAt` 以及 `accountName,toAccountName,categoryName,projectName`。按记账日期、创建时间、ID 降序排列。页码自 1 起，默认每页 20 条，可选 1–100 条。 |
| `GET /stats` | 返回 `income,expense,net,accounts,projects,categories,months`，短区间额外返回 `days`。收入和支出均为正金额，结余等于收入减支出。内部转账可在流水中查看，对收支和结余的贡献为零。 |
| `GET /export.csv` | 导出全部匹配流水，与列表排序一致。UTF-8 BOM，英文表头可指定 `lang=en-US`，默认中文。日期、类型、金额、账户、转入账户、分类、项目和备注共八列。自定义名称和备注经过 CSV 转义和电子表格公式防护。 |

**通用筛选**
  
- `from` 和 `to` 为包含当日的 ISO 日期，分别可省略。起点晚于终点返回 400。
- `type` 为 `INCOME`、`EXPENSE` 或 `TRANSFER`。交叉条件使用「并且」。
- `accountId` 同时匹配转出和转入账户。`categoryId`、`projectId` 为条目对应标识。`projectId=none` 匹配未关联项目的条目。
- `q` 对备注做不区分大小写的字面子串匹配。百分号与下划线按普通字符处理。

**统计维度**

- `accounts` 包含企业所有账户的 `id,name,archived,openingBalance,balance`。余额取全期，包含期初、收支及双向转账。可针对银行卡筛选当月支出，同时查看该卡当前余额。
- `projects` 含 `id,name,archived,budget,income,expense,net,progress,lifetimeExpense,lifetimeProgress,overBudget`。收支和结余按当前筛选统计，`progress` 保留为筛选范围的支出占总预算的百分比。具名项目的 `lifetimeExpense` 累计该企业该项目的全部支出，`lifetimeProgress` 表示其占总预算的百分比。两个百分比均保留两位小数，预算为空或零时返回 null。`overBudget` 用精确金额比较累计支出和预算，超出一分钱也会返回 true。无预算时返回 false。未分组行的 `id`、`name` 与全期支出和全期使用率均为 null。归档项目继续参与统计。
- `categories` 按实际发生收支的分类返回 `id,name,type,income,expense`。归档分类的历史流水仍参与统计。
- `months` 按有收支发生的自然月返回 `month,income,expense,net`，月份格式 `YYYY-MM`，时间顺序从早到晚。
- 同时提供 `from`、`to` 且含首尾不超过 31 天时，`days` 按记账日期升序逐日返回 `date,income,expense,net`，日期格式 `YYYY-MM-DD`。没有匹配收支的日期金额均为零。日统计与月统计使用相同筛选和金额口径，跨月时各月仅累计区间内匹配的流水。更长区间或单端、无界查询沿用月报。
