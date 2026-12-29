# Registro de compilaciones

Límite: 40 (16 planificadas + 4 de reserva; el usuario lo levantó de 20 a 30 el 2026-12-17 y a 40 el 2026-12-23). Lo actualizan `scripts/compilar.sh` (contador) y `scripts/instalar_y_probar.sh` (resultado en el móvil).

CONTADOR=33

| Nº | Fecha | Fase | Título | APK | Instalado | Prueba de humo |
|---|---|---|---|---|---|---|
| 1 | 2026-12-15 10:44 | 01 | Esqueleto, tema y navegación | VozClara_c01_fase01.apk | sí | OK |
| 2 | 2026-12-15 11:26 | 02 | Grabar e importar | VozClara_c02_fase02.apk | sí | OK |
| 3 | 2026-12-15 11:44 | 03 | Reproductor global y mini-reproductor | VozClara_c03_fase03.apk | sí | OK |
| 4 | 2026-12-15 12:10 | 04 | Gestión de audios completa | VozClara_c04_fase04.apk | sí | OK |
| 5 | 2026-12-15 12:45 | 05 | Motor nativo y transcripción local | VozClara_c05_fase05.apk | sí | OK |
| 6 | 2026-12-15 15:43 | 06 | Transcripción en la nube | VozClara_c06_fase06.apk | sí | OK |
| 7 | 2026-12-15 16:47 | 07 | Transcripción en vivo | VozClara_c07_fase07.apk | sí | OK |
| 8 | 2026-12-15 17:31 | 08 | Reconocimiento de hablantes | VozClara_c08_fase08.apk | sí | OK |
| 9 | 2026-12-15 21:02 | 09 | Pantalla Texto completa y exportación | VozClara_c09_fase09.apk | sí | OK |
| 10 | 2026-12-15 21:54 | 10 | Editor de onda y tratamiento I (DSP clásico) | VozClara_c10_fase10.apk | sí | OK |
| 11 | 2026-12-16 01:00 | 11 | Tratamiento de audio II (IA, perfiles, pre-escucha, registro) | VozClara_c11_fase11.apk | sí | OK |
| 12 | 2026-12-16 11:24 | 12 | Resúmenes | VozClara_c12_fase12.apk | sí | OK |
| 13 | 2026-12-16 12:30 | 13 | Chat con el audio y búsqueda global | VozClara_c13_fase13.apk | sí | OK |
| 14 | 2026-12-16 16:03 | 14 | Ajustes completos, privacidad y copia de seguridad | VozClara_c14_fase14.apk | sí | OK |
| 15 | 2026-12-16 17:15 | 15 | Pulido de experiencia | VozClara_c15_fase15.apk | sí | OK |
| 16 | 2026-12-16 17:59 | 16 | Versión final | VozClara_c16_fase16.apk | sí | OK |
| 17 | 2026-12-16 21:04 | 16 | Correcciones fase 16 + bloque 1 de rendimiento — RESERVA: Correcciones de la fase 16 y bloque 1 del análisis de rendimiento (VAD, IA en paralelo, espacio, contexto 16k) | VozClara_c17_fase16.apk | sí | OK |
| 18 | 2026-12-17 00:29 | 16 | Bloque 2: reanudación y q8_0 predeterminado — RESERVA: Bloque 2 de rendimiento (reanudación, tiempo estimado) y turbo q8_0 predeterminado, pedido por el usuario | VozClara_c18_fase16.apk | sí | OK |
| 19 | 2026-12-17 09:28 | 16 | Bloque 3: motor (una pasada, notas comunes, capítulos, hablantes) — RESERVA: Bloque 3 de rendimiento y correcciones pendientes, pedido por el usuario | VozClara_c19_fase16.apk | sí | OK |
| 20 | 2026-12-17 14:22 | 16 | Bloque 4: velocidad (Parakeet, núcleos, IA en paralelo, Gemma MTP) — RESERVA: Bloque 4 de velocidad pedido por el usuario (límite de 20 levantado) | VozClara_c20_fase16.apk | sí | OK |
| 21 | 2026-12-17 20:14 | 16 | Bloque 5: correcciones de c20 y más velocidad (decodificación, Parakeet, IA, precarga) — RESERVA: Correcciones de la revisión de c20 y bloque 5 de velocidad pedidos por el usuario | VozClara_c21_fase16.apk | sí | OK |
| 22 | 2026-12-17 21:07 | 16 | Bloque 6: decodificación en paralelo, WAV directo y hablantes más rápidos — RESERVA: Bloque 6 de velocidad pedido por el usuario (decodificación AAC en paralelo) | VozClara_c22_fase16.apk | sí | OK |
| 23 | 2026-12-17 22:30 | 16 | Bloque 7: IA de ruido en banda completa y Gemma con contexto a medida — RESERVA: Bloque 7 pedido por el usuario: mejorar la IA de ruido y la velocidad de escritura del resumen | VozClara_c23_fase16.apk | sí | OK |
| 24 | 2026-12-18 09:39 | 16 | Corrección 8: velocidad real (hilos según núcleos permitidos, registro de rendimiento, estimación con trabajos reales) — RESERVA: Velocidad real frente a Rendimiento de voz y mejora por IA, pedido por el usuario | VozClara_c24_fase16.apk | sí | OK |
| 25 | 2026-12-18 21:23 | 16 | Corrección 9: IA estéreo en una pasada y DPDFNet nativo con pesos compartidos — RESERVA: Corrección 9: velocidad de la mejora de voz por IA (estéreo y pesos compartidos) | VozClara_c25_fase16.apk | sí | OK |
| 26 | 2026-12-19 15:01 | 16 | Correcciones: whisper q8_0, Kroko en vivo, FastConformer, registro del resumen, casita y barras — RESERVA: corrección 10 pedida por el usuario (velocidad de whisper, modelos nuevos, vivo, interfaz) | VozClara_c26_fase16.apk | sí | OK |
| 27 | 2026-12-22 13:02 | 16 | Corrección 11: modelos nuevos en vivo y de grabación, laboratorio de modelos, KleidiAI, selectores — RESERVA: Corrección 11 pedida por el usuario: modelos nuevos, laboratorio y aceleración | VozClara_c27_fase16.apk | sí | OK |
| 28 | 2026-12-22 14:17 | 16 | Corrección 12: laboratorio de modelos visible y sin fallos, Moonshine, memoria y revisión de c27 — RESERVA: Corrección 12 pedida por el usuario: el laboratorio de modelos no hacía nada al evaluar | VozClara_c28_fase16.apk | sí | OK |
| 29 | 2026-12-22 19:44 | 16 | Corrección 13: laboratorio con escucha del trozo y referencia corregible para reevaluar — RESERVA: Corrección 13 pedida por el usuario: escuchar el trozo y corregir la referencia del laboratorio | VozClara_c29_fase16.apk | sí | OK |
| 30 | 2026-12-23 13:56 | 16 | Corrección 14: laboratorios en primer plano, de hablantes y de resúmenes; más modelos — RESERVA: corrección 14: evaluación en primer plano, laboratorio de hablantes y de resúmenes, huellas y modelos de lenguaje nuevos | VozClara_c30_fase16.apk | sí | OK |
| 31 | 2026-12-24 12:24 | 16 | Corrección 15: auditoría, primer plano del laboratorio y 3 modelos de resumen — RESERVA: Corrección 15: auditoría del código, primer plano del laboratorio (pendiente de c30) y modelos de resumen nuevos | VozClara_c31_fase16.apk | sí | OK |
| 32 | 2026-12-25 18:58 | 16 | Versión final: arreglos tras c31 — RESERVA: Versión final pedida por el usuario: arreglos de la revisión de la corrección 15 | VozClara_c32_fase16.apk | sí | OK |
| 33 | 2026-12-29 17:02 | 16 | Corrección 16: referencia y matriz de errores en el laboratorio, transcripción fusionada — RESERVA: Corrección 16 pedida por el usuario (prb.txt): laboratorio con referencia elegible y matriz, fusión de transcripciones | VozClara_c33_fase16.apk | sí | OK |
