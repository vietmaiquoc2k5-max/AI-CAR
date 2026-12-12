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
        providers.gradleProperty("benchmarkAbi").orNull?.let { abi ->
            require(abi in setOf("x86_64", "arm64-v8a"))
            ndk.abiFilters += abi
        }
    }
    buildTypes {
        getByName("debug") {
            if (providers.gradleProperty("internalVietnamSigns").isPresent) {
                applicationIdSuffix = ".internal"
                // Reuse an existing local debug certificate to update without uninstalling/data loss.
                providers.gradleProperty("internalDebugStoreFile").orNull?.let { path ->
                    signingConfig = signingConfigs.getByName("debug").apply {storeFile = rootProject.file(path)}
                }
            }
        }
    }
}

// Explicit local-only opt-in: model weights are never checked in or bundled in release.
if (providers.gradleProperty("internalVietnamSigns").isPresent) {
    val privateSignAssets = tasks.register<Copy>("preparePrivateVietnamSignAssets") {
        from(rootProject.file("experiments/signs-6.4.2/models/tflite-float/signs-640_float32.tflite")) { rename { "vietnam_signs_fp32.tflite" } }
        from(rootProject.file("experiments/signs-6.4.2/models/signs-640-weights-fp16.tflite")) { rename { "vietnam_signs_fp16.tflite" } }
        from(rootProject.file("experiments/pretrained/yolo11s-vietnam/best.onnx")) { rename { "vietnam_sign_reference.onnx" } }
        from(rootProject.file("experiments/pretrained/yolo11s-vietnam/android-experiment/app/src/main/assets/benchmark")) { into("sign_checks") }
        into(layout.buildDirectory.dir("privateVietnamSignAssets"))
        doFirst { require(source.files.size >= 9) { "Verified local models and seven fixtures are required" } }
    }
    android.sourceSets.getByName("debug").assets.srcDir(layout.buildDirectory.dir("privateVietnamSignAssets").get().asFile)
    tasks.matching { it.name == "mergeDebugAssets" }.configureEach { dependsOn(privateSignAssets) }
    android.packaging.jniLibs.useLegacyPackaging = true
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
    systemProperty("vietnam.sign.metadata", rootProject.file("app/src/main/assets/vietnam_sign_classes.json").absolutePath)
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
