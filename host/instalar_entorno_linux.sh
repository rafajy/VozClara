#!/usr/bin/env bash
# Comprueba tu PC y deja listo el entorno para que Claude Code desarrolle VozClara.
# 1) Detecta lo que ya tienes (JDK, Android SDK/NDK/CMake, Gradle, adb, herramientas de audio,
#    permisos USB, Claude Code) y muestra un informe. NO cambia nada en esta fase.
# 2) Solo si falta algo, te lo enseña y pide confirmación antes de instalar únicamente eso.
#    Reutiliza el SDK y el JDK de Android Studio si los tienes.
# Uso:  bash host/instalar_entorno_linux.sh              (comprobar e instalar lo que falte)
#       bash host/instalar_entorno_linux.sh --comprobar  (solo informe, no instala nada)
#       bash host/instalar_entorno_linux.sh --si         (instalar lo que falte sin preguntar)
# Ejecútalo con tu usuario normal (sin sudo delante). Se puede repetir sin problema.
set -u
PROYECTO="$(cd "$(dirname "$0")/.." && pwd)"
SOLO_COMPROBAR=0; SIN_PREGUNTAR=0
for a in "$@"; do case "$a" in --comprobar) SOLO_COMPROBAR=1 ;; --si) SIN_PREGUNTAR=1 ;; esac; done
[ "$(id -u)" -eq 0 ] && { echo "❌ No lo ejecutes como root ni con sudo: usa tu usuario normal."; exit 1; }

# Requisitos mínimos
JDK_MIN=17; NDK_MIN=27; CMAKE_MIN=3.22.1

OK="✔"; NO="✗"; ACT="↻"
FALTA_SISTEMA=()   # paquetes del sistema (necesitan sudo)
FALTA_SDK=()       # paquetes del Android SDK (sin sudo)
NECESITA_UDEV=0; NECESITA_CMDTOOLS=0; NECESITA_GRADLE=0; NECESITA_CLAUDE=0; NECESITA_LICENCIAS=0
linea() { printf "  %s %-22s %s\n" "$1" "$2" "$3"; }
ver_ge() { [ "$(printf '%s\n%s\n' "$2" "$1" | sort -V | head -1)" = "$2" ]; }   # ¿$1 >= $2?

# ---------- Gestor de paquetes ----------
if command -v apt-get >/dev/null; then PM=apt
elif command -v dnf >/dev/null; then PM=dnf
elif command -v pacman >/dev/null; then PM=pacman
elif command -v zypper >/dev/null; then PM=zypper
else PM=desconocido; fi
pkg() {  # nombre lógico -> paquete de la distribución
  case "$PM:$1" in
    apt:jdk) apt-cache show openjdk-21-jdk-headless >/dev/null 2>&1 && echo openjdk-21-jdk-headless || echo openjdk-17-jdk-headless ;;
    dnf:jdk|zypper:jdk) echo java-21-openjdk-devel ;;
    pacman:jdk) echo jdk21-openjdk ;;
    apt:sox) echo "sox libsox-fmt-all" ;;
    apt:notify-send) echo libnotify-bin ;;
    dnf:notify-send|pacman:notify-send) echo libnotify ;;
    zypper:notify-send) echo libnotify-tools ;;
    pacman:python3) echo python ;;
    *:*) echo "$1" ;;
  esac
}

echo "════════ Comprobando tu PC ════════"
echo "Sistema: $(. /etc/os-release 2>/dev/null; echo "${PRETTY_NAME:-Linux}") · $(uname -m) · gestor: $PM"
[ "$(uname -m)" = "x86_64" ] || echo "  ⚠ Las herramientas de Android para Linux solo existen para x86_64."
echo

# ---------- Java ----------
echo "Java (JDK ≥ $JDK_MIN)"
version_java() { "$1/bin/java" -version 2>&1 | head -1 | sed -E 's/.*version "([0-9]+)(\.([0-9]+))?.*/\1 \3/' | awk '{print ($1==1)?$2:$1}'; }
JAVA_SEL=""
CANDIDATOS=("${JAVA_HOME:-}")
command -v javac >/dev/null && CANDIDATOS+=("$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")")
command -v java  >/dev/null && CANDIDATOS+=("$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")")
for d in "$HOME/android-studio/jbr" /opt/android-studio/jbr /usr/local/android-studio/jbr /snap/android-studio/current/jbr \
         "$HOME"/.local/share/JetBrains/Toolbox/apps/android-studio*/jbr "$HOME"/.local/share/JetBrains/Toolbox/apps/AndroidStudio/ch-*/*/jbr \
         /usr/lib/jvm/*; do CANDIDATOS+=("$d"); done
for c in "${CANDIDATOS[@]}"; do
  [ -n "$c" ] && [ -x "$c/bin/java" ] && [ -x "$c/bin/javac" ] || continue
  v=$(version_java "$c"); [ -n "$v" ] && [ "$v" -ge "$JDK_MIN" ] 2>/dev/null || continue
  JAVA_SEL="$c"; linea "$OK" "JDK $v" "$c"; break
done
if [ -z "$JAVA_SEL" ]; then linea "$NO" "JDK" "no hay ninguno ≥ $JDK_MIN → se instalará $(pkg jdk)"; FALTA_SISTEMA+=("$(pkg jdk)"); fi

# ---------- Herramientas ----------
echo "Herramientas"
for h in git curl unzip zip python3 espeak-ng sox ffmpeg notify-send; do
  if command -v "$h" >/dev/null; then linea "$OK" "$h" "$(command -v "$h")"
  else linea "$NO" "$h" "falta"; FALTA_SISTEMA+=("$(pkg "$h")"); fi
done

# ---------- Android SDK ----------
echo "Android SDK"
SDK=""
for d in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "$HOME/Android/sdk" "$HOME/android-sdk" "$HOME/Library/Android/sdk" /opt/android-sdk; do
  [ -n "$d" ] && [ -d "$d" ] || continue
  if [ -d "$d/platform-tools" ] || [ -d "$d/platforms" ] || [ -d "$d/cmdline-tools" ]; then
    if [ -w "$d" ]; then SDK="$d"; break; else echo "  (ignoro $d: no tienes permiso de escritura)"; fi
  fi
done
if [ -n "$SDK" ]; then linea "$OK" "SDK" "$SDK"; else SDK="$HOME/Android/Sdk"; linea "$NO" "SDK" "no encontrado → se creará en $SDK"; fi

SM=""
if [ -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then SM="$SDK/cmdline-tools/latest/bin/sdkmanager"
else SM=$(ls -d "$SDK"/cmdline-tools/*/bin/sdkmanager 2>/dev/null | sort -V | tail -1); fi
if [ -n "$SM" ]; then linea "$OK" "cmdline-tools" "$SM"; else linea "$NO" "cmdline-tools" "faltan (sdkmanager)"; NECESITA_CMDTOOLS=1; fi
[ -f "$SDK/licenses/android-sdk-license" ] || NECESITA_LICENCIAS=1

max_dir() { ls -1 "$1" 2>/dev/null | grep -E "$2" | sort -V | tail -1; }
P_INST=$(max_dir "$SDK/platforms" '^android-[0-9]+$' | sed 's/android-//')
BT_INST=$(max_dir "$SDK/build-tools" '^[0-9]+\.[0-9]+\.[0-9]+$')
NDK_INST=$(max_dir "$SDK/ndk" '^[0-9]+\.[0-9]+\.[0-9]+$')
CM_INST=$(max_dir "$SDK/cmake" '^[0-9]+\.[0-9]+\.[0-9]+$')

# Últimas versiones estables disponibles (consulta de solo lectura)
P_ULT=""; BT_ULT=""; NDK_ULT=""
if [ -n "$SM" ] && [ -n "$JAVA_SEL" ]; then
  LISTA=$(JAVA_HOME="$JAVA_SEL" "$SM" --sdk_root="$SDK" --list 2>/dev/null || true)
  ult() { echo "$LISTA" | grep -oE "$1" | tr -d ' ' | sort -uV | tail -1; }
  P_ULT=$(ult 'platforms;android-[0-9]+ ' | sed 's/.*android-//')
  BT_ULT=$(ult 'build-tools;[0-9]+\.[0-9]+\.[0-9]+ ' | sed 's/.*;//')
  NDK_ULT=$(ult 'ndk;[0-9]+\.[0-9]+\.[0-9]+ ' | sed 's/.*;//')
  if [ -z "$P_ULT" ]; then
    linea "$ACT" "cmdline-tools" "sdkmanager no responde (versión antigua o sin red) → se actualizará"; NECESITA_CMDTOOLS=1
  fi
fi

if [ -d "$SDK/platform-tools" ]; then linea "$OK" "platform-tools (adb)" "$("$SDK/platform-tools/adb" version 2>/dev/null | head -1)"
else linea "$NO" "platform-tools (adb)" "falta"; FALTA_SDK+=("platform-tools"); fi

if [ -n "$P_INST" ] && { [ -z "$P_ULT" ] || [ "$P_INST" -ge "$P_ULT" ]; }; then linea "$OK" "Plataforma" "android-$P_INST"
elif [ -n "$P_INST" ]; then linea "$ACT" "Plataforma" "tienes android-$P_INST; la última estable es android-$P_ULT → se añadirá"; FALTA_SDK+=("platforms;android-$P_ULT")
else linea "$NO" "Plataforma" "ninguna → se instalará android-${P_ULT:-última}"; FALTA_SDK+=("PLAT_ULT"); fi

P_OBJ="${P_ULT:-$P_INST}"
if [ -n "$BT_INST" ] && [ "${BT_INST%%.*}" -ge "${P_OBJ:-0}" ]; then linea "$OK" "Build-tools" "$BT_INST"
else linea "$NO" "Build-tools" "${BT_INST:-ninguna} → se instalará ${BT_ULT:-la última}"; FALTA_SDK+=("BT_ULT"); fi

if [ -n "$NDK_INST" ] && [ "${NDK_INST%%.*}" -ge "$NDK_MIN" ]; then linea "$OK" "NDK" "$NDK_INST"
else linea "$NO" "NDK" "${NDK_INST:-ninguno} (se necesita r$NDK_MIN o superior) → se instalará ${NDK_ULT:-el último}"; FALTA_SDK+=("NDK_ULT"); fi

if [ -n "$CM_INST" ] && ver_ge "$CM_INST" "$CMAKE_MIN"; then linea "$OK" "CMake (SDK)" "$CM_INST"
else linea "$NO" "CMake (SDK)" "falta → se instalará $CMAKE_MIN"; FALTA_SDK+=("cmake;$CMAKE_MIN"); fi

# ---------- Gradle ----------
echo "Gradle"
GRADLE_BIN=$(command -v gradle 2>/dev/null || true)
for g in "$HOME/.local/bin/gradle" "$HOME/.sdkman/candidates/gradle/current/bin/gradle" /opt/gradle/bin/gradle; do
  [ -z "$GRADLE_BIN" ] && [ -x "$g" ] && GRADLE_BIN="$g"
done
if [ -n "$GRADLE_BIN" ]; then linea "$OK" "Gradle" "$GRADLE_BIN"
else linea "$NO" "Gradle" "falta (solo para crear el wrapper) → se instalará en ~/.local"; NECESITA_GRADLE=1
     command -v curl >/dev/null || true; fi

# ---------- Permisos USB ----------
echo "Permisos USB del móvil"
REGLAS=$(grep -lsE 'ff420|18d1|android' /etc/udev/rules.d/* /usr/lib/udev/rules.d/* /lib/udev/rules.d/* 2>/dev/null | head -3 | tr '\n' ' ')
ADB_ESTADO=""; [ -x "$SDK/platform-tools/adb" ] && ADB_ESTADO=$("$SDK/platform-tools/adb" devices 2>/dev/null | sed 1d | awk 'NF{print $2}' | head -1)
if [ "$ADB_ESTADO" = "device" ] || [ "$ADB_ESTADO" = "unauthorized" ]; then linea "$OK" "Reglas udev" "el móvil ya se detecta ($ADB_ESTADO)"
elif [ -n "$REGLAS" ] && [ "$ADB_ESTADO" != "no" ]; then linea "$OK" "Reglas udev" "$REGLAS"
else linea "$NO" "Reglas udev" "no hay reglas para Android → se añadirá una"; NECESITA_UDEV=1; fi

# ---------- Claude Code ----------
echo "Claude Code"
CLAUDE_BIN=$(command -v claude 2>/dev/null || true)
for c in "$HOME/.local/bin/claude" "$HOME/.claude/local/claude"; do [ -z "$CLAUDE_BIN" ] && [ -x "$c" ] && CLAUDE_BIN="$c"; done
if [ -n "$CLAUDE_BIN" ]; then linea "$OK" "Claude Code" "$("$CLAUDE_BIN" --version 2>/dev/null | head -1) ($CLAUDE_BIN)"
else linea "$NO" "Claude Code" "falta → se instalará"; NECESITA_CLAUDE=1; fi

# ---------- Disco ----------
echo "Disco libre en tu carpeta personal: $(df -h "$HOME" | awk 'NR==2{print $4}')"
echo

# ---------- Resumen ----------
TOTAL=$(( ${#FALTA_SISTEMA[@]} + ${#FALTA_SDK[@]} + NECESITA_UDEV + NECESITA_CMDTOOLS + NECESITA_GRADLE + NECESITA_CLAUDE ))
escribir_entorno() {
  [ -n "$JAVA_SEL" ] || JAVA_SEL="$(dirname "$(dirname "$(readlink -f "$(command -v javac || command -v java)")")")"
  cat > "$PROYECTO/.entorno" <<E
# Generado por host/instalar_entorno_linux.sh — rutas del entorno de VozClara
export JAVA_HOME="$JAVA_SEL"
export ANDROID_HOME="$SDK"
export ANDROID_SDK_ROOT="$SDK"
export PATH="$SDK/platform-tools:$SDK/cmdline-tools/latest/bin:\$JAVA_HOME/bin:\$HOME/.local/bin:\$PATH"
E
  [ -n "$GRADLE_BIN" ] && [ "$(dirname "$GRADLE_BIN")" != "$HOME/.local/bin" ] && echo "export PATH=\"$(dirname "$GRADLE_BIN"):\$PATH\"" >> "$PROYECTO/.entorno"
  # Versiones para Gradle (compileSdk, ndkVersion, cmake)
  P_F=$(max_dir "$SDK/platforms" '^android-[0-9]+$' | sed 's/android-//')
  {
    echo "# Versiones del SDK que debe usar VozClara (las lee Claude Code)"
    echo "PLATAFORMA=$P_F"
    echo "BUILD_TOOLS=$(max_dir "$SDK/build-tools" '^[0-9]+\.[0-9]+\.[0-9]+$')"
    echo "NDK=$(max_dir "$SDK/ndk" '^[0-9]+\.[0-9]+\.[0-9]+$')"
    echo "CMAKE=$(max_dir "$SDK/cmake" '^[0-9]+\.[0-9]+\.[0-9]+$')"
  } > "$PROYECTO/app-config/versiones_sdk.txt"
}

if [ "$TOTAL" -eq 0 ]; then
  escribir_entorno
  echo "✅ Ya tienes todo lo necesario. No se ha instalado nada."
  echo "   Rutas guardadas en .entorno y versiones en app-config/versiones_sdk.txt"
  exit 0
fi

echo "Falta o hay que actualizar: $TOTAL elemento(s)."
[ ${#FALTA_SISTEMA[@]} -gt 0 ] && echo "  · Paquetes del sistema (pedirá contraseña): ${FALTA_SISTEMA[*]}"
[ "$NECESITA_UDEV" = 1 ] && echo "  · Regla USB para Android (pedirá contraseña)"
[ "$NECESITA_CMDTOOLS" = 1 ] && echo "  · Android cmdline-tools en $SDK"
[ ${#FALTA_SDK[@]} -gt 0 ] && echo "  · Paquetes del Android SDK: $(printf '%s\n' "${FALTA_SDK[@]}" | sed -e 's/^PLAT_ULT$/plataforma (última)/' -e 's/^BT_ULT$/build-tools (última)/' -e 's/^NDK_ULT$/NDK (último)/' | paste -sd, - | sed 's/,/, /g')"
[ "$NECESITA_GRADLE" = 1 ] && echo "  · Gradle en ~/.local"
[ "$NECESITA_CLAUDE" = 1 ] && echo "  · Claude Code"
if [ "$SOLO_COMPROBAR" = 1 ]; then echo "(Modo --comprobar: no se instala nada.)"; exit 0; fi
if [ "$SIN_PREGUNTAR" = 0 ]; then
  read -r -p "¿Instalo solo esto? [S/n] " R; case "${R:-S}" in [nN]*) echo "Cancelado. No se ha cambiado nada."; exit 0 ;; esac
fi
set -e

# ---------- Instalación de lo que falta ----------
if [ ${#FALTA_SISTEMA[@]} -gt 0 ]; then
  echo "▶ Paquetes del sistema: ${FALTA_SISTEMA[*]}"
  # shellcheck disable=SC2086
  case "$PM" in
    apt) sudo apt-get update && sudo apt-get install -y ${FALTA_SISTEMA[*]} ;;
    dnf) sudo dnf install -y ${FALTA_SISTEMA[*]/ffmpeg/} ; printf '%s\n' "${FALTA_SISTEMA[@]}" | grep -qx ffmpeg && (sudo dnf install -y ffmpeg || sudo dnf install -y ffmpeg-free) || true ;;
    pacman) sudo pacman -S --needed --noconfirm ${FALTA_SISTEMA[*]} ;;
    zypper) sudo zypper install -y ${FALTA_SISTEMA[*]} ;;
    *) echo "Instala a mano: ${FALTA_SISTEMA[*]}"; exit 1 ;;
  esac
  if [ -z "$JAVA_SEL" ]; then JAVA_SEL="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"; fi
fi
export JAVA_HOME="$JAVA_SEL"

if [ "$NECESITA_UDEV" = 1 ]; then
  echo "▶ Regla USB para Android"
  echo 'SUBSYSTEM=="usb", ENV{ID_USB_INTERFACES}=="*:ff420?:*", MODE="0666", TAG+="uaccess"' \
    | sudo tee /etc/udev/rules.d/51-android-vozclara.rules >/dev/null
  sudo udevadm control --reload-rules && sudo udevadm trigger || true
fi

if [ "$NECESITA_CMDTOOLS" = 1 ]; then
  echo "▶ Android cmdline-tools"
  mkdir -p "$SDK/cmdline-tools"
  URL="https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip"
  if ! curl -fsSLo /tmp/vc_ct.zip "$URL"; then
    URL=$(curl -fsSL https://developer.android.com/studio | grep -oE 'https://dl.google.com/android/repository/commandlinetools-linux-[0-9]+_latest.zip' | head -1)
    curl -fsSLo /tmp/vc_ct.zip "$URL"
  fi
  rm -rf /tmp/vc_ct && unzip -q /tmp/vc_ct.zip -d /tmp/vc_ct
  rm -rf "$SDK/cmdline-tools/latest"
  mv /tmp/vc_ct/cmdline-tools "$SDK/cmdline-tools/latest" && rm -rf /tmp/vc_ct /tmp/vc_ct.zip
  SM="$SDK/cmdline-tools/latest/bin/sdkmanager"
  LISTA=$("$SM" --sdk_root="$SDK" --list 2>/dev/null)
  ult() { echo "$LISTA" | grep -oE "$1" | tr -d ' ' | sort -uV | tail -1; }
  P_ULT=$(ult 'platforms;android-[0-9]+ ' | sed 's/.*android-//')
  BT_ULT=$(ult 'build-tools;[0-9]+\.[0-9]+\.[0-9]+ ' | sed 's/.*;//')
  NDK_ULT=$(ult 'ndk;[0-9]+\.[0-9]+\.[0-9]+ ' | sed 's/.*;//')
fi

if [ ${#FALTA_SDK[@]} -gt 0 ] || [ "$NECESITA_LICENCIAS" = 1 ]; then
  set +e   # "yes | sdkmanager" termina con SIGPIPE
  yes | "$SM" --sdk_root="$SDK" --licenses >/dev/null 2>&1
  PAQ=()
  for p in "${FALTA_SDK[@]}"; do
    case "$p" in
      PLAT_ULT) PAQ+=("platforms;android-$P_ULT") ;;
      BT_ULT)   PAQ+=("build-tools;$BT_ULT") ;;
      NDK_ULT)  PAQ+=("ndk;$NDK_ULT") ;;
      *)        PAQ+=("$p") ;;
    esac
  done
  if [ ${#PAQ[@]} -gt 0 ]; then
    echo "▶ Android SDK: ${PAQ[*]} (puede tardar)"
    yes | "$SM" --sdk_root="$SDK" --install "${PAQ[@]}" >/dev/null 2>&1 || { echo "❌ Falló sdkmanager"; exit 1; }
  fi
  set -e
fi

if [ "$NECESITA_GRADLE" = 1 ]; then
  echo "▶ Gradle"
  GURL=$(curl -fsSL https://services.gradle.org/versions/current | grep -oE '"downloadUrl" *: *"[^"]+"' | sed -E 's/.*"(https[^"]+)"/\1/')
  curl -fsSLo /tmp/vc_gradle.zip "$GURL"
  mkdir -p "$HOME/.local/share" "$HOME/.local/bin"
  unzip -q -o /tmp/vc_gradle.zip -d "$HOME/.local/share" && rm /tmp/vc_gradle.zip
  GDIR=$(ls -d "$HOME"/.local/share/gradle-* | sort -V | tail -1)
  ln -sf "$GDIR/bin/gradle" "$HOME/.local/bin/gradle"; GRADLE_BIN="$HOME/.local/bin/gradle"
fi

if [ "$NECESITA_CLAUDE" = 1 ]; then
  echo "▶ Claude Code"
  curl -fsSL https://claude.ai/install.sh | bash
fi

escribir_entorno
# Solo se toca .bashrc/.zshrc si ANDROID_HOME no estaba ya definido en tu sistema
if [ -z "${ANDROID_HOME:-}" ]; then
  for RC in "$HOME/.bashrc" "$HOME/.zshrc"; do
    [ -f "$RC" ] || continue
    sed -i '/# >>> VozClara >>>/,/# <<< VozClara <<</d' "$RC"
    printf '# >>> VozClara >>>\n[ -f "%s/.entorno" ] && . "%s/.entorno"\n# <<< VozClara <<<\n' "$PROYECTO" "$PROYECTO" >> "$RC"
    echo "  (añadida una línea a $RC para cargar las rutas)"
  done
fi
echo
echo "✅ Instalado lo que faltaba. Rutas en .entorno y versiones en app-config/versiones_sdk.txt"
echo "   Abre una terminal nueva antes de seguir."
