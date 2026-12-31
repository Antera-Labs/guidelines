"""Pruebas E2E de PJL Crédito contra el SAD v2.1.0 (Tabla 7.3 y SD-01 … SD-06).

Recorre la API real de core-api (con Oracle y scoring-ml) en el perfil «simulador» (dev/UAT):
  CU-01 consentimiento LOPDP (403), datos obligatorios (422), KYC (200 / 422 PLA/FT con bloqueo), documentos (201)
        desde la app del socio: simulación, 403 sin autorización y 201 en la etapa 1 (US-07)
  CU-02 datos internos y externos en paralelo; evento DatosConsolidados → SD-03 y CU-4.1
  CU-03 PD maestra 60/40, score, categoría y factores persistidos
  CU-04 zona gris: condiciones bloqueadas hasta el fallo; fallo con acta obligatoria
  CU-05 validar expediente, instrumentar, desembolsar (201), duplicado concurrente (409),
        legalización por el Jefe de Agencia (RBAC), desistimiento y bloqueo de desistidas
  CU-06 sin endpoints públicos de monitoreo ni de provisiones
  Nanocrédito (Producto 25) con parámetros de Oracle; seguridad 401/403.
Solo usa la biblioteca estándar. Uso:
  python3 tests/e2e/flujo_sad.py [--api http://localhost:8080] [--simulador-json ruta/core-bancario.json]
Sale con código 1 si alguna comprobación falla. No es una integración real: los sistemas externos son simuladores.
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import hashlib
import json
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
RESULTADOS: list[tuple[str, bool, str]] = []


def comprobar(nombre: str, ok: bool, detalle: str = "") -> bool:
    RESULTADOS.append((nombre, bool(ok), detalle))
    print(f"[{'OK ' if ok else 'FALLA'}] {nombre}" + (f" — {detalle}" if detalle else ""), flush=True)
    return ok


class Api:
    """Cliente de core-api. Las sesiones abiertas con `login` se mantienen vigentes: el token dura pocos minutos y las suites, más."""

    RENOVAR_S = 300

    def __init__(self, base: str):
        self.base = base.rstrip("/")
        self.sesiones: dict[str, dict] = {}
        self.candado = threading.RLock()

    def vigente(self, token: str) -> str:
        """El token actual de esa sesión. Un token que no salió de `login` (alterado, ajeno) se usa tal cual."""
        with self.candado:
            s = self.sesiones.get(token)
            if not s or time.monotonic() - s["desde"] < self.RENOVAR_S:
                return s["token"] if s else token
            if time.monotonic() - s["desde"] < s["dura"]:
                st, r = self.enviar("POST", "/auth/renovar", s["token"])   # una sesión revocada no se vuelve a abrir
            else:
                st, r = self.enviar("POST", "/auth/login", cuerpo=s["credenciales"])
            if st == 200:
                s.update(token=r["token"], desde=time.monotonic(), dura=r["expiraEn"])
            return s["token"]

    def llamar(self, metodo: str, ruta: str, token: str | None = None, cuerpo=None, multipart=None, cabeceras: dict | None = None):
        return self.enviar(metodo, ruta, self.vigente(token) if token else None, cuerpo, multipart, cabeceras)

    def enviar(self, metodo: str, ruta: str, token: str | None = None, cuerpo=None, multipart=None, cabeceras: dict | None = None):
        url = ruta if ruta.startswith("http") else f"{self.base}/api/v1{ruta}"
        cab = {"Accept": "application/json", **(cabeceras or {})}
        datos = None
        if token:
            cab["Authorization"] = f"Bearer {token}"
        if multipart is not None:
            limite = uuid.uuid4().hex
            partes = []
            for k, v in multipart.items():
                if isinstance(v, tuple):
                    nombre, contenido, mime = v
                    partes.append(f'--{limite}\r\nContent-Disposition: form-data; name="{k}"; filename="{nombre}"\r\n'
                                  f"Content-Type: {mime}\r\n\r\n".encode() + contenido + b"\r\n")
                else:
                    partes.append(f'--{limite}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode())
            datos = b"".join(partes) + f"--{limite}--\r\n".encode()
            cab["Content-Type"] = f"multipart/form-data; boundary={limite}"
        elif cuerpo is not None:
            datos = json.dumps(cuerpo).encode()
            cab["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=datos, method=metodo, headers=cab)
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                txt = r.read().decode() or "null"
                return r.status, json.loads(txt) if txt.strip() else None
        except urllib.error.HTTPError as e:
            txt = e.read().decode()
            try:
                return e.code, json.loads(txt) if txt else None
            except json.JSONDecodeError:
                return e.code, txt

    def login(self, usuario: str, clave: str, app: str = "web") -> str:
        credenciales = {"usuario": usuario, "clave": clave, "app": app}
        st, r = self.llamar("POST", "/auth/login", cuerpo=credenciales)
        if st != 200:
            raise RuntimeError(f"No se pudo iniciar sesión con {usuario}: {st} {r}")
        self.sesiones[r["token"]] = {"token": r["token"], "desde": time.monotonic(), "dura": r["expiraEn"], "credenciales": credenciales}
        return r["token"]


def revocar_autorizaciones(api: Api, token: str) -> None:
    """El socio revoca desde la app todas sus autorizaciones LOPDP vigentes."""
    for c in api.llamar("GET", "/movil/consentimientos", token)[1] or []:
        if c.get("revocado") in (None, "N", 0, False):
            api.llamar("POST", f"/movil/consentimientos/{c['idConsentimiento']}/revocacion", token)


# La firma nombra el texto que se leyó: leer_autorizacion la completa con la versión y la huella publicadas
FIRMA: dict = {"acepta": True}


def leer_autorizacion(api: Api) -> dict:
    """GET /textos/AUTORIZACION sin sesión; devuelve el texto."""
    st, texto = api.llamar("GET", "/textos/AUTORIZACION")
    if st != 200:
        raise RuntimeError(f"No se pudo leer el texto de la autorización: {st} {texto}")
    FIRMA.update(versionTexto=texto["version"], huellaTexto=texto["huella"])
    return texto


PDF = b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n"


def formulario(cedula: str, producto: int, monto: float, plazo: int, firma: bool, sueldo: float = 2600.0,
               activos: dict | None = None) -> dict:
    f = {
        "cedula": cedula, "idProducto": producto, "monto": monto, "plazoMeses": plazo, "destino": "Prueba E2E del SAD v2.1.0",
        "actividades": [{"condicion": "EMPLEADO_PUBLICO", "empresa": "Unidad educativa fiscal", "actividadEmpresa": "Docencia",
                         "sector": "SERVICIO", "afiliacion": "IESS", "tiempoTrabajoMeses": 48}],
        "situacion": {"sueldo": sueldo, "alimentacion": 220, "serviciosBasicos": 60, "transporte": 40, "educacion": 50,
                      "bancos": 1500, "efectivo": 300, **(activos or {})},
        "declaraciones": {"esPep": False, "declaraLicitud": True},
    }
    if firma:
        f["autorizacion"] = dict(FIRMA)
    return f


def codigo_dactilar(cedula: str) -> str:
    import hashlib, struct
    d = hashlib.sha256(f"PJL-SIM-RC|{cedula}".encode()).digest()
    b0, b1, i1, i2 = struct.unpack(">bbii", d[:10])
    return f"{chr(65 + abs(b0) % 26)}{abs(i1) % 10000:04d}{chr(65 + abs(b1) % 26)}{abs(i2) % 10000:04d}"


def subir_documentos(api: Api, token: str, id_sol: int) -> list[int]:
    codigos = []
    for tipo in ("CEDULA", "ROL_PAGOS", "PLANILLA_SERVICIO"):
        st, _ = api.llamar("POST", f"/solicitudes/{id_sol}/documentos", token,
                           multipart={"tipo": tipo, "archivo": (f"{tipo.lower()}.pdf", PDF, "application/pdf")})
        codigos.append(st)
    return codigos


def subir_firmados(api: Api, token: str, id_sol: int) -> list[int]:
    """CU-5.2: contrato y pagaré al expediente; sin ellos no se desembolsa ni se legaliza."""
    return [api.llamar("POST", f"/solicitudes/{id_sol}/documentos", token,
                       multipart={"tipo": tipo, "archivo": (f"{tipo.lower()}.pdf", PDF, "application/pdf")})[0]
            for tipo in ("CONTRATO", "PAGARE")]


def revisar_documentos(api: Api, token: str, id_sol: int) -> list[int]:
    """CU-1.3: una persona distinta de quien los cargó valida los documentos recibidos."""
    docs = (api.llamar("GET", f"/solicitudes/{id_sol}", token)[1] or {}).get("documentos") or []
    return [api.llamar("PUT", f"/solicitudes/{id_sol}/documentos/{d['idDocumento']}/revision", token, {"resultado": "VALIDADO"})[0]
            for d in docs if d.get("estado") == "RECIBIDO"]


def evaluar(api: Api, token: str, id_sol: int, espera: float = 60, paso: float = 0.25) -> tuple[int, dict]:
    """CU-2.2 y CU-2.3. La evaluación sigue en segundo plano: espera el dictamen en el expediente y devuelve sus indicadores."""
    st, r = api.llamar("POST", f"/solicitudes/{id_sol}/datos-externos", token)
    if st != 200 or (r or {}).get("resultado"):
        return st, (r or {}).get("resultado") or {}
    fin = time.time() + espera
    while time.time() < fin:
        e = api.llamar("GET", f"/solicitudes/{id_sol}", token)[1] or {}
        if e.get("dictamen"):
            matriz = [d for d in e.get("decisiones", []) if d.get("instancia") == "MATRIZ_AUTOMATICA"]
            return st, {
                "dictamen": e["dictamen"], "motivo": matriz[-1].get("motivo") if matriz else None, "score": e.get("score"),
                "categoria": e.get("categoriaRiesgo"), "pd": e.get("probabilidadDefault"), "pdInterna": e.get("pdInterna"),
                "pdBuro": e.get("pdBuro"), "tasaRaroc": e.get("tasaRaroc"), "modelo": e.get("modelo"), "factores": e.get("factores"),
                "detalle": e.get("detalleEvaluacion") or {},
                "filtros": {"edad": e.get("filtroEdad"), "capacidad": e.get("filtroCapacidadMinima"), "mora": e.get("filtroMoraVigente"),
                            "sobreendeudamiento": e.get("filtroSobreendeudamiento"), "listas": e.get("filtroListas")}}
        time.sleep(paso)
    return st, {}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--api", default="http://localhost:8080")
    ap.add_argument("--sim", help="URL de core-api para preparar los simuladores (/sim/**) cuando --api pasa por un WAF o "
                                  "gateway que, con razón, no publica /sim; por defecto, la misma --api")
    ap.add_argument("--simulador-json", default=str(RAIZ / "core-api/src/main/resources/simulador/core-bancario.json"))
    a = ap.parse_args()
    sim = (a.sim or a.api).rstrip("/")
    api = Api(a.api)

    # ---------------------------------------------------------------- sesiones por rol
    st, demo = api.llamar("GET", "/auth/demo")
    if st != 200:
        print(f"core-api no responde en {a.api}: {st}")
        return 2
    clave = demo["clave"]
    por_rol = {}
    for p in demo["personal"]:
        por_rol.setdefault(p["rol"], p["usuario"])
    t = {rol: api.login(u, clave) for rol, u in por_rol.items()}
    comprobar("Sesiones JWT RS256 para cada rol del personal", {"ASESOR", "ANALISTA", "COMITE", "OPERACIONES", "JEFE_AGENCIA", "CUMPLIMIENTO"} <= set(t),
              ", ".join(sorted(t)))

    # ---------------------------------------------------------------- textos públicos
    texto = leer_autorizacion(api)
    st, aviso = api.llamar("GET", "/textos/AVISO")
    comprobar("LOPDP: la autorización y el aviso de privacidad se leen sin sesión y su huella es la del contenido",
              st == 200 and all(hashlib.sha256(x["contenido"].encode()).hexdigest() == x["huella"] for x in (texto, aviso)), f"{st} {texto['version']}")

    # ---------------------------------------------------------------- seguridad básica
    st, _ = api.llamar("GET", "/solicitudes")
    comprobar("Sin token → 401", st == 401, str(st))
    st, _ = api.llamar("PUT", "/decisiones/1/comite/fallo", t["ASESOR"], {"dictamen": "APROBADO", "motivo": "x" * 12, "acta": "A"})
    comprobar("RBAC: un asesor no emite fallos del comité → 403", st == 403, str(st))
    for ruta in ("/cartera/monitoreo", "/provisiones/calculo"):
        st, _ = api.llamar("POST", ruta, t["ADMIN"], {})
        comprobar(f"CU-6.1/6.3 sin endpoint público: POST {ruta} no existe", st in (404, 405), str(st))

    # ---------------------------------------------------------------- socios de prueba
    cedulas = list(json.loads(Path(a.simulador_json).read_text(encoding="utf-8")).keys())
    sin_consent, con_consent = [], []
    for c in cedulas:
        st, r = api.llamar("GET", f"/core/socios/{c}", t["ASESOR"])
        if st == 200 and r.get("ficha"):
            (con_consent if r.get("consentimiento") else sin_consent).append(c)
    productos = api.llamar("GET", "/catalogos/productos", t["ASESOR"])[1]
    consumo = next(p for p in productos if p.get("segmento") == "CONSUMO" and float(p["montoMaximo"]) >= 25000)
    libres = sin_consent + con_consent
    socio_principal, socio_plaft, socio_desiste, socio_nano = libres[0], libres[1], libres[2], libres[3]

    # ---------------------------------------------------------------- CU-01 consentimiento → 403
    if sin_consent:
        st, r = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(sin_consent[0], consumo["idProducto"], 5000, 24, firma=False))
        comprobar("SD-01: sin consentimiento LOPDP vigente → 403", st == 403, f"{st} {(r or {}).get('codigo') if isinstance(r, dict) else r}")
    else:
        # Sin socios libres sin consentimiento (base ya usada por corridas anteriores): la socia de demostración
        # revoca sus autorizaciones desde la app, se prueba el 403 y las vuelve a firmar. Nunca se da por buena omitida.
        cedula_demo = "1145525752"
        t_demo = api.login(cedula_demo, clave, app="movil")
        revocar_autorizaciones(api, t_demo)
        try:
            st, r = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula_demo, consumo["idProducto"], 5000, 24, firma=False))
            comprobar("SD-01: sin consentimiento LOPDP vigente → 403 (tras revocar desde la app)", st == 403,
                      f"{st} {(r or {}).get('codigo') if isinstance(r, dict) else r}")
        finally:
            api.llamar("POST", "/movil/consentimientos", t_demo, FIRMA)

    # ---------------------------------------------------------------- CU-1.1 datos inválidos → 422 que nombra el dato
    completa = formulario(socio_principal, consumo["idProducto"], 5000, 24, firma=True)
    for caso, cambio, dato in (
            ("sin producto, monto ni plazo", {"idProducto": None, "monto": None, "plazoMeses": None}, "producto, monto, plazo"),
            ("cédula no válida", {"cedula": "1145525753"}, "cédula"),
            ("bien sin valor comercial", {"bienes": [{"tipo": "CASA", "descripcion": "Casa en Loja", "valorComercial": None}]}, "valor comercial"),
            ("valores fuera de catálogo", {"actividades": [{"condicion": "ASTRONAUTA"}], "referencias": [{"tipo": "VECINO", "nombre": "Luis Vega"}],
                                           "bienes": [{"tipo": "YATE", "descripcion": "Velero", "valorComercial": 9000}]},
             "condición laboral, tipo de referencia, tipo de bien"),
            ("montos que no son números", {"bienes": [{"tipo": "CASA", "descripcion": "Casa en Loja", "valorComercial": "mucho"}],
                                           "situacion": {"sueldo": "mil"}}, "valor comercial de los bienes, sueldo"),
            ("teléfono que no cabe", {"socio": {"telefono": "0" * 20}}, "teléfono del socio (máximo 15 caracteres)")):
        st, r = api.llamar("POST", "/solicitudes", t["ASESOR"], completa | cambio)
        detalle = str(r.get("detail")) if isinstance(r, dict) else str(r)
        comprobar(f"CU-1.1 {caso} → 422 con el error", st == 422 and dato in detalle, f"{st} {detalle}")

    # ---------------------------------------------------------------- CU-01 → CU-04 por la zona gris (monto sobre el umbral)
    st, sol = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(socio_principal, consumo["idProducto"], 25000, 60, firma=True, sueldo=7800,
                                                                  activos={"bienesInmuebles": 95000, "vehiculos": 18000}))
    comprobar("CU-1.1 POST /solicitudes con LOPDP → 201 con idSolicitud", st == 201 and sol.get("idSolicitud"), str(st))
    sid = sol["idSolicitud"]
    st, k = api.llamar("POST", f"/solicitudes/{sid}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(socio_principal)})
    comprobar("CU-1.2 KYC sin coincidencias → 200", st == 200 and k["resultado"] in ("APROBADO", "OBSERVADO"), f"{st} {k.get('resultado')}")
    codigos = subir_documentos(api, t["ASESOR"], sid)
    # El inmueble declarado respalda el crédito solo con su avalúo cargado y validado
    codigos.append(api.llamar("POST", f"/solicitudes/{sid}/documentos", t["ASESOR"], multipart={
        "tipo": "RESPALDO_GARANTIA", "garantia": "A13", "valorGarantia": "95000", "archivo": ("avaluo.pdf", PDF, "application/pdf")})[0])
    comprobar("CU-1.3 documentos y respaldo de la garantía → 201", all(c == 201 for c in codigos), str(codigos))
    exp = api.llamar("GET", f"/solicitudes/{sid}", t["ANALISTA"])[1] or {}
    ruta_doc = f"/solicitudes/{sid}/documentos/{exp['documentos'][0]['idDocumento']}/revision"
    roles = {x: api.llamar("PUT", ruta_doc, t[x], {"resultado": "VALIDADO"})[0] for x in ("ASESOR", "ADMIN")}
    sin_motivo = api.llamar("PUT", ruta_doc, t["ANALISTA"], {"resultado": "RECHAZADO"})[0]
    comprobar("CU-1.3 revisión de documentos: ASESOR y ADMIN → 403; rechazar sin observación → 422",
              set(roles.values()) == {403} and sin_motivo == 422, f"{roles} {sin_motivo}")
    codigos = revisar_documentos(api, t["ANALISTA"], sid)
    comprobar("CU-1.3 el analista valida los documentos que cargó el asesor → 200", codigos == [200] * 4, str(codigos))
    st, _ = api.llamar("POST", f"/solicitudes/{sid}/datos-internos", t["ANALISTA"])
    comprobar("CU-2.1 datos internos → 200", st == 200, str(st))
    inicio = time.perf_counter()
    st, res = evaluar(api, t["ANALISTA"], sid)
    ms = (time.perf_counter() - inicio) * 1000
    comprobar("CU-2.2/2.3 datos externos → 200 y SD-03 ejecutado tras el commit (DatosConsolidados)", st == 200 and res.get("dictamen"),
              f"{st} dictamen={res.get('dictamen')} en {ms:.0f} ms (extremo a extremo, no es la inferencia)")
    if res.get("pd") is not None and res.get("pdInterna") is not None and res.get("pdBuro") is not None:
        esperado = 0.60 * float(res["pdInterna"]) + 0.40 * float(res["pdBuro"])
        comprobar("CU-3 PD maestra = 0,60·PD interna + 0,40·PD buró", abs(esperado - float(res["pd"])) < 2e-5,
                  f"interna {res['pdInterna']} · buró {res['pdBuro']} · maestra {res['pd']}")
    comprobar("CU-3 score 0–1000, categoría A–E, RAROC y factores persistidos",
              0 <= int(res.get("score") or -1) <= 1000 and res.get("categoria") in list("ABCDE") and res.get("tasaRaroc") is not None
              and isinstance(res.get("factores"), list), f"score {res.get('score')} cat {res.get('categoria')} RAROC {res.get('tasaRaroc')} modelo {res.get('modelo')}")
    st, _ = api.llamar("POST", f"/solicitudes/{sid}/datos-externos", t["ANALISTA"])
    st2, exp = api.llamar("GET", f"/solicitudes/{sid}", t["ANALISTA"])
    matriz = [d for d in exp.get("decisiones", []) if d.get("instancia") == "MATRIZ_AUTOMATICA"]
    comprobar("Idempotencia SD-02/SD-03: repetir la consolidación no duplica la decisión", len(matriz) == 1, f"{st} decisiones MATRIZ={len(matriz)}")

    dictamen = res.get("dictamen")
    if dictamen == "SUJETO_VERIFICACION":
        st, r = api.llamar("PUT", f"/decisiones/{sid}/condiciones", t["ANALISTA"], {})
        comprobar("CU-4.3 condiciones bloqueadas hasta el fallo del comité → 409", st == 409, str(st))
        st, _ = api.llamar("POST", f"/decisiones/{sid}/comite", t["ANALISTA"], {"motivo": "Monto sobre el umbral automático."})
        comprobar("CU-4.2 derivación al comité → 200", st == 200, str(st))
        st, _ = api.llamar("PUT", f"/decisiones/{sid}/comite/fallo", t["COMITE"], {"dictamen": "APROBADO", "motivo": "Capacidad holgada y garantía suficiente."})
        comprobar("CU-4.2 fallo sin acta → 422", st == 422, str(st))
        st, _ = api.llamar("PUT", f"/decisiones/{sid}/comite/fallo", t["COMITE"],
                           {"dictamen": "APROBADO", "motivo": "Capacidad holgada y garantía suficiente.", "acta": "AC-E2E-001",
                            "votosFavor": 3, "votosContra": 0, "montoAprobado": 25000, "plazo": 60})
        comprobar("CU-4.2 fallo con acta, votos, monto y plazo → 200", st == 200, str(st))
        exp = api.llamar("GET", f"/solicitudes/{sid}", t["ANALISTA"])[1]
        comite = [d for d in exp.get("decisiones", []) if d.get("instancia") == "COMITE"]
        comprobar("tb_decision del comité con acta_comite, usuario_dec e id_evaluacion",
                  comite and comite[0].get("actaComite") == "AC-E2E-001" and comite[0].get("usuarioDec") and comite[0].get("idEvaluacion"),
                  json.dumps({k: comite[0].get(k) for k in ("actaComite", "usuarioDec", "idEvaluacion", "veredictoMaestro")} if comite else {}))
    if dictamen in ("SUJETO_VERIFICACION", "APROBADO"):
        st, _ = api.llamar("PUT", f"/decisiones/{sid}/condiciones", t["ANALISTA"], {"justificacion": "Condiciones E2E"})
        comprobar("CU-4.3 condiciones tras el dictamen final aprobado → 200", st == 200, str(st))
        def oferta() -> tuple:
            e = api.llamar("GET", f"/solicitudes/{sid}", t["ANALISTA"])[1]
            return tuple(e.get(k) for k in ("montoAprobado", "plazoAprobado", "cuotaMensual", "tipoGarantia"))

        seguro = (api.llamar("GET", f"/solicitudes/{sid}", t["ANALISTA"])[1] or {}).get("seguroDesgravamen")
        comprobar("CU-4.3 la oferta informa el seguro de desgravamen y, sin tasa de la cooperativa, no inventa un valor",
                  seguro == {"tasa": None, "valor": None, "origen": None, "debitado": False}, str(seguro))
        antes = oferta()
        st, r = api.llamar("PUT", f"/decisiones/{sid}/condiciones", t["ANALISTA"], {"plazoMeses": 1})
        comprobar("CU-4.3 cuota sobre la capacidad de pago → 422 con el monto máximo, y conserva la oferta anterior",
                  st == 422 and "supera la capacidad de pago" in str(r) and all(antes) and oferta() == antes, f"{st} {r.get('detail')} · oferta {antes}")
        roles = {x: api.llamar("PUT", f"/decisiones/{sid}/condiciones", t[x], {})[0] for x in ("RIESGO", "COMITE", "ADMIN")}
        comprobar("CU-4.3 solo el analista define las condiciones: Riesgo, Comité y Administración → 403",
                  set(roles.values()) == {403} and oferta() == antes, str(roles))
        # -------------------------------------------------------- CU-05
        st, exp_val = api.llamar("POST", "/formalizaciones/validar", t["OPERACIONES"], {"idSolicitud": sid})
        comprobar("CU-5.1 POST /formalizaciones/validar → 200", st == 200, str(st))
        firma = {"idSolicitud": sid, "version": (exp_val or {}).get("versionOferta") or 1,
                 "contratoFirmado": True, "pagareFirmado": True, "garantiasConstituidas": False,
                 "pendientesGarantia": "Inscripción de la prenda en el registro mercantil", "tipoOperacion": "NUEVA"}
        st, r = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], firma)
        st_d, _ = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid})
        comprobar("CU-5.2 firmas sin confirmar contra la cédula → 422, y no se puede desembolsar",
                  st == 422 and "cédula" in str(r) and st_d in (409, 422), f"{st} {st_d}")
        st, r = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], firma | {"firmasValidadas": True})
        comprobar("CU-5.2 instrumentar con pendientes de garantía registrados → 200", st == 200, str(st))
        st, r = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid})
        comprobar("CU-5.3 sin contrato y pagaré en el expediente → 409 FALTA_DOCUMENTO",
                  st == 409 and (r or {}).get("codigo") == "FALTA_DOCUMENTO", f"{st} {(r or {}).get('codigo')}")
        codigos = subir_firmados(api, t["ASESOR"], sid)
        comprobar("CU-5.2 contrato y pagaré cargados → 201", codigos == [201, 201], str(codigos))
        with cf.ThreadPoolExecutor(2) as ex:
            codigos = sorted(f.result()[0] for f in [ex.submit(api.llamar, "POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid}) for _ in range(2)])
        comprobar("CU-5.3 desembolso concurrente: uno 201 y el duplicado 409", codigos == [201, 409], str(codigos))
        st, _ = api.llamar("PUT", f"/desembolsos/{sid}/legalizacion", t["OPERACIONES"])
        comprobar("RBAC CU-5.3: operaciones no legaliza el pagaré → 403", st == 403, str(st))
        st, _ = api.llamar("PUT", f"/desembolsos/{sid}/legalizacion", t["JEFE_AGENCIA"])
        comprobar("CU-5.3 el Jefe de Agencia legaliza el pagaré → 200", st == 200, str(st))
        st, _ = api.llamar("PUT", f"/desembolsos/{sid}/legalizacion", t["JEFE_AGENCIA"])
        comprobar("CU-5.3 legalizar dos veces → 422", st == 422, str(st))
    else:
        comprobar(f"Flujo de aprobación (dictamen {dictamen})", False, "el caso de prueba no llegó a aprobarse; revisar los datos")

    # ---------------------------------------------------------------- KYC con coincidencia PLA/FT → 422 y BLOQUEADA
    st, s2 = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(socio_plaft, consumo["idProducto"], 3000, 24, firma=True))
    sid2 = s2["idSolicitud"]
    api.llamar("PUT", f"{sim}/sim/externos/{socio_plaft}/listas", cuerpo={"uafe": "NO_SATISFACTORIO"})
    try:
        st, r = api.llamar("POST", f"/solicitudes/{sid2}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(socio_plaft)})
        estado = api.llamar("GET", f"/solicitudes/{sid2}", t["ASESOR"])[1].get("estado")
        comprobar("CU-1.2 coincidencia PLA/FT → 422, BLOQUEADA y derivada a Cumplimiento",
                  st == 422 and estado == "BLOQUEADA" and (r or {}).get("derivadaA") == "CUMPLIMIENTO", f"{st} estado={estado}")
    finally:
        api.llamar("PUT", f"{sim}/sim/externos/{socio_plaft}/listas", cuerpo={})

    # ------------------------------------------- canal del socio (US-07): simular, firmar y solicitar; PLA/FT → 422
    cedula_socia = "1145525752"
    try:
        t_socio = api.login(cedula_socia, clave, app="movil")
    except RuntimeError as e:
        t_socio = None
        comprobar("App del socio: sesión del socio de demostración", False, str(e))
    if t_socio:
        pedido = {"idProducto": consumo["idProducto"], "monto": 1500, "plazoMeses": 12}
        st, r = api.llamar("POST", "/info/simulacion", cuerpo=pedido)
        comprobar("App del socio: la simulación da la cuota sin iniciar sesión → 200", st == 200 and r["cuota"] > 0,
                  f"{st} cuota {(r or {}).get('cuota')}")

        pedido |= {"destino": "Prueba E2E canal móvil", "declaraLicitud": True, "ingresos": {"principal": 1800}, "egresos": {"alimentacion": 200},
                   "actividad": {"condicion": "EMPLEADO_PRIVADO", "empresa": "Comercial E2E", "sector": "COMERCIO",
                                 "tiempoTrabajoMeses": 36}}
        antes = len(api.llamar("GET", "/movil/solicitudes", t_socio)[1])
        revocar_autorizaciones(api, t_socio)
        st, r = api.llamar("POST", "/movil/solicitudes", t_socio, pedido | {"autorizacion": {"acepta": False}})
        despues = len(api.llamar("GET", "/movil/solicitudes", t_socio)[1])
        comprobar("App del socio: sin firmar la autorización LOPDP → 403 y no se registra la solicitud",
                  st == 403 and r.get("codigo") == "SIN_CONSENTIMIENTO_LOPDP" and despues == antes,
                  f"{st} {(r or {}).get('codigo')} · solicitudes {antes} → {despues}")

        st, r = api.llamar("POST", "/movil/solicitudes", t_socio, pedido | {"autorizacion": FIRMA, "declaraLicitud": None})
        despues = len(api.llamar("GET", "/movil/solicitudes", t_socio)[1])
        comprobar("App del socio: sin declarar la licitud de los fondos → 422 y no se registra la solicitud",
                  st == 422 and "origen lícito" in str(r) and despues == antes, f"{st} · solicitudes {antes} → {despues}")

        st, sm = api.llamar("POST", "/movil/solicitudes", t_socio, pedido | {"autorizacion": FIRMA})
        propia = api.llamar("GET", f"/movil/solicitudes/{sm['idSolicitud']}", t_socio)[1] if st == 201 else {}
        comprobar("App del socio: firma y envía → 201, y ve su solicitud en la etapa 1",
                  st == 201 and propia.get("idEtapa") == 1 and propia.get("canal") == "MOVIL",
                  f"{st} etapa {propia.get('idEtapa')} · {propia.get('subetapa')}")
        if st == 201:
            api.llamar("PUT", f"{sim}/sim/externos/{cedula_socia}/listas", cuerpo={"uafe": "NO_SATISFACTORIO"})
            try:
                st, r = api.llamar("POST", f"/movil/solicitudes/{sm['idSolicitud']}/kyc", t_socio, {"codigoDactilar": codigo_dactilar(cedula_socia)})
                r = r or {}
                comprobar("App del socio: PLA/FT → 422 REVISION_CUMPLIMIENTO, sin detalle de listas",
                          st == 422 and r.get("codigo") == "REVISION_CUMPLIMIENTO" and "listas" not in r and "derivadaA" not in r,
                          f"{st} {r.get('codigo')}")
            finally:
                api.llamar("PUT", f"{sim}/sim/externos/{cedula_socia}/listas", cuerpo={})

    # ---------------------------------------------------------------- desistimiento y bloqueo del desembolso
    st, s3 = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(socio_desiste, consumo["idProducto"], 3000, 24, firma=True))
    sid3 = s3["idSolicitud"]
    st, r = api.llamar("PATCH", f"/solicitudes/{sid3}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "El socio rechazó las condiciones."})
    comprobar("SD-05 PATCH /solicitudes/{id} DESISTIDA → 200", st == 200 and r.get("estado") == "DESISTIDA", str(st))
    st, _ = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid3})
    comprobar("CU-5.3 una solicitud desistida no se desembolsa → 409", st == 409, str(st))

    # ---------------------------------------------------------------- Nanocrédito (Producto 25, parámetros de Oracle)
    st, s4 = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(socio_nano, 25, 300, 4, firma=True, sueldo=900))
    sid4 = s4["idSolicitud"]
    api.llamar("POST", f"/solicitudes/{sid4}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(socio_nano)})
    subir_documentos(api, t["ASESOR"], sid4)
    revisar_documentos(api, t["ANALISTA"], sid4)
    api.llamar("POST", f"/solicitudes/{sid4}/datos-internos", t["ANALISTA"])
    st, rn = evaluar(api, t["ANALISTA"], sid4)
    comprobar("Nanocrédito v2: motor híbrido 60/40 con parámetros de Oracle", rn.get("modelo") == "nano-digital-v2-h6040"
              and abs(0.6 * float(rn["pdInterna"]) + 0.4 * float(rn["pdBuro"]) - float(rn["pd"])) < 2e-5,
              f"modelo {rn.get('modelo')} pd {rn.get('pd')}")
    eleg = ((rn.get("detalle") or {}).get("elegibilidad") or {})
    comprobar("Nanocrédito v2: antigüedad mínima sin parametrizar → zona gris (no se inventa el parámetro)",
              eleg.get("antiguedadMinima") != "NO_PARAMETRIZADA" or rn.get("dictamen") in ("SUJETO_VERIFICACION", "RECHAZADO"),
              f"dictamen {rn.get('dictamen')} · antigüedad {eleg.get('antiguedadMinima')}")

    fallas = [n for n, ok, _ in RESULTADOS if not ok]
    print(f"\n{len(RESULTADOS) - len(fallas)}/{len(RESULTADOS)} comprobaciones correctas")
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
