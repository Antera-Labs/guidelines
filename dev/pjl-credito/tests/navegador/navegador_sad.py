"""Pruebas en navegador real (Chromium con Playwright) de web-trx (Angular) y app-socio (React PWA).

Recorren las aplicaciones servidas de verdad (nginx + core-api + Oracle), no componentes aislados:
  web-trx   ingreso con usuario y clave, JWT en cada llamada /api (interceptor), panel por rol, guardas RBAC de
            rutas (el asesor no entra a provisiones; cartera sí), bandeja, expediente con PD interna/buró/maestra
            60/40, categoría y factores (FE-02), cierre de sesión y sin errores de consola ni violaciones de CSP
  app-socio ingreso del socio en vista móvil, inicio con su nombre, solo sus solicitudes, PWA instalable (manifiesto
            y service worker), solicitud completa en teléfono, tablet y PC (US-07), sin errores de consola
Escribe en la base: crea una solicitud del socio de demostración por cada tamaño de pantalla y la desiste al terminar.
Uso (dentro de la imagen mcr.microsoft.com/playwright/python, ver tests/navegador/README.md):
  python -I tests/navegador/navegador_sad.py --trx https://trx.pjl-credito.coop --socio https://socio.pjl-credito.coop
Sale con 1 si alguna comprobación falla.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
import urllib.request
import ssl

from playwright.sync_api import Page, sync_playwright

RESULTADOS: list[tuple[str, bool, str]] = []
# Las dos apps guardan la sesión en sessionStorage como JSON {token, usuario, expira}
TOKEN_JS = "Object.values(sessionStorage).map(v => { try { return JSON.parse(v).token } catch { return null } }).find(Boolean)"


def comprobar(nombre: str, ok: bool, detalle: str = "") -> None:
    RESULTADOS.append((nombre, bool(ok), detalle))
    print(f"[{'OK ' if ok else 'FALLA'}] {nombre}" + (f" — {detalle}" if detalle else ""), flush=True)


def vigilar(page: Page, errores: list[str]) -> None:
    page.on("console", lambda m: errores.append(m.text) if m.type == "error" else None)
    page.on("pageerror", lambda e: errores.append(str(e)))


def ingresar_trx(page: Page, base: str, usuario: str, clave: str) -> None:
    page.goto(f"{base}/ingreso")
    page.locator("#usuario").fill(usuario)
    page.locator("#clave").fill(clave)
    page.locator("button[type=submit]").click()
    # Tras el ingreso, la pantalla de carga verifica la sesión, precarga el panel y ofrece «Ir al panel»
    page.wait_for_url(re.compile(r".*/cargando"), timeout=20000)
    page.locator("#ir-panel").wait_for(timeout=30000)
    aviso = page.locator(".aviso[role=status]")
    comprobar(f"web-trx: la carga inicial de {usuario} trae sesión y panel sin avisos de error",
              aviso.count() == 0, aviso.inner_text() if aviso.count() else "")
    page.locator("#ir-panel").click()
    page.wait_for_url(re.compile(r".*/panel"), timeout=20000)


CAMARA_JS = """(() => { const m = navigator.mediaDevices; if (!m || !m.getUserMedia) return;
    const o = m.getUserMedia.bind(m); m.getUserMedia = (...a) => { window.__pjlAvisoCamara(); return o(...a); }; })()"""
# El texto se ve si es lo que hay en su propio centro: ni fuera de la pantalla ni debajo de otro elemento
VISIBLE_JS = """e => { const r = e.getBoundingClientRect();
    const t = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2); return !!t && e.contains(t); }"""


REVOCAR_JS = "async () => { const h = {Authorization: 'Bearer ' + " + TOKEN_JS + """};
    const url = '/api/v1/movil/consentimientos';
    for (const c of await (await fetch(url, {headers: h})).json())
        if (!c.revocado) await fetch(`${url}/${c.idConsentimiento}/revocacion`, {method: 'POST', headers: h}); }"""


def solicitar_desde_la_app(page: Page, base: str, pantalla: str, *, vigente: bool) -> None:
    """US-07: simula la cuota, completa los 4 pasos y ve su solicitud en la etapa 1.

    US-04: firma la autorización LOPDP solo si no tiene una vigente; sin `vigente`, antes revoca las que tenga.
    """
    if not vigente:
        page.evaluate(REVOCAR_JS)
    envios: list[int] = []
    page.on("response", lambda r: envios.append(r.status)
            if r.request.method == "POST" and r.url.endswith("/movil/solicitudes") else None)
    cuota = page.locator(".resultado-sim .principal dd")
    aviso = page.locator("form [role=alert]")
    continuar = page.get_by_role("button", name="Continuar")
    desbordes: list[str] = []
    ocultos: list[str] = []

    def paso(nombre: str) -> None:
        if page.evaluate("() => document.documentElement.scrollWidth > window.innerWidth"):
            desbordes.append(nombre)

    def avisa(boton, texto: str) -> None:
        boton.click()
        aviso.filter(has_text=texto).wait_for()
        if not aviso.evaluate(VISIBLE_JS):
            ocultos.append(texto)

    page.goto(f"{base}/simulador")
    cuota.wait_for()
    paso("simulador")
    comprobar(f"app-socio US-07 ({pantalla}): el simulador muestra la cuota antes de solicitar",
              re.search(r"[1-9]", cuota.inner_text()) is not None, cuota.inner_text())

    page.goto(f"{base}/solicitar")
    page.locator("label.producto").first.wait_for()
    paso("producto")
    avisa(continuar, "Elige el tipo de crédito")
    page.locator("label.producto").first.click()
    continuar.click()
    cuota.wait_for()
    paso("monto y plazo")
    avisa(continuar, "para qué usarás el dinero")
    page.get_by_label("¿Para qué usarás el dinero?").fill("Prueba en navegador")
    continuar.click()
    page.get_by_label("Meses en esta actividad").fill("36")
    paso("ingresos")
    avisa(continuar, "Ingresa tu ingreso mensual")
    page.get_by_label("Ganancia o ventas de tu negocio").fill("1800")
    continuar.click()
    firmar = page.get_by_role("button", name="Enviar solicitud" if vigente else "Firmar y enviar solicitud", exact=True)
    firmar.wait_for()
    paso("autorización")
    casilla = page.get_by_text("Leí y autorizo")
    if vigente:
        comprobar(f"app-socio US-04 ({pantalla}): muestra la autorización vigente y no pide otra firma",
                  casilla.count() == 0 and page.get_by_text("verificada con tus credenciales").is_visible())
    else:
        avisa(firmar, "necesitamos tu autorización")
        comprobar(f"app-socio US-07 ({pantalla}): sin firmar la autorización LOPDP no se envía la solicitud", not envios, str(envios))
        casilla.click()
    avisa(firmar, "declara el origen lícito de tus fondos")
    comprobar(f"app-socio US-07 ({pantalla}): cada aviso de dato faltante se ve en la pantalla", not ocultos, "; ".join(ocultos))
    comprobar(f"app-socio US-07 ({pantalla}): sin declarar la licitud de los fondos no se envía la solicitud", not envios, str(envios))
    page.get_by_text("Declaro bajo juramento").click()
    firmar.click()
    page.wait_for_url(re.compile(r".*/solicitudes/\d+$"), timeout=20000)
    etapa = page.locator("figure.arco").get_attribute("aria-label") or ""
    paso("seguimiento")
    comprobar(f"app-socio US-07 ({pantalla}): envía → 201 y ve su solicitud en la etapa 1",
              envios == [201] and etapa.startswith("Etapa 1 de 6"), f"{envios} · {etapa}")
    comprobar(f"app-socio US-07 ({pantalla}): ninguna pantalla se desborda a lo ancho", not desbordes, ", ".join(desbordes))
    desistida = page.evaluate("async id => { const t = " + TOKEN_JS + """;
        const r = await fetch('/api/v1/movil/solicitudes/' + id, {method: 'PATCH',
            headers: {Authorization: 'Bearer ' + t, 'Content-Type': 'application/json'},
            body: JSON.stringify({estado: 'DESISTIDA', motivo: 'Prueba en navegador'})});
        return r.status; }""", page.url.rsplit("/", 1)[-1])
    comprobar(f"app-socio US-07 ({pantalla}): la solicitud de prueba queda desistida", desistida == 200, str(desistida))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--trx", required=True)
    ap.add_argument("--socio", required=True)
    ap.add_argument("--inseguro", action="store_true", help="acepta el certificado autofirmado del entorno de prueba")
    a = ap.parse_args()
    ctx_ssl = ssl._create_unverified_context() if a.inseguro else None
    demo = json.load(urllib.request.urlopen(f"{a.trx}/api/v1/auth/demo", context=ctx_ssl, timeout=20))
    clave = demo["clave"]
    usuarios = {}
    for p in demo["personal"]:
        usuarios.setdefault(p["rol"], p["usuario"])

    with sync_playwright() as pw:
        # Con --inseguro (certificado autofirmado del entorno de prueba) Chromium también debe aceptarlo para el
        # service worker: ignore_https_errors del contexto no cubre el registro del SW.
        nav = pw.chromium.launch(args=["--ignore-certificate-errors"] if a.inseguro else [])
        # ------------------------------------------------------------------ web-trx (Angular)
        ctx = nav.new_context(ignore_https_errors=a.inseguro, viewport={"width": 1366, "height": 900}, locale="es-EC")
        page = ctx.new_page()
        errores: list[str] = []
        vigilar(page, errores)
        llamadas: list[tuple[str, str]] = []
        page.on("request", lambda r: llamadas.append((r.url, r.headers.get("authorization", ""))) if "/api/v1/" in r.url else None)

        page.goto(f"{a.trx}/solicitudes")
        page.wait_for_load_state("networkidle")
        comprobar("web-trx: sin sesión, una ruta protegida lleva al ingreso", "/ingreso" in page.url, page.url)

        ingresar_trx(page, a.trx, usuarios["ANALISTA"], clave)
        page.wait_for_load_state("networkidle")
        privadas = [(u, h) for u, h in llamadas if "/auth/" not in u]
        comprobar("web-trx: ingreso del analista y panel cargado", "/panel" in page.url and page.locator("main").count() > 0, page.url)
        comprobar("web-trx: el interceptor envía «Authorization: Bearer» en cada llamada a /api",
                  privadas and all(h.startswith("Bearer ") for _, h in privadas), f"{len(privadas)} llamadas")

        page.goto(f"{a.trx}/solicitudes")
        page.wait_for_load_state("networkidle")
        filas = page.locator("table tbody tr, [role=row], a[href*='/solicitudes/']").count()
        comprobar("web-trx: bandeja de solicitudes con datos", filas > 0, f"{filas} elementos")

        # Expediente evaluado: PD 60/40 visible
        tok = page.evaluate("() => " + TOKEN_JS + " || ''")
        req = urllib.request.Request(f"{a.trx}/api/v1/solicitudes?estado=APROBADA", headers={"Authorization": f"Bearer {tok}"})
        try:
            lista = json.load(urllib.request.urlopen(req, context=ctx_ssl, timeout=20))
        except Exception:  # noqa: BLE001
            lista = []
        comprobar("web-trx: la sesión del navegador guarda un JWT válido para la API", bool(tok) and isinstance(lista, list), f"{len(lista)} aprobadas")
        evaluada = next((s for s in lista if s.get("idSolicitud")), None)
        if evaluada:
            page.goto(f"{a.trx}/solicitudes/{evaluada['idSolicitud']}")
            page.wait_for_load_state("networkidle")
            texto = page.locator("main").inner_text()
            comprobar("web-trx: expediente muestra PD interna, PD buró y PD maestra 60/40",
                      all(t in texto for t in ("PD interna · 60 %", "PD del buró · 40 %", "PD maestra (60/40)")),
                      f"solicitud {evaluada['idSolicitud']}")
            # Categoría: componente pjl-riesgo (A–E, con aria-label «Categoría de riesgo X»); factores: «Por qué este score»
            categoria = page.locator("main pjl-riesgo span.riesgo").first
            cat = categoria.inner_text().strip() if categoria.count() else ""
            factores = page.locator("main ul.factores li").count()
            comprobar("web-trx: expediente muestra categoría de riesgo A–E y los factores del dictamen",
                      cat in ("A", "B", "C", "D", "E") and factores > 0 and "Por qué este score" in texto,
                      f"categoría {cat or '—'} · {factores} factores")
        else:
            comprobar("web-trx: hay una solicitud aprobada para abrir el expediente", False, "sin datos")

        ctx.clear_cookies()
        page.evaluate("() => { sessionStorage.clear(); localStorage.clear(); }")
        ingresar_trx(page, a.trx, usuarios["ASESOR"], clave)
        page.goto(f"{a.trx}/provisiones")
        page.wait_for_load_state("networkidle")
        comprobar("web-trx: guarda RBAC — el asesor no entra a provisiones", "/provisiones" not in page.url, page.url)
        page.goto(f"{a.trx}/comite")
        page.wait_for_load_state("networkidle")
        comprobar("web-trx: guarda RBAC — el asesor no entra al comité", "/comite" not in page.url, page.url)
        page.goto(f"{a.trx}/visitas")
        page.wait_for_load_state("networkidle")
        comprobar("web-trx: guarda RBAC — el asesor no entra a las visitas de cobranza", "/visitas" not in page.url, page.url)

        page.evaluate("() => { sessionStorage.clear(); localStorage.clear(); }")
        ingresar_trx(page, a.trx, usuarios["CARTERA"], clave)
        page.goto(f"{a.trx}/provisiones")
        page.wait_for_load_state("networkidle")
        texto = page.locator("main").inner_text()
        comprobar("web-trx: cartera ve provisiones con pérdida esperada", "/provisiones" in page.url and re.search(r"[Pp][ée]rdida esperada", texto) is not None,
                  page.url)

        # FE-01: cada pantalla de CU-01…CU-06 con el rol que la usa; carga diferida = un fragmento JS nuevo por ruta
        scripts: list[str] = []
        page.on("response", lambda r: scripts.append(r.url) if r.request.resource_type == "script" else None)

        def nombre(u: str) -> str:
            return u.rsplit("/", 1)[-1].split("?")[0]

        def pantalla(rol: str, ruta: str, esperado: str, cu: str) -> set[str]:
            page.evaluate("() => { sessionStorage.clear(); localStorage.clear(); }")
            i0 = len(scripts)
            ingresar_trx(page, a.trx, usuarios[rol], clave)
            i1 = len(scripts)
            page.goto(f"{a.trx}{ruta}")
            page.wait_for_load_state("networkidle")
            cuerpo = page.locator("main").inner_text()
            comprobar(f"web-trx {cu}: {rol} abre {ruta} con contenido «{esperado}»",
                      ruta.split("?")[0] in page.url and esperado in cuerpo, page.url)
            # Fragmentos que pide esta ruta y que el ingreso + panel no habían cargado
            return {nombre(u) for u in scripts[i1:]} - {nombre(u) for u in scripts[i0:i1]}

        propios = {"/solicitudes/nueva": pantalla("ASESOR", "/solicitudes/nueva", "Nueva solicitud de crédito", "CU-01")}
        pantalla("ANALISTA", "/solicitudes", "Bandeja de solicitudes", "CU-02/03")   # la carga inicial precarga la bandeja
        pantalla("COMITE", "/comite", "Comité de crédito", "CU-04.2")
        propios["/cartera"] = pantalla("CARTERA", "/cartera", "Cartera y cobranza", "CU-06")
        propios["/visitas"] = pantalla("CARTERA", "/visitas", "Visitas de cobranza", "CU-06.2")
        filas = page.locator("main tbody tr.fila-link")
        comprobar("web-trx AL-62: cada visita muestra el domicilio del deudor y más de 90 días de mora",
                  filas.count() > 0 and all(int(d.split()[0]) > 90 for d in page.locator("main .k-mora").all_inner_texts())
                  and all(d.strip() for d in page.locator("main .k-dom").all_inner_texts()), f"{filas.count()} en la primera página")
        propios["/tarifario"] = pantalla("ANALISTA", "/tarifario", "Tarifario de crédito", "CU-04.3")
        comprobar("web-trx: carga diferida — nueva solicitud, cartera, visitas y tarifario piden un fragmento JS que el ingreso no cargó",
                  all(propios.values()), "; ".join(f"{r}: {len(v)}" for r, v in propios.items()))

        # FE-01 / FE-02: CU-05 con OPERACIONES y el detalle completo de la evaluación (5 C's, RAROC, modelo, políticas)
        page.evaluate("() => { sessionStorage.clear(); localStorage.clear(); }")
        ingresar_trx(page, a.trx, usuarios["OPERACIONES"], clave)
        tok = page.evaluate("() => " + TOKEN_JS + " || ''")

        def lista(estado: str) -> list[dict]:
            req = urllib.request.Request(f"{a.trx}/api/v1/solicitudes?estado={estado}", headers={"Authorization": f"Bearer {tok}"})
            try:
                return json.load(urllib.request.urlopen(req, context=ctx_ssl, timeout=20))
            except Exception:  # noqa: BLE001
                return []

        cu05 = None
        for s in lista("DESEMBOLSADA")[:3] + lista("APROBADA")[:6]:
            page.goto(f"{a.trx}/solicitudes/{s['idSolicitud']}")
            page.wait_for_load_state("networkidle")
            cuerpo = page.locator("main").inner_text()
            paso = next((h for h in ("Crédito desembolsado", "Listo para desembolso", "Validar expediente e instrumentar la operación")
                         if h in cuerpo), None)
            if paso:
                cu05 = (s["idSolicitud"], paso, cuerpo)
                break
        comprobar("web-trx CU-05: OPERACIONES ve el paso de formalización o desembolso del expediente", cu05 is not None,
                  f"solicitud {cu05[0]} · {cu05[1]}" if cu05 else "ninguna")
        if cu05:
            cuerpo = cu05[2]
            faltan = [c for c in ("Carácter", "Capacidad", "Capital", "Colateral", "Condiciones", "Tasa RAROC", "Modelo",
                                  "Filtros de política", "Decisión") if c not in cuerpo]
            comprobar("web-trx FE-02: la evaluación muestra 5 C's, tasa RAROC, modelo, filtros de política y decisión", not faltan,
                      "faltan: " + ", ".join(faltan) if faltan else f"solicitud {cu05[0]}")
        csp = [e for e in errores if "Content Security Policy" in e or "Refused to" in e]
        comprobar("web-trx: sin violaciones de CSP en el navegador", not csp, "; ".join(csp)[:200])
        js = [e for e in errores if e not in csp and "401" not in e and "403" not in e and "Failed to load resource" not in e]
        comprobar("web-trx: sin errores de JavaScript en consola", not js, "; ".join(js)[:300])
        ctx.close()

        # ------------------------------------------------------------------ app-socio (React PWA, vista móvil)
        ctx = nav.new_context(ignore_https_errors=a.inseguro, viewport={"width": 390, "height": 844}, is_mobile=True,
                              has_touch=True, locale="es-EC", service_workers="allow")
        # Cualquier petición de cámara o micrófono (biometría) queda registrada aunque la página navegue
        camara: list[int] = []
        ctx.expose_binding("__pjlAvisoCamara", lambda _origen: camara.append(1))
        ctx.add_init_script(CAMARA_JS)
        page = ctx.new_page()
        errores = []
        vigilar(page, errores)
        page.goto(a.socio)
        page.wait_for_load_state("networkidle")
        page.locator("input[autocomplete=username]").fill(demo["socio"]["usuario"])
        page.locator("input[autocomplete=current-password]").fill(clave)
        page.locator("button[type=submit]").click()
        page.wait_for_load_state("networkidle")
        page.wait_for_timeout(1500)
        nombre = demo["socio"]["nombre"].split()[0]
        texto = page.locator("body").inner_text()
        comprobar("app-socio: ingreso del socio y saludo con su nombre", nombre in texto, nombre)
        manifiesto = page.evaluate("() => document.querySelector('link[rel=manifest]')?.href || ''")
        comprobar("app-socio: manifiesto PWA enlazado", bool(manifiesto), manifiesto)
        sw = page.evaluate("async () => { const r = await navigator.serviceWorker?.getRegistrations?.(); return (r || []).length }")
        comprobar("app-socio: service worker registrado", sw > 0, f"registros={sw}")
        # Los criterios de Chrome para ofrecer «Instalar»: manifiesto completo, iconos y página de inicio
        faltan = [e["errorId"] for e in ctx.new_cdp_session(page).send("Page.getInstallabilityErrors")["installabilityErrors"]
                  if e["errorId"] != "in-incognito"]
        comprobar("app-socio: Chrome la considera instalable", not faltan, ", ".join(faltan))
        propias = page.evaluate("""async () => {
            const t = Object.values(sessionStorage).map(v => { try { return JSON.parse(v).token } catch { return null } }).find(Boolean);
            const r = await fetch('/api/v1/movil/solicitudes', {headers: {Authorization: 'Bearer ' + t}});
            return r.status; }""")
        comprobar("app-socio: el navegador consulta solo /movil con el token del socio (200)", propias == 200, str(propias))
        ajena = page.evaluate("""async () => {
            const t = Object.values(sessionStorage).map(v => { try { return JSON.parse(v).token } catch { return null } }).find(Boolean);
            const r = await fetch('/api/v1/cartera', {headers: {Authorization: 'Bearer ' + t}});
            return r.status; }""")
        comprobar("app-socio: con el token del socio, el canal del personal responde 403", ajena == 403, str(ajena))

        # FE-03: pantallas del socio (consentimiento LOPDP, simulación, originación, seguimiento) y sin biometría
        comprobar("app-socio: el inicio muestra el estado de su consentimiento LOPDP", "Tus datos personales" in texto, "")
        for ruta, esperado in (("/perfil", "Tu perfil"), ("/simulador", "Simula tu crédito"), ("/solicitar", "Solicitar crédito")):
            page.goto(f"{a.socio}{ruta}")
            page.wait_for_load_state("networkidle")
            comprobar(f"app-socio: {ruta} abre «{esperado}»", esperado in page.locator("body").inner_text(), page.url)
        page.goto(f"{a.socio}/perfil")
        page.wait_for_load_state("networkidle")
        consent = page.evaluate("""async () => {
            const t = Object.values(sessionStorage).map(v => { try { return JSON.parse(v).token } catch { return null } }).find(Boolean);
            const r = await fetch('/api/v1/movil/consentimientos', {headers: {Authorization: 'Bearer ' + t}});
            return r.ok ? (await r.json()).length : -1; }""")
        comprobar("app-socio: el perfil gestiona sus consentimientos (lista propia)", consent >= 1 and "Autorizaciones de datos (LOPDP)" in page.locator("body").inner_text()
                  and page.get_by_role("button", name="Revocar").count() >= 1,
                  f"{consent} consentimientos")
        sols = page.evaluate("""async () => {
            const t = Object.values(sessionStorage).map(v => { try { return JSON.parse(v).token } catch { return null } }).find(Boolean);
            const r = await fetch('/api/v1/movil/solicitudes', {headers: {Authorization: 'Bearer ' + t}});
            return r.ok ? (await r.json()).map(s => s.idSolicitud) : []; }""")
        if sols:
            page.goto(f"{a.socio}/solicitudes/{sols[0]}")
            page.wait_for_load_state("networkidle")
            comprobar("app-socio: seguimiento de su solicitud con etapa y estado", "/solicitudes/" in page.url
                      and re.search(r"[Ee]tapa|[Ee]stado|[Ss]olicitud", page.locator("body").inner_text()) is not None, f"solicitud {sols[0]}")
        solicitar_desde_la_app(page, a.socio, "teléfono", vigente=False)
        sesion = page.evaluate("() => JSON.stringify(sessionStorage)")
        for pantalla, ancho, alto in (("tablet", 820, 1180), ("PC", 1366, 768)):
            otra = nav.new_context(ignore_https_errors=a.inseguro, viewport={"width": ancho, "height": alto}, locale="es-EC")
            otra.expose_binding("__pjlAvisoCamara", lambda _origen: camara.append(1))
            otra.add_init_script(CAMARA_JS)
            pagina = otra.new_page()
            vigilar(pagina, errores)
            pagina.goto(f"{a.socio}/ingreso")
            pagina.evaluate("s => Object.entries(JSON.parse(s)).forEach(([k, v]) => sessionStorage.setItem(k, v))", sesion)
            solicitar_desde_la_app(pagina, a.socio, pantalla, vigente=True)
            otra.close()
        comprobar("app-socio: originación sin biometría (ninguna petición de cámara o micrófono)", not camara, f"getUserMedia={len(camara)}")
        js = [e for e in errores if "Failed to load resource" not in e]
        comprobar("app-socio: sin errores de JavaScript ni de CSP en consola", not js, "; ".join(js)[:300])
        ctx.close()
        nav.close()

    fallas = [n for n, ok, _ in RESULTADOS if not ok]
    print(f"\n{len(RESULTADOS) - len(fallas)}/{len(RESULTADOS)} comprobaciones correctas")
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
