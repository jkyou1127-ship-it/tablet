plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.osutablet.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.osutablet.app"
        minSdk = 28          // 블루투스 HID 기기 기능(BluetoothHidDevice)은 안드로이드 9부터
        targetSdk = 34
        versionCode = 5
        versionName = "5.0"
    }

    // 저장소에 포함된 고정 키. 비밀이 아니며, 어디서 빌드하든 같은 서명이 되어
    // 기존 설치 위에 업데이트할 수 있게 하는 용도다. (컨트롤 패드와 같은 방식)
    signingConfigs {
        create("shared") {
            storeFile = file("osutablet.keystore")
            storePassword = "osutablet"
            keyAlias = "osutablet"
            keyPassword = "osutablet"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
