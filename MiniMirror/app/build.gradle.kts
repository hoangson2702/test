plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.minimirror"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.minimirror"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")

    // Giao thức ADB (kết nối TCP/TLS + ghép đôi Wireless debugging)
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // TLS 1.3 + SPAKE2 cho ghép đôi
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    // Tạo chứng chỉ tự ký cho khoá ADB
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
}
