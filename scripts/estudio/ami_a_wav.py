#!/usr/bin/env python3
"""Extrae reuniones del parquet de diarizers-community/ami (CC-BY 4.0) a WAV 16 kHz + RTTM. Uso:
python -I ami_a_wav.py <parquet> <carpeta_salida> <max_reuniones>"""
import io
import os
import sys

import numpy as np
import pyarrow.parquet as pq
import soundfile as sf

parquet, salida, maximo = sys.argv[1], sys.argv[2], int(sys.argv[3])
os.makedirs(salida, exist_ok=True)
t = pq.read_table(parquet)
print(t.schema)
n = 0
for fila in t.to_pylist():
    if n >= maximo:
        break
    audio = fila["audio"]
    x, fs = sf.read(io.BytesIO(audio["bytes"]), dtype="float32", always_2d=True)
    x = x.mean(axis=1)
    nombre = os.path.splitext(os.path.basename(audio.get("path") or f"reunion{n}"))[0]
    sf.write(os.path.join(salida, nombre + ".wav"), x, fs, subtype="PCM_16")
    with open(os.path.join(salida, nombre + ".rttm"), "w") as f:
        for a, b, s in zip(fila["timestamps_start"], fila["timestamps_end"], fila["speakers"]):
            f.write(f"SPEAKER {nombre} 1 {a:.3f} {b - a:.3f} <NA> <NA> {s} <NA> <NA>\n")
    print(nombre, fs, len(x) / fs, "s", len(set(fila["speakers"])), "hablantes", flush=True)
    n += 1
