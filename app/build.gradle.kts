plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "pl.darknespl.starkhud"
    compileSdk = 36

    defaultConfig {
        applicationId = "pl.darknespl.starkhud"
        minSdk = 26
        targetSdk = 35
        versionCode = runNumber
        versionName = "1.0.$runNumber"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    androidResources {
        noCompress += listOf("task", "tflite")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        // Stały podpis dla każdego buildu (GitHub Actions, Stark Build,
        // lokalnie): jawnie wskazujemy wspólny keystore z repozytorium.
        // Bez tego AGP generuje losowy certyfikat debug na każdej maszynie
        // CI, a Android odrzuca aktualizację podpisaną innym certyfikatem
        // niż zainstalowana wersja („Nie zainstalowano aplikacji”).
        // Plik keystore/debug.keystore musi istnieć — bez niego build
        // świadomie kończy się błędem podpisu zamiast po cichu podpisać
        // APK innym kluczem i zepsuć aktualizacje.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Optional future release signing. A private key is never stored in
        // this repository; CI would inject it from GitHub Secrets and point
        // STARK_KEYSTORE_FILE at a temp file. Until that migration happens,
        // the release build type falls back to the same shared debug
        // certificate below, so every APK stays installable as an update.
        val releaseStore = System.getenv("STARK_KEYSTORE_FILE")
        if (!releaseStore.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = System.getenv("STARK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("STARK_KEY_ALIAS")
                keyPassword = System.getenv("STARK_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
                ?: signingConfigs.getByName("debug")
        }
    }

    lint {
        // Stage 2: existing findings are frozen in lint-baseline.xml;
        // new lint errors fail the build.
        abortOnError = true
        baseline = file("lint-baseline.xml")
        warningsAsErrors = false
        htmlReport = true
        xmlReport = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity:1.9.3")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.camera:camera-mlkit-vision:1.4.2")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("com.google.android.gms:play-services-mlkit-image-labeling:16.0.8")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    implementation("com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
}
