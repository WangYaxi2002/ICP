# ICP 安卓应用

灵账和体重打卡可以并排安装。两款应用从同一个 uni-app Vue 3 项目分别构建，有各自的桌面入口，复用登录组件和已有的 ICP 服务。无需新增数据库、移动端账号或 Docker 服务。

| 应用 | 安装文件 | 包名 | 数据范围 |
| --- | --- | --- | --- |
| 灵账 | `icp-ledger.apk` | `io.icp.ledger` | 当前企业的共享账本，支持只读或读写 |
| 体重打卡 | `icp-weight.apk` | `io.icp.weight` | 当前 ICP 账号的个人记录，跨企业切换仍为本人记录 |

## 安装和连接

1. 登录 ICP 网页端，在已授权企业的「文件下载」中下载对应安装包。使用 Android 8.0 或更新的系统，建议更新 Android System WebView 至最新版本，最低按 Chromium 90 适配。
2. 分别打开两款应用，在首屏输入同一个 ICP 服务地址，例如 `https://icp.example.com`。示例域名请替换为实际站点。应用检查 `/api/v1/health` 后显示登录页。无需填写网页路由、企业 ID 或管理员凭据。
3. 使用已有 ICP 账号分别登录。管理员分配临时密码时，先在一款应用内完成首次改密，再用新密码登录另一款。各端会话独立，注销互不影响。右上角头像可切换语言、企业或退出。退出后点击登录页左上角服务器名称即可更换地址。
4. 如果提示暂无权限，平台管理员先检查应用目录和企业授权，企业管理员再为成员授予体重打卡使用权、灵账查看或记账权限。灵账的记账权限需同时有查看权限。多个企业分别授权。

灵账首次使用时，在「资料」中新建资金账户并填写期初余额。可按项目、账户和分类管理收支，查看预算、流水、趋势及项目统计。体重打卡支持公斤、斤、历史补录、编辑、删除、趋势、目标和 BMI。两款应用都可以导出 CSV，导出的文件包含个人或企业数据，请选择可信存储位置。

### 手机连接地址

- 正式部署使用手机信任证书的 HTTPS 域名，ICP 设置 `ICP_COOKIE_SECURE=true`。请直接填写最终站点地址，客户端不跟随重定向。手机浏览器打开站点的 `/api/v1/health` 应直接显示 `{"status":"UP"}`。跳到 ChatGPT 登录的预览地址无法用于移动端登录。
- 仅限可信局域网调试时，手机与已启动 ICP 的电脑连接相同 Wi-Fi，使用电脑的内网 IP 和 Compose 的主站端口，例如 `http://192.168.1.20:3000`。默认 HTTP 部署使用 `ICP_COOKIE_SECURE=false`。客户端只接受私有 IPv4 或回环地址上的 HTTP。HTTP 明文传输账号和业务数据，勿用于生产，也不要关闭线上 HTTPS 的安全 Cookie。
- 若电脑仅有本机转发地址，手机直接打开 `127.0.0.1` 会连接手机自己。可在可信电脑使用 Android Platform Tools 和 USB 调试。假设电脑上能直接通过 `http://127.0.0.1:61319/api/v1/health` 访问 ICP 本机专用入口，连接并授权手机后执行以下命令，电脑端的 61319 请按实际转发端口替换。

```sh
adb reverse tcp:3100 tcp:61319
```

此时两款应用均填写 `http://127.0.0.1:3100`，使用期间保持 USB 和原有转发连接。结束调试后运行 `adb reverse --remove tcp:3100` 并关闭 USB 调试。不要向公网暴露本机专用入口。关于本机专用入口参见[平台运行说明](../README.md#登录和本机转发)。

## 构建与开发

移动项目使用 uni-app CLI 和 Vue 3。Vite 在编译时选择 `ledger/Home.vue` 或 `weight/Home.vue`，两次构建分别包含各自的业务页面和插画。错误提示复用仓库内 `web/src` 的语言包，构建时请保留完整仓库结构。

APK 将编译后的 uni-app H5 资源随安装包发布，使用自建 Android WebView 容器，仅载入本地资源。账号校验和读写数据需要在线访问现有 Spring Boot 接口。此构建流程不依赖 HBuilderX、DCloud 云打包、App-Plus 插件或远端网页。应用仅申请联网权限。Java 客户端限制 API 路径并处理 Cookie 和 CSRF，会话通过 Android Keystore 加密，按应用和站点隔离。应用不保存密码。导出调用 Android 系统文件选择器。

### 生成 APK

使用 Linux 或 macOS 的 Bash，Node.js 22 或 24、npm、JDK 17 或 21、Python 3、zip、Android SDK Platform 35、Build Tools 35.0.0。设置 `JAVA_HOME` 和 `ANDROID_HOME`，将 `sdkmanager` 加入 PATH 后在仓库根目录执行。

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0"
cd mobile
npm ci
npm run android
```

产物为 `mobile/dist/icp-ledger.apk` 和 `mobile/dist/icp-weight.apk`。脚本执行类型检查、两次 uni-app 编译、Android 资源打包、DEX 编译、对齐和验签。单独构建可用 `npm run android:ledger` 或 `npm run android:weight`。

未配置签名时，每个 APK 使用一次性测试密钥。要持续覆盖升级，请在首次正式发布前配置固定的私有签名，在构建环境中提供以下变量。

- `ICP_ANDROID_KEYSTORE` 为密钥库文件路径。
- `ICP_ANDROID_KEY_ALIAS` 为密钥别名。
- `ICP_ANDROID_STORE_PASS` 为密钥库密码，`ICP_ANDROID_KEY_PASS` 默认为同一密码。

将签名文件与密码保存在仓库外的安全位置。发布更新时还需递增 `android/AndroidManifest.xml` 中的版本号。签名不一致时 Android 会拒绝覆盖安装，卸载测试包再安装将清除手机端登录状态和地址，已提交到 ICP 的业务数据仍在服务器上。

### 正式签名与私有发布

在构建机上为发布准备私有目录。把加密的 `icp-release.p12` 和只含一行密码的 `icp-release-password.txt` 放在其中。PKCS#12 密钥库中两个私钥的别名分别为 `icp-ledger` 和 `icp-weight`，私钥密码与库密码一致。限制目录权限为 0700、两个文件为 0600。长期备份请将密钥库和密码分开保管，更新应用时沿用各自的私钥。

安装上文的依赖后，在 `mobile` 目录执行下面的命令。默认签名目录为仓库同级的 `.icp-signing`，也可通过 `ICP_ANDROID_SIGNING_DIR` 指定其他绝对路径。

```sh
npm run android:release
```

该命令要求提供固定密钥，分别构建、签名、验签，通过后将两个安装包从 `mobile/dist/` 复制到仓库的 `private/apks/`，逐个原子替换。普通 `npm run android` 只生成构建产物，不更新下载目录。安装包、密钥库和密码文件都不提交到 Git。

Compose 将 `private/apks/` 只读挂载到 API 容器。首次启用时更新 API 和网页服务，此后单独替换 APK 无需重启。构建机与部署机分开时，只把两个 APK 安全传到部署机的同一目录，确保容器用户可读取指定文件。不要将密钥或密码复制到部署目录。未部署的文件不会出现在列表中。[企业授权步骤](../README.md#文件下载)

### 浏览器调试

在 `mobile` 下两个终端分别执行，可按需将 `ICP_DEV_API` 改为本机专用入口。

```sh
ICP_DEV_API=http://127.0.0.1:3000 npm run dev:ledger
ICP_DEV_API=http://127.0.0.1:3000 npm run dev:weight
```

浏览器地址分别为 `http://127.0.0.1:5181` 和 `http://127.0.0.1:5182`。开发模式使用同源代理和浏览器 Cookie，跳过安卓专属的服务器设置页。两端口在同一浏览器配置下共享同域 Cookie，测试独立登录请使用独立浏览器上下文。自动化验证参见[验收脚本](../tests/README.md#安卓移动端)。
