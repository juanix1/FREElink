plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.freelink.p2pkitpoc"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.freelink.p2pkitpoc"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-poc"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.runtime:runtime")
    implementation("io.github.p2pkit:p2p-transport-lan-android:0.8.0-rc16")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
