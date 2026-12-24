#!/usr/bin/env python3
"""Estudio de modelos de resumen en el PC (corrección 14) con LiteRT-LM de Python (CPU, 4 hilos).

Para cada .litertlm: carga (prueba contexto 16k, 8k y, si falla, 4k), resume una transcripción de reunión con las
instrucciones de la app (tipo «Ideas», unas 250 palabras) y mide carga, lectura, escritura y el texto. Uso:
  python -I resumen_pc.py <transcripcion.txt> <salida.md> <modelo.litertlm> [más modelos…]
"""
import os
import re
import tempfile
import sys
import time

import litert_lm as lm

SISTEMA = ("Eres un asistente que resume transcripciones de audio en español. Sé fiel al contenido: no inventes datos. "
           "Si algo no está claro en la transcripción, dilo. Devuelve Markdown limpio.")
INSTRUCCIONES = ("Usa dos secciones: «## Ideas principales» (viñetas) y «## Conclusiones» (viñetas). "
                 "Añade una sección «## Tareas y responsables» (quién hace qué y para cuándo, si se dice). "
                 "Extensión: como máximo unas 250 palabras en total.")


def main():
    trans = open(sys.argv[1], encoding="utf-8").read()
    salida = open(sys.argv[2], "a", encoding="utf-8")
    cache = os.path.join(tempfile.gettempdir(), "litertlm_cache")
    os.makedirs(cache, exist_ok=True)
    for ruta in sys.argv[3:]:
        nombre = ruta.rsplit("/", 1)[-1]
        sistema = SISTEMA + (" /no_think" if "Qwen3-1.7B" in nombre or "Qwen3-0.6B" in nombre else "")
        motor = None
        for ctx in (16384, 8192, 4096):
            t0 = time.time()
            try:
                motor = lm.Engine(ruta, backend=lm.interfaces.CPU(thread_count=4), max_num_tokens=ctx, cache_dir=cache)
                motor.__enter__() if hasattr(motor, "__enter__") else None
                carga = time.time() - t0
                break
            except Exception as e:  # noqa: BLE001
                print(nombre, "no carga con", ctx, e, flush=True)
                motor = None
        if motor is None:
            salida.write(f"\n## {nombre}\nNo carga.\n")
            continue
        try:
            # Corrección 15: Granite 4.2 razona antes de responder si no se apaga en la plantilla (enable_thinking).
            extra = {"enable_thinking": False} if "granite" in nombre.lower() else None
            conv = motor.create_conversation(system_message=sistema, max_output_tokens=900, extra_context=extra)
            usuario = INSTRUCCIONES + "\n\nTRANSCRIPCIÓN:\n" + trans
            t1 = time.time()
            primero = None
            partes = []
            for trozo in conv.send_message_stream(usuario):
                if primero is None:
                    primero = time.time()
                c = trozo.get("content") if isinstance(trozo, dict) else getattr(trozo, "content", None)
                if isinstance(c, list):
                    partes += [x.get("text", "") for x in c if isinstance(x, dict)]
                elif isinstance(c, str):
                    partes.append(c)
                else:
                    partes.append(str(trozo))
            fin = time.time()
            texto = re.sub(r"(?s)<think>.*?</think>", "", "".join(partes)).strip()
            fichas = len(texto) / 3.5
            linea = (f"ctx {ctx} · carga {carga:.1f} s · lectura {((primero or fin) - t1):.1f} s · escritura ≈{fichas / max(fin - (primero or fin), 1e-3):.1f} fichas/s"
                     f" · {len(texto.split())} palabras")
            print(nombre, linea, flush=True)
            salida.write(f"\n## {nombre}\n{linea}\n\n{texto}\n")
            salida.flush()
        except Exception as e:  # noqa: BLE001
            print(nombre, "fallo", e, flush=True)
            salida.write(f"\n## {nombre}\nFallo: {e}\n")
        finally:
            try:
                motor.__exit__(None, None, None)
            except Exception:  # noqa: BLE001
                pass


if __name__ == "__main__":
    main()
