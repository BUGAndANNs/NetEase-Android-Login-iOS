# 网易iOS登录 · NetEase Android Login iOS

> 本项目移植并持续同步上游 [`Naptila/netease-ios`](https://github.com/Naptila/netease-ios)，欢迎去上游作者的项目点点 **Fork** 和 **Star** 支持一下：<https://github.com/Naptila/netease-ios>

在 Android 上用同一个网易账号登录官服游戏里的 iOS 角色。一个 APK 里装了三样东西，互相独立，用哪个就开哪个：

| 功能 | 做什么 | 需要 root / Xposed |
| --- | --- | --- |
| iOS 登录（普通 App） | 借游戏自带的网页桥写入 iOS 会话种子，让同一账号重登落到 iOS 角色 | 否 |
| 渠道服 / 本地代理（普通 App） | 本机回环代理 + 9 家渠道登录，支持官服跨端和渠道服免扫码 | 否 |
| Xposed 模块 | 把游戏伪装成 MuMu 模拟器，让官服 SDK 放出平台选择（Android / iOS / 鸿蒙 / PC） | 是 |

### 界面预览

| iOS 登录 | 渠道服 / 本地代理 | 模块 / 版本 |
| :---: | :---: | :---: |
| ![iOS 登录主界面](docs/screenshots/01-home.png) | ![渠道服卡片](docs/screenshots/02-channel.png) | ![适配范围与运行模式](docs/screenshots/03-scope.png) |
| 选游戏，一键准备 iOS 会话 | 9 家渠道扫码、网页或短信登录，多账号切换 | 运行模式、适配范围和更新检查 |

> 仅适配本人合法持有的账号，不修改游戏包体，不拦截账号密码和登录凭据。详见文末免责声明。
>
> 交流 QQ 群：**930369930**
>
> <sub>☕ 如果这个项目帮到了你，可以[请作者喝杯咖啡](docs/support.md)。</sub>

---

## 目录

- [功能](#功能)
- [一、iOS 登录](#一ios-登录)
- [二、渠道服 / 本地代理](#二渠道服--本地代理)
- [三、Xposed 模块](#三xposed-模块)
- [四、应用过滤与注入范围](#四应用过滤与注入范围)
- [五、双入口架构](#五双入口架构)
- [六、兼容性](#六兼容性)
- [七、安装与使用](#七安装与使用)
- [八、构建](#八构建)
- [九、项目结构](#九项目结构)
- [十、技术细节](#十技术细节)
- [十一、已知限制](#十一已知限制)
- [致谢与许可](#致谢与许可)

---

## 功能

### iOS 登录（App 侧）

- 不写死游戏列表，从本机已安装应用里选；游戏代号（`ma75`、`g37` 等）运行时从 `gameContextInfo` 读取。
- 在游戏里正常登录后回 App 点一次准备，依次完成读账号、写种子、加载会话。
- 种子可写入标准缓存（`<包名>.widget_file_provider`）或 SAF 共享目录（`Android/media/<包名>`，给阴阳师这类没有缓存 Provider 的游戏）。
- 网页桥 Activity 自动探测：默认的 `gmbridge5` 不存在时，在包内找可用的 `*GMWebviewActivity`。
- 不改包、不抓包、不需要证书，只走游戏自己的导出组件和 `127.0.0.1` 回环。

### 渠道服 / 本地代理（App 侧）

- 官服跨端：本地回环代理把目标游戏的请求转发到 `service.mkey.163.com`，按所选模式改写登录响应里的平台字段（安卓 `1` / iOS `2`）。「记住账号」开启时保留官服账号。
- 9 家渠道：B 站、华为、荣耀、OPPO、vivo、九游、4399、应用宝（微信 / QQ）。扫码、内置网页或短信验证码登录后，游戏内扫码由代理注入渠道凭据，不用真扫。
- 多账号：同一「游戏 × 渠道」可以保存多个账号，随时切换，也可以单个删除。
- 渠道目录：内置 49 款游戏，支持自有仓库静默同步（配置记录在 `assets/channel_catalog.json`）。
- 悬浮窗（可选）：代理运行时在屏幕边缘挂一个胶囊，展开后可切官服 / 渠道服、选当前渠道的账号、打开主界面或停代理。
- 自动停代理：回到 App 时发现游戏进程已退出，就把本地代理停掉并复位状态。
- 日志：界面日志面板和单文件日志 `Download/网易iOS登录/网易iOS登录.log`，每次启动覆盖；未捕获异常单独写 `崩溃日志_yyyy_MM_dd_HH_mm_ss.log` 到同目录。

---

## 一、iOS 登录

### 原理

网易 MPay / UniSDK 用一份「会话种子」告诉 SDK 当前客户端是什么平台，种子里的 `pc_ext_info.src_client_type` 就是平台标识（`2` 为 iOS）。这个机制原本是给同账号多端互踢恢复用的，所以不需要 root 或改包，只要把文件写进游戏的缓存目录，再让游戏自己加载。

```
App 在 127.0.0.1 起一个一次性 HTTP 服务（随机端口 + 24 字节 nonce 路径）
        │
        ├─ 拉起目标游戏的 GMWebviewActivity（extra: GM_WEBVIEW_URL）
        │      └─ 游戏用自己的导出网页容器打开这个地址
        │
        ├─ 页面 JS 调 gameContextInfo，拿到当前登录账号 UID 与 game_id
        │
        ├─ App 生成种子：token 默认 ""、need_mask=true、src_client_type=2
        │      写入 <包名>.widget_file_provider 缓存，或 SAF 的 Android/media/<包名>
        │
        └─ 回包给页面，JS 调 execute_extend_func → loadMpaySession(path)
               → SDK 吃掉种子，同一账号重登即按 iOS 客户端处理
```

安全边界：

- 只监听 `127.0.0.1`，端口随机，路径带一次性 24 字节 nonce。
- 校验 `Host` 和 `Origin`，不匹配直接 403。
- 45 秒没走完自动销毁，完成后立即关服务，种子文件定时清理。
- 种子 `token` 默认空串（对齐上游 v1.3.1）。光遇、第五人格等游戏的 `LoginStore` 判 `!= null`，空串会在本地被 `TextUtils.isEmpty` 拦下，不会把假凭证发给服务端，也就不会触发 `1311 (LOGOUT_DEVICE)` 清库。遇到准备后重登仍是安卓号的游戏（如新版阴阳师 `2.8.94+`，`LoginStore` 判非空），在 App 里单独给它打开「非空占位凭证」，写入占位符 `"0"`。占位符不是真实凭据，全程不碰密码、验证码和真实 token。

### 种子内容

```json
{"user":{"id":"<UID>","token":"","need_mask":true,"login_type":1,
         "login_channel":"netease",
         "pc_ext_info":{"src_client_type":2,"is_from_ticket_login":true}}}
```

`pc_ext_info` 默认只带 `src_client_type=2` 和 `is_from_ticket_login=true`，不带 `is_remember`（对齐上游 v1.3.3）。新版 MPay 服务端默认 `web_token_persist=false`，带 `is_remember` 的记录会在「切换账号」列表里被筛掉，导致每次切号都要重登。只有决战平安京这类不认 `is_from_ticket_login` 的旧版 MPay 游戏，才需要打开「旧版组件记住标记」写入 `is_remember=true`。

`token` 默认空串，只有给该游戏打开「非空占位凭证」后才变成 `"0"`。两个开关都按游戏包名分别记忆。

### 使用步骤

1. 打开目标游戏，用要切的网易账号正常登录，停在主界面。
2. 回到本 App 选这个游戏（选择器里的「只显示网易应用」默认关闭，会记住上次选择）。
3. 一般游戏用「标准缓存」；阴阳师这类没有缓存 Provider 的选「共享目录方式（SAF）」，授权一次 `Android/media`。
4. 两个兼容开关默认都关。只有准备后重登还是安卓号才开「非空占位凭证」，只有决战平安京这类旧游戏才开「旧版组件记住标记」。
5. 点「一键准备 iOS 登录」。
6. 回游戏点「切换账号」，用同一个账号重新登录，进的就是 iOS 角色。

![游戏内三端选择](docs/screenshots/04-platform.png)

*《光·遇》里的三端选择弹窗。截图中的游戏画面与标识归版权方所有。*

> 防卡死：如果准备前已经打开了「切换账号」弹窗，返回后不要直接点旧列表里的条目（旧会话已失效，会一直转圈或报 `1311`）。点右上角 × 关掉，重新打开列表。

### 常见问题

**切到别的账号后，原来那个 iOS 号又变安卓了？**
不用重开 App，直接在游戏里点「切换账号」，把那个账号再登录一次。

**怎么彻底变回安卓角色？**
在游戏「切换账号」列表里删掉该账号记录，重新输入账号正常登录。

**提示「SDK 已读取文件，但未接受账号准备格式」？**
这条游戏还没适配种子格式（`sdk_invalid_session`），得单独验证。

**切换账号列表里找不到刚准备的记录？**
多半是带了 `is_remember` 被服务端筛掉。确认「旧版组件记住标记」是关的。

**提示「助手在后台被系统冻结」？**
桥接页等写种子时对回环请求有 4 秒超时。被省电策略冻结或杀了后台就会报这个：关掉省电模式，或在系统设置里把本助手设为「无限制 / 允许后台运行」，再回助手重试。

---

## 二、渠道服 / 本地代理

本地代理内核移植自上游 `Naptila/netease-ios`（渠道配置数据已对齐 v2.1.0），界面换成了纯平台 View。不需要 root 或 Xposed，普通 App 就能用。

### 原理

```text
目标游戏（冷启）
  └─ UniDeepLinkActivity 深链附加 CHANNEL_MAIN_HOST=http://127.0.0.1:18439 / ENABLE_IP_V6=0
        └─ 本地前台服务 MpayProxyService（127.0.0.1:18439）
              ├─ /config、/login_methods 改写：常驻扫码入口 + iOS 官服平台兼容
              ├─ 登录/扫码兑换响应改写：pc_ext_info.src_client_type = 1(安卓) / 2(iOS)
              ├─ 「记住账号」开启时写 is_from_ticket_login=true，否则移除
              ├─ 渠道已登录时拦截 create_login / image / query / exchange_token → 免扫码注入渠道凭据
              └─ 其余请求原样转发 https://service.mkey.163.com
```

- 只监听 `127.0.0.1`，默认端口 `18439`（`MpayProxyService.DEFAULT_PORT`），有 `/health` 探针。
- 冷启动时用游戏自带的 `UniDeepLinkActivity` 附加 `CHANNEL_MAIN_HOST` 指向本机代理，不改包也不动系统网络。
- 运行中切目标或改「记住账号」立即生效。

### 模式与「记住账号」

| 模式 | 行为 |
| --- | --- |
| 安卓官服 | 按安卓客户端转发，响应 `pc_ext_info.src_client_type=1` |
| iOS 官服 | 按 iOS 客户端转发，`src_client_type=2`，并启用旧版 MPay 的 `ad_platform_list` / `force_use_platform=2` 兼容 |
| 第三方渠道 | 用渠道账号登录，游戏扫码兑换时自动注入渠道官服会话 |

- **记住账号**（默认关，键 `proxy_qr_persist`，只在官服模式显示）：开启后扫码兑换时写入 `pc_ext_info.is_from_ticket_login=true` 保留官服账号，关闭则移除。`is_remember` 始终为 `false`（对齐上游 v2.0.2）。
- `/config` 改写（`MpayProxyServer.patchConfig`）：`expire_time=0`、`qrcode_login_allow_third_party_channel=true`；`modules["login.qrcode"]` 和 `modules.login.qrcode` 打开 `enabled / allow_mobile / allow_third_party_channel / allow_scan_mobile_qrcode`，清掉 `only_allow_ios_scan`，节点不存在时自动建。
- `/login_methods` 改写：把 `type=17` 的扫码入口置顶并加 `hot`。
- 旧版 MPay 兼容（v2.0.3 起）：iOS 官服模式下把 `Build.ID`、`ro.build.id`、`unknown` 对应的 `ad_platform_list` 写成 `MuMu`，并设置 `modules.login.force_use_platform=2`，防止旧版 MPay（5.6.0、阴阳师：百闻牌等）丢掉 `src_client_type` 后落回安卓。

### 支持的渠道

| 渠道 | 登录方式 | 说明 |
| --- | --- | --- |
| 华为 | App 扫码 / 本机网页 | 扫码轮询；有 `qrWebUrl` 时打开内置网页轮询 |
| 荣耀 | App 扫码 / 本机网页 | 同上 |
| 哔哩哔哩 | App 扫码 | 二维码图片轮询 |
| 应用宝（微信） | 微信扫码 | 二维码图片轮询 |
| OPPO | 内置网页 | `HeytapNativeApi` JS Bridge 模拟设备和安全校验 |
| vivo | 内置网页 | 读回调 Cookie，支持多小号切换 |
| 九游 / UC | 手机号短信验证码 | 区号 + 手机号 + 验证码，多子账号时弹出选择 |
| 4399 | 内置网页回调 | 捕获 callback URL + Cookie 换凭据 |
| 应用宝（QQ） | 内置网页 QQ 授权 | 拦截 `tauth.qq.com` 回调 / 隐式 token |

- 渠道卡片三列网格：第一次点只选中，再点一次进登录；已登录的可以切换为当前启用。
- 已登录渠道的详情条：标题栏右侧是「启用」（未启用时）和「＋ 添加」；账号区是一张默认收起的卡片，摘要行显示当前账号、总数和箭头，展开后每行只有勾选、昵称和垃圾桶（当前账号按渠道色淡染加粗）。重名账号会追加 uid 末 4 位尾标。vivo / OPPO 多小号还能横向切。
- 账号按「游戏 × 渠道」存（`ChannelStore`），`cred_list_<gameKey>_<channelId>` 加 `cred_active_<gameKey>_<channelId>`，兼容旧单槽数据；续期或切小号只更新原条目，新账号追加。
- 扫码弹窗（对齐上游 `ChannelAuthDialogs`）：二维码、状态胶囊、刷新 / 关闭，带「本机网页直接登录」入口。UC 短信弹窗：区号、手机号、验证码、60 秒倒计时和登录按钮。
- 内置网页登录页（`ChannelWebLoginActivity`）：按渠道品牌色渐变头部、渠道徽标、状态副标题、胶囊关闭按钮；OPPO 安全校验弹层也用同款头部。
- 渠道目录：内置 `assets/channel_catalog.json` 49 款游戏（上游 v2.1.0 数据，去掉了强制更新、镜像、版本号等字段，`config_version` 为 4）。`ChannelStore` 里的自定义配置可以覆盖目录。

### 使用步骤

1. 顶部切到「渠道服 / 代理」。
2. 选游戏，再选「安卓官服」「iOS 官服」或某个渠道（未登录的渠道第一次点只选中，再点进入授权）。
3. 需要的话打开「记住账号」（只在官服模式显示）。
4. 点「先强停游戏」结束游戏进程，再点「启动代理并冷启游戏」。
5. 游戏到登录页点「扫码登录」；已启用的渠道如果已登录，会自动注入凭据，不用真扫。
6. 换号或换渠道：回 App 切模式或渠道；运行中点「停止」结束代理。

---

## 三、Xposed 模块

模块只干一件事：让游戏以为自己在 MuMu 模拟器里跑。MuMu 渠道的官服 SDK 会放出平台选择和扫码入口，才有机会选 iOS / 鸿蒙 / PC。

注入前先看环境：有面具（真机和模拟器一个口径）走「面具直连」，所有网易游戏都注入；没面具走「框架限定」，只认四款游戏。具体判定见[第六节](#六兼容性)和[第四节](#四应用过滤与注入范围)。

### 1. 渠道伪装

默认渠道是 `netease.mumu2_free_dev`。不同游戏、不同 SDK 版本走不同的出口，下面四个都挂上：

| 出口 | 方法 |
| --- | --- |
| 反射查找层 | `SdkNetease.getCustomCpsChannel(Object[])` |
| APK 签名层 | `ApkChanneling.getChannel(File)` |
| 模块层 | `AppChannel.getChannel(Context)` / `getAppChannel(...)` |
| 设备信息层 | `DeviceUtils.appChannel` 静态字段 |

做法不是逐个 hook 返回值，而是在反射查找阶段返回模块里的代理方法（命中 `getDeclaredMethod` / `getMethod` 就替换）。这样游戏就算改了方法名或换了类，只要还走反射查找就仍然生效。

### 2. 设备标识

```java
SystemProperties.get("ro.build.id", def) → "V417IR"   // MuMu 的 build id
```

`V417IR` 之外 `W528JS` 也能用，模块固定用前者。

### 3. 平台策略

| 游戏 | 默认策略（「上游方案」关） | 说明 |
| --- | --- | --- |
| 光·遇 `com.netease.sky` | 三端自选 | 改三端字段；不碰 `getPlatform` |
| 第五人格 `com.netease.dwrg` | 固定 PC | `getPlatform() → pc`，不装三端字段 |
| 猫和老鼠 `com.netease.tom` | 固定 iOS | `getPlatform() → ios`，不装三端字段 |
| 明日之后 `com.netease.mrzh`（仅官方包） | 固定 iOS | `getPlatform() → ios`，不装三端字段 |

开启「上游方案(理论全适配)」后，切到与 `Naptila/netease-mumu` 一致的三 Hook：渠道按包名分流（光遇、猫和老鼠、其他 → `netease.mumu2_free_dev`；第五人格、明日之后 → `netease.wyzymnqsd_cps_dev`；阴阳师 → `netease.mumumnqmacos_cps_dev`），游戏内切号可能重新弹出三端选择。

光遇为什么不能强制平台：`SdkNetease.getPlatform()` 返回的就是玩家选的那一端，改掉它等于跳过选择界面直接进游戏。所以光遇只伪装渠道，三端让 SDK 自己弹。

三端字段只对光遇这类自选游戏改写：

```java
JSONObject.optBoolean("select_platform")  → true
JSONObject.optJSONArray("select_platforms") → [1, 2, 8]   // 1=Android 2=iOS 8=模拟器
```

第五人格固定 PC 时不装这两处，否则平台已经是 `pc`，响应却说可选三端，切号时会弹选择框。`select_platforms` 在登录响应和 mpay 请求（`com.netease.mpay.server.request.k`）里都会出现，谁先被调用就改谁。

### 4. 容器适配

Dual Space、元萝卜这类虚拟空间里，游戏不是独立进程，而是跑在宿主进程里、由沙盒自己的 ClassLoader 加载。三个坑和对应处理：

| 问题 | 处理 |
| --- | --- |
| hook 到的是宿主的同名类 | 按 Class 对象身份去重（`IdentityHashMap`），不看类名 |
| 注入太早，真实 dex 还没解密 | `ClassWatcher` 从 250ms 起轮询 `findLoadedClass`，最长 6 分钟，支持多 ClassLoader |
| 容器里 `Application.onCreate` 不回调 | 就绪点改到 `Instrumentation.newActivity`，另加 1 秒轮询 |

### 5. 日志与诊断

容器里 `/sdcard` 写入会被重定向进沙盒，外面看不到，所以不写 `wy_diag.txt` 之类的诊断文件，结论全走日志：

```bash
adb logcat -s WYLoginIOS
```

LSPosed 日志页里也可以过滤 `WYLoginIOS`。会打出模块版本、注入链路、各 Hook 的挂载结果和首次命中；每次进程启动随机在一条日志里带上作者信息。模块生效时游戏里会弹一次提示（`模块已生效` + 作者 + 本次实际走的方案），每个进程只弹一次。

`xposed/HookFlags.java` 里有 5 个编译期开关，排查问题时可以逐段关掉定位：

```java
DISABLE_ALL_HOOKS      // 全关，只留日志
DISABLE_SYSTEM_HOOK    // 关设备标识
DISABLE_JSON_HOOK      // 关三端开关
DISABLE_REFLECT_HOOK   // 关反射代理
FORCE_PLATFORM         // 强制平台
```

---

## 四、应用过滤与注入范围

App 侧和 Xposed 侧的过滤规则是故意不同的。

### App 侧（游戏选择器）

枚举本机所有带启动图标的应用，不只网易游戏。选择器（`AppPickerDialog`）里的「只显示网易应用」默认关，状态记在 `app_picker/only_netease`；规则是包名等于 `com.netease` 或以 `com.netease.` 开头。开启后只列网易应用，关闭时显示全部，可按名称或包名搜索。

不限死网易前缀，是因为有些渠道包、测试包的包名不一定符合这个前缀。iOS 登录本身不需要针对游戏改代码，能不能用只看两个条件：客户端是网易官服，并且导出了 `com.netease.unisdk.gmbridge5.activity.GMWebviewActivity`。所以这里不做白名单，用不了会报具体错误（`sdk_read_failed` / `bridge_missing` / `sdk_rejected`）。

### Xposed 侧

`core/GameProfile` 是框架模式下的硬白名单，目前四款：

```java
SKY  = new GameProfile("com.netease.sky",  "光·遇",   true, true);
IDV  = new GameProfile("com.netease.dwrg", "第五人格", true, true);
TOM  = new GameProfile("com.netease.tom",  "猫和老鼠", true, true);
MRZH = new GameProfile("com.netease.mrzh", "明日之后", true, true);
```

`XposedEntry.looksLikeTarget()` 按三层判断：

1. 包名或进程名精确等于上面四款（明日之后只认官方包）。
2. 容器宿主前缀：`com.xunijun.app`（Dual Space）、`top.bienvenido.`（元萝卜）、`com.katana` 等。这一支不管有没有面具，永远走限定模式。
3. 有面具时放行 `com.netease.` / `com.godlike.` 前缀，并排除非游戏类网易应用（云音乐、新闻、邮箱、严选、蜗牛读书、UU 远程、网易大神、将军令、云信、epay）。

框架下严格的原因是容器里一个 hook 崩了会带崩整个空间；面具下是 LSPosed 一进程一注入，`packageName` 就是游戏自己的包名，注错了最多没效果，不会波及其它应用。

### 「全量放行」不等于「每款都适配」

注入的内容分两层：

| 层 | 内容 | 范围 |
| --- | --- | --- |
| 通用层 | `ro.build.id = V417IR` + 渠道反射代理 | 所有网易游戏 |
| 逐游戏层 | `select_platform` / `select_platforms` 字段、`PlatformHook` 的平台值 | 光遇、第五人格、猫和老鼠、明日之后 |

通用层不改游戏内部字段，只把运行环境改成 MuMu，让游戏自己判断渠道。`Naptila/netease-mumu` 做的就是这一层。

逐游戏层改的是游戏内部业务字段，字段名、取值、所在类每款游戏都不一样。对不上时类找不到就跳过，字段不存在就静默失败，不会崩也不误改。

所以「框架限定四款」不是模块只能跑四款，而是只有这四款的注入实测确认过；免 ROOT 容器里 guest 进程冒充不了 MuMu，有些容器引擎在 Android 16/17 上还整体失效，这才是容器必须走限定的原因。

---

## 五、双入口架构

一个 APK 同时是普通 App 和 Xposed 模块，靠三样东西：

1. `assets/xposed_init`，内容只有一行 `cn.ratwl.androidloginios.xposed.XposedEntry`。
2. `AndroidManifest.xml` 里的 `xposedmodule` meta-data，声明模块身份、描述、最低 API 和作用域。
3. 入口类实现 `IXposedHookLoadPackage`，但只有通过门禁的进程才会继续走。

两条路径运行环境完全不同：

```
点桌面图标 → MainActivity（普通 App 进程，包名 cn.ratwl.androidloginios）
               ├─ bridge/ 本地回环 + 种子写入（iOS 登录）
               └─ channel/ + proxy/ 渠道登录 + 本地 MPay 代理（渠道服）

游戏启动    → 框架加载模块 dex → XposedEntry.handleLoadPackage
               └─ 门禁通过 → xposed/ 渠道与平台 hook
```

两边互不干扰：`bridge/`、`channel/`、`proxy/` 只在模块自己的进程里跑，代理只监听 `127.0.0.1`，由游戏通过深链冷启连进来；`xposed/` 只在通过门禁的游戏进程里执行，每个 hook 体都包在 `HookGuard.safe()` 里，单个出口失败不影响其他出口，也不会把游戏带崩。

---

## 六、兼容性

| 环境 | iOS 登录 | Xposed 模块 | 运行模式 | 备注 |
| --- | :-: | :-: | --- | --- |
| 真机 + 面具 + LSPosed | 可用 | 可用 | 面具直连 | 所有网易游戏都注入；三端字段只对验证过的游戏生效 |
| 模拟器 + 面具 + LSPosed | 可用 | 可用 | 面具直连 | 模拟器跑的还是安卓版游戏，冒充 MuMu 一样有用 |
| LSPatch 内嵌 | 可用 | 可用 | 框架限定 | 无 root，只认四款 |
| 真机，无 root，无框架 | 可用 | 不可用 | — | App 侧照常，包括渠道服 / 本地代理 |
| Dual Space 1.94（推荐） | 可用 | 可用 | 框架限定 | 实测：光遇出三端；猫和老鼠 iOS 登录可用 |
| 元萝卜 1.0.14 + Android 15 及以下 | 可用 | 未验证 | 框架限定 | 官方只声明支持到 Android 15 |
| 元萝卜 1.0.14 + Android 16/17 | 可用 | 不可用 | 框架限定 | 见下方说明 |
| 模拟器，无面具 | 可用 | 不可用 | 框架限定 | 没面具就没有注入通道 |

渠道服 / 本地代理不依赖面具或容器，Android 8.0+ 都能用。已在 Android 12 的 MuMu 上实测 OPPO 欢太、华为、B 站、九游的扫码 / 网页 / 短信流程以及代理改写。渠道接口由各厂商提供，可用性会随其策略变化。

### 已实测游戏（截至 v5.22 的记录）

| 游戏 | 包名 | 面具直连 | 免 ROOT 容器（iOS 登录桥） | 三端自选 |
| --- | --- | :-: | :-: | --- |
| 光·遇 | `com.netease.sky` | 可用 | 可用 | 自选三端 |
| 第五人格 | `com.netease.dwrg` | 可用 | 可用 | 固定 PC |
| 猫和老鼠 | `com.netease.tom` | 可用 | Dual Space 实测 | 固定 iOS（v9.1 起默认模式） |
| 明日之后 | `com.netease.mrzh`（仅官方包） | 待真机验证 | 待真机验证 | 固定 iOS（v9.2 起默认模式） |

猫和老鼠能过登录桥不是白名单的功劳：iOS 登录桥走的是 UniSDK 通用协议，`gameId` 从 `gameContextInfo` 读，GM 网页桥运行时探测（`gmbridge5` > `gmbridge4` > `*GMWebviewActivity`），不逐游戏写死。`GameProfile` 只管 MuMu 伪装的逐游戏层。

元萝卜在 Android 16/17 上不生效的原因在它自己：内置的 Pine 版引擎按旧符号 `art::hiddenapi::ShouldDenyAccessToMember` 解析，Android 16/17 的 ART 给这个函数加了 `Handle` 参数，签名对不上，引擎整个失效——模块日志照常打，但所有 hook 一次都不触发，连 `Application.onCreate` 都不进。同一个 APK 在 Dual Space 上正常，可以对照。

---

## 七、安装与使用

1. 安装 APK（既是 App 也是模块）。
2. 只用 iOS 登录：直接打开 App，按[第一节](#一ios-登录)操作，不需要框架。
3. 只用渠道服 / 本地代理：切到顶部「渠道服 / 代理」，按[第二节](#二渠道服--本地代理)操作，不需要框架。
4. 要用平台选择，按顺序挑一条路：

   | 优先级 | 环境 | 做法 |
   | --- | --- | --- |
   | 1 | 面具 + LSPosed | 启用模块 → 勾选要用的游戏（面具下其它网易游戏也认）→ 强停 → 重启 |
   | 2 | 免 ROOT · Dual Space | 模块和游戏都装进空间 → 长按游戏 →「管理插件」→ 启用本模块 → 作用域选「当前应用」 |
   | 3 | 免 ROOT · 元萝卜 | 同上，但只到 Android 15；16/17 上引擎不工作，不用试 |

5. 进游戏：光遇点账号图标切号，能看到 iOS / Android / 鸿蒙三端；第五人格直接以 PC 端登录。

「模块 / 版本」页会显示当前运行模式（真机/模拟器 + 有没有面具 + 全量还是限定），装完可以先看一眼。

![适配范围卡片](docs/screenshots/03-scope.png)

*模拟器 + 面具会被识别为「面具直连 · 全量」。下方列出适配游戏和本机版本（截图早于 v9.2，还没有明日之后）。*

模块开关存在模块自己的 SharedPreferences 里，改完要重启游戏进程才生效。

---

## 八、构建

| 项 | 版本 |
| --- | --- |
| JDK | 17+（本项目用 26 验证过） |
| Gradle Wrapper | 9.6.0 |
| AGP | 9.x |
| compileSdk / targetSdk | 36 |
| minSdk | 26（Android 8.0） |

```bash
./gradlew assembleDebug      # 调试包
./gradlew assembleRelease    # 发布包
```

签名按 `local.properties` → 环境变量 → debug 签名的顺序取。推荐第一种，`local.properties` 已在 `.gitignore` 里，口令不会进仓库：

```properties
release.storeFile=/absolute/path/to/your.keystore
release.storePassword=密钥库口令
release.keyAlias=别名
release.keyPassword=私钥口令
```

路径要用正斜杠。`java.util.Properties` 会把反斜杠当转义，`E:\a\b` 会变成 `E:ab`。查别名用 `keytool -list -v -keystore your.keystore`。

CI 里用环境变量：`RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`。

换签名后旧版本没法覆盖升级（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`），得先卸载，容器里的模块副本也要重装。v5.20 起正式包一直用同一张发布证书，之后可以正常覆盖升级。

不要打开 R8。容器会把模块 dex 加载进宿主 ClassLoader，混淆后的单字母类名（`HookConfig` 变成 `q` 之类）会和容器自己的类撞名，运行时直接 `NoSuchMethodError`。`minifyEnabled false` 是故意留的。

图标由 `tools/IconGen.java` 生成（JDK `java.awt`，无第三方依赖）：

```bash
javac -encoding UTF-8 -d . tools/IconGen.java
java -Djava.awt.headless=true -cp . IconGen app/src/main/res/drawable-xxxhdpi/ic_launcher_fg.png 116
```

---

## 九、项目结构

```text
app/src/main/
├── assets/
│   ├── channel_catalog.json               # 渠道目录（49 款游戏，config_version 4）
│   └── xposed_init                        # Xposed 入口声明
├── java/cn/ratwl/androidloginios/
│   ├── MainActivity / ModuleInfo          # 界面入口、版本与链接常量
│   ├── bridge/                            # iOS 登录
│   │   ├── MpayBridgeSession.java         # 回环服务、种子构造、状态机
│   │   ├── BridgeProtocol / GameSpec      # 协议常量与目标游戏规格
│   │   ├── GameTarget / InstalledApp      # 应用枚举、图标缓存、桥活动探测
│   │   ├── SeedStorage                    # 标准缓存 / SAF 双通道写入
│   │   ├── BridgePage / HttpRequest       # 桥接页与最小 HTTP 解析
│   │   └── BridgePrefs                    # 会话状态持久化
│   ├── channel/                           # 渠道服
│   │   ├── ChannelModels / ChannelSessionManager / ChannelStore
│   │   ├── GameChannelCatalog             # 内置与云端目录、配置解析、更新检查
│   │   ├── net/                           # ChannelHttp、JsonUtil、QrBitmapGenerator
│   │   ├── provider/                      # 9 家渠道 Provider
│   │   └── ui/ChannelWebLoginActivity     # 渠道内置网页登录（WebView + OPPO JS Bridge）
│   ├── proxy/                             # 本地 MPay 代理
│   │   ├── MpayProxyServer                # 127.0.0.1 回环代理与响应改写
│   │   ├── MpayProxyService               # 前台服务、通知、WakeLock
│   │   ├── ProxyModes                     # 模式与运行状态
│   │   ├── ProxyFloatingOverlay           # 代理悬浮胶囊
│   │   ├── ClassicPrepareOverlay          # 经典 iOS 准备的临时悬浮提示
│   │   ├── GameProcessProbe               # 回到 App 时检测游戏是否退出
│   │   ├── DeepLinkLauncher / AppManifestInspector
│   │   └── ProxyLog                       # 运行日志
│   ├── core/                              # 模块配置与适配白名单
│   │   ├── DeviceEnv                      # 真机/模拟器、面具检测
│   │   ├── GameProfile                    # 框架模式白名单
│   │   ├── ModuleConfig / HookConfig      # 开关与运行时配置
│   │   ├── FileLog                        # 运行日志与崩溃日志
│   │   └── CloneHosts / Xlog
│   ├── xposed/                            # 注入侧
│   │   ├── XposedEntry                    # 门禁 + 入口
│   │   ├── FrameworkCompatHook            # 默认极简链路（光遇三端、固定平台）
│   │   ├── ChannelHook / SystemHook / JsonHook   # 上游方案三 Hook
│   │   ├── ClassWatcher / AppLifecycle / PlatformHook
│   │   ├── Diag / HookLogger              # 日志与命中计数
│   │   ├── HookGuard / CrashGuard / BootGuard
│   │   └── HookFlags                      # 编译期诊断开关
│   └── ui/                                # 纯平台 View 界面
│       ├── MainActivity                   # 三 Tab 主界面
│       ├── ProxyFragment / ProxyActivity  # 代理与渠道服页面
│       ├── UcSmsLoginDialog               # 九游短信验证码弹窗
│       ├── AppPickerDialog                # 应用选择器
│       ├── Palette / UiKit / ToggleView   # 主题与自绘控件
│       └── ChannelWebLoginActivity 等
└── res/                                   # 图标、矢量品牌图标、页面资源
```

---

## 十、技术细节

### 界面为什么不用 AppCompat / Compose

模块会被塞进游戏进程，多带的库都会进宿主 ClassLoader，撞名风险随体积涨。所以界面全是平台 `View` 加自绘 `UiKit`。加入渠道目录、WebView 登录和本地代理后 APK 约 260KB（v8.0），没有 AndroidX / Material 依赖。

### 门禁为什么不直接判断 `startsWith("com.netease.")`

`com.netease.` 前缀下还有云音乐、新闻、邮箱、UU 远程这些应用。全注入会把它们的 `ro.build.id` 改掉、塞进渠道值，没意义还容易崩。所以分模式处理：框架模式（免 ROOT 容器，最容易互相带崩）用精确包名加容器前缀；面具模式一进程一注入，才放开 `com.netease.` / `com.godlike.`，同时显式排除非游戏类应用。

### 平台策略为什么不统一

渠道伪装是让 SDK 愿意放出选择，对所有游戏都一样；平台 hook 是替玩家做选择，必须按游戏改。光遇的 `getPlatform()` 直接对应登录界面上的选项，hook 它等于取消选择；第五人格则要确定地进 PC 端。

### 种子为什么有两条写入通道

`widget_file_provider` 是 UniSDK 给游戏开的缓存 Provider，不是每个游戏都带。没有的只能走 SAF，让用户授权 `Android/media/<包名>`，由 App 直接写文件。两条通道在 `SeedStorage` 里统一成同一个写入接口，失败分别返回 `storage_failed` / `directory_required`。

### 本地代理怎么改登录平台

官服 SDK 的客户端平台由登录会话里的 `pc_ext_info.src_client_type` 等字段决定。本地回环代理在游戏和 `service.mkey.163.com` 之间把响应里的 `src_client_type` 改成所选平台（`1` 安卓 / `2` iOS），并按「记住账号」开关写入或移除 `is_from_ticket_login`。旧版 MPay 还会参考 `ad_platform_list[ro.build.id]` 的 MuMu 兼容项，所以 iOS 官服模式下额外写入 `unknown` / 本机 `ro.build.id` 映射和 `force_use_platform=2`。

### 悬浮窗防冻结

`MpayProxyService` 在代理运行时按开关和 `SYSTEM_ALERT_WINDOW` 授权状态创建 `TYPE_APPLICATION_OVERLAY` 悬浮胶囊（`ProxyFloatingOverlay`）：折叠时显示当前模式，展开后能切 Android / iOS 官服和已登录渠道服、打开主界面或停代理。切换只替换 `ActiveProxyTarget.mode`，游戏、gameId 和「记住账号」都保留，并同步持久化、通知和界面状态。经典 iOS 准备窗口另用 `ClassicPrepareOverlay` 显示进度和取消按钮，完成就移除。悬浮窗是系统覆盖层，不修改游戏包体，也不拦账号密码。

### 渠道服免扫码

各渠道 Provider 完成登录（扫码轮询、内置网页回调或短信验证码）后，把渠道会话（uid、昵称、token、extraSauth 等）存进 `ChannelStore`。下次冷启游戏，本地代理在 `create_login`、`qrcode/image`、`qrcode/query`、`exchange_token` 处直接返回占位二维码，兑换阶段用渠道会话拼出官服用户 JSON（`login_channel` 对应渠道，`pc_ext_info` 填渠道字段），游戏就拿到了有效的渠道官服会话。

### 目录同步与更新检查

`GameChannelCatalog` 内置 `assets/channel_catalog.json`，启动时从自有仓库（GitHub Raw / API，失败走 gh-proxy / ghfast）按 `config_version` 拉取更高版本，缓存到 `files/channel_catalog_cloud.json`。上游更新先由维护者人工审核，剔除 `min_app_version`、`mirror_url` 等字段后再提交到本仓库，客户端不直接连上游。

应用更新检查（v7.7 起）：`checkAppUpdateDetailed` 依次请求本仓库最新 Release 的 GitHub API、`gh-proxy.com`、`ghfast.top`，任意一条成功即用；`tag_name` 高于当前版本时弹窗，草稿和预发布版本忽略。更新说明优先取 Release `body`（上限 6000 字），为空回退目录 `changelog`；`html_url` 不是 GitHub 地址时回退 `releases/latest`。检测失败不打扰用户，手动检查会提示网络异常并允许重试。请求带 `Accept-Encoding: gzip`、`Cache-Control: no-cache` 和 `User-Agent: netease-ios/<目录版本>`。

---

## 十一、已知限制

- iOS 登录桥只适用于网易官服账号；渠道服账号请走「渠道服 / 本地代理」。渠道接口由各厂商提供，随其策略可能变化。
- 游戏必须导出 `GMWebviewActivity`，没有就用不了 iOS 登录桥。
- 代理冷启依赖深链：游戏要导出 `UniDeepLinkActivity`（或能探测到的深链 Activity），「渠道服 / 代理」页会显示「深链已就绪 / 待配深链」。
- 注入范围随环境变：有面具时对所有网易游戏注入，但只有光遇、第五人格、猫和老鼠、明日之后做过适配；没面具时只认这四款。
- 面具分支的真实注入没有在真机上验过。作者只有一台无 root 的 Android 17 真机和一台 Android 12 x86 虚拟机（伪装成红米、带 su、Magisk Delta）。分流逻辑在虚拟机上核对过（被判成「模拟器 · 已检测到面具」，落到面具直连），但真机 / 模拟器加面具加 LSPosed 的实际注入还没硬件验证。第一次用可以先看 App 显示是不是「面具直连」，再看游戏内提示第三行是不是「面具直连 · 网易游戏全量」。
- 元萝卜在 Android 16/17 上不可用，原因在容器引擎，与模块无关。
- 种子格式要按游戏验证，报 `sdk_invalid_session` 就是还没适配。
- 渠道配置以目录为准，没配置的游戏不会出现在可登录渠道里（内置 49 款，支持自有仓库同步和自定义覆盖）。

---

## 致谢与许可

### 1. `Naptila/netease-ios`（代码移植）

`bridge/`、`channel/`、`proxy/` 都是 [`Naptila/netease-ios`](https://github.com/Naptila/netease-ios) 的 Java 移植：协议常量、种子结构、回环桥、状态机、渠道协议、本地代理改写、渠道目录和错误文案都来自它。已按上游 v2.1.0 对齐渠道配置格式与数据、v1.3.3 对齐 iOS 登录部分（按游戏控制非空占位 token、默认空串规避 1311 清库、`is_remember` 可选），v2.0.x 补齐本地代理、9 家渠道 Provider、旧版 MPay 兼容和扫码 / 短信弹窗。界面布局和品牌图标（`ic_brand_*`、`ic_qr_code`）也参考了上游。感谢原作者的开源工作。

### 2. `Naptila/netease-mumu`（思路与常量）

只借鉴了「伪装成 MuMu」这条思路和两个必须一致的常量：

- 渠道 `netease.mumu2_free_dev`
- `ro.build.id = V417IR`

这两个值就是 MuMu 上报的真实常量，任何冒充 MuMu 的实现都只能用这组字符串。模块这边按容器 / 面具两种场景重写，补了多 ClassLoader、Class 身份去重、异常隔离、懒加载补挂、诊断、平台策略和生命周期适配。上游 v1.0.2 起把老 JSON hook 作为 legacy fallback 调用，v1.0.3 新增的阴阳师渠道与按游戏分流已在本项目对齐。

### 3. 早期整理

「把 SDK 的多个取值出口拆成互不依赖的小 hook」「类没加载出来时怎么安全补挂」「哪些反射入口不能遍历方法表」这套组织方式来自作者早期的整理，代码在 `xposed/` 里按容器和面具两种场景重写过。作者主页：[https://github.com/BUGAndANNs](https://github.com/BUGAndANNs)。

### 4. 许可

上游 `netease-ios` 是 GPL-3.0，本项目作为衍生作品同样以 GPL-3.0 发布，见 [LICENSE](LICENSE)。分发修改版本时也要以 GPL-3.0 开源并保留原始版权声明。

---

## 免责声明

本项目仅供个人跨平台游玩**本人合法持有**的游戏账号及技术学习交流使用。不修改游戏客户端文件，不拦截或收集账号密码与登录凭据。使用前请自行确认符合对应游戏的用户服务协议；因使用本工具产生的一切后果由使用者承担。

本项目不是网易官方产品。文档和界面里的「网易」标识、游戏画面及三端选择截图仅用于说明兼容对象和功能效果，版权归相应权利人所有，截图已裁去账号 UID 等个人信息。
