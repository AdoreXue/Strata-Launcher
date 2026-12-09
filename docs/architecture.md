# 架构

## 分层与依赖方向

```
        app-ui  ──────┐
           │          │
           │          ▼
           │       overlay
           ▼
       core-host  ──────►  (Strata 运行时内核，外部 repo)
```

- `app-ui` 可以依赖 `core-host` 与 `overlay` 的公开 API；反向依赖为零。
- `core-host` 不认识任何 View、Fragment、Drawable；只用 `Context` 读 SharedPreferences。
- `overlay` 独立于 `core-host`：它只被 `app-ui/LaunchCoordinator` 通过 `start()/stop()` 驱动。
- 后端（JVM / Surface / GL / 插件）全部在 Strata 仓库；本仓库对它的唯一接触面是 `core-host` 里的
  `StrataBackend` 接口。当前实现是 `PlaceholderStrataBackend`（模拟进度、模拟 Surface、模拟退出）。

## 启动时序（第一版，后端为占位）

```
HomeFragment            StrataRuntime        StrataBackend        LaunchProgressActivity
    │ 点击启动                │                     │                        │
    ├── launch(config) ──────►│                     │                        │
    ├── startActivity(progress, versionName) ──────────────────────────────►│
    │                        ├── prepare(config) ─►│                        │
    │                        │◄── Progress(stage,pct) ─┤                    │
    │                        │  (state = Preparing) ───────────────────────► 显示百分比
    │                        │◄── SurfaceAccepted ────┤                    │
    │                        │  (state = AwaitingSurface) ─────────────────► 产出 Surface
    │                        │◄── attachSurface(surface) ───────────────────┤
    │                        │  (state = Running) ────────────────────────► 退后台 / 保 Surface
    │                        │                     │◄── SessionEnded(exitCode)│
    │                        │  (state = Exited) ─────────────────────────► 结果面板
    └── LaunchCoordinator 收敛：Running → 起悬浮窗；Exited/Failed → 停悬浮窗 + 拉回启动器
```

关键纪律：`StrataRuntime.state` 是唯一的对外状态出口（`StateFlow<LaunchState>`）；
会话进入 `Running` 之后 `app-ui` 不再更新任何 View、不留动画/定时器/轮询。

## 状态机

| 状态 | 触发 | 对外表现 |
| --- | --- | --- |
| `Idle` | 初始 / `reset()` | 主页可点启动 |
| `Preparing(stage, percent)` | `launch()` 后首帧进度 | 进度页显示百分比 |
| `AwaitingSurface` | 准备完成，等待 UI 交出 Surface | 进度页转不确定进度 |
| `Running(versionId)` | `attachSurface()` 成功 | 进度页退场（退后台或纯 Surface） |
| `Exited(versionId, exitCode)` | `SessionEnded` | 结果面板 / 回到启动器 |
| `Failed(message)` | `Failed` 或配置非法 | 结果面板显示错误 |

## 里程碑

### M1 — 骨架与横屏启动器 UI（本仓库当前进度）

全横屏、单 Activity + NavigationRail、四页分栏、状态收敛、CI 出 debug APK。
后端为占位实现，点启动能走完 Preparing → AwaitingSurface → Running → Exited 全流程。

### M2 — 真实数据与悬浮窗

- `StrataBackend` 接上 Strata 的 C ABI 函数表（符号前缀 `stratum_`）。
- 版本列表换成磁盘上的真实实例；下载管线由 Strata 提供事件。
- 悬浮窗从占位一帧改为真实 Surface 转发。

### M3 — 真启动 Minecraft 1.20.1 到主菜单（硬里程碑）

启动闭环由本仓库负责，Strata 内核只提供能力，本仓库不写任何内核代码、不改
`strata-runtime` 仓库。

前置事实：

- 用户机器上已有游戏目录 `/storage/emulated/0/Strata/.minecraft/`：原版 1.20.1，
  assets 约 633 MB 齐全，离线账号；但 `libraries/` 里**没有** `org/lwjgl/` 的 jar。
- LWJGL 3.3.1 的 Java jar 与 Android arm64 原生库由内核/资产侧提供并打包，启动器只负责
  把它们拼进 classpath 与 JVM 参数。
- 内核侧计划提供可传 `String[] args` 与系统属性（`-Dorg.lwjgl.*`、`java.library.path`、
  `gameDir` 等）的 C ABI 入口 `stratum_jvm_run_main_args`。

启动器侧要做的事：

1. 在 `StrataBackend` 上增加参数化启动入口的**占位实现 + `TODO(strata)`**，签名按
   "args 数组 + 属性表" 建模，先不吃内核真实实现。
2. 组装 classpath：`libraries/**/*.jar` + 客户端 jar + LWJGL 3.3.1 jar；缺 `org/lwjgl/`
   时先以"由内核补齐"为前提写 TODO，不在启动器里下载或打包原生库。
3. 组装 JVM 参数：`-Djava.library.path=<内核给出的原生库目录>`、`-Dorg.lwjgl.librarypath` 等，
   内存与 Java 版本来自设置页的 `LaunchConfig`。
4. 主类与参数：`net.minecraft.client.main.Main`，`--gameDir`、`--assetsDir`、`--assetIndex`、
   `--version`、`--accessToken`（离线占位）、`--username`。
5. 闭环验收：点启动 → 进度页 → 游戏 Surface 出现 → **看到 1.0 主菜单** → 退出码回到启动器。

约束：core-host 只允许调用 Strata 的 C ABI 函数表；插件 ABI 是 `stratum_plugin_query`
（版本 `1.0.0`），启动器**不** dlsym 插件内部符号，也不直接 `System.loadLibrary` 游戏库。
