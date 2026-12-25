import org.gradle.api.tasks.Copy

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val copyProductionMessageSources = tasks.register<Copy>("copyProductionMessageSources") {
    from(rootProject.file("../../app/src/main/java")) {
        include(
            "com/freelink/app/data/MessageModels.kt",
            "com/freelink/app/data/MessageStore.kt",
            "com/freelink/app/data/PeerSessionRegistry.kt",
            "com/freelink/app/data/RelayRetrySchedule.kt",
            "com/freelink/app/data/RelayAttemptQueue.kt",
            "com/freelink/app/data/RelayRoutingPolicy.kt",
            "com/freelink/app/data/StoreAndForwardRouter.kt",
            "com/freelink/app/data/RelayDispatchCoordinator.kt",
            "com/freelink/app/security/LocalVault.kt",
            "com/freelink/app/voice/VoiceCallControlFrame.kt",
            "com/freelink/app/voice/VoiceMediaFrame.kt",
            "com/freelink/app/voice/VoiceCallController.kt",
            "com/freelink/app/voice/VoiceAudioEngine.kt"
        )
    }
    into(layout.buildDirectory.dir("generated/freelinkProductionSources"))
}

android {
    namespace = "com.freelink.p2pkitpoc"

    sourceSets {
        getByName("main") {
            kotlin.directories += layout.buildDirectory.dir("generated/freelinkProductionSources").get().asFile.absolutePath
        }
    }
    compileSdk = 36

    defaultConfig {
        applicationId = "com.freelink.p2pkitpoc"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0-poc"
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
    implementation("io.github.p2pkit:p2p-network-provisioning-android-android:0.8.0-rc16")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.named("preBuild").configure {
    dependsOn(copyProductionMessageSources)
}
