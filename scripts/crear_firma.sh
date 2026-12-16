#!/usr/bin/env bash
# Crea (una sola vez) el almacén de claves de la versión release en firma/ (fuera de git).
# Si ya existe no hace nada: perder esta clave impide publicar actualizaciones de la app.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .entorno ] && . ./.entorno
DIR=firma; KS="$DIR/vozclara-release.keystore"; PROPS="$DIR/firma.properties"
if [ -f "$KS" ] && [ -f "$PROPS" ]; then echo "✅ Firma ya creada: $KS"; exit 0; fi
mkdir -p "$DIR"; chmod 700 "$DIR"
CLAVE=$(python3 -c 'import secrets,string; a=string.ascii_letters+string.digits; print("".join(secrets.choice(a) for _ in range(32)))')
ALIAS=vozclara
keytool -genkeypair -v -keystore "$KS" -storetype PKCS12 -alias "$ALIAS" \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$CLAVE" -keypass "$CLAVE" \
  -dname "CN=VozClara, OU=VozClara, O=VozClara, C=ES" >/dev/null 2>&1
umask 077
cat > "$PROPS" <<P
storeFile=vozclara-release.keystore
storePassword=$CLAVE
keyAlias=$ALIAS
keyPassword=$CLAVE
P
HUELLA=$(keytool -list -v -keystore "$KS" -storepass "$CLAVE" -alias "$ALIAS" 2>/dev/null | grep -m1 'SHA256:' | sed 's/^[[:space:]]*//')
cat > "$DIR/LEEME.txt" <<L
FIRMA DE LA VERSIÓN RELEASE DE VOZCLARA
=======================================
Creada el $(date '+%Y-%m-%d %H:%M') por scripts/crear_firma.sh.

Almacén:     firma/vozclara-release.keystore (PKCS12, RSA 4096, válido 10000 días)
Alias:       $ALIAS
Contraseña:  $CLAVE   (la misma para el almacén y para la clave)
Huella:      $HUELLA

IMPORTANTE
- Guarda una copia de esta carpeta en un lugar seguro (p. ej. un USB o un gestor de contraseñas).
- Si pierdes el almacén o la contraseña, NO podrás instalar actualizaciones encima de la app:
  habría que desinstalarla (perdiendo sus datos) e instalar una nueva.
- No la subas a ningún repositorio (firma/ está en .gitignore).
L
chmod 600 "$KS" "$PROPS" "$DIR/LEEME.txt"
echo "✅ Firma creada: $KS (contraseña en $DIR/LEEME.txt)"
