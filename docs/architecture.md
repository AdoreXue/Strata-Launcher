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

### M3 的内核接口（ABI 0.3.0，已定稿）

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

### 内核 C ABI 导出面（libstrata.so，0.3.0）

内核从 0.3.0 起在 `.dynsym` 里直接导出 C ABI（不再只有 `Java_top_next_strata_*`），
所以启动器的包名不同也能用。加载方式：`System.loadLibrary("strata")`。

导出符号：`stratum_runtime_init` / `stratum_runtime_shutdown` / `stratum_runtime_caps` /
`stratum_jvm_boot` / `stratum_jvm_run_main` / `stratum_jvm_run_main_args` /
`stratum_jvm_get_info` / `stratum_jvm_shutdown` / `stratum_runtime_abi_string`（返回 `"0.3.0"`）。

调用顺序：`stratum_runtime_init`（一次）→ `stratum_jvm_boot`（一次，classpath 在这里定死）→
`stratum_jvm_run_main_args`（可多次；同一进程里要重新启动，需先 `stratum_jvm_shutdown` 再 boot）。

`stratum_status`：0 成功；负数码 `-1` invalid_arg、`-2` not_initialized、`-3` already_initialized、
`-4` unsupported、`-5` io、`-7` abi_mismatch、`-9` platform、`-12` invalid_handle。
退出码只走 `*out_exit_code`。

```c
typedef struct stratum_runtime_config {   /* sizeof = 48 */
    uint32_t size;                  /* 必须填 sizeof */
    const char* native_library_dir; /* APK nativeLibraryDir */
    const char* files_dir;
    const char* cache_dir;
    int32_t api_level;              /* Build.VERSION.SDK_INT */
    stratum_log_fn log_sink;        /* 可 NULL，走 android log */
} stratum_runtime_config;

typedef struct stratum_jvm_config {       /* sizeof = 48 */
    uint32_t size;
    const char* jre_dir;            /* 解压后的 JRE 根目录 */
    const char* class_path;         /* -Djava.class.path，可 NULL */
    char* const* vm_args;           /* 额外 -X/-D，可 NULL */
    uint32_t vm_arg_count;
    int32_t max_heap_mb;            /* <=0 用 JVM 默认 */
    int32_t initial_heap_mb;
    int32_t active_processors;
} stratum_jvm_config;

typedef struct stratum_caps {             /* sizeof = 340 */
    uint32_t size;
    int32_t api_level, has_adpf, gl_es_major, gl_es_minor;
    char renderer[128];
    char vendor[128];
    char gl_version[64];
} stratum_caps;
```

（`stratum_launch_desc` 见上节，sizeof = 56。）

启动器侧的对齐要点：

| 项 | 约定 |
| --- | --- |
| 库 | `libstrata.so` 随 APK 的 `jniLibs` 提供；`System.loadLibrary("strata")` 在 `core-host` 内完成，`app-ui` 不碰 |
| 桥接 | 自建薄 JNI 层（`core-host/src/main/cpp`）：`dlsym` 取 C ABI 函数指针，避免在不同包名下依赖 JNI 命名 |
| 属性 | 内核只按调用方给的值 `System.setProperty`，不猜默认值；`java.library.path`、`org.lwjgl.librarypath`、`org.lwjgl.opengl.libname`、`java.io.tmpdir` 全部由启动器填 |
| JRE | 当前没有内核侧通用提取器：启动器需把 JRE 解压到 `filesDir` 下固定目录再传 `jre_dir`，失败要有可读错误 |

### JNI 桥（`core-host/src/main/cpp`）

`libstrata.so` 只导出 C 符号，JVM 不能直接调用；我们自己出一个薄桥，把 Kotlin 的 `external fun`
转发到 dlsym 拿到的函数指针。这样构建时不需要 `libstrata.so` 或 import library，也不依赖包名。

桥自己的入口符号却**确实**依赖包名：`StrataNative` 位于 `com.strata.launcher.core.jni`，所以每个
`external fun nativeXxx` 对应 `Java_com_strata_launcher_core_jni_StrataNative_nativeXxx`。改包名时
必须成对改 Kotlin 声明与 C++ 函数名，缺一个就是运行期 `UnsatisfiedLinkError`（编译期不会报）。

| 文件 | 职责 |
| --- | --- |
| `cpp/include/strata/{strata.h,plugin.h}` | 内核仓库原样拷贝的公开头文件（ABI 0.3.0），不再自己维护镜像；`strata_jni.cpp` 里 `static_assert` 校验 `stratum_runtime_config` 48 / `jvm_config` 48 / `launch_desc` 56 / `caps` 340 字节，布局漂移直接编译失败 |
| `cpp/strata_jni.cpp` | `Java_com_strata_launcher_core_jni_StrataNative_*` 入口：`dlopen("libstrata.so", RTLD_NOLOAD)` + `dlsym` 取 `stratum_runtime_init` / `stratum_jvm_boot` / `stratum_jvm_run_main_args` / `stratum_jvm_shutdown` / `stratum_runtime_abi_string`；JNI 字符串与数组在调用期间保持存活，退出码经 `IntArray` 回传 |
| `cpp/CMakeLists.txt` | 只编 `libstrata_jni.so`，链接 `log` 与 `dl`；`abiFilters` 目前只开 `arm64-v8a` |
| `core/jni/StrataNative.kt` | Kotlin 门面：先 `System.loadLibrary("strata")` 再 `System.loadLibrary("strata_jni")`；库缺失时所有调用返回 `LIBRARY_MISSING(-100)` 而不抛异常 |
| `core/jni/StrataStatus.kt` | `stratum_status` 常量与可读描述；桥自己补 `-100` 库缺失、`-101` 符号缺失 |
| `core/jni/StrataJvmApi.kt` / `StrataJvmSession.kt` | 可替换的阻塞调用接口 + 生命周期校验器（见下节），让顺序规则可单测而不需要 `.so` |
| `core/jre/JreInstaller.kt` / `TarExtractor.kt` | 首次启动下载 `.tar.xz`（size → sha256 → 解压），解到 `filesDir/jre/<version>`，标记文件记录版本身份；tar 读取器只支持 USTAR 必需子集，拒绝越界路径 |

### JVM 生命周期与调用顺序（core-host 侧）

ABI 对调用顺序有硬性要求，所以顺序状态不放给各个调用方自己记：`core/jni/StrataJvmApi` 是可替换实现的阻塞式
接口（`StrataNative` 是生产实现），`core/jni/StrataJvmSession` 持有 `runtime_init` / `jvm_boot` 状态并统一
做前置校验，返回的仍是 ABI 自己的 `stratum_status` 词汇。

| 顺序 | 调用 | 违反时 |
| --- | --- | --- |
| 1 | `ensureRuntime(config)` → `stratum_runtime_init`，进程内只一次 | 重复调用是幂等 no-op，返回 `STRATUM_OK` |
| 2 | `boot(config)` → `stratum_jvm_boot`，classpath 在这一步定死 | 未 init 返回 `STRATUM_E_NOT_INITIALIZED`；已 boot 返回 `STRATUM_E_ALREADY_INITIALIZED` |
| 3 | `runMain(descriptor)` → `stratum_jvm_run_main_args`，可多次，阻塞到 `main` 返回 | 未 boot 直接返回 `RunMainResult(NOT_INITIALIZED, NO_EXIT_CODE)`，不惊动内核 |
| 4 | `shutdown()` → 先 `stratum_jvm_shutdown` 再 `stratum_runtime_shutdown` | 可重复调用；`jvm_shutdown` 失败时保留已 boot 状态，便于诊断 |

所有调用都是阻塞的，`runMain` 一直阻塞到 `main` 返回，因此必须放在 worker 线程；主线程只消费状态。

### 启动编排（NativeStrataBackend，已落地）

`core/backend/NativeStrataBackend` 是 `StrataBackend` 的真实实现，把前面几块串起来，顺序固定：

| 阶段 | 动作 | 失败时 |
| --- | --- | --- |
| `prepare` | 校验配置与实例目录 → 安装/复用 JRE → `LaunchPlanBuilder` 拼 classpath 与 descriptor | 发 `Failed(可读原因)` 并返回 false，不触碰内核 |
| 等待 Surface | 什么都不做（不提前 boot，避免 VM 空转） | — |
| `attachSurface` | 发 `SurfaceAccepted` → worker 线程 `ensureRuntime` → `boot`（classpath、堆大小）→ `runMain` | 发 `Failed("stratum_jvm_boot: …")` 等，带状态码名 |
| 结束 | `main` 返回 → 发 `SessionEnded(exit_code)` → `shutdown` | 状态非 OK 时发 `Failed`，同样收尾 |

堆口径：`max_heap_mb = config.memoryMegabytes`，`initial_heap_mb = 一半`；`active_processors` 交给内核默认。
全部调用在 `Dispatchers.IO`，`events` 是 `MutableSharedFlow`（容量 16），只发低频事件。

### 存储访问

实例根 `/storage/emulated/0/Strata/.minecraft` 在应用沙箱外：清单声明
`MANAGE_EXTERNAL_STORAGE`（Android 11+）与 `READ/WRITE_EXTERNAL_STORAGE`（`maxSdkVersion` 32 / 29）。
设置页「存储访问」分类显示实例目录与授权状态，并通过
`ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` → `ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION`
→ 应用详情页逐级降级打开；API 26–29 走传统运行时权限。未授权时主页停在占位列表。

### 启动日志与内核 log sink（已落地）

「点启动没反应」这类现场无法靠 logcat 复现，所以每次启动都留一份可导出的追踪文件。

| 组件 | 位置 | 职责 |
| --- | --- | --- |
| `LaunchTrace` | `core-host/.../core/log/` | 一次启动一个文件 `filesDir/logs/launch-yyyyMMdd-HHmmss.log`，逐行 `时间 [tag] 消息` 并立即 flush；可选镜像到 `/sdcard/Strata/logs/launcher.log`（无权限时静默跳过，30s 退避重试）；`log(tag, msg, throwable)` 把栈逐行写成 `[stack]` |
| `strata_jni.cpp` 的 `kernelLogSink` | `core-host/src/main/cpp/` | 填进 `stratum_runtime_config.log_sink`（不再是 NULL），内核 native 日志落同一个文件；`FILE*` + `std::mutex` 保证跨线程安全，每行 `fflush`；同时仍写 logcat |
| `StrataNative.startFileLog(path)` | `core-host/.../core/jni/` | `Java_..._nativeStartFileLog` 打开/轮转桥的日志文件，失败返回 `LOG_FILE_UNAVAILABLE (-102)` |
| `LaunchLogSharer` | `app-ui/.../ui/common/` | 用 `FileProvider`（`${applicationId}.fileprovider` + `res/xml/file_paths.xml`）把最新日志交给分享面板 |

记录范围：点击启动（版本 id / 内存 / 渲染器 / 账号类型 / 当前状态）、每次 `LaunchState` 迁移及原因、
`prepare` 各阶段、`stratum_runtime_init` / `stratum_jvm_boot` / `stratum_jvm_run_main_args` 的返回码与 `abi` 版本、
异常栈。设置页「存储访问」分类底部有开关（默认开）与「导出启动日志」按钮。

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
| `game/ClasspathBuilder.kt` | `resolve` 按 manifest 逐个解析：本地 `libraries/<path>` 在就用；缺文件时按同名 jar 到运行时 jar 里替代；顺序 = 实例 libraries → 替代项 → 客户端 jar → 未被引用的运行时 jar，每步决定写进 `LaunchPlan.notes`。`entries` 保留旧的纯扫描口径给简单用例 |
| `game/LwjglAssetSource.kt` | 打包进 APK 的 LWJGL：`AssetManagerLwjglAssetSource` 读 `assets/lwjgl/jars`，`LwjglAssetInstaller` 首次启动复制到 `filesDir/lwjgl/jars` 并按 `MANIFEST.json` 校验 size/sha256，标记文件记住清单；`LwjglPackInstaller` 保留为磁盘 pack 的回退 |
| `game/GameScanner.kt` | 把磁盘状态投影成主页行（加载器由实例 id 推断、模组数 `mods/*.jar`、是否已安装） |
| `json/Json.kt` | 手写 JSON 解析器，避免为一个 manifest 引入依赖 |
| `versions/FileVersionRepository.kt` | 在 IO 线程扫描，结果进 `StateFlow`；扫描进行中重复调用直接复用 |
| `launch/LaunchPlan.kt` | 一次启动所需的全部输入：`classPath`（喂 `stratum_jvm_boot` 的 config）+ `descriptor`（喂 `stratum_jvm_run_main_args`）+ 目录与 assetIndex |
| `launch/LaunchPlanBuilder.kt` | `LaunchConfig` + 磁盘 → `LaunchPlan`，失败时给出可读原因（config 不完整 / 缺客户端 jar / 缺 assetIndex / classpath 为空） |

`--assetIndex` 从实例 json 读（1.20.1 为 `5`），不再写死。实例根默认
`/storage/emulated/0/Strata/.minecraft`（`GameDirectory.DEFAULT_ROOT_PATH`），目录不存在时主页
退回占位列表，第一次进入游戏目录后自动切换成真实扫描（`AppContainer` 里二选一）。

### LWJGL 的两种形态：Java jar 进 assets，原生库进 jniLibs

LWJGL 需要六份 Java 模块（lwjgl、lwjgl-glfw、lwjgl-opengl、lwjgl-stb、lwjgl-tinyfd、lwjgl-openal）
和五份 arm64 原生库（`liblwjgl.so`、`liblwjgl_opengl.so`、`liblwjgl_stb.so`、`liblwjgl_tinyfd.so`、
`libopenal.so`）。两者去向不同，原因是 Android 的装载语义：

| 产物 | 去向 | 原因 |
| --- | --- | --- |
| `.jar` | `app-ui/src/main/assets/lwjgl/jars/`，首次启动复制到 `filesDir/lwjgl/jars` | JVM 的 classpath 只认文件路径，读不了 APK 内的 assets |
| `.so` | `app-ui/src/main/jniLibs/arm64-v8a/`，`extractNativeLibs=true` | LWJGL 的 `Library.loadNative` 自己按 `java.library.path` 拼绝对路径 `dlopen`；只有 legacy packaging 会把 `.so` 解成 `nativeLibraryDir` 里的真实文件 |
| 内核的 `libstrata.so` / `libGL.so` / `libglfw.so` | 同一个 `jniLibs/arm64-v8a/` | 同一目录即同一份 `java.library.path`；`org.lwjgl.opengl.libname=libGL.so` 因此落到内核的 GL 层，GLFW 调用落到内核的兼容层 |

于是 `java.library.path` 与 `org.lwjgl.librarypath` **只写 `nativeLibraryDir` 一个目录**，不再有
`filesDir/natives` 的第二条回退路径：少一条路径就少一类真机迷惑。

两份归档都由 CI 取：`scripts/fetch_native_assets.py` 从 `strata-runtime` 的 release 下载
`strata-lwjgl-3.3.1-arm64-v8a.zip`（断言 6 个 jar、5 个 `.so`，逐个核对 `MANIFEST.json` 的 size 与
sha256）与 `strata-native-arm64-v8a.zip`（取 `lib/arm64-v8a/*.so`），直连被卡时走 `ghfast.top`。
两边的 `.gitignore` 都忽略这两个目录——它们是构建输入，不是源码。
约束：core-host 只允许调用 Strata 的 C ABI 函数表；插件 ABI 是 `stratum_plugin_query`
（版本 `1.0.0`），启动器**不** dlsym 插件内部符号，也不直接 `System.loadLibrary` 游戏库。
