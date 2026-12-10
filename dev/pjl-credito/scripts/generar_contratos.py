"""Contratos compartidos de PJL Crédito (SAD v7 §2 y §8.2, capa «6. Compartidos»).

Genera desde una sola definición:
  src/Shared/contracts/openapi-v1.yaml     contrato OpenAPI 3.1 de core-api
  src/Shared/contracts/src/index.ts        tipos de @pjl/shared-contracts
  y copia index.ts a las dos apps (su imagen Docker solo ve su carpeta):
  src/UIs/web/src/app/nucleo/contratos.ts, src/UIs/movil/src/contratos.ts
La prueba ContratoOpenApiTest de core-api exige que el YAML cubra todos los endpoints.
Uso: python3 scripts/generar_contratos.py [--verificar]   (--verificar: falla si algo cambió)
"""
import json, re, sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
VERIFICAR = "--verificar" in sys.argv
PERSONAL = "ASESOR, ANALISTA, RIESGO, COMITE, OPERACIONES, CARTERA, COBRANZA, ADMIN"
E = []  # (método, ruta, etiqueta, resumen, roles, cuerpo, código, cu/sd)


def e(m, r, t, s, roles, cuerpo=None, codigo="200", sd=""):
    E.append((m, r, t, s, roles, cuerpo, codigo, sd))


# Autenticación y soporte
e("post", "/auth/login", "Autenticación", "Ingreso: devuelve un JWT RS256", "público", "Login")
e("get", "/auth/yo", "Autenticación", "Datos de la sesión", "autenticado")
e("get", "/auth/demo", "Autenticación", "Cuentas de demostración (perfil simulador)", "público")
e("post", "/auth/recuperar", "Autenticación", "Pide el enlace para crear una clave nueva", "público", "Objeto", "202")
e("post", "/auth/recuperar/verificar", "Autenticación", "Comprueba el enlace", "público", "Objeto")
e("post", "/auth/recuperar/restablecer", "Autenticación", "Guarda la clave nueva", "público", "Objeto")
e("get", "/info/productos", "Información", "Productos publicados en la nube privada", "público")
e("get", "/info/agencias", "Información", "Agencias", "público")
e("get", "/info/avisos", "Información", "Avisos", "público")
e("post", "/info/simulacion", "Información", "Simulador de cuota", "público", "Objeto")
e("get", "/panel", "Web Trx", "Indicadores, KPI por etapa y alertas", PERSONAL)
e("get", "/catalogos/etapas", "Web Trx", "Etapas y subetapas del Value Stream", PERSONAL)
e("get", "/catalogos/productos", "Web Trx", "Tarifario vigente", PERSONAL)
e("get", "/core/socios/{cedula}", "Web Trx", "Prellenado: core bancario, ficha y LOPDP", PERSONAL)
# SD-01
e("get", "/solicitudes", "CU-01 Solicitud y captación", "Bandeja de solicitudes", PERSONAL)
e("post", "/solicitudes", "CU-01 Solicitud y captación", "CU-1.1 Recepción de solicitud", "ASESOR, ANALISTA, ADMIN", "Solicitud", "201", "SD-01")
e("get", "/solicitudes/{id}", "CU-01 Solicitud y captación", "Expediente completo", PERSONAL)
e("patch", "/solicitudes/{id}", "CU-05 Formalización y desembolso", "[cliente rechaza] Marca la solicitud como DESISTIDA", "ASESOR, ANALISTA, OPERACIONES, ADMIN", "Desistimiento", "200", "SD-05")
e("post", "/solicitudes/{id}/kyc", "CU-01 Solicitud y captación", "CU-1.2 KYC: cédula y datos contra el Registro Civil, listas PLA/FT", "ASESOR, ANALISTA, ADMIN", None, "200", "SD-01")
e("post", "/solicitudes/{id}/documentos", "CU-01 Solicitud y captación", "CU-1.3 Recolección documental (multipart: tipo, archivo)", "ASESOR, ANALISTA, ADMIN", "Documento", "200", "SD-01")
e("get", "/solicitudes/{id}/documentos/{idDocumento}/archivo", "CU-01 Solicitud y captación", "Descarga un documento del expediente digital", PERSONAL)
# SD-02
e("post", "/solicitudes/{id}/datos-internos", "CU-02 Recolección y consolidación", "CU-2.1 Validar datos internos (core)", "ANALISTA, ADMIN", None, "200", "SD-02")
e("post", "/solicitudes/{id}/datos-externos", "CU-02 Recolección y consolidación", "CU-2.2 y CU-2.3 (con LOPDP); encadena SD-03 y CU-4.1", "ANALISTA, ADMIN", None, "200", "SD-02")
# SD-04
e("post", "/decisiones/{id}/comite", "CU-04 Decisión crediticia", "CU-4.2 Deriva el caso al comité", "ANALISTA, RIESGO, ADMIN", "Derivacion", "200", "SD-04")
e("put", "/decisiones/{id}/comite/fallo", "CU-04 Decisión crediticia", "CU-4.2 Fallo del comité", "COMITE, ADMIN", "Fallo", "200", "SD-04")
e("put", "/decisiones/{id}/condiciones", "CU-04 Decisión crediticia", "CU-4.3 Define tasa, plazo, cupo y garantías", "ANALISTA, RIESGO, COMITE, ADMIN", "Condiciones", "200", "SD-04")
# SD-05
e("post", "/formalizaciones", "CU-05 Formalización y desembolso", "CU-5.1 [cliente acepta] Contrato, pagaré y garantías", "OPERACIONES, ADMIN", "Formalizacion", "200", "SD-05")
e("post", "/desembolsos", "CU-05 Formalización y desembolso", "CU-5.2 Acredita en el core y genera la tabla de amortización", "OPERACIONES, ADMIN", "Desembolso", "201", "SD-05")
# SD-06
e("get", "/cartera", "CU-06 Seguimiento y cobranza", "CU-6.1 Cartera activa (LST_CARTERA_ACTIVA)", PERSONAL)
e("get", "/cartera/{id}", "CU-06 Seguimiento y cobranza", "Detalle del crédito", PERSONAL)
e("post", "/cartera/{id}/pagos", "CU-06 Seguimiento y cobranza", "Pago en ventanilla", "OPERACIONES, CARTERA, COBRANZA, ADMIN", "Pago")
e("post", "/cartera/monitoreo", "CU-06 Seguimiento y cobranza", "CU-6.1 Monitoreo de cartera (también lo ejecuta el scheduler a diario)", "CARTERA, RIESGO, ADMIN")
e("post", "/cobranzas", "CU-06 Seguimiento y cobranza", "CU-6.2 Asigna el caso a un gestor", "CARTERA, ADMIN", "Asignacion", "201", "SD-06")
e("put", "/cobranzas/{id}", "CU-06 Seguimiento y cobranza", "CU-6.2 El gestor ejecuta la gestión", "COBRANZA, CARTERA, ADMIN", "Gestion", "200", "SD-06")
e("get", "/cobranzas/gestores", "CU-06 Seguimiento y cobranza", "Gestores de cobranza activos", PERSONAL)
e("get", "/cobranzas/visitas", "CU-06 Seguimiento y cobranza", "CU-6.2 Deudores con más de 90 días (LST_MORA_4M)", PERSONAL)
e("get", "/alertas", "CU-06 Seguimiento y cobranza", "Alertas tempranas abiertas", PERSONAL)
e("post", "/alertas/{id}/atencion", "CU-06 Seguimiento y cobranza", "Marca una alerta como atendida", "COBRANZA, CARTERA, RIESGO, ADMIN", None, "204")
e("get", "/provisiones", "CU-06 Seguimiento y cobranza", "CU-6.3 Provisiones del período", PERSONAL)
e("post", "/provisiones/calculo", "CU-06 Seguimiento y cobranza", "CU-6.3 Calcula PD × LGD × EAD (también a diario)", "CARTERA, RIESGO, ADMIN", "Objeto")
# Canal móvil
for m, r, s, c, cod in [
    ("get", "/movil/inicio", "Inicio del socio", None, "200"),
    ("get", "/movil/solicitudes", "Solicitudes del socio", None, "200"),
    ("get", "/movil/solicitudes/{id}", "Detalle de una solicitud propia", None, "200"),
    ("post", "/movil/solicitudes", "CU-1.1 Solicitud desde la app, con la firma LOPDP", "Objeto", "201"),
    ("patch", "/movil/solicitudes/{id}", "[cliente rechaza] El socio desiste", "Desistimiento", "200"),
    ("post", "/movil/solicitudes/{id}/kyc", "CU-1.2 KYC desde la app", None, "200"),
    ("post", "/movil/solicitudes/{id}/documentos", "CU-1.3 Documentos desde la app", "Documento", "200"),
    ("post", "/movil/solicitudes/{id}/envio", "Envía la solicitud: SD-02, SD-03 y CU-4.1", None, "200"),
    ("post", "/movil/solicitudes/{id}/aceptacion", "El socio acepta la oferta", None, "200"),
    ("get", "/movil/creditos/{id}", "Crédito del socio", None, "200"),
    ("post", "/movil/creditos/{id}/pagos", "Pago desde la app (débito en el core)", "Pago", "200"),
    ("get", "/movil/consentimientos", "Autorizaciones LOPDP", None, "200"),
    ("post", "/movil/consentimientos", "Firma la autorización LOPDP", "Objeto", "200"),
    ("post", "/movil/consentimientos/{id}/revocacion", "Revoca la autorización LOPDP", None, "200"),
]:
    e(m, r, "Canal móvil (socio)", s, "SOCIO", c, cod)

ESQUEMAS = {
    "Objeto": {"type": "object", "additionalProperties": True},
    "Error": {"type": "object", "description": "application/problem+json", "properties": {
        "type": {"type": "string"}, "title": {"type": "string"}, "status": {"type": "integer"}, "detail": {"type": "string"}, "codigo": {"type": "string"}}},
    "Login": {"type": "object", "required": ["usuario", "clave"], "properties": {
        "usuario": {"type": "string"}, "clave": {"type": "string", "format": "password"}, "app": {"type": "string", "enum": ["web", "movil"]}}},
    "Solicitud": {"type": "object", "required": ["cedula", "idProducto", "monto", "plazoMeses", "destino"], "properties": {
        "cedula": {"type": "string", "pattern": "^\\d{10}$"}, "idProducto": {"type": "integer"}, "monto": {"type": "number"},
        "plazoMeses": {"type": "integer"}, "destino": {"type": "string"}, "autorizacion": {"$ref": "#/components/schemas/Objeto"},
        "socio": {"$ref": "#/components/schemas/Objeto"}, "actividades": {"type": "array", "items": {"$ref": "#/components/schemas/Objeto"}},
        "situacion": {"$ref": "#/components/schemas/Objeto"}}},
    "Documento": {"type": "object", "required": ["tipo", "archivo"], "properties": {
        "tipo": {"type": "string", "enum": ["CEDULA", "ROL_PAGOS", "DECLARACION_SRI", "RUC_RISE", "PLANILLA_SERVICIO", "RESPALDO_GARANTIA", "CONTRATO", "PAGARE", "OTRO"]},
        "archivo": {"type": "string", "format": "binary"}}},
    "Desistimiento": {"type": "object", "required": ["estado"], "properties": {
        "estado": {"type": "string", "enum": ["DESISTIDA"]}, "motivo": {"type": "string"}}},
    "Derivacion": {"type": "object", "properties": {"motivo": {"type": "string"}}},
    "Fallo": {"type": "object", "required": ["dictamen", "motivo"], "properties": {
        "dictamen": {"type": "string", "enum": ["APROBADO", "RECHAZADO"]}, "motivo": {"type": "string", "minLength": 10},
        "acta": {"type": "string"}, "votosFavor": {"type": "integer"}, "votosContra": {"type": "integer"}}},
    "Condiciones": {"type": "object", "properties": {
        "montoAprobado": {"type": "number"}, "plazoMeses": {"type": "integer"},
        "tipoGarantia": {"type": "string", "enum": ["SOBRE_FIRMAS", "GARANTE_PERSONAL", "HIPOTECARIA", "PRENDARIA", "AHORRO_ENCAJE"]},
        "detalleGarantia": {"type": "string"}}},
    "Formalizacion": {"type": "object", "required": ["idSolicitud"], "properties": {
        "idSolicitud": {"type": "integer"}, "contratoFirmado": {"type": "boolean"}, "pagareFirmado": {"type": "boolean"},
        "garantiasConstituidas": {"type": "boolean"}}},
    "Desembolso": {"type": "object", "required": ["idSolicitud"], "properties": {"idSolicitud": {"type": "integer"}}},
    "Pago": {"type": "object", "properties": {"monto": {"type": "number"}}},
    "Asignacion": {"type": "object", "required": ["idCredito"], "properties": {
        "idCredito": {"type": "integer"}, "idGestor": {"type": "integer"}, "idAlerta": {"type": "integer"},
        "fase": {"type": "string", "enum": ["PREVENTIVA", "TEMPRANA", "JUDICIAL"]}, "observacion": {"type": "string"}}},
    "Gestion": {"type": "object", "required": ["accion", "resultado"], "properties": {
        "accion": {"type": "string", "enum": ["LLAMADA", "MENSAJE", "VISITA", "NOTIFICACION", "ACUERDO_PAGO", "DEMANDA"]},
        "resultado": {"type": "string", "enum": ["CONTACTADO", "NO_CONTACTADO", "PROMESA_PAGO", "PAGO_REALIZADO", "RENUENTE"]},
        "fechaCompromiso": {"type": "string", "format": "date"}, "montoCompromiso": {"type": "number"}, "observacion": {"type": "string"}}},
}

rutas = {}
for m, r, t, s, roles, cuerpo, codigo, sd in E:
    op = {"tags": [t], "summary": s, "description": f"Roles: {roles}." + (f" Diagrama: {sd}." if sd else "")}
    params = [{"name": p, "in": "path", "required": True, "schema": {"type": "integer" if p.startswith("id") else "string"}}
              for p in [x.strip("{}") for x in r.split("/") if x.startswith("{")]]
    if params:
        op["parameters"] = params
    if roles == "público":
        op["security"] = []
    if cuerpo:
        tipo = "multipart/form-data" if cuerpo == "Documento" else "application/json"
        op["requestBody"] = {"required": cuerpo not in ("Derivacion", "Condiciones"), "content": {tipo: {"schema": {"$ref": f"#/components/schemas/{cuerpo}"}}}}
    respuestas = {codigo: {"description": "Correcto"} if codigo == "204" else {"description": "Correcto", "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Objeto"}}}}}
    for c, d in (("401", "Sin sesión"), ("403", "Rol sin permiso"), ("409", "Estado no admite la acción"), ("422", "Regla de negocio")):
        if roles != "público" or c == "422":
            respuestas[c] = {"description": d, "content": {"application/problem+json": {"schema": {"$ref": "#/components/schemas/Error"}}}}
    op["responses"] = respuestas
    rutas.setdefault(r, {})[m] = op

doc = {
    "openapi": "3.1.0",
    "info": {"title": "PJL Crédito · core-api", "version": "1.0.0",
             "description": "Contrato de los Web Services de core-api (SAD v7, §2 «Capa de Componentes Compartidos» y §7.4). "
                            "Generado por scripts/generar_contratos.py; la prueba ContratoOpenApiTest verifica que cubre todos los endpoints."},
    "servers": [{"url": "/api/v1"}],
    "security": [{"jwt": []}],
    "paths": rutas,
    "components": {"securitySchemes": {"jwt": {"type": "http", "scheme": "bearer", "bearerFormat": "JWT (RS256)"}}, "schemas": ESQUEMAS},
}


ROLES = ["ASESOR", "ANALISTA", "RIESGO", "COMITE", "OPERACIONES", "CARTERA", "COBRANZA", "ADMIN", "SOCIO"]
ESTADOS = ["EN_PROCESO", "EN_COMITE", "APROBADA", "RECHAZADA", "DESEMBOLSADA", "DESISTIDA", "ANULADA"]
ESQUEMAS["Rol"] = {"type": "string", "enum": ROLES}
ESQUEMAS["EstadoSolicitud"] = {"type": "string", "enum": ESTADOS}
ESQUEMAS["Dictamen"] = {"type": "string", "enum": ["APROBADO", "SUJETO_VERIFICACION", "RECHAZADO"]}

SIMPLE = re.compile(r"^[A-Za-z_][A-Za-z0-9_-]*$")


def escalar(v):
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        return str(v)
    return json.dumps(v, ensure_ascii=False)


def clave(k):
    return k if SIMPLE.match(k) and k not in ("true", "false", "null", "yes", "no", "on", "off") else json.dumps(k, ensure_ascii=False)


def emitir(v, n=0):
    sp, out = "  " * n, []
    if isinstance(v, dict):
        for k, x in v.items():
            if isinstance(x, (dict, list)) and x:
                out.append(f"{sp}{clave(k)}:")
                out += emitir(x, n + 1)
            else:
                out.append(f"{sp}{clave(k)}: " + ("{}" if x == {} else "[]" if x == [] else escalar(x)))
    else:
        for x in v:
            if isinstance(x, (dict, list)) and x:
                sub = emitir(x, n + 1)
                out.append(f"{sp}- " + sub[0].lstrip())
                out += sub[1:]
            else:
                out.append(f"{sp}- " + ("{}" if x == {} else "[]" if x == [] else escalar(x)))
    return out


def tipo_ts(e):
    if "$ref" in e:
        return e["$ref"].rsplit("/", 1)[1]
    if "enum" in e:
        return " | ".join(json.dumps(x) for x in e["enum"])
    t = e.get("type")
    if t == "array":
        return f"{tipo_ts(e['items'])}[]"
    if t == "object":
        return "Record<string, unknown>"
    return {"integer": "number", "number": "number", "boolean": "boolean"}.get(t, "Blob | File" if e.get("format") == "binary" else "string")


def generar_ts():
    l = ["// @pjl/shared-contracts: tipos del contrato de core-api (openapi-v1.yaml).",
         "// Generado por scripts/generar_contratos.py: no editar a mano.", ""]
    for nombre, e in ESQUEMAS.items():
        if nombre == "Objeto":
            l.append("export type Objeto = Record<string, unknown>;")
        elif e.get("type") == "object":
            req = set(e.get("required", []))
            l.append(f"export interface {nombre} {{")
            if nombre == "Error":
                l[-1] = "export interface ProblemaApi {"
            for k, p in e.get("properties", {}).items():
                l.append(f"  {k}{'' if k in req else '?'}: {tipo_ts(p)};")
            l.append("}")
        else:
            l.append(f"export type {nombre} = {tipo_ts(e)};")
    l.append("export type RolPersonal = Exclude<Rol, 'SOCIO'>;".replace("'", '"'))
    l.append("")
    l.append("/** Operaciones de core-api: método y ruta relativos a /api/v1. */")
    l.append("export const OPERACIONES = {")
    for m, r, t, s, roles, cuerpo, codigo, sd in E:
        l.append(f"  {json.dumps(m.upper() + ' ' + r)}: {json.dumps(s, ensure_ascii=False)},")
    l.append("} as const;")
    l.append("export type Operacion = keyof typeof OPERACIONES;")
    return "\n".join(l) + "\n"


ARCHIVOS = {
    RAIZ / "src/Shared/contracts/openapi-v1.yaml":
        "# Contrato OpenAPI de core-api (SAD v7 §2 y §8). Generado por scripts/generar_contratos.py: no editar a mano.\n"
        + "\n".join(emitir(doc)) + "\n",
}
ts = generar_ts()
for destino in ("src/Shared/contracts/src/index.ts", "src/UIs/web/src/app/nucleo/contratos.ts", "src/UIs/movil/src/contratos.ts"):
    ARCHIVOS[RAIZ / destino] = ts if destino.startswith("src/Shared") else ts.replace(
        "// @pjl/shared-contracts:", "// Copia de @pjl/shared-contracts (src/Shared/contracts):", 1)

cambiados = []
for ruta, texto in ARCHIVOS.items():
    actual = ruta.read_text(encoding="utf-8") if ruta.exists() else None
    if actual != texto:
        cambiados.append(ruta.relative_to(RAIZ).as_posix())
        if not VERIFICAR:
            ruta.parent.mkdir(parents=True, exist_ok=True)
            ruta.write_text(texto, encoding="utf-8", newline="\n")
if VERIFICAR and cambiados:
    print("Contratos desactualizados; ejecuta python3 scripts/generar_contratos.py:", *cambiados, sep="\n  ")
    sys.exit(1)
print(f"{len(E)} operaciones · {len(ESQUEMAS)} esquemas · " + (", ".join(cambiados) if cambiados else "sin cambios"))
