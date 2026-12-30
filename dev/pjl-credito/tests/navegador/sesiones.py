"""Sesiones simultáneas de navegador: una por cuenta, aisladas, con video, traza y capturas.

El ingreso se hace en un contexto que no se graba, porque la pantalla muestra la clave de demostración; después se pasa
la sesión (sessionStorage) al contexto grabado. Los contextos grabados reciben 404 en /auth/demo: así la clave nunca
llega a una página, un video ni una traza.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

from playwright.sync_api import Browser, Page, expect

RAIZ = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(RAIZ / "tests/e2e"), str(RAIZ / "tests/navegador")]

from flujo_sad import Api  # noqa: E402
from navegador_sad import comprobar, vigilar  # noqa: E402

ESPERA_MS = 20_000
expect.set_options(timeout=ESPERA_MS)
TELEFONO = {"width": 390, "height": 844}
ESCRITORIO = {"width": 1366, "height": 860}
ROLES = {"dmaldonado": "Asesor", "pespinosa": "Analista", "ccarrion": "Comité", "lburneo": "Operaciones",
         "mcuenca": "Jefe de Agencia", "rceli": "Cartera", "ajaramillo": "Cobranza", "gcorrea": "Cumplimiento"}
# Rótulo del modo visual. Va en la capa superior (popover) para verse también sobre los diálogos
ROTULO = """texto => {
  const r = document.createElement('div');
  r.id = 'rotulo-prueba'; r.popover = 'manual'; r.textContent = texto;
  Object.assign(r.style, {inset: 'auto 0 20px 0', margin: '0 auto', width: 'fit-content', maxWidth: '88%', border: '0',
    padding: '12px 20px', borderRadius: '12px', background: '#111827', color: '#ffffff', textAlign: 'center',
    font: '600 18px/1.35 system-ui, sans-serif', boxShadow: '0 8px 24px rgba(0,0,0,.35)'});
  document.body.append(r); r.showPopover();
}"""
VIDEO = {True: TELEFONO, False: {"width": 912, "height": 574}}      # el del personal, a dos tercios: pesa menos


class Persona:
    """Una cuenta con su propia ventana. `api` sirve solo para preparar datos o comprobar lo que la pantalla no ofrece."""

    def __init__(self, sesiones: "Sesiones", usuario: str, socio: bool):
        self.sesiones, self.usuario, self.socio = sesiones, usuario, socio
        self.base = sesiones.app if socio else sesiones.trx
        self.page: Page | None = None
        self.token: str | None = None

    def ir(self, ruta: str) -> Page:
        if self.sesiones.visual:
            self.page.bring_to_front()
        self.page.goto(self.base + ruta)
        return self.page

    def paso(self, texto: str) -> None:
        """Pantalla terminada: guarda la captura y, en modo visual, la deja a la vista con un rótulo."""
        if self.sesiones.visual:
            self.page.bring_to_front()
        self.sesiones.n += 1
        nombre = re.sub(r"[^a-z0-9]+", "-", texto.lower().translate(str.maketrans("áéíóúñü", "aeiounu"))).strip("-")
        quien = "socio" if self.socio else self.usuario
        self.page.screenshot(path=self.sesiones.carpeta / f"{self.sesiones.n:02d}-{quien}-{nombre[:60]}.png")
        if self.sesiones.visual and self.sesiones.pausa:
            rol = "Socio" if self.socio else ROLES.get(self.usuario, "Personal")
            self.page.evaluate(ROTULO, f"{self.sesiones.rotulo} · {rol}: {texto}")
            self.page.wait_for_timeout(self.sesiones.pausa * 1000)
            self.page.evaluate("() => document.getElementById('rotulo-prueba')?.remove()")

    def llamar(self, metodo: str, ruta: str, cuerpo=None):
        return self.sesiones.api.llamar(metodo, ruta, self.token, cuerpo)


class Sesiones:
    def __init__(self, navegador: Browser, urls: dict[str, str], clave: str, carpeta: Path, visual: bool = False,
                 traza: bool = True, pausa: float = 0, rotulo: str = ""):
        self.nav, self.clave, self.carpeta, self.visual, self.traza = navegador, clave, carpeta, visual, traza
        self.pausa, self.rotulo = pausa, rotulo
        self.trx, self.app, self.api = urls["trx"], urls["app"], Api(urls["api"])
        self.personas: dict[str, Persona] = {}
        self.errores: list[str] = []
        self.rechazos: list[tuple[int, str]] = []
        self.previstos: list[tuple[int, str]] = []
        self.n = 0
        carpeta.mkdir(parents=True, exist_ok=True)

    # ------------------------------------------------------------------ cuentas
    def personal(self, usuario: str) -> Persona:
        return self._abrir(usuario, socio=False)

    def socio(self, cedula: str) -> Persona:
        return self._abrir(cedula, socio=True)

    def _abrir(self, usuario: str, socio: bool) -> Persona:
        if usuario not in self.personas:
            p = Persona(self, usuario, socio)
            sesion = self._ingresar(p)
            p.token = json.loads(next(iter(sesion.values())))["token"]
            self._ventana(p, sesion)
            self.personas[usuario] = p
        return self.personas[usuario]

    def _ingresar(self, p: Persona) -> dict[str, str]:
        """Ingreso real por la pantalla, sin grabar. Devuelve la sesión que guardó la aplicación."""
        ctx = self.nav.new_context(viewport=TELEFONO if p.socio else ESCRITORIO, locale="es-EC")
        try:
            page = ctx.new_page()
            page.goto(f"{p.base}/ingreso")
            self.completar_ingreso(page, p.socio, p.usuario, self.clave)
            page.wait_for_function("() => sessionStorage.length > 0", timeout=ESPERA_MS)
            return page.evaluate("() => ({...sessionStorage})")
        finally:
            ctx.close()

    @staticmethod
    def completar_ingreso(page: Page, socio: bool, usuario: str, clave: str) -> None:
        page.locator("input[autocomplete=username]" if socio else "#usuario").fill(usuario)
        page.locator("input[autocomplete=current-password]" if socio else "#clave").fill(clave)
        page.locator("form button[type=submit]").click()

    def sin_sesion(self, socio: bool) -> Persona:
        """Ventana grabada en la pantalla de ingreso, para probar el ingreso mismo."""
        p = Persona(self, "ingreso-app" if socio else "ingreso-web", socio)
        self._ventana(p, {})
        self.personas[p.usuario] = p
        return p

    def _ventana(self, p: Persona, sesion: dict[str, str]) -> None:
        tam = TELEFONO if p.socio else ESCRITORIO
        ctx = self.nav.new_context(viewport=tam, locale="es-EC", is_mobile=p.socio, has_touch=p.socio,
                                   service_workers="block", record_video_dir=self.carpeta / "video", record_video_size=VIDEO[p.socio])
        ctx.route("**/api/v1/auth/demo", lambda r: r.fulfill(status=404, json={"detail": "Oculto en la prueba"}))
        if sesion:
            ctx.add_init_script("(s => { if (!sessionStorage.length) for (const k in s) sessionStorage.setItem(k, s[k]) })"
                                f"({json.dumps(sesion)})")
        if self.traza:
            ctx.tracing.start(snapshots=True)       # las imágenes ya están en el video y las capturas
        p.page = ctx.new_page()
        p.page.set_default_timeout(ESPERA_MS)
        vigilar(p.page, self.errores)
        p.page.on("response", self._respuesta)
        if self.visual:
            # El personal a la izquierda y el teléfono del socio a la derecha
            cdp = ctx.new_cdp_session(p.page)
            ventana = cdp.send("Browser.getWindowForTarget")["windowId"]
            cdp.send("Browser.setWindowBounds", {"windowId": ventana, "bounds": {"left": 1380 if p.socio else 0, "top": 0}})

    # ------------------------------------------------------------------ respuestas de error
    def _respuesta(self, r) -> None:
        if r.status >= 400 and "/api/v1/" in r.url and not r.url.endswith("/auth/demo"):
            self.rechazos.append((r.status, r.url.split("/api/v1", 1)[1]))

    def prever(self, estado: int, ruta: str) -> None:
        """Declara una respuesta de error que el flujo provoca a propósito."""
        self.previstos.append((estado, ruta))

    def cerrar(self) -> None:
        """Guarda videos y trazas y comprueba que no hubo errores que el flujo no provocara."""
        for p in self.personas.values():
            ctx, quien = p.page.context, "socio" if p.socio else p.usuario
            if self.traza:
                ctx.tracing.stop(path=self.carpeta / f"traza-{quien}.zip")
            video = p.page.video
            ctx.close()
            destino = self.carpeta / f"video-{quien}.webm"
            Path(video.path()).replace(destino)
        carpeta_video = self.carpeta / "video"
        if carpeta_video.is_dir() and not any(carpeta_video.iterdir()):
            carpeta_video.rmdir()
        ajenos = [r for r in self.rechazos if not any(r[0] == e and ruta in r[1] for e, ruta in self.previstos)]
        comprobar("La API no devolvió errores fuera de los que provoca el flujo", not ajenos, str(ajenos[:5]) if ajenos else "")
        js = [e for e in self.errores if "Failed to load resource" not in e]
        comprobar("Sin errores de JavaScript ni violaciones de CSP", not js, "; ".join(js)[:300])
