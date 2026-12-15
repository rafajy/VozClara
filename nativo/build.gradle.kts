import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

val versionesSdk = Properties().apply { rootProject.file("app-config/versiones_sdk.txt").inputStream().use { load(it) } }

android {
    namespace = "com.vozclara.nativo"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = versionesSdk.getProperty("NDK")

    defaultConfig {
        minSdk = 29
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
        consumerProguardFiles("consumer-rules.pro")
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = versionesSdk.getProperty("CMAKE")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
