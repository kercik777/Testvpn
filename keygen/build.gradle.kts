plugins {
    // No versions: plugins resolve from the buildSrc classpath (AGP 8.8.1 / Kotlin 2.0.21),
    // same as the :app module. Explicit versions here conflict with the classpath plugins.
    id("com.android.application")
    id("kotlin-android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "tkm.vitamin.keygen"
    compileSdk = 35

    defaultConfig {
        applicationId = "tkm.vitamin.keygen"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Temporary tester signing. Use a separate private key for public distribution.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}
