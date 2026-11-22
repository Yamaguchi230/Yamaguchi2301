plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.parallaxwallpaper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.parallaxwallpaper"
        minSdk = 26          // lockHardwareCanvas() と Adaptive Icon を使うため
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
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

// サードパーティライブラリは使用しない（Kotlin標準ライブラリはプラグインが自動で追加）
dependencies {
}
