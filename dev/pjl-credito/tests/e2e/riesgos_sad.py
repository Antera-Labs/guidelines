"""Pruebas E2E de riesgo del SAD v2.1.0: autorización, cobranza, programador, respaldo y recuperación.

Complementa tests/e2e/flujo_sad.py. Además de los códigos HTTP comprueba en Oracle (SCORE_PJL) la persistencia,
los estados, los efectos laterales y la auditoría:

  A. Autorización vertical (rol × endpoint) y tokens manipulados (firma alterada, alg=none) → 401/403
     Recuperación de la clave (US-02): enlace leído del correo, un solo uso, vencimiento, límites y auditoría
  B. Autorización horizontal: el socio no lee ni paga recursos de otro socio, y no queda pago en tb_pago
  C. CU-6.2 cobranza preventiva, temprana y judicial: asignación, gestor ajeno (403), validaciones (422),
     ejecución, doble ejecución (409), DEMANDA → crédito JUDICIAL, alertas atendidas y tb_auditoria
  D. SD-06 programador (requiere core-api con crons rápidos, ver --programador-rapido): una sola ejecución por día
     con varias réplicas (candado SKIP LOCKED), MORA_CRITICA, categorías por mora y provisiones PD×LGD×EAD
  E. Respaldo KISS GLM v15 con scoring-ml detenido y reanudación del modelo ML
     (Docker: --ml-contenedor · Kubernetes: --k8s-namespace, escala scoring-ml a 0)
  F. Caída de core-api entre la consolidación y la evaluación y recuperación SD-03 sin duplicados, con --programador-rapido
     (Docker: --api-contenedor, docker kill · Kubernetes: --k8s-caida-pod y --api-caida, kubectl delete --force)
  G. Concurrencia: cinco consolidaciones simultáneas de la misma solicitud → una sola decisión de la matriz
  H. Novación / refinanciamiento / reestructuración (CU-5.2) autocontenida
  I. Parámetros institucionales: doble control, rangos, auditoría, aislamiento UAT/producción y efecto en la evaluación
     (RAROC completo) y en el desembolso (desgravamen), con valores SINTETICO_UAT que se retiran al terminar
  J. Bandeja de salida hacia el ESB: 3 eventos CloudEvents publicados, consumidor idempotente y cola de error (FALLIDO);
     movimiento contable del desembolso con partida doble (INT-06, por concepto y sin plan de cuentas institucional)
  L. Controles financieros: mora propia vigente (CU-3.1), Monto Esperado acotado al neto (CU-5.3) y garantía respaldada (CU-1.3)
  K. Auditoría de solo inserción: UPDATE, DELETE y TRUNCATE sobre tb_auditoria rechazados en Oracle (SQL directo)
  N. Pago desde la app: con la misma Idempotency-Key se cobra y se registra una sola vez (reintento, envíos simultáneos,
     cobro del core sin registrar) y sin saldo no queda nada en Oracle
  M. Contraoferta del Nanocrédito con el plazo del nivel (Bronce, 3 meses): respeta la carga financiera o rechaza por capacidad;
     un fallo permanente de la evaluación se intenta 3 veces y espera a una persona (requiere --programador-rapido)
  O. Derechos del titular (LOPDP): impugnación de un rechazo resuelta por el comité, eliminación solo con un plazo aprobado,
     conservación al vencer (requiere --programador-rapido), copia de los datos y revocación que suspende sin rechazar

Uso (con el sistema levantado en el perfil «simulador», nunca en producción):
  PJL_E2E_ORACLE_CONEXION='SCORE_PJL/<clave>@//localhost:1521/FREEPDB1' \\
  python3 -I tests/e2e/riesgos_sad.py --api http://localhost:8080 --oracle-contenedor <contenedor-oracle> \\
      (o --oracle-exec "kubectl -n pjl-credito exec -i oracle-0 -c oracle --" en Kubernetes) \\
      [--ml-contenedor <contenedor-scoring-ml>] [--api-contenedor <contenedor-core-api>] [--programador-rapido]
La cadena de conexión se pasa por stdin a sqlplus (no aparece en la línea de comandos ni en el registro).
Las pruebas que dependen de un parámetro no dado se informan como OMITIDA y no cuentan como correctas.
Sale con código 1 si alguna comprobación falla.
"""
from __future__ import annotations

import argparse
import base64
import concurrent.futures as cf
import hashlib
import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
import uuid
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from flujo_sad import (FIRMA, PDF, RESULTADOS, Api, codigo_dactilar, comprobar, evaluar, formulario, revisar_documentos,  # noqa: E402
                       leer_autorizacion, revocar_autorizaciones, subir_documentos,
                       subir_firmados)

OMITIDAS: list[str] = []
# Perfil sintético solvente (el mismo de flujo_sad.py): las pruebas que necesitan una aprobación no dependen de qué
# socios sin deudas queden en los datos de prueba después de otras ejecuciones.
ACTIVOS_SOLVENTES = {"bienesInmuebles": 95000, "vehiculos": 18000}


def omitir(nombre: str, motivo: str) -> None:
    OMITIDAS.append(nombre)
    print(f"[OMITIDA] {nombre} — {motivo}", flush=True)


def hoy_ecuador() -> date:
    """Fecha de Oracle y core-api (America/Guayaquil, UTC-5 sin horario de verano); el runner del CI corre en UTC."""
    return datetime.now(timezone(timedelta(hours=-5))).date()


class Oracle:
    """sqlplus dentro del contenedor de Oracle; la conexión viaja por stdin."""

    def __init__(self, prefijo: list[str], conexion: str):
        self.prefijo, self.conexion = prefijo, conexion   # p. ej. docker exec -i <c>  ·  kubectl exec -i oracle-0 --

    def _correr(self, cuerpo: str) -> str:
        guion = (f"CONNECT {self.conexion}\nWHENEVER SQLERROR EXIT FAILURE\n"
                 "SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 4000 TRIMSPOOL ON COLSEP '|' VERIFY OFF ECHO OFF\n"
                 f"{cuerpo}\nEXIT\n")
        r = subprocess.run([*self.prefijo, "sqlplus", "-S", "/nolog"], input=guion,
                           capture_output=True, text=True, encoding="utf-8", timeout=120)
        if r.returncode != 0 or "ORA-" in r.stdout or "SP2-" in r.stdout:
            raise RuntimeError(f"sqlplus: {r.stdout.strip()[-400:]} {r.stderr.strip()[-200:]}")
        return r.stdout

    def filas(self, consulta: str) -> list[list[str]]:
        salida = self._correr(consulta.rstrip().rstrip(";") + ";")
        return [[c.strip() for c in linea.split("|")] for linea in salida.splitlines() if linea.strip()]

    def valor(self, consulta: str) -> str | None:
        f = self.filas(consulta)
        return f[0][0] if f else None

    def ejecutar(self, sentencias: str) -> None:
        self._correr(sentencias.rstrip() + "\nCOMMIT;")


def docker(*args: str) -> subprocess.CompletedProcess:
    return subprocess.run(["docker", *args], capture_output=True, text=True, timeout=180)


def b64url(datos: bytes) -> str:
    return base64.urlsafe_b64encode(datos).rstrip(b"=").decode()


def consolidar(api: Api, t: dict, cedula: str, producto: int, monto: float, plazo: int, espera: float = 60, **extra) -> tuple[int, int, dict]:
    st, s = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula, producto, monto, plazo, firma=True, **extra))
    if st != 201:
        raise RuntimeError(f"No se pudo registrar la solicitud de {cedula}: {st} {s}")
    sid = s["idSolicitud"]
    api.llamar("POST", f"/solicitudes/{sid}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula)})
    subir_documentos(api, t["ASESOR"], sid)
    revisar_documentos(api, t["ANALISTA"], sid)
    api.llamar("POST", f"/solicitudes/{sid}/datos-internos", t["ANALISTA"])
    st, resultado = evaluar(api, t["ANALISTA"], sid, espera)
    return sid, st, {"resultado": resultado}


def foto_ajena(bd: Oracle, sid: str, cred: str, cons: str) -> dict[str, list[list[str]]]:
    """Lo que un intento IDOR podría cambiar en Oracle, para compararlo antes y después."""
    fecha = "'YYYY-MM-DD HH24:MI:SS'"
    hijas = ",".join(f"(SELECT COUNT(*) || ':' || MAX({pk}) FROM {tabla} WHERE id_solicitud = {sid})" for tabla, pk in (
        ("tb_historial_solicitud", "id_historial"), ("tb_documento", "id_documento"), ("tb_validacion_kyc", "id_kyc"),
        ("tb_evaluacion", "id_evaluacion"), ("tb_decision", "id_decision")))
    consultas = {
        "solicitud": f"""SELECT estado, id_etapa, id_subetapa, dictamen, TO_CHAR(fecha_cierre, {fecha}), {hijas}
                           FROM tb_solicitud_credito WHERE id_solicitud = {sid}""",
        "documentos": f"SELECT id_documento, estado FROM tb_documento WHERE id_solicitud = {sid} ORDER BY 1",
        "kyc": f"SELECT resultado, TO_CHAR(fecha, {fecha}) FROM tb_validacion_kyc WHERE id_solicitud = {sid}",
        "condicion": f"""SELECT monto_aprobado, plazo_meses, tasa_nominal, aceptada_socio, TO_CHAR(fecha_aceptacion, {fecha}),
                                contrato_firmado FROM tb_condicion_credito WHERE id_solicitud = {sid}""",
        "credito": f"""SELECT estado, saldo_capital,
                              (SELECT COUNT(*) FROM tb_cuota WHERE id_credito = {cred} AND estado = 'PAGADA'),
                              (SELECT SUM(capital_pagado + interes_pagado + mora_pagada) FROM tb_cuota WHERE id_credito = {cred}),
                              (SELECT COUNT(*) FROM tb_pago WHERE id_credito = {cred})
                         FROM tb_credito WHERE id_credito = {cred}""",
        "consentimiento": f"""SELECT revocado, TO_CHAR(fecha_revocacion, {fecha}) FROM tb_consentimiento_lopdp
                               WHERE id_consentimiento = {cons}""",
    }
    return {k: bd.filas(q) for k, q in consultas.items()}


def esperar(condicion, segundos: float, paso: float = 2.0) -> bool:
    fin = time.time() + segundos
    while time.time() < fin:
        try:
            if condicion():
                return True
        except Exception:  # noqa: BLE001 — la condición se reintenta hasta el plazo
            pass
        time.sleep(paso)
    return False


def eventos_esb(api: Api, base: str, espacio: str | None, subject: int) -> tuple[int, list[dict]]:
    """Eventos que recibió el ESB simulado. Vive en la memoria de cada réplica y, en Kubernetes, cada pod publica en el
    suyo: se reúnen los de todos los pods de core-api (así también se ve si dos réplicas publicaron lo mismo)."""
    if not espacio:
        st, r = api.llamar("GET", f"{base}/sim/esb/eventos?subject={subject}")
        return st, r or []
    pods = subprocess.run(["kubectl", "-n", espacio, "get", "pods", "-l", "app.kubernetes.io/name=core-api", "--field-selector=status.phase=Running",
                           "-o", "jsonpath={.items[*].metadata.name}"], capture_output=True, text=True, timeout=60, check=True).stdout.split()
    eventos: list[dict] = []
    for pod in pods:
        r = subprocess.run(["kubectl", "get", "--raw", f"/api/v1/namespaces/{espacio}/pods/{pod}:8080/proxy/sim/esb/eventos?subject={subject}"],
                           capture_output=True, text=True, encoding="utf-8", timeout=60)
        if r.returncode != 0:
            return 0, [{"type": f"{pod}: {r.stderr.strip()[:120]}"}]
        eventos += json.loads(r.stdout)
    return 200, sorted(eventos, key=lambda e: e.get("time") or "")


def probar_recuperacion(api: Api, bd: Oracle, buzon: str | None, usuario: str, otro: str) -> None:
    """US-02 con Oracle y, si hay buzón, con el enlace que llega por correo (el token real no está en ninguna otra parte)."""
    def pedir(u: str) -> tuple[int, dict]:
        return api.llamar("POST", "/auth/recuperar", cuerpo={"usuario": u})

    def restablecer(ficha: str, nueva: str) -> int:
        return api.llamar("POST", "/auth/recuperar/restablecer", cuerpo={"token": ficha, "clave": nueva})[0]

    def correos(asunto: str) -> list[dict]:
        st, r = api.llamar("GET", f"{buzon}/api/v1/search?query={urllib.parse.quote(f'to:{correo}')}")
        if st != 200:
            raise RuntimeError(f"Mailpit no responde en {buzon}: {st}")
        return [m for m in r["messages"] if asunto in m["Subject"]]

    def desde_marca(condicion: str) -> int:
        return int(bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE id_auditoria > {marca} AND {condicion}"))

    pedidos = "'RECUPERAR_CLAVE_SOLICITUD','RECUPERAR_CLAVE_SIN_CUENTA','RECUPERAR_CLAVE_LIMITE'"
    previos = int(bd.valor(f"""SELECT COUNT(*) FROM tb_auditoria WHERE accion IN ({pedidos})
                                AND fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(15, 'MINUTE')"""))
    if previos:   # la bitácora no se borra: otra ejecución reciente ya gastó parte de los 10 pedidos de esta IP
        omitir("Recuperación de la clave", f"hay {previos} pedidos en los últimos 15 minutos; repite más tarde")
        return
    marca = bd.valor("SELECT NVL(MAX(id_auditoria), 0) FROM tb_auditoria")
    correo = bd.valor(f"SELECT correo FROM tb_usuario WHERE usuario = '{usuario}'")
    original = bd.valor(f"SELECT clave_hash FROM tb_usuario WHERE usuario = '{usuario}'")
    enlaces = "FROM tb_recuperacion_clave WHERE id_usuario = (SELECT id_usuario FROM tb_usuario WHERE usuario = '{}')"
    bd.ejecutar(f"DELETE {enlaces.format(usuario)};\nDELETE {enlaces.format(otro)};")

    antes = len(correos("Restablece tu clave")) if buzon else 0
    real, falsa = pedir(usuario), pedir("no-existe-e2e")
    comprobar("Recuperar: una cuenta inexistente recibe la misma respuesta que una real", real == falsa and real[0] == 202, f"{real} {falsa}")
    if buzon:
        llego = esperar(lambda: len(correos("Restablece tu clave")) > antes, 20, 0.5)
        texto = api.llamar("GET", f"{buzon}/api/v1/message/{correos('Restablece tu clave')[0]['ID']}")[1]["Text"] if llego else ""
        hallado = re.search(r"/restablecer#token=([\w-]{43})", texto)
        ficha = hallado.group(1) if hallado else ""
        comprobar("Recuperar: el enlace llega al correo registrado", bool(ficha), "sin enlace" if not ficha else "")
        guardado = bd.filas(f"SELECT hash_token, ROUND((CAST(expira AS DATE) - CAST(fecha_solicitud AS DATE)) * 1440) {enlaces.format(usuario)}")
        comprobar("Recuperar: Oracle guarda solo el SHA-256 y el enlace vence en 30 minutos",
                  guardado == [[hashlib.sha256(ficha.encode()).hexdigest(), "30"]], f"{len(guardado)} fila(s)")
        avisos = len(correos("se cambió"))
        st_ver, ver = api.llamar("POST", "/auth/recuperar/verificar", cuerpo={"token": ficha})
        st_debil, st_ok, st_rep = restablecer(ficha, "corta1"), restablecer(ficha, "Otra-clave-2026"), restablecer(ficha, "Otra-mas-2026")
        st_nueva, _ = api.llamar("POST", "/auth/login", cuerpo={"usuario": usuario, "clave": "Otra-clave-2026", "app": "web"})
        bd.ejecutar(f"UPDATE tb_usuario SET clave_hash = '{original}' WHERE usuario = '{usuario}';")
        comprobar("Recuperar: clave débil 422, cambio 200, el mismo enlace otra vez 410 y se entra con la nueva",
                  (st_ver, ver.get("valido"), st_debil, st_ok, st_rep, st_nueva) == (200, True, 422, 200, 410, 200),
                  f"{st_ver} {st_debil} {st_ok} {st_rep} {st_nueva}")
        comprobar("Recuperar: llega el aviso de que la clave cambió", esperar(lambda: len(correos("se cambió")) > avisos, 20, 0.5))
        n = desde_marca(f"usuario = '{usuario}' AND accion IN ('RECUPERAR_CLAVE_SOLICITUD','RECUPERAR_CLAVE_ENLACE_ABIERTO','RESTABLECER_CLAVE')")
        n_rep = desde_marca(f"usuario = '{usuario}' AND accion = 'RECUPERAR_CLAVE_ENLACE_RECHAZADO' AND detalle LIKE 'Enlace usado%'")
        comprobar("Recuperar: pedido, apertura, cambio y rechazo del enlace usado quedan en tb_auditoria", (n, n_rep) == (3, 1), f"{n} {n_rep}")
        n = desde_marca(f"INSTR(detalle, '{ficha}') > 0") if ficha else -1
        comprobar("Recuperar: la bitácora no contiene el token", n == 0, str(n))
    else:
        omitir("Recuperar la clave con el enlace del correo", "el entorno no tiene SMTP (--sin-correo)")

    vencida = b64url(os.urandom(32))
    bd.ejecutar(f"""INSERT INTO tb_recuperacion_clave (id_usuario, hash_token, expira, fecha_solicitud)
                    SELECT id_usuario, '{hashlib.sha256(vencida.encode()).hexdigest()}', LOCALTIMESTAMP - NUMTODSINTERVAL(1, 'MINUTE'),
                           LOCALTIMESTAMP - NUMTODSINTERVAL(31, 'MINUTE') FROM tb_usuario WHERE usuario = '{usuario}';""")
    st = restablecer(vencida, "Otra-clave-2026")
    n = desde_marca(f"usuario = '{usuario}' AND accion = 'RECUPERAR_CLAVE_ENLACE_RECHAZADO' AND detalle = 'Enlace vencido'")
    igual = bd.valor(f"SELECT clave_hash FROM tb_usuario WHERE usuario = '{usuario}'") == original
    comprobar("Recuperar: un enlace vencido no cambia la clave (410) y el rechazo queda registrado", (st, n, igual) == (410, 1, True), f"{st} {n} {igual}")

    with cf.ThreadPoolExecutor(6) as ex:
        sts = [st for st, _ in ex.map(pedir, [otro] * 6)]
    total, vivos = bd.filas(f"SELECT COUNT(*), COUNT(CASE WHEN usado IS NULL THEN 1 END) {enlaces.format(otro)}")[0]
    n = desde_marca(f"usuario = '{otro}' AND accion = 'RECUPERAR_CLAVE_LIMITE'")
    comprobar("Recuperar: seis pedidos a la vez crean tres enlaces, solo uno vigente, y responden lo mismo",
              (sts, total, vivos, n) == ([202] * 6, "3", "1", 3), f"{sts} enlaces={total} vigentes={vivos} limitados={n}")

    sts = [pedir("no-existe-e2e")[0] for _ in range(3)]   # 8 pedidos hasta aquí: el tercero es el 11.º de la IP
    n, n_ip = desde_marca(f"accion IN ({pedidos})"), desde_marca("accion = 'RECUPERAR_CLAVE_LIMITE_IP'")
    comprobar("Recuperar: el pedido 11 de la misma IP se descarta con la misma respuesta", (sts, n, n_ip) == ([202] * 3, 10, 1), f"{sts} {n} {n_ip}")


def probar_visitas(api: Api, bd: Oracle, t: dict, credito: int, gestor: int) -> None:
    """AL-62 · CU-6.2: lista de visitas (mora > 90 días con domicilio), su registro y el reporte diario."""
    hoy = hoy_ecuador().isoformat()

    def visitas(rol: str) -> dict[int, dict]:
        return {v["idCredito"]: v for v in api.llamar("GET", "/cobranzas/visitas", t[rol])[1] or []}

    def gestion_del_dia() -> dict:
        bd.ejecutar(f"BEGIN pkg_credito.generar_reporte_diario(DATE '{hoy}'); END;\n/")
        _, rep = api.llamar("GET", f"/reportes/diarios/{hoy}", t["CARTERA"])
        return ((rep or {}).get("contenido") or {}).get("gestion") or {}

    criticos = {int(f[0]) for f in bd.filas("SELECT id_credito FROM tb_credito WHERE estado <> 'CANCELADO' AND dias_mora > 90")}
    lista = visitas("CARTERA")
    comprobar("CU-6.2 visitas: cartera recibe los créditos con más de 90 días de mora y ningún otro",
              credito in criticos and set(lista) == criticos, f"{len(lista)} de {len(criticos)}")
    calle = bd.valor(f"SELECT s.calle_principal FROM tb_credito c JOIN tb_socio s ON s.id_socio = c.id_socio WHERE c.id_credito = {credito}")
    v = lista.get(credito) or {}
    comprobar("CU-6.2 visitas: cada fila trae al deudor con la cédula enmascarada y su domicilio",
              bool(v.get("socio")) and "*" in str(v.get("cedula")) and bool(calle) and v.get("callePrincipal") == calle, str(calle))
    antes, sin_asignar = gestion_del_dia(), credito not in visitas("COBRANZA")
    asignado, estados = [], []
    for accion in ("VISITA", "NOTIFICACION"):
        _, g = api.llamar("POST", "/cobranzas", t["CARTERA"], {"idCredito": credito, "fase": "JUDICIAL", "idGestor": gestor})
        asignado.append(credito in visitas("COBRANZA"))
        estados.append(api.llamar("PUT", f"/cobranzas/{(g or {}).get('idGestion')}", t["COBRANZA"],
                                  {"accion": accion, "resultado": "CONTACTADO"})[0])
    comprobar("CU-6.2 visitas: el gestor ve el caso solo mientras lo tiene asignado y registra VISITA y NOTIFICACION",
              sin_asignar and asignado == [True, True] and estados == [200, 200] and credito not in visitas("COBRANZA"),
              f"asignado={asignado} registro={estados}")
    despues = gestion_del_dia()
    suma = {k: int(despues.get(k) or 0) - int(antes.get(k) or 0) for k in ("ejecutadas", "visitas")}
    comprobar("CU-6.2 visitas: el reporte diario suma la VISITA y la NOTIFICACION del día", suma == {"ejecutadas": 2, "visitas": 2}, str(suma))


def probar_recaudos(api: Api, bd: Oracle, t: dict, t_ajeno: str, credito: int) -> None:
    """CU-6.2: el gestor propone lo recaudado en su caso y el crédito solo cambia cuando Operaciones lo confirma; pagos con comprobante único."""
    recibo, clave = f"E2E-{uuid.uuid4().hex[:12]}".upper(), str(uuid.uuid4())

    def pagos() -> int:
        return int(bd.valor(f"SELECT COUNT(*) FROM tb_pago WHERE id_credito = {credito}"))

    antes = pagos()
    st_ajeno, _ = api.llamar("POST", f"/cartera/{credito}/recaudos", t_ajeno, {"monto": 1, "comprobante": recibo})
    st, r = api.llamar("POST", f"/cartera/{credito}/recaudos", t["COBRANZA"], {"monto": 1, "comprobante": recibo})
    comprobar("CU-6.2 recaudo: propone solo el gestor del caso y no registra el pago → 404, 201",
              (st_ajeno, st, (r or {}).get("estado"), pagos()) == (404, 201, "PROPUESTO", antes), f"{st_ajeno} {st}")
    st, c = api.llamar("POST", f"/recaudos/{(r or {}).get('idRecaudo')}/confirmacion", t["OPERACIONES"])
    otra, _ = api.llamar("POST", f"/recaudos/{(r or {}).get('idRecaudo')}/confirmacion", t["OPERACIONES"])
    comprobar("CU-6.2 recaudo: Operaciones lo confirma una sola vez y se registra el pago → 200, 409",
              (st, otra, (c or {}).get("estado"), pagos()) == (200, 409, "CONFIRMADO", antes + 1), f"{st} {otra} pagos={pagos() - antes}")
    ruta, cuerpo = f"/cartera/{credito}/pagos", {"monto": 1, "comprobante": recibo + "-V", "clave": clave}
    r = [api.llamar("POST", ruta, t["OPERACIONES"], x) for x in ({"monto": 1}, cuerpo, cuerpo, cuerpo | {"clave": str(uuid.uuid4())})]
    comprobar("Ventanilla: sin comprobante 422; repetir la clave devuelve el mismo pago; comprobante repetido 409",
              [x[0] for x in r] == [422, 200, 200, 409] and r[1][1].get("idPago") == r[2][1].get("idPago")
              and (r[3][1] or {}).get("codigo") == "COMPROBANTE_REPETIDO" and pagos() == antes + 2, str([x[0] for x in r]))


def probar_kyc(api: Api, bd: Oracle, t: dict, producto: int) -> None:
    """US-02 · CU-1.2 contra Oracle: los fallos sobreviven a la reversión, el Jefe de Agencia desbloquea y PLA/FT no depende del código."""
    libres = [f[0] for f in bd.filas("""SELECT s.identificacion FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x
                 WHERE x.id_socio = s.id_socio AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                 ORDER BY s.identificacion DESC FETCH FIRST 2 ROWS ONLY""")]
    cedula, listada = libres
    bueno, malo = codigo_dactilar(cedula), "X9999Z0000"
    sid = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula, producto, 2500, 18, firma=True))[1]["idSolicitud"]

    def kyc(codigo: str, solicitud: int = sid) -> tuple[int, str | None]:
        st, r = api.llamar("POST", f"/solicitudes/{solicitud}/kyc", t["ASESOR"], {"codigoDactilar": codigo})
        return st, (r or {}).get("codigo") or (r or {}).get("resultado")

    def desbloquear(rol: str, motivo: str = "Cédula revisada en ventanilla") -> int:
        return api.llamar("POST", f"/solicitudes/{sid}/kyc/desbloqueo", t[rol], {"motivo": motivo})[0]

    def bitacora(accion: str) -> str:
        return bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = '{accion}' AND entidad = 'SOLICITUD' AND id_entidad = '{sid}'")

    pdf = {"tipo": "CEDULA", "archivo": ("cedula.pdf", PDF, "application/pdf")}
    st, _ = api.llamar("POST", f"/solicitudes/{sid}/documentos", t["ASESOR"], multipart=pdf)
    comprobar("CU-1.2 sin KYC válido no se suben documentos → 409", st == 409, str(st))
    with cf.ThreadPoolExecutor(8) as ex:
        codigos = [f.result() for f in [ex.submit(kyc, malo) for _ in range(8)]]
    fallos = bitacora("KYC_DACTILAR_NO_COINCIDE")
    comprobar("CU-1.2 ocho códigos erróneos simultáneos → 422 y solo 5 intentos en la bitácora",
              set(codigos) == {(422, "CODIGO_DACTILAR_INVALIDO")} and fallos == "5", f"{sorted(set(codigos))} fallos={fallos}")
    estado = bd.valor(f"SELECT estado FROM tb_solicitud_credito WHERE id_solicitud = {sid}")
    r = kyc(bueno)
    comprobar("CU-1.2 agotados los intentos, el código correcto tampoco pasa y la solicitud no se bloquea",
              r == (422, "CODIGO_DACTILAR_INVALIDO") and estado == "EN_PROCESO", f"{r} estado={estado}")
    r = [desbloquear("ASESOR"), desbloquear("ADMIN"), desbloquear("JEFE_AGENCIA", "corto"), desbloquear("JEFE_AGENCIA"), desbloquear("JEFE_AGENCIA")]
    comprobar("CU-1.2 desbloqueo: solo el Jefe de Agencia, con motivo y una vez → 403, 403, 422, 200, 409",
              r == [403, 403, 422, 200, 409] and bitacora("KYC_DACTILAR_DESBLOQUEO") == "1", str(r))
    r = [kyc(malo), kyc(bueno), kyc(bueno)]
    comprobar("CU-1.2 tras el desbloqueo se puede fallar, acertar y ya no repetir el KYC → 422, 200, 409",
              r == [(422, "CODIGO_DACTILAR_INVALIDO"), (200, "APROBADO"), (409, "ESTADO_INVALIDO")], str(r))
    validado = bd.valor(f"SELECT codigo_dactilar_validado FROM tb_validacion_kyc WHERE id_solicitud = {sid}")
    hashes = bd.valor("SELECT COUNT(*) FROM user_tab_columns WHERE table_name = 'TB_VALIDACION_KYC' AND column_name LIKE '%HASH%'")
    con_codigo = bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE UPPER(detalle) LIKE '%{bueno}%' OR UPPER(detalle) LIKE '%{malo}%'")
    comprobar("CU-1.2 Oracle guarda solo S/N, sin hash, y la bitácora no contiene el código",
              (validado, hashes, con_codigo) == ("S", "0", "0"), f"{validado} hash={hashes} bitácora={con_codigo}")

    sid_l = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(listada, producto, 2500, 18, firma=True))[1]["idSolicitud"]
    api.llamar("PUT", f"{api.base}/sim/externos/{listada}/listas", cuerpo={"ofac": "NO_SATISFACTORIO"})
    try:
        r = kyc(malo, sid_l)
        fila = bd.filas(f"""SELECT s.estado, k.resultado, k.codigo_dactilar_validado FROM tb_solicitud_credito s
                            JOIN tb_validacion_kyc k ON k.id_solicitud = s.id_solicitud WHERE s.id_solicitud = {sid_l}""")
        comprobar("CU-1.2 coincidencia PLA/FT con código erróneo → 422 BLOQUEADA_PLA_FT, BLOQUEADA y código en N",
                  r == (422, "BLOQUEADA_PLA_FT") and fila == [["BLOQUEADA", "RECHAZADO", "N"]], f"{r} {fila}")
    finally:
        api.llamar("PUT", f"{api.base}/sim/externos/{listada}/listas", cuerpo={})


def comprobar_vigencia(api: Api, bd: Oracle, asesor: str, id_socio: int, cedula: str, caso: str, esperado: str) -> None:
    """Contrastar la lista que consume BI con la autorización que la API entrega al asesor."""
    vista = bd.valor(f"SELECT consentimiento_vigente FROM lst_socios WHERE id_socio = {id_socio}")
    estado, ficha = api.llamar("GET", f"/core/socios/{cedula}", asesor)
    if not comprobar(f"AL-30: consulta de ficha ({caso})", estado == 200 and "consentimiento" in ficha, f"HTTP {estado}"):
        return
    vigente = "S" if ficha["consentimiento"] else "N"
    comprobar(f"AL-30: LST_SOCIOS y API coinciden ({caso})", vista == vigente == esperado,
              f"vista={vista}, API={vigente}, esperado={esperado}")


def consentimiento_version_anterior(api: Api, bd: Oracle, token: str, asesor: str,
                                  id_socio: int, cedula: str, producto: int) -> None:
    """AL-30 y AL-35: una firma de la versión anterior aún en plazo no habilita una solicitud."""
    revocar_autorizaciones(api, token)
    bd.ejecutar(f"""INSERT INTO tb_consentimiento_lopdp
                      (id_socio, nombres, cedula, canal, version_texto, firma_hash, vigente_hasta, metodo_verificacion)
                    SELECT id_socio, 'Prueba AL-30', identificacion, 'MOVIL', '2025.1', RPAD('A', 64, 'A'),
                           TRUNC(SYSDATE) + 1, 'CREDENCIALES' FROM tb_socio WHERE id_socio = {id_socio};""")
    try:
        versiones = bd.filas(f"""SELECT version_texto FROM tb_consentimiento_lopdp WHERE id_socio = {id_socio}
                                 AND revocado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)""")
        if not comprobar("AL-30: solo existe la versión anterior sin vencer", versiones == [["2025.1"]],
                         f"versiones en Oracle: {versiones}"):
            return
        comprobar_vigencia(api, bd, asesor, id_socio, cedula, "versión anterior", "N")
        contar = f"SELECT COUNT(*) FROM tb_solicitud_credito WHERE id_socio = {id_socio}"
        antes = int(bd.valor(contar))
        estado, respuesta = api.llamar("POST", "/solicitudes", asesor, formulario(cedula, producto, 5000, 24, firma=False))
        codigo = respuesta.get("codigo") if isinstance(respuesta, dict) else None
        nuevas = int(bd.valor(contar)) - antes
        comprobar("AL-30: versión anterior sin firma nueva → 403 y cero solicitudes nuevas en Oracle",
                  estado == 403 and codigo == "SIN_CONSENTIMIENTO_LOPDP" and nuevas == 0,
                  f"HTTP {estado}, código={codigo}, nuevas={nuevas}")
    finally:
        revocar_autorizaciones(api, token)


def consentimiento_concurrente(api: Api, bd: Oracle, token: str, id_socio: int, asesor: str, cedula: str) -> None:
    """AL-30: solo con la socia de demostración y el Oracle desechable del E2E."""
    ruta = "/movil/consentimientos"
    version = FIRMA["versionTexto"]
    tabla = f"FROM tb_consentimiento_lopdp WHERE id_socio = {id_socio} AND version_texto = '{version}'"
    vigentes = tabla + " AND revocado = 'N' AND reemplazado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)"

    inicio = threading.Barrier(2, timeout=15)

    def firmar(en_paralelo: bool = False):
        if en_paralelo:
            inicio.wait()
        return api.llamar("POST", ruta, token, FIRMA)

    def ids_vigentes(lista):
        return [str(c["idConsentimiento"]) for c in lista if c["versionTexto"] == version and c["revocado"] is False and c["reemplazado"] is False]

    revocar_autorizaciones(api, token)
    if not comprobar("AL-30: sin firmas vigentes antes del doble envío", bd.valor("SELECT COUNT(*) " + vigentes) == "0"):
        return

    with cf.ThreadPoolExecutor(max_workers=2) as pool:
        envios = [pool.submit(firmar, en_paralelo=True) for _ in range(2)]
        respuestas = [envio.result() for envio in envios]
    estados = [estado for estado, _ in respuestas]
    filas = bd.filas("SELECT id_consentimiento, metodo_verificacion " + vigentes)
    if not comprobar("AL-30: dos firmas simultáneas crean una autorización vigente en Oracle",
                     estados == [201, 201] and len(filas) == 1, f"HTTP {estados}, vigentes={len(filas)}"):
        return
    anterior, metodo = filas[0]
    comprobar_vigencia(api, bd, asesor, id_socio, cedula, "doble envío de la versión actual", "S")
    comprobar("AL-30: el servidor registra el método de la firma móvil", metodo == "CREDENCIALES")
    comprobar("AL-30: cada envío ve una sola firma vigente y la que queda en Oracle es la última",
              all(len(ids_vigentes(lista)) == 1 for _, lista in respuestas) and [anterior] in [ids_vigentes(lista) for _, lista in respuestas])

    estado, lista = api.llamar("POST", f"{ruta}/{anterior}/revocacion", token)
    restantes = int(bd.valor("SELECT COUNT(*) " + vigentes))
    if not comprobar("AL-30: revocar deja cero autorizaciones vigentes",
                     estado == 200 and not ids_vigentes(lista) and restantes == 0,
                     f"HTTP {estado}, vigentes={restantes}"):
        return
    comprobar_vigencia(api, bd, asesor, id_socio, cedula, "revocación", "N")
    estado, lista = firmar()
    nuevas = bd.filas("SELECT id_consentimiento, metodo_verificacion " + vigentes)
    historico = bd.valor(f"SELECT revocado {tabla} AND id_consentimiento = {int(anterior)}")
    comprobar("AL-30: nueva firma tras revocación conserva el historial",
              estado == 201 and len(nuevas) == 1 and nuevas[0][0] != anterior
              and ids_vigentes(lista) == [nuevas[0][0]] and nuevas[0][1] == "CREDENCIALES" and historico == "S")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--api", default="http://localhost:8080")
    origen = ap.add_mutually_exclusive_group(required=True)
    origen.add_argument("--oracle-contenedor", help="contenedor Docker de Oracle")
    origen.add_argument("--oracle-exec", help='prefijo para ejecutar en el pod de Oracle, p. ej. "kubectl -n pjl-credito exec -i oracle-0 -c oracle --"')
    ap.add_argument("--ml-contenedor")
    ap.add_argument("--api-contenedor")
    ap.add_argument("--k8s-namespace", help="Kubernetes: E escala scoring-ml a 0 y F mata un pod de core-api (equivalentes de Docker)")
    ap.add_argument("--k8s-caida-pod", help="Kubernetes: pod de core-api que se mata en la prueba F")
    ap.add_argument("--api-caida", help="Kubernetes: URL que llega a --k8s-caida-pod (port-forward pod/<nombre>)")
    ap.add_argument("--exigir-completo", action="store_true",
                    help="falla si alguna sección queda OMITIDA (CI y evidencias: ninguna prueba se salta por accidente)")
    ap.add_argument("--sin-correo", action="store_true",
                    help="el entorno no tiene SMTP (kind): el aviso de bloqueo no sale y su enlace debe quedar anulado")
    ap.add_argument("--correo", default="http://localhost:8025", help="Mailpit: de ahí se lee el enlace para recuperar la clave")
    ap.add_argument("--programador-rapido", action="store_true",
                    help="core-api corre con PJL_PROGRAMADOR_MONITOREO/PROVISIONES/CONSERVACION cada pocos segundos y recuperación corta")
    a = ap.parse_args()
    conexion = os.environ.get("PJL_E2E_ORACLE_CONEXION")
    if not conexion:
        print("Falta PJL_E2E_ORACLE_CONEXION (usuario/clave@//host:puerto/servicio).")
        return 2
    prefijo = ["docker", "exec", "-i", a.oracle_contenedor] if a.oracle_contenedor else a.oracle_exec.split()
    api, bd = Api(a.api), Oracle(prefijo, conexion)
    consumo = int(bd.valor("SELECT MIN(id_producto) FROM tb_producto_credito WHERE segmento = 'CONSUMO' AND activo = 'S'"))

    st, demo = api.llamar("GET", "/auth/demo")
    if st != 200:
        print(f"core-api no responde en {a.api}: {st}")
        return 2
    clave = demo["clave"]
    usuarios = {}
    for p in demo["personal"]:
        usuarios.setdefault(p["rol"], p["usuario"])
    t = {rol: api.login(u, clave) for rol, u in usuarios.items()}
    cedula_socia = demo["socio"]["usuario"]
    t_socia = api.login(cedula_socia, clave, app="movil")
    id_socia = int(bd.valor(f"SELECT id_socio FROM tb_socio WHERE identificacion = '{cedula_socia}'"))

    leer_autorizacion(api)
    consentimiento_version_anterior(api, bd, t_socia, t["ASESOR"], id_socia, cedula_socia, consumo)
    consentimiento_concurrente(api, bd, t_socia, id_socia, t["ASESOR"], cedula_socia)

    # =========================================================== A. autorización vertical
    matriz = [
        ("SOCIO en el canal del personal", t_socia, "GET", "/cartera", None, 403),
        ("SOCIO en expedientes", t_socia, "GET", "/solicitudes/1", None, 403),
        ("SOCIO asigna cobranza", t_socia, "POST", "/cobranzas", {"idCredito": 1}, 403),
        ("ASESOR en la app del socio", t["ASESOR"], "GET", "/movil/inicio", None, 403),
        ("COBRANZA asigna casos", t["COBRANZA"], "POST", "/cobranzas", {"idCredito": 1}, 403),
        ("ASESOR ejecuta cobranza", t["ASESOR"], "PUT", "/cobranzas/1", {"accion": "LLAMADA", "resultado": "CONTACTADO"}, 403),
        ("ASESOR registra pagos", t["ASESOR"], "POST", "/cartera/1/pagos", {"monto": 1}, 403),
        ("COBRANZA registra pagos", t["COBRANZA"], "POST", "/cartera/1/pagos", {"monto": 1}, 403),
        ("COBRANZA confirma recaudos", t["COBRANZA"], "POST", "/recaudos/1/confirmacion", None, 403),
        ("ADMIN registra solicitudes", t["ADMIN"], "POST", "/solicitudes", {}, 403),
        ("ADMIN emite fallos del comité", t["ADMIN"], "PUT", "/decisiones/1/comite/fallo", {"dictamen": "APROBADO"}, 403),
        ("ADMIN desembolsa", t["ADMIN"], "POST", "/desembolsos", {"idSolicitud": 1}, 403),
        ("ADMIN registra pagos", t["ADMIN"], "POST", "/cartera/1/pagos", {"monto": 1}, 403),
        ("ADMIN sí lee los parámetros", t["ADMIN"], "GET", "/parametros", None, 200),
        ("COMITE desembolsa", t["COMITE"], "POST", "/desembolsos", {"idSolicitud": 1}, 403),
        ("ANALISTA atiende alertas de cartera", t["ANALISTA"], "POST", "/alertas/1/atencion", None, 403),
        # Lecturas con datos de socios: mínimo privilegio (frontera/Acceso.groovy)
        ("COBRANZA lee la bandeja", t["COBRANZA"], "GET", "/solicitudes", None, 403),
        ("COBRANZA lee un expediente", t["COBRANZA"], "GET", "/solicitudes/1", None, 403),
        ("COBRANZA descarga un documento", t["COBRANZA"], "GET", "/solicitudes/1/documentos/1/archivo", None, 403),
        ("CARTERA lee un expediente", t["CARTERA"], "GET", "/solicitudes/1", None, 403),
        ("OPERACIONES consulta saldos en el core", t["OPERACIONES"], "GET", f"/core/socios/{cedula_socia}", None, 403),
        ("ASESOR lee la cartera", t["ASESOR"], "GET", "/cartera", None, 403),
        ("CUMPLIMIENTO lee la lista de visitas", t["CUMPLIMIENTO"], "GET", "/cobranzas/visitas", None, 403),
        ("COBRANZA sí lee la cartera", t["COBRANZA"], "GET", "/cartera", None, 200),
        ("CUMPLIMIENTO sí lee la bandeja", t["CUMPLIMIENTO"], "GET", "/solicitudes", None, 200),
        ("CUMPLIMIENTO emite fallos del comité", t["CUMPLIMIENTO"], "PUT", "/decisiones/1/comite/fallo", {"veredicto": "APROBADO"}, 403),
    ]
    for nombre, tok, metodo, ruta, cuerpo, esperado in matriz:
        st, _ = api.llamar(metodo, ruta, tok, cuerpo)
        comprobar(f"Autorización vertical: {nombre} → {esperado}", st == esperado, str(st))

    # Alcance: lo de otra agencia o sin gestión asignada responde igual que lo que no existe
    otra_sol = bd.valor("SELECT MIN(id_solicitud) FROM tb_solicitud_credito WHERE agencia <> 'Loja Centro'")
    otra_ced = bd.valor("SELECT MIN(identificacion) FROM tb_socio WHERE agencia <> 'Loja Centro' AND estado = 'ACTIVO'")
    sin_gestion = bd.valor(f"""SELECT MIN(c.id_credito) FROM tb_credito c WHERE NOT EXISTS (SELECT 1 FROM tb_gestion_cobranza g JOIN tb_usuario u
                                ON u.id_usuario = g.id_usuario WHERE g.id_credito = c.id_credito AND g.estado = 'ASIGNADA' AND u.usuario = '{usuarios['COBRANZA']}')""")
    for rol, ruta, inexistente in (("ASESOR", f"/solicitudes/{otra_sol}", "/solicitudes/999999999"),
                                   ("JEFE_AGENCIA", f"/solicitudes/{otra_sol}", "/solicitudes/999999999"),
                                   ("ASESOR", f"/core/socios/{otra_ced}", "/core/socios/1104680135"),
                                   ("COBRANZA", f"/cartera/{sin_gestion}", "/cartera/999999999")):
        ajeno, nada = (api.llamar("GET", x, t[rol]) for x in (ruta, inexistente))
        comprobar(f"Alcance de {rol}: GET {ruta.rsplit('/', 1)[0]} fuera de su alcance → 404, igual que lo inexistente",
                  ajeno[0] == nada[0] == 404 and (ajeno[1] or {}).get("detail") == (nada[1] or {}).get("detail"), f"{ajeno[0]} {nada[0]}")
    agencias = {s.get("agencia") for s in api.llamar("GET", "/solicitudes", t["ASESOR"])[1] or []}
    comprobar("Alcance de ASESOR: la bandeja trae solo su agencia", agencias == {"Loja Centro"}, str(agencias))

    cab, carga, firma = t["ANALISTA"].split(".")
    reclamos = json.loads(base64.urlsafe_b64decode(carga + "=" * (-len(carga) % 4)))
    reclamos["rol"] = "ADMIN"
    st, _ = api.llamar("GET", "/cartera", f"{cab}.{b64url(json.dumps(reclamos).encode())}.{firma}")
    comprobar("JWT con el rol alterado (firma inválida) → 401", st == 401, str(st))
    st, _ = api.llamar("GET", "/cartera", f"{b64url(json.dumps({'alg': 'none', 'typ': 'JWT'}).encode())}.{b64url(json.dumps(reclamos).encode())}.")
    comprobar("JWT sin firma (alg=none) → 401", st == 401, str(st))
    st, _ = api.llamar("POST", "/auth/login", cuerpo={"usuario": usuarios["ASESOR"], "clave": clave, "app": "movil"})
    comprobar("El personal no inicia sesión en la app del socio", st in (401, 403), str(st))

    # El panel es de todo el personal, pero las filas con nombres de socios van solo a quien abre ese detalle
    con_alerta = int(bd.valor(f"""SELECT COUNT(*) FROM tb_alerta_cartera a WHERE a.atendida = 'N' AND a.id_credito IN (SELECT g.id_credito FROM tb_gestion_cobranza g
                                   JOIN tb_usuario u ON u.id_usuario = g.id_usuario WHERE g.estado = 'ASIGNADA' AND u.usuario = '{usuarios['COBRANZA']}')""")) > 0
    for rol, ve_rec, ve_ale in (("COBRANZA", False, con_alerta), ("ASESOR", True, False), ("CUMPLIMIENTO", True, False), ("RIESGO", True, True)):
        st, p = api.llamar("GET", "/panel", t[rol])
        n = (len(p["recientes"]), len(p["alertas"])) if st == 200 else None
        comprobar(f"Panel de {rol}: recientes={'sí' if ve_rec else 'no'} alertas={'sí' if ve_ale else 'no'}",
                  st == 200 and (n[0] > 0) == ve_rec and (n[1] > 0) == ve_ale, f"{st} {n}")
    # Tres claves malas seguidas bloquean la cuenta; ni la correcta entra hasta que vence el bloqueo (SEPS 2026-0157 Art. 8.8)
    victima = usuarios["JEFE_AGENCIA"]
    malos = [api.llamar("POST", "/auth/login", cuerpo={"usuario": victima, "clave": f"mala-{i}", "app": "web"})[0] for i in range(3)]
    st, _ = api.llamar("POST", "/auth/login", cuerpo={"usuario": victima, "clave": clave, "app": "web"})
    comprobar("Fuerza bruta: tras 3 fallos, la clave correcta también se rechaza → 401", malos == [401] * 3 and st == 401, f"{malos} {st}")
    n = int(bd.valor(f"""SELECT COUNT(*) FROM tb_auditoria WHERE usuario = '{victima}' AND accion = 'LOGIN_BLOQUEADO'
                          AND fecha > LOCALTIMESTAMP - NUMTODSINTERVAL(5, 'MINUTE')"""))
    comprobar("Fuerza bruta: el bloqueo queda en la bitácora", n >= 1, str(n))
    bd.ejecutar(f"UPDATE tb_usuario SET bloqueado_hasta = LOCALTIMESTAMP - NUMTODSINTERVAL(1, 'MINUTE') WHERE usuario = '{victima}';")
    st, _ = api.llamar("POST", "/auth/login", cuerpo={"usuario": victima, "clave": clave, "app": "web"})
    comprobar("Fuerza bruta: vencido el bloqueo, la clave correcta entra → 200", st == 200, str(st))
    def entrar(_: int) -> int:
        return api.llamar("POST", "/auth/login", cuerpo={"usuario": victima, "clave": clave, "app": "web"})[0]

    with cf.ThreadPoolExecutor(6) as ex:
        sts = list(ex.map(entrar, range(6)))
    comprobar("Seis ingresos a la vez con la clave correcta: ninguno se rechaza", sts == [200] * 6, str(sts))
    with cf.ThreadPoolExecutor(6) as ex:
        sts = list(ex.map(lambda i: api.llamar("POST", "/auth/login", cuerpo={"usuario": victima, "clave": f"mala-{i}", "app": "web"})[0], range(6)))
    marca = bd.valor(f"SELECT intentos_fallidos FROM tb_usuario WHERE usuario = '{victima}' AND bloqueado_hasta > LOCALTIMESTAMP")
    comprobar("Seis claves malas a la vez: todas se rechazan, la cuenta se bloquea y el resto no suma", sts == [401] * 6 and marca == "4", f"{sts} {marca}")
    # Personal bloqueado: restablecer la clave también desbloquea (después se repone la clave de demostración)
    original = bd.valor(f"SELECT clave_hash FROM tb_usuario WHERE usuario = '{victima}'")
    ficha = "e2e" + os.urandom(30).hex()[:40]
    bd.ejecutar(f"INSERT INTO tb_recuperacion_clave (id_usuario, hash_token, expira) SELECT id_usuario, '{hashlib.sha256(ficha.encode()).hexdigest()}', LOCALTIMESTAMP + NUMTODSINTERVAL(5, 'MINUTE') FROM tb_usuario WHERE usuario = '{victima}';")
    st_res, _ = api.llamar("POST", "/auth/recuperar/restablecer", cuerpo={"token": ficha, "clave": "Otra-clave-2026"})
    st, _ = api.llamar("POST", "/auth/login", cuerpo={"usuario": victima, "clave": "Otra-clave-2026", "app": "web"})
    bd.ejecutar(f"UPDATE tb_usuario SET clave_hash = '{original}' WHERE usuario = '{victima}';")
    comprobar("Restablecer la clave desbloquea la cuenta: entra con la nueva → 200", (st_res, st) == (200, 200), f"{st_res} {st}")
    probar_recuperacion(api, bd, None if a.sin_correo else a.correo.rstrip("/"), usuarios["RIESGO"], usuarios["OPERACIONES"])
    # Cambiar la clave cerró las sesiones de esas dos cuentas
    t |= {rol: api.login(usuarios[rol], clave) for rol in ("JEFE_AGENCIA", "RIESGO")}
    # Socio bloqueado por un tercero: el aviso deja un enlace de desbloqueo (solo el hash llega a la base) y no se repite
    cond = f"FROM tb_recuperacion_clave r JOIN tb_usuario u ON u.id_usuario = r.id_usuario WHERE u.usuario = '{cedula_socia}' AND r.usado IS NULL AND r.expira > LOCALTIMESTAMP"
    for _ in range(2):
        for i in range(3):
            api.llamar("POST", "/auth/login", cuerpo={"usuario": cedula_socia, "clave": f"mala-{i}", "app": "movil"})
        n = int(bd.valor(f"SELECT COUNT(*) {cond}"))
        for _ in range(10 if a.sin_correo else 0):   # el envío es asíncrono: se espera a que falle y anule el enlace
            if n == 0:
                break
            time.sleep(1)
            n = int(bd.valor(f"SELECT COUNT(*) {cond}"))
        bd.ejecutar(f"UPDATE tb_usuario SET bloqueado_hasta = LOCALTIMESTAMP - NUMTODSINTERVAL(1, 'MINUTE') WHERE usuario = '{cedula_socia}';")
    con_correo = int(bd.valor(f"SELECT COUNT(correo) FROM tb_socio WHERE id_socio = {id_socia}"))
    if a.sin_correo:
        comprobar("Socia bloqueada dos veces sin SMTP: el enlace que no se pudo enviar queda anulado", n == 0, f"enlaces={n} con correo={con_correo}")
    else:
        comprobar("Socia bloqueada dos veces: un solo enlace de desbloqueo vigente", n == con_correo, f"enlaces={n} con correo={con_correo}")
    # El token real solo viaja en el correo: se siembra uno conocido para probar el canje
    ficha = "e2e" + os.urandom(30).hex()[:40]
    huella = hashlib.sha256(f"desbloqueo:{ficha}".encode()).hexdigest()
    bd.ejecutar(f"INSERT INTO tb_recuperacion_clave (id_usuario, hash_token, expira) SELECT id_usuario, '{huella}', LOCALTIMESTAMP + NUMTODSINTERVAL(5, 'MINUTE') FROM tb_usuario WHERE usuario = '{cedula_socia}';")
    for i in range(3):
        api.llamar("POST", "/auth/login", cuerpo={"usuario": cedula_socia, "clave": f"mala-{i}", "app": "movil"})
    st_clave, _ = api.llamar("POST", "/auth/recuperar/restablecer", cuerpo={"token": ficha, "clave": "Otra-clave-2026"})
    st_des, _ = api.llamar("POST", "/auth/recuperar/desbloquear", cuerpo={"token": ficha})
    st_rep, _ = api.llamar("POST", "/auth/recuperar/desbloquear", cuerpo={"token": ficha})
    st, _ = api.llamar("POST", "/auth/login", cuerpo={"usuario": cedula_socia, "clave": clave, "app": "movil"})
    comprobar("Enlace de desbloqueo: no cambia la clave (410), desbloquea (200), no se repite (410) y la socia entra",
              (st_clave, st_des, st_rep, st) == (410, 200, 410, 200), f"{st_clave} {st_des} {st_rep} {st}")

    # =========================================================== B. autorización horizontal (IDOR)
    # Solicitud ajena que el dueño sí podría desistir: así el 404 se debe a la propiedad y no al estado
    ajena_sol = bd.valor(f"""SELECT MIN(s.id_solicitud) FROM tb_solicitud_credito s LEFT JOIN tb_condicion_credito c
                              ON c.id_solicitud = s.id_solicitud WHERE s.id_socio <> {id_socia}
                              AND s.estado IN ('EN_PROCESO','EN_COMITE','APROBADA') AND NVL(c.contrato_firmado, 'N') = 'N'""")
    sol_creada = None
    if not ajena_sol:
        cedula_ajena = bd.valor(f"""SELECT MAX(s.identificacion) FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND s.id_socio <> {id_socia} AND s.estado = 'ACTIVO'
                                     AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x WHERE x.id_socio = s.id_socio
                                                     AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                                     AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.dias_mora > 0)""")
        sol_creada, _, _ = consolidar(api, t, cedula_ajena, consumo, 2500, 18, sueldo=5200, activos=ACTIVOS_SOLVENTES)
        ajena_sol = str(sol_creada)
    ajeno_cred = bd.valor(f"SELECT MIN(id_credito) FROM tb_credito WHERE id_socio <> {id_socia} AND estado <> 'CANCELADO'")
    ajeno_cons = bd.valor(f"""SELECT MIN(id_consentimiento) FROM tb_consentimiento_lopdp WHERE id_socio <> {id_socia}
                               AND revocado = 'N' AND vigente_hasta >= TRUNC(SYSDATE)""")
    estado_ajena = bd.valor(f"SELECT estado FROM tb_solicitud_credito WHERE id_solicitud = {ajena_sol}")
    comprobar("IDOR: hay una solicitud ajena desistible, un crédito ajeno y un consentimiento ajeno vigente",
              estado_ajena in ("EN_PROCESO", "EN_COMITE", "APROBADA") and bool(ajeno_cred) and bool(ajeno_cons),
              f"solicitud {ajena_sol} ({estado_ajena}) crédito {ajeno_cred} consentimiento {ajeno_cons}")
    antes = foto_ajena(bd, ajena_sol, ajeno_cred, ajeno_cons)
    inexistente = 999999999
    pdf = {"tipo": "CEDULA", "archivo": ("cedula.pdf", PDF, "application/pdf")}
    desistir = {"estado": "DESISTIDA", "motivo": "IDOR"}
    # (nombre, método, ruta, id ajeno, cuerpo, multipart, comparar el cuerpo del 404 con el de un id inexistente)
    for nombre, metodo, ruta, ident, cuerpo, multipart, comparar in [
        ("lee la solicitud de otro socio", "GET", "/movil/solicitudes/{}", ajena_sol, None, None, True),
        ("desiste la solicitud de otro socio", "PATCH", "/movil/solicitudes/{}", ajena_sol, desistir, None, True),
        ("envía la solicitud de otro socio", "POST", "/movil/solicitudes/{}/envio", ajena_sol, None, None, True),
        ("lee el crédito de otro socio", "GET", "/movil/creditos/{}", ajeno_cred, None, None, True),
        ("paga el crédito de otro socio", "POST", "/movil/creditos/{}/pagos", ajeno_cred, {"monto": 5}, None, True),
        ("valida la identidad en la solicitud de otro socio", "POST", "/movil/solicitudes/{}/kyc", ajena_sol, None, None, False),
        ("sube un documento a la solicitud de otro socio", "POST", "/movil/solicitudes/{}/documentos", ajena_sol, None, pdf, False),
        ("acepta la oferta de otro socio", "POST", "/movil/solicitudes/{}/aceptacion", ajena_sol, None, None, False),
        ("revoca el consentimiento de otro socio", "POST", "/movil/consentimientos/{}/revocacion", ajeno_cons, None, None, False),
    ]:
        st, r = api.llamar(metodo, ruta.format(ident), t_socia, cuerpo, multipart=multipart)
        comprobar(f"Autorización horizontal: la socia {nombre} → 404", st == 404, str(st))
        if comparar:
            st_n, r_n = api.llamar(metodo, ruta.format(inexistente), t_socia, cuerpo)
            # `instance` lleva la ruta (con el id): se comparan estado, código y mensaje
            ajeno_r, nulo_r = [(x, (y or {}).get("codigo"), (y or {}).get("detail")) for x, y in ((st, r), (st_n, r_n))]
            comprobar(f"Autorización horizontal: {nombre} responde igual que un id inexistente", ajeno_r == nulo_r, f"{ajeno_r} vs {nulo_r}")
    despues = foto_ajena(bd, ajena_sol, ajeno_cred, ajeno_cons)
    cambios = [k for k in antes if antes[k] != despues[k]]
    comprobar("IDOR sin efectos: solicitud, crédito y consentimiento ajenos quedan idénticos en Oracle", not cambios,
              " ".join(f"{k}: {antes[k]} → {despues[k]}" for k in cambios))
    if sol_creada:
        api.llamar("PATCH", f"/solicitudes/{sol_creada}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin del E2E"})

    # =========================================================== C. CU-6.2 cobranza
    # El caso temprano termina en DEMANDA (crédito JUDICIAL): se toma el crédito en mora no judicial con más días
    temprana = bd.valor("""SELECT id_credito FROM tb_credito WHERE estado IN ('VIGENTE','VENCIDO') AND saldo_capital >= 100
                           ORDER BY dias_mora DESC, id_credito FETCH FIRST 1 ROWS ONLY""")
    preventiva = bd.valor("SELECT MIN(id_credito) FROM tb_credito WHERE estado = 'VIGENTE' AND dias_mora = 0")
    id_gestor = bd.valor(f"SELECT id_usuario FROM tb_usuario WHERE usuario = '{usuarios['COBRANZA']}'")
    sql_audit = f"""SELECT accion, COUNT(*) FROM tb_auditoria WHERE entidad = 'CREDITO' AND id_entidad IN ('{temprana}','{preventiva}')
                     AND accion IN ('ASIGNAR_COBRANZA','EJECUTAR_COBRANZA') AND ip_origen IS NOT NULL AND usuario IS NOT NULL
                     GROUP BY accion"""
    audit_antes = {f[0]: int(f[1]) for f in bd.filas(sql_audit)}
    st, g = api.llamar("POST", "/cobranzas", t["CARTERA"], {"idCredito": int(temprana), "fase": "TEMPRANA", "idGestor": int(id_gestor)})
    comprobar("CU-6.2 cartera asigna cobranza temprana → 201 ASIGNADA", st == 201 and (g or {}).get("estado") == "ASIGNADA", f"{st}")
    id_g = (g or {}).get("idGestion")
    st, _ = api.llamar("POST", "/cobranzas", t["CARTERA"], {"idCredito": int(temprana), "fase": "AMISTOSA"})
    comprobar("CU-6.2 fase de cobranza fuera del catálogo → 422", st == 422, str(st))
    st, _ = api.llamar("POST", "/cobranzas", t["CARTERA"], {"idCredito": int(temprana),
                                                            "idGestor": int(bd.valor(f"SELECT id_usuario FROM tb_usuario WHERE usuario = '{usuarios['ASESOR']}'"))})
    comprobar("CU-6.2 asignar a un usuario sin rol de cobranza → 422", st == 422, str(st))

    # Un segundo gestor (de prueba) no puede ejecutar un caso ajeno
    bd.ejecutar("""MERGE INTO tb_usuario u USING (SELECT 'e2e_gestor2' usuario FROM dual) x ON (u.usuario = x.usuario)
                   WHEN MATCHED THEN UPDATE SET u.activo = 'S'
                   WHEN NOT MATCHED THEN INSERT (usuario, nombre_completo, rol, agencia, clave_hash, activo)
                   VALUES ('e2e_gestor2', 'Gestor E2E 2', 'COBRANZA', (SELECT agencia FROM tb_usuario WHERE usuario = '"""
                + usuarios["COBRANZA"] + "'), (SELECT clave_hash FROM tb_usuario WHERE usuario = '"""
                + usuarios["COBRANZA"] + "'), 'S');")
    # Sesión: se renueva sin volver a ingresar y, al salir, ningún token de la cuenta sigue valiendo
    t_sesion = api.login("e2e_gestor2", clave)
    st_ren, ren = api.llamar("POST", "/auth/renovar", t_sesion)
    t_renovado = (ren or {}).get("token")
    antes = api.llamar("GET", "/auth/yo", t_renovado)[0]
    st_sal, _ = api.llamar("POST", "/auth/salir", t_renovado)
    despues = [api.llamar("GET", "/auth/yo", x)[0] for x in (t_sesion, t_renovado)]
    comprobar("Sesión: renovar → 200, salir → 204 y los tokens anteriores → 401",
              (st_ren, antes, st_sal, despues) == (200, 200, 204, [401, 401]), f"{st_ren} {antes} {st_sal} {despues}")
    t_baja = api.login("e2e_gestor2", clave)
    bd.ejecutar("UPDATE tb_usuario SET activo = 'N' WHERE usuario = 'e2e_gestor2';")
    st, _ = api.llamar("GET", "/auth/yo", t_baja)
    bd.ejecutar("UPDATE tb_usuario SET activo = 'S' WHERE usuario = 'e2e_gestor2';")
    comprobar("Sesión: una cuenta desactivada pierde el acceso en la siguiente petición → 401", st == 401, str(st))
    t_gestor2 = api.login("e2e_gestor2", clave)
    st, _ = api.llamar("PUT", f"/cobranzas/{id_g}", t_gestor2, {"accion": "LLAMADA", "resultado": "CONTACTADO"})
    comprobar("CU-6.2 un gestor no ejecuta el caso asignado a otro → 404", st == 404, str(st))
    probar_recaudos(api, bd, t, t_gestor2, int(temprana))
    st, _ = api.llamar("PUT", f"/cobranzas/{id_g}", t["COBRANZA"], {"accion": "LLAMADA", "resultado": "PROMESA_PAGO"})
    comprobar("CU-6.2 promesa de pago sin fecha → 422", st == 422, str(st))
    compromiso = (hoy_ecuador() + timedelta(days=7)).isoformat()
    st, r = api.llamar("PUT", f"/cobranzas/{id_g}", t["COBRANZA"], {"accion": "LLAMADA", "resultado": "PROMESA_PAGO",
                                                                     "fechaCompromiso": compromiso, "montoCompromiso": 50})
    fila = bd.filas(f"SELECT estado, accion, resultado, TO_CHAR(fecha_compromiso,'YYYY-MM-DD') FROM tb_gestion_cobranza WHERE id_gestion = {id_g}")
    abiertas = bd.valor(f"SELECT COUNT(*) FROM tb_alerta_cartera WHERE id_credito = {temprana} AND atendida = 'N'")
    comprobar("CU-6.2 ejecución persistida en tb_gestion_cobranza y alertas del crédito atendidas",
              st == 200 and fila and fila[0] == ["EJECUTADA", "LLAMADA", "PROMESA_PAGO", compromiso] and abiertas == "0",
              f"{st} {fila} alertas abiertas={abiertas}")
    st, _ = api.llamar("PUT", f"/cobranzas/{id_g}", t["COBRANZA"], {"accion": "LLAMADA", "resultado": "CONTACTADO"})
    comprobar("CU-6.2 ejecutar dos veces la misma gestión → 409", st == 409, str(st))
    st, gp = api.llamar("POST", "/cobranzas", t["CARTERA"], {"idCredito": int(preventiva), "fase": "PREVENTIVA"})
    st2, _ = api.llamar("PUT", f"/cobranzas/{(gp or {}).get('idGestion')}", t["COBRANZA"], {"accion": "MENSAJE", "resultado": "CONTACTADO"})
    comprobar("CU-6.2 cobranza preventiva sobre un crédito al día → 201 y 200",
              st == 201 and st2 == 200 and bd.valor(f"SELECT fase FROM tb_gestion_cobranza WHERE id_gestion = {gp['idGestion']}") == "PREVENTIVA",
              f"{st} {st2}")
    st, gj = api.llamar("POST", "/cobranzas", t["CARTERA"], {"idCredito": int(temprana), "fase": "TEMPRANA"})
    dias_temprana = int(bd.valor(f"SELECT dias_mora FROM tb_credito WHERE id_credito = {temprana}") or "0")
    if dias_temprana <= 90:
        st_prem, _ = api.llamar("PUT", f"/cobranzas/{(gj or {}).get('idGestion')}", t["COBRANZA"], {"accion": "DEMANDA", "resultado": "RENUENTE"})
        comprobar("CU-6.2 demanda con mora <= 90 días → 422", st_prem == 422, f"{st_prem} dias_mora={dias_temprana}")
        bd.ejecutar(f"UPDATE tb_credito SET dias_mora = 95 WHERE id_credito = {temprana};")
    st2, _ = api.llamar("PUT", f"/cobranzas/{(gj or {}).get('idGestion')}", t["COBRANZA"], {"accion": "DEMANDA", "resultado": "RENUENTE"})
    est = bd.filas(f"""SELECT c.estado, g.fase FROM tb_credito c JOIN tb_gestion_cobranza g ON g.id_credito = c.id_credito
                       WHERE g.id_gestion = {(gj or {}).get('idGestion')}""")
    comprobar("CU-6.2 demanda: la gestión pasa a fase JUDICIAL y el crédito a estado JUDICIAL",
              st2 == 200 and est == [["JUDICIAL", "JUDICIAL"]], f"{st2} {est}")
    audit = {k: int(v) - audit_antes.get(k, 0) for k, v in bd.filas(sql_audit)}
    comprobar("CU-6.2 auditoría: 3 asignaciones y 3 ejecuciones con usuario e IP en tb_auditoria",
              audit == {"ASIGNAR_COBRANZA": 3, "EJECUTAR_COBRANZA": 3}, str(audit))
    rechazos = bd.valor(f"""SELECT COUNT(*) FROM tb_gestion_cobranza WHERE id_gestion = {id_g} AND id_usuario =
                            (SELECT id_usuario FROM tb_usuario WHERE usuario = 'e2e_gestor2')""")
    comprobar("CU-6.2 el intento del gestor ajeno no reasignó el caso", rechazos == "0", rechazos)
    probar_visitas(api, bd, t, int(temprana), int(id_gestor))
    bd.ejecutar("UPDATE tb_usuario SET activo = 'N' WHERE usuario = 'e2e_gestor2';")

    # =========================================================== US-02. KYC: intentos, desbloqueo y PLA/FT
    probar_kyc(api, bd, t, consumo)

    # =========================================================== G. concurrencia e idempotencia de SD-02/SD-03
    cedula_conc = bd.valor("""SELECT MIN(s.identificacion) FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x
                              WHERE x.id_socio = s.id_socio AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                              AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.dias_mora > 0)""")
    st, s = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula_conc, consumo, 2500, 18, firma=True))
    sid = (s or {}).get("idSolicitud")
    api.llamar("POST", f"/solicitudes/{sid}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula_conc)})
    subir_documentos(api, t["ASESOR"], sid)
    api.llamar("POST", f"/solicitudes/{sid}/datos-internos", t["ANALISTA"])
    with cf.ThreadPoolExecutor(5) as ex:
        codigos = sorted(f.result()[0] for f in [ex.submit(api.llamar, "POST", f"/solicitudes/{sid}/datos-externos", t["ANALISTA"]) for _ in range(5)])
    esperar(lambda: bd.valor(f"SELECT COUNT(*) FROM tb_decision WHERE id_solicitud = {sid}") != "0", 60, 1)
    time.sleep(3)                                    # las demás evaluaciones en cola no deben duplicar la decisión
    n_dec = bd.valor(f"SELECT COUNT(*) FROM tb_decision WHERE id_solicitud = {sid} AND instancia = 'MATRIZ_AUTOMATICA'")
    n_eval = bd.valor(f"SELECT COUNT(*) FROM tb_evaluacion WHERE id_solicitud = {sid}")
    n_ext = bd.valor(f"SELECT COUNT(*) FROM tb_consulta_externa WHERE id_solicitud = {sid}")
    comprobar("Concurrencia: 5 consolidaciones simultáneas → 1 evaluación, 1 decisión y 2 consultas externas",
              n_dec == "1" and n_eval == "1" and n_ext == "2" and all(c in (200, 409) for c in codigos),
              f"códigos {codigos} decisiones={n_dec} evaluaciones={n_eval} consultas={n_ext}")
    evento = bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = 'MOTOR_EVALUACION' AND id_entidad = '{sid}'")
    comprobar("Auditoría del motor: una sola entrada MOTOR_EVALUACION con modelo y dictamen", evento == "1", evento)

    # =========================================================== H. novación / refinanciamiento / reestructuración (CU-5.2)
    # Prueba autocontenida y repetible: la operación de origen se crea por el flujo real (NUEVA, desembolsada) para un
    # socio sin deudas, y luego se nova. No depende de créditos escasos de los datos de prueba.
    def aprobar(sid_x: int, r_x: dict, monto_x: float, plazo_x: int) -> str | None:
        d = ((r_x or {}).get("resultado") or {}).get("dictamen")
        if d == "SUJETO_VERIFICACION":   # zona gris: el comité aprueba con acta (CU-4.2)
            api.llamar("POST", f"/decisiones/{sid_x}/comite", t["ANALISTA"], {"motivo": "Zona gris (E2E de novación)."})
            st_f, _ = api.llamar("PUT", f"/decisiones/{sid_x}/comite/fallo", t["COMITE"],
                                 {"dictamen": "APROBADO", "motivo": "Capacidad suficiente.", "acta": f"AC-NOV-{sid_x}",
                                  "votosFavor": 3, "votosContra": 0, "montoAprobado": monto_x, "plazo": plazo_x})
            d = "APROBADO" if st_f == 200 else d
        return d

    libres = bd.filas("""SELECT s.identificacion FROM tb_socio s
                          WHERE s.agencia = 'Loja Centro' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x WHERE x.id_socio = s.id_socio
                                            AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                            AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.estado <> 'CANCELADO')
                          ORDER BY s.identificacion FETCH FIRST 8 ROWS ONLY""")
    sid_n = origen = saldo_origen = None
    intentos_n: list[str] = []
    for (cedula_n,) in libres:
        sid_o, st, r = consolidar(api, t, cedula_n, consumo, 2000, 12, sueldo=5200, activos=ACTIVOS_SOLVENTES)
        d_o = aprobar(sid_o, r, 2000, 12)
        intentos_n.append(f"{cedula_n[-4:]} origen:{d_o}")
        if d_o != "APROBADO":
            api.llamar("PATCH", f"/solicitudes/{sid_o}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "E2E: sin aprobación"})
            continue
        _, exp_o = api.llamar("PUT", f"/decisiones/{sid_o}/condiciones", t["ANALISTA"], {"justificacion": "Operación de origen E2E"})
        api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {"idSolicitud": sid_o, "version": (exp_o or {}).get("versionOferta") or 1,
                                                                 "contratoFirmado": True, "pagareFirmado": True, "firmasValidadas": True,
                                                                 "garantiasConstituidas": True, "tipoOperacion": "NUEVA"})
        subir_firmados(api, t["ASESOR"], sid_o)
        st_d, _ = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid_o})
        id_cred = bd.valor(f"SELECT id_credito FROM tb_credito WHERE id_solicitud = {sid_o}")
        if st_d != 201 or not id_cred:
            intentos_n.append(f"desembolso origen {st_d}")
            continue
        saldo = float(bd.valor(f"SELECT ROUND(pkg_credito.total_adeudado({id_cred}, TRUNC(SYSDATE)), 2) FROM dual"))
        monto_n = float(int(saldo) + 3000)
        sid_try, st, r = consolidar(api, t, cedula_n, consumo, monto_n, 36, sueldo=5200, activos=ACTIVOS_SOLVENTES)
        dict_n = aprobar(sid_try, r, monto_n, 36)
        intentos_n.append(f"{cedula_n[-4:]} novación:{dict_n}:{str(((r or {}).get('resultado') or {}).get('motivo') or '')[:50]}")
        if dict_n == "APROBADO":
            sid_n, origen, saldo_origen = sid_try, id_cred, saldo
            break
        api.llamar("PATCH", f"/solicitudes/{sid_try}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "E2E: sin aprobación"})
    if sid_n is None:
        comprobar("CU-5.2 novación: operación de origen desembolsada y nueva solicitud aprobada (matriz o comité)", False,
                  f"{len(libres)} socios libres: " + " | ".join(intentos_n))
    else:
        _, exp_n = api.llamar("PUT", f"/decisiones/{sid_n}/condiciones", t["ANALISTA"], {"justificacion": "Novación E2E"})
        # AL-54 · CU-5.1: inconsistencia → 409 con historial y auditoría persistidos, formalización bloqueada y lectura del asesor; subsanado → 200
        bd.ejecutar(f"UPDATE tb_solicitud_credito SET declara_licitud = 'N' WHERE id_solicitud = {sid_n};")
        st_dev, r_dev = api.llamar("POST", "/formalizaciones/validar", t["OPERACIONES"], {"idSolicitud": sid_n})
        st_blk, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {
            "idSolicitud": sid_n, "version": (exp_n or {}).get("versionOferta") or 1,
            "contratoFirmado": True, "pagareFirmado": True, "firmasValidadas": True, "garantiasConstituidas": True, "tipoOperacion": "NUEVA",
        })
        hist_dev = bd.valor(f"SELECT COUNT(*) FROM tb_historial_solicitud WHERE id_solicitud = {sid_n} AND id_subetapa = '5.1' AND evento = 'Expediente devuelto al asesor'")
        aud_dev = bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = 'DEVOLVER_EXPEDIENTE' AND id_entidad = '{sid_n}'")
        st_ase, exp_ase = api.llamar("GET", f"/solicitudes/{sid_n}", t["ASESOR"])
        dev_info = (exp_ase or {}).get("devolucionExpediente") or {}
        bd.ejecutar(f"UPDATE tb_solicitud_credito SET declara_licitud = 'S' WHERE id_solicitud = {sid_n};")
        st_ok_val, exp_ok_val = api.llamar("POST", "/formalizaciones/validar", t["OPERACIONES"], {"idSolicitud": sid_n})
        comprobar("CU-5.1 inconsistencia → 409, formalización bloqueada, historial/auditoría persistidos, visible al asesor; subsanado → 200",
                  st_dev == 409 and (r_dev or {}).get("codigo") == "EXPEDIENTE_DEVUELTO" and st_blk == 409
                  and int(hist_dev or "0") >= 1 and int(aud_dev or "0") >= 1
                  and st_ase == 200 and dev_info.get("devuelto") is True and dev_info.get("siguiente") == "DEVUELTO_ASESOR"
                  and st_ok_val == 200 and (exp_ok_val or {}).get("devolucionExpediente") is None,
                  f"dev={st_dev} blk={st_blk} hist={hist_dev} aud={aud_dev} ase={st_ase} dev_info={dev_info} ok={st_ok_val}")
        ajeno = bd.valor(f"""SELECT MIN(id_credito) FROM tb_credito WHERE estado = 'VIGENTE'
                             AND id_socio <> (SELECT id_socio FROM tb_credito WHERE id_credito = {origen})""")
        base = {"idSolicitud": sid_n, "version": (exp_n or {}).get("versionOferta") or 1,
                "contratoFirmado": True, "pagareFirmado": True, "firmasValidadas": True, "garantiasConstituidas": True}
        st1, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**base, "tipoOperacion": "REFINANCIAMIENTO"})
        st2, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**base, "tipoOperacion": "REESTRUCTURACION", "idCreditoOrigen": int(ajeno)})
        st3, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**base, "tipoOperacion": "PERDON"})
        comprobar("CU-5.2 refinanciamiento sin operación de origen, reestructuración de un crédito ajeno y tipo inválido → 422",
                  (st1, st2, st3) == (422, 422, 422), f"{st1} {st2} {st3}")
        st, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**base, "tipoOperacion": "NOVACION", "idCreditoOrigen": int(origen)})
        comprobar("CU-5.2 novación instrumentada con la operación de origen → 200", st == 200, str(st))
        firmas = bd.filas(f"SELECT usuario FROM tb_auditoria WHERE accion = 'VALIDACION_FIRMAS' AND id_entidad = '{sid_n}'")
        comprobar("CU-5.2 la auditoría guarda una sola confirmación de las firmas contra la cédula, con su usuario",
                  len(firmas) == 1 and firmas[0][0] not in ("", "sistema"), str(firmas))
        saldo_dia = float(bd.valor(f"SELECT ROUND(pkg_credito.total_adeudado({origen}, TRUNC(SYSDATE)), 2) FROM dual"))
        subir_firmados(api, t["ASESOR"], sid_n)
        st, r = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid_n})
        comprobar("CU-5.3 desembolso de la novación → 201", st == 201, str(st))
        f_orig = bd.filas(f"""SELECT estado, saldo_capital, dias_mora,
                                     (SELECT COUNT(*) FROM tb_cuota WHERE id_credito = {origen} AND estado <> 'PAGADA')
                                FROM tb_credito WHERE id_credito = {origen}""")[0]
        comprobar("CU-5.2 la operación de origen queda CANCELADA, con saldo 0 y todas sus cuotas pagadas",
                  f_orig[0] == "CANCELADO" and float(f_orig[1]) == 0 and f_orig[3] == "0", "|".join(f_orig))
        f_new = bd.filas(f"""SELECT c.tipo_operacion, c.id_credito_origen, c.monto, NVL(c.valor_desgravamen, 0), cc.monto_esperado,
                                    (SELECT COUNT(*) FROM tb_cuota q WHERE q.id_credito = c.id_credito)
                               FROM tb_credito c JOIN tb_condicion_credito cc ON cc.id_solicitud = c.id_solicitud
                              WHERE c.id_solicitud = {sid_n}""")[0]
        esperado = round(float(f_new[2]) - float(f_new[3]) - saldo_dia, 2)
        comprobar("CU-5.2 el nuevo crédito registra NOVACION, su origen y tabla de amortización propia",
                  f_new[0] == "NOVACION" and f_new[1] == str(origen) and int(f_new[5]) > 0, "|".join(f_new))
        comprobar("CU-5.3 Monto Esperado = monto − desgravamen − saldo cancelado de la operación de origen",
                  abs(float(f_new[4]) - esperado) < 0.01, f"{f_new[4]} vs {esperado} (saldo de origen {saldo_dia}, consulta previa {saldo_origen})")
        aud = bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = 'FORMALIZACION' AND id_entidad = '{sid_n}' AND detalle = 'NOVACION'")
        comprobar("CU-5.2 auditoría de la formalización con el tipo de operación", aud == "1", aud)

    # =========================================================== I. parámetros institucionales (UAT, valores SINTÉTICOS)
    # Los valores que usa esta sección son de prueba (origen SINTETICO_UAT): verifican el mecanismo, no son institucionales.
    st, par = api.llamar("GET", "/parametros", t["RIESGO"])
    defs = {d["codigo"]: d for d in (par or {}).get("definiciones", [])}
    comprobar("Parámetros: catálogo con las 4 definiciones y el entorno no productivo",
              st == 200 and {"ANTIGUEDAD_MINIMA_MESES", "TASA_DESGRAVAMEN", "RAROC_CAPITAL_ECONOMICO", "RAROC_COSTO_CAPITAL"} <= set(defs)
              and par.get("produccion") is False, f"{st} {sorted(defs)} produccion={(par or {}).get('produccion')}")
    hoy = hoy_ecuador().isoformat()
    sint = {"origen": "SINTETICO_UAT", "vigenteDesde": hoy, "motivo": "E2E riesgos_sad (sintético)"}
    st_a, _ = api.llamar("POST", "/parametros/TASA_DESGRAVAMEN/versiones", t["ASESOR"], {**sint, "valor": 0.01, "idProducto": consumo})
    st_b, _ = api.llamar("POST", "/parametros/TASA_DESGRAVAMEN/versiones", t["RIESGO"], {**sint, "valor": 2, "idProducto": consumo})
    st_c, _ = api.llamar("POST", "/parametros/TASA_DESGRAVAMEN/versiones", t["RIESGO"],
                         {"origen": "OFICIAL", "valor": 0.01, "idProducto": consumo, "vigenteDesde": hoy})
    st_d, _ = api.llamar("POST", "/parametros/TASA_DESGRAVAMEN/versiones", t["RIESGO"], {**sint, "valor": 0.01})
    comprobar("Parámetros: ASESOR no propone (403); fuera de rango, OFICIAL sin documento y sin producto → 422",
              (st_a, st_b, st_c, st_d) == (403, 422, 422, 422), f"{st_a} {st_b} {st_c} {st_d}")
    st, propio = api.llamar("POST", "/parametros/RAROC_COSTO_CAPITAL/versiones", t["ADMIN"], {**sint, "valor": 0.12})
    st2, _ = api.llamar("PUT", f"/parametros/versiones/{(propio or {}).get('idValor')}/aprobacion", t["ADMIN"], {"decision": "APROBAR"})
    comprobar("Parámetros: doble control, quien propone no aprueba su propia versión (403)", st == 201 and st2 == 403, f"{st} {st2}")
    api.llamar("PUT", f"/parametros/versiones/{(propio or {}).get('idValor')}/aprobacion", t["ADMIN"],
               {"decision": "RECHAZAR", "motivo": "E2E"})   # el rechazo propio tampoco procede: queda PROPUESTO sin efecto
    creados: dict[str, int] = {}
    for codigo, valor, producto in [("TASA_DESGRAVAMEN", 0.0123, consumo), ("RAROC_CAPITAL_ECONOMICO", 0.08, None),
                                    ("RAROC_COSTO_CAPITAL", 0.12, None)]:
        st, v = api.llamar("POST", f"/parametros/{codigo}/versiones", t["RIESGO"],
                           {**sint, "valor": valor, **({"idProducto": producto} if producto else {})})
        st2, v2 = api.llamar("PUT", f"/parametros/versiones/{(v or {}).get('idValor')}/aprobacion", t["ADMIN"],
                             {"decision": "APROBAR", "motivo": "E2E"})
        if st == 201 and st2 == 200 and (v2 or {}).get("estado") == "VIGENTE":
            creados[codigo] = int(v["idValor"])
    comprobar("Parámetros: RIESGO propone y ADMIN aprueba 3 versiones sintéticas (VIGENTE)", len(creados) == 3, str(creados))
    st, r_par = api.llamar("PUT", f"/parametros/versiones/{creados.get('TASA_DESGRAVAMEN', 0)}/aprobacion", t["ADMIN"],
                           {"decision": "APROBAR"})
    comprobar("Parámetros: una versión ya resuelta no se vuelve a aprobar (409, conflicto de estado)", st == 409, str(st))
    oficial = bd.valor(f"SELECT pkg_credito.parametro('TASA_DESGRAVAMEN', {consumo}, TRUNC(SYSDATE), 'N') FROM dual")
    uat = bd.valor(f"SELECT pkg_credito.parametro('TASA_DESGRAVAMEN', {consumo}, TRUNC(SYSDATE), 'S') FROM dual")
    comprobar("Parámetros: el valor sintético solo existe para UAT; producción no lo ve (PKG_CREDITO.parametro)",
              (oficial in (None, "")) and uat is not None and abs(float(uat) - 0.0123) < 1e-9, f"prod={oficial!r} uat={uat}")

    # Efecto en el flujo: evaluación con RAROC completo y desembolso con la tasa sintética de desgravamen
    sid_p: int | None = None
    for (cedula_p,) in bd.filas("""SELECT s.identificacion FROM tb_socio s
                                    WHERE s.agencia = 'Loja Centro' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x WHERE x.id_socio = s.id_socio
                                                      AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                                      AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.estado <> 'CANCELADO')
                                    ORDER BY s.identificacion DESC FETCH FIRST 6 ROWS ONLY"""):
        sid_try, st, r = consolidar(api, t, cedula_p, consumo, 3000, 18, sueldo=5200, activos=ACTIVOS_SOLVENTES)
        if aprobar(sid_try, r, 3000, 18) == "APROBADO":
            sid_p = sid_try
            break
        api.llamar("PATCH", f"/solicitudes/{sid_try}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "E2E: sin aprobación"})
    if sid_p is None:
        comprobar("Parámetros: solicitud de consumo aprobada para medir el efecto de los parámetros", False, "sin socio aprobado")
    else:
        ev = bd.filas(f"""SELECT JSON_VALUE(detalle, '$.pricing.fuenteMargen' RETURNING VARCHAR2(20)),
                                 JSON_VALUE(detalle, '$.parametrosInstitucionales.entorno' RETURNING VARCHAR2(30)),
                                 NVL(JSON_VALUE(detalle, '$.parametrosInstitucionales.bloqueoProduccion' RETURNING VARCHAR2(10)), 'false')
                            FROM tb_evaluacion WHERE id_solicitud = {sid_p}""")
        comprobar("Parámetros: la evaluación usa el RAROC completo (capital económico × costo del capital) y registra el entorno",
                  ev and ev[0][0] == "RAROC_COMPLETO" and ev[0][1] and ev[0][2] == "false", str(ev))
        _, exp_p = api.llamar("PUT", f"/decisiones/{sid_p}/condiciones", t["ANALISTA"], {"justificacion": "Parámetros E2E"})
        # CU-4.3: la oferta anuncia el seguro con la misma tasa que después debita Oracle
        seguro = (api.llamar("GET", f"/solicitudes/{sid_p}", t["OPERACIONES"])[1] or {}).get("seguroDesgravamen") or {}
        # L. Monto Esperado: nunca más de lo aprobado (422 al formalizar) ni más del neto tras el desgravamen (422 al desembolsar)
        firma_op = {"idSolicitud": sid_p, "version": (exp_p or {}).get("versionOferta") or 1,
                    "contratoFirmado": True, "pagareFirmado": True, "firmasValidadas": True, "garantiasConstituidas": True, "tipoOperacion": "NUEVA"}
        aprobado_p = float(bd.valor(f"SELECT monto_aprobado FROM tb_condicion_credito WHERE id_solicitud = {sid_p}"))
        st_x, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**firma_op, "montoEsperado": aprobado_p + 1000})
        st_n, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**firma_op, "montoEsperado": -1})
        st_y, _ = api.llamar("POST", "/formalizaciones", t["OPERACIONES"], {**firma_op, "montoEsperado": aprobado_p})
        subir_firmados(api, t["ASESOR"], sid_p)
        st_z, _ = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid_p})
        sin_credito = bd.valor(f"SELECT COUNT(*) FROM tb_credito WHERE id_solicitud = {sid_p}")
        comprobar("CU-5.3 Monto Esperado: mayor que lo aprobado o negativo → 422; igual a lo aprobado con desgravamen → 422 al desembolsar y sin crédito",
                  (st_x, st_n, st_y, st_z) == (422, 422, 200, 422) and sin_credito == "0", f"{st_x} {st_n} {st_y} {st_z} créditos={sin_credito}")
        api.llamar("POST", "/formalizaciones", t["OPERACIONES"], firma_op)
        st, _ = api.llamar("POST", "/desembolsos", t["OPERACIONES"], {"idSolicitud": sid_p})
        f = bd.filas(f"""SELECT c.monto, NVL(c.valor_desgravamen, -1), cc.monto_esperado,
                                (SELECT COUNT(*) FROM tb_historial_solicitud h WHERE h.id_solicitud = c.id_solicitud
                                    AND h.evento = 'Débito de desgravamen' AND h.detalle LIKE '%sintética de UAT%')
                           FROM tb_credito c JOIN tb_condicion_credito cc ON cc.id_solicitud = c.id_solicitud
                          WHERE c.id_solicitud = {sid_p}""")
        ok_desg = st == 201 and f and abs(float(f[0][1]) - round(float(f[0][0]) * 0.0123, 2)) < 0.005 \
            and abs(float(f[0][2]) - (float(f[0][0]) - float(f[0][1]))) < 0.01 and f[0][3] == "1"
        comprobar("Parámetros: el desembolso debita el desgravamen con la tasa sintética, Monto Esperado = monto − desgravamen "
                  "y el historial lo marca como no institucional", ok_desg, f"{st} {f}")
        # AL-57: conciliar las cuotas de la operación NUEVA recién creada, sin depender de datos históricos.
        amortizacion = bd.filas(f"""SELECT c.plazo_meses, COUNT(q.id_cuota), COUNT(DISTINCT q.numero),
                                         MIN(q.numero), MAX(q.numero), c.monto, NVL(SUM(q.capital), 0),
                                         MAX(CASE WHEN q.numero = c.plazo_meses THEN q.saldo_capital END)
                                    FROM tb_credito c LEFT JOIN tb_cuota q ON q.id_credito = c.id_credito
                                   WHERE c.id_solicitud = {sid_p} GROUP BY c.id_credito, c.plazo_meses, c.monto""")
        comprobar("AL-57: un crédito, una cuota por mes y capital conciliado con saldo final cero",
                  len(amortizacion) == 1 and amortizacion[0][0] == amortizacion[0][1] == amortizacion[0][2] == amortizacion[0][4]
                  and amortizacion[0][3] == "1" and abs(float(amortizacion[0][5]) - float(amortizacion[0][6])) < 0.01
                  and amortizacion[0][7] != "" and float(amortizacion[0][7]) == 0, str(amortizacion))
        final = (api.llamar("GET", f"/solicitudes/{sid_p}", t["OPERACIONES"])[1] or {}).get("seguroDesgravamen") or {}
        comprobar("CU-4.3 el seguro que anuncia la oferta es el que se debita al desembolsar",
                  bool(f) and seguro.get("debitado") is False and final.get("debitado") is True
                  and abs(float(seguro.get("valor") or -1) - float(f[0][1])) < 0.005
                  and abs(float(final.get("valor") or -1) - float(f[0][1])) < 0.005, f"oferta {seguro} · final {final}")
    retirados = [api.llamar("PUT", f"/parametros/versiones/{i}/retiro", t["ADMIN"], {"motivo": "Fin del E2E"})[0] for i in creados.values()]
    comprobar("Parámetros: las versiones sintéticas se retiran al terminar (quedan en el historial)", retirados == [200] * len(creados), str(retirados))
    aud = bd.filas(f"""SELECT accion, COUNT(*) FROM tb_auditoria WHERE entidad = 'PAR_VALOR'
                        AND id_entidad IN ({','.join(str(i) for i in creados.values()) or '0'}) GROUP BY accion ORDER BY accion""")
    comprobar("Parámetros: auditoría de cada versión (PROPUESTO, VIGENTE, RETIRADO) por trigger en Oracle",
              dict((x[0], x[1]) for x in aud) == {"PARAMETRO_PROPUESTO": "3", "PARAMETRO_VIGENTE": "3", "PARAMETRO_RETIRADO": "3"}, str(aud))

    # =========================================================== J. bandeja de salida hacia el ESB (CloudEvents)
    if bd.valor("SELECT COUNT(*) FROM int_mensaje_salida") in (None, "0"):
        omitir("Bandeja de salida ESB", "core-api con PJL_MENSAJERIA_HABILITADA=false (sin mensajes)")
    elif sid_p is None:
        comprobar("ESB: eventos de una solicitud desembolsada", False, "la sección I no logró desembolsar")
    else:
        sid_e = sid_p
        publicados = esperar(lambda: bd.valor(f"""SELECT COUNT(*) FROM int_mensaje_salida WHERE clave_agregado = '{sid_e}'
                                                  AND estado = 'PUBLICADO'""") == "3", 60, 2)
        filas_e = bd.filas(f"SELECT tipo, estado, intentos FROM int_mensaje_salida WHERE clave_agregado = '{sid_e}' ORDER BY id_mensaje")
        comprobar("ESB: la solicitud desembolsada publica DatosConsolidados, DictamenEmitido y CreditoDesembolsado (PUBLICADO)",
                  publicados and [x[0].split(".")[-2] for x in filas_e] == ["DatosConsolidados", "DictamenEmitido", "CreditoDesembolsado"],
                  str(filas_e))
        st, recibidos = eventos_esb(api, a.api, a.k8s_namespace, sid_e)
        ids = [e.get("id") for e in recibidos or []]
        comprobar("ESB: el consumidor recibe los 3 eventos con id único, contrato v1, correlación y sin datos personales",
                  st == 200 and len(ids) == 3 == len(set(ids)) and all(e.get("specversion") == "1.0" and e.get("pjlcorrelacion")
                                                                       and "cedula" not in json.dumps(e) for e in recibidos),
                  f"{st} {[(e.get('type'), e.get('entregas')) for e in recibidos or []]}")
        # INT-06: movimiento contable del mismo desembolso, con partida doble y el plan de cuentas marcado como pendiente
        op = bd.filas(f"SELECT 'OP-' || LPAD(id_credito, 8, '0'), monto, valor_desgravamen FROM tb_credito WHERE id_solicitud = {sid_e}")[0]
        esperar(lambda: bd.valor(f"SELECT estado FROM int_mensaje_salida WHERE clave_agregado = '{op[0]}'") == "PUBLICADO", 60, 2)
        st, cont = eventos_esb(api, a.api, a.k8s_namespace, op[0])
        dato = (cont or [{}])[0].get("data") or {}
        suma = {n: round(sum(p["valor"] for p in dato.get("partidas", []) if p["naturaleza"] == n), 2) for n in ("DEBE", "HABER")}
        desg = next((p["valor"] for p in dato.get("partidas", []) if p["concepto"] == "DESGRAVAMEN_POR_PAGAR"), None)
        comprobar("ESB: MovimientoContable del desembolso con DEBE = HABER = monto, desgravamen y plan de cuentas PENDIENTE_INSTITUCIONAL",
                  st == 200 and len(cont or []) == 1 and suma["DEBE"] == suma["HABER"] == float(op[1]) and desg is not None
                  and abs(desg - float(op[2])) < 0.005 and dato.get("planCuentas") == "PENDIENTE_INSTITUCIONAL", f"{st} {suma} desgravamen={desg}")
        # Dos envíos seguidos: en Kubernetes el primero puede ser nuevo para esta réplica; el segundo siempre es repetido
        api.llamar("POST", f"{a.api}/sim/esb/eventos", cuerpo=(recibidos or [{}])[0])
        st, dup = api.llamar("POST", f"{a.api}/sim/esb/eventos", cuerpo=(recibidos or [{}])[0])
        comprobar("ESB: un reenvío del mismo evento no se duplica (consumidor idempotente por id)",
                  st == 200 and (dup or {}).get("duplicado") is True, f"{st} {dup}")
        # Cola de error: un mensaje que el ESB rechaza en su último intento queda FALLIDO y auditado.
        # La auditoría se cuenta por id (no por hora): la sesión de SQL*Plus y la de core-api pueden tener zonas distintas.
        id_aud = bd.valor("SELECT NVL(MAX(id_auditoria), 0) FROM tb_auditoria")
        bd.ejecutar("""INSERT INTO int_mensaje_salida (id_evento, tipo, version_contrato, id_correlacion, clave_agregado, carga, intentos)
                       VALUES ('e2e-rechazo-' || TO_CHAR(SYSTIMESTAMP, 'HH24MISSFF3'), 'ec.coop.pjl.credito.Prueba.v1', '1', 'e2e',
                               'E2E-FALLIDO', '{"specversion":"0.3","nota":"rechazado por el ESB simulado"}', 7);""")
        fallido = esperar(lambda: bd.valor("""SELECT estado FROM int_mensaje_salida WHERE clave_agregado = 'E2E-FALLIDO'
                                               ORDER BY id_mensaje DESC FETCH FIRST 1 ROW ONLY""") == "FALLIDO", 60, 2)
        aud_f = bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = 'MENSAJE_FALLIDO' AND id_auditoria > {id_aud}")
        comprobar("ESB: tras el máximo de intentos el mensaje rechazado queda FALLIDO y se audita (MENSAJE_FALLIDO)",
                  fallido and int(aud_f or 0) >= 1, f"fallido={fallido} auditoría={aud_f}")

    # =========================================================== L. controles financieros de la evaluación
    cedula_mora = bd.valor("""SELECT MIN(s.identificacion) FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND s.estado = 'ACTIVO'
                                AND EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.estado <> 'CANCELADO' AND c.dias_mora > 0)
                                AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x WHERE x.id_socio = s.id_socio
                                                AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))""")
    if not cedula_mora:
        comprobar("CU-3.1 mora propia vigente → RECHAZADO", False, "sin socios con operaciones propias en mora en los datos de prueba")
    else:
        sid_m, st, r = consolidar(api, t, cedula_mora, consumo, 2500, 18, sueldo=5200, activos=ACTIVOS_SOLVENTES)
        f_m = bd.filas(f"SELECT filtro_mora_vigente, supera_filtros FROM tb_evaluacion WHERE id_solicitud = {sid_m}")
        comprobar("CU-3.1 mora propia vigente: filtro duro y dictamen RECHAZADO en un producto general",
                  st == 200 and ((r or {}).get("resultado") or {}).get("dictamen") == "RECHAZADO" and f_m == [["N", "N"]], f"{st} {f_m}")
    cedula_g = bd.valor("""SELECT MAX(s.identificacion) FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND s.estado = 'ACTIVO'
                             AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x WHERE x.id_socio = s.id_socio
                                             AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                             AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.dias_mora > 0)""")
    st, s_g = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula_g, consumo, 5000, 24, firma=True, sueldo=5200, activos=ACTIVOS_SOLVENTES))
    sid_g = (s_g or {}).get("idSolicitud")
    api.llamar("POST", f"/solicitudes/{sid_g}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula_g)})
    subir_documentos(api, t["ASESOR"], sid_g)

    def respaldo(**campos) -> int:
        return api.llamar("POST", f"/solicitudes/{sid_g}/documentos", t["ASESOR"],
                          multipart={"tipo": "RESPALDO_GARANTIA", **campos, "archivo": ("respaldo.pdf", PDF, "application/pdf")})[0]
    malos = [respaldo(tipo="CEDULA", garantia="A11", valorGarantia="9000"), respaldo(garantia="A17", valorGarantia="9000"),
             respaldo(garantia="A11"), respaldo(garantia="A11", valorGarantia="-5")]
    bien = respaldo(garantia="A11", valorGarantia="9000")
    revisar_documentos(api, t["ANALISTA"], sid_g)
    api.llamar("POST", f"/solicitudes/{sid_g}/datos-internos", t["ANALISTA"])
    tarde = respaldo(garantia="A13", valorGarantia="90000")
    evaluar(api, t["ANALISTA"], sid_g)
    f_g = bd.filas(f"""SELECT JSON_VALUE(detalle, '$.pricing.garantia' RETURNING VARCHAR2(5)), JSON_VALUE(detalle, '$.cincoC.colateral.puntos' RETURNING NUMBER)
                         FROM tb_evaluacion WHERE id_solicitud = {sid_g}""")
    comprobar("CU-1.3 garantía sin respaldo, código no admitido, sin valor o con valor negativo → 422; después de CU-2.1 → 409",
              malos == [422] * 4 and tarde == 409, f"{malos} {tarde}")
    comprobar("CU-1.3 garantía respaldada y validada: el colateral de las 5 C's usa su cobertura (A11 de 9.000 sobre 5.000 → 76 puntos)",
              bien == 201 and f_g and f_g[0][0] == "A11" and abs(float(f_g[0][1]) - 76) < 0.05, f"{bien} {f_g}")

    # =========================================================== K. auditoría de solo inserción (logs inmutables)
    disparadores = bd.valor("""SELECT COUNT(*) FROM user_triggers WHERE status = 'ENABLED'
                               AND trigger_name IN ('TRG_AUDITORIA_SOLO_INSERCION', 'TRG_AUDITORIA_SIN_TRUNCATE')""")
    filas_antes = bd.valor("SELECT COUNT(*) FROM tb_auditoria")
    # El TRUNCATE solo se intenta con su disparador habilitado: sin él vaciaría la auditoría de verdad.
    salida = bd._correr("""SET SERVEROUTPUT ON
DECLARE
  n NUMBER;
  FUNCTION probar (q VARCHAR2) RETURN VARCHAR2 IS
  BEGIN EXECUTE IMMEDIATE q; ROLLBACK; RETURN 'PERMITIDO';
  EXCEPTION WHEN OTHERS THEN ROLLBACK;
    -- un disparador DDL responde con ORA-04088 y la causa (ORA-20791) en la pila
    IF INSTR(DBMS_UTILITY.FORMAT_ERROR_STACK, 'ORA-20791') > 0 THEN RETURN '-20791'; END IF;
    RETURN TO_CHAR(SQLCODE); END;
BEGIN
  SELECT COUNT(*) INTO n FROM user_triggers WHERE trigger_name = 'TRG_AUDITORIA_SIN_TRUNCATE' AND status = 'ENABLED';
  DBMS_OUTPUT.PUT_LINE('AUD|' || probar(q'[UPDATE tb_auditoria SET detalle = 'alterado' WHERE ROWNUM = 1]') || '|'
                       || probar('DELETE FROM tb_auditoria WHERE ROWNUM = 1') || '|'
                       || CASE WHEN n = 1 THEN probar('TRUNCATE TABLE tb_auditoria') ELSE 'SIN_DISPARADOR' END);
END;
/""")
    aud = next((linea.split("|")[1:] for linea in salida.splitlines() if linea.startswith("AUD|")), [])
    filas_despues = bd.valor("SELECT COUNT(*) FROM tb_auditoria")
    comprobar("Auditoría de solo inserción: UPDATE y DELETE → ORA-20790, TRUNCATE → ORA-20791, incluso con SQL directo",
              disparadores == "2" and aud == ["-20790", "-20790", "-20791"], f"disparadores={disparadores} {aud}")
    comprobar("Auditoría de solo inserción: ningún registro cambió tras los intentos",
              filas_despues is not None and filas_antes is not None and int(filas_despues) >= int(filas_antes),
              f"{filas_antes} → {filas_despues}")

    # =========================================================== N. pago desde la app: se cobra y se registra una sola vez (US-39)
    pagador = None
    for ced, cred in bd.filas("""SELECT u.usuario, MIN(c.id_credito) FROM tb_usuario u JOIN tb_credito c ON c.id_socio = u.id_socio
                                 WHERE u.rol = 'SOCIO' AND u.activo = 'S' AND c.estado = 'VIGENTE' AND c.saldo_capital > 100 GROUP BY u.usuario ORDER BY 1"""):
        cta = next((c for c in (api.llamar("GET", f"{a.api}/sim/core/socios/{ced}")[1] or {}).get("cuentas", []) if c["tipo"] == "AHORRO_VISTA"), None)
        if cta and float(cta["saldo"]) >= 50:
            pagador = (ced, cred, cta["numero"])
            break
    if not pagador:
        omitir("Pago único desde la app", "ningún socio con acceso tiene un crédito vigente y saldo en ahorros")
    else:
        ced_p, cred_p, cta_p = pagador
        t_pago = api.login(ced_p, clave, app="movil")

        def estado_pago() -> tuple[float, int]:
            cuentas = api.llamar("GET", f"{a.api}/sim/core/socios/{ced_p}")[1]["cuentas"]
            return (round(next(float(c["saldo"]) for c in cuentas if c["numero"] == cta_p), 2),
                    int(bd.valor(f"SELECT COUNT(*) FROM tb_pago WHERE id_credito = {cred_p}")))

        def pagar(llave: str | None, monto: float = 5) -> tuple[int, dict]:
            return api.llamar("POST", f"/movil/creditos/{cred_p}/pagos", t_pago, {"monto": monto}, cabeceras={"Idempotency-Key": llave} if llave else None)

        saldo_0, pagos_0 = estado_pago()
        st, _ = pagar(None)
        comprobar("Pago desde la app sin Idempotency-Key → 422 sin cobro", st == 422 and estado_pago() == (saldo_0, pagos_0), str(st))
        llave = str(uuid.uuid4())
        (st, p1), (st_2, p2) = pagar(llave), pagar(llave)
        comprobar("Pago repetido con la misma clave: mismo comprobante, un cobro y un registro",
                  (st, st_2) == (200, 200) and (p1["idPago"], p1["referencia"]) == (p2["idPago"], p2["referencia"])
                  and estado_pago() == (round(saldo_0 - 5, 2), pagos_0 + 1), f"{st} {st_2} {estado_pago()} desde {(saldo_0, pagos_0)}")
        llave = str(uuid.uuid4())
        with cf.ThreadPoolExecutor(5) as ex:
            rs = list(ex.map(lambda _: pagar(llave), range(5)))
        comprobar("Cinco envíos simultáneos del mismo pago: un cobro y un registro",
                  {s for s, _ in rs} <= {200, 409} and len({r["idPago"] for s, r in rs if s == 200}) == 1
                  and estado_pago() == (round(saldo_0 - 10, 2), pagos_0 + 2), f"{[s for s, _ in rs]} {estado_pago()}")
        # El core cobró, pero core-api cayó antes de registrarlo: el débito ya está hecho con la referencia de esa clave
        llave = str(uuid.uuid4())
        ref = "APP-" + hashlib.sha256(f"{cred_p}|5.00|{llave}".encode()).hexdigest()[:16].upper()
        api.llamar("POST", f"{a.api}/sim/core/cuentas/{cta_p}/debitos", cuerpo={"monto": 5, "referencia": ref}, cabeceras={"Idempotency-Key": f"DEB-{ref}"})
        cobrado = estado_pago()
        st, p1 = pagar(llave)
        comprobar("Cobro del core sin registrar: el reintento lo registra sin volver a cobrar",
                  st == 200 and p1["referencia"] == ref and cobrado == (round(saldo_0 - 15, 2), pagos_0 + 2)
                  and estado_pago() == (round(saldo_0 - 15, 2), pagos_0 + 3), f"{st} {cobrado} {estado_pago()}")
        # Sin saldo: el core rechaza después de registrar en Oracle y la transacción se deshace completa
        api.llamar("POST", f"{a.api}/sim/core/cuentas/{cta_p}/debitos", cuerpo={"monto": round(saldo_0 - 16, 2), "referencia": "E2E"})
        foto = f"""SELECT c.saldo_capital, (SELECT SUM(capital_pagado + interes_pagado + mora_pagada) FROM tb_cuota q WHERE q.id_credito = c.id_credito),
                          (SELECT COUNT(*) FROM tb_auditoria x WHERE x.accion = 'PAGO' AND x.id_entidad = '{cred_p}') FROM tb_credito c WHERE c.id_credito = {cred_p}"""
        antes_n = (estado_pago(), bd.filas(foto))
        st, r = pagar(str(uuid.uuid4()))
        api.llamar("POST", f"{a.api}/sim/core/cuentas/{cta_p}/acreditaciones", cuerpo={"monto": round(saldo_0 - 1, 2), "referencia": "E2E"})
        comprobar("Pago sin saldo → 422 y Oracle queda igual (pago, cuotas, saldo y auditoría)",
                  st == 422 and antes_n[1] == bd.filas(foto) and antes_n[0][1] == estado_pago()[1], f"{st} {r.get('detail')} {antes_n}")
        st, _ = pagar(str(uuid.uuid4()), 9_999_999)
        comprobar("Pago mayor que lo adeudado → 422 sin tocar la cuenta", st == 422 and estado_pago() == (saldo_0, pagos_0 + 3), f"{st} {estado_pago()}")

    # =========================================================== E. respaldo KISS GLM v15
    # El asesor solo atiende a los socios de su agencia: las solicitudes de ejemplo que nadie usa de aquí en adelante los liberan
    for (sid_ej,) in bd.filas("""SELECT x.id_solicitud FROM tb_solicitud_credito x JOIN tb_socio s ON s.id_socio = x.id_socio
                                  WHERE s.agencia = 'Loja Centro' AND x.estado = 'EN_PROCESO' AND SUBSTR(x.id_subetapa, 1, 1) IN ('1', '2')"""):
        st, r = api.llamar("PATCH", f"/solicitudes/{sid_ej}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "E2E: libera al socio"})
        if st != 200:
            raise RuntimeError(f"No se pudo desistir la solicitud de ejemplo {sid_ej}: {st} {r}")

    def socio_libre(sin_creditos: bool = False) -> str:
        return bd.valor(f"""SELECT MIN(s.identificacion) FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x
                           WHERE x.id_socio = s.id_socio AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                           AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio
                                             AND {"c.estado <> 'CANCELADO'" if sin_creditos else "c.dias_mora > 0"})""")

    # =========================================================== socio sin historial en el buró (ADR 0008)
    cedula_sb = socio_libre()
    api.llamar("PUT", f"{a.api}/sim/externos/{cedula_sb}/buro/historial", cuerpo={"existe": False})
    try:
        sid_sb, st, r = consolidar(api, t, cedula_sb, consumo, 2500, 18, activos={"bienesInmuebles": 40000})
    finally:
        api.llamar("PUT", f"{a.api}/sim/externos/{cedula_sb}/buro/historial", cuerpo={"existe": True})
    res = r.get("resultado") or {}
    fila = bd.filas(f"""SELECT NVL(TO_CHAR(x.score_buro), '-'), JSON_VALUE(v.variables, '$.scoreBuro' RETURNING VARCHAR2(10) NULL ON EMPTY),
                              JSON_VALUE(e.detalle, '$.riesgo.fuentePdBuro' RETURNING VARCHAR2(20)), CASE WHEN e.pd_maestra = e.pd_interna THEN 'S' ELSE 'N' END
                         FROM tb_evaluacion e JOIN tb_feature_vector_local v ON v.id_solicitud = e.id_solicitud
                         JOIN tb_consulta_externa x ON x.id_solicitud = e.id_solicitud AND x.fuente = 'BURO_CREDITO'
                        WHERE e.id_solicitud = {sid_sb}""")
    comprobar("Socio sin historial en el buró: verificación manual, sin score inventado y con la PD maestra igual a la interna",
              st == 200 and res.get("dictamen") == "SUJETO_VERIFICACION" and bool(fila) and fila[0][0] == "-" and not (fila[0][1] or "").strip("- ")
              and fila[0][2:] == ["SIN_HISTORIAL", "S"], f"{st} {res.get('dictamen')} {fila}")
    api.llamar("PATCH", f"/solicitudes/{sid_sb}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin del E2E"})   # libera al socio

    def sin_buro(cedula: str, producto: int, monto: float, plazo: int, **extra) -> tuple[int, dict]:
        api.llamar("PUT", f"{a.api}/sim/externos/{cedula}/buro/historial", cuerpo={"existe": False})
        try:
            sid, _, r = consolidar(api, t, cedula, producto, monto, plazo, **extra)
        finally:
            api.llamar("PUT", f"{a.api}/sim/externos/{cedula}/buro/historial", cuerpo={"existe": True})
        return sid, r.get("resultado") or {}

    # Nanocrédito sin historial: no hay PD que mostrar, ni en la API ni en las vistas; la tabla guarda el relleno y su marca
    sid_nb, res = sin_buro(socio_libre(), 25, 300, 4, sueldo=900)
    det = res.get("detalle") or {}
    comprobar("Nanocrédito sin buró: verificación manual y PD no determinada en la respuesta",
              res.get("dictamen") == "SUJETO_VERIFICACION" and all(res.get(k) is None for k in ("pd", "pdInterna", "pdBuro", "score", "categoria"))
              and (det.get("riesgo") or {}).get("fuentePdInterna") == "NO_DETERMINADA" and (det.get("pricing") or {}).get("tnaOptima") is None,
              f"{res.get('dictamen')} score={res.get('score')} puntaje={(det.get('puntaje') or {}).get('total')}/{(det.get('puntaje') or {}).get('maximo')}")
    fila = bd.filas(f"""SELECT e.modelo, e.pd_interna, e.pd_buro, e.pd_maestra, e.score_num, e.categoria, e.punto_corte,
                              NVL(TO_CHAR(COALESCE(v.pd_interna, v.pd_buro, v.pd_maestra, v.score_num, v.punto_corte)), 'NULO'), NVL(v.categoria, 'NULO'),
                              NVL(TO_CHAR(COALESCE(d.score_num, d.pd_maestra)), 'NULO'), NVL(d.categoria, 'NULO'), d.cruce_score_monto
                         FROM tb_evaluacion e JOIN v_evaluacion_scoring v ON v.id_evaluacion = e.id_evaluacion
                         JOIN v_decision_credito d ON d.id_evaluacion = e.id_evaluacion WHERE e.id_solicitud = {sid_nb}""")
    comprobar("Nanocrédito sin buró: tb_evaluacion guarda el relleno marcado y las vistas V_* devuelven NULL",
              bool(fila) and fila[0][:7] == ["nano-digital-v2-sin-pd", "1", "1", "1", "0", "E", "0"] and fila[0][7:11] == ["NULO"] * 4
              and fila[0][11].startswith("Score no determinado"), str(fila))
    exp = api.llamar("GET", f"/solicitudes/{sid_nb}", t["COMITE"])[1] or {}
    cupo = (exp.get("detalleEvaluacion") or {}).get("cupo") or {}
    textos = " ".join(str(x.get("evento")) + " " + str(x.get("detalle")) for x in exp.get("lineaTiempo", []) if x.get("idSubetapa") in ("3.4", "4.1"))
    comprobar("Nanocrédito sin buró: el comité ve el cupo por flujo y ningún indicador artificial",
              all(exp.get(k) is None for k in ("score", "categoriaRiesgo", "probabilidadDefault", "pdInterna", "pdBuro", "puntoCorte"))
              and float(cupo.get("flujo") or 0) >= 300 and cupo.get("final") is None and "no determinad" in textos and "Categoría E" not in textos,
              f"cupo={cupo} · {textos[:160]}")
    api.llamar("POST", f"/decisiones/{sid_nb}/comite", t["ANALISTA"], {"motivo": "Sin historial en el buró."})
    st1, _ = api.llamar("PUT", f"/decisiones/{sid_nb}/comite/fallo", t["COMITE"],
                        {"dictamen": "APROBADO", "motivo": "Capacidad verificada por el comité.", "acta": "AC-SIN-PD", "votosFavor": 3,
                         "votosContra": 0, "montoAprobado": 300, "plazo": 4})
    st2, _ = api.llamar("PUT", f"/decisiones/{sid_nb}/condiciones", t["ANALISTA"], {"justificacion": "Condiciones E2E"})
    tasa = bd.valor(f"SELECT tasa_nominal FROM tb_condicion_credito WHERE id_solicitud = {sid_nb}")
    comprobar("Nanocrédito sin buró: el comité aprueba y las condiciones usan la tasa del producto", (st1, st2, tasa) == (200, 200, "15.6"), f"{st1} {st2} {tasa}")
    api.llamar("PATCH", f"/solicitudes/{sid_nb}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin del E2E"})   # libera al socio

    # Solicitud sintética cuyo ingreso supera el filtro cuota/ingreso, pero cuyo flujo no cubre todo el capital.
    # Sin créditos previos: con otras cuotas el rechazo sería por sobreendeudamiento y no habría flujo que comprobar.
    sid_lim, res = sin_buro(socio_libre(sin_creditos=True), 25, 300, 4, sueldo=350)
    limite = res["detalle"]["cupo"]["flujo"]
    ruta = f"/decisiones/{sid_lim}"
    api.llamar("POST", ruta + "/comite", t["ANALISTA"], {"motivo": "Flujo sintético limitado."})
    acta = {"dictamen": "APROBADO", "motivo": "Prueba sintética de capacidad.", "acta": "AC-FLUJO", "plazo": 4}
    exceso = limite + 0.01
    sin_monto = api.llamar("PUT", ruta + "/comite/fallo", t["COMITE"], acta)[0]
    mayor = api.llamar("PUT", ruta + "/comite/fallo", t["COMITE"], acta | {"montoAprobado": exceso, "flujo": 300})[0]
    corto = api.llamar("PUT", ruta + "/comite/fallo", t["COMITE"], acta | {"montoAprobado": limite, "plazo": 3})[0]
    registros = bd.valor(f"SELECT COUNT(*) FROM tb_decision WHERE id_solicitud={sid_lim} AND instancia='COMITE'")
    comprobar("API comité sin PD: omitir monto, exceder flujo o reducir plazo no permite aprobar",
              0 < limite < 300 and (sin_monto, mayor, corto, registros) == (422, 422, 422, "0"),
              f"flujo={limite}, HTTP={sin_monto}/{mayor}/{corto}, actas={registros}")
    igual = api.llamar("PUT", ruta + "/comite/fallo", t["COMITE"], acta | {"montoAprobado": limite})[0]

    def ajustar(**datos) -> int:
        return api.llamar("PUT", ruta + "/condiciones", t["ANALISTA"], datos)[0]

    consulta_monto = f"SELECT monto_aprobado FROM tb_condicion_credito WHERE id_solicitud={sid_lim}"
    inicial = ajustar()
    monto_inicial = bd.valor(consulta_monto)
    menor = ajustar(montoAprobado=limite - 1)
    mayor = ajustar(montoAprobado=exceso, plazoMeses=6)
    corto = ajustar(montoAprobado=limite, plazoMeses=3)
    final = bd.valor(consulta_monto)
    comprobar("API condiciones: respeta acta, permite bajar y conserva la oferta ante ajustes inválidos",
              (igual, inicial, menor, mayor, corto) == (200, 200, 200, 422, 422)
              and float(monto_inicial) == limite and float(final) == limite - 1,
              f"HTTP={igual}/{inicial}/{menor}/{mayor}/{corto}, capital={monto_inicial}/{final}")
    api.llamar("PATCH", f"/solicitudes/{sid_lim}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin del E2E"})   # libera al socio

    # Sin otras cuotas: el único límite que falla es la capacidad
    sid_nc, res = sin_buro(socio_libre(sin_creditos=True), 25, 50, 1, sueldo=220)
    det = res.get("detalle") or {}
    comprobar("Nanocrédito sin buró y sin capacidad para el monto mínimo: rechazo por capacidad, no verificación",
              res.get("dictamen") == "RECHAZADO" and det.get("veredicto") == "RECHAZO POR CAPACIDAD" and res.get("pd") is None, f"{res.get('motivo')}")

    # Póliza (depósito a plazo fijo pignorado) que cubre el monto, sin historial y sin ingresos para la cuota: el filtro de capacidad prevalece
    con_ahorro = int(bd.valor("SELECT MIN(id_producto) KEEP (DENSE_RANK FIRST ORDER BY monto_minimo) FROM tb_producto_credito "
                              "WHERE LOWER(rango_ventas || ' ' || descripcion) LIKE '%plazo fijo%' AND activo = 'S'") or 0)
    minimo = float(bd.valor(f"SELECT monto_minimo FROM tb_producto_credito WHERE id_producto = {con_ahorro}") or 0)
    libres = [f[0] for f in bd.filas("""SELECT s.identificacion FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x
                  WHERE x.id_socio = s.id_socio AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                  AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.dias_mora > 0) ORDER BY 1""")]

    def ahorro(cedula: str) -> float:
        cuentas = ((api.llamar("GET", f"/core/socios/{cedula}", t["ASESOR"])[1] or {}).get("core") or {}).get("cuentas") or []
        return sum(float(c["saldo"]) for c in cuentas if c["tipo"] == "PLAZO_FIJO")

    cedula_pz = next((c for c in libres if minimo and ahorro(c) * 0.9 >= minimo), None)
    if not cedula_pz:
        omitir("Póliza sin buró y sin capacidad", f"ningún socio libre con un depósito a plazo para ${minimo}")
    else:
        for sueldo, dictamen, veredicto in ((300, "RECHAZADO", "NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD"),
                                            (2600, "SUJETO_VERIFICACION", "ZONA GRIS: SOCIO SIN HISTORIAL EN EL BURÓ")):
            _, res = sin_buro(cedula_pz, con_ahorro, minimo, 12, sueldo=sueldo, activos={"bienesInmuebles": 40000})
            det = res.get("detalle") or {}
            comprobar(f"Póliza que cubre el monto, sin buró, sueldo ${sueldo}: {dictamen}",
                      res.get("dictamen") == dictamen and det.get("veredicto") == veredicto
                      and (det.get("riesgo") or {}).get("dictamenEstadistico") == "BACK_TO_BACK", f"{res.get('dictamen')} {res.get('motivo')}")

    # =========================================================== M. contraoferta del Nanocrédito y fallos permanentes de SD-03
    # Datos sintéticos: ingreso $300 y otras cuotas declaradas. Con buró bajo 735 el puntaje cae en Bronce (máximo 3 meses).
    def socio_bronce() -> str:
        for (c,) in bd.filas("""SELECT s.identificacion FROM tb_socio s WHERE s.agencia = 'Loja Centro' AND s.estado = 'ACTIVO' AND NOT EXISTS (SELECT 1 FROM tb_solicitud_credito x
                                 WHERE x.id_socio = s.id_socio AND x.estado IN ('EN_PROCESO','APROBADA','BLOQUEADA','EN_COMITE'))
                                 AND NOT EXISTS (SELECT 1 FROM tb_credito c WHERE c.id_socio = s.id_socio AND c.estado <> 'CANCELADO') ORDER BY 1"""):
            b = api.llamar("GET", f"{a.api}/sim/externos/{c}/buro")[1] or {}
            if b.get("score") and b["score"] < 735 and not (b["cuotaMensual"] or b["deudaVencida"] or b["demandaJudicial"]) and b["maxDiasMora24m"] <= 30:
                return c
        raise RuntimeError("No queda un socio libre con puntaje Bronce: usa una base recién cargada.")

    def huella(sid: int) -> list[str]:
        return bd.filas(f"""SELECT s.estado, s.id_subetapa, (SELECT COUNT(*) FROM tb_evaluacion e WHERE e.id_solicitud = s.id_solicitud),
                                  (SELECT COUNT(*) FROM tb_decision d WHERE d.id_solicitud = s.id_solicitud),
                                  (SELECT COUNT(*) FROM tb_auditoria f WHERE f.accion = 'EVALUACION_FALLA' AND f.id_entidad = TO_CHAR(s.id_solicitud))
                             FROM tb_solicitud_credito s WHERE s.id_solicitud = {sid}""")[0]

    # Sin antigüedad mínima todo Nanocrédito va a verificación: se fija un valor sintético y se retira al terminar
    st, v = api.llamar("POST", "/parametros/ANTIGUEDAD_MINIMA_MESES/versiones", t["RIESGO"], {**sint, "valor": 0, "idProducto": 25})
    st2, _ = api.llamar("PUT", f"/parametros/versiones/{(v or {}).get('idValor')}/aprobacion", t["ADMIN"], {"decision": "APROBAR", "motivo": "E2E"})
    try:
        sid_co, _, r = consolidar(api, t, socio_bronce(), 25, 150, 6, sueldo=300, activos={"gastosFinancieros": 135})
        res = r.get("resultado") or {}
        cond = bd.filas(f"SELECT monto_aprobado, plazo_meses, cuota_mensual, tasa_nominal FROM tb_condicion_credito WHERE id_solicitud = {sid_co}")
        comprobar("Contraoferta Bronce: $150 a 6 meses con carga alta termina en una oferta a 3 meses dentro del 60 %",
                  (st, st2) == (201, 200) and res.get("dictamen") == "APROBADO" and (res.get("detalle") or {}).get("veredicto") == "CONTRAOFERTA AUTOMÁTICA"
                  and bool(cond) and 50 <= float(cond[0][0]) < 150 and cond[0][1] == "3" and (float(cond[0][2]) + 135) / 300 <= 0.6, f"{res.get('motivo')} {cond}")
        comprobar("Contraoferta Bronce: la solicitud sale de 3.1 con una evaluación, una decisión y ningún fallo",
                  huella(sid_co) == ["APROBADA", "5.1", "1", "1", "0"], str(huella(sid_co)))
        api.llamar("PATCH", f"/solicitudes/{sid_co}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin del E2E"})

        sid_in, _, r = consolidar(api, t, socio_bronce(), 25, 60, 6, sueldo=300, activos={"gastosFinancieros": 165})
        res = r.get("resultado") or {}
        comprobar("Contraoferta inviable: rechazo por capacidad guardado, con el motivo y sin oferta",
                  res.get("dictamen") == "RECHAZADO" and (res.get("detalle") or {}).get("veredicto") == "RECHAZO POR CAPACIDAD"
                  and huella(sid_in) == ["RECHAZADA", "4.1", "1", "1", "0"]
                  and bd.valor(f"SELECT COUNT(*) FROM tb_condicion_credito WHERE id_solicitud = {sid_in}") == "0", f"{res.get('motivo')} {huella(sid_in)}")

        if a.programador_rapido:
            # Configuración inválida que solo usa la evaluación (faltan los costos): repetirla no la arregla
            bd.ejecutar("CREATE TABLE e2e_parametros AS SELECT parametros_json FROM tb_producto_credito WHERE id_producto = 25;\n"
                        "UPDATE tb_producto_credito SET parametros_json = JSON_MERGEPATCH(parametros_json, '{\"pricing\":null}' RETURNING CLOB) WHERE id_producto = 25;")
            try:
                sid_pe, _, r = consolidar(api, t, socio_bronce(), 25, 100, 3, espera=5, sueldo=900)
                # La recuperación espera 2 minutos desde la consolidación: se adelanta la fecha de esta solicitud de prueba
                bd.ejecutar(f"""UPDATE tb_solicitud_credito SET fecha_etapa = fecha_etapa - INTERVAL '5' MINUTE WHERE id_solicitud = {sid_pe};""")
                agotada = esperar(lambda: huella(sid_pe)[4] == "3", 90, 3)
                time.sleep(25)                       # al menos una vuelta más del recuperador: no debe volver a intentarlo
                parada = huella(sid_pe)
                aviso = bd.valor(f"SELECT COUNT(*) FROM tb_historial_solicitud WHERE id_solicitud = {sid_pe} AND evento = 'Evaluación detenida' AND visible_socio = 'N'")
                comprobar("Fallo permanente: 3 intentos auditados, la evaluación se detiene y el expediente lo avisa una vez",
                          agotada and parada == ["EN_PROCESO", "3.1", "0", "0", "3"] and aviso == "1", f"{parada} avisos={aviso}")
            finally:
                bd.ejecutar("UPDATE tb_producto_credito SET parametros_json = (SELECT parametros_json FROM e2e_parametros) WHERE id_producto = 25;\n"
                            "DROP TABLE e2e_parametros PURGE;")
            st, r = evaluar(api, t["ANALISTA"], sid_pe)
            api.llamar("POST", f"/solicitudes/{sid_pe}/datos-externos", t["ANALISTA"])      # repetirlo no duplica la evaluación
            fin = huella(sid_pe)
            comprobar("Fallo permanente: corregida la causa, el analista repite los datos externos y la evaluación termina una sola vez",
                      st == 200 and r.get("dictamen") is not None and fin[1] != "3.1" and fin[2:4] == ["1", "1"], f"{st} {fin}")
        else:
            omitir("Fallo permanente de SD-03", "requiere --programador-rapido")
    finally:
        api.llamar("PUT", f"/parametros/versiones/{(v or {}).get('idValor')}/retiro", t["ADMIN"], {"motivo": "Fin del E2E"})

    # =========================================================== O. derechos del titular y conservación (LOPDP)
    # El plazo de conservación es sintético (SINTETICO_UAT, 600 meses): verifica el mecanismo y se retira al terminar.
    cedula_n = bd.valor(f"""SELECT s.identificacion FROM tb_socio s JOIN tb_solicitud_credito x ON x.id_socio = s.id_socio
                             WHERE x.id_solicitud = {sid_in}""")
    bd.ejecutar(f"""MERGE INTO tb_usuario u USING (SELECT id_socio, identificacion, nombres_completos FROM tb_socio WHERE identificacion = '{cedula_n}') s
                    ON (u.usuario = s.identificacion)
                    WHEN MATCHED THEN UPDATE SET u.activo = 'S', u.clave_hash = (SELECT clave_hash FROM tb_usuario WHERE usuario = '{cedula_socia}')
                    WHEN NOT MATCHED THEN INSERT (usuario, nombre_completo, rol, id_socio, clave_hash, activo)
                    VALUES (s.identificacion, s.nombres_completos, 'SOCIO', s.id_socio, (SELECT clave_hash FROM tb_usuario WHERE usuario = '{cedula_socia}'), 'S');""")
    t_n = api.login(cedula_n, clave, app="movil")
    auditoria_n = int(bd.valor("SELECT COUNT(*) FROM tb_auditoria"))

    def eliminables(sid: int) -> str:
        """Filas con datos personales que quedan del expediente."""
        return bd.valor("SELECT " + " + ".join(f"(SELECT COUNT(*) FROM {tabla} WHERE id_solicitud = {sid})" for tabla in (
            "tb_actividad_economica", "tb_conyuge", "tb_referencia", "tb_bien", "tb_situacion_financiera", "tb_datos_internos",
            "tb_consulta_externa", "tb_feature_vector_local", "tb_documento")) + " FROM dual")

    def tiene_original(url: str) -> bool:
        """¿La nube guarda el archivo subido? Sin él, el simulador entrega un PDF de muestra que lo dice."""
        with urllib.request.urlopen(url, timeout=30) as r:
            return b"Documento de muestra" not in r.read()

    queja = {"tipo": "IMPUGNACION", "idSolicitud": sid_in, "motivo": "Mis gastos bajaron desde ese mes."}
    st_l, _ = api.llamar("GET", "/pedidos-titular", t["ASESOR"])
    st_s, _ = api.llamar("GET", "/pedidos-titular", t_n)
    st_p, _ = api.llamar("POST", "/movil/pedidos", t["ASESOR"], {"tipo": "ELIMINACION"})
    st_i, _ = api.llamar("POST", "/movil/pedidos", t_socia, queja)
    comprobar("Pedidos del titular: el asesor y el socio no leen la bandeja (403), el personal no pide por el socio (403) y nadie impugna lo ajeno (404)",
              (st_l, st_s, st_p, st_i) == (403, 403, 403, 404), f"{st_l} {st_s} {st_p} {st_i}")
    antes_n = (api.llamar("GET", f"/movil/solicitudes/{sid_in}", t_n)[1] or {}).get("impugnacion") or {}
    st_c, _ = api.llamar("POST", "/movil/pedidos", t_n, {**queja, "motivo": "corto"})
    st, imp = api.llamar("POST", "/movil/pedidos", t_n, queja)
    st_r, rep = api.llamar("POST", "/movil/pedidos", t_n, queja)
    comprobar("Impugnación: la app la ofrece en un rechazo automático, exige el motivo (422), se recibe con 15 días de plazo (201) y no se repite (409)",
              antes_n.get("disponible") is True and (st_c, st, st_r, (rep or {}).get("codigo")) == (422, 201, 409, "PEDIDO_ABIERTO") and (imp or {}).get("estado") == "RECIBIDO"
              and str((imp or {}).get("fechaLimite"))[:10] == (hoy_ecuador() + timedelta(days=15)).isoformat(), f"{antes_n} {st_c} {st} {st_r} {imp}")
    id_imp = (imp or {}).get("idPedido")
    si = {"resultado": "ACEPTADO", "respuesta": "Una persona revisará tu caso en el comité."}
    ve_c = [x["idPedido"] for x in api.llamar("GET", "/pedidos-titular?estado=RECIBIDO", t["CUMPLIMIENTO"])[1] or [] if x["diasRestantes"] == 15]
    ve_r = [x["idPedido"] for x in api.llamar("GET", "/pedidos-titular", t["COMITE"])[1] or []]
    st_a, _ = api.llamar("GET", f"/movil/pedidos/{id_imp}", t_socia)
    st_c, _ = api.llamar("PUT", f"/pedidos-titular/{id_imp}/respuesta", t["CUMPLIMIENTO"], si)
    st_v, _ = api.llamar("PUT", f"/pedidos-titular/{id_imp}/respuesta", t["COMITE"], {**si, "respuesta": " "})
    st, _ = api.llamar("PUT", f"/pedidos-titular/{id_imp}/respuesta", t["COMITE"], si)
    st_r, _ = api.llamar("PUT", f"/pedidos-titular/{id_imp}/respuesta", t["COMITE"], si)
    comprobar("Impugnación: Cumplimiento la ve y solo el comité la responde, con respuesta obligatoria y una vez; lo ajeno es 404",
              id_imp in ve_c and id_imp in ve_r and (st_a, st_c, st_v, st, st_r) == (404, 403, 422, 200, 409)
              and huella(sid_in)[:2] == ["EN_COMITE", "4.2"], f"{st_c} {st_v} {st} {st_r} {huella(sid_in)}")
    st, _ = api.llamar("PUT", f"/decisiones/{sid_in}/comite/fallo", t["COMITE"],
                       {"dictamen": "RECHAZADO", "motivo": "El comité confirma la falta de capacidad.", "acta": "AC-E2E-N", "votosFavor": 0, "votosContra": 3})
    despues_n = (api.llamar("GET", f"/movil/solicitudes/{sid_in}", t_n)[1] or {}).get("impugnacion") or {}
    comprobar("Impugnación: decide una persona (dos decisiones, la última del comité) y el socio lee la respuesta en la app",
              st == 200 and huella(sid_in)[0] == "RECHAZADA" and huella(sid_in)[3] == "2" and despues_n.get("disponible") is False
              and (despues_n.get("pedido") or {}).get("respuesta") == si["respuesta"], f"{st} {huella(sid_in)} {despues_n}")

    st, eli = api.llamar("POST", "/movil/pedidos", t_n, {"tipo": "ELIMINACION"})
    st_r, _ = api.llamar("POST", "/movil/pedidos", t_n, {"tipo": "ELIMINACION"})
    id_eli = (eli or {}).get("idPedido")
    si = {"resultado": "ACEPTADO", "respuesta": "Eliminamos tus solicitudes sin crédito."}
    st_x, _ = api.llamar("PUT", f"/pedidos-titular/{id_eli}/respuesta", t["COMITE"], si)
    # Datos de otras personas y de las listas en el mismo expediente: la copia del socio, antes de eliminar, no los trae
    bd.ejecutar(f"""MERGE INTO tb_conyuge c USING (SELECT {sid_in} AS id FROM dual) x ON (c.id_solicitud = x.id)
                    WHEN MATCHED THEN UPDATE SET apellidos = 'TERCERO-CONYUGE'
                    WHEN NOT MATCHED THEN INSERT (id_solicitud, apellidos, nombres) VALUES (x.id, 'TERCERO-CONYUGE', 'E2E');
INSERT INTO tb_referencia (id_solicitud, tipo, nombre) VALUES ({sid_in}, 'PERSONAL', 'TERCERO-REFERENCIA');""")
    st_co, copia_n = api.llamar("GET", "/movil/datos", t_n)
    texto_n = json.dumps(copia_n or {}, ensure_ascii=False).lower()
    con_kyc = bd.valor(f"SELECT COUNT(*) FROM tb_validacion_kyc WHERE id_solicitud = {sid_in}")
    comprobar("Copia de datos: trae el expediente del socio, sin su cónyuge, sus referencias ni las listas PLA/FT",
              st_co == 200 and con_kyc == "1" and sid_in in [x["idSolicitud"] for x in (copia_n or {}).get("documentos", [])]
              and not [x for x in ("tercero-", "listauafe", "listaofac", "listaonu", "revisionlistas") if x in texto_n], f"{st_co} kyc={con_kyc} {sorted(copia_n or {})}")
    filas_n = eliminables(sid_in)
    st_p, det = api.llamar("PUT", f"/pedidos-titular/{id_eli}/respuesta", t["CUMPLIMIENTO"], si)
    estado_n = bd.valor(f"SELECT estado FROM lop_pedido WHERE id_pedido = {id_eli}")
    comprobar("Eliminación sin política aprobada: se recibe (201, una abierta a la vez), la responde Cumplimiento y aceptarla se rechaza (422) sin borrar nada",
              (st, st_r, st_x, st_p) == (201, 409, 403, 422) and "CONSERVACION_SIN_CREDITO_MESES" in str(det) and estado_n == "RECIBIDO"
              and int(filas_n) > 0 and eliminables(sid_in) == filas_n, f"{st} {st_r} {st_x} {st_p} {estado_n} filas={filas_n}")
    _, v_n = api.llamar("POST", "/parametros/CONSERVACION_SIN_CREDITO_MESES/versiones", t["RIESGO"], {**sint, "valor": 600})
    id_v = (v_n or {}).get("idValor")
    st_v, _ = api.llamar("PUT", f"/parametros/versiones/{id_v}/aprobacion", t["ADMIN"], {"decision": "APROBAR", "motivo": "E2E"})
    try:
        oficial = bd.valor("SELECT pkg_credito.parametro('CONSERVACION_SIN_CREDITO_MESES', NULL, TRUNC(SYSDATE), 'N') FROM dual")
        id_doc, uri = bd.filas(f"SELECT id_documento, uri_expediente FROM tb_documento WHERE id_solicitud = {sid_in} ORDER BY 1 FETCH FIRST 1 ROWS ONLY")[0]
        ruta_nube = f"{a.api}/sim/nube/{uri.split('://', 1)[1]}"
        original_antes = tiene_original(ruta_nube)
        st, _ = api.llamar("PUT", f"/pedidos-titular/{id_eli}/respuesta", t["CUMPLIMIENTO"], si)
        original_despues = not esperar(lambda: not tiene_original(ruta_nube), 90, 3)     # lo borra el programador
        sup = bd.filas(f"SELECT causa, id_pedido, filas, archivos FROM lop_supresion WHERE id_solicitud = {sid_in}")
        comprobar("Eliminación con política (sintética, invisible en producción): se borran los datos y los archivos del expediente, y queda la constancia",
                  st_v == 200 and oficial in (None, "") and st == 200 and eliminables(sid_in) == "0" and (original_antes, original_despues) == (True, False)
                  and bool(sup) and sup[0][:3] == ["PEDIDO", str(id_eli), filas_n] and int(sup[0][3]) > 0, f"{st_v} {st} original={original_antes}→{original_despues} {sup}")
        queda = bd.filas(f"""SELECT (SELECT COUNT(*) FROM tb_decision WHERE id_solicitud = {sid_in}), (SELECT COUNT(*) FROM tb_validacion_kyc WHERE id_solicitud = {sid_in}),
                                    (SELECT COUNT(*) FROM tb_evaluacion WHERE id_solicitud = {sid_in}), destino FROM tb_solicitud_credito WHERE id_solicitud = {sid_in}""")[0]
        st_e, _ = api.llamar("GET", f"/solicitudes/{sid_in}", t["RIESGO"])
        st_f, _ = api.llamar("GET", f"/solicitudes/{sid_in}/documentos/{id_doc}/archivo", t["RIESGO"])
        comprobar("Eliminación: se conservan la decisión, la evaluación y el control PLA/FT, y el expediente se sigue abriendo sin los documentos",
                  queda[0] == "2" and int(queda[1]) >= 1 and queda[2:] == ["1", "Eliminado"] and (st_e, st_f) == (200, 404), f"{queda} {st_e} {st_f}")

        if a.programador_rapido:
            sid_ve, _, _ = consolidar(api, t, socio_libre(), consumo, 2500, 18)     # propia: la eliminación alcanza todo lo del otro socio
            api.llamar("PATCH", f"/solicitudes/{sid_ve}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "E2E: conservación"})
            total = int(bd.valor("SELECT COUNT(*) FROM lop_supresion WHERE causa = 'PLAZO'"))
            antes_co = eliminables(sid_ve)
            time.sleep(20)                           # una vuelta del programador: con 600 meses ningún expediente ha vencido
            intacto = eliminables(sid_ve) == antes_co and int(antes_co) > 0
            bd.ejecutar(f"UPDATE tb_solicitud_credito SET fecha_cierre = ADD_MONTHS(SYSDATE, -601) WHERE id_solicitud = {sid_ve};")
            vencido = esperar(lambda: bd.valor(f"SELECT causa FROM lop_supresion WHERE id_solicitud = {sid_ve}") == "PLAZO", 60, 3)
            time.sleep(20)                           # otra vuelta: no lo repite ni toca otros expedientes
            n = int(bd.valor("SELECT COUNT(*) FROM lop_supresion WHERE causa = 'PLAZO'"))
            comprobar("Conservación: antes del plazo no se elimina; al vencer, el programador elimina solo ese expediente y una sola vez",
                      intacto and vencido and eliminables(sid_ve) == "0" and n == total + 1, f"intacto={intacto} vencido={vencido} supresiones={total}→{n}")
        else:
            omitir("Conservación al vencer el plazo", "sin --programador-rapido")
    finally:
        api.llamar("PUT", f"/parametros/versiones/{id_v}/retiro", t["ADMIN"], {"motivo": "Fin del E2E"})
    st, copia = api.llamar("GET", "/movil/datos", t_n)
    comprobar("Acceso y portabilidad: el socio descarga la copia de sus datos, sin los de otras personas",
              st == 200 and copia["socio"]["identificacion"] == cedula_n and sid_in in [x["idSolicitud"] for x in copia["solicitudes"]]
              and not {"conyuge", "referencias"} & set(copia), f"{st} {sorted(copia or {})}")
    rastro = bd.filas(f"""SELECT accion, COUNT(*) FROM tb_auditoria WHERE entidad = 'LOP_PEDIDO' AND id_entidad IN ('{id_imp}', '{id_eli}') GROUP BY accion ORDER BY 1""")
    con_cedula = bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE entidad = 'LOP_PEDIDO' AND (detalle LIKE '%{cedula_n}%' OR usuario = '{cedula_n}')")
    mios = [x["resultado"] for x in api.llamar("GET", "/movil/pedidos", t_n)[1] or []]
    comprobar("Pedidos del titular: recepción y respuesta quedan en tb_auditoria sin la cédula, la bitácora solo crece y el socio ve sus dos respuestas",
              rastro == [["PEDIDO_TITULAR_RECIBIDO", "2"], ["PEDIDO_TITULAR_RESUELTO", "2"]] and con_cedula == "0"
              and int(bd.valor("SELECT COUNT(*) FROM tb_auditoria")) > auditoria_n and mios == ["ACEPTADO", "ACEPTADO"], f"{rastro} cédula={con_cedula} {mios}")

    # Revocar suspende sin rechazar; solo el socio reactiva
    st, s_rv = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula_n, consumo, 2500, 18, firma=True))
    sid_rv = (s_rv or {}).get("idSolicitud") or 0
    revocar_autorizaciones(api, t_n)
    st_f, r_f = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula_n, consumo, 2600, 18, firma=True))
    st_k, r_k = api.llamar("POST", f"/solicitudes/{sid_rv}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula_n)})
    vigentes_n = bd.valor(f"""SELECT COUNT(*) FROM tb_consentimiento_lopdp c JOIN tb_socio s ON s.id_socio = c.id_socio
                               WHERE s.identificacion = '{cedula_n}' AND c.revocado = 'N' AND c.reemplazado = 'N'""")
    comprobar("Revocación: no queda ninguna autorización, la solicitud se suspende sin dictamen y el personal no puede firmar por el socio",
              st == 201 and vigentes_n == "0" and huella(sid_rv)[0] == "SUSPENDIDA" and huella(sid_rv)[3] == "0"
              and (st_f, r_f.get("codigo")) == (403, "REVOCADA_POR_EL_SOCIO") and (st_k, r_k.get("codigo")) == (409, "SOLICITUD_SUSPENDIDA"),
              f"{st} {vigentes_n} {huella(sid_rv)} {st_f} {r_f} {st_k} {r_k}")
    st_v, r_v = api.llamar("POST", "/movil/consentimientos", t_n, {**FIRMA, "huellaTexto": "0" * 64})
    st, _ = api.llamar("POST", "/movil/consentimientos", t_n, FIRMA)
    comprobar("Revocación: el socio firma otra vez el texto vigente (uno distinto es 409) y la solicitud vuelve a donde estaba",
              (st_v, r_v.get("codigo"), st) == (409, "TEXTO_DESACTUALIZADO", 201) and huella(sid_rv)[0] == "EN_PROCESO", f"{st_v} {st} {huella(sid_rv)}")
    api.llamar("PATCH", f"/solicitudes/{sid_rv}", t["ASESOR"], {"estado": "DESISTIDA", "motivo": "Fin del E2E"})

    # Control de la plataforma para E y F: Docker (contenedores) o Kubernetes (réplicas y pods), mismas comprobaciones.
    plataforma = "docker" if a.ml_contenedor else ("k8s" if a.k8s_namespace else None)

    def kube(*args: str, entrada: str | None = None) -> subprocess.CompletedProcess:
        return subprocess.run(["kubectl", "-n", a.k8s_namespace, *args], input=entrada, capture_output=True, text=True, timeout=600)

    replicas_ml = (kube("get", "deploy", "scoring-ml", "-o", "jsonpath={.spec.replicas}").stdout.strip() or "2") if plataforma == "k8s" else "1"

    def ml_detener() -> None:
        if plataforma == "docker":
            docker("stop", a.ml_contenedor)
        else:   # con réplicas = 0 el HPA no actúa; la Service queda sin endpoints (conexión rechazada al instante)
            kube("scale", "deploy/scoring-ml", "--replicas=0")
            kube("wait", "--for=delete", "pod", "-l", "app.kubernetes.io/name=scoring-ml", "--timeout=180s")

    def ml_reanudar() -> bool:
        if plataforma == "docker":
            docker("start", a.ml_contenedor)
            return esperar(lambda: docker("exec", a.ml_contenedor, "python", "-c",
                                          "import urllib.request;urllib.request.urlopen('http://localhost:8000/salud/ready',timeout=2)").returncode == 0, 90)
        kube("scale", "deploy/scoring-ml", f"--replicas={replicas_ml}")
        listo = kube("rollout", "status", "deploy/scoring-ml", "--timeout=300s").returncode == 0
        time.sleep(5)                                # la Service publica los endpoints listos
        return listo

    def ml_colgar() -> None:
        """scoring-ml acepta la conexión y no responde (equivale a docker pause): la evaluación espera su timeout."""
        if plataforma == "docker":
            docker("pause", a.ml_contenedor)
            return
        ml_detener()
        imagen = kube("get", "deploy", "scoring-ml", "-o", "jsonpath={.spec.template.spec.containers[0].image}").stdout.strip()
        codigo = ("import socket\ns=socket.socket();s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)\n"
                  "s.bind(('',8000));s.listen(64);c=[]\nwhile True:\n c.append(s.accept())\n")
        pod = {"apiVersion": "v1", "kind": "Pod",
               "metadata": {"name": "pjl-ml-colgado", "labels": {"app.kubernetes.io/name": "scoring-ml", "pjl.coop/prueba": "caida-sd03"}},
               "spec": {"automountServiceAccountToken": False,
                        "securityContext": {"runAsNonRoot": True, "runAsUser": 10001, "seccompProfile": {"type": "RuntimeDefault"}},
                        "containers": [{"name": "colgado", "image": imagen, "imagePullPolicy": "IfNotPresent",
                                        "command": ["python", "-c", codigo], "ports": [{"name": "http", "containerPort": 8000}],
                                        "securityContext": {"allowPrivilegeEscalation": False, "readOnlyRootFilesystem": True,
                                                            "capabilities": {"drop": ["ALL"]}},
                                        "resources": {"requests": {"cpu": "50m", "memory": "64Mi"},
                                                      "limits": {"cpu": "200m", "memory": "128Mi"}}}]}}
        kube("apply", "-f", "-", entrada=json.dumps(pod))
        kube("wait", "--for=condition=Ready", "pod/pjl-ml-colgado", "--timeout=120s")
        time.sleep(3)

    def ml_descolgar() -> None:
        if plataforma == "docker":
            docker("unpause", a.ml_contenedor)
        else:
            kube("delete", "pod", "pjl-ml-colgado", "--grace-period=0", "--force", "--wait=false")
            ml_reanudar()

    def api_matar() -> None:                        # caída abrupta: sin apagado ordenado
        if plataforma == "docker":
            docker("kill", a.api_contenedor)
        else:
            kube("delete", "pod", a.k8s_caida_pod, "--grace-period=0", "--force", "--wait=false")

    def api_levantar() -> None:                     # en Kubernetes el Deployment repone el pod solo
        if plataforma == "docker":
            docker("start", a.api_contenedor)

    if plataforma:
        ml_detener()
        try:
            sid_glm, st, r = consolidar(api, t, socio_libre(), consumo, 2500, 18)
            fila = bd.filas(f"SELECT modelo, JSON_VALUE(detalle, '$.riesgo.fuentePdInterna' RETURNING VARCHAR2(20)), NVL(JSON_VALUE(detalle, '$.riesgo.pdModeloMl' RETURNING VARCHAR2(40)), '-') FROM tb_evaluacion WHERE id_solicitud = {sid_glm}")
            comprobar(f"Respaldo ({plataforma}): con scoring-ml caído la evaluación usa el KISS GLM v15 y no inventa la PD ML",
                      st == 200 and fila and fila[0] == ["glm-kiss-v15", "GLM", "-"], f"{st} {fila}")
            res = r.get("resultado") or {}
            comprobar("Respaldo: PD maestra 60/40 también con el GLM v15",
                      res.get("pd") is not None and abs(0.6 * float(res["pdInterna"]) + 0.4 * float(res["pdBuro"]) - float(res["pd"])) < 2e-5,
                      f"pd {res.get('pd')}")
        finally:
            listo = ml_reanudar()
        sid_ml, st, r = consolidar(api, t, socio_libre(), consumo, 2500, 18)
        fila = bd.filas(f"""SELECT modelo, JSON_VALUE(detalle, '$.riesgo.fuentePdInterna' RETURNING VARCHAR2(20))
                            FROM tb_evaluacion WHERE id_solicitud = {sid_ml}""")
        comprobar("Respaldo: al volver scoring-ml la evaluación usa de nuevo el modelo ML (+glm-v15, fuente XGBOOST)",
                  listo and st == 200 and fila and fila[0][0].endswith("+glm-v15") and fila[0][1] == "XGBOOST", f"{st} {fila}")
    else:
        omitir("Respaldo KISS GLM v15 con scoring-ml detenido", "sin --ml-contenedor ni --k8s-namespace")

    # =========================================================== F. caída entre la consolidación y la evaluación
    caida_lista = (plataforma == "docker" and a.api_contenedor) or (plataforma == "k8s" and a.k8s_caida_pod and a.api_caida)
    if caida_lista and a.programador_rapido:
        api_c = Api(a.api_caida) if a.api_caida else api   # en Kubernetes: port-forward al pod que se va a matar
        cedula = socio_libre()
        st, s = api.llamar("POST", "/solicitudes", t["ASESOR"], formulario(cedula, consumo, 2500, 18, firma=True))
        sid_c = s["idSolicitud"]
        api.llamar("POST", f"/solicitudes/{sid_c}/kyc", t["ASESOR"], {"codigoDactilar": codigo_dactilar(cedula)})
        subir_documentos(api, t["ASESOR"], sid_c)
        revisar_documentos(api, t["ANALISTA"], sid_c)
        api.llamar("POST", f"/solicitudes/{sid_c}/datos-internos", t["ANALISTA"])
        ml_colgar()                                  # la evaluación queda esperando a scoring-ml (timeout 3 s)
        def consolidar_y_caer() -> None:
            try:
                api_c.llamar("POST", f"/solicitudes/{sid_c}/datos-externos", api.vigente(t["ANALISTA"]))
            except OSError:
                pass                                 # esperado: la conexión muere con core-api
        hilo = threading.Thread(target=consolidar_y_caer, daemon=True)
        hilo.start()
        consolidada = esperar(lambda: bd.valor(f"SELECT id_subetapa FROM tb_solicitud_credito WHERE id_solicitud = {sid_c}") == "3.1", 15, 0.2)
        api_matar()
        sin_decision = bd.valor(f"SELECT COUNT(*) FROM tb_decision WHERE id_solicitud = {sid_c}") == "0"
        ml_descolgar()
        comprobar(f"Caída ({plataforma}): core-api muere después del commit de DatosConsolidados y antes de la evaluación",
                  consolidada and sin_decision, f"3.1={consolidada} sin decisión={sin_decision}")
        api_levantar()
        arriba = esperar(lambda: api.llamar("GET", "/auth/demo")[0] == 200, 120)
        recuperada = esperar(lambda: bd.valor(f"SELECT COUNT(*) FROM tb_decision WHERE id_solicitud = {sid_c} AND instancia = 'MATRIZ_AUTOMATICA'") == "1", 240, 5)
        time.sleep(15)                               # otra vuelta del recuperador: no debe duplicar
        n = bd.filas(f"""SELECT (SELECT COUNT(*) FROM tb_decision WHERE id_solicitud = {sid_c}),
                                (SELECT COUNT(*) FROM tb_evaluacion WHERE id_solicitud = {sid_c}) FROM dual""")
        comprobar("Recuperación SD-03: tras reiniciar, el programador evalúa la solicitud pendiente una sola vez",
                  arriba and recuperada and n == [["1", "1"]], f"arriba={arriba} recuperada={recuperada} {n}")
    else:
        omitir("Caída y recuperación de SD-03", "requiere --programador-rapido y --api-contenedor/--ml-contenedor (Docker) "
                                                 "o --k8s-namespace, --k8s-caida-pod y --api-caida (Kubernetes)")

    # =========================================================== D. programador SD-06, MORA_CRITICA y provisiones
    if a.programador_rapido:
        antes = {acc: int(bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = '{acc}'"))
                 for acc in ("MONITOREO_CARTERA", "CALCULO_PROVISIONES")}
        bd.ejecutar("UPDATE tb_subetapa SET ultima_ejecucion = NULL, ejecutado_por = NULL WHERE id_subetapa IN ('6.1','6.3');")
        hechas = esperar(lambda: bd.valor("""SELECT COUNT(*) FROM tb_subetapa WHERE id_subetapa IN ('6.1','6.3')
                                             AND ultima_ejecucion IS NOT NULL""") == "2", 120, 3)
        time.sleep(45)                               # varias vueltas más del cron en todas las réplicas
        despues = {acc: int(bd.valor(f"SELECT COUNT(*) FROM tb_auditoria WHERE accion = '{acc}'")) for acc in antes}
        nodos = bd.filas("SELECT id_subetapa, ejecutado_por FROM tb_subetapa WHERE id_subetapa IN ('6.1','6.3') ORDER BY 1")
        comprobar("SD-06: monitoreo y provisiones se ejecutan una sola vez en el día aunque el cron dispare en varias réplicas",
                  hechas and all(despues[k] - antes[k] == 1 for k in antes) and all(n[1] for n in nodos),
                  f"ejecuciones {[(k, despues[k] - antes[k]) for k in antes]} nodos {nodos}")
        mal_cat = bd.valor("""SELECT COUNT(*) FROM tb_credito WHERE estado <> 'CANCELADO'
                              AND categoria_riesgo <> pkg_credito.categoria_por_mora(dias_mora)""")
        comprobar("CU-6.1 categoría de riesgo coherente con los días de mora en toda la cartera", mal_cat == "0", mal_cat)
        sin_alerta = bd.valor("""SELECT COUNT(*) FROM tb_credito c WHERE c.estado <> 'CANCELADO' AND c.dias_mora > 90
                                 AND NOT EXISTS (SELECT 1 FROM tb_alerta_cartera a WHERE a.id_credito = c.id_credito AND a.tipo = 'MORA_CRITICA')""")
        criticos = bd.valor("SELECT COUNT(*) FROM tb_credito WHERE estado <> 'CANCELADO' AND dias_mora > 90")
        comprobar("CU-6.1 MORA_CRITICA: todo crédito con mora > 90 días (c_mora_critica_dias) tiene su alerta crítica",
                  sin_alerta == "0" and int(criticos) > 0, f"créditos críticos={criticos} sin alerta={sin_alerta}")
        periodo = (hoy_ecuador() - timedelta(days=1)).strftime("%Y-%m")    # el del día que se cierra
        prov = bd.filas(f"""SELECT COUNT(*), SUM(perdida_esperada),
                                   SUM(CASE WHEN pd <> DECODE(categoria,'A',0.02,'B',0.08,'C',0.25,'D',0.60,1) THEN 1 ELSE 0 END)
                              FROM tb_provision WHERE periodo = '{periodo}'""")[0]
        prov.append(bd.valor("SELECT COUNT(*) FROM tb_credito WHERE estado <> 'CANCELADO'"))
        # Sesión nueva: si core-api se reinició (prueba F) sin claves RSA configuradas, las de desarrollo cambian
        st, pr = api.llamar("GET", f"/provisiones?periodo={periodo}", api.login(usuarios["CARTERA"], clave))
        total_api = float(((pr or {}).get("total") or {}).get("perdidaEsperada") or -1)
        comprobar("CU-6.3 provisiones: una fila por crédito activo, PD por categoría y total de la API = Σ PD×LGD×EAD en Oracle",
                  prov[0] == prov[3] and prov[2] == "0" and abs(total_api - float(prov[1])) < 0.01,
                  f"filas={prov[0]} activos={prov[3]} pd incoherentes={prov[2]} Σ={prov[1]} API={total_api}")
        cierre = (hoy_ecuador() - timedelta(days=1)).isoformat()
        st, rep = api.llamar("GET", f"/reportes/diarios/{cierre}", api.login(usuarios["CARTERA"], clave))
        c = ((rep or {}).get("contenido") or {})
        pe = c.get("perdidaEsperada") or {}
        comprobar("CU-6.3 reporte diario: una fila del cierre de ayer, con la cartera activa y la pérdida esperada del período",
                  st == 200 and bd.valor(f"SELECT COUNT(*) FROM rep_diario WHERE fecha = DATE '{cierre}'") == "1"
                  and str(pe.get("creditos")) == prov[0] and abs(float(pe.get("total") or -1) - float(prov[1])) < 0.01
                  and str((c.get("cartera") or {}).get("creditos")) == prov[3] and bool(c.get("gestion")),
                  f"HTTP {st} {pe} cartera={c.get('cartera')}")
        # AL-63: contrastar la fórmula por crédito, no solo el total que devuelve la API.
        filas_invalidas = bd.valor(f"""SELECT COUNT(*) FROM tb_provision WHERE periodo = '{periodo}'
                                        AND (pd NOT BETWEEN 0 AND 1 OR lgd NOT BETWEEN 0 AND 1 OR ead < 0
                                             OR perdida_esperada <> ROUND(pd * lgd * ead, 2))""")
        comprobar("AL-63: PD, LGD y EAD válidos y pérdida esperada calculada por crédito", filas_invalidas == "0", str(filas_invalidas))
        # GET debe consultar la foto persistida, no regenerarla ni recalcular previsiones.
        foto = f"SELECT TO_CHAR(generado, 'YYYY-MM-DD HH24:MI:SS.FF6') FROM rep_diario WHERE fecha = DATE '{cierre}'"
        firma_provision = f"""SELECT COUNT(*), MAX(TO_CHAR(fecha_calculo, 'YYYY-MM-DD HH24:MI:SS.FF6')),
                                     NVL(SUM(perdida_esperada), 0) FROM tb_provision WHERE periodo = '{periodo}'"""
        marca = bd.valor(foto)
        provision_antes = bd.filas(firma_provision)
        token_cartera = api.login(usuarios["CARTERA"], clave)
        st_lista, _ = api.llamar("GET", "/reportes/diarios", token_cartera)
        st_rep, rep2 = api.llamar("GET", f"/reportes/diarios/{cierre}", token_cartera)
        st_prov, _ = api.llamar("GET", f"/provisiones?periodo={periodo}", token_cartera)
        marca_despues = bd.valor(foto)
        provision_despues = bd.filas(firma_provision)
        comprobar("AL-63: consultas GET conservan la foto diaria almacenada",
                  st == st_lista == st_rep == st_prov == 200 and bool(marca) and marca == marca_despues
                  and (rep2 or {}).get("contenido") == c and provision_antes == provision_despues,
                  f"{st_lista}/{st_rep}/{st_prov}, reporte sin cambios={marca == marca_despues}, provisiones sin cambios={provision_antes == provision_despues}")
        # Ejecuta el validador SQL histórico en el Oracle desechable de E2E. Su SAVEPOINT revierte la foto de prueba.
        validador_reporte = Path(__file__).resolve().parents[2] / "database/migraciones/2026-12-15_reporte_diario_validacion.sql"
        bd.ejecutar(validador_reporte.read_text(encoding="utf-8"))
        comprobar("AL-63: validador SQL de reporte diario compatible con WebAuthn", True, "validación y rollback completados")
        st_r, _ = api.llamar("GET", "/reportes/diarios", api.login(usuarios["ASESOR"], clave))
        st_n, _ = api.llamar("GET", "/reportes/diarios/2000-01-01", api.login(usuarios["CARTERA"], clave))
        comprobar("CU-6.3 reportes: el asesor no accede (403) y un día sin reporte responde 404", (st_r, st_n) == (403, 404), f"{st_r}/{st_n}")
    else:
        omitir("Programador SD-06 (candado, MORA_CRITICA, provisiones)", "sin --programador-rapido")

    fallas = [n for n, ok, _ in RESULTADOS if not ok]
    print(f"\n{len(RESULTADOS) - len(fallas)}/{len(RESULTADOS)} comprobaciones correctas · {len(OMITIDAS)} omitida(s)")
    if a.exigir_completo and OMITIDAS:
        print(f"--exigir-completo: {len(OMITIDAS)} prueba(s) omitida(s) cuentan como falla: {', '.join(OMITIDAS)}")
        return 1
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
