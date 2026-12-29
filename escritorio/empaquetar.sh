#!/usr/bin/env bash
# Genera entregas/VozClara-<versión>-x86_64.AppImage: la app de Compose (con su propio Java) dentro de un AppImage.
# Uso: escritorio/empaquetar.sh   (desde la raíz del proyecto o desde escritorio/)
set -euo pipefail
RAIZ="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$RAIZ"
[ -f .entorno ] && source .entorno
VERSION="$(grep -E '^VERSION=' app-config/app.properties | cut -d= -f2)"
DIST="escritorio/build/compose/binaries/main/app/VozClara"
APPDIR="escritorio/build/appimage/VozClara.AppDir"
# appimagetool fijado a una versión, con su SHA-256 (el publicado por GitHub para ese archivo).
VERSION_AIT="1.9.1"
SHA_AIT="ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0"
HERR="escritorio/build/herramientas/appimagetool-${VERSION_AIT}"
SALIDA="entregas/VozClara-${VERSION}-x86_64.AppImage"

echo "▶ Compilando la app de escritorio…"
./gradlew -q :escritorio:createDistributable

echo "▶ Preparando el AppDir…"
if [ -d "$APPDIR" ]; then rm -r -- "$APPDIR"; fi
mkdir -p "$APPDIR/usr/share/applications" "$APPDIR/usr/share/icons/hicolor/256x256/apps"
cp -a "$DIST" "$APPDIR/vozclara"
# Las bibliotecas nativas de otras plataformas (Windows, macOS, Linux ARM) que traen dentro los jar de LiteRT-LM y Vosk
# no sirven en este AppImage (solo x86_64): se quitan de la copia (≈190 MB menos). La app solo carga las de linux-x86-64.
for jar in "$APPDIR"/vozclara/lib/app/litertlm-jvm-*.jar "$APPDIR"/vozclara/lib/app/vosk-*.jar; do
  [ -f "$jar" ] || continue
  zip -q -d "$jar" 'com/google/ai/edge/litertlm/jni/linux-aarch64/*' 'com/google/ai/edge/litertlm/jni/darwin-*' \
    'com/google/ai/edge/litertlm/jni/windows-*' 'win32-*' 'darwin/*' >/dev/null 2>&1 || true
done
cp escritorio/empaquetado/vozclara.desktop "$APPDIR/vozclara.desktop"
cp escritorio/empaquetado/vozclara.desktop "$APPDIR/usr/share/applications/vozclara.desktop"
cp escritorio/empaquetado/vozclara.png "$APPDIR/vozclara.png"
cp escritorio/empaquetado/vozclara.png "$APPDIR/usr/share/icons/hicolor/256x256/apps/vozclara.png"
ln -s vozclara.png "$APPDIR/.DirIcon"
cat > "$APPDIR/AppRun" <<'RUN'
#!/bin/sh
# Lanzador del AppImage: la app de Compose con su Java incluido.
AQUI="$(dirname "$(readlink -f "$0")")"
exec "$AQUI/vozclara/bin/VozClara" "$@"
RUN
chmod +x "$APPDIR/AppRun"

# appimagetool (descargado una vez, en su propia carpeta; se ejecuta sin montar FUSE). Si el hash no coincide, no se usa.
if [ ! -f "$HERR/appimagetool-x86_64.AppImage" ]; then
  echo "▶ Descargando appimagetool ${VERSION_AIT}…"
  mkdir -p "$HERR"
  curl -sSfL -o "$HERR/appimagetool-x86_64.AppImage" \
    "https://github.com/AppImage/appimagetool/releases/download/${VERSION_AIT}/appimagetool-x86_64.AppImage"
fi
if ! echo "${SHA_AIT}  $HERR/appimagetool-x86_64.AppImage" | sha256sum -c --quiet -; then
  echo "❌ appimagetool no coincide con su SHA-256: se borra y no se usa." >&2
  rm -f -- "$HERR/appimagetool-x86_64.AppImage"
  exit 1
fi
chmod +x "$HERR/appimagetool-x86_64.AppImage"

echo "▶ Creando el AppImage…"
mkdir -p entregas
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$HERR/appimagetool-x86_64.AppImage" --no-appstream "$APPDIR" "$SALIDA" >/dev/null
echo "✅ $SALIDA ($(du -h "$SALIDA" | cut -f1))"
