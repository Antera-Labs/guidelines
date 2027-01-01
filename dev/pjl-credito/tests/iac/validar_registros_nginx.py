#!/usr/bin/env python3
"""Los registros de los nginx no guardan cadenas de consulta, secuencias largas de dígitos ni la cabecera Referer.

Arranca cada configuración en un nginx real (contenedor sin red: core-api queda inalcanzable a propósito), provoca
respuestas correctas, 502, 413 y 429, y busca en «docker logs» una cédula y un apellido ficticios.
Cubre gateway.conf, gateway-tls.conf, web-trx, app-socio, el borde del Compose del release y el formato que
k8s/ingress-nginx-tls13.yaml pone al controlador del clúster.

Uso: python3 -I tests/iac/validar_registros_nginx.py   (requiere Docker, kubectl y openssl)
"""
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time

RAIZ = pathlib.Path(__file__).resolve().parents[2]
IMAGEN = "nginxinc/nginx-unprivileged:1.31-alpine"
PREFIJO = os.environ.get("PJL_PREFIJO", "pjl-registros")
CEDULA, APELLIDO = "1104567890", "Zambranoficticio"
ENTORNO = {**os.environ, "MSYS_NO_PATHCONV": "1"}
fallas = 0


def comprobar(nombre, correcto, detalle=""):
    global fallas
    fallas += not correcto
    print(f"[{'OK ' if correcto else 'FALLA'}] {nombre}" + (f" — {detalle}" if detalle and not correcto else ""), flush=True)


def datos_configmap(ruta):
    """Claves de «data» de un ConfigMap: valores en línea (con o sin comillas) y bloques «|»."""
    datos, bloque = {}, None
    for linea in ruta.read_text(encoding="utf-8").split("\ndata:\n", 1)[1].splitlines():
        if bloque and (linea.startswith("    ") or not linea.strip()):
            datos[bloque] += linea[4:] + "\n"
            continue
        bloque = None
        if not linea.startswith("  ") or linea.lstrip().startswith("#"):
            continue
        clave, _, valor = linea.strip().partition(":")
        valor = valor.strip()
        if valor == "|":
            bloque, datos[clave] = clave, ""
        else:
            datos[clave] = valor[1:-1] if valor[:1] in ("'", '"') and valor[-1:] == valor[:1] else valor
    return datos


def docker(*args, **kw):
    return subprocess.run(["docker", *args], capture_output=True, text=True, encoding="utf-8", errors="replace", env=ENTORNO, **kw)


def montaje(origen, destino):
    return ["-v", f"{pathlib.Path(origen).as_posix()}:{destino}:ro"]


def peticiones(puerto, esquema, host):
    """Guion de curl que se ejecuta dentro del contenedor."""
    base = f"{esquema}://127.0.0.1:{puerto}"
    c = f"curl -sk -m 8 -o /dev/null -H 'Host: {host}' -H 'Referer: https://ejemplo.invalid/?q={CEDULA}-{APELLIDO}'"
    lineas = [
        f"{c} '{base}/api/v1/socios?q={CEDULA}&nombre={APELLIDO}'",
        f"{c} '{base}/api/v1/socios/{CEDULA}/ficha?q={APELLIDO}'",
        f"{c} '{base}/a/{CEDULA}/b/{CEDULA}/c/{CEDULA}?q={APELLIDO}'",
        f"{c} '{base}/pagina/marcador?q={APELLIDO}'",
        f"head -c 100000 /dev/zero | {c} --data-binary @- '{base}/api/v1/grande?q={APELLIDO}'",
        f"for i in 1 2 3 4 5; do {c} -X POST '{base}/api/v1/auth/login?q={APELLIDO}{CEDULA}'; done",
    ]
    return "\n".join(lineas)


def probar(nombre, extra, puerto=8080, esquema="http", host="trx.localhost", marca="/api/v1/socios"):
    contenedor = f"{PREFIJO}-{nombre}"
    docker("rm", "-f", contenedor)
    anfitriones = [x for h in ("core-api", "web-trx", "app-socio") for x in ("--add-host", f"{h}:192.0.2.1")]
    limites = [x for k, v in (("PJL_LIMITE_ACCESO", "1r/m"), ("PJL_LIMITE_ACCESO_RAFAGA", "1"),
                              ("PJL_LIMITE_OPERACION", "60r/m"), ("PJL_LIMITE_OPERACION_RAFAGA", "5")) for x in ("-e", f"{k}={v}")]
    r = docker("run", "-d", "--name", contenedor, "--network", "none", "--memory", "64m", *anfitriones, *limites, *extra, IMAGEN)
    try:
        time.sleep(2)
        docker("exec", contenedor, "sh", "-c", peticiones(puerto, esquema, host))
        time.sleep(1)
        registro = docker("logs", contenedor)
        texto = registro.stdout + registro.stderr
        comprobar(f"{nombre}: nginx arranca y registra las peticiones", marca in texto, (r.stderr + texto)[-600:])
        for dato, etiqueta in ((CEDULA, "la cédula"), (APELLIDO, "el apellido")):
            linea = next((x for x in texto.splitlines() if dato in x), "")
            comprobar(f"{nombre}: {etiqueta} no aparece en los registros", not linea, linea[:300])
    finally:
        docker("rm", "-f", contenedor)


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    plantilla = montaje(RAIZ / "nginx/limites.conf.template", "/etc/nginx/templates/limites.conf.template")
    with tempfile.TemporaryDirectory() as tmp:
        tmp = pathlib.Path(tmp)
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1", "-subj", "/CN=localhost",
                        "-keyout", str(tmp / "tls.key"), "-out", str(tmp / "tls.crt")],
                       check=True, capture_output=True, env={**os.environ, "MSYS_NO_PATHCONV": "1"})
        os.chmod(tmp, 0o755)
        os.chmod(tmp / "tls.key", 0o644)
        seguridad = montaje(RAIZ / "nginx/seguridad.conf", "/etc/nginx/snippets/seguridad.conf")
        probar("gateway", [*plantilla, *seguridad, *montaje(RAIZ / "nginx/gateway.conf", "/etc/nginx/conf.d/default.conf")])
        probar("gateway-tls", [*plantilla, *seguridad, *montaje(tmp, "/etc/nginx/certs"),
                               *montaje(RAIZ / "nginx/gateway-tls.conf", "/etc/nginx/conf.d/default.conf")], 8443, "https")
        for app in ("web-trx", "app-socio"):
            probar(app, [*plantilla, *montaje(RAIZ / app / "nginx.conf", "/etc/nginx/conf.d/default.conf")])

        # Borde del release: el texto tal como lo entrega Compose
        compose = RAIZ / "deployments/release/docker-compose.release.yaml"
        obligatorias = {v: "x" for v in re.findall(r"\$\{(PJL_[A-Z_]+|SPRING_PROFILES_ACTIVE):\?", compose.read_text(encoding="utf-8"))}
        obligatorias["PJL_PROXY_BORDE"] = "127.0.0.1"
        r = subprocess.run(
            ["docker", "compose", "-f", str(compose), "config", "--format", "json"], capture_output=True, text=True,
            encoding="utf-8", env={**ENTORNO, **obligatorias, "PJL_LIMITE_ACCESO": "1r/m", "PJL_LIMITE_ACCESO_RAFAGA": "1"})
        borde = tmp / "borde.conf"
        borde.write_text(json.loads(r.stdout)["configs"]["borde"]["content"].replace("$$", "$"), encoding="utf-8", newline="\n")
        os.chmod(borde, 0o644)
        probar("release", [*montaje(RAIZ / "web-trx/nginx.conf", "/etc/nginx/conf.d/default.conf"), *montaje(borde, "/etc/nginx/conf.d/borde.conf")])

        # Controlador del clúster: su plantilla no se ejecuta aquí; se prueba el formato y el nivel de error que se le dan
        datos = datos_configmap(RAIZ / "k8s/ingress-nginx-tls13.yaml")
        formato = datos.get("log-format-upstream", '$remote_addr "$request" "$http_referer"')
        conf = tmp / "controlador.conf"
        conf.write_text(f"{datos.get('http-snippet', '')}\nlog_format controlador '{formato}';\n"
                        "server {\n  listen 8080;\n  client_max_body_size 64k;\n"
                        "  access_log /var/log/nginx/access.log controlador;\n"
                        f"  error_log /var/log/nginx/error.log {datos.get('error-log-level', 'notice')};\n"
                        "  location / { proxy_pass http://192.0.2.1:8080; }\n}\n", encoding="utf-8", newline="\n")
        os.chmod(conf, 0o644)
        probar("controlador", montaje(conf, "/etc/nginx/conf.d/default.conf"))
    print(f"\n{'Correcto' if not fallas else f'{fallas} comprobaciones fallidas'}")
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
