plugins {
    id("com.android.application")
}

android {
    namespace = "com.aidrive.assist"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aidrive.assist"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2-experimental"
    }
}

dependencies {
    val cameraX = "1.4.2"
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.google.android.material:material:1.10.0")
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    implementation("com.google.ai.edge.litert:litert:2.3.0")
    implementation("com.google.ai.edge.litert:litert-gpu:2.3.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty(
        "traffic.light.output.dir",
        rootProject.file("experiments/traffic-lights-6.4/output").absolutePath
    )
    providers.gradleProperty("trafficLightEvalZip").orNull?.let { archivePath ->
        systemProperty("traffic.light.eval.zip", archivePath)
    }
}

// The standalone LiteRT 2.3.0 API is published with Kotlin 2.4 metadata while this
// Android Gradle Plugin's built-in Kotlin compiler is 2.2; the Java ABI remains compatible.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
}
