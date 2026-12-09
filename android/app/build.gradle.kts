plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vyren.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vyren.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 29
        versionName = "19.11-voice-fix"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("vyren-debug.keystore")
            storePassword = "vyrendebug"
            keyAlias = "vyrendebug"
            keyPassword = "vyrendebug"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
}
