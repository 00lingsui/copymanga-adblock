# 拷贝漫画去广告 · Xposed 模块

针对「拷贝漫画」（`com.copymanga.app`）的 Xposed/LSPosed 去广告模块，基于 **libxposed 现代 API（API 102）**，支持热重载。

> **v1.1.0 针对目标 App 的真实结构做了专项加固**，详细分析见 [`安全评估-360加固.md`](安全评估-360加固.md)。
> 两个关键事实：目标 App 是 **360 加固**（dex 被加密）且是 **Flutter 应用**（漫画正文由引擎绘制，不是 Android View）。
>
> **v1.4.0**：设置页改为 **Material Design 3**（青蓝配色、深色模式自适应、动态状态胶囊），
> 并加入「打开拷贝漫画」「打开 LSPosed 管理器」一键引导，未安装时会明确提示。
>
> **v1.6.0**：**移除全部第三方依赖**，MD3 外观改由 framework 自绘，
> APK 从 4.5 MB 降到 **53.5 KB**（缩小 84 倍），功能与观感不变。

---

## 零、先回答"会不会影响看漫画"

**不会，这是结构性的，不是概率问题。**

这个 App 的漫画正文、阅读器、书架全部由 Flutter 引擎（`libflutter.so` + `libapp.so`）
绘制在一个 Surface 上，**不是 Android View**。本模块的视图层 hook 在 Android 视图树里工作，
**看不到也无法触及 Flutter 内部的任何像素**。唯一可见的 Android 外壳 `FlutterView`
已被列入永久保护名单。

误伤面也是实测过的：把 APK 的 `resources.arsc`（加固没加密它）里 2330 个资源 id
全部解出来跑一遍规则，收紧后命中 409 个，**全部是真广告控件**。

唯一无法离线验证的风险是 **360 加固的运行时反调试**，应对见 `安全评估-360加固.md` 第四节。

---

## 一、设计思路：四层拦截，默认只用"不会搞崩 App"的那几层

很多去广告模块的通病是「直接拦 SDK 初始化」，结果 App 拿不到 SDK 实例就空指针闪退。
本模块把拦截分成两类，**默认只开安全层**：

| 层 | 做法 | 默认 | 风险 |
|---|---|---|---|
| **视图层清理** | Hook `ViewGroup#addView(View,int,LayoutParams)`，命中广告 View 照常入树但立刻设为 `GONE` 隐藏（v1.2.0 起） | ✅ 开 | 极低，SDK/桥接的引用与回调全部成立 |
| **广告页关闭** | Hook `Activity#onCreate`，类名属于广告 SDK 包的直接 `finish()`（永不碰 App 自身 MainActivity） | ✅ 开 | 极低，只管整页广告 |
| **广告弹窗关闭** | Hook `Dialog#show` / `PopupWindow#showAtLocation`，广告弹窗整个 `dismiss()`（v1.3.0 起） | ✅ 开 | 低，只在「SDK 自己的弹窗」或「遮掉广告后只剩空壳」时关 |
| **兜底扫描** | `Activity#onResume` 后延迟 300ms / 1200ms 各扫一遍视图树，只 `GONE` 不移除（v1.2.0 起） | ✅ 开 | 极低 |
| **WebView 域名拦截** | Hook `WebView#loadUrl`，命中广告域名不加载 | ✅ 开 | 低，只拦已知广告域名 |
| 拦截 SDK 初始化 | 吞掉 `TTAdSdk.init` / `GDTADManager.initWith` / `KsAdSDKManager.init` ... | ❌ 关 | 中，**加固环境下极易闪退** |
| 拦截广告加载/展示 | 吞掉 `load*` / `show*` / `fetchAdOnly` | ❌ 关 | 中，可能卡住"等回调"逻辑 |
| DNS 层拦截 | Hook `InetAddress#getAllByName`，命中域名返回 `127.0.0.1` | ❌ 关 | 中，对 HTTPDNS 无效 |

**为什么视图层是主力？**
所有 View（包括各大广告 SDK 的 `SplashAdView`、`UnifiedBannerView`、`TTNativeExpressAd` 的渲染视图）
最终都必须经过 `ViewGroup.addView(View, int, LayoutParams)` 才能显示——这是 `ViewGroup` 里所有
`addView` 重载的唯一汇聚点。在这一层把它设为 `GONE`，广告不可见、不占布局空间，
同时 SDK / Flutter 桥接持有的引用、`getParent()`、attach/detach 回调**全部成立**——
不会因为 View 缺席而空指针。

> **v1.2.0 的重要教训**：v1.1.x 采用"不让 View 入树"（不 proceed）的方式，
> 在真机上导致点进漫画详情页就闪退 —— 详情页的原生广告位入树前被吞掉后，
> SDK/桥接代码拿着已注册的引用去操作一个从未入树的 View，空指针崩溃。
> **隐藏优于移除，移除优于不入树** —— 这是写任何视图层去广告模块都必须记住的顺序。
>
> **v1.3.0 的第二条教训**：插屏/激励视频广告是 `Dialog` **窗口**，窗口自带系统遮罩（dim）。
> 只把窗口里的广告内容设成 `GONE`，窗口和遮罩会留下 —— 表现为
> 「屏幕多了一层阴影、里面什么都没有、没有关闭按钮、卡住出不去」。
> 窗口类广告必须**整个 dismiss 窗口**，只隐藏内容是不够的。

### 三条安全保证 + 一个急停开关

1. **fail-open**：hook 内部任何异常都 `chain.proceed()`。
   （必须如此 —— `addView` 返回 `void`，异常逃逸出去会让 View 被静默丢弃）
2. **永不动名单** `AdRules.PROTECTED_CLASS_PREFIXES`：`io.flutter.*` / `androidx.*` /
   `android.*` / `com.stub.*`（加固壳）/ Xposed 框架自身，优先级高于一切广告规则。
3. **渲染载体保护** `AdRules.PROTECTED_VIEW_CLASSES`：
   `FlutterView` / `FlutterSurfaceView` / `SurfaceView` / `TextureView` 永不摘除，
   兜底扫描遇到它们连整棵子树都跳过。

4. **急停开关**（v1.2.0 新增，v1.9.0 起主通道是设置页里的开关）：App 出现任何异常时，
   打开模块设置页把「急停开关」拨到开 —— 模块整体静默（判定全放行、不关页面、不扫描），
   **约 1 秒生效，不用重启、不用卸载、不用重编译**；拨回即恢复。

   Android 10 及以下还保留老办法：用任意文件管理器在
   `/sdcard/Android/data/com.copymanga.app/files/` 下创建空文件 **`cmab_stop.txt`**，
   强停并重开 App 同样整体静默，删除该文件并重启即恢复。
   （Android 11+ 分区存储不允许第三方访问别的 App 的 `Android/data`，那条路建不了文件，
   所以有了设置页开关。）

---

## 二、判定规则（保守，避免误伤）

一个 View 被判为广告，只可能是这两种情况：

1. **类名属于已知广告 SDK 包**（45 条前缀，全部来自对真实 APK manifest 的解析）：
   穿山甲/GroMore（含混淆包名 `com.byazt`）、优量汇、快手、百度、OPPO、荣耀、华为、
   倍孜、京东、亿帆、Mimo、Sigmob、Mintegral、AdMob、TopOn 等 13+ 家。

   还包括 3 个**被搬进 App 自己包名下**以规避检测的：
   ```
   com.copymanga.app.com.huawei.openaliance.ad   ← 注意 openaliance 是 SDK 自己的拼写
   com.copymanga.app.kwad
   com.copymanga.app.openadsdk
   ```

2. **资源 id 名经过分词后命中广告关键字**：
   `fl_ad_container` → `["fl","ad","container"]` 命中 `ad`；
   `ksad_ad_normal_container` → 命中 `ad`。
   而 `badge` → `["badge"]`、`adapter` → `["adapter"]`、`header` → `["header"]` **都不会命中**。

   ⚠ 关键字表里**刻意不含** `splash` / `banner` / `gg`：
   实测它们会把 App 自己的界面卷进来（`rl_splash_container`、`id_splash_container`、
   `fl_splash_video`、`compliance_icon_banner`、`banner_text`）。

如果某个界面布局仍出现异常，在设置页里把「按资源 id 名匹配」关掉即可；
要一次性降到最保守，打开「安全模式」。两者都是运行期开关，拨完约 1 秒生效，不需要重新编译。

---

## 三、构建

### 环境要求
- JDK 17
- Android SDK：`platforms;android-35` + `build-tools;35.0.0`
- Gradle 8.9（仓库里已带 wrapper 配置）

### 用 Android Studio（最省事）
直接 `Open` 本目录，等 Sync 完成后：

```
Build → Build Bundle(s) / APK(s) → Build APK(s)
```

### 用命令行

```bash
# Linux / macOS
./gradlew assembleDebug

# Windows
gradlew.bat assembleDebug
```

产物路径：

```
app/build/outputs/apk/debug/app-debug.apk
```

`assembleDebug` 产出的 APK 已用 debug key 签名，可以直接安装。
`assembleRelease` 默认也复用 debug 签名；想用自己的签名，在项目根目录建一个
`keystore.properties`：

```properties
storeFile=release.jks
storePassword=xxxxxx
keyAlias=copyManga
keyPassword=xxxxxx
```

### 国内网络
`settings.gradle.kts` 里已经把阿里云镜像放在 `google()` / `mavenCentral()` 前面，
正常情况下不需要额外配置代理。

---

## 四、安装 & 启用

1. 安装 APK（模块本身是个空壳界面，只显示开关状态和启用步骤）。
2. 打开 **LSPosed / Xposed 管理器**，确认模块列表里出现「拷贝漫画去广告」。
   - 需要 **支持 libxposed 现代 API 102** 的框架版本。
   - 本模块使用 `META-INF/xposed/` 注册（`java_init.list` / `scope.list` / `module.prop`），
     不使用旧版 `assets/xposed_init` + meta-data。
3. 勾选作用域：**拷贝漫画**（`com.copymanga.app`）。因为 `module.prop` 里 `staticScope=true`，
   作用域是固定的，不会让你勾别的 App。
4. **强制停止**拷贝漫画，再重新打开。

### 设置页（Material Design 3）

点开模块图标是一个 MD3 设置页，用来替代"翻日志看状态"：

| 区块 | 内容 |
|---|---|
| **运行状态** | 模块作用域、目标 App 是否已安装及版本号（含真实图标）、框架要求（API 102） |
| **界面风格** | MD3E / MIUIX 双皮肤预览卡，点一下即切换（setTheme + recreate），只影响设置页观感 |
| **拦截统计** | 本次运行拦截总数与分类计数、模块存活状态、检测到的广告 SDK 数 |
| **已启用的拦截层** | 六个安全层 + 详细日志，每行带 Switch，整行可点 |
| **激进模式** | 安全模式 + 五个默认关闭的拦截层，同样带 Switch |
| **急停开关** | 一键让整个模块静默（约 1 秒生效）；附 legacy 文件路径可复制 |
| **自定义广告规则** | 手动补充广告 SDK 包名前缀，应对 App 更新后的新 SDK |
| **诊断信息** | 设备 / 系统 / 框架 / 目标 App / 配置通道 / 急停 / 规则 / 统计，一键复制 |
| **关于** | 版本号、生效范围、数据处理声明 |

所有开关写在模块自己的 SharedPreferences 里，经导出的只读 `ConfigProvider`
（`content://com.chunse.copymanga.adblock.config`）给 hook 侧读 —— 不依赖存储权限，
Android 11+ 分区存储下同样有效。**拨完约 1 秒生效，不需要重启拷贝漫画**；
拷贝漫画没在跑时，下次打开自动应用。

诊断卡的「配置通道」一行会实时显示这条链路的状态：`正常 · 已读取 N 次` =
拷贝漫画进程确实读到了开关；`异常 · 连续失败 N 次，开关可能不生效` =
读不通（模块进程被系统回收 / ROM 限制跨进程访问），此时开关已静默回落默认值，
重新打开一次模块设置页即可恢复。

底部两个按钮就是"引导"：

- **打开拷贝漫画** —— 直接拉起目标 App；没装则弹窗说明并提供「去应用市场搜索」。
  这依赖 `AndroidManifest` 里的 `<queries>` 声明（Android 11+ 的包可见性限制）。
- **打开 LSPosed 管理器** —— 按 `org.lsposed.manager` → `de.robv.android.xposed.installer`
  → 其他常见包名依次尝试拉起，找不到会提示手动打开。

配色是 MD3 的完整 token 覆盖（primary / primaryContainer / surfaceContainer 系列等），
`values-night/` 下有一套深色色板，跟随系统自动切换。

#### 关于体积：为什么不用 Material Components

v1.4.0 引入 `com.google.android.material:material:1.12.0` 后，APK 从几十 KB 涨到 **4.5 MB**
（Material + AppCompat + Kotlin stdlib：dex 3.0 MB + arsc 0.96 MB，合计占 92%），
而这一整套只被设置页用到。

v1.6.0 把依赖整个移除，用 framework 自带能力复现同样的 MD3 观感：

| 原本（Material 库） | 现在（framework） |
|---|---|
| `MaterialCardView` | `LinearLayout` + `@drawable/bg_card`（圆角 20dp + 描边） |
| `MaterialButton` | `Button` + `@drawable/bg_button_*`（`<ripple>` 提供涟漪，framework API 21+ 自带） |
| `Snackbar` | 约 20 行自绘底部条（淡入 → 2.2 秒 → 淡出，行为一致） |
| `MaterialAlertDialogBuilder` | `AlertDialog.Builder(ctx, R.style.Theme_CopyMangaAdBlock_Dialog)` |
| `?attr/textAppearance*` | 自建 `TextAppearance.CopyManga.*` 样式族 |
| `?attr/color*` | 直接引用 `@color/md_*`（深色靠 `values-night/colors.xml` 自动切换） |
| `CoordinatorLayout` / `NestedScrollView` | `FrameLayout` / `ScrollView` |

结果：**4.5 MB → 53.5 KB（缩小 84 倍，下降 98.8%）**，第三方依赖归零，Hook 逻辑一行未动。

> **踩坑记录**：aapt2 对 style 名里的点号有隐式继承规则（`A.B.C` 会去找 `A.B` 作父级），
> 只定义叶子 style 会直接链接失败。所以 `themes.xml` 里保留了两个 `parent=""` 的
> 命名空间锚点（`TextAppearance.CopyManga` / `Widget.CopyManga`）。

---

## 五、排查 / 适配新版本

### 5.1 「开屏 logo 之后有几秒全白屏」是怎么回事（v1.5.0 定位）

**这是目标 App 自己的 Flutter 冷启动空档，不是模块造成的。模块把原本盖在这段空档上的开屏广告去掉了，
所以它露出来了。**

证据来自 APK 里**未被加固加密**的 `resources.arsc`：

| 资源 | `android:windowBackground` |
|---|---|
| `style/LaunchTheme`（启动主题） | `@drawable/launch_background` —— 就是开屏 logo |
| `style/NormalTheme`（常规主题） | `@0x0106000b` |

而 `0x0106000b` 就是 **`@android:color/white`**（`android.R.color.white = 17170443`）。
`com.copymanga.app.MainActivity` 是 `FlutterActivity`，meta-data 指向 `NormalTheme`。

于是启动时序是：

```
LaunchTheme 显示 logo
  → FlutterActivity.onCreate 把主题切成 NormalTheme（窗口背景 = 纯白）
  → 创建 FlutterView / 启动引擎：加载 libapp.so(11MB) + Dart VM 冷启动
    + 360 壳解密 16.6MB 的 dex
  → 首帧绘制出来之前，屏幕就是这块纯白窗口背景   ← 你看到的白屏
```

这段时长**原本被开屏广告盖住**（插屏广告本来就是填这个空档的），
去掉广告后就只剩白底了。所以白屏时长 ≈ 原来的开屏广告时长。

**一句话验证**：开「急停开关」（或在 Android 10 及以下放 `cmab_stop.txt`）→ 强停重开 →
白屏**依旧** = 与模块无关（是 App 自身）。

**v1.5.0 做的事**：只把模块自身在启动期的开销压到 0（模块无法加快 App 的引擎启动）——

- `Probe` 从 **UI 线程同步执行**改为独立后台线程（`cmab-probe`）。它最多要查 3 轮 × 约 23 个类名，
  加固环境下每次类查找都要过壳的 ClassLoader，之前正好卡在首帧之前。
- `KillSwitch` 的首次检查（含 `getExternalFilesDir()` 磁盘 I/O）改为在第一个 `Activity#onCreate`
  时预热到后台线程（`cmab-killswitch`），不再落在 `addView` 热路径的 UI 线程上。
- 新增启动时间线日志，可据此量出模块占用的真实时间：

```
[timeline] 首个 Activity onResume @ 1832ms（进程启动起算）: com.copymanga.app.MainActivity
===== 环境自检 =====
进程启动至今 2.1s，本轮探测耗时 87ms（后台线程）
```

**探测时机很重要**：目标 App 是 360 加固，`onPackageReady` 时 dex 还没解密，
那时探测必然全是 `[ ]`。所以自检被**推迟到第一个 Activity 可见之后**，
用该 Activity 自己的 ClassLoader 探测（最多重试 3 次等解密完成）。

过滤日志 tag `CopyMangaAdBlock` 可看到：

```
===== 环境自检 =====
Android 14 (API 34)
加固环境 = 360 加固 (com.stub.StubApp)
  ⚠ 360 加固会校验进程完整性。若出现启动闪退/白屏，
    请先停用本模块确认是否与加固反调试有关。
目标 App = com.copymanga.app
探测用 ClassLoader = dalvik.system.PathClassLoader[DexPathList[...]]
----- 广告 SDK 探测 -----
  [√] com.bytedance.sdk.openadsdk.TTAdSdk
  [√] com.qq.e.comm.managers.GDTADManager
  [ ] com.sigmob.windad.WindAds
  ...
命中 12 / 17 个已知广告 SDK 入口
----- 安全性 -----
  包名前缀匹配（零误伤）：45 条
  永久保护（绝不处理）：13 条，含 io.flutter.* / androidx.* / com.stub.*
  渲染载体保护：5 类，FlutterView/SurfaceView/TextureView 不会被摘除
===================
```

- `[√]` 的就是这个 App 真正集成的 SDK。
- 之后每次拦截都会打印这类记录：
  `[view] drop com.kwad.sdk.widget.KsAdWebView (id=ksad_ad_normal_container)`、
  `[sweep] detach ... (id=ad_container)`、`[activity] closing ad activity: com.qq.e.ads.PortraitADActivity`。

**如果还有漏网的广告**，说明它的 View 既不属于已知 SDK 包、id 名也不含关键字。处理办法：

1. 从日志里拿到广告容器的**类名**（`[view]` 那行没打印就说明没命中）；
2. 把类名前缀加进 `AdRules.SDK_PACKAGE_PREFIXES`（注意目标 App 有 SDK 被搬进
   `com.copymanga.app.*` 下，别只盯着原始包名）；
3. 重新编译安装。

**如果某个界面丢了控件**，把它对应的类名加进 `AdRules.PROTECTED_CLASS_PREFIXES`；
想一次性排查，把 `Config.SAFE_MODE` 改成 `true`。

---

## 六、目录结构

```
app/src/main/
├── java/com/chunse/copymanga/adblock/
│   ├── AdBlockModule.java          入口（libxposed API 102，含热重载处理）
│   ├── Config.java                 全部开关（含 SAFE_MODE）
│   ├── MainActivity.java           MD3 设置页 + 一键引导（打开拷贝漫画 / LSPosed）
│   ├── rules/AdRules.java          广告特征库（保护名单 / 包前缀 / 方法名 / 域名 / id 关键字）
│   ├── util/Reflect.java           安全反射
│   ├── util/KillSwitch.java        急停开关文件检测
│   └── hook/
│       ├── Hooks.java              批量挂同一 hooker 的公共逻辑
│       ├── Probe.java              环境自检 + SDK 探测（延迟到界面可见后执行）
│       ├── ViewAdHooker.java       ★ 视图层清理（主力，fail-open + 渲染载体保护）
│       ├── AdWindowHooker.java     ★ 广告弹窗（Dialog / PopupWindow）整窗关闭
│       ├── AdActivityHooker.java   广告 Activity 关闭 + 兜底扫描 + 触发自检
│       ├── WebViewAdHooker.java    WebView 域名拦截
│       ├── SdkInitHooker.java      拦截 SDK 初始化（默认关）
│       ├── AdLoadHooker.java       拦截加载/展示（默认关）
│       └── DnsBlockHooker.java     DNS 层拦截（默认关）
├── res/
│   ├── layout/activity_main.xml    MD3 页面骨架（纯 framework 控件）
│   ├── layout/item_layer.xml       拦截层行模板
│   ├── values/ + values-night/     MD3 色板（浅色 / 深色）与主题、自建 TextAppearance
│   ├── drawable/                   矢量图标 + 卡片 / 按钮 / 胶囊 / 对话框背景
│   │   ├── bg_card.xml             卡片底（圆角 20dp + 描边）
│   │   ├── bg_button_filled.xml    填充按钮（ripple + primary 底）
│   │   ├── bg_button_outlined.xml  描边按钮
│   │   ├── bg_button_text.xml      文字按钮
│   │   ├── bg_snackbar.xml         底部提示条（替代 Snackbar）
│   │   └── bg_dialog_window.xml    对话框圆角窗口背景
│   └── mipmap-anydpi-v26/          adaptive icon（青色盾牌）
└── resources/META-INF/xposed/
    ├── java_init.list              入口类注册
    ├── scope.list                  作用域：com.copymanga.app
    └── module.prop                 minApiVersion=102 / targetApiVersion=102
```

---

## 七、API 102 相关说明

- 入口类继承 `io.github.libxposed.api.XposedModule`，依赖 `compileOnly("io.github.libxposed:api:102.0.0")`，
  API 由框架在运行时通过 `attachFramework()` 注入，不打进 APK。
- Hook 采用拦截器链模型：`hook(method).setPriority(...).setExceptionMode(PROTECTIVE).intercept(chain -> ...)`。
  所有 hook 都用 `PROTECTIVE`，hook 内部抛异常只会被记录，不会把 App 带崩。
- 使用 `onPackageReady` 而不是 `onPackageLoaded`：前者在所有 API 等级都会回调，且能拿到 App 真实的 ClassLoader。
  但要注意：目标 App 是 360 加固，此刻**壳还没解密 dex**，所以 hook 安装放在这里（hook 的是框架类，不受影响），
  而**类探测必须推迟**到第一个 Activity 可见后（见第五节）。
- 实现了 API 102 的热重载：`onHotReloading` 把 App 的 ClassLoader 通过 `setSavedInstanceState` 传给下一代代码，
  `onHotReloaded` 摘掉旧 hook 后重新安装，因此**模块升级后不需要重启拷贝漫画**。

---

## 八、免责与边界

- 本模块只做一件事：在目标 App 进程内移除广告视图 / 拦截广告请求。不修改任何服务端数据，不绕过付费内容。
- 不读取、不收集、不上传任何用户数据；唯一的输出是写到 LSPosed 日志。
- 广告 SDK 的类名和布局 id 会随版本变化，需要按第五节的方式持续适配。
- 请自行确认在所在地区对目标应用进行修改的合规性。
