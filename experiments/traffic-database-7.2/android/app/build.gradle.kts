plugins { id("com.android.application") }
val pilotAbi = providers.gradleProperty("pilotAbi").getOrElse("arm64-v8a")
require(pilotAbi in setOf("arm64-v8a", "x86_64"))
android {
    namespace = "com.aidrive.gpspilot72"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.aidrive.gpspilot72"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "7.2-pilot"
        testInstrumentationRunner = "com.aidrive.gpspilot72.PackageValidationInstrumentation"
        ndk { abiFilters += pilotAbi }
    }
}
dependencies {
    implementation(files("../../data/sqlite-android-3550000.aar"))
    testImplementation("junit:junit:4.13.2")
}
