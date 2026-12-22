#!/usr/bin/env bash
# Corrección 11: AAR recortada de Moonshine Voice (MIT) para el texto en vivo con Moonshine en streaming.
# - Descarga ai.moonshine:moonshine-voice:0.1.6 de Maven Central y comprueba su SHA-256.
# - Deja solo arm64-v8a y las clases que usa el código nativo (JNI y sus clases de datos): sin actividades, permisos ni
#   dependencias de appcompat/material.
# - Su ONNX Runtime (1.23.2, símbolos VERS_1.23.2) no puede compartirse con el de sherpa-onnx (1.28.2): se renombra a
#   libmoonort1232.so (mismo largo de nombre) y se corrigen las referencias en las tres librerías, así conviven los dos.
# No va en git (como sherpa-onnx). La usan app/build.gradle.kts y scripts/compilar.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION=0.1.6
SHA=65282ac1a1381ee99ecf1190f9059c9ef41684e8afb3fea90db8ca150865b52d
DESTINO="app/libs/moonshine-voice-${VERSION}-vozclara.aar"
[[ -f "$DESTINO" ]] && exit 0
TRABAJO="build/moonshine_aar"
ORIGEN="$TRABAJO/moonshine-voice-${VERSION}.aar"
mkdir -p "$TRABAJO" app/libs
if ! { [[ -f "$ORIGEN" ]] && echo "$SHA  $ORIGEN" | sha256sum -c --quiet - 2>/dev/null; }; then
  curl -fL --retry 3 -o "$ORIGEN.parcial" "https://repo1.maven.org/maven2/ai/moonshine/moonshine-voice/${VERSION}/moonshine-voice-${VERSION}.aar"
  echo "$SHA  $ORIGEN.parcial" | sha256sum -c --quiet -
  mv "$ORIGEN.parcial" "$ORIGEN"
fi
python3 -I - "$ORIGEN" "$DESTINO.parcial" <<'PY'
import sys, zipfile, io
origen, destino = sys.argv[1], sys.argv[2]
CLASES = {'JNI', 'Transcript', 'TranscriptLine', 'TranscriberOption', 'SpeakerSpan', 'SpeechClip', 'TtsChunk',
          'TtsSynthesisResult', 'WordTiming'}
VIEJO, NUEVO = b'libonnxruntime.so\x00', b'libmoonort1232.so\x00'
assert len(VIEJO) == len(NUEVO)
z = zipfile.ZipFile(origen)
jar = zipfile.ZipFile(io.BytesIO(z.read('classes.jar')))
nuevo_jar = io.BytesIO()
with zipfile.ZipFile(nuevo_jar, 'w', zipfile.ZIP_DEFLATED) as j:
    for n in jar.namelist():
        base = n.rsplit('/', 1)[-1].removesuffix('.class').split('$')[0]
        if n.startswith('ai/moonshine/voice/') and n.endswith('.class') and base in CLASES:
            j.writestr(n, jar.read(n))
MANIFIESTO = '<?xml version="1.0" encoding="utf-8"?>\n<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="ai.moonshine.voice">\n    <uses-sdk android:minSdkVersion="26" />\n</manifest>\n'
REGLAS = '-keep class ai.moonshine.voice.JNI { *; }\n-keep class ai.moonshine.voice.Transcript { *; }\n-keep class ai.moonshine.voice.TranscriptLine { *; }\n-keep class ai.moonshine.voice.TranscriberOption { *; }\n-keep class ai.moonshine.voice.SpeakerSpan { *; }\n-keep class ai.moonshine.voice.SpeechClip { *; }\n-keep class ai.moonshine.voice.TtsChunk { *; }\n-keep class ai.moonshine.voice.TtsSynthesisResult { *; }\n-keep class ai.moonshine.voice.WordTiming { *; }\n'
with zipfile.ZipFile(destino, 'w', zipfile.ZIP_DEFLATED) as out:
    out.writestr('AndroidManifest.xml', MANIFIESTO)
    out.writestr('classes.jar', nuevo_jar.getvalue())
    out.writestr('proguard.txt', REGLAS)
    out.writestr('R.txt', '')
    for nombre, salida in (('libmoonshine.so', 'libmoonshine.so'), ('libmoonshine-jni.so', 'libmoonshine-jni.so'), ('libonnxruntime.so', 'libmoonort1232.so')):
        b = z.read('jni/arm64-v8a/' + nombre)
        n = b.count(VIEJO)
        assert n >= 1, nombre
        out.writestr('jni/arm64-v8a/' + salida, b.replace(VIEJO, NUEVO))
        print(f'{nombre} → {salida}: {n} referencia(s) cambiadas')
PY
mv "$DESTINO.parcial" "$DESTINO"
echo "Moonshine ${VERSION} preparado en $DESTINO"
