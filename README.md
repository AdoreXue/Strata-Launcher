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

## 第一版范围

- 主页：版本列表（左 40%）+ 详情面板（右 60%），可启动；实例目录存在时读磁盘真实版本，否则显示占位行
- 账户：离线账户可切换；微软登录仍是占位
- 下载：两个占位面板（版本下载、模组/资源），等内核的下载管线
- 设置：Java 版本、内存分配、渲染器路径 A/B、悬浮窗开关（含系统授权入口）、所有文件访问权限入口、
  启动日志开关（默认开）与「导出启动日志」
- 启动流程：点击启动 → `StrataRuntime.launch()` → 横屏全屏进度页 → 交出 Surface → 会话运行后整个 task 退后台（有悬浮窗权限时）→ 会话结束停服务并回到启动器

## 验收标准

1. **横屏锁定**：Manifest 两个 Activity 都是 `screenOrientation="landscape"`，竖屏分支零代码
2. **冷启动**：SplashScreen API 品牌色，无白屏；主页首帧后即可交互（列表数据同步给出，无网络阻塞）
3. **列表流畅**：`ListAdapter` + `DiffUtil`，选中态通过 `submitList` 更新，滚动无整表刷新
4. **启动后 UI 完全停止**：进入 `Running` 后不再有 View 更新、动画、定时器或轮询（`hasRetreated` 短路 + `repeatOnLifecycle`）
5. **ViewBinding 生命周期**：所有 Fragment 在 `onDestroyView()` 置空 binding 并解绑 adapter
6. **安全区**：`MainActivity` 对 `systemBars | displayCutout` 施加 padding；启动页隐藏系统栏
7. **无后端逻辑**：JVM / Surface / GL 相关实现在本仓库为零，只经 `StrataBackend` 与 JNI 桥调用内核

## 里程碑

| 里程碑 | 内容 | 状态 |
| --- | --- | --- |
| M1 | 骨架与横屏启动器 UI，CI 出 debug APK | 完成 |
| M2 | 接上内核 C ABI（真 JVM / 真 Surface）与真资产 | 完成（`NativeStrataBackend` 在 `StrataNative.isAvailable` 时启用） |
| M3 | 真启动 Minecraft 1.20.1 到主菜单并创建世界 | **进行中**：装 debug APK，指到 `/storage/emulated/0/Strata/.minecraft/`，离线账号跑 1.20.1 |

## 还没做的（`TODO(strata)`）

- 微软设备码登录，令牌交给内核，启动器不留凭据
- 版本管理（创建 / 导入 / 下载）与下载管线进度事件
- 悬浮窗真实渲染内容（当前只画一帧占位）
- 渲染器路径 B（Zink / Turnip）在内核侧尚未实现，设置项只是开关
