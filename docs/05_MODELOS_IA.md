# 05 · Modelos de IA y proveedores

> **Regla:** todo lo de este documento puede haber cambiado. Antes de implementar cada parte, Claude Code verifica en la fuente oficial (GitHub releases, Hugging Face, documentación del proveedor) y actualiza `assets/catalogo_modelos.json` y `assets/proveedores.json`. Si algo ya no existe, elige el sustituto más cercano y lo anota en `DECISIONES.md`.

## 1. Transcripción local — whisper.cpp

Idioma fijo `es`. Modelos GGML cuantizados del repositorio de Hugging Face `ggerganov/whisper.cpp`.

| Calidad (Medio) | Modelo sugerido | Tamaño aprox. | Uso |
|---|---|---|---|
| Rápido | `ggml-base-q5_1` o `ggml-small-q5_1` | 60–190 MB | Vivo y borradores |
| Equilibrado (por defecto) | `ggml-large-v3-turbo-q5_0` | ~550 MB | Uso general en gama alta |
| Preciso | `ggml-large-v3-q5_0` | ~1,1 GB | Máxima calidad, más lento |

- Si existe un modelo afinado para español de calidad contrastada y formato compatible, puede añadirse como opción en Avanzado.
- Usar marcas de tiempo por token/palabra para la alineación con hablantes.
- Prompt inicial = vocabulario personalizado + frase de estilo en español con puntuación (mejora la puntuación).
- Hilos por defecto: núcleos grandes del SoC (detectar) − 0.

## 2. VAD, hablantes y mejora de voz — sherpa-onnx (k2-fsa)

Usar la última release estable (AAR o librerías `.so` + API Kotlin del repositorio).

| Función | Modelo sugerido (verificar en releases de sherpa-onnx) |
|---|---|
| VAD | Silero VAD (onnx) |
| Segmentación de hablantes | pyannote segmentation 3.0 (versión onnx de sherpa-onnx) |
| Huella de voz (embeddings) | 3D‑Speaker (ERes2Net / CAM++) o NeMo TitaNet; elegir el de mejor equilibrio en español |
| Agrupamiento | Clustering de sherpa-onnx: `num_clusters` (fijo) o `threshold` (auto) |
| Mejora de voz (IA) | GTCRN (ligero) y, si está disponible, DPDFNet u otro de mayor calidad |
| Separación de fuentes | Si sherpa-onnx ofrece un modelo de separación voz/fondo usable en móvil → "Aislar voz" (si no, en Laboratorio) |

Correspondencia de preajustes de hablantes (valores iniciales, ajustar con el audio de prueba):

| Preajuste | Umbral de agrupamiento | Duración mínima de turno | Fusión de segmentos cortos |
|---|---|---|---|
| Reducir voces detectadas | alto (≈0,75) | 1,0 s | agresiva |
| Equilibrada | medio (≈0,6) | 0,5 s | normal |
| Separar voces parecidas | bajo (≈0,45) | 0,3 s | mínima |

Deslizador de sensibilidad 0–100 → umbral lineal entre 0,85 (0) y 0,35 (100).

## 3. Resumen y chat local — LiteRT-LM

- Runtime **LiteRT-LM** (API Kotlin) con modelo **Gemma** en formato `.litertlm` desde la comunidad LiteRT de Hugging Face (p. ej. Gemma 4 E2B; si el móvil tiene ≥ 12 GB RAM, ofrecer también E4B).
- Aceleración GPU si está disponible; si falla, CPU.
- Ventana de contexto limitada → resumen jerárquico por fragmentos.

## 4. Proveedores de nube (prioridad: gratuitos)

El usuario quiere poder usar la nube **sin pagar por uso**: basta con crear una cuenta en el servicio y copiar su clave.
Se clasifican en tres tipos, que la app muestra con una etiqueta en cada proveedor:

- **GRATIS** — cupo gratuito que se renueva (por minuto/día/mes) y sin tarjeta.
- **CRÉDITO GRATIS** — saldo de regalo al crear la cuenta, sin tarjeta; cuando se agota, la API se **pausa** (no cobra nada salvo que el usuario añada una tarjeta en su cuenta del proveedor).
- **DE PAGO** — pago por uso; solo disponible si el usuario desactiva «Solo servicios gratuitos».

> Datos comprobados en diciembre de 2026 (documentación de cada proveedor y comparativas). **Cambian a menudo**: antes de implementar cada uno, Claude Code verifica condiciones, límites, endpoints e IDs de modelo en la documentación oficial y actualiza `app/src/main/assets/proveedores.json` (partiendo de `app-config/proveedores_inicial.json`). Si un servicio ha dejado de ser gratuito, se marca como DE PAGO y se anota en `DECISIONES.md`.

### 4.1 Transcripción (y hablantes)
| Proveedor | Tipo | Qué aporta | Hablantes | Vivo | Condiciones y límites a verificar |
|---|---|---|---|---|---|
| **Groq** | GRATIS | Whisper large‑v3 y large‑v3‑turbo, muy rápido; API compatible con OpenAI | No (usar diarización local) | No | Sin tarjeta. Plan Free publicado: 20 peticiones/min, 2.000/día, 7.200 s de audio/hora y 28.800 s/día (8 h). Hay avisos de un posible recorte del plan Free a partir del 14‑12‑2026 (10 pet./min y 100/día por modelo) aún no reflejado en la documentación |
| **Google Gemini** (AI Studio) | GRATIS | Modelo Flash multimodal: transcribe con instrucciones (marcas de tiempo y etiquetas de hablante aproximadas) | Aproximado, por instrucción | No | Sin facturación. Límites por modelo en AI Studio. **En el plan gratuito Google usa el contenido para mejorar sus productos** |
| **Mistral** (Voxtral) | GRATIS | Voxtral Transcribe: buena calidad en español, diarización, marcas por palabra, sesgo de vocabulario; Voxtral Realtime | Sí | Sí | Modo Free sin tarjeta con uso mensual incluido (cantidad en la página Limits de la cuenta). Requiere verificar un teléfono; en el plan Experiment las peticiones pueden usarse para entrenar |
| **Cloudflare Workers AI** | GRATIS | Whisper | No | No | Sin tarjeta. 10.000 «neuronas»/día gratis; Whisper consume ~41 neuronas por minuto de audio (≈ 4 h/día si no se usa para otra cosa). Necesita ID de cuenta + token |
| **ElevenLabs** (Scribe) | GRATIS | Scribe: alta precisión, diarización (hasta 32 hablantes), marcas por palabra; Scribe Live | Sí | Sí | Plan Free con créditos mensuales (pocas horas de transcripción al mes). Requiere atribución y no permite uso comercial (válido para uso personal) |
| **Deepgram** | CRÉDITO GRATIS | Nova‑3 en español, diarización, streaming | Sí | Sí | 200 $ sin tarjeta y sin caducidad (≈ 700 h de Nova‑3 sin extras) |
| **AssemblyAI** | CRÉDITO GRATIS | Muy buena diarización, `speakers_expected` | Sí | Sí | 50 $ sin tarjeta, no caducan; al agotarse la API se pausa |
| **Speechmatics** | CRÉDITO GRATIS | Diarización, buena calidad en español | Sí | Sí | 100 $ sin tarjeta; al agotarse se pausa el acceso |
| **Gladia** | CRÉDITO GRATIS | Diarización incluida, vocabulario | Sí | Sí | 50 € de regalo, válidos un año, sin tarjeta |
| OpenAI | DE PAGO | Modelos de transcripción de OpenAI | Según modelo | No | Solo con «Solo servicios gratuitos» desactivado |

### 4.2 Resumen y chat
| Proveedor | Tipo | Modelos | Condiciones y límites a verificar |
|---|---|---|---|
| **Google Gemini** | GRATIS | Flash / Flash‑Lite (contexto muy largo: ideal para resumir transcripciones largas sin trocear) | Límites por modelo en AI Studio; contenido usado para mejorar productos en el plan gratuito |
| **Groq** | GRATIS | gpt‑oss‑120b, Qwen y otros abiertos | Plan Free publicado: 30 pet./min, 1.000 pet./día y 200.000 tokens/día por modelo (posible recorte el 14‑12‑2026) |
| **Mistral** | GRATIS | Mistral Small / Medium | Modo Free con uso mensual incluido, compartido con la transcripción |
| **OpenRouter** | GRATIS | Modelos con variante `:free` | 20 pet./min y 50 pet./día sin créditos comprados |
| **Cloudflare Workers AI** | GRATIS | Llama, gpt‑oss y otros | Comparte las 10.000 neuronas/día con Whisper |
| Anthropic (Claude) | DE PAGO | Sonnet / Haiku actuales | La suscripción de claude.ai **no** incluye la API: se paga aparte por uso |
| OpenAI | DE PAGO | GPT actual | Pago por uso |

Descartados por ahora: Cerebras (su plan gratuito terminó en 2026; el crédito de prueba exige registrar un medio de pago) y GitHub Models (condiciones del uso gratuito poco claras a finales de 2026). Claude Code puede añadirlos si al implementar comprueba que vuelven a ser gratuitos.

### 4.3 Comportamiento de la app con los proveedores
- Ajuste **«Solo servicios gratuitos»** (activado por defecto): los proveedores DE PAGO aparecen desactivados con su etiqueta.
- **Selector automático** (modo Simple y opción «Automático»), en este orden: local → GRATIS → CRÉDITO GRATIS → DE PAGO (solo si está permitido). Dentro de cada tipo, el orden se puede cambiar en Ajustes (Avanzado). Para «con hablantes» solo entran los que tienen diarización; si ninguno está configurado, transcripción en la nube + diarización local.
- **Contador de uso** por proveedor (peticiones, minutos de audio, tokens; del día y del mes) frente a los límites de `proveedores.json`, con barra en Ajustes; para los de crédito, saldo estimado.
- **Límites alcanzados** (HTTP 429 o cupo agotado): si es un límite por minuto, espera y reintenta; si es diario/mensual o el crédito se acabó, pasa al **siguiente proveedor** de la lista y avisa («Groq ha agotado el cupo de hoy; uso Mistral»). Si no queda ninguno, usa el motor local.
- **Aviso de privacidad** junto a los proveedores que usan los datos para entrenar (Gemini gratis, Mistral Experiment) y la primera vez que se envía un audio a cada uno.
- **Guía «Cómo conseguir la clave»** para cada proveedor: pasos breves en español, botón que abre la consola del servicio, campo para pegar la clave y «Probar conexión».
- Troceado de audio según el tamaño/duración máximos de cada proveedor (campo en `proveedores.json`).

Mapeo de opciones: número de hablantes → `speakers_expected`/rango del proveedor; vocabulario → `prompt`/`keyterms`/`context_bias`/`word_boost` según proveedor; con Gemini, ambos van en la instrucción.

## 5. Plantillas de prompt de resumen

Prompt de sistema (español):
> Eres un asistente que resume transcripciones de audio en español. Sé fiel al contenido: no inventes datos. Si algo no está claro en la transcripción, dilo. Devuelve Markdown limpio.

Por petición se añaden: plantilla (contexto), tipo (estructura exacta de salida), extensión (límite orientativo de palabras: Rápido 60, Breve 150, Medio 350, Detallado 800+), elementos opcionales, instrucciones del usuario y la transcripción con `[mm:ss] Hablante: texto`.

Estructuras por tipo:
- **Párrafo**: prosa continua.
- **Esquema**: viñetas jerárquicas.
- **Ideas y conclusiones**: "Ideas principales" + "Conclusiones".
- **Académico**: Introducción, Desarrollo, Conclusiones, Conceptos clave.
- **Acta**: Fecha/asistentes (hablantes), Orden del día, Acuerdos, Tareas (responsable, plazo), Próximos pasos.
- **Entrevista**: pares Pregunta/Respuesta resumidos.
- **Cronológico**: lista con marcas de tiempo.
- **Ejecutivo**: TL;DR de 2 líneas, puntos clave, riesgos, decisiones necesarias.
- **Temático**: secciones por tema con lo dicho en cada uno.
