plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The first entry in whatsnew.json is this version. The update screen reads the same file.
@Suppress("UNCHECKED_CAST")
val newest = (groovy.json.JsonSlurper().parse(file("src/main/assets/whatsnew.json")) as List<Map<String, Any>>).first()
// Only for testing the updater: an "old" build that looks for updates at this address
val testUpdate = findProperty("testUpdate") as String?

android {
    namespace = "com.driveos"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.driveos"
        minSdk = 26
        // Android 9 on purpose: newer targets lose the right to switch and join Wi-Fi inside the app
        targetSdk = 28
        versionCode = if (testUpdate != null) 1 else newest["code"] as Int
        versionName = if (testUpdate != null) "0.1.0" else newest["name"] as String
        buildConfigField("String", "UPDATE_URL", "\"${testUpdate ?: "https://github.com/anil2020-ux/teslainspireddashboard/releases/download/latest"}\"")
        manifestPlaceholders["cleartext"] = testUpdate != null
    }

    // Same key on every build, so a new APK installs over the old one and keeps the trip log
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media3:media3-session:1.5.1")   // to search and play BitChord from inside DriveOS
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("com.google.zxing:core:3.5.3")   // the QR code for a live share link

    // Map rendering (open source, no API key)
    implementation((findProperty("mapLib") as String?) ?: "org.maplibre.gl:android-sdk-opengl:12.3.1")
}
