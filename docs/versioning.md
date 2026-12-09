# 版本号规则

与内核仓库 [strata-runtime](https://github.com/AdoreXue/strata-runtime) 用同一套规则：仓库里没有任何
“每次构建手工 +1”的计数器，alpha 序号由 CI 运行号推导。

## 规则

| 场景 | versionName | versionCode |
| --- | --- | --- |
| `push` / `workflow_dispatch`（alpha 线） | `<VERSION>-alpha.<GITHUB_RUN_NUMBER - baseline>` | `10000 + GITHUB_RUN_NUMBER` |
| `pull_request` | `<VERSION>-pr<PR 号>` | `1` |
| 本地构建（无 CI 环境变量） | `<VERSION>-alpha.local` | `1` |

- `VERSION`：发布线，内容 `x.y.z`，当前 `0.1.0`。
- `VERSION-BASELINE`：**当前这条线开始的那次 CI 运行号**。alpha 序号 = 运行号 − baseline，所以改 `VERSION`
  之后跑一次 `--new-line`，alpha 就自动回到 1，不需要手改任何计数。
- `versionCode = 10000 + 运行号` 只增不减，手机一定接受覆盖安装；`10000` 预留了 10000 个早期手工版本号的空间。
- PR 构建用 `-pr<号>` + code 1：PR 是预览，不参与编号，也不会和主线 APK 在设备上抢同一个 code。

## 校验（CI 里硬失败）

`VERSION` 必须匹配 `^[0-9]+\.[0-9]+\.[0-9]+$`，`VERSION-BASELINE` 必须匹配 `^[0-9]+$`：

| 情况 | 结果 |
| --- | --- |
| baseline 不是数字 | `::error::VERSION-BASELINE must be a number` |
| 运行号 < baseline | `::error::VERSION-BASELINE=<b> is ahead of run <run>; run tools/bump_version.py --new-line after changing VERSION` |
| 运行号 = baseline（会得到 alpha.0） | 同上提示，构建失败 |

构建完还会用 `aapt2 dump badging` 断言 APK 里的 `versionName` / `versionCode` 等于环境变量里的值，
防止 `VERSION` → APK 的接线断掉却静默出包。

## 落地位置

| 文件 | 职责 |
| --- | --- |
| `VERSION` | 发布线 `x.y.z` |
| `VERSION-BASELINE` | 当前线的起始运行号 |
| `.github/workflows/android.yml` 的 `Compute version` 步 | 读两个文件、校验、按事件类型算出名字与 code，写进 `$GITHUB_ENV`，并打印 `version: <name> (<code>) baseline=<b> run=<run>` |
| `.github/workflows/android.yml` 的 `Report APK identity` 步 | 打印 `aapt2 badging` 的 `package` 行，并断言 versionName/versionCode 与计算结果一致 |
| `app-ui/build.gradle.kts` | `versionCode`/`versionName` 只读 `STRATA_VERSION_CODE` / `STRATA_VERSION_NAME`；缺失时退回 `<VERSION>-alpha.local` 与 code 1 |
| `tools/bump_version.py` | `--show` 打印规则算出的名字；`--new-line` 把 baseline 写成指定 `--run` 或最新运行号 |

Gradle 侧不写死任何数字：本地构建没有 CI 变量时明确标成 `alpha.local`，不冒充编号。

## 发版流程（换线）

```bash
# 1. 改发布线
printf '0.2.0\n' > VERSION

# 2. 把 baseline 指向当前最新运行号（自动查 GitHub API，或显式 --run N）
GITHUB_TOKEN=<token> python3 tools/bump_version.py --new-line

# 3. 两个文件一起提交；下一次构建就是 0.2.0-alpha.1
git add VERSION VERSION-BASELINE && git commit -m "release: start the 0.2.0 line"
```

alpha 线本身不 bump 任何文件：运行号就是计数，所以日常提交不会改动 `VERSION` 与 `VERSION-BASELINE`。

## 为什么 alpha 序号按“版本线”重置

- 用户看到的 `0.1.0-alpha.37` 应该表示“0.1.0 这条线的第 37 次构建”，而不是“仓库的第 483 次构建”。
  换线之后从 1 开始，名字本身就能说明这条线跑了多久。
- 序号可以重复（不同线都从 1 开始），所以真正的单调性交给 `versionCode = 10000 + 运行号`：
  名字给人看，code 给系统判断能否覆盖安装，两者互不牵制。
- 因此不需要 `VERSION-PRERELEASE` 这类手工计数器；内核仓库的 `rc` 线才需要它，启动器目前只有 alpha。

## 实测验证

| 场景 | 命令 / 位置 | 结果 |
| --- | --- | --- |
| 本地默认（无 CI 变量） | `python3 tools/bump_version.py` | `0.1.0-alpha.<run - 0>`，并提示本地构建为 `0.1.0-alpha.local`, code 1 |
| 解析某个运行号 | `python3 tools/bump_version.py --run 483` | `0.1.0-alpha.483`，`code=10483 baseline=0 run=483` |
| 换线 | `python3 tools/bump_version.py --new-line --run 483` | 写入 `VERSION-BASELINE=483`，提示下一次为 `0.1.0-alpha.1 (code 10484)` |
| baseline 倒退 | `python3 tools/bump_version.py --new-line --run 10`（当前 483） | 退出码 1，拒绝把 baseline 往回写 |
| CI 真实构建（push 到 main） | GitHub Actions 的 `Compute version` 步，run [#48313133447](https://github.com/AdoreXue/Strata-Launcher/actions/runs/48313133447)（run_number 30） | `version: 0.1.0-alpha.30 (10030) baseline=0 run=30`；同一次 run 的 `Report APK identity` 断言通过（versionName/versionCode 与计算结果一致），APK 已按 `0.1.0-alpha.30 (10030)` 出包 |
| CI 失败路径 | 本地模拟同一步骤脚本（baseline 999 / baseline=run / baseline 非数字） | 三条 `::error::` 文案与退出码 1 均符合上表 |
