plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.nightscout.tv"
    compileSdk = 35

    kotlinOptions { jvmTarget = "1.8" }

    defaultConfig {
        applicationId = "app.nightscout.tv"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "1.4.20"
    }
}
