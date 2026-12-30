plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// De emulator (x86_64) heeft geen NPU en krijgt de gewone bibliotheek.
val abi = project.findProperty("abi") as String? ?: "arm64-v8a"

android {
    namespace = "be.tomtech.remassist"
    compileSdk = 35
    defaultConfig {
        applicationId = "be.tomtech.remassist"
        minSdk = 31
        targetSdk = 35
        versionCode = 6
        versionName = "0.6"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // De emulatortest bouwt met -Pabi=x86_64.
        ndk { abiFilters += abi }
    }
    buildTypes {
        // De APK om te gebruiken: een debug-versie voert de rekenlussen op het toestel veel trager uit.
        release { isDebuggable = false; isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs {
            // De NPU laadt haar deel als los bestand, dus de bibliotheken moeten uitgepakt worden.
            useLegacyPackaging = true
            // Enkel de NPU van de OnePlus 15 (Hexagon V81); andere toestellen rekenen op de processor.
            excludes += listOf("Dsp", "DspV66Skel", "DspV66Stub", "Gpu").map { "**/libQnn$it.so" }
            excludes += listOf(68, 69, 73, 75, 79).flatMap { listOf("**/libQnnHtpV${it}Skel.so", "**/libQnnHtpV${it}Stub.so") }
        }
    }
    androidResources { noCompress += "onnx" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    // Latere versies (vanaf 1.29) voegen telemetrie en internettoegang toe.
    val ort = "1.24.3"
    implementation(if (abi == "arm64-v8a") "com.microsoft.onnxruntime:onnxruntime-android-qnn:$ort" else "com.microsoft.onnxruntime:onnxruntime-android:$ort")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    testImplementation("junit:junit:4.13.2")
}
