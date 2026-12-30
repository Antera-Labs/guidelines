"""Pruebas visuales del crédito completo con varias cuentas a la vez (Chromium con Playwright).

Quince flujos: dos felices (A automático, B por el comité) y trece alternos. El socio usa app-socio en tamaño de teléfono
y el personal web-trx, cada cuenta en su ventana y sin cerrar sesión para cambiar de rol. Cada flujo corre en su propio
proceso y con su propio socio: van varios en paralelo, salvo los que cambian el estado común de la pila.
Escribe en la base: solo contra la pila desechable (compose.navegador.yml), que levantan correr.sh y correr.ps1.
Uso:
  python -I tests/navegador/credito_completo.py [--flujo felices | --flujo A,3,11] [--visual] [--lento 400] [--listar]
Evidencias en tests/navegador/resultados/<flujo>/: capturas por paso, un video por cuenta y trazas. Las trazas llevan
tokens de sesión de la pila de prueba: no las compartas. Sale con 1 si alguna comprobación falla.
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

AQUI = Path(__file__).resolve().parent
sys.path[:0] = [str(AQUI), str(AQUI.parent / "e2e")]

from playwright.sync_api import sync_playwright  # noqa: E402

import navegador_sad  # noqa: E402
from flujos import FLUJOS, Entorno, Flujo  # noqa: E402
from sesiones import Sesiones  # noqa: E402

GRUPOS = {"todos": [f.id for f in FLUJOS], "felices": ["A", "B"], "automatico": ["A"], "comite": ["B"]}


def argumentos() -> argparse.Namespace:
    ap = argparse.ArgumentParser(description="Crédito completo en navegador, con varias cuentas a la vez")
    ap.add_argument("--flujo", default="todos", help="«todos», «felices», «automatico», «comite» o ids separados por comas: A,B,1…13")
    ap.add_argument("--visual", action="store_true", help="ventanas visibles, un flujo a la vez")
    ap.add_argument("--lento", type=int, help="milisegundos de pausa por acción (por defecto 1000 con --visual)")
    ap.add_argument("--pausa", type=float, default=3, help="segundos que se muestra cada pantalla terminada con --visual")
    ap.add_argument("--paralelo", type=int, default=min(3, max(1, (os.cpu_count() or 2) // 4)),
                    help="flujos a la vez; con más de 3 la memoria del equipo se agota y todo va más lento")
    ap.add_argument("--listar", action="store_true")
    ap.add_argument("--trx", default="http://localhost:18081")
    ap.add_argument("--app", default="http://localhost:18082")
    ap.add_argument("--api", default="http://127.0.0.1:18080")
    ap.add_argument("--intermediario", default="http://127.0.0.1:18090")
    ap.add_argument("--buzon", default="http://127.0.0.1:18025")
    ap.add_argument("--ml-contenedor", default="pjl-navegador-scoring-ml-1")
    ap.add_argument("--resultados", type=Path, default=AQUI / "resultados")
    ap.add_argument("--uno", help=argparse.SUPPRESS)      # uso interno: el proceso de un solo flujo
    return ap.parse_args()


def correr_uno(a: argparse.Namespace, f: Flujo) -> int:
    with urllib.request.urlopen(f"{a.api}/api/v1/auth/demo", timeout=20) as r:
        clave = json.load(r)["clave"]
    # Sin la escala de Windows (125 %, 150 %) caben a la vez, completas, la ventana del personal y la del socio
    opciones = ["--force-device-scale-factor=1"] if a.visual and sys.platform == "win32" else []
    with sync_playwright() as pw:
        navegador = pw.chromium.launch(headless=not a.visual, args=opciones,
                                       slow_mo=a.lento if a.lento is not None else (1000 if a.visual else 0))
        # El flujo 11 escribe claves en la pantalla: la traza guardaría lo escrito
        s = Sesiones(navegador, {"trx": a.trx, "app": a.app, "api": a.api}, clave, a.resultados / f.id, a.visual, traza=f.id != "11",
                     pausa=a.pausa, rotulo=f"Flujo {f.id}")
        try:
            f.correr(Entorno(s, a.intermediario, a.buzon, a.ml_contenedor))
        except Exception as error:  # noqa: BLE001 - un flujo roto se informa como falla con su captura
            for p in s.personas.values():
                p.paso("Falla")
            navegador_sad.comprobar(f"El flujo {f.id} llega al final", False, str(error).replace(clave, "<clave>")[:900])
        finally:
            s.cerrar()
            navegador.close()
    resultados = navegador_sad.RESULTADOS
    return 0 if resultados and all(ok for _, ok, _ in resultados) else 1


def lanzar(a: argparse.Namespace, f: Flujo) -> tuple[Flujo, int, float, str]:
    inicio = time.monotonic()
    orden = [sys.executable, "-I", str(AQUI / "credito_completo.py"), "--uno", f.id]
    for nombre in ("trx", "app", "api", "intermediario", "buzon", "ml_contenedor", "resultados", "pausa"):
        orden += [f"--{nombre.replace('_', '-')}", str(getattr(a, nombre))]
    if a.visual:
        orden.append("--visual")
    if a.lento is not None:
        orden += ["--lento", str(a.lento)]
    try:
        r = subprocess.run(orden, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=900)
        codigo, salida = r.returncode, r.stdout + r.stderr
    except subprocess.TimeoutExpired:
        codigo, salida = 1, "[FALLA] El flujo superó 15 minutos\n"
    segundos = time.monotonic() - inicio
    print(f"\n=== {f.id} · {f.nombre} — {'CORRECTO' if codigo == 0 else 'FALLA'} en {segundos:.0f} s\n{salida.rstrip()}", flush=True)
    return f, codigo, segundos, salida


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    a = argumentos()
    if a.listar:
        print("\n".join(f"{f.id:>3}  {f.nombre}" for f in FLUJOS))
        return 0
    if a.uno:
        return correr_uno(a, next(f for f in FLUJOS if f.id == a.uno))

    pedidos = GRUPOS.get(a.flujo.lower()) or [x.strip().upper() for x in a.flujo.split(",") if x.strip()]
    desconocidos = set(pedidos) - {f.id for f in FLUJOS}
    if desconocidos or not pedidos:
        print(f"Flujos desconocidos: {', '.join(sorted(desconocidos)) or '(ninguno)'}. Usa --listar.")
        return 2
    elegidos = [f for f in FLUJOS if f.id in pedidos]
    for f in elegidos:                                    # solo se reemplazan las evidencias de los flujos pedidos
        shutil.rmtree(a.resultados / f.id, ignore_errors=True)
    juntos = [f for f in elegidos if not f.solo]
    if len(juntos) > 4 and juntos[1].id == "B":           # A y B abren seis ventanas cada uno: no coinciden
        juntos.insert(len(juntos) // 2, juntos.pop(1))
    inicio = time.monotonic()
    with ThreadPoolExecutor(1 if a.visual else a.paralelo) as ex:
        hechos = list(ex.map(lambda f: lanzar(a, f), juntos))
    hechos += [lanzar(a, f) for f in elegidos if f.solo]
    fallidos = [f.id for f, codigo, _, _ in hechos if codigo]
    print(f"\n{len(hechos) - len(fallidos)}/{len(hechos)} flujos correctos en {time.monotonic() - inicio:.0f} s"
          + (f" · fallan: {', '.join(fallidos)}" if fallidos else "") + f"\nEvidencias: {a.resultados}")
    return 1 if fallidos else 0


if __name__ == "__main__":
    sys.exit(main())
