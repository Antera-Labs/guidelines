"""Los 15 flujos del crédito completo. Cada uno usa su propio socio, así que pueden correr a la vez.

Cuentas del personal: dmaldonado ASESOR · pespinosa ANALISTA · ccarrion COMITE · lburneo OPERACIONES · mcuenca
JEFE_AGENCIA · rceli CARTERA · ajaramillo COBRANZA · gcorrea CUMPLIMIENTO · jtandazo ASESOR (solo el bloqueo de acceso).
Los usuarios de los socios son sus cédulas sintéticas (database/05_datos_prueba.sql).
"""
from __future__ import annotations

import datetime as dt
import json
import re
import subprocess
import time
import urllib.request
from dataclasses import dataclass
from typing import Callable

from playwright.sync_api import expect

import pantallas_socio as app
import pantallas_trx as trx
from flujo_sad import codigo_dactilar, formulario, subir_documentos
from navegador_sad import comprobar
from sesiones import Persona, Sesiones

CONSUMO, NANOCREDITO = "620", "625"          # códigos del tarifario
CODIGO_ERRADO = "A0000A0000"
ACTA = "AC-NAV-001"


@dataclass
class Entorno:
    s: Sesiones
    intermediario: str
    buzon: str
    ml_contenedor: str


@dataclass
class Flujo:
    id: str
    nombre: str
    correr: Callable[[Entorno], None]
    solo: bool = False                       # cambia el estado común de la pila: no corre junto a otros


FLUJOS: list[Flujo] = []


def flujo(id_: str, nombre: str, solo: bool = False):
    def registrar(f):
        FLUJOS.append(Flujo(id_, nombre, f, solo))
        return f
    return registrar


def simulador(e: Entorno, cedula: str, recurso: str, cuerpo: dict) -> None:
    st, _ = e.s.api.llamar("PUT", f"{e.s.api.base}/sim/externos/{cedula}/{recurso}", cuerpo=cuerpo)
    if st != 200:
        raise RuntimeError(f"El simulador respondió {st} al preparar {recurso}")


def registro_civil(e: Entorno, metodo: str, cedula: str) -> None:
    urllib.request.urlopen(urllib.request.Request(f"{e.intermediario}/control/sin-codigo/{cedula}", method=metodo), timeout=10)


def hasta_evaluar(e: Entorno, cedula: str, producto: str, monto: float, plazo: int, situacion: dict) -> int:
    """El asesor crea, valida la identidad y carga documentos; el analista evalúa."""
    asesor = e.s.personal("dmaldonado")
    sid = trx.crear_solicitud(asesor, cedula, producto, monto, plazo, situacion)
    trx.validar_identidad(asesor, sid, codigo_dactilar(cedula))
    trx.subir_documentos(asesor, sid)
    trx.evaluar(e.s.personal("pespinosa"), sid)
    return sid


def formalizar_y_desembolsar(e: Entorno, sid: int, socio: Persona) -> None:
    """Pasos 6 a 11, iguales en los dos flujos felices."""
    trx.definir_condiciones(e.s.personal("pespinosa"), sid)
    app.aceptar_oferta(socio, sid)
    operaciones = e.s.personal("lburneo")
    trx.instrumentar(operaciones, sid)
    app.ve(socio, sid, "Listo para el desembolso")
    trx.desembolsar(operaciones, sid)
    comprobar("Operaciones no ve el botón de legalizar el pagaré",
              trx.boton(operaciones.page, "Legalizar el pagaré (cierre del día)").count() == 0)
    app.ve(socio, sid, "¡Tu crédito ya está en tu cuenta!")
    trx.legalizar(e.s.personal("mcuenca"), sid)
    comprobar("El Jefe de Agencia legaliza el pagaré después del desembolso", True)

    credito = operaciones.llamar("GET", f"/solicitudes/{sid}")[1]
    cartera = e.s.personal("rceli")
    pagina = cartera.ir(f"/cartera/{credito['idCredito']}")
    expect(pagina.locator(".exp-cab .insignia")).to_have_text("Vigente")
    expect(pagina.locator("table.tabla tbody tr")).to_have_count(int(credito["plazoAprobado"]))
    cartera.paso("Crédito vigente en cartera")
    inicio = socio.ir("/")
    expect(inicio.get_by_text(credito["numeroOperacion"]).first).to_be_visible()
    socio.paso("Crédito en Inicio")
    comprobar("Cartera ve el crédito vigente con su tabla completa y el socio lo ve en Inicio", True, credito["numeroOperacion"])


# ============================================================================ flujos felices
@flujo("A", "Feliz: aprobación automática")
def aprobacion_automatica(e: Entorno) -> None:
    cedula = "1147497067"
    socio, asesor = e.s.socio(cedula), e.s.personal("dmaldonado")
    app.llenar_solicitud(socio, "Consumo", 3000, 18, ingreso=2600, ahorros=6000)
    sid = app.firmar_y_enviar(socio)
    app.ve(socio, sid, "Verifica tu identidad")
    trx.validar_identidad(asesor, sid, codigo_dactilar(cedula))
    app.ve(socio, sid, "Sube tus documentos")
    trx.subir_documentos(asesor, sid)
    socio.ir(f"/solicitudes/{sid}")
    expect(socio.page.locator("ul.docs li.ok")).to_have_count(3)
    socio.paso("Tres documentos recibidos")
    trx.evaluar(e.s.personal("pespinosa"), sid)
    app.ve(socio, sid, "¡Tu solicitud fue preaprobada!")
    comprobar("La matriz aprueba $3.000 sin pasar por el comité y el socio lo ve", True)
    formalizar_y_desembolsar(e, sid, socio)


@flujo("B", "Feliz: aprobación por el comité")
def aprobacion_comite(e: Entorno) -> None:
    cedula = "1152165989"
    socio, asesor, analista = e.s.socio(cedula), e.s.personal("dmaldonado"), e.s.personal("pespinosa")
    sid = trx.crear_solicitud(asesor, cedula, CONSUMO, 25000, 60, trx.HOLGADO)
    app.ve(socio, sid, "Verifica tu identidad")
    trx.validar_identidad(asesor, sid, codigo_dactilar(cedula))
    app.ve(socio, sid, "Sube tus documentos")
    trx.subir_documentos(asesor, sid)
    trx.evaluar(analista, sid)
    app.ve(socio, sid, "En revisión del comité de crédito")
    trx.derivar_al_comite(analista, sid)
    comite = e.s.personal("ccarrion")
    trx.abrir(comite, sid)
    trx.fallar(comite, "Aprobar", ACTA, 25000, 60)
    trx.aviso(comite, "Fallo registrado: aprobado")
    comite.paso("Fallo registrado: aprobado")
    app.ve(socio, sid, "¡Tu solicitud fue preaprobada!")
    comprobar("El comité aprueba $25.000 con acta y votos, y el socio lo ve", True)
    formalizar_y_desembolsar(e, sid, socio)


# ============================================================================ identidad y cumplimiento
@flujo("1", "Código dactilar errado y desbloqueo")
def dactilar_errado(e: Entorno) -> None:
    cedula = "1156986877"
    asesor, socio, jefe = e.s.personal("dmaldonado"), e.s.socio(cedula), e.s.personal("mcuenca")
    e.s.prever(422, "/kyc")
    sid = trx.crear_solicitud(asesor, cedula, CONSUMO, 3000, 24, trx.HOLGADO)
    for i in range(1, 6):
        trx.enviar_codigo(asesor, CODIGO_ERRADO)
        expect(trx.error_accion(asesor)).to_contain_text("Se agotaron los intentos" if i == 5 else "no coincide con el Registro Civil")
    expect(asesor.page.locator("#codigoDactilarKyc")).to_have_count(0)
    asesor.paso("Intentos agotados")
    comprobar("Al quinto código errado el asesor ya no puede enviar otro", True)

    app.ve(socio, sid, "Verifica tu identidad")
    socio.page.get_by_label("Código dactilar (reverso de la cédula)").fill(codigo_dactilar(cedula))
    socio.page.get_by_role("button", name="Verificar mis datos").click()
    expect(socio.page.locator(".siguiente-paso .error-caja")).to_contain_text("Se agotaron los intentos")
    socio.paso("El código correcto tampoco pasa")
    comprobar("Con los intentos agotados tampoco pasa el código correcto, enviado por el socio", True)

    trx.abrir(jefe, sid)
    jefe.page.locator("#motivoDesbloqueo").fill("Corto")
    trx.boton(jefe.page, "Autorizar nuevos intentos").click()
    expect(trx.error_accion(jefe)).to_contain_text("mínimo 10 caracteres")
    jefe.page.locator("#motivoDesbloqueo").fill("Cédula física verificada en la agencia")
    jefe.paso("Desbloqueo con motivo")
    trx.boton(jefe.page, "Autorizar nuevos intentos").click()
    trx.aviso(jefe, "Nuevos intentos autorizados")
    trx.validar_identidad(asesor, sid, codigo_dactilar(cedula))
    app.ve(socio, sid, "Sube tus documentos")
    comprobar("El Jefe de Agencia desbloquea con un motivo válido y la identidad se aprueba", True)


@flujo("2", "Registro Civil sin código dactilar")
def registro_civil_sin_codigo(e: Entorno) -> None:
    cedula = "1133285526"
    asesor, socio = e.s.personal("dmaldonado"), e.s.socio(cedula)
    e.s.prever(502, "/kyc")
    sid = trx.crear_solicitud(asesor, cedula, CONSUMO, 3000, 24, trx.HOLGADO)
    registro_civil(e, "PUT", cedula)
    try:
        for _ in range(6):
            trx.enviar_codigo(asesor, codigo_dactilar(cedula))
            expect(trx.error_accion(asesor)).to_contain_text("El Registro Civil no devolvió el código dactilar del titular")
        asesor.paso("Registro Civil sin código")
    finally:
        registro_civil(e, "DELETE", cedula)
    estados = [r[0] for r in e.s.rechazos if "/kyc" in r[1]]
    comprobar("Seis respuestas 502 y ninguna gasta un intento", estados == [502] * 6
              and asesor.page.locator("#codigoDactilarKyc").count() == 1, str(estados))
    trx.validar_identidad(asesor, sid, codigo_dactilar(cedula))
    app.ve(socio, sid, "Sube tus documentos")
    comprobar("Cuando el Registro Civil vuelve a responder, la identidad se aprueba", True)


@flujo("3", "Coincidencia PLA/FT")
def coincidencia_plaft(e: Entorno) -> None:
    cedula = "1920674965"
    asesor, socio, cumplimiento = e.s.personal("dmaldonado"), e.s.socio(cedula), e.s.personal("gcorrea")
    e.s.prever(422, "/kyc")
    sid = trx.crear_solicitud(asesor, cedula, CONSUMO, 3000, 24, trx.HOLGADO)
    simulador(e, cedula, "listas", {"uafe": "NO_SATISFACTORIO"})
    try:
        trx.enviar_codigo(asesor, codigo_dactilar(cedula))
        expect(trx.titulo(asesor)).to_have_text("Solicitud bloqueada y derivada a Cumplimiento")
    finally:
        simulador(e, cedula, "listas", {})
    expect(asesor.page.locator(".exp-cab .insignia")).to_have_text("Bloqueada · Cumplimiento")
    asesor.paso("Bloqueada y derivada")

    bandeja = cumplimiento.ir("/solicitudes")
    bandeja.get_by_role("searchbox").fill(cedula)
    filas = bandeja.locator("table.solicitudes tbody tr.fila-link")
    bloqueada = filas.filter(has_text="Bloqueada · Cumplimiento")
    expect(bandeja.locator(".conteo")).to_be_visible()
    bandeja.locator("select[name=estado]").select_option("todas")
    expect(bloqueada).to_have_count(1)
    cumplimiento.paso("Bandeja de Cumplimiento con «Todas»")
    trx.abrir(cumplimiento, sid)
    expect(trx.titulo(cumplimiento)).to_have_text("Solicitud bloqueada y derivada a Cumplimiento")
    comprobar("Cumplimiento encuentra la solicitud bloqueada con el filtro «Todas» y la abre", True)

    app.ve(socio, sid, "Tu solicitud está en revisión")
    texto = socio.page.locator("body").inner_text().lower()
    delatan = [p for p in ("pla/ft", "uafe", "ofac", "onu", "coincidencia", "cumplimiento")
               if re.search(rf"\b{re.escape(p)}\b", texto)]
    comprobar("El socio no lee nada sobre listas de control ni Cumplimiento", not delatan, ", ".join(delatan))


# ============================================================================ decisiones de crédito
@flujo("4", "Sin autorización LOPDP")
def sin_autorizacion(e: Entorno) -> None:
    cedula = "1124053826"
    asesor, socio = e.s.personal("dmaldonado"), e.s.socio(cedula)
    e.s.prever(403, "/solicitudes")

    def solicitudes() -> int:
        return len(socio.llamar("GET", "/movil/solicitudes")[1])

    antes = solicitudes()
    trx.crear_solicitud(asesor, cedula, CONSUMO, 3000, 24, trx.HOLGADO, firma=False)
    expect(asesor.page.locator("form.hoja [role=alert]")).to_contain_text(re.compile("autorizaci[oó]n|consentimiento", re.I))
    asesor.paso("Web: sin autorización no se registra")
    comprobar("Web: sin la firma LOPDP se rechaza y no se registra la solicitud",
              "/solicitudes/nueva" in asesor.page.url and solicitudes() == antes)

    envios: list[str] = []
    socio.page.on("request", lambda r: envios.append(r.url) if r.method == "POST" and r.url.endswith("/movil/solicitudes") else None)
    app.llenar_solicitud(socio, "Consumo", 3000, 18, ingreso=2600, ahorros=6000)
    socio.page.get_by_role("button", name="Firmar y enviar solicitud").click()
    expect(socio.page.locator(".error-caja")).to_contain_text("necesitamos tu autorización")
    socio.paso("App: sin autorización no se envía")
    comprobar("App: sin la firma LOPDP no se envía ni se registra la solicitud", not envios and solicitudes() == antes)


@flujo("5", "Rechazo por mora propia")
def rechazo_mora(e: Entorno) -> None:
    cedula = "1122891029"
    sid = hasta_evaluar(e, cedula, CONSUMO, 3000, 24, trx.HOLGADO)
    analista = e.s.personal("pespinosa")
    expect(trx.titulo(analista)).to_have_text("Solicitud cerrada sin aprobación")
    expect(analista.page.locator("section.siguiente")).to_contain_text(re.compile("política.*mora", re.I))
    app.ve(e.s.socio(cedula), sid, "Tu solicitud no fue aprobada")
    comprobar("La mora vigente rechaza por política aunque los ingresos alcancen, y el socio lo ve", True)


@flujo("6", "Socio sin historial en el buró")
def sin_historial(e: Entorno) -> None:
    cedula = "1104244296"
    simulador(e, cedula, "buro/historial", {"existe": False})
    try:
        sid = hasta_evaluar(e, cedula, CONSUMO, 3000, 24, trx.HOLGADO)
    finally:
        simulador(e, cedula, "buro/historial", {"existe": True})
    analista = e.s.personal("pespinosa")
    expect(trx.titulo(analista)).to_have_text("Sujeto a verificación: derivar al comité")
    pagina = analista.page
    texto = pagina.locator("main").inner_text()
    comprobar("El expediente no pondera un buró que no existe", "PD del buró · 40 %" not in texto and "(60/40)" not in texto)
    pagina.locator("#tab-datos").click()
    fila = pagina.locator("#panel-datos tr").filter(has_text="Buró de crédito")
    puntajes = fila.locator("td.num").first.all_inner_texts()
    analista.paso("Datos y buró sin puntaje")
    comprobar("No aparece un score de buró inventado", all(p.strip() == "—" for p in puntajes), str(puntajes))
    app.ve(e.s.socio(cedula), sid, "En revisión del comité de crédito")


@flujo("7", "Contraoferta del Nanocrédito", solo=True)
def contraoferta(e: Entorno) -> None:
    cedula = "1118963113"
    api = e.s.api
    riesgo, admin = (api.login(u, e.s.clave) for u in ("mvaldivieso", "admin"))
    st, version = api.llamar("POST", "/parametros/ANTIGUEDAD_MINIMA_MESES/versiones", riesgo,
                             {"origen": "SINTETICO_UAT", "vigenteDesde": dt.date.today().isoformat(), "valor": 0, "idProducto": 25,
                              "motivo": "Prueba en navegador (sintético)"})
    if st != 201:
        raise RuntimeError(f"No se pudo proponer el parámetro de la contraoferta: {st} {version}")
    id_valor = version["idValor"]
    try:
        api.llamar("PUT", f"/parametros/versiones/{id_valor}/aprobacion", admin, {"decision": "APROBAR", "motivo": "Prueba en navegador"})
        sid = hasta_evaluar(e, cedula, NANOCREDITO, 150, 6, {"Sueldos": 300, "Gastos financieros": 135})
        expect(trx.titulo(e.s.personal("pespinosa"))).to_have_text("Validar expediente e instrumentar la operación")
        socio = e.s.socio(cedula)
        app.abrir_oferta(socio, sid)
        oferta = socio.page.get_by_role("dialog").inner_text()
        monto = float(re.search(r"Monto aprobado\s*\$\s?([\d.,]+)", oferta)[1].replace(",", ""))
        comprobar("El socio pidió $150 a 6 meses y recibe una oferta menor, a 3 meses", 50 <= monto < 150 and "3 meses" in oferta, f"${monto}")
        app.aceptar_oferta(socio, sid)
        comprobar("El socio acepta la contraoferta", True)
    finally:
        st, _ = api.llamar("PUT", f"/parametros/versiones/{id_valor}/retiro", admin, {"motivo": "Fin de la prueba en navegador"})
        comprobar("El parámetro sintético se retira al terminar", st == 200, str(st))


@flujo("8", "El comité rechaza")
def comite_rechaza(e: Entorno) -> None:
    cedula = "1133156024"
    sid = hasta_evaluar(e, cedula, CONSUMO, 25000, 60, trx.HOLGADO)
    trx.derivar_al_comite(e.s.personal("pespinosa"), sid)
    comite, socio = e.s.personal("ccarrion"), e.s.socio(cedula)
    trx.abrir(comite, sid)
    trx.fallar(comite, "Rechazar", acta="")
    expect(trx.error_accion(comite)).to_have_text(re.compile("Registra el número del acta"))
    estado = comite.llamar("GET", f"/solicitudes/{sid}")[1]["estado"]
    comprobar("Sin acta no se registra el fallo", estado == "EN_COMITE", estado)
    trx.fallar(comite, "Rechazar", ACTA)
    expect(trx.titulo(comite)).to_have_text("Solicitud cerrada sin aprobación")
    app.ve(socio, sid, "Tu solicitud no fue aprobada")
    comprobar("Con acta el comité rechaza y el socio lo ve", True)


@flujo("9", "El socio rechaza la oferta")
def socio_rechaza(e: Entorno) -> None:
    cedula = "1140874619"
    sid = hasta_evaluar(e, cedula, CONSUMO, 3000, 18, {"Sueldos": 2600})
    trx.definir_condiciones(e.s.personal("pespinosa"), sid)
    socio, operaciones = e.s.socio(cedula), e.s.personal("lburneo")
    app.abrir_oferta(socio, sid)
    socio.page.get_by_role("button", name="No me interesa esta oferta").click()
    expect(socio.page.locator("#t-sig")).to_have_text("Solicitud cerrada")
    socio.paso("Oferta rechazada")
    trx.abrir(operaciones, sid)
    expect(trx.titulo(operaciones)).to_have_text("Solicitud desistida")
    st, _ = operaciones.llamar("POST", "/desembolsos", {"idSolicitud": sid})
    comprobar("Operaciones no tiene cómo desembolsar una oferta rechazada", trx.boton(operaciones.page, "Desembolsar").count() == 0
              and st == 409, f"API {st}")


# ============================================================================ permisos y acceso
@flujo("10", "Un asesor no puede fallar por el comité")
def permisos_comite(e: Entorno) -> None:
    cedula = "1150342382"
    asesor, analista = e.s.personal("dmaldonado"), e.s.personal("pespinosa")
    # Se prepara por API: lo que se prueba aquí es el permiso, no la originación
    productos = asesor.llamar("GET", "/catalogos/productos")[1]
    consumo = next(p["idProducto"] for p in productos if p["codigo"] == CONSUMO)
    bienes = {"bienesInmuebles": 95000, "vehiculos": 18000}
    sid = asesor.llamar("POST", "/solicitudes", formulario(cedula, consumo, 25000, 60, True, 7800, bienes))[1]["idSolicitud"]
    asesor.llamar("POST", f"/solicitudes/{sid}/kyc", {"codigoDactilar": codigo_dactilar(cedula)})
    subir_documentos(e.s.api, asesor.token, sid)
    for paso in ("datos-internos", "datos-externos"):
        analista.llamar("POST", f"/solicitudes/{sid}/{paso}")
    trx.derivar_al_comite(analista, sid)

    pagina = asesor.ir("/comite")
    expect(pagina).not_to_have_url(re.compile("/comite"))
    asesor.paso("El asesor no entra al comité")
    comprobar("El asesor no entra a /comite", True, pagina.url)
    trx.abrir(asesor, sid)
    expect(pagina.get_by_text("Solo el comité de crédito registra esta resolución.")).to_be_visible()
    asesor.paso("Expediente en comité sin formulario")
    st, _ = asesor.llamar("PUT", f"/decisiones/{sid}/comite/fallo", {"dictamen": "APROBADO", "motivo": "Intento sin permiso", "acta": ACTA,
                                                                      "votosFavor": 3, "votosContra": 0, "montoAprobado": 25000, "plazo": 60})
    estado = analista.llamar("GET", f"/solicitudes/{sid}")[1]["estado"]
    comprobar("El asesor no ve el formulario y la API responde 403 a su sesión", pagina.locator("#acta").count() == 0 and st == 403
              and estado == "EN_COMITE", f"API {st}, estado {estado}")


def enlace_de_desbloqueo(buzon: str) -> str:
    """El enlace del aviso de bloqueo, leído del buzón de prueba de la pila."""
    limite = time.monotonic() + 20
    while time.monotonic() < limite:
        with urllib.request.urlopen(f"{buzon}/api/v1/messages?limit=20", timeout=10) as r:
            mensajes = json.load(r)["messages"]
        for m in mensajes:
            if "Bloqueamos tu acceso" in m["Subject"]:
                with urllib.request.urlopen(f"{buzon}/api/v1/message/{m['ID']}", timeout=10) as r:
                    enlace = re.search(r"https?://\S+/desbloquear#token=[\w-]{43}", json.load(r)["Text"])
                if enlace:
                    return enlace[0]
        time.sleep(0.5)
    raise AssertionError("No llegó el correo con el enlace de desbloqueo")


@flujo("11", "Bloqueo de acceso por claves erradas")
def bloqueo_acceso(e: Entorno) -> None:
    e.s.prever(401, "/auth/login")

    def tres_fallos_y_la_correcta(p: Persona, usuario: str) -> list[str]:
        """Los textos que ve quien falla tres veces y luego acierta."""
        p.ir("/ingreso")
        vistos = []
        for clave in ("Errada.2026-1", "Errada.2026-2", "Errada.2026-3", e.s.clave):
            with p.page.expect_response(lambda r: r.url.endswith("/auth/login")):
                e.s.completar_ingreso(p.page, p.socio, usuario, clave)
            error = p.page.locator("form p.error")
            expect(error).to_be_visible()
            vistos.append(error.inner_text())
        p.paso("La clave correcta tampoco entra")
        return vistos

    web = e.s.sin_sesion(socio=False)
    vistos = tres_fallos_y_la_correcta(web, "jtandazo")
    comprobar("Web: tras tres fallos no entra ni la clave correcta, con el mismo mensaje", len(set(vistos)) == 1, " | ".join(sorted(set(vistos))))

    cedula = "1941394312"
    movil = e.s.sin_sesion(socio=True)
    vistos = tres_fallos_y_la_correcta(movil, cedula)
    comprobar("App: tras tres fallos no entra ni la clave correcta, con el mismo mensaje", len(set(vistos)) == 1, " | ".join(sorted(set(vistos))))

    movil.page.goto(enlace_de_desbloqueo(e.buzon))
    expect(movil.page).to_have_url(re.compile(r"/desbloquear$"))
    comprobar("El enlace borra el token de la dirección al abrirse", True)
    movil.page.get_by_role("button", name="Desbloquear", exact=True).click()
    expect(movil.page.get_by_role("heading", name="Acceso desbloqueado")).to_be_visible()
    movil.paso("Acceso desbloqueado")
    movil.page.get_by_role("link", name="Ingresar").click()
    e.s.completar_ingreso(movil.page, True, cedula, e.s.clave)
    expect(movil.page.locator("nav[aria-label=Principal]").first).to_be_attached()
    movil.paso("Ingreso tras el desbloqueo")
    comprobar("Con el enlace del correo el socio desbloquea su acceso y entra con su clave", True)


# ============================================================================ respaldo del motor y cobranza
@flujo("12", "scoring-ml caído: respaldo GLM", solo=True)
def respaldo_glm(e: Entorno) -> None:
    subprocess.run(["docker", "stop", "-t", "2", e.ml_contenedor], check=True, capture_output=True, timeout=60)
    try:
        hasta_evaluar(e, "1149451815", CONSUMO, 3000, 18, {"Sueldos": 2600})
        analista = e.s.personal("pespinosa")
        modelo = analista.page.locator("dl div").filter(has=analista.page.get_by_text("Modelo", exact=True)).locator("dd").first
        expect(modelo).to_have_text("glm-kiss-v15")
        analista.paso("Modelo de respaldo")
        comprobar("Sin scoring-ml la evaluación termina con el modelo de respaldo", True, modelo.inner_text())
    finally:
        subprocess.run(["docker", "start", e.ml_contenedor], check=True, capture_output=True, timeout=60)


@flujo("13", "Cobranza: visita con promesa de pago")
def cobranza(e: Entorno) -> None:
    cedula = "1119656781"
    cartera, cobrador = e.s.personal("rceli"), e.s.personal("ajaramillo")
    e.s.prever(422, "/cobranzas/")
    credito = next(c["idCredito"] for c in cartera.llamar("GET", "/cartera")[1] if cedula in json.dumps(c))
    pagina = cartera.ir(f"/cartera/{credito}")
    gestiones = pagina.locator("ul.historial li").filter(has_not_text=re.compile("^Pago "))
    expect(pagina.locator("#gst")).to_be_visible()
    antes = gestiones.count()
    gestor = next(g for g in cartera.llamar("GET", "/cobranzas/gestores")[1] if g.get("usuario", "ajaramillo") == "ajaramillo")
    pagina.locator("#gst").select_option(label=gestor["nombreCompleto"])
    pagina.locator("#oba").fill("Visitar al socio en su domicilio")
    trx.boton(pagina, "Asignar a cobranza").click()
    trx.aviso(cartera, "Caso asignado al gestor de cobranza.")
    cartera.paso("Caso asignado")

    pagina = cobrador.ir(f"/cartera/{credito}")
    gestiones = pagina.locator("ul.historial li").filter(has_not_text=re.compile("^Pago "))
    pagina.locator("#acc").select_option("VISITA")
    pagina.locator("#res").select_option("PROMESA_PAGO")
    pagina.locator("#ob").fill("El socio ofrece ponerse al día")
    trx.boton(pagina, "Registrar gestión").click()
    expect(pagina.locator("p.aviso-error")).to_contain_text("Indica la fecha del compromiso de pago.")
    cobrador.paso("Promesa sin fecha rechazada")
    comprobar("Una promesa de pago sin fecha se rechaza", True)
    pagina.locator("#fc").fill((dt.date.today() + dt.timedelta(days=5)).isoformat())
    trx.boton(pagina, "Registrar gestión").click()
    trx.aviso(cobrador, "Gestión de cobranza registrada.")
    expect(gestiones.filter(has_text="El socio ofrece ponerse al día")).to_have_count(1)
    cobrador.paso("Visita registrada")
    comprobar("Con fecha, la visita se suma a las gestiones que ya tenía", gestiones.count() == antes + 1, f"{antes} → {gestiones.count()}")
