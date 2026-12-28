plugins { id("com.android.application") }

android {
    namespace = "mx.mexinlabs.mechdogvision"
    compileSdk = 35
    defaultConfig {
        applicationId = "mx.mexinlabs.mechdogvision"
        minSdk = 24
        targetSdk = 35
        versionCode = 36
        versionName = "0.36"
        ndk { abiFilters += "arm64-v8a" }
    }
    androidResources { noCompress += listOf("tflite", "wav") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.activity:activity-ktx:1.10.1")
    // Reconocimiento de voz offline (la app de Google del Redmi es de 2021 y su servidor ya no responde).
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    // La IA corre en C (native/mechdogia.c) contra libLiteRt.so 2.4.1, ambas en src/main/jniLibs.
}
