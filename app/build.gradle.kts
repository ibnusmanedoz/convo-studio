import java.util.Properties

// :app — the single-module Convo Studio app (Compose UI + pure-Java synthesis core).
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing: the CI workflow writes the keystore into .ci-keystore/ and exports these
// env vars. With no keystore present (a plain local build) we fall back to the debug key so
// ./gradlew :app:assembleRelease still works.
val keystoreFile: String? = System.getenv("CONVO_KEYSTORE_FILE")
    ?: file("keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }.getProperty("storeFile")
    }

android {
    namespace = "com.kashmoni.convo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kashmoni.convo"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "1.6.0"
        resourceConfigurations += listOf("en")
    }

    signingConfigs {
        if (keystoreFile != null && file(keystoreFile).exists()) {
            create("convo") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("CONVO_KEYSTORE_PASSWORD") ?: "kashmoni-convo"
                keyAlias = System.getenv("CONVO_KEY_ALIAS") ?: "convo"
                keyPassword = System.getenv("CONVO_KEY_PASSWORD") ?: "kashmoni-convo"
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Signed with the stable CI key when available, so builds install over each other.
            signingConfig = signingConfigs.findByName("convo") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)

    debugImplementation(libs.androidx.ui.tooling)
}
