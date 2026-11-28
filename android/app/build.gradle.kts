plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "it.oz73.ricalcastella"
    compileSdk = 35

    defaultConfig {
        applicationId = "it.oz73.ricalcastella"
        minSdk = 28
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
        // il Pixel e i telefoni recenti usano solo questa architettura
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val camera = "1.4.1"
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.camera:camera-camera2:$camera")
    implementation("androidx.camera:camera-lifecycle:$camera")
    implementation("androidx.camera:camera-view:$camera")
    implementation("org.opencv:opencv:4.12.0")
}
