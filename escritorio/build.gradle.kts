// VozClara para Linux (x86_64): Compose Multiplatform (escritorio). Comparte con la app Android el código que no
// depende de Android: se compila desde sus mismas fuentes (lista FUENTES_COMPARTIDAS), sin copiarlo.
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val appProps = Properties().apply { rootProject.file("app-config/app.properties").inputStream().use { load(it) } }
val versionApp: String = appProps.getProperty("VERSION", "1.0.0")

/** Archivos de la app Android (y de :nativo) que se compilan también aquí: solo los que no usan Android. */
val fuentesCompartidas = listOf(
    "com/vozclara/app/comun/ModoUso.kt",
    "com/vozclara/app/comun/tema/Paletas.kt",
    "com/vozclara/app/datos/ajustes/AjustesExtra.kt",
    "com/vozclara/app/motores/asr/FusionTranscripciones.kt",
    "com/vozclara/app/motores/asr/MotorTranscripcion.kt",
    "com/vozclara/app/motores/laboratorio/LogicaLaboratorio.kt",
    "com/vozclara/app/datos/bd/Entidades.kt",
    "com/vozclara/app/datos/bd/AudioDao.kt",
    "com/vozclara/app/datos/bd/BusquedaDao.kt",
    "com/vozclara/app/datos/bd/ChatDao.kt",
    "com/vozclara/app/datos/bd/GestionDao.kt",
    "com/vozclara/app/datos/bd/ResumenDao.kt",
    "com/vozclara/app/datos/bd/TranscripcionDao.kt",
    "com/vozclara/app/datos/bd/TratamientoDao.kt",
    "com/vozclara/app/datos/bd/UsoDao.kt",
)

// Se copian a build/compartido para que entren exactamente esos archivos (el resto de app/ no compilaría aquí).
val sincronizarCompartido = tasks.register<Sync>("sincronizarCompartido") {
    from(rootProject.file("app/src/main/java")) { fuentesCompartidas.forEach { include(it) } }
    into(layout.buildDirectory.dir("compartido"))
}

// Biblioteca nativa x86_64 (escritorio/nativo/CMakeLists.txt) con el CMake y Ninja del SDK de Android (ver .entorno).
val sdkAndroid: String = System.getenv("ANDROID_HOME") ?: "${System.getProperty("user.home")}/Android/Sdk"
val versionCmake: String = Properties().apply { rootProject.file("app-config/versiones_sdk.txt").inputStream().use { load(it) } }
    .getProperty("CMAKE", "3.22.1")
val dirCmake = "$sdkAndroid/cmake/$versionCmake/bin"
val dirNativo = layout.buildDirectory.dir("nativo")
val configurarNativo = tasks.register<Exec>("configurarNativo") {
    inputs.file("nativo/CMakeLists.txt")
    outputs.file(dirNativo.map { it.file("build.ninja") })
    commandLine("$dirCmake/cmake", "-S", "nativo", "-B", dirNativo.get().asFile.path, "-G", "Ninja",
        "-DCMAKE_MAKE_PROGRAM=$dirCmake/ninja", "-DCMAKE_BUILD_TYPE=Release",
        "-DJAVA_HOME=${javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath}")
}
val compilarNativo = tasks.register<Exec>("compilarNativo") {
    dependsOn(configurarNativo)
    inputs.dir(rootProject.file("nativo/src/main/cpp"))
    outputs.file(dirNativo.map { it.file("libvozclara_nativo.so") })
    commandLine("$dirCmake/ninja", "-C", dirNativo.get().asFile.path, "vozclara_nativo")
}
/** Recursos que van junto a la app (Compose los deja en compose.application.resources.dir). */
val recursosApp = tasks.register<Sync>("recursosApp") {
    from(compilarNativo) { into("linux-x64") }
    into(layout.buildDirectory.dir("recursos-app"))
}
tasks.matching { it.name in setOf("prepareAppResources", "run", "createDistributable", "packageAppImage") }
    .configureEach { dependsOn(recursosApp) }

tasks.withType<Test>().configureEach {
    dependsOn(compilarNativo)
    environment("VOZCLARA_NATIVO", dirNativo.get().file("libvozclara_nativo.so").asFile.path)
    // Las pruebas nunca escriben en ~/.local/share, ~/.config ni ~/.cache.
    environment("VOZCLARA_DATOS", layout.buildDirectory.dir("tmp/datos-pruebas").get().asFile.path)
}

kotlin {
    jvmToolchain(21)
    sourceSets["main"].kotlin.srcDir(sincronizarCompartido)
    sourceSets["main"].kotlin.srcDir(rootProject.file("nativo/src/main/java"))
}

// Textos: el mismo strings.xml de la app Android (Compose Multiplatform lo lee igual: Res.string.x, Res.plurals.x).
val textosApp = tasks.register<Sync>("textosApp") {
    from(rootProject.file("app/src/main/res/values/strings.xml")) { into("values") }
    from("textos/strings_escritorio.xml") { into("values") }
    into(layout.buildDirectory.dir("textos"))
}
compose.resources {
    packageOfResClass = "com.vozclara.escritorio.recursos"
    publicResClass = false
    customDirectory("main", textosApp.map { layout.buildDirectory.dir("textos").get() })
}

room { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(compose.components.resources)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.room.runtime.jvm)
    implementation(libs.sqlite.bundled.jvm)
    implementation(libs.datastore.preferences.core)
    implementation(libs.javax.inject)
    add("ksp", libs.room.compiler)
    testImplementation(kotlin("test"))
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "com.vozclara.escritorio.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "--enable-native-access=ALL-UNNAMED")
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "VozClara"
            packageVersion = versionApp
            description = "Grabación, transcripción y resumen de voz con IA local"
            vendor = "rafajy"
            licenseFile.set(rootProject.file("LICENSE"))
            modules("java.sql", "java.naming", "jdk.unsupported", "java.net.http", "jdk.crypto.ec")
            appResourcesRootDir.set(layout.buildDirectory.dir("recursos-app"))
            linux { iconFile.set(project.file("empaquetado/vozclara.png")) }
        }
    }
}
