plugins {
    id("com.android.application")
}

android {
    namespace = "com.aidrive.assist.yolopv2experiment"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aidrive.assist.yolopv2experiment"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-yolopv2-drivable-area-experiment"

        // This phase is emulator-only; package the ABI of emulator-5554 only.
        ndk {
            abiFilters += "x86_64"
        }
    }

    androidResources {
        noCompress += "onnx"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
}
