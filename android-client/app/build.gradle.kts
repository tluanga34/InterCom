import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.intercomm"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.intercomm"
        minSdk = 26
        // Moving to 37 requires requesting ACCESS_LOCAL_NETWORK at runtime.
        targetSdk = 36
        versionCode = 23
        versionName = "0.14.1"
    }
    // Every release must be signed with the same key, or phones refuse the update. Keep a copy of both files.
    val key = rootProject.file("keystore.properties")
    if (key.exists()) {
        val values = Properties().apply { key.inputStream().use(::load) }
        signingConfigs.create("release") {
            storeFile = rootProject.file("release.jks")
            storePassword = values.getProperty("password")
            keyAlias = "intercomm"
            keyPassword = values.getProperty("password")
        }
    }
    buildTypes.getByName("release") {
        signingConfig = signingConfigs.findByName("release")
        // R8 removes unused code. Keep each release's mapping.txt, which makes its crash reports readable.
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        ndk { abiFilters += "arm64-v8a" } // 64-bit phones only, which makes it smaller.
    }
    packaging { jniLibs { useLegacyPackaging = true } } // Compresses the voice libraries in the APK.
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

/** Builds the signed app and puts it on the server, which offers it to phones. */
tasks.register<Copy>("publishApp") {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("app-release.apk", "output-metadata.json") }
    into(rootProject.file("../backend/app"))
}

dependencies {
    implementation("io.livekit:livekit-android:2.32.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    // QR codes: CameraX for the picture, ZXing to read and draw them. Both work offline.
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.zxing:core:3.6.0")

    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
