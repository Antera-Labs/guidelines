#!/usr/bin/env python3
"""Separación de entornos en los manifiestos de Kubernetes (k8s/ y deployments/kind-local).

Renderiza cada kustomization con «kubectl kustomize» (no aplica nada ni necesita un clúster) y comprueba que:
  - la ruta por defecto (k8s/), la base y el overlay de producción no traen Oracle ni datos de prueba;
  - producción declara su entorno y obliga a indicar la base institucional;
  - UAT y kind traen su Oracle con datos de prueba y nunca se declaran como producción;
  - la salida de red de producción es un destino y un puerto por regla, sin salida general a Internet;
  - el overlay de Gateway API (alternativa a ingress-nginx) conserva HTTPS, HSTS, redirección y rutas;
  - el respaldo en el clúster queda suspendido y sin objetivos inventados.

Uso: python3 -I tests/iac/validar_k8s.py [--salida <carpeta>]   (guarda ahí los manifiestos, p. ej. para kubeconform)
     python3 -I tests/iac/validar_k8s.py --despliegue k8s/overlays/produccion
         antes de aplicar en un entorno real: falla si queda cualquier marcador sin reemplazar.
"""
from __future__ import annotations

import argparse
import ipaddress
import pathlib
import re
import subprocess
import sys

RAIZ = pathlib.Path(__file__).resolve().parents[2]
PRODUCTIVOS = {"produccion", "prod", "production"}
SIN_ORACLE = {"defecto": "k8s", "base": "k8s/base", "produccion": "k8s/overlays/produccion"}
GATEWAY = "k8s/overlays/gateway-api"
RESPALDO = "k8s/overlays/respaldo"
# Direcciones reservadas para documentación (RFC 5737): nunca son un destino real
DOCUMENTACION = [ipaddress.ip_network(c) for c in ("192.0.2.0/24", "198.51.100.0/24", "203.0.113.0/24")]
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


def documentos(yaml: str) -> list[str]:
    return re.split(r"^---$", yaml, flags=re.M)


def salidas_por_cidr(yaml: str) -> list[tuple[str, list[str], list[str]]]:
    """Por cada NetworkPolicy de salida: (nombre, CIDR declarados, puertos)."""
    salida = []
    for doc in documentos(yaml):
        if "\nkind: NetworkPolicy\n" not in doc or "cidr:" not in doc:
            continue
        nombre = re.search(r"^  name: (\S+)$", doc, re.M)[1]
        salida.append((nombre, re.findall(r"cidr: (\S+)", doc), re.findall(r"port: (\d+)", doc)))
    return salida


def pendientes(yaml: str) -> list[str]:
    """Lo que impide desplegar: marcadores, direcciones de documentación y CIDR mal escritos."""
    hallados = sorted(set(re.findall(r"\S*(?:REEMPLAZAR|reemplazar)\S*", yaml)))
    for _, cidrs, _ in salidas_por_cidr(yaml):
        for cidr in cidrs:
            if "REEMPLAZAR" in cidr:
                continue
            try:
                red = ipaddress.ip_network(cidr)
            except ValueError:
                hallados.append(f"CIDR no válido: {cidr}")
                continue
            if red.prefixlen == 0 or any(red.version == 4 and red.subnet_of(d) for d in DOCUMENTACION):
                hallados.append(f"destino que no es real o es demasiado amplio: {cidr}")
    return hallados


def sin_antivirus(yaml: str) -> list[str]:
    """En producción core-api no arranca sin ClamAV, salvo renuncia explícita."""
    if valor(yaml, "PJL_ENTORNO").lower() in PRODUCTIVOS and not valor(yaml, "PJL_ANTIVIRUS_HOST") \
            and valor(yaml, "PJL_ANTIVIRUS_OPCIONAL").lower() != "true":
        return ["PJL_ANTIVIRUS_HOST vacío: agregue ClamAV al pod de core-api o acepte operar sin él (PJL_ANTIVIRUS_OPCIONAL)"]
    return []


def comprobar_red(ruta: str, yaml: str) -> None:
    salidas = salidas_por_cidr(yaml)
    comprobar(f"{ruta}: sin salida general a Internet", "0.0.0.0/0" not in yaml and "::/0" not in yaml)
    comprobar(f"{ruta}: un CIDR y un puerto por destino", all(len(c) == 1 and len(p) == 1 for _, c, p in salidas))
    comprobar(f"{ruta}: declara Oracle, ESB, SMTP, IdP y nube privada",
              {n for n, _, _ in salidas} >= {f"core-api-{d}" for d in ("base-institucional", "esb", "smtp", "idp", "nube-privada")})
    comprobar(f"{ruta}: sin antivirus ni renuncia no pasa la validación de despliegue", bool(sin_antivirus(yaml)))
    comprobar(f"{ruta}: los destinos sin reemplazar no pasan la validación de despliegue", bool(pendientes(yaml)))


def comprobar_gateway(yaml: str) -> None:
    tipos = [o.split("/")[0] for o in objetos(yaml)]
    comprobar(f"{GATEWAY}: Gateway y rutas, sin Ingress ni ingress-nginx",
              "Gateway" in tipos and tipos.count("HTTPRoute") == 3 and "Ingress" not in tipos
              and "ingress-nginx" not in yaml and "nginx.ingress" not in yaml)
    comprobar(f"{GATEWAY}: HTTPS con el certificado pjl-tls para los dos dominios",
              yaml.count("protocol: HTTPS") == 2 and yaml.count("name: pjl-tls") == 2)
    comprobar(f"{GATEWAY}: HTTP solo redirige a HTTPS", "type: RequestRedirect" in yaml and "scheme: https" in yaml)
    comprobar(f"{GATEWAY}: HSTS en todas las reglas con servicio",
              yaml.count("max-age=31536000; includeSubDomains") == yaml.count("backendRefs:") == 4)
    comprobar(f"{GATEWAY}: /api/ llega a core-api", yaml.count("value: /api\n") == 2)
    comprobar(f"{GATEWAY}: los controles de borde se confirman antes de desplegar", "controles-de-borde: REEMPLAZAR" in yaml)
    comprobar(f"{GATEWAY}: el controlador y su namespace los pone quien despliega",
              any("gatewayClassName: reemplazar" in d for d in documentos(yaml)) and bool(pendientes(yaml)))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--salida", type=pathlib.Path)
    ap.add_argument("--despliegue", metavar="OVERLAY")
    a = ap.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")
    if a.despliegue:
        yaml = renderizar(a.despliegue)
        faltan = ["no se renderiza"] if yaml is None else pendientes(yaml) + sin_antivirus(yaml)
        for f in faltan:
            print(f"[FALLA] pendiente: {f}")
        print("Listo para aplicar" if not faltan else f"{len(faltan)} valores sin completar")
        return 1 if faltan else 0
    for nombre, ruta in {**SIN_ORACLE, **CON_ORACLE}.items():
        yaml = renderizar(ruta)
        comprobar(f"{ruta}: se renderiza", yaml is not None)
        if yaml is None:
            continue
        if a.salida:
            (a.salida / f"{nombre}.yaml").write_text(yaml, encoding="utf-8")
        comprobar(f"{ruta}: core-api entra como PJL_APP y comparte el secreto con scoring-ml",
                  valor(yaml, "PJL_DB_USER") == "PJL_APP" and yaml.count("key: PJL_SCORING_ML_SECRETO") == 2)
        entornos = {valor(yaml, "PJL_ENTORNO").lower(), valor(yaml, "SPRING_PROFILES_ACTIVE").lower()}
        if nombre in SIN_ORACLE:
            comprobar(f"{ruta}: entorno y perfil de producción", entornos == {"produccion"})
            comprobar(f"{ruta}: sin Oracle ni datos de prueba",
                      "pjl-credito-oracle" not in yaml and "PJL_DATOS_PRUEBA" not in yaml
                      and not objetos(yaml) & {"StatefulSet/oracle", "Service/oracle"})
            comprobar(f"{ruta}: la clave del dueño del esquema no llega al clúster", "key: PJL_DB_PASSWORD" not in yaml)
            comprobar(f"{ruta}: la dirección de la base la pone quien despliega", ".invalid" in valor(yaml, "PJL_DB_URL"))
            if nombre != "base":
                comprobar_red(ruta, yaml)
        else:
            comprobar(f"{ruta}: no se declara producción", "" not in entornos and not entornos & PRODUCTIVOS)
            comprobar(f"{ruta}: Oracle propio con datos de prueba",
                      {"StatefulSet/oracle", "Service/oracle"} <= objetos(yaml)
                      and bool(re.search(r"name: PJL_DATOS_PRUEBA\n\s+value: \"?si\"?$", yaml, re.M))
                      and valor(yaml, "PJL_DB_URL") == "jdbc:oracle:thin:@//oracle:1521/FREEPDB1")
    # Sus tipos (Gateway, HTTPRoute) no están en los esquemas de Kubernetes: no se guardan con --salida
    yaml = renderizar(GATEWAY)
    comprobar(f"{GATEWAY}: se renderiza", yaml is not None)
    if yaml is not None:
        comprobar_gateway(yaml)
        comprobar_red(GATEWAY, yaml)
    yaml = renderizar(RESPALDO)
    comprobar(f"{RESPALDO}: se renderiza", yaml is not None)
    if yaml is not None:
        comprobar(f"{RESPALDO}: suspendido y sin RTO ni RPO inventados",
                  "suspend: true" in yaml and valor(yaml, "PJL_RPO_HORAS") == valor(yaml, "PJL_RTO_HORAS") == "REEMPLAZAR")
        if a.salida:
            (a.salida / "respaldo.yaml").write_text(yaml, encoding="utf-8")
    print(f"\n{'Correcto' if not fallas else f'{fallas} comprobaciones fallidas'}")
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
