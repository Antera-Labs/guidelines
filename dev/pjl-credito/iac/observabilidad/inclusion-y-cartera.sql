-- Métricas del reto que los ASR no cubren: rechazos innecesarios y calidad de la cartera (SAD v2.2.0 propuesta, Tabla 11.3).
-- Solo lectura. No fijan metas: la línea base y los umbrales los aprueba Riesgos. Con datos sintéticos no miden nada real.
-- Impago = alguna cuota con más de 90 días de atraso (la misma definición de docs/compliance/24-entrenamiento-validacion-ml.md).

-- INC-01 · Aprobación final por tipo de socio e historial en el buró. El comité prevalece sobre la matriz; lo no resuelto no cuenta.
WITH final_ AS (
  SELECT d.id_solicitud, d.veredicto_maestro,
         ROW_NUMBER() OVER (PARTITION BY d.id_solicitud ORDER BY CASE d.instancia WHEN 'COMITE' THEN 0 WHEN 'ANALISTA' THEN 1 ELSE 2 END, d.fecha DESC, d.id_decision DESC) AS n
    FROM tb_decision d
)
SELECT CASE WHEN EXISTS (SELECT 1 FROM tb_actividad_economica a
                          WHERE a.id_solicitud = f.id_solicitud AND a.condicion IN ('NEGOCIO_PROPIO', 'COMERCIANTE', 'HONORARIOS'))
            THEN 'NEGOCIO_PROPIO' ELSE 'OTROS' END                                          AS tipo_socio,
       NVL(JSON_VALUE(e.detalle, '$.riesgo.fuentePdBuro' RETURNING VARCHAR2(20)), 'BURO')    AS historial_buro,
       COUNT(*)                                                                             AS resueltas,
       SUM(CASE WHEN f.veredicto_maestro = 'APROBADO' THEN 1 ELSE 0 END)                    AS aprobadas,
       ROUND(AVG(CASE WHEN f.veredicto_maestro = 'APROBADO' THEN 1 ELSE 0 END), 4)          AS tasa_aprobacion
  FROM final_ f JOIN tb_evaluacion e ON e.id_solicitud = f.id_solicitud
 WHERE f.n = 1 AND f.veredicto_maestro <> 'SUJETO_VERIFICACION'
 GROUP BY CASE WHEN EXISTS (SELECT 1 FROM tb_actividad_economica a
                             WHERE a.id_solicitud = f.id_solicitud AND a.condicion IN ('NEGOCIO_PROPIO', 'COMERCIANTE', 'HONORARIOS'))
               THEN 'NEGOCIO_PROPIO' ELSE 'OTROS' END,
          NVL(JSON_VALUE(e.detalle, '$.riesgo.fuentePdBuro' RETURNING VARCHAR2(20)), 'BURO')
 ORDER BY 1, 2;

-- INC-02 · Rechazos automáticos por mes: por filtro de política o por riesgo. Los segundos son los que conviene auditar por muestreo:
-- un rechazo automático cierra la solicitud, así que el comité no los revierte y esa proporción no se puede medir.
SELECT TO_CHAR(d.fecha, 'YYYY-MM')                                  AS mes,
       COUNT(*)                                                      AS evaluadas,
       SUM(CASE WHEN d.veredicto_maestro = 'RECHAZADO' AND d.cumple_politica = 'N' THEN 1 ELSE 0 END) AS rechazo_politica,
       SUM(CASE WHEN d.veredicto_maestro = 'RECHAZADO' AND d.cumple_politica = 'S' THEN 1 ELSE 0 END) AS rechazo_riesgo
  FROM tb_decision d
 WHERE d.instancia = 'MATRIZ_AUTOMATICA'
 GROUP BY TO_CHAR(d.fecha, 'YYYY-MM')
 ORDER BY mes;

-- CAL-01 · Mora por cosecha (trimestre de desembolso): proporción de créditos que alguna vez pasaron de 30 y de 90 días.
WITH atraso AS (
  SELECT c.id_credito, c.id_solicitud, c.fecha_desembolso,
         NVL(MAX(CASE WHEN q.fecha_vencimiento < TRUNC(SYSDATE) THEN TRUNC(NVL(q.fecha_pago, SYSDATE)) - q.fecha_vencimiento END), 0) AS dias
    FROM tb_credito c JOIN tb_cuota q ON q.id_credito = c.id_credito
   GROUP BY c.id_credito, c.id_solicitud, c.fecha_desembolso
)
SELECT TO_CHAR(fecha_desembolso, 'YYYY') || '-T' || TO_CHAR(fecha_desembolso, 'Q')  AS cosecha,
       COUNT(*)                                                                    AS creditos,
       ROUND(AVG(CASE WHEN dias > 30 THEN 1 ELSE 0 END), 4)                        AS mora_30,
       ROUND(AVG(CASE WHEN dias > 90 THEN 1 ELSE 0 END), 4)                        AS mora_90
  FROM atraso
 GROUP BY TO_CHAR(fecha_desembolso, 'YYYY') || '-T' || TO_CHAR(fecha_desembolso, 'Q')
 ORDER BY cosecha;

-- CAL-02 · Calibración en operación: PD maestra estimada frente al impago observado, por modelo y categoría.
-- Las cosechas recientes aún no maduran: compare solo créditos con el mismo tiempo de observación.
WITH atraso AS (
  SELECT c.id_solicitud,
         NVL(MAX(CASE WHEN q.fecha_vencimiento < TRUNC(SYSDATE) THEN TRUNC(NVL(q.fecha_pago, SYSDATE)) - q.fecha_vencimiento END), 0) AS dias
    FROM tb_credito c JOIN tb_cuota q ON q.id_credito = c.id_credito
   GROUP BY c.id_solicitud
)
SELECT e.modelo, e.categoria, COUNT(*)                        AS creditos,
       ROUND(AVG(e.pd_maestra), 4)                            AS pd_estimada,
       ROUND(AVG(CASE WHEN a.dias > 90 THEN 1 ELSE 0 END), 4) AS impago_observado
  FROM atraso a JOIN tb_evaluacion e ON e.id_solicitud = a.id_solicitud
 GROUP BY e.modelo, e.categoria
 ORDER BY e.modelo, e.categoria;
