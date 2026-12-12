import java.util.Properties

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
        versionCode = 2
        versionName = "0.2"
    }

    // Постоянный ключ подписи: без него новая версия не встанет поверх старой.
    // Локально — файл keystore.properties (путь задаётся TELEDOK_KEYSTORE_PROPS или лежит в корне, в git не попадает).
    // На GitHub — секреты KEYSTORE_BASE64 / KEYSTORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD (см. .github/workflows/release.yml).
    val keyProps = Properties().apply {
        val f = System.getenv("TELEDOK_KEYSTORE_PROPS")?.let { file(it) } ?: rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val storePath = System.getenv("KEYSTORE_FILE") ?: keyProps.getProperty("storeFile")
    val hasReleaseKey = storePath != null && file(storePath).exists()

    signingConfigs {
        if (hasReleaseKey) create("release") {
            storeFile = file(storePath!!)
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: keyProps.getProperty("storePassword")
            keyAlias = System.getenv("KEY_ALIAS") ?: keyProps.getProperty("keyAlias")
            keyPassword = System.getenv("KEY_PASSWORD") ?: keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Без ключа (например, в форке) собираем отладочным — APK всё равно ставится.
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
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
