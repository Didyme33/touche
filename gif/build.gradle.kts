import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Touche GIF : petite app à part, la seule de la famille Touche à avoir le réseau. Elle cherche
// les GIF sur Klipy pour le clavier, qui n'a pas le réseau. Aucune bibliothèque : HttpURLConnection
// et org.json d'Android.
// Clé de publication, hors du dépôt : ~/.gradle/gradle.properties donne le chemin de son
// fichier de réglages (didyme.signing=…). Sans elle, la release ne se construit pas : mieux
// qu'un APK signé d'une autre clé, qu'Android refuserait d'installer par-dessus.
val releaseSigning = providers.gradleProperty("didyme.signing").orNull
    ?.let { path -> Properties().apply { file(path).inputStream().use { load(it) } } }

android {
    signingConfigs {
        create("release") {
            releaseSigning?.let { p ->
                storeFile = file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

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
            // Clé commune à Réserve, Verbatim, Glyphe et Touche : la permission « signature »
            // de Réserve ne s'accorde qu'aux applis signées comme elle.
            signingConfig = signingConfigs.getByName("release")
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
