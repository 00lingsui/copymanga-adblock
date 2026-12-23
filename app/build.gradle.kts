import java.util.Properties

plugins {
    id("com.android.application")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val hasCustomKeystore = !keystoreProps.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.chunse.copymanga.adblock"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.chunse.copymanga.adblock"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        versionName = "1.10.2"
    }

    if (hasCustomKeystore) {
        signingConfigs {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 没配 keystore.properties 时，release 也直接用 debug 签名，方便直接装机
            signingConfig =
                if (hasCustomKeystore) signingConfigs.getByName("release")
                else signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 全模块只依赖这一个 compileOnly 坐标 —— 运行时由 LSPosed 框架提供，不打进 APK。
    // 设置页的 MD3 观感由 framework 自带能力（shape / RippleDrawable / TextAppearance）实现，
    // 因此没有 Material Components、也没有 AppCompat/Kotlin 依赖链。
    // （曾经的 material:1.12.0 会让 APK 从几十 KB 涨到 4.5 MB，见 README「关于体积」。）
    compileOnly("io.github.libxposed:api:102.0.0")
}
