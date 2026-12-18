# 验收脚本

请在单独的 Compose 验收项目上运行。用例会创建随机命名的企业、账号、角色、邀请和审计记录。各套测试可重复执行，分别使用自己的测试数据。

先按主 README 配置 `.env`，然后从仓库根目录启动验收项目。

```sh
ICP_COOKIE_SECURE=false ICP_HTTP_PORT=3190 docker compose -p icp-verify up -d --build --wait
export ICP_TEST_URL=http://127.0.0.1:3190
python3 tests/api_acceptance.py
python3 tests/browser_acceptance.py
python3 tests/login_regression.py
```

接口脚本使用 Python 标准库。浏览器脚本使用 Python Playwright 和 Chromium，可通过 `python3 -m pip install playwright` 与 `python3 -m playwright install chromium` 安装。若已有兼容的 Chromium，可设置 `ICP_CHROMIUM` 为其可执行路径。测试默认从仓库的 `.env` 读取 `ICP_ADMIN_USERNAME`、`ICP_ADMIN_PASSWORD`，同名环境变量优先。可用 `ICP_TEST_ENV_FILE` 指定其他配置文件。

接口验收覆盖邀请绑定与并发核销、多企业成员关系、目录与双语菜单发布、权限回收、最后管理员保护、跨企业对象引用、成员与账号停用、密码重置、审计和 CSRF。浏览器验收在两个独立浏览器上下文中分别运行简体中文和英文流程，验证邀请注册、登录、企业切换、动态菜单、语言持久化、角色创建和成员授权，同时检查表单错误、接口错误和分页标签的语言。

工作台验收还会核对管理员专用聚合接口、字面搜索、桌面侧栏状态、手机导航及键盘焦点。登录回归覆盖公开首页的双语展示、产品详情、登录后返回应用、后台访问限制、过期令牌、错误重试上限、注销和会话过期后的原路径恢复。

若需验证 HTTPS 主站与 HTTP 本机转发并用的场景，可单独启动以下验收配置。浏览器可在回环地址测试 Secure 属性，Python 严格 CookieJar 用来复现 HTTP 下拒绝发送 Secure Cookie 的行为。后续使用这套配置时请将 `ICP_TEST_URL` 设为 `http://127.0.0.1:3191`。

```sh
ICP_COOKIE_SECURE=true ICP_HTTP_PORT=3190 ICP_PREVIEW_PORT=3191 docker compose -f compose.yaml -f compose.preview.yaml -p icp-verify up -d --build --wait
python3 tests/login_regression.py --url http://127.0.0.1:3191
python3 tests/login_regression.py --cookies-only --url http://127.0.0.1:3190 --local-url http://127.0.0.1:3191
```

数据库专项用例使用同一个验收 Compose 项目及上述 `ICP_TEST_URL`。

```sh
COMPOSE_PROJECT_NAME=icp-verify python3 tests/expired_invite.py
docker compose -p icp-verify exec -T postgres sh -c 'PGPASSWORD="$ICP_APP_PASSWORD" exec psql -h 127.0.0.1 -U icp_app -d icp -v ON_ERROR_STOP=1' < tests/rls.sql
```

过期邀请用例仅调整本次新建邀请的到期时间，核对新令牌的 48 小时有效期、公开预览状态和消费拒绝。RLS 用例通过运行时数据库角色验证企业过滤、复合外键、事务连接复用。

完成其他验收后，可重启这套测试环境，核对账号、企业、角色和已登录会话的持久化。端口必须与启动验收项目时一致。

```sh
ICP_HTTP_PORT=3190 ICP_TEST_URL=http://127.0.0.1:3190 python3 tests/restart_acceptance.py --project icp-verify
```

### 休闲游戏与个人体重

先按上文启动隔离验收项目并设置 `ICP_TEST_URL`，再执行以下命令。脚本只创建和操作本次验收的企业、玩家、房间及个人记录。

```sh
python3 tests/games_acceptance.py
python3 tests/weight_acceptance.py
COMPOSE_PROJECT_NAME=icp-verify python3 tests/game_timers.py
python3 tests/apps_browser_acceptance.py
```

游戏接口用例使用不同玩家、观众和裁判的独立登录会话，覆盖四款游戏的隐藏内容、回合推进、票数及积分、落子并发、复盘、画布同步和企业隔离。计时专项使用测试库调整本次房间的时钟或最后在线时间，验证三分钟揭晓、两分钟断线判负、绘画超时换人和猜中得分下限。

游戏同步专项可在 `web` 完成 `npm run build` 后，从仓库根目录执行 `python3 tests/game_sync_browser.py`。脚本使用模拟 API 和浏览器时钟，核对离线玩家对开局的影响、阶段切换后关闭旧确认框、输入草稿、慢请求下连续触屏笔画的提交顺序、后台暂停、重新同步及切换企业时的延迟响应。

体重用例核对并发编辑与删除冲突、公斤与斤换算、同日并发覆盖、7/30/90 天和全部筛选、周统计、连续记录、BMI、目标趋势、CSV、个人隔离及删除。浏览器用例使用真实 Chromium，以 1440×960 桌面、820×1180 触控平板、393×852 触控手机视口运行，切换中英文并操作体重记录、目标、导出和全部四款游戏。

游戏浏览器用例还会检查建房设置和换席取消、返回大厅保留席位、确认框在视口中居中且默认聚焦「取消」、退出请求失败后重试、房主交接、五子棋离场判负和重新观战。可用 `python3 tests/apps_browser_acceptance.py --device phone` 单独运行手机用例。

### 平台应用目录

以下两个用例调整全局应用开关。请对隔离验收实例显式设置 `ICP_TEST_URL`，依次运行这两个脚本，并与其他依赖应用状态的用例错开。每个脚本先保存应用与游戏的原始配置，结束时还原并比对全部配置字段。

```sh
export ICP_TEST_URL=http://127.0.0.1:3190
python3 tests/app_catalog_acceptance.py
python3 tests/app_catalog_browser.py
```

接口用例覆盖管理权限、中英文名称与排序、空游戏目录、停用后的游戏大厅、分享、房间、历史战报、体重与灵账接口，并核对恢复后的数据及企业授权。浏览器用例使用独立的管理员和成员会话，核对编辑表单、双语入口、已打开房间的停用效果和停用应用的直链。

### 企业直接建号与灵账

```sh
export ICP_TEST_URL=http://127.0.0.1:3190
python3 tests/ledger_acceptance.py
python3 tests/ledger_browser.py
```

两套测试各自创建独立企业和用户。接口用例验证临时密码首登改密、无管理角色的应用账号、授权失败回滚和企业隔离，也覆盖仅开通灵账只读时的企业成员管理。账务用例核对收入、支出和内转对项目、账户余额和月报金额的影响，检查分页、组合筛选、中英文 CSV、重复提交、过期编辑、删除和只读访问。浏览器用例由中文桌面管理端直接建号，使用英文手机端完成改密与记账，再用平板视口查看流水、切换语言并导出。降为只读后，原会话仍可查看企业账目。

## 安卓移动端

### 文件下载

先按[正式签名与私有发布](../mobile/README.md#正式签名与私有发布)生成两个 APK，并在启用两款应用的隔离验收项目上运行。验收将下载内容与本地 `mobile/dist/` 中的安装包逐字节比较。

```sh
export ICP_TEST_URL=http://127.0.0.1:3190
python3 tests/downloads_acceptance.py
python3 tests/downloads_browser.py
```

接口测试核对匿名访问、静态路径、仅有应用权限、跨企业请求、直接下载及撤权。浏览器测试核对登录跳转、中英文菜单、手机宽度下的真实下载和已打开页面撤权。

### 安装包业务验收

按[移动端构建说明](../mobile/README.md)生成两个 APK 后，使用独立 Compose 验收环境。以下命令假设已启动本页开头的 HTTP 验收项目，切勿对生产环境运行。测试使用 Python 3.10+、Playwright、Chromium 和 JDK 17+。先在仓库根目录执行。

```sh
export ICP_TEST_URL=http://127.0.0.1:3190
python3 tests/mobile_native.py
python3 tests/mobile_offline.py
python3 tests/mobile_sync_guards.py
```

脚本从两份 APK 读取实际资源，在 Chromium 内按安卓容器的内容安全策略运行，并在 JVM 中运行 APK 使用的 Java 网络客户端。内存会话、Python SQLite 和 CSV 缓冲区模拟安卓会话、本地数据库桥和系统文件选择器。APK 验收涵盖无网首次启动、重启、选择导入、离线增改删、账号隔离、自动同步开关、恢复联网、手动同步和双方修改同一条流水的冲突。并发用例用两个独立登录会话检查同日打卡、档案、账户、分类和项目的原子保护。Android Keystore、原生 SQLite 驱动、联网回调和文件选择器仍需真机复核。离线校验 HTTP 公网 IP、域名、端口、HTTPS 和非法地址，不访问示例站点。验证两款应用的 HTTP 明文提示、CSRF、首次密码更新、企业切换、账户和分类创建、项目预算、记账、打卡、身高和目标设置、CSV 导出及独立退出。采用 HTTPS 主站加回环入口的验收配置时，使用 `ICP_TEST_URL=http://127.0.0.1:3191 ICP_TEST_SECURE_URL=http://127.0.0.1:3190 python3 tests/mobile_native.py` 额外验证客户端拒绝通过 HTTP 使用 Secure Cookie。

两个 H5 生产资源验证服务分别运行以下前两条命令，另开终端运行第三条。三个终端使用同一 `ICP_TEST_URL`。

```sh
ICP_TEST_URL=http://127.0.0.1:3190 python3 tests/mobile_serve.py ledger
ICP_TEST_URL=http://127.0.0.1:3190 python3 tests/mobile_serve.py weight
ICP_TEST_URL=http://127.0.0.1:3190 python3 tests/mobile_browser.py
```

覆盖两种手机宽度、中英切换、错误密码、权限撤回与恢复、企业余额、个人记录隔离及斤和公斤转换。上述测试不替代设备端安装、软键盘、横竖屏、文件选择器及进程重启验收。
