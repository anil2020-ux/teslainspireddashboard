plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Same version as the dashboard
@Suppress("UNCHECKED_CAST")
val newest = (groovy.json.JsonSlurper().parse(rootProject.file("app/src/main/assets/whatsnew.json")) as List<Map<String, Any>>).first()

android {
    namespace = "com.driveos.phone"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.driveos.phone"
        minSdk = 26
        targetSdk = 34
        versionCode = newest["code"] as Int
        versionName = newest["name"] as String
    }

    // Same key on every build, so a new APK installs over the old one
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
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

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
}
