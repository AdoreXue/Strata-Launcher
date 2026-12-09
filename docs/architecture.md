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

### M3 的内核接口（ABI 1.0.0，已定稿）

```c
#define STRATUM_LAUNCH_DESC_VERSION 1u

typedef struct stratum_launch_desc {
    uint32_t           struct_size;    /* 调用方填 sizeof */
    uint32_t           desc_version;   /* STRATUM_LAUNCH_DESC_VERSION */
    const char*        main_class;
    const char* const* argv;           /* 传给 main 的 String[]，可为 NULL（argc 须为 0） */
    uint32_t           argc;
    uint32_t           flags;          /* 保留，填 0 */
    const char* const* prop_keys;
    const char* const* prop_values;
    uint32_t           prop_count;
    uint32_t           reserved0;
} stratum_launch_desc;

STRATUM_API stratum_status stratum_jvm_run_main_args(const stratum_launch_desc* desc,
                                                    int32_t* out_exit_code);
```

- 返回值是 `stratum_status`（0 = `STRATUM_OK`）；退出码走 `*out_exit_code` 而不是返回值。
- 属性在调用 `main` 之前由内核用 `System.setProperty` 逐个写入（等价 `-Dk=v`），内核**不猜任何默认值**。
- `main` 抛异常时内核 `ExceptionDescribe` + `ExceptionClear` 后返回错误码，并在 `*out_exit_code` 写非 0。
- `stratum_jvm_run_main` 保留，等价于 `argc = 0`、`prop_count = 0`。
- 原生库目录由**启动器**决定：游戏进程自己 dlopen 的 `liblwjgl.so` / `libGL.so` / `libglfw.so` /
  `libopenal.so` 通常就在 `nativeLibraryDir`，于是传
  `java.library.path = <nativeLibraryDir>`、`org.lwjgl.librarypath = <nativeLibraryDir>`、
  `org.lwjgl.opengl.libname = libGL.so`；若原生库改为 assets 解压目录，则该目录必须对 app 可读。

启动器侧的对应实现（已落地，M1 阶段即为占位）：

- `core/model/LaunchDescriptor.kt`：`stratum_launch_desc` 的一比一 Kotlin 投影
  （`mainClass` / `argv` / `properties`；`struct_size`、`desc_version`、`flags`、`reserved0`
  由 JNI 层填，不在模型里）。
- `core/launch/MinecraftLaunchArguments.kt`：由 `LaunchConfig` + 路径拼出 `argv` 与属性表，
  离线账号带 `--accessToken 0`、`--uuid 0`、`--userType legacy`。
- `StrataBackend.runMain(descriptor): Int`：阻塞调用，返回退出码；`PlaceholderStrataBackend`
  只做参数校验并返回 0，真实实现是 JNI 调 `stratum_jvm_run_main_args`。

启动器侧仍要做的：

1. `StrataRuntime` 在 `AwaitingSurface` 之后把 `runMain` 放到后端工作线程执行，退出码收敛成
   `LaunchState.Exited`（当前占位路径用的是 `startSession` / `attachSurface`，等内核给出
   commit id 与符号清单后接线）。
2. 闭环验收：点启动 → 进度页 → 游戏 Surface 出现 → **看到 1.0 主菜单** → 退出码回到启动器。

### 实例扫描与 classpath（已落地）

内核侧对 classpath 位置已定案：**它不属于 `stratum_launch_desc`**，而在 `stratum_jvm_config` 的
`class_path` 字段里（等价 `-Djava.class.path`，`:` 分隔），由 `stratum_jvm_boot(cfg)` 在
`JNI_CreateJavaVM` 时一次性吃入，VM 起来后不可再改。于是启动闭环是两段：
`stratum_jvm_boot(cfg)` → `stratum_jvm_run_main_args(desc)`。

启动器侧负责把 `class_path` 拼出来，代码在 `core-host` 的 `core/game` 包：

| 文件 | 职责 |
| --- | --- |
| `game/GameDirectory.kt` | 实例根目录的只读视图（`versions/`、`libraries/`、`assets/`）；`instanceIds()` 按版本号倒序，缺 json 且缺客户端 jar 的目录跳过 |
| `game/VersionManifest.kt` | 解析 `versions/<id>/<id>.json`：`mainClass`、`assetIndex.id`、`libraries[]`（优先 `downloads.artifact.path`，缺失时按 Maven 坐标推导）、`inheritsFrom` |
| `game/ClasspathBuilder.kt` | 组装 classpath：`libraries/**/*.jar`（按路径排序）→ 客户端 jar → 运行时 jar（LWJGL 放最后），去重、跳过不存在的文件 |
| `game/GameScanner.kt` | 把磁盘状态投影成主页行（加载器由实例 id 推断、模组数 `mods/*.jar`、是否已安装） |
| `json/Json.kt` | 手写 JSON 解析器，避免为一个 manifest 引入依赖 |
| `versions/FileVersionRepository.kt` | 在 IO 线程扫描，结果进 `StateFlow`；扫描进行中重复调用直接复用 |
| `launch/LaunchPlan.kt` | 一次启动所需的全部输入：`classPath`（喂 `stratum_jvm_boot` 的 config）+ `descriptor`（喂 `stratum_jvm_run_main_args`）+ 目录与 assetIndex |
| `launch/LaunchPlanBuilder.kt` | `LaunchConfig` + 磁盘 → `LaunchPlan`，失败时给出可读原因（config 不完整 / 缺客户端 jar / 缺 assetIndex / classpath 为空） |

`--assetIndex` 从实例 json 读（1.20.1 为 `5`），不再写死。实例根默认
`/storage/emulated/0/Strata/.minecraft`（`GameDirectory.DEFAULT_ROOT_PATH`），目录不存在时主页
退回占位列表，第一次进入游戏目录后自动切换成真实扫描（`AppContainer` 里二选一）。

约束：core-host 只允许调用 Strata 的 C ABI 函数表；插件 ABI 是 `stratum_plugin_query`
（版本 `1.0.0`），启动器**不** dlsym 插件内部符号，也不直接 `System.loadLibrary` 游戏库。
