#!/usr/bin/env python3
"""Prueba de iac/observabilidad/inclusion-y-cartera.sql (INC-01, INC-01b e INC-02) en Oracle, con datos controlados.

Dentro de una sola transacción retira las decisiones y evaluaciones, inserta casos sintéticos sobre solicitudes que ya
existen, ejecuta las consultas tal como están en el archivo y termina con ROLLBACK: no deja cambios. Solo para bases
desechables con los datos de prueba.

  PJL_E2E_ORACLE_CONEXION='SCORE_PJL/<clave>@//localhost:1521/FREEPDB1' \\
  python3 -I tests/database/inclusion_cartera_test.py --oracle-contenedor <contenedor>
"""
from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(RAIZ / "tests" / "e2e"))
from riesgos_sad import Oracle  # noqa: E402

A, R, V = "APROBADO", "RECHAZADO", "SUJETO_VERIFICACION"
FUERA, ELEG, PUNTAJE, CAP = "FUERA DEL ALCANCE DEL NANOCRÉDITO", "RECHAZO POR ELEGIBILIDAD", "RECHAZO POR PUNTAJE", "RECHAZO POR CAPACIDAD"
APETITO = "RECHAZADO: RIESGO EXCEDE APETITO SIN COMPENSACIÓN DE PRICING"

# INC-01: (caso, fuente explícita, score de la consulta, desfase de la consulta en horas, fallo del comité, categoría esperada).
# desfase None = sin consulta; negativo = antes de la evaluación.
HISTORIAL = [
    ("T13 histórica con un 600 real del buró", None, 600, -1, None, "BURO"),
    ("T12 histórica sin fuente y con score", None, 780, -1, None, "BURO"),
    ("T14 histórica que imputó 600: la consulta no tiene score", None, None, -1, None, "SIN_HISTORIAL"),
    ("Score 0: se trata como sin historial (ADR 0008)", None, 0, -1, None, "SIN_HISTORIAL"),
    ("T15 histórica sin consulta", None, None, None, None, "SIN_CONSULTA"),
    ("Consulta posterior a la evaluación", None, 700, 1, None, "INFORMACION_INSUFICIENTE"),
    ("T17 la fuente explícita manda sobre la consulta", "SIN_HISTORIAL", 700, -1, None, "SIN_HISTORIAL"),
    ("T17 fuente explícita BURO sin consulta", "BURO", None, None, None, "BURO"),
    ("Fuente desconocida: decide la consulta", "OTRA", None, -1, None, "SIN_HISTORIAL"),
    ("El comité resolvió una verificación", "SIN_HISTORIAL", None, -1, A, "SIN_HISTORIAL"),
]
# INC-02: (caso, dictamen, veredicto, cumple_politica, filtros en N, columna esperada)
MATRIZ = [
    ("Aprobada", A, "APROBADO AUTOMÁTICO", "S", "", "aprobadas"),
    ("T22 verificación", V, "ZONA GRIS: SOCIO SIN HISTORIAL EN EL BURÓ", "S", "", "verificacion"),
    ("T18 antigüedad mínima", R, ELEG, "S", "", "rechazo_elegibilidad"),
    ("T19 rango de monto o plazo", R, FUERA, "N", "", "rechazo_elegibilidad"),
    ("Rango con mora: gana el veredicto del motor", R, FUERA, "N", "M", "rechazo_elegibilidad"),
    ("Identidad o consentimiento", R, ELEG, "N", "", "rechazo_elegibilidad"),
    ("Mora y capacidad a la vez: política", R, ELEG, "N", "MC", "rechazo_politica"),
    ("Edad (Nanocrédito)", R, ELEG, "N", "E", "rechazo_politica"),
    ("Política (KISS)", R, "NEGADO POR POLÍTICA", "N", "L", "rechazo_politica"),
    ("Cuota sobre ingreso (Nanocrédito)", R, ELEG, "N", "C", "rechazo_capacidad"),
    ("T21 el flujo no alcanza el mínimo", R, CAP, "S", "", "rechazo_capacidad"),
    ("T21 capacidad (KISS)", R, "NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD", "N", "S", "rechazo_capacidad"),
    ("T20 puntaje bajo el corte", R, PUNTAJE, "S", "", "rechazo_riesgo"),
    ("T20 PD fuera del apetito", R, APETITO, "S", "", "rechazo_riesgo"),
    ("Rechazo sin veredicto guardado", R, None, "S", "", "no_clasificable"),
]
COLUMNAS = ["evaluadas", "aprobadas", "verificacion", "rechazo_elegibilidad", "rechazo_politica", "rechazo_capacidad", "rechazo_riesgo",
            "no_clasificable", "rechazo_rango", "rechazo_antiguedad"]


def consulta(inicio: str, fin: str) -> str:
    """Una consulta del archivo, sin sus líneas de comentario."""
    texto = (RAIZ / "iac/observabilidad/inclusion-y-cartera.sql").read_text(encoding="utf-8")
    parte = texto[texto.index(f"-- {inicio} ·"):texto.index(f"-- {fin} ·")]
    return "\n".join(x for x in parte.splitlines() if x.strip() and not x.startswith("--"))


def lit(v) -> str:
    return "NULL" if v is None else str(v) if isinstance(v, int) else f"'{v}'"


CASO = """
DECLARE
  TYPE ids IS TABLE OF NUMBER;
  sol ids;
  PROCEDURE caso(i NUMBER, dictamen VARCHAR2, veredicto VARCHAR2, cumple CHAR, malos VARCHAR2, fuente VARCHAR2, score NUMBER, horas NUMBER, comite VARCHAR2) IS
    ev NUMBER;
    det VARCHAR2(400) := '{"riesgo":{' || CASE WHEN fuente IS NOT NULL THEN '"fuentePdBuro":"' || fuente || '"' END || '}'
                         || CASE WHEN veredicto IS NOT NULL THEN ',"veredicto":"' || veredicto || '"' END || '}';
  BEGIN
    INSERT INTO tb_evaluacion (id_solicitud, filtro_edad, filtro_capacidad_minima, filtro_mora_vigente, filtro_sobreendeudamiento, filtro_listas,
                               supera_filtros, ingreso_mensual, gasto_mensual, cuota_propuesta, ratio_cuota_ingreso, nivel_endeudamiento, flujo_disponible,
                               pd_interna, pd_buro, pd_maestra, score_num, modelo, categoria, punto_corte, tasa_raroc, factores_json, detalle, fecha_evaluacion)
    VALUES (sol(i),
            DECODE(INSTR(NVL(malos, '-'), 'E'), 0, 'S', 'N'), DECODE(INSTR(NVL(malos, '-'), 'C'), 0, 'S', 'N'), DECODE(INSTR(NVL(malos, '-'), 'M'), 0, 'S', 'N'), DECODE(INSTR(NVL(malos, '-'), 'S'), 0, 'S', 'N'), DECODE(INSTR(NVL(malos, '-'), 'L'), 0, 'S', 'N'),
            cumple, 900, 300, 50, 0.1, 0.1, 400, 0.05, 0.05, 0.05, 700, 'prueba-sql', 'B', 650, 15.6,
            '[]', det, TIMESTAMP '2026-03-10 12:00:00') RETURNING id_evaluacion INTO ev;
    IF horas IS NOT NULL THEN
      FOR c IN (SELECT column_value AS fte FROM sys.odcivarchar2list('BURO_CREDITO', 'CENTRAL_RIESGOS_SEPS')) LOOP
        INSERT INTO tb_consulta_externa (id_solicitud, id_consentimiento, fuente, score_buro, fecha_consulta)
        VALUES (sol(i), (SELECT MIN(id_consentimiento) FROM tb_consentimiento_lopdp), c.fte, CASE c.fte WHEN 'BURO_CREDITO' THEN score END,
                TIMESTAMP '2026-03-10 12:00:00' + NUMTODSINTERVAL(horas, 'HOUR'));
      END LOOP;
    END IF;
    INSERT INTO tb_decision (id_evaluacion, id_solicitud, instancia, veredicto_maestro, cumple_politica, motivo, fecha)
    VALUES (ev, sol(i), 'MATRIZ_AUTOMATICA', dictamen, cumple, 'Prueba SQL', TIMESTAMP '2026-03-10 12:00:01');
    IF comite IS NOT NULL THEN
      INSERT INTO tb_decision (id_evaluacion, id_solicitud, instancia, veredicto_maestro, cumple_politica, motivo, acta_comite, fecha)
      VALUES (ev, sol(i), 'COMITE', comite, 'S', 'Prueba SQL', 'AC-SQL', TIMESTAMP '2026-03-11 12:00:00');
    END IF;
  END;
BEGIN
  DELETE FROM tb_decision;
  DELETE FROM tb_evaluacion;
  DELETE FROM tb_consulta_externa;
  SELECT id_solicitud BULK COLLECT INTO sol FROM tb_solicitud_credito ORDER BY id_solicitud FETCH FIRST 40 ROWS ONLY;
  %s
END;
/
"""


def correr(bd: Oracle, llamadas: list[str], sql: str) -> list[list[str]]:
    salida = bd._correr(CASO % "\n  ".join(llamadas) + "PROMPT ===\n" + sql + "\nROLLBACK;")
    return [[c.strip() for c in x.split("|")] for x in salida.split("===", 1)[1].splitlines() if x.strip()]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--oracle-contenedor", required=True)
    a = ap.parse_args()
    bd = Oracle(["docker", "exec", "-i", a.oracle_contenedor], os.environ["PJL_E2E_ORACLE_CONEXION"])
    fallas = 0

    def ok(nombre: str, bien: bool, detalle: object = "") -> None:
        nonlocal fallas
        fallas += not bien
        print(f"[{'OK ' if bien else 'FALLA'}] {nombre}" + (f" — {detalle}" if detalle != "" else ""), flush=True)

    estado = "SELECT (SELECT COUNT(*) FROM tb_decision) || '/' || (SELECT COUNT(*) FROM tb_evaluacion) || '/' || (SELECT COUNT(*) FROM tb_consulta_externa) FROM dual"
    antes = bd.valor(estado)
    inc01, inc01b, inc02 = consulta("INC-01", "INC-01b"), consulta("INC-01b", "INC-02"), consulta("INC-02", "CAL-01")

    # ------------------------------------------------------------------ INC-01
    def llamada01(i: int, c: tuple) -> str:
        _, fuente, score, horas, comite, _ = c
        return f"caso({i}, '{V if comite else R}', 'X', 'S', NULL, {lit(fuente)}, {lit(score)}, {lit(horas)}, {lit(comite)});"

    for c in HISTORIAL:
        f = correr(bd, [llamada01(1, c)], inc01)
        ok(f"INC-01 · {c[0]} → {c[5]}", len(f) == 1 and f[0][1:3] == [c[5], "1"], f)
    todas = [llamada01(i, c) for i, c in enumerate(HISTORIAL, 1)]
    # Una verificación sin resolver no cuenta como resuelta
    pendiente = f"caso({len(todas) + 1}, '{V}', 'X', 'S', NULL, 'SIN_HISTORIAL', NULL, -1, NULL);"
    f = correr(bd, [*todas, pendiente], inc01)
    ok("T23 INC-01: las resueltas suman las solicitudes con dictamen final, sin duplicar por la segunda fuente (T16)",
       sum(int(x[2]) for x in f) == len(HISTORIAL) and sum(int(x[3]) for x in f) == 1, f)
    try:
        correr(bd, [todas[0], "INSERT INTO tb_consulta_externa (id_solicitud, id_consentimiento, fuente) "
                              "VALUES (sol(1), (SELECT MIN(id_consentimiento) FROM tb_consentimiento_lopdp), 'BURO_CREDITO');"], inc01)
        ok("T16 el esquema impide dos consultas al buró en una solicitud", False)
    except RuntimeError as e:
        ok("T16 el esquema impide dos consultas al buró en una solicitud (uk_cext)", "ORA-00001" in str(e))

    # ------------------------------------------------------------------ INC-01b
    def auditar(accion: str, detalle: str) -> str:
        return (f"INSERT INTO tb_auditoria (usuario, accion, entidad, id_entidad, detalle, fecha) VALUES ('prueba', '{accion}', 'INTEGRACION', "
                f"'los servicios externos', '{detalle}', TIMESTAMP '1999-01-10 00:00:00');")

    f = correr(bd, [auditar("INTEGRACION_FALLA", "/{cedula}/buro · HTTP 503"), auditar("INTEGRACION_CIRCUITO_ABIERTO", "/{cedula}/central-riesgos · HTTP 503"),
                    auditar("INTEGRACION_FALLA", "/{cedula}/listas · HTTP 503"), auditar("INTEGRACION_OPERACION", "/{cedula}/buro · ok")], inc01b)
    f = [x for x in f if x[0] == "1999-01"]
    ok("T27 INC-01b cuenta las fallas del buró y la central, no las de otros servicios",
       f == [["1999-01", "INTEGRACION_CIRCUITO_ABIERTO", "1"], ["1999-01", "INTEGRACION_FALLA", "1"]], f)

    f = correr(bd, [llamada01(1, HISTORIAL[3]), auditar("INTEGRACION_OPERACION", "/{cedula}/buro · score 0")], inc01b)
    ok("INC-01b excluye la respuesta exitosa con score 0", not any(x[0] == "1999-01" for x in f))
    invalida = auditar("INTEGRACION_RESPUESTA_INVALIDA", "/{cedula}/buro · contrato")
    f = correr(bd, [invalida, invalida], inc01b)
    ok("INC-01b cuenta cada respuesta inválida", [x for x in f if x[0] == "1999-01"] == [["1999-01", "INTEGRACION_RESPUESTA_INVALIDA", "2"]])
    f = correr(bd, [auditar("INTEGRACION_FALLA", "/{cedula}/buro · HTTP 503")], inc01)
    ok("INC-01 no clasifica el fallo sin evaluación como socio sin historial", not f)
    f = correr(bd, [todas[0], "UPDATE tb_evaluacion SET categoria='E', score_num=0, punto_corte=0, pd_maestra=1;"],
               "SELECT categoria, score_num, punto_corte, pd_maestra FROM v_evaluacion_scoring;")
    ok("La E y el cero de un modelo con PD no se ocultan", f == [["E", "0", "0", "1"]], f)

    # ------------------------------------------------------------------ INC-02
    def llamada02(i: int, c: tuple) -> str:
        _, dictamen, veredicto, cumple, malos, _ = c
        return f"caso({i}, '{dictamen}', {lit(veredicto)}, '{cumple}', {lit(malos)}, 'BURO', NULL, NULL, NULL);"

    for c in MATRIZ:
        f = correr(bd, [llamada02(1, c)], inc02)
        fila = dict(zip(COLUMNAS, map(int, f[0][1:]))) if len(f) == 1 else {}
        esperado = {k: 0 for k in COLUMNAS} | {"evaluadas": 1, c[5]: 1, "rechazo_rango": int(c[2] == FUERA), "rechazo_antiguedad": int(c[2] == ELEG and c[3] == "S")}
        ok(f"INC-02 · {c[0]} → {c[5]}", fila == esperado, "" if fila == esperado else f)
    f = correr(bd, [llamada02(i, c) for i, c in enumerate(MATRIZ, 1)], inc02)
    v = dict(zip(COLUMNAS, map(int, f[0][1:])))
    ok("T24 INC-02: evaluadas es la suma exacta de las siete categorías", v["evaluadas"] == len(MATRIZ) == sum(v[k] for k in COLUMNAS[1:8]), v)
    ok("INC-02: rango y antigüedad son parte de elegibilidad", (v["rechazo_rango"], v["rechazo_antiguedad"], v["rechazo_elegibilidad"]) == (2, 1, 4), "")

    # ------------------------------------------------------------------ los datos de la base, sin tocarlos
    ok("La base quedó igual (ROLLBACK)", bd.valor(estado) == antes, antes)
    finales = int(bd.valor("""SELECT COUNT(DISTINCT id_solicitud) FROM tb_decision d WHERE veredicto_maestro <> 'SUJETO_VERIFICACION' AND NOT EXISTS
                              (SELECT 1 FROM tb_decision o WHERE o.id_solicitud = d.id_solicitud AND o.id_decision <> d.id_decision
                                  AND DECODE(o.instancia, 'COMITE', 0, 'ANALISTA', 1, 2) <= DECODE(d.instancia, 'COMITE', 0, 'ANALISTA', 1, 2)
                                  AND (DECODE(o.instancia, 'COMITE', 0, 'ANALISTA', 1, 2) < DECODE(d.instancia, 'COMITE', 0, 'ANALISTA', 1, 2) OR o.fecha > d.fecha))""") or 0)
    f = bd.filas(inc01)
    ok("INC-01 con los datos de la base: el total cuadra con los dictámenes finales", sum(int(x[2]) for x in f) == finales, f"{finales} {f}")
    f = bd.filas(inc02)
    matriz = int(bd.valor("SELECT COUNT(*) FROM tb_decision WHERE instancia = 'MATRIZ_AUTOMATICA'") or 0)
    ok("INC-02 con los datos de la base: cada mes cuadra y el total es el de la matriz",
       all(int(x[1]) == sum(map(int, x[2:9])) for x in f) and sum(int(x[1]) for x in f) == matriz, f"{matriz} evaluaciones en {len(f)} meses")
    bd._correr((RAIZ / "iac/observabilidad/inclusion-y-cartera.sql").read_text(encoding="utf-8"))
    ok("El archivo completo se ejecuta en SQL*Plus sin errores", True)
    print(f"\nFallas: {fallas}")
    return 1 if fallas else 0


if __name__ == "__main__":
    sys.exit(main())
