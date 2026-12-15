#!/usr/bin/env bash
# Aviso en el escritorio + sonido. Uso: scripts/avisar.sh "título" "texto"
T="${1:-VozClara}"; M="${2:-}"
if command -v notify-send >/dev/null 2>&1; then
  notify-send -u critical -a "VozClara" "$T" "$M" 2>/dev/null || true
fi
for s in /usr/share/sounds/freedesktop/stereo/complete.oga /usr/share/sounds/freedesktop/stereo/bell.oga; do
  if [ -f "$s" ]; then
    (command -v paplay >/dev/null && paplay "$s") 2>/dev/null || (command -v pw-play >/dev/null && pw-play "$s") 2>/dev/null || true
    break
  fi
done
exit 0
