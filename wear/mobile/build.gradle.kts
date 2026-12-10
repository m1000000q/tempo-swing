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
        versionCode = 17
        versionName = "0.15"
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
    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { t -> System.getenv("ROBOLECTRIC_DIR")?.let { t.systemProperty("robolectric.offline", "true"); t.systemProperty("robolectric.dependency.dir", it) } } }
}
dependencies {
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
