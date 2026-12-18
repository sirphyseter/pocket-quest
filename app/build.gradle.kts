plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Application ID: the app's identity on F-Droid and on every phone. It must be final before the first
// public release (changing it later makes a different app that can't update the old one).
// The Kotlin package / namespace below stays "de.taschengeld.app" either way.
val appId = "io.github.sirphyseter.pocketquest"

// F-Droid builds and signs the release itself, so the release build is unsigned by default.
// For a quick local install: ./gradlew assembleRelease -PlocalDebugSign=true (signs with the debug key).
val localDebugSign = (findProperty("localDebugSign") as String?)?.toBoolean() == true

android {
    namespace = "de.taschengeld.app"
    compileSdk = 35
    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "1.5"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (localDebugSign) signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // No Google-encrypted dependency metadata block in the APK (F-Droid policy)
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Optional Maven mirror for Robolectric's Android jars: -Drobolectric.dependency.repo.url=...
            System.getProperty("robolectric.dependency.repo.url")?.let { url -> all { it.systemProperty("robolectric.dependency.repo.url", url) } }
            // Record screenshots: -Droborazzi.test.record=true
            System.getProperty("roborazzi.test.record")?.let { v -> all { it.systemProperty("roborazzi.test.record", v) } }
        }
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.glance:glance-appwidget-testing:1.1.1")
    testImplementation("androidx.work:work-testing:2.10.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
