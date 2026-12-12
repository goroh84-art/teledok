plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ru.artmobile.tvtool"
    compileSdk = 36

    defaultConfig {
        applicationId = "ru.artmobile.tvtool"
        minSdk = 26          // Android 8.0+ на телефоне/планшете мастера
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Для мастерской подписываем отладочным ключом — APK ставится напрямую, без Google Play.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module",
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.03.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // ADB-протокол (подключение к ТВ по сети)
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // Создание ключа/сертификата ADB (та же линейка BouncyCastle, что у libadb)
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")

    // Официальный SDK Anthropic (Claude)
    implementation("com.anthropic:anthropic-java:3.17.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
