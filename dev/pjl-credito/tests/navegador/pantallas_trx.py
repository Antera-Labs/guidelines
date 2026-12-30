"""Acciones del personal en web-trx, por etiqueta y texto visible. Cada una espera el resultado en la pantalla."""
from __future__ import annotations

import re

from playwright.sync_api import Locator, Page, expect

from flujo_sad import PDF
from sesiones import Persona

DOCUMENTOS = ("CEDULA", "PLANILLA_SERVICIO", "ROL_PAGOS")
# Los mismos datos que tests/e2e/flujo_sad.py: sueldo, gastos y bienes de un caso con capacidad holgada
GASTOS = {"Alimentación": 220, "Servicios básicos": 60, "Transporte": 40, "Educación": 50, "Bancos": 1500, "Efectivo": 300}
HOLGADO = {"Sueldos": 7800, "Bienes inmuebles": 95000, "Vehículos": 18000}


def boton(page: Page, texto: str, exacto: bool = True) -> Locator:
    return page.get_by_role("button", name=texto, exact=exacto)


def titulo(p: Persona) -> Locator:
    """Encabezado de «Siguiente paso» del expediente."""
    return p.page.locator("#sig-titulo")


def error_accion(p: Persona) -> Locator:
    return p.page.locator(".error-accion")


def aviso(p: Persona, texto: str) -> None:
    expect(p.page.locator(".avisos .aviso").filter(has_text=texto).first).to_be_visible()


def abrir(p: Persona, sid: int) -> Page:
    """Abre (o recarga) el expediente: así ve lo que hizo otra cuenta."""
    page = p.ir(f"/solicitudes/{sid}")
    expect(titulo(p)).to_be_visible()
    return page


def crear_solicitud(p: Persona, cedula: str, producto: str, monto: float, plazo: int, situacion: dict, firma: bool = True) -> int | None:
    """Los 8 pasos de «Nueva solicitud». Devuelve el id; None si no se registró (sin firma LOPDP)."""
    page = p.ir("/solicitudes/nueva")
    siguiente = boton(page, "Siguiente")
    encabezado = page.locator("#paso-titulo")

    page.locator("#cedula").fill(cedula)
    boton(page, "Buscar en el core").click()
    expect(page.get_by_text("meses de antigüedad")).to_be_visible()
    # El código 620 es Consumo y el 625 Nanocrédito: no se repiten en el tarifario
    opcion = page.locator("#producto option").filter(has_text=re.compile(rf"^\s*{producto} ·")).first
    page.locator("#producto").select_option(value=opcion.get_attribute("value"))
    page.locator("#monto").fill(str(monto))
    page.locator("#plazo").fill(str(plazo))
    page.locator("#destino").fill("Prueba visual del crédito completo")
    p.paso("Nueva solicitud: crédito y socio")
    siguiente.click()

    expect(encabezado).to_contain_text("2 ·")
    p.paso("Nueva solicitud: paso 2")
    siguiente.click()
    expect(encabezado).to_contain_text("3 ·")
    page.locator("#cond0").select_option("EMPLEADO_PUBLICO")
    page.locator("#emp0").fill("Unidad educativa fiscal")
    page.locator("#act0").fill("Docencia")
    page.locator("#sec0").select_option("SERVICIO")
    page.locator("#tt0").fill("48")
    page.locator("#af0").select_option("IESS")
    p.paso("Nueva solicitud: actividad económica")
    siguiente.click()

    expect(encabezado).to_contain_text(re.compile("[45] ·"))
    if "4 ·" in encabezado.inner_text():     # socio casado o en unión libre
        page.locator("#cap").fill("Prueba Sintética")
        page.locator("#cno").fill("Cónyuge")
        p.paso("Nueva solicitud: cónyuge")
        siguiente.click()
    expect(encabezado).to_contain_text("5 ·")
    p.paso("Nueva solicitud: paso 5")
    siguiente.click()
    expect(encabezado).to_contain_text("6 ·")
    p.paso("Nueva solicitud: paso 6")
    siguiente.click()
    expect(encabezado).to_contain_text("7 ·")
    for campo, valor in {**GASTOS, **situacion}.items():
        fila = page.locator("label.fila-num").filter(has=page.get_by_text(campo, exact=True))
        fila.locator("input").fill(str(valor))
    p.paso("Nueva solicitud: situación patrimonial")
    siguiente.click()

    expect(encabezado).to_contain_text("8 ·")
    page.locator("input[name=lic]").check()
    if firma:
        page.locator("input[name=aut]").check()
    p.paso("Nueva solicitud: autorización LOPDP")
    boton(page, "Registrar solicitud").click()
    if not firma:
        return None
    page.wait_for_url(re.compile(r"/solicitudes/\d+$"))
    expect(titulo(p)).to_have_text(re.compile("Validar identidad"))
    p.paso("Solicitud registrada")
    return int(page.url.rsplit("/", 1)[1])


def enviar_codigo(p: Persona, codigo: str) -> None:
    p.page.locator("#codigoDactilarKyc").fill(codigo)
    with p.page.expect_response(lambda r: r.url.endswith("/kyc") and r.request.method == "POST"):
        boton(p.page, "Validar identidad").click()


def validar_identidad(p: Persona, sid: int, codigo: str) -> None:
    abrir(p, sid)
    enviar_codigo(p, codigo)
    expect(titulo(p)).to_have_text(re.compile("Recolección documental"))
    p.paso("Identidad validada")


def subir_documentos(p: Persona, sid: int) -> None:
    page = abrir(p, sid)
    page.locator("#tab-documentos").click()
    for tipo in DOCUMENTOS:
        page.locator("#tipo-doc").select_option(tipo)
        page.locator("#archivo").set_input_files({"name": f"{tipo.lower()}.pdf", "mimeType": "application/pdf", "buffer": PDF})
        boton(page, "Subir al expediente").click()
        # Por nombre: la lista vacía ya tiene una fila
        expect(page.locator("ul.documentos li").filter(has_text=f"{tipo.lower()}.pdf")).to_have_count(1)
    p.paso("Documentos cargados")


def evaluar(p: Persona, sid: int) -> None:
    """Datos internos y externos; el sistema encadena score y matriz. Termina cuando cambia el siguiente paso."""
    page = abrir(p, sid)
    boton(page, "Validar datos internos").click()
    externos = boton(page, "Validar datos externos y calcular el score")
    expect(externos).to_be_visible()
    externos.click()
    expect(titulo(p)).not_to_have_text(re.compile("Validar datos|Recolección"), timeout=45_000)
    p.paso("Resultado de la evaluación")


def derivar_al_comite(p: Persona, sid: int) -> None:
    page = abrir(p, sid)
    page.locator("#mdc").fill("Dictamen de la matriz: requiere decisión del comité")
    boton(page, "Derivar al comité").click()
    expect(titulo(p)).to_have_text("Resolución del comité")
    p.paso("Derivada al comité")


def fallar(p: Persona, dictamen: str, acta: str, monto: float | None = None, plazo: int | None = None) -> None:
    """Llena y envía la resolución en el expediente abierto. `dictamen`: Aprobar o Rechazar."""
    page = p.page
    page.locator("label.opcion").filter(has_text=dictamen).click()
    if monto:
        page.locator("#montoComite").fill(str(monto))
        page.locator("#plazoComite").fill(str(plazo))
    page.locator("#motivo").fill("Capacidad de pago y garantía revisadas en sesión.")
    page.locator("#acta").fill(acta)
    page.locator("#vf").fill("3")
    page.locator("#vc").fill("0")
    p.paso(f"Comité: {dictamen} {'con' if acta else 'sin'} acta")
    boton(page, "Registrar aprobación" if dictamen == "Aprobar" else "Registrar rechazo").click()


def definir_condiciones(p: Persona, sid: int) -> None:
    page = abrir(p, sid)
    expect(titulo(p)).to_have_text("Definir condiciones crediticias")
    boton(page, "Definir condiciones").click()
    expect(titulo(p)).to_have_text("Validar expediente e instrumentar la operación")
    p.paso("Condiciones definidas")


def instrumentar(p: Persona, sid: int) -> None:
    page = abrir(p, sid)
    boton(page, "CU-5.1 Validar expediente").click()
    aviso(p, "Expediente validado.")
    for casilla in ("c", "p", "fc", "g"):
        page.locator(f"form.checks input[name={casilla}]").check()
    p.paso("Firmas confirmadas")
    boton(page, "Validar expediente y registrar firmas").click()
    expect(titulo(p)).to_have_text("Listo para desembolso")
    p.paso("Firmas registradas: listo para desembolso")


def desembolsar(p: Persona, sid: int) -> None:
    page = abrir(p, sid)
    boton(page, "Desembolsar").click()
    expect(titulo(p)).to_have_text("Crédito desembolsado")
    p.paso("Crédito desembolsado")


def legalizar(p: Persona, sid: int) -> None:
    page = abrir(p, sid)
    boton(page, "Legalizar el pagaré (cierre del día)").click()
    expect(page.get_by_text("Pagaré legalizado el")).to_be_visible()
    p.paso("Pagaré legalizado")
