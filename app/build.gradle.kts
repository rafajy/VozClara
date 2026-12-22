import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

// Nombre e ID de la app: app-config/app.properties (para renombrar basta con cambiar ese archivo).
val appConfig = Properties().apply { rootProject.file("app-config/app.properties").inputStream().use { load(it) } }
// Firma de la versión release: la crea scripts/crear_firma.sh en firma/ (fuera de git).
val firmaProps = rootProject.file("firma/firma.properties")
val firma = Properties().apply { if (firmaProps.exists()) firmaProps.inputStream().use { load(it) } }

android {
    namespace = "com.vozclara.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = appConfig.getProperty("APPLICATION_ID")
        minSdk = 29
        targetSdk = 37
        versionCode = appConfig.getProperty("VERSION_CODIGO").toInt()
        versionName = appConfig.getProperty("VERSION")
        resValue("string", "app_name", appConfig.getProperty("NOMBRE_APP"))
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (firmaProps.exists()) {
            create("release") {
                storeFile = rootProject.file("firma/" + firma.getProperty("storeFile"))
                storePassword = firma.getProperty("storePassword")
                keyAlias = firma.getProperty("keyAlias")
                keyPassword = firma.getProperty("keyPassword")
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            if (firmaProps.exists()) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    packaging {
        // sherpa-onnx: la API Kotlin solo usa libsherpa-onnx-jni.so y libonnxruntime.so (las API C/C++ sobran).
        jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    }
    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":nativo"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)
    annotationProcessor(libs.kotlin.metadata.jvm)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)

    implementation(libs.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.okhttp)
    implementation(libs.litertlm.android)
    // sherpa-onnx (VAD; hablantes y mejora de voz en fases 08 y 11). AAR de GitHub releases: scripts/descargar_sherpa.sh.
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    // Corrección 11: modelos en vivo Vosk (Kaldi) y Moonshine en streaming (AAR recortada: scripts/preparar_moonshine.sh),
    // y paquetes .tar.bz2 de modelos.
    implementation(libs.vosk.android) { exclude(group = "net.java.dev.jna") }
    implementation(libs.jna) { artifact { type = "aar" } }
    implementation(files("libs/moonshine-voice-0.1.6-vozclara.aar"))
    implementation(libs.commons.compress)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
