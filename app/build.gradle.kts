plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// One code base, two audiences. The public build is published on Google Play and F-Droid; the
// private one adds what only this workstation can serve (cleaning and transcription by the
// computer behind the WebDAV folder). Its version code stays 500 ahead, so a public release can
// never land on the phone as an "update" and quietly take those features away.
val baseVersionCode = 31
val baseVersionName = "1.18.1"

android {
    namespace = "com.freedomfighter.readersrecorder"
    compileSdk = 36

    defaultConfig {
        // the speech module's native code (whisper, llama, the voice model's engine) comes for these two only
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        applicationId = "com.freedomfighter.readersrecorder"
        minSdk = 26
        targetSdk = 36
        versionCode = baseVersionCode
        versionName = baseVersionName
    }

    flavorDimensions += "audience"
    productFlavors {
        create("publique") {
            dimension = "audience"
            // Published on Google Play and F-Droid. A cloud folder is an export: the phone sends
            // what it made and waits for nothing in return.
            buildConfigField("boolean", "PRIVATE", "false")
        }
        create("prive") {
            dimension = "audience"
            // Never published: the computer behind the WebDAV folder cleans, transcribes and
            // summarises. Same application id, so it updates the app already on the phone.
            versionCode = baseVersionCode + 500
            versionNameSuffix = "-prive"
            buildConfigField("boolean", "PRIVATE", "true")
        }
    }

    buildTypes { release { isMinifyEnabled = false } }
    // Named here as well as in :speech: this is where the native libraries get stripped on packaging.
    ndkVersion = "27.1.12297006"
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":speech"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    // org.json is only a stub in plain JVM tests
    testImplementation("org.json:json:20240303")
}
