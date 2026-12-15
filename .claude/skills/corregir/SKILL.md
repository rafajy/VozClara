---
name: corregir
description: Registra las correcciones que pide el usuario tras probar la app y decide con él cuándo hacerlas.
disable-model-invocation: true
argument-hint: "descripción de lo que hay que corregir"
---
Correcciones que he encontrado al probar la app: $ARGUMENTS

1. Analízalas (mira el código y las capturas de `build/humo/` si ayudan) y estima los minutos de cada una.
2. Dime cuántas compilaciones quedan (`docs/REGISTRO_COMPILACIONES.md`) y dame las dos opciones de CLAUDE.md §2: (a) corregir ahora con una compilación de reserva, con el tiempo total estimado y cuánto tiempo hará falta el móvil conectado; o (b) dejarlas para la compilación de la siguiente fase. Espera mi respuesta.
3. Si elijo (a): `python3 scripts/progreso.py correccion NN "corrección:min" …` y sigue el protocolo (B → pausa del móvil → D → E → F), compilando con `--reserva "motivo"`.
4. Si elijo (b): apúntalas en `docs/PROGRESO.md` › «Correcciones pendientes», haz commit y dime que puedo pasar a la siguiente fase.
