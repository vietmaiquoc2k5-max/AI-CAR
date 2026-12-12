plugins { id("com.android.application") }
android {
    namespace = "com.aidrive.hybridlab"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.aidrive.hybridlab"
        minSdk = 26
        targetSdk = 35
        ndk.abiFilters += "x86_64"
    }
    packaging.jniLibs.useLegacyPackaging = true
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("com.google.android.material:material:1.10.0")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("com.google.ai.edge.litert:litert:2.3.0")
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
}
