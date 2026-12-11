plugins { id("com.android.application") }

val optimizeSigns = providers.gradleProperty("optimizeSigns").isPresent
val fullSignExperiment = providers.gradleProperty("fullSignExperiment").isPresent
val fullSignDirectory = rootProject.file(if (optimizeSigns) "../../../signs-6.4.2" else "../../../signs-6.4.1")

abstract class StageVehicleModelAsset : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    abstract val modelSource: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDirectory: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun stage() {
        val source = modelSource.get().asFile
        val destination = outputDirectory.file(source.name).get().asFile
        destination.parentFile.mkdirs()
        source.copyTo(destination, overwrite = true)
    }
}

android {
    namespace = "com.aidrive.yolo11sexperiment"
    compileSdk = 37
    defaultConfig {
        applicationId = if (optimizeSigns) "com.aidrive.signs642" else if (fullSignExperiment) "com.aidrive.signs641" else "com.aidrive.yolo11stest"
        if (optimizeSigns) {
            providers.gradleProperty("benchmarkAbi").orNull?.let { requestedAbi ->
                require(requestedAbi in listOf("x86_64", "arm64-v8a"))
                ndk { abiFilters += requestedAbi }
            }
            if (providers.gradleProperty("emulatorOnly").isPresent) {
                ndk { abiFilters += "x86_64" }
            }
        }
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-yolo11s-experiment"
    }
    androidResources { noCompress += "onnx" }
    if (fullSignExperiment) {
        // Extract native libraries so the benchmark can identify the loaded ABI in /proc/self/maps.
        packaging.jniLibs.useLegacyPackaging = true
        sourceSets.getByName("main").apply {
            kotlin.srcDir(fullSignDirectory.resolve("android"))
            assets.srcDir(rootProject.file("../../../signs-6.4.1/assets"))
            manifest.srcFile(fullSignDirectory.resolve("android/AndroidManifest.xml"))
        }
    }
}

val stageVehicleModelAsset = tasks.register<StageVehicleModelAsset>("stageVehicleModelAsset") {
    modelSource.set(rootProject.layout.projectDirectory.file("../../../../app/src/main/assets/yolo26n_w8a32.tflite"))
    outputDirectory.set(layout.buildDirectory.dir("generated/vehicle-assets"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(
        stageVehicleModelAsset,
        StageVehicleModelAsset::outputDirectory,
    )
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("com.google.ai.edge.litert:litert:2.3.0")
    implementation("com.google.ai.edge.litert:litert-gpu:2.3.0")
    implementation("androidx.camera:camera-core:1.4.2")
}

// LiteRT 2.3.0 publishes Kotlin 2.4 metadata; the Android plugin compiler is Kotlin 2.2.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
}
