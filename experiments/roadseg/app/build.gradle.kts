plugins {
    id("com.android.application")
}

android {
    namespace = "com.aidrive.assist.roadsegexperiment"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aidrive.assist.roadsegexperiment"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-roadseg-experiment"
    }

    androidResources {
        noCompress += "tflite"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.tracing:tracing:1.2.0")
    implementation("com.google.ai.edge.litert:litert:2.3.0")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
}

