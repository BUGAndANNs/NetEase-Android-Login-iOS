# 网易iOS登录 · NetEase Android Login iOS

> 本项目移植并持续同步上游 [`Naptila/netease-ios`](https://github.com/Naptila/netease-ios)，欢迎去上游作者的项目点点 **Fork** 和 **Star** 支持一下：<https://github.com/Naptila/netease-ios>

在 Android 设备上，用同一个网易账号登录网易官服游戏里的 **iOS 角色**。

项目是**一个 APK、三种能力**：

| 身份 | 作用 | 需要 root / XP 框架 |
| --- | --- | --- |
| **iOS 登录助手**（普通 App） | 借游戏自带的网页桥，写入一份"iOS 客户端"的 MPay 会话种子，让后续登录落到 iOS 角色 | 不需要 |
| **渠道服 / 本地代理**（v6.0 新增，普通 App） | 本机回环代理 + 9 家第三方渠道登录（B站/华为/荣耀/OPPO/vivo/九游/4399/应用宝微信·QQ），实现官服跨端与渠道服扫码秒登 | 不需要 |
| **Xposed 模块** | 把游戏伪装成 MuMu 模拟器，让官服 SDK 放出**平台选择**（Android / iOS / 鸿蒙 / PC） | 需要 |

三条路径互相独立：`iOS 登录` 走本地回环桥，`渠道服 / 本地代理` 走本机 MPay 代理 + 渠道登录，`模块` 走 Xposed 注入。你可以只用其中一个。

### 界面预览

| iOS 登录 | 渠道服 / 本地代理 | 模块 / 版本 |
| :---: | :---: | :---: |
| ![iOS 登录主界面](docs/screenshots/01-home.png) | ![9 家安卓渠道服卡片](docs/screenshots/02-channel.png) | ![适配范围与运行模式](docs/screenshots/03-scope.png) |
| 选好游戏 → 一键准备 iOS 会话 | 9 家渠道扫码 / 网页 / 短信登录，多账号可切换 | 运行模式、适配范围与更新检查 |

> **当前版本 0.9.5(82)（2026-12-19）**：在 v6.0 完整移植上游 [`Naptila/netease-ios`](https://github.com/Naptila/netease-ios) 的**本地 MPay 代理 + 多渠道登录**内核（Kotlin → Java，UI 沿用本项目纯平台 View 风格）基础上，已同步上游 **v2.0.4**（含「记住账号」开关、9 家渠道扫码/网页/短信登录、渠道目录 49 款游戏与云端静默更新、旧版 MPay iOS 官服直登修复、悬浮窗防冻结与游戏内快捷切换）。v7.4 起返回本工具会自动检测游戏已退出并停止代理；v7.5 新增渠道服**多账号模式**（每个渠道可保存并切换无限个账号），v7.6 优化账号列表配色与主题统一；v7.7 新增启动自动检测更新与「模块/版本」页手动检查更新；v7.8 检测更新增加 GitHub 反代多线路回退；v7.9 更新弹窗备用入口改为「跳转QQ群下载 / 跳转QQ频道下载」；v8.0 同步上游 v2.0.4，新增「悬浮窗防冻结」与游戏内快捷切换；v8.1 补齐经典 iOS 登录页的悬浮窗开关，与代理页共用设置，两种模式均可控制悬浮窗；v8.2 悬浮窗渠道服快捷切换支持多账号，点击已登录渠道（如 4399）会弹出账号列表，选择后切换生效账号并进入该渠道模式；v8.3 优化几十个账号时的列表显示，标题显示账号总数并常显滚动条；v8.4 完成屏幕与 DPI 适配：全面屏安全区（状态栏 / 底部导航栏 / 挖孔 / 输入法）、弹窗限宽限高并支持滚动、宽屏双栏与最大内容宽度、短横屏紧凑间距、悬浮窗账号列表竖屏 220dp / 横屏 128dp 限高；v8.5 修复冷启动残留的「已发送 · 待核对」状态，启动默认显示「渠道服 / 代理」页；v8.6 渠道详情条视觉对齐上游：标题栏右侧「启用 / ＋ 添加」紧凑按钮，账号区改为可展开卡片（摘要行显示当前账号 + 数量 + 箭头，默认收起，展开后仅显示勾选、昵称与垃圾桶图标，点击整行切换并自动收起），「＋ 登录新账号」改为「添加账号」并移到标题栏右侧；v8.7 记住上次停留的标签页（首次安装默认「渠道服 / 代理」），悬浮窗界面按上游 v2.0.5 美化：紧凑面板（最长 240dp）、渠道下方常驻「账号：昵称 N ▾」触发条与可展开账号列表（✓ 高亮当前账号、重名追加尾标、从顶部开始滚动），点击已登录渠道自动切到该渠道并展开列表、选完自动收起；v8.8 增加单文件运行日志：启动即覆盖写入、全过程异步记录、崩溃自动保存；v8.9 日志文件路径改为启动日志行直接显示在日志面板中，崩溃日志独立保存为按日期时间命名的 崩溃日志_yyyy_MM_dd_HH_mm_ss.log（含完整堆栈与崩溃前最近运行日志，重启不覆盖）；v9.0 日志与崩溃日志改存公共下载目录 `Download/网易iOS登录/`（文件管理器可直接打开），修复日志面板嵌在页面中无法上下拖动的问题；v9.1 非上游（默认）框架逻辑为猫和老鼠新增 `SdkNetease.getPlatform() → ios` 固定 iOS 适配，模块页开关标题改为「上游方案(理论全适配)」；v9.2 非上游（默认）框架逻辑为明日之后（官方包 `com.netease.mrzh`）新增同样的 `SdkNetease.getPlatform() → ios` 固定 iOS 适配，并加入适配范围白名单；v9.3 同步上游 v2.0.6，新增分游戏扫码参数配置（阴阳师 `g37` 单独使用 `cv=a5.21.0` 等参数，其他游戏不受影响）；v9.4 同步上游 v2.1.0 的 snake_case 渠道配置（新增字段兼容层），目录升级至 2.1.0 并新增《实况足球》渠道配置，新增受控热更新（启动时从本项目自有仓库静默同步渠道配置，失败回退内置，不含强制更新 / 镜像下载）；版本号显示规范为 `0.9.5(82)`（`版本名(versionCode)`）：测试期间版本名保持当前版本，只递增 `versionCode`；自测通过后正式发布时版本名升一位且 `versionCode` 再 +1。渠道登录协议为上游既有实现，是否可用取决于各厂商接口当前状态。完整版本变更见 [CHANGELOG.md](CHANGELOG.md)。

> 仅适配本人合法持有的账号，不修改游戏包体、不拦截账号密码与登录凭据。详见文末免责声明。
>
> 交流 QQ 群：**930369930**（兼容反馈、实测结果与问题求助欢迎进群交流）
>
> <sub>☕ 如果这个项目帮到了你，可以[请作者喝杯咖啡](docs/support.md)。</sub>

---

## 目录

- [界面预览](#界面预览)
- [功能总览](#功能总览)
- [演示视频](#演示视频)
- [一、iOS 登录（无需框架）](#一ios-登录无需框架)
- [二、渠道服 / 本地代理（无需框架）](#二渠道服--本地代理无需框架)
- [三、Xposed 模块](#三xposed-模块)
- [四、网易应用过滤与目标选择](#四网易应用过滤与目标选择)
- [五、二合一架构是怎么做的](#五二合一架构是怎么做的)
- [六、兼容性矩阵](#六兼容性矩阵)
- [七、安装与使用](#七安装与使用)
- [八、构建](#八构建)
- [九、项目结构](#九项目结构)
- [十、技术细节](#十技术细节)
- [十一、已知限制](#十一已知限制)
- [致谢与许可](#致谢与许可)
- [版本记录](CHANGELOG.md)

---

## 功能总览

### iOS 登录（App 侧）

- **任意网易官服游戏**：不写死游戏清单，从本机已安装应用里选，游戏代号（`ma75`、`g37` 等）运行时从 `gameContextInfo` 自动读取。
- **一键识别并准备**：在游戏里正常登录后，点一次按钮完成"读账号 → 写种子 → 加载会话"，不需要来回切窗口。
- **两种写入通道**：标准缓存（`<包名>.widget_file_provider`）与 SAF 共享目录（`Android/media/<包名>`，给阴阳师这类没有缓存 Provider 的游戏）。
- **网页桥活动自动探测**：不同 UniSDK 大版本的桥活动类名不一致，默认 `gmbridge5` 不存在时自动在包内挑选可用的 `*GMWebviewActivity`。
- **不改包、不抓包、不需要证书**：全程只用游戏自己的导出组件与本地回环。

### 渠道服 / 本地代理（App 侧）

- **官服跨端**：本地回环代理把目标游戏流量转发到 `service.mkey.163.com`，按所选模式改写登录响应里的客户端平台字段（安卓 `1` / iOS `2`），可选「记住账号」保留官服账号。
- **9 家渠道自动登录**：B 站、华为、荣耀、OPPO、vivo、九游、4399、应用宝（微信 / QQ）扫码、内置网页或短信验证码登录后，游戏内扫码由代理自动注入渠道凭据，无需真扫码。
- **屏幕与 DPI 适配（v8.4）**：主界面 / 代理页 / 渠道网页登录页统一全面屏安全区（状态栏、底部导航栏、挖孔、输入法 Insets）；弹窗宽度竖屏 ≤420dp、宽屏 ≤520dp，内容超出可用高度自动限高滚动；屏幕宽度 ≥700dp 时头部与当前面板左右双栏，内容最大宽 600dp+ 限 760dp、840dp+ 限 1040dp；可用高度 <500dp 的短横屏自动压缩纵向间距；不修改系统 density / fontScale，大字体系统下仍保持可读与可滚动。
- **渠道账号管理**：三列品牌卡片网格、选中/登录两步交互；已登录渠道进入**多账号列表模式**（对齐上游紧凑样式：标题栏右侧「启用 / ＋ 添加」按钮，账号区为可展开卡片，摘要行显示当前生效账号、账号总数与箭头，默认收起；展开后每行显示勾选、昵称与垃圾桶图标，点击整行切换账号并自动收起，点击垃圾桶移除，重名账号追加尾标区分），vivo / OPPO 另有多小号横向切换。
- **渠道目录**：内置 49 款游戏，支持云端静默同步与自定义配置；「记住账号」、旧版 MPay 兼容与目录更新日志展示均对齐上游 v2.0.3。
- **运行日志与崩溃保存（v8.8–v9.0）**：所有步骤日志（启动 / 界面切换 / 选择游戏 / 深链检测 / 渠道登录 / 账号切换 / 代理启动停止 / 本地代理请求与改写 / 悬浮窗展开切换 / 更新检测）统一经 `ProxyLog` 同时进入界面日志面板与运行日志文件。v9.0 起日志保存在用户可直接打开的公共下载目录：**`Download/网易iOS登录/网易iOS登录.log`**（Android 10+ 通过 MediaStore 写入，无需存储权限；Android 8/9 首次启动申请存储权限后写入，未授权或写入失败时回退应用专属外部目录 / 内部 files）。运行日志固定单文件、每次进程启动**覆盖写入**（不保留上次运行日志），由单一后台线程异步落盘（调用线程仅入队，性能影响可忽略），`logcat -s NetEaseLogin` 可同步查看；启动时的版本、设备、日志文件路径与崩溃日志命名规则本身也作为日志显示在面板内（v8.9 起状态卡不再在日志框外单独显示路径小字）。未捕获异常时（`UncaughtExceptionHandler`）先刷新运行日志，再把时间、线程、版本、设备、完整堆栈与崩溃前最近 160 行运行日志写入同目录的独立崩溃文件 **`崩溃日志_yyyy_MM_dd_HH_mm_ss.log`**（同秒重名自动追加 `_2`），存入同一公共下载目录并在应用启动闪退、无法进入界面时也能直接用文件管理器取到；并 `fsync` 后交回系统默认处理器（闪退行为不变）；崩溃文件不会在下次启动时被覆盖，也不受「清空日志」影响；仅覆盖 Java/Kotlin 未捕获异常，原生崩溃与 ANR 无法捕获。日志面板在页面内可独立上下拖动查看历史行（v9.0 修复嵌套滚动冲突）。面板下方「复制日志」把当前面板日志文本复制到剪贴板，「清空日志」清空面板缓冲并把运行日志文件截断为 0 字节（不清除崩溃日志文件）。注意：卸载重装后系统可能保留旧公共日志且新安装无权覆盖，新运行日志会被 MediaStore 自动命名为 `网易iOS登录.log (1)` 并在之后复用；正常覆盖安装不会出现该情况。
- **退出自动停代理（v7.4）**：回到本工具时自动检测目标游戏主进程是否已退出，确认退出后自动停止本地代理并复位状态。
- **悬浮窗防冻结（v8.0，v8.1 补齐经典模式开关，v8.2 渠道服支持多账号，v8.3 多账号列表适配，v8.7 界面对齐上游 v2.0.5）**：两种模式共用的可选开关。代理运行期间在屏幕边缘显示可拖动悬浮胶囊；点击可在游戏内切换安卓 / iOS 官服、已登录渠道服，打开主界面或停止代理。点击已登录渠道服时，会切换到该渠道并自动展开账号列表（面板最长 240dp，当前渠道下方常驻「账号：昵称 N ▾」触发条，当前生效账号带 ✓ 并按品牌蓝高亮，昵称过长自动省略号截断，重名账号追加 uid 末 4 位尾标）；多账号时列表按方向限高（竖屏最多 220dp、横屏最多 128dp，并按屏幕剩余高度收紧）且常显滚动条，账号几十个也可上下滑动选择，打开时从列表顶部开始；选完账号自动收起面板，单账号渠道仍直接切换。经典 iOS 准备窗口也会显示临时悬浮提示并可取消；iOS 登录页与渠道服 / 代理页均可开启 / 关闭，设置同步。首次开启需授予「显示在其他应用上层」权限。
- **详情与操作**：完整原理、渠道表与使用步骤见[第二章](#二渠道服--本地代理无需框架)。

### 应用更新检测（v7.7 起）

- 启动时后台静默检查本仓库 GitHub 最新 Release；`tag_name` 高于当前版本时弹出「发现新版本」弹窗（当前版本 / 最新版本 / 更新说明 /「稍后再说」「前往 GitHub」）。
- 「模块 / 版本」页提供「版本与更新」卡片与「检查更新」按钮，手动检测后提示发现新版本、当前已是最新或网络异常。
- 更新检测按 **GitHub 官方 API → `gh-proxy.com` → `ghfast.top`** 多线路回退；更新说明优先取 Release body，为空时回退目录内置 `changelog`。
- 网络不佳时，更新弹窗底部提供「跳转QQ群下载」与「跳转QQ频道下载」：QQ 群 `https://qm.qq.com/q/BQLKJtgX7M`，QQ 频道 `https://pd.qq.com/s/fz4iw2o5c`。

### 演示视频

项目另有一支 60 秒中文配音介绍视频（1280×720 / H.264 / AAC 旁白），六幕依次介绍：一键准备 iOS 登录、运行环境自动分流、游戏内三端自选、运行模式对比、开源地址与免责声明。视频文件由发布者在站外平台托管，仓库内只保留截图，不含视频二进制。

### Xposed 模块（注入侧）

> **v5.34 起注入侧提供两套逻辑，由模块 App「模块功能」里的「上游方案(理论全适配)」开关切换（默认关，即默认走旧版极简逻辑）。** 下方旧章节（二合一架构、运行模式、平台选择中的第五人格固定 PC 等）描述的是 v5.31 及更早的行为，仅供历史参考。
>
> **v5.41 修复开关读取**：Android 12+ 上模块 prefs 文件带独立 SELinux category，游戏进程即使看到 664 权限也读不到，导致「App 里勾选了上游，弹窗却还是南一」。现按 LSPosed 官方方案声明 `xposedminversion=93`，改用 `MODE_WORLD_READABLE` 写配置，并自动把旧勾选迁移到跨进程可读目录。升级后**先打开一次模块 App**，再彻底杀掉游戏进程重启，日志/弹窗应显示 `可读 use_upstream=true → 上游方案`。

- **旧版极简逻辑（默认，开关关闭）**：照搬旧版源码对光遇 / 第五人格的 Hook，**去掉版本验证、全版本适用**：
  - 光遇 → 三端字段 + 两参数 `SystemProperties.get("ro.build.id", …)` → `V417IR`，不 hook `getPlatform`；
  - 第五人格 → `Application.attach` / `Activity.onCreate` 里 hook `SdkNetease.getPlatform() → pc`，不装三端字段、不装渠道反射代理；
  - 猫和老鼠（v9.1 新增）→ `Application.attach` / `Activity.onCreate` 里 hook `SdkNetease.getPlatform() → ios`，不装三端字段、不装渠道反射代理，固定以 iOS 端进入；
  - 明日之后（v9.2 新增，仅官方包 `com.netease.mrzh`）→ 同猫和老鼠，hook `SdkNetease.getPlatform() → ios`，不装三端字段、不装渠道反射代理，固定以 iOS 端进入（不匹配 `.vivo` / `.huawei` 等独立渠道包）。
  - 这套链路刻意不装 `Class.getDeclaredMethod/getMethod` 反射 Hook，用于兼容真机 KernelSU + 老 LSPosed。
- **上游方案（开关开启）**：与 [netease-mumu](https://github.com/Naptila/netease-mumu) 完全一致的三 Hook——
  - **MuMu 渠道**：hook `Class.getDeclaredMethod/getMethod` 的查找阶段，返回模块代理方法。按包名分流：光遇 / 猫和老鼠 / 其他 → `netease.mumu2_free_dev`，第五人格 / 明日之后 → `netease.wyzymnqsd_cps_dev`，阴阳师 → `netease.mumumnqmacos_cps_dev`。
  - **MuMu 设备标识**：只拦截两参数 `SystemProperties.get("ro.build.id", …)` → `V417IR`；**不改 `Build.ID` 静态字段**。
  - **三端字段**：`JSONObject.optBoolean("select_platform")` → `true`，`optJSONArray("select_platforms")` → `[1,2,8]`。
- **实测背景**：一加 Pad Pro + KernelSU + LSPosed 1.9.2 (7024) 上，旧版重 Hook 链路会让第五人格 / 光遇启动闪退或卡 Logo；极简链路在同环境实测可用。
- **日志与提示**：所有结论只输出 `WYLoginIOS` 日志，不写 `wy_diag.txt`；日志页 / logcat 会随机附一行作者与 Q 群信息；注入成功时弹一次简洁提示（含作者与 Q 群）。

---

## 一、iOS 登录（无需框架）

### 原理

网易的 MPay / UniSDK 允许客户端用一份「会话种子」文件告诉 SDK"当前是哪个平台的客户端"。种子里的 `pc_ext_info.src_client_type` 就是平台标识（`2` = iOS）。这个能力本来是给"同一账号多端互踢恢复"用的，因此**不需要 root、不需要改包**，只要能把文件写进游戏的缓存目录、再让游戏自己加载它。

完整链路：

```
App 在本机 127.0.0.1 起一个一次性 HTTP 服务（随机端口 + 24 字节 nonce 路径）
        │
        ├─ 拉起目标游戏的 GMWebviewActivity（extra: GM_WEBVIEW_URL）
        │      └─ 游戏用自己导出的网页容器打开这个地址
        │
        ├─ 页面 JS 调 gameContextInfo，拿到当前登录账号 UID 与 game_id
        │
        ├─ App 生成种子：token 默认 ""、need_mask=true、src_client_type=2(iOS)，两个兼容开关按需开启
        │      写入 <包名>.widget_file_provider 缓存，或 SAF 的 Android/media/<包名>
        │
        └─ 回包给页面，JS 调 execute_extend_func → loadMpaySession(path)
               → SDK 吃掉种子，此后同一账号重登即按 iOS 客户端处理
```

安全边界：

- 只监听 `127.0.0.1`，随机端口；路径带 24 字节随机 nonce。
- 校验 `Host` 与 `Origin`，不匹配直接 403。
- 45 秒未完成自动销毁，完成后立即关闭，种子文件定时清理。
- 种子 `token` **默认为空串 `""`**（对齐上游 v1.3.1）：光·遇 / 第五人格等游戏的 `LoginStore` 判 `!= null`，空串在本地被 `TextUtils.isEmpty` 拦下、不会向服务端发假凭证，可避免服务端 `1311 (LOGOUT_DEVICE)` 清库。仅当某款游戏准备后重登仍是安卓号（如新版阴阳师 `2.8.94+` 的 `LoginStore` 判非空）时，才在 App 里单独为它打开「非空占位凭证」，写入占位符 `"0"`。占位符同样不是真实凭据，**全程从不接触密码、验证码、真实登录 token**。

### 种子内容

```json
{"user":{"id":"<UID>","token":"","need_mask":true,"login_type":1,
         "login_channel":"netease",
         "pc_ext_info":{"src_client_type":2,"is_from_ticket_login":true}}}
```

`pc_ext_info` 默认只带 `src_client_type=2` 与 `is_from_ticket_login=true`，**不带 `is_remember`**（对齐上游 v1.3.3）：新版 MPay 服务端默认 `web_token_persist=false`，带 `is_remember` 的记录会在点开「切换账号」列表时被筛掉，导致每次切号都要重新登录。仅《决战！平安京》等不识别 `is_from_ticket_login` 的**旧版** MPay 游戏，才需要单独打开「旧版组件记住标记」写入 `is_remember=true`。

`token` 默认空串；只有为该游戏打开「非空占位凭证」开关后才变成 `"0"`。两个开关状态都按游戏包名独立记忆，互不影响。

### 使用步骤

1. 打开目标游戏，用要切到 iOS 的网易账号**正常登录**，停在主界面。
2. 回到本 App，选这个游戏（选择器里有「只显示网易应用」开关，默认关闭并记住上次选择）。
3. 一般游戏用「标准缓存」，阴阳师一类选「共享目录方式（SAF）」并授权一次 `Android/media`。
4. 两个兼容开关默认都**关闭**：绝大多数游戏无需改动；「非空占位凭证」仅在准备后重登仍是安卓号时开启，「旧版组件记住标记」仅决战平安京等旧版游戏开启。
5. 点「一键准备 iOS 登录」。
6. 回游戏点「切换账号」，用**同一个账号**重新登录 → 进入 iOS 角色。

![游戏内三端选择界面：iOS / Android / Harmony](docs/screenshots/04-platform.png)

*上图：《光·遇》里出现的三端选择弹窗（截图中的网易游戏标识归版权方所有，仅作功能演示）。*

> **防卡死**：如果准备前你已经点开了「切换账号」弹窗，返回后**不要直接点旧列表条目**（旧会话已失效，会一直转圈或触发 `1311` 登录失效）。先点右上角 `×` 关掉，再重新打开列表。

### 常见问题

**Q：切到别的账号后，原来那个 iOS 号又变安卓了？**
不用重开 App，直接在游戏里点「切换账号」，把那个账号再点一次登录即可。

**Q：怎么彻底变回安卓角色？**
在游戏「切换账号」列表里删掉该账号记录，重新输入账号正常登录。

**Q：提示「SDK 已读取文件，但未接受账号准备格式」？**
说明这条游戏还没适配种子格式（`sdk_invalid_session`），需要逐个游戏验证。

**Q：每次点「切换账号」列表都找不到刚准备的记录？**
多半是带了 `is_remember` 被服务端筛掉了（新版 MPay 默认 `web_token_persist=false`）。确认「旧版组件记住标记」开关是关闭的；只有决战平安京这类旧版游戏才需要打开它。

**Q：提示「助手在后台被系统冻结」？**
桥接页在等待助手写种子时对回环请求加了 4 秒超时。若助手被系统冻结 / 省电模式杀掉后台，本地服务连不上就会给出这条引导（对齐上游 v1.3.2）：下拉控制中心**关闭省电模式**，或在系统设置 → 应用信息里把本助手设为**「无限制 / 允许后台运行」**，再回助手重试一次即可。

---

## 二、渠道服 / 本地代理（无需框架）

这是 v6.0 起新增的第三条能力，内核移植自上游 `Naptila/netease-ios`（已对齐 v2.0.3），UI 由本项目按纯平台 View 重写。**不需要 root / Xposed**，普通 App 即可使用。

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

- **只监听 `127.0.0.1`**，默认端口 `18439`（`MpayProxyService.DEFAULT_PORT`），不对外暴露；带 `/health` 探针。
- 冷启通过游戏自带的 `UniDeepLinkActivity` 附加 `CHANNEL_MAIN_HOST` 指向本机代理，不修改游戏包、不改系统网络设置。
- 代理目标切换立即生效（`updateTarget`），运行中切换「记住账号」也会同步给正在运行的代理。

### 模式与「记住账号」

| 模式 | 作用 |
| --- | --- |
| 安卓官服（官方） | 按安卓客户端转发；响应 `pc_ext_info.src_client_type=1` |
| iOS 官服 | 按 iOS 客户端转发；`src_client_type=2`，并启用旧版 MPay 的 `ad_platform_list` / `force_use_platform=2` 兼容（v2.0.3） |
| 9 家第三方渠道 | 使用渠道账号登录，并在游戏扫码兑换时自动注入渠道官服会话 |

- **记住账号**（默认关，键 `proxy_qr_persist`，仅官服模式显示）：开启后扫码兑换时写入 `pc_ext_info.is_from_ticket_login=true` 保留官服账号；关闭则移除该字段。`is_remember` 始终 `false`（对齐上游 v2.0.2）。
- `/config` 改写（`MpayProxyServer.patchConfig`）：`expire_time=0`、`qrcode_login_allow_third_party_channel=true`；`modules["login.qrcode"]` 与 `modules.login.qrcode` 打开 `enabled/allow_mobile/allow_third_party_channel/allow_scan_mobile_qrcode` 并清除 `only_allow_ios_scan`，缺失时自动创建。
- `/login_methods` 改写：把 `type=17` 的扫码入口置顶并加 `hot`。
- **旧版 MPay 兼容（v2.0.3）**：iOS 官服模式下把 `Build.ID`、`ro.build.id`、`unknown` 写入 `ad_platform_list` 为 `MuMu`，并设置 `modules.login.force_use_platform=2`，避免旧版 MPay（如 5.6.0、《阴阳师：百闻牌》等）丢弃 `src_client_type` 后仍落回安卓平台。

### 支持的渠道

| 渠道 | 登录方式 | 说明 |
| --- | --- | --- |
| 华为 | App 扫码 / 本机网页 | 扫码轮询；有 `qrWebUrl` 时打开内置网页轮询 |
| 荣耀 | App 扫码 / 本机网页 | 同上 |
| 哔哩哔哩 | App 扫码 | 二维码图片轮询 |
| 应用宝（微信） | 微信扫码 | 二维码图片轮询 |
| OPPO | 内置网页登录 | `HeytapNativeApi` JS Bridge 模拟设备与安全校验 |
| vivo | 内置网页登录 | 读取回调 Cookie，支持多小号列表切换 |
| 九游 / UC | 手机号短信验证码 | 区号 + 手机号 + 验证码，多子账号时弹出选择 |
| 4399 | 内置网页回调 | 捕获 callback URL + Cookie 换取凭据 |
| 应用宝（QQ） | 内置网页 QQ 授权 | 拦截 `tauth.qq.com` 回调 / 隐式 token |

- 渠道卡片在「渠道服 / 代理」页三列网格展示：**第一次点只选中，再点一次进入登录**；已登录渠道可切换为当前启用。
- 已登录渠道详情条对齐上游紧凑样式：标题栏右侧为「启用」（未启用时）与「＋ 添加」按钮；账号区为可展开卡片，摘要行显示当前生效账号、账号总数与箭头，默认收起；展开后每行只保留勾选、昵称与垃圾桶图标（当前账号按品牌色淡染并加粗），点击整行切换生效账号并自动收起，点击垃圾桶移除（删除当前账号自动切到剩余账号，删光则回退安卓官服），重名账号追加 uid 末 4 位尾标区分；vivo / OPPO 多小号仍可横向切换。
- 渠道账号按「游戏 × 渠道」缓存（`ChannelStore`），以 `cred_list_<gameKey>_<channelId>` + `cred_active_<gameKey>_<channelId>` 保存多账号列表并兼容旧单槽数据；同账号续期/小号切换只更新原条目，新账号追加，可保存无限个账号。vivo / OPPO 多小号仍可在详情条横向切换。
- 扫码弹窗（对齐上游 `ChannelAuthDialogs`）：二维码 + 状态胶囊 + 刷新/关闭，含「本机网页直接登录」入口；UC 短信弹窗：区号/手机号/验证码 + 60 秒倒计时 + 全宽登录按钮。
- 内置网页登录页（`ChannelWebLoginActivity`）：按渠道品牌色渐变的头部 + 渠道徽标 + 状态副标题 + 胶囊关闭/返回按钮；OPPO 安全校验弹窗复用同款头部。
- 渠道目录：内置 `assets/channel_catalog.json` 共 **49 款游戏**（`config_version=2`，同步上游 v2.0.3），启动时可从 GitHub API / raw / `dl.naptila.cc` 静默同步更高版本并缓存；支持 `ChannelStore` 自定义配置覆盖。上游 v2.0.3 为《猫和老鼠》补齐应用宝微信、九游、4399 配置。
- 目录版本：`GameChannelCatalog` 启动时可按 `config_version` 从云端静默同步更高版本渠道目录；更新检查（`GameChannelCatalog.checkAppUpdateDetailed`）查询本仓库最新 Release，多线路回退并优先读取 Release body，另在「模块 / 版本」页提供手动检查。

### 使用步骤

1. 在 App 顶部切到「渠道服 / 代理」Tab（与 iOS 登录、模块页共用同一张顶部游戏卡）。
2. 选目标游戏 → 选择「安卓官服 / iOS 官服」或某个渠道（未登录渠道卡片第一次点只选中，再点一次进入授权）。
3. 按需打开「记住账号」（仅官服模式显示）。
4. 点「先强停游戏」彻底结束游戏进程，再点「启动代理并冷启游戏」。
5. 游戏启动后在登录页点「扫码登录」；已启用渠道且已登录时会自动注入凭据，无需真扫码。
6. 换号/换渠道：回到 App 点其他模式或渠道；运行中点「停止」结束代理。

---

## 三、Xposed 模块

模块做的事只有一句：**让游戏以为自己在 MuMu 模拟器里跑**。MuMu 渠道的官服 SDK 会放出平台选择与扫码入口，这才有了"选 iOS / 鸿蒙 / PC"的机会。

注入之前先判环境：有面具（真机、模拟器同一个口径）走「面具直连」（所有网易游戏都注入），没有面具走「框架限定」（只认四款），详见[第 7 节](#7-两种运行模式面具直连--框架限定)。

### 1. 渠道伪装

渠道固定为 `netease.mumu2_free_dev`，覆盖四个出口（不同游戏版本、不同 SDK 走哪一个不一样，全部挂上才稳）：

| 出口 | 方法 |
| --- | --- |
| 反射查找层 | `SdkNetease.getCustomCpsChannel(Object[])` |
| APK 签名层 | `ApkChanneling.getChannel(File)` |
| 模块层 | `AppChannel.getChannel(Context)` / `getAppChannel(...)` |
| 设备信息层 | `DeviceUtils.appChannel`（静态字段种子） |

设计上不是"逐个 hook 返回值"，而是在**反射查找阶段返回模块内的代理方法**（`getDeclaredMethod` / `getMethod` 命中即替换），这样即使游戏把方法改名或换类，只要还走反射查找就仍然有效。

### 2. 设备标识

```java
SystemProperties.get("ro.build.id", def) → "V417IR"   // MuMu 的 build id
```

`V417IR` 之外 `W528JS` 也可用，模块固定用前者。

### 3. 平台选择

| 游戏 | 策略 | 说明 |
| --- | --- | --- |
| 光·遇 `com.netease.sky` | 自选三端 | 三端字段改写；默认极简逻辑不装渠道反射 |
| 第五人格 `com.netease.dwrg` | 固定 PC（默认） | hook `getPlatform() → pc`，不装三端字段；开启「上游方案(理论全适配)」后走渠道分流 `netease.wyzymnqsd_cps_dev` |
| 猫和老鼠 `com.netease.tom` | 固定 iOS（默认，v9.1 起） | hook `getPlatform() → ios`，不装三端字段；开启「上游方案(理论全适配)」后走上游三 Hook（渠道 `netease.mumu2_free_dev`） |
| 明日之后 `com.netease.mrzh` | 固定 iOS（默认，v9.2 起，仅官方包） | hook `getPlatform() → ios`，不装三端字段；开启「上游方案(理论全适配)」后走上游三 Hook（渠道 `netease.wyzymnqsd_cps_dev`） |

> **v5.34 变更**：上表是默认（「上游方案(理论全适配)」开关关闭）时的策略——第五人格固定 PC、不改写三端字段，切账号不再弹三端选择，且全版本适用（不再校验游戏版本）。开启该开关后回到 v5.32 的上游三 Hook 方案，第五人格走渠道分流，切账号可能仍弹三端。v9.1 起默认模式下猫和老鼠同样固定平台（`getPlatform() → ios`），v9.2 起明日之后官方包也固定 iOS。

历史上为什么光遇不能强制平台：`SdkNetease.getPlatform()` 的返回值就是"玩家选了哪一端"，强制它会**顶掉选择界面**，直接进游戏。所以光遇只伪装渠道，让 SDK 自己弹三端。

**三端开关字段只对光遇这类「自选三端」游戏改写**（v5.28 修正）：

```java
JSONObject.optBoolean("select_platform")  → true
JSONObject.optJSONArray("select_platforms") → [1, 2, 8]   // 1=Android 2=iOS 8=模拟器
```

第五人格固定 PC 时这两处**都不安装**——否则平台已经是 `pc`、响应却说"可选三端"，切换账号时会错误地弹出 iOS/Android/模拟器选择框。自检行的「三端」会显示 `固定PC` 表示按策略跳过。`select_platforms` 会在两个地方出现（登录响应 / mpay 请求 `com.netease.mpay.server.request.k`），谁先被调用就改谁，两处按同一策略处理。

### 4. 容器适配（重点）

在 Dual Space、元萝卜这类虚拟空间里，游戏不是独立进程，而是跑在宿主进程内、由沙盒自己的 `ClassLoader` 加载。这带来三个坑，模块逐个处理：

| 坑 | 处理 |
| --- | --- |
| hook 到的是宿主的同名类 | `PlatformHook.DONE` 用 `IdentityHashMap` 按 **Class 对象身份**去重，不是按类名 |
| 注入时机太早，真实 dex 还没解密完 | `ClassWatcher` 250ms 起轮询 `findLoadedClass`，最长 6 分钟，支持多 ClassLoader |
| `Application.onCreate` 在容器里不回调 | 就绪点改到 `Instrumentation.newActivity`，并用 1 秒轮询兜底 |

### 5. 诊断（v5.30 起不落盘）

容器内 `/sdcard` 写入会被重定向到沙盒，外部看不到，所以从 v5.30 起**彻底取消 `wy_diag.txt` 落盘**，所有结论只走日志：

```bash
adb logcat -s WYLoginIOS
```

也可以直接在 LSPosed → 日志里过滤 `WYLoginIOS`。

模块会打：

- 模块版本（`模块加载 v5.34 pkg=... proc=...`）与注入链路（`框架兼容模式已启用` / 上游三 Hook）
- 各 Hook 的挂载结果与首次命中
- 每次进程启动随机附一行：`作者：南一          作者Q群：930369930`

> 「上游方案」开关在模块 App 的「模块功能」卡片里，默认关（走旧版极简逻辑），开启后用上游三 Hook，改完重启游戏生效；没有自检行与定时结论——这些随重 Hook 链路一起移除了。

> **注入提示**：游戏启动、模块生效时会弹一次提示：`网易iOS登录 · 模块已生效 / 作者：南一 作者Q群：930369930`。提示里不展示包名、Hook 结果、路径等技术细节，这些信息只写进日志。

> v5.30 起 `Diag` 只做内存计数 + 日志输出，**不再写 `wy_diag.txt`、不再落任何诊断文件**；下方「诊断开关」等段落描述的是旧版行为，仅供历史参考。

### 6. 诊断开关

`xposed/HookFlags.java` 里有 5 个编译期开关，排查时逐段关掉定位问题：

```java
DISABLE_ALL_HOOKS      // 全关，只保留日志
DISABLE_SYSTEM_HOOK    // 关设备标识
DISABLE_JSON_HOOK      // 关三端开关
DISABLE_REFLECT_HOOK   // 关反射代理
FORCE_PLATFORM         // 强制平台
```

### 7. 两种运行模式（面具直连 / 框架限定）

模块在入口处先判设备环境，再决定门禁范围。判定逻辑在 `core/DeviceEnv.java`：

```
有面具 / root（真机、模拟器都算） →  面具直连（ROOT）      →  按 com.netease.* / com.godlike.* 全量放行
没有面具（含所有免 ROOT 容器）     →  框架限定（FRAMEWORK）  →  只认 com.netease.sky / com.netease.dwrg
```

**「有面具」怎么判**（只看文件与 `Build` 字段，绝不 `exec`、不弹授权框，注入进程里也能安全调用）：

| 检查项 | 内容 |
| --- | --- |
| su 落点 | `/system/bin/su`、`/system/xbin/su`、`/sbin/su`、`/debug_ramdisk/su`、`/data/local/xbin/su` 等 11 处 |
| 面具落点 | `/data/adb/magisk`、`/data/adb/modules`、`/sbin/.magisk`、`/debug_ramdisk/.magisk`、`/data/adb/ksu`、`/data/adb/ap` |
| PATH | 进程 PATH 里出现 `magisk` 或 `/sbin` |
| 面具管理器 | 界面侧额外查 `com.topjohnwu.magisk`、`io.github.huskydg.magisk`（Delta）、`io.github.vvb2060.magisk`（Alpha）、`me.weishu.kernelsu`、`me.bmax.apatch` |

**「模拟器」不参与分流**。早先这里写过一条「模拟器一律退回框架限定」，理由是「在 MuMu 里冒充 MuMu 没有意义」——这个理由只在 MuMu 本体上成立。雷电、BlueStacks、AOSP 这些模拟器跑的都是安卓版游戏、上报的仍是安卓渠道，冒充 MuMu 一样能放出三端选择；给模拟器装 Magisk + LSPosed 也本来就是常见玩法。所以判据只留「有没有面具」一条，模拟器信息只用于界面提示。

判定信号仍按强弱排（价值在于界面上能看出「为什么有 root 却没生效」这类问题）：

1. **CPU 架构（最硬）**：`Build.SUPPORTED_ABIS` 里出现 `x86` / `i386` / `i686` 即判模拟器。原因是现在的 PC 模拟器都会伪装机型——实测某 Android 12 虚拟机把 `ro.product.model` 改成红米 `23117RK66C`、`ro.product.brand` 改成 `Redmi`、`ro.build.id` 直接写成 `V417IR`，只靠 `Build` 字段会整体漏判；而 ABI 很难伪装：宿主是 x86_64、又要能跑 arm 的 so，于是上报 `["x86_64","arm64-v8a","x86",...]` 这种混合表，真机永远不会出现 x86。
2. **Build 字段**：`FINGERPRINT / MODEL / HARDWARE / PRODUCT / BRAND / MANUFACTURER / DEVICE` 命中 `goldfish`、`ranchu`、`vbox86`、`genymotion`、`bluestacks`、`mumu`、`nox`、`ldplayer` 等；`PRODUCT` / `DEVICE` 整值等于 `generic`、`google_sdk`、`sdk_x86`。
3. **设备节点**：存在 `/dev/qemu_pipe`、`/dev/goldfish_pipe`、`/system/lib/libc_malloc_debug_qemu.so`、`/sys/qemu_trace`。


**面具直连下为什么敢放开范围**：面具下模块是 LSPosed **直接注入游戏自己的进程**，`packageName` 就是游戏包名，不存在"宿主进程里混着所有 guest"的问题；这与 `netease-mumu`「不做门禁」的做法等价。我们只加了两个约束：

1. 只放行 `com.netease.` / `com.godlike.` 前缀；
2. 显式排除非游戏类网易应用（网易云音乐、网易新闻、网易邮箱、网易严选、蜗牛读书、UU 远程、网易大神、将军令、云信、epay），命中即跳过，连注入标记都不写。

**容器为什么永远走限定**：Dual Space / 元萝卜的宿主进程把它自己所有的 guest 装在一个进程里，`packageName` 报的是容器包名。在那种进程里按"网易游戏前缀"放行，等于给容器的每个进程都装一遍 hook——污染面太大。所以 `XposedEntry` 里容器前缀分支**排在**全量放行之前，哪怕设备有面具。

### 「全量」不等于「每款都做过适配」

这是全项目最容易被误读的一点，必须分清。全量放行时装进去的 hook 是**两层**：

| 层 | 内容 | 覆盖范围 |
| --- | --- | --- |
| **通用层** | `ro.build.id = V417IR` + 渠道反射（`SdkNetease.getCustomCpsChannel`、`ApkChanneling.getChannel`、`AppChannel.getChannel`、`DeviceUtils.appChannel`） | 所有网易游戏 |
| **逐游戏层** | `select_platform` / `select_platforms` 三端字段、`PlatformHook` 的平台值 | 仅《光·遇》《第五人格》 |

**通用层不碰任何游戏内部字段**，只把运行环境改得像 MuMu，让游戏**自己**去判渠道。`Naptila/netease-mumu` 的全部实现就是这一层（`ro.build.id` + 渠道代理），所以它对任何网易游戏都有效——这也是它在面具下能"通吃"的原因。

**逐游戏层改的是游戏内部的业务字段**：字段名、取值、所在类每款游戏都不一样（光·遇是「自选三端」，第五人格是「PC」），别的游戏大概率对不上。对不上时代码路径是安全的——类找不到就跳过，字段不存在就静默失败，**不崩、也不会误改**。

所以「限定四款」不是因为模块只能跑四款，而是因为**只有这四款的注入被实测确认过**（三端字段更是只有光·遇、第五人格；第五人格固定 PC，猫和老鼠 / 明日之后固定 iOS）。免 ROOT 容器里连通用层都不成立：guest 进程冒充不了 MuMu，而且部分容器引擎在 Android 16/17 上整体失效——这才是容器必须走限定的真正原因，不是我们主动收窄。

**这对已跑通的 Dual Space 意味着什么**：没有影响。Dual Space 走的是容器分支，走的还是 v5.15 那套逻辑，一个字节没改。

---

## 四、网易应用过滤与目标选择

这是两条路径**故意做成不一样**的地方，也是这个项目最容易误解的点。

### App 侧（游戏选择器）：尽量宽

- 枚举本机**所有带启动图标的应用**，不只是网易游戏。
- 选择器（`AppPickerDialog`，v6.8 起对齐上游样式，v7.3 保留网页筛选）提供「只显示网易应用」开关，默认关闭、状态记忆在 `app_picker/only_netease`；判定规则是包名等于 `com.netease` 或以 `com.netease.` 开头。
- 开启后只列出网易应用，并显示「仅网易应用 · 共 N 个应用」；关闭时列出全部应用，可按名称或包名搜索。
- 不限死网易前缀，是因为有些渠道包、测试包不一定符合前缀规则。

为什么这么宽：iOS 登录**不需要针对游戏改代码**，能力来自游戏自带的网页桥。能不能用只取决于两个运行时条件：

1. 客户端是网易官服（渠道服账号体系不同，不适用）
2. 客户端导出了 `com.netease.unisdk.gmbridge5.activity.GMWebviewActivity`

所以这里不做白名单，让用户自己试——试不通会明确报错（`sdk_read_failed` / `bridge_missing` / `sdk_rejected`）。

### XP 侧：框架下必须严，面具下可以放开

`core/GameProfile` 是**框架模式下的硬白名单**，目前四款：

```java
SKY  = new GameProfile("com.netease.sky",  "光·遇",   true, true);
IDV  = new GameProfile("com.netease.dwrg", "第五人格", true, true);
TOM  = new GameProfile("com.netease.tom",  "猫和老鼠", true, true);  // v5.22 加入
MRZH = new GameProfile("com.netease.mrzh", "明日之后", true, true);  // v9.2 加入（仅官方包）
```

三层门禁，按顺序判定（`XposedEntry.looksLikeTarget()`）：

1. **四款精确包名**：包名/进程名精确等于 `com.netease.sky` / `com.netease.dwrg` / `com.netease.tom` / `com.netease.mrzh`（明日之后仅认官方包，不含 `.vivo` 等渠道包）。
2. **容器前缀**：`com.xunijun.app`（Dual Space）、`top.bienvenido.`（元萝卜）、`com.katana` 等。用于"游戏跑在宿主进程里、报的是容器包名"的场景。**这一支永远只走限定**，即使设备有面具。
3. **面具直连放行**：检测到面具时（真机、模拟器都算，判据只看面具、不看机型），`com.netease.` / `com.godlike.` 前缀全部放行，并排除非游戏类网易应用。

为什么框架下要这么严：容器里 hook 是**改游戏内部行为**，渠道值、平台值、支付 JSON 的字段名每个游戏都不一样，而且容器进程里一个 hook 崩掉会带崩整个空间。所以框架下必须逐游戏实测后 `register`，界面上的「适配范围」卡片也会同步显示。

为什么面具下可以放开：面具是**一进程一注入**，`packageName` 就是游戏自己的包名，注错了最坏结果是"这个游戏没效果"，不会波及其它应用；渠道值也是 MuMu 的通用渠道，凡是用 UniSDK 的网易游戏都认。代价是可能有些游戏对渠道值不敏感、仍然不出三端——那就退回 iOS 登录那条路。

---

## 五、二合一架构是怎么做的

一个 APK 同时是"可安装的普通 App"和"Xposed 模块"，靠的是三样东西：

1. **`assets/xposed_init`** —— 内容只有一行 `cn.ratwl.androidloginios.xposed.XposedEntry`，Xposed 框架据此找到入口。
2. **`AndroidManifest.xml` 里的 `xposedmodule` meta-data** —— 声明模块身份、描述、最低 API 与作用域数组。
3. **入口类实现 `IXposedHookLoadPackage`** —— 但只有门禁通过的进程才会真正往下走。

两条路径的运行环境完全不同：

```
点桌面图标 → MainActivity（普通 App 进程，包名 cn.ratwl.androidloginios）
               ├─ bridge/ 本地回环 + 种子写入（iOS 登录）
               └─ channel/ + proxy/ 渠道登录 + 本地 MPay 代理（渠道服）

游戏启动    → 框架加载模块 dex → XposedEntry.handleLoadPackage
               └─ 门禁通过 → xposed/ 渠道与平台 hook
```

互不干扰的原因：

- `bridge/`、`channel/`、`proxy/` 只被 App 界面调用，跑在模块自己的进程里；其中代理只监听 `127.0.0.1`，由游戏通过深链冷启连接。
- `xposed/` 只在门禁通过的游戏进程里执行，且所有 hook 体都包在 `HookGuard.safe()` 里，单个出口失败不影响其它出口，更不会把游戏带崩。

---

## 六、兼容性矩阵

| 环境 | iOS 登录 | Xposed 模块 | 运行模式 | 备注 |
| --- | :-: | :-: | --- | --- |
| 真机 + 面具 + LSPosed | ✅ | ✅ | 面具直连 | 所有网易游戏都注入；三端字段仅下表验证过的游戏 |
| 模拟器 + 面具 + LSPosed | ✅ | ✅ | 面具直连 | 与真机同口径：模拟器跑的是安卓版游戏，冒充 MuMu 一样有效 |
| LSPatch 内嵌 | ✅ | ✅ | 框架限定 | 无 root，按内嵌的单个游戏算，所以只认四款 |
| 真机，无 root，无框架 | ✅ | ❌ | — | App 侧照常可用（含渠道服 / 本地代理） |
| **Dual Space 1.94（推荐）** | ✅ | ✅ | 框架限定 | 已实测：光遇出三端；猫和老鼠 iOS 登录可用 |
| 元萝卜 1.0.14 + Android 15 及以下 | ✅ | 未验证 | 框架限定 | 官方适配范围是 Android 12–15 |
| 元萝卜 1.0.14 + Android 16/17 | ✅ | ❌ | 框架限定 | 见下 |
| 模拟器，无面具 | ✅ | ❌ | 框架限定 | 没有注入通道，装不了 LSPosed 就无从生效 |

**渠道服 / 本地代理**不依赖面具或容器，任何 Android 8.0+ 设备都能用；已在 Android 12 MuMu 模拟器实测 OPPO 欢太 / 华为 / B 站 / 九游网页与扫码、短信弹窗及代理配置改写。渠道登录接口由各厂商提供，可用性随其策略变化。

### 已实测游戏清单（截至 v5.22）

| 游戏 | 包名 | 面具直连（MuMu 伪装） | 免 ROOT 容器（iOS 登录桥） | 三端自选字段 |
| --- | --- | :-: | :-: | --- |
| 光·遇 | `com.netease.sky` | ✅ | ✅ | ✅ 自选三端 |
| 第五人格 | `com.netease.dwrg` | ✅ | ✅ | ✅ 固定 PC |
| 猫和老鼠 | `com.netease.tom` | ✅ v5.21 实测 | ✅ Dual Space 实测 | — 固定 iOS（v9.1 起默认模式 hook `getPlatform() → ios`），不装三端自选字段；v5.22 起进入框架白名单 |
| 明日之后 | `com.netease.mrzh`（仅官方包） | 待真机验证 | 待真机验证 | — 固定 iOS（v9.2 起默认模式 hook `getPlatform() → ios`），不装三端自选字段；v9.2 起进入框架白名单 |

**猫和老鼠跑通登录桥不是加白名单加出来的**（v5.22 起才加进 GameProfile）：iOS 登录桥走的是 UniSDK 通用协议——`gameId` 从游戏的 `gameContextInfo` 自动回填、GM 网页桥活动在运行时探测（`gmbridge5` > `gmbridge4` > `*GMWebviewActivity`），不逐游戏写死。所以第三款的出现是通用设计自然扩展的结果，后续其它网易游戏大概率同理（`GameProfile` 白名单只管 MuMu 伪装的逐游戏层，不管登录桥）。三端自选字段仍是逐游戏适配，只有前两款验证过。

**关于元萝卜在 Android 16/17 上不生效**：现象是模块代码确实在跑（logcat 有输出），但所有 hook 一次都不触发，连 `android.app.Application.onCreate` 这种框架类都不进，`ro.build.id` 也没被改写。根因不在模块——元萝卜内置的 Pine 版引擎按旧符号 `art::hiddenapi::ShouldDenyAccessToMember` 解析，而 Android 16/17 的 ART 给该函数加了 `Handle` 参数，符号签名变化后解析失败，整个引擎失效。同一个 APK 在 Dual Space 上完全正常，可作为对照。

**为什么把 Dual Space 排在元萝卜前面**：Dual Space 在 Android 16/17 上实测可用；元萝卜的可用性受限于它自己的引擎版本，且官方只声明支持到 Android 15。所以推荐路径是「有面具用面具，没面具用 Dual Space，元萝卜放最后」。

---

## 七、安装与使用

1. 安装 APK（既是 App 也是模块）。
2. **只用 iOS 登录**：直接打开 App，按[上文步骤](#使用步骤)操作，不需要任何框架。
3. **只用渠道服 / 本地代理**：切到顶部「渠道服 / 代理」Tab，按[第二章](#二渠道服--本地代理无需框架)操作，不需要任何框架。
4. **要用平台选择**，按顺序挑一条：

   | 优先级 | 环境 | 做法 |
   | --- | --- | --- |
   | 1 | 面具 + LSPosed | 启用模块 → 勾选要用的游戏（面具下其它网易游戏也认）→ 强制停止 → 重新启动 |
   | 2 | 免 ROOT · Dual Space | 把模块和游戏都装进空间 → 长按游戏 →「管理插件」→ 启用本模块 → 作用域选「当前应用」 |
   | 3 | 免 ROOT · 元萝卜 | 同上，但仅限 Android 12–15；Android 16/17 上引擎不工作，不要浪费时间 |

5. 进游戏后：光遇点账号图标 → 切换账号，能看到 iOS / Android / 鸿蒙三端；第五人格直接以 PC 端登录。

App 的「模块 / 版本」页会直接显示**当前运行模式**（真机/模拟器 + 有无面具 + 全量/限定），装完可以先看一眼再动手。

![适配范围卡片：自动识别运行环境与已适配游戏](docs/screenshots/03-scope.png)

*上图：模拟器 + 面具被识别为「面具直连 · 全量」；下方列出已适配游戏与本机版本（截图早于 v9.2，明日之后已加入列表）。*

模块配置（渠道 / 设备标识开关）存在模块自己的 SharedPreferences 里，改完要重启游戏进程才生效。

---

## 八、构建

| 项 | 版本 |
| --- | --- |
| JDK | 17+（本项目用 26 验证） |
| Gradle Wrapper | 9.6.0 |
| AGP | 9.x |
| compileSdk / targetSdk | 36 |
| minSdk | 26（Android 8.0） |

```bash
./gradlew assembleDebug      # 调试包
./gradlew assembleRelease    # 发布包
```

签名按三级优先级取值：`local.properties` → 环境变量 → debug 签名（产物仍可直接安装，但仅适合自用）。推荐第一种，因为 `local.properties` 已被 `.gitignore` 排除，口令不会进仓库：

```properties
release.storeFile=/absolute/path/to/your.keystore
release.storePassword=密钥库口令
release.keyAlias=别名
release.keyPassword=私钥口令
```

路径**用正斜杠**——`java.util.Properties` 会把反斜杠当转义符，`E:\a\b` 会变成 `E:ab`。查别名可以用 `keytool -list -v -keystore your.keystore`。

CI 环境（如 GitHub Actions）用环境变量注入同一组值：`RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`。

> **更换签名后无法覆盖升级**。Android 要求同包名 APK 的签名一致，换钥后旧版本必须先卸载（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`），游戏和容器里的模块副本也要重装。自 v5.20 起本仓库的正式包使用固定的发布证书，后续版本可正常覆盖升级。

> **不要打开 R8**。容器会把模块 dex 加载进**宿主** ClassLoader，混淆后的单字母类名（如 `HookConfig` → `q`）会和容器自己的类撞名，运行时直接 `NoSuchMethodError`。`minifyEnabled false` 是刻意保留的。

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
│   ├── channel_catalog.json               # 渠道目录（49 款游戏，config_version 2）
│   └── xposed_init                        # Xposed 入口声明（一行）
├── java/cn/ratwl/androidloginios/
│   ├── MainActivity / ModuleInfo          # 界面入口、版本与链接常量
│   ├── bridge/                            # iOS 登录（来自 netease-ios 的 Java 移植）
│   │   ├── MpayBridgeSession.java         # 回环服务、种子构造、状态机
│   │   ├── BridgeProtocol / GameSpec      # 协议常量与目标游戏规格
│   │   ├── GameTarget / InstalledApp      # 应用枚举、图标缓存、桥活动探测
│   │   ├── SeedStorage                    # 标准缓存 / SAF 双通道写入
│   │   ├── BridgePage / HttpRequest       # 桥接页与最小 HTTP 解析
│   │   └── BridgePrefs                    # 会话状态持久化
│   ├── channel/                           # 渠道服（上游 v2.0.3 移植）
│   │   ├── ChannelModels / ChannelSessionManager / ChannelStore
│   │   ├── GameChannelCatalog             # 内置 + 云端目录、渠道配置解析、更新检查
│   │   ├── net/                           # ChannelHttp、JsonUtil、QrBitmapGenerator
│   │   ├── provider/                      # 9 家渠道 Provider（B站/华为/荣耀/OPPO/vivo/九游/4399/应用宝 QQ·微信）
│   │   └── ui/ChannelWebLoginActivity     # 渠道内置网页登录（WebView + OPPO JS Bridge）
│   ├── proxy/                             # 本地 MPay 代理（上游 v2.0.3 移植）
│   │   ├── MpayProxyServer                # 127.0.0.1 回环代理与响应改写
│   │   ├── MpayProxyService               # 前台服务、通知、WakeLock
│   │   ├── ProxyModes                     # 模式与运行状态
│   │   ├── ProxyFloatingOverlay           # 代理悬浮胶囊：快捷切换 / 停止（v8.0）
│   │   ├── ClassicPrepareOverlay          # 经典 iOS 准备期间的临时悬浮提示（v8.0）
│   │   ├── GameProcessProbe               # 回到 App 时检测目标游戏是否退出
│   │   ├── DeepLinkLauncher / AppManifestInspector
│   │   └── ProxyLog                       # 代理日志（界面「代理状态」卡）
│   ├── core/                              # 模块配置与适配白名单
│   │   ├── DeviceEnv                      # 真机/模拟器、面具检测 → 决定运行模式
│   │   ├── GameProfile                    # 框架模式下的硬白名单（光遇 / 第五 / 猫和老鼠 / 明日之后）
│   │   ├── ModuleConfig / HookConfig      # 开关与运行时配置
│   │   └── CloneHosts / Xlog
│   ├── xposed/                            # 注入侧
│   │   ├── XposedEntry                    # 门禁 + 入口
│   │   ├── PlatformHook                   # 渠道 4 出口 + 平台策略
│   │   ├── SystemHook                     # ro.build.id
│   │   ├── JsonHook                       # select_platform(s)
│   │   ├── ChannelHook                    # 渠道（兼容旧路径）
│   │   ├── ClassWatcher                   # 多 ClassLoader 观察
│   │   ├── AppLifecycle                   # 注入时机与就绪点
│   │   ├── Diag / HookLogger              # 日志与自检
│   │   ├── HookGuard / CrashGuard         # 异常隔离与崩溃防护
│   │   ├── BootGuard                      # 启动检测
│   │   └── HookFlags                      # 5 个编译期诊断开关
│   └── ui/                                # 纯平台 View 实现，无 Material / AndroidX 依赖
│       ├── MainActivity                   # 三 Tab 主界面（iOS 登录 | 渠道服/代理 | 模块/版本）
│       ├── ProxyFragment / ProxyActivity  # 代理与渠道服页面、账号列表、更新弹窗（同页切换）
│       ├── UcSmsLoginDialog               # 九游短信验证码登录弹窗
│       ├── AppPickerDialog                # 应用选择器（搜索 + 只显示网易应用）
│       ├── Palette / UiKit / ToggleView   # 主题配色与自绘控件
└── res/                                   # 自适应图标、品牌矢量图标、顶部 Logo
```

---

## 十、技术细节

### 为什么 UI 不用 AppCompat / Compose

模块会被塞进游戏进程，任何多余的库都会进入宿主 ClassLoader，撞名风险随体积线性上升。所以整界面是平台原生 `View` + 自绘 `UiKit`；加入渠道目录、WebView 渠道登录与本地代理后 APK 约 260KB（v8.0），仍然没有任何 AndroidX / Material 依赖。

### 门禁为什么不用无条件的 `startsWith`

`com.netease.` 前缀下还有云音乐、新闻、邮箱、UU 远程等等。全注进去的后果是这些应用也被改 `ro.build.id`、也会被塞渠道值——既无意义又容易崩。所以门禁是分模式的：

- **框架下**（免 ROOT 容器，最容易互相带崩的场景）：精确包名 + 容器前缀，唯一稳妥的判定。
- **面具下**（一进程一注入）：允许按 `com.netease.` / `com.godlike.` 放行——这才谈得上"让很多网易游戏用上 XP"，但同样把非游戏类应用显式排除。

同样是"放行所有网易应用"，在两种环境里的风险完全不同，这就是为什么要分流而不是二选一。

### 平台策略为什么不统一

渠道伪装是"让 SDK 愿意提供选择"，平台 hook 是"替用户做选择"。前者对所有游戏一致，后者必须按游戏特性定制：

- 光遇的 `getPlatform()` 直接对应登录界面里的选项，hook 它等于取消选择。
- 第五人格需要的是确定性地进 PC 端，所以强制 `pc`。

### 种子写入为什么需要两条通道

`widget_file_provider` 是 UniSDK 给游戏开放的缓存 Provider，不是每个游戏都有。没有的话只能走 SAF 让用户授权 `Android/media/<包名>` 目录，再由 App 直接写文件。两条通道在 `SeedStorage` 里统一成同一个写入接口，失败时分别返回 `storage_failed` / `directory_required`。

### 本地代理为什么能改变官服登录平台

官服 SDK 的登录会话由 `pc_ext_info.src_client_type` 等字段决定客户端平台。本项目在游戏与 `service.mkey.163.com` 之间起本机回环代理，直接把响应里的 `src_client_type` 改成所选平台（`1` 安卓 / `2` iOS），同时按「记住账号」开关写入或移除 `is_from_ticket_login`，因此游戏无需改包也能落到 iOS 角色。旧版 MPay 还会参考 `ad_platform_list[ro.build.id]` 的 MuMu 兼容项，所以 v2.0.3 在 iOS 官服模式下额外写入 `unknown` / 本机 `ro.build.id` 映射与 `force_use_platform=2`。

### 悬浮窗防冻结是怎么做的

`MpayProxyService` 在代理运行时按开关与 `SYSTEM_ALERT_WINDOW` 授权状态创建 `TYPE_APPLICATION_OVERLAY` 悬浮胶囊（`ProxyFloatingOverlay`）：折叠态展示当前模式，展开后可切换安卓 / iOS 官服与已登录渠道服、打开主界面或停止代理。切换只替换 `ActiveProxyTarget.mode`，保留游戏、gameId 和「记住账号」配置，并同步持久化选择、通知与界面状态。经典 iOS 准备的短窗口另用 `ClassicPrepareOverlay` 显示进度与取消按钮，完成后即移除。悬浮窗是系统覆盖层，不会修改游戏包体或拦截账号密码。

### 渠道服免扫码是怎么接上的

第三方渠道（B 站 / 华为 / 荣耀 / OPPO / vivo / 九游 / 4399 / 应用宝）的登录由各 Provider 完成（扫码轮询、内置网页回调或短信验证码），成功后把渠道会话（uid、昵称、token、extraSauth 等）保存在 `ChannelStore`。此时再冷启游戏，本地代理拦截 `create_login`、`qrcode/image`、`qrcode/query` 与 `exchange_token`：直接返回占位二维码，并在兑换阶段用渠道会话拼出官服用户 JSON（`login_channel` 对应渠道、`pc_ext_info` 填渠道字段），游戏拿到有效的渠道官服会话，不需要用户再扫码。

### 目录同步与更新检查

`GameChannelCatalog` 同时内置 `assets/channel_catalog.json` 并从 GitHub API / raw / `dl.naptila.cc` 按 `config_version` 同步更高版本，缓存到 `files/channel_catalog_cloud.json`。

应用更新检查（v7.7 起）：`checkAppUpdateDetailed` 依次请求本仓库 `BUGAndANNs/NetEase-Android-Login-iOS` 最新 Release 的 GitHub 官方 API、`gh-proxy.com`、`ghfast.top`，任一线路成功即采用；`tag_name` 高于当前 `versionName` 时弹出更新弹窗，草稿与预发布版本忽略。更新说明优先取 Release `body`（上限 6000 字），为空时回退渠道目录 `changelog`；`html_url` 非 GitHub 地址时回退 `releases/latest`。检测失败不会打扰用户，手动检查会提示网络异常并可重试。远程请求带 `Accept-Encoding: gzip`、`Cache-Control: no-cache` 与 `User-Agent: netease-ios/<目录版本>`（v8.0 起为 2.0.4，对齐上游 v2.0.4）。

---

## 十一、已知限制

- **iOS 登录桥仅适用网易官服账号**：渠道服账号体系不同，请改用「渠道服 / 本地代理」；该能力已支持 B 站、华为、荣耀、OPPO、vivo、九游、4399、应用宝（微信 / QQ）9 家渠道，但渠道接口由各厂商提供，可用性会随其策略调整。
- **依赖游戏导出网页桥**：未导出 `GMWebviewActivity` 的客户端无法使用 iOS 登录。
- **代理冷启依赖深链**：目标游戏需导出 `UniDeepLinkActivity`（或可探测到的深链 Activity）；「渠道服 / 代理」页会显示「深链已就绪 / 待配深链」。
- **XP 注入范围随环境变**：有面具时（真机、模拟器同口径）对所有网易游戏注入，但其中只有光遇、第五人格的三端字段被适配过（非上游模式下第五人格固定 PC、猫和老鼠固定 iOS、明日之后官方包固定 iOS）；没有面具时只对四款（含猫和老鼠、明日之后）注入。
- **面具分支的注入没在真机上验过**：作者手上只有一台无 root 的 Android 17 真机，和一台 Android 12 x86
  虚拟机（伪装成红米、带 `su`、带 Magisk Delta）。分流逻辑已在该虚拟机上核对——它被判为
  「模拟器 · 已检测到面具」，正确落到「面具直连」而不是限定；但**真机 / 模拟器 + 面具 + LSPosed
  的真实注入**还没有硬件验过。第一次用时建议先看 App 的「运行模式」是否显示「面具直连」，再看游戏内
  提示条第三行是否「面具直连 · 网易游戏全量」。
- **元萝卜 + Android 16/17 不可用**：容器引擎与新版 ART 不兼容，与本模块无关。
- **种子格式需逐游戏验证**：不同游戏对 `pc_ext_info` 的接受程度不同，报 `sdk_invalid_session` 即表示尚未适配。
- **渠道配置以目录为准**：仅目录中已配置对应渠道的游戏可直接使用（内置 49 款，支持云端同步与自定义覆盖）；未配置的游戏不会出现在可登录渠道里。

---

## 致谢与许可

本项目站在几个开源项目与个人研究之上。为了不产生误解，下面把**每一处借鉴的具体范围**写清楚。

### 1. iOS 登录 / 渠道服 / 本地代理：`Naptila/netease-ios`（代码移植）

本项目的 **iOS 登录（`bridge/`）、渠道服（`channel/`）与本地 MPay 代理（`proxy/`）都是 [Naptila/netease-ios](https://github.com/Naptila/netease-ios) 的 Java 移植**：协议常量、种子结构、回环桥、状态机、渠道协议、本地代理改写逻辑、渠道目录与错误文案均来自该项目，并按上游 **v2.0.3（含其后清理目录冗余字段的提交）** 对齐（iOS 登录部分此前已对齐 v1.3.3，包括「按游戏独立控制非空占位 token、默认空串规避 1311 清库」、后台冻结检测与 `is_remember` 按游戏可选；v6.0 起补齐本地代理、9 家渠道 Provider、渠道目录与扫码/短信弹窗；v7.2 同步 v2.0.3 的旧版 MPay「阴阳师：百闻牌」兼容、《猫和老鼠》渠道配置与更新日志展示）。界面布局与品牌图标（`ic_brand_*`、`ic_qr_code`）也参考上游。项目布局与「App 直接当工具用」的产品形态同样来源于它。感谢原作者的开源工作。

### 2. Xposed 模块部分：`Naptila/netease-mumu`（借鉴思路与常量，未复制代码）

**借鉴了，但只限于「伪装成 MuMu」这条思路和两个必须一致的值。** 具体是：

- 渠道名 `netease.mumu2_free_dev`
- `ro.build.id = V417IR`

这两个值本身就是 MuMu 模拟器上报的真实常量——任何想冒充 MuMu 的实现都只能用同一组字符串，没有替换空间。这也是为什么两边的字符串会完全一样，它**不代表代码复制**：

```text
// netease-mumu 的全部实现（XposedInit.kt），共两件事
SystemProperties.set  →  ro.build.id = V417IR
反射代理              →  getChannel() = netease.mumu2_free_dev
```

本项目的实现按「容器 / 面具」两种运行场景重写，能力集是它的超集：多 ClassLoader、Class 身份去重、异常隔离、懒加载 + `findLoadedClass` 轮询补挂、注入诊断、平台选择、生命周期适配。补充可核对的事实：`netease-mumu` 的 `JsonHook.kt` 注释里写着「老 HOOK 方案」；**自上游 v1.0.2（2026-12-03）起，`XposedInit` 已经把它作为 legacy JSON fallback 调用**（此前版本确实没有调用）。上游 v1.0.3（2026-12-05）新增的阴阳师渠道与按游戏分流，本项目已在 v5.32 全部对齐——当前上游代码无待同步项。

### 3. hook 组织方式：早期 [南一](https://github.com/BUGAndANNs) 自己研究的整理

「把一个 SDK 的多个取值出口拆成互不依赖的小 hook」「类还没被加载出来时如何安全补挂」「哪些反射入口绝对不能遍历方法表」这套组织方式，来自早期 **南一** 自己研究的整理，代码在本项目的 `xposed/` 包里按容器与面具两种运行场景重写过一遍。作者主页：[https://github.com/BUGAndANNs](https://github.com/BUGAndANNs)。

### 4. 许可

由于 `netease-ios` 采用 **GPL-3.0**，本项目作为其衍生作品同样以 **GPL-3.0** 发布，见 [LICENSE](LICENSE)。任何基于本项目的修改版本在分发时也必须以 GPL-3.0 开源并保留原始版权声明。

---

## 免责声明

本项目仅供个人跨平台游玩**本人合法持有**的游戏账号及技术学习交流使用。不修改游戏客户端文件、不拦截或收集任何账号密码与登录凭据。使用前请自行确认符合对应游戏的用户服务协议；因使用本工具产生的一切后果由使用者自行承担。

本项目**非网易官方产品**；界面与文档中的「网易」标识、游戏画面及三端选择截图仅用于说明兼容对象与功能效果，版权归相应权利人所有。截图已裁去账号 UID 等个人信息。
