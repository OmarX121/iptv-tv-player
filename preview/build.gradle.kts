// Screenshot-only module: renders the app's layouts with Paparazzi. Not part of the APK.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("app.cash.paparazzi") version "1.3.5"
}
android {
    namespace = "com.iptv.tv"
    compileSdk = 35
    defaultConfig { minSdk = 24 }
    sourceSets["main"].res.srcDirs("../app/src/main/res")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-ui:1.5.1")
    testImplementation("com.google.zxing:core:3.5.3")
}
