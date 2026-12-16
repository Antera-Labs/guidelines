-- [Objetivo] Medición de los ASR desde Oracle (SCORE_PJL), complementaria a Prometheus: reconstruye la serie histórica.
-- Solo lectura. Con datos de UAT o sintéticos el resultado NO acredita el cumplimiento del ASR (07-informe-pruebas).

-- ASR-04 · Proporción de solicitudes viables (cumplen la política) dictaminadas por la matriz sin comité, por mes
SELECT TO_CHAR(d.fecha, 'YYYY-MM')                                                   AS mes,
       COUNT(*)                                                                       AS viables,
       SUM(CASE WHEN d.veredicto_maestro <> 'SUJETO_VERIFICACION' THEN 1 ELSE 0 END)  AS automaticas,
       ROUND(SUM(CASE WHEN d.veredicto_maestro <> 'SUJETO_VERIFICACION' THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 4) AS proporcion,
       0.80                                                                           AS objetivo
  FROM tb_decision d
 WHERE d.instancia = 'MATRIZ_AUTOMATICA' AND d.cumple_politica = 'S'
 GROUP BY TO_CHAR(d.fecha, 'YYYY-MM')
 ORDER BY mes;

-- ASR-03 · Tiempo de colocación (horas, solicitud → desembolso) por mes: mediana y p90.
-- La meta es 0,6 × la línea base del proceso anterior, que debe entregar la cooperativa.
SELECT TO_CHAR(c.fecha_desembolso, 'YYYY-MM')                                                        AS mes,
       COUNT(*)                                                                                       AS desembolsos,
       ROUND(MEDIAN((CAST(c.fecha_desembolso AS DATE) - CAST(s.fecha_solicitud AS DATE)) * 24), 1)    AS mediana_horas,
       ROUND(PERCENTILE_CONT(0.9) WITHIN GROUP (ORDER BY (CAST(c.fecha_desembolso AS DATE) - CAST(s.fecha_solicitud AS DATE)) * 24), 1) AS p90_horas
  FROM tb_credito c JOIN tb_solicitud_credito s ON s.id_solicitud = c.id_solicitud
 GROUP BY TO_CHAR(c.fecha_desembolso, 'YYYY-MM')
 ORDER BY mes;
