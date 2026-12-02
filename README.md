# 定时停止（Android）

一个本地运行的 Android MVP：选择一个或多个桌面应用，为每个应用建立独立倒计时，到点后发送 Android force-stop 命令。任务可分别调整或移除。停止后仍可手动重新打开，不会设置应用屏蔽或使用限制。

## 界面预览

<p align="center">
  <img src="screenshots/tasks.png" alt="定时任务页面" width="30%">
  <img src="screenshots/apps.png" alt="选择应用页面" width="30%">
  <img src="screenshots/settings.png" alt="执行方式与设置页面" width="30%">
</p>


## 执行模式

- **Shizuku（默认）**：需要单独安装并启动 Shizuku，再授予本应用 Shizuku 权限。未 Root 的 Android 11+ 手机可按 Shizuku 指引使用无线调试启动；重启手机后通常要重新启动 Shizuku。
- **Root**：设备需已 Root，并安装 Magisk、KernelSU 等 Root 管理器。选择此模式后，在 Root 授权弹窗中允许“定时停止”。

## 使用方法

1. 安装并启动本应用。
2. 先准备 Shizuku 或 Root 权限，再点“检查 / 授权当前模式”。
3. 底部“任务 / 应用 / 设置”既可点按切换，也可在页面内容区左右滑动切换。在“应用”页勾选需要停止的应用（最多同时安排 32 个）；首次进入时会后台加载列表，右上角“刷新”可查找刚安装的应用；点已选摘要可以移除误选项。
4. 回到“任务”页设置时、分、秒并添加。所选应用会各自建立一条定时（刚添加时长相同）；Android 12 及以上首次使用时，按提示允许“闹钟和提醒”权限。
5. 在“应用独立定时”列表中，可查看每项剩余时间，使用“调整时间”单独重新倒计时，或用“移除”只取消该应用的计划。页面和常驻通知会更新倒计时与停止进度；“取消全部定时”会清除尚未执行的计划。

## 架构现状

项目采用轻量原生 Java 结构，按 Android 生命周期与职责分开核心流程：

- `MainActivity` 负责页面组装、交互反馈、权限流程与前台界面状态；页面切换由 `ViewPager2` 驱动，底部导航与左右滑动共用同一选中状态。
- `StaticPageAdapter` 只负责把固定的三个页面交给分页容器；`LaunchableAppsRepository` 单独负责向 `PackageManager` 查询可启动应用，调用方在后台线程加载，避免阻塞首屏。
- `TimerService` 作为前台服务维护独立倒计时、通知和到点执行；`ScheduledTask` 保存每个应用的任务数据，`StopCommands` 集中校验包名并构造停止命令；Shizuku 用户服务位于 `privileged/PrivilegedStopperService`。

这是适合当前 MVP 的职责分层，但还不是完整 MVVM / Clean Architecture：`MainActivity` 仍比较大，承载多个页面与权限协调；`TimerService` 也同时处理调度、通知和执行编排。后续若继续扩功能，建议按风险分阶段把页面视图、权限协调器、任务仓库和执行后端拆开，并为状态转换与调度逻辑增加测试；当前不做整套架构迁移，避免一次性改动影响已验证的 Root / Shizuku 定时行为。

## 构建与正式发布

需要 JDK 17 或更新版本，以及 Android SDK（compile SDK 35）。

- 日常调试：`build.ps1`，输出 `app/build/outputs/apk/debug/app-debug.apk`。
- 正式签名包：如果还没有正式签名密钥，可在 PowerShell 中运行 `keytool -genkeypair -v -keystore "$env:USERPROFILE\autoclose-release.jks" -alias autoclose -keyalg RSA -keysize 4096 -validity 10000`，按提示创建密钥；文件放在项目目录之外。然后运行 `./build-release.ps1`（本项目默认写入 `worlt/AutoClose` 更新源）。如果本机已有受 Windows 当前账户保护的签名配置，脚本会自动读取；否则安全提示输入密钥信息。脚本运行单元测试、Release lint 和 Release 构建；签名包输出到 `app/build/outputs/apk/release/app-release.apk`。
- Release 签名密钥必须长期保密并另行备份。此电脑上的自动签名配置使用 Windows 当前账户加密，重装系统或换账户前需准备好密钥和口令备份。以后所有升级包都必须继续使用同一密钥；密钥丢失后，已安装的用户将无法通过应用内更新升级。
- 如果设备当前安装的是以前的 Debug 包，而正式版改用新的 Release 签名，Android 会因签名不同拒绝覆盖。首次安装正式版前需要卸载旧 Debug 版（会清除本机应用数据）。从首个 Release 开始，持续使用同一 Release 密钥升级即可保留应用数据。

### GitHub 应用内更新

设置页的“检查 GitHub 更新”使用公开 GitHub 仓库的最新稳定 Release。Release 需要有版本标签（例如 `v1.0.2`）和一个 APK 附件；APK 的 `versionName` 应与标签一致，且 `versionCode` 必须高于已发布版本。检查时不需要 GitHub Token，也不支持私有仓库。

正式包默认连接公开仓库 [`worlt/AutoClose`](https://github.com/worlt/AutoClose)。更新器会在后台访问 GitHub Releases、下载 Release APK、校验 SHA-256（GitHub 提供时）、包名、版本号与签名，然后交给 Android 系统显示用户确认安装。应用不会静默安装，也不会绕过 Android 的安装权限设置。

首次安装正式版前，请注意 Debug 包和正式签名包使用不同签名，Android 会拒绝直接覆盖安装；卸载 Debug 包会清除本机应用数据。从首个正式版开始，后续升级须始终使用同一个正式签名密钥。

## 重要限制

- 执行方式卡片同时显示 Shizuku 连接/授权状态与 Root 检查结果；Root 需要手动点检查才能验证，避免启动应用时突然弹出 Root 授权。倒计时结束后，页面和通知栏会显示正在停止的阶段与当前应用进度，完成后按应用列出执行结果。
- Shizuku 到点后优先启动用户服务；若 10 秒内未连接，会自动改用 Shizuku shell 进程执行，并在结果中保留连接故障原因。通知栏倒计时由系统倒数计时显示，切到后台仍会继续走动。

- 定时任务由前台服务、常驻通知和 Android 精确闹钟共同维护；Android 12 及以上需允许“闹钟和提醒”特殊权限，系统会在到点时唤醒任务。手动强行停止本应用或重启手机会中断任务。Shizuku 无线调试模式重启后也需重新启动 Shizuku。
- Android 厂商可能会限制后台服务。若倒计时期间系统杀掉本应用，请将本应用加入系统的电池/后台运行白名单。
- 强停会立即结束所选应用进程，可能造成未保存内容丢失；个别系统/厂商应用可能拒绝强停或被系统重新启动。
- 本应用只列出桌面可启动的应用；权限检查、启动任务和取消任务都在本机完成，不上传应用列表。

## 安全设计

- 每次添加任务都显示目标应用、倒计时时长和数据丢失提醒，并要求用户确认；单项调整会再次安排该应用的执行时间。
- Shizuku / Root 是用户显式选择的执行方式；无权限时不会尝试越权。
- 包名会按 Android 包名格式校验后才传给命令执行器，命令参数不来自任意文本输入。
- 内置单元测试覆盖包名校验与命令参数构造。
