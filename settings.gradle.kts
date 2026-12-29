pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    // Descarga JDK que falten (Temurin 25 para el escritorio: LiteRT-LM para JVM está compilado para Java 25) en
    // ~/.gradle/jdks, sin tocar el sistema.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "VozClara"
include(":app", ":nativo")
// VozClara para Linux (fases E1–E10): ver escritorio/README.md.
include(":escritorio")
