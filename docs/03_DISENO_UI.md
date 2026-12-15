# 03 · Diseño de interfaz

## Principios
1. **Simple primero**: en cada pantalla, una acción principal clara (botón grande y con color primario). Lo demás, secundario o plegado.
2. **Siempre se sabe dónde se está**: título de la pantalla + tarjeta del audio activo.
3. **Nada se pierde**: procesado no destructivo, papelera, deshacer.
4. **Feedback inmediato**: toda acción responde en < 100 ms (animación, snackbar o progreso).
5. **Progresivo**: Simple → Medio → Avanzado añade controles sin reorganizar la pantalla (mismo orden, secciones que aparecen).

## Estilo visual
- **Material 3 / Material You**: color dinámico tomado del fondo de pantalla (Android 12+), con paleta de respaldo propia (primario azul‑violeta `#5B5BD6`, secundario turquesa `#14B8A6`, terciario ámbar `#F59E0B`).
- Modo claro y oscuro (y "seguir al sistema").
- Tipografía Material 3 (Roboto Flex del sistema); títulos de pantalla `headlineSmall`, tarjetas `titleMedium`.
- Esquinas: tarjetas 20 dp, botones de Inicio 28 dp, chips 12 dp.
- Iconos: **Material Symbols Rounded** (relleno en el destino seleccionado).
- Movimiento: transiciones *shared axis* entre pantallas, contenedor que se expande al abrir un audio, mini‑reproductor que sube/baja con muelle suave. Respetar "reducir animaciones".

## Iconos de las 6 funciones (Inicio y barra inferior)

| Función | Icono Material Symbols | Color de la tarjeta en Inicio |
|---|---|---|
| Grabar e importar | `mic` | primaryContainer |
| Tratar audio | `graphic_eq` | secondaryContainer |
| Transcribir | `subtitles` | tertiaryContainer |
| Ver texto | `article` | primaryContainer |
| Resumir | `summarize` | secondaryContainer |
| Gestión de audios | `library_music` | tertiaryContainer |

Iconos de estado en Gestión: tratado `auto_fix_high`, transcrito `subtitles`, hablantes `groups`, resumido `summarize`. Encendido = color primario relleno; apagado = contorno gris. Cada uno con `contentDescription` ("Tratado: sí").

## Estructura de pantalla

```
┌──────────────────────────────────────┐
│ [logo] Título        🔍 ⏳ ◧ ⚙       │  barra superior (logo→Inicio, búsqueda, trabajos, modo, ajustes)
├──────────────────────────────────────┤
│ ┌ Audio activo ───────────────────┐  │  (Tratar/Transcribir/Texto/Resumir)
│ │ Reunión lunes · 32:10  ✦ ≡ 👥 ▤ │  │
│ └─────────────────────────────────┘  │
│                                      │
│        contenido de la pantalla      │
│                                      │
│      [  ACCIÓN PRINCIPAL GRANDE  ]   │
├──────────────────────────────────────┤
│ ━━━━━━━●───────────────────────────  │  mini‑reproductor (solo al reproducir):
│ Reunión lunes  TRATADO     0:42/3:10 │  progreso, nombre, insignia y tiempo
│   ⟲10    ⏸    ⟳10    1×    ✕        │  botones (iguales en los tres modos)
├──────────────────────────────────────┤
│  🎤   〰   ⧉   ▤   ≣   ♫            │  barra inferior (6 destinos)
└──────────────────────────────────────┘
```

## Inicio
Cuadrícula 2×3 de tarjetas grandes (altura ~120 dp) con icono 40 dp, título y subtítulo de una línea ("Graba o trae un audio", "Quita ruido y mejora la voz", "Convierte la voz en texto", "Lee y edita la transcripción", "Obtén lo esencial", "Todos tus audios"). Encima: FAB extendido "Grabar ahora" y botón tonal "Hacerlo todo". Debajo: carrusel/lista "Recientes".

## Mini‑reproductor
- Dos filas (nombre, insignia y tiempo; debajo −10 s, pausa, +10 s, velocidad y ✕), iguales en los tres modos; superficie `surfaceContainerHigh`, esquinas superiores 16 dp, sombra suave.
- Barra de progreso fina arriba (arrastrable con objetivo táctil ampliado).
- Aparece con animación al empezar a reproducir; desaparece al terminar o al pulsar ✕.
- La barra inferior nunca queda tapada; el contenido de la pantalla añade padding inferior mientras está visible.

## Editor de onda (pantalla Tratar)

```
┌──────────────────────────────────────┐
│  0:00     0:10     0:20     0:30     │  regla de tiempos
│ ▁▃▅▇▅▃▂▁▂▃▅█▇▅▃▂▁▁▂▃▅▇▆▄▂▁▂▃▅▇▅▃▂▁ │
│ ▔▀▀▀▀▀▔▔▀▀▀▀▀▀▀▔▔▀▀▀▀▀▀▔▔▀▀▀▀▀▔▔▔ │  forma de onda (simétrica)
│        ◖▓▓▓▓▓▓▓▓│▓▓▓▓▓▓◗           │  selección sombreada con tiradores ◖ ◗
│                  ┃ 0:14,3           │  cabezal: barra roja + etiqueta al arrastrar
│ [====▭=====================]        │  minibarra de vista general
│ Sel. 0:08,2 – 0:21,7 (13,5 s)  ⟲ ✕  │  datos de la selección · seleccionar todo · quitar
│ ⏮  ▶  [▶ selección]  [⟳ bucle]      │  controles
│ Aplicar a: ( Selección | Todo )      │  ámbito
└──────────────────────────────────────┘
```

- **Altura** de la onda: 160 dp (Simple) / 200 dp (Medio y Avanzado); en horizontal ocupa la mitad de la pantalla.
- **Colores**: onda en `onSurfaceVariant` (original) o `primary` (tratado); selección en `primary` al 20 % con bordes `primary`; **cabezal en rojo** (`#E53935` en claro, `#FF5252` en oscuro, nunca el color dinámico, para que se reconozca siempre); ventana de pre‑escucha con borde discontinuo `tertiary`.
- **Tiradores**: círculos de 24 dp en los extremos de la selección con zona táctil de 48 dp; al arrastrarlos aparece una **lupa** (onda ampliada ×8 sobre el dedo) y vibración ligera al pasar por un paso por cero o un silencio (si el imán está activo).
- **Rendimiento**: el cabezal se dibuja a 60 fps en una capa separada de la onda (la onda solo se repinta al cambiar zoom o desplazamiento). Picos precalculados en varias resoluciones.
- **Gestos** (sin conflictos): tocar = mover cabezal · arrastrar barra roja = buscar · pulsación larga + arrastrar = nueva selección · arrastrar tiradores = ajustar · arrastrar dentro de la selección = moverla · pellizcar = zoom · dos dedos o minibarra = desplazar · doble toque = encajar.
- **Accesibilidad**: la onda es un control ajustable para TalkBack (deslizar arriba/abajo mueve el cabezal 1 s; acciones personalizadas «Marcar inicio de selección aquí», «Marcar fin aquí», «Seleccionar todo»). Los tiempos también se pueden escribir (Medio/Avanzado).

## Estados
- **Vacío**: ilustración simple (vectorial propia, sin marcas), texto amable y botón de acción.
- **Cargando/procesando**: progreso lineal con porcentaje y tiempo restante estimado; texto que explica qué pasa ("Separando voces…").
- **Error**: tarjeta con explicación en lenguaje llano + "Reintentar" + "Ver detalles" (Avanzado).

## Accesibilidad
TalkBack completo, objetivos ≥ 48 dp, contraste AA, tamaños de fuente del sistema hasta 200 % sin cortes, no depender solo del color (iconos de estado con forma y texto alternativo).

## Selector de modo
Icono `tune` en la barra superior → menú con tres opciones (radio) y descripción corta de cada modo. Un chip discreto bajo el título indica el modo actual en Medio/Avanzado.
