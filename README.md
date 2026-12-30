# VozClara

**VozClara** es una app Android para grabar o importar audio, mejorarlo, pasarlo a texto en español, saber quién habla y resumirlo con inteligencia artificial. Funciona **en el propio móvil, sin conexión y sin enviar nada a internet**; si quieres más velocidad o calidad, puedes usar también servicios de la nube con tu propia clave (se da prioridad a los gratuitos).

Está pensada para reuniones, clases, entrevistas, notas de voz o cualquier conversación que quieras tener por escrito.

## Qué hace

- **Grabar e importar:** grabación con pausa y marcadores (AAC, FLAC, Opus o WAV), también con la pantalla apagada; importa audio y vídeo de otras apps.
- **Tratar el audio:** quita ruido, zumbidos y clics, iguala el volumen y realza la voz (filtros clásicos y mejora de voz por IA), con pre‑escucha y perfiles. El original nunca se modifica.
- **Transcribir:** en el móvil con 18 modelos (Whisper, Parakeet, Canary, Moonshine, FastConformer…) o en la nube (Groq, Gemini, Mistral, Deepgram, AssemblyAI, ElevenLabs, OpenAI…). También **en vivo** mientras grabas.
- **Hablantes:** separa quién dice qué y reconoce voces conocidas.
- **Ver y editar el texto:** búsqueda, marcas de tiempo, corrección de hablantes y exportación a TXT, Markdown, DOCX, PDF, SRT y VTT.
- **Resumir y preguntar:** resúmenes (ideas, conclusiones, tareas…) y chat con el audio, con modelos locales (Gemma 4, Qwen3, Qwen3.5, Ministral 3, Granite 4.2) o de la nube (Gemini, Groq, Mistral, OpenRouter, Claude, OpenAI…).
- **«Hacerlo todo»:** trata, transcribe, separa hablantes y resume con un solo botón; los trabajos siguen en segundo plano con notificación.
- **Gestión:** biblioteca de audios con filtros, etiquetas, favoritos, papelera, búsqueda en todas las transcripciones y copias de seguridad en un ZIP.
- **Tres modos de uso:** *Simple* (un botón y listo), *Medio* y *Avanzado* (todos los parámetros y laboratorios para comparar modelos en tu móvil).

## Instalar

1. Descarga el APK de la [última versión](https://github.com/rafajy/VozClara/releases/latest) en el móvil y ábrelo (Android pedirá permiso para instalar apps de origen desconocido).
2. Requisitos: Android 10 o posterior, procesador de 64 bits (arm64). Para los modelos locales de resumen conviene un móvil de gama alta con 8–12 GB de RAM.
3. Los modelos de IA no van dentro del APK: la app te propone descargarlos la primera vez (Ajustes › Modelos). Las claves de la nube son opcionales y se guardan cifradas en el móvil.

## VozClara para Linux

Hay también una versión de escritorio para Linux (probada en MX Linux 25.3 KDE, Debian 13, x86_64) que hace lo mismo que la app: grabar e importar (también arrastrando archivos a la ventana), tratar el audio, transcribir en el PC (Whisper, Parakeet, Moonshine, Vosk…, también en vivo), hablantes, texto y exportar, resúmenes y chat con Gemma en el PC o con la nube, «Hacerlo todo», gestión, copias de seguridad (mismo formato que el móvil), bloqueo con PIN y los tres laboratorios.

- Es un único archivo **AppImage** (≈200 MB, lleva Java dentro): dale permiso de ejecución (`chmod +x VozClara-1.0.0-x86_64.AppImage`) y ábrelo con doble clic. No necesita instalar nada.
- Datos en `~/.local/share/VozClara`, ajustes en `~/.config/VozClara`, caché en `~/.cache/VozClara` (solo para tu usuario). Los modelos se descargan desde la app.
- Se compila con `bash escritorio/empaquetar.sh` (módulo `escritorio/`, Kotlin + Compose Desktop): usa el mismo código de la app Android allí donde no depende de Android.
- Atajos: Ctrl+F buscar en el texto, Ctrl+Mayús+F buscar en todo, Ctrl+Z/Ctrl+Y deshacer y rehacer, Ctrl+E exportar, Escape atrás; en Gestión, Ctrl+clic y Mayús+clic para elegir varios, clic derecho para el menú, Ctrl+A y Supr.

## Cómo está hecha

Kotlin y Jetpack Compose (Material 3), Hilt, Room, WorkManager y Media3; **whisper.cpp** y un motor de audio propio en C++ (JNI), **sherpa-onnx** para voz, hablantes y mejora de audio, y **LiteRT-LM** para los modelos de lenguaje locales. La especificación, la arquitectura y todas las decisiones están en [`docs/`](docs/).

La app se desarrolló íntegramente con **Claude Code**, fase a fase, siguiendo el método que se describe a continuación.

## Desarrollo con Claude Code

Claude Code desarrolla la app Android VozClara en tu PC Linux **fase a fase**, sin pedirte permisos mientras programa,
y **se detiene** cuando necesita el móvil y al final de cada fase para que pruebes y corrijas.
El informe PDF explica la app y cada paso con detalle.

### Preparación (una vez)
```bash
unzip VozClara_paquete_ClaudeCode.zip -d ~ && cd ~/VozClara
bash host/instalar_entorno_linux.sh --comprobar   # informe de lo que ya tienes (no cambia nada)
bash host/instalar_entorno_linux.sh               # instala solo lo que falte, tras confirmar
```
En el móvil: Opciones de desarrollador › Depuración USB activada (no hace falta tenerlo conectado ahora).

### Desarrollo
```bash
cd ~/VozClara
bash scripts/iniciar.sh            # abre Claude Code y empieza/continúa la fase actual (/fase)
```
Lo que verás en cada fase:
1. **Plan de la fase**: pasos, minutos de cada uno, tiempo que necesitará el móvil y hora aproximada en que te lo pedirá.
2. **Al empezar cada paso**: el tiempo que queda hasta el final de la fase.
3. **🔌 Listo para instalar** (aviso en el escritorio con sonido): cuánto tiempo tendrás que tener el móvil conectado.
   Conéctalo y escribe `continuar`.
4. **✅ Ya puedes desconectar el móvil.**
5. **🏁 Fase terminada**: qué probar en la app. Escribe tus correcciones (`/corregir …`) o `siguiente fase`
   (mejor: `/clear` y luego `/fase`).

**Límite de uso de Claude a mitad de una fase:** Claude Code espera solo a que se renueve y continúa donde lo dejó
(hace falta Claude Code 2.1.234 o posterior y suscripción de claude.ai; `iniciar.sh` lo comprueba y lo activa).
Al reanudar te dice cuánto ha esperado y el tiempo que queda; la espera no cuenta en los tiempos.
Deja la sesión abierta y el PC sin suspensión. Si es el límite **semanal** (se renueva en más de 24 h), elige
«Wait here, then continue automatically» en el menú que aparece.

Comandos dentro de Claude Code: `/fase`, `/continuar`, `/corregir <qué>`, `/estado`.
Más prudente (sin preguntas pero con comprobaciones de seguridad): `MODO=auto bash scripts/iniciar.sh`.

Límite: 20 compilaciones (16 fases + 4 de reserva). Reinstalar no cuenta. Si pides correcciones, Claude Code te
ofrecerá hacerlas ya (gasta una reserva) o incluirlas en la siguiente fase (no gasta).

### Contenido
| Ruta | Para qué |
|---|---|
| `CLAUDE.md` | Reglas y protocolo de fases con pausas |
| `.claude/skills/` | Comandos `/fase`, `/continuar`, `/corregir`, `/estado` |
| `.claude/agents/verificador.md` | Subagente revisor |
| `.claude/settings.json` | Límites de seguridad |
| `docs/` | Especificación, arquitectura, diseño, plan de compilaciones, modelos de IA, tiempos estimados, progreso |
| `scripts/iniciar.sh` | Abre Claude Code en la fase actual |
| `scripts/progreso.py` | Cronómetro: plan de la fase, tiempo restante, avisos de conectar/desconectar |
| `scripts/compilar.sh` / `instalar_y_probar.sh` | Compilar (cuenta, máx. 20) / instalar y probar en el móvil (no cuenta) |
| `scripts/avisar.sh` | Aviso en el escritorio con sonido |
| `host/instalar_entorno_linux.sh` | Comprueba tu PC e instala solo lo que falte |

## Licencia
VozClara se publica bajo **Creative Commons Reconocimiento-NoComercial 4.0 Internacional (CC BY-NC 4.0)**: puedes copiar, modificar y compartir el código y los documentos citando al autor ([rafajy](https://github.com/rafajy)) y enlazando la licencia, pero **no con fines comerciales**. Texto completo en [`LICENSE`](LICENSE) y en <https://creativecommons.org/licenses/by-nc/4.0/deed.es>.

Los componentes de terceros conservan sus licencias y no quedan cubiertos por CC BY-NC: whisper.cpp (MIT), Arm KleidiAI (Apache 2.0 / BSD-3), cabeceras de ONNX Runtime (MIT), las bibliotecas que se descargan al compilar (sherpa-onnx, LiteRT-LM, AndroidX…) y los modelos de IA que descarga la app, cada uno con la suya.
