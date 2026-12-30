package com.vozclara.escritorio

import kotlin.test.assertEquals
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vozclara.app.comun.TemaApp
import com.vozclara.app.datos.ajustes.AjustesApariencia
import com.vozclara.escritorio.ui.ContenidoVentana
import com.vozclara.escritorio.ui.DestinoEscritorio
import com.vozclara.escritorio.ui.EstadoApp
import com.vozclara.escritorio.ui.TemaEscritorio
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pinta la ventana sin pantalla (Skia en memoria) y guarda capturas en build/capturas: así se revisa la interfaz
 * sin hacer capturas del escritorio del usuario. VOZCLARA_DATOS apunta a una carpeta temporal (build.gradle.kts).
 */
class CapturasTest {
    private fun capturar(
        nombre: String, tema: TemaApp, ancho: Int = 1200, destino: DestinoEscritorio = DestinoEscritorio.INICIO, alto: Int = 800,
        seccion: com.vozclara.app.ajustes.SeccionAjustes = com.vozclara.app.ajustes.SeccionAjustes.APARIENCIA,
        secundaria: com.vozclara.escritorio.ui.Secundaria? = null,
        /** Tras el primer cuadro (los ViewModels de la pantalla ya existen). */
        trasPrimerCuadro: (EstadoApp) -> Unit = {},
        preparar: suspend (EstadoApp) -> Unit = {},
    ) {
        val app = EstadoApp()
        kotlinx.coroutines.runBlocking { preparar(app) }
        ImageComposeScene(ancho, alto, Density(1f)) {
            TemaEscritorio(tema, AjustesApariencia()) { ContenidoVentana(app, destino, seccionInicial = seccion, secundariaInicial = secundaria) }
        }.use { escena ->
            var imagen = escena.render(0)
            trasPrimerCuadro(app)
            for (t in 1..10) { imagen = escena.render(t * 50_000_000L); Thread.sleep(60) } // deja cargar textos y datos
            val png = imagen.encodeToData(EncodedImageFormat.PNG)!!.bytes
            val destino = File("build/capturas/$nombre.png").apply { parentFile.mkdirs(); writeBytes(png) }
            assertTrue(destino.length() > 10_000, "captura vacía: $nombre")
        }
        app.cerrar()
    }

    @Test fun inicioClaro() = capturar("inicio_claro", TemaApp.CLARO)
    @Test fun inicioOscuro() = capturar("inicio_oscuro", TemaApp.OSCURO)
    @Test fun grabarAvanzado() {
        val app = EstadoApp()
        app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
        app.cerrar()
        capturar("grabar_avanzado", TemaApp.CLARO, destino = DestinoEscritorio.GRABAR)
        val app2 = EstadoApp(); app2.cambiarModo(com.vozclara.app.comun.ModoUso.SIMPLE); app2.cerrar()
    }
    /** Fase E3: la pantalla Tratar de Android en la ventana, con un audio importado como activo (modo Avanzado). */
    @Test fun tratarAvanzado() = capturar("tratar_avanzado", TemaApp.CLARO, destino = DestinoEscritorio.TRATAR) { app ->
        app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
        val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        app.cambiarAudioActivo(id)
        kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == id && it.modo == com.vozclara.app.comun.ModoUso.AVANZADO } }
    }
    /** Fase E4: Transcribir de Android con un audio activo (modo Avanzado). */
    @Test fun transcribirAvanzado() = capturar("transcribir_avanzado", TemaApp.CLARO, destino = DestinoEscritorio.TRANSCRIBIR) { app ->
        app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
        val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        app.cambiarAudioActivo(id)
        kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == id && it.modo == com.vozclara.app.comun.ModoUso.AVANZADO } }
    }
    /** Fase E5: Ajustes › Modelos de hablantes (catálogo, descargas y elección). */
    @Test fun ajustesHablantes() = capturar("ajustes_hablantes", TemaApp.CLARO, destino = DestinoEscritorio.AJUSTES,
        seccion = com.vozclara.app.ajustes.SeccionAjustes.MODELOS_HABLANTES)
    /** Fase E6: Búsqueda global (sin acentos) con resultados en la transcripción. */
    @Test fun busqueda() = capturar("busqueda", TemaApp.CLARO, secundaria = com.vozclara.escritorio.ui.Secundaria.BUSQUEDA,
        trasPrimerCuadro = { app ->
            @Suppress("RestrictedApi")
            val vm = app.almacenViewModels["androidx.lifecycle.ViewModelProvider.DefaultKey:" + com.vozclara.app.busqueda.BusquedaViewModel::class.java.canonicalName]
                as com.vozclara.app.busqueda.BusquedaViewModel
            vm.escribir("nunez")
        }) { app ->
        val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        val dao = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.TranscripcionDao::class.java)
        val t = dao.insertar(com.vozclara.app.datos.bd.Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
        dao.insertarSegmentos(listOf("Bienvenidos a la reunión.", "Señora Núñez, ¿cuándo empezará la campaña?").mapIndexed { i, x ->
            com.vozclara.app.datos.bd.Segmento(transcripcionId = t, inicioMs = i * 4_000L, finMs = i * 4_000L + 3_500, texto = x)
        })
        dao.activar(t, audio, 8_000)
    }
    /** Audio activo con transcripción (para Resumir y Chat). */
    private suspend fun audioConTexto(app: EstadoApp): Pair<Long, Long> {
        app.cambiarModo(com.vozclara.app.comun.ModoUso.MEDIO)
        val audio = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        val dao = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.TranscripcionDao::class.java)
        val t = dao.insertar(com.vozclara.app.datos.bd.Transcripcion(audioId = audio, motor = "prueba", modelo = "prueba"))
        dao.insertarSegmentos(listOf("Se acuerda un estand de diez mil euros.", "Luis preparará los folletos; la próxima reunión es el lunes.").mapIndexed { i, x ->
            com.vozclara.app.datos.bd.Segmento(transcripcionId = t, inicioMs = i * 6_000L, finMs = i * 6_000L + 5_500, texto = x)
        })
        dao.activar(t, audio, 12_000)
        app.cambiarAudioActivo(audio)
        kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == audio } }
        return audio to t
    }

    /** Fase E7: Resumir con un resumen hecho (Markdown con títulos, listas y marcas de tiempo). */
    @Test fun resumir() = capturar("resumir", TemaApp.CLARO, destino = DestinoEscritorio.RESUMIR) { app ->
        val (audio, t) = audioConTexto(app)
        com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.ResumenDao::class.java).insertar(
            com.vozclara.app.datos.bd.Resumen(audioId = audio, transcripcionId = t, lote = 1, plantilla = "auto", tipo = "IDEAS", extension = "MEDIO",
                motor = "local", modelo = "gemma-4-E2B-it", estado = com.vozclara.app.datos.bd.Resumen.HECHO,
                contenidoMd = "**Tipo de grabación:** Reunión\n\n## Ideas principales\n* Estand de **10.000 €** para la feria.\n* Luis prepara los folletos.\n\n## Puntos clave\n* [00:00] Se acuerda el presupuesto.\n* [00:06] Próxima reunión: el lunes."),
        )
    }

    /** Fase E7: Chat con el audio (pregunta y respuesta con cita). */
    @Test fun chat() = capturar("chat", TemaApp.CLARO, secundaria = com.vozclara.escritorio.ui.Secundaria.CHAT) { app ->
        val (audio, _) = audioConTexto(app)
        val dao = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.ChatDao::class.java)
        dao.insertar(com.vozclara.app.datos.bd.MensajeChat(audioId = audio, rol = com.vozclara.app.datos.bd.MensajeChat.USUARIO, texto = "¿Quién prepara los folletos?"))
        dao.insertar(com.vozclara.app.datos.bd.MensajeChat(audioId = audio, rol = com.vozclara.app.datos.bd.MensajeChat.IA,
            texto = "Los prepara **Luis** [00:06]. La próxima reunión es el lunes.", motor = "local", modelo = "gemma-4-E2B-it"))
    }
    /** Fase E8: el PIN de VozClara al activar el bloqueo (diálogo de crear PIN sobre Ajustes › Privacidad). */
    @Test fun crearPin() = capturar("crear_pin", TemaApp.CLARO, destino = DestinoEscritorio.AJUSTES,
        seccion = com.vozclara.app.ajustes.SeccionAjustes.entries.first { it.name.contains("PRIVACIDAD") }) { _ ->
        File(com.vozclara.escritorio.datos.Carpetas.datos, ".pin_bloqueo").delete()
        com.vozclara.escritorio.sistema.BloqueoEscritorio.pedir("Desbloquear VozClara", "", {})
    }
    /** Fase E8: con el bloqueo activo, al abrir solo se ve la pantalla de bloqueo (ni Inicio ni sus Recientes). */
    @Test fun bloqueada() {
        val repo = { com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.ajustes.RepositorioAjustes::class.java) }
        try {
            capturar("bloqueada", TemaApp.CLARO) { app ->
                app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
                repo().cambiarPrivacidad { it.copy(bloqueo = true) }
                com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.comun.EstadoGlobal::class.java).ajustes
                    .first { it?.privacidad?.bloqueo == true }
            }
            assertTrue(com.vozclara.escritorio.sistema.BloqueoEscritorio.bloqueada, "la ventana queda tapada")
        } finally {
            kotlinx.coroutines.runBlocking { runCatching { EstadoApp().let { a -> try { repo().cambiarPrivacidad { it.copy(bloqueo = false) } } finally { a.cerrar() } } } }
        }
    }
    /** Fase E9: laboratorio de transcripción en el PC con resultados reales (whisper base y Parakeet, matriz y fusión). */
    @Test fun laboratorioTranscripcion() {
        val whisper = File("../build/modelos/ggml-base-q5_1.bin"); val parakeet = File("../build/pc_parakeet")
        org.junit.Assume.assumeTrue(whisper.isFile && parakeet.isDirectory)
        capturar("laboratorio_transcripcion", TemaApp.CLARO, destino = DestinoEscritorio.AJUSTES, alto = 2600,
            seccion = com.vozclara.app.ajustes.SeccionAjustes.EVALUACION_MODELOS) { app ->
            val gestor = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.motores.modelos.GestorModelos::class.java)
            for ((id, o) in listOf("ggml-base-q5_1" to whisper, "parakeet-tdt-0.6b-v3-int8" to parakeet)) {
                val d = gestor.archivo(id)
                val pares = if (o.isDirectory) o.listFiles()!!.map { it to File(d, it.name) } else listOf(o to d)
                pares.forEach { (a, b) -> b.parentFile.mkdirs(); if (!b.exists()) java.nio.file.Files.createLink(b.toPath(), a.toPath()) }
            }
            gestor.refrescar()
            val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
            app.cambiarAudioActivo(id)
            val audio = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.AudioDao::class.java).obtener(id)!!
            val lab = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.motores.laboratorio.LaboratorioModelos::class.java)
            lab.empezar(com.vozclara.app.motores.laboratorio.PeticionLab(audio, 30, listOf("ggml-base-q5_1", "parakeet-tdt-0.6b-v3-int8"), emptyList(), matriz = true, fusion = true))
            kotlinx.coroutines.withTimeout(300_000) { lab.estado.first { it.enCurso }; lab.estado.first { !it.enCurso } }
        }
    }
    /** Fase E10: en Gestión, Ctrl+clic marca un audio y Mayús+clic marca el tramo hasta otro (como en un gestor de archivos). */
    @Test fun gestionCtrlMayusClic() {
        var vm: com.vozclara.app.gestion.GestionViewModel? = null
        val app = EstadoApp()
        kotlinx.coroutines.runBlocking {
            for (f in listOf("monologo.mp3", "conversacion_3voces.wav", "conversacion_ruido.ogg", "monologo.mp3")) {
                app.importador.importarUno(File("../pruebas/audios/$f"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
            }
        }
        ImageComposeScene(1200, 800, Density(1f)) {
            TemaEscritorio(TemaApp.CLARO, AjustesApariencia()) { ContenidoVentana(app, DestinoEscritorio.GESTION) }
        }.use { escena ->
            for (t in 0..10) { escena.render(t * 50_000_000L); Thread.sleep(60) }
            vm = app.almacenViewModels["androidx.lifecycle.ViewModelProvider.DefaultKey:" + com.vozclara.app.gestion.GestionViewModel::class.java.canonicalName]
                as com.vozclara.app.gestion.GestionViewModel
            val filas = vm!!.estado.value!!.visibles.map { it.audio.id }
            assertTrue(filas.size >= 4, "audios en la lista: ${filas.size}")
            // Filas a 83 px desde y≈290 (captura de Gestión): clic en la 1.ª con Ctrl, y en la 3.ª con Mayús.
            fun clic(y: Float, mods: androidx.compose.ui.input.pointer.PointerKeyboardModifiers) {
                val p = androidx.compose.ui.geometry.Offset(600f, y)
                escena.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, p, keyboardModifiers = mods,
                    buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true))
                escena.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, p, keyboardModifiers = mods)
                for (t in 0..4) { escena.render(); Thread.sleep(40) }
            }
            clic(290f, androidx.compose.ui.input.pointer.PointerKeyboardModifiers(isCtrlPressed = true))
            assertEquals(setOf(filas[0]), vm!!.estado.value!!.seleccion, "Ctrl+clic marca uno")
            clic(456f, androidx.compose.ui.input.pointer.PointerKeyboardModifiers(isShiftPressed = true))
            assertEquals(filas.take(3).toSet(), vm!!.estado.value!!.seleccion, "Mayús+clic marca el tramo")
        }
        app.cerrar()
    }
    /** Fase E10: al pasar el ratón por un icono de la barra superior sale su texto de ayuda. */
    @Test fun ayudaAlPasarElRaton() {
        val app = EstadoApp()
        ImageComposeScene(1200, 800, Density(1f)) {
            TemaEscritorio(TemaApp.CLARO, AjustesApariencia()) { ContenidoVentana(app, DestinoEscritorio.INICIO) }
        }.use { escena ->
            var t = 0L
            fun cuadros(n: Int) = repeat(n) { t += 50_000_000L; escena.render(t); Thread.sleep(50) }
            cuadros(8)
            escena.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Enter, androidx.compose.ui.geometry.Offset(1020f, 28f))
            escena.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, androidx.compose.ui.geometry.Offset(1027f, 30f))
            cuadros(40)
            val img = escena.render(t + 50_000_000L)
            File("build/capturas/ayuda_raton.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        app.cerrar()
    }
    /** Fase E10: un laboratorio en marcha se ve (con «Parar») desde cualquier pantalla. */
    @Test fun barraLaboratorio() {
        val whisper = File("../build/modelos/ggml-base-q5_1.bin")
        org.junit.Assume.assumeTrue(whisper.isFile)
        capturar("barra_laboratorio", TemaApp.CLARO, destino = DestinoEscritorio.GESTION) { app ->
            val gestor = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.motores.modelos.GestorModelos::class.java)
            gestor.archivo("ggml-base-q5_1").let { d -> d.parentFile.mkdirs(); if (!d.exists()) java.nio.file.Files.createLink(d.toPath(), whisper.toPath()) }
            gestor.refrescar()
            val id = app.importador.importarUno(File("../pruebas/audios/monologo.mp3"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
            val audio = com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.datos.bd.AudioDao::class.java).obtener(id)!!
            com.vozclara.escritorio.di.Inyector.obtener(com.vozclara.app.motores.laboratorio.LaboratorioModelos::class.java)
                .empezar(com.vozclara.app.motores.laboratorio.PeticionLab(audio, 30, listOf("ggml-base-q5_1"), emptyList()))
            kotlinx.coroutines.withTimeout(20_000) { app.laboratorios.first { it.isNotEmpty() } }
        }
    }
    /** Fase E8: Gestión con varios audios (filtros, estados, favoritos). */
    @Test fun gestion() = capturar("gestion", TemaApp.CLARO, destino = DestinoEscritorio.GESTION) { app ->
        app.cambiarModo(com.vozclara.app.comun.ModoUso.MEDIO)
        for (f in listOf("monologo.mp3", "conversacion_3voces.wav", "conversacion_ruido.ogg")) {
            app.importador.importarUno(File("../pruebas/audios/$f"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
        }
    }
    @Test fun ajustesVentanaMinima() = capturar("ajustes_800", TemaApp.CLARO, ancho = 800, destino = DestinoEscritorio.AJUSTES)
    /** Fase E5: Texto de Android con hablantes (la conversación de 3 voces transcrita por la cola, modo Avanzado). */
    @Test fun textoHablantes() {
        val huella = File("../build/pc_hablantes/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx")
        val asr = File("../build/modelos/ggml-base-q5_1.bin")
        org.junit.Assume.assumeTrue("Sin modelos de prueba", huella.isFile && asr.isFile)
        capturar("texto_hablantes", TemaApp.CLARO, destino = DestinoEscritorio.TEXTO) { app ->
            val di = com.vozclara.escritorio.di.Inyector
            val gestor = di.obtener(com.vozclara.app.motores.modelos.GestorModelos::class.java)
            for ((o, id) in listOf(huella to "campplus-sv-zh-en-advanced", asr to "ggml-base-q5_1")) {
                val d = gestor.archivo(id); d.parentFile.mkdirs(); if (!d.exists()) java.nio.file.Files.createLink(d.toPath(), o.toPath())
            }
            gestor.refrescar()
            app.cambiarModo(com.vozclara.app.comun.ModoUso.AVANZADO)
            val id = app.importador.importarUno(File("../pruebas/audios/conversacion_3voces.wav"), null, com.vozclara.app.datos.bd.OrigenAudio.IMPORTADO)
            val cola = di.obtener(com.vozclara.app.trabajos.ColaTrabajos::class.java)
            cola.encolarTranscripcion(id, com.vozclara.app.motores.asr.OpcionesAsr(modelo = "ggml-base-q5_1", hilos = 4, conHablantes = true), null, null,
                hablantes = com.vozclara.app.motores.hablantes.OpcionesHablantes())
            kotlinx.coroutines.withTimeout(600_000) {
                cola.ultimo(id, com.vozclara.app.datos.bd.Trabajo.TIPO_TRANSCRIBIR).first { it?.estado == com.vozclara.app.datos.bd.Trabajo.HECHO }
            }
            app.cambiarAudioActivo(id)
            kotlinx.coroutines.withTimeout(5_000) { app.ajustes.first { it.audioActivoId == id } }
        }
    }
}
