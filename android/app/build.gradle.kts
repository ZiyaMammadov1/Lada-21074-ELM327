plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "az.vazpanel"
    compileSdk = 34

    defaultConfig {
        applicationId = "az.vazpanel"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1-demo"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
