"""Intermediario de prueba entre core-api y los servicios externos simulados.

El simulador de core-api siempre completa el código dactilar, así que no permite probar qué pasa cuando el Registro
Civil no lo devuelve. Este proceso reenvía todo sin cambios y solo quita ese dato a las cédulas marcadas:
  PUT /control/sin-codigo/<cédula>      deja de devolver el código
  DELETE /control/sin-codigo/<cédula>   lo vuelve a devolver
Solo existe en la pila desechable (compose.navegador.yml). Usa la biblioteca estándar.
"""
import json
import re
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DESTINO = "http://core-api:8080"
CONTROL = re.compile(r"/control/sin-codigo/(\d{10})")
REGISTRO_CIVIL = re.compile(r"/sim/externos/(\d{10})/registro-civil")
sin_codigo: set[str] = set()


class Intermediario(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def atender(self) -> None:
        cuerpo = self.rfile.read(int(self.headers.get("Content-Length") or 0)) or None
        control = CONTROL.fullmatch(self.path)
        if control:
            (sin_codigo.add if self.command == "PUT" else sin_codigo.discard)(control[1])
            return self.responder(204, b"", None)
        cabeceras = {k: v for k, v in self.headers.items() if k.lower() not in ("host", "connection", "content-length")}
        pedido = urllib.request.Request(DESTINO + self.path, data=cuerpo, method=self.command, headers=cabeceras)
        try:
            with urllib.request.urlopen(pedido, timeout=30) as r:
                estado, datos, tipo = r.status, r.read(), r.headers.get("Content-Type")
        except urllib.error.HTTPError as e:
            estado, datos, tipo = e.code, e.read(), e.headers.get("Content-Type")
        except OSError:
            return self.responder(503, b"", None)
        civil = REGISTRO_CIVIL.fullmatch(self.path)
        if civil and civil[1] in sin_codigo and estado == 200:
            ficha = json.loads(datos)
            ficha.pop("codigoDactilar", None)
            datos = json.dumps(ficha).encode()
        self.responder(estado, datos, tipo)

    def responder(self, estado: int, datos: bytes, tipo: str | None) -> None:
        self.send_response(estado)
        if tipo:
            self.send_header("Content-Type", tipo)
        if estado != 204:
            self.send_header("Content-Length", str(len(datos)))
        self.end_headers()
        self.wfile.write(datos)

    do_GET = do_PUT = do_POST = do_DELETE = atender

    def log_message(self, *_args) -> None:
        """Sin registro: las rutas llevan cédulas."""


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8090), Intermediario).serve_forever()
