plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.dean.mlbbcoach"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dean.mlbbcoach"
        minSdk = 29
        targetSdk = 35
        versionCode = 7
        versionName = "0.5.1"
        // Only 64-bit ARM (the POCO F8 Ultra). Keeps ML Kit's native text-reader libs from bloating the APK.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            // Strip unused code so the APK stays small enough to send to the phone.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Personal app: signed with the same debug key, so it installs over the debug build.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    // The latest /data files are bundled into the APK so the app works offline from first launch.
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/bundledData"))
}

val bundleData by tasks.registering(Copy::class) {
    from(rootProject.file("data")) { include("*.json") }
    into(layout.buildDirectory.dir("generated/bundledData/data"))
}
tasks.named("preBuild") { dependsOn(bundleData) }

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("io.coil-kt:coil-compose:2.7.0")   // hero icons (cached on disk)
    // On-device text reading. "Bundled" model: works offline; images never leave the phone.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
}
