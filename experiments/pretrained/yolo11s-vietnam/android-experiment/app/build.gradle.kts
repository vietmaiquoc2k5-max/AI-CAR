plugins { id("com.android.application") }

android {
    namespace = "com.aidrive.yolo11sexperiment"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.aidrive.yolo11stest"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-yolo11s-experiment"
    }
    androidResources { noCompress += "onnx" }
}

dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}
