#!/usr/bin/env python3
"""Separación de entornos en los manifiestos de Kubernetes (k8s/ y deployments/kind-local).

Renderiza cada kustomization con «kubectl kustomize» (no aplica nada ni necesita un clúster) y comprueba que:
  - la ruta por defecto (k8s/), la base y el overlay de producción no traen Oracle ni datos de prueba;
  - producción declara su entorno y obliga a indicar la base institucional;
  - UAT y kind traen su Oracle con datos de prueba y nunca se declaran como producción.

Uso: python3 -I tests/iac/validar_k8s.py [--salida <carpeta>]   (guarda ahí los manifiestos, p. ej. para kubeconform)
"""
from __future__ import annotations

import argparse
import pathlib
import re
import subprocess
import sys

RAIZ = pathlib.Path(__file__).resolve().parents[2]
PRODUCTIVOS = {"produccion", "prod", "production"}
SIN_ORACLE = {"defecto": "k8s", "base": "k8s/base", "produccion": "k8s/overlays/produccion"}
CON_ORACLE = {"uat": "k8s/overlays/uat", "kind": "deployments/kind-local"}
fallas = 0


def comprobar(nombre: str, correcto: bool) -> None:
    global fallas
    fallas += not correcto
    print(f"[{'OK ' if correcto else 'FALLA'}] {nombre}")


def renderizar(ruta: str) -> str | None:
    r = subprocess.run(["kubectl", "kustomize", str(RAIZ / ruta)], capture_output=True, text=True, encoding="utf-8")
    if r.returncode:
        print(r.stderr.strip()[:400], file=sys.stderr)
        return None
    return r.stdout


def valor(yaml: str, clave: str) -> str:
    m = re.search(rf"^  {clave}: (.*)$", yaml, re.M)
    return m[1].strip("\"'") if m else ""


def objetos(yaml: str) -> set[str]:
    """«Tipo/nombre» de cada objeto."""
    salida = set()
    for doc in re.split(r"^---$", yaml, flags=re.M):
        tipo = re.search(r"^kind: (\S+)$", doc, re.M)
        nombre = re.search(r"^metadata:\n(?:  .*\n)*?  name: (\S+)$", doc, re.M)
        if tipo and nombre:
            salida.add(f"{tipo[1]}/{nombre[1]}")
    return salida


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--salida", type=pathlib.Path)
    a = ap.parse_args()
    for nombre, ruta in {**SIN_ORACLE, **CON_ORACLE}.items():
        yaml = renderizar(ruta)
        comprobar(f"{ruta}: se renderiza", yaml is not None)
        if yaml is None:
            continue
        if a.salida:
            (a.salida / f"{nombre}.yaml").write_text(yaml, encoding="utf-8")
        entornos = {valor(yaml, "PJL_ENTORNO").lower(), valor(yaml, "SPRING_PROFILES_ACTIVE").lower()}
        if nombre in SIN_ORACLE:
            comprobar(f"{ruta}: entorno y perfil de producción", entornos == {"produccion"})
            comprobar(f"{ruta}: sin Oracle ni datos de prueba",
                      "pjl-credito-oracle" not in yaml and "PJL_DATOS_PRUEBA" not in yaml
                      and not objetos(yaml) & {"StatefulSet/oracle", "Service/oracle"})
            comprobar(f"{ruta}: la dirección de la base la pone quien despliega", ".invalid" in valor(yaml, "PJL_DB_URL"))
        else:
            comprobar(f"{ruta}: no se declara producción", "" not in entornos and not entornos & PRODUCTIVOS)
            comprobar(f"{ruta}: Oracle propio con datos de prueba",
                      {"StatefulSet/oracle", "Service/oracle"} <= objetos(yaml)
                      and bool(re.search(r"name: PJL_DATOS_PRUEBA\n\s+value: \"?si\"?$", yaml, re.M))
                      and valor(yaml, "PJL_DB_URL") == "jdbc:oracle:thin:@//oracle:1521/FREEPDB1")
    print(f"\n{'Correcto' if not fallas else f'{fallas} comprobaciones fallidas'}")
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
