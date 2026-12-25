# VozClara · Paquete para desarrollar la app con Claude Code

Claude Code desarrolla la app Android VozClara en tu PC Linux **fase a fase**, sin pedirte permisos mientras programa,
y **se detiene** cuando necesita el móvil y al final de cada fase para que pruebes y corrijas.
El informe PDF explica la app y cada paso con detalle.

## Preparación (una vez)
```bash
unzip VozClara_paquete_ClaudeCode.zip -d ~ && cd ~/VozClara
bash host/instalar_entorno_linux.sh --comprobar   # informe de lo que ya tienes (no cambia nada)
bash host/instalar_entorno_linux.sh               # instala solo lo que falte, tras confirmar
```
En el móvil: Opciones de desarrollador › Depuración USB activada (no hace falta tenerlo conectado ahora).

## Desarrollo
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

## Contenido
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
