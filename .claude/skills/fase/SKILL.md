---
name: fase
description: Empieza o continúa la fase actual de VozClara con el protocolo de pausas y avisos de tiempo.
disable-model-invocation: true
argument-hint: "[número de fase, opcional]"
---
Empieza o continúa la fase $ARGUMENTS de VozClara (si no indico número, la de `docs/PROGRESO.md`).

Sigue exactamente el protocolo de la sección 3 de CLAUDE.md:
- Si `docs/tiempos/actual.json` existe, la fase ya estaba empezada (por ejemplo, se cerró la sesión o se cortó por un límite de uso): ejecuta `python3 scripts/progreso.py reanudar`, dime en qué punto está y cuánto queda, y continúa desde ahí sin rehacer lo que ya funciona.
- Si no, ejecuta `python3 scripts/progreso.py iniciar NN` y muéstrame el plan con sus tiempos; después planifica, desglosa la implementación y trabaja.
- Si hay «Correcciones pendientes» en `docs/PROGRESO.md`, inclúyelas como subpasos de la implementación.
- En la fase 01, genera los audios de prueba con `scripts/generar_audios_prueba.sh`.
- Al empezar cada paso, ejecuta `progreso.py paso <id>` y dime el tiempo restante hasta el final de la fase.
- Cuando el APK esté compilado, ejecuta `progreso.py movil <min>`, dime cuánto tiempo tendrá que estar conectado el móvil y **para**.
