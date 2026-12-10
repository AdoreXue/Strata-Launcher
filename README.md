# Strata Launcher

Android 上的 Minecraft Java 版启动器前端。它只负责账号、版本管理、下载入口、设置与启动界面，
把游戏运行交给后端运行时内核 **Strata**（另一个仓库：[AdoreXue/strata-runtime](https://github.com/AdoreXue/strata-runtime)，
包名 `com.strata.core`）——内嵌 JRE、JVM 生命周期、Surface 持有、帧循环、插件 ABI、GL 路径 A/B 都在 Strata 里。

本仓库**不含任何后端实现**：所有对 Strata 的调用都收敛在 `core-host` 的 `StrataBackend` 接口上。
真实现是 `NativeStrataBackend`（经本仓库自建的 JNI 桥调用内核 C ABI，符号前缀 `stratum_`）；
设备上取不到内核 `.so` 时退回 `PlaceholderStrataBackend` 占位，UI 不会假装游戏在跑。

## 技术栈

- Kotlin + 传统 View 体系 + ViewBinding + Material Components（Material 3），不使用 Compose / Flutter / RN
- 单 Activity + NavigationRail + 多个 Fragment；全应用锁定 **横屏**
- 状态收敛：ViewModel + StateFlow（无 LiveData、无每帧回调）
- 列表：`ListAdapter` + `DiffUtil`（禁止 `notifyDataSetChanged`）
- 最低 API 26 / 目标 API 35，AGP 8.7.3 / Kotlin 2.0.21 / Gradle 8.11.1

## 模块

`settings.gradle.kts` 里只有三个模块：

| 模块 | 职责 | 边界 |
| --- | --- | --- |
| `app-ui` | Activity / Fragment / Adapter / 主题与资源，唯一可运行的 APK 模块 | 只渲染状态，不碰 JNI、不碰 JVM |
| `core-host` | 启动编排：`StrataRuntime`（状态机）、`StrataBackend`（后端唯一接口）、JNI 桥、JRE 与资产安装、模型、设置、账户、版本源 | 不依赖任何 UI；对外只暴露低频 `StateFlow` / 挂起函数 |
| `overlay` | 游戏内悬浮窗：前台服务 + `TYPE_APPLICATION_OVERLAY` + `SurfaceView` + 独立渲染线程 | 不强制方向；游戏结束立即 `removeView` |

**内核不是本仓库的模块**：它在另一个仓库，以两份 GitHub Release 资产 + 两个公开头文件（`strata.h`、`plugin.h`）
被引入——`strata-native-arm64-v8a.zip` 提供 `libstrata.so` / `libGL.so` / `libglfw.so` / `libc++_shared.so`，
`strata-lwjgl-3.3.1-arm64-v8a.zip` 提供 7 个 LWJGL jar 与 5 个 bionic 原生库。本仓库不建 `strata-runtime/` 目录，
也不实现 JVM / Surface / GL 任何一行。

## 应用标识

- `applicationId` / `app-ui` 的 `namespace`：`com.strata.launcher`
- 各模块 namespace：`app-ui` = `com.strata.launcher`、`core-host` = `com.strata.launcher.core`、`overlay` = `com.strata.launcher.overlay`
- 历史：骨架早期用的是 `io.github.adorexue.strata.launcher`。换成 `com.strata.launcher` 之后那是**另一个 App**，
  系统不会把它当作升级——装新包前先卸载旧包（两者可以并存，但会各自占一份存储与存档目录权限）。
- JNI 桥的导出符号由包名决定（`Java_com_strata_launcher_core_jni_StrataNative_*`），改包名必须同步改
  `core-host/src/main/cpp/strata_jni.cpp`，否则运行期第一次调用 native 方法就是 `UnsatisfiedLinkError`。

详细设计见 [docs/architecture.md](docs/architecture.md)、[docs/modules.md](docs/modules.md)、[docs/adr/0001-landscape-hosts-views.md](docs/adr/0001-landscape-hosts-views.md)。

## 构建（只在 CI 上编译）

本机不做 Android 构建（不下载 SDK、不跑 Gradle）。推送后由 GitHub Actions 编译：

- workflow：`.github/workflows/android.yml`
- 步骤：JDK 17 → Gradle 8.11.1 → `python3 scripts/fetch_native_assets.py`（缺包即红）→ `:core-host:testDebugUnitTest`
  → `:app-ui:assembleDebug` → `aapt2 dump badging` 打印真实 `package` → 上传 `strata-launcher-debug` 产物
- 仓库不包含 Gradle Wrapper（无可靠渠道提交 `gradle-wrapper.jar`），CI 用 `gradle/actions/setup-gradle` 直接提供 Gradle 8.11.1

## 版本号

版本号规则与内核（strata-runtime）完全一致，没有手工计数器：`VERSION` 存 `x.y.z`，`VERSION-BASELINE` 存这条线
起始的 CI 运行号，构建时 `versionName = <VERSION>-alpha.<运行号 - baseline>`、`versionCode = 10000 + 运行号`；
PR 构建是 `<VERSION>-pr<号>`（code 1），本地构建是 `<VERSION>-alpha.local`（code 1）。CI 会断言 APK 里的
versionName/versionCode 与计算结果一致。换线流程见 [docs/versioning.md](docs/versioning.md)。

## 资产与运行时目录

- CI 从内核的两个 release 包拉资产，按各自 `MANIFEST.json` 的 `files[]` 逐条核对 size + sha256，不按文件名猜数量。
- 打进 APK：7 个 LWJGL jar 进 `assets/lwjgl/jars/`，9 个 `.so`（4 内核 + 5 LWJGL）进 `jniLibs/arm64-v8a/`。
- 首次启动：`JreInstaller` 先找手机上的 `/sdcard/Strata/jre-pack/<version>/`（离线优先，拷贝进
  `filesDir/jre/<version>/jre`，因为 Android 不允许 `dlopen` 卡上的 `libjvm.so`），没有再下载
  `.tar.xz`（核大小与 sha256）；`LwjglAssetInstaller` 把 jar 复制出来并再核一次 MANIFEST。
- 签名：所有构建固定用 `signing/strata-debug.jks`，新包能直接覆盖旧包；换密钥会让已装设备必须卸载，
  见 [docs/signing.md](docs/signing.md)。
- 启动参数：`nativeLibraryDir` 同时写进 `java.library.path` 与 `org.lwjgl.librarypath`，并设
  `org.lwjgl.opengl.libname=libGL.so`（内核的路径 A 直转库）。


