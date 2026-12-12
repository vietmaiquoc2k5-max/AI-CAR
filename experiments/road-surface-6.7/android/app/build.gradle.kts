plugins { id("com.android.application") }
val repo = rootProject.file("../../..")
val stageSources = tasks.register<Copy>("stageExistingPerceptionSources") {
    from(repo.resolve("app/src/main/java/com/aidrive/assist/ai")) {
        include("Yolo26nDetector.kt", "ObjectTracker.kt", "VietnamTrafficSignDetector.kt", "VietnamSignGeometry.kt")
    }
    into(layout.buildDirectory.dir("generated/perception"))
}
tasks.matching { it.name=="compileDebugKotlin" }.configureEach { dependsOn(stageSources) }
android {
 namespace="com.aidrive.roadlab"
 compileSdk=37
 defaultConfig { applicationId="com.aidrive.roadlab"; minSdk=26; targetSdk=35; versionCode=1; versionName="6.7.1-internal"; ndk.abiFilters += "x86_64" }
 packaging.jniLibs.useLegacyPackaging=true
 sourceSets.getByName("main").kotlin.srcDirs(rootProject.file("../core"),layout.buildDirectory.dir("generated/perception").get().asFile)
 sourceSets.getByName("test").kotlin.srcDir(rootProject.file("../tests"))
}
dependencies {
 implementation("com.google.guava:guava:33.5.0-android")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
 implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.10.0")
 implementation("androidx.lifecycle:lifecycle-livedata:2.10.0")
 implementation("androidx.lifecycle:lifecycle-process:2.10.0")
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("androidx.activity:activity-ktx:1.10.1")
 implementation("com.google.android.material:material:1.10.0")
 implementation("androidx.camera:camera-core:1.4.2")
 implementation("androidx.camera:camera-camera2:1.4.2")
 implementation("androidx.camera:camera-lifecycle:1.4.2")
 implementation("androidx.camera:camera-view:1.4.2")
 implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
 implementation("com.google.ai.edge.litert:litert:2.3.0")
 implementation("com.google.ai.edge.litert:litert-gpu:2.3.0")
 testImplementation("junit:junit:4.13.2")
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check") }
