plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ir.hamyardanesh.smsgateway"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.hamyardanesh.smsgateway"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
}
