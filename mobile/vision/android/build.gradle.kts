group = "com.mrfit.vision"
version = "0.1.0"

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mrfit.vision"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Flutter needs VisionPlugin in src/main/kotlin. The other packages sit directly in mobile/vision/, as laid out in Roles.txt.
    sourceSets {
        getByName("main") {
            kotlin.srcDirs("../pose", "../filter", "../calibration", "../camera")
        }
        getByName("test") {
            kotlin.srcDirs("../test")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    // 1.x needs minSdk 28; the app supports 26.
    implementation("com.google.mediapipe:tasks-vision:0.10.35")
    testImplementation("junit:junit:4.13.2")
}
