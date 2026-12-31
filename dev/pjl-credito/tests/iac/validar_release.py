#!/usr/bin/env python3
"""El Compose del release publica las webs solo en la máquina (salvo PJL_BIND) y toma la IP real del proxy de delante.

Uso: python3 -I tests/iac/validar_release.py   (requiere docker compose; no arranca nada)
"""
import json
import os
import pathlib
import re
import subprocess
import sys

ARCHIVO = pathlib.Path(__file__).resolve().parents[2] / "deployments" / "release" / "docker-compose.release.yaml"
fallas = 0


def comprobar(nombre, correcto):
    global fallas
    fallas += not correcto
    print(f"[{'OK ' if correcto else 'FALLA'}] {nombre}")


def resolver(**extra):
    obligatorias = {v: "x" for v in re.findall(r"\$\{([A-Z_]+):\?", ARCHIVO.read_text(encoding="utf-8"))}
    entorno = {k: v for k, v in os.environ.items() if k != "PJL_BIND"}
    r = subprocess.run(["docker", "compose", "-f", str(ARCHIVO), "config", "--format", "json"], capture_output=True,
                       text=True, encoding="utf-8", check=True,
                       env={**entorno, **obligatorias, "PJL_PROXY_BORDE": "192.0.2.7", **extra})
    return json.loads(r.stdout)


def publicados(config):
    return {(s, p.get("host_ip", "0.0.0.0"), str(p["published"])) for s, v in config["services"].items() for p in v.get("ports", [])}


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    base = resolver()
    comprobar("sin PJL_BIND, las webs escuchan solo en 127.0.0.1 y nada más se publica",
              publicados(base) == {("web-trx", "127.0.0.1", "8081"), ("app-socio", "127.0.0.1", "8082")})
    comprobar("PJL_BIND cambia la interfaz",
              {ip for _, ip, _ in publicados(resolver(PJL_BIND="192.0.2.20"))} == {"192.0.2.20"})
    comprobar("la IP real del cliente se acepta solo del proxy indicado",
              "set_real_ip_from 192.0.2.7;" in base["configs"]["borde"]["content"])
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
