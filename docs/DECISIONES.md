# Decisiones tomadas sin preguntar

| Fecha | Fase | Decisión | Motivo |
|---|---|---|---|
| (inicial) | — | Barra inferior con 6 destinos; Inicio se alcanza con el logo de la barra superior | Pedido: barra con las 6 pantallas; 7 iconos no caben con comodidad |
| (inicial) | — | Copia en Google Drive mediante el selector de archivos del sistema | Evita configurar OAuth en Google Cloud, que requeriría intervención del usuario |
| 2026-12-15 | 01 | compileSdk 37 (menor 2) y targetSdk 37 en lugar del 35 de `versiones_sdk.txt` | `core-ktx` 1.19.1 (última estable) exige compileSdk ≥ 37 y la plataforma `android-37.2` ya está instalada; CLAUDE.md pide targetSdk = última estable |
| 2026-12-15 | 01 | AGP 9.5.3 con Kotlin integrado (sin plugin `kotlin-android`), Kotlin 2.5.0, KSP 2.3.15, Gradle 9.9.4 | Últimas estables; AGP 9.5 exige Gradle ≥ 9.6 |
| 2026-12-15 | 01 | Se fuerza `kotlin-metadata-jvm` 2.5.0 en los procesadores de Hilt 2.61 | Hilt 2.61 solo lee metadatos hasta Kotlin 2.4 y fallaba con Kotlin 2.5 |
| 2026-12-15 | 01 | Room 2.8.5 (`androidx.room`) y no Room 3 (`androidx.room3`) | Room 2.8 es la línea estable madura con FTS4 y migraciones probadas; Room 3 cambia de paquete y de API |
| 2026-12-15 | 01 | La base de datos arranca con `Audio` + `AudioFts` (versión 1) | Room exige al menos una entidad; `Audio` es la base de todo y se usará en la fase 02. Esquemas exportados en `app/schemas/` |
| 2026-12-15 | 01 | Iconos de `material-icons-extended` 1.7.8 (Rounded relleno al estar seleccionado, Outlined si no) | Equivalen a Material Symbols Rounded sin añadir fuentes; R8 elimina los no usados en release |
| 2026-12-15 | 01 | Los iconos acompañados de texto visible (botones, tarjetas) usan `contentDescription = null`; los iconos solos siempre tienen descripción | Evita que TalkBack lea dos veces la misma etiqueta |
| 2026-12-15 | 01 | Búsqueda y Trabajos se abren como pantallas (no hojas) y Ajustes/sus secciones muestran flecha atrás además del logo | Más simple y accesible; el logo sigue llevando a Inicio desde cualquier pantalla |
| 2026-12-15 | 01 | Pantallas secundarias (Ajustes, secciones, Búsqueda, Trabajos) usan barra superior mediana: iconos arriba y título + chip de modo en segunda fila | Con flecha + logo + 4 acciones el título quedaba truncado («Ajust…») en el móvil |
| 2026-12-15 | 01 | Copia automática de Android desactivada (`allowBackup=false` + reglas que excluyen todo) | Las claves cifradas con Keystore no se pueden restaurar en otro dispositivo; la copia propia llega en la fase 14 |
