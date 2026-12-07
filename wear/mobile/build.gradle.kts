plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "golf.tempo.phone"
    compileSdk = 34
    defaultConfig {
        // Same id and signing key as the watch app: required for the Wear OS data layer.
        applicationId = "golf.tempo.swing"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "0.9.2"
    }
    signingConfigs {
        create("shared") {
            storeFile = file("../signing/tempo.keystore")
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("shared") }
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("shared") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("androidx.core:core:1.13.1")
}
