# signing/ —— 固定调试签名

`debug.keystore.b64` 是本机 `~/.android/debug.keystore` 的 Base64 副本，CI 构建时还原到 `~/.android/debug.keystore` **和** `~/.config/.android/debug.keystore`（Ubuntu runner 上 AGP 实际读取后者），**不要替换或删除**。

- keyAlias：`androiddebugkey`
- storePassword / keyPassword：`android`
- 证书 SHA-256：`bf901e853551613bff4298efecd9c493ce31a20af2b22227dd7d87868dd0e006`
- 用途：与本机历史 APK（CopyManga v1.10.0、知乎 1.0.1-debug、虎扑 1.2.1）保持同一签名，已安装用户可直接覆盖升级，无需卸载。
- 说明：这是 Android 调试签名密钥，仓库为公开仓库，仅用于保证签名一致性，不含任何账号/服务凭据；不要复用到其他正式发布应用。
- 校验：workflow 里 `apksigner verify --print-certs` 会比对上面的 SHA-256，不一致直接失败。
