# 版本记录

> 当前版本 **v8.0**（versionCode 67，2026-12-17）。上游对齐基线：`Naptila/netease-ios` **v2.0.4**（提交 `a54cd79`）。

## v8.0（2026-12-17，versionCode 67）

- 同步上游 v2.0.4：
  - 新增「悬浮窗防冻结」开关（`SYSTEM_ALERT_WINDOW`）：代理运行期间在屏幕边缘显示可拖动悬浮胶囊，降低切回游戏时被系统后台冻结的概率；经典 iOS 准备窗口也会显示临时悬浮提示与「取消」。
  - 悬浮胶囊点击展开后可在游戏内快捷切换安卓 / iOS 官服、已登录渠道服，打开主界面或一键停止代理；切换会同步代理目标、通知与持久化选择，回到 App 后界面自动对齐。
  - 新增 `proxy/ProxyFloatingOverlay`、`proxy/ClassicPrepareOverlay`，服务侧负责按需显示/隐藏与屏幕变化适配；`ActiveProxyTarget.withMode` 仅替换模式，保留游戏与账号配置。
  - 界面图标与文案精简：运行状态胶囊与渠道登录角标改为矢量图标，代理卡片标题简化为「代理与登录」；渠道目录版本升至 2.0.4，目录同步 User-Agent 对齐上游。

## v7.9（2026-12-16，versionCode 66）

- 「发现新版本」弹窗底部备用入口调整：去掉镜像打开与复制链接，改为「网络不佳？跳转QQ群下载 · 跳转QQ频道下载」，分别跳转 QQ 群 `https://qm.qq.com/q/BQLKJtgX7M` 与 QQ 频道 `https://pd.qq.com/s/fz4iw2o5c`；更新检测的多线路回退保持不变。

## v7.8（2026-12-16，versionCode 65）

- 更新检测适配网络较差 / GitHub 访问受限的环境：
  - 更新检测改为多线路回退：GitHub 官方 API → `gh-proxy.com` → `ghfast.top`，每条线路设置较短超时；任一线路成功即采用，限流 / 错误页自动尝试下一线路。
  - 「发现新版本」弹窗底部新增「网络不佳？」备用入口：「镜像打开」（通过 gh-proxy 访问 Release 页）与「复制链接」；浏览器打开失败时也会自动复制链接。
  - 手动检查遇到网络失败提示检查网络后重试。

## v7.7（2026-12-16，versionCode 64）

- 对齐上游加入**应用更新检测**：
  - 启动时后台静默查询本仓库 GitHub 最新 Release，发现高于当前版本的 `tag_name` 时弹出「发现新版本」弹窗（当前版本 / 最新版本 / Release 更新说明 /「稍后再说」「前往 GitHub」）。
  - 「模块 / 版本」页新增「版本与更新」卡片与「检查更新」按钮：手动检测并提示「当前已是最新版本」或「网络异常」。
  - 检测地址改为本仓库 `BUGAndANNs/NetEase-Android-Login-iOS` 的 Release 接口（上游地址版本号体系不同），更新说明优先取 Release body，失败时回退渠道目录版本与其 changelog。
  - 弹窗使用平台 `Dialog` + 现有主题色板绘制，支持滚动更新记录，不引入 Material / AndroidX 依赖。

## v7.6（2026-12-16，versionCode 63）

- 渠道服多账号列表与 VIVO / OPPO 小号切换 chip 由纯白改为淡蓝玻璃底 + 淡蓝描边（当前账号仍使用渠道品牌色淡染），与整体浅蓝 / 深色主题 UI 统一，适配浅色与深色模式。

## v7.5（2026-12-16，versionCode 62）

- 渠道服新增**多账号模式**（不限渠道，可无限登录账号）：
  - `ChannelStore` 由单槽扩展为账号列表：`cred_list_<gameKey>_<channelId>` 保存全部账号凭据、`cred_active_<gameKey>_<channelId>` 记录当前生效账号，旧单槽 `cred_<gameKey>_<channelId>` 保留为当前账号镜像并自动迁移历史数据。
  - 按渠道稳定标识合并账号（4399 / B站 `uid`、华为 / 荣耀 `userId`、VIVO `openId`、OPPO `ssoid`、应用宝 `openid`、九游 `accountId`）：同账号续期 / 小号切换只更新原条目，新账号才追加，并自动设为当前生效。
  - 4399 多账号回调仅在 `uid` 相同时沿用旧 token，避免新账号串用其它账号凭据。
  - 渠道详情条改为账号列表：每行显示「账号N：昵称」，当前生效账号带绿色「当前生效」标签，其余显示「点击切换」；行内提供「重新登录」「清除凭据」按钮，底部提供「＋ 登录新账号」。点击非当前账号行即切换生效账号；删除当前账号自动切到剩余账号，删光则回退安卓官服。
  - 渠道卡片多账号时状态显示「N 个账号」。

## v7.4（2026-12-16，versionCode 61）

- 返回本工具时自动检测目标游戏是否已退出并停止本地代理：
  - 新增 `proxy/GameProcessProbe`（`ActivityManager.getRunningAppProcesses` + `/proc` 兜底，三态 `RUNNING / NOT_RUNNING / UNKNOWN`，只认主进程，受限环境返回 `UNKNOWN` 时不自动停止）。
  - `ProxyFragment`（`syncSharedGame`）与 `ProxyActivity.onResume` 在代理运行中且游戏主进程确认退出时调用 `MpayProxyService.stopProxy()`，复位状态与按钮并在横幅提示。

## v7.3（2026-12-16，versionCode 60）

- 恢复应用选择器的「只显示网易应用」筛选（v6.8 对齐上游界面时误删）：
  - 搜索框下方圆角筛选行，右侧自定义 `ToggleView`；开关状态持久化在 `app_picker/only_netease`（默认关）。
  - 过滤规则按包名 `com.netease` / `com.netease.*`，计数显示「共 N 个应用 / 仅网易应用 · 共 N 个应用」，空态区分无匹配与「没有找到网易应用」。

## v7.2（2026-12-16，versionCode 59）

- 同步上游 **v2.0.3**：
  - 渠道目录 `channel_catalog.json` 升级到 `version 2.0.3` / `config_version 2`，补充《猫和老鼠》应用宝（微信）、九游、4399 渠道配置及名称信息（随后按上游 `55108f6` 移除目录中未使用的 `name` 字段）。
  - `MpayProxyServer.patchConfig` 支持旧版 MPay iOS 官服兼容：iOS 官服模式下写入 `ad_platform_list`（`Build.ID` / `ro.build.id` / `unknown` → `MuMu`）与 `modules.login.force_use_platform = 2`，修复《阴阳师：百闻牌》等旧版 MPay 无法直登 / 扫码进入 iOS 官服的问题。
  - `GameChannelCatalog.checkAppUpdate` 更新说明改为始终读取目录内置 `changelog`；远程配置请求补齐 gzip、缓存控制与 `User-Agent`。
  - `patchConfig` 在 `modules` 缺失时自动补建。

## v7.1（2026-12-16，versionCode 58）

- 美化渠道内置网页登录页（`ChannelWebLoginActivity`）：
  - 头部改为按渠道品牌色渐变 + 底部大圆角 + 轻投影，左侧渠道徽标，中间标题与动态状态副标题，右侧半透明描边胶囊「关闭」按钮（带水波纹），替换原纯蓝底条与系统灰按钮。
  - OPPO 安全校验弹层同步复用同款头部。
  - 各渠道标题按渠道定制（如「OPPO 欢太账号登录」「华为账号登录」）。

## v7.0（2026-12-16，versionCode 57）

- 扫码登录弹窗对齐上游 `ChannelAuthDialogs`：二维码框、状态胶囊、提示文案、可选「本机网页直接登录」、底部「刷新二维码 / 关闭」；刷新后状态重置并防止旧轮询回调。
- 新增九游 / UC 短信验证码登录弹窗（`UcSmsLoginDialog`）：区号 + 手机号 + 验证码、60 秒倒计时发码、全宽登录按钮、多子账号选择。

## v6.9（2026-12-16，versionCode 56）

- 顶部标题 Logo 换成本项目应用图标（红底白色网易标识），删除上游图标引用。

## v6.8（2026-12-16，versionCode 55）

- 模拟器实装对比上游 v2.0.2 并对齐细节：
  - 顶部 Hero 卡文案与图标、渠道 / 官服品牌矢量图标、代理状态卡端口/模式两行对齐与日志空态占位。
  - 文案与状态对齐：横幅图标、当前模式提示条、主按钮三态、未选游戏时「先强停游戏」置灰。
  - 应用选择器改为上游风格（图标 + 名称 + 包名 + 单选圈、刷新按钮、右下关闭），此版本移除了「只显示网易应用」筛选（v7.3 已恢复）。

## v6.7（2026-12-16，versionCode 54）

- 对齐上游 v2.0.2 代理卡片与「记住账号」：
  - `ProxyModes` / `MpayProxyServer` 接入 `persistQrLogin`，扫码兑换时按开关写入或移除 `is_from_ticket_login`，`is_remember` 始终为 `false`。
  - 代理卡重排为上游结构：运行状态胶囊、并排安卓 / iOS 官服卡、记住账号开关、当前模式提示、主按钮三态、运行中「停止」、整行「先强停游戏」、警告；渠道区独立成卡。

## v6.6（2026-12-16，versionCode 53）

- 渠道区改为三列品牌色卡片网格与聚焦详情条：
  - 未登录渠道第一次点击只选中，再点一次才进入登录；已登录渠道可点击切换启用。
  - 已登录渠道提供独立的「重新登录」「清除凭据」按钮；清除凭据后如正在使用则回退安卓官服。
  - vivo / OPPO 多小号支持详情条横向切换。

## v6.5（2026-12-16，versionCode 52）

- 修复代理页横幅一直停在「正在检测深链」：检测完成后更新提示文案，补齐异常兜底。
- 顶部公共游戏卡第二枚胶囊按当前 Tab 切换显示「深链已就绪 / 待配深链 / 代理运行中」。

## v6.4（2026-12-16，versionCode 51）

- 经典模式与代理模式共用顶部游戏选择卡：代理页不再单独选游戏，随宿主 Tab 同步当前游戏与检测状态。

## v6.3（2026-12-16，versionCode 50）

- 代理页从独立 Activity 改为内嵌 `ProxyFragment`，与「iOS 登录」「模块 / 版本」同页面切换；统一三个 Tab 的选中样式。

## v6.2（2026-12-16，versionCode 49）

- 沉浸式状态栏修正：各页面按状态栏高度预留顶部空间，解决标题被时间/电量栏遮挡。

## v6.1（2026-12-16，versionCode 48）

- 头部入口改为三 Tab 导航：`iOS 登录 | 渠道服 / 代理 | 模块 / 版本`。

## v6.0（2026-12-16，versionCode 47）

- 完整移植上游 `Naptila/netease-ios` v2.0.1 的本地 MPay 代理与多渠道登录内核（Kotlin → Java）：
  - 新增 `channel/`（目录、渠道会话、9 家渠道 Provider、渠道网页登录）、`proxy/`（回环代理、前台服务、深链拉起、应用清单探测）。
  - 内置 49 款游戏渠道目录，支持云端静默同步。
  - 主界面新增「渠道服 / 本地代理」入口，支持安卓官服 / iOS 官服 / 9 家渠道模式。

## 更早版本

v5.41 及以前的模块与 iOS 登录功能见 GitHub Releases 历史记录。
