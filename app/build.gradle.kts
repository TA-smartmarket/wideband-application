plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.smartmarket.kiosk"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.smartmarket.kiosk"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "3.0"

        // UWB positioning server (Flask, wideband-positioning repo). Default: the
        // online server. For a local server override the value, for example from
        // an Android emulator:  -PUWB_BASE_URL=http://10.0.2.2:8080/
        val uwbBaseUrl = (project.findProperty("UWB_BASE_URL") as String?) ?: "https://uwb.103-155-224-184.sslip.io/"
        val uwbTagId = (project.findProperty("UWB_TAG_ID") as String?) ?: "tag-1"

        buildConfigField("String", "UWB_BASE_URL", "\"$uwbBaseUrl\"")
        buildConfigField("String", "UWB_TAG_ID", "\"$uwbTagId\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions { unitTests.isReturnDefaultValues = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.cardview:cardview:1.0.0")

    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")

    // Coroutines (explicit)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Networking (UWB positioning polling; REST only, no Retrofit needed)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Unit tests
    testImplementation("junit:junit:4.13.2")
    // The JSON classes of android.jar are empty stubs in JVM tests.
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}