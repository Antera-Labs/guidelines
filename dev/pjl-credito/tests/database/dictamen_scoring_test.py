"""Prueba de la migración e inspección de tb_dictamen_scoring (SAD v1 → tb_evaluacion + tb_decision).

Solo para una base de PRUEBA desechable (crea tablas del modelo v1 en SCORE_PJL). Comprueba:
  1. inspección de la tabla original con la estructura del SAD v1: filas, duplicados, huérfanas y conciliación;
  2. la migración 2026-12-14_sad_v2_1_0.sql la respalda como BK_V210_DICTAMEN_SCORING sin perder filas
     (y es idempotente: se ejecuta dos veces);
  3. la inspección del respaldo da los mismos números (no se transformó ni borró nada);
  4. una variante con id_solicitud UUID (como el SAD v1) se informa como INCOMPATIBLE, sin inferir claves.
Uso:
  PJL_E2E_ORACLE_CONEXION='SCORE_PJL/<clave>@//localhost:1521/FREEPDB1' \\
  python3 -I tests/database/dictamen_scoring_test.py --oracle-contenedor <contenedor-oracle-de-prueba>
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
MIG = RAIZ / "database/migraciones"
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
FALLAS: list[str] = []
# Toda estructura creada por esta prueba lleva esta etiqueta: no es la estructura ni son datos institucionales.
ETIQUETA = "SINTETICO-PRUEBA: estructura del diccionario del SAD v1, no extraida de la base institucional"


def comprobar(nombre: str, ok: bool, detalle: str = "") -> None:
    print(f"[{'OK ' if ok else 'FALLA'}] {nombre}" + (f" — {detalle}" if detalle else ""), flush=True)
    if not ok:
        FALLAS.append(nombre)


def sqlplus(contenedor: str, conexion: str, guion: str) -> str:
    r = subprocess.run(["docker", "exec", "-i", contenedor, "sqlplus", "-S", "/nolog"],
                       input=f"CONNECT {conexion}\n{guion}\nEXIT\n", capture_output=True, text=True, encoding="utf-8", timeout=600)
    return r.stdout + r.stderr


def inspeccion(contenedor: str, conexion: str) -> dict[str, str]:
    salida = sqlplus(contenedor, conexion, (MIG / "2026-12-14_dictamen_scoring_inspeccion.sql").read_text(encoding="utf-8"))
    datos = {}
    for linea in salida.splitlines():
        if linea.startswith("INSPECCION_DICTAMEN|"):
            partes = linea.split("|")
            datos[partes[1]] = partes[2]
    return datos


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--oracle-contenedor", required=True)
    a = ap.parse_args()
    cx = os.environ["PJL_E2E_ORACLE_CONEXION"]
    c = a.oracle_contenedor

    # Datos de prueba con la estructura del SAD v1 (id_solicitud NUMBER para poder conciliar), etiquetados como sintéticos
    def valor(consulta: str) -> str:
        filas = [x.strip() for x in sqlplus(c, cx, f"SET HEADING OFF FEEDBACK OFF PAGESIZE 0 LINESIZE 400\n{consulta};").splitlines() if x.strip()]
        return filas[0] if filas else ""

    if valor("SELECT COUNT(*) FROM user_tables WHERE table_name IN ('TB_DICTAMEN_SCORING','BK_V210_DICTAMEN_SCORING')") != "0":
        print("La base ya tiene tb_dictamen_scoring o su respaldo: use una base de prueba limpia.")
        return 2
    sol1, score1, ver1 = valor("""SELECT e.id_solicitud || '|' || e.score_num || '|' || d.veredicto_maestro FROM tb_evaluacion e
        JOIN tb_decision d ON d.id_solicitud = e.id_solicitud AND d.instancia = 'MATRIZ_AUTOMATICA'
        ORDER BY e.id_evaluacion FETCH FIRST 1 ROWS ONLY""").split("|")
    sol2, score2 = valor("SELECT id_solicitud || '|' || score_num FROM tb_evaluacion WHERE id_solicitud <> " + sol1
                         + " ORDER BY id_evaluacion FETCH FIRST 1 ROWS ONLY").split("|")
    sol3 = valor("""SELECT MIN(s.id_solicitud) FROM tb_solicitud_credito s
        WHERE NOT EXISTS (SELECT 1 FROM tb_evaluacion e WHERE e.id_solicitud = s.id_solicitud)""")
    texto_v1 = {"APROBADO": "Aprobado", "RECHAZADO": "Rechazado", "SUJETO_VERIFICACION": "Sujeto a Verificación"}[ver1]
    sqlplus(c, cx, f"""WHENEVER SQLERROR EXIT FAILURE
CREATE TABLE tb_dictamen_scoring (id_dictamen VARCHAR2(36) PRIMARY KEY, id_solicitud NUMBER NOT NULL,
  score_num NUMBER(4) NOT NULL, veredicto VARCHAR2(30) NOT NULL, monto_sugerido NUMBER(10,2) NOT NULL);
INSERT INTO tb_dictamen_scoring VALUES ('a1b2c3d4-0000-4000-8000-000000000001', {sol1}, {score1}, '{texto_v1}', 1500);
INSERT INTO tb_dictamen_scoring VALUES ('a1b2c3d4-0000-4000-8000-000000000002', {sol2}, {int(score2) + 25}, 'Aprobado', 900);
INSERT INTO tb_dictamen_scoring VALUES ('a1b2c3d4-0000-4000-8000-000000000003', {sol3}, 610, 'Rechazado', 400);
INSERT INTO tb_dictamen_scoring VALUES ('a1b2c3d4-0000-4000-8000-000000000004', 99999991, 700, 'Aprobado', 300);
COMMENT ON TABLE tb_dictamen_scoring IS '{ETIQUETA}';
COMMIT;""")
    esperado = {"ESTRUCTURA": "COINCIDE_SAD_V1", "FILAS": "4", "ID_DICTAMEN_DUPLICADOS": "0", "NULOS_OBLIGATORIOS": "0",
                "SCORE_FUERA_DE_RANGO": "0", "HUERFANAS": "1", "CON_EVALUACION": "2", "SCORE_DIFERENTE": "1",
                "VEREDICTO_DIFERENTE": "0", "SIN_EVALUACION_EQUIVALENTE": "1", "ACCION": "CONSERVAR_RESPALDO"}
    antes = inspeccion(c, cx)
    comprobar("Inspección de la tabla original (SAD v1): filas, huérfanas, diferencias y sin equivalente",
              antes.get("ESTADO") == "ORIGINAL" and all(antes.get(k) == v for k, v in esperado.items()), str(antes))

    for vuelta in (1, 2):
        guion = (MIG / "2026-12-14_sad_v2_1_0.sql").read_text(encoding="utf-8")
        salida = sqlplus(c, cx, guion)
        comprobar(f"Migración v2.1.0 (vuelta {vuelta}) sin errores ORA-", "ORA-" not in salida and "SP2-" not in salida,
                  salida.strip().splitlines()[-1][:160] if salida.strip() else "")
    despues = inspeccion(c, cx)
    comprobar("Tras migrar: la tabla queda como respaldo BK_V210_DICTAMEN_SCORING", despues.get("ESTADO") == "RESPALDO", str(despues.get("ESTADO")))
    comprobar("Tras migrar: mismos números que antes (no se transformó ni se borró ninguna fila)",
              {k: despues.get(k) for k in esperado} == {k: antes.get(k) for k in esperado}, str(despues))
    etiqueta = valor("SELECT comments FROM user_tab_comments WHERE table_name = 'BK_V210_DICTAMEN_SCORING'")
    comprobar("El respaldo conserva la etiqueta de datos sintéticos (no se confunde con historia institucional)",
              etiqueta == ETIQUETA, etiqueta[:60])
    val = sqlplus(c, cx, (MIG / "2026-12-14_sad_v2_1_0_validacion.sql").read_text(encoding="utf-8"))
    comprobar("Validación de la migración sin errores", "ORA-" not in val and "FALLA" not in val.upper(), val.strip().splitlines()[-1][:160] if val.strip() else "")

    # Variante UUID (como el diccionario del SAD v1): no se infieren equivalencias de claves
    sqlplus(c, cx, f"""WHENEVER SQLERROR EXIT FAILURE
CREATE TABLE tb_dictamen_scoring (id_dictamen VARCHAR2(36) PRIMARY KEY, id_solicitud VARCHAR2(36) NOT NULL,
  score_num NUMBER(4) NOT NULL, veredicto VARCHAR2(30) NOT NULL, monto_sugerido NUMBER(10,2) NOT NULL);
INSERT INTO tb_dictamen_scoring VALUES ('b1', 'c56a4180-65aa-42ec-a945-5fd21dec0538', 640, 'Aprobado', 800);
COMMENT ON TABLE tb_dictamen_scoring IS '{ETIQUETA}';
COMMIT;""")
    uuid = inspeccion(c, cx)
    comprobar("Variante con id_solicitud UUID → CLAVE INCOMPATIBLE (requiere tabla de equivalencias del origen)",
              uuid.get("CLAVE") == "INCOMPATIBLE" and uuid.get("FILAS") == "1", str(uuid))
    salida = sqlplus(c, cx, "SELECT COUNT(*) FROM bk_v210_dictamen_scoring;")
    comprobar("El respaldo conserva sus 4 filas", "4" in salida.split(), salida.strip()[-40:])

    print(f"\n{'Sin fallas' if not FALLAS else f'{len(FALLAS)} falla(s)'}")
    return 1 if FALLAS else 0


if __name__ == "__main__":
    sys.exit(main())
