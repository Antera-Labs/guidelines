"""Recalcula la huella de cada autorización de datos firmada, a partir de un CSV exportado de tb_consentimiento_lopdp.

  python -I scripts/verificar_consentimientos.py <archivo.csv>

Columnas: ID_CONSENTIMIENTO, CEDULA, VERSION_TEXTO, HUELLA_TEXTO, FIRMADO_EN, CANAL y FIRMA_HASH (separadas por coma o punto y coma).
FIRMA_HASH = SHA-256 en UTF-8 de «cédula|versión|huella del texto|firmado en|canal». Las firmas anteriores a ese formato no tienen
HUELLA_TEXTO ni FIRMADO_EN: se cuentan aparte porque no se pueden recalcular.
Sale con 0 si todas corresponden, 1 si alguna no y 2 si el archivo no sirve. Solo muestra los identificadores de las filas.
"""
import csv
import hashlib
import sys

PARTES = ("CEDULA", "VERSION_TEXTO", "HUELLA_TEXTO", "FIRMADO_EN", "CANAL")
COLUMNAS = ("ID_CONSENTIMIENTO", *PARTES, "FIRMA_HASH")


def huella(fila: dict) -> str:
    return hashlib.sha256("|".join(fila[c] for c in PARTES).encode("utf-8")).hexdigest()


def leer(ruta: str) -> list[dict]:
    with open(ruta, newline="", encoding="utf-8-sig") as archivo:
        cabecera = archivo.readline()
        archivo.seek(0)
        lector = csv.DictReader(archivo, delimiter=";" if cabecera.count(";") > cabecera.count(",") else ",")
        lector.fieldnames = [(c or "").strip().upper() for c in lector.fieldnames or []]
        faltan = [c for c in COLUMNAS if c not in lector.fieldnames]
        if faltan:
            raise ValueError(f"faltan columnas: {', '.join(faltan)}")
        filas = [{c: (f[c] or "").strip() for c in COLUMNAS} for f in lector]
    if not filas:
        raise ValueError("no tiene filas")
    return filas


def main(argumentos: list[str]) -> int:
    if len(argumentos) != 1:
        print("Uso: python -I scripts/verificar_consentimientos.py <archivo.csv>", file=sys.stderr)
        return 2
    try:
        filas = leer(argumentos[0])
    except (OSError, ValueError, csv.Error) as e:
        print(f"No se puede verificar el archivo: {e}", file=sys.stderr)
        return 2
    anteriores = [f for f in filas if not f["HUELLA_TEXTO"] and not f["FIRMADO_EN"]]
    nuevas = [f for f in filas if f["HUELLA_TEXTO"] or f["FIRMADO_EN"]]
    malas = [f["ID_CONSENTIMIENTO"] for f in nuevas if huella(f) != f["FIRMA_HASH"].lower()]
    print(f"{len(nuevas) - len(malas)} correctas, {len(malas)} no corresponden y {len(anteriores)} anteriores al formato recalculable.")
    if malas:
        print(f"No corresponden (ID_CONSENTIMIENTO): {', '.join(malas)}")
    return 1 if malas else 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main(sys.argv[1:]))
