#!/usr/bin/env python3
"""Estudio de modelos de hablantes en el PC (corrección 14).

Imita la tubería de la app (MotorHablantesLocal): segmentación (pyannote 3.0 o Reverb v1, vía el diarizador de
sherpa-onnx con agrupamiento muy fino), huellas de voz en ventanas de como mucho 8 s y agrupamiento propio por enlace
medio con distancia coseno. Mide el DER (sin collar, con solapes) frente a un RTTM, el número de hablantes con
umbral y el tiempo. Uso:

  python -I hablantes_pc.py <carpeta_datos> <carpeta_modelos> <segundos> <salida.tsv>

En <carpeta_datos>: pares NOMBRE.wav (16 kHz o más, mono) + NOMBRE.rttm.
"""
import itertools
import os
import sys
import time

import numpy as np
import sherpa_onnx
import soundfile as sf

MARCO = 0.01


def leer_audio(ruta, segundos):
    x, fs = sf.read(ruta, dtype="float32", always_2d=True)
    x = x.mean(axis=1)
    if fs != 16000:
        n = int(len(x) * 16000 / fs)
        x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
    return x[: int(segundos * 16000)] if segundos > 0 else x


def leer_rttm(ruta, hasta):
    turnos = []
    for l in open(ruta):
        p = l.split()
        if len(p) < 8 or p[0] != "SPEAKER":
            continue
        a, d = float(p[3]), float(p[4])
        if a < hasta:
            turnos.append((a, min(a + d, hasta), p[7]))
    return turnos


def matriz(turnos, n, etiquetas):
    m = np.zeros((n, len(etiquetas)), dtype=bool)
    idx = {e: i for i, e in enumerate(etiquetas)}
    for a, b, e in turnos:
        m[int(a / MARCO): int(b / MARCO), idx[e]] = True
    return m


def der(ref, hip, dur):
    n = int(dur / MARCO)
    er = sorted({t[2] for t in ref})
    eh = sorted({t[2] for t in hip})
    R = matriz(ref, n, er)
    H = matriz(hip, n, eh)
    nr, nh = R.sum(1), H.sum(1)
    total = nr.sum()
    # Emparejamiento óptimo (Hungarian por fuerza bruta: pocas etiquetas) que maximiza los marcos coincidentes.
    coinc = R.T.astype(np.int64) @ H.astype(np.int64)
    mejor = 0
    k = len(eh)
    if k and len(er):
        if len(er) <= 7 and k <= 7:
            for perm in itertools.permutations(range(k), min(k, len(er))):
                s = sum(coinc[i, j] for i, j in enumerate(perm)) if len(er) <= k else 0
                mejor = max(mejor, s)
            if len(er) > k:
                for perm in itertools.permutations(range(len(er)), k):
                    mejor = max(mejor, sum(coinc[i, j] for j, i in enumerate(perm)))
        else:
            c = coinc.copy()
            while c.size and c.max() > 0:
                i, j = np.unravel_index(np.argmax(c), c.shape)
                mejor += c[i, j]
                c[i, :] = 0
                c[:, j] = 0
    fallo = np.maximum(nr - nh, 0).sum()
    falsa = np.maximum(nh - nr, 0).sum()
    confusion = np.minimum(nr, nh).sum() - mejor
    return (fallo + falsa + confusion) / max(total, 1)


def uniones(v):
    """Enlace medio (como Agrupador.kt) con numpy: la lista de uniones (a, b, distancia) en orden."""
    n = len(v)
    D = (1.0 - v @ v.T).astype(np.float64)
    np.fill_diagonal(D, np.inf)
    tam = np.ones(n)
    lista = []
    for _ in range(n - 1):
        i = int(np.argmin(D))
        a, b = divmod(i, n)
        d = D[a, b]
        if not np.isfinite(d):
            break
        lista.append((a, b, d))
        nueva = (D[a] * tam[a] + D[b] * tam[b]) / (tam[a] + tam[b])
        D[a, :] = nueva
        D[:, a] = nueva
        D[a, a] = np.inf
        D[b, :] = np.inf
        D[:, b] = np.inf
        tam[a] += tam[b]
    return lista


def cortar(n, lista, umbral=None, k=None):
    padre = list(range(n))

    def raiz(x):
        while padre[x] != x:
            padre[x] = padre[padre[x]]
            x = padre[x]
        return x
    grupos = n
    for a, b, d in lista:
        if k is None and d > umbral:
            break
        if k is not None and grupos <= k:
            break
        padre[raiz(b)] = raiz(a)
        grupos -= 1
    r = [raiz(i) for i in range(n)]
    m = {}
    return np.array([m.setdefault(x, len(m)) for x in r])


def segmentar(seg_modelo, emb_modelo, x):
    cfg = sherpa_onnx.OfflineSpeakerDiarizationConfig(
        segmentation=sherpa_onnx.OfflineSpeakerSegmentationModelConfig(
            pyannote=sherpa_onnx.OfflineSpeakerSegmentationPyannoteModelConfig(model=seg_modelo), num_threads=4),
        embedding=sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb_modelo, num_threads=4),
        clustering=sherpa_onnx.FastClusteringConfig(num_clusters=-1, threshold=0.2),
        min_duration_on=0.3, min_duration_off=0.5)
    d = sherpa_onnx.OfflineSpeakerDiarization(cfg)
    t = time.time()
    tramos = []
    bloque = 300 * 16000
    for i in range(0, len(x), bloque):
        r = d.process(x[i:i + bloque]).sort_by_start_time()
        tramos += [(s.start + i / 16000, s.end + i / 16000) for s in r]
    return sorted(tramos), time.time() - t


def huellas(emb_modelo, x, tramos, ventana=8.0):
    ex = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb_modelo, num_threads=4))
    t = time.time()
    vent, vec = [], []
    for a, b in tramos:
        partes = max(1, int(np.ceil((b - a) / ventana)))
        for k in range(partes):
            wa, wb = a + (b - a) * k / partes, a + (b - a) * (k + 1) / partes
            if wb - wa < 0.4:
                continue
            s = ex.create_stream()
            s.accept_waveform(16000, x[int(wa * 16000): int(wb * 16000)])
            s.input_finished()
            if not ex.is_ready(s):
                continue
            e = np.array(ex.compute(s), dtype=np.float32)
            vent.append((wa, wb))
            vec.append(e / (np.linalg.norm(e) + 1e-9))
    return vent, np.array(vec), time.time() - t


def main():
    datos, modelos, segundos, salida = sys.argv[1], sys.argv[2], float(sys.argv[3]), sys.argv[4]
    segs = {"pyannote3": os.path.join(modelos, "pyannote3.onnx"), "reverb1": os.path.join(modelos, "reverb1.onnx")}
    embs = sorted(f for f in os.listdir(modelos) if f.endswith(".onnx") and f not in ("pyannote3.onnx", "reverb1.onnx"))
    umbrales = [round(u, 2) for u in np.arange(0.15, 0.80, 0.05)]
    audios = sorted(f[:-4] for f in os.listdir(datos) if f.endswith(".wav") and os.path.exists(os.path.join(datos, f[:-4] + ".rttm")))
    with open(salida, "w") as out:
        out.write("audio\tsegmentacion\thuella\treales\tder_fijo\t" + "\t".join(f"der@{u}\tn@{u}" for u in umbrales) + "\tseg_s\thuellas_s\taudio_s\n")
        for nombre in audios:
            x = leer_audio(os.path.join(datos, nombre + ".wav"), segundos)
            dur = len(x) / 16000
            ref = leer_rttm(os.path.join(datos, nombre + ".rttm"), dur)
            reales = len({t[2] for t in ref})
            for sn, sp in segs.items():
                # La segmentación se hace una vez (con CAM++ en el diarizador, umbral muy fino): los tramos apenas
                # dependen de la huella interna y así cada huella se mide sobre los mismos tramos.
                tramos, ts = segmentar(sp, os.path.join(modelos, "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"), x)
                for em in embs:
                    ep = os.path.join(modelos, em)
                    try:
                        vent, vec, th = huellas(ep, x, tramos)
                    except Exception as e:  # noqa: BLE001
                        print(nombre, sn, em, "fallo", e, flush=True)
                        continue
                    fila = [nombre, sn, em, str(reales)]
                    lista = uniones(vec)
                    e = cortar(len(vec), lista, k=reales)
                    fila.append("%.3f" % der(ref, [(a, b, str(g)) for (a, b), g in zip(vent, e)], dur))
                    for u in umbrales:
                        e = cortar(len(vec), lista, umbral=u)
                        fila += ["%.3f" % der(ref, [(a, b, str(g)) for (a, b), g in zip(vent, e)], dur), str(len(set(e)))]
                    fila += ["%.1f" % ts, "%.1f" % th, "%.0f" % dur]
                    out.write("\t".join(fila) + "\n")
                    out.flush()
                    print("\t".join(fila[:5]), "seg %.1fs huellas %.1fs" % (ts, th), flush=True)


if __name__ == "__main__":
    main()
