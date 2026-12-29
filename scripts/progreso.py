#!/usr/bin/env python3
"""Cronómetro y avisos de VozClara.

Claude Code lo llama al empezar cada paso para anunciar el tiempo restante de la fase,
y en las pausas (conectar / desconectar el móvil, fin de fase). Aprende del ritmo real:
las estimaciones se multiplican por un factor calculado con las fases ya terminadas.

Uso:
  progreso.py iniciar NN                      Anuncia la fase: pasos, duraciones y hora estimada de fin
  progreso.py desglosar "nombre:min" ...      Divide la implementación (paso 2) en subpasos 2.1, 2.2…
  progreso.py correccion NN "nombre:min" ...  Abre un ciclo de correcciones de la fase NN
  progreso.py paso ID                         Empieza el paso ID (1, 2.3, 4…) y anuncia el tiempo restante
  progreso.py movil [MIN_PRUEBAS]             Pausa: avisa de que está listo para instalar y cuánto durará con el móvil
  progreso.py desconectar                     Avisa de que ya se puede desconectar el móvil
  progreso.py fin                             Cierra la fase, guarda tiempos reales y anuncia la siguiente
  progreso.py estado                          Muestra en qué paso está y cuánto queda
  progreso.py reanudar                        Tras una espera por límite de uso: informa de la espera y del tiempo restante

Esperas por límite de uso: un hook de Claude Code anota en docs/tiempos/latidos.log cada inicio ("pre") y fin
("post") de herramienta. Si entre el último "post" y la llamada actual pasaron más de 15 minutos con un paso en
curso, Claude Code estuvo esperando a que se renovara el límite: ese tiempo no cuenta como trabajo del paso.
"""
import json, os, re, subprocess, sys, time
from datetime import datetime, timedelta

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EST = os.path.join(RAIZ, "docs", "TIEMPOS_ESTIMADOS.tsv")
DIR = os.path.join(RAIZ, "docs", "tiempos")
ACTUAL = os.path.join(DIR, "actual.json")
HIST = os.path.join(DIR, "historial.tsv")
REG = os.path.join(RAIZ, "docs", "REGISTRO_COMPILACIONES.md")
LIMITE = 40  # el usuario levantó el límite de 20 a 30 el 2026-12-17 y a 40 el 2026-12-23
LATIDOS = os.path.join(DIR, "latidos.log")
UMBRAL_ESPERA = 15 * 60

def dur(m):
    m = max(1, int(round(m)))
    return f"{m // 60} h {m % 60:02d} min" if m >= 60 else f"{m} min"

def hora(m):
    return (datetime.now() + timedelta(minutes=m)).strftime("%H:%M")

def avisar(titulo, texto):
    s = os.path.join(RAIZ, "scripts", "avisar.sh")
    if os.path.exists(s):
        subprocess.run(["bash", s, titulo, texto], check=False)

def estimaciones():
    d = {}
    for l in open(EST, encoding="utf-8"):
        if l.startswith("#") or not l.strip():
            continue
        fase, pid, nombre, mins, tipo = l.rstrip("\n").split("\t")
        d.setdefault(fase, {"titulo": "", "pasos": []})
        if tipo == "titulo":
            d[fase]["titulo"] = nombre
        else:
            d[fase]["pasos"].append({"id": pid, "nombre": nombre, "est": float(mins), "tipo": tipo})
    return d

def historial():
    filas = []
    if os.path.exists(HIST):
        for l in open(HIST, encoding="utf-8"):
            if l.startswith("#") or not l.strip():
                continue
            p = l.rstrip("\n").split("\t")
            filas.append({"fase": p[0], "ciclo": p[1], "id": p[2], "nombre": p[3], "tipo": p[4],
                          "est": float(p[5]), "real": float(p[6])})
    return filas

def factores():
    f = {}
    for tipo in ("dev", "movil"):
        filas = [h for h in historial() if (h["tipo"] in ("dev", "revision") if tipo == "dev" else h["tipo"] == "movil")]
        e = sum(h["est"] for h in filas); r = sum(h["real"] for h in filas)
        f[tipo] = min(3.0, max(0.4, r / e)) if e >= 30 else 1.0
    return f

def ajustado(p, f):
    return p["est"] * (f["movil"] if p["tipo"] == "movil" else f["dev"])

def cargar():
    if not os.path.exists(ACTUAL):
        sys.exit("No hay ninguna fase en curso. Usa: progreso.py iniciar NN")
    return json.load(open(ACTUAL, encoding="utf-8"))

def guardar(a):
    os.makedirs(DIR, exist_ok=True)
    json.dump(a, open(ACTUAL, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

def contador():
    try:
        return int(re.search(r"^CONTADOR=(\d+)", open(REG, encoding="utf-8").read(), re.M).group(1))
    except Exception:
        return 0

def es_escritorio(fase):
    return fase.upper().startswith("E")

def siguiente(fase):
    if es_escritorio(fase):
        return "E" + str(int(fase[1:]) + 1)
    return str(int(fase) + 1).zfill(2)

def clave(pid):
    return [int(x) for x in pid.split(".")]

def principal(pid):
    return pid.split(".")[0]

def restantes(a, desde_idx, f, transcurrido=0.0):
    pend = a["pasos"][desde_idx:]
    if pend and transcurrido:
        # lo ya trabajado en el paso actual solo descuenta hasta su propia estimación (mínimo 1 min restante)
        transcurrido = min(transcurrido, max(0.0, ajustado(pend[0], f) - 1))
    dev = sum(ajustado(p, f) for p in pend if p["tipo"] == "dev") - transcurrido
    mov = sum(ajustado(p, f) for p in pend if p["tipo"] == "movil")
    rev = sum(ajustado(p, f) for p in pend if p["tipo"] == "revision")
    return max(dev, 0), mov, rev

def tabla(a, f):
    print("Pasos:")
    pausa_puesta = desconectar_puesto = False
    for p in a["pasos"]:
        if p["tipo"] == "movil" and not pausa_puesta:
            print("   ── PAUSA: te avisaré para que conectes el móvil ──"); pausa_puesta = True
        if p["tipo"] == "revision" and pausa_puesta and not desconectar_puesto:
            print("   ── Podrás desconectar el móvil ──"); desconectar_puesto = True
        etiqueta = ("    " if "." in p["id"] else "  ") + p["id"]
        extra = " (móvil)" if p["tipo"] == "movil" else ""
        print(f"{etiqueta:<9}{(p['nombre'] + extra + ' '):.<56} {dur(ajustado(p, f))}")

def anunciar_inicio(a):
    f = factores()
    dev, mov, rev = restantes(a, 0, f)
    tipo = "CORRECCIONES DE LA FASE" if a["ciclo"] != "fase" else "FASE"
    print(f"\n════════ {tipo} {a['fase']} · {a['titulo']} ════════")
    movil = f"  +  ≈{dur(mov)} con el móvil conectado" if mov > 0 else ""
    print(f"Duración estimada: ≈{dur(dev)} de desarrollo{movil}  +  ≈{dur(rev)} de revisión")
    if f["dev"] != 1.0 or f["movil"] != 1.0:
        print(f"(Estimaciones ajustadas a tu ritmo real: desarrollo ×{f['dev']:.2f}, móvil ×{f['movil']:.2f})")
    tabla(a, f)
    if mov > 0:
        print(f"Hora estimada en la que te pediré conectar el móvil: ≈{hora(dev)}")
    else:
        print(f"Hora estimada de fin: ≈{hora(dev + rev)}")
    if es_escritorio(a["fase"]):
        print("Fase de escritorio (Linux): se prueba en este PC y no usa compilaciones del móvil.")
    else:
        print(f"Compilaciones usadas: {contador()}/{LIMITE} · este ciclo usará 1")
    print("(Las duraciones son estimaciones y se recalculan al empezar cada paso.)\n")

def cmd_iniciar(fase):
    fase = fase.zfill(2)
    e = estimaciones()
    if fase not in e:
        sys.exit(f"Fase {fase} desconocida")
    a = {"fase": fase, "ciclo": "fase", "titulo": e[fase]["titulo"], "creado": time.time(),
         "pasos": [dict(p, inicio=None, fin=None) for p in e[fase]["pasos"]]}
    guardar(a); anunciar_inicio(a)

def parse_subpasos(args):
    out = []
    for s in args:
        if ":" not in s:
            sys.exit(f"Formato 'nombre:minutos' incorrecto: {s}")
        n, m = s.rsplit(":", 1)
        out.append((n.strip(), float(m)))
    return out

def cmd_desglosar(args):
    a = cargar(); subs = parse_subpasos(args)
    nuevos = []
    for p in a["pasos"]:
        if p["id"] == "2":
            for i, (n, m) in enumerate(subs, 1):
                nuevos.append({"id": f"2.{i}", "nombre": n, "est": m, "tipo": "dev", "inicio": None, "fin": None})
        else:
            nuevos.append(p)
    a["pasos"] = nuevos; guardar(a)
    print("Implementación desglosada:")
    anunciar_inicio(a)

def cmd_correccion(fase, args):
    fase = fase.zfill(2); e = estimaciones(); subs = parse_subpasos(args)
    n_ciclo = 1 + len({h["ciclo"] for h in historial() if h["fase"] == fase and h["ciclo"] != "fase"})
    pasos = [{"id": "1", "nombre": "Análisis de las correcciones", "est": 5, "tipo": "dev"}]
    pasos += [{"id": f"2.{i}", "nombre": n, "est": m, "tipo": "dev"} for i, (n, m) in enumerate(subs, 1)]
    pasos += [{"id": "3", "nombre": "Verificación interna (compilar, tests, lint)", "est": 10, "tipo": "dev"},
              {"id": "4", "nombre": "Compilación del APK", "est": 5, "tipo": "dev"},
              {"id": "5", "nombre": "Instalación y prueba de humo", "est": 3, "tipo": "movil"},
              {"id": "6", "nombre": "Comprobación de las correcciones en el móvil", "est": 4, "tipo": "movil"},
              {"id": "7", "nombre": "Revisión e informe", "est": 5, "tipo": "revision"}]
    a = {"fase": fase, "ciclo": f"correccion{n_ciclo}", "titulo": e.get(fase, {}).get("titulo", ""), "creado": time.time(),
         "pasos": [dict(p, inicio=None, fin=None) for p in pasos]}
    guardar(a); anunciar_inicio(a)

def detectar_espera(a, anunciar=True):
    """Devuelve segundos de espera detectados (y los suma al paso abierto)."""
    if not os.path.exists(LATIDOS):
        return 0
    try:
        ev = [l.split() for l in open(LATIDOS, encoding="utf-8").read().splitlines() if l.strip()]
        ev = [(t, float(x)) for t, x in ev if t in ("pre", "post")]
    except Exception:
        return 0
    if len(ev) > 400:
        open(LATIDOS, "w", encoding="utf-8").write("".join(f"{t} {x:.0f}\n" for t, x in ev[-100:]))
    pres = [i for i, (t, _) in enumerate(ev) if t == "pre"]
    if not pres:
        return 0
    i_actual = pres[-1]; t_actual = ev[i_actual][1]
    posts = [x for t, x in ev[:i_actual] if t == "post"]
    if not posts:
        return 0
    hueco = t_actual - posts[-1]
    abierto = next((p for p in a["pasos"] if p["inicio"] and not p["fin"]), None)
    if hueco < UMBRAL_ESPERA or not abierto or posts[-1] <= a.get("ultima_espera_hasta", 0) or posts[-1] < abierto["inicio"]:
        return 0
    abierto["espera"] = abierto.get("espera", 0) + hueco
    a["ultima_espera_hasta"] = t_actual
    a["esperas_total"] = a.get("esperas_total", 0) + hueco
    if anunciar:
        d = datetime.fromtimestamp(posts[-1]).strftime("%H:%M"); h = datetime.fromtimestamp(t_actual).strftime("%H:%M")
        print(f"\n⏸  Límite de uso de Claude: esperé {dur(hueco / 60)} (de {d} a {h}) a que se renovara. "
              f"Esa espera no cuenta en los tiempos del paso {abierto['id']}.")
    return hueco

def real_min(p):
    return max(0.0, (p["fin"] - p["inicio"] - p.get("espera", 0)) / 60)

def cerrar_abierto(a, ahora):
    for p in a["pasos"]:
        if p["inicio"] and not p["fin"]:
            p["fin"] = ahora

def cmd_paso(pid):
    a = cargar(); f = factores(); ahora = time.time()
    detectar_espera(a)
    idx = next((i for i, p in enumerate(a["pasos"]) if p["id"] == pid), None)
    if idx is None:
        sys.exit(f"Paso {pid} no existe en esta fase. Pasos: {', '.join(p['id'] for p in a['pasos'])}")
    cerrar_abierto(a, ahora)
    a["pasos"][idx]["inicio"] = ahora; a["pasos"][idx]["fin"] = None
    guardar(a)
    p = a["pasos"][idx]
    total_principales = len({principal(x["id"]) for x in a["pasos"]})
    dev, mov, rev = restantes(a, idx, f)
    sub = ""
    if "." in pid:
        hermanos = [x for x in a["pasos"] if principal(x["id"]) == principal(pid)]
        sub = f" (implementación {pid.split('.')[1]}/{len(hermanos)})"
    print(f"\n▶ Paso {pid} de {total_principales}{sub} · {p['nombre']} · ≈{dur(ajustado(p, f))}")
    if p["tipo"] == "dev" and mov > 0:
        print(f"  Quedan ≈{dur(dev)} hasta que te pida conectar el móvil (≈{hora(dev)}); "
              f"después ≈{dur(mov)} con el móvil y ≈{dur(rev)} de revisión.")
        print(f"  Total restante de la fase: ≈{dur(dev + mov + rev)} (sin contar lo que tardes en conectarlo).")
    elif p["tipo"] == "movil":
        print(f"  Quedan ≈{dur(mov)} con el móvil conectado (hasta ≈{hora(mov)}) y luego ≈{dur(rev)} de revisión.")
        print(f"  Total restante de la fase: ≈{dur(mov + rev)}.")
    else:
        print(f"  Total restante de la fase: ≈{dur(dev + mov + rev)} (fin ≈{hora(dev + mov + rev)}).")

def cmd_movil(min_pruebas=None):
    a = cargar(); f = factores(); ahora = time.time()
    detectar_espera(a)
    cerrar_abierto(a, ahora)
    if min_pruebas:
        for p in a["pasos"]:
            if p["tipo"] == "movil" and p["id"] == "6":
                p["est"] = float(min_pruebas)
    a["espera_movil_desde"] = ahora
    guardar(a)
    movs = [p for p in a["pasos"] if p["tipo"] == "movil"]
    total = sum(ajustado(p, f) for p in movs)
    rev = sum(ajustado(p, f) for p in a["pasos"] if p["tipo"] == "revision")
    print("\n🔌  LISTO PARA INSTALAR · Fase " + a["fase"] + (" (correcciones)" if a["ciclo"] != "fase" else ""))
    print(f"Conecta el móvil por USB y desbloquéalo. Tendrás que tenerlo conectado ≈{dur(total)}:")
    for p in movs:
        print(f"   · {p['nombre']}: ≈{dur(ajustado(p, f))}")
    print(f"Después te avisaré para que lo desconectes; quedarán ≈{dur(rev)} de revisión.")
    print("Cuando esté conectado, escribe:  continuar\n")
    avisar("VozClara: listo para instalar",
           f"Fase {a['fase']}: conecta el móvil (≈{dur(total)} conectado) y escribe «continuar».")

def cmd_desconectar():
    a = cargar(); f = factores(); ahora = time.time()
    detectar_espera(a)
    cerrar_abierto(a, ahora); guardar(a)
    rev = sum(ajustado(p, f) for p in a["pasos"] if p["tipo"] == "revision" and not p["fin"])
    print(f"\n✅  YA PUEDES DESCONECTAR EL MÓVIL. Queda ≈{dur(rev)} de revisión e informe.\n")
    avisar("VozClara: puedes desconectar el móvil", f"Fase {a['fase']}: queda ≈{dur(rev)} de revisión.")

def cmd_fin():
    a = cargar(); ahora = time.time()
    detectar_espera(a)
    cerrar_abierto(a, ahora)
    f_antes = factores()
    nuevo = not os.path.exists(HIST)
    os.makedirs(DIR, exist_ok=True)
    with open(HIST, "a", encoding="utf-8") as h:
        if nuevo:
            h.write("# fase\tciclo\tpaso\tnombre\ttipo\tmin_estimados\tmin_reales\n")
        for p in a["pasos"]:
            if p["inicio"] and p["fin"]:
                h.write(f"{a['fase']}\t{a['ciclo']}\t{p['id']}\t{p['nombre']}\t{p['tipo']}\t{p['est']:.0f}\t{real_min(p):.1f}\n")
    print(f"\n🏁  FASE {a['fase']} {'(correcciones) ' if a['ciclo'] != 'fase' else ''}TERMINADA · {a['titulo']}")
    print(f"{'Paso':<6}{'Nombre':<48}{'Estimado':>10}{'Real':>10}")
    te = tr = 0
    for p in a["pasos"]:
        r = real_min(p) if p["inicio"] and p["fin"] else 0
        e = ajustado(p, f_antes); te += e; tr += r
        print(f"{p['id']:<6}{p['nombre'][:46]:<48}{dur(e):>10}{(dur(r) if r else '—'):>10}")
    print(f"{'':<6}{'Total (sin esperas)':<48}{dur(te):>10}{dur(tr):>10}")
    f = factores()
    if a.get("esperas_total"):
        print(f"Además se esperó {dur(a['esperas_total'] / 60)} por límites de uso de Claude (no incluido arriba).")
    print(f"Ritmo real respecto a lo estimado: desarrollo ×{f['dev']:.2f}, móvil ×{f['movil']:.2f}." + ("" if es_escritorio(a["fase"]) else f" Compilaciones usadas: {contador()}/{LIMITE}."))
    sig = siguiente(a["fase"])
    e = estimaciones()
    if a["ciclo"] == "fase" and sig in e:
        ps = e[sig]["pasos"]
        dv = sum(ajustado(p, f) for p in ps if p["tipo"] in ("dev",))
        mv = sum(ajustado(p, f) for p in ps if p["tipo"] == "movil")
        print(f"Siguiente: fase {sig} · {e[sig]['titulo']} · ≈{dur(dv)} de desarrollo" + (f" + ≈{dur(mv)} con el móvil." if mv else "."))
    os.remove(ACTUAL)
    avisar("VozClara: fase terminada", f"Fase {a['fase']} terminada. Prueba la app y dime correcciones o «siguiente fase».")

def cmd_estado():
    if not os.path.exists(ACTUAL):
        print("No hay ninguna fase en curso."); return
    a = cargar(); f = factores(); ahora = time.time()
    idx = next((i for i, p in enumerate(a["pasos"]) if p["inicio"] and not p["fin"]), None)
    if idx is None:
        print(f"Fase {a['fase']}: en pausa." + (" Esperando a que conectes el móvil." if a.get("espera_movil_desde") else ""))
        return
    detectar_espera(a); guardar(a)
    p = a["pasos"][idx]
    trans = max(0.0, (ahora - p["inicio"] - p.get("espera", 0)) / 60)
    dev, mov, rev = restantes(a, idx, f, transcurrido=trans if p["tipo"] == "dev" else 0)
    print(f"Fase {a['fase']} · paso {p['id']} ({p['nombre']}) · lleva {dur(trans)} · quedan ≈{dur(dev + mov + rev)}")

def cmd_reanudar():
    if not os.path.exists(ACTUAL):
        print("No hay ninguna fase en curso."); return
    a = cargar(); f = factores(); ahora = time.time()
    hueco = detectar_espera(a); guardar(a)
    idx = next((i for i, p in enumerate(a["pasos"]) if p["inicio"] and not p["fin"]), None)
    if idx is None:
        if a.get("espera_movil_desde"):
            print("Estábamos en la pausa para conectar el móvil: conéctalo y escribe «continuar».")
        else:
            print(f"Fase {a['fase']}: no hay ningún paso en curso.")
        return
    p = a["pasos"][idx]
    trans = max(0.0, (ahora - p["inicio"] - p.get("espera", 0)) / 60)
    dev, mov, rev = restantes(a, idx, f, transcurrido=trans if p["tipo"] == "dev" else 0)
    if not hueco:
        print("No se ha detectado ninguna espera larga.")
    print(f"▶ Reanudo el paso {p['id']} · {p['nombre']} · llevaba {dur(trans)}")
    if p["tipo"] == "dev" and mov > 0:
        print(f"  Quedan ≈{dur(dev)} hasta que te pida conectar el móvil (≈{hora(dev)}); "
              f"después ≈{dur(mov)} con el móvil y ≈{dur(rev)} de revisión.")
    else:
        print(f"  Total restante de la fase: ≈{dur(dev + mov + rev)} (fin ≈{hora(dev + mov + rev)}).")
    if p["tipo"] == "movil":
        print("  Estaba con el móvil conectado: si lo desconectaste durante la espera, vuelve a conectarlo.")

if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__); sys.exit(1)
    c, args = sys.argv[1], sys.argv[2:]
    if c == "iniciar": cmd_iniciar(args[0])
    elif c == "desglosar": cmd_desglosar(args)
    elif c == "correccion": cmd_correccion(args[0], args[1:])
    elif c == "paso": cmd_paso(args[0])
    elif c == "movil": cmd_movil(args[0] if args else None)
    elif c == "desconectar": cmd_desconectar()
    elif c == "fin": cmd_fin()
    elif c == "estado": cmd_estado()
    elif c == "reanudar": cmd_reanudar()
    else:
        print(__doc__); sys.exit(1)
