#!/usr/bin/env bash
# Abre Claude Code en la carpeta del proyecto, sin pedir permisos, y empieza o continúa la fase actual.
# Si se alcanza un límite de uso a mitad de una fase, Claude Code espera a que se renueve y continúa solo.
# Uso: bash scripts/iniciar.sh            (salta todos los permisos)
#      MODO=auto bash scripts/iniciar.sh  (modo auto: sin preguntas, con comprobaciones de seguridad)
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno

# La espera automática al límite de uso necesita Claude Code 2.1.234 o posterior
V=$(claude --version 2>/dev/null | grep -oE '[0-9]+\.[0-9]+\.[0-9]+' | head -1)
if [ -n "$V" ] && [ "$(printf '%s\n%s\n' "$V" "2.1.234" | sort -V | head -1)" != "2.1.234" ]; then
  echo "⚠ Tienes Claude Code $V. Para que espere solo al renovarse el límite de uso hace falta la 2.1.234 o posterior."
  read -r -p "¿Actualizo ahora con «claude update»? [S/n] " R
  case "${R:-S}" in [nN]*) ;; *) claude update ;; esac
fi
if [ -n "${ANTHROPIC_API_KEY:-}" ]; then
  echo "ℹ Usas una clave de API: se paga por uso y no hay límite que esperar (la espera automática no aplica)."
fi

# Activa la continuación automática solo para esta sesión (no toca tus ajustes personales)
P=(--settings '{"autoContinueAtUsageLimit": true}')
if [ "${MODO:-bypass}" = "auto" ]; then P+=(--permission-mode auto); else P+=(--dangerously-skip-permissions); fi
[ -n "${MODELO:-}" ] && P+=(--model "$MODELO")

if [ ! -d .git ]; then
  git init -q && git config user.name "Claude Code" && git config user.email "claude@localhost"
  printf 'build/\n.gradle/\nlocal.properties\nentregas/\nlogs/\npruebas/audios/\n*.keystore\nfirma/\n.entorno\ndocs/tiempos/actual.json\ndocs/tiempos/latidos.log\n' > .gitignore
  git add -A && git commit -qm "Paquete inicial"
fi
exec claude "${P[@]}" "/fase"
