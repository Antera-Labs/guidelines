"""Vector de variables del modelo de PD (versión vars-ml-v1).

Son variables que existen al originar el crédito y que la cartera histórica de la cooperativa también
registra. No incluye datos personales: ni nombres, ni cédulas, ni contactos, ni direcciones.
El entrenamiento y el servicio usan esta misma codificación.
"""
from __future__ import annotations

import math

VERSION = "vars-ml-v1"

SEGMENTOS = ("CONSUMO", "MICROCREDITO", "INMOBILIARIO", "PRODUCTIVO")
ESTADOS_CIVILES = ("SOLTERO", "CASADO", "DIVORCIADO", "VIUDO", "UNION_LIBRE")
GARANTIAS = ("NINGUNA", "A11", "A12", "A13", "A16", "A17")
DEPENDENCIAS = ("DEPENDIENTE", "INDEPENDIENTE")
PROVINCIAS = ("LOJA", "ZAMORA CHINCHIPE", "OTRA")

NUMERICAS = ("edad", "monto", "plazo_meses", "cuota", "cuota_sobre_monto")
CATEGORICAS = {
    "segmento": SEGMENTOS,
    "estado_civil": ESTADOS_CIVILES,
    "garantia": GARANTIAS,
    "dependencia": DEPENDENCIAS,
    "provincia": PROVINCIAS,
}
NOMBRES = list(NUMERICAS) + [f"{c}={v}" for c, vs in CATEGORICAS.items() for v in vs]

ETIQUETAS = {
    "edad": "Edad del socio",
    "monto": "Monto solicitado",
    "plazo_meses": "Plazo",
    "cuota": "Cuota mensual",
    "cuota_sobre_monto": "Cuota sobre monto",
    "segmento": "Segmento del crédito",
    "estado_civil": "Estado civil",
    "garantia": "Garantía",
    "dependencia": "Relación de dependencia",
    "provincia": "Provincia",
}

# Características personales que pueden faltar en una solicitud. Sin el dato no se supone ninguno: el modelo usa un valor
# neutro, el punto medio entre el mejor y el peor resultado que esa característica puede dar (ModeloPD.predecir).
CAMPO_ORIGEN = {"edad": "edad", "estadoCivil": "estado_civil", "provincia": "provincia"}
SIN_DATO = "Sin dato (valor neutro)"
OPCIONES = {"edad": tuple(float(e) for e in range(18, 76)), "estado_civil": ESTADOS_CIVILES, "provincia": PROVINCIAS}

_ALIAS = {
    "UNION LIBRE": "UNION_LIBRE",
    "UNIÓN LIBRE": "UNION_LIBRE",
    "MICROCRÉDITO": "MICROCREDITO",
    "SIN GARANTIA": "NINGUNA",
    "": "NINGUNA",
}


def _cat(campo: str, valor: object) -> str:
    texto = str(valor or "").strip().upper()
    texto = _ALIAS.get(texto, texto)
    permitidos = CATEGORICAS[campo]
    if texto in permitidos:
        return texto
    if campo == "provincia":
        return "OTRA"
    if campo == "garantia":
        return "NINGUNA"
    raise ValueError(f"{campo}: valor no admitido «{valor}» (admitidos: {', '.join(permitidos)})")


def normalizar(d: dict) -> dict:
    """Valida y completa una solicitud; acepta las claves camelCase que envía core-api."""
    clave = lambda *ks: next((d[k] for k in ks if k in d and d[k] is not None), None)
    edad = float(clave("edad"))
    monto = float(clave("monto"))
    plazo = float(clave("plazo_meses", "plazoMeses"))
    cuota = float(clave("cuota") or 0)
    if not (0 < monto and 0 < plazo and 0 <= edad < 120):
        raise ValueError("edad, monto y plazo deben ser positivos")
    if cuota <= 0:  # cuota francesa referencial al 15 % anual si no llega
        i = 0.15 / 12
        cuota = monto * i / (1 - (1 + i) ** -plazo)
    return {
        "edad": edad,
        "monto": monto,
        "plazo_meses": plazo,
        "cuota": cuota,
        "cuota_sobre_monto": cuota / monto,
        "segmento": _cat("segmento", clave("segmento")),
        "estado_civil": _cat("estado_civil", clave("estado_civil", "estadoCivil")),
        "garantia": _cat("garantia", clave("garantia")),
        "dependencia": _cat("dependencia", clave("dependencia")),
        "provincia": _cat("provincia", clave("provincia")),
    }


def ausentes(d: dict) -> list[str]:
    """Características personales que la solicitud no trae (None o texto vacío)."""
    vacio = lambda k: d.get(k) is None or not str(d[k]).strip()
    return [campo for origen, campo in CAMPO_ORIGEN.items() if vacio(origen) and vacio(campo)]


def vector(n: dict) -> list[float]:
    """Codifica una solicitud normalizada en el orden de NOMBRES (numéricas + one-hot)."""
    fila = [float(n[c]) for c in NUMERICAS]
    for campo, valores in CATEGORICAS.items():
        fila += [1.0 if n[campo] == v else 0.0 for v in valores]
    assert len(fila) == len(NOMBRES)
    return fila


def variable_de(nombre: str) -> str:
    """Nombre de la variable original de una columna codificada («garantia=A11» → «garantia»)."""
    return nombre.split("=", 1)[0]


def score_desde_pd(pd: float) -> int:
    """Misma escala que core-api: 500 = odds 1:1; +72,13 puntos duplican las odds."""
    pd = min(max(pd, 0.0005), 0.9995)
    return int(max(0, min(1000, round(500 + 72.13475 * math.log((1 - pd) / pd)))))
