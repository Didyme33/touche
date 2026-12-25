import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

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

    namespace = "com.didyme.touche"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.didyme.touche"
        minSdk = 29
        targetSdk = 35
        versionCode = 64
        versionName = "0.14.0"
        // `-Ppixel` : arm64 seul, pour l'APK envoyé au téléphone ; sinon aussi x86_64 (émulateur).
        ndk { abiFilters += if (project.hasProperty("pixel")) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64") }
    }

    // Deux versions, même identifiant : « reserve » emprunte les modèles à Réserve et n'a pas le
    // réseau ; « autonome » les télécharge elle-même (depuis Hugging Face seulement), et passe
    // quand même par Réserve si elle est installée. Tout le code réseau est dans src/autonome.
    flavorDimensions += "modeles"
    productFlavors {
        create("reserve") {
            dimension = "modeles"
            isDefault = true
            buildConfigField("boolean", "AUTONOMOUS", "false")
        }
        create("autonome") {
            dimension = "modeles"
            buildConfigField("boolean", "AUTONOMOUS", "true")
        }
    }

    buildTypes {
        // Le debug s'installe à côté du release (et permet `run-as` pour inspecter les fichiers).
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Clé commune à Réserve, Verbatim, Glyphe et Touche : la permission « signature »
            // de Réserve ne s'accorde qu'aux applis signées comme elle.
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // Couche ReserveFs : les moteurs lisent les modèles prêtés par Réserve (cpp/reserve_fs.c).
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    packaging {
        jniLibs {
            // Bibliothèques compressées dans l'APK (onnxruntime : 22 Mo sinon) ; API C/C++ de sherpa inutiles.
            useLegacyPackaging = true
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }

    androidResources { noCompress += listOf("onnx", "tflite") }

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

// Trois moteurs : sherpa-onnx (fichier local, le même que Verbatim) pour la dictée, LiteRT-LM (le
// moteur des résumés de Verbatim) pour la reformulation, LiteRT pour le scanner. Aucune bibliothèque réseau ; Touche n'a pas
// la permission Réseau.

// LiteRT 2.x tire les bibliothèques Google Play (livraison de modèles par le Play Store,
// AiPackModelProvider) : jamais utilisées ici, et elles ajoutaient des services au manifeste.
configurations.configureEach {
    exclude(group = "com.google.android.play")
    exclude(group = "com.google.android.gms")
}
dependencies {
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    // La puce d'IA du Tensor G6 : même version de LiteRT que celle de LiteRT-LM 0.20.1.
    implementation("com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.1")
    // Scanner : PaddleOCR de Glyphe (LiteRT), viseur CameraX.
    implementation("com.google.ai.edge.litert:litert:2.4.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    // Le moteur (`keyboard/`) est du Kotlin pur : il se teste sur la JVM, sans émulateur.
    testImplementation(libs.junit)
    // org.json d'Android n'est qu'un bouchon sur la JVM : les tests lisent le catalogue avec le vrai.
    testImplementation("org.json:json:20240303")
}
