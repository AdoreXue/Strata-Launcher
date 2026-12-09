# 模块与横屏页面清单

本仓库只有三个 Gradle 模块（`app-ui` / `core-host` / `overlay`）。运行时内核 Strata 在另一个仓库，以两份 release 资产
（`strata-native-arm64-v8a.zip`、`strata-lwjgl-3.3.1-arm64-v8a.zip`）与公开头文件被引入，不是本仓库的模块。

## 进程内分层

```
app-ui (APK)
  ├─ MainActivity ── NavigationRail + 4 Fragment
  ├─ LaunchProgressActivity（横屏全屏，持有游戏 Surface）
  ├─ di/AppContainer（手写对象图，进程级单例）
  └─ LaunchCoordinator（应用级会话观察者：起停悬浮窗、回落启动器）

core-host (library)
  ├─ model/    GameVersion, GameLoader, AccountRef, RendererPath, LaunchConfig, LaunchStage, LaunchState
  ├─ backend/  StrataBackend（接口）, NativeStrataBackend（真实现，经 JNI 调内核 C ABI）, PlaceholderStrataBackend（兜底占位）
  ├─ runtime/  StrataRuntime（唯一状态机）
  ├─ versions/ VersionRepository + PlaceholderVersionRepository
  ├─ settings/ LauncherSettings + SharedPreferencesLauncherSettings
  └─ account/  AccountStore

overlay (library)
  ├─ GameOverlayService（前台服务，specialUse）
  ├─ OverlayWindowHost（TYPE_APPLICATION_OVERLAY + SurfaceView）
  └─ OverlaySurfaceRenderer（HandlerThread，仅在 surface 创建/尺寸变化时画一帧）
```

## 页面清单（横屏）

| 页面 | 布局 | 分栏 | 职责 | 边界 |
| --- | --- | --- | --- | --- |
| 主页 `HomeFragment` | `fragment_home`（水平 `LinearLayout`） | 左 40% 版本列表 / 右 60% 详情 | 版本列表、选中态、详情（名称/加载器/游戏版本/上次游玩/模组数）、启动按钮、管理入口 | 不碰文件系统；启动只调 `StrataRuntime.launch()` |
| 账户 `AccountsFragment` | `fragment_accounts` | 左 45% 当前账户 / 右 55% 操作 | 展示当前账户、微软登录入口（占位）、离线名称切换 | 不存令牌；微软流程交给 Strata |
| 下载 `DownloadsFragment` | `fragment_downloads` | 50% / 50% 两个面板 | 版本下载、模组/资源下载入口（占位） | 不实现下载器 |
| 设置 `SettingsFragment` | `fragment_settings` | 左 32% 分类 / 右 68% 卡片 | Java 版本、内存、渲染器路径 A/B、悬浮窗开关与授权、存储访问（所有文件访问） | 只写 `LauncherSettings` 或打开系统授权页，不直接改运行时 |
| 启动 `LaunchProgressActivity` | `activity_launch_progress` | 全屏（Surface + 居中进度） | 交出 Surface、显示阶段与百分比、取消、结果 | 运行后不刷新任何 View；不持有帧循环 |

## 导航

`LauncherDestination` 枚举（`HOME / ACCOUNTS / DOWNLOADS / SETTINGS`）与 `res/menu/nav_rail.xml` 一一对应；
`MainActivity` 把 `NavigationRail` 选中项映射成 `replace()` 的 Fragment，并保存当前目的地到 `onSaveInstanceState`。

## 边界与纪律

- `app-ui` 只依赖 `core-host` 与 `overlay` 的公开 API，不出现 JNI、`System.loadLibrary`、JVM 参数拼装
- `core-host` 不依赖 Android UI（只用 `Context` 读 SharedPreferences）
- 悬浮窗不随宿主方向变化，`SurfaceView` 按横屏比例布局
- 存储访问：设置页的「存储访问」分类显示实例目录与授权状态；Android 11+ 跳 `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`（降级 `ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION` → 应用详情页），API 26–29 请求传统读写权限
- 游戏结束：`GameOverlayService` 立刻 `stopSelf()` 并 `removeView`，释放 Surface 与渲染线程
