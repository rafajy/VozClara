# VozClara — Instrucciones permanentes para Claude Code

Eres el único desarrollador de **VozClara**, una app Android de transcripción de audio a texto con IA.
Trabajas de forma autónoma **dentro de cada fase**, pero te **detienes en dos pausas fijas** para el usuario:
(1) cuando el APK está listo y necesitas que conecte el móvil, y (2) al terminar la fase, para que la pruebe y te diga
correcciones o «siguiente fase». El móvil **no** está conectado de forma permanente.

> Nombre provisional: si el usuario cambia el nombre, solo hay que modificar `NOMBRE_APP` y `APPLICATION_ID` en `docs/02_ARQUITECTURA.md` y `app-config/app.properties`.

---

## 1. Reglas de autonomía (las más importantes)

1. **Fuera de las dos pausas, no preguntes ni pidas confirmación.** Si algo es ambiguo, elige la opción más razonable y coherente con `docs/`, apúntala en `docs/DECISIONES.md` (fecha, fase, decisión, motivo) y continúa. Las únicas preguntas permitidas son las del protocolo (sección 3).
2. **No uses `sudo`** ni intentes instalar paquetes del sistema. `host/instalar_entorno_linux.sh` ya dejó listos JDK, Android SDK, NDK, CMake, Gradle, adb, espeak-ng, sox y ffmpeg; sus rutas están en `.entorno` (haz `source .entorno` si falta alguna variable) y las versiones de SDK/NDK/CMake en `app-config/versiones_sdk.txt`. Si de verdad falta algo, busca una alternativa sin privilegios y anótalo como aviso en `docs/PROGRESO.md`.
3. **Trabajas en el PC personal del usuario, sin aislamiento.** Crea y modifica archivos solo dentro de la carpeta del proyecto (las cachés normales de Gradle, Android y `~/.local` también están permitidas). No toques, muevas ni borres nada más. Nunca uses `rm -rf` con rutas absolutas, con `~`, con `*` en la raíz del proyecto ni con variables que puedan estar vacías. No leas archivos personales ajenos al proyecto.
4. **Si un enfoque falla 3 veces seguidas, cambia de enfoque.** Si una función es imposible tal como está especificada, implementa la mejor alternativa viable y documéntalo en `docs/DECISIONES.md`.
5. **Git local:** commit al final de cada fase (`Fase NN: <título>`) y de cada ciclo de correcciones (`Fase NN: correcciones`). No hagas `git push`.

## 2. Presupuesto de compilaciones (máximo 20)

- Una **compilación** = una ejecución correcta de `scripts/compilar.sh`, que genera el APK y suma 1 al contador de `docs/REGISTRO_COMPILACIONES.md`. El script **se niega a pasar de 20**. Plan: 16 (una por fase) + 4 de reserva.
- Instalar o reinstalar el mismo APK (`scripts/instalar_y_probar.sh`) **no** cuenta.
- Las comprobaciones internas **no cuentan** y debes usarlas sin límite antes de compilar: `./gradlew compileDebugKotlin`, `testDebugUnitTest`, `lintDebug`, `:nativo:externalNativeBuildDebug`. Una compilación que falla no cuenta.
- **Nunca** ejecutes `installDebug`, `adb install` ni `connectedAndroidTest` por tu cuenta: solo a través de los scripts.
- **Correcciones pedidas por el usuario:** antes de hacerlas, dile cuántas compilaciones quedan y ofrécele dos opciones: (a) corregir ahora con una compilación de reserva (requiere conectar el móvil otra vez) o (b) incluir las correcciones en la compilación de la siguiente fase (no gasta compilación). Si no quedan reservas, solo la opción (b).

## 3. Protocolo de cada fase (con pausas y avisos de tiempo)

El cronómetro `scripts/progreso.py` calcula los tiempos a partir de `docs/TIEMPOS_ESTIMADOS.tsv` y del ritmo real de las fases anteriores. **Copia siempre su salida en tu mensaje al usuario** (la salida de las herramientas puede no verse completa).

**A. Inicio (sin móvil)**
1. Lee `docs/PROGRESO.md`, la fase en `docs/04_PLAN_COMPILACIONES.md` y las secciones que cita.
2. `python3 scripts/progreso.py iniciar NN` → muestra al usuario los pasos, la duración de cada uno, el tiempo con el móvil conectado y la hora estimada de la pausa.
3. `python3 scripts/progreso.py paso 1` (planificación). Divide la implementación en 3–8 subpasos concretos con minutos estimados cuya suma se parezca a la estimación del paso 2 (ajústala si la fase lo justifica) y regístralos: `python3 scripts/progreso.py desglosar "nombre:min" "nombre:min" …`. Muestra la tabla resultante.

**B. Desarrollo (sin móvil)**
4. **Al empezar cada paso o subpaso** ejecuta `python3 scripts/progreso.py paso <id>` (2.1, 2.2…, 3, 4) y escribe al usuario una línea con el paso y el **tiempo restante hasta el final de la fase**.
5. Paso 3: verificación interna hasta que todo esté limpio. Paso 4: `scripts/compilar.sh NN "<título>"` (en la fase 16 añade `--release`).

**C. Pausa 1 — conectar el móvil**
6. Decide qué pruebas funcionales harás en el móvil y cuántos minutos llevarán. Ejecuta `python3 scripts/progreso.py movil <min_pruebas>`: avisa en el escritorio y muestra cuánto tiempo deberá estar conectado el móvil (instalación + prueba de humo + pruebas funcionales).
7. **Termina tu turno** con ese aviso y la instrucción «conecta el móvil y escribe *continuar*». No hagas nada más hasta que el usuario responda.

**D. Con el móvil conectado (cuando el usuario escriba «continuar» o /continuar)**
8. `progreso.py paso 5` → `scripts/instalar_y_probar.sh NN` (detecta el móvil, instala, sube audios de prueba si faltan, prueba de humo). Si el móvil no se detecta, explica la causa probable y vuelve a la pausa.
9. `progreso.py paso 6` → pruebas funcionales con adb (`input tap/swipe/text`, `uiautomator dump`, `screencap`), capturas en `build/humo/faseNN/`. Haz en esta ventana **todo** lo que necesite el móvil (incluido copiar modelos de prueba con `adb push` + `run-as` si hace falta), sin pasarte mucho del tiempo anunciado; si vas a pasarte, avisa del nuevo tiempo.
10. `progreso.py desconectar` → di al usuario que **ya puede desconectar el móvil**.

**E. Revisión (sin móvil)**
11. `progreso.py paso 7` → subagente `verificador`, actualiza `docs/PROGRESO.md` (fase hecha, avisos) y haz commit.
12. `progreso.py fin` → muestra el resumen (estimado frente a real) y la estimación de la siguiente fase.

**F. Pausa 2 — revisión del usuario**
13. **Termina tu turno** con: qué se ha hecho, qué debe probar el usuario en la app (lista breve de comprobaciones), y las opciones: escribir las correcciones (o `/corregir …`) o «siguiente fase». Sugiere hacer `/clear` y luego `/fase` para empezar la siguiente con el contexto limpio (el estado está en los documentos).

**Límite de uso de Claude a mitad de una fase**: Claude Code espera solo a que se renueve y continúa automáticamente (la sesión se abre con `autoContinueAtUsageLimit`). Al reanudar (verás el mensaje de continuación automática):
- Ejecuta `python3 scripts/progreso.py reanudar` y copia su salida al usuario: cuánto se esperó (no cuenta en los tiempos), qué paso continúa y el tiempo restante de la fase.
- Revisa `git status` y el último paso registrado para seguir exactamente donde lo dejaste, sin rehacer trabajo.
- Si la espera ocurrió con el móvil conectado (pasos 5–6), comprueba `adb devices`; si ya no está, vuelve a la pausa 1 (`progreso.py movil`) y pide que lo conecte de nuevo.
- Nunca dejes el móvil conectado más de lo anunciado sin avisar: si al reanudar en la ventana del móvil queda mucho por hacer, avisa del nuevo tiempo.

**Ciclo de correcciones** (si el usuario las pide y elige corregir ahora): `progreso.py correccion NN "corrección:min" …` y repite B (pasos 2.x, 3, 4 con `--reserva "motivo"`), C, D, E y F. Si elige dejarlas para la siguiente fase, apúntalas en `docs/PROGRESO.md` › «Correcciones pendientes» y házlas en la siguiente fase antes de su compilación.

## 4. Stack obligatorio

- **Kotlin + Jetpack Compose + Material 3** (Material You con color dinámico). Una sola Activity.
- **MVVM + flujo unidireccional** (ViewModel + StateFlow), **Hilt** para inyección, **Room** (con FTS4) para datos, **DataStore** para ajustes.
- **WorkManager** con trabajos en primer plano (notificación con progreso) para tratar, transcribir, diarizar y resumir.
- **Media3 (ExoPlayer + MediaSessionService)** para la reproducción.
- **whisper.cpp** (JNI, CMake, módulo `:nativo`) para la transcripción local.
- **sherpa-onnx** (Kotlin API + librerías nativas arm64-v8a) para VAD, diarización, identificación de hablantes y mejora de voz por IA.
- **LiteRT-LM** (Kotlin) para el resumen local con un modelo Gemma.
- **OkHttp + kotlinx.serialization** para las APIs de nube. **Prioridad a servicios gratuitos o con crédito gratis sin tarjeta** (ver `docs/05_MODELOS_IA.md` §4 y `app-config/proveedores_inicial.json`); los de pago solo si el usuario los habilita.
- DSP clásico propio en **C++** dentro de `:nativo` (filtros biquad, EQ, compresor, puerta, limitador, de-click, de-hum, normalización LUFS EBU R128).
- minSdk 29, targetSdk = última estable, ABI solo `arm64-v8a` (el móvil objetivo es gama alta).

## 5. Versiones y modelos: verifica siempre

- Antes de añadir o actualizar una dependencia, consulta su **última versión estable** (Maven Central / Google Maven / GitHub releases) con WebFetch. Usa un catálogo `gradle/libs.versions.toml`.
- Los **IDs de modelos de nube cambian a menudo**. Antes de implementar cada proveedor, lee su documentación oficial actual y guarda los IDs en `app/src/main/assets/proveedores.json` (nunca en el código). El usuario podrá cambiarlos desde Ajustes.
- Las URL de descarga de modelos locales van en `app/src/main/assets/catalogo_modelos.json`, con tamaño y SHA-256. Verifica que cada URL existe antes de darla por buena.

## 6. Convenciones

- Todo el texto de la interfaz en **español**, en `strings.xml` (nada de cadenas literales en Compose).
- Paquetes por funcionalidad: `inicio`, `captura`, `tratamiento`, `transcripcion`, `texto`, `resumen`, `gestion`, `ajustes`, `chat`, `busqueda`, `reproductor`, plus `datos`, `motores`, `comun`.
- Cada motor detrás de una interfaz (`MotorTranscripcion`, `MotorHablantes`, `MotorTratamiento`, `MotorResumen`, `MotorChat`) con implementación local y de nube y un **selector automático**.
- El **modo de uso** (Simple / Medio / Avanzado) se lee de un `StateFlow<ModoUso>` global; cada pantalla muestra los controles según el modo (ver especificación).
- Procesado **no destructivo**: el audio original nunca se modifica.
- Las claves API se guardan cifradas con Android Keystore. Nunca en logs.
- Accesibilidad: `contentDescription` en todos los iconos, objetivos táctiles ≥ 48 dp, contraste AA.

## 7. Pruebas en el móvil

- El móvil **solo está conectado durante la ventana de la sección 3-D**. Nunca supongas que está conectado fuera de ella ni lo uses en otros pasos.
- Audios de prueba: `scripts/generar_audios_prueba.sh` (sin móvil, en la fase 01); `instalar_y_probar.sh` los sube al móvil si faltan.
- Para navegar la app: `adb shell input tap/swipe/text`, `adb shell uiautomator dump`, `adb exec-out screencap -p`. Guarda las capturas en `build/humo/faseNN/`.
- Para que las pruebas sin nadie hablando sean posibles, las builds debug incluyen en Laboratorio la opción «Simular grabación desde archivo».

## 8. Documentos del proyecto

| Archivo | Contenido |
|---|---|
| `docs/01_ESPECIFICACION.md` | Qué hace cada pantalla y cada modo |
| `docs/02_ARQUITECTURA.md` | Módulos, datos, motores, colas |
| `docs/03_DISENO_UI.md` | Diseño visual, navegación, mini‑reproductor |
| `docs/04_PLAN_COMPILACIONES.md` | Las 16 fases + 4 de reserva |
| `docs/05_MODELOS_IA.md` | Modelos locales y proveedores de nube |
| `docs/PROGRESO.md` | Estado actual (lo actualizas tú) |
| `docs/DECISIONES.md` | Decisiones tomadas sin preguntar (lo actualizas tú) |
| `docs/REGISTRO_COMPILACIONES.md` | Contador de compilaciones (lo actualizan los scripts) |
| `docs/TIEMPOS_ESTIMADOS.tsv` | Estimación de minutos por fase y paso |
| `docs/tiempos/historial.tsv` | Tiempos reales (lo actualiza `progreso.py`) |
