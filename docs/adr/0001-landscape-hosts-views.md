# ADR 0001 — 横屏、传统 View、UI 与运行时彻底分离

- 状态：已采纳
- 日期：2025-12（第一版骨架）

## 背景

Strata 是 Android 上的 Minecraft Java 版运行时内核（内嵌 JRE、JVM 生命周期、Surface、帧循环、插件 ABI、GL 路径 A/B）。
启动器是它的前端：负责账号、版本、下载、设置与启动界面。两者是不同仓库、不同进程内职责的独立部分。

启动器的性能预算很紧：冷启动要快，游戏一旦开始渲染，启动器的 UI 层必须**完全停止**工作——
任何每帧回调、动画、定时器、轮询都会和 Minecraft 抢 CPU 与 GPU。

## 决策

### D1 只做 Android，Kotlin + 传统 View + ViewBinding

不使用 Compose / Flutter / RN。原因：Compose 的合成与重组在低端机上有额外帧预算开销；传统 View 的
`inflate` 一次性成本可预测，配合 ViewBinding 的零反射查找，最符合"游戏启动器"这种低频交互、高频退场的形态。

### D2 全应用锁定横屏，不写竖屏分支

Minecraft Java 版与手柄/键鼠场景都以横屏为主，且横屏分栏能在小屏手机上同时呈现列表与详情。
Manifest 两个 Activity 均 `screenOrientation="landscape"`；代码里没有任何 `Configuration.ORIENTATION_PORTRAIT` 分支。
未来若需适配平板/折叠屏，用 600dp 断点做**响应式分栏**，而不是竖屏布局。

### D3 单 Activity + NavigationRail + Fragment

底部导航在横屏会浪费高度、且不符合横屏左栏的习惯。主页/账户/下载/设置四个一级页面用 `NavigationRailView`，
内容区一个 `FragmentContainerView`；Activity 只负责导航与 WindowInsets。

### D4 UI 与运行时通过 core-host 的低频接口通信

- `StrataRuntime`：唯一状态机（`Idle / Preparing / AwaitingSurface / Running / Exited / Failed`），对 UI 暴露 `StateFlow<LaunchState>`
- `StrataBackend`：唯一的后端接缝，当前 `PlaceholderStrataBackend` 占位，真实实现属于 Strata 仓库
- 进度是**粗粒度阶段 + 百分比**，绝不逐帧回调 UI；Surface 只以 `attachSurface / detachSurface` 一次性交出

后端不做的事本仓库也不做：JVM 拉起、Surface 持有、帧循环、GL 路径选择全部由 Strata 负责，
启动器只把用户设置（Java 版本、内存、渲染器路径）作为 `LaunchConfig` 传下去。

### D5 状态收敛到 ViewModel + StateFlow，禁止 LiveData 与每帧刷新

每个 Fragment 有自己的 ViewModel，向 UI 暴露一个 `StateFlow`；Fragment 在 `repeatOnLifecycle(STARTED)` 里收集，
离开 STARTED 即停止收集。这样"退后台停止渲染"是结构性的，而不是靠人工 `removeCallbacks`。

### D6 列表一律 ListAdapter + DiffUtil

包括选中态变化（把 `isSelected` 放进行模型），因此 `notifyDataSetChanged` 在本仓库不存在，选中不同行不会重绘整表。

### D7 设置页自定义两栏，不用 PreferenceFragmentCompat

`androidx.preference` 在横屏下天然是一列长表单。第一版自建：左分类 `RecyclerView`（32%），右侧 4 张
`MaterialCardView` 分区（Java / 内存 / 渲染器 / 悬浮窗，68%），切换分类只切卡片可见性。

### D8 会话运行后整个 task 退后台

进入 `Running` 且已获得悬浮窗权限时，启动进度页 `moveTaskToBack(true)`，让启动器完全离开前台；
会话结束时 `LaunchCoordinator` 停掉悬浮窗服务并把 `MainActivity` 拉回前台（持 `SYSTEM_ALERT_WINDOW` 可豁免后台启动限制）。
没有悬浮窗权限时保持进度页在前台并交出 Surface，同样不做任何刷新。

### D9 构建只在 CI

本机（Android proot 环境）不安装 Android SDK、不运行 Gradle，避免污染与不可复现；
所有编译验证以 GitHub Actions 的 `assembleDebug` 与产物为准。

## 后果

- 优点：UI 与后端可以独立演进；启动器能随时"消失"；状态机可单测（`LaunchConfigTest` 已在 CI 跑）
- 代价：需要自己在横屏下处理分栏比例、Insets、点击热区；设置项多了以后要维护分类映射
- 风险：真实 `StrataBackend` 接入时，事件频率与 Surface 切换时序需要复核（`detachSurface` 后 GL 路径 B 的行为由 Strata 决定）
