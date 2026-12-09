# Strata Launcher

Android 上的 Minecraft Java 版启动器前端。它只负责账号、版本管理、下载入口、设置与启动界面，
把游戏运行交给后端运行时内核 **Strata**（另一个仓库：[AdoreXue/strata-runtime](https://github.com/AdoreXue/strata-runtime)，
包名 `top.next.strata`）——内嵌 JRE、JVM 生命周期、Surface 持有、帧循环、插件 ABI、GL 路径 A/B 都在 Strata 里。

本仓库**不含任何后端实现**：所有对 Strata 的调用都收敛在 `core-host` 的接口上，当前是占位实现 + `TODO(strata)`。

## 技术栈

- Kotlin + 传统 View 体系 + ViewBinding + Material Components（Material 3），不使用 Compose / Flutter / RN
- 单 Activity + NavigationRail + 多个 Fragment；全应用锁定 **横屏**
- 状态收敛：ViewModel + StateFlow（无 LiveData、无每帧回调）
- 列表：`ListAdapter` + `DiffUtil`（禁止 `notifyDataSetChanged`）
- 最低 API 26 / 目标 API 35，AGP 8.7.3 / Kotlin 2.0.21 / Gradle 8.11.1

## 模块

| 模块 | 职责 | 边界 |
| --- | --- | --- |
| `app-ui` | Activity / Fragment / Adapter / 主题与资源，唯一可运行的 APK 模块 | 只渲染状态，不碰 JNI、不碰 JVM |
| `core-host` | 启动编排：`StrataRuntime`（状态机）、`StrataBackend`（后端唯一接口）、模型、设置、账户、版本源 | 不依赖任何 UI；对外只暴露低频 `StateFlow` / 挂起函数 |
| `overlay` | 游戏内悬浮窗：前台服务 + `TYPE_APPLICATION_OVERLAY` + `SurfaceView` + 独立渲染线程 | 不强制方向；游戏结束立即 `removeView` |
| `strata-runtime` | 外部依赖（另一个仓库），本仓库不实现、不建目录 | 通过 `StrataBackend` 契约驱动 |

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
- 步骤：JDK 17 → Gradle 8.11.1 → `:core-host:testDebugUnitTest` → `:app-ui:assembleDebug` → 上传 `strata-launcher-debug` 产物
- 仓库不包含 Gradle Wrapper（无可靠渠道提交 `gradle-wrapper.jar`），CI 用 `gradle/actions/setup-gradle` 直接提供 Gradle 8.11.1

## 第一版范围

- 主页：版本列表（40%）+ 详情面板（60%），可启动
- 账户：微软登录占位、离线账户可切换
- 下载：两个占位面板（版本下载、模组/资源），由 Strata 下载管线接管
- 设置：Java 版本、内存分配、渲染器路径 A/B、悬浮窗开关（含系统授权入口）
- 启动流程：点击启动 → `StrataRuntime.launch()` → 横屏全屏进度页 → 交出 Surface → 会话运行后整个 task 退后台（有悬浮窗权限时）→ 会话结束停服务并回到启动器

## 验收标准

1. **横屏锁定**：Manifest 两个 Activity 都是 `screenOrientation="landscape"`，竖屏分支零代码
2. **冷启动**：SplashScreen API 品牌色，无白屏；主页首帧后即可交互（列表数据同步给出，无网络阻塞）
3. **列表流畅**：`ListAdapter` + `DiffUtil`，选中态通过 `submitList` 更新，滚动无整表刷新
4. **启动后 UI 完全停止**：进入 `Running` 后不再有 View 更新、动画、定时器或轮询（`hasRetreated` 短路 + `repeatOnLifecycle`）
5. **ViewBinding 生命周期**：所有 Fragment 在 `onDestroyView()` 置空 binding 并解绑 adapter
6. **安全区**：`MainActivity` 对 `systemBars | displayCutout` 施加 padding；启动页隐藏系统栏
7. **无后端逻辑**：JVM / Surface / GL 相关代码在本仓库为零，全部落在 `StrataBackend` 占位实现里

## 里程碑

M1 骨架（当前）→ M2 真实数据与悬浮窗 → **M3 真启动 Minecraft 1.20.1 到主菜单**（硬里程碑，
启动闭环在本仓库，内核只提供能力）。M3 的接口预埋、classpath / JVM 参数组装与验收见
[docs/architecture.md](docs/architecture.md)。

## 待接入（`TODO(strata)`）

- `StrataBackend` 的真实实现（Strata C ABI / 插件契约）
- 版本管理（创建 / 导入 / 下载）与磁盘实例存储
- 微软设备码登录，令牌交给 Strata，启动器不留凭据
- 下载管线与进度事件
- 悬浮窗真实渲染内容（当前只画一帧占位）
- M3：`stratum_jvm_run_main_args`（args + 系统属性）的真实接线，classpath 里补齐 LWJGL 3.3.1（由内核/资产侧提供）
