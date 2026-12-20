plugins { id("com.android.application") }

android {
    namespace = "jp.smdlab.auracalib"
    compileSdk = 36
    defaultConfig {
        applicationId = "jp.smdlab.auracalib"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
        // The puck is arm64; the OpenCV package carries every ABI otherwise (about 100 MB)
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.opencv:opencv:4.12.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // The head's pose and the eyes' views, for the camera-to-head calibration
    implementation("androidx.xr.runtime:runtime:1.0.0")
    implementation("androidx.xr.arcore:arcore:1.0.0")
    // The check seen with the eyes: the board's squares drawn in the world, on the real board
    implementation("androidx.xr.scenecore:scenecore:1.0.1")
    testImplementation("junit:junit:4.13.2")
}
