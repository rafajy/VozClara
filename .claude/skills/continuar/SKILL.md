---
name: continuar
description: El móvil ya está conectado; instala, prueba y avisa para desconectar.
disable-model-invocation: true
---
El móvil ya está conectado. Sigue la parte D y E del protocolo de CLAUDE.md:
1. `python3 scripts/progreso.py paso 5` y `scripts/instalar_y_probar.sh NN`. Si no detecta el móvil, dime la causa probable y espera.
2. `python3 scripts/progreso.py paso 6` y haz todas las pruebas funcionales con el móvil, avisándome si vas a tardar más de lo anunciado.
3. `python3 scripts/progreso.py desconectar` y dime que ya puedo desconectar el móvil.
4. `python3 scripts/progreso.py paso 7`: verificador, PROGRESO.md, commit; luego `progreso.py fin`.
5. Para y dime qué debo comprobar en la app, y que puedo pedir correcciones (`/corregir …`) o «siguiente fase».
