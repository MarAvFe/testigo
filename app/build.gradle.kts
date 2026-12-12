plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.riotcorder"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.riotcorder"
        // 26 (Android 8.0): MediaRecorder.setNextOutputFile and detached SurfaceTexture, both load-bearing.
        // Covers roughly 95% of phones in use; going lower means a different recording design.
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// No AndroidX or other libraries: the app uses only the platform, so it stays small and has nothing to update.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
