plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Touche GIF : petite app à part, la seule de la famille Touche à avoir le réseau. Elle cherche
// les GIF sur Klipy pour le clavier, qui n'a pas le réseau. Aucune bibliothèque : HttpURLConnection
// et org.json d'Android.
android {
    namespace = "com.didyme.touchegif"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.didyme.touchegif"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Même clé que Touche : indispensable pour la permission « signature ».
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
