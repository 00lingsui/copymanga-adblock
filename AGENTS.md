# AGENTS.md — copymanga-adblock

- 项目：「拷贝漫画」（`com.copymanga.app`）去广告 Xposed 模块，Kotlin，基于 libxposed API 102，支持热重载。
- 关键事实：目标 App 是 360 加固（dex 加密）+ Flutter 应用，正文由引擎绘制，详见 `安全评估-360加固.md`（改动前必读）。
- 目录：`app/`（模块源码与资源）、`gradle/`（wrapper）、`build.gradle.kts`、`settings.gradle.kts`、`README.md`。
- 构建：GitHub Actions `.github/workflows/build.yml`（push main / 打 `v*` tag / 手动触发，`./gradlew assembleRelease`，产物 artifact）；本地 `./gradlew assembleRelease`。`*.apk`、`.gradle/`、`build/` 不入库；本地仅保留最新版 APK（v1.10.0）。
- 签名：`signing/debug.keystore.b64`（alias `androiddebugkey`，口令 `android`），CI 还原到 `~/.android/debug.keystore` 并用 `apksigner` 校验证书 SHA-256 `bf901e853551613bff4298efecd9c493ce31a20af2b22227dd7d87868dd0e006`；与历史 APK 同一签名，勿替换（详见 `signing/README.md`）。仓库根没有 `keystore.properties`，所以 release 走 debug 签名配置。
- 远端：`github.com/00lingsui/copymanga-adblock`（public）。
- 提交信息格式：`type: subject`。
