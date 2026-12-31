#!/usr/bin/env python3
"""
Generador de datos de prueba SINTÉTICOS para PJL Crédito.

Produce, a partir de una sola semilla, datos coherentes entre sí:
  - database/05_datos_prueba.sql        (base Oracle: transacciones)
  - core-api/src/main/resources/simulador/core-bancario.json   (core de la cooperativa)
  - core-api/src/main/resources/simulador/externos.json        (buró, SB/SEPS, Registro Civil)
  - core-api/src/main/resources/simulador/nube/*.json          (nube privada: información)

Las personas, cédulas, cuentas y montos son ficticios. El tarifario se toma de 02_catalogos.sql.
Uso:  python3 -I scripts/generar_datos_prueba.py
"""
import hashlib
import json
import math
import random
import re
from datetime import date, timedelta
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1]
SQL_CATALOGOS = RAIZ / "database/02_catalogos.sql"
SALIDA_SQL = RAIZ / "database/05_datos_prueba.sql"
SIM = RAIZ / "core-api/src/main/resources/simulador"

R = random.Random(20261115)
HOY = date.today()
CLAVE_DEMO = "Pjl.2026"

# ---------------------------------------------------------------- catálogos
NOMBRES_F = ["Rosa Elvira", "Carmen Lucía", "Ana Belén", "Gloria Esperanza", "Luz Marina", "Diana Carolina",
             "Mónica Alexandra", "Sandra Patricia", "Jenny Maribel", "Lorena Isabel", "Martha Cecilia",
             "Verónica del Cisne", "Rocío Elizabeth", "Nancy Beatriz", "Paola Andrea", "Silvia Noemí",
             "Blanca Azucena", "Johanna Katherine", "Teresa de Jesús", "Mercedes Rosario", "Cristina Alejandra",
             "Fanny Lucrecia", "Glenda Maritza", "Rosario del Pilar"]
NOMBRES_M = ["Luis Alberto", "Jorge Iván", "Segundo Manuel", "Patricio Javier", "José Vicente", "Carlos Eduardo",
             "Byron Fabricio", "Manuel Agustín", "Wilson Ramiro", "Ángel Polibio", "Franklin Geovanny",
             "Diego Armando", "Édgar Rolando", "Milton Rodrigo", "Hernán Gonzalo", "Klever Ricardo", "Marco Vinicio",
             "Fausto Leonardo", "Juan Pablo", "Galo Bolívar", "Washington Darío", "Darwin Patricio", "Rómulo Efraín"]
APELLIDOS = ["Jiménez", "Ochoa", "Cueva", "Torres", "Armijos", "Sarango", "Castillo", "Ordóñez", "Vega", "Quizhpe",
             "Riofrío", "Loaiza", "Valdivieso", "Eguiguren", "Bravo", "Paladines", "Guarnizo", "Chamba", "Ojeda",
             "Aguirre", "Montesinos", "Vivanco", "Granda", "Sánchez", "Zhunaula", "Correa", "Ludeña", "Ramón",
             "Soto", "Merino", "Abad", "Tinoco", "Cuenca", "Iñiguez", "Puglla", "Medina"]

UBICACIONES = [  # (provincia, cantón, parroquia, barrio, agencia, calles, lat, lng)
    ("Loja", "Loja", "El Sagrario", "Centro", "Loja Centro", ["Bolívar", "Sucre", "10 de Agosto", "Azuay"], -3.9960, -79.2040),
    ("Loja", "Loja", "San Sebastián", "La Tebaida", "Loja Centro", ["Av. Manuel Agustín Aguirre", "Lourdes", "Mercadillo"], -4.0080, -79.2010),
    ("Loja", "Loja", "Sucre", "Las Pitas", "Loja Norte", ["Av. Cuxibamba", "Guaranda", "Tena"], -3.9790, -79.2060),
    ("Loja", "Loja", "El Valle", "Motupe", "Loja Norte", ["Av. 8 de Diciembre", "Juan José Flores"], -3.9590, -79.2120),
    ("Loja", "Loja", "San Sebastián", "La Argelia", "Loja Centro", ["Av. Pío Jaramillo Alvarado", "Reinaldo Espinosa"], -4.0310, -79.2010),
    ("Loja", "Catamayo", "Catamayo", "San José", "Catamayo", ["Av. Isidro Ayora", "Catamayo"], -3.9860, -79.3560),
    ("Loja", "Calvas", "Cariamanga", "Central", "Cariamanga", ["Bolívar", "Loja", "Eloy Alfaro"], -4.3290, -79.5540),
    ("Zamora Chinchipe", "Zamora", "Zamora", "Central", "Zamora", ["Diego de Vaca", "Sevilla de Oro"], -4.0670, -78.9560),
]
AGENCIAS = [
    {"codigo": "LOJ-C", "nombre": "Loja Centro", "canton": "Loja", "direccion": "Calle Bolívar y 10 de Agosto (dato de prueba)", "horario": "Lunes a viernes 08:00–17:00 · sábados 09:00–13:00", "lat": -3.9965, "lng": -79.2039},
    {"codigo": "LOJ-N", "nombre": "Loja Norte", "canton": "Loja", "direccion": "Av. Cuxibamba y Guaranda (dato de prueba)", "horario": "Lunes a viernes 08:30–17:00", "lat": -3.9781, "lng": -79.2052},
    {"codigo": "CAT", "nombre": "Catamayo", "canton": "Catamayo", "direccion": "Av. Isidro Ayora (dato de prueba)", "horario": "Lunes a viernes 08:30–16:30", "lat": -3.9858, "lng": -79.3567},
    {"codigo": "CAR", "nombre": "Cariamanga", "canton": "Calvas", "direccion": "Calle Bolívar (dato de prueba)", "horario": "Lunes a viernes 08:30–16:30", "lat": -4.3288, "lng": -79.5545},
    {"codigo": "ZAM", "nombre": "Zamora", "canton": "Zamora", "direccion": "Calle Diego de Vaca (dato de prueba)", "horario": "Lunes a viernes 08:30–16:30", "lat": -4.0672, "lng": -78.9563},
]

# Arquetipos de actividad económica del socio
ARQUETIPOS = [
    # condición, empresa/negocio, actividad, sector, ingreso mensual (min,max), productos, destino
    ("COMERCIANTE", "Tienda de abarrotes", "Venta de víveres al por menor", "COMERCIO", (1100, 2600), "Arroz, azúcar, aceite", "Compra de mercadería para la tienda"),
    ("COMERCIANTE", "Puesto en el mercado", "Venta de legumbres y frutas", "COMERCIO", (700, 1500), "Legumbres, frutas, granos", "Capital de trabajo para el puesto"),
    ("NEGOCIO_PROPIO", "Taller mecánico", "Mantenimiento automotriz", "SERVICIO", (1200, 2900), "Reparación, cambio de aceite, frenos", "Compra de herramientas y elevador"),
    ("NEGOCIO_PROPIO", "Panadería", "Elaboración y venta de pan", "PRODUCCION", (1300, 3200), "Pan, pasteles, bizcochuelos", "Horno industrial nuevo"),
    ("NEGOCIO_PROPIO", "Finca cafetalera", "Cultivo y venta de café", "AGRICULTURA", (650, 1900), "Café en grano, café tostado", "Insumos para la cosecha"),
    ("NEGOCIO_PROPIO", "Taller de costura", "Confección de prendas", "PRODUCCION", (650, 1400), "Uniformes escolares, ropa a medida", "Máquinas de coser industriales"),
    ("NEGOCIO_PROPIO", "Ganadería", "Crianza de ganado y venta de leche", "AGRICULTURA", (900, 2300), "Leche, quesillo, ganado en pie", "Compra de ganado lechero"),
    ("COMERCIANTE", "Ferretería", "Venta de materiales de construcción", "COMERCIO", (1600, 4200), "Cemento, varilla, pintura", "Ampliación del inventario"),
    ("NEGOCIO_PROPIO", "Restaurante", "Comida típica", "SERVICIO", (1100, 2900), "Almuerzos, cecina, tamales", "Remodelación del local"),
    ("COMERCIANTE", "Bazar y papelería", "Venta de útiles escolares", "COMERCIO", (800, 1900), "Útiles, copias, regalos", "Mercadería para temporada escolar"),
    ("EMPLEADO_PUBLICO", "Unidad educativa fiscal", "Docencia", "SERVICIO", (1050, 1650), None, "Arreglos en la vivienda"),
    ("EMPLEADO_PUBLICO", "Hospital general", "Enfermería", "SERVICIO", (1150, 1750), None, "Compra de electrodomésticos"),
    ("EMPLEADO_PRIVADO", "Distribuidora de consumo masivo", "Ventas", "COMERCIO", (650, 1150), None, "Gastos de estudios"),
    ("NEGOCIO_PROPIO", "Taxi de cooperativa", "Transporte de pasajeros", "SERVICIO", (950, 1850), "Carreras urbanas", "Repuestos y llantas del vehículo"),
    ("JUBILADO", "IESS", "Jubilación", "OTROS", (520, 950), None, "Gastos de salud"),
    ("HONORARIOS", "Estudio contable", "Servicios contables", "SERVICIO", (950, 2100), "Declaraciones, contabilidad", "Equipos de cómputo"),
]
PROFESIONES = {"EMPLEADO_PUBLICO": "Licenciatura", "HONORARIOS": "Contador público", "JUBILADO": "Bachiller"}

ETAPA_DE = {"1.1": 1, "1.2": 1, "1.3": 1, "2.1": 2, "2.2": 2, "2.3": 2, "3.1": 3, "3.2": 3, "3.3": 3, "3.4": 3,
            "4.1": 4, "4.2": 4, "4.3": 4, "5.1": 5, "5.2": 5, "5.3": 5, "6.1": 6, "6.2": 6, "6.3": 6}
ORDEN = list(ETAPA_DE.keys())

STAFF = [  # id, usuario, nombre, rol, agencia
    (1, "admin", "Administración del sistema", "ADMIN", "Matriz"),
    (2, "dmaldonado", "Diana Maldonado", "ASESOR", "Loja Centro"),
    (3, "jtandazo", "Jorge Tandazo", "ASESOR", "Catamayo"),
    (4, "pespinosa", "Paola Espinosa", "ANALISTA", "Matriz"),
    (5, "mvaldivieso", "Marco Valdivieso", "RIESGO", "Matriz"),
    (6, "ccarrion", "Cecilia Carrión", "COMITE", "Matriz"),
    (7, "lburneo", "Luis Burneo", "OPERACIONES", "Matriz"),
    (8, "rceli", "Rocío Celi", "CARTERA", "Matriz"),
    (9, "ajaramillo", "Andrés Jaramillo", "COBRANZA", "Matriz"),
]
# Roles añadidos por el SAD v2.1.0 (CU-05 legalización; CU-1.2 derivación PLA/FT). Usan su propio generador
# aleatorio para no alterar la secuencia del resto de los datos.
STAFF_SAD_V210 = [
    (10, "mcuenca", "Mónica Cuenca", "JEFE_AGENCIA", "Loja Centro"),
    (11, "gcorrea", "Gabriel Correa", "CUMPLIMIENTO", "Matriz"),
]
R_V210 = random.Random(20261214)


# ---------------------------------------------------------------- utilidades
def q(v):
    """Literal SQL."""
    if v is None:
        return "NULL"
    if isinstance(v, bool):
        return "'S'" if v else "'N'"
    if isinstance(v, (int,)):
        return str(v)
    if isinstance(v, float):
        return f"{v:.6f}".rstrip("0").rstrip(".") if not v.is_integer() else str(int(v))
    return "'" + str(v).replace("'", "''") + "'"


def hace(dias):
    """Timestamp relativo a hoy (días hacia atrás, admite fracciones)."""
    return f"LOCALTIMESTAMP - NUMTODSINTERVAL({dias:.4f}, 'DAY')"


def fecha(dias):
    return f"TRUNC(SYSDATE) - {int(dias)}"


def insert(tabla, fila):
    cols = ", ".join(fila.keys())
    vals = ", ".join(v if isinstance(v, Raw) else q(v) for v in fila.values())
    return f"INSERT INTO {tabla} ({cols}) VALUES ({vals});"


class Raw(str):
    """Expresión SQL sin comillas."""


def cuota_francesa(monto, tasa, plazo):
    i = tasa / 100 / 12
    return round(monto * i / (1 - (1 + i) ** -plazo), 2)


def valor_presente(cuota, tasa, plazo):
    i = tasa / 100 / 12
    return cuota * (1 - (1 + i) ** -plazo) / i


usadas = set()


def cedula(prov):
    while True:
        d = [prov // 10, prov % 10, R.randint(0, 5)] + [R.randint(0, 9) for _ in range(6)]
        s = 0
        for i, x in enumerate(d):
            y = x * 2 if i % 2 == 0 else x
            s += y - 9 if y > 9 else y
        c = "".join(map(str, d)) + str((10 - s % 10) % 10)
        if c not in usadas:
            usadas.add(c)
            return c


def clave_hash(clave, rng=None):
    sal = (rng or R).randbytes(16)
    dk = hashlib.pbkdf2_hmac("sha256", clave.encode(), sal, 310000, 32)
    return "{pbkdf2@SpringSecurity_v5_8}" + (sal + dk).hex()


def sin_tildes(s):
    t = str.maketrans("áéíóúñÁÉÍÓÚÑü", "aeiounAEIOUNu")
    return s.translate(t)


def leer_productos():
    productos = {}
    for m in re.finditer(r"VALUES \((.*)\);", SQL_CATALOGOS.read_text(encoding="utf-8")):
        partes, buf, dentro = [], "", False
        for ch in m.group(1):
            if ch == "'":
                dentro = not dentro
                buf += ch
            elif ch == "," and not dentro:
                partes.append(buf.strip())
                buf = ""
            else:
                buf += ch
        partes.append(buf.strip())
        if len(partes) != 17:
            continue  # etapas / subetapas

        def val(x):
            if x == "NULL":
                return None
            if x.startswith("'"):
                return x[1:-1].replace("''", "'")
            return float(x)

        p = [val(x) for x in partes]
        productos[int(p[0])] = {
            "id": int(p[0]), "codigo": p[1], "segmento": p[2], "subsegmento": p[3], "nombre": p[4],
            "rangoVentas": p[5], "montoMinimo": p[6], "montoMaximo": p[7], "plazoMaximoMeses": int(p[8]),
            "tasaSinAhorro": p[9], "tasaConAhorro": p[10], "porcentajeAhorro": p[11], "tasaAhorro": p[12],
            "porcentajeAportacion": p[13], "tasaConAportacion": p[14], "requiereAhorro": p[15] == "S",
            "descripcion": p[16], "tasaReferencial": p[9] if p[9] is not None else p[10],
        }
    return productos


# ---------------------------------------------------------------- motor (espejo de MotorScoring.groovy, KISS GLM v15)
# Los datos sembrados se evalúan con el GLM v15 institucional (sin el servicio scoring-ml).
CORTES = [("A", 720), ("B", 650), ("C", 580), ("D", 500), ("E", 0)]
UMBRAL_AUTOMATICO = 20000
APETITO, FONDEO, GASTO_OP, MARGEN, CANASTA, PLAZO_TOPE = 0.04, 0.065, 0.038, 0.015, 558.5, 72
TEA_MAX = {"CONSUMO": 0.1677, "MINORISTA": 0.255, "SIMPLE": 0.225, "AMPLIADA": 0.205}
BETA = {
    "intercepto": (-2.821, -2.745), "ingresosMiles": (-0.045, -0.052), "deudaMiles": (0.0042, 0.0038),
    "plazo": (0.0058, 0.0072), "edad": (-0.0074, -0.0065), "antiguedad": (-0.032, -0.048),
    "soltero": (0.1016, 0.085), "divorciadoViudo": (-0.0443, -0.031),
    "perfil1": (0.0, 0.045), "perfil2": (0.095, 0.11), "perfil3": (0.1376, 0.0), "perfil4": (-0.065, -0.085), "perfil5": (0.042, 0.025),
    "A11": (-0.15, -0.185), "A12": (-0.293, -0.34), "A13": (-0.7645, -0.82), "A16": (-0.85, -0.88), "A17": (-1.2869, -1.35),
    "opsCanceladas": (-0.085, -0.11), "dual": (-0.05, -0.075),
}
LGD = {"NINGUNA": 0.55, "A11": 0.45, "A12": 0.35, "A13": 0.20, "A16": 0.20, "A17": 0.10}
PRELACION = ["NINGUNA", "A11", "A12", "A13", "A16", "A17"]
FACTOR_INEC = [0.4, 0.65, 0.85, 1.0, 1.15, 1.3]
PERFILES = {1: "Dependiente formal", 2: "Dependiente informal", 3: "Independiente / microempresario",
            4: "Mixto: formal + microempresa", 5: "Mixto: informal + microempresa"}
NOMBRE_GARANTIA = {"NINGUNA": "Sin garantía (sobre firmas)", "A11": "Garante personal (A11)", "A12": "Prendaria (A12)",
                   "A13": "Hipotecaria (A13)", "A16": "Fondo de garantía (A16)", "A17": "Póliza o depósito (A17)"}


def tna_desde_tea(tea):
    return 12 * ((1 + tea) ** (1 / 12) - 1)


def techo_tna(segmento, subsegmento):
    if segmento != "MICROCREDITO":
        return tna_desde_tea(TEA_MAX["CONSUMO"])
    s = (subsegmento or "").lower()
    return tna_desde_tea(TEA_MAX["AMPLIADA"] if "ampliada" in s else TEA_MAX["SIMPLE"] if "simple" in s else TEA_MAX["MINORISTA"])


def pd_desde_score_buro(score):
    return 1 / (1 + math.exp(-(5.907 - 0.010455 * score)))


def score_desde_pd(pd):
    q = min(max(pd, 0.0005), 0.9995)
    return int(max(0, min(1000, round(500 + 72.13475 * math.log((1 - q) / q)))))


def perfil_laboral(condicion, afiliacion):
    if condicion in ("NEGOCIO_PROPIO", "COMERCIANTE", "HONORARIOS"):
        return 3
    if condicion == "JUBILADO" or (condicion in ("EMPLEADO_PUBLICO", "EMPLEADO_PRIVADO") and afiliacion not in (None, "NINGUNO")):
        return 1
    return 2


def con_deposito_a_plazo(prod):
    return "plazo fijo" in f"{prod['rangoVentas'] or ''} {prod['descripcion'] or ''}".lower()


def garantia_propuesta(monto, prod, depositos, ahorro, inmueble, vehiculo):
    if con_deposito_a_plazo(prod):
        return "A17", depositos
    if prod["requiereAhorro"]:
        return "A17", ahorro
    if monto > UMBRAL_AUTOMATICO and inmueble > 0:
        return "A13", inmueble
    if monto > UMBRAL_AUTOMATICO and vehiculo > 0:
        return "A12", vehiculo
    if monto > 3000:
        return "A11", 0.0
    return "NINGUNA", 0.0


def truncar_centenas(v):
    return math.floor(v / 100) * 100


def plazo_necesario(monto, cuota, tasa):
    i = tasa / 1200
    if cuota <= 0 or cuota <= monto * i:
        return None
    return math.ceil(-math.log(1 - monto * i / cuota) / math.log(1 + i))


def evaluar(c):
    s = 1 if c["segmento"] == "MICROCREDITO" else 0
    b = lambda k: BETA[k][s]
    consumo = s == 0
    gar = c["garantia"]
    back = gar == "A17" and c["valor_garantia"] > 0 and c["monto"] <= c["valor_garantia"] * 0.9
    cuota = cuota_francesa(c["monto"], c["tasa"], c["plazo"])
    piso = round(CANASTA * FACTOR_INEC[max(1, min(6, c["cargas"] + 1)) - 1], 2)
    gasto = max(c["egresos"], piso)
    liquido = c["ingresos"] - gasto - c["cuota_sfn"]
    factor = 0.6 if consumo else 0.5
    cuota_max = max(0.0, round(liquido * factor, 2))
    rci = cuota / liquido if liquido > 0 else 99.0
    activo = c["activos"] + (c["monto"] if not consumo else 0.0)
    pasivo = c["pasivos"] + c["monto"]
    endeud = pasivo / activo if activo > 0 else 99.0
    cap_ok = liquido > 0 and cuota <= cuota_max
    filtros = {
        "edad": 18 <= c["edad"] and c["edad"] + c["plazo"] / 12 <= 75,
        "capacidad": cap_ok,
        "mora": c["deuda_vencida"] == 0,
        "sobreendeudamiento": endeud <= 0.70,
        "listas": c["listas_ok"],
    }
    antig = c["tiempo_trabajo"] / 12
    dual = c["ing_formal"] > 0 and c["ing_negocio"] > 0
    aportes = [
        ("Ingresos netos del hogar", f"${c['ingresos']:,.2f}", b("ingresosMiles") * c["ingresos"] / 1000),
        ("Deuda actual", f"${c['pasivos']:,.2f}", b("deudaMiles") * c["pasivos"] / 1000),
        ("Plazo", f"{c['plazo']} meses", b("plazo") * c["plazo"]),
        ("Edad", f"{c['edad']} años", b("edad") * c["edad"]),
        ("Antigüedad en la actividad", f"{antig:.1f} años", b("antiguedad") * antig),
        ("Estado civil", c["civil"], b("soltero") if c["civil"] == "SOLTERO" else b("divorciadoViudo") if c["civil"] in ("DIVORCIADO", "VIUDO") else 0.0),
        ("Perfil laboral", PERFILES[c["perfil"]], b(f"perfil{c['perfil']}")),
        ("Garantía", NOMBRE_GARANTIA[gar], 0.0 if gar == "NINGUNA" else b(gar)),
        ("Créditos cancelados en la cooperativa", str(c["ops"]), b("opsCanceladas") * min(c["ops"], 5)),
        ("Ingresos diversificados", "Sí" if dual else "No", b("dual") if dual else 0.0),
    ]
    z = b("intercepto") + sum(a[2] for a in aportes)
    pd_glm = 1 / (1 + math.exp(-z))
    pd_buro = pd_desde_score_buro(c["score_buro"])
    pd = 0.6 * pd_glm + 0.4 * pd_buro
    corte_ap = APETITO * (1.625 if consumo else 1.95)
    estad = "BACK_TO_BACK" if back else "DENTRO_DE_APETITO" if pd <= corte_ap else "CONDICIONADO" if pd <= corte_ap + 0.02 else "EXCEDE_APETITO"
    cobertura = c["valor_garantia"] / c["monto"]
    c5 = {
        "caracter": max(0.0, min(100.0, (1 - min(pd_buro / 0.2, 1)) * 80 + min(c["ops"], 5) * 4)),
        "capacidad": 0.0 if not cap_ok else min(100.0, max(60.0, (1 - (max(0.0, rci - 0.3) / max(0.01, factor - 0.3)) * 0.4) * 100)),
        "capital": 0.0 if endeud > 0.7 else max(0.0, min(100.0, (1 - (endeud / 0.7) * 0.45) * 100)),
        "colateral": 100.0 if back else min(100.0, min(cobertura / 1.25, 1) * 70 + PRELACION.index(gar) * 6),
        "condiciones": min(100.0, min(antig / 5, 1) * 70 + (30 if c["perfil"] in (1, 4) else 20 if c["perfil"] == 3 else 10)),
    }
    pesos = {"caracter": 0.25, "capacidad": 0.30, "capital": 0.20, "colateral": 0.15, "condiciones": 0.10}
    indice = sum(pesos[k] * c5[k] for k in pesos)
    lgd = 0.0 if back else LGD[gar]
    el = pd * lgd
    tna_opt = FONDEO + GASTO_OP + el + MARGEN
    techo = techo_tna(c["segmento"], c["subsegmento"])
    tarifa = c["tasa"] / 100
    aplicable = max(tarifa, min(tna_opt, techo))
    cubre = aplicable + 0.000005 >= tna_opt
    ajustada = aplicable > tarifa + 0.000005
    i5 = f"5 C's de {indice:.1f} puntos"

    def aprobar(ver, mot):
        if c["monto"] > UMBRAL_AUTOMATICO:
            return "SUJETO_VERIFICACION", ver, mot + " El monto supera $20,000.00: lo resuelve el comité."
        return "APROBADO", ver, mot

    politica = [k for k in ("edad", "mora", "listas") if not filtros[k]]
    dentro, cinco = estad == "DENTRO_DE_APETITO", indice >= 65
    if politica:
        dictamen, ver, motivo = "RECHAZADO", "NEGADO POR POLÍTICA", "No supera los filtros de política: " + ", ".join(politica) + "."
    elif back:
        dictamen, ver, motivo = aprobar("APROBACIÓN AUTÓNOMA / BACK-TO-BACK PÓLIZA", "Garantía autoliquidable: el monto no supera el 90 % de la póliza o depósito.")
    elif not filtros["capacidad"] or not filtros["sobreendeudamiento"]:
        r = []
        if not filtros["capacidad"]:
            r.append("la cuota supera la máxima permisible del ingreso líquido")
        if not filtros["sobreendeudamiento"]:
            r.append("el endeudamiento proyectado supera el 70 %")
        dictamen, ver, motivo = "RECHAZADO", "NEGADO POR POLÍTICA FINANCIERA / CAPACIDAD", "Negado por política financiera: " + " y ".join(r) + "."
    elif dentro and cinco and cubre:
        dictamen, ver, motivo = aprobar("APROBACIÓN AUTÓNOMA / FÁBRICA DE CRÉDITO",
                                        f"PD maestra dentro del apetito de riesgo y {i5}{'; la tasa se ajusta a la TNA óptima por riesgo' if ajustada else ''}.")
    elif dentro and cinco:
        dictamen, ver, motivo = "SUJETO_VERIFICACION", "APROBACIÓN CONDICIONADA A AJUSTE DE TASA (GERENCIA)", f"Dentro del apetito y {i5}, pero la TNA óptima supera el techo legal: reforzar la garantía."
    elif cinco and cubre:
        dictamen, ver, motivo = "SUJETO_VERIFICACION", "VIABLE POR COMPENSACIÓN DE PRICING Y CAPACIDAD (GERENCIA / COMITÉ)", f"La PD maestra excede el apetito, pero el pricing la compensa y {i5}: decide el comité."
    elif cubre:
        dictamen, ver, motivo = "SUJETO_VERIFICACION", "COMITÉ DE CRÉDITO: RIESGO COMPENSADO POR PRICING (REFORZAR GARANTÍA / 5 C's)", f"{i5} bajo el mínimo de 65: el comité debe reforzar la garantía."
    else:
        dictamen, ver, motivo = "RECHAZADO", "RECHAZADO: RIESGO EXCEDE APETITO SIN COMPENSACIÓN DE PRICING", "La PD maestra excede el apetito de riesgo y la TNA óptima supera el techo legal de la tasa."
    monto_max = truncar_centenas(valor_presente(cuota_max, aplicable * 100, c["plazo"])) if cuota_max > 0 else 0.0
    monto_tope = truncar_centenas(valor_presente(cuota_max, aplicable * 100, PLAZO_TOPE)) if cuota_max > 0 else 0.0
    plazo_min = plazo_necesario(c["monto"], cuota_max, aplicable * 100)
    if not cap_ok and cuota_max > 0 and not back:
        motivo += f" Alternativa: hasta ${monto_max:,.2f} a {c['plazo']} meses" + (f", o el monto pedido a {plazo_min} meses." if plazo_min and plazo_min <= PLAZO_TOPE else ".")
    score = score_desde_pd(pd)
    cat, corte = next((k, v) for k, v in CORTES if score >= v)
    factores = sorted([{"factor": f, "valor": v, "aporte": round(a, 3), "efecto": "eleva el riesgo" if a > 0 else "reduce el riesgo"} for f, v, a in aportes],
                      key=lambda x: -abs(x["aporte"]))
    r5 = lambda x: round(x, 5)
    detalle = {
        "metodologia": "KISS GLM v15.0 · pricing RAROC en TNA", "veredicto": ver,
        "capacidad": {"ingresos": round(c["ingresos"], 2), "gastoFamiliarDeclarado": round(c["egresos"], 2), "pisoInec": piso,
                      "gastoFamiliarEfectivo": round(gasto, 2), "cuotasVigentes": round(c["cuota_sfn"], 2), "ingresoLiquido": round(liquido, 2),
                      "factorCuota": factor, "cuotaMaxima": round(cuota_max, 2), "cuota": cuota, "cuotaSobreIngresoLiquido": round(min(rci, 99), 4)},
        "solvencia": {"activoProyectado": round(activo, 2), "pasivoProyectado": round(pasivo, 2), "endeudamientoProyectado": round(min(endeud, 99), 4), "limite": 0.7},
        "riesgo": {"fuentePdInterna": "GLM", "pdInterna": r5(pd_glm), "pdModeloMl": None, "modeloMl": None, "pdGlm": r5(pd_glm),
                   "pdBuro": r5(pd_buro), "pdMaestra": r5(pd), "corteApetito": r5(corte_ap), "dictamenEstadistico": estad},
        "cincoC": {**{k: {"puntos": round(v, 1), "peso": pesos[k]} for k, v in c5.items()}, "indice": round(indice, 2), "minimo": 65.0,
                   "perfil": "A (solvente)" if indice >= 75 else "B (viable)" if indice >= 65 else "C (débil)"},
        "pricing": {"garantia": gar, "lgd": lgd, "perdidaEsperada": r5(el), "costoFondeo": FONDEO, "gastoOperativo": GASTO_OP, "margenRaroc": MARGEN,
                    "tnaOptima": r5(tna_opt), "tarifa": r5(tarifa), "techoLegal": r5(techo), "tasaAplicable": r5(aplicable), "cubreTnaOptima": cubre,
                    "tarifaSuperaTecho": tarifa > techo + 0.00005, "margenNeto": r5(aplicable - FONDEO - GASTO_OP - el)},
        "oferta": {"montoMaximoAlPlazo": float(monto_max), "plazoMinimoViable": plazo_min, "montoMaximoAlPlazoTope": float(monto_tope), "plazoTope": PLAZO_TOPE},
    }
    return {"cuota": cuota, "rci": rci, "endeud": endeud, "flujo": liquido - cuota, "gasto": gasto, "filtros": filtros, "supera": all(filtros.values()),
            "pd": pd, "score": score, "cat": cat, "corte": corte, "dictamen": dictamen, "motivo": motivo, "veredicto": ver,
            "instancia": "MATRIZ_AUTOMATICA", "factores": factores, "detalle": detalle}


def condiciones(c, ev, prod, bienes):
    pr, cap = ev["detalle"]["pricing"], ev["detalle"]["capacidad"]
    tasa = math.ceil(max(c["tasa"], pr["tasaAplicable"] * 100) * 100 - 1e-9) / 100
    monto = c["monto"]
    if ev["detalle"]["riesgo"]["dictamenEstadistico"] != "BACK_TO_BACK" and cuota_francesa(monto, tasa, c["plazo"]) > cap["cuotaMaxima"]:
        monto = max(prod["montoMinimo"], truncar_centenas(valor_presente(cap["cuotaMaxima"], tasa, c["plazo"])))
    cuota = cuota_francesa(monto, tasa, c["plazo"])
    tipos = {b["tipo"] for b in bienes}
    if prod["requiereAhorro"]:
        gar, det, encaje = "AHORRO_ENCAJE", "Encaje del 10 % en la cuenta de ahorros", 10.0
    elif c["garantia"] == "A17":
        gar, det, encaje = "AHORRO_ENCAJE", "Pignoración del depósito a plazo fijo (hasta el 90 % de su valor)", 0.0
    elif c["garantia"] == "A13" or (monto > UMBRAL_AUTOMATICO and tipos & {"CASA", "LOTE", "DEPARTAMENTO", "LOCAL"}):
        gar, det, encaje = "HIPOTECARIA", "Hipoteca abierta sobre el inmueble declarado", 0.0
    elif c["garantia"] == "A12" or (monto > UMBRAL_AUTOMATICO and "VEHICULO" in tipos):
        gar, det, encaje = "PRENDARIA", "Prenda sobre el vehículo declarado", 0.0
    elif monto <= 3000:
        gar, det, encaje = "SOBRE_FIRMAS", "Firma del deudor y cónyuge", 0.0
    elif monto <= UMBRAL_AUTOMATICO:
        gar, det, encaje = "GARANTE_PERSONAL", "Un garante personal con ingresos demostrables", 0.0
    else:
        gar, det, encaje = "GARANTE_PERSONAL", "Dos garantes personales", 0.0
    tea = round(((1 + tasa / 1200) ** 12 - 1) * 100, 2)
    return {"monto": float(monto), "plazo": c["plazo"], "tasa": tasa, "tea": tea, "cuota": cuota,
            "garantia": gar, "detalle": det, "encaje": encaje}


# ---------------------------------------------------------------- generación
def main():
    productos = leer_productos()
    micro = {"MIN": [1, 3, 5, 6], "SIM": [7, 8, 10, 11, 12], "AMP": [13, 15, 16, 17, 18]}
    consumo = [19, 20, 23, 24]
    sql = []
    w = sql.append
    w("-- =====================================================================")
    w("--  05_datos_prueba.sql — DATOS SINTÉTICOS generados por")
    w("--  scripts/generar_datos_prueba.py (no editar a mano)")
    w(f"--  Clave de todas las cuentas demo: {CLAVE_DEMO}")
    w("-- =====================================================================")
    w("SET DEFINE OFF")

    # ---- personal
    for sid, usuario, nombre, rol, agencia in STAFF:
        w(insert("tb_usuario", {"id_usuario": sid, "usuario": usuario, "nombre_completo": nombre, "rol": rol,
                                "agencia": agencia, "correo": f"{usuario}@pjl-credito.test", "clave_hash": clave_hash(CLAVE_DEMO)}))
    for sid, usuario, nombre, rol, agencia in STAFF_SAD_V210:
        w(insert("tb_usuario", {"id_usuario": sid, "usuario": usuario, "nombre_completo": nombre, "rol": rol,
                                "agencia": agencia, "correo": f"{usuario}@pjl-credito.test", "clave_hash": clave_hash(CLAVE_DEMO, R_V210)}))

    # ---- socios
    socios = []
    for i in range(1, 61):
        if i == 1:
            sexo, nombres, ap1, ap2, arq = "F", "María Fernanda", "Jiménez", "Ochoa", ARQUETIPOS[0]
            ubic, edad = UBICACIONES[0], 41
        else:
            sexo = R.choice("FM")
            nombres = R.choice(NOMBRES_F if sexo == "F" else NOMBRES_M)
            ap1, ap2 = R.sample(APELLIDOS, 2)
            arq = R.choice(ARQUETIPOS)
            ubic = R.choice(UBICACIONES)
            edad = R.randint(45, 72) if arq[0] == "JUBILADO" else R.randint(23, 62)
        prov = 19 if ubic[0] == "Zamora Chinchipe" else 11
        ced = cedula(prov)
        civil = "CASADO" if i == 1 else R.choices(["CASADO", "SOLTERO", "UNION_LIBRE", "DIVORCIADO", "VIUDO"], [45, 25, 15, 10, 5])[0]
        antig = 64 if i == 1 else R.randint(4, 180)
        user = (sin_tildes(nombres.split()[0][0] + nombres.split()[1][0] if len(nombres.split()) > 1 else nombres[0]) + sin_tildes(ap1)).lower()
        s = {
            "id": i, "numero": f"PJL-{10200 + i * 7:06d}", "cedula": ced, "nombres": nombres, "ap1": ap1, "ap2": ap2,
            "sexo": sexo, "edad": edad, "civil": civil, "arq": arq, "ubic": ubic, "antig": antig,
            "celular": "09" + "".join(str(R.randint(0, 9)) for _ in range(8)),
            "correo": f"{user}{R.randint(1, 99)}@correo.example",
            "agencia": ubic[4],
        }
        socios.append(s)
        calle = R.choice(ubic[5])
        s["nacimiento"] = HOY - timedelta(days=edad * 365 + R.randint(10, 350))
        s["cargas"] = R.randint(0, 4)
        w(insert("tb_socio", {
            "id_socio": i, "numero_socio": s["numero"], "identificacion": ced, "apellido_paterno": ap1, "apellido_materno": ap2,
            "nombres": nombres, "fecha_nacimiento": Raw(f"DATE '{s['nacimiento'].isoformat()}'"), "sexo": sexo,
            "estado_civil": civil, "nacionalidad": "ECUATORIANA", "cargas_familiares": s["cargas"],
            "separacion_bienes": "N",
            "instruccion": R.choice(["PRIMARIA", "SECUNDARIA", "SECUNDARIA", "TECNICO", "UNIVERSITARIO"]) if arq[0] not in ("EMPLEADO_PUBLICO", "HONORARIOS") else "UNIVERSITARIO",
            "profesion": PROFESIONES.get(arq[0], "Comerciante" if arq[0] == "COMERCIANTE" else "Microempresario"),
            "tipo_vivienda": R.choice(["PROPIA", "PROPIA", "ARRENDADA", "FAMILIAR"]),
            "tiempo_residencia_meses": R.randint(12, 240),
            "calle_principal": calle, "calle_transversal": R.choice([c for c in ubic[5] if c != calle] or ["S/N"]),
            "numero_casa": f"{R.randint(1, 30)}-{R.randint(10, 99)}",
            "referencia_ubicacion": R.choice(["Frente al parque", "Junto a la iglesia", "Media cuadra del mercado", "Diagonal a la escuela", "A lado de la farmacia"]),
            "provincia": ubic[0], "canton": ubic[1], "parroquia": ubic[2], "barrio": ubic[3],
            "telefono": "07" + "".join(str(R.randint(0, 9)) for _ in range(7)), "celular": s["celular"],
            "correo": s["correo"], "agencia": s["agencia"], "fecha_ingreso": Raw(fecha(antig * 30.4)),
            "actividad_economica": arq[2][:100],
        }))
    for s in socios:
        w(insert("tb_usuario", {"id_usuario": 100 + s["id"], "usuario": s["cedula"],
                                "nombre_completo": f"{s['nombres']} {s['ap1']} {s['ap2']}", "rol": "SOCIO",
                                "agencia": s["agencia"], "id_socio": s["id"], "clave_hash": clave_hash(CLAVE_DEMO)}))

    # ---- core bancario simulado (cuentas + historial interno) y externos
    core, externos = {}, {}
    for s in socios:
        bueno = R.random() < 0.8
        ahorro = round(R.uniform(150, 6500) if bueno else R.uniform(20, 600), 2)
        cert = round(R.choice([50, 100, 200, 400]) + R.uniform(0, 60), 2)
        pf = round(R.choice([0, 0, 0, 2000, 5000, 10000]) * 1.0, 2)
        mora_hist = 0 if bueno and R.random() < 0.7 else R.randint(1, 45)
        prev = R.randint(0, 5)
        s.update({"ahorro": ahorro, "cert": cert, "pf": pf, "mora_hist": mora_hist, "prev": prev, "bueno": bueno})
        comp = ("SIN_HISTORIAL" if prev == 0 else "EXCELENTE" if mora_hist == 0 else "BUENO" if mora_hist <= 8
                else "REGULAR" if mora_hist <= 30 else "DEFICIENTE")
        s["comp"] = comp
        cuentas = [{"numero": f"40{R.randint(10000000, 99999999)}", "tipo": "AHORRO_VISTA", "nombre": "Ahorro a la vista", "saldo": ahorro, "estado": "ACTIVA"},
                   {"numero": f"41{R.randint(10000000, 99999999)}", "tipo": "CERTIFICADO_APORTACION", "nombre": "Certificados de aportación", "saldo": cert, "estado": "ACTIVA"}]
        if pf:
            cuentas.append({"numero": f"60{R.randint(10000000, 99999999)}", "tipo": "PLAZO_FIJO", "nombre": "Depósito a plazo fijo", "saldo": pf, "estado": "ACTIVA", "plazoDias": 180, "tasa": 7.25})
        s["cuenta"] = cuentas[0]["numero"]
        core[s["cedula"]] = {
            "numeroSocio": s["numero"], "cedula": s["cedula"], "nombres": s["nombres"], "apellidos": f"{s['ap1']} {s['ap2']}",
            "agencia": s["agencia"], "antiguedadMeses": s["antig"], "estado": "ACTIVO", "cuentas": cuentas,
            "historial": {"creditosAnteriores": prev, "creditosCancelados": max(0, prev - (1 if R.random() < 0.3 else 0)),
                          "maxDiasMoraHistorico": mora_hist, "promedioDiasMora": round(mora_hist / 3, 2), "comportamiento": comp},
        }
        sb = R.randint(690, 860) if bueno else R.randint(520, 700)
        R.uniform(93.5, 99.6)  # antes, similitud biométrica: se consume para no alterar el resto de la secuencia
        externos[s["cedula"]] = {
            "registroCivil": {"cedula": s["cedula"], "nombre": f"{s['ap1'].upper()} {s['ap2'].upper()} {s['nombres'].upper()}",
                              "fechaNacimiento": s["nacimiento"].isoformat(), "estadoCedula": "VIGENTE", "condicion": "CIUDADANO"},
            "listas": {"uafe": "SATISFACTORIO", "ofac": "SATISFACTORIO", "onu": "SATISFACTORIO"},
            "buro": {"score": sb, "operacionesActivas": R.randint(0, 3), "deudaTotal": 0.0, "deudaVencida": 0.0,
                     "cuotaMensual": 0.0, "peorCalificacion": "A1" if bueno else R.choice(["A2", "B1", "B2"]), "maxDiasMora24m": 0 if bueno else R.randint(0, 25), "demandaJudicial": False},
        }

    # ---- plan de solicitudes
    def armar(s, objetivo, rng_monto=None):
        """Genera datos de solicitud hasta que el motor produzca el resultado objetivo."""
        arq = s["arq"]
        vistos = {}
        for _ in range(400):
            ingreso_base = R.uniform(*arq[4])
            ventas_anuales = round(ingreso_base * 12 * R.uniform(1.6, 4.5), 2)
            if arq[0] in ("EMPLEADO_PUBLICO", "EMPLEADO_PRIVADO", "JUBILADO", "HONORARIOS"):
                prod_id = R.choice(consumo)
            else:
                seg = "MIN" if ventas_anuales <= 20000 else "SIM" if ventas_anuales <= 120000 else "AMP"
                prod_id = R.choice(micro[seg] + ([4] if seg == "MIN" else [9] if seg == "SIM" else [14]))
            prod = productos[prod_id]
            plazo = min(prod["plazoMaximoMeses"], R.choice([6, 12, 18, 24, 36, 48]))
            if rng_monto:
                monto = R.choice(rng_monto)
            else:
                monto = R.choice([500, 800, 1000, 1500, 2000, 2500, 3000, 4000, 5000, 6000, 8000, 10000, 12000, 15000])
            monto = float(min(max(monto, prod["montoMinimo"]), prod["montoMaximo"]))
            casado = s["civil"] in ("CASADO", "UNION_LIBRE")
            conyuge_ing = round(R.uniform(300, 900), 2) if casado and R.random() < 0.6 else 0.0
            ingresos = round(ingreso_base + conyuge_ing + (R.choice([0, 0, 150, 250]) if R.random() < 0.3 else 0), 2)
            gastos_fin = round(R.choice([0, 0, 60, 120, 180, 260]) * (1 if objetivo != "malo" else 2.2), 2)
            egresos = round(ingresos * R.uniform(0.38, 0.62) + gastos_fin, 2)
            if objetivo == "malo":
                egresos = round(ingresos * R.uniform(0.60, 0.85) + gastos_fin, 2)
            activos = round(R.uniform(3000, 90000), 2)
            pasivos = round(activos * R.uniform(0.05, 0.45 if objetivo != "malo" else 0.9), 2)
            ext = externos[s["cedula"]]["buro"]
            deuda_vencida = 0.0 if objetivo != "malo" or R.random() < 0.5 else round(R.uniform(150, 2400), 2)
            afiliacion = "IESS" if R.random() < 0.7 else "NINGUNO"
            bienes = []
            if R.random() < 0.65:
                bienes.append({"tipo": R.choice(["CASA", "LOTE", "DEPARTAMENTO"]), "descripcion": f"{s['ubic'][1]}, {s['ubic'][3]}", "valor": round(R.uniform(18000, 85000), -2)})
            if R.random() < 0.35:
                bienes.append({"tipo": "VEHICULO", "descripcion": f"{R.choice(['Chevrolet D-Max', 'Kia Rio', 'Hyundai Accent', 'Toyota Hilux'])} {R.randint(2012, 2024)}", "valor": round(R.uniform(7000, 28000), -2)})
            inm = sum(b["valor"] for b in bienes if b["tipo"] != "VEHICULO")
            veh = sum(b["valor"] for b in bienes if b["tipo"] == "VEHICULO")
            activos = max(activos, round(inm + veh, 2), round(s["ahorro"] + s["cert"] + s["pf"], 2))
            independiente = arq[0] in ("COMERCIANTE", "NEGOCIO_PROPIO", "HONORARIOS")
            principal = round(ingresos - conyuge_ing, 2)
            garantia, valor_gar = garantia_propuesta(monto, prod, s["pf"], s["ahorro"] + s["cert"], inm, veh)
            ctx = {"monto": monto, "plazo": plazo, "tasa": prod["tasaReferencial"], "ingresos": ingresos,
                   "egresos": round(egresos - gastos_fin, 2), "cuota_sfn": gastos_fin, "activos": activos, "pasivos": pasivos,
                   "segmento": prod["segmento"], "subsegmento": prod["subsegmento"], "perfil": perfil_laboral(arq[0], afiliacion),
                   "afiliacion": afiliacion, "civil": s["civil"], "cargas": s["cargas"], "sexo": s["sexo"],
                   "provincia": s["ubic"][0], "ing_formal": (0.0 if independiente else principal) + conyuge_ing,
                   "ing_negocio": principal if independiente else 0.0, "garantia": garantia, "valor_garantia": valor_gar,
                   "ops": core[s["cedula"]]["historial"]["creditosCancelados"],
                   "score_buro": ext["score"] if objetivo != "malo" else R.randint(470, 620),
                   "deuda_vencida": deuda_vencida, "mora_hist": s["mora_hist"] if objetivo != "malo" else R.randint(15, 60),
                   "antiguedad": s["antig"], "tiempo_trabajo": R.randint(12, 180), "ahorro": s["ahorro"],
                   "peor_calif": ("A" if objetivo != "malo" else R.choice(["B", "C", "D"])), "listas_ok": True,
                   "edad": s["edad"]}
            ev = evaluar(ctx)
            vistos[ev["veredicto"]] = vistos.get(ev["veredicto"], 0) + 1
            ok = {
                "auto": ev["dictamen"] == "APROBADO",
                "comite": ev["dictamen"] == "SUJETO_VERIFICACION",
                "malo": ev["dictamen"] == "RECHAZADO",
                "cualquiera": True,
            }[objetivo]
            if ok:
                return {"prod": prod, "ctx": ctx, "ev": ev, "conyuge_ing": conyuge_ing, "ventas": ventas_anuales,
                        "gastos_fin": gastos_fin, "bienes": bienes}
        s["vistos"] = vistos
        return None

    def mejorar(s):
        """Perfil sano y coherente en core y buró cuando el objetivo exige aprobación."""
        s.update({"bueno": True, "mora_hist": 0, "comp": "EXCELENTE" if s["prev"] else "SIN_HISTORIAL"})
        core[s["cedula"]]["historial"].update({"maxDiasMoraHistorico": 0, "promedioDiasMora": 0.0, "comportamiento": s["comp"]})
        externos[s["cedula"]]["buro"].update({"score": R.randint(780, 860), "peorCalificacion": "A1", "maxDiasMora24m": 0})

    def generar(s, objetivo, rng_monto=None):
        d = armar(s, objetivo, rng_monto)
        if d is None and objetivo in ("auto", "comite"):
            mejorar(s)
            d = armar(s, objetivo, rng_monto) or armar(s, objetivo, [500, 800, 1000, 1500, 2000])
        if d is None:
            raise RuntimeError(f"No se pudo generar objetivo {objetivo} para socio {s['id']}: {s.get('vistos')}")
        return d

    credito_perfiles = (["al_dia"] * 30 + ["mora_temprana"] * 6 + ["mora_media"] * 2 + ["judicial"] * 2)
    plan = []
    # Créditos históricos: socios 1..40
    for idx, perfil in enumerate(credito_perfiles):
        s = socios[idx]
        if s["id"] == 1:
            plan.append({"socio": s, "meta": "6.1", "perfil": "al_dia", "obj": "auto", "dias_desembolso": 245, "plazo_fijo": 24, "monto_fijo": 6000})
            continue
        if perfil == "al_dia":
            dd = R.randint(20, 900)
        elif perfil == "mora_temprana":
            dd = R.randint(120, 600)
        elif perfil == "mora_media":
            dd = R.randint(200, 700)
        else:
            dd = R.randint(300, 800)
        plan.append({"socio": s, "meta": "6.1", "perfil": perfil, "obj": "comite_ok" if idx % 8 == 3 else "auto", "dias_desembolso": dd})
    # Socios disponibles para el pipeline: al día (no 1) + nuevos 41..60
    disponibles = [p["socio"] for p in plan if p["perfil"] == "al_dia" and p["socio"]["id"] != 1] + socios[40:]
    R.shuffle(disponibles)
    morosos = [p["socio"] for p in plan if p["perfil"] in ("mora_media", "judicial")]
    pipeline = ([("1.1", "cualquiera")] * 3 + [("1.2", "cualquiera")] * 3 + [("1.3", "cualquiera")] * 4 +
                [("2.1", "cualquiera")] * 2 + [("2.2", "cualquiera")] * 3 + [("2.3", "cualquiera")] * 2 +
                [("3.1", "cualquiera")] * 3 + [("4.2", "comite")] * 5 + [("4.3", "auto")] * 2 +
                [("5.2", "auto")] * 3 + [("5.1", "auto")] * 3)
    for meta, obj in pipeline:
        plan.append({"socio": disponibles.pop(), "meta": meta, "obj": obj})
    plan.append({"socio": socios[0], "meta": "5.1", "obj": "auto", "monto_fijo": 8500, "plazo_fijo": 24, "demo": True})
    for k in range(6):
        s = morosos[k % len(morosos)] if k < 3 else disponibles.pop()
        plan.append({"socio": s, "meta": "RECHAZADA", "obj": "malo"})

    # ---- emitir solicitudes
    id_consent = 0
    id_kyc = id_doc = id_ref = id_bien = id_act = id_cony = id_cext = id_eval = id_dec = id_hist = id_vector = 0
    creditos = []
    consent_de_socio = {}
    consent_reciente = {}
    for sol_id, p in enumerate(plan, start=1):
        s = p["socio"]
        meta = p["meta"]
        obj = {"comite_ok": "comite"}.get(p["obj"], p["obj"])
        rng = [p["monto_fijo"]] if p.get("monto_fijo") else ([22000, 25000, 30000, 35000, 40000] if (meta == "4.2" and R.random() < 0.5) or p["obj"] == "comite_ok" else None)
        d = generar(s, obj, rng)
        if p.get("plazo_fijo"):
            d["ctx"]["plazo"] = min(p["plazo_fijo"], d["prod"]["plazoMaximoMeses"])
            d["ev"] = evaluar(d["ctx"])
        prod, ctx, ev = d["prod"], d["ctx"], d["ev"]
        if meta == "6.1":
            p["skip"] = {"al_dia": 0, "mora_temprana": 1, "mora_media": R.choice([2, 3]), "judicial": R.choice([4, 5, 6])}[p["perfil"]]
            if p["perfil"] != "al_dia":
                # La mora queda en las cuotas más recientes: días de mora ≈ cuotas impagas × 30
                lo = (p["skip"] + 1) * 31 + 3
                hi = max(lo, (ctx["plazo"] - 1) * 30 - 10)
                p["dias_desembolso"] = R.randint(lo, min(hi, lo + 150)) if hi > lo else lo
        rechazada = meta == "RECHAZADA"
        hasta = ("4.1" if ev["dictamen"] == "RECHAZADO" or R.random() < 0.5 else "4.2") if rechazada else meta
        if rechazada and ev["dictamen"] != "RECHAZADO":
            hasta = "4.2"
        n_hasta = ORDEN.index(hasta)
        # fechas
        if meta == "6.1":
            t0 = p["dias_desembolso"] + R.uniform(1.6, 5.5)
        elif rechazada:
            t0 = R.uniform(6, 45)
        else:
            t0 = {1: R.uniform(0.05, 1.5), 2: R.uniform(0.4, 2.5), 3: R.uniform(0.6, 3), 4: R.uniform(1.5, 6), 5: R.uniform(2.5, 9)}[ETAPA_DE[meta]]
        canal = "MOVIL" if (p.get("demo") or R.random() < 0.35) else "AGENCIA"
        asesor = 3 if s["agencia"] == "Catamayo" else 2
        actor_asesor = "Socio (app móvil)" if canal == "MOVIL" else STAFF[asesor - 1][2]
        # consentimiento LOPDP (canal móvil lo firma al enviar; en agencia tras KYC)
        cid = None
        if n_hasta >= ORDEN.index("1.2") or canal == "MOVIL":
            if s["id"] in consent_de_socio and R.random() < 0.6:
                cid = consent_de_socio[s["id"]]
            else:
                id_consent += 1
                cid = id_consent
                consent_de_socio[s["id"]] = cid
                # Una sola autorización vigente por socio: la más reciente
                previo = consent_reciente.get(s["id"])
                if previo is None or t0 < previo[1]:
                    if previo:
                        w(f"UPDATE tb_consentimiento_lopdp SET reemplazado = 'S' WHERE id_consentimiento = {previo[0]};")
                    consent_reciente[s["id"]] = (cid, t0)
                firma = hashlib.sha256(f"{s['cedula']}|{sol_id}|{CLAVE_DEMO}".encode()).hexdigest()
                w(insert("tb_consentimiento_lopdp", {
                    "id_consentimiento": cid, "id_socio": s["id"], "nombres": f"{s['nombres']} {s['ap1']} {s['ap2']}",
                    "cedula": s["cedula"], "celular": s["celular"], "correo": s["correo"], "actividad_economica": s["arq"][2],
                    "canal": "MOVIL" if canal == "MOVIL" else "AGENCIA", "version_texto": "2026.2", "firma_hash": firma,
                    "ip_origen": "10.20.1." + str(R.randint(2, 250)) if canal == "AGENCIA" else "190.95." + str(R.randint(1, 250)) + "." + str(R.randint(1, 250)),
                    "fecha_otorgamiento": Raw(hace(t0 - 0.01)), "vigente_hasta": Raw(f"ADD_MONTHS(TRUNC(SYSDATE) - {int(t0)}, 24)"),
                    **({} if consent_reciente[s["id"]][0] == cid else {"reemplazado": "S"}),
                }))
        etapa_final = "5.2" if meta == "6.1" else ("4.1" if rechazada and hasta == "4.1" else hasta)
        estado = ("RECHAZADA" if rechazada else "EN_COMITE" if meta == "4.2" else
                  "APROBADA" if meta in ("4.3", "5.1", "5.2", "6.1") else "EN_PROCESO")
        dictamen = None
        if rechazada:
            dictamen = "RECHAZADO"
        elif n_hasta >= ORDEN.index("4.1"):
            dictamen = "APROBADO" if estado == "APROBADA" else ev["dictamen"]
        horas = [0.0]
        for _ in range(n_hasta):
            horas.append(horas[-1] + R.uniform(0.05, 0.6 if canal == "MOVIL" else 3))
        horas = [min(h, t0 * 24 * 0.92) for h in horas]
        t_evento = lambda k: t0 - horas[min(k, len(horas) - 1)] / 24
        fecha_etapa = t_evento(ORDEN.index(etapa_final) if etapa_final in ORDEN else n_hasta)
        primera = next(i for i, x in enumerate(ORDEN) if ETAPA_DE[x] == ETAPA_DE[etapa_final])
        fecha_etapa = t_evento(primera)
        w(insert("tb_solicitud_credito", {
            "id_solicitud": sol_id, "id_socio": s["id"], "id_producto": prod["id"], "id_consentimiento": cid,
            "tipo_credito": prod["segmento"], "tipo_pago": "FIJO", "calidad": "DEUDOR", "destino": s["arq"][6],
            "monto_solicitado": ctx["monto"], "plazo_meses": ctx["plazo"], "canal": canal, "agencia": s["agencia"],
            "id_asesor": None if canal == "MOVIL" and n_hasta < 2 else asesor,
            "id_etapa": ETAPA_DE[etapa_final], "id_subetapa": etapa_final, "estado": estado, "dictamen": dictamen,
            "es_pep": "N", "declara_licitud": "S",
            "croquis_casa_lat": round(s["ubic"][6] + R.uniform(-0.01, 0.01), 6), "croquis_casa_lng": round(s["ubic"][7] + R.uniform(-0.01, 0.01), 6),
            "croquis_negocio_lat": round(s["ubic"][6] + R.uniform(-0.01, 0.01), 6) if s["arq"][5] else None,
            "croquis_negocio_lng": round(s["ubic"][7] + R.uniform(-0.01, 0.01), 6) if s["arq"][5] else None,
            "fecha_solicitud": Raw(hace(t0)), "fecha_etapa": Raw(hace(fecha_etapa)),
            "fecha_cierre": Raw(hace(t_evento(n_hasta) - 0.01)) if rechazada else None,
        }))
        # actividad económica 1 (+2 a veces)
        arq = s["arq"]
        id_act += 1
        independiente = arq[0] in ("COMERCIANTE", "NEGOCIO_PROPIO", "HONORARIOS")
        w(insert("tb_actividad_economica", {
            "id_actividad": id_act, "id_solicitud": sol_id, "orden": 1, "condicion": arq[0], "empresa": arq[1] + ("" if not independiente else f" {s['ap1']}"),
            "actividad_empresa": arq[2], "sector": arq[3], "cargo": "Propietario" if independiente else ("Jubilado" if arq[0] == "JUBILADO" else "Servidor"),
            "tipo_contratacion": None if independiente or arq[0] == "JUBILADO" else R.choice(["CONTRATO", "NOMBRAMIENTO"]),
            "tipo_ingresos": "VARIABLE" if independiente else "FIJO", "afiliacion": ctx["afiliacion"],
            "tiempo_trabajo_meses": ctx["tiempo_trabajo"], "numero_trabajadores": R.randint(0, 6) if independiente else None,
            "horas_trabajo": R.choice([8, 9, 10, 12]), "tiempo_mercado_meses": ctx["tiempo_trabajo"] if independiente else None,
            "local_propio": ("S" if R.random() < 0.4 else "N") if independiente else None, "productos": arq[5],
            "direccion": f"{R.choice(s['ubic'][5])} y {R.choice(s['ubic'][5])}", "provincia": s["ubic"][0], "canton": s["ubic"][1],
            "parroquia": s["ubic"][2], "barrio": s["ubic"][3], "telefono": "07" + str(R.randint(2000000, 2999999)),
            "ventas_anuales": d["ventas"] if independiente else None,
        }))
        # cónyuge
        if s["civil"] in ("CASADO", "UNION_LIBRE"):
            id_cony += 1
            sexo_c = "M" if s["sexo"] == "F" else "F"
            w(insert("tb_conyuge", {
                "id_conyuge": id_cony, "id_solicitud": sol_id, "cedula": cedula(11),
                "apellidos": " ".join(R.sample(APELLIDOS, 2)), "nombres": R.choice(NOMBRES_M if sexo_c == "M" else NOMBRES_F),
                "fecha_nacimiento": Raw(fecha(R.randint(25, 60) * 365)), "nacionalidad": "ECUATORIANA",
                "instruccion": R.choice(["SECUNDARIA", "TECNICO", "UNIVERSITARIO"]),
                "condicion_laboral": "EMPLEADO_PRIVADO" if d["conyuge_ing"] else "QUEHACERES_DOMESTICOS",
                "actividad": "Ventas" if d["conyuge_ing"] else "Hogar", "celular": "09" + str(R.randint(60000000, 99999999)),
            }))
        # referencias
        for tipo in ("CUENTA_BANCARIA", "PERSONAL", "PERSONAL", "COMERCIAL"):
            id_ref += 1
            fila = {"id_referencia": id_ref, "id_solicitud": sol_id, "tipo": tipo}
            if tipo == "CUENTA_BANCARIA":
                fila.update({"nombre": R.choice(["Banco de Loja", "Banco Pichincha", "BanEcuador", "Cooperativa JEP"]), "tipo_cuenta": "AHORROS", "numero_cuenta": "****" + str(R.randint(1000, 9999))})
            elif tipo == "COMERCIAL":
                fila.update({"nombre": R.choice(["Distribuidora del Sur", "Comercial Loja", "Almacenes Zamora", "Agroinsumos del Valle"]), "direccion": s["ubic"][3], "telefono": "07" + str(R.randint(2500000, 2599999))})
            else:
                fila.update({"nombre": f"{R.choice(NOMBRES_F + NOMBRES_M)} {R.choice(APELLIDOS)}", "direccion": f"{s['ubic'][3]}, {s['ubic'][1]}",
                             "telefono": "09" + str(R.randint(60000000, 99999999)), "parentesco": R.choice(["Hermano/a", "Vecino/a", "Amigo/a", "Primo/a", "Compadre"])})
            w(insert("tb_referencia", fila))
        # bienes
        bienes = d["bienes"]
        for b in bienes:
            id_bien += 1
            w(insert("tb_bien", {"id_bien": id_bien, "id_solicitud": sol_id, "tipo": b["tipo"], "descripcion": b["descripcion"],
                                 "valor_comercial": b["valor"], "hipotecado": "N"}))
        # situación financiera (cuadra con el contexto del motor)
        ing, egr = ctx["ingresos"], round(ctx["egresos"] + d["gastos_fin"], 2)
        principal = round(ing - d["conyuge_ing"], 2)
        inm = sum(b["valor"] for b in bienes if b["tipo"] != "VEHICULO")
        veh = sum(b["valor"] for b in bienes if b["tipo"] == "VEHICULO")
        resto_act = max(0.0, round(ctx["activos"] - inm - veh, 2))
        alim, serv, transp, educ = round(egr * 0.38, 2), round(egr * 0.08, 2), round(egr * 0.10, 2), round(egr * 0.10, 2)
        arriendo = 0.0
        salud = round(egr * 0.06, 2)
        vest = round(egr * 0.05, 2)
        otros_e = round(egr - alim - serv - transp - educ - salud - vest - d["gastos_fin"], 2)
        w(insert("tb_situacion_financiera", {
            "id_solicitud": sol_id, "efectivo": round(resto_act * 0.1, 2), "bancos": round(s["ahorro"], 2),
            "mobiliario": round(resto_act * 0.3, 2), "vehiculos": veh, "bienes_inmuebles": inm,
            "cuentas_por_cobrar": round(resto_act * 0.15, 2), "otros_activos": round(resto_act * 0.45 - s["ahorro"], 2) if resto_act * 0.45 > s["ahorro"] else 0.0,
            "cuentas_por_pagar": round(ctx["pasivos"] * 0.2, 2),
            "deudas_sfn_microcredito": round(ctx["pasivos"] * 0.5, 2) if independiente else 0.0,
            "deudas_sfn_consumo": round(ctx["pasivos"] * 0.3, 2) if independiente else round(ctx["pasivos"] * 0.8, 2),
            "otros_pasivos": max(0.0, round(ctx["pasivos"] - round(ctx["pasivos"] * 0.2, 2) - (round(ctx["pasivos"] * 0.5, 2) if independiente else 0.0) - (round(ctx["pasivos"] * 0.3, 2) if independiente else round(ctx["pasivos"] * 0.8, 2)), 2)),
            "sueldo": 0.0 if independiente else (0.0 if arq[0] == "JUBILADO" else principal),
            "pension_jubilacion": principal if arq[0] == "JUBILADO" else 0.0,
            "ingreso_ventas": principal if independiente else 0.0, "sueldo_conyuge": d["conyuge_ing"],
            "alimentacion": alim, "arriendo": arriendo, "servicios_basicos": serv, "gastos_financieros": d["gastos_fin"],
            "transporte": transp, "educacion": educ, "salud": salud, "vestimenta": vest, "otros_egresos": max(otros_e, 0.0),
        }))
        # Ajuste fino: la base debe sumar exactamente lo que vio el motor
        # (otros_activos puede quedar en 0; el motor usa los valores del contexto).
        hist = []

        def evento(sub, ev_txt, det, actor="Sistema", visible="S"):
            hist.append((sub, ev_txt, det, actor, visible, t_evento(ORDEN.index(sub))))

        evento("1.1", "Solicitud registrada", f"{prod['nombre']} por ${ctx['monto']:,.2f} a {ctx['plazo']} meses. Canal: {'app móvil' if canal == 'MOVIL' else 'agencia ' + s['agencia']}.", actor_asesor)
        x = externos[s["cedula"]]
        if n_hasta >= ORDEN.index("1.2"):
            evento("1.2", "Validación de identidad (KYC)", "Pendiente de verificación de cédula, datos del solicitante y listas restrictivas.", STAFF[asesor - 1][2])
        if n_hasta >= ORDEN.index("1.3"):
            id_kyc += 1
            w(insert("tb_validacion_kyc", {
                "id_kyc": id_kyc, "id_solicitud": sol_id, "cedula_verificada": "S", "nombre_registro_civil": x["registroCivil"]["nombre"],
                "fecha_nacimiento_rc": Raw(f"DATE '{x['registroCivil']['fechaNacimiento']}'"), "datos_validados": "S", "lista_uafe": "SATISFACTORIO",
                "lista_ofac": "SATISFACTORIO", "lista_onu": "SATISFACTORIO", "resultado": "APROBADO",
                "id_usuario": asesor, "fecha": Raw(hace(t_evento(ORDEN.index("1.3")))),
            }))
            evento("1.3", "Identidad verificada", "Cédula vigente, nombres y fecha de nacimiento confirmados en el Registro Civil, listas UAFE/OFAC/ONU satisfactorias.", STAFF[asesor - 1][2])
            docs = ["CEDULA", "PLANILLA_SERVICIO"] + (["RUC_RISE", "DECLARACION_SRI"] if independiente else ["ROL_PAGOS"])
            if n_hasta < ORDEN.index("2.1") and R.random() < 0.5:
                docs = docs[:2]
            numero = f"SC-$ANIO-{sol_id:06d}"
            for tdoc in docs:
                id_doc += 1
                nombre = {"CEDULA": "cedula.pdf", "PLANILLA_SERVICIO": "planilla-luz.pdf", "RUC_RISE": "ruc.pdf", "DECLARACION_SRI": "declaracion-iva.pdf", "ROL_PAGOS": "rol-pagos.pdf"}[tdoc]
                w(insert("tb_documento", {
                    "id_documento": id_doc, "id_solicitud": sol_id, "tipo": tdoc, "nombre_archivo": nombre, "tipo_mime": "application/pdf",
                    "tamano_bytes": R.randint(80000, 900000), "uri_expediente": f"nube-privada://expediente/{s['cedula']}/{sol_id}/{nombre}",
                    "hash_sha256": hashlib.sha256(f"{sol_id}{nombre}".encode()).hexdigest(),
                    "estado": "VALIDADO" if n_hasta >= ORDEN.index("2.1") else "RECIBIDO", "cargado_por": "socio" if canal == "MOVIL" else "dmaldonado",
                    "fecha_carga": Raw(hace(t_evento(ORDEN.index("1.3")) + 0.002)),
                }))
        if n_hasta >= ORDEN.index("2.1"):
            evento("1.3", "Documentos recibidos", "Expediente digital completo en la nube privada.", STAFF[asesor - 1][2])
            evento("2.1", "Recolección de datos internos", "Consulta al core bancario en curso.")
        if n_hasta >= ORDEN.index("2.2"):
            c = core[s["cedula"]]
            w(insert("tb_datos_internos", {
                "id_solicitud": sol_id, "antiguedad_meses": s["antig"], "saldo_ahorros": s["ahorro"], "saldo_certificados": s["cert"],
                "saldo_plazo_fijo": s["pf"], "creditos_anteriores": c["historial"]["creditosAnteriores"],
                "creditos_cancelados": c["historial"]["creditosCancelados"], "max_dias_mora_historico": ctx["mora_hist"],
                "promedio_dias_mora": round(ctx["mora_hist"] / 3, 2), "comportamiento": s["comp"],
                "fecha_consulta": Raw(hace(t_evento(ORDEN.index("2.2")))),
            }))
            evento("2.2", "Datos internos consultados", f"Socio desde hace {s['antig']} meses; comportamiento {s['comp'].replace('_', ' ').lower()}.")
        if n_hasta >= ORDEN.index("2.3"):
            peor = {"A": "A1", "B": "B1", "C": "C1", "D": "D", "E": "E"}.get(ctx["peor_calif"], "A1")
            for fuente in ("BURO_CREDITO", "CENTRAL_RIESGOS_SEPS"):
                id_cext += 1
                w(insert("tb_consulta_externa", {
                    "id_consulta": id_cext, "id_solicitud": sol_id, "id_consentimiento": cid, "fuente": fuente,
                    "score_buro": ctx["score_buro"] if fuente == "BURO_CREDITO" else None,
                    "operaciones_activas": 1 if ctx["cuota_sfn"] else 0, "deuda_total": round(ctx["cuota_sfn"] * 18, 2),
                    "deuda_vencida": ctx["deuda_vencida"], "cuota_mensual_sfn": ctx["cuota_sfn"], "peor_calificacion": peor,
                    "max_dias_mora_24m": 0 if not ctx["deuda_vencida"] else R.randint(31, 120), "en_demanda_judicial": "N",
                    "fecha_consulta": Raw(hace(t_evento(ORDEN.index("2.3")))),
                }))
            evento("2.3", "Buró y central de riesgos consultados", "Consulta autorizada por el socio (LOPDP).")
        if n_hasta >= ORDEN.index("3.1"):
            # CU-2.3: vector de variables consolidado (mismos nombres que MotorScoring.Entrada)
            id_vector += 1
            variables = {"activos": ctx["activos"], "ahorro": ctx["ahorro"], "antiguedadMeses": ctx["antiguedad"],
                         "cargasFamiliares": ctx["cargas"], "cuotaSfn": ctx["cuota_sfn"], "deudaVencida": ctx["deuda_vencida"],
                         "demandaJudicial": False, "edad": ctx["edad"], "egresos": ctx["egresos"], "estadoCivil": ctx["civil"],
                         "fortaleceActivos": ctx["segmento"] == "MICROCREDITO", "garantia": ctx["garantia"],
                         "identidadValidada": True, "ingresos": ctx["ingresos"], "ingresosFormales": ctx["ing_formal"],
                         "ingresosNegocio": ctx["ing_negocio"], "listasOk": ctx["listas_ok"], "monto": ctx["monto"],
                         "moraBuro24m": 0 if not ctx["deuda_vencida"] else 31, "moraHistorica": ctx["mora_hist"],
                         "opsCanceladas": ctx["ops"], "pasivos": ctx["pasivos"], "pdBuro": None, "peorCalificacion": ctx["peor_calif"],
                         "perfil": ctx["perfil"], "plazo": ctx["plazo"], "provincia": ctx["provincia"], "scoreBuro": ctx["score_buro"],
                         "segmento": ctx["segmento"], "sexo": ctx["sexo"], "subsegmento": ctx["subsegmento"], "tasa": ctx["tasa"],
                         "tiempoTrabajoMeses": ctx["tiempo_trabajo"], "valorGarantia": ctx["valor_garantia"]}
            w(insert("tb_feature_vector_local", {
                "id_vector": id_vector, "id_solicitud": sol_id, "version_variables": "vars-pjl-v2",
                "variables": json.dumps(variables, ensure_ascii=False), "valores_imputados": 0,
                "fecha": Raw(hace(t_evento(ORDEN.index("3.1")))),
            }))
            evento("3.1", "Datos integrados y depurados", "Variables normalizadas para el modelo; 0 valor(es) imputado(s).")
        if n_hasta >= ORDEN.index("3.2"):
            id_eval += 1
            f = ev["filtros"]
            w(insert("tb_evaluacion", {
                "id_evaluacion": id_eval, "id_solicitud": sol_id, "calidad_datos_pct": round(R.uniform(91, 100), 2),
                "valores_imputados": R.randint(0, 3), "inconsistencias_depuradas": R.randint(0, 2),
                "filtro_edad": f["edad"], "filtro_capacidad_minima": f["capacidad"], "filtro_mora_vigente": f["mora"],
                "filtro_sobreendeudamiento": f["sobreendeudamiento"], "filtro_listas": f["listas"], "supera_filtros": ev["supera"],
                "ingreso_mensual": ctx["ingresos"], "gasto_mensual": round(ev["gasto"], 2), "cuota_propuesta": ev["cuota"],
                "cuotas_sfn": ctx["cuota_sfn"], "ratio_cuota_ingreso": round(ev["rci"], 4), "nivel_endeudamiento": round(min(ev["endeud"], 99), 4),
                "flujo_disponible": round(ev["flujo"], 2),
                "pd_interna": ev["detalle"]["riesgo"]["pdInterna"], "pd_buro": ev["detalle"]["riesgo"]["pdBuro"],
                "pd_maestra": round(ev["pd"], 5), "score_num": ev["score"],
                "modelo": "glm-kiss-v15", "categoria": ev["cat"], "punto_corte": ev["corte"],
                "tasa_raroc": round(ev["detalle"]["pricing"]["tasaAplicable"] * 100, 2),
                "factores_json": json.dumps(ev["factores"], ensure_ascii=False), "detalle": json.dumps(ev["detalle"], ensure_ascii=False),
                "fecha_evaluacion": Raw(hace(t_evento(ORDEN.index("3.2")))),
            }))
            evento("3.2", "Filtros de política", "Supera los filtros de política." if ev["supera"] else ev["motivo"])
        if n_hasta >= ORDEN.index("4.1"):
            cap = ev["detalle"]["capacidad"]
            evento("3.3", "Capacidad de pago analizada", f"Ingreso líquido ${cap['ingresoLiquido']:,.2f}; cuota ${ev['cuota']:,.2f} de una máxima de ${cap['cuotaMaxima']:,.2f}; endeudamiento proyectado {min(ev['endeud'], 99) * 100:.1f} %.")
            evento("3.4", "Score calculado", f"PD maestra {ev['pd'] * 100:.2f} % (glm-kiss-v15), score {ev['score']}, 5 C's {ev['detalle']['cincoC']['indice']:.1f}.", visible="N")
            evento("4.1", "Categoría de riesgo asignada", f"Categoría {ev['cat']} (corte {ev['corte']}). {ev['veredicto']}.", visible="N")
            id_dec += 1
            w(insert("tb_decision", {
                "id_decision": id_dec, "id_evaluacion": id_eval, "id_solicitud": sol_id, "instancia": "MATRIZ_AUTOMATICA",
                "veredicto_maestro": ev["dictamen"], "usuario_dec": "MOTOR_SCORING",
                "monto_aprobado": ctx["monto"] if ev["dictamen"] == "APROBADO" else None,
                "plazo": ctx["plazo"] if ev["dictamen"] == "APROBADO" else None,
                "cruce_score_monto": f"Score {ev['score']} / ${ctx['monto']:,.2f}", "cumple_politica": ev["supera"],
                "motivo": ev["motivo"], "fecha": Raw(hace(t_evento(ORDEN.index("4.1")))),
            }))
            txt = {"APROBADO": "Dictamen automático: aprobado", "RECHAZADO": "Dictamen automático: rechazado", "SUJETO_VERIFICACION": "Dictamen automático: sujeto a verificación"}[ev["dictamen"]]
            sub_dictamen = {"APROBADO": "4.3", "RECHAZADO": "4.1", "SUJETO_VERIFICACION": "4.2"}[ev["dictamen"]]
            hist.append((sub_dictamen, txt, ev["motivo"], "Motor de decisión", "S", t_evento(ORDEN.index("4.1")) - 0.0005))
            if ev["dictamen"] == "SUJETO_VERIFICACION":
                # SD-04: el analista deriva el caso al comité (POST /decisiones/{id}/comite)
                hist.append(("4.2", "Derivado a revisión de comité", "Dictamen de la matriz: sujeto a verificación.", STAFF[3][2], "S", t_evento(ORDEN.index("4.1"))))
        comite_aprueba = ev["dictamen"] == "SUJETO_VERIFICACION" and (estado == "APROBADA")
        comite_rechaza = ev["dictamen"] == "SUJETO_VERIFICACION" and rechazada
        if comite_aprueba or comite_rechaza:
            id_dec += 1
            w(insert("tb_decision", {
                "id_decision": id_dec, "id_evaluacion": id_eval, "id_solicitud": sol_id, "instancia": "COMITE",
                "veredicto_maestro": "APROBADO" if comite_aprueba else "RECHAZADO", "usuario_dec": STAFF[5][1],
                "monto_aprobado": ctx["monto"] if comite_aprueba else None, "plazo": ctx["plazo"] if comite_aprueba else None, "cruce_score_monto": f"Score {ev['score']} / ${ctx['monto']:,.2f}",
                "cumple_politica": "S" if comite_aprueba else "N",
                "motivo": "Comité aprueba: negocio estable y buen historial de ahorro." if comite_aprueba else "Comité rechaza: capacidad de pago insuficiente para el monto solicitado.",
                "acta_comite": f"AC-{2026}-{100 + id_dec:03d}", "votos_favor": 3 if comite_aprueba else 1, "votos_contra": 0 if comite_aprueba else 2,
                "id_usuario": 6, "fecha": Raw(hace(t_evento(ORDEN.index("4.2")))),
            }))
            hist.append(("4.2", "Resolución del comité de crédito", "Aprobado por comité." if comite_aprueba else "Rechazado por comité.", "Comité de crédito", "S", t_evento(ORDEN.index("4.2"))))
        if estado in ("APROBADA",):
            cond = condiciones(ctx, ev, prod, bienes)
            aceptada = meta in ("5.2", "6.1")
            w(insert("tb_condicion_credito", {
                "id_solicitud": sol_id, "monto_aprobado": cond["monto"], "plazo_meses": cond["plazo"], "tasa_nominal": cond["tasa"],
                "tasa_efectiva": cond["tea"], "cuota_mensual": cond["cuota"], "tipo_garantia": cond["garantia"],
                "detalle_garantia": cond["detalle"], "encaje_ahorro_pct": cond["encaje"], "definido_por": 4,
                "fecha": Raw(hace(t_evento(ORDEN.index("4.3")))), "aceptada_socio": aceptada,
                "fecha_aceptacion": Raw(hace(t_evento(ORDEN.index("5.1")))) if aceptada else None,
                "contrato_firmado": aceptada, "pagare_firmado": aceptada, "garantias_constituidas": aceptada,
            }))
            if meta != "4.3":
                hist.append(("4.3", "Condiciones definidas", f"${cond['monto']:,.2f} a {cond['plazo']} meses, tasa {cond['tasa']:.2f} %, cuota ${cond['cuota']:,.2f}.".replace(f"{cond['tasa']:.2f}", f"{cond['tasa']:.2f}".replace(".", ",")), "Paola Espinosa", "S", t_evento(ORDEN.index("4.3"))))
                hist.append(("5.1", "Oferta enviada al socio", "Revisa y acepta las condiciones para continuar.", "Sistema", "S", t_evento(ORDEN.index("4.3")) - 0.001))
            if aceptada:
                # CU-5.1 Validar expediente y CU-5.2 Instrumentar y firmar (el desembolso, CU-5.3, lo registra pkg_credito)
                t51 = t_evento(ORDEN.index("5.1"))
                hist.append(("5.1", "Oferta aceptada por el socio", "Acércate a tu agencia para firmar el contrato y el pagaré, o espera la visita de tu asesor.", "Socio (app móvil)", "S", t51 + 0.002))
                hist.append(("5.1", "Expediente validado", "Aprobación verificada; ficha del socio revisada en el core; situación económica y declaraciones conformes.", "Luis Burneo", "N", t51 + 0.001))
                hist.append(("5.2", "Operación instrumentada y firmada", "Contrato, pagaré, garantías y tabla de amortización firmados; firmas validadas con la cédula. Listo para desembolso.", "Luis Burneo", "S", t51))
            if meta == "6.1":
                creditos.append({"sol": sol_id, "socio": s, "perfil": p["perfil"], "dias": p["dias_desembolso"], "cond": cond, "skip": p["skip"]})
        if rechazada:
            hist.append((hasta, "Solicitud cerrada", "La solicitud no fue aprobada. Tu asesor te explicará las alternativas.", "Sistema", "S", t_evento(n_hasta) - 0.01))
        # Ajuste de subetapa para solicitudes listas para desembolso / aceptación
        for sub, ev_txt, det, actor, visible, t in hist:
            id_hist += 1
            w(insert("tb_historial_solicitud", {
                "id_historial": id_hist, "id_solicitud": sol_id, "id_subetapa": sub, "evento": ev_txt, "detalle": det,
                "visible_socio": visible, "actor": actor, "fecha": Raw(hace(max(t, 0.0005))),
            }))

    # ---- reinicio de identidades tras inserts con ID explícito
    w("-- Reinicia las columnas IDENTITY después de los IDs explícitos")
    for tabla, col in [("tb_socio", "id_socio"), ("tb_usuario", "id_usuario"), ("tb_consentimiento_lopdp", "id_consentimiento"),
                       ("tb_solicitud_credito", "id_solicitud"), ("tb_actividad_economica", "id_actividad"), ("tb_conyuge", "id_conyuge"),
                       ("tb_referencia", "id_referencia"), ("tb_bien", "id_bien"), ("tb_validacion_kyc", "id_kyc"),
                       ("tb_documento", "id_documento"), ("tb_consulta_externa", "id_consulta"), ("tb_evaluacion", "id_evaluacion"),
                       ("tb_decision", "id_decision"), ("tb_historial_solicitud", "id_historial"),
                       ("tb_feature_vector_local", "id_vector")]:
        w(f"ALTER TABLE {tabla} MODIFY {col} GENERATED BY DEFAULT AS IDENTITY (START WITH LIMIT VALUE);")
    # ---- desembolsos, pagos, cartera y provisiones (vía PL/SQL)
    w("")
    w("-- Desembolsos históricos y pagos (usa pkg_credito)")
    for cr in creditos:
        skip = cr["skip"]
        atraso_extra = 3 if cr["perfil"] == "al_dia" and R.random() < 0.15 else 0
        canal = R.choice(["VENTANILLA", "VENTANILLA", "MOVIL", "DEBITO_AUTOMATICO"])
        w(f"""DECLARE
  v_id NUMBER; v_pago NUMBER; v_vencidas NUMBER;
BEGIN
  pkg_credito.desembolsar({cr['sol']}, '{cr['socio']['cuenta']}', 'Luis Burneo', v_id, TRUNC(SYSDATE) - {cr['dias']});
  SELECT COUNT(*) INTO v_vencidas FROM tb_cuota WHERE id_credito = v_id AND fecha_vencimiento < TRUNC(SYSDATE);
  FOR c IN (SELECT numero, valor_cuota, fecha_vencimiento FROM tb_cuota
             WHERE id_credito = v_id AND fecha_vencimiento < TRUNC(SYSDATE) ORDER BY numero) LOOP
    EXIT WHEN c.numero > v_vencidas - {skip};
    pkg_credito.registrar_pago(v_id, c.valor_cuota, '{canal}', 'REC-' || LPAD(v_id, 5, '0') || '-' || c.numero, 'Caja', v_pago,
                               CAST(c.fecha_vencimiento AS TIMESTAMP) + NUMTODSINTERVAL({R.randint(-4, 0) + atraso_extra}, 'DAY') + INTERVAL '11' HOUR);
  END LOOP;
END;
/""")
    w("BEGIN pkg_credito.actualizar_cartera(TRUNC(SYSDATE)); END;")
    w("/")

    # Gestiones de cobranza para créditos en mora
    w("-- Gestiones de cobranza (6.2)")
    for cr in creditos:
        if cr["perfil"] == "al_dia":
            continue
        fases = {"mora_temprana": [("TEMPRANA", "LLAMADA", "PROMESA_PAGO")],
                 "mora_media": [("TEMPRANA", "MENSAJE", "NO_CONTACTADO"), ("TEMPRANA", "LLAMADA", "CONTACTADO"), ("TEMPRANA", "VISITA", "PROMESA_PAGO")],
                 "judicial": [("TEMPRANA", "LLAMADA", "NO_CONTACTADO"), ("TEMPRANA", "VISITA", "RENUENTE"), ("JUDICIAL", "NOTIFICACION", "RENUENTE")]}[cr["perfil"]]
        for k, (fase, accion, res) in enumerate(fases):
            dias = 3 + (len(fases) - k) * R.randint(6, 12)
            w(f"INSERT INTO tb_gestion_cobranza (id_credito, fase, accion, resultado, fecha_compromiso, monto_compromiso, observacion, id_usuario, fecha) "
              f"SELECT id_credito, {q(fase)}, {q(accion)}, {q(res)}, "
              f"{'TRUNC(SYSDATE) + ' + str(R.randint(2, 9)) if res == 'PROMESA_PAGO' else 'NULL'}, "
              f"{'cuota_mensual' if res == 'PROMESA_PAGO' else 'NULL'}, "
              f"{q({'PROMESA_PAGO': 'El socio se compromete a pagar la cuota vencida.', 'NO_CONTACTADO': 'No contesta; se deja mensaje.', 'CONTACTADO': 'Indica retraso en ventas del negocio.', 'RENUENTE': 'No reconoce el saldo; se escala.'}[res])}, "
              f"9, {hace(dias)} FROM tb_credito WHERE id_solicitud = {cr['sol']};")
        if cr["perfil"] == "judicial":
            w(f"UPDATE tb_credito SET estado = 'JUDICIAL' WHERE id_solicitud = {cr['sol']};")
    w("UPDATE tb_alerta_cartera SET atendida = 'S' WHERE id_credito IN (SELECT id_credito FROM tb_gestion_cobranza WHERE resultado = 'PROMESA_PAGO');")
    w("BEGIN pkg_credito.calcular_provisiones(TO_CHAR(SYSDATE, 'YYYY-MM')); END;")
    w("/")

    w("COMMIT;")
    w("-- El reinicio de las identidades (ALTER TABLE) invalida las vistas: se recompilan para dejar el esquema válido")
    w("BEGIN DBMS_UTILITY.compile_schema(schema => SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'), compile_all => FALSE); END;")
    w("/")

    texto = "\n".join(sql).replace("SC-$ANIO-", "SC-")
    SALIDA_SQL.write_text(texto + "\n", encoding="utf-8", newline="\n")

    # ---- archivos del simulador
    (SIM / "nube").mkdir(parents=True, exist_ok=True)
    (SIM / "core-bancario.json").write_text(json.dumps(core, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")
    (SIM / "externos.json").write_text(json.dumps(externos, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")
    requisitos = {
        "MICROCREDITO": ["Cédula de identidad y certificado de votación", "Planilla de un servicio básico", "RUC o RISE del negocio",
                         "Declaraciones de IVA de los últimos 6 meses", "Croquis del domicilio y del negocio"],
        "CONSUMO": ["Cédula de identidad y certificado de votación", "Planilla de un servicio básico",
                    "Rol de pagos de los últimos 3 meses o certificado de ingresos", "Croquis del domicilio"],
    }
    catalogo = []
    for p in productos.values():
        catalogo.append({**p, "requisitos": requisitos[p["segmento"]],
                         "beneficios": (["Ahorro programado que crece contigo"] if p["requiereAhorro"] else []) +
                                       ["Tasa preferencial con certificados de aportación"] * (1 if p["tasaConAportacion"] else 0) +
                                       ["Respuesta en línea para montos dentro del umbral automático"]})
    meta = {"fuente": "Nube privada COAC PJL (simulada)", "nota": "Datos de prueba: el tarifario fue transcrito de la hoja física y debe validarse.", "version": "2026-11"}
    (SIM / "nube/productos.json").write_text(json.dumps({"meta": meta, "productos": catalogo}, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")
    (SIM / "nube/agencias.json").write_text(json.dumps({"meta": meta, "agencias": AGENCIAS}, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")
    avisos = [
        {"id": "av-1", "tipo": "EDUCACION", "titulo": "Tu cuota no debería pasar del 40 % de tus ingresos", "texto": "Antes de pedir un crédito, suma tus gastos del mes y usa el simulador para ver una cuota que puedas pagar sin apuros."},
        {"id": "av-2", "tipo": "SEGURIDAD", "titulo": "La cooperativa nunca te pedirá tu clave", "texto": "Ningún asesor te pedirá tu clave por teléfono, WhatsApp o correo. Si alguien lo hace, cuelga y llama a tu agencia."},
        {"id": "av-3", "tipo": "PRIVACIDAD", "titulo": "Tus datos, con tu autorización", "texto": "Solo consultamos el buró y la central de riesgos con tu autorización firmada (LOPDP). Puedes revisarla o revocarla desde tu perfil."},
    ]
    (SIM / "nube/avisos.json").write_text(json.dumps({"meta": meta, "avisos": avisos}, ensure_ascii=False, indent=1), encoding="utf-8", newline="\n")

    demo = socios[0]
    print(f"OK: {len(plan)} solicitudes, {len(creditos)} créditos, {len(socios)} socios.")
    print(f"Socio demo: {demo['nombres']} {demo['ap1']} · usuario {demo['cedula']} · clave {CLAVE_DEMO}")


if __name__ == "__main__":
    main()
