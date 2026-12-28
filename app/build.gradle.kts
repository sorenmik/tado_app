plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "dk.somi.radiators"
    compileSdk = 35

    defaultConfig {
        applicationId = "dk.somi.radiators"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "LOGIN_URL", "\"https://login.tado.com\"")
        buildConfigField("String", "API_URL", "\"https://my.tado.com\"")
        buildConfigField("String", "TADO_APP", "\"com.tado\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Private app, installed by hand: this PC's debug key is the signing key.
            signingConfig = signingConfigs.getByName("debug")
        }
        // The release build, pointed at tools/mock-tado on this PC as seen from the emulator.
        create("mock") {
            initWith(getByName("release"))
            applicationIdSuffix = ".mock"
            matchingFallbacks += "release"
            buildConfigField("String", "LOGIN_URL", "\"http://10.0.2.2:8787\"")
            buildConfigField("String", "API_URL", "\"http://10.0.2.2:8787\"")
            // Lets "adb shell cmd notification post" play the part of the tado app.
            buildConfigField("String", "TADO_APP", "\"com.android.shell\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
