#!/usr/bin/env bash
# Crea audios de prueba en español (voces sintéticas, ruido, zumbido). No necesita el móvil.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
OUT=pruebas/audios; mkdir -p "$OUT/tmp"; T="$OUT/tmp"
decir() { espeak-ng -v "$1" -s "${3:-150}" -w "$T/$4.wav" "$2"; sox "$T/$4.wav" -r 16000 -c 1 "$T/$4_16k.wav"; }
silencio() { sox -n -r 16000 -c 1 "$T/sil_$1.wav" trim 0 "$1"; }
silencio 0.6

# 1) Monólogo de ~40 segundos
decir es "Buenos días a todos. Hoy vamos a repasar el plan del proyecto para el próximo trimestre. \
En primer lugar, el equipo de diseño entregará las pantallas principales antes del quince de enero. \
En segundo lugar, el equipo técnico preparará la primera versión de prueba a finales de febrero. \
Necesitamos revisar el presupuesto, que asciende a cuarenta y dos mil euros, y confirmar los responsables de cada tarea. \
María se encargará de la coordinación y Luis de las pruebas con usuarios. \
Por último, recordad que la próxima reunión será el martes a las diez de la mañana." 145 mono
sox "$T/mono_16k.wav" "$OUT/monologo.wav"

# 2) Conversación de 3 voces distintas
L=( "es+m3|Bienvenidos a la entrevista. ¿Podéis presentaros?"
    "es+f3|Hola, soy Ana, trabajo como ingeniera de sonido desde hace diez años."
    "es-419+m1|Yo soy Carlos, periodista, y me interesa la inteligencia artificial."
    "es+m3|Ana, ¿qué opinas de la transcripción automática?"
    "es+f3|Ha mejorado muchísimo, sobre todo cuando el audio está limpio."
    "es-419+m1|Coincido, aunque con mucho ruido todavía comete errores."
    "es+m3|Muy bien. Para terminar, ¿algún consejo para grabar mejor?"
    "es+f3|Acercarse al micrófono y evitar las salas con eco."
    "es-419+m1|Y hacer una prueba corta antes de empezar." )
LISTA=()
for i in "${!L[@]}"; do
  V="${L[$i]%%|*}"; TXT="${L[$i]#*|}"
  decir "$V" "$TXT" 150 "c$i"; LISTA+=("$T/c${i}_16k.wav" "$T/sil_0.6.wav")
done
sox "${LISTA[@]}" "$OUT/conversacion_3voces.wav"

# 3) Versiones degradadas: ruido + zumbido 50 Hz + picos
D=$(soxi -D "$OUT/conversacion_3voces.wav")
sox -n -r 16000 -c 1 "$T/ruido.wav" synth "$D" brownnoise vol 0.08
sox -n -r 16000 -c 1 "$T/zumbido.wav" synth "$D" sine 50 vol 0.05
sox -m "$OUT/conversacion_3voces.wav" "$T/ruido.wav" "$T/zumbido.wav" "$OUT/conversacion_ruido_zumbido.wav"
sox "$OUT/conversacion_3voces.wav" "$OUT/conversacion_reverb.wav" reverb 70 50 100

# 4) Formatos variados para importar
ffmpeg -loglevel error -y -i "$OUT/monologo.wav" -b:a 96k "$OUT/monologo.mp3"
ffmpeg -loglevel error -y -i "$OUT/conversacion_3voces.wav" -c:a aac -b:a 96k "$OUT/conversacion_3voces.m4a"
ffmpeg -loglevel error -y -i "$OUT/conversacion_ruido_zumbido.wav" -c:a libopus -b:a 32k "$OUT/conversacion_ruido.ogg" || true
ffmpeg -loglevel error -y -f lavfi -i color=c=black:s=320x240:d="$D" -i "$OUT/conversacion_3voces.wav" -shortest -c:v libx264 -c:a aac "$OUT/video_conversacion.mp4" || true
rm -rf "$T"
ls -la "$OUT"

echo "✅ Audios de prueba creados en $OUT. Se subirán al móvil en la primera instalación."
