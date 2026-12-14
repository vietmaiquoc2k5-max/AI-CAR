plugins { id("com.android.application") }
android {
    namespace = "com.aidrive.traffic71"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.aidrive.traffic71"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "7.1-research"
        ndk { abiFilters += "x86_64" }
    }
}
dependencies { implementation(files("../../data/sqlite-android-3550000.aar")) }
