import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 签名凭据仅存本地 local.properties，不写进版本库
val keystoreProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.hometv.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hometv.app"
        minSdk = 23
        targetSdk = 34
        versionCode = 21
        versionName = "1.0.0"

        // 电视盒子均为 ARM 架构，剔除 x86/x86_64 的 FFmpeg 库（节省约 13MB）
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(keystoreProps.getProperty("release.storeFile", "qingyutv-release.jks"))
            storePassword = keystoreProps.getProperty("release.storePassword", "")
            keyAlias = keystoreProps.getProperty("release.keyAlias", "qingyutv")
            keyPassword = keystoreProps.getProperty("release.keyPassword", "")
        }
    }

    buildTypes {
        debug {
            // 调试包保留全部 ABI，方便模拟器运行
            ndk {
                abiFilters.clear()
                abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"))
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-extractor:1.11.1")
    implementation("androidx.media3:media3-datasource:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.10.0-0.12.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")
}
