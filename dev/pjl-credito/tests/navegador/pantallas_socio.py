"""Acciones y lecturas del socio en app-socio (vista de teléfono)."""
from __future__ import annotations

import re

from playwright.sync_api import expect

from sesiones import Persona


def ve(p: Persona, sid: int, titulo: str) -> None:
    """El socio vuelve a abrir su solicitud y lee en «Siguiente paso» el estado que dejó el personal."""
    p.ir(f"/solicitudes/{sid}")
    expect(p.page.locator("#t-sig")).to_have_text(titulo)
    p.paso(titulo)


def llenar_solicitud(p: Persona, producto: str, monto: int, plazo: int, ingreso: int, ahorros: int) -> None:
    """Los tres primeros pasos de «Solicitar crédito»; deja abierta la autorización."""
    page = p.ir("/solicitar")
    continuar = page.get_by_role("button", name="Continuar", exact=True)
    page.locator("label.chip-op").filter(has_text="Para mí o mi hogar").click()
    page.locator("label.producto").filter(has=page.get_by_text(producto, exact=True)).first.click()
    p.paso("Tipo de crédito")
    continuar.click()
    page.locator("input[type=number]").first.fill(str(monto))
    page.get_by_label("Plazo en meses").fill(str(plazo))
    page.get_by_label("¿Para qué usarás el dinero?").fill("Prueba visual del crédito completo")
    expect(page.locator(".resultado-sim .principal dd")).to_contain_text(re.compile("[1-9]"))
    p.paso("Monto y plazo")
    continuar.click()
    page.locator("label.chip-op").filter(has_text="Empleado público").click()
    page.get_by_label("Nombre del negocio o empresa").fill("Unidad educativa fiscal")
    page.get_by_label("Meses en esta actividad").fill("48")
    for campo, valor in (("ing", ingreso), ("aho", ahorros), ("g-alimentacion", 220), ("g-servicios", 60), ("g-transporte", 40)):
        page.locator(f"#{campo}").fill(str(valor))
    p.paso("Ingresos y gastos")
    continuar.click()


def firmar_y_enviar(p: Persona) -> int:
    page = p.page
    page.get_by_text("Leí y autorizo").click()
    page.get_by_text("Declaro bajo juramento").click()
    p.paso("Autorización firmada")
    page.get_by_role("button", name="Firmar y enviar solicitud").click()
    page.wait_for_url(re.compile(r"/solicitudes/\d+$"))
    return int(page.url.rsplit("/", 1)[1])


def abrir_oferta(p: Persona, sid: int) -> None:
    ve(p, sid, "¡Tu crédito fue aprobado!")
    p.page.get_by_role("button", name="Revisar y aceptar la oferta").click()
    expect(p.page.get_by_role("dialog")).to_be_visible()
    p.paso("Oferta de crédito")


def aceptar_oferta(p: Persona, sid: int) -> None:
    abrir_oferta(p, sid)
    p.page.get_by_role("button", name="Acepto la oferta").click()
    expect(p.page.locator("#t-sig")).to_have_text("Firma en tu agencia")
    p.paso("Oferta aceptada")
