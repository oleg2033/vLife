plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Номер сборки растёт на каждом запуске GitHub Actions.
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
val buildAttempt = System.getenv("GITHUB_RUN_ATTEMPT")?.toIntOrNull() ?: 1

android {
    namespace = "com.vlife.app"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.vlife.app"
        minSdk = 26
        targetSdk = 35
        // Попытка перезапуска тоже повышает versionCode, чтобы APK ставился поверх.
        versionCode = buildNumber * 100 + buildAttempt.coerceAtMost(99)
        versionName = if (buildAttempt > 1) "1.0.$buildNumber.$buildAttempt" else "1.0.$buildNumber"

        ndk {
            // Приложение собирается только для 32-битных ARM-устройств.
            abiFilters += listOf("armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            // Постоянный ключ подписи: все релизы подписаны одним ключом,
            // поэтому новые сборки устанавливаются поверх старых без удаления.
            storeFile = rootProject.file("keystore/vlife-release.p12")
            storePassword = System.getenv("VLIFE_KEYSTORE_PASSWORD") ?: "vlife-release-2026"
            keyAlias = System.getenv("VLIFE_KEY_ALIAS") ?: "vlife"
            keyPassword = System.getenv("VLIFE_KEY_PASSWORD") ?: "vlife-release-2026"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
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

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.security:security-crypto:1.1.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}
