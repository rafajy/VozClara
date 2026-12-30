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
    "com/vozclara/app/motores/audio/GeneradorOnda.kt",
    "com/vozclara/app/motores/audio/LectorWav.kt",
    "com/vozclara/app/captura/grabacion/NombresAuto.kt",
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
    "com/vozclara/app/datos/archivos/ArchivosAudio.kt",
    "com/vozclara/app/comun/RegistroRendimiento.kt",
    "com/vozclara/app/reproductor/MiniReproductor.kt",
    "com/vozclara/app/Rutas.kt",
    "com/vozclara/app/ajustes/LaboratoriosNuevos.kt",
    "com/vozclara/app/ajustes/PantallaAjustes.kt",
    "com/vozclara/app/ajustes/SeccionAjustes.kt",
    "com/vozclara/app/ajustes/SeccionEvaluacionModelos.kt",
    "com/vozclara/app/ajustes/SeccionLaboratorio.kt",
    "com/vozclara/app/ajustes/SeccionModelosResumen.kt",
    "com/vozclara/app/ajustes/SeccionesGenerales.kt",
    "com/vozclara/app/ajustes/SeccionesSistema.kt",
    "com/vozclara/app/ajustes/SistemaViewModel.kt",
    "com/vozclara/app/bienvenida/PantallaBienvenida.kt",
    "com/vozclara/app/busqueda/PantallaBusqueda.kt",
    "com/vozclara/app/captura/TarjetaVivo.kt",
    "com/vozclara/app/captura/importacion/ImportadorAudios.kt",
    "com/vozclara/app/chat/PantallaChat.kt",
    "com/vozclara/app/comun/Bloqueo.kt",
    "com/vozclara/app/comun/tema/Tema.kt",
    "com/vozclara/app/comun/ui/BarraSuperior.kt",
    "com/vozclara/app/comun/ui/Atajos.kt",
    "com/vozclara/app/comun/ui/Ayuda.kt",
    "com/vozclara/app/comun/ui/Tutorial.kt",
    "com/vozclara/app/datos/copia/CopiaSeguridad.kt",
    "com/vozclara/app/datos/copia/CopiaWorker.kt",
    "com/vozclara/app/gestion/PantallaGestion.kt",
    "com/vozclara/app/inicio/PantallaInicio.kt",
    "com/vozclara/app/motores/asr/PruebaRendimiento.kt",
    "com/vozclara/app/motores/asr/vivo/MedidorVivo.kt",
    "com/vozclara/app/motores/modelos/DescargaModeloWorker.kt",
    "com/vozclara/app/motores/nube/vivo/MotorVivoNube.kt",
    "com/vozclara/app/motores/nube/vivo/ProtocolosVivo.kt",
    "com/vozclara/app/resumen/PantallaResumen.kt",
    "com/vozclara/app/texto/DialogosTexto.kt",
    "com/vozclara/app/texto/PantallaTexto.kt",
    "com/vozclara/app/motores/asr/vivo/MotorVivoMoonshine.kt",
    "com/vozclara/app/motores/asr/vivo/FabricaVivo.kt",
    "com/vozclara/app/motores/laboratorio/LaboratorioModelos.kt",
    "com/vozclara/app/captura/OpcionesGrabacion.kt",
    "com/vozclara/app/comun/Temperaturas.kt",
    "com/vozclara/app/datos/RepositorioAudios.kt",
    "com/vozclara/app/exportar/Pdf.kt",
    // E3: tratamiento
    "com/vozclara/app/tratamiento/Herramientas.kt",
    "com/vozclara/app/tratamiento/AutoMejora.kt",
    "com/vozclara/app/tratamiento/Registro.kt",
    "com/vozclara/app/tratamiento/MapaTiempos.kt",
    "com/vozclara/app/motores/modelos/CatalogoModelos.kt",
    "com/vozclara/app/motores/modelos/Paquetes.kt",
    "com/vozclara/app/motores/mejora/MotorMejoraVoz.kt",
    "com/vozclara/app/motores/mejora/BandaCompleta.kt",
    "com/vozclara/app/motores/asr/Cpu.kt",
    "com/vozclara/app/tratamiento/MotorTratamiento.kt",
    "com/vozclara/app/tratamiento/PuntoTratamiento.kt",
    // E3: ajustes y estado global de Android (fuente única también en el PC)
    "com/vozclara/app/datos/ajustes/RepositorioAjustes.kt",
    "com/vozclara/app/comun/EstadoGlobal.kt",
    "com/vozclara/app/captura/ConfigGrabacion.kt",
    "com/vozclara/app/motores/asr/AjustesTranscripcion.kt",
    "com/vozclara/app/motores/nube/AjustesNube.kt",
    "com/vozclara/app/resumen/ModeloResumen.kt",
    "com/vozclara/app/motores/hablantes/OpcionesHablantes.kt",
    "com/vozclara/app/busqueda/BuscadorGlobal.kt",
    "com/vozclara/app/resumen/MarkdownResumen.kt",
    "com/vozclara/app/resumen/ExportadorResumen.kt",
    "com/vozclara/app/exportar/ExportadorTexto.kt",
    "com/vozclara/app/busqueda/BusquedaViewModel.kt",
    "com/vozclara/app/comun/PeticionesApp.kt",
    "com/vozclara/app/resumen/ResumenViewModel.kt",
    "com/vozclara/app/texto/TextoViewModel.kt",
    "com/vozclara/app/ajustes/SeccionNube.kt",
    "com/vozclara/app/motores/laboratorio/ServicioLaboratorio.kt",
    "com/vozclara/app/gestion/ComponentesGestion.kt",
    "com/vozclara/app/gestion/GestionViewModel.kt",
    "com/vozclara/app/motores/asr/ConfigSherpa.kt",
    "com/vozclara/app/motores/hablantes/Agrupador.kt",
    "com/vozclara/app/motores/laboratorio/ComunLab.kt",
    "com/vozclara/app/captura/grabacion/ControlGrabacion.kt",
    "com/vozclara/app/motores/asr/vivo/DetectorVoz.kt",
    "com/vozclara/app/motores/asr/MotorParakeetLocal.kt",
    "com/vozclara/app/motores/asr/vivo/MotorVivoFrases.kt",
    "com/vozclara/app/motores/asr/vivo/MotorVivoSherpa.kt",
    "com/vozclara/app/motores/nube/ParseoNube.kt",
    "com/vozclara/app/motores/asr/vivo/SegmentadorVoz.kt",
    "com/vozclara/app/motores/asr/TextoAsr.kt",
    "com/vozclara/app/motores/nube/TroceadoNube.kt",
    "com/vozclara/app/motores/asr/CargaWhisper.kt",
    "com/vozclara/app/gestion/PantallaPapelera.kt",
    "com/vozclara/app/motores/hablantes/AlineadorHablantes.kt",
    "com/vozclara/app/motores/nube/ApisNube.kt",
    "com/vozclara/app/transcripcion/TranscripcionViewModel.kt",
    "com/vozclara/app/motores/nube/MotorNube.kt",
    "com/vozclara/app/comun/SelectorModelos.kt",
    "com/vozclara/app/motores/hablantes/ColoresHablantes.kt",
    "com/vozclara/app/motores/nube/HttpNube.kt",
    "com/vozclara/app/texto/Documento.kt",
    "com/vozclara/app/resumen/Resumidor.kt",
    "com/vozclara/app/motores/hablantes/MotorHablantes.kt",
    "com/vozclara/app/busqueda/LogicaBusqueda.kt",
    "com/vozclara/app/trabajos/MensajesNube.kt",
    "com/vozclara/app/motores/hablantes/MotorHablantesLocal.kt",
    "com/vozclara/app/motores/llm/MotorLlmLocal.kt",
    "com/vozclara/app/motores/llm/MotorLlmNube.kt",
    "com/vozclara/app/motores/asr/MotorWhisperLocal.kt",
    "com/vozclara/app/resumen/ParcialesGuardados.kt",
    "com/vozclara/app/motores/llm/ApisLlm.kt",
    "com/vozclara/app/motores/audio/PreparadorAsr.kt",
    "com/vozclara/app/ajustes/SeccionModelosVoz.kt",
    "com/vozclara/app/captura/grabacion/SesionVivo.kt",
    "com/vozclara/app/chat/ChatViewModel.kt",
    "com/vozclara/app/chat/GestorChat.kt",
    "com/vozclara/app/trabajos/PantallaTrabajos.kt",
    "com/vozclara/app/motores/audio/DecodificacionParalela.kt",
    "com/vozclara/app/resumen/Capitulos.kt",
    "com/vozclara/app/exportar/Exportadores.kt",
    "com/vozclara/app/motores/laboratorio/LaboratorioHablantes.kt",
    "com/vozclara/app/motores/laboratorio/LaboratorioResumenes.kt",
    "com/vozclara/app/motores/asr/vivo/SelectorVivo.kt",
    "com/vozclara/app/motores/asr/TextoParakeet.kt",
    "com/vozclara/app/motores/asr/vivo/MotorVivoVosk.kt",
    "com/vozclara/app/motores/asr/vivo/MotorVivoLocal.kt",
    "com/vozclara/app/motores/nube/CatalogoProveedores.kt",
    "com/vozclara/app/transcripcion/PantallaTranscripcion.kt",
    "com/vozclara/app/motores/nube/GestorNube.kt",
    "com/vozclara/app/comun/ui/Componentes.kt",
    "com/vozclara/app/resumen/Prompts.kt",
    "com/vozclara/app/comun/Red.kt",
    "com/vozclara/app/trabajos/ResumenWorker.kt",
    "com/vozclara/app/trabajos/TranscripcionWorker.kt",
    "com/vozclara/app/chat/PromptsChat.kt",
    "com/vozclara/app/ajustes/ComponentesAjustes.kt",
    "com/vozclara/app/motores/nube/LogicaCupos.kt",
    "com/vozclara/app/motores/asr/SelectorMotores.kt",
    "com/vozclara/app/resumen/SelectorResumen.kt",
    "com/vozclara/app/gestion/LogicaGestion.kt",
    "com/vozclara/app/motores/nube/ContadorUso.kt",
    "com/vozclara/app/motores/asr/EstimacionTiempo.kt",
    // E3: trabajos (WorkManager de escritorio) y pantalla Tratar
    "com/vozclara/app/trabajos/ColaTrabajos.kt",
    "com/vozclara/app/trabajos/Condiciones.kt",
    "com/vozclara/app/trabajos/TratamientoWorker.kt",
    "com/vozclara/app/trabajos/PublicadorAvance.kt",
    "com/vozclara/app/trabajos/PuntoControl.kt",
    "com/vozclara/app/trabajos/FlujoAutomatico.kt",
    "com/vozclara/app/comun/RegistroErrores.kt",
    "com/vozclara/app/tratamiento/TratamientoViewModel.kt",
    "com/vozclara/app/tratamiento/PantallaTratamiento.kt",
    "com/vozclara/app/tratamiento/EditorOnda.kt",
    "com/vozclara/app/tratamiento/TarjetasFase11.kt",
    "com/vozclara/app/tratamiento/Perfiles.kt",
    "com/vozclara/app/tratamiento/PreEscucha.kt",
    "com/vozclara/app/motores/asr/vivo/AcumuladorVivo.kt",
    "com/vozclara/app/motores/asr/vivo/MotorVivo.kt",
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
    dependsOn(descargarSherpaLinux, prepararMoonshineLinux)
    from(compilarNativo) { into("linux-x64") }
    from("libs/linux-x64") { include("*.so*"); into("linux-x64") }
    into(layout.buildDirectory.dir("recursos-app"))
}
tasks.matching { it.name in setOf("prepareAppResources", "run", "createDistributable", "packageAppImage") }
    .configureEach { dependsOn(recursosApp) }

// El código se compila para Java 21, pero se ejecuta con Java 25 (pruebas y AppImage): LiteRT-LM para JVM (resúmenes
// y chat locales) viene compilado para Java 25.
val java25 = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) }

tasks.withType<Test>().configureEach {
    javaLauncher.set(java25)
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    dependsOn(compilarNativo, descargarSherpaLinux, prepararMoonshineLinux)
    // sherpa-onnx hace System.loadLibrary("sherpa-onnx-jni"): se busca en java.library.path.
    systemProperty("java.library.path", file("libs/linux-x64").path)
    environment("VOZCLARA_NATIVO", dirNativo.get().file("libvozclara_nativo.so").asFile.path)
    systemProperty("vozclara.nativo.ruta", dirNativo.get().file("libvozclara_nativo.so").asFile.path)
    // Las pruebas nunca escriben en ~/.local/share, ~/.config ni ~/.cache.
    environment("VOZCLARA_DATOS", layout.buildDirectory.dir("tmp/datos-pruebas").get().asFile.path)
    environment("VOZCLARA_SIN_AVISOS", "1") // las pruebas no lanzan avisos al escritorio
    // Cada tanda de pruebas empieza sin audios, base de datos ni ajustes de la anterior (los modelos enlazados se quedan).
    val datosPruebas = layout.buildDirectory.dir("tmp/datos-pruebas")
    doFirst {
        val d = datosPruebas.get().asFile
        listOf("ajustes", "cache", "datos/audios", "datos/vad").forEach { File(d, it).deleteRecursively() }
        File(d, "datos").listFiles { f -> f.isFile }?.forEach { it.delete() }
    }
}

kotlin {
    jvmToolchain(21)
    sourceSets["main"].kotlin.srcDir(sincronizarCompartido)
    // En Android ClipEntry no es experimental; en escritorio sí (lo usan las pantallas compartidas para copiar texto).
    compilerOptions.optIn.add("androidx.compose.ui.ExperimentalComposeUiApi")
    sourceSets["main"].kotlin.srcDir(rootProject.file("nativo/src/main/java"))
}

// Textos: el mismo strings.xml de la app Android (Compose Multiplatform lo lee igual: Res.string.x, Res.plurals.x).
/**
 * Textos de Android adaptados al PC al copiarlos: los de textos/textos_pc.xml sustituyen a los de igual nombre, y en el
 * resto «en el móvil» pasa a «en el PC» (y variantes). strings.xml de Android no cambia.
 */
val textosPc: Map<String, String> = Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    .findAll(file("textos/textos_pc.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
val cambiosPc = listOf(
    "En el móvil" to "En el PC", "en el móvil" to "en el PC", "Este móvil" to "Este PC", "este móvil" to "este PC",
    "del móvil" to "del PC", "Del móvil" to "Del PC", "tu móvil" to "tu PC", "para el móvil" to "para el PC",
    "el móvil" to "el PC", "El móvil" to "El PC",
    // Con ratón se hace clic (las pulsaciones largas sí funcionan igual con el ratón).
    "toca para" to "haz clic para", "Toca para" to "Haz clic para", "Toca una" to "Haz clic en una", "toca una" to "haz clic en una",
    "Toca uno" to "Haz clic en uno", "toca uno" to "haz clic en uno", "Toca el" to "Haz clic en el", "toca el" to "haz clic en el",
    "Toca «" to "Haz clic en «", "toca «" to "haz clic en «", "Toca otra vez" to "Haz clic otra vez",
    "Pulsa «" to "Haz clic en «", "pulsa «" to "haz clic en «",
    "Mantén pulsada una frase" to "Haz clic derecho en una frase", "mantén pulsada para elegir varias" to "mantén pulsado el botón del ratón para elegir varias",
    "Sigue en marcha aunque salgas de la app." to "Sigue en marcha mientras la app esté abierta.",
    "tócalo para cambiarlo" to "haz clic en él para cambiarlo", "Desliza un audio a un lado" to "Arrastra un audio a un lado",
    "Mantén pulsado para seleccionar varios" to "Mantén pulsado el botón del ratón para seleccionar varios",
    "mantén pulsada la onda y arrastra" to "arrastra sobre la onda", "Mantén pulsada la onda para" to "Arrastra sobre la onda para",
)
fun lineaPc(linea: String): String {
    val nombre = Regex("""<string name="([^"]+)"""").find(linea)?.groupValues?.get(1)
    textosPc[nombre]?.let { nuevo ->
        val r = Regex("""(<string name="[^"]+"[^>]*>).*?(</string>)""")
        check(r.containsMatchIn(linea)) { "textos_pc.xml: «$nombre» ocupa varias líneas en strings.xml" }
        return linea.replace(r) { m -> m.groupValues[1] + nuevo + m.groupValues[2] }
    }
    return cambiosPc.fold(linea) { t, (a, b) -> t.replace(a, b) }
}
val textosApp = tasks.register<Sync>("textosApp") {
    inputs.file("textos/textos_pc.xml")
    from(rootProject.file("app/src/main/res/values/strings.xml")) { into("values"); filter { lineaPc(it) } }
    // Cada texto de textos_pc.xml debe existir en strings.xml de Android (si no, la sustitución no haría nada).
    doFirst {
        val android = rootProject.file("app/src/main/res/values/strings.xml").readText()
        val faltan = textosPc.keys.filter { "<string name=\"$it\"" !in android }
        check(faltan.isEmpty()) { "textos_pc.xml: no existen en strings.xml: $faltan" }
    }
    from("textos/strings_escritorio.xml") { into("values") }
    // Iconos vectoriales de Android (logo, atajos): Compose para escritorio lee el mismo XML.
    from(rootProject.file("app/src/main/res/drawable")) { into("drawable") }
    into(layout.buildDirectory.dir("textos"))
}
// sherpa-onnx (E3): las clases de la API Kotlin salen de la misma AAR que usa Android (app/libs, scripts/descargar_sherpa.sh);
// las bibliotecas nativas para Linux, de scripts/descargar_sherpa_linux.sh (escritorio/libs/linux-x64).
val clasesSherpa = tasks.register<Copy>("clasesSherpa") {
    from(zipTree(rootProject.file("app/libs/sherpa-onnx-2.0.4.aar"))) { include("classes.jar") }
    into(layout.buildDirectory.dir("sherpa"))
    rename { "sherpa-onnx-2.0.4.jar" }
}
// Clases Java de Moonshine (ai.moonshine.voice.JNI) de la AAR de Android; las bibliotecas nativas para Linux, de
// scripts/preparar_moonshine_linux.sh (biblioteca C oficial + la misma capa JNI compilada para x86_64).
val clasesMoonshine = tasks.register<Copy>("clasesMoonshine") {
    from(zipTree(rootProject.file("app/libs/moonshine-voice-0.1.6-vozclara.aar"))) { include("classes.jar") }
    into(layout.buildDirectory.dir("moonshine"))
    rename { "moonshine-voice-0.1.6.jar" }
}
val descargarSherpaLinux = tasks.register<Exec>("descargarSherpaLinux") {
    outputs.file("libs/linux-x64/.sherpa-2.0.4")
    commandLine(rootProject.file("scripts/descargar_sherpa_linux.sh").path)
}
val prepararMoonshineLinux = tasks.register<Exec>("prepararMoonshineLinux") {
    outputs.file("libs/linux-x64/.moonshine-0.1.6")
    commandLine(rootProject.file("scripts/preparar_moonshine_linux.sh").path)
}

// Assets de la app Android (catálogo de modelos, GTCRN, VAD…) dentro del JAR, en /assets (android.content.res.AssetManager).
tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("app/src/main/assets")) { into("assets") }
}

// «R» de escritorio (fase E3): el código compartido de Android usa R.string.x / R.plurals.x (enteros). Se genera un R con
// el mismo nombre de paquete y una tabla de enteros a recursos de Compose (TablaR), para compilar ese código sin copiarlo.
val generarR = tasks.register("generarR") {
    val entradas = listOf(rootProject.file("app/src/main/res/values/strings.xml"), file("textos/strings_escritorio.xml"))
    inputs.dir(rootProject.file("app/src/main/res/drawable"))
    val salida = layout.buildDirectory.dir("generado/r")
    inputs.files(entradas)
    inputs.property("version", versionApp)
    outputs.dir(salida)
    val versionR = versionApp
    doLast {
        val nombres: MutableMap<String, java.util.SortedSet<String>> = linkedMapOf("string" to sortedSetOf(), "plurals" to sortedSetOf(), "array" to sortedSetOf())
        val patron = Regex("""<(string|plurals|string-array)\s+name="([\p{L}0-9_]+)"""")
        entradas.forEach { f -> patron.findAll(f.readText()).forEach { m ->
            nombres.getValue(if (m.groupValues[1] == "string-array") "array" else m.groupValues[1]) += m.groupValues[2] } }
        // Dibujos de Android (iconos de notificaciones y del logo): solo sus enteros; en el PC no se dibujan con ellos.
        nombres["drawable"] = rootProject.file("app/src/main/res/drawable").listFiles().orEmpty().map { f -> f.nameWithoutExtension }.toSortedSet()
        val dir = salida.get().asFile.apply { deleteRecursively(); mkdirs() }
        File(dir, "R.kt").writeText(buildString {
            appendLine("// Generado por la tarea generarR de escritorio/build.gradle.kts. No editar.")
            appendLine("package com.vozclara.app\n")
            appendLine("object R {")
            nombres.forEach { (tipo, lista) ->
                appendLine("    object $tipo {")
                lista.forEachIndexed { i, n -> appendLine("        const val $n = $i") }
                appendLine("    }")
            }
            appendLine("}")
        })
        // BuildConfig del código compartido: DEBUG solo con -Dvozclara.depuracion=true (o el entorno VOZCLARA_DEPURACION=1).
        File(dir, "BuildConfig.kt").writeText(buildString {
            appendLine("// Generado por la tarea generarR de escritorio/build.gradle.kts. No editar.")
            appendLine("package com.vozclara.app\n")
            appendLine("object BuildConfig {")
            appendLine("    @JvmField val DEBUG: Boolean = System.getProperty(\"vozclara.depuracion\") == \"true\" || System.getenv(\"VOZCLARA_DEPURACION\") == \"1\"")
            appendLine("    const val VERSION_NAME = \"$versionR\"")
            appendLine("    const val APPLICATION_ID = \"com.vozclara.app\"")
            appendLine("    const val BUILD_TYPE = \"release\"")
            appendLine("}")
        })
        File(dir, "TablaR.kt").writeText(buildString {
            appendLine("// Generado por la tarea generarR de escritorio/build.gradle.kts. No editar.")
            appendLine("package com.vozclara.escritorio.recursos\n")
            appendLine("import org.jetbrains.compose.resources.DrawableResource")
            appendLine("import org.jetbrains.compose.resources.PluralStringResource")
            appendLine("import org.jetbrains.compose.resources.StringArrayResource")
            appendLine("import org.jetbrains.compose.resources.StringResource\n")
            appendLine("/** De los enteros de R (código compartido de Android) a los recursos de Compose. */")
            appendLine("internal object TablaR {")
            fun tabla(nombre: String, tipo: String, acc: String, lista: Collection<String>) {
                val trozos = lista.chunked(400)
                trozos.forEachIndexed { k, t ->
                    appendLine("    private fun ${nombre}$k(): List<$tipo> = listOf(")
                    t.forEach { appendLine("        Res.$acc.$it,") }
                    appendLine("    )")
                }
                appendLine("    val $nombre: List<$tipo> by lazy { " + (if (trozos.isEmpty()) "emptyList()" else trozos.indices.joinToString(" + ") { "${nombre}$it()" }) + " }")
            }
            tabla("string", "StringResource", "string", nombres.getValue("string"))
            tabla("plurals", "PluralStringResource", "plurals", nombres.getValue("plurals"))
            tabla("array", "StringArrayResource", "array", nombres.getValue("array"))
            tabla("drawable", "DrawableResource", "drawable", nombres.getValue("drawable"))
            appendLine("}")
        })
    }
}
kotlin.sourceSets["main"].kotlin.srcDir(generarR)

compose.resources {
    packageOfResClass = "com.vozclara.escritorio.recursos"
    publicResClass = false
    customDirectory("main", textosApp.map { layout.buildDirectory.dir("textos").get() })
}

room { schemaDirectory("$projectDir/schemas") }

dependencies {
    // Resumen local (LiteRT-LM para JVM, mismo paquete que en Android) y texto en vivo con Vosk (API org.vosk, con JNA).
    implementation(libs.litertlm.jvm)
    implementation(libs.vosk.jvm)
    // Exportar a PDF (android.graphics.pdf.PdfDocument de escritorio).
    implementation(libs.pdfbox)
    implementation(libs.jb.lifecycle.viewmodel.compose)
    implementation(libs.jb.lifecycle.runtime.compose)
    implementation(libs.okhttp)
    implementation(libs.commons.compress)
    implementation(files(clasesSherpa.map { it.destinationDir.resolve("sherpa-onnx-2.0.4.jar") }).builtBy(clasesSherpa))
    implementation(files(clasesMoonshine.map { it.destinationDir.resolve("moonshine-voice-0.1.6.jar") }).builtBy(clasesMoonshine))
    implementation(libs.androidx.annotation.jvm)
    implementation(compose.desktop.currentOs)
    // Misma versión de Material 3 que Android (androidx material3 1.5): las pantallas compartidas usan su API.
    implementation(libs.jb.material3)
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
        // $APPDIR lo sustituye el lanzador (jpackage); allí quedan las .so de recursos-app/linux-x64 (sherpa-onnx las busca así).
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "--enable-native-access=ALL-UNNAMED", "-Djava.library.path=\$APPDIR/resources")
        javaHome = java25.get().metadata.installationPath.asFile.path
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "VozClara"
            packageVersion = versionApp
            description = "Grabación, transcripción y resumen de voz con IA local"
            vendor = "rafajy"
            licenseFile.set(rootProject.file("LICENSE"))
            // jdk.localedata: formatos de España (números «12.345,67», fechas «1 ene 2026»); sin él, en inglés.
            modules("java.sql", "java.naming", "jdk.unsupported", "java.net.http", "jdk.crypto.ec", "jdk.localedata")
            appResourcesRootDir.set(layout.buildDirectory.dir("recursos-app"))
            linux { iconFile.set(project.file("empaquetado/vozclara.png")) }
        }
    }
}
