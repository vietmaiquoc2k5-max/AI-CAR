plugins {
    id("com.android.application")
}

android {
    namespace = "com.aidrive.vtsrtest54"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aidrive.vtsrtest54"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-experiment"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("androidx.core:core-ktx:1.17.0")
    testImplementation("junit:junit:4.13.2")
}
