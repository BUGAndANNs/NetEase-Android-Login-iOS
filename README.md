# 网易iOS登录 · NetEase Android Login iOS

> 本项目移植并持续同步上游 [`Naptila/netease-ios`](https://github.com/Naptila/netease-ios)，欢迎去上游作者的项目点点 **Fork** 和 **Star**；

在 Android 上用同一个网易账号登录官服游戏里的 iOS 角色。一个 APK 里装了三块功能，互相独立，用哪个开哪个：

| 功能 | 做什么 | 需要 root / Xposed |
| --- | --- | --- |
| iOS 登录 | 借游戏自带的网页桥写入 iOS 会话种子，同一账号重登落到 iOS 角色 | 否 |
| 渠道服 / 本地代理 | 本机回环代理 + 10 家渠道登录，支持官服跨端和渠道服免扫码 | 否 |
| Xposed 模块 | 把游戏伪装成 MuMu 模拟器，让官服 SDK 放出 Android / iOS / 鸿蒙 / PC 平台选择 | 是 |

> 仅适配本人合法持有的账号，不修改游戏包体，不拦截账号密码和登录凭据。详见文末免责声明。
>
> 交流 QQ 群：**930369930**　　赞赏支持：[请作者喝杯咖啡](docs/support.md)

### 界面预览

| iOS 登录 | 渠道服 / 本地代理 | 模块 / 版本 |
| :---: | :---: | :---: |
| ![iOS 登录主界面](docs/screenshots/01-home.png) | ![渠道服卡片](docs/screenshots/02-channel.png) | ![适配范围与运行模式](docs/screenshots/03-scope.png) |
| 选游戏，一键准备 iOS 会话 | 10 家渠道扫码、网页、Apple ID 或短信登录，多账号切换 | 运行模式、适配范围和更新检查 |

---

## 功能

### iOS 登录

- 游戏列表不写死，从本机已安装应用里选；游戏代号运行时从 `gameContextInfo` 读取。
- 种子支持两条写入通道：游戏标准缓存（`<包名>.widget_file_provider`）和 SAF 共享目录（`Android/media/<包名>`，给阴阳师这类没有缓存 Provider 的游戏）。
- 种子 `token` 默认空串，避免空凭据触发 `1311 (LOGOUT_DEVICE)` 清库；某些新版游戏判非空时，可单独开「非空占位凭证」写入占位符 `"0"`。
- 只走游戏自己的导出组件和 `127.0.0.1` 回环，不改包、不抓包、不需要证书。

### 渠道服 / 本地代理

- 官服跨端：本机回环代理把目标游戏的请求转发到 `service.mkey.163.com`，按所选模式改写登录响应里的平台字段（安卓 `1` / iOS `2`）。
- 10 家渠道：Apple ID（iOS，内置 36 款游戏支持）、华为、荣耀、哔哩哔哩、应用宝（微信 / QQ）、OPPO、vivo、九游 / UC、4399。支持扫码、内置网页、Apple ID 授权和短信验证码登录。
- 多账号：同一「游戏 × 渠道」可保存多个账号，随时切换或删除。
- 渠道目录：内置 49 款游戏，启动时静默同步自有仓库的审核版配置。
- 可选悬浮窗：代理运行时挂在屏幕边缘，可切官服 / 渠道服、选账号、打开主界面或停代理。
- 日志：界面日志面板和 `Download/网易iOS登录/网易iOS登录.log`（每次启动覆盖）；崩溃另存同目录 `崩溃日志_yyyy_MM_dd_HH_mm_ss.log`。

### Xposed 模块

- 把运行环境伪装成 MuMu 模拟器（渠道 `netease.mumu2_free_dev`、`ro.build.id = V417IR`），让官服 SDK 放出平台选择。
- 逐游戏平台适配：光·遇（三端自选）、第五人格（固定 PC）、猫和老鼠（固定 iOS）、明日之后官方包（固定 iOS）。
- 有面具时对所有网易游戏注入通用层；没面具的框架环境只认以上四款。默认「南一框架方案」，可切「上游方案(理论全适配)」。

## 使用步骤

### iOS 登录

1. 打开目标游戏，用要切的网易账号正常登录，停在主界面。
2. 打开本 App 选这个游戏（选择器里「只显示网易应用」默认关闭，会记住上次选择）。
3. 一般游戏用「标准缓存」；阴阳师这类没有缓存 Provider 的选「共享目录方式（SAF）」，授权一次 `Android/media`。
4. 两个兼容开关默认都关。准备后重登还是安卓号再开「非空占位凭证」；决战平安京这类旧 MPay 游戏才开「旧版组件记住标记」。
5. 点「一键准备 iOS 登录」。
6. 回游戏点「切换账号」，用同一个账号重新登录，进入的就是 iOS 角色。

> 准备前如果已经打开了「切换账号」弹窗，返回后不要点旧列表里的条目（旧会话已失效，会一直转圈或报 `1311`）。关掉重开列表再点。

### 渠道服 / 本地代理

1. 顶部切到「渠道服 / 代理」。
2. 选游戏，再选「安卓官服」「iOS 官服」或某个渠道（未登录的渠道第一次点只选中，再点进入授权）。
3. 官服模式下可按需打开「记住账号」（默认关）。
4. 点「先强停游戏」，再点「启动代理并冷启游戏」。
5. 游戏到登录页点「扫码登录」；已启用的渠道如果登录过，会自动注入凭据，不用真扫。
6. 换号或换渠道：回 App 切模式或渠道；结束会话点「停止」。

### Xposed 模块

按环境任选一条：

| 环境 | 做法 |
| --- | --- |
| 面具 + LSPosed | 启用模块 → 勾选要用的游戏（面具下其它网易游戏也认）→ 强停 → 重启 |
| 免 ROOT · Dual Space（推荐） | 模块和游戏都装进空间 → 长按游戏 →「管理插件」→ 启用本模块 → 作用域选「当前应用」 |
| 免 ROOT · 元萝卜 | 同上，仅支持到 Android 15；Android 16/17 上容器引擎不工作 |

进游戏：光遇在账号界面切号能看到 iOS / Android / 鸿蒙三端；第五人格直接以 PC 端登录。模块开关改完需重启游戏进程生效，「模块 / 版本」页可查看当前运行模式。

![游戏内三端选择](docs/screenshots/04-platform.png)

*《光·遇》里的三端选择弹窗。截图中的游戏画面与标识归版权方所有。*

## 兼容性

| 环境 | iOS 登录 | Xposed 模块 | 运行模式 |
| --- | :-: | :-: | --- |
| 真机或模拟器 + 面具 + LSPosed | 可用 | 可用 | 面具直连（所有网易游戏注入） |
| LSPatch 内嵌 | 可用 | 可用 | 框架限定（四款） |
| 无 root、无框架 | 可用 | 不可用 | — |
| Dual Space 1.94 | 可用 | 可用 | 框架限定 |
| 元萝卜 1.0.14 + Android 15 及以下 | 可用 | 未验证 | 框架限定 |
| 元萝卜 1.0.14 + Android 16/17 | 可用 | 不可用 | 框架限定 |

渠道服 / 本地代理不依赖面具或容器，Android 8.0+ 都能用。渠道接口由各厂商提供，可用性会随其策略变化。

## 构建

| JDK | Gradle Wrapper | AGP | compileSdk / targetSdk | minSdk |
| --- | --- | --- | --- | --- |
| 17+ | 9.6.0 | 9.x | 36 | 26 |

```bash
./gradlew assembleDebug      # 调试包
./gradlew assembleRelease    # 发布包
```

签名按 `local.properties` → 环境变量 → debug 签名的顺序取。推荐写在 `local.properties`（已在 `.gitignore` 里，口令不进仓库；路径用正斜杠）：

```properties
release.storeFile=/absolute/path/to/your.keystore
release.storePassword=密钥库口令
release.keyAlias=别名
release.keyPassword=私钥口令
```

不要开启 R8：容器会把模块 dex 加载进宿主 ClassLoader，混淆后的短类名会和容器自己的类撞名，运行时直接 `NoSuchMethodError`。

## 项目结构

```text
app/src/main/
├── assets/
│   ├── channel_catalog.json      # 渠道目录（49 款游戏）
│   └── xposed_init               # Xposed 入口声明
├── java/cn/ratwl/androidloginios/
│   ├── bridge/                   # iOS 登录（回环服务、种子写入、桥活动探测）
│   ├── channel/                  # 渠道服（10 家 Provider、账号存储、目录）
│   ├── proxy/                    # 本地 MPay 代理、悬浮窗、日志
│   ├── core/                     # 运行环境检测、配置、文件日志
│   ├── xposed/                   # 注入入口与各 Hook
│   └── ui/                       # 纯平台 View 界面
└── res/                          # 图标、品牌矢量图与页面资源
```

## 已知限制

- iOS 登录桥只适用于网易官服账号，且游戏必须导出 `GMWebviewActivity`。
- 代理冷启依赖游戏导出 `UniDeepLinkActivity`（或可探测的深链 Activity）。
- 渠道接口由各厂商提供，可能随策略变化。
- 面具分支的真机注入尚未硬件验证；元萝卜在 Android 16/17 上不可用，原因在容器引擎。

## 致谢与许可

- [`Naptila/netease-ios`](https://github.com/Naptila/netease-ios)：`bridge/`、`channel/`、`proxy/` 基于其 Java 移植，界面与图标也参考了上游设计；渠道配置已对齐 v2.2.0。
- [`Naptila/netease-mumu`](https://github.com/Naptila/netease-mumu)：MuMu 伪装思路与两个固定常量（`netease.mumu2_free_dev`、`V417IR`）。
- 本项目为 GPL-3.0 衍生作品，同样以 GPL-3.0 发布，见 [LICENSE](LICENSE)。分发修改版本时需保留原始版权声明并开源。

## 免责声明

本项目仅供个人跨平台游玩**本人合法持有**的游戏账号及技术学习交流使用。不修改游戏客户端文件，不拦截或收集账号密码与登录凭据。使用前请自行确认符合对应游戏的用户服务协议；因使用本工具产生的一切后果由使用者承担。

本项目不是网易官方产品。文档和界面里的「网易」标识、游戏画面及截图版权归相应权利人所有，截图已裁去账号 UID 等个人信息。
