plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.rift.messenger"
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        applicationId = "app.rift.messenger"
        minSdk = 26
        // 28 как у Termux: только на targetSdk <= 28 Android разрешает запускать
        // скачанные исполняемые файлы из каталога приложения, без них не поднять
        // сервер Minecraft прямо на телефоне (SELinux execute_no_trans на data).
        targetSdk = 28
        versionCode = 2
        versionName = "0.2.0"

        buildConfigField("String", "MICROSOFT_CLIENT_ID", "\"00000000402b5328\"")
        buildConfigField("String", "MESSENGER_API_BASE", "\"https://uprojects.site/client/\"")
    }

    // Release key comes from CI secrets. Without it the APK is signed with the
    // debug key: installable, but not suitable for publishing.
    val keystorePath = System.getenv("RIFT_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("RIFT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RIFT_KEY_ALIAS")
                keyPassword = System.getenv("RIFT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystorePath != null) "release" else "debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    lint {
        // targetSdk 28 — осознанное решение (запуск java-сервера на устройстве,
        // как у Termux и Pojav). Приложение распространяется через GitHub, а не Google Play.
        disable += "ExpiredTargetSdkVersion"
    }
}


dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.9.6")

    implementation("io.github.webrtc-sdk:android:150.7871.10")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.google.code.gson:gson:2.13.2")

    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("io.coil-kt.coil3:coil-svg:3.7.0")
    implementation("com.airbnb.android:lottie-compose:6.7.1")

    implementation("androidx.security:security-crypto:1.1.0")

    // Распаковка OpenJDK для хостинга: сборки Termux идут .deb (ar + tar.xz), Pojav — tar.xz.
    implementation("org.tukaani:xz:1.9")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
