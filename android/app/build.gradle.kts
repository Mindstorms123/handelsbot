plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.handelsbot"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.handelsbot"
        minSdk = 31 // Android 12: Benachrichtigungs-Aktionen mit Geräteentsperrung
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        ndk { abiFilters += "arm64-v8a" } // Pixel 8a, die CLI gibt es nur für arm64
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Die Scalable-CLI liegt als libsc.so in jniLibs. Sie muss als echte Datei im
    // nativeLibraryDir landen, sonst kann Android sie nicht ausführen (W^X-Regel).
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    buildFeatures { compose = true }

    compileOptions {
        // Das Engine-Modul ist für Java 17 gebaut
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation(project(":engine"))
}
