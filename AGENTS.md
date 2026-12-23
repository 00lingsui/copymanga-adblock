# AGENTS.md — copymanga-adblock

- 项目：「拷贝漫画」（`com.copymanga.app`）去广告 Xposed 模块，Kotlin，基于 libxposed API 102，支持热重载。
- 关键事实：目标 App 是 360 加固（dex 加密）+ Flutter 应用，正文由引擎绘制，详见 `安全评估-360加固.md`（改动前必读）。
- 目录：`app/`（模块源码与资源）、`gradle/`（wrapper）、`build.gradle.kts`、`settings.gradle.kts`、`README.md`。
- 构建：`./gradlew assembleRelease` 或 GitHub Actions（云端）。`*.apk`、`.gradle/`、`build/` 不入库；本地仅保留最新版 APK（v1.10.0）。
- 远端：`github.com/00lingsui/copymanga-adblock`（public）。
- 提交信息格式：`type: subject`。
