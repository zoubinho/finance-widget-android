plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.marketwidget"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.marketwidget"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0-phase1"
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
}

dependencies {
    implementation(libs.androidx.glance.appwidget)

    testImplementation(libs.junit)
}
