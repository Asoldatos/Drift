import java.util.Properties

plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }

// The signing key stays out of git. Without it the build falls back to the debug key.
val signing = Properties().apply { rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "app.drift"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "app.drift.photo"; minSdk = 29; targetSdk = 36; versionCode = 1; versionName = "1.0"
        ndk { abiFilters += (project.findProperty("abis") as String? ?: "arm64-v8a,armeabi-v7a").split(",") }
        // Only for slow emulators: -PdepthArea=20000 gives the depth model a tiny picture. Never ship that.
        buildConfigField("int", "DEPTH_AREA", (project.findProperty("depthArea") ?: "490000").toString())
    }
    androidResources { noCompress += "onnx"; localeFilters += listOf("en", "el") }
    signingConfigs { if (signing.isNotEmpty()) create("release") {
        storeFile = rootProject.file(signing.getProperty("file")); storePassword = signing.getProperty("password"); keyAlias = "drift"; keyPassword = signing.getProperty("password") } }
    buildTypes { release {
        isMinifyEnabled = true; isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro")
        signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
}
