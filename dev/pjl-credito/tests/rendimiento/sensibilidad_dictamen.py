"""Exporta los vectores evaluados en una base UAT desechable para el análisis de sensibilidad del dictamen (doc 30).

  1. python3 -I tests/rendimiento/medir_asr.py --api http://127.0.0.1:8080 --dictamenes 240 --json asr.json
  2. PJL_E2E_ORACLE_CONEXION=… python3 -I tests/rendimiento/sensibilidad_dictamen.py --oracle-contenedor <oracle> \
       --medicion asr.json --mezcla <mezcla.json fuera de Git> --salida vectores.json
  3. cd core-api && ./gradlew sensibilidad -Pvectores=<vectores.json> -Psalida=<resultado.json>

Solo exporta las solicitudes de esa medición, con datos sintéticos y sin
identificaciones ni nombres. La mezcla histórica (proporción de operaciones por
«SEGMENTO|tramo de monto», p. ej. «CONSUMO|hasta_3000») es información reservada: se lee de un archivo fuera de Git.
"""
from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "e2e"))
from riesgos_sad import Oracle  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--oracle-contenedor", required=True)
    ap.add_argument("--medicion", required=True, help="JSON de medir_asr.py --dictamenes")
    ap.add_argument("--mezcla", required=True, help="JSON {\"SEGMENTO|tramo\": proporción}, fuera de Git")
    ap.add_argument("--salida", required=True)
    a = ap.parse_args()
    bd = Oracle(["docker", "exec", "-i", a.oracle_contenedor], os.environ["PJL_E2E_ORACLE_CONEXION"])
    nano = bd.filas("""SET LINESIZE 32767
SELECT monto_minimo, monto_maximo, plazo_maximo_meses, JSON_SERIALIZE(parametros_json RETURNING VARCHAR2(4000))
                         FROM tb_producto_credito WHERE subsegmento = 'Nanocrédito digital'""")[0]
    producto = {"montoMinimo": float(nano[0]), "montoMaximo": float(nano[1]), "plazoMaximoMeses": int(nano[2]), "parametrosJson": json.loads(nano[3])}
    ids = json.loads(Path(a.medicion).read_text(encoding="utf-8"))["asr04_dictamen_automatico"]["solicitudes"]
    filas = bd.filas(f"""SET LINESIZE 32767
SELECT CASE WHEN p.subsegmento = 'Nanocrédito digital' THEN 1 ELSE 0 END, d.veredicto_maestro,
                               NVL(JSON_VALUE(e.detalle, '$.riesgo.pdModeloMl' RETURNING VARCHAR2(40)), '-'),
                               JSON_SERIALIZE(v.variables RETURNING VARCHAR2(4000))
                          FROM tb_feature_vector_local v
                          JOIN tb_solicitud_credito s ON s.id_solicitud = v.id_solicitud
                          JOIN tb_producto_credito p ON p.id_producto = s.id_producto
                          JOIN tb_evaluacion e ON e.id_solicitud = s.id_solicitud
                          JOIN tb_decision d ON d.id_solicitud = s.id_solicitud AND d.instancia = 'MATRIZ_AUTOMATICA'
                         WHERE s.id_solicitud IN ({", ".join(str(int(i)) for i in ids)})
                         ORDER BY v.id_solicitud""")
    casos = [{"nano": f[0] == "1", "dictamen": f[1], "pdMl": None if f[2] == "-" else float(f[2]), "producto": producto if f[0] == "1" else None,
              "vector": json.loads(f[3])} for f in filas]
    Path(a.salida).write_text(json.dumps({"mezcla_real": json.loads(Path(a.mezcla).read_text(encoding="utf-8")), "casos": casos}, ensure_ascii=False), encoding="utf-8")
    print(f"{len(casos)} casos en {a.salida}")
    return 0 if casos else 1


if __name__ == "__main__":
    sys.exit(main())
