"""[Objetivo] Verifica la configuración del API Manager (iac/api-manager/kong.yaml) contra el código de core-api.

Sin Docker:
  · cada endpoint de los controladores de frontera/ tiene exactamente una ruta (método + ruta) y viceversa;
  · el acceso de cada ruta (público, socio o roles del personal) coincide con la autorización efectiva de core-api:
    @PreAuthorize del método o, si no lo hay, la regla de URL de SeguridadConfig;
  · no se publican /actuator, /sim ni /v3, y todas las rutas exigen HTTPS y tienen límite de peticiones.
Con --kong (Docker): «kong config parse» sobre el archivo y una prueba en vivo de Kong 3.9 OSS DB-less delante de
un upstream de prueba: enrutamiento, 404 fuera del contrato, X-Correlation-Id, 413 por tamaño y 429 por límite.
Uso: python3 -I tests/iac/validar_api_manager.py [--kong]
"""
import json
import re
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")
RAIZ = Path(__file__).resolve().parents[2]
KONG = RAIZ / "iac" / "api-manager" / "kong.yaml"
FRONTERA = RAIZ / "core-api" / "src" / "main" / "groovy" / "ec" / "coop" / "pjl" / "credito" / "frontera"
PERSONAL = {"ASESOR", "ANALISTA", "RIESGO", "COMITE", "OPERACIONES", "JEFE_AGENCIA", "CARTERA", "COBRANZA", "CUMPLIMIENTO", "ADMIN"}
fallas = []


def ok(cond, que):
    print(("[OK ] " if cond else "[FALLA] ") + que)
    if not cond:
        fallas.append(que)


def endpoints_core():
    """(MÉTODO, ruta con {x}) → conjunto de roles efectivos según los controladores y SeguridadConfig.

    Las anotaciones de un método se leen como bloque (el @PreAuthorize puede ir antes o después del @XMapping).
    Un @PreAuthorize en la clase vale para sus métodos sin anotación propia, como en Spring Security."""
    res = {}
    # Roles de las lecturas: constantes de Acceso.groovy
    constantes = {n: set(re.findall(r"'([A-Z_]+)'", v)) for n, v in re.findall(
        r'static final String ([A-Z_]+) = "(.*?)"', (FRONTERA / "Acceso.groovy").read_text(encoding="utf-8"))}
    for f in sorted(FRONTERA.glob("*.groovy")):
        prefijo, roles, mapeo, de_clase = "", None, None, None

        def cerrar():
            nonlocal roles, mapeo
            if mapeo:
                res[mapeo] = next((x for x in (roles, de_clase) if x is not None), None) or regla_url(*mapeo)
            roles, mapeo = None, None

        for linea in f.read_text(encoding="utf-8").splitlines():
            s = linea.strip()
            if not s or s.startswith(("//", "*", "/*")):
                continue
            if not s.startswith("@"):
                if re.match(r"(?:abstract )?class ", linea):
                    de_clase = roles
                cerrar()
                continue
            m = re.match(r"@RequestMapping\(['\"]([^'\"]+)['\"]\)", s)
            if m and not linea.startswith(" "):
                prefijo = m.group(1)
                continue
            m = re.search(r"@PreAuthorize\(\"(.*?)\"\)", s)
            if m:
                roles = set(re.findall(r"'([A-Z_]+)'", m.group(1)))
            m = re.search(r"@PreAuthorize\(Acceso\.([A-Z_]+)\)", s)
            if m:
                roles = constantes[m.group(1)]
            m = re.search(r"@(Get|Post|Put|Patch|Delete)Mapping(?:\((?:(?:value|path)\s*=\s*)?['\"]([^'\"]*)['\"])?", s)
            if m:
                mapeo = (m.group(1).upper(), prefijo + (m.group(2) or ""))
            if re.search(r"\)\s+[A-Za-z<][\w<>, ]*\s+\w+\s*\(", s):   # anotación y firma del método en la misma línea
                cerrar()
        cerrar()
    return res


def regla_url(metodo, ruta):
    if (metodo, ruta) in {("POST", "/api/v1/auth/login"), ("GET", "/api/v1/auth/demo")} or \
            (metodo == "POST" and (ruta.startswith("/api/v1/auth/recuperar") or ruta.startswith("/api/v1/auth/biometria/verificar/"))) or \
            (metodo == "GET" and ruta.startswith("/api/v1/textos/")) or ruta.startswith("/api/v1/info/"):
        return {"publico"}
    if ruta.startswith("/api/v1/movil/"):
        return {"SOCIO"}
    if ruta.startswith("/api/v1/auth/"):
        return {"autenticado"}
    return set(PERSONAL)


def rutas_kong(texto):
    rutas, actual = {}, None
    for linea in texto.splitlines():
        m = re.match(r"      - name: (\S+)$", linea)
        if m:
            actual = {"nombre": m.group(1)}
            continue
        if actual is None:
            continue
        if (m := re.match(r"        methods: \[(\w+)\]", linea)):
            actual["metodo"] = m.group(1)
        elif (m := re.match(r'        paths: \["~(.+)\$"\]', linea)):
            actual["regex"] = m.group(1)
        elif (m := re.match(r"        protocols: \[(.+)\]", linea)):
            actual["protocolos"] = m.group(1)
        elif (m := re.match(r"        tags: \[(.+)\]", linea)):
            actual["tags"] = {t.strip() for t in m.group(1).split(",")}
        elif "rate-limiting" in linea:
            actual["limite"] = True
            rutas[actual["nombre"]] = actual
    return rutas


texto = KONG.read_text(encoding="utf-8")
core = endpoints_core()
kong = rutas_kong(texto)
ok(len(core) >= 50, f"{len(core)} endpoints en los controladores de frontera/")
ok(len(kong) == len(core), f"{len(kong)} rutas en el API Manager para {len(core)} endpoints")

sin_ruta, mal_acceso = [], []
usadas = set()
for (metodo, ruta), roles in sorted(core.items()):
    patron = re.sub(r"\{[^}]+\}", "[^/]+", ruta)
    cand = [r for r in kong.values() if r.get("metodo") == metodo and r.get("regex") == patron]
    if len(cand) != 1:
        sin_ruta.append(f"{metodo} {ruta}")
        continue
    usadas.add(cand[0]["nombre"])
    tags = {t[4:] for t in cand[0]["tags"] if t.startswith("rol-")}
    if roles == set(PERSONAL) | {"SOCIO"}:   # Acceso.SESION: el contrato lo publica como «autenticado»
        roles = {"autenticado"}
    acceso = {"publico": "publico", "SOCIO": "socio", "autenticado": "autenticado"}.get(next(iter(roles)) if len(roles) == 1 else "", "personal")
    if f"acceso-{acceso}" not in cand[0]["tags"]:
        mal_acceso.append(f"{metodo} {ruta}: etiqueta de acceso distinta de «{acceso}»")
    if tags != roles:
        mal_acceso.append(f"{metodo} {ruta}: gateway {sorted(tags)} ≠ core-api {sorted(roles)}")
ok(not sin_ruta, "cada endpoint tiene una ruta" + (f": faltan {sin_ruta}" if sin_ruta else ""))
ok(not mal_acceso, "el acceso de cada ruta coincide con @PreAuthorize / SeguridadConfig" + (f": {mal_acceso}" if mal_acceso else ""))
ok(usadas == set(kong), "ninguna ruta sin endpoint en core-api" + (f": {sorted(set(kong) - usadas)}" if usadas != set(kong) else ""))
ok(not any(re.match(r"/(actuator|sim|v3)", r.get("regex", "")) or not r["regex"].startswith("/api/v1/") for r in kong.values()),
   "no se publican /actuator, /sim ni /v3")
ok(all(r.get("protocolos") == "https" and r.get("limite") for r in kong.values()), "todas las rutas: solo HTTPS y con límite de peticiones")
ok("retries: 0" in texto, "el gateway no reintenta (acreditaciones y débitos no se repiten)")
for plugin in ("correlation-id", "request-size-limiting", "response-transformer"):
    ok(f"- name: {plugin}" in texto, f"política global {plugin}")


def docker(*args, **kw):
    return subprocess.run(["docker", *args], capture_output=True, text=True, **kw)


def llamar(url, metodo="GET", cuerpo=None, cabeceras=None):
    ctx = ssl.create_default_context()
    ctx.check_hostname, ctx.verify_mode = False, ssl.CERT_NONE   # certificado autofirmado de Kong (solo esta prueba)
    req = urllib.request.Request(url, data=cuerpo, method=metodo, headers=cabeceras or {})
    try:
        with urllib.request.urlopen(req, context=ctx, timeout=10) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


if "--kong" in sys.argv:
    IMAGEN, RED, UP, GW = "kong:3.9.1", "pjl-apim-prueba", "pjl-apim-upstream", "pjl-apim-kong"
    montaje = f"{KONG.parent.as_posix()}:/kong:ro"
    r = docker("run", "--rm", "-e", "KONG_DATABASE=off", "-v", montaje, IMAGEN, "kong", "config", "parse", "/kong/kong.yaml")
    ok(r.returncode == 0 and "parse successful" in (r.stdout + r.stderr), "kong config parse: " + (r.stdout + r.stderr).strip().splitlines()[-1][:160])
    stub = ("from http.server import BaseHTTPRequestHandler,HTTPServer\n"
            "class H(BaseHTTPRequestHandler):\n"
            " def r(s):\n"
            "  n=int(s.headers.get('Content-Length') or 0); s.rfile.read(n)\n"
            "  b=('{\"ruta\":\"%s\",\"correlacion\":\"%s\"}'%(s.path,s.headers.get('X-Correlation-Id'))).encode()\n"
            "  s.send_response(200); s.send_header('Content-Type','application/json'); s.send_header('Server','upstream')\n"
            "  s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)\n"
            " do_GET=do_POST=do_PUT=do_PATCH=do_DELETE=r\n"
            "HTTPServer(('',8080),H).serve_forever()\n")
    try:
        docker("network", "create", RED)
        docker("run", "-d", "--name", UP, "--network", RED, "--network-alias", "core-api", "python:3.12-alpine", "python", "-c", stub)
        docker("run", "-d", "--name", GW, "--network", RED, "-p", "127.0.0.1::8443", "-e", "KONG_DATABASE=off",
               "-e", "KONG_DECLARATIVE_CONFIG=/kong/kong.yaml", "-e", "KONG_PROXY_LISTEN=0.0.0.0:8443 ssl http2",
               "-e", "KONG_ADMIN_LISTEN=off", "-e", "KONG_HEADERS=off", "-v", montaje, IMAGEN)
        puerto = docker("port", GW, "8443").stdout.strip().split(":")[-1]
        base = f"https://127.0.0.1:{puerto}"
        for _ in range(60):
            try:
                llamar(base + "/")
                break
            except Exception:
                time.sleep(1)
        st, h, b = llamar(base + "/api/v1/solicitudes/15", cabeceras={"X-Correlation-Id": "prueba-apim-0001"})
        cuerpo = json.loads(b or b"{}")
        ok(st == 200 and cuerpo.get("ruta") == "/api/v1/solicitudes/15", f"GET /api/v1/solicitudes/15 llega a core-api ({st})")
        ok(cuerpo.get("correlacion") == "prueba-apim-0001" and h.get("X-Correlation-Id") == "prueba-apim-0001",
           "X-Correlation-Id se propaga al upstream y vuelve al cliente")
        st2, h2, b2 = llamar(base + "/api/v1/panel")
        ok(st2 == 200 and len(json.loads(b2).get("correlacion") or "") >= 32, "sin X-Correlation-Id el gateway genera uno")
        ok("Strict-Transport-Security" in h and "Server" not in h, "HSTS añadido y cabecera Server retirada")
        ok(llamar(base + "/actuator/health")[0] == 404 and llamar(base + "/sim/core/socios/1")[0] == 404,
           "/actuator y /sim no son accesibles por el gateway (404)")
        ok(llamar(base + "/api/v1/solicitudes/15", "DELETE")[0] == 404, "un método fuera del contrato no se enruta (404)")
        ok(llamar(base + "/api/v1/solicitudes/15/documentos", "POST", b"x" * (13 * 1024 * 1024),
                  {"Content-Type": "application/octet-stream"})[0] == 413, "cuerpo de 13 MB rechazado (413)")
        codigos = [llamar(base + "/api/v1/auth/login", "POST", b"{}", {"Content-Type": "application/json"})[0] for _ in range(32)]
        ok(codigos[:30].count(200) == 30 and 429 in codigos[30:], f"límite de 30/min en /auth/login: 429 en la petición {codigos.index(429) + 1 if 429 in codigos else '—'}")
    finally:
        docker("rm", "-f", GW, UP)
        docker("network", "rm", RED)

print("API Manager: " + ("OK" if not fallas else f"{len(fallas)} falla(s)"))
sys.exit(1 if fallas else 0)
