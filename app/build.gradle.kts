import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Свой резервный путь до PalGate — у каждого свой, поэтому адрес лежит в local.properties (в git не идёт):
//   vorota.reserveProxy=<IP>:<порт CONNECT-прокси>
// Строки нет — приложение ходит только напрямую.
val reserveProxy: String = Properties().run {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    getProperty("vorota.reserveProxy", "").trim()
}

android {
    namespace = "app.vorota"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.vorota"
        minSdk = 29
        targetSdk = 34
        versionCode = 10
        versionName = "0.10"
        buildConfigField("String", "RESERVE_PROXY", "\"$reserveProxy\"")
    }

    // Свой ключ подписи лежит в keystore/ (в git не идёт): им подписаны и debug, и release, чтобы
    // новая сборка ставилась поверх старой без потери привязки к PalGate.
    val pinnedKeystore = rootProject.file("keystore/vorota.keystore")
    if (pinnedKeystore.exists()) {
        signingConfigs {
            create("vorota") {
                storeFile = pinnedKeystore
                storePassword = "android"
                keyAlias = "vorota"
                keyPassword = "android"
            }
        }
    }
    buildTypes {
        debug {
            if (pinnedKeystore.exists()) signingConfig = signingConfigs.getByName("vorota")
        }
        release {
            // R8: APK ужимается с ~16 до ~1-2 МБ — по медленной связи это важно
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (pinnedKeystore.exists()) signingConfig = signingConfigs.getByName("vorota")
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
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")

    testImplementation("junit:junit:4.13.2")
}
