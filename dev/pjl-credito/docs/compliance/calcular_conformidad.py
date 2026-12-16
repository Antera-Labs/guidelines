"""Conformidad con el SAD v2.1.0 a partir de 02-matriz-trazabilidad.csv (sin datos externos).

Métrica PRINCIPAL (estricta): cumplimiento verificado = verificados / obligatorios aplicables × 100.
  · Solo «verificado» cuenta 1; cualquier otro estado (implementado no verificado, parcial, pendiente,
    bloqueado, incumplido) cuenta 0.
  · Obligatorios aplicables = clasificaciones Implementado, Objetivo y Documental. Los bloqueados por terceros
    SIGUEN en el denominador: un bloqueo institucional no se convierte en cumplimiento.
  · «Opcional» (p. ej. Redis) no entra en ningún porcentaje; se informa aparte.
Métrica SECUNDARIA (solo como avance, nunca como conformidad): ponderado 1 / 0,5 / 0,25 / 0.

Se informa por clasificación del SAD (prototipo funcional, preparación de la arquitectura objetivo verificada,
arquitectónica y documental) y por dominio (seguridad, persistencia, integraciones, Kubernetes e
infraestructura, calidad, DevSecOps). El dominio sale del prefijo del identificador.

Nueve indicadores INDEPENDIENTES (directiva §10; ninguno se suma a otro ni reduce el denominador):
  1 prototipo funcional       «Implementado» verificados / «Implementado»
  2 preparación objetivo      «Objetivo» con estado_preparacion = verificada / «Objetivo»   (no es conformidad)
  3 despliegue operativo      «Objetivo» con estado_operacion = verificada / «Objetivo»
  4 arquitectónico/documental «Documental» verificados / «Documental»
  5 seguridad                 SEC-* verificados / SEC-* obligatorios
  6 integraciones instit.     INT-* con integración real verificada (estado_final) / INT-* obligatorios
  7 global estricto           verificados / obligatorios aplicables (la métrica principal)
  8 parte técnica local       verificados, o con estado_preparacion = verificada / obligatorios   (no es conformidad)
  9 coherencia SAD v2.2.0     cambios de 31-matriz-cambios-SAD-v2.2.0.csv que coinciden con el código (no es conformidad)
Toda evidencia «evidencias/…» tiene que existir, y un requisito verificado no puede citar una evidencia genérica.
Cada requisito no verificado y cada «Objetivo» deben traer estado y evidencia de preparación y de operación.
Uso: python3 -I calcular_conformidad.py [--csv ruta] [--json]
"""
from __future__ import annotations

import argparse
import csv
import json
import pathlib
import re
import sys
from collections import Counter

ESTADOS = ("verificado", "implementado no verificado", "parcial", "pendiente", "bloqueado", "incumplido", "opcional")
PESO = {"verificado": 1.0, "implementado no verificado": 0.5, "parcial": 0.25,
        "pendiente": 0.0, "bloqueado": 0.0, "incumplido": 0.0}
OBLIGATORIAS = ("Implementado", "Objetivo", "Documental")
PREPARACION = ("verificada", "parcial", "pendiente", "no_aplica")
OPERACION = ("verificada", "bloqueada_institucional", "pendiente", "no_aplica")
CLASES = {"Implementado": "Prototipo funcional (SAD «Implementado»)",
          "Objetivo": "Arquitectura objetivo operando en la cooperativa (SAD «Objetivo»)",
          "Documental": "Conformidad arquitectónica y documental"}
DOMINIOS = {  # prefijo del id → dominio
    "API": "Funcional (casos de uso y API)", "CU2": "Funcional (casos de uso y API)", "CU3": "Funcional (casos de uso y API)",
    "CU4": "Funcional (casos de uso y API)", "CU5": "Funcional (casos de uso y API)", "CU6": "Funcional (casos de uso y API)",
    "FE": "Funcional (casos de uso y API)",
    "SEC": "Seguridad", "DB": "Persistencia", "INT": "Integraciones", "INF": "Kubernetes e infraestructura",
    "ASR": "Calidad (ASR)", "DSO": "DevSecOps y CI/CD", "MR": "Arquitectónica (monorepo, BCE, tecnología)",
    "DOC": "Arquitectónica y documental",
}


def cargar(ruta: pathlib.Path) -> list[dict]:
    filas = list(csv.DictReader(open(ruta, encoding="utf-8")))
    errores = [f"{f['id']}: estado «{f['estado_final']}»" for f in filas if f["estado_final"] not in ESTADOS]
    errores += [f"{f['id']}: clasificación «{f['clasificacion']}»" for f in filas if f["clasificacion"] not in (*OBLIGATORIAS, "Opcional")]
    errores += [f"{f['id']}: prefijo sin dominio" for f in filas if f["id"].split("-")[0] not in DOMINIOS]
    errores += [f"{i}: id duplicado" for i, n in Counter(f["id"] for f in filas).items() if n > 1]
    errores += [f"{f['id']}: verificado sin evidencia concreta" for f in filas
                if f["estado_final"] == "verificado" and f["evidencia"].strip() in ("", "—", "evidencias")]
    errores += [f"{f['id']}: no existe {e}" for f in filas for c in ("evidencia", "evidencia_preparacion", "evidencia_operacion")
                for e in re.findall(r"evidencias/[\w.-]+\.(?:log|json|txt)", f[c] or "") if not (ruta.parent / e).is_file()]
    for f in filas:
        if f.get("estado_preparacion") not in PREPARACION or f.get("estado_operacion") not in OPERACION:
            errores.append(f"{f['id']}: estado de preparación u operación inválido")
            continue
        exige = f["clasificacion"] == "Objetivo" or (f["clasificacion"] in OBLIGATORIAS and f["estado_final"] != "verificado")
        if exige and ("no_aplica" in (f["estado_preparacion"], f["estado_operacion"])
                      or not f["evidencia_preparacion"].strip() or not f["evidencia_operacion"].strip()):
            errores.append(f"{f['id']}: falta la evidencia de preparación o de operación")
        if f["estado_operacion"] == "verificada" and f["estado_final"] != "verificado":
            errores.append(f"{f['id']}: operación verificada pero el requisito no está verificado")
    if errores:
        sys.exit("Matriz inconsistente:\n  " + "\n  ".join(errores))
    return filas


def medir(grupo: list[dict]) -> dict:
    n = len(grupo)
    verificados = sum(1 for f in grupo if f["estado_final"] == "verificado")
    return {"requisitos": n, "verificados": verificados,
            "estricto": round(100 * verificados / n, 1) if n else None,
            "ponderado": round(100 * sum(PESO[f["estado_final"]] for f in grupo) / n, 1) if n else None,
            "estados": dict(sorted(Counter(f["estado_final"] for f in grupo).items()))}


def proporcion(grupo: list[dict], cumple) -> dict:
    n = len(grupo)
    k = sum(1 for f in grupo if cumple(f))
    return {"requisitos": n, "cumplen": k, "porcentaje": round(100 * k / n, 1) if n else None}


def indicadores(obligatorias: list[dict]) -> dict:
    clase = lambda c: [f for f in obligatorias if f["clasificacion"] == c]
    prefijo = lambda p: [f for f in obligatorias if f["id"].startswith(p + "-")]
    ok = lambda f: f["estado_final"] == "verificado"
    return {
        "1 Prototipo funcional (Implementado verificado)": proporcion(clase("Implementado"), ok),
        "2 Preparación de la arquitectura objetivo verificada (no es conformidad)": proporcion(clase("Objetivo"), lambda f: f["estado_preparacion"] == "verificada"),
        "3 Despliegue operativo de la arquitectura objetivo": proporcion(clase("Objetivo"), lambda f: f["estado_operacion"] == "verificada"),
        "4 Conformidad arquitectónica y documental": proporcion(clase("Documental"), ok),
        "5 Seguridad (SEC-*)": proporcion(prefijo("SEC"), ok),
        "6 Integraciones institucionales reales (INT-*)": proporcion(prefijo("INT"), ok),
        "7 Cumplimiento global estricto": proporcion(obligatorias, ok),
        "8 Parte técnica local terminada y probada (no es conformidad)": proporcion(obligatorias, lambda f: ok(f) or f["estado_preparacion"] == "verificada"),
    }


def coherencia(ruta: pathlib.Path, requisitos: dict[str, str]) -> dict:
    """Cambios del SAD v2.2.0 (31) que coinciden con el código. Comprueba además que el estado citado sea el de la matriz."""
    cambios = list(csv.DictReader(open(ruta, encoding="utf-8")))
    mal = [f"{c['cambio']}: {i} figura «{c['estado_v2_1_0']}»" for c in cambios for i in c["requisitos"].split()
           if i not in requisitos or (requisitos[i] not in c["estado_v2_1_0"])]
    if mal:
        sys.exit("31 no coincide con la matriz:\n  " + "\n  ".join(mal))
    return proporcion(cambios, lambda c: c["coherencia_v2_2_0"] == "coherente")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--csv", default=str(pathlib.Path(__file__).with_name("02-matriz-trazabilidad.csv")))
    ap.add_argument("--json", action="store_true")
    a = ap.parse_args()
    filas = cargar(pathlib.Path(a.csv))
    obligatorias = [f for f in filas if f["clasificacion"] in OBLIGATORIAS]
    r = {"total": medir(obligatorias),
         "clasificacion": {CLASES[c]: medir([f for f in obligatorias if f["clasificacion"] == c]) for c in OBLIGATORIAS},
         "dominio": {d: medir([f for f in obligatorias if DOMINIOS[f["id"].split("-")[0]] == d]) for d in dict.fromkeys(DOMINIOS.values())},
         "opcionales": [f["id"] for f in filas if f["clasificacion"] == "Opcional"],
         "no_verificados": {f["id"]: f["estado_final"] for f in obligatorias if f["estado_final"] != "verificado"},
         "indicadores": indicadores(obligatorias),
         "pendientes": {f["id"]: {"estado": f["estado_final"], "preparacion": f["estado_preparacion"],
                                  "evidencia_preparacion": f["evidencia_preparacion"], "operacion": f["estado_operacion"],
                                  "evidencia_operacion": f["evidencia_operacion"]}
                        for f in obligatorias if f["estado_final"] != "verificado"}}
    cambios = pathlib.Path(a.csv).with_name("31-matriz-cambios-SAD-v2.2.0.csv")
    if cambios.is_file():
        r["indicadores"]["9 Coherencia entre el SAD v2.2.0 propuesto y el código"] = coherencia(cambios, {f["id"]: f["estado_final"] for f in filas})
    if a.json:
        print(json.dumps(r, ensure_ascii=False, indent=2))
        return
    sys.stdout.reconfigure(encoding="utf-8")

    def linea(nombre: str, m: dict) -> str:
        return (f"  {nombre:<72} {m['estricto']:5.1f} %  ({m['verificados']}/{m['requisitos']}; avance ponderado "
                f"{m['ponderado']:.1f} %)  " + ", ".join(f"{k} {v}" for k, v in m["estados"].items()))

    t = r["total"]
    print(f"CUMPLIMIENTO VERIFICADO ESTRICTO: {t['estricto']:.1f} % ({t['verificados']} verificados de {t['requisitos']} obligatorios aplicables)")
    print(f"  (avance ponderado secundario 1/0,5/0,25: {t['ponderado']:.1f} %; no es conformidad)\n")
    print("Por clasificación del SAD:")
    for nombre, m in r["clasificacion"].items():
        print(linea(nombre, m))
    print("\nPor dominio:")
    for nombre, m in r["dominio"].items():
        if m["requisitos"]:
            print(linea(nombre, m))
    print(f"\nOpcionales (fuera del cálculo): {len(r['opcionales'])} — {', '.join(r['opcionales'])}")
    print("No verificados: " + ", ".join(f"{k} ({v})" for k, v in r["no_verificados"].items()))
    print("\nIndicadores independientes:")
    for nombre, m in r["indicadores"].items():
        print(f"  {nombre:<76} {m['porcentaje']:5.1f} %  ({m['cumplen']}/{m['requisitos']})")
    print(f"\nPendientes ({len(r['pendientes'])}): preparación / operación")
    for k, v in r["pendientes"].items():
        print(f"  {k:<7} {v['estado']:<27} preparación {v['preparacion']:<11} operación {v['operacion']}")


if __name__ == "__main__":
    main()
