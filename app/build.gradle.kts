plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.didyme.touche"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.didyme.touche"
        minSdk = 29
        targetSdk = 35
        versionCode = 11
        versionName = "0.3.3"
    }

    buildTypes {
        // Le debug s'installe à côté du release (et permet `run-as` pour inspecter les fichiers).
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Provisoire : signé avec la clé de debug, comme Verbatim et Glyphe (même certificat,
            // indispensable pour la permission « signature » de Réserve).
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Aucune dépendance : le clavier n'embarque que la bibliothèque standard Kotlin.
// Rien qui puisse appeler le réseau, rien à auditer.
dependencies {
    // Le moteur (`keyboard/`) est du Kotlin pur : il se teste sur la JVM, sans émulateur.
    testImplementation(libs.junit)
}
