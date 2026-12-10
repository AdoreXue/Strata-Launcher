# 签名：所有构建用同一把密钥

启动器是**覆盖安装**升级的：手机上装一个 alpha，下一版直接盖上。Android 判断“能不能盖”看两件事——
`applicationId` 相同、**签名证书相同**。第二件事曾经是坏的。

## 曾经的问题

Gradle 的默认 debug 密钥在 `~/.android/debug.keystore`，机器上没有时自动生成：一台机器一把，
**一次 CI 运行一把**。于是：

- 每次 CI 出的 APK 都是新证书 → 新包盖不住旧包，安装失败
  （`INSTALL_FAILED_UPDATE_INCOMPATIBLE` / “应用未安装”）。
- 唯一的出路是“先卸载再装”。卸载会删掉 `filesDir`：
  里面是 130 MB 的 JRE 副本（`files/jre/jre21-arm64-20261205/jre`），
  还有一次都没法恢复的“所有文件访问权限”授权。
- 症状很误导：用户以为装上了新包，实际还在跑旧包，于是修好的问题“还在”，
  日志里的行为也和代码对不上。

## 现在的做法

`signing/strata-debug.jks` 提交在仓库里，所有构建都用它：

| 项 | 值 |
| --- | --- |
| 文件 | `signing/strata-debug.jks`（PKCS12，2 728 字节） |
| alias | `strata` |
| store/key 口令 | `strata-alpha` |
| 算法 | RSA 2048 / SHA256withRSA |
| 有效期 | 至 2056-12-02（10 950 天） |
| 证书 SHA-256 | `AB:EF:26:8E:3D:8E:B0:1D:46:78:CC:3A:1A:A5:C9:10:5A:6F:09:B8:E1:F1:0D:CF:1D:CA:A5:A3:51:80:7C:76` |

- `app-ui/build.gradle.kts` 把 AGP 的 `debug` signingConfig 指向它；文件缺失时配置阶段直接失败，
  因为悄悄退回“每机一把”的默认密钥正是这个 bug 本身。
- CI 的 `Verify signing key` 步用 `apksigner verify --print-certs` 读实际签名，
  与上表的摘要比对，不一致就红。

这是一把**调试密钥**（alpha 阶段、公开仓库），不是机密：它的作用只有一个——让 `applicationId`
相同的两次构建拥有同一个身份。真要发布到应用商店时再说 release key，那才需要走 secrets。

## 换密钥的后果

换 `signing/strata-debug.jks`（或改口令/alias）等于换 App 身份：所有已装设备都必须卸载重装，
`filesDir` 里的 JRE 会被清掉，权限要重新给。除非不得不换，否则不要动它。
