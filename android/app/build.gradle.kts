import java.security.KeyStore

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
        versionCode = 37
        versionName = "0.37"
    }
    // Daimi imza acari (GitHub sirrinden): yeni APK kohnenin ustune "yenileme" kimi qurasdirilir.
    // Sirr yoxdursa adi debug acari islenir.
    signingConfigs {
        getByName("debug") {
            val path = System.getenv("VAZ_KEYSTORE")
            if (!path.isNullOrBlank()) {
                val pass = System.getenv("VAZ_KEYSTORE_PASSWORD").orEmpty().trim()
                val ks = KeyStore.getInstance("PKCS12")
                file(path).inputStream().use { ks.load(it, pass.toCharArray()) }
                storeFile = file(path)
                storeType = "PKCS12"
                storePassword = pass
                keyAlias = ks.aliases().nextElement()
                keyPassword = pass
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.13")
}
