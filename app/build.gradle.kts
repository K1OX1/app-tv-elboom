plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.google.services)
}

android {
    namespace = "cl.elboomlicanray.tvlauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "cl.elboomlicanray.tvlauncher"
        minSdk = 26 // Android TV 8.0 Oreo (Soporte óptimo para hardware TV legado y moderno)
        targetSdk = 35
        versionCode = 67
        versionName = "1.0.67"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("${rootDir}/release.jks")
            storePassword = "boomtv123"
            keyAlias = "boomtv"
            keyPassword = "boomtv123"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        create("benchmark") {
            initWith(buildTypes.getByName("release"))
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.getByName("release")
            isDebuggable = false
            proguardFiles("proguard-rules.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.tv.material3.ExperimentalTvMaterial3Api",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // AndroidX Core & Lifecycle
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose BOM & Core
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    // Jetpack Compose for TV (Material 3 y Foundation TV)
    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)

    // Inyección de Dependencias: Dagger Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    // Coroutines & StateFlow
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // Carga Eficiente de Imágenes en TV: Coil
    implementation(libs.coil.compose)

    // Reproductor de Video en Vivo & IPTV (Media3 ExoPlayer)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)

    // Optimización de Arranque: Baseline Profiles Installer
    implementation(libs.androidx.profileinstaller)

    // Firebase Cloud Messaging (FCM) - Actualización Instantánea en Tiempo Real
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    // Cliente HTTP OkHttp con CookieJar persistente
    implementation(libs.okhttp)

    // Desugaring Java 11/17 + NIO requerido por NewPipeExtractor en Android 8-12 (API 26-31)
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)

    // Extractor nativo de streams YouTube para reproducción directa en ExoPlayer sin WebView
    implementation(libs.newpipe.extractor)

    // Cliente ADB directo local para remapeo CH+/CH- sin root cuando Depuración ADB está habilitada
    implementation(libs.dadb)

    // Generador de Códigos QR Estándar ISO/IEC (ZXing)
    implementation(libs.zxing.core)

    // Unit Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}






















