#!/usr/bin/env python3
"""
Recorrido de punta a punta CU-01 → CU-06 contra el entorno de desarrollo (T04).

Usa la API real (core-api con perfil simulador + Oracle con los datos de 05_datos_prueba.sql):
    docker compose -f deployments/docker-compose/docker-compose.yaml up -d --build
    ./scripts/run-tests.sh e2e            (o: python3 tests/e2e/recorrido_cu01_cu06.py)

Cada corrida crea una solicitud y un crédito nuevos en la base de desarrollo. Solo biblioteca
estándar. Variables: CREDITO_API (por defecto http://localhost:8080), CREDITO_CLAVE_DEMO.
"""
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

API = os.environ.get("CREDITO_API", "http://localhost:8080").rstrip("/") + "/api/v1"
CLAVE = os.environ.get("CREDITO_CLAVE_DEMO", "Credito.2026")
SOCIO, OTRO_SOCIO = "1130181835", "1104244296"
PDF = b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n"

pasos = 0


def ok(texto):
    global pasos
    pasos += 1
    print(f"  ok  {texto}")


def falla(texto):
    print(f"FALLA {texto}", file=sys.stderr)
    sys.exit(1)


def llamar(metodo, ruta, token=None, cuerpo=None, cabeceras=None, multipart=None):
    """Devuelve (estado, json o texto). multipart = (campos, (nombre, archivo, bytes, mime))."""
    h = dict(cabeceras or {})
    datos = None
    if token:
        h["Authorization"] = f"Bearer {token}"
    if multipart:
        campos, (campo, archivo, contenido, mime) = multipart
        borde = uuid.uuid4().hex
        partes = [f'--{borde}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode() for k, v in campos.items()]
        partes.append(f'--{borde}\r\nContent-Disposition: form-data; name="{campo}"; filename="{archivo}"\r\n'
                      f"Content-Type: {mime}\r\n\r\n".encode() + contenido + b"\r\n")
        datos = b"".join(partes) + f"--{borde}--\r\n".encode()
        h["Content-Type"] = f"multipart/form-data; boundary={borde}"
    elif cuerpo is not None:
        datos = json.dumps(cuerpo).encode()
        h["Content-Type"] = "application/json"
    pet = urllib.request.Request(API + ruta, data=datos, headers=h, method=metodo)
    try:
        with urllib.request.urlopen(pet, timeout=60) as r:
            estado, texto = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        estado, texto = e.code, e.read().decode()
    except urllib.error.URLError as e:
        falla(f"No hay API en {API} ({e.reason}). Levanta el entorno de desarrollo primero.")
    try:
        return estado, json.loads(texto) if texto else None
    except ValueError:
        return estado, texto


def exigir(estado_esperado, respuesta, que):
    estado, cuerpo = respuesta
    if estado != estado_esperado:
        falla(f"{que}: se esperaba HTTP {estado_esperado} y llegó {estado}: {cuerpo}")
    return cuerpo


def login(usuario, app="web"):
    r = exigir(200, llamar("POST", "/auth/login", cuerpo={"usuario": usuario, "clave": CLAVE, "app": app}), f"login {usuario}")
    return r["token"]


def main():
    for flujo in (sys.stdout, sys.stderr):  # consolas de Windows en cp1252
        flujo.reconfigure(encoding="utf-8")
    print(f"Recorrido CU-01 → CU-06 contra {API}")
    socio, otro = login(SOCIO, "movil"), login(OTRO_SOCIO, "movil")
    asesor, comite, operaciones = login("dmaldonado"), login("ccarrion"), login("lburneo")
    cartera, cobranza = login("rceli"), login("ajaramillo")
    ok("login del socio y de seis roles del personal")

    # ---- CU-01 · Solicitud y captación (canal móvil, con balance completo: A5) ----
    productos = exigir(200, llamar("GET", "/info/productos"), "productos")["productos"]
    micro = next(p for p in productos if p["segmento"] == "MICROCREDITO" and not p["requiereAhorro"])
    sol = exigir(201, llamar("POST", "/movil/solicitudes", socio, {
        "idProducto": micro["id"], "monto": 1500, "plazoMeses": 12, "destino": "Capital de trabajo para el negocio",
        "esPep": False, "actividad": {"condicion": "COMERCIANTE", "empresa": "Tienda", "tiempoTrabajoMeses": 60, "sector": "COMERCIO"},
        "ingresos": {"principal": 1800, "conyuge": 0},
        "egresos": {"alimentacion": 300, "arriendo": 150, "servicios": 60, "transporte": 50, "deudas": 0},
        "ahorros": 800, "bienesInmuebles": 30000, "vehiculos": 5000, "deudas": 1000,
        "autorizacion": {"acepta": True, "actividadEconomica": "Comerciante"},
    }), "crear solicitud móvil")
    id_sol = sol["idSolicitud"]
    ok(f"CU-01 solicitud {sol['numero']} creada desde la app")

    exigir(404, llamar("GET", f"/movil/solicitudes/{id_sol}", otro), "otro socio ve la solicitud")
    exigir(404, llamar("POST", f"/movil/solicitudes/{id_sol}/envio", otro), "otro socio envía la solicitud")
    ok("aislamiento: otro socio recibe 404 al ver o enviar la solicitud")

    kyc = exigir(200, llamar("POST", f"/movil/solicitudes/{id_sol}/identidad", socio), "validar identidad")
    if kyc.get("resultado") != "APROBADO":
        falla(f"el KYC simulado no aprobó al socio de prueba: {kyc}")
    ok("CU-01 identidad validada (KYC)")
    for tipo in ["CEDULA", "PLANILLA_SERVICIO", "RUC_RISE"]:
        exigir(200, llamar("POST", f"/movil/solicitudes/{id_sol}/documentos", socio,
                           multipart=({"tipo": tipo}, ("archivo", f"{tipo.lower()}.pdf", PDF, "application/pdf"))), f"documento {tipo}")
    ok("CU-01 documentos obligatorios cargados")

    # ---- CU-02 / CU-03 · Datos internos, buró, score y dictamen ----
    ev = exigir(200, llamar("POST", f"/movil/solicitudes/{id_sol}/envio", socio), "enviar al motor")
    dictamen = (ev.get("resultado") or {}).get("dictamen")
    if dictamen not in ("APROBADO", "SUJETO_VERIFICACION"):
        falla(f"dictamen inesperado para un perfil sano: {ev}")
    ok(f"CU-02/03 motor ejecutado: dictamen {dictamen}")

    # ---- CU-04 · Decisión (comité si el motor lo derivó) ----
    exigir(403, llamar("POST", f"/solicitudes/{id_sol}/resolucion-comite", asesor,
                       {"dictamen": "APROBADO", "motivo": "El asesor no resuelve el comité"}), "asesor resuelve comité")
    if dictamen == "SUJETO_VERIFICACION":
        exigir(200, llamar("POST", f"/solicitudes/{id_sol}/resolucion-comite", comite,
                           {"dictamen": "APROBADO", "motivo": "Capacidad de pago verificada en el recorrido de pruebas"}), "comité")
        ok("CU-04 comité aprueba (el asesor recibe 403)")
    else:
        ok("CU-04 aprobación automática (el asesor no puede resolver comité: 403)")

    # ---- CU-05 · Aceptación, formalización y desembolso ----
    exigir(200, llamar("POST", f"/movil/solicitudes/{id_sol}/aceptacion", socio), "aceptar oferta")
    exigir(200, llamar("POST", f"/solicitudes/{id_sol}/formalizacion", operaciones,
                       {"contratoFirmado": True, "pagareFirmado": True, "garantiasConstituidas": True}), "formalizar")
    exigir(403, llamar("POST", f"/solicitudes/{id_sol}/desembolso", asesor), "asesor desembolsa")
    des = exigir(200, llamar("POST", f"/solicitudes/{id_sol}/desembolso", operaciones), "desembolsar")
    id_cred = des.get("idCredito")
    if not id_cred:
        falla(f"el desembolso no devolvió idCredito: {des}")
    estado = exigir(200, llamar("GET", f"/solicitudes/{id_sol}", operaciones), "expediente")["estado"]
    if estado != "DESEMBOLSADA":
        falla(f"la solicitud quedó en {estado} tras el desembolso")
    ok(f"CU-05 oferta aceptada, formalizada y desembolsada: crédito {id_cred} (el asesor recibe 403)")

    # ---- CU-06 · Seguimiento, pago idempotente, cobranza y provisiones ----
    cred = exigir(200, llamar("GET", f"/movil/creditos/{id_cred}", socio), "crédito del socio")
    exigir(404, llamar("GET", f"/movil/creditos/{id_cred}", otro), "otro socio ve el crédito")
    tabla = cred["tabla"]
    if not tabla or "pendienteConMora" not in tabla[0]:
        falla("la tabla de amortización no trae pendienteConMora (¿falta la migración 2026-12-07_pago_sugerido_con_mora?)")
    ok(f"CU-06 tabla de {len(tabla)} cuotas con pendienteConMora; otro socio recibe 404")

    cuota = tabla[0]["pendienteConMora"]
    clave = str(uuid.uuid4())
    p1 = exigir(200, llamar("POST", f"/movil/creditos/{id_cred}/pagos", socio, {"monto": cuota}, {"Idempotency-Key": clave}), "pago")
    p2 = exigir(200, llamar("POST", f"/movil/creditos/{id_cred}/pagos", socio, {"monto": cuota}, {"Idempotency-Key": clave}), "reintento")
    if not p1.get("idPago") or p1.get("idPago") != p2.get("idPago"):
        falla(f"el reintento con la misma Idempotency-Key registró otro pago: {p1} / {p2}")
    pagos = [q for q in exigir(200, llamar("GET", f"/cartera/{id_cred}", cartera), "detalle")["tabla"] if q["estado"] == "PAGADA"]
    if len(pagos) != 1:
        falla(f"se esperaba 1 cuota pagada y hay {len(pagos)}")
    ok("CU-06 pago de la primera cuota; el reintento con la misma clave no debita dos veces")
    exigir(404, llamar("POST", f"/movil/creditos/{id_cred}/pagos", otro, {"monto": 1}, {"Idempotency-Key": str(uuid.uuid4())}),
           "otro socio paga el crédito")
    ok("otro socio no puede pagar ese crédito (404)")

    exigir(200, llamar("POST", f"/cartera/{id_cred}/gestiones", cobranza,
                       {"accion": "LLAMADA", "resultado": "CONTACTADO", "observacion": "Recorrido de pruebas"}), "gestión")
    exigir(200, llamar("POST", "/cartera/monitoreo", cartera), "monitoreo")
    exigir(200, llamar("POST", "/provisiones/calculo", cartera, {}), "provisiones")
    exigir(200, llamar("GET", "/provisiones", cartera), "consulta de provisiones")
    exigir(403, llamar("GET", "/provisiones", cobranza), "cobranza consulta provisiones")
    ok("CU-06 gestión de cobranza, monitoreo y provisiones (cobranza no ve provisiones: 403)")

    print(f"OK: {pasos} pasos del recorrido CU-01 → CU-06")


if __name__ == "__main__":
    main()
