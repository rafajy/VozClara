# VozClara para Linux

Versión de escritorio de VozClara para Linux x86_64. Se ha probado en MX Linux 25.3, que está basado en Debian 13.

## Instalar y abrir

1. Descarga `VozClara-<versión>-x86_64.AppImage`.
2. Dale permiso de ejecución: en las propiedades del archivo, o con `chmod +x VozClara-*.AppImage`.
3. Ábrelo con doble clic.

No necesita instalar Java: lo lleva dentro.

## Dónde guarda tus datos

Sigue la norma XDG:

| Qué | Carpeta |
|---|---|
| Base de datos, audios y modelos | `~/.local/share/VozClara` |
| Ajustes | `~/.config/VozClara` |
| Cachés | `~/.cache/VozClara` |

## Cómo está hecha

- **Interfaz:** Kotlin con Compose Multiplatform (escritorio) y Material 3, con la misma paleta que la app Android.
- **Código compartido:** la lógica que no depende de Android (base de datos, fusión de transcripciones, laboratorio, paletas…) se compila desde las fuentes de `app/`, sin copiarla. La lista está en `fuentesCompartidas`, dentro de `escritorio/build.gradle.kts`.
- **Textos:** usa el mismo `app/src/main/res/values/strings.xml`. Los textos que solo existen en el escritorio están en `escritorio/textos/strings_escritorio.xml`.
- **Motor nativo:** whisper.cpp, el tratamiento de audio, los hablantes y la mejora de voz, en C++. Se compilan desde `nativo/src/main/cpp` para x86_64 con AVX2 (`escritorio/nativo/CMakeLists.txt`). Hace falta un procesador de 2013 o posterior.
- **Base de datos:** Room con SQLite incluido. Tiene el mismo esquema que la app Android (versión 9).

## Compilar

Todo se ejecuta desde la raíz del proyecto.

| Para | Orden |
|---|---|
| Abrir la app sin empaquetar | `./gradlew :escritorio:run` |
| Pruebas | `./gradlew :escritorio:test` (las capturas quedan en `escritorio/build/capturas/`) |
| AppImage | `escritorio/empaquetar.sh` (lo genera en `entregas/`) |

## Fases

| Fase | Contenido |
|---|---|
| E1 | Base, motores nativos, ventana y AppImage |
| E2 | Grabar, importar y reproductor |
| E3 | Tratar el audio |
| E4 | Transcribir (en local, en vivo, en cola y fusionada) |
| E5 | Hablantes |
| E6 | Texto, exportar y búsqueda |
| E7 | Resúmenes, chat y nube |
| E8 | Gestión, «Hacerlo todo», modos de uso y privacidad |
| E9 | Laboratorios |
| E10 | Pulido y AppImage final |
