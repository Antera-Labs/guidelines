"""Prueba del procedimiento de activación de Oracle TDE (iac/oracle/tde-*.sql) en una base DESECHABLE.

Nunca contra la base institucional ni contra una pila con datos que importen: reinicia el contenedor y cifra USERS.
Pasos y comprobaciones:
  1. Estado inicial: tde-verificacion.sql → TDE_NO_ACTIVO; un marcador de texto insertado en SCORE_PJL aparece en
     claro dentro del datafile de USERS (prueba de que sin TDE los datos en reposo son legibles).
  2. Fase 1 (WALLET_ROOT en el spfile) y reinicio; fase 2 con una clave aleatoria que viaja por stdin y no se guarda.
  3. tde-verificacion.sql → TDE_ACTIVO; el marcador ya NO aparece en el datafile; SCORE_PJL sigue legible por SQL.
  4. Reinicio: el keystore auto-login abre solo y los datos siguen accesibles (validación del esquema SAD).
  5. Reversión (tde-reversion.sql): USERS vuelve a NO cifrado y los datos siguen íntegros.
Uso: python3 -I tests/database/tde_activacion_test.py --oracle-contenedor <contenedor-desechable> [--sin-reversion]
"""
import argparse
import secrets
import subprocess
import sys
import time
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")
RAIZ = Path(__file__).resolve().parents[2]
SQL = RAIZ / "iac" / "oracle"
WALLET = "/opt/oracle/oradata/pjl-wallet"
fallas: list[str] = []


def ok(cond, que, detalle=""):
    print(("[OK ] " if cond else "[FALLA] ") + que + (f" — {detalle}" if detalle else ""), flush=True)
    if not cond:
        fallas.append(que)


ap = argparse.ArgumentParser()
ap.add_argument("--oracle-contenedor", required=True)
ap.add_argument("--sin-reversion", action="store_true")
a = ap.parse_args()
C = a.oracle_contenedor


def sysdba(texto: str, entrada: str = "") -> str:
    r = subprocess.run(["docker", "exec", "-i", C, "bash", "-c", "sqlplus -S / as sysdba"],
                       input=entrada + texto + "\nEXIT\n", capture_output=True, text=True, encoding="utf-8", timeout=900)
    return r.stdout + r.stderr


def script(nombre: str, args: str = "", entrada: str = "") -> str:
    """Ejecuta el .sql tal como lo documenta su cabecera: sqlplus @archivo [args], con la clave (si hay) por stdin."""
    subprocess.run(["docker", "exec", C, "mkdir", "-p", "/tmp/pjl-tde"], check=True)
    subprocess.run(["docker", "cp", str(SQL / nombre), f"{C}:/tmp/pjl-tde/{nombre}"], check=True, capture_output=True)
    r = subprocess.run(["docker", "exec", "-i", C, "bash", "-c", f"sqlplus -S / as sysdba @/tmp/pjl-tde/{nombre} {args}"],
                       input=entrada, capture_output=True, text=True, encoding="utf-8", timeout=900)
    return r.stdout + r.stderr


def veredicto() -> str:
    salida = script("tde-verificacion.sql")
    return next((l.split("|")[1] for l in salida.splitlines() if l.startswith("VEREDICTO|")), salida[-300:])


def datafile() -> str:
    return sysdba("SET HEADING OFF FEEDBACK OFF PAGESIZE 0\nALTER SESSION SET CONTAINER = FREEPDB1;\n"
                  "SELECT file_name FROM dba_data_files WHERE tablespace_name = 'USERS';").strip().splitlines()[-1].strip()


def marcador_en_disco(marca: str) -> bool | None:
    """True/False si se pudo leer el datafile; None si no (la prueba no debe darse por buena sin leerlo)."""
    sysdba("ALTER SYSTEM CHECKPOINT;")
    ruta = datafile()
    if not ruta.startswith("/") or not ruta.endswith(".dbf"):
        return None
    r = subprocess.run(["docker", "exec", C, "grep", "-c", "-a", marca, ruta], capture_output=True, text=True)
    return r.stdout.strip() not in ("", "0")


def reiniciar() -> bool:
    subprocess.run(["docker", "restart", C], capture_output=True, timeout=300)
    fin = time.time() + 600
    while time.time() < fin:
        lineas = sysdba("SET HEADING OFF FEEDBACK OFF\nALTER SESSION SET CONTAINER = FREEPDB1;\n"
                        "SELECT 'ESTADO=' || open_mode FROM v$database;").split()
        if "ESTADO=READ" in lineas and "ORA-" not in " ".join(lineas):   # «ESTADO=READ WRITE» como palabras sueltas
            time.sleep(10)                                               # la PDB y el listener terminan de abrir
            return True
        time.sleep(5)
    return False


def filas_score() -> str:
    return sysdba("SET HEADING OFF FEEDBACK OFF PAGESIZE 0\nALTER SESSION SET CONTAINER = FREEPDB1;\n"
                  "SELECT COUNT(*) FROM SCORE_PJL.tb_socio;").strip().splitlines()[-1].strip()


marca = "PJLTDEMARCA" + secrets.token_hex(6).upper()
ok(veredicto() == "TDE_NO_ACTIVO", "Estado inicial: TDE no activo (Oracle Free sin keystore)")
socios = filas_score()
salida = sysdba("SET FEEDBACK OFF\nALTER SESSION SET CONTAINER = FREEPDB1;\n"
                "BEGIN EXECUTE IMMEDIATE 'DROP TABLE SCORE_PJL.zz_prueba_tde PURGE'; EXCEPTION WHEN OTHERS THEN NULL; END;\n/\n"
                f"CREATE TABLE SCORE_PJL.zz_prueba_tde (texto VARCHAR2(60)) TABLESPACE USERS;\n"
                f"INSERT INTO SCORE_PJL.zz_prueba_tde VALUES ('{marca}');\nCOMMIT;")
ok(marcador_en_disco(marca) is True, "Sin TDE el marcador insertado en SCORE_PJL se lee en claro en el datafile de USERS", datafile())

subprocess.run(["docker", "exec", C, "mkdir", "-p", f"{WALLET}/tde"], check=True)
f1 = script("tde-activacion-fase1.sql", WALLET)
ok("SIGUIENTE|" in f1 and "ORA-" not in f1, "Fase 1: WALLET_ROOT en el spfile",
   next((l for l in f1.splitlines() if l.startswith("VERSION|")), "")[:90])
ok(reiniciar(), "Reinicio tras la fase 1")
clave = secrets.token_urlsafe(24)                        # solo en memoria; no se imprime ni se guarda
f2 = script("tde-activacion-fase2.sql", entrada=clave + "\n")
del clave
ok("CIFRADO|USERS|YES" in f2 and "ORA-" not in f2, "Fase 2: keystore, clave maestra, auto-login local y USERS cifrado en línea",
   f2.strip().splitlines()[-1][:160] if f2.strip() else "")
ok(veredicto() == "TDE_ACTIVO", "tde-verificacion.sql → TDE_ACTIVO")
creado = sysdba("ALTER SESSION SET CONTAINER = FREEPDB1;\n"
                 "CREATE SMALLFILE TABLESPACE zz_sin_cifrar DATAFILE '/opt/oracle/oradata/zz_sin_cifrar.dbf' SIZE 20M;\n"
                 "ALTER USER SCORE_PJL QUOTA UNLIMITED ON zz_sin_cifrar;\n"
                 "CREATE TABLE SCORE_PJL.zz_fuera (n NUMBER) SEGMENT CREATION IMMEDIATE TABLESPACE zz_sin_cifrar;\n"
                 "SELECT 'TS|' || encrypted FROM dba_tablespaces WHERE tablespace_name = 'ZZ_SIN_CIFRAR';")
ok("ORA-" not in creado and "TS|NO" in creado, "Tablespace de prueba sin cifrar creado", creado.strip().replace("\n", " | ")[:160])
ok(veredicto() == "TDE_NO_ACTIVO", "Una tabla en un tablespace sin cifrar basta para TDE_NO_ACTIVO")
sysdba("ALTER SESSION SET CONTAINER = FREEPDB1;\nDROP TABLE SCORE_PJL.zz_fuera PURGE;\nDROP TABLESPACE zz_sin_cifrar INCLUDING CONTENTS AND DATAFILES;")
ok(marcador_en_disco(marca) is False, "Con TDE el marcador ya no aparece en el datafile (cifrado en reposo AES256)", datafile())
ok(filas_score() == socios, "SCORE_PJL sigue legible por SQL con el keystore abierto", f"tb_socio={socios}")

ok(reiniciar(), "Reinicio con TDE activo")
w = sysdba("SET HEADING OFF FEEDBACK OFF\nSELECT status || '|' || wallet_type FROM v$encryption_wallet WHERE con_id <= 1;")
ok("OPEN|LOCAL_AUTOLOGIN" in w.replace(" ", ""), "Tras reiniciar, el keystore auto-login local abre solo", w.strip()[:80])
ok(veredicto() == "TDE_ACTIVO" and filas_score() == socios, "Tras reiniciar: TDE activo y datos íntegros")

if not a.sin_reversion:
    rv = script("tde-reversion.sql")
    ok("CIFRADO|USERS|NO" in rv, "Reversión: USERS descifrado en línea", rv.strip().splitlines()[-1][:120] if rv.strip() else "")
    ok(veredicto() == "TDE_NO_ACTIVO" and filas_score() == socios, "Tras la reversión: TDE no activo y datos íntegros")
sysdba("ALTER SESSION SET CONTAINER = FREEPDB1;\nDROP TABLE SCORE_PJL.zz_prueba_tde PURGE;")

print(f"\nTDE (base desechable {C}): {'OK' if not fallas else f'{len(fallas)} falla(s)'} · no acredita TDE institucional")
sys.exit(1 if fallas else 0)
