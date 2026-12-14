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
        versionCode = 3
        versionName = "7.4-navigation"
        testInstrumentationRunner = providers.gradleProperty("pilotTestRunner").getOrElse("com.aidrive.gpspilot72.PackageValidationInstrumentation")
        ndk { abiFilters += pilotAbi }
    }
    providers.gradleProperty("pilotDebugKeystore").orNull?.let { path ->
        signingConfigs.getByName("debug").storeFile = file(path)
    }
    sourceSets.getByName("androidTest").assets.srcDir("../../../hybrid-navigation-7.4/data/androidTestAssets")
}
dependencies {
    implementation(files("../../data/sqlite-android-3550000.aar"))
    implementation("org.maplibre.gl:android-sdk:12.3.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(files("../../../hybrid-navigation-7.4/data/brouter-core-1.7.10.jar"))
}
